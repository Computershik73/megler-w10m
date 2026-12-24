package megler.test.ipcclient;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.CRC32;

/**
 * File descriptors across the channel (megler.IpcFd), handed over and got back as Binder's driver hands them:
 *   fd-shared   a file of the services' folder: the same file there, at the same place, and what is written there is here
 *   fd-private  a file of this app's alone, from where it stands
 *   fd-deleted  one deleted already, theirs
 *   fd-pipe     a pipe each way, 1 MB, read or written by them inside the call; theirs, written by a thread there
 *   fd-socket   one end of their socket pair: words there and back, this side's end of writing heard there, theirs here
 *   fd-early    their reader gone after 10 bytes: the writer here learns it
 *   fd-bundle   a ParcelFileDescriptor and a part of a file (AssetFileDescriptor) in a Bundle, and one in theirs
 *   fd-closed   nothing left open on either side, after twenty of each and of parcels nobody read
 */
final class Descriptors {
    private static final String TAG = "IpcClient";
    private static final int MB = 1 << 20;
    private final Context app;
    private final IBinder b;
    Descriptors(Context app, IBinder b) { this.app = app; this.b = b; }

    private interface Fill { void into(Parcel p) throws IOException; }
    private Parcel call(int code, Fill fill) throws IOException, RemoteException {
        Parcel d = Main.ask(), r = Parcel.obtain();
        try {
            if (fill != null) fill.into(d);
            b.transact(code, d, r, 0);
            r.readException();
            return r;
        } finally { d.recycle(); }
    }

    private static byte[] pattern(int n) { byte[] b = new byte[n]; for (int i = 0; i < n; i++) b[i] = (byte) (i * 31 + (i >> 8)); return b; }
    private static long crc(byte[] b) { CRC32 c = new CRC32(); c.update(b, 0, b.length); return c.getValue(); }
    private static byte[] all(InputStream from) throws IOException {
        try (InputStream in = from) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        }
    }
    private static void write(File f, byte[] b) throws IOException { try (OutputStream out = new FileOutputStream(f)) { out.write(b); } }
    private static int open() {
        int n = 0;
        for (int i = 0; i < 1024; i++) try { ParcelFileDescriptor.fromFd(i).close(); n++; } catch (IOException e) { }
        return n;
    }

    /** Null where every step went as it should. */
    String check() throws IOException, RemoteException, InterruptedException {
        String why;
        if ((why = shared()) != null || (why = files()) != null || (why = pipes()) != null || (why = socket()) != null || (why = early()) != null || (why = bundle()) != null) return why;
        return closed();
    }

    private String shared() throws IOException, RemoteException {
        File f = new File("/data/megler-services", "ipc-fd-test.txt");
        write(f, "0123456789".getBytes("UTF-8"));
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_WRITE)) {
            FileInputStream in = new FileInputStream(fd.getFileDescriptor());
            if (in.read(new byte[4]) != 4) return "fd-shared: no 4 bytes";
            Parcel r = call(13, p -> fd.writeToParcel(p, 0));
            r.recycle();
            String now = new String(all(new FileInputStream(f)), "UTF-8");
            if (!"0123HOST89".equals(now)) return "fd-shared: the file is \"" + now + "\"";
            r = call(7, p -> fd.writeToParcel(p, 0));
            int n = r.readInt();
            r.readLong();
            String text = r.readString();
            r.recycle();
            if (n != 6 || !"HOST89".equals(text)) return "fd-shared: read there " + n + " \"" + text + "\"";
        } finally { f.delete(); }
        Log.i(TAG, "fd-shared: ok, the same file at the same place, written there and seen here");
        return null;
    }

    private String files() throws IOException, RemoteException {
        File f = new File(app.getFilesDir(), "private.txt");
        write(f, "a private file's words".getBytes("UTF-8"));
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)) {
            if (new FileInputStream(fd.getFileDescriptor()).read(new byte[2]) != 2) return "fd-private: no 2 bytes";
            f.delete();
            Parcel r = call(7, p -> fd.writeToParcel(p, 0));
            int n = r.readInt();
            r.readLong();
            String text = r.readString();
            r.recycle();
            if (n != 20 || !"private file's words".equals(text)) return "fd-private: read there " + n + " \"" + text + "\"";
        }
        Log.i(TAG, "fd-private: ok, from where it stood, deleted here meanwhile");
        Parcel r = call(9, p -> { p.writeInt(1); p.writeInt(300000); });
        ParcelFileDescriptor theirs = ParcelFileDescriptor.CREATOR.createFromParcel(r);
        r.recycle();
        long size = theirs.getStatSize();
        byte[] got = all(new ParcelFileDescriptor.AutoCloseInputStream(theirs));
        if (size != 300000 || got.length != 300000 || crc(got) != crc(pattern(300000))) return "fd-deleted: " + size + " " + got.length;
        Log.i(TAG, "fd-deleted: ok, 300000 bytes");
        return null;
    }

    private String pipes() throws IOException, RemoteException, InterruptedException {
        // Read by them inside the call, written by a thread here meanwhile.
        final byte[] p1 = pattern(MB);
        final ParcelFileDescriptor[] in = ParcelFileDescriptor.createPipe();
        long t0 = SystemClock.uptimeMillis();
        Thread w = new Thread(() -> { try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(in[1])) { out.write(p1); } catch (IOException e) { Log.e(TAG, "fd-pipe: writing", e); } });
        w.start();
        Parcel r = call(7, p -> in[0].writeToParcel(p, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE));
        int n = r.readInt();
        long c = r.readLong();
        r.recycle();
        w.join();
        if (n != MB || c != crc(p1)) return "fd-pipe: they read " + n + " bytes, " + (c == crc(p1) ? "the same" : "others");
        long t1 = SystemClock.uptimeMillis();
        // Written by them inside the call, read by a thread here meanwhile.
        final ParcelFileDescriptor[] out = ParcelFileDescriptor.createPipe();
        final byte[][] got = new byte[1][];
        Thread rd = new Thread(() -> { try { got[0] = all(new ParcelFileDescriptor.AutoCloseInputStream(out[0])); } catch (IOException e) { Log.e(TAG, "fd-pipe: reading", e); } });
        rd.start();
        r = call(8, p -> { out[1].writeToParcel(p, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE); p.writeInt(MB); });
        c = r.readLong();
        r.recycle();
        rd.join(30000);
        if (got[0] == null || got[0].length != MB || crc(got[0]) != c) return "fd-pipe: of theirs " + (got[0] == null ? "nothing" : got[0].length + " bytes") + " came";
        long t2 = SystemClock.uptimeMillis();
        // Theirs, written by a thread there after the call.
        r = call(9, p -> { p.writeInt(0); p.writeInt(MB); });
        ParcelFileDescriptor theirs = ParcelFileDescriptor.CREATOR.createFromParcel(r);
        r.recycle();
        byte[] a = all(new ParcelFileDescriptor.AutoCloseInputStream(theirs));
        if (a.length != MB || crc(a) != crc(pattern(MB))) return "fd-pipe: their pipe gave " + a.length + " bytes";
        Log.i(TAG, "fd-pipe: ok, 1 MB there in " + (t1 - t0) + " ms, back in " + (t2 - t1) + " ms, by their thread in " + (SystemClock.uptimeMillis() - t2) + " ms");
        return null;
    }

    private String socket() throws IOException, RemoteException {
        Parcel r = call(9, p -> { p.writeInt(2); p.writeInt(0); });
        ParcelFileDescriptor s = ParcelFileDescriptor.CREATOR.createFromParcel(r);
        r.recycle();
        try {
            FileInputStream in = new FileInputStream(s.getFileDescriptor());
            FileOutputStream out = new FileOutputStream(s.getFileDescriptor());
            byte[] buf = new byte[64];
            for (String word : new String[] { "ping", "pong", "more" }) {
                out.write(word.getBytes("UTF-8"));
                String back = "";
                while (back.length() < word.length()) { int n = in.read(buf); if (n <= 0) break; back += new String(buf, 0, n, "UTF-8"); }
                if (!back.equals(word.toUpperCase(java.util.Locale.US))) return "fd-socket: " + word + " came back as \"" + back + "\"";
            }
            android.system.Os.shutdown(s.getFileDescriptor(), android.system.OsConstants.SHUT_WR);
            String end = "";
            for (int n; (n = in.read(buf)) > 0; ) end += new String(buf, 0, n, "UTF-8");
            if (!"END".equals(end)) return "fd-socket: at the end \"" + end + "\"";
        } catch (android.system.ErrnoException e) { return "fd-socket: " + e; } finally { s.close(); }
        Log.i(TAG, "fd-socket: ok, words both ways, and the end of each");
        return null;
    }

    private String early() throws IOException, RemoteException {
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        final Throwable[] ended = new Throwable[1];
        final long[] wrote = new long[1];
        Thread w = new Thread(() -> {
            byte[] some = pattern(4096);
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) { for (;;) { out.write(some); wrote[0] += some.length; } } catch (Throwable e) { ended[0] = e; }
        });
        w.start();
        Parcel r = call(10, p -> pipe[0].writeToParcel(p, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE));
        int n = r.readInt();
        r.recycle();
        try { w.join(20000); } catch (InterruptedException e) { }
        if (n != 10 || w.isAlive() || ended[0] == null) return "fd-early: they read " + n + ", the writer " + (w.isAlive() ? "still writes, " + wrote[0] + " bytes" : "ended with " + ended[0]);
        Log.i(TAG, "fd-early: ok, the writer heard it after " + wrote[0] + " bytes: " + ended[0].getMessage());
        return null;
    }

    private String bundle() throws IOException, RemoteException {
        File f = new File(app.getFilesDir(), "parts.txt"), g = new File(app.getFilesDir(), "whole.txt");
        write(f, "before|the part|after".getBytes("UTF-8"));
        write(g, "the whole".getBytes("UTF-8"));
        Bundle b = new Bundle();
        try (ParcelFileDescriptor whole = ParcelFileDescriptor.open(g, ParcelFileDescriptor.MODE_READ_ONLY);
             AssetFileDescriptor part = new AssetFileDescriptor(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), 7, 8)) {
            b.putParcelable("fd", whole);
            b.putParcelable("asset", part);
            Parcel r = call(12, p -> p.writeBundle(b));
            Bundle back = r.readBundle(getClass().getClassLoader());
            r.recycle();
            ParcelFileDescriptor theirs = back.getParcelable("back");
            String text = theirs == null ? null : new String(all(new ParcelFileDescriptor.AutoCloseInputStream(theirs)), "UTF-8");
            if (!"the whole".equals(back.getString("text")) || back.getLong("asset-length") != 8 || !"the part".equals(back.getString("asset-text")) || !"from the host's bundle".equals(text))
                return "fd-bundle: \"" + back.getString("text") + "\", part \"" + back.getString("asset-text") + "\" of " + back.getLong("asset-length") + ", back \"" + text + "\"";
            if (!whole.getFileDescriptor().valid() || part.getFileDescriptor() == null || !part.getFileDescriptor().valid()) return "fd-bundle: this side's own were closed";
        }
        Log.i(TAG, "fd-bundle: ok, a file, a part of one, and theirs back");
        return null;
    }

    private String closed() throws IOException, RemoteException, InterruptedException {
        int[] before = opens();
        File f = new File(app.getFilesDir(), "often.txt");
        write(f, pattern(1000));
        for (int k = 0; k < 20; k++) {
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)) {
                call(7, p -> fd.writeToParcel(p, 0)).recycle();
                // (One nobody there reads: a call that knows no descriptor.)
                call(5, p -> fd.writeToParcel(p, 0)).recycle();
                // (And answers nobody here reads: a file, and a pipe with a writer.)
                call(9, p -> { p.writeInt(1); p.writeInt(10); }).recycle();
                call(9, p -> { p.writeInt(0); p.writeInt(100000); }).recycle();
            }
        }
        int[] after = null;
        for (int k = 0; k < 50; k++) {
            after = opens();
            if (after[0] <= before[0] + 1 && after[1] <= before[1] + 1) break;
            Thread.sleep(100);
        }
        if (after[0] > before[0] + 1 || after[1] > before[1] + 1)
            return "fd-closed: open here " + before[0] + " -> " + after[0] + ", there " + before[1] + " -> " + after[1];
        String[] left = new File("/data/megler-services/ipc").list((d, n) -> n.endsWith(".fd"));
        if (left != null && left.length > 0) return "fd-closed: " + left.length + " copies left, " + left[0];
        Log.i(TAG, "fd-closed: ok, open here " + before[0] + " -> " + after[0] + ", there " + before[1] + " -> " + after[1]);
        return null;
    }
    private int[] opens() throws IOException, RemoteException {
        Parcel r = call(11, null);
        int there = r.readInt();
        r.recycle();
        return new int[] { open(), there };
    }
}

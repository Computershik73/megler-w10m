package megler.test.ipchost;

import android.app.Service;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * The service the client binds from its own process (megler.test.ipcclient), its transactions by hand:
 *   1 echo        a string back as "echo:<it>", and the caller's uid as this process sees it (Binder.getCallingUid)
 *   2 listen      a binder of the client's kept; from a thread of this process, a call to it (1, "hello from the host")
 *                 and three one-way calls (2, 1..3), in order
 *   3 nested      a binder of the client's called inside this transaction (3, "nested"), its answer given back
 *   4 bundle      a Bundle back with a string, an int[] and this service's own binder in it
 *   5 process     this process's package and a number it chose at random as it started (Megler's Process.myPid is one
 *                 number for every app)
 *   6 exit        (one-way) this process ends 200 ms later
 *   7 read        a descriptor of the client's read from where it is to its end: how many bytes, their CRC, the first of them
 *   8 write       so many bytes of a pattern written into a descriptor of the client's, which is closed then
 *   9 give        a descriptor of this process's: 0 the read end of a pipe a thread here writes the pattern into, 1 a file
 *                 deleted already, 2 one end of a socket pair whose other end answers in capitals
 *  10 early       a descriptor of the client's closed after its first 10 bytes
 *  11 open        how many descriptors this process has open
 *  12 bundled     a Bundle with a ParcelFileDescriptor and an AssetFileDescriptor in it read, and one back with a descriptor
 *  13 shared      a file of the services' folder, open for writing at the client's: a word written where it stands
 *  14 kept        so many of the framework's Parcelables, each after its class's name, read with its CREATOR and written back;
 *                 IntentFilters in a typed array, a Bundle and a word likewise
 */
public class Echo extends Service {
    private static final String TAG = "IpcHost", DESCRIPTOR = "megler.test.ipchost.IEcho";
    private static final long TOKEN = new java.util.Random().nextLong();
    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            data.enforceInterface(DESCRIPTOR);
            switch (code) {
            case 1: {
                String s = data.readString();
                reply.writeNoException();
                reply.writeString("echo:" + s);
                reply.writeInt(Binder.getCallingUid());
                return true;
            }
            case 2: {
                final IBinder cb = data.readStrongBinder();
                reply.writeNoException();
                new Thread(() -> {
                    try {
                        Parcel d = Parcel.obtain(), r = Parcel.obtain();
                        d.writeString("hello from the host");
                        cb.transact(1, d, r, 0);
                        Log.i(TAG, "the client's callback answered: " + r.readString());
                        d.recycle(); r.recycle();
                        for (int k = 1; k <= 3; k++) {
                            Parcel o = Parcel.obtain();
                            o.writeInt(k);
                            cb.transact(2, o, null, FLAG_ONEWAY);
                            o.recycle();
                        }
                    } catch (RemoteException e) { Log.e(TAG, "calling the client back", e); }
                }, "ipchost-callback").start();
                return true;
            }
            case 3: {
                IBinder cb = data.readStrongBinder();
                Parcel d = Parcel.obtain(), r = Parcel.obtain();
                d.writeString("nested");
                cb.transact(3, d, r, 0);
                String got = r.readString();
                d.recycle(); r.recycle();
                reply.writeNoException();
                reply.writeString("inside:" + got);
                return true;
            }
            case 4: {
                Bundle b = new Bundle();
                b.putString("word", "bundled");
                b.putIntArray("numbers", new int[] { 4, 5, 6 });
                b.putBinder("service", this);
                reply.writeNoException();
                reply.writeBundle(b);
                return true;
            }
            case 5:
                reply.writeNoException();
                reply.writeString(getPackageName());
                reply.writeLong(TOKEN);
                return true;
            case 6:
                Log.i(TAG, "asked to end");
                new Thread(() -> { android.os.SystemClock.sleep(200); android.os.Process.killProcess(android.os.Process.myPid()); System.exit(0); }).start();
                return true;
            }
            try { if (descriptors(code, data, reply)) return true; } catch (IOException e) { throw new IllegalStateException(e); }
            return super.onTransact(code, data, reply, flags);
        }
    };

    private boolean descriptors(int code, Parcel data, Parcel reply) throws IOException {
        switch (code) {
        case 7: {
            ParcelFileDescriptor fd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
            byte[] all = all(new ParcelFileDescriptor.AutoCloseInputStream(fd));
            reply.writeNoException();
            reply.writeInt(all.length);
            reply.writeLong(crc(all));
            reply.writeString(new String(all, 0, Math.min(all.length, 40), "UTF-8"));
            return true;
        }
        case 8: {
            ParcelFileDescriptor fd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
            byte[] p = pattern(data.readInt());
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(fd)) { out.write(p); }
            reply.writeNoException();
            reply.writeLong(crc(p));
            return true;
        }
        case 9: {
            int kind = data.readInt();
            final byte[] p = pattern(data.readInt());
            ParcelFileDescriptor give;
            if (kind == 0) {
                final ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                new Thread(() -> {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) { out.write(p); } catch (IOException e) { Log.i(TAG, "the pipe's reader is gone: " + e.getMessage()); }
                }, "ipchost-pipe").start();
                give = pipe[0];
            } else if (kind == 1) {
                File f = new File(getFilesDir(), "deleted.bin");
                try (OutputStream out = new FileOutputStream(f)) { out.write(p); }
                give = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                f.delete();
            } else {
                final ParcelFileDescriptor[] two = ParcelFileDescriptor.createSocketPair();
                new Thread(() -> {
                    try (InputStream in = new FileInputStream(two[1].getFileDescriptor()); OutputStream out = new FileOutputStream(two[1].getFileDescriptor())) {
                        byte[] b = new byte[64];
                        for (int n; (n = in.read(b)) > 0; ) out.write(new String(b, 0, n, "UTF-8").toUpperCase(java.util.Locale.US).getBytes("UTF-8"));
                        out.write("END".getBytes("UTF-8"));
                    } catch (IOException e) { Log.e(TAG, "the socket pair", e); }
                    try { two[1].close(); } catch (IOException e) { }
                }, "ipchost-socket").start();
                give = two[0];
            }
            reply.writeNoException();
            give.writeToParcel(reply, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
            return true;
        }
        case 10: {
            ParcelFileDescriptor fd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
            byte[] b = new byte[10];
            int got = 0;
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) { while (got < 10) { int n = in.read(b, got, 10 - got); if (n <= 0) break; got += n; } }
            reply.writeNoException();
            reply.writeInt(got);
            return true;
        }
        case 11:
            reply.writeNoException();
            reply.writeInt(open());
            return true;
        case 12: {
            Bundle b = data.readBundle(getClassLoader());
            ParcelFileDescriptor fd = b.getParcelable("fd");
            AssetFileDescriptor asset = b.getParcelable("asset");
            Bundle back = new Bundle();
            back.putString("text", new String(all(new ParcelFileDescriptor.AutoCloseInputStream(fd)), "UTF-8"));
            back.putLong("asset-length", asset.getLength());
            back.putString("asset-text", new String(all(asset.createInputStream()), "UTF-8"));
            File f = new File(getFilesDir(), "bundled.txt");
            try (OutputStream out = new FileOutputStream(f)) { out.write("from the host's bundle".getBytes("UTF-8")); }
            try (ParcelFileDescriptor mine = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)) {
                back.putParcelable("back", mine);
                reply.writeNoException();
                reply.writeBundle(back);
            }
            return true;
        }
        case 13: {
            ParcelFileDescriptor fd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(fd)) { out.write("HOST".getBytes("UTF-8")); }
            reply.writeNoException();
            return true;
        }
        case 15:
            reply.writeNoException();
            reply.writeString(held);
            return true;
        case 14: {
            java.util.ArrayList<android.os.Parcelable> all = new java.util.ArrayList<>();
            for (int n = data.readInt(); n > 0; n--) {
                String cls = data.readString();
                android.os.Parcelable p;
                try {
                    p = (android.os.Parcelable) ((android.os.Parcelable.Creator<?>) Class.forName(cls).getField("CREATOR").get(null)).createFromParcel(data);
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                if (p == null) throw new IllegalArgumentException("a " + cls + " is null here");
                all.add(p);
            }
            android.content.IntentFilter[] filters = data.createTypedArray(android.content.IntentFilter.CREATOR);
            Bundle b = data.readBundle(getClassLoader());
            String end = data.readString();
            reply.writeNoException();
            for (android.os.Parcelable p : all) p.writeToParcel(reply, 0);
            reply.writeTypedArray(filters, 0);
            reply.writeBundle(b);
            reply.writeString(end);
            return true;
        }
        }
        return false;
    }

    static byte[] pattern(int n) { byte[] b = new byte[n]; for (int i = 0; i < n; i++) b[i] = (byte) (i * 31 + (i >> 8)); return b; }
    static long crc(byte[] b) { java.util.zip.CRC32 c = new java.util.zip.CRC32(); c.update(b, 0, b.length); return c.getValue(); }
    static byte[] all(InputStream from) throws IOException {
        try (InputStream in = from) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toByteArray();
        }
    }
    /* The descriptors open in this process: each number that can be duplicated is one. */
    static int open() {
        int n = 0;
        for (int i = 0; i < 1024; i++) try { ParcelFileDescriptor.fromFd(i).close(); n++; } catch (IOException e) { }
        return n;
    }

    /* What the binding's intent held (transaction 15). */
    private String held;
    @Override public IBinder onBind(Intent intent) {
        Log.i(TAG, "bound for " + intent);
        megler.test.ipcshared.Named n = intent.getParcelableExtra("named");
        held = n == null ? null : n.name;
        return binder;
    }
}

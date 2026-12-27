// Overlay of core/framework/src/android/content/res/AssetFileDescriptor.java (tools/build-framework.sh).
// It differs in getParcelFileDescriptor(): for a descriptor that AssetManager.openFd or openNonAssetFd opened (made with the
// package-private constructor from a plain FileDescriptor) it now returns a ParcelFileDescriptor of that descriptor, made on
// the first call, where the original returned null. That ParcelFileDescriptor owns nothing: closing it, or this, leaves the
// descriptor open, as close() here always has (see there); detachFd() hands the number over, and the AssetManager opens a new
// descriptor for every openFd, so whoever takes it may close it.
//
// Why. On Android every AssetFileDescriptor has one, and code takes the number from it: Chromium's ApkAssets.open (Brave
// 1.97) calls afd.getParcelFileDescriptor().detachFd() to map icudtl.dat and its .pak files from the APK, and ended in a
// NullPointerException that its native side turned into a fatal error.
//
// And in getLength(): for a descriptor with no declared length (UNKNOWN_LENGTH: a whole file, as ContentResolver's
// openAssetFileDescriptor makes of a file:// URI and ContentProvider.openAssetFile of what openFile returned) it is the
// size of the descriptor's file (ParcelFileDescriptor.getStatSize), as Android's; getDeclaredLength() stays what was
// declared. It was the declared length in both, so -1 for a whole file. Files by Google checks each file it copies by it
// (bytes written against the source's getLength()): moving a folder out of DCIM, a folder of the phone's own that a rename
// cannot leave, it copied every file whole and called each copy failed, the empty .nomedia too.
//
// And it goes into a Parcel as Android's does, field by field: its ParcelFileDescriptor, a duplicate the reader owns, the start,
// the length and the extras. It kept itself there, so that the writer's close() closed the reader's, and a reader that names the
// CREATOR of a parcel written with writeTypedObject got null (see android.os.Parcel).
//
// And its streams read and write what is no file: createInputStream() put a pipe at the start by its position ("Illegal seek"),
// so that a script given to Chromium's JavaScript sandbox through a pipe, and any provider's stream made of one, was not read;
// the bytes before the start are read past instead, as Android's skip does. createOutputStream() gave null. And the extras
// given to the constructor are kept.
//
// Everything else is the original's, unchanged.
package android.content.res;

import java.io.*;

public class AssetFileDescriptor implements Closeable, android.os.Parcelable {
    public static final long UNKNOWN_LENGTH = -1;
    private final String asset;
    private final FileDescriptor fd;
    private final long start, length;
    private final android.os.Bundle extras;
    AssetFileDescriptor(String asset, FileDescriptor fd, long start, long length) { this.asset = asset; this.fd = fd; this.start = start; this.length = length; extras = null; }
    private android.os.ParcelFileDescriptor pfd;
    public AssetFileDescriptor(android.os.ParcelFileDescriptor fd, long start, long length) { this(fd, start, length, null); }
    public AssetFileDescriptor(android.os.ParcelFileDescriptor fd, long start, long length, android.os.Bundle extras) {
        if (fd == null) throw new IllegalArgumentException("fd must not be null");
        if (length < 0 && start != 0) throw new IllegalArgumentException("startOffset must be 0 when using UNKNOWN_LENGTH");
        this.asset = null;
        this.fd = fd.getFileDescriptor();
        this.start = start;
        this.length = length;
        this.extras = extras;
        pfd = fd;
    }
    /** Android's always has one; one is made here, on the first call, for a descriptor the AssetManager opened (see the top). */
    public android.os.ParcelFileDescriptor getParcelFileDescriptor() {
        if (pfd == null && fd != null) {
            try { pfd = android.os.ParcelFileDescriptor.dup(fd); } catch (IOException e) { }
        }
        return pfd;
    }
    public android.os.Bundle getExtras() { return extras; }
    public FileDescriptor getFileDescriptor() { return fd; }
    public long getStartOffset() { return start; }
    /** As Android's: the declared length, or with none the size of the descriptor's file, or UNKNOWN_LENGTH where that is not known either (see the top). */
    public long getLength() {
        if (length >= 0) return length;
        long size = pfd != null ? pfd.getStatSize() : -1;
        return size >= 0 ? size : UNKNOWN_LENGTH;
    }
    public long getDeclaredLength() { return length; }
    /** Megler's own: the asset this describes, for players that read it by name. */
    public String meglerAssetName() { return asset; }
    public FileInputStream createInputStream() throws IOException { return new AutoCloseInputStream(this); }
    /* the descriptor of an asset stays open: SoundPool and MediaPlayer read it after the app has closed this (Android's dup it) */
    public void close() throws IOException { if (pfd != null) pfd.close(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final android.os.Parcelable.Creator<AssetFileDescriptor> CREATOR = new android.os.Parcelable.Creator<AssetFileDescriptor>() {
        @Override public AssetFileDescriptor createFromParcel(android.os.Parcel in) {
            android.os.ParcelFileDescriptor fd = android.os.ParcelFileDescriptor.CREATOR.createFromParcel(in);
            long start = in.readLong(), length = in.readLong();
            android.os.Bundle extras = in.readInt() != 0 ? in.readBundle() : null;
            return fd == null ? null : new AssetFileDescriptor(fd, start, length, extras);
        }
        @Override public AssetFileDescriptor[] newArray(int n) { return new AssetFileDescriptor[n]; }
    };
    public java.io.FileOutputStream createOutputStream() throws IOException {
        return length < 0 ? new android.os.ParcelFileDescriptor.AutoCloseOutputStream(getParcelFileDescriptor()) : new AutoCloseOutputStream(this);
    }
    public int describeContents() { return android.os.Parcelable.CONTENTS_FILE_DESCRIPTOR; }
    public void writeToParcel(android.os.Parcel out, int flags) {
        getParcelFileDescriptor().writeToParcel(out, flags);
        out.writeLong(start);
        out.writeLong(length);
        out.writeInt(extras != null ? 1 : 0);
        if (extras != null) out.writeBundle(extras);
    }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    /** As Android's: the descriptor's file positioned at the start offset (or read up to it, a pipe's or a socket's: see the top), reading no further than the declared length. */
    public static class AutoCloseInputStream extends android.os.ParcelFileDescriptor.AutoCloseInputStream {
        private long remaining, mark = -1, markRemaining;
        private final boolean positioned;
        public AutoCloseInputStream(AssetFileDescriptor fd) throws IOException {
            super(fd.pfd != null ? fd.pfd : android.os.ParcelFileDescriptor.dup(fd.fd));
            boolean can = true;
            try { getChannel().position(fd.start); } catch (IOException e) { can = false; }
            positioned = can;
            remaining = Long.MAX_VALUE;
            if (!positioned) past(fd.start);
            remaining = fd.length < 0 ? Long.MAX_VALUE : fd.length;
        }
        /* `n` bytes read and let go of, or as many as there are: how many. */
        private long past(long n) throws IOException {
            byte[] b = new byte[(int) Math.min(8192, Math.max(n, 1))];
            long left = n;
            while (left > 0) {
                int r = read(b, 0, (int) Math.min(left, b.length));
                if (r < 0) break;
                left -= r;
            }
            return n - left;
        }
        @Override public int available() throws IOException { long a = Math.min(remaining, super.available()); return a > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) a; }
        @Override public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) == 1 ? one[0] & 0xff : -1; }
        @Override public int read(byte[] b) throws IOException { return read(b, 0, b.length); }
        @Override public int read(byte[] b, int off, int n) throws IOException {
            if (remaining <= 0) return -1;
            if (n > remaining) n = (int) remaining;
            int r = super.read(b, off, n);
            if (r > 0) remaining -= r;
            return r;
        }
        @Override public long skip(long n) throws IOException {
            if (n <= 0 || remaining <= 0) return 0;
            if (n > remaining) n = remaining;
            if (!positioned) return past(n);
            java.nio.channels.FileChannel ch = getChannel();
            ch.position(ch.position() + n);
            remaining -= n;
            return n;
        }
        @Override public boolean markSupported() { return positioned; }
        @Override public void mark(int limit) { try { mark = getChannel().position(); markRemaining = remaining; } catch (IOException e) { mark = -1; } }
        @Override public void reset() throws IOException { if (mark < 0) throw new IOException("no mark"); getChannel().position(mark); remaining = markRemaining; }
    }
    /** As Android's: the descriptor's file positioned at the start offset, writing no further than the declared length (what is beyond is let go of). */
    public static class AutoCloseOutputStream extends android.os.ParcelFileDescriptor.AutoCloseOutputStream {
        private long remaining;
        public AutoCloseOutputStream(AssetFileDescriptor fd) throws IOException {
            super(fd.getParcelFileDescriptor());
            try { getChannel().position(fd.start); } catch (IOException e) { throw new IOException("Unable to seek", e); }
            remaining = fd.getLength() < 0 ? Long.MAX_VALUE : fd.getLength();
        }
        @Override public void write(int b) throws IOException { write(new byte[] { (byte) b }, 0, 1); }
        @Override public void write(byte[] b) throws IOException { write(b, 0, b.length); }
        @Override public void write(byte[] b, int off, int n) throws IOException {
            if (n > remaining) n = (int) remaining;
            if (n == 0 && b.length > 0) return;
            super.write(b, off, n);
            remaining -= n;
        }
    }
    // ---- end of generated nested classes
}

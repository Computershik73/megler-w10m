package android.os;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import megler.Native;

/** What is done to files and folders, told on a thread of its own: by the core's inotify, which knows what the app itself does to them. */
public abstract class FileObserver {
    public static final int ACCESS = 1;
    public static final int ALL_EVENTS = 4095;
    public static final int ATTRIB = 4;
    public static final int CLOSE_NOWRITE = 16;
    public static final int CLOSE_WRITE = 8;
    public static final int CREATE = 256;
    public static final int DELETE = 512;
    public static final int DELETE_SELF = 1024;
    public static final int MODIFY = 2;
    public static final int MOVED_FROM = 64;
    public static final int MOVED_TO = 128;
    public static final int MOVE_SELF = 2048;
    public static final int OPEN = 32;
    /* One inotify for them all, and who watches by its numbers: an observer its app has let go of hears nothing more. */
    private static final class Watch extends Thread {
        private final int mFd = Native.inotify(0, 0, null, 0);
        private final android.util.SparseArray<WeakReference<FileObserver>> mWho = new android.util.SparseArray<>();
        Watch() { super("FileObserver"); setDaemon(true); }
        @Override public void run() {
            if (mFd < 0) return;
            final byte[] b = new byte[16384];
            try (FileInputStream in = new FileInputStream(ParcelFileDescriptor.adoptFd(mFd).getFileDescriptor())) {
                for (int n; (n = in.read(b)) > 0;) {
                    final ByteBuffer e = ByteBuffer.wrap(b, 0, n).order(ByteOrder.nativeOrder());
                    while (e.remaining() >= 16) {
                        final int who = e.getInt(), what = e.getInt();
                        e.getInt();
                        final int size = e.getInt(), at = e.position();
                        int end = at;
                        while (end < at + size && b[end] != 0) end++;
                        e.position(at + size);
                        tell(who, what, size > 0 ? new String(b, at, end - at, java.nio.charset.StandardCharsets.UTF_8) : null);
                    }
                }
            } catch (IOException e) {
                android.util.Log.w("FileObserver", "nothing more is heard of files", e);
            }
        }
        private void tell(int who, int what, String name) {
            FileObserver o = null;
            synchronized (mWho) { final WeakReference<FileObserver> w = mWho.get(who); if (w != null) { o = w.get(); if (o == null) mWho.remove(who); } }
            if (o != null) try { o.onEvent(what, name); } catch (Throwable t) { android.util.Log.wtf("FileObserver", "Unhandled exception in FileObserver " + o, t); }
        }
    }
    private static Watch sWatch;
    private static synchronized Watch watch() { if (sWatch == null) { sWatch = new Watch(); sWatch.start(); } return sWatch; }

    private final List<File> mFiles;
    private final int mMask;
    private int[] mNumbers;
    @Deprecated public FileObserver(String path) { this(new File(path)); }
    public FileObserver(File file) { this(Collections.singletonList(file)); }
    public FileObserver(List<File> files) { this(files, ALL_EVENTS); }
    @Deprecated public FileObserver(String path, int mask) { this(new File(path), mask); }
    public FileObserver(File file, int mask) { this(Collections.singletonList(file), mask); }
    public FileObserver(List<File> files, int mask) { mFiles = files; mMask = mask; }
    @Override protected void finalize() { stopWatching(); }
    /** What is not there is not watched; there is no saying so. */
    public void startWatching() {
        if (mNumbers != null) return;
        final Watch w = watch();
        final int[] n = new int[mFiles.size()];
        final WeakReference<FileObserver> me = new WeakReference<>(this);
        synchronized (w.mWho) { for (int i = 0; i < n.length; i++) { n[i] = w.mFd < 0 ? -1 : Native.inotify(1, w.mFd, mFiles.get(i).getAbsolutePath(), mMask); if (n[i] >= 0) w.mWho.put(n[i], me); } }
        mNumbers = n;
    }
    public abstract void onEvent(int event, String path);
    public void stopWatching() {
        final int[] n = mNumbers;
        mNumbers = null;
        if (n != null) for (int i : n) if (i >= 0) Native.inotify(2, watch().mFd, null, i);
    }
}

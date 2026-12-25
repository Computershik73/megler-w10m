// Megler: system calls on descriptors for the framework's own classes: libcore's android.system.Os, by reflection (the stubs
// the framework is compiled against have none of it). Each call's ErrnoException comes as an IOException with its number.
package megler;

import java.io.FileDescriptor;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;

final class Sys {
    private Sys() {}
    /* Linux's numbers, on every processor Android runs on. */
    static final int S_IFMT = 0170000, S_IFIFO = 0010000, S_IFREG = 0100000, S_IFSOCK = 0140000;
    static final int O_RDONLY = 0, O_WRONLY = 1, O_RDWR = 2, O_ACCMODE = 3, O_APPEND = 02000, O_CLOEXEC = 02000000;
    static final int F_GETFL = 3, SEEK_SET = 0, SEEK_CUR = 1, SHUT_WR = 1, AF_UNIX = 1, SOCK_STREAM = 1;
    static final int POLLIN = 1, POLLHUP = 0x10, POLLERR = 8;

    /** A call that failed: its errno. */
    static final class Failed extends IOException {
        final int errno;
        Failed(String call, Throwable why) {
            super(call + ": " + why, why);
            int n = 0;
            try { n = why.getClass().getField("errno").getInt(why); } catch (ReflectiveOperationException e) { /* (not an ErrnoException) */ }
            errno = n;
        }
    }

    private static final HashMap<String, Method> sCalls = new HashMap<>();
    private static Object os(String name, Class<?>[] types, Object... args) throws IOException {
        try {
            Method m;
            synchronized (sCalls) {
                m = sCalls.get(name);
                if (m == null) sCalls.put(name, m = Class.forName("android.system.Os").getMethod(name, types));
            }
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            throw new Failed(name, e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IOException(name, e);
        }
    }

    /** fstat's or stat's answer: what is asked of it here. */
    static final class Stat {
        final int mode;
        final long dev, ino, size;
        private Stat(Object st) throws IOException {
            try {
                Class<?> c = st.getClass();
                mode = c.getField("st_mode").getInt(st);
                dev = c.getField("st_dev").getLong(st);
                ino = c.getField("st_ino").getLong(st);
                size = c.getField("st_size").getLong(st);
            } catch (ReflectiveOperationException e) {
                throw new IOException("stat", e);
            }
        }
        int kind() { return mode & S_IFMT; }
        boolean same(Stat o) { return dev == o.dev && ino == o.ino; }
    }
    static Stat fstat(FileDescriptor fd) throws IOException { return new Stat(os("fstat", new Class<?>[] { FileDescriptor.class }, fd)); }
    static Stat stat(String path) throws IOException { return new Stat(os("stat", new Class<?>[] { String.class }, path)); }

    static FileDescriptor open(String path, int flags, int mode) throws IOException {
        return (FileDescriptor) os("open", new Class<?>[] { String.class, int.class, int.class }, path, flags | O_CLOEXEC, mode);
    }
    static FileDescriptor dup(FileDescriptor fd) throws IOException { return (FileDescriptor) os("dup", new Class<?>[] { FileDescriptor.class }, fd); }
    /** Closed, once; what it says is nobody's to hear. */
    static void close(FileDescriptor fd) {
        if (fd == null || !fd.valid()) return;
        try { os("close", new Class<?>[] { FileDescriptor.class }, fd); } catch (IOException e) { /* (gone all the same) */ }
    }
    static FileDescriptor[] pipe() throws IOException { return (FileDescriptor[]) os("pipe", new Class<?>[0]); }
    static FileDescriptor[] socketPair() throws IOException {
        FileDescriptor[] two = { new FileDescriptor(), new FileDescriptor() };
        os("socketpair", new Class<?>[] { int.class, int.class, int.class, FileDescriptor.class, FileDescriptor.class }, AF_UNIX, SOCK_STREAM, 0, two[0], two[1]);
        return two;
    }
    static void shutdownWrite(FileDescriptor fd) throws IOException { os("shutdown", new Class<?>[] { FileDescriptor.class, int.class }, fd, SHUT_WR); }
    static long seek(FileDescriptor fd, long to, int whence) throws IOException {
        return (Long) os("lseek", new Class<?>[] { FileDescriptor.class, long.class, int.class }, fd, to, whence);
    }
    static int read(FileDescriptor fd, byte[] b, int off, int n) throws IOException {
        return (Integer) os("read", new Class<?>[] { FileDescriptor.class, byte[].class, int.class, int.class }, fd, b, off, n);
    }
    /** At a place of the file's, its own offset left where it is. */
    static int read(FileDescriptor fd, byte[] b, int off, int n, long at) throws IOException {
        return (Integer) os("pread", new Class<?>[] { FileDescriptor.class, byte[].class, int.class, int.class, long.class }, fd, b, off, n, at);
    }
    static int write(FileDescriptor fd, byte[] b, int off, int n) throws IOException {
        return (Integer) os("write", new Class<?>[] { FileDescriptor.class, byte[].class, int.class, int.class }, fd, b, off, n);
    }
    /** The path or the kind of what a descriptor is open on, as /proc/self/fd says it. */
    static String link(FileDescriptor fd) throws IOException {
        return (String) os("readlink", new Class<?>[] { String.class }, "/proc/self/fd/" + number(fd));
    }
    static int number(FileDescriptor fd) throws IOException {
        try {
            java.lang.reflect.Field d = FileDescriptor.class.getDeclaredField("descriptor");
            d.setAccessible(true);
            return d.getInt(fd);
        } catch (ReflectiveOperationException e) {
            throw new IOException("descriptor", e);
        }
    }
    /** How it was opened: its access mode and flags. */
    static int flags(FileDescriptor fd) throws IOException {
        // (Android 9's Os has fcntlVoid, later ones F_GETFL by the same name)
        return (Integer) os("fcntlVoid", new Class<?>[] { FileDescriptor.class, int.class }, fd, F_GETFL);
    }
    /**
     * Waits until `fd` has something to read, or its end, or until `wake` does: false for `wake`. A call that waits in read()
     * itself would keep the descriptor for as long as nothing comes, whoever closes it meanwhile.
     */
    static boolean waitReadable(FileDescriptor fd, FileDescriptor wake) throws IOException {
        try {
            Class<?> c = Class.forName("android.system.StructPollfd");
            Object[] two = (Object[]) java.lang.reflect.Array.newInstance(c, 2);
            FileDescriptor[] of = { fd, wake };
            for (int k = 0; k < 2; k++) {
                two[k] = c.getConstructor().newInstance();
                c.getField("fd").set(two[k], of[k]);
                c.getField("events").setShort(two[k], (short) POLLIN);
            }
            for (;;) {
                try {
                    os("poll", new Class<?>[] { two.getClass(), int.class }, two, -1);
                } catch (Failed e) {
                    if (e.errno == 4) continue;   // (EINTR)
                    throw e;
                }
                if (c.getField("revents").getShort(two[1]) != 0) return false;
                if (c.getField("revents").getShort(two[0]) != 0) return true;
            }
        } catch (ReflectiveOperationException e) {
            throw new IOException("poll", e);
        }
    }
}

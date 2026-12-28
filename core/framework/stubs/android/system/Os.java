package android.system;

import java.io.FileDescriptor;
import java.io.InterruptedIOException;

/** libcore's own class (core-libart): compiled against, not put in the dex. */
public final class Os {
    public static void chmod(String path, int mode) throws ErrnoException { }
    public static void chown(String path, int uid, int gid) throws ErrnoException { }
    public static void close(FileDescriptor fd) throws ErrnoException { }
    public static void kill(int pid, int signal) throws ErrnoException { }
    public static FileDescriptor dup(FileDescriptor fd) throws ErrnoException { return null; }
    public static void fchmod(FileDescriptor fd, int mode) throws ErrnoException { }
    public static void fchown(FileDescriptor fd, int uid, int gid) throws ErrnoException { }
    public static StructStat fstat(FileDescriptor fd) throws ErrnoException { return null; }
    public static long mmap(long address, long byteCount, int prot, int flags, FileDescriptor fd, long offset) throws ErrnoException { return 0; }
    public static void munmap(long address, long byteCount) throws ErrnoException { }
    public static long lseek(FileDescriptor fd, long offset, int whence) throws ErrnoException { return 0; }
    public static FileDescriptor open(String path, int flags, int mode) throws ErrnoException { return null; }
    public static FileDescriptor[] pipe() throws ErrnoException { return null; }
    public static int read(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount) throws ErrnoException, InterruptedIOException { return 0; }
    public static String readlink(String path) throws ErrnoException { return null; }
    public static long sendfile(FileDescriptor out, FileDescriptor in, Int64Ref offset, long byteCount) throws ErrnoException { return 0; }
    public static void socketpair(int domain, int type, int protocol, FileDescriptor fd1, FileDescriptor fd2) throws ErrnoException { }
    public static StructStat stat(String path) throws ErrnoException { return null; }
    public static int write(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount) throws ErrnoException, InterruptedIOException { return 0; }
}

package android.system;

import java.io.FileDescriptor;
import java.io.InterruptedIOException;
import java.net.SocketAddress;
import java.net.SocketException;

/** libcore's own class (core-libart): compiled against, not put in the dex. */
public final class Os {
    public static FileDescriptor accept(FileDescriptor fd, java.net.InetSocketAddress peerAddress) throws ErrnoException, SocketException { return null; }
    public static void bind(FileDescriptor fd, SocketAddress address) throws ErrnoException, SocketException { }
    public static void chmod(String path, int mode) throws ErrnoException { }
    public static void chown(String path, int uid, int gid) throws ErrnoException { }
    public static void close(FileDescriptor fd) throws ErrnoException { }
    public static void connect(FileDescriptor fd, SocketAddress address) throws ErrnoException, SocketException { }
    public static void kill(int pid, int signal) throws ErrnoException { }
    public static FileDescriptor dup(FileDescriptor fd) throws ErrnoException { return null; }
    public static void fchmod(FileDescriptor fd, int mode) throws ErrnoException { }
    public static void fchown(FileDescriptor fd, int uid, int gid) throws ErrnoException { }
    public static StructStat fstat(FileDescriptor fd) throws ErrnoException { return null; }
    public static SocketAddress getpeername(FileDescriptor fd) throws ErrnoException { return null; }
    public static int getsockoptInt(FileDescriptor fd, int level, int option) throws ErrnoException { return 0; }
    public static StructLinger getsockoptLinger(FileDescriptor fd, int level, int option) throws ErrnoException { return null; }
    public static StructTimeval getsockoptTimeval(FileDescriptor fd, int level, int option) throws ErrnoException { return null; }
    public static StructUcred getsockoptUcred(FileDescriptor fd, int level, int option) throws ErrnoException { return null; }
    public static int ioctlInt(FileDescriptor fd, int cmd, Int32Ref arg) throws ErrnoException { return 0; }
    public static void listen(FileDescriptor fd, int backlog) throws ErrnoException { }
    public static long mmap(long address, long byteCount, int prot, int flags, FileDescriptor fd, long offset) throws ErrnoException { return 0; }
    public static void munmap(long address, long byteCount) throws ErrnoException { }
    public static long lseek(FileDescriptor fd, long offset, int whence) throws ErrnoException { return 0; }
    public static FileDescriptor open(String path, int flags, int mode) throws ErrnoException { return null; }
    public static FileDescriptor[] pipe() throws ErrnoException { return null; }
    public static int read(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount) throws ErrnoException, InterruptedIOException { return 0; }
    public static String readlink(String path) throws ErrnoException { return null; }
    public static long sendfile(FileDescriptor out, FileDescriptor in, Int64Ref offset, long byteCount) throws ErrnoException { return 0; }
    public static void setsockoptInt(FileDescriptor fd, int level, int option, int value) throws ErrnoException { }
    public static void setsockoptLinger(FileDescriptor fd, int level, int option, StructLinger value) throws ErrnoException { }
    public static void setsockoptTimeval(FileDescriptor fd, int level, int option, StructTimeval value) throws ErrnoException { }
    public static void shutdown(FileDescriptor fd, int how) throws ErrnoException { }
    public static FileDescriptor socket(int domain, int type, int protocol) throws ErrnoException { return null; }
    public static void socketpair(int domain, int type, int protocol, FileDescriptor fd1, FileDescriptor fd2) throws ErrnoException { }
    public static StructStat stat(String path) throws ErrnoException { return null; }
    public static String strerror(int errno) { return null; }
    public static int write(FileDescriptor fd, byte[] bytes, int byteOffset, int byteCount) throws ErrnoException, InterruptedIOException { return 0; }
}

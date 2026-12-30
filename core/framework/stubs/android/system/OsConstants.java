package android.system;

/** libcore's own class (core-libart): compiled against, not put in the dex. Its numbers are asked for at run time (no constant of the compiler's). */
public final class OsConstants {
    public static final int AF_UNIX, EAGAIN, EINVAL, ENOSYS, EPIPE, FIONREAD, F_OK, IPPROTO_TCP, MAP_SHARED, PROT_EXEC, PROT_NONE, PROT_READ, PROT_WRITE, O_ACCMODE, O_APPEND, O_CLOEXEC, O_CREAT, O_RDONLY, O_RDWR,
        O_TRUNC, O_WRONLY, R_OK, SEEK_CUR, SEEK_SET, SHUT_RD, SHUT_WR, SOCK_DGRAM, SOCK_SEQPACKET, SOCK_STREAM, SOL_SOCKET, SO_LINGER, SO_PEERCRED,
        SO_RCVBUF, SO_RCVTIMEO, SO_REUSEADDR, SO_SNDBUF, SO_SNDTIMEO, S_IROTH, S_IRWXG, S_IRWXU, S_IWOTH, TCP_NODELAY, W_OK;
    static {
        MAP_SHARED = PROT_EXEC = PROT_NONE = PROT_READ = PROT_WRITE = 0;
        AF_UNIX = EAGAIN = EINVAL = ENOSYS = EPIPE = FIONREAD = F_OK = IPPROTO_TCP = O_ACCMODE = O_APPEND = O_CLOEXEC = O_CREAT = O_RDONLY = O_RDWR = 0;
        O_TRUNC = O_WRONLY = R_OK = SEEK_CUR = SEEK_SET = SHUT_RD = SHUT_WR = SOCK_DGRAM = SOCK_SEQPACKET = SOCK_STREAM = 0;
        SOL_SOCKET = SO_LINGER = SO_PEERCRED = SO_RCVBUF = SO_RCVTIMEO = SO_REUSEADDR = SO_SNDBUF = SO_SNDTIMEO = TCP_NODELAY = S_IROTH = S_IRWXG = S_IRWXU = S_IWOTH = W_OK = 0;
    }
    public static boolean S_ISCHR(int mode) { return false; }
    public static boolean S_ISLNK(int mode) { return false; }
    public static boolean S_ISREG(int mode) { return false; }
}

/*
 * What the calls an app's native code makes answer at their edges: a missing file, a folder where a file is meant, a closed end, an
 * argument that is none. Each is one line, "name: result" and errno's name where that is -1. The same source is compiled by the NDK as a
 * library (libt_calls.so, run by mg_tests) and as a program of Android's own C library that runs on Linux itself (tools/linux-calls.sh),
 * whose lines are what is expected here: t_calls.inc, with what is meant to differ said beside it.
 *
 * Why. An open of a folder that was not there said "not a directory", and std::filesystem::remove_all, which is in every app that has
 * C++17's, threw at it and ended ArtFlow (report #256): no test had asked. Nothing here is of Megler's own making; it is asked as is.
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <arpa/inet.h>
#include <poll.h>
#include <pthread.h>
#include <sched.h>
#include <semaphore.h>
#include <signal.h>
#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdio_ext.h>
#include <stdlib.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/file.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <sys/select.h>
#include <sys/sendfile.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/time.h>
#include <sys/timerfd.h>
#include <sys/uio.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <wchar.h>

static char *g_out;
static int g_cap, g_len;
static const char *g_dir;

int t_calls_say;                       /* each line on the standard error too, as it comes: for a call that ends the program */

static void put_line(const char *fmt, ...)
{
    va_list ap;
    int n;
    va_start(ap, fmt);
    n = vsnprintf(g_out + g_len, (size_t)(g_cap - g_len), fmt, ap);
    va_end(ap);
    if (n > 0 && n < g_cap - g_len) {
        if (t_calls_say) { if (write(2, g_out + g_len, (size_t)n) < 0) {} }
        g_len += n;
    }
}

static const char *error_name(int e)
{
    static char number[16];
#define E(x) case x: return #x;
    switch (e) {
        E(EPERM) E(ENOENT) E(ESRCH) E(EINTR) E(EIO) E(ENXIO) E(E2BIG) E(ENOEXEC) E(EBADF) E(ECHILD) E(EAGAIN) E(ENOMEM) E(EACCES) E(EFAULT)
        E(EBUSY) E(EEXIST) E(EXDEV) E(ENODEV) E(ENOTDIR) E(EISDIR) E(EINVAL) E(ENFILE) E(EMFILE) E(ENOTTY) E(ETXTBSY) E(EFBIG) E(ENOSPC)
        E(ESPIPE) E(EROFS) E(EMLINK) E(EPIPE) E(EDOM) E(ERANGE) E(EDEADLK) E(ENAMETOOLONG) E(ENOLCK) E(ENOSYS) E(ENOTEMPTY) E(ELOOP)
        E(EPROTO) E(EOVERFLOW) E(EILSEQ) E(ENOTSOCK) E(EDESTADDRREQ) E(EMSGSIZE) E(EPROTOTYPE) E(ENOPROTOOPT) E(EPROTONOSUPPORT)
        E(ESOCKTNOSUPPORT) E(EOPNOTSUPP) E(EAFNOSUPPORT) E(EADDRINUSE) E(EADDRNOTAVAIL) E(ENETUNREACH) E(ECONNABORTED) E(ECONNRESET)
        E(ENOBUFS) E(EISCONN) E(ENOTCONN) E(ETIMEDOUT) E(ECONNREFUSED) E(EHOSTUNREACH) E(EALREADY) E(EINPROGRESS) E(ECANCELED)
    case 0: return "0";
    }
#undef E
    snprintf(number, sizeof(number), "%d", e);
    return number;
}

/* One call: its result, and errno's name for -1. */
static long said(const char *name, long r)
{
    const int e = errno;
    if (r == -1) put_line("%s: -1 %s\n", name, error_name(e));
    else put_line("%s: %ld\n", name, r);
    errno = 0;
    return r;
}
#define R(name, call) (errno = 0, said(name, (long)(call)))
/* One that gives a descriptor: ok, and it is closed. */
#define FD(name, call)                              \
    do {                                            \
        int fd_;                                    \
        errno = 0;                                  \
        fd_ = (int)(call);                          \
        if (fd_ >= 0) {                             \
            put_line("%s: ok\n", name);             \
            close(fd_);                             \
        } else said(name, fd_);                     \
    } while (0)
/* One that gives its error itself (pthread_*, posix_*). */
#define C(name, call) put_line("%s: %s\n", name, error_name((int)(call)))
/* A pointer or none. */
#define PTR(name, call)                                                    \
    do {                                                                   \
        const void *p_;                                                    \
        errno = 0;                                                         \
        p_ = (const void *)(call);                                         \
        if (p_ && p_ != MAP_FAILED) put_line("%s: ok\n", name);            \
        else put_line("%s: none %s\n", name, error_name(errno));           \
    } while (0)

/* A path below the test's folder, in one of eight buffers in turn. */
static const char *P(const char *name)
{
    static char b[8][6000];
    static int k;
    k = (k + 1) % 8;
    snprintf(b[k], sizeof(b[k]), "%s/%s", g_dir, name);
    return b[k];
}

static void put_file(const char *name, const char *text)
{
    const int fd = open(P(name), O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd >= 0) {
        if (write(fd, text, strlen(text)) < 0) put_line("(%s was not written)\n", name);
        close(fd);
    }
}

static long size_of(const char *name)
{
    struct stat st;
    return stat(P(name), &st) == 0 ? (long)st.st_size : -2;
}

static char g_long_name[400], g_long_path[5200];

static void opens(void)
{
    int fd;
    put_file("f", "hello");
    mkdir(P("d"), 0700);
    put_file("d/x", "x");
    R("open missing", open(P("none"), O_RDONLY));
    R("open missing rw", open(P("none"), O_RDWR));
    R("open missing trunc", open(P("none"), O_WRONLY | O_TRUNC));
    R("open missing directory", open(P("none"), O_RDONLY | O_DIRECTORY));
    R("open missing directory nofollow", open(P("none"), O_RDONLY | O_DIRECTORY | O_NOFOLLOW));
    R("open file directory", open(P("f"), O_RDONLY | O_DIRECTORY));
    FD("open dir", open(P("d"), O_RDONLY));
    FD("open dir directory", open(P("d"), O_RDONLY | O_DIRECTORY));
    FD("open dir slash", open(P("d/"), O_RDONLY));
    FD("open dir dot", open(P("d/."), O_RDONLY));
    R("open dir wo", open(P("d"), O_WRONLY));
    R("open dir rw", open(P("d"), O_RDWR));
    R("open dir creat", open(P("d"), O_RDONLY | O_CREAT, 0600));
    R("open dir creat excl", open(P("d"), O_RDWR | O_CREAT | O_EXCL, 0600));
    R("open dir trunc", open(P("d"), O_RDONLY | O_TRUNC));
    R("creat dir", creat(P("d"), 0600));
    R("open file creat excl", open(P("f"), O_RDWR | O_CREAT | O_EXCL, 0600));
    FD("open file nofollow", open(P("f"), O_RDONLY | O_NOFOLLOW));
    FD("open new creat excl", open(P("n1"), O_RDWR | O_CREAT | O_EXCL, 0600));
    FD("open new creat read only", open(P("n2"), O_RDONLY | O_CREAT, 0600));
    R("open new in missing dir", open(P("none/n"), O_RDWR | O_CREAT, 0600));
    R("open new under a file", open(P("f/n"), O_RDWR | O_CREAT, 0600));
    R("open under a file", open(P("f/n"), O_RDONLY));
    R("open file slash", open(P("f/"), O_RDONLY));
    R("open new slash", open(P("n3/"), O_RDWR | O_CREAT, 0600));
    R("open empty", open("", O_RDONLY));
    R("open long name", open(P(g_long_name), O_RDONLY));
    R("open long name creat", open(P(g_long_name), O_RDWR | O_CREAT, 0600));
    R("open long path", open(g_long_path, O_RDONLY));
    FD("open dir up", open(P("d/../f"), O_RDONLY));
    FD("open twice slash", open(P("d//x"), O_RDONLY));
    FD("open file rdonly trunc", open(P("n1"), O_RDONLY | O_TRUNC));
    R("openat bad fd", openat(999, "f", O_RDONLY));
    FD("openat bad fd absolute", openat(999, P("f"), O_RDONLY));
    fd = open(P("f"), O_RDONLY);
    R("openat file fd", openat(fd, "x", O_RDONLY));
    close(fd);
    fd = open(P("d"), O_RDONLY);
    FD("openat dir fd", openat(fd, "x", O_RDONLY));
    R("openat dir fd missing", openat(fd, "y", O_RDONLY));
    R("openat dir fd empty", openat(fd, "", O_RDONLY));
    FD("openat dir fd up", openat(fd, "../f", O_RDONLY));
    close(fd);
    R("close closed", close(fd));
    R("close bad", close(-1));
}

static void stats(void)
{
    struct stat st;
    struct statvfs v;
    int fd;
    R("stat missing", stat(P("none"), &st));
    R("stat under a file", stat(P("f/x"), &st));
    R("stat file slash", stat(P("f/"), &st));
    R("stat dir slash", stat(P("d/"), &st));
    R("stat empty", stat("", &st));
    R("stat long name", stat(P(g_long_name), &st));
    R("lstat missing", lstat(P("none"), &st));
    R("fstat bad", fstat(999, &st));
    if (R("stat file", stat(P("f"), &st)) == 0)
        put_line("stat file is: file %d dir %d mode %o size %ld links %ld\n", S_ISREG(st.st_mode), S_ISDIR(st.st_mode), (unsigned)(st.st_mode & 0777), (long)st.st_size,
                 (long)st.st_nlink);
    if (R("stat dir", stat(P("d"), &st)) == 0)
        put_line("stat dir is: file %d dir %d mode %o\n", S_ISREG(st.st_mode), S_ISDIR(st.st_mode), (unsigned)(st.st_mode & 0777));
    fd = open(P("d"), O_RDONLY);
    if (R("fstat dir", fstat(fd, &st)) == 0) put_line("fstat dir is: dir %d\n", S_ISDIR(st.st_mode));
    R("fstatat empty", fstatat(fd, "", &st, 0));
    R("fstatat empty path flag", fstatat(fd, "", &st, 0x1000));
    R("fstatat bad flag", fstatat(fd, "x", &st, 0x40000));
    R("fstatat", fstatat(fd, "x", &st, 0));
    R("fstatat nofollow", fstatat(fd, "x", &st, AT_SYMLINK_NOFOLLOW));
    R("faccessat", faccessat(fd, "x", R_OK, 0));
    R("faccessat missing", faccessat(fd, "y", F_OK, 0));
    close(fd);
    R("access missing", access(P("none"), F_OK));
    R("access file", access(P("f"), F_OK));
    R("access file rw", access(P("f"), R_OK | W_OK));
    R("access file x", access(P("f"), X_OK));
    R("access dir x", access(P("d"), X_OK));
    R("access bad mode", access(P("f"), 8));
    R("access under a file", access(P("f/x"), F_OK));
    R("statvfs missing", statvfs(P("none"), &v));
    R("statvfs", statvfs(P("d"), &v));
    R("fstatvfs bad", fstatvfs(999, &v));
    R("chmod missing", chmod(P("none"), 0600));
    R("chmod file", chmod(P("f"), 0640));
    R("stat file", stat(P("f"), &st));
    put_line("chmod 640 is: %o\n", (unsigned)(st.st_mode & 0777));
    R("chmod file read only", chmod(P("f"), 0400));
    R("open read only file rw", open(P("f"), O_RDWR));
    R("access read only file w", access(P("f"), W_OK));
    R("chmod file back", chmod(P("f"), 0600));
    R("fchmod bad", fchmod(999, 0600));
    R("umask", umask(077));
}

static void folders(void)
{
    char here[PATH_MAX], *w;
    int fd;
    mkdir(P("full"), 0700);
    put_file("full/a", "a");
    R("mkdir existing", mkdir(P("d"), 0700));
    R("mkdir over file", mkdir(P("f"), 0700));
    R("mkdir missing parent", mkdir(P("none/a"), 0700));
    R("mkdir under a file", mkdir(P("f/a"), 0700));
    R("mkdir empty", mkdir("", 0700));
    R("mkdir slash", mkdir(P("e1/"), 0700));
    R("mkdir dot", mkdir(P("."), 0700));
    R("mkdir long", mkdir(P(g_long_name), 0700));
    R("mkdirat bad fd", mkdirat(999, "a", 0700));
    R("rmdir missing", rmdir(P("none")));
    R("rmdir file", rmdir(P("f")));
    R("rmdir full", rmdir(P("full")));
    R("rmdir dot", rmdir(P("e1/.")));
    R("rmdir up", rmdir(P("full/..")));
    R("rmdir under a file", rmdir(P("f/a")));
    R("rmdir slash", rmdir(P("e1/")));
    R("rmdir empty", rmdir(""));
    R("unlink missing", unlink(P("none")));
    R("unlink dir", unlink(P("d")));
    R("unlink file slash", unlink(P("f/")));
    R("unlink under a file", unlink(P("f/a")));
    R("unlink empty", unlink(""));
    R("unlinkat dir no flag", unlinkat(AT_FDCWD, P("d"), 0));
    R("unlinkat file as dir", unlinkat(AT_FDCWD, P("f"), AT_REMOVEDIR));
    R("remove missing", remove(P("none")));
    R("remove full", remove(P("full")));
    mkdir(P("e2"), 0700);
    R("remove dir", remove(P("e2")));
    put_file("g", "g");
    R("remove file", remove(P("g")));
    R("chdir missing", chdir(P("none")));
    R("chdir file", chdir(P("f")));
    R("chdir empty", chdir(""));
    R("chdir", chdir(P("d")));
    FD("open relative", open("x", O_RDONLY));
    FD("open relative dot", open("./x", O_RDONLY));
    FD("open relative up", open("../f", O_RDONLY));
    w = getcwd(here, sizeof(here));
    put_line("getcwd: %s\n", w && !strcmp(w, P("d")) ? "the folder" : w ? "another" : "none");
    PTR("getcwd small", getcwd(here, 2));
    PTR("getcwd nothing", getcwd(here, 0));
    fd = open(g_dir, O_RDONLY);
    R("fchdir", fchdir(fd));
    close(fd);
    fd = open(P("f"), O_RDONLY);
    R("fchdir file", fchdir(fd));
    close(fd);
    R("fchdir bad", fchdir(999));
    PTR("realpath missing", realpath(P("none"), here));
    PTR("realpath under a file", realpath(P("f/a"), here));
    PTR("realpath empty", realpath("", here));
    w = realpath(P("d/.././d//x"), here);
    put_line("realpath: %s\n", w && !strcmp(w, P("d/x")) ? "right" : w ? w : "none");
    chdir("/");
}

static void renames(void)
{
    mkdir(P("r1"), 0700);
    mkdir(P("r2"), 0700);
    put_file("r2/in", "x");
    put_file("a", "aa");
    put_file("b", "bbb");
    R("rename missing", rename(P("none"), P("z")));
    R("rename to missing dir", rename(P("a"), P("none/z")));
    R("rename under a file", rename(P("a"), P("b/z")));
    R("rename file over dir", rename(P("a"), P("r1")));
    R("rename dir over file", rename(P("r1"), P("a")));
    R("rename dir over full", rename(P("r1"), P("r2")));
    R("rename dir into itself", rename(P("r1"), P("r1/in")));
    R("rename dir into its child", rename(P("r2"), P("r2/in2")));
    R("rename same", rename(P("a"), P("a")));
    R("rename empty from", rename("", P("z")));
    R("rename empty to", rename(P("a"), ""));
    R("rename file slash", rename(P("a"), P("z/")));
    R("rename dir slash", rename(P("r1"), P("r3/")));
    R("rename file over file", rename(P("a"), P("b")));
    put_line("rename file over file left: %ld %ld\n", size_of("a"), size_of("b"));
    mkdir(P("r4"), 0700);
    R("rename full over empty dir", rename(P("r2"), P("r4")));
    put_line("rename full over empty dir left: %ld\n", size_of("r4/in"));
    R("rename dir case", rename(P("r4"), P("R4")));
    put_file("k", "k");
    put_file("l", "ll");
    R("rename read only over", (chmod(P("l"), 0400), rename(P("k"), P("l"))));
    put_line("rename read only over left: %ld\n", size_of("l"));
    R("renameat bad fd", renameat(999, "a", AT_FDCWD, P("z")));
}

static void links(void)
{
    char to[100];
    struct stat st;
    ssize_t n;
    R("readlink file", readlink(P("f"), to, sizeof(to)));
    R("readlink missing", readlink(P("none"), to, sizeof(to)));
    R("readlink dir", readlink(P("d"), to, sizeof(to)));
    R("symlink", symlink("f", P("s1")));
    R("symlink over", symlink("f", P("f")));
    R("symlink missing dir", symlink("f", P("none/s")));
    n = readlink(P("s1"), to, sizeof(to));
    put_line("readlink symlink: %ld %.*s\n", (long)n, n > 0 ? (int)n : 0, to);
    if (lstat(P("s1"), &st) == 0) put_line("lstat symlink is: link %d size %ld\n", S_ISLNK(st.st_mode), (long)st.st_size);
    FD("open symlink", open(P("s1"), O_RDONLY));
    R("open symlink nofollow", open(P("s1"), O_RDONLY | O_NOFOLLOW));
    symlink("nowhere", P("s2"));
    R("open symlink to nothing", open(P("s2"), O_RDONLY));
    R("stat symlink to nothing", stat(P("s2"), &st));
    symlink("s3", P("s3"));
    R("open symlink to itself", open(P("s3"), O_RDONLY));
    symlink("d", P("s4"));
    FD("open through symlink", open(P("s4/x"), O_RDONLY));
    R("rmdir symlink", rmdir(P("s4")));
    R("unlink symlink", unlink(P("s1")));
    put_line("unlink symlink left: %ld\n", size_of("f"));
    unlink(P("s2")); unlink(P("s3")); unlink(P("s4"));
    R("link", link(P("f"), P("h1")));
    if (stat(P("f"), &st) == 0) put_line("link is: links %ld\n", (long)st.st_nlink);
    R("link over", link(P("f"), P("d")));
    R("link missing", link(P("none"), P("h2")));
    R("link dir", link(P("d"), P("h3")));
    unlink(P("h1"));
}

static void bytes(void)
{
    char b[64];
    struct iovec io[2];
    struct stat st;
    off_t at = 0;
    int fd, ro, wo, dir, p[2], out;
    put_file("t", "0123456789");
    R("truncate missing", truncate(P("none"), 1));
    R("truncate dir", truncate(P("d"), 1));
    R("truncate negative", truncate(P("t"), -1));
    R("truncate grow", truncate(P("t"), 20));
    put_line("truncate grow left: %ld\n", size_of("t"));
    ro = open(P("t"), O_RDONLY);
    wo = open(P("t"), O_WRONLY);
    dir = open(P("d"), O_RDONLY);
    R("pread grown", pread(ro, b, 1, 15));
    put_line("pread grown is: %d\n", b[0]);
    R("ftruncate read only", ftruncate(ro, 5));
    R("ftruncate negative", ftruncate(wo, -5));
    R("ftruncate dir", ftruncate(dir, 5));
    R("ftruncate bad", ftruncate(999, 5));
    R("ftruncate", ftruncate(wo, 10));
    R("read dir", read(dir, b, 10));
    R("write dir", write(dir, b, 10));
    R("read write only", read(wo, b, 10));
    R("write read only", write(ro, b, 10));
    R("read bad", read(999, b, 10));
    R("write bad", write(999, b, 10));
    R("read none", read(ro, b, 0));
    R("read all", read(ro, b, 64));
    R("read at end", read(ro, b, 64));
    R("pread negative", pread(ro, b, 1, -1));
    R("pread past end", pread(ro, b, 1, 1000));
    R("pwrite negative", pwrite(wo, b, 1, -1));
    R("lseek negative", lseek(ro, -1, SEEK_SET));
    R("lseek past", lseek(ro, 100, SEEK_SET));
    R("read past end", read(ro, b, 10));
    R("lseek end", lseek(ro, 0, SEEK_END));
    R("lseek before start", lseek(ro, -100, SEEK_END));
    R("lseek cur", lseek(ro, -3, SEEK_CUR));
    R("lseek whence", lseek(ro, 0, 99));
    R("lseek bad", lseek(999, 0, SEEK_SET));
    R("lseek data", lseek(ro, 0, 3));
    R("lseek hole", lseek(ro, 0, 4));
    R("lseek data at end", lseek(ro, 10, 3));
    R("pwrite far", pwrite(wo, "z", 1, 30));
    R("pread gap", pread(ro, b, 1, 20));
    put_line("pread gap is: %d, size %ld\n", b[0], size_of("t"));
    io[0].iov_base = b; io[0].iov_len = 3; io[1].iov_base = b + 3; io[1].iov_len = 4;
    lseek(ro, 0, SEEK_SET);
    R("readv", readv(ro, io, 2));
    R("readv none", readv(ro, io, 0));
    R("readv negative", readv(ro, io, -1));
    R("readv too many", readv(ro, io, 1025));
    R("writev read only", writev(ro, io, 2));
    fd = open(P("t"), O_RDWR | O_APPEND);
    lseek(fd, 0, SEEK_SET);
    R("append write", write(fd, "++", 2));
    put_line("append write left: %ld at %ld\n", size_of("t"), (long)lseek(fd, 0, SEEK_CUR));
    R("append pwrite", pwrite(fd, "--", 2, 0));
    put_line("append pwrite left: %ld\n", size_of("t"));
    close(fd);
    R("fsync", fsync(wo));
    R("fsync read only", fsync(ro));
    R("fsync dir", fsync(dir));
    R("fsync bad", fsync(999));
    R("fdatasync", fdatasync(wo));
    R("flock", flock(ro, LOCK_EX | LOCK_NB));
    R("flock another", flock(wo, LOCK_EX | LOCK_NB));
    R("flock shared another", flock(wo, LOCK_SH | LOCK_NB));
    R("flock unlock", flock(ro, LOCK_UN));
    R("flock after", flock(wo, LOCK_EX | LOCK_NB));
    R("flock bad op", flock(wo, 77));
    R("flock bad", flock(999, LOCK_EX));
    {
        struct flock l;
        memset(&l, 0, sizeof(l));
        l.l_type = F_WRLCK;
        l.l_whence = SEEK_SET;
        R("setlk write on read only", fcntl(ro, F_SETLK, &l));
        R("setlk", fcntl(wo, F_SETLK, &l));
        l.l_type = F_WRLCK;
        fcntl(ro, F_GETLK, &l);
        put_line("getlk own: %d\n", l.l_type == F_UNLCK);
        l.l_type = 99;
        R("setlk bad type", fcntl(wo, F_SETLK, &l));
    }
    out = open(P("o"), O_RDWR | O_CREAT | O_TRUNC, 0600);
    R("sendfile", sendfile(out, ro, &at, 5));
    put_line("sendfile at: %ld, size %ld\n", (long)at, size_of("o"));
    R("sendfile to read only", sendfile(ro, ro, NULL, 5));
    C("posix_fallocate", posix_fallocate(out, 0, 100));
    put_line("posix_fallocate left: %ld\n", size_of("o"));
    C("posix_fallocate read only", posix_fallocate(ro, 0, 100));
    C("posix_fallocate negative", posix_fallocate(out, 0, -1));
    C("posix_fadvise", posix_fadvise(ro, 0, 0, POSIX_FADV_SEQUENTIAL));
    C("posix_fadvise bad", posix_fadvise(999, 0, 0, POSIX_FADV_SEQUENTIAL));
    close(out);
    R("unlink open", unlink(P("t")));
    R("fstat unlinked", fstat(ro, &st));
    put_line("fstat unlinked is: links %ld\n", (long)st.st_nlink);
    R("pread unlinked", pread(ro, b, 5, 0));
    R("stat unlinked", stat(P("t"), &st));
    R("isatty file", isatty(ro) ? 1 : -1);
    R("ioctl FIONREAD file", ioctl(ro, FIONREAD, &out));
    R("ioctl unknown", ioctl(ro, 0x12345, &out));
    close(ro); close(wo); close(dir);
    if (pipe(p) == 0) {
        R("lseek pipe", lseek(p[0], 0, SEEK_CUR));
        R("fsync pipe", fsync(p[1]));
        R("ftruncate pipe", ftruncate(p[1], 0));
        R("pread pipe", pread(p[0], b, 1, 0));
        close(p[0]); close(p[1]);
    }
}

static int by_name(const void *a, const void *b) { return strcmp(*(char *const *)a, *(char *const *)b); }

static void lists(void)
{
    DIR *d;
    struct dirent *e;
    char *names[32];
    int n = 0, k, fd, types = 0;
    long at;
    PTR("opendir missing", opendir(P("none")));
    PTR("opendir file", opendir(P("f")));
    PTR("opendir empty", opendir(""));
    PTR("opendir under a file", opendir(P("f/x")));
    mkdir(P("list"), 0700);
    mkdir(P("list/sub"), 0700);
    put_file("list/one", "1");
    put_file("list/Two", "2");
    d = opendir(P("list"));
    if (d) {
        errno = 0;
        while ((e = readdir(d)) != NULL && n < 32) {
            names[n++] = strdup(e->d_name);
            if (!strcmp(e->d_name, "sub") && e->d_type == DT_DIR) types |= 1;
            if (!strcmp(e->d_name, "one") && e->d_type == DT_REG) types |= 2;
        }
        put_line("readdir end: errno %s, types %d\n", error_name(errno), types);
        qsort(names, (size_t)n, sizeof(names[0]), by_name);
        put_line("readdir:");
        for (k = 0; k < n; k++) { put_line(" %s", names[k]); free(names[k]); }
        put_line("\n");
        rewinddir(d);
        for (n = 0; readdir(d); n++) {}
        put_line("readdir after rewinddir: %d\n", n);
        rewinddir(d);
        readdir(d); readdir(d);
        at = telldir(d);
        e = readdir(d);
        names[0] = e ? strdup(e->d_name) : NULL;
        readdir(d);
        seekdir(d, at);
        e = readdir(d);
        put_line("seekdir: %s\n", e && names[0] && !strcmp(e->d_name, names[0]) ? "the same" : "another");
        free(names[0]);
        fd = dirfd(d);
        put_line("dirfd: %s\n", fd >= 0 && openat(fd, "one", O_RDONLY) >= 0 ? "a folder's" : "none");
        R("closedir", closedir(d));
        R("fcntl closed dirfd", fcntl(fd, F_GETFD));
    }
    fd = open(P("f"), O_RDONLY);
    PTR("fdopendir file", fdopendir(fd));
    close(fd);
    PTR("fdopendir bad", fdopendir(999));
    fd = open(P("list"), O_RDONLY);
    d = fdopendir(fd);
    if (d) {
        for (n = 0; readdir(d); n++) {}
        put_line("fdopendir: %d\n", n);
        closedir(d);
        R("fdopendir closed its fd", fcntl(fd, F_GETFD));
    }
}

static void times(void)
{
    struct timespec t[2];
    struct timeval v[2];
    struct stat st;
    int fd;
    t[0].tv_sec = 1000000000; t[0].tv_nsec = 0; t[1].tv_sec = 1100000000; t[1].tv_nsec = 0;
    R("utimensat missing", utimensat(AT_FDCWD, P("none"), t, 0));
    R("utimensat", utimensat(AT_FDCWD, P("f"), t, 0));
    stat(P("f"), &st);
    put_line("utimensat is: %ld %ld\n", (long)st.st_atime, (long)st.st_mtime);
    t[0].tv_nsec = UTIME_OMIT; t[1].tv_sec = 1200000000;
    R("utimensat omit", utimensat(AT_FDCWD, P("f"), t, 0));
    stat(P("f"), &st);
    put_line("utimensat omit is: %ld %ld\n", (long)st.st_atime, (long)st.st_mtime);
    t[0].tv_nsec = 2000000000;
    R("utimensat bad ns", utimensat(AT_FDCWD, P("f"), t, 0));
    R("utimensat bad flag", utimensat(AT_FDCWD, P("f"), NULL, 0x40000));
    R("utimensat dir", utimensat(AT_FDCWD, P("d"), NULL, 0));
    fd = open(P("f"), O_RDONLY);
    t[0].tv_nsec = 0;
    R("futimens", futimens(fd, t));
    close(fd);
    R("futimens bad", futimens(999, t));
    v[0].tv_sec = v[1].tv_sec = 1300000000; v[0].tv_usec = 0; v[1].tv_usec = 2000000;
    R("utimes bad us", utimes(P("f"), v));
    v[1].tv_usec = 0;
    R("utimes", utimes(P("f"), v));
    R("utimes missing", utimes(P("none"), v));
}

static void temps(void)
{
    char b[600];
    int fd;
    strcpy(b, P("tmpXXXXXX"));
    FD("mkstemp", mkstemp(b));
    put_line("mkstemp named: %d\n", strstr(b, "XXXXXX") == NULL);
    unlink(b);
    strcpy(b, P("tmpXXX"));
    R("mkstemp short", mkstemp(b));
    strcpy(b, P("none/tmpXXXXXX"));
    R("mkstemp missing dir", mkstemp(b));
    strcpy(b, P("dirXXXXXX"));
    PTR("mkdtemp", mkdtemp(b));
    rmdir(b);
    strcpy(b, P("dirXX"));
    PTR("mkdtemp short", mkdtemp(b));
    strcpy(b, P("tmpXXXXXX.txt"));
    FD("mkstemps", mkstemps(b, 4));
    unlink(b);
    strcpy(b, P("tmpXXXXXX"));
    fd = mkostemp(b, O_APPEND | O_CLOEXEC);
    put_line("mkostemp is: append %d cloexec %d\n", (fcntl(fd, F_GETFL) & O_APPEND) != 0, fcntl(fd, F_GETFD));
    close(fd);
    unlink(b);
}

static void streams(void)
{
    char b[64];
    FILE *f;
    int fd, c;
    PTR("fopen missing", fopen(P("none"), "r"));
    PTR("fopen missing r+", fopen(P("none"), "r+"));
    PTR("fopen dir w", fopen(P("d"), "w"));
    PTR("fopen dir r+", fopen(P("d"), "r+"));
    PTR("fopen bad mode", fopen(P("f"), "z"));
    PTR("fopen missing dir w", fopen(P("none/a"), "w"));
    PTR("fopen excl", fopen(P("f"), "wx"));
    f = fopen(P("d"), "r");
    if (f) {
        errno = 0;
        c = fgetc(f);
        put_line("fgetc of a dir: %d %s, ferror %d\n", c, error_name(errno), ferror(f) != 0);
        fclose(f);
    } else put_line("fopen dir r: none %s\n", error_name(errno));
    put_file("s", "line one\nline two\n");
    f = fopen(P("s"), "r");
    if (f) {
        errno = 0;
        put_line("fwrite to a reader: %d", (int)fwrite("x", 1, 1, f));
        put_line(" %s, ferror %d\n", error_name(errno), ferror(f) != 0);
        clearerr(f);
        put_line("fgets: %s", fgets(b, sizeof(b), f));
        put_line("ftell: %ld\n", ftell(f));
        R("fseek negative", fseek(f, -100, SEEK_CUR));
        R("fseek whence", fseek(f, 0, 99));
        c = ungetc('Q', f);
        put_line("ungetc: %d", c);
        c = fgetc(f);
        put_line(" %d\n", c);
        fseek(f, 0, SEEK_END);
        c = fgetc(f);
        put_line("at end: %d feof %d\n", c, feof(f) != 0);
        fclose(f);
    }
    f = fopen(P("s"), "a+");
    if (f) {
        put_line("a+ reads: %d", fgetc(f));
        fseek(f, 0, SEEK_SET);
        fputs("!", f);
        fflush(f);
        put_line(", writes at the end: %ld, size %ld\n", ftell(f), size_of("s"));
        fclose(f);
    }
    fd = open(P("s"), O_RDONLY);
    PTR("fdopen w of read only", fdopen(fd, "w"));
    PTR("fdopen bad", fdopen(999, "r"));
    close(fd);
    f = tmpfile();
    put_line("tmpfile: %d\n", f != NULL);
    if (f) fclose(f);
}

/* What a file is now, its line ends said as '/'. */
static void say_file(const char *what, const char *name)
{
    char b[200];
    const int fd = open(P(name), O_RDONLY);
    int n = fd < 0 ? -1 : (int)read(fd, b, sizeof(b) - 1), i;
    if (fd >= 0) close(fd);
    if (n >= 0) b[n] = 0;
    for (i = 0; i < n; i++) if (b[i] == '\n') b[i] = '/'; else if (!b[i]) b[i] = '0';
    put_line("%s: %d \"%s\"\n", what, n, n >= 0 ? b : "");
}

/* What is in a stream's buffer, and which way it is turned. */
static void say_stream(const char *what, FILE *f)
{
    put_line("%s: pending %d size %d reading %d writing %d lines %d end %d error %d place %ld\n", what, __fwriting(f) ? (int)__fpending(f) : 0, (int)__fbufsize(f), __freading(f) != 0,
             __fwriting(f) != 0, __flbf(f) != 0, feof(f) != 0, ferror(f) != 0, ftell(f));
}

/* The streams' buffers, call after call: what is on the disk when, what a turn from reading to writing does, what is given back, and where the stream says it is. */
static void more_streams(void)
{
    static char big[20000];
    char b[64], *line = NULL, *mem = NULL;
    wchar_t w[16];
    size_t cap = 0, msize = 0;
    fpos_t place;
    FILE *f, *same;
    int i, x, y, fd;
    for (i = 0; i < (int)sizeof(big); i++) big[i] = (char)('a' + i % 26);

    f = fopen(P("w"), "w");
    put_line("fwide at first: %d\n", fwide(f, 0));
    fputs("abc", f);
    put_line("in the buffer: on disk %ld\n", size_of("w"));
    say_stream("a writer", f);
    put_line("said its place: on disk %ld\n", size_of("w"));
    put_line("fwide after bytes: %d, asked for wide %d\n", fwide(f, 0), fwide(f, 1));
    R("fflush", fflush(f));
    put_line("flushed: on disk %ld\n", size_of("w"));
    put_line("a big one: %d", (int)fwrite(big, 1, 4096 + 10, f));
    put_line(", on disk %ld\n", size_of("w"));
    put_line("more: %d", (int)fwrite(big, 1, 4000, f));
    put_line(", on disk %ld\n", size_of("w"));
    put_line("and more: %d", (int)fwrite(big, 1, 200, f));
    put_line(", on disk %ld\n", size_of("w"));
    R("fgetc of a writer", fgetc(f));
    put_line("ferror: %d\n", ferror(f) != 0);
    clearerr(f);
    R("ungetc to a writer", ungetc('x', f));
    R("fclose", fclose(f));
    put_line("closed: on disk %ld\n", size_of("w"));
    R("fclose again", fclose(f));

    f = fopen(P("w"), "w");
    R("setvbuf lines", setvbuf(f, NULL, _IOLBF, 0));
    fputs("one\ntwo", f);
    put_line("by lines: on disk %ld\n", size_of("w"));
    fputc('\n', f);
    put_line("a line's end: on disk %ld\n", size_of("w"));
    fputs("x\ny\nz", f);
    put_line("three lines: on disk %ld\n", size_of("w"));
    say_stream("by lines", f);
    R("setvbuf none", setvbuf(f, NULL, _IONBF, 0));
    fputc('q', f);
    put_line("no buffer: on disk %ld\n", size_of("w"));
    say_stream("no buffer", f);
    R("setvbuf bad", setvbuf(f, NULL, 7, 0));
    R("setvbuf own", setvbuf(f, b, _IOFBF, 8));
    fputs("12345", f);
    put_line("five of eight: on disk %ld\n", size_of("w"));
    fputs("6789", f);
    put_line("nine: on disk %ld\n", size_of("w"));
    say_stream("a buffer of eight", f);
    fpurge(f);
    say_stream("purged", f);
    fclose(f);
    say_file("what it wrote", "w");

    put_file("s", "line one\nline two\nline three\n");
    f = fopen(P("s"), "r");
    say_stream("a reader", f);
    put_line("fgetc: %d\n", fgetc(f));
    say_stream("read one", f);
    for (i = 0; i < 6; i++) ungetc('A' + i, f);
    say_stream("given back six", f);
    put_line("fgets of eight: %s\n", fgets(b, 8, f));
    put_line("fgets of one: %d", fgets(b, 1, f) == b);
    put_line(" \"%s\"\n", b);
    ungetc('?', f);
    put_line("fread over it: %d", (int)fread(b, 1, 5, f));
    put_line(" %.5s\n", b);
    say_stream("read over it", f);
    R("fflush of a reader", fflush(f));
    R("fputc to a reader", fputc('x', f));
    put_line("ferror after it: %d\n", ferror(f) != 0);
    clearerr(f);
    fgetpos(f, &place);
    put_line("getline: %d", (int)getline(&line, &cap, f));
    put_line(" %s", line);
    put_line("cap: %d\n", (int)cap);
    put_line("getline: %d", (int)getline(&line, &cap, f));
    put_line(" %s", line);
    R("getline at the end", getline(&line, &cap, f));
    say_stream("at the end", f);
    ungetc('u', f);
    say_stream("given back at the end", f);
    put_line("that: %d\n", fgetc(f));
    R("fsetpos", fsetpos(f, &place));
    put_line("getdelim: %d", (int)getdelim(&line, &cap, 'w', f));
    for (i = 0; line[i]; i++) if (line[i] == '\n') line[i] = '/';
    put_line(" %s\n", line);
    rewind(f);
    say_stream("rewound", f);
    x = y = 0;
    put_line("fseek 5: %d", fseek(f, 5, SEEK_SET));
    put_line(" then %d\n", fgetc(f));
    R("fseek before the end", fseek(f, -6, SEEK_END));
    put_line("fgets: %s", fgets(b, sizeof(b), f));
    fclose(f);

    put_file("n", "12 abc 0x1f end");
    f = fopen(P("n"), "r");
    put_line("fscanf: %d", fscanf(f, "%d", &x));
    put_line(" %d, at %ld\n", x, ftell(f));
    put_line("fscanf: %d", fscanf(f, "%d", &y));
    put_line(" at %ld", ftell(f));
    put_line(", next %d\n", fgetc(f));
    put_line("fscanf: %d", fscanf(f, "%3s %i", b, &y));
    put_line(" %s %d, at %ld\n", b, y, ftell(f));
    fclose(f);

    put_file("u", "0123456789");
    f = fopen(P("u"), "r+");
    fread(b, 1, 3, f);
    put_line("read three, written: %d\n", fputs("XY", f));
    say_stream("turned to writing", f);
    fclose(f);
    say_file("read, then written with no fseek", "u");
    put_file("u", "0123456789");
    f = fopen(P("u"), "r+");
    fputs("AB", f);
    put_line("written two, read: %d\n", fgetc(f));
    say_stream("turned to reading", f);
    fseek(f, 0, SEEK_CUR);
    fputs("CD", f);
    fclose(f);
    say_file("written, read, sought, written", "u");
    f = fopen(P("u"), "r+");
    fseek(f, 14, SEEK_SET);
    fputc('!', f);
    fclose(f);
    say_file("past the end", "u");
    f = fopen(P("u"), "a");
    put_line("an appender stands at: %ld\n", ftell(f));
    fputs("+", f);
    fseek(f, 0, SEEK_SET);
    fputs("-", f);
    fclose(f);
    say_file("appended", "u");
    f = fopen(P("u"), "w+");
    fputs("rewritten", f);
    rewind(f);
    put_line("w+: %s\n", fgets(b, sizeof(b), f));
    fclose(f);

    f = fopen(P("u"), "r");
    fd = fileno(f);
    fgetc(f);
    same = freopen(P("s"), "r", f);
    put_line("freopen: the same %d, its descriptor %d\n", same == f, same && fileno(same) == fd);
    put_line("it reads: %s", fgets(b, sizeof(b), f));
    fclose(f);
    f = fopen(P("u"), "r");
    PTR("freopen of none", freopen(P("none"), "r", f));
    R("fclose after it", fclose(f));

    f = fopen(P("t"), "w+");
    fputwc(0x416, f);
    fputws(L"w\x20ac", f);
    put_line("wide: turned %d\n", fwide(f, 0));
    rewind(f);
    put_line("fgetwc: %x\n", (unsigned)fgetwc(f));
    put_line("ungetwc: %x", (unsigned)ungetwc(0x20ac, f));
    put_line(" %x\n", (unsigned)fgetwc(f));
    w[0] = 0;
    fgetws(w, 16, f);
    put_line("fgetws: %x %x %x\n", (unsigned)w[0], (unsigned)w[1], (unsigned)w[2]);
    fclose(f);

    f = open_memstream(&mem, &msize);
    fputs("hello", f);
    fflush(f);
    put_line("open_memstream: %s %d\n", mem, (int)msize);
    fseek(f, 1, SEEK_SET);
    fputs("EL", f);
    fflush(f);
    put_line("written over: %s %d, at %ld\n", mem, (int)msize, ftell(f));
    fseek(f, 0, SEEK_END);
    fputs("!", f);
    fclose(f);
    put_line("closed: %s %d\n", mem, (int)msize);
    free(mem);
    free(line);

    strcpy(b, "in memory");
    f = fmemopen(b, sizeof("in memory") - 1, "r");
    put_line("fmemopen: %d", fgetc(f));
    fseek(f, -2, SEEK_END);
    put_line(" %d %d", fgetc(f), fgetc(f));
    put_line(" %d, end %d\n", fgetc(f), feof(f) != 0);
    fclose(f);
}

static void descriptors(void)
{
    char b[8];
    int fd = open(P("s"), O_RDONLY), two, wo = open(P("s"), O_WRONLY | O_APPEND | O_NONBLOCK), p[2];
    R("dup bad", dup(999));
    R("dup2 same", dup2(fd, fd) == fd);
    R("dup2 bad", dup2(999, 999));
    R("dup2 bad to good", dup2(999, fd));
    R("dup2 negative", dup2(fd, -1));
    R("dup3 same", dup3(fd, fd, 0));
    R("dup3 bad flag", dup3(fd, 100, 0x40000));
    two = dup(fd);
    read(fd, b, 3);
    R("dup shares the place", lseek(two, 0, SEEK_CUR));
    close(two);
    two = fcntl(fd, F_DUPFD, 200);
    put_line("F_DUPFD 200: %d\n", two >= 200);
    R("F_GETFD", fcntl(two, F_GETFD));
    close(two);
    two = fcntl(fd, F_DUPFD_CLOEXEC, 200);
    R("F_GETFD cloexec", fcntl(two, F_GETFD));
    R("F_SETFD", fcntl(two, F_SETFD, 0));
    R("F_GETFD after", fcntl(two, F_GETFD));
    close(two);
    R("F_DUPFD negative", fcntl(fd, F_DUPFD, -1));
    put_line("F_GETFL read only: %d %d\n", fcntl(fd, F_GETFL) & O_ACCMODE, (fcntl(fd, F_GETFL) & (O_APPEND | O_NONBLOCK)) != 0);
    put_line("F_GETFL write only: %d %d %d\n", fcntl(wo, F_GETFL) & O_ACCMODE, (fcntl(wo, F_GETFL) & O_APPEND) != 0, (fcntl(wo, F_GETFL) & O_NONBLOCK) != 0);
    put_line("F_GETFL no creation flags: %d\n", (fcntl(wo, F_GETFL) & (O_CREAT | O_TRUNC | O_EXCL)) != 0);
    R("F_SETFL", fcntl(wo, F_SETFL, 0));
    put_line("F_GETFL after: %d %d %d\n", fcntl(wo, F_GETFL) & O_ACCMODE, (fcntl(wo, F_GETFL) & O_APPEND) != 0, (fcntl(wo, F_GETFL) & O_NONBLOCK) != 0);
    R("fcntl bad", fcntl(999, F_GETFL));
    R("fcntl unknown", fcntl(fd, 7777, 0));
    close(wo);
    R("pipe2 bad flag", pipe2(p, 0x40000));
    if (R("pipe2", pipe2(p, O_NONBLOCK | O_CLOEXEC)) == 0) {
        static char big[70000];
        int k;
        R("pipe read empty", read(p[0], b, 1));
        R("pipe write", write(p[1], "abc", 3));
        R("ioctl FIONREAD pipe", ioctl(p[0], FIONREAD, &k));
        put_line("FIONREAD pipe is: %d\n", k);
        R("pipe read some", read(p[0], b, 8));
        R("pipe read other end", read(p[1], b, 1));
        R("pipe write other end", write(p[0], b, 1));
        R("pipe fill", write(p[1], big, sizeof(big)));
        R("pipe write full", write(p[1], b, 1));
        close(p[1]);
        while (read(p[0], big, sizeof(big)) > 0) {}
        R("pipe read closed", read(p[0], b, 1));
        close(p[0]);
    }
    signal(SIGPIPE, SIG_IGN);
    if (pipe(p) == 0) {
        close(p[0]);
        R("pipe write closed", write(p[1], "a", 1));
        close(p[1]);
    }
    close(fd);
}

static int polled(int fd, short events, short *re)
{
    struct pollfd q = { fd, events, 0 };
    const int r = poll(&q, 1, 0);
    *re = q.revents;
    return r;
}

static void waits(void)
{
    struct epoll_event ev, got[4];
    struct itimerspec it;
    struct timeval tv = { 0, 0 };
    fd_set set;
    uint64_t v;
    short re;
    int fd = open(P("s"), O_RDWR), p[2], e, x, t, r;
    r = polled(fd, POLLIN | POLLOUT, &re);
    put_line("poll file: %d in %d out %d\n", r, (re & POLLIN) != 0, (re & POLLOUT) != 0);
    r = polled(999, POLLIN, &re);
    put_line("poll bad: %d nval %d\n", r, re == POLLNVAL);
    r = polled(-1, POLLIN, &re);
    put_line("poll negative: %d %d\n", r, re);
    pipe(p);
    r = polled(p[0], POLLIN, &re);
    put_line("poll empty pipe: %d %d\n", r, re);
    r = polled(p[1], POLLOUT, &re);
    put_line("poll pipe out: %d %d\n", r, re == POLLOUT);
    write(p[1], "a", 1);
    close(p[1]);
    r = polled(p[0], POLLIN, &re);
    put_line("poll closed pipe with data: %d in %d hup %d\n", r, (re & POLLIN) != 0, (re & POLLHUP) != 0);
    read(p[0], &v, 1);
    r = polled(p[0], POLLIN, &re);
    put_line("poll closed pipe: %d in %d hup %d\n", r, (re & POLLIN) != 0, (re & POLLHUP) != 0);
    close(p[0]);
    pipe(p);
    close(p[0]);
    r = polled(p[1], POLLOUT, &re);
    put_line("poll pipe without a reader: %d out %d err %d\n", r, (re & POLLOUT) != 0, (re & POLLERR) != 0);
    close(p[1]);
    FD_ZERO(&set);
    e = dup(fd);
    close(e);
    FD_SET(e, &set);
    R("select bad", select(e + 1, &set, NULL, NULL, &tv));
    R("select negative", select(-1, NULL, NULL, NULL, &tv));
    tv.tv_sec = -1;
    R("select negative time", select(0, NULL, NULL, NULL, &tv));

    R("eventfd bad flag", eventfd(0, 0x40000));
    x = eventfd(0, EFD_NONBLOCK);
    R("eventfd read empty", read(x, &v, 8));
    R("eventfd read short", read(x, &v, 4));
    v = 5;
    R("eventfd write", write(x, &v, 8));
    R("eventfd write short", write(x, &v, 4));
    v = ~0ull;
    R("eventfd write all ones", write(x, &v, 8));
    v = ~0ull - 1;
    R("eventfd write too much", write(x, &v, 8));
    R("eventfd read", read(x, &v, 8));
    put_line("eventfd read is: %d\n", (int)v);

    R("epoll_create none", epoll_create(0));
    R("epoll_create1 bad flag", epoll_create1(0x40000));
    e = epoll_create1(0);
    memset(&ev, 0, sizeof(ev));
    ev.events = EPOLLIN;
    R("epoll add file", epoll_ctl(e, EPOLL_CTL_ADD, fd, &ev));
    R("epoll add bad", epoll_ctl(e, EPOLL_CTL_ADD, 999, &ev));
    R("epoll add itself", epoll_ctl(e, EPOLL_CTL_ADD, e, &ev));
    R("epoll add", epoll_ctl(e, EPOLL_CTL_ADD, x, &ev));
    R("epoll add twice", epoll_ctl(e, EPOLL_CTL_ADD, x, &ev));
    R("epoll unknown op", epoll_ctl(e, 77, x, &ev));
    R("epoll on a file", epoll_ctl(fd, EPOLL_CTL_ADD, x, &ev));
    R("epoll wait none", epoll_wait(e, got, 4, 0));
    R("epoll wait no room", epoll_wait(e, got, 0, 0));
    R("epoll wait bad", epoll_wait(999, got, 4, 0));
    R("epoll del", epoll_ctl(e, EPOLL_CTL_DEL, x, NULL));
    R("epoll del again", epoll_ctl(e, EPOLL_CTL_DEL, x, NULL));
    R("epoll mod missing", epoll_ctl(e, EPOLL_CTL_MOD, x, &ev));
    R("epoll read", read(e, &v, 8));
    close(e);
    close(x);

    R("timerfd bad clock", timerfd_create(99, 0));
    R("timerfd bad flag", timerfd_create(CLOCK_MONOTONIC, 0x40000));
    t = timerfd_create(CLOCK_MONOTONIC, TFD_NONBLOCK);
    R("timerfd read unset", read(t, &v, 8));
    R("timerfd write", write(t, &v, 8));
    memset(&it, 0, sizeof(it));
    it.it_value.tv_nsec = 1000000000;
    R("timerfd bad ns", timerfd_settime(t, 0, &it, NULL));
    it.it_value.tv_nsec = 1000000;
    R("timerfd set", timerfd_settime(t, 0, &it, NULL));
    usleep(20000);
    R("timerfd read short", read(t, &v, 4));
    R("timerfd read", read(t, &v, 8));
    put_line("timerfd read is: %d\n", (int)v);
    R("timerfd gettime on a file", timerfd_gettime(fd, &it));
    close(t);
    close(fd);
}

static void memory(void)
{
    const size_t page = (size_t)sysconf(_SC_PAGESIZE);
    int ro = open(P("s"), O_RDONLY), wo = open(P("s"), O_WRONLY), dir = open(P("d"), O_RDONLY);
    char *m, *g;
    unsigned char seen[4];
    PTR("mmap none", mmap(NULL, 0, PROT_READ, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0));
    PTR("mmap no kind", mmap(NULL, page, PROT_READ, MAP_ANONYMOUS, -1, 0));
    PTR("mmap bad fd", mmap(NULL, page, PROT_READ, MAP_PRIVATE, 999, 0));
    PTR("mmap offset", mmap(NULL, page, PROT_READ, MAP_PRIVATE, ro, 100));
    PTR("mmap write only", mmap(NULL, page, PROT_READ, MAP_PRIVATE, wo, 0));
    PTR("mmap shared write of read only", mmap(NULL, page, PROT_READ | PROT_WRITE, MAP_SHARED, ro, 0));
    PTR("mmap private write of read only", mmap(NULL, page, PROT_READ | PROT_WRITE, MAP_PRIVATE, ro, 0));
    PTR("mmap dir", mmap(NULL, page, PROT_READ, MAP_PRIVATE, dir, 0));
    PTR("mmap fixed odd", mmap((void *)0x12345, page, PROT_READ, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0));
    PTR("mmap too much", mmap(NULL, (size_t)15 << (sizeof(size_t) * 8 - 4), PROT_READ, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0));
    m = (char *)mmap(NULL, 4 * page, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    put_line("mmap is zero: %d\n", m[0] == 0 && m[4 * page - 1] == 0);
    R("munmap odd", munmap(m + 1, page));
    R("munmap none", munmap(m, 0));
    R("mprotect odd", mprotect(m + 1, page, PROT_READ));
    R("mprotect none", mprotect(m, 0, PROT_READ));
    R("mprotect", mprotect(m, page, PROT_READ));
    R("mprotect back", mprotect(m, page, PROT_READ | PROT_WRITE));
    R("msync odd", msync(m + 1, page, MS_SYNC));
    R("msync both", msync(m, page, MS_SYNC | MS_ASYNC));
    R("msync", msync(m, page, MS_SYNC));
    R("madvise odd", madvise(m + 1, page, MADV_NORMAL));
    R("madvise unknown", madvise(m, page, 7777));
    m[0] = 7;
    R("madvise dontneed", madvise(m, page, MADV_DONTNEED));
    put_line("madvise dontneed is: %d\n", m[0]);
    R("mincore odd", mincore(m + 1, page, (void *)seen));
    R("mincore", mincore(m, page, (void *)seen));
    R("mlock", mlock(m, page));
    R("munlock", munlock(m, page));
    m[page] = 9;
    R("munmap middle", munmap(m + 2 * page, page));
    R("mprotect over a hole", mprotect(m, 4 * page, PROT_READ | PROT_WRITE));
    R("msync over a hole", msync(m, 4 * page, MS_SYNC));
    R("madvise over a hole", madvise(m, 4 * page, MADV_NORMAL));
    R("mincore over a hole", mincore(m, 4 * page, (void *)seen));
    R("munmap over a hole", munmap(m, 4 * page));
    R("munmap again", munmap(m, 4 * page));
    R("mprotect unmapped", mprotect(m, page, PROT_READ));
    m = (char *)mmap(NULL, 2 * page, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    m[0] = 3;
    PTR("mremap odd", mremap(m + 1, page, 2 * page, MREMAP_MAYMOVE));
    PTR("mremap to none", mremap(m, page, 0, MREMAP_MAYMOVE));
    PTR("mremap bad flag", mremap(m, page, 2 * page, 0x40000));
    g = (char *)mremap(m, 2 * page, 8 * page, MREMAP_MAYMOVE);
    put_line("mremap: %d\n", g != MAP_FAILED && g[0] == 3 && g[8 * page - 1] == 0);
    if (g != MAP_FAILED) munmap(g, 8 * page);
    close(ro); close(wo); close(dir);
    {
        void *q = NULL;
        C("posix_memalign", posix_memalign(&q, 64, 100));
        put_line("posix_memalign is: %d\n", ((uintptr_t)q & 63) == 0);
        free(q);
        C("posix_memalign odd", posix_memalign(&q, 3, 100));
        PTR("malloc too much", malloc((size_t)PTRDIFF_MAX + 10));
        PTR("calloc too much", calloc((size_t)-1 / 2, 4));
        PTR("malloc none", (q = malloc(0)));
        free(q);
    }
}

static void sockets(void)
{
    struct sockaddr_in a, b;
    struct sockaddr_un u;
    socklen_t n = sizeof(b);
    char c[16];
    int s, l, k, one = 1, v, file = open(P("s"), O_RDONLY), pair[2];
    R("socket bad family", socket(999, SOCK_STREAM, 0));
    R("socket bad type", socket(AF_INET, 99, 0));
    R("socket bad protocol", socket(AF_INET, SOCK_STREAM, IPPROTO_UDP));
    R("socketpair inet", socketpair(AF_INET, SOCK_STREAM, 0, pair));
    s = socket(AF_INET, SOCK_STREAM, 0);
    R("send unconnected", send(s, "a", 1, MSG_NOSIGNAL));
    R("recv unconnected", recv(s, c, 1, 0));
    R("getpeername unconnected", getpeername(s, (struct sockaddr *)&b, &n));
    R("shutdown unconnected", shutdown(s, SHUT_RDWR));
    /* (Another from here on: Linux keeps the shutdown of one that is not connected, and what it accepted later would be at its end from the start.) */
    close(s);
    s = socket(AF_INET, SOCK_STREAM, 0);
    R("accept not listening", accept(s, NULL, NULL));
    n = sizeof(v);
    R("getsockopt unknown", getsockopt(s, SOL_SOCKET, 7777, &v, &n));
    R("setsockopt short", setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &one, 1));
    R("getsockopt error", getsockopt(s, SOL_SOCKET, SO_ERROR, &v, &n));
    n = sizeof(v);
    R("getsockopt type", getsockopt(s, SOL_SOCKET, SO_TYPE, &v, &n));
    put_line("getsockopt type is: %d\n", v == SOCK_STREAM);
    R("listen file", listen(file, 1));
    R("getsockopt file", getsockopt(file, SOL_SOCKET, SO_TYPE, &v, &n));
    R("send file", send(file, "a", 1, 0));
    R("recv bad", recv(999, c, 1, 0));
    R("lseek socket", lseek(s, 0, SEEK_CUR));
    memset(&a, 0, sizeof(a));
    a.sin_family = AF_INET;
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    R("bind short", bind(s, (struct sockaddr *)&a, 4));
    a.sin_family = 999;
    R("bind family", bind(s, (struct sockaddr *)&a, sizeof(a)));
    a.sin_family = AF_INET;
    a.sin_addr.s_addr = inet_addr("203.0.113.77");
    R("bind not here", bind(s, (struct sockaddr *)&a, sizeof(a)));
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    R("bind", bind(s, (struct sockaddr *)&a, sizeof(a)));
    R("bind again", bind(s, (struct sockaddr *)&a, sizeof(a)));
    n = sizeof(b);
    getsockname(s, (struct sockaddr *)&b, &n);
    R("listen", listen(s, 1));
    l = socket(AF_INET, SOCK_STREAM, 0);
    R("bind in use", bind(l, (struct sockaddr *)&b, sizeof(b)));
    R("connect", connect(l, (struct sockaddr *)&b, sizeof(b)));
    R("connect again", connect(l, (struct sockaddr *)&b, sizeof(b)));
    R("listen connected", listen(l, 1));
    k = accept4(s, NULL, NULL, SOCK_NONBLOCK | SOCK_CLOEXEC);
    put_line("accept4 is: nonblock %d cloexec %d\n", (fcntl(k, F_GETFL) & O_NONBLOCK) != 0, fcntl(k, F_GETFD));
    R("recv nothing", recv(k, c, 1, 0));
    R("send", send(l, "abcd", 4, 0));
    usleep(20000);
    R("recv peek", recv(k, c, 16, MSG_PEEK));
    R("recv", recv(k, c, 2, 0));
    R("ioctl FIONREAD socket", ioctl(k, FIONREAD, &v));
    put_line("FIONREAD socket is: %d\n", v);
    R("shutdown write", shutdown(l, SHUT_WR));
    R("send after shutdown", send(l, "a", 1, MSG_NOSIGNAL));
    usleep(20000);
    R("recv rest", recv(k, c, 16, 0));
    R("recv end", recv(k, c, 16, 0));
    close(k);
    close(l);
    close(s);
    s = socket(AF_INET, SOCK_STREAM, 0);
    R("connect refused", connect(s, (struct sockaddr *)&b, sizeof(b)));
    close(s);
    s = socket(AF_INET, SOCK_DGRAM | SOCK_NONBLOCK, 0);
    R("udp recv nothing", recv(s, c, 1, 0));
    R("udp send nowhere", send(s, "a", 1, 0));
    R("udp accept", accept(s, NULL, NULL));
    R("udp listen", listen(s, 1));
    close(s);
    memset(&u, 0, sizeof(u));
    u.sun_family = AF_UNIX;
    s = socket(AF_UNIX, SOCK_STREAM, 0);
    snprintf(u.sun_path, sizeof(u.sun_path), "%s", "none-of-that-name");
    chdir(g_dir);
    R("unix connect missing", connect(s, (struct sockaddr *)&u, sizeof(u)));
    snprintf(u.sun_path, sizeof(u.sun_path), "f");
    R("unix connect file", connect(s, (struct sockaddr *)&u, sizeof(u)));
    R("unix bind over", bind(s, (struct sockaddr *)&u, sizeof(u)));
    close(s);
    s = socket(AF_UNIX, SOCK_STREAM, 0);
    snprintf(u.sun_path, sizeof(u.sun_path), "sock");
    R("unix bind", bind(s, (struct sockaddr *)&u, sizeof(u)));
    {
        struct stat st;
        R("unix stat", stat("sock", &st));
        put_line("unix stat is: socket %d\n", S_ISSOCK(st.st_mode));
    }
    k = socket(AF_UNIX, SOCK_STREAM, 0);
    R("unix connect not listening", connect(k, (struct sockaddr *)&u, sizeof(u)));
    R("unix listen", listen(s, 2));
    R("unix connect", connect(k, (struct sockaddr *)&u, sizeof(u)));
    R("unix unlink", unlink("sock"));
    close(k);
    close(s);
    chdir("/");
    if (R("socketpair", socketpair(AF_UNIX, SOCK_STREAM, 0, pair)) == 0) {
        R("pair send", send(pair[0], "abc", 3, 0));
        R("pair recv", recv(pair[1], c, 16, 0));
        R("pair recv nothing", recv(pair[1], c, 16, MSG_DONTWAIT));
        close(pair[0]);
        R("pair recv closed", recv(pair[1], c, 16, 0));
        R("pair send closed", send(pair[1], "a", 1, MSG_NOSIGNAL));
        close(pair[1]);
    }
    close(file);
}

static void *nothing(void *x) { return x; }

static void threads(void)
{
    struct timespec past = { 1, 0 }, bad = { 1, 2000000000 }, t;
    pthread_mutex_t m = PTHREAD_MUTEX_INITIALIZER, e, r;
    pthread_mutexattr_t at;
    pthread_cond_t c = PTHREAD_COND_INITIALIZER;
    pthread_rwlock_t w = PTHREAD_RWLOCK_INITIALIZER;
    pthread_attr_t ta;
    pthread_t h;
    pthread_key_t key;
    sem_t s;
    int v;
    size_t z;
    pthread_mutexattr_init(&at);
    C("mutexattr bad type", pthread_mutexattr_settype(&at, 99));
    pthread_mutexattr_settype(&at, PTHREAD_MUTEX_ERRORCHECK);
    pthread_mutex_init(&e, &at);
    pthread_mutexattr_settype(&at, PTHREAD_MUTEX_RECURSIVE);
    pthread_mutex_init(&r, &at);
    C("mutex lock", pthread_mutex_lock(&m));
    C("mutex trylock own", pthread_mutex_trylock(&m));
    C("mutex timedlock past", pthread_mutex_timedlock(&m, &past));
    C("mutex unlock", pthread_mutex_unlock(&m));
    C("checked lock", pthread_mutex_lock(&e));
    C("checked lock twice", pthread_mutex_lock(&e));
    C("checked trylock own", pthread_mutex_trylock(&e));
    C("checked unlock", pthread_mutex_unlock(&e));
    C("checked unlock again", pthread_mutex_unlock(&e));
    C("recursive lock", pthread_mutex_lock(&r));
    C("recursive lock twice", pthread_mutex_lock(&r));
    C("recursive unlock", pthread_mutex_unlock(&r));
    C("recursive unlock twice", pthread_mutex_unlock(&r));
    C("recursive unlock again", pthread_mutex_unlock(&r));
    pthread_mutex_lock(&m);
    C("cond timedwait past", pthread_cond_timedwait(&c, &m, &past));
    C("cond timedwait bad ns", pthread_cond_timedwait(&c, &m, &bad));
    pthread_mutex_unlock(&m);
    C("rwlock rdlock", pthread_rwlock_rdlock(&w));
    C("rwlock rdlock twice", pthread_rwlock_rdlock(&w));
    C("rwlock trywrlock", pthread_rwlock_trywrlock(&w));
    pthread_rwlock_unlock(&w); pthread_rwlock_unlock(&w);
    C("rwlock wrlock", pthread_rwlock_wrlock(&w));
    C("rwlock tryrdlock", pthread_rwlock_tryrdlock(&w));
    C("rwlock unlock", pthread_rwlock_unlock(&w));
    C("join itself", pthread_join(pthread_self(), NULL));
    pthread_create(&h, NULL, nothing, NULL);
    C("join", pthread_join(h, NULL));
    pthread_attr_init(&ta);
    C("attr small stack", pthread_attr_setstacksize(&ta, 100));
    C("attr stack", pthread_attr_setstacksize(&ta, 1 << 20));
    pthread_attr_getstacksize(&ta, &z);
    put_line("attr stack is: %ld\n", (long)z);
    C("attr bad detach", pthread_attr_setdetachstate(&ta, 99));
    pthread_attr_setdetachstate(&ta, PTHREAD_CREATE_DETACHED);
    pthread_attr_getdetachstate(&ta, &v);
    put_line("attr detached: %d\n", v == PTHREAD_CREATE_DETACHED);
    C("key create", pthread_key_create(&key, NULL));
    put_line("getspecific unset: %d\n", pthread_getspecific(key) == NULL);
    C("setspecific", pthread_setspecific(key, &key));
    C("key delete", pthread_key_delete(key));
    C("key delete again", pthread_key_delete(key));
    C("setname long", pthread_setname_np(pthread_self(), "a name that is longer than fifteen"));
    C("setname", pthread_setname_np(pthread_self(), "calls"));
    C("kill none", pthread_kill(pthread_self(), 0));
    C("kill bad signal", pthread_kill(pthread_self(), 999));
    sem_init(&s, 0, 1);
    R("sem_trywait", sem_trywait(&s));
    R("sem_trywait empty", sem_trywait(&s));
    R("sem_timedwait past", sem_timedwait(&s, &past));
    R("sem_post", sem_post(&s));
    sem_getvalue(&s, &v);
    put_line("sem_getvalue: %d\n", v);
    R("nanosleep bad ns", nanosleep(&bad, NULL));
    R("clock_gettime bad", clock_gettime(999, &t));
    R("clock_gettime", clock_gettime(CLOCK_BOOTTIME, &t));
    R("clock_getres", clock_getres(CLOCK_MONOTONIC, &t));
    C("clock_nanosleep bad ns", clock_nanosleep(CLOCK_MONOTONIC, 0, &bad, NULL));
    C("clock_nanosleep past", clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &past, NULL));
}

static void processes(void)
{
    struct rlimit rl;
    struct sigaction sa;
    sigset_t set;
    char name[32] = "";
    int st;
    R("kill itself none", kill(getpid(), 0));
    R("kill bad signal", kill(getpid(), 999));
    R("kill nobody", kill(0x3FFFFFF0, 0));
    R("waitpid no child", waitpid(-1, &st, WNOHANG));
    R("waitpid bad option", waitpid(-1, &st, 0x4000000));
    R("getrlimit bad", getrlimit(999, &rl));
    R("getrlimit", getrlimit(RLIMIT_NOFILE, &rl));
    R("sigaction bad", sigaction(999, NULL, &sa));
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = SIG_IGN;
    R("sigaction kill", sigaction(SIGKILL, &sa, NULL));
    sigemptyset(&set);
    R("sigaddset bad", sigaddset(&set, 999));
    C("sigmask bad how", pthread_sigmask(99, &set, NULL));
    R("sigprocmask bad how", sigprocmask(99, &set, NULL));
    R("prctl unknown", prctl(7777, 0, 0, 0, 0));
    prctl(PR_SET_NAME, "calls", 0, 0, 0);
    prctl(PR_GET_NAME, name, 0, 0, 0);
    put_line("prctl name: %s\n", name);
    R("sched_yield", sched_yield());
    R("getpriority bad", getpriority(99, 0));
    R("sysconf unknown", sysconf(99999));
    R("getgroups", getgroups(-1, NULL));
    R("setenv empty", setenv("", "a", 1));
    R("setenv equals", setenv("a=b", "a", 1));
    R("setenv", setenv("T_CALLS", "1", 1));
    setenv("T_CALLS", "2", 0);
    put_line("getenv: %s\n", getenv("T_CALLS"));
    R("unsetenv empty", unsetenv(""));
    R("unsetenv", unsetenv("T_CALLS"));
}

int t_calls_run(const char *dir, char *out, int cap)
{
    g_dir = dir;
    g_out = out;
    g_cap = cap;
    g_len = 0;
    umask(077);
    memset(g_long_name, 'n', 300);
    memset(g_long_path, 'p', 5000);
    { int k; for (k = 0; k < 5000; k += 100) g_long_path[k] = '/'; }
    opens();
    stats();
    folders();
    renames();
    links();
    bytes();
    lists();
    times();
    temps();
    streams();
    more_streams();
    descriptors();
    waits();
    memory();
    sockets();
    threads();
    processes();
    return g_len;
}

#ifdef T_CALLS_PROGRAM
/* On Linux itself: t_calls <an empty folder>. */
int main(int argc, char **argv)
{
    static char out[1 << 18];
    if (argc < 2) return 2;
    t_calls_run(argv[1], out, sizeof(out));
    fputs(out, stdout);
    return 0;
}
#endif

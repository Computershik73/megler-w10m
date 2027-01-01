/*
 * The host layer over POSIX: Linux, where the ARM32 build of the core runs
 * under qemu-arm so that the tests can execute guest code.
 */
#if !defined(_WIN32) && !defined(MG_CORE_ELF) && !defined(__APPLE__)

#if !defined(__QNXNTO__)
#ifndef _GNU_SOURCE
#define _GNU_SOURCE   /* glibc: exposes the *at() / GNU extensions. On QNX it
                       * HIDES POSIX.1-2008 decls, so define _QNX_SOURCE there. */
#endif
#endif
#define _FILE_OFFSET_BITS 64
#if defined(__QNXNTO__)
#include "mg_heap_qnx.h"
#endif
#include "mg_host.h"
#include "mg_host_known.h"
#include "mg_gl_lost.h"

#include <arpa/inet.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <pthread.h>
#include <sched.h>
#include <semaphore.h>
#include <signal.h>
#include <stdio.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <strings.h>
#if !defined(__QNXNTO__)
#include <sys/syscall.h>
#endif
#include <sys/time.h>
#include <sys/wait.h>
#include <time.h>
#include <ucontext.h>
#include <unistd.h>

/*
 * A call of the host's made again while a signal broke into it (EINTR): the layer's own signals stop and go on threads
 * (the collector's, the processor's profile), and an open, a stat, a rename... that one met failed with EINTR -- an I/O
 * error to the app, as err_of has no name for it. Play Store's value stores, Google Play services' databases and
 * preferences found "open failed: EIO" a dozen times a minute on the BlackBerry Leap (QNX).
 */
#define AGAIN(call) ({ __typeof__(call) again_r_; do again_r_ = (call); while (again_r_ < 0 && errno == EINTR); again_r_; })

#if defined(__QNXNTO__)
/*
 * QNX (BlackBerry 10, ARMv7): no epoll, no Linux syscall() wrappers, no
 * AF_PACKET; the signal mcontext, anonymous shared memory, executable-memory
 * abilities and the thread-pointer coprocessor registers all differ. Every
 * such spot below is guarded by __QNXNTO__ with the Linux code kept in #else.
 */
#include <devctl.h>
#include <net/if_dl.h>
#include <process.h>
#include <sys/neutrino.h>
#include <sys/debug.h>
#include <sys/procfs.h>
/* (QNX declares these two only where all of its extensions are asked for.) */
extern off64_t lseek64(int, off64_t, int);
extern ssize_t pread64(int, void *, size_t, off64_t);
#include <sys/states.h>
#include <malloc.h>
#include <sys/procmgr.h>
#include <sys/iomsg.h>
/* (In QNX's C library, not in its dirent.h.) */
int dirfd(DIR *dirp);
#include <sys/storage.h>
#include <sys/syspage.h>
#include <utime.h>
#if defined(__arm__)
#include <arm/context.h>
#endif
/* Constants QNX's headers don't define; safe fallbacks for the build. */
#ifndef SA_RESTART
#define SA_RESTART 0
#endif
#ifndef SOCK_NONBLOCK
#define SOCK_NONBLOCK 0   /* applied via fcntl(O_NONBLOCK) in sock_wrap */
#endif
#ifndef SOCK_CLOEXEC
#define SOCK_CLOEXEC 0    /* applied via fcntl(FD_CLOEXEC) in sock_wrap */
#endif
#ifndef O_DIRECTORY
#define O_DIRECTORY 0
#endif
#ifndef AI_ADDRCONFIG
#define AI_ADDRCONFIG 0
#endif
#if !defined(IPV6_ADD_MEMBERSHIP) && defined(IPV6_JOIN_GROUP)
#define IPV6_ADD_MEMBERSHIP IPV6_JOIN_GROUP
#endif
#if !defined(IPV6_DROP_MEMBERSHIP) && defined(IPV6_LEAVE_GROUP)
#define IPV6_DROP_MEMBERSHIP IPV6_LEAVE_GROUP
#endif
#ifndef TCP_KEEPIDLE
#define TCP_KEEPIDLE (-1)   /* QNX lacks per-socket keepalive tuning; the */
#endif
#ifndef TCP_KEEPINTVL
#define TCP_KEEPINTVL (-1)  /* setsockopt then fails harmlessly at runtime */
#endif
#ifndef TCP_KEEPCNT
#define TCP_KEEPCNT (-1)
#endif
#include <limits.h>
/*
 * On QNX every one of these, wherever this file calls it: each is a message to a server, which a signal's coming takes back, and there is no
 * SA_RESTART. With open, stat and rename alone made again, a lock on a database was refused once in some hundred ("disk I/O error (code 3850)" to the
 * app, SQLITE_IOERR_LOCK), and a file opened to be read once in some hundred was not there (FileNotFoundException, "I/O error": its fstat); the
 * test app megler.test.natives had one of the two at every run.
 */
#define fcntl(...) AGAIN(fcntl(__VA_ARGS__))
#define stat(path, st) AGAIN(stat(path, st))
#define lstat(path, st) AGAIN(lstat(path, st))
#define fstat(fd, st) AGAIN(fstat(fd, st))
#define statvfs(path, st) AGAIN(statvfs(path, st))
#define fstatvfs(fd, st) AGAIN(fstatvfs(fd, st))
#define lseek(fd, at, from) AGAIN(lseek(fd, at, from))
#define ftruncate(fd, size) AGAIN(ftruncate(fd, size))
#define fsync(fd) AGAIN(fsync(fd))
#define unlink(path) AGAIN(unlink(path))
#define rename(from, to) AGAIN(rename(from, to))
#define mkdir(path, mode) AGAIN(mkdir(path, mode))
#define rmdir(path) AGAIN(rmdir(path))
#define access(path, how) AGAIN(access(path, how))
#define chmod(path, mode) AGAIN(chmod(path, mode))
#define fchmod(fd, mode) AGAIN(fchmod(fd, mode))
#define link(from, to) AGAIN(link(from, to))
#define symlink(from, to) AGAIN(symlink(from, to))
#define readlink(path, to, size) AGAIN(readlink(path, to, size))
#define dup(fd) AGAIN(dup(fd))
#define shm_open(name, how, mode) AGAIN(shm_open(name, how, mode))
#define shm_unlink(name) AGAIN(shm_unlink(name))
#define opendir(path) ({ DIR *again_d_; do again_d_ = opendir(path); while (!again_d_ && errno == EINTR); again_d_; })
#define readdir(d) ({ struct dirent *again_e_; do { errno = 0; again_e_ = readdir(d); } while (!again_e_ && errno == EINTR); again_e_; })
#define open(...) AGAIN(open(__VA_ARGS__))
#define utimes(path, tv) AGAIN(utimes(path, tv))
#define futime(fd, ub) AGAIN(futime(fd, ub))
/*
 * And the sockets', whose server is the network's stack. They were not here, and a recv or a send that a signal met was an I/O error to the app (net_err has no name for EINTR), which gives the
 * connection up: "Read error: ssl=...: I/O error during system call, I/O error" in the middle of Aurora Store's download of an app, "recv() failed ... errno = 5" and "writev failed ... errno = 5"
 * in Facebook Lite and Instagram Lite, net::ERR_FAILED in TikTok Lite's WebView (users of a BlackBerry with a screen of 720 x 720 and of two Passports, 2026-12-28 and 29): the longer a download, the
 * surer.
 */
#define socket(af, type, protocol) AGAIN(socket(af, type, protocol))
#define bind(fd, a, n) AGAIN(bind(fd, a, n))
#define listen(fd, n) AGAIN(listen(fd, n))
#define accept(fd, a, n) AGAIN(accept(fd, a, n))
#define shutdown(fd, how) AGAIN(shutdown(fd, how))
#define getsockopt(fd, level, name, v, n) AGAIN(getsockopt(fd, level, name, v, n))
#define setsockopt(fd, level, name, v, n) AGAIN(setsockopt(fd, level, name, v, n))
#define getsockname(fd, a, n) AGAIN(getsockname(fd, a, n))
#define getpeername(fd, a, n) AGAIN(getpeername(fd, a, n))
#define sendto(fd, p, n, how, a, an) AGAIN(sendto(fd, p, n, how, a, an))
#define recvmsg(fd, m, how) AGAIN(recvmsg(fd, m, how))
#define recv(fd, p, n, how) AGAIN(recv(fd, p, n, how))
#define ioctl(...) AGAIN(ioctl(__VA_ARGS__))
/* (A connection goes on by itself where a signal took the asking back: asked again it is "already", or there.) */
static int connect_again(int fd, const struct sockaddr *a, socklen_t n)
{
    int r = connect(fd, a, n);
    while (r < 0 && errno == EINTR) {
        r = connect(fd, a, n);
        if (r < 0 && errno == EALREADY) errno = EINPROGRESS;
        else if (r < 0 && errno == EISCONN) r = 0;
    }
    return r;
}
#define connect(fd, a, n) connect_again(fd, a, n)

/* QNX libc lacks fstatat/fdopendir/accept4 (prototypes exist, symbols don't),
 * so entries are stat'd by their full path. */
static int qnx_stat_in(const char *dir, const char *name, struct stat *s)
{
    char fp[PATH_MAX];
    if ((size_t)snprintf(fp, sizeof fp, "%s/%s", dir, name) >= sizeof fp) return -1;
    return stat(fp, s);
}
#else
#include <netpacket/packet.h>
#include <sys/epoll.h>
#include <sys/syscall.h>
#endif

#if defined(__QNXNTO__)
/*
 * BlackBerry 10's kernel takes a private mapping into account whole as soon as one page of it is opened to be written: an 8 MB view of a file with one page patched is
 * 8 MB less for the phone's apps, and as much again for the moment of a fork (probe/rsvprobe.c). What the home screen ends apps by is that account: TikTok Lite had
 * 267 MB on it, 67 of them the code of the WebView's library, of which 28 KB are its own, and one fork of a library of its had the phone end it (the Leap,
 * 2026-12-27). A MAP_LAZY one costs what of it was written, and a fork's copy nothing, as Linux has it. So every private mapping made here is one: a reservation
 * (MG_RESERVE_EXTRA), a file's view, memory to be written.
 */
#ifdef MAP_LAZY
#define MG_RESERVE_EXTRA MAP_LAZY
#define MG_PRIVATE_EXTRA MAP_LAZY
#else
#define MG_RESERVE_EXTRA 0
#define MG_PRIVATE_EXTRA 0
#endif
#else
#define MG_RESERVE_EXTRA MAP_NORESERVE
#define MG_PRIVATE_EXTRA 0
#endif

#include "mg_host_android.h"

#if defined(MG_COUNT_CALLS)
#include "hostcalls.h"                 /* a build that counts what is asked of the system, by who asks (probe/hostcalls.h) */
#endif

/* ---------------------------------------------------------------- memory */

/*
 * The memory's calls, counted and timed as the Windows host has them (mg_host_memory_costs). On QNX each is a message to the process manager, which works on one process's memory at a time and may wait there for a page
 * of a file that is read from the flash: a library's place took 60 to 320 ms of the start of an app, whatever its size (users' logs of 0.1.0.84), and what the rest of them cost nothing said. mmap, munmap, mprotect and
 * posix_madvise go through these from here on by their own names. (Called by the handler of faults too: nothing here but the clock and two sums.)
 */
static struct { volatile i32 n; volatile i64 ns; } g_memory_calls[MG_MEMORY_CALLS];
static void memory_called(int kind, u64 began)
{
    const int e = errno;
    const i64 took = (i64)(mg_time_monotonic_ns() - began);
    i64 was;
    mg_atomic_add(&g_memory_calls[kind].n, 1);
    do was = g_memory_calls[kind].ns;
    while (mg_atomic_cas64(&g_memory_calls[kind].ns, was, was + took) != was);
    errno = e;
}
void mg_host_memory_costs(mg_call_cost out[MG_MEMORY_CALLS])
{
    int i;
    memset(out, 0, sizeof(*out) * MG_MEMORY_CALLS);
    for (i = 0; i < MG_MEMORY_CALLS; i++) {
        out[i].n = (u32)g_memory_calls[i].n;
        out[i].ns = (u64)mg_atomic_cas64(&g_memory_calls[i].ns, 0, 0);
    }
}
static void *timed_mmap(void *at, size_t size, int prot, int flags, int fd, off_t offset)
{
    const u64 began = mg_time_monotonic_ns();
    void *const p = mmap(at, size, prot, flags, fd, offset);
    memory_called(fd < 0 ? MG_MEMORY_TAKEN : MG_MEMORY_VIEWED, began);
    return p;
}
static int timed_munmap(void *p, size_t size)
{
    const u64 began = mg_time_monotonic_ns();
    const int r = munmap(p, size);
    memory_called(MG_MEMORY_GIVEN, began);
    return r;
}
static int timed_mprotect(void *p, size_t size, int prot)
{
    const u64 began = mg_time_monotonic_ns();
    const int r = mprotect(p, size, prot);
    memory_called(MG_MEMORY_PROTECTED, began);
    return r;
}
#define mmap timed_mmap
#define munmap timed_munmap
#define mprotect timed_mprotect
#if defined(__QNXNTO__)
static int timed_madvise(void *p, size_t size, int advice)
{
    const u64 began = mg_time_monotonic_ns();
    const int r = posix_madvise(p, size, advice);
    memory_called(MG_MEMORY_GIVEN, began);
    return r;
}
#define posix_madvise timed_madvise
#endif

static int prot_of(int prot)
{
    switch (prot) {
    case MG_PROT_R: return PROT_READ;
    case MG_PROT_RW: return PROT_READ | PROT_WRITE;
    case MG_PROT_RX: return PROT_READ | PROT_EXEC;
    case MG_PROT_RWX: return PROT_READ | PROT_WRITE | PROT_EXEC;
    default: return PROT_NONE;
    }
}

#if defined(__QNXNTO__)
/*
 * QNX gates PROT_EXEC and MAP_FIXED behind procmgr abilities even for uid 0. A process self-grants them once, for both the
 * root and non-root domains and inherited across fork/spawn (the exact call proven on the device: probe/mg_probe.c). Called
 * from the first executable-memory request below, so any program that maps code gets it without a separate startup step.
 */
static void exec_abilities_once(void)
{
    static volatile i32 done;
    if (mg_atomic_cas(&done, 0, 1) != 0) return;
    procmgr_ability(0,
        PROCMGR_ADN_ROOT    | PROCMGR_AOP_ALLOW | PROCMGR_AOP_INHERIT_YES | PROCMGR_AID_PROT_EXEC,
        PROCMGR_ADN_NONROOT | PROCMGR_AOP_ALLOW | PROCMGR_AOP_INHERIT_YES | PROCMGR_AID_PROT_EXEC,
        PROCMGR_ADN_ROOT    | PROCMGR_AOP_ALLOW | PROCMGR_AOP_INHERIT_YES | PROCMGR_AID_MAP_FIXED,
        PROCMGR_ADN_NONROOT | PROCMGR_AOP_ALLOW | PROCMGR_AOP_INHERIT_YES | PROCMGR_AID_MAP_FIXED,
        PROCMGR_AID_EOL);
}

/*
 * QNX's heap, which the guest's malloc and the runtime's objects of more than 2 KB stand on, as it is best for them; before
 * anything runs. It takes memory of the system in arenas of 32 KB and gives an empty one back at once, past the 12 it keeps;
 * a bigger block is a mapping of its own; and a thread that finds the heap's lock taken tries 10 times, then sleeps, which
 * on QNX is two calls of the kernel and a wait for its turn. On the BlackBerry Leap (probe/mallocbench.c, 2026-12-26):
 *
 *                                         as it was      so
 *     a block of 20 KB, of 900            197 us         10 us
 *     a block of 60 KB, of 200            267 us         2.5 us
 *     four threads, 200,000 small each    4.1 s          1.4 s
 *
 * Arenas of 252 KB, the most it takes, 32 MB of empty ones kept, and the lock tried 1000 times. The heap has at most those
 * 32 MB more of the system for it (66 for 39 in use, where it had 44, with blocks of 40 KB to 4 MB at random); told to give
 * nothing back at all (MALLOC_MEMORY_HOLD) it took 850. A freed block's pages stay readable while its arena is kept, too,
 * as on Android -- some apps read them (test_malloc_freed_read).
 */
static void __attribute__((constructor)) heap_settings(void)
{
    const char *as = getenv("MEGLER_HEAP");
    if (as && !strcmp(as, "plain")) return;                  /* (as it was, to compare) */
    mallopt(MALLOC_ARENA_SIZE, 252 * 1024);
    mallopt(MALLOC_ARENA_CACHE_MAXBLK, 256);
    mallopt(MALLOC_ARENA_CACHE_MAXSZ, 32 << 20);
    mallopt(MALLOC_SET_MAX_LOCK_RETRY, 1000);
}
#else
#define exec_abilities_once() ((void)0)
#endif

void *mg_mem_reserve(size_t size)
{
    void *p = mmap(NULL, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

/* (Linux places a mapping downward from the top of what is free already.) */
void *mg_mem_reserve_high(size_t size) { return mg_mem_reserve(size); }
/* (No stretch looked at here: placed as mg_mem_reserve places it.) */
void *mg_mem_reserve_largest(size_t size, size_t keep)
{
    (void)keep;
    return mg_mem_reserve(size);
}

/* Sections: an anonymous shared-memory object of that size (a memfd on Linux), viewed with mmap(MAP_SHARED). */
struct mg_section {
    int fd;
    /* (On an Android device whose kernel has no memfd: ashmem's, whose private views are copies made here.) */
    bool ashmem;
#if defined(__QNXNTO__)
    u64 size;
    bool on_file;                      /* moved to a file to be run (section_to_file) */
    bool placed;                       /* shown at places the table of views does not know (mg_section_map_fixed): it moves no more */
#endif
};

static volatile i32 g_views_kb;

static void views_count(size_t size, int sign) { mg_atomic_add(&g_views_kb, sign * (i32)((size + 1023) >> 10)); }

u32 mg_views_kb(void) { return (u32)g_views_kb; }

#if defined(__QNXNTO__)
/*
 * QNX anonymous shared memory. SHM_ANON (shm_open of an unnamed object) is used where the SDK declares it; this BB10 10.3.1
 * SDK does not, so fall back to the portable idiom: shm_open a uniquely named object with O_EXCL, then shm_unlink the name at
 * once so the object is anonymous and lives only as long as its descriptor and mappings. The object can still be mapped
 * MAP_SHARED several times (the RW/RX double-map the sections rely on).
 */
static int shm_anon_open(void)
{
#ifdef SHM_ANON
    return shm_open(SHM_ANON, O_RDWR | O_CREAT, 0600);
#else
    static volatile i32 seq;
    char name[64];
    int fd, n = mg_atomic_add(&seq, 1);
    snprintf(name, sizeof(name), "/megler-sec-%d-%d", (int)getpid(), n);
    fd = shm_open(name, O_RDWR | O_CREAT | O_EXCL, 0600);
    if (fd >= 0) shm_unlink(name);
    return fd;
#endif
}

/*
 * Code in a section. BB10 runs nothing of a shared-memory object: PROT_EXEC of one is EPERM (shm_open'd, shm_ctl ANON, a
 * read-only descriptor, /dev/shmem and /tmp alike; PROCMGR_AID_PROT_EXEC, PATH_TRUST, MEM_SPECIAL change nothing), while a
 * file of a real file system (the QNX6 one of /accounts) maps MAP_SHARED|PROT_EXEC beside a writable view of it, and the
 * two are the same pages (measured on the Leap: probe/shmexec.c). Sections stay shared memory -- most are ashmem's data, as
 * Chromium's, which a file would send to the flash -- and the first time one is to be run it moves: its bytes are copied
 * into a file of its own (unlinked at once: it lives as long as its descriptor and views), and every view of it made so far
 * is mapped again over itself (MAP_FIXED) from the file, at the same address with the same access. A view is then the
 * file's pages wherever it was made. So the views are kept in a table, by their base.
 *
 * (A write made through a view by another thread while the bytes are copied can be lost; the move happens when code is
 * first mapped, which an app does after it wrote the code, not while it writes.)
 */
typedef struct section_view {
    void *base;
    size_t size;
    u64 offset;
    int prot;
    mg_section *s;
} section_view;

static pthread_mutex_t g_views_lock = PTHREAD_MUTEX_INITIALIZER;
static section_view *g_views;
static int g_nviews, g_views_cap;

/* Under g_views_lock. */
static void view_add(mg_section *s, void *base, size_t size, u64 offset, int prot)
{
    if (g_nviews == g_views_cap) {
        int cap = g_views_cap ? g_views_cap * 2 : 64;
        section_view *n = (section_view *)realloc(g_views, (size_t)cap * sizeof(*n));
        if (n) {
            g_views = n;
            g_views_cap = cap;
        }
    }
    if (g_nviews < g_views_cap) {
        section_view *v = &g_views[g_nviews++];
        v->base = base;
        v->size = size;
        v->offset = offset;
        v->prot = prot;
        v->s = s;
    }
}

/*
 * The views this process has of files kept in memory (mg_ram_files_root, further down), each as long as it shows its file's bytes and nothing else: what the
 * file itself may take the place of (ram_views_back). A view that may be written is a private one, whose pages are copies of its own then: it is struck off before
 * anybody may write to it, and as anything else is put where it is or it is unmapped.
 */
typedef struct ram_view {
    struct ram_view *next;
    const void *of;                        /* its ram_file */
    u8 *at;
    size_t size;
} ram_view;
static pthread_mutex_t g_ram_views_lock = PTHREAD_MUTEX_INITIALIZER;
static ram_view *g_ram_views;
static volatile mg_addr g_ram_own_lo = ~(mg_addr)0, g_ram_own_hi;        /* where the private ones have been so far: from the lowest to the highest one's end */

static void ram_view_add(const void *of, void *at, size_t size, bool own)
{
    ram_view *v = (ram_view *)malloc(sizeof(*v));
    if (!v) return;
    size = MG_ALIGN_UP(size, (size_t)MG_PAGE);
    v->of = of;
    v->at = (u8 *)at;
    v->size = size;
    pthread_mutex_lock(&g_ram_views_lock);
    v->next = g_ram_views;
    g_ram_views = v;
    if (own && (mg_addr)at < g_ram_own_lo) g_ram_own_lo = (mg_addr)at;
    if (own && (mg_addr)at + size > g_ram_own_hi) g_ram_own_hi = (mg_addr)at + size;
    pthread_mutex_unlock(&g_ram_views_lock);
}

/* (Under g_ram_views_lock.) */
static void ram_views_off(const void *p, size_t size)
{
    ram_view **at = &g_ram_views;
    while (*at) {
        ram_view *v = *at;
        if (v->at < (const u8 *)p + size && v->at + v->size > (const u8 *)p) {
            *at = v->next;
            free(v);
        } else at = &v->next;
    }
}

static void ram_view_gone(const void *p, size_t size)
{
    pthread_mutex_lock(&g_ram_views_lock);
    ram_views_off(p, size);
    pthread_mutex_unlock(&g_ram_views_lock);
}

/* Whether a private one may be in [p, p + size), whose pages are about to be something else. */
#define RAM_OWN(p, size) ((mg_addr)(p) < g_ram_own_hi && (mg_addr)(p) + (size) > g_ram_own_lo)
#define RAM_OWN_GOES(p, size) do { if (RAM_OWN(p, size)) ram_view_gone(p, size); } while (0)

/*
 * The shared views of files that are written (mg_file_map_shared). What is written into one is in the file as other handles read it
 * once it was written out (msync), else a while after the view is gone -- at once on Linux (probe/viewwrite.c) --: so each is
 * written out before it goes, and when the app asks for it.
 */
static struct { u8 *base; size_t size; u64 id; } g_out[32];

static void out_add(void *base, size_t size, u64 id)
{
    size_t i;
    pthread_mutex_lock(&g_views_lock);
    for (i = 0; i < MG_COUNT(g_out) && g_out[i].base; i++) {}
    if (i < MG_COUNT(g_out)) {
        g_out[i].base = (u8 *)base;
        g_out[i].size = size;
        g_out[i].id = id;
    }
    pthread_mutex_unlock(&g_views_lock);
}

/* Whether a file has such a view: what is written into it is in the file unsaid. */
static bool out_has(u64 id)
{
    size_t i;
    for (i = 0; i < MG_COUNT(g_out) && !(g_out[i].base && g_out[i].id == id); i++) {}
    return i < MG_COUNT(g_out);
}

static void out_write(const void *p, size_t size, bool goes)
{
    size_t i;
    for (i = 0; i < MG_COUNT(g_out); i++) {
        u8 *base, *lo, *hi;
        u64 id = 0;
        pthread_mutex_lock(&g_views_lock);
        base = g_out[i].base;
        lo = (u8 *)p > base ? (u8 *)p : base;
        hi = (u8 *)p + size < base + g_out[i].size ? (u8 *)p + size : base + g_out[i].size;
        id = g_out[i].id;
        if (base && lo < hi && goes) g_out[i].base = NULL;
        pthread_mutex_unlock(&g_views_lock);
        if (!base || lo >= hi) continue;
        msync(lo, (size_t)(hi - lo), MS_SYNC);
        mg_known_written(id);
    }
}

void mg_view_write_out(const void *p, size_t size) { out_write(p, size, false); }

static void view_remove(void *base)
{
    int i;
    pthread_mutex_lock(&g_views_lock);
    for (i = 0; i < g_nviews; i++)
        if (g_views[i].base == base) {
            g_views[i] = g_views[--g_nviews];
            break;
        }
    pthread_mutex_unlock(&g_views_lock);
}

/* The views of a section that is closed stay (until unmapped), but no longer move with it. */
static void views_forget(mg_section *s)
{
    int i;
    pthread_mutex_lock(&g_views_lock);
    for (i = 0; i < g_nviews; i++)
        if (g_views[i].s == s) g_views[i].s = NULL;
    pthread_mutex_unlock(&g_views_lock);
}

/* A new file, unlinked, in a folder whose files may be run: the first of these that takes one (kept once found). */
static int section_file_open(u64 size)
{
    static char dir[512];
    static volatile i32 seq;
    const char *tries[6];
    int n = 0, k;
    if (dir[0]) {
        tries[n++] = dir;
    } else {
        tries[n++] = getenv("MEGLER_SECTIONS");
        tries[n++] = getenv("TMPDIR");
        tries[n++] = "./tmp";
        tries[n++] = "./data";
        tries[n++] = "/accounts/1000/shared/misc";
        tries[n++] = ".";
    }
    for (k = 0; k < n; k++) {
        char path[600];
        int fd;
        void *x;
        if (!tries[k] || !tries[k][0]) continue;
        snprintf(path, sizeof(path), "%s/.megler-code-%d-%d", tries[k], (int)getpid(), (int)mg_atomic_add(&seq, 1));
        fd = open(path, O_RDWR | O_CREAT | O_EXCL, 0700);
        if (fd < 0) continue;
        unlink(path);
        if (ftruncate(fd, (off_t)size) != 0) {
            close(fd);
            continue;
        }
        /* Whether this file system lets its files run (/tmp's does not). */
        x = mmap(NULL, MG_PAGE, PROT_READ | PROT_EXEC, MAP_SHARED, fd, 0);
        if (x == MAP_FAILED) {
            close(fd);
            continue;
        }
        munmap(x, MG_PAGE);
        if (!dir[0] && strlen(tries[k]) < sizeof(dir)) strcpy(dir, tries[k]);
        return fd;
    }
    return -1;
}

/* The move (see above), under g_views_lock. False when no file could be had or a view could not be put over itself. */
static bool section_to_file(mg_section *s)
{
    int fd, i;
    u8 *from;
    u64 done;
    bool ok = true;
    if (s->on_file) return true;
    if (s->placed) return false;
    fd = section_file_open(s->size);
    if (fd < 0) return false;
    from = (u8 *)mmap(NULL, (size_t)s->size, PROT_READ, MAP_SHARED, s->fd, 0);
    if (from == MAP_FAILED) {
        close(fd);
        return false;
    }
    for (done = 0; done < s->size;) {
        ssize_t w = pwrite(fd, from + done, (size_t)(s->size - done), (off_t)done);
        if (w <= 0) break;
        done += (u64)w;
    }
    munmap(from, (size_t)s->size);
    if (done != s->size) {
        close(fd);
        return false;
    }
    for (i = 0; i < g_nviews; i++) {
        section_view *v = &g_views[i];
        void *again;
        if (v->s != s) continue;
        again = mmap(v->base, v->size, v->prot, MAP_SHARED | MAP_FIXED, fd, (off_t)v->offset);
        if (again != v->base) ok = false;
    }
    if (!ok) mg_err("host: a section moved to a file to be run left a view of it behind");
    close(s->fd);
    s->fd = fd;
    s->on_file = true;
    return ok;
}
#endif
void mg_views_set_high(int on) { (void)on; }

u32 mg_views_high_made(void) { return 0; }

mg_section *mg_section_create(u64 size)
{
    mg_section *s;
    int fd;
    bool ashmem = false;
    if (!size) return NULL;
#if defined(MG_HOST_ANDROID)
    fd = mg_android_shared_memory("megler-section", size, &ashmem);
    if (fd < 0) return NULL;
#else
    exec_abilities_once();
#if defined(__QNXNTO__)
    fd = shm_anon_open();
#else
    fd = (int)syscall(SYS_memfd_create, "megler-section", 1u /* MFD_CLOEXEC */);
#endif
    if (fd < 0) return NULL;
    if (ftruncate(fd, (off_t)size) != 0) {
        close(fd);
        return NULL;
    }
#endif
    s = (mg_section *)calloc(1, sizeof(*s));
    if (!s) {
        close(fd);
        return NULL;
    }
    s->fd = fd;
    s->ashmem = ashmem;
#if defined(__QNXNTO__)
    s->size = size;
#endif
    return s;
}

mg_section *mg_section_create_code(u64 size)
{
#if defined(__QNXNTO__)
    mg_section *s;
    int fd;
    if (!size) return NULL;
    exec_abilities_once();
    fd = section_file_open(size);
    if (fd < 0) return mg_section_create(size);
    s = (mg_section *)calloc(1, sizeof(*s));
    if (!s) {
        close(fd);
        return NULL;
    }
    s->fd = fd;
    s->size = size;
    s->on_file = true;
    return s;
#else
    return mg_section_create(size);
#endif
}

void *mg_section_map(mg_section *s, u64 offset, size_t size, bool writable, void **base)
{
    void *v;
    int prot = PROT_READ | (writable ? PROT_WRITE : 0);
    if (!s || !size) return NULL;
#if defined(__QNXNTO__)
    /* (Under the lock: a move of the section in the meantime would leave this one on the old pages.) */
    pthread_mutex_lock(&g_views_lock);
    v = mmap(NULL, size, prot, MAP_SHARED, s->fd, (off_t)offset);
    if (v != MAP_FAILED) view_add(s, v, size, offset, prot);
    pthread_mutex_unlock(&g_views_lock);
#else
    v = mmap(NULL, size, prot, MAP_SHARED, s->fd, (off_t)offset);
#endif
    if (v == MAP_FAILED) return NULL;
    views_count(size, 1);
    if (base) *base = v;
    return v;
}

bool mg_section_map_fixed(mg_section *s, u64 offset, size_t size, void *at, bool writable, bool own)
{
    const int prot = PROT_READ | (writable ? PROT_WRITE : 0);
    void *v;
    if (!s || !size || !at) return false;
#if defined(__QNXNTO__)
    RAM_OWN_GOES(at, size);
    /* (Under the lock: a move of the section in the meantime would leave this one on the old pages.) */
    pthread_mutex_lock(&g_views_lock);
    s->placed = true;
    v = mmap(at, size, prot, MAP_SHARED | MAP_FIXED, s->fd, (off_t)offset);
    pthread_mutex_unlock(&g_views_lock);
#else
    v = mmap(at, size, prot, MAP_SHARED | MAP_FIXED, s->fd, (off_t)offset);
#endif
    if (v == at && own) views_count(size, 1);
    return v == at;
}

void *mg_section_map_code(mg_section *s, u64 offset, size_t size, void **base)
{
    void *v;
    if (!s || !size) return NULL;
#if defined(__QNXNTO__)
    pthread_mutex_lock(&g_views_lock);
    v = mmap(NULL, size, PROT_READ | PROT_EXEC, MAP_SHARED, s->fd, (off_t)offset);
    if (v == MAP_FAILED && !s->on_file && section_to_file(s)) v = mmap(NULL, size, PROT_READ | PROT_EXEC, MAP_SHARED, s->fd, (off_t)offset);
    if (v != MAP_FAILED) view_add(s, v, size, offset, PROT_READ | PROT_EXEC);
    pthread_mutex_unlock(&g_views_lock);
#else
    v = mmap(NULL, size, PROT_READ | PROT_EXEC, MAP_SHARED, s->fd, (off_t)offset);
#endif
    if (v == MAP_FAILED) return NULL;
    views_count(size, 1);
    if (base) *base = v;
    return v;
}

/* The calling thread takes what it gives back again itself (mg_mem_hold_places): it stays mapped, and is mapped over. */
static MG_THREAD_LOCAL bool t_holds_places;

/* A copy-on-write view (MAP_PRIVATE) at exactly `at`, no access until protected: the kernel's hint, followed where the range is free. */
void *mg_section_map_private(mg_section *s, u64 offset, size_t size, void *at)
{
    void *v;
    if (!s || !size || !at) return NULL;
    if (s->ashmem) {
        /*
         * ashmem's private view is anonymous memory, not a copy of the region: a copy is made, by a view of the region.
         * `at` is taken first: the view read from, placed where the kernel likes, went to `at` itself when it had just
         * been given back (a library's image, ld/mg_ld_text.c), and the copy could not be put there (an Xperia Z Ultra,
         * Android 5.1, kernel 3.4).
         */
        void *from;
        v = mmap(at, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MG_PRIVATE_EXTRA, -1, 0);
        if (v == MAP_FAILED) return NULL;
        if (v != at) {
            munmap(v, size);
            return NULL;
        }
        from = mmap(NULL, size, PROT_READ, MAP_SHARED, s->fd, (off_t)offset);
        if (from == MAP_FAILED) {
            munmap(v, size);
            return NULL;
        }
        memcpy(v, from, size);
        munmap(from, size);
        mprotect(v, size, PROT_NONE);
        views_count(size, 1);
        return v;
    }
#if defined(__QNXNTO__)
    /*
     * A private view is to be run (a library's text): of a file, whose private mappings BB10 lets run and keeps
     * copy-on-write -- the pages no copy wrote shared by every copy through the file's cache, a page a copy writes its own.
     * A section still in shared memory goes to its file first (its other views with it).
     */
    if (!s->on_file) {
        bool moved;
        pthread_mutex_lock(&g_views_lock);
        moved = section_to_file(s);
        pthread_mutex_unlock(&g_views_lock);
        if (!moved) return NULL;
    }
#endif
#if defined(__QNXNTO__)
    RAM_OWN_GOES(at, size);
#endif
    v = mmap(at, size, PROT_NONE, MAP_PRIVATE | MG_PRIVATE_EXTRA | (t_holds_places ? MAP_FIXED : 0), s->fd, (off_t)offset);
    if (v == MAP_FAILED) return NULL;
    if (v != at) {
        munmap(v, size);
        return NULL;
    }
    views_count(size, 1);
    return v;
}

/*
 * Whether libraries' code can be one section's views (ld/mg_ld_text.c): a view must show what is written into the section
 * after it was made, as the loader fills its texts as they are touched. memfd's private views do; ashmem's are copies made
 * when they are mapped (above), so a kernel without memfd (before 3.17: the phones of Android 4.4 to 7) keeps each copy
 * of a library's code private -- else a library's code was the zeros of a page not yet filled, and its constructors were
 * called at addresses of the file not moved to the copy's (an Xperia Z Ultra, Android 5.1: the self-test's libt_basic.so).
 */
bool mg_section_code_views(void)
{
#if defined(MG_HOST_ANDROID)
    static volatile i32 known = -1;
    if (known < 0) {
        mg_section *s = mg_section_create(4096);
        i32 k = s && !s->ashmem ? 1 : 0;
        mg_section_close(s);
        if (!k) mg_info("host: no memfd in this kernel, and ashmem's private views are copies: each copy of a library keeps its code of its own");
        known = k;
    }
    return known == 1;
#else
    return true;
#endif
}

/*
 * A file's section for views at exact addresses (mg_host.h): the file opened to be read, whose private mappings
 * (mg_section_map_private) are the file's pages, copies of their own where written, and may be run where the file's file
 * system allows it: tried, with `exec`, on its first page.
 */
#if defined(__QNXNTO__)
static bool g_ram_on;
static int ram_section(const char *path, bool exec, u64 *size);
#endif

mg_section *mg_section_of_file(const char *path, bool exec)
{
    struct stat st;
    mg_section *s;
    int fd;
    if (!path || mg_path_is_foreign(path)) return NULL;
#if defined(__QNXNTO__)
    if (g_ram_on) {
        /* (Kept in memory: a section to read of its copy. None to run: the caller copies the code, a tenth of a second for 20 MB.) */
        u64 size = 0;
        fd = ram_section(path, exec, &size);
        if (fd == -2) return NULL;
        if (fd >= 0) {
            if (!(s = (mg_section *)calloc(1, sizeof(*s)))) {
                close(fd);
                return NULL;
            }
            s->fd = fd;
            s->size = size;
            s->on_file = true;
            return s;
        }
    }
#endif
    fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return NULL;
    if (exec) {
        void *v = mmap(NULL, 4096, PROT_READ | PROT_EXEC, MAP_PRIVATE | MG_PRIVATE_EXTRA, fd, 0);
        if (v == MAP_FAILED) {
            close(fd);
            return NULL;
        }
        munmap(v, 4096);
    }
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || !(s = (mg_section *)calloc(1, sizeof(*s)))) {
        close(fd);
        return NULL;
    }
    s->fd = fd;
#if defined(__QNXNTO__)
    s->size = (u64)st.st_size;
    s->on_file = true;
#endif
    return s;
}

/*
 * Such a view put over a reservation (mg_host.h): mapped over it at once (MAP_FIXED), what follows it left as it is. A
 * failed MAP_FIXED may have taken the old mapping away: it is reserved again.
 */
int mg_section_map_over(mg_section *s, u64 offset, size_t size, void *at, size_t whole, bool *head, bool *tail)
{
    void *v;
    *head = *tail = true;
    if (!s || !size || size > whole || s->ashmem) return 0;
#if defined(__QNXNTO__)
    if (!s->on_file) return 0;
    RAM_OWN_GOES(at, whole);
#endif
    v = mmap(at, size, PROT_NONE, MAP_PRIVATE | MG_PRIVATE_EXTRA | MAP_FIXED, s->fd, (off_t)offset);
    if (v == MAP_FAILED) {
        *head = mmap(at, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED | MG_RESERVE_EXTRA, -1, 0) == at;
        return *head ? 0 : -1;
    }
    views_count(size, 1);
    return 1;
}

/* Such a view unmapped and its place reserved again at once: an anonymous reservation mapped over it (MAP_FIXED). */
void *mg_section_unmap_reserve(void *base, size_t size)
{
    void *p;
    if (!base || !size) return NULL;
#if defined(__QNXNTO__)
    view_remove(base);
    if (g_ram_views) ram_view_gone(base, size);
#endif
    p = mmap(base, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED | MG_RESERVE_EXTRA, -1, 0);
    views_count(size, -1);
    return p == base ? p : NULL;
}

/* A view of a file holds its file here: an unlinked or replaced file stays for whoever has it mapped. */
bool mg_view_holds_file(const void *base) { return base != NULL; }

void mg_section_unmap(void *base, size_t size)
{
    if (!base || !size) return;
#if defined(__QNXNTO__)
    view_remove(base);
    out_write(base, size, true);
    if (g_ram_views) ram_view_gone(base, size);
#endif
    if (t_holds_places) mmap(base, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED | MG_RESERVE_EXTRA, -1, 0);
    else munmap(base, size);
    views_count(size, -1);
}

bool mg_section_write(mg_section *s, u64 offset, const void *buf, size_t n)
{
    const u8 *p = (const u8 *)buf;
    if (!s) return false;
    while (n) {
        ssize_t w = pwrite(s->fd, p, n, (off_t)offset);
        if (w < 0 && errno == EINTR) continue;
        if (w <= 0) return false;
        p += w;
        offset += (u64)w;
        n -= (size_t)w;
    }
    return true;
}

void mg_section_close(mg_section *s)
{
    if (!s) return;
#if defined(__QNXNTO__)
    views_forget(s);
#endif
    close(s->fd);
    free(s);
}

void mg_mem_hold_places(bool on) { t_holds_places = on; }
u64 mg_mem_places_waited(void) { return 0; }
void mg_host_pages_said(const char *when) { (void)when; }
void mg_host_page_costs(const char *file, void (*line)(const char *text, void *user), void *user) { (void)file; line("not measured on this host", user); }

void *mg_mem_reserve_at(void *p, size_t size)
{
    /* A hint, which the kernel follows when the range is free; anything else is given back. */
    void *got = p ? mmap(p, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA | (t_holds_places ? MAP_FIXED : 0), -1, 0) : MAP_FAILED;
    if (got == MAP_FAILED) return NULL;
    if (got != p) {
        munmap(got, size);
        return NULL;
    }
    return got;
}

/*
 * The write watch made of page protection: QNX's, and an Android phone's, whose old kernel has no soft-dirty bits (3.11)
 * nor userfaultfd's write protection (5.7) to be asked instead. Without it, on the Xperia Z Ultra (Android 5.1, 3.4), every
 * collection of VK's 155 MB stopped the app for 350 to 400 ms while it marked, one every second or so as it ran.
 */
#if defined(__QNXNTO__) || defined(MG_HOST_ANDROID)
#define MG_WATCH_BY_PROTECTION 1
#else
#define MG_WATCH_BY_PROTECTION 0
#endif

#if MG_WATCH_BY_PROTECTION
/*
 * A write watch of QNX's (mg_mem_alloc_watched): QNX has none of its own, as Windows' MEM_WRITE_WATCH is; it is made of page
 * protection. A watched page is read-only until it is written: the write faults, and the fault handler (on_signal) notes
 * the page written and makes it writable, and the store is done again (QNX resumes a fault whose page was made accessible
 * in its handler: probe/segvprobe.c). Starting the watch again (mg_mem_written_pages' reset) makes the written pages
 * read-only once more. A page is so in one of three states: read-only and not written, writable and written, or neither
 * (decommitted) -- never writable and not written, so no store is missed; the state is changed under one lock, signals
 * blocked meanwhile (a thread stopped holding it would stop the collector that asks). What the system itself writes into a
 * watched page (a read(2) into a buffer there) cannot fault into the handler: the host opens those pages first
 * (BEFORE_SYSTEM_WRITE). Without it every collection of the Java heap stopped the app while it marked, 0.6 to 0.9 s each
 * in Play Store on the Leap.
 */
#define WATCH_REGIONS 1024
typedef struct watch_region {
    u8 *volatile base;                 /* NULL: a free entry */
    size_t size;
    u32 *written, *ro;                 /* a bit a page */
} watch_region;
static watch_region g_watched[WATCH_REGIONS];
static volatile i32 g_nwatched;        /* entries in use or once used */
static pthread_mutex_t g_watch_mx = PTHREAD_MUTEX_INITIALIZER;

#define WBIT(a, i) (((a)[(i) >> 5] >> ((i) & 31)) & 1u)
#define WSET(a, i) ((a)[(i) >> 5] |= 1u << ((i) & 31))
#define WCLR(a, i) ((a)[(i) >> 5] &= ~(1u << ((i) & 31)))

/*
 * The signals a thread holds back while it has the watch's lock: every one, the collector's stop among them. On 32-bit
 * bionic before API 28 sigset_t is 32 bits and pthread_sigmask holds back none of the real-time signals past it -- the
 * stop's (SUSPEND_SIGNAL, bionic's SIGRTMIN being 35) among them: a thread was stopped holding the lock, and the
 * collector's helpers, asking for the written pages at the second stop, waited for it until the stop's watch gave the
 * stop up 5 s later, the app standing still (VK starting on the Xperia Z Ultra, every other start). There the kernel's
 * own mask of 64 signals is set (rt_sigprocmask).
 */
#if defined(__BIONIC__) && !defined(__LP64__)
typedef struct { unsigned long w[2]; } watch_mask;
static void watch_mask_block(watch_mask *old)
{
    watch_mask all;
    all.w[0] = all.w[1] = ~0ul;
    syscall(__NR_rt_sigprocmask, SIG_BLOCK, &all, old, sizeof(all));
}
static void watch_mask_set(const watch_mask *old) { syscall(__NR_rt_sigprocmask, SIG_SETMASK, old, NULL, sizeof(*old)); }
#else
typedef sigset_t watch_mask;
static void watch_mask_block(watch_mask *old)
{
    sigset_t all;
    sigfillset(&all);
    pthread_sigmask(SIG_BLOCK, &all, old);
}
static void watch_mask_set(const watch_mask *old) { pthread_sigmask(SIG_SETMASK, old, NULL); }
#endif

/*
 * Signals blocked only once the lock is had: a thread that waits for it stays open to the collector's stop meanwhile (with
 * them blocked while it waited, a stop of Play Store's waited 445 ms for one). Tried with them blocked, and if it is held,
 * let go and waited for a little.
 */
static void watch_lock(watch_mask *old)
{
    int tries = 0;
    for (;;) {
        watch_mask_block(old);
        if (pthread_mutex_trylock(&g_watch_mx) == 0) return;
        watch_mask_set(old);
        /* (Never the lock itself with signals open: a thread stopped holding it would stop the collector.) */
        if (++tries < 20) {
            sched_yield();
        } else {
            struct timespec ts = { 0, 100000 };
            nanosleep(&ts, NULL);
        }
    }
}

static void watch_unlock(const watch_mask *old)
{
    pthread_mutex_unlock(&g_watch_mx);
    watch_mask_set(old);
}

/* The region holding p (unlocked: looked at again under the lock before use). */
static watch_region *watch_find(const void *p)
{
    i32 i, n = g_nwatched;
    for (i = 0; i < n; i++) {
        u8 *b = g_watched[i].base;
        if (b && (const u8 *)p >= b && (const u8 *)p < b + g_watched[i].size) return &g_watched[i];
    }
    return NULL;
}

/* Under the lock: the pages of [p, p + size) in watched regions made writable and written (open) or left so and not written, decommitted (!open). */
static void watch_mark_locked(const void *p, size_t size, bool open)
{
    i32 i, n = g_nwatched;
    const u8 *a = (const u8 *)p, *e = a + size;
    for (i = 0; i < n; i++) {
        watch_region *r = &g_watched[i];
        size_t k, k0, k1;
        if (!r->base || e <= r->base || a >= r->base + r->size) continue;
        k0 = (size_t)((a > r->base ? a : r->base) - r->base) / MG_PAGE;
        k1 = ((size_t)((e < r->base + r->size ? e : r->base + r->size) - r->base) + MG_PAGE - 1) / MG_PAGE;
        for (k = k0; k < k1; k++) {
            WCLR(r->ro, k);
            if (open) WSET(r->written, k);
            else WCLR(r->written, k);
        }
    }
}

static bool watch_overlaps(const void *p, size_t size)
{
    i32 i, n = g_nwatched;
    const u8 *a = (const u8 *)p, *e = a + size;
    for (i = 0; i < n; i++) {
        u8 *b = g_watched[i].base;
        if (b && e > b && a < b + g_watched[i].size) return true;
    }
    return false;
}

/* What the system is about to write into: its watched pages not yet written opened, as a store there would. */
static void watch_system_write(void *p, size_t size)
{
    watch_mask old;
    i32 i, n;
    const u8 *a = (const u8 *)p, *e = a + size;
    if (!g_nwatched || !size || !watch_overlaps(p, size)) return;
    watch_lock(&old);
    n = g_nwatched;
    for (i = 0; i < n; i++) {
        watch_region *r = &g_watched[i];
        size_t k, k0, k1, run;
        if (!r->base || e <= r->base || a >= r->base + r->size) continue;
        k0 = (size_t)((a > r->base ? a : r->base) - r->base) / MG_PAGE;
        k1 = ((size_t)((e < r->base + r->size ? e : r->base + r->size) - r->base) + MG_PAGE - 1) / MG_PAGE;
        for (k = k0; k < k1;) {
            if (!WBIT(r->ro, k)) {
                k++;
                continue;
            }
            for (run = k; k < k1 && WBIT(r->ro, k); k++) {}
            if (mprotect(r->base + run * MG_PAGE, (k - run) * MG_PAGE, PROT_READ | PROT_WRITE) == 0)
                for (; run < k; run++) {
                    WCLR(r->ro, run);
                    WSET(r->written, run);
                }
        }
    }
    watch_unlock(&old);
}

/* Under the lock: every read-only run of pages [k0, k1) of `r` made writable and written, each run one mprotect (a mapping). */
static void watch_open_locked(watch_region *r, size_t k0, size_t k1)
{
    size_t k, run;
    for (k = k0; k < k1;) {
        if (!WBIT(r->ro, k)) {
            k++;
            continue;
        }
        for (run = k; k < k1 && WBIT(r->ro, k); k++) {}
        if (mprotect(r->base + run * MG_PAGE, (k - run) * MG_PAGE, PROT_READ | PROT_WRITE) == 0)
            for (; run < k; run++) {
                WCLR(r->ro, run);
                WSET(r->written, run);
            }
    }
}

/* A fault at `a`: a store into a watched page not yet written -- noted, the page made writable, the store done again. */
static bool watch_fault(mg_addr a)
{
    watch_region *r = watch_find((const void *)a);
    watch_mask old;
    bool done = false;
    if (!r) return false;
    watch_lock(&old);
    if (r->base && (u8 *)a >= r->base && (u8 *)a < r->base + r->size) {
        size_t k = (size_t)((u8 *)a - r->base) / MG_PAGE;
        if (WBIT(r->ro, k)) {
            if (mprotect(r->base + k * MG_PAGE, MG_PAGE, PROT_READ | PROT_WRITE) == 0) {
                WCLR(r->ro, k);
                WSET(r->written, k);
                done = true;
            } else {
                /*
                 * (Linux: no mapping left to split the page off into -- vm.max_map_count, 65530 -- as a page opened between
                 * read-only ones takes two. Every read-only run of the region is opened instead, each a whole mapping,
                 * which merges them, and taken for written: the collector looks at them all, and nothing is missed.)
                 */
                watch_open_locked(r, 0, r->size / MG_PAGE);
                done = !WBIT(r->ro, k);
            }
        } else {
            /* (Opened by another thread meanwhile: writable now.) */
            done = WBIT(r->written, k) != 0;
        }
    }
    watch_unlock(&old);
    return done;
}

static void watch_forget(void *p)
{
    watch_mask old;
    i32 i;
    if (!g_nwatched) return;
    watch_lock(&old);
    for (i = 0; i < g_nwatched; i++)
        if (g_watched[i].base == (u8 *)p) {
            g_watched[i].base = NULL;
            free(g_watched[i].written);
            free(g_watched[i].ro);
            g_watched[i].written = g_watched[i].ro = NULL;
            break;
        }
    watch_unlock(&old);
}
#endif

bool mg_mem_commit(void *p, size_t size, int prot)
{
    exec_abilities_once();
#if defined(__QNXNTO__)
    RAM_OWN_GOES(p, size);
#endif
#if MG_WATCH_BY_PROTECTION
    if (g_nwatched && watch_overlaps(p, size)) {
        watch_mask old;
        bool ok;
        watch_lock(&old);
        ok = mprotect(p, size, prot_of(prot)) == 0;
        if (ok) watch_mark_locked(p, size, true);
        watch_unlock(&old);
        return ok;
    }
#endif
    return mprotect(p, size, prot_of(prot)) == 0;
}

bool mg_mem_rwx(void) { exec_abilities_once(); return true; }

bool mg_mem_protect(void *p, size_t size, int prot)
{
#if defined(__QNXNTO__)
    if (RAM_OWN(p, size)) {
        /* (Under the lock: ram_views_back asks what a view's pages allow and maps the file so.) */
        bool ok;
        pthread_mutex_lock(&g_ram_views_lock);
        if (prot_of(prot) & PROT_WRITE) ram_views_off(p, size);
        ok = mprotect(p, size, prot_of(prot)) == 0;
        pthread_mutex_unlock(&g_ram_views_lock);
        return ok;
    }
#endif
    return mprotect(p, size, prot_of(prot)) == 0;
}

bool mg_mem_protect_copies(void *p, size_t size) { return mg_mem_protect(p, size, MG_PROT_RW); }

bool mg_mem_stack_end(void *p, size_t size) { return mprotect(p, size, PROT_NONE) == 0; }

bool mg_mem_decommit(void *p, size_t size)
{
    void *q;
#if defined(__QNXNTO__)
    RAM_OWN_GOES(p, size);
#endif
#if MG_WATCH_BY_PROTECTION
    if (g_nwatched && watch_overlaps(p, size)) {
        watch_mask old;
        watch_lock(&old);
        q = mmap(p, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA | MAP_FIXED, -1, 0);
        if (q != MAP_FAILED) watch_mark_locked(p, size, false);
        watch_unlock(&old);
        return q != MAP_FAILED;
    }
#endif
    q = mmap(p, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA | MAP_FIXED, -1, 0);
    return q != MAP_FAILED;
}

bool mg_mem_protect_committed(void *p, size_t size, int prot) { return mg_mem_protect(p, size, prot); }
i64 mg_mem_committed(const void *p, size_t size)
{
    (void)p;
    (void)size;
    return -1;
}

#if defined(__QNXNTO__)
/* (QNX has no mincore: which pages of a stack were touched cannot be asked.) */
i64 mg_mem_touched_from(const void *lo, const void *hi)
{
    (void)lo; (void)hi;
    return -1;
}
#else
i64 mg_mem_touched_from(const void *lo, const void *hi)
{
    const uintptr_t page = (uintptr_t)sysconf(_SC_PAGESIZE);
    uintptr_t a = ((uintptr_t)lo + page - 1) & ~(page - 1), end = (uintptr_t)hi & ~(page - 1);
    unsigned char v[64];
    while (a < end) {
        size_t n = (size_t)((end - a) / page), i;
        if (n > sizeof(v)) n = sizeof(v);
        if (mincore((void *)a, n * page, (void *)v) != 0) return -1;
        for (i = 0; i < n; i++)
            if (v[i] & 1) return (i64)((uintptr_t)hi - (a + i * page));
        a += n * page;
    }
    return 0;
}
#endif

/*
 * BlackBerry 10 takes pages back with their addresses open (posix_madvise's POSIX_MADV_DISCARD_NP; probe/madvcost.c: half of
 * what closing them and opening them at the fault of the next touch takes, 256 MB never touched in 2 ms). Closed, each 64 KB
 * was opened by a message to the process manager under the lock every mmap, munmap, mprotect, madvise and fault of the app's
 * takes: up to 1.8 s of one, with TikTok Lite's 24 to 28 threads behind it (the Leap, 2026-12-27). Not for a region whose
 * writes the collector watches: a page there that reads as zeros now has changed, and is to be told as written.
 */
#if defined(__QNXNTO__)
bool mg_mem_touch_fills(void) { return true; }
bool mg_mem_view_stale(void) { return true; }
void mg_mem_view_again(void *p, size_t n) { msync(p, n, MS_INVALIDATE); }
#else
bool mg_mem_touch_fills(void) { return false; }     /* (Linux could: closed as on Windows, which is what the layer above is tried by.) */
#endif

size_t mg_mem_discard(void *p, size_t size, void (*fn)(u8 *at, size_t n, void *user), void *user)
{
    if (!fn) {
#if defined(__QNXNTO__)
#if MG_WATCH_BY_PROTECTION
        if (g_nwatched && watch_overlaps(p, size)) return 0;
#endif
        RAM_OWN_GOES(p, size);
        return posix_madvise(p, size, POSIX_MADV_DISCARD_NP) == 0 ? size : 0;
#else
        return 0;
#endif
    }
    /* Decommitted as on Windows: no access until committed again, zero then. */
    fn((u8 *)p, size, user);
    return mg_mem_decommit(p, size) ? size : 0;
}

static void (*g_before_system_write)(void *p, size_t size);
void mg_mem_set_before_system_write(void (*fn)(void *p, size_t size)) { g_before_system_write = fn; }

/* (msync says ENOMEM of a page nobody mapped, and does nothing here to one that is.) */
int mg_mem_there(const void *p)
{
    int r;
    do r = msync((void *)((uintptr_t)p & ~(uintptr_t)(sysconf(_SC_PAGESIZE) - 1)), 1, MS_ASYNC); while (r != 0 && errno == EINTR);
    return r == 0 ? 1 : errno == ENOMEM ? 0 : -1;
}
bool mg_mem_page_state(const void *p, bool *committed, int *prot)
{
    (void)p;
    (void)committed;
    (void)prot;
    return false;
}
int mg_mem_writable(const void *p)
{
    int fds[2], w;
    if (pipe(fds) != 0) return -1;
    w = write(fds[1], p, 1) != 1 ? 0 : read(fds[0], (void *)p, 1) == 1 ? 1 : 0;
    close(fds[0]);
    close(fds[1]);
    return w;
}
#if MG_WATCH_BY_PROTECTION
#define BEFORE_SYSTEM_WRITE(p, n) do { if (g_before_system_write && (n)) g_before_system_write((p), (n)); watch_system_write((p), (n)); } while (0)
#else
#define BEFORE_SYSTEM_WRITE(p, n) do { if (g_before_system_write && (n)) g_before_system_write((p), (n)); } while (0)
#endif
static void (*g_before_system_read)(const void *p, size_t size);
void mg_mem_set_before_system_read(void (*fn)(const void *p, size_t size)) { g_before_system_read = fn; }
/* Whether a call that was to read [p, p + n) and could not (EFAULT) is to be made again: once, its pages made there (mg_host.h). */
static bool read_mended(const void *p, size_t n, bool *tried)
{
    if (errno != EFAULT || *tried || !g_before_system_read || !n) return false;
    *tried = true;
    g_before_system_read(p, n);
    return true;
}
/* A call that reads the app's `buf`, made again where a signal broke into it and where its pages were not there. */
#define READING(call) ({ __typeof__(call) reading_r_; bool reading_t_ = false; do reading_r_ = (call); while (reading_r_ < 0 && (errno == EINTR || read_mended(buf, n, &reading_t_))); reading_r_; })

void mg_mem_release(void *p, size_t size)
{
#if MG_WATCH_BY_PROTECTION
    watch_forget(p);
#endif
#if defined(__QNXNTO__)
    RAM_OWN_GOES(p, size);
#endif
    if (!t_holds_places) munmap(p, size);
}

void mg_icache_flush(void *p, size_t size)
{
#if defined(__QNXNTO__)
    /* QNX: flush the data cache and invalidate the i-cache over the range (proven on the device: probe/mg_probe.c). */
    msync(p, size, MS_SYNC | MS_INVALIDATE_ICACHE);
#elif defined(__arm__) || defined(__aarch64__)
    __builtin___clear_cache((char *)p, (char *)p + size);
#else
    (void)p; (void)size;
#endif
}

void *mg_mem_alloc(size_t size)
{
    void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MG_PRIVATE_EXTRA, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

void *mg_mem_alloc_paged(size_t size, const char *dir)
{
    (void)size;
    (void)dir;
    return NULL;
}
void mg_mem_paged_stats(u64 *bytes, u64 *in_memory) { *bytes = *in_memory = 0; }

/* (QNX's and Android's write watch is made of page protection, above; elsewhere none: a caller takes every page for written.) */
void *mg_mem_alloc_watched(size_t size)
{
#if MG_WATCH_BY_PROTECTION
    size_t pages = size / MG_PAGE, words = (pages + 31) / 32;
    u32 *written, *ro;
    watch_mask old;
    i32 i;
    void *p;
    if (!size || size % MG_PAGE) return NULL;
    written = (u32 *)malloc(words * 4);
    ro = (u32 *)calloc(words, 4);
    p = written && ro ? mg_mem_alloc(size) : NULL;
    if (!p) {
        free(written);
        free(ro);
        return NULL;
    }
    /* (Written since it was made, every page, until the watch is first started again.) */
    memset(written, 0xff, words * 4);
    watch_lock(&old);
    for (i = 0; i < g_nwatched && g_watched[i].base; i++) {}
    if (i < WATCH_REGIONS) {
        g_watched[i].size = size;
        g_watched[i].written = written;
        g_watched[i].ro = ro;
        __sync_synchronize();
        g_watched[i].base = (u8 *)p;
        if (i == g_nwatched) g_nwatched = i + 1;
    }
    watch_unlock(&old);
    if (i >= WATCH_REGIONS) {
        free(written);
        free(ro);
        munmap(p, size);
        return NULL;
    }
    return p;
#else
    (void)size;
    return NULL;
#endif
}

/* (The space is not walked here: the caller makes it as before, mg_host.h.) */
void *mg_mem_alloc_fit(size_t size, bool watched)
{
    (void)size;
    (void)watched;
    return NULL;
}

void mg_mem_fit_window(void *lo, void *hi)
{
    (void)lo;
    (void)hi;
}

u32 mg_host_last_error(void) { return (u32)errno; }

int mg_mem_written_pages(void *p, size_t size, u32 *out, int max, bool reset)
{
#if MG_WATCH_BY_PROTECTION
    watch_region *r = g_nwatched ? watch_find(p) : NULL;
    watch_mask old;
    size_t k, k0, k1, run;
    int n = 0;
    if (!r) return -1;
    watch_lock(&old);
    if (!r->base || (u8 *)p < r->base || (u8 *)p + size > r->base + r->size) {
        watch_unlock(&old);
        return -1;
    }
    k0 = (size_t)((u8 *)p - r->base) / MG_PAGE;
    k1 = k0 + (size + MG_PAGE - 1) / MG_PAGE;
    for (k = k0; k < k1; k++)
        if (WBIT(r->written, k)) {
            if (n < max) out[n] = (u32)(k - k0);
            n++;
        }
    /* The watch started again: the written pages made read-only and not written (one that cannot be stays as it is). */
    if (reset)
        for (k = k0; k < k1;) {
            if (!WBIT(r->written, k)) {
                k++;
                continue;
            }
            for (run = k; k < k1 && WBIT(r->written, k); k++) {}
            if (mprotect(r->base + run * MG_PAGE, (k - run) * MG_PAGE, PROT_READ) == 0)
                for (; run < k; run++) {
                    WCLR(r->written, run);
                    WSET(r->ro, run);
                }
        }
    watch_unlock(&old);
    return n > max ? -1 : n;
#else
    (void)p;
    (void)size;
    (void)out;
    (void)max;
    (void)reset;
    return -1;
#endif
}

/*
 * The watch let go: the read-only pages of [p, p + size) made writable and written, a run at a time. VK's sweeps on the
 * Xperia Z Ultra wrote some 35,000 pages of its 140 MB heap, each a fault, two changes of the signal mask and an mprotect
 * that split a mapping, the four sweepers taking turns on the watch's lock and the kernel's: 0.5 s with the heap locked,
 * the app's threads waiting for it to make anything -- ExoPlayer's among them, and its track of 250 ms ran dry: a gap in
 * the music at every collection.
 */
void mg_mem_watch_open(void *p, size_t size)
{
#if MG_WATCH_BY_PROTECTION
    watch_region *r = g_nwatched ? watch_find(p) : NULL;
    watch_mask old;
    if (!r) return;
    watch_lock(&old);
    if (r->base && (u8 *)p >= r->base && (u8 *)p + size <= r->base + r->size) {
        const size_t k0 = (size_t)((u8 *)p - r->base) / MG_PAGE;
        watch_open_locked(r, k0, k0 + (size + MG_PAGE - 1) / MG_PAGE);
    }
    watch_unlock(&old);
#else
    (void)p;
    (void)size;
#endif
}

#if defined(__QNXNTO__)
/*
 * Every processor's stores under way finished (Windows' FlushProcessWriteBuffers), on QNX, which has no such call: the
 * calling thread is made to run on each processor in turn (its run mask, ThreadCtl), at a high priority meanwhile so
 * that it is not kept waiting there. For it to run on one, that processor has switched from whatever ran there through
 * the kernel's scheduler, whose locks are barriers: what that thread stored before is seen by what this one reads after
 * -- Linux's membarrier rests on the same. Then the mask and the priority as they were. False where it cannot be sure
 * it ran on every one (the collector then takes every page for written). With it the collector looks at the pages
 * written while it marked before its second stop, the app running (precleaning: mg_dvm_gc.c).
 */
bool mg_mem_flush_writes(void)
{
    struct sched_param was, high;
    int policy, i, n = _syspage_ptr ? _syspage_ptr->num_cpu : 1, tries;
    unsigned mask, all = 0;
    bool ok = true, raised = false, masked = false;
    if (n <= 1) {
        __sync_synchronize();
        return true;
    }
    if (n > 32) return false;
    if (pthread_getschedparam(pthread_self(), &policy, &was) == 0) {
        static const int prios[] = { 63, 40, 30, 21 };
        for (i = 0; i < (int)MG_COUNT(prios) && !raised; i++) {
            if (prios[i] <= was.sched_priority) break;
            memset(&high, 0, sizeof(high));
            high.sched_priority = prios[i];
            raised = pthread_setschedparam(pthread_self(), SCHED_RR, &high) == 0;
        }
    }
    mask = 1u;
    if (ThreadCtl(_NTO_TCTL_RUNMASK_GET_AND_SET, &mask) == -1) ok = false;
    else {
        masked = true;
        all = mask ? mask : ~0u;
    }
    for (i = 0; ok && i < n; i++) {
        if (ThreadCtl(_NTO_TCTL_RUNMASK, (void *)(uintptr_t)(1u << i)) == -1) {
            ok = false;
            break;
        }
        for (tries = 0; (int)_cpupage_ptr->cpu != i && tries < 100; tries++) sched_yield();
        if ((int)_cpupage_ptr->cpu != i) ok = false;
        __sync_synchronize();
    }
    if (masked) ThreadCtl(_NTO_TCTL_RUNMASK, (void *)(uintptr_t)all);
    if (raised) pthread_setschedparam(pthread_self(), policy, &was);
    return ok;
}
#else
/* (Nothing is watched here: no store is ever to be found by a watch.) */
bool mg_mem_flush_writes(void) { return false; }
#endif

static u64 (*g_limit)(void), (*g_usage)(void);
void mg_mem_set_probe(u64 (*limit)(void), u64 (*usage)(void)) { g_limit = limit; g_usage = usage; }
#if defined(__QNXNTO__)
/*
 * QNX (BlackBerry 10): the phone's memory, as pidin info says it -- its RAM the syspage's "ram" entries, what is free the
 * size /proc gives in its stat -- and the process's own use (qnx_reserved), asked at
 * most once a second. Without them an app was told 1 GB, its use was 0 and the collector never saw memory short (the
 * owner asked whether Megler uses all the Leap's 2 GB, 2026-12-16). The process's limit is the phone's memory: BB10 gives
 * an app no smaller one; its 32-bit address space (1.7 GB) is the loader's to mind.
 */
static u64 qnx_available(void)
{
    struct stat st;
    return stat("/proc", &st) == 0 ? (u64)st.st_size : 0;
}

static u64 qnx_physical(void)
{
    static u64 total;
    if (!total) {
        /*
         * (No less than what is free and the system's own beside it: should the table's entries of that name not be all there is on some phone, the least size these phones come in that has room for both. A Leap's and a Z10's
         * say 2048 MB.)
         */
        static const u32 sizes[] = { 1024, 1536, 2048, 3072, 4096 };
        const struct asinfo_entry *as = SYSPAGE_ENTRY(asinfo);
        const char *strings = SYSPAGE_ENTRY(strings)->data;
        const u64 least = qnx_available() + ((u64)256 << 20);
        unsigned n = _syspage_ptr->asinfo.entry_size / sizeof(*as), i;
        u64 sum = 0, has;
        for (i = 0; i < n; i++)
            if (!strcmp(strings + as[i].name, "ram")) sum += as[i].end - as[i].start + 1;
        has = sum;
        for (i = 0; has < least && i < MG_COUNT(sizes); i++)
            if (((u64)sizes[i] << 20) >= least) has = (u64)sizes[i] << 20;
        if (has != sum) {
            mg_info("memory: the phone's table names %u MB of it, and %u MB are free: taken for a phone of %u MB; the table's memory:", (unsigned)(sum >> 20), (unsigned)((least >> 20) - 256), (unsigned)(has >> 20));
            for (i = 0; i < n; i++)
                if (strstr(strings + as[i].name, "ram") || strstr(strings + as[i].name, "mem"))
                    mg_info("memory:   %s %llx-%llx", strings + as[i].name, (unsigned long long)as[i].start, (unsigned long long)as[i].end);
        }
        total = has;
    }
    return total;
}

/*
 * What the phone counts of a process's memory is what its mappings have reserved, by /proc/self/vmstat: that much less may others have (probe/rsvprobe.c). Its private writable mappings are the next best, those
 * that take memory as they are touched left out -- which is nearly all an app has here: by them alone every log said some 10 MB, and so did the app hear of itself, until 0.1.0.86. (Under qnx_usage's `busy`.)
 */
static u64 qnx_reserved(void)
{
    static char text[4096];
    const int fd = open("/proc/self/vmstat", O_RDONLY);
    const ssize_t n = fd >= 0 ? read(fd, text, sizeof(text) - 1) : -1;
    const char *s;
    if (fd >= 0) close(fd);
    if (n <= 0) return 0;
    text[n] = 0;
    s = strstr(text, "anon_rsv=");
    return s ? (u64)strtoul(s + 9, NULL, 16) << 12 : 0;
}

static u64 qnx_usage(void)
{
    static volatile i32 busy;
    static u64 last, at;
    u64 now = mg_time_monotonic_ns();
    if (at && now - at < 1000000000ull) return last;
    if (mg_atomic_xchg(&busy, 1)) return last;
    {
        u64 sum = qnx_reserved();
        int fd = sum ? -1 : open("/proc/self/as", O_RDONLY), n = 0, i;
        procfs_mapinfo *maps = NULL;
        if (fd >= 0 && devctl(fd, DCMD_PROC_MAPINFO, NULL, 0, &n) == EOK && n > 0) {
            /* (It answers how many there are, not how many it gave: an app that has mapped more than the room for them meanwhile -- TikTok Lite as its feed begins -- ended on
               a read past the last.) */
            const int room = n + 256;
            maps = (procfs_mapinfo *)malloc(sizeof(*maps) * (size_t)room);
            if (maps && devctl(fd, DCMD_PROC_MAPINFO, maps, (int)(sizeof(*maps) * (size_t)room), &n) == EOK) {
                for (i = 0; i < n && i < room; i++)
                    if ((maps[i].flags & MAP_PRIVATE) && (maps[i].flags & PROT_WRITE) && !(maps[i].flags & MAP_LAZY)) sum += maps[i].size;
            }
            free(maps);
        }
        if (fd >= 0) close(fd);
        if (sum) last = sum;
        at = now;
    }
    mg_atomic_xchg(&busy, 0);
    return last;
}
#endif

u64 mg_mem_limit(void)
{
#if defined(__QNXNTO__)
    if (!g_limit) return qnx_physical();
#endif
    return g_limit ? g_limit() : 0;
}

u64 mg_mem_usage(void)
{
#if defined(__QNXNTO__)
    if (!g_usage) return qnx_usage();
#endif
    return g_usage ? g_usage() : 0;
}

/* Not known here (the tests run on whatever machine), but through a test's probe -- and on QNX, the phone's. */
static u64 (*g_available_probe)(void);
void mg_mem_set_available_probe(u64 (*available)(void)) { g_available_probe = available; }
u64 mg_mem_available(void)
{
#if defined(__QNXNTO__)
    if (!g_available_probe) return qnx_available();
#endif
    return g_available_probe ? g_available_probe() : 0;
}

/* (The mark is the system's own, pageout_lo of /proc/vm/stats on a BlackBerry Leap; what is available is its vmem_avail, the size of /proc.) */
#define QNX_APPS_END_BELOW ((u64)150 << 20)
static u64 (*g_room_probe)(void);
void mg_mem_set_room_probe(u64 (*room)(void)) { g_room_probe = room; }
u64 mg_mem_room(void)
{
    if (g_room_probe) return g_room_probe();
#if defined(__QNXNTO__)
    {
        const u64 available = qnx_available();
        if (available) return available > QNX_APPS_END_BELOW ? available - QNX_APPS_END_BELOW : 0;
    }
#endif
    return ~(u64)0;
}

u64 mg_mem_physical(void)
{
#if defined(__QNXNTO__)
    return qnx_physical();
#else
    return 0;
#endif
}

/* (Linux overcommits: no commit charge of the process's to say.) */
bool mg_mem_commit_charge(u64 *private_bytes, u64 *shared_bytes)
{
    (void)private_bytes;
    (void)shared_bytes;
    return false;
}

bool mg_mem_commit_peak(u64 *peak_bytes)
{
    (void)peak_bytes;
    return false;
}

u64 mg_mem_page_faults(void)
{
    struct rusage u;
    return getrusage(RUSAGE_SELF, &u) == 0 ? (u64)u.ru_minflt + (u64)u.ru_majflt : 0;
}

/* --------------------------------------------------------------- threads */

struct mg_thread {
    pthread_t t;
    mg_thread_fn fn;
    void *arg;
    /*
     * Stopped for the collector (mg_thread_suspend): its registers as the signal found them, whether it may go on, and
     * whether its handler is in its wait (1 from the registers' saving until it leaves the wait).
     */
    mg_thread_regs regs;
    volatile i32 go_on, stopped;
    /* An interruption is on its way to it, its handler not begun yet (mg_thread_interrupt). */
    volatile i32 interrupt_sent;
    /* How many hold it stopped now, and the lock its stops are begun and ended under (stops_lock). */
    i32 holders;
    volatile i32 stops_locked;
    /*
     * For the processor's profile (mg_thread_each): its name, its place in the list of the threads mg_thread_start started,
     * how deep it is in the layer's waits now (written by the thread alone), and the profile's word.
     */
    char name[24];
    mg_thread *list_prev, *list_next;
    bool listed;
    volatile i32 waits;
#if defined(__QNXNTO__)
    /* Where it was found, asked by mg_thread_where (1: asked, 2: said). */
    volatile i32 where;
    volatile mg_addr where_pc, where_sp;
#endif
    void *volatile note;
    /* The waits it came out of (mg_thread_wakes): written by the thread alone. */
    volatile i32 wakes;
    /* What it waits on (mg_thread_wait_of), as its latest wait began, and what it said of its next wait (mg_thread_wait_say). */
    volatile i32 wait_kind;
    const char *volatile wait_what;
    volatile bool wait_said;
    const void *volatile wait_on, *volatile wait_caller;
    const mg_thread *volatile wait_holder;
    const char *wait_say;
    /* What held it up (mg_thread_held_up): its time in the layer's waits (the outermost), the stops other threads made of
       it; and those keeping it from ending (mg_thread_hold). */
    u64 wait_from;
    volatile u64 waited_ns;
    volatile i32 stops;
    volatile u64 stop_from, stopped_ns;
    volatile i32 users;
    /* Its level as last asked (mg_thread_set_priority), and whether it ever was. */
    volatile i32 level;
    volatile bool placed, by_app;
#if defined(__QNXNTO__)
    /* Whom it waits for, and to whom it lent its priority for that (mg_thread_waits_for); how many lend it theirs now, and the highest (g_lend_lock). */
    mg_thread *waits_for, *lent[12];
    int nlent, lenders, lent_level;
    /* What the watch of the loans keeps of it (lend_watch): the loans it had, those it had at the last look, at how many looks in a row it had one, and that it is without for now. */
    u32 loans, loans_seen;
    int lent_looks;
    bool rests;
#endif
    /* In a copy of the process (mg_host_fork): a thread of the parent's, which is not here. Nothing is sent to it. */
    volatile i32 gone;
    /*
     * The kernel's number for it (Linux; 0 not known). Signals go to it by this, not by pthread_kill: a thread the layer did
     * not start ends unseen, its pthread_t is the next thread's that is made, and a stop meant for the one waited for ever
     * for the answer of the other -- the thread that waits on the sockets, which takes no signal (t_fork_ptrace, arm64).
     */
    volatile i32 tid;
};

#if defined(__linux__)
static void thread_note(mg_thread *t) { t->tid = (i32)syscall(SYS_gettid); }
static int thread_signal(mg_thread *t, int sig)
{
    return t->tid ? (syscall(SYS_tgkill, getpid(), t->tid, sig) == 0 ? 0 : errno) : pthread_kill(t->t, sig);
}
bool mg_thread_there(mg_thread *t) { return t && !t->gone && (!t->tid || syscall(SYS_tgkill, getpid(), t->tid, 0) == 0); }
#else
static void thread_note(mg_thread *t) { (void)t; }
static int thread_signal(mg_thread *t, int sig) { return pthread_kill(t->t, sig); }
bool mg_thread_there(mg_thread *t) { return t && !t->gone; }
#endif

static MG_THREAD_LOCAL mg_thread *t_current;

/*
 * The calling thread waits in one of the layer's waits from here to WAIT_END (mg_thread_waiting): nothing for a thread not
 * ours. WAIT_BEGIN_ON says what it waits on (mg_thread_wait_of), as mg_host_win32.c's.
 */
#define WAIT_BEGIN_ON(kind, name, on, holder)                                   \
    mg_thread *const waiter_ = t_current;                                       \
    if (waiter_) {                                                              \
        waiter_->wait_kind = (kind);                                            \
        waiter_->wait_what = waiter_->wait_say ? waiter_->wait_say : (name);    \
        waiter_->wait_said = waiter_->wait_say != NULL;                         \
        waiter_->wait_say = NULL;                                               \
        waiter_->wait_on = (on);                                                \
        waiter_->wait_caller = __builtin_return_address(0);                     \
        waiter_->wait_holder = (holder);                                        \
        if (waiter_->waits++ == 0) waiter_->wait_from = mg_time_monotonic_ns(); \
    }
#define WAIT_END()                     \
    if (waiter_ && --waiter_->waits == 0) waiter_->waited_ns += mg_time_monotonic_ns() - waiter_->wait_from, waiter_->wakes++

static void (*volatile g_end_hook)(void);
void mg_thread_set_end_hook(void (*fn)(void)) { g_end_hook = fn; }

/* The threads mg_thread_start started that run now (mg_thread_each): joined as each starts, left as it ends. */
static pthread_rwlock_t g_list_lock = PTHREAD_RWLOCK_INITIALIZER;
static mg_thread *g_list;
static void (*volatile g_leave_hook)(mg_thread *t);

void mg_thread_set_leave_hook(void (*fn)(mg_thread *t)) { g_leave_hook = fn; }

static void list_join(mg_thread *t)
{
    pthread_rwlock_wrlock(&g_list_lock);
    t->list_prev = NULL;
    t->list_next = g_list;
    if (g_list) g_list->list_prev = t;
    g_list = t;
    t->listed = true;
    pthread_rwlock_unlock(&g_list_lock);
}

static void list_leave(mg_thread *t)
{
    void (*hook)(mg_thread *) = g_leave_hook;
    if (!t || !t->listed) return;
    if (hook) hook(t);
    pthread_rwlock_wrlock(&g_list_lock);
    if (t->list_prev) t->list_prev->list_next = t->list_next;
    else g_list = t->list_next;
    if (t->list_next) t->list_next->list_prev = t->list_prev;
    t->listed = false;
    pthread_rwlock_unlock(&g_list_lock);
}

void mg_thread_each(void (*fn)(mg_thread *t, void *user), void *user)
{
    mg_thread *t;
    pthread_rwlock_rdlock(&g_list_lock);
    for (t = g_list; t; t = t->list_next) fn(t, user);
    pthread_rwlock_unlock(&g_list_lock);
}

const char *mg_thread_name(const mg_thread *t) { return t ? t->name : ""; }
bool mg_thread_waiting(const mg_thread *t) { return t && t->waits > 0; }

bool mg_thread_wait_of(const mg_thread *t, mg_thread_wait *w)
{
    memset(w, 0, sizeof(*w));
    if (!t || t->waits <= 0) return false;
    w->kind = (int)t->wait_kind;
    w->what = t->wait_what;
    w->said = t->wait_said;
    w->on = t->wait_on;
    w->from = t->wait_caller;
    w->holder = t->wait_holder;
    return true;
}

void mg_thread_wait_say(const char *what)
{
    if (t_current) t_current->wait_say = what;
}

bool mg_thread_interrupt_live(mg_thread *t, mg_addr stack_lo, mg_addr stack_hi)
{
    mg_thread *x;
    bool done = false;
    if (!t) return false;
    pthread_rwlock_rdlock(&g_list_lock);
    for (x = g_list; x && x != t; x = x->list_next) {}
    if (x) done = mg_thread_interrupt_on(t, stack_lo, stack_hi);
    pthread_rwlock_unlock(&g_list_lock);
    return done;
}

bool mg_thread_name_if_live(const mg_thread *t, char *out, size_t cap)
{
    mg_thread *x;
    bool found = false;
    if (!cap) return false;
    out[0] = 0;
    if (!t) return false;
    pthread_rwlock_rdlock(&g_list_lock);
    for (x = g_list; x && x != t; x = x->list_next) {}
    if (x) {
        mg_strlcpy(out, x->name, cap);
        found = true;
    }
    pthread_rwlock_unlock(&g_list_lock);
    return found;
}
void *volatile *mg_thread_note(mg_thread *t) { return &t->note; }

/* (The thread, ending, waits for its holders before its record can go: thread_main.) */
bool mg_thread_hold(mg_thread *t)
{
    if (!t) return false;
    mg_atomic_add(&t->users, 1);
    return true;
}
void mg_thread_let_go(mg_thread *t)
{
    if (t) mg_atomic_add(&t->users, -1);
}

void mg_thread_held_up(mg_thread *t, u64 *waited_ns, u32 *stops, u64 *stopped_ns)
{
    if (!t) t = t_current;
    *waited_ns = t ? t->waited_ns : 0;
    *stops = t ? (u32)t->stops : 0;
    *stopped_ns = t ? t->stopped_ns : 0;
}

static void *thread_main(void *p)
{
    mg_thread *t = (mg_thread *)p;
    t_current = t;
    thread_note(t);
    list_join(t);
    t->fn(t->arg);
    if (g_end_hook) g_end_hook();
    list_leave(t);
    while (mg_atomic_cas(&t->users, 0, 0) != 0) mg_thread_yield();
    return NULL;
}

void mg_thread_runs_app_code(void) { }
#if defined(__QNXNTO__)
/*
 * QNX's scheduler is strict, as Windows' is: a ready thread runs before every one of a lower priority, and threads of one
 * priority take the processor in turn, 4 ms each. Every thread of an app ran at the process's priority (10), and nothing an
 * app asked was done: the Play Store's main thread, among 150 threads at that priority, waited for a turn after each call
 * that blocked -- a stat of one of its files took 4 to 50 ms where the host's own costs 0.6, 466 of them 17 s in 10 s on
 * the BlackBerry Leap. So a level above normal is that many priorities above the others' (the app's UI thread, its render
 * thread, its audio).
 *
 * The threads at normal still waited for each other so. One that blocks for a moment goes to the end of the line, behind those that keep the
 * processors busy: with six of these an open, fstat, read and close of a small file takes 86 ms, with twelve 184, and alone 0.4
 * (probe/sporadic.c); in the 13 s of a start of the Play Store its threads waited 30 s in all for a thousand such calls, half of them threads
 * the app has put in the background. Linux lets a thread that has used little run before those that have used much. The like of it here is
 * SCHED_SPORADIC: a thread stands one priority above the process's until it has used its budget, some milliseconds of the processor in a
 * period, and at the process's for what is left of the period. So what asks for little is answered at once, and what is busy shares the
 * rest; none waits longer than a period for its next budget, a lock's holder among them. (Of the threads at the lower of the two priorities one
 * runs until it blocks or has a budget again: not in turns. So a long period makes the collector's stops longer: 47 ms on average with 200 ms, 34
 * with 100, 29 in turns.) Play Store's first page of content, four starts each in turn on the Leap: 6.4 s in turns, 6.1 with 10 ms of 50, 5.8 to 6.2 of 100, 5.8 of 200.
 *
 * A thread below normal has a budget too, and is not kept from the processor by those above it, as it would be at a priority of its own below theirs: the layer
 * has spins (a Java object's thin lock, a guest's FILE) that wait for a thread to go on, and what an app puts in the background is as often what its first page
 * waits for. A thread mg_thread_start starts has the budget of one at normal, not its creator's priority (QNX's threads inherit it). The flag no-thread-budgets: none, those
 * threads in turns as before; thread-budgets-<ms>-<ms below normal>-<ms the period>-<ms above normal>: others; no-thread-priorities: nothing of all this (mg_run.c).
 *
 * A thread the app itself puts above normal (mg_thread_set_priority_of_app: nice -4 and less) is there for a budget too, a larger one, and at the process's priority
 * for what is left of the period. On Android such a thread has a greater weight, and the rest go on beside it; here it kept them from the processors as long as it
 * ran. TikTok Lite's player waits for a video's data in a loop without a pause, each turn a message to its looper's thread: with the UI thread's work of them the two
 * had both processors for good, and the threads that were to bring the data never ran -- the app stood still at a swipe, every second time (the Leap, 2026-12-27).
 * The UI thread, and the layer's own threads (mg_thread_set_priority), are above normal without a budget.
 */
static int g_prio_base = 10;
static bool g_prio_off;
static int g_budget_ms = 10, g_budget_back_ms = 10, g_budget_above_ms = 30, g_budget_period_ms = 100;
#define BUDGET_BLOCKS 1000             /* a thread that blocks more often than this in a period is out of its budget too */

__attribute__((constructor)) static void prio_base_init(void)
{
    struct sched_param p;
    int policy;
    if (pthread_getschedparam(pthread_self(), &policy, &p) == 0) g_prio_base = p.sched_priority;
}

/* How a thread of that level is scheduled (`app`: the app asked for it): the policy, its parameters in p. */
static int prio_of_level(int level, bool app, struct sched_param *p)
{
    const int budget = level > 0 ? g_budget_above_ms : level < 0 ? g_budget_back_ms : g_budget_ms;
    memset(p, 0, sizeof(*p));
    p->sched_priority = g_prio_base;
    if (g_prio_off) return SCHED_RR;
    if (level > 0) {
        p->sched_priority += level + (g_budget_ms > 0 ? 1 : 0);
        if (!app) return SCHED_RR;
    }
    if (budget <= 0) return SCHED_RR;
    if (level <= 0) p->sched_priority++;
    p->sched_ss_low_priority = g_prio_base;
    p->sched_ss_max_repl = BUDGET_BLOCKS;
    p->sched_ss_repl_period.tv_nsec = (long)g_budget_period_ms * 1000000;
    p->sched_ss_init_budget.tv_nsec = (long)budget * 1000000;
    return SCHED_SPORADIC;
}

static bool prio_give(pthread_t t, int level, bool app)
{
    struct sched_param p;
    const int policy = prio_of_level(level, app, &p);
    return pthread_setschedparam(t, policy, &p) == 0;
}

/*
 * The caller is a thread of the layer's that has little to do and that at once -- it tells others that what they wait for came, a socket's data --: above every one
 * of the app's, for as long as it runs. Started as any thread is, it was at the process's priority, below all that has a budget.
 */
static void prio_at_once(void)
{
    struct sched_param p;
    if (g_prio_off) return;
    memset(&p, 0, sizeof(p));
    p.sched_priority = g_prio_base + 5;
    pthread_setschedparam(pthread_self(), SCHED_RR, &p);
}

void mg_thread_told(mg_thread *t, const char *name)
{
    if (name && name[0]) pthread_setname_np(t ? t->t : pthread_self(), name);
}

/* A thread's priority against what others lend it. */
static pthread_mutex_t g_lend_lock = PTHREAD_MUTEX_INITIALIZER;

static bool prio_set(mg_thread *t, int level, bool app)
{
    bool lent, given;
    mg_thread *of = t ? t : t_current;
    if (level < -2) level = -2;
    if (level > 3) level = 3;
    if (level <= 0) app = false;                /* (the same whoever asks) */
    if (!of) return !g_prio_off && prio_give(pthread_self(), level, app);
    pthread_mutex_lock(&g_lend_lock);
    /* (Asked again for what it has: a thread's budget is not made anew by that.) */
    given = of->level == level && of->by_app == app && of->placed;
    of->level = level;
    of->by_app = app;
    of->placed = true;
    /* (What it is lent now it keeps till that is over: lend_end.) */
    lent = of->lenders > 0;
    if (!given && !lent && !g_prio_off) given = prio_give(t ? t->t : pthread_self(), level, app);
    pthread_mutex_unlock(&g_lend_lock);
    return !g_prio_off && (given || lent);
}
bool mg_thread_set_priority(mg_thread *t, int level) { return prio_set(t, level, false); }
bool mg_thread_set_priority_of_app(mg_thread *t, int level) { return prio_set(t, level, true); }

void mg_thread_priorities_off(void) { g_prio_off = true; }

void mg_thread_budgets(int normal_ms, int background_ms, int above_ms, int period_ms)
{
    g_budget_ms = normal_ms;
    g_budget_back_ms = background_ms;
    g_budget_above_ms = above_ms;
    if (period_ms > 0) g_budget_period_ms = period_ms;
}

void mg_thread_budgets_apply(void)
{
    mg_thread *t;
    if (g_prio_off) return;
    pthread_rwlock_rdlock(&g_list_lock);
    for (t = g_list; t; t = t->list_next) if (t->placed) prio_give(t->t, t->level, t->by_app);
    pthread_rwlock_unlock(&g_list_lock);
}

void mg_thread_base_here(void)
{
    struct sched_param p;
    int policy;
    if (pthread_getschedparam(pthread_self(), &policy, &p) == 0) g_prio_base = p.sched_priority;
    mg_thread_budgets(0, 0, 0, 0);
}

/*
 * An app started out of sight for another's request is a process of its own at the same priority, and with two processors took half of them from the app in front:
 * TikTok Lite asks the Play Store for a module of its own a minute after its start, and the Play Store's start stood beside the video for two minutes. One lower, a
 * thread with a budget of it is level with those of the app in front that have used theirs: it goes on, on what is left.
 */
void mg_thread_base_behind(void)
{
    static volatile i32 done;
    mg_thread *t;
    if (g_prio_base < 3 || mg_atomic_xchg(&done, 1)) return;
    g_prio_base--;
    pthread_rwlock_rdlock(&g_list_lock);
    for (t = g_list; t; t = t->list_next) if (t->placed) prio_give(t->t, t->level, t->by_app);
    pthread_rwlock_unlock(&g_list_lock);
}

/*
 * A priority lent. The app's UI thread waits for a lock that a thread of its background pool holds, and that one waits for a processor behind everything above it:
 * Android's kernel has no lending of priorities in such a wait either, but shares the processors by weight, and has eight of them. TikTok Lite's UI thread stood 5.7
 * of ten seconds at the monitor of its settings' store, and an app that stands so does not answer a finger (the BlackBerry Leap, two processors, 2026-12-27).
 *
 * The holder runs at the waiter's level, for as long as it is waited for, with no budget to use up; and so does whom the holder waits for itself, four deep. The
 * threads of a level at normal lend nothing: theirs is the holder's own. The locks here are held for some instructions and one call of the kernel's.
 *
 * So whom the UI thread waits for can keep both processors for good while it waits itself for a thread of no rank: the UI thread waits for a task in the queue of a
 * pool, every thread of that pool has its priority, and two of them look again and again for what a third thread is to bring, which never runs. The app stood still
 * until it was closed: the test app `lending` made it so every time, on the Leap, and TikTok Lite stood so at a swipe (2026-12-30: two threads with 92 and 85 % of a
 * core for a minute, which ones its log does not say, and next to nothing for all others).
 *
 * A budget of the scheduler's for what is lent mends that and costs every start: threads with one are not taken in turns, and the UI thread waits behind them. TikTok
 * Lite's first frame came after 7.2 s on average without one, 8.0 with 70 ms of each 100, 8.4 with 900 of 1000 and 8.4 with 9 of 10, its first video 3 to 6 s later.
 * So a watch does it (lend_watch; 7.0 s): it looks four times a second while there are loans, and one that is a second old rests, its thread at its own priority for a
 * moment, before it goes on. The flag no-lend-rests: it does not.
 */
static void prio_lent(mg_thread *t)
{
    if (t->lent_level > t->level || t->by_app) prio_give(t->t, t->lent_level > t->level ? t->lent_level : t->level, false);
}

#define LEND_LOOK_NS 250000000ull
#define LEND_LOOKS 4                    /* at so many looks in a row a thread has had a loan before it rests */
#define LEND_REST_NS 60000000ull
#define LEND_REST_LONG_NS 125000000ull  /* ... from the twelfth look on, three seconds */
#define LEND_AGAIN 8                    /* so many new loans between two looks are the same still: a wait with a time limit, begun again */
static pthread_cond_t g_lend_wake = PTHREAD_COND_INITIALIZER;
static bool g_lend_idle;                /* the watch sleeps until there is a loan (g_lend_lock) */

/* Another waiter for t (g_lend_lock). */
static void lend_begins(mg_thread *t)
{
    t->lenders++;
    t->loans++;
    if (g_lend_idle) {
        g_lend_idle = false;
        pthread_cond_signal(&g_lend_wake);
    }
}

/* (Not in a copy of the process, which has none of its threads: a loan has no end there, as before.) */
static MG_HOSTCB void lend_watch(void *unused)
{
    int quiet = 0, said = 0;
    (void)unused;
    prio_at_once();
    for (;;) {
        char who[160];
        size_t at = 0;
        mg_thread *t;
        int n = 0, looks = 0;
        bool any = false;
        if (quiet >= 8) {
            pthread_mutex_lock(&g_lend_lock);
            g_lend_idle = true;
            while (g_lend_idle) pthread_cond_wait(&g_lend_wake, &g_lend_lock);
            pthread_mutex_unlock(&g_lend_lock);
            quiet = 0;
        }
        mg_sleep_ns(LEND_LOOK_NS);
        who[0] = 0;
        pthread_rwlock_rdlock(&g_list_lock);
        pthread_mutex_lock(&g_lend_lock);
        for (t = g_list; t; t = t->list_next) {
            if (t->lenders <= 0) {
                t->lent_looks = 0;
                continue;
            }
            any = true;
            t->lent_looks = t->lent_looks && t->loans - t->loans_seen > LEND_AGAIN ? 1 : t->lent_looks + 1;
            t->loans_seen = t->loans;
            if (t->lent_looks <= LEND_LOOKS) continue;
            t->rests = true;
            prio_give(t->t, t->level, t->by_app);
            if (t->lent_looks > looks) looks = t->lent_looks;
            if (n++ < 4 && said < 12) {
                char name[32] = "";
                pthread_getname_np(t->t, name, sizeof(name));
                at += mg_put(who + at, sizeof(who) - at, "%s%u (%s)", at ? ", " : "", (unsigned)t->t, name);
            }
        }
        pthread_mutex_unlock(&g_lend_lock);
        pthread_rwlock_unlock(&g_list_lock);
        quiet = any ? 0 : quiet + 1;
        if (!n) continue;
        /* (Said as it begins, and again when it lasts.) */
        if (looks == LEND_LOOKS + 1 || looks == 20) {
            if (said++ < 12) mg_info("threads: %d of them have been waited for by one above them for %d s: the others come in between now (%s)", n, looks / 4, who);
        }
        mg_sleep_ns(looks > 12 ? LEND_REST_LONG_NS : LEND_REST_NS);
        pthread_rwlock_rdlock(&g_list_lock);
        pthread_mutex_lock(&g_lend_lock);
        for (t = g_list; t; t = t->list_next) {
            if (!t->rests) continue;
            t->rests = false;
            if (t->lenders > 0) prio_lent(t);
        }
        pthread_mutex_unlock(&g_lend_lock);
        pthread_rwlock_unlock(&g_list_lock);
    }
}

void mg_thread_watch_loans(void)
{
    static volatile i32 started;
    mg_thread *t;
    if (g_prio_off || mg_atomic_xchg(&started, 1)) return;
    t = mg_thread_start(lend_watch, NULL, 64u * 1024u, "lend-watch");
    if (t) mg_thread_detach(t);
}

void mg_thread_waits_for(mg_thread *owner)
{
    mg_thread *const me = t_current, *t;
    int level, n;
    if (!me || !owner || owner == me || g_prio_off) return;
    pthread_rwlock_rdlock(&g_list_lock);
    pthread_mutex_lock(&g_lend_lock);
    me->waits_for = owner;
    level = me->lenders > 0 && me->lent_level > me->level ? me->lent_level : me->level;
    for (t = owner, n = 0; level > 0 && t && t != me && t->listed && n < 4; t = t->waits_for) {
        lend_begins(t);
        if (t->lenders == 1 || level > t->lent_level) {
            t->lent_level = level;
            prio_lent(t);
        }
        me->lent[n++] = t;
    }
    me->nlent = n;
    pthread_mutex_unlock(&g_lend_lock);
    pthread_rwlock_unlock(&g_list_lock);
}

void mg_thread_waits_for_too(mg_thread *t)
{
    mg_thread *const me = t_current;
    int level;
    if (!me || !t || t == me || g_prio_off) return;
    pthread_rwlock_rdlock(&g_list_lock);
    pthread_mutex_lock(&g_lend_lock);
    level = me->lenders > 0 && me->lent_level > me->level ? me->lent_level : me->level;
    if (level > 0 && t->listed && me->nlent < (int)MG_COUNT(me->lent)) {
        lend_begins(t);
        if (t->lenders == 1 || level > t->lent_level) {
            t->lent_level = level;
            prio_lent(t);
        }
        me->lent[me->nlent++] = t;
    }
    pthread_mutex_unlock(&g_lend_lock);
    pthread_rwlock_unlock(&g_list_lock);
}

bool mg_thread_can_lend(void) { return t_current && !g_prio_off && (t_current->level > 0 || t_current->lenders > 0); }

void mg_thread_waits_over(void)
{
    mg_thread *const me = t_current;
    int i;
    if (!me || (!me->waits_for && !me->nlent)) return;
    pthread_rwlock_rdlock(&g_list_lock);
    pthread_mutex_lock(&g_lend_lock);
    me->waits_for = NULL;
    for (i = 0; i < me->nlent; i++) {
        mg_thread *const t = me->lent[i];
        /* (One that ended meanwhile has nothing to give back: its record is there as long as the process is.) */
        if (--t->lenders == 0 && t->listed) prio_give(t->t, t->level, t->by_app);
    }
    me->nlent = 0;
    pthread_mutex_unlock(&g_lend_lock);
    pthread_rwlock_unlock(&g_list_lock);
}

/* Above all of the app's: what everybody waits for. */
static void prio_above(pthread_t t)
{
    struct sched_param p;
    memset(&p, 0, sizeof(p));
    p.sched_priority = g_prio_base + 4;
    pthread_setschedparam(t, SCHED_RR, &p);
}

/* The threads a stop waits for (mg_thread_hurry), under g_lend_lock: lent to, as by one that waits for them, until the stop is over. */
static mg_thread *g_hurried[64];
static int g_nhurried;

void mg_thread_hurry(mg_thread *t)
{
    if (!t || g_prio_off) return;
    pthread_rwlock_rdlock(&g_list_lock);
    pthread_mutex_lock(&g_lend_lock);
    if (t->listed && g_nhurried < (int)MG_COUNT(g_hurried)) {
        lend_begins(t);
        t->lent_level = 3;
        prio_above(t->t);
        g_hurried[g_nhurried++] = t;
    }
    pthread_mutex_unlock(&g_lend_lock);
    pthread_rwlock_unlock(&g_list_lock);
}

void mg_thread_stops_others(bool begins)
{
    mg_thread *const me = t_current;
    if (g_prio_off) return;
    if (begins) {
        prio_above(pthread_self());
        return;
    }
    pthread_rwlock_rdlock(&g_list_lock);
    pthread_mutex_lock(&g_lend_lock);
    while (g_nhurried > 0) {
        mg_thread *const t = g_hurried[--g_nhurried];
        if (--t->lenders == 0 && t->listed) prio_give(t->t, t->level, t->by_app);
    }
    if (!me || !me->lenders) prio_give(pthread_self(), me ? (int)me->level : 0, me && me->by_app);
    pthread_mutex_unlock(&g_lend_lock);
    pthread_rwlock_unlock(&g_list_lock);
}

/* (No lock taken: called in a copy of the process too, where another thread's hand may have been on any.) */
void mg_thread_before_all(bool begins)
{
    const mg_thread *const me = t_current;
    if (g_prio_off) return;
    if (begins) prio_above(pthread_self());
    else if (!me || !me->lenders) prio_give(pthread_self(), me ? (int)me->level : 0, me && me->by_app);
}

int mg_thread_lift_begin(void)
{
    const int level = t_current ? (int)t_current->level : 0;
    if (g_prio_off || level > 0 || (t_current && t_current->lenders > 0)) return -1;
    return prio_give(pthread_self(), 1, false) ? level + 2 : -1;
}

void mg_thread_lift_end(int was)
{
    if (was >= 0 && !(t_current && t_current->lenders > 0)) prio_give(pthread_self(), was - 2, false);
}
#else
void mg_thread_told(mg_thread *t, const char *name) { (void)t; (void)name; }
bool mg_thread_set_priority(mg_thread *t, int level)
{
    (void)t;
    (void)level;
    return false;
}
void mg_thread_priorities_off(void) { }
void mg_thread_budgets(int normal_ms, int background_ms, int above_ms, int period_ms) { (void)normal_ms; (void)background_ms; (void)above_ms; (void)period_ms; }
void mg_thread_budgets_apply(void) { }
void mg_thread_base_here(void) { }
void mg_thread_base_behind(void) { }
int mg_thread_lift_begin(void) { return -1; }
void mg_thread_lift_end(int was) { (void)was; }
#endif
void mg_thread_watch_starved(u64 after_ns) { (void)after_ns; }
void mg_thread_set_app(mg_thread *t) { (void)t; }
int mg_thread_priority(mg_thread *t, u32 *lifts)
{
    mg_thread *of = t ? t : t_current;
    if (lifts) *lifts = 0;
    return of ? of->level : 0;
}
bool mg_thread_ran_by_priority(u64 ran[MG_PRIO_RAN])
{
    memset(ran, 0, sizeof(u64) * MG_PRIO_RAN);
    return false;
}
/* (Linux's scheduler gives a thread of a higher nice value a share of the processor: a lock's holder is never kept from it.) */
u32 mg_thread_lock_lifts(void) { return 0; }
bool mg_machine_cpu_ns(u64 *idle, u64 *all)
{
    *idle = *all = 0;
    return false;
}

bool mg_thread_prefer_fast_cores(mg_thread *t, bool on)
{
    (void)t;
    (void)on;
    return false;
}

bool mg_host_has_fast_cores(void) { return false; }
bool mg_host_fast_cores_hard(void) { return false; }
bool mg_host_fast_cores_now(char *why, size_t size)
{
    if (why && size) why[0] = 0;
    return true;
}
bool mg_host_power_state(char *out, size_t size)
{
    if (size) out[0] = 0;
    return false;
}
bool mg_host_core_busy(char *out, size_t size)
{
    if (size) out[0] = 0;
    return false;
}

int mg_host_unwind(const mg_thread_regs *regs, const void *stack, mg_addr at, size_t len, mg_addr *out, int max)
{
    (void)regs;
    (void)stack;
    (void)at;
    (void)len;
    (void)out;
    (void)max;
    return 0;
}

u64 mg_thread_cpu_ns(mg_thread *t)
{
    clockid_t c = CLOCK_THREAD_CPUTIME_ID;
    struct timespec ts;
    if (t && pthread_getcpuclockid(t->t, &c) != 0) return 0;
    if (clock_gettime(c, &ts) != 0) return 0;
    return (u64)ts.tv_sec * 1000000000ull + (u64)ts.tv_nsec;
}

u64 mg_process_cpu_ns(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &ts) != 0) return 0;
    return (u64)ts.tv_sec * 1000000000ull + (u64)ts.tv_nsec;
}

u64 mg_thread_cycles(mg_thread *t) { return mg_thread_cpu_ns(t); }
u32 mg_thread_wakes(mg_thread *t) { return t ? (u32)t->wakes : 0; }

/* (A thread's clock here is user and kernel time together.) */
bool mg_thread_cpu_parts(mg_thread *t, u64 *user, u64 *kernel)
{
    *user = mg_thread_cpu_ns(t);
    *kernel = 0;
    return false;
}

mg_thread *mg_thread_current(void)
{
    if (!t_current) {
        t_current = (mg_thread *)mg_alloc(sizeof(*t_current));
        t_current->t = pthread_self();
        thread_note(t_current);
    }
    return t_current;
}

/* A signal of the host's own carries the interruption; its handler looks at where the thread was. */
#define INTERRUPT_SIGNAL (SIGRTMIN + 6)
static void (*g_interrupt_fn)(void);
static bool (*g_interrupt_in_guest)(mg_addr pc);

static volatile i32 g_interrupts_asked, g_interrupts_done;
/* The patcher's word for a register (mg_guest_scratch_where, below with the guest thread pointer), which on_interrupt keeps. */
#if defined(MG_HOST_ANDROID)
/* (On an Android device the three words are pthread keys' values, found by mg_android_slots_init: mg_host_android.h.) */
static mg_addr g_no_word;
static inline mg_addr *android_word(int slot)
{
    uintptr_t *w = mg_android_slot(slot);
    return w ? (mg_addr *)w : &g_no_word;
}
#define g_guest_scratch (*android_word(MG_ANDROID_SLOT_SCRATCH))
#else
static __thread mg_addr g_guest_scratch __attribute__((tls_model("initial-exec")));
#endif

void mg_thread_interrupt_report(char *out, size_t size)
{
    snprintf(out, size, "%d asked for, %d found the thread in guest code", (int)g_interrupts_asked, (int)g_interrupts_done);
}

/* The interrupted code's context while the thread runs the function it was sent to (mg_thread_interrupted_regs). */
static MG_THREAD_LOCAL void *t_interrupted_ctx;

bool mg_thread_interrupted_regs(mg_addr *regs, u32 *flags)
{
    ucontext_t *uc = (ucontext_t *)t_interrupted_ctx;
    int i;
    if (!uc) return false;
#if defined(__QNXNTO__) && defined(__arm__)
    /* (QNX ARM: r0..r15 in cpu.gpr[], the status word in cpu.spsr, as for a stop: on_suspend.) */
    for (i = 0; i < 16; i++) regs[i] = (mg_addr)uc->uc_mcontext.cpu.gpr[i];
    *flags = (u32)uc->uc_mcontext.cpu.spsr;
    if (*flags & 0x20u) regs[15] |= 1u;
#elif defined(__arm__)
    {
        const unsigned long *r = &uc->uc_mcontext.arm_r0;
        for (i = 0; i < 16; i++) regs[i] = (mg_addr)r[i];
        *flags = (u32)uc->uc_mcontext.arm_cpsr;
        if (*flags & 0x20u) regs[15] |= 1u;
    }
#elif defined(__aarch64__)
    for (i = 0; i < 31; i++) regs[i] = (mg_addr)uc->uc_mcontext.regs[i];
    regs[31] = (mg_addr)uc->uc_mcontext.sp;
    regs[32] = (mg_addr)uc->uc_mcontext.pc;
    *flags = (u32)uc->uc_mcontext.pstate;
#elif defined(__x86_64__)
    {
        static const int g[] = { REG_RAX, REG_RCX, REG_RDX, REG_RBX, REG_RSP, REG_RBP, REG_RSI, REG_RDI, REG_R8, REG_R9, REG_R10,
                                 REG_R11, REG_R12, REG_R13, REG_R14, REG_R15, REG_RIP };
        for (i = 0; i < 17; i++) regs[i] = (mg_addr)uc->uc_mcontext.gregs[g[i]];
        *flags = (u32)uc->uc_mcontext.gregs[REG_EFL];
    }
#elif defined(__i386__)
    {
        static const int g[] = { REG_EAX, REG_ECX, REG_EDX, REG_EBX, REG_ESP, REG_EBP, REG_ESI, REG_EDI, REG_EIP };
        for (i = 0; i < 9; i++) regs[i] = (mg_addr)uc->uc_mcontext.gregs[g[i]];
        *flags = (u32)uc->uc_mcontext.gregs[REG_EFL];
    }
#else
    (void)i;
    return false;
#endif
    return true;
}

/* (Into the context of the host's own signal, which its sigreturn takes back.) */
bool mg_thread_interrupted_set(const mg_addr *regs, u32 flags)
{
    ucontext_t *uc = (ucontext_t *)t_interrupted_ctx;
    int i;
    if (!uc) return false;
#if defined(__QNXNTO__) && defined(__arm__)
    for (i = 0; i < 16; i++) uc->uc_mcontext.cpu.gpr[i] = (u32)(i == 15 ? regs[i] & ~(mg_addr)1 : regs[i]);
    uc->uc_mcontext.cpu.spsr = flags;
#elif defined(__arm__)
    {
        unsigned long *r = &uc->uc_mcontext.arm_r0;
        for (i = 0; i < 16; i++) r[i] = (unsigned long)(i == 15 ? regs[i] & ~(mg_addr)1 : regs[i]);
        uc->uc_mcontext.arm_cpsr = flags;
    }
#elif defined(__aarch64__)
    for (i = 0; i < 31; i++) uc->uc_mcontext.regs[i] = regs[i];
    uc->uc_mcontext.sp = regs[31];
    uc->uc_mcontext.pc = regs[32];
    uc->uc_mcontext.pstate = flags;
#elif defined(__x86_64__)
    {
        static const int g[] = { REG_RAX, REG_RCX, REG_RDX, REG_RBX, REG_RSP, REG_RBP, REG_RSI, REG_RDI, REG_R8, REG_R9, REG_R10,
                                 REG_R11, REG_R12, REG_R13, REG_R14, REG_R15, REG_RIP };
        for (i = 0; i < 17; i++) uc->uc_mcontext.gregs[g[i]] = (greg_t)regs[i];
        uc->uc_mcontext.gregs[REG_EFL] = (greg_t)flags;
    }
#elif defined(__i386__)
    {
        static const int g[] = { REG_EAX, REG_ECX, REG_EDX, REG_EBX, REG_ESP, REG_EBP, REG_ESI, REG_EDI, REG_EIP };
        for (i = 0; i < 9; i++) uc->uc_mcontext.gregs[g[i]] = (greg_t)regs[i];
        uc->uc_mcontext.gregs[REG_EFL] = (greg_t)flags;
        uc->uc_mcontext.gregs[REG_UESP] = (greg_t)regs[4];
    }
#else
    (void)i;
    (void)regs;
    (void)flags;
    return false;
#endif
    return true;
}

/*
 * QNX keeps neither the VFP/NEON registers (d0-d31) nor FPSCR of a thread across a signal handler: what the handler's own code
 * leaves in them is what the interrupted code finds when it goes on (probe/neonprobe.c on the BlackBerry Leap: q0-q15 set to
 * zero in a handler were zero after it). A memcpy that had loaded a few q registers and faulted on the next load -- a page of
 * a library's text not filled yet (ld/mg_ld_text.c), filled by on_signal, whose code uses NEON (memset, memcpy, pread) --
 * stored garbage: Chromium's WebView read zeros in the text of its own SkSL modules, "Unable to load module sksl_shared", at
 * every page it drew, and Google's sign-in page ended Play Store. Every handler of the layer's on QNX keeps them, as Linux's
 * and Windows' kernels do (the collector's stop and the interruptions come at any instruction too).
 */
#if defined(__QNXNTO__) && defined(__arm__)
typedef struct vfp_regs {
    u64 d[32];
    u32 fpscr;
} vfp_regs;
#define VFP_KEEP(v)                                                                                       \
    do {                                                                                                  \
        u64 *p_ = (v)->d;                                                                                 \
        u32 f_;                                                                                           \
        __asm__ volatile(".fpu neon\n\tvstmia %0!, {d0-d15}\n\tvstmia %0!, {d16-d31}" : "+r"(p_) : : "memory");      \
        __asm__ volatile("vmrs %0, fpscr" : "=r"(f_));                                                    \
        (v)->fpscr = f_;                                                                                  \
    } while (0)
#define VFP_BACK(v)                                                                                       \
    do {                                                                                                  \
        const u64 *p_ = (v)->d;                                                                           \
        __asm__ volatile("vmsr fpscr, %0" : : "r"((v)->fpscr));                                           \
        __asm__ volatile(".fpu neon\n\tvldmia %0!, {d0-d15}\n\tvldmia %0!, {d16-d31}" : "+r"(p_) : : "memory");      \
    } while (0)
#define VFP_KEPT_HANDLER(name)                                                                            \
    static void name##_body(int sig, siginfo_t *si, void *ctx);                                          \
    static void name(int sig, siginfo_t *si, void *ctx)                                                   \
    {                                                                                                     \
        vfp_regs v_;                                                                                      \
        VFP_KEEP(&v_);                                                                                    \
        name##_body(sig, si, ctx);                                                                        \
        VFP_BACK(&v_);                                                                                    \
    }
#define VFP_BODY(name) name##_body
#else
#define VFP_KEPT_HANDLER(name)
#define VFP_BODY(name) name
#endif

VFP_KEPT_HANDLER(on_interrupt)
static void VFP_BODY(on_interrupt)(int sig, siginfo_t *si, void *ctx)
{
    int saved = errno;
    (void)sig; (void)si;
    /* (The next may come from here on: what it is sent for may be newer than the look this one takes.) */
    if (t_current) mg_atomic_xchg(&t_current->interrupt_sent, 0);
    /* (Where the thread was, in each processor's own context: the handler runs on its stack, below what it held.) */
#if defined(__QNXNTO__) && defined(__arm__)
    mg_addr pc = (mg_addr)(((ucontext_t *)ctx)->uc_mcontext.cpu.gpr[ARM_REG_PC] & ~1u);
#elif defined(__arm__)
    mg_addr pc = (mg_addr)(((ucontext_t *)ctx)->uc_mcontext.arm_pc & ~1u);
#elif defined(__x86_64__)
    mg_addr pc = (mg_addr)((ucontext_t *)ctx)->uc_mcontext.gregs[REG_RIP];
#elif defined(__i386__)
    mg_addr pc = (mg_addr)((ucontext_t *)ctx)->uc_mcontext.gregs[REG_EIP];
#elif defined(__aarch64__)
    mg_addr pc = (mg_addr)((ucontext_t *)ctx)->uc_mcontext.pc;
#else
    mg_addr pc = 0;
    (void)ctx;
#endif
    if (pc && g_interrupt_fn && g_interrupt_in_guest && g_interrupt_in_guest(pc)) {
        /* (The patcher's word for a register: the thread may have been in the middle of a piece of island that keeps one
           there, and what runs here may use the word too.) */
        mg_addr scratch = g_guest_scratch;
        void *was = t_interrupted_ctx;
        mg_atomic_add(&g_interrupts_done, 1);
        t_interrupted_ctx = ctx;
        g_interrupt_fn();
        t_interrupted_ctx = was;
        g_guest_scratch = scratch;
    }
    errno = saved;
}

void mg_thread_set_interrupt(void (*fn)(void), bool (*in_guest_code)(mg_addr pc))
{
    struct sigaction sa;
    g_interrupt_fn = fn;
    g_interrupt_in_guest = in_guest_code;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = on_interrupt;
    /* NODEFER: `fn` may wait (a handler that parks its thread), and another interruption has to get through meanwhile. */
    sa.sa_flags = SA_SIGINFO | SA_RESTART | SA_NODEFER;
    sigemptyset(&sa.sa_mask);
    sigaction(INTERRUPT_SIGNAL, &sa, NULL);
}

/*
 * Stopping a thread for the collector: a signal whose handler saves the registers the thread was stopped with, says so in
 * the thread's own flag, and waits for the other signal (sigsuspend, which a handler may call) until it is told to go on,
 * and clears the flag as it goes on: mg_thread_resume returns only once the handler has left its wait, so that the next
 * mg_thread_suspend cannot find it still there. A flag of each thread's (they were two semaphores for all) lets the
 * collector's helpers stop and resume several threads at once.
 */
#define SUSPEND_SIGNAL (SIGRTMIN + 7)
#define RESUME_SIGNAL (SIGRTMIN + 8)
static pthread_once_t g_suspend_once = PTHREAD_ONCE_INIT;

static void on_resume(int sig) { (void)sig; }

VFP_KEPT_HANDLER(on_suspend)
static void VFP_BODY(on_suspend)(int sig, siginfo_t *si, void *ctx)
{
    int saved = errno;
    mg_thread *t = t_current;
    sigset_t wait_for;
    (void)sig; (void)si;
    if (!t) {
        errno = saved;
        return;
    }
#if defined(__QNXNTO__) && defined(__arm__)
    {
        /* QNX ARM: r0..r15 in cpu.gpr[], the status word in cpu.spsr (arm/context.h). */
        const ARM_CPU_REGISTERS *g = &((ucontext_t *)ctx)->uc_mcontext.cpu;
        int i;
        t->regs.sp = g->gpr[ARM_REG_SP];
        t->regs.pc = g->gpr[ARM_REG_PC];
        t->regs.flags = (u32)g->spsr;
        for (i = 0; i < 14; i++) t->regs.r[i] = g->gpr[i]; /* r0..r12 and lr (r13 in r's order) */
        t->regs.r[13] = g->gpr[ARM_REG_LR];
        t->regs.n = 14;
    }
#elif defined(__arm__)
    {
        const mcontext_t *m = &((ucontext_t *)ctx)->uc_mcontext;
        t->regs.sp = m->arm_sp;
        t->regs.pc = m->arm_pc;
        t->regs.flags = (u32)m->arm_cpsr;
        t->regs.r[0] = m->arm_r0; t->regs.r[1] = m->arm_r1; t->regs.r[2] = m->arm_r2; t->regs.r[3] = m->arm_r3; t->regs.r[4] = m->arm_r4;
        t->regs.r[5] = m->arm_r5; t->regs.r[6] = m->arm_r6; t->regs.r[7] = m->arm_r7; t->regs.r[8] = m->arm_r8; t->regs.r[9] = m->arm_r9;
        t->regs.r[10] = m->arm_r10; t->regs.r[11] = m->arm_fp; t->regs.r[12] = m->arm_ip; t->regs.r[13] = m->arm_lr;
        t->regs.n = 14;
    }
#elif defined(__x86_64__)
    {
        const greg_t *g = ((ucontext_t *)ctx)->uc_mcontext.gregs;
        static const int which[] = { REG_RAX, REG_RCX, REG_RDX, REG_RBX, REG_RBP, REG_RSI, REG_RDI, REG_R8, REG_R9, REG_R10, REG_R11, REG_R12, REG_R13,
                                     REG_R14, REG_R15 };
        int i;
        t->regs.sp = (mg_addr)g[REG_RSP];
        t->regs.pc = (mg_addr)g[REG_RIP];
        t->regs.flags = (u32)g[REG_EFL];
        for (i = 0; i < (int)MG_COUNT(which); i++) t->regs.r[i] = (mg_addr)g[which[i]];
        t->regs.n = (int)MG_COUNT(which);
    }
#elif defined(__aarch64__)
    {
        /* (x0..x28, fp and lr: regs[] of the kernel's sigcontext, bionic's and glibc's alike.) */
        const mcontext_t *m = &((ucontext_t *)ctx)->uc_mcontext;
        int i;
        t->regs.sp = (mg_addr)m->sp;
        t->regs.pc = (mg_addr)m->pc;
        t->regs.flags = (u32)m->pstate;
        for (i = 0; i < 31; i++) t->regs.r[i] = (mg_addr)m->regs[i];
        t->regs.n = 31;
    }
#else
    (void)ctx;
    t->regs.n = 0;
    t->regs.sp = (mg_addr)&wait_for;
#endif
#if defined(__BIONIC__) && !defined(__LP64__)
    /*
     * 32-bit bionic (before API 28, which has sigset64_t): sigset_t is 32 bits, and these real-time signals are past it
     * (bionic's SIGRTMIN is 35). sigfillset in the handler's mask does not hold RESUME_SIGNAL back, which can then come
     * between the test of go_on and sigsuspend and be lost, the thread waiting for ever and its resumer with it (the
     * ARM-state suspension test hung so under qemu-arm, MG_HOST_ANDROID). The wait is the flag's own instead: a futex on
     * go_on, a millisecond at a time, which a resume's signal also ends (EINTR). (bionic's 32-bit timespec is the kernel's.)
     */
    (void)wait_for;
    mg_atomic_xchg(&t->stopped, 1);
    while (!t->go_on) {
        struct timespec ts = { 0, 1000000 };
        syscall(SYS_futex, &t->go_on, 0 /* FUTEX_WAIT */, 0, &ts, NULL, 0);
    }
    mg_atomic_xchg(&t->stopped, 0);
#else
    sigfillset(&wait_for);
    sigdelset(&wait_for, RESUME_SIGNAL);
    mg_atomic_xchg(&t->stopped, 1);
    while (!t->go_on) sigsuspend(&wait_for);
    mg_atomic_xchg(&t->stopped, 0);
#endif
    errno = saved;
}

static void suspend_setup(void)
{
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = on_suspend;
    sa.sa_flags = SA_SIGINFO | SA_RESTART;
    sigfillset(&sa.sa_mask);
    sigaction(SUSPEND_SIGNAL, &sa, NULL);
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_resume;
    sa.sa_flags = SA_RESTART;
    sigemptyset(&sa.sa_mask);
    sigaction(RESUME_SIGNAL, &sa, NULL);
}

/*
 * Until thread t's flag `stopped` is `want`: it has to run for that, its signal's handler. On QNX the scheduler goes by
 * priority alone, and sched_yield lets only a thread of this one's priority or higher run: a thread of a lower one, the
 * collector and its helper spinning on both of the Leap's processors, waited -- a stop of Play Store's 445 and 662 ms. So,
 * after a few turns, t is given this thread's priority while it is waited for, and this one sleeps a little between looks.
 *
 * It is given back what it had only if it still has what it was given: let go, it runs on above this thread, and may have been put elsewhere by then, by itself or
 * by another -- which would be undone for good, for a thread that asks for the level it has already is not given it again (prio_set).
 */
static void flag_wait(mg_thread *t, int want)
{
    int spins = 0;
#if defined(__QNXNTO__)
    struct sched_param was, mine, up;
    int policy = 0, mine_policy;
    bool boosted = false;
#endif
    while (mg_atomic_cas(&t->stopped, want, want) != want) {
        if (++spins < 64) {
            sched_yield();
            continue;
        }
#if defined(__QNXNTO__)
        if (spins == 64 && pthread_getschedparam(t->t, &policy, &was) == 0 && pthread_getschedparam(pthread_self(), &mine_policy, &mine) == 0 &&
            was.sched_curpriority <= mine.sched_curpriority) {
            /* (By what each stands at now, a thread out of its budget at the lower of its two; and above this one, not in its line.) */
            memset(&up, 0, sizeof(up));
            up.sched_priority = mine.sched_curpriority + 1;
            boosted = pthread_setschedparam(t->t, SCHED_RR, &up) == 0;
        }
        {
            struct timespec ts = { 0, 50000 };
            nanosleep(&ts, NULL);
        }
#else
        sched_yield();
#endif
    }
#if defined(__QNXNTO__)
    if (boosted) {
        struct sched_param is;
        int its;
        if (pthread_getschedparam(t->t, &its, &is) == 0 && its == SCHED_RR && is.sched_priority == up.sched_priority) pthread_setschedparam(t->t, policy, &was);
    }
#endif
}

/*
 * Several may stop one thread at once: the collector, the main thread's sampler, a stop for a tracer that reads its registers.
 * The first stops it and the last lets it go on, as Windows counts its stops (SuspendThread). They shared the two flags
 * without a word to each other: the go-on of one's was taken for the other's, and the thread ran on under the second's hands,
 * or had left its handler again before the second looked, which then waited for a thread that was not to come -- the
 * collector until its watch gave the stop up after five seconds, the agent of a traced process for ever (the test app forks,
 * under qemu-arm: a copy that attached to its parent was never told of the parent's stop).
 */
static void stops_lock(mg_thread *t)
{
    while (mg_atomic_cas(&t->stops_locked, 0, 1) != 0) mg_thread_yield();
}
static void stops_unlock(mg_thread *t) { mg_atomic_xchg(&t->stops_locked, 0); }

bool mg_thread_suspend(mg_thread *t, mg_thread_regs *out)
{
    memset(out, 0, sizeof(*out));
    if (!t || t->gone || pthread_equal(t->t, pthread_self())) return false;
    u64 from;
    pthread_once(&g_suspend_once, suspend_setup);
    from = mg_time_monotonic_ns();
    stops_lock(t);
    if (!t->holders) {
        t->go_on = 0;
        if (thread_signal(t, SUSPEND_SIGNAL) != 0) {
            stops_unlock(t);
            return false;
        }
        /* (An interlocked read: the registers were saved before the flag was set.) */
        flag_wait(t, 1);
        t->stop_from = from;
        mg_atomic_add(&t->stops, 1);
    }
    t->holders++;
    *out = t->regs;
    stops_unlock(t);
    out->kernel = -1;
    return true;
}

void mg_thread_resume(mg_thread *t)
{
    if (!t || t->gone) return;
    stops_lock(t);
    if (t->holders > 0 && --t->holders == 0) {
        if (t->stop_from) t->stopped_ns += mg_time_monotonic_ns() - t->stop_from;
        mg_atomic_xchg(&t->go_on, 1);
        if (thread_signal(t, RESUME_SIGNAL) == 0) flag_wait(t, 0);
    }
    stops_unlock(t);
}

#if defined(__QNXNTO__)
static u32 g_copies;                       /* how often this process, or one it was copied from, was copied (fork_host) */

#define WHERE_SIGNAL (SIGRTMIN + 10)
VFP_KEPT_HANDLER(on_where)
static void VFP_BODY(on_where)(int sig, siginfo_t *si, void *ctx)
{
    mg_thread *t = t_current;
    const ARM_CPU_REGISTERS *g = &((ucontext_t *)ctx)->uc_mcontext.cpu;
    (void)sig; (void)si;
    if (!t) return;
    t->where_pc = g->gpr[ARM_REG_PC];
    t->where_sp = g->gpr[ARM_REG_SP];
    __sync_synchronize();
    t->where = 2;
}

static int g_own_as = -1;              /* /proc/self/as; a copy of the process opens its own */
/* The program's own code: [g_code_lo, g_code_hi). */
static mg_addr g_code_lo, g_code_hi;
/*
 * Not by pthread_once: QNX's holds one lock of the C library's for every once of the process while the function runs, and dladdr waits for the loader's. A library's
 * constructors run under that one, in dlopen, and libcpp's ask pthread_once: an app's start stood still for good where the graphics' libraries were being loaded as the first
 * sample was taken (the BlackBerry Leap, one start of the Play Store in some dozens).
 */
static void where_setup(void)
{
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    static volatile i32 done;
    struct sigaction sa;
    Dl_info info;
    if (done) return;
    pthread_mutex_lock(&lock);
    if (done) {
        pthread_mutex_unlock(&lock);
        return;
    }
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = on_where;
    sa.sa_flags = SA_SIGINFO | SA_RESTART;
    sigemptyset(&sa.sa_mask);
    sigaction(WHERE_SIGNAL, &sa, NULL);
    if (dladdr((void *)where_setup, &info) && info.dli_fbase) {
        const u8 *base = (const u8 *)info.dli_fbase;
        u32 phoff;
        u16 n, size, i;
        memcpy(&phoff, base + 28, 4);
        memcpy(&size, base + 42, 2);
        memcpy(&n, base + 44, 2);
        for (i = 0; i < n; i++) {
            u32 ph[8];
            memcpy(ph, base + phoff + i * size, sizeof(ph));
            if (ph[0] == 1 && (ph[6] & 1)) {
                g_code_lo = (mg_addr)base + ph[2];
                g_code_hi = g_code_lo + ph[5];
            }
        }
    }
    __sync_synchronize();
    done = 1;
    pthread_mutex_unlock(&lock);
}

static int thread_status(pthread_t tid, procfs_status *st);

void mg_host_called_from(mg_addr sp, mg_addr *out, int max)
{
    /* (By way of the system, which says no where the stack ends.) */
    u32 at[400];
    ssize_t got;
    int i, n = 0;
    procfs_status st;
    where_setup();
    if (g_own_as < 0) thread_status(pthread_self(), &st);      /* (what opens it) */
    memset(out, 0, sizeof(*out) * (size_t)max);
    if (!g_code_hi || !sp || g_own_as < 0 || lseek64(g_own_as, (off64_t)(sp & ~(mg_addr)3), SEEK_SET) == -1) return;
    got = read(g_own_as, at, sizeof(at));
    for (i = 0; i < (int)(got / 4) && n < max; i++) {
        const u32 w = at[i];
        u16 h[2];
        if (w < g_code_lo + 4 || w >= g_code_hi) continue;
        if (w & 1) {
            memcpy(h, (const void *)(mg_addr)((w & ~1u) - 4), 4);
            if (((h[0] & 0xF800) == 0xF000 && (h[1] & 0xC000) == 0xC000) || (h[1] & 0xFF87) == 0x4780) out[n++] = w & ~1u;
        } else if (!(w & 3)) {
            u32 a;
            memcpy(&a, (const void *)(mg_addr)(w - 4), 4);
            if ((a & 0x0F000000) == 0x0B000000 || (a & 0x0FFFFFF0) == 0x012FFF30 || (a & 0xFE000000) == 0xFA000000) out[n++] = w;
        }
    }
}

/* A thread's state as the kernel has it: 0 none of that number, -1 it cannot be asked. */
static int thread_status(pthread_t tid, procfs_status *st)
{
    static u32 of_copy;
    if (g_own_as < 0 || of_copy != g_copies) {
        if (g_own_as >= 0) close(g_own_as);
        g_own_as = open("/proc/self/as", O_RDONLY | O_CLOEXEC);
        of_copy = g_copies;
        if (g_own_as < 0) return -1;
    }
    memset(st, 0, sizeof(*st));
    st->tid = tid;
    return devctl(g_own_as, DCMD_PROC_TIDSTATUS, st, sizeof(*st), 0) == EOK && st->tid == tid;
}

u32 mg_thread_number(const mg_thread *t) { return (u32)t->t; }

/* Where in the program a thread in a message to the process manager was called from, the innermost first (its file's symbols say what it asked for): " from 0x... 0x..." */
static void asked_from(const procfs_status *st, char *out, size_t size)
{
    mg_addr from[4];
    int i;
    size_t at = 0;
    out[0] = 0;
    if (st->state != STATE_REPLY || st->blocked.connect.pid != 1) return;
    mg_host_called_from((mg_addr)st->sp, from, (int)MG_COUNT(from));
    for (i = 0; i < (int)MG_COUNT(from) && from[i] && at + 16 < size; i++) at += mg_put(out + at, size - at, "%s%#x", i ? " " : " from ", (unsigned)from[i]);
}

bool mg_thread_doing(u32 id, char *out, size_t size)
{
    static const char *const kinds[] = { "", "a lock", "a condition", "a futex", "a sleep", "a thread's end" };
    procfs_status st;
    const mg_thread *t;
    size_t at;
    char from[80];
    out[0] = 0;
    if (thread_status((pthread_t)id, &st) != 1) return false;
    asked_from(&st, from, sizeof(from));
    switch (st.state) {
    case STATE_RUNNING: snprintf(out, size, "running"); break;
    case STATE_READY: snprintf(out, size, "ready, no processor for it"); break;
    case STATE_SEND: case STATE_REPLY: snprintf(out, size, "in a message to process %d%s", (int)st.blocked.connect.pid, from); break;
    case STATE_WAITPAGE: snprintf(out, size, "waiting for a page"); break;
    case STATE_MUTEX: {
        /* (Whose it is stands in the mutex, the thread's number in the low half; and what that thread does is the reason, if this one waits long.) */
        const sync_t *const m = (const sync_t *)(mg_addr)st.blocked.sync.sync;
        const u32 owner = m ? (u32)m->__owner & 0xffffu : 0;
        char name[32] = "";
        procfs_status of;
        snprintf(out, size, "at the mutex %p", (const void *)m);
        at = strlen(out);
        if (owner && at < size && thread_status((pthread_t)owner, &of) == 1) {
            pthread_getname_np((pthread_t)owner, name, sizeof(name));
            asked_from(&of, from, sizeof(from));
            snprintf(out + at, size - at, " thread %u has (%s, in state %d%s%d%s, priority %d, at %#x)", (unsigned)owner, name, (int)of.state, of.state == STATE_REPLY ? " of a message to " : ", ",
                     of.state == STATE_REPLY ? (int)of.blocked.connect.pid : 0, from, (int)of.priority, (unsigned)of.ip);
        }
        break;
    }
    case STATE_CONDVAR: snprintf(out, size, "at a condition"); break;
    case STATE_NANOSLEEP: snprintf(out, size, "asleep"); break;
    case STATE_STOPPED: snprintf(out, size, "stopped"); break;
    default: snprintf(out, size, "in state %d", (int)st.state);
    }
    at = strlen(out);
    pthread_rwlock_rdlock(&g_list_lock);
    for (t = g_list; t && t->t != (pthread_t)id; t = t->list_next) {}
    if (t && t->waits > 0 && at < size) {
        const int kind = (int)t->wait_kind;
        const char *what = t->wait_what;
        const mg_thread *h = t->wait_holder, *x;
        snprintf(out + at, size - at, " (%s%s%s", kind > 0 && kind < (int)MG_COUNT(kinds) ? kinds[kind] : "a wait", what ? ": " : "", what ? what : "");
        at = strlen(out);
        for (x = h ? g_list : NULL; x && x != h; x = x->list_next) {}
        if (at < size) snprintf(out + at, size - at, x ? ", %s has it)" : ")", x ? x->name : "");
        at = strlen(out);
    }
    pthread_rwlock_unlock(&g_list_lock);
    if (at < size) snprintf(out + at, size - at, ", priority %d", (int)st.priority);
    return true;
}

void mg_threads_doing_beside(u32 id)
{
    char name[32] = "", doing[340];
    const char *end;
    int i;
    if (pthread_getname_np((pthread_t)id, name, sizeof(name)) != EOK || !(end = strrchr(name, '-')) || !end[1]) return;
    for (i = 1; i < 1024; i++) {
        char other[32] = "";
        const char *at;
        if (pthread_getname_np((pthread_t)i, other, sizeof(other)) != EOK || !(at = strrchr(other, '-')) || strcmp(at, end)) continue;
        if (mg_thread_doing((u32)i, doing, sizeof(doing))) mg_info("  %s: %s", other, doing);
    }
}

int mg_thread_where(mg_thread *t, mg_thread_regs *regs)
{
    procfs_status st;
    int there;
    memset(regs, 0, sizeof(*regs));
    regs->kernel = -1;
    if (!t || t->gone) return 0;
    there = thread_status((pthread_t)t->t, &st);
    if (there != 1) return there;
    if (st.state == STATE_RUNNING) {
        const u64 until = mg_time_monotonic_ns() + 500000ull;
        where_setup();
        t->where = 1;
        if (thread_signal(t, WHERE_SIGNAL) != 0) return 0;
        while (t->where != 2) if (mg_time_monotonic_ns() > until) return 0;
        __sync_synchronize();
        regs->pc = t->where_pc;
        regs->sp = t->where_sp;
        return 2;
    }
    if (st.state != STATE_READY) return 0;
    where_setup();
    regs->pc = (mg_addr)st.ip;
    regs->sp = (mg_addr)st.sp;
    return 1;
}
#else
int mg_thread_where(mg_thread *t, mg_thread_regs *regs)
{
    (void)t;
    memset(regs, 0, sizeof(*regs));
    return -1;
}
void mg_host_called_from(mg_addr sp, mg_addr *out, int max)
{
    (void)sp;
    memset(out, 0, sizeof(*out) * (size_t)max);
}
#endif

void mg_thread_suspend_report(char *out, size_t size) { snprintf(out, size, "registers as the signal's handler found them"); }

/* (x18 is nobody's here: mg_host.h.) */
void mg_thread_set_x18_report(void (*fn)(mg_addr pc, mg_addr x18, mg_addr teb, u32 thread, u32 stops)) { (void)fn; }

/* No hardware breakpoints here (ptrace's, another process's, are no use from inside): see mg_host.h. */
bool mg_breakpoints_available(void) { return false; }
bool mg_breakpoints_stop(void) { return false; }
bool mg_breakpoint_add(mg_addr at)
{
    (void)at;
    return false;
}
int mg_breakpoint_count(void) { return 0; }
bool mg_breakpoints_arm(mg_thread *t)
{
    (void)t;
    return true;
}
const char *mg_breakpoints_why(void) { return ""; }

/*
 * (Whether it found the thread in guest code is not known here: true means only that it was asked.)
 *
 * One at a time on its way. A real-time signal queues, and its handler holds back no other (SA_NODEFER): what four threads
 * sent to one that had not run yet, some hundreds, all came as it ran, each a frame of the kernel's below the one before, on
 * the stack the thread was on -- a goroutine's of 2 KB in the tests' t_small_stack: 480 of them, 420 KB down into the
 * library's table of calls. The first of them does all there is to do.
 */
bool mg_thread_interrupt(mg_thread *t)
{
    if (!t || t->gone || !g_interrupt_fn) return false;
    mg_atomic_add(&g_interrupts_asked, 1);
    if (mg_atomic_xchg(&t->interrupt_sent, 1)) return true;
    if (thread_signal(t, INTERRUPT_SIGNAL) == 0) return true;
    mg_atomic_xchg(&t->interrupt_sent, 0);
    return false;
}

/* (The stack is not looked at here: mg_host.h. The core moves the guest's handler itself.) */
bool mg_thread_interrupt_on(mg_thread *t, mg_addr stack_lo, mg_addr stack_hi)
{
    (void)stack_lo;
    (void)stack_hi;
    return mg_thread_interrupt(t);
}

mg_thread *mg_thread_start(mg_thread_fn fn, void *arg, size_t stack_size, const char *name)
{
    mg_thread *t = (mg_thread *)mg_alloc(sizeof(*t));
    pthread_attr_t a;
    if (name) snprintf(t->name, sizeof(t->name), "%s", name);
    t->fn = fn;
    t->arg = arg;
    pthread_attr_init(&a);
    if (stack_size) pthread_attr_setstacksize(&a, stack_size < 65536 ? 65536 : stack_size);
#if defined(__QNXNTO__)
    {
        /* (As one at normal, whatever its creator is now: mg_thread_set_priority.) */
        struct sched_param sp;
        const int policy = prio_of_level(0, false, &sp);
        pthread_attr_setinheritsched(&a, PTHREAD_EXPLICIT_SCHED);
        pthread_attr_setschedpolicy(&a, policy);
        pthread_attr_setschedparam(&a, &sp);
        t->placed = true;
    }
#endif
    if (pthread_create(&t->t, &a, thread_main, t) != 0) {
        pthread_attr_destroy(&a);
        free(t);
        return NULL;
    }
    pthread_attr_destroy(&a);
    return t;
}

void mg_thread_join(mg_thread *t)
{
    WAIT_BEGIN_ON(MG_WAIT_JOIN, NULL, t, t);
    pthread_join(t->t, NULL);
    WAIT_END();
    free(t);
}

void mg_thread_detach(mg_thread *t)
{
    /* The thread's main still reads t; it is small and lives as long as the process. */
    pthread_detach(t->t);
}

void mg_thread_exit(void)
{
    if (g_end_hook) g_end_hook();
    list_leave(t_current);
    pthread_exit(NULL);
}
#if defined(__QNXNTO__)
u32 mg_thread_self_id(void) { return (u32)gettid(); }
#else
u32 mg_thread_self_id(void) { return (u32)syscall(SYS_gettid); }
#endif
u32 mg_thread_id(const mg_thread *t) { (void)t; return 0; }

int mg_thread_snapshot_id(u32 id, mg_thread_regs *regs, mg_addr *words, int max_words)
{
    (void)id;
    (void)words;
    (void)max_words;
    memset(regs, 0, sizeof(*regs));
    return -1;
}
/*
 * QNX runs the highest of the ready threads and no other, and sched_yield lets those of this one's priority run alone: a loop
 * that yields until a thread of a lower one has done its part (a FILE's lock, a guest's spin lock, a stop) keeps a core from it
 * for good, and two such loops both of a phone's -- a tool of this repository's that waited so left a BlackBerry Leap with no
 * processor for anything below it. So one that yields again and again sleeps a moment after some turns.
 */
void mg_thread_yield(void)
{
#if defined(__QNXNTO__)
    static __thread u32 turns;
    static __thread u64 last;
    const u64 now = mg_time_monotonic_ns();
    turns = now - last > 1000000ull ? 1 : turns + 1;
    last = now;
    if (turns > 64) {
        struct timespec ts = { 0, 100000 };
        nanosleep(&ts, NULL);
        return;
    }
#endif
    sched_yield();
}

void mg_host_timer_fine(bool want) { (void)want; }

void mg_sleep_ns(u64 ns)
{
    struct timespec ts;
    WAIT_BEGIN_ON(MG_WAIT_SLEEP, NULL, NULL, NULL);
    ts.tv_sec = (time_t)(ns / 1000000000ull);
    ts.tv_nsec = (long)(ns % 1000000000ull);
    while (nanosleep(&ts, &ts) != 0 && errno == EINTR) { }
    WAIT_END();
}

int mg_cpu_current(void)
{
#if defined(__QNXNTO__)
    /* (No sched_getcpu on QNX: the CPU page of the processor the thread runs on says which it is.) */
    const int cpu = (int)_cpupage_ptr->cpu;
#else
    const int cpu = sched_getcpu();
#endif
    return cpu > 0 ? cpu : 0;
}

int mg_cpu_count(void)
{
    long n = sysconf(_SC_NPROCESSORS_ONLN);
    return n > 0 ? (int)n : 1;
}

#if defined(__QNXNTO__) && defined(__arm__)
/*
 * QNX has no getauxval; its system page says what the processors are. BlackBerry 10's phones have Kraits, which divide, but for one: the first Z10 (STL100-1), whose
 * OMAP 4470 is two Cortex-A9. (By the part's number too, should the kernel not say it of one that does.)
 */
bool mg_cpu_arm_divide(void)
{
    const struct cpuinfo_entry *const c = SYSPAGE_ENTRY(cpuinfo);
    const u32 part = (u32)c->cpu >> 4 & 0xFFFu;
    return (c->flags & ARM_CPU_FLAG_IDIV) || (u32)c->cpu >> 24 != 0x41 || !(part == 0xC05 || part == 0xC08 || part == 0xC09);
}
u32 mg_cpu_arm_id(void) { return (u32)SYSPAGE_ENTRY(cpuinfo)->cpu; }
#elif defined(__arm__)
#include <sys/auxv.h>
/* HWCAP_IDIVT, which qemu-arm sets as the processor it plays has it: not for -cpu cortex-a9, a Surface RT's. */
bool mg_cpu_arm_divide(void) { return (getauxval(AT_HWCAP) & (1ul << 18)) != 0; }
u32 mg_cpu_arm_id(void) { return 0; }
#endif

void mg_lock_init(mg_lock *l) { pthread_mutex_init(&l->m, NULL); }

/* (A lock another thread holds is a wait, mg_thread_waiting; who takes it is written down, `owner`, the holder a wait names.) */
void mg_lock_acquire(mg_lock *l)
{
    if (pthread_mutex_trylock(&l->m) != 0) {
        WAIT_BEGIN_ON(MG_WAIT_LOCK, l->name, l, l->owner);
        pthread_mutex_lock(&l->m);
        WAIT_END();
    }
    l->owner = t_current;
}
bool mg_lock_try(mg_lock *l)
{
    if (pthread_mutex_trylock(&l->m) != 0) return false;
    l->owner = t_current;
    return true;
}
bool mg_lock_acquire_by(mg_lock *l, u64 deadline)
{
#if defined(__QNXNTO__)
    struct timespec ts;
    int r;
    if (mg_lock_try(l)) return true;
    ts.tv_sec = (time_t)(deadline / 1000000000ull);
    ts.tv_nsec = (long)(deadline % 1000000000ull);
    {
        WAIT_BEGIN_ON(MG_WAIT_LOCK, l->name, l, l->owner);
        r = pthread_mutex_timedlock_monotonic(&l->m, &ts);
        WAIT_END();
    }
    if (r != 0) return false;
    l->owner = t_current;
#else
    while (!mg_lock_try(l)) {
        if (mg_time_monotonic_ns() >= deadline) return false;
        mg_sleep_ns(50000ull);
    }
#endif
    return true;
}
#if defined(__QNXNTO__)
/*
 * In a copy of the process (mg_host_fork) the one thread there is has another number than in its parent, and QNX opens a mutex
 * for its owner alone: one this thread held across the copy is made anew, as QNX's own fork makes the lock of its list of
 * handlers anew in the child (libc.so.3, _fork).
 */
static bool g_is_copy;
void mg_lock_release(mg_lock *l)
{
    if (pthread_mutex_unlock(&l->m) != 0 && g_is_copy && l->owner == t_current) pthread_mutex_init(&l->m, NULL);
}
#else
void mg_lock_release(mg_lock *l) { pthread_mutex_unlock(&l->m); }
#endif

void mg_cond_init(mg_cond *c)
{
    pthread_condattr_t a;
    pthread_condattr_init(&a);
#if defined(MG_HOST_ANDROID)
    c->monotonic = mg_android_condattr_monotonic(&a);
#else
    pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
    c->monotonic = true;
#endif
    pthread_cond_init(&c->c, &a);
    pthread_condattr_destroy(&a);
}

void mg_cond_wait(mg_cond *c, mg_lock *l)
{
    WAIT_BEGIN_ON(MG_WAIT_COND, l->name, c, NULL);
    pthread_cond_wait(&c->c, &l->m);
    WAIT_END();
    l->owner = t_current;
}

bool mg_cond_wait_ns(mg_cond *c, mg_lock *l, u64 ns)
{
    /* A statically initialised condition waits on the realtime clock; one made by mg_cond_init on the monotonic one. */
    struct timespec ts;
    int r;
    WAIT_BEGIN_ON(MG_WAIT_COND, l->name, c, NULL);
    clock_gettime(c->monotonic ? CLOCK_MONOTONIC : CLOCK_REALTIME, &ts);
    ts.tv_sec += (time_t)(ns / 1000000000ull);
    ts.tv_nsec += (long)(ns % 1000000000ull);
    if (ts.tv_nsec >= 1000000000l) { ts.tv_nsec -= 1000000000l; ts.tv_sec++; }
#if defined(MG_HOST_ANDROID)
    r = mg_android_cond_timedwait(&c->c, &l->m, &ts, c->monotonic);
#else
    r = pthread_cond_timedwait(&c->c, &l->m, &ts);
#endif
    WAIT_END();
    l->owner = t_current;
    return r == 0;
}

void mg_cond_signal(mg_cond *c) { pthread_cond_signal(&c->c); }
void mg_cond_broadcast(mg_cond *c) { pthread_cond_broadcast(&c->c); }

i32 mg_atomic_cas(volatile i32 *p, i32 expect, i32 value) { return __sync_val_compare_and_swap(p, expect, value); }
i32 mg_atomic_add(volatile i32 *p, i32 delta) { return __sync_add_and_fetch(p, delta); }
i32 mg_atomic_xchg(volatile i32 *p, i32 value) { return __atomic_exchange_n(p, value, __ATOMIC_SEQ_CST); }
void *mg_atomic_cas_ptr(void *volatile *p, void *expect, void *value) { return __sync_val_compare_and_swap(p, expect, value); }
i64 mg_atomic_cas64(volatile i64 *p, i64 expect, i64 value) { return __sync_val_compare_and_swap(p, expect, value); }

/*
 * SYS_futex takes the kernel's timespec of two longs (on 32-bit ARM its old one, seconds in 32 bits), not the C library's
 * struct timespec: where that has 64-bit seconds on 32-bit ARM (_TIME_BITS=64, which Ubuntu's armhf compiler defines by
 * default), the kernel read the low half of the seconds as the seconds and the high half as the nanoseconds, and every
 * wait shorter than a second ended at once. The seconds are kept to 31 bits.
 */
#if defined(__QNXNTO__)
/*
 * QNX has no futex: this stands in. A word's address is hashed to one of 256 lines of sleepers. Who waits looks at the word
 * under the line's mutex, stands at its end and sleeps on a condition of its own; who wakes takes the first that sleeps on
 * that word, or all of them, out of the line, lets go of the mutex and signals theirs. A wake wakes whom it is for and nobody
 * else; where nobody sleeps in the line it is a look at its count.
 *
 * It was 64 buckets of a mutex and a condition each, which every wake broadcast. The guest's mutexes, conditions, semaphores and
 * loops all stand on this, so each signal of an app's woke every thread asleep in the bucket, some of the hundred and more an
 * app has in its pools, each to take the bucket's mutex, look at its own word and sleep again. On the BlackBerry Leap two
 * threads that wake each other in turn did it 1,700 to 3,500 times a second beside 150 that sleep, and do 40,000 to 50,000
 * (probe/futexbench.c, 2026-12-26; a semaphore for each instead of the condition: 16,000).
 *
 * A sleeper's memory is a thread's while it lives, then another's, and is never given back: a signal comes after the line's
 * mutex is let go of, and may find that its thread has gone on, or has ended -- a wake for no reason, after which it looks at
 * `woken` and sleeps again.
 */
#define FUTEX_LINES 256
typedef struct sleeper {
    struct sleeper *next, *prev;       /* in its line; `next` among the free ones */
    volatile i32 *on;
    bool woken;                        /* under the line's mutex */
    pthread_cond_t c;
} sleeper;
static struct {
    pthread_mutex_t m;
    sleeper *first, *last;
    volatile i32 n;                    /* who stands in it or is about to */
} g_futex[FUTEX_LINES];
static pthread_once_t g_futex_once = PTHREAD_ONCE_INIT;
static pthread_key_t g_sleeper_key;
static pthread_mutex_t g_sleepers_lock = PTHREAD_MUTEX_INITIALIZER;
static sleeper *g_sleepers_free;
static MG_THREAD_LOCAL sleeper *t_sleeper;

/* As its thread ends (one that waits again after that, in a later destructor, takes another). */
static void sleeper_give(void *w)
{
    t_sleeper = NULL;
    pthread_mutex_lock(&g_sleepers_lock);
    ((sleeper *)w)->next = g_sleepers_free;
    g_sleepers_free = (sleeper *)w;
    pthread_mutex_unlock(&g_sleepers_lock);
}

static void futex_setup(void)
{
    static bool keyed;
    int i;
    for (i = 0; i < FUTEX_LINES; i++) {
        pthread_mutex_init(&g_futex[i].m, NULL);
        g_futex[i].first = g_futex[i].last = NULL;
        g_futex[i].n = 0;
    }
    if (!keyed) keyed = pthread_key_create(&g_sleeper_key, sleeper_give) == 0;
}

static sleeper *sleeper_mine(void)
{
    sleeper *w = t_sleeper;
    if (w) return w;
    pthread_mutex_lock(&g_sleepers_lock);
    if ((w = g_sleepers_free) != NULL) g_sleepers_free = w->next;
    pthread_mutex_unlock(&g_sleepers_lock);
    if (!w) {
        pthread_condattr_t a;
        w = (sleeper *)calloc(1, sizeof(*w));
        if (!w) return NULL;
        pthread_condattr_init(&a);
        pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
        pthread_cond_init(&w->c, &a);
        pthread_condattr_destroy(&a);
    }
    pthread_setspecific(g_sleeper_key, w);
    return t_sleeper = w;
}

static unsigned futex_line(volatile i32 *addr) { return ((u32)((uintptr_t)addr >> 2) * 2654435761u) >> 24; }

/* Out of its line, under the line's mutex. */
static void sleeper_leave(unsigned b, sleeper *w)
{
    if (w->prev) w->prev->next = w->next;
    else g_futex[b].first = w->next;
    if (w->next) w->next->prev = w->prev;
    else g_futex[b].last = w->prev;
    __atomic_sub_fetch(&g_futex[b].n, 1, __ATOMIC_SEQ_CST);
}

bool mg_futex_wait(volatile i32 *addr, i32 expect, u64 timeout_ns)
{
    const bool forever = timeout_ns == 0 || timeout_ns == (u64)-1;
    struct timespec until;
    bool timed_out = false;
    unsigned b;
    sleeper *w;
    /* Contract (mg_host.h): false only when the timeout ran out; true on a word that is another, on a wake, or for no reason. */
    if (*addr != expect) return true;
    pthread_once(&g_futex_once, futex_setup);
    w = sleeper_mine();
    if (!w) {
        sched_yield();
        return true;
    }
    if (!forever) {
        clock_gettime(CLOCK_MONOTONIC, &until);
        until.tv_sec += (time_t)(timeout_ns / 1000000000ull);
        until.tv_nsec += (long)(timeout_ns % 1000000000ull);
        if (until.tv_nsec >= 1000000000l) { until.tv_nsec -= 1000000000l; until.tv_sec++; }
    }
    b = futex_line(addr);
    /* (Counted before the word is looked at: who wakes changes the word and then looks at the count.) */
    __atomic_add_fetch(&g_futex[b].n, 1, __ATOMIC_SEQ_CST);
    pthread_mutex_lock(&g_futex[b].m);
    if (*addr != expect) {
        __atomic_sub_fetch(&g_futex[b].n, 1, __ATOMIC_SEQ_CST);
    } else {
        w->on = addr;
        w->woken = false;
        w->next = NULL;
        w->prev = g_futex[b].last;
        if (w->prev) w->prev->next = w;
        else g_futex[b].first = w;
        g_futex[b].last = w;
        {
            WAIT_BEGIN_ON(MG_WAIT_FUTEX, NULL, (const void *)addr, NULL);
            while (!w->woken && !timed_out) {
                if (forever) pthread_cond_wait(&w->c, &g_futex[b].m);
                else timed_out = pthread_cond_timedwait(&w->c, &g_futex[b].m, &until) == ETIMEDOUT && !w->woken;
            }
            WAIT_END();
        }
        if (timed_out) sleeper_leave(b, w);
    }
    pthread_mutex_unlock(&g_futex[b].m);
    return !timed_out;
}

void mg_futex_wake(volatile i32 *addr, bool all)
{
    sleeper *w, *next, *some[32];
    int n = 0;
    unsigned b;
    pthread_once(&g_futex_once, futex_setup);
    b = futex_line(addr);
    __atomic_thread_fence(__ATOMIC_SEQ_CST);
    if (!g_futex[b].n) return;
    pthread_mutex_lock(&g_futex[b].m);
    for (w = g_futex[b].first; w; w = next) {
        next = w->next;
        if (w->on != addr) continue;
        sleeper_leave(b, w);
        w->woken = true;
        if (n < (int)MG_COUNT(some)) some[n++] = w;
        else pthread_cond_signal(&w->c);
        if (!all) break;
    }
    pthread_mutex_unlock(&g_futex[b].m);
    while (n > 0) pthread_cond_signal(&some[--n]->c);
}
#else
bool mg_futex_wait(volatile i32 *addr, i32 expect, u64 timeout_ns)
{
    struct { long tv_sec, tv_nsec; } ts;
    u64 sec = timeout_ns / 1000000000ull;
    long r;
    int err;
    WAIT_BEGIN_ON(MG_WAIT_FUTEX, NULL, (const void *)addr, NULL);
    ts.tv_sec = (long)(sec > 0x7FFFFFFFull ? 0x7FFFFFFFull : sec);
    ts.tv_nsec = (long)(timeout_ns % 1000000000ull);
    r = syscall(SYS_futex, addr, 0 /* FUTEX_WAIT */, expect, timeout_ns ? &ts : NULL, NULL, 0);
    err = errno;
    WAIT_END();
    return !(r < 0 && err == ETIMEDOUT);
}

void mg_futex_wake(volatile i32 *addr, bool all)
{
    syscall(SYS_futex, addr, 1 /* FUTEX_WAKE */, all ? 0x7FFFFFFF : 1, NULL, NULL, 0);
}
#endif

/*
 * A stack for the thread's faults, of their own (sigaltstack), which the fault handler is taken on (SA_ONSTACK,
 * mg_fault_set_handler). On the thread's own stack the kernel lays the handler's frame below the stack pointer: a fault
 * at the first touch of a page of that stack which is not there -- a goroutine's stack is a piece of Go's heap, whose free
 * pages Go's runtime gives back with madvise (bionic/mg_libc_mem.c) -- has the frame due on that same page, which the
 * kernel cannot write, and the process ended at once, with no word of the core's (exit 139: a Go library's 1000
 * goroutines with 64 KB frames, in 3 of 10 runs). Its lowest page is a guard; it goes with the thread (the key's
 * destructor), or stays with the first one.
 */
#if defined(__QNXNTO__)
/*
 * QNX: SA_ONSTACK is not supported by this libc (signal.h marks it "not supported yet") and sigaltstack has no working
 * symbol, so there is no alternate fault stack. Fault handlers run on the thread's own stack, which is how guard-page
 * SIGSEGV delivery and resume were proven on the device (probe/mg_probe.c). fault_stack_take is a no-op here.
 */
static void fault_stack_take(void) { }
#else
enum { FAULT_STACK = 128 * 1024, FAULT_STACK_GUARD = 4096 };
static pthread_key_t g_fault_stack_key;
static pthread_once_t g_fault_stack_once = PTHREAD_ONCE_INIT;
static __thread bool t_fault_stack;

static void fault_stack_gone(void *base)
{
    stack_t ss;
    memset(&ss, 0, sizeof(ss));
    ss.ss_flags = SS_DISABLE;
    sigaltstack(&ss, NULL);
    munmap(base, FAULT_STACK_GUARD + FAULT_STACK);
}

static void fault_stack_key(void) { pthread_key_create(&g_fault_stack_key, fault_stack_gone); }

static void fault_stack_take(void)
{
    stack_t ss;
    u8 *base;
    if (t_fault_stack) return;
    t_fault_stack = true;
    pthread_once(&g_fault_stack_once, fault_stack_key);
    base = (u8 *)mmap(NULL, FAULT_STACK_GUARD + FAULT_STACK, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA, -1, 0);
    if (base == (u8 *)MAP_FAILED) return;
    memset(&ss, 0, sizeof(ss));
    ss.ss_sp = base + FAULT_STACK_GUARD;
    ss.ss_size = FAULT_STACK;
    if (mprotect(ss.ss_sp, FAULT_STACK, PROT_READ | PROT_WRITE) != 0 || sigaltstack(&ss, NULL) != 0) {
        munmap(base, FAULT_STACK_GUARD + FAULT_STACK);
        return;
    }
    pthread_setspecific(g_fault_stack_key, base);
}
#endif

/* A thread's stack is all there from the start here (and the first thread's grows wherever it is touched); its faults get a stack of their own. */
void mg_thread_whole_stack(void) { fault_stack_take(); }
/* (Linux and Darwin commit a stack's pages as they are touched: nothing to lay out.) */
void mg_thread_stack_lazy(size_t top) { (void)top; }
/* (A stack's pages are memory as they are touched here, and no other's.) */
bool mg_thread_stack_rest(mg_stack_rest *r) { (void)r; return false; }
void mg_thread_stack_back(const mg_stack_rest *r) { (void)r; }
void mg_thread_stacks_rest_set(bool on) { (void)on; }
bool mg_thread_stacks_rest_on(void) { return false; }
void mg_thread_stacks_resting(u32 *now, u32 *kb, u32 *times, u32 *failed) { *now = *kb = *times = *failed = 0; }
void mg_thread_stacks_lazy(u32 *laid, u32 *grown) { *laid = *grown = 0; }

/* Nothing of the host's own goes by a thread's stack limits here. */
void mg_thread_stack_limits(void *lo, void *hi, void **was_lo, void **was_hi)
{
    (void)lo;
    (void)hi;
    if (was_lo) *was_lo = NULL;
    if (was_hi) *was_hi = NULL;
}

/* A stack of the core's the thread runs on (mg_host.h): what mg_thread_stack_bounds says while it is told, NULL for none. */
static __thread void *t_told_lo, *t_told_hi;

bool mg_thread_stack_can_tell(void) { return true; }

void mg_thread_stack_tell(void *lo, void *limit, void *hi, mg_stack_told *was)
{
    (void)limit;
    if (was) {
        was->lo = was->limit = t_told_lo;
        was->hi = t_told_hi;
    }
    t_told_lo = lo;
    t_told_hi = hi;
}

void mg_thread_stack_untell(const mg_stack_told *was)
{
    t_told_lo = was->lo;
    t_told_hi = was->hi;
}

#if defined(__QNXNTO__)
/*
 * QNX has no pthread_getattr_np, and procfs's DCMD_PROC_TIDSTATUS answers ENOTTY on the Leap. But a thread's own struct
 * _thread_local_storage says where its stack begins (__stackaddr, its lowest address), and is itself the stack's top
 * words: the kernel puts it there (measured: the main thread's 512 KB from 0x1085e000 with the struct at 0x108dde70; a
 * pthread of 256 KB likewise). So the stack is [__stackaddr, the page above the struct).
 */
void mg_thread_stack_bounds(void **lo, void **hi)
{
    struct _thread_local_storage *t = __tls();
    uintptr_t top = (uintptr_t)(t + 1);
    *lo = *hi = NULL;
    if (t_told_hi) {
        *lo = t_told_lo;
        *hi = t_told_hi;
        return;
    }
    if (!t || !t->__stackaddr || (uintptr_t)t->__stackaddr >= top) return;
    *lo = t->__stackaddr;
    *hi = (void *)((top + MG_PAGE - 1) & ~(uintptr_t)(MG_PAGE - 1));
}
#else
void mg_thread_stack_bounds(void **lo, void **hi)
{
    pthread_attr_t a;
    void *base = NULL;
    size_t size = 0;
    *lo = *hi = NULL;
    if (t_told_hi) {
        *lo = t_told_lo;
        *hi = t_told_hi;
        return;
    }
    if (pthread_getattr_np(pthread_self(), &a) != 0) return;
    if (pthread_attr_getstack(&a, &base, &size) == 0) {
        *lo = base;
        *hi = (u8 *)base + size;
    }
    pthread_attr_destroy(&a);
}
#endif

u32 mg_tls_alloc(void)
{
    pthread_key_t k;
    if (pthread_key_create(&k, NULL) != 0) mg_fatal("out of thread-local slots");
    return (u32)k;
}
void *mg_tls_get(u32 key) { return pthread_getspecific((pthread_key_t)key); }
void mg_tls_set(u32 key, void *value) { pthread_setspecific((pthread_key_t)key, value); }

u32 mg_tls_alloc_ending(void (*end)(void *value))
{
    pthread_key_t k;
    if (pthread_key_create(&k, end) != 0) mg_fatal("out of thread-local slots");
    return (u32)k;
}
void mg_tls_set_ending(u32 key, void *value) { pthread_setspecific((pthread_key_t)key, value); }
#if defined(__QNXNTO__)
const char *mg_heap_kind(void)
{
    mg_heap_state s;
    mg_heap_counts(&s);
    return s.libc ? "the C library's own heap" : "Megler's own heap (host/mg_heap_qnx.c)";
}

void mg_heap_look_after(bool all, char *out, size_t size)
{
    mg_heap_state s;
    char wrong[80] = "";
    mg_heap_tidy(all);
    mg_heap_counts(&s);
    if (s.twice || s.wild || s.refused)
        snprintf(wrong, sizeof(wrong), "; %u blocks freed twice and %u that were none left alone; %u KB refused", (unsigned)s.twice, (unsigned)s.wild, (unsigned)(s.refused >> 10));
    if (s.libc) snprintf(out, size, "the C library's");
    else
        snprintf(out, size, "%u MB in pages in use, %u MB of free ones kept, %u MB given back so far, in %u chunks; %u blocks of more than 1 MB, %u MB, and %u MB kept%s",
                 (unsigned)(s.used >> 20), (unsigned)(s.kept >> 20), (unsigned)(s.given_back >> 20), (unsigned)s.chunks, (unsigned)s.big, (unsigned)(s.big_bytes >> 20),
                 (unsigned)(s.big_kept_bytes >> 20), wrong);
}
#else
const char *mg_heap_kind(void) { return "the C library's own heap"; }
#endif

/* ------------------------------------------------- the guest thread pointer */

/*
 * initial-exec: a fixed offset from the thread pointer in every thread, which is what the emitted load relies on. On
 * x86_64, ARM64 and x86 the stack guard has one too (mg_host.h): the patched reads of the guest's canary load it from
 * there, as they load the thread pointer from g_guest_tp.
 */
#if defined(MG_HOST_ANDROID)
#define g_guest_tp (*(void **)android_word(MG_ANDROID_SLOT_TP))
#define g_guest_guard (*android_word(MG_ANDROID_SLOT_GUARD))
#else
static __thread void *g_guest_tp __attribute__((tls_model("initial-exec")));
static __thread mg_addr g_guest_guard __attribute__((tls_model("initial-exec")));
#endif

#if defined(MG_HOST_ANDROID)
void mg_guest_tp_set(void *tp)
{
    uintptr_t *w;
    mg_android_slots_init(NULL, 0);
    /* (The thread's block made here where the words are one: this thread runs guest code from now on.) */
    w = mg_android_slot_make(MG_ANDROID_SLOT_TP);
    if (w) *w = (uintptr_t)tp;
    else g_no_word = (mg_addr)tp;
}
void *mg_guest_tp_get(void) { return g_guest_tp; }
#elif defined(__QNXNTO__) && defined(__arm__)
/*
 * QNX ARM: neither of the above is reachable from a thread register. The compiler's __thread is emulated here (a call of
 * __emutls_get_address, no fixed offset from anything), and cp15 c13 holds nothing per thread: TPIDRURW is not saved and
 * restored across a switch (measured on the Leap: a thread read another's value), TPIDRURO reads a constant. What QNX
 * keeps per thread is its struct _thread_local_storage (<sys/storage.h>), and the current one is always the first word of
 * the CPU's page (`_cpupage_ptr->tls`: one address in every thread of the process; on SMP each core's own page is mapped
 * at it, and the kernel writes the word at each switch) -- __tls() is exactly that load. pthread_getspecific(key) is then
 * `tls->__keydata[key]` (libc's own, disassembled: with key < tls->__numkeys). So the guest's thread pointer is kept as
 * a pthread key's value, and a patched read is three loads from a fixed address: cpupage -> tls -> __keydata -> [key].
 *
 * A thread that never set it has no array to read (or a shorter one): the patched read would fault, where on Linux it
 * reads NULL. No thread runs Android code before mg_guest_tp_set (ld/mg_tls.c), so none reads it unset.
 */
#include <stddef.h>
#include <sys/storage.h>
#include <sys/syspage.h>

static pthread_key_t g_guest_tp_key;
static volatile int g_guest_tp_keyed; /* 1 when the key was made, -1 when it could not be */
static pthread_once_t g_guest_tp_once = PTHREAD_ONCE_INIT;

static void guest_tp_key_make(void) { g_guest_tp_keyed = pthread_key_create(&g_guest_tp_key, NULL) == 0 ? 1 : -1; }

void mg_guest_tp_set(void *tp)
{
    pthread_once(&g_guest_tp_once, guest_tp_key_make);
    if (g_guest_tp_keyed > 0) pthread_setspecific(g_guest_tp_key, tp);
    g_guest_tp = tp;
}

/* (The fault handler calls this too: pthread_getspecific is the three loads above and a compare.) */
void *mg_guest_tp_get(void) { return g_guest_tp_keyed > 0 ? pthread_getspecific(g_guest_tp_key) : NULL; }

bool mg_guest_tp_chain(mg_addr *start, u32 *offsets, int *count)
{
    struct cpupage_entry *cp = _cpupage_ptr;
    struct _thread_local_storage *tls = __tls();
    pthread_once(&g_guest_tp_once, guest_tp_key_make);
    if (g_guest_tp_keyed <= 0 || !cp || (void *)cp->tls != (void *)tls) return false;
    if ((u32)g_guest_tp_key * 4 > 4095) return false;
    *start = (mg_addr)&cp->tls;
    offsets[0] = (u32)offsetof(struct _thread_local_storage, __keydata);
    offsets[1] = (u32)g_guest_tp_key * 4;
    *count = 2;
    return true;
}
#else
void mg_guest_tp_set(void *tp) { g_guest_tp = tp; }
void *mg_guest_tp_get(void) { return g_guest_tp; }
#endif

#if !defined(MG_HOST_ANDROID) && !(defined(__QNXNTO__) && defined(__arm__))
/* glibc's own thread pointer: where TLS of the initial-exec model is found from (below it on the x86s, above on ARM). */
static char *glibc_tp(void)
{
#if defined(__x86_64__)
    char *tp;
    __asm__ volatile("movq %%fs:0, %0" : "=r"(tp));
    return tp;
#elif defined(__i386__)
    char *tp;
    __asm__ volatile("movl %%gs:0, %0" : "=r"(tp));
    return tp;
#else
    return (char *)__builtin_thread_pointer();
#endif
}
#endif

#if defined(__QNXNTO__) && defined(__arm__)
/*
 * QNX ARM: no slot is reached from cp15 c13 (see mg_guest_tp_chain above: c13 is not per thread, __thread is emulated).
 * The guest's thread pointer is found through mg_guest_tp_chain instead; the others have no place.
 */
static bool slot_where(void *var, u32 *opc2, u32 *offset)
{
    (void)var; (void)opc2; (void)offset;
    return false;
}
#else
/* The place of one of the two, as mg_host.h says it: glibc's segment (x86) or TPIDR_EL0 (ARM64), and the offset from it. */
#if !defined(MG_HOST_ANDROID)
static bool slot_where(void *var, u32 *opc2, u32 *offset)
{
    intptr_t off = (intptr_t)((char *)var - glibc_tp());
#if defined(__arm__)
    if (off < 0 || off > 4095) return false;
    *opc2 = 3;
#elif defined(__x86_64__)
    if (off < INT32_MIN || off > INT32_MAX) return false;
    *opc2 = 0x64;
#elif defined(__i386__)
    *opc2 = 0x65;
#elif defined(__aarch64__)
    /* (An ldr's unsigned offset, scaled by eight: what the patched load can reach.) */
    if (off < 0 || off > 32760 || (off & 7)) return false;
    *opc2 = 0;
#else
    (void)off; (void)opc2; (void)offset;
    return false;
#endif
    *offset = (u32)off;
    return true;
}
#endif
#endif

#if defined(MG_HOST_ANDROID)
/* (The words' places are mg_host_android.c's to say: by the thread pointer, or TPIDRURW's block on 32-bit ARM.) */
static bool android_where(int slot, u32 *opc2, u32 *offset)
{
    unsigned o = 0, off = 0;
    char why[200];
    if (!mg_android_slots_init(why, sizeof(why))) {
        static int said;
        if (!said++) mg_err("host: the words of the patched code have no place on this device: %s", why);
        return false;
    }
    {
        static int told;
        if (!told++) mg_info("host: the words of the patched code: %s", mg_android_slots_kind());
    }
    if (!mg_android_slot_where(slot, &o, &off)) return false;
    *opc2 = o;
    *offset = off;
    return true;
}
#define SLOT_WHERE(slot, word) android_where(slot, opc2, offset)
bool mg_guest_tp_where(u32 *opc2, u32 *offset) { return SLOT_WHERE(MG_ANDROID_SLOT_TP, g_guest_tp); }
#else
bool mg_guest_tp_where(u32 *opc2, u32 *offset) { return slot_where(&g_guest_tp, opc2, offset); }
#endif
/* (TPIDR_EL0 and the segments are glibc's own here: mg_host.h.) */
bool mg_guest_tp_native(void) { return false; }

bool mg_guest_guard_where(u32 *opc2, u32 *offset)
{
#if defined(__arm__)
    (void)opc2; (void)offset;
    return false;
#else
#if defined(MG_HOST_ANDROID)
    return SLOT_WHERE(MG_ANDROID_SLOT_GUARD, g_guest_guard);
#else
    return slot_where(&g_guest_guard, opc2, offset);
#endif
#endif
}

#if defined(MG_HOST_ANDROID)
void mg_guest_guard_set(mg_addr guard)
{
    uintptr_t *w = mg_android_slot_make(MG_ANDROID_SLOT_GUARD);
    if (w) *w = (uintptr_t)guard;
}
#else
void mg_guest_guard_set(mg_addr guard) { g_guest_guard = guard; }
#endif

#if defined(MG_HOST_ANDROID)
bool mg_guest_scratch_where(u32 *opc2, u32 *offset) { return SLOT_WHERE(MG_ANDROID_SLOT_SCRATCH, g_guest_scratch); }
#else
bool mg_guest_scratch_where(u32 *opc2, u32 *offset) { return slot_where(&g_guest_scratch, opc2, offset); }
#endif

/* ----------------------------------------------------------------- faults */

static mg_fault_handler g_fault_handler;

#if defined(__QNXNTO__)
/*
 * Whether an address can be read, asked in a signal handler: a byte of it written to /dev/null, which QNX's kernel copies out of
 * the process for (EFAULT where it cannot). 7 us on the Leap; a pipe made for it and closed again, as it was asked before, 430
 * (probe/faultbench.c), at each of the thousand faults of a start.
 */
static int g_null_fd = -1;
bool mg_mem_can_read(const void *p, size_t size)
{
    ssize_t w;
    if (g_null_fd < 0) return false;
    do w = write(g_null_fd, p, size); while (w < 0 && errno == EINTR);
    return w == (ssize_t)size;
}

static bool can_be_read(mg_addr at)
{
    int fds[2];
    bool r = false;
    if (g_null_fd >= 0) {
        ssize_t w;
        do w = write(g_null_fd, (const void *)at, 1); while (w < 0 && errno == EINTR);
        return w == 1;
    }
    if (pipe(fds) == 0) {
        r = write(fds[1], (const void *)at, 1) == 1;
        close(fds[0]);
        close(fds[1]);
    }
    return r;
}
#endif

#if defined(__arm__)
/*
 * A division by the processor (SDIV, UDIV) on one that has none (mg_cpu_arm_divide), done here: ART's boot image, the framework's code and Google Play services' are compiled
 * before the phone is known, for those that divide, and an app may have its own. Windows does it for a program by itself. `g`: the registers, `psr` the status word. True: the
 * quotient is where it was to go, and the pc past the instruction.
 */
static bool divided(mg_addr *g, u32 *psr)
{
    const u32 pc = (u32)g[15] & ~1u;
    u32 n, m, q, to, it;
    bool sign;
    if (mg_cpu_arm_divide()) return false;
    if (*psr & 0x20) {
        const u32 a = ((const u16 *)(uintptr_t)pc)[0], b = ((const u16 *)(uintptr_t)pc)[1];
        if ((a & 0xFFD0u) != 0xFB90u || (b & 0xF0F0u) != 0xF0F0u) return false;
        sign = !(a & 0x20u);
        n = a & 15u;
        to = b >> 8 & 15u;
        m = b & 15u;
    } else {
        const u32 a = *(const u32 *)(uintptr_t)pc;
        if ((a & 0x0FD0F0F0u) != 0x0710F010u || a >> 28 == 15u) return false;
        sign = !(a & 0x00200000u);
        n = a & 15u;
        to = a >> 16 & 15u;
        m = a >> 8 & 15u;
    }
    if (to == 13 || to == 15 || n == 13 || n == 15 || m == 13 || m == 15) return false;
    n = (u32)g[n];
    m = (u32)g[m];
    q = !m ? 0 : !sign ? n / m : n == 0x80000000u && m == 0xFFFFFFFFu ? n : (u32)((i32)n / (i32)m);
    g[to] = (mg_addr)q;
    g[15] = (mg_addr)(pc + 4);
    /* (One in an IT block: the block goes on after it. Its state is bits 26, 25 and 15 to 10.) */
    it = (*psr >> 25 & 3u) | (*psr >> 8 & 0xFCu);
    if ((*psr & 0x20) && it) {
        it = it & 7u ? (it & 0xE0u) | (it << 1 & 0x1Fu) : 0;
        *psr = (*psr & ~0x0600FC00u) | (it & 3u) << 25 | (it & 0xFCu) << 8;
    }
    return true;
}
#endif

VFP_KEPT_HANDLER(on_signal)
static void VFP_BODY(on_signal)(int sig, siginfo_t *si, void *ctx)
{
    mg_fault f;
#if defined(__QNXNTO__) && defined(__arm__)
    /*
     * QNX has SIGFPE for an instruction of NEON's that the processor has not, where Linux has SIGILL; and nothing else of an app's comes as one, for ARM traps no division and no arithmetic here.
     * Kodi's OpenSSL tries ARMv8's PMULL as it is loaded, under a SIGILL handler of its own (bionic/mg_libc_misc.c, mg_signal_illegal), and the app was gone at that, without a word in its log.
     */
    if (sig == SIGFPE) sig = SIGILL;
    if (sig == SIGILL && divided((mg_addr *)&((ucontext_t *)ctx)->uc_mcontext.cpu.gpr[0], (u32 *)&((ucontext_t *)ctx)->uc_mcontext.cpu.spsr)) return;
#elif defined(__arm__)
    if (sig == SIGILL && divided((mg_addr *)&((ucontext_t *)ctx)->uc_mcontext.arm_r0, (u32 *)&((ucontext_t *)ctx)->uc_mcontext.arm_cpsr)) return;
#endif
    memset(&f, 0, sizeof(f));
    f.kind = sig == SIGILL ? MG_FAULT_ILLEGAL : (sig == SIGSEGV || sig == SIGBUS) ? MG_FAULT_ACCESS : MG_FAULT_OTHER;
    /* A trap (bkpt: a compiler's __builtin_trap, Chromium's CHECK) is given the number Windows gives a breakpoint, which the
       core's report names; the other signals keep their own. */
    f.code = sig == SIGTRAP ? 0x80000003u : (u32)sig;
    f.address = (mg_addr)si->si_addr;
#if defined(__QNXNTO__) && defined(__arm__)
    {
        /* QNX ARM: r0..r15 live in cpu.gpr[] (r0..pc consecutive) and the status word in cpu.spsr (arm/context.h). */
        ucontext_t *uc = (ucontext_t *)ctx;
        mg_addr pc = (mg_addr)(uc->uc_mcontext.cpu.gpr[ARM_REG_PC] & ~(mg_addr)1);
        f.regs = (mg_addr *)&uc->uc_mcontext.cpu.gpr[0];
        f.cpsr = (u32 *)&uc->uc_mcontext.cpu.spsr;
        /*
         * An instruction fetch: at the pc, or a 32-bit Thumb instruction across the end of a page, its second halfword at
         * the next page's first byte, the pc 2 bytes before it (libcrypto.so's at +0x91ffe on the Leap, its next page a
         * text's not filled yet: taken for a write, it ended Play Store).
         */
        f.exec = sig == SIGSEGV && (f.address == pc || ((uc->uc_mcontext.cpu.spsr & 0x20) && f.address == pc + 2 && !(f.address & 0xFFF)));
        /* A store into a watched page not written yet (the write watch above): noted, and done again. */
        if (sig == SIGSEGV && !f.exec && g_nwatched && watch_fault(f.address)) return;
        /*
         * QNX's mcontext has no fault status register to say a write. A fault that is no fetch at an address that can be
         * read is a write (write_unknown: the page could be read, so it was not for want of reading); where it cannot be
         * read, a read -- what a text filled as touched is repaired for first; should it have been a write, the access
         * faults again, the page readable then, and is taken for one.
         */
        f.write = false;
        if (sig == SIGSEGV && !f.exec) f.write_unknown = can_be_read(f.address);
    }
    if (g_fault_handler && g_fault_handler(&f)) return;
#elif defined(__arm__)
    {
        ucontext_t *uc = (ucontext_t *)ctx;
        f.regs = (mg_addr *)&uc->uc_mcontext.arm_r0;
        f.cpsr = (u32 *)&uc->uc_mcontext.arm_cpsr;
        /* error_code is the fault status register: bit 11 says the access was a write. */
        f.write = (uc->uc_mcontext.error_code & (1u << 11)) != 0;
        /*
         * An instruction fetch: at the pc, or -- a 32-bit Thumb instruction across the end of a page, its second halfword on
         * the next -- at that page's first byte, the pc 2 bytes before it. libAppGuard.so (Ark ReCode's) ran one at +0x2affe
         * while the page after it, code it had unpacked and not yet run, was writable alone: a read, as this said, which no
         * one repairs, and the app ended where the page would have been walked and made executable (mg_mmap_fix_fault).
         */
        {
            u32 pc = (u32)uc->uc_mcontext.arm_pc & ~1u;
            f.exec = sig == SIGSEGV && (f.address == pc || ((uc->uc_mcontext.arm_cpsr & 0x20) && f.address == pc + 2 && !(f.address & 0xFFF)));
        }
#if MG_WATCH_BY_PROTECTION
        /* A store into a watched page not written yet (the write watch above): noted, and done again. */
        if (sig == SIGSEGV && !f.exec && g_nwatched && watch_fault(f.address)) return;
#endif
        /*
         * qemu-user gives no fault status (error_code 0) and so never says a write. A fault that is no fetch at an address
         * that can be read may be a write: said so (write_unknown), and taken for one where the page is written and run by
         * turns (mg_core.c) -- not where a page was filled by another thread meanwhile, as eight threads fill a library's
         * text as they touch it. libAppGuard.so (Ark ReCode's) makes its own code writable and executable and writes it,
         * its page flipped to executable by then, and the write, taken for a read, ended the app. Readable is as the
         * kernel finds it for write(2) out of it (async-signal-safe), asked only when the status is 0.
         */
        if (sig == SIGSEGV && !f.write && !f.exec && uc->uc_mcontext.error_code == 0) {
            int fds[2];
            if (pipe(fds) == 0) {
                f.write_unknown = write(fds[1], (const void *)f.address, 1) == 1;
                close(fds[0]);
                close(fds[1]);
            }
        }
    }
    if (g_fault_handler && g_fault_handler(&f)) return;
#elif defined(__x86_64__) || defined(__i386__)
    {
        /* The general registers in the instructions' order (mg_host.h), copied out of glibc's and back. */
        ucontext_t *uc = (ucontext_t *)ctx;
        greg_t *g = uc->uc_mcontext.gregs;
#if defined(__x86_64__)
        static const int which[MG_REG_COUNT] = { REG_RAX, REG_RCX, REG_RDX, REG_RBX, REG_RSP, REG_RBP, REG_RSI, REG_RDI, REG_R8, REG_R9,
                                                 REG_R10, REG_R11, REG_R12, REG_R13, REG_R14, REG_R15, REG_RIP };
#else
        static const int which[MG_REG_COUNT] = { REG_EAX, REG_ECX, REG_EDX, REG_EBX, REG_ESP, REG_EBP, REG_ESI, REG_EDI, REG_EIP };
#endif
        mg_addr regs[MG_REG_COUNT];
        u32 flags = (u32)g[REG_EFL];
        int i;
        bool resume;
        for (i = 0; i < MG_REG_COUNT; i++) regs[i] = (mg_addr)g[which[i]];
        f.regs = regs;
        f.cpsr = &flags;
        /* The page fault's error code: bit 1 a write, bit 4 an instruction's fetch. */
        f.write = (g[REG_ERR] & 2) != 0;
        f.exec = sig == SIGSEGV && (g[REG_ERR] & 16) != 0;
#if MG_WATCH_BY_PROTECTION
        if (sig == SIGSEGV && f.write && g_nwatched && watch_fault(f.address)) return;
#endif
        resume = g_fault_handler && g_fault_handler(&f);
        if (resume) {
            for (i = 0; i < MG_REG_COUNT; i++) g[which[i]] = (greg_t)regs[i];
            g[REG_EFL] = (greg_t)flags;
            return;
        }
    }
#elif defined(__aarch64__)
    {
        /* x0..x30, sp and pc are consecutive in the kernel's sigcontext; pstate is a word of its own. */
        ucontext_t *uc = (ucontext_t *)ctx;
        u32 flags = (u32)uc->uc_mcontext.pstate;
        f.regs = (mg_addr *)uc->uc_mcontext.regs;
        f.cpsr = &flags;
        f.exec = sig == SIGSEGV && f.address == (mg_addr)uc->uc_mcontext.pc;
#if MG_WATCH_BY_PROTECTION
        /* (A fault in a watched page left read-only is a store: it can be read.) */
        if (sig == SIGSEGV && !f.exec && g_nwatched && watch_fault(f.address)) return;
#endif
        if (g_fault_handler && g_fault_handler(&f)) {
            uc->uc_mcontext.pstate = (uc->uc_mcontext.pstate & ~(u64)0xffffffffu) | flags;
            return;
        }
    }
#else
    (void)ctx;
    if (g_fault_handler && g_fault_handler(&f)) return;
#endif
    /* Not ours: die the way the signal would have. */
    signal(sig, SIG_DFL);
    raise(sig);
}

void mg_fault_resume_at(mg_fault *f, mg_addr target)
{
    if (!f->regs) return;
#if defined(__arm__)
    f->regs[15] = (u32)(target & ~(mg_addr)1);
    if (f->cpsr) *f->cpsr = (target & 1) ? (*f->cpsr | 0x20u) : (*f->cpsr & ~0x20u);
#else
    f->regs[MG_REG_PC] = target;
#endif
}

void mg_fault_set_handler(mg_fault_handler h)
{
    struct sigaction sa;
#if defined(__QNXNTO__)
    if (g_null_fd < 0) g_null_fd = open("/dev/null", O_WRONLY | O_CLOEXEC);
#endif
    g_fault_handler = h;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = on_signal;
    /* ONSTACK: on the thread's stack for faults where it has one (mg_thread_whole_stack), this thread's from now on. QNX has
       no SA_ONSTACK (and no alternate fault stack); its handlers run on the thread's own stack, proven to resume faults. */
#if defined(__QNXNTO__)
    sa.sa_flags = SA_SIGINFO | SA_NODEFER;
#else
    sa.sa_flags = SA_SIGINFO | SA_NODEFER | SA_ONSTACK;
#endif
    sigemptyset(&sa.sa_mask);
    fault_stack_take();
    sigaction(SIGILL, &sa, NULL);
#if defined(__QNXNTO__) && defined(__arm__)
    sigaction(SIGFPE, &sa, NULL);
#endif
    sigaction(SIGSEGV, &sa, NULL);
    sigaction(SIGBUS, &sa, NULL);
    /* And a trap, which Android code ends with on purpose: reported where it was, as on the phone, before the process goes. */
    sigaction(SIGTRAP, &sa, NULL);
}

/* ------------------------------------------------------------------- time */

u64 mg_time_monotonic_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (u64)ts.tv_sec * 1000000000ull + (u64)ts.tv_nsec;
}

u64 mg_time_ticks(void) { return mg_time_monotonic_ns(); }
u64 mg_ticks_ns(u64 ticks) { return ticks; }

static i64 g_ahead_ns;                 /* mg_time_ahead */
void mg_time_ahead(i64 ns) { g_ahead_ns = ns; }

u64 mg_time_realtime_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    return (u64)ts.tv_sec * 1000000000ull + (u64)ts.tv_nsec + (u64)g_ahead_ns;
}

i32 mg_time_utc_offset(i64 unix_seconds, bool *dst)
{
    time_t t = (time_t)unix_seconds;
    struct tm tm;
    localtime_r(&t, &tm);
    if (dst) *dst = tm.tm_isdst > 0;
    return (i32)tm.tm_gmtoff;
}

/* ------------------------------------------------------------------ files */

#if defined(__QNXNTO__)
static void touch_new(void *p, size_t n);
#include "mg_file_ahead.h"
#endif

struct mg_file {
    int fd;
    char *written;                     /* QNX: the path of a file opened for writing, whose kept stat its writes forget */
    bool dirty;                        /* ... and it was written */
    bool ided;                         /* its device and number are known, for its locks (file_of) */
    dev_t dev;
    ino_t ino;
#if defined(__QNXNTO__)
    const struct ram_file *ram;        /* read from its copy in memory (ram_look), or open once for all (lasting_look): whose descriptor `fd` is; else NULL */
    u64 ram_at;                        /* where the next read begins, of one read by offsets (placed) */
    mg_file *next, **at;               /* among those open for writing (g_written) */
    bool snapped;                      /* on the phone's own file system, which keeps the order of what is written (sync_later) */
    bool soft;                         /* a file of the app's or Megler's open to be read alone: its place is kept here, and small reads are read ahead (ahead_read) */
    volatile bool own;                 /* one open to be written, whose place is kept here too -- until the process is copied (places_give) */
    u64 id;                            /* the file's number */
    pthread_mutex_t place_lock;        /* its place's (place_take) */
    u32 copy;                          /* ... in which copy of the process (g_copies) */
    u8 *held;                          /* what was written into it and is not in the file yet: held_n bytes from held_at on, since held_ns (held_out) */
    u64 held_at, held_ns;
    volatile u32 held_n;
    volatile bool cut;                 /* it was opened to be cut to nothing, and is as long as it was yet: cut_from bytes */
    u64 cut_from;
    bool fresh;                        /* made or cut to nothing by this open: small writes one after another are one */
    file_ahead ahead;                  /* what was read of it before it was asked for */
#endif
};

#if defined(__QNXNTO__)
/*
 * Small writes one after another into a file just made are one. An app's native code writes a small file a number or a name at a time -- TikTok Lite's loader a file of 540
 * bytes in nine writes, 22 to 38 files a second for as long as its feed plays --, and each write that makes a file longer costs its writer and the file system's process a
 * third of a millisecond here (probe/smallwrites.c: 4.2 and 3.9 ms of that file in nine writes, 1.2 and 1.3 in one). They are held back and go into the file together: once
 * they are 8 KB, before anybody of this process looks at that file or at a folder's or writes elsewhere in it, as it is closed, made lasting or locked, before the process is
 * copied or ends, and after a twentieth of a second at the latest, for another process to see.
 *
 * And a file opened to be cut to nothing is cut as the first of them goes into it, if it is longer than they are: until then whoever reads it has all of what it was, and then all
 * of what it is. On Android such a file is cut and whole again within some microseconds; here it was for milliseconds, and who read it meanwhile found nothing in it.
 */
#define HELD_MOST 8192u
#define HELD_SMALL 1024u                   /* a write of more goes into the file by itself */
#define HELD_NS 50000000ull
static volatile i32 g_smalls;                /* how many files have something held back */
static void held_settle(u64 older_than_ns);
static bool held_settle_of(const char *path, u64 id);
static void held_out(mg_file *f);
static void held_begins(void);
static void place_take(mg_file *f);
static void written(mg_file *f);
#define HOLDS(f) ((f)->held_n || (f)->cut)
/* Before `path` is looked at: what is held of it goes in. (By another name of the same file it is found out by its number: HELD_ID.) */
#define HELD_PATH(path) do { if (g_smalls > 0) held_settle_of(path, 0); } while (0)
#define HELD_ID(id) (g_smalls > 0 && (id) && held_settle_of(NULL, id))
#define HELD_FIRST() do { if (g_smalls > 0) held_settle(0); } while (0)
#else
#define HELD_FIRST() ((void)0)
#define HELD_PATH(path) ((void)0)
#define HELD_ID(id) false
#endif

#if defined(__QNXNTO__)
/*
 * A path's stat kept half a second (mg_path_stat), its answer or its error: on the Leap a stat or an access of a path in
 * /accounts costs 0.55 to 0.75 ms (6 ms in /var/rootdata; probe/statbench.c), and an app asks the same ones again and
 * again -- Play Store's start, its own folders' and the services' current_config.fb hundreds of times in a minute. What
 * this process changes is forgotten at once: a write, a truncation or the close of a file opened for writing forgets its
 * path; making, removing or renaming a file, its times or its mode, or opening it to create or truncate it, its path and its
 * folder's, whose times change with it; renaming a folder forgets everything. What another process changes (the services' shared
 * folder) is seen half a second later at most.
 *
 * And what lies where nobody changes anything while an app runs, its APKs and the Android root (mg_path_lasting), is kept half a
 * minute: each class an app asks for and has not costs its class loader a question about every one of its APKs -- libcore's
 * DexPathList names them in the exception, and asks of each whether it is a folder --, two thousand times in TikTok Lite's start,
 * which has fifteen.
 */
#define STAT_KEPT 1024
#define STAT_KEPT_NS 500000000ull
#define STAT_LASTING_NS 30000000000ull
typedef struct stat_kept {
    u32 hash, gen;
    u64 at_ns;
    bool ok, lasting;
    int err;
    mg_stat st;
    char path[180];
} stat_kept;
static stat_kept g_stat_kept[STAT_KEPT];
static pthread_mutex_t g_stat_kept_lock = PTHREAD_MUTEX_INITIALIZER;
static volatile u32 g_stat_gen = 1, g_stat_changes;
static char g_lasting[4][400];                                    /* the folders and files nobody changes, NULs past the last */

/* The files open for writing, each by the path it has. */
static mg_file *g_written;
static pthread_mutex_t g_written_lock = PTHREAD_MUTEX_INITIALIZER;

static u32 path_hash(const char *p)
{
    u32 h = 2166136261u;
    while (*p) h = (h ^ (u8)*p++) * 16777619u;
    return h;
}

static void stat_forget_all(void)
{
    __sync_fetch_and_add(&g_stat_changes, 1);
    __sync_fetch_and_add(&g_stat_gen, 1);
}

void mg_path_lasting(const char *path)
{
    size_t i;
    if (!path || !path[0] || strlen(path) >= sizeof(g_lasting[0])) return;
    pthread_mutex_lock(&g_stat_kept_lock);
    for (i = 0; i < MG_COUNT(g_lasting) && g_lasting[i][0] && strcmp(g_lasting[i], path); i++) {}
    if (i < MG_COUNT(g_lasting)) strcpy(g_lasting[i], path);
    pthread_mutex_unlock(&g_stat_kept_lock);
}

static bool stat_lasts(const char *path)
{
    size_t i, n;
    for (i = 0; i < MG_COUNT(g_lasting) && g_lasting[i][0]; i++) {
        n = strlen(g_lasting[i]);
        if (!strncmp(path, g_lasting[i], n) && (!path[n] || path[n] == '/')) return true;
    }
    return false;
}

static void stat_forget(const char *path)
{
    stat_kept *e;
    u32 h;
    if (!path) return;
    __sync_fetch_and_add(&g_stat_changes, 1);
    h = path_hash(path);
    e = &g_stat_kept[h % STAT_KEPT];
    pthread_mutex_lock(&g_stat_kept_lock);
    if (e->hash == h && !strcmp(e->path, path)) e->at_ns = 0;
    pthread_mutex_unlock(&g_stat_kept_lock);
}

/* There is something by that path: an answer that nothing is does not hold. */
static void stat_there(const char *path)
{
    const u32 h = path_hash(path);
    stat_kept *e = &g_stat_kept[h % STAT_KEPT];
    pthread_mutex_lock(&g_stat_kept_lock);
    if (e->hash == h && !e->ok && !strcmp(e->path, path)) e->at_ns = 0;
    pthread_mutex_unlock(&g_stat_kept_lock);
}

/* A file made, emptied, removed, or given other times or another mode; an empty folder made or removed. */
static void stat_changed(const char *path)
{
    const char *slash = path ? strrchr(path, '/') : NULL;
    stat_forget(path);
    if (slash && slash > path) {
        char *folder = mg_sprintf("%.*s", (int)(slash - path), path);
        stat_forget(folder);
        free(folder);
    }
}

/* The core's test: called once, between the system's next answer and its keeping. */
static void (*g_stat_meanwhile)(void *user);
static void *g_stat_meanwhile_user;

void mg_path_stat_test_meanwhile(void (*change)(void *user), void *user)
{
    g_stat_meanwhile_user = user;
    g_stat_meanwhile = change;
}

/* 1: kept and copied out (its answer in *ok); 0: not kept. */
static int stat_look(const char *path, u32 h, mg_stat *st, int *err, bool *ok)
{
    stat_kept *e = &g_stat_kept[h % STAT_KEPT];
    int r = 0;
    pthread_mutex_lock(&g_stat_kept_lock);
    if (e->at_ns && e->hash == h && (e->lasting || e->gen == g_stat_gen) && mg_time_monotonic_ns() - e->at_ns < (e->lasting ? STAT_LASTING_NS : STAT_KEPT_NS) &&
        !strcmp(e->path, path)) {
        *ok = e->ok;
        if (e->ok && st) *st = e->st;
        if (!e->ok && err) *err = e->err;
        r = 1;
    }
    pthread_mutex_unlock(&g_stat_kept_lock);
    return r;
}

static void stat_keep(const char *path, u32 h, u32 changes, u64 at, bool ok, const mg_stat *st, int err)
{
    stat_kept *e = &g_stat_kept[h % STAT_KEPT];
    pthread_mutex_lock(&g_stat_kept_lock);
    if (changes != g_stat_changes) {
        /* (Something was changed while it was asked: this answer may be of before.) */
        pthread_mutex_unlock(&g_stat_kept_lock);
        return;
    }
    e->hash = h;
    e->gen = g_stat_gen;
    e->lasting = stat_lasts(path);
    e->at_ns = at;
    e->ok = ok;
    e->err = err;
    if (ok) e->st = *st;
    strcpy(e->path, path);
    pthread_mutex_unlock(&g_stat_kept_lock);
}
#else
static void stat_forget_all(void) {}
static void stat_there(const char *path) { (void)path; }
static void stat_forget(const char *path) { (void)path; }
static void stat_changed(const char *path) { (void)path; }
#endif

#if defined(__QNXNTO__)
/*
 * A file that is viewed has a page of it mapped for as long as the process runs. QNX lets go of all it has of a file in memory as the last view of
 * it is closed (munmap; not as a process ends with views open, so that the next has them): Play Store's name and icon looked for in a view
 * of its APK, closed again, had its code read from the flash anew, and its first frame came after 5.4 s in place of 3.0.
 */
#define KEPT_FILES 256
#define KEPT_LEAST (512u << 10)
static bool view_kept_file(const mg_file *f, u64 *size);
static void view_keep(const mg_file *f)
{
    static u64 kept[KEPT_FILES];
    static int n;
    u64 size = 0;
    int i;
    if (!f->id || !view_kept_file(f, &size) || size < KEPT_LEAST) return;
    pthread_mutex_lock(&g_views_lock);
    for (i = 0; i < n && kept[i] != f->id; i++) {}
    if (i == n && n < KEPT_FILES && mmap(NULL, 4096, PROT_READ, MAP_SHARED, f->fd, 0) != MAP_FAILED) kept[n++] = f->id;
    pthread_mutex_unlock(&g_views_lock);
}
#else
#define view_keep(f) ((void)(f))
#endif

#if defined(__QNXNTO__)
static bool in_memory(const mg_file *f);   /* (Of its struct, further down: ram_file.) */
#endif

void *mg_file_map(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    u64 aligned = offset & ~(u64)(sysconf(_SC_PAGESIZE) - 1);
    size_t delta = (size_t)(offset - aligned);
    void *v;
    if (!f || !size) return NULL;
    HELD_FIRST();
    v = mmap(NULL, size + delta, PROT_READ, MAP_SHARED, f->fd, (off_t)aligned);
    if (v == MAP_FAILED) return NULL;
#if defined(__QNXNTO__)
    if (in_memory(f)) ram_view_add(f->ram, v, size + delta, false);
#endif
    view_keep(f);
    views_count(size + delta, 1);
    *base = v;
    *mapped = size + delta;
    return (u8 *)v + delta;
}

#if defined(__QNXNTO__)
bool mg_file_in_memory(const mg_file *f) { return f && in_memory(f); }

bool mg_file_map_over(mg_file *f, u64 offset, size_t size, void *at)
{
    if (!f || !size || (offset & (MG_PAGE - 1)) || ((mg_addr)at & (MG_PAGE - 1))) return false;
#if MG_WATCH_BY_PROTECTION
    if (g_nwatched && watch_overlaps(at, size)) return false;
#endif
    HELD_FIRST();
    RAM_OWN_GOES(at, size);
    if (mmap(at, size, PROT_READ, MAP_PRIVATE | MG_PRIVATE_EXTRA | MAP_FIXED, f->fd, (off_t)offset) != at) return false;
    if (in_memory(f)) ram_view_add(f->ram, at, size, true);
    return true;
}
#elif defined(__linux__)
bool mg_file_map_over(mg_file *f, u64 offset, size_t size, void *at)
{
    if (!f || !size || (offset & (MG_PAGE - 1)) || ((mg_addr)at & (MG_PAGE - 1))) return false;
    return mmap(at, size, PROT_READ, MAP_PRIVATE | MAP_FIXED, f->fd, (off_t)offset) == at;
}
#endif

void *mg_file_map_cow(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    u64 aligned = offset & ~(u64)(sysconf(_SC_PAGESIZE) - 1);
    size_t delta = (size_t)(offset - aligned);
    void *v;
    if (!f || !size) return NULL;
    HELD_FIRST();
    v = mmap(NULL, size + delta, PROT_READ, MAP_PRIVATE | MG_PRIVATE_EXTRA, f->fd, (off_t)aligned);
    if (v == MAP_FAILED) return NULL;
#if defined(__QNXNTO__)
    if (in_memory(f)) ram_view_add(f->ram, v, size + delta, true);
#endif
    view_keep(f);
    views_count(size + delta, 1);
    *base = v;
    *mapped = size + delta;
    return (u8 *)v + delta;
}

#if defined(__QNXNTO__)
bool mg_file_map_own(mg_file *f, u64 offset, size_t size, void *at)
{
    /*
     * (One kept in memory too, of its object there: a page is made the process' own as it is first looked at, 7 us, where a page copied into fresh memory
     * takes 18 and all of them are -- 170 ms of the Play Store's main thread for Google Play services' image, 25 MB, probe/shmcow.c.)
     */
    if (!f || !size || (offset & (MG_PAGE - 1))) return false;
    HELD_FIRST();
    RAM_OWN_GOES(at, size);
    if (mmap(at, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MG_PRIVATE_EXTRA | MAP_FIXED, f->fd, (off_t)offset) != at) return false;
    views_count(size, 1);
    return true;
}
#endif

void *mg_file_map_shared(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    u64 aligned = offset & ~(u64)(sysconf(_SC_PAGESIZE) - 1);
    size_t delta = (size_t)(offset - aligned);
    void *v;
    if (!f || !size) return NULL;
    HELD_FIRST();
    v = mmap(NULL, size + delta, PROT_READ | PROT_WRITE, MAP_SHARED, f->fd, (off_t)aligned);
    if (v == MAP_FAILED) return NULL;
#if defined(__QNXNTO__)
    out_add(v, size + delta, f->id);
#endif
    views_count(size + delta, 1);
    *base = v;
    *mapped = size + delta;
    return (u8 *)v + delta;
}

/* (The whole range reserved, the two views put in it, and the stretch between them given back: nothing else can come between.) */
void *mg_file_map_holed(mg_file *f, u64 offset, size_t size, size_t *hole_lo, size_t *hole_hi, void *bases[2], size_t sizes[2])
{
    const size_t page = (size_t)sysconf(_SC_PAGESIZE);
    const u64 aligned = offset & ~(u64)(page - 1);
    const size_t delta = (size_t)(offset - aligned), whole = size + delta;
    size_t head, tail_at;
    u8 *r;
    if (!f || !size || *hole_lo >= *hole_hi || *hole_hi >= size) return NULL;
    HELD_FIRST();
    head = (delta + *hole_lo + page - 1) & ~(page - 1);
    tail_at = (delta + *hole_hi) & ~(page - 1);
    if (tail_at <= head || tail_at >= whole) return NULL;
    r = (u8 *)mmap(NULL, whole, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_PRIVATE_EXTRA, -1, 0);
    if (r == (u8 *)MAP_FAILED) return NULL;
    if (mmap(r, head, PROT_READ, MAP_SHARED | MAP_FIXED, f->fd, (off_t)aligned) == MAP_FAILED
        || mmap(r + tail_at, whole - tail_at, PROT_READ, MAP_SHARED | MAP_FIXED, f->fd, (off_t)(aligned + tail_at)) == MAP_FAILED) {
        munmap(r, whole);
        return NULL;
    }
    munmap(r + head, tail_at - head);
    views_count(head, 1);
    views_count(whole - tail_at, 1);
    bases[0] = r;
    sizes[0] = head;
    bases[1] = r + tail_at;
    sizes[1] = whole - tail_at;
    *hole_lo = head - delta;
    *hole_hi = tail_at - delta;
    return r + delta;
}

#if defined(__QNXNTO__)
/* New memory's pages, each touched: for what a read is about to fill (touch_first says why). */
static void touch_new(void *p, size_t n)
{
    size_t at;
    for (at = 0; at < n; at += MG_PAGE) ((volatile u8 *)p)[at] = 0;
}

/* [offset, offset + len) of the file read into `to`. */
static bool read_into(mg_file *f, u64 offset, u8 *to, size_t len)
{
    size_t done = 0;
    touch_new(to, len);
    while (done < len) {
        ssize_t r = pread(f->fd, to + done, len - done > ((size_t)4 << 20) ? ((size_t)4 << 20) : len - done, (off_t)(offset + done));
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return false;
        done += (size_t)r;
    }
    return true;
}

void *mg_file_read_view(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    const u64 aligned = offset & ~(u64)(sysconf(_SC_PAGESIZE) - 1);
    const size_t delta = (size_t)(offset - aligned);
    u8 *v;
    if (!f || !size) return NULL;
    HELD_FIRST();
    if (in_memory(f)) return mg_file_map(f, offset, size, base, mapped);       /* (its pages are there: nothing to read) */
    v = (u8 *)mmap(NULL, size + delta, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MG_PRIVATE_EXTRA, -1, 0);
    if (v == (u8 *)MAP_FAILED) return NULL;
    if (!read_into(f, aligned, v, size + delta)) {
        munmap(v, size + delta);
        return mg_file_map(f, offset, size, base, mapped);
    }
    mprotect(v, size + delta, PROT_READ);
    views_count(size + delta, 1);
    *base = v;
    *mapped = size + delta;
    return v + delta;
}

void *mg_file_read_view_holed(mg_file *f, u64 offset, size_t size, size_t *hole_lo, size_t *hole_hi, void *bases[2], size_t sizes[2])
{
    const size_t page = (size_t)sysconf(_SC_PAGESIZE);
    const u64 aligned = offset & ~(u64)(page - 1);
    const size_t delta = (size_t)(offset - aligned), whole = size + delta;
    size_t head, tail_at;
    u8 *r;
    if (!f || !size || *hole_lo >= *hole_hi || *hole_hi >= size) return NULL;
    HELD_FIRST();
    if (in_memory(f)) return mg_file_map_holed(f, offset, size, hole_lo, hole_hi, bases, sizes);
    head = (delta + *hole_lo + page - 1) & ~(page - 1);
    tail_at = (delta + *hole_hi) & ~(page - 1);
    if (tail_at <= head || tail_at >= whole) return NULL;
    r = (u8 *)mmap(NULL, whole, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MG_PRIVATE_EXTRA, -1, 0);
    if (r == (u8 *)MAP_FAILED) return NULL;
    if (!read_into(f, aligned, r, head) || !read_into(f, aligned + tail_at, r + tail_at, whole - tail_at)) {
        munmap(r, whole);
        return mg_file_map_holed(f, offset, size, hole_lo, hole_hi, bases, sizes);
    }
    munmap(r + head, tail_at - head);
    mprotect(r, head, PROT_READ);
    mprotect(r + tail_at, whole - tail_at, PROT_READ);
    views_count(head, 1);
    views_count(whole - tail_at, 1);
    bases[0] = r;
    sizes[0] = head;
    bases[1] = r + tail_at;
    sizes[1] = whole - tail_at;
    *hole_lo = head - delta;
    *hole_hi = tail_at - delta;
    return r + delta;
}
#else
void *mg_file_read_view(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped) { return mg_file_map(f, offset, size, base, mapped); }
void *mg_file_read_view_holed(mg_file *f, u64 offset, size_t size, size_t *hole_lo, size_t *hole_hi, void *bases[2], size_t sizes[2])
{
    return mg_file_map_holed(f, offset, size, hole_lo, hole_hi, bases, sizes);
}
#endif

void *mg_file_map_code(const char *path, size_t *size)
{
    struct stat st;
    void *v;
    int fd = path ? open(path, O_RDONLY | O_CLOEXEC) : -1;
    if (fd < 0) return NULL;
    if (fstat(fd, &st) || st.st_size <= 0 || (u64)st.st_size > 0x7FFFFFFFu) {
        close(fd);
        return NULL;
    }
    v = mmap(NULL, (size_t)st.st_size, PROT_READ | PROT_EXEC, MAP_PRIVATE | MG_PRIVATE_EXTRA, fd, 0);
    close(fd);
    if (v == MAP_FAILED) return NULL;
    views_count((size_t)st.st_size, 1);
    *size = (size_t)st.st_size;
    return v;
}

static int err_of(int e)
{
    switch (e) {
    case 0: return MG_E_OK;
    case ENOENT: return MG_E_NOENT;
    case EACCES: case EPERM: case EROFS: return MG_E_ACCESS;
    case EEXIST: return MG_E_EXIST;
    case ENOTDIR: return MG_E_NOTDIR;
    case EISDIR: return MG_E_ISDIR;
    case ENOSPC: return MG_E_NOSPC;
    case EINVAL: return MG_E_INVAL;
    case ENOTEMPTY: return MG_E_NOTEMPTY;
    case EBUSY: return MG_E_BUSY;
    case EXDEV: return MG_E_XDEV;
    default: {
        /* (What has no name of its own here is said: an app that is told of an I/O error tells no more.) */
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) <= 20) mg_warn("host: a file's call failed with errno %d (%s), an I/O error to the app", e, strerror(e));
        return MG_E_IO;
    }
    }
}
#define SET_ERR() do { if (err) *err = err_of(errno); } while (0)

/* A foreign path's descriptor (mg_host.h: its owner hands over the descriptor plus one); -1 with *err set. */
static int foreign_fd(const char *path, int flags, int kind, int *err)
{
    void *h = mg_foreign_open(path, flags, kind, err);
    return h ? (int)(intptr_t)h - 1 : -1;
}

/* (Files by handle are Windows' alone: an app container's picked files.) */
bool mg_file_by_handle(const char *path, void *(*open)(void *user), void *user)
{
    (void)path; (void)open; (void)user;
    return false;
}

#if defined(__QNXNTO__)
/*
 * The Android root's files kept in memory between the runs of apps (mg_ram_files_root).
 *
 * Every app's start reads the same files of the root: the framework's DEX files, ART's boot image and the code compiled of the
 * framework, libcore's libraries. On BlackBerry 10 that is most of the start. A page of a file's view comes in by itself, at
 * 0.1 to 0.6 ms, whether the file system has it or not; a file read whole comes from the flash at 16 to 40 MB a second, for the
 * file cache keeps nothing of this size long. The boot image's 20 MB of code: 1.3 to 3 s by its view, 1.25 s read, and 30 ms
 * as a view of shared memory, 90 ms copied from there (the Leap, probe/viewbench.c, 2026-12-26).
 *
 * So a run that found files of the root not in memory copies them there some time after its start, on a thread of its own below
 * the others: each a shared memory object, "/megler-files-2-<n>", which is there until the phone restarts, and an index of
 * them, "/megler-files-2", with each one's path and what a stat says of it. A later run that opens such a file to read it, or maps
 * it, is given the object in its place (mg_raw_file_open, mg_map_open, mg_section_of_file), and a stat's answer from the index: a stat
 * is 0.5 to 3 ms there, a hundred of them in a start. The kernel lets no shared memory be run: code is copied out of it, as every
 * caller does where a file's view may not be run.
 *
 * What is in memory is what the root has as long as its stamp (.megler-stamp, which is written as a root is put there) is the one the
 * index was checked against; under another each file is asked for its size and time first, and the index checked whole by the
 * thread above, which then writes the new stamp in it.
 *
 * As much as the caller says, and only while the phone has 400 MB free besides. And all of it goes as the phone's memory runs short, before the system ends
 * an app for want of it (mg_ram_files_give_back), and is not made again for ten minutes. An app's process is a user
 * of its own to BlackBerry 10, and what they share is the group of the folder the root lies in: that group alone reads the copies
 * and writes the index, as it alone reaches the folder. A copy is its maker's to remove: what is no longer in the index each app
 * removes of its own as it runs next (ram_sweep), or the phone's restart.
 */
#define RAM_NAMES (g_ram_names)
#define RAM_INDEX (g_ram_index)
#define RAM_MOST 400
#define RAM_LARGEST (40u << 20)            /* (not the WebView's library, 69 MB: shown from its file, ld/mg_ld_text.c) */
#define RAM_BESIDES (400ull << 20)
#define RAM_AFTER_NS 20000000000ull
#define RAM_REST_NS 600000000000ull
static char g_ram_names[24] = "megler-files", g_ram_index[32] = "/megler-files-3";    /* (another number for another form of it: those of the other numbers go as this one is made) */
static bool g_ram_by_hand;                 /* a test's: no thread, its turns are asked for (mg_ram_files_test) */
typedef struct ram_entry {
    u32 hash;                              /* its path's */
    volatile u32 made;                     /* its object's number, 0 once another took its place */
    mg_stat st;
    char path[216];
} ram_entry;
typedef struct ram_index {
    volatile i32 version, n;               /* 1 once made; how many entries are whole */
    volatile i32 next;                     /* the next object's number */
    volatile i32 busy;                     /* the process that adds to it now; 0: none */
    volatile u64 stamp;                    /* the root's, that all of it was checked against; 0: none yet */
    volatile u64 short_at;                 /* when the copies were last let go of for want of memory, on the phone's clock since its start; 0: never */
    ram_entry e[RAM_MOST];
} ram_index;
typedef struct ram_file {
    struct ram_file *next;
    u32 made;
    int fd;
    const u8 *base;                        /* NULL: no copy, the file itself, open (lasting_look) */
    mg_stat st;                            /* the file's own */
    char *path;                            /* ... and its path */
    bool given;                            /* its copy given back: base and fd are the file's own now (ram_views_back) */
} ram_file;
static bool in_memory(const mg_file *f) { return f->ram && f->ram->base; }
/* Whether a view of a file leaves a page of it mapped (view_keep), and its size: one that is only read -- an APK, compiled code, a font --, not one in memory. */
static bool view_kept_file(const mg_file *f, u64 *size)
{
    struct stat s;
    if (in_memory(f) || !(f->ram || f->soft)) return false;
    if (f->ram) *size = f->ram->st.size;
    else if (fstat(f->fd, &s) == 0) *size = (u64)s.st_size;
    else return false;
    return true;
}
static void fill_stat(const struct stat *s, mg_stat *st);
static ram_index *volatile g_ram;
static char g_ram_root[512];
static ram_file *g_ram_open;                                      /* those this process has mapped, for as long as it runs */
static char *g_ram_wanted[RAM_MOST];                              /* files of the root this run opened that are not there */
static int g_nram_wanted;
static u64 g_ram_budget, g_ram_stamp;
static gid_t g_ram_group;                                         /* the root's folder's */
static bool g_ram_trusted;                                        /* the index is of the root as it is */
static u32 g_ram_hits;
static u64 g_ram_hit_bytes;
static pthread_mutex_t g_ram_lock = PTHREAD_MUTEX_INITIALIZER;

/*
 * Files of the root that a start opens and reads next to nothing of: the framework's DEX files and the class library's jars, whose DEX code is taken from the .vdex beside
 * their compiled code; what a compile alone reads (framework.facts); Android's own framework, for its Settings alone. 47 MB of 200, of which Play Store's start reads
 * seven pages (by a PC's page cache under qemu, nothing of them in memory before; 2026-12-29).
 */
static bool ram_little(const char *path)
{
    const char *in = path + strlen(g_ram_root), *name = strrchr(path, '/') + 1;
    const size_t n = strlen(name);
    if (strncmp(in, "/framework/", 11)) return false;
    return !strncmp(in, "/framework/art/", 15) || !strncmp(name, "platform-", 9) || !strcmp(name, "framework.facts") ||
           (!strncmp(name, "megler-framework", 16) && n > 4 && !strcmp(name + n - 4, ".dex"));
}

static void ram_want(const char *path)
{
    int i;
    if (ram_little(path)) return;
    pthread_mutex_lock(&g_ram_lock);
    for (i = 0; i < g_nram_wanted && strcmp(g_ram_wanted[i], path); i++) {}
    if (i == g_nram_wanted && i < RAM_MOST) g_ram_wanted[g_nram_wanted++] = strdup(path);
    pthread_mutex_unlock(&g_ram_lock);
}

/* The entry of a path, the newest, or NULL. */
static ram_entry *ram_entry_of(const char *path)
{
    const u32 h = path_hash(path);
    int i;
    for (i = g_ram->n - 1; i >= 0; i--)
        if (g_ram->e[i].hash == h && g_ram->e[i].made && !strcmp(g_ram->e[i].path, path)) return &g_ram->e[i];
    return NULL;
}

/* Whether a path is in the root. */
static bool ram_rooted(const char *path)
{
    static size_t root;
    if (!root) root = strlen(g_ram_root);
    return !strncmp(path, g_ram_root, root) && path[root] == '/';
}

static bool ram_same(const ram_entry *e, const struct stat *s)
{
    return (u64)s->st_size == e->st.size && (i64)s->st_mtime * 1000000000ll == e->st.mtime_ns;
}

/* A stat's answer for a file of the root whose copy is in memory. */
static bool ram_stat(const char *path, mg_stat *st)
{
    const ram_entry *e;
    if (!g_ram_trusted || !ram_rooted(path) || !(e = ram_entry_of(path))) return false;
    *st = e->st;
    return true;
}

/* A file's copy in memory, mapped here; NULL where the path is none of the root's, or has no copy of what the file is now. */
static const ram_file *ram_look(const char *path)
{
    char name[40];
    struct stat s;
    ram_entry *e;
    ram_file *r;
    u32 made;
    if (!g_ram || !ram_rooted(path)) return NULL;
    e = ram_entry_of(path);
    if (!e) {
        ram_want(path);
        return NULL;
    }
    made = e->made;
    if (!g_ram_trusted) {
        if (AGAIN(stat(path, &s)) != 0) return NULL;
        if (!ram_same(e, &s)) {
            ram_want(path);
            return NULL;
        }
    }
    pthread_mutex_lock(&g_ram_lock);
    for (r = g_ram_open; r && r->made != made; r = r->next) {}
    if (!r && made) {
        struct stat o;
        int fd;
        snprintf(name, sizeof(name), "%s-%u", RAM_INDEX, made);
        fd = shm_open(name, O_RDONLY, 0);
        if (fd >= 0 && fstat(fd, &o) == 0 && (u64)o.st_size == e->st.size) {
            void *v = mmap(NULL, (size_t)e->st.size, PROT_READ, MAP_SHARED, fd, 0);
            if (v != MAP_FAILED && (r = (ram_file *)calloc(1, sizeof(*r))) != NULL) {
                fcntl(fd, F_SETFD, FD_CLOEXEC);
                r->made = made;
                r->fd = fd;
                r->base = (const u8 *)v;
                r->st = e->st;
                r->path = strdup(path);
                r->next = g_ram_open;
                g_ram_open = r;
                fd = -1;
            }
        }
        if (fd >= 0) close(fd);
    }
    if (r) g_ram_hits++, g_ram_hit_bytes += r->st.size;
    pthread_mutex_unlock(&g_ram_lock);
    return r;
}

/*
 * A file nobody changes while an app runs (mg_path_lasting: its APKs, the Android root) is open once for all who open it to be read:
 * each has a place of its own in it (ram_at) and reads by offsets. An open is 3 ms to an app on BlackBerry 10, and TikTok
 * Lite's start opened its fifteen APKs eight times each. NULL: opened as any other.
 */
#define LASTING_MOST 96
static const ram_file *lasting_look(const char *path, int *err)
{
    static ram_file *all;
    static int n;
    ram_file *r;
    struct stat s;
    int fd;
    *err = MG_E_OK;
    if (!stat_lasts(path)) return NULL;
    pthread_mutex_lock(&g_ram_lock);
    for (r = all; r && strcmp(r->path, path) != 0; r = r->next) {}
    pthread_mutex_unlock(&g_ram_lock);
    if (r || n >= LASTING_MOST) return r;
    fd = AGAIN(open(path, O_RDONLY | O_CLOEXEC));
    if (fd < 0) {
        *err = err_of(errno);
        return NULL;
    }
    if (fstat(fd, &s) != 0 || S_ISDIR(s.st_mode)) {
        close(fd);
        *err = MG_E_ISDIR;
        return NULL;
    }
    /* (Another thread's open of it meanwhile: one of the two is kept twice, to no harm.) */
    r = (ram_file *)calloc(1, sizeof(*r));
    r->fd = fd;
    r->path = strdup(path);
    fill_stat(&s, &r->st);
    pthread_mutex_lock(&g_ram_lock);
    r->next = all;
    all = r;
    n++;
    pthread_mutex_unlock(&g_ram_lock);
    return r;
}

/* For mg_section_of_file: a descriptor of a file's copy; -1 where it has none, -2 where it has one and is to be run. */
static int ram_section(const char *path, bool exec, u64 *size)
{
    const ram_file *r = ram_look(path);
    if (!r) return -1;
    if (exec) return -2;
    *size = r->st.size;
    return dup(r->fd);
}

static void ram_unlink(u32 made)
{
    char name[48];
    snprintf(name, sizeof(name), "%s-%u", RAM_INDEX, made);
    shm_unlink(name);
}

/* The memory the phone has free: /proc's size, on QNX. */
static u64 ram_free(void)
{
    struct stat s;
    return stat("/proc", &s) == 0 ? (u64)s.st_size : 0;
}

/* Whether memory given out as a map of a file is such a copy's, which stays mapped. */
static bool ram_has(const void *p)
{
    const ram_file *r;
    pthread_mutex_lock(&g_ram_lock);
    for (r = g_ram_open; r && r->base != p; r = r->next) {}
    pthread_mutex_unlock(&g_ram_lock);
    return r != NULL;
}

/* One file's copy made and put into the index, which this process has (busy). False where it is not worth going on. */
static bool ram_keep(const char *path, u64 *total)
{
    enum { PIECE = 256 * 1024 };
    char name[48];
    struct stat s;
    ram_entry *was = ram_entry_of(path), *e;
    const u32 made = (u32)__atomic_add_fetch(&g_ram->next, 1, __ATOMIC_SEQ_CST);
    u8 *v = NULL;
    size_t at = 0;
    int fd, in;
    if (strlen(path) >= sizeof(e->path) || AGAIN(stat(path, &s)) != 0 || !S_ISREG(s.st_mode) || s.st_size <= 0) return true;
    if ((was && ram_same(was, &s)) || s.st_size > RAM_LARGEST) return true;
    if (g_ram->n >= RAM_MOST) return false;
    if (*total + (u64)s.st_size > g_ram_budget || ram_free() < (u64)s.st_size + RAM_BESIDES) return true;
    in = open(path, O_RDONLY | O_CLOEXEC);
    if (in < 0) return true;
    snprintf(name, sizeof(name), "%s-%u", RAM_INDEX, made);
    fd = shm_open(name, O_RDWR | O_CREAT | O_EXCL, 0600);
    if (fd >= 0 && ftruncate(fd, s.st_size) == 0) v = (u8 *)mmap(NULL, (size_t)s.st_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (fd >= 0 && v && v != (u8 *)MAP_FAILED) {
        while (at < (size_t)s.st_size) {
            const size_t left = (size_t)s.st_size - at;
            ssize_t r;
            touch_new(v + at, left < PIECE ? left : PIECE);
            r = AGAIN(read(in, v + at, left < PIECE ? left : PIECE));
            if (r <= 0) break;
            at += (size_t)r;
        }
        munmap(v, (size_t)s.st_size);
    }
    close(in);
    if (fd >= 0) {
        if (fchown(fd, (uid_t)-1, g_ram_group) != 0 || fchmod(fd, 0640) != 0) at = 0;
        close(fd);
    }
    if (at != (size_t)s.st_size) {
        shm_unlink(name);
        return fd >= 0;
    }
    e = &g_ram->e[g_ram->n];
    e->hash = path_hash(path);
    fill_stat(&s, &e->st);
    snprintf(e->path, sizeof(e->path), "%s", path);
    __atomic_store_n(&e->made, made, __ATOMIC_SEQ_CST);
    __atomic_add_fetch(&g_ram->n, 1, __ATOMIC_SEQ_CST);
    *total += e->st.size;
    if (was) {
        /* (What an earlier Megler's root had by that path: who has it mapped keeps it.) */
        const u32 old = was->made;
        *total -= was->st.size;
        was->made = 0;
        ram_unlink(old);
    }
    return true;
}

/* This user's copies that the index has no longer, removed. (By the process that has the index: another's in the making is not in it yet.) */
static void ram_sweep(void)
{
    const char *const prefix = RAM_INDEX + 1;      /* (its slash is none of the file's name) */
    const size_t n = strlen(prefix);
    DIR *d = opendir("/dev/shmem");
    struct dirent *e;
    int i;
    while (d && (e = readdir(d)) != NULL) {
        unsigned long made;
        if (strncmp(e->d_name, prefix, n) || e->d_name[n] != '-') continue;
        made = strtoul(e->d_name + n + 1, NULL, 10);
        for (i = 0; i < g_ram->n && g_ram->e[i].made != made; i++) {}
        if (made && i == g_ram->n) ram_unlink((u32)made);
    }
    if (d) closedir(d);
}

/* The copies of files that are not in the root any more as they were, let go of (all: every one), and the index's stamp the root's as it is now. */
static void ram_check(bool all)
{
    struct stat s;
    int i, gone = 0;
    for (i = 0; i < g_ram->n; i++) {
        ram_entry *e = &g_ram->e[i];
        const u32 made = e->made;
        if (!made || (!all && AGAIN(stat(e->path, &s)) == 0 && ram_same(e, &s))) continue;
        e->made = 0;
        ram_unlink(made);
        gone++;
    }
    if (!all) g_ram->stamp = g_ram_stamp;
    if (gone) mg_info("host: %d of the Android root's files in memory let go of: %s", gone, all ? "the phone's memory runs short" : "the root has others by their names");
}

/*
 * The views this process has of copies in memory made views of the files themselves, each at its place, and the copies' descriptors the files': whoever reads there or by them
 * meanwhile finds the same bytes and never none (probe/backtofile.c: 100 times over, two threads reading), and what a copy held is the phone's again once every process has
 * done so or ended. What was a private view and has been written since is no longer in the list and keeps its copy, as ART's image of Google Play services does; so does a
 * file that is another now than was copied. What the process has mapped where, and what each page of it allows, the system says.
 */
static void ram_views_back(void)
{
    const u64 start = mg_time_monotonic_ns(), before = ram_free();
    procfs_mapinfo *maps = NULL;
    ram_file *r;
    ram_view *v;
    int as, n = 0, room = 0, i, given = 0, kept = 0, views = 0;
    u64 bytes = 0;
    bool any = false;
    pthread_mutex_lock(&g_ram_lock);
    for (r = g_ram_open; r; r = r->next) if (!r->given) any = true;
    as = any ? open("/proc/self/as", O_RDONLY | O_CLOEXEC) : -1;
    /* (The room for the answer is made before the lock: an allocation may give back or take addresses.) */
    if (as >= 0 && devctl(as, DCMD_PROC_MAPINFO, NULL, 0, &n) == EOK && n > 0) {
        room = n + 256;
        maps = (procfs_mapinfo *)malloc((size_t)room * sizeof(*maps));
    }
    if (!maps) {
        if (as >= 0) close(as);
        pthread_mutex_unlock(&g_ram_lock);
        return;
    }
    pthread_mutex_lock(&g_ram_views_lock);
    if (devctl(as, DCMD_PROC_MAPINFO, maps, (size_t)room * sizeof(*maps), &n) != EOK) n = 0;
    close(as);
    if (n > room) n = room;
    for (r = g_ram_open; r && n > 0; r = r->next) {
        struct stat s, o;
        int fd;
        bool left = false;
        if (r->given || !r->path) continue;
        fd = open(r->path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        if (fstat(fd, &s) != 0 || fstat(r->fd, &o) != 0 || (u64)s.st_size != r->st.size || (i64)s.st_mtime * 1000000000ll != r->st.mtime_ns ||
            mmap((void *)r->base, (size_t)r->st.size, PROT_READ, MAP_SHARED | MAP_FIXED, fd, 0) != (void *)r->base) {
            close(fd);
            r->given = true;       /* (not asked again: the root is another one) */
            kept++;
            continue;
        }
        for (i = 0; i < n; i++) {
            const mg_addr at = (mg_addr)maps[i].vaddr;
            const size_t size = (size_t)maps[i].size;
            const int prot = (maps[i].flags & PROT_READ ? PROT_READ : 0) | (maps[i].flags & PROT_EXEC ? PROT_EXEC : 0);
            if (maps[i].ino != o.st_ino || maps[i].dev != o.st_dev || at == (mg_addr)r->base) continue;
            for (v = g_ram_views; v && !(v->of == r && (mg_addr)v->at <= at && at + size <= (mg_addr)v->at + v->size); v = v->next) {}
            if (!v || (maps[i].flags & PROT_WRITE) ||
                mmap((void *)at, size, prot, ((maps[i].flags & MAP_TYPE) == MAP_SHARED ? MAP_SHARED : MAP_PRIVATE | MG_PRIVATE_EXTRA) | MAP_FIXED, fd, (off_t)maps[i].offset) !=
                    (void *)at) left = true;
            else views++;
        }
        dup2(fd, r->fd);
        fcntl(r->fd, F_SETFD, FD_CLOEXEC);
        close(fd);
        r->given = true;
        if (left) kept++;
        else {
            given++;
            bytes += r->st.size;
        }
    }
    pthread_mutex_unlock(&g_ram_views_lock);
    pthread_mutex_unlock(&g_ram_lock);
    free(maps);
    mg_info("host: %d of the Android root's files in memory shown to this process from the files themselves now, %u MB, %d more views of them too; %d kept (written into, or others by "
            "their names); in %u ms, the phone's free memory %u MB before and %u after", given, (unsigned)(bytes >> 20), views, kept, (unsigned)((mg_time_monotonic_ns() - start) / 1000000u),
            (unsigned)(before >> 20), (unsigned)(ram_free() >> 20));
}

/* The index is this process's to write now: not another's that lives. */
static bool ram_busy(void)
{
    const i32 me = (i32)getpid(), other = mg_atomic_cas(&g_ram->busy, 0, me);
    /* (One that ended meanwhile has left its word there.) */
    return !other || other == me || (kill(other, 0) != 0 && errno == ESRCH && mg_atomic_cas(&g_ram->busy, other, me) == other);
}

void mg_ram_files_give_back(bool views)
{
    int i;
    if (!g_ram) return;
    for (i = 0; i < g_ram->n && !g_ram->e[i].made; i++) {}
    if (i < g_ram->n && ram_busy()) {
        ram_check(true);
        g_ram->short_at = mg_time_monotonic_ns();
        mg_atomic_xchg(&g_ram->busy, 0);
    }
    if (views) ram_views_back();
}

/*
 * A file's code shown from the file. BlackBerry 10 runs a file's pages and no shared memory's, and a file's pages come into memory one by one as a view of it is touched:
 * 6 us for one that is there, 100 to 600 for one that is not. They stay there when a process that has them mapped ends (and go with the last munmap of a view:
 * probe/resident.c). So where they are there, a view is all it takes: the 23 MB of ART's own code were copied at each app's start, 190 to 225 ms of a
 * processor beside the app's own, and were each app's own memory. A few of them are looked at, and the time each took says which it is.
 */
#define CODE_LOOKS 24
static bool view_there(const void *at, size_t size)
{
    const u64 slow_after = SYSPAGE_ENTRY(qtime)->cycles_per_sec / 11000;     /* 90 us */
    const size_t pages = size / MG_PAGE;
    volatile u8 sum = 0;
    int k, slow = 0;
    for (k = 0; pages && k < CODE_LOOKS && slow <= CODE_LOOKS / 6; k++) {
        const u64 t0 = ClockCycles();
        sum += ((const volatile u8 *)at)[(pages * (size_t)k / CODE_LOOKS + (size_t)k % 7) % pages * MG_PAGE];
        if (ClockCycles() - t0 > slow_after) slow++;
    }
    return slow <= CODE_LOOKS / 6;
}

/* Every page of a view looked at in turn. */
static void view_bring(const void *at, size_t size)
{
    volatile u8 sum = 0;
    size_t i;
    for (i = 0; i < size; i += MG_PAGE) sum += ((const volatile u8 *)at)[i];
}

bool mg_file_code_shown(const char *path, u64 offset, size_t size, void *at)
{
    int fd;
    void *v;
    if (size / MG_PAGE < CODE_LOOKS || (offset & (MG_PAGE - 1))) return false;
    fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    RAM_OWN_GOES(at, size);
    v = mmap(at, size, PROT_READ | PROT_EXEC, MAP_PRIVATE | MG_PRIVATE_EXTRA | MAP_FIXED, fd, (off_t)offset);
    close(fd);
    if (v == at && view_there(at, size)) return true;
    /* (The few pages just read go with it: they are not many. A view that could not be made may have taken what was there away.) */
    mmap(at, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA | MAP_FIXED, -1, 0);
    return false;
}

#define CODE_KEPT 24
static struct { char *path; u64 offset; size_t size; } g_code[CODE_KEPT];
static volatile i32 g_ncode;

void mg_file_code_keep(const char *path, u64 offset, size_t size)
{
    pthread_mutex_lock(&g_ram_lock);
    if (g_ncode < CODE_KEPT) {
        g_code[g_ncode].path = mg_strdup(path);
        g_code[g_ncode].offset = offset;
        g_code[g_ncode].size = size;
        __sync_synchronize();
        g_ncode++;
    }
    pthread_mutex_unlock(&g_ram_lock);
}

/* What was asked for so: each page of a view looked at, and the view left as it is, for its pages to stay once this process has ended. */
static void code_bring(void)
{
    const u64 start = mg_time_monotonic_ns();
    size_t all = 0;
    int i;
    for (i = 0; i < g_ncode; i++) {
        void *v;
        int fd;
        if (!g_code[i].path || ram_free() < (u64)g_code[i].size + (300ull << 20)) continue;
        fd = open(g_code[i].path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        v = mmap(NULL, g_code[i].size, PROT_READ | PROT_EXEC, MAP_PRIVATE | MG_PRIVATE_EXTRA, fd, (off_t)g_code[i].offset);
        close(fd);
        if (v == MAP_FAILED) continue;
        view_bring(v, g_code[i].size);
        all += g_code[i].size;
        free(g_code[i].path);
        g_code[i].path = NULL;
    }
    if (all) mg_info("host: %u KB of the Android root's code brought into memory for the next apps' starts, in %u ms", (unsigned)(all >> 10), (unsigned)((mg_time_monotonic_ns() - start) / 1000000u));
}

/*
 * A file that is not in memory yet, brought there in turn: through a view, a page after the other, 36 MB come in 0.85 s (43 MB a second; read(2) gives 25); met here and there, as
 * code and classes are, each page is 0.56 ms (probe/coldfile.c). The first start of an app after its compile, its code and its image in nobody's memory, was so 5.7 s
 * to Play Store's first frame, not 2.4. The view stays until what is to use the file has one of its own, for the pages go with the last.
 */
#define BRING_MOST 8
static struct { char *path; void *view; u64 offset, part; size_t size; } g_bring[BRING_MOST];
static volatile i32 g_nbring, g_bringing;

static void bring_one(int i)
{
    const u64 start = mg_time_monotonic_ns();
    struct stat s;
    const int fd = open(g_bring[i].path, O_RDONLY | O_CLOEXEC);
    const u64 from = g_bring[i].offset & ~(u64)(MG_PAGE - 1);
    void *v = MAP_FAILED;
    size_t size = 0;
    if (fd >= 0 && fstat(fd, &s) == 0 && (u64)s.st_size > from) {
        size = (size_t)((u64)s.st_size - from);
        if (g_bring[i].part && g_bring[i].part + (g_bring[i].offset - from) < size) size = (size_t)(g_bring[i].part + (g_bring[i].offset - from));
        if (size >= CODE_LOOKS * MG_PAGE) v = mmap(NULL, size, PROT_READ, MAP_PRIVATE | MG_PRIVATE_EXTRA, fd, (off_t)from);
    }
    if (fd >= 0) close(fd);
    if (v == MAP_FAILED) return;
    g_bring[i].view = v;
    g_bring[i].size = size;
    if (view_there(v, size)) return;
    view_bring(v, size);
    mg_info("host: %s, %u of its %u KB, from %u on, were not in memory: brought there in %u ms", strrchr(g_bring[i].path, '/') + 1, (unsigned)(size >> 10), (unsigned)(s.st_size >> 10),
            (unsigned)(from >> 10), (unsigned)((mg_time_monotonic_ns() - start) / 1000000u));
}

static MG_HOSTCB void bring_main(void *arg)
{
    int i;
    (void)arg;
    for (i = 0; i < g_nbring; i++) bring_one(i);
    mg_sleep_ns(15000000000ull);
    for (i = 0; i < g_nbring; i++) if (g_bring[i].view) munmap(g_bring[i].view, g_bring[i].size);
}

bool mg_flag(const char *name);           /* (mg_core.h) */
void mg_flags_each(const char *prefix, void (*fn)(const char *rest, void *user), void *user);

void mg_file_bring(const char *path, u64 offset, u64 size, bool wait)
{
    mg_thread *t;
    int i;
    if (mg_flag("no-files-ahead")) return;
    pthread_mutex_lock(&g_ram_lock);
    i = g_nbring;
    if (i < BRING_MOST) {
        g_bring[i].path = mg_strdup(path);
        g_bring[i].offset = offset;
        g_bring[i].part = size;
        __sync_synchronize();
        g_nbring++;
    }
    pthread_mutex_unlock(&g_ram_lock);
    if (i >= BRING_MOST) return;
    if (wait) bring_one(i);
    else if (!mg_atomic_xchg(&g_bringing, 1) && (t = mg_thread_start(bring_main, NULL, 64 * 1024, "files ahead")) != NULL) mg_thread_detach(t);
}

/*
 * (At the app's own priority, not below every thread of its: a page brought in is had with the process' addresses in hand, and one that waits for a processor with them keeps
 * every mapping made and unmade meanwhile waiting -- 8.6 MB of code took 24 s beside Play Store's start, and a mapping up to half a second. So it is over in one, and what else
 * the process asks of its memory takes half as long meanwhile: probe/lowfault.c.)
 */
static MG_HOSTCB void ram_main(void *arg)
{
    int turn;
    (void)arg;
    for (turn = 0; turn < 3; turn++) {
        u64 total = 0, start, before;
        int i, n, had;
        if (!g_ram_by_hand) {
            mg_sleep_ns(turn ? 60000000000ull : RAM_AFTER_NS);
            code_bring();
        } else if (turn) return;
        if (!ram_busy()) continue;
        start = mg_time_monotonic_ns();
        if (ram_free() < 150ull << 20) {
            g_ram->short_at = start;
            ram_check(true);
            mg_atomic_xchg(&g_ram->busy, 0);
            return;
        }
        if (g_ram->stamp != g_ram_stamp) ram_check(false);
        if (!turn) ram_sweep();
        if (g_ram->short_at && start - g_ram->short_at < RAM_REST_NS) {
            mg_atomic_xchg(&g_ram->busy, 0);
            continue;
        }
        for (i = 0; i < g_ram->n; i++) if (g_ram->e[i].made) total += g_ram->e[i].st.size;
        before = total;
        pthread_mutex_lock(&g_ram_lock);
        n = g_nram_wanted;
        pthread_mutex_unlock(&g_ram_lock);
        had = g_ram->n;
        for (i = 0; i < n; i++) if (!ram_keep(g_ram_wanted[i], &total)) break;
        mg_atomic_xchg(&g_ram->busy, 0);
        if (g_ram->n != had)
            mg_info("host: %d of the Android root's files put into memory for the next apps' starts, %u MB in %u ms; %u MB there in all", (int)(g_ram->n - had),
                    (unsigned)((total - before) >> 20), (unsigned)((mg_time_monotonic_ns() - start) / 1000000u), (unsigned)(total >> 20));
    }
}

void mg_ram_files_root(const char *root, u32 most_mb)
{
    struct stat s;
    ram_index *x;
    mg_thread *t;
    char stamp[600];
    int fd;
    if (g_ram || !root || !root[0] || !most_mb || strlen(root) >= sizeof(g_ram_root)) return;
    g_ram_budget = (u64)most_mb << 20;
    snprintf(stamp, sizeof(stamp), "%s/.megler-stamp", root);
    if (AGAIN(stat(stamp, &s)) == 0)
        g_ram_stamp = ((((u64)s.st_mtime * 1099511628211ull ^ (u64)s.st_ino) * 1099511628211ull ^ (u64)s.st_size) * 1099511628211ull ^ path_hash(root)) | 1;
    if (AGAIN(stat(root, &s)) != 0) return;
    g_ram_group = s.st_gid;
    fd = shm_open(RAM_INDEX, O_RDWR, 0);
    if (fd < 0 && errno == ENOENT && (fd = shm_open(RAM_INDEX, O_RDWR | O_CREAT | O_EXCL, 0600)) >= 0 &&
        (ftruncate(fd, sizeof(ram_index)) != 0 || fchown(fd, (uid_t)-1, g_ram_group) != 0 || fchmod(fd, 0660) != 0)) {
        const int e = errno;
        close(fd);
        shm_unlink(RAM_INDEX);
        fd = -1;
        errno = e;
    }
    if (fd < 0) {
        mg_info("host: no memory shared between apps for the Android root's files (%s): each start reads them", strerror(errno));
        return;
    }
    if (fstat(fd, &s) != 0 || (size_t)s.st_size < sizeof(ram_index)) {
        close(fd);
        return;
    }
    x = (ram_index *)mmap(NULL, sizeof(ram_index), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    close(fd);
    if (x == (ram_index *)MAP_FAILED) return;
    if (!mg_atomic_cas(&x->version, 0, 1)) {
        /* (Made now: what another Megler's index of another form has in memory goes.) */
        DIR *d = opendir("/dev/shmem");
        struct dirent *e;
        while (d && (e = readdir(d)) != NULL) {
            char name[300];
            if (strncmp(e->d_name, RAM_NAMES, strlen(RAM_NAMES)) || !strncmp(e->d_name, RAM_INDEX + 1, strlen(RAM_INDEX) - 1)) continue;
            snprintf(name, sizeof(name), "/%s", e->d_name);
            shm_unlink(name);
        }
        if (d) closedir(d);
    }
    if (x->n < 0 || x->n > RAM_MOST) {
        munmap(x, sizeof(ram_index));
        return;
    }
    snprintf(g_ram_root, sizeof(g_ram_root), "%s", root);
    g_ram_trusted = g_ram_stamp && x->stamp == g_ram_stamp;
    g_ram = x;
    g_ram_on = true;
    t = g_ram_by_hand ? NULL : mg_thread_start(ram_main, NULL, 64 * 1024, "files kept");
    if (t) mg_thread_detach(t);
}

/* Tests (mg_host.h). */
int mg_ram_files_test(int what)
{
    int n = 0, i;
    if (what == 0) {
        if (g_ram) return -1;
        snprintf(g_ram_names, sizeof(g_ram_names), "megler-tried");
        snprintf(g_ram_index, sizeof(g_ram_index), "/megler-tried-%d", (int)getpid());
        g_ram_by_hand = true;
    } else if (what == 1 && g_ram_by_hand && g_ram) {
        g_ram->short_at = 0;
        ram_main(NULL);
    } else if (what == 3 && g_ram_by_hand && g_ram) {
        ram_check(true);
        shm_unlink(RAM_INDEX);
        g_ram_on = false;
        g_ram = NULL;
    }
    for (i = 0; g_ram && i < g_ram->n; i++) if (g_ram->e[i].made) n++;
    return n;
}

void mg_ram_files_counts(u32 *files, u64 *bytes)
{
    *files = g_ram_hits;
    *bytes = g_ram_hit_bytes;
}
#endif

mg_file *mg_raw_file_open(const char *path, int flags, int *err)
{
    int o = 0, fd;
    mg_file *f;
    HELD_PATH(path);
#if defined(__QNXNTO__)
    if (!(flags & (MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC | MG_O_APPEND)) && !mg_path_is_foreign(path)) {
        const ram_file *r = g_ram ? ram_look(path) : NULL;
        if (!r) {
            int why = mg_known_open(path);
            if (why == MG_E_OK) r = lasting_look(path, &why);
            if (why != MG_E_OK) {
                if (err) *err = why;
                return NULL;
            }
        }
        if (r) {
            /* (The copy's descriptor is every open one's of it: mg_file_close leaves it.) */
            f = (mg_file *)mg_alloc(sizeof(*f));
            memset(f, 0, sizeof(*f));
            f->fd = r->fd;
            f->ram = r;
            f->id = r->st.id;
            pthread_mutex_init(&f->place_lock, NULL);
            f->copy = g_copies;
            if (err) *err = MG_E_OK;
            return f;
        }
    }
    u32 ticket = 0;
    bool regular = false, heard = false, ided = false, cut = false;
    u64 id = 0, was = 0;
    dev_t dev = 0;
    ino_t ino = 0;
    /* (What the file is, of a folder known by heart: the open need not ask it again. An empty one may be a pipe.) */
    if (!mg_path_is_foreign(path) && !(flags & (MG_O_CREATE | MG_O_TRUNC))) {
        mg_stat st;
        heard = mg_known_here(path, &st, &ticket) && !st.is_dir && st.size && st.id;
        if (heard) id = st.id, ino = (ino_t)st.id;
    }
    if (!mg_path_is_foreign(path)) {
        const int known = (flags & MG_O_WRITE) && !(flags & MG_O_CREATE) ? mg_known_open(path) : MG_E_OK;      /* (to be read: asked above) */
        if (known != MG_E_OK) {
            if (err) *err = known;
            return NULL;
        }
        if (!heard) ticket = mg_known_ticket(path);
    }
#endif
    if (mg_path_is_foreign(path)) {
        fd = foreign_fd(path, flags, MG_FOREIGN_FILE, err);
        if (fd < 0) return NULL;
    } else {
        if ((flags & MG_O_READ) && (flags & MG_O_WRITE)) o = O_RDWR;
        else if (flags & MG_O_WRITE) o = O_WRONLY;
        else o = O_RDONLY;
        if (flags & MG_O_CREATE) o |= O_CREAT;
#if defined(__QNXNTO__)
        cut = (flags & MG_O_TRUNC) && (flags & MG_O_WRITE) && !(flags & MG_O_APPEND) && !strncmp(path, "/accounts/", 10);
        if ((flags & MG_O_TRUNC) && !cut) o |= O_TRUNC;
#else
        if (flags & MG_O_TRUNC) o |= O_TRUNC;
#endif
        if (flags & MG_O_APPEND) o |= O_APPEND;
        if (flags & MG_O_EXCL) o |= O_EXCL;
        fd = AGAIN(open(path, o | O_CLOEXEC, 0666));
        if (fd < 0) {
            SET_ERR();
#if defined(__QNXNTO__)
            mg_known_refused(path, err_of(errno), ticket);
#endif
            return NULL;
        }
    }
#if defined(__QNXNTO__)
    if (heard && mg_known_ticket(path) != ticket) heard = false;       /* (changed meanwhile: asked after all) */
    if (heard) regular = true;
    else
#endif
    {
        struct stat st;
        const bool said = fstat(fd, &st) == 0;
        if (said && S_ISDIR(st.st_mode)) {
            close(fd);
            if (err) *err = MG_E_ISDIR;
            return NULL;
        }
#if defined(__QNXNTO__)
        if (cut && (!said || !S_ISREG(st.st_mode))) {
            ftruncate(fd, 0);
            cut = false;
        }
        if (cut) {
            /* (What another opened by another name has written goes in before it is cut.) */
            if (HELD_ID((u64)st.st_ino)) fstat(fd, &st);
            was = (u64)st.st_size;
            cut = was > 0;
            st.st_size = 0;                    /* (what it is to everybody who asks from here on) */
        }
        if (said) {
            regular = S_ISREG(st.st_mode);
            id = (u64)st.st_ino;
            dev = st.st_dev;
            ino = st.st_ino;
            ided = true;
        }
        if (said && !mg_path_is_foreign(path)) {
            mg_stat now;
            memset(&now, 0, sizeof(now));
            fill_stat(&st, &now);
            mg_known_is(path, &now, flags, ticket);
        }
#endif
    }
    f = (mg_file *)mg_alloc(sizeof(*f));
    memset(f, 0, sizeof(*f));
    f->fd = fd;
#if defined(__QNXNTO__)
    pthread_mutex_init(&f->place_lock, NULL);
    f->copy = g_copies;
    f->id = id;
    f->soft = regular && !(flags & (MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC | MG_O_APPEND)) && !strncmp(path, "/accounts/", 10);
    f->own = regular && (flags & MG_O_WRITE) && !(flags & MG_O_APPEND) && !strncmp(path, "/accounts/", 10);
    f->fresh = f->own && (flags & (MG_O_CREATE | MG_O_TRUNC));
    f->snapped = regular && !strncmp(path, "/accounts/1000/", 15) && strncmp(path + 15, "removable/", 10) != 0;
    f->dev = dev;
    f->ino = ino;
    f->ided = ided;
    if (flags & MG_O_TRUNC) mg_known_written(id);
    if (flags & (MG_O_CREATE | MG_O_TRUNC)) stat_changed(path);
    if (flags & MG_O_WRITE) {
        f->written = strdup(path);
        pthread_mutex_lock(&g_written_lock);
        f->next = g_written;
        f->at = &g_written;
        if (f->next) f->next->at = &f->next;
        g_written = f;
        pthread_mutex_unlock(&g_written_lock);
        stat_forget(path);
    }
    if (cut) {
        f->cut_from = was;
        f->held_ns = mg_time_monotonic_ns();
        f->cut = true;
        held_begins();
        written(f);
    } else HELD_ID(id);                        /* (another name of a file that somebody writes) */
#endif
    if (err) *err = MG_E_OK;
    return f;
}

static void locks_close(mg_file *f);

/* A file's bytes or its length were changed through this handle: what was kept of its path is of before. */
static void written(mg_file *f)
{
#if defined(__QNXNTO__)
    pthread_mutex_lock(&g_written_lock);           /* (its path may change under a rename: written_moved) */
    f->dirty = true;
    mg_known_written(f->id);
    stat_forget(f->written);
    mg_known_ask(f->written);
    pthread_mutex_unlock(&g_written_lock);
#else
    (void)f;
#endif
}

#if defined(__QNXNTO__)
/* A path is another now: so is that of each file open for writing by it, or in it. */
static void written_moved(const char *from, const char *to)
{
    const size_t n = strlen(from);
    mg_file *f;
    pthread_mutex_lock(&g_written_lock);
    for (f = g_written; f; f = f->next) {
        if (strncmp(f->written, from, n) != 0 || (f->written[n] && f->written[n] != '/')) continue;
        {
            char *now = mg_sprintf("%s%s", to, f->written + n);
            free(f->written);
            f->written = now;
        }
    }
    pthread_mutex_unlock(&g_written_lock);
}
#endif

void mg_file_close(mg_file *f)
{
    if (!f) return;
#if defined(__QNXNTO__)
    if (f->held || f->cut) {
        place_take(f);
        if (HOLDS(f)) held_out(f);
        pthread_mutex_unlock(&f->place_lock);
        free(f->held);
    }
    ahead_gone(&f->ahead);
    if (f->ram) {
        free(f);
        return;
    }
#endif
#if defined(__QNXNTO__)
    /* (What the file is now that it is written: its descriptor says it in a tenth of what its path takes.) */
    mg_stat now;
    u32 ticket = 0;
    bool said = false;
    memset(&now, 0, sizeof(now));
    if (f->written) {
        pthread_mutex_lock(&g_written_lock);
        *f->at = f->next;
        if (f->next) f->next->at = f->at;
        pthread_mutex_unlock(&g_written_lock);
    }
    if (f->written && f->dirty && mg_known_root(f->written)) {
        struct stat st;
        ticket = mg_known_ticket(f->written);
        said = fstat(f->fd, &st) == 0;
        if (said) fill_stat(&st, &now);
    }
#endif
    locks_close(f);
#if defined(__QNXNTO__)
    if (f->written) {
        stat_forget(f->written);
        if (said) mg_known_closed(f->written, &now, ticket);
        free(f->written);
    }
#endif
    free(f);
}

/*
 * QNX: a read into watched memory (the collector's watch of written pages, mprotect'ed) that found a page shut again. The
 * pages are opened before the read (BEFORE_SYSTEM_WRITE), but the collector, which runs alongside the app, shuts them anew
 * when it starts looking for the pages written: a read waiting on the disk meanwhile then wrote into a page it could not,
 * and QNX's kernel answers EFAULT where a store of the app's would have faulted and been let through. Play Store's
 * RandomAccessFile.readLong of its counters' files failed so, "read failed: EIO", every few seconds on the BlackBerry Leap.
 * The pages are opened again and the read made again, from where it began (a read's offset has moved by then), 8 times
 * at most.
 */
#if defined(__QNXNTO__)
static bool read_again(void *buf, size_t n, int *tries)
{
    if (errno != EFAULT || !g_nwatched || !watch_overlaps(buf, n) || ++*tries > 8) return false;
    watch_system_write(buf, n);
    return true;
}
#endif

#if defined(__QNXNTO__)
/*
 * Whether a file's place is kept here, and it is read and written by offsets: an lseek asks nobody, and one descriptor may be several's.
 * (Of those open to be written too: Java's RandomAccessFile asks where it is and where the file ends around each of its reads of a few bytes,
 * each a message to the file system, which an app's start has twenty threads wait for. Not of one that adds at the end, wherever that is.)
 */
static bool placed(const mg_file *f) { return f->ram || f->soft || f->own; }

/* The place's lock. A thread of the parent's may have held it as the process was copied (mg_host_fork): the copy has it anew. */
static void place_take(mg_file *f)
{
    if (f->copy != g_copies) {
        pthread_mutex_lock(&g_ram_lock);
        if (f->copy != g_copies) {
            pthread_mutex_init(&f->place_lock, NULL);
            f->copy = g_copies;
        }
        pthread_mutex_unlock(&g_ram_lock);
    }
    pthread_mutex_lock(&f->place_lock);
}

static pthread_mutex_t g_smalls_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_smalls_wake = PTHREAD_COND_INITIALIZER;
static bool g_smalls_thread;
static volatile bool g_smalls_rests;

/* What is held back of f into it, under its place's lock. */
static void held_out(mg_file *f)
{
    u32 at = 0;
    /* (Cut first, unless what it is to have from its beginning is here: that goes over what it had, and it is cut behind it.) */
    if (f->cut && (!f->held_n || f->held_at)) {
        ftruncate(f->fd, 0);
        f->cut = false;
    }
    while (at < f->held_n) {
        ssize_t r;
        do r = pwrite(f->fd, f->held + at, f->held_n - at, (off_t)(f->held_at + at)); while (r < 0 && errno == EINTR);
        if (r <= 0) {
            static volatile i32 said;
            if (mg_atomic_add(&said, 1) <= 5) mg_warn("files: %u bytes written in small pieces did not get into their file (%s): errno %d", (unsigned)(f->held_n - at), f->written ? f->written : "?", errno);
            break;
        }
        at += (u32)r;
    }
    if (f->cut && f->cut_from > at) ftruncate(f->fd, (off_t)at);
    /* (Once more: a piece that a reader brought in while these bytes were here has the count of their write, and not them.) */
    mg_known_written(f->id);
    f->cut = false;
    f->held_n = 0;
    mg_atomic_add(&g_smalls, -1);
}

/* Everybody's, or what has been held for that long. */
static void held_settle(u64 older_than_ns)
{
    const u64 now = older_than_ns ? mg_time_monotonic_ns() : 0;
    mg_file *f;
    pthread_mutex_lock(&g_written_lock);
    for (f = g_written; f; f = f->next) {
        if (!HOLDS(f)) continue;
        place_take(f);
        if (HOLDS(f) && (!older_than_ns || now - f->held_ns >= older_than_ns)) held_out(f);
        pthread_mutex_unlock(&f->place_lock);
    }
    pthread_mutex_unlock(&g_written_lock);
}

/* What is held of one file, by its path or by its number. Whether there was any. */
static bool held_settle_of(const char *path, u64 id)
{
    bool any = false;
    mg_file *f;
    pthread_mutex_lock(&g_written_lock);
    for (f = g_written; f; f = f->next) {
        if (!HOLDS(f) || (path ? strcmp(f->written, path) != 0 : f->id != id)) continue;
        place_take(f);
        if (HOLDS(f)) {
            held_out(f);
            any = true;
        }
        pthread_mutex_unlock(&f->place_lock);
    }
    pthread_mutex_unlock(&g_written_lock);
    return any;
}

static MG_HOSTCB void held_main(void *arg)
{
    (void)arg;
    for (;;) {
        pthread_mutex_lock(&g_smalls_lock);
        g_smalls_rests = true;
        __sync_synchronize();
        while (g_smalls <= 0) pthread_cond_wait(&g_smalls_wake, &g_smalls_lock);
        g_smalls_rests = false;
        pthread_mutex_unlock(&g_smalls_lock);
        mg_sleep_ns(HELD_NS);
        held_settle(HELD_NS / 2);
    }
}

/* Another file has something held: the thread that sees to it that it is not for long is awake, or is woken. */
static void held_begins(void)
{
    mg_atomic_add(&g_smalls, 1);
    if (g_smalls_thread && !g_smalls_rests) return;
    pthread_mutex_lock(&g_smalls_lock);
    if (!g_smalls_thread) {
        mg_thread *t = mg_thread_start(held_main, NULL, 64 * 1024, "small writes");
        if (t) mg_thread_detach(t);
        g_smalls_thread = t != NULL;
    }
    if (g_smalls_rests) pthread_cond_signal(&g_smalls_wake);
    pthread_mutex_unlock(&g_smalls_lock);
}

void mg_files_settle(void) { HELD_FIRST(); }

#define AHEAD_LOCKS 16
static pthread_mutex_t g_ahead_lock[AHEAD_LOCKS] = { [0 ... AHEAD_LOCKS - 1] = PTHREAD_MUTEX_INITIALIZER };
/*
 * What a read is about to fill, a byte of each page of it written first. BlackBerry 10's kernel gives a driver's answer into memory that nothing has touched yet at 65 us a
 * page -- it meets each page as it copies, and begins again --, and into memory touched a moment before at 14, the touch in them: 9.6 MB of a file the file system had
 * in 156 ms and in 34 (probe/readfresh.c). And what is read into is mostly new: a whole file's bytes, a DEX file's, a library's pages. Play Store's own image was so
 * 0.65 s in being read, before its first frame. Bytes past the file's end stay as they were.
 */
#define TOUCH_LEAST ((size_t)2 * MG_PAGE)
static void touch_first(int fd, void *buf, size_t n, u64 offset)
{
    volatile u8 *p = (volatile u8 *)buf, *const end = p + n, *sure = p;
    struct stat s;
    if (n < TOUCH_LEAST) return;
    /* (Of the bytes that are the file's surely none is looked at first: a look at a new page is a fault of its own.) */
    if (n >= 65536 && fstat(fd, &s) == 0 && S_ISREG(s.st_mode) && (u64)s.st_size > offset) sure = (u64)s.st_size - offset < n ? p + ((u64)s.st_size - offset) : end;
    while (p < end) {
        *p = p < sure ? 0 : *p;
        p = (volatile u8 *)MG_ALIGN_UP((mg_addr)p + 1, (mg_addr)MG_PAGE);
    }
}

/* A read out of what was read of the file before (mg_file_ahead.h); -1: to be made as any other. */
static i64 ahead_read(mg_file *f, void *buf, size_t n, u64 offset)
{
    static volatile bool asked;
    pthread_mutex_t *m = &g_ahead_lock[((uintptr_t)f >> 5) % AHEAD_LOCKS];
    u32 writes;
    i64 got;
    /* (Not of a file this process writes by a view: that is in it unsaid.) */
    if (!mg_known_writes(f->id, &writes) || out_has(f->id)) return -1;
    if (f->ahead.row && !asked) {
        g_next_off = mg_flag("no-next-piece");
        asked = true;
    }
    pthread_mutex_lock(m);
    got = ahead_from(&f->ahead, f->fd, buf, (u32)n, offset, writes);
    pthread_mutex_unlock(m);
    return got;
}
#endif

static i64 file_pread(mg_file *f, void *buf, size_t n, u64 offset, int *err);
i64 mg_file_read(mg_file *f, void *buf, size_t n, int *err)
{
    ssize_t r;
#if defined(__QNXNTO__)
    int tries = 0;
    off_t at;
    HELD_ID(f->id);
    if (placed(f)) {
        i64 got;
        place_take(f);
        if (placed(f)) {
            got = file_pread(f, buf, n, f->ram_at, err);
            if (got > 0) f->ram_at += (u64)got;
            pthread_mutex_unlock(&f->place_lock);
            return got;
        }
        pthread_mutex_unlock(&f->place_lock);
    }
    at = g_nwatched && watch_overlaps(buf, n) ? lseek(f->fd, 0, SEEK_CUR) : (off_t)-1;
#endif
    BEFORE_SYSTEM_WRITE(buf, n);
#if defined(__QNXNTO__)
    if (n >= 65536) {
        const off_t from = lseek(f->fd, 0, SEEK_CUR);          /* (no pipe's nor a device's: refused there) */
        if (from >= 0) touch_first(f->fd, buf, n, (u64)from);
    }
#endif
    for (;;) {
        do r = read(f->fd, buf, n); while (r < 0 && errno == EINTR);
#if defined(__QNXNTO__)
        if (r < 0 && at >= 0 && read_again(buf, n, &tries) && lseek(f->fd, at, SEEK_SET) == at) continue;
#endif
        break;
    }
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_write(mg_file *f, const void *buf, size_t n, int *err)
{
    ssize_t r;
#if defined(__QNXNTO__)
    if (f->own) {
        place_take(f);
        if (f->own) {
            if (f->fresh && n && n <= HELD_SMALL) {
                if (f->held_n && (f->ram_at != f->held_at + f->held_n || f->held_n + n > HELD_MOST)) held_out(f);
                if (!f->held) f->held = (u8 *)malloc(HELD_MOST);
                if (f->held) {
                    const bool begins = !HOLDS(f);
                    if (!f->held_n) f->held_at = f->ram_at;
                    if (begins) f->held_ns = mg_time_monotonic_ns();
                    memcpy(f->held + f->held_n, buf, n);
                    f->held_n += (u32)n;
                    f->ram_at += n;
                    if (begins) held_begins();
                    pthread_mutex_unlock(&f->place_lock);
                    /* (What was kept of its path is of before from here on; whoever asks for it anew has these bytes put in first.) */
                    if (begins && f->written) written(f);
                    return (i64)n;
                }
            }
            if (HOLDS(f)) held_out(f);
            r = READING(pwrite(f->fd, buf, n, (off_t)f->ram_at));
            if (r > 0) f->ram_at += (u64)r;
            else if (r < 0) SET_ERR();
            pthread_mutex_unlock(&f->place_lock);
            if (f->written) written(f);
            return r;
        }
        pthread_mutex_unlock(&f->place_lock);
    }
#endif
    r = READING(write(f->fd, buf, n));
    if (r < 0) SET_ERR();
    if (f->written) written(f);
    return r;
}

static i64 file_pread(mg_file *f, void *buf, size_t n, u64 offset, int *err)
{
    ssize_t r;
#if defined(__QNXNTO__)
    int tries = 0;
    if (in_memory(f)) {
        if (offset >= f->ram->st.size) return 0;
        if (n > f->ram->st.size - offset) n = (size_t)(f->ram->st.size - offset);
        BEFORE_SYSTEM_WRITE(buf, n);
        memcpy(buf, f->ram->base + offset, n);
        return (i64)n;
    }
    if (n && n <= AHEAD_MOST && placed(f)) {
        const i64 got = ahead_read(f, buf, n, offset);
        if (got >= 0) return got;
    }
#endif
    BEFORE_SYSTEM_WRITE(buf, n);
#if defined(__QNXNTO__)
    touch_first(f->fd, buf, n, offset);
#endif
    for (;;) {
        do r = pread(f->fd, buf, n, (off_t)offset); while (r < 0 && errno == EINTR);
#if defined(__QNXNTO__)
        if (r < 0 && read_again(buf, n, &tries)) continue;
#endif
        break;
    }
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_pread(mg_file *f, void *buf, size_t n, u64 offset, int *err)
{
#if defined(__QNXNTO__)
    HELD_ID(f->id);
#endif
    return file_pread(f, buf, n, offset, err);
}

i64 mg_file_pwrite(mg_file *f, const void *buf, size_t n, u64 offset, int *err)
{
    ssize_t r;
#if defined(__QNXNTO__)
    HELD_ID(f->id);
#endif
    r = READING(pwrite(f->fd, buf, n, (off_t)offset));
    if (r < 0) SET_ERR();
    if (f->written) written(f);
    return r;
}

i64 mg_file_seek(mg_file *f, i64 offset, int whence, int *err)
{
    off_t r;
#if defined(__QNXNTO__)
    if (placed(f)) {
        i64 to = offset;
        if (whence == 2) {
            struct stat s;
            HELD_FIRST();
            if (f->ram) to += (i64)f->ram->st.size;
            else if (fstat(f->fd, &s) == 0) to += (i64)s.st_size;
            else {
                SET_ERR();
                return -1;
            }
        }
        place_take(f);
        if (placed(f)) {
            if (whence == 1) to += (i64)f->ram_at;
            if (to >= 0) f->ram_at = (u64)to;
            pthread_mutex_unlock(&f->place_lock);
            if (to < 0) {
                errno = EINVAL;
                SET_ERR();
                return -1;
            }
            return to;
        }
        pthread_mutex_unlock(&f->place_lock);
    }
#endif
    r = lseek(f->fd, (off_t)offset, whence == 0 ? SEEK_SET : whence == 1 ? SEEK_CUR : SEEK_END);
    if (r < 0) SET_ERR();
    return (i64)r;
}

bool mg_file_truncate(mg_file *f, u64 size, int *err)
{
    bool ok;
    HELD_FIRST();
    ok = ftruncate(f->fd, (off_t)size) == 0;
    if (!ok) SET_ERR();
    if (f->written) written(f);
    else stat_forget_all();
    return ok;
}

#if defined(__QNXNTO__)
/*
 * What was written, made lasting (fsync). BlackBerry 10's file system is QNX's Power-Safe one (qnx6): when the power goes, every file is as it was at one moment, the last snapshot's, and it
 * takes one by itself every ten seconds. An fsync takes one at once, of all there is: 30 to 130 ms, in which nobody's read or write goes on. An app's databases, and Google Play services'
 * beside it, ask for sixteen a second as it starts and while it plays (TikTok Lite: 361 in 20 s, 28 s of its threads' waiting, its video and its sound late behind them). What they ask it for,
 * that nothing later is on the disk without what was earlier, a snapshot keeps anyway. So all that are asked for within g_sync_gap are one, which a thread takes, and nobody waits for: with the
 * power go the last ten seconds at most, as of whatever else is written there. (Until 0.1.0.86 three seconds: an app in front, the Play Store behind it and the library had the phone take a
 * snapshot a second between them, each with all that any of them had written, and everybody's files and every page of code not in memory yet waited for it.) Not so on a card (FAT) or for a
 * file from elsewhere. The flags fsync-now: each as it is asked for; fsync-gap-<seconds>: another gap.
 */
static u64 g_sync_gap = 10000000000ull;
static void sync_gap_flag(const char *rest, void *user)
{
    const long s = strtol(rest, NULL, 10);
    (void)user;
    if (s >= 0 && s <= 600) g_sync_gap = (u64)s * 1000000000ull;
}
static pthread_mutex_t g_sync_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_sync_wake = PTHREAD_COND_INITIALIZER;
static int g_sync_fd = -1;                     /* a file of those whose bytes are to be made lasting: any of them stands for all */
static bool g_sync_thread;

static MG_HOSTCB void sync_main(void *arg)
{
    u64 last = 0;
    (void)arg;
    pthread_mutex_lock(&g_sync_lock);
    for (;;) {
        u64 now;
        int fd;
        while (g_sync_fd < 0) pthread_cond_wait(&g_sync_wake, &g_sync_lock);
        now = mg_time_monotonic_ns();
        if (last && now - last < g_sync_gap) {
            pthread_mutex_unlock(&g_sync_lock);
            mg_sleep_ns(g_sync_gap - (now - last));
            pthread_mutex_lock(&g_sync_lock);
        }
        fd = g_sync_fd;
        g_sync_fd = -1;
        pthread_mutex_unlock(&g_sync_lock);
        fsync(fd);
        close(fd);
        last = mg_time_monotonic_ns();
        pthread_mutex_lock(&g_sync_lock);
    }
}

static bool sync_later(mg_file *f)
{
    static int now = -1;
    bool taken;
    if (!f->snapped) return false;
    if (now < 0) {
        mg_flags_each("fsync-gap-", sync_gap_flag, NULL);
        now = mg_flag("fsync-now");
    }
    if (now) return false;
    pthread_mutex_lock(&g_sync_lock);
    if (!g_sync_thread) {
        mg_thread *t = mg_thread_start(sync_main, NULL, 64 * 1024, "files made lasting");
        if (t) {
            mg_thread_detach(t);
            g_sync_thread = true;
        }
    }
    if (g_sync_thread && g_sync_fd < 0 && (g_sync_fd = fcntl(f->fd, F_DUPFD, 3)) >= 0) {
        fcntl(g_sync_fd, F_SETFD, FD_CLOEXEC);
        pthread_cond_signal(&g_sync_wake);
    }
    taken = g_sync_thread && g_sync_fd >= 0;
    pthread_mutex_unlock(&g_sync_lock);
    return taken;
}
#endif

bool mg_raw_file_sync(mg_file *f)
{
    HELD_FIRST();
#if defined(__QNXNTO__)
    if (sync_later(f)) return true;
#endif
    return fsync(f->fd) == 0;
}

/*
 * Linux's locks of an open file description (F_OFD_SETLK): each open's own and binding every other, of this process too,
 * as Windows' handles' locks are -- and not let go when another descriptor of the file is closed, as POSIX's per-process
 * locks are. A kernel or emulator without them gets the per-process kind (F_SETLK), with the process's own book of its
 * holders (below).
 */
#ifndef F_OFD_SETLK
#define F_OFD_GETLK 36
#define F_OFD_SETLK 37
#endif
#if defined(MG_TEST_PROCESS_LOCKS)
static int g_ofd = 0;                  /* (A test build: the per-process kind and the book below, as an old kernel has.) */
#else
static int g_ofd = 1;                  /* 1 the OFD kind, 0 the per-process kind once the first was refused */
#endif
/*
 * 32-bit bionic's struct flock has 32-bit offsets, and _FILE_OFFSET_BITS does not change it before API 21. Its fcntl is the
 * kernel's fcntl64, whose OFD locks take a flock64 alone: given the 32-bit structure they were refused (EINVAL), and two
 * connections of one process to a database did not see each other's locks (MG_HOST_ANDROID's tests, armeabi-v7a). The
 * 64-bit structure and its commands are named there; everywhere else the structure is that already.
 */
#if defined(__BIONIC__) && !defined(__LP64__)
typedef struct flock64 mg_flock;
#define MG_F_SETLK F_SETLK64
#define MG_F_GETLK F_GETLK64
#else
typedef struct flock mg_flock;
#define MG_F_SETLK F_SETLK
#define MG_F_GETLK F_GETLK
#endif

/*
 * Where the kernel has no OFD locks (before Linux 3.15: the phones of Android 4.4 to 6, docs/ANDROID.md), the per-process
 * kind binds other processes only, and closing any descriptor of a file lets go of every lock of the process on it. Two
 * connections of one process to a database then did not see each other's locks, and one connection's close dropped the
 * other's (an Xperia Z Ultra, Android 5.1, kernel 3.4: the tests' SQLite locks). So the process keeps its own book of who
 * holds what, by file (device and inode) and by mg_file: the book decides between this process's holders, and the kernel
 * is given the union of their locks, for the other processes; a close gives back to the kernel what the others hold.
 */
typedef struct held_lock {
    struct held_lock *next;
    const mg_file *owner;
    dev_t dev;
    ino_t ino;
    u64 start, end; /* [start, end); end UINT64_MAX: to the end of the file and past it */
    bool exclusive;
} held_lock;

static held_lock *g_held;
static pthread_mutex_t g_held_lock = PTHREAD_MUTEX_INITIALIZER;

static int kernel_lock(int fd, int cmd, short type, u64 start, u64 end)
{
    mg_flock l;
    memset(&l, 0, sizeof(l));
    l.l_type = type;
    l.l_whence = SEEK_SET;
    l.l_start = (off_t)start;
    l.l_len = end == UINT64_MAX ? 0 : (off_t)(end - start);
    return fcntl(fd, cmd, &l);
}

/* Takes away an owner's locks over [start, end) of its file, cutting the ones that reach past it. */
static void held_cut(const mg_file *owner, dev_t dev, ino_t ino, u64 start, u64 end)
{
    held_lock **pp = &g_held;
    while (*pp) {
        held_lock *h = *pp;
        if (h->owner != owner || h->dev != dev || h->ino != ino || h->end <= start || h->start >= end) {
            pp = &h->next;
            continue;
        }
        if (h->start < start && h->end > end) {
            /* (Split: the part after the range is a lock of its own.) */
            held_lock *after = (held_lock *)malloc(sizeof(*after));
            if (after) {
                *after = *h;
                after->start = end;
                after->next = h->next;
                h->next = after;
            }
            h->end = start;
            pp = &h->next;
        } else if (h->start < start) {
            h->end = start;
            pp = &h->next;
        } else if (h->end > end) {
            h->start = end;
            pp = &h->next;
        } else {
            *pp = h->next;
            free(h);
        }
    }
}

/* Whether a holder other than `owner` has a lock over [start, end) of the file that one `exclusive` or not would meet. */
static bool held_by_other(const mg_file *owner, dev_t dev, ino_t ino, u64 start, u64 end, bool exclusive)
{
    const held_lock *h;
    for (h = g_held; h; h = h->next)
        if (h->owner != owner && h->dev == dev && h->ino == ino && h->start < end && h->end > start && (exclusive || h->exclusive))
            return true;
    return false;
}

/* Gives back to the kernel the parts of [start, end) no other holder has: what they hold stays, as they hold it. */
static void kernel_unlock_free_parts(int fd, const mg_file *owner, dev_t dev, ino_t ino, u64 start, u64 end)
{
    while (start < end) {
        u64 next_held = end, held_end;
        const held_lock *h;
        /* The first other lock reaching into [start, end), and how far the locks from there on hold it without a gap. */
        for (h = g_held; h; h = h->next)
            if (h->owner != owner && h->dev == dev && h->ino == ino && h->end > start && h->start < next_held) next_held = h->start > start ? h->start : start;
        if (next_held > start) {
            kernel_lock(fd, MG_F_SETLK, F_UNLCK, start, next_held);
            start = next_held;
            continue;
        }
        held_end = start;
        for (;;) {
            u64 reach = held_end;
            for (h = g_held; h; h = h->next)
                if (h->owner != owner && h->dev == dev && h->ino == ino && h->start <= held_end && h->end > reach) reach = h->end;
            if (reach == held_end) break;
            held_end = reach;
        }
        start = held_end;
    }
}

static bool file_id(int fd, dev_t *dev, ino_t *ino)
{
    struct stat st;
    if (fstat(fd, &st) != 0) return false;
    *dev = st.st_dev;
    *ino = st.st_ino;
    return true;
}

/* A file's, asked once: it is the same for as long as it is open. */
static bool file_of(mg_file *f, dev_t *dev, ino_t *ino)
{
    if (!f->ided) {
        if (!file_id(f->fd, &f->dev, &f->ino)) return false;
        f->ided = true;
    }
    *dev = f->dev;
    *ino = f->ino;
    return true;
}

static bool lock_failed(int *err)
{
    if (errno == EAGAIN || errno == EACCES) {
        if (err) *err = MG_E_BUSY;
        return false;
    }
    /* (A file system without locks: as if granted.) */
    if (errno == ENOLCK || errno == EOPNOTSUPP || errno == EINVAL) return true;
    {
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) <= 10) mg_warn("host: a lock on a file was refused: errno %d (%s)", errno, strerror(errno));
    }
    if (err) *err = errno == EBADF ? MG_E_ACCESS : MG_E_IO;
    return false;
}

bool mg_file_lock(mg_file *f, u64 offset, u64 length, bool exclusive, int *err)
{
    const u64 end = length == 0 || offset + length < offset ? UINT64_MAX : offset + length;
    dev_t dev;
    ino_t ino;
    held_lock *h;
    bool ok;
    HELD_FIRST();
    if (g_ofd) {
        if (kernel_lock(f->fd, F_OFD_SETLK, exclusive ? F_WRLCK : F_RDLCK, offset, end) == 0) return true;
        if (errno != EINVAL) return lock_failed(err);
        g_ofd = 0;
    }
    if (!file_of(f, &dev, &ino)) {
        if (err) *err = MG_E_IO;
        return false;
    }
    pthread_mutex_lock(&g_held_lock);
    if (held_by_other(f, dev, ino, offset, end, exclusive)) {
        pthread_mutex_unlock(&g_held_lock);
        if (err) *err = MG_E_BUSY;
        return false;
    }
    if (kernel_lock(f->fd, MG_F_SETLK, exclusive ? F_WRLCK : F_RDLCK, offset, end) != 0) {
        ok = lock_failed(err);
        pthread_mutex_unlock(&g_held_lock);
        return ok;
    }
    /* (As a process's lock does, the new one replaces what this holder had there.) */
    held_cut(f, dev, ino, offset, end);
    h = (held_lock *)malloc(sizeof(*h));
    if (h) {
        h->owner = f;
        h->dev = dev;
        h->ino = ino;
        h->start = offset;
        h->end = end;
        h->exclusive = exclusive;
        h->next = g_held;
        g_held = h;
    }
    pthread_mutex_unlock(&g_held_lock);
    return true;
}

void mg_file_unlock(mg_file *f, u64 offset, u64 length)
{
    const u64 end = length == 0 || offset + length < offset ? UINT64_MAX : offset + length;
    dev_t dev;
    ino_t ino;
    HELD_FIRST();
    if (g_ofd) {
        if (kernel_lock(f->fd, F_OFD_SETLK, F_UNLCK, offset, end) == 0 || errno != EINVAL) return;
        g_ofd = 0;
    }
    if (!file_of(f, &dev, &ino)) return;
    pthread_mutex_lock(&g_held_lock);
    held_cut(f, dev, ino, offset, end);
    kernel_unlock_free_parts(f->fd, f, dev, ino, offset, end);
    pthread_mutex_unlock(&g_held_lock);
}

bool mg_file_locked_elsewhere(mg_file *f, u64 offset, u64 length)
{
    const u64 end = length == 0 || offset + length < offset ? UINT64_MAX : offset + length;
    mg_flock l;
    dev_t dev;
    ino_t ino;
    bool held;
    memset(&l, 0, sizeof(l));
    l.l_type = F_WRLCK;
    l.l_whence = SEEK_SET;
    l.l_start = (off_t)offset;
    l.l_len = end == UINT64_MAX ? 0 : (off_t)length;
    if (g_ofd) {
        if (fcntl(f->fd, F_OFD_GETLK, &l) == 0) return l.l_type != F_UNLCK;
        if (errno != EINVAL) return false;
        g_ofd = 0;
        l.l_type = F_WRLCK;
        l.l_pid = 0;
    }
    /* Another holder of this process, by the book; another process, by the kernel (which leaves this one's out). */
    if (file_of(f, &dev, &ino)) {
        pthread_mutex_lock(&g_held_lock);
        held = held_by_other(f, dev, ino, offset, end, true);
        pthread_mutex_unlock(&g_held_lock);
        if (held) return true;
    }
    if (fcntl(f->fd, MG_F_GETLK, &l) != 0) return false;
    return l.l_type != F_UNLCK;
}

/*
 * A channel's file between two processes (mg_host.h): Linux's locks of an open file description alone, which each open of
 * the file holds as its own and lets go when it is closed or its process ends; a wait is F_OFD_SETLKW (an interruption by a
 * signal waits again), a wait by time F_OFD_SETLK tried every millisecond. Where the kernel has none, no channel: the
 * per-process kind lets go of every lock of the process on the file when any of its descriptors is closed. A wait is ended
 * from outside (mg_xfile_cancel) by a signal of its own, whose handler does nothing: the one signal here that breaks into a
 * call for good (no SA_RESTART).
 */
#define XFILE_SIGNAL (SIGRTMIN + 9)
#ifndef F_OFD_SETLKW
#define F_OFD_SETLKW 38
#endif
struct mg_xfile {
    int fd;
    volatile i32 cancelled;
    volatile i32 waiting;       /* `waiter` waits on a byte, or is about to */
    mg_thread *waiter;
};
static void on_xfile_signal(int sig) { (void)sig; }
static void xfile_setup(void)
{
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_xfile_signal;
    sigemptyset(&sa.sa_mask);
    sigaction(XFILE_SIGNAL, &sa, NULL);
}
static pthread_once_t g_xfile_once = PTHREAD_ONCE_INIT;

static int xfile_lock(int fd, int cmd, short type, u64 at)
{
    mg_flock l;
    memset(&l, 0, sizeof(l));
    l.l_type = type;
    l.l_whence = SEEK_SET;
    l.l_start = (off_t)at;
    l.l_len = 1;
    return fcntl(fd, cmd, &l);
}

mg_xfile *mg_xfile_open(const char *path, u64 size, int *err)
{
#if defined(__QNXNTO__)
    (void)path;
    (void)size;
    if (err) *err = MG_E_INVAL;
    return NULL;
#else
    struct stat st;
    mg_xfile *f;
    mg_flock l;
    int fd = AGAIN(open(path, O_RDWR | O_CREAT | O_CLOEXEC, 0600));
    if (fd < 0) {
        if (err) *err = err_of(errno);
        return NULL;
    }
    /* (The kernel's OFD locks, asked once: GETLK on a byte answers EINVAL where there are none.) */
    memset(&l, 0, sizeof(l));
    l.l_type = F_WRLCK;
    l.l_whence = SEEK_SET;
    l.l_len = 1;
    if (fcntl(fd, F_OFD_GETLK, &l) != 0) {
        close(fd);
        if (err) *err = MG_E_INVAL;
        return NULL;
    }
    if (fstat(fd, &st) == 0 && (u64)st.st_size < size && ftruncate(fd, (off_t)size) != 0) {
        if (err) *err = err_of(errno);
        close(fd);
        return NULL;
    }
    pthread_once(&g_xfile_once, xfile_setup);
    f = (mg_xfile *)mg_alloc(sizeof(*f));
    memset(f, 0, sizeof(*f));
    f->fd = fd;
    if (err) *err = MG_E_OK;
    return f;
#endif
}

void mg_xfile_close(mg_xfile *f)
{
    if (!f) return;
    close(f->fd);
    free(f);
}

bool mg_xfile_take(mg_xfile *f, u64 at, u32 timeout_ms)
{
    u64 until;
    if (timeout_ms == MG_XFILE_FOREVER) {
        bool took = false;
        f->waiter = mg_thread_current();
        mg_atomic_xchg(&f->waiting, 1);
        while (!f->cancelled && !(took = xfile_lock(f->fd, F_OFD_SETLKW, F_WRLCK, at) == 0) && errno == EINTR) { }
        mg_atomic_xchg(&f->waiting, 0);
        return took;
    }
    until = mg_time_monotonic_ns() + (u64)timeout_ms * 1000000ull;
    for (;;) {
        if (xfile_lock(f->fd, F_OFD_SETLK, F_WRLCK, at) == 0) return true;
        if (errno != EAGAIN && errno != EACCES && errno != EINTR) return false;
        if (mg_time_monotonic_ns() >= until) return false;
        mg_sleep_ns(1000000ull);
    }
}

void mg_xfile_give(mg_xfile *f, u64 at) { xfile_lock(f->fd, F_OFD_SETLK, F_UNLCK, at); }

void mg_xfile_cancel(mg_xfile *f)
{
    mg_atomic_xchg(&f->cancelled, 1);
    /* (A signal that comes just before the wait is lost on it: sent again until none waits.) */
    while (f->waiting) {
        thread_signal(f->waiter, XFILE_SIGNAL);
        mg_sleep_ns(1000000ull);
    }
}

void *mg_xfile_map(mg_xfile *f, size_t size)
{
    void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, f->fd, 0);
    return p == MAP_FAILED ? NULL : p;
}

void mg_xfile_unmap(void *at, size_t size)
{
    if (at) munmap(at, size);
}

u32 mg_process_self_id(void) { return (u32)getpid(); }

/*
 * A file's close, where the locks are the process's: the kernel lets go of all of them on the file, so the other holders'
 * are given to it again (through a descriptor of theirs that stays open). While nobody has a lock at all, nobody waits for the
 * close: one taken on the file meanwhile is given to the kernel again after it.
 */
static void locks_close(mg_file *f)
{
    dev_t dev = 0;
    ino_t ino = 0;
    const held_lock *h;
    bool any, device = true;
    if (g_ofd) {
        close(f->fd);
        return;
    }
    pthread_mutex_lock(&g_held_lock);
    any = g_held != NULL;
    if (!any) {
        pthread_mutex_unlock(&g_held_lock);
        close(f->fd);
        pthread_mutex_lock(&g_held_lock);
        /* (Its device may not have been asked: the number alone, then. A lock given again that nobody took from it does no harm.) */
        device = f->ided;
        dev = f->dev;
        ino = f->ino;
    } else if (!file_of(f, &dev, &ino)) {
        close(f->fd);
        pthread_mutex_unlock(&g_held_lock);
        return;
    } else {
        held_cut(f, dev, ino, 0, UINT64_MAX);
        close(f->fd);
    }
    for (h = g_held; h; h = h->next) {
        if ((h->dev == dev || !device) && h->ino == ino) kernel_lock(h->owner->fd, MG_F_SETLK, h->exclusive ? F_WRLCK : F_RDLCK, h->start, h->end);
    }
    pthread_mutex_unlock(&g_held_lock);
}

static void fill_stat(const struct stat *s, mg_stat *st)
{
    st->is_dir = S_ISDIR(s->st_mode);
    st->read_only = !st->is_dir && !(s->st_mode & S_IWUSR);
    st->size = (u64)s->st_size;
#if defined(__QNXNTO__)
    /* QNX's struct stat has no st_mtim/st_atim/st_ctim timespec members; it
     * carries whole-second time_t fields only. Nanoseconds are lost. */
    st->mtime_ns = (i64)s->st_mtime * 1000000000ll;
    st->atime_ns = (i64)s->st_atime * 1000000000ll;
    st->ctime_ns = (i64)s->st_ctime * 1000000000ll;
#else
    st->mtime_ns = (i64)s->st_mtim.tv_sec * 1000000000ll + s->st_mtim.tv_nsec;
    st->atime_ns = (i64)s->st_atim.tv_sec * 1000000000ll + s->st_atim.tv_nsec;
    st->ctime_ns = (i64)s->st_ctim.tv_sec * 1000000000ll + s->st_ctim.tv_nsec;
#endif
    st->id = (u64)s->st_ino;
}

bool mg_file_stat(mg_file *f, mg_stat *st)
{
    struct stat s;
#if defined(__QNXNTO__)
    if (f->ram) {
        *st = f->ram->st;
        return true;
    }
    HELD_FIRST();
#endif
    if (fstat(f->fd, &s) != 0) return false;
    fill_stat(&s, st);
    return true;
}

bool mg_file_id(mg_file *f, u64 id[2])
{
    struct stat s;
#if defined(__QNXNTO__)
    if (f->ram) {
        /* (One of the system's, read from its copy in memory: the same copy for as long as the process runs.) */
        id[0] = (u64)(uintptr_t)f->ram;
        id[1] = f->ram->st.id;
        return true;
    }
#endif
    if (fstat(f->fd, &s) != 0 || !s.st_ino) return false;
    id[0] = (u64)s.st_dev;
    id[1] = (u64)s.st_ino;
    return true;
}

static bool path_stat_now(const char *path, mg_stat *st, int *err)
{
    struct stat s;
#if defined(__QNXNTO__)
    u32 h = 0, gen = 0, ticket = 0;
    u64 at = 0;
    bool kept_ok = false;
    if (g_ram_trusted && path && ram_stat(path, st)) return true;
    const bool ours = path && !mg_path_is_foreign(path);
    if (ours) {
        const int known = mg_known_stat(path, st, err, &ticket);
        if (known >= 0) return known == 1;
    }
    /* (Not in a folder known by heart: there the changes of Megler's other processes are heard of, and what this one alone keeps of a path may be of before one.) */
    const bool keep = ours && !mg_known_root(path) && strlen(path) < sizeof(g_stat_kept[0].path);
    if (ours) {
        int kerr = 0;
        if (keep && stat_look(path, h = path_hash(path), st, &kerr, &kept_ok)) {
            if (!kept_ok && err) *err = kerr;
            return kept_ok;
        }
        /* (What was changed so far, and the time, before the stat: a change made meanwhile leaves this answer old already.) */
        gen = g_stat_changes;
        at = mg_time_monotonic_ns();
        const int r = AGAIN(stat(path, &s)), e = r ? err_of(errno) : 0;
        if (g_stat_meanwhile) {
            void (*change)(void *) = g_stat_meanwhile;
            g_stat_meanwhile = NULL;
            change(g_stat_meanwhile_user);
        }
        if (r != 0) {
            if (err) *err = e;
            if (keep) stat_keep(path, h, gen, at, false, NULL, e);
            mg_known_told(path, ticket, false, NULL, e);
            return false;
        }
        fill_stat(&s, st);
        if (keep) stat_keep(path, h, gen, at, true, st, 0);
        mg_known_told(path, ticket, true, st, 0);
        return true;
    }
#endif
    if (mg_path_is_foreign(path)) {
        int fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_ANY, err), r;
        if (fd < 0) return false;
        r = fstat(fd, &s);
        if (r != 0) SET_ERR();
        close(fd);
        if (r != 0) return false;
    } else if (AGAIN(stat(path, &s)) != 0) {
        SET_ERR();
        return false;
    }
    fill_stat(&s, st);
    return true;
}

bool mg_raw_path_stat(const char *path, mg_stat *st, int *err)
{
    bool ok;
    HELD_PATH(path);
    ok = path_stat_now(path, st, err);
    if (ok && HELD_ID(st->id)) ok = path_stat_now(path, st, err);
    return ok;
}

static bool path_set_times_now(const char *path, i64 atime_ns, i64 mtime_ns, int *err)
{
#if defined(__QNXNTO__)
    /*
     * QNX has no utimensat/futimens/UTIME_OMIT: utimes(path) for a path of the host's, a KEEP side filled from the current
     * stat. A foreign path is no path of the host's: its owner's descriptor, and futime on it -- whole seconds, which is
     * all QNX's stat says of a file's times anyway. A folder of a root is left as it is (as on Linux).
     */
    if (mg_path_is_foreign(path)) {
        struct utimbuf ub;
        struct stat cur;
        int fd = foreign_fd(path, MG_O_WRITE, MG_FOREIGN_FILE, err), r;
        if (fd < 0) {
            if (err && *err == MG_E_ISDIR) {
                *err = 0;
                return true;
            }
            return false;
        }
        if ((atime_ns == MG_TIME_KEEP || mtime_ns == MG_TIME_KEEP) && fstat(fd, &cur) != 0) memset(&cur, 0, sizeof(cur));
        ub.actime = atime_ns == MG_TIME_KEEP ? cur.st_atime : (time_t)(atime_ns >= 0 ? atime_ns / 1000000000ll : (atime_ns - 999999999ll) / 1000000000ll);
        ub.modtime = mtime_ns == MG_TIME_KEEP ? cur.st_mtime : (time_t)(mtime_ns >= 0 ? mtime_ns / 1000000000ll : (mtime_ns - 999999999ll) / 1000000000ll);
        r = futime(fd, &ub);
        if (r != 0) SET_ERR();
        close(fd);
        return r == 0;
    }
    {
        struct timeval tv[2];
        i64 t[2] = { atime_ns, mtime_ns };
        struct stat cur; int have_cur = 0, i;
        for (i = 0; i < 2; i++) {
            if (t[i] == MG_TIME_KEEP) {
                if (!have_cur) have_cur = (stat(path, &cur) == 0) ? 1 : -1;
                tv[i].tv_sec = have_cur == 1 ? (i == 0 ? cur.st_atime : cur.st_mtime) : 0;
                tv[i].tv_usec = 0;
            } else {
                tv[i].tv_sec = (time_t)(t[i] / 1000000000ll);
                tv[i].tv_usec = (long)((t[i] % 1000000000ll) / 1000ll);
                if (tv[i].tv_usec < 0) { tv[i].tv_usec += 1000000l; tv[i].tv_sec--; }
            }
        }
        if (utimes(path, tv) != 0) { SET_ERR(); return false; }
        return true;
    }
#else
    struct timespec ts[2];
    i64 t[2] = { atime_ns, mtime_ns };
    int i, r;
    for (i = 0; i < 2; i++) {
        if (t[i] == MG_TIME_KEEP) {
            ts[i].tv_sec = 0;
            ts[i].tv_nsec = UTIME_OMIT;
        } else {
            ts[i].tv_sec = (time_t)(t[i] / 1000000000ll);
            ts[i].tv_nsec = (long)(t[i] % 1000000000ll);
            if (ts[i].tv_nsec < 0) {
                ts[i].tv_nsec += 1000000000l;
                ts[i].tv_sec--;
            }
        }
    }
    if (mg_path_is_foreign(path)) {
        int fd = foreign_fd(path, MG_O_WRITE, MG_FOREIGN_FILE, err);
        if (fd < 0) {
            if (err && *err == MG_E_ISDIR) {
                *err = 0;
                return true;
            }
            return false;
        }
        r = futimens(fd, ts);
        if (r != 0) SET_ERR();
        close(fd);
        return r == 0;
    }
    if (utimensat(AT_FDCWD, path, ts, 0) != 0) {
        SET_ERR();
        return false;
    }
    return true;
#endif
}

/* (What the folders known by heart are told: host/mg_host_known.c, BlackBerry 10's alone.) */
#if defined(__QNXNTO__)
#define KNOWN(call) ((void)(mg_path_is_foreign(path) ? (void)0 : (void)(call)))
#else
#define KNOWN(call) ((void)0)
#endif

bool mg_path_set_times(const char *path, i64 atime_ns, i64 mtime_ns, int *err)
{
    bool ok;
    int why = MG_E_OK;
    HELD_FIRST();
    ok = path_set_times_now(path, atime_ns, mtime_ns, &why);
    if (err && !ok) *err = why;
    stat_changed(path);
    KNOWN(ok ? mg_known_ask(path) : mg_known_refused(path, why, 0));
    return ok;
}

static bool path_mkdir_now(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_mkdir(path, err);
    if (AGAIN(mkdir(path, 0777)) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_path_mkdir(const char *path, int *err)
{
    int why = MG_E_OK;
    bool ok = path_mkdir_now(path, &why);
    if (ok) stat_changed(path);
    else if (err) *err = why;
    if (why == MG_E_EXIST) stat_there(path);
    KNOWN(ok ? mg_known_made_dir(path) : mg_known_refused(path, why, 0));
    return ok;
}

static bool path_remove_now(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_remove(path, false, err);
#if defined(__QNXNTO__)
    {
        /*
         * QNX's unlink of a folder is EPERM (EACCES to the app), not EISDIR -- and root's may even take an empty one away,
         * which a remove of a file must never do. So a folder is told apart first.
         */
        struct stat s;
        if (lstat(path, &s) == 0 && S_ISDIR(s.st_mode)) {
            if (err) *err = MG_E_ISDIR;
            return false;
        }
    }
#endif
    if (AGAIN(unlink(path)) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_raw_path_remove(const char *path, int *err)
{
    int why = MG_E_OK;
    bool ok;
    HELD_FIRST();
    ok = path_remove_now(path, &why);
    if (!ok && err) *err = why;
    stat_changed(path);
    KNOWN(ok ? mg_known_gone(path) : mg_known_refused(path, why, 0));
    return ok;
}

/* (unlink takes a name away at once here, whoever has the file open.) */
void mg_path_add_trash(const char *dir) { (void)dir; }
void mg_path_add_root(const char *dir) { (void)dir; }
u32 mg_path_from_roots(void) { return 0; }

static bool path_rmdir_now(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_remove(path, true, err);
    if (rmdir(path) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_path_rmdir(const char *path, int *err)
{
    int why = MG_E_OK;
    bool ok = path_rmdir_now(path, &why);
    if (!ok && err) *err = why;
    stat_changed(path);
    KNOWN(ok ? mg_known_gone(path) : mg_known_refused(path, why, 0));
    return ok;
}

static bool path_rename_now(const char *from, const char *to, int *err)
{
    if (mg_path_is_foreign(from) || mg_path_is_foreign(to)) return mg_foreign_rename(from, to, err);
#if defined(__QNXNTO__)
    if (AGAIN(rename(from, to)) != 0) {
        /*
         * POSIX's rename of a folder replaces one that is there and empty; QNX's refuses (EEXIST). The empty one is taken
         * away and the rename made again; one with something in it stays, and the rename fails as POSIX says (ENOTEMPTY).
         */
        struct stat a, b;
        int e = errno;
        if ((e == EEXIST || e == ENOTEMPTY || e == EBUSY) && lstat(from, &a) == 0 && S_ISDIR(a.st_mode) && lstat(to, &b) == 0 && S_ISDIR(b.st_mode)) {
            if (rmdir(to) != 0) {
                if (err) *err = MG_E_NOTEMPTY;
                return false;
            }
            if (rename(from, to) == 0) return true;
            e = errno;
        }
        errno = e;
        SET_ERR();
        return false;
    }
#else
    if (AGAIN(rename(from, to)) != 0) { SET_ERR(); return false; }
#endif
    return true;
}

bool mg_raw_path_rename(const char *from, const char *to, int *err)
{
    int why = MG_E_OK;
    bool ok;
    HELD_FIRST();
    ok = path_rename_now(from, to, &why);
    if (!ok && err) *err = why;
#if defined(__QNXNTO__)
    mg_stat st;
    stat_changed(from);
    stat_changed(to);
    if (ok) {
        written_moved(from, to);
        mg_known_moved(from, to);
    } else {
        mg_known_refused(from, why, 0);
        mg_known_refused(to, why, 0);
    }
    /* (A folder: all that is in it has another path now.) */
    if (ok && (!mg_raw_path_stat(to, &st, NULL) || st.is_dir)) stat_forget_all();
#endif
    return ok;
}

/* chmod's write bits as the owner's write bit (the other bits as they were). A foreign file keeps whatever its owner gives it. */
static bool path_set_writable_now(const char *path, bool writable, int *err)
{
    struct stat s;
    if (mg_path_is_foreign(path)) return true;
    if (AGAIN(stat(path, &s)) != 0) { SET_ERR(); return false; }
    if (S_ISDIR(s.st_mode)) return true;
    if (chmod(path, writable ? (s.st_mode & 07777) | S_IWUSR : (s.st_mode & 07777) & ~(mode_t)(S_IWUSR | S_IWGRP | S_IWOTH)) != 0) {
        SET_ERR();
        return false;
    }
    return true;
}

bool mg_path_set_writable(const char *path, bool writable, int *err)
{
    int why = MG_E_OK;
    const bool ok = path_set_writable_now(path, writable, &why);
    if (err && !ok) *err = why;
    stat_changed(path);
    KNOWN(ok ? mg_known_ask(path) : mg_known_refused(path, why, 0));
    return ok;
}

#if defined(__QNXNTO__)
/*
 * A directory's descriptor, a foreign one's from its owner: MG_E_NOTDIR when what is there is no directory (an open of a
 * file succeeds here, where opendir would have refused it).
 */
int mg_qnx_dir_open(const char *path, bool foreign, int *err)
{
    struct stat s;
    int dfd = foreign ? foreign_fd(path, MG_O_READ, MG_FOREIGN_DIR, err) : open(path, O_RDONLY | O_CLOEXEC);
    if (dfd < 0) {
        if (!foreign) SET_ERR();
        return -1;
    }
    if (fstat(dfd, &s) == 0 && !S_ISDIR(s.st_mode)) {
        close(dfd);
        if (err) *err = MG_E_NOTDIR;
        return -1;
    }
    return dfd;
}

/*
 * Each entry of a directory but . and .., with its stat (NULL for one gone meanwhile): QNX 6.6 has no fstatat, but a read
 * of a directory's descriptor with _readx(_IO_XFLAG_DIR_EXTRA_HINT) brings each entry's stat along after its name
 * (struct dirent_extra_stat; the QNX6 file system gives _DTYPE_LSTAT for every entry, measured: probe/dirextra.c). An
 * entry without one, or a link (an lstat, where the entry's target is wanted), is asked by its path: through its owner
 * for a foreign folder. A foreign name is given back as the app named it (mg_name_from_host). `fn` ends it by saying false.
 */
void mg_qnx_dir_each(int dfd, const char *path, bool foreign, mg_qnx_entry_fn fn, void *ctx)
{
    u64 buf[1024];
    ssize_t n;
    while ((n = _readx(dfd, buf, sizeof buf, _IO_XTYPE_NONE | _IO_XFLAG_DIR_EXTRA_HINT, NULL, 0)) > 0) {
        ssize_t off = 0;
        off_t prev = -1, before;
        while (off < n) {
            struct dirent *d = (struct dirent *)((u8 *)buf + off);
            struct dirent_extra *x;
            const struct stat *got = NULL;
            mg_stat st;
            bool have = false;
            char *name;
            if (d->d_reclen <= 0) break;
            off += d->d_reclen;
            /* (A seek to an entry's d_offset reads on from the entry after it: the one before's is where this one is.) */
            before = prev;
            prev = d->d_offset;
            if (!strcmp(d->d_name, ".") || !strcmp(d->d_name, "..")) continue;
            for (x = _DEXTRA_FIRST(d); _DEXTRA_VALID(x, d); x = _DEXTRA_NEXT(x)) {
                const struct stat *xs = &((const struct dirent_extra_stat *)x)->d_stat;
                if (x->d_type == _DTYPE_STAT || (x->d_type == _DTYPE_LSTAT && !S_ISLNK(xs->st_mode))) {
                    got = xs;
                    break;
                }
            }
            /*
             * The last entry of a read can come without its stat, when the buffer had no room left for it (measured: one
             * in 300). Read again from that entry instead, where it comes first and whole (measured: probe/dirextra.c).
             */
            if (!got && off == n && before >= 0 && lseek(dfd, before, SEEK_SET) == before) break;
            memset(&st, 0, sizeof(st));
            if (got) {
                fill_stat(got, &st);
                have = true;
            } else if (foreign) {
                char sub[PATH_MAX];
                int se = 0;
                have = (size_t)snprintf(sub, sizeof sub, "%s/%s", path, d->d_name) < sizeof sub && mg_path_stat(sub, &st, &se);
            } else {
                struct stat s;
                if (qnx_stat_in(path, d->d_name, &s) == 0) {
                    fill_stat(&s, &st);
                    have = true;
                }
            }
            name = mg_strdup(d->d_name);
            if (foreign) mg_name_from_host(name);
            have = fn(name, have ? &st : NULL, ctx);
            free(name);
            if (!have) return;
        }
    }
}

typedef struct { mg_dir_cb cb; void *user; } list_ctx;
static bool list_entry(const char *name, const mg_stat *st, void *ctx)
{
    list_ctx *c = (list_ctx *)ctx;
    c->cb(name, st && st->is_dir, c->user);
    return true;
}
static void list_known(const char *name, const mg_stat *st, void *ctx) { list_entry(name, st, ctx); }

typedef struct { mg_dir_stat_cb cb; void *user; } list_stat_ctx;
/* (An entry gone between the read and its stat is left out, as Linux's fstatat leaves it.) */
static bool list_stat_entry(const char *name, const mg_stat *st, void *ctx)
{
    list_stat_ctx *c = (list_stat_ctx *)ctx;
    mg_stat copy;
    if (!st) return true;
    copy = *st;
    if (copy.is_dir) copy.size = 0;
    c->cb(name, &copy, c->user);
    return true;
}
/* (Of a folder known by heart: all of those lie on the one file system, whose number the folder's own id has in it.) */
static u64 g_known_dev;
static void list_stat_known(const char *name, const mg_stat *st, void *ctx)
{
    mg_stat own;
    if (strcmp(name, ".") != 0) {
        list_stat_entry(name, st, ctx);
        return;
    }
    own = *st;
    own.id ^= g_known_dev;
    if (!own.id) own.id = 1;
    list_stat_entry(name, &own, ctx);
}
#endif

bool mg_path_list(const char *path, mg_dir_cb cb, void *user, int *err)
{
    DIR *d;
    struct dirent *e;
    bool foreign = mg_path_is_foreign(path);
    HELD_FIRST();
#if defined(__QNXNTO__)
    {
        /* QNX 6.6 has no fdopendir and no fstatat: the directory's descriptor read whole (mg_qnx_dir_each). */
        list_ctx c;
        int dfd;
        c.cb = cb;
        c.user = user;
        if (!foreign) {
            const int known = mg_known_list(path, false, list_known, &c, err);
            if (known >= 0) return known == 1;
        }
        dfd = mg_qnx_dir_open(path, foreign, err);
        if (dfd < 0) return false;
        mg_qnx_dir_each(dfd, path, foreign, list_entry, &c);
        close(dfd);
        return true;
    }
    (void)d;
    (void)e;
#else
    if (foreign) {
        /* A foreign directory is read through the descriptor its owner hands over, which the DIR then owns. */
        int fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_DIR, err);
        if (fd < 0) return false;
        d = fdopendir(fd);
        if (!d) {
            SET_ERR();
            close(fd);
            return false;
        }
    } else {
        d = opendir(path);
        if (!d) { SET_ERR(); return false; }
    }
#endif
    while ((e = readdir(d)) != NULL) {
        bool is_dir;
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
#if defined(__QNXNTO__)
        /* QNX's struct dirent carries no d_type; stat the entry by full path. */
        {
            struct stat s;
            is_dir = qnx_stat_in(path, e->d_name, &s) == 0 && S_ISDIR(s.st_mode);
        }
#else
        is_dir = e->d_type == DT_DIR;
        if (e->d_type == DT_UNKNOWN || e->d_type == DT_LNK) {
            /* (Asked of the directory itself, not by path: a foreign one has no path to ask by.) */
            struct stat s;
            is_dir = fstatat(dirfd(d), e->d_name, &s, 0) == 0 && S_ISDIR(s.st_mode);
        }
#endif
        if (foreign) {
            /* Its names were given to its owner as Windows takes them (mg_host.h); the app has them back as it named them. */
            char *name = mg_strdup(e->d_name);
            mg_name_from_host(name);
            cb(name, is_dir, user);
            free(name);
            continue;
        }
        cb(e->d_name, is_dir, user);
    }
    closedir(d);
    return true;
}

/* (Here each entry is asked of the directory, fstatat: what Linux's listing gives is the names alone, and a stat by the
   directory's descriptor costs no lookup of the path.) An entry gone between the two is left out. */
bool mg_path_list_stat(const char *path, mg_dir_stat_cb cb, void *user, int *err)
{
    DIR *d;
    struct dirent *e;
    bool foreign = mg_path_is_foreign(path);
    HELD_FIRST();
#if defined(__QNXNTO__)
    {
        /*
         * QNX: the directory itself by its descriptor, the entries' stats from one read of it (mg_qnx_dir_each) -- a foreign
         * folder's owner is asked once, for the descriptor, as fdopendir and fstatat let Linux do it.
         */
        struct stat s;
        mg_stat st;
        list_stat_ctx c;
        int dfd;
        c.cb = cb;
        c.user = user;
        if (!foreign && (g_known_dev || (mg_known_root(path) && stat(path, &s) == 0 && (g_known_dev = (u64)s.st_dev << 40) != 0))) {
            const int known = mg_known_list(path, true, list_stat_known, &c, err);
            if (known >= 0) return known == 1;
        }
        dfd = mg_qnx_dir_open(path, foreign, err);
        if (dfd < 0) return false;
        if (fstat(dfd, &s) == 0) {
            memset(&st, 0, sizeof(st));
            fill_stat(&s, &st);
            st.size = 0;
            st.id = (u64)s.st_ino ^ ((u64)s.st_dev << 40);
            if (!st.id) st.id = 1;
            cb(".", &st, user);
        }
        mg_qnx_dir_each(dfd, path, foreign, list_stat_entry, &c);
        close(dfd);
        return true;
    }
    (void)d;
    (void)e;
#else
    if (foreign) {
        int fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_DIR, err);
        if (fd < 0) return false;
        d = fdopendir(fd);
        if (!d) {
            SET_ERR();
            close(fd);
            return false;
        }
    } else {
        d = opendir(path);
        if (!d) { SET_ERR(); return false; }
    }
#endif
    {
        /* The directory itself first, its id its device's and its inode's. */
        struct stat s;
        mg_stat st;
        if (fstat(dirfd(d), &s) == 0) {
            memset(&st, 0, sizeof(st));
            fill_stat(&s, &st);
            st.size = 0;
            st.id = (u64)s.st_ino ^ ((u64)s.st_dev << 40);
            if (!st.id) st.id = 1;
            cb(".", &st, user);
        }
    }
    while ((e = readdir(d)) != NULL) {
        struct stat s;
        mg_stat st;
        char *name;
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
#if defined(__QNXNTO__)
        if (qnx_stat_in(path, e->d_name, &s) != 0) continue;
#else
        if (fstatat(dirfd(d), e->d_name, &s, 0) != 0) continue;
#endif
        memset(&st, 0, sizeof(st));
        fill_stat(&s, &st);
        if (st.is_dir) st.size = 0;
        name = mg_strdup(e->d_name);
        if (foreign) mg_name_from_host(name);
        cb(name, &st, user);
        free(name);
    }
    closedir(d);
    return true;
}

bool mg_map_open(mg_map *m, const char *path)
{
    struct stat s;
    void *p;
    int fd;
    memset(m, 0, sizeof(*m));
#if defined(__QNXNTO__)
    if (g_ram && !mg_path_is_foreign(path)) {
        const ram_file *r = ram_look(path);
        if (r) {
            m->data = r->base;
            m->size = r->st.size;
            return true;
        }
    }
#endif
    fd = mg_path_is_foreign(path) ? foreign_fd(path, MG_O_READ, MG_FOREIGN_FILE, NULL) : open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    if (fstat(fd, &s) != 0 || s.st_size <= 0) { close(fd); return false; }
    p = mmap(NULL, (size_t)s.st_size, PROT_READ, MAP_PRIVATE | MG_PRIVATE_EXTRA, fd, 0);
    close(fd);
    if (p == MAP_FAILED) return false;
    m->data = (const u8 *)p;
    m->size = (u64)s.st_size;
    return true;
}

bool mg_path_space(const char *path, u64 *total, u64 *available)
{
    struct statvfs s;
    if (mg_path_is_foreign(path) || statvfs(path, &s) != 0) return false;
    *total = (u64)s.f_blocks * s.f_frsize;
    *available = (u64)s.f_bavail * s.f_frsize;
    return true;
}

u64 mg_path_volume(const char *path)
{
    struct stat s;
    int err = 0;
    if (mg_path_is_foreign(path)) {
        int fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_ANY, &err), r;
        if (fd < 0) return 0;
        r = fstat(fd, &s);
        close(fd);
        return r == 0 ? (u64)s.st_dev : 0;
    }
    return stat(path, &s) == 0 ? (u64)s.st_dev : 0;
}

void mg_map_close(mg_map *m)
{
#if defined(__QNXNTO__)
    if (m->data && g_ram && ram_has(m->data)) m->data = NULL;
#endif
    if (m->data) munmap((void *)m->data, (size_t)m->size);
    memset(m, 0, sizeof(*m));
}

/* ---------------------------------------------------------------- sockets
 *
 * Non-blocking BSD sockets. One thread of the host's waits on all of them at
 * once, edge-triggered (epoll with EPOLLET): every change of any socket's
 * state wakes it, and it tells whoever mg_sock_set_notify named. What holds
 * at a given moment is poll()'s answer with no wait.
 */
struct mg_sock {
    int fd;
    int family, type;
    /*
     * SO_REUSEPORT where the kernel has none (before Linux 3.9: the phones of Android 4.4 and some of 5): asked for, kept
     * here, and a datagram socket shares its port by SO_REUSEADDR, as Linux's UDP does with it and Windows' host does
     * (issue #90); reuseaddr is what the app asked of that one.
     */
    bool reuseport, reuseaddr;
#if defined(__QNXNTO__)
    struct mg_sock *peer;              /* the other end of a loopback connection in this process (pair_*), or NULL */
    struct mg_sock *next_waiting;      /* in g_pair_waiting while its connection may be accepted here */
    u8 local[16];                      /* its own address, as pair_key makes it, while waiting */
    u16 local_port;
#endif
};

static volatile int g_no_reuseport;    /* 1 once the kernel refused SO_REUSEPORT */


#if defined(__QNXNTO__)
/*
 * Loopback connections within the process. Linux puts what is sent over loopback TCP in the receiver's queue before send
 * returns; QNX's io-pkt does it on a thread of its own a moment later, so code that sends and at once asks whether the
 * other end is readable (a select over both, mg_net_tests.c:896) is told no. Both ends of such a connection are known
 * here when both are this process's: a connect to a loopback address leaves the socket waiting (g_pair_waiting) with its
 * own address, and an accept whose peer is that address pairs the two. A send on one of a pair then waits, at most 20 ms
 * and usually a few microseconds, until the other end is readable -- as Linux has it by then.
 */
static pthread_mutex_t g_pair_lock = PTHREAD_MUTEX_INITIALIZER;
static mg_sock *g_pair_waiting;

/* An address as one key: IPv4 and IPv4 mapped into IPv6 alike; false for one that is not loopback. */
static bool pair_key(const struct sockaddr *sa, u8 key[16], u16 *port)
{
    memset(key, 0, 16);
    if (sa->sa_family == AF_INET) {
        const struct sockaddr_in *a = (const struct sockaddr_in *)sa;
        memcpy(key + 12, &a->sin_addr, 4);
        *port = a->sin_port;
        return key[12] == 127;
    }
    if (sa->sa_family == AF_INET6) {
        const struct sockaddr_in6 *a = (const struct sockaddr_in6 *)sa;
        static const u8 mapped[12] = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff, 0xff }, one[16] = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1 };
        *port = a->sin6_port;
        if (!memcmp(&a->sin6_addr, mapped, 12)) {
            memcpy(key + 12, (const u8 *)&a->sin6_addr + 12, 4);
            return key[12] == 127;
        }
        memcpy(key, &a->sin6_addr, 16);
        return !memcmp(key, one, 16);
    }
    return false;
}

static void pair_unwait_locked(mg_sock *k)
{
    mg_sock **at;
    for (at = &g_pair_waiting; *at; at = &(*at)->next_waiting)
        if (*at == k) {
            *at = k->next_waiting;
            k->next_waiting = NULL;
            return;
        }
}

/* After a connect of a stream socket: waiting to be paired, when it went to a loopback address. */
static void pair_connecting(mg_sock *k, const struct sockaddr *to)
{
    struct sockaddr_storage ss;
    socklen_t len = sizeof(ss);
    u8 key[16];
    u16 port;
    if (k->type != MG_SOCK_STREAM || !pair_key(to, key, &port)) return;
    if (getsockname(k->fd, (struct sockaddr *)&ss, &len) != 0 || !pair_key((const struct sockaddr *)&ss, k->local, &k->local_port)) return;
    pthread_mutex_lock(&g_pair_lock);
    pair_unwait_locked(k);
    k->next_waiting = g_pair_waiting;
    g_pair_waiting = k;
    pthread_mutex_unlock(&g_pair_lock);
}

/* An accepted connection whose peer is a socket of this process waiting: the two paired. */
static void pair_accepted(mg_sock *a, const struct sockaddr *peer)
{
    u8 key[16];
    u16 port;
    mg_sock *k;
    if (a->type != MG_SOCK_STREAM || !pair_key(peer, key, &port)) return;
    pthread_mutex_lock(&g_pair_lock);
    for (k = g_pair_waiting; k; k = k->next_waiting)
        if (k->local_port == port && !memcmp(k->local, key, 16)) {
            pair_unwait_locked(k);
            k->peer = a;
            a->peer = k;
            break;
        }
    pthread_mutex_unlock(&g_pair_lock);
}

static void pair_forget(mg_sock *k)
{
    pthread_mutex_lock(&g_pair_lock);
    pair_unwait_locked(k);
    if (k->peer) k->peer->peer = NULL;
    k->peer = NULL;
    pthread_mutex_unlock(&g_pair_lock);
}

/* After a send on one of a pair: the other end readable, or 20 ms gone. */
static void pair_delivered(mg_sock *k)
{
    struct pollfd p;
    int fd = -1;
    pthread_mutex_lock(&g_pair_lock);
    if (k->peer) fd = k->peer->fd;
    pthread_mutex_unlock(&g_pair_lock);
    if (fd < 0) return;
    p.fd = fd;
    p.events = POLLIN;
    p.revents = 0;
    (void)poll(&p, 1, 20);
}
#endif

static pthread_once_t g_watch_once = PTHREAD_ONCE_INIT;
static void (*volatile g_sock_notify)(void);
static void (*volatile g_sock_notify_one)(const mg_sock *);
void mg_sock_set_notify(void (*changed)(void)) { g_sock_notify = changed; }
void mg_sock_set_notify_one(void (*changed)(const mg_sock *s)) { g_sock_notify_one = changed; }

#if defined(__QNXNTO__)
/*
 * QNX has no epoll. A watcher thread poll()s every registered socket (level-triggered) and calls changed() after any
 * wakeup. A self-pipe lets mg_sock_open / mg_sock_close wake the poll so a new or closed socket is picked up at once; the
 * registry (g_watch_fds) is the list of live socket fds, rebuilt into the pollfd set each loop. Level-triggered poll may
 * would return at once for as long as a socket stays ready (and one that can be written to nearly always is): the watcher
 * would spin on a core. So EPOLLET is done by hand: each socket has the events still to be told of (g_watch_armed), and
 * one that came is no longer asked for until somebody finds it not there -- mg_sock_ready, which every wait on a socket
 * calls first, under the descriptors' lock, asks for what it did not find again (watch_arm). An error or a hang-up, which
 * poll reports whatever is asked, takes the socket out of the wait until then.
 */
#define WATCH_EVENTS (POLLIN | POLLOUT | POLLPRI | POLLRDHUP)
static mg_lock g_watch_lock;
static int *g_watch_fds, *g_watch_armed;
static int g_watch_n, g_watch_cap;
static int g_watch_wake[2] = { -1, -1 };

#ifndef POLLRDHUP
#define POLLRDHUP 0
#endif

static void watch_wake(void)
{
    char b = 1;
    if (g_watch_wake[1] >= 0) { ssize_t r = write(g_watch_wake[1], &b, 1); (void)r; }
}

static void watch_add(int fd)
{
    mg_lock_acquire(&g_watch_lock);
    if (g_watch_n == g_watch_cap) {
        g_watch_cap = g_watch_cap ? g_watch_cap * 2 : 16;
        g_watch_fds = (int *)mg_realloc(g_watch_fds, sizeof(int) * (size_t)g_watch_cap);
        g_watch_armed = (int *)mg_realloc(g_watch_armed, sizeof(int) * (size_t)g_watch_cap);
    }
    g_watch_armed[g_watch_n] = WATCH_EVENTS;
    g_watch_fds[g_watch_n++] = fd;
    mg_lock_release(&g_watch_lock);
    watch_wake();
}

static void watch_del(int fd)
{
    int i;
    mg_lock_acquire(&g_watch_lock);
    for (i = 0; i < g_watch_n; i++)
        if (g_watch_fds[i] == fd) {
            g_watch_n--;
            g_watch_fds[i] = g_watch_fds[g_watch_n];
            g_watch_armed[i] = g_watch_armed[g_watch_n];
            break;
        }
    mg_lock_release(&g_watch_lock);
    watch_wake();
}

/* Events of a socket to be told of again (those mg_sock_ready did not find); the watcher woken if that is news. */
static void watch_arm(int fd, int events)
{
    int i;
    bool news = false;
    mg_lock_acquire(&g_watch_lock);
    for (i = 0; i < g_watch_n; i++)
        if (g_watch_fds[i] == fd) {
            news = (g_watch_armed[i] | events) != g_watch_armed[i];
            g_watch_armed[i] |= events;
            break;
        }
    mg_lock_release(&g_watch_lock);
    if (news) watch_wake();
}

static void *watch_main(void *arg)
{
    struct pollfd *pf = NULL;
    int cap = 0;
    sigset_t all;
    (void)arg;
    sigfillset(&all);
    pthread_sigmask(SIG_BLOCK, &all, NULL);
    prio_at_once();
    for (;;) {
        int n = 0, i, r;
        mg_lock_acquire(&g_watch_lock);
        if (g_watch_n + 1 > cap) {
            cap = g_watch_n + 1 + 16;
            pf = (struct pollfd *)mg_realloc(pf, sizeof(*pf) * (size_t)cap);
        }
        pf[n].fd = g_watch_wake[0];
        pf[n].events = POLLIN;
        pf[n].revents = 0;
        n++;
        for (i = 0; i < g_watch_n; i++) {
            if (!g_watch_armed[i]) continue;
            pf[n].fd = g_watch_fds[i];
            pf[n].events = (short)g_watch_armed[i];
            pf[n].revents = 0;
            n++;
        }
        mg_lock_release(&g_watch_lock);
        r = poll(pf, (nfds_t)n, -1);
        if (r > 0) {
            /* What came is not asked for again until it is found gone (watch_arm). */
            mg_lock_acquire(&g_watch_lock);
            for (i = 1; i < n; i++) {
                int k;
                if (!pf[i].revents) continue;
                for (k = 0; k < g_watch_n; k++)
                    if (g_watch_fds[k] == pf[i].fd) {
                        if (pf[i].revents & (POLLERR | POLLHUP | POLLNVAL)) g_watch_armed[k] = 0;
                        else g_watch_armed[k] &= ~(int)pf[i].revents;
                        break;
                    }
            }
            mg_lock_release(&g_watch_lock);
        }
        if (r < 0 && errno != EINTR) {
            mg_err("host: the wait on the sockets failed (errno %d): nobody waiting on a socket is told of a change any more", errno);
            return NULL;
        }
        if (pf[0].revents & POLLIN) {
            char buf[64];
            while (read(g_watch_wake[0], buf, sizeof(buf)) > 0) { }
        }
        if (r > 0) {
            if (g_sock_notify_one) g_sock_notify_one(NULL);
            else if (g_sock_notify) g_sock_notify();
        }
    }
}

static void watch_start(void)
{
    pthread_t t;
    pthread_attr_t a;
    mg_lock_init(&g_watch_lock);
    if (pipe(g_watch_wake) != 0) {
        mg_err("host: the socket watcher's wake pipe could not be made (errno %d)", errno);
        g_watch_wake[0] = g_watch_wake[1] = -1;
    } else {
        fcntl(g_watch_wake[0], F_SETFL, fcntl(g_watch_wake[0], F_GETFL, 0) | O_NONBLOCK);
        fcntl(g_watch_wake[0], F_SETFD, FD_CLOEXEC);
        fcntl(g_watch_wake[1], F_SETFD, FD_CLOEXEC);
    }
    pthread_attr_init(&a);
    pthread_attr_setdetachstate(&a, PTHREAD_CREATE_DETACHED);
    if (pthread_create(&t, &a, watch_main, NULL) != 0) mg_err("host: the thread that waits on the sockets could not be started");
    pthread_attr_destroy(&a);
}
#else
static int g_watch_fd = -1;

static void *watch_main(void *arg)
{
    struct epoll_event ev[32];
    sigset_t all;
    (void)arg;
    /* (The signals the layer sends are for the app's threads.) */
    sigfillset(&all);
    pthread_sigmask(SIG_BLOCK, &all, NULL);
    for (;;) {
        int n = epoll_wait(g_watch_fd, ev, 32, -1);
        if (n < 0 && errno != EINTR) {
            mg_err("host: the wait on the sockets failed (errno %d): nobody waiting on a socket is told of a change any more", errno);
            return NULL;
        }
        if (n > 0) {
            if (g_sock_notify_one) g_sock_notify_one(NULL);
            else if (g_sock_notify) g_sock_notify();
        }
    }
}

static void watch_start(void)
{
    pthread_t t;
    pthread_attr_t a;
    g_watch_fd = epoll_create1(EPOLL_CLOEXEC);
    if (g_watch_fd < 0) {
        mg_err("host: epoll_create1 failed (errno %d): nobody waiting on a socket is told of a change", errno);
        return;
    }
    pthread_attr_init(&a);
    pthread_attr_setdetachstate(&a, PTHREAD_CREATE_DETACHED);
    if (pthread_create(&t, &a, watch_main, NULL) != 0) mg_err("host: the thread that waits on the sockets could not be started");
    pthread_attr_destroy(&a);
}
#endif

static int net_err(int e)
{
    switch (e) {
    case 0: return MG_NE_OK;
    case EAGAIN: return MG_NE_AGAIN;
    case EINPROGRESS: return MG_NE_INPROGRESS;
    case EALREADY: return MG_NE_ALREADY;
    case EISCONN: return MG_NE_ISCONN;
    case ENOTCONN: return MG_NE_NOTCONN;
    case ECONNREFUSED: return MG_NE_CONNREFUSED;
    case ECONNRESET: return MG_NE_CONNRESET;
    case ECONNABORTED: return MG_NE_CONNABORTED;
    case ETIMEDOUT: return MG_NE_TIMEDOUT;
    case ENETUNREACH: return MG_NE_NETUNREACH;
    case EHOSTUNREACH: case EHOSTDOWN: return MG_NE_HOSTUNREACH;
    case ENETDOWN: return MG_NE_NETDOWN;
    case ENETRESET: return MG_NE_NETRESET;
    case EADDRINUSE: return MG_NE_ADDRINUSE;
    case EADDRNOTAVAIL: return MG_NE_ADDRNOTAVAIL;
    case EAFNOSUPPORT: case EPFNOSUPPORT: return MG_NE_AFNOSUPPORT;
    case EPROTONOSUPPORT: case EPROTOTYPE: return MG_NE_PROTONOSUPPORT;
    case ESOCKTNOSUPPORT: return MG_NE_SOCKTNOSUPPORT;
    case EOPNOTSUPP: return MG_NE_OPNOTSUPP;
    case ENOPROTOOPT: return MG_NE_NOPROTOOPT;
    case EINVAL: return MG_NE_INVAL;
    case EACCES: case EPERM: return MG_NE_ACCES;
    case EMSGSIZE: return MG_NE_MSGSIZE;
    case ENOBUFS: case ENOMEM: return MG_NE_NOBUFS;
    case EMFILE: case ENFILE: return MG_NE_MFILE;
    case ESHUTDOWN: return MG_NE_SHUTDOWN;
    case EPIPE: return MG_NE_PIPE;
    case EDESTADDRREQ: return MG_NE_DESTADDRREQ;
    case EFAULT: return MG_NE_FAULT;
    default: return MG_NE_IO;
    }
}

static socklen_t addr_to_native(const mg_sockaddr *a, struct sockaddr_storage *ss)
{
    memset(ss, 0, sizeof(*ss));
    if (a->family == MG_AF_INET) {
        struct sockaddr_in *in = (struct sockaddr_in *)ss;
        in->sin_family = AF_INET;
        in->sin_port = htons(a->port);
        memcpy(&in->sin_addr, a->addr, 4);
        return sizeof(*in);
    }
    if (a->family == MG_AF_INET6) {
        struct sockaddr_in6 *in6 = (struct sockaddr_in6 *)ss;
        in6->sin6_family = AF_INET6;
        in6->sin6_port = htons(a->port);
        in6->sin6_flowinfo = a->flowinfo;
        memcpy(&in6->sin6_addr, a->addr, 16);
        in6->sin6_scope_id = a->scope_id;
        return sizeof(*in6);
    }
    return 0;
}

static void addr_from_native(const struct sockaddr *sa, socklen_t len, mg_sockaddr *a)
{
    memset(a, 0, sizeof(*a));
    if (!sa) return;
    if (sa->sa_family == AF_INET && len >= sizeof(struct sockaddr_in)) {
        const struct sockaddr_in *in = (const struct sockaddr_in *)sa;
        a->family = MG_AF_INET;
        a->port = ntohs(in->sin_port);
        memcpy(a->addr, &in->sin_addr, 4);
    } else if (sa->sa_family == AF_INET6 && len >= sizeof(struct sockaddr_in6)) {
        const struct sockaddr_in6 *in6 = (const struct sockaddr_in6 *)sa;
        a->family = MG_AF_INET6;
        a->port = ntohs(in6->sin6_port);
        a->flowinfo = in6->sin6_flowinfo;
        memcpy(a->addr, &in6->sin6_addr, 16);
        a->scope_id = in6->sin6_scope_id;
    }
}

static mg_sock *sock_wrap(int fd, int family, int type)
{
    mg_sock *k = (mg_sock *)mg_alloc(sizeof(*k));
#if defined(__QNXNTO__)
    /* QNX socket()/accept4() ignore SOCK_NONBLOCK/SOCK_CLOEXEC (defined 0);
     * apply them here so every wrapped socket is non-blocking + close-on-exec. */
    {
        int fl = fcntl(fd, F_GETFL, 0);
        if (fl != -1) fcntl(fd, F_SETFL, fl | O_NONBLOCK);
        fcntl(fd, F_SETFD, FD_CLOEXEC);
    }
#endif
    pthread_once(&g_watch_once, watch_start);
#if defined(__QNXNTO__)
    watch_add(fd);
#else
    {
        struct epoll_event ev;
        memset(&ev, 0, sizeof(ev));
        ev.events = EPOLLIN | EPOLLOUT | EPOLLPRI | EPOLLRDHUP | EPOLLET;
        if (g_watch_fd >= 0) epoll_ctl(g_watch_fd, EPOLL_CTL_ADD, fd, &ev);
    }
#endif
    k->fd = fd;
    k->family = family;
    k->type = type;
    k->reuseport = k->reuseaddr = false;
    return k;
}

mg_sock *mg_sock_open(int family, int type, int protocol, int *err)
{
    int af = family == MG_AF_INET ? AF_INET : family == MG_AF_INET6 ? AF_INET6 : 0;
    int st = type == MG_SOCK_STREAM ? SOCK_STREAM : type == MG_SOCK_DGRAM ? SOCK_DGRAM : type == MG_SOCK_RAW ? SOCK_RAW : 0, fd;
    if (!af || !st) {
        *err = !af ? MG_NE_AFNOSUPPORT : MG_NE_SOCKTNOSUPPORT;
        return NULL;
    }
    fd = socket(af, st | SOCK_NONBLOCK | SOCK_CLOEXEC, protocol);
    if (fd < 0) {
        *err = net_err(errno);
        return NULL;
    }
    if (af == AF_INET6) {
        int off = 0;
        setsockopt(fd, IPPROTO_IPV6, IPV6_V6ONLY, &off, sizeof(off));
    }
    return sock_wrap(fd, family, type);
}

void mg_sock_close(mg_sock *k)
{
    if (!k) return;
#if defined(__QNXNTO__)
    pair_forget(k);
    watch_del(k->fd);
#else
    if (g_watch_fd >= 0) epoll_ctl(g_watch_fd, EPOLL_CTL_DEL, k->fd, NULL);
#endif
    close(k->fd);
    free(k);
}

bool mg_sock_bind(mg_sock *k, const mg_sockaddr *a, int *err)
{
    struct sockaddr_storage ss;
    socklen_t len = addr_to_native(a, &ss);
    if (!len) {
        *err = MG_NE_AFNOSUPPORT;
        return false;
    }
    if (bind(k->fd, (const struct sockaddr *)&ss, len) != 0) {
        *err = net_err(errno);
        return false;
    }
    return true;
}

bool mg_sock_listen(mg_sock *k, int backlog, int *err)
{
    if (listen(k->fd, backlog < 1 ? 1 : backlog) != 0) {
        *err = net_err(errno);
        return false;
    }
    return true;
}

mg_sock *mg_sock_accept(mg_sock *k, mg_sockaddr *peer, int *err)
{
    struct sockaddr_storage ss;
    socklen_t len = sizeof(ss);
#if defined(__QNXNTO__)
    int fd = accept(k->fd, (struct sockaddr *)&ss, &len);  /* sock_wrap sets O_NONBLOCK+FD_CLOEXEC */
#else
    int fd = accept4(k->fd, (struct sockaddr *)&ss, &len, SOCK_NONBLOCK | SOCK_CLOEXEC);
#endif
    if (fd < 0) {
        *err = net_err(errno == EWOULDBLOCK ? EAGAIN : errno);
        return NULL;
    }
    if (peer) addr_from_native((const struct sockaddr *)&ss, len, peer);
#if defined(__QNXNTO__)
    {
        mg_sock *a = sock_wrap(fd, k->family, k->type);
        if (a) pair_accepted(a, (const struct sockaddr *)&ss);
        return a;
    }
#else
    return sock_wrap(fd, k->family, k->type);
#endif
}

bool mg_sock_connect(mg_sock *k, const mg_sockaddr *a, int *err)
{
    struct sockaddr_storage ss;
    socklen_t len;
    if (!a->family) {
        memset(&ss, 0, sizeof(ss));
        ss.ss_family = AF_UNSPEC;
        len = sizeof(struct sockaddr);
    } else if (!(len = addr_to_native(a, &ss))) {
        *err = MG_NE_AFNOSUPPORT;
        return false;
    }
    if (connect(k->fd, (const struct sockaddr *)&ss, len) == 0) {
#if defined(__QNXNTO__)
        pair_connecting(k, (const struct sockaddr *)&ss);
#endif
        return true;
    }
    *err = net_err(errno);
#if defined(__QNXNTO__)
    if (errno == EINPROGRESS) pair_connecting(k, (const struct sockaddr *)&ss);
#endif
    return false;
}

static int native_flags(int flags)
{
    return ((flags & MG_MSG_PEEK) ? MSG_PEEK : 0) | ((flags & MG_MSG_OOB) ? MSG_OOB : 0) | ((flags & MG_MSG_DONTROUTE) ? MSG_DONTROUTE : 0);
}

i32 mg_sock_send(mg_sock *k, const void *buf, u32 n, int flags, const mg_sockaddr *to, int *err)
{
    struct sockaddr_storage ss;
    socklen_t len = 0;
    ssize_t r;
    bool tried = false;
    if (to && !(len = addr_to_native(to, &ss))) {
        *err = MG_NE_AFNOSUPPORT;
        return -1;
    }
    do r = sendto(k->fd, buf, n, native_flags(flags) | MSG_NOSIGNAL | MSG_DONTWAIT, to ? (const struct sockaddr *)&ss : NULL, len);
    while (r < 0 && read_mended(buf, n, &tried));
    if (r < 0) {
        *err = net_err(errno == EWOULDBLOCK ? EAGAIN : errno);
        return -1;
    }
#if defined(__QNXNTO__)
    if (r > 0 && k->peer) pair_delivered(k);
#endif
    return (i32)r;
}

i32 mg_sock_recv(mg_sock *k, void *buf, u32 n, int flags, mg_sockaddr *from, int *said, int *err)
{
    struct sockaddr_storage ss;
    struct iovec iov;
    struct msghdr m;
    ssize_t r;
    memset(&m, 0, sizeof(m));
    memset(&ss, 0, sizeof(ss));
    BEFORE_SYSTEM_WRITE(buf, n);
    iov.iov_base = buf;
    iov.iov_len = n;
    m.msg_iov = &iov;
    m.msg_iovlen = 1;
    if (from) {
        m.msg_name = &ss;
        m.msg_namelen = sizeof(ss);
    }
    if (said) *said = 0;
    r = recvmsg(k->fd, &m, native_flags(flags) | MSG_DONTWAIT);
    if (r < 0) {
        *err = net_err(errno == EWOULDBLOCK ? EAGAIN : errno);
        return -1;
    }
    if (said && (m.msg_flags & MSG_TRUNC)) *said = MG_MSG_TRUNCATED;
    if (from) addr_from_native((const struct sockaddr *)&ss, m.msg_namelen, from);
    return (i32)r;
}

bool mg_sock_shutdown(mg_sock *k, int how, int *err)
{
    if (shutdown(k->fd, how == 0 ? SHUT_RD : how == 1 ? SHUT_WR : SHUT_RDWR) != 0) {
        *err = net_err(errno);
        return false;
    }
    return true;
}

bool mg_sock_name(mg_sock *k, bool peer, mg_sockaddr *a, int *err)
{
    struct sockaddr_storage ss;
    socklen_t len = sizeof(ss);
    int r = peer ? getpeername(k->fd, (struct sockaddr *)&ss, &len) : getsockname(k->fd, (struct sockaddr *)&ss, &len);
    if (r != 0) {
        *err = net_err(errno);
        return false;
    }
    addr_from_native((const struct sockaddr *)&ss, len, a);
    if (!a->family) a->family = k->family;
    return true;
}

int mg_sock_ready(mg_sock *k)
{
    struct pollfd p;
    int out = 0;
    bool rdhup = false;
    p.fd = k->fd;
    p.events = POLLIN | POLLOUT | POLLPRI | POLLRDHUP;
    p.revents = 0;
#if defined(__QNXNTO__)
    if (AGAIN(poll(&p, 1, 0)) < 0) p.revents = 0;
    /* What is not there now is to be told of when it comes (the watcher's EPOLLET by hand). */
    if (!(p.revents & (POLLERR | POLLHUP | POLLNVAL))) watch_arm(k->fd, WATCH_EVENTS & ~(int)p.revents);
    /*
     * QNX's stack (NetBSD's) has no POLLRDHUP and no POLLERR for a socket: a stream whose peer is done, and one with an
     * error pending (a connection refused), are only readable. A peek tells which: 0 is the end of the stream, an error
     * other than "nothing yet" or "not connected" (a listener's) is the pending one -- left pending, as MSG_PEEK leaves
     * so_error there for SO_ERROR to say.
     */
    if ((p.revents & POLLIN) && k->type == MG_SOCK_STREAM) {
        char b;
        ssize_t got = recv(k->fd, &b, 1, MSG_PEEK | MSG_DONTWAIT);
        if (got == 0) rdhup = true;
        else if (got < 0 && errno != EAGAIN && errno != EWOULDBLOCK && errno != ENOTCONN && errno != EINVAL && errno != EOPNOTSUPP && errno != EINTR)
            p.revents |= POLLERR;
    }
    if (!p.revents) return 0;
#else
    if (poll(&p, 1, 0) <= 0) return 0;
#endif
    if (p.revents & (POLLIN | POLLPRI)) out |= MG_SOCK_IN;
    if (p.revents & POLLOUT) out |= MG_SOCK_OUT;
    if (p.revents & POLLERR) out |= MG_SOCK_ERR;
    if (p.revents & POLLHUP) out |= MG_SOCK_HUP;
    if ((p.revents & POLLRDHUP) || rdhup) out |= MG_SOCK_RDHUP;
    return out;
}

int mg_sock_error(mg_sock *k)
{
    int e = 0;
    socklen_t len = sizeof(e);
    if (getsockopt(k->fd, SOL_SOCKET, SO_ERROR, &e, &len) != 0) return MG_NE_OK;
    return net_err(e);
}

i32 mg_sock_pending(mg_sock *k)
{
    int n = 0;
    return ioctl(k->fd, FIONREAD, &n) == 0 ? n : 0;
}

bool mg_sock_at_mark(mg_sock *k)
{
    int at = 0;
    return ioctl(k->fd, SIOCATMARK, &at) == 0 && at;
}

static int option_of(int option, int *level)
{
    *level = SOL_SOCKET;
    switch (option) {
    case MG_SO_REUSEADDR: return SO_REUSEADDR;
    case MG_SO_KEEPALIVE: return SO_KEEPALIVE;
    case MG_SO_BROADCAST: return SO_BROADCAST;
    case MG_SO_OOBINLINE: return SO_OOBINLINE;
    case MG_SO_RCVBUF: return SO_RCVBUF;
    case MG_SO_SNDBUF: return SO_SNDBUF;
    case MG_SO_DONTROUTE: return SO_DONTROUTE;
    case MG_SO_LINGER: return SO_LINGER;
#ifdef SO_REUSEPORT
    case MG_SO_REUSEPORT: return SO_REUSEPORT;
#endif
    }
    *level = IPPROTO_TCP;
    switch (option) {
    case MG_TCP_NODELAY: return TCP_NODELAY;
    case MG_TCP_KEEPIDLE: return TCP_KEEPIDLE;
    case MG_TCP_KEEPINTVL: return TCP_KEEPINTVL;
    case MG_TCP_KEEPCNT: return TCP_KEEPCNT;
    case MG_TCP_MAXSEG: return TCP_MAXSEG;
    }
    *level = IPPROTO_IP;
    switch (option) {
    case MG_IP_TOS: return IP_TOS;
    case MG_IP_TTL: return IP_TTL;
    case MG_IP_MULTICAST_TTL: return IP_MULTICAST_TTL;
    case MG_IP_MULTICAST_LOOP: return IP_MULTICAST_LOOP;
    case MG_IP_MULTICAST_IF: return IP_MULTICAST_IF;
    }
    *level = IPPROTO_IPV6;
    switch (option) {
    case MG_IPV6_V6ONLY: return IPV6_V6ONLY;
    case MG_IPV6_UNICAST_HOPS: return IPV6_UNICAST_HOPS;
    case MG_IPV6_MULTICAST_HOPS: return IPV6_MULTICAST_HOPS;
    case MG_IPV6_MULTICAST_LOOP: return IPV6_MULTICAST_LOOP;
    case MG_IPV6_MULTICAST_IF: return IPV6_MULTICAST_IF;
    case MG_IPV6_TCLASS: return IPV6_TCLASS;
    }
    return -1;
}

bool mg_sock_set(mg_sock *k, int option, int value, int *err)
{
    int level, name = option_of(option, &level), r, shared;
    if (name < 0) {
        *err = MG_NE_NOPROTOOPT;
        return false;
    }
    if (option == MG_SO_REUSEPORT && !g_no_reuseport) {
        if (setsockopt(k->fd, level, name, &value, sizeof(value)) == 0) return true;
        if (errno != ENOPROTOOPT) {
            *err = net_err(errno);
            return false;
        }
        g_no_reuseport = 1;
    }
    if (option == MG_SO_REUSEPORT || (option == MG_SO_REUSEADDR && g_no_reuseport)) {
        if (option == MG_SO_REUSEPORT) k->reuseport = value != 0;
        else k->reuseaddr = value != 0;
        shared = k->reuseaddr || (k->reuseport && k->type == MG_SOCK_DGRAM);
        if (setsockopt(k->fd, SOL_SOCKET, SO_REUSEADDR, &shared, sizeof(shared)) != 0) {
            *err = net_err(errno);
            return false;
        }
        return true;
    }
    if (option == MG_SO_REUSEADDR) k->reuseaddr = value != 0;
    if (option == MG_SO_LINGER) {
        struct linger lg;
        lg.l_onoff = value >= 0;
        lg.l_linger = value < 0 ? 0 : value;
        r = setsockopt(k->fd, level, name, &lg, sizeof(lg));
    } else if (option == MG_IP_MULTICAST_IF) {
        struct in_addr a;
        memcpy(&a, &value, 4);
        r = setsockopt(k->fd, level, name, &a, sizeof(a));
    } else {
        r = setsockopt(k->fd, level, name, &value, sizeof(value));
#if defined(__QNXNTO__) && defined(SO_REUSEPORT)
        /*
         * Linux lets datagram sockets that all ask for SO_REUSEADDR share a port (mDNS receivers on 5353); QNX's BSD stack
         * shares a unicast one only with SO_REUSEPORT. Asked for both there.
         */
        if (r == 0 && option == MG_SO_REUSEADDR && k->type == MG_SOCK_DGRAM)
            r = setsockopt(k->fd, SOL_SOCKET, SO_REUSEPORT, &value, sizeof(value));
#endif
    }
    if (r != 0) {
        *err = net_err(errno);
        return false;
    }
    return true;
}

bool mg_sock_get(mg_sock *k, int option, int *value, int *err)
{
    int level, name = option_of(option, &level), v = 0;
    socklen_t len = sizeof(v);
    if (name < 0) {
        *err = MG_NE_NOPROTOOPT;
        return false;
    }
    if (g_no_reuseport && (option == MG_SO_REUSEPORT || option == MG_SO_REUSEADDR)) {
        /* (As asked: the kernel's SO_REUSEADDR may stand for SO_REUSEPORT, above.) */
        *value = option == MG_SO_REUSEPORT ? k->reuseport : k->reuseaddr;
        return true;
    }
    if (option == MG_SO_LINGER) {
        struct linger lg;
        len = sizeof(lg);
        memset(&lg, 0, sizeof(lg));
        if (getsockopt(k->fd, level, name, &lg, &len) != 0) {
            *err = net_err(errno);
            return false;
        }
        *value = lg.l_onoff ? lg.l_linger : -1;
        return true;
    }
    if (getsockopt(k->fd, level, name, &v, &len) != 0) {
        *err = net_err(errno);
        return false;
    }
    *value = len == 1 ? (v & 0xFF) : v;
    return true;
}

#if defined(__QNXNTO__)
/* An IPv4 address of the interface of that index: false where it has none, or there is no such interface. */
static bool v4_of_interface(u32 index, struct in_addr *out)
{
    mg_netif *list = (mg_netif *)malloc(sizeof(*list) * 32);
    const int n = list ? mg_net_interfaces(list, 32) : 0;
    bool found = false;
    int i, j;
    for (i = 0; i < n && i < 32 && !found; i++)
        for (j = 0; list[i].index == index && j < list[i].naddrs && !found; j++)
            if (list[i].addrs[j].addr.family == MG_AF_INET) {
                memcpy(out, list[i].addrs[j].addr.addr, 4);
                found = true;
            }
    free(list);
    return found;
}
#endif

bool mg_sock_multicast(mg_sock *k, bool join, const mg_sockaddr *group, const mg_sockaddr *iface, u32 index, int *err)
{
    int r;
    if (group->family == MG_AF_INET) {
#if defined(__QNXNTO__)
        /*
         * QNX has no struct ip_mreqn: an interface is named by its address. (Its index was left out: a socket that joined a
         * group on each of the phone's interfaces, as Google Play services' search for Chromecasts does, joined it twice on
         * the first, was told EADDRINUSE, and the search ended there, in every app: a Passport, 0.1.0.78.)
         */
        struct ip_mreq m;
        memset(&m, 0, sizeof(m));
        memcpy(&m.imr_multiaddr, group->addr, 4);
        if (iface && iface->family == MG_AF_INET) memcpy(&m.imr_interface, iface->addr, 4);
        else if (index && !v4_of_interface(index, &m.imr_interface)) {
            *err = MG_NE_ADDRNOTAVAIL;
            return false;
        }
#else
        struct ip_mreqn m;
        memset(&m, 0, sizeof(m));
        memcpy(&m.imr_multiaddr, group->addr, 4);
        if (iface && iface->family == MG_AF_INET) memcpy(&m.imr_address, iface->addr, 4);
        m.imr_ifindex = (int)index;
#endif
        r = setsockopt(k->fd, IPPROTO_IP, join ? IP_ADD_MEMBERSHIP : IP_DROP_MEMBERSHIP, &m, sizeof(m));
    } else if (group->family == MG_AF_INET6) {
        struct ipv6_mreq m;
        memset(&m, 0, sizeof(m));
        memcpy(&m.ipv6mr_multiaddr, group->addr, 16);
        m.ipv6mr_interface = index;
        r = setsockopt(k->fd, IPPROTO_IPV6, join ? IPV6_ADD_MEMBERSHIP : IPV6_DROP_MEMBERSHIP, &m, sizeof(m));
    } else {
        *err = MG_NE_AFNOSUPPORT;
        return false;
    }
    if (r != 0) {
        *err = net_err(errno);
        return false;
    }
    return true;
}

/* ---------------------------------------------------- names and interfaces */

static int eai_of(int e)
{
    switch (e) {
    case EAI_NONAME: return MG_EAI_NONAME;
    case EAI_AGAIN: return MG_EAI_AGAIN;
    case EAI_FAIL: return MG_EAI_FAIL;
#ifdef EAI_NODATA
    case EAI_NODATA: return MG_EAI_NODATA;
#endif
    case EAI_FAMILY: return MG_EAI_FAMILY;
    case EAI_MEMORY: return MG_EAI_MEMORY;
    case EAI_SYSTEM: return MG_EAI_SYSTEM;
    default: return MG_EAI_FAIL;
    }
}

#ifdef __BIONIC__
/*
 * Linux's resolution where this host is a program of bionic's: the arm64 tests' (tools/build-tests.sh arm64 links them with
 * the NDK's static libc and runs them on Linux under qemu-aarch64). Bionic's getaddrinfo asks Android's netd
 * (/dev/socket/dnsproxyd) and then its own resolver, whose name servers netd would have given it; Linux has neither, and
 * every name -- "localhost" too, whose file bionic looks for at /system/etc/hosts -- came back EAI_NODATA (ECONNREFUSED):
 * the DnsResolver test's "localhost" had no A record under arm64 alone, from its first run. Here a name is looked for as
 * glibc does: /etc/hosts first, then the name servers of /etc/resolv.conf over UDP, an A and an AAAA question as the family
 * asks; NXDOMAIN is no such name, an answer without addresses no data, and no server that answered "could not tell".
 */
static void linux_add(mg_sockaddr **out, int *got, int *cap, int family, const void *addr)
{
    mg_sockaddr a;
    int i;
    memset(&a, 0, sizeof(a));
    a.family = family;
    memcpy(a.addr, addr, family == MG_AF_INET ? 4 : 16);
    for (i = 0; i < *got; i++)
        if ((*out)[i].family == a.family && !memcmp((*out)[i].addr, a.addr, sizeof(a.addr))) return;
    if (*got == *cap) {
        *cap = *cap ? *cap * 2 : 8;
        *out = (mg_sockaddr *)mg_realloc(*out, sizeof(**out) * (size_t)*cap);
    }
    (*out)[(*got)++] = a;
}

/* The name without a dot at its end, for comparing. */
static void linux_bare_name(const char *name, char *out, size_t size)
{
    size_t n;
    mg_strlcpy(out, name, size);
    n = strlen(out);
    if (n > 1 && out[n - 1] == '.') out[n - 1] = 0;
}

/* /etc/hosts: every address of a line that names `name` (any letters' case), of the family asked; whether any line named it. */
static bool linux_hosts(const char *name, int family, mg_sockaddr **out, int *got, int *cap, char **canonical)
{
    char line[512], want[256];
    bool named = false;
    FILE *f = fopen("/etc/hosts", "r");
    if (!f) return false;
    linux_bare_name(name, want, sizeof(want));
    while (fgets(line, sizeof(line), f)) {
        char *save = NULL, *tok, *hash = strchr(line, '#'), *first = NULL;
        unsigned char bin[16];
        int fam;
        bool match = false;
        if (hash) *hash = 0;
        tok = strtok_r(line, " \t\r\n", &save);
        if (!tok) continue;
        if (inet_pton(AF_INET, tok, bin) == 1) fam = MG_AF_INET;
        else if (inet_pton(AF_INET6, tok, bin) == 1) fam = MG_AF_INET6;
        else continue;
        while ((tok = strtok_r(NULL, " \t\r\n", &save)) != NULL) {
            if (!first) first = tok;
            if (!strcasecmp(tok, want)) match = true;
        }
        if (!match) continue;
        named = true;
        if (canonical && !*canonical && first) *canonical = mg_strdup(first);
        if (!family || family == fam) linux_add(out, got, cap, fam, bin);
    }
    fclose(f);
    return named;
}

/* A question of `type` for `name` as a resolver sends it; its length, 0 for a name with no form on the wire. */
static int linux_dns_question(const char *name, u16 id, u16 type, u8 *q, int cap)
{
    int at = 12;
    const char *s = name;
    if (cap < 12 + 255 + 4) return 0;
    memset(q, 0, 12);
    q[0] = (u8)(id >> 8);
    q[1] = (u8)id;
    q[2] = 0x01;                                  /* recursion desired */
    q[5] = 1;                                     /* one question */
    while (*s) {
        const char *dot = strchr(s, '.');
        int len = dot ? (int)(dot - s) : (int)strlen(s);
        if (len < 1 || len > 63 || at + 1 + len > 12 + 254) return 0;
        q[at++] = (u8)len;
        memcpy(q + at, s, (size_t)len);
        at += len;
        s += len;
        if (*s == '.') s++;
    }
    q[at++] = 0;
    q[at++] = (u8)(type >> 8);
    q[at++] = (u8)type;
    q[at++] = 0;
    q[at++] = 1;                                  /* IN */
    return at;
}

/* Past a name in a message (labels, or a pointer that ends it); -1 when it runs off the end. */
static int linux_dns_skip_name(const u8 *m, int n, int at)
{
    while (at < n) {
        u8 len = m[at];
        if (!len) return at + 1;
        if ((len & 0xC0) == 0xC0) return at + 2 <= n ? at + 2 : -1;
        at += 1 + len;
    }
    return -1;
}

enum { LINUX_DNS_NONE, LINUX_DNS_FOUND, LINUX_DNS_NODATA, LINUX_DNS_NXDOMAIN };

/* One question to the name servers of /etc/resolv.conf in turn, two tries each, two seconds a try: what the first that answered said. */
static int linux_dns_ask(const char *name, u16 type, mg_sockaddr **out, int *got, int *cap)
{
    char servers[4][48];
    u8 q[300], m[1500];
    int nservers = mg_net_dns_servers(servers, 4), qlen, s, i, tries;
    u16 id = (u16)(mg_time_monotonic_ns() ^ (u64)type);
    qlen = linux_dns_question(name, id, type, q, (int)sizeof(q));
    if (!qlen) return LINUX_DNS_NXDOMAIN;
    for (s = 0; s < nservers; s++) {
        struct sockaddr_storage ss;
        socklen_t sl;
        int fd;
        memset(&ss, 0, sizeof(ss));
        if (inet_pton(AF_INET, servers[s], &((struct sockaddr_in *)&ss)->sin_addr) == 1) {
            ((struct sockaddr_in *)&ss)->sin_family = AF_INET;
            ((struct sockaddr_in *)&ss)->sin_port = htons(53);
            sl = sizeof(struct sockaddr_in);
        } else if (inet_pton(AF_INET6, servers[s], &((struct sockaddr_in6 *)&ss)->sin6_addr) == 1) {
            ((struct sockaddr_in6 *)&ss)->sin6_family = AF_INET6;
            ((struct sockaddr_in6 *)&ss)->sin6_port = htons(53);
            sl = sizeof(struct sockaddr_in6);
        } else {
            continue;
        }
        fd = socket(ss.ss_family, SOCK_DGRAM | SOCK_CLOEXEC, 0);
        if (fd < 0) continue;
        for (tries = 0; tries < 2; tries++) {
            struct pollfd p;
            int n, at, an, rcode;
            if (sendto(fd, q, (size_t)qlen, 0, (struct sockaddr *)&ss, sl) != qlen) break;
            p.fd = fd;
            p.events = POLLIN;
            if (poll(&p, 1, 2000) != 1) continue;
            n = (int)recv(fd, m, sizeof(m), 0);
            if (n < 12 || m[0] != q[0] || m[1] != q[1] || !(m[2] & 0x80)) continue;
            close(fd);
            rcode = m[3] & 0xF;
            if (rcode == 3) return LINUX_DNS_NXDOMAIN;
            if (rcode != 0) return LINUX_DNS_NONE;
            an = (m[6] << 8) | m[7];
            at = linux_dns_skip_name(m, n, 12);
            at = at < 0 ? -1 : at + 4;
            for (i = 0; i < an && at >= 0 && at <= n; i++) {
                int rtype, rlen;
                at = linux_dns_skip_name(m, n, at);
                if (at < 0 || at + 10 > n) break;
                rtype = (m[at] << 8) | m[at + 1];
                rlen = (m[at + 8] << 8) | m[at + 9];
                at += 10;
                if (at + rlen > n) break;
                if (rtype == 1 && rlen == 4) linux_add(out, got, cap, MG_AF_INET, m + at);
                else if (rtype == 28 && rlen == 16) linux_add(out, got, cap, MG_AF_INET6, m + at);
                at += rlen;
            }
            return *got ? LINUX_DNS_FOUND : LINUX_DNS_NODATA;
        }
        close(fd);
    }
    return LINUX_DNS_NONE;
}

static int linux_resolve(const char *name, int family, mg_sockaddr **addrs, int *count, char **canonical)
{
    mg_sockaddr *out = NULL;
    int got = 0, cap = 0, a = LINUX_DNS_NODATA, aaaa = LINUX_DNS_NODATA;
    char bare[256];
    if (!linux_hosts(name, family, &out, &got, &cap, canonical)) {
        linux_bare_name(name, bare, sizeof(bare));
        if (family != MG_AF_INET) aaaa = linux_dns_ask(bare, 28, &out, &got, &cap);
        if (family != MG_AF_INET6) a = linux_dns_ask(bare, 1, &out, &got, &cap);
        if (!got) {
            free(out);
            if (a == LINUX_DNS_NXDOMAIN || aaaa == LINUX_DNS_NXDOMAIN) return MG_EAI_NONAME;
            if (a == LINUX_DNS_NONE && aaaa == LINUX_DNS_NONE) return MG_EAI_AGAIN;
            return MG_EAI_NODATA;
        }
        if (canonical && !*canonical) *canonical = mg_strdup(bare);
    } else if (!got) {
        free(out);
        if (canonical) {
            free(*canonical);
            *canonical = NULL;
        }
        return MG_EAI_NODATA;
    }
    *addrs = out;
    *count = got;
    return MG_EAI_OK;
}
#endif

/* The host's resolver as the C library has it: getaddrinfo (glibc's, on Linux). */
static int libc_resolve(const char *name, int family, int flags, mg_sockaddr **addrs, int *count, char **canonical)
{
    struct addrinfo hints, *res = NULL, *ai;
    mg_sockaddr *out = NULL;
    int e, got = 0, cap = 0, i;
    *addrs = NULL;
    *count = 0;
    if (canonical) *canonical = NULL;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = family == MG_AF_INET ? AF_INET : family == MG_AF_INET6 ? AF_INET6 : AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;
    hints.ai_flags = ((flags & MG_RESOLVE_CANONICAL) ? AI_CANONNAME : 0) | ((flags & MG_RESOLVE_ADDRCONFIG) ? AI_ADDRCONFIG : 0);
    e = getaddrinfo(name, NULL, &hints, &res);
#if defined(__QNXNTO__)
    /* (QNX's says EAI_NODATA of a name that does not exist as of one without such an address, and which in h_errno, the thread's own:
       probe/dnsprobe.c. Android's DnsResolver is asked the difference, NXDOMAIN or an answer of no records.) */
    if (e == EAI_NODATA && h_errno == HOST_NOT_FOUND) return MG_EAI_NONAME;
#endif
    if (e) return eai_of(e);
    for (ai = res; ai; ai = ai->ai_next) {
        mg_sockaddr a;
        addr_from_native(ai->ai_addr, ai->ai_addrlen, &a);
        if (!a.family) continue;
        for (i = 0; i < got && memcmp(&out[i], &a, sizeof(a)); i++) { }
        if (i < got) continue;
        if (got == cap) {
            cap = cap ? cap * 2 : 8;
            out = (mg_sockaddr *)mg_realloc(out, sizeof(*out) * (size_t)cap);
        }
        out[got++] = a;
    }
    if (canonical && res && res->ai_canonname) *canonical = mg_strdup(res->ai_canonname);
    freeaddrinfo(res);
    if (!got) {
        free(out);
        if (canonical) {
            free(*canonical);
            *canonical = NULL;
        }
        return MG_EAI_NODATA;
    }
    *addrs = out;
    *count = got;
    return MG_EAI_OK;
}

int mg_net_resolve(const char *name, int family, int flags, mg_sockaddr **addrs, int *count, char **canonical)
{
    *addrs = NULL;
    *count = 0;
    if (canonical) *canonical = NULL;
#ifdef __BIONIC__
#if defined(MG_HOST_ANDROID)
    /*
     * A phone: bionic's own resolver, through netd, which has the phone's networks' name servers. Without it every name
     * was EAI_AGAIN on a phone -- no /etc/resolv.conf there -- and an app said it had no network (VK on an Xperia Z Ultra).
     * Below, a bionic program on plain Linux (the tests under qemu), which has no netd.
     */
    if (mg_android_has_netd()) return libc_resolve(name, family, flags, addrs, count, canonical);
#endif
    (void)flags;
    (void)libc_resolve;
    return linux_resolve(name, family, addrs, count, canonical);
#else
    return libc_resolve(name, family, flags, addrs, count, canonical);
#endif
}

int mg_net_name_of(const mg_sockaddr *a, char *name, size_t size)
{
    struct sockaddr_storage ss;
    socklen_t len = addr_to_native(a, &ss);
    int e;
    if (!len) return MG_EAI_FAMILY;
    e = getnameinfo((const struct sockaddr *)&ss, len, name, (socklen_t)size, NULL, 0, NI_NAMEREQD);
    return e ? eai_of(e) : MG_EAI_OK;
}

/* (`family` the address's: a BSD stack, QNX's, leaves the netmask's own family 0.) */
static int prefix_of(const struct sockaddr *mask, int family)
{
    const u8 *b;
    int n = 0, len, i;
    if (!mask) return 0;
    if (mask->sa_family) family = mask->sa_family;
    if (family == AF_INET) {
        b = (const u8 *)&((const struct sockaddr_in *)mask)->sin_addr;
        len = 4;
    } else if (family == AF_INET6) {
        b = (const u8 *)&((const struct sockaddr_in6 *)mask)->sin6_addr;
        len = 16;
    } else {
        return 0;
    }
    for (i = 0; i < len; i++)
        for (int bit = 7; bit >= 0 && ((b[i] >> bit) & 1); bit--) n++;
    return n;
}

#if defined(__QNXNTO__)
/*
 * BlackBerry 10's networking service keeps each interface's name servers in a PPS object besides,
 * /pps/services/networking/interfaces/<interface> ("connected:b:true", "nameservers:json:[\"192.168.0.254\"]"). The
 * connected interfaces' first, then any other's that has name servers; each address once.
 */
static int qnx_dns_servers(char (*out)[48], int max)
{
    static const char *const dir = "/pps/services/networking/interfaces";
    int n = 0, pass;
    for (pass = 0; pass < 2 && n < max; pass++) {
        DIR *d = opendir(dir);
        struct dirent *e;
        if (!d) break;
        while (n < max && (e = readdir(d)) != NULL) {
            char path[300], buf[2048], addr[64];
            const char *p, *end;
            bool connected;
            FILE *f;
            size_t len;
            if (e->d_name[0] == '.') continue;
            snprintf(path, sizeof(path), "%s/%s", dir, e->d_name);
            f = fopen(path, "r");
            if (!f) continue;
            len = fread(buf, 1, sizeof(buf) - 1, f);
            fclose(f);
            buf[len] = 0;
            connected = strstr(buf, "connected:b:true") != NULL || strstr(buf, "up:b:true") != NULL;
            if ((pass == 0) != connected) continue;
            p = strstr(buf, "nameservers:json:");
            if (!p) continue;
            p += 17;
            end = strchr(p, '\n');
            if (!end) end = p + strlen(p);
            while (p < end && n < max) {
                const char *q = memchr(p, '"', (size_t)(end - p)), *r;
                unsigned char probe[16];
                int i;
                bool seen = false;
                if (!q) break;
                r = memchr(q + 1, '"', (size_t)(end - q - 1));
                if (!r) break;
                if ((size_t)(r - q - 1) < sizeof(addr)) {
                    memcpy(addr, q + 1, (size_t)(r - q - 1));
                    addr[r - q - 1] = 0;
                    if (inet_pton(AF_INET, addr, probe) == 1 || inet_pton(AF_INET6, addr, probe) == 1) {
                        for (i = 0; i < n && !seen; i++) seen = !strcmp(out[i], addr);
                        if (!seen) mg_strlcpy(out[n++], addr, sizeof(out[0]));
                    }
                }
                p = r + 1;
            }
        }
        closedir(d);
    }
    return n;
}
#endif

/* The name servers of /etc/resolv.conf, in its order, each once. */
#if defined(__QNXNTO__)
/*
 * QNX keeps what resolv.conf would say in a string of the system's (confstr(_CS_RESOLVE), as getconf prints it): its lines in one, a space written as `_` --
 * "nameserver_192.168.1.1", "domain_x_nameserver_10.0.0.1". BlackBerry 10 has it of the network in use, and an app may read it.
 */
int mg_net_dns_servers(char (*out)[48], int max)
{
    char all[1024], *p, *next;
    int n = 0, i;
    bool named = false;
    all[0] = 0;
    confstr(_CS_RESOLVE, all, sizeof(all));
    all[sizeof(all) - 1] = 0;
    for (p = all; p && *p && n < max; p = next) {
        unsigned char probe[16];
        bool seen = false;
        const size_t len = strcspn(p, "_ \t\r\n");
        next = p[len] ? p + len + 1 : NULL;
        p[len] = 0;
        if (!*p) continue;
        if (!strcmp(p, "nameserver")) {
            named = true;
            continue;
        }
        if (named && strlen(p) < sizeof(out[0]) && (inet_pton(AF_INET, p, probe) == 1 || inet_pton(AF_INET6, p, probe) == 1)) {
            for (i = 0; i < n && !seen; i++) seen = !strcmp(out[i], p);
            if (!seen) mg_strlcpy(out[n++], p, sizeof(out[0]));
        }
        named = false;
    }
    /* (None there: the networking service's word of them, interface by interface.) */
    return n ? n : qnx_dns_servers(out, max);
}
#else
int mg_net_dns_servers(char (*out)[48], int max)
{
    char line[256];
    int n = 0, i;
    FILE *f = fopen("/etc/resolv.conf", "r");
#if defined(MG_HOST_ANDROID)
    /* (A phone has none: its properties name them.) */
    if (!f) return mg_android_dns_servers(out, max);
#endif
    if (!f) return 0;
    while (n < max && fgets(line, sizeof(line), f)) {
        char addr[64];
        unsigned char probe[16];
        bool seen = false;
        if (sscanf(line, " nameserver %63s", addr) != 1) continue;
        if (inet_pton(AF_INET, addr, probe) != 1 && inet_pton(AF_INET6, addr, probe) != 1) continue;
        for (i = 0; i < n && !seen; i++) seen = !strcmp(out[i], addr);
        if (!seen) mg_strlcpy(out[n++], addr, sizeof(out[0]));
    }
    fclose(f);
    return n;
}
#endif

#if defined(__QNXNTO__)
/* What an interface of BlackBerry 10's is, by its driver's name (the order the phone prefers them in: priority of /pps/services/networking/status_public). */
static int kind_of_driver(const char *name)
{
    static const struct { const char *begins; int kind; } known[] = {
        { "bcm", MG_IF_WIFI }, { "tiw", MG_IF_WIFI }, { "wlan", MG_IF_WIFI }, { "ath", MG_IF_WIFI }, { "msm", MG_IF_CELLULAR }, { "bb", MG_IF_CELLULAR },
        { "ppp", MG_IF_CELLULAR }, { "asix", MG_IF_ETHERNET }, { "smsc", MG_IF_ETHERNET }, { "ecm", MG_IF_ETHERNET }, { "ncm", MG_IF_ETHERNET },
        { "rndis", MG_IF_ETHERNET }, { "ipsec", MG_IF_TUNNEL }, { "openvpn", MG_IF_TUNNEL }, { "anyconnect", MG_IF_TUNNEL },
    };
    size_t i;
    for (i = 0; i < MG_COUNT(known); i++)
        if (!strncmp(name, known[i].begins, strlen(known[i].begins))) return known[i].kind;
    return -1;
}

/* A link's own IPv6 address as the kernel hands it out has the interface's number in its second pair of bytes (KAME's way): a scope's, not the address's. */
static void scope_taken_out(struct sockaddr_in6 *a)
{
    if (a->sin6_addr.s6_addr[0] != 0xfe || (a->sin6_addr.s6_addr[1] & 0xc0) != 0x80 || !(a->sin6_addr.s6_addr[2] | a->sin6_addr.s6_addr[3])) return;
    if (!a->sin6_scope_id) a->sin6_scope_id = (uint32_t)a->sin6_addr.s6_addr[2] << 8 | a->sin6_addr.s6_addr[3];
    a->sin6_addr.s6_addr[2] = a->sin6_addr.s6_addr[3] = 0;
}
#endif

static int interfaces_now(mg_netif *out, int max)
{
    struct ifaddrs *list = NULL, *ifa;
    char names[64][IF_NAMESIZE];
    int n = 0, i, probe;
    if (getifaddrs(&list) != 0) return -1;
    probe = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
    for (ifa = list; ifa; ifa = ifa->ifa_next) {
        mg_netif *f = NULL;
        if (!ifa->ifa_name) continue;
        for (i = 0; i < n && i < (int)MG_COUNT(names); i++)
            if (!strcmp(names[i], ifa->ifa_name)) break;
        if (i < n && i < max) f = &out[i];
        if (i == n) {
            if (n < (int)MG_COUNT(names)) mg_strlcpy(names[n], ifa->ifa_name, IF_NAMESIZE);
            if (n < max) {
                struct ifreq rq;
                f = &out[n];
                memset(f, 0, sizeof(*f));
                f->index = if_nametoindex(ifa->ifa_name);
                if (ifa->ifa_flags & IFF_LOOPBACK) f->kind = MG_IF_LOOPBACK;
                else if (!strncmp(ifa->ifa_name, "wl", 2)) f->kind = MG_IF_WIFI;
                else if (!strncmp(ifa->ifa_name, "eth", 3) || !strncmp(ifa->ifa_name, "en", 2)) f->kind = MG_IF_ETHERNET;
                else if (!strncmp(ifa->ifa_name, "rmnet", 5) || !strncmp(ifa->ifa_name, "wwan", 4)) f->kind = MG_IF_CELLULAR;
                else if (!strncmp(ifa->ifa_name, "tun", 3) || !strncmp(ifa->ifa_name, "tap", 3) || !strncmp(ifa->ifa_name, "sit", 3)) f->kind = MG_IF_TUNNEL;
                else f->kind = MG_IF_OTHER;
#if defined(__QNXNTO__)
                if (kind_of_driver(ifa->ifa_name) >= 0) f->kind = kind_of_driver(ifa->ifa_name);
#endif
                if (ifa->ifa_flags & IFF_UP) f->flags |= MG_IFF_UP;
                if (ifa->ifa_flags & IFF_RUNNING) f->flags |= MG_IFF_RUNNING;
                if (ifa->ifa_flags & IFF_MULTICAST) f->flags |= MG_IFF_MULTICAST;
                if (ifa->ifa_flags & IFF_BROADCAST) f->flags |= MG_IFF_BROADCAST;
                if (ifa->ifa_flags & IFF_POINTOPOINT) f->flags |= MG_IFF_POINTOPOINT;
                memset(&rq, 0, sizeof(rq));
                mg_strlcpy(rq.ifr_name, ifa->ifa_name, sizeof(rq.ifr_name));
                f->mtu = probe >= 0 && ioctl(probe, SIOCGIFMTU, &rq) == 0 ? (u32)rq.ifr_mtu : 1500;
            }
            n++;
        }
        if (!f || !ifa->ifa_addr) continue;
#if defined(__QNXNTO__)
        if (ifa->ifa_addr->sa_family == AF_LINK) {
            /* BSD link-level address: sockaddr_dl, the hardware address at LLADDR() of length sdl_alen (net/if_dl.h). */
            const struct sockaddr_dl *dl = (const struct sockaddr_dl *)ifa->ifa_addr;
            if (dl->sdl_alen > 0 && (size_t)dl->sdl_alen <= sizeof(f->hw)) {
                memcpy(f->hw, CLLADDR(dl), dl->sdl_alen);
                f->hw_len = dl->sdl_alen;
            }
        } else if (f->naddrs < MG_NETIF_ADDRS) {
#else
        if (ifa->ifa_addr->sa_family == AF_PACKET) {
            const struct sockaddr_ll *ll = (const struct sockaddr_ll *)ifa->ifa_addr;
            if (ll->sll_halen > 0 && ll->sll_halen <= sizeof(f->hw)) {
                memcpy(f->hw, ll->sll_addr, ll->sll_halen);
                f->hw_len = ll->sll_halen;
            }
        } else if (f->naddrs < MG_NETIF_ADDRS) {
#endif
            mg_sockaddr a;
#if defined(__QNXNTO__)
            if (ifa->ifa_addr->sa_family == AF_INET6) scope_taken_out((struct sockaddr_in6 *)ifa->ifa_addr);
#endif
            addr_from_native(ifa->ifa_addr, ifa->ifa_addr->sa_family == AF_INET6 ? sizeof(struct sockaddr_in6) : sizeof(struct sockaddr_in), &a);
            if (!a.family) continue;
            f->addrs[f->naddrs].addr = a;
            f->addrs[f->naddrs].prefix = prefix_of(ifa->ifa_netmask, ifa->ifa_addr ? ifa->ifa_addr->sa_family : 0);
            f->naddrs++;
        }
    }
    if (probe >= 0) close(probe);
    freeifaddrs(list);
    return n;
}

/*
 * The interfaces as they were at most a second ago, as on Windows (mg_host_win32.c): each listing is getifaddrs, an
 * if_nametoindex and an ioctl an interface, and what an app asks of them asks for the whole list (if_nametoindex,
 * NetworkInterface) -- Play Store's main thread spent up to a third of its native time in if_nametoindex and ioctlFlags
 * on the Leap while it started. An interface that comes or goes is seen a second later at most.
 */
#define IFS_KEPT 64
static pthread_mutex_t g_ifs_lock = PTHREAD_MUTEX_INITIALIZER;
static mg_netif g_ifs[IFS_KEPT];
static int g_nifs = -1;
static u64 g_ifs_at;

int mg_net_interfaces(mg_netif *out, int max)
{
    u64 now = mg_time_monotonic_ns();
    int n;
    pthread_mutex_lock(&g_ifs_lock);
    if (g_nifs < 0 || now - g_ifs_at >= 1000000000ull) {
        g_nifs = interfaces_now(g_ifs, IFS_KEPT);
        g_ifs_at = now;
    }
    n = g_nifs;
    if (n > 0 && max > 0) memcpy(out, g_ifs, sizeof(mg_netif) * (size_t)(n < max ? (n < IFS_KEPT ? n : IFS_KEPT) : (max < IFS_KEPT ? max : IFS_KEPT)));
    /* (A failure is asked about again the next time.) */
    if (n < 0) g_nifs = -1;
    pthread_mutex_unlock(&g_ifs_lock);
    /* (More than are kept, for a caller that has room for more: listed for it.) */
    if (n > IFS_KEPT && max > IFS_KEPT) n = interfaces_now(out, max);
    return n;
}

/* ------------------------------------------------------ host shared libraries */

void *mg_dl_open(const char *name) { return dlopen(name, RTLD_NOW | RTLD_LOCAL); }
void *mg_dl_sym(void *lib, const char *name) { return dlsym(lib, name); }
void *mg_dl_open_file(const char *path) { return dlopen(path, RTLD_NOW | RTLD_LOCAL); }
bool mg_host_setenv(const char *name, const char *value) { return setenv(name, value, 1) == 0; }
bool mg_host_getenv(const char *name, char *out, size_t size)
{
    const char *value = getenv(name);
    if (!value || !size) return false;
    mg_strlcpy(out, value, size);
    return true;
}
/* (No DLL of the host's own here has a C runtime of its own to give a standard error to.) */
bool mg_host_stderr_to_log_begin(const char *prefix) { (void)prefix; return false; }
void mg_host_stderr_to_log_end(void) {}
void mg_host_stderr_watch(void (*fn)(const char *line)) { (void)fn; }
void mg_host_exception_counts(u32 out[MG_EXC_KINDS]) { memset(out, 0, sizeof(u32) * MG_EXC_KINDS); }
bool mg_host_core_clocks(char *out, size_t size) { (void)out; (void)size; return false; }

bool mg_host_module_at(mg_addr address, char *name, size_t size, mg_addr *base)
{
    Dl_info info;
    const char *file;
    if (!dladdr((void *)address, &info) || !info.dli_fname) return false;
    file = strrchr(info.dli_fname, '/');
    snprintf(name, size, "%s", file ? file + 1 : info.dli_fname);
    if (base) *base = (mg_addr)info.dli_fbase;
    return true;
}

bool mg_host_export_near(mg_addr address, char *name, size_t size, mg_addr *at)
{
    Dl_info info;
    if (!size || !dladdr((void *)address, &info) || !info.dli_sname || !info.dli_saddr) return false;
#if defined(__QNX__)
    {
        /*
         * (By way of the system, which says no where nothing is: for some places in its own libraries QNX's dladdr gives a name that lies
         * outside all memory. The run's last lines, with where the processor's time went, ended the app so.)
         */
        const int as = open("/proc/self/as", O_RDONLY | O_CLOEXEC);
        const ssize_t got = as < 0 ? -1 : pread64(as, name, size - 1, (off64_t)(mg_addr)info.dli_sname);
        if (as >= 0) close(as);
        if (got <= 0) return false;
        name[got] = 0;
        if (!name[0]) return false;
        if (at) *at = (mg_addr)info.dli_saddr;
        return true;
    }
#endif
    snprintf(name, size, "%s", info.dli_sname);
    if (at) *at = (mg_addr)info.dli_saddr;
    return true;
}

bool mg_host_module_stamp(mg_addr address, u32 *stamp)
{
    (void)address;
    (void)stamp;
    return false;
}

bool mg_host_repair_known_fault(mg_fault *f)
{
#if defined(__QNXNTO__) && MG_ARCH_ARM32
    /* OpenGL ES with no context current: what it does on Android, nothing (mg_gl_lost.h). */
    static volatile mg_addr known;             /* where such a call comes back to: an app may make many */
    const mg_addr lr = f->kind == MG_FAULT_ACCESS && f->regs && f->regs[15] == 0 ? f->regs[14] : 0;
    char module[96];
    mg_addr base;
    if ((lr & 1) && (lr == known || (mg_host_module_at(lr, module, sizeof(module), &base) && mg_gl_lost_call(f->regs, module, *(const u16 *)(lr - 3))))) {
        f->regs[0] = f->regs[1] = 0;
        mg_fault_resume_at(f, lr);
        if (known != lr) {
            known = lr;
            mg_info("gl: a thread with no context current calls OpenGL ES: nothing is done and it is given 0, as on Android, where BlackBerry 10's library calls a null pointer (said once)");
        }
        return true;
    }
#endif
    (void)f;
    return false;
}

bool mg_host_module_dump(const char *name, const char *path, mg_addr *base, size_t *size)
{
    (void)name; (void)path; (void)base; (void)size;
    return false;
}

bool mg_host_probe_breakpoints(char *out, size_t size)
{
    snprintf(out, size, "not probed on this host");
    return false;
}

bool mg_host_probe_fork(const char *dir, const char *shared_dir, char *out, size_t size)
{
    (void)dir; (void)shared_dir;
    snprintf(out, size, "not probed on this host: fork(2) is the host's own here\n");
    return false;
}

/* ------------------------------------------------------------------- misc */

bool mg_host_address_space(u32 *free_mb, u32 *largest_free_mb, u32 *reserved_mb, u32 *committed_mb)
{
    (void)free_mb; (void)largest_free_mb; (void)reserved_mb; (void)committed_mb;
    return false;
}

/* (The addresses kept in reserve, mg_host.h: anywhere here, the tests' own -- the space is not walked -- reserved with no access.) */
#define RESERVES 4
static struct {
    void *at;
    u32 mb;                     /* (its whole megabytes) */
    size_t size;
} g_reserves[RESERVES];
static u32 g_reserve_count, g_reserve_mb;
static pthread_mutex_t g_reserve_lock = PTHREAD_MUTEX_INITIALIZER;

static bool reserve_take_locked(u32 mb, bool again)
{
    void *p;
    int i;
    if (!mb || mb >= 1024) return false;
    for (i = 0; i < RESERVES && g_reserves[i].at; i++) { }
    if (i == RESERVES) return false;
    p = mmap(NULL, (size_t)mb << 20, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA, -1, 0);
    if (p == MAP_FAILED) return false;
    g_reserves[i].at = p;
    g_reserves[i].mb = mb;
    g_reserves[i].size = (size_t)mb << 20;
    mg_info("host: %u MB of addresses kept in reserve%s at %p: given to an allocation that finds no room, and it is tried again there",
            (unsigned)mb, again ? " again" : "", p);
    return true;
}

void mg_host_reserve_want(u32 count, u32 mb)
{
    pthread_mutex_lock(&g_reserve_lock);
    g_reserve_count = count > RESERVES ? RESERVES : count;
    g_reserve_mb = mb;
    pthread_mutex_unlock(&g_reserve_lock);
}

u32 mg_host_reserve_refill(void)
{
    static bool given_once;
    u32 held = 0, taken = 0;
    int i;
    pthread_mutex_lock(&g_reserve_lock);
    for (i = 0; i < RESERVES; i++) held += g_reserves[i].at != NULL;
    while (held + taken < g_reserve_count && reserve_take_locked(g_reserve_mb, given_once)) taken++;
    given_once = true;
    pthread_mutex_unlock(&g_reserve_lock);
    return taken;
}

bool mg_host_reserve_take(u32 mb)
{
    bool ok;
    pthread_mutex_lock(&g_reserve_lock);
    ok = reserve_take_locked(mb, false);
    pthread_mutex_unlock(&g_reserve_lock);
    return ok;
}

bool mg_host_reserve_free_for(u64 bytes, const char *why)
{
    const u32 want = (u32)((bytes + ((u64)8 << 20) + ((u64)8 << 20) - 1) >> 23) * 8;
    u32 mb = 0, left = 0;
    int i, pick = -1;
    void *p = NULL;
    pthread_mutex_lock(&g_reserve_lock);
    for (i = 0; i < RESERVES; i++)
        if (g_reserves[i].at && g_reserves[i].size >= bytes && (pick < 0 || g_reserves[i].size < g_reserves[pick].size)) pick = i;
    if (g_reserve_count && want > g_reserve_mb && want < 1024) g_reserve_mb = want;
    if (pick >= 0) {
        p = g_reserves[pick].at;
        mb = g_reserves[pick].mb;
        munmap(p, g_reserves[pick].size);
        memset(&g_reserves[pick], 0, sizeof(g_reserves[pick]));
    }
    for (i = 0; i < RESERVES; i++) left += g_reserves[i].mb;
    pthread_mutex_unlock(&g_reserve_lock);
    if (!p) return false;
    mg_info("host: %u MB of addresses kept in reserve given back for %s (%llu KB); %u MB still kept", (unsigned)mb, why ? why : "an allocation",
            (unsigned long long)(bytes >> 10), (unsigned)left);
    return true;
}

/* (As Windows': the block at the reserve's top, made accessible where it lies; the whole megabytes below kept, the rest unmapped.) */
void *mg_host_reserve_carve(u64 bytes, const char *why)
{
    const u64 size = (bytes + 0xFFFF) & ~(u64)0xFFFF;
    const u32 want = (u32)((bytes + ((u64)8 << 20) + ((u64)8 << 20) - 1) >> 23) * 8;
    u32 mb = 0, rest_mb = 0, left = 0;
    int i, pick = -1;
    u8 *at = NULL, *p = NULL;
    if (!bytes) return NULL;
    pthread_mutex_lock(&g_reserve_lock);
    for (i = 0; i < RESERVES; i++)
        if (g_reserves[i].at && ((u64)g_reserves[i].mb << 20) >= size && (pick < 0 || g_reserves[i].mb < g_reserves[pick].mb)) pick = i;
    if (g_reserve_count && want > g_reserve_mb && want < 1024) g_reserve_mb = want;
    if (pick >= 0) {
        at = (u8 *)g_reserves[pick].at;
        mb = g_reserves[pick].mb;
        if (g_reserves[pick].size > (size_t)mb << 20) munmap(at + ((size_t)mb << 20), g_reserves[pick].size - ((size_t)mb << 20));
        p = at + ((size_t)mb << 20) - (size_t)size;
        rest_mb = (u32)((((u64)mb << 20) - size) >> 20);
        if (mprotect(p, (size_t)size, PROT_READ | PROT_WRITE) != 0) {
            munmap(at, (size_t)mb << 20);
            p = NULL;
            rest_mb = 0;
        } else if ((u8 *)at + ((size_t)rest_mb << 20) < p) {
            munmap(at + ((size_t)rest_mb << 20), (size_t)(p - (at + ((size_t)rest_mb << 20))));
        }
        g_reserves[pick].at = rest_mb ? at : NULL;
        g_reserves[pick].mb = rest_mb;
        g_reserves[pick].size = (size_t)rest_mb << 20;
    }
    for (i = 0; i < RESERVES; i++) left += g_reserves[i].mb;
    pthread_mutex_unlock(&g_reserve_lock);
    if (!at) return NULL;
    mg_info("host: %u MB of addresses kept in reserve given to %s (%llu KB), at its top: %u MB of it kept in reserve still, %u MB in all",
            (unsigned)mb, why ? why : "an allocation", (unsigned long long)(bytes >> 10), (unsigned)rest_mb, (unsigned)left);
    return p;
}

bool mg_host_reserve_keep(void *at, size_t size)
{
    int i, held = 0, slot = -1;
    u64 all = size, most;
    void *p = NULL;
    pthread_mutex_lock(&g_reserve_lock);
    for (i = 0; i < RESERVES; i++) {
        held += g_reserves[i].at != NULL;
        all += g_reserves[i].size;
        if (slot < 0 && !g_reserves[i].at) slot = i;
    }
    /* (As Windows' has it: no more in all than there are to be, and a place bigger than all that are held instead of them.) */
    most = (u64)g_reserve_count * ((u64)g_reserve_mb + 8) << 20;
    if (slot >= 0 && held < (int)g_reserve_count && size >= (size_t)1 << 20 && size <= most && (all <= most || size > all - size)) p = mg_mem_reserve_at(at, size);
    for (i = 0; i < RESERVES && p && all > most; i++) {
        if (!g_reserves[i].at) continue;
        mg_mem_release(g_reserves[i].at, g_reserves[i].size);
        memset(&g_reserves[i], 0, sizeof(g_reserves[i]));
    }
    if (p) {
        g_reserves[slot].at = p;
        g_reserves[slot].mb = (u32)(size >> 20);
        g_reserves[slot].size = size;
    }
    pthread_mutex_unlock(&g_reserve_lock);
    return p != NULL;
}

/* (The free stretches are not known here: those held stay as they are.) */
void mg_host_reserve_hold(u64 bytes) { (void)bytes; }
void mg_host_reserve_test_range(void *lo, void *hi) { (void)lo; (void)hi; }

u32 mg_host_reserve_held(u32 *count)
{
    u32 mb = 0, n = 0;
    int i;
    pthread_mutex_lock(&g_reserve_lock);
    for (i = 0; i < RESERVES; i++)
        if (g_reserves[i].at) {
            mb += g_reserves[i].mb;
            n++;
        }
    pthread_mutex_unlock(&g_reserve_lock);
    if (count) *count = n;
    return mb;
}

u32 mg_thread_live_count(void) { return 0; }

bool mg_host_address_census(mg_host_address_kinds *k, mg_address_whose_fn whose)
{
    (void)k;
    (void)whose;
    return false;
}

u64 mg_host_reserved_in(const void *base, size_t size)
{
    (void)base;
    (void)size;
    return 0;
}

u64 mg_host_combined_bytes(u32 *count)
{
    if (count) *count = 0;
    return 0;
}

bool mg_host_gpu_memory(void *device, u32 *budget_mb, u32 *used_mb)
{
    (void)device; (void)budget_mb; (void)used_mb;
    return false;
}

bool mg_host_gpu_adapter(char *name, size_t size, u32 *vendor)
{
    if (size) name[0] = 0;
    *vendor = 0;
    return false;
}

bool mg_host_keyed_mutex(void *mutex, bool acquire, u32 ms)
{
    (void)mutex; (void)acquire; (void)ms;
    return false;
}
void *mg_host_d3d11_shared_texture(void *device, int width, int height, void **handle, void **mutex)
{
    (void)device; (void)width; (void)height;
    *handle = *mutex = NULL;
    return NULL;
}
void mg_host_d3d11_texture_free(void *texture, void *mutex) { (void)texture; (void)mutex; }

bool mg_host_free_stretches(u32 *mb, int n)
{
    (void)mb; (void)n;
    return false;
}

void mg_host_set_address_whose(mg_address_whose_fn whose) { (void)whose; }

void mg_host_address_map(const char *why, bool always)
{
    (void)why; (void)always;
}

u32 mg_host_d3d11_removed_reason(void *device)
{
    (void)device;
    return 0;
}

bool mg_host_d3d11_options(void *device, bool *constant_buffer_offsets, bool *constant_buffer_partial_updates)
{
    (void)device;
    *constant_buffer_offsets = *constant_buffer_partial_updates = false;
    return false;
}

int mg_host_d3d11_feature_level(void *device)
{
    (void)device;
    return 0;
}

int mg_host_d3d11_hardware_level(void) { return 0; }

#if defined(__QNXNTO__)
/*
 * Random numbers, on QNX: ChaCha20 (RFC 8439's block function) run by a key of the system's, 512 bytes at a time, of which the first 32 are the
 * next key and what is given out is erased as it is -- as OpenBSD's arc4random gives them. The system's own are a message to a process of
 * its, 7 ms each while an app starts, and Android's BoringSSL asks for some in each of its calls. The key takes in 32 bytes of the
 * system's anew after every megabyte and in a copy of the process.
 */
void mg_chacha20_block(const u32 in[16], u8 out[64])
{
    u32 x[16];
    int i;
#define ROTL(v, n) ((v) << (n) | (v) >> (32 - (n)))
#define QUARTER(a, b, c, d) \
    x[a] += x[b], x[d] = ROTL(x[d] ^ x[a], 16), x[c] += x[d], x[b] = ROTL(x[b] ^ x[c], 12), x[a] += x[b], x[d] = ROTL(x[d] ^ x[a], 8), x[c] += x[d], x[b] = ROTL(x[b] ^ x[c], 7)
    memcpy(x, in, sizeof(x));
    for (i = 0; i < 10; i++) {
        QUARTER(0, 4, 8, 12);
        QUARTER(1, 5, 9, 13);
        QUARTER(2, 6, 10, 14);
        QUARTER(3, 7, 11, 15);
        QUARTER(0, 5, 10, 15);
        QUARTER(1, 6, 11, 12);
        QUARTER(2, 7, 8, 13);
        QUARTER(3, 4, 9, 14);
    }
    for (i = 0; i < 16; i++) {
        const u32 v = x[i] + in[i];
        out[4 * i] = (u8)v, out[4 * i + 1] = (u8)(v >> 8), out[4 * i + 2] = (u8)(v >> 16), out[4 * i + 3] = (u8)(v >> 24);
    }
#undef QUARTER
#undef ROTL
}

static pthread_mutex_t g_random_lock = PTHREAD_MUTEX_INITIALIZER;
static bool system_random(u8 *buf, size_t n);
static bool own_random(u8 *buf, size_t n)
{
    enum { BLOCKS = 8, SIZE = 64 * BLOCKS, KEY = 32, SEED_EVERY = 1 << 20 };
    static u32 state[16] = { 0x61707865, 0x3320646e, 0x79622d32, 0x6b206574 };
    static u8 pool[SIZE];
    static size_t left, since;
    static u32 of_copy;
    static bool seeded;
    bool ok = true;
    int i;
    pthread_mutex_lock(&g_random_lock);
    while (n && ok) {
        if (!seeded || since >= SEED_EVERY || of_copy != g_copies) {
            u8 seed[KEY];
            ok = system_random(seed, sizeof(seed));
            if (!ok) break;
            for (i = 0; i < KEY; i++) state[4 + i / 4] ^= (u32)seed[i] << (8 * (i % 4));
            memset(seed, 0, sizeof(seed));
            left = since = 0;
            of_copy = g_copies;
            seeded = true;
        }
        if (!left) {
            for (i = 0; i < BLOCKS; i++) {
                mg_chacha20_block(state, pool + 64 * i);
                if (!++state[12]) state[13]++;
            }
            for (i = 0; i < KEY / 4; i++) memcpy(&state[4 + i], pool + 4 * i, 4);
            memset(pool, 0, KEY);
            left = SIZE - KEY;
        }
        {
            const size_t take = n < left ? n : left;
            u8 *from = pool + SIZE - left;
            memcpy(buf, from, take);
            memset(from, 0, take);
            buf += take;
            n -= take;
            left -= take;
            since += take;
        }
    }
    pthread_mutex_unlock(&g_random_lock);
    return ok;
}
#endif

/* (Open once and for good: an open costs an app of BlackBerry 10 half a millisecond to thirty, and Play Store's start asked for 73.) */
static int g_random_fd = -1;
static pthread_once_t g_random_once = PTHREAD_ONCE_INIT;
static void random_open(void) { g_random_fd = open("/dev/urandom", O_RDONLY | O_CLOEXEC); }

/* As much of it as the system gives: how much. */
static size_t system_random_part(u8 *buf, size_t n)
{
    size_t got = 0;
    int fd;
    pthread_once(&g_random_once, random_open);
    fd = g_random_fd;
    while (fd >= 0 && got < n) {
        ssize_t r = read(fd, buf + got, n - got);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) break;
        got += (size_t)r;
    }
    return got;
}
#if defined(__QNXNTO__)
static bool system_random(u8 *buf, size_t n) { return system_random_part(buf, n) == n; }
#endif

void mg_random(void *buf, size_t n)
{
    size_t got;
#if defined(__QNXNTO__)
    if (own_random((u8 *)buf, n)) return;
#endif
    got = system_random_part((u8 *)buf, n);
    for (; got < n; got++) ((u8 *)buf)[got] = (u8)rand();
}

void mg_host_print(const char *line)
{
    fputs(line, stderr);
    fputc('\n', stderr);
}

const char *mg_host_name(void)
{
#if defined(__QNXNTO__)
    return "qnx-arm";
#elif defined(__arm__)
    return "linux-arm";
#else
    return "linux";
#endif
}

/* A path's own descriptor plus one, as a foreign path's owner hands one out (mg_host.h): the tests' stand-in of the shell's storage. */
void *mg_host_open_handle(const char *path, int flags, int kind, int *err)
{
    int o = O_RDONLY, fd;
    if (kind == MG_FOREIGN_DIR) {
        o = O_RDONLY | O_DIRECTORY;
    } else if (kind == MG_FOREIGN_FILE) {
        if ((flags & MG_O_READ) && (flags & MG_O_WRITE)) o = O_RDWR;
        else if (flags & MG_O_WRITE) o = O_WRONLY;
        if (flags & MG_O_CREATE) o |= O_CREAT;
        if (flags & MG_O_TRUNC) o |= O_TRUNC;
        if (flags & MG_O_APPEND) o |= O_APPEND;
        if (flags & MG_O_EXCL) o |= O_EXCL;
    }
    fd = AGAIN(open(path, o | O_CLOEXEC, 0666));
    if (fd < 0) {
        switch (errno) {
        case ENOENT: *err = MG_E_NOENT; break;
        case EACCES: case EPERM: *err = MG_E_ACCESS; break;
        case EEXIST: *err = MG_E_EXIST; break;
        case ENOTDIR: *err = MG_E_NOTDIR; break;
        case EISDIR: *err = MG_E_ISDIR; break;
        default: *err = MG_E_IO; break;
        }
        return NULL;
    }
    /* The descriptor plus one, so that no descriptor is NULL. */
    return (void *)(intptr_t)(fd + 1);
}

/* ------------------------------------------------------------- processes */

/*
 * fork(2) itself, the host's: under qemu-user the emulator forks with the guest (it takes its own locks around it), and the
 * child has the calling thread alone, as Linux has it. Every descriptor is the child's (only exec closes the O_CLOEXEC
 * ones), and MAP_SHARED memory stays shared. A process is named by its pid; its memory is not reached from another here
 * (process_vm_readv is ENOSYS under qemu-user and /proc/<pid>/mem refused by Yama: bionic/mg_proc.c has the tracee do it).
 */
static pid_t g_parent_pid;

void *mg_shared_alloc(size_t size)
{
    void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

#if defined(__QNXNTO__)
/*
 * QNX has no futex: each counter has a mutex and a condition beside it, of the kind processes share, in memory the copies
 * have in common. A process killed with the mutex in its hand never lets go of it: it is asked for for 20 ms at most, the
 * counter is raised before, and who waits looks at it again every 100 ms, so that no wake is lost for longer.
 */
typedef struct proc_event {
    volatile i32 seq;
    pthread_mutex_t m;
    pthread_cond_t c;
} proc_event;
static proc_event *g_proc_events;
static int g_proc_nevents;

static struct timespec monotonic_in(u64 ns)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    ts.tv_sec += (time_t)(ns / 1000000000ull);
    ts.tv_nsec += (long)(ns % 1000000000ull);
    if (ts.tv_nsec >= 1000000000l) {
        ts.tv_nsec -= 1000000000l;
        ts.tv_sec++;
    }
    return ts;
}

bool mg_proc_events_make(int n)
{
    pthread_mutexattr_t ma;
    pthread_condattr_t ca;
    proc_event *e;
    int i;
    if (g_proc_events) return n <= g_proc_nevents;
    e = (proc_event *)mg_shared_alloc((size_t)n * sizeof(*e));
    if (!e) return false;
    pthread_mutexattr_init(&ma);
    pthread_mutexattr_setpshared(&ma, PTHREAD_PROCESS_SHARED);
    pthread_condattr_init(&ca);
    pthread_condattr_setpshared(&ca, PTHREAD_PROCESS_SHARED);
    pthread_condattr_setclock(&ca, CLOCK_MONOTONIC);
    for (i = 0; i < n; i++)
        if (pthread_mutex_init(&e[i].m, &ma) != 0 || pthread_cond_init(&e[i].c, &ca) != 0) break;
    pthread_mutexattr_destroy(&ma);
    pthread_condattr_destroy(&ca);
    if (i < n) {
        munmap(e, (size_t)n * sizeof(*e));
        return false;
    }
    g_proc_nevents = n;
    g_proc_events = e;
    return true;
}

u32 mg_proc_event_seq(int i) { return g_proc_events && i >= 0 && i < g_proc_nevents ? (u32)g_proc_events[i].seq : 0; }

void mg_proc_event_set(int i)
{
    struct timespec until;
    proc_event *e;
    bool held;
    if (!g_proc_events || i < 0 || i >= g_proc_nevents) return;
    e = &g_proc_events[i];
    __atomic_add_fetch(&e->seq, 1, __ATOMIC_SEQ_CST);
    until = monotonic_in(20000000ull);
    held = pthread_mutex_timedlock_monotonic(&e->m, &until) == 0;
    pthread_cond_broadcast(&e->c);
    if (held) pthread_mutex_unlock(&e->m);
}

bool mg_proc_event_wait(int i, u32 seq, u64 timeout_ns)
{
    u64 end;
    proc_event *e;
    if (!g_proc_events || i < 0 || i >= g_proc_nevents) {
        mg_sleep_ns(timeout_ns);
        return false;
    }
    e = &g_proc_events[i];
    if ((u32)e->seq != seq) return true;
    end = mg_time_monotonic_ns() + timeout_ns;
    {
        WAIT_BEGIN_ON(MG_WAIT_FUTEX, NULL, (const void *)&e->seq, NULL);
        while ((u32)e->seq == seq) {
            u64 now = mg_time_monotonic_ns(), left = now < end ? end - now : 0;
            struct timespec until;
            if (!left) break;
            if (left > 100000000ull) left = 100000000ull;
            until = monotonic_in(left);
            if (pthread_mutex_timedlock_monotonic(&e->m, &until) != 0) continue;
            if ((u32)e->seq == seq) pthread_cond_timedwait(&e->c, &e->m, &until);
            pthread_mutex_unlock(&e->m);
        }
        WAIT_END();
    }
    return (u32)e->seq != seq;
}

/*
 * This file's own locks across a copy. In the child any that another thread held would stay shut for good, and none is this
 * thread's to open (mg_lock_release, above): all are taken first -- by trying, all or none and again a moment later, so
 * that no order among them has to be known; every signal held back meanwhile, for the write watch's lock -- and made anew in
 * the child. The futexes' stand-ins too: a hundred threads and more take and let go of them all the time.
 */
static pthread_mutex_t *host_lock_at(int i)
{
    static pthread_mutex_t *const own[] = { &g_views_lock, &g_watch_mx, &g_stat_kept_lock, &g_held_lock, &g_pair_lock, &g_ifs_lock, &g_reserve_lock,
                                            &g_sleepers_lock, &g_written_lock, &g_ram_lock, &g_random_lock, &g_sync_lock, &g_next_lock };
    if (i < (int)MG_COUNT(own)) return own[i];
    i -= (int)MG_COUNT(own);
    if (i < AHEAD_LOCKS) return &g_ahead_lock[i];
    i -= AHEAD_LOCKS;
    if (!i--) return mg_known_forking();
    return i < FUTEX_LINES ? &g_futex[i].m : NULL;
}

/*
 * (As the layer's own, bionic/mg_proc.c: the one that was not to be had is waited for, and held as the others are tried. In the
 * kernel's queue, first of all by this thread's priority then: a look every now and then, a clock's tick of a millisecond apart
 * here, found one that others take again and again taken each time, for a second.)
 */
static int g_fork_not_had;             /* which that was the last time, for the log; -1: none */
static bool host_locks_take(void)
{
    const u64 start = mg_time_monotonic_ns();
    const struct timespec until = monotonic_in(1000000000ull);
    pthread_mutex_t *m;
    int i, first = -1, next;
    g_fork_not_had = -1;
    pthread_once(&g_futex_once, futex_setup);
    for (;;) {
        if (first >= 0 && pthread_mutex_timedlock_monotonic(host_lock_at(first), &until) != 0) return false;
        for (i = 0; (m = host_lock_at(i)) != NULL; i++)
            if (i != first && pthread_mutex_trylock(m) != 0) break;
        if (!m) return true;
        next = i;
        while (i-- > 0) if (i != first) pthread_mutex_unlock(host_lock_at(i));
        if (first >= 0) pthread_mutex_unlock(host_lock_at(first));
        g_fork_not_had = first = next;
        if (mg_time_monotonic_ns() - start > 1000000000ull) return false;
    }
}

static void host_locks_give(void)
{
    pthread_mutex_t *m;
    int i;
    for (i = 0; (m = host_lock_at(i)) != NULL; i++) pthread_mutex_unlock(m);
}

static void host_locks_anew(void)
{
    pthread_mutex_t *m;
    int i;
    for (i = 0; (m = host_lock_at(i)) != NULL; i++) pthread_mutex_init(m, NULL);
    /* (The sleepers' lines are the parent's threads', and so are the kernel's halves of their conditions: the child's are new.) */
    futex_setup();
    t_sleeper = NULL;
    g_sleepers_free = NULL;
    /* (Nor is there the thread that makes files lasting: the next to ask starts another.) */
    pthread_cond_init(&g_sync_wake, NULL);
    g_sync_thread = false;
    pthread_mutex_init(&g_smalls_lock, NULL);
    pthread_cond_init(&g_smalls_wake, NULL);
    g_smalls_thread = g_smalls_rests = false;
    pthread_cond_init(&g_next_wake, NULL);
    pthread_cond_init(&g_next_done, NULL);
    g_next_line = NULL;
    g_next_thread = false;
}

/* The places of the files open to be written, the kernel's again before the process is copied: they are the copy's and the parent's together, as Linux has them. */
static void places_give(void)
{
    mg_file *f;
    pthread_mutex_lock(&g_written_lock);
    for (f = g_written; f; f = f->next) {
        if (!f->own) continue;
        place_take(f);
        if (f->own) {
            if (HOLDS(f)) held_out(f);
            lseek(f->fd, (off_t)f->ram_at, SEEK_SET);
            f->own = false;
        }
        pthread_mutex_unlock(&f->place_lock);
    }
    pthread_mutex_unlock(&g_written_lock);
}

/*
 * fork(2) of QNX: the child has the calling thread alone, whatever the parent has, and what MAP_SHARED maps stays shared; its
 * private memory is a copy. A process needs the ability PROCMGR_AID_FORK for it, which it may give itself.
 */
static u32 g_fork_ms[3];               /* of the last copy: the files' places given, the locks had, the copy itself */
static pid_t fork_host(bool *locks)
{
    const u64 t0 = mg_time_monotonic_ns();
    u64 t1, t2;
    sigset_t all, old;
    pid_t pid;
    int err, tries;
    procmgr_ability(0, PROCMGR_ADN_ROOT | PROCMGR_AOP_ALLOW | PROCMGR_AID_FORK, PROCMGR_ADN_NONROOT | PROCMGR_AOP_ALLOW | PROCMGR_AID_FORK,
                    PROCMGR_AID_EOL);
    sigfillset(&all);
    places_give();
    pthread_sigmask(SIG_BLOCK, &all, &old);
    t1 = mg_time_monotonic_ns();
    *locks = host_locks_take();
    t2 = mg_time_monotonic_ns();
    /*
     * (A descriptor another thread closes as QNX gives the child its own: EBADF, and no copy. Again, a moment later. But not for long: each try is as much work as a copy, a third of a second
     * of an app like TikTok Lite, and every other thread stands -- the one that is in the midst of closing among them. Twenty of them in a row were seven seconds without a picture or a sound,
     * and no copy at the end. Then the caller has it: mg_host_fork's -2.)
     */
    for (tries = 0; (pid = fork()) < 0 && (errno == EBADF || errno == EINTR) && tries < 20 && mg_time_monotonic_ns() - t2 < 300000000ull; tries++) mg_sleep_ns(1000000ull);
    err = errno;
    if (pid == 0) {
        g_is_copy = true;
        g_copies++;
        host_locks_anew();
        mg_known_copied(*locks);
    } else {
        if (*locks) host_locks_give();
        g_fork_ms[0] = (u32)((t1 - t0) / 1000000u);
        g_fork_ms[1] = (u32)((t2 - t1) / 1000000u);
        g_fork_ms[2] = (u32)((mg_time_monotonic_ns() - t2) / 1000000u);
    }
    pthread_sigmask(SIG_SETMASK, &old, NULL);
    errno = err;
    return pid;
}
#define WAIT_ALL 0
#else
#define WAIT_ALL __WALL
static volatile i32 *g_proc_words;
static int g_proc_nwords;

bool mg_proc_events_make(int n)
{
    if (g_proc_words) return n <= g_proc_nwords;
    g_proc_words = (volatile i32 *)mg_shared_alloc((size_t)n * sizeof(i32));
    if (!g_proc_words) return false;
    g_proc_nwords = n;
    return true;
}

u32 mg_proc_event_seq(int i) { return g_proc_words && i >= 0 && i < g_proc_nwords ? (u32)g_proc_words[i] : 0; }

void mg_proc_event_set(int i)
{
    if (!g_proc_words || i < 0 || i >= g_proc_nwords) return;
    __atomic_add_fetch(&g_proc_words[i], 1, __ATOMIC_SEQ_CST);
    syscall(SYS_futex, &g_proc_words[i], 1 /* FUTEX_WAKE, shared */, 0x7FFFFFFF, NULL, NULL, 0);
}

bool mg_proc_event_wait(int i, u32 seq, u64 timeout_ns)
{
    if (!g_proc_words || i < 0 || i >= g_proc_nwords) {
        mg_sleep_ns(timeout_ns);
        return false;
    }
    if ((u32)g_proc_words[i] != seq) return true;
    mg_futex_wait(&g_proc_words[i], (i32)seq, timeout_ns ? timeout_ns : 1);
    return (u32)g_proc_words[i] != seq;
}
static pid_t fork_host(bool *locks)
{
    *locks = true;
    return fork();
}
#endif

void mg_host_fork_started(void) {}

int mg_host_fork(mg_hproc *child, u32 *host_id, char *why, size_t size)
{
    bool locks = false;
    pid_t parent = getpid(), pid = fork_host(&locks);
    if (pid < 0) {
        const int e = errno;
        snprintf(why, size, "fork: %s", strerror(e));
#if defined(__QNXNTO__)
        if (e == EBADF || e == EINTR) return -2;
#endif
        return -1;
    }
#if defined(__QNXNTO__)
    if (pid > 0 && g_fork_ms[0] + g_fork_ms[1] + g_fork_ms[2] >= 300)
        mg_info("fork: a slow copy: the places of the files being written given %u ms, the host's locks had %u (number %d last), the heap's and the copy itself %u", g_fork_ms[0], g_fork_ms[1],
                g_fork_not_had, g_fork_ms[2]);
#endif
    if (!locks && pid > 0) mg_warn("fork: the host's own locks were not all to be had in 1 s: the copy has them anew all the same");
    if (pid == 0) {
        mg_thread *t = t_current, *o;
        g_parent_pid = parent;
        for (o = g_list; o; o = o->list_next)
            if (o != t) o->gone = 1;
        pthread_rwlock_init(&g_list_lock, NULL);
        g_list = NULL;
        if (t && t->listed) {
            t->list_prev = t->list_next = NULL;
            g_list = t;
        }
        if (t) {
            t->t = pthread_self();
            thread_note(t);
            /* (One of the parent's may have been about to stop it.) */
            t->holders = 0;
            t->interrupt_sent = 0;             /* (one on its way to the parent's thread is not to the copy's) */
            t->stops_locked = 0;
        }
        return 0;
    }
    *child = (mg_hproc)pid;
    *host_id = (u32)pid;
    return 1;
}

mg_hproc mg_host_parent(void) { return (mg_hproc)g_parent_pid; }
u32 mg_host_pid(void) { return (u32)getpid(); }

bool mg_hproc_read(mg_hproc p, mg_addr at, void *buf, size_t n)
{
    (void)p; (void)at; (void)buf; (void)n;
    return false;
}

bool mg_hproc_write(mg_hproc p, mg_addr at, const void *buf, size_t n)
{
    (void)p; (void)at; (void)buf; (void)n;
    return false;
}

bool mg_hproc_ended(mg_hproc p, u64 timeout_ns, int *status)
{
    u64 end = mg_time_monotonic_ns() + timeout_ns;
    for (;;) {
        int st = 0;
        pid_t r = waitpid((pid_t)p, &st, WNOHANG | WAIT_ALL);
        if (r == (pid_t)p) {
            *status = st;
            return true;
        }
        /* (Not a child of this process's: gone when a signal cannot reach it.) */
        if (r < 0 && errno == ECHILD && kill((pid_t)p, 0) < 0 && errno == ESRCH) {
            *status = 0;
            return true;
        }
        if (mg_time_monotonic_ns() >= end) return false;
        mg_sleep_ns(1000000ull);
    }
}

bool mg_hproc_kill(mg_hproc p, int status)
{
    int sig = (status & 0x7f) ? (status & 0x7f) : SIGKILL;
    return p && kill((pid_t)p, sig) == 0;
}

/* (A child of this process's that has ended, or is ending, reaped here, as its parent's wait reaps it on Linux.) */
void mg_hproc_close(mg_hproc p)
{
    int i;
    for (i = 0; p && i < 200; i++) {
        pid_t r = waitpid((pid_t)p, NULL, WNOHANG | WAIT_ALL);
        if (r != 0) break;
        mg_sleep_ns(5000000ull);
    }
}
mg_hproc mg_hproc_open(u32 host_id) { return (mg_hproc)host_id; }

void mg_host_exit_now(int status)
{
    HELD_FIRST();
    if ((status & 0x7f) == 0) _exit((status >> 8) & 0xff);
    signal(status & 0x7f, SIG_DFL);
    kill(getpid(), status & 0x7f);
    _exit(128 + (status & 0x7f));
}

void mg_file_set_inherit(mg_file *f, bool on) { (void)f; (void)on; }
void mg_section_set_inherit(mg_section *s, bool on) { (void)s; (void)on; }

#endif /* !_WIN32 */

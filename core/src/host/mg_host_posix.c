/*
 * The host layer over POSIX: Linux, where the ARM32 build of the core runs
 * under qemu-arm so that the tests can execute guest code.
 */
#if !defined(_WIN32) && !defined(MG_CORE_ELF)

#if !defined(__QNXNTO__)
#ifndef _GNU_SOURCE
#define _GNU_SOURCE   /* glibc: exposes the *at() / GNU extensions. On QNX it
                       * HIDES POSIX.1-2008 decls, so define _QNX_SOURCE there. */
#endif
#endif
#define _FILE_OFFSET_BITS 64
#include "mg_host.h"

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
#include <sys/time.h>
#include <time.h>
#include <ucontext.h>
#include <unistd.h>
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
#include <sys/procfs.h>
#include <sys/procmgr.h>
#include <sys/iomsg.h>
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
/* No MAP_NORESERVE semantics on QNX; MAP_LAZY (back pages on first touch) is the closest fit for a bare reservation. */
#ifdef MAP_LAZY
#define MG_RESERVE_EXTRA MAP_LAZY
#else
#define MG_RESERVE_EXTRA 0
#endif
#else
#define MG_RESERVE_EXTRA MAP_NORESERVE
#endif

/* ---------------------------------------------------------------- memory */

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
#else
#define exec_abilities_once() ((void)0)
#endif

void *mg_mem_reserve(size_t size)
{
    void *p = mmap(NULL, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

/* Sections: an anonymous shared-memory object of that size (a memfd on Linux), viewed with mmap(MAP_SHARED). */
struct mg_section {
    int fd;
#if defined(__QNXNTO__)
    u64 size;
    bool on_file;                      /* moved to a file to be run (section_to_file) */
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

mg_section *mg_section_create(u64 size)
{
    mg_section *s;
    int fd;
    if (!size) return NULL;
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
    s = (mg_section *)calloc(1, sizeof(*s));
    if (!s) {
        close(fd);
        return NULL;
    }
    s->fd = fd;
#if defined(__QNXNTO__)
    s->size = size;
#endif
    return s;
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

void mg_section_unmap(void *base, size_t size)
{
    if (!base || !size) return;
#if defined(__QNXNTO__)
    view_remove(base);
#endif
    munmap(base, size);
    views_count(size, -1);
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

void *mg_mem_reserve_at(void *p, size_t size)
{
    /* A hint, which the kernel follows when the range is free; anything else is given back. */
    void *got = p ? mmap(p, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA, -1, 0) : MAP_FAILED;
    if (got == MAP_FAILED) return NULL;
    if (got != p) {
        munmap(got, size);
        return NULL;
    }
    return got;
}

bool mg_mem_commit(void *p, size_t size, int prot)
{
    exec_abilities_once();
    return mprotect(p, size, prot_of(prot)) == 0;
}

bool mg_mem_rwx(void) { exec_abilities_once(); return true; }

bool mg_mem_protect(void *p, size_t size, int prot)
{
    return mprotect(p, size, prot_of(prot)) == 0;
}

bool mg_mem_decommit(void *p, size_t size)
{
    void *q = mmap(p, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MG_RESERVE_EXTRA | MAP_FIXED, -1, 0);
    return q != MAP_FAILED;
}

bool mg_mem_protect_committed(void *p, size_t size, int prot) { return mg_mem_protect(p, size, prot); }
i64 mg_mem_committed(const void *p, size_t size)
{
    (void)p;
    (void)size;
    return -1;
}

size_t mg_mem_discard(void *p, size_t size, void (*fn)(u8 *at, size_t n, void *user), void *user)
{
    /* Decommitted as on Windows (no access until committed again, zero then), which is what the layer above is tried by. */
    if (fn) fn((u8 *)p, size, user);
    return mg_mem_decommit(p, size) ? size : 0;
}

static void (*g_before_system_write)(void *p, size_t size);
void mg_mem_set_before_system_write(void (*fn)(void *p, size_t size)) { g_before_system_write = fn; }

bool mg_mem_page_state(const void *p, bool *committed, int *prot)
{
    (void)p;
    (void)committed;
    (void)prot;
    return false;
}
#define BEFORE_SYSTEM_WRITE(p, n) do { if (g_before_system_write && (n)) g_before_system_write((p), (n)); } while (0)

void mg_mem_release(void *p, size_t size) { munmap(p, size); }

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
    void *p = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

/* (No write watch here: a caller takes every page for written.) */
void *mg_mem_alloc_watched(size_t size)
{
    (void)size;
    return NULL;
}

u32 mg_host_last_error(void) { return (u32)errno; }

int mg_mem_written_pages(void *p, size_t size, u32 *out, int max, bool reset)
{
    (void)p;
    (void)size;
    (void)out;
    (void)max;
    (void)reset;
    return -1;
}

static u64 (*g_limit)(void), (*g_usage)(void);
void mg_mem_set_probe(u64 (*limit)(void), u64 (*usage)(void)) { g_limit = limit; g_usage = usage; }
u64 mg_mem_limit(void) { return g_limit ? g_limit() : 0; }
u64 mg_mem_usage(void) { return g_usage ? g_usage() : 0; }

/* Not known here (the tests run on whatever machine), but through a test's probe. */
static u64 (*g_available_probe)(void);
void mg_mem_set_available_probe(u64 (*available)(void)) { g_available_probe = available; }
u64 mg_mem_available(void) { return g_available_probe ? g_available_probe() : 0; }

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
};

static MG_THREAD_LOCAL mg_thread *t_current;

static void (*volatile g_end_hook)(void);
void mg_thread_set_end_hook(void (*fn)(void)) { g_end_hook = fn; }

static void *thread_main(void *p)
{
    mg_thread *t = (mg_thread *)p;
    t_current = t;
    t->fn(t->arg);
    if (g_end_hook) g_end_hook();
    return NULL;
}

void mg_thread_runs_app_code(void) { }
bool mg_thread_set_priority(mg_thread *t, int level)
{
    (void)t;
    (void)level;
    return false;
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

mg_thread *mg_thread_current(void)
{
    if (!t_current) {
        t_current = (mg_thread *)mg_alloc(sizeof(*t_current));
        t_current->t = pthread_self();
    }
    return t_current;
}

/* A signal of the host's own carries the interruption; its handler looks at where the thread was. */
#define INTERRUPT_SIGNAL (SIGRTMIN + 6)
static void (*g_interrupt_fn)(void);
static bool (*g_interrupt_in_guest)(mg_addr pc);

static volatile i32 g_interrupts_asked, g_interrupts_done;
/* The patcher's word for a register (mg_guest_scratch_where, below with the guest thread pointer), which on_interrupt keeps. */
static __thread mg_addr g_guest_scratch __attribute__((tls_model("initial-exec")));

void mg_thread_interrupt_report(char *out, size_t size)
{
    snprintf(out, size, "%d asked for, %d found the thread in guest code", (int)g_interrupts_asked, (int)g_interrupts_done);
}

static void on_interrupt(int sig, siginfo_t *si, void *ctx)
{
    int saved = errno;
    (void)sig; (void)si;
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
        mg_atomic_add(&g_interrupts_done, 1);
        g_interrupt_fn();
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

static void on_suspend(int sig, siginfo_t *si, void *ctx)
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
    sigfillset(&wait_for);
    sigdelset(&wait_for, RESUME_SIGNAL);
    mg_atomic_xchg(&t->stopped, 1);
    while (!t->go_on) sigsuspend(&wait_for);
    mg_atomic_xchg(&t->stopped, 0);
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

bool mg_thread_suspend(mg_thread *t, mg_thread_regs *out)
{
    memset(out, 0, sizeof(*out));
    if (!t || pthread_equal(t->t, pthread_self())) return false;
    pthread_once(&g_suspend_once, suspend_setup);
    t->go_on = 0;
    if (pthread_kill(t->t, SUSPEND_SIGNAL) != 0) return false;
    /* (An interlocked read: the registers were saved before the flag was set.) */
    while (mg_atomic_cas(&t->stopped, 1, 1) != 1) sched_yield();
    *out = t->regs;
    return true;
}

void mg_thread_resume(mg_thread *t)
{
    if (!t) return;
    mg_atomic_xchg(&t->go_on, 1);
    if (pthread_kill(t->t, RESUME_SIGNAL) != 0) return;
    while (mg_atomic_cas(&t->stopped, 0, 0) != 0) sched_yield();
}

void mg_thread_suspend_report(char *out, size_t size) { snprintf(out, size, "registers as the signal's handler found them"); }

/* (x18 is nobody's here: mg_host.h.) */
void mg_thread_set_x18_report(void (*fn)(mg_addr pc, mg_addr x18, mg_addr teb, u32 thread, u32 stops)) { (void)fn; }

/* No hardware breakpoints here (ptrace's, another process's, are no use from inside): see mg_host.h. */
bool mg_breakpoints_available(void) { return false; }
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

/* (Whether it found the thread in guest code is not known here: true means only that it was asked.) */
bool mg_thread_interrupt(mg_thread *t)
{
    if (!t || !g_interrupt_fn) return false;
    mg_atomic_add(&g_interrupts_asked, 1);
    return pthread_kill(t->t, INTERRUPT_SIGNAL) == 0;
}

mg_thread *mg_thread_start(mg_thread_fn fn, void *arg, size_t stack_size, const char *name)
{
    mg_thread *t = (mg_thread *)mg_alloc(sizeof(*t));
    pthread_attr_t a;
    (void)name;
    t->fn = fn;
    t->arg = arg;
    pthread_attr_init(&a);
    if (stack_size) pthread_attr_setstacksize(&a, stack_size < 65536 ? 65536 : stack_size);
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
    pthread_join(t->t, NULL);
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
void mg_thread_yield(void) { sched_yield(); }

void mg_sleep_ns(u64 ns)
{
    struct timespec ts;
    ts.tv_sec = (time_t)(ns / 1000000000ull);
    ts.tv_nsec = (long)(ns % 1000000000ull);
    while (nanosleep(&ts, &ts) != 0 && errno == EINTR) { }
}

int mg_cpu_count(void)
{
    long n = sysconf(_SC_NPROCESSORS_ONLN);
    return n > 0 ? (int)n : 1;
}

#if defined(__QNXNTO__) && defined(__arm__)
/* QNX has no getauxval; BB10 SoCs are Krait/Cortex-A (MSM8960 etc.), which have Thumb hardware divide (SDIV/UDIV). */
bool mg_cpu_arm_divide(void) { return true; }
#elif defined(__arm__)
#include <sys/auxv.h>
/* HWCAP_IDIVT, which qemu-arm sets as the processor it plays has it: not for -cpu cortex-a9, a Surface RT's. */
bool mg_cpu_arm_divide(void) { return (getauxval(AT_HWCAP) & (1ul << 18)) != 0; }
#endif

void mg_lock_init(mg_lock *l) { pthread_mutex_init(&l->m, NULL); }
void mg_lock_acquire(mg_lock *l) { pthread_mutex_lock(&l->m); }
bool mg_lock_try(mg_lock *l) { return pthread_mutex_trylock(&l->m) == 0; }
void mg_lock_release(mg_lock *l) { pthread_mutex_unlock(&l->m); }

void mg_cond_init(mg_cond *c)
{
    pthread_condattr_t a;
    pthread_condattr_init(&a);
    pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
    pthread_cond_init(&c->c, &a);
    pthread_condattr_destroy(&a);
    c->monotonic = true;
}

void mg_cond_wait(mg_cond *c, mg_lock *l) { pthread_cond_wait(&c->c, &l->m); }

bool mg_cond_wait_ns(mg_cond *c, mg_lock *l, u64 ns)
{
    /* A statically initialised condition waits on the realtime clock; one made by mg_cond_init on the monotonic one. */
    struct timespec ts;
    clock_gettime(c->monotonic ? CLOCK_MONOTONIC : CLOCK_REALTIME, &ts);
    ts.tv_sec += (time_t)(ns / 1000000000ull);
    ts.tv_nsec += (long)(ns % 1000000000ull);
    if (ts.tv_nsec >= 1000000000l) { ts.tv_nsec -= 1000000000l; ts.tv_sec++; }
    return pthread_cond_timedwait(&c->c, &l->m, &ts) == 0;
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
 * QNX has no futex syscall. A fixed table of 64 buckets, each a mutex and a monotonic-clock condition, stands in: the
 * address is hashed to a bucket, the wait checks *addr under the bucket lock and sleeps on its condition, and the wake
 * broadcasts the bucket. Several addresses share a bucket, so a wake can touch unrelated waiters -- a spurious wake, which
 * the contract allows (the caller rechecks *addr). Correct, if not as sharp as a per-address kernel futex.
 */
#define FUTEX_BUCKETS 64
static struct {
    pthread_mutex_t m;
    pthread_cond_t c;
} g_futex[FUTEX_BUCKETS];
static pthread_once_t g_futex_once = PTHREAD_ONCE_INIT;

static void futex_setup(void)
{
    pthread_condattr_t a;
    int i;
    pthread_condattr_init(&a);
    pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
    for (i = 0; i < FUTEX_BUCKETS; i++) {
        pthread_mutex_init(&g_futex[i].m, NULL);
        pthread_cond_init(&g_futex[i].c, &a);
    }
    pthread_condattr_destroy(&a);
}

bool mg_futex_wait(volatile i32 *addr, i32 expect, u64 timeout_ns)
{
    unsigned b;
    bool timed_out = false;
    pthread_once(&g_futex_once, futex_setup);
    b = (unsigned)(((uintptr_t)addr >> 2) & (FUTEX_BUCKETS - 1));
    pthread_mutex_lock(&g_futex[b].m);
    /* Contract (mg_host.h): return false ONLY when the timeout ran out; true on
     * a value mismatch (no wait), a wake, or spuriously. */
    if (*addr == expect) {
        if (timeout_ns == 0 || timeout_ns == (u64)-1) {
            pthread_cond_wait(&g_futex[b].c, &g_futex[b].m);
        } else {
            struct timespec ts;
            clock_gettime(CLOCK_MONOTONIC, &ts);
            ts.tv_sec += (time_t)(timeout_ns / 1000000000ull);
            ts.tv_nsec += (long)(timeout_ns % 1000000000ull);
            if (ts.tv_nsec >= 1000000000l) { ts.tv_nsec -= 1000000000l; ts.tv_sec++; }
            timed_out = (pthread_cond_timedwait(&g_futex[b].c, &g_futex[b].m, &ts) == ETIMEDOUT);
        }
    }
    pthread_mutex_unlock(&g_futex[b].m);
    return !timed_out;
}

void mg_futex_wake(volatile i32 *addr, bool all)
{
    unsigned b;
    (void)all; /* the bucket is broadcast either way; a shared bucket cannot wake exactly one address */
    pthread_once(&g_futex_once, futex_setup);
    b = (unsigned)(((uintptr_t)addr >> 2) & (FUTEX_BUCKETS - 1));
    pthread_mutex_lock(&g_futex[b].m);
    pthread_cond_broadcast(&g_futex[b].c);
    pthread_mutex_unlock(&g_futex[b].m);
}
#else
bool mg_futex_wait(volatile i32 *addr, i32 expect, u64 timeout_ns)
{
    struct { long tv_sec, tv_nsec; } ts;
    u64 sec = timeout_ns / 1000000000ull;
    long r;
    ts.tv_sec = (long)(sec > 0x7FFFFFFFull ? 0x7FFFFFFFull : sec);
    ts.tv_nsec = (long)(timeout_ns % 1000000000ull);
    r = syscall(SYS_futex, addr, 0 /* FUTEX_WAIT */, expect, timeout_ns ? &ts : NULL, NULL, 0);
    return !(r < 0 && errno == ETIMEDOUT);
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

/* Nothing of the host's own goes by a thread's stack limits here. */
void mg_thread_stack_limits(void *lo, void *hi, void **was_lo, void **was_hi)
{
    (void)lo;
    (void)hi;
    if (was_lo) *was_lo = NULL;
    if (was_hi) *was_hi = NULL;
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
const char *mg_heap_kind(void) { return "the C library's own heap"; }

/* ------------------------------------------------- the guest thread pointer */

/*
 * initial-exec: a fixed offset from the thread pointer in every thread, which is what the emitted load relies on. On
 * x86_64, ARM64 and x86 the stack guard has one too (mg_host.h): the patched reads of the guest's canary load it from
 * there, as they load the thread pointer from g_guest_tp.
 */
static __thread void *g_guest_tp __attribute__((tls_model("initial-exec")));
static __thread mg_addr g_guest_guard __attribute__((tls_model("initial-exec")));

#if defined(__QNXNTO__) && defined(__arm__)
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

#if !(defined(__QNXNTO__) && defined(__arm__))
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

bool mg_guest_tp_where(u32 *opc2, u32 *offset) { return slot_where(&g_guest_tp, opc2, offset); }

bool mg_guest_guard_where(u32 *opc2, u32 *offset)
{
#if defined(__arm__)
    (void)opc2; (void)offset;
    return false;
#else
    return slot_where(&g_guest_guard, opc2, offset);
#endif
}

void mg_guest_guard_set(mg_addr guard) { g_guest_guard = guard; }

bool mg_guest_scratch_where(u32 *opc2, u32 *offset) { return slot_where(&g_guest_scratch, opc2, offset); }

/* ----------------------------------------------------------------- faults */

static mg_fault_handler g_fault_handler;

static void on_signal(int sig, siginfo_t *si, void *ctx)
{
    mg_fault f;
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
        f.exec = sig == SIGSEGV && f.address == pc;
        /* No glibc-style fault status register (FSR) in the QNX mcontext: approximate a write as any non-exec access. A
           precise FSR source (si_code or the instruction) can refine this later -- flagged for device verification. */
        f.write = !f.exec;
    }
    if (g_fault_handler && g_fault_handler(&f)) return;
#elif defined(__arm__)
    {
        ucontext_t *uc = (ucontext_t *)ctx;
        f.regs = (mg_addr *)&uc->uc_mcontext.arm_r0;
        f.cpsr = (u32 *)&uc->uc_mcontext.arm_cpsr;
        /* error_code is the fault status register: bit 11 says the access was a write. */
        f.write = (uc->uc_mcontext.error_code & (1u << 11)) != 0;
        f.exec = sig == SIGSEGV && f.address == (uc->uc_mcontext.arm_pc & ~1u);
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

u64 mg_time_realtime_ns(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    return (u64)ts.tv_sec * 1000000000ull + (u64)ts.tv_nsec;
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

struct mg_file { int fd; };

void *mg_file_map(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    u64 aligned = offset & ~(u64)(sysconf(_SC_PAGESIZE) - 1);
    size_t delta = (size_t)(offset - aligned);
    void *v;
    if (!f || !size) return NULL;
    v = mmap(NULL, size + delta, PROT_READ, MAP_SHARED, f->fd, (off_t)aligned);
    if (v == MAP_FAILED) return NULL;
    views_count(size + delta, 1);
    *base = v;
    *mapped = size + delta;
    return (u8 *)v + delta;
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
    default: return MG_E_IO;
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

mg_file *mg_file_open(const char *path, int flags, int *err)
{
    int o = 0, fd;
    mg_file *f;
    if (mg_path_is_foreign(path)) {
        fd = foreign_fd(path, flags, MG_FOREIGN_FILE, err);
        if (fd < 0) return NULL;
    } else {
        if ((flags & MG_O_READ) && (flags & MG_O_WRITE)) o = O_RDWR;
        else if (flags & MG_O_WRITE) o = O_WRONLY;
        else o = O_RDONLY;
        if (flags & MG_O_CREATE) o |= O_CREAT;
        if (flags & MG_O_TRUNC) o |= O_TRUNC;
        if (flags & MG_O_APPEND) o |= O_APPEND;
        if (flags & MG_O_EXCL) o |= O_EXCL;
        fd = open(path, o | O_CLOEXEC, 0666);
        if (fd < 0) { SET_ERR(); return NULL; }
    }
    {
        struct stat st;
        if (fstat(fd, &st) == 0 && S_ISDIR(st.st_mode)) {
            close(fd);
            if (err) *err = MG_E_ISDIR;
            return NULL;
        }
    }
    f = (mg_file *)mg_alloc(sizeof(*f));
    f->fd = fd;
    if (err) *err = MG_E_OK;
    return f;
}

void mg_file_close(mg_file *f)
{
    if (!f) return;
    close(f->fd);
    free(f);
}

i64 mg_file_read(mg_file *f, void *buf, size_t n, int *err)
{
    ssize_t r;
    BEFORE_SYSTEM_WRITE(buf, n);
    do r = read(f->fd, buf, n); while (r < 0 && errno == EINTR);
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_write(mg_file *f, const void *buf, size_t n, int *err)
{
    ssize_t r;
    do r = write(f->fd, buf, n); while (r < 0 && errno == EINTR);
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_pread(mg_file *f, void *buf, size_t n, u64 offset, int *err)
{
    ssize_t r;
    BEFORE_SYSTEM_WRITE(buf, n);
    do r = pread(f->fd, buf, n, (off_t)offset); while (r < 0 && errno == EINTR);
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_pwrite(mg_file *f, const void *buf, size_t n, u64 offset, int *err)
{
    ssize_t r;
    do r = pwrite(f->fd, buf, n, (off_t)offset); while (r < 0 && errno == EINTR);
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_seek(mg_file *f, i64 offset, int whence, int *err)
{
    off_t r = lseek(f->fd, (off_t)offset, whence == 0 ? SEEK_SET : whence == 1 ? SEEK_CUR : SEEK_END);
    if (r < 0) SET_ERR();
    return (i64)r;
}

bool mg_file_truncate(mg_file *f, u64 size, int *err)
{
    if (ftruncate(f->fd, (off_t)size) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_file_sync(mg_file *f) { return fsync(f->fd) == 0; }

/*
 * Linux's locks of an open file description (F_OFD_SETLK): each open's own and binding every other, of this process too,
 * as Windows' handles' locks are -- and not let go when another descriptor of the file is closed, as POSIX's per-process
 * locks are. A kernel or emulator without them gets the per-process kind (F_SETLK), which binds other processes only.
 */
#ifndef F_OFD_SETLK
#define F_OFD_GETLK 36
#define F_OFD_SETLK 37
#endif
static int g_ofd = 1;                  /* 1 the OFD kind, 0 the per-process kind once the first was refused */

static int range_lock(int fd, int cmd_ofd, int cmd_process, struct flock *l)
{
    if (g_ofd) {
        l->l_pid = 0;
        if (fcntl(fd, cmd_ofd, l) == 0) return 0;
        if (errno != EINVAL) return -1;
        g_ofd = 0;
    }
    return fcntl(fd, cmd_process, l);
}

bool mg_file_lock(mg_file *f, u64 offset, u64 length, bool exclusive, int *err)
{
    struct flock l;
    memset(&l, 0, sizeof(l));
    l.l_type = exclusive ? F_WRLCK : F_RDLCK;
    l.l_whence = SEEK_SET;
    l.l_start = (off_t)offset;
    l.l_len = (off_t)length;
    if (range_lock(f->fd, F_OFD_SETLK, F_SETLK, &l) == 0) return true;
    if (errno == EAGAIN || errno == EACCES) {
        if (err) *err = MG_E_BUSY;
        return false;
    }
    /* (A file system without locks: as if granted.) */
    if (errno == ENOLCK || errno == EOPNOTSUPP || errno == EINVAL) return true;
    if (err) *err = errno == EBADF ? MG_E_ACCESS : MG_E_IO;
    return false;
}

void mg_file_unlock(mg_file *f, u64 offset, u64 length)
{
    struct flock l;
    memset(&l, 0, sizeof(l));
    l.l_type = F_UNLCK;
    l.l_whence = SEEK_SET;
    l.l_start = (off_t)offset;
    l.l_len = (off_t)length;
    range_lock(f->fd, F_OFD_SETLK, F_SETLK, &l);
}

bool mg_file_locked_elsewhere(mg_file *f, u64 offset, u64 length)
{
    struct flock l;
    memset(&l, 0, sizeof(l));
    l.l_type = F_WRLCK;
    l.l_whence = SEEK_SET;
    l.l_start = (off_t)offset;
    l.l_len = (off_t)length;
    if (range_lock(f->fd, F_OFD_GETLK, F_GETLK, &l) != 0) return false;
    return l.l_type != F_UNLCK;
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
    if (fstat(f->fd, &s) != 0) return false;
    fill_stat(&s, st);
    return true;
}

bool mg_path_stat(const char *path, mg_stat *st, int *err)
{
    struct stat s;
    if (mg_path_is_foreign(path)) {
        int fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_ANY, err), r;
        if (fd < 0) return false;
        r = fstat(fd, &s);
        if (r != 0) SET_ERR();
        close(fd);
        if (r != 0) return false;
    } else if (stat(path, &s) != 0) {
        SET_ERR();
        return false;
    }
    fill_stat(&s, st);
    return true;
}

bool mg_path_set_times(const char *path, i64 atime_ns, i64 mtime_ns, int *err)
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

bool mg_path_mkdir(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_mkdir(path, err);
    if (mkdir(path, 0777) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_path_remove(const char *path, int *err)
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
    if (unlink(path) != 0) { SET_ERR(); return false; }
    return true;
}

/* (unlink takes a name away at once here, whoever has the file open.) */
void mg_path_add_trash(const char *dir) { (void)dir; }

bool mg_path_rmdir(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_remove(path, true, err);
    if (rmdir(path) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_path_rename(const char *from, const char *to, int *err)
{
    if (mg_path_is_foreign(from) || mg_path_is_foreign(to)) return mg_foreign_rename(from, to, err);
#if defined(__QNXNTO__)
    if (rename(from, to) != 0) {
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
    if (rename(from, to) != 0) { SET_ERR(); return false; }
#endif
    return true;
}

/* chmod's write bits as the owner's write bit (the other bits as they were). A foreign file keeps whatever its owner gives it. */
bool mg_path_set_writable(const char *path, bool writable, int *err)
{
    struct stat s;
    if (mg_path_is_foreign(path)) return true;
    if (stat(path, &s) != 0) { SET_ERR(); return false; }
    if (S_ISDIR(s.st_mode)) return true;
    if (chmod(path, writable ? (s.st_mode & 07777) | S_IWUSR : (s.st_mode & 07777) & ~(mode_t)(S_IWUSR | S_IWGRP | S_IWOTH)) != 0) {
        SET_ERR();
        return false;
    }
    return true;
}

#if defined(__QNXNTO__)
/*
 * A directory's descriptor, a foreign one's from its owner: MG_E_NOTDIR when what is there is no directory (an open of a
 * file succeeds here, where opendir would have refused it).
 */
static int qnx_dir_open(const char *path, bool foreign, int *err)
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

typedef void (*qnx_entry_fn)(const char *name, const mg_stat *st, void *ctx);

/*
 * Each entry of a directory but . and .., with its stat (NULL for one gone meanwhile): QNX 6.6 has no fstatat, but a read
 * of a directory's descriptor with _readx(_IO_XFLAG_DIR_EXTRA_HINT) brings each entry's stat along after its name
 * (struct dirent_extra_stat; the QNX6 file system gives _DTYPE_LSTAT for every entry, measured: probe/dirextra.c). An
 * entry without one, or a link (an lstat, where the entry's target is wanted), is asked by its path: through its owner
 * for a foreign folder. A foreign name is given back as the app named it (mg_name_from_host).
 */
static void qnx_dir_each(int dfd, const char *path, bool foreign, qnx_entry_fn fn, void *ctx)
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
            fn(name, have ? &st : NULL, ctx);
            free(name);
        }
    }
}

typedef struct { mg_dir_cb cb; void *user; } list_ctx;
static void list_entry(const char *name, const mg_stat *st, void *ctx)
{
    list_ctx *c = (list_ctx *)ctx;
    c->cb(name, st && st->is_dir, c->user);
}

typedef struct { mg_dir_stat_cb cb; void *user; } list_stat_ctx;
/* (An entry gone between the read and its stat is left out, as Linux's fstatat leaves it.) */
static void list_stat_entry(const char *name, const mg_stat *st, void *ctx)
{
    list_stat_ctx *c = (list_stat_ctx *)ctx;
    mg_stat copy;
    if (!st) return;
    copy = *st;
    if (copy.is_dir) copy.size = 0;
    c->cb(name, &copy, c->user);
}
#endif

bool mg_path_list(const char *path, mg_dir_cb cb, void *user, int *err)
{
    DIR *d;
    struct dirent *e;
    bool foreign = mg_path_is_foreign(path);
#if defined(__QNXNTO__)
    {
        /* QNX 6.6 has no fdopendir and no fstatat: the directory's descriptor read whole (qnx_dir_each). */
        list_ctx c;
        int dfd = qnx_dir_open(path, foreign, err);
        if (dfd < 0) return false;
        c.cb = cb;
        c.user = user;
        qnx_dir_each(dfd, path, foreign, list_entry, &c);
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
#if defined(__QNXNTO__)
    {
        /*
         * QNX: the directory itself by its descriptor, the entries' stats from one read of it (qnx_dir_each) -- a foreign
         * folder's owner is asked once, for the descriptor, as fdopendir and fstatat let Linux do it.
         */
        struct stat s;
        mg_stat st;
        list_stat_ctx c;
        int dfd = qnx_dir_open(path, foreign, err);
        if (dfd < 0) return false;
        if (fstat(dfd, &s) == 0) {
            memset(&st, 0, sizeof(st));
            fill_stat(&s, &st);
            st.size = 0;
            st.id = (u64)s.st_ino ^ ((u64)s.st_dev << 40);
            if (!st.id) st.id = 1;
            cb(".", &st, user);
        }
        c.cb = cb;
        c.user = user;
        qnx_dir_each(dfd, path, foreign, list_stat_entry, &c);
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
    int fd = mg_path_is_foreign(path) ? foreign_fd(path, MG_O_READ, MG_FOREIGN_FILE, NULL) : open(path, O_RDONLY | O_CLOEXEC);
    void *p;
    memset(m, 0, sizeof(*m));
    if (fd < 0) return false;
    if (fstat(fd, &s) != 0 || s.st_size <= 0) { close(fd); return false; }
    p = mmap(NULL, (size_t)s.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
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

void mg_map_close(mg_map *m)
{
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
#if defined(__QNXNTO__)
    struct mg_sock *peer;              /* the other end of a loopback connection in this process (pair_*), or NULL */
    struct mg_sock *next_waiting;      /* in g_pair_waiting while its connection may be accepted here */
    u8 local[16];                      /* its own address, as pair_key makes it, while waiting */
    u16 local_port;
#endif
};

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
void mg_sock_set_notify(void (*changed)(void)) { g_sock_notify = changed; }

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
        if (r > 0 && g_sock_notify) g_sock_notify();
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
        if (n > 0 && g_sock_notify) g_sock_notify();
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
    if (to && !(len = addr_to_native(to, &ss))) {
        *err = MG_NE_AFNOSUPPORT;
        return -1;
    }
    r = sendto(k->fd, buf, n, native_flags(flags) | MSG_NOSIGNAL | MSG_DONTWAIT, to ? (const struct sockaddr *)&ss : NULL, len);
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
    if (poll(&p, 1, 0) < 0) p.revents = 0;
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
    int level, name = option_of(option, &level), r;
    if (name < 0) {
        *err = MG_NE_NOPROTOOPT;
        return false;
    }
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

bool mg_sock_multicast(mg_sock *k, bool join, const mg_sockaddr *group, const mg_sockaddr *iface, u32 index, int *err)
{
    int r;
    if (group->family == MG_AF_INET) {
#if defined(__QNXNTO__)
        /* QNX has no struct ip_mreqn (no imr_ifindex); use ip_mreq with the
         * interface address (or INADDR_ANY) instead of an interface index. */
        struct ip_mreq m;
        memset(&m, 0, sizeof(m));
        memcpy(&m.imr_multiaddr, group->addr, 4);
        if (iface && iface->family == MG_AF_INET) memcpy(&m.imr_interface, iface->addr, 4);
        (void)index;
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

int mg_net_resolve(const char *name, int family, int flags, mg_sockaddr **addrs, int *count, char **canonical)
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

/* The name servers of /etc/resolv.conf, in its order, each once. */
int mg_net_dns_servers(char (*out)[48], int max)
{
    char line[256];
    int n = 0, i;
    FILE *f = fopen("/etc/resolv.conf", "r");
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

int mg_net_interfaces(mg_netif *out, int max)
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

/* ------------------------------------------------------ host shared libraries */

void *mg_dl_open(const char *name) { return dlopen(name, RTLD_NOW | RTLD_LOCAL); }
void *mg_dl_sym(void *lib, const char *name) { return dlsym(lib, name); }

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

bool mg_host_module_stamp(mg_addr address, u32 *stamp)
{
    (void)address;
    (void)stamp;
    return false;
}

bool mg_host_repair_known_fault(mg_fault *f)
{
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

/* ------------------------------------------------------------------- misc */

bool mg_host_address_space(u32 *free_mb, u32 *largest_free_mb, u32 *reserved_mb, u32 *committed_mb)
{
    (void)free_mb; (void)largest_free_mb; (void)reserved_mb; (void)committed_mb;
    return false;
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

bool mg_host_gpu_memory(void *device, u32 *budget_mb, u32 *used_mb)
{
    (void)device; (void)budget_mb; (void)used_mb;
    return false;
}

bool mg_host_keyed_mutex(void *mutex, bool acquire, u32 ms)
{
    (void)mutex; (void)acquire; (void)ms;
    return false;
}

bool mg_host_free_stretches(u32 *mb, int n)
{
    (void)mb; (void)n;
    return false;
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

void mg_random(void *buf, size_t n)
{
    int fd = open("/dev/urandom", O_RDONLY | O_CLOEXEC);
    size_t got = 0;
    if (fd >= 0) {
        while (got < n) {
            ssize_t r = read(fd, (u8 *)buf + got, n - got);
            if (r <= 0) break;
            got += (size_t)r;
        }
        close(fd);
    }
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
    fd = open(path, o | O_CLOEXEC, 0666);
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

#endif /* !_WIN32 */

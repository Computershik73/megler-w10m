/* The rest of libc: process, environment, sorting, random numbers, signals, locales, system configuration. */
#include "mg_bionic.h"
#include "../adb/mg_sh.h"

#include "../mg_core.h"
#include "../elf/mg_elf.h"
#include "../ld/mg_ld.h"
#include "../ld/mg_ld_internal.h"
#include "../run/mg_run.h"
#include "../arm/mg_shadow.h"
#include "../arm/mg_stubs.h"
#include "../dvm/mg_dvm_internal.h"
#include "../artvm/mg_artvm.h"

#include <stdio.h>

#include "mg_fd.h"
#include "../../include/megler_arm64_runtime.h"

long mg_g_futex(volatile i32 *addr, int op, int val, const void *timeout, volatile i32 *addr2, int val3);

/* ---------------------------------------------------------------- process */

static uintptr_t g_stack_chk_guard;
static megler_arm64_process_fn g_virtual_process;

bool mg_bionic_has_arm64_process_host(void)
{
    return g_virtual_process != NULL;
}

MEGLER_API void megler_set_arm64_process_host(megler_arm64_process_fn call)
{
    g_virtual_process = call;
#if MG_ARCH_ARM64
    /* The translator gives the guest its own x18. Rewriting Windows' native
     * TEB register would change the translated instructions and their branches. */
    if (call) mg_patch_set_virtual_x18(0);
#endif
}

static int process_call(int operation, u64 a, u64 b, u64 c)
{
    const i64 result = g_virtual_process ? g_virtual_process(operation, a, b, c) : -GE_NOSYS;
    if (result >= 0) return (int)result;
    mg_set_errno((int)-result);
    return -1;
}

static int g_fork(void);
static int g_wait4(int pid, int *status, int flags, void *usage);

/* (Said with the function whose frame was found torn: the caller of this, by its return address.) */
static void g_stack_chk_fail(void)
{
    const void *lr = MG_RETURN_ADDRESS();
    const char *lib = NULL, *sym;
    const void *sym_addr = NULL, *base = NULL;
    sym = mg_ld_symbol_at(lr, &lib, &sym_addr, &base);
    mg_guest_fatal("guest: stack corruption detected (__stack_chk_fail) in %s%s%s+0x%x (%s+0x%x)", sym ? sym : "?", "", "",
             sym_addr ? (unsigned)((const u8 *)lr - (const u8 *)sym_addr) : 0u, lib ? lib : "?",
             base ? (unsigned)((const u8 *)lr - (const u8 *)base) : 0u);
}

typedef struct exit_fn {
    mg_addr fn;
    void *arg, *dso;
    bool with_arg;
} exit_fn;
static exit_fn *g_exit_fns;
static int g_nexit, g_exit_cap;
static mg_lock g_exit_lock = MG_LOCK_INIT;

static int add_exit(mg_addr fn, void *arg, void *dso, bool with_arg)
{
    mg_lock_acquire(&g_exit_lock);
    if (g_nexit == g_exit_cap) {
        g_exit_cap = g_exit_cap ? g_exit_cap * 2 : 64;
        g_exit_fns = (exit_fn *)mg_realloc(g_exit_fns, sizeof(exit_fn) * (size_t)g_exit_cap);
    }
    g_exit_fns[g_nexit].fn = fn;
    g_exit_fns[g_nexit].arg = arg;
    g_exit_fns[g_nexit].dso = dso;
    g_exit_fns[g_nexit].with_arg = with_arg;
    g_nexit++;
    mg_lock_release(&g_exit_lock);
    return 0;
}

static int g_atexit(mg_addr fn) { return add_exit(fn, NULL, NULL, false); }
static int g_cxa_atexit(mg_addr fn, void *arg, void *dso) { return add_exit(fn, arg, dso, true); }
/* Thread-local destructors: run at process exit here, not at the thread's. */
static int g_cxa_thread_atexit(mg_addr fn, void *arg, void *dso) { return add_exit(fn, arg, dso, true); }
static int g_aeabi_atexit(void *arg, mg_addr fn, void *dso) { return add_exit(fn, arg, dso, true); }
/* Libraries are never unloaded, so there is nothing to finalise early. */
static void g_cxa_finalize(void *dso) { (void)dso; }

static void run_exit_fns(void)
{
    for (;;) {
        exit_fn e;
        mg_lock_acquire(&g_exit_lock);
        if (!g_nexit) {
            mg_lock_release(&g_exit_lock);
            mg_stdio_flush_all();
            return;
        }
        e = g_exit_fns[--g_nexit];
        mg_lock_release(&g_exit_lock);
        if (e.with_arg) MG_GFN(void (*)(void *), e.fn)(e.arg);
        else MG_GFN(void (*)(void), e.fn)();
    }
}

/* ------------------------------------------------ the app's other processes (mg_bionic.h) */

#define MAX_PROCESS_SCOPES MG_LD_MAX_SCOPES
static volatile i32 g_process_pid[MAX_PROCESS_SCOPES];
void (*mg_process_exit_hook)(int ld_scope, int status);
void (*mg_guarded_exit_hook)(int status, const char *how);

int (*mg_code_process_hook)(void);
/* Whether the app has had a process other than its own. */
static volatile i32 g_other_processes;

void mg_bionic_set_process(int ld_scope, int pid)
{
    if (ld_scope <= 0 || ld_scope >= MAX_PROCESS_SCOPES) return;
    mg_atomic_xchg(&g_process_pid[ld_scope], pid);
    if (pid) g_other_processes = 1;
}
int mg_bionic_process_pid(int ld_scope) { return ld_scope > 0 && ld_scope < MAX_PROCESS_SCOPES ? g_process_pid[ld_scope] : 0; }
int mg_bionic_pid_scope(int pid)
{
    int k;
    for (k = 1; pid > 0 && k < MAX_PROCESS_SCOPES; k++)
        if (g_process_pid[k] == pid) return k;
    return 0;
}
int mg_bionic_code_process(void)
{
    int scope = mg_ld_scope();
    if (!scope && g_other_processes && mg_code_process_hook) scope = mg_code_process_hook();
    return mg_bionic_process_pid(scope) ? scope : 0;
}

/*
 * exit or _exit from the code of one of the app's other processes (the calling thread's scope, mg_ld_scope, which its
 * threads inherit and every native call of its classes sets): that process ends, and only it. Chrome's renderer ends so
 * when the browser lets it go -- its Mojo channel is closed and the renderer _exits -- and the browser goes on, as on
 * Android. Its exit handlers are not run: there is one list of them for the whole app, and the process's own are as
 * likely to tear down what the others still use. Returns only when the caller is no such process's.
 */
/* The threads of each ended process that ended where they stopped, their stacks given back (process_thread_end). */
static volatile i32 g_scope_threads_ended[MAX_PROCESS_SCOPES];

/*
 * A thread of an ended process, stopped for good (`t`, the calling thread, parked): one the process of `own` made (0: none)
 * -- by its native code (pthread_create: `host`), or by its classes (a Java thread, java_home) -- ends here, as the kernel
 * ends a dead process's threads: Windows gives its stack back, and the runtime forgets it (its end hook), so the collector
 * neither stops nor scans it again. They only waited, each with its stack: Chrome 158 ends a utility process of its own a
 * second after it starts, and each left four to six threads behind, stacks of 1 to 4 MB scattered among the copies of
 * libchrome.so -- 100 MB in a minute -- till no 101 MB were left in one piece for the next renderer (HP Elite x3,
 * 0.1.0.798). What else of it stays as it was: its record here (a joiner, which only the ended process would be, waits on),
 * its guest thread block (whose stack for system calls the thread may be on now), its Java thread alive to Java, a monitor
 * it holds held. Not one ART has in its list, with Java's frames on the stack that would go, which its next collection reads: such a
 * thread waits for good (mg_artvm_leave). Any other thread -- the app's own in a call of that code, or one the host made -- waits for good, as
 * before; and so does every one under the flag park-ended-threads, to compare, and on a POSIX host, where the thread may be
 * in a signal's handler over guest code (the interrupt) and pthread_exit would unwind through frames nothing describes.
 * Never returns.
 */
static void process_loading_left(mg_gthread *t, int scope);
static MG_NORETURN void process_thread_end(mg_gthread *t, int own)
{
    mg_stack_rest rest;
    /* (Out of ART's list where it can be, on every host.) */
    const bool gone = own > 0 && own < MAX_PROCESS_SCOPES && !mg_flag("park-ended-threads") && mg_artvm_leave(t);
    if (MG_HOST_WINDOWS && gone) {
        mg_signals_thread_gone(t);
        t->sig_thread = NULL;
        mg_atomic_add(&g_scope_threads_ended[own], 1);
        /* (By way of its host thread's own stack where it runs on a stack of the threads' stacks' region: mg_pthread.c.) */
        mg_gthread_exit(t);
    }
    /* (What it does not use of its stack is given back for good: mg_thread_stack_rest.) */
    mg_thread_stack_rest(&rest);
    for (;;) mg_sleep_ns(3600ull * 1000000000ull);
}

static void process_exit(int status, const char *how)
{
    int scope = mg_ld_scope(), pid = mg_bionic_process_pid(scope);
    mg_gthread *t;
    if (!pid) return;
    t = mg_gthread_self();
    /* (A status below 0 is a fatal signal's, its number negated: mg_bionic_fault_exit, abort.) */
    if (status < 0)
        mg_info("guest: %s (signal %d) in the process of scope %d (pid %d): that process ends, the app goes on; this thread stops for good", how,
                -status, scope, pid);
    else
        mg_info("guest: %s(%d) by the process of scope %d (pid %d): that process ends, the app goes on; this thread stops for good", how, status, scope, pid);
    /* (The scope stays the process's: its other threads' exit, which follows, parks them too. Told once is enough for Java.) */
    if (mg_process_exit_hook) mg_process_exit_hook(scope, status);
    process_loading_left(t, scope);
    mg_atomic_xchg(&t->parked, 1);
    process_thread_end(t, t->java_home == scope || (t->host && t->ld_scope == scope) ? scope : 0);
}

int mg_bionic_fault_process(void)
{
    mg_gthread *t;
    int scope, pid;
    if (!mg_guest_tp_get()) return 0;
    scope = mg_ld_scope();
    pid = mg_bionic_process_pid(scope);
    if (!pid) return 0;
    t = mg_gthread_self();
    return t->java_home == scope || (t->host && t->ld_scope == scope) ? pid : 0;
}

/* Where a faulting thread of such a process goes on (mg_core.c), out of the fault's handler: its process ends; never returns. */
void mg_bionic_fault_exit(int status)
{
    process_exit(status > 128 ? 128 - status : status, "a fatal fault");
    /* (Not one of the app's other processes after all: stopped for good, as the crash's hook stops a faulting thread.) */
    for (;;) mg_sleep_ns(3600ull * 1000000000ull);
}

volatile i32 mg_guest_exit_stays;
volatile i32 mg_guest_exit_now;

static void g_exit(int status)
{
    MG_VFORK_CALL();
    if (g_virtual_process && g_virtual_process(MEGLER_PROCESS_CHILD_TID, 0, 0, 0) > 0) {
        run_exit_fns();
        g_virtual_process(MEGLER_PROCESS_EXIT, (u32)status, 0, 0);
    }
    process_exit(status, "exit");
    if (mg_guarded_exit_hook) mg_guarded_exit_hook(status, "exit");
    mg_info("guest: exit(%d)", status);
    /* A fork's child: its exit handlers (the parent's, copied), then its end, told to its parent (mg_proc.c). */
    if (mg_proc_pid() != 4242) {
        run_exit_fns();
        mg_proc_exit((status & 0xff) << 8);
    }
    if (mg_guest_exit_hook) mg_guest_exit_hook(status);
    if (mg_guest_exit_stays) {
        mg_info("guest: the process stays, a test's (mg_guest_exit_stays): the thread that called exit stops here");
        for (;;) mg_sleep_ns(3600ull * 1000000000ull);
    }
    if (mg_guest_exit_now) {
        mg_info("guest: the process ends at once, its exit handlers not run (mg_guest_exit_now: it was killed, or is to be started again)");
        _Exit(status);
    }
    run_exit_fns();
    mg_proc_exit((status & 0xff) << 8);
    exit(status);
}

/* _exit, and exit_group by number (`how`): the process's end, its exit handlers not run. */
static void exit_now(int status, const char *how)
{
    MG_VFORK_CALL();
    if (g_virtual_process) g_virtual_process(MEGLER_PROCESS_EXIT, (u32)status, 0, 0);
    process_exit(status, how);
    /* Code run under a guard -- a service's native method, DroidGuard's -- ends that call instead (mg_guarded_exit_hook). */
    if (mg_guarded_exit_hook) mg_guarded_exit_hook(status, how);
    mg_info("guest: %s(%d)", how, status);
    /* Told to the parent first (mg_proc.c); a fork's child ends there. */
    mg_proc_exit((status & 0xff) << 8);
    if (mg_guest_exit_hook) mg_guest_exit_hook(status);
    _Exit(status);
}

static void g__exit(int status) { exit_now(status, "_exit"); }

#if defined(_MSC_VER)
#include <intrin.h>
#pragma intrinsic(_ReturnAddress)
#define ABORT_CALLER() ((mg_addr)_ReturnAddress())
#else
#define ABORT_CALLER() ((mg_addr)MG_HOST_CALLER())
#endif

/* What abort() from guest code does once it is said: g_abort's end, mg_guest_fatal's (mg_bionic.h). */
static MG_NORETURN void guest_abort_end(void)
{
    /* (From the code of one of the app's other processes: SIGABRT ends that process alone, as on Android.) */
    process_exit(-6, "abort()");
    if (mg_guest_exit_hook) mg_guest_exit_hook(134);
    abort();
}

static void g_abort(void)
{
    MG_VFORK_CALL();
    if (g_virtual_process) g_virtual_process(MEGLER_PROCESS_EXIT, 6, 1, 0); /* SIGABRT */
    /* (Who asked, and what the stack holds: an app's abort says nothing else, but for a message it may have set first.) */
    char where[900];
    mg_core_stack_said(ABORT_CALLER(), where, sizeof(where));
    mg_err("guest: abort()%s", where);
    guest_abort_end();
}

/*
 * Not the host's abort() alone (mg_fatal), which ended the process without the run's end said: the shell kept the app's
 * window and Windows's error report held the process up to half a minute while its other threads ran on (Facebook on ART,
 * 934: its libfbbuild assertion through __android_log_assert, then 32 s of "Waiting on DisableRuntimeVerification").
 */
void mg_guest_fatal(const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    mg_logv(MG_LOG_ERROR, fmt, ap);
    va_end(ap);
    guest_abort_end();
}

static void g_assert(const char *file, int line, const char *expr) { mg_guest_fatal("guest: %s:%d: assertion \"%s\" failed", file, line, expr); }
static void g_assert2(const char *file, int line, const char *fn, const char *expr)
{
    mg_guest_fatal("guest: %s:%d: %s: assertion \"%s\" failed", file, line, fn, expr);
}
static void g_cxa_pure_virtual(void) { mg_guest_fatal("guest: pure virtual function called"); }
static void g_cxa_bad_cast(void) { mg_guest_fatal("guest: bad cast"); }

/* C++ function-local statics: the guard's first byte says "initialised", its second "in progress". */
static int g_cxa_guard_acquire(volatile i32 *guard)
{
    for (;;) {
        i32 v = *guard;
        if (v & 1) return 0;
        if (v & 0x100) {
            mg_gwait_as(guard, v, 10000000ull, "a C++ static's guard (another thread makes it)");
            continue;
        }
        if (mg_atomic_cas(guard, v, v | 0x100) == v) return 1;
    }
}
static void g_cxa_guard_release(volatile i32 *guard)
{
    mg_atomic_xchg(guard, 1);
    mg_futex_wake(guard, true);
}
static void g_cxa_guard_abort(volatile i32 *guard)
{
    mg_atomic_xchg(guard, 0);
    mg_futex_wake(guard, true);
}

/* The process's id, 4242, or that of the other process of the app's whose code asks (mg_bionic_set_process). */
static int g_getpid(void)
{
    int scope = mg_ld_scope(), pid = scope ? mg_bionic_process_pid(scope) : 0;
    if (pid) return pid;
    return g_virtual_process ? process_call(MEGLER_PROCESS_PID, 0, 0, 0) : mg_proc_pid();
}
int mg_guest_getpid(void) { return g_getpid(); }
/*
 * The parent: init's 1 for the app's process (and its isolated ones), the forking process for a fork's child (mg_proc.c);
 * the ARM64 translator's own process model answers for its processes.
 */
static int g_getppid(void)
{
    int scope = mg_ld_scope();
    if (g_virtual_process) return process_call(MEGLER_PROCESS_PPID, 0, 0, 0);
    return scope && mg_bionic_process_pid(scope) ? 1 : mg_proc_ppid();
}
static int g_getuid(void) { return 10100; }
static int g_fail_nosys(void)
{
    mg_set_errno(GE_NOSYS);
    return -1;
}
static int g_zero(void) { return 0; }
/*
 * getgroups: the process's supplementary groups -- here the app's own group alone, as getgid says it; with size 0 how many.
 * .NET's runtime asks it as it starts (issue #45: missing, the loader's stub answered 0 groups).
 */
static int g_getgroups(int size, u32 *list)
{
    if (size < 0) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (size == 0) return 1;
    if (!list) {
        mg_set_errno(GE_FAULT);
        return -1;
    }
    list[0] = (u32)g_getuid();
    return 1;
}
/* getresuid and getresgid: the real, effective and saved ids, each the app's own as getuid says (Unity's libmono.so imports
   getresuid, CLARC, issue #53: it was "not provided"). */
static int g_getresuid(u32 *r, u32 *e, u32 *s)
{
    if (!r || !e || !s) {
        mg_set_errno(GE_FAULT);
        return -1;
    }
    *r = *e = *s = (u32)g_getuid();
    return 0;
}

/* ------------------------------------------------------------ environment */

static char **g_environ;
static int g_nenv, g_env_cap;
static mg_lock g_env_lock = MG_LOCK_NAMED("the environment's lock");

static int env_find(const char *name, size_t n)
{
    int i;
    for (i = 0; i < g_nenv; i++)
        if (!strncmp(g_environ[i], name, n) && g_environ[i][n] == '=') return i;
    return -1;
}

static void env_reserve(void)
{
    if (g_nenv + 2 > g_env_cap) {
        g_env_cap = g_env_cap ? g_env_cap * 2 : 32;
        g_environ = (char **)mg_realloc(g_environ, sizeof(char *) * (size_t)g_env_cap);
    }
}

static int g_setenv(const char *name, const char *value, int overwrite)
{
    size_t n;
    int i;
    char *entry;
    if (!name || !*name || strchr(name, '=')) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    n = strlen(name);
    mg_lock_acquire(&g_env_lock);
    i = env_find(name, n);
    if (i >= 0 && !overwrite) {
        mg_lock_release(&g_env_lock);
        return 0;
    }
    /* The old string is not freed: getenv hands out pointers into it. */
    entry = mg_sprintf("%s=%s", name, value ? value : "");
    if (i >= 0) g_environ[i] = entry;
    else {
        env_reserve();
        g_environ[g_nenv++] = entry;
        g_environ[g_nenv] = NULL;
    }
    mg_lock_release(&g_env_lock);
    return 0;
}

/* The environment an exec'd image is given, in place of the process's (mg_proc.c, execve). NULL: none; its own: kept. */
void mg_bionic_env_replace(char *const *envp)
{
    int i;
    if (envp && envp == (char *const *)g_environ) return;
    mg_lock_acquire(&g_env_lock);
    g_nenv = 0;
    env_reserve();
    for (i = 0; envp && envp[i]; i++) {
        env_reserve();
        g_environ[g_nenv++] = mg_strdup(envp[i]);
    }
    g_environ[g_nenv] = NULL;
    mg_lock_release(&g_env_lock);
}

static char *g_getenv(const char *name)
{
    int i;
    char *v = NULL;
    if (!name) return NULL;
    mg_lock_acquire(&g_env_lock);
    i = env_find(name, strlen(name));
    if (i >= 0) v = g_environ[i] + strlen(name) + 1;
    mg_lock_release(&g_env_lock);
    return v;
}

static int g_unsetenv(const char *name)
{
    int i;
    if (!name || !*name || strchr(name, '=')) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    mg_lock_acquire(&g_env_lock);
    i = env_find(name, strlen(name));
    if (i >= 0) {
        g_environ[i] = g_environ[--g_nenv];
        g_environ[g_nenv] = NULL;
    }
    mg_lock_release(&g_env_lock);
    return 0;
}

static int g_putenv(char *entry)
{
    const char *eq = strchr(entry, '=');
    char *name;
    int r;
    if (!eq) return g_unsetenv(entry);
    name = mg_strdup(entry);
    name[eq - entry] = 0;
    r = g_setenv(name, eq + 1, 1);
    free(name);
    return r;
}

static int g_clearenv(void)
{
    mg_lock_acquire(&g_env_lock);
    g_nenv = 0;
    if (g_environ) g_environ[0] = NULL;
    mg_lock_release(&g_env_lock);
    return 0;
}

/*
 * An app's environment: what Android 9's init exports for every process it starts (init.environ.rc), which the zygote's
 * children keep -- but BOOTCLASSPATH and SYSTEMSERVERCLASSPATH, whose jars are not where they would say, and DOWNLOAD_CACHE,
 * whose folder is not there (android.os.Environment takes /cache without it) -- and TMPDIR and LANG of this layer's. No HOME:
 * an app has none on Android, and Kodi, which sets its own where there is none, went for its folders in the one it was told of
 * here, which nobody has (made before the app's name was known), and ended.
 */
void mg_env_init(void)
{
    env_reserve();
    g_environ[0] = NULL;
    g_setenv("PATH", "/sbin:/system/sbin:/system/bin:/system/xbin", 1);
    g_setenv("ANDROID_BOOTLOGO", "1", 1);
    g_setenv("ANDROID_ROOT", "/system", 1);
    g_setenv("ANDROID_ASSETS", "/system/app", 1);
    g_setenv("ANDROID_DATA", "/data", 1);
    g_setenv("ANDROID_STORAGE", "/storage", 1);
    g_setenv("ASEC_MOUNTPOINT", "/mnt/asec", 1);
    g_setenv("EXTERNAL_STORAGE", mg_fs_external_dir(), 1);
    g_setenv("TMPDIR", "/data/local/tmp", 1);
    g_setenv("LANG", "en_US.UTF-8", 1);
}

void mg_env_add(const char *name, const char *value) { g_setenv(name, value, 1); }

/* ------------------------------------------------------- the system, asked */

static long g_sysconf(int name)
{
    switch (name) {
    case 0x0000: return 131072;                    /* _SC_ARG_MAX */
    case 0x0002: return 100;                       /* _SC_CLK_TCK */
    case 0x0004: return 1024;                      /* _SC_OPEN_MAX */
    case 0x0006: return 100;                       /* _SC_CLK_TCK in older headers */
    case 0x0027: case 0x0028: return MG_PAGE;      /* _SC_PAGESIZE, _SC_PAGE_SIZE */
    case 0x0060: case 0x0061: return mg_cpu_count();   /* _SC_NPROCESSORS_CONF, _ONLN */
    case 0x0062: {                                 /* _SC_PHYS_PAGES */
        u64 limit = mg_mem_told();
        return (long)((limit ? limit : 1024ull * 1024 * 1024) / MG_PAGE);
    }
    case 0x0063: {                                 /* _SC_AVPHYS_PAGES */
        const u64 limit = mg_mem_told();
        return (long)(mg_mem_told_free(limit ? limit : 1024ull * 1024 * 1024) / MG_PAGE);
    }
    case 0x0047: case 0x0048: return 1024;         /* _SC_GETGR_R_SIZE_MAX, _SC_GETPW_R_SIZE_MAX */
    case 0x004C: return 8192;                      /* _SC_THREAD_STACK_MIN */
    case 0x0050: return 64;                        /* _SC_THREAD_KEYS_MAX-ish */
    default:
        mg_set_errno(GE_INVAL);
        return -1;
    }
}

static int g_getpagesize(void) { return MG_PAGE; }

typedef struct g_utsname {
    char sysname[65], nodename[65], release[65], version[65], machine[65], domainname[65];
} g_utsname;

static int g_uname(g_utsname *u)
{
    memset(u, 0, sizeof(*u));
    strcpy(u->sysname, "Linux");
    strcpy(u->nodename, "localhost");
    strcpy(u->release, "4.4.0-megler");
    strcpy(u->version, "#1 SMP PREEMPT");
    strcpy(u->machine, MG_ARCH_ARM32 ? "armv7l" : MG_ARCH_ARM64 ? "aarch64" : MG_ARCH_X86_64 ? "x86_64" : "i686");
    strcpy(u->domainname, "localdomain");
    return 0;
}

static int g_gethostname(char *buf, size_t n)
{
    mg_strlcpy(buf, "localhost", n);
    return 0;
}

static int g_property_get(const char *name, char *value) { return mg_sysprop_read(name, value); }
static const void *g_property_find(const char *name) { return mg_sysprop_info(name); }
static int g_property_read(const void *pi, char *name, char *value)
{
    if (name) mg_strlcpy(name, mg_sysprop_info_name(pi), 32);
    return mg_sysprop_read(mg_sysprop_info_name(pi), value);
}
static void g_property_read_callback(const void *pi, mg_addr cb, void *cookie)
{
    const char *name = mg_sysprop_info_name(pi);
    const u32 serial = mg_sysprop_serial(name);
    const char *v = mg_sysprop(name);
    MG_GFN(void (*)(void *, const char *, const char *, u32), cb)(cookie, name, v ? v : "", serial);
}
/*
 * How often a property, or any (NULL), has been set, as a number that is another after each time, and waiting for that: until it is not `old`, or `rel` is over
 * (false). (These were stubs: a wait that said at once that nothing had changed, in a loop on it.)
 */
static u32 g_property_serial(const void *pi) { return mg_sysprop_serial(mg_sysprop_info_name(pi)); }
static u32 g_property_area_serial(void) { return mg_sysprop_serial(NULL); }
static u32 g_property_wait(const void *pi, u32 old, u32 *now, const g_timespec *rel)
{
    const u64 end = rel ? mg_time_monotonic_ns() + (u64)rel->tv_sec * 1000000000ull + (u64)rel->tv_nsec : 0;
    for (;;) {
        const u32 any = mg_sysprop_serial(NULL), s = pi ? g_property_serial(pi) : any;
        const u64 at = rel ? mg_time_monotonic_ns() : 0;
        if (s != old) {
            if (now) *now = s;
            return 1;
        }
        if (rel && at >= end) return 0;
        mg_sysprop_wait(any, rel ? end - at : 0);
    }
}
static u32 g_property_wait_any(u32 old)
{
    u32 now = old;
    g_property_wait(NULL, old, &now, NULL);
    return now;
}
static int g_property_foreach(mg_addr callback, void *cookie)
{
    return callback ? mg_sysprop_foreach(MG_GFN(void (*)(const void *, void *), callback), cookie) : -1;
}
static int g_property_set(const char *name, const char *value)
{
    if (!name) return -1;
    if (!value) value = "";
    /* (As on Android: only a property nobody changes again has a value this long.) */
    if (strlen(value) >= 92 && strncmp(name, "ro.", 3)) return -1;
    mg_sysprop_set(name, value);
    return 0;
}

static u8 g_at_random[16];

/*
 * A vDSO of the kind the kernel maps into a process, for Go's runtime: its clocks read without a call by number. Go takes
 * the image from the vector's AT_SYSINFO_EHDR as it starts, finds its clock function of its kernel's version in it, and
 * calls that for every reading of its clocks (nanotime, walltime), thousands a second in a busy program. Without it
 * each reading is a call by number: on 32-bit ARM a fault, the svc being an undefined instruction now (arm/mg_patch.c),
 * answered from the fault handler.
 *
 * The image is each processor's as its kernel's is, of its own class and machine, with the names and the version Go's
 * runtime looks for there (runtime/vdso_linux_*.go): __vdso_clock_gettime of LINUX_2.6 on 32-bit ARM, x86 and x86_64,
 * the x86s' with __vdso_gettimeofday, __vdso_time and __vdso_clock_getres beside it, as their kernels' have (Go takes
 * __vdso_gettimeofday there too); __kernel_clock_gettime, __kernel_gettimeofday and __kernel_clock_getres of
 * LINUX_2.6.39 on ARM64. A symbol's value is the distance from the image to libc's function of that name here, which
 * takes its arguments as the kernel's function does, in the processor's own convention.
 *
 * It is ELF with what Go reads of one and no more: a program header table with a PT_LOAD at 0 and a PT_DYNAMIC; the
 * dynamic table (DT_HASH, DT_SYMTAB, DT_STRTAB, DT_VERSYM and DT_VERDEF: Go reads the definitions without looking
 * whether there are any); one hash bucket, every symbol in its chain; the symbols; their version; the names. getauxval
 * does not say where it is: libraries that read a vDSO's unwind tables or sections through getauxval find none, as
 * before.
 */
typedef struct vdso_verdef {
    u16 version, flags, ndx, cnt;
    u32 hash, aux, next;
    u32 name, aux_next;                /* its one Verdaux, right behind it */
} vdso_verdef;

/* The ELF hash (System V's), which a version's definition carries of its name. */
static u32 elf_hash(const char *s)
{
    u32 h = 0, g;
    for (; *s; s++) {
        h = (h << 4) + (u8)*s;
        g = h & 0xf0000000u;
        if (g) h ^= g >> 24;
        h &= ~g;
    }
    return h;
}

static mg_addr vdso_image(void)
{
    /* Each symbol's name in the image, and libc's function it is. */
#if MG_ARCH_ARM64
    static const char *const names[][2] = { { "__kernel_clock_gettime", "clock_gettime" }, { "__kernel_gettimeofday", "gettimeofday" },
                                            { "__kernel_clock_getres", "clock_getres" } };
    static const char version[] = "LINUX_2.6.39";
#elif MG_ARCH_ARM32
    static const char *const names[][2] = { { "__vdso_clock_gettime", "clock_gettime" } };
    static const char version[] = "LINUX_2.6";
#else
    static const char *const names[][2] = { { "__vdso_clock_gettime", "clock_gettime" }, { "__vdso_gettimeofday", "gettimeofday" },
                                            { "__vdso_time", "time" }, { "__vdso_clock_getres", "clock_getres" } };
    static const char version[] = "LINUX_2.6";
#endif
    static const char soname[] = "linux-vdso.so.1";
    enum { NSYM = (int)MG_COUNT(names) + 1, NDYN = 9 };
    static u64 image[256];             /* 2 KB, aligned for ELF64: the largest of the images takes some 650 bytes */
    u8 *b = (u8 *)image;
    ElfW(Ehdr) *eh = (ElfW(Ehdr) *)b;
    ElfW(Phdr) *ph;
    ElfW(Dyn) *dyn;
    ElfW(Sym) *sym;
    u32 *hash, name_at[NSYM];
    u16 *versym;
    vdso_verdef *vd;
    size_t ph_at = sizeof(ElfW(Ehdr)), dyn_at = ph_at + 2 * sizeof(ElfW(Phdr)), hash_at = dyn_at + NDYN * sizeof(ElfW(Dyn));
    size_t sym_at = MG_ALIGN_UP(hash_at + (3 + NSYM) * 4, 8), versym_at = sym_at + NSYM * sizeof(ElfW(Sym));
    size_t verdef_at = MG_ALIGN_UP(versym_at + NSYM * 2, 4), str_at = verdef_at + 2 * sizeof(vdso_verdef), at, version_at, soname_at;
    int i;
    /* (No guest code runs in MSVC's x64 build of the tests, whose libc is of Windows' convention.) */
    if (!MG_GUEST_CODE) return 0;
    memset(image, 0, sizeof(image));
    at = str_at + 1;                   /* the names, after the empty one */
    for (i = 1; i < NSYM; i++) {
        size_t n = strlen(names[i - 1][0]) + 1;
        if (at + n > sizeof(image)) return 0;
        name_at[i] = (u32)(at - str_at);
        memcpy(b + at, names[i - 1][0], n);
        at += n;
    }
    version_at = at - str_at;
    soname_at = version_at + sizeof(version);
    at += sizeof(version) + sizeof(soname);
    if (at > sizeof(image)) return 0;
    memcpy(b + str_at + version_at, version, sizeof(version));
    memcpy(b + str_at + soname_at, soname, sizeof(soname));

    memcpy(eh->e_ident, "\177ELF", 4);
    eh->e_ident[4] = MG_ELFCLASS;
    eh->e_ident[5] = 1;                /* little-endian */
    eh->e_ident[6] = 1;
    eh->e_type = ET_DYN;
    eh->e_machine = MG_EM;
    eh->e_version = 1;
    eh->e_phoff = ph_at;
    eh->e_flags = MG_ARCH_ARM32 ? 0x05000400u : 0;     /* EABI 5, hard float */
    eh->e_ehsize = (u16)sizeof(ElfW(Ehdr));
    eh->e_phentsize = (u16)sizeof(ElfW(Phdr));
    eh->e_phnum = 2;
    eh->e_shentsize = (u16)sizeof(ElfW(Shdr));
    ph = (ElfW(Phdr) *)(b + ph_at);
    ph[0].p_type = PT_LOAD;            /* the image, at 0 */
    ph[0].p_filesz = ph[0].p_memsz = at;
    ph[0].p_flags = PF_R | PF_X;
    ph[0].p_align = MG_PAGE;
    ph[1].p_type = PT_DYNAMIC;
    ph[1].p_offset = ph[1].p_vaddr = ph[1].p_paddr = dyn_at;
    ph[1].p_filesz = ph[1].p_memsz = NDYN * sizeof(ElfW(Dyn));
    ph[1].p_flags = PF_R;
    ph[1].p_align = sizeof(mg_addr);
    dyn = (ElfW(Dyn) *)(b + dyn_at);
    dyn[0].d_tag = DT_HASH;
    dyn[0].d_val = hash_at;
    dyn[1].d_tag = DT_STRTAB;
    dyn[1].d_val = str_at;
    dyn[2].d_tag = DT_SYMTAB;
    dyn[2].d_val = sym_at;
    dyn[3].d_tag = DT_STRSZ;
    dyn[3].d_val = at - str_at;
    dyn[4].d_tag = DT_SYMENT;
    dyn[4].d_val = sizeof(ElfW(Sym));
    dyn[5].d_tag = 0x6ffffff0;         /* DT_VERSYM */
    dyn[5].d_val = versym_at;
    dyn[6].d_tag = 0x6ffffffc;         /* DT_VERDEF */
    dyn[6].d_val = verdef_at;
    dyn[7].d_tag = 0x6ffffffd;         /* DT_VERDEFNUM */
    dyn[7].d_val = 2;                  /* (dyn[8], DT_NULL, the end) */
    hash = (u32 *)(b + hash_at);       /* one bucket, every symbol in its chain */
    hash[0] = 1;
    hash[1] = NSYM;
    hash[2] = 1;
    sym = (ElfW(Sym) *)(b + sym_at);
    versym = (u16 *)(b + versym_at);
    for (i = 1; i < NSYM; i++) {
        mg_addr fn = (mg_addr)mg_bionic_find(names[i - 1][1]);
        if (!fn) return 0;
        hash[3 + i] = i + 1 < NSYM ? (u32)(i + 1) : 0;
        sym[i].st_name = name_at[i];
        sym[i].st_info = (u8)((STB_GLOBAL << 4) | STT_FUNC);
        sym[i].st_shndx = 1;           /* defined */
        sym[i].st_value = fn - (mg_addr)b;
        versym[i] = 2;                 /* the version below */
    }
    vd = (vdso_verdef *)(b + verdef_at);
    vd[0].version = 1;                 /* the image's own name, the base ... */
    vd[0].flags = 1;
    vd[0].ndx = 1;
    vd[0].cnt = 1;
    vd[0].hash = elf_hash(soname);
    vd[0].aux = 20;
    vd[0].next = (u32)sizeof(vdso_verdef);
    vd[0].name = (u32)soname_at;
    vd[1].version = 1;                 /* ... then the kernel's version, the second */
    vd[1].ndx = 2;
    vd[1].cnt = 1;
    vd[1].hash = elf_hash(version);
    vd[1].aux = 20;
    vd[1].name = (u32)version_at;
    return (mg_addr)b;
}

/*
 * What a library's init functions are given (ld/mg_ld.c, mg_ld_init), as bionic's linker gives them what the kernel put
 * on the process's first stack: argc, argv, its NULL, the environment (none) and its NULL, then the auxiliary vector, pairs
 * of tag and value up to AT_NULL -- getauxval's own, and the vDSO (AT_SYSINFO_EHDR, above). Go's runtime, loaded as a
 * library, finds the vector so, right after envp's NULL, for the page size, the random bytes it starts from and the vDSO;
 * there was what came after a separate array.
 * The block begins with argc, where the kernel's first stack does and where /proc/self/stat's startstack says it is
 * (mg_bionic_initial_stack): Mir Pay's protection library (libgp.so) reads its vector so, from argc on, for the
 * executable's program headers (AT_PHDR, AT_PHENT, AT_PHNUM: ld/mg_ld_debug.c) and AT_ENTRY.
 */
static unsigned long g_getauxval(unsigned long type);
static mg_addr *initial_block(void)
{
    static mg_addr block[48];
    static const unsigned long tags[] = { 16 /* AT_HWCAP */, 6 /* AT_PAGESZ */, 17 /* AT_CLKTCK */, 3 /* AT_PHDR */, 4 /* AT_PHENT */,
                                          5 /* AT_PHNUM */, 8 /* AT_FLAGS */, 9 /* AT_ENTRY */, 11, 12, 13, 14 /* uids, gids */,
                                          23 /* AT_SECURE */, 25 /* AT_RANDOM */, 26 /* AT_HWCAP2 */, 31 /* AT_EXECFN */,
                                          15 /* AT_PLATFORM */ };
    static volatile i32 made;
    if (made != 2 && mg_atomic_cas(&made, 0, 1) == 0) {
        int n = 0;
        size_t i;
        block[n++] = 1;                                  /* argc */
        block[n++] = (mg_addr)"app_process";
        block[n++] = 0;                                  /* argv's end */
        block[n++] = 0;                                  /* envp, empty */
        block[n] = vdso_image();
        if (block[n]) {
            block[n + 1] = block[n];
            block[n] = 33;                               /* AT_SYSINFO_EHDR, first, as the kernel puts it */
            n += 2;
        }
        for (i = 0; i < MG_COUNT(tags); i++) {
            block[n++] = (mg_addr)tags[i];
            block[n++] = (mg_addr)g_getauxval(tags[i]);
        }
        block[n++] = 0;                                  /* AT_NULL */
        block[n] = 0;
        mg_atomic_xchg(&made, 2);
    }
    /* (Another thread making it: it takes moments, and nothing is given out before it is whole.) */
    while (made != 2) mg_sleep_ns(100000ull);
    return block;
}

char **mg_bionic_initial_argv(void) { return (char **)(initial_block() + 1); }
mg_addr mg_bionic_initial_stack(void) { return (mg_addr)initial_block(); }

/*
 * That vector as /proc/self/auxv has it: tags and values as longs (32 bits in 32-bit Android), up to AT_NULL's pair and with
 * it; the number of words.
 * Go's runtime, loaded as a library on Android, takes no vector from its loader -- _rt0_arm_android_lib gives the runtime
 * an argv of its own, "gojni", whose vector is empty -- and reads that file for it (bionic/mg_libc_io.c).
 */
size_t mg_bionic_auxv_words(gulong *out, size_t max)
{
    const mg_addr *v = initial_block() + 4;
    size_t n = 0;
    for (; n + 2 <= max; v += 2) {
        out[n++] = (gulong)v[0];
        out[n++] = (gulong)v[1];
        if (!v[0]) break;
    }
    return n;
}

/* AT_PLATFORM and AT_HWCAP are the processor's: x86's say nothing (its code asks cpuid), arm64's what every ARMv8 has. */
static unsigned long g_getauxval(unsigned long type)
{
    switch (type) {
    case 6: return MG_PAGE;                        /* AT_PAGESZ */
    case 15:                                       /* AT_PLATFORM */
        return (unsigned long)(mg_addr)(MG_ARCH_ARM32 ? "v7l" : MG_ARCH_ARM64 ? "aarch64" : MG_ARCH_X86_64 ? "x86_64" : "i686");
    case 16:                                       /* AT_HWCAP */
#if MG_ARCH_ARM32
        /* half thumb fastmult vfp edsp neon vfpv3 tls vfpv4 idiva idivt vfpd32; without vfpv4, idiva and idivt on a
           processor with no SDIV, a Surface RT's Cortex-A9 (mg_cpu_arm_divide), as /proc/cpuinfo says (mg_libc_io.c) */
        return 2u | 4u | 16u | 64u | 128u | 4096u | 8192u | 32768u | (1u << 19) |
               (mg_cpu_arm_divide() ? 65536u | (1u << 17) | (1u << 18) : 0u);
#elif MG_ARCH_ARM64
        return 1u | 2u;                            /* fp asimd */
#else
        return 0;
#endif
    case 25: return (unsigned long)(mg_addr)g_at_random;   /* AT_RANDOM */
    case 26: return 0;                             /* AT_HWCAP2: no ARMv8 crypto claimed */
    case 17: return 100;                           /* AT_CLKTCK */
    case 11: case 12: case 13: case 14: return 10100;   /* AT_UID, AT_EUID, AT_GID, AT_EGID: the app's, as getuid says */
    case 23: return 0;                             /* AT_SECURE */
    /*
     * AT_EXECFN: the path the process was started from, a string every Linux process has -- an app's is its zygote's. It was
     * zero, and a caller that takes it for a string (the process's name for a crash report) read through null.
     */
    case 31: return (unsigned long)(mg_addr)(MG_GUEST_LP64 ? "/system/bin/app_process64" : "/system/bin/app_process32");
    case 33: return 0;                             /* AT_SYSINFO_EHDR: as before, the vector's own alone (it makes the image) */
    /*
     * The executable's program headers, their size and number, and its entry point: app_process's on Android, an image of
     * one here (ld/mg_ld_debug.c), whose dynamic section leads to the linker's list of libraries. They were not in the
     * vector, and getauxval said ENOENT for them.
     */
    case 3: return (unsigned long)(mg_addr)mg_ld_exe_phdr(NULL, NULL, NULL, NULL);   /* AT_PHDR */
    case 4: return sizeof(ElfW(Phdr));             /* AT_PHENT */
    case 5: {                                      /* AT_PHNUM */
        unsigned n = 0;
        mg_ld_exe_phdr(&n, NULL, NULL, NULL);
        return n;
    }
    case 8: return 0;                              /* AT_FLAGS */
    case 9: {                                      /* AT_ENTRY */
        mg_addr entry = 0;
        mg_ld_exe_phdr(NULL, &entry, NULL, NULL);
        return (unsigned long)entry;
    }
    default:
        /* Not in the vector: zero, and ENOENT, as bionic says it. */
        mg_set_errno(GE_NOENT);
        return 0;
    }
}

/*
 * prctl, from libc and by number (172). PR_SET_VMA (its PR_SET_VMA_ANON_NAME: a name for a range of anonymous memory) is
 * refused with EINVAL, as a kernel without CONFIG_ANON_VMA_NAME refuses it: Go's runtime (1.25 on) names every mapping
 * it makes so, by number, and stops asking after an EINVAL, and only after that (it ignores any other error). MCO
 * Advanced's libgojni.so (Go 1.27.2) asked as it started, and "syscall(172) is not supported" was all the log said of it
 * (package 669).
 */
/*
 * unshare: a new namespace for the process, which an app's process (no CAP_SYS_ADMIN) is refused, EPERM. ART's exec_utils
 * links it (the child it forks for dex2oat); nothing here forks.
 */
static int g_unshare(int flags)
{
    (void)flags;
    mg_set_errno(GE_PERM);
    return -1;
}

static int g_prctl(int option, unsigned long a, unsigned long b, unsigned long c, unsigned long d)
{
    bool answered;
    int r;
    (void)b; (void)c; (void)d;
    mg_trace("prctl(%d, 0x%lx)", option, a);
    /* The process's own: whether it may be traced and by whom, the signal at its parent's end (mg_proc.c). */
    r = mg_proc_prctl(option, a, &answered);
    if (answered) return r;
    if (option == 0x53564d41) {                                                                                             /* PR_SET_VMA */
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (option == 15 && a) {                       /* PR_SET_NAME */
        mg_strlcpy(mg_gthread_self()->name, (const char *)(mg_addr)a, sizeof(mg_gthread_self()->name));
        mg_thread_told(NULL, mg_gthread_self()->name);
    }
    if (option == 16 && a) mg_gthread_told_name(mg_gthread_self(), (char *)(mg_addr)a, 16);                                 /* PR_GET_NAME */
    /* (Linux's own run from 1 to some seventy, with a few of large numbers: granted. Another is none.) */
    if (option < 1 || (option > 80 && option < 0x10000)) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    return 0;
}

static int g_cacheflush(long start, long end, long flags)
{
    (void)flags;
    if (end > start) mg_icache_flush((void *)(mg_addr)start, (size_t)(end - start));
#if MG_ARCH_ARM32
    /* (Code run from a translation of it, on a page that was made writable and executable once and is written over without another mprotect.) */
    if (end > start) mg_shadow_drop((const u8 *)(mg_addr)start, (size_t)(end - start), false);
#endif
    return 0;
}

/*
 * rt_sigaction by number: the kernel's struct (handler, flags, restorer, a 64-bit mask) to bionic's 32-bit sigaction
 * (handler, a 32-bit mask, flags, restorer) and back; the mask's real-time half, which that has no room for, beside it.
 */
static long rt_sigaction(int sig, const gulong *act, gulong *old, size_t mask_size)
{
    /*
     * The kernel's struct sigaction -- handler, flags, restorer, then the 64-bit mask, each a long -- made bionic's and
     * back: on the 32-bit ABIs handler, mask (the lower 32 signals), flags, restorer; on the 64-bit ones flags (an int),
     * handler, mask, restorer (sigaction below).
     */
#if MG_GUEST_LP64
    typedef struct { int flags; gulong handler, mask, restorer; } bionic_sigaction;
#else
    typedef struct { gulong handler, mask, flags, restorer; } bionic_sigaction;
#endif
    typedef int (*sigaction_fn)(int, const bionic_sigaction *, bionic_sigaction *);
    bionic_sigaction in, out;
    int r;
    if (mask_size != 8) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    memset(&in, 0, sizeof(in));
    memset(&out, 0, sizeof(out));
    if (act) {
        in.handler = act[0];
        in.flags = (int)act[1];
        in.restorer = act[2];
        in.mask = act[3];
    }
#if !MG_GUEST_LP64
    {
        u32 rt = 0;
        mg_signal_action_rt(sig, NULL, &rt);
        r = ((sigaction_fn)mg_bionic_find("sigaction"))(sig, act ? &in : NULL, old ? &out : NULL);
        if (r == 0 && act) {
            const u32 upper = (u32)act[4];
            mg_signal_action_rt(sig, &upper, NULL);
        }
        if (r == 0 && old) old[4] = rt;
    }
#else
    r = ((sigaction_fn)mg_bionic_find("sigaction"))(sig, act ? &in : NULL, old ? &out : NULL);
#endif
    if (r == 0 && old) {
        old[0] = out.handler;
        old[1] = (gulong)out.flags;
        old[2] = out.restorer;
        old[3] = out.mask;
    }
    return r;
}

/*
 * A handler for a fault's signal asked for by the old sigaction's number (67), past libc's sigaction: refused. A fault in
 * guest code is this layer's to repair or report, never delivered to the guest (see "signals" below), and the code that
 * goes past libc so checks that it is: Gecko's mozglue installs its SIGSEGV handler with syscall(__NR_sigaction) and then
 * writes to a page of its own with no access, to see its handler called. Refused, it goes on without the handler, as it
 * does where a kernel will not have it. rt_sigaction's number (174) takes such a handler, as libc's sigaction does, and
 * calls it never: Go's runtime installs its handlers so, past libc, and ends when one is refused ("sigaction failed":
 * WhatsApp's libgojni.so as it loaded, package 578).
 */
static bool fault_signal_refused(long sig, long act)
{
    if (!act || (sig != 4 && sig != 7 && sig != 8 && sig != 11)) return false;
    mg_note_once("a handler for signal %ld asked for by system call is refused: faults are not delivered to guest handlers here", sig);
    mg_set_errno(GE_NOSYS);
    return true;
}

/* (madvise asks whose call it is: Go's runtime gives its heap's pages back by number, bionic/mg_libc_mem.c.) */
static MG_THREAD_LOCAL mg_addr t_syscall_site;

#if defined(_MSC_VER)
#include <intrin.h>
#pragma intrinsic(_ReturnAddress)
#define SYSCALL_CALLER() _ReturnAddress()
#else
#define SYSCALL_CALLER() MG_HOST_CALLER()
#endif

/*
 * A call by number this layer does not answer (ENOSYS): said once for each number, with the first such call's arguments and
 * whose code made it -- an svc's site, or syscall()'s caller. "syscall(120) is not supported" said nothing of what
 * libpairipcore.so asked clone for.
 */
static void syscall_unanswered(long nr, long a, long b, long c, long d, const void *from)
{
    static volatile u32 said[32];
    const char *lib = NULL;
    const void *sym = NULL, *base = NULL;
    if (nr >= 0 && nr < 1024) {
        u32 bit = 1u << (nr & 31);
        if (said[nr >> 5] & bit) return;
        said[nr >> 5] |= bit;
    }
    if (from) mg_ld_symbol_at(from, &lib, &sym, &base);
    mg_note_once("syscall(%ld) is not supported (0x%lx, 0x%lx, 0x%lx, 0x%lx, from %s+0x%x)", nr, (unsigned long)a, (unsigned long)b, (unsigned long)c,
                 (unsigned long)d, lib ? lib : "the layer", lib ? (unsigned)((const u8 *)from - (const u8 *)base) : 0u);
}

/* (tkill and tgkill, below.) */
static int g_tgkill(int tgid, int tid, int sig);
static int g_tkill(int tid, int sig);
/* (process_vm_readv and process_vm_writev, below.) */
typedef struct g_vm_iovec g_vm_iovec;
static gssize g_process_vm_readv(int pid, const g_vm_iovec *local, gulong nl, const g_vm_iovec *remote, gulong nr, gulong flags);
static gssize g_process_vm_writev(int pid, const g_vm_iovec *local, gulong nl, const g_vm_iovec *remote, gulong nr, gulong flags);
/* (The processes' calls, below.) */
static int g_kill(int pid, int sig);
static int g_fork(void);
static int g_vfork(void);
static int g_wait4(int pid, int *status, int options, void *rusage);
static int g_waitid(int idtype, int id, void *info, int options);
static int g_execve(const char *path, char *const *argv, char *const *envp);

/*
 * syscall(): the handful that code calls by number. ARM EABI numbers. Gecko's mozglue installs its signal handlers with
 * syscall(__NR_sigaction) (67), past libc's sigaction, whose old struct is bionic's 32-bit one.
 */
static long g_syscall(long nr, long a, long b, long c, long d, long e, long f)
{
    typedef int (*gettime_fn)(int, void *);
    typedef int (*sigaction_fn)(int, const void *, void *);
    typedef int (*sigaltstack_fn)(const void *, void *);
    typedef int (*memfd_fn)(const char *, unsigned);
    typedef int (*munmap_fn)(void *, size_t);
    typedef int (*timerfd_create_fn)(int, int);
    typedef int (*timerfd_settime_fn)(int, int, const void *, void *);
    typedef int (*timerfd_gettime_fn)(int, void *);
    typedef int (*pipe2_fn)(int *, int);
    typedef int (*epoll_create1_fn)(int);
    typedef int (*epoll_ctl_fn)(int, int, int, void *);
    typedef int (*epoll_wait_fn)(int, void *, int, int);
    typedef int (*nanosleep_fn)(const void *, void *);
    typedef int (*madvise_fn)(void *, size_t, int);
    typedef int (*mincore_fn)(void *, size_t, void *);
    typedef int (*epoll_pwait_fn)(int, void *, int, int, const void *);
    typedef int (*fallocate_fn)(int, i64, i64);
    typedef int (*eventfd_fn)(unsigned, int);
    typedef int (*inotify_init1_fn)(int);
    typedef int (*inotify_add_fn)(int, const char *, u32);
    typedef long (*io_fn)(int, void *, size_t);
    typedef int (*open_fn)(const char *, int, unsigned);
    typedef int (*openat_fn)(int, const char *, int, unsigned);
    typedef int (*fd_fn)(int);
    typedef int (*fd2_fn)(int, int);
    typedef int (*path_fn)(const char *);
    typedef int (*path_int_fn)(const char *, int);
    typedef int (*path2_fn)(const char *, const char *);
    typedef int (*path_buf_fn)(const char *, void *);
    typedef int (*fd_buf_fn)(int, void *);
    typedef int (*at_fn)(int, const char *, int);
    typedef int (*at_buf_fn)(int, const char *, void *, int);
    typedef int (*at_int_fn)(int, const char *, int, int);
    typedef int (*renameat_fn)(int, const char *, int, const char *);
    typedef long (*readlink_fn)(const char *, char *, size_t);
    typedef goff (*lseek_fn)(int, goff, int);
    typedef i64 (*lseek64_fn)(int, i64, int);
    typedef int (*fcntl_fn)(int, int, uintptr_t);
    typedef int (*ioctl_fn)(int, unsigned, void *);
    typedef int (*dup3_fn)(int, int, int);
    typedef int (*affinity_fn)(int, size_t, void *);
    typedef int (*socket_fn)(int, int, int);
    typedef int (*sock_addr_fn)(int, const void *, u32);
    typedef int (*sock_name_fn)(int, void *, u32 *);
    typedef int (*accept4_fn)(int, void *, u32 *, int);
    typedef int (*socketpair_fn)(int, int, int, int *);
    typedef gssize (*send_fn)(int, const void *, size_t, int);
    typedef gssize (*recv_fn)(int, void *, size_t, int);
    typedef gssize (*sendto_fn)(int, const void *, size_t, int, const void *, u32);
    typedef gssize (*recvfrom_fn)(int, void *, size_t, int, void *, u32 *);
    typedef int (*setsockopt_fn)(int, int, int, const void *, u32);
    typedef int (*getsockopt_fn)(int, int, int, void *, u32 *);
    typedef gssize (*msg_fn)(int, void *, int);
    typedef int (*sendmmsg_fn)(int, void *, unsigned, int);
    typedef int (*recvmmsg_fn)(int, void *, unsigned, int, const void *);
    typedef gssize (*pio_fn)(int, void *, size_t, i64);
    typedef int (*ftruncate64_fn)(int, i64);
    typedef gssize (*getdents_fn)(int, void *, size_t);
    typedef long (*readlinkat_fn)(int, const char *, char *, size_t);
    typedef int (*fchownat_fn)(int, const char *, int, int, int);
    typedef int (*mknodat_fn)(int, const char *, unsigned, gulong);
    typedef int (*utimensat_fn)(int, const char *, const void *, int);
    typedef char *(*getcwd_fn)(char *, size_t);
    typedef int (*buf_fn)(void *);
    typedef int (*buf2_fn)(void *, void *);
    typedef int (*id_fn)(void);
    typedef int (*mprotect_fn)(void *, size_t, int);
    typedef int (*poll_fn)(void *, unsigned, int);
    typedef int (*ppoll_fn)(void *, unsigned, const void *, const void *);
    typedef int (*rlimit_fn)(int, void *);
    typedef int (*prlimit_fn)(int, int, const void *, void *);
    typedef int (*path_ids_fn)(const char *, int, int);
    typedef int (*path_len_fn)(const char *, i64);
    typedef int (*three_fn)(int, int, int);
    typedef int (*buf3_fn)(void *, void *, void *);
    typedef long (*times_fn)(void *);
    typedef gssize (*iov_fn)(int, const void *, int);
    typedef gssize (*iov_at_fn)(int, const void *, int, i64);
    typedef gssize (*sendfile_fn)(int, int, i64 *, size_t);
    typedef int (*mem_len_fn)(void *, size_t);
    typedef void *(*mremap_fn)(void *, size_t, size_t, int, void *);
    typedef gssize (*readahead_fn)(int, i64, size_t);
    typedef int (*itimer_fn)(int, const void *, void *);
    typedef int (*select_fn)(int, void *, void *, void *, void *);
    typedef int (*linkat_fn)(int, const char *, int, const char *, int);
    typedef int (*symlinkat_fn)(const char *, int, const char *);
    typedef int (*clock_nanosleep_fn)(int, int, const void *, void *);
#if MG_GUEST_CODE && !MG_ARCH_ARM32
    {
        /* Another ABI's number and arguments, made 32-bit ARM's, which the calls below are written in (mg_syscall_abi.c). */
        long args[6], arm;
        args[0] = a; args[1] = b; args[2] = c; args[3] = d; args[4] = e; args[5] = f;
        arm = mg_syscall_abi_to_arm(nr, args);
        if (arm == -2) {
            mg_set_errno(GE_INVAL);
            return -1;
        }
        if (arm < 0) {
            mg_note_once("syscall(%ld) is not supported", nr);
            mg_set_errno(GE_NOSYS);
            return -1;
        }
        nr = arm;
        a = args[0]; b = args[1]; c = args[2]; d = args[3]; e = args[4]; f = args[5];
    }
#endif
    MG_VFORK_CALL();
    switch (nr) {
    case 67:                                                                                                  /* sigaction */
        if (fault_signal_refused(a, b)) return -1;
        return ((sigaction_fn)mg_bionic_find("sigaction"))((int)a, (const void *)(mg_addr)b, (void *)(mg_addr)c);
    case 174: return rt_sigaction((int)a, (const gulong *)(mg_addr)b, (gulong *)(mg_addr)c, (size_t)d);     /* rt_sigaction */
    case 186: return ((sigaltstack_fn)mg_bionic_find("sigaltstack"))((const void *)(mg_addr)a, (void *)(mg_addr)b);  /* sigaltstack */
    case 385: return ((memfd_fn)mg_bionic_find("memfd_create"))((const char *)(mg_addr)a, (unsigned)b);           /* memfd_create */
    case 20: return g_getpid();                                            /* getpid */
    case 256:                                                             /* set_tid_address: gettid's answer (the word is not cleared at the thread's end) */
    case 224: {                                                           /* gettid */
        const i64 child = g_virtual_process ? g_virtual_process(MEGLER_PROCESS_CHILD_TID, 0, 0, 0) : 0;
        return child > 0 ? (long)child : mg_gthread_told_tid(mg_gthread_self());
    }
    case 240: {                                                           /* futex */
        /* (Whose, for a thread of one of the app's other processes: ART's own locks are none to stop for good at, mg_process_may_stop.) */
        mg_gthread *const t = g_other_processes ? mg_gthread_self() : NULL;
        long r;
        if (t) t->futex_from = t_syscall_site ? t_syscall_site : (mg_addr)SYSCALL_CALLER();
        r = mg_g_futex((volatile i32 *)(mg_addr)a, (int)b, (int)c, (const void *)(mg_addr)d, (volatile i32 *)(mg_addr)e, (int)f);
        if (t) t->futex_from = 0;
        return r;
    }
    case 263: return ((gettime_fn)mg_bionic_find("clock_gettime"))((int)a, (void *)(mg_addr)b);          /* clock_gettime */
    case 192: return (long)(mg_addr)mg_g_mmap2((void *)(mg_addr)a, (size_t)b, (int)c, (int)d, (int)e, (u32)f);   /* mmap2 */
    case 91: return ((munmap_fn)mg_bionic_find("munmap"))((void *)(mg_addr)a, (size_t)b);                         /* munmap */
    case 384: mg_random((void *)(mg_addr)a, (size_t)b); return b;          /* getrandom */
    case 376: return (long)g_process_vm_readv((int)a, (const g_vm_iovec *)(mg_addr)b, (gulong)c, (const g_vm_iovec *)(mg_addr)d, (gulong)e, (gulong)f);   /* process_vm_readv */
    case 377: return (long)g_process_vm_writev((int)a, (const g_vm_iovec *)(mg_addr)b, (gulong)c, (const g_vm_iovec *)(mg_addr)d, (gulong)e, (gulong)f);  /* process_vm_writev */
    case 158: mg_g_sched_yield(); return 0;                                /* sched_yield */
    case 238: return g_tkill((int)a, (int)b);                              /* tkill */
    case 268: return g_tgkill((int)a, (int)b, (int)c);                     /* tgkill */
    case 37: return g_kill((int)a, (int)b);                                /* kill */
    /* The app's processes (mg_proc.c): vfork, the waits, ptrace, exec; fork, clone, wait4 and exit below. */
    case 190: return g_vfork();                                            /* vfork */
    case 280: return g_waitid((int)a, (int)b, (void *)(mg_addr)c, (int)d);                                    /* waitid */
    case 26: return mg_proc_ptrace((int)a, (int)b, (mg_addr)c, (mg_addr)d);                                   /* ptrace, raw */
    case 11: return g_execve((const char *)(mg_addr)a, (char *const *)(mg_addr)b, (char *const *)(mg_addr)c); /* execve */
    case 0xF0002: return g_cacheflush(a, b, c);                            /* __ARM_NR_cacheflush */
    case 345: return mg_g_getcpu((u32 *)(mg_addr)a, (u32 *)(mg_addr)b);    /* getcpu */
    case 350: return ((timerfd_create_fn)mg_bionic_find("timerfd_create"))((int)a, (int)b);
    case 353: return ((timerfd_settime_fn)mg_bionic_find("timerfd_settime"))((int)a, (int)b, (const void *)(mg_addr)c, (void *)(mg_addr)d);
    case 354: return ((timerfd_gettime_fn)mg_bionic_find("timerfd_gettime"))((int)a, (void *)(mg_addr)b);
    /* Pipes, epoll and eventfd asked for by number, as the libc's own are: Discord's media engine made its event loop so, and
       each said "syscall(...) is not supported" (package 570). */
    case 42: return ((pipe2_fn)mg_bionic_find("pipe2"))((int *)(mg_addr)a, 0);                                        /* pipe */
    case 359: return ((pipe2_fn)mg_bionic_find("pipe2"))((int *)(mg_addr)a, (int)b);                                  /* pipe2 */
    case 250: return ((epoll_create1_fn)mg_bionic_find("epoll_create1"))(0);                                          /* epoll_create */
    case 357: return ((epoll_create1_fn)mg_bionic_find("epoll_create1"))((int)a);                                     /* epoll_create1 */
    case 251: return ((epoll_ctl_fn)mg_bionic_find("epoll_ctl"))((int)a, (int)b, (int)c, (void *)(mg_addr)d);        /* epoll_ctl */
    case 252: return ((epoll_wait_fn)mg_bionic_find("epoll_wait"))((int)a, (void *)(mg_addr)b, (int)c, (int)d);       /* epoll_wait */
    case 351: return ((eventfd_fn)mg_bionic_find("eventfd"))((unsigned)a, 0);                                         /* eventfd */
    case 356: return ((eventfd_fn)mg_bionic_find("eventfd"))((unsigned)a, (int)b);                                    /* eventfd2 */
    /* signalfd by number, as the libc's own (mg_libc_io.c): the kernel's set of 64 signals, and its size. */
    case 349: return mg_fd_signalfd4((int)a, (const void *)(mg_addr)b, (size_t)c, 0);                                 /* signalfd */
    case 355: return mg_fd_signalfd4((int)a, (const void *)(mg_addr)b, (size_t)c, (int)d);                            /* signalfd4 */
    /* inotify by number, as the libc's own (mg_libc_io.c). */
    case 316: return ((inotify_init1_fn)mg_bionic_find("inotify_init1"))(0);                                          /* inotify_init */
    case 360: return ((inotify_init1_fn)mg_bionic_find("inotify_init1"))((int)a);                                     /* inotify_init1 */
    case 317: return ((inotify_add_fn)mg_bionic_find("inotify_add_watch"))((int)a, (const char *)(mg_addr)b, (u32)c); /* inotify_add_watch */
    case 318: return ((fd2_fn)mg_bionic_find("inotify_rm_watch"))((int)a, (int)b);                                   /* inotify_rm_watch */
    /* Files by number, as the libc's own: TikTok Lite keeps its native libraries compressed in its APK, and its loader
       (libzoin) writes each out with syscall(__NR_open). That said "syscall(5) is not supported" and ENOSYS ("open
       decompress path failed ... 38 Function not implemented"), and the app ended at start without its libraries
       (KevaInitTask, package 576). */
    case 3: return ((io_fn)mg_bionic_find("read"))((int)a, (void *)(mg_addr)b, (size_t)c);                           /* read */
    case 4: return ((io_fn)mg_bionic_find("write"))((int)a, (void *)(mg_addr)b, (size_t)c);                          /* write */
    case 5: return ((open_fn)mg_bionic_find("open"))((const char *)(mg_addr)a, (int)b, (unsigned)c);                 /* open */
    case 6: return ((fd_fn)mg_bionic_find("close"))((int)a);                                                         /* close */
    case 10: return ((path_fn)mg_bionic_find("unlink"))((const char *)(mg_addr)a);                                   /* unlink */
    case 19: return ((lseek_fn)mg_bionic_find("lseek"))((int)a, b, (int)c);                                          /* lseek */
    case 33: return ((path_int_fn)mg_bionic_find("access"))((const char *)(mg_addr)a, (int)b);                       /* access */
    case 38: return ((path2_fn)mg_bionic_find("rename"))((const char *)(mg_addr)a, (const char *)(mg_addr)b);        /* rename */
    case 39: return ((path_int_fn)mg_bionic_find("mkdir"))((const char *)(mg_addr)a, (int)b);                        /* mkdir */
    case 40: return ((path_fn)mg_bionic_find("rmdir"))((const char *)(mg_addr)a);                                    /* rmdir */
    case 41: return ((fd_fn)mg_bionic_find("dup"))((int)a);                                                          /* dup */
    case 54: return ((ioctl_fn)mg_bionic_find("ioctl"))((int)a, (unsigned)b, (void *)(mg_addr)c);                    /* ioctl */
    case 63: return ((fd2_fn)mg_bionic_find("dup2"))((int)a, (int)b);                                                /* dup2 */
    case 85: return ((readlink_fn)mg_bionic_find("readlink"))((const char *)(mg_addr)a, (char *)(mg_addr)b, (size_t)c);  /* readlink */
    case 118: return ((fd_fn)mg_bionic_find("fsync"))((int)a);                                                       /* fsync */
    case 140: {                                                                                     /* _llseek: high, low, result, whence */
        i64 at = ((lseek64_fn)mg_bionic_find("lseek64"))((int)a, (i64)(((u64)(u32)b << 32) | (u32)c), (int)e);
        if (at < 0) return -1;
        memcpy((void *)(mg_addr)d, &at, 8);
        return 0;
    }
    case 195: return ((path_buf_fn)mg_bionic_find("stat64"))((const char *)(mg_addr)a, (void *)(mg_addr)b);         /* stat64 */
    case 196: return ((path_buf_fn)mg_bionic_find("lstat64"))((const char *)(mg_addr)a, (void *)(mg_addr)b);        /* lstat64 */
    case 197: return ((fd_buf_fn)mg_bionic_find("fstat64"))((int)a, (void *)(mg_addr)b);                             /* fstat64 */
    case 221: return ((fcntl_fn)mg_bionic_find("fcntl"))((int)a, (int)b, (uintptr_t)c);                              /* fcntl64 */
    case 322: return ((openat_fn)mg_bionic_find("openat"))((int)a, (const char *)(mg_addr)b, (int)c, (unsigned)d);   /* openat */
    case 323: return ((at_fn)mg_bionic_find("mkdirat"))((int)a, (const char *)(mg_addr)b, (int)c);                   /* mkdirat */
    /* (A named pipe, as the libc's mkfifo makes one: mg_libc_io.c, "Named pipes".) */
    case 14: return ((mknodat_fn)mg_bionic_find("mknodat"))(-100, (const char *)(mg_addr)a, (unsigned)b, (gulong)c);          /* mknod */
    case 324: return ((mknodat_fn)mg_bionic_find("mknodat"))((int)a, (const char *)(mg_addr)b, (unsigned)c, (gulong)d);     /* mknodat */
    case 327: return ((at_buf_fn)mg_bionic_find("fstatat64"))((int)a, (const char *)(mg_addr)b, (void *)(mg_addr)c, (int)d);  /* fstatat64 */
    case 328: return ((at_fn)mg_bionic_find("unlinkat"))((int)a, (const char *)(mg_addr)b, (int)c);                  /* unlinkat */
    case 329: return ((renameat_fn)mg_bionic_find("renameat"))((int)a, (const char *)(mg_addr)b, (int)c, (const char *)(mg_addr)d);  /* renameat */
    case 334: return ((at_int_fn)mg_bionic_find("faccessat"))((int)a, (const char *)(mg_addr)b, (int)c, (int)d);     /* faccessat */
    case 358: return ((dup3_fn)mg_bionic_find("dup3"))((int)a, (int)b, (int)c);                                      /* dup3 */
    /* syncfs: the file system a descriptor is on is synced as sync() syncs it, which is nothing more than Windows does
       with what was written (it outlives the app); a descriptor not open is EBADF. Google Maps asks at start, and it
       said "syscall(373) is not supported" (package 576). */
    case 373: return ((fcntl_fn)mg_bionic_find("fcntl"))((int)a, 1 /* F_GETFD */, 0) < 0 ? -1 : 0;                  /* syncfs */
    /*
     * What Go's runtime calls by number, having no libc calls of its own on Linux: its sleeps (sysmon's, between its looks,
     * which without one spun), its threads' signal masks (the kernel's 64-bit sets, bionic's 32), memory given back, the
     * network poller's wait (without which it ends: "netpoll failed"), a descriptor's flags, the process's end; and
     * fallocate, its offset and length in register pairs (WhatsApp asked).
     */
    case 162: return ((nanosleep_fn)mg_bionic_find("nanosleep"))((const void *)(mg_addr)a, (void *)(mg_addr)b);      /* nanosleep */
    case 175: {                                                                                       /* rt_sigprocmask */
        u64 set = 0, old = 0;
        int e;
        if (d != 8) {
            mg_set_errno(GE_INVAL);
            return -1;
        }
        if (b) memcpy(&set, (const void *)(mg_addr)b, 8);
        e = mg_signal_mask64((int)a, b ? &set : NULL, c ? &old : NULL);
        if (e) {
            mg_set_errno(e);
            return -1;
        }
        if (c) memcpy((void *)(mg_addr)c, &old, 8);
        return 0;
    }
    case 220: return ((madvise_fn)mg_bionic_find("madvise"))((void *)(mg_addr)a, (size_t)b, (int)c);                 /* madvise */
    case 219: return ((mincore_fn)mg_bionic_find("mincore"))((void *)(mg_addr)a, (size_t)b, (void *)(mg_addr)c);     /* mincore */
    case 346: return ((epoll_pwait_fn)mg_bionic_find("epoll_pwait64"))((int)a, (void *)(mg_addr)b, (int)c, (int)d, (const void *)(mg_addr)e);  /* epoll_pwait */
    case 55: return ((fcntl_fn)mg_bionic_find("fcntl"))((int)a, (int)b, (uintptr_t)c);                                /* fcntl */
    case 1:                                                               /* exit */
    case 2:                                                               /* fork */
    case 114:                                                             /* wait4 */
    case 120:                                                             /* clone: flags, stack, ptid, tls, ctid */
        if (!g_virtual_process) {
            /* The app's processes (mg_proc.c): fork, clone without CLONE_VM, wait4; exit ends a fork's child, of one
               thread (the app's own process has no thread that ends so: unanswered, as before). */
            switch (nr) {
            case 2: return g_fork();
            case 114: return g_wait4((int)a, (int *)(mg_addr)b, (int)c, (void *)(mg_addr)d);
            case 120:
                if (a & 0x100) {
                    mg_note_once("syscall(clone, flags 0x%lx): a thread made by number is not had here (ENOSYS)", a);
                    mg_set_errno(GE_NOSYS);
                    return -1;
                }
                if (b) mg_note_once("syscall(clone, flags 0x%lx, stack 0x%lx): the child goes on on its copy of the caller's stack", a, b);
                return mg_proc_fork((u32)a, (void *)(mg_addr)c, (void *)(mg_addr)e, "clone");
            default:
                if (mg_proc_pid() != 4242) {
                    t_syscall_site = 0;
                    exit_now((int)a, "exit");
                }
                break;
            }
        }
        /* (A process of the ARM64 translator's has these from its own process model, megler_set_arm64_process_host;
         * anywhere else an exit is not answered, as before, and said with its caller as any other.) */
        if (!g_virtual_process || (nr == 120 && !(a == 17 && !b && !c && !d && !e))) {
            syscall_unanswered(nr, a, b, c, d, t_syscall_site ? (const void *)t_syscall_site : SYSCALL_CALLER());
            mg_set_errno(GE_NOSYS);
            return -1;
        }
        if (nr == 2 || nr == 120) return g_fork();
        if (nr == 114) return g_wait4((int)a, (int *)(mg_addr)b, (int)c, (void *)(mg_addr)d);
        t_syscall_site = 0;
        exit_now((int)a, "exit");
        return 0;
    case 248:                                                                                                          /* exit_group */
        t_syscall_site = 0;            /* (out of the call for good: a guarded call ended so goes on from its setjmp) */
        exit_now((int)a, "exit_group");
        return 0;
    case 352: {                                                                                     /* fallocate */
        int r;
        if (b != 0) {
            mg_set_errno(95);                     /* EOPNOTSUPP: only the plain kind, which posix_fallocate is */
            return -1;
        }
        r = ((fallocate_fn)mg_bionic_find("posix_fallocate64"))((int)a, (i64)(((u64)(u32)d << 32) | (u32)c), (i64)(((u64)(u32)f << 32) | (u32)e));
        if (r) {
            mg_set_errno(r);
            return -1;
        }
        return 0;
    }
    /* The processors a thread may run on: any, as the libc's sched_*affinity say (Sonolus's Unity asked by number). The
       raw call returns the size of the mask it wrote, the libc's 0. */
    case 241: return ((affinity_fn)mg_bionic_find("sched_setaffinity"))((int)a, (size_t)b, (void *)(mg_addr)c);      /* sched_setaffinity */
    case 242:                                                                                                         /* sched_getaffinity */
        if (((affinity_fn)mg_bionic_find("sched_getaffinity"))((int)a, (size_t)b, (void *)(mg_addr)c) != 0) return -1;
        return (long)(b < 4 ? b : 4);
    /*
     * Sockets by number, as Go's net and syscall packages make them, past libc: Psiphon's tunnel core in WhatsApp's
     * libgojni.so, which WhatsApp makes as it starts. Each is the libc's call of that name here. splice, which Go tries
     * before it copies from one socket to another, is the kernel's answer for sockets it will not splice (EINVAL), on
     * which Go copies them itself; ENOSYS it would take for the copy's own error.
     */
    case 281: return ((socket_fn)mg_bionic_find("socket"))((int)a, (int)b, (int)c);                                     /* socket */
    case 282: return ((sock_addr_fn)mg_bionic_find("bind"))((int)a, (const void *)(mg_addr)b, (u32)c);                   /* bind */
    case 283: return ((sock_addr_fn)mg_bionic_find("connect"))((int)a, (const void *)(mg_addr)b, (u32)c);                /* connect */
    case 284: return ((fd2_fn)mg_bionic_find("listen"))((int)a, (int)b);                                                 /* listen */
    case 285: return ((sock_name_fn)mg_bionic_find("accept"))((int)a, (void *)(mg_addr)b, (u32 *)(mg_addr)c);            /* accept */
    case 286: return ((sock_name_fn)mg_bionic_find("getsockname"))((int)a, (void *)(mg_addr)b, (u32 *)(mg_addr)c);       /* getsockname */
    case 287: return ((sock_name_fn)mg_bionic_find("getpeername"))((int)a, (void *)(mg_addr)b, (u32 *)(mg_addr)c);       /* getpeername */
    case 288: return ((socketpair_fn)mg_bionic_find("socketpair"))((int)a, (int)b, (int)c, (int *)(mg_addr)d);           /* socketpair */
    case 289: return ((send_fn)mg_bionic_find("send"))((int)a, (const void *)(mg_addr)b, (size_t)c, (int)d);              /* send */
    case 290: return ((sendto_fn)mg_bionic_find("sendto"))((int)a, (const void *)(mg_addr)b, (size_t)c, (int)d, (const void *)(mg_addr)e, (u32)f);  /* sendto */
    case 291: return ((recv_fn)mg_bionic_find("recv"))((int)a, (void *)(mg_addr)b, (size_t)c, (int)d);                    /* recv */
    case 292: return ((recvfrom_fn)mg_bionic_find("recvfrom"))((int)a, (void *)(mg_addr)b, (size_t)c, (int)d, (void *)(mg_addr)e, (u32 *)(mg_addr)f);  /* recvfrom */
    case 293: return ((fd2_fn)mg_bionic_find("shutdown"))((int)a, (int)b);                                               /* shutdown */
    case 294: return ((setsockopt_fn)mg_bionic_find("setsockopt"))((int)a, (int)b, (int)c, (const void *)(mg_addr)d, (u32)e);  /* setsockopt */
    case 295: return ((getsockopt_fn)mg_bionic_find("getsockopt"))((int)a, (int)b, (int)c, (void *)(mg_addr)d, (u32 *)(mg_addr)e);  /* getsockopt */
    case 296: return ((msg_fn)mg_bionic_find("sendmsg"))((int)a, (void *)(mg_addr)b, (int)c);                            /* sendmsg */
    case 297: return ((msg_fn)mg_bionic_find("recvmsg"))((int)a, (void *)(mg_addr)b, (int)c);                            /* recvmsg */
    case 365: return ((recvmmsg_fn)mg_bionic_find("recvmmsg"))((int)a, (void *)(mg_addr)b, (unsigned)c, (int)d, (const void *)(mg_addr)e);  /* recvmmsg */
    case 366: return ((accept4_fn)mg_bionic_find("accept4"))((int)a, (void *)(mg_addr)b, (u32 *)(mg_addr)c, (int)d);     /* accept4 */
    case 374: return ((sendmmsg_fn)mg_bionic_find("sendmmsg"))((int)a, (void *)(mg_addr)b, (unsigned)c, (int)d);         /* sendmmsg */
    case 340:                                                                                                            /* splice */
        mg_set_errno(GE_INVAL);
        return -1;
    /*
     * The files of Go's os package by number too: reads and writes at an offset (in the register pair after a pad), a
     * file's lock, its data synced, its size (after a pad), a directory's entries, a link read, a file's mode, owner and
     * times, a file system's size, the working directory. Psiphon keeps its data in a Bolt database, which opens, locks,
     * reads, writes, syncs and grows its file so. An owner is not kept here (for a file that is there, done), and of a mode
     * only its write bits (fchmodat, fchmod).
     */
    case 180: return ((pio_fn)mg_bionic_find("pread64"))((int)a, (void *)(mg_addr)b, (size_t)c, (i64)(((u64)(u32)f << 32) | (u32)e));   /* pread64 */
    case 181: return ((pio_fn)mg_bionic_find("pwrite64"))((int)a, (void *)(mg_addr)b, (size_t)c, (i64)(((u64)(u32)f << 32) | (u32)e));  /* pwrite64 */
    case 143: return ((fd2_fn)mg_bionic_find("flock"))((int)a, (int)b);                                                  /* flock */
    case 148: return ((fd_fn)mg_bionic_find("fdatasync"))((int)a);                                                       /* fdatasync */
    case 194: return ((ftruncate64_fn)mg_bionic_find("ftruncate64"))((int)a, (i64)(((u64)(u32)d << 32) | (u32)c));      /* ftruncate64 */
    case 217: return ((getdents_fn)mg_bionic_find("getdents64"))((int)a, (void *)(mg_addr)b, (size_t)c);                 /* getdents64 */
    case 141: return (glong)mg_getdents((int)a, (void *)(mg_addr)b, (size_t)c);                                          /* getdents */
    case 332: return ((readlinkat_fn)mg_bionic_find("readlinkat"))((int)a, (const char *)(mg_addr)b, (char *)(mg_addr)c, (size_t)d);  /* readlinkat */
    case 94: return ((fd2_fn)mg_bionic_find("fchmod"))((int)a, (int)b);                                                  /* fchmod */
    case 95: case 207: return ((fcntl_fn)mg_bionic_find("fcntl"))((int)a, 1 /* F_GETFD */, 0) < 0 ? -1 : 0;              /* fchown, fchown32 */
    case 325: return ((fchownat_fn)mg_bionic_find("fchownat"))((int)a, (const char *)(mg_addr)b, (int)c, (int)d, (int)e);  /* fchownat */
    case 333: return ((at_int_fn)mg_bionic_find("fchmodat"))((int)a, (const char *)(mg_addr)b, (int)c, 0);               /* fchmodat: its write bits kept */
    case 348: return ((utimensat_fn)mg_bionic_find("utimensat"))((int)a, (const char *)(mg_addr)b, (const void *)(mg_addr)c, (int)d);  /* utimensat */
    case 266: return ((path_buf_fn)mg_bionic_find("statfs64"))((const char *)(mg_addr)a, (void *)(mg_addr)c);          /* statfs64: path, size, buffer */
    case 267: return ((fd_buf_fn)mg_bionic_find("fstatfs64"))((int)a, (void *)(mg_addr)c);                              /* fstatfs64 */
    case 183: {                                                                                     /* getcwd: the length, the NUL in it */
        char *at = ((getcwd_fn)mg_bionic_find("getcwd"))((char *)(mg_addr)a, (size_t)b);
        return at ? (long)strlen(at) + 1 : -1;
    }
    /*
     * And the rest Go's packages ask the kernel for directly: the system's name, the ids (the 32-bit calls and the old
     * ones), the parent's pid, the time of day, a page's access, poll, and the limits, which Go's syscall package reads as
     * it starts, to raise the one on descriptors (prlimit64, or ugetrlimit where that is not there): as getrlimit says
     * here, and a new one taken as setrlimit takes it.
     */
    case 122: return ((buf_fn)mg_bionic_find("uname"))((void *)(mg_addr)a);                                              /* uname */
    /* umask by number, as Go's syscall.Umask asks: rclone's VFS (Haven's libgojni.so on x64, issue #42) read -ENOSYS as a mask,
       "37777777732", refused it as no octal mode and ended the app with _exit(1). */
    case 60: return ((fd_fn)mg_bionic_find("umask"))((int)a);                                                            /* umask */
    /* sysinfo by number, as the libc's own: Geekbench 5's libgeekbench.so has a sysinfo of its own (push {r4, r7}; mov r7, #116;
       svc 0; pop; movs r0, r0; bxpl lr), which returns only when the call gave 0 or more -- Linux's never fails -- and otherwise
       runs on into the function after it (SHA-1's start, which stored to -ENOSYS + 32): "syscall(116) is not supported" and an
       alignment fault in "libgeekbench.so sysinfo" at its start (the Elite x3, 681). */
    case 116: return ((buf_fn)mg_bionic_find("sysinfo"))((void *)(mg_addr)a);                                            /* sysinfo */
    case 24: case 199: return ((id_fn)mg_bionic_find("getuid"))();                                                       /* getuid32 */
    case 47: case 200: return ((id_fn)mg_bionic_find("getgid"))();                                                       /* getgid32 */
    case 49: case 201: return ((id_fn)mg_bionic_find("geteuid"))();                                                      /* geteuid32 */
    case 50: case 202: return ((id_fn)mg_bionic_find("getegid"))();                                                      /* getegid32 */
    case 64: return ((id_fn)mg_bionic_find("getppid"))();                                                                /* getppid */
    case 78: return ((buf2_fn)mg_bionic_find("gettimeofday"))((void *)(mg_addr)a, (void *)(mg_addr)b);                   /* gettimeofday */
    case 125: return ((mprotect_fn)mg_bionic_find("mprotect"))((void *)(mg_addr)a, (size_t)b, (int)c);                   /* mprotect */
    case 168: return ((poll_fn)mg_bionic_find("poll"))((void *)(mg_addr)a, (unsigned)b, (int)c);                         /* poll */
    case 335: { /* pselect6 packs the signal mask and its size in argument six. */
        typedef int (*pselect_fn)(int, u32 *, u32 *, u32 *, const void *, const void *);
        const gulong *arg = (const gulong *)(mg_addr)f;
        const void *mask = arg ? (const void *)(mg_addr)arg[0] : 0;
        if (mask && arg[1] != 8) {
            mg_set_errno(GE_INVAL);
            return -1;
        }
        return ((pselect_fn)mg_bionic_find("pselect64"))((int)a, (u32 *)(mg_addr)b,
            (u32 *)(mg_addr)c, (u32 *)(mg_addr)d, (const void *)(mg_addr)e, mask);
    }
    case 336: return ((ppoll_fn)mg_bionic_find("ppoll64"))((void *)(mg_addr)a, (unsigned)b, (const void *)(mg_addr)c, (const void *)(mg_addr)d);  /* ppoll */
    case 191: return ((rlimit_fn)mg_bionic_find("getrlimit"))((int)a, (void *)(mg_addr)b);                               /* ugetrlimit */
    case 75: return 0;                                                                                                   /* setrlimit */
    case 369: return ((prlimit_fn)mg_bionic_find("prlimit64"))((int)a, (int)b, (const void *)(mg_addr)c, (void *)(mg_addr)d);  /* prlimit64 */
    /* The program break: none to move here, so 0, which Go's runtime takes for no break (sbrk0, as its 32-bit heap looks
       where to begin), and a caller that asked for a new one for a break it cannot move. */
    case 45: return 0;                                                                                                   /* brk */
    /* The thread's capabilities: none, as an app has (an unknown version of the header asked for is told the one there is,
       with EINVAL, as Linux tells it); setting them is refused. */
    case 184: {                                                                                     /* capget: header, data */
        u32 *hdr = (u32 *)(mg_addr)a;
        if (!hdr) {
            mg_set_errno(GE_FAULT);
            return -1;
        }
        if (hdr[0] != 0x19980330u && hdr[0] != 0x20071026u && hdr[0] != 0x20080522u) {
            hdr[0] = 0x20080522u;
            mg_set_errno(GE_INVAL);
            return -1;
        }
        if (b) memset((void *)(mg_addr)b, 0, hdr[0] == 0x19980330u ? 12 : 24);
        return 0;
    }
    case 185:                                                                                                            /* capset */
        mg_set_errno(GE_PERM);
        return -1;
    /*
     * And what else the C library here has, for code that is not C -- Go's and Rust's, static programs' --, which asks for it by
     * number: each as the call of that name does it. Go's net.Buffers writes a connection's pieces with writev, os.Chdir is
     * chdir (Jump VPN's tunnel, a site report). Where the kernel answers otherwise than the C library, it is made the kernel's.
     */
    case 8: return ((open_fn)mg_bionic_find("open"))((const char *)(mg_addr)a, 0x241 /* O_WRONLY, O_CREAT, O_TRUNC */, (unsigned)b);  /* creat */
    case 9: return ((path2_fn)mg_bionic_find("link"))((const char *)(mg_addr)a, (const char *)(mg_addr)b);                /* link */
    case 12: return ((path_fn)mg_bionic_find("chdir"))((const char *)(mg_addr)a);                                        /* chdir */
    case 15: return ((path_int_fn)mg_bionic_find("chmod"))((const char *)(mg_addr)a, (int)b);                            /* chmod */
    case 16: case 198: return ((path_ids_fn)mg_bionic_find("lchown"))((const char *)(mg_addr)a, (int)b, (int)c);         /* lchown, lchown32 */
    case 34: {                                                                                                           /* nice: 0, not the new value */
        mg_set_errno(0);
        return ((fd_fn)mg_bionic_find("nice"))((int)a) == -1 && *mg_errno_ptr() ? -1 : 0;
    }
    case 36: ((void (*)(void))mg_bionic_find("sync"))(); return 0;                                                       /* sync */
    case 43: return ((times_fn)mg_bionic_find("times"))((void *)(mg_addr)a);                                             /* times */
    case 57: return ((fd2_fn)mg_bionic_find("setpgid"))((int)a, (int)b);                                                 /* setpgid */
    case 65: return ((id_fn)mg_bionic_find("getpgrp"))();                                                                /* getpgrp */
    case 66: return ((id_fn)mg_bionic_find("setsid"))();                                                                 /* setsid */
    case 77: return ((fd_buf_fn)mg_bionic_find("getrusage"))((int)a, (void *)(mg_addr)b);                                /* getrusage */
    case 83: return ((path2_fn)mg_bionic_find("symlink"))((const char *)(mg_addr)a, (const char *)(mg_addr)b);          /* symlink */
    case 92: return ((path_len_fn)mg_bionic_find("truncate64"))((const char *)(mg_addr)a, (i64)b);                       /* truncate */
    case 93: return ((ftruncate64_fn)mg_bionic_find("ftruncate64"))((int)a, (i64)b);                                     /* ftruncate */
    case 96: {                                                                                                           /* getpriority: 20 less it */
        int nice;
        mg_set_errno(0);
        nice = ((fd2_fn)mg_bionic_find("getpriority"))((int)a, (int)b);
        return nice == -1 && *mg_errno_ptr() ? -1 : 20 - nice;
    }
    case 97: return ((three_fn)mg_bionic_find("setpriority"))((int)a, (int)b, (int)c);                                   /* setpriority */
    case 104: return ((itimer_fn)mg_bionic_find("setitimer"))((int)a, (const void *)(mg_addr)b, (void *)(mg_addr)c);     /* setitimer */
    case 105: return ((fd_buf_fn)mg_bionic_find("getitimer"))((int)a, (void *)(mg_addr)b);                               /* getitimer */
    case 132: return ((fd_fn)mg_bionic_find("getpgid"))((int)a);                                                         /* getpgid */
    case 133: return ((fd_fn)mg_bionic_find("fchdir"))((int)a);                                                          /* fchdir */
    case 142: return ((select_fn)mg_bionic_find("select"))((int)a, (void *)(mg_addr)b, (void *)(mg_addr)c, (void *)(mg_addr)d, (void *)(mg_addr)e);  /* _newselect */
    case 144: return ((mprotect_fn)mg_bionic_find("msync"))((void *)(mg_addr)a, (size_t)b, (int)c);                      /* msync */
    case 145: return ((iov_fn)mg_bionic_find("readv"))((int)a, (const void *)(mg_addr)b, (int)c);                        /* readv */
    case 146: return ((iov_fn)mg_bionic_find("writev"))((int)a, (const void *)(mg_addr)b, (int)c);                       /* writev */
    case 147: return ((fd_fn)mg_bionic_find("getsid"))((int)a);                                                          /* getsid */
    case 150: return ((mem_len_fn)mg_bionic_find("mlock"))((void *)(mg_addr)a, (size_t)b);                               /* mlock */
    case 151: return ((mem_len_fn)mg_bionic_find("munlock"))((void *)(mg_addr)a, (size_t)b);                             /* munlock */
    case 163: return (long)(mg_addr)((mremap_fn)mg_bionic_find("mremap"))((void *)(mg_addr)a, (size_t)b, (size_t)c, (int)d, (void *)(mg_addr)e);  /* mremap */
    case 182: case 212: return ((path_ids_fn)mg_bionic_find("chown"))((const char *)(mg_addr)a, (int)b, (int)c);         /* chown, chown32 */
    case 187: {                                                                                                          /* sendfile: its offset a long */
        i64 at = c ? *(const long *)(mg_addr)c : 0;
        const gssize r = ((sendfile_fn)mg_bionic_find("sendfile64"))((int)a, (int)b, c ? &at : NULL, (size_t)d);
        if (c && r >= 0) *(long *)(mg_addr)c = (long)at;
        return (long)r;
    }
    case 239: return ((sendfile_fn)mg_bionic_find("sendfile64"))((int)a, (int)b, (i64 *)(mg_addr)c, (size_t)d);          /* sendfile64 */
    case 193: return ((path_len_fn)mg_bionic_find("truncate64"))((const char *)(mg_addr)a, (i64)(((u64)(u32)d << 32) | (u32)c));  /* truncate64 */
    case 205: return ((fd_buf_fn)mg_bionic_find("getgroups"))((int)a, (void *)(mg_addr)b);                               /* getgroups32 */
    case 209: return ((buf3_fn)mg_bionic_find("getresuid"))((void *)(mg_addr)a, (void *)(mg_addr)b, (void *)(mg_addr)c);  /* getresuid32 */
    case 211: return ((buf3_fn)mg_bionic_find("getresgid"))((void *)(mg_addr)a, (void *)(mg_addr)b, (void *)(mg_addr)c);  /* getresgid32 */
    case 225: return ((readahead_fn)mg_bionic_find("readahead"))((int)a, (i64)(((u64)(u32)d << 32) | (u32)c), (size_t)e);  /* readahead: fd, a pad, the offset, count */
    case 264: return ((fd_buf_fn)mg_bionic_find("clock_getres"))((int)a, (void *)(mg_addr)b);                            /* clock_getres */
    case 265: {                                                                                                          /* clock_nanosleep: its error is errno's here */
        const int r = ((clock_nanosleep_fn)mg_bionic_find("clock_nanosleep"))((int)a, (int)b, (const void *)(mg_addr)c, (void *)(mg_addr)d);
        if (!r) return 0;
        mg_set_errno(r);
        return -1;
    }
    case 269: return ((path_buf_fn)mg_bionic_find("utimes"))((const char *)(mg_addr)a, (void *)(mg_addr)b);              /* utimes */
    case 330: return ((linkat_fn)mg_bionic_find("linkat"))((int)a, (const char *)(mg_addr)b, (int)c, (const char *)(mg_addr)d, (int)e);  /* linkat */
    case 331: return ((symlinkat_fn)mg_bionic_find("symlinkat"))((const char *)(mg_addr)a, (int)b, (const char *)(mg_addr)c);  /* symlinkat */
    case 361: return ((iov_at_fn)mg_bionic_find("preadv64"))((int)a, (const void *)(mg_addr)b, (int)c, (i64)(((u64)(u32)e << 32) | (u32)d));   /* preadv */
    case 362: return ((iov_at_fn)mg_bionic_find("pwritev64"))((int)a, (const void *)(mg_addr)b, (int)c, (i64)(((u64)(u32)e << 32) | (u32)d));  /* pwritev */
    /* prctl as libc's: Go's runtime names its mappings by number (see g_prctl). */
    case 172: return g_prctl((int)a, (unsigned long)b, (unsigned long)c, (unsigned long)d, (unsigned long)e);          /* prctl */
    default:
        syscall_unanswered(nr, a, b, c, d, t_syscall_site ? (const void *)t_syscall_site : SYSCALL_CALLER());
        mg_set_errno(GE_NOSYS);
        return -1;
    }
}

mg_addr mg_bionic_syscall_site(void) { return t_syscall_site; }

#if MG_GUEST_CODE && !MG_ARCH_ARM32
/* A system call by the guest's own number, as an svc of its code makes it (ARM64's traps, mg_core.c): -errno on failure. */
long mg_bionic_syscall(long nr, const long args[6], mg_addr site)
{
    int *err = mg_errno_ptr();
    int saved = *err;
    mg_addr was = t_syscall_site;
    long result;
    t_syscall_site = site;
    result = g_syscall(nr, args[0], args[1], args[2], args[3], args[4], args[5]);
    t_syscall_site = was;
    if (result == -1) result = -*err;
    *err = saved;
    return result;
}
#endif

u32 mg_bionic_syscall_raw(const u32 *r)
{
    int *err = mg_errno_ptr();
    int saved = *err;
    mg_addr was = t_syscall_site;
    long result;
    t_syscall_site = r[15];
    result = g_syscall(r[7], r[0], r[1], r[2], r[3], r[4], r[5]);
    t_syscall_site = was;
    if (result == -1) result = -*err;
    *err = saved;
    return (u32)result;
}

/* rlim_t is an unsigned long, RLIM_INFINITY all its bits. */
typedef struct g_rlimit {
    gulong cur, max;
} g_rlimit;

static int g_getrlimit(int resource, g_rlimit *r)
{
    /* Into memory the app may not write: EFAULT, as the kernel says, not a fault (mg_mmap_writable: Chromium asks so whether
       its protected memory is read-only). */
    if (!r || !mg_mmap_writable(r, sizeof(*r))) {
        mg_set_errno(GE_FAULT);
        return -1;
    }
    if (resource < 0 || resource > 15) {           /* (RLIM_NLIMITS: 16) */
        mg_set_errno(GE_INVAL);
        return -1;
    }
    /* RLIMIT_STACK 3, RLIMIT_NOFILE 7; everything else unlimited */
    if (resource == 3) r->cur = r->max = 8u * 1024 * 1024;
    else if (resource == 7) r->cur = r->max = MG_MAX_FDS;
    else r->cur = r->max = (gulong)-1;
    return 0;
}
static int g_setrlimit(int resource, const g_rlimit *r) { (void)resource; (void)r; return 0; }
/* getdtablesize: how many descriptors the process may have, RLIMIT_NOFILE's, as bionic's (32-bit bionic has it still, for old
   code: Unity's libmono.so imports it, CLARC, issue #53). */
static int g_getdtablesize(void)
{
    g_rlimit r;
    g_getrlimit(7, &r);
    return (int)r.cur;
}
/*
 * getrlimit64's limits are 64-bit (rlim64_t), unlimited as RLIM64_INFINITY: getrlimit64 had getrlimit's two 32-bit ones,
 * the upper halves left as they were (Go's syscall package reads the limit on descriptors so as it starts, by number).
 * prlimit and prlimit64 say the process's own; a new limit is taken as setrlimit takes it.
 */
typedef struct g_rlimit64 {
    u64 cur, max;
} g_rlimit64;

static int g_getrlimit64(int resource, g_rlimit64 *r)
{
    g_rlimit small;
    if (!r || !mg_mmap_writable(r, sizeof(*r))) {
        mg_set_errno(GE_FAULT);
        return -1;
    }
    g_getrlimit(resource, &small);
    r->cur = small.cur == (gulong)-1 ? ~(u64)0 : small.cur;
    r->max = small.max == (gulong)-1 ? ~(u64)0 : small.max;
    return 0;
}
static int g_setrlimit64(int resource, const g_rlimit64 *r) { (void)resource; (void)r; return 0; }
static int g_prlimit(int pid, int resource, const g_rlimit *nl, g_rlimit *old) { (void)pid; (void)nl; return old ? g_getrlimit(resource, old) : 0; }
static int g_prlimit64(int pid, int resource, const g_rlimit64 *nl, g_rlimit64 *old)
{
    (void)pid;
    (void)nl;
    return old ? g_getrlimit64(resource, old) : 0;
}
/*
 * struct rusage: two timevals and fourteen longs. The processor time the process (RUSAGE_SELF, 0) or the calling thread (RUSAGE_THREAD, 1) has had, all of it said
 * to be the user's, as /proc/self/stat has it; and the memory the process has, in KB, for the most it had. The rest is not counted. (All of it was zero: a profiler
 * that divides by the time a thread ran divided by none.)
 */
static int g_getrusage(int who, void *usage)
{
    g_timeval *time = (g_timeval *)usage;
    u64 us;
    if (who < -1 || who > 1) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    memset(usage, 0, 2 * sizeof(g_timeval) + 14 * sizeof(glong));
    if (who < 0) return 0;                         /* (RUSAGE_CHILDREN) */
    us = (who ? mg_thread_cpu_ns(NULL) : mg_process_cpu_ns()) / 1000;
    time[0].tv_sec = (gtime)(us / 1000000);
    time[0].tv_usec = (glong)(us % 1000000);
    ((glong *)(void *)(time + 2))[0] = (glong)(mg_mem_usage() >> 10);
    return 0;
}
/* PRIO_PROCESS with a thread's id, as Android sets a thread's (androidSetThreadPriority): that thread's nice value, and its
   host thread's priority (mg_gthread_set_nice); 0 for the caller. Groups and users are left as they are. */
static int g_getpriority(int which, int who)
{
    mg_gthread *t = mg_gthread_self();
    if (which < 0 || which > 2) {                  /* (PRIO_PROCESS, PRIO_PGRP, PRIO_USER) */
        mg_set_errno(GE_INVAL);
        return -1;
    }
    return which != 0 ? 0 : who == 0 || who == mg_gthread_told_tid(t) ? (int)t->nice : mg_gthread_nice_of_tid(who, 0);
}
static int g_setpriority(int which, int who, int prio)
{
    mg_gthread *t = mg_gthread_self();
    if (which != 0) return 0;
    if (who == 0 || who == mg_gthread_told_tid(t)) mg_gthread_set_nice(t, prio);
    else mg_gthread_set_nice_of_tid(who, prio);
    return 0;
}
static int g_nice(int inc) { (void)inc; return 0; }

/* ------------------------------------------------------- sorting, searching */

static void swap_bytes(u8 *a, u8 *b, size_t size)
{
    while (size--) {
        u8 t = *a;
        *a++ = *b;
        *b++ = t;
    }
}

typedef int (*cmp_fn)(const void *, const void *);

static void sort_range(u8 *base, size_t n, size_t size, cmp_fn cmp)
{
    /* Quicksort, the smaller part by recursion and the larger by looping; small runs by insertion. */
    while (n > 12) {
        u8 *lo = base, *hi = base + (n - 1) * size, *mid = base + (n / 2) * size, *i, *j;
        size_t left;
        if (cmp(mid, lo) < 0) swap_bytes(mid, lo, size);
        if (cmp(hi, lo) < 0) swap_bytes(hi, lo, size);
        if (cmp(hi, mid) < 0) swap_bytes(hi, mid, size);
        /* The median of three goes just before the end and is the pivot. */
        swap_bytes(mid, hi - size, size);
        mid = hi - size;
        i = lo;
        j = hi - size;
        for (;;) {
            do i += size; while (cmp(i, mid) < 0);
            do j -= size; while (j > lo && cmp(j, mid) > 0);
            if (i >= j) break;
            swap_bytes(i, j, size);
        }
        swap_bytes(i, hi - size, size);
        left = (size_t)(i - base) / size;
        if (left < n - left - 1) {
            sort_range(base, left, size, cmp);
            base = i + size;
            n = n - left - 1;
        } else {
            sort_range(i + size, n - left - 1, size, cmp);
            n = left;
        }
    }
    {
        size_t a, b;
        for (a = 1; a < n; a++)
            for (b = a; b > 0 && cmp(base + (b - 1) * size, base + b * size) > 0; b--) swap_bytes(base + (b - 1) * size, base + b * size, size);
    }
}

static void g_qsort(void *base, size_t n, size_t size, mg_addr cmp)
{
    if (n > 1 && size) sort_range((u8 *)base, n, size, MG_GFN(cmp_fn, cmp));
}

static void *g_bsearch(const void *key, const void *base, size_t n, size_t size, mg_addr cmp)
{
    cmp_fn f = MG_GFN(cmp_fn, cmp);
    size_t lo = 0, hi = n;
    while (lo < hi) {
        size_t mid = lo + (hi - lo) / 2;
        const u8 *p = (const u8 *)base + mid * size;
        int c = f(key, p);
        if (!c) return (void *)p;
        if (c < 0) hi = mid;
        else lo = mid + 1;
    }
    return NULL;
}

/* ---------------------------------------------------------------- search.h
 *
 * The tree search functions as bionic has them (NetBSD's): a binary tree left unbalanced, each node three pointers made
 * with the app's malloc, the key first -- what callers count on, *(void **)tsearch(...) being the key. VLC's libvlc.so
 * keeps every object's variables so (src/misc/variables.c): with nothing behind tsearch no variable was ever made, and
 * KMPlayer ended at its start on VLC's assertion "logger != NULL" (issue #28). And lfind and lsearch, insque and remque.
 */
typedef struct g_tnode {
    const void *key;
    struct g_tnode *left, *right;
} g_tnode;
typedef void (*twalk_fn)(const void *, int, int);
typedef void (*tfree_fn)(void *);

static void *g_tfind(const void *key, void *const *rootp, mg_addr cmp)
{
    cmp_fn f = MG_GFN(cmp_fn, cmp);
    g_tnode *n;
    if (!rootp) return NULL;
    for (n = (g_tnode *)*rootp; n;) {
        int c = f(key, n->key);
        if (!c) return n;
        n = c < 0 ? n->left : n->right;
    }
    return NULL;
}

static void *g_tsearch(const void *key, void **rootp, mg_addr cmp)
{
    cmp_fn f = MG_GFN(cmp_fn, cmp);
    g_tnode **at = (g_tnode **)rootp, *n;
    if (!rootp) return NULL;
    while (*at) {
        int c = f(key, (*at)->key);
        if (!c) return *at;
        at = c < 0 ? &(*at)->left : &(*at)->right;
    }
    n = (g_tnode *)mg_g_malloc(sizeof(*n));
    if (n) {
        n->key = key;
        n->left = n->right = NULL;
        *at = n;
    }
    return n;
}

/* The node's parent, or the node itself when it was the root (freed: POSIX leaves that one unspecified but for not null). */
static void *g_tdelete(const void *key, void **rootp, mg_addr cmp)
{
    cmp_fn f = MG_GFN(cmp_fn, cmp);
    g_tnode **at = (g_tnode **)rootp, *parent, *q, *r;
    int c;
    if (!rootp || !(parent = *at)) return NULL;
    while ((c = f(key, (*at)->key)) != 0) {
        parent = *at;
        at = c < 0 ? &(*at)->left : &(*at)->right;
        if (!*at) return NULL;
    }
    r = (*at)->right;
    if (!(q = (*at)->left)) {
        q = r;
    } else if (r) {
        if (!r->left) {
            r->left = q;
            q = r;
        } else {
            for (q = r->left; q->left; q = r->left) r = q;
            r->left = q->right;
            q->left = (*at)->left;
            q->right = (*at)->right;
        }
    }
    mg_g_free(*at);
    *at = q;
    return parent;
}

/* twalk: preorder 0, postorder 1, endorder 2, leaf 3, with the node's depth. */
static void twalk_from(const g_tnode *n, twalk_fn action, int level)
{
    if (!n->left && !n->right) {
        action(n, 3, level);
        return;
    }
    action(n, 0, level);
    if (n->left) twalk_from(n->left, action, level + 1);
    action(n, 1, level);
    if (n->right) twalk_from(n->right, action, level + 1);
    action(n, 2, level);
}
static void g_twalk(const void *root, mg_addr action)
{
    if (root && action) twalk_from((const g_tnode *)root, MG_GFN(twalk_fn, action), 0);
}

/* tdestroy: every key to the app's function and every node freed -- without recursion, a tree left unbalanced being as deep as it is long. */
static void g_tdestroy(void *root, mg_addr free_key)
{
    tfree_fn f = free_key ? MG_GFN(tfree_fn, free_key) : NULL;
    g_tnode *n = (g_tnode *)root;
    while (n) {
        if (n->left) {
            g_tnode *l = n->left;
            n->left = l->right;
            l->right = n;
            n = l;
        } else {
            g_tnode *next = n->right;
            if (f) f((void *)n->key);
            mg_g_free(n);
            n = next;
        }
    }
}

static void *g_lfind(const void *key, const void *base, const size_t *count, size_t size, mg_addr cmp)
{
    cmp_fn f = MG_GFN(cmp_fn, cmp);
    size_t i;
    for (i = 0; i < *count; i++)
        if (!f(key, (const u8 *)base + i * size)) return (void *)((const u8 *)base + i * size);
    return NULL;
}

/* lsearch: as lfind, and a key not there is put at the end, the count one more. */
static void *g_lsearch(const void *key, void *base, size_t *count, size_t size, mg_addr cmp)
{
    u8 *found = (u8 *)g_lfind(key, base, count, size, cmp);
    if (found) return found;
    found = (u8 *)base + *count * size;
    memcpy(found, key, size);
    (*count)++;
    return found;
}

typedef struct g_qelem {
    struct g_qelem *next, *prev;
} g_qelem;
static void g_insque(void *elem, void *pred)
{
    g_qelem *e = (g_qelem *)elem, *p = (g_qelem *)pred;
    if (!p) {
        e->next = e->prev = NULL;
        return;
    }
    e->next = p->next;
    e->prev = p;
    p->next = e;
    if (e->next) e->next->prev = e;
}
static void g_remque(void *elem)
{
    g_qelem *e = (g_qelem *)elem;
    if (e->next) e->next->prev = e->prev;
    if (e->prev) e->prev->next = e->next;
}

/* ---------------------------------------------------------- random numbers */

/* rand_r: OpenBSD's, which bionic has. */
static int g_rand_r(u32 *state) { return (int)(*state = (*state * 1103515245u + 12345u) & 0x7FFFFFFFu); }

/*
 * random, BSD's: a number is the sum of two numbers before it, out of an array of 31 (or 7, 15, 63 by how large the array
 * the caller gave is; one alone under 32 bytes), so that a seed gives the numbers it gives on a phone, and so a game the
 * world of that seed. rand is random on Android. What an array's state is stands in its first word, as there: initstate
 * seeds an array and takes it up, setstate takes up one given before, and each answers the array in use until then (NULL
 * with EINVAL for one under 8 bytes, or that is none).
 */
static const struct { u32 bytes, degree, apart; } k_random[5] = { { 8, 0, 0 }, { 32, 7, 3 }, { 64, 15, 1 }, { 128, 31, 3 }, { 256, 63, 1 } };
static mg_lock g_random_lock = MG_LOCK_INIT;
static u32 g_random_own[32], *g_random_at = g_random_own + 1;
static u32 g_random_kind = 3, g_random_front, g_random_rear;
static bool g_random_seeded;

static u32 good_rand(u32 x)
{
    /* Park and Miller's: x * 7^5 modulo 2^31 - 1. */
    if (!x) x = 123459876;
    {
        const i32 v = (i32)x, r = 16807 * (v % 127773) - 2836 * (v / 127773);
        return (u32)(r < 0 ? r + 0x7FFFFFFF : r);
    }
}
static u32 random_next(void)
{
    const u32 n = k_random[g_random_kind].degree;
    u32 v;
    if (!n) return g_random_at[0] = good_rand(g_random_at[0]) & 0x7FFFFFFF;
    v = g_random_at[g_random_front] += g_random_at[g_random_rear];
    if (++g_random_front == n) g_random_front = 0;
    if (++g_random_rear == n) g_random_rear = 0;
    return v >> 1;
}
static void random_seed(u32 seed)
{
    const u32 n = k_random[g_random_kind].degree;
    u32 i;
    g_random_seeded = true;
    g_random_at[0] = seed;
    for (i = 1; i < n; i++) g_random_at[i] = good_rand(g_random_at[i - 1]);
    g_random_front = k_random[g_random_kind].apart;
    g_random_rear = 0;
    for (i = 0; i < (n ? 10 * n : 50); i++) random_next();
}
static void random_ready(void) { if (!g_random_seeded) random_seed(1); }
static void random_put_down(void) { g_random_at[-1] = g_random_kind ? 5 * g_random_rear + g_random_kind : 0; }

static long g_random(void)
{
    u32 v;
    mg_lock_acquire(&g_random_lock);
    random_ready();
    v = random_next();
    mg_lock_release(&g_random_lock);
    return (long)v;
}
static int g_rand(void) { return (int)g_random(); }
static void g_srand(unsigned seed)
{
    mg_lock_acquire(&g_random_lock);
    random_seed(seed);
    mg_lock_release(&g_random_lock);
}
static char *g_initstate(unsigned seed, char *state, size_t n)
{
    char *was;
    u32 kind = 0;
    if (!state || n < 8) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    mg_lock_acquire(&g_random_lock);
    random_ready();
    random_put_down();
    was = (char *)(g_random_at - 1);
    while (kind < 4 && n >= k_random[kind + 1].bytes) kind++;
    g_random_kind = kind;
    g_random_at = (u32 *)(void *)state + 1;
    random_seed(seed);
    random_put_down();
    mg_lock_release(&g_random_lock);
    return was;
}
static char *g_setstate(char *state)
{
    char *was;
    const u32 said = state ? *(const u32 *)(const void *)state : ~0u, kind = said % 5, rear = said / 5;
    if (!state || (kind ? rear >= k_random[kind].degree : rear != 0)) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    mg_lock_acquire(&g_random_lock);
    random_ready();
    random_put_down();
    was = (char *)(g_random_at - 1);
    g_random_kind = kind;
    g_random_at = (u32 *)(void *)state + 1;
    if (kind) {
        g_random_rear = rear;
        g_random_front = (rear + k_random[kind].apart) % k_random[kind].degree;
    }
    mg_lock_release(&g_random_lock);
    return was;
}

/*
 * The 48-bit generator of drand48 and its kin. Those that take an array (erand48, nrand48, jrand48) step the caller's
 * three shorts instead of the shared state, with the same multiplier and addend, which lcong48 sets and srand48 and seed48
 * put back to the defaults, as POSIX has it. VLC's libvlc.so imports erand48, nrand48 and jrand48 (KMPlayer, issue #28).
 */
static u16 g_r48[3] = { 0x330E, 0xABCD, 0x1234 };
static u64 g_r48_mult = 0x5DEECE66Dull;
static u16 g_r48_add = 0xB;
static u64 r48_step(u16 *x)
{
    u64 v = (u64)x[0] | (u64)x[1] << 16 | (u64)x[2] << 32;
    v = (v * g_r48_mult + g_r48_add) & 0xFFFFFFFFFFFFull;
    x[0] = (u16)v;
    x[1] = (u16)(v >> 16);
    x[2] = (u16)(v >> 32);
    return v;
}
static u64 r48_next(void) { return r48_step(g_r48); }
static void r48_defaults(void)
{
    g_r48_mult = 0x5DEECE66Dull;
    g_r48_add = 0xB;
}
static void g_srand48(long seed)
{
    g_r48[0] = 0x330E;
    g_r48[1] = (u16)seed;
    g_r48[2] = (u16)((u32)seed >> 16);
    r48_defaults();
}
static long g_lrand48(void) { return (long)(r48_next() >> 17); }
static long g_mrand48(void) { return (long)(i32)(r48_next() >> 16); }
static gdouble g_drand48(void) { return mg_gdb((double)r48_next() / 281474976710656.0); }
static long g_nrand48(u16 *x) { return (long)(r48_step(x) >> 17); }
static long g_jrand48(u16 *x) { return (long)(i32)(r48_step(x) >> 16); }
static gdouble g_erand48(u16 *x) { return mg_gdb((double)r48_step(x) / 281474976710656.0); }
/* seed48: the new state, and the old one in a buffer of its own, which the next call writes again. */
static u16 *g_seed48(const u16 *seed)
{
    static u16 old[3];
    memcpy(old, g_r48, sizeof(old));
    memcpy(g_r48, seed, sizeof(g_r48));
    r48_defaults();
    return old;
}
/* lcong48: the state from the first three shorts, the multiplier from the next three, the addend from the last. */
static void g_lcong48(const u16 *p)
{
    memcpy(g_r48, p, sizeof(g_r48));
    g_r48_mult = (u64)p[3] | (u64)p[4] << 16 | (u64)p[5] << 32;
    g_r48_add = p[6];
}

static u32 g_arc4random(void)
{
    u32 v;
    mg_random(&v, 4);
    return v;
}
static u32 g_arc4random_uniform(u32 bound) { return bound ? g_arc4random() % bound : 0; }
static void g_arc4random_buf(void *buf, size_t n) { mg_random(buf, n); }
static int g_getentropy(void *buf, size_t n) { mg_random(buf, n); return 0; }
static gssize g_getrandom(void *buf, size_t n, unsigned flags) { (void)flags; mg_random(buf, n); return (gssize)n; }

/* ---------------------------------------------------------------- signals
 *
 * Handlers are recorded here. raise() calls one at once; pthread_kill leaves
 * the signal waiting for the thread it names, and the handler runs on that
 * thread (mg_bionic.h says where and when). Nothing comes from the system: a
 * fault in guest code is this layer's to repair or to report, not the guest's,
 * but for a trap the app wrote into its code for its own handler (mg_signal_fault).
 *
 * bionic's sigset_t is an unsigned long: signals 1 to 32 in 32-bit Android, 1 to
 * 64 in 64-bit. The real-time ones, 33 to 64, are sent all the same (libcore's
 * AsynchronousCloseMonitor sends 34 to wake a thread blocked on a socket being
 * closed); a thread keeps them in a word of their own, which a mask of 64 has
 * in its upper half (set_rt) and a 32-bit one leaves open, as bionic makes the
 * kernel's 64 of it.
 */
#if MG_GUEST_LP64
typedef struct g_sigaction {
    int flags;
    mg_addr handler;
    gulong mask;
    mg_addr restorer;
} g_sigaction;
#else
typedef struct g_sigaction {
    mg_addr handler;
    gulong mask;
    u32 flags;
    mg_addr restorer;
} g_sigaction;
#endif
static g_sigaction g_sigs[65];
#if !MG_GUEST_LP64
/* The upper halves of their masks, which came by sigaction64 or by number. */
static u32 g_sigs_rt[65];
#endif

/* At an exec (mg_proc.c): the old image's exit handlers gone with it; the new one's own register themselves. */
void mg_bionic_exit_fns_clear(void)
{
    mg_lock_acquire(&g_exit_lock);
    g_nexit = 0;
    mg_lock_release(&g_exit_lock);
}

/* At an exec (mg_proc.c): every signal's handler back to its default, as the kernel makes them for a new image; one ignored stays so. */
void mg_signals_reset_for_exec(void)
{
    const u32 none = 0;
    int i;
    for (i = 1; i < 65; i++)
        if (g_sigs[i].handler > 1) {
            memset(&g_sigs[i], 0, sizeof(g_sigs[i]));
            mg_signal_action_rt(i, &none, NULL);
        }
}

/*
 * bionic's __libc_init, which an executable's _start (crtbegin_dynamic) calls with its first stack, its main and its
 * constructors' lists: here an image an exec started (mg_proc.c). argc, argv and envp from the stack, the environment
 * envp, main called, and exit with what it returns. (The image's constructors the loader has run, as Android's linker
 * runs them before _start.)
 */
static void g_exit(int status);
static void g_libc_init(void *raw_args, void (*onexit)(void), int (*slingshot)(int, char **, char **), const void *structors)
{
    gulong *raw = (gulong *)raw_args;
    int argc = (int)raw[0];
    char **argv = (char **)(raw + 1), **envp = argv + argc + 1;
    (void)onexit;
    (void)structors;
    mg_bionic_env_replace(envp);
    g_exit(MG_GFN(int (*)(int, char **, char **), slingshot)(argc, argv, envp));
}

#define SIG_BIT(sig) (1u << ((sig) - 1))
/* A sigset_t's real-time half: none in 32-bit Android. */
static u32 set_rt(gulong set) { return (u32)((u64)set >> 32); }
#define SIGSET_BITS (8 * (int)sizeof(gulong))
#define SIG_RT_BIT(sig) (1u << ((sig) - 33))
#define G_SA_SIGINFO 4u
#define G_SA_ONSTACK 0x08000000u
#define G_SA_RESTART 0x10000000u
#define G_SA_NODEFER 0x40000000u

static int g_sigaction_fn(int sig, const g_sigaction *act, g_sigaction *old)
{
    MG_VFORK_CALL();
    /* (SIGKILL and SIGSTOP have no handler of anybody's.) */
    if (sig < 1 || sig > 64 || (act && (sig == 9 || sig == 19))) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (old) *old = g_sigs[sig];
    if (act) {
        const u32 none = 0;
        g_sigs[sig] = *act;
        mg_signal_action_rt(sig, &none, NULL);
    }
    return 0;
}

void mg_signal_action_rt(int sig, const u32 *set, u32 *old)
{
#if MG_GUEST_LP64
    (void)sig;                                              /* (in the mask itself) */
    (void)set;
    if (old) *old = 0;
#else
    if (old) *old = sig >= 1 && sig <= 64 ? g_sigs_rt[sig] : 0;
    if (set && sig >= 1 && sig <= 64) g_sigs_rt[sig] = *set;
#endif
}

/* signal, as bionic has it: a handler with nothing more in its mask, and what it cut short begun again (SA_RESTART). */
static mg_addr g_signal(int sig, mg_addr handler)
{
    g_sigaction a, was;
    memset(&a, 0, sizeof(a));
    a.handler = handler;
    a.flags = G_SA_RESTART;
    return g_sigaction_fn(sig, &a, &was) ? (mg_addr)-1 /* SIG_ERR */ : was.handler;
}

/* Whether `a` is on the thread's alternate signal stack (sigaltstack). */
static bool on_altstack(const mg_gthread *t, mg_addr a)
{
    mg_addr lo = (mg_addr)t->altstack_sp;
    return lo && a >= lo && a - lo < t->altstack_size;
}

/*
 * The registers of the code a signal interrupted, in the ucontext its handler is given (SA_SIGINFO), and taken back from it
 * once the handler has returned, as the kernel's sigreturn takes them: bionic's struct for each processor. `regs` is in
 * mg_fault's order (mg_thread_interrupted_regs).
 *
 * Linux lays the ucontext on the stack the handler runs on, and there too a collector finds what the code held: Boehm's,
 * which Unity's IL2CPP and Mono are built with, stops the other threads by a signal and looks through each one's stack from
 * its handler up. The pointers the code had in the registers a function need not keep were nowhere -- the ucontext was
 * zeros, and what the interruption keeps to go back to is on the host's heap -- and what only they held could be freed
 * under the code. Go's runtime reads the pc, sp and lr there to stop a goroutine at once (async preemption): with a pc of 0
 * it never did, sent the signal again, and waited for the goroutine's next call. It pushes a call into the interrupted code
 * so: the return address on its stack, lr and pc in the ucontext.
 *
 * Of a thread that waited, or was in a call of the core's, there are no registers of the app's: its ucontext has a pc of 0,
 * which no runtime takes for a place in its code, and the stack pointer it had (UC_SP). Mono's collector (Xamarin, .NET for
 * Android) signals just such threads, and scans each one's stack from there; one without a stack pointer it takes for a
 * thread with nothing to scan, and what only that stack held was freed or moved.
 */
#if MG_ARCH_ARM32
/* uc_mcontext from 0x14: trap_no, error_code, oldmask, r0..r12, sp, lr, pc, cpsr, fault_address. */
enum { UC_SP = 13 };
static void uc_put(void *uc, const mg_addr *regs, u32 flags)
{
    u32 *w = (u32 *)uc;
    int i;
    for (i = 0; i < 15; i++) w[8 + i] = regs[i];
    w[23] = regs[15] & ~1u;
    w[24] = flags;
}
static void uc_take(const void *uc, mg_addr *regs, u32 *flags)
{
    const u32 *w = (const u32 *)uc;
    int i;
    for (i = 0; i < 16; i++) regs[i] = w[8 + i];
    /* What a program may set: the flags and Q, GE, the IT block's state and the T bit. */
    *flags = (*flags & ~0xFE0FFC20u) | (w[24] & 0xFE0FFC20u);
}
#elif MG_ARCH_ARM64
/*
 * uc_mcontext at 176: fault_address, x0..x30, sp, pc, pstate; then, at 464, the records of its other registers, each with
 * its magic and size, the last of zeros. The first is always the vector registers' (FPSIMD_MAGIC, 528 bytes: fpsr, fpcr,
 * q0..q31), which Mono asserts; what it says here is not the interrupted code's, and nothing is taken back from it.
 */
enum { UC_SP = 31 };
static void uc_put(void *uc, const mg_addr *regs, u32 flags)
{
    u64 *w = (u64 *)uc + 23;
    u32 *fpsimd = (u32 *)((u8 *)uc + 464);
    memcpy(w, regs, 33 * sizeof(u64));
    w[33] = flags;
    fpsimd[0] = 0x46508001;
    fpsimd[1] = 528;
}
static void uc_take(const void *uc, mg_addr *regs, u32 *flags)
{
    const u64 *w = (const u64 *)uc + 23;
    memcpy(regs, w, 33 * sizeof(u64));
    *flags = (*flags & ~0xF0000000u) | ((u32)w[33] & 0xF0000000u);
}
#else
#if MG_ARCH_X86_64
/* uc_mcontext's gregs at 40 in REG_R8...REG_CR2's order, its fpregs pointing at __fpregs_mem (304); mg_fault's order (rax, rcx, rdx, rbx, rsp, rbp, rsi, rdi, r8..r15, rip) as gregs' indexes. */
static const u8 k_uc_greg[MG_REG_COUNT] = { 13, 14, 12, 11, 15, 10, 9, 8, 0, 1, 2, 3, 4, 5, 6, 7, 16 };
enum { UC_GREGS = 40, UC_FPREGS = UC_GREGS + 23 * 8, UC_FPSTATE = 304, UC_EFL = 17 };
typedef u64 uc_greg;
#else
/* gregs at 20 in REG_GS...REG_SS's order, fpregs pointing at __fpregs_mem (116); eax, ecx, edx, ebx, esp, ebp, esi, edi, eip as gregs' indexes. */
static const u8 k_uc_greg[MG_REG_COUNT] = { 11, 10, 9, 8, 7, 6, 5, 4, 14 };
enum { UC_GREGS = 20, UC_FPREGS = UC_GREGS + 19 * 4, UC_FPSTATE = 116, UC_EFL = 16 };
typedef u32 uc_greg;
#endif
enum { UC_SP = 4 };
static void uc_put(void *uc, const mg_addr *regs, u32 flags)
{
    uc_greg *g = (uc_greg *)((u8 *)uc + UC_GREGS);
    int i;
    for (i = 0; i < MG_REG_COUNT; i++) g[k_uc_greg[i]] = (uc_greg)regs[i];
#if MG_ARCH_X86
    g[17] = (uc_greg)regs[4];                       /* REG_UESP */
#endif
    g[UC_EFL] = flags;
    *(mg_addr *)((u8 *)uc + UC_FPREGS) = (mg_addr)((u8 *)uc + UC_FPSTATE);
}
static void uc_take(const void *uc, mg_addr *regs, u32 *flags)
{
    const uc_greg *g = (const uc_greg *)((const u8 *)uc + UC_GREGS);
    int i;
    for (i = 0; i < MG_REG_COUNT; i++) regs[i] = (mg_addr)g[k_uc_greg[i]];
    /* The flags a program may change (the arithmetic ones, direction, trap), as the kernel's sigreturn takes them. */
    *flags = (*flags & ~0xDD5u) | ((u32)g[UC_EFL] & 0xDD5u);
}
#endif

typedef struct handler_call {
    const g_sigaction *a;
    int sig;
    bool cut;                          /* it interrupted code of the app's, whose registers go into its ucontext and come back from it */
} handler_call;

/* The guest's handler called, on the stack the thread is on: what call_handler does, below. */
static void handler_run(void *arg)
{
    const handler_call *c = (const handler_call *)arg;
    const g_sigaction *a = c->a;
    int sig = c->sig;
    mg_addr info[128 / sizeof(mg_addr)], uc[1024 / sizeof(mg_addr)], regs[MG_REG_COUNT];
    u32 flags = 0;
    const bool cut = c->cut && mg_thread_interrupted_regs(regs, &flags);
#if MG_ARCH_ARM64
    /* (The thread's virtual x18, ld/mg_tls.c's MG_TCB_X18, kept across the handler, as the kernel keeps the register. Where
       there is none -- Linux, Android -- the register is the code's own, in `regs` as the others.) */
    void **tp = mg_tls_thread_pointer(), *x18 = tp[MG_TCB_X18];
    const bool own_x18 = mg_x18_on();
    if (cut && own_x18) regs[18] = (mg_addr)x18;
#endif
    /* A siginfo that says which signal, and a context with the interrupted code's registers, or the stack pointer alone: this
       record's place is on the stack the thread was on, wherever the handler runs (call_handler's frame). */
    memset(info, 0, sizeof(info));
    memset(uc, 0, sizeof(uc));
    *(i32 *)info = sig;
    if (!cut) {
        memset(regs, 0, sizeof(regs));
        regs[UC_SP] = (mg_addr)c;
    }
    uc_put(uc, regs, flags);
#if MG_ARCH_ARM32
    /*
     * Through the stub that keeps r4-r11, d8-d15 and FPSCR whatever the handler does (mg_stubs.S, signal_call): Linux puts
     * every register back after a handler, which need not keep them. Go's cgoSigtramp writes r11 first, and the core's
     * mg_signals_check, which kept a pointer there, wrote into libgojni.so's code after the fourth SIGURG.
     */
    void *keep = mg_stub(MG_STUB_SIGNAL_CALL);
    if (keep) {
        typedef void (*signal_call_fn)(mg_addr handler, int sig, void *info, void *uc);
        MG_GFN(signal_call_fn, keep)((mg_addr)mg_code_entry((mg_addr)a->handler), sig, info, uc);
    } else
#endif
    /* (A handler that takes the signal alone is given the other two as well, which it does not look at: the ucontext is on the stack for all.) */
    MG_GFN(void (*)(int, void *, void *), a->handler)(sig, info, uc);
    if (cut) {
        mg_addr now[MG_REG_COUNT];
        u32 now_flags = flags;
        uc_take(uc, now, &now_flags);
#if MG_ARCH_ARM64
        if (own_x18) {
            x18 = (void *)now[18];
            now[18] = regs[18];
        }
#endif
        if (now_flags != flags || memcmp(now, regs, sizeof(now))) mg_thread_interrupted_set(now, now_flags);
    }
#if MG_ARCH_ARM64
    tp[MG_TCB_X18] = x18;
#endif
}

#define HANDLER_MOVES (MG_ARCH_ARM32 || ((MG_ARCH_X86_64 || MG_ARCH_ARM64) && MG_GUEST_CODE))
#if HANDLER_MOVES
typedef void (*handler_stack_fn)(void *arg, void (*fn)(void *), void *top);

/*
 * The words for the calls a handler makes by number while it runs inside such a call of the thread's (handler_moved, below):
 * whether one is under way and made on the block's stack, and a block of words of the handler's own; NULL where there is no
 * room for one.
 */
static void *handler_words(void *words, mg_addr here, bool *busy, bool *on_block)
{
#if MG_ARCH_ARM32
    mg_addr *block = (mg_addr *)words, *sub, at;
    *busy = block && block[MG_SC_BUSY] > 0;
    *on_block = *busy && here >= block[MG_SC_BASE] && here < (mg_addr)block;
    if (!*busy) return NULL;
    at = (*on_block ? here - 4096 : (mg_addr)block - 1024) & ~(mg_addr)7;
    /* (Room for the handler's calls left, 32 KB at least; else they share the first's words, as before.) */
    if (at < block[MG_SC_LIMIT] + 32 * 1024) return NULL;
    sub = (mg_addr *)at;
    memset(sub, 0, MG_SC_WORDS * sizeof(mg_addr));
    sub[MG_SC_OWN_LO] = block[MG_SC_OWN_LO];
    sub[MG_SC_OWN_HI] = block[MG_SC_OWN_HI];
    sub[MG_SC_LIMIT] = block[MG_SC_LIMIT];
    sub[MG_SC_BASE] = block[MG_SC_BASE];
    return sub;
#else
    return mg_patch_syscall_stack_inner(words, here, busy, on_block);
#endif
}

/*
 * The handler moved where Linux runs it: false where nothing is to be moved, and call_handler calls it where it is. (Not on
 * 32-bit x86, whose `int 0x80` of a library's own is made at the fault it gives, and which has no way to change stacks here.)
 *
 * - One that asked for the thread's alternate signal stack (SA_ONSTACK) runs on it, from its top, unless the thread is on
 *   it already (sigaltstack). Go's runtime sets up its own for each of its threads, its gsignal stack, and its handler
 *   checks that it was given that stack: SIGURG, which it sends a thread to stop a goroutine (async preemption) and which
 *   Megler now delivers, ran on the goroutine's stack, and the runtime threw "non-Go code set up signal handler without
 *   SA_ONSTACK flag" -- WhatsApp's libgojni.so (its Psiphon tunnel, Go 1.26.5) ended so three seconds after its home screen
 *   came up, each time (HP Elite x3, 0.1.0.886). The collector, which scans a stopped thread's stack from its sp up where sp
 *   is within it, is told the part of the thread's own stack in use meanwhile (the runtime's outer stacks, as for Java's
 *   on_more_stack in dvm/mg_dvm_interp.c).
 *
 * - One run inside a system call of a library's own led out to the core (arm/mg_stubs.S, mg_stub_svc_entry, and the entries
 *   of x86/mg_patch_x86.c and arm64/mg_patch_arm64.c: Go's way to the kernel) finds that call's words in the thread's block for system calls (ld/mg_tls.c, MG_TCB_SYSCALL) -- the way
 *   back to its library, the guest's sp and flags -- and its frames, where the call is made on the block's stack. A call
 *   of the handler's own by svc wrote its words over the first's, and on another stack than the block's made it from the
 *   block's top, over the first's frames: the first then went back to the handler's place. So the handler is given words of
 *   its own for its calls, 4 KB below where it is on the block's stack (or 1 KB below the words, where the first call is
 *   on the thread's own), the block's stack below them its calls' -- and runs below them itself where it stays on the
 *   block's stack.
 */
static bool handler_moved(handler_call *c)
{
    mg_gthread *t = mg_gthread_self();
#if MG_ARCH_ARM32
    void *stub = mg_stub(MG_STUB_ON_STACK);
#else
    void *stub = (void *)mg_patch_on_stack;
#endif
    void **tp = (void **)mg_guest_tp_get();
    mg_addr here = (mg_addr)&t, top;
    void *block = tp ? tp[MG_TCB_SYSCALL] : NULL, *sub;
    bool alt = (c->a->flags & G_SA_ONSTACK) && t->altstack_sp && t->altstack_size && !on_altstack(t, here);
    bool busy = false, on_block = false;
    mg_dvm_thread *d = NULL;
    int n = 0;
    if (!stub) return false;
    sub = handler_words(block, here, &busy, &on_block);
    if (!alt && !sub) return false;
    if (sub) tp[MG_TCB_SYSCALL] = sub;
    if (!alt && !on_block) {
        handler_run(c);
    } else {
        top = alt ? ((mg_addr)t->altstack_sp + t->altstack_size) & ~(mg_addr)15 : (mg_addr)sub;
        if (alt && (d = mg_dvm_self_existing()) != NULL && (n = d->nouter) < DVM_C_STACKS && here >= d->stack_lo && here < d->stack_hi) {
            d->outer_lo[n] = here - 512 > d->stack_lo ? here - 512 : d->stack_lo;
            d->outer_hi[n] = d->stack_hi;
            d->nouter = n + 1;
        } else {
            d = NULL;
        }
        if (alt) mg_atomic_add(&t->altstack_in, 1);
        MG_GFN(handler_stack_fn, stub)(c, handler_run, (void *)top);
        if (alt) mg_atomic_add(&t->altstack_in, -1);
        if (d) d->nouter = n;
    }
    if (sub) tp[MG_TCB_SYSCALL] = block;
    return true;
}
#endif

/*
 * A signal's handler called on the thread: where Linux would run it (handler_moved), or where the thread is.
 * One the thread's interruption landed on its alternate signal stack for (mg_thread_interrupt_on, sig_kick) is on it.
 */
static void call_handler(const g_sigaction *a, int sig, bool cut)
{
    handler_call c;
    mg_gthread *t;
    bool on;
    c.a = a;
    c.sig = sig;
    c.cut = cut;
#if HANDLER_MOVES
    if (handler_moved(&c)) return;
#endif
    t = mg_gthread_self();
    on = t->altstack_sp && on_altstack(t, (mg_addr)&c);
    if (on) mg_atomic_add(&t->altstack_in, 1);
    handler_run(&c);
    if (on) mg_atomic_add(&t->altstack_in, -1);
}

/*
 * A fault's signal for the app's own handler, which nothing else gets (see above): a trap the app wrote into its code to
 * have its handler called there, an inline hook's (mg_mmap_app_trap). Facebook's libdistract hooks a function so: its
 * first instruction becomes a trap, and its handler, called through libsigmux, moves the ucontext's pc to the hook.
 *
 * The handler, one taking a siginfo (SA_SIGINFO), runs on the faulting thread, inside the fault handler. The thread goes on
 * with the registers the ucontext holds when the handler returns. False when the app has no such handler: the fault is then
 * reported as any other. The siginfo and ucontext are laid out as bionic's for the processor:
 *
 * - 32-bit ARM: SIGILL, si_code ILL_ILLOPC, si_addr the pc; the registers in uc_mcontext from 0x20, pc at 0x5c, cpsr at
 *   0x60.
 * - x86_64: SIGSEGV for a privileged instruction (sti, cli, hlt), as Linux's general protection fault sends it -- si_code
 *   SI_KERNEL, no address, trap number 13 -- or SIGILL for ud2, ILL_ILLOPN at the pc, trap number 6. uc_mcontext's gregs
 *   at 40, in REG_R8...REG_CR2's order (REG_RIP the 16th, REG_EFL the 17th), its fpregs pointing at __fpregs_mem (304).
 *   Facebook's Lyra hooks __cxa_init_primary_exception so (sti, issue #39).
 * - x86: the same signals; gregs at 20, in REG_GS...REG_SS's order (REG_EIP the 14th), fpregs pointing at __fpregs_mem
 *   (116); si_addr at 12.
 *
 * ARM64's ucontext is not made here: there it is false, and the fault is reported.
 */
bool mg_signal_fault(int sig, mg_fault *f)
{
#if MG_ARCH_ARM32
    g_sigaction a;
    u32 info[32], uc[192];
    u32 pc, cpsr, i;
    if (sig < 1 || sig > 64 || !f->regs || !f->cpsr) return false;
    a = g_sigs[sig];
    if (a.handler <= 1 || !(a.flags & G_SA_SIGINFO)) return false;
    pc = f->regs[15];
    cpsr = *f->cpsr | ((pc & 1) ? 0x20u : 0);
    pc &= ~1u;
    memset(info, 0, sizeof(info));
    memset(uc, 0, sizeof(uc));
    info[0] = (u32)sig;
    info[2] = 1;                        /* ILL_ILLOPC */
    info[3] = pc;
    uc[5] = 6;                          /* trap_no: undefined instruction */
    for (i = 0; i < 15; i++) uc[8 + i] = f->regs[i];
    uc[23] = pc;
    uc[24] = cpsr;
    uc[25] = pc;                        /* fault_address */
    MG_GFN(void (*)(int, void *, void *), a.handler)(sig, info, uc);
    for (i = 0; i < 15; i++) f->regs[i] = uc[8 + i];
    /* The flags as the handler left them; the thread's state from the T bit, as the kernel takes it. */
    *f->cpsr = (*f->cpsr & ~0xF80F0000u) | (uc[24] & 0xF80F0000u);
    mg_fault_resume_at(f, (uc[23] & ~1u) | ((uc[24] & 0x20u) ? 1u : 0));
    return true;
#elif MG_ARCH_X86_64 || MG_ARCH_X86
#if MG_ARCH_X86_64
    enum { UC_SIZE = UC_FPSTATE + 512, TRAPNO = 20, ADDR_AT = 16 };
#else
    enum { UC_SIZE = UC_FPSTATE + 112, TRAPNO = 12, ADDR_AT = 12 };
#endif
    g_sigaction a;
    mg_addr info[128 / sizeof(mg_addr)], uc[UC_SIZE / sizeof(mg_addr) + 1];
    mg_addr pc;
    if ((sig != 4 && sig != 11) || !f->regs || !f->cpsr) return false;
    a = g_sigs[sig];
    if (a.handler <= 1 || !(a.flags & G_SA_SIGINFO)) return false;
    pc = f->regs[MG_REG_PC];
    memset(info, 0, sizeof(info));
    memset(uc, 0, sizeof(uc));
    ((i32 *)info)[0] = sig;
    ((i32 *)info)[2] = sig == 11 ? 0x80 : 2;        /* SI_KERNEL; ILL_ILLOPN */
    if (sig == 4) memcpy((u8 *)info + ADDR_AT, &pc, sizeof(pc));
    uc_put(uc, f->regs, *f->cpsr);
    ((uc_greg *)((u8 *)uc + UC_GREGS))[TRAPNO] = sig == 11 ? 13 : 6;    /* a general protection fault; an invalid opcode */
    MG_GFN(void (*)(int, void *, void *), a.handler)(sig, info, uc);
    uc_take(uc, f->regs, f->cpsr);
    mg_fault_resume_at(f, f->regs[MG_REG_PC]);
    return true;
#else
    (void)sig;
    (void)f;
    return false;
#endif
}

/*
 * An undefined instruction in the app's own code, where the app has a SIGILL handler of the plain kind (no SA_SIGINFO):
 * the handler runs as Linux has it run, on the thread, in the fault's place. That is how code asks the processor what it
 * has: OpenSSL's OPENSSL_cpuid_setup (1.0.x, and later ones with no getauxval) sets such a handler, which siglongjmps
 * back, then runs a NEON, AES, SHA or PMULL instruction under sigsetjmp, and takes what did not fault. On a phone without
 * ARMv8's crypto instructions (a Lumia 930, 640 XL or 1520: Krait and Cortex-A7) its _armv8_pmull_probe is undefined, and
 * the fault ended the app: MyQuran, eBay's libakamaibap, SQLCipher in Tinkoff and DuckDuckGo, Sber's libapp_services.
 *
 * The handler is entered from the fault's context, not called from within the fault handler: r0 the signal, lr the
 * instruction, sp a little below the thread's. One that longjmps (the probes') leaves from there as from any function. One
 * that returns comes back to the instruction, which Linux would run again forever: the second fault there, on the stack
 * it was given, is reported instead. A crash reporter's handler (SA_SIGINFO) is not given a real fault: the layer reports
 * those itself (but for a trap the app wrote, mg_signal_fault). 32-bit ARM's alone.
 */
bool mg_signal_illegal(mg_fault *f)
{
#if MG_ARCH_ARM32
    static volatile i32 said;
    g_sigaction a;
    mg_gthread *t = mg_gthread_self();
    u32 pc, sp;
    bool thumb;
    if (!f->regs || !f->cpsr || !t) return false;
    a = g_sigs[4];
    if (a.handler <= 1 || (a.flags & G_SA_SIGINFO) || (t->sig_blocked & SIG_BIT(4))) return false;
    thumb = (f->regs[15] & 1u) || (*f->cpsr & 0x20u);
    pc = f->regs[15] & ~1u;
    if (t->sigill_pc == pc && t->sigill_sp == f->regs[13]) {
        t->sigill_pc = t->sigill_sp = 0;
        return false;
    }
    sp = (f->regs[13] - 64u) & ~7u;
    t->sigill_pc = pc;
    t->sigill_sp = sp;
    if (mg_atomic_add(&said, 1) <= 8) {
        const char *lib = NULL;
        const void *base = NULL;
        mg_ld_symbol_at((const void *)(mg_addr)pc, &lib, NULL, &base);
        mg_info("SIGILL: the undefined instruction at %s+0x%x is given to the app's handler, as Linux sends it (a probe of what the "
                "processor has)", lib ? lib : "?", (unsigned)(pc - (u32)(mg_addr)base));
    }
    if (a.flags & 0x80000000u) g_sigs[4].handler = 0;          /* SA_RESETHAND */
    f->regs[0] = 4;
    f->regs[13] = sp;
    f->regs[14] = pc | (thumb ? 1u : 0u);
    mg_fault_resume_at(f, a.handler);
    return true;
#else
    (void)f;
    return false;
#endif
}

/*
 * ART's own faults. ART's compiled code checks null and the stack's end the implicit way, as on Android: a field of a null
 * object read where the object's first access is, a call on one through its class's word, and at a frame's entry a load
 * 16 KB below sp (ART_STACK_OVERFLOW_GAP_arm, tools/android9-art.sh), which faults on the page ART made no-access at the
 * bottom of the thread's stack (mg_libc_mem.c, mprotect) when the stack is nearly used up. Each is a fault ART's fault
 * manager turns into NullPointerException or StackOverflowError: it moves the ucontext's pc to a throw of its own (and for
 * a null, puts the place after the access at sp - 4 and the address in lr).
 *
 * An access fault the layer did not repair -- its own repairs come first (mg_core.c, on_fault: pages flipped, given back,
 * filled), and one of them is never ART's -- is handed to ART's handler, through libsigchain's special handlers as on
 * Android (tools/android9-art/sigchain.cc, MeglerHandleFault, which artvm/mg_artvm.c finds in libart.so), not through the
 * app's sigaction, which never gets a fault. ART answers whether the fault was one of its own checks (a runnable thread, in
 * compiled code, at a place its maps know); if so the thread goes on with the registers the ucontext holds, as the kernel's
 * sigreturn has it, and else the fault is reported as before. Only an access by an instruction (not a fetch), on a thread
 * that has run Android code, and not a fault inside ART's handler itself (in_runtime_fault: Android's sigchain lets no
 * special handler see a fault of its own).
 *
 * The handler runs on the faulting thread, inside the layer's fault handler: on Windows on the thread's own stack, below
 * the exception's frame, which ends 8 bytes below the faulting sp (KiUserExceptionDispatcher's red zone, where ART's word at
 * sp - 4 goes). The siginfo and ucontext are bionic's for 32-bit ARM: si_addr at 12; uc_mcontext from 0x14 (trap_no,
 * error_code, oldmask, r0..r12, sp, lr, pc, cpsr, fault_address). 32-bit ARM's alone: ART runs there only.
 */
static volatile mg_addr g_runtime_handler;
static volatile i32 g_runtime_nulls, g_runtime_others;

void mg_signal_set_runtime_handler(mg_addr fn) { g_runtime_handler = fn; }

void mg_signal_runtime_counts(u32 *nulls, u32 *others)
{
    *nulls = (u32)g_runtime_nulls;
    *others = (u32)g_runtime_others;
}

bool mg_signal_runtime_fault(mg_fault *f)
{
#if MG_ARCH_ARM32
    mg_addr fn = g_runtime_handler;
    mg_gthread *t;
    u32 info[32], uc[192], pc, cpsr, i;
    int claimed;
    bool null;
    if (!fn || f->kind != MG_FAULT_ACCESS || f->exec || !f->regs || !f->cpsr || !mg_guest_tp_get()) return false;
    t = mg_gthread_self();
    if (t->in_runtime_fault) return false;
    pc = (u32)f->regs[15];
    cpsr = *f->cpsr | ((pc & 1) ? 0x20u : 0);
    pc &= ~1u;
    null = f->address < 0x1000;
    memset(info, 0, sizeof(info));
    memset(uc, 0, sizeof(uc));
    info[0] = 11;                       /* SIGSEGV */
    info[2] = null ? 1 : 2;             /* SEGV_MAPERR; SEGV_ACCERR, a page made no-access */
    info[3] = (u32)f->address;          /* si_addr */
    uc[5] = 14;                         /* trap_no: a data abort */
    uc[6] = f->write ? 1u << 11 : 0;    /* error_code: the fault status, bit 11 a write */
    for (i = 0; i < 15; i++) uc[8 + i] = (u32)f->regs[i];
    uc[23] = pc;
    uc[24] = cpsr;
    uc[25] = (u32)f->address;           /* fault_address */
    mg_atomic_xchg(&t->in_runtime_fault, 1);
    claimed = MG_GFN(int (*)(int, void *, void *), fn)(11, info, uc);
    mg_atomic_xchg(&t->in_runtime_fault, 0);
    if (!claimed) return false;
    for (i = 0; i < 15; i++) f->regs[i] = uc[8 + i];
    /* The flags as the handler left them; the thread's state from the T bit, as the kernel takes it. */
    *f->cpsr = (*f->cpsr & ~0xF80F0000u) | (uc[24] & 0xF80F0000u);
    mg_fault_resume_at(f, (uc[23] & ~1u) | ((uc[24] & 0x20u) ? 1u : 0));
    if (mg_atomic_add(null ? &g_runtime_nulls : &g_runtime_others, 1) == 1) {
        const char *lib = NULL;
        const void *base = NULL;
        char where[160];
        mg_ld_symbol_at((const void *)(mg_addr)pc, &lib, NULL, &base);
        if (lib && base) snprintf(where, sizeof(where), "%s+0x%x", lib, (unsigned)(pc - (u32)(mg_addr)base));
        else snprintf(where, sizeof(where), "%08x (code made at run time or mapped by ART)", (unsigned)pc);
        mg_info("art: the first %s ART's fault handler took as its own (an implicit check of its compiled code), at %s, address %08x: "
                "the thread goes on to the exception ART throws", null ? "null reference" : "fault elsewhere (a stack overflow)", where,
                (unsigned)f->address);
    }
    return true;
#else
    (void)f;
    return false;
#endif
}

/*
 * The signals that wait for the process rather than for a thread: one the app sent itself with kill while the sending thread
 * blocked it and a signalfd's mask has it (g_kill), one of kill's or of a timer's that every thread of the app's blocks
 * (mg_signal_send_process), as Linux keeps a signal pending for the process that no thread takes.
 * A signalfd reads them (mg_signal_take); a thread's handler runs one when the thread unblocks it (mg_signals_check);
 * sigpending says them. Bit n-1 for signal n, the real-time ones in a word of their own. And how many open signalfds have
 * each signal in their masks (mg_signalfd_watch).
 */
static volatile i32 g_sig_shared, g_sig_shared_rt;
static volatile i32 g_sigfd_watch[65];

static u64 sig_set64(i32 low, i32 rt) { return (u64)(u32)low | ((u64)(u32)rt << 32); }
static bool sig_blocked_by(const mg_gthread *t, int sig)
{
    return sig <= 32 ? (t->sig_blocked & SIG_BIT(sig)) != 0 : (t->sig_blocked_rt & SIG_RT_BIT(sig)) != 0;
}
/* Signal `sig` added to a pair of words (a thread's waiting ones, or the process's). */
static void sig_set(volatile i32 *low, volatile i32 *rt, int sig)
{
    volatile i32 *word = sig <= 32 ? low : rt;
    u32 bit = sig <= 32 ? SIG_BIT(sig) : SIG_RT_BIT(sig);
    for (;;) {
        i32 seen = *word;
        if (mg_atomic_cas(word, seen, (i32)((u32)seen | bit)) == seen) return;
    }
}
/* Signal `sig` taken off a pair of words: whether it was there, so that two takers never both have it. */
static bool sig_clear(volatile i32 *low, volatile i32 *rt, int sig)
{
    volatile i32 *word = sig <= 32 ? low : rt;
    u32 bit = sig <= 32 ? SIG_BIT(sig) : SIG_RT_BIT(sig);
    for (;;) {
        i32 seen = *word;
        if (!((u32)seen & bit)) return false;
        if (mg_atomic_cas(word, seen, (i32)((u32)seen & ~bit)) == seen) return true;
    }
}

void mg_signalfd_watch(u64 old_mask, u64 new_mask)
{
    int sig;
    for (sig = 1; sig <= 64; sig++) {
        u64 bit = 1ull << (sig - 1);
        if ((old_mask & bit) && !(new_mask & bit)) mg_atomic_add(&g_sigfd_watch[sig], -1);
        else if (!(old_mask & bit) && (new_mask & bit)) mg_atomic_add(&g_sigfd_watch[sig], 1);
    }
}

bool mg_signal_waiting(u64 mask)
{
    mg_gthread *t = mg_gthread_self();
    return ((sig_set64(t->sig_pending, t->sig_pending_rt) | sig_set64(g_sig_shared, g_sig_shared_rt)) & mask) != 0;
}

bool mg_signal_take(u64 mask, i32 info[4])
{
    mg_gthread *t = mg_gthread_self();
    int round, sig;
    for (round = 0; round < 2; round++) {
        u64 waiting = (round == 0 ? sig_set64(t->sig_pending, t->sig_pending_rt) : sig_set64(g_sig_shared, g_sig_shared_rt)) & mask;
        for (sig = 1; sig <= 64 && waiting; sig++) {
            if (!(waiting & (1ull << (sig - 1)))) continue;
            if (round == 0 ? sig_clear(&t->sig_pending, &t->sig_pending_rt, sig) : sig_clear(&g_sig_shared, &g_sig_shared_rt, sig)) {
                info[0] = sig;
                info[1] = round == 0 ? -6 : 0;                     /* SI_TKILL: sent to the thread; SI_USER: to the process */
                info[2] = g_getpid();
                info[3] = g_getuid();
                mg_trace("signal %d read through a signalfd on thread %d", sig, (int)t->tid);
                return true;
            }
        }
    }
    return false;
}

/* What raise did before it looked at the mask, and kill still does where no signalfd waits: the handler, run at once. */
/*
 * A signal that ends a process on Linux where it has no handler, sent by the app to itself -- kill(getpid(), SIGKILL), SIGTERM -- and let be here: said once
 * for each, for a log that goes on past it. (An abort's and the faults' do end it, raise_now.)
 */
static void say_let_be(int sig)
{
    static volatile i32 said[32];
    /* (Those Linux lets be too, SIGCHLD, SIGCONT, SIGURG and SIGWINCH, and those that stop a process.) */
    if (sig > 31 || sig == 17 || sig == 23 || sig == 28 || (sig >= 18 && sig <= 22) || said[sig] || mg_atomic_add(&said[sig], 1) != 1) return;
    mg_info("signal: the app's own code sent it signal %d, which has no handler: on Android the process ends there, here it goes on", sig);
}

static int raise_now(int sig)
{
    g_sigaction a;
    if (sig < 1 || sig > 64) return -1;
    /* A traced process's own signal is its tracer's to see first (mg_proc.c). */
    if (mg_proc_raise_traced(sig)) return 0;
    a = g_sigs[sig];
    if (a.handler == 1) return 0;                  /* SIG_IGN */
    if (a.handler == 0) {                          /* SIG_DFL */
        if (sig == 6 || sig == 11 || sig == 4 || sig == 7 || sig == 8) mg_guest_fatal("guest: raise(%d) with no handler", sig);
        say_let_be(sig);
        return 0;
    }
    call_handler(&a, sig, false);
    return 0;
}

/*
 * raise: the signal for the calling thread. One the thread blocks waits for it, as on Linux, whatever its handler -- until
 * the thread unblocks it, or a signalfd reads it; any other is handled at once. But for an abort, a segmentation fault, an
 * illegal instruction, a bus error or an arithmetic one with no handler, which ends the app at once as before: a crash
 * reporter's handler gives the signal its default back and raises it again, to end the process -- where the signal, blocked
 * while its handler runs, would end it on Linux as the handler returns, and here would only be let go of then.
 */
static int g_raise(int sig)
{
    MG_VFORK_CALL();
    mg_gthread *t;
    if (sig < 1 || sig > 64) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    t = mg_gthread_self();
    if (sig_blocked_by(t, sig) && !(g_sigs[sig].handler == 0 && (sig == 6 || sig == 11 || sig == 4 || sig == 7 || sig == 8))) {
        sig_set(&t->sig_pending, &t->sig_pending_rt, sig);
        mg_fd_signals_changed();
        return 0;
    }
    return raise_now(sig);
}

static void process_park(mg_gthread *t);

/* Whether the thread has anything to look at in mg_signals_check: a signal it does not block, its own or the process's, or a stop. */
static bool sig_to_look_at(const mg_gthread *t)
{
    return mg_signals_sent(t) || (t->park && !t->parked) || (mg_proc_stop_all && !t->proc_stopped) || ((u32)g_sig_shared & ~t->sig_blocked) != 0 ||
           ((u32)g_sig_shared_rt & ~t->sig_blocked_rt) != 0;
}

/* The threads stopped in the middle of the app's code for a signal, and found there without one (sig_in_guest_code). */
static volatile i32 g_sig_late;
u32 mg_signals_late(void) { return (u32)g_sig_late; }

/* The look of a thread stopped in the middle of the app's code: a handler it runs is given that code's registers (handler_run). */
static MG_HOSTCB void signals_interrupted(void)
{
    mg_gthread *t = mg_gthread_self();
    if (!sig_to_look_at(t)) mg_atomic_add(&g_sig_late, 1);
    t->sig_cut = true;
    mg_signals_check();
}

MG_HOSTCB void mg_signals_check(void)
{
    mg_gthread *t = mg_gthread_self();
    /* (Not a look made within a handler, in a wait of its: that one interrupted no code.) */
    const bool cut = t->sig_cut;
    t->sig_cut = false;
    if (t->park && !t->parked) process_park(t);
    /* A stop of the process (a tracer's, SIGSTOP: mg_proc.c): the thread waits here until it goes on. */
    if (mg_proc_stop_all) mg_proc_thread_stop(t);
    for (;;) {
        u32 ready = (u32)t->sig_pending & ~t->sig_blocked, ready_rt = (u32)t->sig_pending_rt & ~t->sig_blocked_rt, bit, saved, saved_rt;
        /* (And the process's that this thread does not block: g_sig_shared, above.) */
        u32 shared = (u32)g_sig_shared & ~t->sig_blocked, shared_rt = (u32)g_sig_shared_rt & ~t->sig_blocked_rt;
        volatile i32 *low = &t->sig_pending, *rt = &t->sig_pending_rt;
        g_sigaction a;
        int sig = 1;
        if (!ready && !ready_rt && (shared || shared_rt)) {
            ready = shared;
            ready_rt = shared_rt;
            low = &g_sig_shared;
            rt = &g_sig_shared_rt;
        }
        if (ready) {
            while (!(ready & SIG_BIT(sig))) sig++;
            bit = SIG_BIT(sig);
        } else if (ready_rt) {
            sig = 33;
            while (!(ready_rt & SIG_RT_BIT(sig))) sig++;
            bit = SIG_RT_BIT(sig);
        } else {
            return;
        }
        /* (A signalfd's read, or another thread for the process's, may have taken it meanwhile.) */
        if (!sig_clear(low, rt, sig)) continue;
        a = g_sigs[sig];
        if (a.handler <= 1) continue;
        /* While it runs, the signals its sigaction names are held back, and the signal itself unless it asked otherwise. */
        saved = t->sig_blocked;
        saved_rt = t->sig_blocked_rt;
        t->sig_blocked |= (u32)a.mask;
        t->sig_blocked_rt |= set_rt(a.mask);
#if !MG_GUEST_LP64
        t->sig_blocked_rt |= g_sigs_rt[sig];
#endif
        if (!(a.flags & G_SA_NODEFER)) {
            if (sig <= 32) t->sig_blocked |= bit;
            else t->sig_blocked_rt |= bit;
        }
        mg_atomic_add(&t->sig_handled, 1);
        if (!(a.flags & G_SA_RESTART)) mg_atomic_add(&t->sig_unrestarted, 1);
        mg_trace("signal %d handled on thread %d", sig, (int)t->tid);
        call_handler(&a, sig, cut);
        t->sig_blocked = saved;
        t->sig_blocked_rt = saved_rt;
    }
}

/* The flag "no-interrupt": threads are only told where they wait, never stopped in the middle of guest code. */
static bool g_sig_no_interrupt;

/*
 * The stack a thread's interruption is to land on (mg_thread_interrupt_on): its alternate signal stack, where the handler of
 * the signal it runs first (as mg_signals_check takes them) asked for it (SA_ONSTACK), and the stack has room for the
 * landing's frames too -- the core's, the handler's and the dispatch of the landing's exception on Windows: 16 KB. Go's
 * gsignal stacks have 32. None otherwise: it lands where the thread is, and call_handler moves the handler itself.
 *
 * And there where no signal of the thread's waits any more. A signal's sender and the pump both tell the thread, and what the
 * one told it of the thread may have handled before the other comes: such an interruption finds nothing to do, but its
 * landing's frames, with the dispatch of its exception, are some kilobytes all the same. They went below the stack pointer the
 * thread had then: on a goroutine's stack of 2 KB, over the ones beneath it in Go's heap. WhatsApp's Psiphon tunnel (Go
 * 1.26.5) ended so on the HP Elite x3 (0.1.0.996 to 1011), in one start of six, in its collector: the goroutine that waits
 * two minutes to force a collection sleeps from the start on, its stack beneath the sweeper's, and the collector found no
 * function at the return address there. The tests' t_small_stack has it.
 */
static void kick_stack(const mg_gthread *t, mg_addr *lo, mg_addr *hi)
{
    u32 ready = (u32)t->sig_pending & ~t->sig_blocked, ready_rt = (u32)t->sig_pending_rt & ~t->sig_blocked_rt;
    mg_addr sp = (mg_addr)t->altstack_sp;
    u32 size = t->altstack_size;
    int sig = 0;
    if (!sp || size < 16u * 1024u) return;
    if (!ready && !ready_rt) {
        ready = (u32)g_sig_shared & ~t->sig_blocked;
        ready_rt = (u32)g_sig_shared_rt & ~t->sig_blocked_rt;
    }
    if (ready) {
        sig = 1;
        while (!(ready & SIG_BIT(sig))) sig++;
    } else if (ready_rt) {
        sig = 33;
        while (!(ready_rt & SIG_RT_BIT(sig))) sig++;
    }
    if (sig && (g_sigs[sig].handler <= 1 || !(g_sigs[sig].flags & G_SA_ONSTACK))) return;
    *lo = sp;
    *hi = sp + size;
}

void mg_signal_wait_on(mg_gthread *t, mg_cond *cond)
{
    mg_lock_acquire(&t->sig_cond_lock);
    t->sig_wait_cond = cond;
    mg_lock_release(&t->sig_cond_lock);
}

/* Whom the calling thread tells of a signal now (sig_kick): a word of its record's, or this one where it has none (the signals' pump).
   (None is made here: it is asked in an exception's handler too, sig_in_guest_code.) */
static mg_gthread *g_sig_kicks;
static mg_gthread **sig_kicks(void)
{
    void **tp = (void **)mg_guest_tp_get();
    mg_gthread *self = tp ? (mg_gthread *)tp[1] : NULL;
    return self ? &self->sig_kicks : &g_sig_kicks;
}

/* Whatever the thread is doing, it is told: woken where it waits, or interrupted where it runs guest code. */
static void sig_kick(mg_gthread *t)
{
    volatile i32 *addr = t->sig_wait_addr;
    mg_cond *cond;
    mg_atomic_add(&t->sig_park, 1);
    mg_futex_wake(&t->sig_park, true);
    if (addr) mg_futex_wake(addr, true);
    mg_lock_acquire(&t->sig_cond_lock);
    cond = t->sig_wait_cond;
    if (cond) mg_cond_broadcast(cond);
    mg_lock_release(&t->sig_cond_lock);
    /* (Nothing to look at any more: the other who tells it came first. It is not stopped for nothing.) */
    if (!sig_to_look_at(t)) return;
    if (!addr && !cond && t->sig_thread && !g_sig_no_interrupt) {
        mg_addr lo = 0, hi = 0;
        mg_gthread **const kicks = sig_kicks();
        kick_stack(t, &lo, &hi);
        *kicks = t;
        /*
         * Only a host thread that is there now: a record's host thread may have ended long ago -- any thread that called
         * into the layer has a record (mg_gthread_self), kept after it ends, its host thread's freed -- and interrupting
         * that killed the process (a stop for a tracer kicks every record: the arm suite's t_fork_ptrace after the earlier
         * groups' threads, SIGSEGV in pthread_kill). A thread mg_thread_start did not start is not in the host's list: the
         * first one (the process's main thread, which the layer did not start) is interrupted as before, any other looks
         * when it next comes into the layer.
         */
        if (!mg_thread_interrupt_live(t->sig_thread, lo, hi) && (t->tid == 1 || t->tid == mg_proc_pid()))
            mg_thread_interrupt_on(t->sig_thread, lo, hi);
        *kicks = NULL;
    }
}

/*
 * The threads with a signal still waiting. A thread that was inside this
 * layer or the system when it was told is told again every millisecond until
 * its handler has run: it comes back to guest code, or reaches a wait, soon.
 * One that is to stop for good, its process ended, may be long in coming to
 * where it may (mg_process_may_stop), or never come: with none but such
 * threads left, after a second of it, they are told 20 times a second.
 */
static struct {
    mg_lock lock;
    mg_gthread *threads[64];
    int count;
    mg_thread *thread;
    volatile i32 busy, added;
} G_SIGPUMP;

static MG_HOSTCB void sigpump_main(void *arg)
{
    int parks = 0;                         /* rounds in a row for threads that are to stop for good alone */
    (void)arg;
    for (;;) {
        int i;
        bool signals = false;
        i32 added;
        mg_lock_acquire(&G_SIGPUMP.lock);
        added = G_SIGPUMP.added;
        for (i = 0; i < G_SIGPUMP.count;) {
            mg_gthread *t = G_SIGPUMP.threads[i];
            const bool sent = mg_signals_sent(t) || (mg_proc_stop_all && !t->proc_stopped && !t->waiting);
            if (!sent && (!t->park || t->parked)) {
                G_SIGPUMP.threads[i] = G_SIGPUMP.threads[--G_SIGPUMP.count];
                continue;
            }
            signals |= sent;
            /* (One that is to stop for good, in a wait it may not stop in: that wait is let end as it will.) */
            if (sent || t->waiting != 2) sig_kick(t);
            i++;
        }
        parks = G_SIGPUMP.count && !signals ? parks + 1 : 0;
        mg_atomic_xchg(&G_SIGPUMP.busy, G_SIGPUMP.count ? 1 : 0);
        mg_lock_release(&G_SIGPUMP.lock);
        /* (A thread told anew ends that longer wait at once: `added`.) */
        if (G_SIGPUMP.busy && parks > 1000) mg_futex_wait(&G_SIGPUMP.added, added, 50000000ull);
        else if (G_SIGPUMP.busy) mg_sleep_ns(1000000ull);
        else mg_futex_wait(&G_SIGPUMP.busy, 0, 0);
    }
}

/*
 * Whether a thread stopped there may be sent to look at its signals: in the app's code. Asked with the thread stopped, and on Windows by
 * the thread that stopped it (sig_kick), so that what it has to look at is looked at once more then: between sig_kick's look and the
 * stop the thread may have come to a system call or a wait and taken the signal itself, and be running its handler. Stopped there it
 * found nothing, for a trip through Windows' exceptions and back; and where that call was one a library makes by itself on a small stack
 * (Go's on a goroutine's), with the thread's record of its stack naming another (host/mg_host_win32.c, interrupt_landing): WhatsApp
 * ended so on a PC, its Go code sending its threads SIGURG by the hundred.
 */
static MG_HOSTCB bool sig_in_guest_code(mg_addr pc)
{
    const mg_gthread *t = *sig_kicks();
    if (t && !sig_to_look_at(t)) return false;
    return mg_ld_is_guest_code(pc);
}

static void sigpump_add(mg_gthread *t)
{
    int i;
    mg_lock_acquire(&G_SIGPUMP.lock);
    /* (A thread whose end has begun is never put back: its record may be freed, its host thread gone, once it is out.) */
    if (t->sig_gone) {
        mg_lock_release(&G_SIGPUMP.lock);
        return;
    }
    for (i = 0; i < G_SIGPUMP.count && G_SIGPUMP.threads[i] != t; i++) { }
    if (i == G_SIGPUMP.count && G_SIGPUMP.count < (int)MG_COUNT(G_SIGPUMP.threads)) G_SIGPUMP.threads[G_SIGPUMP.count++] = t;
    if (!G_SIGPUMP.thread) {
        g_sig_no_interrupt = mg_flag("no-interrupt");
        mg_thread_set_interrupt(signals_interrupted, sig_in_guest_code);
        G_SIGPUMP.thread = mg_thread_start(sigpump_main, NULL, 128 * 1024, "signals");
    }
    mg_atomic_xchg(&G_SIGPUMP.busy, 1);
    mg_atomic_add(&G_SIGPUMP.added, 1);
    mg_lock_release(&G_SIGPUMP.lock);
    mg_futex_wake(&G_SIGPUMP.busy, true);
    mg_futex_wake(&G_SIGPUMP.added, true);
}

/* A thread told to look at once (mg_proc.c: a stop for a tracer), and again every millisecond until it has looked. */
void mg_signals_kick(mg_gthread *t)
{
    if (!t || t == mg_gthread_self()) return;
    sigpump_add(t);
    /*
     * (Under the pump's lock, as the pump kicks: a thread whose end has begun is left alone. A stop kicks every thread of
     * the process, and one in the middle of its end -- its host thread about to leave, its record about to be freed if
     * it was detached -- could be put back in the pump after mg_signals_thread_gone and kicked after it had gone.)
     */
    mg_lock_acquire(&G_SIGPUMP.lock);
    if (!t->sig_gone) sig_kick(t);
    mg_lock_release(&G_SIGPUMP.lock);
}

/* In a fork's child: the pump's thread is the parent's and not here; one is started again when a signal needs it. */
void mg_signals_after_fork_child(void)
{
    mg_lock_init(&G_SIGPUMP.lock);
    G_SIGPUMP.count = 0;
    G_SIGPUMP.thread = NULL;
    G_SIGPUMP.busy = 0;
}

/* The locks of this file a fork's child must not find held (mg_proc.c). */
int mg_libc_misc_fork_locks(mg_lock **out, int max)
{
    int n = 0;
    if (n < max) out[n++] = &g_env_lock;
    if (n < max) out[n++] = &g_exit_lock;
    return n;
}

/* ------------------------------------------------ the end of one of the app's other processes */

static volatile i32 g_scope_ended[MAX_PROCESS_SCOPES];
/* The ends whose memory is on its way back, and how many have had it given back: a futex word (mg_ends_again). */
static volatile i32 g_ends_going, g_ends_done;

mg_ends mg_ends_seen(void)
{
    mg_ends e;
    e.done = g_ends_done;
    e.left_ns = 1500000000ull;
    return e;
}

bool mg_ends_again(mg_ends *e)
{
    for (;;) {
        const i32 done = g_ends_done;
        const u64 began = mg_time_monotonic_ns();
        u64 took;
        if (done != e->done) {
            e->done = done;
            return true;
        }
        if (g_ends_going <= 0 || !e->left_ns) return g_ends_done != done;
        mg_futex_wait(&g_ends_done, done, e->left_ns);
        took = mg_time_monotonic_ns() - began;
        e->left_ns = took < e->left_ns ? e->left_ns - took : 0;
    }
}

bool mg_bionic_scope_ended(int ld_scope) { return ld_scope > 0 && ld_scope < MAX_PROCESS_SCOPES && g_scope_ended[ld_scope]; }

void mg_bionic_process_code(int ld_scope, int delta)
{
    if (ld_scope > 0 && ld_scope < MAX_PROCESS_SCOPES) mg_atomic_add(&mg_gthread_self()->process_code[ld_scope], delta);
}

void (*mg_process_loading_left_hook)(int ld_scope);

void mg_bionic_process_loading(int ld_scope, int delta)
{
    if (mg_bionic_process_pid(ld_scope)) mg_gthread_self()->loading += delta;
}

bool mg_bionic_load_refused(void) { return g_other_processes && mg_bionic_scope_ended(mg_ld_scope()); }

/*
 * The calling thread goes back to no code any more, and stood in the middle of a loading of its process's: what that holds is let go of,
 * or no library would be loaded in the app again. That is the monitor of java.lang.Runtime, which a JNI_OnLoad runs with (the driver's hook), and the
 * loader's lock, which a constructor runs with.
 */
static void process_loading_left(mg_gthread *t, int scope)
{
    if (t->loading > 0 && scope > 0 && mg_process_loading_left_hook) mg_process_loading_left_hook(scope);
    mg_ld_loading_left();
}

/*
 * Whether thread `t` may run the code of the ended process of `scope` again, which its unloading waits out: a thread its
 * native code made (ld_scope), one that runs its code now (scope_now), and one with a call of a native method of its classes
 * under way, deeper down (process_code: say, in Object.wait called from it).
 */
static bool process_reaches(const mg_gthread *t, int scope)
{
    volatile int *now = t->scope_now;
    return t->ld_scope == scope || (now && *now == scope) || t->process_code[scope] > 0;
}

/*
 * Whether `t` stops for good where it looks next (process_park): a thread the ended process made, natively; one of its Java
 * threads (java_home: its classes started it) while it runs its code, or what a call of its native code called; and any other thread that
 * runs its code not by a call of a native method of its classes. Another thread of the app's in such a call -- Megler makes an isolated
 * service's binder calls on the caller's thread -- is waited out, not stopped: the app's own threads go on.
 */
static bool process_stops(const mg_gthread *t)
{
    volatile int *now = t->scope_now;
    int s = now ? *now : 0;
    if (t->ld_scope > 0 && mg_bionic_scope_ended(t->ld_scope)) return true;
    if (t->java_home > 0 && mg_bionic_scope_ended(t->java_home) && t->process_code[t->java_home] > 0) return true;
    if (s <= 0 || s >= MAX_PROCESS_SCOPES || !mg_bionic_scope_ended(s)) return false;
    return t->java_home == s || t->process_code[s] <= 0;
}

/*
 * Whether `t`, the calling thread, may stop for good where it is now, as far as the others are concerned. On Android a process's
 * end takes its Java machine along; here the one machine is all the processes', and what a thread of it holds as it stops is
 * held for good:
 *
 *  - a thread ART counts as running (kRunnable), which every collection waits for. Chrome 159 stood still as soon as ART collected:
 *    a renderer let go of as it started had a thread stopped in ART's FindMethodID, called by its JNI_OnLoad;
 *  - one in the middle of a collection, or with one of ART's own locks, or on its way through them;
 *  - one in the runtime's libraries (libicu's, OpenSSL's) with a lock of theirs, which all processes share;
 *  - one that loads a library: a constructor runs with the loader's lock held, and JNI_OnLoad with the monitor of the one
 *    java.lang.Runtime. Every later System.loadLibrary would wait for it. (In the process's own code or a wait of it such a thread lets go
 *    of both as it stops, process_loading_left; from a wait of Java's that cannot be done.)
 *
 * So in the middle of code it stops in the process's own alone, its copies of its libraries, and there only out of a call
 * from Java or as a thread that is none of Java's: ART's kNative. (A method that is @CriticalNative or @FastNative runs as kRunnable.)
 * In a wait: one of its libraries', or of Java's, in Object.wait, Thread.sleep or at a monitor; not ART's for a lock, for a
 * collection to end or for the go-ahead after one, all of which are short. A thread that may not goes on, and is asked
 * again a millisecond later; its process's libraries stay as long as it does (process_end_main).
 */
bool mg_process_may_stop(const mg_gthread *t)
{
    const int state = mg_artvm_thread_state(t);
    const bool loads = t->loading > 0 || mg_ld_loading_here();
    mg_addr r[MG_REG_COUNT];
    u32 flags = 0;
    if (mg_thread_interrupted_regs(r, &flags)) {
        const mg_lib *in = mg_ld_lib_of((const void *)MG_CODE_ADDR(r[MG_REG_PC]));
        return (!state || state == MG_ART_NATIVE) && in && mg_bionic_scope_ended(mg_ld_lib_scope(in));
    }
    switch (state) {
    case 0:
    case MG_ART_NATIVE:
        return !t->futex_from || !mg_artvm_is_code(t->futex_from);
    case MG_ART_TIMED_WAITING:
    case MG_ART_SLEEPING:
    case MG_ART_BLOCKED:
    case MG_ART_WAITING:
        return !loads;
    default:
        return false;
    }
}

i32 mg_process_waits_as(const mg_gthread *t) { return g_other_processes && !mg_process_may_stop(t) ? 2 : 1; }

/*
 * The look of a thread asked to stop (park): one that process_stops says stops for good goes back to no guest code -- it
 * stops here, holding nothing (mg_process_may_stop), as a thread the kernel took out holds nothing. One that has left the process's code since it
 * was asked (a call of the framework's, its scope another) goes on, and is asked again where it runs that code.
 *
 * A thread the process made -- by its native code (pthread_create, g_create: `host`), or by its classes (a Java thread,
 * java_home) -- then ends, as the kernel ends a dead process's threads: Windows gives its stack back, and the runtime forgets
 * it (its end hook), so the collector neither stops nor scans it again. They only waited here, each with its stack: Chrome
 * 158 ends a utility process of its own a second after it starts, and each left four to six threads behind, stacks of 1 to 4
 * MB scattered among the copies of libchrome.so -- 100 MB in a minute -- until no 101 MB were left in one piece for the next
 * renderer (HP Elite x3, 0.1.0.798). What else of it stays as it was: its record here (a joiner, which only the ended process
 * would be, waits on), its guest thread block (whose stack for system calls the thread may be on now), its Java thread alive
 * to Java, a monitor it holds held. Any other thread -- the app's own, or one the host made -- waits here, as before.
 */
static void process_park(mg_gthread *t)
{
    int own;
    if (!process_stops(t)) {
        mg_atomic_xchg(&t->park, 0);
        return;
    }
    if (!mg_process_may_stop(t)) return;
    own = t->java_home > 0 && mg_bionic_scope_ended(t->java_home) ? t->java_home
        : t->host && t->ld_scope > 0 && mg_bionic_scope_ended(t->ld_scope) ? t->ld_scope : 0;
    process_loading_left(t, own ? own : t->scope_now ? *t->scope_now : 0);
    mg_atomic_xchg(&t->parked, 1);
    mg_trace("thread %d (%s) stops for good: its process has ended%s", (int)t->tid, t->name, own ? "; it ends" : "");
    process_thread_end(t, own);
}

typedef struct process_scan {
    int scope;
    int parked, holding;            /* its threads stopped for good (or stopping where their wait ends); threads that still may run its code */
    char who[200];                  /* the first of those, for the log */
    size_t who_used;
} process_scan;

static void process_end_scan(mg_gthread *t, void *user)
{
    process_scan *c = (process_scan *)user;
    bool stops;
    if (t->exited) return;                  /* (a thread that has ended, its record not yet joined) */
    if (t->parked) {
        if (t->ld_scope == c->scope || t->java_home == c->scope || (t->scope_now && *t->scope_now == c->scope)) c->parked++;
        return;
    }
    if (!process_reaches(t, c->scope)) return;
    stops = process_stops(t);
    if (stops) {
        /* (Asked, then woken or stopped in the middle of guest code by the signals' pump: mg_signals_check looks. Told to the pump at each look, which has room
           for 64 threads at a time: one it had none for would have been left in its wait, its process's memory gone from under it.) */
        mg_atomic_xchg(&t->park, 1);
        sigpump_add(t);
    }
    /* One asked, in a wait that looks when it ends: it goes back to none of the process's code (mg_gwait), stopped as well -- where it may stop there. */
    if (stops && t->waiting == 1 && t->park) {
        c->parked++;
        return;
    }
    c->holding++;
    if (c->who_used < sizeof(c->who) - 48)
        c->who_used += mg_put(c->who + c->who_used, sizeof(c->who) - c->who_used, " %d (%s%s)", (int)t->tid, t->name,
                              stops ? "" : ", in a call of its code");
}

/* An exit function, signal handler or thread key of an unloaded library's code: whether `a` is in one of `libs`. */
static bool in_libs(mg_lib *const *libs, int n, mg_addr a)
{
    int i;
    for (i = 0; i < n; i++) if (a && mg_ld_lib_holds(libs[i], a)) return true;
    return false;
}

/* What the ended process left in the app's lists that would call its code: its exit functions and its signal handlers. */
static int forget_process_calls(mg_lib *const *libs, int n)
{
    int i, k = 0, forgotten = 0;
    mg_lock_acquire(&g_exit_lock);
    for (i = 0; i < g_nexit; i++) {
        if (in_libs(libs, n, g_exit_fns[i].fn)) forgotten++;
        else g_exit_fns[k++] = g_exit_fns[i];
    }
    g_nexit = k;
    mg_lock_release(&g_exit_lock);
    for (i = 1; i < (int)MG_COUNT(g_sigs); i++)
        if (g_sigs[i].handler > 1 && in_libs(libs, n, g_sigs[i].handler)) {
            g_sigs[i].handler = 0;                  /* SIG_DFL */
            forgotten++;
        }
    return forgotten;
}

/*
 * The thread of the core's that gives back what an ended process held, once none of its threads can run its code: each
 * asked to stop (process_end_scan), and any other thread in a call of its native code waited out. Its own copies of the
 * libraries go (mg_ld_unload_scope), what they mapped is unmapped (mg_mem_unmap_made_by) and their reservations given back
 * (mg_ld_release_unloaded); exit functions, signal handlers and thread keys of their code are forgotten. A process whose
 * threads have not all stopped in 30 seconds keeps it all until they have, with a line in the log saying which hold it: they
 * are looked at every two seconds from then on.
 */
static MG_HOSTCB void process_end_main(void *arg)
{
    int scope = (int)(mg_addr)arg, n, keys, calls, round, fds, fds_left = 0;
    mg_lib *libs[32];
    process_scan c;
    u64 libs_bytes = 0, mapped, released;
    const u64 began = mg_time_monotonic_ns();
    bool late = false;
    for (round = 0;; round++) {
        memset(&c, 0, sizeof(c));
        c.scope = scope;
        mg_gthreads_each(process_end_scan, &c);
        if (!c.holding) break;
        if (!late && mg_time_monotonic_ns() - began > 30000000000ull) {
            late = true;
            mg_atomic_add(&g_ends_going, -1);
            mg_warn("process of scope %d: %d threads still may run its code after 30 s:%s; what it holds stays until they have stopped", scope, c.holding, c.who);
        }
        /* (Most have stopped within milliseconds, and the next process may be waiting for the room: mg_ends_again.) */
        mg_sleep_ns(late ? 2000000000ull : round < 10 ? 5000000ull : 50000000ull);
    }
    /* (Its sockets first, as the kernel closes a dead process's: the other end of each hears it.) */
    fds = mg_fd_close_process(scope, &fds_left);
    n = mg_ld_unload_scope(scope, libs, (int)MG_COUNT(libs));
    calls = forget_process_calls(libs, n);
    keys = mg_pthread_forget_keys(scope, libs, n);
    /* (A thread that walked the linker's list without its lock, and was on one of them, is past it by now.) */
    mg_sleep_ns(200000000ull);
    {
        int i;
        for (i = 0; i < n; i++) libs_bytes += mg_ld_lib_extent(libs[i]);
    }
    mapped = mg_mem_unmap_made_by(libs, n);
    released = mg_ld_release_unloaded(libs, n);
    if (!late) mg_atomic_add(&g_ends_going, -1);
    mg_atomic_add(&g_ends_done, 1);
    mg_futex_wake(&g_ends_done, true);
    mg_info("process of scope %d (pid %d) ended: %d of its threads stopped for good (%d of them ended, their stacks given back); its %d"
            " libraries (%u MB) unloaded, %u MB of its mappings and %u MB of the libraries' own reservations given back, %d exit functions"
            " and signal handlers and %d thread keys forgotten, %d sockets shut -- as Android's kernel gives back a process that ends; %d descriptors of its stay taken", scope,
            mg_bionic_process_pid(scope), c.parked, (int)g_scope_threads_ended[scope], n, (unsigned)(libs_bytes >> 20), (unsigned)(mapped >> 20),
            (unsigned)(released >> 20), calls, keys, fds, fds_left);
    /* (Its APK's directory last, which needs the loader's lock: who holds that may be waiting for what has just come back.) */
    mg_ld_close_scope(scope);
}

void mg_bionic_end_process(int ld_scope)
{
    mg_thread *h;
    if (ld_scope <= 0 || ld_scope >= MAX_PROCESS_SCOPES || !g_process_pid[ld_scope]) return;
    if (mg_atomic_xchg(&g_scope_ended[ld_scope], 1)) return;
    mg_atomic_add(&g_ends_going, 1);
    h = mg_thread_start(process_end_main, (void *)(mg_addr)ld_scope, 128 * 1024, "process-end");
    if (h) {
        mg_thread_detach(h);
    } else {
        mg_atomic_add(&g_ends_going, -1);
        mg_warn("process of scope %d: no thread to give back what it holds; it stays", ld_scope);
    }
}

void mg_signals_thread_gone(mg_gthread *t)
{
    int i;
    mg_lock_acquire(&G_SIGPUMP.lock);
    mg_atomic_xchg(&t->sig_gone, 1);
    for (i = 0; i < G_SIGPUMP.count; i++)
        if (G_SIGPUMP.threads[i] == t) G_SIGPUMP.threads[i--] = G_SIGPUMP.threads[--G_SIGPUMP.count];
    mg_lock_release(&G_SIGPUMP.lock);
}

int mg_signal_send(mg_gthread *t, int sig)
{
    mg_addr handler;
    volatile i32 *word;
    u32 bit;
    if (!t) return 3;                              /* ESRCH */
    if (sig == 0) return 0;
    if (sig < 1 || sig > 64) return GE_INVAL;
    /* One the thread blocks waits for it whatever its handler, as Linux keeps it, for when it unblocks it or for a signalfd
       to read (above): nothing to interrupt it for now; a signalfd's waiters look again. */
    if (sig_blocked_by(t, sig)) {
        mg_trace("signal %d sent to thread %d, which blocks it: it waits", sig, (int)t->tid);
        sig_set(&t->sig_pending, &t->sig_pending_rt, sig);
        mg_fd_signals_changed();
        /* A thread in sigwait waits for it so: told, as one parked anywhere is (it looks again and parks again). */
        mg_atomic_add(&t->sig_park, 1);
        mg_futex_wake(&t->sig_park, true);
        if (sig_blocked_by(t, sig) || g_sigs[sig].handler <= 1) return 0;
        /* (Unblocked meanwhile, its handler to run: told as below.) */
        if (t == mg_gthread_self()) {
            mg_signals_check();
            return 0;
        }
        sigpump_add(t);
        sig_kick(t);
        return 0;
    }
    handler = g_sigs[sig].handler;
    if (handler == 1) return 0;
    if (handler == 0) {
        mg_note_once("pthread_kill(%d): the app has no handler for it, and nothing is done", sig);
        return 0;
    }
    mg_trace("signal %d sent to thread %d", sig, (int)t->tid);
    word = sig <= 32 ? &t->sig_pending : &t->sig_pending_rt;
    bit = sig <= 32 ? SIG_BIT(sig) : SIG_RT_BIT(sig);
    for (;;) {
        i32 seen = *word;
        if (mg_atomic_cas(word, seen, (i32)((u32)seen | bit)) == seen) break;
    }
    if (t == mg_gthread_self()) {
        mg_signals_check();
        return 0;
    }
    /* (Set up before the first kick: that is what interrupts a thread in the middle of guest code.) */
    sigpump_add(t);
    sig_kick(t);
    return 0;
}

/*
 * The flag trace-waits: for each of the app's threads, how its sleeps (usleep, nanosleep) and its waits on a futex (a
 * mutex's, a condition variable's, with or without a time) went -- how long asked for and how long they took -- said
 * every ten seconds for the threads that waited half a second of them at least. Whether the host's timer makes a game's
 * short sleeps longer than it meant, or a thread waits on another.
 */
#define WAITS_MAX 256                  /* (by the ids, which begin at the process's) */
typedef struct {
    u64 sleep_n, sleep_req, sleep_got, sleep_short;      /* sleeps; those under 3 ms */
    u64 timed_n, timed_req, timed_got, timed_out, late;  /* timed waits; those that ran out, by how much after */
    u64 wait_n, wait_got;                                /* waits with no time */
    char name[32];                                       /* the thread's, as it last waited */
} waits_stat;
static waits_stat g_waits[WAITS_MAX];
static bool g_waits_on;

static waits_stat *waits_of(mg_gthread *t)
{
    waits_stat *w;
    if (!g_waits_on || !t || t->tid < MG_APP_PID || t->tid >= MG_APP_PID + WAITS_MAX) return NULL;
    w = &g_waits[t->tid - MG_APP_PID];
    if (strncmp(w->name, t->name, sizeof(w->name))) memcpy(w->name, t->name, sizeof(w->name));
    return w;
}

static MG_HOSTCB void waits_observer(void *unused)
{
    static waits_stat last[WAITS_MAX];
    int said = 0;
    (void)unused;
    for (;;) {
        int i;
        mg_sleep_ns(10000000000ull);
        if (mg_run_over()) return;
        for (i = 0; i < WAITS_MAX; i++) {
            waits_stat now = g_waits[i], d;
            d.sleep_n = now.sleep_n - last[i].sleep_n;
            d.sleep_req = now.sleep_req - last[i].sleep_req;
            d.sleep_got = now.sleep_got - last[i].sleep_got;
            d.sleep_short = now.sleep_short - last[i].sleep_short;
            d.timed_n = now.timed_n - last[i].timed_n;
            d.timed_req = now.timed_req - last[i].timed_req;
            d.timed_got = now.timed_got - last[i].timed_got;
            d.timed_out = now.timed_out - last[i].timed_out;
            d.late = now.late - last[i].late;
            d.wait_n = now.wait_n - last[i].wait_n;
            d.wait_got = now.wait_got - last[i].wait_got;
            last[i] = now;
            if (d.sleep_got + d.timed_got + d.wait_got < 500000000ull || said >= 600) continue;
            said++;
            mg_info("waits: thread %d (\"%s\") in 10 s: slept %llu times (%llu under 3 ms), %.1f ms asked, %.1f ms taken; "
                    "timed waits %llu, %.1f ms at most asked, %.1f ms taken, %llu ran out, %.2f ms late each on average; "
                    "waits with no time %llu, %.1f ms",
                    i + MG_APP_PID, now.name, (unsigned long long)d.sleep_n, (unsigned long long)d.sleep_short, d.sleep_req / 1e6,
                    d.sleep_got / 1e6, (unsigned long long)d.timed_n, d.timed_req / 1e6, d.timed_got / 1e6,
                    (unsigned long long)d.timed_out, d.timed_out ? d.late / 1e6 / (double)d.timed_out : 0.0,
                    (unsigned long long)d.wait_n, d.wait_got / 1e6);
        }
    }
}

void mg_bionic_waits_start(void)
{
    mg_thread *t;
    if (g_waits_on) return;
    g_waits_on = true;
    mg_info("waits: the app's sleeps and futex waits counted for each thread, said every 10 s (the flag trace-waits)");
    t = mg_thread_start(waits_observer, NULL, 64u * 1024u, "trace-waits");
    if (t) mg_thread_detach(t);
}

bool mg_gwait(volatile i32 *addr, i32 expect, u64 timeout_ns) { return mg_gwait_as(addr, expect, timeout_ns, "a futex word"); }

bool mg_gwait_as(volatile i32 *addr, i32 expect, u64 timeout_ns, const char *what)
{
    mg_gthread *t = mg_gthread_self();
    waits_stat *w = waits_of(t);
    u64 start = w ? mg_time_monotonic_ns() : 0;
    bool ok = true;
    t->sig_wait_addr = addr;
    /* (Said before the look, and taken back by an exchange, a barrier, before the look after: process_end_scan.) */
    mg_atomic_xchg(&t->waiting, mg_process_waits_as(t));
    if (!mg_signals_ready(t)) {
        /* (A thread of the app's own, attached, with nothing of Java's under way: what its registers and stack keep of large arrays is its local references alone, mg_dvm_thread.idle_native.) */
        mg_dvm_thread *idle = mg_dvm_idle_native();
        mg_thread_wait_say(what);
        ok = mg_futex_wait(addr, expect, timeout_ns);
        mg_dvm_idle_native_end(idle);
    }
    mg_atomic_xchg(&t->waiting, 0);
    t->sig_wait_addr = NULL;
    if (w) {
        u64 took = mg_time_monotonic_ns() - start;
        if (timeout_ns) {
            w->timed_n++;
            w->timed_req += timeout_ns;
            w->timed_got += took;
            if (!ok) {
                w->timed_out++;
                if (took > timeout_ns) w->late += took - timeout_ns;
            }
        } else {
            w->wait_n++;
            w->wait_got += took;
        }
    }
    if (mg_signals_ready(t)) mg_signals_check();
    return ok;
}

static void gsleep(u64 ns);

void mg_gsleep(u64 ns)
{
    mg_gthread *t = mg_gthread_self();
    waits_stat *w = waits_of(t);
    u64 start;
    if (!w) {
        gsleep(ns);
        return;
    }
    start = mg_time_monotonic_ns();
    gsleep(ns);
    w->sleep_n++;
    if (ns < 3000000ull) w->sleep_short++;
    w->sleep_req += ns;
    w->sleep_got += mg_time_monotonic_ns() - start;
}

static void gsleep(u64 ns)
{
    mg_gthread *t = mg_gthread_self();
    u64 end;
    /* A short one is over before anyone would be kept waiting, and keeps the host's better timer. */
    if (ns < 3000000ull) {
        mg_atomic_xchg(&t->waiting, mg_process_waits_as(t));
        mg_sleep_ns(ns);
        mg_atomic_xchg(&t->waiting, 0);
        if (mg_signals_ready(t)) mg_signals_check();
        return;
    }
    end = mg_time_monotonic_ns() + ns;
    for (;;) {
        i32 park = t->sig_park;
        u64 now;
        if (mg_signals_ready(t)) {
            mg_signals_check();
            continue;
        }
        now = mg_time_monotonic_ns();
        if (now >= end) return;
        mg_atomic_xchg(&t->waiting, mg_process_waits_as(t));
        if (!mg_signals_ready(t)) {
            mg_thread_wait_say("the app's sleep");
            mg_futex_wait(&t->sig_park, park, end - now);
        }
        mg_atomic_xchg(&t->waiting, 0);
    }
}

/* SIGKILL and SIGSTOP, which the kernel takes out of every mask: nobody holds them back. */
#define SIG_NEVER_HELD (1ull << 8 | 1ull << 18)

int mg_signal_mask64(int how, const u64 *set, u64 *old)
{
    mg_gthread *t = mg_gthread_self();
    if (old) *old = sig_set64((i32)t->sig_blocked, (i32)t->sig_blocked_rt);
    if (set) {
        const u32 low = (u32)(*set & ~SIG_NEVER_HELD), rt = (u32)(*set >> 32);
        if (how == 0) {                                     /* SIG_BLOCK */
            t->sig_blocked |= low;
            t->sig_blocked_rt |= rt;
        } else if (how == 1) {                              /* SIG_UNBLOCK */
            t->sig_blocked &= ~low;
            t->sig_blocked_rt &= ~rt;
        } else if (how == 2) {                              /* SIG_SETMASK */
            t->sig_blocked = low;
            t->sig_blocked_rt = rt;
        } else {
            return GE_INVAL;
        }
        /* (The process's waiting signals too, which this thread may have just unblocked: g_sig_shared.) */
        if (mg_signals_ready(t) || mg_signals_shared_open(t)) mg_signals_check();
    }
    return 0;
}

bool mg_signals_shared_open(const mg_gthread *t)
{
    return ((u32)g_sig_shared & ~t->sig_blocked) != 0 || ((u32)g_sig_shared_rt & ~t->sig_blocked_rt) != 0;
}

/*
 * A signal for the process rather than for one of its threads. The kernel gives it to the main thread where that lets it through, else to another that does, and
 * keeps it for the process where all hold it back: for the first that lets it through again, waits for it (sigwait, sigtimedwait) or reads it through a signalfd.
 * open_thread: the id of the one it goes to, 0 for none. Of the threads the layer made of the host's for itself none counts, which have no mask of the app's.
 */
typedef struct { int sig; bool main_there; i32 main_open, other, unmade; } open_look;
static void open_look_one(mg_gthread *t, void *user)
{
    open_look *l = (open_look *)user;
    const i32 told = mg_gthread_told_tid(t);
    const bool open = !sig_blocked_by(t, l->sig);
    if (t->exited || t->sig_gone) return;
    if (told == mg_guest_getpid()) {
        l->main_there = true;
        if (open) l->main_open = told;
    } else if (open && t->start) {
        if (!l->other) l->other = told;
    } else if (open && t->sig_thread && !l->unmade) {
        l->unmade = told;
    }
}
static i32 open_thread(int sig)
{
    open_look l;
    memset(&l, 0, sizeof(l));
    l.sig = sig;
    mg_gthreads_each(open_look_one, &l);
    /* (A process with no UI thread, the tests' or one of native code alone: its main thread is one the layer did not make.) */
    return l.main_open ? l.main_open : l.other ? l.other : l.main_there ? 0 : l.unmade;
}
static void look_again_one(mg_gthread *t, void *user)
{
    (void)user;
    mg_atomic_add(&t->sig_park, 1);
    mg_futex_wake(&t->sig_park, true);
}
static void keep_for_process(int sig)
{
    sig_set(&g_sig_shared, &g_sig_shared_rt, sig);
    mg_fd_signals_changed();
    mg_gthreads_each(look_again_one, NULL);
}
void mg_signal_send_process(int sig)
{
    int round;
    if (sig < 1 || sig > 64) return;
    for (round = 0; round < 8; round++) {
        const i32 to = open_thread(sig);
        if (to) {
            if (to == mg_gthread_told_tid(mg_gthread_self())) {
                raise_now(sig);
                return;
            }
            if (!mg_gthread_signal_tid(to, sig)) return;
            continue;                                       /* (It has ended meanwhile.) */
        }
        keep_for_process(sig);
        /* (One that let it through between the look and this has not seen it.) */
        if (!open_thread(sig) || !sig_clear(&g_sig_shared, &g_sig_shared_rt, sig)) return;
    }
}

int mg_signal_mask(int how, const gulong *set, gulong *old)
{
    const u64 s = set ? *set : 0;
    u64 was = 0;
    const int e = mg_signal_mask64(how, set ? &s : NULL, old ? &was : NULL);
    if (old) *old = (gulong)was;
    return e;
}

/*
 * kill of the app's own process: a signal the sending thread blocks, which an open signalfd's mask has, waits for the process
 * (g_sig_shared), where the signalfd reads it -- Apple's libdispatch blocks the signals of its signal sources and sends each
 * on with kill(getpid(), signo) for its signalfd. One every thread of the app's blocks waits so too, for the thread that is or
 * will be in sigwait for it. Any other is handled at once on the sending thread, as before; and one that ends the app where it
 * has no handler (raise_now) ends it.
 */
static int kill_own(int sig)
{
    if (sig >= 1 && sig <= 64 && sig_blocked_by(mg_gthread_self(), sig)) {
        const bool ends = g_sigs[sig].handler == 0 && (sig == 6 || sig == 11 || sig == 4 || sig == 7 || sig == 8);
        if (g_sigfd_watch[sig] > 0 || (!ends && !open_thread(sig))) {
            keep_for_process(sig);
            return 0;
        }
    }
    return raise_now(sig);
}
/* A signal for the thread that waits for it (sigwait), whatever others let it through: ART's catcher of SIGQUIT. */
void mg_signal_waited(int sig) { keep_for_process(sig); }

/* kill: another of the app's processes (mg_proc.c) by its pid, a group of them; this one's own by its pid or 0. */
static int g_kill(int pid, int sig)
{
    int r;
    MG_VFORK_CALL();
    mg_trace("kill(%d, %d)", pid, sig);
    if (sig < 0 || sig > 64) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (pid > 0 && pid != g_getpid()) {
        r = mg_proc_kill(pid, sig);
        /* (Nobody's: neither a child's, nor that of one of the app's other processes, which live here and end by Java's way. ESRCH, by which a
           program knows that who it asks after has gone.) */
        if (!r) {
            int scope;
            for (scope = 0; scope < 256 && mg_bionic_process_pid(scope) != pid; scope++) {}
            if (scope == 256) {
                mg_set_errno(GE_SRCH);
                r = -1;
            }
        }
        return r < 0 ? -1 : 0;
    }
    if (pid <= 0) {
        /* A group -- its own (0), another (-pgid) -- or every process but this one (-1): the app's other processes in it
           (bionic/mg_proc.c), and this one's own last when it is in it. */
        bool self = false;
        int others = mg_proc_kill_group(pid == 0 ? 0 : pid == -1 ? -1 : -pid, sig, &self);
        if (!others && !self) {
            mg_set_errno(GE_SRCH);
            return -1;
        }
        return self && sig ? kill_own(sig) : 0;
    }
    return sig ? kill_own(sig) : 0;
}
/*
 * tgkill and tkill: to the thread of that id, as pthread_kill sends to one (mg_gthread_signal_tid). Both raised the signal
 * on the caller whatever thread was named: Mono stops each thread for its collector with tkill(tid, SIGPWR) (Unity's
 * libmono.so, CLARC, issue #53, whose tkill was missing), and the caller would have stopped itself. The caller's own id is
 * raise: abort() ends so; the process's id is its main thread's. EINVAL for no signal number, ESRCH for no such thread;
 * signal 0 only asks whether the thread is there.
 */
static int g_tgkill(int tgid, int tid, int sig)
{
    int r;
    mg_trace("tgkill(%d, %d, %d)", tgid, tid, sig);
    if (sig < 0 || sig > 64 || (tgid != -1 && tgid <= 0)) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (tgid > 0 && tgid != g_getpid()) {
        /* A thread of another of the app's processes: that process is signalled (mg_proc.c). */
        r = mg_proc_kill(tgid, sig);
        if (r != 0) return r < 0 ? -1 : 0;
    }
    if (tid == (int)mg_gthread_told_tid(mg_gthread_self())) return sig ? g_raise(sig) : 0;
    r = mg_gthread_signal_tid(tid, sig);
    /* (A process with no UI thread -- the tests', an app of native code alone before its driver has one: its own id is the caller's.) */
    if (r == GE_SRCH && tid == g_getpid()) return sig ? g_raise(sig) : 0;
    if (r) {
        mg_set_errno(r);
        return -1;
    }
    return 0;
}
static int g_tkill(int tid, int sig) { return g_tgkill(-1, tid, sig); }
/* sigqueue: kill with a value, which no handler here is given (they take no siginfo). */
static int g_sigqueue(int pid, int sig, void *value)
{
    (void)value;
    return g_kill(pid, sig);
}
/*
 * fork, and vfork as a fork: a copy of the process (mg_proc.c). A process of the ARM64 translator's forks by its own process
 * model (megler_set_arm64_process_host), as before.
 */
static int g_fork_virtual(void)
{
    const int scope = mg_ld_scope();
    if ((scope && mg_bionic_process_pid(scope)) || mg_mmap_fork_unsupported()) {
        mg_set_errno(GE_OPNOTSUPP);
        return -1;
    }
    /* Snapshot an unlocked descriptor table in both processes on return. */
    mg_fd_lock();
    const int result = process_call(MEGLER_PROCESS_FORK, 0, 0, 0);
    if (result == 0) mg_fd_fork_child();
    mg_fd_unlock();
    return result;
}
static int g_fork(void)
{
    MG_VFORK_CALL();
    return g_virtual_process ? g_fork_virtual() : mg_proc_fork(17 /* SIGCHLD */, NULL, NULL, "fork");
}
static int g_vfork(void)
{
    MG_VFORK_CALL();
    return g_virtual_process ? g_fork_virtual() : mg_proc_fork(17 | 0x4000 /* CLONE_VFORK */, NULL, NULL, "vfork");
}
/* daemon: forked, the parent ends with 0, the child a session's leader in "/" with 0, 1 and 2 on /dev/null, as bionic's. */
static int g_daemon(int nochdir, int noclose)
{
    typedef int (*chdir_fn)(const char *);
    typedef int (*open_fn)(const char *, int, unsigned);
    typedef int (*dup2_fn)(int, int);
    typedef int (*close_fn)(int);
    int pid = g_fork(), fd;
    if (pid < 0) return -1;
    if (pid > 0) exit_now(0, "_exit");
    if (!nochdir) ((chdir_fn)mg_bionic_find("chdir"))("/");
    if (!noclose && (fd = ((open_fn)mg_bionic_find("open"))("/dev/null", 2, 0)) >= 0) {
        ((dup2_fn)mg_bionic_find("dup2"))(fd, 0);
        ((dup2_fn)mg_bionic_find("dup2"))(fd, 1);
        ((dup2_fn)mg_bionic_find("dup2"))(fd, 2);
        if (fd > 2) ((close_fn)mg_bionic_find("close"))(fd);
    }
    return 0;
}
/* The waits for a child (mg_proc.c; the ARM64 translator's process model in its processes). wait4's rusage says nothing was used. */
static int g_wait4(int pid, int *status, int options, void *rusage)
{
    /* (WNOHANG, WUNTRACED, WCONTINUED, and Linux's __WNOTHREAD, __WALL and __WCLONE.) */
    if ((unsigned)options & ~(1u | 2u | 8u | 0xE0000000u)) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (g_virtual_process) {
        if (rusage) return g_fail_nosys();
        return process_call(MEGLER_PROCESS_WAIT, (u32)pid, (mg_addr)status, (u32)options);
    }
    if (rusage) memset(rusage, 0, MG_GUEST_LP64 ? 144 : 72);
    return mg_proc_wait(pid, options | 4, status, NULL);
}
static int g_waitpid(int pid, int *status, int options) { return g_wait4(pid, status, options, NULL); }
static int g_wait(int *status) { return g_waitpid(-1, status, 0); }
/* waitid: P_ALL 0, P_PID 1, P_PGID 2; the siginfo of SIGCHLD filled as Linux fills it (signo, code, pid, uid, status). */
static int g_waitid(int idtype, int id, void *info, int options)
{
    int status = 0, code = 0, sel = idtype == 1 ? id : idtype == 2 ? (id ? -id : 0) : -1, pid;
    if (idtype < 0 || idtype > 2 || !(options & (4 | 2 | 8))) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    pid = mg_proc_wait(sel, options, &status, &code);
    if (pid < 0) return -1;
    if (info) {
        i32 *si = (i32 *)info;
        const int base = MG_GUEST_LP64 ? 4 : 3;      /* the union after si_signo, si_errno, si_code (and a pad on 64-bit) */
        memset(info, 0, 128);
        if (pid > 0) {
            si[0] = 17;
            si[2] = code;
            si[base] = pid;
            si[base + 1] = 10100;
            si[base + 2] = (status & 0x7f) == 0 ? (status >> 8) & 0xff : (status & 0x7f) == 0x7f ? (status >> 8) & 0xff : status & 0x7f;
        }
    }
    return 0;
}
/*
 * clone, libc's: a child that runs fn(arg) and ends with what it returns. Without CLONE_VM a copy of the process (its new
 * stack left unused: the copy's own stack is a copy, as good); with it a thread, which pthread_create is for here (ENOSYS).
 */
static int g_clone(int (*fn)(void *), void *stack, int flags, void *arg, void *ptid, void *tls, void *ctid)
{
    int pid;
    MG_VFORK_CALL();
    (void)stack;
    (void)tls;
    if (flags & 0x100) {
        mg_note_once("clone(CLONE_VM, flags 0x%x): a thread made so is not had here (ENOSYS)", (unsigned)flags);
        mg_set_errno(GE_NOSYS);
        return -1;
    }
    pid = mg_proc_fork((u32)flags, ptid, ctid, "clone");
    if (pid != 0) return pid;
    exit_now(fn(arg), "_exit");
    return 0;
}
/* bionic's __register_atfork, which pthread_atfork calls: handlers run around each fork (mg_proc.c). */
static int g_register_atfork(void *prepare, void *parent, void *child, void *dso)
{
    (void)dso;
    return mg_proc_register_atfork(prepare, parent, child);
}
/*
 * The exec family (mg_proc_exec: the image replaced by an app's own program; what is not one is said as Linux says it, and
 * the caller goes on). Those without an environment pass the process's; the p ones look for a name without a slash in
 * PATH's folders, bionic's default PATH where it is not set, as bionic's execvpe does: ENOENT when none has it (there is
 * no /system/bin here), EACCES when one had it and could not run it. The l ones take their arguments as the call made
 * them, up to the null pointer -- as named parameters, which every ABI here passes as it passes variadic ones of a
 * pointer's size -- and execle the environment after it.
 */
static int exec_p(const char *file, char *const *argv, char *const *envp, const char *how)
{
    const char *path, *at;
    char full[512];
    int e, seen = GE_NOENT;
    if (!file || !*file) {
        mg_set_errno(GE_NOENT);
        return -1;
    }
    if (strchr(file, '/')) return mg_proc_exec(file, argv, envp, how);
    path = g_getenv("PATH");
    if (!path) path = "/product/bin:/apex/com.android.runtime/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin:/vendor/xbin";
    for (at = path; *at;) {
        const char *end = strchr(at, ':');
        size_t n = end ? (size_t)(end - at) : strlen(at);
        if (n && n + 1 + strlen(file) < sizeof(full)) {
            memcpy(full, at, n);
            full[n] = '/';
            strcpy(full + n + 1, file);
            e = mg_proc_exec_check(full, how);
            if (!e) return mg_proc_exec(full, argv, envp, how);
            if (e == GE_ACCES || e == GE_NOEXEC) seen = e;
        }
        at = end ? end + 1 : at + n;
    }
    mg_set_errno(seen);
    return -1;
}

#define EXEC_L_MAX 15
#define EXEC_L_PARAMS const char *a0, const char *a1, const char *a2, const char *a3, const char *a4, const char *a5, \
    const char *a6, const char *a7, const char *a8, const char *a9, const char *a10, const char *a11, const char *a12, \
    const char *a13, const char *a14
#define EXEC_L_ARGS { a0, a1, a2, a3, a4, a5, a6, a7, a8, a9, a10, a11, a12, a13, a14 }

/* An l call's arguments as an argv (*envp: what follows its null pointer); false when there are more than this takes. */
static bool exec_l_argv(const char *const *in, char **argv, char *const **envp, const char *how)
{
    int i;
    for (i = 0; i < EXEC_L_MAX - 1 && in[i]; i++) argv[i] = (char *)in[i];
    if (i == EXEC_L_MAX - 1) {
        mg_note_once("%s: more than %d arguments: E2BIG", how, EXEC_L_MAX - 2);
        mg_set_errno(GE_2BIG);
        return false;
    }
    argv[i] = NULL;
    if (envp) *envp = (char *const *)in[i + 1];
    return true;
}

static int g_execve(const char *path, char *const *argv, char *const *envp) { return mg_proc_exec(path, argv, envp, "execve"); }
static int g_execv(const char *path, char *const *argv) { return mg_proc_exec(path, argv, g_environ, "execv"); }
static int g_execvp(const char *file, char *const *argv) { return exec_p(file, argv, g_environ, "execvp"); }
static int g_execvpe(const char *file, char *const *argv, char *const *envp) { return exec_p(file, argv, envp, "execvpe"); }
static int g_execl(const char *path, EXEC_L_PARAMS)
{
    const char *in[EXEC_L_MAX] = EXEC_L_ARGS;
    char *argv[EXEC_L_MAX];
    return exec_l_argv(in, argv, NULL, "execl") ? mg_proc_exec(path, argv, g_environ, "execl") : -1;
}
static int g_execlp(const char *file, EXEC_L_PARAMS)
{
    const char *in[EXEC_L_MAX] = EXEC_L_ARGS;
    char *argv[EXEC_L_MAX];
    return exec_l_argv(in, argv, NULL, "execlp") ? exec_p(file, argv, g_environ, "execlp") : -1;
}
static int g_execle(const char *path, EXEC_L_PARAMS)
{
    const char *in[EXEC_L_MAX] = EXEC_L_ARGS;
    char *argv[EXEC_L_MAX];
    char *const *envp = NULL;
    return exec_l_argv(in, argv, &envp, "execle") ? mg_proc_exec(path, argv, envp, "execle") : -1;
}
static int g_fexecve(int fd, char *const *argv, char *const *envp)
{
    (void)argv;
    (void)envp;
    mg_info("fexecve(%d): %s", fd, fd < 0 ? "no descriptor: EBADF" : "a program by its descriptor is not run here: ENOEXEC");
    mg_set_errno(fd < 0 ? GE_BADF : GE_NOEXEC);
    return -1;
}
/*
 * posix_spawn and posix_spawnp start a program as fork and exec would: the exec's failure is posix_spawn's result, as
 * bionic's says it (its child reports the exec's errno through a pipe and is reaped), errno left alone, no child's pid
 * written. Here the program is looked at first (mg_proc_exec_check): one this system cannot run is that answer at once,
 * with no fork (ENOENT, ENOEXEC, EACCES); one it can (an ELF executable of the app's, mg_proc.c) is a fork whose child
 * execs it, and posix_spawn gives the child's pid. Its file actions and attributes are not applied. Chrome 158's crashpad
 * starts its handler with them (spawn_subprocess.cc); they were missing, and the loader's stub answered 0, a child
 * started, whose pid was never written.
 */
static int g_posix_spawn(int *pid, const char *path, const void *actions, const void *attr, char *const *argv, char *const *envp)
{
    int saved = *mg_errno_ptr(), e, child;
    (void)actions;
    (void)attr;
    e = mg_proc_exec_check(path, "posix_spawn");
    if (e) {
        /* (Its error is its answer: errno as it was, as bionic's leaves it.) */
        *mg_errno_ptr() = saved;
        return e;
    }
    if (actions || attr) mg_note_once("posix_spawn: its file actions and attributes are not applied here");
    child = mg_proc_fork(17 /* SIGCHLD */, NULL, NULL, "posix_spawn");
    if (child < 0) {
        e = *mg_errno_ptr();
        *mg_errno_ptr() = saved;
        return e;
    }
    if (child == 0) {
        mg_proc_exec(path, argv, envp, "posix_spawn");
        exit_now(127, "_exit");
    }
    if (pid) *pid = child;
    *mg_errno_ptr() = saved;
    return 0;
}
static int g_sigprocmask(int how, const gulong *set, gulong *old)
{
    MG_VFORK_CALL();
    int e = mg_signal_mask(how, set, old);
    if (e) {
        mg_set_errno(e);
        return -1;
    }
    return 0;
}
static int g_sigemptyset(gulong *set) { *set = 0; return 0; }
static int g_sigfillset(gulong *set) { *set = (gulong)-1; return 0; }
/* (A number that is no signal's of the set: EINVAL, bionic's.) */
static bool sig_in_set(int sig)
{
    if (sig >= 1 && sig <= SIGSET_BITS) return true;
    mg_set_errno(GE_INVAL);
    return false;
}
static int g_sigaddset(gulong *set, int sig) { if (!sig_in_set(sig)) return -1; *set |= (gulong)1 << (sig - 1); return 0; }
static int g_sigdelset(gulong *set, int sig) { if (!sig_in_set(sig)) return -1; *set &= ~((gulong)1 << (sig - 1)); return 0; }
static int g_sigismember(const gulong *set, int sig) { return sig_in_set(sig) ? (int)((*set >> (sig - 1)) & 1) : -1; }
u64 mg_signals_held_waiting(void)
{
    const mg_gthread *t = mg_gthread_self();
    return (sig_set64(t->sig_pending, t->sig_pending_rt) | sig_set64(g_sig_shared, g_sig_shared_rt)) & sig_set64((i32)t->sig_blocked, (i32)t->sig_blocked_rt);
}
static int g_sigpending(gulong *set) { *set = (gulong)mg_signals_held_waiting(); return 0; }

/* Waits, with `mask` as the mask, until a handler has run on this thread. */
int mg_signal_suspend(u64 mask)
{
    mg_gthread *t = mg_gthread_self();
    const u32 saved = t->sig_blocked, saved_rt = t->sig_blocked_rt;
    i32 before = t->sig_handled;
    t->sig_blocked = (u32)(mask & ~SIG_NEVER_HELD);
    t->sig_blocked_rt = (u32)(mask >> 32);
    for (;;) {
        i32 park = t->sig_park;
        mg_signals_check();
        if (t->sig_handled != before) break;
        mg_futex_wait(&t->sig_park, park, 0);
    }
    t->sig_blocked = saved;
    t->sig_blocked_rt = saved_rt;
    if (mg_signals_ready(t)) mg_signals_check();
    mg_set_errno(GE_INTR);
    return -1;
}
static int g_sigsuspend(const gulong *set) { return mg_signal_suspend(set ? *set : 0); }
/* pause: that wait with the mask the thread has. (Microsoft OneDrive's libQt.so imports it, and there was none.) */
static int g_pause(void)
{
    const mg_gthread *t = mg_gthread_self();
    return mg_signal_suspend(sig_set64((i32)t->sig_blocked, (i32)t->sig_blocked_rt));
}
/*
 * sigwait: takes one of the signals in `set` (which the thread blocks) as it waits for the thread or the process, and
 * waits until one is sent. Its error is its result, errno left alone. ART's signal catcher (signal_set.h) waits so for
 * SIGQUIT and SIGUSR1 from its first moment; it answered EINVAL, and ART ended ("sigwait failed").
 */
static int g_sigwait(const gulong *set, int *sig)
{
    mg_gthread *t = mg_gthread_self();
    u64 mask = set ? *set : 0;
    i32 info[4];
    if (!mask) return GE_INVAL;
    for (;;) {
        i32 park = t->sig_park;
        if (mg_signal_take(mask, info)) {
            if (sig) *sig = info[0];
            return 0;
        }
        if (mg_signals_ready(t)) {
            mg_signals_check();
            continue;
        }
        mg_atomic_xchg(&t->waiting, mg_process_waits_as(t));
        if (!mg_signal_waiting(mask)) {
            mg_thread_wait_say("sigwait");
            mg_futex_wait(&t->sig_park, park, 0);
        }
        mg_atomic_xchg(&t->waiting, 0);
    }
}

typedef struct g_stack_t {
    void *sp;
    i32 flags;
    size_t size;
} g_stack_t;

/*
 * sigaltstack, as Linux has it: SS_ONSTACK said while a handler runs on the stack (on_altstack, call_handler), which is not
 * to be changed then (EPERM); SS_DISABLE takes it away -- Go's runtime gives its gsignal stack back so as a thread ends,
 * whose memory goes back to its heap -- and a stack under MINSIGSTKSZ is refused (ENOMEM). A stack of SA_ONSTACK's
 * handlers: call_handler, sig_kick.
 */
#define G_SS_ONSTACK 1
#define G_SS_DISABLE 2
#define G_MINSIGSTKSZ 2048u
static int g_sigaltstack(const g_stack_t *ss, g_stack_t *old)
{
    mg_gthread *t = mg_gthread_self();
    bool on = t->altstack_in > 0 || on_altstack(t, (mg_addr)&t);
    void *sp = ss ? ss->sp : NULL;
    size_t size = ss ? ss->size : 0;
    i32 flags = ss ? ss->flags : 0;
    if (old) {
        old->sp = t->altstack_sp;
        old->size = t->altstack_size;
        old->flags = !t->altstack_sp ? G_SS_DISABLE : on ? G_SS_ONSTACK : 0;
    }
    if (ss) {
        if (on) {
            mg_set_errno(GE_PERM);
            return -1;
        }
        if ((flags & G_SS_DISABLE) || !sp) {
            t->altstack_sp = NULL;
            t->altstack_size = 0;
        } else if (size < G_MINSIGSTKSZ) {
            mg_set_errno(GE_NOMEM);
            return -1;
        } else {
            t->altstack_size = (u32)size;
            t->altstack_sp = sp;
        }
    }
    return 0;
}

static int g_sigrtmin(void) { return 36; }
static int g_sigrtmax(void) { return 64; }

/* ---------------------------------------------------------------- locales */

typedef struct g_lconv {
    const char *decimal_point, *thousands_sep, *grouping, *int_curr_symbol, *currency_symbol, *mon_decimal_point, *mon_thousands_sep,
        *mon_grouping, *positive_sign, *negative_sign;
    char int_frac_digits, frac_digits, p_cs_precedes, p_sep_by_space, n_cs_precedes, n_sep_by_space, p_sign_posn, n_sign_posn,
        int_p_cs_precedes, int_p_sep_by_space, int_n_cs_precedes, int_n_sep_by_space, int_p_sign_posn, int_n_sign_posn;
} g_lconv;
static g_lconv g_lconv_c;
static int g_locale_c;                             /* what a locale_t points at */

static g_lconv *g_localeconv(void)
{
    static const char dot[] = ".", empty[] = "";
    g_lconv *c = &g_lconv_c;
    if (!c->decimal_point) {
        c->thousands_sep = c->grouping = c->int_curr_symbol = c->currency_symbol = c->mon_decimal_point = c->mon_thousands_sep =
            c->mon_grouping = c->positive_sign = c->negative_sign = empty;
        memset(&c->int_frac_digits, 127, 14);
        c->decimal_point = dot;
    }
    return c;
}

static char *g_setlocale(int category, const char *locale)
{
    (void)category;
    if (locale && *locale && strcmp(locale, "C") && strcmp(locale, "POSIX") && strcmp(locale, "C.UTF-8") && strcmp(locale, "en_US.UTF-8")) return NULL;
    return (char *)"C.UTF-8";
}

static void *g_newlocale(int mask, const char *locale, void *base)
{
    (void)mask; (void)base;
    if (locale && *locale && strcmp(locale, "C") && strcmp(locale, "POSIX") && strcmp(locale, "C.UTF-8") && strcmp(locale, "en_US.UTF-8")) {
        mg_set_errno(GE_NOENT);
        return NULL;
    }
    return &g_locale_c;
}
static void *g_uselocale(void *loc) { (void)loc; return &g_locale_c; }
static void g_freelocale(void *loc) { (void)loc; }
static void *g_duplocale(void *loc) { (void)loc; return &g_locale_c; }
static char *g_nl_langinfo(int item) { return (char *)(item == 14 ? "UTF-8" : ""); }   /* CODESET */
static size_t g_mb_cur_max(void) { return 4; }

/* ------------------------------------------------------------- odds and ends */

static char *g_basename(const char *path)
{
    static MG_THREAD_LOCAL char buf[512];
    size_t n;
    const char *s;
    if (!path || !*path) return strcpy(buf, ".");
    mg_strlcpy(buf, path, sizeof(buf));
    n = strlen(buf);
    while (n > 1 && buf[n - 1] == '/') buf[--n] = 0;
    s = strrchr(buf, '/');
    return (s && s[1]) ? (char *)s + 1 : buf;
}

static char *g_dirname(const char *path)
{
    static MG_THREAD_LOCAL char buf[512];
    size_t n;
    char *s;
    if (!path || !*path) return strcpy(buf, ".");
    mg_strlcpy(buf, path, sizeof(buf));
    n = strlen(buf);
    while (n > 1 && buf[n - 1] == '/') buf[--n] = 0;
    s = strrchr(buf, '/');
    if (!s) return strcpy(buf, ".");
    while (s > buf && s[-1] == '/') s--;
    if (s == buf) s[1] = 0;
    else *s = 0;
    return buf;
}

/*
 * A file that did not exist, named by a template whose six X's before its last `suffix` characters are replaced, opened to read and write, with O_APPEND, O_CLOEXEC
 * and O_SYNC's bits where asked: mkstemp and its kin. (mkostemp, mkstemps and mkostemps were stubs that answered 0, a descriptor that is somebody's.)
 */
static int mkstemp_of(char *tmpl, int suffix, int flags)
{
    static const char chars[] = "abcdefghijklmnopqrstuvwxyz0123456789";
    size_t n = strlen(tmpl);
    int tries, i, fd;
    if (suffix < 0 || (size_t)suffix > n || n - (size_t)suffix < 6 || strncmp(tmpl + n - (size_t)suffix - 6, "XXXXXX", 6) || (flags & ~(02000 | 02000000 | 04010000))) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    n -= (size_t)suffix;
    for (tries = 0; tries < 100; tries++) {
        u8 r[6];
        mg_random(r, 6);
        for (i = 0; i < 6; i++) tmpl[n - 6 + i] = chars[r[i] % 36];
        fd = mg_guest_open(tmpl, 2 | 0100 | 0200 | flags, 0600);   /* (bionic's mkstemp opens through open: mg_guest_open) */
        if (fd >= 0) return fd;
        if (*mg_errno_ptr() != GE_EXIST) return -1;
    }
    return -1;
}
static int g_mkstemp(char *tmpl) { return mkstemp_of(tmpl, 0, 0); }
static int g_mkostemp(char *tmpl, int flags) { return mkstemp_of(tmpl, 0, flags); }
static int g_mkstemps(char *tmpl, int suffix) { return mkstemp_of(tmpl, suffix, 0); }
static int g_mkostemps(char *tmpl, int suffix, int flags) { return mkstemp_of(tmpl, suffix, flags); }

static char *g_mktemp(char *tmpl)
{
    int fd = g_mkstemp(tmpl);
    if (fd < 0) {
        tmpl[0] = 0;
        return tmpl;
    }
    mg_fd_close(fd);
    return tmpl;
}

/* tmpnam: a name under the temporary directory that no file has, in the caller's buffer (L_tmpnam bytes) or in one of
   its own; no file is made, as bionic's makes none. */
static char *g_tmpnam(char *s)
{
    typedef int (*access_fn)(const char *, int);
    static const char chars[] = "abcdefghijklmnopqrstuvwxyz0123456789";
    static char own[32];
    access_fn access_ = (access_fn)mg_bionic_find("access");
    int tries, i;
    if (!s) s = own;
    for (tries = 0; tries < 100; tries++) {
        u8 r[10];
        char name[11];
        mg_random(r, 10);
        for (i = 0; i < 10; i++) name[i] = chars[r[i] % 36];
        name[10] = 0;
        snprintf(s, 32, "/data/local/tmp/tmp.%s", name);
        if (!access_ || access_(s, 0) != 0) return s;
    }
    return NULL;
}

/*
 * tempnam: a name no file has, in memory of the app's malloc that it frees, as bionic's (OpenBSD's): in TMPDIR where that
 * is set, else in the folder asked for ("." for an empty one), else in /data/local/tmp; the prefix "tmp." when none is
 * given; no file is made. VLC's libvlc.so imports it (issue #28).
 */
static char *g_tempnam(const char *dir, const char *prefix)
{
    typedef int (*access_fn)(const char *, int);
    static const char chars[] = "abcdefghijklmnopqrstuvwxyz0123456789";
    access_fn access_ = (access_fn)mg_bionic_find("access");
    const char *tmp = g_getenv("TMPDIR"), *in = tmp && *tmp ? tmp : dir ? (*dir ? dir : ".") : "/data/local/tmp";
    size_t len = strlen(in), size;
    char *name;
    int tries, i;
    if (!prefix) prefix = "tmp.";
    size = len + strlen(prefix) + 13;
    name = (char *)mg_g_malloc(size);
    if (!name) return NULL;
    for (tries = 0; tries < 100; tries++) {
        u8 r[10];
        char rand_part[11];
        mg_random(r, 10);
        for (i = 0; i < 10; i++) rand_part[i] = chars[r[i] % 36];
        rand_part[10] = 0;
        snprintf(name, size, "%s%s%s%s", in, len && in[len - 1] == '/' ? "" : "/", prefix, rand_part);
        if (!access_ || access_(name, 0) != 0) return name;
    }
    mg_g_free(name);
    mg_set_errno(GE_EXIST);
    return NULL;
}

static char *g_mkdtemp(char *tmpl)
{
    typedef int (*mkdir_fn)(const char *, int);
    typedef int (*unlink_fn)(const char *);
    int fd = g_mkstemp(tmpl);
    if (fd < 0) return NULL;
    mg_fd_close(fd);
    ((unlink_fn)mg_bionic_find("unlink"))(tmpl);
    return ((mkdir_fn)mg_bionic_find("mkdir"))(tmpl, 0700) == 0 ? tmpl : NULL;
}

/* bionic's struct passwd: pw_gecos is a field of its own in 64-bit Android only (pw_passwd's other name in 32-bit). */
typedef struct g_passwd {
    const char *pw_name, *pw_passwd;
    u32 pw_uid, pw_gid;
#if MG_GUEST_LP64
    const char *pw_gecos;
#endif
    const char *pw_dir, *pw_shell;
} g_passwd;

static g_passwd *g_getpwuid(int uid)
{
    static g_passwd pw;
    (void)uid;
    pw.pw_name = "u0_a100";
    pw.pw_passwd = "";
#if MG_GUEST_LP64
    pw.pw_gecos = "";
#endif
    pw.pw_uid = pw.pw_gid = 10100;
    pw.pw_dir = mg_fs_internal_dir();
    pw.pw_shell = "/system/bin/sh";
    return &pw;
}
static g_passwd *g_getpwnam(const char *name) { (void)name; return g_getpwuid(10100); }
/* The reentrant forms: the same one user, written into the caller's own structure. */
static int g_getpwuid_r(int uid, g_passwd *pw, char *buf, size_t n, g_passwd **result)
{
    (void)buf; (void)n;
    *pw = *g_getpwuid(uid);
    *result = pw;
    return 0;
}
static int g_getpwnam_r(const char *name, g_passwd *pw, char *buf, size_t n, g_passwd **result)
{
    (void)name;
    return g_getpwuid_r(10100, pw, buf, n, result);
}
/*
 * The process's argument area, which __progname points into, as bionic's points into argv[0]: writable, as the kernel's
 * copy of the arguments on the main thread's stack is, and named by zygote's setArgv0 as the app's process is (Android's
 * Process.setArgV0: the process's name written over the area). A program may name itself anew by writing there: Clash of
 * Clans' protection writes 11 bytes over __progname in its fork's child, which faulted when __progname was a string of the
 * layer's read-only data. Its size is room for zygote's own command line, as Android's area has. /proc/self/cmdline says
 * what the area holds once the process wrote it itself (mg_bionic_argv0_written).
 */
static char g_argv_area[256] = "app_process";
static char g_argv_said[256] = "app_process";
static const char *g_progname = g_argv_area;
static const char *g_getprogname(void) { return g_progname; }
static void g_setprogname(const char *name) { g_progname = name; }

void mg_bionic_set_argv0(const char *name)
{
    memset(g_argv_area, 0, sizeof(g_argv_area));
    mg_strlcpy(g_argv_area, name, sizeof(g_argv_area));
    memcpy(g_argv_said, g_argv_area, sizeof(g_argv_said));
}

const char *mg_bionic_argv0_written(void)
{
    return memcmp(g_argv_area, g_argv_said, sizeof(g_argv_area)) ? g_argv_area : NULL;
}

/* One group as there is one user, the app's own, under the same name. Any other is not found, which is an answer and not an error. */
typedef struct g_group {
    char *gr_name, *gr_passwd;
    u32 gr_gid;
    char **gr_mem;
} g_group;
static int group_into(bool found, g_group *grp, char *buf, size_t n, g_group **result)
{
    static const char name[] = "u0_a100";
    static char *no_members[1];
    *result = NULL;
    if (!found) return 0;
    if (n < sizeof(name)) return GE_RANGE;
    memcpy(buf, name, sizeof(name));
    grp->gr_name = buf;
    grp->gr_passwd = buf + sizeof(name) - 1;
    grp->gr_gid = 10100;
    grp->gr_mem = no_members;
    *result = grp;
    return 0;
}
static int g_getgrgid_r(u32 gid, g_group *grp, char *buf, size_t n, g_group **result) { return group_into(gid == 10100, grp, buf, n, result); }
static int g_getgrnam_r(const char *name, g_group *grp, char *buf, size_t n, g_group **result)
{
    return group_into(name && !strcmp(name, "u0_a100"), grp, buf, n, result);
}
/* And their older forms, into a structure of the library's own (Jetpack Joyride's libmortargame.so imports them): NULL for any other. */
static g_group *g_getgrgid(u32 gid)
{
    static g_group grp;
    static char buf[32];
    g_group *result = NULL;
    group_into(gid == 10100, &grp, buf, sizeof(buf), &result);
    return result;
}
static g_group *g_getgrnam(const char *name) { return name && !strcmp(name, "u0_a100") ? g_getgrgid(10100) : NULL; }

/* The one user and group cannot be changed for others: setting them to what they are (or leaving them, -1) succeeds, anything else is not permitted. */
static bool own_id(u32 id) { return id == 10100 || id == 0xFFFFFFFFu; }
static int g_set_one_id(u32 id)
{
    if (own_id(id)) return 0;
    mg_set_errno(GE_PERM);
    return -1;
}
static int g_set_two_ids(u32 real, u32 effective)
{
    if (own_id(real) && own_id(effective)) return 0;
    mg_set_errno(GE_PERM);
    return -1;
}
/* initgroups: the user's groups are the one given (bionic's getgrouplist), set as the ids are: its own group, nothing else. */
static int g_initgroups(const char *user, u32 group)
{
    (void)user;
    return g_set_one_id(group);
}
/* One process, a group of its own. */
/* Process groups: the app's process leads its own; a fork's child is in its parent's until it moves (mg_proc.c). */
static int g_getpgid(int pid)
{
    int pgid = mg_proc_pgid(pid == g_getpid() ? 0 : pid);
    if (pgid > 0) return pgid;
    if (pid == 0 || pid == g_getpid()) return g_getpid();
    mg_set_errno(GE_SRCH);
    return -1;
}
static int g_getpgrp(void) { return g_getpgid(0); }
static int g_setpgid(int pid, int pgid)
{
    if (pid < 0 || pgid < 0) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (mg_proc_set_pgid(pid == g_getpid() ? 0 : pid, pgid)) return 0;
    if (pid != 0 && pid != g_getpid()) {
        mg_set_errno(GE_SRCH);
        return -1;
    }
    if (pgid == 0 || pgid == g_getpid()) return 0;
    mg_set_errno(GE_PERM);
    return -1;
}
static int g_setsid(void)
{
    int sid = mg_proc_setsid();
    /* (The app's process, or code of one of its isolated processes, which says its own pid as before.) */
    return sid == 4242 ? g_getpid() : sid;
}

/* Capabilities: an app has none. Version 1 of the call has one set of three words, versions 2 and 3 have two; any other is told which is spoken. */
static int g_capget(u32 *header, u32 *data)
{
    if (!header) {
        mg_set_errno(GE_FAULT);
        return -1;
    }
    if (header[0] == 0x19980330u || header[0] == 0x20071026u || header[0] == 0x20080522u) {
        if (data) memset(data, 0, header[0] == 0x19980330u ? 12 : 24);
        return 0;
    }
    header[0] = 0x20080522u;
    mg_set_errno(GE_INVAL);
    return -1;
}
/*
 * ptrace, bionic's: between the app's processes as Linux has it (mg_proc.c); PEEKTEXT, PEEKDATA and PEEKUSER return the
 * word (the call itself writes it at `data`). A process traces none of its own threads here (EPERM, as before for itself):
 * crash reporters ask so to read the registers of the app's other threads.
 */
static long g_ptrace(int request, int pid, void *addr, void *data)
{
    gulong word = 0;
    long r;
    bool peek = request == 1 || request == 2 || request == 3;
    r = mg_proc_ptrace(request, pid, (mg_addr)addr, peek ? (mg_addr)&word : (mg_addr)data);
    if (r == 0 && peek) return (long)word;
    return r;
}

/* setpgrp(): bionic's is setpgid(0, 0). */
static int g_setpgrp(void) { return g_setpgid(0, 0); }
/*
 * killpg: a signal to a process group, which bionic sends as kill(-group, signal) after refusing a negative group
 * (EINVAL): every process of the app's in it (g_kill), the caller's own named by its number or by 0; a group none is in is
 * ESRCH. Discord's libappmodules.so imports it; Clash of Clans' protection looks it up beside fork.
 */
static int g_killpg(int group, int sig)
{
    if (group < 0 || group == 1) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    return g_kill(group ? -group : 0, sig);
}

/*
 * The page size as data. Bionic exports __page_size and __page_shift on 32-bit devices, for code built with NDKs that read
 * PAGE_SIZE from libc rather than from the header (Android 9 still has them, "for backwards compatibility"); a crash SDK
 * built that way read address 0 for it here and ended the app.
 */
static u32 g_page_size = 4096, g_page_shift = 12;

static int g_capset(u32 *header, const u32 *data)
{
    (void)header; (void)data;
    mg_set_errno(GE_PERM);
    return -1;
}

/* A table of mounted file systems, such as /proc/mounts (mg_libc_io.c, mounts_text), read an entry at a time, as bionic's do it: a line of four words and two numbers. */
typedef struct g_mntent {
    char *fsname, *dir, *type, *opts;
    int freq, passno;
} g_mntent;
static void *g_setmntent(const char *path, const char *mode) { return ((void *(*)(const char *, const char *))mg_bionic_find("fopen"))(path, mode); }
static void *g_getmntent_r(void *file, g_mntent *e, char *buf, int n)
{
    char *(*line)(char *, int, void *) = (char *(*)(char *, int, void *))mg_bionic_find("fgets");
    memset(e, 0, sizeof(*e));
    while (line(buf, n, file)) {
        char *word[6], *p = buf;
        int k = 0;
        while (k < 6) {
            p += strspn(p, " \t\n");
            if (!*p) break;
            word[k++] = p;
            p += strcspn(p, " \t\n");
            if (*p) *p++ = 0;
        }
        if (k < 6 || *word[4] < '0' || *word[4] > '9' || *word[5] < '0' || *word[5] > '9') continue;
        e->fsname = word[0];
        e->dir = word[1];
        e->type = word[2];
        e->opts = word[3];
        e->freq = atoi(word[4]);
        e->passno = atoi(word[5]);
        return e;
    }
    return NULL;
}
static int g_endmntent(void *file)
{
    if (file) ((int (*)(void *))mg_bionic_find("fclose"))(file);
    return 1;
}
static char *g_getlogin(void) { return (char *)"u0_a100"; }

/*
 * system: bionic's spawns /system/bin/sh and waits for it: Megler's own shell, with the app's standard streams (adb/mg_sh.h). For NULL,
 * whether there is one, as bionic says it: 1. With the flag no-shell there is none: -1 with posix_spawn's answer in errno.
 */
static int g_system(const char *cmd)
{
    int (*const dup_)(int) = (int (*)(int))mg_bionic_find("dup");
    char *argv[4];
    int pid, status = -1;
    if (!cmd) return mg_sh_has("/system/bin/sh");
    if (!mg_sh_has("/system/bin/sh")) {
        mg_info("system(\"%.200s\"): no shell to run it (/system/bin/sh is no program here): -1 ENOENT", cmd);
        mg_set_errno(GE_NOENT);
        return -1;
    }
    argv[0] = (char *)"sh";
    argv[1] = (char *)"-c";
    argv[2] = (char *)cmd;
    argv[3] = NULL;
    pid = mg_sh_start(argv, dup_(0), dup_(1), dup_(2), NULL, "system");
    if (pid > 0) mg_sh_wait(pid, false, &status);
    return status;
}

/*
 * getopt, getopt_long and getopt_long_only, and their globals optarg, optind, opterr, optopt and optreset: bionic's, which
 * are OpenBSD's (getopt_long.c), written here to behave as they do. Libraries parse argument vectors of their own with them
 * -- Apple Music's libmediaplatform.so imports getopt_long, which was missing (0.1.0.826: "1 imports are not provided"),
 * and libchrome links the globals.
 *
 * getopt is POSIX's: it stops at the first argument that is not an option. getopt_long and getopt_long_only permute as
 * GNU's do -- the arguments that are not options are moved after the options, optind left on the first of them -- unless
 * the option string begins with '+' or POSIXLY_CORRECT is set; a string that begins with '-' returns each such argument as
 * the option 1, its text in optarg. "--" ends the options. A long option is "--name", "--name=value" or "--name value", or
 * any unambiguous abbreviation of the name; getopt_long_only takes "-name" too, a short option where the name is no long
 * option's. '?' is returned for an unknown option or an ambiguous abbreviation, and for a missing argument too unless the
 * option string begins with ':' (then ':'); opterr, unless the string begins with ':', has the error said (in the log, where
 * a program's stderr goes). optind 0, or optreset set, starts the parse over.
 */
static char *g_optarg;
static i32 g_optind = 1, g_opterr = 1, g_optopt = '?', g_optreset;

typedef struct g_option {
    const char *name;
    int has_arg;                    /* no_argument 0, required_argument 1, optional_argument 2 */
    int *flag;
    int val;
} g_option;

#define GETOPT_PERMUTE 1
#define GETOPT_ALLARGS 2
#define GETOPT_LONGONLY 4

static const char *g_opt_place = "";            /* where in the current argument the parse is */
static int g_opt_nonopt_start = -1, g_opt_nonopt_end = -1;
static int g_opt_posixly = -1;

static void getopt_say(const char *options, const char *fmt, const char *what, int len)
{
    if (!g_opterr || *options == ':') return;
    if (len >= 0) mg_info("%s: %s -- %.*s", g_progname, fmt, len, what);
    else mg_info("%s: %s -- %s", g_progname, fmt, what);
}

/* The block of non-options [start, end) and the options after it, up to opt_end, swapped round in place: cycles of swaps. */
static void getopt_permute(int start, int end, int opt_end, char *const *argv)
{
    int nonopts = end - start, opts = opt_end - end, a = nonopts, b = opts, cycles, len, i, j;
    char **v = (char **)argv;
    while (b) {
        int c = a % b;
        a = b;
        b = c;
    }
    cycles = a;
    len = (opt_end - start) / cycles;
    for (i = 0; i < cycles; i++) {
        int cstart = end + i, pos = cstart;
        for (j = 0; j < len; j++) {
            char *swap;
            if (pos >= end) pos -= nonopts;
            else pos += opts;
            swap = v[pos];
            v[pos] = v[cstart];
            v[cstart] = swap;
        }
    }
}

/* The long option at g_opt_place (past its dashes): its value or 0 (it set its flag), '?' or ':'; -1 for a short one. */
static int getopt_long_option(char *const *argv, const char *options, const g_option *longs, int *index, bool short_too, int flags)
{
    const char *arg = g_opt_place, *equal = strchr(arg, '=');
    size_t len = equal ? (size_t)(equal - arg) : strlen(arg);
    int i, match = -1, bad_arg = *options == ':' ? ':' : '?';
    bool exact = false, ambiguous = false;
    g_optind++;
    if (equal) equal++;
    for (i = 0; longs[i].name; i++) {
        if (strncmp(arg, longs[i].name, len)) continue;
        if (strlen(longs[i].name) == len) {
            match = i;
            exact = true;
            break;
        }
        /* A known short option's letter is not an abbreviation of a long one. */
        if (short_too && len == 1) continue;
        if (match == -1) match = i;
        else if ((flags & GETOPT_LONGONLY) || longs[i].has_arg != longs[match].has_arg || longs[i].flag != longs[match].flag
                 || longs[i].val != longs[match].val)
            ambiguous = true;
    }
    if (!exact && ambiguous) {
        getopt_say(options, "ambiguous option", arg, (int)len);
        g_optopt = 0;
        return '?';
    }
    if (match == -1) {
        if (short_too) {
            g_optind--;
            return -1;
        }
        getopt_say(options, "unknown option", arg, -1);
        g_optopt = 0;
        return '?';
    }
    if (longs[match].has_arg == 0 && equal) {
        getopt_say(options, "option doesn't take an argument", arg, (int)len);
        g_optopt = longs[match].flag ? 0 : longs[match].val;
        return bad_arg;
    }
    if (longs[match].has_arg == 1 || longs[match].has_arg == 2) {
        if (equal) g_optarg = (char *)equal;
        else if (longs[match].has_arg == 1) g_optarg = argv[g_optind++];     /* (the vector's NULL after the last) */
    }
    if (longs[match].has_arg == 1 && !g_optarg) {
        getopt_say(options, "option requires an argument", arg, -1);
        g_optopt = longs[match].flag ? 0 : longs[match].val;
        g_optind--;
        return bad_arg;
    }
    if (index) *index = match;
    if (longs[match].flag) {
        *longs[match].flag = longs[match].val;
        return 0;
    }
    return longs[match].val;
}

static int getopt_internal(int argc, char *const *argv, const char *options, const g_option *longs, int *index, int flags)
{
    const char *oli;
    int optchar, bad_arg;
    bool short_too;
    if (!options) return -1;
    if (g_optind == 0) g_optind = g_optreset = 1;
    if (g_opt_posixly == -1 || g_optreset) g_opt_posixly = g_getenv("POSIXLY_CORRECT") != NULL;
    if (*options == '-') flags |= GETOPT_ALLARGS;
    else if (g_opt_posixly || *options == '+') flags &= ~GETOPT_PERMUTE;
    if (*options == '+' || *options == '-') options++;
    bad_arg = *options == ':' ? ':' : '?';
    g_optarg = NULL;
    if (g_optreset) g_opt_nonopt_start = g_opt_nonopt_end = -1;
    for (;;) {
        if (!g_optreset && *g_opt_place) break;
        g_optreset = 0;
        if (g_optind >= argc) {                     /* the end of the arguments */
            g_opt_place = "";
            if (g_opt_nonopt_end != -1) {
                getopt_permute(g_opt_nonopt_start, g_opt_nonopt_end, g_optind, argv);
                g_optind -= g_opt_nonopt_end - g_opt_nonopt_start;
            } else if (g_opt_nonopt_start != -1) {
                g_optind = g_opt_nonopt_start;     /* the non-options skipped begin there */
            }
            g_opt_nonopt_start = g_opt_nonopt_end = -1;
            return -1;
        }
        g_opt_place = argv[g_optind];
        if (*g_opt_place != '-' || (g_opt_place[1] == '\0' && !strchr(options, '-'))) {
            g_opt_place = "";                       /* not an option */
            if (flags & GETOPT_ALLARGS) {
                g_optarg = argv[g_optind++];
                return 1;
            }
            if (!(flags & GETOPT_PERMUTE)) return -1;
            if (g_opt_nonopt_start == -1) {
                g_opt_nonopt_start = g_optind;
            } else if (g_opt_nonopt_end != -1) {
                getopt_permute(g_opt_nonopt_start, g_opt_nonopt_end, g_optind, argv);
                g_opt_nonopt_start = g_optind - (g_opt_nonopt_end - g_opt_nonopt_start);
                g_opt_nonopt_end = -1;
            }
            g_optind++;
            continue;
        }
        if (g_opt_nonopt_start != -1 && g_opt_nonopt_end == -1) g_opt_nonopt_end = g_optind;
        /* "-" is an option of its own where the string lists it; "--" ends the options. */
        if (g_opt_place[1] != '\0' && *++g_opt_place == '-' && g_opt_place[1] == '\0') {
            g_optind++;
            g_opt_place = "";
            if (g_opt_nonopt_end != -1) {
                getopt_permute(g_opt_nonopt_start, g_opt_nonopt_end, g_optind, argv);
                g_optind -= g_opt_nonopt_end - g_opt_nonopt_start;
            }
            g_opt_nonopt_start = g_opt_nonopt_end = -1;
            return -1;
        }
        break;
    }
    /* A long option: "--name", or "-name" for getopt_long_only (where "-n" may be the short option n too). */
    if (longs && g_opt_place != argv[g_optind] && (*g_opt_place == '-' || (flags & GETOPT_LONGONLY))) {
        short_too = false;
        if (*g_opt_place == '-') g_opt_place++;
        else if (*g_opt_place != ':' && strchr(options, *g_opt_place)) short_too = true;
        optchar = getopt_long_option(argv, options, longs, index, short_too, flags);
        if (optchar != -1) {
            g_opt_place = "";
            return optchar;
        }
    }
    optchar = (unsigned char)*g_opt_place++;
    if (optchar == ':' || (optchar == '-' && *g_opt_place != '\0') || !(oli = strchr(options, optchar))) {
        char letter[2] = { (char)optchar, 0 };
        if (optchar == '-' && *g_opt_place == '\0') return -1;
        if (!*g_opt_place) ++g_optind;
        getopt_say(options, "unknown option", letter, -1);
        g_optopt = optchar;
        return '?';
    }
    if (longs && optchar == 'W' && oli[1] == ';') {   /* "-W name": a long option */
        if (*g_opt_place) {
            /* its name follows at once */
        } else if (++g_optind >= argc) {
            g_opt_place = "";
            getopt_say(options, "option requires an argument", "W", -1);
            g_optopt = optchar;
            return bad_arg;
        } else {
            g_opt_place = argv[g_optind];
        }
        optchar = getopt_long_option(argv, options, longs, index, false, flags);
        g_opt_place = "";
        return optchar;
    }
    if (*++oli != ':') {                            /* no argument */
        if (!*g_opt_place) ++g_optind;
    } else {                                        /* an argument, or an optional one ("x::") */
        g_optarg = NULL;
        if (*g_opt_place) {
            g_optarg = (char *)g_opt_place;
        } else if (oli[1] != ':') {
            if (++g_optind >= argc) {
                char letter[2] = { (char)optchar, 0 };
                g_opt_place = "";
                getopt_say(options, "option requires an argument", letter, -1);
                g_optopt = optchar;
                return bad_arg;
            }
            g_optarg = argv[g_optind];
        }
        g_opt_place = "";
        ++g_optind;
    }
    return optchar;
}

static int g_getopt(int argc, char *const *argv, const char *options) { return getopt_internal(argc, argv, options, NULL, NULL, 0); }
static int g_getopt_long(int argc, char *const *argv, const char *options, const g_option *longs, int *index)
{
    return getopt_internal(argc, argv, options, longs, index, GETOPT_PERMUTE);
}
static int g_getopt_long_only(int argc, char *const *argv, const char *options, const g_option *longs, int *index)
{
    return getopt_internal(argc, argv, options, longs, index, GETOPT_PERMUTE | GETOPT_LONGONLY);
}

/* Linux's struct sysinfo: longs, 64 bytes in 32-bit Android (with 8 of padding at the end) and 112 in 64-bit. */
typedef struct g_sysinfo_buf {
    glong uptime;
    gulong loads[3];
    gulong totalram, freeram, sharedram, bufferram, totalswap, freeswap;
    u16 procs, pad;
    gulong totalhigh, freehigh;
    u32 mem_unit;
#if !MG_GUEST_LP64
    char rest[8];
#endif
} g_sysinfo_buf;

/* A count of bytes as a long of the guest's: 32-bit Android's says 4 GB at most. */
static gulong sysinfo_bytes(u64 n)
{
#if MG_GUEST_LP64
    return (gulong)n;
#else
    return n > 0xFFFFFFFFu ? 0xFFFFFFFFu : (gulong)n;
#endif
}

/* sysinfo: the uptime, the memory the app may use and what is free of it. */
static int g_sysinfo(g_sysinfo_buf *out)
{
    u64 limit = mg_mem_told();
    if (!limit) limit = 2048ull << 20;
    memset(out, 0, sizeof(*out));
    out->uptime = (glong)(mg_time_monotonic_ns() / 1000000000ull);
    out->totalram = sysinfo_bytes(limit);
    out->freeram = sysinfo_bytes(mg_mem_told_free(limit));
    out->procs = 1;
    out->mem_unit = 1;
    return 0;
}

/*
 * syslog: into the log, as bionic's does (to Android's log, with the tag openlog gave). Priorities 0-3 are errors, 4
 * warnings, 5-6 information, 7 debugging. %m is the text of errno, as syslog's format has it.
 */
static char g_syslog_ident[64] = "syslog";
static int g_syslog_mask = 0xFF;

static void g_openlog(const char *ident, int option, int facility)
{
    (void)option;
    (void)facility;
    mg_strlcpy(g_syslog_ident, ident && *ident ? ident : "syslog", sizeof(g_syslog_ident));
}
static void g_closelog(void) { }
static int g_setlogmask(int mask)
{
    int old = g_syslog_mask;
    if (mask) g_syslog_mask = mask;
    return old;
}

static void g_vsyslog(int priority, const char *fmt, va_list ap)
{
    typedef const char *(*strerror_fn)(int);
    char form[512], line[1024];
    const char *p;
    size_t n = 0;
    int level = priority & 7;
    if (!fmt || !(g_syslog_mask & (1 << level))) return;
    /* %m first: the rest is printf's. */
    for (p = fmt; *p && n + 1 < sizeof(form); p++) {
        if (p[0] == '%' && p[1] == '%') {
            if (n + 2 < sizeof(form)) {
                form[n++] = '%';
                form[n++] = '%';
            }
            p++;
        } else if (p[0] == '%' && p[1] == 'm') {
            const char *t = ((strerror_fn)mg_bionic_find("strerror"))(*mg_errno_ptr());
            for (; t && *t && n + 2 < sizeof(form); t++) {
                if (*t == '%') form[n++] = '%';
                form[n++] = *t;
            }
            p++;
        } else {
            form[n++] = *p;
        }
    }
    form[n] = 0;
    mg_guest_vsnprintf(line, sizeof(line), form, ap);
    mg_log(level <= 3 ? MG_LOG_ERROR : level == 4 ? MG_LOG_WARN : level <= 6 ? MG_LOG_INFO : MG_LOG_DEBUG, "%c/%s: %s",
           level <= 3 ? 'E' : level == 4 ? 'W' : level <= 6 ? 'I' : 'D', g_syslog_ident, line);
}

static void g_syslog(int priority, const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    g_vsyslog(priority, fmt, ap);
    va_end(ap);
}

/*
 * process_vm_readv and process_vm_writev: this process's own memory (its pid as it sees it, an isolated process's too), copied
 * between the two lists of pieces (struct iovec: a base and a length); another of the app's processes, a fork's, through
 * mg_proc.c; any other is ESRCH. As Linux's, a piece of the process's that
 * cannot be read (or written) ends the copy there: what was copied before it is the answer, or EFAULT where nothing was.
 * Protection code reads its own process's memory so, as a read that cannot fault: AppGuard (Ark ReCode's) reads each
 * symbol's name of the libraries it looks into with process_vm_readv, by number (376 on 32-bit ARM), and gave up -- abort()
 * -- when the call was not answered. A library's text this layer fills as it is touched is filled first (mg_ld_text_page_in);
 * a page of no mapping is said so where the host says a page's access (Windows), and taken for readable where it does not.
 */
struct g_vm_iovec {
    u8 *base;
    size_t len;
};

/* Whether the process's [p, p + n) can be read (`write`: written) now, as the kernel's copy finds out page by page. */
static bool vm_piece_ok(u8 *p, size_t n, bool write)
{
    u8 *page;
    if (!n) return true;
    if ((mg_addr)p + n < (mg_addr)p) return false;
    if (write) return mg_mmap_writable(p, n);
    if (!mg_ld_text_page_in(p, n)) return false;
    for (page = (u8 *)MG_ALIGN_DOWN((mg_addr)p, (mg_addr)MG_PAGE); page < p + n; page += MG_PAGE) {
        bool committed = true;
        int prot = MG_PROT_R;
        if (mg_mem_page_state(page, &committed, &prot) && (!committed || !(prot & MG_PROT_R))) return false;
    }
    return true;
}

static gssize vm_copy(int pid, const g_vm_iovec *local, gulong nlocal, const g_vm_iovec *remote, gulong nremote, bool read)
{
    gulong li = 0, ri = 0;
    size_t loff = 0, roff = 0;
    gssize done = 0;
    if (pid != g_getpid() && pid != mg_proc_pid()) {
        /* Another of the app's processes (a fork's parent or child): through its handle or its agent (mg_proc.c). */
        return (gssize)mg_proc_vm(pid, (const gulong *)local, nlocal, (const gulong *)remote, nremote, !read);
    }
    if ((nlocal && !local) || (nremote && !remote)) {
        mg_set_errno(GE_FAULT);
        return -1;
    }
    while (li < nlocal && ri < nremote) {
        size_t lleft = local[li].len - loff, rleft = remote[ri].len - roff, n = lleft < rleft ? lleft : rleft;
        u8 *l = local[li].base + loff, *rm = remote[ri].base + roff;
        /* (Each remote piece looked at as it is begun, and the local one likewise: a piece that cannot be ends the copy.) */
        if ((!roff && !vm_piece_ok(remote[ri].base, remote[ri].len, !read)) || (!loff && !vm_piece_ok(local[li].base, local[li].len, read))) {
            if (done) return done;
            mg_set_errno(GE_FAULT);
            return -1;
        }
        if (n) {
            if (read) memcpy(l, rm, n);
            else memcpy(rm, l, n);
            done += (gssize)n;
        }
        loff += n;
        roff += n;
        if (loff == local[li].len) { li++; loff = 0; }
        if (roff == remote[ri].len) { ri++; roff = 0; }
    }
    return done;
}
/* /proc/self/mem (mg_libc_io.c): this process's memory from `at`, into `buf` or out of it, as far as it can be read (or written); -1 where it begins with what cannot. */
i32 mg_own_memory(mg_addr at, void *buf, u32 n, bool write)
{
    u32 done = 0;
    while (done < n) {
        u8 *p = (u8 *)(at + done);
        u32 piece = (u32)(MG_PAGE - ((mg_addr)p & (MG_PAGE - 1)));
        if (piece > n - done) piece = n - done;
        /* (No process has its first pages, whether the host says what a page allows or not.) */
        if ((mg_addr)p < 0x10000 || !vm_piece_ok(p, piece, write)) break;
        if (write) memcpy(p, (const u8 *)buf + done, piece);
        else memcpy((u8 *)buf + done, p, piece);
        done += piece;
    }
    return done || !n ? (i32)done : -1;
}
static gssize g_process_vm_readv(int pid, const g_vm_iovec *local, gulong nl, const g_vm_iovec *remote, gulong nr, gulong flags)
{
    if (flags) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    return vm_copy(pid, local, nl, remote, nr, true);
}
static gssize g_process_vm_writev(int pid, const g_vm_iovec *local, gulong nl, const g_vm_iovec *remote, gulong nr, gulong flags)
{
    if (flags) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    return vm_copy(pid, local, nl, remote, nr, false);
}

void mg_misc_init(void)
{
    mg_random(&g_stack_chk_guard, sizeof(g_stack_chk_guard));
    mg_random(g_at_random, sizeof(g_at_random));
}

#define M(n, f) MG_WRAP(n, f)

const mg_sym mg_tab_misc[] = {
    MG_DATA("optarg", &g_optarg), MG_DATA("optind", &g_optind), MG_DATA("opterr", &g_opterr), MG_DATA("optopt", &g_optopt), M("sysinfo", g_sysinfo),
    MG_DATA("optreset", &g_optreset), M("getopt", g_getopt), M("getopt_long", g_getopt_long), M("getopt_long_only", g_getopt_long_only),
    M("__errno", mg_errno_ptr), MG_DATA("__stack_chk_guard", &g_stack_chk_guard), M("__stack_chk_fail", g_stack_chk_fail),
    M("atexit", g_atexit), M("__cxa_atexit", g_cxa_atexit), M("__cxa_thread_atexit_impl", g_cxa_thread_atexit),
    M("__aeabi_atexit", g_aeabi_atexit), M("__cxa_finalize", g_cxa_finalize), M("exit", g_exit), M("_exit", g__exit), M("_Exit", g__exit),
    M("abort", g_abort), M("__assert", g_assert), M("__assert2", g_assert2), M("__cxa_pure_virtual", g_cxa_pure_virtual),
    M("__cxa_bad_cast", g_cxa_bad_cast), M("__cxa_guard_acquire", g_cxa_guard_acquire), M("__cxa_guard_release", g_cxa_guard_release),
    M("__cxa_guard_abort", g_cxa_guard_abort),
    M("getpid", g_getpid), M("getppid", g_getppid), M("getuid", g_getuid), M("geteuid", g_getuid), M("getgid", g_getuid),
    M("getegid", g_getuid), M("setuid", g_zero), M("setgid", g_zero), M("setresuid", g_zero), M("setresgid", g_zero), M("getresuid", g_getresuid), M("getresgid", g_getresuid),
    M("getdtablesize", g_getdtablesize), M("setgroups", g_zero), M("getgroups", g_getgroups), M("getpgrp", g_getpgrp), M("setsid", g_setsid),
    /* The exec family, all of bionic's, ENOSYS: no program is started here. WhatsApp's libessential.so imports execle, which
       was not provided ("1 imports are not provided: execle", 0.1.0.734): a call of it had the loader's stub, which answers 0,
       and an exec that returns at all says -1 and why. daemon forks first, as bionic's does, and so fails as fork does (VLC's
       libvlc.so imports it, issue #28). */
    M("fork", g_fork), M("vfork", g_vfork), M("_Fork", g_fork), M("daemon", g_daemon), M("execv", g_execv), M("execve", g_execve),
    M("execvp", g_execvp), M("execl", g_execl), M("execlp", g_execlp), M("execle", g_execle), M("execvpe", g_execvpe),
    M("fexecve", g_fexecve), M("wait", g_wait), M("waitpid", g_waitpid), M("wait4", g_wait4), M("waitid", g_waitid), M("system", g_system),
    M("clone", g_clone), M("process_vm_readv", g_process_vm_readv), M("process_vm_writev", g_process_vm_writev),
    M("__libc_init", g_libc_init),
    M("posix_spawn", g_posix_spawn), M("posix_spawnp", g_posix_spawn),
    M("getenv", g_getenv), M("setenv", g_setenv), M("unsetenv", g_unsetenv), M("putenv", g_putenv), M("clearenv", g_clearenv),
    M("secure_getenv", g_getenv), MG_DATA("environ", &g_environ),
    M("sysconf", g_sysconf), M("getpagesize", g_getpagesize), M("__getpagesize", g_getpagesize), M("uname", g_uname),
    M("gethostname", g_gethostname),
    M("__system_property_get", g_property_get), M("__system_property_find", g_property_find),
    M("__system_property_read", g_property_read), M("__system_property_read_callback", g_property_read_callback),
    M("__system_property_set", g_property_set),
    M("__system_property_serial", g_property_serial), M("__system_property_area_serial", g_property_area_serial), M("__system_property_wait", g_property_wait),
    M("__system_property_wait_any", g_property_wait_any), M("__system_property_foreach", g_property_foreach), M("__system_property_find_nth", mg_sysprop_find_nth),
    M("getauxval", g_getauxval), M("prctl", g_prctl), M("unshare", g_unshare), M("cacheflush", g_cacheflush), M("syscall", g_syscall),
    M("openlog", g_openlog), M("closelog", g_closelog), M("setlogmask", g_setlogmask), M("syslog", g_syslog), M("vsyslog", g_vsyslog),
    M("getrlimit", g_getrlimit), M("getrlimit64", g_getrlimit64), M("setrlimit", g_setrlimit), M("setrlimit64", g_setrlimit64),
    M("prlimit", g_prlimit), M("prlimit64", g_prlimit64), M("getrusage", g_getrusage),
    M("getpriority", g_getpriority), M("setpriority", g_setpriority), M("nice", g_nice),
    M("qsort", g_qsort), M("bsearch", g_bsearch),
    M("tsearch", g_tsearch), M("tfind", g_tfind), M("tdelete", g_tdelete), M("twalk", g_twalk), M("tdestroy", g_tdestroy),
    M("lfind", g_lfind), M("lsearch", g_lsearch), M("insque", g_insque), M("remque", g_remque),
    M("rand", g_rand), M("srand", g_srand), M("rand_r", g_rand_r), M("random", g_random), M("srandom", g_srand),
    M("initstate", g_initstate), M("setstate", g_setstate),
    M("srand48", g_srand48), M("lrand48", g_lrand48), M("mrand48", g_mrand48), M("drand48", g_drand48),
    M("erand48", g_erand48), M("nrand48", g_nrand48), M("jrand48", g_jrand48), M("seed48", g_seed48), M("lcong48", g_lcong48),
    M("arc4random", g_arc4random), M("arc4random_uniform", g_arc4random_uniform), M("arc4random_buf", g_arc4random_buf),
    M("getentropy", g_getentropy), M("getrandom", g_getrandom),
    M("sigaction", g_sigaction_fn), M("signal", g_signal), M("bsd_signal", g_signal), M("sysv_signal", g_signal), M("raise", g_raise),
    M("kill", g_kill), M("killpg", g_killpg), M("tgkill", g_tgkill), M("tkill", g_tkill), M("sigqueue", g_sigqueue), M("sigprocmask", g_sigprocmask), M("sigemptyset", g_sigemptyset),
    M("sigfillset", g_sigfillset), M("sigaddset", g_sigaddset), M("sigdelset", g_sigdelset), M("sigismember", g_sigismember),
    M("sigpending", g_sigpending), M("sigsuspend", g_sigsuspend), M("pause", g_pause), M("sigwait", g_sigwait), M("sigaltstack", g_sigaltstack),
    M("__libc_current_sigrtmin", g_sigrtmin), M("__libc_current_sigrtmax", g_sigrtmax),
    M("localeconv", g_localeconv), M("setlocale", g_setlocale), M("newlocale", g_newlocale), M("uselocale", g_uselocale),
    M("freelocale", g_freelocale), M("duplocale", g_duplocale), M("nl_langinfo", g_nl_langinfo), M("nl_langinfo_l", g_nl_langinfo),
    M("__ctype_get_mb_cur_max", g_mb_cur_max),
    M("basename", g_basename), M("__gnu_basename", g_basename), M("dirname", g_dirname), M("mkstemp", g_mkstemp),
    M("mkstemp64", g_mkstemp), M("mkostemp", g_mkostemp), M("mkostemp64", g_mkostemp), M("mkstemps", g_mkstemps), M("mkstemps64", g_mkstemps), M("mkostemps", g_mkostemps),
    M("mkostemps64", g_mkostemps), M("mktemp", g_mktemp), M("mkdtemp", g_mkdtemp), M("tmpnam", g_tmpnam), M("tempnam", g_tempnam),
    M("getpwuid", g_getpwuid), M("getpwnam", g_getpwnam), M("getlogin", g_getlogin),
    M("getpwuid_r", g_getpwuid_r), M("getpwnam_r", g_getpwnam_r), M("getprogname", g_getprogname), M("setprogname", g_setprogname), MG_DATA("__progname", &g_progname),
    M("getgrgid_r", g_getgrgid_r), M("getgrnam_r", g_getgrnam_r), M("getgrgid", g_getgrgid), M("getgrnam", g_getgrnam), M("initgroups", g_initgroups),
    M("seteuid", g_set_one_id), M("setegid", g_set_one_id), M("setreuid", g_set_two_ids), M("setregid", g_set_two_ids),
    M("getpgid", g_getpgid), M("setpgid", g_setpgid), M("capget", g_capget), M("capset", g_capset),
    M("setpgrp", g_setpgrp), M("ptrace", g_ptrace), MG_DATA("__page_size", &g_page_size), MG_DATA("__page_shift", &g_page_shift),
    M("setmntent", g_setmntent), M("getmntent_r", g_getmntent_r), M("endmntent", g_endmntent),
    /* What is done around each fork: pthread_atfork's handlers (mg_proc.c). */
    M("__register_atfork", g_register_atfork),
    MG_END
};

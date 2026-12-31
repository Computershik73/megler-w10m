/*
 * The app's processes: fork, the waits for a child, signals between processes, ptrace, exec.
 *
 * A fork here is a real one: the host copies the process (mg_host_fork: ntdll's RtlCloneUserProcess on Windows, fork(2) on
 * POSIX), and the copy goes on from the call with one thread, its private memory a copy-on-write copy of the parent's and
 * its shared memory the same pages. What Linux's kernel keeps about the processes -- who is whose parent, who has ended
 * with what, who traces whom, who is stopped, which signals wait for whom -- is kept here in a table every process of
 * the app has (mg_shared_alloc: shared memory every copy is handed down), made as the app first forks. Each process in it
 * runs an agent, a thread of the layer's (agent_main), which does for it what the kernel does to a process from outside:
 * it stops the app's threads for a tracer and lets them go, delivers the signals other processes send it, notices a child
 * that ended with no word of its own (a fault, ended from outside), and, where the host cannot reach another process's
 * memory (POSIX: qemu-user has no process_vm_readv, and Yama refuses /proc/<pid>/mem), reads and writes its own memory
 * for its tracer.
 *
 * Pids: the app's process is 4242, as always (getpid); a fork's child gets one of PROC_PID_BASE and up, below the pids of
 * the isolated processes' (megler.Processes, 30000 + a scope) and above the threads' ids most apps reach.
 */
#include "../mg_core.h"
#include "mg_bionic.h"
#include "mg_fd.h"
#include "../adb/mg_sh.h"
#include "../dvm/mg_dvm.h"
#include "../ld/mg_ld.h"

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define PROC_MAX 64
#define PROC_PID_BASE 20000
#define PROC_MAGIC 0x50524F43u     /* "PROC" */

/* Linux's numbers. */
enum { SIG_HUP = 1, SIG_TRAP = 5, SIG_ABRT = 6, SIG_KILL = 9, SIG_SEGV = 11, SIG_CHLD = 17, SIG_CONT = 18, SIG_STOP = 19,
       SIG_TSTP = 20, SIG_TTIN = 21, SIG_TTOU = 22 };
enum { W_NOHANG = 1, W_UNTRACED = 2, W_EXITED = 4, W_CONTINUED = 8, W_NOWAIT = 0x01000000, W_NOTHREAD = 0x20000000,
       W_ALL = 0x40000000, W_CLONE = (int)0x80000000 };
enum { CL_VM = 0x100, CL_FS = 0x200, CL_FILES = 0x400, CL_SIGHAND = 0x800, CL_PTRACE = 0x2000, CL_VFORK = 0x4000,
       CL_PARENT = 0x8000, CL_THREAD = 0x10000, CL_SETTLS = 0x80000, CL_PARENT_SETTID = 0x100000,
       CL_CHILD_CLEARTID = 0x200000, CL_UNTRACED = 0x800000, CL_CHILD_SETTID = 0x1000000 };
enum { PT_TRACEME = 0, PT_PEEKTEXT = 1, PT_PEEKDATA = 2, PT_PEEKUSR = 3, PT_POKETEXT = 4, PT_POKEDATA = 5, PT_POKEUSR = 6,
       PT_CONT = 7, PT_KILL = 8, PT_SINGLESTEP = 9, PT_GETREGS = 12, PT_SETREGS = 13, PT_GETFPREGS = 14, PT_SETFPREGS = 15,
       PT_ATTACH = 16, PT_DETACH = 17, PT_GETVFPREGS = 27, PT_SETVFPREGS = 28, PT_SYSCALL = 24, PT_SETOPTIONS = 0x4200,
       PT_GETEVENTMSG = 0x4201, PT_GETSIGINFO = 0x4202, PT_SETSIGINFO = 0x4203, PT_GETREGSET = 0x4204,
       PT_SETREGSET = 0x4205, PT_SEIZE = 0x4206, PT_INTERRUPT = 0x4207, PT_LISTEN = 0x4208 };
enum { PO_TRACESYSGOOD = 1, PO_TRACEFORK = 2, PO_TRACEVFORK = 4, PO_TRACECLONE = 8, PO_TRACEEXEC = 0x10,
       PO_TRACEVFORKDONE = 0x20, PO_TRACEEXIT = 0x40, PO_EXITKILL = 0x100000 };
enum { PE_FORK = 1, PE_VFORK = 2, PE_CLONE = 3, PE_EXEC = 4, PE_EXIT = 6, PE_STOP = 128 };

enum { P_FREE = 0, P_RUNNING, P_STOPPED, P_ZOMBIE };

/* What the kernel keeps of a process, for every process of the app's to see. */
typedef struct proc {
    volatile i32 pid;
    volatile i32 ppid;
    volatile i32 state;
    volatile i32 status;            /* P_ZOMBIE: its Linux wait status */
    volatile i32 exit_signal;       /* sent to the parent at its end: SIGCHLD, another, or 0 (a __WCLONE child) */
    volatile i32 pgid, sid;
    volatile u32 host_id;           /* the host's pid of it */
    volatile i32 tracer;            /* the pid tracing it, 0: none */
    volatile i32 trace_opts;        /* PTRACE_O_* */
    volatile i32 seized;
    volatile i32 stop_sig;          /* P_STOPPED: the signal it stopped for */
    volatile i32 stop_event;        /* and the ptrace event, which a wait gives in status bits 16 up */
    volatile i32 stop_new;          /* the stop is not yet reported by a wait */
    volatile i32 cont_new;          /* it went on after SIGCONT and that is not yet reported (WCONTINUED) */
    volatile i32 want_stop;         /* a stop asked of it: the signal (its agent makes it) */
    volatile i32 want_event;        /* and its event */
    volatile i32 want_go;           /* to go on from a stop: 1, with go_sig delivered; 2 detached as well */
    volatile i32 go_sig;
    volatile u32 pending[2];        /* signals other processes sent it, bit n-1, not yet delivered */
    volatile i32 dumpable;          /* PR_SET_DUMPABLE */
    volatile i32 ptracer;           /* PR_SET_PTRACER: a pid, -1 any, 0 none */
    volatile i32 pdeathsig;         /* PR_SET_PDEATHSIG */
    volatile i32 agent;             /* its agent runs */
    volatile i64 event_msg;         /* PTRACE_GETEVENTMSG */
    /* A tracer's read or write of its memory that its agent does (where the host cannot): op 1 read, 2 write; 0 when done. */
    volatile i32 mem_op, mem_ok, mem_from;
    volatile u64 mem_at;
    volatile u32 mem_len;
    u8 mem_data[512];
    volatile i32 mem_lock;          /* one tracer's request at a time */
    /* The registers of the thread that stopped (GETREGS), as the guest's ABI lays out its user registers, and its siginfo. */
    volatile i32 regs_ok;
    volatile i32 regs_fault;        /* they are a faulting thread's, which goes on with them as SETREGS leaves them */
    volatile i32 self_stop;         /* a thread of its own made the stop and lets it go (a fault, a traced fork), not the agent */
    volatile i32 regs_set;
    u8 regs[288];
    u8 siginfo[128];
    char comm[16];
    char cmdline[256];
    volatile u32 cmdline_len;
} proc;

typedef struct proc_table {
    u32 magic;
    volatile i32 lock;
    volatile i32 lock_owner;        /* the pid holding it */
    volatile i32 next_pid;
    proc p[PROC_MAX];
    /* The lines the copies log on Windows, which only the first process can write to the app's log: a ring of them. */
    volatile i32 log_lock;
    volatile u32 log_put, log_got;
    char log[65536];
    /* A file of /proc that another process asks of one (its maps, its status): the one it is asked of makes it, as its own. */
    volatile i32 file_lock;
    volatile i32 file_state;        /* 1 asked, 2 made, 3 not to be made */
    volatile i32 file_of, file_from;
    char file_leaf[32];
    volatile u32 file_len;
    char file_text[256 * 1024];
} proc_table;

static proc_table *T;
static int g_self = -1;                 /* this process's slot, -1 till the table is made */
static volatile i32 g_pid = 4242;       /* getpid() of the app's code, not in one of its isolated processes */
static mg_hproc g_kids[PROC_MAX];       /* the handles of this process's children, by slot */
static mg_thread *g_agent;
static mg_gthread *g_agent_g;           /* the agent's own record, if it ever made one */
static volatile i32 g_dumpable;         /* PR_SET_DUMPABLE before the table is there: an app is not dumpable */
static volatile i32 g_ptracer;
static volatile i32 g_pdeathsig;
static mg_lock g_kids_lock = MG_LOCK_INIT;   /* one look at the children at a time (kids_look) */
static mg_lock g_proc_lock = MG_LOCK_INIT;   /* this process's own: making the table, the agent, the atfork list */

/* The app's threads are to stop where they look (mg_signals_check): a stop for a tracer, or SIGSTOP. */
volatile i32 mg_proc_stop_all;
static volatile i32 g_stopped_threads;
/*
 * One stop of the process at a time: taken by whoever makes one (the agent, for a signal or a tracer's request; a thread of
 * the app's, for its fault, or a traced fork, exec or exit), given back as the process goes on. The next waits for that, as
 * Linux tells a tracer of a process's stops one after the other.
 */
static volatile i32 g_stopping;

/* A full barrier: what was written before is seen before what is written after. */
static volatile i32 g_barrier;
#define MG_BARRIER() mg_atomic_add(&g_barrier, 0)

/*
 * Whether the app may read [p, p + n) now: each page there, committed and readable -- as far as the host can say: a host
 * that cannot say a page's state (POSIX's, mg_mem_page_state) has it taken as readable, as mg_core.c's checks do, and an
 * address that is not is then the reader's fault there.
 */
static bool mem_readable(const void *p, size_t n)
{
    mg_addr a = (mg_addr)p & ~(mg_addr)(MG_PAGE - 1), end = (mg_addr)p + n;
    if (!p || end < (mg_addr)p) return false;
    for (; a < end; a += MG_PAGE) {
        bool committed = false;
        int prot = 0;
        if (mg_mem_page_state((const void *)a, &committed, &prot) && (!committed || !(prot & MG_PROT_R))) return false;
    }
    return true;
}

static void wake_agent(int slot) { mg_proc_event_set(2 * slot); }
static void wake_waiters(int slot) { mg_proc_event_set(2 * slot + 1); }

/* ------------------------------------------------------------ the table */

static void table_lock(void)
{
    u64 start = 0;
    int spins = 0;
    for (;;) {
        if (mg_atomic_cas(&T->lock, 0, 1) == 0) {
            T->lock_owner = g_pid;
            return;
        }
        if (++spins < 64) {
            mg_thread_yield();
            continue;
        }
        if (!start) start = mg_time_monotonic_ns();
        /* (A holder that ended while it held it -- killed from outside -- would hold it for good: 2 s is far past any hold.) */
        if (mg_time_monotonic_ns() - start > 2000000000ull) {
            mg_warn("proc: the processes' table was held by process %d for 2 s: taken", (int)T->lock_owner);
            mg_atomic_xchg(&T->lock, 0);
            start = 0;
        }
        mg_sleep_ns(100000ull);
    }
}

static void table_unlock(void)
{
    T->lock_owner = 0;
    mg_atomic_xchg(&T->lock, 0);
}

static int slot_of(int pid)
{
    int i;
    if (!T || pid <= 0) return -1;
    for (i = 0; i < PROC_MAX; i++)
        if (T->p[i].pid == pid && T->p[i].state != P_FREE) return i;
    return -1;
}

static void agent_start(void);

/* The table, made as the app first needs it (its first fork): this process is its first entry. False when not had. */
static bool table_ready(void)
{
    proc_table *t;
    proc *me;
    if (T) return true;
    mg_lock_acquire(&g_proc_lock);
    if (!T) {
        t = (proc_table *)mg_shared_alloc(sizeof(proc_table));
        if (t && mg_proc_events_make(2 * PROC_MAX)) {
            t->magic = PROC_MAGIC;
            t->next_pid = PROC_PID_BASE;
            me = &t->p[0];
            me->pid = g_pid;
            me->ppid = 1;
            me->pgid = me->sid = g_pid;
            me->host_id = mg_host_pid();
            me->dumpable = g_dumpable;
            me->ptracer = g_ptracer;
            me->pdeathsig = g_pdeathsig;
            me->state = P_RUNNING;
            mg_strlcpy(me->comm, mg_gthread_self()->name[0] ? mg_gthread_self()->name : "app", sizeof(me->comm));
            g_self = 0;
            MG_BARRIER();
            T = t;
            mg_info("proc: the app's processes are kept in a table of %d from now on (process %d is host process %u)", PROC_MAX,
                    (int)g_pid, (unsigned)me->host_id);
        } else {
            mg_warn("proc: no memory to share with a copy of the process: fork is refused");
        }
    }
    mg_lock_release(&g_proc_lock);
    if (T) agent_start();
    return T != NULL;
}

int mg_proc_pid(void) { return g_pid; }
int mg_proc_slot(void) { return g_self; }
int mg_proc_ppid(void) { return T && g_self >= 0 ? T->p[g_self].ppid : 1; }

/* A process's group (pid 0: this one's), -1 when it is none of the table's. */
int mg_proc_pgid(int pid)
{
    int s = slot_of(pid ? pid : g_pid);
    return s >= 0 ? T->p[s].pgid : -1;
}

/* setpgid of this process or a child of its own: true when done (pgid 0: the process's own pid). */
bool mg_proc_set_pgid(int pid, int pgid)
{
    int s = slot_of(pid ? pid : g_pid);
    if (s < 0 || (s != g_self && T->p[s].ppid != g_pid)) return false;
    T->p[s].pgid = pgid ? pgid : T->p[s].pid;
    return true;
}

/* setsid: a process that leads no group leads a session and a group of its own; the leader of one stays as it is. */
int mg_proc_setsid(void)
{
    proc *me;
    if (!T || g_self < 0) return g_pid;
    me = &T->p[g_self];
    if (me->pgid != me->pid) me->sid = me->pgid = me->pid;
    return me->sid;
}

int mg_proc_tracer(int pid)
{
    int s = slot_of(pid ? pid : g_pid);
    return s >= 0 ? T->p[s].tracer : 0;
}

/* /proc/<pid>/status's State and the process's name, for a process of the table; false for any other pid. */
bool mg_proc_describe(int pid, char *state, int *ppid, int *tracer, char *comm, size_t comm_size)
{
    int s = slot_of(pid);
    proc *p;
    if (s < 0) return false;
    p = &T->p[s];
    *state = p->state == P_ZOMBIE ? 'Z' : p->state == P_STOPPED ? (p->tracer ? 't' : 'T') : (s == g_self ? 'R' : 'S');
    *ppid = p->ppid;
    *tracer = p->tracer;
    if (comm) mg_strlcpy(comm, p->comm, comm_size);
    return true;
}

/* ------------------------------------------------------------ pthread_atfork */

typedef void (*atfork_fn)(void);
typedef struct atfork {
    atfork_fn prepare, parent, child;
} atfork;
static atfork *g_atfork;
static int g_natfork, g_atfork_cap;

int mg_proc_register_atfork(void *prepare, void *parent, void *child)
{
    mg_lock_acquire(&g_proc_lock);
    if (g_natfork == g_atfork_cap) {
        g_atfork_cap = g_atfork_cap ? g_atfork_cap * 2 : 8;
        g_atfork = (atfork *)mg_realloc(g_atfork, (size_t)g_atfork_cap * sizeof(atfork));
    }
    g_atfork[g_natfork].prepare = (atfork_fn)(mg_addr)prepare;
    g_atfork[g_natfork].parent = (atfork_fn)(mg_addr)parent;
    g_atfork[g_natfork].child = (atfork_fn)(mg_addr)child;
    g_natfork++;
    mg_lock_release(&g_proc_lock);
    return 0;
}

/* bionic's order: the prepare handlers last registered first, the parent's and the child's in the order registered. */
static void atfork_run(int which)
{
    int i, n = g_natfork;
    if (which == 0) {
        for (i = n - 1; i >= 0; i--)
            if (g_atfork[i].prepare) g_atfork[i].prepare();
    } else {
        for (i = 0; i < n; i++) {
            atfork_fn f = which == 1 ? g_atfork[i].parent : g_atfork[i].child;
            if (f) f();
        }
    }
}

/* ------------------------------------------------------------ the locks across a copy */

/*
 * The layer's locks a child is likely to need, held by the forking thread across the copy so that none is held in the
 * child by a thread it does not have (a lock taken by another thread at that moment would be taken for good there): the
 * log's, the threads', the descriptors', the mappings', the libraries', the exit handlers'; and the collector's, so that it
 * stops no thread meanwhile (dvm/mg_dvm_gc.c, g_stop_lock). Taken by trying, all of them or none and again a moment later,
 * so that no order among them has to be known, but for the one that was not to be had, which is waited for and held as the others are tried: of some sixty locks of
 * 300 threads one was always taken (TikTok Lite on a BlackBerry Leap, whose fork gave up after two seconds of it). Let go of in both after. ntdll holds the heaps', the loader's and the PEB's
 * itself across RtlCloneUserProcess on a Windows that has RtlPrepareForProcessCloning.
 */
static mg_lock *g_fork_locks[48];
static int g_nfork_locks;

static void fork_locks_collect(void)
{
    if (g_nfork_locks) return;
    g_nfork_locks = mg_ld_fork_locks(g_fork_locks, 48);
    g_nfork_locks += mg_libc_mem_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
    g_nfork_locks += mg_libc_io_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
    g_nfork_locks += mg_bionic_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
    g_nfork_locks += mg_libc_misc_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
    g_nfork_locks += mg_net_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
    g_nfork_locks += mg_api_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
    g_nfork_locks += mg_dvm_gc_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
    g_fork_locks[g_nfork_locks++] = &g_proc_lock;
    g_fork_locks[g_nfork_locks++] = &g_kids_lock;
    g_nfork_locks += mg_base_fork_locks(g_fork_locks + g_nfork_locks, 48 - g_nfork_locks);
}

static int g_fork_not_had;              /* the lock that was not to be had last (its number in g_fork_locks) */
static int fork_locks_take(void)
{
    const u64 start = mg_time_monotonic_ns();
    int i, first = -1, next;
    fork_locks_collect();
    for (;;) {
        if (first >= 0 && !mg_lock_acquire_by(g_fork_locks[first], start + 2000000000ull)) return -1;
        for (i = 0; i < g_nfork_locks; i++)
            if (i != first && !mg_lock_try(g_fork_locks[i])) break;
        if (i == g_nfork_locks) return i;
        next = i;
        while (i-- > 0) if (i != first) mg_lock_release(g_fork_locks[i]);
        if (first >= 0) mg_lock_release(g_fork_locks[first]);
        g_fork_not_had = first = next;
        if (mg_time_monotonic_ns() - start > 2000000000ull) return -1;
    }
}

static void fork_locks_give(int held)
{
    int i;
    for (i = held - 1; i >= 0; i--) mg_lock_release(g_fork_locks[i]);
}

/* ------------------------------------------------------------ the log of a copy */

/*
 * The table's log, one process at a time. A copy ended (SIGKILL) with the log in its hand never lets go of it, and every
 * other process of the app would wait for it for ever: after a second -- a line takes microseconds -- it is taken over.
 */
static void log_take(void)
{
    u64 start = 0;
    while (mg_atomic_cas(&T->log_lock, 0, 1) != 0) {
        if (!start) start = mg_time_monotonic_ns();
        else if (mg_time_monotonic_ns() - start > 1000000000ull) return;
        mg_thread_yield();
    }
}

/*
 * A copy has none of the shell's threads (and, on Windows, none of its handles): what it logs goes into the table's ring, and
 * the first process's agent writes it to the app's log, each line said as the child's.
 */
static void child_log_sink(int level, const char *line, void *user)
{
    char head[24];
    size_t n = strlen(line), h, i;
    (void)user;
    (void)level;
    if (!T) return;
    h = (size_t)snprintf(head, sizeof(head), "[pid %d] ", (int)g_pid);
    log_take();
    if (T->log_put - T->log_got + h + n + 1 < sizeof(T->log)) {
        for (i = 0; i < h; i++) T->log[(T->log_put++) % sizeof(T->log)] = head[i];
        for (i = 0; i < n; i++) T->log[(T->log_put++) % sizeof(T->log)] = line[i];
        T->log[(T->log_put++) % sizeof(T->log)] = '\n';
    }
    mg_atomic_xchg(&T->log_lock, 0);
    wake_agent(0);
}

static void log_drain(void)
{
    char line[1100];
    size_t n = 0;
    if (!T || g_self != 0 || T->log_put == T->log_got) return;
    log_take();
    while (T->log_got != T->log_put) {
        char c = T->log[(T->log_got++) % sizeof(T->log)];
        if (c == '\n' || n == sizeof(line) - 1) {
            line[n] = 0;
            mg_atomic_xchg(&T->log_lock, 0);
            mg_info("%s", line);
            log_take();
            n = 0;
            if (c != '\n') line[n++] = c;
        } else {
            line[n++] = c;
        }
    }
    mg_atomic_xchg(&T->log_lock, 0);
}

/* ------------------------------------------------------------ fork */

static void proc_stop_self(int sig, int event);

/*
 * fork, vfork (a fork here), and clone without CLONE_VM: a copy of the process, `exit_signal` sent to this one when it
 * ends (SIGCHLD; 0 or another for a __WCLONE child). Returns the child's pid in the parent and 0 in the child, or -1 with
 * errno. `ptid` and `ctid`, where CLONE_PARENT_SETTID and CLONE_CHILD_SETTID ask, get the child's pid.
 */
/*
 * Whether a copy of the process fits into what the app may use. Windows charges a copy its parent's whole private commit at
 * once, written to or not, and an app that goes over its limit is ended by the system (the HP Elite x3: 2 GB in front, 1 GB in
 * the background; Subway Surfers with a copy stood at 1.88): a fork refused is what Linux says with no memory left, and an
 * app has a way for it. A limit below 1 GB is a soft one (host/mg_host.h, mg_mem_available: a Lumia 650 says 390 MB and lets
 * an app use 877 of its 927): there the machine's memory is the bound.
 */
bool mg_proc_copy_fits(u64 limit, u64 physical, u64 usage, u64 commit)
{
    if (!limit || !usage) return true;
    if (limit < (1ull << 30) && physical > limit) limit = physical;
    return usage + commit + (64ull << 20) <= limit;
}

/* A free entry of the table and a pid for it, a child of this process's with its group, session and name; -1: none left. The table's lock held. */
static int slot_new(int ppid, int exit_signal)
{
    proc *me = &T->p[g_self], *c;
    int i, slot = -1, pid;
    for (i = 0; i < PROC_MAX && slot < 0; i++)
        if (T->p[i].state == P_FREE && T->p[i].pid == 0) slot = i;
    if (slot < 0) return -1;
    do {
        pid = T->next_pid++;
        if (T->next_pid >= 29999) T->next_pid = PROC_PID_BASE;
    } while (slot_of(pid) >= 0);
    c = &T->p[slot];
    memset((void *)c, 0, sizeof(*c));
    c->pid = pid;
    c->ppid = ppid;
    c->exit_signal = exit_signal;
    c->pgid = me->pgid;
    c->sid = me->sid;
    c->dumpable = me->dumpable;
    c->state = P_RUNNING;
    memcpy(c->comm, me->comm, sizeof(c->comm));
    memcpy(c->cmdline, me->cmdline, sizeof(c->cmdline));
    c->cmdline_len = me->cmdline_len;
    return slot;
}

int mg_proc_fork(u32 flags, void *ptid, void *ctid, const char *how)
{
    enum { AGAIN = 12 };       /* tries of a copy that did not come to it, a fifth of a second between them */
    int exit_signal = (int)(flags & 0xff), slot, pid, held, r, again = 0;
    mg_hproc child = 0;
    u32 host_id = 0;
    char why[200] = "";
    proc *me, *c;
    mg_log_sink sink;
    void *sink_user;
    bool traced_event, fails;
    u64 t0;
    /* The flag no-fork: no copy is made, ENOSYS as before forks were real (to compare). */
    if (mg_flag("no-fork")) {
        mg_info("%s: refused (ENOSYS): the flag no-fork is set", how);
        mg_set_errno(GE_NOSYS);
        return -1;
    }
    {
        u64 commit = 0, shared = 0, limit = mg_mem_limit(), usage = mg_mem_usage();
        if (!mg_mem_commit_charge(&commit, &shared)) commit = 0;
        if (!mg_proc_copy_fits(limit, mg_mem_physical(), usage, commit)) {
            mg_warn("%s: refused (ENOMEM): the app uses %llu MB of the %llu it may, and a copy would be charged %llu MB more", how,
                    (unsigned long long)(usage >> 20), (unsigned long long)(limit >> 20), (unsigned long long)(commit >> 20));
            mg_set_errno(GE_NOMEM);
            return -1;
        }
    }
    if (!table_ready()) {
        mg_set_errno(GE_AGAIN);
        return -1;
    }
repeat:
    pid = 0;
    /* (The flag fork-fails: the first two tries of each copy come to nothing, for the tests. Read before the locks are taken, its own among them.) */
    fails = again < 2 && mg_flag("fork-fails");
    atfork_run(0);
    table_lock();
    me = &T->p[g_self];
    slot = slot_new((flags & CL_PARENT) ? me->ppid : g_pid, exit_signal);
    if (slot >= 0) {
        c = &T->p[slot];
        pid = c->pid;
        /* Its tracer's, when the tracer asked to follow forks (PTRACE_O_TRACEFORK...): it starts stopped. */
        traced_event = me->tracer && (me->trace_opts & ((flags & CL_VFORK) ? PO_TRACEVFORK : exit_signal == SIG_CHLD ? PO_TRACEFORK : PO_TRACECLONE));
        if (traced_event || (flags & CL_PTRACE && me->tracer)) {
            c->tracer = me->tracer;
            c->trace_opts = me->trace_opts;
            c->want_stop = SIG_STOP;
        }
    }
    table_unlock();
    if (slot < 0) {
        mg_warn("%s: the app has %d processes already: refused (EAGAIN)", how, PROC_MAX);
        atfork_run(1);
        mg_set_errno(GE_AGAIN);
        return -1;
    }
    mg_fd_fork_inherit(true);
    /* (And the files and sections the child fills its libraries' code and its lazy mappings from, as here.) */
    mg_ld_text_fork(true, false);
    mg_mmap_fork_inherit(true);
    mg_fd_fork_pipes(slot);
    /* (With those in this thread's hands the others stand: it goes before them until it has let go.) */
    mg_thread_before_all(true);
    held = fork_locks_take();
    /* (The table's own lock too, last: no other thread of this process holds it in the copy.) */
    table_lock();
    t0 = mg_time_monotonic_ns();
    r = fails ? -2 : mg_host_fork(&child, &host_id, why, sizeof(why));
    t0 = mg_time_monotonic_ns() - t0;
    /* (The parent's to let go of, in the memory the two share: the child's release came later, and took it from whoever had it by then.) */
    if (r != 0) table_unlock();
    if (r == 0) {
        /* The child. Its lines go to the first process, which gives them to the adb daemon's logcat with its own: the tap
           here would take the ring's lock, which another thread of the parent's may have held (the HP Elite x3, 0.1.0.965:
           one child in 79 waited for it at its first line). */
        mg_log_set_tap(NULL);
        if (held > 0) fork_locks_give(held);
        mg_thread_before_all(false);
        g_self = slot;
        g_pid = pid;
        memset(g_kids, 0, sizeof(g_kids));
        g_agent = NULL;
        g_agent_g = NULL;
        g_stopped_threads = 0;
        mg_proc_stop_all = 0;
        g_stopping = 0;
        T->p[slot].host_id = mg_host_pid();
        /* (A shell's sink is the first process's: it may take a lock of the shell's, held by another thread of the parent's as
           the copy was made. With no sink a line goes to the console the copy shares, but on Windows, where it has none.) */
        mg_log_get_sink(&sink, &sink_user);
        if (MG_HOST_WINDOWS || sink) {
            mg_log_set_host_print(false);
            mg_log_set_sink(child_log_sink, NULL);
        }
        mg_bionic_after_fork_child(pid);
        mg_fd_fork_inherit(false);
        mg_ld_text_fork(false, true);
        mg_mmap_fork_inherit(false);
        if (ctid && (flags & CL_CHILD_SETTID)) *(volatile i32 *)ctid = pid;
        mg_info("%s: this is the child, pid %d (host %u), of %d%s%s", how, pid, (unsigned)mg_host_pid(), (int)T->p[slot].ppid,
                why[0] ? "; " : "", why);
        agent_start();
        mg_host_fork_started();
        /* (Stopped at its start for a tracer that follows forks: the agent makes the stop; it waits here till then.) */
        while (T->p[slot].want_stop) {
            if (mg_proc_stop_all) mg_proc_thread_stop(mg_gthread_self());
            mg_sleep_ns(200000ull);
        }
        atfork_run(2);
        return 0;
    }
    if (held > 0) fork_locks_give(held);
    mg_thread_before_all(false);
    if (held < 0) mg_warn("%s: the layer's locks were not all to be had in 2 s: the copy is made without them (number %d of %d, at %p, last)", how, g_fork_not_had, g_nfork_locks, (void *)g_fork_locks[g_fork_not_had]);
    mg_fd_fork_inherit(false);
    mg_ld_text_fork(false, false);
    mg_mmap_fork_inherit(false);
    if (r < 0) {
        mg_fd_pipes_forget(slot);
        table_lock();
        memset((void *)&T->p[slot], 0, sizeof(proc));
        table_unlock();
        atfork_run(1);
        if (r == -2 && again < AGAIN) {
            /* (All that stood for it goes on, and with it what was in its way.) */
            again++;
            why[0] = 0;
            mg_sleep_ns(200000000ull);
            goto repeat;
        }
        mg_warn("%s: no copy of the process: %s (EAGAIN)%s", how, why, again ? ", tried again and again" : "");
        mg_set_errno(GE_AGAIN);
        return -1;
    }
    if (again) mg_info("%s: the copy came at the try %d: the host had refused it for something another thread was closing", how, again + 1);
    g_kids[slot] = child;
    T->p[slot].host_id = host_id;
    if (ptid && (flags & CL_PARENT_SETTID)) *(volatile i32 *)ptid = pid;
    mg_info("%s: process %d made (host process %u) in %llu ms, a copy of %d%s", how, pid, (unsigned)host_id,
            (unsigned long long)(t0 / 1000000ull), (int)g_pid,
            exit_signal == SIG_CHLD ? "" : exit_signal ? ", another signal at its end" : ", no signal at its end (__WCLONE)");
    {
        u64 priv = 0, shared = 0;
        if (mg_mem_commit_charge(&priv, &shared))
            mg_info("%s: this process's commit %llu MB (the child is charged as much at once on Windows)", how, (unsigned long long)(priv >> 20));
    }
    me = &T->p[g_self];
    if (me->tracer && T->p[slot].tracer == me->tracer) {
        me->event_msg = pid;
        proc_stop_self(SIG_TRAP, (flags & CL_VFORK) ? PE_VFORK : exit_signal == SIG_CHLD ? PE_FORK : PE_CLONE);
    }
    atfork_run(1);
    return pid;
}

/* ------------------------------------------------------------ the end of a process */

/* The process ends with `status` (Linux's wait status): what its parent, its tracer and its children are told. */
static void proc_ended(int slot, int status)
{
    proc *p = &T->p[slot];
    int i, parent = slot_of(p->ppid), tracer = p->tracer ? slot_of(p->tracer) : -1;
    if (p->state == P_ZOMBIE || p->state == P_FREE) return;
    /* (Its ends of the pipes it shared with this process are closed: it ended, by itself or not.) */
    mg_fd_pipes_forget(slot);
    p->status = status;
    p->state = P_ZOMBIE;
    p->stop_new = 0;
    for (i = 0; i < PROC_MAX; i++) {
        proc *o = &T->p[i];
        if (o->state == P_FREE || i == slot) continue;
        /* Its children are init's now; one that asked for a signal at its parent's end gets it. */
        if (o->ppid == p->pid) {
            o->ppid = 1;
            if (o->state == P_ZOMBIE) memset((void *)o, 0, sizeof(*o));
            else if (o->pdeathsig) {
                o->pending[(o->pdeathsig - 1) >> 5] |= 1u << ((o->pdeathsig - 1) & 31);
                wake_agent(i);
            }
        }
        /* Its tracees are let go; those that asked for PTRACE_O_EXITKILL end. */
        if (o->tracer == p->pid) {
            o->tracer = 0;
            /* (A stop it asked for and has not had yet would be one nobody lets the tracee go from.) */
            o->want_stop = 0;
            o->want_event = 0;
            if (o->trace_opts & PO_EXITKILL) o->pending[0] |= 1u << (SIG_KILL - 1);
            else if (o->state == P_STOPPED) o->want_go = 2;
            wake_agent(i);
        }
    }
    if (tracer >= 0) wake_waiters(tracer);
    if (parent >= 0 && p->ppid != 1) {
        if (p->exit_signal > 0 && p->exit_signal <= 64) T->p[parent].pending[(p->exit_signal - 1) >> 5] |= 1u << ((p->exit_signal - 1) & 31);
        wake_agent(parent);
        wake_waiters(parent);
    } else {
        /* Nobody to wait for it: gone at once, as init reaps it. */
        memset((void *)p, 0, sizeof(*p));
    }
}

/*
 * The process ends with Linux's wait status `status`: told to the table first. A copy then ends there and then, nothing
 * more of it run (no DLL's end, which in a copy without the shell's threads would wait for them); returns in the app's own
 * process, which ends its own way.
 */
void mg_proc_exit(int status)
{
    if (!T || g_self < 0) return;
    /* A tracer that asked for it (PTRACE_O_TRACEEXIT) sees the process stop before it ends, the status in GETEVENTMSG; not
       at SIGKILL, which the agent makes: it is the one that serves a stopped process. */
    if (T->p[g_self].tracer && (T->p[g_self].trace_opts & PO_TRACEEXIT) && T->p[g_self].state == P_RUNNING &&
        mg_gthread_self() != g_agent_g) {
        T->p[g_self].event_msg = status;
        proc_stop_self(SIG_TRAP, PE_EXIT);
    }
    table_lock();
    proc_ended(g_self, status);
    table_unlock();
    if (g_self > 0) {
        log_drain();
        mg_host_exit_now(status);
    }
}

/* ------------------------------------------------------------ a vfork's child in its parent's thread */

#if MG_ARCH_ARM32
/*
 * vfork by its number: the child's part run by the thread that made it, in this very process, till it runs a program or ends.
 *
 * A vfork's child has its parent's memory, and the thread that made it waits for it: all it has of its own is what the kernel keeps of a process -- its descriptors,
 * its number, its end. Here it was a copy of the process, as fork's is: every private page counted twice, every thread stopped meanwhile. TikTok's libmetasec_ov.so
 * runs a command so once a second or two for an app's first minutes (a popen of its own: vfork, close, dup2, close, execve("/system/bin/sh"), _exit(127)) --
 * each time 170 to 500 ms with the whole app stopped on a BlackBerry Leap, and 270 MB of its memory, till the system ended the app for want of memory (2026-12-27).
 *
 * So the system call answers 0 and the thread goes on as the child. What it does with descriptors is kept beside the process's (the numbers that are something else
 * to it, or nothing), whose own stay as they are. execve of a program that is not here is ENOENT, as ever; of Android's shell or a command of it, it is that
 * command, on a thread of its own with the child's descriptors (adb/mg_sh.h). At its end, or then, the thread is back at its vfork, with the
 * registers it had there and the child's number, the memory as the child left it, as Linux has it; and the child is a zombie till it is waited for. Whatever else
 * the child asks of the system, a program that can be run before all, has the copy made then and there: it goes on with its descriptors as kept, and the parent is
 * back at its vfork.
 *
 * For a system call by its number alone (mg_core.c: at a patched svc's trap the thread's registers are all to be had), of a library that has no exec, _exit or dup2
 * from libc: one that has them calls them in the child's part, and has the copy at once. The flag vfork-copies has it for every one.
 */
enum { VC_FDS = 96, VC_DUPFD = 0, VC_GETFD = 1, VC_SETFD = 2, VC_DUPFD_CLOEXEC = 1030, VC_O_CLOEXEC = 02000000 };
typedef struct vfork_child {
    u32 regs[16], cpsr;                     /* as at the vfork: where the parent goes on, */
    mg_addr back;                           /* and at what address */
    bool ours;                              /* what is called of libc's now the layer calls, not the child */
    int n;
    struct { int fd, is; bool cloexec; } d[VC_FDS];     /* its descriptor `fd` is the parent's `is`; -1: closed */
} vfork_child;

volatile i32 mg_vfork_children;
static volatile i32 g_vforks_in_place;

typedef int (*vc_fcntl_fn)(int, int, uintptr_t);
typedef int (*vc_dup3_fn)(int, int, int);
typedef int (*vc_close_fn)(int);
typedef long (*vc_write_fn)(int, const void *, size_t);
static int vc_fcntl(int fd, int cmd, int arg) { return ((vc_fcntl_fn)mg_bionic_find("fcntl"))(fd, cmd, (uintptr_t)arg); }

/* The parent's descriptor that the child has as `fd`, -1 for none. */
static int vc_is(const vfork_child *v, int fd)
{
    int i;
    for (i = 0; i < v->n; i++) if (v->d[i].fd == fd) return v->d[i].is;
    return fd >= 0 && vc_fcntl(fd, VC_GETFD, 0) >= 0 ? fd : -1;
}

static bool vc_set(vfork_child *v, int fd, int is, bool cloexec)
{
    int i;
    for (i = 0; i < v->n && v->d[i].fd != fd; i++) {}
    if (i == VC_FDS) return false;
    if (i == v->n) v->n++;
    v->d[i].fd = fd;
    v->d[i].is = is;
    v->d[i].cloexec = cloexec;
    return true;
}

static bool vfork_begin(mg_gthread *g, u32 *regs, const u32 *cpsr, mg_addr pc, mg_addr back)
{
    static const char *const own[] = { "_exit", "_Exit", "execve", "execv", "execvp", "execvpe", "execl", "execlp", "execle", "dup2", "dup3", NULL };
    static int copies = -1;
    mg_lib *lib = mg_ld_lib_of((const void *)pc);
    vfork_child *v;
    if (copies < 0) copies = mg_flag("vfork-copies") || mg_flag("no-fork") ? 1 : 0;
    if (copies || !lib || mg_ld_lib_imports_any(lib, own) || mg_bionic_has_arm64_process_host() || !table_ready() || T->p[g_self].tracer) return false;
    v = (vfork_child *)calloc(1, sizeof(*v));
    if (!v) return false;
    memcpy(v->regs, regs, sizeof(v->regs));
    if (cpsr) v->cpsr = *cpsr;
    v->back = back;
    g->vfork_child = v;
    mg_atomic_add(&mg_vfork_children, 1);
    regs[0] = 0;
    return true;
}

static void vfork_over(mg_gthread *g)
{
    free(g->vfork_child);
    g->vfork_child = NULL;
    mg_atomic_add(&mg_vfork_children, -1);
}

/* The thread's registers as at its vfork, with what that answers; the address it goes on at. */
static mg_addr vfork_back(mg_gthread *g, u32 *regs, u32 *cpsr, int answer)
{
    vfork_child *v = (vfork_child *)g->vfork_child;
    const mg_addr back = v->back;
    memcpy(regs, v->regs, sizeof(v->regs));
    if (cpsr) *cpsr = v->cpsr;
    regs[0] = (u32)answer;
    vfork_over(g);
    return back;
}

/* The child a process of its own after all, its descriptors as it left them: 0 there, in the parent its pid or -errno. */
static int vfork_copy(mg_gthread *g)
{
    vfork_child *v = (vfork_child *)g->vfork_child;
    int by[VC_FDS], pid, i;
    v->ours = true;
    pid = mg_proc_fork(SIG_CHLD | CL_VFORK, NULL, NULL, "vfork");
    if (pid) return pid < 0 ? -*mg_errno_ptr() : pid;
    /* (What is another's now is put by first: a number may be both.) */
    for (i = 0; i < v->n; i++) by[i] = v->d[i].is >= 0 && v->d[i].is != v->d[i].fd ? vc_fcntl(v->d[i].is, VC_DUPFD, 256) : -1;
    for (i = 0; i < v->n; i++) if (v->d[i].is < 0) ((vc_close_fn)mg_bionic_find("close"))(v->d[i].fd);
    for (i = 0; i < v->n; i++) {
        if (by[i] >= 0) {
            ((vc_dup3_fn)mg_bionic_find("dup3"))(by[i], v->d[i].fd, v->d[i].cloexec ? VC_O_CLOEXEC : 0);
            ((vc_close_fn)mg_bionic_find("close"))(by[i]);
        } else if (v->d[i].is == v->d[i].fd) {
            vc_fcntl(v->d[i].fd, VC_SETFD, v->d[i].cloexec ? 1 : 0);
        }
    }
    vfork_over(g);
    mg_atomic_xchg(&mg_vfork_children, 0);      /* (the copy has this one thread) */
    return 0;
}

/* The child's end, no process made of it: a zombie of the table's, the pid the vfork answers; -errno where the table is full. */
static int vfork_ended(int status)
{
    int slot, pid = -GE_AGAIN;
    table_lock();
    slot = slot_new(g_pid, SIG_CHLD);
    if (slot >= 0) {
        pid = T->p[slot].pid;
        proc_ended(slot, (status & 0xff) << 8);
    }
    table_unlock();
    if (mg_atomic_add(&g_vforks_in_place, 1) == 1)
        mg_info("vfork: its child's part was run in the thread that made it, and no copy of the process made: it ended with %d (said once)", status & 0xff);
    return pid;
}

/*
 * A system call by number at its trap (mg_core.c), its registers in `regs`, the svc at `pc`, *target where the thread goes on after it: a vfork, or a call of a
 * thread that runs a vfork's child. True where it is answered here, with regs, *cpsr and *target as the thread is to go on; false for the call to be made as any.
 */
bool mg_proc_vfork_svc(u32 *regs, u32 *cpsr, mg_addr pc, mg_addr *target)
{
    mg_gthread *g = mg_gthread_self();
    vfork_child *v = (vfork_child *)g->vfork_child;
    int *err = mg_errno_ptr();
    const int saved = *err, a = (int)regs[0], b = (int)regs[1];
    int r = 0, is, fd;
    if (!v) return regs[7] == 190 && vfork_begin(g, regs, cpsr, pc, *target);
    v->ours = true;
    switch (regs[7]) {
    case 1:                                                         /* exit, exit_group */
    case 248:
        *target = vfork_back(g, regs, cpsr, vfork_ended(a));
        *err = saved;
        return true;
    case 6:                                                         /* close */
        if (vc_is(v, a) < 0) r = -GE_BADF;
        else if (!vc_set(v, a, -1, false)) goto copy;
        break;
    case 63:                                                        /* dup2, dup3 */
    case 358:
        is = vc_is(v, a);
        if (is < 0 || b < 0) r = -GE_BADF;
        else if (a == b) r = regs[7] == 63 ? b : -GE_INVAL;
        else if (!vc_set(v, b, is, regs[7] == 358 && (regs[2] & VC_O_CLOEXEC))) goto copy;
        else r = b;
        break;
    case 41:                                                        /* dup, fcntl */
    case 55:
    case 221:
        is = vc_is(v, a);
        if (is < 0) {
            r = -GE_BADF;
        } else if (regs[7] == 41 || b == VC_DUPFD || b == VC_DUPFD_CLOEXEC) {
            for (fd = regs[7] == 41 ? 0 : (int)regs[2]; vc_is(v, fd) >= 0; fd++) {}
            if (!vc_set(v, fd, is, regs[7] != 41 && b == VC_DUPFD_CLOEXEC)) goto copy;
            r = fd;
        } else if (b == VC_GETFD || b == VC_SETFD) {
            int i;
            for (i = 0; i < v->n && v->d[i].fd != a; i++) {}
            if (b == VC_GETFD) r = i < v->n ? v->d[i].cloexec : vc_fcntl(a, VC_GETFD, 0);
            else if (!vc_set(v, a, is, (regs[2] & 1) != 0)) goto copy;
        } else {
            goto copy;
        }
        break;
    case 4:                                                         /* write */
        is = vc_is(v, a);
        r = is < 0 ? -GE_BADF : (int)((vc_write_fn)mg_bionic_find("write"))(is, (const void *)(mg_addr)regs[1], (size_t)regs[2]);
        if (is >= 0 && r < 0) r = -*err;
        break;
    case 11:                                                        /* execve */
        /* Android's shell or a command of it: on a thread of its own, with the child's descriptors and a pid that is the child's from here on (mg_sh.h). */
        if (mg_sh_has((const char *)(mg_addr)regs[0])) {
            int end[3], i;
            for (i = 0; i < 3; i++) end[i] = (is = vc_is(v, i)) < 0 ? -1 : vc_fcntl(is, VC_DUPFD_CLOEXEC, 3);
            r = mg_sh_start((char *const *)(mg_addr)regs[1], end[0], end[1], end[2], NULL, "vfork");
            if (r < 0) {
                r = -*err;
                break;
            }
            *target = vfork_back(g, regs, cpsr, r);
            *err = saved;
            return true;
        }
        r = -mg_proc_exec_check((const char *)(mg_addr)regs[0], "execve");
        if (!r) goto copy;
        break;
    default:
    copy:
        r = vfork_copy(g);
        *err = saved;
        if (!r) return false;
        *target = vfork_back(g, regs, cpsr, r);
        return true;
    }
    v->ours = false;
    *err = saved;
    regs[0] = (u32)r;
    return true;
}

/*
 * A function of libc's that asks something of the system, called in such a child's part (MG_VFORK_CALL, mg_bionic.h): the copy is made, and the call goes on there.
 * The parent, which is in the middle of the function, goes back to its vfork from a fault of its own (mg_core.c): the handler has the thread's registers to set.
 */
#define VFORK_BACK 0x00000E4Cu              /* (in the page at 0, which nothing is ever in) */
void mg_proc_vfork_call(void)
{
    mg_gthread *g = mg_gthread_self();
    int r;
    if (!g->vfork_child || ((vfork_child *)g->vfork_child)->ours) return;
    r = vfork_copy(g);
    if (!r) return;
    ((vfork_child *)g->vfork_child)->regs[0] = (u32)r;
    for (;;) (void)*(volatile u32 *)(mg_addr)VFORK_BACK;
}

bool mg_proc_vfork_fault(mg_fault *f)
{
    mg_gthread *g;
    if (f->address != VFORK_BACK || !f->regs) return false;
    g = mg_gthread_self();
    if (!g->vfork_child) return false;
    mg_fault_resume_at(f, vfork_back(g, f->regs, f->cpsr, (int)((vfork_child *)g->vfork_child)->regs[0]));
    return true;
}
#endif

/* ------------------------------------------------------------ waits */

static bool wait_selects(const proc *p, int sel)
{
    if (sel > 0) return p->pid == sel;
    if (sel == -1) return true;
    if (sel == 0) return p->pgid == T->p[g_self].pgid;
    return p->pgid == -sel;
}

/* A child of this process's that ended with no word of its own (a fault, ended from outside): told now. */

static void kids_look(void)
{
    int i, st;
    /* (One look at a time: on POSIX a look reaps the host's child, and the next would find it gone, and take that for an
       end with nothing said.) */
    mg_lock_acquire(&g_kids_lock);
    for (i = 0; i < PROC_MAX; i++) {
        if (!g_kids[i] || T->p[i].state == P_FREE || T->p[i].state == P_ZOMBIE) continue;
        if (mg_hproc_ended(g_kids[i], 0, &st)) {
            table_lock();
            if (T->p[i].state != P_ZOMBIE && T->p[i].state != P_FREE) {
                mg_info("proc: process %d ended without a word of its own: %s %d", (int)T->p[i].pid,
                        (st & 0x7f) ? "signal" : "exit", (st & 0x7f) ? st & 0x7f : (st >> 8) & 0xff);
                proc_ended(i, st);
            }
            table_unlock();
        }
    }
    mg_lock_release(&g_kids_lock);
}

/*
 * wait4, waitpid and waitid: `sel` as waitpid takes it, Linux's options. Returns the pid with *status (and *si, for
 * waitid: signo, code, pid, status), 0 for WNOHANG with nothing to say, -1 with errno (ECHILD: no such child or tracee).
 */
int mg_proc_wait(int sel, int options, int *status, int *si_code)
{
    /* (A command of Megler's own shell, which runs in this process under a pid of its own: mg_sh.h.) */
    if (sel > 0 && (options & W_EXITED)) {
        int st = 0;
        const int pid = mg_sh_wait(sel, (options & W_NOHANG) != 0, &st);
        if (pid >= 0) {
            if (pid && status) *status = st;
            if (pid && si_code) *si_code = (st & 0x7f) ? 2 : 1;
            return pid;
        }
    }
    for (;;) {
        u32 seq;
        int i, any = 0, result = 0, st = 0, code = 0;
        mg_hproc to_close = 0;
        if (!T || g_self < 0) {
            mg_set_errno(GE_CHILD);
            return -1;
        }
        seq = mg_proc_event_seq(2 * g_self + 1);
        kids_look();
        table_lock();
        for (i = 0; i < PROC_MAX && !result; i++) {
            proc *p = &T->p[i];
            bool mine, traced;
            if (p->state == P_FREE || i == g_self) continue;
            mine = p->ppid == g_pid;
            traced = p->tracer == g_pid;
            if (!(mine || traced) || !wait_selects(p, sel)) continue;
            /* A child that sends no SIGCHLD is a __WCLONE child, waited for only with __WCLONE or __WALL; a tracee always. */
            if (!traced && !(options & W_ALL) && ((options & W_CLONE) != 0) != (p->exit_signal != SIG_CHLD)) continue;
            any = 1;
            if (p->state == P_ZOMBIE && (options & W_EXITED)) {
                result = p->pid;
                st = p->status;
                code = (st & 0x7f) ? ((st & 0x80) ? 3 : 2) : 1;      /* CLD_DUMPED, CLD_KILLED, CLD_EXITED */
                if (!(options & W_NOWAIT)) {
                    if (traced && !mine) {
                        /* (The tracer hears of the end first; the parent after it.) */
                        p->tracer = 0;
                        if (slot_of(p->ppid) >= 0) wake_waiters(slot_of(p->ppid));
                    } else {
                        to_close = g_kids[i];
                        g_kids[i] = 0;
                        memset((void *)p, 0, sizeof(*p));
                    }
                }
            } else if (p->state == P_STOPPED && p->stop_new && ((options & W_UNTRACED) || traced)) {
                result = p->pid;
                st = (p->stop_sig << 8) | 0x7f | (p->stop_event << 16);
                code = traced ? 4 : 5;                                  /* CLD_TRAPPED, CLD_STOPPED */
                if (!(options & W_NOWAIT)) p->stop_new = 0;
            } else if (p->cont_new && (options & W_CONTINUED)) {
                result = p->pid;
                st = 0xffff;
                code = 6;                                               /* CLD_CONTINUED */
                if (!(options & W_NOWAIT)) p->cont_new = 0;
            }
        }
        table_unlock();
        if (to_close) mg_hproc_close(to_close);
        if (result) {
            if (status) *status = st;
            if (si_code) *si_code = code;
            return result;
        }
        if (!any) {
            mg_set_errno(GE_CHILD);
            return -1;
        }
        if (options & W_NOHANG) return 0;
        {
            /* (A wait of the layer's: a stop of the process finds the thread stopped here, as the kernel's would.) */
            mg_gthread *t = mg_gthread_self();
            if (mg_signals_ready(t)) mg_signals_check();
            mg_atomic_xchg(&t->waiting, 1);
            mg_proc_event_wait(2 * g_self + 1, seq, 20000000ull);
            mg_atomic_xchg(&t->waiting, 0);
        }
    }
}

/* ------------------------------------------------------------ signals between processes */

static mg_hproc handle_of(int slot, bool *opened)
{
    *opened = false;
    if (slot < 0) return 0;
    if (g_kids[slot]) return g_kids[slot];
    if (g_self >= 0 && T->p[g_self].ppid == T->p[slot].pid && mg_host_parent()) return mg_host_parent();
    *opened = true;
    return mg_hproc_open(T->p[slot].host_id);
}

/*
 * kill(pid, sig) of another process of the app's: 1 sent (or nothing to send: a zombie, sig 0), 0 when `pid` is none of
 * the table's (the caller goes on as before), -1 with errno.
 */
int mg_proc_kill(int pid, int sig)
{
    int s;
    proc *p;
    if (sig >= 0 && sig <= 64 && mg_sh_kill(pid, sig)) return 1;
    if (!T || pid == g_pid) return 0;
    if (sig < 0 || sig > 64) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    table_lock();
    s = slot_of(pid);
    if (s < 0) {
        table_unlock();
        return 0;
    }
    p = &T->p[s];
    if (sig == 0 || p->state == P_ZOMBIE) {
        table_unlock();
        return 1;
    }
    if (sig == SIG_KILL) {
        bool opened;
        mg_hproc h;
        u32 host = p->host_id;
        proc_ended(s, SIG_KILL);
        table_unlock();
        h = handle_of(s, &opened);
        if (!h || !mg_hproc_kill(h, SIG_KILL)) mg_warn("proc: SIGKILL for process %d (host %u) could not be done by the host", pid, (unsigned)host);
        if (opened && h) mg_hproc_close(h);
        mg_trace("kill(%d, SIGKILL)", pid);
        return 1;
    }
    p->pending[(sig - 1) >> 5] |= 1u << ((sig - 1) & 31);
    table_unlock();
    wake_agent(s);
    mg_trace("kill(%d, %d): sent to another process", pid, sig);
    return 1;
}

/*
 * kill of a group (kill(0, sig), kill(-pgid, sig), killpg) or of every process (kill(-1, sig): all but the caller): the
 * signal to each of the app's other processes in it; *self whether the caller is in it. The number of other processes
 * signalled; 0 with *self false is ESRCH for the caller.
 */
int mg_proc_kill_group(int pgid, int sig, bool *self)
{
    int i, n = 0, pids[PROC_MAX];
    *self = false;
    if (!T) {
        /* No fork yet: the one process, its own group (its pid). */
        *self = pgid == -1 ? false : (pgid == 0 || pgid == g_pid);
        return 0;
    }
    if (pgid == 0) pgid = g_self >= 0 ? T->p[g_self].pgid : g_pid;
    table_lock();
    for (i = 0; i < PROC_MAX; i++) {
        proc *p = &T->p[i];
        if (p->state == P_FREE || p->state == P_ZOMBIE || (pgid != -1 && p->pgid != pgid)) continue;
        if (i == g_self) {
            if (pgid != -1) *self = true;
            continue;
        }
        pids[n++] = p->pid;
    }
    table_unlock();
    for (i = 0; i < n; i++) mg_proc_kill(pids[i], sig);
    return n;
}

/*
 * A signal a traced process sends itself (raise, kill of its own pid): a signal-delivery stop for its tracer first, as
 * every signal of a traced process's is; delivered when the tracer passes it on with CONT. True when it is so (the caller
 * delivers nothing itself); false for a process no one traces.
 */
bool mg_proc_raise_traced(int sig)
{
    proc *p;
    const u32 bit = 1u << ((sig - 1) & 31);
    if (!T || g_self < 0 || sig <= 0 || sig > 64 || sig == SIG_KILL) return false;
    p = &T->p[g_self];
    if (!p->tracer) return false;
    table_lock();
    p->pending[(sig - 1) >> 5] |= bit;
    table_unlock();
    wake_agent(g_self);
    /* (It stops here, at its look, once its agent has made the stop; for one under way already, first.) */
    {
        u64 until = mg_time_monotonic_ns() + 200000000ull;
        mg_gthread *t = mg_gthread_self();
        while (((p->pending[(sig - 1) >> 5] & bit) || (g_stopping && !mg_proc_stop_all)) && mg_time_monotonic_ns() < until) {
            if (mg_signals_ready(t)) mg_signals_check();
            mg_sleep_ns(200000ull);
        }
        if (mg_signals_ready(t)) mg_signals_check();
    }
    return true;
}

/* ------------------------------------------------------------ stops */

static void stop_kick_one(mg_gthread *t, void *user)
{
    (void)user;
    if (t == g_agent_g || t->exited) return;
    mg_signals_kick(t);
}

/* A guest thread at its look (mg_signals_check) while the app's threads are to stop: it waits there until they go on. */
static void fault_to_user(const mg_fault *f, mg_addr *out);

void mg_proc_thread_stop(mg_gthread *t)
{
    if (t == g_agent_g || t->proc_stopped) return;
    /* The process's first thread, stopped in the middle of its code: its registers as they were there, for GETREGS. */
    if (T && g_self >= 0 && t == mg_gthread_of_tid_or_first(g_pid)) {
        mg_addr r[MG_REG_COUNT];
        u32 flags = 0;
        mg_fault f;
        if (mg_thread_interrupted_regs(r, &flags)) {
            memset(&f, 0, sizeof(f));
            f.regs = r;
            f.cpsr = &flags;
            fault_to_user(&f, (mg_addr *)T->p[g_self].regs);
            T->p[g_self].regs_ok = 2;
        }
    }
    /* (Looked at once more when it says it goes on: a stop that began while it still said it was stopped told it nothing.) */
    do {
        mg_atomic_xchg(&t->proc_stopped, 1);
        mg_atomic_add(&g_stopped_threads, 1);
        while (mg_proc_stop_all) mg_futex_wait(&mg_proc_stop_all, 1, 50000000ull);
        mg_atomic_add(&g_stopped_threads, -1);
        mg_atomic_xchg(&t->proc_stopped, 0);
    } while (mg_proc_stop_all);
}

static bool stop_take(void) { return mg_atomic_cas(&g_stopping, 0, 1) == 0; }
static void stop_give(void) { mg_atomic_xchg(&g_stopping, 0); }

/* The same for a thread of the app's, which stops for the others' stops meanwhile. */
static void stop_take_here(void)
{
    mg_gthread *t = mg_gthread_self();
    while (!stop_take()) {
        if (mg_proc_stop_all) mg_proc_thread_stop(t);
        mg_sleep_ns(200000ull);
    }
}

typedef struct running_count {
    int n;
    mg_gthread *me;
} running_count;

static void count_running(mg_gthread *t, void *user)
{
    running_count *c = (running_count *)user;
    if (t == g_agent_g || t == c->me || t->exited || t->waiting || t->parked || t->proc_stopped || !t->sig_thread) return;
    c->n++;
}

/* The registers of the thread a stop is said of, laid out as the guest ABI's user registers (GETREGS), as far as had. */
static void stop_regs(proc *p)
{
    mg_gthread *main = mg_gthread_of_tid_or_first(p->pid);
    mg_thread_regs r;
    mg_addr *out = (mg_addr *)p->regs;
    memset(p->regs, 0, sizeof(p->regs));
    p->regs_ok = 0;
    if (!main || !main->sig_thread || main->sig_thread == mg_thread_current() || !mg_thread_suspend(main->sig_thread, &r)) return;
    mg_thread_resume(main->sig_thread);
#if MG_ARCH_ARM32
    {   int i;
        for (i = 0; i < 13; i++) out[i] = i < r.n_was ? r.was[i] : r.r[i];
        out[13] = r.sp; out[14] = r.r[13]; out[15] = r.pc; out[16] = r.flags; out[17] = out[0]; }
#elif MG_ARCH_ARM64
    {   int i;
        for (i = 0; i < 31; i++) out[i] = i < r.n_was ? r.was[i] : r.r[i];
        out[31] = r.sp; out[32] = r.pc; out[33] = r.flags; }
#elif MG_ARCH_X86_64
    {   /* user_regs_struct: r15 r14 r13 r12 rbp rbx r11 r10 r9 r8 rax rcx rdx rsi rdi orig_rax rip cs eflags rsp ss ... */
        static const signed char from[] = { 14, 13, 12, 11, 4, 3, 10, 9, 8, 7, 0, 1, 2, 5, 6, -1 };
        int i;
        for (i = 0; i < 16; i++) out[i] = from[i] < 0 ? 0 : (from[i] < r.n_was ? r.was[from[i]] : r.r[from[i]]);
        out[16] = r.pc; out[17] = 0x33; out[18] = r.flags; out[19] = r.sp; out[20] = 0x2b; }
#elif MG_ARCH_X86
    {   /* ebx ecx edx esi edi ebp eax ds es fs gs orig_eax eip cs eflags esp ss */
        static const signed char from[] = { 3, 1, 2, 5, 6, 4, 0 };
        int i;
        for (i = 0; i < 7; i++) out[i] = from[i] < r.n_was ? r.was[from[i]] : r.r[from[i]];
        out[12] = r.pc; out[14] = r.flags; out[15] = r.sp; }
#endif
    p->regs_ok = 1;
}

/*
 * The stop itself, made by the agent (or by the stopping thread itself): the app's threads stop where they look, those
 * in the layer's waits as they are (they look when the wait ends), and when none runs any more -- or 100 ms have passed --
 * the process is said stopped, to its tracer and its parent. Of whoever has taken the stop (stop_take); `traced`: it is one
 * for a tracer to let go.
 */
static void stop_make(int sig, int event, bool traced)
{
    proc *p = &T->p[g_self];
    u64 until = mg_time_monotonic_ns() + 100000000ull;
    running_count c;
    c.me = mg_gthread_self();
    if (!p->regs_fault) p->regs_ok = 0;
    mg_atomic_xchg(&mg_proc_stop_all, 1);
    mg_gthreads_each(stop_kick_one, NULL);
    for (;;) {
        c.n = 0;
        mg_gthreads_each(count_running, &c);
        if (c.n == 0 || mg_time_monotonic_ns() > until) break;
        mg_sleep_ns(1000000ull);
    }
    if (!p->regs_fault && p->regs_ok != 2) stop_regs(p);
    memset(p->siginfo, 0, sizeof(p->siginfo));
    ((i32 *)p->siginfo)[0] = sig;                               /* si_signo; si_errno 0, si_code SI_USER 0 */
    ((i32 *)p->siginfo)[3] = p->tracer ? p->tracer : g_pid;    /* si_pid */
    table_lock();
    p->state = P_STOPPED;
    p->stop_sig = sig;
    p->stop_event = event;
    p->stop_new = 1;
    /*
     * The SIGSTOP of a tracer's ATTACH is a signal like the others, and comes after one that was on its way to the process
     * as the tracer attached: dropped at that one's stop, it left the tracer waiting for good (PairIP's way, with a SIGCHLD
     * pending: the x64 build's t_fork_mend, one run of many). What PTRACE_INTERRUPT asks for, any stop is, as on Linux.
     */
    if (p->want_stop == sig || p->want_event == PE_STOP) {
        p->want_stop = 0;
        p->want_event = 0;
    }
    /* (Its tracer ended while the stop was made: nobody else lets it go.) */
    if (traced && !p->tracer) p->want_go = 2;
    if (p->tracer && slot_of(p->tracer) >= 0) wake_waiters(slot_of(p->tracer));
    if (!p->tracer && slot_of(p->ppid) >= 0) {
        int parent = slot_of(p->ppid);
        T->p[parent].pending[0] |= 1u << (SIG_CHLD - 1);
        wake_agent(parent);
        wake_waiters(parent);
    }
    table_unlock();
    mg_trace("proc: process %d stopped (signal %d, event %d)", (int)g_pid, sig, event);
}

/* Going on from a stop: the threads let go, `sig` delivered (CONT's signal). (Detached, it has no tracer already.) */
static void go_on_make(int sig)
{
    proc *p = &T->p[g_self];
    table_lock();
    p->state = P_RUNNING;
    p->want_go = 0;
    p->go_sig = 0;
    p->self_stop = 0;                                       /* (with the state: the agent looks at both under the lock) */
    table_unlock();
    /* (Sent before the threads are let go: its handler is the first the thread runs, as on Linux.) */
    if (sig > 0 && sig <= 64 && sig != SIG_STOP) {
        mg_gthread *main = mg_gthread_of_tid_or_first(g_pid);
        if (main) mg_signal_send(main, sig);
    }
    mg_atomic_xchg(&mg_proc_stop_all, 0);
    mg_futex_wake(&mg_proc_stop_all, true);
    stop_give();
    /* (What came during the stop, a signal or a tracer's request, is the agent's to see now.) */
    if (p->pending[0] || p->pending[1] || p->want_stop) wake_agent(g_self);
}

/* The calling thread stops the process itself (a fork followed by a tracer, a traced exec or exit) and waits to go on. */
static void proc_stop_self(int sig, int event)
{
    proc *p = &T->p[g_self];
    stop_take_here();
    if (!p->tracer) {
        stop_give();
        return;
    }
    mg_atomic_xchg(&p->self_stop, 1);
    stop_make(sig, event, true);
    while (p->state == P_STOPPED) {
        u32 seq = mg_proc_event_seq(2 * g_self);
        if (p->want_go) {
            go_on_make(p->go_sig);
            break;
        }
        mg_proc_event_wait(2 * g_self, seq, 20000000ull);
    }
}

/* ------------------------------------------------------------ a fault for the tracer */

/*
 * Where each of the guest ABI's user registers (GETREGS' layout) is among a fault's (mg_fault's order), -1 where none is:
 * ARM's r0..r15 then cpsr and ORIG_r0; arm64's x0..x30, sp, pc, pstate; x86_64's user_regs_struct; x86's.
 */
#if MG_ARCH_ARM32
static const signed char g_user_of_fault[] = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, -2, -1 };
#elif MG_ARCH_ARM64
static const signed char g_user_of_fault[] = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24,
                                               25, 26, 27, 28, 29, 30, 31, 32, -2 };
#elif MG_ARCH_X86_64
static const signed char g_user_of_fault[] = { 15, 14, 13, 12, 5, 3, 11, 10, 9, 8, 0, 1, 2, 6, 7, -1, 16, -3, -2, 4, -4 };
#else
static const signed char g_user_of_fault[] = { 3, 1, 2, 6, 7, 5, 0, -1, -1, -1, -1, -1, 8, -3, -2, 4, -4 };
#endif

static void fault_to_user(const mg_fault *f, mg_addr *out)
{
    size_t i;
    for (i = 0; i < MG_COUNT(g_user_of_fault); i++) {
        int k = g_user_of_fault[i];
        out[i] = k >= 0 ? f->regs[k] : k == -2 ? (f->cpsr ? *f->cpsr : 0) : k == -3 ? 0x33 : k == -4 ? 0x2b : 0;
    }
#if MG_ARCH_ARM32
    /* Linux's pc is even, its Thumb state in cpsr's T bit. */
    if (f->regs[15] & 1u) out[16] |= 0x20u;
    out[15] = f->regs[15] & ~(mg_addr)1;
    out[17] = f->regs[0];
#endif
}

/* The registers a tracer set (SETREGS) back into the fault's, the pc through mg_fault_resume_at. */
static void user_to_fault(const mg_addr *in, mg_fault *f)
{
    size_t i;
    mg_addr pc;
    for (i = 0; i < MG_COUNT(g_user_of_fault); i++) {
        int k = g_user_of_fault[i];
        if (k >= 0 && k != MG_REG_PC) f->regs[k] = in[i];
        else if (k == -2 && f->cpsr) *f->cpsr = (u32)in[i];
    }
    pc = in[MG_ARCH_ARM32 ? 15 : MG_ARCH_ARM64 ? 32 : MG_ARCH_X86_64 ? 16 : 12];
#if MG_ARCH_ARM32
    if (in[16] & 0x20u) pc |= 1u;
#endif
    mg_fault_resume_at(f, pc);
}

/*
 * A fault in the app's own code in a traced process: on Linux the signal it raises stops the thread for the tracer first
 * (a signal-delivery stop), which may read and set the registers and the memory and let it go on with the signal or
 * without. So here: the process stops with the fault's signal, its registers the faulting thread's, and the thread waits
 * in its fault; given CONT with no signal it goes on with the registers as the tracer left them (the instruction made
 * again, or wherever the tracer put the pc); with a signal, the fault is the app's end as before. False when the process is
 * not traced.
 */
/* The signal a fault is (a fault's stop, a copy's end): SIGILL, SIGTRAP, SIGSEGV, SIGBUS, SIGFPE. */
static int fault_signal(const mg_fault *f)
{
    return f->kind == MG_FAULT_ILLEGAL ? 4 : f->kind == MG_FAULT_BREAKPOINT ? SIG_TRAP : f->kind == MG_FAULT_ACCESS ? SIG_SEGV
        : !MG_HOST_WINDOWS && f->code > 0 && f->code < 64 ? (int)f->code
        : f->code == 0x80000003u ? SIG_TRAP : f->code == 0x80000002u ? 7 : f->code == 0xC0000094u || f->code == 0xC0000095u ? 8 : SIG_SEGV;
}

/*
 * A fault nothing takes, in a fork's copy: the copy ends there, killed by the fault's signal as Linux's kernel ends it --
 * its parent's wait sees WIFSIGNALED -- and quietly. An exception let through would be a crash of the app's package, and
 * Windows ends the whole app for one (Megler 0.1.0.830 on this PC: a copy's crash, and the app was suspended and gone).
 * Returns in the app's own process.
 */
void mg_proc_fault_end(const mg_fault *f)
{
    int sig;
    if (!T || g_self <= 0) return;
    sig = fault_signal(f);
    mg_warn("proc: process %d ends with signal %d at its fault (pc 0x%llx), as Linux ends a process so", (int)g_pid, sig,
            f->regs ? (unsigned long long)MG_CODE_ADDR(f->regs[MG_REG_PC]) : 0ull);
    mg_proc_exit(sig);
    mg_host_exit_now(sig);
}

bool mg_proc_fault(mg_fault *f)
{
    proc *p;
    int sig, go_sig;
    if (!T || g_self < 0 || !f->regs || mg_gthread_self() == g_agent_g) return false;
    p = &T->p[g_self];
    if (!p->tracer) return false;
    /* (A stop for another signal under way: this thread stops for that one first, and the fault's is the next. And let go
       by its tracer from it, the fault is the app's own again.) */
    stop_take_here();
    if (!p->tracer) {
        stop_give();
        return false;
    }
    sig = fault_signal(f);
    fault_to_user(f, (mg_addr *)p->regs);
    p->regs_ok = 1;
    p->regs_fault = 1;
    p->regs_set = 0;
    mg_atomic_xchg(&p->self_stop, 1);
    mg_info("proc: a fault (signal %d) at pc 0x%llx in traced process %d: stopped for its tracer %d", sig,
            (unsigned long long)MG_CODE_ADDR(f->regs[MG_REG_PC]), (int)g_pid, (int)p->tracer);
    stop_make(sig, 0, true);
    /* (The siginfo of a fault: si_addr where the union begins.) */
    if (f->kind == MG_FAULT_ACCESS) *(mg_addr *)(p->siginfo + (sizeof(mg_addr) == 8 ? 16 : 12)) = f->address;
    ((i32 *)p->siginfo)[2] = 1;                                 /* SEGV_MAPERR, ILL_ILLOPC, TRAP_BRKPT */
    while (p->state == P_STOPPED && !p->want_go) {
        u32 seq = mg_proc_event_seq(2 * g_self);
        if (p->want_go) break;
        mg_proc_event_wait(2 * g_self, seq, 20000000ull);
    }
    go_sig = p->go_sig;
    if (p->regs_set) user_to_fault((const mg_addr *)p->regs, f);
    p->regs_fault = 0;
    go_on_make(0);
    if (go_sig) mg_info("proc: process %d goes on from its fault with signal %d: it ends as the fault would have it", (int)g_pid, go_sig);
    return go_sig == 0;
}

/* ------------------------------------------------------------ the agent */

/* A tracer's read or write of this process's memory, done here (the host could not do it from there). */
static void mem_serve(proc *p)
{
    int op = p->mem_op;
    u32 n = p->mem_len;
    void *at = (void *)(mg_addr)p->mem_at;
    bool ok = false;
    if (n <= sizeof(p->mem_data)) {
        if (op == 1) {
            ok = mem_readable(at, n);
            if (ok) memcpy(p->mem_data, at, n);
        } else if (op == 2) {
            ok = mg_mmap_writable(at, n);
            if (ok) memcpy(at, p->mem_data, n);
        }
    }
    p->mem_ok = ok;
    MG_BARRIER();
    p->mem_op = 0;
    if (p->mem_from >= 0) wake_waiters(p->mem_from);
}

static void signals_deliver(proc *p)
{
    int w, sig;
    for (w = 0; w < 2; w++) {
        for (sig = 1; sig <= 32; sig++) {
            const u32 bit = 1u << (sig - 1);
            const int s = w * 32 + sig;
            const bool traced = p->tracer != 0, job = s == SIG_STOP || s == SIG_TSTP || s == SIG_TTIN || s == SIG_TTOU;
            bool stops;
            if (!(p->pending[w] & bit)) continue;
            /*
             * A traced process stops for every signal but SIGKILL, for one after the other, and has it only when its tracer
             * passes it on. One that comes while it is stopped stays pending until it goes on (go_on_make), as on Linux.
             */
            if (traced && s != SIG_KILL && p->state != P_RUNNING) continue;
            stops = s != SIG_KILL && (traced || job) && p->state == P_RUNNING;
            if (stops && !stop_take()) continue;
            table_lock();
            p->pending[w] &= ~bit;
            table_unlock();
            if (s == SIG_KILL) {
                mg_info("proc: SIGKILL: process %d ends", (int)g_pid);
                mg_proc_exit(SIG_KILL);
                mg_host_exit_now(SIG_KILL);
            }
            if (stops) {
                stop_make(s, 0, traced);
                continue;
            }
            if (job) continue;                          /* (stopped already) */
            if (s == SIG_CONT) {
                if (p->state == P_STOPPED && !p->tracer) {
                    go_on_make(0);
                    p->cont_new = 1;
                    if (slot_of(p->ppid) >= 0) wake_waiters(slot_of(p->ppid));
                }
            }
            {
                mg_gthread *main = mg_gthread_of_tid_or_first(g_pid);
                if (main) mg_signal_send(main, s);
            }
        }
    }
}

/* A file of /proc/self another process asked for this one's (mg_proc_file), made here as this process's own. */
static void file_make(void)
{
    size_t n = 0;
    char *text = mg_proc_self_file(T->file_leaf, &n);
    if (text) {
        if (n > sizeof(T->file_text)) n = sizeof(T->file_text);
        memcpy(T->file_text, text, n);
        free(text);
        T->file_len = (u32)n;
    }
    MG_BARRIER();
    T->file_state = text ? 2 : 3;
    wake_waiters(T->file_from);
}

/*
 * /proc/<pid>/<leaf> of another of the app's processes, as that process says it of itself (/proc/self/<leaf>), malloc'd
 * with its size; NULL when pid is none of them, or it has no agent to ask, or it cannot say it in 2 s.
 */
char *mg_proc_file(int pid, const char *leaf, size_t *size)
{
    int s = slot_of(pid);
    char *out = NULL;
    u64 until;
    if (s < 0 || s == g_self || !T->p[s].agent || g_self < 0 || strlen(leaf) >= sizeof(T->file_leaf)) return NULL;
    while (mg_atomic_cas(&T->file_lock, 0, 1) != 0) mg_sleep_ns(200000ull);
    mg_strlcpy(T->file_leaf, leaf, sizeof(T->file_leaf));
    T->file_of = s;
    T->file_from = g_self;
    T->file_len = 0;
    MG_BARRIER();
    T->file_state = 1;
    wake_agent(s);
    until = mg_time_monotonic_ns() + 2000000000ull;
    while (T->file_state == 1 && mg_time_monotonic_ns() < until) {
        u32 seq = mg_proc_event_seq(2 * g_self + 1);
        if (T->file_state != 1) break;
        mg_proc_event_wait(2 * g_self + 1, seq, 5000000ull);
    }
    if (T->file_state == 2) {
        out = (char *)malloc(T->file_len + 1);
        if (out) {
            memcpy(out, T->file_text, T->file_len);
            out[T->file_len] = 0;
            *size = T->file_len;
        }
    }
    T->file_state = 0;
    mg_atomic_xchg(&T->file_lock, 0);
    return out;
}

static MG_HOSTCB void agent_main(void *arg)
{
    proc *p;
    (void)arg;
    g_agent_g = mg_gthread_self();
    mg_strlcpy(g_agent_g->name, "proc agent", sizeof(g_agent_g->name));
    for (;;) {
        u32 seq = mg_proc_event_seq(2 * g_self);
        p = &T->p[g_self];
        p->agent = 1;
        if (p->mem_op) mem_serve(p);
        if (p->want_go) {
            bool mine;                                      /* (a stop a thread of the app's made, that thread ends) */
            table_lock();
            mine = p->want_go && p->state == P_STOPPED && !p->self_stop;
            table_unlock();
            if (mine) go_on_make(p->go_sig);
        }
        /* (A tracer's SIGSTOP comes after the signals of lower numbers that are on their way, as Linux delivers them.) */
        if (p->want_stop && p->state == P_RUNNING &&
            !(p->want_stop == SIG_STOP && (p->pending[0] & ((1u << (SIG_STOP - 1)) - 1))) && stop_take()) {
            const int sig = p->want_stop, event = p->want_event;
            if (sig) stop_make(sig, event, true);
            else stop_give();                           /* (its tracer has ended meanwhile) */
        }
        if (p->pending[0] || p->pending[1]) signals_deliver(p);
        kids_look();
        if (g_self == 0) log_drain();
        if (T->file_state == 1 && T->file_of == g_self) file_make();
        /* Its parent gone: the signal it asked for at that (PR_SET_PDEATHSIG), and init is its parent. */
        if (p->ppid != 1 && g_self > 0 && mg_host_parent()) {
            int st;
            if (mg_hproc_ended(mg_host_parent(), 0, &st)) {
                table_lock();
                if (p->ppid != 1) {
                    p->ppid = 1;
                    if (p->pdeathsig) p->pending[(p->pdeathsig - 1) >> 5] |= 1u << ((p->pdeathsig - 1) & 31);
                }
                table_unlock();
            }
        }
        /*
         * The app's own process gone (it ended, or was ended from outside: Megler closed, the system's end of the app): every
         * other process of the app's ends with it, as Android ends an app's whole process group (ActivityManager's
         * killProcessGroup). A copy left on its own would run on with no app around it.
         */
        if (g_self > 0) {
            static mg_hproc root;
            static bool root_opened;
            int st;
            bool gone = T->p[0].state == P_ZOMBIE || T->p[0].state == P_FREE;
            if (!gone) {
                if (!root_opened) {
                    root_opened = true;
                    root = mg_hproc_open(T->p[0].host_id);
                }
                gone = root && mg_hproc_ended(root, 0, &st);
            }
            if (gone) {
                mg_info("proc: the app's process (%d) has ended: process %d ends with it", (int)T->p[0].pid, (int)g_pid);
                mg_proc_exit(SIG_KILL);
                mg_host_exit_now(SIG_KILL);
            }
        }
        /* (A wait of the layer's, as far as anything that looks at the guest's threads can tell.) */
        mg_atomic_xchg(&g_agent_g->waiting, 1);
        mg_proc_event_wait(2 * g_self, seq, p->state == P_STOPPED ? 20000000ull : 100000000ull);
        mg_atomic_xchg(&g_agent_g->waiting, 0);
    }
}

static void agent_start(void)
{
    mg_lock_acquire(&g_proc_lock);
    if (!g_agent && T && g_self >= 0) g_agent = mg_thread_start(agent_main, NULL, 256 * 1024, "proc agent");
    mg_lock_release(&g_proc_lock);
}

/* ------------------------------------------------------------ ptrace */

static int may_trace(const proc *tracer, const proc *tracee)
{
    int a;
    if (tracee == tracer) return GE_PERM;
    if (tracee->tracer) return GE_PERM;
    if (tracee->state == P_ZOMBIE) return GE_PERM;
    /* Android: a process that is not dumpable is traced by none (the app's uid is the same, but no capability). */
    if (!tracee->dumpable) return GE_PERM;
    /* Yama (ptrace_scope 1): an ancestor, or the one the tracee named (PR_SET_PTRACER), or any (PR_SET_PTRACER_ANY). */
    if (tracee->ptracer == -1 || tracee->ptracer == tracer->pid) return 0;
    for (a = slot_of(tracee->ppid); a >= 0; a = T->p[a].ppid > 1 ? slot_of(T->p[a].ppid) : -1)
        if (T->p[a].pid == tracer->pid) return 0;
    return GE_PERM;
}

/* Words of a stopped tracee's memory read or written: through the host's handle, or by the tracee's agent. */
static bool tracee_mem(int s, bool write, mg_addr at, void *buf, size_t n)
{
    proc *p = &T->p[s];
    bool opened, ok;
    mg_hproc h = handle_of(s, &opened);
    u64 until;
    if (h) {
        ok = write ? mg_hproc_write(h, at, buf, n) : mg_hproc_read(h, at, buf, n);
        if (opened) mg_hproc_close(h);
        if (ok) return true;
    }
    if (n > sizeof(p->mem_data) || !p->agent) return false;
    while (mg_atomic_cas(&p->mem_lock, 0, 1) != 0) mg_sleep_ns(100000ull);
    p->mem_at = at;
    p->mem_len = (u32)n;
    p->mem_from = g_self;
    if (write) memcpy(p->mem_data, buf, n);
    MG_BARRIER();
    p->mem_op = write ? 2 : 1;
    wake_agent(s);
    until = mg_time_monotonic_ns() + 2000000000ull;
    while (p->mem_op && mg_time_monotonic_ns() < until) {
        u32 seq = mg_proc_event_seq(2 * g_self + 1);
        if (!p->mem_op) break;
        mg_proc_event_wait(2 * g_self + 1, seq, 5000000ull);
    }
    ok = !p->mem_op && p->mem_ok;
    if (ok && !write) memcpy(buf, p->mem_data, n);
    p->mem_op = 0;
    mg_atomic_xchg(&p->mem_lock, 0);
    return ok;
}

static int regs_size(void)
{
#if MG_ARCH_ARM32
    return 18 * 4;
#elif MG_ARCH_ARM64
    return 34 * 8;
#elif MG_ARCH_X86_64
    return 27 * 8;
#else
    return 17 * 4;
#endif
}

/*
 * ptrace by the guest's request, Linux's raw call: PEEK* write the word at `data` and return 0. -1 with errno, or the
 * result. bionic's ptrace (mg_libc_misc.c) makes PEEK* return the word.
 */
long mg_proc_ptrace(int req, int pid, mg_addr addr, mg_addr data)
{
    int s, e;
    proc *p, *me;
    if (req == PT_TRACEME) {
        /* (A process no fork made has a parent that is none of the app's -- zygote's place -- which traces nothing.) */
        if (!T || g_self < 0) {
            mg_trace("ptrace(TRACEME) = -1 EPERM: the parent is none of the app's");
            mg_set_errno(GE_PERM);
            return -1;
        }
        table_lock();
        me = &T->p[g_self];
        e = me->tracer ? GE_PERM : slot_of(me->ppid) < 0 ? GE_PERM : 0;
        if (!e) me->tracer = me->ppid;
        table_unlock();
        mg_info("ptrace(TRACEME): %s", e ? "refused" : "traced by the parent");
        if (e) {
            mg_set_errno(e);
            return -1;
        }
        return 0;
    }
    if (!T || g_self < 0) {
        /* No other process of the app's: whatever pid is asked, it is not one this process may trace. */
        mg_trace("ptrace(%d, %d) = -1 %s", req, pid, pid == g_pid ? "EPERM" : "ESRCH");
        mg_set_errno(pid == g_pid ? GE_PERM : GE_SRCH);
        return -1;
    }
    table_lock();
    s = slot_of(pid);
    me = &T->p[g_self];
    if (s < 0) {
        table_unlock();
        mg_trace("ptrace(%d, %d) = -1 ESRCH: none of the app's", req, pid);
        mg_set_errno(GE_SRCH);
        return -1;
    }
    p = &T->p[s];
    if (req == PT_ATTACH || req == PT_SEIZE) {
        e = may_trace(me, p);
        if (!e) {
            p->tracer = g_pid;
            p->seized = req == PT_SEIZE;
            p->trace_opts = req == PT_SEIZE ? (int)data : 0;
            if (p->state == P_STOPPED && !p->want_go) {
                p->stop_new = 1;                        /* stopped already (SIGSTOP): that stop is told to the tracer's wait */
            } else if (req == PT_ATTACH) {
                p->want_stop = SIG_STOP;
                p->want_event = 0;
            }
        }
        table_unlock();
        mg_info("ptrace(%s, %d) by %d: %s", req == PT_ATTACH ? "ATTACH" : "SEIZE", pid, (int)g_pid,
                e ? "refused (EPERM: not dumpable, or neither an ancestor nor the one PR_SET_PTRACER names)" : "traced");
        if (e) {
            mg_set_errno(e);
            return -1;
        }
        wake_agent(s);
        return 0;
    }
    /* Everything else is the tracer's, of a tracee it has, most of it of a stopped one (ESRCH otherwise, as Linux says). */
    if (p->tracer != g_pid) {
        table_unlock();
        mg_set_errno(GE_SRCH);
        return -1;
    }
    switch (req) {
    case PT_INTERRUPT:
        if (!p->seized) {
            table_unlock();
            mg_set_errno(GE_IO);
            return -1;
        }
        if (p->state == P_RUNNING) {
            p->want_stop = SIG_TRAP;
            p->want_event = PE_STOP;
        }
        table_unlock();
        wake_agent(s);
        return 0;
    case PT_KILL:
        table_unlock();
        return mg_proc_kill(pid, SIG_KILL) < 0 ? -1 : 0;
    case PT_SETOPTIONS:
        p->trace_opts = (int)data;
        table_unlock();
        return 0;
    default:
        break;
    }
    if (p->state != P_STOPPED) {
        table_unlock();
        mg_set_errno(GE_SRCH);
        return -1;
    }
    switch (req) {
    case PT_CONT:
    case PT_DETACH:
    case PT_SYSCALL:
    case PT_SINGLESTEP:
        if (req == PT_SYSCALL || req == PT_SINGLESTEP) {
            table_unlock();
            mg_note_once("ptrace(%s): the system stops at no system call or instruction for a tracer here: EIO",
                         req == PT_SYSCALL ? "SYSCALL" : "SINGLESTEP");
            mg_set_errno(GE_IO);
            return -1;
        }
        p->go_sig = (int)data;
        p->want_go = req == PT_DETACH ? 2 : 1;
        if (req == PT_DETACH) {
            p->tracer = 0;
            p->want_stop = 0;
            p->want_event = 0;
        }
        table_unlock();
        wake_agent(s);
        mg_trace("ptrace(%s, %d, sig %d)", req == PT_DETACH ? "DETACH" : "CONT", pid, (int)data);
        return 0;
    case PT_GETEVENTMSG:
        table_unlock();
        if (!data || !mg_mmap_writable((void *)data, sizeof(gulong))) {
            mg_set_errno(GE_FAULT);
            return -1;
        }
        *(gulong *)data = (gulong)p->event_msg;
        return 0;
    case PT_GETSIGINFO:
        table_unlock();
        if (!data || !mg_mmap_writable((void *)data, 128)) {
            mg_set_errno(GE_FAULT);
            return -1;
        }
        memcpy((void *)data, p->siginfo, 128);
        return 0;
    case PT_SETSIGINFO:
        if (data) memcpy(p->siginfo, (const void *)data, 128);
        table_unlock();
        return 0;
    case PT_GETREGS:
    case PT_GETFPREGS:
    case PT_GETVFPREGS:
        table_unlock();
        if (!data || !mg_mmap_writable((void *)data, (size_t)regs_size())) {
            mg_set_errno(GE_FAULT);
            return -1;
        }
        if (req == PT_GETREGS) memcpy((void *)data, p->regs, (size_t)regs_size());
        else memset((void *)data, 0, req == PT_GETVFPREGS ? 32 * 8 + 4 : 512);
        if (!p->regs_ok && req == PT_GETREGS) mg_note_once("ptrace(GETREGS): the stopped thread's registers were not to be had: zeros");
        return 0;
    case PT_GETREGSET: {
        gulong *iov = (gulong *)data;
        size_t want, have = addr == 1 ? (size_t)regs_size() : addr == 2 ? 512 : addr == 0x400 ? 32 * 8 + 4 : 0;
        table_unlock();
        if (!iov || !have) {
            mg_set_errno(!iov ? GE_FAULT : GE_INVAL);
            return -1;
        }
        want = iov[1] < have ? (size_t)iov[1] : have;
        if (addr == 1) memcpy((void *)(mg_addr)iov[0], p->regs, want);
        else memset((void *)(mg_addr)iov[0], 0, want);
        iov[1] = (gulong)want;
        return 0;
    }
    case PT_SETREGS:
    case PT_SETREGSET:
        /* A faulting thread's registers, which it goes on with (mg_proc_fault). */
        if (p->regs_fault) {
            const void *from = req == PT_SETREGS ? (const void *)data : data ? (const void *)(mg_addr)((gulong *)data)[0] : NULL;
            size_t n = req == PT_SETREGS ? (size_t)regs_size() : data ? (size_t)((gulong *)data)[1] : 0;
            if (req == PT_SETREGSET && addr != 1) n = 0;
            if (n > (size_t)regs_size()) n = (size_t)regs_size();
            if (from && n) {
                memcpy(p->regs, from, n);
                p->regs_set = 1;
            }
            table_unlock();
            return 0;
        }
        /* fall through */
    case PT_SETFPREGS:
    case PT_SETVFPREGS:
    case PT_POKEUSR:
        table_unlock();
        mg_note_once("ptrace(%d): a stopped thread's registers are not set here: EIO", req);
        mg_set_errno(GE_IO);
        return -1;
    case PT_PEEKUSR: {
        gulong v = 0;
        table_unlock();
        if (addr + sizeof(gulong) <= (mg_addr)regs_size()) memcpy(&v, p->regs + addr, sizeof(v));
        if (!data || !mg_mmap_writable((void *)data, sizeof(gulong))) {
            mg_set_errno(GE_FAULT);
            return -1;
        }
        *(gulong *)data = v;
        return 0;
    }
    case PT_PEEKTEXT:
    case PT_PEEKDATA: {
        gulong v = 0;
        table_unlock();
        if (!tracee_mem(s, false, addr, &v, sizeof(v))) {
            mg_set_errno(GE_IO);
            return -1;
        }
        if (!data || !mg_mmap_writable((void *)data, sizeof(gulong))) {
            mg_set_errno(GE_FAULT);
            return -1;
        }
        *(gulong *)data = v;
        mg_trace("ptrace(PEEK, %d, 0x%llx) = 0x%llx", pid, (unsigned long long)addr, (unsigned long long)v);
        return 0;
    }
    case PT_POKETEXT:
    case PT_POKEDATA: {
        gulong v = (gulong)data;
        table_unlock();
        if (!tracee_mem(s, true, addr, &v, sizeof(v))) {
            mg_set_errno(GE_IO);
            return -1;
        }
        mg_trace("ptrace(POKE, %d, 0x%llx, 0x%llx)", pid, (unsigned long long)addr, (unsigned long long)v);
        return 0;
    }
    default:
        table_unlock();
        mg_note_once("ptrace(%d): not a request this layer has: EIO", req);
        mg_set_errno(GE_IO);
        return -1;
    }
}

/*
 * process_vm_readv and process_vm_writev of another process of the app's (`write`): through the host's handle, or its
 * agent, piece by piece. The bytes done, or -1 with errno.
 */
long mg_proc_vm(int pid, const gulong *local, unsigned long nl, const gulong *remote, unsigned long nr, bool write)
{
    int s;
    long done = 0;
    unsigned long li = 0, ri = 0;
    size_t lo = 0, ro = 0;
    u8 buf[512];
    if (!T || (s = slot_of(pid)) < 0) {
        if (pid == g_pid) {
            /* Its own memory: copied here. */
            s = -2;
        } else {
            mg_set_errno(GE_SRCH);
            return -1;
        }
    }
    if (s >= 0 && s != g_self && may_trace(&T->p[g_self], &T->p[s]) && T->p[s].tracer != g_pid) {
        mg_set_errno(GE_PERM);
        return -1;
    }
    while (li < nl && ri < nr) {
        size_t lleft = (size_t)local[2 * li + 1] - lo, rleft = (size_t)remote[2 * ri + 1] - ro, n = lleft < rleft ? lleft : rleft;
        u8 *l = (u8 *)(mg_addr)local[2 * li] + lo;
        mg_addr r = (mg_addr)remote[2 * ri] + ro;
        if (n > sizeof(buf)) n = sizeof(buf);
        if (n) {
            bool ok;
            if (s < 0 || s == g_self) {
                ok = write ? mg_mmap_writable((void *)r, n) : mem_readable((const void *)r, n);
                if (ok) memcpy(write ? (void *)r : (void *)l, write ? (const void *)l : (const void *)r, n);
            } else {
                if (write) memcpy(buf, l, n);
                ok = tracee_mem(s, write, r, buf, n);
                if (ok && !write) memcpy(l, buf, n);
            }
            if (!ok) {
                if (!done) {
                    mg_set_errno(GE_FAULT);
                    return -1;
                }
                return done;
            }
            done += (long)n;
        }
        lo += n;
        ro += n;
        if (lo >= (size_t)local[2 * li + 1]) { li++; lo = 0; }
        if (ro >= (size_t)remote[2 * ri + 1]) { ri++; ro = 0; }
    }
    return done;
}

/* ------------------------------------------------------------ prctl */

int mg_proc_prctl(int option, unsigned long a, bool *answered)
{
    proc *me = T && g_self >= 0 ? &T->p[g_self] : NULL;
    *answered = true;
    switch (option) {
    case 1:                                                                   /* PR_SET_PDEATHSIG */
        if (a > 64) {
            mg_set_errno(GE_INVAL);
            return -1;
        }
        g_pdeathsig = (i32)a;
        if (me) me->pdeathsig = (i32)a;
        return 0;
    case 2:                                                                   /* PR_GET_PDEATHSIG */
        if (a && mg_mmap_writable((void *)(mg_addr)a, 4)) *(i32 *)(mg_addr)a = g_pdeathsig;
        return 0;
    case 3: return g_dumpable;                                                /* PR_GET_DUMPABLE */
    case 4:                                                                   /* PR_SET_DUMPABLE */
        if (a > 1) {
            mg_set_errno(GE_INVAL);
            return -1;
        }
        g_dumpable = (i32)a;
        if (me) me->dumpable = (i32)a;
        return 0;
    case 0x59616d61:                                                          /* PR_SET_PTRACER ("Yama") */
        g_ptracer = (i32)(int)a;
        if (me) me->ptracer = (i32)(int)a;
        return 0;
    default:
        *answered = false;
        return 0;
    }
}

/* ------------------------------------------------------------ exec */

static u64 exec_rd64(const void *p)
{
    u64 v;
    memcpy(&v, p, 8);
    return v;
}

#if MG_ARCH_ARM32
#define EXEC_EM 40
#elif MG_ARCH_ARM64
#define EXEC_EM 183
#elif MG_ARCH_X86_64
#define EXEC_EM 62
#else
#define EXEC_EM 3
#endif

/*
 * A jump to `entry` with the stack pointer at `sp`, made as code (the guest's processor's own): the way a new image starts,
 * which no C call can make. Never returns.
 */
static MG_NORETURN void exec_jump(mg_addr sp, mg_addr entry)
{
    u8 *code = (u8 *)mg_mem_reserve(MG_PAGE);
    size_t n = 0;
    if (!code || !mg_mem_commit(code, MG_PAGE, MG_PROT_RW)) mg_fatal("exec: no page for the jump to the new image");
#if MG_ARCH_X86_64
    /* mov rsp, imm64; xor ebp, ebp; mov rax, imm64; jmp rax */
    code[n++] = 0x48; code[n++] = 0xBC; memcpy(code + n, &sp, 8); n += 8;
    code[n++] = 0x31; code[n++] = 0xED;
    code[n++] = 0x48; code[n++] = 0xB8; memcpy(code + n, &entry, 8); n += 8;
    code[n++] = 0xFF; code[n++] = 0xE0;
#elif MG_ARCH_X86
    {
        u32 s = (u32)sp, e = (u32)entry;
        code[n++] = 0xBC; memcpy(code + n, &s, 4); n += 4;          /* mov esp, imm32 */
        code[n++] = 0x31; code[n++] = 0xED;                          /* xor ebp, ebp */
        code[n++] = 0xB8; memcpy(code + n, &e, 4); n += 4;          /* mov eax, imm32 */
        code[n++] = 0xFF; code[n++] = 0xE0;                          /* jmp eax */
    }
#elif MG_ARCH_ARM64
    {
        /* ldr x16, #16; ldr x17, #20; mov sp, x16; br x17; then the two words (x18 left alone: Windows' TEB) */
        static const u32 ins[4] = { 0x58000090u, 0x580000B1u, 0x9100021Fu, 0xD61F0220u };
        u64 s = (u64)sp, e = (u64)entry;
        memcpy(code, ins, sizeof(ins));
        memcpy(code + 16, &s, 8);
        memcpy(code + 24, &e, 8);
        n = 32;
    }
#else
    {
        /* ARM state: ldr sp, [pc, #4]; ldr pc, [pc, #4]; a pad; then the two words (the entry's Thumb bit kept: interworking) */
        static const u32 ins[3] = { 0xE59FD004u, 0xE59FF004u, 0xE320F000u };
        u32 s = (u32)sp, e = (u32)entry;
        memcpy(code, ins, sizeof(ins));
        memcpy(code + 12, &s, 4);
        memcpy(code + 16, &e, 4);
        n = 20;
    }
#endif
    (void)n;
    if (!mg_mem_protect(code, MG_PAGE, MG_PROT_RX)) mg_fatal("exec: the jump to the new image could not be made executable");
    mg_icache_flush(code, MG_PAGE);
    ((void (*)(void))(mg_addr)code)();
    for (;;) mg_sleep_ns(1000000000ull);
}

/* The words of the first stack Linux lays out for a new image: argc, argv, envp, the auxiliary vector, and their strings. */
static mg_addr exec_stack(const char *path, char *const *argv, char *const *envp, mg_addr phdr, u32 phnum, u32 phent, mg_addr entry,
                          void **lo, void **hi)
{
    const size_t size = 1u << 20;
    u8 *stack = (u8 *)mg_mem_alloc(size), *top, *str;
    int argc = 0, envc = 0, i, k;
    gulong own[64], *w, *at;
    size_t nown = mg_bionic_auxv_words(own, MG_COUNT(own)), words;
    if (!stack) return 0;
    while (argv && argv[argc]) argc++;
    while (envp && envp[envc]) envc++;
    top = stack + size;
    str = top;
    /* The strings, at the top: the path, argv's, envp's, and 16 random bytes for AT_RANDOM. */
#define PUT_STR(s) (str -= strlen(s) + 1, memcpy(str, (s), strlen(s) + 1), (gulong)(mg_addr)str)
    {
        gulong pathp = PUT_STR(path), rnd;
        gulong *av = (gulong *)malloc(sizeof(gulong) * (size_t)(argc + envc + 2));
        for (i = 0; i < argc; i++) av[i] = PUT_STR(argv[i]);
        for (i = 0; i < envc; i++) av[argc + i] = PUT_STR(envp[i]);
        str -= 16;
        mg_random(str, 16);
        rnd = (gulong)(mg_addr)str;
        words = 1 + (size_t)argc + 1 + (size_t)envc + 1 + nown + 20;
        w = (gulong *)(((mg_addr)str - words * sizeof(gulong)) & ~(mg_addr)15);
        at = w;
        *at++ = (gulong)argc;
        for (i = 0; i < argc; i++) *at++ = av[i];
        *at++ = 0;
        for (i = 0; i < envc; i++) *at++ = av[argc + i];
        *at++ = 0;
        free(av);
        /* The auxiliary vector: the image's own entries, then the layer's others (its hardware's, its page size...). */
        *at++ = 3; *at++ = (gulong)phdr;              /* AT_PHDR */
        *at++ = 4; *at++ = (gulong)phent;             /* AT_PHENT */
        *at++ = 5; *at++ = (gulong)phnum;             /* AT_PHNUM */
        *at++ = 9; *at++ = (gulong)entry;             /* AT_ENTRY */
        *at++ = 25; *at++ = rnd;                      /* AT_RANDOM */
        *at++ = 31; *at++ = pathp;                    /* AT_EXECFN */
        for (k = 0; k + 1 < (int)nown; k += 2) {
            gulong key = own[k];
            if (key == 0) break;
            if (key == 3 || key == 4 || key == 5 || key == 9 || key == 25 || key == 31) continue;
            *at++ = key;
            *at++ = own[k + 1];
        }
        *at++ = 0;
        *at++ = 0;
    }
#undef PUT_STR
    *lo = stack;
    *hi = top;
    return (mg_addr)w;
}

/*
 * execve: the process's image replaced, in this very process (a fork's child, mostly), as the kernel replaces it: an ELF
 * executable of the guest's processor -- an app's own, in its library or files folder -- loaded by the layer's loader (its
 * libraries the app's and the system's), the descriptors marked close-on-exec closed, the signals' handlers back to their
 * defaults, the pid kept, and the new image started at its entry on a first stack of argc, argv, envp and the auxiliary
 * vector, whose bionic _start finds main through __libc_init (mg_libc_misc.c). The old image's memory stays mapped,
 * unused. What cannot be run is said as Linux says it: ENOENT for no such file (and a script, whose interpreter --
 * /system/bin/sh -- is not here), EACCES for a folder, ENOEXEC for any other file (another processor's, not an ELF, a
 * program not built position-independent).
 */
/* Whether `path` is a program this system runs (its first bytes in eh): 0, or the errno exec gives, said in the log. */
static int exec_check(const char *path, const char *how, u8 *eh)
{
    typedef int (*open_fn)(const char *, int, unsigned);
    typedef int (*close_fn)(int);
    typedef long (*read_fn)(int, void *, size_t);
    int fd, e;
    long got;
    bool is64 = sizeof(mg_addr) == 8;
    if (!path) return GE_FAULT;
    fd = ((open_fn)mg_bionic_find("open"))(path, 0, 0);
    if (fd < 0) {
        e = *mg_errno_ptr();
        if (e == GE_ISDIR) e = GE_ACCES;
        mg_info("%s(\"%s\"): %s", how, path, e == GE_NOENT ? "no such file: ENOENT" : "not to be opened");
        return e;
    }
    memset(eh, 0, 64);
    got = ((read_fn)mg_bionic_find("read"))(fd, eh, 64);
    e = got < 0 ? *mg_errno_ptr() : 0;
    ((close_fn)mg_bionic_find("close"))(fd);
    if (got < 0 && e == GE_ISDIR) {
        mg_info("%s(\"%s\"): a folder: EACCES", how, path);
        return GE_ACCES;
    }
    if (got >= 2 && eh[0] == '#' && eh[1] == '!') {
        mg_info("%s(\"%s\"): a script, whose interpreter is no program here (/system/bin/sh): ENOENT", how, path);
        return GE_NOENT;
    }
    if (got < (is64 ? 64 : 52) || memcmp(eh, "\177ELF", 4) || eh[4] != (is64 ? 2 : 1) || mg_rd16(eh + 18) != EXEC_EM ||
        mg_rd16(eh + 16) != 3 /* ET_DYN */) {
        mg_info("%s(\"%s\"): %s: ENOEXEC", how, path,
                got < 4 || memcmp(eh, "\177ELF", 4) ? "not an ELF file" : mg_rd16(eh + 18) != EXEC_EM ? "another processor's program"
                : mg_rd16(eh + 16) == 2 ? "a program not built position-independent, which is not placed here" : "no program");
        return GE_NOEXEC;
    }
    return 0;
}

int mg_proc_exec_check(const char *path, const char *how)
{
    u8 eh[64];
    if (mg_sh_has(path)) return 0;
    return exec_check(path, how, eh);
}

int mg_proc_exec(const char *path, char *const *argv, char *const *envp, const char *how)
{
    u8 eh[64];
    int e;
    char *host;
    mg_lib *lib;
    mg_addr base, entry, sp;
    void *lo, *hi, *was_lo, *was_hi;
    u32 phnum, phent;
    u64 phoff;
    bool is64 = sizeof(mg_addr) == 8;
    MG_VFORK_CALL();
    /* Android's shell, or a command of it: Megler's own, done by this process and its end (mg_sh.h). */
    if (mg_sh_has(path)) {
        int status;
        mg_fd_close_cloexec();
        mg_signals_reset_for_exec();
        mg_bionic_exit_fns_clear();
        mg_bionic_env_replace(envp);
        status = mg_sh_main(argv, 0, 1, 2, NULL) << 8;
        mg_proc_exit(status);
        mg_host_exit_now(status);
    }
    e = exec_check(path, how, eh);
    if (e) {
        mg_set_errno(e);
        return -1;
    }
    /*
     * Android's linker run as a program, what it is to load its argument: Chrome's crash handler, which lies in the APK. The file of that name here stands for the
     * system's library alone (ld/mg_ld.c) and has no program's entry. It was jumped to all the same: an illegal instruction, and a report of a crash that was none.
     */
    {
        const char *name = strrchr(path, '/') ? strrchr(path, '/') + 1 : path;
        if (!strncmp(path, "/system/bin/", 12) && (!strcmp(name, "linker") || !strcmp(name, "linker64"))) {
            mg_info("%s(\"%s\"): no program is started by Android's linker here (%s): the process ends with 127", how, path, argv && argv[0] && argv[1] ? argv[1] : "none named");
            mg_proc_exit(127 << 8);
            mg_host_exit_now(127 << 8);
        }
    }
    entry = is64 ? (mg_addr)exec_rd64(eh + 24) : (mg_addr)mg_rd32(eh + 24);
    phoff = is64 ? exec_rd64(eh + 32) : mg_rd32(eh + 28);
    phent = mg_rd16(eh + (is64 ? 54 : 42));
    phnum = mg_rd16(eh + (is64 ? 56 : 44));
    host = mg_fs_host_path(path);
    if (!host) {
        mg_set_errno(GE_NOENT);
        return -1;
    }
    /* From here on there is no way back: what the image was is given up as the new one is set up. */
    mg_fd_close_cloexec();
    mg_signals_reset_for_exec();
    mg_bionic_exit_fns_clear();
    mg_bionic_env_replace(envp);
    lib = mg_ld_load_file(host);
    if (!lib || !mg_ld_init(lib)) {
        mg_warn("%s(\"%s\"): the program could not be loaded (%s): the process ends with 127", how, path, host);
        free(host);
        mg_proc_exit(127 << 8);
        mg_host_exit_now(127 << 8);
    }
    free(host);
    base = (mg_addr)mg_ld_lib_base(lib);
    sp = exec_stack(path, argv, envp, base + (mg_addr)phoff, phnum, phent, base + entry, &lo, &hi);
    if (!sp) mg_fatal("%s: no first stack for the new image", how);
    if (T && g_self >= 0) {
        const char *name = strrchr(path, '/') ? strrchr(path, '/') + 1 : path;
        mg_strlcpy(T->p[g_self].comm, name, sizeof(T->p[g_self].comm));
    }
    mg_info("%s(\"%s\"): process %d is that program now, its entry %llx", how, path, (int)g_pid, (unsigned long long)(base + entry));
    /* (A traced process stops at its exec for a tracer that asked, PTRACE_O_TRACEEXEC.) */
    if (T && g_self >= 0 && T->p[g_self].tracer && (T->p[g_self].trace_opts & PO_TRACEEXEC)) {
        T->p[g_self].event_msg = g_pid;
        proc_stop_self(SIG_TRAP, PE_EXEC);
    }
    mg_thread_stack_limits(lo, hi, &was_lo, &was_hi);
    exec_jump(sp, MG_GFN(mg_addr, base + entry));
}

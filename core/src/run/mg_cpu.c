/*
 * Where the process's processor time goes, every thread of it (docs/PERFORMANCE.md).
 *
 * The threads are those the layer started (mg_thread_each): the app's Java threads, its native threads, the runtime's and the
 * core's own. Every PERIOD each is looked at, and one that is running is put to what it runs:
 *
 *   - a thread in one of the layer's waits (mg_thread_waiting: a futex, a condition, a sleep, a lock another thread holds)
 *     is waiting, and nothing more is asked of it; one that did not run at all since it was last looked at
 *     (mg_thread_cycles: Windows' cycle count, a system call) is stalled elsewhere, and not counted either;
 *   - a thread of the runtime's says what it does itself (mg_dvm_thread.doing, written at each change): bytecode interpreted
 *     or compiled -- and the method, mg_dvm_thread.running -- a call the general way, class loading, DEX files, allocating,
 *     JNI, the collector, the JIT, the shell's drawing; read as it is, the thread not stopped;
 *   - any other -- a Java thread in a native method or outside Java, a native thread of the app's -- is, on Windows,
 *     stopped for as long as its pc takes to read (mg_thread_suspend, no lock taken meanwhile) and put to the code
 *     the pc is in: compiled code (mg_dvm_jit_holds), a library of the app's, of the platform's (libcore's, the WebView's)
 *     or of a service (Google Play services'), Megler's own code (the core, bionic, the host layer; on the phone the shell's
 *     too, Megler.exe being all of them), graphics (ANGLE, Mesa, Direct3D, Direct2D and DirectWrite, the driver), Windows'
 *     own DLLs, or no module (V8's code, and other code a library makes) -- or, where Windows says the thread is in the
 *     kernel (x64, ARM64), to the kernel. Elsewhere (the POSIX test hosts, where a thread is stopped by a signal it may hold
 *     back) such a thread is not stopped: a native method is put to its binding's library, the rest is "not seen".
 *
 * Every WINDOW the threads' times are read (mg_thread_cpu_parts): each thread's user time is shared among what its samples
 * found, in their proportions; its kernel time is Windows'; a thread that used time no sample caught is "not sampled";
 * threads that ended said their last time as they went (the leave hook); the process's time beyond all of them is the
 * shell's and Windows' own threads' (the UI thread, the compositor, the driver's and the system pool's threads). Said as a
 * share of the process's time, with the process's share of the machine. Then what bytecode was most sampled, interpreted
 * and compiled, with why the JIT leaves the first interpreted (mg_dvm_jit_explain), and the native modules most sampled.
 * At the first frame a line for the app's start, its steps (mg_cpu_mark) and the same split of the time to it; at the run's
 * end one for the whole run.
 *
 * What it costs: a store or two where a thread changes what it does (the runtime's), the waits' depth kept by the host, a
 * system call per thread not waiting at each round, and a stop of one found outside Java on Windows. The line says the
 * sampler's own share of a core and how long threads were stopped. In a process started to compile an app's code alone
 * (mg_compile_only) a round is every 200 ms: its few threads are all of them always in a library's code, and each round
 * stopped each of them (3 to 14% of the time, on the HP Elite x3). The flag cpu-profile (or MEGLER_CPU=dense) samples five
 * times as often, every 10 s says more methods and modules, and writes LocalState\cpu-profile.txt: every method sampled
 * and every native pc, in the form tools/profile-names.py reads; the flag no-cpu (MEGLER_CPU=off) leaves it all off.
 */
#include "mg_cpu.h"
#include "../dvm/mg_dvm_internal.h"
#include "../bionic/mg_bionic.h"
#include "../ld/mg_ld.h"
#include "../sqlite/mg_sqlite.h"
#include "../mg_core.h"
#include "../ndk/mg_audio.h"
#include "mg_run.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

const char *megler_data_dir(void);

/* What a sample found a thread running; the order of the line. */
enum {
    CAT_INTERP, CAT_COMPILED, CAT_CALL, CAT_CLASS, CAT_DEX, CAT_ALLOC, CAT_JNI, CAT_GC, CAT_JIT, CAT_APP_LIB, CAT_PLATFORM_LIB,
    CAT_SERVICE_LIB, CAT_CORE, CAT_DRAWING, CAT_GRAPHICS, CAT_WINDOWS, CAT_NO_MODULE, CAT_UNSEEN, CAT_COUNT
};
/* (Not shares of user time: found in the kernel, whose time is the thread's kernel time; waiting.) */
#define CAT_KERNEL 0xFE
#define CAT_WAIT 0xFF

enum { ROLE_ANY, ROLE_GC, ROLE_SELF };

/* A thread followed: on the host's thread as its note (mg_thread_note), never freed -- one that ended is used again. */
typedef struct cpu_rec {
    struct cpu_rec *next;              /* every record, for their reuse */
    void *volatile java;               /* its mg_dvm_thread, once it is one of the runtime's */
    u8 role;
    bool dead;                         /* its thread ended (its last time said): used again at the next window */
    u64 user_at, kernel_at;            /* its times as last counted */
    u64 cycles_at;                     /* mg_thread_cycles as last looked at */
    u32 n[CAT_COUNT];                  /* its samples since its time was last counted */
    u32 kernel_samples;
    /*
     * This window's, for the line of the busiest threads (say_threads): its host thread (compared, and read only while it is
     * in the list), its name as the host knows it, its time, its samples, the waits it came out of, and the modules its
     * stops found it in most.
     */
    mg_thread *h;
    char name[24];
    u64 w_user, w_kernel;
    u32 w_n[CAT_COUNT];
    u32 wakes_at, w_wakes;
    i16 w_mod[3];
    u16 w_mod_n[3];
} cpu_rec;

/* What a time span's threads did: ns of each kind, and the counts. */
typedef struct cpu_acc {
    u64 cat[CAT_COUNT];
    u64 kernel;                        /* the followed threads' kernel time */
    u64 unsampled;                     /* user time of threads no sample caught running */
    u64 self;                          /* the sampler's own thread */
    u64 known;                         /* all of the followed threads' time, the sampler's and those that ended included */
    u64 stopped_ns;                    /* how long threads were stopped to be sampled */
    u64 lost_ns;                       /* of it, those that were running code of their own: what the profile took from them */
    u32 samples, waiting, idle, stops, kernel_samples;
} cpu_acc;

static mg_lock g_lock = MG_LOCK_INIT;
/* The sampler's own tables (modules, methods, the round's samples): its rounds, and the run's end from another thread. */
static mg_lock g_work = MG_LOCK_INIT;
static struct {
    volatile i32 state;                /* 0 not started, 1 running, 2 off */
    bool dense;
    bool starting;                     /* the flag trace-start: the busiest threads up to the first frame, and the files' calls one by one */
    u64 period_ns, window_ns;
    mg_thread *self;
    bool seeding;                      /* the first pass: what threads used before the profile began is not counted */
    cpu_rec *recs, *free_recs;
    cpu_acc w, run, start;             /* this window, the whole run, the start (at the first frame) */
    u64 began, w_began;                /* monotonic ns */
    u64 proc_began, w_proc;            /* the process's time then */
    u64 mark_at[MG_CPU_STEPS], mark_cpu[MG_CPU_STEPS];
    volatile i32 marked[MG_CPU_STEPS];
    volatile i32 census;               /* the addresses are to be said, at the first frame */
    volatile i32 ended;
    int lines;
    u32 stretch;                       /* the rounds this many times further apart (own_share) */
    bool still;                        /* the last window found the app at rest: the next is a minute (own_share) */
    u64 clocks_at;                     /* when the cores' clocks were last measured */
    struct files_seen { mg_call_cost call[MG_CALLS]; u32 from_roots; } files, files_began;   /* the files' calls as last said (files_say), and as the profile began */
    mg_sqlite_cost databases[MG_SQLITE_KINDS];   /* and the databases' (databases_say) */
    u64 faults, faults_began;          /* the page faults, the same */
    mg_call_cost memory[MG_MEMORY_CALLS], memory_began[MG_MEMORY_CALLS];     /* and the memory's calls */
} C;

/* ------------------------------------------------------------------ records */

static cpu_rec *rec_new(void)
{
    cpu_rec *r;
    mg_lock_acquire(&g_lock);
    r = C.free_recs;
    if (r) {
        C.free_recs = r->next;
        memset(r, 0, sizeof(*r));
    } else {
        r = (cpu_rec *)mg_alloc(sizeof(*r));
    }
    r->next = C.recs;
    C.recs = r;
    mg_lock_release(&g_lock);
    return r;
}

/*
 * The record of a host thread, made the first time: its times so far its baseline in the first pass (they were before the
 * profile), none for a thread met later (it started since). The collector's threads are known by their names.
 */
static cpu_rec *rec_of(mg_thread *h, bool now_times)
{
    void *volatile *slot = mg_thread_note(h);
    cpu_rec *r = (cpu_rec *)*slot;
    const char *name;
    if (r) return r;
    r = rec_new();
    name = mg_thread_name(h);
    r->h = h;
    mg_strlcpy(r->name, name, sizeof(r->name));
    r->wakes_at = mg_thread_wakes(h);
    r->w_mod[0] = r->w_mod[1] = r->w_mod[2] = -1;
    if (!strcmp(name, "gc") || !strcmp(name, "gc marker") || !strcmp(name, "gc watch")) r->role = ROLE_GC;
    if (h == C.self) r->role = ROLE_SELF;
    if (now_times) mg_thread_cpu_parts(h, &r->user_at, &r->kernel_at);
    if (mg_atomic_cas_ptr(slot, NULL, r) != NULL) {
        /* (Another made it meanwhile: this one goes back.) */
        mg_lock_acquire(&g_lock);
        r->dead = true;
        mg_lock_release(&g_lock);
        r = (cpu_rec *)*slot;
    }
    return r;
}

void mg_cpu_java_thread(mg_thread *host, void *dvm_thread)
{
    cpu_rec *r;
    if (C.state != 1 || !host) return;
    r = rec_of(host, C.seeding);
    r->java = dvm_thread;
}

/* A thread's times now: its user time shared among its samples, its kernel time Windows'. Under g_lock. */
static void account(cpu_rec *r, u64 user, u64 kernel)
{
    u64 du = user > r->user_at ? user - r->user_at : 0, dk = kernel > r->kernel_at ? kernel - r->kernel_at : 0;
    u32 sum = 0, i;
    cpu_acc *both[2];
    int k;
    both[0] = &C.w;
    both[1] = &C.run;
    for (i = 0; i < CAT_COUNT; i++) {
        sum += r->n[i];
        r->w_n[i] += r->n[i];
    }
    r->w_user += du;
    r->w_kernel += dk;
    for (k = 0; k < 2; k++) {
        cpu_acc *a = both[k];
        a->known += du + dk;
        if (r->role == ROLE_SELF) {
            a->self += du + dk;
            continue;
        }
        a->kernel += dk;
        if (!sum) a->unsampled += du;
        else
            for (i = 0; i < CAT_COUNT; i++)
                if (r->n[i]) a->cat[i] += du * r->n[i] / sum;
    }
    memset(r->n, 0, sizeof(r->n));
    r->kernel_samples = 0;
    r->user_at = user;
    r->kernel_at = kernel;
}

/* The leave hook: on a thread as it ends, its last time said. */
static MG_HOSTCB void on_leave(mg_thread *h)
{
    cpu_rec *r = (cpu_rec *)*mg_thread_note(h);
    u64 user = 0, kernel = 0;
    u32 wakes;
    if (!r) return;
    mg_thread_cpu_parts(NULL, &user, &kernel);
    wakes = mg_thread_wakes(h);
    mg_lock_acquire(&g_lock);
    if (!r->dead) {
        account(r, user, kernel);
        r->w_wakes += wakes - r->wakes_at;
        r->wakes_at = wakes;
    }
    r->dead = true;
    mg_lock_release(&g_lock);
}

static MG_HOSTCB void close_one(mg_thread *h, void *user)
{
    cpu_rec *r = (cpu_rec *)*mg_thread_note(h);
    u64 us = 0, ks = 0;
    (void)user;
    u32 wakes;
    if (!r) return;
    mg_thread_cpu_parts(h, &us, &ks);
    wakes = mg_thread_wakes(h);
    mg_lock_acquire(&g_lock);
    if (!r->dead) {
        account(r, us, ks);
        r->w_wakes += wakes - r->wakes_at;
        r->wakes_at = wakes;
    }
    mg_lock_release(&g_lock);
}

/* A thread of the window's busiest (say_threads): what of its record the line needs, copied before the record can go. */
#define TOP_THREADS 8
typedef struct top_thread {
    mg_thread *h;                      /* NULL: it ended in the window */
    char name[24];
    u64 user, kernel;
    u32 n[CAT_COUNT];
    u32 wakes;
    i16 mod;
    bool java;
} top_thread;
static top_thread g_top[TOP_THREADS], g_woke[TOP_THREADS];
static int g_ntop, g_nwoke;
static u32 g_threads_seen, g_wakes_all;

/* `t` into the `cap`-long list `list` of `*n`, kept the most first by `key`. */
static void top_put(top_thread *list, int *n, int cap, const top_thread *t, u64 (*key)(const top_thread *))
{
    int i = *n < cap ? (*n)++ : cap - 1;
    if (i == cap - 1 && *n == cap && key(&list[i]) >= key(t)) return;
    while (i > 0 && key(&list[i - 1]) < key(t)) {
        list[i] = list[i - 1];
        i--;
    }
    list[i] = *t;
}
static u64 key_time(const top_thread *t) { return t->user + t->kernel; }
static u64 key_wakes(const top_thread *t) { return t->wakes; }

/* Under g_lock: the window's threads into g_top and g_woke, and their window's numbers begun again. */
static void top_take(void)
{
    cpu_rec *r;
    g_ntop = g_nwoke = 0;
    g_threads_seen = g_wakes_all = 0;
    for (r = C.recs; r; r = r->next) {
        top_thread t;
        int i, best = 0;
        if (r->role == ROLE_SELF) continue;
        if (r->w_user + r->w_kernel || r->w_wakes) {
            memset(&t, 0, sizeof(t));
            t.h = r->dead ? NULL : r->h;
            mg_strlcpy(t.name, r->name, sizeof(t.name));
            t.user = r->w_user;
            t.kernel = r->w_kernel;
            memcpy(t.n, r->w_n, sizeof(t.n));
            t.wakes = r->w_wakes;
            t.java = r->java != NULL;
            for (i = 1; i < 3; i++)
                if (r->w_mod_n[i] > r->w_mod_n[best]) best = i;
            t.mod = r->w_mod_n[best] ? r->w_mod[best] : -1;
            g_threads_seen++;
            g_wakes_all += t.wakes;
            if (t.user + t.kernel) top_put(g_top, &g_ntop, TOP_THREADS, &t, key_time);
            if (t.wakes) top_put(g_woke, &g_nwoke, TOP_THREADS, &t, key_wakes);
        }
        r->w_user = r->w_kernel = 0;
        memset(r->w_n, 0, sizeof(r->w_n));
        r->w_wakes = 0;
        r->w_mod[0] = r->w_mod[1] = r->w_mod[2] = -1;
        r->w_mod_n[0] = r->w_mod_n[1] = r->w_mod_n[2] = 0;
    }
}

/* Every thread's time counted (and with `top`, the window's busiest taken: top_take); then the records of threads that
   ended are free for others. */
static void account_all(bool top)
{
    cpu_rec **p;
    mg_thread_each(close_one, NULL);
    mg_lock_acquire(&g_lock);
    if (top) top_take();
    for (p = &C.recs; *p;) {
        cpu_rec *r = *p;
        if (r->dead) {
            *p = r->next;
            r->next = C.free_recs;
            C.free_recs = r;
        } else {
            p = &r->next;
        }
    }
    mg_lock_release(&g_lock);
}

/* ------------------------------------------------------------------ modules */

typedef struct cpu_mod {
    char name[40];
    mg_addr base;
    u8 cat;
    u32 n, n_all;                      /* samples in this window, and since the start */
} cpu_mod;
#define MODS 192
static cpu_mod g_mods[MODS];
static int g_nmods;
/* Each 64 KB of the address space's module (no two share one: Windows maps them so, and the layer's loader its libraries), +1. */
#define PAGE_CACHE 4096
static struct {
    mg_addr page;                      /* +1; 0 free */
    i16 mod;                           /* -1 none */
} g_page[PAGE_CACHE];

static void lower(const char *in, char *out, size_t size)
{
    size_t i;
    for (i = 0; in[i] && i + 1 < size; i++) out[i] = (char)(in[i] >= 'A' && in[i] <= 'Z' ? in[i] + 32 : in[i]);
    out[i] = 0;
}

static u8 host_module_cat(const char *name)
{
    static const char *const graphics[] = { "libglesv2.dll", "libegl.dll", "libgallium_wgl.dll", "libglesv2_mesa.dll", "libegl_mesa.dll",
                                            "d3d11.dll", "d3d12.dll", "d3d10warp.dll", "d3d9.dll", "dxgi.dll", "d3dcompiler_47.dll",
                                            "d2d1.dll", "dwrite.dll", "dcomp.dll" };
    /* (The graphics drivers' user-mode parts: NVIDIA's, AMD's, Intel's, Qualcomm's.) */
    static const char *const drivers[] = { "nvwgf2um", "nvd3dum", "nvldumd", "nvoglv", "amdxx", "atidxx", "aticfx", "igd10", "igd11", "igd12",
                                           "igdumd", "igxelp", "qcdx", "qcgpu", "adreno" };
    char low[48];
    size_t i;
    lower(name, low, sizeof(low));
    if (!strcmp(low, "megler-core.so") || !strcmp(low, "megler.exe") || !strcmp(low, "mg_tests.exe")) return CAT_CORE;
#if defined(__QNXNTO__)
    if (!strncmp(low, "megler-player", 13) || !strncmp(low, "mg_tests", 8)) return CAT_CORE;
    if (!strcmp(low, "libglesv2.so.1") || !strcmp(low, "libegl.so.1") || !strncmp(low, "libglesv2_", 10) || !strncmp(low, "libegl_", 7) || !strncmp(low, "libgsl", 6)) return CAT_GRAPHICS;
#endif
    for (i = 0; i < MG_COUNT(graphics); i++)
        if (!strcmp(low, graphics[i])) return CAT_GRAPHICS;
    for (i = 0; i < MG_COUNT(drivers); i++)
        if (!strncmp(low, drivers[i], strlen(drivers[i]))) return CAT_GRAPHICS;
    return CAT_WINDOWS;
}

static u8 guest_module_cat(const mg_lib *lib)
{
    char low[48];
    if (mg_ld_lib_scope(lib) != 0) return CAT_SERVICE_LIB;
    if (mg_ld_lib_is_runtime(lib)) return CAT_PLATFORM_LIB;
    lower(mg_ld_lib_name(lib), low, sizeof(low));
    /* (The WebView's Chromium is the platform's, whichever loader took it.) */
    if (strstr(low, "webviewchromium") || strstr(low, "monochrome") || strstr(low, "libchrome")) return CAT_PLATFORM_LIB;
    return CAT_APP_LIB;
}

/* The module `pc` is in, -1 for none. Only the sampler's thread asks (its tables are its own). */
static int mod_of(mg_addr pc)
{
    mg_addr page = pc >> 16, base = 0;
    u32 h = (u32)((u64)page * 2654435761u) & (PAGE_CACHE - 1);
    char name[96];
    u8 cat;
    int i;
    if (g_page[h].page == page + 1) return g_page[h].mod;
    name[0] = 0;
    if (mg_ld_is_guest_code(pc)) {
        mg_lib *lib = mg_ld_lib_of((const void *)pc);
        if (!lib) return -1;
        mg_strlcpy(name, mg_ld_lib_name(lib), sizeof(name));
        base = (mg_addr)mg_ld_lib_base(lib);
        cat = guest_module_cat(lib);
    } else if (mg_host_module_at(pc, name, sizeof(name), &base)) {
        cat = host_module_cat(name);
    } else {
        g_page[h].page = page + 1;
        g_page[h].mod = -1;
        return -1;
    }
    for (i = 0; i < g_nmods; i++)
        if (g_mods[i].base == base && !strcmp(g_mods[i].name, name)) break;
    if (i == g_nmods) {
        if (g_nmods == MODS) return -1;
        mg_strlcpy(g_mods[i].name, name, sizeof(g_mods[i].name));
        g_mods[i].base = base;
        g_mods[i].cat = cat;
        g_nmods++;
    }
    g_page[h].page = page + 1;
    g_page[h].mod = (i16)i;
    return i;
}

/* ------------------------------------------------------------------ what was sampled */

/* Bytecode by method: this window's (every mode) and, under cpu-profile, since the start. */
#define METHODS 4096
typedef struct meth_count {
    mg_dvm_method *m;
    u32 interp, compiled;
    u32 interp_coded;                  /* of `interp`, samples taken while the method had compiled code: not warming up */
} meth_count;
static meth_count g_meth[METHODS];
static meth_count *g_meth_all;         /* cpu-profile: DENSE_METHODS of them */
#define DENSE_METHODS 16384
/* cpu-profile: native pcs since the start. */
#define DENSE_PCS 16384
static struct dense_pc {
    mg_addr pc;
    u32 n, main;                       /* all threads'; of them the app's main thread's */
} *g_pcs;
static u32 g_pcs_lost;
/* ... and, on QNX, those in the program's and the system's own code once more by the calls of the program's they were under. */
#define DENSE_PAIRS 16384
#define BY 3
static struct dense_pair { mg_addr by[BY], pc; u32 n; } *g_pairs;

static void meth_add(meth_count *t, u32 slots, mg_dvm_method *m, bool compiled, bool coded)
{
    u32 i = (u32)(((mg_addr)m >> 4) * 2654435761u) & (slots - 1), k;
    for (k = 0; k < 64; k++, i = (i + 1) & (slots - 1)) {
        if (!t[i].m) t[i].m = m;
        if (t[i].m == m) {
            if (compiled) t[i].compiled++;
            else t[i].interp++;
            if (!compiled && coded) t[i].interp_coded++;
            return;
        }
    }
}

static void pc_add(mg_addr pc, bool main)
{
    u32 i = (u32)((u64)(pc >> 1) * 2654435761u) & (DENSE_PCS - 1), k;
    for (k = 0; k < 64; k++, i = (i + 1) & (DENSE_PCS - 1)) {
        if (!g_pcs[i].pc) g_pcs[i].pc = pc;
        if (g_pcs[i].pc == pc) {
            g_pcs[i].n++;
            if (main) g_pcs[i].main++;
            return;
        }
    }
    g_pcs_lost++;
}

static void pair_add(const mg_addr *by, mg_addr pc)
{
    u32 i = (u32)((u64)((by[0] >> 1) ^ (by[1] << 3) ^ (by[2] << 5) ^ (pc << 7)) * 2654435761u) & (DENSE_PAIRS - 1), k;
    for (k = 0; k < 64; k++, i = (i + 1) & (DENSE_PAIRS - 1)) {
        if (!g_pairs[i].pc) {
            memcpy(g_pairs[i].by, by, sizeof(g_pairs[i].by));
            g_pairs[i].pc = pc;
        }
        if (g_pairs[i].pc == pc && !memcmp(g_pairs[i].by, by, sizeof(g_pairs[i].by))) {
            g_pairs[i].n++;
            return;
        }
    }
}

/* A round's samples, put to what they are once no thread is stopped. */
typedef struct pend {
    cpu_rec *r;
    mg_dvm_method *m;                  /* the method a thread of the runtime's ran */
    mg_addr pc;                        /* a stopped thread's, else 0 */
    u8 cat;
    i8 kernel;
    bool coded;                        /* interpreted, its method had compiled code then */
    bool main;                         /* the app's main thread's (mg_cpu_main_thread) */
    bool ready;                        /* QNX: it had no processor just then (mg_thread_where): not among the addresses kept */
    u64 stopped_ns;                    /* how long the thread was stopped for it */
    mg_addr by[BY];                    /* cpu-profile, on QNX: the program's own calls it was in (mg_host_called_from) */
} pend;
#define PENDING 512
static pend g_pend[PENDING];
static int g_npend;
static u32 g_round_waiting, g_round_idle, g_round_stops;
/* Rounds this window, and of them those while instructions were watched (g_dvm.slow: a trace, a step limit, the runtime's
   profile or its count of instructions -- nothing compiled runs then, and bytecode is all interpreted). */
static u32 g_rounds, g_rounds_watched;
static u64 g_round_stopped_ns, g_round_lost_ns;

/* NULL when the round's list is full. */
static pend *pend_add(cpu_rec *r, u8 cat, mg_dvm_method *m, mg_addr pc, int kernel)
{
    pend *p;
    if (g_npend == PENDING) return NULL;
    p = &g_pend[g_npend++];
    p->r = r;
    p->cat = cat;
    p->m = m;
    p->pc = pc;
    p->kernel = (i8)kernel;
    p->coded = false;
    p->main = false;
    p->ready = false;
    p->stopped_ns = 0;
    p->by[0] = 0;
    return p;
}

/*
 * The app's main thread's native code (mg_cpu_main_thread): its samples by module and by place, a place 128 bytes of code --
 * where the time of "their own code" in "hot: the main thread in native methods" goes: the app's library itself, or Megler's
 * code under it (its C library, its locks, its handlers of faults), or Windows' (a fault's dispatch, a system call). Facebook's
 * main thread spent 1.6 s in ten in its libraries' own code as a feed stalled (0.1.0.879), and nothing said whose code it was.
 */
static void *volatile g_main_java;
#define MAIN_PLACES 256
static struct {
    u32 mod[MODS];
    u32 samples, kernel, no_module;
    struct {
        mg_addr at;                    /* the place's first byte +1; 0 free */
        u32 n;
    } place[MAIN_PLACES];
} g_main;

void mg_cpu_main_thread(void *dvm_thread) { g_main_java = dvm_thread; }

static void main_note(mg_addr pc, int kernel, int mod)
{
    const mg_addr at = (pc & ~(mg_addr)127) + 1;
    u32 i = (u32)((u64)(at >> 7) * 2654435761u) & (MAIN_PLACES - 1), k;
    g_main.samples++;
    if (kernel > 0) {
        g_main.kernel++;
        return;
    }
    if (mod < 0) g_main.no_module++;
    else g_main.mod[mod]++;
    for (k = 0; k < 32; k++, i = (i + 1) & (MAIN_PLACES - 1)) {
        if (!g_main.place[i].at) g_main.place[i].at = at;
        if (g_main.place[i].at == at) {
            g_main.place[i].n++;
            return;
        }
    }
}

#if !MG_HOST_WINDOWS && !defined(__QNXNTO__)
/* A native method's own code where the thread cannot be stopped: its binding's library, or the core's C. */
static u8 native_cat(mg_dvm_method *m)
{
    mg_dvm_native_info *nat = m ? m->nat : NULL;
    int mod;
    if (!nat) return CAT_UNSEEN;
    if (nat->native) return CAT_CORE;
    if (!nat->jni) return CAT_UNSEEN;
    mod = mod_of((mg_addr)nat->jni);
    return mod >= 0 ? g_mods[mod].cat : CAT_UNSEEN;
}
#endif

static MG_HOSTCB void round_one(mg_thread *h, void *user)
{
    cpu_rec *r = rec_of(h, C.seeding);
    mg_dvm_thread *j = (mg_dvm_thread *)r->java;
    u8 doing = DVM_DOING_NONE;
    u64 cycles;
    (void)user;
    if (r->role == ROLE_SELF || r->dead) return;
    /* (Its name now: a thread names itself after it starts -- bionic's pthread_setname_np, the shell's.) */
    if (!r->name[0] && mg_thread_name(h)[0]) mg_strlcpy(r->name, mg_thread_name(h), sizeof(r->name));
    if (mg_thread_waiting(h)) {
        g_round_waiting++;
        return;
    }
    /* (Not in a wait of the layer's, but stalled elsewhere since it was last looked at -- a page of a file read in, a
       wait inside Windows' or the driver's code: not running.) */
    cycles = mg_thread_cycles(h);
    if (cycles && cycles == r->cycles_at) {
        g_round_idle++;
        return;
    }
    r->cycles_at = cycles;
    if (r->role == ROLE_GC) {
        pend_add(r, CAT_GC, NULL, 0, -1);
        return;
    }
    if (j) {
        /*
         * What it does and in which method, read while it runs on: a thread calling small methods changes both many times a
         * millisecond, and the method read before what it does and again after differs then -- read again, a few times, so
         * that a call or a return between the two readings does not put one method's time on another (a method interpreted
         * counted as compiled, or as interpreted beside code it never had).
         */
        mg_dvm_method *m = j->running, *again;
        int tries = 0;
        for (;;) {
            doing = j->doing;
            again = j->running;
            if (again == m || ++tries == 4) break;
            m = again;
        }
        m = again;
        switch (doing) {
        case DVM_DOING_INTERP: {
            pend *p = pend_add(r, CAT_INTERP, m, 0, -1);
            /* (Whether it was warming up or interpreted beside its code: an exit, a loop not entered, a call into it not.) */
            if (p && m && m->jit) p->coded = true;
            return;
        }
        case DVM_DOING_COMPILED: pend_add(r, CAT_COMPILED, m, 0, -1); return;
        case DVM_DOING_CALL: pend_add(r, CAT_CALL, NULL, 0, -1); return;
        case DVM_DOING_CLASS: pend_add(r, CAT_CLASS, NULL, 0, -1); return;
        case DVM_DOING_DEX: pend_add(r, CAT_DEX, NULL, 0, -1); return;
        case DVM_DOING_ALLOC: pend_add(r, CAT_ALLOC, NULL, 0, -1); return;
        case DVM_DOING_JNI: pend_add(r, CAT_JNI, NULL, 0, -1); return;
        case DVM_DOING_GC: pend_add(r, CAT_GC, NULL, 0, -1); return;
        case DVM_DOING_JIT: pend_add(r, CAT_JIT, NULL, 0, -1); return;
        /* (A monitor another thread holds is a wait.) */
        case DVM_DOING_MONITOR: g_round_waiting++; return;
        default: break;                /* drawing, a native method, outside Java */
        }
    }
    if (doing == DVM_DOING_GFX) {
        pend_add(r, CAT_DRAWING, NULL, 0, -1);
        return;
    }
#if defined(__QNXNTO__)
    {
        mg_thread_regs regs;
        pend *p;
        const int where = mg_thread_where(h, &regs);
        if (where <= 0) {
            g_round_waiting++;
            return;
        }
        p = pend_add(r, 0, doing == DVM_DOING_NATIVE ? j->running : NULL, MG_CODE_ADDR(regs.pc), -1);
        if (p && j && (void *)j == g_main_java && doing == DVM_DOING_NATIVE) p->main = true;
        if (p) p->ready = where == 1;
        if (p && where == 2 && g_pairs) mg_host_called_from(regs.sp, p->by, BY);
    }
#elif MG_HOST_WINDOWS
    {
        /* Stopped for as long as its pc takes to read; nothing locked meanwhile. */
        mg_thread_regs regs;
        u64 at = mg_time_monotonic_ns();
        if (mg_thread_suspend(h, &regs)) {
            mg_thread_resume(h);
            /*
             * Its count read again: a thread waiting for a core when it was asked to stop ran only to stop (Windows makes it
             * run the stop's call in the kernel), and goes back to waiting for one. Its count as it was before the stop
             * had that run say "it ran" at the next round, which stopped it again, and so at every round while it waited:
             * each time it got a core it could give it up to the stop again (the stops 20 to 30 ms each on average, a round
             * every 25 ms; Facebook on the HP Elite x3, 878).
             */
            r->cycles_at = mg_thread_cycles(h);
            at = mg_time_monotonic_ns() - at;
            g_round_stopped_ns += at;
            g_round_stops++;
            pend *p = pend_add(r, 0, doing == DVM_DOING_NATIVE ? j->running : NULL, MG_CODE_ADDR(regs.pc), regs.kernel);
            if (p) p->stopped_ns = at;
            if (p && j && (void *)j == g_main_java && doing == DVM_DOING_NATIVE) p->main = true;
        }
    }
#else
    /* (Not stopped here: a native method by its binding; an app's own thread, or one native code attached, not seen; the
       core's own threads -- the audio mixer, the render thread, the signals' pump -- Megler's code.) */
    if (doing == DVM_DOING_NATIVE) pend_add(r, native_cat(j->running), NULL, 0, -1);
    else pend_add(r, j || !strcmp(mg_thread_name(h), "guest") ? CAT_UNSEEN : CAT_CORE, NULL, 0, -1);
#endif
}

/* A stop's module among the three its thread's stops found most this window (the least of them gives way). */
static void rec_mod(cpu_rec *r, int mod)
{
    int i, least = 0;
    for (i = 0; i < 3; i++)
        if (r->w_mod[i] == mod) {
            if (r->w_mod_n[i] < 0xFFFF) r->w_mod_n[i]++;
            return;
        }
    for (i = 1; i < 3; i++)
        if (r->w_mod_n[i] < r->w_mod_n[least]) least = i;
    r->w_mod[least] = (i16)mod;
    r->w_mod_n[least] = 1;
}

/*
 * The places in the host's own modules -- Windows' DLLs, Megler.exe, the graphics driver -- the stops found threads in, this
 * window, 16 bytes each: named at the window's end by the module's exports (mg_host_export_near). A thread in a system call
 * is stopped at its stub in ntdll, each call an export of its own: which calls the process's threads were in, where ARM32's
 * Windows does not say whether a stopped thread was in the kernel at all (the HP Elite x3's threads were found in ntdll at
 * 80% of their stops, 0.1.0.886, and nothing said where).
 */
#define PLACES 1024
static struct {
    mg_addr at;                        /* +1; 0 free */
    u32 n;
} g_place[PLACES];
static u32 g_places_lost;

static void place_add(mg_addr pc)
{
    const mg_addr at = (pc & ~(mg_addr)15) + 1;
    u32 i = (u32)((u64)(at >> 4) * 2654435761u) & (PLACES - 1), k;
    for (k = 0; k < 32; k++, i = (i + 1) & (PLACES - 1)) {
        if (!g_place[i].at) g_place[i].at = at;
        if (g_place[i].at == at) {
            g_place[i].n++;
            return;
        }
    }
    g_places_lost++;
}

/* One round: every thread looked at, then its sample put to what it is (no thread stopped by then). */
static void sample_round(void)
{
    int i;
    g_npend = 0;
    g_round_waiting = g_round_idle = g_round_stops = 0;
    g_round_stopped_ns = g_round_lost_ns = 0;
    g_rounds++;
    if (g_dvm.slow) g_rounds_watched++;
    mg_thread_each(round_one, NULL);
    for (i = 0; i < g_npend; i++) {
        pend *p = &g_pend[i];
        if (p->pc) {
            if (p->kernel > 0) {
                p->cat = CAT_KERNEL;
            } else if (mg_dvm_jit_holds(p->pc)) {
                p->cat = CAT_COMPILED;
            } else {
                int mod = mod_of(p->pc);
                p->cat = mod >= 0 ? g_mods[mod].cat : CAT_NO_MODULE;
                if (mod >= 0) {
                    g_mods[mod].n++;
                    g_mods[mod].n_all++;
                    rec_mod(p->r, mod);
                    if (!mg_ld_is_guest_code(p->pc)) place_add(p->pc);
                }
                if (g_pcs && !p->ready) pc_add(p->pc, p->main);
                if (g_pairs && p->by[0] && mod >= 0 && !mg_ld_is_guest_code(p->pc)) pair_add(p->by, p->pc);
            }
            if (p->cat != CAT_KERNEL && p->cat != CAT_WINDOWS) g_round_lost_ns += p->stopped_ns;
            if (p->main) main_note(p->pc, p->kernel, p->kernel > 0 || mg_dvm_jit_holds(p->pc) ? -1 : mod_of(p->pc));
        }
        if (p->m && (p->cat == CAT_INTERP || p->cat == CAT_COMPILED)) {
            meth_add(g_meth, METHODS, p->m, p->cat == CAT_COMPILED, p->coded);
            if (g_meth_all) meth_add(g_meth_all, DENSE_METHODS, p->m, p->cat == CAT_COMPILED, p->coded);
        }
    }
    mg_lock_acquire(&g_lock);
    for (i = 0; i < g_npend; i++) {
        pend *p = &g_pend[i];
        if (p->r->dead) continue;
        if (p->cat < CAT_COUNT) p->r->n[p->cat]++;
        else if (p->cat == CAT_KERNEL) {
            C.w.kernel_samples++;
            C.run.kernel_samples++;
        }
    }
    C.w.samples += (u32)g_npend;
    C.run.samples += (u32)g_npend;
    C.w.waiting += g_round_waiting;
    C.run.waiting += g_round_waiting;
    C.w.idle += g_round_idle;
    C.run.idle += g_round_idle;
    C.w.stops += g_round_stops;
    C.run.stops += g_round_stops;
    C.w.stopped_ns += g_round_stopped_ns;
    C.run.stopped_ns += g_round_stopped_ns;
    C.w.lost_ns += g_round_lost_ns;
    C.run.lost_ns += g_round_lost_ns;
    mg_lock_release(&g_lock);
}

/* ------------------------------------------------------------------ the lines */

static double share(u64 part, u64 of) { return of ? 100.0 * (double)part / (double)of : 0.0; }

/* A span's time split, as a share of the process's `proc` ns in it: the part every line has. */
static size_t split_text(char *out, size_t cap, const cpu_acc *a, u64 proc)
{
    const u64 *c = a->cat;
    const u64 other = proc > a->known ? proc - a->known : 0;
    const u64 runtime = c[CAT_CALL] + c[CAT_CLASS] + c[CAT_DEX] + c[CAT_ALLOC] + c[CAT_JNI];
    const u64 native = c[CAT_APP_LIB] + c[CAT_PLATFORM_LIB] + c[CAT_SERVICE_LIB];
    /* (Short words: a line of the log holds 1024 bytes. docs/PERFORMANCE.md says what each is.) */
    return (size_t)snprintf(out, cap,
                            "bytecode %.1f%% (interpreted %.1f, compiled %.1f), runtime %.1f%% (general calls %.1f, classes %.1f, DEX "
                            "%.1f, allocating %.1f, JNI %.1f), collector %.1f%%, JIT %.1f%%, libraries %.1f%% (app %.1f, platform %.1f, "
                            "services %.1f), Megler %.1f%%, drawing %.1f%%, graphics %.1f%%, Windows %.1f%% (user %.1f, kernel %.1f), "
                            "no module %.1f%%, not seen %.1f%%, not sampled %.1f%%, other threads %.1f%%, profile %.1f%%",
                            share(c[CAT_INTERP] + c[CAT_COMPILED], proc), share(c[CAT_INTERP], proc), share(c[CAT_COMPILED], proc),
                            share(runtime, proc), share(c[CAT_CALL], proc), share(c[CAT_CLASS], proc), share(c[CAT_DEX], proc),
                            share(c[CAT_ALLOC], proc), share(c[CAT_JNI], proc), share(c[CAT_GC], proc), share(c[CAT_JIT], proc),
                            share(native, proc), share(c[CAT_APP_LIB], proc), share(c[CAT_PLATFORM_LIB], proc),
                            share(c[CAT_SERVICE_LIB], proc), share(c[CAT_CORE], proc), share(c[CAT_DRAWING], proc),
                            share(c[CAT_GRAPHICS], proc), share(c[CAT_WINDOWS] + a->kernel, proc), share(c[CAT_WINDOWS], proc),
                            share(a->kernel, proc), share(c[CAT_NO_MODULE], proc), share(c[CAT_UNSEEN], proc),
                            share(a->unsampled, proc), share(other, proc), share(a->self, proc));
}

/*
 * The `top` methods with the most samples of `which` (0 interpreted, 1 compiled), the most first, each at least half a
 * percent of `all`: into `best` (their slots), how many.
 */
static int methods_top(meth_count *t, u32 slots, u32 all, int which, int top, u32 *best_at)
{
    int k, n = 0;
    for (k = 0; k < top; k++) {
        u32 best = 0, i, at_best = 0, c;
        bool taken;
        int q;
        for (i = 0; i < slots; i++) {
            c = which ? t[i].compiled : t[i].interp;
            if (!t[i].m || c <= best) continue;
            for (taken = false, q = 0; q < n; q++) taken |= best_at[q] == i;
            if (!taken) {
                best = c;
                at_best = i;
            }
        }
        if (!best || best * 200 < all) break;
        best_at[n++] = at_best;
    }
    return n;
}

/* "6.1% java/util/HashMap.get, ..." for those, as far as `cap` holds them. */
static void methods_text(char *out, size_t cap, const meth_count *t, const u32 *at_slots, int n, u32 all, int which)
{
    size_t at = 0;
    int k;
    out[0] = 0;
    for (k = 0; k < n && at + 200 < cap; k++) {
        const meth_count *c = &t[at_slots[k]];
        at += mg_put(out + at, cap - at, "%s%.1f%% %s.%s", k ? ", " : "", share(which ? c->compiled : c->interp, all), c->m->cls->name,
                     c->m->name);
    }
}

static void say_methods(int top, int explain)
{
    char text[900];
    u32 i, all = 0, interp = 0, compiled = 0, coded = 0, slots[32];
    mg_dvm_jit_stats j;
    int n, k;
    for (i = 0; i < METHODS; i++) {
        interp += g_meth[i].interp;
        compiled += g_meth[i].compiled;
        coded += g_meth[i].interp_coded;
    }
    all = interp + compiled;
    mg_dvm_jit_census(&j);
    if (all) {
        if (top > 32) top = 32;
        n = methods_top(g_meth, METHODS, all, 0, top, slots);
        methods_text(text, sizeof(text) - 300, g_meth, slots, n, all, 0);
        mg_info("cpu: bytecode, %u samples: interpreted %.0f%% (%.0f with the method's code there), compiled %.0f%%; the JIT %u methods "
                "compiled, %u refused, compiling %.0f ms (the longest %.1f); instructions watched %.0f%% of the time (nothing compiled runs "
                "then); interpreted most: %s",
                (unsigned)all, share(interp, all), share(coded, all), share(compiled, all), (unsigned)j.methods, (unsigned)j.refused,
                (double)j.compile_ns / 1e6, (double)j.compile_longest_ns / 1e6, share(g_rounds_watched, g_rounds), text[0] ? text : "-");
        /* Why the JIT leaves the first of them interpreted: a line each. */
        for (k = 0; k < n && k < explain; k++) {
            const meth_count *c = &g_meth[slots[k]];
            char why[600];
            mg_dvm_jit_explain(c->m, why, sizeof(why));
            mg_info("cpu: interpreted %.1f%% %s.%s%s, %u%% of it with its code there: %s", share(c->interp, all), c->m->cls->name, c->m->name,
                    (c->m->flags & DVM_ACC_NATIVE) ? " (native)" : "", (unsigned)(c->interp ? c->interp_coded * 100 / c->interp : 0), why);
        }
        n = methods_top(g_meth, METHODS, all, 1, top > 4 ? top / 2 : top, slots);
        methods_text(text, sizeof(text), g_meth, slots, n, all, 1);
        if (n) mg_info("cpu: compiled most: %s", text);
    }
    memset(g_meth, 0, sizeof(g_meth));
    g_rounds = g_rounds_watched = 0;
}

static void say_modules(void)
{
    char line[1200];
    u32 all = 0;
    size_t at;
    int i, k;
    bool said[MODS];
    for (i = 0; i < g_nmods; i++) all += g_mods[i].n;
    if (!all) return;
    memset(said, 0, sizeof(said));
    at = (size_t)snprintf(line, sizeof(line), "cpu: code the threads were stopped in, %u samples:", (unsigned)all);
    for (k = 0; k < 12 && at + 80 < sizeof(line); k++) {
        int best = -1;
        for (i = 0; i < g_nmods; i++)
            if (!said[i] && g_mods[i].n && (best < 0 || g_mods[i].n > g_mods[best].n)) best = i;
        if (best < 0 || g_mods[best].n * 100 < all) break;
        said[best] = true;
        at += mg_put(line + at, sizeof(line) - at, "%s %s %.0f%%", k ? "," : "", g_mods[best].name, share(g_mods[best].n, all));
    }
    mg_info("%s", line);
    for (i = 0; i < g_nmods; i++) g_mods[i].n = 0;
}

/*
 * This window's places in the host's modules (place_add), by function where the module exports one at or before the place
 * (ntdll.dll!NtWaitForAlertByThreadId+0x8), else by module and offset (Megler.exe's: the build's map names them): the most
 * first, each at least 1% of the stops.
 */
static void say_places(void)
{
    enum { NAMED = 48 };
    struct {
        char name[72];
        u32 n;
    } named[NAMED];
    int nn = 0, i, k;
    u32 all = 0;
    char line[1000];
    size_t at;
    for (i = 0; i < PLACES; i++) all += g_place[i].n;
    if (all < 10) {
        memset(g_place, 0, sizeof(g_place));
        g_places_lost = 0;
        return;
    }
    /* The busiest places first, NAMED at most, each to its function's name; places of one function add up. */
    for (k = 0; k < 4 * NAMED; k++) {
        u32 best = 0;
        int b = -1, mod, q;
        char name[72], fn[48];
        mg_addr pc, base = 0, fat = 0;
        for (i = 0; i < PLACES; i++)
            if (g_place[i].n > best) {
                best = g_place[i].n;
                b = i;
            }
        if (b < 0 || best * 200 < all) break;
        pc = g_place[b].at - 1;
        g_place[b].n = 0;
        mod = mod_of(pc);
        if (mod >= 0) base = g_mods[mod].base;
        if (mod >= 0 && mg_host_export_near(pc, fn, sizeof(fn), &fat) && pc - fat < 0x4000)
            snprintf(name, sizeof(name), "%s!%s", g_mods[mod].name, fn);
        else if (mod >= 0)
            snprintf(name, sizeof(name), "%s+0x%x", g_mods[mod].name, (unsigned)(pc - base));
        else
            snprintf(name, sizeof(name), "0x%llx", (unsigned long long)pc);
        for (q = 0; q < nn && strcmp(named[q].name, name); q++) {}
        if (q == nn) {
            if (nn == NAMED) continue;
            mg_strlcpy(named[nn].name, name, sizeof(named[nn].name));
            named[nn++].n = 0;
        }
        named[q].n += best;
    }
    at = (size_t)snprintf(line, sizeof(line), "cpu: the places in the host's code the stops found most, of %u stops there (16 bytes each, by "
                                              "the module's exports):", (unsigned)all);
    for (k = 0; k < 14 && at + 90 < sizeof(line); k++) {
        int b = -1;
        for (i = 0; i < nn; i++)
            if (named[i].n && (b < 0 || named[i].n > named[b].n)) b = i;
        if (b < 0 || named[b].n * 100 < all) break;
        at += mg_put(line + at, sizeof(line) - at, "%s %s %.0f%%", k ? "," : "", named[b].name, share(named[b].n, all));
        named[b].n = 0;
    }
    if (!k) at += mg_put(line + at, sizeof(line) - at, " none above 1%%");
    mg_info("%s", line);
    memset(g_place, 0, sizeof(g_place));
    g_places_lost = 0;
}

/*
 * The exceptions raised in the window (mg_host_exception_counts), a second, with what the core's handler made of the
 * commonest: pages flipped between writable and executable, svc instructions made traps, thread-pointer reads at their
 * breakpoints, PLT entries entered in ARM state; and the access violations ART's own fault handler took (its implicit
 * checks: a null reference, a stack overflow; bionic/mg_libc_misc.c, mg_signal_runtime_fault). Said when there were any.
 */
static void say_exceptions(u64 wall)
{
    static u32 was[MG_EXC_KINDS], was_wx, was_svc, was_tpb, was_tpu, was_plt, was_back, was_race, was_heal, was_turns, was_lazy, was_rnull,
        was_rother;
    u32 now[MG_EXC_KINDS], d[MG_EXC_KINDS], wx, svc, tpb, tpu, plt, back, race, heal, turns, lazy, rnull, rother, all = 0;
    const double secs = wall ? (double)wall / 1e9 : 1.0;
    int i;
    mg_host_exception_counts(now);
    wx = mg_core_wx_flips();
    mg_core_trap_counts(&svc, &tpb, &tpu);
    plt = mg_core_plt_rescues();
    mg_mmap_fault_kinds(&back, &race, &heal, &turns, &lazy);
    mg_signal_runtime_counts(&rnull, &rother);
    for (i = 0; i < MG_EXC_KINDS; i++) {
        d[i] = now[i] - was[i];
        all += d[i];
        was[i] = now[i];
    }
    if (all)
        mg_info("cpu: exceptions, %.1f a second: access violations %.1f (pages the layer repaired %.1f: flipped between writable and "
                "executable %.1f, given back by madvise and touched again %.1f, repaired by another thread %.1f, healed %.1f, filled "
                "from their file as touched or copied as written %.1f; ART's own checks %.1f: null references %.1f, stack overflows %.1f), illegal "
                "instructions %.1f, breakpoints %.1f (svc made traps %.1f, thread-pointer reads %.1f and at their use %.1f, PLT entries in "
                "ARM state %.1f), misaligned %.1f, C++ %.1f, interruptions back %.1f, other programs' traffic %.1f, others %.1f",
                all / secs, d[MG_EXC_ACCESS] / secs, (wx - was_wx) / secs, (turns - was_turns) / secs, (back - was_back) / secs,
                (race - was_race) / secs, (heal - was_heal) / secs, (lazy - was_lazy) / secs,
                (rnull - was_rnull + rother - was_rother) / secs, (rnull - was_rnull) / secs, (rother - was_rother) / secs,
                d[MG_EXC_ILLEGAL] / secs, d[MG_EXC_BREAKPOINT] / secs,
                (svc - was_svc) / secs, (tpb - was_tpb) / secs, (tpu - was_tpu) / secs, (plt - was_plt) / secs, d[MG_EXC_ALIGN] / secs,
                d[MG_EXC_CPP] / secs, d[MG_EXC_RESUME] / secs, d[MG_EXC_TRAFFIC] / secs, d[MG_EXC_OTHER] / secs);
    /* (And what became of the signals' interruptions of threads in the app's code, where there were any.) */
    if (d[MG_EXC_RESUME]) {
        char report[640];
        mg_thread_interrupt_report(report, sizeof(report));
        mg_info("cpu: threads interrupted for a signal, since the start: %s; %u of them had taken it themselves by then", report, (unsigned)mg_signals_late());
    }
    was_wx = wx;
    was_back = back;
    was_race = race;
    was_heal = heal;
    was_turns = turns;
    was_lazy = lazy;
    was_rnull = rnull;
    was_rother = rother;
    was_svc = svc;
    was_tpb = tpb;
    was_tpu = tpu;
    was_plt = plt;
}

/* What the memory's calls took since `last` (mg_host_memory_costs); nothing where the host does not say, or they were few and short. */
static void memory_calls_say(const char *what, mg_call_cost last[MG_MEMORY_CALLS])
{
    static const char *const kinds[MG_MEMORY_CALLS] = { "addresses asked about", "taken", "given back", "protected otherwise", "views made and unmade" };
    mg_call_cost now[MG_MEMORY_CALLS];
    char line[400];
    size_t at = 0;
    u64 ns = 0;
    u32 n = 0;
    int k;
    mg_host_memory_costs(now);
    for (k = 0; k < MG_MEMORY_CALLS; k++) {
        n += now[k].n - last[k].n;
        ns += now[k].ns - last[k].ns;
    }
    if (n < 200 && ns < 50000000ull) return;
    line[0] = 0;
    for (k = 0; k < MG_MEMORY_CALLS && at + 70 < sizeof(line); k++)
        at += mg_put(line + at, sizeof(line) - at, "%s%u %s in %.3f s", at ? "; " : "", (unsigned)(now[k].n - last[k].n), kinds[k], (double)(now[k].ns - last[k].ns) / 1e9);
    mg_info("cpu: the memory's calls%s: %s", what, line);
    memcpy(last, now, sizeof(now));
}

/*
 * The pages touched that were not in the process's working set, whatever brought them there: the first touch of memory, a page
 * of a file, one Windows had taken away or compressed. On a phone of 1 GB half of the main thread's time as an app starts is the
 * kernel's (a Lumia 735, 0.1.0.989), and few of its stops are in a system call.
 */
static void faults_say(const char *what, u64 *was, u64 wall)
{
    const u64 now = mg_mem_page_faults(), n = now - *was;
    if (now && n >= 1000) mg_info("cpu: page faults%s: %llu, %.0f a second", what, (unsigned long long)n, wall ? (double)n * 1e9 / (double)wall : 0.0);
    *was = now;
}

/* A thread as the lines of the busiest name it: its Java name, else its host name, else its kind. */
static void top_name(const top_thread *t, char *out, size_t cap)
{
    char name[48];
    u32 id = 0;
    name[0] = 0;
    if (t->h && t->java && mg_dvm_thread_name_of_host(t->h, name, sizeof(name), &id) && name[0]) {
        snprintf(out, cap, "\"%s\"", name);
        return;
    }
    if (t->name[0]) snprintf(out, cap, "%s", t->name);
    else snprintf(out, cap, "%s", t->java ? "a Java thread" : "a native thread");
    if (!t->h) mg_strlcpy(out + strlen(out), " (ended)", cap - strlen(out));
}

#if defined(__APPLE__)
/*
 * A thread of the busiest that runs a service's own libraries and next to nothing else is let run at the lowest priority, as
 * place_observer (bionic/mg_bionic.c) has it on Windows: on Android it is another process's work, Google Play services'. Its
 * DroidGuard took 25 to 50% of one of an iPad 2's two cores for as long as Reddit or Google Play was open. One that runs
 * other code again goes back to the level it had. (A thread's record outlives it on this host, mg_thread_detach.)
 */
static struct { mg_thread *h; int was; } g_lowered[TOP_THREADS];

static void services_lowered(u64 wall)
{
    int k, i;
    for (k = 0; k < g_ntop; k++) {
        const top_thread *t = &g_top[k];
        char name[64];
        u32 all = 0;
        if (!t->h) continue;
        for (i = 0; i < CAT_COUNT; i++) all += t->n[i];
        for (i = 0; i < TOP_THREADS && g_lowered[i].h != t->h; i++) {}
        if (i < TOP_THREADS) {
            if (t->n[CAT_SERVICE_LIB] * 2 >= all) continue;
            mg_thread_set_priority(t->h, g_lowered[i].was);
            g_lowered[i].h = NULL;
            continue;
        }
        if (all < 20 || t->n[CAT_SERVICE_LIB] * 10 < all * 8 || (t->user + t->kernel) * 10 < wall) continue;
        for (i = 0; i < TOP_THREADS && g_lowered[i].h; i++) {
            char gone[24];
            if (!mg_thread_name_if_live(g_lowered[i].h, gone, sizeof(gone))) break;
        }
        if (i == TOP_THREADS) break;
        g_lowered[i].h = t->h;
        g_lowered[i].was = mg_thread_priority(t->h, NULL);
        top_name(t, name, sizeof(name));
        mg_info("cpu: %s runs a service's libraries alone: at the lowest priority from here on (it was at %d)", name, g_lowered[i].was);
        mg_thread_set_priority(t->h, -2);
    }
}
#endif

/*
 * The window's busiest threads (top_take): each its share of a core, the kernel's part of it, how many times a second it
 * came out of a wait, and what its samples found it doing most; then the threads that woke most, with what the latest of
 * them waits on now -- what keeps a process busy that has nothing to do. Two lines at most each.
 */
static void say_threads(u64 wall)
{
    static const char *const cats[CAT_COUNT] = { "interpreted", "compiled", "general calls", "classes", "DEX", "allocating", "JNI",
                                                 "collector", "JIT", "app's libraries", "platform's libraries", "services' libraries",
                                                 "Megler", "drawing", "graphics", "Windows", "no module", "not seen" };
    char line[1000], name[64];
    size_t at;
    int k, part = 0;
    const double secs = wall ? (double)wall / 1e9 : 1.0;
    if (!g_ntop && !g_nwoke) return;
#if defined(__APPLE__)
    services_lowered(wall);
#endif
    at = (size_t)snprintf(line, sizeof(line), "cpu: the busiest threads of %u, by their time in %.1f s:", (unsigned)g_threads_seen, secs);
    for (k = 0; k < g_ntop; k++) {
        const top_thread *t = &g_top[k];
        char what[160];
        size_t w = 0;
        u32 all = 0, i, b1 = CAT_COUNT, b2 = CAT_COUNT;
        if ((t->user + t->kernel) * 200 < wall) break;
        for (i = 0; i < CAT_COUNT; i++) {
            all += t->n[i];
            if (t->n[i] && (b1 == CAT_COUNT || t->n[i] > t->n[b1])) b1 = i;
        }
        for (i = 0; i < CAT_COUNT; i++)
            if (i != b1 && t->n[i] && (b2 == CAT_COUNT || t->n[i] > t->n[b2])) b2 = i;
        what[0] = 0;
        if (b1 < CAT_COUNT) w += mg_put(what + w, sizeof(what) - w, "; %s %.0f%%", cats[b1], share(t->n[b1], all));
        if (b2 < CAT_COUNT && t->n[b2] * 10 >= all) w += mg_put(what + w, sizeof(what) - w, ", %s %.0f%%", cats[b2], share(t->n[b2], all));
        if (t->mod >= 0 && t->mod < g_nmods) w += mg_put(what + w, sizeof(what) - w, " (%s)", g_mods[t->mod].name);
        top_name(t, name, sizeof(name));
        if (at + strlen(name) + strlen(what) + 80 > sizeof(line)) {
            mg_info("%s", line);
            if (++part == 2) break;
            at = (size_t)snprintf(line, sizeof(line), "cpu: the busiest threads, on:");
        }
        at += mg_put(line + at, sizeof(line) - at, "%s %s %.1f%% of a core (kernel %.1f), %.0f wakes/s%s", k ? " |" : "", name,
                     share(t->user + t->kernel, wall), share(t->kernel, wall), (double)t->wakes / secs, what);
    }
    if (part < 2 && k) mg_info("%s", line);
    at = (size_t)snprintf(line, sizeof(line), "cpu: wakes, %.0f a second on all threads; the threads that woke most:", (double)g_wakes_all / secs);
    for (k = 0; k < g_nwoke; k++) {
        const top_thread *t = &g_woke[k];
        char waits[200];
        mg_thread_wait w;
        waits[0] = 0;
        if ((double)t->wakes / secs < 1.0) break;
        top_name(t, name, sizeof(name));
        /* What it waits on now, if it is waiting: the kind, and what the waiter said or the lock's name. */
        if (t->h) {
            bool live;
            char host_name[24];
            live = mg_thread_name_if_live(t->h, host_name, sizeof(host_name));
            if (live && mg_thread_wait_of(t->h, &w)) {
                static const char *const kinds[] = { "-", "a lock", "a condition", "a futex", "a sleep", "a join" };
                char mod[48];
                mg_addr base = 0;
                size_t q = (size_t)snprintf(waits, sizeof(waits), ", now in %s", w.kind >= 0 && w.kind <= MG_WAIT_JOIN ? kinds[w.kind] : "a wait");
                if (w.what) q += mg_put(waits + q, sizeof(waits) - q, " (%s)", w.what);
                if (w.from && mg_host_module_at((mg_addr)w.from, mod, sizeof(mod), &base))
                    snprintf(waits + q, sizeof(waits) - q, " from %s+0x%x", mod, (unsigned)((mg_addr)w.from - base));
            }
        }
        if (at + strlen(name) + strlen(waits) + 60 > sizeof(line)) break;
        at += mg_put(line + at, sizeof(line) - at, "%s %s %.0f/s (%.1f%% of a core)%s", k ? " |" : "", name, (double)t->wakes / secs,
                     share(t->user + t->kernel, wall), waits);
    }
    mg_info("%s", line);
}

/* The main thread's native code this window (main_note): by module, then the places sampled most, each module+offset. */
static void say_main(void)
{
    char line[1000];
    size_t at;
    int i, k;
    bool said[MODS];
    const u32 all = g_main.samples;
    if (all < 10) {
        memset(&g_main, 0, sizeof(g_main));
        return;
    }
    memset(said, 0, sizeof(said));
    at = (size_t)snprintf(line, sizeof(line), "cpu: the main thread's native code, %u samples (stopped in native methods):", (unsigned)all);
    for (k = 0; k < 8 && at + 80 < sizeof(line); k++) {
        int best = -1;
        for (i = 0; i < g_nmods; i++)
            if (!said[i] && g_main.mod[i] && (best < 0 || g_main.mod[i] > g_main.mod[best])) best = i;
        if (best < 0 || g_main.mod[best] * 100 < all) break;
        said[best] = true;
        at += mg_put(line + at, sizeof(line) - at, "%s %s %.0f%%", k ? "," : "", g_mods[best].name, share(g_main.mod[best], all));
    }
    if (g_main.kernel) at += mg_put(line + at, sizeof(line) - at, ", in the kernel %.0f%%", share(g_main.kernel, all));
    if (g_main.no_module) at += mg_put(line + at, sizeof(line) - at, ", no module %.0f%%", share(g_main.no_module, all));
    at += mg_put(line + at, sizeof(line) - at, "; the places sampled most (128 bytes each):");
    for (k = 0; k < 10 && at + 90 < sizeof(line); k++) {
        u32 best = 0;
        int b = -1, mod;
        for (i = 0; i < MAIN_PLACES; i++)
            if (g_main.place[i].n > best) {
                best = g_main.place[i].n;
                b = i;
            }
        if (b < 0 || best * 100 < all) break;
        mod = mod_of(g_main.place[b].at - 1);
        if (mod >= 0)
            at += mg_put(line + at, sizeof(line) - at, "%s %s+0x%x %.0f%%", k ? "," : "", g_mods[mod].name,
                         (unsigned)(g_main.place[b].at - 1 - g_mods[mod].base), share(best, all));
        else
            at += mg_put(line + at, sizeof(line) - at, "%s 0x%llx %.0f%%", k ? "," : "", (unsigned long long)(g_main.place[b].at - 1),
                         share(best, all));
        g_main.place[b].n = 0;
    }
    if (!k) at += mg_put(line + at, sizeof(line) - at, " none above 1%%");
    mg_info("%s", line);
    memset(&g_main, 0, sizeof(g_main));
}

/* cpu-profile: LocalState\cpu-profile.txt, every method and every native pc sampled since the start, the main thread's once more by themselves; and as they were at the app's
   first frame, in cpu-profile-start.txt: what the start was. */
static void dense_file(const char *name, double seconds)
{
    size_t cap = 4096 + (size_t)DENSE_METHODS * 160 + (size_t)DENSE_PCS * 128 + (g_pairs ? (size_t)DENSE_PAIRS * 128 : 0), at = 0;
    char *file, path[700];
    u32 i, pcs = 0, mains = 0;
    int of_main, k;
    if (!g_meth_all || !g_pcs) return;
    file = (char *)malloc(cap);
    if (!file) return;
    for (i = 0; i < DENSE_PCS; i++) {
        pcs += g_pcs[i].n;
        mains += g_pcs[i].main;
    }
    at += mg_put(file + at, cap - at, "# Megler cpu-profile, %.0f s after it began: bytecode sampled by method (\"method interpreted "
                                      "interpreted-with-its-code compiled class.name signature\"), native code by address (module, offset in it, count) as tools/profile-names.py "
                                      "reads them\n", seconds);
    for (i = 0; i < DENSE_METHODS && at + 400 < cap; i++)
        if (g_meth_all[i].m)
            at += mg_put(file + at, cap - at, "method %u %u %u %s.%s %s\n", (unsigned)g_meth_all[i].interp, (unsigned)g_meth_all[i].interp_coded,
                         (unsigned)g_meth_all[i].compiled, g_meth_all[i].m->cls->name, g_meth_all[i].m->name, g_meth_all[i].m->sig);
    for (of_main = 0; of_main < 2; of_main++) {
        if (of_main) at += mg_put(file + at, cap - at, "thread 1 \"the main thread\" samples %u waits 0 unknown 0\n", (unsigned)mains);
        else at += mg_put(file + at, cap - at, "thread 0 \"all threads\" samples %u waits 0 unknown 0\n", (unsigned)(pcs + g_pcs_lost));
        for (i = 0; i < DENSE_PCS && at + 128 < cap; i++) {
            const u32 n = of_main ? g_pcs[i].main : g_pcs[i].n;
            int mod;
            if (!g_pcs[i].pc || !n) continue;
            mod = mod_of(g_pcs[i].pc);
            if (mod < 0) {
                /* (ART's code compiled ahead of time by its file and offset in it, its JIT's by the name of its memory.) */
                char named[160];
                u64 off = 0;
                if (mg_mmap_named_at((const void *)g_pcs[i].pc, named, sizeof(named), &off))
                    at += mg_put(file + at, cap - at, "run %s 0x%llx %u\n", named, (unsigned long long)off, (unsigned)n);
                else at += mg_put(file + at, cap - at, "run ? 0x%llx %u\n", (unsigned long long)g_pcs[i].pc, (unsigned)n);
            }
            else at += mg_put(file + at, cap - at, "run %s 0x%x %u\n", g_mods[mod].name, (unsigned)(g_pcs[i].pc - g_mods[mod].base), (unsigned)n);
        }
    }
    for (i = 0; g_pairs && i < DENSE_PAIRS && at + 200 < cap; i++) {
        const int by = g_pairs[i].n ? mod_of(g_pairs[i].by[0]) : -1, in = by >= 0 ? mod_of(g_pairs[i].pc) : -1;
        if (in < 0) continue;
        at += mg_put(file + at, cap - at, "under %s", g_mods[by].name);
        for (k = 0; k < BY; k++) at += mg_put(file + at, cap - at, "%s0x%x", k ? "," : " ", (unsigned)(g_pairs[i].by[k] ? g_pairs[i].by[k] - g_mods[by].base : 0));
        at += mg_put(file + at, cap - at, " %s 0x%x %u\n", g_mods[in].name, (unsigned)(g_pairs[i].pc - g_mods[in].base), (unsigned)g_pairs[i].n);
    }
    snprintf(path, sizeof(path), "%s/%s", megler_data_dir(), name);
    if (!mg_file_write_all(path, file, at)) mg_info("cpu: %s could not be written", path);
    free(file);
}

static void say_window(const char *what, const cpu_acc *a, u64 wall, u64 proc)
{
    char text[2400];
    int cores = mg_cpu_count();
    split_text(text, sizeof(text), a, proc);
    mg_info("cpu: %s%.1f s, the process %.2f of %d cores (%.0f%%): %s; %u samples, %u in the kernel, %u waiting, %u stalled; the profile's "
            "thread %.2f%% of a core, threads stopped %.3f%% of the time (%u stops), %.3f%% in code of their own",
            what, (double)wall / 1e9, wall ? (double)proc / (double)wall : 0.0, cores, wall ? 100.0 * (double)proc / (double)wall / cores : 0.0, text,
            (unsigned)a->samples, (unsigned)a->kernel_samples, (unsigned)a->waiting, (unsigned)a->idle, share(a->self, wall),
            share(a->stopped_ns, wall), (unsigned)a->stops, share(a->lost_ns, wall));
}

static void files_seen(struct files_seen *now)
{
    mg_host_call_costs(now->call);
    now->from_roots = mg_path_from_roots();
}

/*
 * What the app's files took since `last` (mg_host_call_costs): each kind's count, its time in all, and the time half of them
 * took less than. Not said, and kept for the next line, while they are few and short.
 */
static void files_say(const char *what, struct files_seen *last)
{
    static const char *const kinds[MG_CALLS] = { "paths asked about", "with nothing there", "files opened", "renamed or removed", "written out to the disk" };
    struct files_seen now;
    char line[600], most[1300];
    size_t at = 0;
    u64 ns = 0;
    u32 n = 0;
    int k, i;
    files_seen(&now);
    for (k = 0; k < MG_CALLS; k++) {
        n += now.call[k].n - last->call[k].n;
        ns += now.call[k].ns - last->call[k].ns;
    }
    if (n < 50 && ns < 50000000ull) return;
    line[0] = 0;
    for (k = 0; k < MG_CALLS && at + 120 < sizeof(line); k++) {
        const u32 of = now.call[k].n - last->call[k].n;
        u32 so_far = 0;
        if (!of) continue;
        for (i = 0; i < 15 && (so_far += now.call[k].under[i] - last->call[k].under[i]) * 2 < of; i++) {}
        at += mg_put(line + at, sizeof(line) - at, "%s%u %s in %.2f s, half of them %s %.2f ms", at ? "; " : "", (unsigned)of, kinds[k],
                     (double)(now.call[k].ns - last->call[k].ns) / 1e9, i < 15 ? "under" : "over", 0.008 * (double)(1u << (i < 15 ? i : 14)));
    }
    mg_host_opened_most(most, sizeof(most), 5);
    mg_info("cpu: the files' calls%s: %s; %u of the first three from a folder kept open (the flag whole-paths: none); opened most: %s", what, line,
            (unsigned)(now.from_roots - last->from_roots), most);
    *last = now;
}

/* The files' calls one by one, with their threads (the flag trace-start). */
typedef struct named { u32 id, n; char name[24]; } named;
static void MG_HOSTCB thread_named(mg_thread *t, void *user)
{
    named *all = (named *)user;
    if (all->n >= 200) return;
    all[++all->n].id = mg_thread_number(t);
    snprintf(all[all->n].name, sizeof(all->name), "%s", mg_thread_name(t));
}

static void calls_say(void)
{
    named *all;
    char line[200];
    u32 i, k, id;
    if (!mg_host_call_kept(0, &id, line, sizeof(line)) || !(all = (named *)calloc(201, sizeof(*all)))) return;
    mg_thread_each(thread_named, all);
    for (i = 0; mg_host_call_kept(i, &id, line, sizeof(line)); i++) {
        for (k = 1; k <= all->n && all[k].id != id; k++) {}
        mg_info("files: thread %u (%s) %s", (unsigned)id, k <= all->n ? all[k].name : "one that is no more, or not started here", line);
    }
    free(all);
}

/* What the app's databases read, wrote and waited for the disk for since they were last said. */
static void databases_say(void)
{
    static const char *const kinds[MG_SQLITE_KINDS] = { "the app's own", "their logs", "shared ones" };
    mg_sqlite_cost now[MG_SQLITE_KINDS];
    char line[600];
    size_t at = 0;
    u32 n = 0;
    int k;
    mg_sqlite_costs(now);
    for (k = 0; k < MG_SQLITE_KINDS; k++) n += now[k].reads - C.databases[k].reads + now[k].writes - C.databases[k].writes;
    if (n < 50) return;
    line[0] = 0;
    for (k = 0; k < MG_SQLITE_KINDS && at + 190 < sizeof(line); k++) {
        const mg_sqlite_cost *a = &C.databases[k], *b = &now[k];
        if (b->reads == a->reads && b->writes == a->writes && b->syncs == a->syncs) continue;
        at += mg_put(line + at, sizeof(line) - at, "%s%s: %u read in %.2f s and %u pages that came with them, %u written, waited for the disk %u times, %.2f s", at ? "; " : "", kinds[k],
                     (unsigned)(b->reads - a->reads), (double)(b->read_us - a->read_us) / 1e6, (unsigned)(b->ahead - a->ahead), (unsigned)(b->writes - a->writes),
                     (unsigned)(b->syncs - a->syncs), (double)(b->sync_us - a->sync_us) / 1e6);
    }
    mg_info("cpu: the databases: %s", line);
    memcpy(C.databases, now, sizeof(now));
}

/* The window closed: its threads' time counted and said, and what bytecode and native code it sampled most. */
/*
 * What the profile takes itself, bounded: its rounds twice as far apart once they took more than a hundredth of a core in the
 * window before, up to eight times, and closer again below a third of that. An app of 62 threads, a few of them always in some
 * slow system call, was looked at 40 times a second for 4.5% of a core while it stood still (Instagram Lite on the HP Elite x3,
 * 0.1.0.980). And an app at rest, below 15% of a core, is said once a minute, or as soon as it has used three seconds more.
 * Neither under the flag cpu-profile.
 */
#define OWN_MOST_PERCENT 1.0
#define REST_NS 60000000000ull
#define WOKEN_NS 3000000000ull
static void own_share(u64 self, u64 proc, u64 window)
{
    const double own = window ? 100.0 * (double)self / (double)window : 0.0;
    if (C.dense || window < 1000000000ull) return;
    if (own > OWN_MOST_PERCENT && C.stretch < 8) C.stretch *= 2;
    else if (own < OWN_MOST_PERCENT / 3 && C.stretch > 1) C.stretch /= 2;
    C.still = proc * 100 < window * 15;
}

static void close_window(void)
{
    const u64 now = mg_time_monotonic_ns(), proc = mg_process_cpu_ns();
    cpu_acc w;
    int i;
    account_all(true);
    mg_lock_acquire(&g_lock);
    w = C.w;
    memset(&C.w, 0, sizeof(C.w));
    mg_lock_release(&g_lock);
    own_share(w.self, proc > C.w_proc ? proc - C.w_proc : 0, now - C.w_began);
    if (C.lines++ < 2000) {
        say_window("", &w, now - C.w_began, proc > C.w_proc ? proc - C.w_proc : 0);
        say_methods(C.dense ? 16 : 8, C.dense ? 16 : 4);
        say_modules();
        say_places();
        say_threads(now - C.w_began);
        say_exceptions(now - C.w_began);
        faults_say("", &C.faults, now - C.w_began);
        memory_calls_say("", C.memory);
        files_say("", &C.files);
        databases_say();
        {
            char heap[260];
            mg_heap_look_after(mg_run_paused(), heap, sizeof(heap));
            if (heap[0]) mg_info("cpu: the heap: %s", heap);
            {
                char held[420];
                mg_mem_lock_most(held, sizeof(held), 4);
                if (held[0]) mg_info("cpu: the mappings' lock was held: %s", held);
            }
        }
        {
            /*
             * The cores' clocks as the window ends, measured on each (what a running thread gets there), and Windows' own
             * figures beside them: a limit under the highest may be the phone holding them back (heat, the battery), or
             * only the power scheme's lowest allowed, which some phones give as the clock now. The measure keeps each core
             * busy for a moment, a fifth of a second in all: once a minute after the first, and not for an app at rest.
             */
            char clocks[1600], power[200], busy[400];
            if (C.dense || !C.clocks_at || (!C.still && now - C.clocks_at >= REST_NS)) {
                C.clocks_at = now;
                if (mg_host_core_clocks(clocks, sizeof(clocks)))
                    mg_info("cpu: the cores' clocks, measured on each (Windows' own now/limit/highest beside): %s", clocks);
            }
            /*
             * And what holds them back: the battery, Windows' battery saver, the cores Windows has parked, and each core's
             * busy share of the window, every process's (Windows says which core ran how much, not whose). At 15-17 % the HP
             * Elite x3 had its fast cores parked all morning and Spotify's compile took twice as long (0.1.0.954, 957).
             */
            if (mg_host_power_state(power, sizeof(power)) | mg_host_core_busy(busy, sizeof(busy)))
                mg_info("cpu: Windows' power: %s%s%s", power[0] ? power : "not known", busy[0] ? "; the cores busy in the window (every process): " : "",
                        busy);
        }
        say_main();
    } else {
        memset(g_place, 0, sizeof(g_place));
    }
    if (C.dense) dense_file("cpu-profile.txt", (double)(now - C.began) / 1e9);
    C.w_began = now;
    C.w_proc = proc;
    /* (Addresses that were in no module are looked at again: a library may have been loaded there since.) */
    for (i = 0; i < PAGE_CACHE; i++)
        if (g_page[i].mod < 0) g_page[i].page = 0;
}

/* ------------------------------------------------------------------ the app's start */

bool mg_cpu_marked(int step) { return step >= 0 && step < MG_CPU_STEPS && C.marked[step] != 0; }

void mg_cpu_mark(int step)
{
    static const char *const names[MG_CPU_STEPS] = { "the runtime", "DEX files", "natives", "AppRunner.run", "the Application", "onCreate",
                                                     "onCreate returned", "the first activity", "layout", "draw", "the first frame" };
    char steps[600], text[700];
    size_t at = 0;
    u64 now;
    int i;
    if (C.state != 1 || step < 0 || step >= MG_CPU_STEPS || mg_atomic_xchg(&C.marked[step], 1)) return;
    now = mg_time_monotonic_ns();
    C.mark_at[step] = now - C.began;
    C.mark_cpu[step] = mg_thread_cpu_ns(NULL);
    if (step != MG_CPU_FIRST_FRAME) return;
    /*
     * The first frame: the time to it, its steps, the main thread's processor time from AppRunner.run on, and the process's
     * time split as the windows' are, from the session's start.
     */
    account_all(C.starting);
    mg_lock_acquire(&g_lock);
    C.start = C.run;
    mg_lock_release(&g_lock);
    steps[0] = 0;
    for (i = 0; i < MG_CPU_FIRST_FRAME; i++)
        if (C.marked[i] && at + 40 < sizeof(steps))
            at += mg_put(steps + at, sizeof(steps) - at, "%s%s %.2f", at ? ", " : "", names[i], (double)C.mark_at[i] / 1e9);
    split_text(text, sizeof(text), &C.start, mg_process_cpu_ns() - C.proc_began);
    {
        u64 ns[DVM_DOING_COUNT];
        mg_dvm_stats s;
        mg_dvm_jit_stats j;
        const u64 proc = mg_process_cpu_ns() - C.proc_began;
        mg_dvm_doing_totals(ns);
        mg_dvm_get_stats(&s);
        mg_dvm_jit_census(&j);
        mg_info("cpu: startup: the first frame %.2f s after the session began, the steps at (s) %s; the main thread busy %.2f s from "
                "AppRunner.run; timed on the runtime's threads: class loading %.2f s, DEX files %.2f s, the collector %.2f s, the JIT %.2f s; "
                "%u classes linked, %u initialised, %u methods compiled",
                (double)C.mark_at[step] / 1e9, steps[0] ? steps : "none said",
                C.marked[MG_CPU_MAIN] ? (double)(C.mark_cpu[step] - C.mark_cpu[MG_CPU_MAIN]) / 1e9 : 0.0, (double)ns[DVM_DOING_CLASS] / 1e9,
                (double)ns[DVM_DOING_DEX] / 1e9, (double)ns[DVM_DOING_GC] / 1e9, (double)ns[DVM_DOING_JIT] / 1e9, (unsigned)s.classes_linked,
                (unsigned)s.classes_initialised, (unsigned)j.methods);
        mg_info("cpu: startup's time, the process %.2f s of processor time to the first frame: %s", (double)proc / 1e9, text);
    }
    files_say(" up to the first frame", &C.files_began);
    if (C.starting) {
        say_threads(C.mark_at[step]);
        calls_say();
    }
    faults_say(" up to the first frame", &C.faults_began, C.mark_at[step]);
    memory_calls_say(" up to the first frame", C.memory_began);
#if defined(__QNXNTO__)
    {
        u32 answered = 0, listed = 0;
        mg_path_known_counts(&answered, &listed);
        mg_info("cpu: %u questions about paths answered by heart up to the first frame, for %u folders read", (unsigned)answered, (unsigned)listed);
    }
#endif
    /*
     * And the addresses then, the app's own process started (bionic/mg_libc_mem.c, mg_mmap_census_line), by the sampler's thread at its
     * next round: they are gone through a region at a time, 30 to 70 ms on the HP Elite x3, which every app's first picture waited for.
     */
    mg_atomic_xchg(&C.census, 1);
}

/* ------------------------------------------------------------------ the sampler */

/* With g_work held. */
static void run_end(void)
{
    const u64 now = mg_time_monotonic_ns(), proc = mg_process_cpu_ns();
    cpu_acc run;
    if (mg_atomic_xchg(&C.ended, 1)) return;
    close_window();
    mg_lock_acquire(&g_lock);
    run = C.run;
    mg_lock_release(&g_lock);
    say_window("the whole run, ", &run, now - C.began, proc - C.proc_began);
}

static MG_HOSTCB void seed_one(mg_thread *h, void *user)
{
    (void)user;
    rec_of(h, true);
}

static MG_HOSTCB void sampler(void *arg)
{
    u64 next;
    (void)arg;
    C.self = mg_thread_current();
    /*
     * Above every thread it stops: a thread outside Java is stopped while its pc is read, and stays stopped until this
     * thread runs again to let it go. At normal priority, with the app's busy threads above normal on every core, that was
     * a wait for a core of its own: on the HP Elite x3 (Facebook flinging its feed, 0.1.0.877) the stops added up to 50 to
     * 87% of the time, 12 to 37 ms a stop -- the render thread in its present and the main thread in the app's native
     * methods among the threads stopped. (A stop of a thread inside a system call lasts until the call returns; the thread
     * loses nothing meanwhile, and is let go as soon as it has stopped.) Its own work is a few microseconds a thread every
     * 25 ms.
     */
    mg_thread_set_priority(NULL, 3);
    mg_thread_set_leave_hook(on_leave);
    /* (The threads there now: their time so far is before the profile.) */
    C.seeding = true;
    mg_thread_each(seed_one, NULL);
    C.seeding = false;
    C.w_began = mg_time_monotonic_ns();
    C.w_proc = mg_process_cpu_ns();
    next = C.w_began + C.window_ns;
    for (;;) {
        u64 now;
        /*
         * An app not on the screen and not heard is looked at once a second (as the Java driver's sampler rests:
         * mg_java.c, hot_rests), and said once a minute.
         */
        const bool rests = mg_run_paused() && !mg_audio_heard_within(10000);
        /*
         * And a round that found no thread running is followed by the next 100 ms later, not 25 (not with cpu-profile): an idle
         * app's process was woken forty times a second to find every thread waiting. A thread's time is shared among its own
         * samples in their proportions (account), so rounds further apart cost the shares nothing but grain.
         */
        const bool quiet = !C.dense && g_npend == 0;
        u64 period = C.period_ns * C.stretch;
        /*
         * And what a round took from threads that were running code of their own is a fiftieth of the time to the next at most.
         * A stop is a third of a millisecond where a core is free; with every core busy, as an app starts, the thread waits for one
         * to be stopped on and for one to go on: 1.4 to 4 ms a stop over the first twenty seconds of twelve apps on the HP Elite
         * x3 (0.1.0.989; those stopped in system calls, who lose nothing, among them), 40 times a second of every busy thread.
         */
        if (!C.dense && g_round_lost_ns * 50 > period) period = g_round_lost_ns * 50 > 1000000000ull ? 1000000000ull : g_round_lost_ns * 50;
        mg_run_timer_check();
        mg_sleep_ns(rests ? 1000000000ull : quiet && period < 100000000ull ? 100000000ull : period);
        mg_lock_acquire(&g_work);
        if (C.ended || mg_run_over()) {
            run_end();
            mg_lock_release(&g_work);
            return;
        }
        sample_round();
        now = mg_time_monotonic_ns();
        if (now >= next || (C.still && !rests && now - C.w_began >= C.window_ns && mg_process_cpu_ns() - C.w_proc >= WOKEN_NS)) {
            close_window();
            next = now + (rests || C.still ? REST_NS : C.window_ns);
        }
        mg_lock_release(&g_work);
        if (C.census && mg_atomic_xchg(&C.census, 0)) {
            mg_mmap_census_line("at the app's first frame");
            if (C.dense) dense_file("cpu-profile-start.txt", (double)C.mark_at[MG_CPU_FIRST_FRAME] / 1e9);
        }
    }
}

void mg_cpu_start(void)
{
    const char *env = getenv("MEGLER_CPU");
    mg_thread *t;
    if (mg_atomic_cas(&C.state, 0, 2) != 0) return;
    if ((env && !strcmp(env, "off")) || mg_flag("no-cpu")) {
        mg_info("cpu: the processor's profile is off (the flag no-cpu)");
        return;
    }
    C.dense = (env && !strcmp(env, "dense")) || mg_flag("cpu-profile");
    C.period_ns = C.dense ? 5000000ull : mg_compile_only() ? 200000000ull : 25000000ull;
    C.window_ns = C.dense ? 10000000000ull : 20000000000ull;
    C.stretch = 1;
    if (C.dense) {
        g_meth_all = (meth_count *)mg_alloc(sizeof(meth_count) * DENSE_METHODS);
        g_pcs = (struct dense_pc *)mg_alloc(sizeof(struct dense_pc) * DENSE_PCS);
#if defined(__QNXNTO__)
        g_pairs = (struct dense_pair *)mg_alloc(sizeof(struct dense_pair) * DENSE_PAIRS);
#endif
    }
    C.began = mg_time_monotonic_ns();
    C.proc_began = mg_process_cpu_ns();
    files_seen(&C.files_began);
    if ((C.starting = mg_flag("trace-start")) != false) mg_host_calls_keep(6000);
    C.files = C.files_began;
    C.faults = C.faults_began = mg_mem_page_faults();
    mg_host_memory_costs(C.memory_began);
    memcpy(C.memory, C.memory_began, sizeof(C.memory));
    mg_atomic_xchg(&C.state, 1);
    t = mg_thread_start(sampler, NULL, (size_t)128 << 10, "cpu");
    if (!t) {
        mg_atomic_xchg(&C.state, 2);
        return;
    }
    mg_thread_detach(t);
    mg_info("cpu: where the process's time goes, every thread sampled every %u ms, said every %u s%s (docs/PERFORMANCE.md)",
            (unsigned)(C.period_ns / 1000000ull), (unsigned)(C.window_ns / 1000000000ull),
            C.dense ? ", with every method and native address in LocalState\\cpu-profile.txt (the flag cpu-profile)" : "");
}

void mg_cpu_end(void)
{
    if (C.state != 1 || C.ended) return;
    mg_lock_acquire(&g_work);
    run_end();
    mg_lock_release(&g_work);
}

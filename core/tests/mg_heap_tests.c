/*
 * The heap of BlackBerry 10 (core/src/host/mg_heap_qnx.c), here under names of its own (MG_HEAP_TEST) beside the system's:
 * blocks of every size and alignment, held against what was written into them, by one thread and by eight that free each
 * other's; everything it keeps looked over in between (mg_heap_check); what it gives back to the system, and a copy of the
 * process made while other threads are in it. 32-bit Linux and QNX: its table of chunks is for addresses of 32 bits.
 */
#include "mg_heap_tests.h"

#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#include "../src/mg_base.h"

static int t_checks, t_failed;
static mg_test_sink t_sink;
static void *t_sink_user;

static void say(const char *fmt, ...) MG_PRINTF(1, 2);
static void say(const char *fmt, ...)
{
    char line[600];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof(line), fmt, ap);
    va_end(ap);
    if (t_sink) t_sink(line, t_sink_user);
    else puts(line);
}

/* (What was checked is said either way.) */
#define CHECK(cond, ...)                                            \
    do {                                                            \
        char said_[400];                                            \
        const bool ok_ = (cond);                                    \
        t_checks++;                                                 \
        if (!ok_) t_failed++;                                       \
        snprintf(said_, sizeof(said_), __VA_ARGS__);                \
        say("  %s%s", ok_ ? "" : "FAIL ", said_);                   \
    } while (0)

/* (Not on iOS, whose allocator has functions of these names of its own, found first.) */
#if defined(__arm__) && !defined(_WIN32) && !defined(__APPLE__)
#define MG_HEAP_TEST 1
/* (On BlackBerry 10 the program has the heap itself too, under these names.) */
#define mg_heap_tidy tested_heap_tidy
#define mg_heap_counts tested_heap_counts
#define mg_heap_check tested_heap_check
#define mg_heap_block_size tested_heap_block_size
#include "../src/host/mg_heap_qnx.c"

#include <sys/wait.h>
#if defined(__QNXNTO__)
#include <sys/procmgr.h>
#endif

typedef struct held {
    u8 *p;
    u32 n, seed;
} held;

static u32 next(u32 *s) { return *s = *s * 1103515245u + 12345u, *s >> 7; }

/* A size as programs ask for them: small ones most often, some of a few pages, a few big. */
static u32 a_size(u32 *s)
{
    switch (next(s) % 16) {
    case 0: return next(s) % 40000;
    case 1: return 4000 + next(s) % 9000;
    case 2: return next(s) % 8 ? next(s) % 200000 : 900000 + next(s) % 2400000;
    default: return next(s) % 1200;
    }
}

/* (Its first, last and some of the bytes between.) */
static void fill(held *h)
{
    u32 i;
    for (i = 0; i < h->n; i += i < 64 ? 1 : 509) h->p[i] = (u8)(h->seed + i);
    if (h->n) h->p[h->n - 1] = (u8)(h->seed ^ 0x5a);
}
static bool holds(const held *h)
{
    u32 i;
    if (h->n && h->p[h->n - 1] != (u8)(h->seed ^ 0x5a)) return false;
    for (i = 0; i + 1 < h->n; i += i < 64 ? 1 : 509) if (h->p[i] != (u8)(h->seed + i)) return false;
    return true;
}

/* One step on one of the places: a block of another size, zeroed, aligned, grown or shrunk, or none. NULL, or what is wrong. */
static const char *step(held *h, u32 *s)
{
    const u32 what = next(s) % 16;
    if (h->p && !holds(h)) return "a block's bytes changed";
    if (h->p && what < 4) {
        const u32 n = a_size(s), keep = n < h->n ? n : h->n;
        u8 first[32], *q;
        u32 i;
        for (i = 0; i < 32 && i < keep; i++) first[i] = h->p[i];
        q = (u8 *)heap_realloc(h->p, n);
        if (!n) {
            h->p = NULL;
            return q ? "realloc to nothing gave a block" : NULL;
        }
        if (!q) return "realloc found no room";
        for (i = 0; i < 32 && i + 1 < keep; i++) if (q[i] != first[i]) return "realloc lost what was there";
        h->p = q;
        h->n = n;
        h->seed = next(s);
        fill(h);
        return NULL;
    }
    heap_free(h->p);
    h->p = NULL;
    h->n = a_size(s);
    h->seed = next(s);
    if (what < 6) return NULL;
    if (what == 6) {
        const u32 align = 8u << next(s) % 12;
        h->p = (u8 *)heap_memalign(align, h->n);
        if (h->p && ((mg_addr)h->p & (align - 1))) return "memalign's block is not at its alignment";
    } else if (what < 9) {
        u32 i;
        h->p = (u8 *)heap_calloc(h->n / 4 + 1, 4);
        for (i = 0; h->p && i < h->n; i++) if (h->p[i]) return "calloc's block is not zero";
    } else h->p = (u8 *)heap_malloc(h->n);
    if (!h->p) return "no room";
    if ((mg_addr)h->p & 15) return "a block is not at a multiple of 16";
    if (mg_heap_block_size(h->p) < h->n) return "a block is smaller than was asked for";
    fill(h);
    return NULL;
}

enum { PLACES = 1500, THREADS = 8 };
static struct {
    pthread_mutex_t lock;
    held h;
} g_places[PLACES];
static const char *volatile g_wrong;
static volatile bool g_done;

static void *worker(void *arg)
{
    u32 s = (u32)(mg_addr)arg * 7919 + 1, i;
    for (i = 0; i < 30000 && !g_wrong; i++) {
        const u32 k = next(&s) % PLACES;
        const char *wrong;
        pthread_mutex_lock(&g_places[k].lock);
        wrong = step(&g_places[k].h, &s);
        pthread_mutex_unlock(&g_places[k].lock);
        if (wrong) g_wrong = wrong;
    }
    return NULL;
}

static void *tidier(void *arg)
{
    (void)arg;
    while (!g_done) {
        mg_heap_tidy(false);
        usleep(3000);
    }
    return NULL;
}

/* A copy of the process (fork) made while the others go on: it takes and gives blocks itself, and ends well. */
static bool copied(void)
{
    int st = -1, i, tries;
    pid_t pid;
#if defined(__QNXNTO__)
    procmgr_ability(0, PROCMGR_ADN_ROOT | PROCMGR_AOP_ALLOW | PROCMGR_AID_FORK, PROCMGR_ADN_NONROOT | PROCMGR_AOP_ALLOW | PROCMGR_AID_FORK, PROCMGR_AID_EOL);
#endif
    /* (QNX's says EBADF where another thread closes a file meanwhile, and EAGAIN: again, as mg_host_posix.c does.) */
    for (tries = 0; (pid = fork()) < 0 && tries < 20; tries++) usleep(1000);
    if (pid == 0) {
        void *p[200];
        u32 s = 77;
        for (i = 0; i < 200; i++) p[i] = heap_malloc(a_size(&s));
        for (i = 0; i < 200; i++) heap_free(p[i]);
        _exit(mg_heap_check() ? 1 : 42);
    }
    return pid > 0 && waitpid(pid, &st, 0) == pid && WIFEXITED(st) && WEXITSTATUS(st) == 42;
}

static void heap_tests(void)
{
    pthread_t t[THREADS], tidy;
    static held h[400];
    const char *wrong = NULL, *check;
    mg_heap_state st;
    u32 s = 1, i, c;
    int copies = 0;
    /* The sizes: each one's class holds it and the class before does not; the slabs hold what is said of them. */
    for (i = 1; i <= SMALL_MOST && !wrong; i++) {
        c = class_of(i);
        if (c >= CLASSES || k_class[c].size < i || (c && k_class[c - 1].size >= i)) wrong = "a size's class";
    }
    for (c = 0; c < CLASSES && !wrong; c++)
        if ((size_t)k_class[c].count * k_class[c].size > k_class[c].pages * PAGE || (k_class[c].count + 1u) * k_class[c].size <= k_class[c].pages * PAGE) wrong = "a class's slab";
    for (i = 1; i <= PAGES && !wrong; i++) if (bin_of(i) >= BINS || (i > 1 && bin_of(i) < bin_of(i - 1))) wrong = "a run's list";
    CHECK(!wrong, "every size to 16 KB has its class, every slab its blocks (%s)", wrong ? wrong : "right");
    /* One thread, everything looked over again and again. */
    for (i = 0; i < 60000 && !wrong; i++) {
        wrong = step(&h[next(&s) % 400], &s);
        if (!wrong && i % 500 == 0) wrong = mg_heap_check();
    }
    CHECK(!wrong, "60000 blocks of all sizes taken, grown, shrunk and given back by one thread (%s, after %u)", wrong ? wrong : "right", (unsigned)i);
    for (i = 0; i < 400; i++) heap_free(h[i].p);
    check = mg_heap_check();
    mg_heap_counts(&st);
    CHECK(!check && !st.big, "all given back: %s; %u chunks, %u KB in use, %u KB kept, %u MB went back to the system", check ? check : "right", (unsigned)st.chunks,
          (unsigned)(st.used >> 10), (unsigned)(st.kept >> 10), (unsigned)(st.given_back >> 20));
    CHECK(st.kept <= ((u64)KEPT_LEAST + 512) * PAGE, "no more is kept than is meant to be (%u KB)", (unsigned)(st.kept >> 10));
    mg_heap_tidy(true);
    mg_heap_counts(&st);
    CHECK(st.kept < 2u << 20 && !st.big_kept_bytes && !mg_heap_check(), "told to, it keeps next to nothing (%u KB)", (unsigned)(st.kept >> 10));
    /* Freed twice, and never a block. */
    {
        u8 *a = (u8 *)heap_malloc(100), *b = (u8 *)heap_malloc(100), *big1 = (u8 *)heap_malloc(100000);
        heap_free(a);
        heap_free(b);
        heap_free(a);
        heap_free(big1);
        heap_free(big1);
        mg_heap_counts(&st);
        CHECK(st.twice == 2 && !mg_heap_check(), "blocks freed twice are left alone (%u)", (unsigned)st.twice);
        a = (u8 *)heap_malloc(100);
        heap_free(a + 16);
        heap_free(a);
        mg_heap_counts(&st);
        CHECK(st.wild == 1 && !mg_heap_check(), "and what is no block's beginning (%u)", (unsigned)st.wild);
    }
    /* Eight threads on the same places, one that tidies, and copies of the process meanwhile. */
    for (i = 0; i < PLACES; i++) pthread_mutex_init(&g_places[i].lock, NULL);
    pthread_create(&tidy, NULL, tidier, NULL);
    for (i = 0; i < THREADS; i++) pthread_create(&t[i], NULL, worker, (void *)(mg_addr)(i + 1));
    for (i = 0; i < 20; i++) {
        usleep(25000);
        copies += copied();
    }
    for (i = 0; i < THREADS; i++) pthread_join(t[i], NULL);
    g_done = true;
    pthread_join(tidy, NULL);
    check = mg_heap_check();
    CHECK(!g_wrong && !check, "%d threads, 30000 blocks each, freeing each other's (%s, %s)", THREADS, g_wrong ? g_wrong : "right", check ? check : "right");
    CHECK(copies == 20, "%d of 20 copies of the process made meanwhile took and gave blocks", copies);
    for (i = 0; i < PLACES; i++) heap_free(g_places[i].h.p);
    mg_heap_tidy(true);
    check = mg_heap_check();
    mg_heap_counts(&st);
    CHECK(!check && !st.big && st.used <= 300 * PAGE, "all given back: %s; %u chunks, %u KB in use", check ? check : "right", (unsigned)st.chunks, (unsigned)(st.used >> 10));
}
#else
static void heap_tests(void) { say("  (it is for 32-bit ARM, and not tried here)"); }
#endif

int mg_heap_tests_run(mg_test_sink sink, void *user, int *checks)
{
    t_sink = sink;
    t_sink_user = user;
    t_checks = t_failed = 0;
    say("the heap of BlackBerry 10 (host/mg_heap_qnx.c)");
    heap_tests();
    *checks += t_checks;
    return t_failed;
}

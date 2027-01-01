/*
 * iOS's malloc packed (host/darwin/mg_darwin_malloc.c): every call of it, blocks of every size with what is in them kept,
 * on several threads at once, blocks the zone gave before it was packed resized and freed after, and how many addresses the
 * packed heap takes for a pattern of blocks beside iOS's own malloc.
 */
#include "mg_darwin_malloc_tests.h"

#if defined(__APPLE__)
#include <malloc/malloc.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../src/host/darwin/mg_darwin_malloc.h"
#include "../src/mg_base.h"

static int t_checks, t_failed;
static mg_test_sink t_sink;
static void *t_sink_user;

static void say(const char *fmt, ...) MG_PRINTF(1, 2);
static void say(const char *fmt, ...)
{
    char line[400];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof(line), fmt, ap);
    va_end(ap);
    if (t_sink) t_sink(line, t_sink_user);
    else puts(line);
}

#define CHECK(x) do { t_checks++; if (!(x)) { t_failed++; say("  FAIL %s:%d: %s", __FILE__, __LINE__, #x); } } while (0)

enum { KEPT = 400, PATTERN = 24000 };
static u8 *g_kept[KEPT];
static u32 g_kept_size[KEPT];
static u32 g_before_in, g_before_taken;

static u32 next_random(u32 *s) { *s = *s * 1664525u + 1013904223u; return *s >> 8; }

/* A block's size as an app's are: most of them small, some of kilobytes, a few of hundreds. */
static u32 some_size(u32 *s)
{
    const u32 r = next_random(s) % 1000;
    if (r < 700) return 1 + next_random(s) % 300;
    if (r < 950) return 300 + next_random(s) % 3000;
    if (r < 995) return 3000 + next_random(s) % 30000;
    return 40000 + next_random(s) % 200000;
}

static void fill(u8 *p, u32 n, u32 tag)
{
    u32 i;
    for (i = 0; i < n; i += n > 5000 ? 97 : 1) p[i] = (u8)(tag * 31 + i);
    if (n) p[n - 1] = (u8)(tag ^ n);
}

static bool same(const u8 *p, u32 n, u32 tag)
{
    u32 i;
    if (n && p[n - 1] != (u8)(tag ^ n)) return false;
    for (i = 0; i + 1 < n; i += n > 5000 ? 97 : 1)
        if (p[i] != (u8)(tag * 31 + i)) return false;
    return true;
}

/*
 * A page's load, as it was in Google's sign-in: blocks made and freed for a while, of which some stay. What malloc has in
 * blocks at its end and what its regions took meanwhile.
 */
static void pattern(u32 *in, u32 *taken)
{
    malloc_statistics_t a, b;
    void **p = (void **)calloc(PATTERN, sizeof(void *));
    u32 s = 5, i, round;
    memset(&a, 0, sizeof(a));
    memset(&b, 0, sizeof(b));
    malloc_zone_statistics(NULL, &a);
    for (round = 0; round < 3; round++)
        for (i = 0; i < PATTERN; i++) {
            const u32 k = next_random(&s) % PATTERN;
            free(p[k]);
            p[k] = next_random(&s) % 3 ? malloc(some_size(&s)) : NULL;
        }
    malloc_zone_statistics(NULL, &b);
    *in = (u32)(b.size_in_use - a.size_in_use);
    *taken = b.size_allocated > a.size_allocated ? (u32)(b.size_allocated - a.size_allocated) : 0;
    for (i = 0; i < PATTERN; i++) free(p[i]);
    free(p);
}

void mg_darwin_malloc_tests_before(void)
{
    u32 s = 77, i;
    for (i = 0; i < KEPT; i++) {
        g_kept_size[i] = some_size(&s);
        g_kept[i] = (u8 *)malloc(g_kept_size[i]);
        if (g_kept[i]) fill(g_kept[i], g_kept_size[i], i);
    }
    pattern(&g_before_in, &g_before_taken);
}

typedef struct churn { u32 seed; int bad; } churn;

static void *churn_run(void *user)
{
    churn *c = (churn *)user;
    enum { N = 900 };
    static const u32 aligns[] = { 16, 32, 64, 256, 4096 };
    u8 **p = (u8 **)calloc(N, sizeof(*p));
    u32 *n = (u32 *)calloc(N, sizeof(*n)), s = c->seed;
    int i, k;
    if (!p || !n) {
        c->bad = 1000;
        return NULL;
    }
    for (i = 0; i < 40000; i++) {
        const u32 what = next_random(&s) % 100;
        k = (int)(next_random(&s) % N);
        if (p[k] && (malloc_size(p[k]) < n[k] || !same(p[k], n[k], (u32)k + c->seed))) c->bad++;
        if (p[k] && what < 25) {
            /* Longer or shorter, its bytes kept as far as both go. */
            const u32 m = some_size(&s), both = m < n[k] ? m : n[k];
            const u8 first = p[k][0], mid = p[k][(both - 1) / 97 * 97];
            u8 *q = (u8 *)realloc(p[k], m);
            if (!q || q[0] != first || (both > 1 && q[(both - 1) / 97 * 97] != mid)) c->bad++;
            if (!q) continue;
            p[k] = q;
            n[k] = m;
        } else {
            free(p[k]);
            p[k] = NULL;
            n[k] = some_size(&s);
            if (what < 70) {
                p[k] = (u8 *)malloc(n[k]);
            } else if (what < 85) {
                u32 j;
                p[k] = (u8 *)calloc(1, n[k]);
                for (j = 0; p[k] && j < n[k]; j += n[k] > 5000 ? 61 : 1)
                    if (p[k][j]) {
                        c->bad++;
                        break;
                    }
            } else if (what < 95) {
                const u32 align = aligns[next_random(&s) % MG_COUNT(aligns)];
                void *q = NULL;
                if (posix_memalign(&q, align, n[k]) != 0 || ((mg_addr)q & (align - 1))) c->bad++;
                p[k] = (u8 *)q;
            } else {
                continue;
            }
        }
        if (!p[k] || ((mg_addr)p[k] & 15)) {
            c->bad++;
            continue;
        }
        fill(p[k], n[k], (u32)k + c->seed);
    }
    for (i = 0; i < N; i++) free(p[i]);
    free(p);
    free(n);
    return NULL;
}

int mg_darwin_malloc_tests_run(mg_test_sink sink, void *user, int *checks)
{
    u32 in = 0, blocks = 0, taken = 0, in_after = 0, blocks_after = 0, i, bad = 0;
    t_checks = t_failed = 0;
    t_sink = sink;
    t_sink_user = user;
    mg_darwin_malloc_held(&in, &blocks, &taken);
    if (!blocks) {
        say("(iOS's malloc is not packed in this process)");
        return 0;
    }
    say("iOS's malloc packed: every call, on four threads at once, and blocks from before it was");
    /* The zone's own blocks: one in three made longer, all as they were, given back. */
    for (i = 0; i < KEPT && g_kept[i]; i++) {
        if (malloc_size(g_kept[i]) < g_kept_size[i] || !same(g_kept[i], g_kept_size[i], i)) bad++;
        if (i % 3 == 0) {
            u8 *q = (u8 *)realloc(g_kept[i], g_kept_size[i] + 70000);
            if (!q || q[0] != (u8)(i * 31)) bad++;
            if (q) g_kept[i] = q;
        }
        free(g_kept[i]);
        g_kept[i] = NULL;
    }
    CHECK(bad == 0);
    {
        pthread_t t[4];
        churn c[4];
        int k;
        for (k = 0; k < 4; k++) {
            c[k].seed = 1000u * (u32)(k + 1);
            c[k].bad = 0;
            CHECK(pthread_create(&t[k], NULL, churn_run, &c[k]) == 0);
        }
        for (k = 0; k < 4; k++) {
            pthread_join(t[k], NULL);
            CHECK(c[k].bad == 0);
        }
    }
    /* None, one too big for any address space, a multiplication past 32 bits, and the calls few make. */
    {
        void *many[50], *none = malloc(0), *big = valloc(9000);
        unsigned n = malloc_zone_batch_malloc(malloc_default_zone(), 40, many, 50), k;
        CHECK(none != NULL && malloc_zone_from_ptr(none) == malloc_default_zone());
        free(none);
        CHECK(big && !((mg_addr)big & 4095) && malloc_size(big) >= 9000);
        free(big);
        {
            /* (Kept where the compiler must look: it takes a block only compared with NULL for had.) */
            void *volatile huge = malloc((size_t)0 - 4096), *volatile product = calloc(70000, 70000);
            CHECK(huge == NULL && product == NULL);
        }
        CHECK(n == 50);
        for (k = 0; k < n; k++) memset(many[k], (int)k, 40);
        for (k = 0; k < n; k++) CHECK(((u8 *)many[k])[39] == (u8)k);
        malloc_zone_batch_free(malloc_default_zone(), many, n);
        CHECK(malloc_good_size(100) >= 100 && malloc_good_size(100000) >= 100000);
        CHECK(malloc_size(&n) == 0 && malloc_size((const char *)&t_checks) == 0);
    }
    /*
     * Zones of a library's own, as the graphics driver has them: packed once they are there, the blocks from before and after
     * kept, given back to their zone or by free(), and the rest gone with the zone. Forty in turn, more than are kept at once.
     */
    {
        u32 in0 = 0, n0 = 0, taken0 = 0, in1 = 0, n1 = 0, taken1 = 0, wrong = 0;
        int k;
        mg_darwin_malloc_held(&in0, &n0, &taken0);
        for (k = 0; k < 40; k++) {
            enum { OLD = 40, NEW = 3000 };
            malloc_zone_t *z = malloc_create_zone(0, 0);
            static u8 *p[OLD + NEW];
            static u32 size[OLD + NEW];
            u32 s = (u32)k + 9, j;
            if (!z) {
                wrong++;
                break;
            }
            /* (Every fourth has regions of its own by then, whose room is borrowed.) */
            for (j = 0; j < OLD; j++) {
                size[j] = k % 4 ? 0 : some_size(&s) % 14000 + 1;
                p[j] = size[j] ? (u8 *)malloc_zone_malloc(z, size[j]) : NULL;
                if (p[j]) fill(p[j], size[j], j);
            }
            mg_darwin_malloc_pack_more();
            for (j = OLD; j < OLD + NEW; j++) {
                size[j] = k % 4 && j > OLD + 300 ? 0 : some_size(&s) % 60000 + 1;
                p[j] = size[j] ? (u8 *)malloc_zone_malloc(z, size[j]) : NULL;
                if (p[j]) fill(p[j], size[j], j);
                else wrong += size[j] != 0;
            }
            for (j = 0; j < OLD + NEW; j++) {
                if (!p[j]) continue;
                if (!same(p[j], size[j], j) || malloc_size(p[j]) < size[j]) wrong++;
                if (j % 3 == 0) malloc_zone_free(z, p[j]);
                else if (j % 3 == 1) free(p[j]);
            }
            malloc_destroy_zone(z);
        }
        mg_darwin_malloc_held(&in1, &n1, &taken1);
        CHECK(wrong == 0);
        say("  40 zones made, packed and destroyed: %.1f MB of addresses more than before", ((double)taken1 - taken0) / 1048576.0);
        CHECK(taken1 < taken0 + (6u << 20));
    }
    /* Where blocks lie: as iOS's own code counts on it, whose loads of pixels want multiples of 32 in any block of more than
       496 bytes (ImageIO's, in a JPEG) -- new ones, and ones made longer where they were short. */
    {
        enum { N = 600 };
        static void *b[N];
        malloc_zone_t *z = malloc_default_zone();
        u32 s = 5, n, off = 0, moved = 0, batch;
        void *out[8];
        int i;
        for (i = 0; i < N; i++) {
            n = 497 + next_random(&s) % 65000;
            b[i] = i % 3 == 0 ? calloc(1, n) : malloc(i % 3 == 1 ? n : 24 + (u32)i % 400);
            if (i % 3 == 2) {
                b[i] = realloc(b[i], 400);
                b[i] = realloc(b[i], n);
            } else if (i % 5 == 0) {
                b[i] = realloc(b[i], n + 9000);
            }
            if (!b[i] || ((uintptr_t)b[i] & 31)) off++;
        }
        for (i = 0; i < N; i += 2) {
            b[i] = realloc(b[i], 520 + (u32)i);
            if (!b[i] || ((uintptr_t)b[i] & 31)) moved++;
        }
        batch = z->batch_malloc ? z->batch_malloc(z, 2000, out, 8) : 0;
        for (n = 0; n < batch; n++) {
            if ((uintptr_t)out[n] & 31) off++;
            free(out[n]);
        }
        for (i = 0; i < N; i++) free(b[i]);
        CHECK(off == 0);
        CHECK(moved == 0);
    }
    /* All of it given back: as many blocks as there were (another thread's few apart). */
    mg_darwin_malloc_held(&in_after, &blocks_after, &taken);
    CHECK(blocks_after < blocks + 200 && in_after < in + (1u << 20));
    {
        u32 now_in = 0, now_taken = 0;
        pattern(&now_in, &now_taken);
        say("  a pattern of blocks as a page's load makes: iOS's own malloc took %.1f MB of addresses for %.1f MB of them, packed %.1f MB for %.1f",
            g_before_taken / 1048576.0, g_before_in / 1048576.0, now_taken / 1048576.0, now_in / 1048576.0);
        CHECK(now_in > (8u << 20) && now_taken < now_in / 4 * 5);
    }
    mg_darwin_malloc_trim();
    say("  %d checks, %d failed", t_checks, t_failed);
    if (checks) *checks += t_checks;
    return t_failed;
}
#else
void mg_darwin_malloc_tests_before(void) {}
int mg_darwin_malloc_tests_run(mg_test_sink sink, void *user, int *checks)
{
    (void)sink;
    (void)user;
    (void)checks;
    return 0;
}
#endif

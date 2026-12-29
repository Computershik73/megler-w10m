/*
 * The heap of Megler's process on BlackBerry 10: malloc, calloc, realloc, free, memalign and posix_memalign for an app's
 * native code and ART (bionic/mg_libc_mem.c stands on them) and for all of Megler's own, in place of QNX's C library's.
 *
 * The linker puts these in their place (--wrap,malloc and so on: tools/build-player-qnx.sh, build-tests-qnx.sh): every call
 * in what is linked into the program, and none of the phone's libraries'. Functions of the C library's own names would
 * stand before the library's for its own code -- its strdup's malloc -- and not for a library loaded as a group of its own,
 * as the graphics driver is: that freed what strdup had given it with the C library's free, and ended the process.
 *
 * QNX's heap has one lock for everybody, and holds it while it asks the system for memory or gives some back: a message to
 * the process manager, a fraction of a millisecond when nothing else asks it and tens of them when an app of 250 threads
 * does. Whoever wants 24 bytes meanwhile waits. Twelve of the nineteen times TikTok Lite's sound broke off in a minute and a
 * half on a BlackBerry Leap (2026-12-27), up to 547 ms, the thread that feeds it stood at that lock, held by whichever of the
 * app's threads was in such a message then.
 *
 * Here no lock is ever held over a call of the system, and there is one for each size:
 *
 *   to 16 KB       blocks of 36 sizes, eight steps of 16 bytes and then four to a doubling, laid in slabs of 1 to 16 pages; a
 *                  lock for each size, held for the few instructions that take a block off a list or put one on
 *   to 1 MB        whole pages, out of chunks of 4 MB; one lock for all of those, which slabs come under as they are made and
 *                  go. What is free next to each other is one piece. The smallest piece that holds it is taken, and of equals
 *                  the one freed last: its pages are there already (a page's first touch costs 12 to 30 us here)
 *   more           a mapping of its own; the last few given back are kept for the next that fits one
 *
 * A page once written stays the process's when what lay in it is freed, up to KEPT_LEAST and a quarter of what is in use, and
 * is given back beyond that; and what has lain unused for a while goes too, by halves (mg_heap_tidy). Given back it is with
 * posix_madvise(POSIX_MADV_DISCARD_NP): the pages are the system's, the addresses stay, and they read as zeros after
 * (probe/discard.c) -- which an app that reads a block it has freed gets here, as on Android, and no fault.
 *
 * A block freed twice, and what was never one, is said and left alone. A block that is not of this heap -- what strdup or a
 * library of the phone's gave -- goes to the C library's own free.
 *
 * The flag file no-own-heap in Megler's shared flags, or MEGLER_HEAP=libc: the C library's heap as before (to compare).
 * MG_HEAP_TEST (core/tests/test_heap_qnx.c): the same under names of its own, for the tests on Linux.
 */
#include "../mg_base.h"

#if defined(__QNXNTO__) || defined(MG_HEAP_TEST)
#include <errno.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#include "mg_heap_qnx.h"

#if defined(__QNXNTO__)
#define MAP_EXTRA MAP_LAZY
#define DISCARD(p, n) posix_madvise(p, n, POSIX_MADV_DISCARD_NP)
#else
#define MAP_EXTRA MAP_NORESERVE
#define DISCARD(p, n) madvise(p, n, MADV_DONTNEED)
#endif
#if defined(MG_HEAP_TEST)
#define NAME(n) heap_##n
#define LIBC_MALLOC(n) malloc(n)
#define LIBC_REALLOC(p, n) realloc(p, n)
#define LIBC_FREE(p) free(p)
#else
#define NAME(n) __wrap_##n
extern void *__real_malloc(size_t n);
extern void *__real_realloc(void *p, size_t n);
extern void __real_free(void *p);
#define LIBC_MALLOC(n) __real_malloc(n)
#define LIBC_REALLOC(p, n) __real_realloc(p, n)
#define LIBC_FREE(p) __real_free(p)
void *NAME(malloc)(size_t n);
void *NAME(calloc)(size_t n, size_t m);
void *NAME(realloc)(void *p, size_t n);
void NAME(free)(void *p);
void *NAME(memalign)(size_t align, size_t n);
int NAME(posix_memalign)(void **out, size_t align, size_t n);
#endif

#define PAGE ((size_t)4096)
#define CHUNK_BITS 22
#define CHUNK ((size_t)1 << CHUNK_BITS)
#define PAGES ((u32)(CHUNK / PAGE))
#define SMALL_MOST ((size_t)16384)
#define RUN_MOST ((size_t)1 << 20)
#define CLASSES 36
#define KEPT_LEAST 6144u               /* pages: 24 MB */
#define MOST_ASKED ((size_t)0x7fff0000)

/* What a page of a chunk is. */
enum { P_NONE, P_HEAD, P_FREE, P_SLAB, P_RUN, P_LEAVING };

/*
 * A page of a chunk; the chunk's first pages are these. A run is pages one after another that are one thing: a slab, a big
 * block, a free piece. What is said of the run stands in its first page's.
 */
typedef struct page {
    u8 kind, cls;                      /* every page of a run in use; of a free one all too (a block freed twice is known by it) */
    u8 dirty;                          /* every page: written to, it may be, since the system gave it */
    u8 clean;                          /* a slab: made of pages never written */
    u16 first;                         /* every page of a run in use, and the last of a free one: the run's first */
    u16 n;                             /* the run's pages */
    u16 used;                          /* a slab: its blocks that live; a free run: its pages that are dirty */
    u16 made;                          /* a slab: its blocks that ever did, the first ones */
    struct page *next, *prev;          /* a free run: in its size's list; a slab with room: in its class's */
    void *freed;                       /* a slab: its blocks given back, the last first */
} page;
typedef struct chunk { page pages[PAGES]; } chunk;
#define HEAD ((u32)((sizeof(chunk) + PAGE - 1) / PAGE))

/* The sizes, each slab's pages and how many blocks that is: eight or more of them but for the biggest, an eighth of it over at most. */
static const struct { u16 size, pages, count; } k_class[CLASSES] = {
    { 16, 1, 256 }, { 32, 1, 128 }, { 48, 1, 85 }, { 64, 1, 64 }, { 80, 1, 51 }, { 96, 1, 42 }, { 112, 1, 36 }, { 128, 1, 32 },
    { 160, 1, 25 }, { 192, 1, 21 }, { 224, 1, 18 }, { 256, 1, 16 }, { 320, 1, 12 }, { 384, 1, 10 }, { 448, 1, 9 }, { 512, 1, 8 },
    { 640, 2, 12 }, { 768, 3, 16 }, { 896, 2, 9 }, { 1024, 2, 8 }, { 1280, 5, 16 }, { 1536, 3, 8 }, { 1792, 4, 9 }, { 2048, 4, 8 },
    { 2560, 5, 8 }, { 3072, 6, 8 }, { 3584, 7, 8 }, { 4096, 8, 8 }, { 5120, 10, 8 }, { 6144, 12, 8 }, { 7168, 14, 8 }, { 8192, 16, 8 },
    { 10240, 10, 4 }, { 12288, 12, 4 }, { 14336, 14, 4 }, { 16384, 16, 4 },
};

typedef struct size_class {
    pthread_mutex_t lock;
    page *open;                        /* the slabs with room */
    char apart[64 - sizeof(pthread_mutex_t) - sizeof(page *)];     /* (a line of the processor's cache each) */
} size_class;
#define A_CLASS { PTHREAD_MUTEX_INITIALIZER, NULL, { 0 } }
#define SIX A_CLASS, A_CLASS, A_CLASS, A_CLASS, A_CLASS, A_CLASS
static size_class g_class[CLASSES] = { SIX, SIX, SIX, SIX, SIX, SIX };

/* Which 4 MB of the addresses are a chunk. */
static volatile u8 g_mine[(size_t)1 << (32 - CHUNK_BITS)];

#define BINS 80
static struct {
    pthread_mutex_t lock;
    page *bin[BINS];                   /* the free runs by their pages: 1 to 64 a list each, above that four to a doubling */
    u32 some[(BINS + 31) / 32];        /* which lists have any */
    chunk *spare;                      /* one chunk with nothing in it is kept */
    u32 chunks, used, dirty, dirty_low; /* pages in use; dirty ones that are not; and the fewest since mg_heap_tidy asked last */
    u32 purges, purged, refused;        /* runs given back, their pages, and those the system would not have */
    u8 *next;                          /* where the next chunk is asked for: behind the last */
} g_pages = { PTHREAD_MUTEX_INITIALIZER, { NULL }, { 0 }, NULL, 0, 0, 0, 0, 0, 0, 0, NULL };

/* Blocks of more than RUN_MOST. */
typedef struct big {
    u8 *p;
    size_t size;
    struct big *next;
    bool seen;                         /* a kept one: tidied past once already */
} big;
#define BIG_LISTS 64
#define BIG_KEPT 6
#define BIG_KEPT_BYTES ((size_t)24 << 20)
static struct {
    pthread_mutex_t lock;
    big *live[BIG_LISTS], *kept;
    u32 nlive, nkept;
    size_t bytes, kept_bytes;
} g_big = { PTHREAD_MUTEX_INITIALIZER, { NULL }, NULL, 0, 0, 0, 0 };

static volatile i32 g_libc;            /* the C library's heap instead (MEGLER_HEAP=libc, no-own-heap) */
static volatile i32 g_twice, g_wild;   /* blocks freed twice, and what was none */
/* What was given to the C library's free, the last of it and who gave it: that one ends the process (abort) when it is none of its blocks either. */
static volatile u32 g_foreign;
static void *volatile g_foreign_p, *volatile g_foreign_from;

/* A lock held for some dozens of instructions: a moment's trying first, for the thread that has it runs on the other processor most often, and a wait is two calls of the kernel. */
static void take(pthread_mutex_t *m)
{
    int i;
    if (pthread_mutex_trylock(m) == 0) return;
    for (i = 0; i < 300; i++) {
#if defined(__QNXNTO__)
        if (*(volatile unsigned *)&m->__owner != 0) continue;
#endif
        if (pthread_mutex_trylock(m) == 0) return;
    }
    pthread_mutex_lock(m);
}
#define GIVE(m) pthread_mutex_unlock(m)

static chunk *chunk_of(const void *p) { return (chunk *)((mg_addr)p & ~(mg_addr)(CHUNK - 1)); }
static u32 page_at(const chunk *c, const page *p) { return (u32)(p - c->pages); }
static u8 *bytes_of(chunk *c, u32 i) { return (u8 *)c + (size_t)i * PAGE; }

static u32 class_of(size_t n)
{
    u32 k;
    if (n <= 128) return n ? (u32)((n + 15) / 16) - 1 : 0;
    n--;
    k = 31u - (u32)__builtin_clz((u32)n);
    return 8 + (k - 7) * 4 + ((u32)(n >> (k - 2)) & 3);
}

/* ------------------------------------------------------------------ pages */

static u32 bin_of(u32 n)
{
    u32 k;
    if (n <= 64) return n - 1;
    n--;
    k = 31u - (u32)__builtin_clz(n);
    return 64 + (k - 6) * 4 + ((n >> (k - 2)) & 3);
}

static void bin_leave(page *r)
{
    const u32 b = bin_of(r->n);
    if (r->prev) r->prev->next = r->next;
    else g_pages.bin[b] = r->next;
    if (r->next) r->next->prev = r->prev;
    if (!g_pages.bin[b]) g_pages.some[b / 32] &= ~(1u << (b % 32));
}

/* Pages i to i + n of c, `dirty` of them dirty, are a free run. (Each one's kind says so already, or is made to here: `mark`.) */
static void bin_enter(chunk *c, u32 i, u32 n, u32 dirty)
{
    page *r = &c->pages[i];
    const u32 b = bin_of(n);
    r->kind = P_FREE;
    r->n = (u16)n;
    r->used = (u16)dirty;
    c->pages[i + n - 1].kind = P_FREE;
    c->pages[i + n - 1].first = (u16)i;
    r->prev = NULL;
    r->next = g_pages.bin[b];
    if (r->next) r->next->prev = r;
    g_pages.bin[b] = r;
    g_pages.some[b / 32] |= 1u << (b % 32);
}

/* A free run of n pages or more, or NULL: the smallest there is, and of those of a size the one freed last. */
static page *run_find(u32 n)
{
    u32 b = bin_of(n), w;
    page *r, *best = NULL;
    if (b >= 64) {
        for (r = g_pages.bin[b]; r; r = r->next)
            if (r->n >= n && (!best || r->n < best->n)) best = r;
        if (best) return best;
        b++;
    }
    if (b >= BINS) return NULL;
    w = b / 32;
    {
        u32 bits = g_pages.some[w] & (~0u << (b % 32));
        while (!bits && ++w < MG_COUNT(g_pages.some)) bits = g_pages.some[w];
        return bits ? g_pages.bin[w * 32 + (u32)__builtin_ctz(bits)] : NULL;
    }
}

/* The first n pages of what is free from page i of c on: a run of `kind`, or more pages of the one that begins at `first`. How many of them were dirty. */
static u32 pages_in_use(chunk *c, u32 i, u32 n, u32 first, u8 kind, u8 cls)
{
    u32 k, dirty = 0;
    for (k = 0; k < n; k++) {
        page *p = &c->pages[i + k];
        dirty += p->dirty;
        p->dirty = 1;
        p->kind = kind;
        p->cls = cls;
        p->first = (u16)first;
    }
    return dirty;
}

static void dirty_less(u32 n)
{
    g_pages.dirty -= n;
    if (g_pages.dirty < g_pages.dirty_low) g_pages.dirty_low = g_pages.dirty;
}

/*
 * Pages i to i + n of c, in no list, are free, `dirty` of them dirty: with the free ones on both sides one run. A chunk with nothing left in it is the spare one;
 * where there is a spare already it is answered, out of everything, for the caller to unmap once the lock is let go.
 */
static chunk *run_back(chunk *c, u32 i, u32 n, u32 dirty)
{
    if (i + n < PAGES && c->pages[i + n].kind == P_FREE) {
        page *q = &c->pages[i + n];
        bin_leave(q);
        n += q->n;
        dirty += q->used;
    }
    if (c->pages[i - 1].kind == P_FREE) {
        page *q = &c->pages[c->pages[i - 1].first];
        bin_leave(q);
        n += q->n;
        dirty += q->used;
        i = page_at(c, q);
    }
    if (n == PAGES - HEAD && g_pages.spare != c) {
        if (g_pages.spare) {
            g_mine[(mg_addr)c >> CHUNK_BITS] = 0;
            g_pages.chunks--;
            dirty_less(dirty);
            return c;
        }
        g_pages.spare = c;
    }
    bin_enter(c, i, n, dirty);
    return NULL;
}

static void *map(void *at, size_t n)
{
    void *p = mmap(at, n, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_EXTRA, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

/* n bytes at a multiple of `align`, a power of two and no less than a page. */
static u8 *map_aligned(void *at, size_t n, size_t align)
{
    u8 *p = (u8 *)map(at, n), *a;
    if (!p || !((mg_addr)p & (align - 1))) return p;
    munmap(p, n);
    p = (u8 *)map(NULL, n + align - PAGE);
    if (!p) return NULL;
    a = (u8 *)MG_ALIGN_UP((mg_addr)p, (mg_addr)align);
    if (a > p) munmap(p, (size_t)(a - p));
    if (a + n < p + n + align - PAGE) munmap(a + n, (size_t)(p + n + align - PAGE - (a + n)));
    return a;
}

/* Another chunk. False: no addresses for one. */
static bool chunk_more(void)
{
    chunk *c = (chunk *)map_aligned(g_pages.next, CHUNK, CHUNK);
    u32 i;
    if (!c) return false;
    for (i = 0; i < HEAD; i++) c->pages[i].kind = P_HEAD;
    take(&g_pages.lock);
    g_pages.next = (u8 *)c + CHUNK;
    g_pages.chunks++;
    g_mine[(mg_addr)c >> CHUNK_BITS] = 1;
    bin_enter(c, HEAD, PAGES - HEAD, 0);
    GIVE(&g_pages.lock);
    return true;
}

/* A run of n pages, or NULL. *zero: nothing was ever written into it. */
static page *run_new(u32 n, u8 kind, u8 cls, bool *zero)
{
    page *r;
    chunk *c;
    u32 i, all, had, dirty;
    int tries;
    take(&g_pages.lock);
    for (tries = 0; (r = run_find(n)) == NULL; tries++) {
        GIVE(&g_pages.lock);
        if (tries > 8 || !chunk_more()) return NULL;
        take(&g_pages.lock);
    }
    bin_leave(r);
    c = chunk_of(r);
    if (c == g_pages.spare) g_pages.spare = NULL;
    i = page_at(c, r);
    all = r->n;
    had = r->used;
    dirty = pages_in_use(c, i, n, i, kind, cls);
    r->n = (u16)n;
    /* (A slab's facts under the lock too: a copy of the process made right after has all of it as it is to be.) */
    r->used = r->made = 0;
    r->freed = NULL;
    r->clean = !dirty;
    if (all > n) bin_enter(c, i + n, all - n, had - dirty);
    g_pages.used += n;
    dirty_less(dirty);
    GIVE(&g_pages.lock);
    *zero = !dirty;
    return r;
}

/*
 * Dirty pages given back to the system until no more than `most` are kept, `turns` runs of them at most: the biggest first. A run is in no list while its pages go, so that
 * nobody waits for that but the caller. Runs of a few pages stay: a call each, for next to nothing.
 */
static void purge(u32 most, int turns)
{
    while (turns-- > 0) {
        page *r = NULL;
        chunk *c, *gone;
        u32 i, n, k, dirty, kept;
        int b;
        take(&g_pages.lock);
        if (g_pages.dirty > most)
            for (b = BINS - 1; b >= 7 && !r; b--)
                for (r = g_pages.bin[b]; r && r->used < 8; r = r->next) {}
        if (!r) {
            GIVE(&g_pages.lock);
            return;
        }
        bin_leave(r);
        c = chunk_of(r);
        i = page_at(c, r);
        n = r->n;
        dirty = r->used;
        r->kind = c->pages[i + n - 1].kind = P_LEAVING;        /* (no neighbour of its joins it meanwhile) */
        if (c == g_pages.spare) g_pages.spare = NULL;
        g_pages.purges++;
        g_pages.purged += dirty;
        GIVE(&g_pages.lock);
        for (k = 0, kept = 0; k < n;) {
            u32 to;
            if (!c->pages[i + k].dirty) {
                k++;
                continue;
            }
            for (to = k; to < n && to - k < 128 && c->pages[i + to].dirty; to++) {}
            /* (The system may say no: then they are as they were, and not zeros for a calloc.) */
            if (DISCARD(bytes_of(c, i + k), (size_t)(to - k) * PAGE) != 0) {
                kept += to - k;
                k = to;
            } else while (k < to) c->pages[i + k++].dirty = 0;
        }
        take(&g_pages.lock);
        dirty_less(dirty - kept);
        g_pages.refused += kept;
        gone = run_back(c, i, n, kept);
        GIVE(&g_pages.lock);
        if (gone) munmap(gone, CHUNK);
    }
}

/* A run in use given back. */
static void run_free(chunk *c, page *r)
{
    chunk *gone;
    const u32 i = page_at(c, r), n = r->n;
    u32 k, most, dirty;
    take(&g_pages.lock);
    for (k = 0; k < n; k++) c->pages[i + k].kind = P_FREE;
    g_pages.used -= n;
    g_pages.dirty += n;
    gone = run_back(c, i, n, n);
    dirty = g_pages.dirty;
    most = KEPT_LEAST + g_pages.used / 4;
    GIVE(&g_pages.lock);
    if (gone) munmap(gone, CHUNK);
    if (dirty > most) purge(most - most / 4, 4);
}

/* ------------------------------------------------------------------ blocks to 16 KB */

/* A freed block's first words: the next one's address, odd (the layer's own header lies there, whose lowest bit set says "freed": mg_libc_mem.c), and a word that says it is one. */
#define KEY(p) ((u32)(mg_addr)(p) ^ 0xF4EE51A7u)
#define LINK(p) (((volatile u32 *)(p))[0])
#define MARK(p) (((volatile u32 *)(p))[1])

static void open_enter(size_class *k, page *s)
{
    s->prev = NULL;
    s->next = k->open;
    if (s->next) s->next->prev = s;
    k->open = s;
}

static void open_leave(size_class *k, page *s)
{
    if (s->prev) s->prev->next = s->next;
    else k->open = s->next;
    if (s->next) s->next->prev = s->prev;
}

/* A block of class c, or NULL. *zero: never written since the system gave it. */
static void *small_new(u32 c, bool *zero)
{
    size_class *k = &g_class[c];
    page *s;
    void *p;
    take(&k->lock);
    if (!k->open) {
        bool clean;
        GIVE(&k->lock);
        s = run_new(k_class[c].pages, P_SLAB, (u8)c, &clean);
        if (!s) return NULL;
        take(&k->lock);
        open_enter(k, s);
    }
    s = k->open;
    p = s->freed;
    if (p) {
        s->freed = (void *)(mg_addr)(LINK(p) & ~1u);
        MARK(p) = 0;
        *zero = false;
    } else {
        chunk *of = chunk_of(s);
        p = bytes_of(of, page_at(of, s)) + (size_t)k_class[c].size * s->made++;
        *zero = s->clean != 0;
    }
    if (++s->used == k_class[c].count) open_leave(k, s);
    GIVE(&k->lock);
    return p;
}

static void said(volatile i32 *n, const char *what, const void *p)
{
#if !defined(MG_HEAP_TEST)
    if (__sync_add_and_fetch(n, 1) < 8) {
        char line[120];
        const int len = snprintf(line, sizeof(line), "Megler's heap: %s: %p; it is left alone\n", what, p);
        if (len > 0 && write(2, line, (size_t)len) < 0) {}
    }
#else
    (void)what;
    (void)p;
    __sync_add_and_fetch(n, 1);
#endif
}

static void small_free(chunk *of, page *s, void *p)
{
    const u32 c = s->cls;
    size_class *k = &g_class[c];
    const u32 at = (u32)((u8 *)p - bytes_of(of, page_at(of, s))), nth = at / k_class[c].size;
    if (nth * k_class[c].size != at || nth >= s->made) {
        said(&g_wild, "freed, and not a block's beginning", p);
        return;
    }
    take(&k->lock);
    if (MARK(p) == KEY(p)) {
        const void *q = s->freed;
        while (q && q != p) q = (const void *)(mg_addr)(LINK(q) & ~1u);
        if (q) {
            GIVE(&k->lock);
            said(&g_twice, "a block freed twice", p);
            return;
        }
    }
    LINK(p) = (u32)(mg_addr)s->freed | 1u;
    MARK(p) = KEY(p);
    s->freed = p;
    if (s->used-- == k_class[c].count) open_enter(k, s);
    if (!s->used && (s->prev || s->next)) {
        open_leave(k, s);
        GIVE(&k->lock);
        run_free(of, s);
        return;
    }
    GIVE(&k->lock);
}

/* ------------------------------------------------------------------ blocks of more than a megabyte */

static u32 big_list(const void *p) { return (u32)((mg_addr)p >> 16) % BIG_LISTS; }

/* What is known of one is a small block itself. */
static void node_free(big *b)
{
    chunk *c = chunk_of(b);
    small_free(c, &c->pages[c->pages[((mg_addr)b & (CHUNK - 1)) / PAGE].first], b);
}

static void *big_new(size_t n, size_t align, bool *zero)
{
    big *b, **at, **best = NULL;
    bool known;
    const size_t size = MG_ALIGN_UP(n, (size_t)65536);
    *zero = false;
    take(&g_big.lock);
    for (at = &g_big.kept; (b = *at) != NULL; at = &b->next)
        if (b->size >= size && b->size - size <= size / 4 && !((mg_addr)b->p & (align - 1)) && (!best || b->size < (*best)->size)) best = at;
    if (best) {
        b = *best;
        *best = b->next;
        g_big.nkept--;
        g_big.kept_bytes -= b->size;
    }
    GIVE(&g_big.lock);
    if (!best) {
        b = (big *)small_new(class_of(sizeof(*b)), &known);
        if (!b) return NULL;
        b->size = size;
        b->p = align <= PAGE ? (u8 *)map(NULL, size) : map_aligned(NULL, size, align);
        if (!b->p) {
            node_free(b);
            return NULL;
        }
        *zero = true;
    }
    take(&g_big.lock);
    b->next = g_big.live[big_list(b->p)];
    g_big.live[big_list(b->p)] = b;
    g_big.nlive++;
    g_big.bytes += b->size;
    GIVE(&g_big.lock);
    return b->p;
}

/* The size of the big block at p; 0: none is there. */
static size_t big_size(const void *p)
{
    const big *b;
    size_t n;
    take(&g_big.lock);
    for (b = g_big.live[big_list(p)]; b && b->p != p; b = b->next) {}
    n = b ? b->size : 0;
    GIVE(&g_big.lock);
    return n;
}

/* False: no big block is there. */
static bool big_free(void *p)
{
    big *b, **at, *out = NULL;
    take(&g_big.lock);
    for (at = &g_big.live[big_list(p)]; (b = *at) != NULL && b->p != p; at = &b->next) {}
    if (!b) {
        GIVE(&g_big.lock);
        return false;
    }
    *at = b->next;
    g_big.nlive--;
    g_big.bytes -= b->size;
    /* (Kept for the next, the ones kept longest going for it: they are the last of the list.) */
    if (b->size > BIG_KEPT_BYTES / 2) {
        b->next = NULL;
        out = b;
    } else {
        b->seen = false;
        b->next = g_big.kept;
        g_big.kept = b;
        g_big.nkept++;
        g_big.kept_bytes += b->size;
        while (g_big.nkept > BIG_KEPT || g_big.kept_bytes > BIG_KEPT_BYTES) {
            for (at = &g_big.kept; (*at)->next; at = &(*at)->next) {}
            (*at)->next = out;
            out = *at;
            *at = NULL;
            g_big.nkept--;
            g_big.kept_bytes -= out->size;
        }
    }
    GIVE(&g_big.lock);
    while (out) {
        b = out;
        out = b->next;
        munmap(b->p, b->size);
        node_free(b);
    }
    return true;
}

/* ------------------------------------------------------------------ all of them */

static void *block_new(size_t n, bool *zero)
{
    void *p;
    if (n <= SMALL_MOST) p = small_new(class_of(n), zero);
    else if (n <= RUN_MOST) {
        page *r = run_new((u32)((n + PAGE - 1) / PAGE), P_RUN, 0, zero);
        chunk *c = chunk_of(r);
        p = r ? bytes_of(c, page_at(c, r)) : NULL;
    } else p = n <= MOST_ASKED ? big_new(n, PAGE, zero) : NULL;
    if (!p) {
        /* (No 4 MB of addresses in one piece are left, it may be, and smaller ones are.) */
        *zero = false;
        p = n <= MOST_ASKED ? LIBC_MALLOC(n) : NULL;
        if (!p) errno = ENOMEM;
    }
    return p;
}

/* Whose the block at p is: 0 not this heap's, else how many bytes it has. */
static size_t block_size(const void *p)
{
    if (g_mine[(mg_addr)p >> CHUNK_BITS]) {
        const chunk *c = chunk_of(p);
        const page *q = &c->pages[((mg_addr)p & (CHUNK - 1)) / PAGE];
        if (q->kind == P_SLAB) return k_class[q->cls].size;
        if (q->kind == P_RUN) return (size_t)c->pages[q->first].n * PAGE - (size_t)((const u8 *)p - ((const u8 *)c + (size_t)q->first * PAGE));
        return 0;
    }
    return (mg_addr)p & (PAGE - 1) ? 0 : big_size(p);
}

size_t mg_heap_block_size(const void *p) { return p ? block_size(p) : 0; }

void NAME(free)(void *p)
{
    if (!p) return;
    if (g_mine[(mg_addr)p >> CHUNK_BITS]) {
        chunk *c = chunk_of(p);
        page *q = &c->pages[((mg_addr)p & (CHUNK - 1)) / PAGE], *r = &c->pages[q->first];
        if (q->kind == P_SLAB) small_free(c, r, p);
        else if (q->kind == P_RUN && (u8 *)p == bytes_of(c, q->first)) run_free(c, r);
        else if (q->kind == P_FREE) said(&g_twice, "a block freed twice", p);
        else said(&g_wild, "freed, and not a block's beginning", p);
        return;
    }
    if (!((mg_addr)p & (PAGE - 1)) && big_free(p)) return;
    g_foreign++;
    g_foreign_p = p;
    g_foreign_from = __builtin_return_address(0);
    LIBC_FREE(p);
}

void *NAME(malloc)(size_t n)
{
    bool zero;
    if (g_libc) return LIBC_MALLOC(n);
    return block_new(n, &zero);
}

void *NAME(calloc)(size_t n, size_t m)
{
    const u64 all = (u64)n * m;
    bool zero = false;
    void *p;
    if (all > MOST_ASKED) {
        errno = ENOMEM;
        return NULL;
    }
    p = g_libc ? LIBC_MALLOC((size_t)all) : block_new((size_t)all, &zero);
    if (p && !zero) memset(p, 0, (size_t)all);
    return p;
}

/* The run that begins at page i of c made n pages long where it is, what is over given back or what lies free behind it taken. False: that is not to be had. */
static bool run_resize(chunk *c, u32 i, u32 n)
{
    page *r = &c->pages[i];
    const u32 was = r->n;
    bool ok = true;
    if (n == was) return true;
    take(&g_pages.lock);
    if (n < was) {
        const u32 over = was - n;
        u32 k;
        for (k = n; k < was; k++) c->pages[i + k].kind = P_FREE;
        r->n = (u16)n;
        g_pages.used -= over;
        g_pages.dirty += over;
        run_back(c, i + n, over, over);                         /* (never the whole chunk) */
    } else {
        const u32 more = n - was;
        page *q = i + was < PAGES ? &c->pages[i + was] : NULL;
        ok = q && q->kind == P_FREE && q->n >= more;
        if (ok) {
            const u32 all = q->n, had = q->used;
            u32 dirty;
            bin_leave(q);
            dirty = pages_in_use(c, i + was, more, i, P_RUN, 0);
            if (all > more) bin_enter(c, i + n, all - more, had - dirty);
            r->n = (u16)n;
            g_pages.used += more;
            dirty_less(dirty);
        }
    }
    GIVE(&g_pages.lock);
    return ok;
}

void *NAME(realloc)(void *p, size_t n)
{
    size_t had;
    void *q;
    bool zero;
    if (!p) return NAME(malloc)(n);
    if (!n) {
        NAME(free)(p);
        return NULL;
    }
    had = block_size(p);
    if (!had) return LIBC_REALLOC(p, n);
    if (n <= had && n > had / 2 && n <= SMALL_MOST) return p;   /* (the same block, or one not much smaller) */
    if (n > SMALL_MOST && n <= RUN_MOST && g_mine[(mg_addr)p >> CHUNK_BITS]) {
        chunk *c = chunk_of(p);
        const page *of = &c->pages[((mg_addr)p & (CHUNK - 1)) / PAGE];
        const u32 pages = (u32)((n + PAGE - 1) / PAGE);
        if (of->kind == P_RUN && (u8 *)p == bytes_of(c, of->first)) {
            const u32 now = c->pages[of->first].n;
            if (pages <= now && now - pages < 4) return p;
            if (run_resize(c, of->first, pages)) return p;
        }
    }
    if (n > RUN_MOST && n <= had && n > had - had / 4) return p;
    q = g_libc ? LIBC_MALLOC(n) : block_new(n, &zero);
    if (!q) return NULL;
    memcpy(q, p, n < had ? n : had);
    NAME(free)(p);
    return q;
}

void *NAME(memalign)(size_t align, size_t n)
{
    bool zero;
    void *p = NULL;
    if (!align || (align & (align - 1)) || align > MOST_ASKED / 2 || n > MOST_ASKED / 2) {
        errno = align && !(align & (align - 1)) ? ENOMEM : EINVAL;
        return NULL;
    }
    if (align <= 16) return NAME(malloc)(n);
    if (align <= PAGE && n <= SMALL_MOST) {
        u32 c = class_of(n > align ? n : align);
        while (k_class[c].size & (align - 1)) c++;              /* (the last one is four pages) */
        p = small_new(c, &zero);
    } else if (align <= PAGE && n <= RUN_MOST) {
        page *r = run_new((u32)((n + PAGE - 1) / PAGE), P_RUN, 0, &zero);
        p = r ? bytes_of(chunk_of(r), page_at(chunk_of(r), r)) : NULL;
    } else {
        /* (Of more than a page's: rare, and a mapping each.) */
        p = big_new(n > PAGE ? n : PAGE, align > PAGE ? align : PAGE, &zero);
    }
    if (!p) errno = ENOMEM;
    return p;
}

int NAME(posix_memalign)(void **out, size_t align, size_t n)
{
    const int was = errno;
    void *p;
    int why;
    if (align < sizeof(void *) || (align & (align - 1))) return EINVAL;
    p = NAME(memalign)(align, n);
    why = p ? 0 : errno;
    errno = was;
    if (p) *out = p;
    return why;
}

/* ------------------------------------------------------------------ what it keeps, and what is said of it */

void mg_heap_tidy(bool all)
{
    u32 low, dirty, most;
    big *b, **at, *out = NULL;
    take(&g_pages.lock);
    dirty = g_pages.dirty;
    low = g_pages.dirty_low;
    g_pages.dirty_low = dirty;
    GIVE(&g_pages.lock);
    most = all ? 0 : dirty - (low < dirty ? low : dirty) / 2;
    if (all || low > 256) purge(most, all ? 4096 : 32);
    take(&g_big.lock);
    for (at = &g_big.kept; (b = *at) != NULL;) {
        if (!all && !b->seen) {
            b->seen = true;
            at = &b->next;
            continue;
        }
        *at = b->next;
        g_big.nkept--;
        g_big.kept_bytes -= b->size;
        b->next = out;
        out = b;
    }
    GIVE(&g_big.lock);
    while (out) {
        b = out;
        out = b->next;
        munmap(b->p, b->size);
        node_free(b);
    }
}

void mg_heap_counts(mg_heap_state *s)
{
    memset(s, 0, sizeof(*s));
    take(&g_pages.lock);
    s->chunks = g_pages.chunks;
    s->used = (u64)g_pages.used * PAGE;
    s->kept = (u64)g_pages.dirty * PAGE;
    s->given_back = (u64)(g_pages.purged - g_pages.refused) * PAGE;
    s->refused = (u64)g_pages.refused * PAGE;
    GIVE(&g_pages.lock);
    take(&g_big.lock);
    s->big = g_big.nlive;
    s->big_bytes = g_big.bytes;
    s->big_kept_bytes = g_big.kept_bytes;
    GIVE(&g_big.lock);
    s->twice = (u32)g_twice;
    s->wild = (u32)g_wild;
    s->libc = g_libc != 0;
    s->foreign = g_foreign;
    s->foreign_p = g_foreign_p;
    s->foreign_from = g_foreign_from;
}

/* The whole of it looked over, for the tests: every list, every run, every count. NULL: all of it is right, or what is not. Nobody else may be in it. */
const char *mg_heap_check(void)
{
    u32 i, k, used = 0, dirty = 0, free_runs = 0, listed = 0, chunks = 0, b;
    for (i = 0; i < MG_COUNT(g_mine); i++) {
        chunk *c = (chunk *)((mg_addr)i << CHUNK_BITS);
        bool was_free = false;
        if (!g_mine[i]) continue;
        chunks++;
        for (k = 0; k < HEAD; k++) if (c->pages[k].kind != P_HEAD) return "a chunk's head";
        while (k < PAGES) {
            const page *r = &c->pages[k];
            u32 j, d = 0;
            if (!r->n || k + r->n > PAGES) return "a run's length";
            for (j = 0; j < r->n; j++) {
                const page *p = &c->pages[k + j];
                if (r->kind == P_FREE ? j == 0 && p->kind != P_FREE : p->kind != r->kind || p->first != k) return "a page of a run";
                d += p->dirty;
            }
            if (r->kind == P_FREE) {
                if (was_free) return "two free runs side by side";
                if (c->pages[k + r->n - 1].kind != P_FREE || (r->n > 1 && c->pages[k + r->n - 1].first != k)) return "a free run's end";
                if (d != r->used) return "a free run's dirty pages";
                dirty += d;
                free_runs++;
            } else if (r->kind == P_SLAB) {
                u32 freed = 0;
                const void *q;
                for (q = r->freed; q; q = (const void *)(mg_addr)(LINK(q) & ~1u)) {
                    if (chunk_of(q) != c || c->pages[((mg_addr)q & (CHUNK - 1)) / PAGE].first != k) return "a slab's freed block";
                    if (++freed > k_class[r->cls].count) return "a slab's list";
                }
                if (r->used + freed != r->made || r->made > k_class[r->cls].count || r->n != k_class[r->cls].pages) return "a slab's count";
                used += r->n;
            } else if (r->kind == P_RUN) used += r->n;
            else return "a run's kind";
            was_free = r->kind == P_FREE;
            k += r->n;
        }
    }
    for (b = 0; b < BINS; b++) {
        const page *r;
        if (!g_pages.bin[b] != !(g_pages.some[b / 32] >> (b % 32) & 1)) return "a list's bit";
        for (r = g_pages.bin[b]; r; r = r->next, listed++)
            if (r->kind != P_FREE || bin_of(r->n) != b || (r->next && r->next->prev != r)) return "a list of free runs";
    }
    for (i = 0; i < CLASSES; i++) {
        const page *s;
        for (s = g_class[i].open; s; s = s->next)
            if (s->kind != P_SLAB || s->cls != i || s->used >= k_class[i].count || (s->next && s->next->prev != s)) return "a class's open slabs";
    }
    if (listed != free_runs) return "free runs in no list";
    if (used != g_pages.used || dirty != g_pages.dirty || chunks != g_pages.chunks) return "the counts";
    return NULL;
}

/* ------------------------------------------------------------------ a copy of the process */

/* fork: nobody in it as the process is copied; and the copy's locks are its own, for they know their owners by the parent's threads. */
static void copy_begins(void)
{
    int i;
    for (i = 0; i < CLASSES; i++) pthread_mutex_lock(&g_class[i].lock);
    pthread_mutex_lock(&g_big.lock);
    pthread_mutex_lock(&g_pages.lock);
}
static void copy_made(void)
{
    int i;
    pthread_mutex_unlock(&g_pages.lock);
    pthread_mutex_unlock(&g_big.lock);
    for (i = CLASSES; i-- > 0;) pthread_mutex_unlock(&g_class[i].lock);
}
/* What another thread of the parent's had out of the lists as the process was copied, to give its pages back (purge): that thread is not here, and they are free again. */
static void leaving_back(void)
{
    u32 m, k;
    for (m = 0; m < MG_COUNT(g_mine); m++) {
        chunk *const c = (chunk *)((mg_addr)m << CHUNK_BITS), *gone;
        for (k = HEAD; g_mine[m] && k < PAGES;) {
            page *const r = &c->pages[k];
            const u32 n = r->n;
            u32 j, dirty = 0;
            k += n;
            if (r->kind != P_LEAVING) continue;
            for (j = 0; j < n; j++) dirty += c->pages[k - n + j].dirty;
            dirty_less(r->used - dirty);
            r->kind = c->pages[k - 1].kind = P_FREE;
            gone = run_back(c, k - n, n, dirty);
            if (gone) munmap(gone, CHUNK);
        }
    }
}

static void copy_is(void)
{
    int i;
    pthread_mutex_init(&g_pages.lock, NULL);
    pthread_mutex_init(&g_big.lock, NULL);
    for (i = 0; i < CLASSES; i++) pthread_mutex_init(&g_class[i].lock, NULL);
    leaving_back();
}

static void __attribute__((constructor)) heap_ready(void)
{
#if !defined(MG_HEAP_TEST)
    const char *as = getenv("MEGLER_HEAP");
    if ((as && !strcmp(as, "libc")) || access("/accounts/1000/shared/misc/megler/flags/no-own-heap", F_OK) == 0) g_libc = 1;
#endif
    pthread_atfork(copy_begins, copy_made, copy_is);
}
#endif

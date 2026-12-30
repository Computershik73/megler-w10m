/*
 * malloc and mmap for guest code.
 *
 * The guest frees with free() whatever malloc, memalign or posix_memalign gave
 * it, and the host's allocators do not all agree to that (an aligned block on
 * Windows has its own free). So every guest block carries a small header that
 * says where the host's block starts, and free() needs to know nothing else.
 * A thread that allocates a lot keeps the small blocks it frees in a cache of
 * its own, as jemalloc's threads do on Android ("each thread's cache", below).
 */
#include "mg_bionic.h"

#include <stdio.h>

#include "mg_fd.h"

#include "../mg_core.h"
#include "../arm/mg_shadow.h"
#include "../artvm/mg_artvm.h"
#include "../dvm/mg_dvm_internal.h"
#include "../ld/mg_ld.h"
#include "../run/mg_apart.h"

typedef struct ghdr {
    u32 offset;            /* from the host block's start to the guest pointer */
    u32 size;              /* what the guest asked for */
} ghdr;

#define HDR(p) ((ghdr *)((u8 *)(p) - sizeof(ghdr)))

/*
 * What the guest has asked malloc for and not freed, in bytes, modulo 2^32 (mg_g_malloc_bytes): its blocks are the host's.
 * A thread with a cache counts its own in it (tcache.malloced); this word is the rest's, and the ended caches'.
 */
static volatile i32 g_malloced;

/*
 * The alignment of every block malloc gives, bionic's: Android 9's jemalloc hands out multiples of its quantum, 16 bytes,
 * but 8 on 32-bit ARM. Code built for the ABI counts on it -- x86-64's SSE stores (movaps) fault on a block of 8, and
 * exteraGram's libtmessages stopped so at its start when the header made every block 8 bytes off the host's 16.
 * The header is the last bytes of G_ALIGN before the guest's pointer, so a host block of G_ALIGN gives one of G_ALIGN.
 * The host's malloc gives two pointers' worth (Windows' MEMORY_ALLOCATION_ALIGNMENT, glibc's): less than G_ALIGN on 32-bit
 * x86, where every block is made as memalign's.
 */
#define G_ALIGN ((size_t)(MG_ARCH_ARM32 ? 8 : 16))
#define H_ALIGN (2 * sizeof(void *))
/*
 * And the size of every block is jemalloc's too, a multiple of that quantum and at least one: malloc(0) gives 16 bytes
 * (8 on 32-bit ARM), malloc(17) 32, and malloc_usable_size says so. Code that writes a little past what it asked for --
 * a terminating NUL into malloc(strlen(s)), a byte into malloc(0) -- writes into its own block on Android, and did here
 * into the next host block's header: MaxVibe's libqrcode.so writes a 0 into a block of malloc(0), which ended at the host
 * block's last byte once the header took G_ALIGN, and Windows found its heap corrupt a moment later, at another block
 * (c0000374, MaxVibe ending at its start one run in two on x64).
 */
#define USABLE(n) ((size_t)MG_ALIGN_UP((size_t)(n) ? (size_t)(n) : 1, G_ALIGN))
/*
 * A big block is at more than the quantum: jemalloc carves a block of a few hundred bytes or more from a run of its size
 * class, at a multiple of that class's own power of two, and gives one of a page or more a page of its own, so code
 * counts on such a block being at 16 or more on 32-bit ARM too -- zlib's NEON slide_hash in Geekbench 5's libgeekbench.so
 * loads its 64 KB hash table with vld1.16 {d16, d17}, [r2:128], an alignment fault at a block of 8 (the HP Elite x3, 688).
 * Every block of BIG_BLOCK bytes or more is at BIG_ALIGN here, the most a NEON load's hint asks for (32) and a cache line.
 */
#define BIG_BLOCK ((size_t)256)
#define BIG_ALIGN ((size_t)64)
static size_t block_align(size_t n) { return USABLE(n) >= BIG_BLOCK ? BIG_ALIGN : G_ALIGN; }

/*
 * The biggest block a thread's cache keeps (below), and the host's bytes behind a block of usable size u: u, but from
 * BIG_BLOCK to TC_MAX the top of u's bin there, eight to a doubling (264 to 288 bytes are 288, 2049 to 2304 are 2304), so
 * that every block of a bin is big enough for anything asked of the bin. A few per cent of those blocks' bytes; malloc_usable_size
 * stays USABLE.
 */
#define TC_MAX ((size_t)4096)
static size_t host_usable(size_t u)
{
    size_t step = BIG_BLOCK / 8;
    if (u <= BIG_BLOCK || u > TC_MAX) return u;
    while (u - 1 >= step * 16) step *= 2;
    return MG_ALIGN_UP(u, step);
}

/*
 * The flag malloc-guard, a diagnosis (64-bit processors; off by default): every block is followed by GUARD bytes of 0xFD
 * after its usable size, which free and realloc look at first, and the code that asked for the block (its caller's return
 * address) is kept in the spare bytes before the header. A block written past its end is said -- its size, how far past
 * and with what, and which library asked for it, usually the one that wrote -- and its guard is made whole again. Windows'
 * heap finds such damage only later, at another block, with nothing to say whose it was: MaxVibe ended so one run in two
 * (c0000374 in a calloc of the core's), and the guard found its libqrcode.so writing a byte into a block of malloc(0),
 * which had no byte to write then (USABLE above).
 */
/* Where the function this is written in returns to: called by a guest, an address in the guest's code (as mg_egl.c's). */
#if defined(_MSC_VER)
#include <intrin.h>
#pragma intrinsic(_ReturnAddress)
#define CALLER() _ReturnAddress()
#else
#define CALLER() MG_HOST_CALLER()
#endif

#define GUARD 64
static volatile i32 g_guard = -1;
static void guard_check(void *p, const char *at);
static MG_HOSTCB void guard_watch(void *unused);

static bool guarding(void)
{
    /* (Decided once, before the first block: a block made without a guard is never looked at for one.) */
    if (g_guard < 0) {
        bool on = H_ALIGN >= G_ALIGN && mg_flag("malloc-guard");
        if (mg_atomic_cas(&g_guard, -1, on ? 1 : 0) == -1 && on) {
            mg_thread *t = mg_thread_start(guard_watch, NULL, 64u * 1024u, "malloc-guard");
            if (t) mg_thread_detach(t);
        }
    }
    return g_guard > 0;
}

/*
 * The living guarded blocks, in a set (open addressing, removed ones marked): a thread looks at every one's guard each
 * second, for a block written past its end that is not freed while the app runs.
 */
#define LIVE_GONE ((void *)1)
static void **g_live;
static size_t g_live_cap, g_live_used;
static mg_lock g_live_lock = MG_LOCK_NAMED("malloc's live list");

static size_t live_slot(void *p, size_t cap) { return (size_t)(((u64)(mg_addr)p >> 4) * 0x9E3779B97F4A7C15ull >> 20) & (cap - 1); }

static void live_add(void *p)
{
    size_t i;
    mg_lock_acquire(&g_live_lock);
    if ((g_live_used + 1) * 2 > g_live_cap) {
        size_t cap = g_live_cap ? g_live_cap * 2 : 65536, k;
        void **was = g_live, **now = (void **)calloc(cap, sizeof(void *));
        if (!now) {
            mg_lock_release(&g_live_lock);
            return;
        }
        g_live_used = 0;
        for (k = 0; k < g_live_cap; k++)
            if (was[k] && was[k] != LIVE_GONE) {
                for (i = live_slot(was[k], cap); now[i]; i = (i + 1) & (cap - 1)) {}
                now[i] = was[k];
                g_live_used++;
            }
        free(was);
        g_live = now;
        g_live_cap = cap;
    }
    for (i = live_slot(p, g_live_cap); g_live[i] && g_live[i] != LIVE_GONE; i = (i + 1) & (g_live_cap - 1)) {}
    if (!g_live[i]) g_live_used++;
    g_live[i] = p;
    mg_lock_release(&g_live_lock);
}

static void live_remove(void *p)
{
    size_t i;
    mg_lock_acquire(&g_live_lock);
    if (g_live_cap)
        for (i = live_slot(p, g_live_cap); g_live[i]; i = (i + 1) & (g_live_cap - 1))
            if (g_live[i] == p) {
                g_live[i] = LIVE_GONE;
                break;
            }
    mg_lock_release(&g_live_lock);
}

static MG_HOSTCB void guard_watch(void *unused)
{
    (void)unused;
    mg_info("malloc-guard: every block malloc gives has a guard of %d bytes after it, looked at when it is freed and each "
            "second while it lives; freed blocks are kept poisoned, %d of them, before they are given back",
            GUARD, 8192);
    for (;;) {
        size_t k;
        mg_sleep_ns(1000000000ull);
        mg_lock_acquire(&g_live_lock);
        for (k = 0; k < g_live_cap; k++)
            if (g_live[k] && g_live[k] != LIVE_GONE) guard_check(g_live[k], "a look at the living");
        mg_lock_release(&g_live_lock);
    }
}

/* Where code is, said for the guard: library+offset and symbol. */
static void say_code(char *out, size_t n, mg_addr pc)
{
    const char *lib = NULL, *sym = NULL;
    const void *sym_addr = NULL, *base = NULL;
    if (pc) sym = mg_ld_symbol_at((const void *)pc, &lib, &sym_addr, &base);
    snprintf(out, n, "%p (%s+0x%lx, %s)", (void *)pc, lib ? lib : "?", (unsigned long)(base ? pc - (mg_addr)base : 0), sym ? sym : "?");
}

static void guard_check(void *p, const char *at)
{
    u8 *g;
    u32 first = GUARD, last = 0, i, off = HDR(p)->offset;
    char bytes[3 * 16 + 1], asked[200];
    if (off < sizeof(ghdr) || off > 2 * MG_PAGE) {
        /* (Not a header malloc wrote: the block's size cannot be taken from it, nor its guard looked at.) */
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) < 20) mg_err("malloc-guard: at %s, the header before the block at %p was overwritten (%08x %08x)", at, p, off, HDR(p)->size);
        return;
    }
    g = (u8 *)p + USABLE(HDR(p)->size);
    for (i = 0; i < GUARD; i++)
        if (g[i] != 0xFD) {
            if (first == GUARD) first = i;
            last = i;
        }
    if (first == GUARD) return;
    for (i = 0; i < 16 && first + i <= last; i++) snprintf(bytes + 3 * i, 4, "%02x ", g[first + i]);
    bytes[3 * i ? 3 * i - 1 : 0] = 0;
    say_code(asked, sizeof(asked), off >= 16 ? *(mg_addr *)((u8 *)p - off) : 0);
    mg_err("malloc-guard: at %s, a block of %u bytes at %p (%u usable) was written past its end, %u to %u bytes after it (%s); "
           "asked for at %s",
           at, (unsigned)HDR(p)->size, p, (unsigned)USABLE(HDR(p)->size), (unsigned)first, (unsigned)last, bytes, asked);
    memset(g, 0xFD, GUARD);
}


/*
 * And the freed: a guarded block is not given back at once but kept in a ring of QUARANTINE, its first POISONED bytes set
 * to 0xDD and its header marked FREED (its own offset and who freed it kept in its guard); a second free of it is said
 * and not done, and when it leaves the ring its bytes are looked at -- a block written after it was freed is said, with
 * who asked for it and who freed it. Blocks of a megabyte and more are given back at once.
 */
#define QUARANTINE 8192
#define POISONED 4096
#define FREED 0xF4EEF4EEu
static void *g_quarantine[QUARANTINE];
static u32 g_quarantine_next;
static mg_lock g_quarantine_lock = MG_LOCK_INIT;

static void release(void *p)
{
    u8 *g;
    u32 off, size = HDR(p)->size, n = size < POISONED ? size : POISONED, i;
    mg_addr freer, caller;
    if (HDR(p)->offset != FREED) {
        mg_err("malloc-guard: the header of the freed block at %p was overwritten after it was freed (%08x %08x); the block is kept",
               p, HDR(p)->offset, size);
        return;
    }
    g = (u8 *)p + USABLE(size);
    memcpy(&off, g, 4);
    memcpy(&freer, g + 8, sizeof(freer));
    for (i = 0; i < n && ((u8 *)p)[i] == 0xDD; i++) {}
    if (i < n) {
        char asked[200], freed[200];
        caller = off >= 16 ? *(mg_addr *)((u8 *)p - off) : 0;
        say_code(asked, sizeof(asked), caller);
        say_code(freed, sizeof(freed), freer);
        mg_err("malloc-guard: a block of %u bytes at %p was written after it was freed, first at +%u (%02x); asked for at %s, "
               "freed at %s", (unsigned)size, p, (unsigned)i, ((u8 *)p)[i], asked, freed);
    }
    free((u8 *)p - off);
}

/* free of a guarded block: false when it was freed already (said). */
static bool guarded_free(void *p, mg_addr freer)
{
    u8 *g;
    u32 off = HDR(p)->offset;
    void *out = NULL;
    if (off == FREED) {
        char freed[200], again[200];
        mg_addr first;
        memcpy(&first, (u8 *)p + USABLE(HDR(p)->size) + 8, sizeof(first));
        say_code(freed, sizeof(freed), first);
        say_code(again, sizeof(again), freer);
        mg_err("malloc-guard: a block of %u bytes at %p was freed twice: first at %s, again at %s", (unsigned)HDR(p)->size, p, freed,
               again);
        return false;
    }
    live_remove(p);
    guard_check(p, "free");
    if (HDR(p)->size >= (1u << 20)) {
        free((u8 *)p - off);
        return true;
    }
    g = (u8 *)p + USABLE(HDR(p)->size);
    memcpy(g, &off, 4);
    memcpy(g + 8, &freer, sizeof(freer));
    HDR(p)->offset = FREED;
    memset(p, 0xDD, HDR(p)->size < POISONED ? HDR(p)->size : POISONED);
    mg_lock_acquire(&g_quarantine_lock);
    out = g_quarantine[g_quarantine_next];
    g_quarantine[g_quarantine_next] = p;
    g_quarantine_next = (g_quarantine_next + 1) % QUARANTINE;
    mg_lock_release(&g_quarantine_lock);
    if (out) release(out);
    return true;
}

/*
 * Each thread's cache of the blocks it has freed, as Android's jemalloc keeps one for each thread (its tcache): a thread
 * that allocates a lot takes its small blocks from its cache and frees them into it, touching neither the host's heap nor
 * anything another thread touches. Before, every block came from the host's malloc and went back to its free, and every
 * one counted its bytes into one word that every thread added to: threads that allocated at once waited for each other
 * there, and in the heap's own lock where the heap is the NT heap. On this PC (x64, the NT heap) four threads freeing and
 * allocating blocks of mixed sizes made 1.4 to 1.6 times what one made, eight fewer than one, and four freeing and
 * allocating small pairs 1.26 times (mg_tests --malloc-bench); Geekbench 5's multi-core workloads, threads of C++ that
 * allocate all the time, scaled worse on the HP Elite x3 than Android's on the same phone (690).
 *
 * A cache keeps blocks of up to TC_MAX bytes in bins: one bin for each usable size below BIG_BLOCK, any block of which is
 * as good as any other, and eight to a doubling above it, whose blocks the host makes of the bin's top size (host_usable).
 * A bin keeps up to 16 blocks (8 above 128 bytes, 4 above a kilobyte), a cache TC_BYTES of the host's at most; a full bin
 * gives its older half back to the host, and every TC_TRIM takes and puts the cache gives back half of what each bin did
 * not need since the last time. A block in a cache is still the host's whole block, its header kept: any thread's cache
 * takes it, or the host's free, so a block freed by another thread than the one that made it -- a consumer's of a
 * producer's -- is no different, and nothing is owned. Big blocks, memalign's at more than a block's own alignment and
 * malloc-guard's are the host's at once.
 *
 * Only a thread that allocates fast has a cache: TC_WARM mallocs within TC_WARM_MS milliseconds. The hundreds of threads
 * an app has that seldom allocate keep none, and allocate as before. A thread that ends gives its cache back to the host,
 * whoever started it (mg_tls_alloc_ending: a fiber-local slot's callback on Windows). What a thread with a cache asks for
 * and frees is counted in its cache, and mg_g_malloc_bytes adds the caches up. The flag no-malloc-cache: no thread has
 * one, and malloc is as it was before (to tell its effect on a phone); none either while malloc-guard is on.
 */
#define TC_SMALL ((u32)(BIG_BLOCK / G_ALIGN) - 1)
#define TC_BINS (TC_SMALL + 33)
#define TC_BYTES ((u32)32768)
#define TC_TRIM 1024u
#define TC_WARM 256u
#define TC_WARM_MS 100u

typedef struct tcache {
    void *head[TC_BINS];               /* each bin's blocks, the last freed first, each linked through its first word */
    u8 count[TC_BINS];
    u8 low[TC_BINS];                   /* the fewest the bin has had since the last trim */
    u32 bytes;                         /* the host's bytes behind its blocks */
    u32 events;                        /* takes and puts since the last trim */
    volatile i32 malloced;             /* the thread's part of g_malloced */
    struct tcache *next, *prev;
} tcache;

/*
 * What malloc keeps of a thread, in one variable: each is looked up by itself where the compiler has no thread pointer to go by (QNX, host/mg_emutls_qnx.c: ten words of as many lines of the cache), and a malloc
 * looked up three of them, a free two.
 */
static MG_THREAD_LOCAL struct malloc_thread {
    tcache *cache;
    u32 mallocs, since;                /* towards a cache: the mallocs since `since` (milliseconds) */
    bool ended;                        /* the thread's cache has gone with its end */
    u32 made;                          /* bytes asked for since the thread's last mark (made) */
} t_malloc;

static tcache *g_caches;
static u32 g_cache_count;
static bool g_cache_slot_made;
static u32 g_cache_slot;
static mg_lock g_caches_lock = MG_LOCK_INIT;
/* Whether threads may have caches: -1 not decided yet (the flag no-malloc-cache), and the tests' mg_g_malloc_caches_allow. */
static volatile i32 g_caches_allowed = -1;

/* The bin of usable size u, G_ALIGN to TC_MAX: one for each size below BIG_BLOCK (2^8), then eight to a doubling. */
static u32 tc_bin(size_t u)
{
    u32 k = 8;
    if (u < BIG_BLOCK) return (u32)(u / G_ALIGN) - 1;
    if (u == BIG_BLOCK) return TC_SMALL;
    while ((u - 1) >> (k + 1)) k++;
    return TC_SMALL + 1 + (k - 8) * 8 + (u32)((u - 1) >> (k - 3)) - 8;
}

/* The host's bytes behind each block of bin b: host_usable of its sizes. */
static u32 tc_bin_bytes(u32 b)
{
    u32 r;
    if (b < TC_SMALL) return (b + 1) * (u32)G_ALIGN;
    if (b == TC_SMALL) return (u32)BIG_BLOCK;
    r = b - TC_SMALL - 1;
    return (r % 8 + 9) << (r / 8 + 5);
}

/* Both the host base and the guest pointer are aligned. Mark cached blocks in
   the unused low bit so a second free cannot insert one twice, even after
   other frees or on a thread without a cache. Clear it before reuse. */
#define TC_CACHED 1u
static void host_release(void *p) { free((u8 *)p - (HDR(p)->offset & ~TC_CACHED)); }

/*
 * The last small blocks that went into no cache (their thread has none, or no room in it), marked as a cache's are and kept a while before the
 * host's heap has them: a block freed twice is found so, and the second time left alone and said. Android's jemalloc (up to Android 10) finds
 * no such thing, it puts the block into the thread's tcache a second time, and apps with such a fault go on there; Windows' heap ends the
 * process at once, with nothing in the log but c0000374. Bilibili's logger frees a block of no bytes twice, on threads it has just made
 * (issue #160).
 */
#define RECENT 256
static void *volatile g_recent[RECENT];
static volatile i32 g_recent_next;

/* `p` kept; the one it takes the place of, whose turn it is to go back to the host, or NULL. */
static void *recent_put(void *p)
{
    void *volatile *at = &g_recent[(u32)mg_atomic_add(&g_recent_next, 1) % RECENT];
    void *was;
    HDR(p)->offset |= TC_CACHED;
    do was = *at;
    while (mg_atomic_cas_ptr(at, was, p) != was);
    if (was) HDR(was)->offset &= ~TC_CACHED;
    return was;
}

/* The `n` blocks of bin b freed longest ago given back to the host. */
static void bin_release(tcache *tc, u32 b, u32 n)
{
    void **link = &tc->head[b], *p;
    u32 keep = tc->count[b] - n, i;
    for (i = 0; i < keep; i++) link = (void **)*link;
    p = *link;
    *link = NULL;
    while (p) {
        void *next = *(void **)p;
        host_release(p);
        p = next;
    }
    tc->count[b] = (u8)keep;
    if (tc->low[b] > keep) tc->low[b] = (u8)keep;
    tc->bytes -= n * tc_bin_bytes(b);
}

/* Half of what each bin did not need since the last trim given back. */
static void cache_trim(tcache *tc)
{
    u32 b;
    tc->events = 0;
    for (b = 0; b < TC_BINS; b++) {
        if (tc->low[b]) bin_release(tc, b, (tc->low[b] + 1u) / 2u);
        tc->low[b] = tc->count[b];
    }
}

/* A block of n bytes from the cache, or NULL. */
static void *cache_take(tcache *tc, size_t n)
{
    size_t u = USABLE(n);
    u32 b;
    u8 *p;
    if (u > TC_MAX) return NULL;
    if (++tc->events >= TC_TRIM) cache_trim(tc);
    b = tc_bin(u);
    p = (u8 *)tc->head[b];
    if (!p) return NULL;
    tc->head[b] = *(void **)p;
    HDR(p)->offset &= ~TC_CACHED;
    if (--tc->count[b] < tc->low[b]) tc->low[b] = tc->count[b];
    tc->bytes -= tc_bin_bytes(b);
    HDR(p)->size = (u32)n;
    tc->malloced += (i32)n;
    return p;
}

/* The freed block p, of `size` bytes, kept in the cache: false when it is the host's to free. */
static bool cache_put(tcache *tc, void *p, u32 size)
{
    size_t u = USABLE(size), align;
    u32 b, bytes, room;
    if (u > TC_MAX) return false;
    /* (A memalign's block made at more than a block of its size is, or at less than a big block's: the host's.) */
    align = u >= BIG_BLOCK ? BIG_ALIGN : G_ALIGN;
    if (HDR(p)->offset > align + sizeof(ghdr) || ((mg_addr)p & (align - 1))) return false;
    if (++tc->events >= TC_TRIM) cache_trim(tc);
    b = tc_bin(u);
    bytes = tc_bin_bytes(b);
    room = bytes <= 128 ? 16 : bytes <= 1024 ? 8 : 4;
    if (tc->count[b] >= room) bin_release(tc, b, room / 2);
    if (tc->bytes + bytes > TC_BYTES) return false;
    HDR(p)->offset |= TC_CACHED;
    *(void **)p = tc->head[b];
    tc->head[b] = p;
    tc->count[b]++;
    tc->bytes += bytes;
    tc->malloced -= (i32)size;
    return true;
}

/* Every block of the cache given back to the host, its count to g_malloced, and the cache freed. */
static void cache_drop(tcache *tc)
{
    u32 b;
    for (b = 0; b < TC_BINS; b++)
        if (tc->count[b]) bin_release(tc, b, tc->count[b]);
    mg_lock_acquire(&g_caches_lock);
    if (tc->prev) tc->prev->next = tc->next;
    else g_caches = tc->next;
    if (tc->next) tc->next->prev = tc->prev;
    g_cache_count--;
    mg_atomic_add(&g_malloced, tc->malloced);
    mg_lock_release(&g_caches_lock);
    free(tc);
}

/* The thread ends (any thread: the host's slot with an end): its cache goes. */
static MG_HOSTCB void cache_end(void *v)
{
    tcache *tc = (tcache *)v;
#if !defined(MG_CORE_ELF)
    /* (The ELF core's thread-local variables are fiber-local data too, whose end may have come before this one: left alone there.) */
    if (t_malloc.cache == tc) {
        t_malloc.cache = NULL;
        t_malloc.ended = true;
    }
#endif
    cache_drop(tc);
}

/* A malloc on a thread with no cache: one made for it once it has allocated fast enough (TC_WARM in TC_WARM_MS), or NULL. */
static MG_NOINLINE tcache *cache_warm(struct malloc_thread *m)
{
    tcache *tc;
    u32 now;
    bool first = false;
    if (++m->mallocs < TC_WARM) return NULL;
    m->mallocs = 0;
    now = (u32)(mg_time_monotonic_ns() / 1000000u);
    if (now - m->since > TC_WARM_MS || m->ended) {
        m->since = now;
        return NULL;
    }
    if (g_caches_allowed < 0) g_caches_allowed = mg_flag("no-malloc-cache") ? 0 : 1;
    if (!g_caches_allowed) return NULL;
    tc = (tcache *)calloc(1, sizeof(*tc));
    if (!tc) return NULL;
    mg_lock_acquire(&g_caches_lock);
    if (!g_cache_slot_made) {
        g_cache_slot = mg_tls_alloc_ending(cache_end);
        g_cache_slot_made = first = true;
    }
    tc->next = g_caches;
    if (g_caches) g_caches->prev = tc;
    g_caches = tc;
    g_cache_count++;
    mg_lock_release(&g_caches_lock);
    mg_tls_set_ending(g_cache_slot, tc);
    m->cache = tc;
    if (first)
        mg_info("malloc: thread %u allocates fast enough to keep a cache of the small blocks it frees, the first to (the host's malloc "
                "takes its blocks from %s)", (unsigned)mg_thread_self_id(), mg_heap_kind());
    return tc;
}

/* The calling thread's cache, or NULL: none while malloc-guard is on. */
static inline tcache *thread_cache(struct malloc_thread *m)
{
    if (guarding()) return NULL;
    return m->cache ? m->cache : cache_warm(m);
}

/* The thread's part of g_malloced: its cache's, or the word all threads without one add to. */
static void counted(i32 delta)
{
    tcache *tc = t_malloc.cache;
    if (tc) tc->malloced += delta;
    else mg_atomic_add(&g_malloced, delta);
}

u64 mg_g_malloc_bytes(void)
{
    tcache *tc;
    u32 sum;
    mg_lock_acquire(&g_caches_lock);
    sum = (u32)mg_atomic_add(&g_malloced, 0);
    for (tc = g_caches; tc; tc = tc->next) sum += (u32)tc->malloced;
    mg_lock_release(&g_caches_lock);
    return sum;
}

void mg_g_malloc_caches(u32 *threads, u64 *bytes)
{
    tcache *tc;
    *bytes = 0;
    mg_lock_acquire(&g_caches_lock);
    *threads = g_cache_count;
    for (tc = g_caches; tc; tc = tc->next) *bytes += tc->bytes;
    mg_lock_release(&g_caches_lock);
}

void mg_g_malloc_caches_allow(int allow) { mg_atomic_xchg(&g_caches_allowed, allow < 0 ? -1 : allow ? 1 : 0); }

/* Whether a library only passes allocations on for its callers: C++'s runtime (its operator new), the C library. */
static bool relay_lib(const mg_lib *lib)
{
    const char *name = mg_ld_lib_name(lib);
    return !strncmp(name, "libc++", 6) || !strncmp(name, "libstdc++", 9) || !strncmp(name, "libgnustl", 9) || !strcmp(name, "libc.so");
}

/*
 * The library whose code asked for a block: the caller's; or, where the caller is C++'s runtime (an operator new) or no
 * library of the app's (the core's own strdup and the like), the first way back into another library of the app's on the
 * thread's stack above, up to `hi` -- not an unwinding, but it usually names who asked, as a fault's report does. `via`:
 * the runtime the block was asked for through, or NULL. NULL: none found (the platform's own code).
 */
static MG_READS_STACKS const mg_lib *asker(mg_addr caller, const mg_lib **via, const void *lo, const void *hi)
{
    volatile mg_addr here = 0;
    const mg_lib *lib = mg_ld_lib_of((const void *)MG_CODE_ADDR(caller)), *found;
    mg_addr at, end;
    *via = NULL;
    if (lib && !relay_lib(lib)) return lib;
    *via = lib;
    at = MG_ALIGN_DOWN((mg_addr)&here, (mg_addr)sizeof(mg_addr));
    /* (Only on the thread's own stack: a signal's handler may run on another, of a size of the app's choosing.) */
    if (!hi || at < (mg_addr)lo || at >= (mg_addr)hi) return NULL;
    end = (mg_addr)hi - at > 8192 ? at + 8192 : (mg_addr)hi;
    for (; at + sizeof(mg_addr) <= end; at += sizeof(mg_addr)) {
        mg_addr word = MG_CODE_ADDR(*(const mg_addr *)at);
        if (word < 0x10000 || !mg_ld_is_guest_code(word)) continue;
        found = mg_ld_lib_of((const void *)word);
        if (found && !relay_lib(found)) return found;
    }
    return NULL;
}

/* The calling thread's own stack, where a thread of Android code says it (none for one that never ran any). */
static const mg_gthread *stack_of(void)
{
    void **tp = (void **)mg_guest_tp_get();
    return tp ? (const mg_gthread *)tp[1] : NULL;
}
#define STACK_LO(g) ((g) ? (g)->stack_lo : NULL)
#define STACK_HI(g) ((g) ? (g)->stack_hi : NULL)

/* Who asked, for a line: "libwotblitz.so (through libc++_shared.so)", "libfoo.so", "the platform's code". */
static void asker_said(mg_addr caller, char *out, size_t n)
{
    const mg_gthread *g = stack_of();
    const mg_lib *via, *lib = asker(caller, &via, STACK_LO(g), STACK_HI(g));
    if (lib && via) snprintf(out, n, "%s (through %s)", mg_ld_lib_name(lib), mg_ld_lib_name(via));
    else if (lib) snprintf(out, n, "%s", mg_ld_lib_name(lib));
    else if (via) snprintf(out, n, "%s", mg_ld_lib_name(via));
    else snprintf(out, n, "the platform's code");
}

/*
 * A block the host's heap found no room for: its malloc gave NULL. In a 32-bit process that is a want of addresses, not of
 * memory -- the heap needs a free stretch of them for a segment of its own, or, for a block of more than about half a
 * megabyte, one of the block's size (the segment heap maps such a block alone) -- and none was there. World of Tanks Blitz
 * ended so on the HP Elite x3 (0.1.0.843), an operator new of its C++ refused (std::terminate, then the game's own write
 * at 0), with both of the reserves of addresses the core keeps (mg_host.h) still kept: they went to mappings, libraries,
 * the Java heap and Mesa's buffers that found no room, never to malloc. Now one goes to such a block too, which is asked
 * for once more there (the smallest reserve that holds it; none when it is bigger than every reserve), and the first few
 * such blocks are said, with who asked and how the addresses stood. True: a reserve was given, ask again.
 */
/*
 * The addresses out (mg_mmap_census_line), said twice at most for each `what`: the first time, and the first time with no
 * reserve of addresses left to give (mg_host.h) -- on Instagram's phone the first came 17 s before the end, a reserve
 * still kept, and that was not where the end was.
 */
static void out_census(volatile i32 *said, const char *what)
{
    char when[120];
    const bool none_left = !mg_host_reserve_held(NULL);
    const i32 was = *said;
    if (was >= 2 || (was == 1 && !none_left)) return;
    if (mg_atomic_cas(said, was, none_left ? 2 : 1) != was) return;
    snprintf(when, sizeof(when), "as %s%s found no room", what, none_left ? ", no reserve of addresses left," : " first");
    mg_mmap_census_line(when);
}

static bool no_room(size_t bytes, mg_addr caller)
{
    static volatile i32 said, census_said;
    out_census(&census_said, "a block of malloc");
    if (mg_atomic_add(&said, 1) < 8) {
        u32 free_mb = 0, largest = 0, reserved = 0, committed = 0;
        char who[128];
        asker_said(caller, who, sizeof(who));
        mg_host_address_space(&free_mb, &largest, &reserved, &committed);
        mg_warn("malloc: a block of %u KB that %s asked for found no room in the host's heap: %u MB of addresses free, the "
                "largest stretch %u MB, %u MB reserved and %u committed; the app's malloc %u MB",
                (unsigned)((bytes + 1023) >> 10), who, (unsigned)free_mb, (unsigned)largest, (unsigned)reserved,
                (unsigned)committed, (unsigned)(mg_g_malloc_bytes() >> 20));
    }
    /* (Under ART the heap's tail goes at the next check, where the heap does not need it: artvm/mg_artvm.c, "the heap's tail".
       With nothing else to give, that is waited for a moment.) */
    mg_artvm_heap_out("a block of the app's malloc found no room", bytes);
    return mg_make_room(bytes, "a block of the app's malloc that found no room") || mg_artvm_heap_await();
}

/* For the tests: what a block of `bytes` that found no room does (no_room). */
bool mg_g_malloc_no_room(size_t bytes) { return no_room(bytes, (mg_addr)CALLER()); }

/*
 * The flag malloc-map-from-<KB> (16 to 4096; off by default, to compare on a phone): every block of the app's malloc of
 * that many kilobytes or more is a mapping of its own (mg_mem_alloc), given back whole when it is freed -- its addresses
 * free again for anyone, where the host's heap keeps those of what is freed in its segments for itself (no_room). What it
 * costs: each such block takes its size rounded up to the host's 64 KB of addresses while it lives, and a system call to
 * make and one to free. Its header's offset says so (MAPPED), the mapping's start that far before the block.
 */
#define MAPPED 0x80000000u
static volatile i32 g_map_from = -1;   /* bytes; 0: no block mapped so */

static void map_from_flag(const char *rest, void *user)
{
    long kb = strtol(rest, NULL, 10);
    if (kb >= 16 && kb <= 4096) *(i32 *)user = (i32)(kb << 10);
}

static size_t map_from(void)
{
    if (g_map_from < 0) {
        i32 bytes = 0;
        mg_flags_each("malloc-map-from-", map_from_flag, &bytes);
        if (bytes) mg_info("malloc: every block of %u KB or more is a mapping of its own, given back whole when freed (the flag malloc-map-from-%u)",
                           (unsigned)(bytes >> 10), (unsigned)(bytes >> 10));
        g_map_from = bytes;
    }
    return g_map_from ? (size_t)g_map_from : (size_t)-1;
}

/* For the tests: blocks of `bytes` or more mapped each on its own from now on (0: none; -1: as the flag says). */
void mg_g_malloc_map_from(i32 bytes) { g_map_from = bytes; }

static size_t mapped_span(u32 off, u32 n) { return MG_ALIGN_UP((size_t)off + host_usable(USABLE(n)), (size_t)MG_PAGE); }

/* One, or NULL where there is no stretch of addresses for it. */
static void *mapped_alone(size_t align, size_t n)
{
    const u32 off = (u32)(align > sizeof(ghdr) ? align : sizeof(ghdr));
    u8 *base = (u8 *)mg_mem_alloc(mapped_span(off, (u32)n)), *p;
    if (!base) return NULL;
    p = base + off;
    HDR(p)->offset = off | MAPPED;
    HDR(p)->size = (u32)n;
    counted((i32)n);
    return p;
}

static void *mapped_block(size_t align, size_t n, mg_addr caller)
{
    void *p = mapped_alone(align, n);
    if (!p && no_room(n, caller)) p = mapped_alone(align, n);
    if (!p) mg_set_errno(GE_NOMEM);
    return p;
}

/*
 * A block of 64 MB or more in a 32-bit process is a mapping of its own whose pages are committed as they are touched, as Linux gives every block's: the host's heap commits it whole.
 *
 * WeChat 6.6.7 asks for 200 MB in each of its processes as it starts (libwechatcommon.so), to have that many addresses in one piece for its web pages later, and touches none of it.
 * That was 200 MB of what Windows lets the app have; and the app's processes are one process here, with one 2 GB of addresses: the next to ask found no such stretch, its operator new
 * ended it (site report #402, a Lumia 950: 480 MB free, 92 in one piece). Android's processes have 3 or 4 GB each. So where there is no room for one, it is
 * given a block of the same size that another of the app's processes has and nobody has touched yet: two blocks nobody writes to are not to be told apart. (Should both write into
 * it after all they write over each other's; without it the second would not run at all.) The flag malloc-large-committed: the host's heap makes them, as before.
 */
#define TOUCHED 0x20000000u
static size_t g_touched_from = sizeof(void *) == 4 ? (size_t)64 << 20 : (size_t)-1;
static struct touched_block {
    u8 *base;                          /* NULL: none */
    size_t span;
    int scope;                         /* whose it was first */
    int owners;
} g_touched[16];
static mg_lock g_touched_lock = MG_LOCK_NAMED("malloc's largest blocks");
static u8 *touched_map(size_t span, mg_addr caller);
static bool touched_by_nobody(const u8 *base);
static void touched_unmap(u8 *base, size_t span);

/* For the tests: from how many bytes on (0: as it is by default); and the next ones asked for by a library of that class scope, with no room for one (-1: as it is). */
static int g_touched_scope = -1;
void mg_g_malloc_touched_from(size_t bytes) { g_touched_from = bytes ? bytes : sizeof(void *) == 4 ? (size_t)64 << 20 : (size_t)-1; }
void mg_g_malloc_touched_scope(int scope) { g_touched_scope = scope; }

static void *touched_block(size_t align, size_t n, mg_addr caller)
{
    static int none = -1;
    const u32 off = (u32)(align > sizeof(ghdr) ? align : sizeof(ghdr));
    const size_t span = MG_ALIGN_UP(mapped_span(off, (u32)n), (size_t)65536);
    const mg_lib *lib = mg_ld_lib_of((const void *)MG_CODE_ADDR(caller));
    const int scope = g_touched_scope >= 0 ? g_touched_scope : lib ? mg_ld_lib_scope(lib) : 0;
    u8 *base, *p = NULL;
    int i, of = -1;
    if (none < 0) none = mg_flag("malloc-large-committed") ? 1 : 0;
    if (none) return NULL;
    base = g_touched_scope >= 0 ? NULL : touched_map(span, caller);
    mg_lock_acquire(&g_touched_lock);
    if (base) {
        for (i = 0; i < (int)MG_COUNT(g_touched) && g_touched[i].base; i++) {}
        if (i < (int)MG_COUNT(g_touched)) {
            g_touched[i].base = base;
            g_touched[i].span = span;
            g_touched[i].scope = scope;
            g_touched[i].owners = 1;
        }
    } else {
        for (i = 0; i < (int)MG_COUNT(g_touched) && !base; i++)
            if (g_touched[i].base && g_touched[i].span == span && g_touched[i].scope != scope && HDR(g_touched[i].base + off)->offset == (off | TOUCHED) &&
                HDR(g_touched[i].base + off)->size == (u32)n && touched_by_nobody(g_touched[i].base)) {
                base = g_touched[i].base;
                of = g_touched[i].scope;
                g_touched[i].owners++;
            }
    }
    mg_lock_release(&g_touched_lock);
    if (!base) return NULL;
    p = base + off;
    counted((i32)n);
    if (of < 0) {
        HDR(p)->offset = off | TOUCHED;
        HDR(p)->size = (u32)n;
    } else {
        mg_warn("malloc: a block of %u KB for %s of the process of scope %d found no room: it is the one of that size the process of scope %d has, which nobody has touched",
                (unsigned)(n >> 10), lib ? mg_ld_lib_name(lib) : "the platform's code", scope, of);
    }
    return p;
}

static void touched_free(u8 *p)
{
    const u32 off = HDR(p)->offset & ~TOUCHED;
    const size_t span = MG_ALIGN_UP(mapped_span(off, HDR(p)->size), (size_t)65536);
    u8 *const base = p - off;
    int i, left = 0;
    mg_lock_acquire(&g_touched_lock);
    for (i = 0; i < (int)MG_COUNT(g_touched); i++)
        if (g_touched[i].base == base) {
            left = --g_touched[i].owners;
            if (!left) g_touched[i].base = NULL;
            break;
        }
    mg_lock_release(&g_touched_lock);
    if (!left) touched_unmap(base, span);
}

/*
 * Blocks out of the gaps. The host's heap takes its addresses a megabyte at a time (the segment heap's segments, each at a
 * multiple of a megabyte), and has no room for 17 KB where 88 MB are free in smaller stretches: Arknights ended so
 * (0.1.0.977, HP Elite x3). What it refuses, with nothing left to give it (no_room), is made here, of pieces of 64 KB, the
 * smallest stretch Windows gives addresses in, each shared by blocks of one size; a block of more than half a piece is a
 * mapping of its own (mapped_alone). A block's header says so (GAP), the piece's start that far before it. The host's heap
 * is asked first for every block, so that these are made only while it refuses, and a piece goes back to the system with
 * the last of its blocks.
 */
#define GAP 0x40000000u
#define GAP_PIECE ((size_t)65536)
#define GAP_FIRST ((size_t)64)         /* its first block's place, the header right before it as every block's */
#define GAP_MOST ((size_t)28672)       /* the most a block takes of one, its header among it */
#define GAP_LISTS 36
typedef struct gap_piece {
    struct gap_piece *next, *prev;     /* in its size's list while it has room */
    void *freed;                       /* its blocks given back, the last first, each with the next one's address */
    u32 slot, slots;                   /* what each of its blocks takes, and how many it holds */
    u32 made, used;                    /* how many were made so far, and how many live */
} gap_piece;
static struct {
    gap_piece *open[GAP_LISTS];        /* the pieces with room, by size */
    u32 pieces, blocks, say;
} g_gaps;
static mg_lock g_gaps_lock = MG_LOCK_NAMED("malloc's gaps");

/* What a block of `need` bytes, its header among them, takes of a piece, and that size's list: to 256 in steps of 32, above it four sizes to a doubling. */
static u32 gap_slot(size_t need, int *list)
{
    size_t step = 64;
    int i = 8;
    if (need <= 256) {
        need = MG_ALIGN_UP(need, (size_t)32);
        *list = (int)(need / 32) - 1;
        return (u32)need;
    }
    for (; need > step * 8; step *= 2) i += 4;
    *list = i + (int)((need - 1) / step) - 4;
    return (u32)MG_ALIGN_UP(need, step);
}

/* A block of n bytes at a multiple of `align`, zeroed for calloc's, out of the gaps; NULL where not one of 64 KB is left. */
static void *gap_block(size_t align, size_t n, bool zero)
{
    size_t need = host_usable(USABLE(n)) + sizeof(ghdr);
    u32 pieces = 0, blocks = 0, slot;
    gap_piece *g;
    int list;
    u8 *p;
    if (guarding() || align > MG_PAGE) return NULL;
    if (align > BIG_ALIGN || need > GAP_MOST) return mapped_alone(align > BIG_ALIGN ? align : BIG_ALIGN, n);
    if (align > 32 && need <= 256) need = 257;     /* (at a multiple of 64, as the bigger ones are) */
    slot = gap_slot(need, &list);
    mg_lock_acquire(&g_gaps_lock);
    g = g_gaps.open[list];
    if (!g) {
        g = (gap_piece *)mg_mem_alloc(GAP_PIECE);
        if (!g) {
            mg_lock_release(&g_gaps_lock);
            return NULL;
        }
        g->slot = slot;
        g->slots = (u32)((GAP_PIECE - GAP_FIRST) / slot);
        g_gaps.open[list] = g;
        if (++g_gaps.pieces > g_gaps.say) {
            g_gaps.say = g_gaps.pieces * 4 - 1;
            pieces = g_gaps.pieces;
            blocks = g_gaps.blocks + 1;
        }
    }
    p = (u8 *)g->freed;
    if (p) g->freed = *(void **)p;
    else p = (u8 *)g + GAP_FIRST + (size_t)slot * g->made++;
    if (++g->used == g->slots) {                   /* full: out of the list, whose first it is */
        g_gaps.open[list] = g->next;
        if (g->next) g->next->prev = NULL;
        g->next = NULL;
    }
    g_gaps.blocks++;
    mg_lock_release(&g_gaps_lock);
    HDR(p)->offset = (u32)(p - (u8 *)g) | GAP;
    HDR(p)->size = (u32)n;
    if (zero) memset(p, 0, USABLE(n));
    counted((i32)n);
    if (pieces)
        mg_info("malloc: what the host's heap has no room for is made of the gaps between others' addresses, 64 KB at a time: "
                "%u such pieces now, %u blocks in them", (unsigned)pieces, (unsigned)blocks);
    return p;
}

static void gap_free(void *p)
{
    gap_piece *g = (gap_piece *)((u8 *)p - (HDR(p)->offset & ~GAP));
    bool empty;
    int list;
    gap_slot(g->slot, &list);
    mg_lock_acquire(&g_gaps_lock);
    HDR(p)->offset |= TC_CACHED;                   /* (freed again, it is left undone and said, as a cached block) */
    *(void **)p = g->freed;
    g->freed = p;
    g_gaps.blocks--;
    if (g->used-- == g->slots) {                   /* room in it again */
        g->next = g_gaps.open[list];
        if (g->next) g->next->prev = g;
        g_gaps.open[list] = g;
    }
    empty = !g->used;
    if (empty) {
        if (g->prev) g->prev->next = g->next;
        else g_gaps.open[list] = g->next;
        if (g->next) g->next->prev = g->prev;
        g_gaps.pieces--;
    }
    mg_lock_release(&g_gaps_lock);
    if (empty) mg_mem_release(g, GAP_PIECE);
}

u32 mg_g_malloc_gaps(u32 *blocks)
{
    u32 pieces;
    mg_lock_acquire(&g_gaps_lock);
    pieces = g_gaps.pieces;
    if (blocks) *blocks = g_gaps.blocks;
    mg_lock_release(&g_gaps_lock);
    return pieces;
}

/*
 * A block the app has freed and reads again. On Android its page stays: jemalloc, and scudo after it, keep the pages small
 * blocks lay in, or give back what is in them at most (madvise, and they read as zeros), and code with such a mistake in it
 * runs so for years. Windows' heap decommits them, and the read ended the app: Discord 233.12 closes a database and closes it
 * once more as its object goes; SQLite looks into what was the handle, finds that it is none and says SQLITE_MISUSE -- on
 * Android; here, as soon as a message was sent, "access violation in libkv_storage.so" (report #347). So a page of the
 * heap's that is not there, in a megabyte in which a block of the app's was freed, is committed again when it is read, zero
 * (fix_fault_kind). The heap commits it itself as it needs it, there or not. The megabytes by their numbers and one more, a
 * place each: 0 is none. (By their numbers alone the first megabyte was in every empty table: a read through null had "its
 * page" committed, which at null is a page anywhere Windows likes, and was run again, and so on until no address was left --
 * and ART reads through null wherever compiled code meets a null reference. TikTok Lite did not start on 994, on an HP Elite
 * x3, and Facebook had 117 MB in one piece where it had 868.)
 */
static u32 g_freed_mb[4096];
static volatile i32 g_freed_reads;
static void freed_at(const void *p)
{
    const u32 mb = (u32)((mg_addr)p >> 20);
    if (g_freed_mb[mb & 4095] != mb + 1) g_freed_mb[mb & 4095] = mb + 1;
}
static bool freed_near(mg_addr at)
{
    const u32 mb = (u32)(at >> 20);
    /* (Below 64 KB nothing is ever anybody's: a null pointer, and what is read a little past one.) */
    return at >= 0x10000 && g_freed_mb[mb & 4095] == mb + 1;
}
u32 mg_g_malloc_freed_reads(void) { return (u32)g_freed_reads; }

/* The host's part of a block given back: a mapping of its own whole, a gap's to its piece, else the host's heap's block. */
static void host_free(void *p)
{
    const u32 off = HDR(p)->offset;
    if (off & MAPPED) mg_mem_release((u8 *)p - (off & ~MAPPED), mapped_span(off & ~MAPPED, HDR(p)->size));
    else if (off & TOUCHED) touched_free((u8 *)p);
    else if (off & GAP) gap_free(p);
    else {
        freed_at(p);
        freed_at((u8 *)p + HDR(p)->size);
        free((u8 *)p - off);
    }
}

/* The host's heap's bytes, zeroed for calloc's, asked for once more where room was made for them; or `raw`, a block of its, grown or shrunk to them, there or elsewhere. */
static volatile i32 g_host_out;        /* (for the tests: it has room for nothing) */
void mg_g_malloc_host_out(bool out) { mg_atomic_xchg(&g_host_out, out); }

static u8 *host_block(size_t bytes, bool zero, mg_addr caller)
{
    u8 *raw = g_host_out ? NULL : (u8 *)(zero ? calloc(1, bytes) : malloc(bytes));
    if (!raw && no_room(bytes, caller) && !g_host_out) raw = (u8 *)(zero ? calloc(1, bytes) : malloc(bytes));
    return raw;
}

static u8 *host_grown(u8 *raw, size_t bytes, mg_addr caller)
{
    u8 *grown = g_host_out ? NULL : (u8 *)realloc(raw, bytes);
    if (!grown && no_room(bytes, caller) && !g_host_out) grown = (u8 *)realloc(raw, bytes);
    if (grown && grown != raw) freed_at(raw);
    return grown;
}

/* A block of n bytes at a multiple of align, its header right before it, from a host block made bigger to hold both
   (zeroed by the host for calloc's). */
static void *aligned_block(size_t align, size_t n, bool zero, mg_addr caller)
{
    size_t extra = guarding() ? GUARD : 0, bytes;
    u8 *raw, *p;
    if ((align & (align - 1)) || n > 0x7FFFFF00u - align) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    /* (A mapping's pages are zero: calloc's block is made as malloc's.) */
    if (!extra && n >= map_from() && align <= MG_PAGE) return mapped_block(align, n, caller);
    if (!extra && n >= g_touched_from && align <= MG_PAGE && (p = (u8 *)touched_block(align, n, caller)) != NULL) return p;
    bytes = host_usable(USABLE(n)) + align + sizeof(ghdr) + extra;
    raw = host_block(bytes, zero, caller);
    if (!raw) {
        if ((p = (u8 *)gap_block(align, n, zero)) == NULL) mg_set_errno(GE_NOMEM);
        return p;
    }
    p = (u8 *)MG_ALIGN_UP((mg_addr)raw + sizeof(ghdr), (mg_addr)align);
    HDR(p)->offset = (u32)(p - raw);
    HDR(p)->size = (u32)n;
    if (extra) {
        if (p - raw >= 16) *(mg_addr *)raw = caller;
        memset(p + USABLE(n), 0xFD, GUARD);
        live_add(p);
    }
    counted((i32)n);
    return p;
}

/* malloc's block (zeroed for calloc's): at G_ALIGN after the host's, or made as memalign's where the host gives less or
   the block is big (BIG_BLOCK). */
static void *plain_block(size_t n, bool zero, mg_addr caller)
{
    size_t extra = guarding() ? GUARD : 0, align = block_align(n);
    u8 *raw;
    if (H_ALIGN < G_ALIGN || align > G_ALIGN) return aligned_block(align, n, zero, caller);
    raw = host_block(USABLE(n) + G_ALIGN + extra, zero, caller);
    if (!raw) {
        if ((raw = (u8 *)gap_block(align, n, zero)) == NULL) mg_set_errno(GE_NOMEM);
        return raw;
    }
    HDR(raw + G_ALIGN)->offset = (u32)G_ALIGN;
    HDR(raw + G_ALIGN)->size = (u32)n;
    if (extra) {
        *(mg_addr *)raw = caller;
        memset(raw + G_ALIGN + USABLE(n), 0xFD, GUARD);
        live_add(raw + G_ALIGN);
    }
    counted((i32)n);
    return raw + G_ALIGN;
}

/*
 * Who makes the app's malloc's blocks, and of what sizes: whenever a thread has asked for another MADE_SAMPLE bytes, the
 * block that crossed the mark is counted, once for each mark it crossed, for the library that asked (asker) and for its
 * size's class -- the segment heap's ways: its low-fragmentation heap to 16 KB, its blocks of variable size to 128 KB, its
 * pages in a segment to 508 KB, larger ones mapped each alone. The memory lines say it (mg_g_malloc_made), and start
 * again. World of Tanks Blitz's malloc grew from 107 MB to 270 MB in ten seconds on 0.1.0.843, after the WebView of its
 * ads came (whose Chromium allocates in its own mappings and never calls malloc), and nothing said whose. What is made,
 * not what is kept: blocks freed meanwhile count too.
 */
#define MADE_SAMPLE ((u32)256 * 1024)
#define MADE_LIBS 24
static struct {
    const mg_lib *lib, *via;            /* via: C++'s runtime it was asked for through, or NULL */
    u32 marks;
} g_made[MADE_LIBS];
static u32 g_made_platform, g_made_more, g_made_size[5];
static mg_lock g_made_lock = MG_LOCK_INIT;

static MG_NOINLINE void made_marked(struct malloc_thread *m, size_t n, mg_addr caller)
{
    const u32 marks = m->made / MADE_SAMPLE;
    const mg_gthread *g = stack_of();
    const mg_lib *via, *lib;
    int i;
    m->made %= MADE_SAMPLE;
    lib = asker(caller, &via, STACK_LO(g), STACK_HI(g));
    mg_lock_acquire(&g_made_lock);
    g_made_size[n <= 16384 ? 0 : n <= 131072 ? 1 : n <= 520192 ? 2 : n <= ((size_t)4 << 20) ? 3 : 4] += marks;
    if (!lib && !via) {
        g_made_platform += marks;
    } else {
        for (i = 0; i < MADE_LIBS && g_made[i].marks && (g_made[i].lib != lib || g_made[i].via != via); i++) {}
        if (i == MADE_LIBS) {
            g_made_more += marks;
        } else {
            g_made[i].lib = lib;
            g_made[i].via = via;
            g_made[i].marks += marks;
        }
    }
    mg_lock_release(&g_made_lock);
}

/* `n` bytes asked for by the code at `caller`: a mark crossed is counted (made_marked). */
static inline void made(struct malloc_thread *m, size_t n, mg_addr caller)
{
    m->made += n > ((size_t)1 << 30) ? (u32)1 << 30 : (u32)n;
    if (m->made >= MADE_SAMPLE) made_marked(m, n, caller);
}

bool mg_g_malloc_made(char *out, size_t cap, u64 least)
{
    u32 all = 0, size[5], platform, more, marks[MADE_LIBS];
    const mg_lib *lib[MADE_LIBS], *via[MADE_LIBS];
    static const char *const k_size[5] = { "to 16 KB", "to 128 KB", "to 508 KB", "to 4 MB", "more" };
    size_t at;
    int i, j, n = 0;
    mg_lock_acquire(&g_made_lock);
    for (i = 0; i < 5; i++) all += g_made_size[i];
    if ((u64)all * MADE_SAMPLE < least || !all) {
        mg_lock_release(&g_made_lock);
        return false;
    }
    memcpy(size, g_made_size, sizeof(size));
    platform = g_made_platform;
    more = g_made_more;
    for (i = 0; i < MADE_LIBS && g_made[i].marks; i++, n++) {
        lib[i] = g_made[i].lib;
        via[i] = g_made[i].via;
        marks[i] = g_made[i].marks;
    }
    memset(g_made, 0, sizeof(g_made));
    memset(g_made_size, 0, sizeof(g_made_size));
    g_made_platform = g_made_more = 0;
    mg_lock_release(&g_made_lock);
    if (!cap) return true;
    out[0] = 0;
    at = 0;
    /* (Each piece written while there is room; `at` stays inside `out`.) */
#define MADE_ADD(...)                                                   \
    do {                                                                \
        int w_ = snprintf(out + at, cap - at, __VA_ARGS__);             \
        if (w_ > 0) at = at + (size_t)w_ < cap ? at + (size_t)w_ : cap - 1; \
    } while (0)
    MADE_ADD("%u MB made since the last line (sampled every %u KB); by who asked:", (unsigned)(((u64)all * MADE_SAMPLE) >> 20),
             (unsigned)(MADE_SAMPLE >> 10));
    /* (The most first, to the first eight; and the rest together.) */
    for (j = 0; j < 8; j++) {
        int best = -1;
        for (i = 0; i < n; i++)
            if (marks[i] && (best < 0 || marks[i] > marks[best])) best = i;
        if (best < 0) break;
        if (lib[best] && via[best])
            MADE_ADD("%s %s through %s %u%%", j ? "," : "", mg_ld_lib_name(lib[best]), mg_ld_lib_name(via[best]),
                     (unsigned)((u64)marks[best] * 100 / all));
        else
            MADE_ADD("%s %s %u%%", j ? "," : "", mg_ld_lib_name(lib[best] ? lib[best] : via[best]), (unsigned)((u64)marks[best] * 100 / all));
        marks[best] = 0;
    }
    for (i = 0; i < n; i++) more += marks[i];
    if (platform) MADE_ADD("%s the platform's code %u%%", j ? "," : "", (unsigned)((u64)platform * 100 / all));
    if (more) MADE_ADD("%s others %u%%", j || platform ? "," : "", (unsigned)((u64)more * 100 / all));
    MADE_ADD("; by size:");
    for (i = 0, j = 0; i < 5; i++)
        if (size[i]) MADE_ADD("%s %s %u%%", j++ ? "," : "", k_size[i], (unsigned)((u64)size[i] * 100 / all));
#undef MADE_ADD
    return true;
}

/*
 * For the main thread's census of its native methods (mg_java.c, hot_native): a thread of the runtime's says while it is in
 * malloc, calloc, realloc or free, and counts the calls, itself (mg_dvm_thread.in_malloc, mallocs, frees). What was is put
 * back as it leaves: realloc's malloc and free inside it are realloc's.
 */
static mg_dvm_thread *malloc_in(bool freeing, u8 *was)
{
    mg_dvm_thread *t = g_dvm.running ? mg_dvm_self_existing() : NULL;     /* (Under ART nobody asks, and nobody looks.) */
    *was = 0;
    if (!t) return NULL;
    *was = t->in_malloc;
    t->in_malloc = 1;
    if (freeing) t->frees++;
    else t->mallocs++;
    return t;
}

static void malloc_out(mg_dvm_thread *t, u8 was)
{
    if (t) t->in_malloc = was;
}

void *mg_g_malloc(size_t n)
{
    struct malloc_thread *m;
    tcache *tc;
    mg_dvm_thread *t;
    void *p = NULL;
    u8 was;
    if (n > 0x7FFFFF00u) {
        mg_set_errno(GE_NOMEM);
        return NULL;
    }
    t = malloc_in(false, &was);
    m = &t_malloc;
    made(m, n, (mg_addr)CALLER());
    if ((tc = thread_cache(m)) != NULL) p = cache_take(tc, n);
    if (!p) p = plain_block(n, false, (mg_addr)CALLER());
    malloc_out(t, was);
    return p;
}

void *mg_g_calloc(size_t n, size_t m)
{
    u64 total = (u64)n * (u64)m;
    struct malloc_thread *mine;
    tcache *tc;
    mg_dvm_thread *t;
    void *p = NULL;
    u8 was;
    if (total > 0x7FFFFF00u) {
        mg_set_errno(GE_NOMEM);
        return NULL;
    }
    t = malloc_in(false, &was);
    mine = &t_malloc;
    made(mine, (size_t)total, (mg_addr)CALLER());
    if ((tc = thread_cache(mine)) != NULL && (p = cache_take(tc, (size_t)total)) != NULL) memset(p, 0, USABLE((size_t)total));
    if (!p) p = plain_block((size_t)total, true, (mg_addr)CALLER());
    malloc_out(t, was);
    return p;
}

void mg_g_free(void *p)
{
    u32 size;
    tcache *tc;
    mg_dvm_thread *t;
    u8 was;
    if (!p) return;
    t = malloc_in(true, &was);
    size = HDR(p)->size;
    if (guarding()) {
        if (guarded_free(p, (mg_addr)CALLER())) counted(-(i32)size);
        malloc_out(t, was);
        return;
    }
    if (HDR(p)->offset & TC_CACHED) {
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) <= 5) {
            char by[200];
            say_code(by, sizeof(by), (mg_addr)CALLER());
            mg_warn("malloc: duplicate free of cached block %p (%u bytes), by %s: left alone", p, (unsigned)size, by);
        }
        malloc_out(t, was);
        return;
    }
    tc = t_malloc.cache;
    if (tc) {
        if (cache_put(tc, p, size)) {
            malloc_out(t, was);
            return;
        }
        tc->malloced -= (i32)size;
    } else {
        mg_atomic_add(&g_malloced, -(i32)size);
    }
    if (USABLE(size) <= BIG_BLOCK && HDR(p)->offset <= 2 * BIG_ALIGN) p = recent_put(p);
    if (p) host_free(p);
    malloc_out(t, was);
}

/*
 * memalign's block: at `align`, and at least where malloc's of its size is -- a big block at BIG_ALIGN. memalign(16, 300)
 * on 32-bit ARM was at 16 alone, where malloc(300) is at 64 and jemalloc's run of 320-byte blocks leaves one at 64 too.
 */
static void *g_memalign(size_t align, size_t n)
{
    if (align <= G_ALIGN) return mg_g_malloc(n);
    if (align < block_align(n)) align = block_align(n);
    made(&t_malloc, n, (mg_addr)CALLER());
    return aligned_block(align, n, false, (mg_addr)CALLER());
}

static void *g_realloc_marked(void *p, size_t n, mg_addr caller);

void *mg_g_realloc(void *p, size_t n)
{
    void *q;
    mg_dvm_thread *t;
    u8 was;
    if (!p) return mg_g_malloc(n);
    t = malloc_in(false, &was);
    q = g_realloc_marked(p, n, (mg_addr)CALLER());
    malloc_out(t, was);
    return q;
}

/* realloc's work, `caller` the code that called it (CALLER() of mg_g_realloc). */
static void *g_realloc_marked(void *p, size_t n, mg_addr caller)
{
    void *q;
    u32 old;
    if (!n) {
        mg_g_free(p);
        return NULL;
    }
    if (n > 0x7FFFFF00u) {
        mg_set_errno(GE_NOMEM);
        return NULL;
    }
    /* (What it grows by is made: made_marked.) */
    if (n > HDR(p)->size) made(&t_malloc, n - HDR(p)->size, caller);
    /* The host's bytes behind it the same, and its place what its new size asks for: it stays, the host not asked. */
    if (!guarding() && host_usable(USABLE(n)) == host_usable(USABLE(HDR(p)->size)) && !((mg_addr)p & (block_align(n) - 1))) {
        counted((i32)((u32)n - HDR(p)->size));
        HDR(p)->size = (u32)n;
        return p;
    }
    /* The host's realloc, in place where it can: a block at the quantum or at BIG_ALIGN (or a memalign's of no more) stays
       one, at what its new size asks for (block_align); where the host's new block puts it elsewhere, it is moved inside.
       (Not a block that grows to what is mapped on its own, malloc-map-from: made anew below, as a mapping is not the heap's.) */
    if (!guarding() && H_ALIGN >= G_ALIGN && HDR(p)->offset >= G_ALIGN && HDR(p)->offset <= BIG_ALIGN + sizeof(ghdr) && n < map_from()) {
        u32 was = HDR(p)->size, off = HDR(p)->offset;
        size_t align = block_align(n), keep = USABLE(was) < USABLE(n) ? USABLE(was) : USABLE(n), need;
        u8 *raw = (u8 *)p - off, *grown;
        if (align == G_ALIGN) {
            /* (Its contents first where the smaller block keeps them, G_ALIGN in, and back, with the header they went over, if
               the host cannot.) */
            if (off != G_ALIGN) memmove(raw + G_ALIGN, p, keep);
            grown = host_grown(raw, USABLE(n) + G_ALIGN, caller);
            if (!grown && off != G_ALIGN) {
                memmove(p, raw + G_ALIGN, keep);
                HDR(p)->offset = off;
                HDR(p)->size = was;
            }
            q = grown ? grown + G_ALIGN : NULL;
        } else {
            need = host_usable(USABLE(n)) + align + sizeof(ghdr);
            if (need < off + keep) need = off + keep;
            grown = host_grown(raw, need, caller);
            q = grown ? (u8 *)MG_ALIGN_UP((mg_addr)grown + sizeof(ghdr), (mg_addr)align) : NULL;
            if (grown && q != grown + off) memmove(q, grown + off, keep);
        }
        if (grown) {
            HDR(q)->offset = (u32)((u8 *)q - grown);
            HDR(q)->size = (u32)n;
            counted((i32)((u32)n - was));
            return q;
        }
        /* (No room for it in the host's heap: made anew, out of the gaps if need be.) */
    }
    /* An aligned block: the host cannot grow it in place and keep the alignment (nor a block's guard). */
    old = HDR(p)->size;
    q = plain_block(n, false, caller);
    if (!q) return NULL;
    memcpy(q, p, USABLE(old) < USABLE(n) ? USABLE(old) : USABLE(n));
    if (guarding()) {
        if (guarded_free(p, caller)) counted(-(i32)old);
    } else {
        mg_g_free(p);
    }
    return q;
}

char *mg_g_strdup(const char *s)
{
    size_t n = strlen(s) + 1;
    char *d = (char *)mg_g_malloc(n);
    if (d) memcpy(d, s, n);
    return d;
}

static int g_posix_memalign(void **out, size_t align, size_t n)
{
    void *p;
    if (align < sizeof(void *) || (align & (align - 1))) return GE_INVAL;
    p = g_memalign(align, n);
    if (!p) return GE_NOMEM;
    *out = p;
    return 0;
}

static void *g_aligned_alloc(size_t align, size_t n) { return g_memalign(align, n); }
static void *g_valloc(size_t n) { return g_memalign(MG_PAGE, n); }
static void *g_pvalloc(size_t n) { return g_memalign(MG_PAGE, MG_ALIGN_UP(n, MG_PAGE)); }
static size_t g_malloc_usable_size(const void *p) { return p ? USABLE(HDR(p)->size) : 0; }
static int g_mallopt(int param, int value) { (void)param; (void)value; return 1; }
static int g_malloc_trim(size_t pad) { (void)pad; return 0; }

/* bionic's struct mallinfo: ten size_t's, returned by value. */
typedef struct g_mallinfo_t {
    size_t arena, ordblks, smblks, hblks, hblkhd, usmblks, fsmblks, uordblks, fordblks, keepcost;
} g_mallinfo_t;

static g_mallinfo_t g_mallinfo(void)
{
    g_mallinfo_t m;
    u64 used = mg_mem_usage();
    memset(&m, 0, sizeof(m));
#if MG_GUEST_LP64
    m.uordblks = (size_t)used;
#else
    m.uordblks = used > 0xFFFFFFFFu ? 0xFFFFFFFFu : (size_t)used;
#endif
    m.arena = m.uordblks;
    return m;
}

static void *g_reallocarray(void *p, size_t n, size_t m)
{
    u64 total = (u64)n * (u64)m;
    if (total > 0x7FFFFF00u) {
        mg_set_errno(GE_NOMEM);
        return NULL;
    }
    return mg_g_realloc(p, (size_t)total);
}

/*
 * The C++ runtime's allocation functions, for apps that link the system's minimal libstdc++. Their names say size_t's
 * type as the Itanium ABI mangles it: unsigned int (j) in 32-bit Android, unsigned long (m) in 64-bit.
 */
#if MG_GUEST_LP64
#define CXX_SIZE "m"
#else
#define CXX_SIZE "j"
#endif
static void *g_new(size_t n)
{
    void *p = mg_g_malloc(n ? n : 1);
    if (!p) mg_guest_fatal("guest: operator new(%u) failed", (unsigned)n);
    return p;
}
static void *g_new_nothrow(size_t n, const void *tag) { (void)tag; return mg_g_malloc(n ? n : 1); }
static void g_delete(void *p) { mg_g_free(p); }
static void g_delete_nothrow(void *p, const void *tag) { (void)tag; mg_g_free(p); }
static void g_delete_sized(void *p, size_t n) { (void)n; mg_g_free(p); }

/* -------------------------------------------------------------------- mmap
 *
 * Anonymous memory and private copies of files, and shared memory: a MAP_SHARED mapping of an ashmem region or a memfd is
 * a view of the region's own pages (mg_fd_shm_map), so that every mapping of it, in any thread, is the same memory, as on
 * Linux. Chromium moves everything between its browser and its renderer through such regions (Mojo's data pipes, which
 * carry a page's bytes), mapping one twice: with each mapping a copy of the region, the renderer read nothing of what the
 * network wrote, and every page the WebView loaded was empty. A region asked for as
 * writable and executable at once -- a JIT's code heap -- is so on the host where
 * the phone allows it (mg_mem_rwx, the plain VirtualProtect; flag no-rwx: never),
 * and V8's code, written while it runs, costs no fault. Where it does not, it is
 * writable until something executes in it and executable until something writes
 * to it: the fault handler flips the page (mg_mmap_fix_fault), a fault and a
 * flip for every write after a run.
 * So are the pages of the app's own libraries it asks so of, to patch its code
 * (an inline hook: Instagram's libdistract rewrites a function of its
 * libc++_shared.so, and ended on the write while the page stayed executable).
 *
 * Anonymous memory mapped with no access (PROT_NONE) is address space and nothing more, as on Linux: reserved, not
 * committed, until mprotect gives some of it access (committed then, zeroed the first time); mapped again over itself
 * with no access (MAP_FIXED, PROT_NONE), what was there is given back, as Linux gives zeroed pages for it. Allocators
 * reserve that way and commit what they use: Chromium's PartitionAlloc its 2 MB super pages, a Chromium browser's linker
 * the range its library goes into. Each was committed whole before, and Windows counts committed memory against the app's
 * limit whether it is touched or not: a WebView in Spotify ended out of memory with 1586 MB committed and 307 MB of
 * address space free.
 *
 * A file mapped read-only and shared (MAP_SHARED, PROT_READ, the descriptor opened read-only) is a view of the file
 * itself (mg_fd_file_map), which costs the app no memory of its own: the WebView maps its ICU data and its .pak files so,
 * 55 MB of them, each read into memory of the app's before. So is a private read-only mapping of a file of the host's
 * own that nobody here writes (mg_fd_host_file_map: Windows's fonts, which Skia and FreeType map so, 13 to 21 MB each for
 * Chinese, Japanese and Korean, for as long as a typeface is used); making such a mapping writable later is refused
 * (EACCES), which nothing that maps a font does. So is a shared mapping of a file opened for reading and writing, to be
 * written or to be read (mg_fd_file_map_shared, shared_view_wanted): every mapping of the file is the same memory then, as
 * on Linux.
 * So are the segments of ART's compiled code, mapped privately over the reservation ART makes for an oat file (one view of
 * the file at its first segment: "oat views", below). Any other mapping of a file is a copy of what it holds.
 *
 * Anonymous memory an allocator is done with and gives back with madvise (MADV_DONTNEED, MADV_FREE) is the system's
 * again: its readable and writable pages are decommitted, and stay the app's -- touched again, a page is committed again,
 * zero, as Linux gives it (mg_mmap_fix_fault), and so is one the system itself is about to write into, which would refuse
 * rather than fault (before_system_write). Chromium's PartitionAlloc gives its free pages back so, and V8 the pages of its
 * heap; madvise did nothing before, and Play Store with Google's sign-in page had 1593 MB committed of its 2 GB when the
 * WebView ended. PartitionAlloc also counts on a page given back being zero when it is used again, as a block that has
 * to be zero is then not cleared.
 *
 * Save Go's (madvise by number from a library of Go's, mg_ld_lib_is_go): its runtime cuts its goroutines' stacks from its
 * heap, whose free pages its scavenger gives back so, and soon puts a goroutine on such pages; the first touch of one is
 * then the goroutine's own, on its stack, with the stack pointer on that page, and Windows lays a fault's records right
 * below the stack pointer, there being no other stack for them: it cannot, and ends the process before any handler runs
 * (a Go library's 1000 goroutines with 64 KB frames: every run that gave its heap back between two rounds of them). Go
 * says nothing when it uses such a page again (on Linux it need not), and GODEBUG=harddecommit, which would have it map
 * them again first, never reaches a library of Go's on Android: its _rt0_*_android_lib hands the runtime an argv of
 * "gojni" and no environment. Its pages are given back and committed again at once: zero when next touched, their
 * memory the system's, still counted against the commit limit. (POSIX's fault handler has a stack of its own,
 * host/mg_host_posix.c.)
 */
#define G_PROT_READ 1
#define G_PROT_WRITE 2
#define G_PROT_EXEC 4
#define G_MAP_SHARED 1
#define G_MAP_FIXED 0x10
#define G_MAP_ANONYMOUS 0x20
#define G_MAP_FAILED ((void *)(mg_addr)-1)

/* Whether a copy-on-write view of the runtime's was made (region.cow): the faults to look for one (fix_fault_kind). */
static volatile i32 g_cow_views;
/* The tests' copy-on-write views of any code's private file mappings, not the runtime's alone (mg_mmap_set_cow_any). */
static volatile i32 g_cow_any;

void mg_mmap_set_cow_any(int on) { g_cow_any = on ? 1 : 0; }

/*
 * Shared views of files opened for writing (mmap, "the file itself"): how many were made, and the tests' switch: 1, one for
 * each such mapping whatever the flag, -1, copies. The flag mmap-shared-copies: none, copies as before.
 */
static volatile i32 g_shared_views, g_shared_views_any, g_shared_copies_flag = -1;

void mg_mmap_set_shared_views_any(int on) { g_shared_views_any = on; }
u32 mg_mmap_shared_views(void) { return (u32)g_shared_views; }

/*
 * A file that parts of one app speak to each other through, each by a mapping of its own: Realm's "<name>.realm.lock", in which a database's readers, its writer and its notifier keep the ring of its versions,
 * each having opened it by itself. As copies that are written back now and then, one could be told of a version before the version's slot was to be seen in its own (pull request 182, by Pedro1234-code).
 */
static bool spoken_through(int fd)
{
    static const char end[] = ".realm.lock";
    char *path = mg_fd_file_path(fd, NULL);
    const size_t n = path ? strlen(path) : 0, m = sizeof(end) - 1;
    const bool is = n > m && !strcmp(path + n - m, end);
    free(path);
    return is;
}

/* This thread's mapping is one of those made longer (file_remap): it stays one, whoever asks and whatever its descriptor's name. */
static MG_THREAD_LOCAL bool t_view_again;

/*
 * Whether a shared mapping of a file opened for reading and writing is to be a view of the file. Any code's is: a copy is written back at msync, at munmap and every five seconds, and what one mapping's
 * code wrote was not to be seen in another's of the same file until then. Two that were written wrote over each other's changes so, a page at a time. OneNote maps the file of
 * its cache twice, to be read and to be written (issue #48's log); AndroidX' DataStore counts its versions in a file that each of an app's processes maps. On QNX a view's page is what the file was when it was first touched,
 * whatever is written to the file later (views_stale): there it is the Java runtime's own code's mappings alone, and those of a file whose mappings speak to each other (spoken_through).
 */
static bool shared_view_wanted(mg_addr caller, int fd)
{
    if (g_shared_views_any < 0) return false;
    if (g_shared_views_any || t_view_again) return true;
    if (g_shared_copies_flag < 0) g_shared_copies_flag = mg_flag("mmap-shared-copies") ? 1 : 0;
    if (g_shared_copies_flag) return false;
#if defined(__QNXNTO__)
    {
        const mg_addr site = mg_bionic_syscall_site();
        const mg_lib *maker = mg_ld_lib_of((const void *)MG_CODE_ADDR(site ? site : caller));
        return (maker && mg_ld_lib_is_runtime(maker)) || spoken_through(fd);
    }
#else
    (void)caller;
    (void)fd;
    (void)spoken_through;
    return true;
#endif
}

typedef struct region {
    u8 *base;
    size_t size;
    bool wx;               /* some page was asked for as writable and executable */
    /*
     * Which pages the app still has, a bit each. The host gives address
     * space back only a whole reservation at a time, and apps unmap in
     * pieces (an allocator maps a little more than it wants, unmaps the end
     * to line the block up, and unmaps the rest when it is done with it):
     * the reservation goes when its last page has. Without this count the
     * second unmapping looked like one more piece, and the addresses of
     * every big block an engine ever freed stayed taken (755 MB of a 2 GB
     * process, with Unity, half a minute in).
     */
    u8 *live;
    u32 live_pages;
    /* Reserved on the host a piece of PIECE bytes at a time from its base, the last piece perhaps shorter (see "pieces"). */
    bool pieced;
    /*
     * A shared mapping of a file (MAP_SHARED) that is the layer's own copy of its bytes: the file, held, and which of its
     * bytes the region holds from its base. What the app writes into a writable one (PROT_WRITE, `write_back`) is written
     * back to the file at msync, at munmap, and when the app ends (mg_mem_write_back) -- not as it is written, as the
     * kernel would. What is written to the file through a descriptor is copied into every such mapping of it as it is
     * written (mg_mem_file_written), into pages made writable for the copy where they are not: `file_prot` is the access
     * they were mapped with, for a host that cannot say a page's (mg_mem_page_state).
     */
    void *file;
    u64 file_offset;
    size_t file_bytes;
    bool write_back;
    int file_prot;
    /* A writable one's bytes as they were last written back or read from the file, a sum for each FILE_CHUNK of them (chunk_sum; 0: not known); NULL: none yet. */
    u64 *sums;
    u32 nsums;
    /* How often bytes came into it by way of its file (copies_written): what was copied of it before one is not all it holds. */
    u32 file_writes;
    /* A view of shared memory (mg_fd_shm_map): unmapped, not released, when its last page goes; its pages stay till then. */
    void *view;
    size_t view_size;
    /*
     * Its file was cut while it was there (mg_mem_views_cut): `view_have` bytes of it are a view now, 0 none, and `tail` is what of
     * its addresses is reserved behind them.
     */
    bool view_cut;
    size_t view_have;
    void *tail;
    size_t tail_size;
    /* That view is of shared memory: other shared memory may be put over parts of it, which are its pages all the same (shm_placed). */
    bool shm_view;
    /* A view of a file opened for writing too (mg_fd_file_map_shared): mprotect may make its pages writable, so no other mapping has the same one (view_again). */
    bool rw_view;
    /* A read-only view of a file that other mappings of the same bytes share (view_again): how many regions have it, NULL for one. */
    volatile i32 *view_users;
    /* Anonymous memory, all of it (no file was mapped into it): what madvise may give back. */
    bool anon;
    /*
     * A private view of a file the runtime's code mapped (mmap, "the Java runtime's own"): copy-on-write, read-only on the
     * host until a page is written, which `cow_write` allows (the access the app last gave it): the write's fault makes that
     * page a copy of its own (fix_fault_kind).
     */
    bool cow, cow_write;
    /* Some page of that view was made a copy of its own (a write's fault): it is no longer the file's bytes alone (cow_again). */
    bool cow_written;
    /* When its file was last written, as it was mapped; 0 where that was too short a time before to tell a later write by (cow_mtime). */
    i64 cow_mtime;
    /* How many writes' faults it has had: how much of it the next one makes writable (cow_run). */
    u32 cow_faults;
    /*
     * A view of an ELF file's loadable segments, made over the reservation its loader made for them (oat views: ART's
     * compiled code): what of it a segment was mapped over has that segment's access, the rest none. `prots`, a byte a page:
     * the access the app gave it (G_PROT_*), which /proc/self/maps says, and OAT_WRITABLE once it was ever writable (a copy
     * of its own, perhaps).
     */
    bool oat;
    u8 *prots;
    /* Some page of it was mapped or made accessible (mmap's or mprotect's protection not PROT_NONE): see hint_followed. */
    bool opened;
    /* Which pages madvise gave back and nothing has touched since, a bit each (gone_mark); NULL until the first. */
    u8 *gone;
    u32 gone_pages;
    /*
     * Which of those were never touched since it was mapped as zero shared memory, committed as touched (zero_lazy_wanted):
     * their first touch is no page "touched again" after madvise (g_taken_again). NULL for a region not mapped so.
     */
    u8 *zero;
    u32 zero_pages;
    /* Which pages the app made no-access itself (mmap or mprotect with PROT_NONE), a bit each: a fault there is the app's. */
    u8 *noaccess;
    /*
     * The library whose code mapped it (a system call's place by number, else libc's caller; NULL: none known, the layer's
     * own among them), and whether that was Go's runtime, by number from a library of Go's: whose the census of the
     * addresses says it is (mg_mmap_whose).
     */
    const mg_lib *maker;
    bool go;
    /* Its own number, given as it went into the list (g_region_serial): a write-back knows it again by it, the lock let go meanwhile. */
    u32 serial;
    /*
     * The file mapped into it, as /proc/self/maps and /proc/self/map_files say it (mg_mmap_files): its guest path
     * (malloc'd; NULL for anonymous and shared memory, and for a file mapped over a mapping there was), its inode, which
     * of the file's bytes the region's base holds, and the access and sharing it was mapped with.
     */
    char *path;
    u32 path_ino;
    u64 path_offset;
    u8 path_prot;
    bool path_shared;
    /* Which file of the host's a view is of (mg_file_id), whatever is at its path by now; zeros where the host does not say. */
    u64 file_id[2];
    /*
     * A private mapping of shared memory: the region's name (ashmem's, malloc'd; NULL for none), for the census alone -- ART
     * maps each of its spaces so ("dalvik-main space", "dalvik-LinearAlloc", "dalvik-data-code-cache"), and the census said
     * all of them as "libart.so 242 MB (anonymous)" (Facebook, 0.1.0.950).
     */
    char *shm_name;
    struct region *next, **link;    /* the list, and whatever points at this one in it (region_link) */
} region;

/*
 * The numbers (st_ino) of the files that were ever mapped, by their low bits: most files a program deletes or renames never
 * were, and the list of the mappings is not gone through for those (mg_mmap_has_ino).
 */
static volatile u8 g_mapped_inos[4096];

static void ino_mapped(u32 ino) { g_mapped_inos[ino & 4095] = 1; }

/*
 * A new region's file (region.path): the guest path of the regular file `fd` names, NULL for anything else. Taken before
 * the region goes into the list, out of the mappings' lock: the descriptors' lock is never taken under it.
 */
static void region_name(region *r, int fd, u64 offset, int prot, int flags)
{
    r->path = mg_fd_file_path(fd, &r->path_ino);
    if (r->path) ino_mapped(r->path_ino);
    if (r->path && r->view && !mg_fd_file_id(fd, r->file_id)) r->file_id[0] = r->file_id[1] = 0;
    r->path_offset = offset;
    r->path_prot = (u8)(prot & 7);
    r->path_shared = (flags & G_MAP_SHARED) != 0;
}

/*
 * Pieces. The host gives addresses back only a whole reservation at a time, so the addresses of a mapping the app unmaps
 * part of stay taken until it has unmapped the rest (region.live). An app that reserves a range and gives back what it did
 * not use kept all of it: Chrome's linker reserves 192 MB for its libchrome.so (101 MB), has the library loaded at the
 * range's start (android_dlopen_ext) and unmaps the rest, and on the HP Elite x3 (0.1.0.782) the browser's range and its
 * renderer's held 186 MB of addresses that neither used, in a 2 GB process whose largest free stretch was 3 MB when ANGLE
 * lost Chrome's GPU contexts for want of room, and whose next renderer found no 101 MB for its copy of the library.
 *
 * So a big reservation of the app's -- anonymous, with no access, 16 MB or more -- is made of pieces of a megabyte, each a
 * reservation of its own on the host (pieces_make). A piece none of whose pages the app has any more is given back to the
 * system as the app unmaps its last page, and the region is cut there (region_cut): it ends before the piece, and what
 * follows is a region of its own. A piece the app still has a page of stays whole, so of what Chrome's linker gives back
 * less than a megabyte is kept. The host takes commit, protection and decommit over such a region a reservation at a time
 * (host/mg_host_win32.c, by_allocation). On a 64-bit host addresses are not short, and a reservation stays whole there
 * (mg_mmap_set_pieces has the tests try pieces anywhere).
 *
 * And a library placed in such a reservation (android_dlopen_ext) has the pieces it lies in to itself (mg_mmap_lend): its code can
 * be views there, which no reservation may hold.
 */
static u32 g_piece = 1u << 20;              /* (smaller in the tests, mg_mmap_set_piece_size: their libraries are) */
#define PIECE g_piece
#define PIECED_MIN (16u << 20)

void mg_mmap_set_piece_size(u32 size) { g_piece = size ? size : 1u << 20; }

static volatile i32 g_pieces = -1;          /* -1: as the host is (pieces on a 32-bit one); 0 or 1: as the tests set it */
static u64 g_pieces_given;                  /* the bytes of pieces given back so far (mg_mmap_pieces_given) */

void mg_mmap_set_pieces(int on) { g_pieces = on < 0 ? -1 : on ? 1 : 0; }

static bool pieces_wanted(size_t reserve, int prot, int flags)
{
    if ((prot & 7) || !(flags & G_MAP_ANONYMOUS) || (flags & (G_MAP_SHARED | G_MAP_FIXED)) || reserve < PIECED_MIN) return false;
    return g_pieces < 0 ? sizeof(void *) == 4 : g_pieces > 0;
}

/*
 * And ART's main space, where the heap has a growth limit below its capacity (mg_mmap_set_heap_pieces, artvm/mg_artvm.c,
 * "the heap's tail"): ART maps it as a new ashmem region, "dalvik-main space", MAP_PRIVATE and readable and writable, its
 * whole capacity at once, and gives its end back as it clamps its growth limit (Heap::ClampGrowthLimit unmaps the space
 * past the limit, as Android does for an app without largeHeap). Reserved whole, the 64 MB ART let go of stayed reserved
 * as long as the space, which is to the end of the process: a pieced main space gives them back, a megabyte at a time.
 * Facebook under ART (0.1.0.950, HP Elite x3) ended with the largest free stretch 7 MB and 256 MB reserved for a heap of
 * 138 MB at its most.
 */
static volatile i32 g_heap_pieces;

void mg_mmap_set_heap_pieces(int on) { g_heap_pieces = on ? 1 : 0; }

static bool heap_pieces_wanted(int fd, bool private_shm, size_t reserve, int flags)
{
    if (!g_heap_pieces || !private_shm || (flags & G_MAP_FIXED) || reserve < PIECED_MIN) return false;
    if (!(g_pieces < 0 ? sizeof(void *) == 4 : g_pieces > 0)) return false;
    return mg_fd_shm_named(fd, "dalvik-main space");
}

/* Piece k's bytes in a pieced region of `size` bytes. */
static size_t piece_size(size_t size, size_t k) { return size - k * PIECE < PIECE ? size - k * PIECE : PIECE; }
static size_t piece_count(size_t size) { return (size + PIECE - 1) / PIECE; }

/*
 * `size` bytes at `p`, reserved whole on the host, made pieces there: given back, and reserved again a piece at a time.
 * 1 when made; 0 when not, `p` reserved whole again; -1 when another thread took some of the range meanwhile and it could
 * not be had whole again either: `p` is reserved no more.
 */
static int pieces_make(u8 *p, size_t size)
{
    size_t k, n = piece_count(size);
    int made = 1;
    if (MG_RESERVATION_PARTS) return 1;     /* (one reservation, whose pieces are given back out of it) */
    /* (With the places held: the range is at the top of what is free, where the other threads' mappings would go meanwhile.) */
    mg_mem_hold_places(true);
    mg_mem_release(p, size);
    for (k = 0; k < n; k++)
        if (mg_mem_reserve_at(p + k * PIECE, piece_size(size, k)) != p + k * PIECE) break;
    if (k < n) {
        while (k-- > 0) mg_mem_release(p + k * PIECE, piece_size(size, k));
        made = mg_mem_reserve_at(p, size) == p ? 0 : -1;
    }
    mg_mem_hold_places(false);
    return made;
}

/* Pieces [from, to) of a pieced region of `size` bytes at `base`, given back to the host. */
static void pieces_release(u8 *base, size_t size, size_t from, size_t to)
{
    if (MG_RESERVATION_PARTS && from < to) {
        mg_mem_release(base + from * PIECE, (to - 1 - from) * PIECE + piece_size(size, to - 1));
        return;
    }
    for (; from < to; from++) mg_mem_release(base + from * PIECE, piece_size(size, from));
}

/*
 * Where what is big and lasts goes. Windows hands out addresses from the bottom up, the lowest free range that holds an
 * allocation, and there is everything of the process's that comes and goes: threads' stacks, the heaps' segments, the Java
 * heap's arenas, the app's small mappings, Direct3D's own memory. A library's image and a big reservation of the app's went
 * there too, among them, and when one of the app's processes ended, the range its libchrome.so (101 MB) had held was the
 * lowest hole that held the next small allocation, and the next: on the HP Elite x3 (0.1.0.792) Chrome's two utility
 * processes gave back two such ranges as they ended, and half a minute later the process had 358 MB of addresses free in
 * no stretch of more than 17 MB. The renderer Chrome started for a Google search found no room for its copy of the
 * library, and Direct3D none for a texture of 14 MB, on which ANGLE's GPU context was lost.
 *
 * So on a 32-bit host they are reserved at the top of what is free (mg_mem_reserve_high): a library's image (ld/mg_ld.c)
 * and a big reservation of the app's, made of pieces (Chrome's linker's 192 MB for its library). What comes and goes fills
 * the holes at the bottom first and reaches the top only once nothing below has room; a process's copies that end leave
 * their range at the top, where the next process's copies go. Android gives each process addresses of its own; this keeps
 * the processes' libraries apart from the rest of one. On a 64-bit host addresses are not short and nothing changes
 * (mg_mmap_set_high has the tests try it there).
 */
static volatile i32 g_high = -1;           /* -1: as the host is (at the top on a 32-bit one); 0 or 1: as the tests set it */

void mg_mmap_set_high(int on) { g_high = on < 0 ? -1 : on ? 1 : 0; }

static bool lasting_high(void) { return g_high < 0 ? sizeof(void *) == 4 : g_high > 0; }

void *mg_mem_reserve_lasting(size_t size) { return lasting_high() ? mg_mem_reserve_high(size) : mg_mem_reserve(size); }

/*
 * The two ends. What the app maps -- its anonymous mappings of every size, and its views of shared memory and of files
 * (host/mg_host_win32.c, view_high) -- goes at the top of what is free as well, on a 32-bit host, and the bottom is left to
 * what the system and the core allocate there: Direct3D's memory, the heaps, the threads' stacks, the Java heap's arenas.
 * Each end then packs itself, and what is free gathers between them in one stretch.
 *
 * At the bottom the two were mixed, and each one's coming and going cut up the other's room. Chrome running Speedometer
 * (HP Elite x3, 0.1.0.799) took and gave back V8's 256 KB pages some 28000 times in eight minutes, and Chrome's shared
 * memory between its processes by the hundred, among the textures Direct3D made and freed for its tiles: after four
 * minutes the process had 280 MB of addresses free in no stretch of more than 12 MB, Direct3D found no room for a 14 MB
 * buffer of the 1440x2560 screen, Skia lost its context on that and the page was never drawn again; the next renderer had
 * found no 101 MB for its libchrome.so before that. A process's pages go where pages of its were, among their own kind.
 *
 * The images of libraries and the big reservations of pieces are at the top already (above); a process's copy that ends
 * leaves its range among the app's mappings, which fill it from above, and the next copy goes into the free stretch
 * between the ends. Under the flag mmap-low the app's mappings and views go where Windows puts them, as before, to
 * compare. On a 64-bit host nothing changes.
 */
static volatile i32 g_app_high = -1;       /* -1: not known yet; 0 or 1 */

void mg_mmap_set_app_high(int on)
{
    g_app_high = on < 0 ? -1 : on ? 1 : 0;
    mg_views_set_high(on);
}

static bool app_high(void)
{
    i32 on = g_app_high;
    if (on < 0) {
        on = lasting_high() && !mg_flag("mmap-low") ? 1 : 0;
        if (!on) mg_views_set_high(0);
        g_app_high = on;
    }
    return on > 0;
}

/* A reservation of the app's (`app`; Go's runtime's arenas are not, which grow upward from where its hints say) or one that lasts. */
static void *reserve_app(size_t size, bool lasting, bool app)
{
    return lasting || (app && app_high()) ? mg_mem_reserve_lasting(size) : mg_mem_reserve(size);
}

/* How many of a byte's bits are set. (MSVC compiles this too, which has no __builtin_popcount.) */
static u32 bits_of(u8 b)
{
    b = (u8)(b - ((b >> 1) & 0x55));
    b = (u8)((b & 0x33) + ((b >> 2) & 0x33));
    return (u32)((b + (b >> 4)) & 0x0F);
}

/* Of byte `b` of a page bitmap, the bits of pages [page, end) (page < end, one of them in it). */
static u8 bits_in(size_t b, size_t page, size_t end)
{
    u8 in = 0xFF;
    if (b == page >> 3) in &= (u8)(0xFFu << (page & 7));
    if (b == (end - 1) >> 3) in &= (u8)(0xFFu >> (7 - ((end - 1) & 7)));
    return in;
}

/* Marks the pages of [offset, offset + size) of a region as the app's or not; both are multiples of a page. */
static void region_mark(region *r, size_t offset, size_t size, bool on)
{
    const size_t page = offset / MG_PAGE, end = (offset + size) / MG_PAGE;
    size_t b;
    for (b = page >> 3; page < end && b <= (end - 1) >> 3; b++) {
        const u8 in = bits_in(b, page, end), change = (u8)((on ? ~r->live[b] : r->live[b]) & in);
        if (!change) continue;
        r->live[b] ^= change;
        if (on) r->live_pages += bits_of(change);
        else r->live_pages -= bits_of(change);
    }
}

static region *g_regions;
static mg_lock g_region_lock = MG_LOCK_NAMED("the app's mappings' lock");

bool mg_mmap_fork_unsupported(void)
{
    bool unsupported = false;
    mg_lock_acquire(&g_region_lock);
    for (const region *r = g_regions; r && !unsupported; r = r->next)
        unsupported = r->write_back || (r->path_shared && (r->anon || !r->path)) || (r->view && !r->path);
    mg_lock_release(&g_region_lock);
    return unsupported;
}
/*
 * Who holds g_region_lock, since when and where it was taken: the hang observer says it when the lock stands still
 * (mg_bionic.c). Aurora Store's sign-in page stood still on a Lumia 650 (650) with the lock held by a thread the log did
 * not name -- every mmap, munmap, mprotect and madvise waited, and Chromium's threads with them -- and the UI thread waited
 * for it as the app was suspended. A thread that takes it again while it holds it is said at once: that is a thread
 * stuck for good (a fault met under the lock, whose handling maps).
 */
static mg_holder g_region_hold = MG_HOLDER_INIT;
/*
 * How long each place has held it since last asked (mg_mem_lock_most), and at the most: every mmap, munmap, mprotect and madvise of the app's, and ART's big arrays, wait for
 * whoever has it. Written with the lock held.
 */
static struct { const char *site; u32 n; u64 ns, most; } g_region_held[32];
static u64 g_region_since;
static void region_taken(const char *site)
{
    mg_holder_take(&g_region_hold, site);
    g_region_since = mg_time_monotonic_ns();
}
static void region_let_go(void)
{
    const u64 took = mg_time_monotonic_ns() - g_region_since;
    const char *site = g_region_hold.what;
    int i;
    for (i = 0; i < (int)MG_COUNT(g_region_held) && g_region_held[i].site && g_region_held[i].site != site; i++) {}
    if (site && i < (int)MG_COUNT(g_region_held)) {
        g_region_held[i].site = site;
        g_region_held[i].n++;
        g_region_held[i].ns += took;
        if (took > g_region_held[i].most) g_region_held[i].most = took;
    }
    mg_holder_let_go(&g_region_hold);
}
static void region_wanted(const char *site)
{
    static volatile i32 said;
    if (mg_holder_mine(&g_region_hold) && !mg_atomic_xchg(&said, 1))
        mg_log(MG_LOG_ERROR, "mem: the mappings' lock is taken again in %s by the thread that holds it since %s: this thread stops for good",
               site, g_region_hold.what ? g_region_hold.what : "?");
}
#define mg_lock_acquire(l) ((l) == &g_region_lock ? (region_wanted(__func__), mg_lock_acquire(l), region_taken(__func__)) : mg_lock_acquire(l))
#define mg_lock_try(l) ((l) == &g_region_lock ? (mg_lock_try(l) ? (region_taken(__func__), true) : false) : mg_lock_try(l))
#define mg_lock_release(l) ((l) == &g_region_lock ? region_let_go() : (void)0, mg_lock_release(l))

bool mg_mem_lock_look(mg_hold_seen *seen) { return mg_holder_look(&g_region_hold, seen, NULL, 0); }
bool mg_mem_lock_mine(void) { return mg_holder_mine(&g_region_hold); }

/* The places that held it longest in all since this was asked last, `most` of them in words; "" where nobody did for a millisecond. */
void mg_mem_lock_most(char *out, size_t size, int most)
{
    size_t at = 0;
    out[0] = 0;
    mg_lock_acquire(&g_region_lock);
    while (most-- > 0 && at + 90 < size) {
        int i, k = 0;
        for (i = 1; i < (int)MG_COUNT(g_region_held); i++) if (g_region_held[i].ns > g_region_held[k].ns) k = i;
        if (g_region_held[k].ns < 1000000u) break;
        at += mg_put(out + at, size - at, "%s%s %u times, %u ms, %u at most", at ? ", " : "", g_region_held[k].site, (unsigned)g_region_held[k].n, (unsigned)(g_region_held[k].ns / 1000000u),
                     (unsigned)(g_region_held[k].most / 1000000u));
        g_region_held[k].ns = 0;
    }
    memset(g_region_held, 0, sizeof(g_region_held));
    mg_lock_release(&g_region_lock);
}

static volatile i32 g_lazy_maps;

/*
 * Exact reserved-not-committed bytes of `r` without a host VirtualQuery walk, when its state guarantees it:
 * views have none; on Windows a plain non-pieced, non-oat, opened region with no gone/noaccess/lazy pages has
 * every live page committed and every unmapped/tail page reserved (MEM_DECOMMIT on partial munmap).
 */
static bool region_reserved_exact(const region *r, u64 *out)
{
    if (r->view) {
        *out = 0;
        return true;
    }
    if (MG_HOST_WINDOWS && !r->oat && !r->pieced && r->opened && !r->gone_pages && !r->noaccess && (!g_lazy_maps || r->anon)) {
        const u64 live_bytes = (u64)r->live_pages * MG_PAGE;
        *out = r->size > live_bytes ? r->size - live_bytes : 0;
        return true;
    }
    return false;
}

void mg_g_mapped_addresses(u64 *spanned, u64 *reserved)
{
    struct span { const void *base; size_t size; } stack_spans[64], *spans = stack_spans;
    int count = 0, cap = (int)MG_COUNT(stack_spans), i;
    region *r;
    *spanned = *reserved = 0;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        u64 exact = 0;
        *spanned += r->size;
        if (region_reserved_exact(r, &exact)) {
            *reserved += exact;
            continue;
        }
        if (count == cap) {
            int ncap = cap * 2;
            struct span *ns = (struct span *)(spans == stack_spans ? malloc(sizeof(*ns) * (size_t)ncap) : realloc(spans, sizeof(*ns) * (size_t)ncap));
            if (!ns) continue;
            if (spans == stack_spans) memcpy(ns, stack_spans, sizeof(stack_spans));
            spans = ns;
            cap = ncap;
        }
        spans[count].base = r->base;
        spans[count++].size = r->size;
    }
    mg_lock_release(&g_region_lock);
    /* (Windows asked outside the lock: a region unmapped meanwhile is free memory, which counts nothing.) */
    for (i = 0; i < count; i++) *reserved += mg_host_reserved_in(spans[i].base, spans[i].size);
    if (spans != stack_spans) free(spans);
}

/*
 * Of the addresses the app's mappings span, those the app has not got: unmapped in pieces (an allocator's ends cut off a
 * block it lined up) or past its last page to the host's 64 KB, and kept reserved until the rest of the mapping goes.
 */
u64 mg_mmap_kept_unmapped(void)
{
    region *r;
    u64 n = 0;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next)
        if (!r->view && r->size > (size_t)r->live_pages * MG_PAGE) n += r->size - (size_t)r->live_pages * MG_PAGE;
    mg_lock_release(&g_region_lock);
    return n;
}

/*
 * Marks pages of [offset, offset + size) of a region as given back by madvise or not, as region_mark marks; only pages the
 * app has are marked. g_gone counts them in every region, so that nothing is looked up while there are none. Under the lock.
 */
static volatile i32 g_gone;
/*
 * And by the megabyte of the addresses they are in (of 64-bit addresses several share a count): whether there is one near some address is asked before each
 * read of a file (before_system_write), and was found out by a walk through the app's mappings, nine hundred of them in the Play Store.
 */
static volatile i32 g_gone_in[4096];

static bool gone_near(const void *p, size_t size)
{
    mg_addr a;
    if (size >> 20 >= 4095) return true;
    for (a = (mg_addr)p >> 20; a <= ((mg_addr)p + size - 1) >> 20; a++) if (g_gone_in[a & 4095] > 0) return true;
    return false;
}

/* The eight pages from `at` on whose bits are in `change`, counted in or out. */
static void gone_count(mg_addr at, u8 change, bool on)
{
    int k;
    if (at >> 20 == (at + 8 * MG_PAGE - 1) >> 20) {
        mg_atomic_add(&g_gone_in[(at >> 20) & 4095], on ? (i32)bits_of(change) : -(i32)bits_of(change));
        return;
    }
    for (k = 0; k < 8; k++) if (change >> k & 1) mg_atomic_add(&g_gone_in[((at + (mg_addr)k * MG_PAGE) >> 20) & 4095], on ? 1 : -1);
}

static void gone_mark(region *r, size_t offset, size_t size, bool on)
{
    const size_t page = offset / MG_PAGE, end = (offset + size) / MG_PAGE;
    u32 n = 0;
    size_t b;
    if (!r->gone) {
        if (!on) return;
        r->gone = (u8 *)mg_alloc(r->size / MG_PAGE / 8 + 1);
    }
    for (b = page >> 3; page < end && b <= (end - 1) >> 3; b++) {
        const u8 in = bits_in(b, page, end), change = (u8)(in & (on ? r->live[b] & ~r->gone[b] : r->gone[b]));
        if (!change) continue;
        r->gone[b] ^= change;
        n += bits_of(change);
        gone_count((mg_addr)r->base + (mg_addr)b * 8 * MG_PAGE, change, on);
        /* (Not given back any more: not a zero page untouched either.) */
        if (!on && r->zero && (r->zero[b] & change)) {
            r->zero_pages -= bits_of((u8)(r->zero[b] & change));
            r->zero[b] &= (u8)~change;
        }
    }
    if (on) r->gone_pages += n;
    else r->gone_pages -= n;
    if (n) mg_atomic_add(&g_gone, on ? (i32)n : -(i32)n);
}

/* Whether every page the app has in [offset, offset + size) of a region is given back already. */
static bool all_gone(const region *r, size_t offset, size_t size)
{
    const size_t page = offset / MG_PAGE, end = (offset + size) / MG_PAGE;
    size_t b;
    if (!r->gone || page >= end) return false;
    for (b = page >> 3; b <= (end - 1) >> 3; b++)
        if (r->live[b] & ~r->gone[b] & bits_in(b, page, end)) return false;
    return true;
}

static bool gone_has(const region *r, size_t page) { return r->gone && (r->gone[page >> 3] & (1u << (page & 7))) != 0; }

/* Marks pages of [offset, offset + size) of a region as no-access by the app's own choice or not. Under the lock. */
static void noaccess_mark(region *r, size_t offset, size_t size, bool on)
{
    size_t page = offset / MG_PAGE, end = (offset + size) / MG_PAGE, b;
    if (!r->noaccess) {
        if (!on) return;
        r->noaccess = (u8 *)mg_alloc(r->size / MG_PAGE / 8 + 1);
    }
    if (end > r->size / MG_PAGE) end = r->size / MG_PAGE;
    for (b = page >> 3; page < end && b <= (end - 1) >> 3; b++) {
        if (on) r->noaccess[b] |= bits_in(b, page, end);
        else r->noaccess[b] &= (u8)~bits_in(b, page, end);
    }
}

static bool noaccess_has(const region *r, size_t page) { return r->noaccess && (r->noaccess[page >> 3] & (1u << (page & 7))) != 0; }

/*
 * What the app made read-only of its anonymous memory, for a host that cannot say a page's access (mg_mem_page_state: every one but
 * Windows). A fault at a page the app has is taken there for one this layer left without its access, which it is given
 * (fix_fault_kind): a write into a page the app itself made read-only went on so, where Linux tells the app of it. With more
 * of them than there is room for the oldest is forgotten, and is as it was. Under the lock.
 */
#define RO_MOST 256
static struct { mg_addr lo, hi; } g_ro[RO_MOST];
static u32 g_nro, g_ro_oldest;

static void ro_add(mg_addr lo, mg_addr hi)
{
    u32 i;
    for (i = 0; i < g_nro; i++) {
        if (g_ro[i].hi == lo) g_ro[i].hi = hi;
        else if (g_ro[i].lo == hi) g_ro[i].lo = lo;
        else continue;
        return;
    }
    i = g_nro < RO_MOST ? g_nro++ : g_ro_oldest++ % RO_MOST;
    g_ro[i].lo = lo;
    g_ro[i].hi = hi;
}

static void ro_mark(const u8 *p, size_t size, bool on)
{
    const mg_addr lo = (mg_addr)p, hi = lo + size;
    u32 i;
    for (i = 0; i < g_nro; i++) {
        const mg_addr was_lo = g_ro[i].lo, was_hi = g_ro[i].hi;
        if (was_hi <= lo || was_lo >= hi) continue;
        if (was_lo < lo) {
            g_ro[i].hi = lo;
            if (was_hi > hi) ro_add(hi, was_hi);
        } else if (was_hi > hi) {
            g_ro[i].lo = hi;
        } else {
            g_ro[i--] = g_ro[--g_nro];
        }
    }
    if (on && size) ro_add(lo, hi);
}

static bool ro_has(const u8 *page)
{
    u32 i;
    for (i = 0; i < g_nro; i++) if ((mg_addr)page >= g_ro[i].lo && (mg_addr)page < g_ro[i].hi) return true;
    return false;
}

/* Whether an access asked for is one to read, not to write. */
static bool only_read(int prot) { return (prot & 7) && !(prot & G_PROT_WRITE); }
static bool live_has(const region *r, size_t page) { return (r->live[page >> 3] & (1u << (page & 7))) != 0; }

/*
 * What was last done to the access of the app's anonymous memory and to what of it is committed, for a fault that finds a
 * page in a state it should not be in (mg_mmap_fix_fault says those of its page): D madvise gave it back, N mapped again
 * with no access, U unmapped, P made no-access, A given access, F committed again when touched, S committed again for the
 * system to write into, Z mapped as zero shared memory, committed as touched (zero_lazy_wanted).
 */
typedef struct mem_event {
    u32 ms, thread;
    mg_addr at;
    u32 size;
    char kind;
} mem_event;
#define MEM_EVENTS 4096
static mem_event g_mem_events[MEM_EVENTS];
static volatile i32 g_mem_event_next;

static void mem_note(char kind, const void *at, size_t size)
{
    mem_event *e = &g_mem_events[(u32)(mg_atomic_add(&g_mem_event_next, 1) - 1) % MEM_EVENTS];
    e->ms = (u32)(mg_time_monotonic_ns() / 1000000ull);
    e->thread = mg_thread_self_id();
    e->at = (mg_addr)at;
    e->size = (u32)size;
    e->kind = kind;
}

/* The events of the page at `page`, oldest first, into `out`. */
static void mem_events_of(const u8 *page, char *out, size_t cap)
{
    u32 end = (u32)g_mem_event_next, count = end < MEM_EVENTS ? end : MEM_EVENTS, i;
    size_t n = 0;
    out[0] = 0;
    for (i = end - count; i != end && n + 64 < cap; i++) {
        const mem_event *e = &g_mem_events[i % MEM_EVENTS];
        if ((mg_addr)page >= e->at && (mg_addr)page < e->at + e->size)
            n += mg_put(out + n, cap - n, " %c %08x+%u at %u ms by %u;", e->kind, (unsigned)e->at, (unsigned)e->size, (unsigned)e->ms,
                        (unsigned)e->thread);
    }
}

/* The pages given back in [offset, offset + size) of a region, committed again (zero) and the app's as before. Under the lock. */
static u64 g_taken_again, g_given_back, g_zero_touched;
static bool gone_back(region *r, size_t offset, size_t size)
{
    size_t page = offset / MG_PAGE, end = (offset + size + MG_PAGE - 1) / MG_PAGE, first;
    bool ok = true;
    if (!r->gone_pages) return true;
    if (end > r->size / MG_PAGE) end = r->size / MG_PAGE;
    while (page < end) {
        if (!gone_has(r, page)) {
            page++;
            continue;
        }
        for (first = page; page < end && gone_has(r, page); page++) {}
        if (mg_mem_commit(r->base + first * MG_PAGE, (page - first) * MG_PAGE, MG_PROT_RW)) {
            size_t i, zero = 0;
            /* (Pages of zero shared memory touched the first time: not "touched again", zero_lazy_wanted.) */
            if (r->zero_pages)
                for (i = first; i < page; i++) zero += (r->zero[i >> 3] >> (i & 7)) & 1;
            gone_mark(r, first * MG_PAGE, (page - first) * MG_PAGE, false);
            g_taken_again += (u64)(page - first - zero) * MG_PAGE;
            g_zero_touched += (u64)zero * MG_PAGE;
            mem_note('F', r->base + first * MG_PAGE, (page - first) * MG_PAGE);
        } else {
            ok = false;
        }
    }
    return ok;
}

/* Memory the system itself is about to write into (mg_mem_set_before_system_write): the pages of it given back, committed again. */
static MG_HOSTCB void before_system_write(void *p, size_t size)
{
    u8 *at = (u8 *)p, *end = at + size;
    region *r;
    bool held;
    if (!g_gone || !size || !gone_near(p, size)) return;
    /*
     * A thread that holds the lock already goes on under it. The write-back read the file into g_file_chunk under the lock,
     * and the host's read asks here first: once the app had given pages back (madvise -- Chromium's PartitionAlloc and V8 do
     * it all the time), the 5-second write-back took the lock again, its thread stopped for good, and every mmap, munmap,
     * mprotect and madvise of the app's with it -- Aurora Store's and Gmail's Google sign-in pages stood still on a Lumia 650
     * (650; 651's hang report: "the mappings' lock is taken again in before_system_write ... since mg_mem_write_back_all").
     * No file is read under the lock any more (write_back_out); this stays for whatever else reads under it.
     */
    held = mg_holder_mine(&g_region_hold);
    if (!held) mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        u8 *lo, *hi;
        if (!r->gone_pages || r->base >= end || r->base + r->size <= at) continue;
        lo = at > r->base ? at : r->base;
        hi = end < r->base + r->size ? end : r->base + r->size;
        gone_back(r, (size_t)(lo - r->base), (size_t)(hi - lo));
    }
    if (!held) mg_lock_release(&g_region_lock);
}

/*
 * And memory the system was to read from, and could not (mg_mem_set_before_system_read): an array of Java's that nobody has
 * touched since it was made, written to a file -- `out.write(new byte[8192])`, a file's length made of zeroes. The app's
 * own reading would have found zeroes there; write and send said EIO.
 */
static MG_HOSTCB void before_system_read(const void *p, size_t size) { before_system_write((void *)p, size); }

static void system_reads_and_writes(void)
{
    mg_mem_set_before_system_write(before_system_write);
    mg_mem_set_before_system_read(before_system_read);
}

static volatile i32 g_file_copies;   /* regions holding a file: while there are none, a write to a file looks for none */
/*
 * Which they are, under the mappings' lock: each write to a file looks through these alone. It went through every region, of which TikTok Lite has seven thousand
 * after a minute and some thirty hold a file, and a tenth to a quarter of its downloading thread's time was that.
 */
static region **g_with_file;
/*
 * And the numbers of their files (mg_fd_held_key), one after another: a write looks at these, and at a region whose file's is its own alone. Looking at each region's
 * file took 60 us of the lock at each of 500 writes a second with TikTok Lite's two hundred on a BlackBerry Leap: each is a line of memory or two the processor does not have.
 */
static u64 *g_with_file_key;
static int g_nwith_file, g_with_file_room;

static void with_file_add(region *r)
{
    if (g_nwith_file == g_with_file_room) {
        g_with_file_room = g_with_file_room ? 2 * g_with_file_room : 64;
        g_with_file = (region **)mg_realloc(g_with_file, sizeof(*g_with_file) * (size_t)g_with_file_room);
        g_with_file_key = (u64 *)mg_realloc(g_with_file_key, sizeof(*g_with_file_key) * (size_t)g_with_file_room);
    }
    g_with_file_key[g_nwith_file] = mg_fd_held_key(r->file);
    g_with_file[g_nwith_file++] = r;
}

static void with_file_drop(const region *r)
{
    int i;
    for (i = 0; i < g_nwith_file; i++)
        if (g_with_file[i] == r) {
            g_with_file[i] = g_with_file[--g_nwith_file];
            g_with_file_key[i] = g_with_file_key[g_nwith_file];
            return;
        }
}

/* Bytes copied into a region's pages, which the app may hold read-only: made writable for the copy, then given back the
   access they had. Pages the app unmapped, and pages not committed, are left. Under the lock. */
static void copy_into(region *r, u8 *to, const u8 *from, size_t n)
{
    u8 *page = (u8 *)MG_ALIGN_DOWN((mg_addr)to, (mg_addr)MG_PAGE);
    for (; page < to + n; page += MG_PAGE) {
        size_t index = (size_t)(page - r->base) / MG_PAGE;
        u8 bit = (u8)(1u << (index & 7));
        u8 *lo = page < to ? to : page, *hi = page + MG_PAGE < to + n ? page + MG_PAGE : to + n;
        bool committed = true, writable;
        int prot = -1;
        if (!(r->live[index >> 3] & bit)) continue;
        if (!mg_mem_page_state(page, &committed, &prot)) prot = r->noaccess && (r->noaccess[index >> 3] & bit) ? MG_PROT_NONE : r->file_prot;
        if (!committed) continue;
        writable = prot == MG_PROT_RW || prot == MG_PROT_RWX;
        if (!writable && !mg_mem_protect(page, MG_PAGE, MG_PROT_RW)) continue;
        memcpy(lo, from + (lo - to), (size_t)(hi - lo));
        if (!writable) {
            mg_mem_protect(page, MG_PAGE, prot < 0 ? MG_PROT_R : prot);
            if (prot == MG_PROT_RX) mg_icache_flush(page, MG_PAGE);
        }
    }
}

/* `n` bytes written to `file` at `at`, into each region but `skip` that holds a copy of some of them. Under the lock. */
static void copies_written(const region *skip, const void *file, u64 at, const u8 *buf, size_t n)
{
    const u64 key = mg_fd_held_key(file);
    int i;
    for (i = 0; i < g_nwith_file; i++) {
        region *r;
        u64 lo, hi;
        if (g_with_file_key[i] != key) continue;
        r = g_with_file[i];
        if (r == skip || !mg_fd_held_same(r->file, file)) continue;
        lo = at > r->file_offset ? at : r->file_offset;
        hi = at + n < r->file_offset + r->file_bytes ? at + n : r->file_offset + r->file_bytes;
        if (lo >= hi) continue;
        r->file_writes++;
        copy_into(r, r->base + (size_t)(lo - r->file_offset), buf + (size_t)(lo - at), (size_t)(hi - lo));
    }
}

bool mg_mem_file_copies(void) { return g_file_copies > 0; }

/*
 * What was written to a file through a descriptor, into the copies of it mapped shared. Bolt (Psiphon's database, in
 * WhatsApp's libgojni.so) maps its file shared and read-only, writes it with pwrite and reads what it wrote, its new meta
 * page first, through the mapping; with the copy as it was at mmap the next transaction saw the one before. LMDB writes
 * its meta page through a second descriptor of the file, and SQLite with mmap_size reads through a mapping so too.
 */
void mg_mem_file_written(void *file, u64 at, const void *buf, size_t n)
{
    if (!n || !g_file_copies) return;
    mg_lock_acquire(&g_region_lock);
    copies_written(NULL, file, at, (const u8 *)buf, n);
    mg_lock_release(&g_region_lock);
}

/* `file` cut, or grown: what its mappings held as the file had it says nothing of it any more, and the next write-back reads it (region.sums). */
void mg_mem_file_cut(void *file)
{
    const u64 key = mg_fd_held_key(file);
    int i;
    if (!g_file_copies) return;
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < g_nwith_file; i++) {
        region *const r = g_with_file_key[i] == key ? g_with_file[i] : NULL;
        if (r && r->nsums && mg_fd_held_same(r->file, file)) memset(r->sums, 0, r->nsums * sizeof(u64));
    }
    mg_lock_release(&g_region_lock);
}

/*
 * Write-backs: what the app wrote into a writable shared file mapping, back to the file and into the file's other mappings.
 * They read and write the file with the mappings' lock let go, one write-back at a time (g_write_back_lock, which nothing
 * else waits for): a chunk of the mapping's pages is copied under the mappings' lock, then compared with what the file holds
 * and written where it differs past it. They were made under the mappings' lock, which every mmap, munmap, mprotect and
 * madvise of the app's waits for, and the fault handler's mending of a page: every 5 s the write-back thread read each
 * mapping's file whole and wrote what differed, and walked the list of mappings from its start for each of them, all with the
 * lock held -- a pass of a moment on a PC, and as long as the phone's flash takes, which is far longer while another thread
 * puts a file on the disk (Viber's hang report has a SQLite thread in fsync). The lock order is g_write_back_lock, then
 * g_region_lock; a write-back may take the mappings' lock, never the other way round. And the mappings' lock is the last
 * taken of all: nothing is waited for under it, not the descriptors' lock either (mg_libc_io.c), whose holder -- a pipe's
 * bytes copied into the app's buffer, epoll_wait's events written into it, a select's sets read from it -- may meet a page
 * the app gave back with madvise and wait in the fault handler for the mappings' lock (fix_fault). The write-back took a
 * hold of its file under it, which took the descriptors' lock, and so did mmap of a shared file: each such thread and a
 * fault's waited for each other for good.
 */
#define FILE_CHUNK (16 * MG_PAGE)
/* The biggest mapping the pass every five seconds looks at (write_back_loop). */
#define WRITE_BACK_MOST ((size_t)4 << 20)
static mg_lock g_write_back_lock = MG_LOCK_NAMED("the mappings' write-back lock");
/* Who writes back (the suspension's word when it cannot wait any longer). */
static mg_holder g_write_back_hold = MG_HOLDER_INIT;
/* The file's bytes as they are, and the mapping's copied to be written: a chunk at a time, under g_write_back_lock. */
static u8 g_file_chunk[FILE_CHUNK], g_page_copy[FILE_CHUNK];
/* The writable shared file mappings there are (a region's `file` and `write_back`), counted under the mappings' lock. */
static volatile i32 g_write_backs;
/* Each region's own number (region.serial), given as it goes into the list: a region looked at before is known again by it. */
static u32 g_region_serial;
void (*volatile mg_mem_write_back_io_hook)(void);

static region *region_of(const void *p);
static bool write_back_regions_by(u64 deadline);

static void write_back_lock(void)
{
    mg_lock_acquire(&g_write_back_lock);
    mg_holder_take(&g_write_back_hold, "a write-back");
}

/* g_write_back_lock by `deadline` (mg_time_monotonic_ns): false when it was not to be had by then. */
static bool write_back_lock_by(u64 deadline)
{
    while (!mg_lock_try(&g_write_back_lock)) {
        if (mg_time_monotonic_ns() >= deadline) return false;
        mg_sleep_ns(2000000ull);
    }
    mg_holder_take(&g_write_back_hold, "a write-back");
    return true;
}

static void write_back_unlock(void)
{
    mg_holder_let_go(&g_write_back_hold);
    mg_lock_release(&g_write_back_lock);
}

void mg_mem_write_back_hold(bool on)
{
    if (on) write_back_lock();
    else write_back_unlock();
}

bool mg_mmap_has_ino(u32 ino)
{
    const region *r;
    if (!g_mapped_inos[ino & 4095]) return false;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r && !(r->path && r->path_ino == ino) && !(r->file && (u32)mg_fd_held_key(r->file) == ino); r = r->next) {}
    mg_lock_release(&g_region_lock);
    return r != NULL;
}

/*
 * The regions by their addresses: the list's, in the order of their bases, for whoever asks whose an address is: the fault handler, mprotect, madvise, munmap, each chunk of a write-back. They walked the list from its
 * start with the mappings' lock held: 0.26 to 0.39 ms a question in TikTok Lite on a BlackBerry Leap where the answer lay far down or nowhere, 2,900 of them in half a minute for faults alone, and who else wanted
 * the lock waited for up to 84 ms (0.1.0.84).
 *
 * Regions do not overlap, but for the mappings that share a view, which have all of it (view_again, cow_again): one base, one size. Of those the one mapped last is the answer, as it was: the list has the newest
 * first, its `serial` the highest, and so have they their order here. Under the mappings' lock. The flag check-regions: each answer compared with the list's (mg_mmap_check_regions).
 */
static struct by_base { u8 *base; region *r; } *g_by_base;
static u32 g_by_base_n, g_by_base_cap;
static volatile i32 g_regions_checked, g_regions_wrong;

/* How many of them begin below `p`, or `at` it too. */
static u32 bases_below(const u8 *p, bool at)
{
    u32 lo = 0, hi = g_by_base_n;
    while (lo < hi) {
        const u32 mid = lo + (hi - lo) / 2;
        if (g_by_base[mid].base < p || (at && g_by_base[mid].base == p)) lo = mid + 1;
        else hi = mid;
    }
    return lo;
}

/* Where `r` is among them, which has `base` there; g_by_base_n: nowhere. */
static u32 by_base_at(const region *r, const u8 *base)
{
    u32 i;
    for (i = bases_below(base, false); i < g_by_base_n && g_by_base[i].base == base; i++)
        if (g_by_base[i].r == r) return i;
    return g_by_base_n;
}

static void by_base_put(region *r)
{
    const u32 i = bases_below(r->base, false);
    if (g_by_base_n == g_by_base_cap) {
        g_by_base_cap = g_by_base_cap ? g_by_base_cap * 2 : 1024;
        g_by_base = (struct by_base *)mg_realloc(g_by_base, sizeof(*g_by_base) * g_by_base_cap);
    }
    memmove(g_by_base + i + 1, g_by_base + i, sizeof(*g_by_base) * (g_by_base_n - i));
    g_by_base[i].base = r->base;
    g_by_base[i].r = r;
    g_by_base_n++;
}

static void by_base_drop(const region *r)
{
    const u32 i = by_base_at(r, r->base);
    if (i == g_by_base_n) {
        mg_atomic_add(&g_regions_wrong, 1);
        return;
    }
    g_by_base_n--;
    memmove(g_by_base + i, g_by_base + i + 1, sizeof(*g_by_base) * (g_by_base_n - i));
}

/* `r`, if it is still in the list with its `serial`: a region looked at under the lock before, which may have gone since (nothing of it is read before it is found). Under the lock. */
static region *region_still(const region *r, u32 serial)
{
    u32 i;
    for (i = 0; i < g_by_base_n; i++)
        if (g_by_base[i].r == r) return g_by_base[i].r->serial == serial ? g_by_base[i].r : NULL;
    return NULL;
}

/*
 * The views of files opened to be read (mg_fd_file_map), by their files' numbers, where a page of a view that was read once does not show what is written to the file later through another descriptor. On
 * Linux and Windows it does, the view's pages being the file's own, and none is noted here; on QNX it does not, until msync with MS_INVALIDATE has it read again (Alex Nguyen saw it on a BlackBerry
 * Classic; probe/mapview.c of megler-bb10). Under the mappings' lock. By number alone, not by a descriptor held for each: an app has some hundred views, of its APKs, libraries and fonts. (Nor by the name
 * a file was opened by: an app's data has two, /data/data/<package> and /data/user/0/<package>. Two files of one number, a hash of 32 bits, would have some pages read again that need not be.)
 *
 * The pages stay as they are after the view that brought them, too, as long as anything of the file is mapped (view_keep, host/mg_host_posix.c): so a file that is written once it has been mapped here is
 * noted, and all of the next view of it read again.
 */
static region **g_viewed;
static u32 *g_viewed_ino;
static volatile i32 g_nviewed, g_views_stale = -1, g_views_read_again;
static int g_viewed_room;
static u32 g_view_written[128];                /* the files written so, by their numbers; the first g_nview_written, or the last 128 of more */
static u32 g_nview_written;

static bool views_stale(void)
{
    if (g_views_stale < 0) g_views_stale = mg_mem_view_stale() ? 1 : 0;
    return g_views_stale > 0;
}

void mg_mmap_set_views_stale(int on) { g_views_stale = on; }
u32 mg_mmap_views_read_again(void) { return (u32)g_views_read_again; }

static bool view_written(u32 ino)
{
    u32 i;
    for (i = 0; i < g_nview_written && i < MG_COUNT(g_view_written); i++)
        if (g_view_written[i] == ino) return true;
    return false;
}

static void viewed_add(region *r)
{
    if (!r->view || r->cow || r->oat || !r->path || (r->path_prot & (G_PROT_WRITE | G_PROT_EXEC)) || !views_stale()) return;
    if (g_nviewed == g_viewed_room) {
        g_viewed_room = g_viewed_room ? 2 * g_viewed_room : 64;
        g_viewed = (region **)mg_realloc(g_viewed, sizeof(*g_viewed) * (size_t)g_viewed_room);
        g_viewed_ino = (u32 *)mg_realloc(g_viewed_ino, sizeof(*g_viewed_ino) * (size_t)g_viewed_room);
    }
    g_viewed[g_nviewed] = r;
    g_viewed_ino[g_nviewed++] = r->path_ino;
    if (view_written(r->path_ino)) {
        mg_mem_view_again(r->base, r->size);
        mg_atomic_add(&g_views_read_again, 1);
    }
}

static void viewed_drop(const region *r)
{
    i32 i;
    if (!r->view) return;
    for (i = 0; i < g_nviewed; i++)
        if (g_viewed[i] == r) {
            g_viewed[i] = g_viewed[g_nviewed - 1];
            g_viewed_ino[i] = g_viewed_ino[g_nviewed - 1];
            g_nviewed--;
            return;
        }
}

/* Whether a file of that number may have such a view, or have had one: asked at each write. */
bool mg_mem_file_viewed(u32 ino) { return g_mapped_inos[ino & 4095] && views_stale(); }

/* `n` bytes of the file `ino` are others from `at` on: noted, and the pages of its views that have some of them read again. Under the lock. */
static void views_again(u32 ino, u64 at, u64 n)
{
    i32 i;
    if (!view_written(ino)) g_view_written[g_nview_written++ % MG_COUNT(g_view_written)] = ino;
    for (i = 0; i < g_nviewed; i++) {
        const region *r;
        u64 lo, hi;
        if (g_viewed_ino[i] != ino) continue;
        r = g_viewed[i];
        lo = at > r->path_offset ? at - r->path_offset : 0;
        hi = at + n > r->path_offset ? at + n - r->path_offset : 0;
        if (hi > r->size) hi = r->size;
        if (lo >= hi) continue;
        lo = MG_ALIGN_DOWN(lo, (u64)MG_PAGE);
        hi = MG_ALIGN_UP(hi, (u64)MG_PAGE);
        mg_mem_view_again(r->base + (size_t)lo, (size_t)(hi - lo));
        mg_atomic_add(&g_views_read_again, 1);
    }
}

/* `n` bytes written to the file `ino` at `at` through a descriptor, or cut off there (n: as many as there may have been). */
void mg_mem_views_written(u32 ino, u64 at, u64 n)
{
    bool any = false;
    i32 i;
    if (!n) return;
    /* (Small writes may be held back before they go into the file, mg_host_posix.c: they go first, where there is a view to read them.) */
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < g_nviewed && !any; i++) any = g_viewed_ino[i] == ino;
    if (!any) views_again(ino, at, n);
    mg_lock_release(&g_region_lock);
    if (!any) return;
    mg_files_settle();
    mg_lock_acquire(&g_region_lock);
    views_again(ino, at, n);
    mg_lock_release(&g_region_lock);
}

/*
 * Who reads a file's page first (the flag first-touch-<the end of the file's name>), a diagnosis: the pages of its views are shut, and the first to come to one is written down, with its registers and what
 * lies on its stack, in first-touch.bin of the app's data folder; then the page is open. What a cold start reads of a file, and for whom, on a PC or a phone (tools/first-touch.py).
 */
#if MG_ARCH_ARM32 && !MG_HOST_WINDOWS
typedef struct touch_said { u32 magic, file, page, thread, ms, regs[16], stack[235]; } touch_said;      /* 256 words */
static struct { u8 *at; size_t size; u64 offset; u32 file; bool writable; u8 *seen; } g_touch[48];
static volatile i32 g_ntouch;
volatile i32 mg_touch_on = -1;
static char g_touch_name[96];
static mg_file *g_touch_out;
static u64 g_touch_began;

const char *megler_data_dir(void);
static void MG_HOSTCB touch_flag(const char *name, void *user) { (void)user; mg_strlcpy(g_touch_name, name, sizeof(g_touch_name)); }

/* (Under the mappings' lock.) */
static void touch_add(const region *r)
{
    const size_t n = r->path ? strlen(r->path) : 0;
    size_t m;
    int err = 0;
    if (mg_touch_on < 0) {
        mg_flags_each("first-touch-", touch_flag, NULL);
        mg_touch_on = g_touch_name[0] ? 1 : 0;
        if (mg_touch_on) {
            char *path = mg_sprintf("%s/first-touch.bin", megler_data_dir());
            g_touch_out = mg_file_open(path, MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC, &err);
            g_touch_began = mg_time_monotonic_ns();
            free(path);
        }
    }
    m = strlen(g_touch_name);
    if (!mg_touch_on || !g_touch_out || !r->view || n < m || strcmp(r->path + n - m, g_touch_name) != 0 || g_ntouch >= (i32)MG_COUNT(g_touch)) return;
    /* (Where one was that is no more.) */
    for (m = 0; m < (size_t)g_ntouch; m++)
        if (g_touch[m].at < r->base + r->size && r->base < g_touch[m].at + g_touch[m].size) g_touch[m].size = 0;
    g_touch[g_ntouch].at = r->base;
    g_touch[g_ntouch].size = r->size;
    g_touch[g_ntouch].offset = r->path_offset;
    g_touch[g_ntouch].file = (u32)g_ntouch;
    g_touch[g_ntouch].writable = (r->path_prot & G_PROT_WRITE) != 0;
    mg_info("first-touch: view %d, %s from %llu, %u KB at %p", (int)g_ntouch, r->path, (unsigned long long)r->path_offset, (unsigned)(r->size >> 10), (void *)r->base);
    g_touch[g_ntouch].seen = (u8 *)calloc(1, r->size / MG_PAGE + 1);
    mg_atomic_add(&g_ntouch, 1);
    mg_mem_protect(r->base, r->size, MG_PROT_NONE);
}

/* (Made readable by an mprotect of the app's: those that nobody has read are shut again.) */
static void touch_again(const u8 *p, size_t size)
{
    i32 i;
    size_t k;
    for (i = 0; i < g_ntouch; i++)
        for (k = 0; k < g_touch[i].size / MG_PAGE; k++) {
            u8 *const page = g_touch[i].at + k * MG_PAGE;
            if (page >= p && page < p + size && !g_touch[i].seen[k]) mg_mem_protect(page, MG_PAGE, MG_PROT_NONE);
        }
}

/* A fault: true where it was such a page's, which is open now. (No lock: the thread may hold any.) */
bool mg_mem_first_touch(mg_addr address, const mg_addr *regs)
{
    i32 i;
    for (i = 0; i < g_ntouch; i++) {
        u8 *const page = (u8 *)(address & ~(mg_addr)(MG_PAGE - 1));
        touch_said t;
        int err = 0;
        u8 *seen;
        if (page < g_touch[i].at || page >= g_touch[i].at + g_touch[i].size) continue;
        /* (Open already, for reading: it is written, a copy of the process's own. More than that is a fault.) */
        seen = &g_touch[i].seen[(size_t)(page - g_touch[i].at) / MG_PAGE];
        if (*seen) return (*seen)++ == 1 && mg_mem_protect(page, MG_PAGE, MG_PROT_RW);
        memset(&t, 0, sizeof(t));
        t.magic = 0x48435554u;
        t.file = g_touch[i].file;
        t.page = (u32)((g_touch[i].offset + (u64)(page - g_touch[i].at)) / MG_PAGE);
        t.thread = mg_thread_self_id();
        t.ms = (u32)((mg_time_monotonic_ns() - g_touch_began) / 1000000u);
        if (regs) {
            memcpy(t.regs, regs, sizeof(t.regs));
            memcpy(t.stack, (const void *)regs[13], sizeof(t.stack));
        }
        *seen = 1;
        mg_mem_protect(page, MG_PAGE, g_touch[i].writable ? MG_PROT_RW : MG_PROT_R);
        mg_file_write(g_touch_out, &t, sizeof(t), &err);
        return true;
    }
    return false;
}
#else
#define touch_add(r) ((void)(r))
#define touch_again(p, size) ((void)(p), (void)(size))
#define mg_touch_on 0
#endif

/* `r` into the list, with a number of its own. Under the lock. */
static void region_link(region *r)
{
    r->serial = ++g_region_serial;
    r->next = g_regions;
    r->link = &g_regions;
    if (r->next) r->next->link = &r->next;
    g_regions = r;
    by_base_put(r);
    viewed_add(r);
    touch_add(r);
}

/* A writable shared file mapping as it was when the list was made: one write-back's worth of mg_mem_write_back_all. */
typedef struct write_back_item {
    region *r;
    u32 serial;
    size_t bytes;
    /* Its bytes as they were at one moment (items_still), a byte for each page (STILL_...), and its file_writes by then; NULL: none made. */
    u8 *still, *still_have;
    u32 file_writes;
} write_back_item;

/*
 * What the app wrote into [from, from + size) of region `r` (its `serial`), back to the file, and into the file's other
 * mappings: the pages it still has, and of them those that differ from what the file holds -- most of a store's pages are as
 * they were the last time, and write_back_loop goes over them every few seconds. A chunk's pages are copied under the
 * mappings' lock, the file read and written past it; the file held apart for it (mg_fd_held_ref), as the mapping may be
 * unmapped meanwhile, and then the rest is left. With a `deadline` (mg_time_monotonic_ns; 0: none) the mappings' lock is
 * waited for no later than it: false when it gave up then. With `still` (all of the mapping, from 0) the pages are those of its
 * moment, unless bytes came into the mapping by way of the file since. Under g_write_back_lock, the mappings' lock not held.
 *
 * A chunk whose bytes add up to what they did when the file last had them (region.sums) is left at that, and the file not read.
 * Every pass read all of every such file: some 300 chunks every five seconds of TikTok Lite's, next to none of them changed,
 * which took one to three seconds of the five on a BlackBerry Leap. (And what another process wrote into the file is not
 * written over any more by a mapping nobody wrote into.)
 */
#define STILL_PAGE 1u      /* the page is in `still` */
#define STILL_CHUNK 2u     /* a chunk's first page: the chunk was copied, as it was not what the file has */
static u64 chunk_sum(const u8 *base, u32 have, size_t n);
static void sum_put(region *r, size_t at, u64 sum);
static u32 chunk_there(const region *r, size_t at, size_t end);
static bool chunk_as_filed(const region *r, size_t at, size_t end, u32 have);
static bool write_back_out(region *r, u32 serial, size_t from, size_t size, u64 deadline, const write_back_item *still)
{
    void *file = NULL;
    u64 file_offset = 0;
    size_t end = 0, at;
    bool done = true, views;
#define WRITE_BACK_REGIONS_LOCK() (!deadline ? (mg_lock_acquire(&g_region_lock), true) : write_back_regions_by(deadline))
    if (!WRITE_BACK_REGIONS_LOCK()) return false;
    if (region_still(r, serial) && r->file && r->write_back && from < r->file_bytes) {
        /* (A count alone, no lock: the region's own hold keeps the file while the region is in the list, see above.) */
        file = mg_fd_held_ref(r->file);
        file_offset = r->file_offset;
        end = size < r->file_bytes - from ? from + size : r->file_bytes;
    }
    mg_lock_release(&g_region_lock);
    if (!file) return true;
    for (at = from / MG_PAGE * MG_PAGE; at < end; at = at / FILE_CHUNK * FILE_CHUNK + FILE_CHUNK) {
        const size_t chunk_end = at / FILE_CHUNK * FILE_CHUNK + FILE_CHUNK < end ? at / FILE_CHUNK * FILE_CHUNK + FILE_CHUNK : end, first = at / MG_PAGE;
        size_t page;
        u32 have = 0;   /* the chunk's pages copied, a bit each */
        i32 got;
        bool whole, same = false, written = true;
        if (!WRITE_BACK_REGIONS_LOCK()) {
            done = false;
            break;
        }
        if (!region_still(r, serial)) {
            /* (Unmapped meanwhile: its munmap wrote it back.) */
            mg_lock_release(&g_region_lock);
            break;
        }
        if (still && (!still->still || still->bytes != r->file_bytes || still->file_writes != r->file_writes)) still = NULL;
        /* All of one of the chunks the sums are of, and not a part of it that msync or munmap was asked for? */
        whole = at >= from && at % FILE_CHUNK == 0 && (chunk_end % FILE_CHUNK == 0 || chunk_end == r->file_bytes);
        if (still) {
            /* (Of a chunk that was as the file has it at that moment there is nothing.) */
            for (page = first; page * MG_PAGE < chunk_end; page++) have |= (u32)(still->still_have[page] & STILL_PAGE) << (page - first);
        } else {
            have = chunk_there(r, first * MG_PAGE, chunk_end);
            same = whole && have && chunk_as_filed(r, at, chunk_end, have);
        }
        for (page = first; page * MG_PAGE < chunk_end && !same; page++) {
            const size_t a = page * MG_PAGE < from ? from : page * MG_PAGE, b = (page + 1) * MG_PAGE < chunk_end ? (page + 1) * MG_PAGE : chunk_end;
            if (have & (1u << (page - first))) memcpy(g_page_copy + (a - at), (still ? still->still : r->base) + a, b - a);
        }
        mg_lock_release(&g_region_lock);
        if (!have || same) continue;
        if (mg_mem_write_back_io_hook) mg_mem_write_back_io_hook();
        got = mg_fd_held_pread(file, g_file_chunk, (u32)(chunk_end - at), file_offset + at);
        for (page = first; page * MG_PAGE < chunk_end; page++) {
            size_t a = page * MG_PAGE < from ? from : page * MG_PAGE, b = (page + 1) * MG_PAGE < chunk_end ? (page + 1) * MG_PAGE : chunk_end;
            if (!(have & (1u << (page - first)))) continue;
            /* Up to the file's end, which the app may have moved in since it mapped it: Linux writes a mapping back no further. */
            if (got >= 0 && b > at + (size_t)got) b = at + (size_t)got;
            if (b <= a) continue;
            if (got >= 0 && !memcmp(g_file_chunk + (a - at), g_page_copy + (a - at), b - a)) continue;
            if (mg_fd_held_pwrite(file, g_page_copy + (a - at), (u32)(b - a), file_offset + a) != (i32)(b - a)) {
                written = false;
                continue;
            }
            /* (Its views, too; not at the app's end, where nobody reads them any more and a held write may not be waited for.) */
            views = !deadline && mg_mem_file_viewed((u32)mg_fd_held_key(file));
            if (g_file_copies <= 1 && !views) continue;
            if (views) mg_files_settle();
            /* The file's other mappings are given the bytes as a write through a descriptor gives them: memory alone, under the lock. */
            if (!WRITE_BACK_REGIONS_LOCK()) {
                done = false;
                continue;
            }
            if (g_file_copies > 1) copies_written(region_still(r, serial), file, file_offset + a, g_page_copy + (a - at), b - a);
            if (views) views_again((u32)mg_fd_held_key(file), file_offset + a, b - a);
            mg_lock_release(&g_region_lock);
        }
        /* (Of the copy, which the file has now: what the app writes meanwhile is another sum the next time.) */
        if (whole && written) {
            const u64 sum = chunk_sum(g_page_copy, have, chunk_end - at);
            if (!WRITE_BACK_REGIONS_LOCK()) {
                done = false;
                break;
            }
            if (region_still(r, serial) && r->file && r->write_back) sum_put(r, at, sum);
            mg_lock_release(&g_region_lock);
        }
    }
#undef WRITE_BACK_REGIONS_LOCK
    mg_fd_let_go(file);
    return done;
}

/*
 * What `n` bytes of a chunk hold, those of its pages that are in `have` (a bit each), in 64 bits; never 0. As XXH3 takes its stripes in:
 * of each eight bytes, a key's bits turned in them, one half is multiplied by the other, and they are added to their neighbour's sum as
 * they are too; the keys are others for each 64 bytes, so that what changes places tells. By NEON 64 KB take 35 us on a BlackBerry Leap,
 * a third of what copying them does and a hundredth of reading them from the file (probe/sumbench.c); the other way comes to the same.
 */
#if (MG_ARCH_ARM32 && defined(_MSC_VER)) || (defined(__GNUC__) && (defined(__ARM_NEON) || defined(__ARM_NEON__)))
#include <arm_neon.h>
#if defined(_MSC_VER)
#include <intrin.h>
#endif
#define SUM_NEON 1
#else
#define SUM_NEON 0
#endif
#define SUM_KEY_STEP 0x9E3779B1u
static const u32 k_sum_keys[16] = { 0x243F6A88u, 0x85A308D3u, 0x13198A2Eu, 0x03707344u, 0xA4093822u, 0x299F31D0u, 0x082EFA98u, 0xEC4E6C89u,
                                    0x452821E6u, 0x38D01377u, 0xBE5466CFu, 0x34E90C6Cu, 0xC0AC29B7u, 0xC97C50DDu, 0x3F84D5B5u, 0xB5470917u };

static u64 chunk_sum(const u8 *base, u32 have, size_t n)
{
    u64 sums[8], h = 0x9E3779B97F4A7C15ull ^ n ^ (u64)have << 32;
    size_t page;
    int i;
#if SUM_NEON
    const uint32x4_t next = vdupq_n_u32(SUM_KEY_STEP);
    uint32x4_t k0 = vld1q_u32(k_sum_keys), k1 = vld1q_u32(k_sum_keys + 4), k2 = vld1q_u32(k_sum_keys + 8), k3 = vld1q_u32(k_sum_keys + 12);
    uint64x2_t s0 = vdupq_n_u64(0), s1 = s0, s2 = s0, s3 = s0;
#define SUM_IN(s, key, at) do { \
        const uint32x4_t w_ = vreinterpretq_u32_u8(vld1q_u8(at)); \
        const uint64x2_t v_ = vreinterpretq_u64_u32(w_), x_ = vreinterpretq_u64_u32(veorq_u32(w_, key)); \
        s = vaddq_u64(vmlal_u32(s, vmovn_u64(x_), vshrn_n_u64(x_, 32)), vextq_u64(v_, v_, 1)); \
        key = vaddq_u32(key, next); \
    } while (0)
#else
    u32 keys[16];
    memcpy(keys, k_sum_keys, sizeof(keys));
    memset(sums, 0, sizeof(sums));
#endif
    for (page = 0; page * MG_PAGE < n; page++) {
        const u8 *at = base + page * MG_PAGE;
        size_t left = n - page * MG_PAGE < MG_PAGE ? n - page * MG_PAGE : MG_PAGE;
        u8 last[64];
        if (!(have & (1u << page))) continue;
        for (; left; at += 64, left -= 64) {
            if (left < 64) {
                memset(last, 0, 64);
                memcpy(last, at, left);
                at = last;
                left = 64;
            }
#if SUM_NEON
#if defined(__GNUC__)
            __builtin_prefetch(at + 320);
#else
            __prefetch(at + 320);
#endif
            SUM_IN(s0, k0, at);
            SUM_IN(s1, k1, at + 16);
            SUM_IN(s2, k2, at + 32);
            SUM_IN(s3, k3, at + 48);
#else
            for (i = 0; i < 8; i++) {
                u32 w[2];
                memcpy(w, at + 8 * i, 8);
                sums[i] += (u64)(w[0] ^ keys[2 * i]) * (w[1] ^ keys[2 * i + 1]);
                sums[i ^ 1] += (u64)w[1] << 32 | w[0];
                keys[2 * i] += SUM_KEY_STEP;
                keys[2 * i + 1] += SUM_KEY_STEP;
            }
#endif
        }
    }
#if SUM_NEON
    vst1q_u64(sums, s0);
    vst1q_u64(sums + 2, s1);
    vst1q_u64(sums + 4, s2);
    vst1q_u64(sums + 6, s3);
#undef SUM_IN
#endif
    for (i = 0; i < 8; i++) {
        h ^= sums[i];
        h = (h << 23 | h >> 41) * 0x9E3779B97F4A7C15ull;
    }
    h ^= h >> 32;
    return h ? h : 1;
}

/*
 * Which pages of [at, end) of region `r` hold something of the file's, a bit each: not one the app unmapped, made no-access, or gave back --
 * reading it would fault. Under the lock.
 */
static u32 chunk_there(const region *r, size_t at, size_t end)
{
    const size_t first = at / MG_PAGE;
    size_t page;
    u32 have = 0;
    for (page = first; page * MG_PAGE < end; page++)
        if (live_has(r, page) && !noaccess_has(r, page) && !gone_has(r, page)) have |= 1u << (page - first);
    return have;
}

/* Whether region `r`'s chunk [at, end), its pages in `have`, is what the file was last known to have. Under the lock. */
static bool chunk_as_filed(const region *r, size_t at, size_t end, u32 have)
{
    const size_t i = at / FILE_CHUNK;
    return i < r->nsums && r->sums[i] && chunk_sum(r->base + at, have, end - at) == r->sums[i];
}

/* The sum of region `r`'s chunk at `at`, from now on. Under the lock. */
static void sum_put(region *r, size_t at, u64 sum)
{
    const u32 i = (u32)(at / FILE_CHUNK), room = (u32)((r->file_bytes + FILE_CHUNK - 1) / FILE_CHUNK);
    if (i >= room) return;
    if (room > r->nsums) {
        r->sums = (u64 *)mg_realloc(r->sums, room * sizeof(u64));
        memset(r->sums + r->nsums, 0, (room - r->nsums) * sizeof(u64));
        r->nsums = room;
    }
    r->sums[i] = sum;
}

/* The sums of a mapping of `n` bytes at `p` whose file has just been read into it, before the app has its address; NULL for a big one, which no pass looks at. */
static u64 *sums_of(const u8 *p, size_t n, u32 *count)
{
    u64 *sums;
    size_t i;
    *count = 0;
    if (!n || n > WRITE_BACK_MOST) return NULL;
    *count = (u32)((n + FILE_CHUNK - 1) / FILE_CHUNK);
    sums = (u64 *)mg_alloc(*count * sizeof(u64));
    for (i = 0; i < *count; i++) {
        const size_t left = n - i * FILE_CHUNK < FILE_CHUNK ? n - i * FILE_CHUNK : FILE_CHUNK, pages = (left + MG_PAGE - 1) / MG_PAGE;
        sums[i] = chunk_sum(p + i * FILE_CHUNK, (1u << pages) - 1, left);
    }
    return sums;
}

/* [addr, addr + len) of the mapping that holds `addr` written back, where it is a writable shared file mapping: msync, munmap. */
static void write_back_range(void *addr, size_t len)
{
    region *r;
    u32 serial = 0;
    size_t from = 0;
    bool wanted;
    mg_lock_acquire(&g_region_lock);
    r = region_of(addr);
    wanted = r && r->file && r->write_back;
    if (wanted) {
        serial = r->serial;
        from = (size_t)((u8 *)addr - r->base);
    }
    mg_lock_release(&g_region_lock);
    if (!wanted) return;
    write_back_lock();
    write_back_out(r, serial, from, len, 0, NULL);
    write_back_unlock();
}

/* The writable shared file mappings of up to `largest` bytes (0: all), `cap` at most, into `items`. Under the lock: one walk. */
static u32 write_back_list(write_back_item *items, u32 cap, size_t largest)
{
    region *r;
    u32 n = 0;
    for (r = g_regions; r && n < cap; r = r->next) {
        if (!r->file || !r->write_back || (largest && r->file_bytes > largest)) continue;
        items[n].r = r;
        items[n].serial = r->serial;
        items[n].bytes = r->file_bytes;
        items[n].still = items[n].still_have = NULL;
        n++;
    }
    return n;
}

/*
 * One moment's bytes. An app killed on Android leaves in its files what it had written into their mappings, all of it, as it had it at
 * its last instruction: a mapping is the kernel's page cache. Here a write-back is a copy, and it was one of a few pages at a time, the
 * file read and written in between, while the app's threads wrote on: a store's first page of one moment and its last of another, which the
 * app never had. Bilibili's logger (libblog.so) maps a header, which says what blocks are full, and the blocks, and writes them every five
 * seconds, as the write-back does. The file had a header with full blocks and those blocks empty as the app ended, and at every start from
 * then on the library found "full" blocks of no bytes, freed each twice, and Windows ended the process for its heap (issue #160: four of
 * four starts). MMKV keeps a store and its checksum in two files, mapped so each, and drops the store where they do not agree.
 *
 * So the pages are copied first, of all the mappings that go into STILL_MOST bytes together, and then looked at again until a look finds
 * nothing changed: what the copies hold is what the mappings held between the last copy and that look. (Nothing stops the app's threads for
 * it, and the mappings' lock is held for the while: two copies' time where nobody writes.) A mapping that is written at each of
 * STILL_LOOKS looks is taken as it is found, as they all were, and so is one larger than STILL_MOST, a chunk at a time.
 *
 * And of a chunk that is what the file has already (region.sums) no copy is made: each look finds it so again, or copies it then. Where that
 * is all of them, as at most passes, one look is all there is to it, and no memory is asked for.
 */
#define STILL_MOST ((size_t)2 << 20)
#define STILL_LOOKS 8
static volatile i32 g_unsteady;
u32 mg_mem_write_back_unsteady(void) { return (u32)g_unsteady; }

/* What of the items' mappings is not as their files have it, into their `still`: whether that is of one moment. Under the lock. */
static bool items_still(write_back_item *items, u32 n)
{
    static volatile i32 fence;
    u32 look, i;
    for (look = 0; look < STILL_LOOKS; look++) {
        bool changed = false;
        for (i = 0; i < n; i++) {
            write_back_item *it = &items[i];
            const region *r = it->r;
            size_t at, page, a;
            if (!it->still) continue;
            for (at = 0; at < it->bytes; at += FILE_CHUNK) {
                const size_t end = it->bytes - at < FILE_CHUNK ? it->bytes : at + FILE_CHUNK, first = at / MG_PAGE;
                const bool copied = (it->still_have[first] & STILL_CHUNK) != 0;
                const u32 have = copied ? 0 : chunk_there(r, at, end);
                if (!copied && (!have || chunk_as_filed(r, at, end, have))) continue;
                for (page = first; (a = page * MG_PAGE) < end; page++) {
                    const size_t size = end - a < MG_PAGE ? end - a : MG_PAGE;
                    if (!copied) it->still_have[page] = (u8)((have >> (page - first) & 1u ? STILL_PAGE : 0) | (page == first ? STILL_CHUNK : 0));
                    if (!(it->still_have[page] & STILL_PAGE) || (copied && !memcmp(it->still + a, r->base + a, size))) continue;
                    memcpy(it->still + a, r->base + a, size);
                    changed = true;
                }
            }
        }
        if (!changed) return true;
        /* (What this look copied is read before anything the next one looks at.) */
        mg_atomic_add(&fence, 0);
    }
    return false;
}

/* The item's mapping, where it is what it was when the list was made; NULL: gone since, or its file is. Under the lock. */
static region *item_region(const write_back_item *it)
{
    region *r = region_still(it->r, it->serial);
    return r && r->file && r->write_back && r->file_bytes == it->bytes ? r : NULL;
}

/* The mappings' lock, waited for no later than `deadline` (0: as long as it takes): false when it was not to be had by then. */
static bool batch_regions_lock(u64 deadline)
{
    if (deadline) return write_back_regions_by(deadline);
    mg_lock_acquire(&g_region_lock);
    return true;
}

/* Whether [at, end), a chunk of the item's mapping, is there and not as the file has it; `*done` false when the mappings' lock was not to be had. */
static bool chunk_wanted(const write_back_item *it, size_t at, size_t end, u64 deadline, bool *done)
{
    const region *r;
    u32 have = 0;
    bool wanted;
    if (!batch_regions_lock(deadline)) {
        *done = false;
        return false;
    }
    r = item_region(it);
    wanted = r && (have = chunk_there(r, at, end)) != 0 && !chunk_as_filed(r, at, end, have);
    mg_lock_release(&g_region_lock);
    return wanted;
}
#define CHUNK_END(it, at) ((it)->bytes - (at) < FILE_CHUNK ? (it)->bytes : (at) + FILE_CHUNK)

/*
 * The first of `n` items written back, as many as their moment's bytes go into STILL_MOST, one at least; how many. `*done` false when the
 * mappings' lock was not to be had by `deadline` (0: waited for). Under g_write_back_lock, the mappings' lock not held.
 */
static u32 write_back_batch(write_back_item *items, u32 n, u64 deadline, bool *done)
{
    size_t whole = 0, at = 0, c, p;
    u32 took = 0, i;
    u8 *copy = NULL;
    bool any = false;
    while (took < n) {
        const size_t size = MG_ALIGN_UP(items[took].bytes, MG_PAGE) + MG_ALIGN_UP(items[took].bytes / MG_PAGE + 1, 64);
        if (whole + size > STILL_MOST) break;
        whole += size;
        took++;
    }
    for (i = 0; i < took && !any && *done; i++)
        for (c = 0; c < items[i].bytes && !any && *done; c += FILE_CHUNK) any = chunk_wanted(&items[i], c, CHUNK_END(&items[i], c), deadline, done);
    if (took && !any) return took;
    /* (Not malloc's: the app may be ending for its heap, and its addresses may have run out.) */
    if (took && (copy = (u8 *)mg_mem_alloc(whole)) != NULL) {
        /* (The pages of what is to be copied, as it looks now, are the system's work, and that not under the lock.) */
        for (i = 0; i < took; i++) {
            const size_t pages = MG_ALIGN_UP(items[i].bytes, MG_PAGE);
            for (c = 0; c < items[i].bytes && *done; c += FILE_CHUNK) {
                const size_t end = CHUNK_END(&items[i], c);
                if (!chunk_wanted(&items[i], c, end, deadline, done)) continue;
                for (p = c; p < end; p += MG_PAGE) *(volatile u8 *)(copy + at + p) = 0;
                *(volatile u8 *)(copy + at + pages + c / MG_PAGE) = 0;
            }
            at += pages + MG_ALIGN_UP(items[i].bytes / MG_PAGE + 1, 64);
        }
        if (!*done || !batch_regions_lock(deadline)) {
            mg_mem_release(copy, whole);
            *done = false;
            return took;
        }
        for (at = 0, i = 0; i < took; i++) {
            const size_t pages = MG_ALIGN_UP(items[i].bytes, MG_PAGE);
            const region *r = item_region(&items[i]);
            if (r) {
                items[i].still = copy + at;
                items[i].still_have = copy + at + pages;
                items[i].file_writes = r->file_writes;
            }
            at += pages + MG_ALIGN_UP(items[i].bytes / MG_PAGE + 1, 64);
        }
        if (!items_still(items, took))
            for (i = 0; i < took; i++)
                if (!items_still(&items[i], 1)) mg_atomic_add(&g_unsteady, 1);
        mg_lock_release(&g_region_lock);
    }
    if (!took) took = 1;
    for (i = 0; i < took && *done; i++)
        if (!write_back_out(items[i].r, items[i].serial, 0, items[i].bytes, deadline, &items[i])) *done = false;
    if (copy) mg_mem_release(copy, whole);
    return took;
}

/*
 * Every writable shared file mapping written back, a few at a time. The kernel's page cache holds what an app writes into such
 * a mapping, and the file has it even when the app is killed; here it was in the mapping alone until msync, munmap or the
 * app's end. A phone's app is suspended and then ended without notice, and TikTok Lite's key-value store (KEVA), which maps
 * its files so and does not msync, found them half written at the next start: 368 "fail to mark" a start on a Lumia 650
 * from its second start on, and what it kept was wrong (package 628). Now also as the app is suspended
 * (megler_settle_files), all of them, and every 5 s (write_back_loop) those of up to `largest` bytes: each pass looks
 * through all of them, and a store's files are small, where a database mapped whole and written so (Realm's) may not be. The
 * mappings are listed in one walk under the lock; it walked the list from its start once for every mapping there is.
 */
void mg_mem_write_back_all(size_t largest)
{
    const u32 cap = (u32)g_write_backs + 8;
    write_back_item *items = (write_back_item *)mg_alloc(cap * sizeof(*items));
    u32 n, i;
    mg_lock_acquire(&g_region_lock);
    n = write_back_list(items, cap, largest);
    mg_lock_release(&g_region_lock);
    for (i = 0; i < n;) {
        bool done = true;
        write_back_lock();
        i += write_back_batch(items + i, n - i, 0, &done);
        write_back_unlock();
    }
    free(items);
}

/* Who holds the lock that a write-back could not wait for any longer, said. */
static void write_back_gave_up(const char *as, bool writer)
{
    mg_hold_seen seen;
    if (writer) {
        mg_holder_look(&g_write_back_hold, &seen, NULL, 0);
        mg_log(MG_LOG_WARN, "mem: the files' shared mappings were not all written back %s: another write-back (host thread %u) has been "
               "reading and writing its file for %.1f s", as, (unsigned)seen.owner, (double)seen.held_ns / 1e9);
    } else {
        mg_holder_look(&g_region_hold, &seen, NULL, 0);
        mg_log(MG_LOG_WARN, "mem: the files' shared mappings were not all written back %s: the mappings' lock is held by host thread %u, "
               "taken in %s %.1f s ago", as, (unsigned)seen.owner, seen.what ? seen.what : "?", (double)seen.held_ns / 1e9);
    }
}

/* The mappings' lock by `deadline`, for write_back_out. */
static bool write_back_regions_by(u64 deadline)
{
    while (!mg_lock_try(&g_region_lock)) {
        if (mg_time_monotonic_ns() >= deadline) return false;
        mg_sleep_ns(2000000ull);
    }
    return true;
}

/* All of them, waiting for each lock no later than `deadline`; `as` says when, in the word said if it gave up. */
static bool write_back_all_by(u64 deadline, const char *as)
{
    const u32 cap = (u32)g_write_backs + 8;
    write_back_item *items = (write_back_item *)mg_alloc(cap * sizeof(*items));
    u32 n, i;
    bool done = true;
    if (!write_back_lock_by(deadline)) {
        free(items);
        write_back_gave_up(as, true);
        return false;
    }
    if (!write_back_regions_by(deadline)) {
        write_back_unlock();
        free(items);
        write_back_gave_up(as, false);
        return false;
    }
    n = write_back_list(items, cap, 0);
    mg_lock_release(&g_region_lock);
    for (i = 0; i < n && done;) i += write_back_batch(items + i, n - i, deadline, &done);
    write_back_unlock();
    free(items);
    if (!done) write_back_gave_up(as, false);
    return done;
}

/*
 * As the app is suspended, on the shell's UI thread, which is not to stand still behind a lock that stands still --
 * Aurora Store's was "not answered for 5031 ms" as Windows suspended it, waiting in mg_mem_write_back_all (650). False,
 * said with the holder, when it gave up.
 */
bool mg_mem_write_back_all_until(u64 deadline) { return write_back_all_by(deadline, "as the app was suspended"); }

/*
 * At the app's end, which may be a fault's: not when this thread holds either lock (the fault met under it), and a lock
 * left taken by another is waited for a second at most.
 */
void mg_mem_write_back(void)
{
    if (mg_holder_mine(&g_region_hold) || mg_holder_mine(&g_write_back_hold)) return;
    write_back_all_by(mg_time_monotonic_ns() + 1000000000ull, "as the app ended");
}

static MG_HOSTCB void write_back_loop(void *unused)
{
    (void)unused;
    for (;;) {
        mg_sleep_ns(5000000000ull);
        mg_mem_write_back_all(WRITE_BACK_MOST);
    }
}

/* The thread of write_back_loop, once there is a writable shared file mapping. */
static void write_back_start(void)
{
    static volatile i32 started;
    mg_thread *t;
    if (started || mg_atomic_xchg(&started, 1)) return;
    t = mg_thread_start(write_back_loop, NULL, 64u * 1024u, "mmap-write-back");
    if (t) mg_thread_detach(t);
}

static region *region_of(const void *p)
{
    const u8 *const at = (const u8 *)p;
    u32 i = bases_below(at, true);
    region *r = NULL;
    if (i) {
        u32 k = i - 1;
        while (k && g_by_base[k - 1].base == g_by_base[i - 1].base) k--;
        for (; k < i && !r; k++)
            if (at < g_by_base[k].base + g_by_base[k].r->size) r = g_by_base[k].r;
    }
    if (g_regions_checked) {
        const region *x;
        for (x = g_regions; x && !(at >= x->base && at < x->base + x->size); x = x->next) {}
        if (x != r && mg_atomic_add(&g_regions_wrong, 1) <= 10)
            mg_err("mmap: whose %p is: by the addresses %p (%p, %u KB), by the list %p (%p, %u KB)", p, (const void *)r, r ? (void *)r->base : NULL, r ? (unsigned)(r->size >> 10) : 0u, (const void *)x,
                   x ? (void *)x->base : NULL, x ? (unsigned)(x->size >> 10) : 0u);
    }
    return r;
}

/* The base of the first region that begins above `p` and below `end`; `end` where none does. Under the lock. */
static u8 *region_above(const u8 *p, u8 *end)
{
    const u32 i = bases_below(p, true);
    return i < g_by_base_n && g_by_base[i].base < end ? g_by_base[i].base : end;
}

/* (For the tests, and the flag check-regions.) `on`: from now on; how many answers were wrong so far. The list and the addresses are compared whole as well. */
u32 mg_mmap_check_regions(bool on)
{
    const region *r;
    u32 n = 0, i, wrong;
    if (on) g_regions_checked = 1;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        n++;
        if (by_base_at(r, r->base) == g_by_base_n || *r->link != r) mg_atomic_add(&g_regions_wrong, 1);
    }
    if (n != g_by_base_n) mg_atomic_add(&g_regions_wrong, 1);
    for (i = 1; i < g_by_base_n; i++) {
        const struct by_base *a = &g_by_base[i - 1], *b = &g_by_base[i];
        if (a->base == b->base ? a->r->size != b->r->size || a->r->serial <= b->r->serial : a->base + a->r->size > b->base) {
            if (mg_atomic_add(&g_regions_wrong, 1) <= 10)
                mg_err("mmap: two mappings out of order or over each other: %p, %u KB, and %p, %u KB", (void *)a->base, (unsigned)(a->r->size >> 10), (void *)b->base, (unsigned)(b->r->size >> 10));
        }
    }
    wrong = (u32)g_regions_wrong;
    mg_lock_release(&g_region_lock);
    return wrong;
}

/* Where [p, p + size) leaves the region `p` is in; NULL: nowhere, it lies in that one alone (or `p` in none). */
static u8 *region_end(const u8 *p, size_t size)
{
    region *r;
    u8 *end = NULL;
    mg_lock_acquire(&g_region_lock);
    r = region_of(p);
    if (r && size > (size_t)(r->base + r->size - p)) end = r->base + r->size;
    mg_lock_release(&g_region_lock);
    return end;
}

/* Whether all of [p, p + size) is the app's, be it of several regions side by side. Under the lock. */
static bool regions_cover(const u8 *p, size_t size)
{
    const u8 *const end = p + size;
    while (p < end) {
        const region *r = region_of(p);
        if (!r) return false;
        p = r->base + r->size;
    }
    return true;
}

static int host_prot(int prot)
{
    if (prot & G_PROT_WRITE) return MG_PROT_RW;
    if (prot & G_PROT_EXEC) return MG_PROT_RX;
    if (prot & G_PROT_READ) return MG_PROT_R;
    return MG_PROT_NONE;
}

/* fd-backed mappings read the file through the io layer. */
i32 mg_fd_pread(int fd, void *buf, u32 n, u64 offset);

static bool rwx_on(void);

/*
 * Go's runtime on a 32-bit processor stakes out its heap's addresses as it starts (runtime/malloc.go, mallocinit): an arena
 * of 512 MB, or of 256 or 128 where that is not to be had, each with 4 MB more to line it up (sysReserveAligned), all of
 * it reserved with no access by a system call of its own (mmap2 by number), to keep its heap in one piece -- on Linux, where
 * a 32-bit process has 3 GB. WhatsApp's libgojni.so (Psiphon's tunnel core, Go 1.26.5) took 516 MB so, then 260 in a run
 * where 516 were not to be had, of a 2 GB process that ran out of addresses (the HP Elite x3, 0.1.0.671), for a heap of a
 * few megabytes. On a 32-bit host such a reservation from a library of Go's (its build ID note, and the call's place in its
 * code: mg_bionic_syscall_site) is refused with ENOMEM, which Go takes for none to be had: it then reserves nothing big,
 * its heap growing 4 MB at a time at a hint past its library's image, or anywhere, lined up (mheap.sysAlloc). Every
 * refusal is handled there, in the version WhatsApp has as in 1.27 (a nil from sysReserve: the next size, then none).
 * What Go asks for so on a 64-bit host, and what any other code reserves (Chromium's, Unity's), is left as it is.
 */
#define GO_UP_FRONT (64u << 20)

static mg_lock g_go_lock = MG_LOCK_INIT;
static u32 g_go_refused;
static u64 g_go_refused_bytes;

void mg_mmap_go_refused(u32 *count, u64 *bytes)
{
    mg_lock_acquire(&g_go_lock);
    if (count) *count = g_go_refused;
    if (bytes) *bytes = g_go_refused_bytes;
    mg_lock_release(&g_go_lock);
}

static bool go_up_front_refused(size_t len, int prot, int flags)
{
    static const mg_lib *said[8];
    static u32 nsaid;
    mg_addr site;
    const mg_lib *lib;
    u32 i;
    bool first;
    if (sizeof(void *) != 4 || len < GO_UP_FRONT || (prot & 7) || !(flags & G_MAP_ANONYMOUS) || (flags & (G_MAP_FIXED | G_MAP_SHARED))) return false;
    site = mg_bionic_syscall_site();
    lib = site ? mg_ld_lib_of((const void *)MG_CODE_ADDR(site)) : NULL;
    if (!lib || !mg_ld_lib_is_go(lib)) return false;
    /* (Said once for each library: its runtime asks again for less, and the sizes after the first say nothing new.) */
    mg_lock_acquire(&g_go_lock);
    g_go_refused++;
    g_go_refused_bytes += len;
    for (i = 0; i < nsaid && said[i] != lib; i++) {}
    first = i == nsaid;
    if (first && nsaid < MG_COUNT(said)) said[nsaid++] = lib;
    mg_lock_release(&g_go_lock);
    if (first)
        mg_info("go: %s's runtime asked to reserve %u MB up front: refused on a 32-bit Windows, Go reserves as it grows", mg_ld_lib_name(lib),
                (unsigned)(len >> 20));
    return true;
}

/*
 * And as its heap grows: 4 MB at a hint past what it has (mheap.sysAlloc), and where the hint is not followed, an arena's
 * size and 4 MB more anywhere (sysReserveAligned(nil, ...)), of which it keeps the 4 MB lined up and gives the ends back --
 * which stay reserved here until the rest goes, twice the addresses for every such arena. Such a reservation of Go's (by
 * number from a library of Go's, with no access, a multiple of 4 MB) is made lined up on 4 MB, which Go takes for one it
 * may use whole (`p&(align-1) == 0`): an arena of 8 MB, nothing given back.
 */
#define GO_ARENA (4u << 20)

static bool go_lined_up(size_t len, int prot, int flags)
{
    mg_addr site;
    if (sizeof(void *) != 4 || len < 2 * GO_ARENA || len >= GO_UP_FRONT || (len & (GO_ARENA - 1)) || (prot & 7) || !(flags & G_MAP_ANONYMOUS) ||
        (flags & (G_MAP_FIXED | G_MAP_SHARED)))
        return false;
    site = mg_bionic_syscall_site();
    return site && mg_ld_lib_is_go(mg_ld_lib_of((const void *)MG_CODE_ADDR(site)));
}

/*
 * `size` reserved at an address lined up on `align`: anywhere first (at the top of what is free, for what lasts), to see where
 * there is room, given back and reserved again lined up there.
 */
static u8 *reserve_lined_up(size_t size, size_t align, bool lasting, bool app)
{
    int tries;
    for (tries = 0; tries < 8; tries++) {
        u8 *q = (u8 *)reserve_app(size + align, lasting, app), *p;
        if (!q) return NULL;
        mg_mem_release(q, size + align);
        /* (Found at the top of a free stretch, the mapping goes as high in it as it can, against what is above; else as low.) */
        if (lasting_high() && (lasting || (app && app_high()))) p = (u8 *)MG_ALIGN_DOWN((mg_addr)q + align, (mg_addr)align);
        else p = (u8 *)MG_ALIGN_UP((mg_addr)q, (mg_addr)align);
        /* (Another thread may have taken it meanwhile: then again.) */
        q = (u8 *)mg_mem_reserve_at(p, size);
        if (q == p) return p;
        if (q) mg_mem_release(q, size);
    }
    return NULL;
}

/*
 * An address asked for without MAP_FIXED, on a 32-bit host: where it is followed.
 *
 * Chromium picks such addresses at random -- V8 each 256 KB page of its heap, PartitionAlloc its 2 MB super pages and every
 * block of a megabyte or more, each at a random address lined up on its size between 512 MB and 1.5 GB (GetRandomPageBase)
 * -- and Linux, with 3 GB and more for a 32-bit process, places a mapping there when the range is free. Followed so in
 * Windows's 2 GB, the WebView's pages lay scattered over that gigabyte, and what the app and Windows map anywhere filled
 * the holes between them: Bili-Space's WebView, playing a video on a phone, ended after some two and a half minutes on a
 * block of 14 MB with 820 MB of the process's addresses free, none of it in a stretch of more than 14 (issue #38).
 * Chromium's own 32-bit Windows build picks no address at all, for that reason: "the randomization plus huge alignment
 * causes excessive fragmentation".
 *
 * So on a 32-bit host the address of a reservation -- anonymous, with no access, as Chromium reserves -- is followed where
 * it says something of where the caller's memory is to be:
 *  - next to a mapping of the app's (PartitionAlloc asks for its next super page right after its last one, to keep its
 *    pages together), or asked for by Go's runtime by number (its heap grows at a hint past what it has), or
 *  - when the thread's last mapping without MAP_FIXED was given back whole, untouched, before it asked again: the caller
 *    is looking for a place of its own -- PartitionAlloc's pool for its pointers' reference counts refuses super pages next
 *    to memory it has seen used otherwise and asks again elsewhere (the out-of-memory crash of 66376a69, when every answer
 *    was the same place), and a mapping that came back unaligned is given back and asked for again at the aligned address
 *    after it;
 * and otherwise it says how the caller wants the mapping lined up: the mapping goes where Windows has room, as an address of
 * Chromium's own Windows build would, lined up as the address is (on its lowest bit set, up to the mapping's size and 2
 * MB), so that the caller takes it as it is rather than giving it back and asking for more to cut a lined-up piece from.
 * On a 64-bit host every address is followed when its range is free, as Linux follows it; and so it is on a 32-bit host
 * under the flag mmap-follow-hints, to compare.
 */
static MG_THREAD_LOCAL u8 *t_last_answer;   /* the last mapping mmap gave this thread without MAP_FIXED */
static MG_THREAD_LOCAL bool t_answer_refused; /* that mapping given back whole and untouched since */
static volatile i32 g_hints_followed, g_hints_lined_up, g_hints_passed;
static volatile i32 g_views_again;           /* read-only mappings of a file given a view there was (view_again) */

u32 mg_mmap_views_again(void) { return (u32)g_views_again; }

void mg_mmap_hints(u32 *followed, u32 *lined_up, u32 *passed)
{
    if (followed) *followed = (u32)g_hints_followed;
    if (lined_up) *lined_up = (u32)g_hints_lined_up;
    if (passed) *passed = (u32)g_hints_passed;
}

static volatile i32 g_follow_every = -1;   /* -1: as the flag mmap-follow-hints says; 0 or 1: as the tests set it */

void mg_mmap_set_follow_hints(int on) { g_follow_every = on < 0 ? -1 : on ? 1 : 0; }

static bool hint_followed(const u8 *addr, size_t reserve, int prot, int flags, bool searching, mg_addr caller)
{
    static int every = -1;
    region *r;
    bool next_to = false;
    mg_addr site, from;
    if (sizeof(void *) != 4 || searching) return true;
    if (!(flags & G_MAP_ANONYMOUS) || (flags & G_MAP_SHARED)) return true;
    if (g_follow_every > 0) return true;
    if (every < 0) every = mg_flag("mmap-follow-hints") ? 1 : 0;
    if (every && g_follow_every < 0) return true;
    site = mg_bionic_syscall_site();
    /* (Go's runtime by number: its heap's next arena at the hint past what it has, as before; see go_lined_up.) */
    if (site && mg_ld_lib_is_go(mg_ld_lib_of((const void *)MG_CODE_ADDR(site)))) return true;
    /*
     * A mapping with access, where it is near the code that asks for it: LuaJIT maps its code readable and writable at
     * addresses it picks near its own, which its jumps reach (32 MB either way on ARM), and gives up its compiler where it
     * is answered elsewhere. Chromium's V8 and Oilpan ask for their pages readable and writable at random addresses too,
     * all over the gigabyte, and were followed there as LuaJIT was: at Chrome's start (HP Elite x3, 0.1.0.801) single
     * pages of 256 KB stood every 10 to 70 MB over the 480 MB free in the middle, the next renderer found no 101 MB for its
     * libchrome.so with 658 MB free, and Direct3D no 32 MB for its heap's next block, on which every allocation of the
     * GPU's failed. Away from its caller's code such a mapping goes as a reservation does (next to the app's own, or lined up).
     */
    from = site ? (mg_addr)MG_CODE_ADDR(site) : caller;
    /*
     * Android's own runtime, ART (libart.so, and dex2oat's libdex2oat.so): its boot image is laid out at addresses fixed
     * when it was made -- the image at its base, its oat file at the address the image names, the heap after them -- and
     * it is asked for there, without MAP_FIXED, as Linux follows it when the range is free (docs/ART-PLAN.md).
     */
    if (from) {
        const mg_lib *lib = mg_ld_lib_of((const void *)MG_CODE_ADDR(from));
        const char *name = lib ? mg_ld_lib_name(lib) : NULL, *slash = name ? strrchr(name, '/') : NULL;
        if (slash) name = slash + 1;
        if (name && (!strcmp(name, "libart.so") || !strcmp(name, "libdex2oat.so"))) return true;
    }
    if ((prot & 7) && from && ((mg_addr)addr > from ? (mg_addr)addr - from : from - (mg_addr)addr) < (32u << 20)) return true;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r && !next_to; r = r->next) next_to = r->base + r->size == addr || addr + reserve == r->base;
    mg_lock_release(&g_region_lock);
    return next_to;
}

/*
 * A caller looking for a place of its own (hint_followed's `searching`) about to be answered with a place it has just given
 * back untouched: `p`, reserved again, `size` bytes, lined up on `align` (64 KB or less: not lined up). Where the caller gave
 * it back because the place itself does not suit it, the same answer comes back to it every time, and it gives up:
 * PartitionAlloc's pool for its pointers' reference counts bans every super page it has seen used otherwise, asks for
 * another at every 2 MB of the 4 GB (ReserveMemoryFromPool's last resort), and ends in an out-of-memory crash when the one
 * answer it gets is banned. Subway Surfers' ad WebView did so on the HP Elite x3 (0.1.0.887, 1364 MB of the 2048 in use, 92
 * MB free in stretches of 16 MB at most): every one of some two thousand answers was 35A00000, while the 96 MB of addresses
 * kept in reserve for an allocation that finds no room were never given, as there was an answer.
 * So the places this thread's search was refused (t_refused, since its last answer it kept) are held while the mapping is
 * looked for elsewhere -- another place that is free, else one of those reserves given back for it
 * (mg_host_reserve_free_for) and looked for there -- and only where there is none at all is a refused place the answer
 * again, as Linux would give it.
 */
#define REFUSED_KEPT 8
static MG_THREAD_LOCAL u8 *t_refused[REFUSED_KEPT];   /* the places this thread's search was refused, the newest at t_refused_at - 1 */
static MG_THREAD_LOCAL size_t t_refused_size;        /* of the size asked for in it (a caller asking for another size is not refused) */
static MG_THREAD_LOCAL u32 t_refused_at;

static bool was_refused(const u8 *p, size_t size)
{
    u32 i;
    if (size != t_refused_size) return false;
    for (i = 0; i < REFUSED_KEPT; i++)
        if (t_refused[i] == p) return true;
    return false;
}

static u8 *answer_elsewhere(size_t size, size_t align, bool app)
{
    return align > 65536 ? reserve_lined_up(size, align, false, app) : (u8 *)reserve_app(size, false, app);
}

static u8 *answer_again(u8 *p, size_t size, size_t align, bool app)
{
    u8 *held[REFUSED_KEPT];
    int n = 0, i;
    bool reserve_given = false;
    while (p && was_refused(p, size) && n < REFUSED_KEPT) {
        u8 *q;
        held[n++] = p;
        q = answer_elsewhere(size, align, app);
        if (!q && !reserve_given && mg_make_room(size + (align > 65536 ? align : 0), "a mapping whose free places its caller refused")) {
            reserve_given = true;
            q = answer_elsewhere(size, align, app);
        }
        if (!q) break;
        p = q;
    }
    /* (None but refused places: the newest of them, as before.) */
    if (p == held[n - 1] || (n == REFUSED_KEPT && was_refused(p, size))) {
        if (p != held[n - 1]) mg_mem_release(p, size);
        p = held[--n];
    }
    for (i = 0; i < n; i++) mg_mem_release(held[i], size);
    return p;
}

/* How an address not followed asks for its mapping to be lined up: on its lowest bit set, from 64 KB up to `reserve` and 2 MB. */
static size_t hint_alignment(const u8 *addr, size_t reserve)
{
    size_t align = 65536;
    while (align < (2u << 20) && align < reserve && !((mg_addr)addr & align)) align <<= 1;
    return align;
}

/*
 * mmap(MAP_FIXED) over a library's own image, which Linux takes as it takes one over any mapping: what was there goes, and
 * the range is zero (anonymous) or a private copy of the file from `offset`, with the access asked for. NetEase's NIS
 * protection (libnesec.so, in IT之家) maps its own file over its code so as it unpacks it, and aborted where this was
 * refused (issue #35). The pages stay the library's, no region of the app's: munmap leaves them, as it leaves a library's.
 */
static int g_mprotect(void *addr, size_t len, int prot);

static void *over_image(u8 *p, size_t size, size_t len, int prot, int flags, int fd, u64 offset)
{
    size_t got = 0;
    /* (Pages of its code shared with its copies, or not filled yet, ld/mg_ld_text.c: the app's from now on, a copy of their own as written.) */
    mg_ld_text_settle(p, size);
    if (!mg_mem_commit(p, size, MG_PROT_RW) || !mg_mem_protect(p, size, MG_PROT_RW)) {
        mg_set_errno(GE_NOMEM);
        return G_MAP_FAILED;
    }
    memset(p, 0, size);
    if (!(flags & G_MAP_ANONYMOUS)) {
        while (got < len) {
            i32 n = mg_fd_pread(fd, p + got, (u32)(len - got), offset + got);
            if (n <= 0) break;
            got += (size_t)n;
        }
    }
    mg_icache_flush(p, size);
    if ((prot & 7) != (G_PROT_READ | G_PROT_WRITE)) g_mprotect(p, size, prot);
    mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, over its library's own image, %u bytes of the file", (void *)p, (unsigned)len, prot,
             (unsigned)flags, fd, (void *)p, (unsigned)got);
    return p;
}

/*
 * Whose a new mapping is (region.maker): the library of the system call's place by number, or of libc's caller. A view of
 * shared memory or of a file is somebody's as well: an ended process's views go with it (mg_mem_unmap_made_by), as the
 * kernel unmaps a dead process's. They were nobody's, and stayed: each of Chrome 158's short utility processes left some 10
 * MB of views behind -- 134 MB in a minute, after 13 of them -- and the addresses between its copies of libchrome.so were cut
 * up till no 101 MB were left in one piece for the renderer of the next site (HP Elite x3, 0.1.0.798).
 */
static void region_maker(region *r, mg_addr caller);

/*
 * One view for the same bytes of a file mapped read-only again. On Android each of Chrome's processes maps the system's
 * fonts, ICU's data and its own resources into an address space of its own; here the processes of one app share one, and
 * each mapping was a view of its own: every renderer of Chrome took some 40 MB of addresses for the same font files of
 * Windows and 11 MB for libchrome.so's resources again (HP Elite x3, 0.1.0.801), in a process that ran out of room. A
 * mapping of a file read-only (PROT_READ, nothing else) whose bytes -- the file, its offset and length -- a view of the
 * app's has already, all its pages still mapped, now gets that view's address; the view goes when the last mapping that
 * has it does (region_release). Read-only, the view is the same for both whatever the file does, as two views of it would
 * be; a view is never made writable (mprotect). NULL where there is none: a view of its own is made.
 *
 * The file is known by the host's own number of it (mg_file_id), not by its path: another file written under the name of one
 * that is still mapped, of as many pages, was given the old one's view, and read as the old one from then on -- AndroidX's
 * fonts, each written to the same temporary file, mapped and deleted. Where the host has no such number no view is shared.
 */
static u8 *view_again(int fd, u64 offset, size_t size, int prot, int flags, mg_addr caller)
{
    region *r, *again;
    u32 ino = 0;
    u64 id[2];
    char *path;
    volatile i32 *users;
    if ((prot & 7) != G_PROT_READ || !mg_fd_file_id(fd, id)) return NULL;
    path = mg_fd_file_path(fd, &ino);
    if (!path) return NULL;
    again = (region *)mg_alloc(sizeof(*again));
    users = (volatile i32 *)mg_alloc(sizeof(*users));
    region_maker(again, caller);
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next)
        if (r->view && !r->cow && !r->oat && !r->rw_view && !r->view_cut && r->path && r->path_prot == G_PROT_READ && r->file_id[1] == id[1] && r->file_id[0] == id[0] && r->path_offset == offset &&
            r->size == size && (size_t)r->live_pages * MG_PAGE == size)
            break;
    if (r) {
        if (!r->view_users) {
            *users = 1;
            r->view_users = users;
            users = NULL;
        }
        mg_atomic_add(r->view_users, 1);
        again->base = r->base;
        again->size = r->size;
        again->view = r->view;
        again->view_size = r->view_size;
        again->view_users = r->view_users;
        again->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
        region_mark(again, 0, size, true);
        again->path = path;
        again->path_ino = ino;
        again->path_offset = offset;
        again->path_prot = (u8)(prot & 7);
        again->path_shared = (flags & G_MAP_SHARED) != 0;
        again->file_id[0] = id[0];
        again->file_id[1] = id[1];
        ino_mapped(ino);
        region_link(again);
        mg_atomic_add(&g_views_again, 1);
    }
    mg_lock_release(&g_region_lock);
    free((void *)users);
    if (r) return again->base;
    free(path);
    free(again);
    return NULL;
}

/*
 * One copy-on-write view for the same bytes of a file the runtime maps privately again (region.cow). ART maps each DEX file
 * stored in an APK straight from it (ZipEntry::MapDirectlyFromFile: PROT_READ | PROT_WRITE, MAP_PRIVATE, made read-only once
 * the DexFile is open, never written) for every oat file it opens over the APK (OatFileBase::Setup, where the vdex holds no
 * DEX), and every class loader over the APK opens one: each of the app's other processes is a class scope over its APK in
 * the same 2 GB (megler.Processes), and each mapped all of it again. Instagram's 32 stored DEX files, 196 MB, were 392 MB of
 * views once its ":fbns" process had started, and the process ran out of addresses 20 s later (issue #296, 0.1.0.957);
 * Facebook's and the Play Store's scopes the same. On Android each process maps them into an address space of its own.
 *
 * So such a mapping whose bytes -- the file (mg_file_id's, as view_again's), its offset and length -- a copy-on-write view of the app's has already, all its
 * pages mapped and none of them made a copy of its own (cow_written), while no mapping that has it may be written
 * (cow_write: each DexFile made read-only), gets that view's address; the view goes when the last mapping that has it does
 * (region_release), as view_again's. What the new mapping reads is the file's bytes, as its own view's would be. Both are the
 * same addresses, so what is said of one is said of both: should a write the new mapping's access allows come before it is
 * made read-only -- ART writes none -- its page becomes a copy that every mapping of the view sees (said once in the log;
 * fix_fault_kind), and an mprotect with no access to one of them takes none from the others (mprotect). The flag
 * mmap-cow-own-views: a view of its own for each, as before. NULL where there is none: a view of its own is made.
 */
static volatile i32 g_cow_again, g_cow_own = -1;
/*
 * This thread runs dex2oat (artvm/mg_artvm.c, dex2oat_one): what it maps it writes. Where an app's DEX stays in its APK
 * dex2oat maps it so as well (OatWriter::OpenDexFiles, MapDirectlyOrExtract), makes it writable and quickens its code in
 * place: given the view an open DexFile of the app has, that DexFile would see the quickened code. Never shared then.
 */
static MG_THREAD_LOCAL i32 t_cow_writer;

void mg_mmap_cow_writer(bool on) { t_cow_writer += on ? 1 : -1; }

u32 mg_mmap_cow_again(void) { return (u32)g_cow_again; }

void mg_mmap_set_cow_own(int on) { g_cow_own = on < 0 ? -1 : on ? 1 : 0; }

static bool cow_shared(const region *r) { return r->cow && r->view_users && *r->view_users > 1; }

/*
 * And where a private view keeps the bytes its file had (MG_COW_VIEWS_KEEP), it is given again only while the file is as it
 * was: by the time it was last written, which iOS 6 and 7 tell to the second, and so only of a file written two seconds or
 * more before it was mapped. An app's APK and its compiled code are; a file cut and written again at once was read as it had
 * been before (an iPhone 4, the core's tests).
 */
static i64 cow_mtime(int fd)
{
    const i64 at = MG_COW_VIEWS_KEEP ? mg_fd_file_mtime(fd) : 1;
    return !MG_COW_VIEWS_KEEP || (at > 0 && at + 2000000000ll <= (i64)mg_time_realtime_ns()) ? at : 0;
}

static u8 *cow_again(int fd, u64 offset, size_t size, int prot, int flags, mg_addr caller)
{
    const i64 mtime = cow_mtime(fd);
    region *r, *s, *again;
    u32 ino = 0;
    u64 id[2];
    char *path;
    volatile i32 *users;
    if (g_cow_own < 0) g_cow_own = mg_flag("mmap-cow-own-views") ? 1 : 0;
    if (g_cow_own || t_cow_writer > 0 || (prot & G_PROT_EXEC) || !mtime || !mg_fd_file_id(fd, id)) return NULL;
    path = mg_fd_file_path(fd, &ino);
    if (!path) return NULL;
    again = (region *)mg_alloc(sizeof(*again));
    users = (volatile i32 *)mg_alloc(sizeof(*users));
    region_maker(again, caller);
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        if (!r->cow || r->cow_written || r->cow_mtime != mtime || !r->view || r->noaccess || !r->path || r->path_shared || r->file_id[1] != id[1] || r->file_id[0] != id[0] ||
            r->path_offset != offset || r->size != size || (size_t)r->live_pages * MG_PAGE != size)
            continue;
        /* (Every mapping that has the view read-only, none of it written: see the top.) */
        for (s = g_regions; s && !(s->view == r->view && (s->cow_write || s->cow_written || s->noaccess)); s = s->next) {}
        if (!s) break;
    }
    if (r) {
        if (!r->view_users) {
            *users = 1;
            r->view_users = users;
            users = NULL;
        }
        mg_atomic_add(r->view_users, 1);
        again->base = r->base;
        again->size = r->size;
        again->view = r->view;
        again->view_size = r->view_size;
        again->view_users = r->view_users;
        again->cow = true;
        again->cow_mtime = mtime;
        again->cow_write = (prot & G_PROT_WRITE) != 0;
        again->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
        region_mark(again, 0, size, true);
        again->path = path;
        again->path_ino = ino;
        again->path_offset = offset;
        again->path_prot = (u8)(prot & 7);
        again->path_shared = false;
        again->file_id[0] = id[0];
        again->file_id[1] = id[1];
        ino_mapped(ino);
        region_link(again);
        mg_atomic_add(&g_cow_again, 1);
    }
    mg_lock_release(&g_region_lock);
    free((void *)users);
    if (r) return again->base;
    free(path);
    free(again);
    return NULL;
}

static volatile i32 g_mmap_refusals;

u32 mg_mmap_refused(void) { return (u32)g_mmap_refusals; }

static void region_maker(region *r, mg_addr caller)
{
    const mg_addr site = mg_bionic_syscall_site();
    r->maker = mg_ld_lib_of((const void *)MG_CODE_ADDR(site ? site : caller));
    r->go = site && r->maker && mg_ld_lib_is_go(r->maker);
}

/*
 * A shared mapping of a file (MAP_FIXED) at `p` over memory the layer owns, its `len` bytes read from `offset` already: made
 * the region's copy of the file, kept in step with what is written to the file and written back where it may be written, as
 * a shared mapping made in a place of the layer's choosing is (region.file) -- where it begins at the region's base, or where
 * the region's copy of that file ends and it goes on from there in the file too. Realm reserves 64 MB with no access for its
 * reader's view of a database, maps the file over the start of it with MAP_FIXED, and maps on page by page there as the file
 * grows (File::MapBase::try_reserve, try_extend_to); its commits are written through other mappings of the file and msync.
 * Such a mapping was a copy of the file made once, never kept in step: Realm read a commit's top array there as zeros, and
 * Friendly For Twitter, once its named pipes were made, ended at its first Realm on "Invalid top array size (ref: 2408, array
 * size: 0)". False where it is neither: such a mapping stays a copy of its own.
 */
static bool fixed_file_join(u8 *p, size_t len, int prot, int fd, u64 offset)
{
    void *held = mg_fd_hold(fd);
    region *r;
    bool joined = false, started = false;
    if (!held) return false;
    mg_lock_acquire(&g_region_lock);
    r = region_of(p);
    if (r && !r->view && p == r->base && !r->file) {
        ino_mapped((u32)mg_fd_held_key(held));
        r->file = held;
        held = NULL;
        with_file_add(r);
        r->file_offset = offset;
        r->file_bytes = len;
        r->file_prot = host_prot(prot);
        r->write_back = (prot & G_PROT_WRITE) != 0;
        mg_atomic_add(&g_file_copies, 1);
        if (r->write_back) mg_atomic_add(&g_write_backs, 1);
        joined = true;
    } else if (r && !r->view && r->file && mg_fd_held_same(r->file, held) && p == r->base + r->file_bytes &&
               offset == r->file_offset + r->file_bytes) {
        r->file_bytes += len;
        if ((prot & G_PROT_WRITE) && !r->write_back) {
            r->write_back = true;
            mg_atomic_add(&g_write_backs, 1);
        }
        joined = true;
    }
    started = joined && r->write_back;
    mg_lock_release(&g_region_lock);
    mg_fd_let_go(held);
    if (started) write_back_start();
    return joined;
}

/*
 * The addresses of ART's boot image, held from the start (mg_mmap_hold_for_art, megler_init under the flag art): the image,
 * its oat file and the heap after them are laid out at fixed addresses when the image is made (tools/android9-art-image.sh,
 * --base), and asked for there; on a phone Windows had put something just above 0x70000000 before ART started, and the oat
 * file found its place taken (0.1.0.238). Held in pieces of 1 MB, each given back as a mapping asked for at an address in
 * it comes (g_mmap_common), so that the rest stays held.
 */
#define ART_HOLD_PIECE (1u << 20)
/* (QNX: what holding addresses costs goes by their number, 40 us a megabyte, and they are free there as ART starts, what is mapped going lower:
   the image's own and its oat file's, 33 MB of them.) */
#if defined(__APPLE__)
#define ART_HOLD_PIECES 32             /* (iOS: a process has 750 MB in all) */
#else
#define ART_HOLD_PIECES (MG_RESERVATION_PARTS ? 48 : 128)
#endif
static u8 *g_art_hold[ART_HOLD_PIECES];
static u8 *g_art_hold_base;
static volatile i32 g_art_hold_left;

/*
 * ART's code copied to its place ahead of ART, by a thread of its own, on a host that lets no file it keeps in memory be run (QNX:
 * mg_ram_files_root) and lets part of a reservation go (MG_RESERVATION_PARTS): the boot image's, 14 MB, and the framework's two
 * files', 9. ART's main thread copied them itself as it mapped each .text, 330 of the 900 ms ART's start took on the BlackBerry
 * Leap, with the second core idle.
 *
 * Where the boot image's go is known before ART is there: the image's header says the address its oat file was made for, in
 * the range held for it. ART asks for a reservation at that address for the whole file, which is then made of the addresses held as
 * they are, that code in them (ahead_adopt); the .text it maps over them finds itself there (ahead_there). The framework's files go
 * anywhere: addresses are reserved for each here, and are what ART is answered as it asks for that file's reservation, which it names
 * ("dalvik-ElfFile reservation for <file>"). What the thread has not come to yet when ART wants it, ART's thread copies as before.
 */
enum { AHEAD_NONE, AHEAD_LISTED, AHEAD_COPYING, AHEAD_THERE, AHEAD_PLACE /* (addresses alone, no code: the app's own, mg_mmap_art_app) */ };
enum { AHEAD_FILES = 5, AHEAD_APP = 3, AHEAD_GMS = 4 };
typedef struct ahead_file {
    volatile i32 state;
    u8 *lo, *hi;                       /* its code's pages */
    u64 offset;                        /* and the file's bytes they hold: from here, */
    size_t bytes;                      /* so many */
    char *host;                        /* the file */
    bool shown;                        /* they are the file's own pages, no copy */
    char *name;                        /* its reservation's, where it goes anywhere; NULL: the boot image's */
    u8 *at;                            /* and the addresses reserved for that, until ART has them */
    size_t size;
} ahead_file;
static ahead_file g_ahead[AHEAD_FILES];
static volatile i32 g_aheads;          /* how many of them are something */

/* Whoever changes pages that thread writes waits for it first; `gone`: they are to be there no more. */
static void ahead_settle(const void *p, size_t size, bool gone)
{
    int i;
    if (!g_aheads) return;
    for (i = 0; i < AHEAD_FILES; i++) {
        ahead_file *a = &g_ahead[i];
        if (a->state == AHEAD_NONE || (const u8 *)p >= a->hi || (const u8 *)p + size <= a->lo) continue;
        if (mg_atomic_cas(&a->state, AHEAD_LISTED, AHEAD_NONE) == AHEAD_LISTED) {
            mg_atomic_add(&g_aheads, -1);
            continue;
        }
        while (a->state == AHEAD_COPYING) mg_sleep_ns(1000000);
        if (gone && mg_atomic_cas(&a->state, AHEAD_THERE, AHEAD_NONE) == AHEAD_THERE) mg_atomic_add(&g_aheads, -1);
    }
}

#if MG_RESERVATION_PARTS
/*
 * The place of Google Play services' image of classes, and of their code behind it (mg_mmap_art_gms; MG_GMS_IMAGE_AT), held from the start too:
 * they are opened when the app first comes to them, a second after its start, and by then a view of the app's APK stood there -- in nine starts of
 * the Play Store of ten on the BlackBerry Leap (0.1.0.43), whose Google Play services then made every class anew. The app's own place is
 * asked for before anything of its size is mapped.
 */
static struct { u8 *at, *end; } g_gms_hold;

static void gms_hold_begin(void)
{
    u8 *const at = (u8 *)mg_mem_reserve_at((void *)(uintptr_t)MG_GMS_IMAGE_AT, MG_GMS_IMAGE_ROOM);
    if (!at) {
        mg_info("art: the place of Google Play services' image (%x) is taken at the start", MG_GMS_IMAGE_AT);
        return;
    }
    g_gms_hold.at = at;
    g_gms_hold.end = at + MG_GMS_IMAGE_ROOM;
}

/* What of it no one has taken, anyone's again: they are opened, or addresses have run short. */
static bool gms_hold_give(void)
{
    u8 *const at = g_gms_hold.at;
    if (!at) return false;
    g_gms_hold.at = NULL;
    if (at < g_gms_hold.end) mg_mem_release(at, (size_t)(g_gms_hold.end - at));
    return true;
}

/* Addresses reserved at `p`, out of those held where they are. */
static u8 *held_or_reserved(void *p, size_t size)
{
    u8 *const at = (u8 *)p;
    if (!g_gms_hold.at || at < g_gms_hold.at || at > g_gms_hold.end || size > (size_t)(g_gms_hold.end - at)) return (u8 *)mg_mem_reserve_at(p, size);
    if (at > g_gms_hold.at) mg_mem_release(g_gms_hold.at, (size_t)(at - g_gms_hold.at));
    g_gms_hold.at = at + size;
    return at;
}
#else
static bool gms_hold_give(void) { return false; }
#endif

void mg_mmap_hold_for_art(void *base)
{
    int i, held = 0;
    if (sizeof(void *) != 4 || g_art_hold_base) return;
    g_art_hold_base = (u8 *)base;
    /* (All of it at once where parts of it can be given back.) */
    if (MG_RESERVATION_PARTS && mg_mem_reserve_at(base, (size_t)ART_HOLD_PIECES * ART_HOLD_PIECE) == base)
        for (; held < ART_HOLD_PIECES; held++) g_art_hold[held] = g_art_hold_base + (size_t)held * ART_HOLD_PIECE;
    for (i = held; i < ART_HOLD_PIECES; i++) {
        g_art_hold[i] = (u8 *)mg_mem_reserve_at(g_art_hold_base + (size_t)i * ART_HOLD_PIECE, ART_HOLD_PIECE);
        if (g_art_hold[i]) held++;
    }
    g_art_hold_left = held;
    mg_info("art: %d MB of addresses held at %p for the boot image (%d of %d pieces free at the start)", held,
            base, held, ART_HOLD_PIECES);
#if MG_RESERVATION_PARTS
    if (!mg_flag("art-no-gms-image")) gms_hold_begin();
#endif
}

/* The pieces free again held again (dex2oat's runtime, run before the app's, gave the image's addresses back: mg_artvm.c). */
void mg_mmap_hold_for_art_again(void)
{
    int i, held = 0;
    if (!g_art_hold_base) return;
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < ART_HOLD_PIECES; i++) {
        if (g_art_hold[i]) continue;
        g_art_hold[i] = (u8 *)mg_mem_reserve_at(g_art_hold_base + (size_t)i * ART_HOLD_PIECE, ART_HOLD_PIECE);
        if (g_art_hold[i]) {
            held++;
            g_art_hold_left++;
        }
    }
    mg_lock_release(&g_region_lock);
    mg_info("art: %d MB of the boot image's addresses held again", held);
}

/* All the pieces still held given back: the app does not run on ART after all (mg_artvm_set_root). */
void mg_mmap_hold_for_art_drop(void)
{
    int i, given = 0;
    if (!g_art_hold_base) return;
    if (g_ahead[0].lo) ahead_settle(g_ahead[0].lo, 1, true);
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < ART_HOLD_PIECES; i++) {
        if (!g_art_hold[i]) continue;
        mg_mem_release(g_art_hold[i], ART_HOLD_PIECE);
        g_art_hold[i] = NULL;
        given++;
    }
    g_art_hold_left = 0;
    mg_lock_release(&g_region_lock);
    if (given) mg_info("art: %d MB of the boot image's addresses given back: the app runs on Megler's VM", given);
}

static u32 oat_le16(const u8 *p) { return (u32)p[0] | (u32)p[1] << 8; }
static u32 oat_le32(const u8 *p) { return oat_le16(p) | oat_le16(p + 2) << 16; }

#if MG_RESERVATION_PARTS
static MG_HOSTCB void ahead_main(void *arg)
{
    int i;
    (void)arg;
    for (i = 0; i < AHEAD_FILES; i++) {
        ahead_file *a = &g_ahead[i];
        const size_t size = (size_t)(a->hi - a->lo);
        size_t done = 0;
        int err = 0;
        mg_file *f;
        bool ok;
        if (mg_atomic_cas(&a->state, AHEAD_LISTED, AHEAD_COPYING) != AHEAD_LISTED) continue;
        /* (From the file itself, where that is in memory: nothing to copy.) */
        a->shown = mg_file_code_shown(a->host, a->offset, size, a->lo);
        if (a->shown) {
            mg_atomic_xchg(&a->state, AHEAD_THERE);
            continue;
        }
        mg_file_code_keep(a->host, a->offset, size);
        f = mg_file_open(a->host, MG_O_READ, &err);
        ok = f && mg_mem_commit(a->lo, size, MG_PROT_RW);
        while (ok && done < a->bytes) {
            const size_t left = a->bytes - done, piece = left < ((size_t)1 << 20) ? left : (size_t)1 << 20;
            ok = mg_file_pread(f, a->lo + done, piece, a->offset + done, &err) == (i64)piece;
            done += piece;
        }
        ok = ok && mg_mem_protect(a->lo, size, MG_PROT_RX);
        if (ok) mg_icache_flush(a->lo, size);
        else mg_mem_decommit(a->lo, size);
        if (f) mg_file_close(f);
        if (!ok) mg_atomic_add(&g_aheads, -1);
        mg_atomic_xchg(&a->state, ok ? AHEAD_THERE : AHEAD_NONE);
    }
}

/*
 * One of them put in the list: `host`, an oat file, whose first loadable segment goes to `begin` -- the boot image's, in what is held; with a `name`, the
 * reservation of that name is there, or anywhere where `begin` is NULL or not to be had. False where it is not in memory, or no such file, or its place
 * cannot be had.
 */
static bool ahead_list(ahead_file *a, char *host, u8 *begin, char *name)
{
    u8 elf[64], ph[32 * 16];
    u64 first = 0, last = 0, offset = 0, size = 0, vaddr = 0;
    int err = 0;
    u32 i, count;
    mg_stat st;
    bool any = false, ok = false;
    mg_file *f = mg_file_open(host, MG_O_READ, &err);
    memset(&st, 0, sizeof(st));
    memset(a, 0, sizeof(*a));
    if (!f || !mg_file_in_memory(f) || !mg_file_stat(f, &st) || mg_file_pread(f, elf, sizeof(elf), 0, &err) != (i64)sizeof(elf) || memcmp(elf, "\177ELF\1\1", 6) ||
        oat_le16(elf + 42) != 32 || (count = oat_le16(elf + 44)) > 16 || mg_file_pread(f, ph, count * 32, oat_le32(elf + 28), &err) != (i64)(count * 32)) goto out;
    for (i = 0; i < count; i++) {
        const u8 *h = ph + i * 32;
        const u64 end = MG_ALIGN_UP((u64)oat_le32(h + 8) + oat_le32(h + 20), (u64)MG_PAGE);
        if (oat_le32(h) != 1) continue;          /* PT_LOAD */
        if (!any) first = oat_le32(h + 8);
        any = true;
        if (end > last) last = end;
        if (!(oat_le32(h + 24) & 1) || size) continue;   /* PF_X */
        offset = oat_le32(h + 4);
        vaddr = oat_le32(h + 8);
        size = oat_le32(h + 16);
    }
    if (!size || (offset & (MG_PAGE - 1)) || (vaddr & (MG_PAGE - 1)) || (first & (MG_PAGE - 1))) goto out;
    if (name) {
        a->size = (size_t)MG_ALIGN_UP(last - first, (u64)65536);
        a->at = begin ? (u8 *)mg_mem_reserve_at(begin, a->size) : NULL;
        if (!a->at) a->at = (u8 *)mg_mem_reserve(a->size);
        if (!(begin = a->at)) goto out;
    }
    a->lo = begin + (size_t)(vaddr - first);
    a->hi = a->lo + MG_ALIGN_UP((size_t)size, MG_PAGE);
    a->offset = offset;
    /* (To the last page's end, as a mapping of the file shows it, or the file's.) */
    a->bytes = (size_t)(a->hi - a->lo);
    if (offset + a->bytes > st.size) a->bytes = (size_t)size;
    if (!name) {
        /* (In what is held, all of it.) */
        if (a->lo < g_art_hold_base || a->hi > g_art_hold_base + (size_t)ART_HOLD_PIECES * ART_HOLD_PIECE) goto out;
        for (i = 0; i < ART_HOLD_PIECES; i++)
            if (g_art_hold_base + (size_t)(i + 1) * ART_HOLD_PIECE > a->lo && g_art_hold_base + (size_t)i * ART_HOLD_PIECE < a->hi && !g_art_hold[i]) goto out;
    }
    a->host = host;
    a->name = name;
    a->state = AHEAD_LISTED;
    g_aheads++;
    ok = true;
out:
    if (f) mg_file_close(f);
    if (!ok) {
        free(host);
        free(name);
    }
    return ok;
}
#endif

/*
 * Images of classes that ART opens beside an oat file (Android's app images): two of the framework's, its DEX files' (tools/android9-art-image.sh, MEGLER_FRAMEWORK_CLASSES),
 * the app's own (mg_mmap_art_app) and that of Google Play services' code in every app (mg_mmap_art_gms). Each was made for one place, its header says it and its code's, and
 * both are held from before ART starts.
 */
enum { IMAGE_APP = 2, IMAGE_GMS = 3, IMAGES = 4 };
static struct { u8 *at; size_t size; } g_art_image[IMAGES];

#if MG_RESERVATION_PARTS
/* The place of the image in the file `path` held; where its code is to be (NULL: there is no such image, or it cannot be there), and how long that is. */
static u8 *image_place(int which, const char *path, size_t *code_size)
{
    u32 head[9];
    int err = 0;
    mg_file *f = mg_file_open(path, MG_O_READ, &err);
    /* (ART 9's ImageHeader: magic, version, image_begin_, image_size_, oat_checksum_, oat_file_begin_, oat_data_begin_, oat_data_end_, oat_file_end_...) */
    const bool ok = f && mg_file_pread(f, head, sizeof(head), 0, &err) == (i64)sizeof(head) && !memcmp(head, "art\n", 4) && head[2] && !((head[2] | head[5]) & (MG_PAGE - 1)) &&
                    head[5] >= head[2] + head[3] && head[8] > head[5];
    if (f) mg_file_close(f);
    if (!ok || g_art_image[which].at) return NULL;
    g_art_image[which].size = MG_ALIGN_UP((size_t)head[3], (size_t)MG_PAGE);
    g_art_image[which].at = held_or_reserved((void *)(uintptr_t)head[2], g_art_image[which].size);
    *code_size = (size_t)(head[8] - head[5]);
    return (u8 *)(uintptr_t)head[5];
}
#endif

/* ART has started, and has what it asked for of the framework's images' places. */
void mg_mmap_art_started(void)
{
    int i;
    for (i = 0; i < IMAGE_APP; i++) {
        u8 *const at = g_art_image[i].at;
        g_art_image[i].at = NULL;
        if (at) mg_mem_release(at, g_art_image[i].size);
    }
}

void mg_mmap_art_ahead(const char *root)
{
#if MG_RESERVATION_PARTS
    static const char *const framework[] = { "megler-framework", "megler-framework-classes2" };
    char *path = mg_sprintf("%s/framework/arm/boot.art", root);
    u32 head[9], i;
    int err = 0;
    mg_file *f = mg_file_open(path, MG_O_READ, &err);
    mg_thread *t;
    /* (ART 9's ImageHeader: magic, version, image_begin_, image_size_, oat_checksum_, oat_file_begin_...) */
    const bool ok = f && mg_file_pread(f, head, sizeof(head), 0, &err) == (i64)sizeof(head) && !memcmp(head, "art\n", 4);
    if (f) mg_file_close(f);
    free(path);
    if (!ok || !g_art_hold_base || g_aheads || g_ahead[0].host) return;
    if (!ahead_list(&g_ahead[0], mg_sprintf("%s/framework/arm/boot.oat", root), (u8 *)(uintptr_t)head[5], NULL)) return;
    for (i = 0; i < MG_COUNT(framework); i++) {
        char *image = mg_sprintf("%s/framework/oat/arm/%s.art", root, framework[i]);
        size_t size = 0;
        u8 *const at = mg_flag("art-no-app-image") || mg_flag("art-no-framework-image") ? NULL : image_place((int)i, image, &size);
        free(image);
        ahead_list(&g_ahead[1 + i], mg_sprintf("%s/framework/oat/arm/%s.odex", root, framework[i]), at,
                   mg_sprintf("dalvik-ElfFile reservation for /system/megler-art/oat/arm/%s.odex", framework[i]));
    }
    t = mg_thread_start(ahead_main, NULL, 64 * 1024, "ART's code");
    if (t) mg_thread_detach(t);
#else
    (void)root;
#endif
}

/*
 * An app's own image -- what ART's app image is: the classes its compile made ready, 18.5 MB of Play Store's -- and the app's code, each where the image was made for them to
 * be. The image's compile was told its place (artvm/mg_artvm.c, APP_IMAGE_AT), its header says it and the code's, and both are held from before ART starts. ART asks for its
 * image there, and is shown the file (mg_file_map_own), of which it reads what it uses; and a reservation for the code's file, which it names, is given there. Anywhere else
 * ART has every address in the image to write anew as it opens it: the place it was made for otherwise lies in what is the Java heap's here, so all of it was read in,
 * 0.65 s before Play Store's first frame on the BlackBerry Leap, and all its pages written.
 */
#if MG_RESERVATION_PARTS
static bool image_and_code_place(int which, int ahead, const char *host_code, const char *code, const char *whose)
{
    char *image = mg_sprintf("%.*s.art", (int)(strrchr(host_code, '.') - host_code), host_code);
    ahead_file *const a = &g_ahead[ahead];
    size_t size = 0;
    u8 *const at = a->state == AHEAD_NONE ? image_place(which, image, &size) : NULL;
    free(image);
    if (!at) return false;
    memset(a, 0, sizeof(*a));
    a->size = MG_ALIGN_UP(size, (size_t)65536);
    a->at = held_or_reserved(at, a->size);
    if (a->at) {
        a->name = mg_sprintf("dalvik-ElfFile reservation for %s", code);
        a->state = AHEAD_PLACE;
        g_aheads++;
    }
    mg_info("art: %s image, %u KB, %s at the place it was made for (%p), and its code, %u KB, %s at %p", whose, (unsigned)(g_art_image[which].size >> 10),
            g_art_image[which].at ? "to be" : "not to be had", (void *)g_art_image[which].at, (unsigned)(a->size >> 10), a->at ? "to be" : "not to be had", (void *)at);
    return g_art_image[which].at != NULL;
}
#endif

void mg_mmap_art_app(const char *host_code, const char *code)
{
#if MG_RESERVATION_PARTS
    image_and_code_place(IMAGE_APP, AHEAD_APP, host_code, code, "the app's");
#else
    (void)host_code;
    (void)code;
#endif
}

/*
 * The same of Google Play services' code in every app and the image beside it. They are opened when the app first comes to them, so what is held here is held until then. False
 * where the image cannot be where it was made for: anywhere else it is better not opened at all. (Where nothing is held, ART asks for the place itself.)
 */
bool mg_mmap_art_gms(const char *host_code, const char *code)
{
#if MG_RESERVATION_PARTS
    const bool there = image_and_code_place(IMAGE_GMS, AHEAD_GMS, host_code, code, "Google Play services'");
    gms_hold_give();
    return there;
#else
    (void)host_code;
    (void)code;
    return true;
#endif
}

/* What of those addresses ART has not asked for, the app's code opened: anyone's again. */
void mg_mmap_art_app_opened(void)
{
#if MG_RESERVATION_PARTS
    ahead_file *const a = &g_ahead[AHEAD_APP];
    u8 *const image = g_art_image[IMAGE_APP].at;
    g_art_image[IMAGE_APP].at = NULL;
    if (image) mg_mem_release(image, g_art_image[IMAGE_APP].size);
    if (mg_atomic_cas(&a->state, AHEAD_PLACE, AHEAD_NONE) == AHEAD_PLACE) {
        if (a->at) mg_mem_release(a->at, a->size);
        a->at = NULL;
        mg_atomic_add(&g_aheads, -1);
    }
    if (image) mg_info("art: the app's image was not asked for where it was made to be");
#endif
}

/* The one of them a reservation asked for is for: at the boot image's address, all of its code in it; or by its name. */
static ahead_file *ahead_for(const u8 *addr, size_t size, int fd)
{
    char *name = NULL;
    ahead_file *found = NULL;
    int i;
    for (i = 0; i < AHEAD_FILES && !found; i++) {
        ahead_file *a = &g_ahead[i];
        if (a->state == AHEAD_NONE || (a->state == AHEAD_PLACE && !a->at)) continue;
        if (!a->name) {
            if (addr && addr <= a->lo && addr + size >= a->hi) found = a;
        } else if (!addr && a->at && MG_ALIGN_UP(size, (size_t)65536) == a->size && (name || (fd >= 0 && (name = mg_fd_shm_name(fd)) != NULL)) && !strcmp(name, a->name)) {
            found = a;
        }
    }
    free(name);
    return found;
}

/* The addresses [addr, addr + size), that code in them, the caller's: those of them held given to it as they are, the others reserved. NULL, all given back, where one could not be. */
static u8 *ahead_adopt(u8 *addr, size_t size)
{
    u8 *const end = addr + size;
    u8 *at = addr;
    bool ok = true;
    mg_lock_acquire(&g_region_lock);
    while (at < end) {
        const bool inside = at >= g_art_hold_base && at < g_art_hold_base + (size_t)ART_HOLD_PIECES * ART_HOLD_PIECE;
        const size_t i = inside ? (size_t)(at - g_art_hold_base) / ART_HOLD_PIECE : 0;
        u8 *const piece = g_art_hold_base + i * ART_HOLD_PIECE, *const next = !inside ? (at < g_art_hold_base ? g_art_hold_base : end) : piece + ART_HOLD_PIECE;
        u8 *const to = next < end ? next : end;
        if (inside && g_art_hold[i]) {
            if (piece < at) mg_mem_release(piece, (size_t)(at - piece));
            if (next > to) mg_mem_release(to, (size_t)(next - to));
            g_art_hold[i] = NULL;
            g_art_hold_left--;
        } else if (mg_mem_reserve_at(at, (size_t)(to - at)) != at) {
            ok = false;
            break;
        }
        at = to;
    }
    mg_lock_release(&g_region_lock);
    if (ok) return addr;
    /* (Taken by another: what was had of it goes, and its pieces as for any mapping there.) */
    ahead_settle(addr, size, true);
    if (at > addr) mg_mem_release(addr, (size_t)(at - addr));
    return NULL;
}

static ahead_file *ahead_is(const u8 *p, size_t len, int prot, u64 offset)
{
    int i;
    for (i = 0; g_aheads && i < AHEAD_FILES; i++) {
        ahead_file *a = &g_ahead[i];
        if (a->state != AHEAD_NONE && p == a->lo && offset == a->offset && MG_ALIGN_UP(len, (size_t)MG_PAGE) == (size_t)(a->hi - a->lo) &&
            (prot & 7) == (G_PROT_READ | G_PROT_EXEC)) return a;
    }
    return NULL;
}

/* Whether what is to be mapped at `p`, over memory of the app's, is that code, there already: waited for where it is just being copied. */
static bool ahead_there(const u8 *p, size_t len, int prot, int flags, int fd, u64 offset)
{
    ahead_file *a = ahead_is(p, len, prot, offset);
    char *path, *host;
    const u64 began = mg_time_monotonic_ns();
    u32 ino = 0;
    bool same, there;
    if (!a || (flags & (G_MAP_SHARED | G_MAP_ANONYMOUS)) || !(path = mg_fd_file_path(fd, &ino))) return false;
    host = mg_fs_host_path(path);
    same = host && !strcmp(host, a->host);
    if (!same) mg_info("mmap: ART's code at %p, copied ahead of %s, is mapped of %s: read again", (void *)p, a->host, host ? host : path);
    free(path);
    free(host);
    ahead_settle(p, 1, false);
    there = mg_atomic_xchg(&a->state, AHEAD_NONE) == AHEAD_THERE;
    if (there) mg_atomic_add(&g_aheads, -1);
    if (same && there)
        mg_info("mmap: %u KB of ART's code, of %s, %s %p ahead of it (%u ms waited for)", (unsigned)(len >> 10), strrchr(a->host, '/') + 1,
                a->shown ? "shown from its file at" : "copied to", (void *)p, (unsigned)((mg_time_monotonic_ns() - began) / 1000000u));
    return same && there;
}

static void art_hold_give(const u8 *addr, size_t len)
{
    size_t i, first, last;
    if (!g_art_hold_left || !addr || addr + len <= g_art_hold_base ||
        addr >= g_art_hold_base + (size_t)ART_HOLD_PIECES * ART_HOLD_PIECE) return;
    first = addr > g_art_hold_base ? (size_t)(addr - g_art_hold_base) / ART_HOLD_PIECE : 0;
    last = (size_t)(addr + len - 1 - g_art_hold_base) / ART_HOLD_PIECE;
    if (last >= ART_HOLD_PIECES) last = ART_HOLD_PIECES - 1;
    mg_lock_acquire(&g_region_lock);
    for (i = first; i <= last; i++) {
        size_t n = 1;
        if (!g_art_hold[i]) continue;
        while (MG_RESERVATION_PARTS && i + n <= last && g_art_hold[i + n]) n++;
        mg_mem_release(g_art_hold[i], n * ART_HOLD_PIECE);
        for (; n > 0; n--, i++) {
            g_art_hold[i] = NULL;
            g_art_hold_left--;
        }
        i--;
    }
    mg_lock_release(&g_region_lock);
}

/*
 * Private mappings of a file that is not written through them -- ART's compiled code and its data, an app's oat file's
 * segments (ElfOatFile: its rodata read-only, its text read and run), the boot image's oat -- filled as they are touched,
 * not read in whole when they are mapped: each was read here page by page at every start, the Play Store's 187 MB of
 * compiled code with it, and every page of it committed whether the app ran it or not. The pages are left uncommitted;
 * the fault at a page's first touch reads it from the file (FILL_CHUNK at a time, the pages around it that are not in yet)
 * and gives it the mapping's access (lazy_fill, first in fix_fault). mprotect, madvise and mremap of such pages fill them
 * first and leave them to the layer as before (lazy_settle); munmap forgets them (lazy_forget).
 *
 * Off unless the flag lazy-maps is there. On the HP Elite x3 (0.1.0.933) it cost more than it saved and broke ART:
 * TikTok Lite's first frame came at 4.73 s with it and 2.92 s without (one start each), and one start ended in ART's
 * "Check failed: dex_pc < accessor.InsnsSizeInCodeUnits() (dex_pc=4294967295)" -- a stack map read as the pages it was in
 * were being filled. From the commit of a page until its bytes are copied in, every other thread sees it without a fault
 * of its own: the filler cannot make the bytes appear at once, where Windows 10 Mobile has no placeholders to map a
 * filled view into the middle of a reservation (ld/mg_ld_text.c fills a section through another view instead, which only
 * a library's own placement allows). Under qemu the threads never met there.
 */
#define LAZY_MIN ((size_t)256 << 10)
#define FILL_CHUNK ((size_t)64 << 10)

typedef struct lazy_map {
    u8 *start;
    size_t len;                 /* page-aligned */
    u64 file_off;               /* of `start` */
    u64 file_size;              /* the file's size when mapped: past it, zero */
    mg_file *file;              /* a host handle of its own, read in the fault handler */
    int prot;                   /* what a page filled gets: MG_PROT_R or MG_PROT_RX */
    u8 *filled;                 /* a bit a page */
    size_t nfilled;
    struct lazy_map *next;
} lazy_map;

static lazy_map *g_lazy;
static mg_lock g_lazy_lock = MG_LOCK_INIT;
static volatile i32 g_lazy_on = -1;
static volatile i32 g_lazy_fills;

static bool lazy_bit(const lazy_map *m, size_t i) { return (m->filled[i >> 3] >> (i & 7)) & 1; }
static void lazy_set(lazy_map *m, size_t i)
{
    if (!lazy_bit(m, i)) {
        m->filled[i >> 3] |= (u8)(1u << (i & 7));
        m->nfilled++;
    }
}

/*
 * Whether a mapping of `fd` with `prot` may be filled as touched: the host path of its file (malloc'd), or NULL. A private
 * one not written; and a shared one with MAP_FIXED, read-only, of ART's compiled files alone (a vdex: ART maps it shared
 * over the place its oat file keeps for it), which nothing writes while it is mapped -- not a database's file another
 * mapping writes, which a shared mapping here is kept in step with (fixed_file_join).
 */
static char *lazy_wanted(int fd, size_t len, int prot, int flags, u64 offset)
{
    char *guest, *host;
    mg_stat st;
    if (len < LAZY_MIN || (flags & G_MAP_ANONYMOUS) || (prot & G_PROT_WRITE) || !(prot & G_PROT_READ)) return NULL;
    if ((flags & G_MAP_SHARED) && !(flags & G_MAP_FIXED)) return NULL;
    if (offset & (MG_PAGE - 1)) return NULL;
    if (g_lazy_on < 0) g_lazy_on = mg_flag("lazy-maps") ? 1 : 0;
    if (!g_lazy_on || mg_fd_shm_prot(fd) >= 0) return NULL;
    if (!(guest = mg_fd_file_path(fd, NULL))) return NULL;
    if ((flags & G_MAP_SHARED) && (strlen(guest) < 5 || strcmp(guest + strlen(guest) - 5, ".vdex"))) {
        free(guest);
        return NULL;
    }
    host = mg_fs_host_path(guest);
    free(guest);
    if (host && mg_path_stat(host, &st, NULL) && !st.is_dir && st.size > offset) return host;
    free(host);
    return NULL;
}

/* [p, p + size) of a private file mapping filled as touched: its pages uncommitted until then. */
static void lazy_add(u8 *p, size_t size, mg_file *f, u64 offset, u64 file_size, int prot)
{
    lazy_map *m = (lazy_map *)mg_alloc(sizeof(*m));
    m->start = p;
    m->len = size;
    m->file_off = offset;
    m->file_size = file_size;
    m->file = f;
    m->prot = (prot & G_PROT_EXEC) ? MG_PROT_RX : MG_PROT_R;
    m->filled = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
    mg_lock_acquire(&g_lazy_lock);
    m->next = g_lazy;
    g_lazy = m;
    mg_lock_release(&g_lazy_lock);
    if (mg_atomic_add(&g_lazy_maps, 1) == 1)
        mg_info("mmap: a private mapping of a file not written through it is filled as it is touched (%u KB at %p), not read in whole "
                "(the flag lazy-maps)", (unsigned)(size >> 10), (void *)p);
}

/*
 * Pages [first, last) of `m` that are not in yet read from the file and given its access. Under g_lazy_lock. The bytes
 * are read into a buffer first and copied in once they are all there: from the commit on, another thread sees the pages
 * without a fault of its own, and read in place it read zeros where the read had not come yet -- dex2oat's threads,
 * reading the boot image's oat beside each other, ended on what they read so (under qemu).
 */
static u8 g_lazy_buf[FILL_CHUNK];

static bool lazy_fill_pages(lazy_map *m, size_t first, size_t last)
{
    size_t i = first;
    while (i < last) {
        size_t j, n, want, got = 0;
        u8 *at;
        u64 from;
        if (lazy_bit(m, i)) {
            i++;
            continue;
        }
        for (j = i; j < last && !lazy_bit(m, j) && (j - i) * MG_PAGE < FILL_CHUNK; j++) {}
        at = m->start + i * MG_PAGE;
        n = (j - i) * MG_PAGE;
        from = m->file_off + (u64)i * MG_PAGE;
        want = from >= m->file_size ? 0 : (size_t)(m->file_size - from < n ? m->file_size - from : n);
        while (got < want) {
            int err = 0;
            i64 r = mg_file_pread(m->file, g_lazy_buf + got, want - got, from + got, &err);
            if (r <= 0) break;
            got += (size_t)r;
        }
        if (got < n) memset(g_lazy_buf + got, 0, n - got);
        if (!mg_mem_commit(at, n, MG_PROT_RW)) return false;
        memcpy(at, g_lazy_buf, n);
        if (!mg_mem_protect(at, n, m->prot)) return false;
        if (m->prot == MG_PROT_RX) mg_icache_flush(at, n);
        for (; i < j; i++) lazy_set(m, i);
        mg_atomic_add(&g_lazy_fills, 1);
    }
    return true;
}

/*
 * A thread that faults on a page another thread filled meanwhile (they fill under one lock: the second waits, then finds
 * it in) goes on and tries again; one that faults on and on at the same filled page is no such race -- its access is one
 * the page does not allow -- and the fault is not this layer's.
 */
static volatile mg_addr g_lazy_tries[MG_PAGE_TRY_SLOTS];

/*
 * Around a fork (bionic/mg_proc.c): each such mapping's file handed down to the copy (`on`) or no longer, so that a page of
 * it not in yet is filled there from its file as here.
 */
void mg_mmap_fork_inherit(bool on)
{
    lazy_map *m;
    mg_lock_acquire(&g_lazy_lock);
    for (m = g_lazy; m; m = m->next)
        if (m->file) mg_file_set_inherit(m->file, on);
    mg_lock_release(&g_lazy_lock);
}

/* A fault at a page of such a mapping not in yet: it and the pages around it filled (fix_fault). */
static bool lazy_fill(mg_addr address, bool write)
{
    lazy_map *m;
    bool done = false, raced = false;
    if (!g_lazy) return false;
    mg_lock_acquire(&g_lazy_lock);
    for (m = g_lazy; m; m = m->next) {
        if (address >= (mg_addr)m->start && address < (mg_addr)m->start + m->len) {
            size_t pi = (size_t)(address - (mg_addr)m->start) / MG_PAGE, per = FILL_CHUNK / MG_PAGE;
            size_t first = pi / per * per, last = first + per;
            if (last > m->len / MG_PAGE) last = m->len / MG_PAGE;
            if (!lazy_bit(m, pi)) done = lazy_fill_pages(m, first, last);
            else raced = !write;
            break;
        }
    }
    mg_lock_release(&g_lazy_lock);
    if (raced) return mg_page_try_again(g_lazy_tries, mg_thread_self_id(), MG_ALIGN_DOWN(address, (mg_addr)MG_PAGE));
    return done;
}

/* Every page of [p, p + size) of such mappings filled, and left to the layer from then on (mprotect, madvise, mremap). */
static void lazy_settle(const void *p, size_t size)
{
    lazy_map *m;
    if (!g_lazy || !size) return;
    mg_lock_acquire(&g_lazy_lock);
    for (m = g_lazy; m; m = m->next) {
        u8 *lo = (u8 *)p > m->start ? (u8 *)p : m->start, *hi = (u8 *)p + size < m->start + m->len ? (u8 *)p + size : m->start + m->len;
        if (lo < hi) lazy_fill_pages(m, (size_t)(lo - m->start) / MG_PAGE, (size_t)(hi - m->start + MG_PAGE - 1) / MG_PAGE);
    }
    mg_lock_release(&g_lazy_lock);
}

/* [p, p + size) unmapped: its pages filled as touched no longer; a mapping wholly gone is dropped, its file closed. */
static void lazy_forget(const void *p, size_t size)
{
    lazy_map **link, *m, *gone = NULL;
    if (!g_lazy || !size) return;
    mg_lock_acquire(&g_lazy_lock);
    for (link = &g_lazy; (m = *link) != NULL;) {
        u8 *lo = (u8 *)p > m->start ? (u8 *)p : m->start, *hi = (u8 *)p + size < m->start + m->len ? (u8 *)p + size : m->start + m->len;
        if (lo < hi) {
            size_t i, first = (size_t)(lo - m->start) / MG_PAGE, last = (size_t)(hi - m->start + MG_PAGE - 1) / MG_PAGE;
            for (i = first; i < last; i++) lazy_set(m, i);
            if (m->nfilled >= m->len / MG_PAGE && lo == m->start && hi == m->start + m->len) {
                *link = m->next;
                m->next = gone;
                gone = m;
                continue;
            }
        }
        link = &m->next;
    }
    mg_lock_release(&g_lazy_lock);
    while (gone) {
        m = gone;
        gone = m->next;
        mg_file_close(m->file);
        free(m->filled);
        free(m);
    }
}

/*
 * Oat views: ART's compiled code mapped as views of its files, not as copies. ART loads an oat file -- the boot image's,
 * the framework's odex, the WebView's, each app's -- as its ElfFile does (ElfFileImpl::Load): a reservation of no access
 * for all its loadable segments (an ashmem region, "dalvik-ElfFile reservation for <file>"), then each segment mapped over
 * it at its place, MAP_PRIVATE | MAP_FIXED from its offset in the file -- .rodata read-only, .text read and run --, the
 * .bss anonymous, the vdex shared into the .dex section, the dynamic sections last. Each was a copy here, read in whole at
 * every start and the process's own whether ART ran it or not: the Play Store's oat, loaded three times (37 MB each), the
 * boot image's (20 MB of code and data), the framework's (6 MB) -- 186 MB of copies of files in all as it signed in to
 * Google on the HP Elite x3 (0.1.0.957), when Windows ended it out of sight at 1045 MB. On Android those pages are the
 * file's, clean and shared, charged to no one.
 *
 * So at the first segment (offset 0, at the base of a reservation nothing has been mapped over yet) the segments that lie
 * in the file as they lie in memory -- from the first, each where its offset says and right after the one before, wholly
 * in the file (no .bss of its own), none writable -- become one view of the file (oat_extent), to the last granule
 * boundary they reach (64 KB on Windows, where a view's last 64 KB can hold nothing else). Windows 10 Mobile has no
 * placeholders: the reservation is given back, the view mapped in its place at once (mg_section_map_private), and what
 * follows the view reserved again at once, a region of its own (oat_swap); a part another thread took meanwhile is said,
 * not lost unseen. The view may be read and run (the file opened to be run, mg_section_of_file) or, where the file may not
 * be run, read alone, and then only up to its first segment to be run; Windows charges nothing for either. Its pages have
 * no access until a segment is mapped over them: the later segments of the same file at their offsets only give them their
 * access (oat_fixed), and what of a segment lies past the view is a copy as before, in the rest of the reservation. A page
 * made writable is the file's until written, then a copy of its own (the host's copy views, PAGE_WRITECOPY); anything else
 * mapped over the view makes all of it a copy again first (oat_demote). munmap, madvise and msync leave the file as they
 * leave any view; mprotect over the view and what lies next to it is done a region at a time; /proc/self/maps says each
 * run of the pages a segment was mapped over by its access (region.prots), and the census the view by its file's name.
 *
 * Left copies: the vdex, which ART maps (MAP_SHARED | MAP_FIXED, read-only) over the oat's .dex section, whose place is a
 * page's boundary (0x66c000 in the framework's odex, 0x51548000 in the boot image's), where a view shows a file's offset 0
 * only at a granule's: 10 MB for the boot image's, 7 for the framework's, little for an app whose DEX stays in its APK. And
 * a segment's part past the view's last granule, under 64 KB a file. ART writes none of these pages (-Xnorelocate; its .bss
 * is anonymous). The flag oat-copies: copies, as before.
 */
#define OAT_MIN ((size_t)256 << 10)
#define OAT_WRITABLE 0x80

static volatile i32 g_oat_on = -1, g_oat_any, g_oat_count, g_oat_said, g_oat_demoted;
static u64 g_oat_bytes;              /* the views' bytes now, under g_region_lock */
static u32 g_oat_made;               /* views made so far, under g_region_lock */

void mg_mmap_set_oat_views(int on) { g_oat_on = on < 0 ? -1 : on ? 1 : 0; }
void mg_mmap_set_oat_any(int on) { g_oat_any = on ? 1 : 0; }

void mg_mmap_oat_views(u32 *count, u64 *bytes, u32 *made)
{
    mg_lock_acquire(&g_region_lock);
    if (count) *count = (u32)g_oat_count;
    if (bytes) *bytes = g_oat_bytes;
    if (made) *made = g_oat_made;
    mg_lock_release(&g_region_lock);
}

static bool oat_on(void)
{
    if (g_oat_on < 0) {
        g_oat_on = mg_flag("oat-copies") ? 0 : 1;
        if (mg_flag("check-regions")) mg_mmap_check_regions(true);
    }
    return g_oat_on > 0;
}

static void *g_mmap_common(void *addr, size_t len, int prot, int flags, int fd, u64 offset, mg_addr caller);
static u8 *bits_from(const u8 *bits, size_t from, size_t count, u32 *set);

static u64 oat_le64(const u8 *p) { return (u64)oat_le32(p) | (u64)oat_le32(p + 4) << 32; }

/*
 * How much of the ELF file `fd` (`file_size` bytes) one view from its start shows as its loader maps it: its loadable
 * segments from the first (at offset 0), as long as each lies where its offset says -- its address less the first's equal
 * to its offset, right after the one before --, all of it in the file (no .bss of its own) and none of it writable. In
 * bytes, down to the views' granule; 0 where the file is no such ELF file. *exec: some of that is to be run; *plain: where
 * the first such segment begins (all of it where none is).
 */
static size_t oat_extent(int fd, u64 file_size, bool *exec, size_t *plain)
{
    u8 head[64], ph[64 * 56];
    u64 phoff, first = 0, end = 0;
    u32 entsize, count, i;
    bool elf64, any = false;
    *exec = false;
    *plain = 0;
    if (file_size < sizeof(head) || mg_fd_pread(fd, head, sizeof(head), 0) != (i32)sizeof(head) || memcmp(head, "\177ELF", 4) || head[5] != 1 ||
        (head[4] != 1 && head[4] != 2))
        return 0;
    elf64 = head[4] == 2;
    phoff = elf64 ? oat_le64(head + 32) : oat_le32(head + 28);
    entsize = oat_le16(head + (elf64 ? 54 : 42));
    count = oat_le16(head + (elf64 ? 56 : 44));
    if (entsize != (elf64 ? 56u : 32u) || !count || count > 64 || phoff + (u64)entsize * count > file_size ||
        mg_fd_pread(fd, ph, entsize * count, phoff) != (i32)(entsize * count))
        return 0;
    for (i = 0; i < count; i++) {
        const u8 *h = ph + (size_t)i * entsize;
        const u32 flags = oat_le32(h + (elf64 ? 4 : 24));
        const u64 offset = elf64 ? oat_le64(h + 8) : oat_le32(h + 4), vaddr = elf64 ? oat_le64(h + 16) : oat_le32(h + 8);
        const u64 filesz = elf64 ? oat_le64(h + 32) : oat_le32(h + 16), memsz = elf64 ? oat_le64(h + 40) : oat_le32(h + 20);
        if (oat_le32(h) != 1) continue;          /* PT_LOAD */
        if (!any) {
            if (offset || (vaddr & (MG_PAGE - 1))) return 0;
            first = vaddr;
            any = true;
        }
        /* (PF_X 1, PF_W 2, PF_R 4.) */
        if (vaddr < first || vaddr - first != MG_ALIGN_UP(end, (u64)MG_PAGE) || offset != vaddr - first || filesz != memsz || !filesz ||
            (flags & 2) || !(flags & 4) || offset + filesz > file_size)
            break;
        if ((flags & 1) && !*exec) {
            *exec = true;
            *plain = (size_t)offset;
        }
        end = offset + filesz;
    }
    if (!*exec) *plain = (size_t)end;
    return (size_t)MG_ALIGN_DOWN(end, (u64)MG_VIEW_GRANULE);
}

/* The access the app gave pages [offset, offset + size) of an oat view, for /proc/self/maps (OAT_WRITABLE kept once given). */
static void oat_prots(region *r, size_t offset, size_t size, int prot)
{
    size_t page = offset / MG_PAGE, end = (offset + size) / MG_PAGE;
    if (end > r->size / MG_PAGE) end = r->size / MG_PAGE;
    for (; page < end; page++)
        r->prots[page] = (u8)((prot & 7) | (r->prots[page] & OAT_WRITABLE) | ((prot & G_PROT_WRITE) ? OAT_WRITABLE : 0));
}

/* Whether region `r` is a reservation of the app's that nothing was mapped over yet, all of it no-access: an oat file's to be. */
static bool oat_fresh(const region *r)
{
    size_t page, pages = r->size / MG_PAGE;
    if (r->view || r->file || r->cow || r->wx || r->pieced || r->oat || r->gone_pages || r->zero || !r->noaccess) return false;
    for (page = 0; page < pages; page++)
        if (live_has(r, page) && !noaccess_has(r, page)) return false;
    return true;
}

/* A region's record let go of, the addresses left as they are (region_drop) or already given back. */
static void region_free(region *r)
{
    free(r->live);
    free(r->gone);
    free(r->noaccess);
    free(r->zero);
    free(r->prots);
    free(r->path);
    free(r->shm_name);
    free(r->sums);
    free(r);
}

/* Region `r` out of the list, and of the addresses'. Under the lock. */
static void region_unlink(region *r)
{
    *r->link = r->next;
    if (r->next) r->next->link = r->link;
    by_base_drop(r);
}

/* Region `r` out of the list and let go of, its addresses not the app's any more. Under the lock. */
static void region_drop(region *r)
{
    region_unlink(r);
    if (r->file) with_file_drop(r);
    viewed_drop(r);
    region_free(r);
}

/*
 * Region `r` (one reservation of the host's, not pieced, no view, no file) split at `at` bytes from its base, a multiple of
 * the views' granule: what follows is a region of its own, linked and returned, and `r` ends there. Under the lock.
 */
static region *region_split(region *r, size_t at)
{
    const size_t pages = (r->size - at) / MG_PAGE, from = at / MG_PAGE;
    region *t = (region *)mg_alloc(sizeof(*t));
    u32 count = 0;
    *t = *r;
    t->base = r->base + at;
    t->size = r->size - at;
    t->live = bits_from(r->live, from, pages, &t->live_pages);
    t->gone = bits_from(r->gone, from, pages, &count);
    t->gone_pages = count;
    t->noaccess = bits_from(r->noaccess, from, pages, NULL);
    t->zero = bits_from(r->zero, from, pages, &count);
    t->zero_pages = count;
    t->prots = NULL;
    t->path = r->path ? mg_strdup(r->path) : NULL;
    t->shm_name = r->shm_name ? mg_strdup(r->shm_name) : NULL;
    t->path_offset = r->path_offset + at;
    r->live_pages -= t->live_pages;
    r->gone_pages -= t->gone_pages;
    r->zero_pages -= t->zero_pages;
    r->size = at;
    region_link(t);
    return t;
}

/*
 * The reservation of region `r` (oat_fresh) made the view of `s`'s first `view` bytes at its base, and the rest of it a
 * reservation still, a region of its own: 1 when so (mg_section_map_over: on Windows the reservation given back and the two
 * made at once in its place, Windows 10 Mobile having no placeholders). 0 where the view could not be made there, the
 * reservation as it was (the mapping a copy, as before); -1 where some of the addresses could not be had again: what could
 * stays the app's (no-access, as it was), and *lost says what could not, which is not the app's any more. Under the lock.
 */
static int oat_swap(region *r, mg_section *s, size_t view, size_t *lost)
{
    const size_t size = r->size;
    bool head = true, tail = true;
    const int made = mg_section_map_over(s, 0, view, r->base, size, &head, &tail);
    region *t;
    *lost = 0;
    if (made >= 0) {
        if (made > 0 && view < size) region_split(r, view);
        return made;
    }
    t = view < size ? region_split(r, view) : NULL;
    *lost = (head ? 0 : view) + (tail ? 0 : size - view);
    if (t && !tail) region_drop(t);
    if (!head) region_drop(r);
    return -1;
}

/*
 * An oat view made a copy again in place (oat_fixed: something else mapped over it): its bytes -- the file's, and the pages
 * written since -- copied aside, the view unmapped, its addresses reserved again at once and committed, the bytes put back
 * with each page's access. True when done or not needed; false (errno set) where no memory was had for the copy (the view
 * stays) or another thread took the addresses meanwhile (they are not the app's any more, and said).
 */
static bool oat_demote(region *r, u32 serial)
{
    u8 *copy, *base;
    size_t size, pages, page, next;
    char was[160];
    mg_lock_acquire(&g_region_lock);
    r = region_still(r, serial);
    if (!r || !r->oat) {
        mg_lock_release(&g_region_lock);
        return true;
    }
    base = r->base;
    size = r->size;
    pages = size / MG_PAGE;
    snprintf(was, sizeof(was), "%s", r->path ? r->path : "?");
    copy = (u8 *)mg_mem_alloc(size);
    if (!copy) {
        mg_lock_release(&g_region_lock);
        mg_set_errno(GE_NOMEM);
        return false;
    }
    /* (Every page read, the no-access ones too: what the app wrote there is its own when it gives them access again.) */
    mg_mem_protect(base, size, MG_PROT_R);
    memcpy(copy, base, size);
    r->view = NULL;
    r->view_size = 0;
    r->oat = false;
    mg_atomic_add(&g_oat_count, -1);
    g_oat_bytes -= size;
    if (mg_section_unmap_reserve(base, size) != base || !mg_mem_commit(base, size, MG_PROT_RW)) {
        region_drop(r);
        mg_lock_release(&g_region_lock);
        mg_mem_release(copy, size);
        mg_warn("mmap: the view of %s at %p (%u KB), made a copy again for another mapping over it, lost its addresses to another allocation "
                "meanwhile", was, (void *)base, (unsigned)(size >> 10));
        mg_set_errno(GE_NOMEM);
        return false;
    }
    memcpy(base, copy, size);
    for (page = 0; page < pages; page = next) {
        const int p = !live_has(r, page) || noaccess_has(r, page) ? 0 : r->prots[page] & 7;
        for (next = page + 1; next < pages && (!live_has(r, next) || noaccess_has(r, next) ? 0 : r->prots[next] & 7) == p; next++) {}
        if (host_prot(p) != MG_PROT_RW) mg_mem_protect(base + page * MG_PAGE, (next - page) * MG_PAGE, host_prot(p));
        if (p & G_PROT_EXEC) mg_icache_flush(base + page * MG_PAGE, (next - page) * MG_PAGE);
    }
    free(r->prots);
    r->prots = NULL;
    mg_lock_release(&g_region_lock);
    mg_mem_release(copy, size);
    if (mg_atomic_add(&g_oat_demoted, 1) <= 4)
        mg_info("mmap: the view of %s at %p (%u KB) made a copy again: something else was mapped over it", was, (void *)base, (unsigned)(size >> 10));
    return true;
}

/*
 * A mapping with MAP_FIXED, which may be the oat views' (above): a private one of a file (`file`: not shared memory) may be
 * a view's first segment or a later one; anything else over a view makes it a copy first. Its address when it was mapped
 * here, G_MAP_FAILED (errno set) when it failed, NULL where it goes on as before.
 */
static void *oat_fixed(u8 *addr, size_t size, size_t len, int prot, int flags, int fd, u64 offset, bool file, mg_addr caller)
{
    region *r;
    char *path = NULL, *host;
    u32 ino = 0, serial;
    size_t off, n = 0, view, plain = 0, i, lost = 0;
    bool first, same, exec = false, refused = false;
    mg_section *s = NULL;
    mg_stat st;
    int made;
    /* (Whether it may be a first segment: asked before the mappings' lock, as the flag may be read for it.) */
    const bool may_start = file && !offset && !((mg_addr)addr & (MG_VIEW_GRANULE - 1)) && (prot & G_PROT_READ) && !(prot & G_PROT_WRITE) && oat_on();
    /* (Nothing to look for: no view yet, and not a first segment.) */
    if (!g_oat_count && !may_start) return NULL;
    /* (The file's name and number before the mappings' lock: the descriptors' lock is never taken under it.) */
    if (file && !(path = mg_fd_file_path(fd, &ino)) && !g_oat_count) return NULL;
    mg_lock_acquire(&g_region_lock);
    r = region_of(addr);
    if (r && r->oat) {
        off = (size_t)(addr - r->base);
        n = size < r->size - off ? size : r->size - off;
        same = path && !(prot & G_PROT_WRITE) && r->path_ino == ino && !strcmp(r->path, path) && r->path_offset + off == offset;
        for (i = off / MG_PAGE; same && i < (off + n) / MG_PAGE; i++)
            if (r->prots[i] & OAT_WRITABLE) same = false;
        /* (Its access had for the view's pages: not to be run where the file could not be opened to be run.) */
        if (same && mg_mem_protect(addr, n, host_prot(prot))) {
            /* A later segment of the view's file at its offset: its pages given its access, nothing read. */
            region_mark(r, off, n, true);
            noaccess_mark(r, off, n, !(prot & 7));
            oat_prots(r, off, n, prot);
            mem_note('A', addr, n);
            if (prot & G_PROT_EXEC) mg_icache_flush(addr, n);
            mg_lock_release(&g_region_lock);
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, %u KB of it its file's view", (void *)addr, (unsigned)len, prot, (unsigned)flags,
                     fd, (void *)addr, (unsigned)(n >> 10));
            free(path);
            /* (What of it lies past the view: a copy, in the rest of the reservation.) */
            if (n < size && g_mmap_common(addr + n, len - n, prot, flags, fd, offset + n, caller) == G_MAP_FAILED) return G_MAP_FAILED;
            return addr;
        }
        /* Anything else over the view: all of it a copy again first, then mapped over as any copy. */
        serial = r->serial;
        mg_lock_release(&g_region_lock);
        free(path);
        return oat_demote(r, serial) ? NULL : G_MAP_FAILED;
    }
    first = may_start && path && r && addr == r->base && (g_oat_any || (r->maker && mg_ld_lib_is_runtime(r->maker))) && oat_fresh(r);
    serial = r ? r->serial : 0;
    mg_lock_release(&g_region_lock);
    if (!first) {
        free(path);
        return NULL;
    }
    /* The first segment: the file's view, as far as its segments lie in it as in memory (oat_extent), made before the lock. */
    host = mg_fs_host_path(path);
    st.size = 0;
    view = host && mg_path_stat(host, &st, NULL) && !st.is_dir ? oat_extent(fd, st.size, &exec, &plain) : 0;
    if (view >= OAT_MIN && exec && !(s = mg_section_of_file(host, true))) {
        /* (Not to be run from the file here: a view of what is only read. QNX runs no code out of an app's file.) */
        static volatile i32 said;
        if (!mg_atomic_xchg(&said, 1)) {
#if defined(__QNX__)
            mg_info("mmap: ART's code runs out of a copy in memory, its oat files' other parts are views (%s the first)", path);
#else
            mg_warn("mmap: ART's oat file %s could not be opened to be run here: its views are read-only, its .text a copy", path);
#endif
        }
        view = MG_ALIGN_DOWN(plain, (size_t)MG_VIEW_GRANULE);
        exec = false;
    }
    if (view >= OAT_MIN && !s) s = mg_section_of_file(host, false);
    free(host);
    if (!s || view < OAT_MIN) {
        /* (A big file of the runtime's that is no view after all: why, the first time.) */
        static volatile i32 said;
        if (st.size >= 2 * OAT_MIN && !mg_atomic_xchg(&said, 1))
            mg_warn("mmap: ART's file %s (%u KB) mapped as its ElfFile maps an oat file is a copy, not a view: %s (%u KB)", path,
                    (unsigned)(st.size >> 10), view < OAT_MIN ? "too little of it lies in it as in memory" : "the host could not open it for a view",
                    (unsigned)(view >> 10));
        mg_section_close(s);
        free(path);
        return NULL;
    }
    mg_lock_acquire(&g_region_lock);
    r = region_still(r, serial);
    made = r && oat_fresh(r) && view <= (size_t)r->live_pages * MG_PAGE ? oat_swap(r, s, view, &lost) : 0;
    if (made > 0) {
        n = size < view ? size : view;
        r->view = r->base;
        r->view_size = view;
        r->oat = true;
        r->prots = (u8 *)mg_alloc(view / MG_PAGE);
        r->anon = false;
        r->opened = true;
        free(r->path);
        r->path = path;
        path = NULL;
        r->path_ino = ino;
        r->path_offset = 0;
        r->path_prot = (u8)(prot & 7);
        r->path_shared = false;
        noaccess_mark(r, 0, n, false);
        oat_prots(r, 0, n, prot);
        mem_note('A', addr, n);
        refused = !mg_mem_protect(addr, n, host_prot(prot));
        if (prot & G_PROT_EXEC) mg_icache_flush(addr, n);
        mg_atomic_add(&g_oat_count, 1);
        g_oat_bytes += view;
        g_oat_made++;
    }
    mg_lock_release(&g_region_lock);
    mg_section_close(s);
    if (refused) mg_warn("mmap: an oat view at %p refused its first segment the access %d", (void *)addr, prot);
    if (made > 0 && !mg_atomic_xchg(&g_oat_said, 1))
        mg_info("mmap: ART's compiled code is mapped as views of its files, not copies, the first %u KB of %s at %p (%s; the flag oat-copies: copies)",
                (unsigned)(view >> 10), path ? path : "its file", (void *)addr, exec ? "read and run" : "read alone");
    free(path);
    if (made < 0) {
        mg_warn("mmap: another allocation took some of the addresses of ART's reservation at %p while its oat file's view was being made there: "
                "%u KB of them lost to the app, the oat file not loaded", (void *)addr, (unsigned)(lost >> 10));
        mg_set_errno(GE_NOMEM);
        return G_MAP_FAILED;
    }
    if (!made) return NULL;
    mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, its file's view of %u KB", (void *)addr, (unsigned)len, prot, (unsigned)flags, fd,
             (void *)addr, (unsigned)(view >> 10));
    /* (What of the first segment lies past the view, where the file's segments are small: a copy, in the rest of the reservation.) */
    if (n < size && g_mmap_common(addr + n, len - n, prot, flags, fd, offset + n, caller) == G_MAP_FAILED) return G_MAP_FAILED;
    return addr;
}

/* The first boundary inside [p, p + size) between an oat view and what lies next to it, or NULL: mprotect does each side in turn. */
static u8 *oat_cut(u8 *p, size_t size)
{
    region *r;
    u32 i;
    u8 *cut = NULL, *const end = p + size;
    mg_lock_acquire(&g_region_lock);
    /* (The one `p` lies in, and those that begin before the end: no other has a boundary there.) */
    i = bases_below(p, true);
    for (i -= i != 0; i < g_by_base_n && g_by_base[i].base < end; i++) {
        u8 *b;
        r = g_by_base[i].r;
        if (!r->oat) continue;
        b = r->base;
        if (b > p && b < end && (!cut || b < cut)) cut = b;
        b = r->base + r->size;
        if (b > p && b < end && (!cut || b < cut)) cut = b;
    }
    mg_lock_release(&g_region_lock);
    return cut;
}

/*
 * Shared memory never written (mg_fd_shm_zero) mapped privately, readable and writable, of ZERO_LAZY_MIN or more: its pages
 * left uncommitted and marked as madvise leaves the pages it gives back (gone_mark), committed zero as they are touched
 * (fix_fault, before_system_write), as Linux gives them. ART maps every space of its so -- an ashmem region mapped
 * MAP_PRIVATE -- and Linux commits none of it until touched: here each was committed whole as it was mapped. dex2oat's
 * main space (-Xmx512m) was 512 MB committed until RosAlloc gave it back a tenth of a second later (madvise of its whole
 * capacity), the 574 MB Windows counted in Spotify's compile (HP Elite x3, 0.1.0.952); and the spaces nothing gives back
 * stayed committed whole, touched or not: the live and mark bitmaps (capacity / 64 each: 8 MB for dex2oat's 512 MB, 4 MB
 * for an app's 256), the allocation and live stacks (8 MB each), the card table. The flag mmap-zero-committed: committed
 * at once, as before; and so where a page costs nothing before its first touch (mg_mem_touch_fills): there each 64 KB of
 * ART's heap opened by itself was a fault, a call of the system's under the mappings' lock, and one more piece for the
 * system to keep.
 */
#define ZERO_LAZY_MIN ((size_t)1 << 20)
static volatile i32 g_zero_lazy_on = -1;
static u64 g_zero_lazy_bytes;               /* mapped so, under g_region_lock: for the census */

static bool zero_lazy_wanted(int fd, size_t size)
{
    if (size < ZERO_LAZY_MIN) return false;
    if (g_zero_lazy_on < 0) g_zero_lazy_on = mg_mem_touch_fills() || mg_flag("mmap-zero-committed") ? 0 : 1;
    return g_zero_lazy_on && mg_fd_shm_zero(fd);
}

void mg_mmap_set_zero_lazy(int on) { g_zero_lazy_on = on < 0 ? -1 : on ? 1 : 0; }

void mg_mmap_zero_lazy(u64 *mapped, u64 *touched)
{
    mg_lock_acquire(&g_region_lock);
    if (mapped) *mapped = g_zero_lazy_bytes;
    if (touched) *touched = g_zero_touched;
    mg_lock_release(&g_region_lock);
}

/* The thread is making a block of malloc's that is committed as it is touched (touched_map): the same of anonymous memory. */
static MG_THREAD_LOCAL bool t_as_touched;

/*
 * Shared memory at a place the app names. On Linux a mapping goes over others, page by page (MAP_FIXED), and an address asked for without that is had where nothing is mapped. Emulators show
 * the memory of the console they are so, in shared memory (ashmem), at each of the addresses the console has it at. PPSSPP reserves 256 MB, unmaps them and maps the PSP's memories into
 * that range (MAP_SHARED | MAP_FIXED): "an address the layer does not own", and no game began. DraStic maps the DS' memory whole, unmaps it again 16 KB at a time and maps some of it in each
 * place, with the address alone: it was given another, and ended the app (exit(-1)). (Both on a BlackBerry Q10, 0.1.0.83.) So, where the host can (MG_SECTION_MAPS_OVER):
 *   - inside a view of shared memory the pages are mapped over, and stay pages of that view's region;
 *   - inside a reservation or anonymous memory of the app's they become a region of their own, the one there was cut around them;
 *   - where neither the app nor the host has anything they are a view as any other, at that address.
 * The address; G_MAP_FAILED with errno; NULL where it goes on as before: an address that is in use and was no more than a wish, a place in a file's view or copy, or memory that is to be run
 * (BB10 runs nothing of shared memory: mg_section_map_code moves it into a file first).
 */
static bool region_dead(const region *r, size_t offset, size_t size);
static void *shm_placed(u8 *addr, size_t size, size_t len, int prot, bool fixed, int fd, u64 offset, mg_addr caller)
{
    const bool write = (prot & G_PROT_WRITE) != 0;
    bool own = true;
    region who, *r;
    size_t off = 0;
    u32 serial;
    if (prot & G_PROT_EXEC) return NULL;
    /* (Whether it can be at all, before anything there is touched.) */
    if (!mg_fd_shm_map_over(fd, offset, len, write, NULL, false)) return G_MAP_FAILED;
    memset(&who, 0, sizeof(who));
    region_maker(&who, caller);
    mg_lock_acquire(&g_region_lock);
    r = region_of(addr);
    if (!r) {
        mg_lock_release(&g_region_lock);
        if (mg_mem_reserve_at(addr, size) != addr) return NULL;
        if (!mg_fd_shm_map_over(fd, offset, len, write, addr, true)) {
            mg_mem_release(addr, size);
            return G_MAP_FAILED;
        }
        r = (region *)mg_alloc(sizeof(*r));
        r->base = addr;
        r->size = size;
        r->view = addr;
        r->view_size = size;
        r->shm_view = true;
        r->maker = who.maker;
        r->go = who.go;
        r->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
        region_mark(r, 0, size, true);
        if (!(prot & 7)) noaccess_mark(r, 0, size, true);
        mg_lock_acquire(&g_region_lock);
        region_link(r);
        mg_lock_release(&g_region_lock);
    } else {
        off = (size_t)(addr - r->base);
        if (size > r->size - off || r->file || r->oat || r->cow || (r->view && !r->shm_view) || (!fixed && !region_dead(r, off, size))) {
            mg_lock_release(&g_region_lock);
            return NULL;
        }
        if (r->view) {
            own = false;
        } else {
            if (off) r = region_split(r, off);
            if (r->size > size) region_split(r, size);
            off = 0;
            free(r->gone);
            free(r->zero);
            free(r->path);
            free(r->shm_name);
            r->gone = r->zero = NULL;
            r->gone_pages = r->zero_pages = 0;
            r->path = r->shm_name = NULL;
            r->pieced = r->anon = r->wx = false;
            r->view = addr;
            r->view_size = size;
            r->shm_view = true;
            r->maker = who.maker;
            r->go = who.go;
        }
        region_mark(r, off, size, true);
        noaccess_mark(r, off, size, !(prot & 7));
        ro_mark(addr, size, false);
        r->opened = true;
        mem_note('A', addr, size);
        serial = r->serial;
        mg_lock_release(&g_region_lock);
        /* (Nor is a file to be read into these pages as they are touched, should one have been mapped there.) */
        lazy_forget(addr, size);
        if (!mg_fd_shm_map_over(fd, offset, len, write, addr, own)) {
            /* (The host has no room for another mapping. What was there may be gone: nothing is there now.) */
            mg_mem_decommit(addr, size);
            mg_lock_acquire(&g_region_lock);
            r = region_still(r, serial);
            if (r) noaccess_mark(r, off, size, true);
            if (r && own) {
                r->view = NULL;
                r->view_size = 0;
                r->shm_view = false;
                r->anon = true;
            }
            mg_lock_release(&g_region_lock);
            mg_set_errno(GE_NOMEM);
            return G_MAP_FAILED;
        }
    }
    if (host_prot(prot) != MG_PROT_RW) mg_mem_protect(addr, size, host_prot(prot));
    mg_trace("mmap(%p, %u, prot %d, %s, fd %d) -> %p, shared memory in its place", (void *)addr, (unsigned)len, prot, fixed ? "MAP_FIXED" : "the address free", fd, (void *)addr);
    return addr;
}

#define FRESH_FROM ((size_t)256 << 10)
/* The largest mapping the Java heap's addresses may make room for: its growth limit less what it keeps at the least, and a little more (artvm/mg_artvm.c). */
#define HEAP_GIVES_MOST ((size_t)160 << 20)

static void *g_mmap_common(void *addr, size_t len, int prot, int flags, int fd, u64 offset, mg_addr caller)
{
    size_t size = MG_ALIGN_UP(len, MG_PAGE), reserve;
    region *r;
    u8 *p;
    /* (ART's reservation for an oat file of its own whose code is there already: see "ART's code". Those are held by 64 KB everywhere.) */
    ahead_file *const ahead = g_aheads && !(flags & G_MAP_FIXED) && !(prot & 7) ? ahead_for((const u8 *)addr, size, fd) : NULL;
    reserve = MG_ALIGN_UP(len, ahead ? (size_t)65536 : (size_t)MG_RESERVE_GRANULE);
    if (!ahead) {
        if (addr && !((flags & G_MAP_FIXED) && ahead_is((const u8 *)addr, len, prot, offset))) ahead_settle(addr, size, (flags & G_MAP_FIXED) != 0);
        art_hold_give((const u8 *)addr, reserve);
    }
    /*
     * A private mapping of shared memory (ashmem, memfd) is anonymous memory for madvise: its pages given back are zero
     * when next touched. On Linux they are the region's again, and ART maps its heap so (MemMap over a new ashmem region,
     * MAP_PRIVATE) and counts on MADV_DONTNEED leaving zeros (kMadviseZeroes): kept, the collector's freed runs held old
     * objects, and a PhantomReference test broke ART's heap. (A region written through a shared mapping before is the
     * one case that differs, which nothing does that maps it privately.)
     */
    const bool private_shm = !(flags & G_MAP_ANONYMOUS) && !(flags & G_MAP_SHARED) && mg_fd_shm_prot(fd) >= 0;
    /* (Shared memory never written mapped with no access, not over another mapping: ART's reservation for an oat file, "dalvik-ElfFile
       reservation for ...". Reserved alone, as an anonymous one is: its pages are committed, zero, as they are given access or
       mapped over. Committed whole it was the file's size of the app's commit for a moment, which a phone that lets an app have
       390 MB may not have left.) */
    const bool shm_none = private_shm && !(prot & 7) && !(flags & G_MAP_FIXED) && mg_fd_shm_zero(fd);
    /* (Filled as touched, see lazy_add: its file's host path, and the file opened once the pages are there.) */
    char *lazy_path = NULL;
    mg_file *lazy = NULL;
    u64 lazy_size = 0;
    /* (Mapped over other memory: what is not read of the file is made zero after the reading; what is, not before it as well.) */
    bool stale = false;
    {
        /*
         * What Linux refuses before it maps anything: no length, a place in a file not at a page (nor memory at a fixed one), a mapping neither
         * shared nor private, more than there are addresses, and what the descriptor is not for (mg_fd_map_refused). It was given memory all the
         * same: a program that asked with a closed descriptor read zeros and went on.
         */
        const int kind = flags & 0x0F;
        int why = 0;
        if (!len || (offset & (MG_PAGE - 1)) || (kind != 1 && kind != 2 && kind != 3) || ((flags & G_MAP_FIXED) && ((mg_addr)addr & (MG_PAGE - 1)))) why = GE_INVAL;
        else if (size < len) why = GE_NOMEM;
        else if (!(flags & G_MAP_ANONYMOUS)) why = mg_fd_map_refused(fd, kind != 2 && (prot & G_PROT_WRITE));
        if (why) {
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d): refused (errno %d)", addr, (unsigned)len, prot, (unsigned)flags, fd, why);
            mg_set_errno(why);
            return G_MAP_FAILED;
        }
    }
    /* (An image of classes, the app's own or the framework's, asked for at the place it was made for and held: see mg_mmap_art_app.) */
    if (addr && ((mg_addr)addr & (MG_PAGE - 1)) == 0 && !offset && !(flags & (G_MAP_SHARED | G_MAP_FIXED | G_MAP_ANONYMOUS)) && (prot & 7) == (G_PROT_READ | G_PROT_WRITE)) {
        int k;
        for (k = 0; k < IMAGES && !(g_art_image[k].at == (u8 *)addr && g_art_image[k].size == size); k++) { }
        p = k < IMAGES ? g_art_image[k].at : NULL;
        if (p) g_art_image[k].at = NULL;
        if (p && mg_fd_file_map_own(fd, offset, len, p)) {
            r = (region *)mg_alloc(sizeof(*r));
            r->base = p;
            r->size = size;
            r->view = p;
            r->view_size = size;
            region_maker(r, caller);
            r->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
            region_mark(r, 0, size, true);
            region_name(r, fd, offset, prot, flags);
            mg_lock_acquire(&g_region_lock);
            region_link(r);
            mg_lock_release(&g_region_lock);
            return p;
        }
        if (p) mg_mem_release(p, size);
    }
    if (go_up_front_refused(len, prot, flags)) {
        mg_set_errno(GE_NOMEM);
        return G_MAP_FAILED;
    }
    if (!(flags & G_MAP_ANONYMOUS)) {
        /* Shared memory whose protection was narrowed (ASharedMemory_setProt) maps no wider, as ashmem refuses it. */
        int allowed = mg_fd_shm_prot(fd);
        if (allowed >= 0 && (prot & ~allowed & 7)) {
            mg_set_errno(GE_PERM);
            return G_MAP_FAILED;
        }
    }
    if (MG_SECTION_MAPS_OVER && addr && !((mg_addr)addr & (MG_PAGE - 1)) && (flags & G_MAP_SHARED) && !(flags & G_MAP_ANONYMOUS) && mg_fd_shm_prot(fd) >= 0) {
        /* (Over several of the app's mappings side by side: each in turn, below, which comes here again.) */
        bool several = false;
        if (flags & G_MAP_FIXED) {
            mg_lock_acquire(&g_region_lock);
            r = region_of(addr);
            several = r && (u8 *)addr + size > r->base + r->size && regions_cover((u8 *)addr, size);
            mg_lock_release(&g_region_lock);
        }
        if (!several && (p = (u8 *)shm_placed((u8 *)addr, size, len, prot, (flags & G_MAP_FIXED) != 0, fd, offset, caller)) != NULL) return p;
    }
    if ((flags & G_MAP_SHARED) && !(flags & (G_MAP_FIXED | G_MAP_ANONYMOUS))) {
        /* Shared memory: a view of the region's pages (see the top). Anything else that is not shared memory goes on below. */
        void *base = NULL;
        size_t mapped = 0;
        bool writable = false;
        /* To be run and not written (PROT_EXEC without PROT_WRITE): a view the host lets run (mg_section_map_code). */
        p = (u8 *)mg_fd_shm_map(fd, offset, len, (prot & G_PROT_EXEC) && !(prot & G_PROT_WRITE), &writable, &base, &mapped);
        if (p) {
            if ((prot & G_PROT_WRITE) && !writable) {
                mg_section_unmap(base, mapped);
                mg_set_errno(GE_ACCES);
                return G_MAP_FAILED;
            }
            r = (region *)mg_alloc(sizeof(*r));
            r->base = p;
            r->size = size;
            r->view = base;
            r->view_size = mapped;
            r->shm_view = true;
            region_maker(r, caller);
            r->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
            region_mark(r, 0, size, true);
            mg_lock_acquire(&g_region_lock);
            region_link(r);
            mg_lock_release(&g_region_lock);
            if (host_prot(prot) != MG_PROT_RW) mg_mem_protect(p, size, host_prot(prot));
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, shared memory", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
            return p;
        }
        if (*mg_errno_ptr() != GE_NODEV) return G_MAP_FAILED;
        if ((prot & 7) == G_PROT_READ) {
            /* A file read-only: a view of the file (see the top), where it is a regular file opened read-only -- the one there is, where one has its bytes. */
            if ((p = view_again(fd, offset, size, prot, flags, caller)) != NULL) {
                mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, the view of the file there was", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
                return p;
            }
            p = (u8 *)mg_fd_file_map(fd, offset, len, &base, &mapped);
            if (p) {
                r = (region *)mg_alloc(sizeof(*r));
                r->base = p;
                r->size = size;
                r->view = base;
                r->view_size = mapped;
                region_maker(r, caller);
                r->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
                region_mark(r, 0, size, true);
                region_name(r, fd, offset, prot, flags);
                mg_lock_acquire(&g_region_lock);
                region_link(r);
                mg_lock_release(&g_region_lock);
                mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, a view of the file", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
                return p;
            }
        }
        if ((prot & 7) && !(prot & G_PROT_EXEC) && shared_view_wanted(caller, fd)) {
            /*
             * Of a file opened for reading and writing: the file itself (mg_fd_file_map_shared), not a copy -- the file's pages,
             * which Windows writes out and charges to no one's commit. dex2oat maps so the app's DEX it has copied into the vdex,
             * for the whole compile (OatWriter::OpenDexFiles: PROT_READ | PROT_WRITE, MAP_SHARED), and its swap file's chunks
             * (SwapSpace, the compiled code): as copies, read in whole and committed, Spotify's 88 MB of DEX were the compile
             * process's own for its 57 s on the HP Elite x3 (0.1.0.952), in a process Windows gives 70 MB out of sight, and
             * written back whole as they were unmapped. One to be read alone is made writable on the host, and its pages then
             * read-only: mprotect may make them writable, as the descriptor allows. A mapping that goes past the file's last page
             * stays a copy kept in step with the file (region.file), as every one was before.
             */
            const int was = *mg_errno_ptr();
            p = (u8 *)mg_fd_file_map_shared(fd, offset, len, &base, &mapped);
            if (!p) mg_set_errno(was);
            if (p) {
                r = (region *)mg_alloc(sizeof(*r));
                r->base = p;
                r->size = size;
                r->view = base;
                r->view_size = mapped;
                r->rw_view = true;
                region_maker(r, caller);
                r->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
                region_mark(r, 0, size, true);
                region_name(r, fd, offset, prot, flags);
                mg_lock_acquire(&g_region_lock);
                region_link(r);
                mg_lock_release(&g_region_lock);
                mg_atomic_add(&g_shared_views, 1);
                if (!(prot & G_PROT_WRITE)) mg_mem_protect(p, size, host_prot(prot));
                mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d, from %llu) -> %p, the file itself", addr, (unsigned)len, prot, (unsigned)flags,
                         fd, (unsigned long long)offset, (void *)p);
                return p;
            }
        }
    }
    if (!addr && !(flags & (G_MAP_SHARED | G_MAP_FIXED | G_MAP_ANONYMOUS)) && (prot & 7) && !(prot & G_PROT_EXEC)) {
        /*
         * (Where no address is asked for: ART maps its boot image at the address it was made for, which a view cannot be
         * put at -- "Failed to mmap at expected address", the image left out, under qemu.)
         *
         * Private, of a regular file, made by the Java runtime's own code (a runtime library, ld/mg_ld.h): a copy-on-write
         * view of the file (mg_fd_file_map_cow), not a copy. ART maps an app's DEX files straight from its APK where they
         * are stored (ZipEntry::MapDirectlyFromFile: PROT_READ | PROT_WRITE, MAP_PRIVATE, then read-only once opened),
         * and the boot class path's and the framework's, each whole: a copy of each was the process's memory --
         * Facebook's base.apk 186 MB and GmsCore.apk 119 MB of it under ART on 0.1.0.939 (Megler's own runtime views
         * them). The same addresses, none of the memory but for a page written: the host keeps it read-only and a write
         * the app's access allows makes that page a copy of its own (cow, fix_fault_kind).
         */
        const mg_addr site = mg_bionic_syscall_site();
        const mg_lib *maker = mg_ld_lib_of((const void *)MG_CODE_ADDR(site ? site : caller));
        if ((maker && mg_ld_lib_is_runtime(maker)) || g_cow_any) {
            void *base = NULL;
            size_t mapped = 0;
            const int was = *mg_errno_ptr();
            const i64 mtime = cow_mtime(fd);
            /* (The view of the same bytes there is, read-only and not written: cow_again.) */
            if ((p = cow_again(fd, offset, size, prot, flags, caller)) != NULL) {
                mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, the copy-on-write view of the file there was", addr, (unsigned)len, prot,
                         (unsigned)flags, fd, (void *)p);
                return p;
            }
            p = (u8 *)mg_fd_file_map_cow(fd, offset, len, &base, &mapped);
            if (!p) mg_set_errno(was);
            if (p) {
                r = (region *)mg_alloc(sizeof(*r));
                r->base = p;
                r->size = size;
                r->view = base;
                r->view_size = mapped;
                r->cow = true;
                r->cow_mtime = mtime;
                r->cow_write = (prot & G_PROT_WRITE) != 0;
                g_cow_views = 1;
                region_maker(r, caller);
                r->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
                region_mark(r, 0, size, true);
                region_name(r, fd, offset, prot, flags);
                mg_lock_acquire(&g_region_lock);
                region_link(r);
                mg_lock_release(&g_region_lock);
                mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, a copy-on-write view of the file", addr, (unsigned)len, prot, (unsigned)flags,
                         fd, (void *)p);
                return p;
            }
        }
    }
    if (!(flags & (G_MAP_SHARED | G_MAP_FIXED | G_MAP_ANONYMOUS)) && (prot & 7) == G_PROT_READ) {
        /* Private and read-only, of a file of the host's own (a font of Windows's): a view of the file as well (see the top), the one there is where one has its bytes. */
        void *base = NULL;
        size_t mapped = 0;
        if ((p = view_again(fd, offset, size, prot, flags, caller)) != NULL) {
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, the view of the host's file there was", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
            return p;
        }
        p = (u8 *)mg_fd_host_file_map(fd, offset, len, &base, &mapped);
        if (p) {
            r = (region *)mg_alloc(sizeof(*r));
            r->base = p;
            r->size = size;
            r->view = base;
            r->view_size = mapped;
            region_maker(r, caller);
            r->live = (u8 *)mg_alloc(size / MG_PAGE / 8 + 1);
            region_mark(r, 0, size, true);
            region_name(r, fd, offset, prot, flags);
            mg_lock_acquire(&g_region_lock);
            region_link(r);
            mg_lock_release(&g_region_lock);
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, a view of the host's file", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
            return p;
        }
    }
    if (flags & G_MAP_FIXED) {
        /* (ART's compiled code: a view of its file, see "oat views".) */
        void *q = oat_fixed((u8 *)addr, size, len, prot, flags, fd, offset, !(flags & (G_MAP_SHARED | G_MAP_ANONYMOUS)) && !private_shm && fd >= 0,
                            caller);
        if (q) return q;
    }
    lazy_path = lazy_wanted(fd, len, prot, flags, offset);
    if (flags & G_MAP_FIXED) {
        bool view, over_shm;
        void *fixed_dropped = NULL;
        /* Only over memory this layer already owns: a fresh address cannot be demanded of the host. */
        mg_lock_acquire(&g_region_lock);
        r = region_of(addr);
        if (r && !((mg_addr)addr & (MG_PAGE - 1)) && (u8 *)addr + size > r->base + r->size && regions_cover((u8 *)addr, size)) {
            /*
             * Over several of the app's mappings that lie side by side, one range to Linux: over each in turn. Boehm's garbage
             * collector (Unity's, in libil2cpp.so) gives a free block of its heap back so -- PROT_NONE over it, and mprotect
             * when it is wanted again --, and a block grows over mappings that happen to be neighbours: refused, it ended the
             * app ("mmap(PROT_NONE) failed", Arknights on the HP Elite x3, 0.1.0.975, 38 MB over the two reserves of addresses
             * given back for its heap).
             */
            u8 *at = (u8 *)addr, *const end = at + size;
            mg_lock_release(&g_region_lock);
            free(lazy_path);
            while (at < end) {
                u8 *cut = region_end(at, (size_t)(end - at));
                const size_t done = (size_t)(at - (u8 *)addr);
                const size_t part = (size_t)((cut ? cut : end) - at);
                /* (The last part with the length asked for, not rounded up: what is read of a file ends there.) */
                if (g_mmap_common(at, at + part == end ? len - done : part, prot, flags, fd, offset + done, caller) == G_MAP_FAILED)
                    return G_MAP_FAILED;
                at += part;
            }
            return addr;
        }
        if (!r || (u8 *)addr + size > r->base + r->size || ((mg_addr)addr & (MG_PAGE - 1))) {
            static volatile i32 said;
            const mg_lib *in = mg_ld_lib_of(addr);
            mg_lock_release(&g_region_lock);
            /* Over a library's own image: as Linux has it (over_image). */
            free(lazy_path);
            if (!r && !((mg_addr)addr & (MG_PAGE - 1)) && mg_ld_image_of(addr, size)) return over_image((u8 *)addr, size, len, prot, flags, fd, offset);
            /* (Where and what, the first few times.) */
            if (mg_atomic_add(&said, 1) <= 8)
                mg_warn("mmap(MAP_FIXED) at %p, %u bytes, prot %d, flags 0x%x, fd %d: an address the layer does not own%s%s", addr, (unsigned)len,
                        prot, (unsigned)flags, fd, in ? ", in the image of " : "", in ? mg_ld_lib_name(in) : "");
            mg_set_errno(GE_NOMEM);
            return G_MAP_FAILED;
        }
        region_mark(r, (size_t)((u8 *)addr - r->base), size, true);
        gone_mark(r, (size_t)((u8 *)addr - r->base), size, false);
        noaccess_mark(r, (size_t)((u8 *)addr - r->base), size, !(prot & 7));
        /* Mapped over the region's copy of a file: what follows `addr` is not that copy any more (fixed_file_join may make it
           one again). The copy is kept in step no further, and a region whose copy it was from its base holds no file. */
        if (r->file && (size_t)((u8 *)addr - r->base) < r->file_bytes) {
            r->file_bytes = (size_t)((u8 *)addr - r->base);
            /* (Nor are its sums from there on: another mapping of that part of the file may follow.) */
            if (r->nsums > r->file_bytes / FILE_CHUNK) r->nsums = (u32)(r->file_bytes / FILE_CHUNK);
            if (!r->file_bytes) {
                fixed_dropped = r->file;
                if (r->write_back) mg_atomic_add(&g_write_backs, -1);
                with_file_drop(r);
                r->file = NULL;
                r->write_back = false;
                free(r->sums);
                r->sums = NULL;
                r->nsums = 0;
            }
        }
        if (!(flags & G_MAP_ANONYMOUS) && !private_shm) r->anon = false;
        ro_mark((const u8 *)addr, size, r->anon && only_read(prot));
        if ((prot & 7) || !(flags & G_MAP_ANONYMOUS)) r->opened = true;
        mem_note(!(prot & 7) ? 'N' : 'A', addr, size);
        view = r->view != NULL;
        over_shm = MG_SECTION_MAPS_OVER && r->shm_view;
        mg_lock_release(&g_region_lock);
        if (fixed_dropped) {
            mg_atomic_add(&g_file_copies, -1);
            mg_fd_let_go(fixed_dropped);
        }
        p = (u8 *)addr;
        if (over_shm) {
            /* (The pages there are shared memory's: what comes now comes in their place, not into them, where every other mapping of it would have it.) */
            free(lazy_path);
            lazy_path = NULL;
            view = false;
            if (!mg_mem_decommit(p, size)) {
                mg_set_errno(GE_NOMEM);
                return G_MAP_FAILED;
            }
        }
        if (!(prot & 7) && (flags & G_MAP_ANONYMOUS) && !view) {
            /* No access: given back, to be committed (zeroed) when mprotect gives it some. */
            mg_mem_decommit(p, size);
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, decommitted", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
            return p;
        }
        if (lazy_path && view) {
            free(lazy_path);
            lazy_path = NULL;
        }
        /* (The boot image's code, there already.) */
        if (!lazy_path && !view && ahead_there(p, len, prot, flags, fd, offset)) {
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, copied ahead", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
            return p;
        }
        /* (Not to be written nor run, of a file the host keeps in memory: the file's own pages there, nothing copied -- on QNX the vdex
           of ART's boot image, 11 MB, and of the framework, 7.) */
        if (!lazy_path && !view && !(flags & G_MAP_ANONYMOUS) && !private_shm && (prot & 7) == G_PROT_READ && mg_fd_file_map_over(fd, offset, len, p)) {
            mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, a view of the file in memory", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
            return p;
        }
        if (lazy_path) {
            /* (Filled as touched: what was there given back, see lazy_add.) */
            mg_mem_decommit(p, size);
        } else {
            /*
             * (Zero pages in the place of what is there: those of a big mapping fresh ones of the host's, given back and committed anew,
             * which are zero as they are touched, not all of them written now. ART's boot image alone has 11 MB so for a moment, the
             * place its oat file keeps for the DEX files, which their vdex is then mapped over; the framework's, 7.)
             */
            const bool zero = (flags & G_MAP_ANONYMOUS) || (private_shm && mg_fd_shm_zero(fd));
            const bool fresh = zero && !view && size >= FRESH_FROM && mg_mem_decommit(p, size);
            if (!mg_mem_commit(p, size, MG_PROT_RW) || !mg_mem_protect(p, size, MG_PROT_RW)) {
                mg_set_errno(GE_NOMEM);
                return G_MAP_FAILED;
            }
            if (zero && !fresh) memset(p, 0, size);
            else stale = !zero;
        }
    } else {
        /*
         * An address asked for without MAP_FIXED is a hint, which Linux follows when the range is free: so it is here, where
         * the host can reserve that range (an address on the host's 64 KB granularity); anywhere else otherwise. Chromium's
         * PartitionAlloc reserves its 2 MB super pages at addresses it picks, at random and then one after another, until one
         * suits its pool, and gave up with an out-of-memory crash when every answer was the same place, which it had banned.
         * On a 32-bit host only where it says where the caller's memory is to be (hint_followed); else as how it is to be
         * lined up.
         */
        const bool searching = t_answer_refused;
        /* (A big reservation, of pieces, lasts: at the top of what is free on a 32-bit host, see mg_mem_reserve_lasting.) */
        const bool lasting = pieces_wanted(reserve, prot, flags) || heap_pieces_wanted(fd, private_shm, reserve, flags);
        /* (Go's runtime's own, by the system call's place: they stay where Windows puts them, see reserve_app.) */
        const mg_addr site = mg_bionic_syscall_site();
        const bool go = site && mg_ld_lib_is_go(mg_ld_lib_of((const void *)MG_CODE_ADDR(site)));
        /* (Shared memory never written, mapped privately, readable and writable: committed as touched, see zero_lazy_wanted.) */
        const bool zero_lazy = t_as_touched || (private_shm && !lazy_path && host_prot(prot) == MG_PROT_RW && zero_lazy_wanted(fd, size));
        /* (Before the range an app's linker reserves for its library some room is left, and so that the range begins as far past 64 KB as the
           library's bytes do in the APK, whose pages are then shown there: mg_ld_placed_before. The pages before it are the app's no more
           than if it had unmapped them.) */
        const size_t before = !addr && pieces_wanted(reserve, prot, flags) ? mg_ld_placed_before((const void *)MG_CODE_ADDR(caller)) : 0;
        size_t align = 0;
        bool pieced = false;
        reserve += MG_ALIGN_UP(before, 65536);
        t_answer_refused = false;
        /* (A search over: the last answer was kept. Its refused places are forgotten.) */
        if (!searching) memset(t_refused, 0, sizeof(t_refused));
        p = NULL;
        if (ahead && !addr && reserve == ahead->size) {
            p = ahead->at;
            ahead->at = NULL;
            if (mg_atomic_cas(&ahead->state, AHEAD_PLACE, AHEAD_NONE) == AHEAD_PLACE) mg_atomic_add(&g_aheads, -1);
        }
        /* (On any page's edge where a reservation may begin on one: ART's heap right after its boot image, which was reserved at that
           hint's refusal somewhere else, given back, and asked for again with none -- 30 ms for its 256 MB on the BlackBerry Leap.) */
        if (addr && !((mg_addr)addr & (MG_RESERVATION_PARTS ? MG_PAGE - 1 : 0xFFFF))) {
            if (hint_followed((const u8 *)addr, reserve, prot, flags, searching, caller)) {
                if (ahead) p = ahead_adopt((u8 *)addr, reserve);
                if (!p) {
                    if (ahead) art_hold_give((const u8 *)addr, reserve);
                    p = (u8 *)mg_mem_reserve_at(addr, reserve);
                }
                if (p) mg_atomic_add(&g_hints_followed, 1);
            }
            /* (Not under mg_mmap_set_follow_hints(2), 0.1.0.758's way, to compare: where the address is not free, anywhere.) */
            if (!p && g_follow_every != 2) align = hint_alignment((const u8 *)addr, reserve);
            if (!p && align > 65536 && (p = reserve_lined_up(reserve, align, lasting, !go)) != NULL) mg_atomic_add(&g_hints_lined_up, 1);
            else if (!p) mg_atomic_add(&g_hints_passed, 1);
        }
        if (!p && !addr && go_lined_up(len, prot, flags)) p = reserve_lined_up(reserve, GO_ARENA, false, false);
        /* (The app's at the top of what is free with what lasts, on a 32-bit host: see "the two ends". What finds no room there waits for that of a process that
           has just ended, should it be on its way back: mg_ends_again. Not for a probe of a huge size, which is answered no everywhere.) */
        if (!p) {
            mg_ends ends = mg_ends_seen();
            while (!(p = (u8 *)reserve_app(reserve, lasting, !go)) && reserve <= ((size_t)256 << 20) && mg_ends_again(&ends)) {}
        }
        /* (The very place the caller has just given back untouched, again: somewhere else, see answer_again.) */
        if (p && searching && !lasting && was_refused(p, reserve)) p = answer_again(p, reserve, align, !go);
        /* (No room: one of the reserves of addresses given back for it, and the mapping tried once more there, mg_host.h; none
           for a probe bigger than every reserve. Under ART the heap's tail goes at the next check, where the heap does not
           need it: artvm/mg_artvm.c, "the heap's tail", up to 160 MB of it in one stretch. Arknights asks for a block of 64 MB, which
           il2cpp's collector maps with a little more: it was refused at once and the game wrote at 0, the heap's 96 MB given back
           0.2 s too late, for another mapping (0.1.0.1016, HP Elite x3). Not for a probe of a huge size.) */
        if (!p && reserve <= HEAP_GIVES_MOST) {
            static volatile i32 census_said;
            mg_artvm_heap_out("an app's mapping found no room", reserve);
            /* (Who holds the addresses: out_census.) */
            out_census(&census_said, "an app's mapping");
        }
        if (!p && gms_hold_give()) p = (u8 *)reserve_app(reserve, lasting, !go);
        if (!p && mg_make_room(reserve, "an app's mapping that found no room")) p = (u8 *)reserve_app(reserve, lasting, !go);
        if (!p && reserve <= HEAP_GIVES_MOST && mg_artvm_heap_await()) p = (u8 *)reserve_app(reserve, lasting, !go);
        /* (A big reservation made pieces where it is, see "pieces"; somewhere else, whole, should the range be lost meanwhile.) */
        if (p && lasting) {
            int tries, made = -1;
            for (tries = 0; p && tries < 4 && (made = pieces_make(p, reserve)) < 0; tries++) p = (u8 *)mg_mem_reserve_lasting(reserve);
            pieced = made > 0;
        }
        /* (Anonymous and with no access, reserved alone: see the top. Zero shared memory too, committed as touched.) */
        if (!p || (!lazy_path && !zero_lazy && !shm_none && ((prot & 7) || !(flags & G_MAP_ANONYMOUS)) && !mg_mem_commit(p, size, MG_PROT_RW))) {
            /* (No room for an ordinary mapping: the app is told its memory runs short, mg_mmap_refused. A probe of a huge size is no news.) */
            if (!p && reserve <= ((size_t)32 << 20)) mg_atomic_add(&g_mmap_refusals, 1);
            /* (And noted for its next start, where Google Play services are in its process: run/mg_apart.h.) */
            if (!p && reserve <= HEAP_GIVES_MOST) mg_apart_short("a mapping of the app's", (u32)(reserve >> 10));
            if (p) mg_mem_release(p, reserve);
            free(lazy_path);
            mg_set_errno(GE_NOMEM);
            return G_MAP_FAILED;
        }
        r = (region *)mg_alloc(sizeof(*r));
        r->base = p;
        r->size = reserve;
        r->pieced = pieced;
        r->anon = (flags & G_MAP_ANONYMOUS) != 0 || private_shm;
        r->path_shared = (flags & G_MAP_SHARED) != 0;
        region_maker(r, caller);
        r->live = (u8 *)mg_alloc(reserve / MG_PAGE / 8 + 1);
        region_mark(r, before, size, true);
        if (!(prot & 7)) noaccess_mark(r, before, size, true);
        r->opened = (prot & 7) || !(flags & G_MAP_ANONYMOUS);
        if (!(flags & G_MAP_ANONYMOUS)) region_name(r, fd, offset, prot, flags);
        if (private_shm) r->shm_name = mg_fd_shm_name(fd);
        t_last_answer = p;
        p += before;
        mg_lock_acquire(&g_region_lock);
        region_link(r);
        if (r->anon && only_read(prot)) ro_mark(p, size, true);
        /* (Its pages as madvise leaves them: the app's, uncommitted, zero when first touched.) */
        if (zero_lazy) {
            gone_mark(r, 0, size, true);
            r->zero = (u8 *)mg_alloc(reserve / MG_PAGE / 8 + 1);
            memcpy(r->zero, r->gone, reserve / MG_PAGE / 8 + 1);
            r->zero_pages = r->gone_pages;
            mem_note('Z', p, size);
            g_zero_lazy_bytes += size;
        }
        mg_lock_release(&g_region_lock);
        if (zero_lazy) system_reads_and_writes();
    }
    if (lazy_path) {
        mg_stat st;
        int err = 0;
        if (mg_path_stat(lazy_path, &st, NULL) && (lazy = mg_file_open(lazy_path, MG_O_READ, &err)) != NULL) lazy_size = st.size;
        free(lazy_path);
        lazy_path = NULL;
        /* (The file not to be had after all: read in whole, into pages committed now -- zero, as fresh ones are.) */
        if (!lazy && !mg_mem_commit(p, size, MG_PROT_RW)) {
            mg_set_errno(GE_NOMEM);
            return G_MAP_FAILED;
        }
    }
    if (!(flags & G_MAP_ANONYMOUS)) {
        /*
         * A private mapping of shared memory never written since it was made is all zero, as the pages here already are
         * (committed fresh, or zeroed over what was there): nothing read into them. ART maps each of its spaces so, a new
         * ashmem region mapped MAP_PRIVATE: its 256 MB heap was read in whole, twice, at every start -- 512 MB of the
         * section's and the copy's pages touched for zeros, most of ART's 1.9 s before its heap was made (TikTok Lite on
         * the HP Elite x3, 0.1.0.929).
         */
        size_t got = shm_none || (private_shm && mg_fd_shm_zero(fd)) || lazy ? len : 0;
        bool failed = false;
        while (got < len) {
            i32 n = mg_fd_pread(fd, p + got, (u32)(len - got), offset + got);
            if (n < 0) failed = true;
            if (n <= 0) break;
            got += (size_t)n;
        }
        if (stale && got < size) memset(p + got, 0, size - got);
        if ((flags & G_MAP_SHARED) && (flags & G_MAP_FIXED)) {
            if (!fixed_file_join(p, len, prot, fd, offset))
                mg_note_once("mmap: a shared file mapping over memory already mapped, elsewhere than where the region's copy of a file starts or "
                             "ends, is a copy of its own here: not kept in step with the file, and what is written into it does not reach the file");
        } else if ((flags & G_MAP_SHARED) && !(flags & G_MAP_FIXED)) {
            /* The file: to write back to (region.file) when the mapping is writable, and to keep the copy in step with as
               the file is written through a descriptor (mg_mem_file_written). Held before the mappings' lock is taken:
               holding it takes the descriptors' lock, which is never waited for under the mappings' (see write-backs). */
            void *held = mg_fd_hold(fd);
            u32 nsums = 0;
            u64 *sums = (prot & G_PROT_WRITE) && !failed && !lazy ? sums_of(p, len, &nsums) : NULL;
            mg_lock_acquire(&g_region_lock);
            r = region_of(p);
            if (r && !r->file) {
                if (held) ino_mapped((u32)mg_fd_held_key(held));
                r->file = held;
                held = NULL;
                r->file_offset = offset;
                r->file_bytes = len;
                r->write_back = (prot & G_PROT_WRITE) != 0;
                r->file_prot = host_prot(prot);
                if (p == r->base && !r->sums) {
                    r->sums = sums;
                    r->nsums = nsums;
                    sums = NULL;
                }
                if (r->file) mg_atomic_add(&g_file_copies, 1);
                if (r->file) with_file_add(r);
                if (r->file && r->write_back) mg_atomic_add(&g_write_backs, 1);
            }
            mg_lock_release(&g_region_lock);
            /* (Not the region's after all: another thread unmapped it meanwhile, or it had its file already.) */
            mg_fd_let_go(held);
            free(sums);
            if (prot & G_PROT_WRITE) write_back_start();
        }
    }
    if ((prot & G_PROT_WRITE) && (prot & G_PROT_EXEC)) {
        bool rwx = rwx_on();
        mg_lock_acquire(&g_region_lock);
        r = region_of(p);
        if (r) r->wx = true;
        rwx = rwx && r && !r->view;
        mg_lock_release(&g_region_lock);
        if (rwx && mg_mem_protect(p, size, MG_PROT_RWX)) mg_icache_flush(p, size);
    } else if (lazy) {
        lazy_add(p, size, lazy, offset, lazy_size, prot);
        mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p, filled as touched", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
        return p;
    } else if (host_prot(prot) != MG_PROT_RW && ((prot & 7) || !(flags & G_MAP_ANONYMOUS)) && !shm_none) {
        mg_mem_protect(p, size, host_prot(prot));
        if (prot & G_PROT_EXEC) mg_icache_flush(p, size);
    }
    mg_trace("mmap(%p, %u, prot %d, flags 0x%x, fd %d) -> %p", addr, (unsigned)len, prot, (unsigned)flags, fd, (void *)p);
    return p;
}

/* (An off_t, a long: in 32-bit Android one past 2 GB is taken as unsigned, as it always was here.) */
static void *g_mmap(void *addr, size_t len, int prot, int flags, int fd, goff offset)
{
    void *const p = g_mmap_common(addr, len, prot, flags, fd, (u64)(gulong)offset, (mg_addr)CALLER());
    if (mg_touch_on > 0 && p != G_MAP_FAILED) touch_again((const u8 *)p, len);
    return p;
}

static void *g_mmap64(void *addr, size_t len, int prot, int flags, int fd, i64 offset)
{
    void *const p = g_mmap_common(addr, len, prot, flags, fd, (u64)offset, (mg_addr)CALLER());
    if (mg_touch_on > 0 && p != G_MAP_FAILED) touch_again((const u8 *)p, len);
    return p;
}

/* mmap2's offset is in pages. */
void *mg_g_mmap2(void *addr, size_t len, int prot, int flags, int fd, u32 pgoffset)
{
    return g_mmap_common(addr, len, prot, flags, fd, (u64)pgoffset * MG_PAGE, (mg_addr)CALLER());
}

static const char *owner_name(const mg_lib *lib, bool go);

/* The views whose file was cut under them (region.view_cut); and how often views were taken away for that so far, which a fault waits for by the mappings' lock (fix_fault_kind), a thread's own count of them. */
static volatile i32 g_views_short, g_views_cuts;
static MG_THREAD_LOCAL i32 t_cuts_seen;

bool mg_mem_views_short(void) { return g_views_short > 0; }

/* A region's addresses back to the host: its view, its pieces, or its reservation. */
static void region_release(region *r)
{
    if (r->view) {
        /* (A view shared with other mappings goes with the last of them: view_again.) */
        if (!r->view_users || mg_atomic_add(r->view_users, -1) == 0) {
            if (!r->view_cut) mg_section_unmap(r->view, r->view_size);
            else if (r->view_have) mg_section_unmap(r->view, r->view_have);
            if (r->tail_size) mg_mem_release(r->tail, r->tail_size);
            if (r->view_cut) mg_atomic_add(&g_views_short, -1);
            free((void *)r->view_users);
        }
    } else if (r->pieced) {
        pieces_release(r->base, r->size, 0, piece_count(r->size));
    } else {
        mg_mem_release(r->base, r->size);
    }
}

/* Whether the app has none of the pages of [offset, offset + size) of a region. */
static bool region_dead(const region *r, size_t offset, size_t size)
{
    size_t page = offset / MG_PAGE, end = (offset + size) / MG_PAGE;
    for (; page < end; page++)
        if (live_has(r, page)) return false;
    return true;
}

/* Pages [from, from + count) of a page bitmap, as one of their own (NULL for none); `*set`, how many of them are set. */
static u8 *bits_from(const u8 *bits, size_t from, size_t count, u32 *set)
{
    u8 *out;
    size_t i;
    if (set) *set = 0;
    if (!bits) return NULL;
    out = (u8 *)mg_alloc(count / 8 + 1);
    for (i = 0; i < count; i++)
        if (bits[(from + i) >> 3] & (1u << ((from + i) & 7))) {
            out[i >> 3] |= (u8)(1u << (i & 7));
            if (set) ++*set;
        }
    return out;
}

/*
 * The pieces of a pieced region that the app has unmapped [offset, offset + size) of (region_mark already said so) and
 * has no page of any more, given back to the host, and the region cut there (see "pieces"): those inside the range, and
 * the one at either end of it where the app had unmapped the rest of that piece before. They are one run: the region
 * then begins after it, ends before it, or ends before it with what follows a region of its own. Not the whole region,
 * which the caller gives back as a whole. Under the lock. The bytes given back. `hold`: the places are held as they are given back, for the
 * caller to let go of (mg_mem_hold_places); nothing is allocated after that.
 */
static size_t region_cut(region *r, size_t offset, size_t size, bool hold)
{
    size_t n = piece_count(r->size), first = offset / PIECE, last = (offset + size + PIECE - 1) / PIECE, lo, hi, cut_lo, cut_hi;
    u8 *const base = r->base;
    const size_t whole = r->size;
    region *t;
    if (!r->pieced || r->view || r->file || !size) return 0;
    if (last > n) last = n;
    if (first >= last) return 0;
    lo = region_dead(r, first * PIECE, piece_size(r->size, first)) ? first : first + 1;
    hi = region_dead(r, (last - 1) * PIECE, piece_size(r->size, last - 1)) ? last : last - 1;
    if (lo >= hi || (lo == 0 && hi == n)) return 0;
    cut_lo = lo * PIECE;
    cut_hi = hi == n ? r->size : hi * PIECE;
    if (hi < n) {
        /* What follows the run: a region of its own, as Linux splits a mapping that loses pages in its middle -- or, the run at the
           region's start, the region itself, moved up. */
        size_t pages = (r->size - cut_hi) / MG_PAGE, from = cut_hi / MG_PAGE;
        u32 gone = 0;
        t = (region *)mg_alloc(sizeof(*t));
        *t = *r;
        t->base = r->base + cut_hi;
        t->size = r->size - cut_hi;
        t->live = bits_from(r->live, from, pages, &t->live_pages);
        t->gone = bits_from(r->gone, from, pages, &gone);
        t->gone_pages = gone;
        t->noaccess = bits_from(r->noaccess, from, pages, NULL);
        t->zero = bits_from(r->zero, from, pages, &gone);
        t->zero_pages = gone;
        t->path = r->path ? mg_strdup(r->path) : NULL;
        t->shm_name = r->shm_name ? mg_strdup(r->shm_name) : NULL;
        t->path_offset = r->path_offset + cut_hi;
        if (lo == 0) {
            /* (r is t from now on: its old bitmaps go, and t's record, its contents moved into r.) */
            free(r->live);
            free(r->gone);
            free(r->noaccess);
            free(r->zero);
            free(r->path);
            free(r->shm_name);
            t->next = r->next;
            t->link = r->link;
            t->serial = r->serial;
            /* (Among the addresses it stays where it is: it begins later, and ends where it did.) */
            {
                const u32 i = by_base_at(r, base);
                if (i < g_by_base_n) g_by_base[i].base = t->base;
                else mg_atomic_add(&g_regions_wrong, 1);
            }
            *r = *t;
            free(t);
        } else {
            r->live_pages -= t->live_pages;
            r->gone_pages -= t->gone_pages;
            r->zero_pages -= t->zero_pages;
            region_link(t);
        }
    }
    if (lo) r->size = cut_lo;
    if (hold) mg_mem_hold_places(true);
    pieces_release(base, whole, lo, hi);
    g_pieces_given += cut_hi - cut_lo;
    return cut_hi - cut_lo;
}

/*
 * For the loader, which places a library in a reservation of the app's (ld/mg_ld_text.c, mg_ld_text_place): those of its pieces that
 * hold no page of the app's outside [at, at + size) are taken out of the app's mapping, as if it had unmapped them, and given
 * back to the host, for the library's views and reservations to be put there at once: [*lo, *hi), and the caller lets go of the places
 * (mg_mem_hold_places) once they are. Only where they hold all of [need_lo, need_hi); false, nothing done, where they do not, or the
 * range is not in one reservation of pieces.
 */
bool mg_mmap_lend(void *at, size_t size, const void *need_lo, const void *need_hi, u8 **lo, u8 **hi)
{
    region *r;
    size_t n, first, last, offset, end, from, to;
    bool ok = false;
    mg_lock_acquire(&g_region_lock);
    r = region_of(at);
    if (!r || !r->pieced || r->view || r->file || size > r->size - (size_t)((u8 *)at - r->base)) goto out;
    offset = (size_t)((u8 *)at - r->base);
    end = offset + size;
    n = piece_count(r->size);
    first = offset / PIECE;
    if (!region_dead(r, first * PIECE, offset - first * PIECE)) first++;
    /* (And those before it that hold none, which are the room left there, mg_ld_placed_before: nothing else would give them back.) */
    while (first && region_dead(r, (first - 1) * PIECE, PIECE)) first--;
    last = end / PIECE;
    if (last < n && region_dead(r, end, last * PIECE + piece_size(r->size, last) - end)) last++;
    if (first >= last) goto out;
    from = first * PIECE;
    to = last == n ? r->size : last * PIECE;
    *lo = r->base + from;
    *hi = r->base + to;
    if ((const u8 *)need_lo < *lo || (const u8 *)need_hi > *hi) goto out;
    gone_mark(r, from, to - from, false);
    region_mark(r, from, to - from, false);
    if (r->live_pages) {
        ok = region_cut(r, from, to - from, true) != 0;
    } else {
        region_unlink(r);
        if (r->file) with_file_drop(r);
        viewed_drop(r);
        mg_mem_hold_places(true);
        region_release(r);
        region_free(r);
        ok = true;
    }
out:
    mg_lock_release(&g_region_lock);
    return ok;
}

void mg_mmap_take_back(u8 *lo, u8 *hi, u8 *app)
{
    /* (Whole, or by 64 KB where some of it is somebody else's by now: each run that is there a mapping of its own. They join the
       app's once the places are let go of: whoever has the mappings' lock may want those. What lies before the app's is nobody's, and
       is free again then as well.) */
    u8 *const first = lo + ((app > lo ? (size_t)(app - lo) : 0) & ~(size_t)65535);
    const bool before = first > lo && mg_mem_reserve_at(lo, (size_t)(first - lo)) == lo;
    region *made = NULL, *r;
    u8 *at = first;
    while (at < hi) {
        size_t size = at == first ? (size_t)(hi - first) : 65536;
        bool there = mg_mem_reserve_at(at, size) == at;
        if (!there && size > 65536) {
            size = 65536;
            there = mg_mem_reserve_at(at, size) == at;
        }
        if (there) {
            const size_t from = at < app ? (size_t)(app - at) : 0;
            /* (Not mg_alloc: out of memory it takes one of the host's reserves of addresses, whose lock others hold as they wait for the places.) */
            r = (region *)calloc(1, sizeof(*r));
            if (r) {
                r->live = (u8 *)calloc(1, size / MG_PAGE / 8 + 1);
                r->noaccess = (u8 *)calloc(1, size / MG_PAGE / 8 + 1);
            }
            if (r && r->live && r->noaccess) {
                r->base = at;
                r->size = size;
                region_mark(r, from, size - from, true);
                noaccess_mark(r, from, size - from, true);
                r->next = made;
                made = r;
            } else if (r) {
                /* (Reserved still, and nobody's: as much is lost as cannot be written down.) */
                region_free(r);
            }
        }
        at += size;
    }
    mg_mem_hold_places(false);
    if (before) mg_mem_release(lo, (size_t)(first - lo));
    mg_lock_acquire(&g_region_lock);
    while ((r = made) != NULL) {
        made = r->next;
        region_link(r);
    }
    mg_lock_release(&g_region_lock);
}

u64 mg_mmap_pieces_given(void)
{
    u64 n;
    mg_lock_acquire(&g_region_lock);
    n = g_pieces_given;
    mg_lock_release(&g_region_lock);
    return n;
}

static u8 *touched_map(size_t span, mg_addr caller)
{
    void *p;
    t_as_touched = !mg_mem_touch_fills();
    p = g_mmap_common(NULL, span, G_PROT_READ | G_PROT_WRITE, 2 | G_MAP_ANONYMOUS, -1, 0, caller);
    t_as_touched = false;
    if (p == G_MAP_FAILED) return NULL;
    before_system_write(p, MG_PAGE);   /* (its header's page) */
    return (u8 *)p;
}

/* Of the block's pages none is there but the first, which its header is in, and at the most the others of those 64 KB: nobody has written into it. */
static bool touched_by_nobody(const u8 *base)
{
    region *r;
    bool nobody;
    mg_lock_acquire(&g_region_lock);
    r = region_of(base);
    nobody = r && r->base == base && r->gone_pages + 65536 / MG_PAGE >= r->size / MG_PAGE;
    mg_lock_release(&g_region_lock);
    return nobody;
}

static int g_munmap(void *addr, size_t len);
static void touched_unmap(u8 *base, size_t span) { g_munmap(base, span); }

static int g_munmap(void *addr, size_t len)
{
    region *r;
    size_t size = MG_ALIGN_UP(len, MG_PAGE);
    u8 *keep_lo, *keep_hi, *at, *end;
    mg_trace("munmap(%p, %u)", addr, (unsigned)len);
    /* (An address inside a page, or no length: refused, as Linux refuses it, and nothing is unmapped. It took the whole page away.) */
    if (((mg_addr)addr & (MG_PAGE - 1)) || !size) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    ahead_settle(addr, size, true);
    lazy_forget(addr, size);
    /* (System calls of code the app wrote there, made the core's, are no longer: mg_patch_code_written.) */
    if (size) mg_patch_code_forget((const u8 *)addr, size);
    /*
     * What a library loaded into the app's own range occupies stays mapped (mg_ld_placed_overlap): its image, and the code
     * the patcher added right after it, which on Android is the free end of the range. Chromium's linker unmaps that end
     * once the library is in, and the stubs there went with it.
     */
    if (size && mg_ld_placed_overlap(addr, size, &keep_lo, &keep_hi)) {
        if ((u8 *)addr < keep_lo) g_munmap(addr, (size_t)(keep_lo - (u8 *)addr));
        if (keep_hi < (u8 *)addr + size) g_munmap(keep_hi, (size_t)((u8 *)addr + size - keep_hi));
        return 0;
    }
    /*
     * A writable shared file mapping's pages go to its file first, the mappings' lock let go while the file is read and
     * written (write_back_out). (What another thread writes into those pages meanwhile, as they are being unmapped, is lost,
     * as it may be on Linux, where the write and the unmapping race.)
     */
    at = (u8 *)MG_ALIGN_DOWN((mg_addr)addr, (mg_addr)MG_PAGE);
    end = at + size;
    write_back_range(at, size);
    /*
     * Each region the range meets, in turn from its start: as on Linux, every mapping in it goes. (One mapping of the app's may
     * be several regions here, cut where it lost pieces in its middle: region_cut.)
     */
    while (at < end) {
        u8 *whole_from;
        size_t offset, n, whole;
        mg_lock_acquire(&g_region_lock);
        if (!(r = region_of(at))) {
            at = region_above(at, end);
            mg_lock_release(&g_region_lock);
            continue;
        }
        offset = (size_t)(at - r->base);
        n = (size_t)(end - at) < r->size - offset ? (size_t)(end - at) : r->size - offset;
        at += n;
        gone_mark(r, offset, n, false);
        ro_mark(r->base + offset, n, false);
        region_mark(r, offset, n, false);
        if (!r->live_pages) {
            /* The last of it: the reservation goes back. (This thread's last answer, untouched: refused, see hint_followed.) */
            if (r->base == t_last_answer && !r->opened && !r->view) {
                t_answer_refused = true;
                if (r->size != t_refused_size) memset(t_refused, 0, sizeof(t_refused));
                t_refused_size = r->size;
                t_refused[t_refused_at++ % REFUSED_KEPT] = r->base;
            }
            region_unlink(r);
            if (r->file) with_file_drop(r);
            viewed_drop(r);
            if (r->file && r->write_back) mg_atomic_add(&g_write_backs, -1);
            if (r->oat) {
                mg_atomic_add(&g_oat_count, -1);
                g_oat_bytes -= r->view_size;
            }
            mg_lock_release(&g_region_lock);
            if (r->file) mg_atomic_add(&g_file_copies, -1);
            mg_fd_let_go(r->file);
            region_release(r);
            region_free(r);
            continue;
        }
        /*
         * Part of a region: the host frees address space only whole, so the pages go and the addresses stay reserved until
         * the rest has gone too -- but for the pieces of a pieced region the app has no page of any more, which go back now
         * (region_cut). (Under the lock: once it is let go another thread may unmap the rest, and the addresses may be
         * someone else's the moment after.)
         */
        whole_from = r->base + offset;
        whole = 0;
        if (!r->view) {
            u8 *const base = r->base;
            size_t lo = offset, hi = offset;
            /* (Those of its pieces that go whole need not be emptied first, where a piece is no reservation of its own.) */
            if (MG_RESERVATION_PARTS && r->pieced && !r->file) {
                lo = MG_ALIGN_UP(offset, (size_t)PIECE);
                hi = offset + n == r->size ? offset + n : MG_ALIGN_DOWN(offset + n, (size_t)PIECE);
                if (hi <= lo) lo = hi = offset;
            }
            whole_from = base + lo;
            whole = hi - lo;
            if (lo > offset) mg_mem_decommit(base + offset, lo - offset);
            if (offset + n > hi) mg_mem_decommit(base + hi, offset + n - hi);
        }
        /* (An oat view's pages unmapped: no access, as the reservation's that no segment was mapped over.) */
        else if (r->oat && mg_mem_protect(r->base + offset, n, MG_PROT_NONE)) oat_prots(r, offset, n, 0);
        mem_note('U', r->base + offset, n);
        {
            /* (Said, the first times, where it is much: Chrome's linker's range, of which its library took half.) */
            static volatile i32 said;
            const char *whose = r->pieced ? owner_name(r->maker, r->go) : NULL;
            size_t cut = region_cut(r, offset, n, false);
            if (whole && !cut) mg_mem_decommit(whole_from, whole);
            mg_lock_release(&g_region_lock);
            if (cut >= PIECED_MIN / 2 && mg_atomic_add(&said, 1) <= 16)
                mg_info("mmap: %u MB of a reservation (%s) that the app unmapped are the system's again, given back a megabyte at a time",
                        (unsigned)(cut >> 20), whose ? whose : "?");
        }
    }
    return 0;
}

/*
 * The mappings whose maker is one of `libs` -- an ended process's own copies of the libraries (mg_bionic_end_process) --
 * unmapped, all of each, as the kernel unmaps a dead process's: Chrome's renderer reserves 192 MB for its libchrome.so and
 * maps its heaps' super pages, its V8 heap and its shared memory's views from its copy. The bytes they spanned.
 */
u64 mg_mem_unmap_made_by(mg_lib *const *libs, int n)
{
    struct span { u8 *base; size_t size; } *spans = NULL;
    int count = 0, cap = 0, i, k;
    region *r;
    u64 bytes = 0;
    if (n <= 0) return 0;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        for (k = 0; k < n && r->maker != libs[k]; k++) { }
        if (k == n) continue;
        if (count == cap) {
            cap = cap ? cap * 2 : 64;
            spans = (struct span *)mg_realloc(spans, sizeof(*spans) * (size_t)cap);
        }
        spans[count].base = r->base;
        spans[count++].size = r->size;
    }
    mg_lock_release(&g_region_lock);
    /* (Outside the lock, which g_munmap takes: no thread of that process is left to map or unmap meanwhile.) */
    for (i = 0; i < count; i++) {
        g_munmap(spans[i].base, spans[i].size);
        bytes += spans[i].size;
    }
    free(spans);
    return bytes;
}

/* A region's pages the app has and may touch: not unmapped, not made no-access by the app, not given back by madvise since. */
static u32 open_pages(const region *r)
{
    size_t page, n = r->size / MG_PAGE;
    u32 count = 0;
    if (!r->noaccess && !r->gone_pages) return r->live_pages;
    for (page = 0; page < n; page++)
        if (live_has(r, page) && !noaccess_has(r, page) && !gone_has(r, page)) count++;
    return count;
}

void mg_mem_scope_usage(int scope, u64 *own, u64 *views)
{
    struct span { u8 *base; size_t size; u32 open; } *spans = NULL;
    int count = 0, cap = 0, i;
    region *r;
    *own = *views = 0;
    if (scope <= 0) return;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        if (!r->maker || mg_ld_lib_scope(r->maker) != scope) continue;
        if (r->view) {
            *views += (u64)r->live_pages * MG_PAGE;
            continue;
        }
        if (count == cap) {
            cap = cap ? cap * 2 : 64;
            spans = (struct span *)mg_realloc(spans, sizeof(*spans) * (size_t)cap);
        }
        spans[count].base = r->base;
        spans[count].size = r->size;
        spans[count++].open = open_pages(r);
    }
    mg_lock_release(&g_region_lock);
    /* (Windows asked outside the lock: a region unmapped meanwhile is free memory, which counts nothing.) */
    for (i = 0; i < count; i++) {
        const i64 committed = mg_mem_committed(spans[i].base, spans[i].size);
        *own += committed >= 0 ? (u64)committed : (u64)spans[i].open * MG_PAGE;
    }
    free(spans);
}

/*
 * A shared mapping of a file that mremap makes longer is the file's after it too, as on Linux: made anew with its new length,
 * so that what the file has behind the old end is there and what is written to the file later comes into it (region.file), and
 * the old one unmapped, what the app wrote into it in the file by then. SQLite lengthens its mapping of a database so as the
 * database grows (unixRemapfile). Copied into memory of its own, the new part zero, as any other block is here, the mapping
 * showed SQLite zeros and old pages, its own last commits not among them: Opera's store of its tabs had lost three of its five
 * tables a second after it was made, and the browser ended as it used it (Opera 93.2, whose SQLite is Chromium's).
 *
 * The descriptor the new one is made by is the held file's, of its own, closed at once; a view of a file, which holds none,
 * is found again by its path. NULL where `old` is no such mapping, or its file is no more: a block like any other.
 */
static void *file_remap(u8 *old, size_t size, size_t new_size, mg_addr caller)
{
    void *held = NULL, *p;
    char *path = NULL, *host;
    u64 offset = 0, was[2] = { 0, 0 }, id[2];
    u32 ino = 0;
    int prot = G_PROT_READ, fd = -1;
    bool written = false;       /* a view of the file itself that may be written: another one, not a copy (shared_view_wanted) */
    region *r;
    mg_lock_acquire(&g_region_lock);
    r = region_of(old);
    if (r && r->file && (size_t)(old - r->base) < r->file_bytes) {
        held = mg_fd_held_ref(r->file);
        offset = r->file_offset + (u64)(old - r->base);
        if (r->write_back) prot |= G_PROT_WRITE;
    } else if (r && r->view && r->path && r->path_shared) {
        path = mg_strdup(r->path);
        ino = r->path_ino;
        was[0] = r->file_id[0];
        was[1] = r->file_id[1];
        offset = r->path_offset + (u64)(old - r->base);
        prot = r->path_prot;
        written = (prot & G_PROT_WRITE) != 0;
    }
    mg_lock_release(&g_region_lock);
    if (held) {
        write_back_range(old, size);
        fd = mg_fd_install(held, true);
        if (fd < 0) mg_fd_let_go(held);
    } else if (path) {
        host = mg_fs_host_path(path);
        fd = host ? mg_fd_open_host(host, MG_O_READ | (prot & G_PROT_WRITE ? MG_O_WRITE : 0)) : -1;
        free(host);
        /* (Another file is at its path by now.) */
        if (fd >= 0 && was[1] && mg_fd_file_id(fd, id) && (id[0] != was[0] || id[1] != was[1])) {
            mg_fd_close(fd);
            fd = -1;
        }
    }
    if (fd < 0) {
        free(path);
        if (!held) return NULL;
        mg_set_errno(GE_NOMEM);
        return G_MAP_FAILED;
    }
    t_view_again = written;
    p = g_mmap_common(NULL, new_size, prot, G_MAP_SHARED, fd, offset, caller);
    t_view_again = false;
    mg_fd_close(fd);
    if (p != G_MAP_FAILED) {
        g_munmap(old, size);
        /* (Opened by its host path the file has no guest path to give: the old mapping's.) */
        mg_lock_acquire(&g_region_lock);
        r = path ? region_of(p) : NULL;
        if (r && !r->path) {
            r->path = path;
            r->path_ino = ino;
            ino_mapped(ino);
            viewed_add(r);
            path = NULL;
        }
        mg_lock_release(&g_region_lock);
    }
    free(path);
    return p;
}

/*
 * mremap, as allocators use it to shrink or grow a block they mapped (NSS's arenas, Chromium's): shrinking unmaps the
 * tail; growing moves the block (MREMAP_MAYMOVE) to a new private anonymous mapping, readable and writable, with the old
 * bytes copied, since nothing here grows a mapping in place; without MREMAP_MAYMOVE growing fails with ENOMEM, which a
 * caller must expect on Linux too when the pages after are taken. MREMAP_FIXED is not done. A shared mapping of a file
 * stays one (file_remap); one of shared memory moved so is a private copy from then on.
 */
static void *g_mremap(void *old, size_t old_size, size_t new_size, int flags)
{
    size_t o = MG_ALIGN_UP(old_size, MG_PAGE), n = MG_ALIGN_UP(new_size, MG_PAGE);
    void *p;
    if (((mg_addr)old & (MG_PAGE - 1)) || !o || !n || (flags & ~1)) {
        mg_set_errno(GE_INVAL);
        return G_MAP_FAILED;
    }
    lazy_settle(old, o);
    if (n <= o) {
        if (n < o) g_munmap((u8 *)old + n, o - n);
        return old;
    }
    if (!(flags & 1)) {
        mg_set_errno(GE_NOMEM);
        return G_MAP_FAILED;
    }
    if ((p = file_remap((u8 *)old, o, new_size, (mg_addr)CALLER())) != NULL) return p;
    p = g_mmap_common(NULL, n, G_PROT_READ | G_PROT_WRITE, 0x02 | G_MAP_ANONYMOUS, -1, 0, (mg_addr)CALLER());   /* MAP_PRIVATE */
    if (p == G_MAP_FAILED) return p;
    memcpy(p, old, o);
    g_munmap(old, o);
    return p;
}

/*
 * Pages of the app's libraries (not mmap'd memory, so no region's) asked to be writable and executable at once: an inline
 * hook patching the app's own code. Few, and kept as long as the library (mg_mmap_code_gone). Under g_region_lock.
 *
 * What the pages held when asked for so is kept (before) until they are made not writable again, and what the app changed
 * in them is said then, by library, function and offset: the patch of each hook, in the log.
 */
static struct { u8 *lo, *hi, *before; } g_wx_code[64];
static u32 g_wx_code_count;

static bool wx_code_has(const u8 *page)
{
    u32 i;
    for (i = 0; i < g_wx_code_count; i++)
        if (page >= g_wx_code[i].lo && page < g_wx_code[i].hi) return true;
    return false;
}

static bool wx_code_add(u8 *p, size_t size)
{
    u32 i;
    for (i = 0; i < g_wx_code_count; i++)
        if (p >= g_wx_code[i].lo && p + size <= g_wx_code[i].hi) break;
    if (i == g_wx_code_count) {
        for (i = 0; i < g_wx_code_count && g_wx_code[i].lo; i++) {}
        if (i == MG_COUNT(g_wx_code)) return false;
        g_wx_code[i].lo = p;
        g_wx_code[i].hi = p + size;
        g_wx_code[i].before = NULL;
        if (i == g_wx_code_count) g_wx_code_count++;
    }
    if (!g_wx_code[i].before && (g_wx_code[i].before = malloc((size_t)(g_wx_code[i].hi - g_wx_code[i].lo))) != NULL)
        memcpy(g_wx_code[i].before, g_wx_code[i].lo, (size_t)(g_wx_code[i].hi - g_wx_code[i].lo));
    return true;
}

/*
 * A library's addresses given back: what the app patched in it is no more, and what comes to lie there next is another's. Kept
 * past the library, the range of its hook was taken for the next one's there, and copied whole as a page of that was made
 * writable: 548 KB of which three pages were still mapped (the core's tests on a BlackBerry Leap, once in two runs).
 */
void mg_mmap_code_gone(const void *at, size_t size)
{
    const u8 *lo = (const u8 *)at, *hi = lo + size;
    u32 i;
    /* (And the system calls of code it had unpacked there, which are kept by address.) */
    mg_patch_code_forget(lo, size);
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < g_wx_code_count; i++) {
        if (!g_wx_code[i].lo || g_wx_code[i].lo >= hi || g_wx_code[i].hi <= lo) continue;
        free(g_wx_code[i].before);
        g_wx_code[i].lo = g_wx_code[i].hi = g_wx_code[i].before = NULL;
    }
    mg_lock_release(&g_region_lock);
}

u32 mg_mmap_code_kept(void)
{
    u32 i, n = 0;
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < g_wx_code_count; i++) n += g_wx_code[i].lo != NULL;
    mg_lock_release(&g_region_lock);
    return n;
}

static void hex_of(char *out, const u8 *b, size_t n)
{
    static const char digits[] = "0123456789abcdef";
    size_t i;
    for (i = 0; i < n; i++) {
        *out++ = digits[b[i] >> 4];
        *out++ = digits[b[i] & 15];
        if ((i & 3) == 3 && i + 1 < n) *out++ = ' ';
    }
    *out = 0;
}

/*
 * The library and symbol of a changed place in the app's code, for what the log says of it. A walk of the library's symbols
 * (mg_ld_symbol_at), asked only for what is said: once for every halfword the app changed, as it was asked before, it
 * took minutes -- Ark ReCode's libil2cpp.so unpacks 51 MB of its code in place (its init function's packer, 0.1.0.844),
 * and each of some 25 million changed halfwords walked its 5400 symbols as the page went back to executable. Counted for
 * the tests (mg_mmap_code_change_lookups).
 */
static volatile i32 g_change_lookups;

static const char *change_symbol_at(const void *at, const char **lib, const void **sym_addr, const void **base)
{
    mg_atomic_add(&g_change_lookups, 1);
    return mg_ld_symbol_at(at, lib, sym_addr, base);
}

u32 mg_mmap_code_change_lookups(void) { return (u32)mg_atomic_add(&g_change_lookups, 0); }

/* Says the spans that differ between what the page held (before) and what it holds; changes fewer than 8 bytes apart are one span. */
static void wx_code_say(const u8 *lo, const u8 *before, size_t size)
{
    size_t i = 0;
    u32 said = 0;
    while (i < size && said < 8) {
        size_t start, end, k;
        char was[80], now[80];
        const char *lib = NULL, *sym;
        const void *sym_addr = NULL, *base = NULL;
        if (lo[i] == before[i]) {
            i++;
            continue;
        }
        start = i;
        end = i + 1;
        for (k = end; k < size && k < end + 8 && k - start < 32; k++)
            if (lo[k] != before[k]) end = k + 1;
        hex_of(was, before + start, end - start);
        hex_of(now, lo + start, end - start);
        sym = change_symbol_at(lo + start, &lib, &sym_addr, &base);
        mg_info("mprotect: the app changed %u bytes of its code at %p (%s+0x%x %s+0x%x): %s, was %s", (unsigned)(end - start),
                (void *)(lo + start), lib ? lib : "?", (unsigned)(lo + start - (const u8 *)base), sym ? sym : "?",
                sym ? (unsigned)(lo + start - (const u8 *)sym_addr) : 0u, now, was);
        said++;
        i = end;
    }
}

/*
 * Traps the app wrote into its code, for its SIGILL handler to be called there: an inline hook's (Facebook's libdistract
 * makes a hooked function's first instruction `udf #0xfa`, and its handler moves the pc to the hook). Told by what the app
 * changed when it makes the page not writable again: an undefined instruction, Thumb's (0xdeXX) or ARM's (0xe7fXXXfX),
 * written by itself, with what is on either side left as it was -- a hook's trap, not a part of other code.
 *
 * The phone's system takes Thumb's `udf #0xf8` to `#0xff` for its own: met in an app's code, `udf #0xfa` reached no fault
 * handler, and the thread went on at the next instruction with r0 to r2 changed (Instagram's hook on __cxa_throw: the
 * function got garbage for its arguments and wrote through it). Those are made `udf #0`, which is reported as any other
 * undefined instruction; the others are left as they are. A fault at a trap so recorded is the app's SIGILL
 * (mg_signal_fault).
 *
 * On x86 and x86_64 a trap is one byte of an instruction user code may not run -- cli (0xfa), sti (0xfb), hlt (0xf4),
 * which Linux answers with SIGSEGV -- or ud2 (0f 0b), SIGILL, written by itself, with the bytes on either side left as
 * they were. Facebook's Lyra hooks __cxa_init_primary_exception in the app's own libc++_shared.so so: sti over its first
 * byte (push rbp), its SIGSEGV handler sending the thread to the hook. The fault was taken for the app's crash, and
 * Facebook ended half a minute into its start (STATUS_PRIVILEGED_INSTRUCTION, 0.1.0.734 x64, issue #39).
 *
 * Kept for as long as the app runs: at most 256, under g_region_lock.
 */
#define APP_TRAP_THUMB 0xde00u
static struct { mg_addr at; u32 value; u8 size; } g_app_traps[256];
static u32 g_app_trap_count;

/* `size` bytes at `at`, `value` as they read in this processor's order. */
static bool app_trap_add(mg_addr at, u32 value, u8 size)
{
    u32 i;
    bool ok = true;
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < g_app_trap_count && g_app_traps[i].at != at; i++) {}
    if (i == g_app_trap_count) {
        if (i == MG_COUNT(g_app_traps)) ok = false;
        else g_app_trap_count++;
    }
    if (ok) {
        g_app_traps[i].at = at;
        g_app_traps[i].value = value;
        g_app_traps[i].size = size;
    }
    mg_lock_release(&g_region_lock);
    return ok;
}

/* For the fault handler: pc is a trap the app wrote, and still there. (Every fault asks: one in an app that wrote none takes no lock.) */
bool mg_mmap_app_trap(mg_addr pc)
{
    u32 i;
    bool found = false;
    if (!*(volatile u32 *)&g_app_trap_count) return false;
    mg_lock_acquire(&g_region_lock);
    for (i = 0; i < g_app_trap_count && !found; i++) {
        if (g_app_traps[i].at != pc) continue;
        if (g_app_traps[i].size == 4) found = mg_rd32((const void *)pc) == g_app_traps[i].value;
        else if (g_app_traps[i].size == 2) found = mg_rd16((const void *)pc) == g_app_traps[i].value;
        else found = *(const u8 *)pc == g_app_traps[i].value;
    }
    mg_lock_release(&g_region_lock);
    return found;
}

#if MG_ARCH_ARM32
static bool same16(const u8 *lo, const u8 *before, size_t i, size_t n) { return i >= n || (lo[i] == before[i] && lo[i + 1] == before[i + 1]); }
#endif

#if MG_ARCH_X86 || MG_ARCH_X86_64
/* Whether [lo + from, lo + to) is as it was (what lies outside [0, n) counts as so). */
static bool same_bytes(const u8 *lo, const u8 *before, size_t from, size_t to, size_t n)
{
    size_t k;
    for (k = from; k < to && k < n; k++)
        if (lo[k] != before[k]) return false;
    return true;
}
#endif

/*
 * The traps among what changed in [lo, lo + n): recorded, and the system's own made udf #0 (pages outside [p, p + size) put
 * back executable). Each processor's own: x86's bytes read as ARM's would be taken for traps, and the other way round.
 */
static void wx_code_traps(u8 *lo, const u8 *before, size_t n, const u8 *p, size_t size)
{
    size_t i;
#if MG_ARCH_X86 || MG_ARCH_X86_64
    (void)p;
    (void)size;
    for (i = 0; i < n; i++) {
        const char *lib = NULL;
        const void *base = NULL;
        size_t len;
        u8 b = lo[i];
        if (b == before[i] && !(b == 0x0F && i + 1 < n && lo[i + 1] != before[i + 1])) continue;
        if (b == 0xFA || b == 0xFB || b == 0xF4) len = 1;
        else if (b == 0x0F && i + 1 < n && lo[i + 1] == 0x0B) len = 2;
        else continue;
        if (!same_bytes(lo, before, i >= 4 ? i - 4 : 0, i, n) || !same_bytes(lo, before, i + len, i + len + 4, n)) continue;
        if (!app_trap_add((mg_addr)(lo + i), len == 1 ? b : mg_rd16(lo + i), (u8)len)) {
            mg_note_once("mprotect: more traps in the app's code than are kept; %p is left as it is", (void *)(lo + i));
            continue;
        }
        change_symbol_at(lo + i, &lib, NULL, &base);
        mg_info("mprotect: a trap the app wrote at %p (%s+0x%x), %s, is its %s", (void *)(lo + i), lib ? lib : "?",
                (unsigned)(lo + i - (const u8 *)base), len == 2 ? "ud2" : b == 0xFA ? "cli" : b == 0xFB ? "sti" : "hlt",
                len == 2 ? "SIGILL" : "SIGSEGV");
        i += len - 1;
    }
#elif MG_ARCH_ARM32
    for (i = 0; i + 2 <= n; i += 2) {
        u16 now = (u16)(lo[i] | lo[i + 1] << 8);
        u32 word;
        u8 *page = (u8 *)MG_ALIGN_DOWN((mg_addr)(lo + i), (mg_addr)MG_PAGE);
        const char *lib = NULL;
        const void *base = NULL;
        if (same16(lo, before, i, n)) continue;
        if ((now & 0xff00u) == 0xde00u && (i < 2 || same16(lo, before, i - 2, n)) && same16(lo, before, i + 2, n)) {
            u16 put = (now & 0xfff8u) == 0xdef8u ? (u16)APP_TRAP_THUMB : now;
            if (!app_trap_add((mg_addr)(lo + i), put, 2)) {
                mg_note_once("mprotect: more traps in the app's code than are kept; %p is left as it is", (void *)(lo + i));
                continue;
            }
            change_symbol_at(lo + i, &lib, NULL, &base);
            if (put != now) {
                mg_mem_protect(page, MG_PAGE, MG_PROT_RW);
                *(volatile u16 *)(lo + i) = put;
                if (page < p || page >= p + size) {
                    mg_mem_protect(page, MG_PAGE, MG_PROT_RX);
                    mg_icache_flush(page, MG_PAGE);
                }
            }
            mg_info("mprotect: a trap the app wrote at %p (%s+0x%x), udf #0x%x, is its SIGILL%s", (void *)(lo + i), lib ? lib : "?",
                    (unsigned)(lo + i - (const u8 *)base), now & 0xffu, put != now ? "; made udf #0, as the system keeps that one" : "");
            continue;
        }
        if (!(i & 2) && i + 4 <= n) {
            word = (u32)now | (u32)(lo[i + 2] | lo[i + 3] << 8) << 16;
            if ((word & 0xfff000f0u) == 0xe7f000f0u && (i < 4 || (same16(lo, before, i - 4, n) && same16(lo, before, i - 2, n))) &&
                same16(lo, before, i + 4, n) && same16(lo, before, i + 6, n) && app_trap_add((mg_addr)(lo + i), word, 4)) {
                change_symbol_at(lo + i, &lib, NULL, &base);
                mg_info("mprotect: a trap the app wrote at %p (%s+0x%x), an ARM udf, is its SIGILL", (void *)(lo + i), lib ? lib : "?",
                        (unsigned)(lo + i - (const u8 *)base));
                i += 2;
            }
        }
    }
#else
    (void)lo;
    (void)before;
    (void)n;
    (void)p;
    (void)size;
    (void)i;
    (void)app_trap_add;
#endif
}

/* Pages of g_wx_code made not writable: what the app changed in them is said, its traps found, and what they held let go. */
static void wx_code_written(u8 *p, size_t size)
{
    u32 i;
    for (i = 0;; i++) {
        u8 *lo, *before;
        size_t n;
        mg_lock_acquire(&g_region_lock);
        if (i >= g_wx_code_count) {
            mg_lock_release(&g_region_lock);
            return;
        }
        lo = g_wx_code[i].lo;
        n = (size_t)(g_wx_code[i].hi - lo);
        before = g_wx_code[i].before;
        if (before && lo < p + size && p < lo + n) g_wx_code[i].before = NULL;
        else before = NULL;
        mg_lock_release(&g_region_lock);
        if (before) {
            wx_code_say(lo, before, n);
            wx_code_traps(lo, before, n, p, size);
            free(before);
        }
    }
}

/*
 * The flag trace-hooks: the first bytes of memory the app mapped writable and executable at once, as it makes them
 * executable only (by mprotect) -- a hook's trampoline, and a JIT's code, which is why it is a flag.
 */
static void wx_region_say(const u8 *p)
{
    static int wanted = -1;
    static volatile i32 said;
    char hex[3 * 128];
    if (wanted < 0) wanted = mg_flag("trace-hooks") ? 1 : 0;
    if (!wanted || mg_atomic_add(&said, 1) > 32) return;
    hex_of(hex, p, 64);
    mg_info("mprotect: code the app wrote at %p: %s", (const void *)p, hex);
    hex_of(hex, p + 64, 64);
    mg_info("mprotect: code the app wrote at %p: %s", (const void *)(p + 64), hex);
}

/* Whether [p, p + size) is within the calling thread's own stack, its lowest 64 KB above its lowest page (g_mprotect). */
static bool own_stack_bottom(const u8 *p, size_t size)
{
    void *lo = NULL, *hi = NULL;
    mg_thread_stack_bounds(&lo, &hi);
    return lo && hi && size && p >= (const u8 *)lo + MG_PAGE && p + size <= (const u8 *)lo + 64 * 1024 && p + size <= (const u8 *)hi;
}

/*
 * Whether the app could write into its anonymous memory at `p` until now, so that what it asks to run holds code it put there. Asked before
 * the mprotect gives it more; where the host cannot say a page's access, by some page of the region having been opened. (The caller holds
 * the region lock.)
 */
static bool could_be_written(const region *r, const u8 *p)
{
    bool committed = false;
    int had = -1;
    if (!r || !r->anon || r->view || !r->opened) return false;
    return !mg_mem_page_state(p, &committed, &had) || (committed && had == MG_PROT_RW);
}

/* How much memory asked for as writable and executable at once is looked through for system calls written there: a library's code, not a JIT's whole area. */
#define WRITTEN_AND_RUN_MOST (1u << 20)

static int mprotect_done(void *addr, size_t len, int prot)
{
    size_t size = MG_ALIGN_UP(len, MG_PAGE);
    u8 *p = (u8 *)addr, *past = NULL;
    region *in;
    bool owned, filled = false;
    /*
     * An address inside a page is refused, as Linux refuses it. Rounding it down protected a page the caller did not name:
     * Gojek's protection library asks for a guard page at an address it has not aligned (a block's start plus its header and
     * 4096), goes on when that is refused, and writes to the page before it -- which was the page this made no-access.
     */
    if ((mg_addr)addr & (MG_PAGE - 1)) {
        mg_trace("mprotect(%p, %u, prot %d): not the start of a page, refused", addr, (unsigned)len, prot);
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (!size) return 0;               /* (nothing to protect is protected) */
    ahead_settle(addr, size, false);
    lazy_settle(p, size);
    /* (Over an oat view and what lies next to it -- the rest of ART's reservation, a region of its own: each in turn.) */
    if (g_oat_count && size) {
        u8 *const cut = oat_cut(p, size);
        if (cut) {
            const int a = g_mprotect(p, (size_t)(cut - p), prot), b = g_mprotect(cut, (size_t)(p + size - cut), prot);
            return a ? a : b;
        }
    }
    mg_lock_acquire(&g_region_lock);
    in = region_of(p);
    owned = in != NULL;
    if (in && size > (size_t)(in->base + in->size - p) && region_of(in->base + in->size)) past = in->base + in->size;
    mg_lock_release(&g_region_lock);
    /* (Over mappings of the app's that lie side by side, one range to Linux: each in turn, as mmap(MAP_FIXED) has it.) */
    if (past) {
        const int first = g_mprotect(p, (size_t)(past - p), prot);
        return first ? first : g_mprotect(past, (size_t)(p + size - past), prot);
    }
    if (!owned) {
        /*
         * A library's own pages (an inline hook's, an unpacker's), once it is linked: one another thread is still linking
         * is in maps already, and an app's thread that found it there is made to wait for that (mg_ld_wait_linked: Asphalt
         * 9's mod menu patches libAsphalt9.so so). What of them is in a text its copies share, or filled as touched
         * (ld/mg_ld_text.c), is filled now and the app's from now on; written, a page becomes a copy of its own.
         */
        owned = mg_ld_wait_linked(p);
        if (owned) mg_ld_text_settle(p, size);
#if MG_ARCH_ARM32
        /* (Of pages run from a translation of them, arm/mg_shadow.c, what was made of them so far.) */
        if (owned && (prot & (G_PROT_WRITE | G_PROT_EXEC))) mg_shadow_drop(p, size, false);
#endif
    }
    mg_trace("mprotect(%p, %u, prot %d)%s", addr, (unsigned)len, prot, owned ? "" : " -- not the app's memory, left alone");
    if (!owned) {
        /* An inline hook may target a bionic export implemented in the host
         * executable. Do not promise executable access we cannot grant: the
         * caller would then patch read-only host code (WhatsApp's abort hook).
         * Keep the existing treatment of non-executable stack guard requests. */
        if (prot & G_PROT_EXEC) {
            mg_warn("mprotect(%p, %u, prot %d): host memory, executable access refused", addr, (unsigned)len, prot);
            mg_set_errno(GE_ACCES);
            return -1;
        }
        /*
         * The bottom of the calling thread's own stack, where ART puts the page that ends it for its compiled code
         * (Thread::InstallImplicitProtection, ProtectStack and UnprotectStack): a frame's entry loads 16 KB below sp, and
         * the fault on that page is a stack overflow ART's fault handler turns into StackOverflowError
         * (mg_libc_misc.c, mg_signal_runtime_fault). Done as asked, within the stack's lowest 64 KB and above its lowest
         * page; no access is the host's end of a stack (mg_mem_stack_end): on Windows a guard page, as the page above the
         * lowest one is already (a thread that runs Android code has its stack committed so, mg_thread_whole_stack), and
         * guarded again after ART's StackOverflowError. Where the host cannot, as before.
         */
        if (own_stack_bottom(p, size) && ((prot & 7) ? mg_mem_protect(p, size, host_prot(prot)) : mg_mem_stack_end(p, size))) {
            mg_trace("mprotect(%p, %u, prot %d): the bottom of the thread's own stack, as asked", addr, (unsigned)len, prot);
            return 0;
        }
        /*
         * Memory the app did not get from mmap and that is not one of its
         * libraries: a thread's stack, where Android code puts a guard page
         * of its own, or something found by reading the process's map. Those
         * are the host's -- a Windows stack has its own guard page, and
         * changing a page of it, or of anything else of the system's, breaks
         * whoever owns it. The app is told it worked.
         */
        static volatile i32 said;
        if (mg_mem_there(p) == 0) {    /* (nothing at all: ENOMEM, as Linux says) */
            mg_set_errno(GE_NOMEM);
            return -1;
        }
        if (mg_atomic_add(&said, 1) <= 6)
            mg_warn("mprotect(%p, %u, prot %d): not memory this layer gave the app; left as it is", addr, (unsigned)len, prot);
        return 0;
    }
    {
        /* Memory of a region of the app's that may have been reserved alone (PROT_NONE, see mmap) is committed to be given access. */
        region *r;
        bool view;
        mg_lock_acquire(&g_region_lock);
        r = region_of(p);
        view = r && r->view;
        /*
         * A copy-on-write view of the runtime's (region.cow): read-only on the host, whatever is asked, a page written made a
         * copy at the write's fault (fix_fault_kind) where the access the app last gave allows it.
         */
        if (r && r->cow) {
            /* (A view other mappings share, cow_again: none of their access taken by this one's.) */
            const int host = (prot & 7) || cow_shared(r) ? MG_PROT_R : MG_PROT_NONE;
            const size_t off = (size_t)(p - r->base), n = size < r->size - off ? size : r->size - off;
            r->cow_write = (prot & G_PROT_WRITE) != 0;
            noaccess_mark(r, off, n, !(prot & 7));
            mg_lock_release(&g_region_lock);
            if (prot & G_PROT_EXEC) {
                mg_set_errno(GE_ACCES);
                return -1;
            }
            return mg_mem_protect(p, size, host) ? 0 : (mg_set_errno(GE_ACCES), -1);
        }
        /* (Pages madvise gave back are the app's to say the access of again: committed below if given some, zero.) */
        if (r) {
            size_t off = (size_t)(p - r->base), n = size < r->size - off ? size : r->size - off;
            if (r->gone_pages) gone_mark(r, off, n, false);
            noaccess_mark(r, off, n, !(prot & 7));
            ro_mark(p, n, r->anon && only_read(prot));
            if (r->oat) oat_prots(r, off, n, prot);
            filled = (prot & G_PROT_WRITE) && (prot & G_PROT_EXEC) && size <= WRITTEN_AND_RUN_MOST && could_be_written(r, p);
            if (prot & 7) r->opened = true;
            if (r->file) r->file_prot = host_prot(prot);
            mem_note((prot & 7) ? 'A' : 'P', p, n);
        }
        mg_lock_release(&g_region_lock);
        if (r && !view && (prot & 7) && !mg_mem_commit(p, size, MG_PROT_RW)) {
            mg_set_errno(GE_NOMEM);
            return -1;
        }
        if (r && !view && !(prot & 7)) {
            /* No access: for what is committed; what is not is no-access already. */
            return mg_mem_protect_committed(p, size, MG_PROT_NONE) ? 0 : (mg_set_errno(GE_ACCES), -1);
        }
    }
    if ((prot & G_PROT_WRITE) && (prot & G_PROT_EXEC)) {
        region *r;
        bool kept, rwx = rwx_on(), libc_code;
        size_t held = 0;
        /*
         * The system's libc.so's own pages and its linker's (tools/libc-so.py: stubs, nothing of them walked or patched), as Android's libc.so's
         * are once an app asks so: run while they are written. An app hooks its functions inline -- AppGuard, Ark ReCode's
         * protection, ___close and __openat -- and the stubs a page shares with the one hooked (__aeabi_memcpy with __openat on
         * 32-bit ARM) run on, in the hook's own thread and in others, while the page is writable. By turns, each was a fault
         * and a flip, and under qemu, whose faults do not say a write, the hook's write to a page flipped back to executable
         * ended the process.
         */
        libc_code = rwx && mg_ld_is_megler_runtime_lib(mg_ld_lib_of(p)) &&
                    mg_ld_lib_of(p + size - 1) == mg_ld_lib_of(p);
        mg_lock_acquire(&g_region_lock);
        r = region_of(p);
        if (r) r->wx = true;
        kept = r || wx_code_add(p, size);
        /* (Another library's pages, which an inline hook patches, are written and run by turns still: what the app writes
           into its code is looked at as the page goes back to executable, for the traps it sets, wx_code_written; and a page
           of code a library unpacked is walked as it first runs, mg_ld_code_unpacked.) */
        rwx = rwx && (r ? !r->view : libc_code);
        if (r && filled) held = (size_t)(r->base + r->size - p) < size ? (size_t)(r->base + r->size - p) : size;
        mg_lock_release(&g_region_lock);
        /* What the app wrote there before it asked: the system calls of it, as below where it asks to run it alone (a library of Tencent's
           fills a page with its own copies of bionic's syscall() and asks for all three at once). What it writes there after is not looked at. */
        if (held) mg_patch_code_written(p, held);
        if (!kept) mg_note_once("mprotect: writable and executable at once, more library pages than are kept (%p); it stays as it is", addr);
        else if (rwx && mg_mem_protect(p, size, MG_PROT_RWX)) mg_icache_flush(p, size);
        else mg_mem_protect(p, size, MG_PROT_RW);
        return 0;
    }
    if (!(prot & G_PROT_WRITE)) {
        region *r;
        bool wx, code = false;
        size_t n = 0;
        wx_code_written(p, size);
        mg_lock_acquire(&g_region_lock);
        r = region_of(p);
        wx = r && r->wx;
        /*
         * Anonymous memory of the app's made executable: code it wrote there, whose system calls by number are made the
         * core's before it runs where they have a call's shape (arm/mg_patch.c, mg_patch_code_written, says why only
         * those), as a library's are as it is loaded -- T-Bank's and Mir Pay's protection unpacks its code so. Its pages are
         * writable still (committed so above); a view of shared memory is left as it is, its pages another mapping's too.
         */
        if (r && r->anon && !r->view && (prot & G_PROT_EXEC)) {
            n = (size_t)(r->base + r->size - p);
            if (n > size) n = size;
            code = true;
        }
        mg_lock_release(&g_region_lock);
        if (code) mg_patch_code_written(p, n);
        /* A library's own pages that it wrote (an unpacker's): what of them was packed when it was loaded, walked now (x86; 32-bit
           ARM: the code its init function unpacked, arm/mg_patch.c). */
        if (!r && (prot & G_PROT_EXEC)) mg_ld_code_unpacked(p, size);
        if (wx && (prot & G_PROT_EXEC)) wx_region_say(p);
    }
    if (!mg_mem_protect(p, size, host_prot(prot))) {
        mg_set_errno(GE_ACCES);
        return -1;
    }
    if (prot & G_PROT_EXEC) mg_icache_flush(p, size);
#if MG_ARCH_ARM32
    if (prot & G_PROT_EXEC) mg_shadow_protect(p, size);
#endif
    return 0;
}

static int g_mprotect(void *addr, size_t len, int prot)
{
    const int r = mprotect_done(addr, len, prot);
    if (mg_touch_on > 0 && !r) touch_again((const u8 *)addr, len);
    return r;
}

/* A write-or-execute fault in a region, or a library's page, that wants both: give the page what this access needs. */
/* A fault in a region of the app's that nothing here repaired: the page's state as this layer and the host see it, and its last changes. */
static void say_unrepaired(mg_addr address, bool write, bool exec)
{
    static volatile i32 said;
    u8 *page = (u8 *)MG_ALIGN_DOWN(address, (mg_addr)MG_PAGE);
    char state[300], events[600], host[80];
    bool committed = false;
    int prot = -2;
    region *r;
    mg_lock_acquire(&g_region_lock);
    r = region_of((const void *)address);
    if (!r) {
        mg_lock_release(&g_region_lock);
        return;
    }
    if (mg_atomic_add(&said, 1) > 6) {
        mg_lock_release(&g_region_lock);
        return;
    }
    {
        size_t index = (size_t)(page - r->base) / MG_PAGE;
        snprintf(state, sizeof(state), "region %08x+%u (%s%s%s%s), the page %s, %s, %s", (unsigned)(mg_addr)r->base, (unsigned)r->size,
                 r->anon ? "anonymous" : "not anonymous", r->view ? ", a view" : "", r->file ? ", a file's" : "", r->wx ? ", written and run" : "",
                 live_has(r, index) ? "the app's" : "unmapped", noaccess_has(r, index) ? "made no-access by the app" : "not made no-access",
                 gone_has(r, index) ? "given back" : "not given back");
    }
    mem_events_of(page, events, sizeof(events));
    mg_lock_release(&g_region_lock);
    if (mg_mem_page_state(page, &committed, &prot))
        snprintf(host, sizeof(host), "%s, access %d", committed ? "committed" : "not committed", prot);
    else
        snprintf(host, sizeof(host), "nothing (it cannot say)");
    mg_warn("mmap: a fault at %08x (%s) not repaired: %s; the host says %s; its last changes:%s", (unsigned)address,
            write ? "written" : exec ? "run" : "read", state, host, events[0] ? events : " none kept");
}

static bool fix_fault(mg_addr address, bool write, bool exec, mg_addr pc);

bool mg_mmap_fix_fault(mg_addr address, bool write, bool exec, mg_addr pc)
{
    if (fix_fault(address, write, exec, pc)) return true;
    say_unrepaired(address, write, exec);
    return false;
}

/*
 * The page already has the access the fault wanted: another thread repaired it meanwhile -- two threads touching the same
 * pages given back at once, the second's fault handled after the first had committed them again (Play Store's WebView ended
 * so, PartitionAlloc writing a slot span's free list on two threads) -- and the instruction is to run again. Three times
 * running at the same address on a thread is no race: the fault is then the app's. Running: each fault within 50 ms of the
 * one before, the instruction run again in between. Faults further apart are races of their own, each repaired, and were
 * counted together: Chrome's renderer writes the same word of a slot span each time its pages are given back and taken
 * again, about once a second, and the fourth such race in Speedometer was taken for the app's fault -- its page committed
 * and writable -- and ended the renderer (HP Elite x3, 0.1.0.798, at 4faf9bfc; the same address had been repaired so before).
 */
static MG_THREAD_LOCAL mg_addr t_retried_at;
static MG_THREAD_LOCAL u64 t_retried_ns;
static MG_THREAD_LOCAL int t_retries;
static bool now_accessible(const u8 *page, mg_addr address, bool write)
{
    bool committed = false;
    int prot = -2;
    u64 now;
    if (!mg_mem_page_state(page, &committed, &prot) || !committed) return false;
    if (!(prot == MG_PROT_RW || (!write && (prot == MG_PROT_R || prot == MG_PROT_RX)))) return false;
    now = mg_time_monotonic_ns();
    if (t_retried_at != address || now - t_retried_ns > 50000000ull) {
        t_retried_at = address;
        t_retries = 0;
    }
    t_retried_ns = now;
    return ++t_retries <= 3;
}

/*
 * Whether a region wanted writable and executable at once is made so on the host (mg_mem_rwx; the flag no-rwx: never).
 * Found out by mmap and mprotect, which ask first; the fault handler only reads what they found (rwx_known): asking reads
 * a flag file and, on Windows, runs a probe, neither of which a fault handler may do.
 */
static volatile i32 g_rwx = -1;

static bool rwx_on(void)
{
    if (g_rwx < 0) g_rwx = mg_flag("no-rwx") ? 0 : mg_mem_rwx() ? 1 : 0;
    return g_rwx > 0;
}

static bool rwx_known(void) { return g_rwx > 0; }

/* Whether `address` is on a page written and run by turns: a region asked writable and executable, or a library's page so. */
bool mg_mmap_wx_page(mg_addr address)
{
    region *r;
    bool wx;
    u8 *page = (u8 *)MG_ALIGN_DOWN(address, (mg_addr)MG_PAGE);
    mg_lock_acquire(&g_region_lock);
    r = region_of((const void *)address);
    wx = r ? r->wx : wx_code_has(page);
    mg_lock_release(&g_region_lock);
    return wx;
}

/*
 * The faults fix_fault repaired, by kind (mg_mmap_fault_kinds): a page madvise gave back, touched again; a page another
 * thread repaired meanwhile; a page of the app's this layer left decommitted, healed; a page written and run by turns,
 * flipped (or made writable and executable at once again). The exception line of run/mg_cpu.c says them apart.
 */
static volatile i32 g_fixed_back, g_fixed_race, g_fixed_heal, g_fixed_wx, g_fixed_lazy, g_fixed_cow;

void mg_mmap_fault_kinds(u32 *back, u32 *race, u32 *heal, u32 *wx, u32 *lazy)
{
    /* (And the pages of copy-on-write views made copies as written: region.cow.) */
    if (lazy) *lazy = (u32)g_fixed_lazy + (u32)g_fixed_cow;
    if (back) *back = (u32)g_fixed_back;
    if (race) *race = (u32)g_fixed_race;
    if (heal) *heal = (u32)g_fixed_heal;
    if (wx) *wx = (u32)g_fixed_wx;
}

/* Whether the app may write this page of a copy-on-write view of its (region.cow_write says it of all it may touch). */
static bool cow_page(const region *r, size_t index) { return live_has(r, index) && !noaccess_has(r, index); }

/*
 * The pages of a copy-on-write view one write's fault makes writable, `index`'s among them: that page alone for the view's
 * first faults -- a hook writes a page or two of a library, and Windows charges the process for each page it makes writable
 * so, written or not --, then what of the 64 KB around it the app may write, then of the 256 KB. dex2oat writes nearly every
 * page of an app's DEX files (the instructions it makes quicker), each with a fault of its own: 880 a second as it compiled
 * the Play Store on the HP Elite x3, a tenth of the threads' time.
 */
static size_t cow_run(const region *r, size_t index, size_t *pages)
{
    const size_t span = r->cow_faults < 16 ? 1 : r->cow_faults < 48 ? 16 : 64, all = (r->size + MG_PAGE - 1) / MG_PAGE;
    const size_t from = index & ~(span - 1), to = all - from < span ? all : from + span;
    size_t a = index, b = index + 1;
    while (a > from && cow_page(r, a - 1)) a--;
    while (b < to && cow_page(r, b)) b++;
    *pages = b - a;
    return a;
}

static bool fix_fault_kind(mg_addr address, bool write, bool exec, mg_addr pc);

static bool fix_fault(mg_addr address, bool write, bool exec, mg_addr pc)
{
    return fix_fault_kind(address, write, exec, pc);
}

static bool fix_fault_kind(mg_addr address, bool write, bool exec, mg_addr pc)
{
    /* A page of a private file mapping filled as touched, touched first (lazy_fill). */
    if (lazy_fill(address, write)) {
        mg_atomic_add(&g_fixed_lazy, 1);
        return true;
    }
    region *r;
    bool wx, rwx, back = false;
    u8 *page = (u8 *)MG_ALIGN_DOWN(address, (mg_addr)MG_PAGE);
    if (!exec && g_cow_views) {
        /*
         * A page of a copy-on-write view the app may write (region.cow): made a copy of its own now, and the write goes on.
         * Any fault there that is not a run is a write -- the view is readable wherever the app may read it, no-access where
         * it may not (then cow_write is off) -- and a host that cannot tell a write from a read (Linux on ARM) says read.
         */
        bool cow;
        u32 sharers = 0;
        u8 *run = page;
        size_t pages = 1;
        mg_lock_acquire(&g_region_lock);
        r = region_of((const void *)address);
        cow = r && r->cow && r->cow_write && cow_page(r, (size_t)(page - r->base) / MG_PAGE);
        if (cow && !cow_shared(r)) {
            run = r->base + cow_run(r, (size_t)(page - r->base) / MG_PAGE, &pages) * MG_PAGE;
            r->cow_faults++;
        }
        /*
         * (A view other mappings share, cow_again: the mappings at one address, whichever of them may write it. Each of them
         * has its pages no longer the file's alone from now on, and no mapping shares it any more.)
         */
        if (r && cow_shared(r)) {
            region *s;
            for (s = g_regions; s && !cow; s = s->next)
                cow = s->view == r->view && s->cow_write && cow_page(s, (size_t)(page - s->base) / MG_PAGE);
            sharers = (u32)*r->view_users;
        }
        if (cow) {
            region *s;
            for (s = g_regions; s; s = s->next)
                if (s == r || (r->view_users && s->view == r->view)) s->cow_written = true;
        }
        mg_lock_release(&g_region_lock);
        if (cow && (mg_mem_protect_copies(run, pages * MG_PAGE) || (pages > 1 && mg_mem_protect_copies(page, MG_PAGE)))) {
            static volatile i32 said;
            mg_atomic_add(&g_fixed_cow, 1);
            if (sharers > 1 && !mg_atomic_xchg(&said, 1))
                mg_warn("mmap: a page of a copy-on-write view %u mappings share (the same bytes of a file, mapped privately again) "
                        "was written at %p: the copy is every one of theirs (the flag mmap-cow-own-views gives each a view of its own)",
                        (unsigned)sharers, (void *)page);
            return true;
        }
    }
    if (g_gone) {
        /* A page madvise gave back, touched: committed again, zero, with the others given back of its 64 KB. */
        mg_lock_acquire(&g_region_lock);
        r = region_of((const void *)address);
        if (r && gone_has(r, (size_t)(page - r->base) / MG_PAGE)) {
            size_t block = (size_t)(page - r->base) & ~(size_t)0xFFFF;
            back = gone_back(r, block, 0x10000 < r->size - block ? 0x10000 : r->size - block) && !gone_has(r, (size_t)(page - r->base) / MG_PAGE);
        }
        mg_lock_release(&g_region_lock);
        if (back && !exec) {
            mg_atomic_add(&g_fixed_back, 1);
            return true;
        }
    }
    if (g_views_cuts != t_cuts_seen) {
        /* A file was cut under its views since, or is being cut now (mg_mem_views_cut): they are back once the lock is let go. (Each time is another: now_accessible's three tries are for one.) */
        mg_lock_acquire(&g_region_lock);
        t_cuts_seen = g_views_cuts;
        mg_lock_release(&g_region_lock);
        t_retries = 0;
    }
    if (!back && !exec && now_accessible(page, address, write)) {
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) <= 4)
            mg_info("mmap: a fault at %08x (%s) found its page there already, repaired by another thread: run again", (unsigned)address,
                    write ? "written" : "read");
        mg_atomic_add(&g_fixed_race, 1);
        return true;
    }
    if (!back && !exec) {
        /*
         * A page of the app's anonymous memory that it has and did not make no-access, which the host has no longer committed
         * and nothing marked as given back: one of this layer's decommits left it so. Committed again, zero, as a page
         * given back is, and said (the first few times) with what was last done to it, so that the way it got there is found.
         * (Not a page of a region written and run by turns, whose faults are flips: below.)
         */
        bool heal = false, committed = true, known = false;
        int prot = 0;
        char events[600];
        mg_lock_acquire(&g_region_lock);
        r = region_of((const void *)address);
        if (r && r->anon && !r->view && !r->file && !r->wx) {
            size_t index = (size_t)(page - r->base) / MG_PAGE;
            known = mg_mem_page_state(page, &committed, &prot);
            if (live_has(r, index) && !noaccess_has(r, index) && (known || !ro_has(page))) {
                /* Not committed: committed again, zero. Committed with no access, which the app did not ask for: given it back. */
                if (!known || !committed) heal = mg_mem_commit(page, MG_PAGE, MG_PROT_RW);
                else if (prot == MG_PROT_NONE) heal = mg_mem_protect(page, MG_PAGE, MG_PROT_RW);
                if (heal) mem_note('F', page, MG_PAGE);
            }
        }
        if (heal) mem_events_of(page, events, sizeof(events));
        mg_lock_release(&g_region_lock);
        if (heal) {
            static volatile i32 said;
            /* (Where the host does not say a page's state, two threads that touch one given back at once look so: the second's fault, too late.) */
            if (!known) {
                if (mg_atomic_add(&said, 1) <= 2)
                    mg_info("mmap: a fault at %08x, a page of the app's that is there or lost its access: given it (this host does not say which); its last changes:%s",
                            (unsigned)address, events[0] ? events : " none kept");
            } else if (mg_atomic_add(&said, 1) <= 8)
                mg_warn("mmap: a page of the app's at %08x was %s and not marked given back (%s), %s; its last changes:%s", (unsigned)(mg_addr)page,
                        known && committed ? "committed with no access" : "not committed", write ? "written" : "read",
                        known && committed ? "given access again" : "committed again", events[0] ? events : " none kept");
            mg_atomic_add(&g_fixed_heal, 1);
            return true;
        }
        /* A page of the heap's, in which the app has freed a block and reads it again (g_freed_mb). */
        if (!write && !r && freed_near(address) && mg_mem_page_state(page, &committed, &prot) && !committed && mg_mem_commit(page, MG_PAGE, MG_PROT_RW)) {
            if (mg_atomic_add(&g_freed_reads, 1) <= 8) {
                const char *lib = NULL;
                const void *base = NULL, *sym = NULL;
                mg_ld_symbol_at((const void *)pc, &lib, &sym, &base);
                mg_warn("malloc: %s+0x%x read %08x, in a block the app has freed: its page, which the heap had given back, is there again, zero (on "
                        "Android it stays)", lib ? lib : "code of no library", (unsigned)(base ? pc - (mg_addr)base : pc), (unsigned)address);
            }
            mg_atomic_add(&g_fixed_heal, 1);
            return true;
        }
    }
    if (!write && !exec) return false;
    rwx = rwx_known();
    mg_lock_acquire(&g_region_lock);
    r = region_of((const void *)address);
    wx = r ? r->wx : wx_code_has(page);
    rwx = rwx && r && !r->view;
    mg_lock_release(&g_region_lock);
    if (!wx) return false;
    /*
     * A page of a library's that writes itself: the instruction that writes is on the page it writes, which flipped to
     * writable for the write and back to executable for the instruction would go round and round -- Titanium Backup's
     * libtitanium.so decrypts its code so, from the page it decrypts (xor byte ptr [edx], al, both at its start), and the
     * app stood still at its first screen. Writable and executable at once where the host allows it (as the app asked by
     * mprotect); its traps are still looked for when the app makes the page executable alone again (wx_code_written).
     */
    if (write && !r && rwx_known() && pc && MG_ALIGN_DOWN(pc, (mg_addr)MG_PAGE) == (mg_addr)page && mg_mem_protect(page, MG_PAGE, MG_PROT_RWX)) {
        static volatile i32 said;
        mg_icache_flush(page, MG_PAGE);
        if (!mg_atomic_xchg(&said, 1)) mg_info("mmap: library code at %p writes its own page: writable and executable at once", (void *)pc);
        mg_atomic_add(&g_fixed_wx, 1);
        return true;
    }
    /* A page of a region that is writable and executable at once where the phone allows it, committed again (madvise) or
       made otherwise since: so again, no flip from then on. */
    if (rwx && mg_mem_protect(page, MG_PAGE, MG_PROT_RWX)) {
        mg_icache_flush(page, MG_PAGE);
        mg_atomic_add(&g_fixed_wx, 1);
        return true;
    }
    if (exec) {
        /*
         * (A library's page of the code its init function unpacked, run without an mprotect back to executable: walked now,
         * while it is still writable, as that mprotect would have had it. libAppGuard.so's stub, Ark ReCode's, asks for its
         * code read-write-execute twice and never for read-execute; a library's page asked for so is writable here until it
         * runs.)
         */
        if (!r) mg_ld_code_unpacked(page, MG_PAGE);
        if (!mg_mem_protect(page, MG_PAGE, MG_PROT_RX)) return false;
        mg_icache_flush(page, MG_PAGE);
        mg_atomic_add(&g_fixed_wx, 1);
        return true;
    }
    if (!mg_mem_protect(page, MG_PAGE, MG_PROT_RW)) return false;
    mg_atomic_add(&g_fixed_wx, 1);
    return true;
}

/*
 * Whether the app may write [p, p + n), as the kernel finds out before it copies a system call's answer there
 * (copy_to_user): where the app made a page read-only the call says EFAULT, where the app's own store would fault. A page
 * this layer took the access from -- given back after madvise, flipped to executable, decommitted by it -- is repaired
 * first, as the app's own write would have it (fix_fault) -- where the host can say a page's access: elsewhere (POSIX) this
 * layer leaves the app's pages as the app asked. Chromium checks that its protected memory is read-only so, getrlimit into
 * it to fail with EFAULT (base::AssertMemoryIsReadOnly): Megler wrote the limit there and Chrome 158 ended as it opened its
 * first tab (0.1.0.756).
 */
bool mg_mmap_writable(void *p, size_t n)
{
    u8 *page, *end = (u8 *)p + (n ? n : 1);
    bool committed;
    int prot;
    for (page = (u8 *)MG_ALIGN_DOWN((mg_addr)p, (mg_addr)MG_PAGE); page < end; page += MG_PAGE)
        if (mg_mem_writable(page < (u8 *)p ? p : page) == 0 && !(mg_mem_page_state(page, &committed, &prot) && fix_fault((mg_addr)page, true, false, 0)))
            return false;
    return true;
}

/*
 * Whether the app may read [p, p + n), as the kernel finds out before it copies a system call's argument from there
 * (copy_from_user): EFAULT where the app's own load would fault. Pages this layer took the access from are repaired first,
 * as mg_mmap_writable does. TikTok's libart_sym.so tells good pointers from bad so (art::IsValidPtr writes them to
 * /dev/random); where every write there came back whole, it took 0x400 for a pointer and ended (Starkka15's Anuwp 0.1.0.246).
 */
bool mg_mmap_readable(const void *p, size_t n)
{
    const u8 *page, *end = (const u8 *)p + (n ? n : 1);
    bool committed;
    int prot;
    if (end < (const u8 *)p) return false;
    for (page = (const u8 *)MG_ALIGN_DOWN((mg_addr)p, (mg_addr)MG_PAGE); page < end; page += MG_PAGE) {
        if (!mg_mem_page_state(page, &committed, &prot)) return true;   /* the host cannot say (POSIX) */
        if (committed && (prot < 0 || (prot & MG_PROT_R))) continue;   /* (-1: copy-on-write or a guard page) */
        if (!fix_fault((mg_addr)page, false, false, 0)) return false;
    }
    return true;
}

void mg_mmap_given_back(u64 *given, u64 *again)
{
    mg_lock_acquire(&g_region_lock);
    if (given) *given = g_given_back;
    if (again) *again = g_taken_again;
    mg_lock_release(&g_region_lock);
}

/*
 * The census of the addresses (mg_host_address_census) asks whose an allocation is: an app's mapping is said by the
 * library that made it -- Go's runtime in one, by number -- or as the app's, where none is known. The names are kept, one
 * for each library and kind, since the census tells owners apart by their names' pointers. Under g_region_lock.
 */
static struct { const mg_lib *lib; bool go; char name[80]; } g_owner_names[24];
static u32 g_nowner_names;

static const char *owner_name(const mg_lib *lib, bool go)
{
    u32 i;
    if (!lib) return "the app's mappings";
    for (i = 0; i < g_nowner_names; i++)
        if (g_owner_names[i].lib == lib && g_owner_names[i].go == go) return g_owner_names[i].name;
    if (g_nowner_names == MG_COUNT(g_owner_names)) return "the app's mappings";
    g_owner_names[i].lib = lib;
    g_owner_names[i].go = go;
    snprintf(g_owner_names[i].name, sizeof(g_owner_names[i].name), go ? "Go's runtime in %s" : "%s's mappings", mg_ld_lib_name(lib));
    g_nowner_names++;
    return g_owner_names[i].name;
}

bool mg_mmap_holds(const void *p)
{
    bool held;
    mg_lock_acquire(&g_region_lock);
    held = region_of(p) != NULL;
    mg_lock_release(&g_region_lock);
    return held;
}

mg_mmap_file *mg_mmap_files(u32 *count)
{
    region *r;
    mg_mmap_file *out = NULL;
    u32 n = 0, cap = 0;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        size_t page = 0, pages = r->size / MG_PAGE;
        const region *before;
        if (!r->path) continue;
        /* (A view shared with mappings listed already is said once: view_again.) */
        for (before = g_regions; before != r && !(r->view_users && before->view == r->view); before = before->next) {}
        if (before != r) continue;
        /*
         * (Each run of the pages it still has is a mapping of its own, as munmap splits one in two on Linux; of an oat view,
         * each run of the pages a segment was mapped over, by their access -- the rest is the reservation's, said nowhere, as
         * the region was before the view.)
         */
        while (page < pages) {
            size_t first;
            if (!live_has(r, page) || (r->oat && noaccess_has(r, page))) {
                page++;
                continue;
            }
            for (first = page; page < pages && live_has(r, page) &&
                               !(r->oat && (noaccess_has(r, page) || (r->prots[page] & 7) != (r->prots[first] & 7)));
                 page++) {}
            if (n == cap) {
                cap = cap ? cap * 2 : 32;
                out = (mg_mmap_file *)mg_realloc(out, cap * sizeof(*out));
            }
            out[n].lo = (mg_addr)(r->base + first * MG_PAGE);
            out[n].hi = (mg_addr)(r->base + page * MG_PAGE);
            out[n].offset = r->path_offset + (u64)first * MG_PAGE;
            out[n].ino = r->path_ino;
            out[n].prot = r->oat ? r->prots[first] & 7 : r->path_prot;
            out[n].shared = r->path_shared;
            out[n].path = mg_strdup(r->path);
            n++;
        }
    }
    mg_lock_release(&g_region_lock);
    *count = n;
    return out;
}

void mg_mmap_files_free(mg_mmap_file *files, u32 count)
{
    u32 i;
    for (i = 0; i < count; i++) free(files[i].path);
    free(files);
}

bool mg_mmap_named_at(const void *p, char *name, size_t cap, u64 *offset)
{
    region *r;
    bool is = false;
    size_t i;
    mg_lock_acquire(&g_region_lock);
    r = region_of(p);
    if (r && (r->path || r->shm_name)) {
        const char *slash = r->path ? strrchr(r->path, '/') : NULL;
        mg_strlcpy(name, slash ? slash + 1 : r->path ? r->path : r->shm_name, cap);
        *offset = (u64)((const u8 *)p - r->base) + (r->path ? r->path_offset : 0);
        is = true;
    }
    mg_lock_release(&g_region_lock);
    for (i = 0; is && name[i]; i++) if (name[i] == ' ') name[i] = '-';
    return is;
}

const char *mg_mmap_whose(const void *base)
{
    region *r;
    const char *name = NULL;
    mg_lock_acquire(&g_region_lock);
    /* (Each piece of a pieced region is an allocation of its own to the census.) */
    for (r = g_regions; r; r = r->next)
        if (!r->view && (r->base == (const u8 *)base || (r->pieced && (const u8 *)base > r->base && (const u8 *)base < r->base + r->size &&
                                                         !((size_t)((const u8 *)base - r->base) % PIECE)))) {
            name = owner_name(r->maker, r->go);
            break;
        }
    mg_lock_release(&g_region_lock);
    return name;
}

/* Whose a view of the app's is (its region's view, at `base`): the library that mapped it, "...'s views" (the address map). */
const char *mg_mmap_view_whose(const void *base)
{
    static struct { const char *owner; char name[80]; } names[24];
    static u32 nnames;
    region *r;
    const char *owner = NULL;
    u32 i;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r && !owner; r = r->next)
        if (r->view == base) owner = owner_name(r->maker, r->go);
    mg_lock_release(&g_region_lock);
    if (!owner) return NULL;
    for (i = 0; i < nnames && names[i].owner != owner; i++) {}
    if (i == nnames) {
        size_t n;
        if (i == MG_COUNT(names)) return "the app's views";
        names[i].owner = owner;
        snprintf(names[i].name, sizeof(names[i].name), "%s", owner);
        /* ("libchrome.so's mappings" -> "libchrome.so's views") */
        n = strlen(names[i].name);
        if (n > 8 && !strcmp(names[i].name + n - 8, "mappings")) snprintf(names[i].name + n - 8, sizeof(names[i].name) - (n - 8), "views");
        nnames++;
    }
    return names[i].name;
}

/* How many of a region's pages the app has, open to it and not given back: eight at a time, of their bits. */
static u64 pages_had(const region *r)
{
    static const u8 k_set[16] = { 0, 1, 1, 2, 1, 2, 2, 3, 1, 2, 2, 3, 2, 3, 3, 4 };
    const size_t pages = r->size / MG_PAGE, whole = pages / 8;
    size_t i;
    u64 n = 0;
    for (i = 0; i < whole; i++) {
        const u8 had = (u8)(r->live[i] & ~(r->noaccess ? r->noaccess[i] : 0) & ~(r->gone ? r->gone[i] : 0));
        if (had) n += had == 0xFF ? 8u : (u32)k_set[had & 15] + k_set[had >> 4];
    }
    for (i = whole * 8; i < pages; i++)
        if (live_has(r, i) && !noaccess_has(r, i) && !gone_has(r, i)) n++;
    return n;
}

void mg_mmap_usage(u64 *anon, u64 *files)
{
    region *r;
    u64 a = 0, f = 0;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        u64 n;
        if (r->view) continue;
        n = pages_had(r);
        if (r->anon) a += n * MG_PAGE;
        else f += n * MG_PAGE;
    }
    mg_lock_release(&g_region_lock);
    if (anon) *anon = a;
    if (files) *files = f;
}

/*
 * The app's mappings by what they are, the largest first, said in `out`: a file's (by its name, a copy of its bytes or a
 * view of the file) and anonymous memory by the library whose code mapped it. What holds the addresses of a 32-bit process
 * where the census by kind says only "libart.so's mappings" (Facebook under ART on 0.1.0.938: 816 MB of them, out of
 * addresses at 3.5 minutes where Megler's own runtime kept 385 MB free).
 */
void mg_mmap_census(char *out, size_t cap)
{
    enum { KEYS = 96, SAY = 14 };
    struct census_key { char name[64]; char maker[64]; bool has_name; u8 kind; u64 bytes, closed, reserved; u32 count; } k[KEYS];
    struct res_span { int key; const void *base; size_t size; u64 gone_bytes; bool count_if_mb; } stack_spans[64], *spans = stack_spans;
    int nk = 0, nspans = 0, span_cap = (int)MG_COUNT(stack_spans), i, j, said;
    size_t used = 0;
    region *r;
    out[0] = 0;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        const char *name = NULL, *maker = r->maker ? mg_ld_lib_name(r->maker) : "the layer";
        u8 kind;
        size_t page, pages = r->size / MG_PAGE;
        u64 n = 0, closed = 0, reserved = 0, gone = 0;
        bool exact;
        if (!r->noaccess && !r->gone_pages) {
            n = r->live_pages;
        } else {
            for (page = 0; page < pages; page++)
                if (live_has(r, page)) {
                    if (!noaccess_has(r, page)) n++;
                    else closed++;
                    if (gone_has(r, page)) gone++;
                }
        }
        /*
         * (A view other mappings share, view_again, counted a part each: Android's ICU data is mapped by libjavacore and by
         * ICU4J, one view of 23 MB that the line said as 45, on 0.1.0.950.)
         */
        if (r->view && r->view_users && *r->view_users > 1) n /= (u64)*r->view_users;
        exact = region_reserved_exact(r, &reserved);
        if (exact) {
            if (gone * MG_PAGE > reserved) reserved = gone * MG_PAGE;
            if (!n && !closed && reserved < ((u64)1 << 20)) continue;
        } else if (!n && !closed && r->size < ((u64)1 << 20)) {
            continue;
        }
        if (r->path) {
            name = strrchr(r->path, '/');
            name = name ? name + 1 : r->path;
            kind = r->view ? 1 : 2;          /* a view of the file; a copy of its bytes */
        } else {
            kind = r->view ? 3 : r->anon ? 0 : 4;    /* shared memory; anonymous; a file mapped over another mapping */
            /* (A private mapping of shared memory by its name: each of ART's spaces is one, "dalvik-main space" and the rest.) */
            name = r->shm_name;
        }
        {
            char name_buf[sizeof(k[0].name)], maker_buf[sizeof(k[0].maker)];
            if (name) mg_strlcpy(name_buf, name, sizeof(name_buf));
            else name_buf[0] = 0;
            mg_strlcpy(maker_buf, maker ? maker : "the layer", sizeof(maker_buf));
            for (i = 0; i < nk; i++)
                if (k[i].kind == kind && (name ? k[i].has_name && !strcmp(k[i].name, name_buf) : !k[i].has_name && !strcmp(k[i].maker, maker_buf))) break;
            if (i == nk) {
                if (nk == KEYS) continue;
                k[nk].has_name = name != NULL;
                memcpy(k[nk].name, name_buf, sizeof(k[nk].name));
                memcpy(k[nk].maker, maker_buf, sizeof(k[nk].maker));
                k[nk].kind = kind;
                k[nk].bytes = 0;
                k[nk].closed = 0;
                k[nk].reserved = 0;
                k[nk].count = 0;
                nk++;
            }
        }
        k[i].bytes += n * MG_PAGE;
        k[i].closed += closed * MG_PAGE;
        if (exact) {
            k[i].reserved += reserved;
            k[i].count++;
        } else {
            if (n || closed) k[i].count++;
            if (nspans == span_cap) {
                int ncap = span_cap * 2;
                struct res_span *ns = (struct res_span *)(spans == stack_spans ? malloc(sizeof(*ns) * (size_t)ncap) : realloc(spans, sizeof(*ns) * (size_t)ncap));
                if (ns) {
                    if (spans == stack_spans) memcpy(ns, stack_spans, sizeof(stack_spans));
                    spans = ns;
                    span_cap = ncap;
                }
            }
            if (nspans < span_cap) {
                spans[nspans].key = i;
                spans[nspans].base = r->base;
                spans[nspans].size = r->size;
                spans[nspans].gone_bytes = gone * MG_PAGE;
                spans[nspans].count_if_mb = !n && !closed;
                nspans++;
            } else {
                k[i].reserved += gone * MG_PAGE;
            }
        }
    }
    mg_lock_release(&g_region_lock);
    /* (Windows asked outside the lock: a region unmapped meanwhile is free memory, which counts nothing.) */
    for (i = 0; i < nspans; i++) {
        u64 res = mg_host_reserved_in(spans[i].base, spans[i].size);
        if (spans[i].gone_bytes > res) res = spans[i].gone_bytes;
        if (spans[i].count_if_mb) {
            if (res < ((u64)1 << 20)) continue;
            k[spans[i].key].count++;
        }
        k[spans[i].key].reserved += res;
    }
    if (spans != stack_spans) free(spans);
    for (said = 0; said < SAY && said < nk; said++) {
        static const char *const kinds[] = { "anonymous", "a view", "a copy", "shared memory", "over another mapping" };
        int best = said;
        /* (By what they span with the app's pages, no-access ones too.) */
        for (j = said + 1; j < nk; j++) if (k[j].bytes + k[j].closed > k[best].bytes + k[best].closed) best = j;
        if (best != said) {
            struct census_key t = k[said];
            k[said] = k[best];
            k[best] = t;
        }
        if (k[said].bytes < ((u64)1 << 20) && k[said].closed < ((u64)1 << 20) && k[said].reserved < ((u64)1 << 20)) break;
        used += mg_put(out + used, cap > used ? cap - used : 0, "%s%s %u MB (%s, %s%s%u", said ? "; " : "",
                       k[said].has_name ? k[said].name : k[said].maker, (unsigned)(k[said].bytes >> 20), kinds[k[said].kind],
                       k[said].has_name ? k[said].maker : "", k[said].has_name ? ", " : "", (unsigned)k[said].count);
        /* (And what of them the app made no-access -- the part of a reservation not opened yet -- and what is reserved and not
           committed: no-access and never given access, or given back by madvise and not touched since.) */
        if (used < cap && k[said].closed >= ((u64)1 << 20))
            used += mg_put(out + used, cap - used, "; %u MB no access", (unsigned)(k[said].closed >> 20));
        if (used < cap && k[said].reserved >= ((u64)1 << 20))
            used += mg_put(out + used, cap - used, "; %u MB not committed", (unsigned)(k[said].reserved >> 20));
        if (used < cap) used += mg_put(out + used, cap - used, ")");
        if (used >= cap) break;
    }
}

/*
 * The addresses in one line at a moment that tells (`when`, "as process X starts"): free, the largest free stretch, the views,
 * and the app's largest mappings (mg_mmap_census). Said as each of the app's other processes starts (mg_java.c,
 * Native_processScope), at the app's first frame (run/mg_cpu.c) and the first time the addresses run out (no_room, an app's
 * mapping that found no room): the census once a minute came too late -- Instagram's 392 MB of base.apk views were said only
 * after its ":fbns" process had started, its end 15 s later said nothing more (issue #296, 0.1.0.957). Not where the
 * mappings' lock is this thread's (it takes it).
 */
void mg_mmap_census_line(const char *when)
{
    char maps[1000], head[200];
    u32 free_mb = 0, largest = 0, reserved = 0, committed = 0;
    u64 shm = 0, files = 0;
    if (mg_holder_mine(&g_region_hold)) return;
    mg_mmap_census(maps, sizeof(maps));
    mg_mmap_view_usage(&shm, &files);
    head[0] = 0;
    if (mg_host_address_space(&free_mb, &largest, &reserved, &committed))
        snprintf(head, sizeof(head), "%u MB free (the largest stretch %u), %u reserved, %u committed; ", (unsigned)free_mb, (unsigned)largest,
                 (unsigned)reserved, (unsigned)committed);
    mg_info("memory: the addresses %s: %sviews of files %u MB, of shared memory %u MB; the app's mappings, the largest: %s", when, head,
            (unsigned)(files >> 20), (unsigned)(shm >> 20), maps[0] ? maps : "none");
}

/*
 * The addresses of the app's views: of shared memory, and of files mapped read-only (a font of Windows's, a resource file),
 * each view once however many mappings share it (view_again: each of them counts its part). The memory census's views by kind.
 */
void mg_mmap_view_usage(u64 *shm, u64 *files)
{
    region *r;
    u64 s = 0, f = 0;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        u64 n;
        if (!r->view) continue;
        n = MG_ALIGN_UP((u64)r->view_size, (u64)65536);
        if (r->view_users && *r->view_users > 1) n /= (u64)*r->view_users;
        if (r->path) f += n;
        else s += n;
    }
    mg_lock_release(&g_region_lock);
    if (shm) *shm = s;
    if (files) *files = f;
}

/* madvise: anonymous memory given back (see the top); any other advice is taken and nothing done. */
#define G_MADV_DONTNEED 4
#define G_MADV_FREE 8
static MG_HOSTCB void given_back(u8 *at, size_t n, void *user)
{
    region *r = (region *)user;
    gone_mark(r, (size_t)(at - r->base), n, true);
    mem_note('D', at, n);
}

/* Whether madvise is Go's runtime giving pages of its heap back (see the top): a system call by number of a library of Go's. */
static bool go_gives_back(void)
{
    mg_addr site = mg_bionic_syscall_site();
    return site && mg_ld_lib_is_go(mg_ld_lib_of((const void *)MG_CODE_ADDR(site)));
}

/*
 * Go's pages just given back in [offset, offset + size) of a region committed again at once (see the top), zero; what
 * could not be (the system out of memory) is added to *failed and stays given back. Under the lock.
 */
static u64 g_kept;
static size_t gone_kept(region *r, size_t offset, size_t size, size_t *failed)
{
    size_t page = offset / MG_PAGE, end = (offset + size) / MG_PAGE, first, kept = 0;
    if (end > r->size / MG_PAGE) end = r->size / MG_PAGE;
    while (page < end) {
        if (!gone_has(r, page) || noaccess_has(r, page)) {
            page++;
            continue;
        }
        for (first = page; page < end && gone_has(r, page) && !noaccess_has(r, page); page++) {}
        if (!mg_mem_commit(r->base + first * MG_PAGE, (page - first) * MG_PAGE, MG_PROT_RW)) {
            *failed += (page - first) * MG_PAGE;
            continue;
        }
        gone_mark(r, first * MG_PAGE, (page - first) * MG_PAGE, false);
        mem_note('K', r->base + first * MG_PAGE, (page - first) * MG_PAGE);
        kept += (page - first) * MG_PAGE;
    }
    return kept;
}

static int g_madvise(void *addr, size_t len, int advice)
{
    /*
     * (Where memory goes back with its addresses open -- QNX, Darwin -- nothing is marked, no fault follows, and the lock is
     * not held over the host's call: a thread that unmaps the same pages meanwhile is the app's own race, as on Linux.)
     */
    const bool open = mg_mem_touch_fills();
    u8 *p = (u8 *)addr, *end;
    size_t given = 0, kept = 0, failed = 0;
    u64 total = 0, again = 0, go_kept = 0;
    bool say = false, go, closed = false;
    /* (Linux's advices are 0 to 4, 8 to 25 and 100, 101: another is no advice.) */
    if (((mg_addr)p & (MG_PAGE - 1)) || advice < 0 || (advice > 4 && advice < 8) || (advice > 25 && advice != 100 && advice != 101)) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if ((advice != G_MADV_DONTNEED && advice != G_MADV_FREE) || !len) return 0;
    lazy_settle(p, MG_ALIGN_UP(len, MG_PAGE));
    go = go_gives_back();
    end = p + MG_ALIGN_UP(len, MG_PAGE);
    mg_lock_acquire(&g_region_lock);
    while (p < end) {
        region *r = region_of(p);
        u8 *stop = end;
        if (!r) {
            /* Not the app's mapping: on to the next region that is, if any is in the range. */
            p = region_above(p, end);
            continue;
        }
        if (r->base + r->size < stop) stop = r->base + r->size;
        /* (What is given back already, or was not touched since it was mapped, is as it is to be: ART gives its whole new heap back, 256 MB.) */
        if (r->anon && !r->view && !r->file && !all_gone(r, (size_t)(p - r->base), (size_t)(stop - p))) {
            size_t discarded = 0;
            if (open) {
                mem_note('D', p, (size_t)(stop - p));
                mg_lock_release(&g_region_lock);
                discarded = mg_mem_discard(p, (size_t)(stop - p), NULL, NULL);
                mg_lock_acquire(&g_region_lock);
                /* (Not so here: closed, as on Windows, if it is the app's still.) */
                r = discarded ? NULL : region_of(p);
                if (r && (r->base + r->size < stop || !r->anon || r->view || r->file)) r = NULL;
            }
            if (!discarded && r) {
                discarded = mg_mem_discard(p, (size_t)(stop - p), given_back, r);
                closed = closed || discarded;
                if (go && discarded) kept += gone_kept(r, (size_t)(p - r->base), (size_t)(stop - p), &failed);
            }
            given += discarded;
        }
        p = stop;
    }
    if (given) {
        /* (Said at each 64 MB more given back: how much has been, how much of it was touched again, how much was Go's.) */
        say = (g_given_back >> 26) != ((g_given_back + given) >> 26);
        g_given_back += given;
        g_kept += kept;
        total = g_given_back;
        again = g_taken_again;
        go_kept = g_kept;
    }
    mg_lock_release(&g_region_lock);
    if (closed) system_reads_and_writes();
    if (failed) {
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) <= 4)
            mg_warn("mmap: %u KB of Go's heap given back could not be committed again (out of memory): a goroutine put on them ends the process",
                    (unsigned)(failed >> 10));
    }
    if (say && go_kept)
        mg_info("mmap: %u MB given back to the system with madvise so far, %u MB of it touched again, %u MB of it Go's heap, kept committed",
                (unsigned)(total >> 20), (unsigned)(again >> 20), (unsigned)(go_kept >> 20));
    else if (say)
        mg_info("mmap: %u MB given back to the system with madvise so far, %u MB of it touched again", (unsigned)(total >> 20), (unsigned)(again >> 20));
    return 0;
}
static int g_mlock(const void *addr, size_t len) { (void)addr; (void)len; return 0; }
/*
 * Whether a page of [addr, addr + size) is nobody's: neither the app's (one it unmapped of a mapping it still has the rest of is not) nor
 * anything else's. msync and mincore say so (ENOMEM), and some code asks them for that alone: libunwind, before it reads a frame, whether
 * the address is one -- the answer was always yes, and an unwinder that had gone astray read on where nothing was.
 */
static bool range_has_hole(const u8 *addr, size_t size)
{
    const u8 *p = addr, *end = addr + size;
    while (p < end) {
        const region *r;
        const u8 *next = p + MG_PAGE;
        bool there = false;
        mg_lock_acquire(&g_region_lock);
        r = region_of((u8 *)(uintptr_t)p);
        if (r) {
            /* (All of the range that is this mapping's at once.) */
            const u8 *const stop = r->base + r->size < end ? r->base + r->size : end;
            there = true;
            for (; p < stop && there; p += MG_PAGE) there = !r->live || live_has(r, (size_t)(p - r->base) / MG_PAGE);
            next = p;
        }
        mg_lock_release(&g_region_lock);
        if (!r) {
            const int what = mg_mem_there(p);
            there = what != 0 && what != 2;
        }
        if (!there) return true;
        p = next;
    }
    return false;
}

/* msync: what was written into a shared file mapping goes to the file now (the mappings' lock let go while it does). */
#if MG_HOST_WINDOWS
/*
 * A file cut, or made longer again, with views of the app's of it. Linux does it under them: what of a view is past the end ends whoever touches it until the file is long enough again, and the rest is
 * the file's as before. Windows refuses to cut a file that a view shows. So they are taken away, their addresses reserved the while, the file is cut and each is put back where it was, as much of it
 * as the file has, its pages with the access they had. All of it under the mappings' lock: a thread that touches a view meanwhile faults, waits for the lock and does it again (fix_fault_kind).
 * (A copy-on-write view of the file has pages of its own that would go with it: then nothing is done, and mg_file_truncate has its own way.)
 */
#define AS_IT_IS (~(u64)0)     /* (a size: the views put back as long as the file is now, which is not cut) */
typedef struct view_away {
    region *r;                 /* the first of the mappings that have it */
    u8 *prots;                 /* a byte a page: the access it has */
    size_t have;
    bool held;                 /* its addresses are reserved */
} view_away;

bool mg_mem_views_cut(mg_file *f, u64 size, bool *cut, int *err)
{
    view_away *views = NULL;
    region *r;
    u64 id[2];
    int n = 0, room = 0, i;
    bool mapped = false, ok = true, to_write = false;
    void *none;
    size_t none_size, k;
    *cut = false;
    if (!mg_file_id(f, id)) return false;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r && ok; r = r->next) {
        if (!r->view || r->shm_view || !r->path || r->file_id[0] != id[0] || r->file_id[1] != id[1]) continue;
        for (i = 0; r->view_users && i < n && views[i].r->view != r->view; i++) { }
        if (r->view_users && i < n) continue;          /* (one that several mappings share: view_again) */
        if (n == room) {
            room = room ? 2 * room : 16;
            views = (view_away *)mg_realloc(views, sizeof(*views) * (size_t)room);
        }
        memset(&views[n], 0, sizeof(*views));
        views[n++].r = r;
        to_write = to_write || r->rw_view;
        if (r->cow || r->oat) ok = false;
    }
    ok = ok && n && mg_file_map_shared_at(f, 0, 0, NULL, 0, to_write, &none, &none_size);
    if (!ok) {
        mg_lock_release(&g_region_lock);
        free(views);
        return false;
    }
    for (i = 0; i < n; i++) {
        const region *const v = views[i].r;
        const size_t pages = (v->view_size + MG_PAGE - 1) / MG_PAGE;
        views[i].have = v->view_cut ? v->view_have : v->view_size;
        views[i].prots = (u8 *)mg_alloc(pages + 1);
        for (k = 0; k < pages; k++) {
            bool committed = false;
            int prot = MG_PROT_RW;
            /* (What was past the end has the access the mapping was made with.) */
            if (k * MG_PAGE >= views[i].have || !mg_mem_page_state((u8 *)v->view + k * MG_PAGE, &committed, &prot) || !committed) prot = host_prot(v->path_prot);
            views[i].prots[k] = (u8)prot;
        }
    }
    mg_atomic_add(&g_views_cuts, 1);
    mg_mem_hold_places(true);
    for (i = 0; i < n; i++) {
        const region *const v = views[i].r;
        if (v->tail_size) mg_mem_release(v->tail, v->tail_size);
        if (views[i].have) mg_section_unmap(v->view, views[i].have);
        views[i].held = mg_mem_reserve_at(v->view, v->view_size) == v->view;
    }
    *cut = size == AS_IT_IS || mg_file_truncate_unseen(f, size, &mapped, err);
    if (!*cut || size == AS_IT_IS) {
        mg_stat st;
        size = mg_file_stat(f, &st) ? st.size : 0;
    }
    for (i = 0; i < n; i++) {
        region *const v = views[i].r;
        const u64 from = v->path_offset - (u64)(v->base - (u8 *)v->view);
        const size_t want = v->view_size, there = size > from ? size - from < want ? (size_t)(size - from) : want : 0, pages = (there + MG_PAGE - 1) / MG_PAGE;
        const bool was = v->view_cut;
        void *view = v->view, *tail = views[i].held ? view : NULL;
        size_t tail_size = tail ? want : 0, run;
        const bool made = there && tail && mg_file_map_shared_at(f, from, there, view, want, v->rw_view, &tail, &tail_size);
        for (k = 0; made && k < pages; k = run) {
            for (run = k + 1; run < pages && views[i].prots[run] == views[i].prots[k]; run++) { }
            if (views[i].prots[k] != (v->rw_view ? MG_PROT_RW : MG_PROT_R)) mg_mem_protect((u8 *)view + k * MG_PAGE, (run - k) * MG_PAGE, views[i].prots[k]);
        }
        for (r = v->view_users ? g_regions : v; r; r = v->view_users ? r->next : NULL) {
            if (r->view != view) continue;
            r->view_cut = !made || MG_ALIGN_UP(there, (size_t)MG_PAGE) < MG_ALIGN_UP(want, (size_t)MG_PAGE);
            r->view_have = made ? there : 0;
            r->tail = tail;
            r->tail_size = tail_size;
        }
        mg_atomic_add(&g_views_short, (v->view_cut ? 1 : 0) - (was ? 1 : 0));
    }
    mg_mem_hold_places(false);
    mg_lock_release(&g_region_lock);
    for (i = 0; i < n; i++) free(views[i].prots);
    free(views);
    mg_trace("a file with %d views of it %s to %llu bytes", n, *cut ? "cut or grown" : "NOT cut or grown", (unsigned long long)size);
    return *cut || !mapped;
}

void mg_mem_views_grown(mg_file *f)
{
    const region *r;
    mg_stat st;
    u64 id[2];
    bool more = false, cut;
    int err;
    if (!mg_file_id(f, id) || !mg_file_stat(f, &st)) return;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r && !more; r = r->next)
        if (r->view_cut && r->file_id[0] == id[0] && r->file_id[1] == id[1]) {
            const u64 from = r->path_offset - (u64)(r->base - (u8 *)r->view), there = st.size > from ? st.size - from : 0;
            more = MG_ALIGN_UP(there < r->view_size ? there : (u64)r->view_size, (u64)MG_PAGE) > MG_ALIGN_UP((u64)r->view_have, (u64)MG_PAGE);
        }
    mg_lock_release(&g_region_lock);
    /* (Not cut to that length: another thread may have written past it by now.) */
    if (more) mg_mem_views_cut(f, AS_IT_IS, &cut, &err);
}
#endif

bool mg_mem_views_to_write(u32 ino)
{
    const region *r;
    if (!g_shared_views) return false;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r && !(r->rw_view && r->path_ino == ino); r = r->next) { }
    mg_lock_release(&g_region_lock);
    return r != NULL;
}

/*
 * What an app wrote into views of files, into the copies there are of the same bytes (a mapping past its file's end is one, for all its length): at msync, as a copy's write-back does. A copy's
 * other bytes come by descriptors (mg_mem_file_written).
 */
static void views_to_copies(const u8 *p, size_t len)
{
    const region *r;
    int i;
    if (!g_file_copies || !g_shared_views) return;
    mg_lock_acquire(&g_region_lock);
    for (r = g_regions; r; r = r->next) {
        const u8 *lo = r->base > p ? r->base : p, *hi = r->base + r->size < p + len ? r->base + r->size : p + len;
        u64 at;
        if (lo >= hi || !r->view || r->shm_view || r->cow || r->oat || !r->path_shared || !(r->path_prot & G_PROT_WRITE)) continue;
        at = r->path_offset + (u64)(lo - r->base);
        for (i = 0; i < g_nwith_file; i++) {
            region *const c = (u32)g_with_file_key[i] == r->path_ino ? g_with_file[i] : NULL;
            u64 a, b;
            if (!c) continue;
            a = at > c->file_offset ? at : c->file_offset;
            b = at + (u64)(hi - lo) < c->file_offset + c->file_bytes ? at + (u64)(hi - lo) : c->file_offset + c->file_bytes;
            if (a < b) copy_into(c, c->base + (size_t)(a - c->file_offset), lo + (size_t)(a - at), (size_t)(b - a));
        }
    }
    mg_lock_release(&g_region_lock);
}

static int g_msync(void *addr, size_t len, int flags)
{
    const size_t size = MG_ALIGN_UP(len, MG_PAGE);
    if (((mg_addr)addr & (MG_PAGE - 1)) || (flags & ~7) || (flags & 5) == 5) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    write_back_range(addr, len);
    mg_view_write_out(addr, len);
    views_to_copies((const u8 *)addr, size);
    if (range_has_hole((const u8 *)addr, size)) {
        mg_set_errno(GE_NOMEM);
        return -1;
    }
    return 0;
}
static int g_mincore(void *addr, size_t len, u8 *vec)
{
    size_t i, n = MG_ALIGN_UP(len, MG_PAGE) / MG_PAGE;
    if (((mg_addr)addr & (MG_PAGE - 1)) || range_has_hole((const u8 *)addr, n * MG_PAGE)) {
        mg_set_errno(((mg_addr)addr & (MG_PAGE - 1)) ? GE_INVAL : GE_NOMEM);
        return -1;
    }
    for (i = 0; i < n; i++) vec[i] = 1;
    return 0;
}

/*
 * The program break, bionic's brk and sbrk: a span of address space of its own, reserved at the first call (mmap with no
 * access, as for any reservation here) and committed as the break moves up, zero where it moves over memory it held
 * before (as Linux gives fresh pages there); a break past the span, or below where it began, is refused with ENOMEM, as
 * Linux's brk stops at the next mapping. Neither was there: Amap's crash reporter (libdumpcrash.so) takes its memory with
 * sbrk, got nothing ("guest code called sbrk, which nothing provides"), and its start ended on a write at address 4
 * (report #211). (The system call brk itself stays as it was, the break of none: mg_libc_misc.c, for Go's runtime.)
 */
#define BRK_SPAN ((mg_addr)32 << 20)
static mg_lock g_brk_lock = MG_LOCK_INIT;
static mg_addr g_brk_base, g_brk_cur, g_brk_top;

/* Under g_brk_lock: the span reserved, once; false (ENOMEM) where it cannot be. */
static bool brk_reserve(mg_addr caller)
{
    void *p;
    if (g_brk_base) return true;
    p = g_mmap_common(NULL, (size_t)BRK_SPAN, 0, 0x02 | G_MAP_ANONYMOUS, -1, 0, caller);
    if (p == G_MAP_FAILED) {
        mg_set_errno(GE_NOMEM);
        return false;
    }
    g_brk_base = g_brk_cur = g_brk_top = (mg_addr)p;
    mg_info("brk: the program break begins at %p, with %u MB of address space to grow into", p, (unsigned)(BRK_SPAN >> 20));
    return true;
}

/* Under g_brk_lock, the span reserved: the break moved to `to`; false (ENOMEM) where it cannot be. */
static bool brk_move(mg_addr to)
{
    if (to < g_brk_base || to > g_brk_base + BRK_SPAN) {
        mg_set_errno(GE_NOMEM);
        return false;
    }
    if (to > g_brk_top) {
        mg_addr top = MG_ALIGN_UP(to, MG_PAGE);
        if (g_mprotect((void *)g_brk_top, (size_t)(top - g_brk_top), G_PROT_READ | G_PROT_WRITE) != 0) {
            mg_set_errno(GE_NOMEM);
            return false;
        }
        if (g_brk_cur < g_brk_top) memset((void *)g_brk_cur, 0, (size_t)(g_brk_top - g_brk_cur));
        g_brk_top = top;
    } else if (to > g_brk_cur) {
        memset((void *)g_brk_cur, 0, (size_t)(to - g_brk_cur));
    }
    g_brk_cur = to;
    return true;
}

static int g_brk(void *end)
{
    bool ok;
    mg_lock_acquire(&g_brk_lock);
    ok = brk_reserve((mg_addr)CALLER()) && brk_move((mg_addr)end);
    mg_lock_release(&g_brk_lock);
    return ok ? 0 : -1;
}

/* The break before the move; (void *)-1 and ENOMEM where it cannot move. sbrk(0) says where it is. */
static void *g_sbrk(gssize increment)
{
    mg_addr was;
    bool ok;
    mg_lock_acquire(&g_brk_lock);
    ok = brk_reserve((mg_addr)CALLER());
    was = g_brk_cur;
    if (ok && increment) {
        mg_addr to = was + (mg_addr)increment;
        ok = increment > 0 ? to > was && brk_move(to) : to < was && brk_move(to);
        if (!ok) mg_set_errno(GE_NOMEM);
    }
    mg_lock_release(&g_brk_lock);
    return ok ? (void *)was : G_MAP_FAILED;
}

const mg_sym mg_tab_mem[] = {
    MG_WRAP("malloc", mg_g_malloc),
    MG_WRAP("calloc", mg_g_calloc),
    MG_WRAP("realloc", mg_g_realloc),
    MG_WRAP("free", mg_g_free),
    MG_WRAP("memalign", g_memalign),
    MG_WRAP("posix_memalign", g_posix_memalign),
    MG_WRAP("aligned_alloc", g_aligned_alloc),
    MG_WRAP("valloc", g_valloc),
    MG_WRAP("pvalloc", g_pvalloc),
    MG_WRAP("malloc_usable_size", g_malloc_usable_size),
    MG_WRAP("mallopt", g_mallopt),
    MG_WRAP("malloc_trim", g_malloc_trim),
    MG_WRAP("mallinfo", g_mallinfo),
    MG_WRAP("reallocarray", g_reallocarray),
    MG_WRAP("_Znw" CXX_SIZE, g_new),
    MG_WRAP("_Zna" CXX_SIZE, g_new),
    MG_WRAP("_Znw" CXX_SIZE "RKSt9nothrow_t", g_new_nothrow),
    MG_WRAP("_Zna" CXX_SIZE "RKSt9nothrow_t", g_new_nothrow),
    MG_WRAP("_ZdlPv", g_delete),
    MG_WRAP("_ZdaPv", g_delete),
    MG_WRAP("_ZdlPvRKSt9nothrow_t", g_delete_nothrow),
    MG_WRAP("_ZdaPvRKSt9nothrow_t", g_delete_nothrow),
    MG_WRAP("_ZdlPv" CXX_SIZE, g_delete_sized),
    MG_WRAP("_ZdaPv" CXX_SIZE, g_delete_sized),
    MG_WRAP("mmap", g_mmap), MG_WRAP("__mmap2", mg_g_mmap2),
    MG_WRAP("mmap64", g_mmap64),
    MG_WRAP("munmap", g_munmap), MG_WRAP("mremap", g_mremap),
    MG_WRAP("mprotect", g_mprotect),
    MG_WRAP("madvise", g_madvise),
    MG_WRAP("posix_madvise", g_madvise),
    MG_WRAP("mlock", g_mlock),
    MG_WRAP("munlock", g_mlock),
    MG_WRAP("msync", g_msync),
    MG_WRAP("mincore", g_mincore),
    MG_WRAP("brk", g_brk), MG_WRAP("sbrk", g_sbrk),
    MG_END
};

/* The locks of this file a fork's child must not find held (mg_proc.c): the mappings', the allocator's. */
int mg_libc_mem_fork_locks(mg_lock **out, int max)
{
    mg_lock *mine[9];
    int n = 0, i;
    mine[0] = &g_region_lock;
    mine[1] = &g_write_back_lock;
    mine[2] = &g_go_lock;
    mine[3] = &g_caches_lock;
    mine[4] = &g_live_lock;
    mine[5] = &g_quarantine_lock;
    /* (The lazy mappings', which a fault in the child fills under; malloc's sample of who asked.) */
    mine[6] = &g_lazy_lock;
    mine[7] = &g_made_lock;
    mine[8] = &g_gaps_lock;
    for (i = 0; i < 9 && n < max; i++) out[n++] = mine[i];
    return n;
}

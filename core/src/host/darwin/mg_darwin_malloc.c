/*
 * iOS's malloc packed. A 32-bit process of iOS has some 750 MB of addresses for all it does, and iOS 6's own malloc spends
 * them freely: a region of 8 MB for blocks of 512 bytes to 15 KB, a region of 1 MB for smaller ones, each processor filling
 * regions of its own, and what is freed in one stays with it. In Google's sign-in on the iPad 2 -- Android Settings, Google
 * Play services and Chromium's WebView in one process -- its regions had taken 161 MB for 75 MB of blocks when the last of
 * the addresses went and the page could not be drawn; as the page loaded the blocks had grown by 16 MB and the regions by 67.
 *
 * So the default zone's functions are put in front of an allocator that packs: Doug Lea's malloc (third_party/dlmalloc,
 * the public domain one Android had), best fit, neighbours joined as they are freed, one heap for every thread, grown 256 KB
 * at a time where the last piece ends or in the lowest hole that holds it; and blocks of 64 KB and more as pages of their
 * own, given back whole when they are freed. The zone's own functions stay behind them, for the blocks they gave before (a
 * library's constructor had memory before main ran) and where the packed heap finds no room. The zone itself is changed in
 * place, not replaced by another: CoreFoundation keeps a pointer to it from its own start, and hands it blocks of malloc's.
 *
 * Compiled as iOS expects (SYS_CFLAGS), as all of this folder: its functions are called by iOS.
 */
#if defined(__APPLE__)
#include "mg_darwin_malloc.h"

#include <dlfcn.h>
#include <errno.h>
#include <mach/mach.h>
#include <mach/vm_map.h>
#include <malloc/malloc.h>
#include <pthread.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

/* The addresses in units of 64 KB: which are the packed heap's, by the number of the zone whose part of it they are (1: the default one). A block is known for its own by them alone. */
#define UNIT_BITS 16
#define UNIT ((uintptr_t)1 << UNIT_BITS)
static unsigned char g_units[1u << (32 - UNIT_BITS)];
static unsigned char g_part = 1;          /* whose the next piece is */
static uintptr_t g_last_end;               /* where the last piece taken ends: the next is asked for there first */
static uint32_t g_taken;

/*
 * The room the zones had free in the regions they took before they were packed (borrow, below), in whole units: used before
 * any addresses of the system's, and come back to when a piece of it is given back.
 */
typedef struct spare { uintptr_t lo, hi; } spare;
static spare g_spare[64], g_borrowed[64];
static int g_nspare, g_nborrowed;

static bool borrowed(uintptr_t at)
{
    int i;
    for (i = 0; i < g_nborrowed; i++)
        if (at >= g_borrowed[i].lo && at < g_borrowed[i].hi) return true;
    return false;
}

static uintptr_t spare_take(size_t size)
{
    int i, best = -1;
    /* (The smallest that holds it.) */
    for (i = 0; i < g_nspare; i++)
        if (g_spare[i].hi - g_spare[i].lo >= size && (best < 0 || g_spare[i].hi - g_spare[i].lo < g_spare[best].hi - g_spare[best].lo)) best = i;
    if (best < 0) return 0;
    {
        const uintptr_t at = g_spare[best].lo;
        g_spare[best].lo += size;
        if (g_spare[best].lo == g_spare[best].hi) g_spare[best] = g_spare[--g_nspare];
        return at;
    }
}

/* Joined to what it touches; false where there is no place for another range. */
static bool spare_give(uintptr_t lo, uintptr_t hi)
{
    int i;
    for (i = 0; i < g_nspare; i++)
        if (g_spare[i].hi == lo || g_spare[i].lo == hi) {
            if (g_spare[i].hi == lo) lo = g_spare[i].lo;
            else hi = g_spare[i].hi;
            g_spare[i] = g_spare[--g_nspare];
            i = -1;
        }
    if (g_nspare == (int)(sizeof(g_spare) / sizeof(g_spare[0]))) return false;
    g_spare[g_nspare].lo = lo;
    g_spare[g_nspare++].hi = hi;
    return true;
}

static void *pieces_take(size_t size)
{
    vm_address_t at = (vm_address_t)g_last_end;
    size_t i;
    if (size & (UNIT - 1)) return (void *)~(uintptr_t)0;
    if (g_nspare) {
        const uintptr_t had = spare_take(size);
        if (had) {
            for (i = 0; i < size; i += UNIT) g_units[(had + i) >> UNIT_BITS] = g_part;
            return (void *)had;
        }
    }
    if (!at || vm_allocate(mach_task_self(), &at, size, VM_FLAGS_FIXED | VM_MAKE_TAG(VM_MEMORY_MALLOC)) != KERN_SUCCESS) {
        at = 0x1000;
        if (vm_map(mach_task_self(), &at, size, UNIT - 1, VM_FLAGS_ANYWHERE | VM_MAKE_TAG(VM_MEMORY_MALLOC), MEMORY_OBJECT_NULL, 0, FALSE,
                   VM_PROT_READ | VM_PROT_WRITE, VM_PROT_ALL, VM_INHERIT_COPY) != KERN_SUCCESS)
            return (void *)~(uintptr_t)0;
    }
    for (i = 0; i < size; i += UNIT) g_units[(at + i) >> UNIT_BITS] = g_part;
    g_last_end = at + size;
    g_taken += (uint32_t)size;
    return (void *)at;
}

static int pieces_give(void *p, size_t size)
{
    uintptr_t at = (uintptr_t)p;
    size_t i;
    if ((at | size) & (UNIT - 1)) return -1;
    {
        /* (The heap joins pieces that touch: one that is borrowed in part only is kept.) */
        size_t of_zones = 0;
        for (i = 0; i < size; i += UNIT) of_zones += borrowed(at + i);
        if (of_zones) {
            if (of_zones != size / UNIT || !spare_give(at, at + size)) return -1;
            for (i = 0; i < size; i += UNIT) g_units[(at + i) >> UNIT_BITS] = 0;
            return 0;
        }
    }
    if (vm_deallocate(mach_task_self(), at, size) != KERN_SUCCESS) return -1;
    for (i = 0; i < size; i += UNIT) g_units[(at + i) >> UNIT_BITS] = 0;
    if (g_last_end == at + size) g_last_end = at;
    g_taken -= (uint32_t)size;
    return 0;
}

static void broken(void)
{
    static const char said[] = "malloc: the packed heap is broken: a block was freed twice, or something was written past one\n";
    write(2, said, sizeof(said) - 1);
    abort();
}

#define USE_DL_PREFIX 1
#define MSPACES 1
#define DLMALLOC_EXPORT static __attribute__((unused))
#define HAVE_MORECORE 0
#define HAVE_MMAP 1
#define HAVE_MREMAP 0
#define MMAP(s) pieces_take(s)
#define MUNMAP(a, s) pieces_give((a), (s))
#define DIRECT_MMAP(s) ((void *)~(uintptr_t)0)
#define DEFAULT_MMAP_THRESHOLD ((size_t)-1)      /* (its own mappings: the big blocks below) */
#define DEFAULT_GRANULARITY ((size_t)256 << 10)
#define DEFAULT_TRIM_THRESHOLD ((size_t)1 << 20)
#define MAX_RELEASE_CHECK_RATE 1023
#define USE_LOCKS 0                              /* (g_lock here, which the big blocks' table is under too) */
#define MALLOC_ALIGNMENT ((size_t)16)            /* as iOS's malloc aligns */
#define NO_MALLOC_STATS 1
#define NO_MALLINFO 1
#define ABORT broken()
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Weverything"
#include "../../../third_party/dlmalloc/malloc.c"
#pragma clang diagnostic pop

/* (First-fit, as the core's locks are and why: host/mg_host.h, MG_MUTEX_INIT. Every thread of the process allocates under it.) */
static pthread_mutex_t g_lock = { 0x32AAABA3, { 0 } };
/* The zones packed: the default one, and those iOS's libraries made for themselves (mg_darwin_malloc_pack_more), each with its own functions as they were. */
typedef struct kept {
    malloc_zone_t *z;
    malloc_zone_t was;
    malloc_introspection_t introspect;
    mspace part;                          /* its blocks' part of the heap, which goes with it; NULL: the default zone's */
} kept;
#define KEPT 24
static kept g_kept[KEPT];
static volatile int g_nkept;

/* Whose part a zone's blocks are in: its place in g_kept (0: the default zone's, or one not known). */
static int part_of(malloc_zone_t *z)
{
    int i;
    for (i = 1; i < g_nkept; i++)
        if (g_kept[i].z == z && g_kept[i].part) return i;
    return 0;
}

static malloc_zone_t *was_of(malloc_zone_t *z)
{
    int i;
    for (i = 1; i < g_nkept; i++)
        if (g_kept[i].z == z) return &g_kept[i].was;
    return &g_kept[0].was;
}

static bool g_packed;
static uint32_t g_in_blocks, g_blocks, g_loaned;

/* ---- blocks of BIG and more: pages of their own, by their addresses in an open table (under g_lock) */
#define BIG ((size_t)64 << 10)
#define PAGE ((size_t)4096)
#define PAGES(n) (((n) + PAGE - 1) & ~(PAGE - 1))
typedef struct big { uintptr_t at; size_t size; } big;
static big *g_big;
static uint32_t g_big_slots, g_big_n;

static uint32_t big_home(uintptr_t at) { return (uint32_t)((at >> 12) * 2654435761u) & (g_big_slots - 1); }

static big *big_find(uintptr_t at)
{
    uint32_t i;
    if (!g_big_n) return NULL;
    for (i = big_home(at); g_big[i].at; i = (i + 1) & (g_big_slots - 1))
        if (g_big[i].at == at) return &g_big[i];
    return NULL;
}

static bool big_add(uintptr_t at, size_t size)
{
    uint32_t i;
    if ((g_big_n + 1) * 2 > g_big_slots) {
        big *old = g_big;
        const uint32_t was = g_big_slots, slots = was ? was * 2 : 1024;
        vm_address_t fresh = 0;
        if (vm_allocate(mach_task_self(), &fresh, slots * sizeof(big), VM_FLAGS_ANYWHERE | VM_MAKE_TAG(VM_MEMORY_MALLOC)) != KERN_SUCCESS) return false;
        g_big = (big *)fresh;
        g_big_slots = slots;
        for (i = 0; i < was; i++)
            if (old[i].at) {
                uint32_t k = big_home(old[i].at);
                while (g_big[k].at) k = (k + 1) & (slots - 1);
                g_big[k] = old[i];
            }
        if (old) vm_deallocate(mach_task_self(), (vm_address_t)old, was * sizeof(big));
    }
    for (i = big_home(at); g_big[i].at; i = (i + 1) & (g_big_slots - 1)) {}
    g_big[i].at = at;
    g_big[i].size = size;
    g_big_n++;
    return true;
}

static void big_remove(big *b)
{
    uint32_t hole = (uint32_t)(b - g_big), i = hole;
    /* What follows it in its run moved back over it, where its home allows. */
    for (;;) {
        uint32_t home;
        i = (i + 1) & (g_big_slots - 1);
        if (!g_big[i].at) break;
        home = big_home(g_big[i].at);
        if (((i - home) & (g_big_slots - 1)) >= ((i - hole) & (g_big_slots - 1))) {
            g_big[hole] = g_big[i];
            hole = i;
        }
    }
    g_big[hole].at = 0;
    g_big_n--;
}

/* ---- the callers of the blocks that live (the flag malloc-sites): a site is the addresses of up to DEEP calls */
#define DEEP 5
typedef struct site { uint32_t at[DEEP], bytes, blocks; } site;
typedef struct seen { uint32_t at, site, size; } seen;
#define SITES 8192u
#define SEEN (1u << 19)
static site *g_sites;
static seen *g_seen;
static uint32_t g_seen_n;

static uint32_t seen_home(uint32_t at) { return (at >> 4) * 2654435761u >> 13; }

static void site_note(void *p, size_t size, void *frame)
{
    uint32_t at[DEEP] = { 0 }, h = 2166136261u, i, k;
    const uintptr_t top = (uintptr_t)pthread_get_stackaddr_np(pthread_self()), low = top - pthread_get_stacksize_np(pthread_self());
    uintptr_t f = (uintptr_t)frame;
    int n, skip = 2;                      /* (into malloc_zone_malloc, and into malloc) */
    for (n = 0; n < DEEP && f >= low && f + 8 <= top && !(f & 3);) {
        const uintptr_t next = ((uintptr_t *)f)[0], back = ((uintptr_t *)f)[1];
        if (skip) skip--;
        else at[n++] = (uint32_t)(back & ~1u);
        if (next <= f) break;
        f = next;
    }
    for (i = 0; i < DEEP; i++) h = (h ^ at[i]) * 16777619u;
    for (i = h & (SITES - 1), k = 0; k < SITES && g_sites[i].blocks + g_sites[i].bytes + g_sites[i].at[0] && memcmp(g_sites[i].at, at, sizeof(at)); k++)
        i = (i + 1) & (SITES - 1);
    if (k == SITES || g_seen_n > SEEN / 4 * 3) return;
    memcpy(g_sites[i].at, at, sizeof(at));
    for (h = seen_home((uint32_t)(uintptr_t)p); g_seen[h].at; h = (h + 1) & (SEEN - 1)) {}
    g_seen_n++;
    g_seen[h].at = (uint32_t)(uintptr_t)p;
    g_seen[h].site = i;
    g_seen[h].size = (uint32_t)size;
    g_sites[i].bytes += (uint32_t)size;
    g_sites[i].blocks++;
}

static void site_gone(void *p)
{
    uint32_t h = seen_home((uint32_t)(uintptr_t)p), hole;
    for (; g_seen[h].at != (uint32_t)(uintptr_t)p; h = (h + 1) & (SEEN - 1))
        if (!g_seen[h].at) return;
    g_sites[g_seen[h].site].bytes -= g_seen[h].size;
    g_sites[g_seen[h].site].blocks--;
    g_seen_n--;
    /* (What follows it in its run moved back over it, as the big blocks' table does: a mark left there instead had every search go over all that was ever freed.) */
    for (hole = h;;) {
        h = (h + 1) & (SEEN - 1);
        if (!g_seen[h].at) break;
        if (((h - seen_home(g_seen[h].at)) & (SEEN - 1)) >= ((h - hole) & (SEEN - 1))) {
            g_seen[hole] = g_seen[h];
            hole = h;
        }
    }
    g_seen[hole].at = 0;
}

/* ---- the packed heap's blocks */

/* A block's size, 0 where it is none of these: its place in one of the heap's units, its size and its neighbour's word for it, or the big blocks' table. */
static size_t own_size(const void *p)
{
    const uintptr_t at = (uintptr_t)p;
    if (!p || (at & 15)) return 0;
    if (g_units[at >> UNIT_BITS] && g_units[(at - 8) >> UNIT_BITS]) {
        mchunkptr c = mem2chunk(p);
        const size_t n = chunksize(c);
        if (!is_inuse(c) || n < MIN_CHUNK_SIZE || (n & 15) || n > BIG + PAGE * 2 + 64 || !g_units[(at + n - 8) >> UNIT_BITS] || !next_pinuse(c)) return 0;
        return n - overhead_for(c);
    }
    if (!(at & (PAGE - 1)) && g_big_n) {
        big *b;
        size_t n;
        pthread_mutex_lock(&g_lock);
        b = big_find(at);
        n = b ? b->size : 0;
        pthread_mutex_unlock(&g_lock);
        return n;
    }
    return 0;
}

/*
 * iOS's malloc has its blocks of up to 496 bytes at multiples of 16 and every longer one at a multiple of 512, and iOS's own
 * code counts on it: ImageIO reads a JPEG's blocks with NEON loads that want 32 (vld1.16 {d16-d19}, [r1 :256]), and with
 * multiples of 16 alone every second picture or so ended the app with a SIGBUS (WhatsApp's photos on an iPhone 4). 64, a cache
 * line, is as much as any instruction asks for.
 */
#define TINY ((size_t)496)
#define LINE ((size_t)64)

/* n small bytes of a part's, at a multiple of align. */
static void *part_take(int part, size_t align, size_t n)
{
    if (n > TINY && align < LINE) align = LINE;
    g_part = (unsigned char)(part + 1);
    if (!part) return align <= 16 ? dlmalloc(n) : dlmemalign(align, n);
    return align <= 16 ? mspace_malloc(g_kept[part].part, n) : mspace_memalign(g_kept[part].part, align, n);
}

/* One of n bytes at a multiple of align (16 to a page for a big one), under the lock; NULL where there is no room. */
static void *take(int part, size_t align, size_t n)
{
    void *p;
    if (n >= BIG && align <= PAGE) {
        vm_address_t at = 0;
        const size_t size = PAGES(n);
        if (size < n) return NULL;
        if (vm_allocate(mach_task_self(), &at, size, VM_FLAGS_ANYWHERE | VM_MAKE_TAG(VM_MEMORY_MALLOC_LARGE)) != KERN_SUCCESS) return NULL;
        if (!big_add(at, size)) {
            vm_deallocate(mach_task_self(), at, size);
            return NULL;
        }
        g_taken += (uint32_t)size;
        g_in_blocks += (uint32_t)size;
        g_blocks++;
        return (void *)at;
    }
    if (n >= BIG) return NULL;            /* (aligned to more than a page and big: the zone's own) */
    /* (The default zone's grows 256 KB at a time; the others', most of them of a few blocks, 64 KB, as it does where no hole of 256 is left.) */
    if (part) dlmallopt(M_GRANULARITY, (int)UNIT);
    p = part_take(part, align, n);
    if (!p && !part) {
        dlmallopt(M_GRANULARITY, (int)UNIT);
        p = part_take(part, align, n);
    }
    dlmallopt(M_GRANULARITY, (int)DEFAULT_GRANULARITY);
    if (p) {
        g_in_blocks += (uint32_t)dlmalloc_usable_size(p);
        g_blocks++;
    }
    return p;
}

/* A block of these given back, under the lock, whichever zone it is given to; false: none of these. */
static bool give(void *p)
{
    const unsigned part = g_units[(uintptr_t)p >> UNIT_BITS];
    big *b;
    if (part) {
        g_in_blocks -= (uint32_t)dlmalloc_usable_size(p);
        g_blocks--;
        if (part == 1) dlfree(p);
        else mspace_free(g_kept[part - 1].part, p);
        return true;
    }
    if (((uintptr_t)p & (PAGE - 1)) || !(b = big_find((uintptr_t)p))) return false;
    {
        const size_t size = b->size;
        big_remove(b);
        vm_deallocate(mach_task_self(), (vm_address_t)p, size);
        g_taken -= (uint32_t)size;
        g_in_blocks -= (uint32_t)size;
        g_blocks--;
    }
    return true;
}

static void *own_take(malloc_zone_t *z, size_t align, size_t n, void *frame)
{
    void *p;
    pthread_mutex_lock(&g_lock);
    p = take(part_of(z), align, n);
    if (p && g_sites) site_note(p, n, frame);
    pthread_mutex_unlock(&g_lock);
    return p;
}

static size_t z_size(malloc_zone_t *z, const void *p)
{
    const size_t n = own_size(p);
    return n ? n : was_of(z)->size(z, p);
}

static void *z_malloc(malloc_zone_t *z, size_t n)
{
    void *p = own_take(z, 16, n, __builtin_frame_address(0));
    return p ? p : was_of(z)->malloc(z, n);
}

static void *z_calloc(malloc_zone_t *z, size_t count, size_t each)
{
    const size_t n = count * each;
    void *p;
    if (each && n / each != count) return NULL;
    p = own_take(z, 16, n, __builtin_frame_address(0));
    if (!p) return was_of(z)->calloc(z, count, each);
    if (n < BIG) memset(p, 0, n);         /* (a big one's pages are fresh) */
    return p;
}

static void *z_memalign(malloc_zone_t *z, size_t align, size_t n)
{
    void *p = own_take(z, align, n, __builtin_frame_address(0));
    return p ? p : was_of(z)->memalign(z, align, n);
}

static void *z_valloc(malloc_zone_t *z, size_t n)
{
    void *p = own_take(z, PAGE, n, __builtin_frame_address(0));
    if (!p) return was_of(z)->valloc(z, n);
    if (n < BIG) memset(p, 0, n);
    return p;
}

static void z_free(malloc_zone_t *z, void *p)
{
    bool own;
    if (!p) return;
    pthread_mutex_lock(&g_lock);
    if (g_sites) site_gone(p);
    own = give(p);
    pthread_mutex_unlock(&g_lock);
    if (!own) was_of(z)->free(z, p);
}

static void z_free_definite_size(malloc_zone_t *z, void *p, size_t n)
{
    bool own;
    if (!p) return;
    pthread_mutex_lock(&g_lock);
    if (g_sites) site_gone(p);
    own = give(p);
    pthread_mutex_unlock(&g_lock);
    if (own) return;
    if (was_of(z)->free_definite_size) was_of(z)->free_definite_size(z, p, n);
    else was_of(z)->free(z, p);
}

static void *z_realloc(malloc_zone_t *z, void *p, size_t n)
{
    void *frame = __builtin_frame_address(0), *q = NULL;
    size_t had;
    if (!p) return z_malloc(z, n);
    had = own_size(p);
    if (!had) {
        /* (One of the zone's own from before: moved here, where there is room.) */
        had = was_of(z)->size(z, p);
        q = had ? own_take(z, 16, n, frame) : NULL;
        if (!q) return was_of(z)->realloc(z, p, n);
        memcpy(q, p, had < n ? had : n);
        was_of(z)->free(z, p);
        return q;
    }
    pthread_mutex_lock(&g_lock);
    if (g_units[(uintptr_t)p >> UNIT_BITS]) {
        if (n < BIG) {
            const int part = g_units[(uintptr_t)p >> UNIT_BITS] - 1;
            g_part = (unsigned char)(part + 1);
            /* (Where it is or not at all: one that moves is taken anew, below, as long ones lie.) */
            if (n <= TINY || !((uintptr_t)p & (LINE - 1))) q = part ? mspace_realloc_in_place(g_kept[part].part, p, n) : dlrealloc_in_place(p, n);
            if (q) {
                g_in_blocks += (uint32_t)dlmalloc_usable_size(q) - (uint32_t)had;
                if (g_sites) {
                    site_gone(p);
                    site_note(q, n, frame);
                }
            }
        }
    } else if (n >= BIG && PAGES(n) >= n) {
        big *b = big_find((uintptr_t)p);
        const size_t size = PAGES(n);
        if (size < b->size) {
            /* Shorter: the pages past it given back. */
            vm_deallocate(mach_task_self(), (vm_address_t)p + size, b->size - size);
            g_taken -= (uint32_t)(b->size - size);
            g_in_blocks -= (uint32_t)(b->size - size);
            b->size = size;
            q = p;
        } else if (size == b->size) {
            q = p;
        } else {
            /* Longer: where it is, if what follows it is free. */
            vm_address_t at = (vm_address_t)p + b->size;
            if (vm_allocate(mach_task_self(), &at, size - b->size, VM_FLAGS_FIXED | VM_MAKE_TAG(VM_MEMORY_MALLOC_LARGE)) == KERN_SUCCESS) {
                g_taken += (uint32_t)(size - b->size);
                g_in_blocks += (uint32_t)(size - b->size);
                b->size = size;
                q = p;
            }
        }
        if (q && g_sites) {
            site_gone(p);
            site_note(q, n, frame);
        }
    }
    pthread_mutex_unlock(&g_lock);
    if (q) return q;
    /* From one kind to the other, or to another place. */
    q = z_malloc(z, n);
    if (!q) return NULL;
    memcpy(q, p, had < n ? had : n);
    z_free(z, p);
    return q;
}

static unsigned z_batch_malloc(malloc_zone_t *z, size_t n, void **out, unsigned want)
{
    unsigned k = 0;
    pthread_mutex_lock(&g_lock);
    for (; k < want && (out[k] = take(part_of(z), 16, n)) != NULL; k++)
        if (g_sites) site_note(out[k], n, __builtin_frame_address(0));
    pthread_mutex_unlock(&g_lock);
    if (!k && want && was_of(z)->batch_malloc) return was_of(z)->batch_malloc(z, n, out, want);
    return k;
}

static void z_batch_free(malloc_zone_t *z, void **p, unsigned n)
{
    while (n--) z_free(z, *p++);
}

static size_t z_good_size(malloc_zone_t *z, size_t n)
{
    (void)z;
    if (n >= BIG) return PAGES(n) >= n ? PAGES(n) : n;
    return n < MIN_REQUEST ? MIN_REQUEST + 1 : request2size(n) - CHUNK_OVERHEAD;
}

static void z_force_lock(malloc_zone_t *z)
{
    if (z == g_kept[0].z) pthread_mutex_lock(&g_lock);
    was_of(z)->introspect->force_lock(z);
}

static void z_force_unlock(malloc_zone_t *z)
{
    was_of(z)->introspect->force_unlock(z);
    if (z == g_kept[0].z) pthread_mutex_unlock(&g_lock);
}

static void z_statistics(malloc_zone_t *z, malloc_statistics_t *st)
{
    was_of(z)->introspect->statistics(z, st);
    if (z != g_kept[0].z) return;         /* (one heap for all of them: said with the default zone) */
    pthread_mutex_lock(&g_lock);
    st->blocks_in_use += g_blocks;
    st->size_in_use += g_in_blocks;
    st->max_size_in_use += g_in_blocks;
    st->size_allocated += g_taken;
    pthread_mutex_unlock(&g_lock);
}

static size_t z_pressure_relief(malloc_zone_t *z, size_t goal)
{
    mg_darwin_malloc_trim();
    return was_of(z)->pressure_relief ? was_of(z)->pressure_relief(z, goal) : 0;
}

/* The blocks that live in a part: its segments walked from one to the next. */
static void part_held(mspace part, uint32_t *bytes, uint32_t *blocks)
{
    const mstate m = (mstate)part;
    msegmentptr g;
    for (g = &m->seg; g; g = g->next) {
        mchunkptr c = align_as_chunk(g->base);
        while (segment_holds(g, c) && c != m->top && c->head != FENCEPOST_HEAD) {
            /* (The first of its first segment is the part's own record.) */
            if (is_inuse(c) && chunk2mem(c) != (void *)m) {
                *bytes += (uint32_t)(chunksize(c) - overhead_for(c));
                ++*blocks;
            }
            c = next_chunk(c);
        }
    }
}

/*
 * A zone destroyed: its part of the heap goes with all that was in it (its big blocks, which nothing tells apart, stay).
 * What it had before stays: the heap has the room of its regions on loan.
 */
static void z_destroy(malloc_zone_t *z)
{
    int part;
    pthread_mutex_lock(&g_lock);
    if ((part = part_of(z)) != 0) {
        const mspace gone = g_kept[part].part;
        uint32_t bytes = 0, blocks = 0;
        part_held(gone, &bytes, &blocks);
        g_in_blocks -= bytes;
        g_blocks -= blocks;
        g_kept[part].part = NULL;
        g_kept[part].z = NULL;
        destroy_mspace(gone);
    }
    pthread_mutex_unlock(&g_lock);
}

/*
 * The free room of a zone's regions borrowed for the packed heap, now that nothing is put there any more. Its regions for
 * blocks of 512 bytes to 15 KB are the large ones, 8 MB each, one or more for each processor's share of the threads:
 * blocks of 15 KB are asked of the zone's own malloc, on this thread and then on others until each region has been met,
 * nearly as many of a region as it holds -- one more than it holds would make another. Those that lie side by side are one
 * range of memory, of which the whole units are the heap's from now on; the odd ends are given back.
 */
#define LOAN ((size_t)15 << 10)
#define REGION ((uintptr_t)8 << 20)
#define FULL 524u                         /* of 544 */
typedef struct loan {
    malloc_zone_t *z;
    malloc_zone_t *was;
    void **at;
    uint32_t n, max;
    struct { uintptr_t base; uint32_t n; } region[16];
    int regions;
} loan;

static int by_address(const void *a, const void *b)
{
    const uintptr_t x = (uintptr_t)*(void *const *)a, y = (uintptr_t)*(void *const *)b;
    return x < y ? -1 : x > y;
}

static void *borrow_some(void *user)
{
    loan *l = (loan *)user;
    while (l->n < l->max) {
        void *p = l->was->malloc(l->z, LOAN);
        const uintptr_t base = (uintptr_t)p & ~(REGION - 1);
        int i;
        if (!p) break;
        for (i = 0; i < l->regions && l->region[i].base != base; i++) {}
        if (i == l->regions) {
            if (i == (int)(sizeof(l->region) / sizeof(l->region[0]))) {
                l->was->free(l->z, p);
                break;
            }
            l->region[i].base = base;
            l->region[i].n = 0;
            l->regions++;
        }
        if (l->region[i].n >= FULL) {
            /* (Another thread's share, and it has been had.) */
            l->was->free(l->z, p);
            break;
        }
        l->at[l->n++] = p;
        if (++l->region[i].n == FULL) break;
    }
    return NULL;
}

static void borrow(kept *k)
{
    malloc_statistics_t st;
    vm_address_t room = 0;
    vm_size_t span;
    loan l;
    uint32_t i, j;
    int want, tries;
    memset(&st, 0, sizeof(st));
    k->was.introspect->statistics(k->z, &st);
    want = (int)(st.size_allocated / REGION);
    if (!want) return;
    memset(&l, 0, sizeof(l));
    l.z = k->z;
    l.was = &k->was;
    l.max = (uint32_t)(want + 2) * FULL;
    span = PAGES(l.max * sizeof(void *));
    if (vm_allocate(mach_task_self(), &room, span, VM_FLAGS_ANYWHERE) != KERN_SUCCESS) return;
    l.at = (void **)room;
    borrow_some(&l);
    for (tries = 0; tries < 6 && l.regions < want; tries++) {
        pthread_t t;
        if (pthread_create(&t, NULL, borrow_some, &l) != 0) break;
        pthread_join(t, NULL);
    }
    qsort(l.at, l.n, sizeof(void *), by_address);
    for (i = 0; i < l.n; i = j) {
        uintptr_t lo = (uintptr_t)l.at[i], hi = lo + LOAN, a, b;
        uint32_t m;
        bool taken = false;
        for (j = i + 1; j < l.n && (uintptr_t)l.at[j] == hi; j++) hi += LOAN;
        a = (lo + UNIT - 1) & ~(UNIT - 1);
        b = hi & ~(UNIT - 1);
        if (b >= a + 4 * UNIT) {
            pthread_mutex_lock(&g_lock);
            if (g_nborrowed < (int)(sizeof(g_borrowed) / sizeof(g_borrowed[0])) && spare_give(a, b)) {
                g_borrowed[g_nborrowed].lo = a;
                g_borrowed[g_nborrowed++].hi = b;
                g_loaned += (uint32_t)(b - a);
                taken = true;
            }
            pthread_mutex_unlock(&g_lock);
        }
        /* (What lies outside the whole units goes back: a block that a unit's edge cuts stays, as its other half is used.) */
        for (m = i; m < j; m++) {
            const uintptr_t p = (uintptr_t)l.at[m];
            if (!taken || p + LOAN <= a || p >= b) l.was->free(l.z, (void *)p);
        }
    }
    vm_deallocate(mach_task_self(), room, span);
}

/* The zone's functions put in front of its own, which are kept. */
static kept *pack_zone(malloc_zone_t *z)
{
    const vm_address_t page = (vm_address_t)z & ~(vm_address_t)(PAGE - 1);
    const vm_size_t span = PAGES((vm_address_t)z + sizeof(*z) - page);
    kept *k;
    int i = g_nkept ? 1 : 0;
    /* (The place of one destroyed, or a new one.) */
    while (i < g_nkept && g_kept[i].z) i++;
    if (i == KEPT || sizeof(void *) != 4) return NULL;
    if (z->version < 5 || !z->memalign || !z->introspect || !z->introspect->statistics) return NULL;
    k = &g_kept[i];
    memcpy(&k->was, z, z->version >= 8 ? sizeof(*z) : offsetof(malloc_zone_t, pressure_relief));
    if (z->version < 6) k->was.free_definite_size = NULL;
    memcpy(&k->introspect, z->introspect, z->version >= 7 ? sizeof(k->introspect) : offsetof(malloc_introspection_t, enable_discharge_checking));
    k->introspect.good_size = z_good_size;
    k->introspect.force_lock = z_force_lock;
    k->introspect.force_unlock = z_force_unlock;
    k->introspect.statistics = z_statistics;
    k->part = NULL;
    if (i) {
        pthread_mutex_lock(&g_lock);
        g_part = (unsigned char)(i + 1);
        dlmallopt(M_GRANULARITY, (int)UNIT);
        k->part = create_mspace(0, 0);
        dlmallopt(M_GRANULARITY, (int)DEFAULT_GRANULARITY);
        pthread_mutex_unlock(&g_lock);
        if (!k->part) return NULL;
    }
    k->z = z;
    __sync_synchronize();
    if (i == g_nkept) g_nkept++;
    __sync_synchronize();
    /* (iOS keeps the zone's functions where nothing may write.) */
    if (vm_protect(mach_task_self(), page, span, FALSE, VM_PROT_READ | VM_PROT_WRITE) != KERN_SUCCESS) {
        if (i) z_destroy(z);
        else g_nkept = 0;
        return NULL;
    }
    /* What knows a block of the packed heap first, and only then what makes one: another thread may be in between. */
    z->size = z_size;
    z->free = z_free;
    z->realloc = z_realloc;
    z->batch_free = z_batch_free;
    if (z->version >= 6) z->free_definite_size = z_free_definite_size;
    z->introspect = &k->introspect;
    z->destroy = z_destroy;
    __sync_synchronize();
    z->malloc = z_malloc;
    z->calloc = z_calloc;
    z->valloc = z_valloc;
    z->batch_malloc = z_batch_malloc;
    z->memalign = z_memalign;
    if (z->version >= 8) z->pressure_relief = z_pressure_relief;
    vm_protect(mach_task_self(), page, span, FALSE, VM_PROT_READ);
    return k;
}

bool mg_darwin_malloc_pack(bool sites)
{
    if (g_packed) return true;
    if (sites && !g_sites) {
        vm_address_t a = 0, b = 0;
        if (vm_allocate(mach_task_self(), &a, SITES * sizeof(site), VM_FLAGS_ANYWHERE) == KERN_SUCCESS &&
            vm_allocate(mach_task_self(), &b, SEEN * sizeof(seen), VM_FLAGS_ANYWHERE) == KERN_SUCCESS) {
            g_seen = (seen *)b;
            g_sites = (site *)a;
        }
    }
    if (!pack_zone(malloc_default_zone())) return false;
    g_packed = true;
    borrow(&g_kept[0]);
    return true;
}

/*
 * iOS's libraries make zones of their own, each with regions of 8 MB for its first small blocks on each processor's share
 * of the threads: OpenGL's alone have four on the iPad 2 -- GFXMallocZone, GPUSupport_mallocZone, and the PowerVR driver's
 * SGX543_glrPPIMGMallocZone and SGX543_glrIMGCompilerMallocZone --, 72 MB and more of addresses for 0.2 MB of blocks in three
 * of them, in Google's sign-in, where Chromium then found no 2 MB. They are found among the process's zones as they come
 * (after each context is made and has drawn once) by their malloc, which is the default zone's as it
 * was: zones that keep their memory another way (JavaScriptCore's, the purgeable one) are left alone.
 */
void mg_darwin_malloc_pack_more(void)
{
    static pthread_mutex_t one = PTHREAD_MUTEX_INITIALIZER;
    vm_address_t *zones = NULL;
    unsigned n = 0, i;
    if (!g_packed || pthread_mutex_trylock(&one) != 0) return;
    if (malloc_get_all_zones(mach_task_self(), NULL, &zones, &n) == KERN_SUCCESS)
        for (i = 0; i < n; i++) {
            malloc_zone_t *z = (malloc_zone_t *)zones[i];
            kept *k;
            if (!z || z == g_kept[0].z || z->malloc != g_kept[0].was.malloc) continue;
            k = pack_zone(z);
            if (k) borrow(k);
        }
    pthread_mutex_unlock(&one);
}

/*
 * The addresses ART's boot image is linked to stand at (MG_ART_IMAGE_AT_IOS, bionic/mg_bionic.h), held from before iOS's
 * frameworks start until the core asks for them: a region of theirs, 8 MB at an address iOS picks by chance, stood in them
 * at one start of twenty or so, and ART then ran with no image and ended within seconds. By the megabyte: a bit for each
 * still held here.
 */
#define IMAGE_AT 0x28000000u
#define IMAGE_MB 32u
static uint32_t g_image_held;

void mg_darwin_image_hold(void)
{
    uint32_t i;
    for (i = 0; i < IMAGE_MB; i++) {
        vm_address_t at = IMAGE_AT + (i << 20);
        if ((g_image_held >> i) & 1) continue;
        if (vm_allocate(mach_task_self(), &at, 1u << 20, VM_FLAGS_FIXED) != KERN_SUCCESS) continue;
        vm_protect(mach_task_self(), at, 1u << 20, FALSE, VM_PROT_NONE);
        g_image_held |= 1u << i;
    }
}

void mg_darwin_image_hold_give(const void *p, uint32_t size)
{
    const uintptr_t lo = (uintptr_t)p, hi = lo + size;
    uint32_t i;
    if (!g_image_held || hi <= IMAGE_AT || lo >= IMAGE_AT + (IMAGE_MB << 20)) return;
    for (i = 0; i < IMAGE_MB; i++) {
        const uintptr_t at = IMAGE_AT + (i << 20);
        const uint32_t bit = 1u << i;
        if (at + (1u << 20) <= lo || at >= hi) continue;
        if (__sync_fetch_and_and(&g_image_held, ~bit) & bit) vm_deallocate(mach_task_self(), at, 1u << 20);
    }
}

#if defined(MG_MALLOC_LIBRARY)
/*
 * As a library of its own, the first the program loads (tools/build-ios.sh): packed before UIKit, CoreFoundation and the
 * rest are started. From main() it came after them: iOS's malloc had taken 28 MB of regions by then, for the 0.4 MB of
 * blocks they had made, and nothing went into them any more. The flag malloc-sites keeps who has the blocks.
 */
__attribute__((constructor)) static void pack_first(void)
{
    /* (Where apps run on ART: artvm/mg_artvm.c, mg_artvm_set_root.) */
#define MEGLER "/var/mobile/Library/Megler/"
    if (access(MEGLER "flags/dvm", F_OK) != 0 && (access(MEGLER "flags/art", F_OK) == 0 ||
        (access(MEGLER "android/lib-art/libart.so", F_OK) == 0 && access(MEGLER "android/framework/arm/boot.art", F_OK) == 0))) mg_darwin_image_hold();
#undef MEGLER
    mg_darwin_malloc_pack(access("/var/mobile/Library/Megler/flags/malloc-sites", F_OK) == 0);
}
#endif

void mg_darwin_malloc_held(uint32_t *in_blocks, uint32_t *blocks, uint32_t *taken)
{
    pthread_mutex_lock(&g_lock);
    *in_blocks = g_in_blocks;
    *blocks = g_blocks;
    *taken = g_taken;
    pthread_mutex_unlock(&g_lock);
}

void mg_darwin_malloc_trim(void)
{
    if (!g_packed) return;
    pthread_mutex_lock(&g_lock);
    dlmalloc_trim(0);
    pthread_mutex_unlock(&g_lock);
}

void mg_darwin_malloc_zones(void (*say)(const char *line))
{
    vm_address_t *zones = NULL;
    unsigned n = 0, i;
    if (malloc_get_all_zones(mach_task_self(), NULL, &zones, &n) != KERN_SUCCESS) return;
    for (i = 0; i < n; i++) {
        malloc_zone_t *z = (malloc_zone_t *)zones[i];
        malloc_statistics_t st;
        char line[200];
        if (!z || !z->introspect || !z->introspect->statistics) continue;
        memset(&st, 0, sizeof(st));
        z->introspect->statistics(z, &st);
        snprintf(line, sizeof(line), "zone %s: %.1f MB in %u blocks on %.1f MB of addresses", z->zone_name ? z->zone_name : "of no name",
                 (double)st.size_in_use / 1048576.0, (unsigned)st.blocks_in_use, (double)st.size_allocated / 1048576.0);
        say(line);
    }
}

void mg_darwin_malloc_sites(void (*say)(const char *line), int n)
{
    /* (The largest picked one after another from a copy taken under the lock: `say` may allocate.) */
    vm_address_t at = 0;
    site *copy;
    if (!g_sites || vm_allocate(mach_task_self(), &at, SITES * sizeof(site), VM_FLAGS_ANYWHERE) != KERN_SUCCESS) return;
    copy = (site *)at;
    pthread_mutex_lock(&g_lock);
    memcpy(copy, g_sites, SITES * sizeof(site));
    pthread_mutex_unlock(&g_lock);
    while (n-- > 0) {
        char line[600];
        size_t used;
        uint32_t i, best = 0;
        for (i = 1; i < SITES; i++)
            if (copy[i].bytes > copy[best].bytes) best = i;
        if (!copy[best].bytes) break;
        used = (size_t)snprintf(line, sizeof(line), "%6u KB in %6u blocks:", (unsigned)(copy[best].bytes >> 10), (unsigned)copy[best].blocks);
        for (i = 0; i < DEEP && copy[best].at[i] && used < sizeof(line) - 80; i++) {
            Dl_info dl;
            const char *base = NULL;
            if (dladdr((const void *)(uintptr_t)copy[best].at[i], &dl) && dl.dli_fname) base = strrchr(dl.dli_fname, '/');
            used += (size_t)snprintf(line + used, sizeof(line) - used, " %s+0x%x", base ? base + 1 : "?",
                                     (unsigned)(base ? copy[best].at[i] - (uint32_t)(uintptr_t)dl.dli_fbase : copy[best].at[i]));
        }
        say(line);
        copy[best].bytes = 0;
    }
    vm_deallocate(mach_task_self(), at, SITES * sizeof(site));
}
#endif

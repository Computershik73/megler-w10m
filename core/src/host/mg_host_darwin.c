/*
 * The host layer over iOS (armv7, iOS 6 and later; a jailbroken device, which
 * lets a program run code it wrote itself).
 *
 * Compiled with the rest of the core to Android's calling convention
 * (docs/IOS-ABI.md). It calls iOS directly wherever the two conventions agree --
 * 32-bit arguments, structures with no 64-bit members out of their AAPCS
 * places -- and through host/darwin/mg_darwin_sys.c wherever they do not
 * (an off_t, a struct stat). Close to mg_host_posix.c, which it was made from;
 * what iOS lacks of Linux is done another way here and says so.
 */
#if defined(__APPLE__)

#include "mg_host.h"
#include "darwin/mg_darwin_malloc.h"
#include "darwin/mg_darwin_sys.h"

#include <arpa/inet.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <ifaddrs.h>
#include <libkern/OSCacheControl.h>
#include <math.h>
#include <mach-o/dyld.h>
#include <mach-o/loader.h>
#include <malloc/malloc.h>
#include <mach/mach.h>
#include <mach/mach_time.h>
#include <net/if.h>
#include <net/if_dl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <stdio.h>
#include <sys/event.h>
#include <sys/file.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/sockio.h>
#include <sys/stat.h>
#include <sys/sysctl.h>
#include <sys/statvfs.h>
#include <strings.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

/* (sys/stat.h is here for mkdir's prototype and these: its struct stat is iOS's layout, never used in this file.) */
#define S_IFMT_ S_IFMT
#define S_IFDIR_ S_IFDIR

/* The neutral structure is laid out alike by both conventions; mg_darwin_sys.c checks the same from Apple's side. */
_Static_assert(sizeof(mg_sys_stat) == 80 && offsetof(mg_sys_stat, size) == 8 && offsetof(mg_sys_stat, blocks) == 48, "mg_sys_stat");

u64 mg_call_aligned(void *fn, void *arg);
/* mg_call_aligned for a signal handler: the VFP registers and FPSCR kept, which iOS 6's sigreturn does not put back. */
u64 mg_call_signal(void *fn, void *arg);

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

/*
 * (Anonymous memory of the core's own carries a tag of its own, VM_MEMORY_APPLICATION_SPECIFIC_1, which Darwin's mmap takes
 * where the descriptor would be: on the address map what the core made and has no name for is told apart from iOS's.)
 */
#define CORE_TAG VM_MEMORY_APPLICATION_SPECIFIC_1

static void *mm(void *addr, size_t len, int prot, int flags, int fd, u64 off)
{
    if ((flags & MAP_ANON) && fd == -1) fd = VM_MAKE_TAG(CORE_TAG);
    return mg_sys_mmap(addr, (u32)len, prot, flags, fd, (u32)off, (u32)(off >> 32));
}

void *mg_mem_reserve(size_t size)
{
    void *p = mm(NULL, size, PROT_NONE, MAP_PRIVATE | MAP_ANON, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

/*
 * (Darwin's mmap places a mapping where it fits from the bottom up, not from the top: a lasting block goes wherever it
 * fits, as any other.)
 */
void *mg_mem_reserve_high(size_t size) { return mg_mem_reserve(size); }
/* (No stretch looked at here: placed as mg_mem_reserve places it.) */
void *mg_mem_reserve_largest(size_t size, size_t keep)
{
    (void)keep;
    return mg_mem_reserve(size);
}

/* Sections: a Mach memory entry, each view a vm_map of it. */
struct mg_section {
    u32 entry;
    u64 size;
    int fd;                            /* a file's (mg_section_of_file), its private views the file's own: -1 not */
};
static bool code_views_run(void);

static volatile i32 g_views_kb;

/* (Whole pages, as they are unmapped.) */
static void views_count(size_t size, int sign) { mg_atomic_add(&g_views_kb, sign * (i32)(MG_ALIGN_UP(size, (size_t)MG_PAGE) >> 10)); }

u32 mg_views_kb(void) { return (u32)g_views_kb; }

void mg_views_set_high(int on) { (void)on; }

u32 mg_views_high_made(void) { return 0; }

/* (Code runs from a Mach memory entry's views as they are: mg_section_create's.) */
mg_section *mg_section_create_code(u64 size) { return mg_section_create(size); }

mg_section *mg_section_create(u64 size)
{
    mg_section *s;
    u32 entry;
    if (!size) return NULL;
    size = MG_ALIGN_UP(size, (u64)MG_PAGE);
    entry = mg_sys_mem_entry((u32)size, (u32)(size >> 32));
    if (!entry) return NULL;
    s = (mg_section *)calloc(1, sizeof(*s));
    if (!s) {
        mg_sys_mem_free(entry);
        return NULL;
    }
    s->entry = entry;
    s->fd = -1;
    s->size = size;
    return s;
}

static void *section_view(mg_section *s, u64 offset, size_t size, int prot, void **base)
{
    void *v;
    if (!s || !size) return NULL;
    size = MG_ALIGN_UP(size, MG_PAGE);
    v = mg_sys_mem_map(s->entry, (u32)offset, (u32)(offset >> 32), (u32)size, prot);
    if (!v) return NULL;
    views_count(size, 1);
    if (base) *base = v;
    return v;
}

void *mg_section_map(mg_section *s, u64 offset, size_t size, bool writable, void **base)
{
    return section_view(s, offset, size, writable ? 3 : 1, base);
}

void *mg_section_map_code(mg_section *s, u64 offset, size_t size, void **base) { return section_view(s, offset, size, 5, base); }
/* (vm_map could: VM_FLAGS_OVERWRITE. Nobody asks for it yet, MG_SECTION_MAPS_OVER.) */
bool mg_section_map_fixed(mg_section *s, u64 offset, size_t size, void *at, bool writable, bool own) { (void)s; (void)offset; (void)size; (void)at; (void)writable; (void)own; return false; }

/*
 * Copy-on-write views of a section, as Linux's MAP_PRIVATE of a memfd and Windows' FILE_MAP_COPY have them: a page shows
 * the section's bytes -- what is written to the section after the view was made too (ld/mg_ld_text.c fills a text a page
 * at a time, as it is first touched, through a writable view of its own) -- until the view's own page is written, and is
 * the process's own from then on. Mach has no such view: vm_map's copy is the section as it was when the view was made
 * (Mach's copy is a snapshot, and a text so viewed showed zeros), and a view with no copy is the section itself, which a
 * write into would change for every copy. So a view here is the section itself (no copy), kept in g_private_views, and
 * nothing may write into one but the core's own window: a part of it given write access (mprotect: an app's inline hook,
 * an unpacker's pass over its code, the core's own patch of app code) is made the process's own first, in place and at
 * once -- vm_map's copy of those bytes put over them with the access they had (mg_sys_mem_privatize), a thread running
 * that code meanwhile never finding a hole -- and is no view of the section after. (Earlier than Linux by a little: a page
 * made writable and never written stops showing what is written to the section later; a text is written only where no
 * copy has a page yet.)
 */
typedef struct private_view {
    u8 *at;
    size_t size;
    u32 entry;
    u64 offset;
} private_view;
static private_view *g_private_views;
static u32 g_nprivate_views, g_private_views_cap;
static mg_lock g_private_views_lock = MG_LOCK_INIT;

/* The views' parts in [p, p + size) taken out of the list (the parts outside kept); with `own`, each made the process's own first. */
static void private_views_cut(u8 *p, size_t size, bool own)
{
    u32 i = 0;
    u8 *end = p + size;
    if (!g_nprivate_views) return;
    mg_lock_acquire(&g_private_views_lock);
    while (i < g_nprivate_views) {
        private_view v = g_private_views[i];
        u8 *a, *b;
        if (v.at + v.size <= p || end <= v.at) {
            i++;
            continue;
        }
        a = v.at > p ? v.at : p;
        b = v.at + v.size < end ? v.at + v.size : end;
        if (own) {
            u64 off = v.offset + (u64)(a - v.at);
            /* (Counted a view still, as mg_section_unmap takes the whole view back.) */
            if (mg_sys_mem_privatize(v.entry, (u32)off, (u32)(off >> 32), a, (u32)(b - a)) != 0)
                mg_warn("host: part of a view of a section could not be made the process's own at %p (%u KB): a write there is every copy's",
                        (void *)a, (unsigned)((b - a) >> 10));
        }
        /* What is left of the view: before the part, and after it. */
        if (a > v.at && b < v.at + v.size) {
            if (g_nprivate_views == g_private_views_cap) {
                g_private_views_cap = g_private_views_cap ? g_private_views_cap * 2 : 64;
                g_private_views = (private_view *)mg_realloc(g_private_views, sizeof(*g_private_views) * g_private_views_cap);
            }
            g_private_views[i].size = (size_t)(a - v.at);
            g_private_views[g_nprivate_views].at = b;
            g_private_views[g_nprivate_views].size = (size_t)(v.at + v.size - b);
            g_private_views[g_nprivate_views].entry = v.entry;
            g_private_views[g_nprivate_views].offset = v.offset + (u64)(b - v.at);
            g_nprivate_views++;
            i++;
        } else if (a > v.at) {
            g_private_views[i].size = (size_t)(a - v.at);
            i++;
        } else if (b < v.at + v.size) {
            g_private_views[i].at = b;
            g_private_views[i].size = (size_t)(v.at + v.size - b);
            g_private_views[i].offset = v.offset + (u64)(b - v.at);
            i++;
        } else {
            g_private_views[i] = g_private_views[--g_nprivate_views];
        }
    }
    mg_lock_release(&g_private_views_lock);
}

/*
 * The calling thread takes what it gives back again itself (mg_mem_hold_places: a library put into a range the app keeps for it): it
 * stays mapped, with no access, and is mapped over. Given back for that moment, iOS put another thread's memory there, lowest free
 * addresses first, and the library did not load.
 */
static MG_THREAD_LOCAL bool t_holds_places;
void mg_mem_hold_places(bool on) { t_holds_places = on; }
u64 mg_mem_places_waited(void) { return 0; }
static void place_left(void *p, size_t size)
{
    if (t_holds_places) mm(p, size, PROT_NONE, MAP_PRIVATE | MAP_ANON | MAP_FIXED, -1, 0);
    else munmap(p, size);
}

/* A view of a file's section, no-access, at `at`: over what is there (`over`), or where nothing is. */
static bool file_view_at(mg_section *s, u64 offset, size_t size, void *at, bool over)
{
    void *v;
    /* (The place is had first: mg_mem_reserve_at says why it is not asked of mmap.) */
    if (!over && mg_mem_reserve_at(at, size) != at) return false;
    v = mm(at, size, PROT_NONE, MAP_PRIVATE | MAP_FIXED, s->fd, offset);
    if (v == MAP_FAILED) {
        if (!over) place_left(at, size);
        return false;
    }
    views_count(size, 1);
    return true;
}

void *mg_section_map_private(mg_section *s, u64 offset, size_t size, void *at)
{
    void *v;
    if (!s || !size || !at) return NULL;
    size = MG_ALIGN_UP(size, MG_PAGE);
    if (s->fd >= 0) return file_view_at(s, offset, size, at, false) ? at : NULL;
    v = mg_sys_mem_map_at(s->entry, (u32)offset, (u32)(offset >> 32), (u32)size, at, 0, t_holds_places);
    if (!v) return NULL;
    views_count(size, 1);
    mg_lock_acquire(&g_private_views_lock);
    if (g_nprivate_views == g_private_views_cap) {
        g_private_views_cap = g_private_views_cap ? g_private_views_cap * 2 : 64;
        g_private_views = (private_view *)mg_realloc(g_private_views, sizeof(*g_private_views) * g_private_views_cap);
    }
    g_private_views[g_nprivate_views].at = (u8 *)v;
    g_private_views[g_nprivate_views].size = size;
    g_private_views[g_nprivate_views].entry = s->entry;
    g_private_views[g_nprivate_views].offset = offset;
    g_nprivate_views++;
    mg_lock_release(&g_private_views_lock);
    return v;
}

/* (A file's section for views at exact addresses: none here -- such mappings stay copies, bionic/mg_libc_mem.c's oat views.) */
/* (To be run only where such views may be: code_views_run.) */
mg_section *mg_section_of_file(const char *path, bool exec)
{
    mg_sys_stat st;
    mg_section *s;
    int fd;
    if (!path || (exec && !code_views_run()) || (fd = open(path, O_RDONLY)) < 0) return NULL;
    fcntl(fd, F_SETFD, FD_CLOEXEC);
    if (mg_sys_fstat(fd, &st) != 0 || (st.mode & S_IFMT_) != S_IFREG || !(s = (mg_section *)calloc(1, sizeof(*s)))) {
        close(fd);
        return NULL;
    }
    s->fd = fd;
    s->size = (u64)st.size;
    return s;
}

int mg_section_map_over(mg_section *s, u64 offset, size_t size, void *at, size_t whole, bool *head, bool *tail)
{
    *head = *tail = true;
    if (!s || s->fd < 0 || !size || size > whole) return 0;
    if (file_view_at(s, offset, size, at, true)) return 1;
    *head = mm(at, size, PROT_NONE, MAP_PRIVATE | MAP_ANON | MAP_FIXED, -1, 0) == at;
    return *head ? 0 : -1;
}

void *mg_section_unmap_reserve(void *base, size_t size)
{
    mg_section_unmap(base, size);
    return mg_mem_reserve_at(base, size) == base ? base : NULL;
}

/*
 * Whether such views may be run: the entry was made of memory that may be run where the jailbreak lets it
 * (mg_sys_mem_entry), and a view of it then may be too. Asked once of a page's view, and said.
 */
bool mg_section_code_views(void)
{
    static volatile i32 known = -1;
    if (known < 0) {
        bool ok = false;
        mg_section *s = mg_section_create(MG_PAGE);
        void *at = s ? mg_mem_reserve(MG_PAGE) : NULL;
        if (at) {
            mg_mem_release(at, MG_PAGE);
            if (mg_section_map_private(s, 0, MG_PAGE, at) == at) {
                ok = mg_mem_protect(at, MG_PAGE, MG_PROT_RX);
                mg_section_unmap(at, MG_PAGE);
            }
        }
        mg_section_close(s);
        mg_info("host: copy-on-write views of a section %s be run here (a library's copies %s its code)", ok ? "may" : "may not",
                ok ? "share" : "are copies of");
        mg_atomic_xchg(&known, ok ? 1 : 0);
    }
    return known == 1;
}

/* A view of a file holds its file here: an unlinked or replaced file stays for whoever has it mapped. */
bool mg_view_holds_file(const void *base) { return base != NULL; }

void mg_section_unmap(void *base, size_t size)
{
    if (!base || !size) return;
    size = MG_ALIGN_UP(size, MG_PAGE);
    private_views_cut((u8 *)base, size, false);
    place_left(base, size);
    views_count(size, -1);
}

/* (A Mach memory entry has no file to pwrite to: a view is mapped instead.) */
bool mg_section_write(mg_section *s, u64 offset, const void *buf, size_t n)
{
    (void)s;
    (void)offset;
    (void)buf;
    (void)n;
    return false;
}

void mg_section_close(mg_section *s)
{
    if (!s) return;
    if (s->fd >= 0) close(s->fd);
    else mg_sys_mem_free(s->entry);
    free(s);
}

void mg_host_pages_said(const char *when) { (void)when; }
void mg_host_memory_costs(mg_call_cost out[MG_MEMORY_CALLS]) { memset(out, 0, sizeof(*out) * MG_MEMORY_CALLS); }
void mg_host_page_costs(const char *file, void (*line)(const char *text, void *user), void *user) { (void)file; line("not measured on this host", user); }

/*
 * There, or not at all: asked of Mach, which refuses a range that something has. mmap with the address as a hint does so on
 * iOS 6; iOS 7 (an iPhone 4 with 7.1.2) takes no hint and places the mapping lowest every time, and nothing was ever had at
 * an address asked for: ART's boot image, Go's arenas, whatever is lined up.
 */
void *mg_mem_reserve_at(void *p, size_t size)
{
    vm_address_t at = (vm_address_t)(uintptr_t)p;
    if (!p) return NULL;
    mg_darwin_image_hold_give(p, (uint32_t)size);
    return vm_map(mach_task_self(), &at, size, 0, VM_FLAGS_FIXED | (t_holds_places ? VM_FLAGS_OVERWRITE : 0) | VM_MAKE_TAG(CORE_TAG), MEMORY_OBJECT_NULL, 0, FALSE, VM_PROT_NONE, VM_PROT_ALL,
                  VM_INHERIT_COPY) == KERN_SUCCESS ? p : NULL;
}

/* (Write access to a part of a copy-on-write view of a section: the part made the process's own first, mg_section_map_private.) */
static void before_writable(void *p, size_t size, int prot)
{
    if (g_nprivate_views && (prot_of(prot) & PROT_WRITE)) private_views_cut((u8 *)p, size, true);
}

/*
 * The write watch (mg_mem_alloc_watched), made of page protection as QNX's and Android's is (mg_host_posix.c): a watched page
 * is read-only until it is written, the store faults, and the handler (fault_body) notes the page written, makes it writable
 * and has the store done again. Without it every collection of the Java heap stopped the app while it marked: Play Store with
 * Google Play services in it on the iPad 2 stood still 0.25 to 0.7 s some twenty times a minute, and its main thread waited
 * 6.9 s of one 7.4 s message for room to allocate.
 *
 * Without a lock, unlike theirs: the collector stops threads by Mach here (thread_suspend), which no signal mask holds off, and
 * one stopped with the lock would keep the collector, which asks for the written pages at its second stop, waiting for good.
 * A page is in one state, changed by compare-and-swap, and whoever has one in a state "being" does the protection's change:
 *
 *   OPEN      writable, and written as far as anyone may know;
 *   SHUTTING  being made read-only (the watch started again): a store that faults waits for the end of it -- only the
 *             collector's threads do this, which it does not stop;
 *   SHUT      read-only and not written since the watch was started again;
 *   OPENING   being made writable by a store that faulted, or by several, their number with the state (OPENERS): written
 *             already for who asks. A thread stopped here is waited for by nobody: another that needs the page counts itself
 *             in and makes it writable too, and the last one out leaves it OPEN. (Not counted, a thread late with its change
 *             made a page writable that had been shut anew meanwhile: 42 stores missed of 94,000 in a trial of this on Linux.)
 *   HELD      being given back or had anew by the heap, which has nothing in it: waited for a while and then passed over, as
 *             whoever does it may be stopped in the middle;
 *   GONE      no access (given back, mg_mem_decommit).
 *
 * Never writable and SHUT, so no store is missed. A page found OPENING as the watch is started again stays as it is and counts
 * as written the next time too. An entry's states are never freed, only had again: a fault may be reading them.
 */
#define WATCH_REGIONS 1024
enum { PAGE_GONE, PAGE_OPEN, PAGE_SHUTTING, PAGE_SHUT, PAGE_OPENING, PAGE_HELD };
#define PAGE_KIND(s) ((s) & 15)
#define OPENER 16                      /* one thread making the page writable, in its state above its kind */
typedef struct watch_region {
    u8 *volatile base;                 /* NULL: nothing watched */
    size_t size;
    volatile i32 *state;               /* one a page, of `room` pages */
    size_t room;
    volatile i32 taken;                /* the entry is someone's */
} watch_region;
static watch_region g_watched[WATCH_REGIONS];
static volatile i32 g_nwatched;        /* entries in use or once used */

static watch_region *watch_find(const void *p)
{
    i32 i, n = g_nwatched;
    for (i = 0; i < n; i++) {
        u8 *b = g_watched[i].base;
        if (b && (const u8 *)p >= b && (const u8 *)p < b + g_watched[i].size) return &g_watched[i];
    }
    return NULL;
}

/* The pages of `r` that [p, p + size) touches; false for none. */
static bool watch_part(const watch_region *r, const void *p, size_t size, size_t *k0, size_t *k1)
{
    const u8 *a = (const u8 *)p, *e = a + size, *b = r->base;
    if (!b || e <= b || a >= b + r->size) return false;
    *k0 = (size_t)((a > b ? a : b) - b) / MG_PAGE;
    *k1 = ((size_t)((e < b + r->size ? e : b + r->size) - b) + MG_PAGE - 1) / MG_PAGE;
    return true;
}

static bool watch_overlaps(const void *p, size_t size)
{
    size_t k0, k1;
    i32 i, n = g_nwatched;
    for (i = 0; i < n; i++)
        if (watch_part(&g_watched[i], p, size, &k0, &k1)) return true;
    return false;
}

/* A thread's change of a page it counted itself in for is done (`ok`: the page is writable): the last one's leaves it OPEN. */
static void watch_opened(watch_region *r, size_t k, bool ok)
{
    for (;;) {
        const i32 was = r->state[k];
        i32 now;
        if (PAGE_KIND(was) != PAGE_OPENING) return;
        now = was >= 2 * OPENER ? was - OPENER : ok ? PAGE_OPEN : PAGE_SHUT;
        if (mg_atomic_cas(&r->state[k], was, now) == was) return;
    }
}

/* Pages [k0, k1) made writable and written, each run of them one mprotect; those being shut waited for. False: one could not be. */
static bool watch_open(watch_region *r, size_t k0, size_t k1)
{
    size_t k = k0, run;
    int held = 0;
    bool ok = true;
    while (k < k1) {
        i32 was = r->state[k];
        if (was == PAGE_SHUTTING || (was == PAGE_HELD && ++held < 1000)) {
            sched_yield();
            continue;
        }
        if (was != PAGE_SHUT && PAGE_KIND(was) != PAGE_OPENING) {
            if (was == PAGE_HELD) ok = false;
            k++;
            continue;
        }
        for (run = k; k < k1; k++) {
            was = r->state[k];
            if (was != PAGE_SHUT && PAGE_KIND(was) != PAGE_OPENING) break;
            if (mg_atomic_cas(&r->state[k], was, was == PAGE_SHUT ? PAGE_OPENING + OPENER : was + OPENER) != was) break;
        }
        if (k > run) {
            const bool done = mprotect(r->base + run * MG_PAGE, (k - run) * MG_PAGE, PROT_READ | PROT_WRITE) == 0;
            for (; run < k; run++) watch_opened(r, run, done);
            if (!done) ok = false;
        }
    }
    return ok;
}

/* A store at `a` that faulted: into a watched page not written yet, which is written and writable now. */
static bool watch_fault(mg_addr a)
{
    watch_region *r = g_nwatched ? watch_find((const void *)a) : NULL;
    const int had = errno;
    size_t k;
    bool done;
    if (!r) return false;
    k = (size_t)((u8 *)a - r->base) / MG_PAGE;
    done = r->state[k] != PAGE_GONE && watch_open(r, k, k + 1) && r->state[k] != PAGE_GONE;
    errno = had;
    return done;
}

/* What the system is about to write into: a store there would fault and be let through, the system's own fails (EFAULT). */
static void watch_system_write(void *p, size_t size)
{
    size_t k0, k1;
    i32 i, n = g_nwatched;
    for (i = 0; i < n; i++)
        if (watch_part(&g_watched[i], p, size, &k0, &k1)) watch_open(&g_watched[i], k0, k1);
}

/*
 * The system's write into watched memory refused (EFAULT): the collector shut the pages anew between their opening and the
 * write (a read that waited on the disk meanwhile). Opened again, for the caller to ask again, 8 times at most.
 */
static bool watch_again(void *p, size_t size, int *tries)
{
    if (errno != EFAULT || !g_nwatched || !watch_overlaps(p, size) || ++*tries > 8) return false;
    watch_system_write(p, size);
    return true;
}

/*
 * The heap's own changes of pages it does not use meanwhile (given back, had again): held while `size` bytes at `p` change,
 * then all `after`. A page a stopped thread left OPENING is not waited for beyond a while: it is changed as it is.
 */
static void watch_hold(void *p, size_t size)
{
    size_t k, k0, k1;
    i32 i, n = g_nwatched;
    for (i = 0; i < n; i++) {
        watch_region *r = &g_watched[i];
        if (!watch_part(r, p, size, &k0, &k1)) continue;
        for (k = k0; k < k1; k++) {
            int tries = 0;
            while (tries < 1000) {
                const i32 was = r->state[k];
                if (was != PAGE_SHUTTING && PAGE_KIND(was) != PAGE_OPENING && was != PAGE_HELD && mg_atomic_cas(&r->state[k], was, PAGE_HELD) == was) break;
                sched_yield();
                tries++;
            }
        }
    }
}

static void watch_let(void *p, size_t size, i32 after)
{
    size_t k, k0, k1;
    i32 i, n = g_nwatched;
    for (i = 0; i < n; i++)
        if (watch_part(&g_watched[i], p, size, &k0, &k1))
            for (k = k0; k < k1; k++) mg_atomic_xchg(&g_watched[i].state[k], after);
}

static void watch_forget(void *p)
{
    i32 i, n = g_nwatched;
    for (i = 0; i < n; i++)
        if (g_watched[i].base == (u8 *)p) {
            g_watched[i].base = NULL;
            __sync_synchronize();
            mg_atomic_xchg(&g_watched[i].taken, 0);
            return;
        }
}

static bool mem_commit(void *p, size_t size, int prot);

bool mg_mem_commit(void *p, size_t size, int prot)
{
    bool ok;
    if (!g_nwatched || !watch_overlaps(p, size)) return mem_commit(p, size, prot);
    watch_hold(p, size);
    ok = mem_commit(p, size, prot);
    watch_let(p, size, ok ? PAGE_OPEN : PAGE_GONE);
    return ok;
}

static bool mem_commit(void *p, size_t size, int prot)
{
    vm_address_t at = (vm_address_t)p;
    before_writable(p, size, prot);
    if (mprotect(p, size, prot_of(prot)) == 0) return true;
    /*
     * Nothing mapped there at all: iOS's own malloc gives a large block's pages (over 15 KB on a device of less than 1 GB)
     * back to the system whole as it frees it (vm_deallocate), where Windows' heap keeps the range reserved and Android's
     * keeps the pages. Fresh pages are put there only where the whole range is free -- VM_FLAGS_FIXED never takes another's
     * place -- for what the core asks to have committed there: a freed block's page read again (bionic/mg_libc_mem.c,
     * freed_near), zero.
     */
    if (errno != ENOMEM || vm_allocate(mach_task_self(), &at, size, VM_FLAGS_FIXED | VM_MAKE_TAG(CORE_TAG)) != KERN_SUCCESS) return false;
    if (prot_of(prot) != (PROT_READ | PROT_WRITE)) mprotect(p, size, prot_of(prot));
    return true;
}

bool mg_mem_rwx(void) { return true; }

bool mg_mem_protect(void *p, size_t size, int prot)
{
    before_writable(p, size, prot);
    return mprotect(p, size, prot_of(prot)) == 0;
}

bool mg_mem_protect_copies(void *p, size_t size) { return mg_mem_protect(p, size, MG_PROT_RW); }

bool mg_mem_stack_end(void *p, size_t size) { return mprotect(p, size, PROT_NONE) == 0; }

bool mg_mem_decommit(void *p, size_t size)
{
    void *q;
    const bool watched = g_nwatched && watch_overlaps(p, size);
    private_views_cut((u8 *)p, size, false);
    if (watched) watch_hold(p, size);
    q = mm(p, size, PROT_NONE, MAP_PRIVATE | MAP_ANON | MAP_FIXED, -1, 0);
    if (watched) watch_let(p, size, q != MAP_FAILED ? PAGE_GONE : PAGE_OPEN);
    return q != MAP_FAILED;
}

bool mg_mem_protect_committed(void *p, size_t size, int prot) { return mg_mem_protect(p, size, prot); }

i64 mg_mem_committed(const void *p, size_t size)
{
    (void)p;
    (void)size;
    return -1;
}

i64 mg_mem_touched_from(const void *lo, const void *hi)
{
    (void)lo;
    (void)hi;
    return -1;
}

/*
 * Given back as Linux's MADV_DONTNEED gives anonymous memory back, not decommitted as on Windows: fresh pages of the
 * system's in their place, readable and writable, zero when first touched. iOS 6 runs every signal's handler on the
 * thread's own stack, whatever SA_ONSTACK asks (the fault stack below is never used: a probe of its own on the iPad 2,
 * SIGILL and SIGBUS alike), and a thread whose stack pointer is on a page given back -- a goroutine's stack in Go's heap,
 * freed by other code -- faulted with its frame due on that page, which the kernel cannot write: it ended the process with
 * SIGILL at once. No fault says that a page was written into again, so the layer marks none as given back
 * (mg_mem_touch_fills): marked, one written into since was taken for zero still, and giving it back again was skipped.
 */
bool mg_mem_touch_fills(void) { return true; }

size_t mg_mem_discard(void *p, size_t size, void (*fn)(u8 *at, size_t n, void *user), void *user)
{
    void *q;
    if (fn) fn((u8 *)p, size, user);
    q = mm(p, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON | MAP_FIXED, -1, 0);
    return q == p ? size : 0;
}

static void (*g_before_system_write)(void *p, size_t size);
void mg_mem_set_before_system_write(void (*fn)(void *p, size_t size)) { g_before_system_write = fn; }

/*
 * A page's state by Mach (vm_region_recurse_64's short facts, which walk no pages), as Windows' VirtualQuery says it: a page
 * with any access is committed; one with none is committed -- with no access, the app's mprotect -- where its region has an
 * object, which a page touched once gives it, and not committed where it has none: reserved (mg_mem_reserve) or given back
 * (mg_mem_decommit: an anonymous mapping of no access put in its place), as a page no region holds is not -- where iOS's
 * malloc gave a large block's pages back whole. (A page made no-access before it was ever touched is said not committed:
 * Mach does not tell it apart, and nothing is in it.) The core heals pages not committed where it knows the app did not make
 * them so: a block of the heap's read after it was freed -- the core's test "malloc: blocks read after they were freed",
 * which ended the iPad 2's run where this said nothing; mg_mem_commit puts fresh pages where nothing is.
 */
/* (msync says ENOMEM of a page nobody mapped, and does nothing here to one that is.) */
int mg_mem_there(const void *p)
{
    int r;
    do r = msync((void *)((uintptr_t)p & ~(uintptr_t)(sysconf(_SC_PAGESIZE) - 1)), 1, MS_ASYNC); while (r != 0 && errno == EINTR);
    return r == 0 ? 1 : errno == ENOMEM ? 0 : -1;
}
bool mg_mem_page_state(const void *p, bool *committed, int *prot)
{
    vm_address_t at = (vm_address_t)p & ~(vm_address_t)(MG_PAGE - 1);
    const vm_address_t want = at;
    vm_size_t size = 0;
    natural_t depth = 0;
    vm_region_submap_short_info_data_64_t info;
    mach_msg_type_number_t count = VM_REGION_SUBMAP_SHORT_INFO_COUNT_64;
    if (vm_region_recurse_64(mach_task_self(), &at, &size, &depth, (vm_region_recurse_info_t)&info, &count) != KERN_SUCCESS || at > want) {
        *committed = false;
        *prot = -1;
        return true;
    }
    *committed = info.protection != VM_PROT_NONE || info.is_submap || info.share_mode != SM_EMPTY;
    switch (info.protection & (VM_PROT_READ | VM_PROT_WRITE | VM_PROT_EXECUTE)) {
    case VM_PROT_NONE: *prot = MG_PROT_NONE; break;
    case VM_PROT_READ: *prot = MG_PROT_R; break;
    case VM_PROT_READ | VM_PROT_WRITE: *prot = MG_PROT_RW; break;
    case VM_PROT_READ | VM_PROT_EXECUTE: *prot = MG_PROT_RX; break;
    case VM_PROT_READ | VM_PROT_WRITE | VM_PROT_EXECUTE: *prot = MG_PROT_RWX; break;
    default: *prot = -1; break;
    }
    return true;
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
#define BEFORE_SYSTEM_WRITE(p, n) do { if (g_before_system_write && (n)) g_before_system_write((p), (n)); if (g_nwatched && (n)) watch_system_write((p), (n)); } while (0)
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

static int g_npaged;                           /* the pieces of memory behind a file: mg_mem_alloc_paged, below */
static void paged_forget(const void *p);

void mg_mem_release(void *p, size_t size)
{
    private_views_cut((u8 *)p, size, false);
    if (g_nwatched) watch_forget(p);
    if (g_npaged) paged_forget(p);
    place_left(p, size);
}

void mg_icache_flush(void *p, size_t size) { sys_icache_invalidate(p, size); }

void *mg_mem_alloc(size_t size)
{
    void *p = mm(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

/* (Written since it was made, every page, until the watch is first started again.) */
void *mg_mem_alloc_watched(size_t size)
{
    const size_t pages = size / MG_PAGE;
    watch_region *r = NULL;
    size_t k;
    void *p;
    i32 i, n;
    if (!size || size % MG_PAGE) return NULL;
    for (i = 0; i < WATCH_REGIONS && !r; i++)
        if (!g_watched[i].taken && mg_atomic_cas(&g_watched[i].taken, 0, 1) == 0) {
            /* (One with fewer states than are wanted is left to a smaller region: they cannot be freed.) */
            if (!g_watched[i].state || g_watched[i].room >= pages) r = &g_watched[i];
            else mg_atomic_xchg(&g_watched[i].taken, 0);
        }
    if (!r) return NULL;
    if (!r->state) {
        r->state = (volatile i32 *)calloc(pages, sizeof(i32));
        r->room = r->state ? pages : 0;
    }
    p = r->state ? mg_mem_alloc(size) : NULL;
    if (!p) {
        mg_atomic_xchg(&r->taken, 0);
        return NULL;
    }
    for (k = 0; k < pages; k++) r->state[k] = PAGE_OPEN;
    r->size = size;
    __sync_synchronize();
    r->base = (u8 *)p;
    __sync_synchronize();
    i = (i32)(r - g_watched) + 1;
    for (n = g_nwatched; n < i; n = g_nwatched) mg_atomic_cas(&g_nwatched, n, i);
    return p;
}

/* (The space is not walked here: the caller makes it as before, mg_host.h.) */
void *mg_mem_alloc_fit(size_t size, bool watched)
{
    (void)size;
    (void)watched;
    return NULL;
}

/*
 * Memory behind a file (mg_host.h, mg_mem_alloc_paged). iOS writes no anonymous memory out: on an iPad 2 of 512 MB Google
 * Play with Google Play services held 330 MB that could go nowhere, and the kernel ended it. A page of a file's view may be
 * written to the file and taken; the kernel counts such pages with those it can still give.
 *
 * One file for the process, 16 MB larger each time it is full; each piece a view of its own.
 */
#define PAGED_GROW ((u64)16 << 20)
#define PAGED_MOST 256
static pthread_mutex_t g_paged_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_paged_fd = -1;
static bool g_paged_off;
static u64 g_paged_size, g_paged_used;
static struct { u8 *at; size_t size; } g_paged[PAGED_MOST];

void *mg_mem_alloc_paged(size_t size, const char *dir)
{
    void *p = MAP_FAILED;
    int failed = 0;
    if (!size || size % MG_PAGE || !dir || !dir[0]) return NULL;
    pthread_mutex_lock(&g_paged_lock);
    if (g_paged_fd < 0 && !g_paged_off) {
        char path[1100];
        snprintf(path, sizeof(path), "%s/.megler-memory-%d", dir, (int)getpid());
        unlink(path);
        g_paged_fd = open(path, O_RDWR | O_CREAT | O_EXCL, 0600);
        if (g_paged_fd < 0) failed = errno;
        else {
            unlink(path);
            fcntl(g_paged_fd, F_SETFD, FD_CLOEXEC);
        }
    }
    if (g_paged_fd >= 0 && !g_paged_off && g_npaged < PAGED_MOST) {
        if (g_paged_used + size > g_paged_size) {
            const u64 to = g_paged_used + (size > PAGED_GROW ? size : PAGED_GROW);
            if (mg_sys_ftruncate(g_paged_fd, (u32)to, (u32)(to >> 32)) == 0) g_paged_size = to;
            else failed = errno;
        }
        if (g_paged_used + size <= g_paged_size) {
            p = mm(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, g_paged_fd, (i64)g_paged_used);
            if (p == MAP_FAILED) failed = errno;
        }
        if (p != MAP_FAILED) {
            g_paged_used += size;
            g_paged[g_npaged].at = (u8 *)p;
            g_paged[g_npaged++].size = size;
        }
    }
    if (failed && !g_paged_off) {
        mg_warn("host: no more memory behind a file (%s, %u MB of it so far): anonymous memory from here on", strerror(failed), (unsigned)(g_paged_used >> 20));
        g_paged_off = true;
    }
    pthread_mutex_unlock(&g_paged_lock);
    return p == MAP_FAILED ? NULL : p;
}

static void paged_forget(const void *p)
{
    int i;
    pthread_mutex_lock(&g_paged_lock);
    for (i = 0; i < g_npaged && g_paged[i].at != (const u8 *)p; i++) {}
    if (i < g_npaged) g_paged[i] = g_paged[--g_npaged];
    pthread_mutex_unlock(&g_paged_lock);
}

void mg_mem_paged_stats(u64 *bytes, u64 *in_memory)
{
    char in[256];
    int i;
    *bytes = *in_memory = 0;
    pthread_mutex_lock(&g_paged_lock);
    for (i = 0; i < g_npaged; i++) {
        size_t at, k;
        *bytes += g_paged[i].size;
        for (at = 0; at < g_paged[i].size; at += sizeof(in) * MG_PAGE) {
            const size_t part = g_paged[i].size - at < sizeof(in) * MG_PAGE ? g_paged[i].size - at : sizeof(in) * MG_PAGE;
            if (mincore((void *)(g_paged[i].at + at), part, in) != 0) continue;
            for (k = 0; k < part / MG_PAGE; k++)
                if (in[k] & MINCORE_INCORE) *in_memory += MG_PAGE;
        }
    }
    pthread_mutex_unlock(&g_paged_lock);
}

void mg_mem_fit_window(void *lo, void *hi)
{
    (void)lo;
    (void)hi;
}

u32 mg_host_last_error(void) { return (u32)errno; }

/* (Asked by the collector with the app's threads stopped as well: nothing here waits for one.) */
int mg_mem_written_pages(void *p, size_t size, u32 *out, int max, bool reset)
{
    watch_region *r = g_nwatched ? watch_find(p) : NULL;
    size_t k, k0, k1, run;
    int n = 0;
    if (!r || (u8 *)p + size > r->base + r->size) return -1;
    k0 = (size_t)((u8 *)p - r->base) / MG_PAGE;
    k1 = k0 + (size + MG_PAGE - 1) / MG_PAGE;
    for (k = k0; k < k1;) {
        const i32 is = r->state[k];
        if (is == PAGE_SHUT || is == PAGE_GONE || is == PAGE_HELD) {
            k++;
            continue;
        }
        if (!reset || is != PAGE_OPEN) {
            if (n < max) out[n] = (u32)(k - k0);
            n++;
            k++;
            continue;
        }
        /* The watch started again: a run of written pages read-only (where that cannot be, they stay written). */
        for (run = k; k < k1 && mg_atomic_cas(&r->state[k], PAGE_OPEN, PAGE_SHUTTING) == PAGE_OPEN; k++) {
            if (n < max) out[n] = (u32)(k - k0);
            n++;
        }
        if (k > run) {
            const i32 after = mprotect(r->base + run * MG_PAGE, (k - run) * MG_PAGE, PROT_READ) == 0 ? PAGE_SHUT : PAGE_OPEN;
            for (; run < k; run++) mg_atomic_xchg(&r->state[run], after);
        }
    }
    return n > max ? -1 : n;
}

void mg_mem_watch_open(void *p, size_t size)
{
    if (g_nwatched) watch_system_write(p, size);
}

/* (Not known to be had: the written pages are looked at in the collector's second stop alone.) */
bool mg_mem_flush_writes(void) { return false; }

static u64 (*g_limit)(void), (*g_usage)(void);
void mg_mem_set_probe(u64 (*limit)(void), u64 (*usage)(void)) { g_limit = limit; g_usage = usage; }
u64 mg_mem_limit(void) { return g_limit ? g_limit() : 0; }
u64 mg_mem_usage(void) { return g_usage ? g_usage() : mg_sys_resident(); }

/* ------------------------------------------------- emulated thread-locals
 *
 * The core's thread-local variables (MG_THREAD_LOCAL) are compiled with
 * -femulated-tls, iOS 6 having no TLS of its own: each access asks this for
 * the calling thread's copy. compiler-rt's emutls.c does the same; this one
 * is the core's, since iOS 6's libraries do not have it.
 */
typedef struct emutls_control {
    size_t size, align;
    union {
        uintptr_t index;               /* 1-based once given; 0 before */
        void *address;
    } object;
    void *value;                       /* the initial bytes, or NULL for zeros */
} emutls_control;

typedef struct emutls_array {
    size_t n;
    void *data[];
} emutls_array;

static pthread_key_t g_emutls_key;
static pthread_once_t g_emutls_once = PTHREAD_ONCE_INIT;
static pthread_mutex_t g_emutls_lock = PTHREAD_MUTEX_INITIALIZER;
static uintptr_t g_emutls_count;

static void emutls_free(void *p)
{
    emutls_array *a = (emutls_array *)p;
    size_t i;
    if (!a) return;
    for (i = 0; i < a->n; i++)
        if (a->data[i]) free(((void **)a->data[i])[-1]);
    free(a);
}

static void emutls_init(void) { pthread_key_create(&g_emutls_key, emutls_free); }

void *__emutls_get_address(emutls_control *c);
void *__emutls_get_address(emutls_control *c)
{
    uintptr_t index = __atomic_load_n(&c->object.index, __ATOMIC_ACQUIRE);
    emutls_array *a;
    if (!index) {
        pthread_once(&g_emutls_once, emutls_init);
        pthread_mutex_lock(&g_emutls_lock);
        index = c->object.index;
        if (!index) {
            index = ++g_emutls_count;
            __atomic_store_n(&c->object.index, index, __ATOMIC_RELEASE);
        }
        pthread_mutex_unlock(&g_emutls_lock);
    }
    a = (emutls_array *)pthread_getspecific(g_emutls_key);
    if (!a || a->n < index) {
        size_t n = index + 16, old = a ? a->n : 0;
        emutls_array *b = (emutls_array *)realloc(a, sizeof(*b) + n * sizeof(void *));
        if (!b) abort();
        memset(b->data + old, 0, (n - old) * sizeof(void *));
        b->n = n;
        a = b;
        pthread_setspecific(g_emutls_key, a);
    }
    if (!a->data[index - 1]) {
        /* Aligned as asked, with the block malloc gave just before it so that it can be freed. */
        size_t align = c->align < sizeof(void *) ? sizeof(void *) : c->align;
        u8 *raw = (u8 *)malloc(c->size + align + sizeof(void *));
        u8 *at;
        if (!raw) abort();
        at = (u8 *)MG_ALIGN_UP((uintptr_t)raw + sizeof(void *), align);
        ((void **)at)[-1] = raw;
        if (c->value) memcpy(at, c->value, c->size);
        else memset(at, 0, c->size);
        a->data[index - 1] = at;
    }
    return a->data[index - 1];
}

/*
 * The kernel's own count (mg_sys_available), or a test's probe. Until 0.1.0.120 it was not known here, and the collector
 * went by the limit the shell guesses, half of the machine's memory: Play Store with Google Play services uses more on an
 * iPad 2, 254 MB of 251, and had the least budget, 8 MB, and a collection every 3 to 6 seconds as it scrolled.
 */
static u64 (*g_available_probe)(void);
void mg_mem_set_available_probe(u64 (*available)(void)) { g_available_probe = available; }
u64 mg_mem_available(void) { return g_available_probe ? g_available_probe() : mg_sys_available(); }
/* (Not beside a test's probe, whose machine is another one.) */
u64 mg_mem_physical(void) { return g_available_probe ? 0 : mg_sys_physical_memory(); }
static u64 (*g_room_probe)(void);
void mg_mem_set_room_probe(u64 (*room)(void)) { g_room_probe = room; }
u64 mg_mem_room(void) { return g_room_probe ? g_room_probe() : ~(u64)0; }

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
    mach_port_t port;
    volatile int level;                 /* mg_thread_set_priority's, as last asked */
    mg_thread_fn fn;
    void *arg;
    /*
     * Stopped for the collector (mg_thread_suspend): its registers as the signal found them, whether it may go on, and
     * whether its handler is in its wait (1 from the registers' saving until it leaves the wait).
     */
    mg_thread_regs regs;
    volatile i32 go_on, stopped;
    /*
     * For the processor's profile (mg_thread_each): its name, its place in the list of the threads mg_thread_start started,
     * how deep it is in the layer's waits now (written by the thread alone), and the profile's word.
     */
    char name[24];
    mg_thread *list_prev, *list_next;
    bool listed;
    volatile i32 waits;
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
};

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
        waiter_->wait_caller = MG_HOST_CALLER();                                \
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

static bool prio_apply(mach_port_t port, int level);

static void thread_body(void *p)
{
    mg_thread *t = (mg_thread *)p;
    t_current = t;
    t->port = pthread_mach_thread_np(pthread_self());
    __sync_synchronize();
    if (t->level) prio_apply(t->port, t->level);
    if (t->name[0]) pthread_setname_np(t->name);
    list_join(t);
    t->fn(t->arg);
    if (g_end_hook) g_end_hook();
    list_leave(t);
    while (mg_atomic_cas(&t->users, 0, 0) != 0) sched_yield();
}

/* (iOS starts a thread on a stack it aligned its own way: the core's code begins on one aligned to 8.) */
static void *thread_main(void *p)
{
    mg_call_aligned((void *)thread_body, p);
    return NULL;
}

void mg_thread_runs_app_code(void) { }
/*
 * A thread's level as Mach's precedence over the app's others (THREAD_PRECEDENCE_POLICY), added to the 31 an app in front runs
 * at; UIKit's main thread is at 47, which none here goes above. Mach's time sharing lowers a thread as it uses the processor,
 * so that one above the others does not keep them from it for good, nor a lock's holder. Nothing was set here before, and Play
 * Store's main thread shared the iPad 2's two cores evenly with the hundred threads and more of Google Play services, which
 * ask for Android's background priority: it had a third to a half of a core with work for all of one.
 */
static volatile i32 g_prio_off;

static bool prio_apply(mach_port_t port, int level)
{
    static const signed char above[] = { -8, -4, 0, 6, 10, 15 };       /* -2 (lowest) to 3 (time-critical) */
    thread_precedence_policy_data_t policy;
    if (port == MACH_PORT_NULL || g_prio_off) return false;
    policy.importance = above[(level < -2 ? -2 : level > 3 ? 3 : level) + 2];
    return thread_policy_set(port, THREAD_PRECEDENCE_POLICY, (thread_policy_t)&policy, THREAD_PRECEDENCE_POLICY_COUNT) == KERN_SUCCESS;
}

bool mg_thread_set_priority(mg_thread *t, int level)
{
    mg_thread *of = t ? t : t_current;
    if (of) of->level = level;
    /* (One started a moment ago that has not run yet has no port: it takes its level as it begins, thread_body.) */
    if (t && t != t_current && t->port == MACH_PORT_NULL) return !g_prio_off;
    return prio_apply(t && t != t_current ? t->port : pthread_mach_thread_np(pthread_self()), level);
}
void mg_thread_watch_starved(u64 after_ns) { (void)after_ns; }
void mg_thread_set_app(mg_thread *t) { (void)t; }
void mg_thread_priorities_off(void) { mg_atomic_xchg(&g_prio_off, 1); }
void mg_thread_budgets(int normal_ms, int background_ms, int above_ms, int period_ms) { (void)normal_ms; (void)background_ms; (void)above_ms; (void)period_ms; }
void mg_thread_budgets_apply(void) { }
void mg_thread_base_here(void) { }
void mg_thread_base_behind(void) { }
void mg_thread_told(mg_thread *t, const char *name) { (void)t; (void)name; }
int mg_thread_lift_begin(void) { return -1; }
void mg_thread_lift_end(int was) { (void)was; }
int mg_thread_priority(mg_thread *t, u32 *lifts)
{
    const mg_thread *of = t ? t : t_current;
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

static u64 tv_ns(time_value_t t) { return (u64)t.seconds * 1000000000ull + (u64)t.microseconds * 1000ull; }

u64 mg_thread_cpu_ns(mg_thread *t)
{
    thread_basic_info_data_t info;
    mach_msg_type_number_t count = THREAD_BASIC_INFO_COUNT;
    mach_port_t port = t ? t->port : pthread_mach_thread_np(pthread_self());
    if (!port || thread_info(port, THREAD_BASIC_INFO, (thread_info_t)&info, &count) != KERN_SUCCESS) return 0;
    return tv_ns(info.user_time) + tv_ns(info.system_time);
}

u64 mg_process_cpu_ns(void)
{
    struct rusage ru;
    if (getrusage(RUSAGE_SELF, &ru) != 0) return 0;
    return ((u64)ru.ru_utime.tv_sec + (u64)ru.ru_stime.tv_sec) * 1000000000ull
           + ((u64)ru.ru_utime.tv_usec + (u64)ru.ru_stime.tv_usec) * 1000ull;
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
        t_current->port = pthread_mach_thread_np(pthread_self());
    }
    return t_current;
}

/*
 * Interrupting a thread in guest code: a signal of the host's own, whose handler looks at where the thread was. iOS has
 * no real-time signals; SIGUSR2 is free, since Android code never reaches a host signal handler of its own (bionic's
 * sigaction is the layer's).
 */
#define INTERRUPT_SIGNAL SIGUSR2
static void (*g_interrupt_fn)(void);
static bool (*g_interrupt_in_guest)(mg_addr pc);
static volatile i32 g_interrupts_asked, g_interrupts_done;
/* The patcher's word for a register (mg_guest_scratch_where, below with the guest thread pointer), which on_interrupt keeps. */
static MG_THREAD_LOCAL mg_addr g_guest_scratch;

void mg_thread_interrupt_report(char *out, size_t size)
{
    snprintf(out, size, "%d asked for, %d found the thread in guest code", (int)g_interrupts_asked, (int)g_interrupts_done);
}

typedef struct sig_args {
    int sig;
    siginfo_t *si;
    void *ctx;
} sig_args;

/* The context the calling thread's interruption interrupted, while the function it was sent to runs (mg_thread_interrupted_regs). */
static MG_THREAD_LOCAL ucontext_t *t_interrupted_ctx;

static void interrupt_body(void *p)
{
    sig_args *a = (sig_args *)p;
    ucontext_t *uc = (ucontext_t *)a->ctx;
    if (g_interrupt_fn && g_interrupt_in_guest && g_interrupt_in_guest((mg_addr)(uc->uc_mcontext->__ss.__pc & ~1u))) {
        /* (The patcher's word for a register: the thread may have been in the middle of a piece of island that keeps one
           there, and what runs here may use the word too.) */
        mg_addr scratch = g_guest_scratch;
        ucontext_t *was = t_interrupted_ctx;
        mg_atomic_add(&g_interrupts_done, 1);
        t_interrupted_ctx = uc;
        g_interrupt_fn();
        t_interrupted_ctx = was;
        g_guest_scratch = scratch;
    }
}

bool mg_thread_interrupted_regs(mg_addr *regs, u32 *flags)
{
    const ucontext_t *uc = t_interrupted_ctx;
    int i;
    if (!uc || !uc->uc_mcontext) return false;
    for (i = 0; i < 13; i++) regs[i] = (mg_addr)uc->uc_mcontext->__ss.__r[i];
    regs[13] = (mg_addr)uc->uc_mcontext->__ss.__sp;
    regs[14] = (mg_addr)uc->uc_mcontext->__ss.__lr;
    regs[15] = (mg_addr)uc->uc_mcontext->__ss.__pc;
    *flags = (u32)uc->uc_mcontext->__ss.__cpsr;
    if (*flags & 0x20u) regs[15] |= 1u;
    return true;
}

/* (Into the context of the host's own signal, which its sigreturn takes back.) */
bool mg_thread_interrupted_set(const mg_addr *regs, u32 flags)
{
    ucontext_t *uc = t_interrupted_ctx;
    int i;
    if (!uc || !uc->uc_mcontext) return false;
    for (i = 0; i < 13; i++) uc->uc_mcontext->__ss.__r[i] = (__uint32_t)regs[i];
    uc->uc_mcontext->__ss.__sp = (__uint32_t)regs[13];
    uc->uc_mcontext->__ss.__lr = (__uint32_t)regs[14];
    uc->uc_mcontext->__ss.__pc = (__uint32_t)(regs[15] & ~(mg_addr)1);
    uc->uc_mcontext->__ss.__cpsr = (__uint32_t)flags;
    return true;
}

static void on_interrupt(int sig, siginfo_t *si, void *ctx)
{
    int saved = errno;
    sig_args a = { sig, si, ctx };
    mg_call_signal((void *)interrupt_body, &a);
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

static void regs_of(const arm_thread_state_t *st, mg_thread_regs *out)
{
    int i;
    memset(out, 0, sizeof(*out));
    out->sp = st->__sp;
    out->pc = st->__pc;
    out->flags = st->__cpsr;
    for (i = 0; i < 13; i++) out->r[i] = st->__r[i];
    out->r[13] = st->__lr;
    out->n = 14;
}

/* Stopping a thread for the collector: Mach stops it where it is and says its registers, no signal needed. */
static bool stop_and_read(mach_port_t port, mg_thread_regs *out)
{
    arm_thread_state_t st;
    mach_msg_type_number_t count = ARM_THREAD_STATE_COUNT;
    if (thread_suspend(port) != KERN_SUCCESS) return false;
    if (thread_get_state(port, ARM_THREAD_STATE, (thread_state_t)&st, &count) != KERN_SUCCESS) {
        thread_resume(port);
        return false;
    }
    regs_of(&st, out);
    return true;
}

bool mg_thread_there(mg_thread *t) { return t != NULL; }

bool mg_thread_suspend(mg_thread *t, mg_thread_regs *out)
{
    memset(out, 0, sizeof(*out));
    if (!t || pthread_equal(t->t, pthread_self())) return false;
    u64 from = mg_time_monotonic_ns();
    if (!t->port) t->port = pthread_mach_thread_np(t->t);
    if (!stop_and_read(t->port, out)) return false;
    out->kernel = -1;
    t->stop_from = from;
    mg_atomic_add(&t->stops, 1);
    return true;
}

void mg_thread_resume(mg_thread *t)
{
    if (!t || !t->port) return;
    if (t->stop_from) t->stopped_ns += mg_time_monotonic_ns() - t->stop_from;
    thread_resume(t->port);
}

void mg_thread_suspend_report(char *out, size_t size) { snprintf(out, size, "registers as Mach's thread_get_state gave them"); }

/* (x18 is nobody's here: mg_host.h.) */
void mg_thread_set_x18_report(void (*fn)(mg_addr pc, mg_addr x18, mg_addr teb, u32 thread, u32 stops)) { (void)fn; }

/* No hardware breakpoints here: see mg_host.h. */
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

bool mg_thread_interrupt(mg_thread *t)
{
    if (!t || !g_interrupt_fn) return false;
    mg_atomic_add(&g_interrupts_asked, 1);
    return pthread_kill(t->t, INTERRUPT_SIGNAL) == 0;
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

    t->fn = fn;
    t->arg = arg;
    if (name) mg_strlcpy(t->name, name, sizeof(t->name));
    pthread_attr_init(&a);
    /* iOS gives a new thread 512 KB; Android code expects about a megabyte. */
    if (!stack_size) stack_size = 1024 * 1024;
    pthread_attr_setstacksize(&a, MG_ALIGN_UP(stack_size < 65536 ? 65536 : stack_size, MG_PAGE));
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

u32 mg_thread_self_id(void) { return (u32)pthread_mach_thread_np(pthread_self()); }
u32 mg_thread_id(const mg_thread *t) { return t ? (u32)t->port : 0; }

int mg_thread_snapshot_id(u32 id, mg_thread_regs *regs, mg_addr *words, int max_words)
{
    vm_size_t got = 0;
    memset(regs, 0, sizeof(*regs));
    if (!id || id == mg_thread_self_id() || !stop_and_read((mach_port_t)id, regs)) return -1;
    /* Read through the kernel: a word past the stack's end is refused, not a fault. */
    if (max_words > 0 && vm_read_overwrite(mach_task_self(), (vm_address_t)regs->sp, (vm_size_t)max_words * 4, (vm_address_t)words, &got) != KERN_SUCCESS) {
        int n;
        got = 0;
        for (n = 0; n < max_words; n++) {
            vm_size_t one = 0;
            if (vm_read_overwrite(mach_task_self(), (vm_address_t)(regs->sp + 4u * (u32)n), 4, (vm_address_t)&words[n], &one) != KERN_SUCCESS) break;
            got += one;
        }
    }
    thread_resume((mach_port_t)id);
    return (int)(got / 4);
}

void mg_thread_yield(void) { sched_yield(); }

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

/* iOS keeps the processor's number in the low two bits of TPIDRURO (the TSD base is the rest: the guest thread pointer). */
int mg_cpu_current(void)
{
    uintptr_t v;
    __asm__ volatile("mrc p15, 0, %0, c13, c0, 3" : "=r"(v));
    return (int)(v & 3);
}

int mg_cpu_count(void)
{
    long n = sysconf(_SC_NPROCESSORS_ONLN);
    return n > 0 ? (int)n : 1;
}

/*
 * Divide instructions (sdiv, udiv): an armv7s processor's (Apple's A6 and A6X), not an armv7 one's (Cortex-A8, A9: the A4,
 * the A5). hw.cpusubtype says which.
 */
bool mg_cpu_arm_divide(void)
{
    static int known = -1;
    if (known < 0) {
        int sub = 0;
        size_t len = sizeof(sub);
        known = sysctlbyname("hw.cpusubtype", &sub, &len, NULL, 0) == 0 && sub == 11 /* CPU_SUBTYPE_ARM_V7S */ ? 1 : 0;
    }
    return known == 1;
}
u32 mg_cpu_arm_id(void) { return 0; }

/* (First-fit: mg_host.h, MG_MUTEX_INIT.) */
void mg_lock_init(mg_lock *l)
{
    static const pthread_mutex_t fresh = MG_MUTEX_INIT;
    l->m = fresh;
}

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
/* (iOS has no pthread_mutex_timedlock.) */
bool mg_lock_acquire_by(mg_lock *l, u64 deadline)
{
    while (!mg_lock_try(l)) {
        if (mg_time_monotonic_ns() >= deadline) return false;
        mg_sleep_ns(50000ull);
    }
    return true;
}
void mg_lock_release(mg_lock *l) { pthread_mutex_unlock(&l->m); }

/* iOS has no monotonic clock for conditions (pthread_condattr_setclock); it has relative waits, which need none. */
void mg_cond_init(mg_cond *c)
{
    pthread_cond_init(&c->c, NULL);
    c->monotonic = true;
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
    struct timespec ts;
    int r;
    WAIT_BEGIN_ON(MG_WAIT_COND, l->name, c, NULL);
    ts.tv_sec = (time_t)(ns / 1000000000ull);
    ts.tv_nsec = (long)(ns % 1000000000ull);
    r = pthread_cond_timedwait_relative_np(&c->c, &l->m, &ts);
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
 * Waiting on a word: iOS before 10 has no futex (__ulock_wait came with iOS 10). The words waited on share 256 buckets, each a
 * mutex and a list of its waiters in the order they came, every waiter with a condition of its own. A waiter checks the word
 * under its bucket's mutex and sleeps on its condition, which releases the mutex atomically; a waker takes the same mutex and
 * wakes the first waiter on that word, or all on it. Nothing is missed: the word is changed before the wake, and either the
 * waiter saw the change or it was on the list when the wake came.
 *
 * A bucket had one condition, and a wake woke whoever waited in it, for whichever word: spurious wakes, which a futex's user
 * allows for. ART's users answer them with wakes of their own -- a mutex taken and let go of again, its next waiter woken -- and
 * Reddit's 70 threads under ART woke one another 20,000 to 32,000 times a second on an iPad 2, for good: half of its two
 * cores, and the thread that held what the main thread waited for among them.
 */
#define FUTEX_BUCKETS 256
typedef struct futex_waiter {
    volatile i32 *addr;                /* NULL once it was woken: off the list */
    struct futex_waiter *next, *prev;
    pthread_cond_t c;
    bool made, busy;                   /* its condition is made; its thread is in mg_futex_wait with it */
} futex_waiter;
static struct futex_bucket {
    pthread_mutex_t m;
    futex_waiter *first, *last;
} g_futex[FUTEX_BUCKETS] = { [0 ... FUTEX_BUCKETS - 1] = { MG_MUTEX_INIT, NULL, NULL } };

/* (The thread's own: a thread waits on one word at a time, but for a signal's handler that waits meanwhile, which has one on its stack.) */
static MG_THREAD_LOCAL futex_waiter t_futex;

static struct futex_bucket *bucket_of(volatile i32 *addr) { return &g_futex[(((uintptr_t)addr >> 2) * 2654435761u) >> 24]; }

static void futex_off(struct futex_bucket *b, futex_waiter *w)
{
    if (w->prev) w->prev->next = w->next;
    else b->first = w->next;
    if (w->next) w->next->prev = w->prev;
    else b->last = w->prev;
    w->next = w->prev = NULL;
    w->addr = NULL;
}

bool mg_futex_wait(volatile i32 *addr, i32 expect, u64 timeout_ns)
{
    struct futex_bucket *b = bucket_of(addr);
    futex_waiter inner, *w = &t_futex;
    bool in_time = true;
    if (w->busy) {
        memset(&inner, 0, sizeof(inner));
        w = &inner;
    }
    w->busy = true;
    if (!w->made) {
        pthread_cond_init(&w->c, NULL);
        w->made = true;
    }
    WAIT_BEGIN_ON(MG_WAIT_FUTEX, NULL, (const void *)addr, NULL);
    pthread_mutex_lock(&b->m);
    if (*addr == expect) {
        int r;
        w->addr = addr;
        w->next = NULL;
        w->prev = b->last;
        if (b->last) b->last->next = w;
        else b->first = w;
        b->last = w;
        if (timeout_ns) {
            struct timespec ts;
            ts.tv_sec = (time_t)(timeout_ns / 1000000000ull);
            ts.tv_nsec = (long)(timeout_ns % 1000000000ull);
            r = pthread_cond_timedwait_relative_np(&w->c, &b->m, &ts);
        } else {
            r = pthread_cond_wait(&w->c, &b->m);
        }
        /* (On the list still: nobody woke it. Its time is up, or the condition came back by itself, which a futex may too.) */
        if (w->addr) {
            futex_off(b, w);
            in_time = r != ETIMEDOUT;
        }
    }
    pthread_mutex_unlock(&b->m);
    WAIT_END();
    w->busy = false;
    if (w == &inner) pthread_cond_destroy(&inner.c);
    return in_time;
}

void mg_futex_wake(volatile i32 *addr, bool all)
{
    struct futex_bucket *b = bucket_of(addr);
    futex_waiter *w, *next;
    pthread_mutex_lock(&b->m);
    for (w = b->first; w; w = next) {
        next = w->next;
        if (w->addr != addr) continue;
        futex_off(b, w);
        pthread_cond_signal(&w->c);
        if (!all) break;
    }
    pthread_mutex_unlock(&b->m);
}

/*
 * A stack for the thread's faults, of their own (sigaltstack), which the fault handler is taken on (SA_ONSTACK,
 * mg_fault_set_handler). On the thread's own stack the kernel lays the handler's frame below the stack pointer: a fault
 * at the first touch of a page of that stack which is not there -- a goroutine's stack is a piece of Go's heap, whose free
 * pages Go's runtime gives back with madvise (bionic/mg_libc_mem.c) -- has the frame due on that same page, which the
 * kernel cannot write, and the process ended at once, with no word of the core's (exit 139: a Go library's 1000
 * goroutines with 64 KB frames, in 3 of 10 runs). Its lowest page is a guard; it goes with the thread (the key's
 * destructor), or stays with the first one.
 *
 * iOS 6 never takes a handler there (SA_ONSTACK is ignored, mg_mem_discard), so it is asked once, with a signal of the
 * asking thread's own, and where the handler ran on the thread's stack all the same no thread is given one: 132 KB of
 * addresses each that nothing ever used, 14 MB of them for the 108 threads of Google's sign-in on the iPad 2, which ran
 * out of addresses.
 */
enum { FAULT_STACK = 128 * 1024, FAULT_STACK_GUARD = 4096 };

static volatile mg_addr g_alt_ran_at;
static void alt_stack_probe(int sig) { (void)sig; g_alt_ran_at = (mg_addr)__builtin_frame_address(0); }

static bool alt_stack_honoured(void)
{
    static volatile i32 known;          /* 0: not asked yet; 1: honoured, 2: ignored */
    if (!known) {
        struct sigaction sa, sa_was;
        stack_t ss, ss_was;
        sigset_t set, was;
        bool on = true;
        u8 *mem = (u8 *)malloc(65536);
        memset(&ss, 0, sizeof(ss));
        ss.ss_sp = mem;
        ss.ss_size = 65536;
        memset(&sa, 0, sizeof(sa));
        sa.sa_handler = alt_stack_probe;
        sa.sa_flags = SA_ONSTACK;
        sigemptyset(&set);
        sigaddset(&set, SIGURG);
        g_alt_ran_at = 0;
        if (mem && sigaltstack(&ss, &ss_was) == 0) {
            if (sigaction(SIGURG, &sa, &sa_was) == 0) {
                pthread_sigmask(SIG_UNBLOCK, &set, &was);
                pthread_kill(pthread_self(), SIGURG);
                pthread_sigmask(SIG_SETMASK, &was, NULL);
                sigaction(SIGURG, &sa_was, NULL);
                if (g_alt_ran_at) on = g_alt_ran_at - (mg_addr)mem < 65536;
            }
            if (!(ss_was.ss_flags & SS_DISABLE) && !ss_was.ss_sp) ss_was.ss_flags = SS_DISABLE;
            sigaltstack(&ss_was, NULL);
        }
        free(mem);
        known = on ? 1 : 2;
        mg_info("host: iOS %s a signal's handler on a stack of its own: %s", on ? "takes" : "does not take",
                on ? "each thread has one for its faults" : "no thread is given one");
    }
    return known == 1;
}

static pthread_key_t g_fault_stack_key;
static pthread_once_t g_fault_stack_once = PTHREAD_ONCE_INIT;
static MG_THREAD_LOCAL bool t_fault_stack;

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
    if (!alt_stack_honoured()) return;
    pthread_once(&g_fault_stack_once, fault_stack_key);
    base = (u8 *)mm(NULL, FAULT_STACK_GUARD + FAULT_STACK, PROT_NONE, MAP_PRIVATE | MAP_ANON, -1, 0);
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

/* A thread's stack is all there from the start here (and the first thread's grows wherever it is touched); its faults get a stack of their own. */
void mg_thread_whole_stack(void) { fault_stack_take(); }
/* (Linux and Darwin commit a stack's pages as they are touched: nothing to lay out.) */
void mg_thread_stack_lazy(size_t top) { (void)top; }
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

/* No stack of the core's is told here (mg_host.h): a thread runs on its own. */
bool mg_thread_stack_can_tell(void) { return false; }
void mg_thread_stack_tell(void *lo, void *limit, void *hi, mg_stack_told *was)
{
    (void)lo;
    (void)limit;
    (void)hi;
    if (was) was->lo = was->limit = was->hi = NULL;
}
void mg_thread_stack_untell(const mg_stack_told *was) { (void)was; }

void mg_thread_stack_bounds(void **lo, void **hi)
{
    /* pthread_get_stackaddr_np says the top: stacks grow down. */
    u8 *top = (u8 *)pthread_get_stackaddr_np(pthread_self());
    size_t size = pthread_get_stacksize_np(pthread_self());
    *hi = top;
    *lo = top - size;
}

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

/* ------------------------------------------------- the guest thread pointer
 *
 * On iOS TPIDRURO holds the thread's TSD base -- the array pthread_getspecific
 * reads -- with the processor's number in its low two bits. So the guest
 * thread pointer is kept in a pthread key of its own, and the code that stands
 * for a guest's `mrc p15, 0, rX, c13, c0, 3` (arm/mg_patch.c) reads the
 * register, clears those two bits and loads the key's word. The same offset is
 * what the entry stubs (mg_ios_asm.S) find the guest thread pointer by.
 */
extern u32 mg_thunk_tsd_off, mg_thunk_tp_reg;
static pthread_key_t g_tp_key;
static volatile i32 g_tp_state;        /* 0 not yet, 1 ready, -1 refused */
static u32 g_tp_opc2 = 3;

/* A word read through the kernel, so that an address that is not mapped gives 0 rather than a fault. */
static uintptr_t word_at(const void *p)
{
    uintptr_t v = 0;
    vm_size_t got = 0;
    if (vm_read_overwrite(mach_task_self(), (vm_address_t)p, sizeof(v), (vm_address_t)&v, &got) != KERN_SUCCESS || got != sizeof(v)) return 0;
    return v;
}

/* The TSD base as one of the two user thread registers holds it: opc2 3 is TPIDRURO, 2 TPIDRURW. */
static void **tsd_base(u32 opc2)
{
    uintptr_t v;
    if (opc2 == 2) __asm__ volatile("mrc p15, 0, %0, c13, c0, 2" : "=r"(v));
    else __asm__ volatile("mrc p15, 0, %0, c13, c0, 3" : "=r"(v));
    return (void **)(v & ~(uintptr_t)3);
}

static bool tp_ready(void)
{
    if (g_tp_state) return g_tp_state > 0;
    if (pthread_key_create(&g_tp_key, NULL) != 0) {
        g_tp_state = -1;
        return false;
    }
    {
        /*
         * The key's word must be where pthread_getspecific finds it: checked, not assumed. TPIDRURO is where every iOS this
         * was written against keeps the TSD base; TPIDRURW is tried too, in case one does not. Neither: the guest's thread
         * pointer reads are not redirected, and the entry stubs pass every call on as it is (mg_thunk_tsd_off stays 0).
         */
        static int probe;
        void **ro = tsd_base(3), **rw = tsd_base(2);
        bool fits = (u32)g_tp_key * sizeof(void *) < 4096;
        pthread_setspecific(g_tp_key, &probe);
        if (fits && ro && word_at(&ro[g_tp_key]) == (uintptr_t)&probe) g_tp_opc2 = 3;
        else if (fits && rw && word_at(&rw[g_tp_key]) == (uintptr_t)&probe) g_tp_opc2 = 2;
        else fits = false;
        pthread_setspecific(g_tp_key, NULL);
        if (!fits) {
            mg_err("host: the guest thread pointer's slot (key %u) is at neither register's TSD base + %u (TPIDRURO %p, TPIDRURW %p): its reads cannot be redirected",
                   (unsigned)g_tp_key, (unsigned)g_tp_key * 4u, (void *)ro, (void *)rw);
            g_tp_state = -1;
            return false;
        }
        mg_info("host: the guest thread pointer is pthread key %u, read through %s + 0x%x", (unsigned)g_tp_key, g_tp_opc2 == 3 ? "TPIDRURO" : "TPIDRURW",
                (unsigned)g_tp_key * 4u);
    }
    mg_thunk_tp_reg = g_tp_opc2;
    __sync_synchronize();
    mg_thunk_tsd_off = (u32)g_tp_key * (u32)sizeof(void *);
    __sync_synchronize();
    g_tp_state = 1;
    return true;
}

void mg_guest_tp_set(void *tp)
{
    if (tp_ready()) pthread_setspecific(g_tp_key, tp);
}

void *mg_guest_tp_get(void) { return tp_ready() ? pthread_getspecific(g_tp_key) : NULL; }

bool mg_guest_tp_where(u32 *opc2, u32 *offset)
{
    if (!tp_ready()) return false;
    *opc2 = g_tp_opc2;
    *offset = (u32)g_tp_key * (u32)sizeof(void *);
    return true;
}

/* ------------------------------------------------ entries for guest code */

extern void *mg_thunk_table[];
extern const u8 mg_thunk_stubs[], mg_thunk_stubs_end[];
#define THUNKS 8192u
#define THUNK_HASH 16384u

static mg_lock g_thunk_lock = MG_LOCK_INIT;
static u32 g_nthunks;
static struct { void *fn; u32 index; } g_thunk_hash[THUNK_HASH];

/*
 * The sections asked about so far, of the program itself and of iOS's shared libraries, which stay where they are: dladdr goes over
 * all the names of an image to find the nearest, 2 ms for one of the program's on the iPad 2, and the core asks about each of its
 * 2600 functions as it starts (5 s of every app's start, 0.1.0.0-140).
 */
#define SHARED_CACHE_AT 0x30000000u
static struct { uintptr_t lo, hi; bool code; } g_sections[64];
static volatile i32 g_nsections;

static int known_section(uintptr_t at)
{
    int i, n = g_nsections;
    __sync_synchronize();
    for (i = 0; i < n; i++)
        if (at >= g_sections[i].lo && at < g_sections[i].hi) return g_sections[i].code ? 1 : 0;
    return -1;
}

static void section_known(uintptr_t lo, uintptr_t hi, bool code)
{
    static mg_lock lock = MG_LOCK_INIT;
    mg_lock_acquire(&lock);
    if (known_section(lo) < 0 && g_nsections < (i32)MG_COUNT(g_sections)) {
        g_sections[g_nsections].lo = lo;
        g_sections[g_nsections].hi = hi;
        g_sections[g_nsections].code = code;
        __sync_synchronize();
        g_nsections++;
    }
    mg_lock_release(&lock);
}

/* Whether an address is in the code (a __text section) of a Mach-O image: a function of the program's or of iOS's. */
static bool is_host_code(const void *p)
{
    Dl_info info;
    const struct mach_header *h;
    const struct load_command *lc;
    uintptr_t at = (uintptr_t)p & ~(uintptr_t)1, slide = 0;
    u32 i, j;
    int known;
    bool have_slide = false;
    if ((known = known_section(at)) >= 0) return known != 0;
    if (!dladdr((const void *)at, &info) || !info.dli_fbase) return false;
    h = (const struct mach_header *)info.dli_fbase;
    if (h->magic != MH_MAGIC) return false;
    lc = (const struct load_command *)(h + 1);
    for (i = 0; i < h->ncmds; i++, lc = (const struct load_command *)((const u8 *)lc + lc->cmdsize)) {
        const struct segment_command *seg;
        const struct section *sect;
        if (lc->cmd != LC_SEGMENT) continue;
        seg = (const struct segment_command *)lc;
        if (!strcmp(seg->segname, "__TEXT")) {
            slide = (uintptr_t)h - seg->vmaddr;
            have_slide = true;
        }
        if (!have_slide) continue;
        sect = (const struct section *)(seg + 1);
        for (j = 0; j < seg->nsects; j++, sect++) {
            uintptr_t lo = sect->addr + slide;
            if (at < lo || at >= lo + sect->size) continue;
            known = !strcmp(sect->sectname, "__text") && !strcmp(sect->segname, "__TEXT");
            if (h == (const struct mach_header *)_dyld_get_image_header(0) || lo >= SHARED_CACHE_AT) section_known(lo, lo + sect->size, known != 0);
            return known != 0;
        }
    }
    return false;
}

static void *entry_of(void *fn);

void *mg_host_entry(void *fn)
{
    if (!fn || !is_host_code(fn)) return fn;
    return entry_of(fn);
}

void *mg_host_entry_made(void *fn) { return fn ? entry_of(fn) : fn; }

static void *entry_of(void *fn)
{
    u32 slot, index;
    /* One of the stubs already: as it is. */
    if ((const u8 *)((uintptr_t)fn & ~(uintptr_t)1) >= mg_thunk_stubs && (const u8 *)((uintptr_t)fn & ~(uintptr_t)1) < mg_thunk_stubs_end) return fn;
    mg_lock_acquire(&g_thunk_lock);
    slot = (u32)(((uintptr_t)fn >> 1) * 2654435761u) & (THUNK_HASH - 1);
    while (g_thunk_hash[slot].fn && g_thunk_hash[slot].fn != fn) slot = (slot + 1) & (THUNK_HASH - 1);
    if (g_thunk_hash[slot].fn) {
        index = g_thunk_hash[slot].index;
    } else {
        if (g_nthunks >= THUNKS) {
            mg_lock_release(&g_thunk_lock);
            mg_note_once("host: all %u entries for guest code are taken: a host function is given as it is, and Android code that keeps r9 across a call to it may break", THUNKS);
            return fn;
        }
        index = g_nthunks++;
        mg_thunk_table[index] = fn;
        __sync_synchronize();
        g_thunk_hash[slot].fn = fn;
        g_thunk_hash[slot].index = index;
    }
    mg_lock_release(&g_thunk_lock);
    return (void *)((uintptr_t)(mg_thunk_stubs + 8u * index) | 1u);
}

/* The host function an entry stands for, or the address itself. */
void *mg_host_entry_target(void *entry)
{
    uintptr_t at = (uintptr_t)entry & ~(uintptr_t)1;
    if ((const u8 *)at < mg_thunk_stubs || (const u8 *)at >= mg_thunk_stubs_end) return entry;
    return mg_thunk_table[((const u8 *)at - mg_thunk_stubs) / 8u];
}

u32 mg_host_entries_used(void) { return g_nthunks; }

/* (The pairs mg_thunk_common keeps: r9 and the guest's lr, the last pushed just below where the word at tp - 4 points.) */
const void *mg_host_caller(const void *ra)
{
    extern const u8 mg_thunk_return[];
    const u8 *tp;
    const u32 *top;
    if (((uintptr_t)ra & ~(uintptr_t)1) != ((uintptr_t)mg_thunk_return & ~(uintptr_t)1)) return ra;
    tp = (const u8 *)mg_guest_tp_get();
    if (!tp) return ra;
    top = *(const u32 *const *)(tp - 4);
    return top ? (const void *)(uintptr_t)top[-1] : ra;
}

/* (TPIDRURO is iOS's own here, the TSD base: the guest's thread pointer is a key's word read through it.) */
bool mg_guest_tp_native(void) { return false; }
/* (32-bit ARM's code reads its stack guard from a global: it has no slot of the thread's.) */
bool mg_guest_guard_where(u32 *opc2, u32 *offset)
{
    (void)opc2;
    (void)offset;
    return false;
}
void mg_guest_guard_set(mg_addr guard) { (void)guard; }
/* (The patcher's word for a register is x86's alone: mg_patch_x86.c.) */
bool mg_guest_scratch_where(u32 *opc2, u32 *offset)
{
    (void)opc2;
    (void)offset;
    return false;
}

/* ----------------------------------------------------------------- faults */

static mg_fault_handler g_fault_handler;

static void fault_body(void *p)
{
    sig_args *a = (sig_args *)p;
    int sig = a->sig;
    ucontext_t *uc = (ucontext_t *)a->ctx;
    mg_fault f;
    /* A store into a watched page not written yet (the write watch above): noted, and done again. */
    if ((sig == SIGBUS || sig == SIGSEGV) && (uc->uc_mcontext->__es.__fsr & (1u << 11)) && watch_fault((mg_addr)a->si->si_addr)) return;
    memset(&f, 0, sizeof(f));
    f.kind = sig == SIGILL ? MG_FAULT_ILLEGAL : (sig == SIGSEGV || sig == SIGBUS) ? MG_FAULT_ACCESS : MG_FAULT_OTHER;
    /* A trap (bkpt: a compiler's __builtin_trap) is given the number Windows gives a breakpoint, which the core's report names. */
    f.code = sig == SIGTRAP ? 0x80000003u : (u32)sig;
    f.address = (mg_addr)a->si->si_addr;
    /* r0..r12, sp, lr, pc and cpsr follow each other in iOS's thread state, as the core reads them. */
    f.regs = (mg_addr *)&uc->uc_mcontext->__ss.__r[0];
    f.cpsr = (u32 *)&uc->uc_mcontext->__ss.__cpsr;
    /* The fault status register: bit 11 says the access was a write. */
    f.write = (uc->uc_mcontext->__es.__fsr & (1u << 11)) != 0;
    /*
     * An instruction fetch: at the pc, or -- a 32-bit Thumb instruction across the end of a page, its second halfword on the
     * next -- at that page's first byte, the pc 2 bytes before it (mg_host_posix.c says what an app did with it).
     */
    {
        u32 pc = (u32)uc->uc_mcontext->__ss.__pc & ~1u;
        f.exec = (sig == SIGSEGV || sig == SIGBUS) &&
                 (f.address == pc || ((uc->uc_mcontext->__ss.__cpsr & 0x20) && f.address == pc + 2 && !(f.address & 0xFFF)));
    }
    if (g_fault_handler && g_fault_handler(&f)) return;
    /* Not ours: die the way the signal would have, so that iOS's crash report says where. */
    signal(sig, SIG_DFL);
    raise(sig);
}

static void on_signal(int sig, siginfo_t *si, void *ctx)
{
    sig_args a = { sig, si, ctx };
    mg_call_signal((void *)fault_body, &a);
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
    /* ONSTACK: on the thread's stack for faults where it has one (mg_thread_whole_stack), this thread's from now on. */
    sa.sa_flags = SA_SIGINFO | SA_NODEFER | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);
    fault_stack_take();
    sigaction(SIGILL, &sa, NULL);
    sigaction(SIGSEGV, &sa, NULL);
    sigaction(SIGBUS, &sa, NULL);
    /* And a trap, which Android code ends with on purpose: reported where it was before the process goes. */
    sigaction(SIGTRAP, &sa, NULL);
}

/* ------------------------------------------------------------------- time */

static mach_timebase_info_data_t g_timebase;

u64 mg_time_ticks(void) { return mach_absolute_time(); }

u64 mg_ticks_ns(u64 ticks)
{
    if (!g_timebase.denom) mach_timebase_info(&g_timebase);
    if (g_timebase.numer == g_timebase.denom) return ticks;
    /* Split so that the product cannot overflow for any span a process lives. */
    return ticks / g_timebase.denom * g_timebase.numer + ticks % g_timebase.denom * g_timebase.numer / g_timebase.denom;
}

u64 mg_time_monotonic_ns(void) { return mg_ticks_ns(mach_absolute_time()); }

u64 mg_time_realtime_ns(void)
{
    struct timeval tv;
    gettimeofday(&tv, NULL);
    return (u64)tv.tv_sec * 1000000000ull + (u64)tv.tv_usec * 1000ull;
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

/* (`locks`: the handle has ranges in the table of locks (mg_file_lock); `dev`/`ino` its file's, once it has.) */
struct mg_file {
    int fd;
    bool locks;
    u32 dev;
    u64 ino;
};

void *mg_file_map(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    u64 aligned = offset & ~(u64)(MG_PAGE - 1);
    size_t delta = (size_t)(offset - aligned);
    void *v;
    if (!f || !size) return NULL;
    v = mm(NULL, size + delta, PROT_READ, MAP_SHARED, f->fd, aligned);
    if (v == MAP_FAILED) return NULL;
    views_count(size + delta, 1);
    *base = v;
    *mapped = size + delta;
    return (u8 *)v + delta;
}

void *mg_file_map_cow(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    u64 aligned = offset & ~(u64)(MG_PAGE - 1);
    size_t delta = (size_t)(offset - aligned);
    void *v;
    if (!f || !size) return NULL;
    v = mm(NULL, size + delta, PROT_READ, MAP_PRIVATE, f->fd, aligned);
    if (v == MAP_FAILED) return NULL;
    views_count(size + delta, 1);
    *base = v;
    *mapped = size + delta;
    return (u8 *)v + delta;
}

void *mg_file_map_shared(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped)
{
    u64 aligned = offset & ~(u64)(MG_PAGE - 1);
    size_t delta = (size_t)(offset - aligned);
    void *v;
    if (!f || !size) return NULL;
    v = mm(NULL, size + delta, PROT_READ | PROT_WRITE, MAP_SHARED, f->fd, aligned);
    if (v == MAP_FAILED) return NULL;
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
    head = (delta + *hole_lo + page - 1) & ~(page - 1);
    tail_at = (delta + *hole_hi) & ~(page - 1);
    if (tail_at <= head || tail_at >= whole) return NULL;
    r = (u8 *)mm(NULL, whole, PROT_NONE, MAP_PRIVATE | MAP_ANON, -1, 0);
    if (r == (u8 *)MAP_FAILED) return NULL;
    if (mm(r, head, PROT_READ, MAP_SHARED | MAP_FIXED, f->fd, aligned) == MAP_FAILED
        || mm(r + tail_at, whole - tail_at, PROT_READ, MAP_SHARED | MAP_FIXED, f->fd, aligned + tail_at) == MAP_FAILED) {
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

/* (iOS's views of a file fault in cheaply: what is read whole is viewed, as on Linux.) */
void *mg_file_read_view(mg_file *f, u64 offset, size_t size, void **base, size_t *mapped) { return mg_file_map(f, offset, size, base, mapped); }
void *mg_file_read_view_holed(mg_file *f, u64 offset, size_t size, size_t *hole_lo, size_t *hole_hi, void *bases[2], size_t sizes[2])
{
    return mg_file_map_holed(f, offset, size, hole_lo, hole_hi, bases, sizes);
}

/*
 * iOS checks a file's executable pages against a code signature as they are touched, and the JIT's cache files have none; a
 * jailbreak may lift that. On an iPad 2 with iOS 6.1.3 and an iPhone 4 with 7.1.2 it has: 512 pages of a file with no
 * signature ran from a view of it, private and shared, for root and for mobile. Where it has not, iOS ends the process at
 * the first such page and nothing can catch it: so a page of a file is run in a copy of the process first, once, which says
 * by its end whether it ran (iOS 6, Darwin 13, is known to). Where it does not, the JIT's cache is copied to memory
 * (dvm/mg_dvm_jit_cache.c), as where a host refuses the view.
 */
extern pid_t __fork(void);     /* (the system call alone: none of what fork() has the libraries do, whose locks may be held) */

static bool code_view_tried(void)
{
#if defined(__arm64__)
    static const u32 code[2] = { 0x528006E0u, 0xD65F03C0u };     /* mov w0, #55; ret */
#else
    static const u32 code[2] = { 0xE3A00037u, 0xE12FFF1Eu };     /* mov r0, #55; bx lr */
#endif
    char path[] = "/tmp/megler-code-XXXXXX";
    const int fd = mkstemp(path);
    void *v = MAP_FAILED;
    int status = 0, waited = 0;
    pid_t child, got = 0;
    if (fd < 0) return false;
    unlink(path);
    /* (A page of it, nothing after the code. Not touched here: a page read of a view that may be run is checked too.) */
    if (write(fd, code, sizeof(code)) == (ssize_t)sizeof(code)) v = mm(NULL, MG_PAGE, PROT_READ | PROT_EXEC, MAP_PRIVATE, fd, 0);
    close(fd);
    if (v == MAP_FAILED) return false;
    child = __fork();
    if (child == 0) {
        signal(SIGBUS, SIG_DFL);
        signal(SIGSEGV, SIG_DFL);
        signal(SIGILL, SIG_DFL);
        sys_icache_invalidate(v, sizeof(code));
        _exit(((int (*)(void))v)());
    }
    while (child > 0 && (got = waitpid(child, &status, WNOHANG)) == 0 && waited++ < 2000) usleep(1000);
    if (child > 0 && got == 0) {
        kill(child, SIGKILL);
        waitpid(child, &status, 0);
    }
    munmap(v, MG_PAGE);
    return child > 0 && got == child && WIFEXITED(status) && WEXITSTATUS(status) == 55;
}

static bool code_views_run(void)
{
    static volatile i32 is = -1;
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    if (is >= 0) return is > 0;
    pthread_mutex_lock(&lock);
    if (is < 0) {
        char release[32] = "";
        size_t n = sizeof(release) - 1;
        const bool known = sysctlbyname("kern.osrelease", release, &n, NULL, 0) == 0 && atoi(release) == 13;
        const u64 t0 = mg_time_monotonic_ns();
        const bool runs = known || code_view_tried();
        if (!known)
            mg_info("host: iOS %s code from a view of a file (Darwin %s, tried in %.1f ms)", runs ? "runs" : "does not run", release,
                    (double)(mg_time_monotonic_ns() - t0) / 1e6);
        is = runs;
    }
    pthread_mutex_unlock(&lock);
    return is > 0;
}

void *mg_file_map_code(const char *path, size_t *size)
{
    mg_file *f;
    mg_stat st;
    void *v = NULL;
    int err;
    if (!path || !code_views_run() || !(f = mg_file_open(path, MG_O_READ, &err))) return NULL;
    if (mg_file_stat(f, &st) && st.size > 0 && st.size <= 0x7FFFFFFFu) {
        v = mm(NULL, (size_t)st.size, PROT_READ | PROT_EXEC, MAP_PRIVATE, f->fd, 0);
        if (v == MAP_FAILED) v = NULL;
        else {
            views_count((size_t)st.size, 1);
            *size = (size_t)st.size;
        }
    }
    mg_file_close(f);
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
    default: return MG_E_IO;
    }
}
#define SET_ERR() do { if (err) *err = err_of(errno); } while (0)

static int foreign_fd(const char *path, int flags, int kind, int *err)
{
    void *h = mg_foreign_open(path, flags, kind, err);
    return h ? (int)(intptr_t)h - 1 : -1;
}

bool mg_file_by_handle(const char *path, void *(*open)(void *user), void *user)
{
    (void)path; (void)open; (void)user;
    return false;
}

mg_file *mg_raw_file_open(const char *path, int flags, int *err)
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
        mg_sys_stat st;
        if (mg_sys_fstat(fd, &st) == 0 && (st.mode & S_IFMT_) == S_IFDIR_) {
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

static void ranges_closing(mg_file *f);

void mg_file_close(mg_file *f)
{
    if (!f) return;
    ranges_closing(f);
    free(f);
}

i64 mg_file_read(mg_file *f, void *buf, size_t n, int *err)
{
    ssize_t r;
    int tries = 0;
    /* (A read refused has moved the file's place by what it had brought: put back before it is asked again.) */
    const i64 at = g_nwatched && watch_overlaps(buf, n) ? mg_sys_lseek(f->fd, 0, 0, SEEK_CUR) : -1;
    BEFORE_SYSTEM_WRITE(buf, n);
    for (;;) {
        do r = read(f->fd, buf, n); while (r < 0 && errno == EINTR);
        if (r >= 0 || !watch_again(buf, n, &tries)) break;
        if (at >= 0) mg_sys_lseek(f->fd, (u32)at, (u32)((u64)at >> 32), SEEK_SET);
    }
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_write(mg_file *f, const void *buf, size_t n, int *err)
{
    const ssize_t r = READING(write(f->fd, buf, n));
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_pread(mg_file *f, void *buf, size_t n, u64 offset, int *err)
{
    i32 r;
    int tries = 0;
    BEFORE_SYSTEM_WRITE(buf, n);
    do r = mg_sys_pread(f->fd, buf, (u32)n, (u32)offset, (u32)(offset >> 32)); while (r < 0 && (errno == EINTR || watch_again(buf, n, &tries)));
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_pwrite(mg_file *f, const void *buf, size_t n, u64 offset, int *err)
{
    const i32 r = READING(mg_sys_pwrite(f->fd, buf, (u32)n, (u32)offset, (u32)(offset >> 32)));
    if (r < 0) SET_ERR();
    return r;
}

i64 mg_file_seek(mg_file *f, i64 offset, int whence, int *err)
{
    i64 r = mg_sys_lseek(f->fd, (u32)offset, (u32)((u64)offset >> 32), whence == 0 ? SEEK_SET : whence == 1 ? SEEK_CUR : SEEK_END);
    if (r < 0) SET_ERR();
    return r;
}

bool mg_file_truncate(mg_file *f, u64 size, int *err)
{
    if (mg_sys_ftruncate(f->fd, (u32)size, (u32)(size >> 32)) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_raw_file_sync(mg_file *f) { return fsync(f->fd) == 0; }

/*
 * Locks of a range of a file, each a handle's own, as Linux's locks of an open file description are (F_OFD_SETLK) and
 * Windows' of a handle: one handle's lock binds every other handle, in this process too -- SQLite's connections to one
 * database, Google Play services' among them, each with its own handle. Darwin has only the per-process kind (F_SETLK),
 * which binds other processes alone, merges this process's locks of all its handles, and lets every one of them go when
 * any descriptor of the file is closed. So the handles' locks are kept here (g_ranges), and the process holds, through
 * F_SETLK, the union of them for the other processes: a range let go by one handle is taken again for the others that
 * still hold it, as are all of a file's once one of its descriptors is closed. A struct flock is laid out alike in both
 * calling conventions (its 64-bit members at 0 and 8).
 */
typedef struct file_range {
    struct file_range *next;
    const mg_file *owner;
    u32 dev;
    u64 ino;
    u64 start, end; /* [start, end); end UINT64_MAX: to the end of the file, whatever it grows to */
    bool exclusive;
} file_range;

static file_range *g_ranges;
static mg_lock g_ranges_lock = MG_LOCK_INIT;

/* F_SETLK or F_GETLK of [start, end): 0, or -1 with errno. */
static int process_lock(int fd, int cmd, short type, u64 start, u64 end, struct flock *out)
{
    struct flock l;
    memset(&l, 0, sizeof(l));
    l.l_type = type;
    l.l_whence = SEEK_SET;
    l.l_start = (off_t)start;
    l.l_len = end == UINT64_MAX ? 0 : (off_t)(end - start);
    if (fcntl(fd, cmd, &l) != 0) return -1;
    if (out) *out = l;
    return 0;
}

static bool file_identity(mg_file *f)
{
    mg_sys_stat st;
    if (f->locks) return true;
    if (mg_sys_fstat(f->fd, &st) != 0) return false;
    f->dev = st.dev;
    f->ino = st.ino;
    f->locks = true;
    return true;
}

static bool same_file(const file_range *r, const mg_file *f) { return r->dev == f->dev && r->ino == f->ino; }

/* Another handle's range of f's file over [start, end), exclusive or meeting `exclusive`: the first, or NULL. */
static file_range *range_conflict(const mg_file *f, u64 start, u64 end, bool exclusive)
{
    file_range *r;
    for (r = g_ranges; r; r = r->next)
        if (r->owner != f && same_file(r, f) && r->start < end && start < r->end && (exclusive || r->exclusive)) return r;
    return NULL;
}

/* f's own ranges of [start, end) taken out of the table (parts outside it kept). */
static void ranges_cut(const mg_file *f, u64 start, u64 end)
{
    file_range **at = &g_ranges, *r;
    while ((r = *at) != NULL) {
        if (r->owner != f || r->end <= start || end <= r->start) {
            at = &r->next;
            continue;
        }
        if (r->start < start && end < r->end) {
            /* The cut is inside it: the part after the cut a range of its own. */
            file_range *after = (file_range *)mg_alloc(sizeof(*after));
            *after = *r;
            after->start = end;
            r->end = start;
            after->next = r->next;
            r->next = after;
            at = &after->next;
        } else if (r->start < start) {
            r->end = start;
            at = &r->next;
        } else if (end < r->end) {
            r->start = end;
            at = &r->next;
        } else {
            *at = r->next;
            free(r);
        }
    }
}

/* The other handles' ranges of [start, end) of f's file taken again by the process, after the process let them go. */
static void ranges_retake(const mg_file *f, u64 start, u64 end)
{
    file_range *r;
    for (r = g_ranges; r; r = r->next) {
        u64 s0, e0;
        if (!same_file(r, f) || r->owner == f || r->end <= start || end <= r->start) continue;
        s0 = r->start > start ? r->start : start;
        e0 = r->end < end ? r->end : end;
        if (process_lock(r->owner->fd, F_SETLK, r->exclusive ? F_WRLCK : F_RDLCK, s0, e0, NULL) != 0)
            mg_warn("files: a lock of another handle of the file could not be taken again (errno %d): another process has it", errno);
    }
}

bool mg_file_lock(mg_file *f, u64 offset, u64 length, bool exclusive, int *err)
{
    u64 end = length ? offset + length : UINT64_MAX;
    bool ok;
    if (!file_identity(f)) {
        if (err) *err = MG_E_IO;
        return false;
    }
    mg_lock_acquire(&g_ranges_lock);
    if (range_conflict(f, offset, end, exclusive)) {
        mg_lock_release(&g_ranges_lock);
        if (err) *err = MG_E_BUSY;
        return false;
    }
    ok = process_lock(f->fd, F_SETLK, exclusive ? F_WRLCK : F_RDLCK, offset, end, NULL) == 0;
    /* (A file system without locks: as if granted, here and for the other handles.) */
    if (!ok && (errno == ENOLCK || errno == EOPNOTSUPP || errno == EINVAL)) ok = true;
    else if (!ok) {
        int e = errno;
        mg_lock_release(&g_ranges_lock);
        if (err) *err = e == EAGAIN || e == EACCES ? MG_E_BUSY : e == EBADF ? MG_E_ACCESS : MG_E_IO;
        return false;
    }
    {
        /* The handle's lock of the range is this one now, whatever it had of it. */
        file_range *r = (file_range *)mg_alloc(sizeof(*r));
        ranges_cut(f, offset, end);
        r->owner = f;
        r->dev = f->dev;
        r->ino = f->ino;
        r->start = offset;
        r->end = end;
        r->exclusive = exclusive;
        r->next = g_ranges;
        g_ranges = r;
    }
    mg_lock_release(&g_ranges_lock);
    return true;
}

void mg_file_unlock(mg_file *f, u64 offset, u64 length)
{
    u64 end = length ? offset + length : UINT64_MAX;
    if (!f->locks) {
        /* (A handle that never locked: nothing of its own to let go.) */
        return;
    }
    mg_lock_acquire(&g_ranges_lock);
    ranges_cut(f, offset, end);
    process_lock(f->fd, F_SETLK, F_UNLCK, offset, end, NULL);
    ranges_retake(f, offset, end);
    mg_lock_release(&g_ranges_lock);
}

bool mg_file_locked_elsewhere(mg_file *f, u64 offset, u64 length)
{
    u64 end = length ? offset + length : UINT64_MAX;
    struct flock l;
    bool here;
    if (!file_identity(f)) return false;
    mg_lock_acquire(&g_ranges_lock);
    here = range_conflict(f, offset, end, true) != NULL;
    mg_lock_release(&g_ranges_lock);
    if (here) return true;
    /* (F_GETLK says another process's lock: never this one's.) */
    if (process_lock(f->fd, F_GETLK, F_WRLCK, offset, end, &l) != 0) return false;
    return l.l_type != F_UNLCK;
}

/*
 * A channel's file between two processes (mg_host.h). Darwin's byte ranges are the process's (F_SETLK), not a handle's, and all
 * of a file's go as any of its descriptors is closed; the lock that is an open file's own is flock's, of the whole file. So each
 * byte is a file of its own, empty, opened as the byte is first asked for: ".locks/<the channel file's number>/<the byte>"
 * beside it -- by the number and not the name, as a byte is the file's: one made anew under an old name has bytes of its own.
 * The folder goes as a handle is closed whose file has no name any more; that channel has ended then, and a byte asked for
 * afterwards is free, as it should be.
 */
#define XFILE_SIGNAL SIGINFO    /* (nobody's here, and ignored where it has no handler) */
enum { XFILE_BYTES = 8 };       /* a handle's at most: four are the most mg_ipc.c asks of one */
struct mg_xfile {
    int fd;
    char *locks;                /* the folder of its bytes */
    pthread_mutex_t lock;       /* of the table */
    struct {
        u64 at;
        int fd;
    } byte[XFILE_BYTES];
    int bytes;
    volatile i32 cancelled;
    volatile i32 waiting;       /* `waiter` waits on a byte, or is about to */
    pthread_t waiter;
};
static void on_xfile_signal(int sig) { (void)sig; }
static void xfile_setup(void)
{
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_xfile_signal;    /* (no SA_RESTART: a wait ends with EINTR) */
    sigemptyset(&sa.sa_mask);
    sigaction(XFILE_SIGNAL, &sa, NULL);
}
static pthread_once_t g_xfile_once = PTHREAD_ONCE_INIT;

mg_xfile *mg_xfile_open(const char *path, u64 size, int *err)
{
    mg_sys_stat st;
    const char *slash;
    mg_xfile *f;
    int fd = path ? open(path, O_RDWR | O_CREAT | O_CLOEXEC, 0600) : -1;
    if (fd < 0 || mg_sys_fstat(fd, &st) != 0 || (st.size < size && mg_sys_ftruncate(fd, (u32)size, (u32)(size >> 32)) != 0)) {
        SET_ERR();
        if (fd >= 0) close(fd);
        return NULL;
    }
    pthread_once(&g_xfile_once, xfile_setup);
    f = (mg_xfile *)mg_alloc(sizeof(*f));
    memset(f, 0, sizeof(*f));
    f->fd = fd;
    slash = strrchr(path, '/');
    f->locks = mg_sprintf("%.*s.locks/%llu", slash ? (int)(slash + 1 - path) : 0, path, (unsigned long long)st.ino);
    pthread_mutex_init(&f->lock, NULL);
    if (err) *err = MG_E_OK;
    return f;
}

static int xfile_byte(mg_xfile *f, u64 at, bool make)
{
    int i, fd = -1;
    pthread_mutex_lock(&f->lock);
    for (i = 0; i < f->bytes; i++)
        if (f->byte[i].at == at) fd = f->byte[i].fd;
    if (fd < 0 && make && f->bytes < XFILE_BYTES) {
        char *name = mg_sprintf("%s/%llu", f->locks, (unsigned long long)at);
        int tries;
        /* (Again where the folder is not there yet, or another handle took it away between the two.) */
        for (tries = 0; tries < 8 && (fd = open(name, O_RDWR | O_CREAT | O_CLOEXEC, 0600)) < 0 && errno == ENOENT; tries++) {
            char *cut = strrchr(f->locks, '/');
            *cut = 0;
            mkdir(f->locks, 0700);
            *cut = '/';
            mkdir(f->locks, 0700);
        }
        free(name);
        if (fd >= 0) {
            f->byte[f->bytes].at = at;
            f->byte[f->bytes++].fd = fd;
        } else {
            mg_warn("host: a channel's byte could not be opened in %s: %s", f->locks, strerror(errno));
        }
    }
    pthread_mutex_unlock(&f->lock);
    return fd;
}

void mg_xfile_close(mg_xfile *f)
{
    mg_sys_stat st;
    int i;
    if (!f) return;
    for (i = 0; i < f->bytes; i++) close(f->byte[i].fd);
    if (mg_sys_fstat(f->fd, &st) == 0 && st.nlink == 0) {
        int why, type;
        char name[64];
        void *d = mg_sys_opendir(f->locks, &why);
        while (d && mg_sys_readdir(d, name, sizeof(name), &type) > 0) {
            char *path;
            if (name[0] == '.') continue;
            path = mg_sprintf("%s/%s", f->locks, name);
            unlink(path);
            free(path);
        }
        if (d) mg_sys_closedir(d);
        rmdir(f->locks);
    }
    close(f->fd);
    pthread_mutex_destroy(&f->lock);
    free(f->locks);
    free(f);
}

bool mg_xfile_take(mg_xfile *f, u64 at, u32 timeout_ms)
{
    int fd = xfile_byte(f, at, true);
    u64 until;
    if (fd < 0) return false;
    if (timeout_ms == MG_XFILE_FOREVER) {
        bool took = false;
        f->waiter = pthread_self();
        mg_atomic_xchg(&f->waiting, 1);
        while (!f->cancelled && !(took = flock(fd, LOCK_EX) == 0) && errno == EINTR) { }
        mg_atomic_xchg(&f->waiting, 0);
        return took;
    }
    until = mg_time_monotonic_ns() + (u64)timeout_ms * 1000000ull;
    for (;;) {
        if (flock(fd, LOCK_EX | LOCK_NB) == 0) return true;
        if (errno != EWOULDBLOCK && errno != EINTR) return false;
        if (mg_time_monotonic_ns() >= until) return false;
        mg_sleep_ns(1000000ull);
    }
}

void mg_xfile_give(mg_xfile *f, u64 at)
{
    int fd = xfile_byte(f, at, false);
    if (fd >= 0) flock(fd, LOCK_UN);
}

void mg_xfile_cancel(mg_xfile *f)
{
    mg_atomic_xchg(&f->cancelled, 1);
    /* (A signal that comes just before the wait is lost on it: sent again until none waits.) */
    while (f->waiting) {
        pthread_kill(f->waiter, XFILE_SIGNAL);
        mg_sleep_ns(1000000ull);
    }
}

void *mg_xfile_map(mg_xfile *f, size_t size)
{
    void *p = mg_sys_mmap(NULL, (u32)size, PROT_READ | PROT_WRITE, MAP_SHARED, f->fd, 0, 0);
    return p == MAP_FAILED ? NULL : p;
}

void mg_xfile_unmap(void *at, size_t size)
{
    if (at) munmap(at, size);
}

u32 mg_process_self_id(void) { return (u32)getpid(); }

/* A handle closed: its ranges gone, and the other handles' of the file taken again (the close let all of them go). */
static void ranges_closing(mg_file *f)
{
    bool others = false;
    file_range *r;
    /* (Under the table's lock, so that no other handle's lock is taken between the look and the close.) */
    mg_lock_acquire(&g_ranges_lock);
    if (!g_ranges) {
        close(f->fd);
        mg_lock_release(&g_ranges_lock);
        return;
    }
    if (!f->locks) {
        mg_sys_stat st;
        if (mg_sys_fstat(f->fd, &st) == 0) {
            f->dev = st.dev;
            f->ino = st.ino;
            f->locks = true;
        }
    }
    if (f->locks) {
        ranges_cut(f, 0, UINT64_MAX);
        for (r = g_ranges; r && !others; r = r->next) others = same_file(r, f);
    }
    close(f->fd);
    if (others) ranges_retake(f, 0, UINT64_MAX);
    mg_lock_release(&g_ranges_lock);
}

static void fill_stat(const mg_sys_stat *s, mg_stat *st)
{
    st->is_dir = (s->mode & S_IFMT_) == S_IFDIR_;
    st->read_only = !st->is_dir && !(s->mode & 0200);
    st->size = s->size;
    st->mtime_ns = s->mtime_ns;
    st->atime_ns = s->atime_ns;
    st->ctime_ns = s->ctime_ns;
    st->id = s->ino;
}

bool mg_file_stat(mg_file *f, mg_stat *st)
{
    mg_sys_stat s;
    if (mg_sys_fstat(f->fd, &s) != 0) return false;
    fill_stat(&s, st);
    return true;
}

bool mg_file_id(mg_file *f, u64 id[2])
{
    mg_sys_stat s;
    if (mg_sys_fstat(f->fd, &s) != 0 || !s.ino) return false;
    id[0] = s.dev;
    id[1] = s.ino;
    return true;
}

bool mg_raw_path_stat(const char *path, mg_stat *st, int *err)
{
    mg_sys_stat s;
    if (mg_path_is_foreign(path)) {
        int fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_ANY, err), r;
        if (fd < 0) return false;
        r = mg_sys_fstat(fd, &s);
        if (r != 0) SET_ERR();
        close(fd);
        if (r != 0) return false;
    } else if (mg_sys_path_stat(path, &s, 1) != 0) {
        SET_ERR();
        return false;
    }
    fill_stat(&s, st);
    return true;
}

/*
 * iOS before 11 has neither utimensat nor futimens, nor UTIME_OMIT: utimes and futimes, to the microsecond, and a time to be
 * kept read and written back as it is. (A struct timeval is two 32-bit words here: alike in both conventions.)
 */
bool mg_path_set_times(const char *path, i64 atime_ns, i64 mtime_ns, int *err)
{
    struct timeval tv[2];
    i64 t[2] = { atime_ns, mtime_ns };
    bool foreign = mg_path_is_foreign(path);
    int i, r, fd = -1;
    if (foreign) {
        fd = foreign_fd(path, MG_O_WRITE, MG_FOREIGN_FILE, err);
        if (fd < 0) {
            if (err && *err == MG_E_ISDIR) {
                *err = 0;
                return true;
            }
            return false;
        }
    }
    if (t[0] == MG_TIME_KEEP || t[1] == MG_TIME_KEEP) {
        mg_sys_stat now;
        if ((foreign ? mg_sys_fstat(fd, &now) : mg_sys_path_stat(path, &now, 1)) != 0) {
            SET_ERR();
            if (fd >= 0) close(fd);
            return false;
        }
        if (t[0] == MG_TIME_KEEP) t[0] = now.atime_ns;
        if (t[1] == MG_TIME_KEEP) t[1] = now.mtime_ns;
    }
    for (i = 0; i < 2; i++) {
        i64 sec = t[i] / 1000000000ll, ns = t[i] % 1000000000ll;
        if (ns < 0) {
            ns += 1000000000ll;
            sec--;
        }
        tv[i].tv_sec = (time_t)sec;
        tv[i].tv_usec = (suseconds_t)(ns / 1000);
    }
    r = foreign ? futimes(fd, tv) : utimes(path, tv);
    if (r != 0) SET_ERR();
    if (fd >= 0) close(fd);
    return r == 0;
}

bool mg_path_mkdir(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_mkdir(path, err);
    if (mkdir(path, 0777) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_raw_path_remove(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_remove(path, false, err);
    if (unlink(path) != 0) {
        /* A directory: Linux says EISDIR, Darwin EPERM, which would read as "not allowed". */
        mg_sys_stat s;
        int e = errno;
        if (e == EPERM && mg_sys_path_stat(path, &s, 0) == 0 && (s.mode & S_IFMT_) == S_IFDIR_) e = EISDIR;
        if (err) *err = err_of(e);
        return false;
    }
    return true;
}

/* (unlink takes a name away at once here, whoever has the file open.) */
void mg_path_add_trash(const char *dir) { (void)dir; }
void mg_path_add_root(const char *dir) { (void)dir; }
u32 mg_path_from_roots(void) { return 0; }

bool mg_path_rmdir(const char *path, int *err)
{
    if (mg_path_is_foreign(path)) return mg_foreign_remove(path, true, err);
    if (rmdir(path) != 0) { SET_ERR(); return false; }
    return true;
}

bool mg_raw_path_rename(const char *from, const char *to, int *err)
{
    if (mg_path_is_foreign(from) || mg_path_is_foreign(to)) return mg_foreign_rename(from, to, err);
    if (rename(from, to) != 0) { SET_ERR(); return false; }
    return true;
}

/* chmod's write bits as the owner's write bit (the other bits as they were). A foreign file keeps whatever its owner gives it. */
bool mg_path_set_writable(const char *path, bool writable, int *err)
{
    mg_sys_stat s;
    if (mg_path_is_foreign(path)) return true;
    if (mg_sys_path_stat(path, &s, 1) != 0) { SET_ERR(); return false; }
    if ((s.mode & S_IFMT_) == S_IFDIR_) return true;
    if (chmod(path, writable ? (mode_t)((s.mode & 07777) | 0200) : (mode_t)((s.mode & 07777) & ~0222u)) != 0) {
        SET_ERR();
        return false;
    }
    return true;
}

bool mg_path_list(const char *path, mg_dir_cb cb, void *user, int *err)
{
    void *d;
    int fd = -1, e = 0, type, r;
    char name[1024];
    bool foreign = mg_path_is_foreign(path);
    if (foreign) {
        /* A foreign directory is read through the descriptor its owner hands over, which the listing then owns. */
        fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_DIR, err);
        if (fd < 0) return false;
        d = mg_sys_fdopendir(fd, &e);
        if (!d) {
            if (err) *err = err_of(e);
            close(fd);
            return false;
        }
    } else {
        d = mg_sys_opendir(path, &e);
        if (!d) {
            if (err) *err = err_of(e);
            return false;
        }
    }
    while ((r = mg_sys_readdir(d, name, sizeof(name), &type)) > 0) {
        bool is_dir;
        if (!strcmp(name, ".") || !strcmp(name, "..")) continue;
        is_dir = type == DT_DIR;
        if ((type == DT_UNKNOWN || type == DT_LNK) && !foreign) {
            /* (iOS 6 has no fstatat: asked by the whole path.) */
            char *full = (char *)mg_alloc(strlen(path) + strlen(name) + 2);
            mg_sys_stat s;
            sprintf(full, "%s/%s", path, name);
            is_dir = mg_sys_path_stat(full, &s, 1) == 0 && (s.mode & S_IFMT_) == S_IFDIR_;
            free(full);
        }
        if (foreign) {
            char *copy = mg_strdup(name);
            mg_name_from_host(copy);
            cb(copy, is_dir, user);
            free(copy);
            continue;
        }
        cb(name, is_dir, user);
    }
    mg_sys_closedir(d);
    return true;
}

/*
 * (iOS 6 has no fstatat, and its struct stat is not the core's to read: mg_darwin_sys.c. A foreign folder is opened once,
 * through its owner, and Darwin says the folder's own path of the descriptor (F_GETPATH): the names and each entry's stat
 * by it, with no other call to the owner. An entry gone between the two is left out.)
 */
typedef struct list_stat_ctx {
    const char *path;
    bool foreign;
    mg_dir_stat_cb cb;
    void *user;
} list_stat_ctx;

static void list_stat_one(const char *name, bool is_dir, void *user)
{
    list_stat_ctx *c = (list_stat_ctx *)user;
    char *full = mg_sprintf("%s/%s", c->path, name);
    mg_sys_stat s;
    mg_stat st;
    (void)is_dir;
    if (full && mg_sys_path_stat(full, &s, 1) == 0) {
        memset(&st, 0, sizeof(st));
        fill_stat(&s, &st);
        if (st.is_dir) st.size = 0;
        if (c->foreign) {
            char *copy = mg_strdup(name);
            mg_name_from_host(copy);
            c->cb(copy, &st, c->user);
            free(copy);
        } else {
            c->cb(name, &st, c->user);
        }
    }
    free(full);
}

bool mg_path_list_stat(const char *path, mg_dir_stat_cb cb, void *user, int *err)
{
    list_stat_ctx c = { path, false, cb, user };
    char real[1024];
    mg_sys_stat s;
    mg_stat st;
    if (mg_path_is_foreign(path)) {
        int fd = foreign_fd(path, MG_O_READ, MG_FOREIGN_DIR, err);
        if (fd < 0) return false;
        if (fcntl(fd, F_GETPATH, real) != 0) {
            SET_ERR();
            close(fd);
            return false;
        }
        close(fd);
        c.path = real;
        c.foreign = true;
    }
    if (mg_sys_path_stat(c.path, &s, 1) != 0) {
        SET_ERR();
        return false;
    }
    if ((s.mode & S_IFMT_) != S_IFDIR_) {
        if (err) *err = MG_E_NOTDIR;
        return false;
    }
    /* The folder itself first. */
    memset(&st, 0, sizeof(st));
    fill_stat(&s, &st);
    st.size = 0;
    if (!st.id) st.id = 1;
    cb(".", &st, user);
    /* The names as the plain path's, without the owner (c.path is the host's own path now). */
    return mg_path_list(c.path, list_stat_one, &c, err);
}

bool mg_map_open(mg_map *m, const char *path)
{
    mg_sys_stat s;
    int fd = mg_path_is_foreign(path) ? foreign_fd(path, MG_O_READ, MG_FOREIGN_FILE, NULL) : open(path, O_RDONLY | O_CLOEXEC);
    void *p;
    memset(m, 0, sizeof(*m));
    if (fd < 0) return false;
    if (mg_sys_fstat(fd, &s) != 0 || !s.size) { close(fd); return false; }
    p = mm(NULL, (size_t)s.size, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (p == MAP_FAILED) return false;
    m->data = (const u8 *)p;
    m->size = s.size;
    return true;
}

bool mg_path_space(const char *path, u64 *total, u64 *available)
{
    if (mg_path_is_foreign(path)) return false;
    return mg_sys_space(path, total, available) == 0;
}

/* (Not told here: everything of an app's is on the device's one volume.) */
u64 mg_path_volume(const char *path)
{
    (void)path;
    return 0;
}

void mg_map_close(mg_map *m)
{
    if (m->data) munmap((void *)m->data, (size_t)m->size);
    memset(m, 0, sizeof(*m));
}

/* ---------------------------------------------------------------- sockets
 *
 * Non-blocking BSD sockets. One thread of the host's waits on all of them at
 * once, edge-triggered (kqueue with EV_CLEAR): every change of any socket's
 * state wakes it, and it tells whoever mg_sock_set_notify named. What holds
 * at a given moment is poll()'s answer with no wait.
 */
struct mg_sock {
    int fd;
    int family, type;
    /* A connection's error, once mg_sock_ready has read it (SO_ERROR, which reading clears), until mg_sock_error says it. */
    volatile i32 pending;
    /*
     * A ping socket (SOCK_DGRAM with IPPROTO_ICMP), whose behaviour is Linux's here: the kernel there gives each one an
     * identifier, its "port", writes it and the checksum into every echo request sent, refuses anything else, and hands
     * back the ICMP message alone. Darwin's does none of it: `ping_id` stands for the port, and send and receive do the rest.
     */
    bool ping;
    u16 ping_id;
    /* SO_REUSEADDR and SO_REUSEPORT as the app set them, for a datagram socket's SO_REUSEPORT of Darwin's (mg_sock_set). */
    bool reuse_addr, reuse_port;
};

static int g_watch_fd = -1;
static pthread_once_t g_watch_once = PTHREAD_ONCE_INIT;
static void (*volatile g_sock_notify)(void);
static void (*volatile g_sock_notify_one)(const mg_sock *);
void mg_sock_set_notify(void (*changed)(void)) { g_sock_notify = changed; }
void mg_sock_set_notify_one(void (*changed)(const mg_sock *s)) { g_sock_notify_one = changed; }

static void watch_body(void *arg)
{
    struct kevent ev[32];
    sigset_t all;
    (void)arg;
    /* (The signals the layer sends are for the app's threads.) */
    sigfillset(&all);
    pthread_sigmask(SIG_BLOCK, &all, NULL);
    for (;;) {
        int n = kevent(g_watch_fd, NULL, 0, ev, 32, NULL);
        if (n < 0 && errno != EINTR) {
            mg_err("host: the wait on the sockets failed (errno %d): nobody waiting on a socket is told of a change any more", errno);
            return;
        }
        if (n > 0) {
            if (g_sock_notify_one) g_sock_notify_one(NULL);
            else if (g_sock_notify) g_sock_notify();
        }
    }
}

static void *watch_main(void *arg)
{
    mg_call_aligned((void *)watch_body, arg);
    return NULL;
}

static void watch_start(void)
{
    pthread_t t;
    pthread_attr_t a;
    g_watch_fd = kqueue();
    if (g_watch_fd < 0) {
        mg_err("host: kqueue failed (errno %d): nobody waiting on a socket is told of a change", errno);
        return;
    }
    fcntl(g_watch_fd, F_SETFD, FD_CLOEXEC);
    pthread_attr_init(&a);
    pthread_attr_setdetachstate(&a, PTHREAD_CREATE_DETACHED);
    if (pthread_create(&t, &a, watch_main, NULL) != 0) mg_err("host: the thread that waits on the sockets could not be started");
    pthread_attr_destroy(&a);
}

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
        in->sin_len = sizeof(*in);
        in->sin_family = AF_INET;
        in->sin_port = htons(a->port);
        memcpy(&in->sin_addr, a->addr, 4);
        return sizeof(*in);
    }
    if (a->family == MG_AF_INET6) {
        struct sockaddr_in6 *in6 = (struct sockaddr_in6 *)ss;
        in6->sin6_len = sizeof(*in6);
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

/* What Linux gives a socket with flags of socket(2) and accept4, and MSG_NOSIGNAL: iOS needs each said separately. */
static void sock_setup(int fd)
{
    int one = 1;
    fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) | O_NONBLOCK);
    fcntl(fd, F_SETFD, FD_CLOEXEC);
    setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &one, sizeof(one));
}

static mg_sock *sock_wrap(int fd, int family, int type)
{
    mg_sock *k = (mg_sock *)mg_alloc(sizeof(*k));
    struct kevent ev[2];
    pthread_once(&g_watch_once, watch_start);
    EV_SET(&ev[0], (uintptr_t)fd, EVFILT_READ, EV_ADD | EV_CLEAR, 0, 0, NULL);
    EV_SET(&ev[1], (uintptr_t)fd, EVFILT_WRITE, EV_ADD | EV_CLEAR, 0, 0, NULL);
    if (g_watch_fd >= 0) kevent(g_watch_fd, ev, 2, NULL, 0, NULL);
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
    fd = socket(af, st, protocol);
    if (fd < 0) {
        *err = net_err(errno);
        return NULL;
    }
    sock_setup(fd);
    if (af == AF_INET6) {
        int off = 0;
        setsockopt(fd, IPPROTO_IPV6, IPV6_V6ONLY, &off, sizeof(off));
    }
    {
        mg_sock *k = sock_wrap(fd, family, type);
        if (af == AF_INET && st == SOCK_DGRAM && protocol == IPPROTO_ICMP) {
            static volatile i32 next_id;
            k->ping = true;
            k->ping_id = (u16)(0x4D00 + (mg_atomic_add(&next_id, 1) & 0xFF));
        }
        return k;
    }
}

void mg_sock_close(mg_sock *k)
{
    if (!k) return;
    /* (Closing the descriptor takes it out of the kqueue.) */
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
    int fd = accept(k->fd, (struct sockaddr *)&ss, &len);
    if (fd < 0) {
        *err = net_err(errno == EWOULDBLOCK ? EAGAIN : errno);
        return NULL;
    }
    sock_setup(fd);
    if (peer) addr_from_native((const struct sockaddr *)&ss, len, peer);
    return sock_wrap(fd, k->family, k->type);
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
    if (connect(k->fd, (const struct sockaddr *)&ss, len) == 0) return true;
    *err = net_err(errno);
    return false;
}

static int native_flags(int flags)
{
    return ((flags & MG_MSG_PEEK) ? MSG_PEEK : 0) | ((flags & MG_MSG_OOB) ? MSG_OOB : 0) | ((flags & MG_MSG_DONTROUTE) ? MSG_DONTROUTE : 0);
}

static u16 icmp_sum(const u8 *p, u32 n)
{
    u32 sum = 0, i;
    for (i = 0; i + 1 < n; i += 2) sum += (u32)(p[i] << 8 | p[i + 1]);
    if (n & 1) sum += (u32)(p[n - 1] << 8);
    while (sum >> 16) sum = (sum & 0xFFFF) + (sum >> 16);
    return (u16)~sum;
}

i32 mg_sock_send(mg_sock *k, const void *buf, u32 n, int flags, const mg_sockaddr *to, int *err)
{
    struct sockaddr_storage ss;
    socklen_t len = 0;
    ssize_t r;
    u8 *ping = NULL;
    bool tried = false;
    if (to && !(len = addr_to_native(to, &ss))) {
        *err = MG_NE_AFNOSUPPORT;
        return -1;
    }
    if (k->ping) {
        /* An echo request only, with the socket's identifier and the checksum written in, as Linux sends it. */
        u16 sum;
        if (n < 8 || ((const u8 *)buf)[0] != 8 || ((const u8 *)buf)[1] != 0) {
            *err = MG_NE_INVAL;
            return -1;
        }
        ping = (u8 *)mg_alloc(n);
        memcpy(ping, buf, n);
        ping[2] = ping[3] = 0;
        ping[4] = (u8)(k->ping_id >> 8);
        ping[5] = (u8)k->ping_id;
        sum = icmp_sum(ping, n);
        ping[2] = (u8)(sum >> 8);
        ping[3] = (u8)sum;
        buf = ping;
    }
    do r = sendto(k->fd, buf, n, native_flags(flags) | MSG_DONTWAIT, to ? (const struct sockaddr *)&ss : NULL, len);
    while (r < 0 && read_mended(buf, n, &tried));
    free(ping);
    if (r < 0) {
        *err = net_err(errno == EWOULDBLOCK ? EAGAIN : errno);
        return -1;
    }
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
    if (k->ping) {
        /* Darwin hands back the IP header too, and every ICMP message the host gets: only this socket's echo replies, without it. */
        u8 packet[2048];
        for (;;) {
            u32 ihl, body;
            iov.iov_base = packet;
            iov.iov_len = sizeof(packet);
            m.msg_namelen = from ? sizeof(ss) : 0;
            r = recvmsg(k->fd, &m, native_flags(flags & ~MG_MSG_PEEK) | MSG_DONTWAIT);
            if (r < 0) {
                *err = net_err(errno == EWOULDBLOCK ? EAGAIN : errno);
                return -1;
            }
            ihl = r >= 20 && (packet[0] >> 4) == 4 ? (u32)(packet[0] & 15) * 4 : 0;
            if ((u32)r < ihl + 8) continue;
            body = (u32)r - ihl;
            if (packet[ihl] != 0 || (u16)(packet[ihl + 4] << 8 | packet[ihl + 5]) != k->ping_id) continue;
            if (body > n) {
                if (said) *said = MG_MSG_TRUNCATED;
                body = n;
            }
            memcpy(buf, packet + ihl, body);
            if (from) addr_from_native((const struct sockaddr *)&ss, m.msg_namelen, from);
            return (i32)body;
        }
    }
    /* (Into watched memory by way of a buffer of its own: what a socket had handed over to a write that failed is lost.) */
    if (g_nwatched && n && watch_overlaps(buf, n)) {
        u8 few[2048], *b = few;
        if (n > sizeof(few) && !(b = (u8 *)malloc(n))) {
            *err = net_err(ENOBUFS);
            return -1;
        }
        iov.iov_base = b;
        r = recvmsg(k->fd, &m, native_flags(flags) | MSG_DONTWAIT);
        if (r > 0) memcpy(buf, b, (size_t)r);
        if (b != few) {
            const int why = errno;
            free(b);
            errno = why;
        }
    } else r = recvmsg(k->fd, &m, native_flags(flags) | MSG_DONTWAIT);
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
    if (k->ping && !peer) a->port = k->ping_id;
    return true;
}

int mg_sock_ready(mg_sock *k)
{
    struct pollfd p;
    int out = 0;
    p.fd = k->fd;
    p.events = POLLIN | POLLOUT | POLLPRI;
    p.revents = 0;
    if (poll(&p, 1, 0) <= 0) return 0;
    if (p.revents & (POLLIN | POLLPRI)) out |= MG_SOCK_IN;
    if (p.revents & POLLOUT) out |= MG_SOCK_OUT;
    if (p.revents & POLLERR) out |= MG_SOCK_ERR;
    if (p.revents & POLLHUP) out |= MG_SOCK_HUP | MG_SOCK_RDHUP;
    /*
     * A connection that failed (refused, unreachable): Linux's poll says POLLERR, Darwin's only POLLHUP (an iPad with iOS
     * 6.1.3: 0x13 for a refused one). Its error is read here, which clears it, and kept for mg_sock_error.
     */
    if ((p.revents & (POLLHUP | POLLERR)) && !k->pending) {
        int e = 0;
        socklen_t len = sizeof(e);
        if (getsockopt(k->fd, SOL_SOCKET, SO_ERROR, &e, &len) == 0 && e) mg_atomic_xchg(&k->pending, net_err(e));
    }
    if (k->pending) out |= MG_SOCK_ERR;
    /*
     * And writable, as Linux says of a stream whose sending side is done (tcp_poll: so that a writer finds the error) --
     * a connection refused among them, which is how a non-blocking connect is seen to have ended. Darwin's poll never says
     * POLLOUT with POLLHUP.
     */
    if (k->type == MG_SOCK_STREAM && (p.revents & (POLLHUP | POLLERR))) out |= MG_SOCK_OUT;
    /* iOS's poll has no POLLRDHUP: a stream that is readable with nothing to read has been closed by the other side. */
    if ((out & MG_SOCK_IN) && !(out & MG_SOCK_RDHUP) && k->type == MG_SOCK_STREAM) {
        char c;
        ssize_t r = recv(k->fd, &c, 1, MSG_PEEK | MSG_DONTWAIT);
        if (r == 0) out |= MG_SOCK_RDHUP;
    }
    return out;
}

int mg_sock_error(mg_sock *k)
{
    int e = 0;
    socklen_t len = sizeof(e);
    i32 kept = mg_atomic_xchg(&k->pending, 0);
    if (kept) return kept;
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
    case MG_TCP_KEEPIDLE: return TCP_KEEPALIVE;      /* iOS's name for it */
#ifdef TCP_KEEPINTVL
    case MG_TCP_KEEPINTVL: return TCP_KEEPINTVL;
#endif
#ifdef TCP_KEEPCNT
    case MG_TCP_KEEPCNT: return TCP_KEEPCNT;
#endif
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
#ifdef IPV6_TCLASS
    case MG_IPV6_TCLASS: return IPV6_TCLASS;
#endif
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
    } else if (option == MG_IP_MULTICAST_TTL || option == MG_IP_MULTICAST_LOOP) {
        /* A byte on BSD. */
        u8 b = (u8)value;
        r = setsockopt(k->fd, level, name, &b, sizeof(b));
    } else if (k->type == MG_SOCK_DGRAM && (option == MG_SO_REUSEADDR || option == MG_SO_REUSEPORT)) {
        /*
         * Linux lets datagram sockets that all ask for SO_REUSEADDR share a port (mDNS receivers on 5353); BSD's
         * SO_REUSEADDR does that for multicast addresses alone, its SO_REUSEPORT for any. So a datagram socket's port is
         * shared, Darwin's way, while it asks for either: one that asked for neither still holds its port alone, and a later
         * one finds it taken, as on Linux. Each reads back as the app set it.
         */
        int on;
        r = setsockopt(k->fd, level, name, &value, sizeof(value));
        if (r == 0) {
            if (option == MG_SO_REUSEADDR) k->reuse_addr = value != 0;
            else k->reuse_port = value != 0;
            on = k->reuse_addr || k->reuse_port;
            r = setsockopt(k->fd, SOL_SOCKET, SO_REUSEPORT, &on, sizeof(on));
        }
    } else {
        r = setsockopt(k->fd, level, name, &value, sizeof(value));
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
    /* (BSD reads a flag of SOL_SOCKET's back as its bit, SO_REUSEPORT 0x200; Linux as 1.) */
    if (level == SOL_SOCKET && name != SO_RCVBUF && name != SO_SNDBUF) *value = *value != 0;
    if (k->type == MG_SOCK_DGRAM && option == MG_SO_REUSEPORT) *value = k->reuse_port;
    return true;
}

bool mg_sock_multicast(mg_sock *k, bool join, const mg_sockaddr *group, const mg_sockaddr *iface, u32 index, int *err)
{
    int r;
    if (group->family == MG_AF_INET) {
        /* BSD has no ip_mreqn: the interface by its address, or by its index through IP_MULTICAST_IFINDEX's absence, any. */
        struct ip_mreq m;
        memset(&m, 0, sizeof(m));
        memcpy(&m.imr_multiaddr, group->addr, 4);
        if (iface && iface->family == MG_AF_INET) memcpy(&m.imr_interface, iface->addr, 4);
        (void)index;
        r = setsockopt(k->fd, IPPROTO_IP, join ? IP_ADD_MEMBERSHIP : IP_DROP_MEMBERSHIP, &m, sizeof(m));
    } else if (group->family == MG_AF_INET6) {
        struct ipv6_mreq m;
        memset(&m, 0, sizeof(m));
        memcpy(&m.ipv6mr_multiaddr, group->addr, 16);
        m.ipv6mr_interface = index;
        r = setsockopt(k->fd, IPPROTO_IPV6, join ? IPV6_JOIN_GROUP : IPV6_LEAVE_GROUP, &m, sizeof(m));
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
#if EAI_NODATA != EAI_NONAME
    case EAI_NODATA: return MG_EAI_NODATA;
#endif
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

static int prefix_of(const struct sockaddr *mask)
{
    const u8 *b;
    int n = 0, len, i;
    if (!mask) return 0;
    if (mask->sa_family == AF_INET) {
        b = (const u8 *)&((const struct sockaddr_in *)mask)->sin_addr;
        len = 4;
    } else if (mask->sa_family == AF_INET6) {
        b = (const u8 *)&((const struct sockaddr_in6 *)mask)->sin6_addr;
        len = 16;
    } else {
        return 0;
    }
    for (i = 0; i < len; i++)
        for (int bit = 7; bit >= 0 && ((b[i] >> bit) & 1); bit--) n++;
    return n;
}

/*
 * The name servers: iOS keeps them in configd, not in /etc/resolv.conf. libSystem's dns_configuration_copy hands them out
 * (what scutil --dns prints); it is not in the SDK's headers, so its structures are declared here as dnsinfo.h has them
 * since iOS 5, and it is looked up by name in case a version lacks it. dnsinfo.h wraps each pointer of these structures in
 * DNS_PTR, a union with a uint64_t that keeps them alike for 32- and 64-bit readers: eight bytes, at the 4-byte alignment
 * iOS's own ABI gives a uint64_t. Written out here as a pointer and a pad, since this file's ABI would align the union to 8
 * (without them every resolver read as having no servers).
 */
typedef struct dns_resolver {
    char *domain;
    uint32_t domain_pad;
    int32_t n_nameserver;
    struct sockaddr **nameserver;
    uint32_t nameserver_pad;
} dns_resolver;
typedef struct dns_config {
    int32_t n_resolver;
    dns_resolver **resolver;
    uint32_t resolver_pad;
} dns_config;

int mg_net_dns_servers(char (*out)[48], int max)
{
    dns_config *(*copy)(void) = (dns_config * (*)(void)) dlsym(RTLD_DEFAULT, "dns_configuration_copy");
    void (*release)(dns_config *) = (void (*)(dns_config *))dlsym(RTLD_DEFAULT, "dns_configuration_free");
    dns_config *c;
    int n = 0, i, j, k;
    if (!copy || !(c = copy())) return 0;
    for (i = 0; i < c->n_resolver && n < max; i++) {
        dns_resolver *r = c->resolver[i];
        /* The first resolver is the default one; the others answer for particular domains only. */
        if (!r || (i > 0 && r->domain)) continue;
        for (j = 0; j < r->n_nameserver && n < max; j++) {
            const struct sockaddr *sa = r->nameserver[j];
            char text[48];
            bool seen = false;
            if (!sa) continue;
            if (sa->sa_family == AF_INET) inet_ntop(AF_INET, &((const struct sockaddr_in *)sa)->sin_addr, text, sizeof(text));
            else if (sa->sa_family == AF_INET6) inet_ntop(AF_INET6, &((const struct sockaddr_in6 *)sa)->sin6_addr, text, sizeof(text));
            else continue;
            for (k = 0; k < n && !seen; k++) seen = !strcmp(out[k], text);
            if (!seen) mg_strlcpy(out[n++], text, sizeof(out[0]));
        }
    }
    if (release) release(c);
    return n;
}

int mg_net_interfaces(mg_netif *out, int max)
{
    struct ifaddrs *list = NULL, *ifa;
    char names[64][IF_NAMESIZE];
    int n = 0, i, probe;
    if (getifaddrs(&list) != 0) return -1;
    probe = socket(AF_INET, SOCK_DGRAM, 0);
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
                /* iOS's names: en0 is Wi-Fi on a phone or a tablet, pdp_ip the cellular data, utun and ipsec tunnels. */
                if (ifa->ifa_flags & IFF_LOOPBACK) f->kind = MG_IF_LOOPBACK;
                else if (!strncmp(ifa->ifa_name, "en", 2)) f->kind = MG_IF_WIFI;
                else if (!strncmp(ifa->ifa_name, "pdp_ip", 6)) f->kind = MG_IF_CELLULAR;
                else if (!strncmp(ifa->ifa_name, "utun", 4) || !strncmp(ifa->ifa_name, "ipsec", 5) || !strncmp(ifa->ifa_name, "ppp", 3))
                    f->kind = MG_IF_TUNNEL;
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
        if (ifa->ifa_addr->sa_family == AF_LINK) {
            const struct sockaddr_dl *dl = (const struct sockaddr_dl *)ifa->ifa_addr;
            if (dl->sdl_alen > 0 && dl->sdl_alen <= sizeof(f->hw)) {
                memcpy(f->hw, LLADDR(dl), dl->sdl_alen);
                f->hw_len = dl->sdl_alen;
            }
        } else if (f->naddrs < MG_NETIF_ADDRS) {
            mg_sockaddr a;
            addr_from_native(ifa->ifa_addr, ifa->ifa_addr->sa_family == AF_INET6 ? sizeof(struct sockaddr_in6) : sizeof(struct sockaddr_in), &a);
            if (!a.family) continue;
            f->addrs[f->naddrs].addr = a;
            f->addrs[f->naddrs].prefix = prefix_of(ifa->ifa_netmask);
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
    snprintf(name, size, "%s", info.dli_sname);
    if (at) *at = (mg_addr)info.dli_saddr;
    return true;
}

/*
 * A Mach-O image has no time stamp; its LC_UUID, which the linker makes anew for each build, stands in, folded to 32 bits
 * (FNV-1a): another build of Megler, another stamp.
 */
bool mg_host_module_stamp(mg_addr address, u32 *stamp)
{
    Dl_info info;
    const struct mach_header *h;
    const struct load_command *lc;
    u32 i;
    if (!dladdr((const void *)(address & ~(mg_addr)1), &info) || !info.dli_fbase) return false;
    h = (const struct mach_header *)info.dli_fbase;
    if (h->magic != MH_MAGIC) return false;
    lc = (const struct load_command *)(h + 1);
    for (i = 0; i < h->ncmds; i++, lc = (const struct load_command *)((const u8 *)lc + lc->cmdsize)) {
        if (lc->cmd == LC_UUID) {
            const u8 *uuid = ((const struct uuid_command *)lc)->uuid;
            u32 v = 2166136261u, k;
            for (k = 0; k < 16; k++) v = (v ^ uuid[k]) * 16777619u;
            *stamp = v;
            return true;
        }
    }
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

/*
 * The app's processes as copies of this one (mg_host.h): not on iOS, where an app's processes stay scopes of this one, as
 * before fork came to the core -- mg_host_fork refuses, saying so, and the core keeps them here. Shared memory and the
 * processes' wake counters work within this process alone.
 */
bool mg_host_probe_fork(const char *dir, const char *shared_dir, char *out, size_t size)
{
    (void)dir;
    (void)shared_dir;
    snprintf(out, size, "no copy of the process is made on iOS: its processes are scopes of this one");
    return false;
}

void *mg_shared_alloc(size_t size)
{
    void *p = mm(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANON, -1, 0);
    return p == MAP_FAILED ? NULL : p;
}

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
    mg_atomic_add(&g_proc_words[i], 1);
    mg_futex_wake(&g_proc_words[i], true);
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

int mg_host_fork(mg_hproc *child, u32 *host_id, char *why, size_t size)
{
    (void)child;
    (void)host_id;
    snprintf(why, size, "iOS: an app's process is not copied here, its processes are scopes of this one");
    return -1;
}

void mg_host_fork_started(void) {}
mg_hproc mg_host_parent(void) { return 0; }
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
    (void)p;
    mg_sleep_ns(timeout_ns);
    if (status) *status = 0;
    return false;
}

bool mg_hproc_kill(mg_hproc p, int status)
{
    (void)p;
    (void)status;
    return false;
}

void mg_hproc_close(mg_hproc p) { (void)p; }
mg_hproc mg_hproc_open(u32 host_id) { (void)host_id; return 0; }

void mg_host_exit_now(int status)
{
    if ((status & 0x7f) == 0) _exit((status >> 8) & 0xff);
    signal(status & 0x7f, SIG_DFL);
    kill(getpid(), status & 0x7f);
    _exit(128 + (status & 0x7f));
}

void mg_file_set_inherit(mg_file *f, bool on) { (void)f; (void)on; }
void mg_section_set_inherit(mg_section *s, bool on) { (void)s; (void)on; }

bool mg_host_probe_breakpoints(char *out, size_t size)
{
    snprintf(out, size, "not probed on this host");
    return false;
}

/* ------------------------------------------------------------------- misc */

bool mg_host_address_space(u32 *free_mb, u32 *largest_free_mb, u32 *reserved_mb, u32 *committed_mb)
{
    /* Walked region by region, as Windows' VirtualQuery walk does: what lies between the regions is free. */
    vm_address_t at = 0x1000, prev_end = 0x1000;
    u64 free_b = 0, largest = 0, reserved = 0, committed = 0;
    for (;;) {
        vm_size_t size = 0;
        vm_region_basic_info_data_t info;
        mach_msg_type_number_t count = VM_REGION_BASIC_INFO_COUNT;
        mach_port_t object = MACH_PORT_NULL;
        if (vm_region(mach_task_self(), &at, &size, VM_REGION_BASIC_INFO, (vm_region_info_t)&info, &count, &object) != KERN_SUCCESS) break;
        if (at > prev_end) {
            u64 gap = at - prev_end;
            free_b += gap;
            if (gap > largest) largest = gap;
        }
        if (info.protection == VM_PROT_NONE) reserved += size;
        else committed += size;
        prev_end = at + size;
        if (prev_end < at) break;
        at = prev_end;
    }
    if (!free_mb) {
        *committed_mb = (u32)((free_b + reserved + committed) >> 20);
        return true;
    }
    if (free_mb) *free_mb = (u32)(free_b >> 20);
    if (largest_free_mb) *largest_free_mb = (u32)(largest >> 20);
    if (reserved_mb) *reserved_mb = (u32)(reserved >> 20);
    if (committed_mb) *committed_mb = (u32)(committed >> 20);
    return true;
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
    p = mm(NULL, (size_t)mb << 20, PROT_NONE, MAP_PRIVATE | MAP_ANON, -1, 0);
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

/*
 * The regions of the address space one by one (vm_region_recurse_64 at depth 0: the shared cache of the system's libraries
 * is one region, a submap): what lies between two regions is free. f is called with each region; false ends the walk. Its
 * short facts, which walk no pages (the long ones count each region's resident pages, a page at a time).
 */
typedef bool (*region_fn)(vm_address_t at, vm_size_t size, const vm_region_submap_short_info_data_64_t *info, void *ctx);

static vm_address_t walk_regions(region_fn f, void *ctx)
{
    vm_address_t at = 0x1000, end = 0x1000;
    for (;;) {
        vm_size_t size = 0;
        natural_t depth = 0;
        vm_region_submap_short_info_data_64_t info;
        mach_msg_type_number_t count = VM_REGION_SUBMAP_SHORT_INFO_COUNT_64;
        if (vm_region_recurse_64(mach_task_self(), &at, &size, &depth, (vm_region_recurse_info_t)&info, &count) != KERN_SUCCESS) break;
        if (!f(at, size, &info, ctx)) break;
        end = at + size;
        if (end < at) break;
        at = end;
    }
    return end;
}

typedef struct {
    u32 *mb;
    int n;
    vm_address_t prev_end;
} stretches_ctx;

static bool stretch_region(vm_address_t at, vm_size_t size, const vm_region_submap_short_info_data_64_t *info, void *ctx)
{
    stretches_ctx *c = (stretches_ctx *)ctx;
    (void)info;
    if (at > c->prev_end && c->n > 0) {
        const u32 gap = (u32)((at - c->prev_end) >> 20);
        int k;
        if (gap > c->mb[c->n - 1]) {
            /* In its place among the largest so far. */
            for (k = c->n - 1; k > 0 && c->mb[k - 1] < gap; k--) c->mb[k] = c->mb[k - 1];
            c->mb[k] = gap;
        }
    }
    c->prev_end = at + size;
    return true;
}

bool mg_host_free_stretches(u32 *mb, int n)
{
    stretches_ctx c;
    int i;
    for (i = 0; i < n; i++) mb[i] = 0;
    c.mb = mb;
    c.n = n;
    c.prev_end = 0x1000;
    walk_regions(stretch_region, &c);
    return true;
}

/*
 * The address space as a map, in the log, as Windows' says it (host/mg_host_win32.c): runs of regions of one owner from the
 * bottom up, each with the address it starts at, and the free stretches between; then what each owner holds in all. An
 * iOS 6 process on a 32-bit ARM has some 1 GB of addresses below the shared cache and the kernel's, and Chromium's WebView
 * ran out of them in Google's sign-in on the iPad 2 (33 MB free, none of the stretches over 3 MB, 2026-12-19) with no word of
 * who had them. Owners as the core names them (mg_host_set_address_whose: the Java heap's arenas, a library's image, an
 * app's mapping), else as Mach says: the shared cache (a submap), an image dyld loaded, a view of a file (by its name where
 * the kernel says it), and private memory by its tag -- malloc's, IOKit's (the graphics processor's buffers), Core
 * Animation's, the thread stacks pthread made -- or "others" with none.
 */
static mg_address_whose_fn g_map_whose;
static pthread_mutex_t g_map_lock = PTHREAD_MUTEX_INITIALIZER;
static u64 g_map_said_at;
static u32 g_maps_said;
/* (Names made here -- an image's, a file's -- kept for the runs to be told apart by their labels' pointers.) */
static char g_map_names[96][80];
static u32 g_nmap_names;

void mg_host_set_address_whose(mg_address_whose_fn whose) { g_map_whose = whose; }

static const char *map_name(const char *path, const char *kind)
{
    const char *base = strrchr(path, '/');
    char name[80];
    u32 i;
    snprintf(name, sizeof(name), "%s %s", base ? base + 1 : path, kind);
    for (i = 0; i < g_nmap_names; i++)
        if (!strcmp(g_map_names[i], name)) return g_map_names[i];
    if (g_nmap_names == MG_COUNT(g_map_names)) return NULL;
    memcpy(g_map_names[g_nmap_names], name, sizeof(name));
    return g_map_names[g_nmap_names++];
}

static const char *tag_label(unsigned tag)
{
    switch (tag) {
    case VM_MEMORY_MALLOC: case VM_MEMORY_MALLOC_SMALL: case VM_MEMORY_MALLOC_LARGE: case VM_MEMORY_MALLOC_HUGE:
    case VM_MEMORY_REALLOC: case VM_MEMORY_MALLOC_TINY: case VM_MEMORY_MALLOC_LARGE_REUSABLE: case VM_MEMORY_MALLOC_LARGE_REUSED:
    case VM_MEMORY_MALLOC_NANO:
        return "malloc";
    case VM_MEMORY_IOKIT: return "IOKit (the graphics processor's buffers)";
    case VM_MEMORY_STACK: return "thread stacks";
    case VM_MEMORY_GUARD: return "guard pages";
    case VM_MEMORY_MACH_MSG: return "Mach messages";
    case VM_MEMORY_FOUNDATION: return "Foundation";
    case VM_MEMORY_COREGRAPHICS: case VM_MEMORY_COREGRAPHICS_SHARED: case VM_MEMORY_COREGRAPHICS_BACKINGSTORES: return "Core Graphics";
    case VM_MEMORY_LAYERKIT: return "Core Animation";
    case VM_MEMORY_CGIMAGE: return "CGImage";
    case VM_MEMORY_IMAGEIO: return "ImageIO";
    case VM_MEMORY_ATS: return "fonts (ATS)";
    case VM_MEMORY_DYLD: case VM_MEMORY_DYLD_MALLOC: return "dyld";
    case VM_MEMORY_GLSL: return "GLSL";
    case VM_MEMORY_SQLITE: return "SQLite";
    case VM_MEMORY_LIBDISPATCH: return "libdispatch";
    case VM_MEMORY_OS_ALLOC_ONCE: return "the system's once-allocations";
    case 0: return NULL;
    case CORE_TAG: return "the core's, no name";
    default: {
        /* (By its number: what iOS's own libraries tag their memory with is not all in the SDK's list.) */
        char n[16];
        const char *named;
        snprintf(n, sizeof(n), "%u", tag);
        named = map_name(n, "(memory of that tag)");
        return named ? named : "others with a tag";
    }
    }
}

typedef struct {
    vm_address_t at;
    u64 size;
    const char *label;
    u32 count;
} map_run;

typedef struct {
    map_run *runs;
    int nruns, max, holes[6];
    u64 free_bytes;
    vm_address_t prev_end;
} map_ctx;

static const char *region_label(vm_address_t at, vm_size_t size, const vm_region_submap_short_info_data_64_t *info)
{
    const char *label;
    Dl_info dl;
    u32 i;
    for (i = 0; i < RESERVES; i++)
        if (g_reserves[i].at && (vm_address_t)g_reserves[i].at <= at && at < (vm_address_t)g_reserves[i].at + ((vm_size_t)g_reserves[i].mb << 20))
            return "the addresses kept in reserve";
    if (info->is_submap) return "the system's shared libraries (the shared cache)";
    if (g_map_whose && (label = g_map_whose((const void *)at, (size_t)size)) != NULL) {
        /* (A view the core made: of which file, where the kernel says.) */
        char path[1024], kind[72];
        const char *named;
        if (info->external_pager && mg_sys_region_filename((uint32_t)at, path, sizeof(path)) > 0) {
            snprintf(kind, sizeof(kind), "(%s)", label);
            if ((named = map_name(path, kind)) != NULL) return named;
        }
        return label;
    }
    if (dladdr((const void *)at, &dl) && dl.dli_fname && (label = map_name(dl.dli_fname, "(image)")) != NULL) return label;
    if (info->external_pager) {
        char path[1024];
        /* (Its 64-bit argument laid out as iOS lays it out: host/darwin/mg_darwin_sys.c.) */
        if (mg_sys_region_filename((uint32_t)at, path, sizeof(path)) > 0 && (label = map_name(path, "(view)")) != NULL) return label;
        /* (A file with no name any more, or a device's memory: IOSurface's, a decoder's. Its tag says whose.) */
        {
            static char other[256][44];
            char *const l = other[info->user_tag & 255];
            if (!l[0]) snprintf(l, sizeof(other[0]), "views of files or a device's, tag %u", (unsigned)(info->user_tag & 255));
            return l;
        }
    }
    if ((label = tag_label(info->user_tag)) != NULL) {
        if (info->user_tag == CORE_TAG && info->protection == VM_PROT_NONE) return "the core's, no name, no access";
        return label;
    }
    /* (Memory shared by a Mach memory entry -- the core's ashmem and memfd, shared mappings of no file -- apart from private.) */
    if (info->share_mode == SM_SHARED || info->share_mode == SM_TRUESHARED || info->share_mode == SM_SHARED_ALIASED)
        return info->protection == VM_PROT_NONE ? "shared memory, no access" : "shared memory";
    if (info->share_mode != SM_PRIVATE && info->share_mode != SM_EMPTY) {
        /* (By how it is shared, by number: copy-on-write 1, aliased 6.) */
        char n[16];
        const char *named;
        snprintf(n, sizeof(n), "%u", (unsigned)info->share_mode);
        named = map_name(n, "(others of that share mode)");
        if (named) return named;
    }
    return info->protection == VM_PROT_NONE ? "others, no access" : "others";
}

static bool map_region(vm_address_t at, vm_size_t size, const vm_region_submap_short_info_data_64_t *info, void *ctx)
{
    map_ctx *c = (map_ctx *)ctx;
    const char *label;
    if (at > c->prev_end) {
        const u64 gap = at - c->prev_end, mb = gap >> 20;
        c->free_bytes += gap;
        c->holes[mb < 1 ? 0 : mb < 4 ? 1 : mb < 16 ? 2 : mb < 64 ? 3 : mb < 256 ? 4 : 5]++;
        if (gap >= 65536 && c->nruns < c->max) {
            c->runs[c->nruns].at = c->prev_end;
            c->runs[c->nruns].size = gap;
            c->runs[c->nruns].label = NULL;
            c->runs[c->nruns].count = 1;
            c->nruns++;
        }
    }
    c->prev_end = at + size;
    label = region_label(at, size, info);
    if (c->nruns && c->runs[c->nruns - 1].label == label && c->runs[c->nruns - 1].at + c->runs[c->nruns - 1].size == at) {
        c->runs[c->nruns - 1].size += size;
        c->runs[c->nruns - 1].count++;
    } else if (c->nruns < c->max) {
        c->runs[c->nruns].at = at;
        c->runs[c->nruns].size = size;
        c->runs[c->nruns].label = label;
        c->runs[c->nruns].count = 1;
        c->nruns++;
    }
    return true;
}

static void map_line_add(char *line, size_t cap, size_t *used, const char *item)
{
    const char *text = item;
    if (*used + strlen(item) >= cap - 1) {
        mg_info("addresses:   %s", line);
        line[0] = 0;
        *used = 0;
        if (item[0] == ';') text = item + 2;
    }
    memcpy(line + *used, text, strlen(text) + 1);
    *used += strlen(text);
}

/*
 * What holds the addresses, by kind (mg_host.h), as Mach says it region by region: the images -- the shared cache of the
 * system's libraries (a submap) and what dyld loaded --, the views of files and the memory shared by a Mach memory entry, and
 * the private memory, committed where it has access and reserved where it has none. Mach has no allocation as Windows has
 * one (VirtualAlloc's, of one base however its pages' access is set since): part of a region given another access becomes a
 * region of its own, the second beginning in their object where the first ends (an anonymous region begins at 0 as it is
 * made). So an allocation here is a run of private regions side by side of one tag, each beginning in its object where the
 * one before it ends -- Mach joins no two of more than 128 KB of their own. Its owner as `whose` names it; else a thread's
 * stack or the system's memory by its tag (malloc's, IOKit's, Core Animation's); else none: the core's memory of no owner,
 * among which the allocations of exactly 1 MB no one has are counted (Windows' segment heap's there). The stacks of the
 * program's header are Windows' alone: none here.
 */
#define CENSUS_OWNERS 6
typedef struct census_size {
    u32 kb, count;
    struct { const char *whose; u32 count; } by[CENSUS_OWNERS];
} census_size;

typedef struct census_ctx {
    mg_host_address_kinds *k;
    mg_address_whose_fn whose;
    census_size *seen;
    int nseen, max;
    u64 images, views, priv, priv_reserved, others_1mb_reserved;
    /* The allocation being added up: where it begins and ends, its bytes and those of no access, its tag and object, and where in that the next region would go on. */
    vm_address_t base, end;
    u64 size, reserved, next_offset;
    unsigned tag;
    u32 object;
} census_ctx;

/* (Kept from one census to the next under g_map_lock: a census may be asked for on a thread of a small stack.) */
static census_size g_census_seen[192];

static void census_owner(census_size *s, const char *whose)
{
    int i;
    for (i = 0; i < CENSUS_OWNERS && s->by[i].count && s->by[i].whose != whose; i++) {}
    if (i == CENSUS_OWNERS) return;
    s->by[i].whose = whose;
    s->by[i].count++;
}

/* The allocation added up so far counted by its size, with its owner. */
static void census_close(census_ctx *c)
{
    const char *owner;
    u32 kb;
    int i;
    if (!c->size) return;
    owner = c->whose ? c->whose((const void *)c->base, (size_t)c->size) : NULL;
    if (!owner && c->tag && c->tag != CORE_TAG) owner = tag_label(c->tag);
    if (!owner && c->size == ((u64)1 << 20)) {
        c->k->others_1mb++;
        c->others_1mb_reserved += c->reserved;
    }
    kb = (u32)(c->size >> 10);
    for (i = 0; i < c->nseen && c->seen[i].kb != kb; i++) {}
    if (i == c->nseen && c->nseen < c->max) {
        memset(&c->seen[i], 0, sizeof(c->seen[i]));
        c->seen[c->nseen++].kb = kb;
    }
    if (i < c->nseen) {
        c->seen[i].count++;
        census_owner(&c->seen[i], owner);
    }
    c->size = 0;
}

static bool census_region(vm_address_t at, vm_size_t size, const vm_region_submap_short_info_data_64_t *info, void *ctx)
{
    census_ctx *c = (census_ctx *)ctx;
    Dl_info dl;
    if (info->is_submap || (dladdr((const void *)at, &dl) && dl.dli_fname)) {
        census_close(c);
        c->images += size;
        return true;
    }
    if (info->external_pager || info->share_mode == SM_SHARED || info->share_mode == SM_TRUESHARED || info->share_mode == SM_SHARED_ALIASED) {
        census_close(c);
        c->views += size;
        return true;
    }
    if (info->protection == VM_PROT_NONE) c->priv_reserved += size;
    else c->priv += size;
    if (c->size && at == c->end && info->user_tag == c->tag && info->offset == c->next_offset &&
        (info->object_id == c->object || !info->object_id || !c->object)) {
        /* (The same allocation, another access: the object it has, where the part before it had none yet.) */
        if (!c->object) c->object = info->object_id;
    } else {
        census_close(c);
        c->base = at;
        c->tag = info->user_tag;
        c->object = info->object_id;
        c->reserved = 0;
    }
    c->size += size;
    c->end = at + size;
    c->next_offset = info->offset + size;
    if (info->protection == VM_PROT_NONE) c->reserved += size;
    return true;
}

bool mg_host_address_census(mg_host_address_kinds *k, mg_address_whose_fn whose)
{
    census_ctx c;
    int i, j, o;
    memset(k, 0, sizeof(*k));
    memset(&c, 0, sizeof(c));
    c.k = k;
    c.whose = whose;
    c.seen = g_census_seen;
    c.max = (int)MG_COUNT(g_census_seen);
    pthread_mutex_lock(&g_map_lock);
    walk_regions(census_region, &c);
    census_close(&c);
    k->images_mb = (u32)(c.images >> 20);
    k->views_mb = (u32)(c.views >> 20);
    k->private_mb = (u32)(c.priv >> 20);
    k->private_reserved_mb = (u32)(c.priv_reserved >> 20);
    k->others_1mb_reserved_mb = (u32)(c.others_1mb_reserved >> 20);
    /* The four sizes that hold the most, and of each the owners with the most of them (none named: NULL), as Windows' census. */
    for (j = 0; j < 4 && c.nseen; j++) {
        int best = -1;
        for (i = 0; i < c.nseen; i++)
            if (c.seen[i].count && (best < 0 || (u64)c.seen[i].kb * c.seen[i].count > (u64)c.seen[best].kb * c.seen[best].count)) best = i;
        if (best < 0) break;
        k->sizes[j].kb = c.seen[best].kb;
        k->sizes[j].count = c.seen[best].count;
        for (o = 0; o < MG_ADDRESS_OWNERS; o++) {
            int top = -1, b;
            for (b = 0; b < CENSUS_OWNERS; b++)
                if (c.seen[best].by[b].count && (top < 0 || c.seen[best].by[b].count > c.seen[best].by[top].count)) top = b;
            if (top < 0) break;
            k->sizes[j].by[o].whose = c.seen[best].by[top].whose;
            k->sizes[j].by[o].count = c.seen[best].by[top].count;
            c.seen[best].by[top].count = 0;
        }
        c.seen[best].count = 0;
        k->nsizes = j + 1;
    }
    pthread_mutex_unlock(&g_map_lock);
    return true;
}

static void malloc_site_said(const char *line) { mg_info("addresses:   malloc %s", line); }

void mg_host_address_map(const char *why, bool always)
{
    map_ctx c;
    vm_address_t end;
    /* (Each line with its "addresses:   " within the log's 1024 characters.) */
    char line[1000];
    size_t used = 0;
    static struct { const char *label; u64 size; } owners[256];   /* (under g_map_lock; 64 left the largest out where they came late) */
    int nowners = 0, i, k;
    pthread_mutex_lock(&g_map_lock);
    if (!always) {
        const u64 now = mg_time_monotonic_ns();
        if ((g_map_said_at && now - g_map_said_at < 30000000000ull) || ++g_maps_said > 6) {
            pthread_mutex_unlock(&g_map_lock);
            return;
        }
        g_map_said_at = now;
    }
    memset(&c, 0, sizeof(c));
    c.max = 4096;
    c.prev_end = 0x1000;
    c.runs = (map_run *)calloc((size_t)c.max, sizeof(*c.runs));
    if (!c.runs) {
        pthread_mutex_unlock(&g_map_lock);
        return;
    }
    end = walk_regions(map_region, &c);
    mg_info("addresses, %s: %u MB free in holes of <1 MB %d, 1-4 MB %d, 4-16 MB %d, 16-64 MB %d, 64-256 MB %d, more %d, below %08lx where "
            "the regions end; the map, from the bottom up (address, MB, whose; \"free\" a stretch no one has, xN regions side by side):",
            why ? why : "asked for", (unsigned)(c.free_bytes >> 20), c.holes[0], c.holes[1], c.holes[2], c.holes[3], c.holes[4], c.holes[5],
            (unsigned long)end);
    line[0] = 0;
    for (i = 0; i < c.nruns; i++) {
        char item[160];
        const map_run *r = &c.runs[i];
        snprintf(item, sizeof(item), "%s%08lx %.1f %s", used ? "; " : "", (unsigned long)r->at, (double)r->size / 1048576.0,
                 r->label ? r->label : "free");
        if (r->label && r->count > 1) {
            size_t n = strlen(item);
            snprintf(item + n, sizeof(item) - n, " x%u", (unsigned)r->count);
        }
        map_line_add(line, sizeof(line), &used, item);
        /* And what each owner holds in all, for the line after the map. */
        if (r->label) {
            for (k = 0; k < nowners && owners[k].label != r->label; k++) {}
            if (k < nowners) owners[k].size += r->size;
            else if (nowners < (int)MG_COUNT(owners)) {
                owners[nowners].label = r->label;
                owners[nowners].size = r->size;
                nowners++;
            }
        }
    }
    if (used) mg_info("addresses:   %s", line);
    if (c.nruns == c.max) mg_info("addresses:   (the map ends here: more than %d runs)", c.max);
    /* The owners, the most first. */
    for (i = 1; i < nowners; i++)
        for (k = i; k > 0 && owners[k - 1].size < owners[k].size; k--) {
            const char *l = owners[k].label;
            const u64 sz = owners[k].size;
            owners[k] = owners[k - 1];
            owners[k - 1].label = l;
            owners[k - 1].size = sz;
        }
    line[0] = 0;
    used = 0;
    for (i = 0; i < nowners; i++) {
        char item[120];
        snprintf(item, sizeof(item), "%s%s %.1f", used ? "; " : "", owners[i].label, (double)owners[i].size / 1048576.0);
        if (!i) mg_info("addresses: by whose, MB, the most first:");
        map_line_add(line, sizeof(line), &used, item);
    }
    if (used) mg_info("addresses:   %s", line);
    {
        /* And of malloc's regions how much is in blocks (all its zones: the core's own allocations, mg_alloc, are among them). */
        malloc_statistics_t st;
        memset(&st, 0, sizeof(st));
        malloc_zone_statistics(NULL, &st);
        mg_info("addresses: iOS's malloc (the core's own blocks among them): %.1f MB in %u blocks, of %.1f MB its regions have taken; "
                "the most in blocks so far %.1f MB", (double)st.size_in_use / 1048576.0, (unsigned)st.blocks_in_use,
                (double)st.size_allocated / 1048576.0, (double)st.max_size_in_use / 1048576.0);
    }
    {
        u32 in_blocks = 0, blocks = 0, taken = 0;
        mg_darwin_malloc_held(&in_blocks, &blocks, &taken);
        if (blocks) mg_info("addresses: of it packed (host/darwin/mg_darwin_malloc.c): %.1f MB in %u blocks on %.1f MB of addresses", (double)in_blocks / 1048576.0,
                            (unsigned)blocks, (double)taken / 1048576.0);
        mg_darwin_malloc_zones(malloc_site_said);
        mg_darwin_malloc_sites(malloc_site_said, 40);
    }
    free(c.runs);
    pthread_mutex_unlock(&g_map_lock);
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

void mg_random(void *buf, size_t n) { arc4random_buf(buf, n); }

/*
 * The compiler turns pow(10, x) into __exp10(x) for an iOS 7 target and later, which the core's triple says (iOS 9, for
 * its thread-locals: tools/ios-env.sh); iOS 6's libSystem has no __exp10, and a program that imports it does not load
 * there. So the core has its own, which the linker binds first. pow is reached through a pointer, so that the compiler
 * cannot make it __exp10 again here.
 */
double __exp10(double x);
float __exp10f(float x);
static double (*volatile g_pow)(double, double) = pow;
static float (*volatile g_powf)(float, float) = powf;
double __exp10(double x) { return g_pow(10.0, x); }
float __exp10f(float x) { return g_powf(10.0f, x); }

int mg_host_d3d11_hardware_level(void) { return 0; }

void mg_host_print(const char *line)
{
    fputs(line, stderr);
    fputc('\n', stderr);
}

const char *mg_host_name(void) { return "ios-arm"; }

/* A path's own descriptor plus one, as a foreign path's owner hands one out (mg_host.h): the tests' stand-in of the shell's storage. */
void *mg_host_open_handle(const char *path, int flags, int kind, int *err)
{
    int o = O_RDONLY, fd;
    if (kind == MG_FOREIGN_DIR) {
        o = O_RDONLY;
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

#endif /* __APPLE__ */

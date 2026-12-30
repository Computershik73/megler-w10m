/*
 * Libraries' code shared between their copies.
 *
 * An app's processes are scopes of its one Windows process here (megler.Processes), each with copies of its own of the
 * libraries it loads: Microsoft Edge's renderer runs in processes of its own, and each copy of its libchrome.so was some
 * 230 MB of private memory -- its 222 MB image committed read-write, read from the APK, patched and protected. Two
 * renderers and the browser came to 2.01 GB on a Lumia 950 XL, and Windows ended the app for being over its limit.
 *
 * What a copy of a library holds that is the same in every copy is its code and its read-only data: the PT_LOADs that are
 * not writable, as the patcher leaves them. So the span of the image those hold, from its first page up to the view's
 * granule (MG_VIEW_GRANULE: Windows' 64 KB) below its first writable page -- [tlo, thi) -- is a section's (mg_section), a
 * "text", and every copy maps views of it at its own address (mg_section_map_private): copy-on-write, so that a page an app
 * writes into (an inline hook) becomes its own, as Linux's MAP_PRIVATE has it. Only what relocation and the process write
 * is private: the writable segments, the pages past the span, the islands.
 *
 * The first copy is patched as before -- in a reservation of the span of its own, its segments read in, mg_patch_segment
 * over its code -- but at once, before relocation (which writes nothing into the span: a library with text relocations
 * keeps its private copy). Then the patch is recorded against the file: the bytes it changed (the edits); 32-bit ARM's
 * words that hold an address of the library's own (mg_patch_abs: a rewritten PLT entry's thunk, a far piece's way back),
 * which differ from copy to copy; the islands' code the patch made, its traps and its counts. The text is made of that
 * copy's span, and the span is swapped for the text's views. A copy loaded later in another scope with the same bytes --
 * its APK's path, the entry's CRC-32 and size, the same layout and the patcher's same flags -- maps the views and is not
 * patched: its islands are the first copy's, the words of addresses of its own moved by the distance between the two
 * (each such granule of the span is private to every copy, and filled so), its traps the first copy's moved likewise.
 *
 * Patched code is the same in every copy because the patcher writes nothing that depends on where a copy is, but for
 * those words: a thread-pointer read made a branch to the island is relative, and the island is at the same distance in
 * every copy (the layout is the file's); a system call's piece and a read of CTR_EL0 likewise; the core's own addresses
 * (mg_arm64_syscall_entry, mg_stub_svc_entry) are the same for every copy of one process. The islands' stubs for imports
 * nothing provides are relocation's, made after the patch: each copy makes its own.
 *
 * Windows 10 Mobile 1703 (15254) has no placeholders and no MapViewOfFile3: a view goes only where nothing is reserved,
 * and part of a reservation cannot be given back. So a copy's addresses are reserved in parts from the start: found as
 * one range (mg_mem_reserve_lasting), given back, and taken again at once as the island below, the span, and the rest --
 * again elsewhere should another thread take some of the range meanwhile. A copy that is placed (android_dlopen_ext into
 * the app's own reservation, Chromium's linker on 32-bit Android) keeps its private copy: the app's reservation is not
 * the loader's to cut.
 *
 * The flag ld-private-copies keeps every copy private, as before, to compare.
 *
 * And what the first copy's patch found is kept on disk for the app's next start (32-bit ARM; "a text's record on disk",
 * below): that start's first copy is made of the record as another scope's copy is made of a text in the process.
 *
 * A library that lies in its file as it is to lie in memory -- an APK's stored entry, a file of its own -- needs no section: the
 * views are the file's, and a copy's own are only the pages the patch writes into ("straight from the file", below).
 *
 * And on BlackBerry 10 (QNX) no text is a section's. Only a file's pages may be run there, not shared memory's, so the section
 * was a file: made as large as the text, which QNX's file system does by writing it full of zeros -- 6 s for the 69 MB of the WebView's
 * library, at every start that showed a page --, and then a signal, a read, a write and two changes of access for what was touched.
 * A library is shown straight from its file, or copied whole with its patch, all of its granules the copy's own: where it does not lie
 * in its file as in memory, and where the host keeps the file in memory (the Android root's, mg_ram_files_root: 20 ms for the 4.7 MB
 * of libart.so), up to WHOLE_MOST of it. And such a copy, the same at each start of each app, is made once and then shown from a file of
 * its own (span_show, below).
 */
#include "mg_ld_internal.h"

#include <stdio.h>

#include "../mg_core.h"
#include "../bionic/mg_bionic.h"
#include "../host/mg_host.h"

#define G ((mg_addr)MG_VIEW_GRANULE)

typedef struct text_edit {
    mg_addr va;                 /* by address from base */
    u32 len, at;                /* its bytes in pool */
} text_edit;

typedef struct text_seg {
    mg_addr vaddr, filesz, memsz;
    u64 offset;
} text_seg;

struct mg_ld_text {
    mg_ld_text *next;
    /* what it is: the library's file name, the file it is or is in, the entry's CRC-32 and size; the patcher's flags */
    char *name, *path;
    u32 crc, env;
    u64 file_size, stamp;
    /* the layout a copy has, which the edits and the islands are of */
    mg_addr vmin, vmax, tlo, thi;
    size_t map_size, below, isl;
    mg_addr base0;              /* the first copy's base: the addresses of its own that the edits and the islands hold are its */
    text_seg *segs;             /* its PT_LOADs that are not writable */
    int nsegs;
    text_edit *edits;           /* the patch's bytes over the file's, by address, ascending */
    u32 nedits;
    u8 *pool;
    mg_addr *abs;               /* 32-bit ARM: words of the image (by address from base) holding an address of the copy's own */
    u32 nabs;
    u8 *island[2];              /* the islands' code the patch made */
    size_t island_len[2];
    u32 *island_abs[2];         /* offsets of words there holding an address of the copy's own */
    u32 nisland_abs[2];
    mg_addr *svc;               /* traps the patch recorded, by address from base (bit 0: Thumb) */
    i8 *svc_reg;                /* and each one's register: a thread-pointer read's trap's (arm/mg_patch.c), -1 a system call's */
    u32 nsvc;
    u8 *packed;                 /* x86: the first copy's pages of code it unpacks as it runs (mg_lib's packed), as many bytes as npacked */
    size_t npacked;
    mg_ld_stats stats;          /* what the patch did */
    /* per page of the span: its access (0: no segment's, MG_PROT_R, MG_PROT_RX); per granule: one with words of a copy's own */
    size_t pages, granules;
    u8 *prot, *own;
    mg_section *sec;
    u64 sec_size;
    /*
     * Straight from the file: its section, NULL where the text is not shown so; per granule, whether its views are the file's (shown)
     * and, for one of the others that is no copy's own, which of the section's it is (slot); per page, whether the patch
     * writes into it (edited).
     */
    mg_section *of_file;
    u8 *shown, *edited;
    u32 *slot;
    size_t nshown, nedited;
    bool kept;                  /* its patch may be kept on disk for the next start (record_save) */
    int users, first_scope;
    bool keyed;                 /* known by its file and CRC-32: another copy may find it */
    bool recorded;              /* made of its record on disk: no copy in this process was patched */
    u64 sum;                    /* that record's, or the one made of it here (record_save); 0: there is none */
    /*
     * Filled as touched: the file its pages are read from again (its own handle, from where the library's bytes begin in
     * it), which of them the section holds, the lock a fill and a copy's page given its access are made under (never one
     * of the loader's), the writable view fills go through (a granule kept mapped), what could not be read.
     */
    bool demand;
    bool no_section_write;      /* the host writes no section without a view (mg_section_write): fills go through the window */
    u8 *page_buf;               /* a page made here before it is written into the section (fill_page) */
    mg_file *file;
    u64 file_at;
    u8 *filled;
    size_t nfilled;
    mg_lock lock;
    u8 *win;
    void *win_base;
    u64 win_off;
    size_t win_size;
    volatile i32 failures;
};

static mg_lock g_texts_lock = MG_LOCK_INIT;
static mg_ld_text *g_texts;
static volatile i32 g_private_wanted = -1;

static bool private_wanted(void)
{
    if (g_private_wanted < 0) g_private_wanted = mg_flag("ld-private-copies") ? 1 : 0;
    return g_private_wanted > 0;
}

static bool bit(const u8 *bits, size_t i) { return (bits[i >> 3] >> (i & 7)) & 1; }
static void bit_set(u8 *bits, size_t i) { bits[i >> 3] |= (u8)(1u << (i & 7)); }

/*
 * Whether a text may be filled as touched, beside its library's being one that can be read again: not under the flag
 * ld-no-demand; not on x86_64 Windows, where a fault's records are laid right below rsp, over the 128 bytes of System V's
 * red zone that a leaf function of the app's keeps its locals in (its fault on a page of code or data not filled yet would
 * have overwritten them); not for a library of Go's, whose goroutines run on stacks of a few kilobytes that a fault's
 * records do not fit below (Windows lays them there; host/mg_host_win32.c, mg_core.c). Those are filled whole when made.
 */
static volatile i32 g_no_demand = -1, g_test_demand;
void mg_ld_text_test_demand(bool on) { g_test_demand = on ? 1 : 0; }
static const char *demand_refused(const mg_lib *lib)
{
    if (g_test_demand) return NULL;
    if (g_no_demand < 0) g_no_demand = mg_flag("ld-no-demand") ? 1 : 0;
    if (g_no_demand > 0) return "the flag ld-no-demand";
    if (MG_ARCH_X86_64 && MG_HOST_WINDOWS) return "x86_64 Windows lays a fault's records over the red zone";
    if (mg_ld_lib_is_go(lib)) return "a library of Go's, whose goroutines' stacks a fault's records do not fit below";
    return NULL;
}

/* ------------------------------------------------------------------ where the texts are */

/*
 * The spans of the copies of texts filled as touched, for the fault handler: read with no lock (a thread may fault anywhere,
 * holding anything), written under g_ranges_lock -- an entry's library and low end before its high end, and taken out high
 * end first, so that a reader never sees half of one.
 */
enum { RANGES = 1024 };
static struct {
    volatile mg_addr lo, hi;
    mg_lib *volatile lib;
} g_ranges[RANGES];
static volatile i32 g_nranges;
static mg_lock g_ranges_lock = MG_LOCK_INIT;

static bool range_add(mg_lib *lib)
{
    i32 n, i;
    bool ok = false;
    /* (Only at its own address: a span listed before the copy's base is known would be listed from 0.) */
    if (!lib->base) return false;
    mg_lock_acquire(&g_ranges_lock);
    n = g_nranges;
    for (i = 0; i < n && g_ranges[i].hi; i++) { }
    if (i < RANGES) {
        g_ranges[i].lib = lib;
        g_ranges[i].lo = (mg_addr)(lib->base + lib->tlo);
        mg_atomic_add(&g_nranges, 0);      /* (a full barrier) */
        g_ranges[i].hi = (mg_addr)(lib->base + lib->thi);
        if (i == n) mg_atomic_add(&g_nranges, 1);
        ok = true;
    }
    mg_lock_release(&g_ranges_lock);
    return ok;
}

static void range_remove(mg_lib *lib)
{
    i32 n, i;
    mg_lock_acquire(&g_ranges_lock);
    n = g_nranges;
    for (i = 0; i < n; i++)
        if (g_ranges[i].lib == lib && g_ranges[i].hi) {
            g_ranges[i].hi = 0;
            mg_atomic_add(&g_nranges, 0);  /* (a full barrier) */
            g_ranges[i].lo = 0;
            g_ranges[i].lib = NULL;
        }
    mg_lock_release(&g_ranges_lock);
}

/* The next copy from entry *from on whose span meets [a, b); NULL past the last. */
static mg_lib *range_next(mg_addr a, mg_addr b, i32 *from)
{
    i32 n = g_nranges, i;
    for (i = *from; i < n; i++) {
        mg_addr lo = g_ranges[i].lo, hi = g_ranges[i].hi;
        if (hi && a < hi && b > lo) {
            mg_lib *lib = g_ranges[i].lib;
            /* (An entry taken or let go of meanwhile: what was read may be one end of each of two spans. Read again, past a full barrier.) */
            mg_atomic_add(&g_nranges, 0);
            if (g_ranges[i].lo != lo || g_ranges[i].hi != hi || g_ranges[i].lib != lib) {
                i--;
                continue;
            }
            *from = i + 1;
            if (lib) return lib;
        }
    }
    *from = n;
    return NULL;
}

static bool pages_new(mg_lib *lib, mg_ld_text *t);
static void pages_drop(mg_lib *lib);

/* ------------------------------------------------------------------ straight from the file */

/*
 * Views of the library's file in place of a section its bytes are copied into. A section of the pagefile's is charged to the app
 * whole as it is made, filled or not, and Windows 10 Mobile ends an app by what it is charged: Viber's libraries were 89 MB
 * of the 286 it used on a Lumia 735, whose limit is 390 (195 in the background), with 33 of them filled (0.1.0.989); and
 * each page of those was filled at a fault of its own, read and copied and given its access. A view of a file is charged
 * nothing: its pages are the file's, brought in by the system as they are touched, several at a time, and dropped without being
 * written anywhere when memory is short -- as Linux's linker has a library mapped.
 *
 * So a granule of the span whose pages lie in the file as they are to lie in memory is a view of the file (mg_section_of_file), and
 * of its pages only those the patch writes into are the copy's own: made writable, which makes a page of such a view a copy
 * as it is written, the patch's bytes and the copy's own addresses put in, and made code again (edit_pages). As the copy is mapped,
 * before any of its code runs, not at their first touch as a section's pages are filled: the patch writes words that code on
 * another page reads -- a rewritten PLT entry at a page's end loads its thunk's address from the next --, and while one thread
 * made such a page another would read the file's own word there and jump to it. They are few: 394 of libart.so's 1188, 7 of the
 * 17283 of the WebView's library.
 *
 * A view begins on 64 KB in the file as well as in memory, while an APK keeps a library on a page's edge. So the image is not put
 * on a granule's edge but as far from one as its bytes lie from one in the file (straight_lead, mg_lib's lead), and the span is
 * what lies between the first such edge in it and the last: the pages before it are the copy's own memory, as those after it always were.
 * Its read-only segments may lie at several distances (lld puts each a page further on than the file has it): the file is shown
 * where most of their bytes are, and the rest has a section, of its own size, filled as touched as without the file's views.
 *
 * What cannot be: a library deflated in its APK, or stored there off a page's edge; a host that makes no such section. The flag
 * ld-no-file-views leaves it out.
 */
static volatile i32 g_straight = -1;
void mg_ld_text_test_straight(int on) { g_straight = on; }

static bool straight_wanted(const lib_source *src)
{
    if (g_straight < 0) g_straight = mg_flag("ld-no-file-views") ? 0 : 1;
    return g_straight > 0 && src->refill && src->path && !src->file && src->at % MG_PAGE == 0;
}

/* How far past a granule's edge the image is to begin for its file to be shown there: as most of its read-only segments' bytes lie in it. */
static mg_addr straight_lead(const mg_lib *lib, const lib_source *src)
{
    u64 most = 0;
    mg_addr lead = 0;
    int i, k;
    if (G == MG_PAGE || !straight_wanted(src)) return 0;   /* (POSIX: a view begins on any page.) */
#define LEAD_OF(p) ((mg_addr)(src->at + (p)->p_offset - (p)->p_vaddr + lib->vmin) & (G - 1))
    for (i = 0; i < lib->phnum; i++) {
        const ElfW(Phdr) *p = &lib->phdr[i];
        u64 n = 0;
        if (p->p_type != PT_LOAD || (p->p_flags & PF_W) || LEAD_OF(p) % MG_PAGE) continue;
        for (k = 0; k < lib->phnum; k++) {
            const ElfW(Phdr) *q = &lib->phdr[k];
            if (q->p_type == PT_LOAD && !(q->p_flags & PF_W) && LEAD_OF(q) == LEAD_OF(p)) n += q->p_filesz;
        }
        if (n > most) {
            most = n;
            lead = LEAD_OF(p);
        }
    }
#undef LEAD_OF
    return lead;
}

/* (With the flag ld-no-file-views the sections are there on QNX too, as they were: to compare, and for the tests of them.) */
static bool no_sections(void) { return MG_CODE_ONLY_OF_FILES && g_straight != 0; }

enum { WHOLE_MOST = 16 << 20 };
static bool whole_copy(const mg_lib *lib, const lib_source *src)
{
    return no_sections() && src->fh && mg_file_in_memory(src->fh) && lib->thi - lib->tlo <= WHOLE_MOST;
}

/* The text's own granules all of them: a copy of the library's own, whole, with the text's edits. */
static void own_all(mg_ld_text *t)
{
    memset(t->own, 0xFF, t->granules / 8 + 1);
    t->sec_size = 0;
}

/* ------------------------------------------------------------------ the span */

bool mg_ld_text_span(mg_lib *lib, const lib_source *src)
{
    mg_addr first_rw = lib->vmax, end_ro = lib->vmin, lead, whole, before;
    bool first_ro = false, exec_rw = false;
    int i;
    lib->tlo = lib->thi = lib->lead = 0;
    for (i = 0; i < lib->phnum; i++) {
        const ElfW(Phdr) *p = &lib->phdr[i];
        mg_addr lo, hi;
        if (p->p_type != PT_LOAD) continue;
        lo = MG_ALIGN_DOWN(p->p_vaddr, MG_PAGE);
        hi = MG_ALIGN_UP(p->p_vaddr + p->p_memsz, MG_PAGE);
        if (lo == lib->vmin && !(p->p_flags & PF_W)) first_ro = true;
        if ((p->p_flags & PF_W) && (p->p_flags & PF_X)) exec_rw = true;
        if ((p->p_flags & PF_W) && lo < first_rw) first_rw = lo;
        if (!(p->p_flags & PF_W) && hi > end_ro) end_ro = hi;
    }
    if (!first_ro || exec_rw) return false;
    /*
     * (Up to the granule's edge at or below the first writable page, and no further than the read-only segments reach; from the
     * edge at or above the image's first page: `whole` is the granules' bytes from the edge below that page, `before` those up to
     * the edge above it.)
     */
    if (end_ro < first_rw) first_rw = end_ro;
    lead = straight_lead(lib, src);
    whole = MG_ALIGN_DOWN(first_rw - lib->vmin + lead, G);
    before = MG_ALIGN_UP(lead, G);
    if (whole <= before) return false;
    lib->lead = lead;
    lib->tlo = lib->vmin + (before - lead);
    lib->thi = lib->vmin + (whole - lead);
    return true;
}

/* ------------------------------------------------------------------ texts */

/*
 * Whether two paths name one file as the APKs' are spelled here: the app's own (mg_ld_add_apk) and a scope's service APK
 * (mg_fs_host_path) may differ in their slashes, and on Windows in their letters' case.
 */
static bool same_path(const char *a, const char *b)
{
    for (;; a++, b++) {
        char x = *a == '\\' ? '/' : *a, y = *b == '\\' ? '/' : *b;
        if (MG_HOST_WINDOWS && x >= 'A' && x <= 'Z') x = (char)(x - 'A' + 'a');
        if (MG_HOST_WINDOWS && y >= 'A' && y <= 'Z') y = (char)(y - 'A' + 'a');
        if (x != y) return false;
        if (!x) return true;
    }
}

/* (map_size 0: of whatever islands -- how large they are is what is asked then, mg_ld_text_islands.) */
static mg_ld_text *text_find_locked(const char *name, const lib_source *src, u32 env, const mg_lib *lib, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t;
    for (t = g_texts; t; t = t->next)
        if (t->users > 0 && t->keyed && t->crc == src->crc && t->file_size == src->size && t->env == env && !strcmp(t->name, name) &&
            same_path(t->path, src->path) && t->vmin == lib->vmin && t->vmax == lib->vmax && t->tlo == lib->tlo && t->thi == lib->thi &&
            (!map_size || (t->map_size == map_size && t->below == below && t->isl == isl)))
            return t;
    return NULL;
}

mg_ld_text *mg_ld_text_find(mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t;
    if (!src->keyed || !src->path || private_wanted() || !mg_section_code_views()) return NULL;
    mg_lock_acquire(&g_texts_lock);
    t = text_find_locked(lib->name, src, mg_patch_env(lib), lib, map_size, below, isl);
    if (t) t->users++;
    mg_lock_release(&g_texts_lock);
    return t;
}

bool mg_ld_text_wanted(mg_lib *lib, const lib_source *src)
{
    (void)lib;
    /* (Known by its file and CRC-32, so that another copy can find it, or one that can be read again, to be filled as touched;
       and where views of a section run code.) */
    return (src->keyed || src->refill) && src->path && !private_wanted() && mg_section_code_views();
}

static void text_free(mg_ld_text *t)
{
    if (!t) return;
    if (t->win) mg_section_unmap(t->win_base, t->win_size);
    if (t->file) mg_file_close(t->file);
    if (t->sec) mg_section_close(t->sec);
    if (t->of_file) mg_section_close(t->of_file);
    free(t->shown);
    free(t->edited);
    free(t->slot);
    free(t->filled);
    free(t->page_buf);
    free(t->name);
    free(t->path);
    free(t->segs);
    free(t->edits);
    free(t->pool);
    free(t->abs);
    free(t->island[0]);
    free(t->island[1]);
    free(t->island_abs[0]);
    free(t->island_abs[1]);
    free(t->svc);
    free(t->svc_reg);
    free(t->packed);
    free(t->prot);
    free(t->own);
    free(t);
}

/* ------------------------------------------------------------------ what each granule is */

enum { GRANULE_PAGES = MG_VIEW_GRANULE / MG_PAGE };
enum { OF_SECTION, OF_FILE, OF_COPY };      /* a granule's memory: views of the text's section, of the library's file, the copy's own */

static int granule_kind(const mg_ld_text *t, size_t g) { return bit(t->own, g) ? OF_COPY : t->shown && bit(t->shown, g) ? OF_FILE : OF_SECTION; }

static bool own_page(const mg_ld_text *t, size_t i) { return bit(t->own, i / GRANULE_PAGES); }
static bool shown_page(const mg_ld_text *t, size_t i) { return t->shown && bit(t->shown, i / GRANULE_PAGES); }

/* Where in the section page `i` of the span is (a granule of the section's). */
static u64 section_at(const mg_ld_text *t, size_t i)
{
    const size_t g = i / GRANULE_PAGES;
    return (u64)(t->slot ? t->slot[g] : g) * G + (u64)(i % GRANULE_PAGES) * MG_PAGE;
}

/*
 * Whether granule `g` lies in the file, of `size` bytes, as it is to lie in memory: every page of it that is a segment's at one
 * distance from its address (*place), a granule's edge there too, and none past what the file has of its segment (zero there).
 */
static bool granule_shown(const mg_ld_text *t, size_t g, u64 size, i64 *place)
{
    const mg_addr lo = t->tlo + (mg_addr)g * G, hi = lo + G;
    bool any = false;
    int i;
    for (i = 0; i < t->nsegs; i++) {
        const text_seg *s = &t->segs[i];
        const mg_addr a = MG_ALIGN_DOWN(s->vaddr, (mg_addr)MG_PAGE), b = MG_ALIGN_UP(s->vaddr + s->memsz, (mg_addr)MG_PAGE);
        const i64 at = (i64)(t->file_at + s->offset) - (i64)s->vaddr, from = at + (i64)lo;
        if (b <= lo || a >= hi || !s->memsz) continue;
        /* (A view goes no further than the file's last byte on Windows, than its last page elsewhere.) */
        if (from < 0 || from % (i64)G || (u64)from + G > (MG_HOST_WINDOWS ? size : MG_ALIGN_UP(size, (u64)MG_PAGE))) return false;
        if (MG_ALIGN_UP(s->vaddr + s->filesz, (mg_addr)MG_PAGE) < (b < hi ? b : hi) || (any && at != *place)) return false;
        *place = at;
        any = true;
    }
    return any;
}

/* The distance of a granule shown (granule_shown's). */
static i64 granule_place(const mg_ld_text *t, size_t g)
{
    i64 place = 0;
    granule_shown(t, g, (u64)-1 - MG_PAGE, &place);
    return place;
}

/* Whether page `i` of the span is in one allocation of the host's with the page before it, as map_span lays them. */
static bool joined(const mg_ld_text *t, size_t i)
{
    const size_t g = i / GRANULE_PAGES;
    int kind;
    if (i % GRANULE_PAGES) return true;
    kind = granule_kind(t, g);
    return granule_kind(t, g - 1) == kind && (kind != OF_FILE || granule_place(t, g - 1) == granule_place(t, g));
}

static void edited_pages(mg_ld_text *t, mg_addr va, size_t n)
{
    mg_addr a = MG_ALIGN_DOWN(va, (mg_addr)MG_PAGE);
    for (; a < va + n; a += MG_PAGE)
        if (a >= t->tlo && a < t->thi) bit_set(t->edited, (size_t)((a - t->tlo) / MG_PAGE));
}

/*
 * The text's granules shown straight from its file where they can be, the patch known (its edits; the words of a copy's own
 * addresses): those are no copy's own, whatever is in them, and the section is as large as what is left. False, the text as it
 * was, where none can be -- or where the patched pages, which every copy has of its own, are more than three quarters of them, or half
 * where a section would be filled whole at once as well (`eager`).
 */
static bool straight_make(mg_ld_text *t, const lib_source *src, bool eager)
{
    size_t g, i, rest = 0, shown = 0, edited = 0;
    mg_stat st;
    i64 place;
    u32 k;
    if (!straight_wanted(src) || !mg_path_stat(src->path, &st, NULL)) return false;
    /* (A word over two pages could not be put in a page at a time.) */
    for (k = 0; k < t->nabs; k++)
        if (t->abs[k] % MG_PAGE > MG_PAGE - sizeof(mg_addr)) return false;
    t->shown = (u8 *)mg_alloc(t->granules / 8 + 1);
    t->edited = (u8 *)mg_alloc(t->pages / 8 + 1);
    for (g = 0; g < t->granules; g++)
        if (granule_shown(t, g, st.size, &place)) {
            bit_set(t->shown, g);
            shown++;
        }
    for (k = 0; k < t->nedits; k++) edited_pages(t, t->edits[k].va, t->edits[k].len);
    for (k = 0; k < t->nabs; k++) edited_pages(t, t->abs[k], sizeof(mg_addr));
    for (i = 0; i < t->pages; i++)
        if (shown_page(t, i) && bit(t->edited, i)) edited++;
    if (!shown || edited * 4 > shown * GRANULE_PAGES * (eager ? 2 : 3) || !(t->of_file = mg_section_of_file(src->path, true))) {
        free(t->shown);
        free(t->edited);
        t->shown = t->edited = NULL;
        return false;
    }
    t->slot = (u32 *)mg_alloc(t->granules * sizeof(*t->slot));
    for (g = 0; g < t->granules; g++) {
        if (bit(t->shown, g)) t->own[g >> 3] &= (u8)~(1u << (g & 7));
        else if (no_sections()) bit_set(t->own, g);
        else if (!bit(t->own, g)) t->slot[g] = (u32)rest++;
    }
    t->nshown = shown;
    t->nedited = edited;
    t->sec_size = (u64)rest * G;
    return true;
}

/* ------------------------------------------------------------------ addresses */

static bool part_add(mg_lib *lib, u8 *at, size_t size, bool view)
{
    mg_ld_part *grown = (mg_ld_part *)realloc(lib->parts, (size_t)(lib->nparts + 1) * sizeof(*grown));
    if (!grown) return false;
    lib->parts = grown;
    lib->parts[lib->nparts].at = at;
    lib->parts[lib->nparts].size = size;
    lib->parts[lib->nparts].view = view;
    lib->nparts++;
    return true;
}

static void parts_drop(mg_lib *lib, int from)
{
    while (lib->nparts > from) {
        mg_ld_part *p = &lib->parts[--lib->nparts];
        if (p->view) mg_section_unmap(p->at, p->size);
        else mg_mem_release(p->at, p->size);
    }
}

/*
 * The span's granules at `at` as a copy of `t` has them: runs of the text's views -- its section's, its file's -- and runs of granules
 * of its own (words of addresses of its own) reserved and committed. False, with nothing left of them, where a view or a
 * reservation could not be had there.
 */
static bool map_span(mg_lib *lib, mg_ld_text *t, u8 *at)
{
    size_t g = 0, n = t->granules;
    int from = lib->nparts;
    while (g < n) {
        size_t e = g + 1;
        const int kind = granule_kind(t, g);
        u8 *p = at + g * G;
        size_t len;
        while (e < n && joined(t, e * GRANULE_PAGES)) e++;
        len = (e - g) * G;
        if (kind == OF_COPY) {
            if (mg_mem_reserve_at(p, len) != p) goto undo;
            if (!part_add(lib, p, len, false)) {
                mg_mem_release(p, len);
                goto undo;
            }
            if (!mg_mem_commit(p, len, MG_PROT_RW)) goto undo;
        } else {
            const u64 off = kind == OF_FILE ? (u64)(granule_place(t, g) + (i64)(t->tlo + (mg_addr)g * G)) : section_at(t, g * GRANULE_PAGES);
            if (mg_section_map_private(kind == OF_FILE ? t->of_file : t->sec, off, len, p) != p) goto undo;
            if (!part_add(lib, p, len, true)) {
                mg_section_unmap(p, len);
                goto undo;
            }
        }
        g = e;
    }
    return true;
undo:
    parts_drop(lib, from);
    return false;
}

/*
 * Every page of the span its access, a run at a time: what the first copy's segments have (read-only data R, code RX) --
 * the views' pages and the copy's own granules alike; of a text filled as touched, the pages the section has already,
 * those of the file's views, and the copy's own granules (the rest are given theirs as they are touched). Pages of no
 * segment stay no-access. `written`: the library's file may have been written a moment ago (an app that unpacks its own).
 *
 * A run never goes from a view into a run of granules of the copy's own, nor back: they are allocations of their own
 * (map_span), and Windows' VirtualProtect takes one allocation at a time -- a range over a view and private memory is
 * refused whole (mg_mem_protect splits one at its allocations now, for an app's mprotect over both; a run here still stops
 * at one). A run of 32-bit ARM's code went on from the
 * views into its PLT's granule: none of its pages was given its access, the views stayed no-access and the copy's own
 * granule writable, and relocation's first read of the library's symbols ended the app -- Facebook Messenger and every app
 * with a library deflated in its APK (filled whole) on Windows 10 Mobile, 0.1.0.825 (libbreakpad.so). Under the tests'
 * Linux mprotect takes such a range, and nothing showed it.
 */
static bool ready(const mg_ld_text *t, size_t i)
{
    return !t->demand || own_page(t, i) || shown_page(t, i) || bit(t->filled, i);
}

/*
 * A host that maps a file to be run and then refuses its pages the access to be: no library is shown from its file any more in this
 * process, and the one that found it out is mapped again (map_library's caller), its code copied as before. True for such a text.
 *
 * (Not so where there was no memory for the pages the patch writes into, which are charged to the app: the views are as good as before, and
 * copying whole libraries from then on would take the most where there is the least. That load is tried again as it is, a few times, and fails then.)
 */
static volatile i32 g_test_refuse, g_test_no_memory;
void mg_ld_text_test_no_memory(int times) { mg_atomic_xchg(&g_test_no_memory, times); }
void mg_ld_text_test_refuse(bool on) { g_test_refuse = on ? 1 : 0; }

static bool straight_refused(const mg_lib *lib, const mg_ld_text *t)
{
    if (!t->shown) return false;
    g_straight = 0;
    mg_warn("ld: %s: the pages of its file were refused the access its code is to have: libraries' code is copied from now on (as with the flag "
            "ld-no-file-views), and it is mapped again", lib->name);
    return true;
}

/* A page of the file's views that the patch leaves as the file has it. */
static bool as_filed(const mg_ld_text *t, size_t i) { return shown_page(t, i) && !bit(t->edited, i); }

/*
 * Pages of a copy's span, views of the file that the patch writes into, made the copy's own: writable, which makes a page of such a
 * view a copy as it is written, with the patch's bytes and the copy's own addresses in it. Their access is the caller's to give them
 * again.
 */
static void apply_edits(const mg_ld_text *t, mg_addr va, u8 *dst, size_t n, mg_addr delta);

static bool edit_pages(mg_lib *lib, const mg_ld_text *t, size_t first, size_t n)
{
    const mg_addr va = t->tlo + (mg_addr)first * MG_PAGE;
    u8 *at = lib->base + va;
    if (g_test_no_memory > 0 && mg_atomic_add(&g_test_no_memory, -1) >= 0) return false;
    if (!mg_mem_protect_copies(at, n * MG_PAGE)) return false;
    apply_edits(t, va, at, n * MG_PAGE, (mg_addr)lib->base - t->base0);
    mg_icache_flush(at, n * MG_PAGE);
    return true;
}

/* What became of a span's access: as wanted; no memory for the pages the patch writes into; or some page refused what it is to have. */
enum { SPAN_OK, SPAN_NO_MEMORY, SPAN_REFUSED };

static int protect_span(mg_lib *lib, mg_ld_text *t, bool written)
{
    size_t i, e;
    int how = SPAN_OK;
    if (t->demand) mg_lock_acquire(&t->lock);
    for (i = 0; t->shown && i < t->pages; i = e) {
        e = i + 1;
        if (!shown_page(t, i) || !bit(t->edited, i) || !t->prot[i]) continue;
        while (e < t->pages && shown_page(t, e) && bit(t->edited, e) && t->prot[e] && joined(t, e)) e++;
        if (!edit_pages(lib, t, i, e - i)) {
            if (t->demand) mg_lock_release(&t->lock);
            mg_warn("ld: %s: no memory for the %u KB of its code that the patch writes into (error %u)", lib->name, (unsigned)((e - i) * MG_PAGE >> 10),
                    (unsigned)mg_host_last_error());
            return SPAN_NO_MEMORY;
        }
    }
    i = 0;
    while (i < t->pages) {
        size_t k;
        u8 prot = t->prot[i];
        bool on = prot && ready(t, i);
        e = i + 1;
        while (e < t->pages && t->prot[e] == prot && (prot && ready(t, e)) == on && joined(t, e)) e++;
        if (on) {
            u8 *p = lib->base + t->tlo + i * MG_PAGE;
            if ((g_test_refuse && t->shown) || !mg_mem_protect(p, (e - i) * MG_PAGE, prot)) {
                how = SPAN_REFUSED;
            } else {
                /* (The file's own pages the system brings in as it brings in any code; the patched among them are flushed: edit_pages.) */
                if (prot == MG_PROT_RX && (written || !shown_page(t, i))) mg_icache_flush(p, (e - i) * MG_PAGE);
                if (lib->text_seen)
                    for (k = i; k < e; k++) bit_set(lib->text_seen, k);
            }
        }
        i = e;
    }
    if (t->demand) mg_lock_release(&t->lock);
    return how;
}

/* The span given its access; false where the library is to be mapped again. */
static bool span_protected(mg_lib *lib, mg_ld_text *t, bool written)
{
    const int how = protect_span(lib, t, written);
    if (how == SPAN_NO_MEMORY) return false;
    if (how == SPAN_REFUSED) {
        if (straight_refused(lib, t)) return false;
        mg_warn("ld: %s: a page of its code could not be given its access", lib->name);
    }
    return true;
}

/* The copy made one of `t`'s, its base known and the text's views where its span is: in the fault handler's list, where the text is filled as touched. */
static bool text_on(mg_lib *lib, mg_ld_text *t)
{
    if (t && t->demand && (!pages_new(lib, t) || !range_add(lib))) {
        pages_drop(lib);
        return false;
    }
    lib->text = t;
    return true;
}

/*
 * A library placed at lib->map in a reservation of the app's (android_dlopen_ext): Chromium's linker has the browser's library put so, 101 MB in
 * Chrome 159, and each of the browser's processes had a private copy of it, 202 of the 680 MB Chrome used on the HP Elite x3
 * (0.1.0.989). Where the reservation is one of pieces (bionic/mg_libc_mem.c) those the library has to itself are taken out of it
 * (mg_mmap_lend), and hold what they do of any library: what is before the span, the span -- the views of `*text`, or a
 * reservation for the first copy to be patched in --, and what follows it there. What of the library lies past the last such
 * piece stays in the app's memory, as all of it was. The island below, where there is one, is where a text's is, in the
 * room left before the range (mg_ld_placed_before).
 *
 * False, nothing done, where it cannot be so: the library begins at another distance from a granule's edge than its text (the reservation is
 * made to begin right for the file's views), or no pieces hold its span and that island. The app's other threads take none of the
 * place in the moment it is given back (mg_mem_hold_places): one's table of JNI references had gone there in Chrome under qemu, and
 * went with the range as the app's linker, told of a failure, unmapped it. Should a view be refused there, the library is a private
 * copy; should its place not be had again, which only the system can have taken then, *lost.
 */
static void (*g_test_gap)(void);
void mg_ld_text_test_gap(void (*fn)(void)) { g_test_gap = fn; }

bool mg_ld_text_place(mg_lib *lib, size_t below, mg_ld_text **text, bool *lost)
{
    u8 *const span = lib->base + lib->tlo, *const end = lib->base + lib->thi;
    u8 *lo = NULL, *hi = NULL;
    bool had;
    if (((mg_addr)lib->map & (G - 1)) != lib->lead || !mg_mmap_lend(lib->map, lib->map_size, below ? lib->map - below : span, end, &lo, &hi)) return false;
    if (below) {
        lib->island[0] = lib->map - below;
        lib->island_size[0] = below;
    }
    lib->lent = lo;
    lib->lent_end = hi;
    lib->nparts = 0;
    if (g_test_gap) g_test_gap();
    if ((lo == span || (mg_mem_reserve_at(lo, (size_t)(span - lo)) == lo && part_add(lib, lo, (size_t)(span - lo), false))) &&
        (*text ? map_span(lib, *text, span) : mg_mem_reserve_at(span, (size_t)(end - span)) == span && part_add(lib, span, (size_t)(end - span), false)) &&
        (hi == end || (mg_mem_reserve_at(end, (size_t)(hi - end)) == end && part_add(lib, end, (size_t)(hi - end), false))) && text_on(lib, *text)) {
        mg_mem_hold_places(false);
        return true;
    }
    parts_drop(lib, 0);
    had = mg_mem_reserve_at(lo, (size_t)(hi - lo)) == lo;
    if (had && !part_add(lib, lo, (size_t)(hi - lo), false)) {
        mg_mem_release(lo, (size_t)(hi - lo));
        had = false;
    }
    if (had) {
        mg_mem_hold_places(false);
    } else {
        /* (What of it can still be had is the app's again before anybody else may have it.) */
        mg_mmap_take_back(lo, hi, lib->map);
        lib->lent = lib->lent_end = NULL;
    }
    mg_ld_text_let_go(*text);
    *text = NULL;
    lib->tlo = lib->thi = 0;
    if (had) mg_warn("ld: %s: its views could not be put where the app placed it: a private copy of it", lib->name);
    else *lost = true;
    return had;
}

/*
 * A placed library that did not load after all: its parts given back, and their addresses the app's again, a reservation it may unmap, as its linker
 * does of the whole range it asked for when it hears of the failure. Free, they would have been another thread's mapping's, and gone with that.
 */
void mg_ld_text_unplace(mg_lib *lib)
{
    /* (Its text's end takes the fault handler's list's lock and the texts': before the places are held.) */
    mg_ld_part *const parts = lib->parts;
    const int n = lib->nparts;
    lib->parts = NULL;
    lib->nparts = 0;
    mg_ld_text_release(lib);
    mg_mem_hold_places(true);
    lib->parts = parts;
    lib->nparts = n;
    parts_drop(lib, 0);
    mg_mmap_take_back(lib->lent, lib->lent_end, lib->map);
    free(lib->parts);
    lib->parts = NULL;
    lib->lent = lib->lent_end = NULL;
}

bool mg_ld_text_fits(const mg_ld_text *t, size_t map_size, size_t below, size_t isl) { return t->map_size == map_size && t->below == below && t->isl == isl; }

size_t mg_ld_text_lead_of(const mg_lib *lib, const lib_source *src) { return (size_t)straight_lead(lib, src); }

u8 *mg_ld_text_reserve(mg_lib *lib, mg_ld_text *t, size_t map_size, size_t below)
{
    /* (All of it as far past a granule's edge as the image is to begin, and so a granule more; what lies before the span: the
       island below and the image's pages up to its first edge.) */
    const size_t whole = map_size + (lib->lead ? G : 0), before = (size_t)(lib->lead + below + (lib->tlo - lib->vmin));
    int tries;
    for (tries = 0; tries < 4; tries++) {
        u8 *all = (u8 *)mg_ld_reserve_lasting(whole), *map, *span, *rest;
        u8 *base;
        bool made;
        /* (No room: what is kept in reserve of the addresses, as for a private copy, which would take the app 90 MB of memory for a browser's library besides.) */
        if (!all) {
            char why[160];
            snprintf(why, sizeof(why), "%s, whose image found no room", lib->name);
            if (mg_make_room(whole, why)) all = (u8 *)mg_mem_reserve_lasting(whole);
        }
        if (!all) break;
        /* (Given back, and taken again at once in parts: what is before the span, the span, the rest with the island above. The app's other threads
           take none of it meanwhile.) */
        mg_mem_hold_places(true);
        mg_mem_release(all, whole);
        map = all + lib->lead;
        base = map + below - lib->vmin;
        span = base + lib->tlo;
        rest = base + lib->thi;
        lib->nparts = 0;
        made = (!before || (mg_mem_reserve_at(all, before) == all && part_add(lib, all, before, false))) &&
               (t ? map_span(lib, t, span) : (mg_mem_reserve_at(span, (size_t)(lib->thi - lib->tlo)) == span &&
                                              part_add(lib, span, (size_t)(lib->thi - lib->tlo), false))) &&
               mg_mem_reserve_at(rest, (size_t)(all + whole - rest)) == rest && part_add(lib, rest, (size_t)(all + whole - rest), false);
        if (!made) {
            bool had;
            parts_drop(lib, 0);
            had = mg_mem_reserve_at(all, whole) == all;
            mg_mem_hold_places(false);
            if (had) mg_mem_release(all, whole);
            continue;
        }
        mg_mem_hold_places(false);
        /*
         * (A copy of another's: its pages get their access once its granules of its own are filled, mg_ld_text_fill_own.)
         * Its span goes into the fault handler's list at its own address: the base is set here, before range_add reads it
         * -- map_library sets the same once this returns. It went in at the base's NULL before, [tlo, thi) from 0: a
         * renderer's copy of Edge's libchrome.so (0.1.0.819) ended at its first touch of a page the browser's copy had not
         * filled, a fault no copy's span in the list held, and the report's own read of that code faulted again.
         */
        if (t) {
            lib->base = base;
            if (!text_on(lib, t)) {
                parts_drop(lib, 0);
                break;
            }
        }
        return map;
    }
    free(lib->parts);
    lib->parts = NULL;
    lib->nparts = 0;
    mg_ld_text_let_go(t);
    mg_warn("ld: %s: its addresses could not be had in parts round its code: a private copy of it", lib->name);
    return NULL;
}

void mg_ld_text_own_parts(const mg_lib *lib, mg_addr lo, mg_addr hi, mg_addr out[2][2], int *n)
{
    *n = 0;
    /* (What lies before the span, up to the first granule's edge in the image, and past it.) */
    if (lo < lib->tlo) {
        out[0][0] = lo;
        out[0][1] = hi < lib->tlo ? hi : lib->tlo;
        *n = 1;
    }
    if (hi <= lib->thi) return;
    out[*n][0] = lo > lib->thi ? lo : lib->thi;
    out[*n][1] = hi;
    ++*n;
}

/* ------------------------------------------------------------------ the edits */

/* The patch's bytes and the words of addresses of the copy's own over [va, va + n) of `dst`, which holds the file's: as the first copy has them, moved by `delta`. */
static void apply_edits(const mg_ld_text *t, mg_addr va, u8 *dst, size_t n, mg_addr delta)
{
    u32 lo = 0, hi = t->nedits, i;
    while (lo < hi) {
        u32 mid = lo + (hi - lo) / 2;
        if (t->edits[mid].va + t->edits[mid].len <= va) lo = mid + 1;
        else hi = mid;
    }
    for (i = lo; i < t->nedits && t->edits[i].va < va + n; i++) {
        const text_edit *e = &t->edits[i];
        mg_addr a = e->va > va ? e->va : va, b = e->va + e->len < va + n ? e->va + e->len : va + n;
        if (b > a) memcpy(dst + (a - va), t->pool + e->at + (a - e->va), (size_t)(b - a));
    }
    if (!delta) return;
    for (lo = 0, hi = t->nabs; lo < hi;) {
        u32 mid = lo + (hi - lo) / 2;
        if (t->abs[mid] < va) lo = mid + 1;
        else hi = mid;
    }
    for (i = lo; i < t->nabs && t->abs[i] < va + n; i++) {
        mg_addr w = t->abs[i], v;
        if (w + sizeof(mg_addr) > va + n) continue;
        memcpy(&v, dst + (w - va), sizeof(v));
        v += delta;
        memcpy(dst + (w - va), &v, sizeof(v));
    }
}

/* The bytes of the text's segments over [va, va + n) of `dst` from `src`, zero where no segment has bytes from the file. */
static bool read_span(const mg_ld_text *t, const lib_source *src, mg_addr va, u8 *dst, size_t n)
{
    int i;
    for (i = 0; i < t->nsegs && !(t->segs[i].vaddr <= va && va + n <= t->segs[i].vaddr + t->segs[i].filesz); i++) { }
    if (i == t->nsegs) memset(dst, 0, n);
    for (i = 0; i < t->nsegs; i++) {
        const text_seg *s = &t->segs[i];
        mg_addr a = s->vaddr > va ? s->vaddr : va, b = s->vaddr + s->filesz < va + n ? s->vaddr + s->filesz : va + n;
        if (b > a && !mg_ld_src_read(src, s->offset + (a - s->vaddr), dst + (a - va), (size_t)(b - a))) return false;
    }
    return true;
}

/* ------------------------------------------------------------------ filled as touched */

enum { WINDOW = 64 * 1024 };

/* The section's bytes at `off` in it, through the writable view kept of the granule they are in (the text's lock held). */
static u8 *window(mg_ld_text *t, u64 off)
{
    u64 at = off & ~(u64)(WINDOW - 1);
    if (!t->win || t->win_off != at) {
        size_t size = t->sec_size - at < WINDOW ? (size_t)(t->sec_size - at) : WINDOW;
        if (t->win) mg_section_unmap(t->win_base, t->win_size);
        t->win = (u8 *)mg_section_map(t->sec, at, size, true, &t->win_base);
        t->win_off = at;
        t->win_size = size;
        if (!t->win) return NULL;
    }
    return t->win + (off - at);
}

/*
 * How many pages a touch brings in, the one touched among them: those of its 64 KB that are as it is. On BlackBerry 10 (QNX) what
 * a page costs is the messages, not its bytes: a signal, a read of the file, a write into the section, its access. Elsewhere
 * the page alone.
 */
#if defined(__QNXNTO__)
enum { RUN = 16 };
#else
enum { RUN = 1 };
#endif

/*
 * `n` pages of the span from `pi` on (RUN at most, side by side in the section) into it (the text's lock held): the file's bytes
 * read again, zero where no segment has any (a page of the section no one has written is zero), the patch's over them. Nothing here
 * touches the library's own pages, takes a lock of the loader's or says anything: a thread faults here holding whatever it holds.
 */
static bool fill_pages(mg_ld_text *t, size_t pi, size_t n)
{
    mg_addr va = t->tlo + (mg_addr)pi * MG_PAGE;
    const size_t size = n * MG_PAGE;
    u8 *dst = t->page_buf, *win;
    size_t k;
    int i;
    /*
     * The page made in a buffer of the text's and written into the section with no view of it where the host can (QNX:
     * mg_section_write); else through the writable window. On the BlackBerry Leap each window, mapped, written and unmapped,
     * cost 80 ms: Chromium's WebView, 5000 pages of its library filled as it ran, took a minute to show Google's sign-in
     * page, which Google Play services gives 60 s.
     */
    if (!dst) {
        if (t->no_section_write || !(dst = t->page_buf = (u8 *)malloc(RUN * MG_PAGE))) dst = NULL;
    }
    if (!dst) {
        /* (The window is a granule's, which the pages of a run are all in.) */
        if (!(dst = window(t, section_at(t, pi)))) return false;
    } else {
        memset(dst, 0, size);
    }
    for (i = 0; i < t->nsegs; i++) {
        const text_seg *s = &t->segs[i];
        mg_addr a = s->vaddr > va ? s->vaddr : va, b = s->vaddr + s->filesz < va + size ? s->vaddr + s->filesz : va + size;
        int err = 0;
        if (b > a && mg_file_pread(t->file, dst + (a - va), (size_t)(b - a), t->file_at + s->offset + (a - s->vaddr), &err) != (i64)(b - a))
            return false;
    }
    apply_edits(t, va, dst, size, 0);
    if (dst == t->page_buf && !mg_section_write(t->sec, section_at(t, pi), dst, size)) {
        /* (No such write here: through the window from now on.) */
        t->no_section_write = true;
        if (!(win = window(t, section_at(t, pi)))) return false;
        memcpy(win, dst, size);
    }
    for (k = 0; k < n; k++) bit_set(t->filled, pi + k);
    t->nfilled += n;
    return true;
}

static bool fill_page(mg_ld_text *t, size_t pi) { return fill_pages(t, pi, 1); }

/* The bytes of page `pi` there for this copy to be given its access: filled in the section now, where they are not (of the file's views they are). */
static bool page_there(mg_ld_text *t, size_t pi) { return shown_page(t, pi) || bit(t->filled, pi) || fill_page(t, pi); }

/* Whether page `i` can come in with page `pi`, which is to be filled and given its access: as that is in all of it. (The text's lock held.) */
static bool comes_with(const mg_lib *lib, size_t i, size_t pi)
{
    const mg_ld_text *t = lib->text;
    return t->prot[i] == t->prot[pi] && !bit(lib->text_app, i) && !bit(lib->text_seen, i) && !own_page(t, i) && !shown_page(t, i) && !bit(t->filled, i);
}

/*
 * Page `pi` of a copy's span given its access, filled first where the section has it not, and the pages round it with it (RUN):
 * 1 given now, 2 given already (by another thread, meanwhile), 0 not the loader's (a page of no segment's; one the app has taken
 * over), -1 when its bytes could not be read.
 */
static int page_in(mg_lib *lib, size_t pi)
{
    mg_ld_text *t = lib->text;
    u8 prot = t->prot[pi], *page = lib->base + t->tlo + (mg_addr)pi * MG_PAGE;
    size_t first = pi, end = pi + 1, k;
    int r;
    if (!prot) return 0;
    mg_lock_acquire(&t->lock);
    if (bit(lib->text_app, pi)) {
        r = 0;
    } else if (bit(lib->text_seen, pi)) {
        r = 2;
    } else {
        if (RUN > 1 && comes_with(lib, pi, pi)) {
            const size_t lo = pi / RUN * RUN, hi = lo + RUN < t->pages ? lo + RUN : t->pages;
            while (first > lo && comes_with(lib, first - 1, pi)) first--;
            while (end < hi && comes_with(lib, end, pi)) end++;
            if (end - first > 1 && !fill_pages(t, first, end - first)) {
                first = pi;
                end = pi + 1;
            }
            page = lib->base + t->tlo + (mg_addr)first * MG_PAGE;
        }
        if (!page_there(t, pi) || !mg_mem_protect(page, (end - first) * MG_PAGE, prot)) {
            r = -1;
        } else {
            if (prot == MG_PROT_RX) mg_icache_flush(page, (end - first) * MG_PAGE);
            for (k = first; k < end; k++) bit_set(lib->text_seen, k);
            r = 1;
        }
    }
    mg_lock_release(&t->lock);
    if (r < 0) mg_atomic_add(&t->failures, 1);
    return r;
}

/*
 * A thread that faults on a page another thread gave its access meanwhile goes on and tries again; one that faults there on
 * and on (a write to code, a jump into data, where the host does not say a page's access): the fault is not the loader's.
 */
static volatile mg_addr g_tries[MG_PAGE_TRY_SLOTS];

/*
 * The last fault the loader's part did not take at an address of a span in its list, for the report that follows it
 * (mg_ld_text_explain): the address, page_in's answer (0 not the loader's, 2 given already, -1 not read), what the host said
 * of the page then, whether it was one try too many running there. Words a reader cannot see half written, but for the
 * whole, which a report made at once does not mind.
 */
static volatile mg_addr g_declined_at;
static volatile i32 g_declined_r, g_declined_prot, g_declined_again;

static bool declined(mg_addr address, int r, int prot, bool again)
{
    g_declined_r = r;
    g_declined_prot = prot;
    g_declined_again = again;
    g_declined_at = address;
    return false;
}

/* The pages given their access at a touch, over every text, and the time the threads that touched them stood for it (microseconds). */
static volatile i32 g_touched, g_touch_us;

bool mg_ld_text_fault(mg_addr address, bool write, bool exec)
{
    i32 from = 0;
    mg_lib *lib = g_nranges ? range_next(address, address + 1, &from) : NULL;
    mg_ld_text *t;
    size_t pi;
    mg_addr page;
    bool committed = false;
    int r, prot = -2;
    if (!lib || !(t = lib->text)) return false;
    pi = (size_t)((address - (mg_addr)(lib->base + t->tlo)) / MG_PAGE);
    if (pi >= t->pages) return false;
    page = (mg_addr)(lib->base + t->tlo) + (mg_addr)pi * MG_PAGE;
    {
        const u64 began = mg_time_monotonic_ns();
        r = page_in(lib, pi);
        mg_atomic_add(&g_touched, r == 1);
        mg_atomic_add(&g_touch_us, (i32)((mg_time_monotonic_ns() - began) / 1000u));
    }
    if (r == 1) return true;
    if (r != 2) return declined(address, r, -2, false);
    /* Given its access already: a race, or an access the page's own does not allow. */
    if (write || (exec && t->prot[pi] != MG_PROT_RX)) return declined(address, r, -2, false);
    if (mg_mem_page_state((const void *)page, &committed, &prot) && prot >= 0) {
        if (prot == MG_PROT_RX || prot == MG_PROT_RWX || (!exec && (prot == MG_PROT_R || prot == MG_PROT_RW))) return true;
        return declined(address, r, prot, false);
    }
    return mg_page_try_again(g_tries, mg_thread_self_id(), page) || declined(address, r, prot, true);
}

/*
 * Every page of [p, p + size) in a copy's span filled and given its access, as a fault there would have it; false where one
 * is not readable after all (a page of no segment's, one not read, one the app has made no-access).
 */
static bool pages_in(const void *p, size_t size, bool app)
{
    mg_addr a = (mg_addr)p, b = a + size;
    i32 from = 0;
    mg_lib *lib;
    bool ok = true;
    if (!size || !g_nranges) return true;
    while ((lib = range_next(a, b, &from)) != NULL) {
        mg_ld_text *t = lib->text;
        mg_addr lo, hi;
        size_t first, last, pi;
        if (!t) continue;
        lo = (mg_addr)(lib->base + t->tlo);
        hi = (mg_addr)(lib->base + t->thi);
        first = (size_t)(((a > lo ? a : lo) - lo) / MG_PAGE);
        last = (size_t)(((b < hi ? b : hi) - lo + MG_PAGE - 1) / MG_PAGE);
        for (pi = first; pi < last; pi++) {
            if (!t->prot[pi]) {
                ok = false;
                continue;
            }
            if (!app) {
                if (bit(lib->text_app, pi)) continue;
                if (!bit(lib->text_seen, pi) && page_in(lib, pi) < 0) ok = false;
                continue;
            }
            /* The app takes the page's access over: its bytes are there for it first, and its faults are its own from now on. */
            mg_lock_acquire(&t->lock);
            if (!bit(lib->text_seen, pi) && !bit(lib->text_app, pi) && page_there(t, pi) &&
                mg_mem_protect(lib->base + t->tlo + (mg_addr)pi * MG_PAGE, MG_PAGE, t->prot[pi]))
                bit_set(lib->text_seen, pi);
            bit_set(lib->text_app, pi);
            mg_lock_release(&t->lock);
        }
    }
    return ok;
}

/* What page `pi` of a copy's span is to hold, in `want`: the file's bytes, the patch's, the copy's own addresses moved by `delta`. */
static bool page_wanted(const mg_ld_text *t, mg_file *f, size_t pi, mg_addr delta, u8 *want)
{
    const mg_addr va = t->tlo + (mg_addr)pi * MG_PAGE;
    int i, err = 0;
    memset(want, 0, MG_PAGE);
    if (shown_page(t, pi)) {
        /* (The file's page whole: past its segment's end too, as Android has it.) */
        if (mg_file_pread(f, want, MG_PAGE, (u64)(granule_place(t, pi / GRANULE_PAGES) + (i64)va), &err) <= 0) return false;
    } else {
        for (i = 0; i < t->nsegs; i++) {
            const text_seg *s = &t->segs[i];
            mg_addr a = s->vaddr > va ? s->vaddr : va, b = s->vaddr + s->filesz < va + MG_PAGE ? s->vaddr + s->filesz : va + MG_PAGE;
            if (b > a && mg_file_pread(f, want + (a - va), (size_t)(b - a), t->file_at + s->offset + (a - s->vaddr), &err) != (i64)(b - a)) return false;
        }
    }
    apply_edits(t, va, want, MG_PAGE, shown_page(t, pi) || own_page(t, pi) ? delta : 0);
    return true;
}

int mg_ld_text_test_differs(const mg_lib *lib, int *looked)
{
    const mg_ld_text *t = lib->text;
    mg_file *f = t ? mg_file_open(t->path, MG_O_READ, NULL) : NULL;
    u8 *want = (u8 *)mg_alloc(MG_PAGE);
    size_t pi;
    int n = 0;
    *looked = 0;
    for (pi = 0; f && pi < t->pages; pi++) {
        if (!t->prot[pi] || (lib->text_app && bit(lib->text_app, pi))) continue;
        ++*looked;
        if (!page_wanted(t, f, pi, (mg_addr)lib->base - t->base0, want) || memcmp(want, lib->base + t->tlo + (mg_addr)pi * MG_PAGE, MG_PAGE)) n++;
    }
    free(want);
    if (f) mg_file_close(f);
    return f ? n : -1;
}

/*
 * With the flag ld-demand-audit, at a fault the app did not survive: every page of every copy's span filled as touched that
 * has its access, compared with what it is to hold -- the file's bytes, the patch's, the copy's own addresses -- and those
 * that differ said (the first 40), with how many of their bytes are zero. Chromium's WebView read zeros in its own SkSL
 * modules' text on the BlackBerry Leap ("Unable to load module sksl_shared"), and not with the flag ld-no-demand.
 */
void mg_ld_text_audit(void)
{
    i32 from = 0;
    mg_lib *lib;
    u8 *want = (u8 *)malloc(MG_PAGE);
    int said = 0, libs = 0;
    u32 looked = 0, differ = 0;
    if (!want) return;
    while ((lib = range_next(0, (mg_addr)-1, &from)) != NULL) {
        mg_ld_text *t = lib->text;
        mg_addr delta;
        size_t pi;
        u32 l_looked = 0, l_differ = 0;
        if (!t || !t->demand || !lib->text_seen) continue;
        libs++;
        delta = (mg_addr)lib->base - t->base0;
        for (pi = 0; pi < t->pages; pi++) {
            mg_addr va = t->tlo + (mg_addr)pi * MG_PAGE;
            const u8 *have = lib->base + va;
            size_t k, zeros = 0, first = MG_PAGE;
            if (!t->prot[pi] || !bit(lib->text_seen, pi) || (lib->text_app && bit(lib->text_app, pi))) continue;
            page_wanted(t, t->file, pi, delta, want);
            l_looked++;
            if (!memcmp(want, have, MG_PAGE)) continue;
            for (k = 0; k < MG_PAGE; k++) {
                if (have[k] != want[k] && first == MG_PAGE) first = k;
                if (!have[k] && want[k]) zeros++;
            }
            l_differ++;
            if (said++ < 40)
                mg_warn("ld audit: %s+0x%x (page %u of the span, %s, filled %d, own %d, the file's %d): differs from byte %u on, %u bytes zero that are not",
                        lib->name, (unsigned)va, (unsigned)pi, t->prot[pi] == MG_PROT_RX ? "code" : "read-only data",
                        (int)bit(t->filled, pi), (int)own_page(t, pi), (int)shown_page(t, pi), (unsigned)first, (unsigned)zeros);
        }
        looked += l_looked;
        differ += l_differ;
        mg_warn("ld audit: %s: %u pages with their access looked at, %u differ", lib->name, (unsigned)l_looked, (unsigned)l_differ);
    }
    mg_warn("ld audit: %d libraries filled as touched, %u pages looked at, %u differ", libs, (unsigned)looked, (unsigned)differ);
    free(want);
}

/* A file's or a socket's write is about to read an app's buffer: what of it is in a span not filled yet is filled. */
static MG_HOSTCB void before_system_read(const void *p, size_t size) { pages_in(p, size, false); }

void mg_ld_text_settle(void *p, size_t size) { pages_in(p, size, true); }

/*
 * Around a fork (bionic/mg_proc.c): `on`, before the copy is made, each text's file and section handed down to it, by the
 * same handles -- a fork's child runs the same libraries' code, and a page of it not filled yet is filled there as here,
 * from the file into the section both share (Clash of Clans' protection runs in its child from a library 576 KB of whose
 * 4288 KB were filled); after it, no longer. `child`: in the copy, on its one thread, each text's fill lock anew -- one a
 * thread of the parent's held as the copy was made would be held there for good, and a fill is the same bytes again.
 */
void mg_ld_text_fork(bool on, bool child)
{
    mg_ld_text *t;
    if (!child) mg_lock_acquire(&g_texts_lock);
    for (t = g_texts; t; t = t->next) {
        if (t->file) mg_file_set_inherit(t->file, on);
        if (t->sec) mg_section_set_inherit(t->sec, on);
        if (t->of_file) mg_section_set_inherit(t->of_file, on);
        if (child && t->demand) mg_lock_init(&t->lock);
    }
    if (!child) mg_lock_release(&g_texts_lock);
}

int mg_ld_text_fork_locks(mg_lock **out, int max)
{
    int n = 0;
    if (n < max) out[n++] = &g_texts_lock;
    if (n < max) out[n++] = &g_ranges_lock;
    return n;
}

bool mg_ld_text_page_in(const void *p, size_t size) { return pages_in(p, size, false); }

/* A copy's pages per page of its span, whether given their access and whether the app's (a copy of a text filled as touched). */
static bool pages_new(mg_lib *lib, mg_ld_text *t)
{
    lib->text_seen = (u8 *)calloc(t->pages / 8 + 1, 1);
    lib->text_app = (u8 *)calloc(t->pages / 8 + 1, 1);
    return lib->text_seen && lib->text_app;
}

/* And its place in the fault handler's list gone with them (before its views go). */
static void pages_drop(mg_lib *lib)
{
    range_remove(lib);
    free(lib->text_seen);
    free(lib->text_app);
    lib->text_seen = lib->text_app = NULL;
}

/* ------------------------------------------------------------------ patched code in a file (BlackBerry 10) */

/*
 * A library copied whole with its patch (whole_copy) is the same bytes in each app and at each of its starts, but for the words that hold addresses of the copy's
 * own, a page or two of its PLT's. Yet libart.so's 4.7 MB, ICU's, BoringSSL's and dex2oat's, 12 MB in all, were read and patched again each time, 0.1 s of the main
 * thread's, and were memory of each process's own. So the span as the patch leaves it is kept in a file beside its record, <build>-<the record's sum>-<library>.span:
 * written once, by a thread beside the first start that has it, and shown from then on where its pages are in memory (mg_file_code_shown). Where they are not --
 * the first start after the phone's -- it is copied as before, and they are brought in for the next.
 *
 * The flag ld-no-spans: no such files are made or shown.
 */
#if MG_ARCH_ARM32 && defined(__QNXNTO__)
static char *g_record_dir;
static u32 record_build(void);
static bool records_on(void);
static bool records_checked(void);

static bool spans_on(void)
{
    static int on = -1;
    if (on < 0) on = mg_flag("ld-no-spans") ? 0 : 1;
    return on > 0 && records_on() && !records_checked();
}

static char *span_path(const mg_ld_text *t) { return mg_sprintf("%s/%08x-%016llx-%s.span", g_record_dir, (unsigned)record_build(), (unsigned long long)t->sum, t->name); }

typedef struct span_job {
    struct span_job *next;
    char *path;
    u8 *bytes;
    size_t size;
} span_job;
static mg_lock g_spans_lock = MG_LOCK_INIT;
static span_job *g_spans;
static bool g_spans_written_now;

/*
 * With a new one there those of the same library that nobody shows any more go: a patch names places in the player, so each Megler has spans of its own, 8 MB of libart.so's and dex2oat's, and an
 * evening of thirty of them had left 200 MB. The newest of the others stays, for an app that still has the Megler before.
 */
enum { SPAN_NAME = 8 + 1 + 16 + 1 };           /* where the library's name begins in a span's file's */
typedef struct span_others { const char *own; i64 newest_ns; bool remove; char newest[200]; } span_others;

static MG_HOSTCB void span_other(const char *name, bool is_dir, void *user)
{
    span_others *o = (span_others *)user;
    const char *own = strrchr(o->own, '/') + 1;
    const size_t n = strlen(own + SPAN_NAME);
    bool part;
    char *path;
    mg_stat st;
    if (is_dir || strlen(name) <= SPAN_NAME || name[8] != '-' || name[SPAN_NAME - 1] != '-' || !strcmp(name, own) || strncmp(name + SPAN_NAME, own + SPAN_NAME, n) != 0) return;
    part = !strcmp(name + SPAN_NAME + n, ".part");
    if (name[SPAN_NAME + n] && !part) return;
    path = mg_sprintf("%s/%s", g_record_dir, name);
    if (part) {
        /* (Left unfinished: none is written for ten minutes.) */
        if (o->remove && mg_path_stat(path, &st, NULL) && mg_time_realtime_ns() - st.mtime_ns > 600000000000ll) mg_path_remove(path, NULL);
    } else if (o->remove) {
        if (strcmp(name, o->newest) != 0) mg_path_remove(path, NULL);
    } else if (mg_path_stat(path, &st, NULL) && st.mtime_ns > o->newest_ns) {
        o->newest_ns = st.mtime_ns;
        snprintf(o->newest, sizeof(o->newest), "%s", name);
    }
    free(path);
}

static void spans_of_before(const char *own)
{
    span_others o;
    memset(&o, 0, sizeof(o));
    o.own = own;
    mg_path_list(g_record_dir, span_other, &o, NULL);
    o.remove = true;
    if (o.newest[0]) mg_path_list(g_record_dir, span_other, &o, NULL);
}

/* A span's file made: under another name until it is whole. Another app's process may be at it: whoever made that name first. */
static void span_file_write(const span_job *j)
{
    char *part = mg_sprintf("%s.part", j->path);
    mg_stat st;
    mg_file *f;
    size_t at = 0;
    int err = 0;
    f = mg_file_open(part, MG_O_WRITE | MG_O_CREATE | MG_O_EXCL, &err);
    if (!f && mg_path_stat(part, &st, NULL) && mg_time_realtime_ns() - st.mtime_ns > 120000000000ll) {
        /* (One that a process left unfinished.) */
        mg_path_remove(part, NULL);
        f = mg_file_open(part, MG_O_WRITE | MG_O_CREATE | MG_O_EXCL, &err);
    }
    while (f && at < j->size) {
        const size_t n = j->size - at < (256u << 10) ? j->size - at : 256u << 10;
        const i64 done = mg_file_write(f, j->bytes + at, n, &err);
        if (done <= 0) break;
        at += (size_t)done;
    }
    if (f) {
        mg_file_close(f);
        if (at == j->size && mg_path_rename(part, j->path, &err)) {
            mg_info("ld: %s, %u KB: a library's code as its patch leaves it, shown from this file at the next starts", strrchr(j->path, '/') + 1, (unsigned)(j->size >> 10));
            mg_file_code_keep(j->path, 0, j->size);
            spans_of_before(j->path);
        } else {
            mg_path_remove(part, NULL);
        }
    }
    free(part);
}

static MG_HOSTCB void spans_main(void *arg)
{
    (void)arg;
    mg_sleep_ns(6000000000ull);             /* (the start has the flash first) */
    for (;;) {
        span_job *j;
        mg_lock_acquire(&g_spans_lock);
        if ((j = g_spans) != NULL) g_spans = j->next;
        else g_spans_written_now = false;
        mg_lock_release(&g_spans_lock);
        if (!j) return;
        span_file_write(j);
        free(j->path);
        free(j->bytes);
        free(j);
    }
}

/* The span at `at`, as the patch left it, kept for a file of its own (a copy: an app may write into its own). */
static void span_later(const mg_ld_text *t, const u8 *at)
{
    span_job *j;
    size_t i, e;
    bool begin;
    if (!t->sum || !spans_on()) return;
    j = (span_job *)mg_alloc(sizeof(*j));
    j->size = (size_t)(t->thi - t->tlo);
    j->bytes = (u8 *)calloc(1, j->size);
    if (!j->bytes) {
        free(j);
        return;
    }
    for (i = 0; i < t->pages; i = e) {
        e = i + 1;
        if (!t->prot[i]) continue;          /* (a page of no segment's is not committed) */
        while (e < t->pages && t->prot[e]) e++;
        memcpy(j->bytes + i * MG_PAGE, at + i * MG_PAGE, (e - i) * MG_PAGE);
    }
    j->path = span_path(t);
    mg_lock_acquire(&g_spans_lock);
    j->next = g_spans;
    g_spans = j;
    begin = !g_spans_written_now;
    g_spans_written_now = true;
    mg_lock_release(&g_spans_lock);
    if (begin) {
        mg_thread *th = mg_thread_start(spans_main, NULL, 64 * 1024, "libraries' code kept");
        if (th) mg_thread_detach(th);
    }
}

enum { SPAN_NONE, SPAN_COLD, SPAN_SHOWN };

/* The span of a copy that is to be whole shown from its file, its words of its own addresses put in and its pages given their access; else `at` is as it was. */
static int span_show(mg_lib *lib, const mg_ld_text *t)
{
    const mg_addr delta = (mg_addr)lib->base - t->base0;
    const size_t size = (size_t)(t->thi - t->tlo);
    u8 *const at = lib->base + t->tlo;
    char *path;
    mg_stat st;
    size_t i, e;
    u32 k;
    if (!t->sum || !spans_on()) return SPAN_NONE;
    path = span_path(t);
    if (!mg_path_stat(path, &st, NULL) || st.size != size) {
        free(path);
        return SPAN_NONE;
    }
    if (!mg_file_code_shown(path, 0, size, at)) {
        mg_file_code_keep(path, 0, size);
        free(path);
        return mg_mem_commit(at, size, MG_PROT_RW) ? SPAN_COLD : SPAN_NONE;
    }
    free(path);
    /* (All of it is there to be read and run. Pages of data, and those of no segment's, are given what they are to have.) */
    for (i = 0; i < t->pages; i = e) {
        const u8 prot = t->prot[i];
        for (e = i + 1; e < t->pages && t->prot[e] == prot; e++) { }
        if (prot != MG_PROT_RX) mg_mem_protect(at + i * MG_PAGE, (e - i) * MG_PAGE, prot);
    }
    for (k = 0; k < t->nabs; ) {
        const mg_addr first = MG_ALIGN_DOWN(t->abs[k], (mg_addr)MG_PAGE);
        mg_addr last = first + MG_PAGE;
        if (t->abs[k] < t->tlo || t->abs[k] >= t->thi) {
            k++;
            continue;
        }
        /* (Ascending: the pages that touch each other together, and a word over two pages has both.) */
        for (; k < t->nabs && t->abs[k] < last; k++)
            if (t->abs[k] + sizeof(mg_addr) > last) last += MG_PAGE;
        if (last > t->thi) last = t->thi;
        mg_mem_protect_copies(lib->base + first, (size_t)(last - first));
        apply_edits(t, first, lib->base + first, (size_t)(last - first), delta);
        mg_icache_flush(lib->base + first, (size_t)(last - first));
        for (i = (size_t)((first - t->tlo) / MG_PAGE); i < (size_t)((last - t->tlo) / MG_PAGE); i++) mg_mem_protect(at + i * MG_PAGE, MG_PAGE, t->prot[i]);
    }
    if (lib->text_seen) memset(lib->text_seen, 0xFF, t->pages / 8 + 1);
    lib->text_spanned = true;
    return SPAN_SHOWN;
}

/* Whether every granule of the span is a copy's own: such a copy is a whole one (own_all). */
static bool whole(const mg_ld_text *t)
{
    size_t g;
    for (g = 0; g < t->granules && bit(t->own, g); g++) { }
    return g == t->granules;
}
#endif

bool mg_ld_text_fill_own(mg_lib *lib, const lib_source *src)
{
    mg_ld_text *t = lib->text;
    mg_addr delta = (mg_addr)lib->base - t->base0, end = 0;
    bool shown = false;
    size_t g;
    int i;
#if MG_ARCH_ARM32 && defined(__QNXNTO__)
    /* (The system's libraries alone, a dozen of them: an app's own that is copied so would leave its file too.) */
    const bool all = src->fh && mg_file_in_memory(src->fh) && whole(t);
    const int how = all ? span_show(lib, t) : SPAN_NONE;
    shown = how == SPAN_SHOWN;
#endif
    /* Its granules of its own in the span: the file's bytes, the patch's, its own addresses. */
    for (g = 0; !shown && g < t->granules; g++) {
        mg_addr va = t->tlo + g * G;
        if (!bit(t->own, g)) continue;
        if (!read_span(t, src, va, lib->base + va, G)) return false;
        apply_edits(t, va, lib->base + va, G, delta);
    }
    /* And its code before the span and past it, read as its own already: the patch's bytes and its addresses over it. */
    if (t->tlo > t->vmin) apply_edits(t, t->vmin, lib->base + t->vmin, (size_t)(t->tlo - t->vmin), delta);
    for (i = 0; i < lib->phnum; i++) {
        const ElfW(Phdr) *p = &lib->phdr[i];
        if (p->p_type == PT_LOAD && (p->p_flags & PF_X) && p->p_vaddr + p->p_filesz > end) end = p->p_vaddr + p->p_filesz;
    }
    if (end > t->thi) apply_edits(t, t->thi, lib->base + t->thi, (size_t)(end - t->thi), delta);
#if MG_ARCH_ARM32 && defined(__QNXNTO__)
    if (all && how == SPAN_NONE) span_later(t, lib->base + t->tlo);
#endif
    return shown || span_protected(lib, t, false);
}

u64 mg_ld_text_span_committed(const mg_lib *lib)
{
    const mg_ld_text *t = lib->text;
    u64 n = 0;
    size_t g;
    if (!t) return 0;
    if (lib->text_spanned) return (u64)t->nabs * sizeof(mg_addr);      /* (a page or two: its words of its own addresses) */
    for (g = 0; g < t->granules; g++)
        if (bit(t->own, g)) n += G;
    return n + (u64)t->nedited * MG_PAGE;      /* (and the pages of the file's views that the patch writes into) */
}

/* ------------------------------------------------------------------ the first copy */

/* 32-bit ARM's patcher says each word it writes an address of the library's own into (arm/mg_patch.c). */
void mg_patch_abs(mg_lib *lib, u8 *at)
{
    if (lib->nabs == lib->abs_cap) {
        u32 cap = lib->abs_cap ? lib->abs_cap * 2 : 64;
        u8 **grown = (u8 **)realloc(lib->abs, cap * sizeof(*grown));
        if (!grown) {
            lib->abs_cap = (u32)-1;     /* (no record: no text is made of it) */
            return;
        }
        lib->abs = grown;
        lib->abs_cap = cap;
    }
    if (lib->abs_cap != (u32)-1) lib->abs[lib->nabs++] = at;
}

static int cmp_addr(const void *a, const void *b)
{
    mg_addr x = *(const mg_addr *)a, y = *(const mg_addr *)b;
    return x < y ? -1 : x > y;
}

/* Whether the library says it has text relocations (DT_TEXTREL, or DF_TEXTREL in DT_FLAGS): its code is written as it is relocated. */
static bool textrel(const mg_lib *lib)
{
    const ElfW(Dyn) *d;
    for (d = lib->dyn; d && d->d_tag != DT_NULL; d++)
        if (d->d_tag == DT_TEXTREL || (d->d_tag == DT_FLAGS && (d->d_val & DF_TEXTREL))) return true;
    return false;
}

/* The patch's bytes over the file's, in the library's code: compared a megabyte at a time, close runs taken as one. */
static bool record_edits(mg_ld_text *t, const mg_lib *lib, const lib_source *src)
{
    enum { PIECE = 1 << 20, CLOSE = 16 };
    u8 *buf = (u8 *)malloc(PIECE);
    size_t pool_cap = 0, pool_len = 0;
    u32 cap = 0;
    int i;
    if (!buf) return false;
    for (i = 0; i < lib->phnum; i++) {
        const ElfW(Phdr) *p = &lib->phdr[i];
        mg_addr done = 0;
        if (p->p_type != PT_LOAD || !(p->p_flags & PF_X)) continue;
        while (done < p->p_filesz) {
            size_t n = p->p_filesz - done > PIECE ? PIECE : (size_t)(p->p_filesz - done), k = 0;
            const u8 *mem = lib->base + p->p_vaddr + done;
            if (!mg_ld_src_read(src, p->p_offset + done, buf, n)) goto fail;
            while (k < n) {
                size_t start, end, gap;
                if (mem[k] == buf[k]) {
                    /* Fast-skip unchanged pages and 64-byte blocks (almost all of a large .so is untouched by the patcher). */
                    while (n - k >= MG_PAGE && !memcmp(mem + k, buf + k, MG_PAGE)) k += MG_PAGE;
                    while (n - k >= 64 && !memcmp(mem + k, buf + k, 64)) k += 64;
                    while (k < n && mem[k] == buf[k]) k++;
                    if (k >= n) break;
                }
                start = k;
                end = k + 1;
                /* (A run goes on over equal bytes up to CLOSE of them: a patched instruction is one run, not one per byte.) */
                for (gap = 0, k = end; k < n && gap < CLOSE; k++) {
                    if (mem[k] != buf[k]) {
                        end = k + 1;
                        gap = 0;
                    } else {
                        gap++;
                    }
                }
                k = end;
                if (t->nedits == cap) {
                    cap = cap ? cap * 2 : 256;
                    t->edits = (text_edit *)mg_realloc(t->edits, cap * sizeof(*t->edits));
                }
                if (pool_len + (end - start) > pool_cap) {
                    pool_cap = (pool_cap ? pool_cap * 2 : 4096) + (end - start);
                    t->pool = (u8 *)mg_realloc(t->pool, pool_cap);
                }
                t->edits[t->nedits].va = p->p_vaddr + done + start;
                t->edits[t->nedits].len = (u32)(end - start);
                t->edits[t->nedits].at = (u32)pool_len;
                memcpy(t->pool + pool_len, mem + start, end - start);
                pool_len += end - start;
                t->nedits++;
            }
            done += n;
        }
    }
    free(buf);
    return true;
fail:
    free(buf);
    return false;
}

/*
 * Tests: a text made while this is on has its second granule private to every copy, as 32-bit ARM's rewritten PLT makes
 * one, on any processor (where the views and a copy's own granules meet: protect_span).
 */
static volatile i32 g_test_own;
void mg_ld_text_test_own(bool on) { g_test_own = on ? 1 : 0; }

/* Tests: spans taken in the moment they are given back (mg_ld_text_make), as another thread's allocation takes one. */
enum { TEST_TAKEN = 8 };
static volatile i32 g_test_take;
static struct {
    u8 *at;
    size_t size;
} g_test_taken[TEST_TAKEN];
static int g_test_ntaken, g_test_taken_total;

void mg_ld_text_test_take_spans(int times) { g_test_take = times; }
int mg_ld_text_test_spans_taken(void) { return g_test_taken_total; }

void mg_ld_text_test_spans_free(void)
{
    while (g_test_ntaken > 0) {
        g_test_ntaken--;
        mg_mem_release(g_test_taken[g_test_ntaken].at, g_test_taken[g_test_ntaken].size);
    }
    g_test_take = 0;
}

/*
 * And on a device, to see it there: under the flag ld-span-taken, the span of a library named by a flag
 * ld-span-taken-<its file's name> (ld-span-taken-libreact_codegen_RNCSlider.so) is taken so once, its first time; the
 * reservation is kept, as another thread's allocation would be.
 */
static volatile i32 g_span_flags = -1;
static volatile i32 g_span_flag_used;

static bool span_flag(const mg_lib *lib)
{
    char name[160];
    if (g_span_flags < 0) g_span_flags = mg_flag("ld-span-taken") ? 1 : 0;
    if (g_span_flags <= 0 || mg_atomic_add(&g_span_flag_used, 0)) return false;
    snprintf(name, sizeof(name), "ld-span-taken-%s", lib->name);
    return mg_flag(name) && !mg_atomic_xchg(&g_span_flag_used, 1);
}

static bool test_takes(const mg_lib *lib) { return g_test_take > 0 || span_flag(lib); }

static void test_take_span(const mg_lib *lib, u8 *span, size_t size)
{
    if (g_test_take <= 0) {
        if (mg_mem_reserve_at(span, size) == span)
            mg_warn("ld: %s: its span (%u KB at %p) taken in the moment it is given back for its text's views, as the flag "
                    "ld-span-taken-%s asks", lib->name, (unsigned)(size >> 10), (void *)span, lib->name);
        return;
    }
    if (g_test_ntaken == TEST_TAKEN || mg_mem_reserve_at(span, size) != span) return;
    g_test_take--;
    g_test_taken[g_test_ntaken].at = span;
    g_test_taken[g_test_ntaken].size = size;
    g_test_ntaken++;
    g_test_taken_total++;
}

/* A text of the library's span with nothing of the patch in it yet: what it is known by, its layout, its segments and their pages' access. */
static mg_ld_text *text_new(const mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t = (mg_ld_text *)mg_alloc(sizeof(*t));
    int k;
    t->name = mg_strdup(lib->name);
    t->path = mg_strdup(src->path);
    t->crc = src->crc;
    t->keyed = src->keyed;
    t->stamp = src->keyed ? 0 : src->stamp;
    t->file_size = src->size;
    t->env = mg_patch_env(lib);
    t->vmin = lib->vmin;
    t->vmax = lib->vmax;
    t->tlo = lib->tlo;
    t->thi = lib->thi;
    t->map_size = map_size;
    t->below = below;
    t->isl = isl;
    t->first_scope = mg_ld_scope();
    t->file_at = src->file || src->fh ? 0 : src->at;
    t->sec_size = t->thi - t->tlo;
    t->pages = (size_t)((t->thi - t->tlo) / MG_PAGE);
    t->granules = (size_t)((t->thi - t->tlo) / G);
    t->prot = (u8 *)mg_alloc(t->pages);
    t->own = (u8 *)mg_alloc(t->granules / 8 + 1);
    for (k = 0; k < lib->phnum; k++) {
        const ElfW(Phdr) *p = &lib->phdr[k];
        mg_addr lo, hi, a;
        if (p->p_type != PT_LOAD || (p->p_flags & PF_W)) continue;
        t->segs = (text_seg *)mg_realloc(t->segs, (size_t)(t->nsegs + 1) * sizeof(*t->segs));
        t->segs[t->nsegs].vaddr = p->p_vaddr;
        t->segs[t->nsegs].filesz = p->p_filesz;
        t->segs[t->nsegs].memsz = p->p_memsz;
        t->segs[t->nsegs].offset = p->p_offset;
        t->nsegs++;
        lo = MG_ALIGN_DOWN(p->p_vaddr, MG_PAGE);
        hi = MG_ALIGN_UP(p->p_vaddr + p->p_memsz, MG_PAGE);
        for (a = lo; a < hi; a += MG_PAGE)
            if (a >= t->tlo && a < t->thi && t->prot[(a - t->tlo) / MG_PAGE] != MG_PROT_RX)
                t->prot[(a - t->tlo) / MG_PAGE] = (p->p_flags & PF_X) ? MG_PROT_RX : MG_PROT_R;
    }
    return t;
}

/* The first copy's patch and islands as a text keeps them: its traps, counts, edits, the words of addresses of its own. */
static mg_ld_text *text_record(mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t = text_new(lib, src, map_size, below, isl);
    mg_svc_site *s;
    u32 i, n = 0;
    int k;
    t->base0 = (mg_addr)lib->base;
    t->stats = lib->patch_stats;
    if (lib->packed) {
        t->npacked = (size_t)(lib->vmax / MG_PAGE) / 8 + 1;
        t->packed = (u8 *)mg_alloc(t->npacked);
        memcpy(t->packed, lib->packed, t->npacked);
    }
    if (!record_edits(t, lib, src)) {
        text_free(t);
        return NULL;
    }
    /* The words of addresses of its own: in the image (the granule they are in its copies' own), or in an island. */
    for (i = 0; i < lib->nabs; i++) {
        u8 *w = lib->abs[i];
        if (w >= lib->base + lib->vmin && w + sizeof(mg_addr) <= lib->base + lib->vmax) {
            mg_addr va = (mg_addr)(w - lib->base);
            t->abs = (mg_addr *)mg_realloc(t->abs, (size_t)(t->nabs + 1) * sizeof(*t->abs));
            t->abs[t->nabs++] = va;
            if (va >= t->tlo && va < t->thi) bit_set(t->own, (size_t)((va - t->tlo) / G));
            continue;
        }
        for (k = 0; k < 2; k++) {
            if (!lib->island[k] || w < lib->island[k] || w + sizeof(mg_addr) > lib->island[k] + lib->island_patched[k]) continue;
            t->island_abs[k] = (u32 *)mg_realloc(t->island_abs[k], (size_t)(t->nisland_abs[k] + 1) * sizeof(u32));
            t->island_abs[k][t->nisland_abs[k]++] = (u32)(w - lib->island[k]);
            break;
        }
        if (k == 2) {
            mg_warn("ld: %s: the patch wrote an address of its own outside its image and islands: its copies keep their own", lib->name);
            text_free(t);
            return NULL;
        }
    }
    if (g_test_own && t->granules > 1) bit_set(t->own, 1);
    if (t->nabs) qsort(t->abs, t->nabs, sizeof(*t->abs), cmp_addr);
    for (k = 0; k < 2; k++) {
        t->island_len[k] = lib->island_patched[k];
        if (!t->island_len[k]) continue;
        t->island[k] = (u8 *)mg_alloc(t->island_len[k]);
        memcpy(t->island[k], lib->island[k], t->island_len[k]);
    }
    /* Its traps, by address from base: in the image, or in an island, which is as far from it in every copy. */
    for (s = lib->svc_sites; s; s = s->next) n++;
    t->svc = (mg_addr *)mg_alloc((n + 1) * sizeof(*t->svc));
    t->svc_reg = (i8 *)mg_alloc(n + 1);
    for (s = lib->svc_sites; s; s = s->next) {
        t->svc_reg[t->nsvc] = s->tp_reg;
        t->svc[t->nsvc++] = s->pc - (mg_addr)lib->base;
    }
    return t;
}

/* The section's bytes [off, off + n) written from `from`, through a writable view a megabyte at a time. */
static bool section_write(mg_ld_text *t, u64 off, const u8 *from, size_t n)
{
    enum { PIECE = 1 << 20 };
    const u64 end = t->sec_size;
    while (n) {
        u64 at = off & ~(u64)(G - 1);
        size_t view = end - at < PIECE ? (size_t)(end - at) : PIECE, take = (size_t)(at + view - off) < n ? (size_t)(at + view - off) : n;
        void *base = NULL;
        u8 *w = (u8 *)mg_section_map(t->sec, at, view, true, &base);
        if (!w) return false;
        memcpy(w + (off - at), from, take);
        mg_section_unmap(base, view);
        off += take;
        from += take;
        n -= take;
    }
    return true;
}

/*
 * The first copy's span into the section, a run of its segments' pages at a time. A page of no segment's is not committed in
 * the copy (no access, as bionic leaves what lies between two segments) and stays zero in the section. A library linked for
 * 16 KB pages has three such pages between its read-only segment and its code: the NDK's libc++_shared.so since r27 has its
 * read-only data first, its code 16 KB further on. Its span read whole ended HŽPP at every start on x86_64 Windows (0.1.0.825),
 * where every text is filled whole: React Native's libfbjni.so needs it.
 */
static bool span_write(mg_ld_text *t, const u8 *span)
{
    size_t i = 0, e;
    while (i < t->pages) {
        /* (Of a text shown from its file, only what the section has of it.) */
        if (!t->prot[i] || (t->shown && granule_kind(t, i / GRANULE_PAGES) != OF_SECTION)) {
            i++;
            continue;
        }
        for (e = i + 1; e < t->pages && t->prot[e] && (!t->shown || joined(t, e)); e++) { }
        if (!section_write(t, section_at(t, i), span + i * MG_PAGE, (e - i) * MG_PAGE)) return false;
        i = e;
    }
    return true;
}

static void own_free(u8 **own_bytes, size_t n)
{
    size_t g;
    if (!own_bytes) return;
    for (g = 0; g < n; g++) free(own_bytes[g]);
    free(own_bytes);
}

/* The host asked, once, to have what a file's or a socket's write reads filled first (before_system_read). */
static void hook_reads(void)
{
    static volatile i32 hooked;
    if (!hooked && !mg_atomic_xchg(&hooked, 1)) mg_mem_set_before_system_read(before_system_read);
}

#if MG_ARCH_ARM32
static void record_made(mg_ld_text *t, mg_lib *lib, const lib_source *src);
#endif

bool mg_ld_text_make(mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t;
    u8 *span = lib->base + lib->tlo, **own_bytes = NULL;
    size_t size = (size_t)(lib->thi - lib->tlo), g;
    mg_svc_site *s;
    const char *eager = NULL;
    int i, err = 0;
    bool pristine = false, taken, mapped, had;
    /*
     * A library whose code its relocation writes (DT_TEXTREL), or one left as the file has it (32-bit ARM, its sites at
     * hardware breakpoints of this copy's), keeps its private copy, and its patch where it always was: after relocation.
     */
    if (textrel(lib)) return true;
#if MG_ARCH_ARM32
    if (mg_patch_lib_watched(lib)) return true;
#endif
    /* Patched where it is, before it is relocated (relocation writes nothing into its code, and the patch reads nothing relocation writes). */
    for (i = 0; i < lib->phnum; i++) {
        const ElfW(Phdr) *p = &lib->phdr[i];
        if (p->p_type == PT_LOAD && (p->p_flags & PF_X)) mg_patch_segment(lib, lib->base + p->p_vaddr, p->p_filesz);
    }
    lib->patched = true;
    lib->island_patched[0] = lib->island_used[0];
    lib->island_patched[1] = lib->island_used[1];
    lib->patch_stats = lib->stats;
    /* (A library left as the file has it, its sites at hardware breakpoints of this copy's, keeps its private copy: 32-bit ARM.) */
    for (s = lib->svc_sites; s; s = s->next)
        if (s->watched || s->use) pristine = true;
    if (pristine || textrel(lib) || lib->abs_cap == (u32)-1) return true;
    /* Filled as touched where it can be read again and nothing refuses it; else filled whole, and only worth it shared, or shown from its file. */
    eager = !src->refill ? "its library cannot be read again (deflated in its APK)" : demand_refused(lib);
    if (eager && !src->keyed && !straight_wanted(src)) return true;
    t = text_record(lib, src, map_size, below, isl);
    if (!t) return true;
    if (whole_copy(lib, src) || (no_sections() && !straight_make(t, src, eager != NULL))) {
        /* (It stays as it is, a copy of its own; what the patch found is kept for the next start, where it can be read again.) */
        if (eager) {
            text_free(t);
            return true;
        }
        t->kept = true;
#if MG_ARCH_ARM32
        record_made(t, lib, src);
#if defined(__QNXNTO__)
        if (src->fh && mg_file_in_memory(src->fh)) span_later(t, lib->base + t->tlo);
#endif
#endif
        text_free(t);
        return true;
    }
    if (!t->shown && !straight_make(t, src, eager != NULL) && eager && !src->keyed) {
        text_free(t);
        return true;
    }
    /* (A span whose every granule holds addresses of a copy's own, a small library's PLT: nothing in it to share or fill as touched.) */
    for (g = 0; g < t->granules && bit(t->own, g); g++) { }
    if (g == t->granules) {
        text_free(t);
        return true;
    }
    t->kept = !eager;
    if (t->sec_size) t->sec = mg_section_create_code(t->sec_size);
    if (!eager && t->sec_size) {
        t->file = mg_file_open(src->path, MG_O_READ, &err);
        t->filled = (u8 *)calloc(t->pages / 8 + 1, 1);
        mg_lock_init(&t->lock);
        if (!t->file || !t->filled || !pages_new(lib, t) || !range_add(lib)) eager = "its file could not be opened again";
        else t->demand = true;
        if (eager) {
            pages_drop(lib);
            if (!src->keyed && !t->shown) {
                text_free(t);
                return true;
            }
        }
    }
    if ((t->sec_size && !t->sec) || (!t->demand && t->sec_size && !span_write(t, span))) {
        mg_warn("ld: %s: no section for its code (%u KB): a private copy of it", lib->name, (unsigned)(size >> 10));
        if (t->demand) pages_drop(lib);
        text_free(t);
        return true;
    }
    /*
     * Its granules of its own kept while the span is swapped: the views go where the span's reservation was, at once. (Their
     * segments' pages: one of none is not committed, and zero where the granule is committed again. Whatever made them its
     * own: 32-bit ARM's words of its own addresses, or the tests' mg_ld_text_test_own on a processor that has none.)
     */
    for (g = 0; g < t->granules && !bit(t->own, g); g++) { }
    if (g < t->granules) {
        own_bytes = (u8 **)mg_alloc(t->granules * sizeof(*own_bytes));
        for (g = 0; g < t->granules; g++) {
            size_t k;
            if (!bit(t->own, g)) continue;
            own_bytes[g] = (u8 *)mg_alloc(G);
            for (k = 0; k < G / MG_PAGE; k++)
                if (t->prot[g * (G / MG_PAGE) + k]) memcpy(own_bytes[g] + k * MG_PAGE, span + g * G + k * MG_PAGE, MG_PAGE);
        }
    }
    for (i = 0; i < lib->nparts && lib->parts[i].at != span; i++) { }
    if (i == lib->nparts) {
        own_free(own_bytes, t->granules);
        if (t->demand) pages_drop(lib);
        text_free(t);
        return true;
    }
    lib->text = t;
    taken = test_takes(lib);
    if (!taken) mg_mem_hold_places(true);
    mg_mem_release(span, size);
    lib->parts[i] = lib->parts[--lib->nparts];
    if (taken) test_take_span(lib, span, size);
    mapped = map_span(lib, t, span);
    had = mapped || mg_mem_reserve_at(span, size) == span;
    if (!taken) mg_mem_hold_places(false);
    if (!mapped) {
        /*
         * Taken meanwhile: its span again as its own, the patched bytes from the file and the edits, if it can still be had.
         *
         * Where it cannot, the load does not fail: the library is mapped again, at other addresses (load_lib_as). bionic's
         * linker never meets this -- it reserves a library's range and maps the segments over the reservation, MAP_FIXED,
         * which takes the place without giving it back. Windows 10 Mobile has no placeholders (VirtualAlloc2 and
         * MapViewOfFile3 came with 1803): a view goes only where nothing is, and for the moment between the span given back
         * and its views mapped, any thread's allocation may land there. The app's mappings and views go to the highest
         * stretch that holds them on a 32-bit host (bionic/mg_libc_mem.c), and a library just mapped at the top is that
         * stretch. Discord 359.20 on a Lumia 950 XL (0.1.0.957), React Native's new architecture starting with Google Play
         * services' code in its process: libreact_codegen_RNCSlider.so lost its span so and did not load,
         * libappmodules.so was linked without it, its import of RNCSliderProps's VTT bound to 0, and Fabric's registry
         * ended the app reading the VTT's third word, at address 8, as it made the slider's component descriptor. (The app's
         * mappings and views wait for that moment now, mg_mem_hold_places: only the system's own allocations could come first.)
         */
        bool added;
        lib->text = NULL;
        if (t->demand) pages_drop(lib);
        if (!had) {
            mg_warn("ld: %s: its code's addresses were taken by another allocation as it was being loaded (in the moment they were given "
                    "back for its text's views): it is mapped again, at other addresses", lib->name);
            own_free(own_bytes, t->granules);
            text_free(t);
            return false;
        }
        mg_warn("ld: %s: the views of its code could not be put where its copy was: a private copy of it", lib->name);
        added = part_add(lib, span, size, false);
        if (!added) mg_mem_release(span, size);
        if (!added || !mg_mem_commit(span, size, MG_PROT_RW) || !read_span(t, src, t->tlo, span, size)) {
            mg_warn("ld: %s: its private copy could not be made where its code was: it is mapped again, at other addresses", lib->name);
            own_free(own_bytes, t->granules);
            text_free(t);
            return false;
        }
        apply_edits(t, t->tlo, span, size, 0);
        own_free(own_bytes, t->granules);
        text_free(t);
        return true;
    }
    for (g = 0; own_bytes && g < t->granules; g++)
        if (own_bytes[g]) memcpy(span + g * G, own_bytes[g], G);
    own_free(own_bytes, t->granules);
    t->users = 1;
    lib->text_made = true;
    if (!span_protected(lib, t, src->fh != NULL)) return false;
    mg_lock_acquire(&g_texts_lock);
    t->next = g_texts;
    g_texts = t;
    mg_lock_release(&g_texts_lock);
    if (t->demand) hook_reads();
#if MG_ARCH_ARM32
    record_made(t, lib, src);
#endif
    if (t->shown)
        mg_info("ld: %s: %u KB of its %u KB of code and read-only data are views of its file%s, %u pages of them made the app's own for the patch",
                lib->name, (unsigned)((u64)t->nshown * G >> 10), (unsigned)(size >> 10),
                t->sec_size ? ", the rest a section's" : t->nshown < t->granules ? ", the rest its own" : "", (unsigned)t->nedited);
    else if (t->demand)
        mg_info("ld: %s: %u KB of its code and read-only data in a section%s, filled as it is touched%s", lib->name, (unsigned)(size >> 10),
                t->keyed ? " its copies in other scopes share" : "",
                mg_ld_text_span_committed(lib) ? " (granules with addresses of each copy's own are private)" : "");
    else
        mg_info("ld: %s: %u KB of its code and read-only data in a section its copies in other scopes share, filled whole (%s)%s", lib->name,
                (unsigned)(size >> 10), eager, mg_ld_text_span_committed(lib) ? " (granules with addresses of each copy's own are private)" : "");
    return true;
}

/* ------------------------------------------------------------------ another copy */

static volatile i32 g_records_taken;    /* the texts of this process that were made of records (mg_ld_records_doubted) */

/* The bytes of a text that are in memory made for it: its section's filled so far, or all of them, and the pages of the file's views that each copy made its own. */
static u64 text_filled(const mg_ld_text *t)
{
    return (t->demand ? (u64)t->nfilled * MG_PAGE : t->sec_size) + (u64)t->nedited * MG_PAGE * (u64)t->users;
}

void mg_ld_text_clone(mg_lib *lib)
{
    mg_ld_text *t = lib->text;
    mg_addr delta = (mg_addr)lib->base - t->base0;
    u32 i;
    int k;
    /* Its islands as the first copy's patch made them, the words of addresses of its own moved; relocation's stubs after them. */
    for (k = 0; k < 2; k++) {
        size_t len = t->island_len[k], commit = MG_ALIGN_UP(len, (size_t)MG_PAGE);
        if (!len || !lib->island[k]) continue;
        if (commit > lib->island_size[k] || !mg_mem_commit(lib->island[k], commit, MG_PROT_RW)) {
            mg_err("ld: %s: its island could not be made: its patched code will not work", lib->name);
            continue;
        }
        memcpy(lib->island[k], t->island[k], len);
        for (i = 0; i < t->nisland_abs[k]; i++) {
            mg_addr v;
            memcpy(&v, lib->island[k] + t->island_abs[k][i], sizeof(v));
            v += delta;
            memcpy(lib->island[k] + t->island_abs[k][i], &v, sizeof(v));
        }
        lib->island_committed[k] = commit;
        lib->island_used[k] = len;
        lib->island_patched[k] = len;
    }
    /* Its traps where the first copy's are in it (oldest last, as the patch pushed them). */
    for (i = t->nsvc; i-- > 0;) {
        mg_svc_site *s = (mg_svc_site *)mg_alloc(sizeof(*s));
        s->pc = t->svc[i] + (mg_addr)lib->base;
        s->watched = false;
        s->tp_reg = t->svc_reg[i];
        s->use = 0;
        s->use_offset = 0;
        s->next = lib->svc_sites;
        lib->svc_sites = s;
    }
    /* (Its pages of code it unpacks as it runs, which it walks when it has: x86/mg_patch_x86.c, mg_patch_unpacked.) */
    if (t->packed) {
        lib->packed = (u8 *)mg_alloc(t->npacked);
        memcpy(lib->packed, t->packed, t->npacked);
    }
    lib->stats = t->stats;
    lib->patch_stats = t->stats;
    lib->patched = true;
    if (t->recorded && t->users == 1) {
        lib->text_made = true;
        mg_atomic_add(&g_records_taken, 1);
        if (lib->text_spanned)
            mg_info("ld: %s: %u KB of its code and read-only data shown from the file an earlier start made of them, patched (%u words of the app's own; %u KB of islands)",
                    lib->name, (unsigned)((t->thi - t->tlo) >> 10), (unsigned)t->nabs, (unsigned)((t->island_len[0] + t->island_len[1]) >> 10));
        else if (!t->shown && !t->demand)
            mg_info("ld: %s: %u KB of its code and read-only data copied whole, its patch as an earlier start of the app's found it (%u places, %u KB of islands)",
                    lib->name, (unsigned)((t->thi - t->tlo) >> 10), (unsigned)t->nedits, (unsigned)((t->island_len[0] + t->island_len[1]) >> 10));
        else if (t->shown)
            mg_info("ld: %s: %u KB of its %u KB of code and read-only data are views of its file, its patch as an earlier start of the app's found it (%u places, "
                    "in %u pages made the app's own; %u KB of islands)", lib->name, (unsigned)((u64)t->nshown * G >> 10),
                    (unsigned)((t->thi - t->tlo) >> 10), (unsigned)t->nedits, (unsigned)t->nedited, (unsigned)((t->island_len[0] + t->island_len[1]) >> 10));
        else
            mg_info("ld: %s: %u KB of its code and read-only data in a section, filled as it is touched, its patch as an earlier start of the app's found it (%u "
                    "places, %u KB of islands)", lib->name, (unsigned)((t->thi - t->tlo) >> 10), (unsigned)t->nedits, (unsigned)((t->island_len[0] + t->island_len[1]) >> 10));
        return;
    }
    mg_info("ld: %s: %u KB of text shared with scope %d's copy (%u KB of it filled so far%s), %u KB its own", lib->name,
            (unsigned)((t->thi - t->tlo - mg_ld_text_span_committed(lib)) >> 10), t->first_scope,
            (unsigned)(text_filled(t) >> 10), t->shown ? "; the rest views of its file" : "", (unsigned)(mg_ld_text_span_committed(lib) >> 10));
}

/* ------------------------------------------------------------------ a text's record on disk */

/*
 * What the patch of a library found, kept for the app's next start. Each start looked through the whole of a library's code three
 * times -- to count what its islands are to hold (mg_ld.c, island_estimate), to patch it, and to find the patch's bytes
 * against the file's (record_edits) -- and so read all of it, though it is then filled as touched: the WebView's library,
 * 69 MB, took 0.9 to 1.9 s of every start that shows a page on users' phones (reports of 0.1.0.980), YouTube ReVanced
 * Extended's among them, and Unity's libil2cpp.so 0.8 to 2.4.
 *
 * The record is the text's own: the layout it is of, its edits, the words of addresses of the library's own, its islands,
 * traps and counts. The next start makes a text of it in the process before the library is mapped (mg_ld_text_islands),
 * and the library is then mapped as another scope's copy of that text is: nothing is walked, and of its code only the
 * pages that are touched are read.
 *
 * It is good for the same bytes (the entry's CRC-32 and size; of a file of its own, the runtime's and those an app unpacks for
 * itself, its size, times and number, one record a name), the same patch -- this build of Megler (record_build), the patcher's
 * flags (mg_patch_env) and the place of the guest's thread pointer where it reads it, which its islands name -- and the same layout.
 * With anything else the library is patched as before, and its record made anew. A record holds no address but the first
 * copy's own, whose words it knows: a library whose patch writes one of the core's (the kernel's user helpers', a system
 * call led out to the core) has none, nor has a packed one, one that is not filled as touched, one of less code than
 * RECORD_FROM (walked as fast as a file is read). The files lie beside the app's other caches of Megler's making
 * (<data>/apps/<package>/ld-cache, mg_ld_set_record_dir), a few kilobytes each; those of another build go as the first of
 * this one is written, all of them after an end on a fault that came in a start which took one (mg_ld_records_doubted), and
 * Android's "Clear cache" takes them too.
 *
 * And Megler is updated often, and a record is of one build: each app's first start after an update looked through its libraries
 * again (the HP Elite x3, 0.1.0.989: 4.0 s of it Unity's libil2cpp.so, 2.2 the WebView's). Its code is compiled out of its
 * sight then (megler_compile_ahead_only), and in that process the records are made too, of the libraries the earlier
 * build's records name, which are those the app has loaded (record_before; mg_ld.c, mg_ld_records_ahead).
 *
 * The flag no-ld-records neither reads nor writes them; ld-check-records patches every library as if there were none and says
 * whether its record agrees with what the patch found.
 */
#if MG_ARCH_ARM32
enum { RECORD_MAGIC = 0x3152544D, RECORD_FROM = 256 << 10, RECORD_MOST = 16 << 20 };

typedef struct record_head {
    u32 magic, size;            /* the whole record's size in bytes */
    u64 sum;                    /* FNV-1a of what follows this field */
    u32 build, crc, env, map_size, below, isl;
    u32 tp[8];                  /* where the guest's thread pointer is (record_tp) */
    u64 file_size, stamp;
    u32 vmin, vmax, tlo, thi, base0;
    u32 nedits, pool, nabs, nsvc, island_len[2], nisland_abs[2];
    mg_ld_stats stats;
    char name[80];
} record_head;

static char *g_record_dir;
static size_t g_record_from = RECORD_FROM;
static volatile i32 g_records = -1, g_records_checked = -1;

/* The libraries that records of other builds name, each once, as the folder was before any of this build's was written: by their
   file's name, and whether the record was of an APK's entry (its CRC-32 known) or of a file of its own. */
enum { BEFORE_MOST = 64 };
static struct {
    char *name;
    bool keyed;
} g_before[BEFORE_MOST];
static int g_nbefore;

static u32 record_build(void);

static MG_HOSTCB void record_before(const char *name, bool is_dir, void *user)
{
    char ours[12];
    const size_t n = strlen(name);
    bool keyed;
    int i;
    (void)user;
    snprintf(ours, sizeof(ours), "%08x-", (unsigned)record_build());
    /* (<build>-<CRC-32>-<library>.text, <build>-file-<library>.text: record_path.) */
    if (is_dir || n < 20 || strcmp(name + n - 5, ".text") || name[8] != '-' || !strncmp(name, ours, 9) || g_nbefore == BEFORE_MOST) return;
    keyed = strncmp(name + 9, "file-", 5) != 0;
    if (keyed && name[17] != '-') return;
    name += keyed ? 18 : 14;
    for (i = 0; i < g_nbefore; i++)
        if (g_before[i].keyed == keyed && !strncmp(g_before[i].name, name, strlen(g_before[i].name)) && !strcmp(name + strlen(g_before[i].name), ".text")) return;
    g_before[g_nbefore].name = mg_strdup(name);
    g_before[g_nbefore].name[strlen(name) - 5] = 0;
    g_before[g_nbefore++].keyed = keyed;
}

bool mg_ld_record_before(int i, const char **name, bool *keyed)
{
    if (i < 0 || i >= g_nbefore) return false;
    *name = g_before[i].name;
    *keyed = g_before[i].keyed;
    return true;
}

void mg_ld_records_note_before(void)
{
    while (g_nbefore) free(g_before[--g_nbefore].name);
    if (g_record_dir) mg_path_list(g_record_dir, record_before, NULL, NULL);
}

void mg_ld_set_record_dir(const char *dir)
{
    free(g_record_dir);
    g_record_dir = dir && dir[0] ? mg_strdup(dir) : NULL;
    if (mg_compile_only()) mg_ld_records_note_before();
}
void mg_ld_text_test_record_from(size_t size) { g_record_from = size ? size : RECORD_FROM; }
void mg_ld_text_test_records_checked(bool on) { g_records_checked = on ? 1 : 0; }

static bool records_on(void)
{
    if (g_records < 0) g_records = mg_flag("no-ld-records") ? 0 : 1;
    return g_records > 0 && g_record_dir;
}
static bool records_checked(void)
{
    if (g_records_checked < 0) g_records_checked = mg_flag("ld-check-records") ? 1 : 0;
    return g_records_checked > 0;
}

static u64 fnv(u64 h, const void *p, size_t n)
{
    const u8 *b = (const u8 *)p;
    while (n--) h = (h ^ *b++) * 1099511628211ull;
    return h;
}
static const u64 FNV = 14695981039346656037ull;

/*
 * This build's patcher: the program's own identity, and when the patcher's files were compiled for one that has none. A build may say instead what its patcher's sources are, core/src/ld
 * and core/src/arm (MG_PATCHER_SUM: tools/build-player-qnx.sh of megler-bb10): most updates of Megler's leave them as they were, and what one found is good for the next then. On
 * BlackBerry 10 the look through the WebView's 69 MB was 14 s of the first app's compile after each update. RECORD_FORM is to be raised where a library would be patched
 * otherwise for a reason outside of the two folders.
 */
#define RECORD_FORM 1u
static u32 record_build(void)
{
#if defined(MG_PATCHER_SUM)
    static u32 build;
    if (!build) build = (u32)fnv(FNV, &(u32[2]){ MG_PATCHER_SUM, RECORD_FORM }, 2 * sizeof(u32)) | 1u;
    return build;
#else
    static const char when[] = __DATE__ " " __TIME__;
    static u32 build;
    if (!build) {
        u64 h = fnv(fnv(FNV, when, sizeof(when)), mg_patch_build(), strlen(mg_patch_build()));
        h = fnv(h, mg_ld_build(), strlen(mg_ld_build()));
        h = fnv(h, &(u64){ mg_core_image_identity(FNV) }, sizeof(u64));
        build = (u32)(h ^ h >> 32) | 1u;
    }
    return build;
#endif
}

static void record_tp(u32 tp[8])
{
    mg_addr start = 0;
    int count = 0;
    memset(tp, 0, 8 * sizeof(u32));
    if (mg_guest_tp_chain(&start, &tp[4], &count)) {
        tp[0] = 2;
        tp[1] = (u32)start;
        tp[2] = (u32)count;
    } else if (mg_guest_tp_where(&tp[1], &tp[2])) {
        tp[0] = 1;
    }
}

static char *record_path(const char *name, bool keyed, u32 crc)
{
    return keyed ? mg_sprintf("%s/%08x-%08x-%s.text", g_record_dir, (unsigned)record_build(), (unsigned)crc, name)
                 : mg_sprintf("%s/%08x-file-%s.text", g_record_dir, (unsigned)record_build(), name);
}

/* The bytes a record of these counts has. */
static u64 record_size(const record_head *h)
{
    return sizeof(*h) + (u64)h->nedits * sizeof(text_edit) + h->pool + (u64)h->nabs * sizeof(mg_addr) + (u64)h->nsvc * (sizeof(mg_addr) + 1) +
           h->island_len[0] + h->island_len[1] + ((u64)h->nisland_abs[0] + h->nisland_abs[1]) * sizeof(u32);
}

/*
 * On BlackBerry 10 the records are one folder for every app (megler_run_config.ld_records_dir), and an app keeps the Megler it was made with until it is updated. With
 * two Meglers on the phone each start of one took the other's records away, and the next start of the other looked through the WebView's 69 MB again, 15 s and more: so
 * those of the other build used last stay beside this one's.
 */
static char g_record_other[12];
#if defined(__QNXNTO__)
static MG_HOSTCB void record_newest(const char *name, bool is_dir, void *newest)
{
    char ours[12], *path;
    mg_stat st;
    snprintf(ours, sizeof(ours), "%08x-", (unsigned)record_build());
    if (is_dir || strlen(name) < 10 || name[8] != '-' || !strncmp(name, ours, 9)) return;
    path = mg_sprintf("%s/%s", g_record_dir, name);
    if (mg_path_stat(path, &st, NULL) && st.mtime_ns > *(i64 *)newest) {
        *(i64 *)newest = st.mtime_ns;
        snprintf(g_record_other, sizeof(g_record_other), "%.9s", name);
    }
    free(path);
}
#endif

/* A file of the records' folder goes: of another build than this, or, with `all`, any. */
static MG_HOSTCB void record_old(const char *name, bool is_dir, void *all)
{
    char ours[12];
    if (!all && g_record_other[0] && !strncmp(name, g_record_other, 9)) return;
    snprintf(ours, sizeof(ours), "%08x-", (unsigned)record_build());
    if (!is_dir && (all || strncmp(name, ours, strlen(ours)))) {
        char *path = mg_sprintf("%s/%s", g_record_dir, name);
        mg_path_remove(path, NULL);
        free(path);
    }
}

/* (An app that unpacks a library under a new name at each start would leave a record each time that nothing reads again.) */
#if defined(__QNXNTO__)
enum { RECORDS_MOST = 1500 };       /* (of all the apps, and of two builds) */
#else
enum { RECORDS_MOST = 256 };
#endif
static MG_HOSTCB void record_count(const char *name, bool is_dir, void *n)
{
    (void)name;
    if (!is_dir) ++*(int *)n;
}

/* Once a process, as it is to write its first: the records of other builds go, and all of them where they are too many. */
static void records_clean(void)
{
    static bool all = true;
    int kept = 0;
#if defined(__QNXNTO__)
    i64 newest = 0;
    g_record_other[0] = 0;
    mg_path_list(g_record_dir, record_newest, &newest, NULL);
#endif
    mg_path_list(g_record_dir, record_old, NULL, NULL);
    mg_path_list(g_record_dir, record_count, &kept, NULL);
    if (kept > RECORDS_MOST) mg_path_list(g_record_dir, record_old, &all, NULL);
}
void mg_ld_text_test_records_clean(void) { if (g_record_dir) records_clean(); }

static u8 *put(u8 *to, const void *from, size_t n)
{
    if (n) memcpy(to, from, n);
    return to + n;
}

bool mg_ld_record_there(const char *name, const lib_source *src)
{
    char *path;
    mg_stat st;
    bool there;
    if (!records_on()) return false;
    path = record_path(name, src->keyed, src->crc);
    there = mg_path_stat(path, &st, NULL);
    free(path);
    return there;
}

static void record_save(mg_ld_text *t)
{
    static volatile i32 cleaned;
    record_head h;
    u8 *b, *p;
    char *path, *part;
    int k, err = 0;
    if ((!t->keyed && !t->stamp) || !t->kept || t->packed || t->stats.kuser_words || t->stats.svc_led_out || t->thi - t->tlo < g_record_from ||
        strlen(t->name) >= sizeof(h.name)) return;
    memset(&h, 0, sizeof(h));
    h.magic = RECORD_MAGIC;
    h.build = record_build();
    h.crc = t->keyed ? t->crc : 0;
    h.stamp = t->stamp;
    h.env = t->env;
    h.map_size = (u32)t->map_size;
    h.below = (u32)t->below;
    h.isl = (u32)t->isl;
    record_tp(h.tp);
    h.file_size = t->file_size;
    h.vmin = t->vmin;
    h.vmax = t->vmax;
    h.tlo = t->tlo;
    h.thi = t->thi;
    h.base0 = t->base0;
    h.nedits = t->nedits;
    h.pool = t->nedits ? t->edits[t->nedits - 1].at + t->edits[t->nedits - 1].len : 0;
    h.nabs = t->nabs;
    h.nsvc = t->nsvc;
    for (k = 0; k < 2; k++) {
        h.island_len[k] = (u32)t->island_len[k];
        h.nisland_abs[k] = t->nisland_abs[k];
    }
    h.stats = t->stats;
    snprintf(h.name, sizeof(h.name), "%s", t->name);
    if (record_size(&h) > RECORD_MOST) return;
    h.size = (u32)record_size(&h);
    b = (u8 *)mg_alloc(h.size);
    p = put(b + sizeof(h), t->edits, h.nedits * sizeof(text_edit));
    p = put(p, t->pool, h.pool);
    p = put(p, t->abs, h.nabs * sizeof(mg_addr));
    p = put(p, t->svc, h.nsvc * sizeof(mg_addr));
    p = put(p, t->svc_reg, h.nsvc);
    for (k = 0; k < 2; k++) {
        p = put(p, t->island[k], h.island_len[k]);
        p = put(p, t->island_abs[k], h.nisland_abs[k] * sizeof(u32));
    }
    memcpy(b, &h, sizeof(h));
    h.sum = fnv(FNV, b + offsetof(record_head, build), h.size - offsetof(record_head, build));
    memcpy(b, &h, sizeof(h));
    t->sum = h.sum;
    mg_path_mkdirs(g_record_dir);
    if (!mg_atomic_xchg(&cleaned, 1)) records_clean();
    path = record_path(t->name, t->keyed, t->crc);
    part = mg_sprintf("%s.part", path);
    if (!mg_file_write_all(part, b, h.size) || !mg_path_rename(part, path, &err)) {
        mg_warn("ld: %s: the record of its patch could not be written (%s)", t->name, path);
        mg_path_remove(part, NULL);
        t->sum = 0;
    } else {
        mg_info("ld: %s: what its patch found is kept for the app's next start (%u KB)", t->name, (unsigned)((h.size + 1023) >> 10));
    }
    free(path);
    free(part);
    free(b);
}

static const u8 *take(const u8 *from, void *to, size_t n)
{
    if (n) memcpy(to, from, n);
    return from + n;
}

/* The text the library's record is of, its section and its file not opened yet; NULL where there is no record, or it is not this library's as it is now. */
static mg_ld_text *record_load(const mg_lib *lib, const lib_source *src)
{
    char *path = record_path(lib->name, src->keyed, src->crc);
    size_t size = 0;
    u8 *b = mg_file_read_all(path, &size);
    const u8 *p;
    record_head h;
    mg_ld_text *t = NULL;
    u32 tp[8], i;
    int k;
    free(path);
    if (!b) return NULL;
    record_tp(tp);
    if (size < sizeof(h)) goto out;
    memcpy(&h, b, sizeof(h));
    if (h.magic != RECORD_MAGIC || h.size != size || record_size(&h) != size || h.sum != fnv(FNV, b + offsetof(record_head, build), size - offsetof(record_head, build)) ||
        h.build != record_build() || h.crc != (src->keyed ? src->crc : 0) || h.stamp != (src->keyed ? 0 : src->stamp) || h.file_size != src->size ||
        h.env != mg_patch_env(lib) ||
        h.vmin != lib->vmin || h.vmax != lib->vmax || h.tlo != lib->tlo || h.thi != lib->thi || strncmp(h.name, lib->name, sizeof(h.name)) ||
        h.island_len[0] > h.below || h.island_len[1] > h.isl)
        goto out;
    /* (Where the guest's thread pointer is, for a library that reads it: a slot Windows gives each process anew as it starts.) */
    if (h.stats.tp_reads && memcmp(h.tp, tp, sizeof(tp))) {
        static volatile i32 said;
        if (!mg_atomic_xchg(&said, 1))
            mg_info("ld: %s: the record of its patch is of another place of the guest's thread pointer (%u, 0x%x; now %u, 0x%x): it is patched anew (said once)",
                    lib->name, (unsigned)h.tp[1], (unsigned)h.tp[2], (unsigned)tp[1], (unsigned)tp[2]);
        goto out;
    }
    t = text_new(lib, src, h.map_size, h.below, h.isl);
    t->base0 = h.base0;
    t->stats = h.stats;
    t->nedits = h.nedits;
    t->nabs = h.nabs;
    t->nsvc = h.nsvc;
    t->edits = (text_edit *)mg_alloc((size_t)(h.nedits + 1) * sizeof(text_edit));
    t->pool = (u8 *)mg_alloc((size_t)h.pool + 1);
    t->abs = (mg_addr *)mg_alloc((size_t)(h.nabs + 1) * sizeof(mg_addr));
    t->svc = (mg_addr *)mg_alloc((size_t)(h.nsvc + 1) * sizeof(mg_addr));
    t->svc_reg = (i8 *)mg_alloc((size_t)h.nsvc + 1);
    p = take(b + sizeof(h), t->edits, h.nedits * sizeof(text_edit));
    p = take(p, t->pool, h.pool);
    p = take(p, t->abs, h.nabs * sizeof(mg_addr));
    p = take(p, t->svc, h.nsvc * sizeof(mg_addr));
    p = take(p, t->svc_reg, h.nsvc);
    for (k = 0; k < 2; k++) {
        t->island_len[k] = h.island_len[k];
        t->nisland_abs[k] = h.nisland_abs[k];
        if (h.island_len[k]) p = take(p, t->island[k] = (u8 *)mg_alloc(h.island_len[k]), h.island_len[k]);
        if (h.nisland_abs[k]) p = take(p, t->island_abs[k] = (u32 *)mg_alloc(h.nisland_abs[k] * sizeof(u32)), h.nisland_abs[k] * sizeof(u32));
    }
    for (i = 0; i < t->nabs; i++)
        if (t->abs[i] >= t->tlo && t->abs[i] < t->thi) bit_set(t->own, (size_t)((t->abs[i] - t->tlo) / G));
    t->recorded = true;
    t->sum = h.sum;
out:
    free(b);
    return t;
}

/*
 * The app ended on a fault or an abort (run/mg_run.c, its end told already). Where this start took libraries' patches from
 * records, the records go, and the next start patches anew: a record's sum tells what a disk did to it, not what the phone's
 * memory did before the sum was made (a Lumia 650 of the tests flips a bit of some pages), and with one wrong record the app
 * would end so at each start until Megler's next version. An app that ends for a reason of its own patches at every second start.
 */
void mg_ld_records_doubted(void)
{
    static bool all = true;
    const int taken = mg_atomic_xchg(&g_records_taken, 0);
    if (!taken || !g_record_dir) return;
#if defined(__QNXNTO__)
    /*
     * (One folder for every app here: an app that ends so for a reason of its own took all the others' records with it, and each looked through the WebView's 69 MB again. The first
     * such end is noted, and the records go at a second within ten minutes.)
     */
    {
        char *noted = mg_sprintf("%s/doubted.txt", g_record_dir);
        mg_stat st;
        const bool again = mg_path_stat(noted, &st, NULL) && (i64)mg_time_realtime_ns() - st.mtime_ns < 600ll * 1000000000ll;
        if (!again) mg_file_write_all(noted, "", 0);
        free(noted);
        if (!again) return;
    }
#endif
    mg_path_list(g_record_dir, record_old, &all, NULL);
    mg_info("ld: the app's end came in a start that took %d libraries' patches from records: they go, and its next start patches anew", taken);
}

/* Two texts' own words set apart from their bases, for record_made's comparison: `t`'s pool with each word of its own addresses as from base 0. */
static u8 *pool_from_zero(const mg_ld_text *t, u32 *size)
{
    u32 n = t->nedits ? t->edits[t->nedits - 1].at + t->edits[t->nedits - 1].len : 0, i, e = 0;
    u8 *b = (u8 *)mg_alloc((size_t)n + 1);
    memcpy(b, t->pool ? t->pool : b, t->pool ? n : 0);
    for (i = 0; i < t->nabs; i++) {
        mg_addr v;
        u32 at;
        while (e < t->nedits && t->edits[e].va + t->edits[e].len <= t->abs[i]) e++;
        if (e == t->nedits || t->edits[e].va > t->abs[i] || t->edits[e].va + t->edits[e].len < t->abs[i] + sizeof(v)) continue;
        at = t->edits[e].at + (u32)(t->abs[i] - t->edits[e].va);
        memcpy(&v, b + at, sizeof(v));
        v -= t->base0;
        memcpy(b + at, &v, sizeof(v));
    }
    *size = n;
    return b;
}

static bool islands_agree(const mg_ld_text *a, const mg_ld_text *b, int k)
{
    size_t i;
    if (a->island_len[k] != b->island_len[k] || a->nisland_abs[k] != b->nisland_abs[k] ||
        (a->nisland_abs[k] && memcmp(a->island_abs[k], b->island_abs[k], a->nisland_abs[k] * sizeof(u32)))) return false;
    for (i = 0; i + 4 <= a->island_len[k]; i += 4) {
        u32 x, y, j;
        memcpy(&x, a->island[k] + i, 4);
        memcpy(&y, b->island[k] + i, 4);
        if (x == y) continue;
        for (j = 0; j < a->nisland_abs[k] && a->island_abs[k][j] != i; j++) { }
        if (j == a->nisland_abs[k] || x - a->base0 != y - b->base0) return false;
    }
    return true;
}

static volatile i32 g_records_agreed, g_records_differed;
void mg_ld_text_test_records_counted(int *agreed, int *differed) { *agreed = g_records_agreed; *differed = g_records_differed; }

/* A text was made of a copy patched here: kept for the next start; or, to check, compared with the record there is. */
static void record_made(mg_ld_text *t, mg_lib *lib, const lib_source *src)
{
    if (!records_on()) return;
    if (records_checked()) {
        mg_ld_text *r = record_load(lib, src);
        if (r) {
            u32 n = 0, m = 0;
            u8 *x = pool_from_zero(t, &n), *y = pool_from_zero(r, &m);
            const char *differs = r->map_size != t->map_size || r->below != t->below || r->isl != t->isl ? "its layout"
                                : r->nedits != t->nedits || (t->nedits && memcmp(r->edits, t->edits, t->nedits * sizeof(text_edit))) ? "the places it changed"
                                : r->nabs != t->nabs || (t->nabs && memcmp(r->abs, t->abs, t->nabs * sizeof(mg_addr))) ? "the words of its own addresses"
                                : n != m || memcmp(x, y, n) ? "the bytes it wrote"
                                : r->nsvc != t->nsvc || (t->nsvc && (memcmp(r->svc, t->svc, t->nsvc * sizeof(mg_addr)) || memcmp(r->svc_reg, t->svc_reg, t->nsvc))) ? "its traps"
                                : !islands_agree(r, t, 0) || !islands_agree(r, t, 1) ? "its islands"
                                : memcmp(&r->stats, &t->stats, sizeof(t->stats)) ? "its counts" : NULL;
            free(x);
            free(y);
            text_free(r);
            mg_atomic_add(differs ? &g_records_differed : &g_records_agreed, 1);
            if (differs) mg_err("ld: %s: the record of its patch does not agree with the patch made anew: %s", lib->name, differs);
            else mg_info("ld: %s: the record of its patch agrees with the patch made anew", lib->name);
            if (!differs) return;
        }
    }
    record_save(t);
}
#else
void mg_ld_set_record_dir(const char *dir) { (void)dir; }
void mg_ld_records_note_before(void) { }
bool mg_ld_record_before(int i, const char **name, bool *keyed) { (void)i; (void)name; (void)keyed; return false; }
bool mg_ld_record_there(const char *name, const lib_source *src) { (void)name; (void)src; return false; }
void mg_ld_records_doubted(void) { }
void mg_ld_text_test_record_from(size_t size) { (void)size; }
void mg_ld_text_test_records_checked(bool on) { (void)on; }
void mg_ld_text_test_records_counted(int *agreed, int *differed) { *agreed = *differed = 0; }
void mg_ld_text_test_records_clean(void) { }
#endif

void mg_ld_text_let_go(mg_ld_text *t)
{
    if (!t) return;
    mg_lock_acquire(&g_texts_lock);
    if (--t->users <= 0) {
        mg_ld_text **at;
        for (at = &g_texts; *at && *at != t; at = &(*at)->next) { }
        if (*at) *at = t->next;
    } else {
        t = NULL;
    }
    mg_lock_release(&g_texts_lock);
    text_free(t);
}

size_t mg_ld_text_islands(mg_lib *lib, const lib_source *src, mg_ld_text **held)
{
    mg_ld_text *t = NULL;
    size_t isl = 0;
    *held = NULL;
    if (!src->path || private_wanted() || !mg_section_code_views() || !mg_ld_text_span(lib, src)) return 0;
    if (src->keyed) {
        mg_lock_acquire(&g_texts_lock);
        t = text_find_locked(lib->name, src, mg_patch_env(lib), lib, 0, 0, 0);
        if (t) isl = t->isl;
        mg_lock_release(&g_texts_lock);
    }
#if MG_ARCH_ARM32
    if (!t && records_on() && !records_checked() && src->refill && (src->keyed || src->stamp) && !demand_refused(lib) && !mg_patch_lib_pristine(lib) &&
        lib->thi - lib->tlo >= g_record_from && (t = record_load(lib, src)) != NULL) {
        int err = 0;
        if (whole_copy(lib, src) || (!straight_make(t, src, false) && no_sections())) own_all(t);
        mg_lock_init(&t->lock);
        if (t->sec_size) {
            t->sec = mg_section_create_code(t->sec_size);
            t->file = mg_file_open(src->path, MG_O_READ, &err);
            t->filled = (u8 *)calloc(t->pages / 8 + 1, 1);
            if (!t->sec || !t->file || !t->filled) {
                text_free(t);
                return 0;
            }
            t->demand = true;
            hook_reads();
        }
        t->users = 1;
        isl = t->isl;
        *held = t;
        mg_lock_acquire(&g_texts_lock);
        t->next = g_texts;
        g_texts = t;
        mg_lock_release(&g_texts_lock);
    }
#endif
    return isl;
}

/* ------------------------------------------------------------------ the end */

void mg_ld_text_release(mg_lib *lib)
{
    mg_ld_text *t = lib->text;
    if (lib->text_seen) pages_drop(lib);
    parts_drop(lib, 0);
    free(lib->parts);
    lib->parts = NULL;
    lib->nparts = 0;
    lib->text = NULL;
    mg_ld_text_let_go(t);
}

/* ------------------------------------------------------------------ what is said of them */

bool mg_ld_text_info_of(const mg_lib *lib, mg_ld_text_info *out)
{
    const mg_ld_text *t = lib->text;
    memset(out, 0, sizeof(*out));
    if (!t) return false;
    out->bytes = t->thi - t->tlo;
    out->own = mg_ld_text_span_committed(lib);
    out->users = t->users;
    out->first_scope = t->first_scope;
    out->shared = !lib->text_made;
    out->demand = t->demand;
    out->recorded = t->recorded;
    out->filled = text_filled(t);
    out->shown = (u64)t->nshown * G;
    out->edited = (u64)t->nedited * MG_PAGE;
    return true;
}

void mg_ld_text_shown(u64 *shown, u64 *made)
{
    mg_ld_text *t;
    *shown = *made = 0;
    mg_lock_acquire(&g_texts_lock);
    for (t = g_texts; t; t = t->next) {
        *shown += (u64)t->nshown * G;
        *made += (u64)t->nedited * MG_PAGE * (u64)t->users;
    }
    mg_lock_release(&g_texts_lock);
}

void mg_ld_text_totals(u64 *bytes, u64 *filled, u64 *shared)
{
    mg_ld_text *t;
    *bytes = *filled = *shared = 0;
    mg_lock_acquire(&g_texts_lock);
    for (t = g_texts; t; t = t->next) {
        u64 span = t->thi - t->tlo;
        *bytes += span;
        *filled += text_filled(t);
        if (t->users > 1) *shared += (u64)(t->users - 1) * span;
    }
    mg_lock_release(&g_texts_lock);
}

bool mg_ld_text_describe(char *out, size_t cap)
{
    enum { MOST = 8 };
    const mg_ld_text *best[MOST];
    mg_ld_text *t;
    size_t n = 0, used = 0, i, k;
    out[0] = 0;
    mg_lock_acquire(&g_texts_lock);
    for (t = g_texts; t; t = t->next) {
        u64 span = t->thi - t->tlo;
        for (i = 0; i < n && best[i]->thi - best[i]->tlo >= span; i++) { }
        if (i >= MOST) continue;
        if (n < MOST) n++;
        for (k = n - 1; k > i; k--) best[k] = best[k - 1];
        best[i] = t;
    }
    for (i = 0; i < n && used + 80 < cap; i++) {
        const mg_ld_text *b = best[i];
        u64 span = b->thi - b->tlo;
        used += mg_put(out + used, cap - used, "%s%s %u KB of %u KB %s%s, %d cop%s", i ? "; " : "", b->name,
                       (unsigned)(text_filled(b) >> 10), (unsigned)(span >> 10), b->shown ? "its own, the rest its file's" : "filled",
                       b->demand && !b->shown ? " as touched" : "", b->users, b->users == 1 ? "y" : "ies");
        /* (What it would have taken, where a name was too long for the room: the end of that is what there is.) */
        if (used >= cap) used = cap - 1;
        if (b->failures) used += mg_put(out + used, cap - used, " (%d pages could not be read)", (int)b->failures);
        if (used >= cap) used = cap - 1;
    }
    mg_lock_release(&g_texts_lock);
    if (n && g_touched && used + 100 < cap)
        snprintf(out + used, cap - used, "; %d pages given their access as they were touched, in %d ms of the threads' time", (int)g_touched, (int)(g_touch_us / 1000));
    return n > 0;
}

/* ------------------------------------------------------------------ a fault not taken, said */

/* The copy whose span holds `a`, as the loader's list of libraries has it (not the fault handler's): NULL where none's does. */
static mg_lib *copy_at(mg_addr a)
{
    mg_lib *l;
    for (l = mg_ld_first_lib(); l; l = l->next)
        if (l->text && a >= (mg_addr)(l->base + l->tlo) && a < (mg_addr)(l->base + l->thi)) return l;
    return NULL;
}

/* One address's part of mg_ld_text_explain: what the list and the copy say of its page. */
static size_t explain_one(const char *what, mg_addr a, char *out, size_t cap)
{
    mg_lib *l = copy_at(a), *listed;
    i32 from = 0, i, n = g_nranges;
    size_t used = 0;
    mg_addr lo = 0, hi = 0;
    listed = range_next(a, a + 1, &from);
    for (i = 0; i < n && listed; i++)
        if (g_ranges[i].lib == listed && g_ranges[i].hi) {
            lo = g_ranges[i].lo;
            hi = g_ranges[i].hi;
        }
    if (!l && !listed) return 0;
#define SAY(...) (used += mg_put(out + used, used < cap ? cap - used : 0, __VA_ARGS__), used = used < cap ? used : cap)
    if (l) {
        const mg_ld_text *t = l->text;
        size_t pi = (size_t)((a - (mg_addr)(l->base + t->tlo)) / MG_PAGE);
        bool committed = false;
        int prot = -2;
        bool state = mg_mem_page_state((const void *)(l->base + t->tlo + (mg_addr)pi * MG_PAGE), &committed, &prot);
        SAY("\n  ld: %s %llx is %s+0x%llx, in the code its copies share (scope %d's copy, base %p, its span %p..%p; the text %s, %d copies, "
            "%u KB of %u KB filled, %d pages not read)", what, (unsigned long long)a, l->name, (unsigned long long)(a - (mg_addr)l->base),
            l->service_scope, (void *)l->base, (void *)(l->base + t->tlo), (void *)(l->base + t->thi),
            t->shown ? "shown from its file" : t->demand ? "filled as touched" : "filled whole", t->users,
            (unsigned)(text_filled(t) >> 10), (unsigned)((t->thi - t->tlo) >> 10), (int)t->failures);
        SAY("; its page %u: access %s, %s, %s in this copy, %s by the app, %s", (unsigned)pi,
            t->prot[pi] == MG_PROT_RX ? "RX" : t->prot[pi] == MG_PROT_R ? "R" : "none (no segment's)",
            as_filed(t, pi) ? "the file's own" : shown_page(t, pi) ? "the file's with the patch" :
            !t->demand || own_page(t, pi) || (t->filled && bit(t->filled, pi)) ? "filled" : "not filled",
            l->text_seen ? (bit(l->text_seen, pi) ? "given it" : "not given it") : "given it when mapped",
            l->text_app && bit(l->text_app, pi) ? "taken over" : "not taken over",
            own_page(t, pi) ? "in a granule of the copy's own" : shown_page(t, pi) ? "in a view of the file" : "in the text's views");
        if (state) SAY("; the host says it is %s, access %d", committed ? "committed" : "not committed", prot);
    }
    if (listed == l && l) SAY("; the fault handler's list has this copy there");
    else if (listed) SAY("; the fault handler's list has %s's copy of scope %d there (%p..%p), not this one", listed->name, listed->service_scope,
                         (void *)lo, (void *)hi);
    else SAY("; the fault handler's list has no copy there");
    if (g_declined_at && MG_ALIGN_DOWN(g_declined_at, (mg_addr)MG_PAGE) == MG_ALIGN_DOWN(a, (mg_addr)MG_PAGE))
        SAY("; its last fault there not taken: %s%s", g_declined_r == 0 ? "not the loader's (no segment's page, or the app's)"
                                                    : g_declined_r < 0 ? "its bytes could not be read or given their access"
                                                    : g_declined_prot >= -1 ? "given its access already, which does not allow the access"
                                                                            : "given its access already, an access its segment does not allow",
            g_declined_again ? " (one fault too many running at it)" : "");
#undef SAY
    return used;
}

size_t mg_ld_text_explain(mg_addr address, mg_addr pc, bool write, bool exec, char *out, size_t cap)
{
    size_t n;
    if (!cap) return 0;
    out[0] = 0;
    n = explain_one("the address", address, out, cap);
    if (pc && MG_ALIGN_DOWN(pc, (mg_addr)MG_PAGE) != MG_ALIGN_DOWN(address, (mg_addr)MG_PAGE)) n += explain_one("the pc", pc, out + n, cap - n);
    if (n && n + 80 < cap)
        n += mg_put(out + n, cap - n, "; the host said a %s, the address %s the pc", write ? "write" : exec ? "fetch" : "read",
                    address == pc ? "is" : "is not");
    return n < cap ? n : cap - 1;
}

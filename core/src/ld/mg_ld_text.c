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
    u64 file_size;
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
    u32 nsvc;
    mg_ld_stats stats;          /* what the patch did */
    /* per page of the span: its access (0: no segment's, MG_PROT_R, MG_PROT_RX); per granule: one with words of a copy's own */
    size_t pages, granules;
    u8 *prot, *own;
    mg_section *sec;
    int users, first_scope;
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

/* ------------------------------------------------------------------ the span */

bool mg_ld_text_span(mg_lib *lib)
{
    mg_addr first_rw = lib->vmax, end_ro = lib->vmin, thi;
    bool first_ro = false, exec_rw = false;
    int i;
    lib->tlo = lib->thi = 0;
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
    /* (Up to the granule below the first writable page, and no further than the read-only segments reach.) */
    if (end_ro < first_rw) first_rw = end_ro;
    thi = lib->vmin + MG_ALIGN_DOWN(first_rw - lib->vmin, G);
    if (thi <= lib->vmin) return false;
    lib->tlo = lib->vmin;
    lib->thi = thi;
    return true;
}

/* ------------------------------------------------------------------ texts */

static mg_ld_text *text_find_locked(const char *name, const lib_source *src, u32 env, const mg_lib *lib, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t;
    for (t = g_texts; t; t = t->next)
        if (t->users > 0 && t->crc == src->crc && t->file_size == src->size && t->env == env && !strcmp(t->name, name) &&
            !strcmp(t->path, src->path) && t->vmin == lib->vmin && t->vmax == lib->vmax && t->tlo == lib->tlo && t->thi == lib->thi &&
            t->map_size == map_size && t->below == below && t->isl == isl)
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
    /* (Known by its file and CRC-32, so that another copy can find it; and where views of a section run code.) */
    return src->keyed && src->path && !private_wanted() && mg_section_code_views();
}

static void text_free(mg_ld_text *t)
{
    if (!t) return;
    if (t->sec) mg_section_close(t->sec);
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
    free(t->prot);
    free(t->own);
    free(t);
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
 * The span's granules at `at` as a copy of `t` has them: runs of the text's views, and runs of granules of its own (words
 * of addresses of its own) reserved and committed. False, with nothing left of them, where a view or a reservation could
 * not be had there.
 */
static bool map_span(mg_lib *lib, mg_ld_text *t, u8 *at)
{
    size_t g = 0, n = t->granules;
    int from = lib->nparts;
    while (g < n) {
        size_t e = g + 1;
        bool own = bit(t->own, g);
        u8 *p = at + g * G;
        size_t len;
        while (e < n && bit(t->own, e) == own) e++;
        len = (e - g) * G;
        if (own) {
            if (mg_mem_reserve_at(p, len) != p) goto undo;
            if (!part_add(lib, p, len, false)) {
                mg_mem_release(p, len);
                goto undo;
            }
            if (!mg_mem_commit(p, len, MG_PROT_RW)) goto undo;
        } else {
            if (mg_section_map_private(t->sec, (u64)(g * G), len, p) != p) goto undo;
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
 * the views' pages and the copy's own granules alike. Pages of no segment stay no-access.
 */
static bool protect_span(mg_lib *lib, mg_ld_text *t)
{
    size_t i = 0;
    bool ok = true;
    while (i < t->pages) {
        size_t e = i + 1;
        u8 prot = t->prot[i];
        while (e < t->pages && t->prot[e] == prot) e++;
        if (prot) {
            u8 *p = lib->base + t->tlo + i * MG_PAGE;
            if (!mg_mem_protect(p, (e - i) * MG_PAGE, prot)) ok = false;
            else if (prot == MG_PROT_RX) mg_icache_flush(p, (e - i) * MG_PAGE);
        }
        i = e;
    }
    return ok;
}

u8 *mg_ld_text_reserve(mg_lib *lib, mg_ld_text *t, size_t map_size, size_t below)
{
    int tries;
    for (tries = 0; tries < 4; tries++) {
        u8 *map = (u8 *)mg_mem_reserve_lasting(map_size), *span, *rest;
        u8 *base;
        if (!map) break;
        /* (Given back, and taken again at once in parts: the island below, the span, the rest with the island above.) */
        mg_mem_release(map, map_size);
        base = map + below - lib->vmin;
        span = base + lib->tlo;
        rest = base + lib->thi;
        lib->nparts = 0;
        if (below && (mg_mem_reserve_at(map, below) != map || !part_add(lib, map, below, false))) goto again;
        if (t ? !map_span(lib, t, span) : (mg_mem_reserve_at(span, (size_t)(lib->thi - lib->tlo)) != span ||
                                           !part_add(lib, span, (size_t)(lib->thi - lib->tlo), false)))
            goto again;
        if (mg_mem_reserve_at(rest, (size_t)(map + map_size - rest)) != rest || !part_add(lib, rest, (size_t)(map + map_size - rest), false))
            goto again;
        /* (A copy of another's: its pages get their access once its granules of its own are filled, mg_ld_text_fill_own.) */
        if (t) lib->text = t;
        return map;
    again:
        parts_drop(lib, 0);
    }
    free(lib->parts);
    lib->parts = NULL;
    lib->nparts = 0;
    if (t) {
        mg_lock_acquire(&g_texts_lock);
        t->users--;
        mg_lock_release(&g_texts_lock);
    }
    mg_warn("ld: %s: its addresses could not be had in parts round its code: a private copy of it", lib->name);
    return NULL;
}

void mg_ld_text_own_parts(const mg_lib *lib, mg_addr lo, mg_addr hi, mg_addr out[2][2], int *n)
{
    *n = 0;
    /* (The span starts at the image's first page: what is the copy's own of a segment is what lies past it.) */
    if (hi <= lib->thi) return;
    out[0][0] = lo > lib->thi ? lo : lib->thi;
    out[0][1] = hi;
    *n = 1;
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
    for (i = 0; i < t->nabs; i++) {
        mg_addr w = t->abs[i], v;
        if (w < va || w + sizeof(mg_addr) > va + n) continue;
        memcpy(&v, dst + (w - va), sizeof(v));
        v += delta;
        memcpy(dst + (w - va), &v, sizeof(v));
    }
}

/* The bytes of the text's segments over [va, va + n) of `dst` from `src`, zero where no segment has bytes from the file. */
static bool read_span(const mg_ld_text *t, const lib_source *src, mg_addr va, u8 *dst, size_t n)
{
    int i;
    memset(dst, 0, n);
    for (i = 0; i < t->nsegs; i++) {
        const text_seg *s = &t->segs[i];
        mg_addr a = s->vaddr > va ? s->vaddr : va, b = s->vaddr + s->filesz < va + n ? s->vaddr + s->filesz : va + n;
        if (b > a && !mg_ld_src_read(src, s->offset + (a - s->vaddr), dst + (a - va), (size_t)(b - a))) return false;
    }
    return true;
}

bool mg_ld_text_fill_own(mg_lib *lib, const lib_source *src)
{
    mg_ld_text *t = lib->text;
    mg_addr delta = (mg_addr)lib->base - t->base0, end = 0;
    size_t g;
    int i;
    /* Its granules of its own in the span: the file's bytes, the patch's, its own addresses. */
    for (g = 0; g < t->granules; g++) {
        mg_addr va = t->tlo + g * G;
        if (!bit(t->own, g)) continue;
        if (!read_span(t, src, va, lib->base + va, G)) return false;
        apply_edits(t, va, lib->base + va, G, delta);
    }
    /* And its code past the span, read as its own already: the patch's bytes and its addresses over it. */
    for (i = 0; i < lib->phnum; i++) {
        const ElfW(Phdr) *p = &lib->phdr[i];
        if (p->p_type == PT_LOAD && (p->p_flags & PF_X) && p->p_vaddr + p->p_filesz > end) end = p->p_vaddr + p->p_filesz;
    }
    if (end > t->thi) apply_edits(t, t->thi, lib->base + t->thi, (size_t)(end - t->thi), delta);
    if (!protect_span(lib, t)) mg_warn("ld: %s: a page of its code could not be given its access", lib->name);
    return true;
}

u64 mg_ld_text_span_committed(const mg_lib *lib)
{
    const mg_ld_text *t = lib->text;
    u64 n = 0;
    size_t g;
    if (!t) return 0;
    for (g = 0; g < t->granules; g++)
        if (bit(t->own, g)) n += G;
    return n;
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
                    k++;
                    continue;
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

/* The first copy's patch and islands as a text keeps them: its traps, counts, edits, the words of addresses of its own. */
static mg_ld_text *text_record(mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t = (mg_ld_text *)mg_alloc(sizeof(*t));
    mg_svc_site *s;
    u32 i, n = 0;
    int k;
    t->name = mg_strdup(lib->name);
    t->path = mg_strdup(src->path);
    t->crc = src->crc;
    t->file_size = src->size;
    t->env = mg_patch_env(lib);
    t->vmin = lib->vmin;
    t->vmax = lib->vmax;
    t->tlo = lib->tlo;
    t->thi = lib->thi;
    t->map_size = map_size;
    t->below = below;
    t->isl = isl;
    t->base0 = (mg_addr)lib->base;
    t->stats = lib->patch_stats;
    t->first_scope = mg_ld_scope();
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
    for (s = lib->svc_sites; s; s = s->next) t->svc[t->nsvc++] = s->pc - (mg_addr)lib->base;
    return t;
}

/* The section's pages of [off, off + n) of the span written from `from`, through a writable view a megabyte at a time. */
static bool section_write(mg_ld_text *t, u64 off, const u8 *from, size_t n)
{
    enum { PIECE = 1 << 20 };
    const u64 end = t->thi - t->tlo;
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

bool mg_ld_text_make(mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl)
{
    mg_ld_text *t;
    u8 *span = lib->base + lib->tlo, **own_bytes = NULL;
    size_t size = (size_t)(lib->thi - lib->tlo), g;
    mg_svc_site *s;
    int i;
    bool pristine = false;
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
        if (s->watched) pristine = true;
    if (pristine || textrel(lib) || lib->abs_cap == (u32)-1) return true;
    t = text_record(lib, src, map_size, below, isl);
    if (!t) return true;
    t->sec = mg_section_create(size);
    if (!t->sec || !section_write(t, 0, span, size)) {
        mg_warn("ld: %s: no section for its code (%u KB): a private copy of it", lib->name, (unsigned)(size >> 10));
        text_free(t);
        return true;
    }
    /* Its granules of its own kept while the span is swapped: the views go where the span's reservation was, at once. */
    if (lib->nabs) {
        own_bytes = (u8 **)mg_alloc(t->granules * sizeof(*own_bytes));
        for (g = 0; g < t->granules; g++) {
            if (!bit(t->own, g)) continue;
            own_bytes[g] = (u8 *)mg_alloc(G);
            memcpy(own_bytes[g], span + g * G, G);
        }
    }
    for (i = 0; i < lib->nparts && lib->parts[i].at != span; i++) { }
    if (i == lib->nparts) {
        text_free(t);
        free(own_bytes);
        return true;
    }
    mg_mem_release(span, size);
    lib->parts[i] = lib->parts[--lib->nparts];
    if (!map_span(lib, t, span)) {
        /* Taken meanwhile: its span again as its own, the patched bytes from the file and the edits, if it can still be had. */
        mg_warn("ld: %s: the views of its code could not be put where its copy was: a private copy of it", lib->name);
        if (mg_mem_reserve_at(span, size) != span || !part_add(lib, span, size, false) || !mg_mem_commit(span, size, MG_PROT_RW) ||
            !read_span(t, src, t->tlo, span, size)) {
            mg_err("ld: %s: its code's addresses were taken by another allocation as it was being loaded", lib->name);
            if (own_bytes)
                for (g = 0; g < t->granules; g++) free(own_bytes[g]);
            free(own_bytes);
            text_free(t);
            return false;
        }
        apply_edits(t, t->tlo, span, size, 0);
        if (own_bytes)
            for (g = 0; g < t->granules; g++) free(own_bytes[g]);
        free(own_bytes);
        text_free(t);
        return true;
    }
    for (g = 0; own_bytes && g < t->granules; g++) {
        if (!own_bytes[g]) continue;
        memcpy(span + g * G, own_bytes[g], G);
        free(own_bytes[g]);
    }
    free(own_bytes);
    t->users = 1;
    lib->text = t;
    protect_span(lib, t);
    mg_lock_acquire(&g_texts_lock);
    t->next = g_texts;
    g_texts = t;
    mg_lock_release(&g_texts_lock);
    mg_info("ld: %s: %u KB of its code and read-only data in a section its copies in other scopes share%s", lib->name, (unsigned)(size >> 10),
            mg_ld_text_span_committed(lib) ? " (some granules with addresses of each copy's own are private)" : "");
    return true;
}

/* ------------------------------------------------------------------ another copy */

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
        s->tp_reg = -1;
        s->next = lib->svc_sites;
        lib->svc_sites = s;
    }
    lib->stats = t->stats;
    lib->patch_stats = t->stats;
    lib->patched = true;
    mg_info("ld: %s: %u KB of text shared with scope %d's copy, %u KB of it its own", lib->name,
            (unsigned)((t->thi - t->tlo - mg_ld_text_span_committed(lib)) >> 10), t->first_scope,
            (unsigned)(mg_ld_text_span_committed(lib) >> 10));
}

/* ------------------------------------------------------------------ the end */

void mg_ld_text_release(mg_lib *lib)
{
    mg_ld_text *t = lib->text;
    parts_drop(lib, 0);
    free(lib->parts);
    lib->parts = NULL;
    lib->nparts = 0;
    lib->text = NULL;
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
    out->shared = t->base0 != (mg_addr)lib->base;
    out->filled = out->bytes;
    return true;
}

void mg_ld_text_totals(u64 *bytes, u64 *filled, u64 *shared)
{
    mg_ld_text *t;
    *bytes = *filled = *shared = 0;
    mg_lock_acquire(&g_texts_lock);
    for (t = g_texts; t; t = t->next) {
        u64 span = t->thi - t->tlo;
        *bytes += span;
        *filled += span;
        if (t->users > 1) *shared += (u64)(t->users - 1) * span;
    }
    mg_lock_release(&g_texts_lock);
}

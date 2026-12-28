/*
 * A variable TrueType font at one place of its axes, as an ordinary font (mg_font_vary.h says why).
 *
 * `fvar` names the axes and their ends, and `avar` bends them; a place is a number from -1 (the axis' least) over 0 (its
 * default) to 1 (its most) for each. `gvar` has for each glyph a list of sets of deltas, each with the region of the axes it
 * holds for: at a place a set counts by how near the place is to its peak, none outside. The deltas move the outline's
 * points; those a set does not name go with the named ones beside them on their contour (iup). Four points more stand for
 * the glyph's metrics, the first two for its left side and its advance. A glyph made of others has a point for the offset of
 * each.
 *
 * Every read is checked against the file's end (past it all is 0): the file is an app's.
 */
#include <math.h>
#include <stdlib.h>
#include <string.h>

#include "mg_font_vary.h"

#define TAG(a, b, c, d) ((u32)(a) << 24 | (u32)(b) << 16 | (u32)(c) << 8 | (u32)(d))
#define MAX_AXES 64
#define MAX_TABLES 64
/* A file bigger than this is drawn as it is: what is made of it would take as much again, for each weight. */
#define MAX_FILE (24u << 20)

typedef struct reader {
    const u8 *d;
    size_t n;
} reader;

static u32 r8(const reader *f, size_t at) { return at < f->n ? f->d[at] : 0; }
static u32 r16(const reader *f, size_t at) { return at + 2 <= f->n ? (u32)f->d[at] << 8 | f->d[at + 1] : 0; }
static i32 s16(const reader *f, size_t at) { return (i16)r16(f, at); }
static u32 r32(const reader *f, size_t at) { return r16(f, at) << 16 | r16(f, at + 2); }
static double f2dot14(const reader *f, size_t at) { return s16(f, at) / 16384.0; }

typedef struct table {
    u32 tag;
    size_t at, n;
} table;

typedef struct sfnt {
    reader f;
    size_t dir;                                 /* where its table directory is */
    table t[MAX_TABLES];
    int nt;
} sfnt;

/* What is written, growing. */
typedef struct bytes {
    u8 *p;
    size_t n, cap;
} bytes;

static u8 *more(bytes *b, size_t n)
{
    u8 *at;
    if (b->n + n > b->cap) {
        b->cap = (b->n + n) * 3 / 2 + 1024;
        b->p = (u8 *)mg_realloc(b->p, b->cap);
    }
    at = b->p + b->n;
    b->n += n;
    return at;
}
static void w16(u8 *p, i32 v) { p[0] = (u8)(v >> 8); p[1] = (u8)v; }
static void w32(u8 *p, u32 v) { w16(p, (i32)(v >> 16)); w16(p + 2, (i32)(v & 0xffff)); }
static void put8(bytes *b, u32 v) { *more(b, 1) = (u8)v; }
static void put16(bytes *b, i32 v) { w16(more(b, 2), v); }

/* A glyph's points, and four more for its metrics; for a glyph made of others, each one's offset. */
typedef struct points {
    int n, contours;
    double *x, *y;
    u8 *flags;                                  /* the file's, bit 0 a point of the curve itself */
    u16 *ends;
    int cap, cap_ends;
} points;

static void points_room(points *p, int n, int contours)
{
    if (n + 4 > p->cap) {
        p->cap = n + n / 2 + 64;
        p->x = (double *)mg_realloc(p->x, sizeof(double) * (size_t)p->cap);
        p->y = (double *)mg_realloc(p->y, sizeof(double) * (size_t)p->cap);
        p->flags = (u8 *)mg_realloc(p->flags, (size_t)p->cap);
    }
    if (contours > p->cap_ends) {
        p->cap_ends = contours + contours / 2 + 16;
        p->ends = (u16 *)mg_realloc(p->ends, sizeof(u16) * (size_t)p->cap_ends);
    }
}

typedef struct varied {
    sfnt s;
    int axes;
    double at[MAX_AXES];                        /* the place, each axis' from -1 to 1 */
    size_t glyf, glyf_n, loca, loca_n, hmtx, gvar, gvar_n;
    u32 glyphs, widths;                         /* maxp's number of glyphs, hhea's of advance widths */
    bool long_loca;
    /* gvar's: the shared peaks, where the glyphs' data begins, their offsets. */
    size_t peaks, data, offsets;
    u32 npeaks, gvar_glyphs;
    bool long_offsets;
    points p, q;
    double *dx, *dy, *sx, *sy;                  /* a glyph's deltas so far; one set's */
    double *tx, *ty;                            /* a set's, as they are packed */
    u8 *touched;
    int cap_deltas;
    u16 *shared, *own;                          /* point numbers, up to 32767 of each */
    bytes out;                                  /* the new glyf */
    u32 *starts;                                /* where each glyph begins in it, and the end */
} varied;

static bool sfnt_open(sfnt *s, const u8 *d, size_t n, int index)
{
    int i, count;
    s->f.d = d;
    s->f.n = n;
    s->dir = 0;
    s->nt = 0;
    if (n < 12 || index < 0) return false;
    if (r32(&s->f, 0) == TAG('t', 't', 'c', 'f')) {
        if ((u32)index >= r32(&s->f, 8)) return false;
        s->dir = r32(&s->f, 12 + 4 * (size_t)index);
    } else if (index) {
        return false;
    }
    if (s->dir + 12 > n) return false;
    count = (int)r16(&s->f, s->dir + 4);
    for (i = 0; i < count && s->nt < MAX_TABLES; i++) {
        const size_t rec = s->dir + 12 + 16 * (size_t)i;
        table *t = &s->t[s->nt];
        t->tag = r32(&s->f, rec);
        t->at = r32(&s->f, rec + 8);
        t->n = r32(&s->f, rec + 12);
        if (!t->tag || t->at >= n) continue;
        if (t->n > n - t->at) t->n = n - t->at;
        s->nt++;
    }
    return s->nt > 0;
}

static const table *sfnt_table(const sfnt *s, u32 tag)
{
    int i;
    for (i = 0; i < s->nt; i++)
        if (s->t[i].tag == tag) return &s->t[i];
    return NULL;
}

/* The place on the axes that the settings name; false where the font has none. The value asked for of an axis `want`, or its default: *had. */
static bool place(varied *v, const u32 *tags, const float *values, int count, float *wght, float *wdth, float *ital)
{
    const reader *f = &v->s.f;
    const table *fvar = sfnt_table(&v->s, TAG('f', 'v', 'a', 'r')), *avar = sfnt_table(&v->s, TAG('a', 'v', 'a', 'r'));
    size_t at, size, map;
    int i, k;
    if (!fvar) return false;
    at = fvar->at + r16(f, fvar->at + 4);
    v->axes = (int)r16(f, fvar->at + 8);
    size = r16(f, fvar->at + 10);
    if (v->axes < 1 || v->axes > MAX_AXES || size < 20) return false;
    map = avar && r16(f, avar->at + 6) == (u32)v->axes ? avar->at + 8 : 0;
    for (i = 0; i < v->axes; i++) {
        const size_t a = at + size * (size_t)i;
        const u32 tag = r32(f, a);
        const double least = (i32)r32(f, a + 4) / 65536.0, usual = (i32)r32(f, a + 8) / 65536.0, most = (i32)r32(f, a + 12) / 65536.0;
        double want = usual, to;
        for (k = 0; k < count; k++)
            if (tags[k] == tag && values[k] == values[k]) want = values[k];
        want = want < least ? least : want > most ? most : want;
        if (tag == TAG('w', 'g', 'h', 't')) *wght = (float)want;
        if (tag == TAG('w', 'd', 't', 'h')) *wdth = (float)want;
        if (tag == TAG('i', 't', 'a', 'l')) *ital = (float)want;
        to = want < usual && usual > least ? (want - usual) / (usual - least) : want > usual && most > usual ? (want - usual) / (most - usual) : 0;
        if (map) {
            /* avar's bends for the axis: from one coordinate to another, straight between them. */
            const int n = (int)r16(f, map);
            for (k = 0; k + 1 < n; k++) {
                const double a0 = f2dot14(f, map + 2 + 4 * (size_t)k), b0 = f2dot14(f, map + 4 + 4 * (size_t)k);
                const double a1 = f2dot14(f, map + 6 + 4 * (size_t)k), b1 = f2dot14(f, map + 8 + 4 * (size_t)k);
                if (to < a0 || to > a1) continue;
                to = a1 > a0 ? b0 + (to - a0) * (b1 - b0) / (a1 - a0) : b0;
                break;
            }
            map += 2 + 4 * (size_t)n;
        }
        v->at[i] = floor(to * 16384.0 + 0.5) / 16384.0;
    }
    return true;
}

/* How much a set of deltas counts at the place: 0 outside its region, 1 at its peak. `from` and `to`: where its region begins and ends, 0 where that is the default and the peak. */
static double counts(const varied *v, size_t peak, size_t from, size_t to)
{
    const reader *f = &v->s.f;
    double all = 1;
    int i;
    for (i = 0; i < v->axes; i++) {
        const double p = f2dot14(f, peak + 2 * (size_t)i), c = v->at[i];
        double a, b;
        if (p == 0 || c == p) continue;
        if (from) {
            a = f2dot14(f, from + 2 * (size_t)i);
            b = f2dot14(f, to + 2 * (size_t)i);
            if (a > p || p > b || (a < 0 && b > 0)) continue;               /* (a region that is none is passed over, as the specification says) */
        } else {
            a = p < 0 ? p : 0;
            b = p < 0 ? 0 : p;
        }
        if (c <= a || c >= b) return 0;
        all *= c < p ? (c - a) / (p - a) : (b - c) / (b - p);
    }
    return all;
}

/* Packed point numbers: how many, -1 for all of the glyph's. */
static int numbers_read(const reader *f, size_t *at, size_t end, u16 *out)
{
    int n = (int)r8(f, (*at)++), i = 0;
    u32 last = 0;
    if (!n) return -1;
    if (n & 0x80) n = (n & 0x7f) << 8 | (int)r8(f, (*at)++);
    while (i < n && *at < end) {
        const u32 run = r8(f, (*at)++);
        int k = (int)(run & 0x7f) + 1;
        while (k-- && i < n) {
            last += run & 0x80 ? r16(f, *at) : r8(f, *at);
            *at += run & 0x80 ? 2 : 1;
            out[i++] = (u16)last;
        }
    }
    return i;
}

static void deltas_read(const reader *f, size_t *at, size_t end, int n, double *out)
{
    int i = 0;
    while (i < n && *at < end) {
        const u32 run = r8(f, (*at)++);
        int k = (int)(run & 0x3f) + 1;
        while (k-- && i < n) {
            if (run & 0x80) {
                out[i++] = 0;
            } else if (run & 0x40) {
                out[i++] = s16(f, *at);
                *at += 2;
            } else {
                out[i++] = (i8)r8(f, *at);
                *at += 1;
            }
        }
    }
    while (i < n) out[i++] = 0;
}

/* The points between two named ones of a contour, `a` and `b`, moved with them: past either end as it is, between them in proportion. */
static void iup_between(const double *at, double *d, int from, int to, int a, int b)
{
    double c1 = at[a], c2 = at[b], d1 = d[a], d2 = d[b];
    int i;
    if (c1 > c2) {
        double t = c1; c1 = c2; c2 = t;
        t = d1; d1 = d2; d2 = t;
    }
    for (i = from; i <= to; i++) {
        const double c = at[i];
        if (c1 == c2) d[i] = d1 == d2 ? d1 : 0;
        else d[i] = c <= c1 ? d1 : c >= c2 ? d2 : d1 + (c - c1) * (d2 - d1) / (c2 - c1);
    }
}

static void iup(const points *p, const u8 *touched, double *dx, double *dy)
{
    int c, start = 0;
    for (c = 0; c < p->contours; c++) {
        const int end = p->ends[c];
        int first = start, last, i;
        while (first <= end && !touched[first]) first++;
        if (first <= end) {
            last = first;
            for (i = first + 1; i <= end; i++) {
                if (!touched[i]) continue;
                if (i > last + 1) {
                    iup_between(p->x, dx, last + 1, i - 1, last, i);
                    iup_between(p->y, dy, last + 1, i - 1, last, i);
                }
                last = i;
            }
            /* (Round over the contour's end to its first named point, which may be the only one: all go with it.) */
            if (last < end) {
                iup_between(p->x, dx, last + 1, end, last, first);
                iup_between(p->y, dy, last + 1, end, last, first);
            }
            if (first > start) {
                iup_between(p->x, dx, start, first - 1, last, first);
                iup_between(p->y, dy, start, first - 1, last, first);
            }
        }
        start = end + 1;
    }
}

/* The glyph's points moved to the place (v->p, its four metrics' points last). */
static void vary(varied *v, u32 g, bool simple)
{
    const reader *f = &v->s.f;
    const int n = v->p.n + 4;
    size_t at, end, head, data, step = v->long_offsets ? 4 : 2;
    int sets, set, nshared = -1, i;
    if (g >= v->gvar_glyphs) return;
    at = v->data + (v->long_offsets ? r32(f, v->offsets + step * g) : 2 * (size_t)r16(f, v->offsets + step * g));
    end = v->data + (v->long_offsets ? r32(f, v->offsets + step * (g + 1)) : 2 * (size_t)r16(f, v->offsets + step * (g + 1)));
    if (end <= at || end > f->n) return;
    if (n > v->cap_deltas) {
        const size_t room = sizeof(double) * (size_t)(v->cap_deltas = n + n / 2);
        v->dx = (double *)mg_realloc(v->dx, room);
        v->dy = (double *)mg_realloc(v->dy, room);
        v->sx = (double *)mg_realloc(v->sx, room);
        v->sy = (double *)mg_realloc(v->sy, room);
        v->tx = (double *)mg_realloc(v->tx, room);
        v->ty = (double *)mg_realloc(v->ty, room);
        v->touched = (u8 *)mg_realloc(v->touched, (size_t)v->cap_deltas);
    }
    for (i = 0; i < n; i++) v->dx[i] = v->dy[i] = 0;
    sets = (int)r16(f, at);
    data = at + r16(f, at + 2);
    head = at + 4;
    if (sets & 0x8000) nshared = numbers_read(f, &data, end, v->shared);
    sets &= 0x0fff;
    for (set = 0; set < sets && head < end; set++) {
        const size_t size = r16(f, head);
        const u32 index = r16(f, head + 2);
        const u16 *names = v->shared;
        size_t peak, from = 0, to = 0, p = data;
        int named = nshared, k;
        double much;
        head += 4;
        if (index & 0x8000) {
            peak = head;
            head += 2 * (size_t)v->axes;
        } else {
            peak = v->peaks + 2 * (size_t)v->axes * (index & 0x0fff);
            if ((index & 0x0fff) >= v->npeaks) peak = f->n;                 /* (none: all 0, counting everywhere) */
        }
        if (index & 0x4000) {
            from = head;
            to = head + 2 * (size_t)v->axes;
            head += 4 * (size_t)v->axes;
        }
        data += size;
        if ((much = counts(v, peak, from, to)) == 0) continue;
        if (index & 0x2000) {
            named = numbers_read(f, &p, end, v->own);
            names = v->own;
        }
        if (named < 0) {
            deltas_read(f, &p, end, n, v->tx);
            deltas_read(f, &p, end, n, v->ty);
            for (i = 0; i < n; i++) {
                v->dx[i] += v->tx[i] * much;
                v->dy[i] += v->ty[i] * much;
            }
            continue;
        }
        /* (No glyph names more points than it has but a broken one's: what is past them is passed over.) */
        if (named > v->cap_deltas) {
            const size_t room = sizeof(double) * (size_t)(v->cap_deltas = named);
            v->dx = (double *)mg_realloc(v->dx, room);
            v->dy = (double *)mg_realloc(v->dy, room);
            v->sx = (double *)mg_realloc(v->sx, room);
            v->sy = (double *)mg_realloc(v->sy, room);
            v->tx = (double *)mg_realloc(v->tx, room);
            v->ty = (double *)mg_realloc(v->ty, room);
            v->touched = (u8 *)mg_realloc(v->touched, (size_t)v->cap_deltas);
        }
        deltas_read(f, &p, end, named, v->tx);
        deltas_read(f, &p, end, named, v->ty);
        for (i = 0; i < n; i++) v->sx[i] = v->sy[i] = 0;
        memset(v->touched, 0, (size_t)n);
        for (k = 0; k < named; k++) {
            if (names[k] >= n) continue;
            v->sx[names[k]] = v->tx[k];
            v->sy[names[k]] = v->ty[k];
            v->touched[names[k]] = 1;
        }
        if (simple) iup(&v->p, v->touched, v->sx, v->sy);
        for (i = 0; i < n; i++) {
            v->dx[i] += v->sx[i] * much;
            v->dy[i] += v->sy[i] * much;
        }
    }
    for (i = 0; i < n; i++) {
        v->p.x[i] += floor(v->dx[i] + 0.5);
        v->p.y[i] += floor(v->dy[i] + 0.5);
    }
}

/* A simple glyph's points out of its data; false where that is cut short or says what cannot be. */
static bool simple_read(points *p, const u8 *d, size_t size)
{
    const reader g = { d, size };
    const int contours = s16(&g, 0);
    size_t at = 10;
    int i, n = 0, x = 0, y = 0;
    points_room(p, 0, contours);
    for (i = 0; i < contours; i++, at += 2) {
        const int end = (int)r16(&g, at);
        if (at + 2 > size || (i && end < n - 1)) return false;
        p->ends[i] = (u16)end;
        n = end + 1;
    }
    if ((size_t)n > 256 * size) return false;                              /* (a flag's repeat is a byte) */
    points_room(p, n, contours);
    p->n = n;
    p->contours = contours;
    at += 2 + r16(&g, at);
    for (i = 0; i < n;) {
        const u32 f = r8(&g, at++);
        u32 again = f & 8 ? r8(&g, at++) : 0;
        do p->flags[i++] = (u8)f; while (again-- && i < n);
    }
    for (i = 0; i < n; i++) {
        const u32 f = p->flags[i];
        if (f & 2) x += f & 0x10 ? (int)r8(&g, at++) : -(int)r8(&g, at++);
        else if (!(f & 0x10)) x += s16(&g, at), at += 2;
        p->x[i] = x;
    }
    for (i = 0; i < n; i++) {
        const u32 f = p->flags[i];
        if (f & 4) y += f & 0x20 ? (int)r8(&g, at++) : -(int)r8(&g, at++);
        else if (!(f & 0x20)) y += s16(&g, at), at += 2;
        p->y[i] = y;
    }
    return at <= size;
}

static int within16(double v) { return v < -32768 ? -32768 : v > 32767 ? 32767 : (int)v; }

static void simple_write(bytes *o, const points *p)
{
    int i, k, box[4] = { 0, 0, 0, 0 }, x = 0, y = 0;
    for (i = 0; i < p->n; i++) {
        const int px = within16(p->x[i]), py = within16(p->y[i]);
        if (!i || px < box[0]) box[0] = px;
        if (!i || py < box[1]) box[1] = py;
        if (!i || px > box[2]) box[2] = px;
        if (!i || py > box[3]) box[3] = py;
    }
    put16(o, p->contours);
    for (i = 0; i < 4; i++) put16(o, box[i]);
    for (i = 0; i < p->contours; i++) put16(o, p->ends[i]);
    put16(o, 0);                                                            /* no instructions */
    for (i = 0; i < p->n; i++) {
        const int px = within16(p->x[i]), py = within16(p->y[i]), dx = px - x, dy = py - y;
        u32 f = p->flags[i] & (i ? 1u : 0x41u);
        f |= !dx ? 0x10u : dx > -256 && dx < 256 ? 2u | (dx > 0 ? 0x10u : 0) : 0;
        f |= !dy ? 0x20u : dy > -256 && dy < 256 ? 4u | (dy > 0 ? 0x20u : 0) : 0;
        p->flags[i] = (u8)f;
        x = px;
        y = py;
    }
    for (i = 0; i < p->n; i += k) {
        for (k = 1; i + k < p->n && k < 256 && p->flags[i + k] == p->flags[i]; k++) {}
        if (k > 2) {
            put8(o, p->flags[i] | 8u);
            put8(o, (u32)k - 1);
        } else {
            put8(o, p->flags[i]);
            k = 1;
        }
    }
    for (i = 0, x = 0; i < p->n; i++) {
        const int px = within16(p->x[i]), d = px - x;
        if (p->flags[i] & 2) put8(o, (u32)(d < 0 ? -d : d));
        else if (d) put16(o, d);
        x = px;
    }
    for (i = 0, y = 0; i < p->n; i++) {
        const int py = within16(p->y[i]), d = py - y;
        if (p->flags[i] & 4) put8(o, (u32)(d < 0 ? -d : d));
        else if (d) put16(o, d);
        y = py;
    }
}

enum { ARE_WORDS = 1, ARE_XY = 2, SCALED = 8, MORE = 0x20, SCALED_XY = 0x40, TWO_BY_TWO = 0x80, INSTRUCTED = 0x100 };

static size_t scale_bytes(u32 flags) { return flags & SCALED ? 2 : flags & SCALED_XY ? 4 : flags & TWO_BY_TWO ? 8 : 0; }

/* The offsets of the glyphs one is made of, as its points; false where its data is cut short. */
static bool parts_read(points *p, const u8 *d, size_t size)
{
    const reader g = { d, size };
    size_t at = 10;
    u32 flags;
    p->n = p->contours = 0;
    do {
        points_room(p, p->n + 1, 0);
        flags = r16(&g, at);
        at += 4;
        p->x[p->n] = !(flags & ARE_XY) ? 0 : flags & ARE_WORDS ? s16(&g, at) : (i8)r8(&g, at);
        p->y[p->n] = !(flags & ARE_XY) ? 0 : flags & ARE_WORDS ? s16(&g, at + 2) : (i8)r8(&g, at + 1);
        at += (flags & ARE_WORDS ? 4 : 2) + scale_bytes(flags);
        p->n++;
    } while ((flags & MORE) && at < size);
    return at <= size && !(flags & MORE);
}

static void parts_write(bytes *o, const points *p, const u8 *d, size_t size)
{
    const reader g = { d, size };
    size_t at = 10, k;
    int i;
    put16(o, -1);
    for (i = 0; i < 4; i++) put16(o, 0);                                    /* its box: once all it is made of are written */
    for (i = 0; i < p->n; i++) {
        const u32 flags = r16(&g, at);
        const int x = within16(p->x[i]), y = within16(p->y[i]);
        const bool words = flags & ARE_XY ? x < -128 || x > 127 || y < -128 || y > 127 : (flags & ARE_WORDS) != 0;
        put16(o, (i32)((flags & ~(u32)(ARE_WORDS | INSTRUCTED)) | (words ? ARE_WORDS : 0)));
        put16(o, (i32)r16(&g, at + 2));
        at += 4;
        if (!(flags & ARE_XY)) {
            for (k = 0; k < (words ? 4u : 2u); k++) put8(o, r8(&g, at + k));
        } else if (words) {
            put16(o, x);
            put16(o, y);
        } else {
            put8(o, (u32)x & 0xff);
            put8(o, (u32)y & 0xff);
        }
        at += flags & ARE_WORDS ? 4 : 2;
        for (k = scale_bytes(flags); k; k--) put8(o, r8(&g, at++));
    }
}

/* The box of a glyph as it is written by now, turned by m (x' = m0 x + m2 y + m4, y' = m1 x + m3 y + m5), added to `box`. */
static void box_of(varied *v, u32 g, const double *m, int depth, double *box, bool *any)
{
    const u8 *d;
    size_t size;
    reader r;
    int i;
    if (g >= v->glyphs || depth > 8) return;
    d = v->out.p + v->starts[g];
    size = v->starts[g + 1] - v->starts[g];
    if (size < 10) return;
    r.d = d;
    r.n = size;
    if (s16(&r, 0) >= 0) {
        if (!simple_read(&v->q, d, size)) return;
        for (i = 0; i < v->q.n; i++) {
            const double x = m[0] * v->q.x[i] + m[2] * v->q.y[i] + m[4], y = m[1] * v->q.x[i] + m[3] * v->q.y[i] + m[5];
            if (!*any || x < box[0]) box[0] = x;
            if (!*any || y < box[1]) box[1] = y;
            if (!*any || x > box[2]) box[2] = x;
            if (!*any || y > box[3]) box[3] = y;
            *any = true;
        }
    } else {
        size_t at = 10;
        u32 flags;
        do {
            const u32 part = r16(&r, at + 2);
            double a = 1, b = 0, c = 0, e = 1, x, y, t[6];
            flags = r16(&r, at);
            at += 4;
            x = !(flags & ARE_XY) ? 0 : flags & ARE_WORDS ? s16(&r, at) : (i8)r8(&r, at);
            y = !(flags & ARE_XY) ? 0 : flags & ARE_WORDS ? s16(&r, at + 2) : (i8)r8(&r, at + 1);
            at += flags & ARE_WORDS ? 4 : 2;
            if (flags & SCALED) a = e = f2dot14(&r, at);
            else if (flags & SCALED_XY) a = f2dot14(&r, at), e = f2dot14(&r, at + 2);
            else if (flags & TWO_BY_TWO) a = f2dot14(&r, at), b = f2dot14(&r, at + 2), c = f2dot14(&r, at + 4), e = f2dot14(&r, at + 6);
            at += scale_bytes(flags);
            t[0] = m[0] * a + m[2] * b;
            t[1] = m[1] * a + m[3] * b;
            t[2] = m[0] * c + m[2] * e;
            t[3] = m[1] * c + m[3] * e;
            t[4] = m[0] * x + m[2] * y + m[4];
            t[5] = m[1] * x + m[3] * y + m[5];
            box_of(v, part, t, depth + 1, box, any);
        } while ((flags & MORE) && at < size);
    }
}

/* The glyphs at the place, and their widths: the new glyf (v->out, v->starts) and hmtx (`metrics`, 4 bytes a glyph). */
static void glyphs_make(varied *v, u8 *metrics)
{
    static const double same[6] = { 1, 0, 0, 1, 0, 0 };
    const reader *f = &v->s.f;
    double *left = (double *)mg_alloc(sizeof(double) * (v->glyphs + 1));
    u32 g;
    for (g = 0; g < v->glyphs; g++) {
        const size_t a = v->long_loca ? r32(f, v->loca + 4 * (size_t)g) : 2 * (size_t)r16(f, v->loca + 2 * (size_t)g);
        size_t b = v->long_loca ? r32(f, v->loca + 4 * (size_t)g + 4) : 2 * (size_t)r16(f, v->loca + 2 * (size_t)g + 2);
        const u32 wide = v->widths ? g < v->widths ? g : v->widths - 1 : 0;
        const double advance = r16(f, v->hmtx + 4 * (size_t)wide);
        const double side = g < v->widths ? s16(f, v->hmtx + 4 * (size_t)g + 2) : s16(f, v->hmtx + 4 * (size_t)v->widths + 2 * (size_t)(g - v->widths));
        const u8 *d = f->d + v->glyf + a;
        reader r;
        size_t size;
        bool simple = true, whole = true;
        points *p = &v->p;
        double wider;
        if (b > v->glyf_n) b = v->glyf_n;
        size = b > a ? b - a : 0;
        r.d = d;
        r.n = size;
        v->starts[g] = (u32)v->out.n;
        if (size < 10) {
            points_room(p, 0, 0);
            p->n = p->contours = 0;
            size = 0;
        } else if (s16(&r, 0) >= 0) {
            whole = simple_read(p, d, size);
        } else {
            simple = false;
            whole = parts_read(p, d, size);
        }
        if (!whole) {
            /* (Data that is broken: the glyph as it is.) */
            memcpy(more(&v->out, size), d, size);
            while (v->out.n & 3) put8(&v->out, 0);
            left[g] = size ? s16(&r, 2) - side : 0;
            w16(metrics + 4 * (size_t)g, (i32)advance);
            continue;
        }
        points_room(p, p->n, p->contours);
        p->x[p->n] = (size ? s16(&r, 2) : 0) - side;
        p->x[p->n + 1] = p->x[p->n] + advance;
        p->x[p->n + 2] = p->x[p->n + 3] = p->y[p->n] = p->y[p->n + 1] = p->y[p->n + 2] = p->y[p->n + 3] = 0;
        vary(v, g, simple);
        left[g] = p->x[p->n];
        wider = p->x[p->n + 1] - p->x[p->n];
        w16(metrics + 4 * (size_t)g, wider < 0 ? 0 : wider > 65535 ? 65535 : (i32)wider);
        if (!size) continue;
        if (simple) simple_write(&v->out, p);
        else parts_write(&v->out, p, d, size);
        while (v->out.n & 3) put8(&v->out, 0);
    }
    v->starts[v->glyphs] = (u32)v->out.n;
    /* The boxes of the glyphs made of others, now that those are there; then where each begins from its left side. */
    for (g = 0; g < v->glyphs; g++) {
        const size_t at = v->starts[g];
        const reader r = { v->out.p, v->out.n };
        double box[4] = { 0, 0, 0, 0 };
        bool any = false;
        if (v->starts[g + 1] - at >= 10) {
            if (s16(&r, at) < 0) {
                box_of(v, g, same, 0, box, &any);
                w16(v->out.p + at + 2, within16(floor(box[0] + 0.5)));
                w16(v->out.p + at + 4, within16(floor(box[1] + 0.5)));
                w16(v->out.p + at + 6, within16(floor(box[2] + 0.5)));
                w16(v->out.p + at + 8, within16(floor(box[3] + 0.5)));
            }
            box[0] = s16(&r, at + 2);
        }
        w16(metrics + 4 * (size_t)g + 2, within16(box[0] - left[g]));
    }
    free(left);
}

/* What of a font goes no further: its axes, and the hints of its default outlines. */
static bool left_out(u32 tag)
{
    static const u32 out[] = { TAG('f', 'v', 'a', 'r'), TAG('g', 'v', 'a', 'r'), TAG('a', 'v', 'a', 'r'), TAG('c', 'v', 'a', 'r'), TAG('H', 'V', 'A', 'R'),
                               TAG('V', 'V', 'A', 'R'), TAG('M', 'V', 'A', 'R'), TAG('S', 'T', 'A', 'T'), TAG('f', 'p', 'g', 'm'), TAG('p', 'r', 'e', 'p'),
                               TAG('c', 'v', 't', ' '), TAG('h', 'd', 'm', 'x'), TAG('L', 'T', 'S', 'H'), TAG('V', 'D', 'M', 'X'), TAG('D', 'S', 'I', 'G') };
    size_t i;
    for (i = 0; i < MG_COUNT(out); i++)
        if (out[i] == tag) return true;
    return false;
}

static u32 sum_of(const u8 *p, size_t n)
{
    const reader r = { p, n };
    u32 sum = 0;
    size_t i;
    for (i = 0; i + 4 <= n; i += 4) sum += r32(&r, i);
    if (i < n) sum += r8(&r, i) << 24 | r8(&r, i + 1) << 16 | r8(&r, i + 2) << 8;
    return sum;
}

u8 *mg_font_at(const u8 *font, size_t size, int index, const u32 *tags, const float *values, int count, size_t *out_size)
{
    varied *v;
    const reader *f;
    const table *head, *maxp, *hhea, *hmtx, *glyf, *loca, *gvar;
    float wght = 0, wdth = 0, ital = -1;
    u8 *metrics = NULL, *locas = NULL;
    bytes o = { NULL, 0, 0 };
    bool axes;
    int i, k, n = 0;
    size_t dir, heads = 0;
    if (!font || size < 12 || size > MAX_FILE) return NULL;
    v = (varied *)mg_alloc(sizeof(*v));
    if (!sfnt_open(&v->s, font, size, index)) goto done;
    f = &v->s.f;
    head = sfnt_table(&v->s, TAG('h', 'e', 'a', 'd'));
    maxp = sfnt_table(&v->s, TAG('m', 'a', 'x', 'p'));
    hhea = sfnt_table(&v->s, TAG('h', 'h', 'e', 'a'));
    hmtx = sfnt_table(&v->s, TAG('h', 'm', 't', 'x'));
    glyf = sfnt_table(&v->s, TAG('g', 'l', 'y', 'f'));
    loca = sfnt_table(&v->s, TAG('l', 'o', 'c', 'a'));
    gvar = sfnt_table(&v->s, TAG('g', 'v', 'a', 'r'));
    axes = head && maxp && hhea && hmtx && glyf && loca && gvar && place(v, tags, values, count, &wght, &wdth, &ital) && r16(f, gvar->at + 4) == (u32)v->axes;
    /* (One of a collection without axes: its tables, in a file of their own.) */
    if (!axes && r32(f, 0) != TAG('t', 't', 'c', 'f')) goto done;
    if (axes) {
        size_t start;
        v->glyphs = r16(f, maxp->at + 4);
        v->widths = r16(f, hhea->at + 34);
        v->long_loca = r16(f, head->at + 50) != 0;
        v->glyf = glyf->at;
        v->glyf_n = glyf->n;
        v->loca = loca->at;
        v->hmtx = hmtx->at;
        if (v->glyphs > loca->n / (v->long_loca ? 4 : 2) - 1) v->glyphs = loca->n >= 8 ? (u32)(loca->n / (v->long_loca ? 4 : 2)) - 1 : 0;
        if (!v->glyphs || !v->widths) goto done;
        v->npeaks = r16(f, gvar->at + 6);
        v->peaks = gvar->at + r32(f, gvar->at + 8);
        v->gvar_glyphs = r16(f, gvar->at + 12);
        v->long_offsets = (r16(f, gvar->at + 14) & 1) != 0;
        v->data = gvar->at + r32(f, gvar->at + 16);
        v->offsets = gvar->at + 20;
        v->shared = (u16 *)mg_alloc(sizeof(u16) * 0x8000);
        v->own = (u16 *)mg_alloc(sizeof(u16) * 0x8000);
        v->starts = (u32 *)mg_alloc(sizeof(u32) * (v->glyphs + 1));
        metrics = (u8 *)mg_alloc(4 * (size_t)v->glyphs);
        glyphs_make(v, metrics);
        locas = (u8 *)mg_alloc(4 * ((size_t)v->glyphs + 1));
        for (start = 0; start <= v->glyphs; start++) w32(locas + 4 * start, v->starts[start]);
    }
    /* The file: its directory, then each table at a multiple of four. */
    for (i = 0; i < v->s.nt; i++)
        if (!axes || !left_out(v->s.t[i].tag)) n++;
    dir = 12;
    w32(more(&o, 12 + 16 * (size_t)n), r32(f, v->s.dir));
    w16(o.p + 4, n);
    for (k = 0; 2 << k <= n; k++) {}
    w16(o.p + 6, 16 << k);
    w16(o.p + 8, k);
    w16(o.p + 10, 16 * n - (16 << k));
    for (i = 0; i < v->s.nt; i++) {
        const table *t = &v->s.t[i];
        const u8 *d = font + t->at;
        size_t bytes_of = t->n, at = o.n;
        u8 *to;
        if (axes && left_out(t->tag)) continue;
        if (axes && t == glyf) d = v->out.p, bytes_of = v->out.n;
        if (axes && t == loca) d = locas, bytes_of = 4 * ((size_t)v->glyphs + 1);
        if (axes && t == hmtx) d = metrics, bytes_of = 4 * (size_t)v->glyphs;
        to = more(&o, bytes_of);
        if (bytes_of) memcpy(to, d, bytes_of);
        while (o.n & 3) put8(&o, 0);
        to = o.p + at;
        if (t == head && bytes_of >= 54) {
            heads = at;
            w32(to + 8, 0);
            if (axes) {
                w16(to + 50, 1);
                if (wght > 0) to[45] = (u8)((to[45] & ~1u) | (wght >= 600 ? 1u : 0));
                if (ital >= 0) to[45] = (u8)((to[45] & ~2u) | (ital >= 0.5f ? 2u : 0));
            }
        } else if (axes && t == hhea && bytes_of >= 36) {
            u32 most = 0, g;
            const reader m = { metrics, 4 * (size_t)v->glyphs };
            for (g = 0; g < v->glyphs; g++) most = r16(&m, 4 * (size_t)g) > most ? r16(&m, 4 * (size_t)g) : most;
            w16(to + 10, (i32)most);
            w16(to + 34, (i32)v->glyphs);
        } else if (axes && t == maxp && bytes_of >= 6) {
            w16(to + 4, (i32)v->glyphs);
        } else if (axes && t->tag == TAG('O', 'S', '/', '2') && bytes_of >= 64) {
            u32 style = (u32)to[62] << 8 | to[63];
            const u32 was = style;
            if (wght > 0) w16(to + 4, wght < 1 ? 1 : wght > 1000 ? 1000 : (i32)(wght + 0.5f));
            if (wdth > 0) w16(to + 6, wdth < 57 ? 1 : wdth < 69 ? 2 : wdth < 82 ? 3 : wdth < 94 ? 4 : wdth < 107 ? 5 : wdth < 119 ? 6 : wdth < 138 ? 7 : wdth < 175 ? 8 : 9);
            if (ital >= 0) style = (style & ~1u) | (ital >= 0.5f ? 1u : 0);
            if (wght > 0) style = (style & ~0x20u) | (wght >= 600 ? 0x20u : 0);
            if (style & 0x21) style &= ~0x40u;                                    /* neither bold nor italic is "regular" */
            else if (was & 0x21) style |= 0x40u;
            w16(to + 62, (i32)style);
        } else if (axes && t->tag == TAG('g', 'a', 's', 'p') && bytes_of >= 8) {
            /* Without hints: smoothed at every size (version 1, one range: all of it, no fitting to the grid). */
            o.n = at + 8;
            bytes_of = 8;
            w32(to, 0x00010001);
            w32(to + 4, 0xffff000au);
        }
        to = o.p + dir;
        w32(to, t->tag);
        w32(to + 4, sum_of(o.p + at, bytes_of));
        w32(to + 8, (u32)at);
        w32(to + 12, (u32)bytes_of);
        dir += 16;
    }
    if (heads) w32(o.p + heads + 8, 0xB1B0AFBAu - sum_of(o.p, o.n));
    *out_size = o.n;
done:
    free(metrics);
    free(locas);
    free(v->p.x);
    free(v->p.y);
    free(v->p.flags);
    free(v->p.ends);
    free(v->q.x);
    free(v->q.y);
    free(v->q.flags);
    free(v->q.ends);
    free(v->dx);
    free(v->dy);
    free(v->sx);
    free(v->sy);
    free(v->tx);
    free(v->ty);
    free(v->touched);
    free(v->shared);
    free(v->own);
    free(v->out.p);
    free(v->starts);
    free(v);
    return o.p;
}

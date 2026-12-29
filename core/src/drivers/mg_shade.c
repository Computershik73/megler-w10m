/* mg_shade.c -- the shadows under what is raised, worked out (mg_shade.h). */
#include <math.h>
#include <string.h>

#include "mg_shade.h"

static float least(float a, float b) { return a < b ? a : b; }
static float most(float a, float b) { return a > b ? a : b; }
static float within(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

void mg_shade_fit(mg_shade_box *b)
{
    /* (The corners of each side, as pairs: top, right, bottom, left.) */
    static const u8 k_pair[4][2] = { { 0, 1 }, { 1, 2 }, { 2, 3 }, { 3, 0 } };
    const float w = b->side[2] - b->side[0], h = b->side[3] - b->side[1];
    float by = 1, sum;
    int i;
    for (i = 0; i < 4; i++)
        if (!(b->round[i] > 0)) b->round[i] = 0;
    for (i = 0; i < 4; i++) {
        sum = b->round[k_pair[i][0]] + b->round[k_pair[i][1]];
        if (sum > (i & 1 ? h : w)) by = least(by, most(i & 1 ? h : w, 0) / sum);
    }
    if (by < 1)
        for (i = 0; i < 4; i++) b->round[i] *= by;
}

bool mg_shade_cut(mg_shade_box *b, const mg_shade_box *by)
{
    static const u8 k_side[4][2] = { { 0, 1 }, { 2, 1 }, { 2, 3 }, { 0, 3 } };
    bool cut[4];
    int i, n;
    for (i = 0; i < 4; i++) {
        cut[i] = i < 2 ? by->side[i] > b->side[i] : by->side[i] < b->side[i];
        if (cut[i]) b->side[i] = by->side[i];
    }
    if (!(b->side[2] > b->side[0]) || !(b->side[3] > b->side[1])) return false;
    for (i = 0; i < 4; i++) {
        n = cut[k_side[i][0]] + cut[k_side[i][1]];
        if (n) b->round[i] = n == 2 ? by->round[i] : 0;
    }
    mg_shade_fit(b);
    return true;
}

bool mg_shade_inside(const mg_shade_box *b, const float *r)
{
    int i;
    if (r[0] < b->side[0] || r[1] < b->side[1] || r[2] > b->side[2] || r[3] > b->side[3]) return false;
    for (i = 0; i < 4; i++) {
        /* How far the rectangle's corner lies into the round corner's square: outside its circle only where both are. */
        const float c = b->round[i];
        const float dx = i == 0 || i == 3 ? b->side[0] + c - r[0] : r[2] - (b->side[2] - c);
        const float dy = i < 2 ? b->side[1] + c - r[1] : r[3] - (b->side[3] - c);
        if (dx > 0 && dy > 0 && dx * dx + dy * dy > c * c) return false;
    }
    return true;
}

/* A box's border put `by` further out, its corners' circles with it. */
static void outset(mg_shade_box *b, float by)
{
    int i;
    b->side[0] -= by;
    b->side[1] -= by;
    b->side[2] += by;
    b->side[3] += by;
    for (i = 0; i < 4; i++) b->round[i] += by;
    mg_shade_fit(b);
}

void mg_shade_parts(const mg_shade_light *light, const mg_shade_box *caster, float z, float unit, mg_shade_part out[MG_SHADE_PARTS])
{
    mg_shade_part *a = &out[MG_SHADE_AMBIENT], *s = &out[MG_SHADE_SPOT];
    const float gap = light->z - z;                            /* from the caster to the light */
    float by, scale;
    int i;
    /* Ambient: its border half as far out as the caster stands high, its full strength reached a little inside the caster's edge. */
    by = within(z / 2, 0, 150);
    a->border = *caster;
    outset(&a->border, by * unit);
    a->reach = by * (1 + z / 128) * unit;
    /* Spot: the caster as the light throws it, larger the nearer it is to it and away from the point under it; its edge as wide as the light is seen from there. */
    by = light->radius * (gap > 0 ? within(z / gap, 0, 0.95f) : 0.95f);
    scale = gap > 0 ? within(light->z / gap, 1, 1.95f) : 1.95f;
    s->border = *caster;
    for (i = 0; i < 4; i++) {
        const float foot = i & 1 ? light->y : light->x;
        s->border.side[i] = foot + scale * (caster->side[i] - foot);
        s->border.round[i] = caster->round[i] * scale;
    }
    outset(&s->border, by * unit);
    s->reach = 2 * by * unit;
}

float mg_shade_at(float t)
{
    if (!(t > 0)) return 0;
    if (t > 1) t = 1;
    t = expf(-4 * (1 - t) * (1 - t)) - 0.018f;
    return t > 0 ? t : 0;
}

/* `rgb` at that strength, as a bitmap's pixels are: multiplied by the alpha. */
static u32 pixel(float strength, u32 rgb)
{
    const u32 a = (u32)(strength * 255 + 0.5f);
    u32 c = a << 24;
    int i;
    for (i = 0; i < 24; i += 8) c |= (((rgb >> i & 255) * a + 127) / 255) << i;
    return c;
}

/*
 * How far from the border of a corner's square, 0 there and 1 at the square's inner corner (1, 1), the point (x, y) lies on
 * the ray from that inner corner through it. The border is the square's top and left side and, between them, the circle of
 * radius `round` in its outer corner.
 */
static float from_border(float x, float y, float round)
{
    const float dx = x - 1, dy = y - 1, own = sqrtf(dx * dx + dy * dy);
    float ux, uy, whole, cx, b, c;
    if (!(own > 0)) return 1;
    ux = dx / own;
    uy = dy / own;
    /* The straight side it meets, unless it meets it where the circle has taken it away. */
    if (-uy >= -ux) {
        whole = 1 / -uy;
        if (1 + ux * whole >= round) return 1 - own / whole;
    } else {
        whole = 1 / -ux;
        if (1 + uy * whole >= round) return 1 - own / whole;
    }
    /* The circle, about (round, round): the further of the two places the ray crosses it. */
    cx = 1 - round;
    b = (ux + uy) * cx;
    c = 2 * cx * cx - round * round;
    whole = b * b - c;
    whole = -b + (whole > 0 ? sqrtf(whole) : 0);
    return whole > 0 ? 1 - own / whole : 0;
}

void mg_shade_mask(u32 *px, i32 stride, i32 cells, float round, float reach, u32 rgb)
{
    const i32 last = MG_SHADE_SIDE(cells) - 1;
    i32 x, y, k, mx, my;
    round = within(round, 0, 1);
    for (y = 0; y <= cells; y++) {
        for (x = 0; x <= cells; x++) {
            /* (The cells between the corners: as at the corner's inner side.) */
            const float at = from_border(x < cells ? ((float)x + 0.5f) / (float)cells : 1, y < cells ? ((float)y + 0.5f) / (float)cells : 1, round);
            const u32 p = pixel(mg_shade_at(at * reach), rgb);
            for (k = 0; k < 4; k++) {
                mx = k & 1 ? last - x : x;
                my = k & 2 ? last - y : y;
                *(u32 *)(void *)((u8 *)px + (size_t)my * (size_t)stride + 4 * (size_t)mx) = p;
            }
            /* (And the middle one of the three, which neither side's count reaches.) */
            if (x == cells) {
                *(u32 *)(void *)((u8 *)px + (size_t)y * (size_t)stride + 4 * (size_t)(cells + 1)) = p;
                *(u32 *)(void *)((u8 *)px + (size_t)(last - y) * (size_t)stride + 4 * (size_t)(cells + 1)) = p;
            }
            if (y == cells) {
                *(u32 *)(void *)((u8 *)px + (size_t)(cells + 1) * (size_t)stride + 4 * (size_t)x) = p;
                *(u32 *)(void *)((u8 *)px + (size_t)(cells + 1) * (size_t)stride + 4 * (size_t)(last - x)) = p;
            }
            if (x == cells && y == cells) *(u32 *)(void *)((u8 *)px + (size_t)(cells + 1) * (size_t)stride + 4 * (size_t)(cells + 1)) = p;
        }
    }
}

bool mg_shade_shape_box(const float *edges, i32 count, mg_shade_box *out)
{
    float on[4][2], w, h, eps, corner[4][2], squares = 0, off;
    double area = 0;
    i32 i;
    int k, e;
    memset(out, 0, sizeof(*out));
    if (count <= 0) return false;
    out->side[0] = out->side[1] = INFINITY;
    out->side[2] = out->side[3] = -INFINITY;
    for (i = 0; i < count; i++) {
        const float *q = edges + 4 * i;
        for (k = 0; k < 4; k += 2) {
            out->side[0] = least(out->side[0], q[k]);
            out->side[1] = least(out->side[1], q[k + 1]);
            out->side[2] = most(out->side[2], q[k]);
            out->side[3] = most(out->side[3], q[k + 1]);
        }
        area += (double)q[0] * q[3] - (double)q[2] * q[1];
    }
    w = out->side[2] - out->side[0];
    h = out->side[3] - out->side[1];
    if (!(w > 0) || !(h > 0) || !isfinite(w) || !isfinite(h)) {
        memset(out, 0, sizeof(*out));
        return false;
    }
    /* From where to where it lies on each side of its box: what is left of the side is the corners'. */
    eps = 0.001f * least(w, h);
    for (k = 0; k < 4; k++) {
        on[k][0] = INFINITY;
        on[k][1] = -INFINITY;
    }
    for (i = 0; i < count; i++) {
        const float *q = edges + 4 * i;
        for (k = 0; k < 4; k++)
            for (e = 0; e < 4; e += 2)
                if (fabsf(q[e + (k & 1)] - out->side[k]) <= eps) {
                    on[k][0] = least(on[k][0], q[e + !(k & 1)]);
                    on[k][1] = most(on[k][1], q[e + !(k & 1)]);
                }
    }
    /* (Its four corners: how far along the top or bottom side, how far along the left or right one.) */
    corner[0][0] = on[1][0] - out->side[0];
    corner[1][0] = out->side[2] - on[1][1];
    corner[2][0] = out->side[2] - on[3][1];
    corner[3][0] = on[3][0] - out->side[0];
    corner[0][1] = on[0][0] - out->side[1];
    corner[1][1] = on[2][0] - out->side[1];
    corner[2][1] = out->side[3] - on[2][1];
    corner[3][1] = out->side[3] - on[0][1];
    for (k = 0; k < 4; k++) squares += corner[k][0] * corner[k][1];
    /* The same area as with circles in those corners (each square gives up 1 - pi/4 of itself), or so near that a shadow does not show it. */
    off = fabsf((float)fabs(area / 2) - (w * h - squares * 0.2146f));
    if (!(off <= 0.1f * squares + 0.01f * w * h)) return false;
    for (k = 0; k < 4; k++) {
        /* (An ellipse's corner, twice as long as it is high, is none of a circle's.) */
        if (corner[k][0] > 2 * corner[k][1] + 0.05f * h || corner[k][1] > 2 * corner[k][0] + 0.05f * w) return false;
        out->round[k] = (corner[k][0] + corner[k][1]) / 2;
    }
    mg_shade_fit(out);
    return true;
}

/*
 * One edge's part in the cells' sums (`acc`, w + 1 each row): how much of each cell lies to the right of it, counted up or
 * down as the edge goes; the sums run along each row afterwards give how much of the shape is in a cell. x0 y0 to x1 y1 in
 * cells.
 */
static void edge_adds(float *acc, i32 w, i32 h, float x0, float y0, float x1, float y1)
{
    const float dir = y0 < y1 ? 1.0f : -1.0f;
    float slope, x, y;
    i32 row;
    if (y0 == y1) return;
    if (y0 > y1) {
        y = y0;
        y0 = y1;
        y1 = y;
        x = x0;
        x0 = x1;
        x1 = x;
    }
    if (y1 <= 0 || y0 >= (float)h) return;
    slope = (x1 - x0) / (y1 - y0);
    if (y0 < 0) {
        x0 -= y0 * slope;
        y0 = 0;
    }
    if (y1 > (float)h) y1 = (float)h;
    for (row = (i32)y0; row < h && (float)row < y1; row++) {
        const float top = most(y0, (float)row), end = least(y1, (float)(row + 1)), part = (end - top) * dir;
        float xa = within(x0 + (top - y0) * slope, 0, (float)w), xb = within(x0 + (end - y0) * slope, 0, (float)w), at;
        float *line = acc + (size_t)row * (size_t)(w + 1);
        i32 ca, cb, i;
        if (xa > xb) {
            at = xa;
            xa = xb;
            xb = at;
        }
        ca = (i32)xa;
        cb = (i32)xb;
        if (ca >= w) continue;                                 /* (all of it right of the last cell) */
        if (cb == ca || xb - xa < 1e-6f) {
            at = (xa + xb) / 2 - (float)ca;
            line[ca] += part * (1 - at);
            line[ca + 1] += part * at;
            continue;
        }
        /* Over several cells: each takes the part of the edge's height that is in it. */
        for (i = ca; i <= cb && i < w; i++) {
            const float from = most(xa, (float)i), to = least(xb, (float)(i + 1)), share = part * (to - from) / (xb - xa);
            at = (from + to) / 2 - (float)i;
            line[i] += share * (1 - at);
            line[i + 1] += share * at;
        }
    }
}

/* A row or column of `n` values, `step` apart, each made the mean of what lies within `half` cells of it to both sides; outside there is nothing. */
static void spread_line(float *v, i32 n, i32 step, float half, float *sum)
{
    i32 i, k;
    if (!(half > 0)) return;
    sum[0] = 0;
    for (i = 0; i < n; i++) sum[i + 1] = sum[i] + v[(size_t)i * (size_t)step];
    for (i = 0; i < n; i++) {
        float got = 0, at;
        for (k = 0; k < 2; k++) {
            at = within((float)i + 0.5f + (k ? half : -half), 0, (float)n);
            const i32 c = at >= (float)n ? n - 1 : (i32)at;
            const float s = sum[c] + (at - (float)c) * (sum[c + 1] - sum[c]);
            got += k ? s : -s;
        }
        v[(size_t)i * (size_t)step] = got / (2 * half);
    }
}

/* How much of the shape is in each cell, w + 1 of them a row (the last is nothing), and room for a row's or column's sums after them (`*sum`). NULL: no memory. */
static float *in_cells(const float *edges, i32 count, bool even_odd, const float *over, i32 w, i32 h, float **sum)
{
    const float sx = (float)w / (over[2] - over[0]), sy = (float)h / (over[3] - over[1]);
    const size_t cells = (size_t)(w + 1) * (size_t)h;
    float *acc = (float *)calloc(cells + (size_t)(w > h ? w : h) + 2, sizeof(float));
    i32 i, x, y;
    if (!acc) return NULL;
    *sum = acc + cells;
    for (i = 0; i < count; i++) {
        const float *q = edges + 4 * i;
        edge_adds(acc, w, h, (q[0] - over[0]) * sx, (q[1] - over[1]) * sy, (q[2] - over[0]) * sx, (q[3] - over[1]) * sy);
    }
    for (y = 0; y < h; y++) {
        float *line = acc + (size_t)y * (size_t)(w + 1), run = 0, in;
        for (x = 0; x < w; x++) {
            run += line[x];
            in = fabsf(run);
            if (even_odd) {
                in = fmodf(in, 2);
                if (in > 1) in = 2 - in;
            }
            line[x] = in > 1 ? 1 : in;
        }
    }
    return acc;
}

/* Each cell made the mean of what lies within `half_x` cells of it on both sides, and within `half_y` above and below. */
static void spread_cells(float *acc, i32 w, i32 h, float half_x, float half_y, float *sum)
{
    i32 x, y;
    for (y = 0; y < h; y++) spread_line(acc + (size_t)y * (size_t)(w + 1), w, 1, half_x, sum);
    for (x = 0; x < w; x++) spread_line(acc + x, h, w + 1, half_y, sum);
}

bool mg_shade_shape_mask(const float *edges, i32 count, bool even_odd, int part, const float *over, float spread, i32 w, i32 h, u32 *px, i32 stride, u32 rgb)
{
    float *sum, *acc = in_cells(edges, count, even_odd, over, w, h, &sum);
    i32 x, y;
    if (!acc) return false;
    spread_cells(acc, w, h, spread * (float)w / (over[2] - over[0]), spread * (float)h / (over[3] - over[1]), sum);
    for (y = 0; y < h; y++) {
        const float *line = acc + (size_t)y * (size_t)(w + 1);
        u32 *to = (u32 *)(void *)((u8 *)px + (size_t)y * (size_t)stride);
        /* (A straight edge's mean goes evenly from 0 to 1 over the spread, and is a half at the edge itself.) */
        for (x = 0; x < w; x++) to[x] = pixel(mg_shade_at(part == MG_SHADE_AMBIENT ? 2 * line[x] : line[x]), rgb);
    }
    free(acc);
    return true;
}

static float narrowed(float cells) { return sqrtf(most(cells * cells - 0.25f, 0.01f)); }

bool mg_shade_blur_mask(const float *edges, i32 count, bool even_odd, const float *over, float sigma, i32 w, i32 h, u32 *px, i32 stride, u32 rgb)
{
    float *sum, *acc = in_cells(edges, count, even_odd, over, w, h, &sum);
    i32 x, y, k;
    if (!acc) return false;
    /* (The mean of what lies within a distance has a third of its square for a variance: three of them sigma's own. And each spreads a cell, the same all over, by a twelfth more.) */
    for (k = 0; k < 3; k++) spread_cells(acc, w, h, narrowed(sigma * (float)w / (over[2] - over[0])), narrowed(sigma * (float)h / (over[3] - over[1])), sum);
    for (y = 0; y < h; y++) {
        const float *line = acc + (size_t)y * (size_t)(w + 1);
        u32 *to = (u32 *)(void *)((u8 *)px + (size_t)y * (size_t)stride);
        for (x = 0; x < w; x++) to[x] = pixel(line[x], rgb);
    }
    free(acc);
    return true;
}

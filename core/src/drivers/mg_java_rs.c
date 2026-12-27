/*
 * RenderScript's intrinsics (android.renderscript, core/framework-overlay): the loops over an allocation's cells, which its
 * Java classes call through megler.Rs. On a phone they are the CPU driver's (frameworks/rs/cpu_ref), and what each cell
 * becomes is what that makes of it, to within the rounding its NEON code has as well: the blur's weights, the edges' cells
 * taken for those outside, the colour matrix's units, the YUV formula. Cells are bytes or floats, one to four a cell, rows
 * a stride apart; the caller has checked every size.
 *
 * The rows are shared out among the phone's cores, as Android's driver does. The inner loops go along a row with one weight at
 * a time, which every compiler here turns into the processor's own vector instructions.
 */
#include "mg_java.h"

#include <math.h>
#include <string.h>

#include "../dvm/mg_dvm.h"
#include "../host/mg_host.h"

#define N(name) static void name(mg_jcall *c)

/* ------------------------------------------------------------------ rows, among the cores */

typedef void (*rows_fn)(const void *job, int y0, int y1);

typedef struct rows_part {
    rows_fn fn;
    const void *job;
    int y0, y1;
} rows_part;

static MG_HOSTCB void rows_run(void *arg)
{
    const rows_part *p = (const rows_part *)arg;
    p->fn(p->job, p->y0, p->y1);
}

/* fn over the rows [y0, y1), in up to four parts at a time where each is worth a thread (`work`: cells' steps in all). */
static void rows(rows_fn fn, const void *job, int y0, int y1, double work)
{
    enum { MOST = 4 };
    rows_part part[MOST];
    mg_thread *t[MOST] = { NULL };
    int n = mg_cpu_count(), i;
    if (n > MOST) n = MOST;
    if (n > work / 400000.0) n = (int)(work / 400000.0);
    if (n > y1 - y0) n = y1 - y0;
    if (n < 2) {
        if (y1 > y0) fn(job, y0, y1);
        return;
    }
    for (i = 0; i < n; i++) {
        part[i].fn = fn;
        part[i].job = job;
        part[i].y0 = y0 + (int)((i64)(y1 - y0) * i / n);
        part[i].y1 = y0 + (int)((i64)(y1 - y0) * (i + 1) / n);
        if (i) t[i] = mg_thread_start(rows_run, &part[i], (size_t)256 << 10, "renderscript");
    }
    rows_run(&part[0]);
    for (i = 1; i < n; i++) {
        if (t[i]) mg_thread_join(t[i]);
        else rows_run(&part[i]);
    }
}

/* The elements of a primitive array of that type with at least that many of them; NULL for anything else. */
static void *elements(mg_jobj *a, char etype, u32 least)
{
    if (!a || a->kind != MG_J_PRIM_ARRAY || a->u.arr.etype != etype || a->u.arr.len < least) return NULL;
    return a->u.arr.data;
}

static int clampi(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }
static u8 to_u8(float v) { return (u8)(v <= 0.0f ? 0.0f : v >= 255.0f ? 255.0f : v); }

/* ------------------------------------------------------------------ the blur */

typedef struct blur_job {
    const u8 *in;
    u8 *out;
    int in_stride, out_stride, w, h, cells, r, x0, x1;
    u32 weight[2 * 25 + 1];            /* 65536 in all */
} blur_job;

/*
 * Each row: the rows around it gathered with their weights (16 bits kept of 24), then each cell's neighbours in that. In
 * whole numbers: the weights add up to 65536 and a gathered byte is under 65281, so that no sum passes 32 bits.
 */
static void blur_rows(const void *arg, int y0, int y1)
{
    const blur_job *j = (const blur_job *)arg;
    const int r = j->r, c = j->cells, n = j->w * c, side = r * c, from = j->x0 * c, count = (j->x1 - j->x0) * c;
    u32 *sum = (u32 *)mg_alloc(sizeof(u32) * (size_t)n);
    u16 *line = (u16 *)mg_alloc(sizeof(u16) * (size_t)(n + 2 * side));
    int y, k, i;
    for (y = y0; y < y1; y++) {
        u8 *to = j->out + (size_t)y * (size_t)j->out_stride + from;
        memset(sum, 0, sizeof(u32) * (size_t)n);
        for (k = -r; k <= r; k++) {
            const u8 *row = j->in + (size_t)clampi(y + k, 0, j->h - 1) * (size_t)j->in_stride;
            const u32 w = j->weight[k + r];
            for (i = 0; i < n; i++) sum[i] += w * row[i];
        }
        for (i = 0; i < n; i++) line[side + i] = (u16)(sum[i] >> 8);
        /* (The first and the last cell in place of those outside.) */
        for (i = 0; i < side; i++) line[i] = line[side + i % c];
        for (i = 0; i < side; i++) line[side + n + i] = line[n + i % c + side - c];
        memset(sum, 0, sizeof(u32) * (size_t)count);
        for (k = 0; k <= 2 * r; k++) {
            const u16 *at = line + from + k * c;
            const u32 w = j->weight[k];
            for (i = 0; i < count; i++) sum[i] += w * at[i];
        }
        for (i = 0; i < count; i++) to[i] = (u8)((sum[i] + (1u << 23)) >> 24);
    }
    free(sum);
    free(line);
}

/* blur(long in, int inStride, long out, int outStride, int w, int h, int cells, float radius, int x0, int x1, int y0, int y1) */
N(Rs_blur)
{
    blur_job j;
    const float radius = c->args[7].f, sigma = 0.4f * radius + 0.6f;
    float weight[2 * 25 + 1], all = 0.0f;
    u32 whole = 0;
    int k;
    memset(&j, 0, sizeof(j));
    j.in = (const u8 *)(mg_addr)c->args[0].j;
    j.in_stride = c->args[1].i;
    j.out = (u8 *)(mg_addr)c->args[2].j;
    j.out_stride = c->args[3].i;
    j.w = c->args[4].i;
    j.h = c->args[5].i;
    j.cells = c->args[6].i;
    j.x0 = c->args[8].i;
    j.x1 = c->args[9].i;
    j.r = clampi((int)ceilf(radius), 1, 25);
    if (!j.in || !j.out || j.w <= 0 || j.h <= 0) return;
    for (k = -j.r; k <= j.r; k++) all += weight[k + j.r] = expf(-(float)(k * k) / (2.0f * sigma * sigma));
    for (k = 0; k <= 2 * j.r; k++) whole += j.weight[k] = (u32)(weight[k] / all * 65536.0f + 0.5f);
    j.weight[j.r] += 65536u - whole;   /* (what rounding left over, or took too much: in the middle one) */
    rows(blur_rows, &j, c->args[10].i, c->args[11].i, (double)j.w * j.cells * (c->args[11].i - c->args[10].i) * (4.0 * j.r + 2.0));
}

/* ------------------------------------------------------------------ cell by cell */

typedef struct cell_job {
    const u8 *in;
    u8 *out;
    int in_stride, out_stride, in_cells, out_cells, x0, x1;
    bool in_float, out_float;
    float m[16], add[4];               /* a matrix by columns, and what is added after it */
    const u8 *table;                   /* four of 256 bytes */
    int mode;
} cell_job;

static const u8 *cell_row(const u8 *at, int stride, int y) { return at + (size_t)y * (size_t)stride; }

static void matrix_rows(const void *arg, int y0, int y1)
{
    const cell_job *j = (const cell_job *)arg;
    int y, x, k;
    /* (A cell of three takes the room of four, as RenderScript lays it out.) */
    const int in_step = j->in_cells == 3 ? 4 : j->in_cells, out_step = j->out_cells == 3 ? 4 : j->out_cells;
    for (y = y0; y < y1; y++) {
        const u8 *in = cell_row(j->in, j->in_stride, y);
        u8 *out = (u8 *)cell_row(j->out, j->out_stride, y);
        for (x = j->x0; x < j->x1; x++) {
            float v[4] = { 0, 0, 0, 0 };
            for (k = 0; k < j->in_cells; k++) v[k] = j->in_float ? ((const float *)in)[x * in_step + k] : (float)in[x * in_step + k];
            for (k = 0; k < j->out_cells; k++) {
                const float s = j->m[k] * v[0] + j->m[4 + k] * v[1] + j->m[8 + k] * v[2] + j->m[12 + k] * v[3] + j->add[k];
                if (j->out_float) ((float *)out)[x * out_step + k] = s;
                else out[x * out_step + k] = to_u8(s + 0.5f);
            }
        }
    }
}

static bool cell_args(cell_job *j, mg_jcall *c)
{
    memset(j, 0, sizeof(*j));
    j->in = (const u8 *)(mg_addr)c->args[0].j;
    j->in_stride = c->args[1].i;
    j->out = (u8 *)(mg_addr)c->args[2].j;
    j->out_stride = c->args[3].i;
    return j->in && j->out;
}

/* matrix(long in, int inStride, long out, int outStride, int inCells, boolean inFloat, int outCells, boolean outFloat, float[] m, float[] add, int x0, x1, y0, y1) */
N(Rs_matrix)
{
    cell_job j;
    const void *m = elements(c->args[8].l, 'F', 16), *add = elements(c->args[9].l, 'F', 4);
    if (!cell_args(&j, c) || !m || !add) return;
    j.in_cells = c->args[4].i;
    j.in_float = c->args[5].z != 0;
    j.out_cells = c->args[6].i;
    j.out_float = c->args[7].z != 0;
    memcpy(j.m, m, sizeof(j.m));
    memcpy(j.add, add, sizeof(j.add));
    j.x0 = c->args[10].i;
    j.x1 = c->args[11].i;
    rows(matrix_rows, &j, c->args[12].i, c->args[13].i, 20.0 * (j.x1 - j.x0) * (c->args[13].i - c->args[12].i));
}

static void table_rows(const void *arg, int y0, int y1)
{
    const cell_job *j = (const cell_job *)arg;
    int y, x;
    for (y = y0; y < y1; y++) {
        const u8 *in = cell_row(j->in, j->in_stride, y);
        u8 *out = (u8 *)cell_row(j->out, j->out_stride, y);
        for (x = 4 * j->x0; x < 4 * j->x1; x += 4) {
            out[x] = j->table[in[x]];
            out[x + 1] = j->table[256 + in[x + 1]];
            out[x + 2] = j->table[512 + in[x + 2]];
            out[x + 3] = j->table[768 + in[x + 3]];
        }
    }
}

/* table(long in, int inStride, long out, int outStride, byte[] rgba, int x0, x1, y0, y1) */
N(Rs_table)
{
    cell_job j;
    if (!cell_args(&j, c) || !(j.table = (const u8 *)elements(c->args[4].l, 'B', 1024))) return;
    j.x0 = c->args[5].i;
    j.x1 = c->args[6].i;
    rows(table_rows, &j, c->args[7].i, c->args[8].i, 4.0 * (j.x1 - j.x0) * (c->args[8].i - c->args[7].i));
}

/* A pair of cells put together: `d` is what is there and what comes of it (the "inout" one), `s` the other. */
static void blend_cell(int mode, const u8 *s, u8 *d)
{
    const int sa = s[3], da = d[3];
    int k, v;
    switch (mode) {
    case 0: memset(d, 0, 4); return;                                               /* CLEAR */
    case 1: memcpy(d, s, 4); return;                                               /* SRC */
    case 2: return;                                                                /* DST */
    case 3: for (k = 0; k < 4; k++) d[k] = (u8)clampi(s[k] + ((d[k] * (255 - sa)) >> 8), 0, 255); return;      /* SRC_OVER */
    case 4: for (k = 0; k < 4; k++) d[k] = (u8)clampi(d[k] + ((s[k] * (255 - da)) >> 8), 0, 255); return;      /* DST_OVER */
    case 5: for (k = 0; k < 4; k++) d[k] = (u8)((s[k] * da) >> 8); return;                                     /* SRC_IN */
    case 6: for (k = 0; k < 4; k++) d[k] = (u8)((d[k] * sa) >> 8); return;                                     /* DST_IN */
    case 7: for (k = 0; k < 4; k++) d[k] = (u8)((s[k] * (255 - da)) >> 8); return;                             /* SRC_OUT */
    case 8: for (k = 0; k < 4; k++) d[k] = (u8)((d[k] * (255 - sa)) >> 8); return;                             /* DST_OUT */
    case 9:                                                                        /* SRC_ATOP */
        for (k = 0; k < 3; k++) d[k] = (u8)clampi((s[k] * da + d[k] * (255 - sa)) >> 8, 0, 255);
        return;
    case 10:                                                                       /* DST_ATOP */
        for (k = 0; k < 3; k++) d[k] = (u8)clampi((d[k] * sa + s[k] * (255 - da)) >> 8, 0, 255);
        d[3] = (u8)sa;
        return;
    case 11: for (k = 0; k < 4; k++) d[k] ^= s[k]; return;                         /* XOR, which the driver makes of the bits */
    case 14: for (k = 0; k < 4; k++) d[k] = (u8)((s[k] * d[k]) >> 8); return;      /* MULTIPLY */
    case 34: for (k = 0; k < 4; k++) { v = d[k] + s[k]; d[k] = (u8)(v > 255 ? 255 : v); } return;              /* ADD */
    case 35: for (k = 0; k < 4; k++) { v = d[k] - s[k]; d[k] = (u8)(v < 0 ? 0 : v); } return;                  /* SUBTRACT */
    default: return;
    }
}

static void blend_rows(const void *arg, int y0, int y1)
{
    const cell_job *j = (const cell_job *)arg;
    int y, x;
    for (y = y0; y < y1; y++) {
        const u8 *in = cell_row(j->in, j->in_stride, y);
        u8 *out = (u8 *)cell_row(j->out, j->out_stride, y);
        for (x = j->x0; x < j->x1; x++) blend_cell(j->mode, in + 4 * x, out + 4 * x);
    }
}

/* blend(long in, int inStride, long inout, int inoutStride, int mode, int x0, x1, y0, y1) */
N(Rs_blend)
{
    cell_job j;
    if (!cell_args(&j, c)) return;
    j.mode = c->args[4].i;
    j.x0 = c->args[5].i;
    j.x1 = c->args[6].i;
    rows(blend_rows, &j, c->args[7].i, c->args[8].i, 12.0 * (j.x1 - j.x0) * (c->args[8].i - c->args[7].i));
}

/* ------------------------------------------------------------------ a cell of its neighbours */

typedef struct fold_job {
    const u8 *in;
    u8 *out;
    int in_stride, out_stride, w, h, cells, side, x0, x1;
    bool is_float;
    float k[25];
} fold_job;

static void fold_rows(const void *arg, int y0, int y1)
{
    const fold_job *j = (const fold_job *)arg;
    const int r = j->side / 2, c = j->cells == 3 ? 4 : j->cells;
    int y, x, i, a, b;
    for (y = y0; y < y1; y++) {
        const u8 *row[5];
        u8 *out = j->out + (size_t)y * (size_t)j->out_stride;
        for (a = 0; a < j->side; a++) row[a] = j->in + (size_t)clampi(y + a - r, 0, j->h - 1) * (size_t)j->in_stride;
        for (x = j->x0; x < j->x1; x++) {
            int at[5];
            for (b = 0; b < j->side; b++) at[b] = clampi(x + b - r, 0, j->w - 1) * c;
            for (i = 0; i < j->cells; i++) {
                float s = 0.0f;
                for (a = 0; a < j->side; a++)
                    for (b = 0; b < j->side; b++)
                        s += j->k[a * j->side + b] * (j->is_float ? ((const float *)row[a])[at[b] + i] : (float)row[a][at[b] + i]);
                if (j->is_float) ((float *)out)[x * c + i] = s;
                else out[x * c + i] = to_u8(s + 0.5f);
            }
        }
    }
}

/* fold(long in, int inStride, long out, int outStride, int w, int h, int cells, boolean isFloat, int side, float[] k, int x0, x1, y0, y1) */
N(Rs_fold)
{
    fold_job j;
    const void *k = elements(c->args[9].l, 'F', (u32)(c->args[8].i * c->args[8].i));
    memset(&j, 0, sizeof(j));
    j.in = (const u8 *)(mg_addr)c->args[0].j;
    j.in_stride = c->args[1].i;
    j.out = (u8 *)(mg_addr)c->args[2].j;
    j.out_stride = c->args[3].i;
    j.w = c->args[4].i;
    j.h = c->args[5].i;
    j.cells = c->args[6].i;
    j.is_float = c->args[7].z != 0;
    j.side = c->args[8].i;
    if (!j.in || !j.out || !k || (j.side != 3 && j.side != 5)) return;
    memcpy(j.k, k, sizeof(float) * (size_t)(j.side * j.side));
    j.x0 = c->args[10].i;
    j.x1 = c->args[11].i;
    rows(fold_rows, &j, c->args[12].i, c->args[13].i, (double)j.side * j.side * j.cells * (j.x1 - j.x0) * (c->args[13].i - c->args[12].i));
}

/* ------------------------------------------------------------------ YUV, sizes, a cube of colours, a count of values */

typedef struct yuv_job {
    const u8 *y, *u, *v;
    u8 *out;
    int y_stride, uv_stride, uv_step, out_stride, x0, x1;
} yuv_job;

static void yuv_rows(const void *arg, int y0, int y1)
{
    const yuv_job *j = (const yuv_job *)arg;
    int y, x;
    for (y = y0; y < y1; y++) {
        const u8 *ly = j->y + (size_t)y * (size_t)j->y_stride, *lu = j->u + (size_t)(y >> 1) * (size_t)j->uv_stride,
                 *lv = j->v + (size_t)(y >> 1) * (size_t)j->uv_stride;
        u8 *out = j->out + (size_t)y * (size_t)j->out_stride + 4 * j->x0;
        for (x = j->x0; x < j->x1; x++, out += 4) {
            const int Y = (ly[x] - 16) * 298 + 128, U = lu[(x >> 1) * j->uv_step] - 128, V = lv[(x >> 1) * j->uv_step] - 128;
            out[0] = (u8)clampi((Y + V * 409) >> 8, 0, 255);
            out[1] = (u8)clampi((Y - U * 100 - V * 208) >> 8, 0, 255);
            out[2] = (u8)clampi((Y + U * 516) >> 8, 0, 255);
            out[3] = 255;
        }
    }
}

/* yuv(long y, int yStride, long u, long v, int uvStride, int uvStep, long out, int outStride, int x0, x1, y0, y1) */
N(Rs_yuv)
{
    yuv_job j;
    j.y = (const u8 *)(mg_addr)c->args[0].j;
    j.y_stride = c->args[1].i;
    j.u = (const u8 *)(mg_addr)c->args[2].j;
    j.v = (const u8 *)(mg_addr)c->args[3].j;
    j.uv_stride = c->args[4].i;
    j.uv_step = c->args[5].i;
    j.out = (u8 *)(mg_addr)c->args[6].j;
    j.out_stride = c->args[7].i;
    j.x0 = c->args[8].i;
    j.x1 = c->args[9].i;
    if (!j.y || !j.u || !j.v || !j.out) return;
    rows(yuv_rows, &j, c->args[10].i, c->args[11].i, 10.0 * (j.x1 - j.x0) * (c->args[11].i - c->args[10].i));
}

typedef struct size_job {
    const u8 *in;
    u8 *out;
    int in_stride, out_stride, in_w, in_h, cells, x0, x1;
    bool is_float;
    float sx, sy;
} size_job;

/* The four weights of Catmull and Rom's curve between the second and the third of four points, `t` of the way. */
static void cubic_weights(float t, float w[4])
{
    const float t2 = t * t, t3 = t2 * t;
    w[0] = 0.5f * (-t + 2.0f * t2 - t3);
    w[1] = 0.5f * (2.0f - 5.0f * t2 + 3.0f * t3);
    w[2] = 0.5f * (t + 4.0f * t2 - 3.0f * t3);
    w[3] = 0.5f * (-t2 + t3);
}

static void size_rows(const void *arg, int y0, int y1)
{
    const size_job *j = (const size_job *)arg;
    const int c = j->cells == 3 ? 4 : j->cells;
    int y, x, i, a, b;
    for (y = y0; y < y1; y++) {
        const float fy = ((float)y + 0.5f) * j->sy - 0.5f;
        const int iy = (int)floorf(fy);
        const u8 *row[4];
        u8 *out = j->out + (size_t)y * (size_t)j->out_stride;
        float wy[4], wx[4];
        cubic_weights(fy - (float)iy, wy);
        for (a = 0; a < 4; a++) row[a] = j->in + (size_t)clampi(iy + a - 1, 0, j->in_h - 1) * (size_t)j->in_stride;
        for (x = j->x0; x < j->x1; x++) {
            const float fx = ((float)x + 0.5f) * j->sx - 0.5f;
            const int ix = (int)floorf(fx);
            int at[4];
            cubic_weights(fx - (float)ix, wx);
            for (b = 0; b < 4; b++) at[b] = clampi(ix + b - 1, 0, j->in_w - 1) * c;
            for (i = 0; i < j->cells; i++) {
                float s = 0.0f;
                for (a = 0; a < 4; a++) {
                    float line = 0.0f;
                    for (b = 0; b < 4; b++) line += wx[b] * (j->is_float ? ((const float *)row[a])[at[b] + i] : (float)row[a][at[b] + i]);
                    s += wy[a] * line;
                }
                if (j->is_float) ((float *)out)[x * c + i] = s;
                else out[x * c + i] = to_u8(s + 0.5f);
            }
        }
    }
}

/* size(long in, int inStride, int inW, int inH, long out, int outStride, int outW, int outH, int cells, boolean isFloat, int x0, x1, y0, y1) */
N(Rs_size)
{
    size_job j;
    memset(&j, 0, sizeof(j));
    j.in = (const u8 *)(mg_addr)c->args[0].j;
    j.in_stride = c->args[1].i;
    j.in_w = c->args[2].i;
    j.in_h = c->args[3].i;
    j.out = (u8 *)(mg_addr)c->args[4].j;
    j.out_stride = c->args[5].i;
    j.cells = c->args[8].i;
    j.is_float = c->args[9].z != 0;
    j.x0 = c->args[10].i;
    j.x1 = c->args[11].i;
    if (!j.in || !j.out || j.in_w <= 0 || j.in_h <= 0 || c->args[6].i <= 0 || c->args[7].i <= 0) return;
    j.sx = (float)j.in_w / (float)c->args[6].i;
    j.sy = (float)j.in_h / (float)c->args[7].i;
    rows(size_rows, &j, c->args[12].i, c->args[13].i, 20.0 * j.cells * (j.x1 - j.x0) * (c->args[13].i - c->args[12].i));
}

typedef struct cube_job {
    const u8 *in, *cube;
    u8 *out;
    int in_stride, out_stride, row, slice, dx, dy, dz, x0, x1;
} cube_job;

static void cube_rows(const void *arg, int y0, int y1)
{
    const cube_job *j = (const cube_job *)arg;
    int y, x, k, i;
    for (y = y0; y < y1; y++) {
        const u8 *in = cell_row(j->in, j->in_stride, y);
        u8 *out = (u8 *)cell_row(j->out, j->out_stride, y);
        for (x = 4 * j->x0; x < 4 * j->x1; x += 4) {
            const float fx = (float)in[x] * (float)(j->dx - 1) / 255.0f, fy = (float)in[x + 1] * (float)(j->dy - 1) / 255.0f,
                        fz = (float)in[x + 2] * (float)(j->dz - 1) / 255.0f;
            const int ix = clampi((int)fx, 0, j->dx - 1), iy = clampi((int)fy, 0, j->dy - 1), iz = clampi((int)fz, 0, j->dz - 1);
            const float tx = fx - (float)ix, ty = fy - (float)iy, tz = fz - (float)iz;
            float s[3] = { 0, 0, 0 };
            for (i = 0; i < 8; i++) {
                const float w = (i & 1 ? tx : 1.0f - tx) * (i & 2 ? ty : 1.0f - ty) * (i & 4 ? tz : 1.0f - tz);
                const u8 *cell;
                if (w == 0.0f) continue;
                cell = j->cube + (size_t)clampi(iz + (i >> 2), 0, j->dz - 1) * (size_t)j->slice + (size_t)clampi(iy + ((i >> 1) & 1), 0, j->dy - 1) * (size_t)j->row
                       + 4 * (size_t)clampi(ix + (i & 1), 0, j->dx - 1);
                for (k = 0; k < 3; k++) s[k] += w * (float)cell[k];
            }
            for (k = 0; k < 3; k++) out[x + k] = to_u8(s[k] + 0.5f);
            out[x + 3] = in[x + 3];
        }
    }
}

/* cube(long in, int inStride, long out, int outStride, long cube, int row, int slice, int dx, int dy, int dz, int x0, x1, y0, y1) */
N(Rs_cube)
{
    cube_job j;
    j.in = (const u8 *)(mg_addr)c->args[0].j;
    j.in_stride = c->args[1].i;
    j.out = (u8 *)(mg_addr)c->args[2].j;
    j.out_stride = c->args[3].i;
    j.cube = (const u8 *)(mg_addr)c->args[4].j;
    j.row = c->args[5].i;
    j.slice = c->args[6].i;
    j.dx = c->args[7].i;
    j.dy = c->args[8].i;
    j.dz = c->args[9].i;
    j.x0 = c->args[10].i;
    j.x1 = c->args[11].i;
    if (!j.in || !j.out || !j.cube || j.dx < 1 || j.dy < 1 || j.dz < 1) return;
    rows(cube_rows, &j, c->args[12].i, c->args[13].i, 60.0 * (j.x1 - j.x0) * (c->args[13].i - c->args[12].i));
}

/*
 * count(long in, int inStride, int cells, int[] counts, int outCells, float[] dot, int x0, x1, y0, y1): how many cells have each
 * value, `outCells` counts for each of 256; with `dot`, of the cells' parts put together by those weights.
 */
N(Rs_count)
{
    const u8 *in = (const u8 *)(mg_addr)c->args[0].j;
    const int stride = c->args[1].i, cells = c->args[2].i, step = cells == 3 ? 4 : cells, outs = c->args[4].i;
    const int row = outs == 3 ? 4 : outs;
    i32 *n = (i32 *)elements(c->args[3].l, 'I', (u32)(256 * row));
    const float *w = (const float *)elements(c->args[5].l, 'F', 4);
    int x, y, k;
    if (!in || !n) return;
    for (y = c->args[8].i; y < c->args[9].i; y++) {
        const u8 *at = in + (size_t)y * (size_t)stride;
        for (x = c->args[6].i; x < c->args[7].i; x++) {
            if (w) {
                float s = 0.5f;
                for (k = 0; k < cells; k++) s += w[k] * (float)at[x * step + k];
                n[to_u8(s)]++;
            } else {
                for (k = 0; k < outs && k < cells; k++) n[at[x * step + k] * row + k]++;
            }
        }
    }
}

/* copy(long from, int fromStride, long to, int toStride, int bytes, int rows): rows of cells from one place to another. */
N(Rs_copy)
{
    const u8 *from = (const u8 *)(mg_addr)c->args[0].j;
    u8 *to = (u8 *)(mg_addr)c->args[2].j;
    int y;
    if (!from || !to || c->args[4].i <= 0) return;
    for (y = 0; y < c->args[5].i; y++)
        memmove(to + (size_t)y * (size_t)c->args[3].i, from + (size_t)y * (size_t)c->args[1].i, (size_t)c->args[4].i);
}

static const mg_jhle k_rs[] = {
    { "megler/Rs", "blur", NULL, Rs_blur },
    { "megler/Rs", "matrix", NULL, Rs_matrix },
    { "megler/Rs", "table", NULL, Rs_table },
    { "megler/Rs", "blend", NULL, Rs_blend },
    { "megler/Rs", "fold", NULL, Rs_fold },
    { "megler/Rs", "yuv", NULL, Rs_yuv },
    { "megler/Rs", "size", NULL, Rs_size },
    { "megler/Rs", "cube", NULL, Rs_cube },
    { "megler/Rs", "count", NULL, Rs_count },
    { "megler/Rs", "copy", NULL, Rs_copy },
    { NULL, NULL, NULL, NULL },
};

const mg_jhle *mg_java_rs_natives(void) { return k_rs; }

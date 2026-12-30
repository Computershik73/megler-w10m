/*
 * The arithmetic of mg_agsl.c: one operation for L pixels ("lanes") at once, written for NEON where the processor has it. A
 * program's every operation is one of these loops, so they are what a RuntimeShader's picture takes: YouTube's rim of light on a
 * button, 587x107 pixels, took a BlackBerry Passport 955 ms, and its main thread waited (2026-12-28). Neither GCC nor clang
 * makes NEON of a loop over floats by itself on ARMv7: NEON there has no denormals, and a C program may ask for them.
 *
 * Results are GLSL's, which asks for less than C: a division, a square root and a power may differ from C's in the last bit or
 * two; a quotient or a root that is a whole number comes out as that number (tested for all up to 2048: mg_tests' lanes), for a
 * program takes its floor. What is out of a function's range is done lane by lane with C's.
 */
#ifndef MG_AGSL_LANES_H
#define MG_AGSL_LANES_H

#include <float.h>
#include <math.h>
#include <string.h>

#include "../mg_base.h"

#define L 32                            /* lanes: pixels run at once */

#if defined(__ARM_NEON) || defined(__ARM_NEON__)
#include <arm_neon.h>
#define LANES_NEON 1

typedef float32x4_t f4;
typedef uint32x4_t u4;

#define K4(x) vdupq_n_f32(x)
/* `o` made of `expr` for the lanes l to l + 3, L / 4 times. */
#define BY4(o, expr)                                                                                                   \
    do {                                                                                                               \
        int l;                                                                                                         \
        for (l = 0; l < L; l += 4) vst1q_f32((o) + l, (expr));                                                         \
    } while (0)
#define A4 vld1q_f32(a + l)
#define B4 vld1q_f32(b + l)
#define C4 vld1q_f32(c + l)

static inline f4 one_where(u4 m) { return vreinterpretq_f32_u32(vandq_u32(m, vdupq_n_u32(0x3F800000u))); }
static inline bool any4(u4 m)
{
    const uint32x2_t t = vorr_u32(vget_low_u32(m), vget_high_u32(m));
    return (vget_lane_u32(t, 0) | vget_lane_u32(t, 1)) != 0;
}

static inline f4 invsqrt4(f4 x)
{
#if defined(__aarch64__)
    return vdivq_f32(K4(1), vsqrtq_f32(x));
#else
    f4 r = vrsqrteq_f32(x);
    r = vmulq_f32(r, vrsqrtsq_f32(vmulq_f32(r, r), x));
    return vmulq_f32(r, vrsqrtsq_f32(vmulq_f32(r, r), x));
#endif
}

static inline f4 sqrt4(f4 x)
{
#if defined(__aarch64__)
    return vsqrtq_f32(x);
#else
    const f4 r = invsqrt4(x);
    f4 s = vmulq_f32(x, r);
    s = vmlaq_f32(s, vmulq_f32(vmlsq_f32(x, s, s), r), K4(0.5f));
    return vbslq_f32(vorrq_u32(vceqq_f32(x, K4(0)), vcgtq_f32(x, K4(FLT_MAX))), x, s);
#endif
}

static inline f4 floor4(f4 x)
{
#if defined(__aarch64__)
    return vrndmq_f32(x);
#else
    f4 t = vcvtq_f32_s32(vcvtq_s32_f32(x));
    t = vsubq_f32(t, one_where(vcgtq_f32(t, x)));
    return vbslq_f32(vcltq_f32(vabsq_f32(x), K4(8388608.0f)), t, x);
#endif
}

static inline f4 div4(f4 x, f4 y)
{
#if defined(__aarch64__)
    return vdivq_f32(x, y);
#else
    f4 r = vrecpeq_f32(y), q, n, more;
    r = vmulq_f32(r, vrecpsq_f32(y, r));
    r = vmulq_f32(r, vrecpsq_f32(y, r));
    q = vmulq_f32(x, r);
    /* (What is left of x, divided too; no number where the quotient or y has no end. And the whole number next to it, where that times y is x: a quotient that is one has not to be a little less.) */
    more = vmlaq_f32(q, vmlsq_f32(x, q, y), r);
    q = vbslq_f32(vceqq_f32(more, more), more, q);
    n = floor4(vaddq_f32(q, K4(0.5f)));
    return vbslq_f32(vceqq_f32(vmulq_f32(n, y), x), n, q);
#endif
}

/* 2 to the n, a whole number of -252 to 254, times x. */
static inline f4 scale4(f4 x, int32x4_t n)
{
    const int32x4_t half = vshrq_n_s32(n, 1), bias = vdupq_n_s32(127);
    x = vmulq_f32(x, vreinterpretq_f32_s32(vshlq_n_s32(vaddq_s32(half, bias), 23)));
    return vmulq_f32(x, vreinterpretq_f32_s32(vshlq_n_s32(vaddq_s32(vsubq_s32(n, half), bias), 23)));
}

/* (The polynomials are Cephes', of its functions of single precision.) */
static inline f4 exp24(f4 x)
{
    const f4 in = vmaxq_f32(vminq_f32(x, K4(129)), K4(-150)), n = floor4(vaddq_f32(in, K4(0.5f))), f = vsubq_f32(in, n);
    f4 p = vmlaq_f32(K4(1.339887440266574e-3f), K4(1.535336188319500e-4f), f);
    p = vmlaq_f32(K4(9.618437357674640e-3f), p, f);
    p = vmlaq_f32(K4(5.550332471162809e-2f), p, f);
    p = vmlaq_f32(K4(2.402264791363012e-1f), p, f);
    p = vmlaq_f32(K4(6.931472028550421e-1f), p, f);
    p = scale4(vmlaq_f32(K4(1), p, f), vcvtq_s32_f32(n));
    return vbslq_f32(vceqq_f32(x, x), p, x);
}

static inline f4 exp4(f4 x)
{
    const f4 in = vmaxq_f32(vminq_f32(x, K4(89.5f)), K4(-104)), n = floor4(vmlaq_f32(K4(0.5f), in, K4(1.44269504088896341f)));
    f4 r = vmlsq_f32(in, n, K4(0.693359375f)), p;
    r = vmlaq_f32(r, n, K4(2.12194440e-4f));
    p = vmlaq_f32(K4(1.3981999507e-3f), K4(1.9875691500e-4f), r);
    p = vmlaq_f32(K4(8.3334519073e-3f), p, r);
    p = vmlaq_f32(K4(4.1665795894e-2f), p, r);
    p = vmlaq_f32(K4(1.6666665459e-1f), p, r);
    p = vmlaq_f32(K4(5.0000001201e-1f), p, r);
    p = vaddq_f32(vmlaq_f32(r, p, vmulq_f32(r, r)), K4(1));
    p = scale4(p, vcvtq_s32_f32(n));
    return vbslq_f32(vceqq_f32(x, x), p, x);
}

/* x = (1 + m) 2^e, 1 + m from the root of a half to that of two; what the logarithm of 1 + m is more than m. (Of a positive number that is no denormal.) */
static inline f4 log_parts(f4 x, f4 *m, f4 *e)
{
    const uint32x4_t bits = vreinterpretq_u32_f32(x);
    f4 y = vreinterpretq_f32_u32(vorrq_u32(vandq_u32(bits, vdupq_n_u32(0x007FFFFFu)), vdupq_n_u32(0x3F000000u))), p, z;
    const u4 low = vcltq_f32(y, K4(0.707106781186547524f));
    *e = vsubq_f32(vcvtq_f32_s32(vsubq_s32(vreinterpretq_s32_u32(vshrq_n_u32(bits, 23)), vdupq_n_s32(126))), one_where(low));
    y = vsubq_f32(vaddq_f32(y, vreinterpretq_f32_u32(vandq_u32(vreinterpretq_u32_f32(y), low))), K4(1));
    z = vmulq_f32(y, y);
    p = vmlaq_f32(K4(-1.1514610310e-1f), K4(7.0376836292e-2f), y);
    p = vmlaq_f32(K4(1.1676998740e-1f), p, y);
    p = vmlaq_f32(K4(-1.2420140846e-1f), p, y);
    p = vmlaq_f32(K4(1.4249322787e-1f), p, y);
    p = vmlaq_f32(K4(-1.6668057665e-1f), p, y);
    p = vmlaq_f32(K4(2.0000714765e-1f), p, y);
    p = vmlaq_f32(K4(-2.4999993993e-1f), p, y);
    p = vmlaq_f32(K4(3.3333331174e-1f), p, y);
    *m = y;
    return vmlsq_f32(vmulq_f32(vmulq_f32(p, y), z), z, K4(0.5f));
}

/* What a logarithm is of what has none: of 0 (and what is too small) minus infinity, of infinity that, of less than 0 no number. */
static inline f4 log_ends(f4 x, f4 r)
{
    const f4 none = vreinterpretq_f32_u32(vdupq_n_u32(0x7FC00000u)), low = vreinterpretq_f32_u32(vdupq_n_u32(0xFF800000u));
    r = vbslq_f32(vcltq_f32(x, K4(FLT_MIN)), low, r);
    r = vbslq_f32(vcltq_f32(x, K4(0)), none, r);
    return vbslq_f32(vcleq_f32(x, K4(FLT_MAX)), r, x);
}

static inline f4 log24(f4 x)
{
    f4 m, e;
    const f4 y = log_parts(x, &m, &e), part = K4(0.44269504088896340736f);
    f4 r = vmlaq_f32(vmulq_f32(y, part), m, part);
    return log_ends(x, vaddq_f32(vaddq_f32(vaddq_f32(r, y), m), e));
}

static inline f4 log4(f4 x)
{
    f4 m, e;
    const f4 y = log_parts(x, &m, &e);
    return log_ends(x, vmlaq_f32(vaddq_f32(m, vmlsq_f32(y, e, K4(2.12194440e-4f))), e, K4(0.693359375f)));
}

/* (Of a base that is not negative.) */
static inline f4 pow4(f4 x, f4 y)
{
    const f4 r = exp24(vmulq_f32(y, log24(x)));
    return vbslq_f32(vorrq_u32(vceqq_f32(y, K4(0)), vceqq_f32(x, K4(1))), K4(1), r);
}

/* The sine, or the cosine, of an angle of no more than 8192. */
static inline f4 wave4(f4 x, bool cosine)
{
    const f4 n = floor4(vmlaq_f32(K4(0.5f), x, K4(0.636619772367581343f)));
    const int32x4_t q = vaddq_s32(vcvtq_s32_f32(n), vdupq_n_s32(cosine));
    f4 r = vmlsq_f32(x, n, K4(1.5703125f)), z, s, c;
    r = vmlsq_f32(r, n, K4(4.837512969970703125e-4f));
    r = vmlsq_f32(r, n, K4(7.54978995489188216e-8f));
    z = vmulq_f32(r, r);
    s = vmlaq_f32(K4(8.3321608736e-3f), K4(-1.9515295891e-4f), z);
    s = vmlaq_f32(K4(-1.6666654611e-1f), s, z);
    s = vmlaq_f32(r, vmulq_f32(s, z), r);
    c = vmlaq_f32(K4(-1.388731625493765e-3f), K4(2.443315711809948e-5f), z);
    c = vmlaq_f32(K4(4.166664568298827e-2f), c, z);
    c = vmlaq_f32(vmlsq_f32(K4(1), z, K4(0.5f)), vmulq_f32(c, z), z);
    r = vbslq_f32(vtstq_s32(q, vdupq_n_s32(1)), c, s);
    return vreinterpretq_f32_u32(veorq_u32(vreinterpretq_u32_f32(r), vshlq_n_u32(vandq_u32(vreinterpretq_u32_s32(q), vdupq_n_u32(2)), 30)));
}

/* The lanes l to l + 3 of a mask of L bits. */
static inline u4 mask4(u32 m, int l)
{
    static const u32 bit[4] = { 1, 2, 4, 8 };
    return vtstq_u32(vdupq_n_u32(m >> l), vld1q_u32(bit));
}
#else
#define LANES_NEON 0
#endif

/* ------------------------------------------------------------------ one operation, `o` of `a` (and `b`, `c`); `o` may be `a` */

#if LANES_NEON
#define LANES_1(name, vec, one) static void name(float *o, const float *a) { BY4(o, vec); }
#define LANES_2(name, vec, one) static void name(float *o, const float *a, const float *b) { BY4(o, vec); }
#define LANES_3(name, vec, one) static void name(float *o, const float *a, const float *b, const float *c) { BY4(o, vec); }
#else
#define LANES_1(name, vec, one) static void name(float *o, const float *a) { int l; for (l = 0; l < L; l++) o[l] = (one); }
#define LANES_2(name, vec, one) static void name(float *o, const float *a, const float *b) { int l; for (l = 0; l < L; l++) o[l] = (one); }
#define LANES_3(name, vec, one) static void name(float *o, const float *a, const float *b, const float *c) { int l; for (l = 0; l < L; l++) o[l] = (one); }
#endif

LANES_2(lanes_add, vaddq_f32(A4, B4), a[l] + b[l])
LANES_2(lanes_sub, vsubq_f32(A4, B4), a[l] - b[l])
LANES_2(lanes_mul, vmulq_f32(A4, B4), a[l] * b[l])
LANES_2(lanes_div, div4(A4, B4), a[l] / b[l])
LANES_2(lanes_mod, vmlsq_f32(A4, B4, floor4(div4(A4, B4))), a[l] - b[l] * floorf(a[l] / b[l]))
LANES_2(lanes_lt, one_where(vcltq_f32(A4, B4)), a[l] < b[l] ? 1.0f : 0.0f)
LANES_2(lanes_le, one_where(vcleq_f32(A4, B4)), a[l] <= b[l] ? 1.0f : 0.0f)
LANES_1(lanes_neg, vnegq_f32(A4), -a[l])
LANES_1(lanes_abs, vabsq_f32(A4), fabsf(a[l]))
LANES_1(lanes_sign, vsubq_f32(one_where(vcgtq_f32(A4, K4(0))), one_where(vcltq_f32(A4, K4(0)))), a[l] > 0 ? 1.0f : a[l] < 0 ? -1.0f : 0.0f)
LANES_1(lanes_floor, floor4(A4), floorf(a[l]))
LANES_1(lanes_ceil, vnegq_f32(floor4(vnegq_f32(A4))), ceilf(a[l]))
LANES_1(lanes_fract, vsubq_f32(A4, floor4(A4)), a[l] - floorf(a[l]))
LANES_1(lanes_saturate, vminq_f32(vmaxq_f32(A4, K4(0)), K4(1)), a[l] < 0 ? 0.0f : a[l] > 1 ? 1.0f : a[l])
LANES_1(lanes_sqrt, sqrt4(A4), sqrtf(a[l]))
LANES_1(lanes_invsqrt, invsqrt4(A4), 1.0f / sqrtf(a[l]))
LANES_1(lanes_exp, exp4(A4), expf(a[l]))
LANES_1(lanes_exp2, exp24(A4), exp2f(a[l]))
LANES_1(lanes_log, log4(A4), logf(a[l]))
LANES_1(lanes_log2, log24(A4), log2f(a[l]))
LANES_2(lanes_min, vminq_f32(A4, B4), b[l] < a[l] ? b[l] : a[l])
LANES_2(lanes_max, vmaxq_f32(A4, B4), a[l] < b[l] ? b[l] : a[l])
LANES_2(lanes_step, one_where(vcgeq_f32(B4, A4)), b[l] < a[l] ? 0.0f : 1.0f)
LANES_3(lanes_clamp, vminq_f32(vmaxq_f32(A4, B4), C4), c[l] < (a[l] < b[l] ? b[l] : a[l]) ? c[l] : (a[l] < b[l] ? b[l] : a[l]))
LANES_3(lanes_mix, vmlaq_f32(A4, vsubq_f32(B4, A4), C4), a[l] + (b[l] - a[l]) * c[l])
/* o + a b, a sum's next member */
LANES_2(lanes_more, vmlaq_f32(vld1q_f32(o + l), A4, B4), o[l] + a[l] * b[l])

/* a and b the edges, c what is between them */
static void lanes_smoothstep(float *o, const float *a, const float *b, const float *c)
{
    int l;
#if LANES_NEON
    for (l = 0; l < L; l += 4) {
        const f4 t = vminq_f32(vmaxq_f32(div4(vsubq_f32(C4, A4), vsubq_f32(B4, A4)), K4(0)), K4(1));
        vst1q_f32(o + l, vmulq_f32(vmulq_f32(t, t), vmlsq_f32(K4(3), t, K4(2))));
    }
#else
    for (l = 0; l < L; l++) {
        float t = (c[l] - a[l]) / (b[l] - a[l]);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        o[l] = t * t * (3 - 2 * t);
    }
#endif
}

static void lanes_pow(float *o, const float *a, const float *b)
{
    int l;
#if LANES_NEON
    for (l = 0; l < L; l += 4) {
        /* (A negative base has a power for a whole number: C's.) */
        if (any4(vcltq_f32(A4, K4(0)))) {
            int i;
            for (i = l; i < l + 4; i++) o[i] = powf(a[i], b[i]);
        } else {
            vst1q_f32(o + l, pow4(A4, B4));
        }
    }
#else
    for (l = 0; l < L; l++) o[l] = powf(a[l], b[l]);
#endif
}

static void lanes_wave(float *o, const float *a, bool cosine)
{
    int l;
#if LANES_NEON
    for (l = 0; l < L; l += 4) {
        if (any4(vmvnq_u32(vcleq_f32(vabsq_f32(A4), K4(8192))))) {
            int i;
            for (i = l; i < l + 4; i++) o[i] = cosine ? cosf(a[i]) : sinf(a[i]);
        } else {
            vst1q_f32(o + l, wave4(A4, cosine));
        }
    }
#else
    for (l = 0; l < L; l++) o[l] = cosine ? cosf(a[l]) : sinf(a[l]);
#endif
}

/* The sum over n components, L floats apart, of a's and b's products. */
static void lanes_dot(float *o, const float *a, const float *b, int n)
{
    float s[L];
    int i;
    lanes_mul(s, a, b);
    for (i = 1; i < n; i++) lanes_more(s, a + (size_t)i * L, b + (size_t)i * L);
    memcpy(o, s, sizeof(s));
}

/* The lanes that are not 0, a bit each. */
static u32 lanes_true(const float *a)
{
    u32 t = 0;
    int l;
#if LANES_NEON
    static const u32 bit[4] = { 1, 2, 4, 8 };
    for (l = 0; l < L; l += 4) {
        const u4 b = vbicq_u32(vld1q_u32(bit), vceqq_f32(A4, K4(0)));
        const uint32x2_t h = vorr_u32(vget_low_u32(b), vget_high_u32(b));
        t |= (vget_lane_u32(h, 0) | vget_lane_u32(h, 1)) << l;
    }
#else
    for (l = 0; l < L; l++)
        if (a[l] != 0) t |= 1u << l;
#endif
    return t;
}

/* a's lanes where the bit of m is set, b's elsewhere. */
static void lanes_choose(float *o, const float *a, const float *b, u32 m)
{
    int l;
#if LANES_NEON
    for (l = 0; l < L; l += 4) vst1q_u32((u32 *)(void *)(o + l), vbslq_u32(mask4(m, l), vld1q_u32((const u32 *)(const void *)(a + l)), vld1q_u32((const u32 *)(const void *)(b + l))));
#else
    for (l = 0; l < L; l++) memcpy(&o[l], (m >> l) & 1 ? &a[l] : &b[l], sizeof(float));
#endif
}

/* The first n of L pixels as 0xAARRGGBB: red, green, blue and alpha of 0 to 1, L of each, a colour no more than its alpha (premultiplied: Skia's store clamps so too). */
static u32 lanes_channel(float v, float hi)
{
    if (!(v > 0)) return 0;
    if (v > hi) v = hi;
    return (u32)(v * 255.0f + 0.5f);
}

static void lanes_pixels(u32 *px, const float *a, int n)
{
    int l = 0;
#if LANES_NEON
    const f4 zero = K4(0), full = K4(255), half = K4(0.5f);
    for (; l + 4 <= n; l += 4) {
        f4 v = vld1q_f32(a + 3 * L + l), hi;
        u4 p, to;
        int i;
        v = vminq_f32(vbslq_f32(vcgtq_f32(v, zero), v, zero), K4(1));
        to = vcvtq_u32_f32(vmlaq_f32(half, v, full));
        hi = vcvtq_f32_u32(to);
        p = vshlq_n_u32(to, 24);
        for (i = 0; i < 3; i++) {
            v = vld1q_f32(a + i * L + l);
            v = vminq_f32(vmulq_f32(vbslq_f32(vcgtq_f32(v, zero), v, zero), full), hi);
            to = vcvtq_u32_f32(vaddq_f32(v, half));
            p = vorrq_u32(p, vshlq_u32(to, vdupq_n_s32(16 - 8 * i)));
        }
        vst1q_u32(px + l, p);
    }
#endif
    for (; l < n; l++) {
        const u32 A = lanes_channel(a[3 * L + l], 1.0f);
        const float hi = (float)A / 255.0f;
        px[l] = A << 24 | lanes_channel(a[l], hi) << 16 | lanes_channel(a[L + l], hi) << 8 | lanes_channel(a[2 * L + l], hi);
    }
}

#if LANES_NEON
#undef A4
#undef B4
#undef C4
#undef BY4
#undef K4
#endif
#undef LANES_1
#undef LANES_2
#undef LANES_3

#endif

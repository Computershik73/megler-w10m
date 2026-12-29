/*
 * libm for guest code.
 *
 * Every function here takes or returns floating point, so none can be the
 * host's own on 32-bit ARM: the guest passes a double in two integer
 * registers and a float in one, the host expects them in VFP registers. Each
 * wrapper takes them as the guest passes them -- gfloat and gdouble, the bits
 * there and the values elsewhere (mg_bionic.h) -- and hands the host's
 * function real values.
 *
 * long double is a double on 32-bit ARM and on x86, and IEEE's 128-bit quad on
 * the 64-bit ABIs: the *l functions take and return gldouble, and compute in
 * double.
 */
#include "mg_bionic.h"

#include <math.h>

#define D1(n) MG_SF_D_D(g_##n, n)
#define D2(n) MG_SF_D_DD(g_##n, n)
#define F1(n) MG_SF_F_F(g_##n, n)
#define F2(n) MG_SF_F_FF(g_##n, n)
#define L1(n) MG_SF_L_L(g_##n##l, n)
#define L2(n) MG_SF_L_LL(g_##n##l, n)

/* (Of 0 and -0 the greater is 0 and the less -0, whichever comes first, as bionic has it; the hosts take the first or the second.) */
static double greater(double a, double b) { return a == 0 && b == 0 ? (signbit(a) ? b : a) : fmax(a, b); }
static double less(double a, double b) { return a == 0 && b == 0 ? (signbit(a) ? a : b) : fmin(a, b); }
static float greaterf(float a, float b) { return (float)greater(a, b); }
static float lessf(float a, float b) { return (float)less(a, b); }
MG_SF_D_DD(g_fmax, greater) MG_SF_D_DD(g_fmin, less) MG_SF_F_FF(g_fmaxf, greaterf) MG_SF_F_FF(g_fminf, lessf) MG_SF_L_LL(g_fmaxl, greater) MG_SF_L_LL(g_fminl, less)

D1(sin) D1(cos) D1(tan) D1(asin) D1(acos) D1(atan) D1(sinh) D1(cosh) D1(tanh) D1(asinh) D1(acosh) D1(atanh)
D1(exp) D1(exp2) D1(expm1) D1(log) D1(log2) D1(log10) D1(log1p) D1(sqrt) D1(cbrt) D1(fabs)
D1(erf) D1(erfc) D1(tgamma) D1(lgamma) D1(logb)
D2(atan2) D2(pow) D2(hypot) D2(fmod) D2(remainder) D2(fdim) D2(copysign) D2(nextafter)

F1(sinf) F1(cosf) F1(tanf) F1(asinf) F1(acosf) F1(atanf) F1(sinhf) F1(coshf) F1(tanhf) F1(asinhf) F1(acoshf) F1(atanhf)
F1(expf) F1(exp2f) F1(expm1f) F1(logf) F1(log2f) F1(log10f) F1(log1pf) F1(sqrtf) F1(cbrtf) F1(fabsf)
F1(erff) F1(erfcf) F1(tgammaf) F1(lgammaf) F1(logbf)
F2(atan2f) F2(powf) F2(hypotf) F2(fmodf) F2(remainderf) F2(fdimf) F2(copysignf) F2(nextafterf)

/*
 * Rounding to a whole number: floor, ceil, trunc, round, rint and nearbyint, and lround, lrint, llround and llrint, of floats
 * and doubles -- worked out on the bits in integer registers, as bionic's (FreeBSD's) libm does them, not by the host's.
 * The host's on the phone, the UCRT's, store the value to the stack and take it apart in halfwords there (roundf calls
 * _fd_int twice, which loads, masks and stores halfwords of it, and loads it back whole; lroundf calls _fdtest, then
 * roundf, then compares and converts), and a guest's softfp float went through the stack into a VFP register for them and
 * back: Geekbench 5's Horizon Detection calls lroundf and roundf for each of 21 angles at every edge pixel of its 9
 * megapixel picture (its Hough transform, libgeekbench.so+0x23191c), and ran at 0.74 of Android's speed on the same phone
 * where its other workloads ran 1.2 to 1.9 times as fast. Here the guest's bits come in r0 (r0:r1 for a double) and go back
 * so, with no float register and no memory in between.
 *
 * The results are IEEE 754's: halves away from zero for round and lround, to even for rint, nearbyint, lrint and llrint
 * (the rounding mode is always to nearest here: fesetround, below, takes no other), the sign of a zero kept, a NaN given
 * back quiet (as bionic's x + x makes it), inexact never raised (nothing reads the exceptions: fetestexcept, below). An
 * integer too big for the result, an infinity and a NaN go to the result by the C conversion of the value, which is what
 * the guest's own compiler makes of bionic's `(long)roundf(x)`: saturated, and 0 for a NaN, on ARM.
 */
enum { R_TRUNC, R_FLOOR, R_CEIL, R_ROUND, R_RINT };

/* (Made in each wrapper with its rounding: one call of the guest's is a few instructions and no switch.) */
#if defined(_MSC_VER)
#define ROUND_INLINE static __forceinline
#else
#define ROUND_INLINE static inline __attribute__((always_inline))
#endif

#if MG_GUEST_SOFTFP
#define F_BITS(x) (x)
#define F_GUEST(b) (b)
#define D_BITS(x) (x)
#define D_GUEST(b) (b)
#else
#define F_BITS(x) mg_fb(x)
#define F_GUEST(b) mg_f(b)
#define D_BITS(x) mg_db(x)
#define D_GUEST(b) mg_d(b)
#endif

/* A float's bits rounded to a whole number by `how`. */
ROUND_INLINE u32 round_f(u32 u, int how)
{
    u32 sign = u & 0x80000000u, a = u & 0x7FFFFFFFu, one, frac, whole;
    int e = (int)(a >> 23) - 127;
    if (e >= 23) return a > 0x7F800000u ? u | 0x00400000u : u;   /* whole already, an infinity, or a NaN made quiet */
    if (e < 0) {
        /* |x| < 1: a zero or a one of its sign. */
        bool up;
        if (!a) return u;
        switch (how) {
        case R_FLOOR: up = sign != 0; break;
        case R_CEIL: up = !sign; break;
        case R_ROUND: up = a >= 0x3F000000u; break;            /* 0.5 and more */
        case R_RINT: up = a > 0x3F000000u; break;              /* more than 0.5: a half goes to the even 0 */
        default: up = false; break;
        }
        return sign | (up ? 0x3F800000u : 0);
    }
    one = 0x00800000u >> e;            /* a unit of the whole number, where it is in the bits */
    frac = a & (one - 1);
    if (!frac) return u;
    whole = a - frac;
    switch (how) {
    case R_FLOOR: if (sign) whole += one; break;           /* (a carry out of the fraction raises the exponent, as it should) */
    case R_CEIL: if (!sign) whole += one; break;
    case R_ROUND: if (frac >= one >> 1) whole += one; break;
    case R_RINT: if (frac > one >> 1 || (frac == one >> 1 && (whole & one))) whole += one; break;
    default: break;
    }
    return sign | whole;
}

/* And a double's. */
ROUND_INLINE u64 round_d(u64 u, int how)
{
    u64 sign = u & 0x8000000000000000ull, a = u & 0x7FFFFFFFFFFFFFFFull, one, frac, whole;
    int e = (int)(a >> 52) - 1023;
    if (e >= 52) return a > 0x7FF0000000000000ull ? u | 0x0008000000000000ull : u;
    if (e < 0) {
        bool up;
        if (!a) return u;
        switch (how) {
        case R_FLOOR: up = sign != 0; break;
        case R_CEIL: up = !sign; break;
        case R_ROUND: up = a >= 0x3FE0000000000000ull; break;
        case R_RINT: up = a > 0x3FE0000000000000ull; break;
        default: up = false; break;
        }
        return sign | (up ? 0x3FF0000000000000ull : 0);
    }
    one = 0x0010000000000000ull >> e;
    frac = a & (one - 1);
    if (!frac) return u;
    whole = a - frac;
    switch (how) {
    case R_FLOOR: if (sign) whole += one; break;
    case R_CEIL: if (!sign) whole += one; break;
    case R_ROUND: if (frac >= one >> 1) whole += one; break;
    case R_RINT: if (frac > one >> 1 || (frac == one >> 1 && (whole & one))) whole += one; break;
    default: break;
    }
    return sign | whole;
}

/*
 * A whole float as a 32-bit integer where |v| < 2^23, every whole float below that being exact in one; false for one of
 * 2^23 or more, an infinity and a NaN, which the wrappers convert as C does (exact where the result has room for it).
 */
ROUND_INLINE bool small_f(u32 v, i32 *r)
{
    int e = (int)((v >> 23) & 0xFF) - 127;
    u32 m;
    if (e >= 23) return false;
    if (e < 0) {
        *r = 0;
        return true;
    }
    m = ((v & 0x007FFFFFu) | 0x00800000u) >> (23 - e);   /* (exact: the value is whole) */
    *r = (v >> 31) ? -(i32)m : (i32)m;
    return true;
}

/* A whole double as a 32-bit integer where |v| < 2^31; false otherwise. */
ROUND_INLINE bool small_d(u64 v, i32 *r)
{
    int e = (int)((v >> 52) & 0x7FF) - 1023;
    u32 m;
    if (e >= 31) return false;
    if (e < 0) {
        *r = 0;
        return true;
    }
    m = (u32)(((v & 0x000FFFFFFFFFFFFFull) | 0x0010000000000000ull) >> (52 - e));
    *r = (v >> 63) ? -(i32)m : (i32)m;
    return true;
}

static gfloat g_floorf(gfloat x) { return F_GUEST(round_f(F_BITS(x), R_FLOOR)); }
static gfloat g_ceilf(gfloat x) { return F_GUEST(round_f(F_BITS(x), R_CEIL)); }
static gfloat g_truncf(gfloat x) { return F_GUEST(round_f(F_BITS(x), R_TRUNC)); }
static gfloat g_roundf(gfloat x) { return F_GUEST(round_f(F_BITS(x), R_ROUND)); }
static gfloat g_rintf(gfloat x) { return F_GUEST(round_f(F_BITS(x), R_RINT)); }
static gdouble g_floor(gdouble x) { return D_GUEST(round_d(D_BITS(x), R_FLOOR)); }
static gdouble g_ceil(gdouble x) { return D_GUEST(round_d(D_BITS(x), R_CEIL)); }
static gdouble g_trunc(gdouble x) { return D_GUEST(round_d(D_BITS(x), R_TRUNC)); }
static gdouble g_round(gdouble x) { return D_GUEST(round_d(D_BITS(x), R_ROUND)); }
static gdouble g_rint(gdouble x) { return D_GUEST(round_d(D_BITS(x), R_RINT)); }
/* (rint without inexact: the same here.) */
static gfloat g_nearbyintf(gfloat x) { return F_GUEST(round_f(F_BITS(x), R_RINT)); }
static gdouble g_nearbyint(gdouble x) { return D_GUEST(round_d(D_BITS(x), R_RINT)); }

static glong g_lroundf(gfloat x)
{
    u32 v = round_f(F_BITS(x), R_ROUND);
    i32 r;
    return small_f(v, &r) ? (glong)r : (glong)mg_f(v);
}
static glong g_lrintf(gfloat x)
{
    u32 v = round_f(F_BITS(x), R_RINT);
    i32 r;
    return small_f(v, &r) ? (glong)r : (glong)mg_f(v);
}
static i64 g_llroundf(gfloat x)
{
    u32 v = round_f(F_BITS(x), R_ROUND);
    i32 r;
    return small_f(v, &r) ? (i64)r : (i64)mg_f(v);
}
static i64 g_llrintf(gfloat x)
{
    u32 v = round_f(F_BITS(x), R_RINT);
    i32 r;
    return small_f(v, &r) ? (i64)r : (i64)mg_f(v);
}
static glong g_lround(gdouble x)
{
    u64 v = round_d(D_BITS(x), R_ROUND);
    i32 r;
    return small_d(v, &r) ? (glong)r : (glong)mg_d(v);
}
static glong g_lrint(gdouble x)
{
    u64 v = round_d(D_BITS(x), R_RINT);
    i32 r;
    return small_d(v, &r) ? (glong)r : (glong)mg_d(v);
}
static i64 g_llround(gdouble x)
{
    u64 v = round_d(D_BITS(x), R_ROUND);
    i32 r;
    return small_d(v, &r) ? (i64)r : (i64)mg_d(v);
}
static i64 g_llrint(gdouble x)
{
    u64 v = round_d(D_BITS(x), R_RINT);
    i32 r;
    return small_d(v, &r) ? (i64)r : (i64)mg_d(v);
}

L1(sin) L1(cos) L1(tan) L1(asin) L1(acos) L1(atan) L1(exp) L1(log) L1(log10) L1(log2) L1(sqrt) L1(cbrt) L1(fabs)
L1(floor) L1(ceil) L1(round) L1(trunc) L1(rint) L1(nearbyint) L1(expm1) L1(log1p)
/* (imo Lite's call engine, libimostream.so, imports erfcl.) */
L1(erf) L1(erfc) L1(tgamma) L1(lgamma)
L2(atan2) L2(pow) L2(fmod) L2(hypot) L2(copysign) L2(nextafter) L2(remainder)

static gdouble g_exp10(gdouble x) { return mg_gdb(pow(10.0, mg_gd(x))); }
static gfloat g_exp10f(gfloat x) { return mg_gfb(powf(10.0f, mg_gf(x))); }
static gdouble g_fma(gdouble x, gdouble y, gdouble z) { return mg_gdb(fma(mg_gd(x), mg_gd(y), mg_gd(z))); }
static gfloat g_fmaf(gfloat x, gfloat y, gfloat z) { return mg_gfb(fmaf(mg_gf(x), mg_gf(y), mg_gf(z))); }
static gldouble g_fmal(gldouble x, gldouble y, gldouble z) { return mg_gldb(fma(mg_gld(x), mg_gld(y), mg_gld(z))); }
static gdouble g_ldexp(gdouble x, int e) { return mg_gdb(ldexp(mg_gd(x), e)); }
static gfloat g_ldexpf(gfloat x, int e) { return mg_gfb(ldexpf(mg_gf(x), e)); }
static gldouble g_ldexpl(gldouble x, int e) { return mg_gldb(ldexp(mg_gld(x), e)); }
static gdouble g_scalbln(gdouble x, glong e) { return mg_gdb(scalbln(mg_gd(x), e)); }
static gfloat g_scalblnf(gfloat x, glong e) { return mg_gfb(scalblnf(mg_gf(x), e)); }
static gdouble g_frexp(gdouble x, int *e) { return mg_gdb(frexp(mg_gd(x), e)); }
static gfloat g_frexpf(gfloat x, int *e) { return mg_gfb(frexpf(mg_gf(x), e)); }
static gldouble g_frexpl(gldouble x, int *e) { return mg_gldb(frexp(mg_gld(x), e)); }
/* (The whole part goes where the guest says, as a double, a float or a long double of its own.) */
static gdouble g_modf(gdouble x, double *ip) { return mg_gdb(modf(mg_gd(x), ip)); }
static gfloat g_modff(gfloat x, float *ip) { return mg_gfb(modff(mg_gf(x), ip)); }
static gldouble g_modfl(gldouble x, gldouble *ip)
{
    double whole, part = modf(mg_gld(x), &whole);
    *ip = mg_gldb(whole);
    return mg_gldb(part);
}
static gdouble g_remquo(gdouble x, gdouble y, int *q) { return mg_gdb(remquo(mg_gd(x), mg_gd(y), q)); }
static gfloat g_remquof(gfloat x, gfloat y, int *q) { return mg_gfb(remquof(mg_gf(x), mg_gf(y), q)); }
static gdouble g_nan(const char *tag) { return mg_gdb(nan(tag)); }
static gfloat g_nanf(const char *tag) { return mg_gfb(nanf(tag)); }
static glong g_lroundl(gldouble x) { return lround(mg_gld(x)); }
static i64 g_llroundl(gldouble x) { return llround(mg_gld(x)); }
static glong g_lrintl(gldouble x) { return lrint(mg_gld(x)); }
static i64 g_llrintl(gldouble x) { return llrint(mg_gld(x)); }
/* (bionic's words for 0 and for no number: -INT_MAX and INT_MAX; the hosts have others.) */
static int ilogb_of(double x) { return x == 0 ? -2147483647 : isnan(x) || isinf(x) ? 2147483647 : ilogb(x); }
static int g_ilogb(gdouble x) { return ilogb_of(mg_gd(x)); }
static int g_ilogbf(gfloat x) { return ilogb_of(mg_gf(x)); }
/* nexttoward: a double toward a long double. */
static gdouble g_nexttoward(gdouble x, gldouble y) { return mg_gdb(nextafter(mg_gd(x), mg_gld(y))); }
/* nexttowardf: the float next to x toward a long double, one that may lie between two floats (so not nextafterf toward y made
   a float). It was not there; many apps' libraries import it (an unbound import of libm's, in the logs of 2026-12). */
static gfloat g_nexttowardf(gfloat x, gldouble y)
{
    float f = mg_gf(x);
    double t = mg_gld(y);
    if (isnan(f) || isnan(t)) return mg_gfb((float)((double)f + t));
    if ((double)f == t) return mg_gfb((float)t);
    return mg_gfb(nextafterf(f, (double)f < t ? INFINITY : -INFINITY));
}
static void g_sincos(gdouble x, double *s, double *c) { *s = sin(mg_gd(x)); *c = cos(mg_gd(x)); }
static void g_sincosf(gfloat x, float *s, float *c) { *s = sinf(mg_gf(x)); *c = cosf(mg_gf(x)); }
static gdouble g_lgamma_r(gdouble x, int *sign)
{
    double v = mg_gd(x), r = lgamma(v);
    /* The gamma function is negative between -(2k+1) and -2k. */
    if (sign) *sign = (v < 0 && floor(v) != v && fmod(floor(v), 2.0) != 0) ? -1 : 1;
    return mg_gdb(r);
}
static gfloat g_lgammaf_r(gfloat x, int *sign)
{
    double v = mg_gf(x);
    if (sign) *sign = (v < 0 && floor(v) != v && fmod(floor(v), 2.0) != 0) ? -1 : 1;
    return mg_gfb(lgammaf(mg_gf(x)));
}
static gdouble g_significand(gdouble x)
{
    int e;
    return mg_gdb(frexp(mg_gd(x), &e) * 2.0);
}

/* Classification: bionic's own names behind <math.h>'s macros. */
static int g_isnan(gdouble x) { return isnan(mg_gd(x)) ? 1 : 0; }
static int g_isnanf(gfloat x) { return isnan(mg_gf(x)) ? 1 : 0; }
static int g_isnanl(gldouble x) { return isnan(mg_gld(x)) ? 1 : 0; }
static int g_isinf(gdouble x) { return isinf(mg_gd(x)) ? 1 : 0; }
static int g_isinff(gfloat x) { return isinf(mg_gf(x)) ? 1 : 0; }
static int g_isinfl(gldouble x) { return isinf(mg_gld(x)) ? 1 : 0; }
static int g_finite(gdouble x) { return isfinite(mg_gd(x)) ? 1 : 0; }
static int g_finitef(gfloat x) { return isfinite(mg_gf(x)) ? 1 : 0; }
static int g_finitel(gldouble x) { return isfinite(mg_gld(x)) ? 1 : 0; }
static int g_isnormal(gdouble x) { return isnormal(mg_gd(x)) ? 1 : 0; }
static int g_isnormalf(gfloat x) { return isnormal(mg_gf(x)) ? 1 : 0; }
static int g_isnormall(gldouble x) { return isnormal(mg_gld(x)) ? 1 : 0; }
static int g_signbit(gdouble x) { return signbit(mg_gd(x)) ? 1 : 0; }
static int g_signbitf(gfloat x) { return signbit(mg_gf(x)) ? 1 : 0; }
static int g_signbitl(gldouble x) { return signbit(mg_gld(x)) ? 1 : 0; }

/* bionic's FP_* values: FP_INFINITE 1, FP_NAN 2, FP_NORMAL 4, FP_SUBNORMAL 8, FP_ZERO 16. */
static int fp_class(double v)
{
    if (isnan(v)) return 2;
    if (isinf(v)) return 1;
    if (v == 0) return 16;
    return isnormal(v) ? 4 : 8;
}
static int g_fpclassifyd(gdouble x) { return fp_class(mg_gd(x)); }
static int g_fpclassifyf(gfloat x)
{
    float v = mg_gf(x);
    if (isnan(v)) return 2;
    if (isinf(v)) return 1;
    if (v == 0) return 16;
    return isnormal(v) ? 4 : 8;
}
static int g_fpclassifyl(gldouble x) { return fp_class(mg_gld(x)); }

/* <fenv.h>: the rounding mode is the host thread's own, and these leave it alone. */
static int g_fegetround(void) { return 0; }
static int g_fesetround(int mode) { return mode == 0 ? 0 : -1; }
static int g_fenv_nop(void *p) { (void)p; return 0; }
static int g_fenv_nop_int(int e) { (void)e; return 0; }

/*
 * Bessel functions of the first kind, of orders 0 and 1: their power series up to 12, and Hankel's asymptotic expansion
 * beyond, where the series' terms cancel too much. Taken to the term where the expansion starts to grow, it is good to
 * about 1e-11 at 12 and better further out. Zalo's call library (libzrtc.so) imports j0.
 */
static double bessel_series(int n, double x)
{
    double q = -x * x / 4, term = n ? x / 2 : 1, sum = term;
    int k;
    for (k = 1; k < 300; k++) {
        term *= q / ((double)k * (k + n));
        sum += term;
        if (fabs(term) <= 1e-17 * fabs(sum)) break;
    }
    return sum;
}

static double bessel_asymptotic(int n, double x)
{
    const double pi = 3.14159265358979323846;
    double mu = 4.0 * n * n, p = 1, q = 0, term = 1, w = x - (n * 0.5 + 0.25) * pi;
    int k;
    for (k = 1; k < 60; k++) {
        double next = term * (mu - (2.0 * k - 1) * (2.0 * k - 1)) / (k * 8.0 * x);
        if (fabs(next) >= fabs(term)) break;
        term = next;
        /* P takes the even terms, Q the odd, each with alternating signs. */
        switch (k & 3) {
        case 1: q += term; break;
        case 2: p -= term; break;
        case 3: q -= term; break;
        default: p += term; break;
        }
    }
    return sqrt(2 / (pi * x)) * (p * cos(w) - q * sin(w));
}

static double bessel_j0(double x)
{
    x = fabs(x);
    return x < 12 ? bessel_series(0, x) : bessel_asymptotic(0, x);
}
static double bessel_j1(double x)
{
    double a = fabs(x), v = a < 12 ? bessel_series(1, a) : bessel_asymptotic(1, a);
    return x < 0 ? -v : v;
}
/* (As the guest passes them: on 32-bit ARM these took a double where the guest gives its bits, and answered garbage.) */
static gdouble g_j0(gdouble x) { return mg_gdb(bessel_j0(mg_gd(x))); }
static gdouble g_j1(gdouble x) { return mg_gdb(bessel_j1(mg_gd(x))); }
static gfloat g_j0f(gfloat x) { return mg_gfb((float)bessel_j0(mg_gf(x))); }
static gfloat g_j1f(gfloat x) { return mg_gfb((float)bessel_j1(mg_gf(x))); }

/*
 * And of other orders, and of the second kind. J of order n is (1/pi) times the integral over 0 to pi of cos(n t - x sin t), whose trapezoidal sum converges
 * geometrically once it has more points than x + n; Y of orders 0 and 1 its series up to 12 and Hankel's expansion beyond, the others by the recurrence, which is
 * stable upwards.
 */
static double bessel_jn(int n, double x)
{
    const double pi = 3.14159265358979323846;
    double sum = 0;
    int k, points, sign = 1;
    if (n < 0) {
        n = -n;
        if (n & 1) sign = -sign;
    }
    if (x < 0) {
        x = -x;
        if (n & 1) sign = -sign;
    }
    if (isinf(x)) return 0;
    if (n == 0) return sign * bessel_j0(x);
    if (n == 1) return sign * bessel_j1(x);
    if (x > 1e5) {                                 /* (far out, up from the first two: stable while n < x) */
        double a = bessel_j0(x), b = bessel_j1(x);
        for (k = 1; k < n; k++) {
            const double c = 2.0 * k / x * b - a;
            a = b;
            b = c;
        }
        return sign * b;
    }
    points = (int)x + n + 60;
    for (k = 0; k <= points; k++) {
        const double t = pi * k / points, v = cos(n * t - x * sin(t));
        sum += k == 0 || k == points ? v / 2 : v;
    }
    return sign * sum / points;
}
static double bessel_y01(int n, double x)
{
    const double pi = 3.14159265358979323846, euler = 0.57721566490153286061;
    double q, term, sum, h = 0;
    int k;
    if (isnan(x) || x < 0) return x < 0 ? NAN : x;
    if (x == 0) return -INFINITY;
    if (isinf(x)) return 0;
    if (x >= 12) {
        /* sqrt(2 / (pi x)) (P sin w + Q cos w): J's expansion with w a quarter turn less. */
        double mu = 4.0 * n * n, p = 1, r = 0, t = 1, w = x - (n * 0.5 + 0.25) * pi;
        for (k = 1; k < 60; k++) {
            const double next = t * (mu - (2.0 * k - 1) * (2.0 * k - 1)) / (k * 8.0 * x);
            if (fabs(next) >= fabs(t)) break;
            t = next;
            switch (k & 3) {
            case 1: r += t; break;
            case 2: p -= t; break;
            case 3: r -= t; break;
            default: p += t; break;
            }
        }
        return sqrt(2 / (pi * x)) * (p * sin(w) + r * cos(w));
    }
    q = x * x / 4;
    term = n ? x / 2 : 1;
    sum = n ? term : 0;                            /* (order 1: h(k) + h(k+1), which is 1 for k = 0) */
    for (k = 1; k < 300; k++) {
        double add;
        term *= -q / ((double)k * (k + n));
        h += 1.0 / k;
        add = term * (n ? 2 * h + 1.0 / (k + 1) : h);
        sum += add;
        if (fabs(add) <= 1e-17 * fabs(sum)) break;
    }
    if (!n) return 2 / pi * ((log(x / 2) + euler) * bessel_j0(x) - sum);
    return 2 / pi * (log(x / 2) + euler) * bessel_j1(x) - 2 / (pi * x) - sum / pi;
}
static double bessel_yn(int n, double x)
{
    double a, b;
    int k, sign = 1;
    if (n < 0) {
        n = -n;
        if (n & 1) sign = -1;
    }
    if (n == 0) return bessel_y01(0, x);
    a = bessel_y01(0, x);
    b = bessel_y01(1, x);
    for (k = 1; k < n && !isinf(b); k++) {
        const double c = 2.0 * k / x * b - a;
        a = b;
        b = c;
    }
    return sign * b;
}
static gdouble g_jn(int n, gdouble x) { return mg_gdb(bessel_jn(n, mg_gd(x))); }
static gfloat g_jnf(int n, gfloat x) { return mg_gfb((float)bessel_jn(n, mg_gf(x))); }
static gdouble g_y0(gdouble x) { return mg_gdb(bessel_y01(0, mg_gd(x))); }
static gdouble g_y1(gdouble x) { return mg_gdb(bessel_y01(1, mg_gd(x))); }
static gfloat g_y0f(gfloat x) { return mg_gfb((float)bessel_y01(0, mg_gf(x))); }
static gfloat g_y1f(gfloat x) { return mg_gfb((float)bessel_y01(1, mg_gf(x))); }
static gdouble g_yn(int n, gdouble x) { return mg_gdb(bessel_yn(n, mg_gd(x))); }
static gfloat g_ynf(int n, gfloat x) { return mg_gfb((float)bessel_yn(n, mg_gf(x))); }

L1(sinh) L1(cosh) L1(tanh) L1(asinh) L1(acosh) L1(atanh) L1(exp2) L1(logb) L2(fdim)
static i32 g_signgam;                              /* lgamma's and gamma's sign, for who asks for it (only <math.h>'s oldest users) */
static gldouble g_lgammal_r(gldouble x, int *sign) { return mg_gldb(mg_gd(g_lgamma_r(mg_gdb(mg_gld(x)), sign))); }
static gldouble g_nanl(const char *tag) { return mg_gldb(nan(tag)); }
static gldouble g_nexttowardl(gldouble x, gldouble y) { return mg_gldb(nextafter(mg_gld(x), mg_gld(y))); }
static gldouble g_remquol(gldouble x, gldouble y, int *q) { return mg_gldb(remquo(mg_gld(x), mg_gld(y), q)); }
static gldouble g_scalblnl(gldouble x, glong n) { return mg_gldb(scalbln(mg_gld(x), (long)n)); }
static gldouble g_significandl(gldouble x) { int e; return mg_gldb(frexp(mg_gld(x), &e) * 2.0); }
static gfloat g_significandf(gfloat x) { int e; return mg_gfb(frexpf(mg_gf(x), &e) * 2.0f); }
static void g_sincosl(gldouble x, gldouble *s, gldouble *c) { *s = mg_gldb(sin(mg_gld(x))); *c = mg_gldb(cos(mg_gld(x))); }
static int g_ilogbl(gldouble x) { return ilogb_of(mg_gld(x)); }
static double scalb_by(double x, double n)
{
    if (isnan(x) || isnan(n)) return x * n;
    if (isinf(n)) return n > 0 ? x * n : x / -n;
    if (n != floor(n)) return NAN;
    return ldexp(x, n > 65000 ? 65000 : n < -65000 ? -65000 : (int)n);
}
static gdouble g_scalb(gdouble x, gdouble n) { return mg_gdb(scalb_by(mg_gd(x), mg_gd(n))); }
static gfloat g_scalbf(gfloat x, gfloat n) { return mg_gfb((float)scalb_by(mg_gf(x), mg_gf(n))); }
/* The exceptions are not to be made traps, and none is one. */
static int g_feenableexcept(int e) { (void)e; return -1; }
static int g_no_excepts(int e) { (void)e; return 0; }
/* (fexcept_t is 16 bits wide on the two x86s, 32 on the ARMs.) */
#if MG_ARCH_X86 || MG_ARCH_X86_64
typedef u16 g_fexcept;
#else
typedef u32 g_fexcept;
#endif
static int g_except_flag(g_fexcept *flag, int e) { (void)e; if (flag) *flag = 0; return 0; }
static int g_set_except_flag(const void *flag, int e) { (void)flag; (void)e; return 0; }
static const u32 g_fe_dfl_env[4] = { 0 };

/*
 * <complex.h>. A complex number is passed as the structure of its two parts: a float's bits each on 32-bit ARM, returned in memory as one of more than four
 * bytes is there; floats on the others. On 32-bit x86 one of floats comes back in edx and eax, as no structure does there: as the 64-bit number of its two parts'
 * bits. Computed in double.
 */
typedef struct cplx { double re, im; } cplx;
typedef struct gcplx { gdouble re, im; } gcplx;
typedef struct gcplxf { gfloat re, im; } gcplxf;
#if MG_ARCH_X86
typedef u64 gcplxf_back;
#else
typedef gcplxf gcplxf_back;
#endif
typedef struct gcplxl { gldouble re, im; } gcplxl;
static cplx cx(double re, double im) { cplx z; z.re = re; z.im = im; return z; }
static cplx c_add(cplx a, cplx b) { return cx(a.re + b.re, a.im + b.im); }
static cplx c_mul(cplx a, cplx b) { return cx(a.re * b.re - a.im * b.im, a.re * b.im + a.im * b.re); }
static cplx c_exp(cplx z)
{
    const double r = exp(z.re);
    return z.im == 0 ? cx(r, z.im) : cx(r * cos(z.im), r * sin(z.im));
}
static cplx c_log(cplx z) { return cx(log(hypot(z.re, z.im)), atan2(z.im, z.re)); }
static cplx c_sqrt(cplx z)
{
    double t;
    if (z.re == 0 && z.im == 0) return cx(0, z.im);
    if (isinf(z.im)) return cx(INFINITY, z.im);
    t = sqrt((fabs(z.re) + hypot(z.re, z.im)) / 2);
    return z.re >= 0 ? cx(t, z.im / (2 * t)) : cx(fabs(z.im) / (2 * t), copysign(t, z.im));
}
static cplx c_sinh(cplx z) { return z.im == 0 ? cx(sinh(z.re), z.im) : cx(sinh(z.re) * cos(z.im), cosh(z.re) * sin(z.im)); }
static cplx c_cosh(cplx z) { return z.im == 0 ? cx(cosh(z.re), z.re * z.im) : cx(cosh(z.re) * cos(z.im), sinh(z.re) * sin(z.im)); }
static cplx c_tanh(cplx z)
{
    double d;
    if (fabs(z.re) > 22) return cx(copysign(1, z.re), 4 * sin(z.im) * cos(z.im) * exp(-2 * fabs(z.re)));
    d = sinh(z.re) * sinh(z.re) + cos(z.im) * cos(z.im);
    return cx(sinh(z.re) * cosh(z.re) / d, sin(z.im) * cos(z.im) / d);
}
/* (f(z) = -i g(iz), for the sine's kin.) */
static cplx c_by_i(cplx (*g)(cplx), cplx z) { const cplx w = g(cx(-z.im, z.re)); return cx(w.im, -w.re); }
static cplx c_sin(cplx z) { return c_by_i(c_sinh, z); }
static cplx c_cos(cplx z) { return c_cosh(cx(-z.im, z.re)); }
static cplx c_tan(cplx z) { return c_by_i(c_tanh, z); }
static cplx c_asinh(cplx z)
{
    cplx w;
    const bool minus = z.re < 0 || (z.re == 0 && signbit(z.re));      /* (an odd function, taken where nothing cancels) */
    if (minus) z = cx(-z.re, -z.im);
    w = c_log(c_add(z, c_sqrt(c_add(c_mul(z, z), cx(1, 0)))));
    return minus ? cx(-w.re, -w.im) : w;
}
static cplx c_acosh(cplx z)
{
    const cplx w = c_log(c_add(c_sqrt(cx((z.re + 1) / 2, z.im / 2)), c_sqrt(cx((z.re - 1) / 2, z.im / 2))));
    return cx(2 * w.re, 2 * w.im);
}
static cplx c_atanh(cplx z)
{
    /* The real part a quarter of log(|1 + z|^2 / |1 - z|^2), the imaginary half the angle between the two. */
    const double a = 1 - z.re, b = 1 + z.re, y2 = z.im * z.im;
    return cx(log1p(4 * z.re / (a * a + y2)) / 4, atan2(2 * z.im, a * b - y2) / 2);
}
static cplx c_asin(cplx z) { return c_by_i(c_asinh, z); }
static cplx c_acos(cplx z) { const cplx w = c_asin(z); return cx(1.57079632679489661923 - w.re, -w.im); }
static cplx c_atan(cplx z) { return c_by_i(c_atanh, z); }
static cplx c_proj(cplx z) { return isinf(z.re) || isinf(z.im) ? cx(INFINITY, copysign(0, z.im)) : z; }
static cplx c_conj(cplx z) { return cx(z.re, -z.im); }
static cplx c_pow(cplx a, cplx b)
{
    if (a.re == 0 && a.im == 0) return b.re == 0 && b.im == 0 ? cx(1, 0) : cx(0, 0);
    return c_exp(c_mul(b, c_log(a)));
}
static cplx of_g(gcplx z) { return cx(mg_gd(z.re), mg_gd(z.im)); }
static cplx of_gf(gcplxf z) { return cx(mg_gf(z.re), mg_gf(z.im)); }
static cplx of_gl(gcplxl z) { return cx(mg_gld(z.re), mg_gld(z.im)); }
static gcplx to_g(cplx z) { gcplx r; r.re = mg_gdb(z.re); r.im = mg_gdb(z.im); return r; }
static gcplxf_back to_gf(cplx z)
{
    gcplxf r;
    gcplxf_back b;
    r.re = mg_gfb((float)z.re);
    r.im = mg_gfb((float)z.im);
    memcpy(&b, &r, sizeof(b));
    return b;
}
static gcplxl to_gl(cplx z) { gcplxl r; r.re = mg_gldb(z.re); r.im = mg_gldb(z.im); return r; }
#define C1(name, fn) \
    static gcplx g_##name(gcplx z) { return to_g(fn(of_g(z))); } \
    static gcplxf_back g_##name##f(gcplxf z) { return to_gf(fn(of_gf(z))); } \
    static gcplxl g_##name##l(gcplxl z) { return to_gl(fn(of_gl(z))); }
C1(cexp, c_exp) C1(clog, c_log) C1(csqrt, c_sqrt) C1(csin, c_sin) C1(ccos, c_cos) C1(ctan, c_tan) C1(csinh, c_sinh) C1(ccosh, c_cosh) C1(ctanh, c_tanh)
C1(casin, c_asin) C1(cacos, c_acos) C1(catan, c_atan) C1(casinh, c_asinh) C1(cacosh, c_acosh) C1(catanh, c_atanh) C1(cproj, c_proj) C1(conj, c_conj)
static gcplx g_cpow(gcplx a, gcplx b) { return to_g(c_pow(of_g(a), of_g(b))); }
static gcplxf_back g_cpowf(gcplxf a, gcplxf b) { return to_gf(c_pow(of_gf(a), of_gf(b))); }
static gcplxl g_cpowl(gcplxl a, gcplxl b) { return to_gl(c_pow(of_gl(a), of_gl(b))); }
/* (Those that answer a real number.) */
#define CR(name, expr) \
    static gdouble g_##name(gcplx g) { const cplx z = of_g(g); return mg_gdb(expr); } \
    static gfloat g_##name##f(gcplxf g) { const cplx z = of_gf(g); return mg_gfb((float)(expr)); } \
    static gldouble g_##name##l(gcplxl g) { const cplx z = of_gl(g); return mg_gldb(expr); }
CR(cabs, hypot(z.re, z.im)) CR(carg, atan2(z.im, z.re)) CR(creal, z.re) CR(cimag, z.im)
#define DC(n) MG_WRAP(#n, g_##n), MG_WRAP(#n "f", g_##n##f), MG_WRAP(#n "l", g_##n##l)

#define DM(n) MG_WRAP(#n, g_##n)

const mg_sym mg_tab_math[] = {
    DM(sin), DM(cos), DM(tan), DM(asin), DM(acos), DM(atan), DM(sinh), DM(cosh), DM(tanh), DM(asinh), DM(acosh), DM(atanh),
    DM(exp), DM(exp2), DM(expm1), DM(log), DM(log2), DM(log10), DM(log1p), DM(sqrt), DM(cbrt), DM(fabs), DM(floor), DM(ceil),
    DM(round), DM(trunc), DM(rint), DM(nearbyint), DM(erf), DM(erfc), DM(tgamma), DM(lgamma), DM(logb),
    DM(atan2), DM(pow), DM(hypot), DM(fmod), DM(remainder), DM(fmin), DM(fmax), DM(fdim), DM(copysign), DM(nextafter),
    DM(sinf), DM(cosf), DM(tanf), DM(asinf), DM(acosf), DM(atanf), DM(sinhf), DM(coshf), DM(tanhf), DM(asinhf), DM(acoshf), DM(atanhf),
    DM(expf), DM(exp2f), DM(expm1f), DM(logf), DM(log2f), DM(log10f), DM(log1pf), DM(sqrtf), DM(cbrtf), DM(fabsf), DM(floorf), DM(ceilf),
    DM(roundf), DM(truncf), DM(rintf), DM(nearbyintf), DM(erff), DM(erfcf), DM(tgammaf), DM(lgammaf), DM(logbf),
    DM(atan2f), DM(powf), DM(hypotf), DM(fmodf), DM(remainderf), DM(fminf), DM(fmaxf), DM(fdimf), DM(copysignf), DM(nextafterf),
    DM(exp10), DM(exp10f), DM(fma), DM(fmaf), DM(ldexp), DM(ldexpf), DM(scalbln), DM(scalblnf), DM(frexp), DM(frexpf),
    DM(modf), DM(modff), DM(remquo), DM(remquof), DM(nan), DM(nanf), DM(lround), DM(lroundf), DM(llround), DM(llroundf),
    DM(lrint), DM(lrintf), DM(llrint), DM(llrintf), DM(ilogb), DM(ilogbf), DM(sincos), DM(sincosf), DM(lgamma_r), DM(lgammaf_r),
    DM(significand), DM(finite), DM(finitef), DM(j0), DM(j1), DM(j0f), DM(j1f), DM(nexttoward), DM(nexttowardf),
    MG_WRAP("scalbn", g_ldexp), MG_WRAP("scalbnf", g_ldexpf), MG_WRAP("drem", g_remainder), MG_WRAP("dremf", g_remainderf),
    MG_WRAP("gamma", g_lgamma), MG_WRAP("gammaf", g_lgammaf), MG_WRAP("pow10", g_exp10), MG_WRAP("pow10f", g_exp10f),
    /* long double (gldouble): a double on 32-bit ARM and x86, a quad on the 64-bit ABIs; computed in double. */
    DM(sinl), DM(cosl), DM(tanl), DM(asinl), DM(acosl), DM(atanl), DM(atan2l), DM(expl), DM(logl), DM(log10l), DM(log2l),
    DM(powl), DM(sqrtl), DM(cbrtl), DM(fabsl), DM(floorl), DM(ceill), DM(roundl), DM(truncl), DM(rintl), DM(nearbyintl),
    DM(fmodl), DM(hypotl), DM(ldexpl), MG_WRAP("scalbnl", g_ldexpl), DM(frexpl), DM(modfl), DM(fminl), DM(fmaxl), DM(copysignl),
    DM(lroundl), DM(llroundl), DM(lrintl), DM(llrintl), DM(fmal), DM(nextafterl), DM(remainderl), DM(expm1l), DM(log1pl),
    DM(erfl), DM(erfcl), DM(tgammal), DM(lgammal),
    MG_WRAP("isnan", g_isnan), MG_WRAP("__isnan", g_isnan), MG_WRAP("isnanf", g_isnanf), MG_WRAP("__isnanf", g_isnanf),
    MG_WRAP("__isnanl", g_isnanl), MG_WRAP("isinf", g_isinf), MG_WRAP("__isinf", g_isinf), MG_WRAP("__isinff", g_isinff),
    MG_WRAP("isinff", g_isinff), MG_WRAP("__isinfl", g_isinfl), MG_WRAP("__isfinite", g_finite), MG_WRAP("__isfinitef", g_finitef),
    MG_WRAP("__isfinitel", g_finitel), MG_WRAP("__isnormal", g_isnormal), MG_WRAP("__isnormalf", g_isnormalf),
    MG_WRAP("__isnormall", g_isnormall), MG_WRAP("__signbit", g_signbit), MG_WRAP("__signbitf", g_signbitf),
    MG_WRAP("__signbitl", g_signbitl), MG_WRAP("__fpclassifyd", g_fpclassifyd), MG_WRAP("__fpclassify", g_fpclassifyd),
    MG_WRAP("__fpclassifyf", g_fpclassifyf), MG_WRAP("__fpclassifyl", g_fpclassifyl),
    MG_WRAP("fegetround", g_fegetround), MG_WRAP("fesetround", g_fesetround), MG_WRAP("fegetenv", g_fenv_nop),
    MG_WRAP("fesetenv", g_fenv_nop), MG_WRAP("feholdexcept", g_fenv_nop), MG_WRAP("feupdateenv", g_fenv_nop),
    MG_WRAP("feclearexcept", g_fenv_nop_int), MG_WRAP("feraiseexcept", g_fenv_nop_int), MG_WRAP("fetestexcept", g_fenv_nop_int),
    MG_WRAP("feenableexcept", g_feenableexcept), MG_WRAP("fedisableexcept", g_no_excepts), MG_WRAP("fegetexcept", g_no_excepts), MG_WRAP("fegetexceptflag", g_except_flag),
    MG_WRAP("fesetexceptflag", g_set_except_flag), MG_DATA("__fe_dfl_env", g_fe_dfl_env),
    MG_WRAP("isfinite", g_finite), MG_WRAP("isfinitef", g_finitef), MG_WRAP("isfinitel", g_finitel), MG_WRAP("isnormal", g_isnormal), MG_WRAP("isnormalf", g_isnormalf),
    MG_WRAP("isnormall", g_isnormall), MG_WRAP("isinfl", g_isinfl), MG_WRAP("isnanl", g_isnanl),
    DM(jn), DM(jnf), DM(y0), DM(y0f), DM(y1), DM(y1f), DM(yn), DM(ynf), MG_WRAP("gamma_r", g_lgamma_r), MG_WRAP("gammaf_r", g_lgammaf_r), MG_DATA("signgam", &g_signgam),
    DM(scalb), DM(scalbf), DM(significandf), DM(significandl), DM(sinhl), DM(coshl), DM(tanhl), DM(asinhl), DM(acoshl), DM(atanhl), DM(exp2l), DM(logbl), DM(fdiml), DM(ilogbl),
    DM(lgammal_r), DM(nanl), DM(nexttowardl), DM(remquol), DM(scalblnl), DM(sincosl),
    DC(cexp), DC(clog), DC(csqrt), DC(csin), DC(ccos), DC(ctan), DC(csinh), DC(ccosh), DC(ctanh), DC(casin), DC(cacos), DC(catan), DC(casinh), DC(cacosh), DC(catanh), DC(cproj), DC(conj),
    DC(cpow), DC(cabs), DC(carg), DC(creal), DC(cimag),
    MG_END
};

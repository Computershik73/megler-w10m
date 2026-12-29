/*
 * vsnprintf as bionic answers it, for Android's code (mg_guest_vsnprintf, mg_bionic.h).
 *
 * It was the host's own at first. Windows' knows no argument by its number: "%2$s %1$s", which translated texts are full of, came out as
 * "$s $s"; nor %m, nor the flag '; a pointer has no 0x there and is padded with zeros, and a wide character is 16 bits where Android's is
 * 32. (And it takes half as long again for a number with a fraction as this does.) glibc's differs on a null pointer alone. BlackBerry 10's
 * would not do at all (probe/printfprobe.c): a NULL string is a crash there, where Android prints "(null)" -- ART names the
 * file of a stack trace's line so where the app's code has none, and the WebView's start ended on it --, a pointer has no 0x, %m is
 * not known, %a is another form of the same number, and a decimal half is rounded up, not to even, from digits that are wrong after
 * the seventeenth. So here all of it is done: every conversion of bionic's (its vfprintf is OpenBSD's), the arguments' order asked for
 * by number too (%2$s), numbers with every digit exact.
 */
#include "mg_bionic.h"

#include <stdarg.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>

typedef struct text {
    char *out;
    size_t cap, n;              /* the room, and what the whole would take */
} text;

static void put(text *t, const char *s, size_t n)
{
    if (t->n < t->cap) memcpy(t->out + t->n, s, n < t->cap - t->n ? n : t->cap - t->n);
    t->n += n;
}

static void fill(text *t, char c, long n)
{
    if (n <= 0) return;
    if (t->n < t->cap) memset(t->out + t->n, c, (size_t)n < t->cap - t->n ? (size_t)n : t->cap - t->n);
    t->n += (size_t)n;
}

enum { LEFT = 1, PLUS = 2, SPACE = 4, ALT = 8, ZERO = 16 };
enum { A_NONE, A_INT, A_LONG, A_LLONG, A_SIZE, A_DIFF, A_DOUBLE, A_LDOUBLE, A_POINTER };
enum { ARGS = 64 };

typedef union arg {
    long long i;
    double d;
    void *p;
} arg;

/* One conversion as the format has it: which arguments are its width, its precision (-1: none) and its value. */
typedef struct spec {
    int flags, width, prec, width_arg, prec_arg, value_arg, type;
    char len, conv;             /* 'H' hh, 'h', 'l', 'q' ll and L, 'j', 'z', 't', 0 */
} spec;

static int number(const char **p)
{
    long n = 0;
    while (**p >= '0' && **p <= '9') {
        n = n * 10 + (*(*p)++ - '0');
        if (n > 0x7FFFFFFF / 16) n = 0x7FFFFFFF / 16;
    }
    return (int)n;
}

/* An argument's number: the one named ("3$"), or the next. */
static int star(const char **p, int *next)
{
    const char *q = *p;
    if (*q >= '1' && *q <= '9') {
        const int n = number(&q);
        if (*q == '$') {
            *p = q + 1;
            return n - 1;
        }
    }
    return (*next)++;
}

/* The conversion that begins past a '%': false at the format's end. */
static bool parse(const char **at, spec *s, int *next)
{
    const char *p = *at, *q;
    int named = -1;
    memset(s, 0, sizeof(*s));
    s->prec = s->width_arg = s->prec_arg = s->value_arg = -1;
    if (*p >= '1' && *p <= '9') {
        q = p;
        named = number(&q) - 1;
        if (*q == '$') p = q + 1;
        else named = -1;
    }
    for (;; p++) {
        if (*p == '-') s->flags |= LEFT;
        else if (*p == '+') s->flags |= PLUS;
        else if (*p == ' ') s->flags |= SPACE;
        else if (*p == '#') s->flags |= ALT;
        else if (*p == '0') s->flags |= ZERO;
        else if (*p != '\'') break;
    }
    if (*p == '*') {
        p++;
        s->width_arg = star(&p, next);
    } else {
        s->width = number(&p);
    }
    if (*p == '.') {
        p++;
        if (*p == '*') {
            p++;
            s->prec_arg = star(&p, next);
        } else {
            s->prec = number(&p);
        }
    }
    for (;; p++) {
        if (*p == 'h') s->len = s->len == 'h' ? 'H' : 'h';
        else if (*p == 'l') s->len = s->len == 'l' ? 'q' : 'l';
        else if (*p == 'q' || *p == 'L') s->len = 'q';
        else if (*p == 'j' || *p == 'z' || *p == 't') s->len = *p;
        else break;
    }
    s->conv = *p;
    if (!*p) return false;
    *at = p + 1;
    switch (s->conv) {
    case 'D': case 'U': case 'O':
        s->conv = (char)(s->conv + ('a' - 'A'));
        s->len = 'l';
        /* fall through */
    case 'd': case 'i': case 'u': case 'o': case 'x': case 'X':
        s->type = s->len == 'q' || s->len == 'j' ? A_LLONG : s->len == 'l' ? A_LONG : s->len == 'z' ? A_SIZE : s->len == 't' ? A_DIFF : A_INT;
        break;
    case 'C': s->len = 'l'; s->conv = 'c'; s->type = A_INT; break;
    case 'c': s->type = A_INT; break;
    case 'S': s->len = 'l'; s->conv = 's'; s->type = A_POINTER; break;
    case 's': case 'p': case 'n': s->type = A_POINTER; break;
    case 'a': case 'A': case 'e': case 'E': case 'f': case 'F': case 'g': case 'G': s->type = s->len == 'q' ? A_LDOUBLE : A_DOUBLE; break;
    default: break;             /* ('%', 'm', and what is none, printed as it is) */
    }
    if (s->type != A_NONE) s->value_arg = named >= 0 ? named : (*next)++;
    return true;
}

/* ------------------------------------------------------------------ the pieces: before, sign, zeros, body, after */

static void framed(text *t, const spec *s, char before, const char *prefix, size_t nprefix, long zeros, const char *body, size_t n)
{
    const long room = (long)s->width - (long)(nprefix + n) - zeros;
    if (!(s->flags & LEFT)) fill(t, before, room);
    put(t, prefix, nprefix);
    fill(t, '0', zeros);
    put(t, body, n);
    if (s->flags & LEFT) fill(t, ' ', room);
}

/* (The flag 0 before a text or a character: "%02s" of a digit is two, zero first, as BSD's and Android's; glibc has a space.) */
#define BEFORE_TEXT(s) ((s)->flags & ZERO ? '0' : ' ')

static void integer(text *t, const spec *s, unsigned long long v, bool negative)
{
    static const char low[] = "0123456789abcdef", up[] = "0123456789ABCDEF";
    const char *const digits = s->conv == 'X' ? up : low;
    const unsigned base = s->conv == 'o' ? 8 : s->conv == 'x' || s->conv == 'X' || s->conv == 'p' ? 16 : 10;
    char b[24], prefix[3];
    size_t at = sizeof(b), nprefix = 0, n;
    long zeros;
    const bool none = !v;
    if (negative) prefix[nprefix++] = '-';
    else if (s->conv == 'd' || s->conv == 'i') {
        if (s->flags & PLUS) prefix[nprefix++] = '+';
        else if (s->flags & SPACE) prefix[nprefix++] = ' ';
    }
    if (s->conv == 'p' || (base == 16 && (s->flags & ALT) && !none)) {
        prefix[nprefix++] = '0';
        prefix[nprefix++] = s->conv == 'X' ? 'X' : 'x';
    }
    for (; v; v /= base) b[--at] = digits[v % base];
    n = sizeof(b) - at;
    zeros = s->prec >= 0 ? s->prec - (long)n : n ? 0 : 1;
    if (base == 8 && (s->flags & ALT) && zeros <= 0 && (!n || b[at] != '0')) zeros = 1;
    if (zeros < 0) zeros = 0;
    if (s->prec < 0 && (s->flags & (ZERO | LEFT)) == ZERO && s->width > (long)(nprefix + n) + zeros) zeros = s->width - (long)(nprefix + n);
    framed(t, s, ' ', prefix, nprefix, zeros, b + at, n);
}

static size_t utf8(u32 c, char *b)
{
    if (c < 0x80) { b[0] = (char)c; return 1; }
    if (c < 0x800) { b[0] = (char)(0xC0 | c >> 6); b[1] = (char)(0x80 | (c & 63)); return 2; }
    if (c < 0x10000) { b[0] = (char)(0xE0 | c >> 12); b[1] = (char)(0x80 | (c >> 6 & 63)); b[2] = (char)(0x80 | (c & 63)); return 3; }
    b[0] = (char)(0xF0 | (c >> 18 & 7));
    b[1] = (char)(0x80 | (c >> 12 & 63));
    b[2] = (char)(0x80 | (c >> 6 & 63));
    b[3] = (char)(0x80 | (c & 63));
    return 4;
}

static void string(text *t, const spec *s, const char *v)
{
    size_t n = 0;
    if (!v) v = "(null)";
    if (s->prec >= 0) while (n < (size_t)s->prec && v[n]) n++;
    else n = strlen(v);
    framed(t, s, BEFORE_TEXT(s), "", 0, 0, v, n);
}

/* (Android's wide characters are 32 bits, whatever the host's are.) */
static void wide(text *t, const spec *s, const u32 *v)
{
    size_t n = 0, i, k;
    char b[4];
    long room;
    if (!v) {
        string(t, s, NULL);
        return;
    }
    for (i = 0; v[i]; i++, n += k) {
        k = utf8(v[i], b);
        if (s->prec >= 0 && n + k > (size_t)s->prec) break;
    }
    room = (long)s->width - (long)n;
    if (!(s->flags & LEFT)) fill(t, BEFORE_TEXT(s), room);
    for (k = 0; k < i; k++) put(t, b, utf8(v[k], b));
    if (s->flags & LEFT) fill(t, ' ', room);
}

/* ------------------------------------------------------------------ floating point */

enum { LIMBS = 170, UNITS = 37, DIGITS = LIMBS * 9 };

/*
 * Every decimal digit of m * 2^e, the first not 0: how many, and the power of ten the first stands for. The number is kept in limbs of
 * nine digits, limb UNITS the last of the whole part's, and doubled or halved a few powers of two at a time.
 */
static int all_digits(u64 m, int e, char *digits, int *ten)
{
    u32 b[LIMBS];
    int a = UNITS - 2, z = UNITS + 1, i, k, n = 0;
    if (!m) {
        digits[0] = '0';
        *ten = 0;
        return 1;
    }
    while (e < 0 && !(m & 1)) {
        m >>= 1;
        e++;
    }
    b[UNITS] = (u32)(m % 1000000000u);
    b[UNITS - 1] = (u32)(m / 1000000000u % 1000000000u);
    b[UNITS - 2] = (u32)(m / 1000000000u / 1000000000u);
    while (e > 0) {
        const int by = e < 29 ? e : 29;
        u32 carry = 0;
        for (i = z - 1; i >= a; i--) {
            const u64 x = ((u64)b[i] << by) + carry;
            b[i] = (u32)(x % 1000000000u);
            carry = (u32)(x / 1000000000u);
        }
        if (carry) b[--a] = carry;
        e -= by;
    }
    while (e < 0) {
        const int by = -e < 9 ? -e : 9;
        u32 carry = 0;
        for (i = a; i < z; i++) {
            const u32 low = b[i] & ((1u << by) - 1);
            b[i] = (b[i] >> by) + carry;
            carry = (1000000000u >> by) * low;
        }
        if (carry) b[z++] = carry;
        if (!b[a]) a++;
        e += by;
    }
    while (!b[a]) a++;
    for (i = a; i < z; i++) {
        u32 x = b[i];
        char nine[9];
        for (k = 8; k >= 0; k--, x /= 10) nine[k] = (char)('0' + x % 10);
        k = 0;
        if (i == a) {
            while (nine[k] == '0') k++;
            *ten = (UNITS - a) * 9 + 8 - k;
        }
        memcpy(digits + n, nine + k, (size_t)(9 - k));
        n += 9 - k;
    }
    return n;
}

/* The first `keep` of `n` digits, rounded there, a half to even; how many are left (those past them are 0). */
static int rounded(char *digits, int n, int keep, int *ten)
{
    int i;
    bool up;
    if (keep >= n) return n;
    if (keep < 0) return 0;
    up = digits[keep] > '5';
    if (digits[keep] == '5') {
        up = keep > 0 && (digits[keep - 1] & 1);
        for (i = keep + 1; i < n && !up; i++) up = digits[i] != '0';
    }
    if (!up) return keep;
    for (i = keep - 1; i >= 0 && digits[i] == '9'; i--) digits[i] = '0';
    if (i >= 0) {
        digits[i]++;
        return keep;
    }
    digits[0] = '1';            /* (99.5 is 100: a one, and zeros) */
    ++*ten;
    return keep > 0 ? keep : 1;
}

static void exponent(char *b, size_t *n, int e, int least)
{
    char d[8];
    int k = 0;
    b[(*n)++] = e < 0 ? '-' : '+';
    if (e < 0) e = -e;
    do d[k++] = (char)('0' + e % 10); while ((e /= 10) != 0);
    while (k < least) d[k++] = '0';
    while (k > 0) b[(*n)++] = d[--k];
}

static void real(text *t, const spec *s, double v)
{
    const bool caps = s->conv < 'a', alt = (s->flags & ALT) != 0;
    const char kind = (char)(s->conv | 0x20);
    char prefix[4], tail[12], digits[DIGITS];
    size_t nprefix = 0, ntail = 0, whole, len;
    int e, prec = s->prec, ten = 0, n, i;
    long pad;
    u64 bits, m;
    memcpy(&bits, &v, sizeof(bits));
    e = (int)(bits >> 52 & 0x7FF);
    m = bits & (((u64)1 << 52) - 1);
    if (bits >> 63) prefix[nprefix++] = '-';
    else if (s->flags & PLUS) prefix[nprefix++] = '+';
    else if (s->flags & SPACE) prefix[nprefix++] = ' ';
    if (e == 0x7FF) {
        framed(t, s, ' ', prefix, nprefix, 0, m ? (caps ? "NAN" : "nan") : caps ? "INF" : "inf", 3);
        return;
    }
    if (e) m |= (u64)1 << 52;
    else e = 1;
    e -= 1075;                  /* v = m * 2^e */
    if (kind == 'a') {
        /* One hexadecimal digit, 1 for all but 0, and thirteen after the point; those asked for rounded, a half to even. */
        prefix[nprefix++] = '0';
        prefix[nprefix++] = caps ? 'X' : 'x';
        if (m) while (!(m >> 52)) {
            m <<= 1;
            e--;
        }
        if (prec >= 0 && prec < 13) {
            const u64 unit = (u64)1 << (4 * (13 - prec)), rest = m & (unit - 1);
            m -= rest;
            if (rest > unit / 2 || (rest == unit / 2 && (m & unit))) m += unit;
        }
        digits[0] = (char)('0' + (m >> 52));
        for (n = 1; n < 14; n++) digits[n] = (caps ? "0123456789ABCDEF" : "0123456789abcdef")[m >> (52 - 4 * n) & 15];
        if (prec < 0) for (prec = 13; prec > 0 && digits[prec] == '0'; prec--) { }
        tail[ntail++] = caps ? 'P' : 'p';
        exponent(tail, &ntail, m ? e + 52 : 0, 1);
    } else {
        bool with_e = kind == 'e';
        if (prec < 0) prec = 6;
        n = all_digits(m, e, digits, &ten);
        if (kind == 'g') {
            if (!prec) prec = 1;
            n = rounded(digits, n, prec, &ten);
            with_e = ten < -4 || ten >= prec;
            if (!alt) {
                while (n > 1 && digits[n - 1] == '0') n--;
                prec = n;       /* (no zeros after the last digit that is not one) */
            }
            prec = with_e ? prec - 1 : prec - 1 - ten;
            if (prec < 0) prec = 0;
        } else {
            n = rounded(digits, n, with_e ? prec + 1 : ten + 1 + prec, &ten);
        }
        if (with_e) {
            tail[ntail++] = caps ? 'E' : 'e';
            exponent(tail, &ntail, m ? ten : 0, 2);
            ten = 0;
        }
    }
    /* The whole part's digits, the point, `prec` more, the exponent: digits[ten] the last of the whole part. */
    whole = ten < 0 ? 1 : (size_t)ten + 1;
    len = nprefix + whole + (prec > 0 || alt) + (size_t)prec + ntail;
    pad = (long)s->width - (long)len;
    if (!(s->flags & (LEFT | ZERO))) fill(t, ' ', pad);
    put(t, prefix, nprefix);
    if ((s->flags & (LEFT | ZERO)) == ZERO) fill(t, '0', pad);
#define DIGIT_RUN(from, count) do { \
        int f_ = (from), c_ = (count), k_; \
        if (f_ < 0) { k_ = -f_ < c_ ? -f_ : c_; fill(t, '0', k_); f_ += k_; c_ -= k_; } \
        if (c_ > 0 && f_ < n) { k_ = n - f_ < c_ ? n - f_ : c_; put(t, digits + f_, (size_t)k_); c_ -= k_; } \
        fill(t, '0', c_); \
    } while (0)
    if (ten < 0) put(t, "0", 1);
    else DIGIT_RUN(0, ten + 1);
    if (prec > 0 || alt) put(t, ".", 1);
    i = ten + 1;
    DIGIT_RUN(i, prec);
#undef DIGIT_RUN
    put(t, tail, ntail);
    if (s->flags & LEFT) fill(t, ' ', pad);
}

/* ------------------------------------------------------------------ the whole */

int mg_vsnprintf(char *out, size_t cap, const char *fmt, va_list ap)
{
    text t = { out, cap ? cap - 1 : 0, 0 };
    u8 type[ARGS] = { 0 };
    arg v[ARGS];
    const char *p;
    spec s;
    int next = 0, count = 0, i;
    const int error = *mg_errno_ptr();
#define TAKES(n, a) do { const int n_ = (n); if (n_ >= 0 && n_ < ARGS) { type[n_] = (u8)(a); if (n_ >= count) count = n_ + 1; } } while (0)
    for (p = fmt; (p = strchr(p, '%')) != NULL;) {
        p++;
        if (!parse(&p, &s, &next)) break;
        TAKES(s.width_arg, A_INT);
        TAKES(s.prec_arg, A_INT);
        TAKES(s.value_arg, s.type);
    }
#undef TAKES
    for (i = 0; i < count; i++) {
        v[i].i = 0;
        switch (type[i]) {
        case A_LONG: v[i].i = va_arg(ap, long); break;
        case A_LLONG: v[i].i = va_arg(ap, long long); break;
        case A_SIZE: v[i].i = (long long)va_arg(ap, size_t); break;
        case A_DIFF: v[i].i = va_arg(ap, ptrdiff_t); break;
        case A_DOUBLE: v[i].d = va_arg(ap, double); break;
        case A_LDOUBLE: v[i].d = mg_gld(va_arg(ap, gldouble)); break;     /* (of 16 bytes on the 64-bit ABIs) */
        case A_POINTER: v[i].p = va_arg(ap, void *); break;
        default: v[i].i = va_arg(ap, int); break;
        }
    }
    next = 0;
    for (p = fmt; *p;) {
        const char *const from = p;
        arg a;
        while (*p && *p != '%') p++;
        put(&t, from, (size_t)(p - from));
        if (!*p) break;
        p++;
        if (!parse(&p, &s, &next)) break;
        if (s.width_arg >= 0) {
            s.width = s.width_arg < ARGS ? (int)v[s.width_arg].i : 0;
            if (s.width < 0) {
                s.flags |= LEFT;
                s.width = -s.width;
            }
        }
        if (s.prec_arg >= 0) {
            s.prec = s.prec_arg < ARGS ? (int)v[s.prec_arg].i : -1;
            if (s.prec < 0) s.prec = -1;
        }
        a.i = 0;
        if (s.value_arg >= 0 && s.value_arg < ARGS) a = v[s.value_arg];
        switch (s.conv) {
        case 'd': case 'i': {
            /* (%zd: a size_t taken as what it is with a sign, -1 on 32 bits too.) */
            const long long x = s.len == 'H' ? (signed char)a.i : s.len == 'h' ? (short)a.i : s.type == A_SIZE ? (ptrdiff_t)a.i : a.i;
            integer(&t, &s, x < 0 ? 0ull - (unsigned long long)x : (unsigned long long)x, x < 0);
            break;
        }
        case 'u': case 'o': case 'x': case 'X':
            integer(&t, &s, s.len == 'H' ? (unsigned char)a.i : s.len == 'h' ? (unsigned short)a.i :
                    s.type == A_INT ? (unsigned)a.i : s.type == A_LONG ? (unsigned long)a.i : s.type == A_SIZE || s.type == A_DIFF ? (size_t)a.i : (unsigned long long)a.i, false);
            break;
        case 'p':
            s.prec = -1;
            integer(&t, &s, (unsigned long long)(uintptr_t)a.p, false);
            break;
        case 'c': {
            char b[4];
            size_t n = 1;
            if (s.len == 'l') n = utf8((u32)a.i, b);
            else b[0] = (char)a.i;
            framed(&t, &s, BEFORE_TEXT(&s), "", 0, 0, b, n);
            break;
        }
        case 's':
            if (s.len == 'l') wide(&t, &s, (const u32 *)a.p);
            else string(&t, &s, (const char *)a.p);
            break;
        case 'm':
            string(&t, &s, ((const char *(*)(int))mg_bionic_find("strerror"))(error));
            break;
        case 'a': case 'A': case 'e': case 'E': case 'f': case 'F': case 'g': case 'G':
            real(&t, &s, a.d);
            break;
        case 'n':
            if (!a.p) break;
            if (s.len == 'q' || s.len == 'j') *(long long *)a.p = (long long)t.n;
            else if (s.len == 'h') *(short *)a.p = (short)t.n;
            else if (s.len == 'H') *(signed char *)a.p = (signed char)t.n;
            else *(int *)a.p = (int)t.n;
            break;
        default:
            framed(&t, &s, BEFORE_TEXT(&s), "", 0, 0, &s.conv, 1);
            break;
        }
    }
    if (cap) out[t.n < cap - 1 ? t.n : cap - 1] = 0;
    return (int)t.n;
}

int mg_guest_snprintf(char *out, size_t cap, const char *fmt, ...)
{
    va_list ap;
    int n;
    va_start(ap, fmt);
    n = mg_guest_vsnprintf(out, cap, fmt, ap);
    va_end(ap);
    return n;
}

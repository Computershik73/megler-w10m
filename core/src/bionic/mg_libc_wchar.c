/*
 * <wchar.h> and <wctype.h>.
 *
 * Android's wchar_t is 32 bits and the multibyte encoding is always UTF-8;
 * Windows' wchar_t is 16 bits. So none of this can be the host's: every
 * function here works on u32 code points itself.
 */
#include "mg_bionic.h"

#include <stdio.h>

typedef u32 gwc;

/* ------------------------------------------------------------------ UTF-8 */

/* Decodes one character from at most n bytes: its length, 0 for an incomplete sequence, -1 for a bad one. */
static int utf8_decode(const u8 *s, size_t n, gwc *out)
{
    gwc c;
    int len, i;
    if (!n) return 0;
    if (s[0] < 0x80) {
        *out = s[0];
        return 1;
    }
    if ((s[0] & 0xE0) == 0xC0) { len = 2; c = s[0] & 0x1F; }
    else if ((s[0] & 0xF0) == 0xE0) { len = 3; c = s[0] & 0x0F; }
    else if ((s[0] & 0xF8) == 0xF0) { len = 4; c = s[0] & 0x07; }
    else return -1;
    for (i = 1; i < len; i++) {
        if ((size_t)i >= n) return 0;
        if ((s[i] & 0xC0) != 0x80) return -1;
        c = (c << 6) | (s[i] & 0x3F);
    }
    if ((len == 2 && c < 0x80) || (len == 3 && c < 0x800) || (len == 4 && c < 0x10000) || c > 0x10FFFF) return -1;
    *out = c;
    return len;
}

static int utf8_encode(gwc c, u8 *out)
{
    if (c < 0x80) { out[0] = (u8)c; return 1; }
    if (c < 0x800) { out[0] = (u8)(0xC0 | (c >> 6)); out[1] = (u8)(0x80 | (c & 0x3F)); return 2; }
    if (c < 0x10000) {
        out[0] = (u8)(0xE0 | (c >> 12));
        out[1] = (u8)(0x80 | ((c >> 6) & 0x3F));
        out[2] = (u8)(0x80 | (c & 0x3F));
        return 3;
    }
    if (c <= 0x10FFFF) {
        out[0] = (u8)(0xF0 | (c >> 18));
        out[1] = (u8)(0x80 | ((c >> 12) & 0x3F));
        out[2] = (u8)(0x80 | ((c >> 6) & 0x3F));
        out[3] = (u8)(0x80 | (c & 0x3F));
        return 4;
    }
    return -1;
}

/* ---------------------------------------------------------------- strings */

static size_t g_wcslen(const gwc *s)
{
    size_t n = 0;
    while (s[n]) n++;
    return n;
}
static size_t g_wcsnlen(const gwc *s, size_t max)
{
    size_t n = 0;
    while (n < max && s[n]) n++;
    return n;
}
static gwc *g_wcscpy(gwc *d, const gwc *s)
{
    gwc *r = d;
    while ((*d++ = *s++) != 0) { }
    return r;
}
static gwc *g_wcsncpy(gwc *d, const gwc *s, size_t n)
{
    size_t i = 0;
    for (; i < n && s[i]; i++) d[i] = s[i];
    for (; i < n; i++) d[i] = 0;
    return d;
}
static gwc *g_wcscat(gwc *d, const gwc *s)
{
    g_wcscpy(d + g_wcslen(d), s);
    return d;
}
static gwc *g_wcsncat(gwc *d, const gwc *s, size_t n)
{
    gwc *e = d + g_wcslen(d);
    size_t i;
    for (i = 0; i < n && s[i]; i++) e[i] = s[i];
    e[i] = 0;
    return d;
}
static int g_wcscmp(const gwc *a, const gwc *b)
{
    for (;; a++, b++) {
        if (*a != *b) return *a < *b ? -1 : 1;
        if (!*a) return 0;
    }
}
static int g_wcsncmp(const gwc *a, const gwc *b, size_t n)
{
    for (; n; a++, b++, n--) {
        if (*a != *b) return *a < *b ? -1 : 1;
        if (!*a) return 0;
    }
    return 0;
}
static gwc *g_wcschr(const gwc *s, gwc c)
{
    for (;; s++) {
        if (*s == c) return (gwc *)s;
        if (!*s) return NULL;
    }
}
static gwc *g_wcsrchr(const gwc *s, gwc c)
{
    const gwc *last = NULL;
    for (;; s++) {
        if (*s == c) last = s;
        if (!*s) return (gwc *)last;
    }
}
static gwc *g_wcsstr(const gwc *hay, const gwc *needle)
{
    size_t n = g_wcslen(needle);
    if (!n) return (gwc *)hay;
    for (; *hay; hay++)
        if (!g_wcsncmp(hay, needle, n)) return (gwc *)hay;
    return NULL;
}
static size_t g_wcsspn(const gwc *s, const gwc *set)
{
    size_t n = 0;
    while (s[n] && g_wcschr(set, s[n])) n++;
    return n;
}
static size_t g_wcscspn(const gwc *s, const gwc *set)
{
    size_t n = 0;
    while (s[n] && !g_wcschr(set, s[n])) n++;
    return n;
}
static gwc *g_wcspbrk(const gwc *s, const gwc *set)
{
    s += g_wcscspn(s, set);
    return *s ? (gwc *)s : NULL;
}
static gwc *g_wcstok(gwc *s, const gwc *delim, gwc **save)
{
    gwc *end;
    if (!s) s = *save;
    if (!s) return NULL;
    s += g_wcsspn(s, delim);
    if (!*s) {
        *save = NULL;
        return NULL;
    }
    end = s + g_wcscspn(s, delim);
    if (*end) {
        *end = 0;
        *save = end + 1;
    } else {
        *save = NULL;
    }
    return s;
}
static gwc *g_wcsdup(const gwc *s)
{
    size_t n = (g_wcslen(s) + 1) * sizeof(gwc);
    gwc *d = (gwc *)mg_g_malloc(n);
    if (d) memcpy(d, s, n);
    return d;
}
static gwc *g_wmemcpy(gwc *d, const gwc *s, size_t n) { return (gwc *)memcpy(d, s, n * sizeof(gwc)); }
static gwc *g_wmemmove(gwc *d, const gwc *s, size_t n) { return (gwc *)memmove(d, s, n * sizeof(gwc)); }
static gwc *g_wmemset(gwc *d, gwc c, size_t n)
{
    size_t i;
    for (i = 0; i < n; i++) d[i] = c;
    return d;
}
static int g_wmemcmp(const gwc *a, const gwc *b, size_t n)
{
    size_t i;
    for (i = 0; i < n; i++)
        if (a[i] != b[i]) return a[i] < b[i] ? -1 : 1;
    return 0;
}
static gwc *g_wmemchr(const gwc *s, gwc c, size_t n)
{
    size_t i;
    for (i = 0; i < n; i++)
        if (s[i] == c) return (gwc *)(s + i);
    return NULL;
}
static size_t g_wcsxfrm(gwc *d, const gwc *s, size_t n)
{
    size_t len = g_wcslen(s);
    if (n) g_wcsncpy(d, s, n);
    return len;
}
static size_t g_wcslcpy(gwc *d, const gwc *s, size_t cap)
{
    size_t n = g_wcslen(s);
    if (cap) {
        size_t c = n < cap - 1 ? n : cap - 1;
        memcpy(d, s, c * sizeof(gwc));
        d[c] = 0;
    }
    return n;
}
/* wcslcat, bionic's (BSD's): s after d in a buffer of cap wide characters, cut to fit with its end; the length it tried to
   make. It was not there: ibisPaint's libibispaint.so imports it. */
static size_t g_wcslcat(gwc *d, const gwc *s, size_t cap)
{
    size_t have = 0, n = g_wcslen(s);
    while (have < cap && d[have]) have++;
    if (have == cap) return cap + n;
    return have + g_wcslcpy(d + have, s, cap - have);
}

/* ---------------------------------------------------------- conversions */

/*
 * A multibyte state holds the bytes so far of a character cut short, as bionic's does: four of them, the first of each 0 when there is none. (It was not kept,
 * and the rest of a character that came in the next call was no character.)
 */
static size_t state_bytes(const u8 *st) { return st[2] ? 3 : st[1] ? 2 : st[0] ? 1 : 0; }
static u8 g_own_state[4][4];                       /* for a caller that gives none: mbrtowc's, mbrlen's, mbrtoc16's, mbrtoc32's */
static size_t mb_next(gwc *out, const char *s, size_t n, u8 *st)
{
    u8 all[4];
    size_t have = state_bytes(st), i, take;
    gwc c = 0;
    int len;
    if (!s) {
        s = "";
        n = 1;
        out = NULL;
    }
    if (!n) return have ? (size_t)-2 : 0;
    memcpy(all, st, have);
    take = n < 4 - have ? n : 4 - have;
    memcpy(all + have, s, take);
    len = utf8_decode(all, have + take, &c);
    if (len < 0 || (len > 0 && c >= 0xD800 && c < 0xE000)) {
        memset(st, 0, 4);
        mg_set_errno(GE_ILSEQ);
        return (size_t)-1;
    }
    if (!len) {
        for (i = 0; i < take; i++) st[have + i] = (u8)s[i];
        return (size_t)-2;
    }
    memset(st, 0, 4);
    if (out) *out = c;
    return c ? (size_t)len - have : 0;
}
static size_t g_mbrtowc(gwc *out, const char *s, size_t n, void *state) { return mb_next(out, s, n, state ? (u8 *)state : g_own_state[0]); }
static int g_mbtowc(gwc *out, const char *s, size_t n)
{
    size_t r;
    if (!s) return 0;
    {
        u8 none[4] = { 0 };
        r = mb_next(out, s, n, none);
    }
    return r >= (size_t)-2 ? -1 : (int)r;
}
static size_t g_mbrlen(const char *s, size_t n, void *state) { return mb_next(NULL, s, n, state ? (u8 *)state : g_own_state[1]); }
static int g_mblen(const char *s, size_t n) { return g_mbtowc(NULL, s, n); }
static int g_mbsinit(const void *state) { return !state || !state_bytes((const u8 *)state); }
/* <uchar.h>: char32_t is a wide character; a char16_t of one past 0xFFFF comes in two calls, the second (which reads nothing) -3, its half kept in the state. */
static size_t g_mbrtoc32(gwc *out, const char *s, size_t n, void *state) { return mb_next(out, s, n, state ? (u8 *)state : g_own_state[3]); }
static size_t g_mbrtoc16(u16 *out, const char *s, size_t n, void *state)
{
    u8 *st = state ? (u8 *)state : g_own_state[2];
    gwc c = 0;
    size_t r;
    if (st[3]) {
        if (out) *out = (u16)(st[0] | st[1] << 8);
        memset(st, 0, 4);
        return (size_t)-3;
    }
    r = mb_next(&c, s, n, st);
    if (r >= (size_t)-2) return r;
    if (c > 0xFFFF) {
        const u16 low = (u16)(0xDC00 + ((c - 0x10000) & 0x3FF));
        st[0] = (u8)low;
        st[1] = (u8)(low >> 8);
        st[3] = 1;
        c = 0xD800 + ((c - 0x10000) >> 10);
    }
    if (out && s) *out = (u16)c;
    return r;
}

static size_t g_wcrtomb(char *out, gwc c, void *state)
{
    u8 tmp[4];
    int len;
    (void)state;
    if (!out) return 1;
    len = utf8_encode(c, tmp);
    if (len < 0) {
        mg_set_errno(GE_ILSEQ);
        return (size_t)-1;
    }
    memcpy(out, tmp, (size_t)len);
    return (size_t)len;
}
static int g_wctomb(char *out, gwc c) { return out ? (int)g_wcrtomb(out, c, NULL) : 0; }
static size_t g_c32rtomb(char *out, gwc c, void *state) { return g_wcrtomb(out, c, state); }
static size_t g_c16rtomb(char *out, u16 c, void *state)
{
    static u8 own[4];
    u8 *st = state ? (u8 *)state : own;
    if (st[3]) {
        const gwc high = (gwc)(st[0] | st[1] << 8);
        memset(st, 0, 4);
        if (c < 0xDC00 || c > 0xDFFF) {
            mg_set_errno(GE_ILSEQ);
            return (size_t)-1;
        }
        return g_wcrtomb(out, 0x10000 + ((high - 0xD800) << 10) + (gwc)(c - 0xDC00), NULL);
    }
    if (c >= 0xD800 && c < 0xDC00) {               /* the first half: nothing yet */
        st[0] = (u8)c;
        st[1] = (u8)(c >> 8);
        st[3] = 1;
        return 0;
    }
    return g_wcrtomb(out, c, NULL);
}

static size_t g_mbsnrtowcs(gwc *dst, const char **src, size_t nms, size_t len, void *state)
{
    const u8 *s = (const u8 *)*src;
    size_t n = 0;
    (void)state;
    while (nms && (!dst || n < len)) {
        gwc c;
        int k = utf8_decode(s, nms, &c);
        if (k < 0) {
            mg_set_errno(GE_ILSEQ);
            if (dst) *src = (const char *)s;
            return (size_t)-1;
        }
        if (k == 0) break;
        if (dst) dst[n] = c;
        if (!c) {
            if (dst) *src = NULL;
            return n;
        }
        s += k;
        nms -= (size_t)k;
        n++;
    }
    if (dst) *src = (const char *)s;
    return n;
}
static size_t g_mbsrtowcs(gwc *dst, const char **src, size_t len, void *state) { return g_mbsnrtowcs(dst, src, (size_t)-1 >> 1, len, state); }
static size_t g_mbstowcs(gwc *dst, const char *src, size_t len)
{
    const char *s = src;
    return g_mbsnrtowcs(dst, &s, (size_t)-1 >> 1, len, NULL);
}

static size_t g_wcsnrtombs(char *dst, const gwc **src, size_t nwc, size_t len, void *state)
{
    const gwc *s = *src;
    size_t n = 0;
    (void)state;
    while (nwc) {
        u8 tmp[4];
        int k = utf8_encode(*s, tmp);
        if (k < 0) {
            mg_set_errno(GE_ILSEQ);
            if (dst) *src = s;
            return (size_t)-1;
        }
        if (dst && n + (size_t)k > len) break;
        if (dst) memcpy(dst + n, tmp, (size_t)k);
        if (!*s) {
            if (dst) *src = NULL;
            return n;
        }
        n += (size_t)k;
        s++;
        nwc--;
    }
    if (dst) *src = s;
    return n;
}
static size_t g_wcsrtombs(char *dst, const gwc **src, size_t len, void *state) { return g_wcsnrtombs(dst, src, (size_t)-1 >> 1, len, state); }
static size_t g_wcstombs(char *dst, const gwc *src, size_t len)
{
    const gwc *s = src;
    return g_wcsnrtombs(dst, &s, (size_t)-1 >> 1, len, NULL);
}

static gwc g_btowc(int c) { return (unsigned)c < 0x80 ? (gwc)c : 0xFFFFFFFFu; }
static int g_wctob(gwc c) { return c < 0x80 ? (int)c : -1; }

/* Wide to a malloc'd UTF-8 string (the host allocator's). */
static char *narrow(const gwc *s, size_t max)
{
    size_t n = g_wcsnlen(s, max), i, at = 0;
    char *out = (char *)mg_alloc(n * 4 + 1);
    for (i = 0; i < n; i++) {
        int k = utf8_encode(s[i], (u8 *)out + at);
        if (k > 0) at += (size_t)k;
    }
    out[at] = 0;
    return out;
}

/* ------------------------------------------------------------------ numbers */

typedef long (*strtol_fn)(const char *, char **, int);
typedef unsigned long (*strtoul_fn)(const char *, char **, int);
typedef i64 (*strtoll_fn)(const char *, char **, int);
typedef u64 (*strtoull_fn)(const char *, char **, int);
typedef gdouble (*strtod_fn)(const char *, char **);
typedef gfloat (*strtof_fn)(const char *, char **);
typedef gldouble (*strtold_fn)(const char *, char **);

/* Number syntax is ASCII, so a narrow parser's "bytes consumed" is also "characters consumed". */
#define WPARSE(ret, name, fn_type, sym, call)                         \
    static ret name                                                   \
    {                                                                 \
        char *text = narrow(s, 256), *e = NULL;                       \
        ret v = ((fn_type)mg_bionic_find(sym))call;                   \
        if (end) *end = (gwc *)s + (e - text);                        \
        free(text);                                                   \
        return v;                                                     \
    }

WPARSE(long, g_wcstol(const gwc *s, gwc **end, int base), strtol_fn, "strtol", (text, &e, base))
WPARSE(unsigned long, g_wcstoul(const gwc *s, gwc **end, int base), strtoul_fn, "strtoul", (text, &e, base))
WPARSE(i64, g_wcstoll(const gwc *s, gwc **end, int base), strtoll_fn, "strtoll", (text, &e, base))
WPARSE(u64, g_wcstoull(const gwc *s, gwc **end, int base), strtoull_fn, "strtoull", (text, &e, base))
WPARSE(gdouble, g_wcstod(const gwc *s, gwc **end), strtod_fn, "strtod", (text, &e))
WPARSE(gfloat, g_wcstof(const gwc *s, gwc **end), strtof_fn, "strtof", (text, &e))
WPARSE(gldouble, g_wcstold(const gwc *s, gwc **end), strtold_fn, "strtold", (text, &e))

static long g_wcstol_l(const gwc *s, gwc **end, int base, void *loc) { (void)loc; return g_wcstol(s, end, base); }
static unsigned long g_wcstoul_l(const gwc *s, gwc **end, int base, void *loc) { (void)loc; return g_wcstoul(s, end, base); }
static i64 g_wcstoll_l(const gwc *s, gwc **end, int base, void *loc) { (void)loc; return g_wcstoll(s, end, base); }
static u64 g_wcstoull_l(const gwc *s, gwc **end, int base, void *loc) { (void)loc; return g_wcstoull(s, end, base); }
static gdouble g_wcstod_l(const gwc *s, gwc **end, void *loc) { (void)loc; return g_wcstod(s, end); }
static gfloat g_wcstof_l(const gwc *s, gwc **end, void *loc) { (void)loc; return g_wcstof(s, end); }
static gldouble g_wcstold_l(const gwc *s, gwc **end, void *loc) { (void)loc; return g_wcstold(s, end); }

/* --------------------------------------------------------------- formatting */

/* A text of wide characters that grows. */
typedef struct wtext {
    gwc *s;
    size_t n, cap;
    bool bad;          /* a character in it that is none: bionic writes each as UTF-8, which has none above 0x1FFFFF (wcrtomb) */
} wtext;
static void wput(wtext *t, gwc c)
{
    if (c > 0x1FFFFF) t->bad = true;
    if (t->n + 1 >= t->cap) {
        t->cap = t->cap ? t->cap * 2 : 128;
        t->s = (gwc *)mg_realloc(t->s, t->cap * sizeof(gwc));
    }
    t->s[t->n++] = c;
}
/* n characters of s in a field `width` wide. */
static void wfield(wtext *t, const gwc *s, size_t n, int width, bool left)
{
    size_t i, pad = width > 0 && (size_t)width > n ? (size_t)width - n : 0;
    if (!left) for (i = 0; i < pad; i++) wput(t, ' ');
    for (i = 0; i < n; i++) wput(t, s[i]);
    if (left) for (i = 0; i < pad; i++) wput(t, ' ');
}
static bool in_ascii(gwc c, const char *set) { return c && c < 0x80 && strchr(set, (int)c) != NULL; }

/*
 * wprintf's text: each conversion on its own, the numbers by the host's snprintf, the characters and strings here -- wide ones (%lc, %ls, %C, %S) as they are,
 * others from UTF-8, widths and precisions in wide characters. (The whole format went to the host's vsnprintf: one with a wide string in it was refused, -1,
 * and the bytes of a string of UTF-8 came out as a character each.)
 *
 * -1 and EILSEQ for a text with something that is no character. Microsoft Office is built with wide characters of 16 bits and calls bionic's
 * swprintf with a format of those: L"%d" is one character of 0x00640025 here, which Android refuses, and Office goes on. With whatever lies
 * behind the format taken for text its buffer was written past the end, and Word, Excel and PowerPoint ended at their start (0.1.0.1014, issue 158).
 */
int mg_wformat(u32 **out, const u32 *fmt, va_list ap)
{
    wtext t = { NULL, 0, 0, false };
    const gwc *p;
    for (p = fmt; *p; p++) {
        char flags[8], spec[48], text[400], *big = NULL, *got = text;
        int nf = 0, width = 0, prec = -1, len = 0, n = 0;
        bool left = false;
        if (*p != '%') { wput(&t, *p); continue; }
        p++;
        for (; in_ascii(*p, "-+ #0'"); p++) {
            if (*p == '-') left = true;
            if (*p != '\'' && nf < 6 && !memchr(flags, (int)*p, (size_t)nf)) flags[nf++] = (char)*p;
        }
        if (*p == '*') {
            width = va_arg(ap, int);
            if (width < 0) {
                width = -width;
                if (!left && nf < 6) flags[nf++] = '-';
                left = true;
            }
            p++;
        } else {
            for (; *p >= '0' && *p <= '9'; p++) width = width * 10 + (int)(*p - '0');
        }
        flags[nf] = 0;
        if (*p == '.') {
            prec = 0;
            if (*++p == '*') {
                prec = va_arg(ap, int);
                p++;
            } else {
                for (; *p >= '0' && *p <= '9'; p++) prec = prec * 10 + (int)(*p - '0');
            }
        }
        for (; in_ascii(*p, "hlqjztL"); p++) len = *p == 'h' ? (len == 'h' ? 'H' : 'h') : *p == 'l' ? (len == 'l' ? 'q' : 'l') : (int)*p;
        if (!*p) break;
        switch (*p) {
        case '%': wput(&t, '%'); continue;
        case 'c': case 'C': {
            const gwc c = *p == 'C' || len == 'l' ? va_arg(ap, gwc) : (gwc)(u8)va_arg(ap, int);
            wfield(&t, &c, 1, width, left);
            continue;
        }
        case 's': case 'S':
            if (*p == 'S' || len == 'l') {
                static const gwc none[] = { '(', 'n', 'u', 'l', 'l', ')', 0 };
                const gwc *s = va_arg(ap, const gwc *);
                if (!s) s = none;
                wfield(&t, s, g_wcsnlen(s, prec >= 0 ? (size_t)prec : (size_t)-1 >> 3), width, left);
            } else {
                const char *s = va_arg(ap, const char *);
                wtext one = { NULL, 0, 0, false };
                if (!s) s = "(null)";
                while (*s && (prec < 0 || one.n < (size_t)prec)) {
                    gwc c;
                    const int k = utf8_decode((const u8 *)s, 4, &c);
                    if (k <= 0) {
                        free(one.s);
                        free(t.s);
                        mg_set_errno(GE_ILSEQ);
                        return -1;
                    }
                    wput(&one, c);
                    s += k;
                }
                wfield(&t, one.s, one.n, width, left);
                free(one.s);
            }
            continue;
        case 'n': {
            void *at = va_arg(ap, void *);
            if (len == 'H') *(i8 *)at = (i8)t.n;
            else if (len == 'h') *(i16 *)at = (i16)t.n;
            else if (len == 'q' || len == 'j') *(i64 *)at = (i64)t.n;
            else if (len == 'l' || len == 'z' || len == 't') *(glong *)at = (glong)t.n;
            else *(i32 *)at = (i32)t.n;
            continue;
        }
        case 'm': {
            const char *s = ((const char *(*)(int))mg_bionic_find("strerror"))(*mg_errno_ptr());
            for (; *s; s++) wput(&t, (u8)*s);
            continue;
        }
        case 'p': {
            const void *v = va_arg(ap, const void *);
            snprintf(text, sizeof(text), "0x%llx", (unsigned long long)(mg_addr)v);
            break;
        }
        case 'd': case 'i': {
            const i64 v = len == 'q' || len == 'j' ? va_arg(ap, i64) : len == 'l' || len == 'z' || len == 't' ? (i64)va_arg(ap, glong)
                          : len == 'h' ? (i64)(i16)va_arg(ap, int) : len == 'H' ? (i64)(i8)va_arg(ap, int) : (i64)va_arg(ap, int);
            snprintf(spec, sizeof(spec), "%%%s*%slld", flags, prec >= 0 ? ".*" : "");
            n = prec >= 0 ? snprintf(text, sizeof(text), spec, width, prec, (long long)v) : snprintf(text, sizeof(text), spec, width, (long long)v);
            if (n >= (int)sizeof(text)) {
                got = big = (char *)mg_alloc((size_t)n + 1);
                if (prec >= 0) snprintf(big, (size_t)n + 1, spec, width, prec, (long long)v);
                else snprintf(big, (size_t)n + 1, spec, width, (long long)v);
            }
            break;
        }
        case 'u': case 'o': case 'x': case 'X': {
            const u64 v = len == 'q' || len == 'j' ? va_arg(ap, u64) : len == 'l' || len == 'z' || len == 't' ? (u64)va_arg(ap, gulong)
                          : len == 'h' ? (u64)(u16)va_arg(ap, int) : len == 'H' ? (u64)(u8)va_arg(ap, int) : (u64)va_arg(ap, unsigned);
            snprintf(spec, sizeof(spec), "%%%s*%sll%c", flags, prec >= 0 ? ".*" : "", (char)*p);
            n = prec >= 0 ? snprintf(text, sizeof(text), spec, width, prec, (unsigned long long)v) : snprintf(text, sizeof(text), spec, width, (unsigned long long)v);
            if (n >= (int)sizeof(text)) {
                got = big = (char *)mg_alloc((size_t)n + 1);
                if (prec >= 0) snprintf(big, (size_t)n + 1, spec, width, prec, (unsigned long long)v);
                else snprintf(big, (size_t)n + 1, spec, width, (unsigned long long)v);
            }
            break;
        }
        case 'a': case 'A': case 'e': case 'E': case 'f': case 'F': case 'g': case 'G': {
            const double v = len == 'L' ? (double)va_arg(ap, long double) : va_arg(ap, double);
            snprintf(spec, sizeof(spec), "%%%s*%s%c", flags, prec >= 0 ? ".*" : "", (char)*p);
            n = prec >= 0 ? mg_guest_snprintf(text, sizeof(text), spec, width, prec, v) : mg_guest_snprintf(text, sizeof(text), spec, width, v);
            if (n >= (int)sizeof(text)) {
                got = big = (char *)mg_alloc((size_t)n + 1);
                if (prec >= 0) mg_guest_snprintf(big, (size_t)n + 1, spec, width, prec, v);
                else mg_guest_snprintf(big, (size_t)n + 1, spec, width, v);
            }
            break;
        }
        default: wput(&t, *p); continue;           /* (no conversion: the character) */
        }
        if (*p == 'p') {
            size_t k = strlen(text), i, pad = width > 0 && (size_t)width > k ? (size_t)width - k : 0;
            if (!left) for (i = 0; i < pad; i++) wput(&t, ' ');
            for (i = 0; i < k; i++) wput(&t, (u8)text[i]);
            if (left) for (i = 0; i < pad; i++) wput(&t, ' ');
        } else {
            const char *s;
            for (s = got; *s; s++) wput(&t, (u8)*s);
        }
        free(big);
    }
    wput(&t, 0);
    if (t.bad) {
        free(t.s);
        mg_set_errno(GE_ILSEQ);
        return -1;
    }
    *out = t.s;
    return (int)t.n - 1;
}

static int g_vswprintf(gwc *out, size_t cap, const gwc *fmt, va_list ap)
{
    gwc *text = NULL;
    size_t i;
    int n;
    if (!cap) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    n = mg_wformat(&text, fmt, ap);
    if (n < 0) return -1;             /* (nothing written) */
    /* (As bionic reads its UTF-8 back into the buffer: up to a character that is none, or as many as there is room for.) */
    for (i = 0; i < cap && i < (size_t)n && text[i]; i++) {
        if ((text[i] >= 0xD800 && text[i] <= 0xDFFF) || text[i] > 0x10FFFF) {
            free(text);
            mg_set_errno(GE_ILSEQ);
            return -1;
        }
        out[i] = text[i];
    }
    free(text);
    if (i == cap) {
        /* (What fits is there, with its end, and the call says it did not.) */
        out[cap - 1] = 0;
        mg_set_errno(GE_OVERFLOW);
        return -1;
    }
    out[i] = 0;
    return n;
}

static int g_swprintf(gwc *out, size_t cap, const gwc *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vswprintf(out, cap, fmt, ap);
    va_end(ap);
    return r;
}

/* The characters a number may be made of, copied narrow: at most `width` of them. */
static size_t wnumber(const gwc *s, int width, const char *set, char *out, size_t cap)
{
    size_t n = 0;
    while (n + 1 < cap && (width <= 0 || n < (size_t)width) && in_ascii(s[n], set)) {
        out[n] = (char)s[n];
        n++;
    }
    out[n] = 0;
    return n;
}
static bool in_scanset(const gwc *set, const gwc *end, gwc c)
{
    const gwc *p;
    for (p = set; p < end; p++) {
        if (p + 2 < end && p[1] == '-') {
            if (c >= p[0] && c <= p[2]) return true;
            p += 2;
        } else if (*p == c) {
            return true;
        }
    }
    return false;
}
static int g_iswspace(gwc c);

/* wscanf: strings and characters are wide with an l, UTF-8 without one. (The host's scanned a narrow copy, and stored wide ones as its own of 16 bits.) */
int mg_wscan(const u32 *text, const u32 *fmt, va_list ap, size_t *used)
{
    const gwc *s = text, *p;
    int stored = 0;
    bool any = false;
    for (p = fmt; *p; p++) {
        int width = 0, len = 0, conv;
        bool skip = false, out_wide, not_in = false;
        const gwc *set = NULL, *set_end = NULL;
        if (g_iswspace(*p)) {
            while (*s && g_iswspace(*s)) s++;
            continue;
        }
        if (*p != '%') {
            if (*s != *p) goto end;
            s++;
            continue;
        }
        p++;
        if (*p == '*') { skip = true; p++; }
        for (; *p >= '0' && *p <= '9'; p++) width = width * 10 + (int)(*p - '0');
        for (; in_ascii(*p, "hlqjztL"); p++) len = *p == 'h' ? (len == 'h' ? 'H' : 'h') : *p == 'l' ? (len == 'l' ? 'q' : 'l') : (int)*p;
        conv = (int)*p;
        if (!conv) break;
        if (conv != 'c' && conv != 'C' && conv != '[' && conv != 'n') while (*s && g_iswspace(*s)) s++;
        if (conv == 'n') {
            if (!skip) {
                void *at = va_arg(ap, void *);
                const size_t n = (size_t)(s - text);
                if (len == 'H') *(i8 *)at = (i8)n;
                else if (len == 'h') *(i16 *)at = (i16)n;
                else if (len == 'q' || len == 'j') *(i64 *)at = (i64)n;
                else if (len == 'l' || len == 'z' || len == 't') *(glong *)at = (glong)n;
                else *(i32 *)at = (i32)n;
            }
            continue;
        }
        if (!*s) {
            if (used) *used = (size_t)(s - text);
            return any ? stored : -1;
        }
        switch (conv) {
        case '%':
            if (*s != '%') goto end;
            s++;
            continue;
        case 'd': case 'i': case 'u': case 'o': case 'x': case 'X': case 'p': {
            const int base = conv == 'i' ? 0 : conv == 'o' ? 8 : conv == 'x' || conv == 'X' || conv == 'p' ? 16 : 10;
            char num[80], *e;
            u64 v;
            wnumber(s, width, base == 10 ? "+-0123456789" : base == 8 ? "+-01234567" : "+-0123456789abcdefABCDEFxX", num, sizeof(num));
            v = num[0] == '-' ? (u64)strtoll(num, &e, base) : strtoull(num, &e, base);
            if (e == num) goto end;
            s += e - num;
            if (!skip) {
                void *at = va_arg(ap, void *);
                if (conv == 'p') *(mg_addr *)at = (mg_addr)v;
                else if (len == 'H') *(i8 *)at = (i8)v;
                else if (len == 'h') *(i16 *)at = (i16)v;
                else if (len == 'q' || len == 'j') *(i64 *)at = (i64)v;
                else if (len == 'l' || len == 'z' || len == 't') *(glong *)at = (glong)v;
                else *(i32 *)at = (i32)v;
                stored++;
            }
            break;
        }
        case 'a': case 'A': case 'e': case 'E': case 'f': case 'F': case 'g': case 'G': {
            char num[400], *e;
            double v;
            wnumber(s, width, "+-0123456789.abcdefABCDEFxXpPinINtTyY", num, sizeof(num));
            v = strtod(num, &e);
            if (e == num) goto end;
            s += e - num;
            if (!skip) {
                void *at = va_arg(ap, void *);
                if (len == 'L') *(long double *)at = (long double)v;
                else if (len == 'l') *(double *)at = v;
                else *(float *)at = (float)v;
                stored++;
            }
            break;
        }
        case '[':
            p++;
            if (*p == '^') { not_in = true; p++; }
            set = p;
            if (*p == ']') p++;
            while (*p && *p != ']') p++;
            if (!*p) goto end;
            set_end = p;
            /* fall through */
        case 'c': case 'C': case 's': case 'S': {
            const bool one = conv == 'c' || conv == 'C';
            void *at = skip ? NULL : va_arg(ap, void *);
            gwc *w = (gwc *)at;
            u8 *b = (u8 *)at;
            int n = 0, most = width > 0 ? width : one ? 1 : 0x7FFFFFFF;
            out_wide = conv == 'C' || conv == 'S' || len == 'l';
            for (; *s && n < most; n++, s++) {
                if (set && in_scanset(set, set_end, *s) == not_in) break;
                if (!set && !one && g_iswspace(*s)) break;
                if (!at) continue;
                if (out_wide) *w++ = *s;
                else b += utf8_encode(*s, b) > 0 ? utf8_encode(*s, b) : 0;
            }
            if (!n || (one && n < most)) goto end;
            if (at && !one) {
                if (out_wide) *w = 0;
                else *b = 0;
            }
            if (at) stored++;
            break;
        }
        default: goto end;
        }
        any = true;
    }
end:
    if (used) *used = (size_t)(s - text);
    return stored;
}

static int g_vswscanf(const gwc *s, const gwc *fmt, va_list ap) { return mg_wscan(s, fmt, ap, NULL); }

static int g_swscanf(const gwc *s, const gwc *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vswscanf(s, fmt, ap);
    va_end(ap);
    return r;
}

static size_t g_wcsftime(gwc *out, size_t cap, const gwc *fmt, const void *tm)
{
    typedef size_t (*strftime_fn)(char *, size_t, const char *, const void *);
    char *nfmt = narrow(fmt, 1024), *text = (char *)mg_alloc(cap * 4 + 4);
    size_t n = ((strftime_fn)mg_bionic_find("strftime"))(text, cap * 4 + 4, nfmt, tm), i;
    free(nfmt);
    if (!n || n >= cap) {
        free(text);
        return 0;
    }
    for (i = 0; i <= n; i++) out[i] = (u8)text[i];
    free(text);
    return n;
}

/* ---------------------------------------------------------- classification
 *
 * What Unicode says of a character, as Android's asks ICU (tools/make-wide.py): every character above ASCII was a letter
 * before, an emoji and a full stop of Chinese among them, and only Latin-1, Greek and Russian had their capitals.
 */
#include "mg_wide.inc"

static u32 wide_class(gwc c)
{
    int lo = 0, hi = (int)MG_COUNT(k_wide);
    if (c < 0x80 || c > 0x10FFFF) return 0;
    while (hi - lo > 1) {
        const int mid = (lo + hi) / 2;
        if (k_wide[mid] >> 10 <= c) lo = mid;
        else hi = mid;
    }
    return k_wide[lo];
}
#define WIDE(c, bits) ((wide_class(c) & (bits)) != 0)

static int g_iswalpha(gwc c) { return c < 0x80 ? (c | 0x20) >= 'a' && (c | 0x20) <= 'z' : WIDE(c, W_ALPHA); }
static int g_iswdigit(gwc c) { return c < 0x80 ? c >= '0' && c <= '9' : WIDE(c, W_DIGIT); }
static int g_iswalnum(gwc c) { return c < 0x80 ? g_iswalpha(c) || g_iswdigit(c) : WIDE(c, W_ALPHA | W_DIGIT); }
static int g_iswxdigit(gwc c)
{
    if (c >= 0xFF21 && c <= 0xFF46) return c <= 0xFF26 || c >= 0xFF41;
    return g_iswdigit(c) || (c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f');
}
static int g_iswspace(gwc c) { return c < 0x80 ? c == ' ' || (c >= 9 && c <= 13) : WIDE(c, W_SPACE); }
static int g_iswblank(gwc c) { return c < 0x80 ? c == ' ' || c == '\t' : WIDE(c, W_BLANK); }
static int g_iswcntrl(gwc c) { return c < 32 || (c >= 127 && c < 160); }
static int g_iswprint(gwc c) { return c < 0x80 ? !g_iswcntrl(c) : WIDE(c, W_GRAPH | W_BLANK); }
static int g_iswgraph(gwc c) { return c < 0x80 ? c > 32 && c < 127 : WIDE(c, W_GRAPH); }
static int g_iswpunct(gwc c) { return c < 0x80 ? c > 32 && c < 127 && !g_iswalnum(c) : WIDE(c, W_PUNCT); }
static int g_iswupper(gwc c) { return c < 0x80 ? c >= 'A' && c <= 'Z' : WIDE(c, W_UPPER); }
static int g_iswlower(gwc c) { return c < 0x80 ? c >= 'a' && c <= 'z' : WIDE(c, W_LOWER); }

#define TURNED(name, table, from, to, by_)                                                                            \
    static gwc name(gwc c)                                                                                            \
    {                                                                                                                 \
        int lo = 0, hi = (int)MG_COUNT(table);                                                                        \
        if (c < 0x80) return c >= from && c <= to ? (gwc)((i32)c + by_) : c;                                          \
        while (hi - lo > 1) {                                                                                         \
            const int mid = (lo + hi) / 2;                                                                            \
            if (table[mid].first <= c) lo = mid;                                                                      \
            else hi = mid;                                                                                            \
        }                                                                                                             \
        return c >= table[lo].first && c <= table[lo].last && (c - table[lo].first) % (u32)table[lo].step == 0        \
                   ? (gwc)((i32)c + table[lo].by) : c;                                                                \
    }
TURNED(g_towlower, k_lower, 'A', 'Z', 32)
TURNED(g_towupper, k_upper, 'a', 'z', -32)

static int g_wcscasecmp(const gwc *a, const gwc *b)
{
    for (;; a++, b++) {
        gwc x = g_towlower(*a), y = g_towlower(*b);
        if (x != y) return x < y ? -1 : 1;
        if (!x) return 0;
    }
}
static int g_wcsncasecmp(const gwc *a, const gwc *b, size_t n)
{
    for (; n; a++, b++, n--) {
        gwc x = g_towlower(*a), y = g_towlower(*b);
        if (x != y) return x < y ? -1 : 1;
        if (!x) return 0;
    }
    return 0;
}

enum { WC_ALNUM = 1, WC_ALPHA, WC_BLANK, WC_CNTRL, WC_DIGIT, WC_GRAPH, WC_LOWER, WC_PRINT, WC_PUNCT, WC_SPACE, WC_UPPER, WC_XDIGIT };

/* A wctype_t is a long in bionic: one of these numbers, 0 for none. */
static glong g_wctype(const char *name)
{
    static const char *const names[] = { "alnum", "alpha", "blank", "cntrl", "digit", "graph", "lower", "print", "punct", "space", "upper", "xdigit" };
    int i;
    for (i = 0; i < 12; i++)
        if (!strcmp(name, names[i])) return i + 1;
    return 0;
}

static int g_iswctype(gwc c, glong type)
{
    switch (type) {
    case WC_ALNUM: return g_iswalnum(c);
    case WC_ALPHA: return g_iswalpha(c);
    case WC_BLANK: return g_iswblank(c);
    case WC_CNTRL: return g_iswcntrl(c);
    case WC_DIGIT: return g_iswdigit(c);
    case WC_GRAPH: return g_iswgraph(c);
    case WC_LOWER: return g_iswlower(c);
    case WC_PRINT: return g_iswprint(c);
    case WC_PUNCT: return g_iswpunct(c);
    case WC_SPACE: return g_iswspace(c);
    case WC_UPPER: return g_iswupper(c);
    case WC_XDIGIT: return g_iswxdigit(c);
    default: return 0;
    }
}

/* The columns of a terminal a character takes: none for a mark over another, two for Chinese, Japanese and Korean ones and for emoji. */
static int g_wcwidth(gwc c)
{
    u32 k;
    if (c < 0x80) return !c ? 0 : c < 32 || c == 127 ? -1 : 1;
    if (c < 0xA0) return -1;
    k = wide_class(c);
    return k & W_ZERO ? 0 : k & W_WIDE ? 2 : 1;
}

#define WL1(name) static int name##_l(gwc c, void *loc) { (void)loc; return name(c); }
WL1(g_iswalpha) WL1(g_iswdigit) WL1(g_iswalnum) WL1(g_iswxdigit) WL1(g_iswspace) WL1(g_iswblank) WL1(g_iswcntrl) WL1(g_iswprint)
WL1(g_iswgraph) WL1(g_iswpunct) WL1(g_iswupper) WL1(g_iswlower)
static gwc g_towlower_l(gwc c, void *loc) { (void)loc; return g_towlower(c); }
static gwc g_towupper_l(gwc c, void *loc) { (void)loc; return g_towupper(c); }
static int g_wcscoll_l(const gwc *a, const gwc *b, void *loc) { (void)loc; return g_wcscmp(a, b); }
static size_t g_wcsxfrm_l(gwc *d, const gwc *s, size_t n, void *loc) { (void)loc; return g_wcsxfrm(d, s, n); }
static int g_iswctype_l(gwc c, glong type, void *loc) { (void)loc; return g_iswctype(c, type); }
static glong g_wctype_l(const char *name, void *loc) { (void)loc; return g_wctype(name); }

static gwc *g_wcpcpy(gwc *d, const gwc *s) { const size_t n = g_wcslen(s); memcpy(d, s, (n + 1) * sizeof(gwc)); return d + n; }
static gwc *g_wcpncpy(gwc *d, const gwc *s, size_t n) { const size_t k = g_wcsnlen(s, n); g_wcsncpy(d, s, n); return d + k; }
static gwc *g_wmempcpy(gwc *d, const gwc *s, size_t n) { memcpy(d, s, n * sizeof(gwc)); return d + n; }
static int g_wcswidth(const gwc *s, size_t n)
{
    int all = 0;
    for (; n && *s; s++, n--) {
        const int one = g_wcwidth(*s);
        if (one < 0) return -1;
        all += one;
    }
    return all;
}
static int g_wcscasecmp_l(const gwc *a, const gwc *b, void *loc) { (void)loc; return g_wcscasecmp(a, b); }
static int g_wcsncasecmp_l(const gwc *a, const gwc *b, size_t n, void *loc) { (void)loc; return g_wcsncasecmp(a, b, n); }
static size_t g_wcsftime_l(gwc *out, size_t cap, const gwc *fmt, const void *tm, void *loc) { (void)loc; return g_wcsftime(out, cap, fmt, tm); }
/* wctrans's two transformations: "tolower" 1, "toupper" 2. */
static const i32 *g_wctrans(const char *name)
{
    static const i32 to[2] = { 1, 2 };
    if (!strcmp(name, "tolower")) return &to[0];
    if (!strcmp(name, "toupper")) return &to[1];
    mg_set_errno(GE_INVAL);
    return NULL;
}
static gwc g_towctrans(gwc c, const i32 *to) { return !to ? c : *to == 1 ? g_towlower(c) : g_towupper(c); }
static const i32 *g_wctrans_l(const char *name, void *loc) { (void)loc; return g_wctrans(name); }
static gwc g_towctrans_l(gwc c, const i32 *to, void *loc) { (void)loc; return g_towctrans(c, to); }

#define W(n, f) MG_WRAP(n, f)

const mg_sym mg_tab_wchar[] = {
    W("wcslen", g_wcslen), W("wcsnlen", g_wcsnlen), W("wcscpy", g_wcscpy), W("wcsncpy", g_wcsncpy), W("wcscat", g_wcscat),
    W("wcsncat", g_wcsncat), W("wcscmp", g_wcscmp), W("wcsncmp", g_wcsncmp), W("wcschr", g_wcschr), W("wcsrchr", g_wcsrchr),
    W("wcsstr", g_wcsstr), W("wcsspn", g_wcsspn), W("wcscspn", g_wcscspn), W("wcspbrk", g_wcspbrk), W("wcstok", g_wcstok),
    W("wcsdup", g_wcsdup), W("wmemcpy", g_wmemcpy), W("wmemmove", g_wmemmove), W("wmemset", g_wmemset), W("wmemcmp", g_wmemcmp),
    W("wmemchr", g_wmemchr), W("wcscoll", g_wcscmp), W("wcsxfrm", g_wcsxfrm), W("wcslcpy", g_wcslcpy), W("wcslcat", g_wcslcat),
    W("wcscasecmp", g_wcscasecmp), W("wcsncasecmp", g_wcsncasecmp),
    W("mbrtowc", g_mbrtowc), W("mbtowc", g_mbtowc), W("mbrlen", g_mbrlen), W("mblen", g_mblen), W("mbsinit", g_mbsinit),
    W("wcrtomb", g_wcrtomb), W("wctomb", g_wctomb), W("mbsnrtowcs", g_mbsnrtowcs), W("mbsrtowcs", g_mbsrtowcs),
    W("mbstowcs", g_mbstowcs), W("wcsnrtombs", g_wcsnrtombs), W("wcsrtombs", g_wcsrtombs), W("wcstombs", g_wcstombs),
    W("btowc", g_btowc), W("wctob", g_wctob),
    W("wcstol", g_wcstol), W("wcstoul", g_wcstoul), W("wcstoll", g_wcstoll), W("wcstoull", g_wcstoull), W("wcstod", g_wcstod),
    W("wcstold", g_wcstold), W("wcstof", g_wcstof), W("wcstoimax", g_wcstoll), W("wcstoumax", g_wcstoull),
    W("wcstol_l", g_wcstol_l), W("wcstoul_l", g_wcstoul_l), W("wcstoll_l", g_wcstoll_l), W("wcstoull_l", g_wcstoull_l),
    W("wcstod_l", g_wcstod_l), W("wcstold_l", g_wcstold_l), W("wcstof_l", g_wcstof_l),
    W("vswprintf", g_vswprintf), W("swprintf", g_swprintf), W("vswscanf", g_vswscanf), W("swscanf", g_swscanf), W("wcsftime", g_wcsftime),
    W("iswalpha", g_iswalpha), W("iswdigit", g_iswdigit), W("iswalnum", g_iswalnum), W("iswxdigit", g_iswxdigit),
    W("iswspace", g_iswspace), W("iswblank", g_iswblank), W("iswcntrl", g_iswcntrl), W("iswprint", g_iswprint),
    W("iswgraph", g_iswgraph), W("iswpunct", g_iswpunct), W("iswupper", g_iswupper), W("iswlower", g_iswlower),
    W("towlower", g_towlower), W("towupper", g_towupper), W("wctype", g_wctype), W("iswctype", g_iswctype), W("wcwidth", g_wcwidth),
    W("iswalpha_l", g_iswalpha_l), W("iswdigit_l", g_iswdigit_l), W("iswalnum_l", g_iswalnum_l), W("iswxdigit_l", g_iswxdigit_l),
    W("iswspace_l", g_iswspace_l), W("iswblank_l", g_iswblank_l), W("iswcntrl_l", g_iswcntrl_l), W("iswprint_l", g_iswprint_l),
    W("iswgraph_l", g_iswgraph_l), W("iswpunct_l", g_iswpunct_l), W("iswupper_l", g_iswupper_l), W("iswlower_l", g_iswlower_l),
    W("towlower_l", g_towlower_l), W("towupper_l", g_towupper_l), W("wcscoll_l", g_wcscoll_l), W("wcsxfrm_l", g_wcsxfrm_l),
    W("iswctype_l", g_iswctype_l), W("wctype_l", g_wctype_l),
    W("wcpcpy", g_wcpcpy), W("wcpncpy", g_wcpncpy), W("wmempcpy", g_wmempcpy), W("wcswidth", g_wcswidth), W("wcswcs", g_wcsstr), W("wcscasecmp_l", g_wcscasecmp_l),
    W("wcsncasecmp_l", g_wcsncasecmp_l), W("wcsftime_l", g_wcsftime_l), W("wctrans", g_wctrans), W("wctrans_l", g_wctrans_l), W("towctrans", g_towctrans), W("towctrans_l", g_towctrans_l),
    W("mbrtoc16", g_mbrtoc16), W("mbrtoc32", g_mbrtoc32), W("c16rtomb", g_c16rtomb), W("c32rtomb", g_c32rtomb),
    MG_END
};

/*
 * The rest of what Android's libc.so gives an app: the names of bionic's own list (libc.map.txt of Android 14, those of an app's ABI) that nothing in the
 * other files here provides. A name nobody provides is a stub that says so and answers 0 (ld/mg_ld.c), which for most of these means "it worked":
 * Unity 4's libunity.so hashes with libc's SHA1Init, SHA1Update and SHA1Final, and had for its digest what was in that memory (CLARC, issue
 * megler-reports 343); Transit's library copies with memccpy, WeChat's log library cuts its files with truncate64, Python's asks ttyname_r and lockf.
 *
 * What a function here does is bionic's. The calls that need rights an app has not (mount, swapon, sethostname ...) fail as they fail for one, and those
 * whose kernel has no such call on phones (System V's shared memory, semaphores and messages; pidfd_open) with ENOSYS.
 *
 * Other functions of the guest's libc are called by their names (LIBC), as the rest of the layer does it.
 */
#include "mg_bionic.h"

#include <stdio.h>

#include "mg_fd.h"

#define LIBC(ret, name, params) ((ret (*) params)mg_bionic_find(name))

static int fail(int e)
{
    mg_set_errno(e);
    return -1;
}

/* -------------------------------------------------------- SHA-1: NetBSD's <sha1.h>, which 32-bit Android's libc.so has kept for old apps */

typedef struct g_sha1 {
    u32 state[5];
    u32 count[2];                    /* bits, the low half first */
    u8 buffer[64];
} g_sha1;

static u32 rol(u32 x, int n) { return x << n | x >> (32 - n); }

static void g_sha1_transform(u32 state[5], const u8 block[64])
{
    u32 w[80], a = state[0], b = state[1], c = state[2], d = state[3], e = state[4];
    int i;
    for (i = 0; i < 16; i++) w[i] = (u32)block[4 * i] << 24 | (u32)block[4 * i + 1] << 16 | (u32)block[4 * i + 2] << 8 | block[4 * i + 3];
    for (; i < 80; i++) w[i] = rol(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
    for (i = 0; i < 80; i++) {
        u32 f = i < 20 ? (b & c) | (~b & d) : i < 40 ? b ^ c ^ d : i < 60 ? (b & c) | (b & d) | (c & d) : b ^ c ^ d;
        u32 t = rol(a, 5) + f + e + w[i] + (i < 20 ? 0x5A827999u : i < 40 ? 0x6ED9EBA1u : i < 60 ? 0x8F1BBCDCu : 0xCA62C1D6u);
        e = d;
        d = c;
        c = rol(b, 30);
        b = a;
        a = t;
    }
    state[0] += a;
    state[1] += b;
    state[2] += c;
    state[3] += d;
    state[4] += e;
}

static void g_sha1_init(g_sha1 *c)
{
    static const u32 first[5] = { 0x67452301u, 0xEFCDAB89u, 0x98BADCFEu, 0x10325476u, 0xC3D2E1F0u };
    memcpy(c->state, first, sizeof(first));
    c->count[0] = c->count[1] = 0;
}

static void g_sha1_update(g_sha1 *c, const u8 *data, unsigned len)
{
    u32 had = c->count[0], at = (had >> 3) & 63, i = 0;
    if ((c->count[0] += len << 3) < had) c->count[1]++;
    c->count[1] += len >> 29;
    if (at + len > 63) {
        i = 64 - at;
        memcpy(c->buffer + at, data, i);
        g_sha1_transform(c->state, c->buffer);
        for (; i + 63 < len; i += 64) g_sha1_transform(c->state, data + i);
        at = 0;
    }
    memcpy(c->buffer + at, data + i, len - i);
}

static void g_sha1_final(u8 digest[20], g_sha1 *c)
{
    static const u8 pad[64] = { 0x80 };
    u8 bits[8];
    u32 at = (c->count[0] >> 3) & 63;
    int i;
    for (i = 0; i < 8; i++) bits[i] = (u8)(c->count[i < 4 ? 1 : 0] >> (3 - (i & 3)) * 8);
    g_sha1_update(c, pad, at < 56 ? 56 - at : 120 - at);
    g_sha1_update(c, bits, 8);
    if (digest) for (i = 0; i < 20; i++) digest[i] = (u8)(c->state[i >> 2] >> (3 - (i & 3)) * 8);
}

/* ------------------------------------------------------------------------------------------------- memory, strings, numbers */

static void *g_memccpy(void *d, const void *s, int c, size_t n)
{
    const u8 *end = (const u8 *)memchr(s, c, n);
    size_t take = end ? (size_t)(end - (const u8 *)s) + 1 : n;
    memcpy(d, s, take);
    return end ? (u8 *)d + take : NULL;
}

static void g_swab(const void *from, void *to, gssize n)
{
    const u8 *s = (const u8 *)from;
    u8 *d = (u8 *)to;
    for (; n > 1; n -= 2, s += 2, d += 2) {
        u8 a = s[0], b = s[1];
        d[0] = b;
        d[1] = a;
    }
}

static void *g_memset_explicit(void *d, int c, size_t n)
{
    volatile u8 *p = (volatile u8 *)d;
    while (n--) *p++ = (u8)c;
    return d;
}

static void g_memswap(void *a, void *b, size_t n)
{
    u8 *x = (u8 *)a, *y = (u8 *)b;
    for (; n--; x++, y++) {
        u8 t = *x;
        *x = *y;
        *y = t;
    }
}

static int g_ffsl(glong x)
{
    gulong v = (gulong)x;
    int n = 1;
    if (!v) return 0;
    for (; !(v & 1); v >>= 1) n++;
    return n;
}
static int g_ffsll(i64 x)
{
    u64 v = (u64)x;
    int n = 1;
    if (!v) return 0;
    for (; !(v & 1); v >>= 1) n++;
    return n;
}

/* strtoimax and strtoumax of the first n characters. */
static u64 strn_to(const char *s, char **end, int base, size_t n, bool is_signed)
{
    size_t have = 0;
    char *text, *e = NULL;
    u64 v;
    while (have < n && s[have]) have++;
    text = (char *)mg_alloc(have + 1);
    memcpy(text, s, have);
    text[have] = 0;
    v = is_signed ? (u64)LIBC(i64, "strtoimax", (const char *, char **, int))(text, &e, base) : LIBC(u64, "strtoumax", (const char *, char **, int))(text, &e, base);
    if (end) *end = (char *)s + (e - text);
    free(text);
    return v;
}
static i64 g_strntoimax(const char *s, char **end, int base, size_t n) { return (i64)strn_to(s, end, base, n, true); }
static u64 g_strntoumax(const char *s, char **end, int base, size_t n) { return strn_to(s, end, base, n, false); }

/* "seconds.microseconds" */
static const char *g_strtotimeval(const char *s, g_timeval *t)
{
    char *e;
    int digits = 0;
    glong usec = 0;
    t->tv_sec = (gtime)strtoul(s, &e, 10);
    if (*e == '.')
        for (e++; *e >= '0' && *e <= '9' && digits < 6; e++, digits++) usec = usec * 10 + (*e - '0');
    for (; digits < 6 && usec; digits++) usec *= 10;
    t->tv_usec = usec;
    return e;
}

/* getsubopt: the next "name" or "name=value" of a comma-separated list, which of the names it is, or -1. */
static int g_getsubopt(char **option, char *const *names, char **value)
{
    char *s = *option, *end;
    int i;
    *value = NULL;
    if (!s || !*s) return -1;
    end = s + strcspn(s, ",");
    if (*end) *end++ = 0;
    *option = end;
    if ((*value = strchr(s, '=')) != NULL) *(*value)++ = 0;
    for (i = 0; names[i]; i++)
        if (!strcmp(s, names[i])) return i;
    /* (Not one of them: all of it is given back.) */
    if (*value) (*value)[-1] = '=';
    *value = s;
    return -1;
}

/* basename and dirname into the caller's buffer, 32-bit Android's own: the length, or -1. */
static int path_part(const char *part, char *buf, size_t n)
{
    size_t len = strlen(part);
    if (!buf) return (int)len;
    if (len + 1 > n) {
        if (n) {
            memcpy(buf, part, n - 1);
            buf[n - 1] = 0;
        }
        return fail(GE_RANGE);
    }
    memcpy(buf, part, len + 1);
    return (int)len;
}
static int part_of(const char *name, const char *path, char *buf, size_t n)
{
    char *copy = mg_strdup(path ? path : "");
    int r = path_part(((char *(*)(char *))mg_bionic_find(name))(copy), buf, n);
    free(copy);
    return r;
}
static int g_basename_r(const char *path, char *buf, size_t n) { return part_of("basename", path, buf, n); }
static int g_dirname_r(const char *path, char *buf, size_t n) { return part_of("dirname", path, buf, n); }

/* ftok: a System V key of a file, though there is nothing System V here to use it with. */
static int g_ftok(const char *path, int id)
{
    u32 st[64];
    u64 dev = 0, ino = 0;
    memset(st, 0, sizeof(st));
    if (LIBC(int, "stat", (const char *, void *))(path, st)) return -1;
#if MG_GUEST_LP64
    memcpy(&dev, st, 8);
    memcpy(&ino, st + 2, 8);
#else
    memcpy(&dev, st, 8);
    memcpy(&ino, st + 24, 8);                  /* (st_ino, the last of 32-bit Android's struct stat: at 96) */
#endif
    return (int)((u32)id << 24 | ((u32)dev & 0xFF) << 16 | ((u32)ino & 0xFFFF));
}

/* BIND's base64 */
static const char k_b64[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
static int g_b64_ntop(const u8 *s, size_t n, char *out, size_t cap)
{
    size_t at = 0;
    for (; n; s += 3) {
        u32 v = (u32)s[0] << 16 | (n > 1 ? (u32)s[1] << 8 : 0) | (n > 2 ? s[2] : 0);
        if (at + 4 > cap) return -1;
        out[at++] = k_b64[v >> 18];
        out[at++] = k_b64[v >> 12 & 63];
        out[at++] = n > 1 ? k_b64[v >> 6 & 63] : '=';
        out[at++] = n > 2 ? k_b64[v & 63] : '=';
        n -= n < 3 ? n : 3;
    }
    if (at >= cap) return -1;
    out[at] = 0;
    return (int)at;
}
static int g_b64_pton(const char *s, u8 *out, size_t cap)
{
    u32 v = 0;
    int have = 0;
    size_t at = 0;
    for (; *s; s++) {
        const char *p;
        if (*s == ' ' || (*s >= 9 && *s <= 13)) continue;
        if (*s == '=') break;
        if (!(p = strchr(k_b64, *s))) return -1;
        v = v << 6 | (u32)(p - k_b64);
        if (++have == 4) {
            if (out && at + 3 > cap) return -1;
            if (out) {
                out[at] = (u8)(v >> 16);
                out[at + 1] = (u8)(v >> 8);
                out[at + 2] = (u8)v;
            }
            at += 3;
            v = 0;
            have = 0;
        }
    }
    if (have == 1 || (have && *s != '=')) return -1;
    if (have) {
        size_t more = (size_t)have - 1;
        if (out && at + more > cap) return -1;
        v <<= 6 * (4 - have);
        if (out) {
            out[at] = (u8)(v >> 16);
            if (more > 1) out[at + 1] = (u8)(v >> 8);
        }
        at += more;
        for (; *s; s++) if (*s != '=' && *s != ' ' && !(*s >= 9 && *s <= 13)) return -1;
    } else if (*s) {
        return -1;
    }
    return (int)at;
}

/* The words of nl_types.h: bionic has no message catalogues, only what a program asks for in their stead. */
static void *g_catopen(const char *name, int flag) { (void)name; (void)flag; return (void *)(mg_addr)-1; }
static char *g_catgets(void *cat, int set, int msg, const char *otherwise) { (void)cat; (void)set; (void)msg; return (char *)otherwise; }
static int g_catclose(void *cat) { (void)cat; return -1; }

/* ---------------------------------------------------------------------------------------------------------------- iconv */

/* bionic's: the Unicode encodings and ASCII, and "//TRANSLIT" and "//IGNORE" of what the one it goes to has not. */
enum { IC_ASCII, IC_UTF8, IC_UTF16LE, IC_UTF16BE, IC_UTF32LE, IC_UTF32BE };
typedef struct g_iconv { int from, to; bool ignore, translit; } g_iconv;

static bool iconv_name(const char *s, int *what, bool *ignore, bool *translit)
{
    static const struct { const char *name; int what; } k[] = {
        { "ascii", IC_ASCII }, { "usascii", IC_ASCII }, { "ansix341968", IC_ASCII }, { "646", IC_ASCII }, { "utf8", IC_UTF8 }, { "utf16le", IC_UTF16LE }, { "utf16be", IC_UTF16BE },
        { "utf16", IC_UTF16LE }, { "utf32le", IC_UTF32LE }, { "utf32be", IC_UTF32BE }, { "utf32", IC_UTF32LE }, { "wchart", IC_UTF32LE } };
    char plain[24];
    size_t n = 0, i;
    const char *more = strstr(s, "//");
    for (; *s && s != more; s++) {
        char c = *s >= 'A' && *s <= 'Z' ? (char)(*s + 32) : *s;
        if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9'))) continue;
        if (n + 1 >= sizeof(plain)) return false;
        plain[n++] = c;
    }
    plain[n] = 0;
    for (; more; more = strstr(more + 2, "//")) {
        if (!strncmp(more, "//IGNORE", 8)) *ignore = true;
        else if (!strncmp(more, "//TRANSLIT", 10)) *translit = true;
        else return false;
    }
    for (i = 0; i < MG_COUNT(k); i++)
        if (!strcmp(k[i].name, plain)) {
            *what = k[i].what;
            return true;
        }
    return false;
}

static void *g_iconv_open(const char *to, const char *from)
{
    g_iconv *c = (g_iconv *)mg_alloc(sizeof(*c));
    bool unused = false;
    memset(c, 0, sizeof(*c));
    if (!to || !from || !iconv_name(to, &c->to, &c->ignore, &c->translit) || !iconv_name(from, &c->from, &unused, &unused)) {
        free(c);
        mg_set_errno(GE_INVAL);
        return (void *)(mg_addr)-1;
    }
    return c;
}
static int g_iconv_close(void *cd)
{
    if (!cd || cd == (void *)(mg_addr)-1) return fail(GE_BADF);
    free(cd);
    return 0;
}

/* One character of the n bytes at s: how many it takes; 0 for one cut short, -1 for none of the encoding. */
static int iconv_get(int from, const u8 *s, size_t n, u32 *out)
{
    u32 c;
    int len, i;
    switch (from) {
    case IC_ASCII:
        if (s[0] > 0x7F) return -1;
        *out = s[0];
        return 1;
    case IC_UTF8:
        c = s[0];
        if (c < 0x80) { *out = c; return 1; }
        len = c >= 0xF0 && c < 0xF5 ? 4 : c >= 0xE0 && c < 0xF0 ? 3 : c >= 0xC2 && c < 0xE0 ? 2 : -1;
        if (len < 0) return -1;
        c &= 0x7Fu >> len;
        for (i = 1; i < len; i++) {
            if ((size_t)i >= n) return 0;
            if ((s[i] & 0xC0) != 0x80) return -1;
            c = c << 6 | (s[i] & 0x3Fu);
        }
        if ((len == 3 && c < 0x800) || (len == 4 && (c < 0x10000 || c > 0x10FFFF)) || (c >= 0xD800 && c < 0xE000)) return -1;
        *out = c;
        return len;
    case IC_UTF16LE:
    case IC_UTF16BE: {
        const int hi = from == IC_UTF16LE ? 1 : 0, lo = 1 - hi;
        u32 d;
        if (n < 2) return 0;
        c = (u32)s[hi] << 8 | s[lo];
        if (c >= 0xDC00 && c < 0xE000) return -1;
        if (c < 0xD800 || c >= 0xE000) { *out = c; return 2; }
        if (n < 4) return 0;
        d = (u32)s[2 + hi] << 8 | s[2 + lo];
        if (d < 0xDC00 || d >= 0xE000) return -1;
        *out = 0x10000 + ((c - 0xD800) << 10) + (d - 0xDC00);
        return 4;
    }
    default:
        if (n < 4) return 0;
        c = from == IC_UTF32LE ? (u32)s[3] << 24 | (u32)s[2] << 16 | (u32)s[1] << 8 | s[0] : (u32)s[0] << 24 | (u32)s[1] << 16 | (u32)s[2] << 8 | s[3];
        if (c > 0x10FFFF || (c >= 0xD800 && c < 0xE000)) return -1;
        *out = c;
        return 4;
    }
}
/* And one put: its bytes, at most 4; 0 where the encoding has none. */
static int iconv_put(int to, u32 c, u8 *d)
{
    switch (to) {
    case IC_ASCII:
        if (c > 0x7F) return 0;
        d[0] = (u8)c;
        return 1;
    case IC_UTF8:
        if (c < 0x80) { d[0] = (u8)c; return 1; }
        if (c < 0x800) { d[0] = (u8)(0xC0 | c >> 6); d[1] = (u8)(0x80 | (c & 63)); return 2; }
        if (c < 0x10000) { d[0] = (u8)(0xE0 | c >> 12); d[1] = (u8)(0x80 | (c >> 6 & 63)); d[2] = (u8)(0x80 | (c & 63)); return 3; }
        d[0] = (u8)(0xF0 | c >> 18); d[1] = (u8)(0x80 | (c >> 12 & 63)); d[2] = (u8)(0x80 | (c >> 6 & 63)); d[3] = (u8)(0x80 | (c & 63));
        return 4;
    case IC_UTF16LE:
    case IC_UTF16BE: {
        const int hi = to == IC_UTF16LE ? 1 : 0, lo = 1 - hi;
        u32 a = c, b = 0;
        if (c >= 0x10000) {
            a = 0xD800 + ((c - 0x10000) >> 10);
            b = 0xDC00 + ((c - 0x10000) & 0x3FF);
            d[2 + hi] = (u8)(b >> 8);
            d[2 + lo] = (u8)b;
        }
        d[hi] = (u8)(a >> 8);
        d[lo] = (u8)a;
        return b ? 4 : 2;
    }
    default: {
        int i;
        for (i = 0; i < 4; i++) d[to == IC_UTF32LE ? i : 3 - i] = (u8)(c >> 8 * i);
        return 4;
    }
    }
}

static size_t g_iconv_fn(void *cd, char **in, size_t *in_left, char **out, size_t *out_left)
{
    const g_iconv *c = (const g_iconv *)cd;
    size_t changed = 0;
    if (!cd || cd == (void *)(mg_addr)-1) return (size_t)fail(GE_BADF);
    if (!in || !*in) return 0;                     /* (no shift state to go back to) */
    while (*in_left) {
        u32 ch = 0;
        u8 d[4];
        int took = iconv_get(c->from, (const u8 *)*in, *in_left, &ch), n;
        if (took < 0) {
            if (!c->ignore) return (size_t)fail(GE_ILSEQ);
            (*in)++;
            (*in_left)--;
            changed++;
            continue;
        }
        if (!took) return (size_t)fail(GE_INVAL);
        n = iconv_put(c->to, ch, d);
        if (!n && c->translit) {
            d[0] = '?';
            n = 1;
            changed++;
        } else if (!n && c->ignore) {
            *in += took;
            *in_left -= (size_t)took;
            changed++;
            continue;
        } else if (!n) {
            return (size_t)fail(GE_ILSEQ);
        }
        if ((size_t)n > *out_left) return (size_t)fail(GE_2BIG);
        memcpy(*out, d, (size_t)n);
        *out += n;
        *out_left -= (size_t)n;
        *in += took;
        *in_left -= (size_t)took;
    }
    return changed;
}

/* ----------------------------------------------------------------------------------------------------------- search.h's tables */

typedef struct g_entry { char *key; void *data; } g_entry;
typedef struct g_hnode { struct g_hnode *next; g_entry e; } g_hnode;
/* The caller's struct hsearch_data: a pointer to the table, how many it was made for, how many there are. */
typedef struct g_hsearch { g_hnode **table; size_t size, filled; } g_hsearch;
static g_hsearch g_htable;

static int g_hcreate_r(size_t n, g_hsearch *h)
{
    size_t size = 16;
    if (h->table) return 0;
    if (n > (size_t)-1 / sizeof(*h->table) / 4) { mg_set_errno(GE_NOMEM); return 0; }
    while (size < n) size *= 2;
    h->table = (g_hnode **)calloc(size, sizeof(*h->table));
    if (!h->table) { mg_set_errno(GE_NOMEM); return 0; }
    h->size = size;
    h->filled = 0;
    return 1;
}
static void g_hdestroy_r(g_hsearch *h)
{
    size_t i;
    if (!h || !h->table) return;
    for (i = 0; i < h->size; i++) {
        g_hnode *n = h->table[i], *next;
        for (; n; n = next) {
            next = n->next;
            free(n);
        }
    }
    free(h->table);
    h->table = NULL;
}
static int g_hsearch_r(g_entry e, int enter, g_entry **found, g_hsearch *h)
{
    u32 v = 5381;
    const char *p;
    g_hnode **at, *n;
    *found = NULL;
    if (!h->table) { mg_set_errno(GE_SRCH); return 0; }
    for (p = e.key; *p; p++) v = v * 33 + (u8)*p;
    at = &h->table[v & (h->size - 1)];
    for (n = *at; n; n = n->next)
        if (!strcmp(n->e.key, e.key)) { *found = &n->e; return 1; }
    if (!enter) { mg_set_errno(GE_SRCH); return 0; }
    n = (g_hnode *)malloc(sizeof(*n));
    if (!n) { mg_set_errno(GE_NOMEM); return 0; }
    n->e = e;
    n->next = *at;
    *at = n;
    h->filled++;
    *found = &n->e;
    return 1;
}
static int g_hcreate(size_t n) { return g_hcreate_r(n, &g_htable); }
static void g_hdestroy(void) { g_hdestroy_r(&g_htable); }
static g_entry *g_hsearch_fn(g_entry e, int enter)
{
    g_entry *found;
    g_hsearch_r(e, enter, &found, &g_htable);
    return found;
}

/* ----------------------------------------------------------------------------------------------------------------- glob */

typedef struct g_glob {
    size_t pathc, matchc, offs;
    int flags;
    char **pathv;
    mg_addr errfunc, closedir, readdir, opendir, lstat, stat;
} g_glob;
#define GLOB_APPEND 0x0001
#define GLOB_DOOFFS 0x0002
#define GLOB_ERR 0x0004
#define GLOB_MARK 0x0008
#define GLOB_NOCHECK 0x0010
#define GLOB_NOSORT 0x0020
#define GLOB_BRACE 0x0080
#define GLOB_MAGCHAR 0x0100
#define GLOB_NOMAGIC 0x0200
#define GLOB_NOESCAPE 0x2000
#define GLOB_NOSPACE (-1)
#define GLOB_ABORTED (-2)
#define GLOB_NOMATCH (-3)

static bool glob_magic(const char *p, size_t n, bool escapes)
{
    size_t i;
    for (i = 0; i < n; i++) {
        if (escapes && p[i] == '\\' && i + 1 < n) i++;
        else if (p[i] == '*' || p[i] == '?' || p[i] == '[') return true;
    }
    return false;
}

static int glob_add(g_glob *g, const char *path)
{
    const size_t offs = (g->flags & GLOB_DOOFFS) ? g->offs : 0;
    char **v = (char **)mg_g_realloc(g->pathv, (offs + g->pathc + 2) * sizeof(char *));
    size_t i;
    if (!v) return GLOB_NOSPACE;
    if (!g->pathv) for (i = 0; i < offs; i++) v[i] = NULL;
    g->pathv = v;
    if (!(v[offs + g->pathc] = mg_g_strdup(path))) return GLOB_NOSPACE;
    v[offs + ++g->pathc] = NULL;
    g->matchc++;
    return 0;
}

/* Where the path so far is `done` (its folder's name with a slash after it, or empty) and the pattern goes on with `rest`. */
static int glob_walk(g_glob *g, const char *done, const char *rest)
{
    const bool escapes = !(g->flags & GLOB_NOESCAPE);
    size_t n;
    u32 st[64];
    char *part, *path;
    int r = 0;
    if (!*rest) {
        const size_t len = strlen(done);
        u32 mode;
        memset(st, 0, sizeof(st));
        if (!len || LIBC(int, "lstat", (const char *, void *))(done, st)) return 0;
#if MG_GUEST_LP64
        mode = MG_ARCH_ARM64 ? st[4] : st[6];
#else
        mode = st[4];
#endif
        if ((g->flags & GLOB_MARK) && (mode & 0170000) == 0040000 && done[len - 1] != '/') {
            path = mg_sprintf("%s/", done);
            r = glob_add(g, path);
            free(path);
            return r;
        }
        return glob_add(g, done);
    }
    for (n = 0; rest[n] == '/'; n++) { }
    if (n) {
        path = mg_sprintf("%s%.*s", done, (int)n, rest);
        r = glob_walk(g, path, rest + n);
        free(path);
        return r;
    }
    n = strcspn(rest, "/");
    if (!glob_magic(rest, n, escapes)) {
        size_t i, k = 0;
        part = (char *)mg_alloc(n + 1);
        for (i = 0; i < n; i++) {
            if (escapes && rest[i] == '\\' && i + 1 < n) i++;
            part[k++] = rest[i];
        }
        part[k] = 0;
        path = mg_sprintf("%s%s", done, part);
        r = glob_walk(g, path, rest + n);
        free(path);
        free(part);
        return r;
    }
    g->flags |= GLOB_MAGCHAR;
    part = mg_sprintf("%.*s", (int)n, rest);
    {
        void *dir = LIBC(void *, "opendir", (const char *))(*done ? done : ".");
        u8 *e;
        if (!dir) {
            const int why = *mg_errno_ptr();
            free(part);
            if (why == GE_NOTDIR || why == GE_NOENT) return 0;
            if ((g->errfunc && MG_GFN(int (*)(const char *, int), g->errfunc)(done, why)) || (g->flags & GLOB_ERR)) return GLOB_ABORTED;
            return 0;
        }
        while (!r && (e = LIBC(u8 *, "readdir", (void *))(dir)) != NULL) {
            const char *name = (const char *)e + 19;                    /* (struct dirent: d_ino, d_off, d_reclen, d_type, d_name) */
            if (name[0] == '.' && part[0] != '.') continue;
            if (LIBC(int, "fnmatch", (const char *, const char *, int))(part, name, escapes ? 0 : 1)) continue;
            path = mg_sprintf("%s%s", done, name);
            r = glob_walk(g, path, rest + n);
            free(path);
        }
        LIBC(int, "closedir", (void *))(dir);
    }
    free(part);
    return r;
}

/* "{a,b}": the pattern with each of them in turn. */
static int glob_braces(g_glob *g, const char *p)
{
    const char *open = strchr(p, '{'), *end, *from, *at;
    int depth = 0, r = 0;
    if (!(g->flags & GLOB_BRACE) || !open || !strcmp(p, "{}")) return glob_walk(g, "", p);
    for (end = open; *end; end++) {
        if (*end == '{') depth++;
        else if (*end == '}' && !--depth) break;
    }
    if (!*end) return glob_walk(g, "", p);
    for (from = at = open + 1, depth = 0; !r; at++) {
        if (*at == '{') depth++;
        else if (*at == '}' && at != end) depth--;
        else if (at == end || (*at == ',' && !depth)) {
            char *one = mg_sprintf("%.*s%.*s%s", (int)(open - p), p, (int)(at - from), from, end + 1);
            r = glob_braces(g, one);
            free(one);
            from = at + 1;
            if (at == end) break;
        }
    }
    return r;
}

static int glob_order(const void *a, const void *b) { return strcmp(*(char *const *)a, *(char *const *)b); }

static int g_glob_fn(const char *pattern, int flags, mg_addr errfunc, g_glob *g)
{
    size_t before, offs;
    int r;
    if (!(flags & GLOB_APPEND)) {
        g->pathc = 0;
        g->pathv = NULL;
        if (!(flags & GLOB_DOOFFS)) g->offs = 0;
    }
    g->flags = flags & ~GLOB_MAGCHAR;
    g->errfunc = errfunc;
    g->matchc = 0;
    before = g->pathc;
    offs = (flags & GLOB_DOOFFS) ? g->offs : 0;
    if ((r = glob_braces(g, pattern)) != 0) return r;
    if (g->pathc == before) {
        if ((flags & GLOB_NOCHECK) || ((flags & GLOB_NOMAGIC) && !(g->flags & GLOB_MAGCHAR))) {
            r = glob_add(g, pattern);
            g->matchc = 0;
            return r;
        }
        return GLOB_NOMATCH;
    }
    if (!(flags & GLOB_NOSORT)) qsort(g->pathv + offs + before, g->pathc - before, sizeof(char *), glob_order);
    return 0;
}

static void g_globfree(g_glob *g)
{
    const size_t offs = (g->flags & GLOB_DOOFFS) ? g->offs : 0;
    size_t i;
    if (!g->pathv) return;
    for (i = 0; i < g->pathc; i++) mg_g_free(g->pathv[offs + i]);
    mg_g_free(g->pathv);
    g->pathv = NULL;
    g->pathc = 0;
}

/* --------------------------------------------------------------------------------------- err.h, error.h, a signal's words */

static u32 g_error_message_count;
static i32 g_error_one_per_line;
static mg_addr g_error_print_progname;

static void to_stderr(const char *text) { LIBC(int, "fputs", (const char *, void *))(text, *(void **)mg_bionic_find("stderr")); }

/* "program: the message: what errno means"; `e` -1 for no errno. */
static void err_say(int e, const char *fmt, va_list ap)
{
    char *line;
    char text[1024] = "";
    if (fmt) vsnprintf(text, sizeof(text), fmt, ap);
    line = mg_sprintf("%s: %s%s%s\n", LIBC(const char *, "getprogname", (void))(), text, fmt && e >= 0 ? ": " : "", e >= 0 ? LIBC(char *, "strerror", (int))(e) : "");
    to_stderr(line);
    free(line);
}
static void leave(int status) { LIBC(void, "exit", (int))(status); }

static void g_verr(int status, const char *fmt, va_list ap) { err_say(*mg_errno_ptr(), fmt, ap); leave(status); }
static void g_verrx(int status, const char *fmt, va_list ap) { err_say(-1, fmt, ap); leave(status); }
static void g_vwarn(const char *fmt, va_list ap) { err_say(*mg_errno_ptr(), fmt, ap); }
static void g_vwarnx(const char *fmt, va_list ap) { err_say(-1, fmt, ap); }
static void g_err(int status, const char *fmt, ...) { va_list ap; va_start(ap, fmt); g_verr(status, fmt, ap); va_end(ap); }
static void g_errx(int status, const char *fmt, ...) { va_list ap; va_start(ap, fmt); g_verrx(status, fmt, ap); va_end(ap); }
static void g_warn(const char *fmt, ...) { va_list ap; va_start(ap, fmt); g_vwarn(fmt, ap); va_end(ap); }
static void g_warnx(const char *fmt, ...) { va_list ap; va_start(ap, fmt); g_vwarnx(fmt, ap); va_end(ap); }

static void error_say(int status, int e, const char *file, unsigned line, const char *fmt, va_list ap)
{
    char text[1024], *all, where[300] = "";
    vsnprintf(text, sizeof(text), fmt, ap);
    if (file) snprintf(where, sizeof(where), "%s:%u: ", file, line);
    LIBC(int, "fflush", (void *))(*(void **)mg_bionic_find("stdout"));
    if (g_error_print_progname) MG_GFN(void (*)(void), g_error_print_progname)();
    all = mg_sprintf("%s%s%s%s%s%s\n", g_error_print_progname ? "" : LIBC(const char *, "getprogname", (void))(), g_error_print_progname ? "" : file ? ":" : ": ", where, text,
                     e ? ": " : "", e ? LIBC(char *, "strerror", (int))(e) : "");
    to_stderr(all);
    free(all);
    g_error_message_count++;
    if (status) leave(status);
}
static void g_error(int status, int e, const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    error_say(status, e, NULL, 0, fmt, ap);
    va_end(ap);
}
static void g_error_at_line(int status, int e, const char *file, unsigned line, const char *fmt, ...)
{
    static const char *last_file;
    static unsigned last_line;
    va_list ap;
    if (g_error_one_per_line) {
        if (last_line == line && last_file && file && !strcmp(last_file, file)) return;
        last_file = file;
        last_line = line;
    }
    va_start(ap, fmt);
    error_say(status, e, file, line, fmt, ap);
    va_end(ap);
}

#define NSIG_NAMES 65
static const char *const g_sys_signame[NSIG_NAMES] = {
    NULL, "HUP", "INT", "QUIT", "ILL", "TRAP", "ABRT", "BUS", "FPE", "KILL", "USR1", "SEGV", "USR2", "PIPE", "ALRM", "TERM", "STKFLT", "CHLD", "CONT", "STOP", "TSTP", "TTIN", "TTOU",
    "URG", "XCPU", "XFSZ", "VTALRM", "PROF", "WINCH", "IO", "PWR", "SYS" };
static const char *const g_sys_siglist[NSIG_NAMES] = {
    NULL, "Hangup", "Interrupt", "Quit", "Illegal instruction", "Trap", "Aborted", "Bus error", "Floating point exception", "Killed", "User signal 1", "Segmentation fault", "User signal 2",
    "Broken pipe", "Alarm clock", "Terminated", "Stack fault", "Child exited", "Continue", "Stopped (signal)", "Stopped", "Stopped (tty input)", "Stopped (tty output)",
    "Urgent I/O condition", "CPU time limit exceeded", "File size limit exceeded", "Virtual timer expired", "Profiling timer expired", "Window size changed", "I/O possible", "Power failure",
    "Bad system call" };
static void g_psignal(int sig, const char *s)
{
    char *line = mg_sprintf("%s%s%s\n", s && *s ? s : "", s && *s ? ": " : "", LIBC(char *, "strsignal", (int))(sig));
    to_stderr(line);
    free(line);
}
static void g_psiginfo(const i32 *info, const char *s) { g_psignal(info[0], s); }

/* --------------------------------------------------------------------------------------------------------- signals, the rest */

/*
 * A signal set of 64 signals, which 32-bit Android has beside its sigset_t of 32 (sigset64_t, API 28), and what takes one: on the calls by number, whose
 * sets are 64 bits wide on every ABI. On the 64-bit ones the two are the same type, and these the plain functions.
 */
static int g_sigemptyset64(u64 *s) { if (!s) return fail(GE_INVAL); *s = 0; return 0; }
static int g_sigfillset64(u64 *s) { if (!s) return fail(GE_INVAL); *s = ~(u64)0; return 0; }
static int g_sigaddset64(u64 *s, int n) { if (!s || n < 1 || n > 64) return fail(GE_INVAL); *s |= 1ull << (n - 1); return 0; }
static int g_sigdelset64(u64 *s, int n) { if (!s || n < 1 || n > 64) return fail(GE_INVAL); *s &= ~(1ull << (n - 1)); return 0; }
static int g_sigismember64(const u64 *s, int n) { if (!s || n < 1 || n > 64) return fail(GE_INVAL); return (int)(*s >> (n - 1) & 1); }
#if !MG_GUEST_LP64
typedef struct g_sigaction64 { mg_addr handler; i32 flags; mg_addr restorer; u64 mask; } g_sigaction64;
typedef struct g_sigaction32 { mg_addr handler; gulong mask; i32 flags; mg_addr restorer; } g_sigaction32;
static int g_sigaction64_fn(int sig, const g_sigaction64 *a, g_sigaction64 *old)
{
    g_sigaction32 in, was;
    int r;
    if (a) {
        in.handler = a->handler;
        in.mask = (gulong)a->mask;
        in.flags = a->flags;
        in.restorer = a->restorer;
    }
    r = LIBC(int, "sigaction", (int, const void *, void *))(sig, a ? &in : NULL, old ? &was : NULL);
    if (!r && old) {
        old->handler = was.handler;
        old->flags = was.flags;
        old->restorer = was.restorer;
        old->mask = was.mask;
    }
    return r;
}
#endif

/* A signal of the set waited for, this long; what siginfo_t says of it: the signal, errno, the code, the sender's pid and uid. */
static int wait_signal(u64 mask, i32 *info, const g_timespec *rel)
{
    mg_gthread *t = mg_gthread_self();
    const u64 end = rel ? mg_time_monotonic_ns() + (u64)rel->tv_sec * 1000000000ull + (u64)rel->tv_nsec : 0;
    i32 got[4];
    if (rel && (rel->tv_nsec < 0 || rel->tv_nsec > 999999999)) return fail(GE_INVAL);
    for (;;) {
        const i32 park = t->sig_park;
        u64 now;
        if (mg_signal_take(mask, got)) {
            if (info) {
                memset(info, 0, 128);
                info[0] = got[0];
                info[2] = got[1];
                info[MG_GUEST_LP64 ? 4 : 3] = got[2];
                info[MG_GUEST_LP64 ? 5 : 4] = got[3];
            }
            return got[0];
        }
        if (mg_signals_ready(t)) {
            mg_signals_check();
            return fail(GE_INTR);
        }
        now = rel ? mg_time_monotonic_ns() : 0;
        if (rel && now >= end) return fail(GE_AGAIN);
        mg_atomic_xchg(&t->waiting, mg_process_waits_as(t));
        if (!mg_signal_waiting(mask)) {
            mg_thread_wait_say("sigtimedwait");
            mg_futex_wait(&t->sig_park, park, rel ? end - now : 0);
        }
        mg_atomic_xchg(&t->waiting, 0);
    }
}
static int g_sigtimedwait64(const u64 *set, i32 *info, const g_timespec *rel) { return wait_signal(*set, info, rel); }
static int g_sigwaitinfo64(const u64 *set, i32 *info) { return wait_signal(*set, info, NULL); }
static int g_sigtimedwait(const gulong *set, i32 *info, const g_timespec *rel) { return wait_signal((u64)*set, info, rel); }
static int g_sigwaitinfo(const gulong *set, i32 *info) { return wait_signal((u64)*set, info, NULL); }
static int g_sigwait64(const u64 *set, int *sig)
{
    int r;
    do r = wait_signal(*set, NULL, NULL);
    while (r < 0 && *mg_errno_ptr() == GE_INTR);
    if (r < 0) return *mg_errno_ptr();
    *sig = r;
    return 0;
}

#define SIG_BLOCK_ 0
#define SIG_UNBLOCK_ 1
#define SIG_SETMASK_ 2
#define G_SA_RESTART 0x10000000
static int mask_of(int how, u64 set, u64 *old)
{
#if MG_GUEST_LP64
    return LIBC(int, "sigprocmask", (int, const u64 *, u64 *))(how, &set, old);
#else
    return (int)LIBC(long, "syscall", (long, long, const u64 *, u64 *, long))(175, how, &set, old, 8);
#endif
}
#if !MG_GUEST_LP64
static int g_sigprocmask64(int how, const u64 *set, u64 *old) { return (int)LIBC(long, "syscall", (long, long, const u64 *, u64 *, long))(175, how, set, old, 8); }
static int g_pthread_sigmask64(int how, const u64 *set, u64 *old)
{
    const int was = *mg_errno_ptr(), r = g_sigprocmask64(how, set, old) ? *mg_errno_ptr() : 0;
    mg_set_errno(was);
    return r;
}
/* (Those that hold a mask for a wait: the wait's plain form between the mask's change and its going back, the ones past 32 with it.) */
static int g_sigpending64(u64 *set)
{
    gulong low = 0;
    const int r = LIBC(int, "sigpending", (gulong *))(&low);
    *set = low;
    return r;
}
static int masked_begin(const u64 *mask, u64 *was) { return mask ? mask_of(SIG_SETMASK_, *mask, was) : 0; }
static int masked_end(const u64 *mask, const u64 *was, int r)
{
    const int e = *mg_errno_ptr();
    if (mask) mask_of(SIG_SETMASK_, *was, NULL);
    mg_set_errno(e);
    return r;
}
static int g_sigsuspend64(const u64 *mask)
{
    gulong low = (gulong)*mask;
    return LIBC(int, "sigsuspend", (const gulong *))(&low);
}
static int g_ppoll64(void *fds, gulong n, const g_timespec *rel, const u64 *mask)
{
    u64 was = 0;
    if (masked_begin(mask, &was)) return -1;
    return masked_end(mask, &was, LIBC(int, "ppoll", (void *, gulong, const g_timespec *, const void *))(fds, n, rel, NULL));
}
static int g_pselect64(int n, void *r, void *w, void *e, const g_timespec *rel, const u64 *mask)
{
    u64 was = 0;
    if (masked_begin(mask, &was)) return -1;
    return masked_end(mask, &was, LIBC(int, "pselect", (int, void *, void *, void *, const g_timespec *, const void *))(n, r, w, e, rel, NULL));
}
static int g_epoll_pwait64(int fd, void *events, int n, int ms, const u64 *mask)
{
    u64 was = 0;
    if (masked_begin(mask, &was)) return -1;
    return masked_end(mask, &was, LIBC(int, "epoll_pwait", (int, void *, int, int, const void *))(fd, events, n, ms, NULL));
}
static int g_signalfd64(int fd, const u64 *set, int flags)
{
    gulong low = (gulong)*set;
    return LIBC(int, "signalfd", (int, const gulong *, int))(fd, &low, flags);
}
#else
/* (One set for all 64 signals: Android gives the plain functions these names too.) */
static int g_sigaction64_fn(int sig, const void *a, void *old) { return LIBC(int, "sigaction", (int, const void *, void *))(sig, a, old); }
static int g_sigprocmask64(int how, const u64 *set, u64 *old) { return LIBC(int, "sigprocmask", (int, const u64 *, u64 *))(how, set, old); }
static int g_pthread_sigmask64(int how, const u64 *set, u64 *old) { return LIBC(int, "pthread_sigmask", (int, const u64 *, u64 *))(how, set, old); }
static int g_sigpending64(u64 *set) { return LIBC(int, "sigpending", (u64 *))(set); }
static int g_sigsuspend64(const u64 *mask) { return LIBC(int, "sigsuspend", (const u64 *))(mask); }
static int g_ppoll64(void *fds, gulong n, const g_timespec *rel, const u64 *mask) { return LIBC(int, "ppoll", (void *, gulong, const g_timespec *, const void *))(fds, n, rel, mask); }
static int g_pselect64(int n, void *r, void *w, void *e, const g_timespec *rel, const u64 *mask)
{
    return LIBC(int, "pselect", (int, void *, void *, void *, const g_timespec *, const void *))(n, r, w, e, rel, mask);
}
static int g_epoll_pwait64(int fd, void *events, int n, int ms, const u64 *mask) { return LIBC(int, "epoll_pwait", (int, void *, int, int, const void *))(fd, events, n, ms, mask); }
static int g_signalfd64(int fd, const u64 *set, int flags) { return LIBC(int, "signalfd", (int, const u64 *, int))(fd, set, flags); }
#endif

/* BSD's and System V's, over those. */
static int g_sigblock(int mask) { u64 old = 0; return mask_of(SIG_BLOCK_, (u32)mask, &old) ? -1 : (int)old; }
static int g_sigsetmask(int mask) { u64 old = 0; return mask_of(SIG_SETMASK_, (u32)mask, &old) ? -1 : (int)old; }
static int one_signal(int how, int sig) { return sig < 1 || sig > 64 ? fail(GE_INVAL) : mask_of(how, 1ull << (sig - 1), NULL); }
static int g_sighold(int sig) { return one_signal(SIG_BLOCK_, sig); }
static int g_sigrelse(int sig) { return one_signal(SIG_UNBLOCK_, sig); }
static int g_sigignore(int sig) { return LIBC(mg_addr, "signal", (int, mg_addr))(sig, 1) == (mg_addr)-1 ? -1 : 0; }
static int g_sigpause(int sig)
{
    u64 now = 0;
    gulong low;
    if (sig < 1 || sig > 64) return fail(GE_INVAL);
    if (mask_of(SIG_BLOCK_, 0, &now)) return -1;
    low = (gulong)(now & ~(1ull << (sig - 1)));
    return LIBC(int, "sigsuspend", (const gulong *))(&low);
}
static mg_addr g_sigset(int sig, mg_addr handler)
{
    u64 now = 0;
    mg_addr was = 0;
    bool held;
    if (sig < 1 || sig > 64) { mg_set_errno(GE_INVAL); return (mg_addr)-1; }
    if (mask_of(SIG_BLOCK_, handler == 2 ? 1ull << (sig - 1) : 0, &now)) return (mg_addr)-1;
    held = (now >> (sig - 1) & 1) != 0;
    if (handler == 2) {                            /* SIG_HOLD */
        was = LIBC(mg_addr, "signal", (int, mg_addr))(sig, 0);
        LIBC(mg_addr, "signal", (int, mg_addr))(sig, was);
    } else {
        was = LIBC(mg_addr, "signal", (int, mg_addr))(sig, handler);
        if (was != (mg_addr)-1) mask_of(SIG_UNBLOCK_, 1ull << (sig - 1), NULL);
    }
    return held ? 2 : was;
}
static int g_siginterrupt(int sig, int interrupts)
{
    glong a[8 + 32 / sizeof(glong)];
    i32 *flags;
    memset(a, 0, sizeof(a));
    if (LIBC(int, "sigaction", (int, const void *, void *))(sig, NULL, a)) return -1;
    flags = MG_GUEST_LP64 ? (i32 *)a : (i32 *)a + 2;                    /* (sa_flags: first on the 64-bit ABIs, after the mask on the others) */
    if (interrupts) *flags &= ~G_SA_RESTART;
    else *flags |= G_SA_RESTART;
    return LIBC(int, "sigaction", (int, const void *, void *))(sig, a, NULL);
}

/* ------------------------------------------------------------------------------------------- terminals, of which there are few */

typedef struct g_termios { u32 iflag, oflag, cflag, lflag; u8 line, cc[19]; } g_termios;
#define G_CBAUD 0010017u
static u32 g_cfgetspeed(const g_termios *t) { return t->cflag & G_CBAUD; }
static int g_cfsetspeed(g_termios *t, u32 speed)
{
    if (speed & ~G_CBAUD) return fail(GE_INVAL);
    t->cflag = (t->cflag & ~G_CBAUD) | speed;
    return 0;
}
static void g_cfmakeraw(g_termios *t)
{
    t->iflag &= ~(0001u | 0002u | 0010u | 0040u | 0100u | 0200u | 0400u | 02000u);     /* IGNBRK BRKINT PARMRK ISTRIP INLCR IGNCR ICRNL IXON */
    t->oflag &= ~0001u;                                                                /* OPOST */
    t->lflag &= ~(0010u | 0100u | 0002u | 0001u | 0100000u);                           /* ECHO ECHONL ICANON ISIG IEXTEN */
    t->cflag = (t->cflag & ~(0060u | 0400u)) | 0060u;                                  /* CSIZE PARENB; CS8 */
}
static int tty_ioctl(int fd, unsigned what, void *arg) { return LIBC(int, "ioctl", (int, unsigned, void *))(fd, what, arg); }
static int g_tcflush(int fd, int queue) { return tty_ioctl(fd, 0x540B, (void *)(mg_addr)(u32)queue); }
static int g_tcflow(int fd, int action) { return tty_ioctl(fd, 0x540A, (void *)(mg_addr)(u32)action); }
static int g_tcgetpgrp(int fd) { int pid = -1; return tty_ioctl(fd, 0x540F, &pid) ? -1 : pid; }
static int g_tcsetpgrp(int fd, int pid) { return tty_ioctl(fd, 0x5410, &pid); }
static int g_tcgetsid(int fd) { int sid = -1; return tty_ioctl(fd, 0x5429, &sid) ? -1 : sid; }

static int g_ttyname_r(int fd, char *buf, size_t n)
{
    char link[32], path[128];
    gssize len;
    if (!buf) return mg_set_errno(GE_INVAL), GE_INVAL;
    if (!LIBC(int, "isatty", (int))(fd)) return *mg_errno_ptr();
    snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
    len = LIBC(gssize, "readlink", (const char *, char *, size_t))(link, path, sizeof(path) - 1);
    if (len < 0) return *mg_errno_ptr();
    path[len] = 0;
    if ((size_t)len + 1 > n) return mg_set_errno(GE_RANGE), GE_RANGE;
    memcpy(buf, path, (size_t)len + 1);
    return 0;
}
static char *g_ttyname(int fd)
{
    static char name[128];
    return g_ttyname_r(fd, name, sizeof(name)) ? NULL : name;
}
static char *g_ctermid(char *s)
{
    static char name[] = "/dev/tty";
    return s ? strcpy(s, name) : name;
}
static int g_login_tty(int fd)
{
    int i;
    LIBC(int, "setsid", (void))();
    if (tty_ioctl(fd, 0x540E, NULL)) return -1;
    for (i = 0; i < 3; i++) LIBC(int, "dup2", (int, int))(fd, i);
    if (fd > 2) LIBC(int, "close", (int))(fd);
    return 0;
}

/* ------------------------------------------------------------------------------------------------------ files, the rest */

static int g_truncate64(const char *path, i64 size)
{
    int fd = LIBC(int, "open", (const char *, int, int))(path, 1 | 04000, 0), r, e;
    if (fd < 0) return *mg_errno_ptr() == GE_NXIO ? fail(GE_INVAL) : -1;
    r = LIBC(int, "ftruncate64", (int, i64))(fd, size);
    e = *mg_errno_ptr();
    LIBC(int, "close", (int))(fd);
    mg_set_errno(e);
    return r;
}

/* fchdir: the folder a descriptor is of, by its name. */
static int g_fchdir(int fd)
{
    char link[32], path[4096];
    gssize n;
    snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
    n = LIBC(gssize, "readlink", (const char *, char *, size_t))(link, path, sizeof(path) - 1);
    if (n < 0) return fail(GE_BADF);
    path[n] = 0;
    return path[0] == '/' ? LIBC(int, "chdir", (const char *))(path) : fail(GE_NOTDIR);
}

/* lockf over fcntl's locks, as bionic's. */
typedef struct g_flock64 { i16 type, whence; i64 start, len; i32 pid; } g_flock64;
static int g_lockf64(int fd, int cmd, i64 len)
{
    /* (F_GETLK64 5, F_SETLK64 6 and F_SETLKW64 7 are 12, 13 and 14 on the 32-bit ABIs.) */
    const int get = MG_GUEST_LP64 ? 5 : 12;
    int (*const fcntl_)(int, int, void *) = LIBC(int, "fcntl", (int, int, void *));
    g_flock64 l;
    memset(&l, 0, sizeof(l));
    l.type = 1;                                    /* F_WRLCK */
    l.whence = 1;                                  /* SEEK_CUR */
    l.len = len;
    switch (cmd) {
    case 0: l.type = 2; return fcntl_(fd, get + 1, &l);          /* F_ULOCK */
    case 1: return fcntl_(fd, get + 2, &l);                      /* F_LOCK */
    case 2: return fcntl_(fd, get + 1, &l);                      /* F_TLOCK */
    case 3:                                                      /* F_TEST */
        if (fcntl_(fd, get, &l)) return -1;
        return l.type == 2 || l.pid == LIBC(int, "getpid", (void))() ? 0 : fail(GE_ACCES);
    default: return fail(GE_INVAL);
    }
}
static int g_lockf(int fd, int cmd, goff len) { return g_lockf64(fd, cmd, len); }

static int g_fd_there(int fd) { return LIBC(int, "fcntl", (int, int, int))(fd, 1, 0) < 0 ? -1 : 0; }
static gssize g_readahead(int fd, i64 at, size_t n) { (void)at; (void)n; return g_fd_there(fd); }
static int g_sync_file_range(int fd, i64 at, i64 n, unsigned flags) { (void)at; (void)n; (void)flags; return g_fd_there(fd); }
static int g_renameat2(int from, const char *a, int to, const char *b, unsigned flags)
{
    if (flags & ~1u) return fail(GE_INVAL);
    if ((flags & 1) && !LIBC(int, "faccessat", (int, const char *, int, int))(to, b, 0, 0)) return fail(GE_EXIST);
    return LIBC(int, "renameat", (int, const char *, int, const char *))(from, a, to, b);
}
/* (No flag of preadv2's is known to the kernels of Android 9's phones.) */
static gssize g_preadv2(int fd, const void *v, int n, goff at, int flags) { return flags ? fail(GE_OPNOTSUPP) : LIBC(gssize, "preadv", (int, const void *, int, goff))(fd, v, n, at); }
static gssize g_pwritev2(int fd, const void *v, int n, goff at, int flags) { return flags ? fail(GE_OPNOTSUPP) : LIBC(gssize, "pwritev", (int, const void *, int, goff))(fd, v, n, at); }
static gssize g_preadv64v2(int fd, const void *v, int n, i64 at, int flags) { return flags ? fail(GE_OPNOTSUPP) : LIBC(gssize, "preadv64", (int, const void *, int, i64))(fd, v, n, at); }
static gssize g_pwritev64v2(int fd, const void *v, int n, i64 at, int flags) { return flags ? fail(GE_OPNOTSUPP) : LIBC(gssize, "pwritev64", (int, const void *, int, i64))(fd, v, n, at); }

/* What an app has no right to, and what its kernel has not. */
static int g_eperm(void) { return fail(GE_PERM); }
static int g_enosys(void) { return fail(GE_NOSYS); }
static void *g_shmat(void) { mg_set_errno(GE_NOSYS); return (void *)(mg_addr)-1; }
static void *g_sem_open(void) { mg_set_errno(GE_NOSYS); return NULL; }
static int g_zero(void) { return 0; }
static void *g_null(void) { return NULL; }
static void g_nothing(void) { }
static int g_minus(void) { return -1; }
/* An app may lock 64 KB in memory (RLIMIT_MEMLOCK), and has more than that. */
static int g_mlockall(int flags) { return flags & ~7 || !flags ? fail(GE_INVAL) : fail(GE_NOMEM); }
static int g_mlock2(const void *p, size_t n, int flags) { return flags & ~1 ? fail(GE_INVAL) : LIBC(int, "mlock", (const void *, size_t))(p, n); }
static int g_personality(gulong what) { (void)what; return MG_GUEST_LP64 ? 0 : 8; }   /* (PER_LINUX32: a 32-bit process of a 64-bit kernel's) */
static int g_sched_rr_get_interval(int pid, g_timespec *t)
{
    if (pid < 0) return fail(GE_INVAL);
    t->tv_sec = 0;
    t->tv_nsec = 10000000;                         /* (a normal thread's slice, as the kernel answers) */
    return 0;
}
static int g_getdomainname(char *buf, size_t n)
{
    static const char name[] = "localdomain";
    if (n < sizeof(name)) return fail(GE_INVAL);
    memcpy(buf, name, sizeof(name));
    return 0;
}

/* ------------------------------------------------------------------------------------- who it is, and tables of who there is */

static int g_getsid(int pid) { return LIBC(int, "getpgid", (int))(pid); }
static int g_getuid_(void) { return (int)LIBC(u32, "getuid", (void))(); }
static int g_setfsid(u32 id) { (void)id; return g_getuid_(); }
static int g_getgrouplist(const char *user, u32 gid, u32 *groups, int *n)
{
    (void)user;
    if (*n < 1) {
        *n = 1;
        return -1;
    }
    groups[0] = gid;
    *n = 1;
    return 1;
}
static int g_getlogin_r(char *buf, size_t n)
{
    const char *name = LIBC(const char *, "getlogin", (void))();
    if (!name) return GE_NOENT;
    if (strlen(name) + 1 > n) return GE_RANGE;
    strcpy(buf, name);
    return 0;
}
/* getmntent into the C library's own entry, and an option in an entry's list. */
static void *g_getmntent(void *fp)
{
    static glong entry[8];
    static char text[1024];
    return LIBC(void *, "getmntent_r", (void *, void *, char *, int))(fp, entry, text, sizeof(text));
}
static char *g_hasmntopt(char *const *entry, const char *option)
{
    const size_t n = strlen(option);
    char *p = entry[3];
    while (p && *p) {
        const size_t have = strcspn(p, ",=");
        if (have == n && !strncmp(p, option, n)) return p;
        p += strcspn(p, ",");
        if (*p) p++;
    }
    return NULL;
}

/* --------------------------------------------------------------------------------------------------- the system told of */

static int g_sysconf_(int what) { return (int)LIBC(glong, "sysconf", (int))(what); }
static int g_nprocs(void) { return g_sysconf_(97); }
static int g_nprocs_conf(void) { return g_sysconf_(96); }
static glong g_phys_pages(void) { return LIBC(glong, "sysconf", (int))(98); }
static glong g_avphys_pages(void) { return LIBC(glong, "sysconf", (int))(99); }
static int g_getloadavg(double *out, int n)
{
    char text[128] = "";
    const char *p = text;
    int fd = LIBC(int, "open", (const char *, int, int))("/proc/loadavg", 0, 0), i;
    gssize got;
    if (n < 0) return -1;
    if (fd < 0) return -1;
    got = LIBC(gssize, "read", (int, void *, size_t))(fd, text, sizeof(text) - 1);
    LIBC(int, "close", (int))(fd);
    if (got <= 0) return -1;
    text[got] = 0;
    for (i = 0; i < n && i < 3; i++) {
        char *e;
        out[i] = strtod(p, &e);
        if (e == p) break;
        p = e;
    }
    return i ? i : -1;
}
static int g_malloc_info(int options, void *fp)
{
    char *text;
    if (options) return fail(GE_INVAL);
    text = mg_sprintf("<malloc version=\"jemalloc-1\"><heap nr=\"0\"><allocated-large>%llu</allocated-large></heap></malloc>\n", (unsigned long long)mg_mem_usage());
    LIBC(int, "fputs", (const char *, void *))(text, fp);
    free(text);
    return 0;
}

/* quick_exit and what is to run before it: the last registered first, not atexit's. */
static mg_addr g_quick[32];
static volatile i32 g_nquick;
static int g_at_quick_exit(mg_addr fn)
{
    const i32 at = mg_atomic_add(&g_nquick, 1) - 1;
    if (at >= (i32)MG_COUNT(g_quick)) {
        mg_atomic_add(&g_nquick, -1);
        return -1;
    }
    g_quick[at] = fn;
    return 0;
}
static void g_quick_exit(int status)
{
    i32 at;
    while ((at = mg_atomic_add(&g_nquick, -1)) >= 0) if (g_quick[at]) MG_GFN(void (*)(void), g_quick[at])();
    LIBC(void, "_exit", (int))(status);
}

/* posix_spawn's lists: no program is started here (posix_spawn, ENOSYS), and a caller that makes them first is to come as far as that. */
static int g_spawn_init(void **p) { *p = calloc(1, 64); return *p ? 0 : GE_NOMEM; }
static int g_spawn_destroy(void **p) { free(*p); *p = NULL; return 0; }
typedef struct g_spawnattr { i16 flags; i32 pgroup, policy; i32 priority; u64 mask, defaults; } g_spawnattr;
static int g_spawnattr_setflags(g_spawnattr **a, i16 f) { (*a)->flags = f; return 0; }
static int g_spawnattr_getflags(g_spawnattr *const *a, i16 *f) { *f = (*a)->flags; return 0; }
static int g_spawnattr_setpgroup(g_spawnattr **a, i32 g) { (*a)->pgroup = g; return 0; }
static int g_spawnattr_getpgroup(g_spawnattr *const *a, i32 *g) { *g = (*a)->pgroup; return 0; }
static int g_spawnattr_setpolicy(g_spawnattr **a, i32 p) { (*a)->policy = p; return 0; }
static int g_spawnattr_getpolicy(g_spawnattr *const *a, i32 *p) { *p = (*a)->policy; return 0; }
static int g_spawnattr_setparam(g_spawnattr **a, const i32 *p) { (*a)->priority = *p; return 0; }
static int g_spawnattr_getparam(g_spawnattr *const *a, i32 *p) { *p = (*a)->priority; return 0; }
static int g_spawnattr_setmask(g_spawnattr **a, const gulong *m) { (*a)->mask = *m; return 0; }
static int g_spawnattr_getmask(g_spawnattr *const *a, gulong *m) { *m = (gulong)(*a)->mask; return 0; }
static int g_spawnattr_setdefault(g_spawnattr **a, const gulong *m) { (*a)->defaults = *m; return 0; }
static int g_spawnattr_getdefault(g_spawnattr *const *a, gulong *m) { *m = (gulong)(*a)->defaults; return 0; }
static int g_spawnattr_setmask64(g_spawnattr **a, const u64 *m) { (*a)->mask = *m; return 0; }
static int g_spawnattr_getmask64(g_spawnattr *const *a, u64 *m) { *m = (*a)->mask; return 0; }
static int g_spawnattr_setdefault64(g_spawnattr **a, const u64 *m) { (*a)->defaults = *m; return 0; }
static int g_spawnattr_getdefault64(g_spawnattr *const *a, u64 *m) { *m = (*a)->defaults; return 0; }

/* ----------------------------------------------------------------------------------- names and numbers of networks */

typedef struct g_in_addr { u32 s_addr; } g_in_addr;
static u32 swap32(u32 v) { return v << 24 | (v & 0xFF00) << 8 | (v >> 8 & 0xFF00) | v >> 24; }
/* An address's classes, as they were. */
static int host_bits(u32 a) { return a >> 31 == 0 ? 24 : a >> 30 == 2 ? 16 : 8; }
static u32 g_inet_lnaof(g_in_addr in) { const u32 a = swap32(in.s_addr); return a & ((1u << host_bits(a)) - 1); }
static u32 g_inet_netof(g_in_addr in) { const u32 a = swap32(in.s_addr); return a >> host_bits(a); }
static g_in_addr g_inet_makeaddr(u32 net, u32 host)
{
    const int bits = net < 128 ? 24 : net < 65536 ? 16 : net < 16777216 ? 8 : 0;
    g_in_addr r;
    r.s_addr = swap32(bits ? net << bits | (host & ((1u << bits) - 1)) : net | host);
    return r;
}
static u32 g_inet_network(const char *s)
{
    u32 v = 0;
    int parts = 0;
    for (;;) {
        char *e;
        unsigned long p = strtoul(s, &e, 0);
        if (e == s || p > 255 || ++parts > 4) return 0xFFFFFFFFu;
        v = v << 8 | (u32)p;
        if (*e != '.') return *e && *e != ' ' && !(*e >= 9 && *e <= 13) ? 0xFFFFFFFFu : v;
        s = e + 1;
    }
}
static char *g_inet_nsap_ntoa(int n, const u8 *b, char *out)
{
    static char own[2 + 255 * 3];
    char *p = out ? out : own, *start = p;
    int i;
    *p++ = '0';
    *p++ = 'x';
    if (n > 255) n = 255;
    for (i = 0; i < n; i++) {
        *p++ = "0123456789ABCDEF"[b[i] >> 4];
        *p++ = "0123456789ABCDEF"[b[i] & 15];
        if (i % 2 == 0 && i + 1 < n) *p++ = '.';
    }
    *p = 0;
    return start;
}
static int hex_digit(int c) { return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1; }
static u32 g_inet_nsap_addr(const char *s, u8 *out, int cap)
{
    int n = 0;
    if (s[0] != '0' || (s[1] != 'x' && s[1] != 'X')) return 0;
    for (s += 2; *s && n < cap;) {
        int a, b;
        if (*s == '.' || *s == '+' || *s == '/') { s++; continue; }
        if ((a = hex_digit(*s++)) < 0 || (b = hex_digit(*s++)) < 0) return 0;
        out[n++] = (u8)(a << 4 | b);
    }
    return (u32)n;
}
static char *g_ether_ntoa_r(const u8 *a, char *buf)
{
    sprintf(buf, "%02x:%02x:%02x:%02x:%02x:%02x", a[0], a[1], a[2], a[3], a[4], a[5]);
    return buf;
}
static char *g_ether_ntoa(const u8 *a) { static char own[18]; return g_ether_ntoa_r(a, own); }
static u8 *g_ether_aton_r(const char *s, u8 *out)
{
    int i;
    for (i = 0; i < 6; i++) {
        int a = hex_digit(*s), b;
        if (a < 0) return NULL;
        s++;
        if ((b = hex_digit(*s)) >= 0) { a = a << 4 | b; s++; }
        out[i] = (u8)a;
        if (i < 5 && *s++ != ':') return NULL;
    }
    return *s ? NULL : out;
}
static u8 *g_ether_aton(const char *s) { static u8 own[6]; return g_ether_aton_r(s, own); }
/* nsdispatch: no source of names answers but what getaddrinfo asks itself: NS_UNAVAIL. */
static int g_nsdispatch(void) { return 2; }

/* ----------------------------------------------------------------------------------------- the oldest names of libc's own */

static int g_atomic_cmpxchg(i32 old, i32 value, volatile i32 *p) { return mg_atomic_cas(p, old, value) != old; }
static i32 g_atomic_swap(i32 value, volatile i32 *p) { return mg_atomic_xchg(p, value); }
static i32 g_atomic_inc(volatile i32 *p) { return mg_atomic_add(p, 1) - 1; }
static i32 g_atomic_dec(volatile i32 *p) { return mg_atomic_add(p, -1) + 1; }
static int g_futex_wake_(volatile i32 *p, int n) { return LIBC(int, "syscall", (long, volatile i32 *, long, long, long, long, long))(MG_GUEST_LP64 ? 98 : 240, p, 1, n, 0, 0, 0); }
static int g_futex_wait_(volatile i32 *p, int v, const g_timespec *t)
{
    return LIBC(int, "syscall", (long, volatile i32 *, long, long, const g_timespec *, long, long))(MG_GUEST_LP64 ? 98 : 240, p, 0, v, t, 0, 0) ? -*mg_errno_ptr() : 0;
}
static glong g_set_errno_(int e) { mg_set_errno(e); return -1; }
static void **g_get_tls(void) { return mg_gthread_self()->tp; }
static int g_pthread_gettid_(mg_gthread *t) { return t ? mg_gthread_told_tid(t) : -1; }

/* ------------------------------------------------------------------------------- pthread: barriers, spin locks; C11's threads */

/*
 * A barrier: how many it is for, and one word with the round in its upper half and how many have come in its lower. The one that completes a round begins the
 * next with none and wakes the others; those wait for the round to be another.
 */
typedef struct g_barrier { u32 need; volatile i32 state; i32 shared, reserved; } g_barrier;
static int g_barrier_init(g_barrier *b, const i32 *attr, u32 n)
{
    if (!n || n > 0xFFFF) return GE_INVAL;
    b->need = n;
    b->shared = attr ? *attr : 0;
    mg_atomic_xchg(&b->state, 0);
    return 0;
}
static int g_barrier_destroy(g_barrier *b) { return b->state & 0xFFFF ? GE_BUSY : 0; }
static int g_barrier_wait(g_barrier *b)
{
    for (;;) {
        const i32 s = b->state;
        const u32 round = (u32)s >> 16;
        if (((u32)s & 0xFFFF) + 1 >= b->need) {
            if (mg_atomic_cas(&b->state, s, (i32)((round + 1) << 16)) != s) continue;
            mg_futex_wake(&b->state, true);
            return -1;                             /* PTHREAD_BARRIER_SERIAL_THREAD */
        }
        if (mg_atomic_cas(&b->state, s, s + 1) != s) continue;
        for (;;) {
            const i32 now = b->state;
            if ((u32)now >> 16 != round) return 0;
            mg_gwait_as(&b->state, now, 0, "the app's pthread barrier");
        }
    }
}
static int g_int_set0(i32 *p) { *p = 0; return 0; }
static int g_int_set(i32 *p, i32 v) { if (v != 0 && v != 1) return GE_INVAL; *p = v; return 0; }
static int g_int_get(const i32 *p, i32 *v) { *v = *p; return 0; }

static int g_spin_init(volatile i32 *l, int shared) { (void)shared; mg_atomic_xchg(l, 0); return 0; }
static int g_spin_destroy(volatile i32 *l) { return *l ? GE_BUSY : 0; }
static int g_spin_trylock(volatile i32 *l) { return mg_atomic_cas(l, 0, 1) ? GE_BUSY : 0; }
static int g_spin_lock(volatile i32 *l)
{
    int spins = 0;
    while (g_spin_trylock(l)) if (++spins > 64) mg_thread_yield();
    return 0;
}
static int g_spin_unlock(volatile i32 *l) { mg_atomic_xchg(l, 0); return 0; }

/* The waits of Android 11 that name their clock, and Android 9's on the monotonic one: the plain ones wait for a time of the realtime clock. */
static g_timespec realtime_of(int clock, const g_timespec *at)
{
    g_timespec r = *at;
    if (clock == 1) {
        i64 ns = (i64)at->tv_sec * 1000000000 + at->tv_nsec - (i64)mg_time_monotonic_ns() + (i64)mg_time_realtime_ns();
        if (ns < 0) ns = 0;
        r.tv_sec = (gtime)(ns / 1000000000);
        r.tv_nsec = (glong)(ns % 1000000000);
    }
    return r;
}
static int wait_until(const char *name, void *what, int clock, const g_timespec *at)
{
    g_timespec t;
    if (clock != 0 && clock != 1) return GE_INVAL;
    t = realtime_of(clock, at);
    return ((int (*)(void *, const g_timespec *))mg_bionic_find(name))(what, &t);
}
static int g_mutex_clocklock(void *m, int clock, const g_timespec *at) { return wait_until("pthread_mutex_timedlock", m, clock, at); }
static int g_mutex_timedlock_mono(void *m, const g_timespec *at) { return wait_until("pthread_mutex_timedlock", m, 1, at); }
static int g_rwlock_clockrd(void *l, int clock, const g_timespec *at) { return wait_until("pthread_rwlock_timedrdlock", l, clock, at); }
static int g_rwlock_clockwr(void *l, int clock, const g_timespec *at) { return wait_until("pthread_rwlock_timedwrlock", l, clock, at); }
static int g_rwlock_timedrd_mono(void *l, const g_timespec *at) { return wait_until("pthread_rwlock_timedrdlock", l, 1, at); }
static int g_rwlock_timedwr_mono(void *l, const g_timespec *at) { return wait_until("pthread_rwlock_timedwrlock", l, 1, at); }
static int g_sem_clockwait(void *s, int clock, const g_timespec *at) { const int r = wait_until("sem_timedwait", s, clock, at); return r == GE_INVAL ? fail(GE_INVAL) : r; }
static int g_sem_timedwait_mono(void *s, const g_timespec *at) { return wait_until("sem_timedwait", s, 1, at); }
static int g_pthread_sigqueue(void *t, int sig, void *value) { (void)value; return LIBC(int, "pthread_kill", (void *, int))(t, sig); }
static int g_attr_getinheritsched(const void *a, int *how) { (void)a; *how = 1; return 0; }      /* (PTHREAD_EXPLICIT_SCHED, bionic's default) */
static int g_attr_setstackaddr(void) { return GE_NOSYS; }                                       /* (bionic's: it was never implemented) */
static int g_attr_getstackaddr(const void *a, void **out)
{
    size_t size = 0;
    void *base = NULL;
    const int r = LIBC(int, "pthread_attr_getstack", (const void *, void **, size_t *))(a, &base, &size);
    *out = (u8 *)base + size;
    return r;
}

/* <threads.h>, over pthread's: thrd_success 0, thrd_busy 1, thrd_error 2, thrd_nomem 3, thrd_timedout 4. */
static int thrd_of(int e) { return !e ? 0 : e == GE_BUSY ? 1 : e == GE_NOMEM ? 3 : e == GE_TIMEDOUT ? 4 : 2; }
static void g_call_once(void *flag, mg_addr fn) { LIBC(int, "pthread_once", (void *, mg_addr))(flag, fn); }
static int g_cnd_init(void *c) { return thrd_of(LIBC(int, "pthread_cond_init", (void *, const void *))(c, NULL)); }
static void g_cnd_destroy(void *c) { LIBC(int, "pthread_cond_destroy", (void *))(c); }
static int g_cnd_signal(void *c) { return thrd_of(LIBC(int, "pthread_cond_signal", (void *))(c)); }
static int g_cnd_broadcast(void *c) { return thrd_of(LIBC(int, "pthread_cond_broadcast", (void *))(c)); }
static int g_cnd_wait(void *c, void *m) { return thrd_of(LIBC(int, "pthread_cond_wait", (void *, void *))(c, m)); }
static int g_cnd_timedwait(void *c, void *m, const g_timespec *t) { return thrd_of(LIBC(int, "pthread_cond_timedwait", (void *, void *, const g_timespec *))(c, m, t)); }
static int g_mtx_init(void *m, int type)
{
    glong a = 0;
    if ((type & ~7) || !(type & 5)) return 2;
    LIBC(int, "pthread_mutexattr_init", (glong *))(&a);
    if (type & 2) LIBC(int, "pthread_mutexattr_settype", (glong *, int))(&a, 1);
    return thrd_of(LIBC(int, "pthread_mutex_init", (void *, const glong *))(m, &a));
}
static void g_mtx_destroy(void *m) { LIBC(int, "pthread_mutex_destroy", (void *))(m); }
static int g_mtx_lock(void *m) { return thrd_of(LIBC(int, "pthread_mutex_lock", (void *))(m)); }
static int g_mtx_trylock(void *m) { return thrd_of(LIBC(int, "pthread_mutex_trylock", (void *))(m)); }
static int g_mtx_unlock(void *m) { return thrd_of(LIBC(int, "pthread_mutex_unlock", (void *))(m)); }
static int g_mtx_timedlock(void *m, const g_timespec *t) { return thrd_of(LIBC(int, "pthread_mutex_timedlock", (void *, const g_timespec *))(m, t)); }
/* (A thread's function answers an int here and a pointer there: in the one register both come back in.) */
static int g_thrd_create(void *t, mg_addr fn, void *arg) { return thrd_of(LIBC(int, "pthread_create", (void *, const void *, mg_addr, void *))(t, NULL, fn, arg)); }
static int g_thrd_join(void *t, int *out)
{
    void *r = NULL;
    const int e = LIBC(int, "pthread_join", (void *, void **))(t, &r);
    if (!e && out) *out = (int)(glong)(mg_addr)r;
    return thrd_of(e);
}
static int g_thrd_detach(void *t) { return thrd_of(LIBC(int, "pthread_detach", (void *))(t)); }
static int g_thrd_equal(void *a, void *b) { return a == b; }
static void g_thrd_exit(int r) { LIBC(void, "pthread_exit", (void *))((void *)(mg_addr)(glong)r); }
static int g_thrd_sleep(const g_timespec *t, g_timespec *left) { return LIBC(int, "nanosleep", (const g_timespec *, g_timespec *))(t, left) ? *mg_errno_ptr() == GE_INTR ? -1 : -2 : 0; }
static void g_thrd_yield(void) { mg_thread_yield(); }
static int g_tss_create(void *k, mg_addr end) { return thrd_of(LIBC(int, "pthread_key_create", (void *, mg_addr))(k, end)); }
static void g_tss_delete(int k) { LIBC(int, "pthread_key_delete", (int))(k); }
static int g_tss_set(int k, void *v) { return thrd_of(LIBC(int, "pthread_setspecific", (int, void *))(k, v)); }

/* ----------------------------------------------------------------------------------------------- time: timers, C11's clock */

static int g_timespec_get(g_timespec *t, int base) { return base == 1 && !LIBC(int, "clock_gettime", (int, g_timespec *))(0, t) ? base : 0; }

/*
 * Interval timers: timer_create's, setitimer's and alarm's. Each has a thread of its own, made with it (bionic's SIGEV_THREAD timers have one too), that waits for
 * its time and then sends its signal or calls its function. (They answered ENOSYS, setitimer and alarm that all was well: an app that waited for its SIGALRM
 * waited for good.)
 *
 * A process's signal goes to its main thread, as the kernel picks it where that thread does not block it.
 */
typedef struct g_itimerspec { g_timespec interval, value; } g_itimerspec;
typedef struct g_sigevent {
    void *value;
    i32 signo, notify;
    union { i32 tid; struct { mg_addr function; void *attribute; } thread; } u;
} g_sigevent;
enum { EV_SIGNAL, EV_NONE, EV_THREAD, EV_THREAD_ID = 4 };
typedef struct g_timer {
    mg_lock lock;
    mg_cond changed;
    g_sigevent ev;
    int clock;
    u64 next, every;                               /* monotonic; next 0: not set */
    volatile i32 overrun;
    bool gone;
} g_timer;

static void timer_fire(const g_sigevent *e)
{
    const int pid = LIBC(int, "getpid", (void))();
    if (e->notify == EV_THREAD) {
        if (e->u.thread.function) MG_GFN(void (*)(void *), e->u.thread.function)(e->value);
    } else if (e->notify != EV_NONE && e->signo > 0) {
        LIBC(int, "tgkill", (int, int, int))(pid, e->notify == EV_THREAD_ID ? e->u.tid : pid, e->signo);
    }
}

static void *timer_thread(void *arg)
{
    g_timer *t = (g_timer *)arg;
    mg_lock_acquire(&t->lock);
    while (!t->gone) {
        const u64 now = mg_time_monotonic_ns();
        if (!t->next) {
            mg_cond_wait(&t->changed, &t->lock);
        } else if (t->next > now) {
            mg_cond_wait_ns(&t->changed, &t->lock, t->next - now);
        } else {
            const u64 late = t->every ? (now - t->next) / t->every : 0;
            const g_sigevent e = t->ev;
            mg_atomic_xchg(&t->overrun, late > 0x7FFFFFFF ? 0x7FFFFFFF : (i32)late);
            t->next = t->every ? t->next + (late + 1) * t->every : 0;
            mg_lock_release(&t->lock);
            timer_fire(&e);
            mg_lock_acquire(&t->lock);
        }
    }
    mg_lock_release(&t->lock);
    free(t);
    return NULL;
}

static g_timer *timer_new(int clock, const g_sigevent *ev)
{
    g_timer *t = (g_timer *)mg_alloc(sizeof(*t));
    void *thread = NULL;
    memset(t, 0, sizeof(*t));
    mg_cond_init(&t->changed);
    t->clock = clock;
    t->ev = *ev;
    if (LIBC(int, "pthread_create", (void **, const void *, void *(*)(void *), void *))(&thread, NULL, timer_thread, t)) {
        free(t);
        mg_set_errno(GE_AGAIN);
        return NULL;
    }
    LIBC(int, "pthread_setname_np", (void *, const char *))(thread, "POSIX timer");
    LIBC(int, "pthread_detach", (void *))(thread);
    return t;
}

static int g_timer_create(int clock, const g_sigevent *ev, void **out)
{
    g_sigevent e;
    g_timer *t;
    if (clock != 0 && clock != 1 && clock != 7 && clock != 2 && clock != 3) return fail(GE_INVAL);
    memset(&e, 0, sizeof(e));
    if (ev) e = *ev;
    else e.signo = 14;                             /* SIGALRM */
    if ((e.notify == EV_SIGNAL || e.notify == EV_THREAD_ID) && (e.signo < 1 || e.signo > 64)) return fail(GE_INVAL);
    if (e.notify < 0 || e.notify > EV_THREAD_ID || e.notify == 3) return fail(GE_INVAL);
    if (!(t = timer_new(clock, &e))) return -1;
    if (!ev) t->ev.value = t;
    *out = t;
    return 0;
}

static u64 ns_of_spec(const g_timespec *t) { return (u64)t->tv_sec * 1000000000ull + (u64)t->tv_nsec; }
static g_timespec spec_of_ns(u64 ns)
{
    g_timespec t;
    t.tv_sec = (gtime)(ns / 1000000000ull);
    t.tv_nsec = (glong)(ns % 1000000000ull);
    return t;
}
static void timer_told(const g_timer *t, u64 *left, u64 *every)
{
    const u64 now = mg_time_monotonic_ns();
    *left = !t->next ? 0 : t->next > now ? t->next - now : 1;
    *every = t->every;
}
static void timer_set(g_timer *t, u64 next, u64 every, u64 *left, u64 *was_every)
{
    mg_lock_acquire(&t->lock);
    if (left) timer_told(t, left, was_every);
    t->next = next;
    t->every = every;
    mg_atomic_xchg(&t->overrun, 0);
    mg_cond_signal(&t->changed);
    mg_lock_release(&t->lock);
}

static int g_timer_settime(g_timer *t, int flags, const g_itimerspec *set, g_itimerspec *old)
{
    u64 at, now = mg_time_monotonic_ns(), left, every;
    if (!t || !set || (gulong)set->value.tv_nsec > 999999999u || (gulong)set->interval.tv_nsec > 999999999u || set->value.tv_sec < 0) return fail(GE_INVAL);
    at = ns_of_spec(&set->value);
    if (at && (flags & 1)) {                       /* TIMER_ABSTIME */
        const u64 clock = t->clock == 0 ? mg_time_realtime_ns() : now;
        at = at > clock ? now + (at - clock) : now;
    } else if (at) {
        at += now;
    }
    timer_set(t, at, ns_of_spec(&set->interval), &left, &every);
    if (old) {
        old->value = spec_of_ns(left);
        old->interval = spec_of_ns(every);
    }
    return 0;
}
static int g_timer_gettime(g_timer *t, g_itimerspec *out)
{
    u64 left, every;
    if (!t || !out) return fail(GE_INVAL);
    mg_lock_acquire(&t->lock);
    timer_told(t, &left, &every);
    mg_lock_release(&t->lock);
    out->value = spec_of_ns(left);
    out->interval = spec_of_ns(every);
    return 0;
}
static int g_timer_getoverrun(g_timer *t) { return t ? t->overrun : fail(GE_INVAL); }
static int g_timer_delete(g_timer *t)
{
    if (!t) return fail(GE_INVAL);
    mg_lock_acquire(&t->lock);
    t->gone = true;
    mg_cond_signal(&t->changed);
    mg_lock_release(&t->lock);
    return 0;
}

/* setitimer's three (real time, and the process's own with and without the kernel's, which are taken for real time's here: a profiler's samples come as often or
   more), and alarm, which is the first of them in seconds. */
typedef struct g_itimerval { g_timeval interval, value; } g_itimerval;
static g_timer *g_itimers[3];
static mg_lock g_itimers_lock = MG_LOCK_INIT;
static g_timer *itimer(int which, bool make)
{
    static const i32 signals[3] = { 14, 26, 27 };  /* SIGALRM, SIGVTALRM, SIGPROF */
    g_timer *t;
    mg_lock_acquire(&g_itimers_lock);
    t = g_itimers[which];
    if (!t && make) {
        g_sigevent e;
        memset(&e, 0, sizeof(e));
        e.signo = signals[which];
        t = g_itimers[which] = timer_new(1, &e);
    }
    mg_lock_release(&g_itimers_lock);
    return t;
}
static u64 ns_of_val(const g_timeval *t) { return (u64)t->tv_sec * 1000000000ull + (u64)t->tv_usec * 1000ull; }
static g_timeval val_of_ns(u64 ns)
{
    g_timeval t;
    ns = (ns + 999) / 1000;
    t.tv_sec = (gtime)(ns / 1000000);
    t.tv_usec = (glong)(ns % 1000000);
    return t;
}
static int g_getitimer(int which, g_itimerval *out)
{
    u64 left = 0, every = 0;
    g_timer *t;
    if (which < 0 || which > 2) return fail(GE_INVAL);
    if (!out) return fail(GE_FAULT);
    if ((t = itimer(which, false)) != NULL) {
        mg_lock_acquire(&t->lock);
        timer_told(t, &left, &every);
        mg_lock_release(&t->lock);
    }
    out->value = val_of_ns(left);
    out->interval = val_of_ns(every);
    return 0;
}
static int g_setitimer(int which, const g_itimerval *set, g_itimerval *old)
{
    const u64 at = set ? ns_of_val(&set->value) : 0;
    u64 left = 0, every = 0;
    g_timer *t;
    if (which < 0 || which > 2) return fail(GE_INVAL);
    if (set && ((gulong)set->value.tv_usec > 999999u || (gulong)set->interval.tv_usec > 999999u || set->value.tv_sec < 0)) return fail(GE_INVAL);
    /* (One that was never set and is not to be needs no thread.) */
    t = itimer(which, at != 0);
    if (!t && at) return -1;
    if (t) timer_set(t, at ? mg_time_monotonic_ns() + at : 0, set ? ns_of_val(&set->interval) : 0, &left, &every);
    if (old) {
        old->value = val_of_ns(left);
        old->interval = val_of_ns(every);
    }
    return 0;
}
static unsigned g_alarm(unsigned seconds)
{
    g_itimerval set, old;
    memset(&set, 0, sizeof(set));
    set.value.tv_sec = (gtime)seconds;
    if (g_setitimer(0, &set, &old)) return 0;
    return (unsigned)old.value.tv_sec + (old.value.tv_usec >= 500000 || (!old.value.tv_sec && old.value.tv_usec) ? 1 : 0);
}

/* ----------------------------------------------------------------------------------------------------------------- the table */

#define X(n, f) MG_WRAP(n, f)

const mg_sym mg_tab_more[] = {
    X("SHA1Init", g_sha1_init), X("SHA1Update", g_sha1_update), X("SHA1Final", g_sha1_final), X("SHA1Transform", g_sha1_transform),
    X("memccpy", g_memccpy), X("swab", g_swab), X("memset_explicit", g_memset_explicit), X("memswap", g_memswap), X("ffsl", g_ffsl), X("ffsll", g_ffsll),
    X("strntoimax", g_strntoimax), X("strntoumax", g_strntoumax), X("strtotimeval", g_strtotimeval), X("getsubopt", g_getsubopt),
    X("basename_r", g_basename_r), X("dirname_r", g_dirname_r), X("ftok", g_ftok), X("__b64_ntop", g_b64_ntop), X("__b64_pton", g_b64_pton),
    X("catopen", g_catopen), X("catgets", g_catgets), X("catclose", g_catclose),
    X("iconv_open", g_iconv_open), X("iconv", g_iconv_fn), X("iconv_close", g_iconv_close),
    X("hcreate", g_hcreate), X("hcreate_r", g_hcreate_r), X("hdestroy", g_hdestroy), X("hdestroy_r", g_hdestroy_r), X("hsearch", g_hsearch_fn), X("hsearch_r", g_hsearch_r),
    X("glob", g_glob_fn), X("globfree", g_globfree),
    X("err", g_err), X("errx", g_errx), X("verr", g_verr), X("verrx", g_verrx), X("warn", g_warn), X("warnx", g_warnx), X("vwarn", g_vwarn), X("vwarnx", g_vwarnx),
    X("error", g_error), X("error_at_line", g_error_at_line), MG_DATA("error_message_count", &g_error_message_count), MG_DATA("error_one_per_line", &g_error_one_per_line),
    MG_DATA("error_print_progname", &g_error_print_progname), MG_DATA("sys_siglist", g_sys_siglist), MG_DATA("sys_signame", g_sys_signame), X("psignal", g_psignal), X("psiginfo", g_psiginfo),
    X("sigemptyset64", g_sigemptyset64), X("sigfillset64", g_sigfillset64), X("sigaddset64", g_sigaddset64), X("sigdelset64", g_sigdelset64), X("sigismember64", g_sigismember64),
    X("sigaction64", g_sigaction64_fn), X("sigprocmask64", g_sigprocmask64), X("pthread_sigmask64", g_pthread_sigmask64), X("sigpending64", g_sigpending64), X("sigsuspend64", g_sigsuspend64),
    X("ppoll64", g_ppoll64), X("pselect64", g_pselect64), X("epoll_pwait64", g_epoll_pwait64), X("signalfd64", g_signalfd64),
#if !MG_GUEST_LP64
    /* (The 32-bit ABIs' alone, kept for the first NDKs' apps.) */
    X("__atomic_cmpxchg", g_atomic_cmpxchg), X("__atomic_swap", g_atomic_swap), X("__atomic_inc", g_atomic_inc), X("__atomic_dec", g_atomic_dec),
    X("__futex_wake", g_futex_wake_), X("__futex_wait", g_futex_wait_), X("__set_errno", g_set_errno_), X("__get_tls", g_get_tls), X("__pthread_gettid", g_pthread_gettid_), X("issetugid", g_zero),
    X("pthread_attr_getstackaddr", g_attr_getstackaddr), X("pthread_attr_setstackaddr", g_attr_setstackaddr),
#endif
    X("sigtimedwait", g_sigtimedwait), X("sigtimedwait64", g_sigtimedwait64), X("sigwaitinfo", g_sigwaitinfo), X("sigwaitinfo64", g_sigwaitinfo64), X("sigwait64", g_sigwait64),
    X("sigblock", g_sigblock), X("sigsetmask", g_sigsetmask), X("sighold", g_sighold), X("sigrelse", g_sigrelse), X("sigignore", g_sigignore), X("sigpause", g_sigpause), X("sigset", g_sigset),
    X("siginterrupt", g_siginterrupt),
    X("cfgetispeed", g_cfgetspeed), X("cfgetospeed", g_cfgetspeed), X("cfsetispeed", g_cfsetspeed), X("cfsetospeed", g_cfsetspeed), X("cfsetspeed", g_cfsetspeed), X("cfmakeraw", g_cfmakeraw),
    X("tcflush", g_tcflush), X("tcflow", g_tcflow), X("tcgetpgrp", g_tcgetpgrp), X("tcsetpgrp", g_tcsetpgrp), X("tcgetsid", g_tcgetsid),
    X("ttyname", g_ttyname), X("ttyname_r", g_ttyname_r), X("ctermid", g_ctermid), X("login_tty", g_login_tty),
    X("truncate64", g_truncate64), X("fchdir", g_fchdir), X("lockf", g_lockf), X("lockf64", g_lockf64), X("readahead", g_readahead), X("sync_file_range", g_sync_file_range), X("syncfs", g_fd_there),
    X("renameat2", g_renameat2), X("preadv2", g_preadv2), X("pwritev2", g_pwritev2), X("preadv64v2", g_preadv64v2), X("pwritev64v2", g_pwritev64v2),
    X("acct", g_eperm), X("mount", g_eperm), X("umount", g_eperm), X("umount2", g_eperm), X("setns", g_eperm), X("reboot", g_eperm), X("swapon", g_eperm), X("swapoff", g_eperm),
    X("init_module", g_eperm), X("delete_module", g_eperm), X("sethostname", g_eperm), X("setdomainname", g_eperm), X("klogctl", g_eperm), X("quotactl", g_eperm), X("clock_settime", g_eperm),
    X("adjtimex", g_eperm), X("clock_adjtime", g_eperm), X("process_madvise", g_eperm), X("bindresvport", g_eperm),
    X("tee", g_enosys), X("copy_file_range", g_enosys), X("statx", g_enosys), X("pidfd_open", g_enosys), X("pidfd_getfd", g_enosys), X("pidfd_send_signal", g_enosys),
    X("msgctl", g_enosys), X("msgget", g_enosys), X("msgrcv", g_enosys), X("msgsnd", g_enosys), X("semctl", g_enosys), X("semget", g_enosys), X("semop", g_enosys), X("semtimedop", g_enosys),
    X("shmctl", g_enosys), X("shmget", g_enosys), X("shmdt", g_enosys), X("shmat", g_shmat), X("sem_open", g_sem_open), X("sem_close", g_enosys), X("sem_unlink", g_enosys),
    X("mlockall", g_mlockall), X("munlockall", g_zero), X("mlock2", g_mlock2), X("personality", g_personality), X("sched_rr_get_interval", g_sched_rr_get_interval),
    X("getdomainname", g_getdomainname),
    X("getsid", g_getsid), X("setfsuid", g_setfsid), X("setfsgid", g_setfsid), X("getgrouplist", g_getgrouplist), X("getlogin_r", g_getlogin_r),
    X("getmntent", g_getmntent), X("hasmntopt", g_hasmntopt),
    X("setpwent", g_nothing), X("getpwent", g_null), X("endpwent", g_nothing), X("setgrent", g_nothing), X("getgrent", g_null), X("endgrent", g_nothing),
    X("sethostent", g_nothing), X("gethostent", g_null), X("endhostent", g_nothing), X("setnetent", g_nothing), X("getnetent", g_null), X("endnetent", g_nothing),
    X("getnetbyname", g_null), X("getnetbyaddr", g_null), X("setprotoent", g_nothing), X("getprotoent", g_null), X("endprotoent", g_nothing),
    X("setservent", g_nothing), X("getservent", g_null), X("endservent", g_nothing),
    X("setutent", g_nothing), X("getutent", g_null), X("endutent", g_nothing), X("pututline", g_null), X("utmpname", g_minus),
    X("get_nprocs", g_nprocs), X("get_nprocs_conf", g_nprocs_conf), X("get_phys_pages", g_phys_pages), X("get_avphys_pages", g_avphys_pages), X("getloadavg", g_getloadavg),
    X("malloc_info", g_malloc_info), X("at_quick_exit", g_at_quick_exit), X("quick_exit", g_quick_exit),
    X("posix_spawn_file_actions_init", g_spawn_init), X("posix_spawn_file_actions_destroy", g_spawn_destroy), X("posix_spawn_file_actions_addopen", g_zero),
    X("posix_spawn_file_actions_addclose", g_zero), X("posix_spawn_file_actions_adddup2", g_zero), X("posix_spawn_file_actions_addchdir_np", g_zero), X("posix_spawn_file_actions_addfchdir_np", g_zero),
    X("posix_spawnattr_init", g_spawn_init), X("posix_spawnattr_destroy", g_spawn_destroy), X("posix_spawnattr_setflags", g_spawnattr_setflags), X("posix_spawnattr_getflags", g_spawnattr_getflags),
    X("posix_spawnattr_setpgroup", g_spawnattr_setpgroup), X("posix_spawnattr_getpgroup", g_spawnattr_getpgroup), X("posix_spawnattr_setschedpolicy", g_spawnattr_setpolicy),
    X("posix_spawnattr_getschedpolicy", g_spawnattr_getpolicy), X("posix_spawnattr_setschedparam", g_spawnattr_setparam), X("posix_spawnattr_getschedparam", g_spawnattr_getparam),
    X("posix_spawnattr_setsigmask", g_spawnattr_setmask), X("posix_spawnattr_getsigmask", g_spawnattr_getmask), X("posix_spawnattr_setsigmask64", g_spawnattr_setmask64),
    X("posix_spawnattr_getsigmask64", g_spawnattr_getmask64), X("posix_spawnattr_setsigdefault", g_spawnattr_setdefault), X("posix_spawnattr_getsigdefault", g_spawnattr_getdefault),
    X("posix_spawnattr_setsigdefault64", g_spawnattr_setdefault64), X("posix_spawnattr_getsigdefault64", g_spawnattr_getdefault64),
    X("inet_lnaof", g_inet_lnaof), X("inet_netof", g_inet_netof), X("inet_makeaddr", g_inet_makeaddr), X("inet_network", g_inet_network), X("inet_nsap_ntoa", g_inet_nsap_ntoa),
    X("inet_nsap_addr", g_inet_nsap_addr), X("ether_ntoa", g_ether_ntoa), X("ether_ntoa_r", g_ether_ntoa_r), X("ether_aton", g_ether_aton), X("ether_aton_r", g_ether_aton_r), X("nsdispatch", g_nsdispatch),
    X("pthread_barrier_init", g_barrier_init), X("pthread_barrier_destroy", g_barrier_destroy), X("pthread_barrier_wait", g_barrier_wait), X("pthread_barrierattr_init", g_int_set0),
    X("pthread_barrierattr_destroy", g_zero), X("pthread_barrierattr_setpshared", g_int_set), X("pthread_barrierattr_getpshared", g_int_get),
    X("pthread_spin_init", g_spin_init), X("pthread_spin_destroy", g_spin_destroy), X("pthread_spin_lock", g_spin_lock), X("pthread_spin_trylock", g_spin_trylock), X("pthread_spin_unlock", g_spin_unlock),
    X("pthread_mutex_clocklock", g_mutex_clocklock), X("pthread_mutex_timedlock_monotonic_np", g_mutex_timedlock_mono), X("pthread_rwlock_clockrdlock", g_rwlock_clockrd),
    X("pthread_rwlock_clockwrlock", g_rwlock_clockwr), X("pthread_rwlock_timedrdlock_monotonic_np", g_rwlock_timedrd_mono), X("pthread_rwlock_timedwrlock_monotonic_np", g_rwlock_timedwr_mono),
    X("sem_clockwait", g_sem_clockwait), X("sem_timedwait_monotonic_np", g_sem_timedwait_mono), X("pthread_sigqueue", g_pthread_sigqueue), X("pthread_attr_getinheritsched", g_attr_getinheritsched),
    X("call_once", g_call_once), X("cnd_init", g_cnd_init), X("cnd_destroy", g_cnd_destroy), X("cnd_signal", g_cnd_signal), X("cnd_broadcast", g_cnd_broadcast), X("cnd_wait", g_cnd_wait),
    X("cnd_timedwait", g_cnd_timedwait), X("mtx_init", g_mtx_init), X("mtx_destroy", g_mtx_destroy), X("mtx_lock", g_mtx_lock), X("mtx_trylock", g_mtx_trylock), X("mtx_unlock", g_mtx_unlock),
    X("mtx_timedlock", g_mtx_timedlock), X("thrd_create", g_thrd_create), X("thrd_join", g_thrd_join), X("thrd_detach", g_thrd_detach), X("thrd_equal", g_thrd_equal), X("thrd_exit", g_thrd_exit),
    X("thrd_sleep", g_thrd_sleep), X("thrd_yield", g_thrd_yield), X("tss_create", g_tss_create), X("tss_delete", g_tss_delete), X("tss_set", g_tss_set),
    X("timespec_get", g_timespec_get), X("timer_create", g_timer_create), X("timer_settime", g_timer_settime), X("timer_gettime", g_timer_gettime), X("timer_getoverrun", g_timer_getoverrun),
    X("timer_delete", g_timer_delete), X("getitimer", g_getitimer), X("setitimer", g_setitimer), X("alarm", g_alarm),
    MG_END
};

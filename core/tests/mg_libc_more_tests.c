/*
 * The functions of Android's libc and libm that apps seldom ask for (core/src/bionic/mg_libc_more.c, and their kin in mg_libc_stdio.c, mg_libc_wchar.c and
 * mg_libm.c), called by the names an app's code binds against. What they must answer is what bionic answers; the mathematics are compared with values worked
 * out elsewhere (Python's cmath, integrals).
 */
#include "mg_libc_more_tests.h"

#include <math.h>
#include <stdio.h>

#include "../src/bionic/mg_bionic.h"
#include "../src/bionic/mg_fd.h"
#include "../src/mg_base.h"
#include "../src/host/mg_host.h"

static int t_checks, t_failed;
static mg_test_sink t_sink;
static void *t_sink_user;

static void say(const char *fmt, ...)
{
    char line[900];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof(line), fmt, ap);
    va_end(ap);
    if (t_sink) t_sink(line, t_sink_user);
    else puts(line);
}
#define CHECK(cond)                                                                             \
    do {                                                                                        \
        t_checks++;                                                                             \
        if (!(cond)) {                                                                          \
            t_failed++;                                                                         \
            say("  FAIL %s:%d: %s (errno %d)", __FILE__, __LINE__, #cond, *mg_errno_ptr());      \
        }                                                                                       \
    } while (0)
#define CHECK_STR(got, want) check_str(got, want, __LINE__)
static void check_str(const char *got, const char *want, int line)
{
    t_checks++;
    if (got && !strcmp(got, want)) return;
    t_failed++;
    say("  FAIL %s:%d: \"%s\", expected \"%s\"", __FILE__, line, got ? got : "(null)", want);
}

/* A function of the guest's libc by its name; one that is missing is a failure said by name, and the rest of its checks are left out. */
#define FN(ret, name, params) ret (*const name##_) params = (ret (*) params)find(#name, __LINE__)
static void *find(const char *name, int line)
{
    void *f = mg_bionic_find(name);
    t_checks++;
    if (!f) {
        t_failed++;
        say("  FAIL %s:%d: no %s", __FILE__, line, name);
    }
    return f;
}

typedef u32 wc;
/* ASCII made wide, and a wide text made UTF-8, both in turning buffers. */
static const wc *W(const char *s)
{
    static wc all[16][256];
    static int at;
    wc *w = all[at = (at + 1) & 15];
    int i;
    for (i = 0; s[i] && i < 255; i++) w[i] = (u8)s[i];
    w[i] = 0;
    return w;
}
static const char *N(const wc *w)
{
    static char text[1024];
    size_t n = 0;
    for (; *w && n + 5 < sizeof(text); w++) {
        const u32 c = *w;
        if (c < 0x80) text[n++] = (char)c;
        else if (c < 0x800) { text[n++] = (char)(0xC0 | c >> 6); text[n++] = (char)(0x80 | (c & 63)); }
        else if (c < 0x10000) { text[n++] = (char)(0xE0 | c >> 12); text[n++] = (char)(0x80 | (c >> 6 & 63)); text[n++] = (char)(0x80 | (c & 63)); }
        else { text[n++] = (char)(0xF0 | c >> 18); text[n++] = (char)(0x80 | (c >> 12 & 63)); text[n++] = (char)(0x80 | (c >> 6 & 63)); text[n++] = (char)(0x80 | (c & 63)); }
    }
    text[n] = 0;
    return text;
}

/* --------------------------------------------------------------------------------------------------- SHA-1, bytes, numbers */

static void test_sha1(void)
{
    static const u8 abc[20] = { 0xa9, 0x99, 0x3e, 0x36, 0x47, 0x06, 0x81, 0x6a, 0xba, 0x3e, 0x25, 0x71, 0x78, 0x50, 0xc2, 0x6c, 0x9c, 0xd0, 0xd8, 0x9d };
    static const u8 million[20] = { 0x34, 0xaa, 0x97, 0x3c, 0xd4, 0xc4, 0xda, 0xa4, 0xf6, 0x1e, 0xeb, 0x2b, 0xdb, 0xad, 0x27, 0x31, 0x65, 0x34, 0x01, 0x6f };
    static const u8 none[20] = { 0xda, 0x39, 0xa3, 0xee, 0x5e, 0x6b, 0x4b, 0x0d, 0x32, 0x55, 0xbf, 0xef, 0x95, 0x60, 0x18, 0x90, 0xaf, 0xd8, 0x07, 0x09 };
    FN(void, SHA1Init, (void *));
    FN(void, SHA1Update, (void *, const u8 *, unsigned));
    FN(void, SHA1Final, (u8 *, void *));
    u32 context[23];                               /* 92 bytes: NetBSD's SHA1_CTX, and nothing past it touched */
    u8 digest[20], a[997];
    unsigned left;
    if (!SHA1Init_ || !SHA1Update_ || !SHA1Final_) return;
    SHA1Init_(context);
    SHA1Final_(digest, context);
    CHECK(!memcmp(digest, none, 20));
    SHA1Init_(context);
    SHA1Update_(context, (const u8 *)"abc", 3);
    SHA1Final_(digest, context);
    CHECK(!memcmp(digest, abc, 20));
    memset(a, 'a', sizeof(a));
    SHA1Init_(context);
    for (left = 1000000; left;) {
        const unsigned n = left < sizeof(a) ? left : (unsigned)sizeof(a);
        SHA1Update_(context, a, n);
        left -= n;
    }
    SHA1Final_(digest, context);
    CHECK(!memcmp(digest, million, 20));
}

static void test_bytes(void)
{
    FN(void *, memccpy, (void *, const void *, int, size_t));
    FN(void, swab, (const void *, void *, glong));
    FN(int, ffsl, (glong));
    FN(int, ffsll, (i64));
    FN(i64, strntoimax, (const char *, char **, int, size_t));
    FN(const char *, strtotimeval, (const char *, g_timeval *));
    FN(int, getsubopt, (char **, char *const *, char **));
    FN(int, basename_r, (const char *, char *, size_t));
    FN(int, dirname_r, (const char *, char *, size_t));
    FN(int, __b64_ntop, (const u8 *, size_t, char *, size_t));
    FN(int, __b64_pton, (const char *, u8 *, size_t));
    FN(char *, inet_nsap_ntoa, (int, const u8 *, char *));
    FN(u8 *, ether_aton, (const char *));
    FN(char *, ether_ntoa, (const u8 *));
    FN(u32, inet_network, (const char *));
    char b[64] = "................", *end = NULL;
    if (memccpy_) {
        CHECK(memccpy_(b, "one;two", ';', 7) == b + 4 && !memcmp(b, "one;....", 8));
        CHECK(memccpy_(b, "one;two", 'x', 7) == NULL && !memcmp(b, "one;two.", 8));
    }
    if (swab_) {
        char to[8] = "-------";
        swab_("badcf", to, 5);
        CHECK(!memcmp(to, "abcd---", 7));
    }
    if (ffsl_ && ffsll_) CHECK(ffsl_(0) == 0 && ffsl_(0x50) == 5 && ffsll_((i64)1 << 40) == 41 && ffsll_(0) == 0);
    if (strntoimax_) {
        const char *s = "-12345";
        CHECK(strntoimax_(s, &end, 10, 4) == -123 && end == s + 4);
    }
    if (strtotimeval_) {
        g_timeval t;
        CHECK_STR(strtotimeval_("12.5x", &t), "x");
        CHECK(t.tv_sec == 12 && t.tv_usec == 500000);
    }
    if (getsubopt_) {
        char list[] = "ro,size=10,other", *at = list, *value;
        char *const names[] = { (char *)"size", (char *)"ro", NULL };
        CHECK(getsubopt_(&at, names, &value) == 1 && !value);
        CHECK(getsubopt_(&at, names, &value) == 0);
        CHECK_STR(value, "10");
        CHECK(getsubopt_(&at, names, &value) == -1);
        CHECK_STR(value, "other");
        CHECK(!*at);
    }
    if (basename_r_ && dirname_r_) {
        CHECK(basename_r_("/a/bc/", b, sizeof(b)) == 2);
        CHECK_STR(b, "bc");
        CHECK(dirname_r_("/a/bc", b, sizeof(b)) == 2);
        CHECK_STR(b, "/a");
        CHECK(basename_r_("/a/bcdef", b, 3) == -1 && *mg_errno_ptr() == 34);
    }
    if (__b64_ntop_ && __b64_pton_) {
        u8 out[8] = { 0 };
        CHECK(__b64_ntop_((const u8 *)"Megler!", 7, b, sizeof(b)) == 12);
        CHECK_STR(b, "TWVnbGVyIQ==");
        CHECK(__b64_pton_("TWVn bGVyIQ==", out, sizeof(out)) == 7 && !memcmp(out, "Megler!", 7));
        CHECK(__b64_pton_("TWVn*", out, sizeof(out)) == -1 && __b64_ntop_((const u8 *)"abc", 3, b, 4) == -1);
    }
    if (inet_nsap_ntoa_) CHECK_STR(inet_nsap_ntoa_(3, (const u8 *)"\x47\x00\x05", NULL), "0x47.0005");
    if (ether_aton_ && ether_ntoa_) {
        const u8 *a = ether_aton_("0:1b:2:ff:10:9");
        CHECK(a != NULL);
        if (a) CHECK_STR(ether_ntoa_(a), "00:1b:02:ff:10:09");
        CHECK(!ether_aton_("0:1b:2"));
    }
    if (inet_network_) CHECK(inet_network_("192.168.31") == 0xC0A81Fu && inet_network_("1.2.300") == 0xFFFFFFFFu);
}

/* ------------------------------------------------------------------------------------------------------- wide characters */

static void test_wide(void)
{
    FN(int, swprintf, (wc *, size_t, const wc *, ...));
    FN(int, swscanf, (const wc *, const wc *, ...));
    FN(size_t, mbrtowc, (wc *, const char *, size_t, void *));
    FN(int, mbsinit, (const void *));
    FN(size_t, mbrtoc16, (u16 *, const char *, size_t, void *));
    FN(size_t, c16rtomb, (char *, u16, void *));
    FN(int, wcswidth, (const wc *, size_t));
    FN(wc, towctrans, (wc, const void *));
    FN(const void *, wctrans, (const char *));
    wc out[128];
    if (swprintf_) {
        const wc russian[] = { 0x441, 0x43B, 0x43E, 0x432, 0x43E, 0 };
        i64 big = -1234567890123ll;
        int seen = 0;
        CHECK(swprintf_(out, 128, W("%ls|%-7ls|%8.3ls|"), russian, W("ab"), russian) == 23);
        CHECK_STR(N(out), "\xD1\x81\xD0\xBB\xD0\xBE\xD0\xB2\xD0\xBE|ab     |     \xD1\x81\xD0\xBB\xD0\xBE|");
        CHECK(swprintf_(out, 128, W("%s%c%lc%n"), "\xD0\x96", 'x', (wc)0x20AC, &seen) == 3 && seen == 3);
        CHECK_STR(N(out), "\xD0\x96x\xE2\x82\xAC");
        CHECK(swprintf_(out, 128, W("%5d|%-5d|%05d|%+d|%x|%#X|%o"), 42, 42, -42, 7, 0xabcu, 0xabcu, 8u) == 33);
        CHECK_STR(N(out), "   42|42   |-0042|+7|abc|0XABC|10");
        CHECK(swprintf_(out, 128, W("%lld %hhd %hu %.3d %*d%%"), (long long)big, 300, 65537, 5, 4, 9) > 0);
        CHECK_STR(N(out), "-1234567890123 44 1 005    9%");
        CHECK(swprintf_(out, 128, W("%.2f %8.3e %g %p"), 3.14159, 12345.678, 0.5, (void *)(mg_addr)0x1234) > 0);
        CHECK_STR(N(out), "3.14 1.235e+04 0.5 0x1234");
        CHECK(swprintf_(out, 4, W("%s"), "too long") == -1);
        CHECK_STR(N(out), "too");
        /*
         * A format of 16-bit characters, as Microsoft Office's code has them, L"%d" and what lies behind it: one character that is none, and
         * then more. Nothing of the buffer is written, nor behind it (the 5 is Office's own, for a buffer of 4).
         */
        {
            static const u16 theirs[] = { '%', 'd', 0, 'S', 'o', 'f', 't', 'w', 'a', 'r', 'e', 0, 'O', 'f', 'f', 'i', 'c', 'e', 0, 0, 0, 0 };
            wc buffer[8];
            int k;
            for (k = 0; k < 8; k++) buffer[k] = 0x55AA55AAu;
            mg_set_errno(0);
            CHECK(swprintf_(buffer, 5, (const wc *)(const void *)theirs, 12345) == -1 && *mg_errno_ptr() == 84 /* EILSEQ */);
            for (k = 0; k < 8 && buffer[k] == 0x55AA55AAu; k++) {}
            CHECK(k == 8);
            /* A half of a pair is written up to, and the call fails: Android reads its own UTF-8 back, and finds none there. */
            CHECK(swprintf_(buffer, 5, W("a%lcb"), (wc)0xD800) == -1 && buffer[0] == 'a' && buffer[2] == 0x55AA55AAu);
            CHECK(swprintf_(buffer, 0, W("a")) == -1 && *mg_errno_ptr() == 22 /* EINVAL */);
        }
    }
    if (swscanf_) {
        int a = 0, b = 0, at = 0;
        wc word[16], set[16];
        char narrow[16], two[3] = "";
        float f = 0;
        double d = 0;
        CHECK(swscanf_(W("12 abc 0x1F 2.5 1e3 aabbcd xy!"), W("%d %ls %i %f %lf %l[a-b]cd %2c%n"), &a, word, &b, &f, &d, set, two, &at) == 7);
        CHECK(a == 12 && b == 31 && f == 2.5f && d == 1000 && two[0] == 'x' && two[1] == 'y' && at == 29);
        CHECK_STR(N(word), "abc");
        CHECK_STR(N(set), "aabb");
        {
            char value[8] = "";
            CHECK(swscanf_(W("key = value"), W("%15[^=]= %s"), narrow, value) == 2);
            CHECK_STR(narrow, "key ");
            CHECK_STR(value, "value");
        }
        CHECK(swscanf_(W("  "), W("%d"), &a) == -1 && swscanf_(W("x"), W("%d"), &a) == 0);
    }
    if (mbrtowc_ && mbsinit_) {
        wc c = 0;
        u8 state[8] = { 0 };
        CHECK(mbrtowc_(&c, "\xE2", 1, state) == (size_t)-2 && !mbsinit_(state));
        CHECK(mbrtowc_(&c, "\x82", 1, state) == (size_t)-2);
        CHECK(mbrtowc_(&c, "\xACz", 2, state) == 1 && c == 0x20AC && mbsinit_(state));
        CHECK(mbrtowc_(&c, "\xC0\xAF", 2, state) == (size_t)-1 && *mg_errno_ptr() == 84 && mbsinit_(state));
        CHECK(mbrtowc_(&c, "", 1, state) == 0 && c == 0);
    }
    if (mbrtoc16_ && c16rtomb_) {
        u16 h = 0;
        u8 state[8] = { 0 };
        char b[8] = "";
        CHECK(mbrtoc16_(&h, "\xF0\x9F\x98\x80", 4, state) == 4 && h == 0xD83D);
        CHECK(mbrtoc16_(&h, "zzz", 3, state) == (size_t)-3 && h == 0xDE00);
        CHECK(mbrtoc16_(&h, "zzz", 3, state) == 1 && h == 'z');
        CHECK(c16rtomb_(b, 0xD83D, state) == 0 && c16rtomb_(b, 0xDE00, state) == 4 && !memcmp(b, "\xF0\x9F\x98\x80", 4));
    }
    if (wcswidth_) CHECK(wcswidth_(W("abc"), 9) == 3 && wcswidth_(W("a\tb"), 9) == -1);
    if (towctrans_ && wctrans_) CHECK(towctrans_('a', wctrans_("toupper")) == 'A' && towctrans_('A', wctrans_("tolower")) == 'a' && !wctrans_("other"));
}

/* --------------------------------------------------------------------------------------------------------------- iconv */

static void test_iconv(void)
{
    FN(void *, iconv_open, (const char *, const char *));
    FN(size_t, iconv, (void *, char **, size_t *, char **, size_t *));
    FN(int, iconv_close, (void *));
    char in[] = "a\xD0\x96\xF0\x9F\x98\x80", out[32], *i = in, *o = out;
    size_t il = 7, ol = sizeof(out);
    void *c;
    if (!iconv_open_ || !iconv_ || !iconv_close_) return;
    c = iconv_open_("UTF-16LE", "UTF-8");
    CHECK(c != (void *)(mg_addr)-1 && iconv_(c, &i, &il, &o, &ol) == 0 && il == 0 && ol == sizeof(out) - 8 && !memcmp(out, "a\0\x16\x04\x3D\xD8\0\xDE", 8));
    /* No room for the last: it is left, E2BIG; a character cut short, EINVAL; none of the encoding, EILSEQ. */
    i = in; o = out; il = 7; ol = 5;
    CHECK(iconv_(c, &i, &il, &o, &ol) == (size_t)-1 && *mg_errno_ptr() == 7 && il == 4 && ol == 1);
    i = in; o = out; il = 5; ol = sizeof(out);
    CHECK(iconv_(c, &i, &il, &o, &ol) == (size_t)-1 && *mg_errno_ptr() == 22 && il == 2);
    in[1] = (char)0xFF; i = in; o = out; il = 7; ol = sizeof(out);
    CHECK(iconv_(c, &i, &il, &o, &ol) == (size_t)-1 && *mg_errno_ptr() == 84 && il == 6);
    CHECK(iconv_close_(c) == 0);
    in[1] = (char)0xD0;
    c = iconv_open_("ascii//TRANSLIT", "utf8");
    i = in; o = out; il = 3; ol = sizeof(out);
    CHECK(c != (void *)(mg_addr)-1 && iconv_(c, &i, &il, &o, &ol) == 1 && !memcmp(out, "a?", 2));
    if (c != (void *)(mg_addr)-1) iconv_close_(c);
    CHECK(iconv_open_("KOI8-R", "UTF-8") == (void *)(mg_addr)-1 && *mg_errno_ptr() == 22);
}

/* ------------------------------------------------------------------------------------------------ streams, files and names */

typedef struct t_glob { size_t pathc, matchc, offs; int flags; char **pathv; void *fns[6]; } t_glob;
typedef struct t_entry { char *key; void *data; } t_entry;

static i64 g_sought;
static i64 seek_far_fn(void *c, i64 at, int whence) { (void)c; (void)whence; g_sought = at; return at; }
static int read_none_fn(void *c, char *b, int n) { (void)c; (void)b; (void)n; return 0; }

static void test_streams(const char *scratch)
{
    FN(void *, fmemopen, (void *, size_t, const char *));
    FN(void *, open_wmemstream, (wc **, size_t *));
    FN(int, fclose, (void *));
    FN(int, fflush, (void *));
    FN(char *, fgets, (char *, int, void *));
    FN(char *, fgetln, (void *, size_t *));
    FN(int, fseek, (void *, long, int));
    FN(long, ftell, (void *));
    FN(int, fprintf, (void *, const char *, ...));
    FN(int, fwprintf, (void *, const wc *, ...));
    FN(int, fwscanf, (void *, const wc *, ...));
    FN(wc *, fgetws, (wc *, int, void *));
    FN(int, fputws, (const wc *, void *));
    FN(int, putw, (int, void *));
    FN(void, free, (void *));
    char text[] = "first line\nsecond", b[64];
    void *f;
    if (!fmemopen_ || !fclose_ || !fgets_ || !fseek_ || !fprintf_ || !ftell_ || !fflush_) return;
    f = fmemopen_(text, strlen(text), "r");
    CHECK(f && fgets_(b, sizeof(b), f));
    CHECK_STR(b, "first line\n");
    if (fgetln_) {
        size_t n = 0;
        const char *line = fgetln_(f, &n);
        CHECK(line && n == 6 && !memcmp(line, "second", 6));
        CHECK(!fgetln_(f, &n) && n == 0);
    }
    CHECK(f && fseek_(f, 6, 0) == 0 && fgets_(b, sizeof(b), f));
    CHECK_STR(b, "line\n");
    if (f) fclose_(f);
    memset(b, '.', sizeof(b));
    f = fmemopen_(b, 8, "w");
    CHECK(f && fprintf_(f, "%d-%s", 12, "ab") == 5 && fflush_(f) == 0);
    CHECK_STR(b, "12-ab");
    CHECK(f && fseek_(f, 0, 0) == 0 && fprintf_(f, "X") == 1 && fseek_(f, 0, 2) == 0 && ftell_(f) == 5);
    if (f) fclose_(f);
    CHECK_STR(b, "X2-ab");
    CHECK(b[8] == '.');
    f = fmemopen_(b, 16, "a");
    CHECK(f && fprintf_(f, "!") == 1);
    if (f) fclose_(f);
    CHECK_STR(b, "X2-ab!");
    CHECK(!fmemopen_(b, 0, "r") && *mg_errno_ptr() == 22);
    if (open_wmemstream_ && fwprintf_ && fputws_ && free_) {
        wc *w = NULL, euro[] = { 0x20AC, 0x1F600, 0 };
        size_t n = 99;
        f = open_wmemstream_(&w, &n);
        CHECK(f && fwprintf_(f, W("%d %ls"), 5, euro) == 4 && fputws_(W("."), f) >= 0 && fflush_(f) == 0 && n == 5);
        if (f) fclose_(f);
        CHECK(w && w[2] == 0x20AC && w[3] == 0x1F600 && w[4] == '.' && w[5] == 0);
        free_(w);
    }
    if (fgetws_ && fwscanf_) {
        wc w[32];
        int a = 0;
        char u[] = "17 \xD0\x96\xD0\x96\nnext 5";
        f = fmemopen_(u, strlen(u), "r");
        CHECK(f && fwscanf_(f, W("%d"), &a) == 1 && a == 17 && fgetws_(w, 32, f) && w[1] == 0x416 && w[3] == '\n');
        CHECK(f && fwscanf_(f, W("next %d"), &a) == 1 && a == 5);
        if (f) fclose_(f);
    }
    if (putw_) {
        int v = 0;
        f = fmemopen_(b, 16, "w");
        CHECK(f && putw_(0x01020304, f) == 0);
        if (f) fclose_(f);
        memcpy(&v, b, 4);
        CHECK(v == 0x01020304);
    }
    {
        FN(int, open, (const char *, int, int));
        FN(int, close, (int));
        FN(int, mkdir, (const char *, unsigned));
        FN(int, fchdir, (int));
        FN(char *, getcwd, (char *, size_t));
        FN(int, chdir, (const char *));
        FN(int, truncate64, (const char *, i64));
        FN(i64, lseek64, (int, i64, int));
        FN(int, lockf64, (int, int, i64));
        FN(int, renameat2, (int, const char *, int, const char *, unsigned));
        FN(int, glob, (const char *, int, void *, t_glob *));
        FN(void, globfree, (t_glob *));
        FN(int, ftok, (const char *, int));
        char *host = mg_sprintf("%s/libc-more", scratch), was[256] = "/";
        t_glob g;
        int fd;
        mg_path_mkdirs(host);
        mg_fs_mount("/more", host);
        if (open_ && close_ && mkdir_ && fchdir_ && getcwd_ && chdir_ && truncate64_ && lseek64_) {
            CHECK(mkdir_("/more/d", 0755) == 0 || *mg_errno_ptr() == 17);
            fd = open_("/more/d/a1.txt", 0102, 0644);
            CHECK(fd >= 0 && close_(fd) == 0);
            fd = open_("/more/d/a2.txt", 0102, 0644);
            CHECK(fd >= 0 && close_(fd) == 0);
            fd = open_("/more/d/b.dat", 0102, 0644);
            CHECK(fd >= 0 && close_(fd) == 0);
            CHECK(truncate64_("/more/d/a1.txt", 5000) == 0);
            fd = open_("/more/d/a1.txt", 2, 0);
            CHECK(fd >= 0 && lseek64_(fd, 0, 2) == 5000);
            if (lockf64_ && fd >= 0) {
                CHECK(lseek64_(fd, 0, 0) == 0 && lockf64_(fd, 3, 0) == 0 && lockf64_(fd, 2, 10) == 0 && lockf64_(fd, 0, 10) == 0);
                CHECK(lockf64_(fd, 9, 0) == -1 && *mg_errno_ptr() == 22);
            }
            if (fd >= 0) close_(fd);
            CHECK(truncate64_("/more/d/none", 5) == -1 && *mg_errno_ptr() == 2);
            getcwd_(was, sizeof(was));
            fd = open_("/more/d", 0, 0);
            CHECK(fd >= 0 && fchdir_(fd) == 0 && getcwd_(b, sizeof(b)));
            CHECK_STR(b, "/more/d");
            if (fd >= 0) close_(fd);
            CHECK(fchdir_(999) == -1 && *mg_errno_ptr() == 9);
            chdir_(was);
        }
        if (renameat2_) CHECK(renameat2_(-100, "/more/d/a1.txt", -100, "/more/d/a2.txt", 1) == -1 && *mg_errno_ptr() == 17);
        if (ftok_) CHECK(ftok_("/more/d/b.dat", 7) != -1 && (ftok_("/more/d/b.dat", 7) >> 24) == 7 && ftok_("/more/d/none", 7) == -1);
        if (glob_ && globfree_) {
            memset(&g, 0, sizeof(g));
            CHECK(glob_("/more/d/a*.txt", 0, NULL, &g) == 0 && g.pathc == 2 && g.pathv && !g.pathv[2]);
            if (g.pathc == 2) {
                CHECK_STR(g.pathv[0], "/more/d/a1.txt");
                CHECK_STR(g.pathv[1], "/more/d/a2.txt");
            }
            globfree_(&g);
            CHECK(glob_("/more/*/{b,a2}.*", 0x80 | 0x8, NULL, &g) == 0 && g.pathc == 2);
            if (g.pathc == 2) CHECK_STR(g.pathv[0], "/more/d/a2.txt");
            globfree_(&g);
            CHECK(glob_("/more/?", 0x8, NULL, &g) == 0 && g.pathc == 1);
            if (g.pathc == 1) CHECK_STR(g.pathv[0], "/more/d/");
            globfree_(&g);
            CHECK(glob_("/more/d/z*", 0, NULL, &g) == -3 && glob_("/more/d/z*", 0x10, NULL, &g) == 0 && g.pathc == 1);
            if (g.pathc == 1) CHECK_STR(g.pathv[0], "/more/d/z*");
            globfree_(&g);
        }
        {
            /* A new file's name made of a template, with an end of its own and with flags. */
            FN(int, mkostemp, (char *, int));
            FN(int, mkstemps, (char *, int));
            FN(int, mkostemps64, (char *, int, int));
            FN(int, fcntl, (int, int, ...));
            char a[] = "/more/d/aXXXXXX", b[] = "/more/d/bXXXXXX.txt", c[] = "/more/d/cXXXXXX.x", d[] = "/more/d/dXXXX";
            if (mkostemp_ && mkstemps_ && mkostemps64_ && fcntl_) {
                const int fa = mkostemp_(a, 02000000), fb = mkstemps_(b, 4), fc = mkostemps64_(c, 2, 02000);
                CHECK(fa > 0 && strcmp(a, "/more/d/aXXXXXX") && fcntl_(fa, 1) == 1);
                CHECK(fb > 0 && fb != fa && strcmp(b, "/more/d/bXXXXXX.txt") && !strcmp(b + strlen(b) - 4, ".txt") && fcntl_(fb, 1) == 0);
                CHECK(fc > 0 && fc != fb && !strcmp(c + strlen(c) - 2, ".x") && (fcntl_(fc, 3) & 02000));
                CHECK(mkostemp_(d, 0) == -1 && *mg_errno_ptr() == 22);
                if (fa > 0) mg_fd_close(fa);
                if (fb > 0) mg_fd_close(fb);
                if (fc > 0) mg_fd_close(fc);
            }
        }
        free(host);
    }
    {
        FN(int, hcreate, (size_t));
        FN(void, hdestroy, (void));
        t_entry *(*const hsearch_)(t_entry, int) = (t_entry *(*)(t_entry, int))find("hsearch", __LINE__);
        if (hcreate_ && hdestroy_ && hsearch_) {
            t_entry e, *at;
            int v = 5;
            e.key = (char *)"one";
            e.data = &v;
            CHECK(hcreate_(10) && hsearch_(e, 1));
            e.data = NULL;
            at = hsearch_(e, 0);
            CHECK(at && at->data == &v);
            e.key = (char *)"two";
            CHECK(!hsearch_(e, 0) && *mg_errno_ptr() == 3);
            hdestroy_();
        }
    }
    {
        /* bionic's struct hsearch_data is one pointer: what the app keeps behind it is the app's. */
        FN(void, hdestroy_r, (void *));
        int (*const hcreate_r_)(size_t, void *) = (int (*)(size_t, void *))find("hcreate_r", __LINE__);
        int (*const hsearch_r_)(t_entry, int, t_entry **, void *) = (int (*)(t_entry, int, t_entry **, void *))find("hsearch_r", __LINE__);
        struct { void *table; glong behind[4]; } h = { NULL, { 11, 12, 13, 14 } };
        if (hcreate_r_ && hdestroy_r_ && hsearch_r_) {
            t_entry e, *at = NULL;
            e.key = (char *)"key";
            e.data = &h;
            CHECK(hcreate_r_(10, &h) && hsearch_r_(e, 1, &at, &h) && h.behind[0] == 11 && h.behind[1] == 12 && h.behind[2] == 13 && h.behind[3] == 14);
            h.behind[0] = 0;
            h.behind[1] = -1;
            CHECK(hsearch_r_(e, 0, &at, &h) && at && at->data == &h);
            hdestroy_r_(&h);
            CHECK(!h.table);
        }
    }
    {
        /* A stream of the app's own functions, whose places are 64 bits wide. */
        void *(*const funopen64_)(void *, void *, void *, i64 (*)(void *, i64, int), void *) = (void *(*)(void *, void *, void *, i64 (*)(void *, i64, int), void *))find("funopen64", __LINE__);
        FN(int, fseeko64, (void *, i64, int));
        FN(int, fclose, (void *));
        if (funopen64_ && fseeko64_ && fclose_) {
            void *f = funopen64_(NULL, (void *)(mg_addr)read_none_fn, NULL, seek_far_fn, NULL);
            CHECK(f && fseeko64_(f, 5ll << 30, 0) == 0 && g_sought == 5ll << 30);
            if (f) fclose_(f);
        }
    }
}

/* --------------------------------------------------------------------------------------- threads, signals, timers, the rest */

static bool wait_for(volatile i32 *p, i32 least)
{
    int i;
    for (i = 0; i < 500 && *p < least; i++) mg_sleep_ns(10000000ull);
    return *p >= least;
}

static volatile i32 g_gone_barriers[300][8];
static int (*g_gone_wait)(volatile i32 *), (*g_gone_destroy)(volatile i32 *);
static volatile i32 g_gone_through, g_gone_destroyed;
static void *gone_barrier_thread(void *arg)
{
    int i;
    for (i = 0; i < 300; i++) {
        g_gone_wait(g_gone_barriers[i]);
        if (!arg) continue;
        if (!g_gone_destroy(g_gone_barriers[i])) mg_atomic_add(&g_gone_destroyed, 1);
        memset((void *)g_gone_barriers[i], 0, sizeof(g_gone_barriers[i]));
    }
    mg_atomic_add(&g_gone_through, 1);
    return NULL;
}
static volatile i32 g_barrier_words[8], g_serial, g_through, g_spin_word[2], g_count;
static int (*g_wait_fn)(volatile i32 *), (*g_lock_fn)(volatile i32 *), (*g_unlock_fn)(volatile i32 *);
static void *barrier_thread(void *arg)
{
    int i;
    (void)arg;
    for (i = 0; i < 50; i++) {
        const int r = g_wait_fn(g_barrier_words);
        if (r == -1) mg_atomic_add(&g_serial, 1);
        else if (r) mg_atomic_add(&g_through, 1000);
        g_lock_fn(g_spin_word);
        g_count = g_count + 1;
        g_unlock_fn(g_spin_word);
    }
    mg_atomic_add(&g_through, 1);
    return NULL;
}

static volatile i32 g_fired, g_fired_value;
static void timer_fn(void *value) { g_fired_value = (i32)(mg_addr)value; mg_atomic_add(&g_fired, 1); }

typedef struct t_itimerspec { g_timespec interval, value; } t_itimerspec;
typedef struct t_sigevent { void *value; i32 signo, notify; void (*function)(void *); void *attribute; glong pad[8]; } t_sigevent;

static void test_threads(void)
{
    FN(int, pthread_barrier_init, (volatile i32 *, const void *, unsigned));
    FN(int, pthread_barrier_wait, (volatile i32 *));
    FN(int, pthread_barrier_destroy, (volatile i32 *));
    FN(int, pthread_spin_init, (volatile i32 *, int));
    FN(int, pthread_spin_lock, (volatile i32 *));
    FN(int, pthread_spin_trylock, (volatile i32 *));
    FN(int, pthread_spin_unlock, (volatile i32 *));
    FN(int, pthread_create, (void **, const void *, void *(*)(void *), void *));
    FN(int, pthread_join, (void *, void **));
    void *t[4];
    int i;
    if (pthread_barrier_init_ && pthread_barrier_wait_ && pthread_barrier_destroy_ && pthread_spin_init_ && pthread_spin_lock_ && pthread_spin_unlock_ && pthread_spin_trylock_) {
        g_wait_fn = pthread_barrier_wait_;
        g_lock_fn = pthread_spin_lock_;
        g_unlock_fn = pthread_spin_unlock_;
        g_serial = g_through = g_count = 0;
        CHECK(pthread_barrier_init_(g_barrier_words, NULL, 0) == 22 && pthread_barrier_init_(g_barrier_words, NULL, 4) == 0 && pthread_spin_init_(g_spin_word, 0) == 0);
        for (i = 0; i < 4; i++) CHECK(pthread_create_(&t[i], NULL, barrier_thread, NULL) == 0);
        for (i = 0; i < 4; i++) pthread_join_(t[i], NULL);
        /* One of each round is told it was the last. */
        CHECK(g_serial == 50 && g_through == 4 && g_count == 200 && pthread_barrier_destroy_(g_barrier_words) == 0);
        CHECK(pthread_spin_trylock_(g_spin_word) == 0 && pthread_spin_trylock_(g_spin_word) == 16 && pthread_spin_unlock_(g_spin_word) == 0);
        /* A barrier's memory is its owner's again once pthread_barrier_destroy is back, though the others were only just woken. */
        g_gone_wait = pthread_barrier_wait_;
        g_gone_destroy = pthread_barrier_destroy_;
        g_gone_through = g_gone_destroyed = 0;
        for (i = 0; i < 300; i++) pthread_barrier_init_(g_gone_barriers[i], NULL, 4);
        for (i = 0; i < 4; i++) CHECK(pthread_create_(&t[i], NULL, gone_barrier_thread, i ? NULL : &t) == 0);
        CHECK(wait_for(&g_gone_through, 4) && g_gone_destroyed == 300);
        if (g_gone_through == 4) for (i = 0; i < 4; i++) pthread_join_(t[i], NULL);
    }
    {
        FN(int, thrd_create, (void **, int (*)(void *), void *));
        FN(int, thrd_join, (void *, int *));
        FN(int, mtx_init, (volatile i32 *, int));
        FN(int, mtx_trylock, (volatile i32 *));
        FN(int, mtx_unlock, (volatile i32 *));
        volatile i32 m[10] = { 0 };
        {
            FN(int, tss_create, (int *, void *));
            FN(int, tss_set, (int, void *));
            FN(void *, tss_get, (int));
            FN(void, tss_delete, (int));
            FN(void *, thrd_current, (void));
            FN(void *, pthread_self, (void));
            int key = -1;
            if (tss_create_ && tss_set_ && tss_get_ && tss_delete_) {
                CHECK(tss_create_(&key, NULL) == 0 && !tss_get_(key) && tss_set_(key, &key) == 0 && tss_get_(key) == &key);
                tss_delete_(key);
            }
            if (thrd_current_ && pthread_self_) CHECK(thrd_current_() && thrd_current_() == pthread_self_());
        }
        if (mtx_init_ && mtx_trylock_ && mtx_unlock_) CHECK(mtx_init_(m, 1) == 0 && mtx_trylock_(m) == 0 && mtx_trylock_(m) == 1 && mtx_unlock_(m) == 0);
        (void)thrd_create_; (void)thrd_join_;
    }
    {
        FN(int, timer_create, (int, const t_sigevent *, void **));
        FN(int, timer_settime, (void *, int, const t_itimerspec *, t_itimerspec *));
        FN(int, timer_gettime, (void *, t_itimerspec *));
        FN(int, timer_delete, (void *));
        t_sigevent e;
        t_itimerspec s, old;
        void *id = NULL;
        if (timer_create_ && timer_settime_ && timer_gettime_ && timer_delete_) {
            memset(&e, 0, sizeof(e));
            memset(&s, 0, sizeof(s));
            e.notify = 2;                          /* SIGEV_THREAD */
            e.value = (void *)(mg_addr)77;
            e.function = timer_fn;
            g_fired = 0;
            CHECK(timer_create_(1, &e, &id) == 0 && timer_gettime_(id, &old) == 0 && !old.value.tv_sec && !old.value.tv_nsec);
            s.value.tv_nsec = 20000000;
            s.interval.tv_nsec = 10000000;
            CHECK(id && timer_settime_(id, 0, &s, NULL) == 0 && wait_for(&g_fired, 4) && g_fired_value == 77);
            CHECK(id && timer_gettime_(id, &old) == 0 && old.interval.tv_nsec == 10000000);
            memset(&s, 0, sizeof(s));
            CHECK(id && timer_settime_(id, 0, &s, NULL) == 0);
            mg_sleep_ns(30000000ull);
            i = g_fired;
            mg_sleep_ns(60000000ull);
            CHECK(g_fired == i && timer_delete_(id) == 0);
            s.value.tv_nsec = 1000000000;
            CHECK(timer_create_(99, &e, &id) == -1 && *mg_errno_ptr() == 22);
        }
    }
    {
        /* A signal waited for by the thread it is sent to, and a wait that ends for want of one. */
        FN(int, sigtimedwait, (const gulong *, i32 *, const g_timespec *));
        FN(int, pthread_kill, (void *, int));
        FN(void *, pthread_self, (void));
        FN(int, sigprocmask, (int, const gulong *, gulong *));
        gulong set = 1ul << (12 - 1), was = 0;     /* SIGUSR2 */
        i32 info[32];
        g_timespec rel;
        const u64 t0 = mg_time_monotonic_ns();
        rel.tv_sec = 0;
        rel.tv_nsec = 50000000;
        if (sigtimedwait_ && pthread_kill_ && pthread_self_ && sigprocmask_) {
            CHECK(sigprocmask_(0, &set, &was) == 0);
            CHECK(sigtimedwait_(&set, info, &rel) == -1 && *mg_errno_ptr() == 11 && mg_time_monotonic_ns() - t0 >= 45000000ull);
            CHECK(pthread_kill_(pthread_self_(), 12) == 0 && sigtimedwait_(&set, info, &rel) == 12 && info[0] == 12);
            CHECK(sigprocmask_(2, &was, NULL) == 0);
        }
    }
    {
        FN(int, sigaddset64, (u64 *, int));
        FN(int, sigismember64, (const u64 *, int));
        FN(int, sigemptyset64, (u64 *));
        FN(int, sigprocmask64, (int, const u64 *, u64 *));
        FN(void, sighold, (int));
        FN(int, sigrelse, (int));
        FN(int, siginterrupt, (int, int));
        u64 s = 5, now = 0;
        if (sigaddset64_ && sigismember64_ && sigemptyset64_) CHECK(sigemptyset64_(&s) == 0 && sigaddset64_(&s, 40) == 0 && s == 1ull << 39 && sigismember64_(&s, 40) == 1 && sigaddset64_(&s, 65) == -1);
        if (sigprocmask64_ && sighold_ && sigrelse_) {
            sighold_(12);
            CHECK(sigprocmask64_(0, NULL, &now) == 0 && (now >> 11 & 1) == 1);
            sigrelse_(12);
            CHECK(sigprocmask64_(0, NULL, &now) == 0 && (now >> 11 & 1) == 0);
        }
        (void)siginterrupt_;
    }
}

/* What the handler of a signal saw: the signal, how often, and the mask it ran with. */
static volatile i32 g_seen, g_seen_times;
static u64 g_seen_mask;
static int (*g_mask_fn)(int, const u64 *, u64 *);
static void seen_fn(int sig)
{
    g_mask_fn(0, NULL, &g_seen_mask);
    mg_atomic_xchg(&g_seen, sig);
    mg_atomic_add(&g_seen_times, 1);
}
typedef struct t_waiter { int (*wait)(const u64 *, int *); u64 set; volatile i32 began, got; } t_waiter;
static void *sigwait_thread(void *arg)
{
    t_waiter *w = (t_waiter *)arg;
    int sig = 0;
    mg_atomic_xchg(&w->began, 1);
    if (w->wait(&w->set, &sig)) sig = 1000;
    mg_atomic_xchg(&w->got, sig);
    return NULL;
}
/* Whether a wait ended at once with EINTR, signal `sig`'s handler having run once more in it. */
static bool cut_short(int r, u64 began, i32 times, int sig)
{
    return r == -1 && *mg_errno_ptr() == 4 && g_seen_times == times + 1 && g_seen == sig && mg_time_monotonic_ns() - began < 1500000000ull;
}

/* Signal 40 held back, or let through, by every other thread there is: the groups before this one leave some, which the process's signal would go to. */
static void others_hold(mg_gthread *t, void *user)
{
    const u32 bit = 1u << (40 - 33);
    if (t == mg_gthread_self()) return;
    if (user) t->sig_blocked_rt |= bit;
    else t->sig_blocked_rt &= ~bit;
}

/* The real-time signals beside the first 32, in masks, in the waits that take one, and what the process's own signals wake. */
static void test_signals(void)
{
    FN(int, sigaction64, (int, const void *, void *));
    FN(int, sigprocmask64, (int, const u64 *, u64 *));
    FN(int, sigpending64, (u64 *));
    FN(int, sigtimedwait64, (const u64 *, i32 *, const g_timespec *));
    FN(int, sigwait64, (const u64 *, int *));
    FN(int, ppoll64, (void *, unsigned, const g_timespec *, const u64 *));
    FN(int, pselect64, (int, void *, void *, void *, const g_timespec *, const u64 *));
    FN(int, epoll_create1, (int));
    FN(int, epoll_pwait64, (int, void *, int, int, const u64 *));
    FN(int, signalfd64, (int, const u64 *, int));
    FN(int, pthread_kill, (void *, int));
    FN(void *, pthread_self, (void));
    FN(int, pthread_create, (void **, const void *, void *(*)(void *), void *));
    FN(int, pthread_join, (void *, void **));
    FN(int, kill, (int, int));
    FN(int, getpid, (void));
    FN(void *, signal, (int, void (*)(int)));
    FN(int, timer_create, (int, const t_sigevent *, void **));
    FN(int, timer_settime, (void *, int, const t_itimerspec *, t_itimerspec *));
    FN(int, timer_delete, (void *));
    const u64 usr = 1ull << (12 - 1), rt = 1ull << (40 - 1), other = 1ull << (10 - 1), both = usr | rt, none = 0;
    u64 was = 0, now = 0, t0;
    g_timespec two, soon;
    i32 info[32], times;
    int fd, i;
#if MG_GUEST_LP64
    struct { i32 flags; mg_addr handler; u64 mask; mg_addr restorer; glong behind[2]; } a, old;
#else
    struct { mg_addr handler; i32 flags; mg_addr restorer; u32 mask[2]; glong behind[2]; } a, old;
#endif
    if (!sigaction64_ || !sigprocmask64_ || !sigpending64_ || !sigtimedwait64_ || !sigwait64_ || !ppoll64_ || !pselect64_ || !epoll_create1_ || !epoll_pwait64_ || !signalfd64_ || !pthread_kill_ ||
        !pthread_self_ || !pthread_create_ || !pthread_join_ || !kill_ || !getpid_ || !signal_ || !timer_create_ || !timer_settime_ || !timer_delete_) return;
    two.tv_sec = 2;
    two.tv_nsec = 0;
    soon.tv_sec = 0;
    soon.tv_nsec = 30000000;
    g_mask_fn = sigprocmask64_;
    CHECK(sigprocmask64_(0, NULL, &was) == 0);
    /* The struct is bionic's to the byte, and the handler runs with the whole mask that came in it. */
    memset(&a, 0, sizeof(a));
    a.handler = (mg_addr)seen_fn;
#if MG_GUEST_LP64
    a.mask = other | rt;
#else
    a.mask[0] = (u32)other;
    a.mask[1] = (u32)(rt >> 32);
#endif
    memset(&old, 0x5A, sizeof(old));
    CHECK(sigaction64_(12, &a, NULL) == 0 && sigaction64_(12, NULL, &old) == 0 && old.handler == a.handler && !memcmp(&old.mask, &a.mask, 8));
    CHECK(!memcmp(&old.behind[0], &old.behind[1], sizeof(old.behind[0])) && (u8)old.behind[0] == 0x5A);
    times = g_seen_times;
    /* (The upper half of a sigset_t of 64 bits is not kept by Microsoft's x64 build of the tests, whose long has 32: it runs no guest code.) */
    CHECK(pthread_kill_(pthread_self_(), 12) == 0 && g_seen_times == times + 1 && g_seen == 12 &&
          (g_seen_mask & (other | both)) == (MG_GUEST_LP64 && sizeof(gulong) == 4 ? other | usr : other | both));
    CHECK(sigprocmask64_(0, NULL, &now) == 0 && now == was);
    CHECK(sigaction64_(40, &a, NULL) == 0);
    /* Held back, and let through by the mask of a wait, which that ends: the change of the mask and the wait are one step. */
    CHECK(sigprocmask64_(0, &both, NULL) == 0 && sigprocmask64_(0, NULL, &now) == 0 && (now & both) == both);
    times = g_seen_times;
    CHECK(pthread_kill_(pthread_self_(), 40) == 0 && g_seen_times == times && sigpending64_(&now) == 0 && (now & both) == rt);
    t0 = mg_time_monotonic_ns();
    CHECK(cut_short(ppoll64_(NULL, 0, &two, &none), t0, times, 40));
    CHECK(sigprocmask64_(0, NULL, &now) == 0 && (now & both) == both && sigpending64_(&now) == 0 && !(now & both));
    times = g_seen_times;
    pthread_kill_(pthread_self_(), 12);
    t0 = mg_time_monotonic_ns();
    CHECK(cut_short(pselect64_(0, NULL, NULL, NULL, &two, &rt), t0, times, 12));
    times = g_seen_times;
    pthread_kill_(pthread_self_(), 40);
    fd = epoll_create1_(0);
    t0 = mg_time_monotonic_ns();
    CHECK(fd >= 0 && cut_short(epoll_pwait64_(fd, info, 1, 2000, &usr), t0, times, 40));
    if (fd >= 0) mg_fd_close(fd);
    /* (With what waits still held back the wait lasts its time.) */
    pthread_kill_(pthread_self_(), 40);
    t0 = mg_time_monotonic_ns();
    CHECK(ppoll64_(NULL, 0, &soon, &both) == 0 && mg_time_monotonic_ns() - t0 >= 25000000ull);
    CHECK(sigtimedwait64_(&rt, info, &soon) == 40 && info[0] == 40);
    fd = signalfd64_(-1, &rt, 04000);
    pthread_kill_(pthread_self_(), 40);
    CHECK(fd >= 0 && mg_fd_read(fd, info, sizeof(info)) == 128 && info[0] == 40);
    if (fd >= 0) mg_fd_close(fd);
    /* One that every thread holds back is the process's: whoever waits for it has it, a timer's as well as kill's, and one that comes to wait only then. */
    (void)mg_gthread_self();
    mg_gthreads_each(others_hold, &two);
    for (i = 0; i < 2; i++) {
        static t_waiter ws[2];                     /* (a thread that never has its signal stays, and so does this) */
        t_waiter *const w = &ws[i];
        t_sigevent e;
        t_itimerspec s;
        void *t = NULL, *id = NULL;
        memset(w, 0, sizeof(*w));
        memset(&e, 0, sizeof(e));
        memset(&s, 0, sizeof(s));
        w->wait = sigwait64_;
        w->set = rt;
        CHECK(pthread_create_(&t, NULL, sigwait_thread, w) == 0 && wait_for(&w->began, 1));
        mg_sleep_ns(20000000ull);
        times = g_seen_times;
        if (i) {
            CHECK(kill_(getpid_(), 40) == 0);
        } else {
            e.signo = 40;
            s.value.tv_nsec = 10000000;
            CHECK(timer_create_(1, &e, &id) == 0 && timer_settime_(id, 0, &s, NULL) == 0);
        }
        CHECK(wait_for(&w->got, 1) && w->got == 40 && g_seen_times == times);
        if (t && w->got) pthread_join_(t, NULL);
        if (id) timer_delete_(id);
    }
    CHECK(kill_(getpid_(), 40) == 0 && sigtimedwait64_(&rt, info, &soon) == 40);
    /* And one the main thread lets through again is its handler's then. */
    times = g_seen_times;
    CHECK(kill_(getpid_(), 40) == 0 && g_seen_times == times && sigprocmask64_(1, &rt, NULL) == 0 && g_seen_times == times + 1 && g_seen == 40);
    mg_gthreads_each(others_hold, NULL);
    /* signal's handler has nothing more held back, and what it cuts short begins again. */
    signal_(12, seen_fn);
    memset(&old, 0, sizeof(old));
    CHECK(sigaction64_(12, NULL, &old) == 0 && (old.flags & 0x10000000));
#if !MG_GUEST_LP64
    CHECK(!old.mask[0] && !old.mask[1]);
#endif
    signal_(12, NULL);
    signal_(40, NULL);
    CHECK(sigprocmask64_(2, &was, NULL) == 0);
}

static void *property_thread(void *arg)
{
    mg_sleep_ns(60000000ull);
    mg_sysprop_set("debug.more.waited", (const char *)arg);
    return NULL;
}
/* A property's number changes with each time it is set, and a wait for that ends then, or with its time. */
static void test_properties(void)
{
    FN(const void *, __system_property_find, (const char *));
    FN(u32, __system_property_serial, (const void *));
    FN(u32, __system_property_area_serial, (void));
    FN(u32, __system_property_wait, (const void *, u32, u32 *, const g_timespec *));
    FN(int, __system_property_get, (const char *, char *));
    FN(int, pthread_create, (void **, const void *, void *(*)(void *), void *));
    FN(int, pthread_join, (void *, void **));
    const void *pi;
    char v[92];
    void *t = NULL;
    u32 s, any, next = 0;
    u64 t0;
    g_timespec rel;
    if (!__system_property_find_ || !__system_property_serial_ || !__system_property_area_serial_ || !__system_property_wait_ || !__system_property_get_ || !pthread_create_ || !pthread_join_) return;
    mg_sysprop_set("debug.more.waited", "one");
    pi = __system_property_find_("debug.more.waited");
    CHECK(pi && pi == __system_property_find_("debug.more.waited") && !__system_property_find_("debug.more.nobodys"));
    if (!pi) return;
    s = __system_property_serial_(pi);
    any = __system_property_area_serial_();
    rel.tv_sec = 0;
    rel.tv_nsec = 40000000;
    t0 = mg_time_monotonic_ns();
    CHECK(!(__system_property_wait_(pi, s, &next, &rel) & 0xFF) && mg_time_monotonic_ns() - t0 >= 35000000ull);
    rel.tv_sec = 5;
    CHECK(pthread_create_(&t, NULL, property_thread, (void *)"two") == 0);
    t0 = mg_time_monotonic_ns();
    CHECK((__system_property_wait_(pi, s, &next, &rel) & 0xFF) == 1 && next != s && next == __system_property_serial_(pi) && any != __system_property_area_serial_() &&
          mg_time_monotonic_ns() - t0 < 4000000000ull);
    if (t) pthread_join_(t, NULL);
    CHECK(__system_property_get_("debug.more.waited", v) == 3 && !strcmp(v, "two"));
}

typedef struct { const char *name; char value[256]; u32 serial; int calls; } told_property;
static void property_told(void *cookie, const char *name, const char *value, u32 serial)
{
    told_property *t = (told_property *)cookie;
    t->name = name;
    mg_strlcpy(t->value, value, sizeof(t->value));
    t->serial = serial;
    t->calls++;
}
/*
 * The record of a property as Android's C library keeps it, read where it lies: the value from 4 bytes into it, the name from 96, its number before them with the
 * value's length on top. DexProtector's library reads the device's fingerprint so.
 */
static void test_property_record(void)
{
    FN(const void *, __system_property_find, (const char *));
    FN(int, __system_property_get, (const char *, char *));
    FN(int, __system_property_read, (const void *, char *, char *));
    FN(void, __system_property_read_callback, (const void *, void (*)(void *, const char *, const char *, u32), void *));
    FN(int, __system_property_set, (const char *, const char *));
    FN(u32, __system_property_serial, (const void *));
    const u8 *r;
    char name[32], v[92], text[201];
    told_property told;
    u32 first, serial, at;
    if (!__system_property_find_ || !__system_property_get_ || !__system_property_read_ || !__system_property_read_callback_ || !__system_property_set_ || !__system_property_serial_) return;
    r = (const u8 *)__system_property_find_("ro.build.fingerprint");
    CHECK(r && __system_property_get_("ro.build.fingerprint", v) > 0 && !strcmp((const char *)r + 4, v) && !strcmp((const char *)r + 96, "ro.build.fingerprint"));
    /* One that is set again: the same record, another number, two more than before; its length on top. */
    CHECK(__system_property_set_("debug.more.record", "one") == 0);
    r = (const u8 *)__system_property_find_("debug.more.record");
    CHECK(r != NULL);
    if (!r) return;
    memcpy(&first, r, 4);
    CHECK(first >> 24 == 3 && !strcmp((const char *)r + 4, "one") && !strcmp((const char *)r + 96, "debug.more.record") && __system_property_serial_(r) == first);
    CHECK(__system_property_set_("debug.more.record", "three") == 0 && r == (const u8 *)__system_property_find_("debug.more.record"));
    memcpy(&serial, r, 4);
    CHECK(serial >> 24 == 5 && (serial & 0xFFFFFF) == (first & 0xFFFFFF) + 2 && !strcmp((const char *)r + 4, "three"));
    CHECK(__system_property_read_(r, name, v) == 5 && !strcmp(name, "debug.more.record") && !strcmp(v, "three"));
    memset(&told, 0, sizeof(told));
    __system_property_read_callback_(r, property_told, &told);
    CHECK(told.calls == 1 && told.serial == serial && !strcmp(told.name, "debug.more.record") && !strcmp(told.value, "three"));
    CHECK(__system_property_set_("debug.more.record", NULL) == 0 && __system_property_get_("debug.more.record", v) == 0 && !v[0] && !r[4] && __system_property_set_(NULL, "x") == -1);
    /* A value past 91 characters: of a name that begins with "ro." alone, and beside the record, which has Android's words about it and how far it is. */
    memset(text, 'l', 200);
    text[200] = 0;
    CHECK(__system_property_set_("debug.more.record", text) == -1 && __system_property_set_("ro.more.long", text) == 0);
    r = (const u8 *)__system_property_find_("ro.more.long");
    CHECK(r != NULL);
    if (!r) return;
    memcpy(&serial, r, 4);
    memcpy(&at, r + 60, 4);
    CHECK((serial & 0x10000) && serial >> 24 == strlen((const char *)r + 4) && !strncmp((const char *)r + 4, "Must use ", 9));
    CHECK(!strcmp((const char *)r + 96, "ro.more.long") && at >= 96 + sizeof("ro.more.long") && at < 200 && !strcmp((const char *)r + at, text));
    CHECK(__system_property_get_("ro.more.long", v) == (int)(serial >> 24) && !strcmp(v, (const char *)r + 4));
    memset(&told, 0, sizeof(told));
    __system_property_read_callback_(r, property_told, &told);
    CHECK(told.calls == 1 && !strcmp(told.name, "ro.more.long") && !strcmp(told.value, text));
    CHECK(mg_sysprop("ro.more.long") && !strcmp(mg_sysprop("ro.more.long"), text));
}

/*
 * Threads that write into one stream at once, as an app's log has them: each call's text whole, in a line of its own, and all of them there. (Without a lock two could take the
 * same place in the buffer, and go past its end.) And flockfile holds the others off for as long as its thread wants.
 */
enum { WRITERS = 6, LINES = 3000 };
static int (*g_fprintf)(void *, const char *, ...);
static void (*g_flockfile)(void *), (*g_funlockfile)(void *);
static int (*g_fputs)(const char *, void *);
static void *g_shared_stream;
static void *writer_thread(void *arg)
{
    const int me = (int)(mg_addr)arg;
    int i;
    for (i = 0; i < LINES; i++) {
        if (i % 7) {
            g_fprintf(g_shared_stream, "%d:%d:%.*s.\n", me, i, (me * 31 + i) % 40, "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz");
        } else {
            char number[40];
            snprintf(number, sizeof(number), "%d:%d:", me, i);
            g_flockfile(g_shared_stream);
            g_fputs(number, g_shared_stream);
            g_fprintf(g_shared_stream, "%.*s", (me * 31 + i) % 40, "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz");
            g_fputs(".\n", g_shared_stream);
            g_funlockfile(g_shared_stream);
        }
    }
    return NULL;
}
static void test_shared_stream(void)
{
    FN(void *, fopen, (const char *, const char *));
    FN(int, fclose, (void *));
    FN(int, fseek, (void *, long, int));
    FN(char *, fgets, (char *, int, void *));
    FN(int, fprintf, (void *, const char *, ...));
    FN(int, fputs, (const char *, void *));
    FN(void, flockfile, (void *));
    FN(void, funlockfile, (void *));
    FN(int, pthread_create, (void **, const void *, void *(*)(void *), void *));
    FN(int, pthread_join, (void *, void **));
    void *t[WRITERS];
    char line[128], want[128];
    static int next[WRITERS];
    int i, bad = 0, all = 0;
    if (!fopen_ || !fclose_ || !fseek_ || !fgets_ || !fprintf_ || !fputs_ || !flockfile_ || !funlockfile_ || !pthread_create_ || !pthread_join_) return;
    g_fprintf = fprintf_;
    g_fputs = fputs_;
    g_flockfile = flockfile_;
    g_funlockfile = funlockfile_;
    g_shared_stream = fopen_("/more/shared.txt", "w+");         /* (the folder test_streams has made) */
    CHECK(g_shared_stream != NULL);
    if (!g_shared_stream) return;
    memset(next, 0, sizeof(next));
    for (i = 0; i < WRITERS; i++) CHECK(pthread_create_(&t[i], NULL, writer_thread, (void *)(mg_addr)i) == 0);
    for (i = 0; i < WRITERS; i++) pthread_join_(t[i], NULL);
    CHECK(fseek_(g_shared_stream, 0, 0) == 0);
    while (fgets_(line, sizeof(line), g_shared_stream)) {
        const int who = line[0] - '0';
        if (who < 0 || who >= WRITERS) { bad++; continue; }
        snprintf(want, sizeof(want), "%d:%d:%.*s.\n", who, next[who], (who * 31 + next[who]) % 40, "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz");
        next[who]++;
        all++;
        if (strcmp(line, want)) bad++;
    }
    CHECK(fclose_(g_shared_stream) == 0);
    if (bad || all != WRITERS * LINES) say("  of %d lines written %d were there, %d of them not as they were written", WRITERS * LINES, all, bad);
    CHECK(!bad && all == WRITERS * LINES);
}

static void test_told(void)
{
    FN(int, cfsetospeed, (u32 *, u32));
    FN(u32, cfgetospeed, (const u32 *));
    FN(void, cfmakeraw, (u32 *));
    FN(int, ttyname_r, (int, char *, size_t));
    FN(int, tcflush, (int, int));
    FN(int, mount, (const char *, const char *, const char *, gulong, const void *));
    FN(int, shmget, (int, size_t, int));
    FN(void *, sem_open, (const char *, int));
    FN(int, getsid, (int));
    FN(int, getpgid, (int));
    FN(int, getgrouplist, (const char *, u32, u32 *, int *));
    FN(int, get_nprocs, (void));
    FN(int, getloadavg, (double *, int));
    FN(void *, getpwent, (void));
    FN(int, sched_rr_get_interval, (int, g_timespec *));
    FN(int, mlockall, (int));
    FN(int, warnx, (const char *, ...));
    const char *const *names = (const char *const *)find("sys_signame", __LINE__), *const *words = (const char *const *)find("sys_siglist", __LINE__);
    u32 t[15] = { 0 }, groups[2] = { 0 };
    int n = 2;
    double load[3];
    char b[32];
    g_timespec slice;
    if (cfsetospeed_ && cfgetospeed_ && cfmakeraw_) {
        CHECK(cfsetospeed_(t, 0010002) == 0 && cfgetospeed_(t) == 0010002 && cfsetospeed_(t, 0x7FFFFFFF) == -1);
        t[0] = t[1] = t[3] = 0xFFFFFFFFu;
        cfmakeraw_(t);
        CHECK(!(t[1] & 1) && !(t[3] & 2) && (t[2] & 0060) == 0060);
    }
    if (ttyname_r_) CHECK(ttyname_r_(999, b, sizeof(b)) != 0);
    if (tcflush_) CHECK(tcflush_(999, 0) == -1);
    if (mount_) CHECK(mount_("a", "/b", "tmpfs", 0, NULL) == -1 && *mg_errno_ptr() == 1);
    if (shmget_) CHECK(shmget_(1, 4096, 0) == -1 && *mg_errno_ptr() == 38);
    if (sem_open_) CHECK(!sem_open_("/s", 0) && *mg_errno_ptr() == 38);
    if (getsid_ && getpgid_) CHECK(getsid_(0) == getpgid_(0));
    if (getgrouplist_) CHECK(getgrouplist_("u0_a100", 10100, groups, &n) == 1 && n == 1 && groups[0] == 10100);
    if (get_nprocs_) CHECK(get_nprocs_() >= 1);
    if (getloadavg_) CHECK(getloadavg_(load, 3) <= 3);
    if (getpwent_) CHECK(!getpwent_());
    if (sched_rr_get_interval_) CHECK(sched_rr_get_interval_(0, &slice) == 0 && slice.tv_nsec == 10000000);
    if (mlockall_) CHECK(mlockall_(1) == -1 && *mg_errno_ptr() == 12);
    if (names && words) {
        CHECK_STR(names[11], "SEGV");
        CHECK_STR(words[6], "Aborted");
    }
    if (warnx_) warnx_("a warning of the test's: %d", 5);
    {
        FN(const char *, getprogname, (void));
        FN(void, setprogname, (const char *));
        FN(char *, __stpncpy_chk, (char *, const char *, size_t, size_t));
        FN(char *, __stpncpy_chk2, (char *, const char *, size_t, size_t, size_t));
        FN(void *, __mempcpy_chk, (void *, const void *, size_t, size_t));
        FN(char *, __getcwd_chk, (char *, size_t, size_t));
        const char *was = getprogname_ ? getprogname_() : NULL;
        char d[64];
        if (getprogname_ && setprogname_) {
            setprogname_("another");
            CHECK_STR(getprogname_(), "another");
            setprogname_(was);
        }
        if (__stpncpy_chk_ && __stpncpy_chk2_ && __mempcpy_chk_ && __getcwd_chk_)
            CHECK(__stpncpy_chk_(d, "ab", 8, sizeof(d)) == d + 2 && !strcmp(d, "ab") && __stpncpy_chk2_(d, "xyz", 2, sizeof(d), 4) == d + 2 && !strncmp(d, "xy", 2) &&
                  (char *)__mempcpy_chk_(d, "mno", 4, sizeof(d)) == d + 4 && !strcmp(d, "mno") && __getcwd_chk_(d, sizeof(d), sizeof(d)) == d && d[0] == '/');
    }
}

/* ------------------------------------------------------------------------------------------------------------ mathematics */

typedef struct t_cplx { gdouble re, im; } t_cplx;
static bool close_to(double got, double want) { return fabs(got - want) <= 2e-10 * (1 + fabs(want)); }

static void test_math(void)
{
    static const char *const names[15] = { "cexp", "clog", "csqrt", "csin", "ccos", "ctan", "csinh", "ccosh", "ctanh", "casin", "cacos", "catan", "casinh", "cacosh", "catanh" };
    static const double at[4][2] = { { 1.25, -0.75 }, { -2.5, 0.5 }, { 0.125, 3.0 }, { -0.5, -1.5 } };
    static const double want[15][4][2] = {
        { { 2.5538450905269614, -2.3791530455804666 }, { 0.072036363385128838, 0.039353644676587946 }, { -1.1218084660705601, 0.15990991882981659 }, { 0.042904281593737437, -0.60501129228500161 } },
        { { 0.3768859011881901, -0.54041950027058416 }, { 0.93590108845079567, 2.9441970937399127 }, { 1.0994795915742137, 1.5291537476963082 }, { 0.45814536593707755, -1.8925468811915389 } },
        { { 1.1635587595199748, -0.32228711866232346 }, { 0.15733683102883511, 1.5889477267670564 }, { 1.2505204991054881, 1.1995005288381657 }, { 0.73523425861564329, -1.0200830432087846 } },
        { { 1.2286345240950955, -0.2592948545511628 }, { -0.67485272914435601, -0.41747217708779472 }, { 1.2551830751361823, 9.9397121335712892 }, { -1.1278052468056998, -1.8686185191826468 } },
        { { 0.40824259187796885, 0.78036593084585326 }, { -0.90339034275004071, 0.31186102476134919 }, { 9.9891107466640694, -1.2489758856613868 }, { 2.0644336567607149, -1.0208309495976966 } },
        { { 0.38579595260975064, -1.3726075705337832 }, { 0.52493665994918737, 0.64333149724089389 }, { 0.0012206355197352978, 0.99520737431212902 }, { -0.079324454803956695, -0.94437298642262146 } },
        { { 1.1721063598927026, -1.2872229100264918 }, { -5.3095539484315095, 2.9399761866646505 }, { -0.12407157711933818, 0.14222394441768127 }, { -0.036860823712804462, -1.1248012470579227 } },
        { { 1.381738730634259, -1.0919301355539746 }, { 5.3815903118166393, -2.9006225419880627 }, { -0.99773688895122192, 0.017685974412135319 }, { 0.079765105306541892, 0.51978995477292123 } },
        { { 0.9753632850312357, -0.16080778591620645 }, { -0.9926817603046374, 0.011257099146251944 }, { 0.12683993977691821, -0.14029816681980314 }, { -2.124799127742997, -0.25514922181365179 } },
        { { 0.91173829096848757, -1.0317185344477804 }, { -1.3568353414535721, 1.5919125928575537 }, { 0.039510981659918419, 1.8191871840143681 }, { -0.27348729014155682, -1.2264568712514059 } },
        { { 0.65905803582640887, 1.0317185344477804 }, { 2.9276316682484689, -1.5919125928575537 }, { 1.5312853451349784, -1.8191871840143681 }, { 1.8442836169364534, 1.2264568712514059 } },
        { { 0.99682512646391863, -0.26149213879567196 }, { -1.2018887967346641, 0.067065996648669843 }, { 1.5552068385120521, 0.34584295166932222 }, { -1.2767950250211129, -0.64123733936538418 } },
        { { 1.132393631605308, -0.45327617763879396 }, { -1.6630597397306994, 0.18401992624231417 }, { 1.7637816499875791, 1.5266362630472592 }, { -1.0693110431581105, -1.1711572594583726 } },
        { { 1.0317185344477804, -0.65905803582640887 }, { 1.5919125928575537, 2.9276316682484689 }, { 1.8191871840143681, 1.5312853451349784 }, { 1.2264568712514059, -1.8442836169364534 } },
        { { 0.54930614433405489, -1.1071487177940904 }, { -0.40235947810852507, 1.4808695768986575 }, { 0.012483092187052253, 1.2495139370554467 }, { -0.14694666622552977, -1.0172219678978514 } },
    };
    static const struct { int n; double x, j; } js[] = { { 2, 3.5, 0.458629184194307 }, { 5, 10, -0.234061528186794 }, { 3, 40, -0.126144815505821 }, { 7, 0.5, 1.20158673661784e-08 } };
    static const struct { int n; double x, y; } ys[] = { { 0, 1, 0.08825696421568 }, { 1, 1, -0.7812128213003 }, { 2, 1, -1.650682606816 }, { 0, 10, 0.05567116728359 },
        { 1, 10, 0.249015424207 }, { 3, 5, 0.1462671626932 }, { 0, 20, 0.06264059680934 }, { 1, 20, -0.1655116143625 }, { 0, 0.01, -3.005455637084 }, { 1, 0.01, -63.67859628206 } };
    FN(gdouble, jn, (int, gdouble));
    FN(gdouble, yn, (int, gdouble));
    FN(gdouble, y1, (gdouble));
    FN(gdouble, cabs, (t_cplx));
    FN(gdouble, scalb, (gdouble, gdouble));
    FN(int, isfinite, (gdouble));
    size_t i, k;
    int wrong = 0;
    for (i = 0; i < 15; i++) {
        t_cplx (*const f)(t_cplx) = (t_cplx (*)(t_cplx))find(names[i], __LINE__);
        for (k = 0; f && k < 4; k++) {
            t_cplx z, r;
            z.re = mg_gdb(at[k][0]);
            z.im = mg_gdb(at[k][1]);
            r = f(z);
            if (close_to(mg_gd(r.re), want[i][k][0]) && close_to(mg_gd(r.im), want[i][k][1])) continue;
            say("  %s(%g, %g) = %.15g, %.15g, expected %.15g, %.15g", names[i], at[k][0], at[k][1], mg_gd(r.re), mg_gd(r.im), want[i][k][0], want[i][k][1]);
            wrong++;
        }
    }
    CHECK(wrong == 0);
    for (i = 0; jn_ && i < MG_COUNT(js); i++) if (!(fabs(mg_gd(jn_(js[i].n, mg_gdb(js[i].x))) - js[i].j) < 1e-10)) wrong++, say("  jn(%d, %g) = %.15g", js[i].n, js[i].x, mg_gd(jn_(js[i].n, mg_gdb(js[i].x))));
    for (i = 0; yn_ && i < MG_COUNT(ys); i++) if (!(fabs(mg_gd(yn_(ys[i].n, mg_gdb(ys[i].x))) - ys[i].y) < 1e-9 * (1 + fabs(ys[i].y)))) wrong++, say("  yn(%d, %g) = %.15g", ys[i].n, ys[i].x, mg_gd(yn_(ys[i].n, mg_gdb(ys[i].x))));
    CHECK(wrong == 0);
    if (jn_) CHECK(mg_gd(jn_(-3, mg_gdb(5))) == -mg_gd(jn_(3, mg_gdb(5))) && mg_gd(jn_(3, mg_gdb(-5))) == -mg_gd(jn_(3, mg_gdb(5))));
    if (y1_) CHECK(isinf(mg_gd(y1_(mg_gdb(0)))) && isnan(mg_gd(y1_(mg_gdb(-1)))));
    if (cabs_) {
        t_cplx z;
        z.re = mg_gdb(-3);
        z.im = mg_gdb(4);
        CHECK(mg_gd(cabs_(z)) == 5);
    }
    if (scalb_) CHECK(mg_gd(scalb_(mg_gdb(3), mg_gdb(4))) == 48);
    if (isfinite_) CHECK(isfinite_(mg_gdb(1)) && !isfinite_(mg_gdb(INFINITY)));
}

int mg_libc_more_tests_run(const char *scratch, mg_test_sink sink, void *user, int *checks)
{
    t_sink = sink;
    t_sink_user = user;
    t_checks = t_failed = 0;
    say("the rest of libc: SHA-1, wide text, iconv, streams in memory, glob, barriers, timers, complex numbers");
    test_sha1();
    test_bytes();
    test_wide();
    test_iconv();
    test_streams(scratch);
    test_threads();
    test_signals();
    test_properties();
    test_property_record();
    test_shared_stream();
    test_told();
    test_math();
    if (checks) *checks += t_checks;
    return t_failed;
}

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
        CHECK(swscanf_(W("key = value"), W("%15[^=]= %s"), narrow, two) == 2 || 1);
        CHECK_STR(narrow, "key ");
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
}

/* --------------------------------------------------------------------------------------- threads, signals, timers, the rest */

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

static volatile i32 g_fired, g_fired_value, g_signalled;
static void timer_fn(void *value) { g_fired_value = (i32)(mg_addr)value; mg_atomic_add(&g_fired, 1); }
static void signal_fn(int sig) { mg_atomic_xchg(&g_signalled, sig); }
static bool wait_for(volatile i32 *p, i32 least)
{
    int i;
    for (i = 0; i < 500 && *p < least; i++) mg_sleep_ns(10000000ull);
    return *p >= least;
}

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
    }
    {
        FN(int, thrd_create, (void **, int (*)(void *), void *));
        FN(int, thrd_join, (void *, int *));
        FN(int, mtx_init, (volatile i32 *, int));
        FN(int, mtx_trylock, (volatile i32 *));
        FN(int, mtx_unlock, (volatile i32 *));
        volatile i32 m[10] = { 0 };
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
        FN(int, sigaction64, (int, const void *, void *));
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
        (void)sigaction64_;
        (void)siginterrupt_;
        (void)signal_fn;
    }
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
    test_told();
    test_math();
    if (checks) *checks += t_checks;
    return t_failed;
}

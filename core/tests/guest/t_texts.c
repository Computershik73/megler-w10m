/*
 * What the C library makes of texts, numbers and times: printf's and scanf's conversions, strtol and strtod, strftime, the wide and the many-byte
 * characters, patterns, options, addresses, error texts, the random numbers a seed gives and libm at its edges. Asked as t_calls.c asks the
 * calls: one line each, "kind number: what was asked -> what came", and held to what Android's own C library says (t_texts.inc,
 * tools/linux-calls.sh).
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <float.h>
#include <fnmatch.h>
#include <getopt.h>
#include <inttypes.h>
#include <libgen.h>
#include <limits.h>
#include <locale.h>
#include <math.h>
#include <netdb.h>
#include <netinet/in.h>
#include <pthread.h>
#include <regex.h>
#include <signal.h>
#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>
#include <wchar.h>
#include <wctype.h>

static char *g_out;
static int g_cap, g_len;
static const char *g_kind = "";
static int g_number;

static void put_raw(const char *s, size_t n)
{
    if ((int)n >= g_cap - g_len) return;
    memcpy(g_out + g_len, s, n);
    g_len += (int)n;
    g_out[g_len] = 0;
}
/* A text with what is no plain letter written out, so that a line stays one. */
static void put_text(const char *s, size_t n)
{
    static const char hex[] = "0123456789abcdef";
    size_t i;
    for (i = 0; i < n; i++) {
        const unsigned char c = (unsigned char)s[i];
        char e[4] = { '\\', 'x', hex[c >> 4], hex[c & 15] };
        if (c >= 32 && c < 127 && c != '\\' && c != '"') put_raw(s + i, 1);
        else if (c == '\n') put_raw("\\n", 2);
        else put_raw(e, 4);
    }
}
static void kind(const char *k) { g_kind = k; g_number = 0; }
static void number(char *b, long v)
{
    char t[24];
    int i = 0, n = 0;
    unsigned long u = v < 0 ? 0ul - (unsigned long)v : (unsigned long)v;
    do t[i++] = (char)('0' + u % 10); while ((u /= 10) != 0);
    if (v < 0) b[n++] = '-';
    while (i) b[n++] = t[--i];
    b[n] = 0;
}
static void put_number(long v) { char b[24]; number(b, v); put_raw(b, strlen(b)); }
/* The head of a line: its kind, its number, what was asked. */
static void head(const char *asked)
{
    put_raw(g_kind, strlen(g_kind));
    put_raw(" ", 1);
    put_number(++g_number);
    put_raw(": ", 2);
    put_text(asked, strlen(asked));
    put_raw(" -> ", 4);
}
static void end(void) { put_raw("\n", 1); }

/* ---------------------------------------------------------------- printf */

static char g_b[4096];
#define P(fmt, ...)                                              \
    do {                                                         \
        int n_;                                                  \
        memset(g_b, '#', 64);                                    \
        n_ = snprintf(g_b, sizeof(g_b), fmt, __VA_ARGS__);       \
        head(fmt " of " #__VA_ARGS__);                           \
        put_number(n_);                                          \
        put_raw(" \"", 2);                                       \
        put_text(g_b, strlen(g_b));                              \
        put_raw("\"", 1);                                        \
        end();                                                   \
    } while (0)

static void prints(void)
{
    static const double v[] = { 0.0, -0.0, 1.0, -1.0, 0.1, 0.5, 1.5, 2.5, 0.125, 3.14159265358979, 9.995, 99.5, 999999.5, 1234567.0, 1e10, 1e-5, 0.0001, 123456789.123, 1e15, 1e16, 1e17, 1e22,
                                1e23, 1e100, 1e-100, 1.7976931348623157e308, 2.2250738585072014e-308, 5e-324, 8.41, 2147483647.0 };
    static const char *const f[] = { "%f", "%.0f", "%.1f", "%.2f", "%.10f", "%e", "%.0e", "%.3E", "%g", "%G", "%.3g", "%#g", "%.0g", "%.17g", "%a", "%.2a", "%A", "%10.3f", "%-12.2f|", "%012.2f", "%+f",
                                     "% f", "%#.0f", "%#.0e" };
    unsigned i, k;
    kind("printf");
    P("%d", 0); P("%d", -1); P("%d", INT_MIN); P("%i", INT_MAX); P("%5d|", 42); P("%-5d|", 42); P("%05d", 42); P("%05d", -42); P("%+d", 42); P("% d", 42); P("%+ d", 42);
    P("%.3d", 7); P("%.0d|", 0); P("%8.3d|", -7); P("%-8.3d|", 7); P("%08.3d|", 7); P("%u", UINT_MAX); P("%x", 0xBEEF); P("%X", 0xBEEF); P("%#x", 0xBEEF); P("%#x", 0); P("%#X", 255); P("%#10x|", 255);
    P("%#010x|", 255); P("%-#10x|", 255); P("%o", 8); P("%#o", 8); P("%#o", 0); P("%#.0o", 0); P("%#.0x|", 0); P("%hhd", 300); P("%hhu", 300); P("%hd", 70000); P("%hu", 70000); P("%hhx", -1);
    P("%ld", -5l); P("%lu", 5ul); P("%lld", LLONG_MIN); P("%llu", ULLONG_MAX); P("%llx", 0x123456789ABCDEFull); P("%qd", 5ll); P("%jd", (intmax_t)-5); P("%zu", (size_t)7); P("%zd", (ssize_t)-7);
    P("%td", (ptrdiff_t)-9); P("%c", 'x'); P("%5c|", 'x'); P("%-5c|", 'x'); P("%05c|", 'x'); P("%s", "text"); P("%.2s", "text"); P("%.0s|", "text"); P("%8s|", "text"); P("%-8s|", "text"); P("%8.2s|", "text");
    P("%08s|", "text"); P("%s", ""); P("%s", (char *)NULL); P("%.3s", (char *)NULL); P("%10s|", (char *)NULL); P("%%%d", 1); P("%5%|%d", 1); P("%p", (void *)0x1234); P("%p", (void *)0); P("%20p|", (void *)0x1234); P("%-20p|", (void *)0x1234);
    P("%*d|", 6, 42); P("%*d|", -6, 42); P("%.*d|", 4, 42); P("%.*d|", -4, 42); P("%*.*f|", 8, 2, 3.14159); P("%2$s %1$s", "one", "two"); P("%2$d %1$05d %2$x", 7, 200); P("%1$*2$d|", 5, 8); P("%3$.*2$s|%1$d", 1, 2, "text");
    P("%ls", L"wide"); P("%.2ls", L"wide"); P("%lc", (wint_t)L'w'); P("%ls", L"\u00e9\u4e2d"); P("%.3ls|", L"\u00e9\u4e2d"); P("%S", L"wide"); P("%C", (wint_t)L'w');
    P("%Lf", 1.5L); P("%Lg", 1e100L); P("%Le", 0.1L); P("%f", (double)INFINITY); P("%F", -(double)INFINITY); P("%08f|", (double)INFINITY); P("%-8f|", (double)INFINITY); P("%+f", (double)INFINITY); P("%f", (double)NAN); P("%F", (double)NAN);
    P("%010f|", (double)NAN); P("%a", (double)INFINITY); P("%e", (double)NAN); P("%.50g", 0.1); P("%.30f", 0.1); P("%.20e", 1.0 / 3); P("%.0f", 0.5); P("%.0f", 1.5); P("%.0f", 2.5); P("%.1f", 0.25); P("%.1f", 0.35); P("%.2f", 1.005);
    P("%.3f", 1e300); P("%'d", 1234567); P("%'.2f", 1234567.891); P("%-+8d|", 5); P("%lf", 2.5); P("%hs", "text"); P("%y %d", 5); P("%m %d", 5); P("%5.3d%-5.3d|", 5, 6); P("%.4096s|", "long precision"); P("%#llo", 8ull); P("%+.3e", 0.0);
    for (i = 0; i < sizeof(f) / sizeof(f[0]); i++)
        for (k = 0; k < sizeof(v) / sizeof(v[0]); k++) {
            char asked[64];
            int n = snprintf(g_b, sizeof(g_b), f[i], v[k]);
            strcpy(asked, f[i]);
            strcat(asked, " of value ");
            number(asked + strlen(asked), (long)k);
            head(asked);
            put_number(n);
            put_raw(" \"", 2);
            put_text(g_b, strlen(g_b));
            put_raw("\"", 1);
            end();
        }
    kind("snprintf");
    memset(g_b, '#', 16); head("7 into 4"); put_number(snprintf(g_b, 4, "%d", 1234567)); put_raw(" ", 1); put_text(g_b, 6); end();
    memset(g_b, '#', 16); head("7 into 0"); put_number(snprintf(g_b, 0, "%d", 1234567)); put_raw(" ", 1); put_text(g_b, 3); end();
    memset(g_b, '#', 16); head("7 into 8"); put_number(snprintf(g_b, 8, "%d", 1234567)); put_raw(" ", 1); put_text(g_b, 9); end();
    head("7 into none"); put_number(snprintf(NULL, 0, "%d", 1234567)); end();
    { char *a = NULL; int n = asprintf(&a, "%s-%d", "made", 5); head("asprintf"); put_number(n); put_raw(" ", 1); put_text(a, strlen(a)); free(a); end(); }
    { wchar_t w[32]; int n = swprintf(w, 32, L"%d %ls %s %5.1f", 5, L"wide", "narrow", 2.25); head("swprintf"); put_number(n); put_raw(" ", 1); wcstombs(g_b, w, 100); put_text(g_b, strlen(g_b)); end(); }
    { wchar_t w[4]; head("swprintf of too much"); put_number(swprintf(w, 4, L"%d", 12345)); end(); }
}

/* ----------------------------------------------------------------- scanf */

static void scans(void)
{
    int a, b, n;
    unsigned u;
    long l;
    long long q;
    signed char h;
    short sh;
    float f;
    double d;
    char s[64], t[64], c;
    void *p;
    size_t z;
    kind("scanf");
#define S1(input, fmt, var, show)                                                         \
    do {                                                                                  \
        memset(&var, 0, sizeof(var));                                                     \
        n = sscanf(input, fmt, &var);                                                     \
        head("\"" input "\" by " fmt); put_number(n); put_raw(" ", 1); show; end();       \
    } while (0)
#define N(v) put_number((long)(v))
#define D(v) do { snprintf(g_b, 64, "%.17g", (double)(v)); put_text(g_b, strlen(g_b)); } while (0)
    S1("42", "%d", a, N(a)); S1("  -42x", "%d", a, N(a)); S1("+7", "%d", a, N(a)); S1("x", "%d", a, N(a)); S1("", "%d", a, N(a)); S1("   ", "%d", a, N(a)); S1("0x1F", "%i", a, N(a)); S1("017", "%i", a, N(a));
    S1("0x", "%i", a, N(a)); S1("09", "%i", a, N(a)); S1("0x1F", "%d", a, N(a)); S1("12345", "%3d", a, N(a)); S1("ff", "%x", u, N(u)); S1("0xff", "%x", u, N(u)); S1("0xfg", "%x", u, N(u)); S1("777", "%o", u, N(u));
    S1("-1", "%u", u, N((int)u)); S1("99999999999", "%d", a, N(a)); S1("300", "%hhd", h, N(h)); S1("70000", "%hd", sh, N(sh)); S1("1234567890123", "%lld", q, N(q / 1000)); S1("5", "%ld", l, N(l)); S1("8", "%zu", z, N(z));
    S1("3.25", "%f", f, D(f)); S1("3.25", "%lf", d, D(d)); S1("1e3x", "%lf", d, D(d)); S1("1e", "%lf", d, D(d)); S1(".5", "%lf", d, D(d)); S1("5.", "%lf", d, D(d)); S1("inf", "%lf", d, D(d)); S1("infinity", "%lf", d, D(d));
    S1("nan", "%lf", d, D(d)); S1("0x1.8p1", "%lf", d, D(d)); S1("-.5e-1", "%lf", d, D(d)); S1("1.2.3", "%lf", d, D(d)); S1("12345.678", "%4lf", d, D(d)); S1("e5", "%lf", d, D(d));
#define ST(input, fmt)                                                                    \
    do {                                                                                  \
        memset(s, 0, sizeof(s)); memset(t, 0, sizeof(t));                                 \
        n = sscanf(input, fmt, s, t);                                                     \
        head("\"" input "\" by " fmt); put_number(n); put_raw(" \"", 2); put_text(s, strlen(s)); put_raw("\" \"", 3); put_text(t, strlen(t)); put_raw("\"", 1); end(); \
    } while (0)
    ST("one two", "%s%s"); ST("one two", "%2s%s"); ST(" one", "%c%s"); ST("one two", "%3c%s"); ST("abc123", "%[a-z]%s"); ST("abc,def", "%[^,],%s"); ST("]x", "%[]]%s"); ST("a-b", "%[a-]%s"); ST("a]b", "%[^]]%s"); ST("one,two", "%[^,]%*c%s");
    ST("k=v", "%s=%s"); ST("k = v", "%[^=]=%s"); ST("50%", "%[0-9]%%%s"); ST("one", "%s%s"); ST("", "%s%s"); ST("  ", "%s%s"); ST("x", "y%s%s"); ST("tab\tsep", "%s\t%s"); ST("zebra", "%[z-a]%s"); ST("1a2b", "%*d%s%s");
#undef ST
    memset(&a, 0, sizeof(a)); b = 0; n = sscanf("10:20", "%d:%d", &a, &b); head("10-20 by a colon"); N(n); put_raw(" ", 1); N(a); put_raw(" ", 1); N(b); end();
    a = b = 0; n = sscanf("10 20", "%2$d %1$d", &a, &b); head("two by their places"); N(n); put_raw(" ", 1); N(a); put_raw(" ", 1); N(b); end();
    a = b = -1; n = sscanf("abc 12", "abc%n %d", &a, &b); head("the count"); N(n); put_raw(" ", 1); N(a); put_raw(" ", 1); N(b); end();
    p = NULL; n = sscanf("0x1234", "%p", &p); head("a pointer"); N(n); put_raw(" ", 1); N((long)(uintptr_t)p); end();
    c = 0; n = sscanf("", "%c", &c); head("a letter of nothing"); N(n); end();
    { char *m = NULL; n = sscanf("made here", "%ms", &m); head("%ms"); N(n); put_raw(" ", 1); if (m) put_text(m, strlen(m)); free(m); end(); }
    { wchar_t w[16] = { 0 }; n = sscanf("wide text", "%ls", w); head("%ls"); N(n); put_raw(" ", 1); N(wcslen(w)); end(); }
}

/* --------------------------------------------------------------- strto... */

static void numbers(void)
{
    static const char *const s[] = { "0", "12", "  12", "+12", "-12", "12abc", "abc", "", " ", "+", "-", "0x", "0x1f", "0X1F", "0xg", "010", "08", "9223372036854775807", "9223372036854775808", "-9223372036854775808",
                                     "-9223372036854775809", "2147483647", "2147483648", "4294967296", "18446744073709551615", "18446744073709551616", "-1", "z", "zz", "\t\n12", "1 2", "- 1", "0b11" };
    static const char *const d[] = { "0", "-0", "1.5", " 1.5x", ".5", "5.", ".", "e5", "1e5", "1e+5", "1e-5", "1e", "1e+", "0x1p3", "0x.8p1", "0x", "0x1p", "0x1.fffffffffffffp1023", "inf", "-INF", "infinit", "infinity", "nan", "NAN(12)", "nan(",
                                     "1e308", "1e309", "-1e309", "1e-307", "1e-308", "1e-323", "1e-324", "4.9e-324", "2.4e-324", "2.5e-324", "123456789012345678901234567890", "0.1", "0.2", "0.3", "9007199254740993", "9007199254740992.5",
                                     "1.7976931348623157e308", "1.7976931348623159e308", "2.2250738585072011e-308", "2.2250738585072012e-308", "3.4028235e38", "3.4028236e38", "1.17549435e-38", "1.4e-45", "0.500000000000000166533453693773481063544750213623046875",
                                     "6.0221409e23", "1,5", "+.0e-0", "1__0", "0x1p-1074", "0x1p-1075", "0x1.8p-1075", "0x0.8p-1022", "0x1p-1030", "0x1p-149", "0x1p-140", "1.5e-40",
                                     "1.401298464324817070923729583289916131280e-45", "0x1.fffffep127", "0x1.ffffffp127", "0x123456789abcdefp0" };
    static const int base[] = { 0, 10, 16, 8, 2, 36, 1, 37 };
    unsigned i, k;
    char *e;
    for (k = 0; k < sizeof(base) / sizeof(base[0]); k++)
        for (i = 0; i < sizeof(s) / sizeof(s[0]); i++) {
            long long v;
            unsigned long long u;
            kind(k == 0 ? "strto base 0" : k == 1 ? "strto base 10" : k == 2 ? "strto base 16" : k == 3 ? "strto base 8" : k == 4 ? "strto base 2" : k == 5 ? "strto base 36" : k == 6 ? "strto base 1" : "strto base 37");
            g_number = (int)i;
            head(s[i]);
            e = NULL; errno = 0; v = strtoll(s[i], &e, base[k]);
            snprintf(g_b, 100, "%lld at %d errno %d", v, e ? (int)(e - s[i]) : -1, errno); put_text(g_b, strlen(g_b));
            e = NULL; errno = 0; u = strtoull(s[i], &e, base[k]);
            snprintf(g_b, 100, "; %llu at %d errno %d", u, e ? (int)(e - s[i]) : -1, errno); put_text(g_b, strlen(g_b));
            end();
        }
    kind("strtod");
    for (i = 0; i < sizeof(d) / sizeof(d[0]); i++) {
        double v;
        float f;
        head(d[i]);
        e = NULL; errno = 0; v = strtod(d[i], &e);
        snprintf(g_b, 100, "%a at %d errno %d", v, e ? (int)(e - d[i]) : -1, errno); put_text(g_b, strlen(g_b));
        e = NULL; errno = 0; f = strtof(d[i], &e);
        snprintf(g_b, 100, "; %a at %d errno %d", (double)f, e ? (int)(e - d[i]) : -1, errno); put_text(g_b, strlen(g_b));
        end();
    }
    kind("atoi");
    head(" 42x"); put_number(atoi(" 42x")); end();
    head("x"); put_number(atoi("x")); end();
    head("-0012"); put_number(atoi("-0012")); end();
    head("atof 2.5e1z"); D(atof("2.5e1z")); end();
}

/* ----------------------------------------------------------------- times */

static void put_tm(const struct tm *t)
{
    snprintf(g_b, sizeof(g_b), "%d-%d-%d %d:%d:%d wday %d yday %d dst %d off %ld zone %s", t->tm_year, t->tm_mon, t->tm_mday, t->tm_hour, t->tm_min, t->tm_sec, t->tm_wday, t->tm_yday, t->tm_isdst, (long)t->tm_gmtoff,
             t->tm_zone ? t->tm_zone : "none");
    put_text(g_b, strlen(g_b));
}

static void times(void)
{
    static const long at[] = { 0, 1, -1, 86399, 951782400, 1000000000, 1078012800, 1230768000, 1614556800, 2147483647, -2147483647 };
    static const char all[] = "aAbBcCdDeFgGhHIjklmMnpPrRsStTuUvVwWxXyYzZ%+";
    static const char *const zones[] = { "UTC0", "EST5EDT,M3.2.0,M11.1.0", "CET-1CEST,M3.5.0,M10.5.0/3", "IST-5:30", "<+0330>-3:30", "XYZ", "", ":UTC0", "NZST-12NZDT,M9.5.0,M4.1.0/3", "ABC-3DEF-5:30,J60/0,300/25",
                                        "GRNLNDST3GRNLNDDT,M10.3.0/00:00:00,M2.4.0/00:00:00", "<-02>2<-01>,M3.5.0/-1,M10.5.0/0", "AB3", "A-1", "X5Y,M13.1.0,M1.1.0" };
    struct tm t, back;
    char f[8];
    unsigned i, k;
    time_t v;
    setenv("TZ", "UTC0", 1);
    tzset();
    kind("gmtime");
    for (i = 0; i < sizeof(at) / sizeof(at[0]); i++) {
        v = (time_t)at[i];
        number(g_b + 2000, at[i]); head(g_b + 2000);
        memset(&t, 0, sizeof(t));
        gmtime_r(&v, &t);
        put_tm(&t);
        end();
    }
    kind("strftime");
    for (k = 0; k < 2; k++) {
        v = k ? 1078012800 : 951868799;
        gmtime_r(&v, &t);
        for (i = 0; all[i]; i++) {
            size_t n;
            f[0] = '%'; f[1] = all[i]; f[2] = 0;
            head(f);
            memset(g_b, 0, 200);
            n = strftime(g_b, 200, f, &t);
            put_number((long)n); put_raw(" \"", 2); put_text(g_b, strlen(g_b)); put_raw("\"", 1);
            end();
        }
    }
    head("%Ey %Od %_d %-d %0e %^a %#Z %10Y|"); { size_t n = strftime(g_b, 200, "%Ey %Od %_d %-d %0e %^a %#Z %10Y|", &t); put_number((long)n); put_raw(" ", 1); if (n) put_text(g_b, n); end(); }
    head("too much for its room"); put_number((long)strftime(g_b, 5, "%Y-%m-%d", &t)); end();
    head("an empty format"); put_number((long)strftime(g_b, 5, "", &t)); end();
    kind("mktime");
    for (i = 0; i < 8; i++) {
        static const int w[8][6] = { { 100, 1, 30, 0, 0, 0 }, { 100, 13, 1, 0, 0, 0 }, { 100, -1, 1, 0, 0, 0 }, { 100, 0, 0, 0, 0, 0 }, { 70, 0, 1, 0, 0, -1 }, { 120, 5, 15, 25, 61, 61 }, { 138, 0, 19, 3, 14, 7 }, { 69, 11, 31, 23, 59, 58 } };
        memset(&t, 0, sizeof(t));
        t.tm_year = w[i][0]; t.tm_mon = w[i][1]; t.tm_mday = w[i][2]; t.tm_hour = w[i][3]; t.tm_min = w[i][4]; t.tm_sec = w[i][5]; t.tm_isdst = -1;
        head("a time out of its months");
        put_number((long)mktime(&t)); put_raw(" ", 1); put_tm(&t);
        end();
    }
    kind("localtime");
    for (k = 0; k < sizeof(zones) / sizeof(zones[0]); k++) {
        setenv("TZ", zones[k], 1);
        tzset();
        for (i = 0; i < 4; i++) {
            static const long w[] = { 1078012800, 1625140800, 1615705200, 1636264800 };
            v = (time_t)w[i];
            head(zones[k]);
            localtime_r(&v, &t);
            put_tm(&t);
            back = t;
            back.tm_isdst = -1;
            put_raw(" back ", 6); put_number((long)(mktime(&back) - v));
            end();
        }
        head(zones[k]); snprintf(g_b, 100, "names %s %s, %ld west, dst %d", tzname[0], tzname[1], (long)timezone, daylight); put_text(g_b, strlen(g_b)); end();
        /* The hour that is skipped, the one that comes twice, summer's time said of a winter's day and the other way about; seconds that are hours. */
        for (i = 0; i < 24; i++) {
            static const struct { int y, m, d, h, min, s; } w[] = { { 121, 2, 14, 2, 30, 0 }, { 121, 10, 7, 1, 30, 0 }, { 121, 2, 28, 2, 30, 0 }, { 121, 9, 31, 2, 30, 0 }, { 121, 0, 15, 12, 0, 0 },
                                                                 { 121, 6, 15, 12, 0, 0 }, { 121, 2, 13, 12, 0, 86400 }, { 121, 6, 15, 12, 0, -3600 } };
            memset(&t, 0, sizeof(t));
            t.tm_year = w[i / 3].y; t.tm_mon = w[i / 3].m; t.tm_mday = w[i / 3].d; t.tm_hour = w[i / 3].h; t.tm_min = w[i / 3].min; t.tm_sec = w[i / 3].s;
            t.tm_isdst = (int)(i % 3) - 1;
            head(zones[k]);
            put_number((long)mktime(&t)); put_raw(" ", 1); put_tm(&t);
            strftime(g_b, 64, " %s %z %Z", &t); put_text(g_b, strlen(g_b));
            end();
        }
    }
    setenv("TZ", "UTC0", 1);
    tzset();
    kind("strptime");
#define T(text, fmt)                                                                 \
    do {                                                                             \
        char *e_;                                                                    \
        memset(&t, 0, sizeof(t));                                                    \
        e_ = strptime(text, fmt, &t);                                                \
        head("\"" text "\" by " fmt); put_number(e_ ? (long)(e_ - (text)) : -1);     \
        put_raw(" ", 1); if (e_) put_tm(&t); end();                                  \
    } while (0)
    { const char *text = "2004-02-29 12:34:56"; char *e = (memset(&t, 0, sizeof(t)), strptime(text, "%Y-%m-%d %H:%M:%S", &t)); head("a day and a time"); put_number(e ? (long)(e - text) : -1); put_raw(" ", 1); put_tm(&t); end(); }
    { const char *text = "Sun, 29 Feb 2004 12:34:56 GMT"; char *e = (memset(&t, 0, sizeof(t)), strptime(text, "%a, %d %b %Y %T GMT", &t)); head("HTTP's"); put_number(e ? (long)(e - text) : -1); put_raw(" ", 1); put_tm(&t); end(); }
    { const char *text = "99/12/31"; char *e = (memset(&t, 0, sizeof(t)), strptime(text, "%y/%m/%d", &t)); head("of two digits"); put_number(e ? (long)(e - text) : -1); put_raw(" ", 1); put_tm(&t); end(); }
    { const char *text = "2004-13-01"; char *e = (memset(&t, 0, sizeof(t)), strptime(text, "%F", &t)); head("a thirteenth month"); put_number(e ? (long)(e - text) : -1); end(); }
    kind("asctime");
    v = 951868799; gmtime_r(&v, &t);
    { char *a = asctime(&t); head("asctime"); put_text(a, strlen(a)); end(); }
    { char *a = ctime(&v); head("ctime"); put_text(a, strlen(a)); end(); }
    head("difftime"); D(difftime(10, 3)); end();
    head("timegm"); put_number((long)timegm(&t)); end();
}

/* ----------------------------------------------------------------- texts */

static void texts(void)
{
    char b[64], c[64], *s, *save;
    int i, n;
    kind("string");
#define SAYS(what, expr) do { const char *r_ = (expr); head(what); if (r_) put_text(r_, strlen(r_)); else put_raw("none", 4); end(); } while (0)
#define SAYN(what, expr) do { long r_ = (long)(expr); head(what); put_number(r_); end(); } while (0)
    strcpy(b, "one"); SAYN("strlcpy too long", strlcpy(b, "too long a text", 5)); SAYS("strlcpy left", b); strcpy(b, "one"); SAYN("strlcat", strlcat(b, "twothree", 6)); SAYS("strlcat left", b);
    memset(b, '#', 8); strncpy(b, "ab", 5); head("strncpy pads"); put_text(b, 7); end();
    strcpy(b, ",,a,,b,"); s = strtok_r(b, ",", &save); SAYS("strtok_r", s); s = strtok_r(NULL, ",", &save); SAYS("strtok_r", s); s = strtok_r(NULL, ",", &save); SAYS("strtok_r", s);
    strcpy(b, "a,,b"); s = b; SAYS("strsep", strsep(&s, ",")); SAYS("strsep", strsep(&s, ",")); SAYS("strsep", strsep(&s, ",")); SAYS("strsep", strsep(&s, ","));
    SAYS("strcasestr", strcasestr("Hello World", "WORLD")); SAYS("strstr empty", strstr("abc", "")); SAYS("strnstr", strstr("abcabd", "abd")); SAYS("strpbrk", strpbrk("hello", "xol")); SAYN("strspn", strspn("aabbc", "ab")); SAYN("strcspn", strcspn("hello", "lo"));
    SAYS("strrchr", strrchr("a/b/c", '/')); SAYN("strrchr NUL", strrchr("abc", 0) - strrchr("abc", 'a') >= 0); SAYS("strchrnul", strchrnul("abc", 'x')); SAYN("strcasecmp", strcasecmp("ABC", "abd") < 0); SAYN("strncasecmp", strncasecmp("ABCx", "abcy", 3)); SAYN("strnlen", strnlen("abcdef", 3));
    SAYN("memcmp", memcmp("\x01", "\xff", 1) < 0); SAYN("strcmp high", strcmp("\x01", "\xff") < 0); SAYN("strcoll", strcoll("a", "B") > 0); SAYN("strxfrm", strxfrm(b, "text", 3)); SAYS("memmem", (const char *)memmem("abcdef", 6, "cd", 2)); SAYN("memrchr", (const char *)memrchr("a.b.c", '.', 5) != NULL);
    { static const char *const p[] = { "/usr/lib", "/usr/", "usr", "/", ".", "..", "", "a//b//", "//" };
      for (i = 0; i < 9; i++) { strcpy(b, p[i]); strcpy(c, p[i]); head(p[i]); s = basename(b); put_text(s, strlen(s)); put_raw(" in ", 4); s = dirname(c); put_text(s, strlen(s)); end(); } }
    kind("strerror");
    for (i = -1; i < 136; i++) { number(b, i); head(b); s = strerror(i); put_text(s, strlen(s)); end(); }
    head("strerror_r"); n = strerror_r(ENOENT, b, sizeof(b)) != NULL; put_number(n); put_raw(" ", 1); put_text(b, strlen(b)); end();
    kind("strsignal");
    for (i = -1; i < 67; i++) if (i < 34 || i > 64) { number(b, i); head(b); s = strsignal(i); put_text(s, strlen(s)); end(); }
    SAYN("SIGRTMAX", SIGRTMAX);
    kind("gai_strerror");
    for (i = 0; i < 16; i++) { const char *g = gai_strerror(i); number(b, i); head(b); put_text(g, strlen(g)); end(); }
    kind("hstrerror");
    for (i = -1; i < 6; i++) { const char *g = hstrerror(i); number(b, i); head(b); put_text(g, strlen(g)); end(); }
    kind("ctype");
    for (i = -1; i < 256; i++) {
        if (i > 127 && i % 16) continue;
        snprintf(b, sizeof(b), "%d%d%d%d%d%d%d%d%d%d%d%d %d %d", !!isalpha(i), !!isdigit(i), !!isalnum(i), !!isspace(i), !!isupper(i), !!islower(i), !!ispunct(i), !!isprint(i), !!isgraph(i), !!iscntrl(i), !!isxdigit(i), !!isblank(i), toupper(i), tolower(i));
        number(c, i); head(c); put_text(b, strlen(b)); end();
    }
    kind("random");
    /* (An array of the size the library's own has: whoever ran before may have taken up another.) */
    { static char state[128]; initstate(1, state, sizeof(state)); }
    srand(1); for (i = 0; i < 5; i++) SAYN("rand after srand(1)", rand());
    srand(42); for (i = 0; i < 3; i++) SAYN("rand after srand(42)", rand());
    srandom(7); for (i = 0; i < 3; i++) SAYN("random after srandom(7)", random());
    { unsigned seed = 5; for (i = 0; i < 3; i++) SAYN("rand_r of 5", rand_r(&seed)); }
    srand48(3); for (i = 0; i < 3; i++) SAYN("lrand48 after srand48(3)", lrand48());
    for (i = 0; i < 3; i++) { head("drand48"); D(drand48()); end(); }
    for (i = 0; i < 2; i++) SAYN("mrand48", mrand48());
    { unsigned short x[3] = { 1, 2, 3 }; head("erand48"); D(erand48(x)); end(); SAYN("nrand48", nrand48(x)); SAYN("jrand48", jrand48(x)); }
    { static char state[64]; initstate(9, state, 64); SAYN("random after initstate", random()); SAYN("random after initstate", random()); }
    kind("div");
    SAYN("div -7 2", div(-7, 2).quot * 100 + div(-7, 2).rem); SAYN("abs INT_MIN", abs(INT_MIN)); SAYN("labs", labs(-5l)); SAYN("ffs", ffs(40));
}

/* ------------------------------------------------------- wide characters */

static void wides(void)
{
    static const char *const in[] = { "a", "\xc3\xa9", "\xe4\xb8\xad", "\xf0\x9f\x98\x80", "\xff", "\xc3", "\xc3(", "\xe4\xb8", "\xed\xa0\x80", "\xf4\x90\x80\x80", "\xc0\x80", "\xe0\x80\x80", "" };
    static const wchar_t out[] = { L'a', 0xe9, 0x4e2d, 0x1f600, 0xd800, 0x10ffff, 0x110000, 0x7f, 0x80, 0x7ff, 0x800, 0xffff };
    wchar_t w[32];
    char b[64];
    mbstate_t st;
    unsigned i;
    kind("locale");
    { const char *l = setlocale(LC_ALL, NULL); head("at the start"); put_text(l, strlen(l)); end(); }
    { const char *l = setlocale(LC_ALL, ""); head("the environment's"); if (l) put_text(l, strlen(l)); end(); }
    { const char *l = setlocale(LC_ALL, "ru_RU.UTF-8"); head("Russian"); if (l) put_text(l, strlen(l)); else put_raw("none", 4); end(); }
    head("MB_CUR_MAX"); put_number((long)MB_CUR_MAX); end();
    { struct lconv *l = localeconv(); head("localeconv"); put_text(l->decimal_point, strlen(l->decimal_point)); put_raw("|", 1); put_text(l->thousands_sep, strlen(l->thousands_sep)); put_raw("|", 1); put_number(l->frac_digits); end(); }
    kind("mbrtowc");
    for (i = 0; i < sizeof(in) / sizeof(in[0]); i++) {
        wchar_t c = 0x7777;
        long r;
        memset(&st, 0, sizeof(st));
        errno = 0;
        r = (long)mbrtowc(&c, in[i], strlen(in[i]) + (in[i][0] ? 0 : 1), &st);
        head(in[i]); put_number(r); put_raw(" ", 1); put_number(r >= 0 ? (long)c : 0); put_raw(" errno ", 7); put_number(errno); end();
    }
    kind("wcrtomb");
    for (i = 0; i < sizeof(out) / sizeof(out[0]); i++) {
        long r;
        memset(&st, 0, sizeof(st));
        errno = 0;
        r = (long)wcrtomb(b, out[i], &st);
        number(b + 40, (long)out[i]); head(b + 40); put_number(r); put_raw(" ", 1); if (r > 0) put_text(b, (size_t)r); put_raw(" errno ", 7); put_number(errno); end();
    }
    kind("wide");
    SAYN("mbstowcs", mbstowcs(w, "a\xc3\xa9\xe4\xb8\xad", 32)); SAYN("mbstowcs bad", mbstowcs(w, "a\xff", 32)); SAYN("mbstowcs counted", mbstowcs(NULL, "a\xc3\xa9", 0)); SAYN("wcstombs", wcstombs(b, L"a\u00e9\u4e2d", 64)); SAYN("wcstombs counted", wcstombs(NULL, L"a\u00e9", 0));
    SAYN("mblen", mblen("\xc3\xa9", 2)); SAYN("btowc", btowc('a')); SAYN("btowc high", (int)btowc(0xe9)); SAYN("wctob", wctob(L'a')); SAYN("wctob wide", wctob(0xe9));
    SAYN("wcslen", wcslen(L"abc")); SAYN("wcscmp", wcscmp(L"a", L"b") < 0); SAYN("wcstol", wcstol(L" -0x1f", NULL, 0)); SAYN("wcschr", wcschr(L"abc", L'c') != NULL); SAYN("wcsspn", wcsspn(L"aab", L"a"));
    { static const wint_t p[] = { L'a', L'Z', L'5', L' ', 0xe9, 0xc9, 0x416, 0x436, 0x4e2d, 0x3042, 0x1f600, 0x300, 0xad, 0x200b, 0x7f, 0, 0x2003, 0xff21 };
      for (i = 0; i < sizeof(p) / sizeof(p[0]); i++) {
          snprintf(b, sizeof(b), "%d%d%d%d%d%d%d%d up %ld low %ld width %d", !!iswalpha(p[i]), !!iswdigit(p[i]), !!iswalnum(p[i]), !!iswspace(p[i]), !!iswupper(p[i]), !!iswlower(p[i]), !!iswpunct(p[i]), !!iswprint(p[i]), (long)towupper(p[i]), (long)towlower(p[i]), wcwidth((wchar_t)p[i]));
          number(g_b, (long)p[i]); head(g_b); put_text(b, strlen(b)); end();
      } }
    head("wcstod"); D(wcstod(L"2.5e3x", NULL)); end();
    SAYN("wcswidth", wcswidth(L"a\u4e2d", 2));
    SAYN("wctype", wctype("alpha") != 0 && iswctype(L'a', wctype("alpha"))); SAYN("wctype unknown", wctype("nothing"));
}

/* -------------------------------------------------------------- patterns */

static void patterns(void)
{
    static const struct { const char *p, *s; int f; } m[] = {
        { "*.txt", "a.txt", 0 }, { "*.txt", ".txt", 0 }, { "*.txt", ".txt", FNM_PERIOD }, { "a?c", "abc", 0 }, { "a?c", "a/c", FNM_PATHNAME }, { "*", "a/b", FNM_PATHNAME }, { "*", "a/b", 0 }, { "[a-c]x", "bx", 0 }, { "[!a-c]x", "bx", 0 },
        { "[]a]", "]", 0 }, { "a\\*", "a*", 0 }, { "a\\*", "a\\b", FNM_NOESCAPE }, { "ABC", "abc", FNM_CASEFOLD }, { "a", "a/b", FNM_LEADING_DIR }, { "", "", 0 }, { "[[:digit:]]", "5", 0 }, { "[a", "[a", 0 } };
    static const struct { const char *p, *s; int f; } r[] = {
        { "a.c", "xabcx", REG_EXTENDED }, { "^a+$", "aaa", REG_EXTENDED }, { "(a)(b)?(c)", "xacx", REG_EXTENDED }, { "a|bc", "xbc", REG_EXTENDED }, { "[[:alpha:]]+", "12ab3", REG_EXTENDED }, { "x{2,3}", "axxxxb", REG_EXTENDED }, { "ABC", "xabc", REG_EXTENDED | REG_ICASE },
        { "\\(a\\)\\1", "baab", 0 }, { "a+", "a+", 0 }, { "^b", "a\nb", REG_EXTENDED | REG_NEWLINE }, { "(", "a", REG_EXTENDED }, { "[a", "a", REG_EXTENDED }, { "a**", "aa", REG_EXTENDED }, { "a{3,2}", "a", REG_EXTENDED }, { "nothing", "else", REG_EXTENDED }, { "", "a", REG_EXTENDED },
        { "\\bword\\b", "a word", REG_EXTENDED }, { "(a*)*", "b", REG_EXTENDED }, { "[b-a]", "a", REG_EXTENDED } };
    unsigned i, k;
    kind("fnmatch");
    for (i = 0; i < sizeof(m) / sizeof(m[0]); i++) { snprintf(g_b + 1000, 100, "%s of %s, %d", m[i].p, m[i].s, m[i].f); head(g_b + 1000); put_number(fnmatch(m[i].p, m[i].s, m[i].f)); end(); }
    kind("regex");
    for (i = 0; i < sizeof(r) / sizeof(r[0]); i++) {
        regex_t x;
        regmatch_t g[4];
        int e = regcomp(&x, r[i].p, r[i].f);
        snprintf(g_b + 1000, 100, "%s of %s, %d", r[i].p, r[i].s, r[i].f);
        head(g_b + 1000);
        put_number(e);
        if (e) { regerror(e, &x, g_b, 200); put_raw(" ", 1); put_text(g_b, strlen(g_b)); }
        else {
            e = regexec(&x, r[i].s, 4, g, 0);
            put_raw(" ", 1); put_number(e);
            for (k = 0; !e && k <= x.re_nsub && k < 4; k++) { snprintf(g_b, 50, " %d-%d", (int)g[k].rm_so, (int)g[k].rm_eo); put_text(g_b, strlen(g_b)); }
            regfree(&x);
        }
        end();
    }
    kind("getopt");
    {
        static const struct option o[] = { { "all", no_argument, 0, 'a' }, { "name", required_argument, 0, 'n' }, { "level", optional_argument, 0, 'l' }, { "alpha", no_argument, 0, 'p' }, { 0, 0, 0, 0 } };
        char *argv[] = { "p", "-a", "word", "--name=x", "--name", "y", "--level", "-l3", "-bz", "--al", "--none", "--", "-a", "last", NULL };
        int c;
        optind = 1;
        opterr = 0;
        while ((c = getopt_long(14, argv, "ab:n:l::", o, NULL)) != -1) { head("the next"); snprintf(g_b, 100, "%d %s at %d", c, optarg ? optarg : "none", optind); put_text(g_b, strlen(g_b)); end(); }
        head("the end"); snprintf(g_b, 200, "%d %s %s %s", optind, argv[optind - 1], argv[optind], argv[13]); put_text(g_b, strlen(g_b)); end();
        /* (As it was found, for whoever asks next.) */
        optind = opterr = 1;
    }
    kind("inet");
    {
        static const char *const a[] = { "1.2.3.4", "1.2.3", "1.2", "1", "0x7f.1", "010.1.1.1", "256.1.1.1", "1.2.3.4.5", "1.2.3.4 ", "", "a", "::1", "fe80::1", "::ffff:1.2.3.4", "1::2::3", "1:2:3:4:5:6:7:8", "1:2:3:4:5:6:7:8:9", "12345::", "::" };
        for (i = 0; i < sizeof(a) / sizeof(a[0]); i++) {
            struct in_addr v4;
            unsigned char v6[16];
            char t[64] = "";
            int x, y, z;
            memset(&v4, 0, sizeof(v4));
            x = inet_aton(a[i], &v4);
            z = inet_pton(AF_INET6, a[i], v6);
            if (z == 1) inet_ntop(AF_INET6, v6, t, sizeof(t));
            y = inet_pton(AF_INET, a[i], v6);
            head(a[i]); snprintf(g_b, 200, "%d %s, %d %02x, %d %s, %08x", x, inet_ntoa(v4), y, y == 1 ? v6[0] : 0, z, t, (unsigned)ntohl(inet_addr(a[i]))); put_text(g_b, strlen(g_b)); end();
        }
        { char t[4]; errno = 0; head("no room"); put_number(inet_ntop(AF_INET, "\1\2\3\4", t, sizeof(t)) != NULL); put_raw(" ", 1); put_number(errno); end(); }
        { errno = 0; head("no family"); put_number(inet_pton(99, "1.2.3.4", g_b)); put_raw(" ", 1); put_number(errno); end(); }
    }
}

/* ------------------------------------------------------------------ libm */

static void maths(void)
{
    static const double v[] = { 0.0, -0.0, 1.0, -1.0, 0.5, -0.5, 1.5, 2.5, -2.5, 3.7, -3.7, 1e10, 1e300, 1e-300, 5e-324, INFINITY, -INFINITY, NAN, 0.1, 100.0, -100.5, 4503599627370497.5, 710.0, -745.2, 3.141592653589793 };
    static const struct { const char *n; double (*f)(double); int exact; } one[] = {
        { "floor", floor, 1 }, { "ceil", ceil, 1 }, { "trunc", trunc, 1 }, { "round", round, 1 }, { "rint", rint, 1 }, { "nearbyint", nearbyint, 1 }, { "sqrt", sqrt, 1 }, { "cbrt", cbrt }, { "exp", exp }, { "exp2", exp2 }, { "expm1", expm1 }, { "log", log }, { "log2", log2 }, { "log10", log10 },
        { "log1p", log1p }, { "sin", sin }, { "cos", cos }, { "tan", tan }, { "asin", asin }, { "acos", acos }, { "atan", atan }, { "sinh", sinh }, { "cosh", cosh }, { "tanh", tanh }, { "asinh", asinh }, { "acosh", acosh }, { "atanh", atanh }, { "erf", erf }, { "erfc", erfc },
        { "tgamma", tgamma }, { "lgamma", lgamma }, { "fabs", fabs, 1 }, { "logb", logb, 1 } };
    static const struct { const char *n; double (*f)(double, double); int exact; } two[] = { { "pow", pow }, { "fmod", fmod, 1 }, { "remainder", remainder, 1 }, { "atan2", atan2 }, { "hypot", hypot }, { "fdim", fdim, 1 }, { "fmax", fmax, 1 }, { "fmin", fmin, 1 }, { "copysign", copysign, 1 }, { "nextafter", nextafter, 1 } };
    static const double p[][2] = { { 0, 0 }, { 2, 10 }, { -2, 3 }, { -2, 0.5 }, { 0, -1 }, { -0.0, -1 }, { 1, INFINITY }, { -1, INFINITY }, { 0.5, -INFINITY }, { NAN, 0 }, { 1, NAN }, { 5.5, 2 }, { -5.5, 2 }, { 5.5, -2 }, { 5, 0 }, { INFINITY, 2 }, { 3, INFINITY }, { 1e300, 1e300 }, { -0.0, 0.0 }, { 1e-310, 2 }, { 7, 2 } };
    unsigned i, k;
    for (i = 0; i < sizeof(one) / sizeof(one[0]); i++) {
        kind(one[i].n);
        for (k = 0; k < sizeof(v) / sizeof(v[0]); k++) {
            const double r = one[i].f(v[k]);
            snprintf(g_b + 100, 50, "%.17g", v[k]); head(g_b + 100);
            if (r != r) put_raw("nan", 3); else { snprintf(g_b, 50, one[i].exact ? "%a" : "%.13g", r); put_text(g_b, strlen(g_b)); }
            end();
        }
    }
    for (i = 0; i < sizeof(two) / sizeof(two[0]); i++) {
        kind(two[i].n);
        for (k = 0; k < sizeof(p) / sizeof(p[0]); k++) {
            const double r = two[i].f(p[k][0], p[k][1]);
            snprintf(g_b + 100, 80, "%.17g and %.17g", p[k][0], p[k][1]); head(g_b + 100);
            if (r != r) put_raw("nan", 3); else { snprintf(g_b, 50, two[i].exact ? "%a" : "%.13g", r); put_text(g_b, strlen(g_b)); }
            end();
        }
    }
    kind("libm");
    SAYN("lround 2.5", lround(2.5)); SAYN("lround -2.5", lround(-2.5)); SAYN("lrint 2.5", lrint(2.5)); SAYN("lrint 3.5", lrint(3.5)); SAYN("ilogb 8", ilogb(8.0)); SAYN("ilogb 0", ilogb(0.0)); SAYN("ilogb inf", ilogb(INFINITY)); SAYN("ilogb nan", ilogb(NAN)); SAYN("strtol as strtoll", strtol("4294967296", NULL, 10) == (sizeof(long) == 8 ? 4294967296ll : LONG_MAX));
    { int e; double m = frexp(10.0, &e); head("frexp 10"); snprintf(g_b, 50, "%a %d", m, e); put_text(g_b, strlen(g_b)); end(); }
    { double w; double f = modf(-3.75, &w); head("modf -3.75"); snprintf(g_b, 50, "%a %a", f, w); put_text(g_b, strlen(g_b)); end(); }
    { int q; double r = remquo(10.5, 3, &q); head("remquo"); snprintf(g_b, 50, "%a %d", r, q); put_text(g_b, strlen(g_b)); end(); }
    head("ldexp"); snprintf(g_b, 50, "%a %a", ldexp(1.5, 10), ldexp(1.0, -1080)); put_text(g_b, strlen(g_b)); end();
    head("scalbn"); snprintf(g_b, 50, "%a", scalbn(1.0, 2000)); put_text(g_b, strlen(g_b)); end();
    head("fma"); snprintf(g_b, 50, "%a", fma(0.1, 10.0, -1.0)); put_text(g_b, strlen(g_b)); end();
    head("sinf cosf"); snprintf(g_b, 80, "%.5g %.5g %.5g", (double)sinf(1.25f), (double)cosf(1.25f), (double)tanf(1.25f)); put_text(g_b, strlen(g_b)); end();
    head("powf expf logf"); snprintf(g_b, 80, "%.5g %.5g %.5g", (double)powf(1.1f, 7.3f), (double)expf(1.25f), (double)logf(1.25f)); put_text(g_b, strlen(g_b)); end();
    head("sqrtf cbrtf"); snprintf(g_b, 80, "%a %.5g", (double)sqrtf(2.0f), (double)cbrtf(2.0f)); put_text(g_b, strlen(g_b)); end();
    head("roundf rintf"); snprintf(g_b, 80, "%a %a %a", (double)roundf(2.5f), (double)rintf(2.5f), (double)truncf(-2.5f)); put_text(g_b, strlen(g_b)); end();
    head("fmodf atan2f"); snprintf(g_b, 80, "%a %.5g", (double)fmodf(5.5f, 2.0f), (double)atan2f(1.0f, -2.0f)); put_text(g_b, strlen(g_b)); end();
    head("sincos"); { double s, c; sincos(2.0, &s, &c); snprintf(g_b, 80, "%.13g %.13g", s, c); put_text(g_b, strlen(g_b)); } end();
    head("j0 j1 y0"); snprintf(g_b, 100, "%.12g %.12g %.12g", j0(1.5), j1(1.5), y0(1.5)); put_text(g_b, strlen(g_b)); end();
}

int t_texts_run(const char *dir, char *out, int cap)
{
    (void)dir;
    g_out = out;
    g_cap = cap;
    g_len = 0;
    prints();
    scans();
    numbers();
    times();
    texts();
    wides();
    patterns();
    maths();
    unsetenv("TZ");
    tzset();
    return g_len;
}

#ifdef T_CALLS_PROGRAM
int main(void)
{
    static char out[1 << 20];
    t_texts_run("", out, sizeof(out));
    fputs(out, stdout);
    return 0;
}
#endif

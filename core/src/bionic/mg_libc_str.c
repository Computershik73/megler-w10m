/* <string.h>, <ctype.h>, and the number parsing of <stdlib.h>. */
#include "mg_bionic.h"
#include "../mg_core.h"

#include <ctype.h>
#include <errno.h>
#include <math.h>
#include <stdio.h>

/*
 * memcpy, memmove and memset for the app's code, on ARM32 under MSVC (the phone's): copies of up to 128 bytes -- what a
 * game's frames are made of, a vertex, a matrix, a node of a list -- are done here with NEON's unaligned loads and stores,
 * every load of a block before its stores, so the same path serves memmove; larger ones go to the C runtime's, whose large
 * copies are NEON's already. Asphalt 9's game thread spent 4 to 9% of a core in the C runtime's (trace-profile,
 * 2026-11-28: its small-copy table CTable, memset, __memcpy_forward_large_neon). The flag mem-crt keeps the C runtime's for
 * all of them. Elsewhere, the C runtime's.
 */
#if MG_ARCH_ARM32 && defined(_MSC_VER)
#include <arm_neon.h>

static int g_mem_crt = -1;

static bool mem_fast(void)
{
    if (g_mem_crt < 0) g_mem_crt = mg_flag("mem-crt") ? 1 : 0;
    return !g_mem_crt;
}

/* `n` bytes, 128 at most, loaded whole before any is stored. */
static void mem_small(u8 *d, const u8 *s, size_t n)
{
    if (n >= 64) {
        uint8x16_t a = vld1q_u8(s), b = vld1q_u8(s + 16), c = vld1q_u8(s + 32), e = vld1q_u8(s + 48);
        uint8x16_t w = vld1q_u8(s + n - 64), x = vld1q_u8(s + n - 48), y = vld1q_u8(s + n - 32), z = vld1q_u8(s + n - 16);
        vst1q_u8(d, a);
        vst1q_u8(d + 16, b);
        vst1q_u8(d + 32, c);
        vst1q_u8(d + 48, e);
        vst1q_u8(d + n - 64, w);
        vst1q_u8(d + n - 48, x);
        vst1q_u8(d + n - 32, y);
        vst1q_u8(d + n - 16, z);
    } else if (n >= 32) {
        uint8x16_t a = vld1q_u8(s), b = vld1q_u8(s + 16), y = vld1q_u8(s + n - 32), z = vld1q_u8(s + n - 16);
        vst1q_u8(d, a);
        vst1q_u8(d + 16, b);
        vst1q_u8(d + n - 32, y);
        vst1q_u8(d + n - 16, z);
    } else if (n >= 16) {
        uint8x16_t a = vld1q_u8(s), z = vld1q_u8(s + n - 16);
        vst1q_u8(d, a);
        vst1q_u8(d + n - 16, z);
    } else if (n >= 8) {
        uint8x8_t a = vld1_u8(s), z = vld1_u8(s + n - 8);
        vst1_u8(d, a);
        vst1_u8(d + n - 8, z);
    } else if (n >= 4) {
        u32 a = *(const __unaligned u32 *)s, z = *(const __unaligned u32 *)(s + n - 4);
        *(__unaligned u32 *)d = a;
        *(__unaligned u32 *)(d + n - 4) = z;
    } else if (n) {
        u8 a = s[0], m = s[n >> 1], z = s[n - 1];
        d[0] = a;
        d[n >> 1] = m;
        d[n - 1] = z;
    }
}

void *mg_guest_memcpy(void *d, const void *s, size_t n)
{
    if (n > 128 || !mem_fast()) return memcpy(d, s, n);
    mem_small((u8 *)d, (const u8 *)s, n);
    return d;
}

void *mg_guest_memmove(void *d, const void *s, size_t n)
{
    if (n > 128 || !mem_fast()) return memmove(d, s, n);
    mem_small((u8 *)d, (const u8 *)s, n);
    return d;
}

void *mg_guest_memset(void *d, int c, size_t n)
{
    u8 *p = (u8 *)d;
    uint8x16_t v;
    if (n > 256 || !mem_fast()) return memset(d, c, n);
    v = vdupq_n_u8((u8)c);
    if (n >= 16) {
        size_t i;
        for (i = 0; i + 16 <= n; i += 16) vst1q_u8(p + i, v);
        vst1q_u8(p + n - 16, v);
    } else if (n >= 8) {
        vst1_u8(p, vget_low_u8(v));
        vst1_u8(p + n - 8, vget_low_u8(v));
    } else {
        size_t i;
        for (i = 0; i < n; i++) p[i] = (u8)c;
    }
    return d;
}
#else
void *mg_guest_memcpy(void *d, const void *s, size_t n) { return memcpy(d, s, n); }
void *mg_guest_memmove(void *d, const void *s, size_t n) { return memmove(d, s, n); }
void *mg_guest_memset(void *d, int c, size_t n) { return memset(d, c, n); }
#endif

/*
 * strlen and strcmp for the app's code, on 32-bit ARM: sixteen bytes at a time. The phone's C runtime takes one (three
 * instructions a byte to measure a string, six to compare two): of the host's code that ran as ART compiled the Play Store
 * on the HP Elite x3 a quarter was these two, over the names of classes, and every app's native code calls them. An aligned
 * load reads past a string's end but never past its page. The flag mem-crt keeps the C runtime's. (On the test host as well,
 * whose own are GNU's: what is tested is what the phone runs.)
 */
#if MG_ARCH_ARM32 && (defined(_MSC_VER) || defined(__ARM_NEON))
#include <arm_neon.h>
#if defined(_MSC_VER)
#include <intrin.h>
#endif

static bool str_fast(void)
{
    static int crt = -1;
    if (crt < 0) crt = mg_flag("mem-crt") ? 1 : 0;
    return !crt;
}

/* The place of the first of sixteen bytes, each 0 or 0xFF, that is set; 16: none is. */
static unsigned str_first(uint8x16_t set)
{
    /* (Four bits a byte: the low half of each pair of bytes shifted into one.) */
    const u64 bits = vget_lane_u64(vreinterpret_u64_u8(vshrn_n_u16(vreinterpretq_u16_u8(set), 4)), 0);
    const u32 low = (u32)bits, high = (u32)(bits >> 32);
#if defined(_MSC_VER)
    unsigned long at;
    if (_BitScanForward(&at, low)) return (unsigned)at >> 2;
    return _BitScanForward(&at, high) ? 8 + ((unsigned)at >> 2) : 16;
#else
    if (low) return (unsigned)__builtin_ctz(low) >> 2;
    return high ? 8 + ((unsigned)__builtin_ctz(high) >> 2) : 16;
#endif
}

size_t mg_guest_strlen(const char *s)
{
    /* (From the sixteen bytes the string begins in, those before it left out.) */
    static const u8 k_from[32] = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255 };
    const uint8x16_t zero = vdupq_n_u8(0);
    const u8 *block = (const u8 *)((mg_addr)s & ~(mg_addr)15);
    unsigned at;
    if (!str_fast()) return strlen(s);
    at = str_first(vandq_u8(vceqq_u8(vld1q_u8(block), zero), vld1q_u8(k_from + 16 - ((mg_addr)s & 15))));
    while (at == 16) {
        block += 16;
        at = str_first(vceqq_u8(vld1q_u8(block), zero));
    }
    return (size_t)(block + at - (const u8 *)s);
}

int mg_guest_strcmp(const char *a0, const char *b0)
{
    const u8 *a = (const u8 *)a0, *b = (const u8 *)b0;
    const uint8x16_t zero = vdupq_n_u8(0);
    if (*a != *b || !*a) return (int)*a - (int)*b;
    if (!str_fast()) return strcmp(a0, b0);
    for (;; a += 16, b += 16) {
        unsigned at;
        if (((mg_addr)a & (MG_PAGE - 1)) > MG_PAGE - 16 || ((mg_addr)b & (MG_PAGE - 1)) > MG_PAGE - 16) {
            /* (Sixteen bytes of one of them reach into its next page, which may not be there: one by one.) */
            for (at = 0; at < 16 && a[at] == b[at] && a[at]; at++) {}
        } else {
            const uint8x16_t x = vld1q_u8(a), y = vld1q_u8(b);
            at = str_first(vornq_u8(vceqq_u8(x, zero), vceqq_u8(x, y)));
        }
        if (at < 16) return (int)a[at] - (int)b[at];
    }
}
#else
size_t mg_guest_strlen(const char *s) { return strlen(s); }
int mg_guest_strcmp(const char *a, const char *b) { return strcmp(a, b); }
#endif

/* ------------------------------------------------------- what the host lacks */

static void *g_memrchr(const void *s, int c, size_t n)
{
    const u8 *p = (const u8 *)s + n;
    while (p > (const u8 *)s)
        if (*--p == (u8)c) return (void *)p;
    return NULL;
}

static void *g_memmem(const void *hay, size_t hn, const void *needle, size_t nn)
{
    const u8 *h = (const u8 *)hay;
    size_t i;
    if (!nn) return (void *)hay;
    if (hn < nn) return NULL;
    for (i = 0; i + nn <= hn; i++)
        if (h[i] == *(const u8 *)needle && !memcmp(h + i, needle, nn)) return (void *)(h + i);
    return NULL;
}

static void *g_mempcpy(void *d, const void *s, size_t n) { return (u8 *)memcpy(d, s, n) + n; }

static int g_strcasecmp(const char *a, const char *b)
{
    for (;; a++, b++) {
        int x = tolower((u8)*a), y = tolower((u8)*b);
        if (x != y || !x) return x - y;
    }
}

static int g_strncasecmp(const char *a, const char *b, size_t n)
{
    for (; n; a++, b++, n--) {
        int x = tolower((u8)*a), y = tolower((u8)*b);
        if (x != y || !x) return x - y;
    }
    return 0;
}

static char *g_strcasestr(const char *hay, const char *needle)
{
    size_t n = strlen(needle);
    if (!n) return (char *)hay;
    for (; *hay; hay++)
        if (!g_strncasecmp(hay, needle, n)) return (char *)hay;
    return NULL;
}

static size_t g_strnlen(const char *s, size_t max)
{
    size_t n = 0;
    while (n < max && s[n]) n++;
    return n;
}

static size_t g_strlcat(char *dst, const char *src, size_t cap)
{
    size_t d = g_strnlen(dst, cap), s = strlen(src);
    if (d == cap) return cap + s;
    if (s < cap - d) memcpy(dst + d, src, s + 1);
    else {
        memcpy(dst + d, src, cap - d - 1);
        dst[cap - 1] = 0;
    }
    return d + s;
}

static char *g_stpcpy(char *d, const char *s)
{
    size_t n = strlen(s);
    memcpy(d, s, n + 1);
    return d + n;
}

static char *g_stpncpy(char *d, const char *s, size_t n)
{
    size_t len = g_strnlen(s, n);
    memcpy(d, s, len);
    memset(d + len, 0, n - len);
    return d + len;
}

static char *g_strndup(const char *s, size_t n)
{
    size_t len = g_strnlen(s, n);
    char *d = (char *)mg_g_malloc(len + 1);
    if (!d) return NULL;
    memcpy(d, s, len);
    d[len] = 0;
    return d;
}

static char *g_strtok_r(char *s, const char *delim, char **save)
{
    char *end;
    if (!s) s = *save;
    if (!s) return NULL;
    s += strspn(s, delim);
    if (!*s) {
        *save = NULL;
        return NULL;
    }
    end = s + strcspn(s, delim);
    if (*end) {
        *end = 0;
        *save = end + 1;
    } else {
        *save = NULL;
    }
    return s;
}

static char *g_strtok(char *s, const char *delim)
{
    static MG_THREAD_LOCAL char *save;
    return g_strtok_r(s, delim, &save);
}

static char *g_strsep(char **sp, const char *delim)
{
    char *s = *sp, *end;
    if (!s) return NULL;
    end = s + strcspn(s, delim);
    if (*end) {
        *end = 0;
        *sp = end + 1;
    } else {
        *sp = NULL;
    }
    return s;
}

static char *g_strchrnul(const char *s, int c)
{
    while (*s && *s != (char)c) s++;
    return (char *)s;
}

static void g_bcopy(const void *s, void *d, size_t n) { memmove(d, s, n); }
static void g_bzero(void *d, size_t n) { memset(d, 0, n); }
static int g_bcmp(const void *a, const void *b, size_t n) { return memcmp(a, b, n); }
static char *g_index(const char *s, int c) { return (char *)strchr(s, c); }
static char *g_rindex(const char *s, int c) { return (char *)strrchr(s, c); }

static int g_ffs(int v)
{
    int n = 1;
    if (!v) return 0;
    while (!(v & 1)) {
        v = (int)((unsigned)v >> 1);
        n++;
    }
    return n;
}

/* The host's own are intrinsics on some compilers; these make sure an address exists. */
static void *g_memcpy(void *d, const void *s, size_t n) { return mg_guest_memcpy(d, s, n); }
static void *g_memmove(void *d, const void *s, size_t n) { return mg_guest_memmove(d, s, n); }
static void *g_memset(void *d, int c, size_t n) { return mg_guest_memset(d, c, n); }
static int g_memcmp(const void *a, const void *b, size_t n) { return memcmp(a, b, n); }
static void *g_memchr(const void *s, int c, size_t n) { return (void *)memchr(s, c, n); }
static size_t g_strlen(const char *s) { return mg_guest_strlen(s); }
static char *g_strcpy(char *d, const char *s) { return strcpy(d, s); }
static char *g_strncpy(char *d, const char *s, size_t n) { return strncpy(d, s, n); }
static char *g_strcat(char *d, const char *s) { return strcat(d, s); }
static char *g_strncat(char *d, const char *s, size_t n) { return strncat(d, s, n); }
static int g_strcmp(const char *a, const char *b) { return mg_guest_strcmp(a, b); }
static int g_strncmp(const char *a, const char *b, size_t n) { return strncmp(a, b, n); }
static char *g_strchr(const char *s, int c) { return (char *)strchr(s, c); }
static char *g_strrchr(const char *s, int c) { return (char *)strrchr(s, c); }
static char *g_strstr(const char *a, const char *b) { return (char *)strstr(a, b); }
static size_t g_strspn(const char *a, const char *b) { return strspn(a, b); }
static size_t g_strcspn(const char *a, const char *b) { return strcspn(a, b); }
static char *g_strpbrk(const char *a, const char *b) { return (char *)strpbrk(a, b); }
static size_t g_strxfrm(char *d, const char *s, size_t n)
{
    size_t len = strlen(s);
    if (n) mg_strlcpy(d, s, n);
    return len;
}

/* FORTIFY's checked variants: the check is the compiler's business, the work is the plain function's. */
static void *g_memcpy_chk(void *d, const void *s, size_t n, size_t dn) { (void)dn; return mg_guest_memcpy(d, s, n); }
static void *g_memmove_chk(void *d, const void *s, size_t n, size_t dn) { (void)dn; return mg_guest_memmove(d, s, n); }
static void *g_memset_chk(void *d, int c, size_t n, size_t dn) { (void)dn; return mg_guest_memset(d, c, n); }
static char *g_strcpy_chk(char *d, const char *s, size_t dn) { (void)dn; return strcpy(d, s); }
static char *g_strncpy_chk(char *d, const char *s, size_t n, size_t dn) { (void)dn; return strncpy(d, s, n); }
static char *g_strncpy_chk2(char *d, const char *s, size_t n, size_t dn, size_t sn) { (void)dn; (void)sn; return strncpy(d, s, n); }
static char *g_strcat_chk(char *d, const char *s, size_t dn) { (void)dn; return strcat(d, s); }
static char *g_strncat_chk(char *d, const char *s, size_t n, size_t dn) { (void)dn; return strncat(d, s, n); }
static size_t g_strlen_chk(const char *s, size_t sn) { (void)sn; return mg_guest_strlen(s); }
static char *g_strchr_chk(const char *s, int c, size_t sn) { (void)sn; return (char *)strchr(s, c); }
static char *g_strrchr_chk(const char *s, int c, size_t sn) { (void)sn; return (char *)strrchr(s, c); }
static size_t g_strlcpy_chk(char *d, const char *s, size_t n, size_t dn) { (void)dn; return mg_strlcpy(d, s, n); }
static size_t g_strlcat_chk(char *d, const char *s, size_t n, size_t dn) { (void)dn; return g_strlcat(d, s, n); }
static void *g_memchr_chk(const void *s, int c, size_t n, size_t sn) { (void)sn; return (void *)memchr(s, c, n); }
static void *g_memrchr_chk(const void *s, int c, size_t n, size_t sn) { (void)sn; return g_memrchr(s, c, n); }
static char *g_stpcpy_chk(char *d, const char *s, size_t dn) { (void)dn; return g_stpcpy(d, s); }

/* ------------------------------------------------------------------ errors */

/* (Android's texts, by the number: NULL where Linux has no such error.) */
static const char *const k_errors[] = {
    "Success", "Operation not permitted", "No such file or directory", "No such process", "Interrupted system call", "I/O error",
    "No such device or address", "Argument list too long", "Exec format error", "Bad file descriptor", "No child processes", "Try again",
    "Out of memory", "Permission denied", "Bad address", "Block device required", "Device or resource busy", "File exists", "Cross-device link",
    "No such device", "Not a directory", "Is a directory", "Invalid argument", "File table overflow", "Too many open files", "Not a typewriter",
    "Text file busy", "File too large", "No space left on device", "Illegal seek", "Read-only file system", "Too many links", "Broken pipe",
    "Math argument out of domain of func", "Math result not representable", "Resource deadlock would occur", "File name too long",
    "No record locks available", "Function not implemented", "Directory not empty", "Too many symbolic links encountered", NULL,
    "No message of desired type", "Identifier removed", "Channel number out of range", "Level 2 not synchronized", "Level 3 halted", "Level 3 reset",
    "Link number out of range", "Protocol driver not attached", "No CSI structure available", "Level 2 halted", "Invalid exchange",
    "Invalid request descriptor", "Exchange full", "No anode", "Invalid request code", "Invalid slot", NULL, "Bad font file format",
    "Device not a stream", "No data available", "Timer expired", "Out of streams resources", "Machine is not on the network", "Package not installed",
    "Object is remote", "Link has been severed", "Advertise error", "Srmount error", "Communication error on send", "Protocol error",
    "Multihop attempted", "RFS specific error", "Not a data message", "Value too large for defined data type", "Name not unique on network",
    "File descriptor in bad state", "Remote address changed", "Can not access a needed shared library", "Accessing a corrupted shared library",
    ".lib section in a.out corrupted", "Attempting to link in too many shared libraries", "Cannot exec a shared library directly",
    "Illegal byte sequence", "Interrupted system call should be restarted", "Streams pipe error", "Too many users", "Socket operation on non-socket",
    "Destination address required", "Message too long", "Protocol wrong type for socket", "Protocol not available", "Protocol not supported",
    "Socket type not supported", "Operation not supported on transport endpoint", "Protocol family not supported",
    "Address family not supported by protocol", "Address already in use", "Cannot assign requested address", "Network is down",
    "Network is unreachable", "Network dropped connection because of reset", "Software caused connection abort", "Connection reset by peer",
    "No buffer space available", "Transport endpoint is already connected", "Transport endpoint is not connected",
    "Cannot send after transport endpoint shutdown", "Too many references: cannot splice", "Connection timed out", "Connection refused",
    "Host is down", "No route to host", "Operation already in progress", "Operation now in progress", "Stale NFS file handle",
    "Structure needs cleaning", "Not a XENIX named type file", "No XENIX semaphores available", "Is a named type file", "Remote I/O error",
    "Quota exceeded", "No medium found", "Wrong medium type", "Operation Canceled", "Required key not available", "Key has expired",
    "Key has been revoked", "Key was rejected by service", "Owner died", "State not recoverable", "Operation not possible due to RF-kill",
    "Memory page has hardware error",
};

static char *g_strerror(int e)
{
    static MG_THREAD_LOCAL char buf[40];
    if (e >= 0 && e < (int)MG_COUNT(k_errors) && k_errors[e]) return (char *)(uintptr_t)k_errors[e];
    snprintf(buf, sizeof(buf), "Unknown error %d", e);
    return buf;
}

/* bionic's strerror_r is the POSIX one (an int result) unless the app asked for GNU's; both fill the buffer. */
static int g_strerror_r(int e, char *buf, size_t n)
{
    mg_strlcpy(buf, g_strerror(e), n);
    return 0;
}

static char *g_gnu_strerror_r(int e, char *buf, size_t n)
{
    mg_strlcpy(buf, g_strerror(e), n);
    return buf;
}

static const char *const k_signals[] = {
    NULL, "Hangup", "Interrupt", "Quit", "Illegal instruction", "Trap", "Aborted", "Bus error", "Floating point exception", "Killed", "User signal 1",
    "Segmentation fault", "User signal 2", "Broken pipe", "Alarm clock", "Terminated", "Stack fault", "Child exited", "Continue", "Stopped (signal)",
    "Stopped", "Stopped (tty input)", "Stopped (tty output)", "Urgent I/O condition", "CPU time limit exceeded", "File size limit exceeded",
    "Virtual timer expired", "Profiling timer expired", "Window size changed", "I/O possible", "Power failure", "Bad system call",
};
enum { G_SIGRTMIN = 36 };       /* (__libc_current_sigrtmin's) */
static char *g_strsignal(int sig)
{
    static MG_THREAD_LOCAL char buf[32];
    if (sig > 0 && sig < (int)MG_COUNT(k_signals)) return (char *)(uintptr_t)k_signals[sig];
    if (sig >= G_SIGRTMIN && sig <= 64) snprintf(buf, sizeof(buf), "Real-time signal %d", sig - G_SIGRTMIN);
    else snprintf(buf, sizeof(buf), "Unknown signal %d", sig);
    return buf;
}

/* ----------------------------------------------------------------- numbers */

/*
 * strtol and its kin as bionic's: a base that is none is EINVAL, and "0x" with no digit after it is the number 0 with an x left.
 * The number without its sign; *over: past what 64 bits hold.
 */
static u64 digits_of(const char *s, char **end, int base, bool *negative, bool *over)
{
    const char *p = s, *from;
    u64 v = 0;
    *negative = *over = false;
    if (end) *end = (char *)(uintptr_t)s;
    if (base < 0 || base == 1 || base > 36) {
        mg_set_errno(GE_INVAL);
        return 0;
    }
    while (*p == ' ' || (*p >= 9 && *p <= 13)) p++;
    if (*p == '-' || *p == '+') *negative = *p++ == '-';
#define DIGIT(c) ((c) >= '0' && (c) <= '9' ? (c) - '0' : ((c) | 0x20) >= 'a' && ((c) | 0x20) <= 'z' ? ((c) | 0x20) - 'a' + 10 : 99)
    if ((base == 0 || base == 16) && p[0] == '0' && (p[1] | 0x20) == 'x' && DIGIT(p[2]) < 16) {
        p += 2;
        base = 16;
    }
    if (!base) base = *p == '0' ? 8 : 10;
    for (from = p; DIGIT(*p) < base; p++) {
        const u64 next = v * (u64)base + (u64)DIGIT(*p);
        if (v > ~(u64)0 / (u64)base || next < v * (u64)base) *over = true;
        v = next;
    }
#undef DIGIT
    if (p != from && end) *end = (char *)(uintptr_t)p;
    return v;
}
/* Within a signed type of so many bytes, and within an unsigned one (where a minus turns the number about): ERANGE and its limit else. */
static i64 signed_of(const char *s, char **end, int base, int bytes)
{
    const u64 most = ((u64)1 << (bytes * 8 - 1)) - 1;
    bool negative, over;
    const u64 v = digits_of(s, end, base, &negative, &over);
    if (over || v > most + (negative ? 1 : 0)) {
        mg_set_errno(GE_RANGE);
        return negative ? -(i64)most - 1 : (i64)most;
    }
    return (i64)(negative ? 0 - v : v);
}
static u64 unsigned_of(const char *s, char **end, int base, int bytes)
{
    const u64 most = ~(u64)0 >> (64 - bytes * 8);
    bool negative, over;
    const u64 v = digits_of(s, end, base, &negative, &over);
    if (over || v > most) {
        mg_set_errno(GE_RANGE);
        return most;
    }
    return (negative ? 0 - v : v) & most;
}

static glong g_strtol(const char *s, char **end, int base) { return (glong)signed_of(s, end, base, (int)sizeof(glong)); }
static gulong g_strtoul(const char *s, char **end, int base) { return (gulong)unsigned_of(s, end, base, (int)sizeof(gulong)); }
static i64 g_strtoll(const char *s, char **end, int base) { return signed_of(s, end, base, 8); }
static u64 g_strtoull(const char *s, char **end, int base) { return unsigned_of(s, end, base, 8); }

/* Whether a number in hexadecimal, which ends at `end`, has no bit below 2^least: 0x1p-1074 is what it says to the last bit. */
static bool hex_exact(const char *s, const char *end, int least)
{
    int at = 0, low = 0, exp = 0;
    bool point = false, any = false, neg;
    while (s < end && *s != 'x' && *s != 'X') {
        if (*s >= '1' && *s <= '9') return false;       /* (a decimal one) */
        s++;
    }
    if (s >= end) return false;
    for (s++; s < end && (*s | 0x20) != 'p'; s++) {
        const int d = *s >= '0' && *s <= '9' ? *s - '0' : (*s | 0x20) - 'a' + 10;
        if (*s == '.') {
            point = true;
            continue;
        }
        /* (`at`: the power of two the digit's lowest bit stands for, as if the point were behind it.) */
        if (point) at -= 4;
        else if (any) low += 4;
        if (d) {
            low = at + (d & 1 ? 0 : d & 2 ? 1 : d & 4 ? 2 : 3);
            any = true;
        }
    }
    if (!any) return true;
    if (s < end) {
        neg = s[1] == '-';
        for (s += s[1] == '-' || s[1] == '+' ? 2 : 1; s < end; s++) exp = exp < 100000 ? exp * 10 + (*s - '0') : exp;
        low += neg ? -exp : exp;
    }
    return low >= least;
}

/*
 * The host's own for these: digits rounded right on each. It sets the host's errno, ERANGE for what is too great or too
 * small; bionic has it too for a number too small for all its digits (a denormal one, 1e-310), and glibc, the tests' host,
 * for the least that is none as well.
 */
static double parse_double(const char *s, char **end)
{
    double v, a;
    char *past;
    errno = 0;
    v = strtod(s, &past);
    if (end) *end = past;
    a = v < 0 ? -v : v;
    if ((errno && (a == 0 || a > 1.7976931348623157e308)) || (a > 0 && a < 2.2250738585072014e-308 && !hex_exact(s, past, -1074))) mg_set_errno(GE_RANGE);
    return v;
}
static float parse_float(const char *s, char **end)
{
    float v, a;
    char *past;
    errno = 0;
    v = strtof(s, &past);
    if (end) *end = past;
    a = v < 0 ? -v : v;
    if ((errno && (a == 0 || a > 3.40282347e38f)) || (a > 0 && a < 1.17549435e-38f && !hex_exact(s, past, -149))) mg_set_errno(GE_RANGE);
    return v;
}
static gdouble g_strtod(const char *s, char **end) { return mg_gdb(parse_double(s, end)); }
static gfloat g_strtof(const char *s, char **end) { return mg_gfb(parse_float(s, end)); }
static gldouble g_strtold(const char *s, char **end) { return mg_gldb(parse_double(s, end)); }
static glong g_strtol_l(const char *s, char **end, int base, void *loc) { (void)loc; return g_strtol(s, end, base); }
static gulong g_strtoul_l(const char *s, char **end, int base, void *loc) { (void)loc; return g_strtoul(s, end, base); }
static i64 g_strtoll_l(const char *s, char **end, int base, void *loc) { (void)loc; return g_strtoll(s, end, base); }
static u64 g_strtoull_l(const char *s, char **end, int base, void *loc) { (void)loc; return g_strtoull(s, end, base); }
static gdouble g_strtod_l(const char *s, char **end, void *loc) { (void)loc; return g_strtod(s, end); }
static gfloat g_strtof_l(const char *s, char **end, void *loc) { (void)loc; return g_strtof(s, end); }
static gldouble g_strtold_l(const char *s, char **end, void *loc) { (void)loc; return g_strtold(s, end); }
static int g_atoi(const char *s) { return (int)g_strtol(s, NULL, 10); }
static glong g_atol(const char *s) { return g_strtol(s, NULL, 10); }
static i64 g_atoll(const char *s) { return strtoll(s, NULL, 10); }
static gdouble g_atof(const char *s) { return mg_gdb(strtod(s, NULL)); }
static int g_abs(int v) { return v < 0 ? -v : v; }
static glong g_labs(glong v) { return v < 0 ? -v : v; }
static i64 g_llabs(i64 v) { return v < 0 ? -v : v; }

/* div_t, ldiv_t (two longs: two ints in 32-bit Android, as div_t) and lldiv_t, returned by value. */
typedef struct g_div_t { int quot, rem; } g_div_t;
typedef struct g_ldiv_t { glong quot, rem; } g_ldiv_t;
typedef struct g_lldiv_t { i64 quot, rem; } g_lldiv_t;
static g_div_t g_div(int a, int b) { g_div_t r; r.quot = a / b; r.rem = a % b; return r; }
static g_ldiv_t g_ldiv(glong a, glong b) { g_ldiv_t r; r.quot = a / b; r.rem = a % b; return r; }
static g_lldiv_t g_lldiv(i64 a, i64 b) { g_lldiv_t r; r.quot = a / b; r.rem = a % b; return r; }

/* ------------------------------------------------------------------- ctype
 *
 * The C locale, always: Android has no other for these. Old NDK headers test
 * a table (_ctype_) inline instead of calling a function, so the table exists.
 */
#define CT_U 0x01
#define CT_L 0x02
#define CT_N 0x04
#define CT_S 0x08
#define CT_P 0x10
#define CT_C 0x20
#define CT_X 0x40
#define CT_B 0x80

static char g_ctype_table[257];
static short g_tolower_table[257], g_toupper_table[257];
static const char *g_ctype_ptr = g_ctype_table;
static const short *g_tolower_ptr = g_tolower_table, *g_toupper_ptr = g_toupper_table;

void mg_ctype_init(void)
{
    int c;
    for (c = 0; c < 256; c++) {
        char f = 0;
        if (c < 128) {
            if (c >= 'A' && c <= 'Z') f |= CT_U;
            if (c >= 'a' && c <= 'z') f |= CT_L;
            if (c >= '0' && c <= '9') f |= CT_N;
            if ((c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f')) f |= CT_X;
            if (c == ' ' || (c >= 9 && c <= 13)) f |= CT_S;
            if (c == ' ') f |= (char)CT_B;
            if (c < 32 || c == 127) f |= CT_C;
            if (c > 32 && c < 127 && !(f & (CT_U | CT_L | CT_N))) f |= CT_P;
        }
        g_ctype_table[c + 1] = f;
        g_tolower_table[c + 1] = (short)((c >= 'A' && c <= 'Z') ? c + 32 : c);
        g_toupper_table[c + 1] = (short)((c >= 'a' && c <= 'z') ? c - 32 : c);
    }
    g_tolower_table[0] = g_toupper_table[0] = -1;
}

#define CT(c) ((unsigned)(c) < 256 ? g_ctype_table[(c) + 1] : 0)
static int g_isalpha(int c) { return (CT(c) & (CT_U | CT_L)) != 0; }
static int g_isupper(int c) { return (CT(c) & CT_U) != 0; }
static int g_islower(int c) { return (CT(c) & CT_L) != 0; }
static int g_isdigit(int c) { return (CT(c) & CT_N) != 0; }
static int g_isxdigit(int c) { return (CT(c) & (CT_N | CT_X)) != 0; }
static int g_isspace(int c) { return (CT(c) & CT_S) != 0; }
static int g_ispunct(int c) { return (CT(c) & CT_P) != 0; }
static int g_isalnum(int c) { return (CT(c) & (CT_U | CT_L | CT_N)) != 0; }
static int g_isprint(int c) { return c >= 32 && c < 127; }
static int g_isgraph(int c) { return c > 32 && c < 127; }
static int g_iscntrl(int c) { return (CT(c) & CT_C) != 0; }
static int g_isblank(int c) { return c == ' ' || c == '\t'; }
static int g_isascii(int c) { return (unsigned)c < 128; }
static int g_toascii(int c) { return c & 127; }
static int g_tolower(int c) { return (c >= 'A' && c <= 'Z') ? c + 32 : c; }
static int g_toupper(int c) { return (c >= 'a' && c <= 'z') ? c - 32 : c; }

#define CT_L_VARIANT(name) static int name##_l(int c, void *loc) { (void)loc; return name(c); }
CT_L_VARIANT(g_isalpha) CT_L_VARIANT(g_isupper) CT_L_VARIANT(g_islower) CT_L_VARIANT(g_isdigit) CT_L_VARIANT(g_isxdigit)
CT_L_VARIANT(g_isspace) CT_L_VARIANT(g_ispunct) CT_L_VARIANT(g_isalnum) CT_L_VARIANT(g_isprint) CT_L_VARIANT(g_isgraph)
CT_L_VARIANT(g_iscntrl) CT_L_VARIANT(g_isblank) CT_L_VARIANT(g_tolower) CT_L_VARIANT(g_toupper)

static int g_strcoll_l(const char *a, const char *b, void *loc) { (void)loc; return strcmp(a, b); }
static size_t g_strxfrm_l(char *d, const char *s, size_t n, void *loc) { (void)loc; return g_strxfrm(d, s, n); }
static int g_strcasecmp_l(const char *a, const char *b, void *loc) { (void)loc; return g_strcasecmp(a, b); }
static int g_strncasecmp_l(const char *a, const char *b, size_t n, void *loc) { (void)loc; return g_strncasecmp(a, b, n); }

/*
 * fnmatch, as bionic's (OpenBSD's): `*`, `?`, bracket expressions (ranges; `!` or `^` to negate; a `]` first is one of
 * them; one not closed is a `[` like any other), and a backslash escaping the next unless FNM_NOESCAPE. FNM_PATHNAME: a
 * slash is matched only by a slash. FNM_PERIOD: a leading period (and, with FNM_PATHNAME, one after a slash) only by a
 * period. FNM_LEADING_DIR: the string may go on after a slash where the pattern ends. FNM_CASEFOLD: letters in either
 * case. 0 when the string matches, FNM_NOMATCH when not.
 */
enum { G_FNM_NOMATCH = 1, G_FNM_NOESCAPE = 1, G_FNM_PATHNAME = 2, G_FNM_PERIOD = 4, G_FNM_LEADING_DIR = 8, G_FNM_CASEFOLD = 0x10 };

static int fn_fold(int c, int flags) { return (flags & G_FNM_CASEFOLD) && c >= 'A' && c <= 'Z' ? c + ('a' - 'A') : c; }

static bool fn_leading_period(const char *s, const char *start, int flags)
{
    return (flags & G_FNM_PERIOD) && *s == '.' && (s == start || ((flags & G_FNM_PATHNAME) && s[-1] == '/'));
}

static const struct { const char *name; int (*is)(int c); } k_classes[] = {
    { "alpha", g_isalpha }, { "digit", g_isdigit }, { "alnum", g_isalnum }, { "space", g_isspace }, { "upper", g_isupper }, { "lower", g_islower },
    { "punct", g_ispunct }, { "print", g_isprint }, { "graph", g_isgraph }, { "cntrl", g_iscntrl }, { "xdigit", g_isxdigit }, { "blank", g_isblank },
};

/* The bracket expression at p (just after its `[`) against c: 1 in it, 0 not, -1 not closed. *end: just after its `]`. */
static int fn_bracket(const char *p, int c, int flags, const char **end)
{
    bool negate = *p == '!' || *p == '^', in = false;
    if (negate) p++;
    c = fn_fold(c, flags);
    do {
        int lo = (u8)*p, hi, i;
        if (!lo) return -1;
        if (lo == '[' && p[1] == ':') {
            /* A class of characters, [:digit:]. */
            const char *const close = strstr(p + 2, ":]");
            for (i = 0; close && i < (int)MG_COUNT(k_classes); i++) {
                if (strlen(k_classes[i].name) != (size_t)(close - p - 2) || strncmp(p + 2, k_classes[i].name, (size_t)(close - p - 2))) continue;
                if (k_classes[i].is(c)) in = true;
                break;
            }
            if (close && i < (int)MG_COUNT(k_classes)) {
                p = close + 2;
                continue;
            }
        }
        if (lo == '\\' && !(flags & G_FNM_NOESCAPE) && p[1]) lo = (u8)*++p;
        p++;
        hi = lo;
        if (*p == '-' && p[1] && p[1] != ']') {
            hi = (u8)*++p;
            if (hi == '\\' && !(flags & G_FNM_NOESCAPE) && p[1]) hi = (u8)*++p;
            p++;
        }
        if (fn_fold(lo, flags) <= c && c <= fn_fold(hi, flags)) in = true;
    } while (*p != ']');
    *end = p + 1;
    return in != negate;
}

static int fn_match(const char *p, const char *s, const char *start, int flags)
{
    for (;;) {
        int c = (u8)*p++, r;
        const char *after;
        switch (c) {
        case 0:
            return !*s || ((flags & G_FNM_LEADING_DIR) && *s == '/') ? 0 : G_FNM_NOMATCH;
        case '?':
            if (!*s || (*s == '/' && (flags & G_FNM_PATHNAME)) || fn_leading_period(s, start, flags)) return G_FNM_NOMATCH;
            s++;
            break;
        case '*':
            while (*p == '*') p++;
            if (fn_leading_period(s, start, flags)) return G_FNM_NOMATCH;
            if (!*p) return !(flags & G_FNM_PATHNAME) || (flags & G_FNM_LEADING_DIR) || !strchr(s, '/') ? 0 : G_FNM_NOMATCH;
            if (*p == '/' && (flags & G_FNM_PATHNAME)) {
                s = strchr(s, '/');
                if (!s) return G_FNM_NOMATCH;
                break;
            }
            for (; *s; s++) {
                if (!fn_match(p, s, s, flags & ~G_FNM_PERIOD)) return 0;
                if (*s == '/' && (flags & G_FNM_PATHNAME)) break;
            }
            return G_FNM_NOMATCH;
        case '[':
            if (!*s || (*s == '/' && (flags & G_FNM_PATHNAME)) || fn_leading_period(s, start, flags)) return G_FNM_NOMATCH;
            r = fn_bracket(p, (u8)*s, flags, &after);
            if (r == 0) return G_FNM_NOMATCH;
            if (r > 0) {
                p = after;
                s++;
                break;
            }
            if ((u8)*s != '[') return G_FNM_NOMATCH;             /* not closed: a `[` like any other */
            s++;
            break;
        case '\\':
            if (!(flags & G_FNM_NOESCAPE) && *p) c = (u8)*p++;
            /* fall through */
        default:
            if (fn_fold(c, flags) != fn_fold((u8)*s, flags)) return G_FNM_NOMATCH;
            s++;
            break;
        }
    }
}

static int g_fnmatch(const char *pattern, const char *s, int flags) { return fn_match(pattern, s, s, flags); }

const mg_sym mg_tab_str[] = {
    MG_WRAP("fnmatch", g_fnmatch),
    MG_WRAP("memcpy", g_memcpy), MG_WRAP("memmove", g_memmove), MG_WRAP("memset", g_memset), MG_WRAP("memcmp", g_memcmp),
    MG_WRAP("memchr", g_memchr), MG_WRAP("memrchr", g_memrchr), MG_WRAP("memmem", g_memmem), MG_WRAP("mempcpy", g_mempcpy),
    MG_WRAP("strlen", g_strlen), MG_WRAP("strnlen", g_strnlen), MG_WRAP("strcpy", g_strcpy), MG_WRAP("strncpy", g_strncpy),
    MG_WRAP("strcat", g_strcat), MG_WRAP("strncat", g_strncat), MG_WRAP("strcmp", g_strcmp), MG_WRAP("strncmp", g_strncmp),
    MG_WRAP("strchr", g_strchr), MG_WRAP("strrchr", g_strrchr), MG_WRAP("strstr", g_strstr), MG_WRAP("strspn", g_strspn),
    MG_WRAP("strcspn", g_strcspn), MG_WRAP("strpbrk", g_strpbrk), MG_WRAP("strcoll", g_strcmp), MG_WRAP("strxfrm", g_strxfrm),
    MG_WRAP("strcasecmp", g_strcasecmp), MG_WRAP("strncasecmp", g_strncasecmp), MG_WRAP("strcasestr", g_strcasestr),
    MG_WRAP("strlcpy", mg_strlcpy), MG_WRAP("strlcat", g_strlcat), MG_WRAP("stpcpy", g_stpcpy), MG_WRAP("stpncpy", g_stpncpy),
    MG_WRAP("strdup", mg_g_strdup), MG_WRAP("strndup", g_strndup), MG_WRAP("strtok", g_strtok), MG_WRAP("strtok_r", g_strtok_r),
    MG_WRAP("strsep", g_strsep), MG_WRAP("strchrnul", g_strchrnul), MG_WRAP("bcopy", g_bcopy), MG_WRAP("bzero", g_bzero),
    MG_WRAP("bcmp", g_bcmp), MG_WRAP("index", g_index), MG_WRAP("rindex", g_rindex), MG_WRAP("ffs", g_ffs),
    MG_WRAP("__memcpy_chk", g_memcpy_chk), MG_WRAP("__memmove_chk", g_memmove_chk), MG_WRAP("__memset_chk", g_memset_chk),
    MG_WRAP("__strcpy_chk", g_strcpy_chk), MG_WRAP("__strncpy_chk", g_strncpy_chk), MG_WRAP("__strncpy_chk2", g_strncpy_chk2),
    /* (What a checked one has more, the sizes of what it writes and reads, is left unread.) */
    MG_WRAP("__stpncpy_chk", g_stpncpy), MG_WRAP("__stpncpy_chk2", g_stpncpy), MG_WRAP("__mempcpy_chk", g_mempcpy),
    MG_WRAP("__strcat_chk", g_strcat_chk), MG_WRAP("__strncat_chk", g_strncat_chk), MG_WRAP("__strlen_chk", g_strlen_chk),
    MG_WRAP("__strchr_chk", g_strchr_chk), MG_WRAP("__strrchr_chk", g_strrchr_chk), MG_WRAP("__strlcpy_chk", g_strlcpy_chk),
    MG_WRAP("__strlcat_chk", g_strlcat_chk), MG_WRAP("__memchr_chk", g_memchr_chk), MG_WRAP("__memrchr_chk", g_memrchr_chk),
    MG_WRAP("__stpcpy_chk", g_stpcpy_chk),
    MG_WRAP("strerror", g_strerror), MG_WRAP("strerror_r", g_strerror_r), MG_WRAP("__gnu_strerror_r", g_gnu_strerror_r),
    MG_WRAP("strerror_l", g_strerror), MG_WRAP("strsignal", g_strsignal),
    MG_WRAP("strtol", g_strtol), MG_WRAP("strtoul", g_strtoul), MG_WRAP("strtoll", g_strtoll), MG_WRAP("strtoull", g_strtoull),
    MG_WRAP("strtoimax", g_strtoll), MG_WRAP("strtoumax", g_strtoull), MG_WRAP("strtoq", g_strtoll), MG_WRAP("strtouq", g_strtoull),
    MG_WRAP("strtod", g_strtod), MG_WRAP("strtold", g_strtold), MG_WRAP("strtof", g_strtof),
    MG_WRAP("strtol_l", g_strtol_l), MG_WRAP("strtoul_l", g_strtoul_l), MG_WRAP("strtoll_l", g_strtoll_l),
    MG_WRAP("strtoull_l", g_strtoull_l), MG_WRAP("strtod_l", g_strtod_l), MG_WRAP("strtold_l", g_strtold_l), MG_WRAP("strtof_l", g_strtof_l),
    MG_WRAP("atoi", g_atoi), MG_WRAP("atol", g_atol), MG_WRAP("atoll", g_atoll), MG_WRAP("atof", g_atof),
    MG_WRAP("abs", g_abs), MG_WRAP("labs", g_labs), MG_WRAP("llabs", g_llabs), MG_WRAP("imaxabs", g_llabs),
    MG_WRAP("div", g_div), MG_WRAP("ldiv", g_ldiv), MG_WRAP("lldiv", g_lldiv), MG_WRAP("imaxdiv", g_lldiv),
    MG_WRAP("isalpha", g_isalpha), MG_WRAP("isupper", g_isupper), MG_WRAP("islower", g_islower), MG_WRAP("isdigit", g_isdigit),
    MG_WRAP("isxdigit", g_isxdigit), MG_WRAP("isspace", g_isspace), MG_WRAP("ispunct", g_ispunct), MG_WRAP("isalnum", g_isalnum),
    MG_WRAP("isprint", g_isprint), MG_WRAP("isgraph", g_isgraph), MG_WRAP("iscntrl", g_iscntrl), MG_WRAP("isblank", g_isblank),
    MG_WRAP("isascii", g_isascii), MG_WRAP("toascii", g_toascii), MG_WRAP("tolower", g_tolower), MG_WRAP("toupper", g_toupper),
    MG_WRAP("_tolower", g_tolower), MG_WRAP("_toupper", g_toupper),
    MG_WRAP("isalpha_l", g_isalpha_l), MG_WRAP("isupper_l", g_isupper_l), MG_WRAP("islower_l", g_islower_l),
    MG_WRAP("isdigit_l", g_isdigit_l), MG_WRAP("isxdigit_l", g_isxdigit_l), MG_WRAP("isspace_l", g_isspace_l),
    MG_WRAP("ispunct_l", g_ispunct_l), MG_WRAP("isalnum_l", g_isalnum_l), MG_WRAP("isprint_l", g_isprint_l),
    MG_WRAP("isgraph_l", g_isgraph_l), MG_WRAP("iscntrl_l", g_iscntrl_l), MG_WRAP("isblank_l", g_isblank_l),
    MG_WRAP("tolower_l", g_tolower_l), MG_WRAP("toupper_l", g_toupper_l),
    MG_WRAP("strcoll_l", g_strcoll_l), MG_WRAP("strxfrm_l", g_strxfrm_l), MG_WRAP("strcasecmp_l", g_strcasecmp_l),
    MG_WRAP("strncasecmp_l", g_strncasecmp_l),
    MG_DATA("_ctype_", &g_ctype_ptr), MG_DATA("_tolower_tab_", &g_tolower_ptr), MG_DATA("_toupper_tab_", &g_toupper_ptr),
    MG_END
};

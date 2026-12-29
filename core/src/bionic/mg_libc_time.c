/* <time.h> and the sleeping functions. time_t is a long: 32 bits in 32-bit bionic, 64 in 64-bit (gtime). */
#include "mg_bionic.h"

#include <stdio.h>

typedef struct g_tm {
    int tm_sec, tm_min, tm_hour, tm_mday, tm_mon, tm_year, tm_wday, tm_yday, tm_isdst;
    glong tm_gmtoff;
    const char *tm_zone;
} g_tm;

static const char g_utc_name[] = "GMT";

/* ------------------------------------------------------------- the clocks */

/* Exact unsigned division by 1,000,000,000 (2^9 * 5^9) without 64-bit software division on 32-bit ARM.
   Proof: floor(n / 10^9) = floor((n >> 9) / 1953125); M = ceil(2^84 / 1953125) = 0x89705f4136b4a598, and
   (M * 1953125 - 2^84) * (2^55 - 1) < 2^21 * 2^55 = 2^76 << 2^84, so exact for every u64 in [0, 2^64 - 1]. */
static u64 div_1e9(u64 n)
{
    const u64 a = n >> 9;
    const u64 a0 = (u32)a, a1 = a >> 32;
    const u64 m0 = 0x36b4a598ull, m1 = 0x89705f41ull;
    const u64 p00 = a0 * m0, p01 = a0 * m1, p10 = a1 * m0, p11 = a1 * m1;
    const u64 mid = (p00 >> 32) + (u32)p01 + (u32)p10;
    const u64 hi = p11 + (p01 >> 32) + (p10 >> 32) + (mid >> 32);
    return hi >> 20;
}

static gtime g_time(gtime *out)
{
    gtime t = (gtime)div_1e9(mg_time_realtime_ns());
    if (out) *out = t;
    return t;
}

static int g_gettimeofday(g_timeval *tv, void *tz)
{
    u64 now = mg_time_realtime_ns();
    (void)tz;
    if (tv) {
        const u64 sec = div_1e9(now);
        tv->tv_sec = (gtime)sec;
        tv->tv_usec = (glong)((u32)(now - sec * 1000000000ull) / 1000u);
    }
    return 0;
}

/*
 * ftime, bionic's (sys/timeb.h): the time in seconds and milliseconds, rounded as bionic rounds them, and the kernel's time
 * zone -- none, on Android (0 minutes west, no daylight saving). It was not there: iVMS-4500's libraries call it (report
 * #226: "guest code called ftime, which nothing provides"), and were given nothing in their struct.
 */
typedef struct {
    gtime time;
    u16 millitm;
    i16 zone;           /* (timezone, dstflag) */
    i16 dst;
} g_timeb;
static int g_ftime(g_timeb *tb)
{
    u64 now = mg_time_realtime_ns();
    gtime sec = (gtime)(now / 1000000000ull);
    u32 ms = (u32)((now % 1000000000ull / 1000 + 500) / 1000);
    if (ms == 1000) {
        sec++;
        ms = 0;
    }
    tb->time = sec;
    tb->millitm = (u16)ms;
    tb->zone = 0;
    tb->dst = 0;
    return 0;
}

/*
 * A clock of processor time, numbered as the kernel numbers them: CLOCK_PROCESS_CPUTIME_ID (2), CLOCK_THREAD_CPUTIME_ID
 * (3), and a negative one made by pthread_getcpuclockid or clock_getcpuclockid -- the thread or process id negated in the
 * high bits, the per-thread bit (4) set for a thread. Its time now in *now; false for any other number, and for a thread
 * that is not alive.
 */
static bool cpu_clock(int clock, u64 *now)
{
    if (clock == 2) {
        *now = mg_process_cpu_ns();
    } else if (clock == 3) {
        *now = mg_thread_cpu_ns(NULL);
    } else if (clock < 0 && (clock & 4)) {
        i32 tid = (i32)~((u32)clock >> 3 | 0xE0000000u);
        mg_thread *h = mg_gthread_host_of_tid(tid);
        if (!h) return false;
        *now = h == mg_thread_current() ? mg_thread_cpu_ns(NULL) : mg_thread_cpu_ns(h);
    } else if (clock < 0) {
        *now = mg_process_cpu_ns();
    } else {
        return false;
    }
    return true;
}

static int g_clock_gettime(int clock, g_timespec *ts)
{
    u64 now;
    switch (clock) {
    case 0: case 5: now = mg_time_realtime_ns(); break;           /* CLOCK_REALTIME, _COARSE */
    case 1: case 4: case 6: case 7:                               /* the monotonic kinds */
        now = mg_time_monotonic_ns();
        break;
    default:
        if (!cpu_clock(clock, &now)) {
            mg_set_errno(GE_INVAL);
            return -1;
        }
        break;
    }
    {
        const u64 sec = div_1e9(now);
        ts->tv_sec = (gtime)sec;
        ts->tv_nsec = (glong)(now - sec * 1000000000ull);
    }
    return 0;
}

/* clock_getcpuclockid: the clock of a process's processor time; this process's only (getpid() is 4242 here, or 0). */
static int g_clock_getcpuclockid(int pid, i32 *clock)
{
    if (pid != 0 && pid != 4242) return GE_SRCH;
    *clock = (i32)((~(u32)(pid ? pid : 4242)) << 3) | 2;
    return 0;
}

static int g_clock_getres(int clock, g_timespec *ts)
{
    u64 now;
    if (clock > 7 || (clock < 0 && !cpu_clock(clock, &now))) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (ts) {
        ts->tv_sec = 0;
        ts->tv_nsec = 1;
    }
    return 0;
}

static int g_nanosleep(const g_timespec *req, g_timespec *rem)
{
    if (!req || req->tv_sec < 0 || req->tv_nsec < 0 || req->tv_nsec >= 1000000000) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    mg_gsleep((u64)req->tv_sec * 1000000000ull + (u64)req->tv_nsec);
    if (rem) rem->tv_sec = rem->tv_nsec = 0;
    return 0;
}

static int g_clock_nanosleep(int clock, int flags, const g_timespec *req, g_timespec *rem)
{
    /* (No such clock, or a thread's own processor time, which bionic refuses to sleep by; and no such time.) */
    if (clock == 3 || clock > 11 || !req || req->tv_sec < 0 || req->tv_nsec < 0 || req->tv_nsec >= 1000000000) return GE_INVAL;
    if (flags & 1) {                               /* TIMER_ABSTIME */
        u64 now = clock == 0 ? mg_time_realtime_ns() : mg_time_monotonic_ns();
        u64 at = (u64)(gulong)req->tv_sec * 1000000000ull + (u64)(gulong)req->tv_nsec;
        if (at > now) mg_gsleep(at - now);
        return 0;
    }
    return g_nanosleep(req, rem) == 0 ? 0 : GE_INVAL;
}

static int g_usleep(unsigned usec) { mg_gsleep((u64)usec * 1000ull); return 0; }
static unsigned g_sleep(unsigned sec) { mg_gsleep((u64)sec * 1000000000ull); return 0; }

static u64 g_process_start;
static long g_clock(void)
{
    /* CLOCKS_PER_SEC is 1000000. Wall time since start stands in for CPU time. */
    if (!g_process_start) g_process_start = mg_time_monotonic_ns();
    return (long)((mg_time_monotonic_ns() - g_process_start) / 1000ull);
}

typedef struct g_tms {
    long utime, stime, cutime, cstime;
} g_tms;

static long g_times(g_tms *t)
{
    long ticks = (long)(mg_time_monotonic_ns() / 10000000ull);   /* 100 per second */
    if (t) {
        t->utime = ticks;
        t->stime = t->cutime = t->cstime = 0;
    }
    return ticks;
}

/* -------------------------------------------------------- calendar time */

static bool leap(int y) { return (y % 4 == 0 && y % 100 != 0) || y % 400 == 0; }
static const int g_mdays[12] = { 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31 };

/* False for a time whose year a struct tm has no room for (EOVERFLOW): gmtime and localtime give nothing for it. */
static bool civil(i64 t, g_tm *tm)
{
    i64 days = t / 86400, rem = t % 86400;
    const i64 y = mg_year_of(t);
    int m;
    if (y - 1900 != (int)(y - 1900)) {
        mg_set_errno(75);
        return false;
    }
    if (rem < 0) {
        rem += 86400;
        days--;
    }
    tm->tm_hour = (int)(rem / 3600);
    tm->tm_min = (int)(rem % 3600 / 60);
    tm->tm_sec = (int)(rem % 60);
    tm->tm_wday = (int)((days % 7 + 11) % 7);       /* 1 January 1970 was a Thursday */
    days -= mg_days_to_year(y);
    tm->tm_year = (int)(y - 1900);
    tm->tm_yday = (int)days;
    for (m = 0; m < 12; m++) {
        int len = g_mdays[m] + (m == 1 && leap((int)y) ? 1 : 0);
        if (days < len) break;
        days -= len;
    }
    tm->tm_mon = m;
    tm->tm_mday = (int)days + 1;
    return true;
}

/* Seconds since the epoch of a broken-down UTC time, normalising out-of-range fields as mktime must. */
static i64 from_civil(const g_tm *tm)
{
    i64 y = (i64)tm->tm_year + 1900 + tm->tm_mon / 12, days;
    int m = tm->tm_mon % 12, i;
    if (m < 0) {
        m += 12;
        y--;
    }
    days = mg_days_to_year(y);
    for (i = 0; i < m; i++) days += g_mdays[i] + (i == 1 && leap((int)y) ? 1 : 0);
    days += (i64)tm->tm_mday - 1;
    return days * 86400 + (i64)tm->tm_hour * 3600 + (i64)tm->tm_min * 60 + tm->tm_sec;
}

static g_tm *utc_tm(i64 t, g_tm *tm)
{
    if (!civil(t, tm)) return NULL;
    tm->tm_isdst = 0;
    tm->tm_gmtoff = 0;
    tm->tm_zone = g_utc_name;
    return tm;
}

static g_tm *local_tm(i64 t, g_tm *tm, bool again)
{
    bool dst;
    const char *name;
    const i32 off = mg_tz_at(t, again, &dst, &name);
    if (!civil(t + off, tm)) return NULL;
    tm->tm_isdst = dst ? 1 : 0;
    tm->tm_gmtoff = off;
    tm->tm_zone = name;
    return tm;
}

static g_tm *g_gmtime_r(const gtime *t, g_tm *tm) { return utc_tm(*t, tm); }
static g_tm *g_localtime_r(const gtime *t, g_tm *tm) { return local_tm(*t, tm, false); }

static g_tm *g_gmtime(const gtime *t)
{
    static MG_THREAD_LOCAL g_tm tm;
    return utc_tm(*t, &tm);
}

static g_tm *g_localtime(const gtime *t)
{
    static MG_THREAD_LOCAL g_tm tm;
    return local_tm(*t, &tm, true);
}

static i64 g_timegm64(g_tm *tm)
{
    const i64 t = from_civil(tm);
    return utc_tm(t, tm) ? t : -1;
}
static gtime g_timegm(g_tm *tm) { return (gtime)g_timegm64(tm); }

/*
 * Local time to an instant (mg_tz_from_local). Seconds that are none of a minute's are put on the instant, not on the
 * clock's time, as bionic does: tm_sec += 7200 is two hours later even over a change of the clocks.
 */
static i64 local_to_utc(g_tm *tm, int word)
{
    g_tm at = *tm;
    const int more = at.tm_sec >= 0 && at.tm_sec < 60 ? 0 : at.tm_sec;
    i64 t;
    if (more) at.tm_sec = 0;
    if (!mg_tz_from_local(from_civil(&at), tm->tm_isdst > 1 ? 1 : tm->tm_isdst, tm->tm_gmtoff, word, &t)) return -1;
    t += more;
    if ((word == 4 && t != (i32)t) || !local_tm(t, tm, false)) return -1;
    return t;
}
static gtime g_mktime(g_tm *tm) { return (gtime)local_to_utc(tm, (int)sizeof(gtime)); }

/* bionic's time64.h, which 32-bit code calls for times past 2038 (Chromium's base::Time does): the same with a 64-bit time. */
static g_tm *g_gmtime64_r(const i64 *t, g_tm *tm) { return utc_tm(*t, tm); }
static g_tm *g_localtime64_r(const i64 *t, g_tm *tm) { return local_tm(*t, tm, false); }
static i64 g_mktime64(g_tm *tm) { return local_to_utc(tm, 8); }

/*
 * And the rest of time64.h, with a buffer of their own as localtime's and ctime's: GameMaker's libyoyo.so (Hotline Miami,
 * issue #99) imports localtime64 and gmtime64, which were "not provided".
 */
static g_tm *g_gmtime64(const i64 *t)
{
    static MG_THREAD_LOCAL g_tm tm;
    return g_gmtime64_r(t, &tm);
}

static g_tm *g_localtime64(const i64 *t)
{
    static MG_THREAD_LOCAL g_tm tm;
    return g_localtime64_r(t, &tm);
}

static gdouble g_difftime(gtime a, gtime b) { return mg_gdb((double)a - (double)b); }

static const char *const g_wd[] = { "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday" };
static const char *const g_mn[] = { "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December" };

/* What strftime has written: `n` of `cap` characters, or more than there is room for. */
typedef struct { char *out; size_t cap, n; } sf_out;

/* A text; upper case for '^', the case of each letter turned for '#', and lower case for 'P'. */
static void sf_text(sf_out *o, const char *s, char how)
{
    for (; *s; s++) {
        char c = *s;
        const bool up = c >= 'A' && c <= 'Z', low = c >= 'a' && c <= 'z';
        if ((low && (how == '^' || how == '#')) || (up && (how == '#' || how == 'P'))) c = (char)(c ^ 0x20);
        if (o->n < o->cap) o->out[o->n] = c;
        o->n++;
    }
}
/* A number of so many places, filled up with `fill`; '_' has them filled with spaces, '0' with zeros and '-' not at all. */
static void sf_num(sf_out *o, int v, int places, char fill, char how)
{
    char t[24];
    if (how == '_') fill = ' ';
    else if (how == '0') fill = '0';
    if (how == '-') snprintf(t, sizeof(t), "%d", v);
    else snprintf(t, sizeof(t), fill == '0' ? "%0*d" : "%*d", places, v);
    sf_text(o, t, 0);
}
/* A year's century, its two digits, or both: the parts of one before the year 0 negative together. */
static void sf_year(sf_out *o, i64 year, bool century, bool two, char how)
{
    int lead = (int)(year / 100), trail = (int)(year % 100);
    if (century) {
        if (!lead && trail < 0) sf_text(o, "-0", how);
        else sf_num(o, lead, 2, '0', how);
    }
    if (two) sf_num(o, trail < 0 ? -trail : trail, 2, '0', how);
}
/* The week of the year by ISO 8601, and the year it is of. */
static int iso_week(const g_tm *tm, i64 *year)
{
    i64 y = (i64)tm->tm_year + 1900;
    int day = tm->tm_yday, wday = (tm->tm_wday + 6) % 7, week = (day - wday + 10) / 7;
    if (week < 1) {
        y--;
        day += leap((int)y) ? 366 : 365;
        week = (day - wday + 10) / 7;
    } else if (week == 53 && day - wday + 3 >= (leap((int)y) ? 366 : 365)) {
        week = 1;
        y++;
    }
    *year = y;
    return week;
}

static void sf(sf_out *o, const char *fmt, const g_tm *tm)
{
    const char *const wday = tm->tm_wday >= 0 && tm->tm_wday < 7 ? g_wd[tm->tm_wday] : "?", *const mon = tm->tm_mon >= 0 && tm->tm_mon < 12 ? g_mn[tm->tm_mon] : "?";
    const int hour12 = tm->tm_hour % 12 ? tm->tm_hour % 12 : 12;
    const i64 year = (i64)tm->tm_year + 1900;
    char t[32];
    i64 y;
    int week;
    for (; *fmt; fmt++) {
        char how = 0;
        if (*fmt != '%') {
            t[0] = *fmt;
            t[1] = 0;
            sf_text(o, t, 0);
            continue;
        }
        while (fmt[1] && strchr("EO_-0^#", fmt[1])) {
            fmt++;
            if (*fmt != 'E' && *fmt != 'O') how = *fmt;
        }
        switch (*++fmt) {
        case 0: return;
        case 'A': sf_text(o, wday, how); break;
        case 'a': snprintf(t, sizeof(t), "%.3s", wday); sf_text(o, t, how); break;
        case 'B': sf_text(o, mon, how); break;
        case 'b': case 'h': snprintf(t, sizeof(t), "%.3s", mon); sf_text(o, t, how); break;
        case 'C': sf_year(o, year, true, false, how); break;
        case 'c': sf(o, "%a %b %e %H:%M:%S %Y", tm); break;
        case 'D': case 'x': sf(o, "%m/%d/%y", tm); break;
        case 'd': sf_num(o, tm->tm_mday, 2, '0', how); break;
        case 'e': sf_num(o, tm->tm_mday, 2, ' ', how); break;
        case 'F': sf(o, "%Y-%m-%d", tm); break;
        case 'H': sf_num(o, tm->tm_hour, 2, '0', how); break;
        case 'I': sf_num(o, hour12, 2, '0', how); break;
        case 'j': sf_num(o, tm->tm_yday + 1, 3, '0', how); break;
        case 'k': sf_num(o, tm->tm_hour, 2, ' ', how); break;
        case 'l': sf_num(o, hour12, 2, ' ', how); break;
        case 'M': sf_num(o, tm->tm_min, 2, '0', how); break;
        case 'm': sf_num(o, tm->tm_mon + 1, 2, '0', how); break;
        case 'n': sf_text(o, "\n", 0); break;
        case 'p': sf_text(o, tm->tm_hour >= 12 ? "PM" : "AM", how); break;
        case 'P': sf_text(o, tm->tm_hour >= 12 ? "PM" : "AM", 'P'); break;
        case 'R': sf(o, "%H:%M", tm); break;
        case 'r': sf(o, "%I:%M:%S %p", tm); break;
        case 'S': sf_num(o, tm->tm_sec, 2, '0', how); break;
        case 's': {
            /* (The instant these fields are as a local time, whatever offset they were made with.) */
            g_tm copy = *tm;
            snprintf(t, sizeof(t), "%lld", (long long)g_mktime(&copy));
            sf_text(o, t, how);
            break;
        }
        case 'T': case 'X': sf(o, "%H:%M:%S", tm); break;
        case 't': sf_text(o, "\t", 0); break;
        case 'U': sf_num(o, (tm->tm_yday + 7 - tm->tm_wday) / 7, 2, '0', how); break;
        case 'u': sf_num(o, tm->tm_wday ? tm->tm_wday : 7, 1, '0', '-'); break;
        case 'V': sf_num(o, iso_week(tm, &y), 2, '0', how); break;
        case 'v': sf(o, "%e-%b-%Y", tm); break;
        case 'W': week = (tm->tm_yday + 7 - (tm->tm_wday ? tm->tm_wday - 1 : 6)) / 7; sf_num(o, week, 2, '0', how); break;
        case 'w': sf_num(o, tm->tm_wday, 1, '0', '-'); break;
        case 'G': iso_week(tm, &y); sf_year(o, y, true, true, how); break;
        case 'g': iso_week(tm, &y); sf_year(o, y, false, true, how); break;
        case 'Y': sf_year(o, year, true, true, how); break;
        case 'y': sf_year(o, year, false, true, how); break;
        case 'Z': sf_text(o, tm->tm_zone ? tm->tm_zone : "", how); break;
        case 'z': {
            int off = (int)(tm->tm_gmtoff / 60);
            if (tm->tm_isdst < 0) break;
            sf_text(o, off < 0 ? "-" : "+", how);
            if (off < 0) off = -off;
            sf_num(o, off / 60 * 100 + off % 60, 4, '0', how);
            break;
        }
        case '+': sf(o, "%a %b %e %H:%M:%S %Z %Y", tm); break;
        default:
            /* ('%' among them; what is no conversion is its letter.) */
            t[0] = *fmt;
            t[1] = 0;
            sf_text(o, t, 0);
            break;
        }
    }
}

/*
 * strftime, as Android's (tzcode's): GNU's flags among its conversions. It lacked nine of them -- %k %l %P %U %W %V %G %g %v,
 * and %+ --, which came out as they stood in the format, and "%-d" had its zero.
 */
static size_t g_strftime(char *out, size_t cap, const char *fmt, const g_tm *tm)
{
    sf_out o = { out, cap, 0 };
    sf(&o, fmt, tm);
    if (o.n >= cap) return 0;
    out[o.n] = 0;
    return o.n;
}

static size_t g_strftime_l(char *out, size_t cap, const char *fmt, const g_tm *tm, void *loc) { (void)loc; return g_strftime(out, cap, fmt, tm); }

/* ------------------------------------------------------------- strptime */

/* What strptime has read of a date, for what follows from it once the whole text is read: the year of a century and of
   two digits, the hour of a twelve-hour clock, the day of the week and of the year of a whole date. */
typedef struct sp_seen {
    bool year, mon, mday, yday, century, two, hour12;
    int cent, yy, half;         /* half: 1 AM, 2 PM */
} sp_seen;

static bool sp_space(char c) { return c == ' ' || (c >= 9 && c <= 13); }
static char sp_lower(char c) { return c >= 'A' && c <= 'Z' ? (char)(c + 32) : c; }
static bool sp_letter(char c) { return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'); }

/* A number within its limits, of no more digits than the upper limit has; spaces before it are passed over. */
static bool sp_num(const char **s, int *out, int lo, int hi)
{
    const char *p = *s;
    int v = 0, room = hi;
    while (sp_space(*p)) p++;
    if (*p < '0' || *p > '9') return false;
    do {
        v = v * 10 + (*p++ - '0');
        room /= 10;
    } while (v * 10 <= hi && room && *p >= '0' && *p <= '9');
    if (v < lo || v > hi) return false;
    *s = p;
    *out = v;
    return true;
}

/* One of n names, whole or its first three letters, in either case: which one, or -1. */
static int sp_name(const char **s, const char *const *names, int n)
{
    int i;
    for (i = 0; i < n; i++) {
        size_t len = strlen(names[i]), k = 0;
        while (k < len && sp_lower((*s)[k]) == sp_lower(names[i][k])) k++;
        if (k == len || k >= 3) {
            *s += k == len ? len : 3;
            return i;
        }
    }
    return -1;
}

static const char *sp_parse(const char *s, const char *fmt, g_tm *tm, sp_seen *seen)
{
    for (; *fmt; fmt++) {
        int v;
        if (sp_space(*fmt)) {
            while (sp_space(*s)) s++;
            continue;
        }
        if (*fmt != '%') {
            if (*s++ != *fmt) return NULL;
            continue;
        }
        fmt++;
        if (*fmt == 'E' || *fmt == 'O') fmt++;
        switch (*fmt) {
        case '%':
            if (*s++ != '%') return NULL;
            break;
        case 'a': case 'A':
            if ((v = sp_name(&s, g_wd, 7)) < 0) return NULL;
            tm->tm_wday = v;
            break;
        case 'b': case 'B': case 'h':
            if ((v = sp_name(&s, g_mn, 12)) < 0) return NULL;
            tm->tm_mon = v;
            seen->mon = true;
            break;
        case 'c':
            if (!(s = sp_parse(s, "%a %b %e %H:%M:%S %Y", tm, seen))) return NULL;
            break;
        case 'C':
            if (!sp_num(&s, &seen->cent, 0, 99)) return NULL;
            seen->century = true;
            break;
        case 'd': case 'e':
            if (!sp_num(&s, &tm->tm_mday, 1, 31)) return NULL;
            seen->mday = true;
            break;
        case 'D': case 'x':
            if (!(s = sp_parse(s, "%m/%d/%y", tm, seen))) return NULL;
            break;
        case 'F':
            if (!(s = sp_parse(s, "%Y-%m-%d", tm, seen))) return NULL;
            break;
        case 'H': case 'k':
            if (!sp_num(&s, &tm->tm_hour, 0, 23)) return NULL;
            seen->hour12 = false;
            break;
        case 'I': case 'l':
            if (!sp_num(&s, &v, 1, 12)) return NULL;
            tm->tm_hour = v % 12;
            seen->hour12 = true;
            break;
        case 'j':
            if (!sp_num(&s, &v, 1, 366)) return NULL;
            tm->tm_yday = v - 1;
            seen->yday = true;
            break;
        case 'm':
            if (!sp_num(&s, &v, 1, 12)) return NULL;
            tm->tm_mon = v - 1;
            seen->mon = true;
            break;
        case 'M':
            if (!sp_num(&s, &tm->tm_min, 0, 59)) return NULL;
            break;
        case 'n': case 't':
            while (sp_space(*s)) s++;
            break;
        case 'p':
            while (sp_space(*s)) s++;
            if (sp_lower(s[0]) == 'a' && sp_lower(s[1]) == 'm') seen->half = 1;
            else if (sp_lower(s[0]) == 'p' && sp_lower(s[1]) == 'm') seen->half = 2;
            else return NULL;
            s += 2;
            break;
        case 'r':
            if (!(s = sp_parse(s, "%I:%M:%S %p", tm, seen))) return NULL;
            break;
        case 'R':
            if (!(s = sp_parse(s, "%H:%M", tm, seen))) return NULL;
            break;
        case 'S':
            if (!sp_num(&s, &tm->tm_sec, 0, 61)) return NULL;
            break;
        case 's': {
            /* Seconds since the epoch: the local time of that moment, whole. */
            i64 t = 0;
            gtime moment;
            bool neg = false;
            while (sp_space(*s)) s++;
            if (*s == '-') {
                neg = true;
                s++;
            }
            if (*s < '0' || *s > '9') return NULL;
            while (*s >= '0' && *s <= '9') t = t * 10 + (*s++ - '0');
            moment = (gtime)(neg ? -t : t);
            local_tm(moment, tm, false);
            memset(seen, 0, sizeof(*seen));
            break;
        }
        case 'T': case 'X':
            if (!(s = sp_parse(s, "%H:%M:%S", tm, seen))) return NULL;
            break;
        case 'U': case 'W':
            /* (The week of the year: read, and nothing is worked out from it, as bionic's.) */
            if (!sp_num(&s, &v, 0, 53)) return NULL;
            break;
        case 'u':
            if (!sp_num(&s, &v, 1, 7)) return NULL;
            tm->tm_wday = v % 7;
            break;
        case 'w':
            if (!sp_num(&s, &tm->tm_wday, 0, 6)) return NULL;
            break;
        case 'Y':
            if (!sp_num(&s, &v, 0, 9999)) return NULL;
            tm->tm_year = v - 1900;
            seen->year = true;
            seen->two = seen->century = false;
            break;
        case 'y':
            if (!sp_num(&s, &seen->yy, 0, 99)) return NULL;
            seen->two = true;
            break;
        case 'Z': {
            /* A zone's name: GMT and UTC are no offset; any other is read and says nothing here. */
            size_t k = 0;
            while (sp_letter(s[k])) k++;
            if (!k) return NULL;
            if ((k == 3 && (!strncmp(s, "GMT", 3) || !strncmp(s, "UTC", 3))) || (k == 2 && !strncmp(s, "UT", 2)) || (k == 1 && *s == 'Z')) {
                tm->tm_isdst = 0;
                tm->tm_gmtoff = 0;
                tm->tm_zone = g_utc_name;
            }
            s += k;
            break;
        }
        case 'z': {
            /* Z, or +hh, +hhmm, +hh:mm and their negatives. */
            int sign, digits = 0, hh = 0, mm = 0;
            while (sp_space(*s)) s++;
            if (*s == 'Z') {
                s++;
                tm->tm_isdst = 0;
                tm->tm_gmtoff = 0;
                tm->tm_zone = g_utc_name;
                break;
            }
            if (*s != '+' && *s != '-') return NULL;
            sign = *s++ == '-' ? -1 : 1;
            while (digits < 4) {
                if (*s >= '0' && *s <= '9') {
                    if (digits < 2) hh = hh * 10 + (*s - '0');
                    else mm = mm * 10 + (*s - '0');
                    s++;
                    digits++;
                } else if (digits == 2 && *s == ':' && s[1] >= '0' && s[1] <= '9') {
                    s++;
                } else {
                    break;
                }
            }
            if ((digits != 2 && digits != 4) || mm >= 60) return NULL;
            tm->tm_isdst = 0;
            tm->tm_gmtoff = (glong)(sign * (hh * 3600 + mm * 60));
            break;
        }
        default:
            /* (The format's end after a '%' among them.) */
            return NULL;
        }
    }
    return s;
}

/*
 * strptime: a text read into a broken-down time by a format, the C locale's names in either case; where the text stops
 * matching, NULL, and otherwise the text's first character not read. Fields the format does not name stay as they were.
 * Google Drive's libcello_native.so reads the Date header of each answer with it ("Failed to parse Date header" where
 * the name was missing).
 */
static char *g_strptime(const char *s, const char *fmt, g_tm *tm)
{
    sp_seen seen;
    const char *end;
    memset(&seen, 0, sizeof(seen));
    end = sp_parse(s, fmt, tm, &seen);
    if (!end) return NULL;
    if (seen.two) {
        /* Two digits of a year: of the century read with them, or 1969-1999 for 69-99 and 2000-2068 for 00-68. */
        tm->tm_year = seen.century ? seen.cent * 100 + seen.yy - 1900 : seen.yy < 69 ? seen.yy + 100 : seen.yy;
        seen.year = true;
    } else if (seen.century) {
        tm->tm_year = seen.cent * 100 - 1900;
        seen.year = true;
    }
    if (seen.hour12 && seen.half == 2) tm->tm_hour += 12;
    if (seen.year && seen.yday && !(seen.mon && seen.mday)) {
        /* The month and its day follow from the year's day. */
        int y = tm->tm_year + 1900, m, d = tm->tm_yday;
        for (m = 0; m < 12; m++) {
            int len = g_mdays[m] + (m == 1 && leap(y) ? 1 : 0);
            if (d < len) break;
            d -= len;
        }
        if (m < 12) {
            tm->tm_mon = m;
            tm->tm_mday = d + 1;
            seen.mon = seen.mday = true;
        }
    }
    if (seen.year && seen.mon && seen.mday) {
        /* And the day of the week and of the year from a whole date. */
        g_tm day = *tm;
        day.tm_hour = day.tm_min = day.tm_sec = 0;
        civil(from_civil(&day), &day);
        tm->tm_wday = day.tm_wday;
        tm->tm_yday = day.tm_yday;
    }
    return (char *)end;
}
static char *g_strptime_l(const char *s, const char *fmt, g_tm *tm, void *loc) { (void)loc; return g_strptime(s, fmt, tm); }

static char *g_asctime_r(const g_tm *tm, char *buf)
{
    snprintf(buf, 26, "%.3s %.3s %2d %02d:%02d:%02d %d\n", g_wd[(unsigned)tm->tm_wday % 7], g_mn[(unsigned)tm->tm_mon % 12], tm->tm_mday,
             tm->tm_hour, tm->tm_min, tm->tm_sec, tm->tm_year + 1900);
    return buf;
}
static char *g_asctime(const g_tm *tm)
{
    static MG_THREAD_LOCAL char buf[32];
    return g_asctime_r(tm, buf);
}
static char *g_ctime_r(const gtime *t, char *buf)
{
    g_tm tm;
    return local_tm(*t, &tm, false) ? g_asctime_r(&tm, buf) : NULL;
}
static char *g_ctime(const gtime *t)
{
    static MG_THREAD_LOCAL char buf[32];
    g_tm tm;
    return local_tm(*t, &tm, true) ? g_asctime_r(&tm, buf) : NULL;
}
static char *g_ctime64_r(const i64 *t, char *buf)
{
    g_tm tm;
    return local_tm(*t, &tm, false) ? g_asctime_r(&tm, buf) : NULL;
}
static char *g_ctime64(const i64 *t)
{
    static MG_THREAD_LOCAL char buf[32];
    return g_ctime64_r(t, buf);
}

static int g_settimeofday(const void *tv, const void *tz)
{
    (void)tv; (void)tz;
    mg_set_errno(GE_PERM);
    return -1;
}

void mg_time_init(void)
{
    g_process_start = mg_time_monotonic_ns();
}

u64 mg_time_process_start_ns(void) { return g_process_start; }

const mg_sym mg_tab_time[] = {
    MG_WRAP("time", g_time), MG_WRAP("gettimeofday", g_gettimeofday), MG_WRAP("ftime", g_ftime), MG_WRAP("clock_gettime", g_clock_gettime), MG_WRAP("clock_getcpuclockid", g_clock_getcpuclockid),
    MG_WRAP("clock_getres", g_clock_getres), MG_WRAP("nanosleep", g_nanosleep), MG_WRAP("clock_nanosleep", g_clock_nanosleep),
    MG_WRAP("usleep", g_usleep), MG_WRAP("sleep", g_sleep), MG_WRAP("clock", g_clock), MG_WRAP("times", g_times),
    MG_WRAP("gmtime", g_gmtime), MG_WRAP("gmtime_r", g_gmtime_r), MG_WRAP("localtime", g_localtime), MG_WRAP("localtime_r", g_localtime_r),
    MG_WRAP("mktime", g_mktime), MG_WRAP("timegm", g_timegm), MG_WRAP("timelocal", g_mktime), MG_WRAP("difftime", g_difftime),
    MG_WRAP("gmtime64_r", g_gmtime64_r), MG_WRAP("localtime64_r", g_localtime64_r), MG_WRAP("timegm64", g_timegm64), MG_WRAP("mktime64", g_mktime64),
    MG_WRAP("gmtime64", g_gmtime64), MG_WRAP("localtime64", g_localtime64), MG_WRAP("timelocal64", g_mktime64),
    MG_WRAP("asctime64", g_asctime), MG_WRAP("asctime64_r", g_asctime_r), MG_WRAP("ctime64", g_ctime64), MG_WRAP("ctime64_r", g_ctime64_r),
    MG_WRAP("strftime", g_strftime), MG_WRAP("strftime_l", g_strftime_l), MG_WRAP("strptime", g_strptime), MG_WRAP("strptime_l", g_strptime_l),
    MG_WRAP("asctime", g_asctime), MG_WRAP("asctime_r", g_asctime_r),
    MG_WRAP("ctime", g_ctime), MG_WRAP("ctime_r", g_ctime_r), MG_WRAP("tzset", mg_tz_set), MG_WRAP("settimeofday", g_settimeofday),
    MG_DATA("timezone", &mg_tz_timezone), MG_DATA("daylight", &mg_tz_daylight), MG_DATA("tzname", mg_tz_names),
    MG_END
};

/*
 * The local time of <time.h>, as bionic has it (its tzcode): the zone is the one the app named in TZ -- a name of tzdata's
 * ("Europe/Moscow") or a rule of its own ("EST5EDT,M3.2.0,M11.1.0") --, else the phone's (persist.sys.timezone), and its
 * offsets are those of Android's tzdata, which Java's time zones are read from too (core/timezones).
 *
 * It was the host's zone alone, by the offset Windows has for an instant, and TZ was not looked at: setenv("TZ", "UTC"),
 * tzset() and mktime(), by which C code turns a UTC time into seconds where there is no timegm, was off by the phone's
 * offset. The host's is still what counts where there is no tzdata (an app without Java) or the phone's zone is none of its.
 */
#include "mg_bionic.h"

#include <stdio.h>
#include <stdlib.h>

#define TZDATA "/system/usr/share/zoneinfo/tzdata"
#define MAX_TYPES 256

/* A day of a rule: Jn (1-365, 29 February not counted), n (0-365), Mm.w.d; and the time of that day it is at. */
typedef struct { char kind; int day, week, mon; i32 time; } rule_day;
typedef struct { i32 off; bool dst; const char *name; } zone_type;

typedef struct {
    bool is, host;              /* there is one; by the host's offsets */
    char of[256];               /* what it was made of: TZ's text, or the phone's zone's name */
    bool env;                   /* (which of the two) */
    int n, types, first;        /* transitions, types, and the type before the first of them */
    i64 *at;
    u8 *type;
    zone_type kind[MAX_TYPES + 2];
    /* The rule for what comes after the last transition: its standard and daylight time (kind's numbers; dst -1: none). */
    bool ruled;
    int std, dst;
    rule_day from, to;
} zone;

static mg_lock g_lock = MG_LOCK_INIT;
static zone g_zone;
static char g_host_name[16];
/* The phone's own clock is not at what its zone says: to be told once the lock is let go, in minutes. */
static struct { bool to_say; int host, data; } g_apart;

glong mg_tz_timezone;
int mg_tz_daylight;
char *mg_tz_names[2] = { (char *)"", (char *)"" };

/* Names of zones for good: tm_zone and tzname point at them after the zone has changed, too. */
static const char *kept_name(const char *s, size_t n)
{
    static struct { char *name[512]; int n; } k;
    int i;
    char *made;
    for (i = 0; i < k.n; i++)
        if (strlen(k.name[i]) == n && !memcmp(k.name[i], s, n)) return k.name[i];
    if (k.n == (int)MG_COUNT(k.name)) return "";
    made = (char *)mg_alloc(n + 1);
    memcpy(made, s, n);
    made[n] = 0;
    return k.name[k.n++] = made;
}

/* ------------------------------------------------------- a rule in TZ's form */

static bool num(const char **s, int *out, int lo, int hi)
{
    int v = 0;
    const char *p = *s;
    if (*p < '0' || *p > '9') return false;
    while (*p >= '0' && *p <= '9') {
        v = v * 10 + (*p++ - '0');
        if (v > hi) return false;
    }
    if (v < lo) return false;
    *s = p;
    *out = v;
    return true;
}

/* [+-]hh[:mm[:ss]] in seconds. (Hours to 167: a rule's time may be days off.) */
static bool hms(const char **s, i32 *out)
{
    int h, m = 0, sec = 0;
    bool neg = false;
    if (**s == '-' || **s == '+') neg = *(*s)++ == '-';
    if (!num(s, &h, 0, 24 * 7 - 1)) return false;
    if (**s == ':') {
        (*s)++;
        if (!num(s, &m, 0, 59)) return false;
        if (**s == ':') {
            (*s)++;
            if (!num(s, &sec, 0, 60)) return false;
        }
    }
    *out = (h * 3600 + m * 60 + sec) * (neg ? -1 : 1);
    return true;
}

static bool zone_name(const char **s, const char **name)
{
    const char *p = *s, *start;
    if (*p == '<') {
        for (start = ++p; *p && *p != '>'; p++) {}
        if (*p != '>') return false;
        *name = kept_name(start, (size_t)(p - start));
        *s = p + 1;
        return true;
    }
    for (start = p; *p && !(*p >= '0' && *p <= '9') && *p != ',' && *p != '-' && *p != '+'; p++) {}
    if (p == start) return false;
    *name = kept_name(start, (size_t)(p - start));
    *s = p;
    return true;
}

static bool day_of(const char **s, rule_day *r)
{
    if (**s == 'J') {
        (*s)++;
        r->kind = 'J';
        if (!num(s, &r->day, 1, 365)) return false;
    } else if (**s == 'M') {
        (*s)++;
        r->kind = 'M';
        if (!num(s, &r->mon, 1, 12) || *(*s)++ != '.' || !num(s, &r->week, 1, 5) || *(*s)++ != '.' || !num(s, &r->day, 0, 6)) return false;
    } else {
        r->kind = 'n';
        if (!num(s, &r->day, 0, 365)) return false;
    }
    r->time = 7200;
    if (**s == '/') {
        (*s)++;
        return hms(s, &r->time);
    }
    return true;
}

static int kind_of(zone *z, i32 off, bool dst, const char *name)
{
    int i;
    for (i = 0; i < z->types; i++)
        if (z->kind[i].off == off && z->kind[i].dst == dst && !strcmp(z->kind[i].name, name)) return i;
    if (z->types == (int)MG_COUNT(z->kind)) return 0;
    z->kind[i].off = off;
    z->kind[i].dst = dst;
    z->kind[i].name = name;
    return z->types++;
}

/* The whole of a TZ rule into a zone (its types added to those there are); false where the text is none. */
static bool rule_parse(zone *z, const char *s)
{
    const char *std, *dst;
    i32 off, doff;
    if (!zone_name(&s, &std) || !hms(&s, &off)) return false;
    off = -off;
    z->ruled = true;
    z->dst = -1;
    z->std = kind_of(z, off, false, std);
    if (!*s) return true;
    if (!zone_name(&s, &dst)) return false;
    doff = off + 3600;
    if (*s && *s != ',' && *s != ';') {
        if (!hms(&s, &doff)) return false;
        doff = -doff;
    }
    if (!*s) s = ",M3.2.0,M11.1.0";
    if (*s++ != ',' || !day_of(&s, &z->from) || *s++ != ',' || !day_of(&s, &z->to) || *s) return false;
    z->dst = kind_of(z, doff, true, dst);
    return true;
}

static bool leap(i64 y) { return (y % 4 == 0 && y % 100 != 0) || y % 400 == 0; }
i64 mg_days_to_year(i64 y)
{
    const i64 p = y - 1;
    i64 q4 = p / 4, q100 = p / 100, q400 = p / 400;
    if (p < 0) {
        if (p % 4) q4--;
        if (p % 100) q100--;
        if (p % 400) q400--;
    }
    return 365 * (y - 1970) + (q4 - 492) - (q100 - 19) + (q400 - 4);
}

static i64 rule_at(const rule_day *r, i64 y)
{
    static const short before[12] = { 0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334 };
    static const char len[12] = { 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31 };
    i64 day = mg_days_to_year(y);
    if (r->kind == 'J') day += r->day - 1 + (leap(y) && r->day >= 60 ? 1 : 0);
    else if (r->kind == 'n') day += r->day;
    else {
        const int m = r->mon - 1, room = len[m] + (m == 1 && leap(y) ? 1 : 0);
        i64 first = day + before[m] + (m > 1 && leap(y) ? 1 : 0);
        int wday = (int)(((first % 7) + 11) % 7), d = r->day - wday;
        if (d < 0) d += 7;
        d += (r->week - 1) * 7;
        while (d >= room) d -= 7;
        day = first + d;
    }
    return day * 86400 + r->time;
}

i64 mg_year_of(i64 t)
{
    i64 days = t / 86400, y, age;
    if (t % 86400 < 0) days--;
    /* (The calendar's 400 years over and over; within them a year is of 365 days and some.) */
    age = days / 146097 - (days % 146097 < 0 ? 1 : 0);
    y = 1970 + age * 400 + (days - age * 146097) / 366;
    while (mg_days_to_year(y + 1) <= days) y++;
    return y;
}

static int rule_type(const zone *z, i64 t)
{
    i64 y, from, to;
    if (z->dst < 0) return z->std;
    y = mg_year_of(t + z->kind[z->std].off);
    from = rule_at(&z->from, y) - z->kind[z->std].off;
    to = rule_at(&z->to, y) - z->kind[z->dst].off;
    return (from < to ? t >= from && t < to : t >= from || t < to) ? z->dst : z->std;
}

/* ------------------------------------------------------------- tzdata's zones */

static u32 be32(const u8 *p) { return (u32)p[0] << 24 | (u32)p[1] << 16 | (u32)p[2] << 8 | p[3]; }
static i64 be64(const u8 *p) { return (i64)((u64)be32(p) << 32 | be32(p + 4)); }

/* One of the two blocks of a zone's file, with times of `word` bytes; where it ends, or NULL. */
static const u8 *block(zone *z, const u8 *p, const u8 *end, int word)
{
    u32 utc, std, leaps, n, types, chars, i;
    const u8 *times, *which, *kinds, *names;
    if (end - p < 44 || memcmp(p, "TZif", 4)) return NULL;
    utc = be32(p + 20);
    std = be32(p + 24);
    leaps = be32(p + 28);
    n = be32(p + 32);
    types = be32(p + 36);
    chars = be32(p + 40);
    p += 44;
    if (utc > MAX_TYPES || std > MAX_TYPES || leaps > 1000 || n > 5000 || !types || types > MAX_TYPES || chars > 1000 ||
        (u32)(end - p) < n * (u32)(word + 1) + types * 6 + chars + leaps * (u32)(word + 4) + std + utc) return NULL;
    times = p;
    which = times + n * (u32)word;
    kinds = which + n;
    names = kinds + types * 6;
    z->n = 0;
    z->types = (int)types;
    for (i = 0; i < types; i++) {
        const u32 at = kinds[i * 6 + 5];
        const char *name = (const char *)names + (at < chars ? at : 0);
        size_t len = 0;
        while (at + len < chars && name[len]) len++;
        z->kind[i].off = (i32)be32(kinds + i * 6);
        z->kind[i].dst = kinds[i * 6 + 4] != 0;
        z->kind[i].name = kept_name(name, len);
    }
    free(z->at);
    free(z->type);
    z->at = (i64 *)mg_alloc((n + 1) * sizeof(i64));
    z->type = (u8 *)mg_alloc(n + 1);
    for (i = 0; i < n; i++) {
        if (which[i] >= types) return NULL;
        z->at[i] = word == 8 ? be64(times + i * 8) : (i32)be32(times + i * 4);
        z->type[i] = which[i];
    }
    z->n = (int)n;
    return names + chars + leaps * (u32)(word + 4) + std + utc;
}

/* What tzcode takes for times before the first transition: the first type where none leads to it, else the first that is no daylight time. */
static int early_type(const zone *z)
{
    int i;
    for (i = 0; i < z->n && z->type[i]; i++) {}
    if (i == z->n) return 0;
    if (z->n && z->kind[z->type[0]].dst)
        for (i = z->type[0] - 1; i >= 0; i--)
            if (!z->kind[i].dst) return i;
    for (i = 0; i < z->types; i++)
        if (!z->kind[i].dst) return i;
    return 0;
}

static bool read_at(mg_file *f, u64 at, void *out, size_t n)
{
    return mg_file_pread(f, out, n, at, NULL) == (i64)n;
}

/* A zone by its name out of Android's tzdata: 1, 0 where the file has none of that name, -1 where there is no file. */
static int data_zone(zone *z, const char *name)
{
    char *host = mg_fs_host_path(TZDATA);
    mg_file *f = host ? mg_file_open(host, MG_O_READ, NULL) : NULL;
    u8 head[24], *index = NULL, *data = NULL;
    u32 from, to, i;
    int got = -1;
    free(host);
    if (!f) return -1;
    if (read_at(f, 0, head, sizeof(head)) && !memcmp(head, "tzdata", 6) && (from = be32(head + 12)) < (to = be32(head + 16)) && to - from < 1u << 20) {
        index = (u8 *)mg_alloc(to - from);
        got = 0;
        for (i = read_at(f, from, index, to - from) ? 0 : to; i + 52 <= to - from; i += 52) {
            const u32 at = be32(index + i + 40), n = be32(index + i + 44);
            const u8 *end;
            if (strnlen((const char *)index + i, 40) != strlen(name) || memcmp(index + i, name, strlen(name)) || n < 44 || n > 1u << 16) continue;
            data = (u8 *)mg_alloc(n + 1);
            if (!read_at(f, (u64)to + at, data, n)) break;
            data[n] = 0;
            end = block(z, data, data + n, 4);
            if (end && data[4] >= '2') {
                end = block(z, end, data + n, 8);
                if (end && *end == '\n') {
                    char *rule = (char *)end + 1, *nl = strchr(rule, '\n');
                    if (nl) *nl = 0;
                    if (*rule && !rule_parse(z, rule)) z->ruled = false;
                }
            }
            got = end != NULL;
            break;
        }
    }
    free(index);
    free(data);
    mg_file_close(f);
    if (got > 0) z->first = early_type(z);
    return got;
}

/* ------------------------------------------------------------------ the zone */

static int type_at(const zone *z, i64 t)
{
    int lo = 0, hi = z->n;
    if (z->ruled && (!z->n || t >= z->at[z->n - 1])) return rule_type(z, t);
    if (!z->n || t < z->at[0]) return z->first;
    while (hi - lo > 1) {
        const int mid = (lo + hi) / 2;
        if (z->at[mid] <= t) lo = mid;
        else hi = mid;
    }
    return z->type[lo];
}

static zone_type kind_at(const zone *z, i64 t)
{
    zone_type k;
    if (!z->host) return z->kind[type_at(z, t)];
    k.dst = false;
    k.off = mg_time_utc_offset(t, &k.dst);
    k.name = g_host_name;
    return k;
}

/* tzname, timezone and daylight, as tzcode leaves them: of each kind of time the zone has had the last. */
static void say_names(const zone_type *k)
{
    mg_tz_names[k->dst ? 1 : 0] = (char *)(uintptr_t)k->name;
    if (!k->dst) mg_tz_timezone = (glong)-k->off;
}
static void say_zone(const zone *z)
{
    int i;
    mg_tz_names[0] = mg_tz_names[1] = (char *)"";
    mg_tz_timezone = 0;
    mg_tz_daylight = 0;
    if (z->host) {
        const zone_type k = kind_at(z, (i64)(mg_time_realtime_ns() / 1000000000ull));
        mg_tz_timezone = (glong)-(k.off - (k.dst ? 3600 : 0));
        mg_tz_daylight = k.dst;
        mg_tz_names[0] = mg_tz_names[1] = g_host_name;
        return;
    }
    for (i = 0; i < z->types; i++) say_names(&z->kind[i]);
    for (i = 0; i < z->n; i++) {
        say_names(&z->kind[z->type[i]]);
        if (z->kind[z->type[i]].dst) mg_tz_daylight = 1;
    }
    if (z->ruled) {
        if (z->dst >= 0) {
            say_names(&z->kind[z->dst]);
            mg_tz_daylight = 1;
        }
        say_names(&z->kind[z->std]);
    }
}

/* Under the lock: the zone as TZ or the phone has it now. */
static void refresh(void)
{
    static const char *(*getenv_)(const char *);
    const char *of;
    zone *z = &g_zone;
    bool env;
    int got;
    if (!getenv_) getenv_ = (const char *(*)(const char *))mg_bionic_find("getenv");
    of = getenv_ ? getenv_("TZ") : NULL;
    env = of != NULL;
    if (!env) of = mg_timezone_id();
    if (z->is && z->env == env && !strncmp(z->of, of, sizeof(z->of) - 1)) {
        /* (By the host's offsets because there was no tzdata yet: the root it is in may have come.) */
        char *host;
        if (!z->host || env || !of[0]) return;
        host = mg_fs_host_path(TZDATA);
        got = host != NULL && z->first == 0;
        free(host);
        if (!got) return;
    }
    free(z->at);
    free(z->type);
    memset(z, 0, sizeof(*z));
    z->is = true;
    z->env = env;
    mg_strlcpy(z->of, of, sizeof(z->of));
    if (*of == ':') of++;
    got = *of ? data_zone(z, of) : 0;
    if (got <= 0) {
        z->n = z->types = 0;
        if (env) {
            /* TZ's own rule (after a ':' there is a name alone); for what is none, and for "", GMT. */
            if (z->of[0] == ':' || !rule_parse(z, of)) {
                z->types = 0;
                z->ruled = false;
                rule_parse(z, "GMT0");
            }
        } else {
            i32 off = mg_time_utc_offset((i64)(mg_time_realtime_ns() / 1000000000ull), NULL);
            z->host = true;
            z->first = got == 0 ? 1 : 0;    /* (1: tzdata was looked into, and has no such zone) */
            snprintf(g_host_name, sizeof(g_host_name), "GMT%c%d", off < 0 ? '-' : '+', abs(off) / 3600);
        }
    } else if (!env) {
        const i64 now = (i64)(mg_time_realtime_ns() / 1000000000ull);
        const i32 host = mg_time_utc_offset(now, NULL), data = kind_at(z, now).off;
        g_apart.to_say = host != data;
        g_apart.host = host / 60;
        g_apart.data = data / 60;
    }
    say_zone(z);
}

static void done(void)
{
    const bool say = g_apart.to_say;
    const int host = g_apart.host, data = g_apart.data;
    g_apart.to_say = false;
    mg_lock_release(&g_lock);
    if (say)
        mg_warn("time: the phone's clock is %d minutes off UTC and the zone it names, %s, is %d: apps go by the zone", host, mg_timezone_id(), data);
}

static volatile i32 g_changed;
void mg_tz_changed(void) { mg_atomic_xchg(&g_changed, 1); }

void mg_tz_set(void)
{
    mg_lock_acquire(&g_lock);
    refresh();
    done();
}

/* The local time's offset from UTC at an instant; `again`: TZ looked at first, and tzname told, as localtime does and localtime_r does not. */
i32 mg_tz_at(i64 t, bool again, bool *dst, const char **name)
{
    zone_type k;
    mg_lock_acquire(&g_lock);
    if (again || !g_zone.is || (g_changed && mg_atomic_xchg(&g_changed, 0))) refresh();
    k = kind_at(&g_zone, t);
    if (again && !g_zone.host) say_names(&k);
    done();
    *dst = k.dst;
    *name = k.name;
    return k.off;
}

/*
 * mktime: the instant whose local time is `local` (seconds since 1970 as if that were UTC), as tzcode finds it. A search by
 * halves over all times of `word` bytes; at a clock turned back both instants are right, and which is found is what the
 * search comes upon, unless `dst` (0 or 1) or `off` (an offset such a time has) says which. False where there is no such
 * time -- the hour a clock turned forward skips, with `dst` below 0.
 */
static bool search(const zone *z, i64 local, int dst, i64 off, int word, i64 *out)
{
    i64 lo = word == 4 ? -2147483647 - 1 : -9223372036854775807ll - 1, hi = word == 4 ? 2147483647 : 9223372036854775807ll;
    const i64 least = lo, most = hi;
    /* (A year has to fit in a struct tm: beyond, tzcode takes an instant for too far off.) */
    const i64 far = 67767976233532799ll;
    for (;;) {
        i64 t = lo / 2 + hi / 2;
        zone_type k = { 0, false, "" };
        int dir;
        if (t < lo) t = lo;
        else if (t > hi) t = hi;
        if (t > far || t < -far) dir = t > 0 ? 1 : -1;
        else {
            k = kind_at(z, t);
            dir = t + k.off > local ? 1 : t + k.off < local ? -1 : 0;
        }
        if (dir) {
            if (t == lo) {
                if (t == most) return false;
                t++;
                lo++;
            } else if (t == hi) {
                if (t == least) return false;
                t--;
                hi--;
            }
            if (lo > hi) return false;
            if (dir > 0) hi = t;
            else lo = t;
            continue;
        }
        if (k.off != off && off >= -86400 && off <= 86400) {
            const i64 other = t + (k.off - off);
            const zone_type o = kind_at(z, other);
            if (o.dst == k.dst && o.off == off && other + o.off == local) {
                t = other;
                k = o;
            }
        }
        if (dst >= 0 && k.dst != (dst != 0)) {
            int i, j;
            for (i = z->types - 1; i >= 0; i--) {
                if (z->kind[i].dst != (dst != 0)) continue;
                for (j = z->types - 1; j >= 0; j--) {
                    i64 other;
                    zone_type o;
                    if (z->kind[j].dst == (dst != 0)) continue;
                    other = t + z->kind[j].off - z->kind[i].off;
                    o = kind_at(z, other);
                    if (other + o.off == local && o.dst == (dst != 0)) {
                        *out = other;
                        return true;
                    }
                }
            }
            return false;
        }
        *out = t;
        return true;
    }
}

/* The zone's kinds of time, those that came last first; how many. */
static int newest_kinds(const zone *z, u8 *kinds)
{
    bool seen[MAX_TYPES + 2];
    int i, n = 0;
    memset(seen, 0, sizeof(seen));
#define KIND(k) do { const int k_ = (k); if (k_ >= 0 && k_ < MAX_TYPES && !seen[k_]) { seen[k_] = true; kinds[n++] = (u8)k_; } } while (0)
    if (z->ruled) {
        KIND(z->std);
        KIND(z->dst);
    }
    for (i = z->n - 1; i >= 0; i--) KIND(z->type[i]);
#undef KIND
    return n;
}

bool mg_tz_from_local(i64 local, int dst, i64 off, int word, i64 *t)
{
    zone *z = &g_zone;
    bool ok;
    int i, j, n;
    mg_lock_acquire(&g_lock);
    refresh();
    if (z->host) {
        /* The offset at the moment itself, found in two steps (it differs across a change of the clocks). */
        *t = local - mg_time_utc_offset(local, NULL);
        *t = local - mg_time_utc_offset(*t, NULL);
        ok = true;
    } else {
        ok = search(z, local, dst, off, word, t);
        /*
         * A time of one kind that was reckoned with till it is one of the other: the hour the two kinds differ by is taken
         * off it, or put on.
         */
        if (!ok && dst >= 0) {
            u8 kinds[MAX_TYPES];
            n = newest_kinds(z, kinds);
            for (i = 0; !ok && i < n; i++) {
                const zone_type *same = &z->kind[kinds[i]];
                if (same->dst != (dst != 0)) continue;
                for (j = 0; !ok && j < n; j++) {
                    const zone_type *other = &z->kind[kinds[j]];
                    if (other->dst == !dst) ok = search(z, local + other->off - same->off, !dst, off, word, t);
                }
            }
        }
    }
    done();
    return ok;
}

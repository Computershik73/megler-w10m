/*
 * How much of the storage an app takes: measured by the app itself, kept for the others (mg_storage_use.h).
 */
#include "mg_storage_use.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../host/mg_host.h"
#include "../mg_core.h"
#include "mg_run.h"

/*
 * When. A measuring's first start is after the app's (FIRST_AFTER_NS): past the start itself, whose files and processor it would share. Another is worth it AGAIN_AFTER_NS after one, as the app goes to the
 * background, and then at once: Windows suspends it, and may end it.
 *
 * Where an app runs on behind others (BlackBerry 10) nothing is urgent about that, and there is a price: the phone's storage is one queue, in which a folder's listing holds up whoever asks for a file
 * meanwhile. TikTok Lite's 800 folders took 144 s of the first three minutes of its run on a Leap; and 10 s out of the middle of its start, where that was behind the lock screen, which is out of sight as well
 * (2026-12-30). So there an app is measured once it has been out of sight for LEFT_FOR_NS and its start is long past, no more than once in KEPT_FOR_NS, which its record says to the next run too; and in sight only
 * one that never was, for its size to be known at all.
 */
#define FIRST_AFTER_NS (25 * 1000000000ull)
#define AGAIN_AFTER_NS (60 * 1000000000ull)
#define LEFT_FOR_NS (30 * 1000000000ull)      /* (the app the user went to starts first) */
#define START_PAST_NS (90 * 1000000000ull)
#define KEPT_FOR_NS (3600 * 1000000000ull)
#if defined(__QNXNTO__)
#define RUNS_ON true
#else
#define RUNS_ON false
#endif
/* Deeper than any app's folders go: a folder that holds itself (a junction) ends there. */
#define DEEPEST 64

/* ---------------------------------------------------------------- the walk */

/* The translated host cannot re-enter a directory callback. Defer subdirectories
 * until enumeration has returned, keeping only their paths and destinations. */
typedef struct pending_dir {
    char *path;
    u64 *bytes;
    struct pending_dir *next;
} pending_dir;

static void defer_dir(pending_dir **head, const char *path, const char *name, u64 *bytes)
{
    pending_dir *dir = mg_alloc(sizeof(*dir));
    dir->path = mg_sprintf("%s/%s", path, name);
    dir->bytes = bytes;
    dir->next = *head;
    *head = dir;
}

typedef struct walk {
    const char *path;
    u64 bytes;
    pending_dir *dirs;
} walk;

static u64 tree_at(const char *path, int depth);

static void measure_dirs(pending_dir *dir, int depth)
{
    while (dir) {
        pending_dir *next = dir->next;
        *dir->bytes += tree_at(dir->path, depth);
        free(dir->path);
        free(dir);
        dir = next;
    }
}

static MG_HOSTCB void walk_entry(const char *name, const mg_stat *st, void *user)
{
    walk *w = (walk *)user;
    if (!strcmp(name, ".") || !strcmp(name, "..")) return;
    if (!st->is_dir) {
        w->bytes += st->size;
        return;
    }
    defer_dir(&w->dirs, w->path, name, &w->bytes);
}

static u64 tree_at(const char *path, int depth)
{
    walk w;
    if (depth > DEEPEST) return 0;
    w.path = path;
    w.bytes = 0;
    w.dirs = NULL;
    mg_path_list_stat(path, walk_entry, &w, NULL);
    measure_dirs(w.dirs, depth + 1);
    return w.bytes;
}

u64 mg_storage_tree(const char *path) { return tree_at(path, 0); }

static u64 below(const char *path, const char *name)
{
    char *p = mg_sprintf("%s/%s", path, name);
    u64 n = tree_at(p, 0);
    free(p);
    return n;
}

static u64 apk_bytes(const char *apk)
{
    mg_stat st;
    char *splits;
    u64 n = 0;
    if (!apk || !apk[0]) return 0;
    if (mg_path_stat(apk, &st, NULL) && !st.is_dir) n = st.size;
    splits = mg_sprintf("%s.splits", apk);
    n += tree_at(splits, 0);
    free(splits);
    return n;
}

static bool is_folder(const char *path)
{
    mg_stat st;
    return mg_path_stat(path, &st, NULL) && st.is_dir;
}

/* ------------------------------------------------------------ an app's parts */

/* An app's private folder (/data/data/<package>), entry by entry; and the folder beside it that is the app's alone. */
typedef struct parts {
    const char *path;
    u64 code, data, cache;
    pending_dir *dirs;
} parts;

static MG_HOSTCB void internal_entry(const char *name, const mg_stat *st, void *user)
{
    parts *p = (parts *)user;
    if (!strcmp(name, ".") || !strcmp(name, "..")) return;
    if (!st->is_dir) p->data += st->size;
    else defer_dir(&p->dirs, p->path, name, !strcmp(name, "lib") ? &p->code :
                   (!strcmp(name, "cache") || !strcmp(name, "code_cache")) ? &p->cache : &p->data);
}

static MG_HOSTCB void beside_entry(const char *name, const mg_stat *st, void *user)
{
    parts *p = (parts *)user;
    /* (`data` is internal_entry's; `sdcard` the app's part of the shared storage, here where the two folders are one; the
       files beside it Megler's own about the app, this record among them.) */
    if (!st->is_dir || !strcmp(name, ".") || !strcmp(name, "..") || !strcmp(name, "data") || !strcmp(name, "sdcard")) return;
    defer_dir(&p->dirs, p->path, name, !strcmp(name, "dalvik-cache") ? &p->code :
              (!strcmp(name, "jit-cache") || !strcmp(name, "ld-cache")) ? &p->cache : &p->data);
}

static MG_HOSTCB void count_folder(const char *name, bool is_dir, void *user)
{
    if (is_dir && name[0] != '.') ++*(int *)user;
}

static void measure_private(const char *data_dir, const char *storage_dir, const char *package, parts *out)
{
    char *internal = mg_run_internal_dir(data_dir, storage_dir, package), *beside = mg_sprintf("%s/apps/%s", data_dir, package), *apps;
    int count = 0;
    memset(out, 0, sizeof(*out));
    out->path = internal;
    mg_path_list_stat(internal, internal_entry, out, NULL);
    out->path = beside;
    mg_path_list_stat(beside, beside_entry, out, NULL);
    measure_dirs(out->dirs, 0);
    out->dirs = NULL;
    /* A package of one app: the DEX files inflated from its APK (dvm/mg_dvm_apk.c) are in the data folder's own. */
    apps = mg_sprintf("%s/apps", data_dir);
    mg_path_list(apps, count_folder, &count, NULL);
    if (count == 1 && strcmp(data_dir, storage_dir) != 0) out->code += below(data_dir, "dex");
    /* Google Play services' code compiled ahead of time is beside their data, which Google Services Framework's is beside too. */
    if (mg_run_service_package(package) && strcmp(package, "com.google.android.gsf") != 0) {
        char *compiled = mg_sprintf("%s/../dalvik-cache", internal);
        out->code += tree_at(compiled, 0);
        free(compiled);
    }
    free(apps);
    free(internal);
    free(beside);
    out->path = NULL;
}

/* Its own part of the shared storage: Android/data/<package>, Android/obb/<package>, and what an older Megler left there. */
static void measure_shared(const char *storage_dir, const char *package, u64 *data, u64 *cache)
{
    char *own = mg_run_own_storage(storage_dir, package), *held = mg_sprintf("%s/Android/data/%s/cache", own, package);
    const u64 all = tree_at(own, 0);
    *cache = tree_at(held, 0);
    *data = all > *cache ? all - *cache : 0;
    free(held);
    free(own);
}

/* --------------------------------------------------------------- the record */

static char *record_path(const char *storage_dir, const char *package) { return mg_sprintf("%s/apps/%s/storage.txt", storage_dir, package); }

typedef struct record {
    bool there;
    u64 apk, code, data, cache; /* code, data and cache: the private files alone */
    u64 volume;                 /* theirs (mg_path_volume); 0: not known */
    i64 time_ms;
    char folder[1024];
} record;

static bool line_of(const char *text, const char *key, const char **value, size_t *len)
{
    const size_t n = strlen(key);
    const char *line = text, *end;
    while (line && *line) {
        if (!strncmp(line, key, n) && line[n] == '=') {
            line += n + 1;
            end = line + strcspn(line, "\r\n");
            *value = line;
            *len = (size_t)(end - line);
            return true;
        }
        line = strchr(line, '\n');
        if (line) line++;
    }
    return false;
}

static bool number_of(const char *text, const char *key, u64 *out)
{
    const char *v;
    size_t n, i;
    u64 value = 0;
    if (!line_of(text, key, &v, &n) || !n || n > 19) return false;
    for (i = 0; i < n; i++) {
        if (v[i] < '0' || v[i] > '9') return false;
        value = value * 10 + (u64)(v[i] - '0');
    }
    *out = value;
    return true;
}

static void record_read(const char *storage_dir, const char *package, record *out)
{
    char *path = record_path(storage_dir, package), *text;
    size_t size = 0;
    u64 time = 0;
    memset(out, 0, sizeof(*out));
    text = (char *)mg_file_read_all(path, &size);
    free(path);
    if (!text) return;
    /* (A record of a Megler before this has data= and cache= alone, both with the shared part in them: not taken. The app
       writes a new one in its next run.) */
    if (number_of(text, "time", &time) && time && number_of(text, "private-code", &out->code) && number_of(text, "private-data", &out->data) &&
        number_of(text, "private-cache", &out->cache)) {
        const char *folder;
        size_t n;
        out->there = true;
        out->time_ms = (i64)time;
        number_of(text, "apk", &out->apk);
        number_of(text, "volume", &out->volume);
        if (line_of(text, "folder", &folder, &n) && n < sizeof(out->folder)) {
            memcpy(out->folder, folder, n);
            out->folder[n] = 0;
        }
    }
    free(text);
}

/* Written whole or not at all: another package may be reading it. */
static bool record_write(const char *data_dir, const char *storage_dir, const char *package, const parts *p, const mg_storage_use *use)
{
    char *path = record_path(storage_dir, package), *part = mg_sprintf("%s.part", path), *dir = mg_sprintf("%s/apps/%s", storage_dir, package);
    /* (data= and cache= with the shared part, as the record always had them.) */
    char *text = mg_sprintf("data=%llu\r\ncache=%llu\r\ncode=%llu\r\napk=%llu\r\nprivate-code=%llu\r\nprivate-data=%llu\r\nprivate-cache=%llu\r\ntime=%lld\r\nvolume=%llu\r\nfolder=%s\r\n",
                            (unsigned long long)use->data, (unsigned long long)use->cache, (unsigned long long)use->code, (unsigned long long)use->apk,
                            (unsigned long long)p->code, (unsigned long long)p->data, (unsigned long long)p->cache, (long long)use->measured_ms,
                            (unsigned long long)mg_path_volume(data_dir), data_dir);
    int err = 0;
    bool ok;
    mg_path_mkdirs(dir);
    ok = mg_file_write_all(part, text, strlen(text)) && mg_path_rename(part, path, &err);
    if (!ok) {
        mg_path_remove(part, NULL);
        mg_warn("storage: what %s takes could not be written for Android's Storage page (%s, error %d)", package, path, err);
    }
    free(text);
    free(dir);
    free(part);
    free(path);
    return ok;
}

/* ------------------------------------------------------------- the interface */

/* A name that stays in the folder of the apps. */
static bool package_ok(const char *package)
{
    const char *p;
    if (!package || !package[0] || package[0] == '.') return false;
    for (p = package; *p; p++)
        if (!((*p >= 'a' && *p <= 'z') || (*p >= 'A' && *p <= 'Z') || (*p >= '0' && *p <= '9') || *p == '.' || *p == '_')) return false;
    return true;
}

static i64 now_ms(void) { return (i64)(mg_time_realtime_ns() / 1000000ull); }

bool mg_storage_use_read(const char *data_dir, const char *storage_dir, const char *package, const char *apk, mg_storage_use *out)
{
    record r;
    char *internal;
    u64 data = 0, cache = 0;
    bool here;
    memset(out, 0, sizeof(*out));
    if (!package_ok(package)) return false;
    record_read(storage_dir, package, &r);
    out->apk = apk ? apk_bytes(apk) : 0;
    if (!out->apk) out->apk = r.apk;
    out->code = out->apk;
    measure_shared(storage_dir, package, &data, &cache);
    out->data = data;
    out->cache = cache;
    out->shared = data + cache;
    /* Its private files under this process's own data folder: but not those of a Megler that ran the app before it had a
       package of its own, whose record says another folder. */
    internal = mg_run_internal_dir(data_dir, storage_dir, package);
    here = is_folder(internal) && (!r.there || !strcmp(r.folder, data_dir) || mg_run_service_package(package));
    free(internal);
    if (here) {
        parts p;
        measure_private(data_dir, storage_dir, package, &p);
        out->private_code = p.code;
        out->private_data = p.data;
        out->private_cache = p.cache;
        out->measured_ms = now_ms();
        r.volume = mg_run_service_package(package) ? 0 : mg_path_volume(data_dir);
    } else if (r.there) {
        out->private_code = r.code;
        out->private_data = r.data;
        out->private_cache = r.cache;
        out->measured_ms = r.time_ms;
    }
    out->code += out->private_code;
    out->data += out->private_data;
    out->cache += out->private_cache;
    if (r.volume) {
        const u64 volume = mg_path_volume(storage_dir);
        out->elsewhere = volume && volume != r.volume;
    }
    return out->apk || out->data || out->cache || out->measured_ms;
}

bool mg_storage_use_measure(const char *data_dir, const char *storage_dir, const char *package, const char *apk, mg_storage_use *out)
{
    mg_storage_use use;
    parts p;
    u64 data = 0, cache = 0, t0 = mg_time_monotonic_ns();
    bool ok;
    if (!package_ok(package)) return false;
    memset(&use, 0, sizeof(use));
    measure_private(data_dir, storage_dir, package, &p);
    measure_shared(storage_dir, package, &data, &cache);
    use.apk = apk_bytes(apk);
    use.code = use.apk + p.code;
    use.data = p.data + data;
    use.cache = p.cache + cache;
    use.private_code = p.code;
    use.private_data = p.data;
    use.private_cache = p.cache;
    use.shared = data + cache;
    use.measured_ms = now_ms();
    ok = record_write(data_dir, storage_dir, package, &p, &use);
    mg_info("storage: %s takes: code %llu KB (its APK %llu), data %llu KB, cache %llu KB (measured in %llu ms%s)", package,
            (unsigned long long)(use.code >> 10), (unsigned long long)(use.apk >> 10), (unsigned long long)(use.data >> 10),
            (unsigned long long)(use.cache >> 10), (unsigned long long)((mg_time_monotonic_ns() - t0) / 1000000ull), ok ? "" : "; not written");
    if (out) *out = use;
    return ok;
}

bool mg_storage_use_settle(const char *data_dir, const char *storage_dir, const char *package, const char *apk, bool running)
{
    if (!package_ok(package)) return false;
    if (!running) mg_run_clear_data_if_asked(data_dir, storage_dir, package);
    mg_run_clear_cache_if_asked(data_dir, storage_dir, package);
    mg_storage_use_measure(data_dir, storage_dir, package, apk, NULL);
    return !mg_run_clear_data_asked(storage_dir, package) && !mg_run_clear_cache_asked(storage_dir, package);
}

/* ---------------------------------------------------------- the app that runs */

static char *g_package, *g_apk;
static mg_lock g_lock = MG_LOCK_NAMED("the storage measuring's lock");
static mg_cond g_wake;
static bool g_watching;
static u64 g_started, g_paused;           /* when the app started; since when it is out of sight, 0: it is not */
/* One measuring at a time: the thread's, and mg_storage_use_now's. */
static mg_lock g_measuring = MG_LOCK_NAMED("the storage measuring");

void mg_storage_use_now(void)
{
    if (!g_package) return;
    mg_lock_acquire(&g_measuring);
    mg_storage_use_measure(megler_data_dir(), megler_storage_dir(), g_package, g_apk, NULL);
    mg_lock_release(&g_measuring);
}

u64 mg_storage_use_due(bool runs_on, u64 now, u64 started, u64 paused, u64 measured)
{
    u64 at = started + (runs_on ? START_PAST_NS : FIRST_AFTER_NS);
    if (measured && (!paused || now - measured < (runs_on ? KEPT_FOR_NS : AGAIN_AFTER_NS))) return MG_STORAGE_USE_NOT_YET;
    if (paused && !runs_on) return 0;
    if (paused && paused + LEFT_FOR_NS > at) at = paused + LEFT_FOR_NS;
    return now >= at ? 0 : at - now;
}

/* When the app's record was written, as the monotonic clock would have it; 0 where there is none. */
static u64 measured_before(u64 now)
{
    record r;
    i64 ago;
    record_read(megler_storage_dir(), g_package, &r);
    if (!r.there) return 0;
    ago = now_ms() - r.time_ms;
    if (ago < 0) ago = 0;                  /* (The clock was set back.) */
    return (u64)ago < now / 1000000ull ? now - (u64)ago * 1000000ull : 1;
}

static MG_HOSTCB void watch_main(void *arg)
{
    u64 measured = RUNS_ON ? measured_before(mg_time_monotonic_ns()) : 0, wait;
    (void)arg;
    mg_thread_set_priority(NULL, -2);
    mg_lock_acquire(&g_lock);
    for (;;) {
        wait = mg_storage_use_due(RUNS_ON, mg_time_monotonic_ns(), g_started, g_paused, measured);
        if (wait == MG_STORAGE_USE_NOT_YET) {
            mg_cond_wait(&g_wake, &g_lock);
        } else if (wait) {
            mg_cond_wait_ns(&g_wake, &g_lock, wait);
        } else {
            mg_lock_release(&g_lock);
            mg_storage_use_now();
            measured = mg_time_monotonic_ns();
            mg_lock_acquire(&g_lock);
        }
    }
}

void mg_storage_use_watch(const char *package, const char *apk)
{
    mg_thread *t;
    if (g_watching || !package_ok(package) || !megler_data_dir()[0]) return;
    g_package = mg_strdup(package);
    g_apk = mg_strdup(apk ? apk : "");
    /* (A process that only compiles the app's code measures it once, at its end: mg_storage_use_now.) */
    if (mg_compile_only() || mg_flag("no-storage-measure")) return;
    mg_cond_init(&g_wake);
    g_started = mg_time_monotonic_ns();
    g_watching = true;
    t = mg_thread_start(watch_main, NULL, 256u << 10, "storage-use");
    if (t) mg_thread_detach(t);
    else g_watching = false;
}

void mg_storage_use_paused(bool paused)
{
    if (!g_watching) return;
    mg_lock_acquire(&g_lock);
    if (!paused) g_paused = 0;
    else if (!g_paused) g_paused = mg_time_monotonic_ns();
    mg_cond_signal(&g_wake);
    mg_lock_release(&g_lock);
}

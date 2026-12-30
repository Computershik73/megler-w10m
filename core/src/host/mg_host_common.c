/*
 * What the host layer does the same on every host: foreign paths taken apart and handed to whoever answers for them, the
 * names Windows refuses, and the whole-file helpers. Part of the host layer (mg_host.h declares it), and so, on desktop
 * Windows, of Megler.exe beside mg_host_win32.c rather than of the core's ELF (docs/DESKTOP.md): those two call it, and
 * the core reaches it as it reaches the rest of mg_host.h.
 */
#include "../mg_base.h"
#include "mg_host.h"
#include "mg_host_names.h"

#include <stdio.h>

/* ------------------------------------------------------------------ files */

/*
 * Foreign paths (host/mg_host.h): who answers for them, a path taken apart,
 * and what is the same on every host -- everything but what is done with a
 * handle once there is one.
 */
static mg_foreign g_foreign;
static volatile i32 g_foreign_set;

void mg_foreign_set(const mg_foreign *f)
{
    mg_atomic_xchg(&g_foreign_set, 0);
    if (!f) return;
    g_foreign = *f;
    mg_atomic_xchg(&g_foreign_set, 1);
}

bool mg_path_is_foreign(const char *path) { return path && !strncmp(path, MG_FOREIGN_PREFIX, sizeof(MG_FOREIGN_PREFIX) - 1); }

/* ------------------------------------------------ what the files' calls cost (mg_host.h) */

static struct {
    volatile i32 n, under[16];
    volatile i64 ns;
} g_calls[MG_CALLS];

static volatile i32 g_changes;

u32 mg_path_changes(void) { return (u32)mg_atomic_add(&g_changes, 0); }
static void changed(const char *path) { if (path && strstr(path, "flags")) mg_atomic_add(&g_changes, 1); }

typedef struct kept_call { u64 began; u32 us, thread, entries; int kind; char what[100]; } kept_call;
static kept_call *volatile g_keep;
static u32 g_keep_most;
static volatile i32 g_keep_n;

void mg_host_calls_keep(u32 most)
{
    kept_call *k = (kept_call *)calloc(most, sizeof(*k));
    if (g_keep || !k) { free(k); return; }
    g_keep_most = most;
    g_keep = k;
}

static void call_keep(int kind, u64 began, u64 took, const char *path, u32 entries)
{
    const size_t len = path ? strlen(path) : 0;
    kept_call *k = g_keep;
    const u32 i = (u32)mg_atomic_add(&g_keep_n, 1) - 1;
    if (i >= g_keep_most) return;
    k += i;
    k->began = began;
    k->us = (u32)(took / 1000);
    k->thread = mg_thread_self_id();
    k->kind = kind;
    k->entries = entries;
    snprintf(k->what, sizeof(k->what), "%s", len >= sizeof(k->what) ? path + len - sizeof(k->what) + 1 : path ? path : "");
}

bool mg_host_call_kept(u32 i, u32 *thread, char *out, size_t size)
{
    static const char *const kinds[MG_CALLS + 1] = { "stat", "stat of none", "open", "move", "sync", "list" };
    const kept_call *k = g_keep;
    if (!k || i >= g_keep_most || i >= (u32)mg_atomic_add(&g_keep_n, 0)) return false;
    *thread = k[i].thread;
    snprintf(out, size, "at %.1f ms, %.2f ms: %s %s", (double)(k[i].began - k[0].began) / 1e6, (double)k[i].us / 1e3, kinds[k[i].kind], k[i].what);
    if (k[i].kind == MG_CALLS) {
        const size_t at = strlen(out);
        snprintf(out + at, size - at, ", %u in it", (unsigned)k[i].entries);
    }
    return true;
}

void mg_host_call_listed(const char *path, u64 began, u32 entries) { if (g_keep) call_keep(MG_CALLS, began, mg_time_monotonic_ns() - began, path, entries); }

static void call_took(int kind, u64 began, const char *path)
{
    const u64 took = mg_time_monotonic_ns() - began;
    u64 was, top = 8000;
    int i = 0;
    if (g_keep) call_keep(kind, began, took, path, 0);
    while (i < 15 && took >= top) {
        top *= 2;
        i++;
    }
    mg_atomic_add(&g_calls[kind].n, 1);
    mg_atomic_add(&g_calls[kind].under[i], 1);
    do was = (u64)g_calls[kind].ns;
    while ((u64)mg_atomic_cas64(&g_calls[kind].ns, (i64)was, (i64)(was + took)) != was);
}

void mg_host_call_costs(mg_call_cost out[MG_CALLS])
{
    int k, i;
    for (k = 0; k < MG_CALLS; k++) {
        out[k].n = (u32)g_calls[k].n;
        for (i = 0; i < 16; i++) out[k].under[i] = (u32)g_calls[k].under[i];
        out[k].ns = (u64)mg_atomic_cas64(&g_calls[k].ns, 0, 0);
    }
}

/*
 * What is opened most, and what took the longest; and what was asked about and is not there: the files of one folder with one ending counted together ("feedCache/*.mdlnodeconf"), some dozens of them; one more, when they are
 * full, takes the place of the least. For the line of the files' calls (run/mg_cpu.c).
 */
enum { OPENED = 48, OPENED_NAME = 72 };
typedef struct named_calls { char name[OPENED_NAME]; u32 n; u64 ns; } named_calls;
static named_calls g_named[2][OPENED];
static mg_lock g_opened_lock = MG_LOCK_INIT;

static void named(int in_vain, const char *path, u64 ns)
{
    named_calls *const g_opened = g_named[in_vain];
    char name[OPENED_NAME];
    const char *file = strrchr(path, '/'), *folder = file, *ending;
    int i, least = 0;
    if (!file) return;
    while (folder > path && folder[-1] != '/') folder--;
    ending = strrchr(file, '.');
    if (ending && ending > file + 1) snprintf(name, sizeof(name), "%.*s/*%s", (int)(file - folder), folder, ending);
    else snprintf(name, sizeof(name), "%.*s/%s", (int)(file - folder), folder, file + 1);
    if (!mg_lock_try(&g_opened_lock)) return;
    for (i = 0; i < OPENED && strcmp(g_opened[i].name, name); i++)
        if (g_opened[i].n < g_opened[least].n) least = i;
    if (i == OPENED) {
        i = least;
        memcpy(g_opened[i].name, name, sizeof(name));
        g_opened[i].n = 0;
        g_opened[i].ns = 0;
    }
    g_opened[i].n++;
    g_opened[i].ns += ns;
    mg_lock_release(&g_opened_lock);
}

/* The first `most` of them by how often (or by how long they took in all, a twentieth of a second at the least), in words. Each is said once. */
static size_t named_say(named_calls *of, bool long_ones, const char *what, char *out, size_t at, size_t size, int most)
{
    bool any = false;
    while (most-- > 0 && at + OPENED_NAME + 60 < size) {
        int i, k = 0;
        for (i = 1; i < OPENED; i++) if (long_ones ? of[i].ns > of[k].ns : of[i].n > of[k].n) k = i;
        if (!of[k].n || (long_ones && of[k].ns < 50000000ull)) break;
        at += mg_put(out + at, size - at, "%s%s %u in %.2f s", any ? ", " : what, of[k].name, (unsigned)of[k].n, (double)of[k].ns / 1e9);
        of[k].n = 0;
        of[k].ns = 0;
        any = true;
    }
    return at;
}

void mg_host_opened_most(char *out, size_t size, int most)
{
    size_t at;
    out[0] = 0;
    mg_lock_acquire(&g_opened_lock);
    at = named_say(g_named[0], false, "", out, 0, size, most);
    at = named_say(g_named[0], true, "; the longest of the others: ", out, at, size, most);
    named_say(g_named[1], true, "; asked about in vain, the longest: ", out, at, size, most);
    memset(g_named, 0, sizeof(g_named));
    mg_lock_release(&g_opened_lock);
}

bool mg_path_stat(const char *path, mg_stat *st, int *err)
{
    const u64 began = mg_time_monotonic_ns();
    const bool ok = mg_raw_path_stat(path, st, err);
    call_took(ok ? MG_CALL_STAT : MG_CALL_STAT_NONE, began, path);
    if (!ok && path) named(1, path, mg_time_monotonic_ns() - began);
    return ok;
}

mg_file *mg_file_open(const char *path, int flags, int *err)
{
    const u64 began = mg_time_monotonic_ns();
    mg_file *f = mg_raw_file_open(path, flags, err);
    if (flags & (MG_O_CREATE | MG_O_TRUNC)) changed(path);
    call_took(MG_CALL_OPEN, began, path);
    if (path) named(0, path, mg_time_monotonic_ns() - began);
    return f;
}

bool mg_file_sync(mg_file *f)
{
    const u64 began = mg_time_monotonic_ns();
    const bool ok = mg_raw_file_sync(f);
    call_took(MG_CALL_SYNC, began, NULL);
    return ok;
}

bool mg_path_remove(const char *path, int *err)
{
    const u64 began = mg_time_monotonic_ns();
    const bool ok = mg_raw_path_remove(path, err);
    changed(path);
    call_took(MG_CALL_MOVE, began, path);
    return ok;
}

bool mg_path_rename(const char *from, const char *to, int *err)
{
    const u64 began = mg_time_monotonic_ns();
    const bool ok = mg_raw_path_rename(from, to, err);
    changed(from);
    changed(to);
    call_took(MG_CALL_MOVE, began, to);
    return ok;
}

/* ------------------------------------------------ names Windows refuses (mg_host.h) */

char *mg_name_to_host(const char *path, int how)
{
    char *mapped = (char *)mg_alloc(3 * strlen(path) + 1);
    mg_encode_host_name(mapped, path, how == MG_NAME_HOST);
    return mapped;
}

void mg_name_from_host(char *name) { mg_decode_host_name(name); }

/* The root's number and what follows it ("" for the root itself); false for a path that is not a well-formed foreign one. */
static bool foreign_split(const char *path, int *root, const char **rel)
{
    const char *p = path + sizeof(MG_FOREIGN_PREFIX) - 1, *part;
    int n = 0, digits = 0;
    for (; *p >= '0' && *p <= '9' && digits < 6; p++, digits++) n = n * 10 + (*p - '0');
    if (!digits || (*p && *p != '/')) return false;
    *root = n;
    if (!*p) {
        *rel = p;
        return true;
    }
    *rel = ++p;
    /* Every part has something in it and is not "." or "..". (A backslash or a colon is a name's, and mapped before anyone is asked: mg_name_to_host.) */
    for (part = p;; p++) {
        if (*p && *p != '/') continue;
        if (p == part || (p - part == 1 && part[0] == '.') || (p - part == 2 && part[0] == '.' && part[1] == '.')) return false;
        if (!*p) return true;
        part = p + 1;
    }
}

/* Who answers for `path` and what to ask for; NULL with *err set when nobody does or it is not a path to ask about. */
static const mg_foreign *foreign_of(const char *path, int *root, const char **rel, int *err)
{
    if (!g_foreign_set) {
        if (err) *err = MG_E_NOENT;
        return NULL;
    }
    if (!foreign_split(path, root, rel)) {
        if (err) *err = MG_E_INVAL;
        return NULL;
    }
    return &g_foreign;
}

static bool foreign_fail(int *err, int e)
{
    if (err) *err = e ? e : MG_E_IO;
    return false;
}

void *mg_foreign_open(const char *path, int flags, int kind, int *err)
{
    int root = 0, e = MG_E_IO;
    const char *rel = "";
    const mg_foreign *f = foreign_of(path, &root, &rel, &e);
    void *h = NULL;
    if (!f) {
        /* (foreign_of has said why.) */
    } else if (!rel[0] && kind == MG_FOREIGN_FILE) {
        e = MG_E_ISDIR;
    } else if (!f->open) {
        e = MG_E_ACCESS;
    } else {
        char *mapped = mg_name_to_host(rel, MG_NAME_FOREIGN);
        e = MG_E_IO;
        h = f->open(f->user, root, mapped, flags, kind, &e);
        free(mapped);
    }
    if (!h) {
        foreign_fail(err, e);
        return NULL;
    }
    if (err) *err = MG_E_OK;
    return h;
}

bool mg_foreign_mkdir(const char *path, int *err)
{
    int root = 0, e = MG_E_IO;
    const char *rel = "";
    const mg_foreign *f = foreign_of(path, &root, &rel, &e);
    if (!f) return foreign_fail(err, e);
    if (!rel[0]) return foreign_fail(err, MG_E_EXIST);
    if (!f->mkdir) return foreign_fail(err, MG_E_ACCESS);
    e = MG_E_IO;
    {
        char *mapped = mg_name_to_host(rel, MG_NAME_FOREIGN);
        bool ok = f->mkdir(f->user, root, mapped, &e);
        free(mapped);
        return ok || foreign_fail(err, e);
    }
}

bool mg_foreign_remove(const char *path, bool dir, int *err)
{
    int root = 0, e = MG_E_IO;
    const char *rel = "";
    const mg_foreign *f = foreign_of(path, &root, &rel, &e);
    if (!f) return foreign_fail(err, e);
    if (!rel[0]) return foreign_fail(err, dir ? MG_E_BUSY : MG_E_ISDIR);
    if (!f->remove) return foreign_fail(err, MG_E_ACCESS);
    e = MG_E_IO;
    {
        char *mapped = mg_name_to_host(rel, MG_NAME_FOREIGN);
        bool ok = f->remove(f->user, root, mapped, dir, &e);
        free(mapped);
        return ok || foreign_fail(err, e);
    }
}

bool mg_foreign_rename(const char *from, const char *to, int *err)
{
    int from_root = 0, to_root = 0, e = MG_E_IO;
    const char *from_rel = "", *to_rel = "";
    const mg_foreign *f;
    /* One of them is an ordinary path: another file system, as far as a rename goes. */
    if (!mg_path_is_foreign(from) || !mg_path_is_foreign(to)) return foreign_fail(err, MG_E_XDEV);
    f = foreign_of(from, &from_root, &from_rel, &e);
    if (f) f = foreign_of(to, &to_root, &to_rel, &e);
    if (!f) return foreign_fail(err, e);
    if (!from_rel[0] || !to_rel[0]) return foreign_fail(err, MG_E_BUSY);
    if (!f->rename) return foreign_fail(err, MG_E_ACCESS);
    e = MG_E_IO;
    {
        char *from_mapped = mg_name_to_host(from_rel, MG_NAME_FOREIGN), *to_mapped = mg_name_to_host(to_rel, MG_NAME_FOREIGN);
        bool ok = f->rename(f->user, from_root, from_mapped, to_root, to_mapped, &e);
        free(from_mapped);
        free(to_mapped);
        return ok || foreign_fail(err, e);
    }
}

bool mg_path_mkdirs(const char *path)
{
    char *t, *p;
    mg_stat st;
    bool ok;
    /* (There already, as most are at every start but an app's first: one question, not one for each folder on the way, each a
       millisecond and more on a BlackBerry.) */
    if (mg_path_stat(path, &st, NULL) && st.is_dir) return true;
    t = mg_strdup(path);
    for (p = t + 1; *p; p++) {
        if (*p != '/' && *p != '\\') continue;
        /* "C:/" is not something to create. */
        if (p > t && p[-1] == ':') continue;
        *p = 0;
        mg_path_mkdir(t, NULL);
        *p = '/';
    }
    mg_path_mkdir(t, NULL);
    ok = mg_path_stat(t, &st, NULL) && st.is_dir;
    free(t);
    return ok;
}

#if !defined(__QNXNTO__)
/* (BlackBerry 10's: mg_host_posix.c.) */
bool mg_file_map_own(mg_file *f, u64 offset, size_t size, void *at)
{
    (void)f; (void)offset; (void)size; (void)at;
    return false;
}
#endif

u8 *mg_file_read_all(const char *path, size_t *size)
{
    mg_file *f = mg_file_open(path, MG_O_READ, NULL);
    mg_stat st;
    u8 *buf;
    size_t got = 0;
    if (!f) return NULL;
    if (!mg_file_stat(f, &st) || st.size > 0x7FFFFFFFu) {
        mg_file_close(f);
        return NULL;
    }
    /* (Not made zero first: it is all written now.) */
    buf = (u8 *)malloc((size_t)st.size + 1);
    if (!buf) buf = (u8 *)mg_alloc((size_t)st.size + 1);
    while (got < (size_t)st.size) {
        i64 r = mg_file_read(f, buf + got, (size_t)st.size - got, NULL);
        if (r <= 0) break;
        got += (size_t)r;
    }
    mg_file_close(f);
    buf[got] = 0;
    if (size) *size = got;
    return buf;
}

bool mg_file_copy(const char *from, const char *to)
{
    enum { chunk = 256 << 10 };
    mg_file *in = mg_file_open(from, MG_O_READ, NULL), *out = in ? mg_file_open(to, MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC, NULL) : NULL;
    u8 *buf = (u8 *)mg_alloc(chunk);
    bool ok = in && out;
    i64 n = 0;
    while (ok && (n = mg_file_read(in, buf, chunk, NULL)) > 0) ok = mg_file_write(out, buf, (size_t)n, NULL) == n;
    if (n < 0) ok = false;
    if (out) mg_file_close(out);
    if (in) mg_file_close(in);
    free(buf);
    if (!ok && out) mg_path_remove(to, NULL);
    return ok;
}

bool mg_file_write_all(const char *path, const void *data, size_t size)
{
    mg_file *f = mg_file_open(path, MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC, NULL);
    size_t put = 0;
    if (!f) return false;
    while (put < size) {
        i64 r = mg_file_write(f, (const u8 *)data + put, size - put, NULL);
        if (r <= 0) break;
        put += (size_t)r;
    }
    mg_file_close(f);
    return put == size;
}

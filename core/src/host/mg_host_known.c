/*
 * Folders known by heart, on BlackBerry 10.
 *
 * A question about a path costs an app of BB10 2 to 3 ms, more the deeper the path -- QNX's file system looks each folder on
 * the way through for a user that is not root, its access list with it (probe/userstat.c) --, and while an app starts its
 * threads stand in one queue for the answers: 19 ms each in Play Store's first seven seconds, 221 of them about its own
 * files, half of all the time its threads waited for the disk. But an app's private files are changed by its own process and
 * nobody else, and the Android root's by nobody. So a folder of one declared so (mg_path_known) is listed whole when a dozen of
 * names in it were asked about -- one question, each entry's stat comes with it --, and from then on what is in it, and what is
 * not, is answered from here.
 *
 * Until then each name is a question of its own, whose answer is kept, and nothing is known of the others (part). A listing takes
 * half a millisecond an entry, a question one to two: read at the first, a folder of Google Play services' with 332 files held the
 * main thread of every app that uses them for 0.2 s, for two names in it, and all the listings together were half a second of the
 * three to Play Store's first frame (the flag trace-start says each; known-folders-at-<n>: read at another question, 0 the first).
 *
 * What this process changes mg_host_posix.c says as it does it. An entry's stat is what the system gave: the listing, the fstat
 * every open makes anyway and one at the close of a file that was written, or a question by its path where it was changed and
 * nothing has said how since (ASK). A folder's own stat is an entry's in the folder it lies in; its times go with what is
 * made and taken away in it, to the second it is done in, as the file system's do.
 *
 * Another process of Megler's may change the same files -- a second one of the app's, a card; any app's, the services' shared
 * data --: a word of memory they all share counts each root's changes, and one that finds others counted than its own
 * forgets the root (counted, looked). What nothing of Megler's changes is not told: so a folder is listed anew after a while
 * (mg_path_known's keep_ms). The copy of a process (fork) counts on the same words, and begins with nothing known.
 */
#include "mg_host_known.h"

#if defined(__QNXNTO__)
#include <fcntl.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

/* What is known of an entry: that there is none; that there is one, which was changed since; how it is; nothing, it is being asked (in a folder that is not read). */
enum { GONE, ASK, KNOWN, UNSURE };
typedef struct entry {
    u32 hash, name;                    /* its name, and where that is in the folder's `names` */
    u32 changes;                       /* the number of what was said of it last (g_said), 0 before anything was: an answer of before a change is of the entry as it was */
    u8 state;
    mg_stat st;
} entry;

typedef struct folder {
    struct folder *next;
    u32 hash;
    int root;
    u64 at;                            /* when it was read */
    int err;                           /* MG_E_OK; else why nothing is in it: MG_E_NOENT, MG_E_NOTDIR */
    bool reading;                      /* a thread lists it now: who asks meanwhile waits, who changes something in it says so here */
    bool dropped;                      /* taken out of the table meanwhile: that thread frees it */
    bool big;                          /* more in it than is kept, as it is read */
    bool part;                         /* not read: `e` has what was asked about by itself, and of a name that is not among them nothing is known */
    bool never;                        /* ... nor will it be: it is a big one */
    u32 asked;                         /* ... the names the system was asked about so far */
    u32 serial;                        /* this record of it, no other (g_said): what was seen before there was one says nothing of a name it has not (mg_known_ticket) */
    entry *e;
    u32 n, cap, gone;
    u32 *slot, slots;                  /* the entries by their names: a number in `e` and one, 0 free */
    char *names;
    u32 nnames, cnames;
    size_t len;
    char path[1];
} folder;

#define BUCKETS 256
#define ENTRIES_MOST 1000              /* of one folder */
#define KEPT_MOST 40000                /* of them all: then they are read anew as they are asked about */
#define ROOTS 12
static folder *g_table[BUCKETS];
static u32 g_kept;
static struct {
    char *path;
    size_t len;
    u64 keep_ns;                       /* how long what was read of it is good */
    volatile u32 *word;                /* its changes, by every process of Megler's (words); `own` where there is no such memory */
    u32 seen, own;                     /* ... as this process counted them */
} g_roots[ROOTS];
static volatile int g_nroots;
static volatile bool g_off, g_shared;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_read = PTHREAD_COND_INITIALIZER;
static u32 g_answered, g_listed, g_said;
static u32 g_read_at = 12;             /* the question about a folder at which it is read whole: by the starts of Play Store and Reddit 10 to 20 cost the least */

static u32 hash_of(const char *p, size_t n)
{
    u32 h = 2166136261u;
    while (n--) h = (h ^ (u8)*p++) * 16777619u;
    return h;
}

/* The root a path lies in (its own is not: what is in the folder above it nobody has declared), or -1. */
static int root_of(const char *path)
{
    int i;
    for (i = 0; i < g_nroots; i++)
        if (!strncmp(path, g_roots[i].path, g_roots[i].len) && path[g_roots[i].len] == '/') return i;
    return -1;
}

/* A path spelled the one way there is to: no empty part, no . and no .. in it. */
static bool plain(const char *p)
{
    for (; *p; p++) {
        if (*p != '/') continue;
        if (!p[1] || p[1] == '/') return false;
        if (p[1] == '.' && (!p[2] || p[2] == '/' || (p[2] == '.' && (!p[3] || p[3] == '/')))) return false;
    }
    return true;
}

/*
 * The words Megler's processes share, one for a root by its path's hash (two roots at one word forget more than they must, no
 * less). Made by the first of them, for the group BlackBerry's shared folder is of: every app of Megler's is in that.
 */
#define SHARED_FOLDER "/accounts/1000/shared/misc"
#define WORDS 1024
#define WRITES 1024                    /* and as many after them for files that are written, by their number (mg_known_written) */
#define WORDS_SIZE ((WORDS + WRITES) * sizeof(u32))
static volatile u32 *g_words;
static volatile u32 *words(const char *path)
{
    static bool tried;
    struct stat st, s;
    int fd;
    if (tried) return g_words;
    tried = true;
    if (stat(SHARED_FOLDER, &st) != 0 && stat(path, &st) != 0) return NULL;
    fd = shm_open("/megler-changes", O_RDWR | O_CREAT, 0660);
    if (fd < 0) return NULL;
    if (fstat(fd, &s) == 0 && (s.st_size >= (off_t)WORDS_SIZE || (fchown(fd, (uid_t)-1, st.st_gid) == 0 && fchmod(fd, 0660) == 0 && ftruncate(fd, WORDS_SIZE) == 0))) {
        void *p = mmap(NULL, WORDS_SIZE, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        if (p != MAP_FAILED) g_words = (volatile u32 *)p, g_shared = true;
    }
    close(fd);
    return g_words;
}

/* A file's word among them: files whose numbers fall together share one. */
static volatile u32 *writes_of(u64 id) { return g_words + WORDS + (u32)(((u32)id * 2654435761u) >> 22); }

void mg_known_written(u64 id)
{
    if (g_words) __sync_fetch_and_add(writes_of(id), 1);
}

bool mg_known_writes(u64 id, u32 *n)
{
    if (!g_words) return false;
    *n = *writes_of(id);
    return true;
}

void mg_path_known(const char *path, u32 keep_ms)
{
    int i;
    const size_t n = path ? strlen(path) : 0;
    if (!n || path[0] != '/' || !plain(path) || g_off) return;
    pthread_mutex_lock(&g_lock);
    for (i = 0; i < g_nroots && strcmp(g_roots[i].path, path); i++) {}
    if (i < ROOTS) {
        g_roots[i].keep_ns = keep_ms ? (u64)keep_ms * 1000000ull : ~0ull;
        if (i == g_nroots) {
            volatile u32 *w = words(path);
            g_roots[i].path = mg_strdup(path);
            g_roots[i].len = n;
            g_roots[i].word = w ? w + hash_of(path, n) % WORDS : &g_roots[i].own;
            g_roots[i].seen = *g_roots[i].word;
            __sync_synchronize();
            g_nroots = i + 1;
        }
    }
    pthread_mutex_unlock(&g_lock);
}

void mg_path_known_at(u32 asked) { g_read_at = asked; }

void mg_path_known_counts(u32 *answered, u32 *listed)
{
    *answered = g_answered;
    *listed = g_listed;
}

/* ------------------------------------------------------------------------------------------ a folder's entries (under the lock) */

static entry *entry_of(const folder *d, const char *name, u32 h)
{
    u32 i;
    if (!d->slots) return NULL;
    for (i = h & (d->slots - 1); d->slot[i]; i = (i + 1) & (d->slots - 1)) {
        entry *e = &d->e[d->slot[i] - 1];
        if (e->hash == h && !strcmp(d->names + e->name, name)) return e;
    }
    return NULL;
}

static void slot_put(folder *d, u32 k)
{
    u32 i = d->e[k].hash & (d->slots - 1);
    while (d->slot[i]) i = (i + 1) & (d->slots - 1);
    d->slot[i] = k + 1;
}

static void slots_make(folder *d, u32 slots)
{
    u32 k;
    free(d->slot);
    d->slots = slots;
    d->slot = (u32 *)calloc(slots, sizeof(u32));
    if (!d->slot) d->slots = 0;
    else for (k = 0; k < d->n; k++) slot_put(d, k);
}

static void entries_free(folder *d)
{
    g_kept -= d->n;
    free(d->e);
    free(d->slot);
    free(d->names);
    d->e = NULL;
    d->slot = NULL;
    d->names = NULL;
    d->n = d->cap = d->gone = d->slots = d->nnames = d->cnames = 0;
    d->serial = ++g_said;              /* (that it has not a name says no longer that nothing was said of it) */
}

/* The entries that are gone taken out: an app that writes a file under a new name each time leaves one behind each time. */
static void entries_squeeze(folder *d)
{
    char *names = (char *)malloc(d->cnames ? d->cnames : 1);
    u32 k, n = 0, at = 0;
    if (!names) return;
    for (k = 0; k < d->n; k++) {
        const size_t len = strlen(d->names + d->e[k].name) + 1;
        if (d->e[k].state == GONE) continue;
        memcpy(names + at, d->names + d->e[k].name, len);
        d->e[n] = d->e[k];
        d->e[n++].name = at;
        at += (u32)len;
    }
    g_kept -= d->n - n;
    free(d->names);
    d->names = names;
    d->nnames = at;
    d->n = n;
    d->gone = 0;
    d->serial = ++g_said;
    slots_make(d, d->slots);
}

/* The entry of a name, made where there is none (GONE until it is said otherwise); NULL without memory. */
static entry *entry_put(folder *d, const char *name, u32 h)
{
    entry *e = entry_of(d, name, h);
    const u32 len = (u32)strlen(name) + 1;
    if (e) return e;
    if (d->gone > 200 && d->gone > d->n / 2) entries_squeeze(d);
    if (d->n == d->cap) {
        const u32 cap = d->cap ? d->cap * 2 : 16;
        entry *more = (entry *)realloc(d->e, cap * sizeof(entry));
        if (!more) return NULL;
        d->e = more;
        d->cap = cap;
    }
    if (d->nnames + len > d->cnames) {
        const u32 cap = (d->cnames ? d->cnames * 2 : 256) + len;
        char *more = (char *)realloc(d->names, cap);
        if (!more) return NULL;
        d->names = more;
        d->cnames = cap;
    }
    e = &d->e[d->n];
    memset(e, 0, sizeof(*e));
    e->hash = h;
    e->name = d->nnames;
    e->state = GONE;
    memcpy(d->names + d->nnames, name, len);
    d->nnames += len;
    d->n++;
    d->gone++;
    g_kept++;
    if (d->n * 2 > d->slots) {
        slots_make(d, d->slots ? d->slots * 2 : 32);
        if (!d->slots) return NULL;
    } else slot_put(d, d->n - 1);
    return e;
}

/* mg_known_ticket's for a name its folder's record does not have: this bit and the record's number. */
#define NOT_HERE 0x80000000u
static void entry_set(folder *d, entry *e, int state, const mg_stat *st)
{
    if (e->state == GONE && state != GONE) d->gone--;
    if (e->state != GONE && state == GONE) d->gone++;
    e->state = (u8)state;
    e->changes = ++g_said & ~NOT_HERE;
    if (st) e->st = *st;
}

/* ------------------------------------------------------------------------------------------------ the folders (under the lock) */

static folder **folder_at(const char *path, size_t len, u32 h)
{
    folder **p;
    for (p = &g_table[h % BUCKETS]; *p; p = &(*p)->next)
        if ((*p)->hash == h && (*p)->len == len && !memcmp((*p)->path, path, len)) break;
    return p;
}

static void folder_drop(folder **p)
{
    folder *d = *p;
    *p = d->next;
    if (d->reading) {
        d->dropped = true;
        return;
    }
    entries_free(d);
    free(d);
}

/* A folder and all below it, whose paths are other ones now. */
static void tree_drop(const char *path)
{
    const size_t n = strlen(path);
    int i;
    for (i = 0; i < BUCKETS; i++) {
        folder **p = &g_table[i];
        while (*p) {
            if (!strncmp((*p)->path, path, n) && (!(*p)->path[n] || (*p)->path[n] == '/')) folder_drop(p);
            else p = &(*p)->next;
        }
    }
}

/* All that is known of a root: another process changed something in it. */
static void root_drop(int root)
{
    int i;
    for (i = 0; i < BUCKETS; i++) {
        folder **p = &g_table[i];
        while (*p) {
            if ((*p)->root == root) folder_drop(p);
            else p = &(*p)->next;
        }
    }
}

/* Before a question: whether others have changed something since the last. */
static void looked(int root)
{
    const u32 now = *g_roots[root].word;
    if (now == g_roots[root].seen) return;
    g_roots[root].seen = now;
    root_drop(root);
}

/* After a change of this process's. */
static void counted(const char *path)
{
    const int root = root_of(path);
    u32 now;
    if (root < 0) return;
    now = __sync_add_and_fetch(g_roots[root].word, 1);
    if (now != g_roots[root].seen + 1) root_drop(root);
    g_roots[root].seen = now;
}

/* An entry as the listing has it, unless this process changed it since the listing began. */
static bool read_entry(const char *name, const mg_stat *st, void *ctx)
{
    folder *d = (folder *)ctx;
    const u32 h = hash_of(name, strlen(name));
    bool more = true;
    pthread_mutex_lock(&g_lock);
    if (d->dropped) more = false;
    else if (d->n >= ENTRIES_MOST) {
        d->big = true;
        more = false;
    } else if (st && !entry_of(d, name, h)) {
        entry *e = entry_put(d, name, h);
        if (e) entry_set(d, e, KNOWN, st);
        else {
            d->big = true;
            more = false;
        }
    }
    pthread_mutex_unlock(&g_lock);
    return more;
}

static folder *above(const char *path, const char **name);

/* Whether a folder is not there, by what is known of the one it lies in. */
static bool nowhere(const char *path)
{
    const char *name;
    const folder *d = above(path, &name);
    const entry *e;
    if (!d || d->reading || mg_time_monotonic_ns() - d->at > g_roots[d->root].keep_ns) return false;
    if (d->err) return d->err == MG_E_NOENT;
    e = entry_of(d, name, hash_of(name, strlen(name)));
    return e ? e->state == GONE : !d->part;
}

/*
 * The folder a path of `root`'s names (its first `len` bytes): AS_IT_IS, what is here of it, NULL if nothing; BEGUN, a record of it, if one that knows nothing yet; WHOLE, all
 * that is in it, read where it was not yet or too long ago (but `part` still where there is too much, or NULL where the system is to be asked). The lock is let go of while it is read.
 */
enum { AS_IT_IS, BEGUN, WHOLE };
static folder *folder_of(const char *path, size_t len, int root, int want)
{
    const u32 h = hash_of(path, len);
    folder **p, *d;
    int dfd, err = MG_E_OK;
    for (;;) {
        p = folder_at(path, len, h);
        d = *p;
        if (!d || !d->reading) break;
        if (want == AS_IT_IS) return d;
        pthread_cond_wait(&g_read, &g_lock);
    }
    if (d && want != AS_IT_IS && (mg_time_monotonic_ns() - d->at > g_roots[root].keep_ns || (want == WHOLE && d->part && !d->never))) {
        folder_drop(p);
        d = NULL;
    }
    if (d || want == AS_IT_IS) return d;   /* (too old as it is: what is said of it now is kept with the rest until it is read anew) */
    if (g_kept > KEPT_MOST) {
        int i;
        for (i = 0; i < BUCKETS; i++) while (g_table[i]) folder_drop(&g_table[i]);
    }
    d = (folder *)calloc(1, sizeof(*d) + len);
    if (!d) return NULL;
    memcpy(d->path, path, len);
    d->len = len;
    d->hash = h;
    d->root = root;
    d->serial = ++g_said;
    d->at = mg_time_monotonic_ns();
    if (want == BEGUN) {
        if (nowhere(d->path)) d->err = MG_E_NOENT;
        else d->part = true;
    } else d->reading = true;
    d->next = g_table[h % BUCKETS];
    g_table[h % BUCKETS] = d;
    if (want == BEGUN) return d;
    g_listed++;
    pthread_mutex_unlock(&g_lock);
    dfd = mg_qnx_dir_open(d->path, false, &err);
    if (dfd >= 0) {
        mg_qnx_dir_each(dfd, d->path, false, read_entry, d);
        close(dfd);
    }
    pthread_mutex_lock(&g_lock);
    mg_host_call_listed(d->path, d->at, d->n);
    d->reading = false;
    pthread_cond_broadcast(&g_read);
    if (d->dropped) {
        entries_free(d);
        free(d);
        return NULL;
    }
    if (dfd < 0) {
        d->err = err;
        if (err != MG_E_NOENT && err != MG_E_NOTDIR) {
            folder_drop(folder_at(path, len, h));
            return NULL;
        }
    }
    if (d->big) {
        entries_free(d);
        d->big = false;
        d->part = d->never = true;
    }
    return d;
}

/* The folder a path lies in and the path's name in it, where it is known (not read for this). */
static folder *above(const char *path, const char **name)
{
    const int root = g_nroots && !g_off ? root_of(path) : -1;
    const char *slash;
    folder *d;
    if (root < 0 || !plain(path)) return NULL;
    slash = strrchr(path, '/');
    *name = slash + 1;
    d = folder_of(path, (size_t)(slash - path), root, AS_IT_IS);
    return d && !d->big ? d : NULL;
}

/* Something was made or taken away in a folder: its times are now's, whole seconds, as the file system has them. */
static void touched(const char *path)
{
    const char *slash = strrchr(path, '/'), *name;
    char *dir;
    folder *d;
    entry *e;
    if (!slash || slash == path) return;
    dir = mg_sprintf("%.*s", (int)(slash - path), path);
    d = above(dir, &name);
    e = d ? entry_of(d, name, hash_of(name, strlen(name))) : NULL;
    if (e && e->state == KNOWN) {
        e->st.mtime_ns = e->st.ctime_ns = (i64)(mg_time_realtime_ns() / 1000000000ull) * 1000000000ll;
        e->changes++;
    }
    free(dir);
}

/* What is said of the path itself as a folder -- that it is none, or not there -- no longer holds. */
static void not_as_it_was(const char *path)
{
    const size_t n = strlen(path);
    folder **p = folder_at(path, n, hash_of(path, n));
    if (*p) folder_drop(p);
}

/* ------------------------------------------------------------------------------------------------------ questions */

int mg_known_stat(const char *path, mg_stat *st, int *err, u32 *ticket)
{
    const int root = g_nroots && !g_off ? root_of(path) : -1;
    const char *name;
    size_t len;
    folder *d;
    u32 h;
    int r = -1;
    *ticket = 0;
    if (root < 0 || !plain(path)) return -1;
    name = strrchr(path, '/') + 1;
    len = (size_t)(name - 1 - path);
    h = hash_of(name, strlen(name));
    pthread_mutex_lock(&g_lock);
    looked(root);
    d = folder_of(path, len, root, g_read_at ? BEGUN : WHOLE);
    if (d && d->part && !d->never && d->asked + 1 >= g_read_at && !entry_of(d, name, h)) d = folder_of(path, len, root, WHOLE);
    if (d) {
        if (d->err) {
            if (err) *err = d->err;
            r = 0;
        } else {
            entry *e = entry_of(d, name, h);
            if (!e && d->part) {
                if (d->n >= ENTRIES_MOST) entries_free(d);
                if ((e = entry_put(d, name, h)) != NULL) entry_set(d, e, UNSURE, NULL);
                d->asked++;
                if (e) *ticket = e->changes;
            } else if (!e || e->state == GONE) {
                if (err) *err = MG_E_NOENT;
                r = 0;
            } else if (e->state == KNOWN) {
                if (st) *st = e->st;
                r = 1;
            } else *ticket = e->changes;       /* (not 0: something was said of it) */
        }
        if (r >= 0) g_answered++;
    }
    pthread_mutex_unlock(&g_lock);
    return r;
}

/* A file that is to be opened, where it is known how it is: no question of it (an open is one anyway), but there is a record of its folder from here on, for what the open says. */
bool mg_known_here(const char *path, mg_stat *st, u32 *ticket)
{
    const int root = g_nroots && !g_off ? root_of(path) : -1;
    const char *slash;
    folder *d;
    entry *e;
    bool is = false;
    if (root < 0 || !plain(path)) return false;
    slash = strrchr(path, '/');
    pthread_mutex_lock(&g_lock);
    looked(root);
    d = folder_of(path, (size_t)(slash - path), root, BEGUN);
    e = d && !d->err ? entry_of(d, slash + 1, hash_of(slash + 1, strlen(slash + 1))) : NULL;
    if (e && e->state == KNOWN) {
        *st = e->st;
        *ticket = e->changes;
        is = true;
    }
    pthread_mutex_unlock(&g_lock);
    return is;
}

void mg_known_told(const char *path, u32 ticket, bool ok, const mg_stat *st, int err)
{
    const char *name;
    folder *d;
    entry *e;
    if (!ticket) return;
    pthread_mutex_lock(&g_lock);
    d = above(path, &name);
    e = d ? entry_of(d, name, hash_of(name, strlen(name))) : NULL;
    /* (Changed since it was asked: this answer may be of before.) */
    if (e && (e->state == ASK || e->state == UNSURE) && e->changes == ticket) {
        if (ok) entry_set(d, e, KNOWN, st);
        else if (err == MG_E_NOENT) entry_set(d, e, GONE, NULL);
    }
    pthread_mutex_unlock(&g_lock);
}

int mg_known_open(const char *path)
{
    const char *name;
    folder *d;
    int r = MG_E_OK;
    if (!g_nroots || g_off || root_of(path) < 0) return r;
    pthread_mutex_lock(&g_lock);
    looked(root_of(path));
    d = above(path, &name);
    if (d && !d->reading) {
        entry *e;
        if (mg_time_monotonic_ns() - d->at > g_roots[d->root].keep_ns) {}
        else if (d->err) r = d->err;
        else {
            e = entry_of(d, name, hash_of(name, strlen(name)));
            if (e ? e->state == GONE : !d->part) r = MG_E_NOENT;
            else if (e && e->state == KNOWN && e->st.is_dir) r = MG_E_ISDIR;
        }
        if (r != MG_E_OK) g_answered++;
    }
    pthread_mutex_unlock(&g_lock);
    return r;
}

typedef struct told { mg_stat st; u32 name; bool ask; } told;

int mg_known_list(const char *path, bool self, void (*cb)(const char *name, const mg_stat *st, void *user), void *user, int *err)
{
    int root = g_nroots && !g_off ? root_of(path) : -1, i;
    const size_t len = strlen(path);
    folder *d;
    told *all = NULL;
    char *names = NULL;
    u32 k, n = 0, asked = 0;
    mg_stat own;
    if (g_off || !plain(path)) return -1;
    for (i = 0; root < 0 && i < g_nroots; i++) if (g_roots[i].len == len && !strcmp(g_roots[i].path, path)) root = i;
    if (root < 0) return -1;
    pthread_mutex_lock(&g_lock);
    looked(root);
    d = folder_of(path, len, root, WHOLE);
    if (d && !d->part && !d->err) {
        /* (Several changed since: the folder read anew is one question, each of them one of its own.) */
        for (k = 0; k < d->n; k++) asked += d->e[k].state == ASK;
        if (asked > 2) {
            folder_drop(folder_at(path, len, d->hash));
            d = folder_of(path, len, root, WHOLE);
        }
    }
    if (!d || d->part || d->err) {
        const int e = d && !d->part ? d->err : MG_E_OK;
        pthread_mutex_unlock(&g_lock);
        if (!e) return -1;
        if (err) *err = e;
        return 0;
    }
    all = (told *)malloc((d->n + 1) * sizeof(*all));
    names = (char *)malloc(d->nnames + 1);
    if (all && names) {
        memcpy(names, d->names ? d->names : "", d->nnames);
        for (k = 0; k < d->n; k++) {
            if (d->e[k].state == GONE) continue;
            all[n].st = d->e[k].st;
            all[n].name = d->e[k].name;
            all[n++].ask = d->e[k].state == ASK;
        }
        g_answered++;
    }
    pthread_mutex_unlock(&g_lock);
    if (!all || !names || (self && !mg_raw_path_stat(path, &own, NULL))) {
        free(all);
        free(names);
        return -1;
    }
    if (self) cb(".", &own, user);
    for (k = 0; k < n; k++) {
        if (all[k].ask) {
            char *one = mg_sprintf("%s/%s", path, names + all[k].name);
            const bool is = mg_raw_path_stat(one, &all[k].st, NULL);
            free(one);
            if (!is) continue;
        }
        cb(names + all[k].name, &all[k].st, user);
    }
    free(all);
    free(names);
    return 1;
}

/* -------------------------------------------------------------------------------------------------- what this process did */

u32 mg_known_ticket(const char *path)
{
    const char *name;
    folder *d;
    entry *e;
    u32 r;
    if (!g_nroots || g_off || root_of(path) < 0) return 0;
    pthread_mutex_lock(&g_lock);
    /* (A file another process took away is made anew by what is about to be done with it, and that one has to be told: mg_known_is.) */
    looked(root_of(path));
    d = above(path, &name);
    e = d ? entry_of(d, name, hash_of(name, strlen(name))) : NULL;
    r = e ? e->changes : d ? NOT_HERE | d->serial : 0;
    pthread_mutex_unlock(&g_lock);
    return r;
}

static bool same(const mg_stat *a, const mg_stat *b)
{
    return a->id == b->id && a->size == b->size && a->mtime_ns == b->mtime_ns && a->is_dir == b->is_dir && a->read_only == b->read_only;
}

/* A file as an open of it found it, or made it: `flags` are the open's, `ticket` is of before it. */
void mg_known_is(const char *path, const mg_stat *st, int flags, u32 ticket)
{
    const char *name;
    folder *d;
    entry *e;
    bool made = (flags & MG_O_CREATE) != 0;        /* (it may have been: said so where nothing was known of it) */
    if (!g_nroots || g_off || root_of(path) < 0) return;
    pthread_mutex_lock(&g_lock);
    d = above(path, &name);
    if (d && !d->err && (e = entry_put(d, name, hash_of(name, strlen(name)))) != NULL) {
        if (e->changes ? e->state != UNSURE : !d->part && !d->reading) made = e->state == GONE;
        /* (Written by another thread since: how it was when it was opened is how it was.) */
        if ((e->changes ? e->changes : NOT_HERE | d->serial) != ticket) entry_set(d, e, ASK, st);
        else if (e->state != KNOWN || !same(&e->st, st)) entry_set(d, e, KNOWN, st);
        if (made) {
            touched(path);
            not_as_it_was(path);
        }
    } else if (d && d->err) not_as_it_was(d->path);
    if (made || (flags & MG_O_TRUNC)) counted(path);
    pthread_mutex_unlock(&g_lock);
}

/* A file that was written, at its close: what it is now, if it is still the one by that name. */
void mg_known_closed(const char *path, const mg_stat *st, u32 ticket)
{
    const char *name;
    folder *d;
    entry *e;
    if (!g_nroots || g_off || root_of(path) < 0) return;
    pthread_mutex_lock(&g_lock);
    d = above(path, &name);
    e = d ? entry_of(d, name, hash_of(name, strlen(name))) : NULL;
    if (e && e->state != GONE && e->st.id == st->id && e->changes == ticket) entry_set(d, e, KNOWN, st);
    counted(path);
    pthread_mutex_unlock(&g_lock);
}

/* (Of the writes into a file one after another the others are told of the first alone, and of its close: mg_known_closed.) */
void mg_known_ask(const char *path)
{
    const char *name;
    folder *d;
    entry *e = NULL;
    bool first = true;
    if (!g_nroots || g_off || root_of(path) < 0) return;
    pthread_mutex_lock(&g_lock);
    d = above(path, &name);
    if (d && !d->err && (e = entry_put(d, name, hash_of(name, strlen(name)))) != NULL) {
        first = e->state != ASK;
        entry_set(d, e, ASK, NULL);
    } else if (d) not_as_it_was(d->path);
    if (first) counted(path);
    pthread_mutex_unlock(&g_lock);
}

/* A change that was refused, or an open (then with the `ticket` of before it), for a reason that is not what is known: something of the path is not as it is kept here. */
void mg_known_refused(const char *path, int err, u32 ticket)
{
    const char *name;
    folder *d;
    entry *e;
    if (!g_nroots || g_off || root_of(path) < 0) return;
    pthread_mutex_lock(&g_lock);
    d = above(path, &name);
    e = d ? entry_of(d, name, hash_of(name, strlen(name))) : NULL;
    if (err == MG_E_NOENT) {
        if (e && e->state == KNOWN) entry_set(d, e, ASK, NULL);
        else if (e ? e->state == UNSURE && e->changes == ticket : d && !d->err && d->part && ticket == (NOT_HERE | d->serial)) {
            /* (Nothing was known of it, and now it is that there is none.) */
            if (!e) d->asked++;
            if ((e = entry_put(d, name, hash_of(name, strlen(name)))) != NULL) entry_set(d, e, GONE, NULL);
        }
    } else if (d && (err == MG_E_EXIST || err == MG_E_ISDIR || err == MG_E_NOTEMPTY) && (d->err || (e ? e->state == GONE : !d->part))) {
        not_as_it_was(d->path);        /* (there is something, and not by this process) */
    }
    pthread_mutex_unlock(&g_lock);
}

void mg_known_gone(const char *path)
{
    const char *name;
    folder *d;
    entry *e;
    bool file = false;
    if (!g_nroots || g_off || root_of(path) < 0) return;
    pthread_mutex_lock(&g_lock);
    d = above(path, &name);
    if (d && !d->err && (e = entry_put(d, name, hash_of(name, strlen(name)))) != NULL) {
        file = e->state == KNOWN && !e->st.is_dir;
        entry_set(d, e, GONE, NULL);
    }
    touched(path);
    if (!file) tree_drop(path);
    counted(path);
    pthread_mutex_unlock(&g_lock);
}

void mg_known_made_dir(const char *path)
{
    const char *name;
    folder *d;
    entry *e;
    int root;
    if (!g_nroots || g_off || root_of(path) < 0) return;
    pthread_mutex_lock(&g_lock);
    d = above(path, &name);
    if (d && !d->err && (e = entry_put(d, name, hash_of(name, strlen(name)))) != NULL) entry_set(d, e, ASK, NULL);
    else if (d) not_as_it_was(d->path);
    touched(path);
    tree_drop(path);
    /* (What is in it is known: nothing.) */
    root = root_of(path);
    if (root >= 0 && plain(path)) {
        const size_t len = strlen(path);
        folder *made = (folder *)calloc(1, sizeof(*made) + len);
        if (made) {
            memcpy(made->path, path, len);
            made->len = len;
            made->hash = hash_of(path, len);
            made->root = root;
            made->serial = ++g_said;
            made->at = mg_time_monotonic_ns();
            made->next = g_table[made->hash % BUCKETS];
            g_table[made->hash % BUCKETS] = made;
        }
    }
    counted(path);
    pthread_mutex_unlock(&g_lock);
}

void mg_known_moved(const char *from, const char *to)
{
    const char *name;
    folder *d;
    entry *e;
    mg_stat st;
    bool file = false;
    if (!g_nroots || g_off || (root_of(from) < 0 && root_of(to) < 0)) return;
    memset(&st, 0, sizeof(st));
    pthread_mutex_lock(&g_lock);
    d = above(from, &name);
    if (d && !d->err && (e = entry_put(d, name, hash_of(name, strlen(name)))) != NULL) {
        if (e->state == KNOWN && !e->st.is_dir) {
            file = true;
            st = e->st;
            st.ctime_ns = (i64)(mg_time_realtime_ns() / 1000000000ull) * 1000000000ll;
        }
        entry_set(d, e, GONE, NULL);
    }
    touched(from);
    /* (What was no file, or is not known to have been one, may have been a folder: all below it has another path now.) */
    if (!file) tree_drop(from);
    tree_drop(to);
    d = above(to, &name);
    if (d && !d->err && (e = entry_put(d, name, hash_of(name, strlen(name)))) != NULL) entry_set(d, e, file ? KNOWN : ASK, file ? &st : NULL);
    else if (d) not_as_it_was(d->path);
    touched(to);
    counted(from);
    counted(to);
    pthread_mutex_unlock(&g_lock);
}

/* The process is about to be copied (fork), with this lock held as the host's others are: without words the two share, neither knows of the other. */
pthread_mutex_t *mg_known_forking(void)
{
    if (g_nroots && !g_shared) g_off = true;
    return &g_lock;
}

/* In the copy: what a thread of the parent's was reading nobody reads here. `whole`: it was made with the lock held. */
void mg_known_copied(bool whole)
{
    pthread_mutex_init(&g_lock, NULL);
    pthread_cond_init(&g_read, NULL);
    memset(g_table, 0, sizeof(g_table));
    g_kept = 0;
    if (!whole) g_off = true;
}

bool mg_known_root(const char *path) { return g_nroots && !g_off && root_of(path) >= 0; }
#endif

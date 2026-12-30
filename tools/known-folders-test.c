/*
 * The folders BlackBerry 10's host knows by heart (src/host/mg_host_known.c), tried on Linux: threads of several processes make, write, rename and remove files and folders by
 * the steps mg_host_posix.c takes, others ask about them and open them all the while, and every so often, when nothing moves, each answer is compared with what the file system says.
 * Changes of one name are one after another (what an app does to one name from two threads at once is its own affair); questions are not kept from anything.
 *
 *   gcc -std=gnu99 -g -O1 -fsanitize=address,undefined -D__QNXNTO__ -D_GNU_SOURCE -Icore/src -Icore/src/host -Icore/include tools/known-folders-test.c core/src/host/mg_host_known.c -lpthread -lrt -o t    (or -fsanitize=thread)
 *   t <folder, a new one> [processes 2] [threads 4] [rounds 200] [seed] [read at the nth question; by lot]
 */
#include "mg_host_known.h"
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

/* ---------------------------------------------------------------- what the file needs of the host and of the core */

u64 mg_time_monotonic_ns(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (u64)t.tv_sec * 1000000000ull + (u64)t.tv_nsec; }
u64 mg_time_realtime_ns(void) { struct timespec t; clock_gettime(CLOCK_REALTIME, &t); return (u64)t.tv_sec * 1000000000ull + (u64)t.tv_nsec; }
char *mg_strdup(const char *s) { return strdup(s); }
char *mg_sprintf(const char *fmt, ...)
{
    va_list ap;
    char *r = NULL;
    va_start(ap, fmt);
    if (vasprintf(&r, fmt, ap) < 0) abort();
    va_end(ap);
    return r;
}
static u32 g_lists;
/* Now and then a thread stands still between what the system said and what is made of it: there the changes of others come in. */
static __thread u32 t_lot;
static int g_seldom = 5, g_long = 200;                  /* one time in so many, for up to so many us (MEGLER_STAND=1/500) */
static void stand(void)
{
    if (!t_lot) t_lot = (u32)(uintptr_t)&t_lot >> 4 | 1;
    t_lot = t_lot * 1103515245u + 12345u;
    if ((t_lot >> 16) % (u32)g_seldom == 0) usleep((t_lot >> 20) % (u32)g_long);
}
void mg_host_call_listed(const char *path, u64 began, u32 entries) { (void)path; (void)began; (void)entries; __sync_fetch_and_add(&g_lists, 1); }

static int err_of(int e) { return e == ENOENT ? MG_E_NOENT : e == ENOTDIR ? MG_E_NOTDIR : e == EEXIST ? MG_E_EXIST : e == ENOTEMPTY ? MG_E_NOTEMPTY : e == EISDIR ? MG_E_ISDIR : MG_E_IO; }
static void fill(const struct stat *s, mg_stat *st)
{
    memset(st, 0, sizeof(*st));
    st->is_dir = S_ISDIR(s->st_mode);
    st->size = st->is_dir ? 0 : (u64)s->st_size;
    st->id = (u64)s->st_ino;
    st->mtime_ns = (i64)s->st_mtime * 1000000000ll;
}
bool mg_raw_path_stat(const char *path, mg_stat *st, int *err)
{
    struct stat s;
    if (stat(path, &s) != 0) { if (err) *err = err_of(errno); return false; }
    fill(&s, st);
    return true;
}
int mg_qnx_dir_open(const char *path, bool foreign, int *err)
{
    const int f = open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    (void)foreign;
    if (f < 0 && err) *err = err_of(errno);
    return f;
}
void mg_qnx_dir_each(int dfd, const char *path, bool foreign, mg_qnx_entry_fn fn, void *ctx)
{
    DIR *d = fdopendir(dup(dfd));
    struct dirent *e;
    (void)path; (void)foreign;
    while (d && (e = readdir(d)) != NULL) {
        struct stat s;
        mg_stat st;
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        if (fstatat(dfd, e->d_name, &s, 0) != 0) continue;
        fill(&s, &st);
        if (!fn(e->d_name, &st, ctx)) break;
    }
    if (d) closedir(d);
}

/* ---------------------------------------------------------------- mg_host_posix.c's steps */

typedef struct file { int fd, slot; char *written; bool dirty; } file;
enum { SLOTS = 64 };
static file *g_open[SLOTS];
static pthread_mutex_t g_open_lock = PTHREAD_MUTEX_INITIALIZER;

static bool path_stat(const char *path, mg_stat *st, int *err)
{
    u32 ticket = 0;
    const int known = mg_known_stat(path, st, err, &ticket);
    int e = 0;
    if (known >= 0) return known == 1;
    const bool is = mg_raw_path_stat(path, st, &e);
    stand();
    if (!is) {
        if (err) *err = e;
        mg_known_told(path, ticket, false, NULL, e);
        return false;
    }
    mg_known_told(path, ticket, true, st, 0);
    return true;
}

static file *file_open(const char *path, int flags, int *err)
{
    int o = (flags & MG_O_WRITE) ? O_RDWR : O_RDONLY, fd, i;
    bool heard = false;
    mg_stat st;
    u32 ticket = 0;
    file *f;
    if (!(flags & (MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC))) {
        const int why = mg_known_open(path);
        if (why != MG_E_OK) { *err = why; return NULL; }
    }
    if (!(flags & (MG_O_CREATE | MG_O_TRUNC))) heard = mg_known_here(path, &st, &ticket) && !st.is_dir && st.size && st.id;
    if ((flags & MG_O_WRITE) && !(flags & MG_O_CREATE)) {
        const int why = mg_known_open(path);
        if (why != MG_E_OK) { *err = why; return NULL; }
    }
    if (!heard) ticket = mg_known_ticket(path);
    if (flags & MG_O_CREATE) o |= O_CREAT;
    if (flags & MG_O_TRUNC) o |= O_TRUNC;
    fd = open(path, o | O_CLOEXEC, 0666);
    if (fd < 0) *err = err_of(errno);
    stand();
    if (fd < 0) {
        mg_known_refused(path, *err, ticket);
        return NULL;
    }
    if (heard && mg_known_ticket(path) != ticket) heard = false;
    if (!heard) {
        struct stat s;
        if (fstat(fd, &s) != 0) abort();
        if (S_ISDIR(s.st_mode)) { close(fd); *err = MG_E_ISDIR; return NULL; }
        fill(&s, &st);
        mg_known_is(path, &st, flags, ticket);
    }
    f = (file *)calloc(1, sizeof(*f));
    f->fd = fd;
    f->slot = -1;
    if (flags & MG_O_WRITE) {
        f->written = strdup(path);
        pthread_mutex_lock(&g_open_lock);
        for (i = 0; i < SLOTS && g_open[i]; i++) {}
        if (i == SLOTS) abort();
        g_open[f->slot = i] = f;
        pthread_mutex_unlock(&g_open_lock);
    }
    return f;
}
static void file_write(file *f, int n)
{
    char b[600];
    memset(b, 'x', sizeof(b));
    if (write(f->fd, b, (size_t)n) != n) abort();
    stand();
    pthread_mutex_lock(&g_open_lock);
    f->dirty = true;
    mg_known_ask(f->written);
    pthread_mutex_unlock(&g_open_lock);
}
static void file_close(file *f)
{
    if (f->written) {
        pthread_mutex_lock(&g_open_lock);
        g_open[f->slot] = NULL;
        pthread_mutex_unlock(&g_open_lock);
    }
    if (f->written && f->dirty) {
        struct stat s;
        mg_stat now;
        const u32 ticket = mg_known_ticket(f->written);
        if (fstat(f->fd, &s) != 0) abort();
        fill(&s, &now);
        close(f->fd);
        stand();
        mg_known_closed(f->written, &now, ticket);
    } else close(f->fd);
    free(f->written);
    free(f);
}
static void moved(const char *from, const char *to)
{
    int i;
    const size_t n = strlen(from);
    pthread_mutex_lock(&g_open_lock);
    for (i = 0; i < SLOTS; i++) {
        file *f = g_open[i];
        if (!f || strncmp(f->written, from, n) != 0 || (f->written[n] && f->written[n] != '/')) continue;
        char *now = mg_sprintf("%s%s", to, f->written + n);
        free(f->written);
        f->written = now;
    }
    pthread_mutex_unlock(&g_open_lock);
}
static bool path_rename(const char *from, const char *to)
{
    if (rename(from, to) != 0) {
        const int e = err_of(errno);
        mg_known_refused(from, e, 0);
        mg_known_refused(to, e, 0);
        return false;
    }
    moved(from, to);
    mg_known_moved(from, to);
    return true;
}
static bool did(const char *path, int r)
{
    const int e = r ? err_of(errno) : 0;
    if (r) mg_known_refused(path, e, 0);
    else mg_known_gone(path);
    return !r;
}
static bool path_mkdir(const char *path)
{
    if (mkdir(path, 0777) != 0) { mg_known_refused(path, err_of(errno), 0); return false; }
    mg_known_made_dir(path);
    return true;
}

/* ---------------------------------------------------------------- the trial */

enum { DIRS = 5, FILES = 24, NAMES = 40 };            /* (of each folder's names two thirds are ever made) */
typedef struct both {                                  /* what the processes share */
    pthread_rwlock_t tree;                             /* a folder's change against all that is done in it */
    pthread_mutex_t name[DIRS][NAMES];
    pthread_barrier_t stop, go;
    volatile u32 wrong, did[8], asked;
} both;
static both *B;
static char g_top[500];
static int g_procs = 2, g_threads = 4, g_rounds = 200, g_me, g_at;
static u32 g_seed = 1;

static char *dir_path(int d) { return d >= 3 ? mg_sprintf("%s/d%d/in%d", g_top, d - 3, d) : mg_sprintf("%s/d%d", g_top, d); }
static char *name_path(int d, int n) { char *p = dir_path(d), *r = mg_sprintf("%s/n%d", p, n); free(p); return r; }
static u32 lot(u32 *s) { *s ^= *s << 13; *s ^= *s >> 17; *s ^= *s << 5; return *s; }

static void wrong(const char *what, const char *path) { if (__sync_fetch_and_add(&B->wrong, 1) < 12) printf("  WRONG in process %d: %s %s\n", g_me, what, path); }

static void change(u32 *s)
{
    const int d = (int)(lot(s) % DIRS), n = (int)(lot(s) % FILES), d2 = (int)(lot(s) % DIRS), n2 = (int)(lot(s) % FILES), kind = (int)(lot(s) % 16);
    char *a = name_path(d, n), *b = name_path(d2, n2);
    int err = 0;
    if (kind == 15) {                                   /* a folder made or taken away, or moved to and fro */
        char *p = dir_path(d);
        pthread_rwlock_wrlock(&B->tree);
        if (lot(s) % 3) {
            struct stat is;
            if (stat(p, &is) != 0) path_mkdir(p);
            else if (lot(s) % 2) did(p, rmdir(p));      /* (mostly refused: there is something in it) */
            else {
                char *q = mg_sprintf("%s-away", p);
                if (path_rename(p, q) && !path_rename(q, p)) abort();
                free(q);
            }
        } else {                                        /* all of one gone */
            int k;
            for (k = 0; k < FILES; k++) { char *f = name_path(d, k); did(f, unlink(f)); free(f); }
            did(p, rmdir(p));
        }
        pthread_rwlock_unlock(&B->tree);
        __sync_fetch_and_add(&B->did[0], 1);
        free(p);
    } else {
        pthread_rwlock_rdlock(&B->tree);
        if (d * NAMES + n <= d2 * NAMES + n2) { pthread_mutex_lock(&B->name[d][n]); if (d != d2 || n != n2) pthread_mutex_lock(&B->name[d2][n2]); }
        else { pthread_mutex_lock(&B->name[d2][n2]); pthread_mutex_lock(&B->name[d][n]); }
        if (kind < 6) {
            file *f = file_open(a, MG_O_READ | MG_O_WRITE | MG_O_CREATE | (kind < 3 ? MG_O_TRUNC : 0), &err);
            if (f) {
                int k;
                for (k = (int)(lot(s) % 4); k > 0; k--) file_write(f, 1 + (int)(lot(s) % 500));
                file_close(f);
                __sync_fetch_and_add(&B->did[1], 1);
            }
        } else if (kind < 9) { if (did(a, unlink(a))) __sync_fetch_and_add(&B->did[2], 1); }
        else if (kind < 12) { if ((d != d2 || n != n2) && path_rename(a, b)) __sync_fetch_and_add(&B->did[3], 1); }
        else if (kind < 14) {                           /* renamed while it is written */
            file *f = file_open(a, MG_O_READ | MG_O_WRITE, &err);
            if (f) {
                file_write(f, 7);
                if ((d != d2 || n != n2) && path_rename(a, b)) __sync_fetch_and_add(&B->did[4], 1);
                file_write(f, 9);
                file_close(f);
            }
        } else {                                        /* removed while it is open, and another made */
            file *f = file_open(a, MG_O_READ | MG_O_WRITE, &err);
            if (f) {
                file_write(f, 3);
                if (!did(a, unlink(a))) abort();
                file *g = file_open(a, MG_O_READ | MG_O_WRITE | MG_O_CREATE, &err);
                if (g) { file_write(g, 11); file_close(g); __sync_fetch_and_add(&B->did[5], 1); }
                file_close(f);
            }
        }
        pthread_mutex_unlock(&B->name[d][n]);
        if (d != d2 || n != n2) pthread_mutex_unlock(&B->name[d2][n2]);
        pthread_rwlock_unlock(&B->tree);
    }
    free(a);
    free(b);
}

static void count_it(const char *name, const mg_stat *st, void *user) { (void)st; if (strcmp(name, ".")) ++*(int *)user; }

static void ask(u32 *s)
{
    char *a = name_path((int)(lot(s) % DIRS), (int)(lot(s) % NAMES));
    mg_stat st;
    int err = 0;
    const u32 k = lot(s) % 16;
    if (k < 11) path_stat(a, &st, &err);
    else if (k < 14) { file *f = file_open(a, MG_O_READ, &err); if (f) file_close(f); }
    else {
        char *p = dir_path((int)(lot(s) % DIRS));
        if (k == 14) path_stat(p, &st, &err);
        else { int n = 0; mg_known_list(p, true, count_it, &n, &err); }
        free(p);
    }
    __sync_fetch_and_add(&B->asked, 1);
    free(a);
}

/* When nothing moves: every answer as the file system's. */
static void compare(u32 *s)
{
    int i;
    for (i = 0; i < 60; i++) {
        const int d = (int)(lot(s) % DIRS), n = (int)(lot(s) % (NAMES + 1));
        char *a = n == NAMES ? dir_path(d) : name_path(d, n);
        mg_stat st, is;
        int err = 0, why = 0;
        const bool there = mg_raw_path_stat(a, &is, &why);
        if (n < NAMES && lot(s) % 2) {
            file *f = file_open(a, MG_O_READ, &err);
            if ((f != NULL) != there) wrong(there ? "it does not open:" : "it opens:", a);
            if (f) file_close(f);
        }
        const bool here = path_stat(a, &st, &err);
        if (here != there) wrong(here ? "it is said to be there:" : "it is said not to be there:", a);
        else if (here && (st.is_dir != is.is_dir || st.id != is.id || (!st.is_dir && st.size != is.size))) wrong("another file, or another size:", a);
        else if (!here && err != why && !(err == MG_E_NOENT && why == MG_E_NOTDIR)) wrong("another reason:", a);
        if (n < NAMES) {
            file *f = file_open(a, MG_O_READ, &err);
            if ((f != NULL) != there) wrong(there ? "it does not open:" : "it opens:", a);
            if (f) file_close(f);
        } else {
            int has = 0, sys = 0, r = mg_known_list(a, false, count_it, &has, &err);
            DIR *dir = opendir(a);
            struct dirent *e;
            while (dir && (e = readdir(dir)) != NULL) sys += strcmp(e->d_name, ".") && strcmp(e->d_name, "..");
            if (r >= 0 && ((r == 1) != (dir != NULL) || has != sys)) wrong("another list:", a);
            if (dir) closedir(dir);
        }
        free(a);
    }
}

/* (Rounds of a few changes alone: what one of them left undone the next ones would hide.) */
static const int g_brief[3] = { 0, 1, 2 };

static void *thread(void *arg)
{
    const int me = (int)(intptr_t)arg;
    u32 s = g_seed * 2654435761u + (u32)(g_me * 97 + me + 1) * 7919u;
    int r, i;
    for (r = 0; r < g_rounds; r++) {
        const int n = g_brief[r % 3] ? 1 + (int)(g_brief[r % 3] + (int)(lot(&s) % 4)) : 20 + (int)(lot(&s) % 200);
        for (i = 0; i < n; i++) {
            if (me % 2 ? lot(&s) % 8 == 0 : lot(&s) % 3 != 0) change(&s);
            else ask(&s);
        }
        pthread_barrier_wait(&B->stop);
        compare(&s);
        pthread_barrier_wait(&B->go);
    }
    return NULL;
}

/*
 * Answers that come late, one step after another: what one thread was told of a file before another changed it, and the folder's record went and was made again meanwhile. By threads
 * it takes a day to meet these.
 */
static void is_now(const char *what, const char *path)
{
    mg_stat st, is;
    int err = 0, why = 0, k;
    for (k = 0; k < 2; k++) {
        const bool here = path_stat(path, &st, &err), there = mg_raw_path_stat(path, &is, &why);
        if (here != there || (here && (st.id != is.id || st.size != is.size))) wrong(what, path);
    }
}
static void put(const char *path, int n)
{
    int err;
    file *f = file_open(path, MG_O_READ | MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC, &err);
    if (!f) abort();
    file_write(f, n);
    file_close(f);
}
static void begun_again(const char *dir, const char *other, bool again)
{
    char *q;
    mg_stat st;
    int err;
    if (!again) return;
    q = mg_sprintf("%s-away", dir);
    if (!path_rename(dir, q) || !path_rename(q, dir)) abort();
    path_stat(other, &st, &err);
    free(q);
}
static void late(void)
{
    char *dir = mg_sprintf("%s/late", g_top), *a = mg_sprintf("%s/a", dir), *b = mg_sprintf("%s/b", dir);
    mg_stat was, st;
    int err = 0, again;
    u32 t1, t2;
    if (!path_mkdir(dir)) abort();
    for (again = 0; again < 2; again++) {
        /* a stat's answer, the file written meanwhile */
        put(a, 3); begun_again(dir, b, true);
        if (mg_known_stat(a, &st, &err, &t1) >= 0 || !mg_raw_path_stat(a, &was, &err)) wrong("(the trial is none: it was known)", a);
        put(a, 10); begun_again(dir, b, again);
        if (mg_known_stat(a, &st, &err, &t2) < 0) { mg_known_told(a, t1, true, &was, 0); mg_raw_path_stat(a, &st, &err); mg_known_told(a, t2, true, &st, 0); }
        else mg_known_told(a, t1, true, &was, 0);
        is_now("a late answer was taken for a later one:", a);
        /* the same of one that is being written */
        begun_again(dir, b, true);
        {
            file *f = file_open(a, MG_O_READ | MG_O_WRITE, &err);
            if (mg_known_stat(a, &st, &err, &t1) < 0) wrong("(the trial is none: an open does not tell)", a);
            file_write(f, 5);
            if (mg_known_stat(a, &st, &err, &t1) >= 0 || !mg_raw_path_stat(a, &was, &err)) wrong("(the trial is none: it was known as it was written)", a);
            file_write(f, 6);
            begun_again(dir, b, again);
            mg_known_told(a, t1, true, &was, 0);
            is_now("a late answer of a file that is written:", a);
            file_close(f);
            is_now("... and once it is closed:", a);
        }
        /* a stat's that there is none, the file made meanwhile */
        did(a, unlink(a)); begun_again(dir, b, true);
        if (mg_known_stat(a, &st, &err, &t1) >= 0) wrong("(the trial is none: it was known not to be)", a);
        put(a, 4); begun_again(dir, b, again);
        mg_known_told(a, t1, false, NULL, MG_E_NOENT);
        is_now("a late answer that there is none:", a);
        /* an open's, the file taken away meanwhile, or another made by its name */
        begun_again(dir, b, true);
        t1 = mg_known_ticket(a);
        if (!mg_raw_path_stat(a, &was, &err)) abort();
        did(a, unlink(a)); begun_again(dir, b, again);
        mg_known_is(a, &was, MG_O_READ, t1);
        is_now("a late open of a file that is gone:", a);
        put(a, 8); begun_again(dir, b, true);
        t1 = mg_known_ticket(a);
        if (!mg_raw_path_stat(a, &was, &err)) abort();
        put(a, 9); begun_again(dir, b, again);
        mg_known_is(a, &was, MG_O_READ, t1);
        is_now("a late open of a file written since:", a);
        /* an open that found none, one made meanwhile */
        did(a, unlink(a)); begun_again(dir, b, true);
        t1 = mg_known_ticket(a);
        put(a, 12); begun_again(dir, b, again);
        mg_known_refused(a, MG_E_NOENT, t1);
        is_now("a late open that found none:", a);
        did(a, unlink(a));
    }
    /* a folder that is not there, then made: what was asked in it before */
    {
        char *in = mg_sprintf("%s/in", dir), *c = mg_sprintf("%s/in/c", dir);
        is_now("in a folder that is not there:", c);
        is_now("a folder that is not there:", in);
        is_now("in a folder that is known not to be there:", c);
        path_mkdir(in);
        put(c, 2);
        is_now("in a folder just made:", c);
        did(c, unlink(c));
        did(in, rmdir(in));
        is_now("in a folder just taken away:", c);
        free(in); free(c);
    }
    did(dir, rmdir(dir));
    free(dir); free(a); free(b);
}

static int process(void)
{
    pthread_t t[32];
    int i;
    u32 answered, listed;
    for (i = 0; i < g_threads; i++) pthread_create(&t[i], NULL, thread, (void *)(intptr_t)i);
    for (i = 0; i < g_threads; i++) pthread_join(t[i], NULL);
    mg_path_known_counts(&answered, &listed);
    printf("  process %d: %u answered from here, %u folders read\n", g_me, (unsigned)answered, (unsigned)listed);
    return 0;
}

int main(int c, char **v)
{
    pthread_mutexattr_t ma;
    pthread_rwlockattr_t ra;
    pthread_barrierattr_t ba;
    pid_t pid[8];
    int i, k, bad = 0;
    if (c < 2) return 2;
    if (getenv("MEGLER_STAND")) sscanf(getenv("MEGLER_STAND"), "%d/%d", &g_seldom, &g_long);
    snprintf(g_top, sizeof(g_top), "%s", v[1]);
    if (c > 2) g_procs = atoi(v[2]);
    if (c > 3) g_threads = atoi(v[3]);
    if (c > 4) g_rounds = atoi(v[4]);
    if (c > 5) g_seed = (u32)strtoul(v[5], NULL, 10);
    { u32 s = g_seed * 77777u + 1; g_at = c > 6 ? atoi(v[6]) : (int)(lot(&s) % 24); }
    mg_path_known(g_top, 60000);
    B = (both *)mmap(NULL, sizeof(*B), PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    pthread_mutexattr_init(&ma); pthread_mutexattr_setpshared(&ma, PTHREAD_PROCESS_SHARED);
    pthread_rwlockattr_init(&ra); pthread_rwlockattr_setpshared(&ra, PTHREAD_PROCESS_SHARED);
    pthread_barrierattr_init(&ba); pthread_barrierattr_setpshared(&ba, PTHREAD_PROCESS_SHARED);
    pthread_rwlock_init(&B->tree, &ra);
    for (i = 0; i < DIRS; i++) for (k = 0; k < NAMES; k++) pthread_mutex_init(&B->name[i][k], &ma);
    pthread_barrier_init(&B->stop, &ba, (unsigned)(g_procs * g_threads));
    pthread_barrier_init(&B->go, &ba, (unsigned)(g_procs * g_threads));
    mg_path_known_at(1000);
    late();
    mg_path_known_at((u32)g_at);
    fflush(stdout);
    for (i = 1; i < g_procs; i++) {
        pthread_mutex_t *l = mg_known_forking();
        pthread_mutex_lock(l);
        if ((pid[i] = fork()) == 0) { mg_known_copied(true); g_me = i; process(); fflush(stdout); _exit(0); }
        pthread_mutex_unlock(l);
    }
    process();
    for (i = 1; i < g_procs; i++) { int st; waitpid(pid[i], &st, 0); if (st) bad = 1; }
    printf("%d processes of %d threads, %d rounds, seed %u, read at question %d: folders %u, written %u, removed %u, renamed %u, renamed open %u, made anew %u; %u questions; %u wrong%s\n", g_procs, g_threads,
           g_rounds, (unsigned)g_seed, g_at, B->did[0], B->did[1], B->did[2], B->did[3], B->did[4], B->did[5], B->asked, B->wrong, bad ? "; a process ended badly" : "");
    return B->wrong || bad;
}

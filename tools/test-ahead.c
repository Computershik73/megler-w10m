/*
 * The reading ahead of files (core/src/host/mg_file_ahead.h) on a PC: what is read is what the file has, whatever the sizes and places of the reads, while somebody writes
 * into it, as files are closed with a piece of theirs being read, and in a copy of the process; and a file read from one end to the other waits for the disk or for the one
 * who works on it, not for the two in turn.
 *
 *   gcc -std=gnu11 -O1 -g -pthread [-fsanitize=address,undefined | thread] -Icore/src -Icore/include -o test-ahead tools/test-ahead.c && ./test-ahead [a folder]
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

typedef uint8_t u8;
typedef uint32_t u32;
typedef uint64_t u64;
typedef int32_t i32;
typedef int64_t i64;
#define MG_PAGE 4096
#define MG_HOSTCB
#define BEFORE_SYSTEM_WRITE(p, n) do { (void)(p); (void)(n); } while (0)

static int g_checks, g_failed;
#define CHECK(x, ...) do { __atomic_add_fetch(&g_checks, 1, __ATOMIC_RELAXED); if (!(x)) { if (__atomic_add_fetch(&g_failed, 1, __ATOMIC_RELAXED) <= 20) { printf("FAILED line %d: ", __LINE__); printf(__VA_ARGS__); printf("\n"); } } } while (0)

static volatile i64 g_later_ns;            /* the clock put on */
static u64 real_ns(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (u64)t.tv_sec * 1000000000ull + (u64)t.tv_nsec;
}
static u64 mg_time_monotonic_ns(void) { return real_ns() + (u64)__atomic_load_n(&g_later_ns, __ATOMIC_RELAXED); }
static i32 mg_atomic_add(volatile i32 *p, i32 n) { return __sync_fetch_and_add(p, n); }

typedef struct mg_thread { pthread_t t; } mg_thread;
static bool g_no_thread;                   /* (none to be had) */
typedef struct start { void (*fn)(void *); void *arg; } start;
static void *started(void *p) { start s = *(start *)p; free(p); s.fn(s.arg); return NULL; }
static mg_thread *mg_thread_start(void (*fn)(void *), void *arg, size_t stack, const char *name)
{
    mg_thread *t;
    start *s;
    (void)stack; (void)name;
    if (g_no_thread) return NULL;
    t = malloc(sizeof(*t));
    s = malloc(sizeof(*s));
    s->fn = fn;
    s->arg = arg;
    if (pthread_create(&t->t, NULL, started, s)) { free(t); free(s); return NULL; }
    return t;
}
static void mg_thread_detach(mg_thread *t) { pthread_detach(t->t); free(t); }
static void touch_new(void *p, size_t n) { size_t at; for (at = 0; at < n; at += MG_PAGE) ((volatile u8 *)p)[at] = 0; }
static u32 g_copies;

/* The disk: how long a read takes, how many there were and of how many bytes; one that fails, and one that gives less than was asked for. */
static volatile i64 g_disk_ns_kb, g_reads, g_read_bytes;
static volatile int g_fail_after = -1, g_short;
static ssize_t disk(int fd, void *to, size_t n, off_t at)
{
    ssize_t r;
    __atomic_add_fetch(&g_reads, 1, __ATOMIC_RELAXED);
    if (__atomic_load_n(&g_fail_after, __ATOMIC_RELAXED) >= 0 && __atomic_sub_fetch(&g_fail_after, 1, __ATOMIC_RELAXED) < 0) { errno = EIO; return -1; }
    if (g_short && n > 70000) n = 70000;
    r = pread(fd, to, n, at);
    if (r > 0) __atomic_add_fetch(&g_read_bytes, r, __ATOMIC_RELAXED);
    if (g_disk_ns_kb && r > 0) {
        const u64 until = real_ns() + (u64)g_disk_ns_kb * (u64)r / 1024;
        struct timespec t = { 0, 0 };
        u64 now;
        while ((now = real_ns()) < until) { t.tv_nsec = (long)(until - now > 200000 ? until - now - 100000 : 0); if (t.tv_nsec) nanosleep(&t, NULL); }
    }
    return r;
}
#define AHEAD_PREAD disk
#include "host/mg_file_ahead.h"

/* A file as mg_host_posix.c has it: its descriptor, its place, the lock that is its. */
typedef struct file { int fd; u64 at; pthread_mutex_t lock; volatile u32 *writes; file_ahead ahead; } file;
static volatile u32 g_no_writes;
static file *file_open(const char *path, volatile u32 *writes)
{
    file *f = calloc(1, sizeof(*f));
    f->fd = open(path, O_RDONLY | O_CLOEXEC);
    pthread_mutex_init(&f->lock, NULL);
    f->writes = writes ? writes : &g_no_writes;
    return f;
}
static void file_close(file *f)
{
    ahead_gone(&f->ahead);
    CHECK(close(f->fd) == 0, "close: %s", strerror(errno));
    memset(f, 0xEE, sizeof(*f));
    free(f);
}
static i64 file_read(file *f, void *buf, u32 n, u64 at)
{
    i64 got = -1;
    if (n && n <= AHEAD_MOST) {
        const u32 writes = __atomic_load_n(f->writes, __ATOMIC_SEQ_CST);
        pthread_mutex_lock(&f->lock);
        got = ahead_from(&f->ahead, f->fd, buf, n, at, writes);
        pthread_mutex_unlock(&f->lock);
    }
    return got >= 0 ? got : pread(f->fd, buf, n, (off_t)at);
}

static u8 byte_at(u64 at, u32 version) { const u32 x = ((u32)at + version * 7919u) * 2654435761u; return (u8)(x >> 24 ^ at >> 13); }
static void file_make(const char *path, size_t size)
{
    u8 *b = malloc(size + 1);
    size_t i;
    int fd = open(path, O_CREAT | O_TRUNC | O_WRONLY, 0600);
    for (i = 0; i < size; i++) b[i] = byte_at(i, 0);
    CHECK(write(fd, b, size) == (ssize_t)size, "write");
    close(fd);
    free(b);
}
static bool same(const u8 *b, i64 n, u64 at)
{
    i64 i;
    for (i = 0; i < n; i++) if (b[i] != byte_at(at + (u64)i, 0)) { printf("byte %llu\n", (unsigned long long)(at + (u64)i)); return false; }
    return true;
}
static u32 rnd(u32 *s) { *s = *s * 1103515245u + 12345u; return *s >> 8; }

static char g_dir[300];
static const char *in(const char *name) { static __thread char p[2][400]; static __thread int k; k ^= 1; snprintf(p[k], sizeof(p[k]), "%s/%s", g_dir, name); return p[k]; }

static void read_through(const char *path, size_t size, u32 n, u64 from)
{
    file *f = file_open(path, NULL);
    u8 *b = malloc(n + 8);
    u64 at = from;
    int ends = 0;
    for (;;) {
        const i64 want = at >= size ? 0 : size - at < n ? (i64)(size - at) : n;
        i64 r;
        memset(b + n, 0xA5, 8);
        r = file_read(f, b, n, at);
        CHECK(r == want, "%zu bytes, reads of %u: %lld at %llu, not %lld", size, n, (long long)r, (unsigned long long)at, (long long)want);
        CHECK(b[n] == 0xA5 && b[n + 7] == 0xA5, "past the buffer");
        if (r != want) break;
        CHECK(same(b, r, at), "%zu bytes, reads of %u at %llu", size, n, (unsigned long long)at);
        at += (u64)r;
        if (!r && ++ends == 2) break;
    }
    file_close(f);
    free(b);
}

static void sizes(void)
{
    static const size_t files[] = { 0, 1, 8191, 8192, 8193, 40960, 106496, 237568, 499712, 499713, 761856, 1024000, 3000001 };
    static const u32 reads[] = { 1000, 4096, 5000, 8191, 8192, 8193, 12288, 16384, 40000, 65536, 65537, 200000 };
    size_t i, k;
    for (i = 0; i < sizeof(files) / sizeof(files[0]); i++) {
        file_make(in("sizes"), files[i]);
        for (k = 0; k < sizeof(reads) / sizeof(reads[0]); k++) read_through(in("sizes"), files[i], reads[k], k & 1 ? 0 : 3);
    }
    read_through(in("sizes"), 3000001, 7, 2999000);
}

/* Reads here and there, runs of them, back and forth, of a file whose reads fail now and then too. */
static void places(void)
{
    const size_t size = 6000000;
    u32 seed = 7, round, pick;
    u8 *b = malloc(AHEAD_MOST);
    file *f;
    file_make(in("places"), size);
    f = file_open(in("places"), NULL);
    for (round = 0; round < 1200; round++) {
        u64 at = ((u64)rnd(&seed) << 8 | rnd(&seed) % 256) % (size + 20000);
        const u32 n = (pick = rnd(&seed) % 4) == 0 ? 1 + rnd(&seed) % 64 : pick == 1 ? 8192 : pick == 2 ? 1 + rnd(&seed) % 8192 : 1 + rnd(&seed) % AHEAD_MOST;
        u32 k = rnd(&seed) % 3 ? 1 + rnd(&seed) % 6 : 1 + rnd(&seed) % 200;
        if (rnd(&seed) % 9 == 0) __atomic_store_n(&g_fail_after, (int)(rnd(&seed) % 6), __ATOMIC_RELAXED);
        if (rnd(&seed) % 40 == 0) __atomic_add_fetch(&g_later_ns, 400000000, __ATOMIC_RELAXED);
        while (k--) {
            const i64 want = at >= size ? 0 : size - at < n ? (i64)(size - at) : n, r = file_read(f, b, n, at);
            CHECK(r == want && same(b, r, at), "%u bytes at %llu: %lld", n, (unsigned long long)at, (long long)r);
            at += (u64)want;
        }
        if (rnd(&seed) % 5 == 0) __atomic_store_n(&g_fail_after, -1, __ATOMIC_RELAXED);
    }
    __atomic_store_n(&g_fail_after, -1, __ATOMIC_RELAXED);
    file_close(f);
    free(b);
}

/* A disk that gives less than was asked for in the middle of a file: no end of it. */
static void in_parts(void)
{
    file_make(in("parts"), 2000003);
    g_short = 1;
    read_through(in("parts"), 2000003, 8192, 0);
    read_through(in("parts"), 2000003, 5000, 1);
    g_short = 0;
}

/* Written while it is read: what a read begun after a write had ended gives is what was written, or later. */
static volatile u32 g_version, g_writes;
static volatile bool g_stop;
enum { CELL = 512, CELLS = 4000 };
static void *writer(void *arg)
{
    const int fd = open((char *)arg, O_WRONLY);
    u32 b[CELL / 4], v, i, k;
    for (v = 1; !__atomic_load_n(&g_stop, __ATOMIC_RELAXED); v++) {
        for (k = 0; k < CELLS; k++) {
            for (i = 0; i < CELL / 4; i++) b[i] = v;
            CHECK(pwrite(fd, b, CELL, (off_t)k * CELL) == CELL, "pwrite");
        }
        __atomic_add_fetch(&g_writes, 1, __ATOMIC_SEQ_CST);          /* (as mg_known_written: once it is in the file) */
        __atomic_store_n(&g_version, v, __ATOMIC_SEQ_CST);
        usleep(v % 7 * 700);
    }
    close(fd);
    free(arg);
    return NULL;
}
static void written(void)
{
    pthread_t w;
    file *f;
    u32 *b = malloc(8192), seed = 3;
    int turn;
    file_make(in("written"), CELL * CELLS);
    { int fd = open(in("written"), O_WRONLY); u8 *z = calloc(CELLS, CELL); CHECK(write(fd, z, CELL * CELLS) == CELL * CELLS, "write"); close(fd); free(z); }
    g_stop = false;
    pthread_create(&w, NULL, writer, strdup(in("written")));
    f = file_open(in("written"), &g_writes);
    for (turn = 0; turn < 60; turn++) {
        u64 at = (u64)(rnd(&seed) % 40) * CELL;
        for (; at < CELL * CELLS; at += 8192) {
            const u32 least = __atomic_load_n(&g_version, __ATOMIC_SEQ_CST);
            const i64 r = file_read(f, b, 8192, at);
            i64 i;
            u32 old = 0;
            for (i = 0; i < r / 4; i += CELL / 4) if (b[i] < least) old++;
            CHECK(!old, "%u cells at %llu are older than %u", old, (unsigned long long)at, least);
        }
    }
    __atomic_store_n(&g_stop, true, __ATOMIC_RELAXED);
    pthread_join(w, NULL);
    file_close(f);
    free(b);
}

/* Written by somebody who is known here, after the next piece was read; and read on, or again from the beginning, or from a piece of 64 KB that ends where that one begins. */
static void known(void)
{
    enum { SIZE = 2000000 };
    u8 *b = malloc(8192), *whole = malloc(SIZE);
    int turn, fd, i;
    volatile u32 writes = 0;
    for (turn = 0; turn < 24; turn++) {
        u64 at = 0;
        const u64 stop = 8192 * (u64)(26 + turn);
        file *f;
        file_make(in("known"), SIZE);
        f = file_open(in("known"), &writes);
        for (; at < stop; at += 8192) CHECK(file_read(f, b, 8192, at) == 8192 && same(b, 8192, at), "before");
        usleep(2000);                          /* (the next piece is here) */
        memset(whole, turn + 1, SIZE);
        fd = open(in("known"), O_WRONLY);
        CHECK(write(fd, whole, SIZE) == SIZE, "write");
        close(fd);
        writes++;
        CHECK(turn < 4 || f->ahead.next_at == 499712, "the next piece is at %llu", (unsigned long long)f->ahead.next_at);
        if (turn % 3 == 2) CHECK(file_read(f, b, 8192, 1900000) == 8192, "elsewhere");         /* (pieces of 64 KB again) */
        for (at = turn % 3 == 0 ? at : turn % 3 == 1 ? 0 : 499712 - 65536; at < SIZE; at += 8192) {
            const i64 r = file_read(f, b, 8192, at);
            for (i = 0; i < r && b[i] == turn + 1; i++) { }
            CHECK(r > 0 && i == r, "turn %d: %lld at %llu, of before from byte %d", turn, (long long)r, (unsigned long long)at, i);
        }
        file_close(f);
    }
    free(b);
    free(whole);
}

/* Read on from pieces of 64 KB again after a read elsewhere, one of which ends where the next piece begins, that is there still: no end of the file behind that. So a table of a
   database is read, page after page and now and then one somewhere else. */
static void back(void)
{
    enum { SIZE = 3000000, BEGINS = 499712 };
    u8 *b = malloc(8192);
    int pieces, wait;
    for (pieces = 1; pieces <= 4; pieces++)
        for (wait = 0; wait < 2; wait++) {
            u64 at = 0;
            file *f;
            file_make(in("back"), SIZE);
            f = file_open(in("back"), NULL);
            for (; at < 8192 * 31; at += 8192) CHECK(file_read(f, b, 8192, at) == 8192 && same(b, 8192, at), "before");
            CHECK(f->ahead.next_at == BEGINS, "the next piece is at %llu", (unsigned long long)f->ahead.next_at);
            if (wait) usleep(2000);
            CHECK(file_read(f, b, 4096, 2500000) == 4096 && same(b, 4096, 2500000), "elsewhere");
            for (at = BEGINS - 65536 * (u64)pieces; at < SIZE; at += 4096) {
                const i64 want = SIZE - at < 4096 ? (i64)(SIZE - at) : 4096, r = file_read(f, b, 4096, at);
                CHECK(r == want && same(b, r, at), "%d pieces back: %lld at %llu", pieces, (long long)r, (unsigned long long)at);
            }
            file_close(f);
        }
    free(b);
}

/* A file that is written between its reads: each has to bring its piece in again, one of 64 KB at the most, and no next one. */
static void between(void)
{
    enum { SIZE = 4 << 20 };
    u8 *b = malloc(8192);
    volatile u32 writes = 0;
    i64 before;
    u64 at;
    file *f;
    file_make(in("between"), SIZE);
    f = file_open(in("between"), &writes);
    for (at = 0; at < SIZE / 2; at += 8192) CHECK(file_read(f, b, 8192, at) == 8192 && same(b, 8192, at), "before");
    usleep(5000);
    before = __atomic_load_n(&g_read_bytes, __ATOMIC_SEQ_CST);
    for (; at < SIZE; at += 8192) {
        __atomic_add_fetch(&writes, 1, __ATOMIC_SEQ_CST);
        CHECK(file_read(f, b, 8192, at) == 8192 && same(b, 8192, at), "written between");
    }
    usleep(5000);
    before = __atomic_load_n(&g_read_bytes, __ATOMIC_SEQ_CST) - before;
    CHECK(before <= 9ll * (SIZE / 2), "%lld bytes read of the disk for %d", (long long)before, SIZE / 2);
    file_close(f);
    free(b);
}

/* A database's reads: a table from page to page, and every so often a page somewhere else, by pages of 1 to 16 KB. */
static void table(void)
{
    enum { SIZE = 5 << 20 };
    u32 seed = 11, turn;
    u8 *b = malloc(16384);
    file_make(in("table"), SIZE);
    for (turn = 0; turn < 60; turn++) {
        const u32 page = 1024u << rnd(&seed) % 5, every = 20 + rnd(&seed) % 200;
        file *f = file_open(in("table"), NULL);
        u64 at = (u64)(rnd(&seed) % 64) * page;
        u32 k = 0;
        for (; at < SIZE; at += page) {
            CHECK(file_read(f, b, page, at) == page && same(b, page, at), "a page of %u at %llu", page, (unsigned long long)at);
            if (++k % every) continue;
            {
                const u64 other = (u64)(((u64)rnd(&seed) << 8 | rnd(&seed) % 256) % (SIZE / page)) * page;
                CHECK(file_read(f, b, page, other) == page && same(b, page, other), "a page of %u elsewhere, at %llu", page, (unsigned long long)other);
            }
        }
        file_close(f);
    }
    free(b);
}

/* Written by somebody who is not known here: what was read ahead is good for half a second, the next piece's too. */
static void by_others(void)
{
    enum { SIZE = 3000000 };
    u8 *b = malloc(8192), *whole = malloc(SIZE);
    int turn, fd, i;
    for (turn = 0; turn < 20; turn++) {
        u64 at = 0;
        const u64 stop = 8192 * (u64)(20 + turn * 9);
        file *f;
        file_make(in("others"), SIZE);
        f = file_open(in("others"), NULL);
        for (; at < stop; at += 8192) CHECK(file_read(f, b, 8192, at) == 8192 && same(b, 8192, at), "before");
        usleep(2000);                          /* (the next piece is here) */
        memset(whole, turn + 1, SIZE);
        fd = open(in("others"), O_WRONLY);
        CHECK(write(fd, whole, SIZE) == SIZE, "write");
        close(fd);
        __atomic_add_fetch(&g_later_ns, 510000000, __ATOMIC_RELAXED);
        for (; at < SIZE; at += 8192) {
            const i64 r = file_read(f, b, 8192, at);
            for (i = 0; i < r && b[i] == turn + 1; i++) { }
            CHECK(r > 0 && i == r, "turn %d: %lld at %llu, of before from byte %d", turn, (long long)r, (unsigned long long)at, i);
        }
        file_close(f);
    }
    free(b);
    free(whole);
}

/* Several files at once, each by a thread of its own, closed wherever they are, by a disk that takes its time. */
static void *many_one(void *arg)
{
    u32 seed = (u32)(uintptr_t)arg * 977 + 1, turn;
    u8 *b = malloc(AHEAD_MOST);
    for (turn = 0; turn < 40; turn++) {
        file *f = file_open(in("many"), NULL);
        const u32 n = rnd(&seed) % 3 ? 8192 : 1 + rnd(&seed) % AHEAD_MOST;
        u32 left = rnd(&seed) % 200;
        u64 at = rnd(&seed) % 100000;
        while (left--) {
            const i64 r = file_read(f, b, n, at);
            CHECK(r >= 0 && same(b, r, at), "one of many: %lld at %llu", (long long)r, (unsigned long long)at);
            if (r <= 0) break;
            at += (u64)r;
        }
        file_close(f);
    }
    free(b);
    return NULL;
}
static void many(void)
{
    pthread_t t[12];
    uintptr_t i;
    file_make(in("many"), 4000000);
    g_disk_ns_kb = 300;
    for (i = 0; i < 12; i++) pthread_create(&t[i], NULL, many_one, (void *)(i + 1));
    for (i = 0; i < 12; i++) pthread_join(t[i], NULL);
    g_disk_ns_kb = 0;
    CHECK(__atomic_load_n(&g_next_files, __ATOMIC_RELAXED) == 0, "%d files have a next piece once all are closed", (int)g_next_files);
    pthread_mutex_lock(&g_next_lock);
    CHECK(!g_next_line, "a closed file is in the line");
    pthread_mutex_unlock(&g_next_lock);
}

/* In a copy of the process, made as the thread reads: the copy has no thread and what it was at is not there. (As host_locks_take and host_locks_anew do it.) */
static void copied(void)
{
    file *f;
    u8 *b = malloc(8192);
    int turn;
    file_make(in("copied"), 5000000);
    for (turn = 0; turn < 30; turn++) {
        u64 at = 0;
        const u64 stop = 240000 + (u64)turn * 40000;
        pid_t pid;
        int st = 0;
        f = file_open(in("copied"), NULL);
        g_disk_ns_kb = 2000;
        for (; at < stop; at += 8192) CHECK(file_read(f, b, 8192, at) == 8192 && same(b, 8192, at), "before the copy");
        fflush(stdout);
        pthread_mutex_lock(&g_next_lock);
        pid = fork();
        if (!pid) {
            g_copies++;
            pthread_mutex_init(&g_next_lock, NULL);
            pthread_cond_init(&g_next_wake, NULL);
            pthread_cond_init(&g_next_done, NULL);
            g_next_line = NULL;
            g_next_thread = false;
            g_failed = 0;
            alarm(20);
            for (; at < 5000000; at += 8192) {
                const i64 want = 5000000 - at < 8192 ? (i64)(5000000 - at) : 8192;
                CHECK(file_read(f, b, 8192, at) == want && same(b, want, at), "in the copy, at %llu", (unsigned long long)at);
            }
            file_close(f);
            _exit(g_failed ? 1 : 0);
        }
        pthread_mutex_unlock(&g_next_lock);
        for (; at < 2000000; at += 8192) CHECK(file_read(f, b, 8192, at) == 8192 && same(b, 8192, at), "after the copy");
        g_disk_ns_kb = 0;
        CHECK(waitpid(pid, &st, 0) == pid && WIFEXITED(st) && !WEXITSTATUS(st), "the copy ended with %x", st);
        file_close(f);
    }
    free(b);
}

/* Read from one end to the other by one who works on it as long as the disk takes: the time and the messages. */
static double pass(const char *path, size_t size, u32 n, u64 work_ns_kb, bool next, u64 *reads)
{
    file *f = file_open(path, NULL);
    u8 *b = malloc(n);
    u64 at = 0, t0, r0 = (u64)g_reads;
    i64 r;
    g_next_off = !next;
    t0 = real_ns();
    while ((r = file_read(f, b, n, at)) > 0) {
        const u64 until = real_ns() + work_ns_kb * (u64)r / 1024;
        while (real_ns() < until) { }
        at += (u64)r;
    }
    t0 = real_ns() - t0;
    CHECK(at == size, "the pass ended at %llu", (unsigned long long)at);
    file_close(f);
    free(b);
    g_next_off = false;
    *reads = (u64)g_reads - r0;
    return t0 / 1e6;
}
static void quick(void)
{
    const size_t size = 24u << 20;
    u64 r1, r2, r3;
    double turns, both, long_reads;
    file_make(in("quick"), size);
    g_disk_ns_kb = 39000;                   /* (25 MB a second, and a sum of 30) */
    turns = pass(in("quick"), size, 8192, 32500, false, &r1);
    both = pass(in("quick"), size, 8192, 32500, true, &r2);
    long_reads = pass(in("quick"), size, 32768, 32500, true, &r3);
    g_disk_ns_kb = 0;
    printf("24 MB in reads of 8 KB, a disk of 25 MB/s and a sum of 30: %.0f ms in turns (%llu reads of the disk), %.0f ms at once (%llu); in reads of 32 KB %.0f ms (%llu)\n", turns,
           (unsigned long long)r1, both, (unsigned long long)r2, long_reads, (unsigned long long)r3);
    CHECK(both < turns * 0.72, "%.0f ms, and %.0f in turns", both, turns);
    CHECK(long_reads < turns * 0.72, "%.0f ms with reads of 32 KB, and %.0f in turns", long_reads, turns);
    CHECK(r2 < 200, "%llu reads", (unsigned long long)r2);
}

/* What the disk is asked for: a small file is one read, its end known; and one who is slower than two megabytes a second has nothing read for nothing. (By the clock put on.) */
static void asked(void)
{
    u8 b[8192];
    u64 at, was;
    int ms;
    i64 r;
    file *f;
    file_make(in("asked"), 5000);
    f = file_open(in("asked"), NULL);
    was = (u64)g_reads;
    for (at = 0; (r = file_read(f, b, 1000, at)) > 0; at += (u64)r) { }
    CHECK(at == 5000 && (u64)g_reads - was == 1, "%llu reads of a file of 5000 bytes", (unsigned long long)((u64)g_reads - was));
    file_close(f);
    file_make(in("asked"), 1800000);
    for (ms = 0; ms <= 60; ms += ms < 12 ? 1 : 6) {        /* (for 8 KB) */
        f = file_open(in("asked"), NULL);
        was = (u64)g_read_bytes;
        for (at = 0; (r = file_read(f, b, 8192, at)) > 0; at += (u64)r) {
            __atomic_add_fetch(&g_later_ns, ms * 1000000ll, __ATOMIC_RELAXED);
            usleep(50);
        }
        file_close(f);                         /* (what is being read of it is waited for) */
        was = (u64)g_read_bytes - was;
        CHECK(at == 1800000 && was < 2100000, "%llu bytes read of 1800000 at %d ms for each 8 KB", (unsigned long long)was, ms);
    }
}

/* Without a thread to be had, and with more files than have a next piece. */
static void without(void)
{
    file *f[12];
    u8 *b = malloc(8192);
    u64 at;
    int i;
    file_make(in("without"), 1500000);
    for (i = 0; i < 12; i++) f[i] = file_open(in("without"), NULL);
    for (at = 0; at < 1400000; at += 8192) for (i = 0; i < 12; i++) CHECK(file_read(f[i], b, 8192, at) == 8192 && same(b, 8192, at), "file %d of 12", i);
    CHECK(g_next_files == AHEAD_FILES, "%d files have a next piece", (int)g_next_files);
    for (i = 0; i < 12; i++) file_close(f[i]);
    CHECK(!g_next_files, "%d files have one still", (int)g_next_files);
    fflush(stdout);
    if (!(i = fork())) {
        g_copies++;
        g_next_line = NULL;
        g_next_thread = false;
        g_no_thread = true;
        g_failed = 0;
        read_through(in("without"), 1500000, 8192, 0);
        CHECK(!g_next_thread, "a thread");
        _exit(g_failed ? 1 : 0);
    }
    { int st = 0; CHECK(waitpid(i, &st, 0) == i && !st, "without a thread: %x", st); }
    free(b);
}

int main(int argc, char **argv)
{
    snprintf(g_dir, sizeof(g_dir), "%s", argc > 1 ? argv[1] : "/tmp/megler-ahead");
    mkdir(g_dir, 0700);
    sizes();
    places();
    in_parts();
    asked();
    written();
    known();
    back();
    between();
    table();
    by_others();
    many();
    without();
    if (!getenv("NO_COPIES")) copied();
    if (!getenv("NO_TIMES")) quick();
    printf("%d checks, %d failed\n", g_checks, g_failed);
    return g_failed != 0;
}

/*
 * What is read of a file before it is asked for: a part of mg_host_posix.c for QNX, and of its test (tools/test-ahead.c).
 *
 * A small read of a file, out of 8 KB read at once, and of 32 and 64 where one such piece was read to its end after another: a file read whole is
 * so few messages, its end known without one more. What a read costs Linux a microsecond is a message to
 * the file system there, a fifth of a millisecond when nobody else asks it and five when an app starts, whatever its
 * size; and Java's RandomAccessFile reads an int a byte at a time, DataInputStream a short: Google Play services read a table of
 * theirs two bytes a message for as long as Play Store was looked at. What was read ahead is good while nobody of
 * Megler's has written into the file (`writes`, mg_known_writes), and for half a second, for others.
 *
 * And of a file that is being read from one end to the other the next piece is read meanwhile, by a thread, as Linux reads ahead of such a reader: while an app works on what
 * it has, the disk is at what it will want. Without it the two take turns. Google Play services' check of the phone sums their own APK, 261 MB in reads of 8 KB, each time it
 * is asked for; BlackBerry 10's flash gives 25 MB a second and the sum takes 9 s of a Z10's processor, so one such check was 19 to 27 s, one waited for the other, and the
 * sign-in to a Google account, which waits for its own a minute, ended with "Something went wrong".
 *
 * The includer has: u8 to u64, i32, i64, MG_PAGE, MG_HOSTCB, mg_atomic_add, mg_time_monotonic_ns, mg_thread_start and mg_thread_detach, g_copies (how often this process was
 * copied: the thread is not in the copy), touch_new (new memory's pages touched) and BEFORE_SYSTEM_WRITE.
 */
#ifndef MG_FILE_AHEAD_H
#define MG_FILE_AHEAD_H

#include <errno.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define AHEAD_SMALL 8192u                      /* a read of at most that is out of a piece */
#define AHEAD_SIZE 8192u                       /* the first piece */
#define AHEAD_MOST 65536u                      /* the longest, and the longest read out of one, of a file being read from one end to the other */
#define AHEAD_LONG 262144u                     /* but for one whose next one is read meanwhile */
#define AHEAD_ROW 3u                           /* so many of 64 KB, each right behind the last and soon after it, and it is read so */
#define AHEAD_TIMES 4u                         /* so many reads longer than AHEAD_SMALL, each right behind the last, before they are out of pieces */
#define AHEAD_FILES 8                          /* so many files at most have a next piece at once: half a megabyte each, until it is closed */
#define AHEAD_GOOD 500000000ull
#define AHEAD_SOON(bytes) ((u64)(bytes) * 500u)        /* two megabytes a second, at least: what is read ahead of a slower one would be of before when it is come to */
#ifndef AHEAD_PREAD
#define AHEAD_PREAD pread
#endif

enum { NEXT_NONE, NEXT_WANTED, NEXT_READ, NEXT_HERE };

typedef struct file_ahead {
    u8 *piece;                                 /* what was read: n bytes from `at` on, of `cap` asked for (fewer: the file ends there), of `room` it has */
    u64 at, ns;                                /* ... and when */
    u32 n, cap, room, writes;                  /* ... and how often the file was known to have been written into */
    u32 row;                                   /* pieces one behind the other */
    u32 times;                                 /* reads one behind the other, and where the last one ended */
    u64 last;
    /* The piece behind it (next_ask), under g_next_lock but for its bytes. */
    u8 *next;
    u64 next_at, next_ns;
    u32 next_n, next_writes, next_copy;
    int next_state, next_fd;
    struct file_ahead *line;                   /* the one after it in the thread's line */
} file_ahead;

static pthread_mutex_t g_next_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_next_wake = PTHREAD_COND_INITIALIZER, g_next_done = PTHREAD_COND_INITIALIZER;
static file_ahead *g_next_line;
static bool g_next_thread, g_next_off;         /* (off: the flag no-next-piece) */
static volatile i32 g_next_files;

/* `cap` bytes of the file from `at` on, fewer where it ends; -1 where it cannot be read. */
static i64 ahead_fill(int fd, u8 *to, u32 cap, u64 at)
{
    u32 got = 0;
    while (got < cap) {
        ssize_t r;
        do r = AHEAD_PREAD(fd, to + got, cap - got, (off_t)(at + got)); while (r < 0 && errno == EINTR);
        if (r < 0) return -1;
        got += (u32)r;
        if (!r || cap <= AHEAD_MOST) break;    /* (a short one's end is the file's, as it always was) */
    }
    return got;
}

static MG_HOSTCB void next_main(void *arg)
{
    (void)arg;
    pthread_mutex_lock(&g_next_lock);
    for (;;) {
        file_ahead *a;
        u64 at, ns;
        i64 r;
        u8 *to;
        int fd;
        while (!g_next_line) pthread_cond_wait(&g_next_wake, &g_next_lock);
        a = g_next_line;
        g_next_line = a->line;
        a->line = NULL;
        a->next_state = NEXT_READ;
        fd = a->next_fd;
        at = a->next_at;
        to = a->next;
        pthread_mutex_unlock(&g_next_lock);
        ns = mg_time_monotonic_ns();
        r = ahead_fill(fd, to, AHEAD_LONG, at);
        pthread_mutex_lock(&g_next_lock);
        a->next_n = r > 0 ? (u32)r : 0;
        a->next_ns = r < 0 ? 0 : ns;
        a->next_state = NEXT_HERE;
        pthread_cond_broadcast(&g_next_done);
    }
}

/* (In a copy of the process there is no thread, and what it was at is the parent's.) */
static void next_of_copy(file_ahead *a)
{
    if (a->next_copy == g_copies) return;
    a->next_copy = g_copies;
    a->next_state = NEXT_NONE;
}

/* The piece behind the one there is wanted. */
static void next_ask(file_ahead *a, int fd)
{
    file_ahead **at;
    if (!a->next) {
        a->next = (u8 *)malloc(AHEAD_LONG);
        if (!a->next) return;
        mg_atomic_add(&g_next_files, 1);
        touch_new(a->next, AHEAD_LONG);
    }
    pthread_mutex_lock(&g_next_lock);
    next_of_copy(a);
    /* (One of another place, not begun yet: this one in its stead. One being read: none this time.) */
    if (a->next_state != NEXT_READ) {
        a->next_at = a->at + a->n;
        a->next_writes = a->writes;
        a->next_fd = fd;
        if (a->next_state != NEXT_WANTED) {
            if (!g_next_thread) {
                mg_thread *t = mg_thread_start(next_main, NULL, 64 * 1024, "next pieces");
                if (t) mg_thread_detach(t);
                g_next_thread = t != NULL;
            }
            if (g_next_thread) {
                a->next_state = NEXT_WANTED;
                a->line = NULL;
                for (at = &g_next_line; *at; at = &(*at)->line) { }
                *at = a;
                pthread_cond_signal(&g_next_wake);
            } else {
                a->next_state = NEXT_NONE;
            }
        }
    }
    pthread_mutex_unlock(&g_next_lock);
}

/* That piece in the place of the one there was, waited for while it is being read. False where none is, or it is of before. */
static bool next_take(file_ahead *a, u32 writes)
{
    bool ok;
    pthread_mutex_lock(&g_next_lock);
    next_of_copy(a);
    if (a->next_state != NEXT_NONE && a->next_at == a->at + a->n) {
        while (a->next_state != NEXT_HERE) pthread_cond_wait(&g_next_done, &g_next_lock);
        ok = a->next_writes == writes && mg_time_monotonic_ns() - a->next_ns <= AHEAD_GOOD;
        a->next_state = NEXT_NONE;
    } else {
        ok = false;
    }
    pthread_mutex_unlock(&g_next_lock);
    if (ok) {
        u8 *const was = a->piece;              /* (as long: none is asked for but behind one of that size) */
        a->piece = a->next;
        a->next = was;
        a->at = a->next_at;
        a->ns = a->next_ns;
        a->n = a->next_n;
        a->cap = AHEAD_LONG;                   /* (the one before may have been of 64 KB, read again after a read elsewhere: its size here and the file seemed to end behind this one) */
        a->writes = a->next_writes;
    }
    return ok;
}

/* The file is closed: nothing of its is read any more, and what was goes. */
static void ahead_gone(file_ahead *a)
{
    if (a->next) {
        pthread_mutex_lock(&g_next_lock);
        next_of_copy(a);
        if (a->next_state == NEXT_WANTED) {
            file_ahead **at = &g_next_line;
            while (*at && *at != a) at = &(*at)->line;
            if (*at) *at = a->line;
        }
        while (a->next_state == NEXT_READ) pthread_cond_wait(&g_next_done, &g_next_lock);
        a->next_state = NEXT_NONE;
        pthread_mutex_unlock(&g_next_lock);
        free(a->next);
        a->next = NULL;
        mg_atomic_add(&g_next_files, -1);
    }
    free(a->piece);
    a->piece = NULL;
}

/* n bytes of the file from `offset` on, out of what was read ahead; -1: to be read as any other. Under the lock that is this file's. */
static i64 ahead_from(file_ahead *a, int fd, void *buf, u32 n, u64 offset, u32 writes)
{
    const u64 now = mg_time_monotonic_ns();
    const u64 end = a->at + a->n;
    const bool good = a->piece && a->writes == writes && now - a->ns <= AHEAD_GOOD, whole = a->n == a->cap;
    a->times = offset == a->last ? a->times + 1 : 0;
    a->last = offset + n;
    if (n > AHEAD_MOST || (n > AHEAD_SMALL && a->times < AHEAD_TIMES)) return -1;
    /* (Short of its size, it ends with the file.) */
    if (!good || offset < a->at || (whole && offset + n > end)) {
        /* (On from inside the last piece or right behind it: the rest of the piece again with the next, a longer one.) */
        const bool on = a->piece && whole && offset > a->at && offset <= end, soon = on && now - a->ns < AHEAD_SOON(a->cap);
        u32 cap = a->cap ? a->cap : AHEAD_SIZE;
        i64 r;
        if (good && on && a->next) {
            const u32 had = (u32)(end - offset);
            BEFORE_SYSTEM_WRITE(buf, n);
            memcpy(buf, a->piece + (offset - a->at), had);
            if (next_take(a, writes)) {
                const u32 rest = n - had < a->n ? n - had : a->n;
                memcpy((u8 *)buf + had, a->piece, rest);
                if (soon && a->n == a->cap) next_ask(a, fd);
                return (i64)had + rest;
            }
        }
        if (on && cap < AHEAD_MOST) cap = cap < 32768 ? 32768 : AHEAD_MOST;
        if (n > AHEAD_SMALL && cap < AHEAD_MOST) cap = AHEAD_MOST;
        /* (Read to its end, not begun anew from within: where the file is written between its reads each of them would bring in 256 KB and 256 more.) */
        a->row = soon && offset + n > end && a->cap >= AHEAD_MOST ? a->row + 1 : 0;
        if (cap > AHEAD_MOST) cap = AHEAD_MOST;
        if (a->row >= AHEAD_ROW && !g_next_off && (a->next || mg_atomic_add(&g_next_files, 0) < AHEAD_FILES)) cap = AHEAD_LONG;
        if (cap > a->room) {
            u8 *more = (u8 *)realloc(a->piece, cap);
            if (more) {
                touch_new(more, cap);
                a->piece = more;
                a->room = cap;
            } else if (n <= a->room) {
                cap = a->room;
            } else {
                return -1;
            }
        }
        a->cap = cap;
        r = ahead_fill(fd, a->piece, cap, offset);
        a->at = offset;
        a->n = r > 0 ? (u32)r : 0;
        a->writes = writes;
        a->ns = r < 0 ? 0 : now;
        if (r < 0) return -1;
        if (cap == AHEAD_LONG && a->n == cap) next_ask(a, fd);
    }
    {
        const u64 in = offset - a->at, have = in < a->n ? a->n - in : 0;
        if (n > have) n = (u32)have;
        BEFORE_SYSTEM_WRITE(buf, n);
        memcpy(buf, a->piece + in, n);
    }
    return n;
}

#endif /* MG_FILE_AHEAD_H */

/*
 * <stdio.h> over guest file descriptors.
 *
 * A guest's FILE is bionic's struct __sFILE, field for field, with the extension behind it where its C library keeps the rest (libc/stdio/local.h): the buffer and
 * where the stream is in it, how much is left there, its flags, and the four functions it reads, writes, seeks and closes by. An app's own code works on that memory
 * past these functions. getc, putc, feof, fileno and clearerr were macros in the NDK's headers until r15; old programs name stdin, stdout and stderr by &__sF[0..2],
 * sizeof(FILE) apart (84 bytes in 32-bit Android, 152 in 64-bit); and a library may bring functions of the C library's along, linked into it, and call them on the
 * streams the system's fopen gave: Kuaishou's libksse.so has an fflush and an fclose of its own, and ended the app at the extension that was not there
 * (com.smile.gifmaker 12.x). So what a stream's state is stands in that memory and nowhere else, and the functions here work on it as bionic's do, which are OpenBSD's
 * (freopen, fseek, the ways of buffering and of ungetc after theirs): after a call of the app's own copy it is as right as after one of these.
 *
 * Each call holds its stream's lock, as on Android, where two threads may print into one stream. (Up to 0.1.0.1046 none did: two that wrote at once could go past the
 * buffer's end.) And a FILE's memory is never given back, but taken for the next stream that is opened, as bionic's: one that is closed twice is told so, EBADF.
 *
 * Formatting is this layer's own vsnprintf (mg_printf.c) and the host's vsscanf: a guest va_list is a host va_list (bionic/mg_bionic.h).
 */
#include "mg_bionic.h"
#include "../adb/mg_sh.h"

#include <stddef.h>
#include <stdio.h>

#include "mg_fd.h"

typedef struct sbuf {
    u8 *base;
#if MG_GUEST_LP64
    u64 size;
#else
    i32 size;
#endif
} sbuf;

typedef struct sfile {
    u8 *p;                         /* where it is in its buffer */
    i32 r, w;                      /* what is left there to read, and the room to write */
#if MG_GUEST_LP64
    i32 flags, file;
#else
    i16 flags, file;
#endif
    sbuf bf;
    i32 lbfsize;                   /* 0, or -bf.size where lines are written as they end: for the putc of old headers */
    void *cookie;
    mg_addr close, read, seek, write;      /* int (void *), int (void *, char *, int), fpos_t (void *, fpos_t, int), int (void *, const char *, int) */
    sbuf ext;                      /* the extension: sext */
    u8 *up;                        /* p and r of the buffer while what ungetc gave back is read */
    i32 ur;
    u8 ubuf[3], nbuf[1];
    sbuf lb;                       /* fgetln's line */
    i32 blksize;
#if MG_GUEST_LP64
    i64 unused;
#else
    i32 unused;
#endif
} sfile;

typedef struct sext {
    sbuf ub;                       /* what ungetc gave back */
    struct { u8 in[MG_GUEST_LP64 ? 8 : 4], out[MG_GUEST_LP64 ? 8 : 4]; u32 back[1]; size_t backs; i32 mode; } wide;
    i32 mutex[MG_GUEST_LP64 ? 10 : 1];     /* bionic's lock, as it is while nobody holds it: the lock here is srest's */
    bool by_caller;                /* __fsetlocking: no function but flockfile takes the lock */
    mg_addr seek64;                /* off64_t (void *, off64_t, int) */
    i32 popen_pid;
} sext;

#if MG_GUEST_LP64
#define SF_SIZE 152
typedef char sf_laid_out[sizeof(sfile) == SF_SIZE && offsetof(sfile, flags) == 16 && offsetof(sfile, bf) == 24 && offsetof(sfile, cookie) == 48 && offsetof(sfile, write) == 80 &&
                         offsetof(sfile, ext) == 88 && offsetof(sfile, lb) == 120 && offsetof(sext, by_caller) == 96 ? 1 : -1];
#else
#define SF_SIZE 84
typedef char sf_laid_out[sizeof(sfile) == SF_SIZE && offsetof(sfile, flags) == 12 && offsetof(sfile, file) == 14 && offsetof(sfile, bf) == 16 && offsetof(sfile, cookie) == 28 &&
                         offsetof(sfile, write) == 44 && offsetof(sfile, ext) == 48 && offsetof(sfile, lb) == 68 && offsetof(sext, mutex) == 28 && offsetof(sext, by_caller) == 32 ? 1 : -1];
#endif

/* A stream's flags. 0: closed, to be had by the next that is opened. */
enum {
    S_LBF = 0x0001,                /* written out as a line ends */
    S_NBF = 0x0002,                /* not buffered */
    S_RD = 0x0004, S_WR = 0x0008,  /* reading, writing now (one of them) */
    S_RW = 0x0010,                 /* opened for both */
    S_EOF = 0x0020, S_ERR = 0x0040,
    S_MBF = 0x0080,                /* the buffer is of malloc */
    S_IGN = 0x8000,                /* passed over by walk */
};
#define SF_SET(fp, f) ((fp)->flags = (MG_GUEST_LP64 ? (i32)(f) : (i16)(f)))
#define G_BUFSIZ 1024
#define BUF_SIZE 4096              /* a file's st_blksize */

/* A stream's extension and what the layer has of it besides. */
typedef struct srest {
    sext ext;                      /* first: sfile.ext.base is this */
    sfile *fp;                     /* whose it is: another FILE than this layer's, an app's own library's, has an extension without what follows */
    struct srest *next;            /* every stream there ever was (g_streams) */
    volatile i32 owner, waiting;   /* flockfile's lock: the number of the thread that has it, 0 for none; how many wait for it; how often it took it */
    i32 depth;
    bool no_shell;                 /* popen's, with no shell here to run the command: pclose says 127 */
} srest;

/* The three standard streams, where old headers expect them; the descriptors behind them assemble lines for the log. */
static struct { union { u8 bytes[3 * SF_SIZE]; mg_addr aligned; u64 wide; } u; } g_std_files;
#define g_sF (g_std_files.u.bytes)
#define STD(i) ((sfile *)(void *)(g_sF + (i) * SF_SIZE))
static srest g_std[3];
static void *g_stdin_ptr = g_sF, *g_stdout_ptr = g_sF + SF_SIZE, *g_stderr_ptr = g_sF + 2 * SF_SIZE;
static srest *volatile g_streams;
static mg_lock g_streams_lock = MG_LOCK_NAMED("the streams' list");

static int s_read(void *cookie, char *buf, int n);
static int s_write(void *cookie, const char *buf, int n);
static goff s_seek(void *cookie, goff offset, int whence);
static i64 s_seek64(void *cookie, i64 offset, int whence);
/*
 * One of these as a stream has it, for an app's own copy of bionic's functions to call too: the address guest code may call
 * (mg_host_entry: on iOS one that keeps the guest's r9, which a host function may change; an own fgets held its place in the
 * line there and wrote to address 1).
 */
#define ENTRY(fn) ((mg_addr)mg_host_entry((void *)(fn)))
static int s_close(void *cookie);

/* A stream as it is before anything is known of it but where it is. */
static void sf_clear(sfile *fp, srest *x)
{
    fp->p = NULL;
    fp->r = fp->w = 0;
    fp->file = -1;
    fp->bf.base = fp->lb.base = NULL;
    fp->bf.size = fp->lb.size = 0;
    fp->lbfsize = 0;
    fp->cookie = NULL;
    fp->close = fp->read = fp->seek = fp->write = 0;
    memset(&x->ext, 0, sizeof(x->ext));
    x->ext.mutex[0] = 0x4000;                      /* PTHREAD_RECURSIVE_MUTEX_INITIALIZER_NP */
    x->no_shell = false;
    x->fp = fp;
    fp->ext.base = (u8 *)&x->ext;
}

/* A stream on a descriptor. */
static sfile *sf_of_fd(sfile *fp, int fd, int flags)
{
    fp->file = (i16)fd;
    fp->cookie = fp;
    fp->read = ENTRY(s_read);
    fp->write = ENTRY(s_write);
    fp->seek = ENTRY(s_seek);
    fp->close = ENTRY(s_close);
    ((sext *)(void *)fp->ext.base)->seek64 = ENTRY(s_seek64);
    SF_SET(fp, flags);
    return fp;
}

static bool g_std_made;
void mg_stdio_init(void)
{
    int i;
    if (g_std_made) return;
    for (i = 0; i < 3; i++) {
        sf_clear(STD(i), &g_std[i]);
        g_std[i].next = i < 2 ? &g_std[i + 1] : NULL;
        /* (Android's stdout has a buffer. Here each write goes to the log's line at once: what an app printed last before it ended is there.) */
        sf_of_fd(STD(i), i, i ? S_WR | S_NBF : S_RD);
    }
    g_streams = g_std;
    g_std_made = true;
}

static sfile *sf_(void *fp)
{
    if (!g_std_made) mg_stdio_init();
    return (sfile *)fp;
}
#define EXT(fp) ((sext *)(void *)(fp)->ext.base)
#define HAS_UB(fp) (EXT(fp)->ub.base != NULL)

/* A stream for the next one that is opened: a closed one's, or a new one. bionic's __sfp. */
static void *g_sfp(void)
{
    srest *x;
    sfile *fp;
    sf_(NULL);
    mg_lock_acquire(&g_streams_lock);
    for (x = g_streams; x && x->fp->flags; x = x->next) {}
    if (!x) {
        u8 *block = (u8 *)mg_alloc(sizeof(srest) + sizeof(sfile) + 8);
        x = (srest *)(void *)block;
        x->fp = (sfile *)(void *)(block + MG_ALIGN_UP(sizeof(srest), 8));
        x->next = g_streams->next;                 /* (after stdin, which is always the first) */
        g_streams->next = x;
    }
    fp = x->fp;
    SF_SET(fp, 1);                                 /* (somebody's: whose it is says what it is) */
    mg_lock_release(&g_streams_lock);
    sf_clear(fp, x);
    return fp;
}

/* What the layer has of a stream besides; NULL for a FILE that is not of its making. */
static srest *rest_of(const sfile *fp)
{
    srest *x = (srest *)(void *)fp->ext.base;
    return x && x->fp == fp ? x : NULL;
}

/* ------------------------------------------------------------------ locks */

/* (A word and no more while nobody else wants the stream: getc takes it for each character.) */
static void lock_take(srest *x)
{
    const i32 me = mg_gthread_self()->tid;
    if (x->owner == me) {
        x->depth++;
        return;
    }
    if (mg_atomic_cas(&x->owner, 0, me) != 0) {
        i32 whose;
        mg_atomic_add(&x->waiting, 1);
        while ((whose = mg_atomic_cas(&x->owner, 0, me)) != 0) mg_gwait_as(&x->owner, whose, 0, "a stream's lock");
        mg_atomic_add(&x->waiting, -1);
    }
    x->depth = 1;
}

static void lock_give(srest *x)
{
    if (x->owner != mg_gthread_self()->tid || --x->depth) return;
    mg_atomic_xchg(&x->owner, 0);
    if (mg_atomic_add(&x->waiting, 0)) mg_futex_wake(&x->owner, false);
}

/* The lock for one function's length, unless the app does the locking itself (__fsetlocking). hold's answer is for let_go. */
static srest *hold(const sfile *fp)
{
    srest *x = rest_of(fp);
    if (!x || x->ext.by_caller) return NULL;
    lock_take(x);
    return x;
}
static void let_go(srest *held) { if (held) lock_give(held); }

static void g_flockfile(void *f) { srest *x = rest_of(sf_(f)); if (x) lock_take(x); }
static void g_funlockfile(void *f) { srest *x = rest_of(sf_(f)); if (x) lock_give(x); }
static int g_ftrylockfile(void *f)
{
    srest *x = rest_of(sf_(f));
    const i32 me = mg_gthread_self()->tid;
    if (!x) return 0;
    if (x->owner == me) {
        x->depth++;
        return 0;
    }
    if (mg_atomic_cas(&x->owner, 0, me) != 0) return GE_BUSY;
    x->depth = 1;
    return 0;
}
static int g_fsetlocking(void *f, int type)
{
    sext *e = EXT(sf_(f));
    const int was = e->by_caller ? 2 : 1;          /* FSETLOCKING_BYCALLER, FSETLOCKING_INTERNAL; FSETLOCKING_QUERY is 0 */
    if (type == 1 || type == 2) e->by_caller = type == 2;
    return was;
}

/* ------------------------------------------------- the four functions of a stream */

static int s_read(void *cookie, char *buf, int n)
{
    i32 r;
    do r = mg_fd_read(((sfile *)cookie)->file, buf, (u32)n); while (r < 0 && *mg_errno_ptr() == GE_INTR);
    return r;
}
static int s_write(void *cookie, const char *buf, int n)
{
    i32 r;
    do r = mg_fd_write(((sfile *)cookie)->file, buf, (u32)n); while (r < 0 && *mg_errno_ptr() == GE_INTR);
    return r;
}
static i64 s_seek64(void *cookie, i64 offset, int whence) { return mg_fd_seek(((sfile *)cookie)->file, offset, whence); }
static goff s_seek(void *cookie, goff offset, int whence) { return (goff)s_seek64(cookie, offset, whence); }
static int s_close(void *cookie) { return mg_guest_close(((sfile *)cookie)->file); }

/* (Those of streams over memory: below.) */
static int mem_write(void *cookie, const char *buf, int n);
static i64 mem_seek(void *cookie, i64 offset, int whence);
static int cookie_free(void *cookie);
static int memfile_read(void *cookie, char *buf, int n);
static int memfile_write(void *cookie, const char *buf, int n);
static i64 memfile_seek(void *cookie, i64 offset, int whence);
static int memfile_close(void *cookie);

/* (This layer's are called as they are; the app's, or a copy of bionic's in a library of its own, as the guest's code they are.) */
#define IS(fn, mine) ((mg_addr)mg_host_entry_target((void *)(fn)) == (mg_addr)(mine))
static int call_read(sfile *fp, void *buf, int n)
{
    if (IS(fp->read, s_read)) return s_read(fp->cookie, (char *)buf, n);
    if (IS(fp->read, memfile_read)) return memfile_read(fp->cookie, (char *)buf, n);
    return fp->read ? MG_GFN(int (*)(void *, char *, int), fp->read)(fp->cookie, (char *)buf, n) : 0;
}
static int call_write(sfile *fp, const void *buf, int n)
{
    if (IS(fp->write, s_write)) return s_write(fp->cookie, (const char *)buf, n);
    if (IS(fp->write, mem_write)) return mem_write(fp->cookie, (const char *)buf, n);
    if (IS(fp->write, memfile_write)) return memfile_write(fp->cookie, (const char *)buf, n);
    return fp->write ? MG_GFN(int (*)(void *, const char *, int), fp->write)(fp->cookie, (const char *)buf, n) : n;
}
static int call_close(sfile *fp)
{
    if (IS(fp->close, s_close)) return s_close(fp->cookie);
    if (IS(fp->close, cookie_free)) return cookie_free(fp->cookie);
    if (IS(fp->close, memfile_close)) return memfile_close(fp->cookie);
    return fp->close ? MG_GFN(int (*)(void *), fp->close)(fp->cookie) : 0;
}
/* (funopen's seek takes and gives an off_t, a long, funopen64's 64 bits.) */
static i64 call_seek(sfile *fp, i64 offset, int whence)
{
    const mg_addr wide = EXT(fp)->seek64;
    if (IS(wide, s_seek64)) return s_seek64(fp->cookie, offset, whence);
    if (IS(wide, mem_seek)) return mem_seek(fp->cookie, offset, whence);
    if (IS(wide, memfile_seek)) return memfile_seek(fp->cookie, offset, whence);
    if (wide) return MG_GFN(i64 (*)(void *, i64, int), wide)(fp->cookie, offset, whence);
    if (fp->seek) {
        const goff at = IS(fp->seek, s_seek) ? s_seek(fp->cookie, (goff)offset, whence) : MG_GFN(goff (*)(void *, goff, int), fp->seek)(fp->cookie, (goff)offset, whence);
        return at == (goff)-1 ? -1 : sizeof(goff) == 4 ? (i64)(u32)at : (i64)at;
    }
    mg_set_errno(GE_SPIPE);
    return -1;
}

/* --------------------------------------------------------- the buffer */

/* Which way the stream is turned, its first call says: -1 bytes, 1 wide characters. */
static void turn(sfile *fp, int mode) { if (!EXT(fp)->wide.mode) EXT(fp)->wide.mode = mode; }

static void drop_ub(sfile *fp)
{
    sext *e = EXT(fp);
    if (e->ub.base && e->ub.base != fp->ubuf) mg_g_free(e->ub.base);
    e->ub.base = NULL;
}

/* bionic's __smakebuf: a buffer of a file's block size, one byte for a stream that has none. */
static void g_smakebuf(void *f)
{
    sfile *fp = (sfile *)f;
    const int size = fp->file < 0 ? G_BUFSIZ : BUF_SIZE;
    u8 *p = fp->flags & S_NBF ? NULL : (u8 *)mg_g_malloc((size_t)size);
    if (!p) {
        SF_SET(fp, fp->flags | S_NBF);
        fp->bf.base = fp->p = fp->nbuf;
        fp->bf.size = 1;
        return;
    }
    SF_SET(fp, fp->flags | S_MBF);
    fp->bf.base = fp->p = p;
    fp->bf.size = size;
    if (fp->file >= 0) fp->blksize = size;
}

/* bionic's __sflush: what was written and is still in the buffer, written. */
static int g_sflush(void *f)
{
    sfile *fp = (sfile *)f;
    u8 *p = fp->bf.base;
    int n;
    if (!(fp->flags & S_WR) || !p) return 0;
    n = (int)(fp->p - p);
    fp->p = p;
    fp->w = fp->flags & (S_LBF | S_NBF) ? 0 : (i32)fp->bf.size;
    while (n > 0) {
        const int done = call_write(fp, p, n);
        if (done <= 0) {
            SF_SET(fp, fp->flags | S_ERR);
            return -1;
        }
        n -= done;
        p += done;
    }
    return 0;
}

/* Each stream that is open, but the one that is not to be asked (S_IGN); what each says or'ed. The list only grows. */
static int walk(int (*visit)(sfile *fp))
{
    srest *x;
    int r = 0;
    sf_(NULL);
    for (x = g_streams; x; x = x->next)
        if (x->fp->flags && !(x->fp->flags & S_IGN)) r |= visit(x->fp);
    return r;
}
static int g_fwalk(mg_addr visit)
{
    srest *x;
    int r = 0;
    sf_(NULL);
    for (x = g_streams; x; x = x->next)
        if (x->fp->flags && !(x->fp->flags & S_IGN)) r |= MG_GFN(int (*)(void *), visit)(x->fp);
    return r;
}
/* (One that is not writing has nothing: its lock, which a thread that waits for something to read may hold, is let be.) */
static int flush_one(sfile *fp)
{
    srest *held;
    int r;
    if (!(fp->flags & S_WR)) return 0;
    held = hold(fp);
    r = g_sflush(fp);
    let_go(held);
    return r;
}
static int flush_line(sfile *fp) { return (fp->flags & (S_LBF | S_WR)) == (S_LBF | S_WR) ? flush_one(fp) & 0 : 0; }

/* The process ends by exit: what is still in the streams' buffers is written, as bionic's exit has it. One that a thread is in just then is waited for a moment. */
void mg_stdio_flush_all(void)
{
    srest *x;
    if (!g_std_made) return;
    for (x = g_streams; x; x = x->next) {
        sfile *fp = x->fp;
        int tries;
        if (!(fp->flags & S_WR) || !fp->bf.base || fp->p == fp->bf.base) continue;
        for (tries = 0; g_ftrylockfile(fp) != 0 && tries < 50; tries++) mg_sleep_ns(1000000);
        if (tries == 50) continue;
        g_sflush(fp);
        lock_give(x);
    }
}

/* bionic's __srefill: more to read in the buffer. -1 at the end, or on an error. */
static int g_srefill(void *f)
{
    sfile *fp = (sfile *)f;
    fp->r = 0;
    if (!(fp->flags & S_RD)) {
        if (!(fp->flags & S_RW)) {
            mg_set_errno(GE_BADF);
            SF_SET(fp, fp->flags | S_ERR);
            return -1;
        }
        if (fp->flags & S_WR) {
            if (g_sflush(fp)) return -1;
            SF_SET(fp, fp->flags & ~S_WR);
            fp->w = 0;
            fp->lbfsize = 0;
        }
        SF_SET(fp, fp->flags | S_RD);
    } else if (HAS_UB(fp)) {
        /* (What ungetc gave back is read: on where the buffer was.) */
        drop_ub(fp);
        if ((fp->r = fp->ur) != 0) {
            fp->p = fp->up;
            return 0;
        }
    }
    if (!fp->bf.base) g_smakebuf(fp);
    /* (Before somebody waits for a line, those that are asked for one are to see the question.) */
    if (fp->flags & (S_LBF | S_NBF)) {
        SF_SET(fp, fp->flags | S_IGN);
        walk(flush_line);
        SF_SET(fp, fp->flags & ~S_IGN);
    }
    fp->p = fp->bf.base;
    fp->r = call_read(fp, fp->p, (int)fp->bf.size);
    if (fp->r > 0) return 0;
    SF_SET(fp, fp->flags | (fp->r ? S_ERR : S_EOF));
    fp->r = 0;
    return -1;
}

/* bionic's __swsetup: the stream made ready to be written to. */
static int g_swsetup(void *f)
{
    sfile *fp = (sfile *)f;
    if (!(fp->flags & S_WR)) {
        if (!(fp->flags & S_RW)) {
            mg_set_errno(GE_BADF);
            SF_SET(fp, fp->flags | S_ERR);
            return -1;
        }
        if (fp->flags & S_RD) {
            /* (What was read ahead stays read: who reads and writes one file is to call fseek between the two.) */
            drop_ub(fp);
            SF_SET(fp, fp->flags & ~(S_RD | S_EOF));
            fp->r = 0;
            fp->p = fp->bf.base;
        }
        SF_SET(fp, fp->flags | S_WR);
    }
    if (!fp->bf.base) g_smakebuf(fp);
    if (fp->flags & S_LBF) {
        fp->w = 0;
        fp->lbfsize = -(i32)fp->bf.size;
    } else {
        fp->w = fp->flags & S_NBF ? 0 : (i32)fp->bf.size;
    }
    return 0;
}
static bool cannot_write(sfile *fp) { return (!(fp->flags & S_WR) || !fp->bf.base) && g_swsetup(fp) != 0; }

/* ------------------------------------------------------- bytes in and out (the lock held) */

/* How many of `n` bytes go out in one call past the buffer: all the whole blocks to a file, one to a function of the app's, which is asked no more on Android. */
static int direct(const sfile *fp, size_t n)
{
    const size_t block = fp->flags & S_NBF ? 1 : (size_t)fp->bf.size;
    if (!IS(fp->write, s_write)) return (int)(fp->flags & S_NBF ? (n < G_BUFSIZ ? n : G_BUFSIZ) : block);
    if (n > 0x40000000u) n = 0x40000000u;
    return (int)(n / block * block);
}

/* bionic's __sfvwrite, of one piece: how much of it was written, or is in the buffer now. */
static size_t file_write(sfile *fp, const void *data, size_t n)
{
    const u8 *p = (const u8 *)data;
    size_t left = n;
    if (!n || cannot_write(fp)) return 0;
    if (fp->flags & S_NBF) {
        while (left) {
            const int w = call_write(fp, p, direct(fp, left));
            if (w <= 0) goto failed;
            p += w;
            left -= (size_t)w;
        }
        return n;
    }
    while (left) {
        /* (By lines: as much as there is up to a line's end, and that written out.) */
        const u8 *end = fp->flags & S_LBF ? (const u8 *)memchr(p, '\n', left) : NULL;
        size_t piece = end ? (size_t)(end - p) + 1 : left;
        while (piece) {
            const int room = fp->flags & S_LBF ? fp->w + (int)fp->bf.size : fp->w;
            int w;
            if (fp->p > fp->bf.base && (room <= 0 || piece > (size_t)room)) {
                w = room > 0 ? room : 0;
                memcpy(fp->p, p, (size_t)w);
                fp->p += w;
                if (g_sflush(fp)) goto failed;
            } else if (piece >= (size_t)fp->bf.size) {
                w = call_write(fp, p, direct(fp, piece));
                if (w <= 0) goto failed;
            } else {
                w = (int)piece;
                memcpy(fp->p, p, piece);
                fp->w -= w;
                fp->p += w;
            }
            p += w;
            left -= (size_t)w;
            piece -= (size_t)w;
        }
        if (end && g_sflush(fp)) goto failed;
    }
    return n;
failed:
    SF_SET(fp, fp->flags | S_ERR);
    return n - left;
}

/* A character where the buffer has no room, or a line ends (old headers' putc comes here too). */
static int g_swbuf(int c, void *f)
{
    sfile *fp = sf_(f);
    int n;
    turn(fp, -1);
    fp->w = fp->lbfsize;
    if (cannot_write(fp)) return -1;
    c = (u8)c;
    n = (int)(fp->p - fp->bf.base);
    if (n >= (int)fp->bf.size) {
        if (g_sflush(fp)) return -1;
        n = 0;
    }
    fp->w--;
    *fp->p++ = (u8)c;
    if (++n == (int)fp->bf.size || ((fp->flags & S_LBF) && c == '\n'))
        if (g_sflush(fp)) return -1;
    return c;
}
static int file_putc(int c, sfile *fp)
{
    if (cannot_write(fp)) {
        mg_set_errno(GE_BADF);
        return -1;
    }
    turn(fp, -1);
    if (--fp->w >= 0 || (fp->w >= fp->lbfsize && (char)c != '\n')) return *fp->p++ = (u8)c;
    return g_swbuf(c, fp);
}

static int g_srget(void *f)
{
    sfile *fp = sf_(f);
    turn(fp, -1);
    if (g_srefill(fp)) return -1;
    fp->r--;
    return *fp->p++;
}
static int file_getc(void *f)
{
    sfile *fp = (sfile *)f;
    return --fp->r < 0 ? g_srget(fp) : *fp->p++;
}

static size_t file_read(sfile *fp, void *out, size_t n)
{
    u8 *p = (u8 *)out;
    size_t left = n;
    turn(fp, -1);
    if (fp->r < 0) fp->r = 0;
    if (!fp->bf.base) g_smakebuf(fp);
    while (left) {
        const size_t take = (size_t)fp->r < left ? (size_t)fp->r : left;
        memcpy(p, fp->p, take);
        fp->p += take;
        fp->r -= (i32)take;
        p += take;
        left -= take;
        if (!left) return n;
        /* (More than the buffer holds goes straight to where it is wanted.) */
        if (left > (size_t)fp->bf.size && (fp->flags & S_RD) && !HAS_UB(fp)) break;
        if (g_srefill(fp)) return n - left;
    }
    while (left) {
        const int r = call_read(fp, p, left > 0x40000000u ? 0x40000000 : (int)left);
        if (r <= 0) {
            SF_SET(fp, fp->flags | (r ? S_ERR : S_EOF));
            break;
        }
        p += r;
        left -= (size_t)r;
    }
    return n - left;
}

/* A character given back: before the one just read where it is that one, else in a buffer of its own, as many as are wanted. */
static int file_ungetc(int c, void *f)
{
    sfile *fp = (sfile *)f;
    sext *e = EXT(fp);
    if (c == -1) return -1;
    turn(fp, -1);
    if (!(fp->flags & S_RD)) {
        if (!(fp->flags & S_RW)) return -1;
        if (fp->flags & S_WR) {
            if (g_sflush(fp)) return -1;
            SF_SET(fp, fp->flags & ~S_WR);
            fp->w = 0;
            fp->lbfsize = 0;
        }
        SF_SET(fp, fp->flags | S_RD);
    }
    c = (u8)c;
    if (e->ub.base) {
        if (fp->r >= (i32)e->ub.size) {
            const size_t was = (size_t)e->ub.size, size = was < G_BUFSIZ ? G_BUFSIZ : was * 2;
            u8 *more = (u8 *)mg_g_malloc(size);
            if (!more) return -1;
            memcpy(more + size - was, e->ub.base, was);
            if (e->ub.base != fp->ubuf) mg_g_free(e->ub.base);
            fp->p = more + size - was;
            e->ub.base = more;
            e->ub.size = (i32)size;
        }
        *--fp->p = (u8)c;
        fp->r++;
        return c;
    }
    SF_SET(fp, fp->flags & ~S_EOF);
    if (fp->bf.base && fp->p > fp->bf.base && fp->p[-1] == c) {
        fp->p--;
        fp->r++;
        return c;
    }
    fp->ur = fp->r;
    fp->up = fp->p;
    e->ub.base = fp->ubuf;
    e->ub.size = sizeof(fp->ubuf);
    fp->p = &fp->ubuf[sizeof(fp->ubuf) - 1];
    *fp->p = (u8)c;
    fp->r = 1;
    return c;
}

/* ----------------------------------------------------------------- position (the lock held) */

static i64 file_tell(sfile *fp)
{
    i64 at;
    g_sflush(fp);
    at = call_seek(fp, 0, 1);
    if (at == -1) return -1;
    if (fp->flags & S_RD) at -= fp->r + (HAS_UB(fp) ? fp->ur : 0);
    else if ((fp->flags & S_WR) && fp->p) at += fp->p - fp->bf.base;
    return at;
}

static int file_seek(sfile *fp, i64 offset, int whence, bool wide)
{
    if (whence == 1) {
        const i64 at = file_tell(fp);
        if (at == -1) return -1;
        offset += at;
        whence = 0;
    } else if (whence != 0 && whence != 2) {
        mg_set_errno(GE_INVAL);
        return -1;
    }
    if (!wide && sizeof(goff) == 4 && offset > 0x7FFFFFFF) {
        mg_set_errno(GE_OVERFLOW);
        return -1;
    }
    if (!fp->bf.base) g_smakebuf(fp);
    if (g_sflush(fp) || call_seek(fp, offset, whence) == -1) return -1;
    drop_ub(fp);
    fp->p = fp->bf.base;
    fp->r = 0;
    SF_SET(fp, fp->flags & ~S_EOF);
    return 0;
}

/* ------------------------------------------------------------ open, close */

/* bionic's __sflags: a mode's flags for the stream, and for open. 0 for none, EINVAL. */
static int g_sflags(const char *mode, int *open_flags)
{
    int flags, how, more;
    switch (*mode++) {
    case 'r': flags = S_RD; how = 0; more = 0; break;
    case 'w': flags = S_WR; how = 1; more = 0100 | 01000; break;       /* O_CREAT, O_TRUNC */
    case 'a': flags = S_WR; how = 1; more = 0100 | 02000; break;       /* O_CREAT, O_APPEND */
    default: mg_set_errno(GE_INVAL); return 0;
    }
    for (; *mode; mode++) {
        if (*mode == '+') { flags = S_RW; how = 2; }
        else if (*mode == 'e') more |= 02000000;
        else if (*mode == 'x' && (more & 0100)) more |= 0200;
    }
    *open_flags = how | more;
    return flags;
}

static void *g_fopen(const char *path, const char *mode)
{
    int how = 0, flags, fd;
    sfile *fp;
    mg_trace("fopen(%s, %s)", path ? path : "(null)", mode ? mode : "(null)");
    if (!path || !mode) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    if (!(flags = g_sflags(mode, &how))) return NULL;
    /* (Through libc.so's open, as bionic's fopen opens: an app's hook on __openat sees it. mg_guest_open.) */
    fd = mg_guest_open(path, how, 0666);
    if (fd < 0) return NULL;
    fp = sf_of_fd((sfile *)g_sfp(), fd, flags);
    /* (Opened to append it stands at the file's end from the start, as bionic's: ftell says how long the file is, which a download that goes
       on asks. It said 0.) */
    if (mode[0] == 'a') mg_fd_seek(fd, 0, 2);
    return fp;
}

static void *g_fdopen(int fd, const char *mode)
{
    int how = 0, flags, has;
    if (!mode) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    if (!(flags = g_sflags(mode, &how))) return NULL;
    /* (Of no descriptor there is no stream, EBADF, nor one of a file for what it was not opened to, EINVAL: bionic's.) */
    if ((has = mg_fd_mode(fd)) < 0) return NULL;
    if (has != 2 && has != (how & 3)) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    if (mode[0] == 'a') mg_fd_seek(fd, 0, 2);
    return sf_of_fd((sfile *)g_sfp(), fd, flags);
}

/* The buffers and all that was in them gone. */
static void empty(sfile *fp)
{
    if (fp->flags & S_MBF) mg_g_free(fp->bf.base);
    drop_ub(fp);
    if (fp->lb.base) mg_g_free(fp->lb.base);
    fp->bf.base = fp->lb.base = fp->p = NULL;
    fp->bf.size = fp->lb.size = 0;
    fp->r = fp->w = fp->lbfsize = 0;
}

/* fclose, and pclose: of popen's stream, what the command said as it ended. */
static int g_fclose(void *f)
{
    typedef int (*waitpid_fn)(int, int *, int);
    sfile *fp = sf_(f);
    srest *held, *x;
    int r, pid;
    if (!fp) return -1;
    if (!fp->flags) {
        mg_set_errno(GE_BADF);
        return -1;
    }
    held = hold(fp);
    r = g_sflush(fp);
    if (call_close(fp) < 0) r = -1;
    empty(fp);
    pid = EXT(fp)->popen_pid;
    EXT(fp)->popen_pid = 0;
    if ((x = rest_of(fp)) != NULL && x->no_shell) r = 127 << 8;
    if (pid > 0) {
        int status = 0, got;
        do got = ((waitpid_fn)mg_bionic_find("waitpid"))(pid, &status, 0); while (got < 0 && *mg_errno_ptr() == GE_INTR);
        if (got >= 0) r = status;
    }
    fp->file = -1;
    SF_SET(fp, 0);
    let_go(held);
    return r;
}

static void *g_freopen(const char *path, const char *mode, void *f)
{
    sfile *fp = sf_(f);
    srest *held;
    char own[32];
    int how = 0, flags, fd, was, error;
    /* (With no path the same file, in the new mode.) */
    if (!path) {
        snprintf(own, sizeof(own), "/proc/self/fd/%d", (int)fp->file);
        path = own;
    }
    if (!(flags = g_sflags(mode, &how))) {
        g_fclose(fp);
        return NULL;
    }
    held = hold(fp);
    was = fp->flags ? fp->file : -1;
    if (!fp->flags) SF_SET(fp, S_EOF);                     /* (held on to: one that was closed may be opened again so) */
    g_sflush(fp);
    if (was < 0) call_close(fp);
    fd = mg_guest_open(path, how, 0666);
    error = *mg_errno_ptr();
    empty(fp);
    if (fd < 0) {
        if (was >= 0) call_close(fp);
        SF_SET(fp, 0);
        fp->file = -1;
        mg_set_errno(error);
        let_go(held);
        return NULL;
    }
    /* The descriptor's number stays: stdout's is 1 whatever file it is now. */
    if (was >= 0 && fd != was) {
        if (((int (*)(int, int, int))mg_bionic_find("dup3"))(fd, was, how & 02000000) >= 0) {
            mg_guest_close(fd);
            fd = was;
        } else {
            mg_guest_close(was);
        }
    }
    sf_of_fd(fp, fd, flags);
    if (mode[0] == 'a') mg_fd_seek(fd, 0, 2);
    let_go(held);
    return fp;
}

static int g_fflush(void *f)
{
    sfile *fp = sf_(f);
    srest *held;
    int r = -1;
    if (!fp) return walk(flush_one);
    held = hold(fp);
    if (fp->flags & (S_WR | S_RW)) r = g_sflush(fp);
    else mg_set_errno(GE_BADF);
    let_go(held);
    return r;
}

/* ---------------------------------------- streams of functions: the app's, and these here over memory */

static sfile *of_functions(void *cookie, mg_addr readfn, mg_addr writefn, mg_addr closefn)
{
    sfile *fp;
    if (!readfn && !writefn) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    fp = (sfile *)g_sfp();
    fp->cookie = cookie;
    fp->read = readfn;
    fp->write = writefn;
    fp->close = closefn;
    SF_SET(fp, readfn && writefn ? S_RW : readfn ? S_RD : S_WR);
    return fp;
}
static void *g_funopen(void *cookie, mg_addr readfn, mg_addr writefn, mg_addr seekfn, mg_addr closefn)
{
    sfile *fp = of_functions(cookie, readfn, writefn, closefn);
    if (fp) fp->seek = seekfn;
    return fp;
}
static void *g_funopen64(void *cookie, mg_addr readfn, mg_addr writefn, mg_addr seekfn, mg_addr closefn)
{
    sfile *fp = of_functions(cookie, readfn, writefn, closefn);
    if (fp) EXT(fp)->seek64 = seekfn;
    return fp;
}

/* open_memstream and open_wmemstream: what is written, in memory of the app's that grows, and where it is and how much. */
typedef struct memstream {
    char **ptr;
    size_t *size;
    char *mem;
    size_t pos, len, cap;          /* (of an open_wmemstream's characters) */
    bool wide;
    u8 half[4], half_n;            /* a wide one's next character, as far as its bytes have come */
} memstream;

static bool mem_room(memstream *m, size_t end)
{
    const size_t each = m->wide ? 4 : 1;
    size_t cap = m->cap;
    char *more;
    if (end + 1 <= cap) return true;
    cap = cap * 2 > end + 1 ? cap * 2 : end + 1;
    more = (char *)mg_g_realloc(m->mem, cap * each);
    if (!more) return false;
    memset(more + m->cap * each, 0, (cap - m->cap) * each);
    m->mem = more;
    m->cap = cap;
    return true;
}
static int mem_write(void *cookie, const char *buf, int n)
{
    memstream *m = (memstream *)cookie;
    int i;
    if (!m->wide) {
        if (!mem_room(m, m->pos + (size_t)n)) return -1;
        memcpy(m->mem + m->pos, buf, (size_t)n);
        m->pos += (size_t)n;
        if (m->pos > m->len) m->mem[m->len = m->pos] = 0;
    } else {
        for (i = 0; i < n; i++) {
            u32 c;
            int k, of;
            m->half[m->half_n++] = (u8)buf[i];
            of = m->half[0] < 0x80 ? 1 : m->half[0] < 0xE0 ? 2 : m->half[0] < 0xF0 ? 3 : 4;
            if (m->half_n < of) continue;
            c = of == 1 ? m->half[0] : m->half[0] & (0x7Fu >> of);
            for (k = 1; k < of; k++) c = c << 6 | (m->half[k] & 0x3Fu);
            m->half_n = 0;
            if (!mem_room(m, m->pos + 1)) return -1;
            ((u32 *)(void *)m->mem)[m->pos++] = c;
            if (m->pos > m->len) ((u32 *)(void *)m->mem)[m->len = m->pos] = 0;
        }
    }
    *m->ptr = m->mem;
    *m->size = m->pos;
    return n;
}
static i64 mem_seek(void *cookie, i64 offset, int whence)
{
    memstream *m = (memstream *)cookie;
    const i64 at = offset + (whence == 1 ? (i64)m->pos : whence == 2 ? (i64)m->len : 0);
    if (at < 0 || at > 0x7FFFFFFF) {
        mg_set_errno(GE_OVERFLOW);
        return -1;
    }
    m->pos = (size_t)at;
    return at;
}
static int cookie_free(void *cookie) { free(cookie); return 0; }

static void *memstream_new(char **ptr, size_t *size, bool wide)
{
    memstream *m;
    sfile *fp;
    if (!ptr || !size) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    m = (memstream *)mg_alloc(sizeof(*m));
    m->ptr = ptr;
    m->size = size;
    m->wide = wide;
    if (!mem_room(m, wide ? 15 : 63)) {
        free(m);
        mg_set_errno(GE_NOMEM);
        return NULL;
    }
    *ptr = m->mem;
    *size = 0;
    fp = of_functions(m, 0, ENTRY(mem_write), ENTRY(cookie_free));
    EXT(fp)->seek64 = ENTRY(mem_seek);
    /* (Not buffered: `*ptr` and `*size` are right after each call, not after fflush and fclose alone.) */
    SF_SET(fp, S_WR | S_NBF);
    return fp;
}
static void *g_open_memstream(char **ptr, size_t *size) { return memstream_new(ptr, size, false); }
static void *g_open_wmemstream(u32 **ptr, size_t *size) { return memstream_new((char **)ptr, size, true); }

/* fmemopen: a stream over the caller's memory, or over some of its own: how long that is, where the stream is and where what is in it ends. */
typedef struct memfile { u8 *mem; size_t size, pos, len; bool own, update; } memfile;

static int memfile_read(void *cookie, char *buf, int n)
{
    memfile *m = (memfile *)cookie;
    const size_t left = m->pos < m->len ? m->len - m->pos : 0;
    if ((size_t)n > left) n = (int)left;
    memcpy(buf, m->mem + m->pos, (size_t)n);
    m->pos += (size_t)n;
    return n;
}
static int memfile_write(void *cookie, const char *buf, int n)
{
    memfile *m = (memfile *)cookie;
    const size_t left = m->size - m->pos;
    if ((size_t)n > left) n = (int)left;
    memcpy(m->mem + m->pos, buf, (size_t)n);
    m->pos += (size_t)n;
    if (m->pos >= m->len) {
        /* (A zero after what was written, where there is room; at the memory's very end only of a stream for writing alone.) */
        m->len = m->pos;
        if (m->len < m->size) m->mem[m->len] = 0;
        else if (!m->update) m->mem[m->size - 1] = 0;
    }
    return n;
}
static i64 memfile_seek(void *cookie, i64 offset, int whence)
{
    memfile *m = (memfile *)cookie;
    const i64 at = offset + (whence == 1 ? (i64)m->pos : whence == 2 ? (i64)m->len : 0);
    if (at < 0 || at > (i64)m->size) {
        mg_set_errno(GE_OVERFLOW);
        return -1;
    }
    m->pos = (size_t)at;
    return at;
}
static int memfile_close(void *cookie)
{
    memfile *m = (memfile *)cookie;
    if (m->own) mg_g_free(m->mem);
    free(m);
    return 0;
}
static void *g_fmemopen(void *buf, size_t size, const char *mode)
{
    int how = 0, flags;
    sfile *fp;
    memfile *m;
    if (!size || !mode || !(flags = g_sflags(mode, &how))) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    m = (memfile *)mg_alloc(sizeof(*m));
    m->size = size;
    m->update = flags == S_RW;
    m->len = mode[0] == 'r' ? size : 0;
    if (!buf) {
        m->own = true;
        buf = mg_g_malloc(size);
        if (!buf) {
            free(m);
            mg_set_errno(GE_NOMEM);
            return NULL;
        }
        memset(buf, 0, size);
    }
    m->mem = (u8 *)buf;
    if (how & 01000) {                             /* O_TRUNC */
        m->mem[0] = 0;
        m->len = 0;
    }
    if (mode[0] == 'a') {
        const u8 *end = (const u8 *)memchr(buf, 0, size);
        m->pos = m->len = end ? (size_t)(end - m->mem) : size;
    }
    fp = of_functions(m, flags & (S_RD | S_RW) ? ENTRY(memfile_read) : 0, flags & (S_WR | S_RW) ? ENTRY(memfile_write) : 0, ENTRY(memfile_close));
    EXT(fp)->seek64 = ENTRY(memfile_seek);
    if (flags != S_RD) SF_SET(fp, flags | S_NBF);          /* (what is written is in the memory at once) */
    return fp;
}

/* tmpfile: a file of no name, as bionic makes it: one of its own in TMPDIR, unlinked at once, and gone with its stream. (It had a name, and stayed.) */
static void *g_tmpfile(void)
{
    const char *(*getenv_)(const char *) = (const char *(*)(const char *))mg_bionic_find("getenv");
    const char *dir = getenv_ ? getenv_("TMPDIR") : NULL;
    char *path = mg_sprintf("%s/tmp.XXXXXXXXXX", dir && *dir ? dir : "/data/local/tmp");
    const int fd = ((int (*)(char *))mg_bionic_find("mkstemp"))(path);
    if (fd >= 0) ((int (*)(const char *))mg_bionic_find("unlink"))(path);
    free(path);
    return fd < 0 ? NULL : sf_of_fd((sfile *)g_sfp(), fd, S_RW);
}

/*
 * popen and pclose as bionic's: a pipe, a child that takes its end as stdout ("r") or stdin ("w") and execs
 * "/system/bin/sh -c cmd", the other end the stream; pclose closes it and waits for the child, its status pclose's
 * result. The child is Megler's own shell on a thread of this process (adb/mg_sh.h); what else it would have of the app's
 * -- its standard input or output, its errors -- is the app's own. With the flag no-shell there is none: the stream reads
 * nothing (or its writes meet a pipe no one reads) and pclose says 127 << 8, as on an Android without sh. (Up to
 * 0.1.0.1014 it was so always: DeepSeek's libsmsdk.so asks "cat /proc/sys/kernel/random/boot_id" and four more so.) A
 * stream popen did not make: pclose -1, ECHILD.
 */
static void *g_popen(const char *cmd, const char *mode)
{
    typedef int (*pipe2_fn)(int *, int);
    typedef int (*fd_fn)(int);
    bool r = mode && mode[0] == 'r', w = mode && mode[0] == 'w', cloexec = mode && strchr(mode, 'e');
    int fds[2], mine, theirs, pid = -1;
    sfile *fp;
    if (!cmd || (!r && !w) || (mode[1] && strcmp(mode + 1, "e"))) {
        mg_set_errno(GE_INVAL);
        return NULL;
    }
    if (((pipe2_fn)mg_bionic_find("pipe2"))(fds, 02000000 /* O_CLOEXEC */) != 0) return NULL;
    mine = r ? fds[0] : fds[1];
    theirs = r ? fds[1] : fds[0];
    if (mg_sh_has("/system/bin/sh")) {
        const fd_fn dup_ = (fd_fn)mg_bionic_find("dup");
        char *argv[4];
        argv[0] = (char *)"sh";
        argv[1] = (char *)"-c";
        argv[2] = (char *)cmd;
        argv[3] = NULL;
        pid = mg_sh_start(argv, r ? dup_(0) : theirs, r ? theirs : dup_(1), dup_(2), NULL, "popen");
        if (pid < 0) {
            mg_fd_close(mine);
            return NULL;
        }
    } else {
        mg_note_once("popen: there is no /system/bin/sh to run a command: its stream reads nothing, and pclose says 127 as "
                     "Android's does when the shell cannot be run");
        mg_fd_close(theirs);
    }
    if (!cloexec) ((int (*)(int, int, uintptr_t))mg_bionic_find("fcntl"))(mine, 2 /* F_SETFD */, 0);
    fp = sf_of_fd((sfile *)g_sfp(), mine, r ? S_RD : S_WR);
    if (pid <= 0) mg_info("popen(\"%s\", \"%s\"): no shell here", cmd, mode);
    if (pid > 0) EXT(fp)->popen_pid = pid;
    else rest_of(fp)->no_shell = true;
    return fp;
}
static int g_pclose(void *f)
{
    sfile *fp = sf_(f);
    srest *x = fp ? rest_of(fp) : NULL;
    if (!x || !fp->flags || (!x->ext.popen_pid && !x->no_shell)) {
        mg_set_errno(GE_CHILD);
        return -1;
    }
    return g_fclose(fp);
}

/* ---------------------------------------------------------- reading, writing */

/* A function of the lock's length: `what` in terms of fp. */
#define HELD(type, what) do { srest *held_ = hold(fp); type r_ = (what); let_go(held_); return r_; } while (0)

static size_t some_read(void *buf, size_t size, size_t count, sfile *fp)
{
    const u64 total = (u64)size * count;
    if (!total || total > 0x7FFFFFFFu) return 0;
    return file_read(fp, buf, (size_t)total) / size;
}
static size_t g_fread(void *buf, size_t size, size_t count, void *f) { sfile *fp = sf_(f); HELD(size_t, some_read(buf, size, count, fp)); }
static size_t g_fread_unlocked(void *buf, size_t size, size_t count, void *f) { return some_read(buf, size, count, sf_(f)); }

static size_t some_written(const void *buf, size_t size, size_t count, sfile *fp)
{
    const u64 total = (u64)size * count;
    if (!total || total > 0x7FFFFFFFu) return 0;
    turn(fp, -1);
    return file_write(fp, buf, (size_t)total) / size;
}
static size_t g_fwrite(const void *buf, size_t size, size_t count, void *f) { sfile *fp = sf_(f); HELD(size_t, some_written(buf, size, count, fp)); }
static size_t g_fwrite_unlocked(const void *buf, size_t size, size_t count, void *f) { return some_written(buf, size, count, sf_(f)); }

/* Bytes to a stream from the rest of the file (printf's text): all of them, or not. */
static bool put(void *f, const void *data, size_t n) { sfile *fp = sf_(f); HELD(bool, (turn(fp, -1), file_write(fp, data, n) == n)); }

static int g_fgetc(void *f) { sfile *fp = sf_(f); HELD(int, file_getc(fp)); }
static int g_fgetc_unlocked(void *f) { return file_getc(sf_(f)); }
static int g_getchar(void) { return g_fgetc(g_stdin_ptr); }
static int g_ungetc(int c, void *f) { sfile *fp = sf_(f); HELD(int, file_ungetc(c, fp)); }
static int g_fputc(int c, void *f) { sfile *fp = sf_(f); HELD(int, file_putc(c, fp)); }
static int g_fputc_unlocked(int c, void *f) { return file_putc(c, sf_(f)); }

/*
 * fputwc, fgetwc and ungetwc: a wide character on a stream as UTF-8, bionic's only multibyte encoding. WEOF is
 * 0xFFFFFFFF; a byte sequence that is not UTF-8 is EILSEQ. ungetwc gives back any character.
 */
#define G_WEOF 0xFFFFFFFFu
static u32 utf8_encode(u32 c, u8 *out)
{
    if (c < 0x80) { out[0] = (u8)c; return 1; }
    if (c < 0x800) { out[0] = (u8)(0xC0 | c >> 6); out[1] = (u8)(0x80 | (c & 0x3F)); return 2; }
    if (c < 0x10000) { out[0] = (u8)(0xE0 | c >> 12); out[1] = (u8)(0x80 | (c >> 6 & 0x3F)); out[2] = (u8)(0x80 | (c & 0x3F)); return 3; }
    if (c < 0x110000) {
        out[0] = (u8)(0xF0 | c >> 18); out[1] = (u8)(0x80 | (c >> 12 & 0x3F)); out[2] = (u8)(0x80 | (c >> 6 & 0x3F)); out[3] = (u8)(0x80 | (c & 0x3F));
        return 4;
    }
    return 0;
}

static u32 wide_put(u32 c, sfile *fp)
{
    u8 b[4];
    const u32 n = utf8_encode(c, b);
    turn(fp, 1);
    if (!n) {
        mg_set_errno(GE_ILSEQ);
        return G_WEOF;
    }
    return file_write(fp, b, n) == n ? c : G_WEOF;
}
static u32 g_fputwc(u32 c, void *f) { sfile *fp = sf_(f); HELD(u32, wide_put(c, fp)); }

static u32 wide_get(sfile *fp)
{
    int c, more, i;
    u32 w;
    turn(fp, 1);
    c = file_getc(fp);
    if (c < 0) return G_WEOF;
    if (c < 0x80) return (u32)c;
    if ((c & 0xE0) == 0xC0) { more = 1; w = (u32)c & 0x1F; }
    else if ((c & 0xF0) == 0xE0) { more = 2; w = (u32)c & 0x0F; }
    else if ((c & 0xF8) == 0xF0) { more = 3; w = (u32)c & 0x07; }
    else { mg_set_errno(GE_ILSEQ); return G_WEOF; }
    for (i = 0; i < more; i++) {
        c = file_getc(fp);
        if (c < 0 || (c & 0xC0) != 0x80) {
            mg_set_errno(GE_ILSEQ);
            return G_WEOF;
        }
        w = w << 6 | ((u32)c & 0x3F);
    }
    return w;
}
static u32 g_fgetwc(void *f) { sfile *fp = sf_(f); HELD(u32, wide_get(fp)); }

static u32 g_getwchar(void) { return g_fgetwc(g_stdin_ptr); }
static u32 g_putwchar(u32 c) { return g_fputwc(c, g_stdout_ptr); }
static u32 *g_fgetws(u32 *buf, int n, void *f)
{
    sfile *fp = sf_(f);
    srest *held;
    int i = 0;
    u32 c = 0;
    if (n <= 0) return NULL;
    held = hold(fp);
    while (i < n - 1 && (c = wide_get(fp)) != G_WEOF) {
        buf[i++] = c;
        if (c == '\n') break;
    }
    let_go(held);
    if (!i && n > 1) return NULL;
    buf[i] = 0;
    return buf;
}
static int g_fputws(const u32 *s, void *f)
{
    sfile *fp = sf_(f);
    srest *held = hold(fp);
    int r = 0;
    for (; *s && !r; s++) if (wide_put(*s, fp) == G_WEOF) r = -1;
    let_go(held);
    return r;
}
static int g_fwide(void *f, int mode)
{
    sfile *fp = sf_(f);
    if (mode) turn(fp, mode > 0 ? 1 : -1);
    return EXT(fp)->wide.mode;
}
static u32 wide_back(u32 c, sfile *fp)
{
    u8 b[4];
    u32 n = c == G_WEOF ? 0 : utf8_encode(c, b);
    if (!n) return G_WEOF;
    turn(fp, 1);
    while (n--) if (file_ungetc(b[n], fp) < 0) return G_WEOF;
    return c;
}
static u32 g_ungetwc(u32 c, void *f) { sfile *fp = sf_(f); HELD(u32, wide_back(c, fp)); }
static int g_putchar(int c) { return g_fputc(c, g_stdout_ptr); }

/* A line, or as much of it as there is room for (`n` with the zero after it). */
static char *line_read(char *buf, int n, sfile *fp)
{
    char *s = buf;
    turn(fp, -1);
    for (n--; n > 0;) {
        const u8 *end;
        size_t len;
        if (fp->r <= 0 && g_srefill(fp)) {
            if (s == buf) return NULL;
            break;
        }
        len = fp->r < n ? (size_t)fp->r : (size_t)n;
        end = (const u8 *)memchr(fp->p, '\n', len);
        if (end) len = (size_t)(end - fp->p) + 1;
        memcpy(s, fp->p, len);
        fp->p += len;
        fp->r -= (i32)len;
        s += len;
        n -= (int)len;
        if (end) break;
    }
    *s = 0;
    return buf;
}
static char *g_fgets(char *buf, int n, void *f)
{
    sfile *fp = sf_(f);
    if (n <= 0) return NULL;
    HELD(char *, line_read(buf, n, fp));
}
static char *g_fgets_unlocked(char *buf, int n, void *f) { return n <= 0 ? NULL : line_read(buf, n, sf_(f)); }
static char *g_fgets_chk(char *buf, int n, void *fp, size_t cap) { (void)cap; return g_fgets(buf, n, fp); }

static int g_fputs(const char *s, void *f) { return put(f, s, strlen(s)) ? 0 : -1; }

static int g_puts(const char *s)
{
    sfile *fp = sf_(g_stdout_ptr);
    HELD(int, (turn(fp, -1), file_write(fp, s, strlen(s)) == strlen(s) && file_putc('\n', fp) >= 0) ? 0 : -1);
}

static gssize to_delimiter(char **line, size_t *cap, int delim, sfile *fp)
{
    size_t n = 0;
    bool over = false;
    turn(fp, -1);
    if (!line || !cap) {
        mg_set_errno(GE_INVAL);
        SF_SET(fp, fp->flags | S_ERR);
        return -1;
    }
    if (!*line) *cap = 0;
    while (!over) {
        const u8 *end;
        size_t len;
        if (fp->r <= 0 && g_srefill(fp)) {
            if (fp->flags & S_ERR) return -1;
            break;
        }
        end = (const u8 *)memchr(fp->p, delim, (size_t)fp->r);
        over = end != NULL;
        len = end ? (size_t)(end - fp->p) + 1 : (size_t)fp->r;
        if (n + len + 1 > *cap) {
            size_t more = 128;
            char *bigger;
            while (more < n + len + 1) more *= 2;
            bigger = (char *)mg_g_realloc(*line, more);
            if (!bigger) {
                mg_set_errno(GE_NOMEM);
                SF_SET(fp, fp->flags | S_ERR);
                return -1;
            }
            *line = bigger;
            *cap = more;
        }
        memcpy(*line + n, fp->p, len);
        fp->p += len;
        fp->r -= (i32)len;
        n += len;
    }
    if (*line) (*line)[n] = 0;
    return n ? (gssize)n : -1;
}
static gssize g_getdelim(char **line, size_t *cap, int delim, void *f) { sfile *fp = sf_(f); HELD(gssize, to_delimiter(line, cap, delim, fp)); }
static gssize g_getline(char **line, size_t *cap, void *fp) { return g_getdelim(line, cap, '\n', fp); }

/* gets, as long as the line is: 32-bit Android kept it. */
static char *g_gets(char *buf)
{
    sfile *fp = sf_(g_stdin_ptr);
    srest *held = hold(fp);
    int c, i = 0;
    while ((c = file_getc(fp)) >= 0 && c != '\n') buf[i++] = (char)c;
    let_go(held);
    buf[i] = 0;
    return c < 0 && !i ? NULL : buf;
}
static int g_putw(int w, void *f) { return put(f, &w, sizeof(w)) ? 0 : -1; }
/* fgetln: the next line where it is, with no zero after it, until the stream is next used. */
static char *line_kept(sfile *fp, size_t *len)
{
    size_t n = 0;
    int c;
    while ((c = file_getc(fp)) >= 0) {
        if (n == (size_t)fp->lb.size) {
            const size_t more = n ? n * 2 : 128;
            u8 *bigger = (u8 *)mg_g_realloc(fp->lb.base, more);
            if (!bigger) break;
            fp->lb.base = bigger;
            fp->lb.size = (i32)more;
        }
        fp->lb.base[n++] = (u8)c;
        if (c == '\n') break;
    }
    *len = n;
    return n ? (char *)fp->lb.base : NULL;
}
static char *g_fgetln(void *f, size_t *len) { sfile *fp = sf_(f); HELD(char *, line_kept(fp, len)); }

/* <stdio_ext.h>: what a stream is and has. */
static size_t g_fbufsize(void *f) { return (size_t)sf_(f)->bf.size; }
static int g_flbf(void *f) { return (sf_(f)->flags & S_LBF) != 0; }
static size_t g_fpending(void *f) { const sfile *fp = sf_(f); return fp->flags & S_WR ? (size_t)(fp->p - fp->bf.base) : 0; }
static size_t g_freadahead(void *f) { const sfile *fp = sf_(f); return (size_t)(fp->r + (HAS_UB(fp) ? fp->ur : 0)); }
static int g_freadable(void *f) { return (sf_(f)->flags & (S_RD | S_RW)) != 0; }
static int g_fwritable(void *f) { return (sf_(f)->flags & (S_WR | S_RW)) != 0; }
static int g_freading(void *f) { return (sf_(f)->flags & S_RD) != 0; }
static int g_fwriting(void *f) { return (sf_(f)->flags & S_WR) != 0; }
static void g_fseterr(void *f) { sfile *fp = sf_(f); SF_SET(fp, fp->flags | S_ERR); }
static void g_flushlbf(void) { g_fflush(NULL); }

/* ----------------------------------------------------------------- position */

static int g_fseek(void *f, glong offset, int whence) { sfile *fp = sf_(f); HELD(int, file_seek(fp, offset, whence, false)); }
static int g_fseeko64(void *f, i64 offset, int whence) { sfile *fp = sf_(f); HELD(int, file_seek(fp, offset, whence, true)); }
static i64 g_ftello64(void *f) { sfile *fp = sf_(f); HELD(i64, file_tell(fp)); }
static glong g_ftell(void *f)
{
    const i64 at = g_ftello64(f);
    if (sizeof(glong) == 4 && at > 0x7FFFFFFF) {
        mg_set_errno(GE_OVERFLOW);
        return -1;
    }
    return (glong)at;
}
static void g_rewind(void *f)
{
    sfile *fp = sf_(f);
    srest *held = hold(fp);
    file_seek(fp, 0, 0, true);
    SF_SET(fp, fp->flags & ~(S_ERR | S_EOF));
    let_go(held);
}
/* fpos_t is an off_t in bionic, a long (32 bits in 32-bit Android); fpos64_t 64 bits. */
static int g_fgetpos64(void *f, i64 *pos) { *pos = g_ftello64(f); return *pos == -1 ? -1 : 0; }
static int g_fsetpos64(void *f, const i64 *pos) { return g_fseeko64(f, *pos, 0); }
static int g_fgetpos(void *f, goff *pos) { *pos = (goff)g_ftell(f); return *pos == (goff)-1 ? -1 : 0; }
static int g_fsetpos(void *f, const goff *pos) { return g_fseek(f, (glong)*pos, 0); }

static int g_feof(void *f) { return (sf_(f)->flags & S_EOF) != 0; }
static int g_ferror(void *f) { return (sf_(f)->flags & S_ERR) != 0; }
static int g_fileno(void *f)
{
    const int fd = sf_(f)->file;
    if (fd == -1) mg_set_errno(GE_BADF);
    return fd;
}
static void g_clearerr(void *f)
{
    sfile *fp = sf_(f);
    srest *held = hold(fp);
    SF_SET(fp, fp->flags & ~(S_EOF | S_ERR));
    let_go(held);
}

static int buffer_by(sfile *fp, char *buf, int mode, size_t size)
{
    int flags, r = 0;
    if (mode != 2 && ((mode != 0 && mode != 1) || size > 0x7FFFFFFFu)) return -1;       /* _IOFBF 0, _IOLBF 1, _IONBF 2 */
    /* (What goes to the log goes there as it is written: mg_stdio_init.) */
    if ((fp == STD(1) || fp == STD(2)) && fp->file == (fp == STD(1) ? 1 : 2) && (fp->flags & S_NBF)) return 0;
    g_sflush(fp);
    drop_ub(fp);
    fp->r = fp->lbfsize = 0;
    flags = fp->flags;
    if (flags & S_MBF) mg_g_free(fp->bf.base);
    flags &= ~(S_LBF | S_NBF | S_MBF | S_EOF);
    if (mode != 2) {
        const size_t own = fp->file < 0 ? G_BUFSIZ : BUF_SIZE;
        if (!size) {
            buf = NULL;
            size = own;
        }
        if (!buf) {
            buf = (char *)mg_g_malloc(size);
            if (!buf) {
                r = -1;
                if (size != own) buf = (char *)mg_g_malloc(size = own);
            }
            if (buf) flags |= S_MBF;
        }
    }
    if (mode == 2 || !buf) {
        SF_SET(fp, flags | S_NBF);
        fp->w = 0;
        fp->bf.base = fp->p = fp->nbuf;
        fp->bf.size = 1;
        return r;
    }
    if (mode == 1) flags |= S_LBF;
    SF_SET(fp, flags);
    fp->bf.base = fp->p = (u8 *)buf;
    fp->bf.size = (i32)size;
    fp->w = 0;
    if ((flags & S_WR) && (flags & S_LBF)) fp->lbfsize = -(i32)size;
    else if (flags & S_WR) fp->w = (i32)size;
    return r;
}
static int g_setvbuf(void *f, char *buf, int mode, size_t size) { sfile *fp = sf_(f); HELD(int, buffer_by(fp, buf, mode, size)); }
static void g_setbuf(void *f, char *buf) { g_setvbuf(f, buf, buf ? 0 : 2, G_BUFSIZ); }
static void g_setbuffer(void *f, char *buf, int size) { g_setvbuf(f, buf, buf ? 0 : 2, (size_t)size); }
static int g_setlinebuf(void *f) { return g_setvbuf(f, NULL, 1, 0); }
static int g_fpurge(void *f)
{
    sfile *fp = sf_(f);
    srest *held;
    if (!fp->flags) {
        mg_set_errno(GE_BADF);
        return -1;
    }
    held = hold(fp);
    drop_ub(fp);
    fp->p = fp->bf.base;
    fp->r = 0;
    fp->w = fp->flags & (S_LBF | S_NBF) ? 0 : (i32)fp->bf.size;
    let_go(held);
    return 0;
}
static int g_sflush_held(void *f) { sfile *fp = sf_(f); HELD(int, g_sflush(fp)); }

/* ----------------------------------------------------------------- printf */

static int g_vsnprintf(char *buf, size_t n, const char *fmt, va_list ap) { return mg_guest_vsnprintf(buf, n, fmt, ap); }
static int g_vsprintf(char *buf, const char *fmt, va_list ap) { return mg_guest_vsnprintf(buf, 0x7FFFFFFF, fmt, ap); }

static int g_snprintf(char *buf, size_t n, const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = mg_guest_vsnprintf(buf, n, fmt, ap);
    va_end(ap);
    return r;
}

static int g_sprintf(char *buf, const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = mg_guest_vsnprintf(buf, 0x7FFFFFFF, fmt, ap);
    va_end(ap);
    return r;
}

static int g_vsnprintf_chk(char *buf, size_t n, int flags, size_t cap, const char *fmt, va_list ap)
{
    (void)flags; (void)cap;
    return mg_guest_vsnprintf(buf, n, fmt, ap);
}
static int g_vsprintf_chk(char *buf, int flags, size_t cap, const char *fmt, va_list ap)
{
    (void)flags;
    return mg_guest_vsnprintf(buf, cap ? cap : 0x7FFFFFFF, fmt, ap);
}
static int g_snprintf_chk(char *buf, size_t n, int flags, size_t cap, const char *fmt, ...)
{
    va_list ap;
    int r;
    (void)flags; (void)cap;
    va_start(ap, fmt);
    r = mg_guest_vsnprintf(buf, n, fmt, ap);
    va_end(ap);
    return r;
}
static int g_sprintf_chk(char *buf, int flags, size_t cap, const char *fmt, ...)
{
    va_list ap;
    int r;
    (void)flags;
    va_start(ap, fmt);
    r = mg_guest_vsnprintf(buf, cap ? cap : 0x7FFFFFFF, fmt, ap);
    va_end(ap);
    return r;
}

/* Formatted text of any length, malloc'd by the host's allocator; -1 on a bad format. */
static int format_alloc(char **out, const char *fmt, va_list ap)
{
    va_list ap2;
    char small[256];
    int n;
    va_copy(ap2, ap);
    n = mg_guest_vsnprintf(small, sizeof(small), fmt, ap);
    if (n < 0) {
        va_end(ap2);
        return -1;
    }
    *out = (char *)mg_alloc((size_t)n + 1);
    if ((size_t)n < sizeof(small)) memcpy(*out, small, (size_t)n + 1);
    else mg_guest_vsnprintf(*out, (size_t)n + 1, fmt, ap2);
    va_end(ap2);
    return n;
}

static int g_vfprintf(void *fp, const char *fmt, va_list ap)
{
    char *text;
    int n = format_alloc(&text, fmt, ap);
    if (n < 0) return -1;
    if (!put(fp, text, (size_t)n)) n = -1;
    free(text);
    return n;
}

static int g_fprintf(void *fp, const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vfprintf(fp, fmt, ap);
    va_end(ap);
    return r;
}

static int g_vprintf(const char *fmt, va_list ap) { return g_vfprintf(g_stdout_ptr, fmt, ap); }

static int g_printf(const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vfprintf(g_stdout_ptr, fmt, ap);
    va_end(ap);
    return r;
}

static int g_fprintf_chk(void *fp, int flags, const char *fmt, ...)
{
    va_list ap;
    int r;
    (void)flags;
    va_start(ap, fmt);
    r = g_vfprintf(fp, fmt, ap);
    va_end(ap);
    return r;
}
static int g_vfprintf_chk(void *fp, int flags, const char *fmt, va_list ap) { (void)flags; return g_vfprintf(fp, fmt, ap); }
static int g_printf_chk(int flags, const char *fmt, ...)
{
    va_list ap;
    int r;
    (void)flags;
    va_start(ap, fmt);
    r = g_vfprintf(g_stdout_ptr, fmt, ap);
    va_end(ap);
    return r;
}

static int g_vasprintf(char **out, const char *fmt, va_list ap)
{
    char *text;
    int n = format_alloc(&text, fmt, ap);
    if (n < 0) {
        *out = NULL;
        return -1;
    }
    /* The guest will free() it. */
    *out = mg_g_strdup(text);
    free(text);
    return *out ? n : -1;
}

static int g_asprintf(char **out, const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vasprintf(out, fmt, ap);
    va_end(ap);
    return r;
}

static int g_vdprintf(int fd, const char *fmt, va_list ap)
{
    char *text;
    int n = format_alloc(&text, fmt, ap);
    if (n < 0) return -1;
    mg_fd_write(fd, text, (u32)n);
    free(text);
    return n;
}

static int g_dprintf(int fd, const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vdprintf(fd, fmt, ap);
    va_end(ap);
    return r;
}

/* The wide ones: the text made wide (mg_libc_wchar.c), and written as UTF-8. */
static int g_vfwprintf(void *fp, const u32 *fmt, va_list ap)
{
    u32 *text = NULL;
    int n = mg_wformat(&text, fmt, ap);
    if (n >= 0 && g_fputws(text, fp)) n = -1;
    free(text);
    return n;
}
static int g_vwprintf(const u32 *fmt, va_list ap) { return g_vfwprintf(g_stdout_ptr, fmt, ap); }
static int g_fwprintf(void *fp, const u32 *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vfwprintf(fp, fmt, ap);
    va_end(ap);
    return r;
}
static int g_wprintf(const u32 *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vfwprintf(g_stdout_ptr, fmt, ap);
    va_end(ap);
    return r;
}

static void g_perror(const char *s)
{
    typedef char *(*strerror_fn)(int);
    const char *text = ((strerror_fn)mg_bionic_find("strerror"))(*mg_errno_ptr());
    if (s && *s) mg_log(MG_LOG_WARN, "%s: %s", s, text);
    else mg_log(MG_LOG_WARN, "%s", text);
}

/* ------------------------------------------------------------------ scanf */

static int g_vsscanf(const char *s, const char *fmt, va_list ap) { return mg_vsscanf(s, fmt, ap); }

static int g_sscanf(const char *s, const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = mg_vsscanf(s, fmt, ap);
    va_end(ap);
    return r;
}

static int g_vfscanf(void *f, const char *fmt, va_list ap)
{
    sfile *fp = sf_(f);
    srest *held = hold(fp);
    const int r = mg_vfscanf(fp, file_getc, file_ungetc, fmt, ap);
    let_go(held);
    return r;
}

static int g_fscanf(void *fp, const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vfscanf(fp, fmt, ap);
    va_end(ap);
    return r;
}

static int g_vscanf(const char *fmt, va_list ap) { return g_vfscanf(g_stdin_ptr, fmt, ap); }
static int g_scanf(const char *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vscanf(fmt, ap);
    va_end(ap);
    return r;
}

/* wscanf from a stream: some of it read ahead, and the stream put back to just after what was taken. */
static int g_vfwscanf(void *f, const u32 *fmt, va_list ap)
{
    sfile *fp = sf_(f);
    srest *held = hold(fp);
    const i64 start = file_tell(fp);
    u32 *text = (u32 *)mg_alloc((BUF_SIZE + 1) * sizeof(u32)), c;
    size_t n = 0, used = 0, i, bytes = 0;
    int r;
    while (n < BUF_SIZE && (c = wide_get(fp)) != G_WEOF) text[n++] = c;
    text[n] = 0;
    r = mg_wscan(text, fmt, ap, &used);
    for (i = 0; i < used; i++) bytes += text[i] < 0x80 ? 1 : text[i] < 0x800 ? 2 : text[i] < 0x10000 ? 3 : 4;
    if (start >= 0 && used < n) file_seek(fp, start + (i64)bytes, 0, true);
    let_go(held);
    free(text);
    return r;
}
static int g_vwscanf(const u32 *fmt, va_list ap) { return g_vfwscanf(g_stdin_ptr, fmt, ap); }
static int g_fwscanf(void *fp, const u32 *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vfwscanf(fp, fmt, ap);
    va_end(ap);
    return r;
}
static int g_wscanf(const u32 *fmt, ...)
{
    va_list ap;
    int r;
    va_start(ap, fmt);
    r = g_vfwscanf(g_stdin_ptr, fmt, ap);
    va_end(ap);
    return r;
}

#define ST(n, f) MG_WRAP(n, f)

const mg_sym mg_tab_stdio[] = {
    ST("fopen", g_fopen), ST("fopen64", g_fopen), ST("fdopen", g_fdopen), ST("freopen", g_freopen), ST("freopen64", g_freopen),
    ST("fclose", g_fclose), ST("fflush", g_fflush), ST("funopen", g_funopen), ST("funopen64", g_funopen64), ST("open_memstream", g_open_memstream),
    ST("tmpfile", g_tmpfile), ST("tmpfile64", g_tmpfile), ST("popen", g_popen), ST("pclose", g_pclose),
    ST("fread", g_fread), ST("fwrite", g_fwrite), ST("fread_unlocked", g_fread_unlocked), ST("fwrite_unlocked", g_fwrite_unlocked),
    ST("__fread_chk", g_fread), ST("__fwrite_chk", g_fwrite),
    ST("fgetc", g_fgetc), ST("getc", g_fgetc), ST("getc_unlocked", g_fgetc_unlocked), ST("getchar", g_getchar), ST("ungetc", g_ungetc),
    ST("fputc", g_fputc), ST("putc", g_fputc), ST("putc_unlocked", g_fputc_unlocked), ST("putchar", g_putchar),
    ST("fputwc", g_fputwc), ST("putwc", g_fputwc), ST("fgetwc", g_fgetwc), ST("getwc", g_fgetwc), ST("ungetwc", g_ungetwc),
    ST("fgets", g_fgets), ST("fgets_unlocked", g_fgets_unlocked), ST("__fgets_chk", g_fgets_chk), ST("fputs", g_fputs), ST("puts", g_puts),
    ST("getline", g_getline), ST("getdelim", g_getdelim), ST("__srget", g_srget), ST("__swbuf", g_swbuf),
    ST("fseek", g_fseek), ST("fseeko", g_fseek), ST("fseeko64", g_fseeko64), ST("ftell", g_ftell), ST("ftello", g_ftell),
    ST("ftello64", g_ftello64), ST("rewind", g_rewind), ST("fgetpos", g_fgetpos), ST("fsetpos", g_fsetpos),
    ST("fgetpos64", g_fgetpos64), ST("fsetpos64", g_fsetpos64),
    ST("feof", g_feof), ST("ferror", g_ferror), ST("fileno", g_fileno), ST("clearerr", g_clearerr),
    ST("feof_unlocked", g_feof), ST("ferror_unlocked", g_ferror), ST("fileno_unlocked", g_fileno),
    ST("setvbuf", g_setvbuf), ST("setbuf", g_setbuf), ST("setbuffer", g_setbuffer), ST("setlinebuf", g_setlinebuf),
    ST("fpurge", g_fpurge), ST("__fpurge", g_fpurge),
    ST("flockfile", g_flockfile), ST("funlockfile", g_funlockfile), ST("ftrylockfile", g_ftrylockfile),
    ST("vsnprintf", g_vsnprintf), ST("vsprintf", g_vsprintf), ST("snprintf", g_snprintf), ST("sprintf", g_sprintf),
    ST("__vsnprintf_chk", g_vsnprintf_chk), ST("__vsprintf_chk", g_vsprintf_chk), ST("__snprintf_chk", g_snprintf_chk),
    ST("__sprintf_chk", g_sprintf_chk),
    ST("vfprintf", g_vfprintf), ST("fprintf", g_fprintf), ST("vprintf", g_vprintf), ST("printf", g_printf),
    ST("__fprintf_chk", g_fprintf_chk), ST("__vfprintf_chk", g_vfprintf_chk), ST("__printf_chk", g_printf_chk),
    ST("vasprintf", g_vasprintf), ST("asprintf", g_asprintf), ST("vdprintf", g_vdprintf), ST("dprintf", g_dprintf),
    ST("perror", g_perror),
    ST("vsscanf", g_vsscanf), ST("sscanf", g_sscanf), ST("vfscanf", g_vfscanf), ST("fscanf", g_fscanf), ST("scanf", g_scanf),
    ST("vscanf", g_vscanf), ST("gets", g_gets), ST("putw", g_putw), ST("fgetln", g_fgetln), ST("fmemopen", g_fmemopen), ST("open_wmemstream", g_open_wmemstream),
    ST("fdprintf", g_dprintf), ST("vfdprintf", g_vdprintf), ST("getchar_unlocked", g_getchar), ST("putchar_unlocked", g_putchar), ST("fgetc_unlocked", g_fgetc_unlocked),
    ST("fputc_unlocked", g_fputc_unlocked), ST("fputs_unlocked", g_fputs), ST("fflush_unlocked", g_fflush), ST("clearerr_unlocked", g_clearerr),
    ST("__fbufsize", g_fbufsize), ST("__flbf", g_flbf), ST("__fpending", g_fpending), ST("__freadahead", g_freadahead), ST("__freadable", g_freadable), ST("__fwritable", g_fwritable),
    ST("__freading", g_freading), ST("__fwriting", g_fwriting), ST("__fseterr", g_fseterr), ST("__fsetlocking", g_fsetlocking), ST("_flushlbf", g_flushlbf),
    ST("getwchar", g_getwchar), ST("putwchar", g_putwchar), ST("fgetws", g_fgetws), ST("fputws", g_fputws), ST("fwide", g_fwide), ST("vfwprintf", g_vfwprintf), ST("vwprintf", g_vwprintf),
    ST("fwprintf", g_fwprintf), ST("wprintf", g_wprintf), ST("vfwscanf", g_vfwscanf), ST("vwscanf", g_vwscanf), ST("fwscanf", g_fwscanf), ST("wscanf", g_wscanf),
    /* (What 32-bit bionic has beside these for old programs, and what an app's own copy of a part of it calls.) */
    ST("__srefill", g_srefill), ST("__swsetup", g_swsetup), ST("__sflags", g_sflags), ST("__sfp", g_sfp), ST("__smakebuf", g_smakebuf), ST("__sflush", g_sflush),
    ST("__sflush_locked", g_sflush_held), ST("__sread", s_read), ST("__swrite", s_write), ST("__sseek", s_seek), ST("__sclose", s_close), ST("_fwalk", g_fwalk),
    MG_DATA("__sF", g_sF), MG_DATA("stdin", &g_stdin_ptr), MG_DATA("stdout", &g_stdout_ptr), MG_DATA("stderr", &g_stderr_ptr),
    MG_END
};

/* For the rest of the layer: the guest's stdout as a FILE. */
void *mg_stdio_stdout(void) { return sf_(g_stdout_ptr); }

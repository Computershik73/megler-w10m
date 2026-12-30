/*
 * What stands under SQLite in place of an operating system: its files, its
 * locks, its mutexes, its clock. See mg_sqlite.h; SQLite itself is compiled
 * by mg_sqlite3.c, with SQLITE_OS_OTHER, which is what makes it ask here.
 */
#include "mg_sqlite.h"

#if defined(MG_HAVE_SQLITE) && MG_HAVE_SQLITE

#include <stdio.h>

#include "sqlite3.h"

#include "../bionic/mg_bionic.h"
#include "../bionic/mg_fd.h"
#include "../host/mg_host.h"
#include "../mg_core.h"

/* The layer's own folder for what it writes (mg_api.c). */
const char *megler_data_dir(void);

/* ---------------------------------------------------------------- mutexes */

/*
 * SQLite's mutexes on the host layer's locks. A recursive one is a lock with
 * its owner and a count. The static ones (SQLite names them by number, from
 * two up) are a table.
 */
struct sqlite3_mutex {
    mg_lock lock;
    volatile u32 owner;
    int depth;
    int type;
};

static struct sqlite3_mutex g_static_mutexes[16];
static bool g_static_ready;

static int mutex_init(void)
{
    int i;
    if (!g_static_ready) {
        for (i = 0; i < (int)MG_COUNT(g_static_mutexes); i++) {
            mg_lock_init(&g_static_mutexes[i].lock);
            g_static_mutexes[i].type = i + 2;
        }
        g_static_ready = true;
    }
    return SQLITE_OK;
}

static int mutex_end(void) { return SQLITE_OK; }

static sqlite3_mutex *mutex_alloc(int type)
{
    struct sqlite3_mutex *m;
    if (type >= 2) return type - 2 < (int)MG_COUNT(g_static_mutexes) ? &g_static_mutexes[type - 2] : NULL;
    m = (struct sqlite3_mutex *)calloc(1, sizeof(*m));
    if (!m) return NULL;
    mg_lock_init(&m->lock);
    m->type = type;
    return m;
}

static void mutex_free(sqlite3_mutex *m)
{
    if (m && m->type < 2) free(m);
}

static void mutex_enter(sqlite3_mutex *m)
{
    u32 me = mg_thread_self_id();
    if (m->type == SQLITE_MUTEX_RECURSIVE && m->owner == me) {
        m->depth++;
        return;
    }
    mg_lock_acquire(&m->lock);
    m->owner = me;
    m->depth = 1;
}

static int mutex_try(sqlite3_mutex *m)
{
    u32 me = mg_thread_self_id();
    if (m->type == SQLITE_MUTEX_RECURSIVE && m->owner == me) {
        m->depth++;
        return SQLITE_OK;
    }
    if (!mg_lock_try(&m->lock)) return SQLITE_BUSY;
    m->owner = me;
    m->depth = 1;
    return SQLITE_OK;
}

static void mutex_leave(sqlite3_mutex *m)
{
    if (--m->depth > 0) return;
    m->owner = 0;
    mg_lock_release(&m->lock);
}

static int mutex_held(sqlite3_mutex *m) { return m == NULL || m->owner == mg_thread_self_id(); }
static int mutex_notheld(sqlite3_mutex *m) { return m == NULL || m->owner != mg_thread_self_id(); }

static const sqlite3_mutex_methods k_mutexes = { mutex_init, mutex_end, mutex_alloc, mutex_free, mutex_enter, mutex_try, mutex_leave, mutex_held, mutex_notheld };

/* ------------------------------------------------------------------ memory */

/*
 * SQLite's memory: its own way of it (mem1.c, a block of the C library's with the size before it), but for a block that finds no room. The
 * other parts of an app are given a reserve of addresses then and asked once more (mg_make_room); SQLite asked the C library itself and told
 * the app SQLITE_NOMEM: Subway Surfers' queries failed so for 314 KB, half a second before the reserves were given for a mapping of the
 * game's (0.1.0.1027, HP Elite x3).
 */
static volatile i32 g_mem_out;                      /* (for the tests: how many of the next blocks find no room at first) */
void mg_sqlite_mem_out(int n) { mg_atomic_xchg(&g_mem_out, n); }

static void *mem_asked(u64 *was, int n)
{
    const size_t bytes = (size_t)n + sizeof(u64);
    u64 *p = g_mem_out > 0 && mg_atomic_add(&g_mem_out, -1) >= 0 ? NULL : (u64 *)realloc(was, bytes);
    if (!p && mg_make_room(bytes, "an allocation of SQLite's that found no room")) p = (u64 *)realloc(was, bytes);
    if (!p) {
        sqlite3_log(SQLITE_NOMEM, "failed to allocate %u bytes of memory", (unsigned)n);
        return NULL;
    }
    *p = (u64)n;
    return p + 1;
}

static void *mem_alloc(int n) { return mem_asked(NULL, n); }
static void *mem_realloc(void *p, int n) { return mem_asked((u64 *)p - 1, n); }
static void mem_free(void *p) { free((u64 *)p - 1); }
static int mem_size(void *p) { return p ? (int)((const u64 *)p)[-1] : 0; }
static int mem_round(int n) { return (n + 7) & ~7; }
static int mem_init(void *unused) { (void)unused; return SQLITE_OK; }
static void mem_end(void *unused) { (void)unused; }

static const sqlite3_mem_methods k_memory = { mem_alloc, mem_free, mem_realloc, mem_size, mem_round, mem_init, mem_end, NULL };

/* ------------------------------------------------------------------ files */

/*
 * The locks SQLite takes on a database file, as its protocol has them: any
 * number of readers (SHARED); one who means to write (RESERVED) beside them;
 * then, to write, that one alone (EXCLUSIVE), with no new reader let in while
 * it waits for the others to finish (PENDING). Two places keep them. This
 * process's connections to a file are in a table here, the file known by its
 * path as SQLite gives it, which is always the full one. And every connection
 * takes them on its own file as byte-range locks, where SQLite's own layers
 * take them (PENDING's byte at 1 GB, RESERVED's after it, then 510 bytes for
 * the readers; sq_lock follows SQLite's own layers), which bind the
 * connections of other processes: every app here runs Google Play services,
 * whose databases are every app's (/data/megler-services), open in several
 * processes at once, and an app suspended in the middle of a transaction
 * keeps its locks. With the table alone, another app's connection took the
 * journal of a transaction under way for an abandoned one and rolled it back,
 * or wrote beside it; Phenotype's database had no table Packages in several
 * apps' logs (package 576).
 *
 * An app's own databases, those in its private folder, are opened by its own
 * process alone, and most of what SQLite asks of a file system before each
 * read is whether another process has been at the file: the locks, whether a
 * journal or a write-ahead log lies beside it, the counter in its header that
 * each write changes. A read of one row was eight calls of Windows' for its one
 * page. Of such a database (`own`) all that is known here: the table is the
 * only lock, and what the last look found stays true until a connection of
 * this process writes.
 */
/* Pieces of a database's file read ahead ("Read ahead", below): under g_ahead_lock. */
enum { AHEAD_PIECES = 12 };
typedef struct sq_ahead {
    struct {
        u8 *data;
        u64 at, file;                  /* where in the file, and which file it was (mg_stat.id) */
        u32 size;
    } p[AHEAD_PIECES];
    int next;                          /* the one whose place the next takes */
    u32 written;                       /* how often the file was written or cut: a piece that was being read meanwhile is not kept */
    u32 pieces, taken;                 /* pieces read, and how often one was asked for more than what it was read for */
    u32 run;                           /* so many of them each began where the one before ended, */
    u64 end;                           /* which was here */
    u64 since;                         /* when the newest was read */
    bool loading, off;                 /* one is being read; they do not pay for this database */
} sq_ahead;

typedef struct sq_node {
    char *path;
    int refs;                          /* open files of this path */
    int shared;                        /* how many of them hold SHARED or more */
    void *reserved, *pending, *exclusive;  /* the open file that holds each, or NULL */
    bool own;                          /* nobody but this process opens it, and what follows is known: */
    bool no_journal;                   /* its rollback journal is not there, or empty; */
    int journals;                      /* how many connections have the file of that journal open */
    bool no_log;                       /* its write-ahead log is not there; */
    bool counted;                      /* the header's bytes 24 to 39, the file's change counter among them, are these */
    u8 counter[16];
    sq_ahead ahead, log_ahead;         /* pieces of it and of its write-ahead log */
    struct sq_node *next;
} sq_node;

struct sq_shm;

typedef struct sq_file {
    sqlite3_file base;
    mg_file *f;
    sq_node *node;
    int held;                          /* SQLITE_LOCK_NONE .. SQLITE_LOCK_EXCLUSIVE; changed under g_nodes_lock */
    bool delete_on_close;
    char *path;
    u8 whose;                          /* MG_SQLITE_OWN... : what its work is counted under */
    u32 owner;                         /* the thread that took SHARED, while SHARED or more is held */
    u64 since;                         /* and when (mg_time_monotonic_ns) */
    struct sq_file *held_next;         /* in g_held, while SHARED or more is held */
    bool no_lock;                      /* a read-only connection to a database in the write-ahead log's format (mg_sqlite_read_wal) */
    sq_node *journal_of;               /* this is the rollback journal of an own database */
    sq_node *log_of;                   /* or its write-ahead log */
    sq_ahead *ahead;                   /* pieces of a database that other apps have open too, good while the connection holds its lock */
    u64 id;                            /* which file it is (mg_stat.id), once asked for */
    bool id_known;
    struct sq_shm *shm;                /* the write-ahead log's shared memory, once the connection has asked for it */
    u8 shm_shared, shm_alone;          /* the locks of it the connection holds, a bit each */
} sq_file;

static mg_lock g_nodes_lock = MG_LOCK_NAMED("SQLite's nodes lock");
static sq_node *g_nodes;
/* The connections of this process that hold a lock on their database (SHARED or more): what another process may wait on. */
static volatile i32 g_locking;
/* And which they are, for the log and for the gate below. Under g_nodes_lock. */
static sq_file *g_held;

/*
 * The app suspended. Windows freezes a suspended app's process as it is, in the middle of whatever its threads do, and a
 * lock it holds on a file then stays held for as long as it is frozen: YouTube was suspended 16 s after its start with a
 * lock on one of Google Play services' databases, and for three hours every other app's connection to that database
 * waited its 2.5 s and threw "database is locked (code 5)" (a user's Lumia 950, package 696). Waiting for the count of
 * locks to come down to nothing was not enough: other threads took new ones meanwhile, and after. So from the moment the
 * shell says the app is being suspended (mg_sqlite_settle) until it says the app is back (mg_sqlite_resume) the locks
 * only come down. At each of SQLite's levels:
 *
 *   NONE to SHARED    A thread that holds no lock here waits in sq_lock, holding nothing, until the app is back: frozen
 *                     there, it keeps nobody waiting. A thread that holds a lock through another connection (in a
 *                     transaction of one database it reads a second) is let through: waiting, it would keep the lock
 *                     it has.
 *   SHARED to RESERVED, and either to EXCLUSIVE
 *                     As ever. Who is in the middle of a read or of a transaction goes on to its end, which is where it
 *                     lets go; turned away, it would keep its lock with nothing left to end it.
 *   PENDING           Not kept. A writer that finds readers still there is answered SQLITE_BUSY, as ever, but PENDING's
 *                     byte does not stay locked while it waits to ask again: frozen with that byte, it would keep every
 *                     new reader of every process out (the other apps' "database is locked ... while compiling: PRAGMA
 *                     journal_mode=WAL" was that: they could not so much as read). SQLite never sees PENDING, it asks
 *                     for EXCLUSIVE and is told yes or busy, so the byte is this layer's to give up; RESERVED is not,
 *                     SQLite counts on it once it has it. One held when the settling begins is given up there and then.
 *   Down, to SHARED or to NONE
 *                     As ever.
 *
 * What is still held when the shell's time is up is said in the log by file, level and thread: a transaction an app
 * leaves open across its own code is the app's to end, and nothing here can end it.
 */
static bool g_settling;                /* under g_nodes_lock */
static mg_cond g_gate = MG_COND_INIT;  /* told when the settling ends */
static volatile i32 g_waiting;         /* the threads waiting for that now */

static bool own_place(const char *host);

static sq_node *node_get(const char *path)
{
    const bool own = own_place(path);
    sq_node *n;
    mg_lock_acquire(&g_nodes_lock);
    for (n = g_nodes; n; n = n->next)
        if (!strcmp(n->path, path)) break;
    if (!n) {
        n = (sq_node *)mg_alloc(sizeof(*n));
        n->path = mg_strdup(path);
        n->own = own;
        n->next = g_nodes;
        g_nodes = n;
    }
    n->refs++;
    mg_lock_release(&g_nodes_lock);
    return n;
}

/* The own database, open now, whose journal ("-journal") or log ("-wal") the name is: under g_nodes_lock. */
static sq_node *node_beside(const char *name, const char *end)
{
    const size_t len = strlen(name), e = strlen(end);
    sq_node *n;
    if (!g_nodes || len <= e || strcmp(name + len - e, end)) return NULL;
    for (n = g_nodes; n; n = n->next)
        if (n->own && strlen(n->path) == len - e && !memcmp(n->path, name, len - e)) return n;
    return NULL;
}

/* A file beside a database, made or opened to be written (`gone` false), or known to be away. */
static void beside_is(const char *name, bool gone)
{
    sq_node *n;
    mg_lock_acquire(&g_nodes_lock);
    if ((n = node_beside(name, "-journal")) != NULL) n->no_journal = gone;
    else if ((n = node_beside(name, "-wal")) != NULL) n->no_log = gone;
    mg_lock_release(&g_nodes_lock);
}

static void ahead_free(sq_ahead *a);

static void node_put(sq_node *n)
{
    sq_node **at;
    mg_lock_acquire(&g_nodes_lock);
    if (--n->refs == 0) {
        for (at = &g_nodes; *at && *at != n; at = &(*at)->next) { }
        if (*at) *at = n->next;
        ahead_free(&n->ahead);
        ahead_free(&n->log_ahead);
        free(n->path);
        free(n);
    }
    mg_lock_release(&g_nodes_lock);
}

/*
 * Journals that stay. A transaction writes the pages it is about to change into a file beside the database first, and when it is over that file is as if it were not: SQLite removes it, where nobody says
 * otherwise (DELETE), or it is cut to nothing (TRUNCATE), which is Android's default. Removed, each transaction makes a file and removes it: two changes of a folder. Cut, it needs one flush more, and a flush is what is dear on
 * Windows, 9 ms on an HP Elite x3: there it is removed. BlackBerry 10 has a flush done later, many at once (host/mg_host_posix.c), and there it is the folder that is dear, the more so while other threads read:
 * in the first 45 s of TikTok Lite on a Leap (0.1.0.84) the journals of its 25 databases were made in 34 ms each, some 200 of them, and 408 files removed or renamed in 38 ms each.
 *
 * And it stays open. SQLite keeps a journal that is cut open from one transaction to the next where the file system says that nobody can remove an open file (SQLITE_IOCAP_UNDELETABLE_WHEN_OPEN, its
 * own Windows layer's word), for a journal removed by a connection in the mode DELETE would be written on by this one with nobody to find it after a crash. So it is said of an own database, whose
 * connections are all of this process, and one of those that removes a journal another has open cuts it (vfs_delete). Then a transaction is what it writes, and no folder is touched. Of a
 * database that other apps have open too the journal is opened for each transaction, and cut.
 *
 * An empty journal is none (vfs_access), as SQLite's own layers have it. The flag sqlite-journals-removed: each removed.
 */
bool mg_sqlite_journals_stay(void)
{
#if (defined(__QNXNTO__) || defined(__linux__)) && !MG_HOST_WINDOWS
    static volatile i32 is;             /* 1 yes, 2 no */
    if (!is) is = mg_flag("sqlite-journals-removed") ? 2 : 1;
    return is == 1;
#else
    return false;
#endif
}

/* What the databases have cost so far (mg_sqlite.h). */
static struct {
    volatile i32 reads, writes, syncs, ahead;
    volatile i64 us, read_us;
} g_costs[MG_SQLITE_KINDS];

static void cost_add(volatile i64 *sum, i64 us)
{
    i64 was;
    do was = mg_atomic_cas64(sum, 0, 0); while (mg_atomic_cas64(sum, was, was + us) != was);
}

/*
 * Read ahead. SQLite asks for a page at a time, 4 KB, and the flash of a phone answers one question after another: at rest each in a third of a millisecond, and in tens and hundreds of them while an app starts and everything
 * is read at once. Google's settings, a database of forty pages, took 1.3 to 11 s to read as TikTok Lite started on a BlackBerry Leap (logs of 0.1.0.84), one page after the other; Play Store asks for a thousand pieces in its
 * first twenty seconds. A question for more costs the same wait, and what is read next lies beside it as a rule. So a small database, or a write-ahead log, is read whole as its first page is asked for (AHEAD_WHOLE), and of a
 * larger one so much at a time (AHEAD_PIECE, up to four times as much where it is read from one end to the other) for as long as that pays: where a dozen pieces were good for less than two pages each beside the one they were
 * read for, the rest of that database is read as before.
 *
 * What came with a page is kept for the next ones for some seconds (ahead_rest), and never past a change. Nobody but this process writes an own database: a write, or the file cut, lets go of what it concerns, whatever was
 * being read meanwhile is not kept, and a file that another has taken the place of under the same name has nothing of the one before (`file`). Those pieces are for all of its connections. Of a database that other apps have
 * open too they are the connection's alone, from the lock under which nobody writes until that is let go.
 *
 * (Not on Windows, whose own cache reads ahead.) The flag no-sqlite-ahead; for the tests mg_sqlite_ahead_want.
 */
enum { AHEAD_WHOLE = 256 << 10, AHEAD_PIECE = 32 << 10, AHEAD_TRIED = 12, AHEAD_FEWEST = 512 };
#define AHEAD_KEPT_NS 8000000000ull
static mg_lock g_ahead_lock = MG_LOCK_NAMED("SQLite's pieces' lock");
static int g_ahead_want = -1;           /* -1 as the host has it, 0 off, 1 on */

void mg_sqlite_ahead_want(int want) { g_ahead_want = want; }

static bool ahead_on(void)
{
#if (defined(__QNXNTO__) || defined(__linux__)) && !MG_HOST_WINDOWS
    static volatile i32 is;             /* 1 yes, 2 no */
    if (g_ahead_want >= 0) return g_ahead_want == 1;
    if (!is) is = mg_flag("no-sqlite-ahead") ? 2 : 1;
    return is == 1;
#else
    return g_ahead_want == 1;
#endif
}

/* The pieces that have some of [at, at + n) let go. Under g_ahead_lock. */
static void ahead_drop(sq_ahead *a, u64 at, u64 n)
{
    int i;
    for (i = 0; i < AHEAD_PIECES; i++) {
        if (!a->p[i].data || a->p[i].at >= at + n || at >= a->p[i].at + a->p[i].size) continue;
        free(a->p[i].data);
        a->p[i].data = NULL;
    }
}

static void ahead_free(sq_ahead *a)
{
    mg_lock_acquire(&g_ahead_lock);
    ahead_drop(a, 0, (u64)1 << 62);
    mg_lock_release(&g_ahead_lock);
}

/* Whose pieces a connection's file has: NULL where none may be kept now. */
static sq_ahead *ahead_of(sq_file *s, bool make)
{
    if (s->log_of) return &s->log_of->log_ahead;
    if (!s->node || s->no_lock) return NULL;
    if (s->node->own) return &s->node->ahead;
    /* (With a log other processes have too, one of them may write the log into the database under a lock of the log's own.) */
    if (s->held < SQLITE_LOCK_SHARED || s->shm) return NULL;
    if (!s->ahead && make) s->ahead = (sq_ahead *)calloc(1, sizeof(*s->ahead));
    return s->ahead;
}

/* The file has just been written there, or cut. */
static void ahead_written(sq_file *s, u64 at, u64 n)
{
    sq_ahead *a = s->log_of ? &s->log_of->log_ahead : !s->node ? NULL : s->node->own ? &s->node->ahead : s->ahead;
    if (!a) return;
    mg_lock_acquire(&g_ahead_lock);
    a->written++;
    ahead_drop(a, at, n);
    mg_lock_release(&g_ahead_lock);
}

/* What nobody has asked for more of in the last seconds is let go: called every some seconds, as the log's lines are made. */
static void ahead_rest(void)
{
    const u64 now = mg_time_monotonic_ns();
    sq_node *n;
    mg_lock_acquire(&g_nodes_lock);
    mg_lock_acquire(&g_ahead_lock);
    for (n = g_nodes; n; n = n->next) {
        if (n->ahead.since && now - n->ahead.since > AHEAD_KEPT_NS) ahead_drop(&n->ahead, 0, (u64)1 << 62), n->ahead.since = 0;
        if (n->log_ahead.since && now - n->log_ahead.since > AHEAD_KEPT_NS) ahead_drop(&n->log_ahead, 0, (u64)1 << 62), n->log_ahead.since = 0;
    }
    mg_lock_release(&g_ahead_lock);
    mg_lock_release(&g_nodes_lock);
}

/* What the file has at `offset`, counted and timed. */
static i64 read_file(sq_file *s, void *buf, size_t amount, u64 offset)
{
    const u64 began = mg_time_monotonic_ns();
    const i64 got = mg_file_pread(s->f, buf, amount, offset, NULL);
    mg_atomic_add(&g_costs[s->whose].reads, 1);
    cost_add(&g_costs[s->whose].read_us, (i64)((mg_time_monotonic_ns() - began) / 1000u));
    return got;
}

/* A page out of what is there of the file already, or (`more`) read with what lies about it. False: it is to be read by itself. */
static bool read_ahead(sq_file *s, sq_ahead *a, void *buf, u32 amount, u64 offset, bool more)
{
    mg_stat st;
    u8 *data;
    u64 at = 0;
    u32 written, size;
    int i;
    if (!s->id_known) {
        u64 id[2];
        if (!mg_file_stat(s->f, &st)) return false;
        /* (Windows says which file it is only where that is asked by itself. With nothing to tell one from another of the same name, what came of the one was given for the other.) */
        s->id = st.id ? st.id : mg_file_id(s->f, id) ? (id[0] ^ id[1] * 0x9E3779B97F4A7C15ull) | 1u : 0;
        s->id_known = true;
    }
    if (!s->id) return false;
    mg_lock_acquire(&g_ahead_lock);
    for (i = 0; i < AHEAD_PIECES; i++) {
        if (!a->p[i].data || a->p[i].file != s->id || offset < a->p[i].at || offset + amount > a->p[i].at + a->p[i].size) continue;
        memcpy(buf, a->p[i].data + (offset - a->p[i].at), amount);
        a->taken++;
        mg_lock_release(&g_ahead_lock);
        mg_atomic_add(&g_costs[s->whose].ahead, 1);
        return true;
    }
    if (!a->off && a->pieces >= AHEAD_TRIED && a->taken < 2 * a->pieces) {
        a->off = true;
        ahead_drop(a, 0, (u64)1 << 62);
    }
    if (a->off || a->loading || !more) {
        mg_lock_release(&g_ahead_lock);
        return false;
    }
    a->loading = true;
    written = a->written;
    mg_lock_release(&g_ahead_lock);

    data = NULL;
    if (mg_file_stat(s->f, &st) && (!st.id || st.id == s->id) && st.size >= offset + amount) {
        if (st.size <= AHEAD_WHOLE) size = (u32)st.size;
        else {
            const u32 run = offset / AHEAD_PIECE * AHEAD_PIECE == a->end && a->end ? a->run + 1 : 0, most = (u32)AHEAD_PIECE << (run > 2 ? 2 : run);
            at = offset / AHEAD_PIECE * AHEAD_PIECE;
            size = (u32)(st.size - at < most ? st.size - at : most);
            a->run = run;              /* (these two are the one's that is loading) */
            a->end = at + size;
        }
        if (offset + amount <= at + size && size > amount) data = (u8 *)malloc(size);
        if (data && read_file(s, data, size, at) != (i64)size) free(data), data = NULL;
    }
    if (data) memcpy(buf, data + (offset - at), amount);

    mg_lock_acquire(&g_ahead_lock);
    a->loading = false;
    if (!data) {
        mg_lock_release(&g_ahead_lock);
        return false;
    }
    if (a->pieces >= 64) a->pieces /= 2, a->taken /= 2;     /* (what they were good for lately) */
    a->pieces++;
    if (a->written == written) {
        for (i = 0; i < AHEAD_PIECES; i++)                    /* (a shorter one of the same, from before the file grew) */
            if (a->p[i].data && a->p[i].at >= at && a->p[i].at + a->p[i].size <= at + size) free(a->p[i].data), a->p[i].data = NULL;
        for (i = 0; i < AHEAD_PIECES && a->p[i].data; i++) { }
        if (i == AHEAD_PIECES) {
            i = a->next;
            a->next = (a->next + 1) % AHEAD_PIECES;
            free(a->p[i].data);
        }
        a->p[i].data = data;
        a->p[i].at = at;
        a->p[i].file = s->id;
        a->p[i].size = size;
        a->since = mg_time_monotonic_ns();
        data = NULL;
    }
    mg_lock_release(&g_ahead_lock);
    free(data);
    return true;
}

void mg_sqlite_costs(mg_sqlite_cost out[MG_SQLITE_KINDS])
{
    int k;
    ahead_rest();
    for (k = 0; k < MG_SQLITE_KINDS; k++) {
        out[k].reads = (u32)g_costs[k].reads;
        out[k].writes = (u32)g_costs[k].writes;
        out[k].syncs = (u32)g_costs[k].syncs;
        out[k].ahead = (u32)g_costs[k].ahead;
        out[k].sync_us = (u64)mg_atomic_cas64(&g_costs[k].us, 0, 0);
        out[k].read_us = (u64)mg_atomic_cas64(&g_costs[k].read_us, 0, 0);
    }
}

static int sq_unlock(sqlite3_file *file, int level);
static int sq_shm_unmap(sqlite3_file *file, int gone);

static int sq_close(sqlite3_file *file)
{
    sq_file *s = (sq_file *)file;
    sq_shm_unmap(file, 0);
    sq_unlock(file, SQLITE_LOCK_NONE);
    if (s->f) mg_file_close(s->f);
    if (s->delete_on_close && s->path) mg_path_remove(s->path, NULL);
    if (s->node) node_put(s->node);
    if (s->journal_of) {
        mg_lock_acquire(&g_nodes_lock);
        s->journal_of->journals--;
        mg_lock_release(&g_nodes_lock);
        node_put(s->journal_of);
    }
    if (s->log_of) node_put(s->log_of);
    if (s->ahead) ahead_free(s->ahead);
    free(s->ahead);
    s->ahead = NULL;
    s->journal_of = s->log_of = NULL;
    free(s->path);
    s->f = NULL;
    s->node = NULL;
    s->path = NULL;
    return SQLITE_OK;
}

static int sq_read(sqlite3_file *file, void *buf, int amount, sqlite3_int64 offset)
{
    sq_file *s = (sq_file *)file;
    const bool counter = s->node && s->node->own && offset == 24 && amount == 16;
    i64 got = 0;
    if (counter) {
        bool known;
        mg_lock_acquire(&g_nodes_lock);
        known = s->node->counted;
        if (known) memcpy(buf, s->node->counter, 16);
        mg_lock_release(&g_nodes_lock);
        if (known) return SQLITE_OK;
    }
    /* (An empty journal: SQLite looks whether its first byte is there before each read of the database.) */
    if (!s->journal_of || !s->journal_of->no_journal) {
        /* (A page, or a file's own first bytes, by which it is known.) */
        const bool more = amount >= AHEAD_FEWEST || (offset == 0 && amount >= 32);
        sq_ahead *a = ahead_on() ? ahead_of(s, more) : NULL;
        if (a && read_ahead(s, a, buf, (u32)amount, (u64)offset, more)) {
            if (counter) {
                mg_lock_acquire(&g_nodes_lock);
                memcpy(s->node->counter, buf, 16);
                s->node->counted = true;
                mg_lock_release(&g_nodes_lock);
            }
            return SQLITE_OK;
        }
        got = read_file(s, buf, (size_t)amount, (u64)offset);
    }
    if (got < 0) return SQLITE_IOERR_READ;
    if (got == amount) {
        if (counter) {
            mg_lock_acquire(&g_nodes_lock);
            memcpy(s->node->counter, buf, 16);
            s->node->counted = true;
            mg_lock_release(&g_nodes_lock);
        }
        return SQLITE_OK;
    }
    /* Past the end: SQLite wants the rest zeroed and to be told. */
    memset((u8 *)buf + got, 0, (size_t)(amount - got));
    return SQLITE_IOERR_SHORT_READ;
}

/* The header's counter is about to be another, or just was written: read again from the file when it is next asked for. */
static void uncounted(sq_file *s)
{
    if (!s->node || !s->node->own) return;
    mg_lock_acquire(&g_nodes_lock);
    s->node->counted = false;
    mg_lock_release(&g_nodes_lock);
}

static int sq_write(sqlite3_file *file, const void *buf, int amount, sqlite3_int64 offset)
{
    sq_file *s = (sq_file *)file;
    const u8 *p = (const u8 *)buf;
    const bool header = offset < 40;
    mg_atomic_add(&g_costs[s->whose].writes, 1);
    if (s->journal_of) s->journal_of->no_journal = false;
    if (header) uncounted(s);
    while (amount > 0) {
        int err = 0;
        i64 put = mg_file_pwrite(s->f, p, (size_t)amount, (u64)offset, &err);
        ahead_written(s, (u64)offset, (u64)amount);
        if (put <= 0) return err == MG_E_NOSPC ? SQLITE_FULL : SQLITE_IOERR_WRITE;
        p += put;
        offset += put;
        amount -= (int)put;
    }
    if (header) uncounted(s);
    return SQLITE_OK;
}

static int sq_truncate(sqlite3_file *file, sqlite3_int64 size)
{
    sq_file *s = (sq_file *)file;
    const bool cut = mg_file_truncate(s->f, (u64)size, NULL);
    ahead_written(s, 0, (u64)1 << 62);
    if (!cut) return SQLITE_IOERR_TRUNCATE;
    if (s->journal_of && size == 0) s->journal_of->no_journal = true;
    if (size < 40) uncounted(s);
    return SQLITE_OK;
}

static int sq_sync(sqlite3_file *file, int flags)
{
    sq_file *s = (sq_file *)file;
    const u64 began = mg_time_monotonic_ns();
    const bool right = mg_file_sync(s->f);
    const i64 us = (i64)((mg_time_monotonic_ns() - began) / 1000u);
    (void)flags;
    mg_atomic_add(&g_costs[s->whose].syncs, 1);
    cost_add(&g_costs[s->whose].us, us);
    return right ? SQLITE_OK : SQLITE_IOERR_FSYNC;
}

static int sq_size(sqlite3_file *file, sqlite3_int64 *size)
{
    mg_stat st;
    if (!mg_file_stat(((sq_file *)file)->f, &st)) return SQLITE_IOERR_FSTAT;
    *size = (sqlite3_int64)st.size;
    return SQLITE_OK;
}

/* Where the locks lie in the file: SQLite's own places (sqlite3PendingByte), past any page it reads or writes. */
#define SQ_PENDING_BYTE 0x40000000u
#define SQ_RESERVED_BYTE (SQ_PENDING_BYTE + 1)
#define SQ_SHARED_FIRST (SQ_PENDING_BYTE + 2)
#define SQ_SHARED_SIZE 510

/* A range of the file locked for this connection: SQLITE_BUSY when another connection, of any process, holds it. (Of an own database the table says all.) */
static int os_lock(sq_file *s, u64 at, u64 n, bool exclusive)
{
    int err = 0;
    if (s->node->own || mg_file_lock(s->f, at, n, exclusive, &err)) return SQLITE_OK;
    return err == MG_E_BUSY ? SQLITE_BUSY : SQLITE_IOERR_LOCK;
}

static void os_unlock(sq_file *s, u64 at, u64 n)
{
    if (!s->node->own) mg_file_unlock(s->f, at, n);
}

/*
 * A wait for the readers to leave, given up: PENDING's byte is let go, and the connection has what it had before it asked
 * for EXCLUSIVE, RESERVED or SHARED. Asking again takes the byte again. Under g_nodes_lock.
 */
static void pending_drop(sq_file *s)
{
    sq_node *n = s->node;
    if (s->held != SQLITE_LOCK_PENDING) return;
    os_unlock(s, SQ_PENDING_BYTE, 1);
    if (n->pending == s) n->pending = NULL;
    s->held = n->reserved == s ? SQLITE_LOCK_RESERVED : SQLITE_LOCK_SHARED;
}

/*
 * A thread about to read waits here while the app is being suspended, unless it holds a lock already (see "The app
 * suspended" above). Under g_nodes_lock, which the wait gives up. A frozen process counts nothing, so the waits that run
 * out are time the process ran: after ten seconds of them it was not frozen, or was not told that it is back, and the
 * gate opens by itself rather than keep the app's databases shut for good. True when it did, for the log.
 */
static bool gate_wait(void)
{
    u32 me = mg_thread_self_id();
    sq_file *s;
    int ran_out = 0;
    bool opened = false;
    if (!g_settling) return false;
    for (s = g_held; s; s = s->held_next)
        if (s->owner == me && !s->shm) return false;
    g_waiting++;
    while (g_settling) {
        if (mg_cond_wait_ns(&g_gate, &g_nodes_lock, 50000000ull) || ++ran_out < 200) continue;
        g_settling = false;
        mg_cond_broadcast(&g_gate);
        opened = true;
    }
    g_waiting--;
    return opened;
}

static int sq_lock(sqlite3_file *file, int level)
{
    sq_file *s = (sq_file *)file;
    sq_node *n = s->node;
    int rc = SQLITE_OK, held;
    bool got_pending = false, opened = false;
    if (!n || level <= s->held) return SQLITE_OK;
    /* (A reader of a database in the log's format takes no lock: mg_sqlite_read_wal says why.) */
    if (s->no_lock) {
        s->held = level;
        return SQLITE_OK;
    }
    mg_lock_acquire(&g_nodes_lock);
    /* (The app being suspended: who would begin to read waits until it is back, holding nothing. An own database keeps nobody waiting.) */
    if (s->held == SQLITE_LOCK_NONE && !n->own) opened = gate_wait();
    held = s->held;
    /* A reader, or a writer on its way to EXCLUSIVE, takes PENDING's byte first: a writer waiting holds it, and keeps new
       readers out. A reader takes it shared, as SQLite's Unix layer does (a file open only to be read takes no other
       kind there), and only while it comes in. */
    if (held == SQLITE_LOCK_NONE || (level == SQLITE_LOCK_EXCLUSIVE && held < SQLITE_LOCK_PENDING)) {
        if ((n->pending && n->pending != s) || (n->exclusive && n->exclusive != s)) rc = SQLITE_BUSY;
        else if ((rc = os_lock(s, SQ_PENDING_BYTE, 1, level == SQLITE_LOCK_EXCLUSIVE)) == SQLITE_OK) got_pending = true;
    }
    /* SHARED: the readers' range, shared with the other readers. */
    if (rc == SQLITE_OK && level == SQLITE_LOCK_SHARED) {
        if ((rc = os_lock(s, SQ_SHARED_FIRST, SQ_SHARED_SIZE, false)) == SQLITE_OK) {
            n->shared++;
            s->held = SQLITE_LOCK_SHARED;
            if (!n->own) {
                if (!s->shm) g_locking++;
                s->owner = mg_thread_self_id();
                s->since = mg_time_monotonic_ns();
                s->held_next = g_held;
                g_held = s;
            }
        }
    }
    /* RESERVED: its byte, one writer's at a time. (Not on the way to EXCLUSIVE, which a connection rolling a hot journal
       back goes to from SHARED: another would take the journal for a writer's and read what is being undone.) */
    if (rc == SQLITE_OK && level == SQLITE_LOCK_RESERVED) {
        if (n->reserved && n->reserved != s) rc = SQLITE_BUSY;
        else if ((rc = os_lock(s, SQ_RESERVED_BYTE, 1, true)) == SQLITE_OK) {
            n->reserved = s;
            s->held = SQLITE_LOCK_RESERVED;
        }
    }
    /* EXCLUSIVE: PENDING kept, then the readers' range made this one's alone, once no other reads in any process; until
       then PENDING stays, and the range shared as it was. */
    if (rc == SQLITE_OK && level == SQLITE_LOCK_EXCLUSIVE) {
        if (n->reserved && n->reserved != s) rc = SQLITE_BUSY;
        else {
            n->pending = s;
            if (s->held < SQLITE_LOCK_PENDING) s->held = SQLITE_LOCK_PENDING;
            got_pending = false;
            if (n->shared > 1) rc = SQLITE_BUSY;
            else {
                os_unlock(s, SQ_SHARED_FIRST, SQ_SHARED_SIZE);
                rc = os_lock(s, SQ_SHARED_FIRST, SQ_SHARED_SIZE, true);
                if (rc == SQLITE_OK) {
                    n->exclusive = s;
                    s->held = SQLITE_LOCK_EXCLUSIVE;
                } else if (os_lock(s, SQ_SHARED_FIRST, SQ_SHARED_SIZE, false) != SQLITE_OK) {
                    rc = SQLITE_IOERR_LOCK;
                }
            }
        }
        /* (The app being suspended: turned away, it does not keep PENDING while it waits to ask again.) */
        if (rc != SQLITE_OK && g_settling) pending_drop(s);
    }
    /* (PENDING's byte, taken only to come in as a reader, or by a writer turned away before it waited.) */
    if (got_pending) os_unlock(s, SQ_PENDING_BYTE, 1);
    mg_lock_release(&g_nodes_lock);
    if (opened)
        mg_warn("sqlite: the app was being suspended, and has run ten seconds since without being told that it is back: its threads read "
                "and write databases again");
    return rc;
}

static int sq_unlock(sqlite3_file *file, int level)
{
    sq_file *s = (sq_file *)file;
    sq_node *n = s->node;
    sq_file **at;
    int rc = SQLITE_OK, held;
    if (!n || s->held <= level) return SQLITE_OK;
    if (s->no_lock) {
        s->held = level;
        return SQLITE_OK;
    }
    /* (What was read ahead under the lock goes with it: another app may write from here on.) */
    if (level == SQLITE_LOCK_NONE && s->ahead) ahead_written(s, 0, (u64)1 << 62);
    mg_lock_acquire(&g_nodes_lock);
    /* (What is held is read under the lock: the settling may have taken a PENDING away from another thread meanwhile.) */
    held = s->held;
    if (held > level) {
        if (held >= SQLITE_LOCK_EXCLUSIVE) {
            os_unlock(s, SQ_SHARED_FIRST, SQ_SHARED_SIZE);
            if (level == SQLITE_LOCK_SHARED && os_lock(s, SQ_SHARED_FIRST, SQ_SHARED_SIZE, false) != SQLITE_OK) rc = SQLITE_IOERR_UNLOCK;
        }
        if (held >= SQLITE_LOCK_RESERVED) os_unlock(s, SQ_RESERVED_BYTE, 1);
        if (level == SQLITE_LOCK_NONE && held >= SQLITE_LOCK_SHARED) os_unlock(s, SQ_SHARED_FIRST, SQ_SHARED_SIZE);
        if (held >= SQLITE_LOCK_PENDING) os_unlock(s, SQ_PENDING_BYTE, 1);
        if (n->exclusive == s) n->exclusive = NULL;
        if (n->pending == s) n->pending = NULL;
        if (n->reserved == s) n->reserved = NULL;
        if (level == SQLITE_LOCK_NONE && held >= SQLITE_LOCK_SHARED) {
            n->shared--;
            if (!n->own) {
                if (!s->shm) g_locking--;
                for (at = &g_held; *at && *at != s; at = &(*at)->held_next) { }
                if (*at) *at = s->held_next;
                s->held_next = NULL;
            }
        }
        s->held = level;
    }
    mg_lock_release(&g_nodes_lock);
    return rc;
}

/* Whether a connection means to write: one of this process (the table), or of another (RESERVED's byte held elsewhere). */
static int sq_check_reserved(sqlite3_file *file, int *out)
{
    sq_file *s = (sq_file *)file;
    int reserved;
    mg_lock_acquire(&g_nodes_lock);
    reserved = s->node && (s->node->reserved || s->node->pending || s->node->exclusive);
    mg_lock_release(&g_nodes_lock);
    if (!reserved && s->node && !s->node->own && s->held < SQLITE_LOCK_RESERVED) reserved = mg_file_locked_elsewhere(s->f, SQ_RESERVED_BYTE, 1);
    *out = reserved;
    return SQLITE_OK;
}

static int sq_control(sqlite3_file *file, int op, void *arg) { (void)file; (void)op; (void)arg; return SQLITE_NOTFOUND; }
static int sq_sector(sqlite3_file *file) { (void)file; return 4096; }
/* A write leaves what lies beside it in its sector as it was, whatever happens in the middle of it: what SQLite's own Unix and Windows layers say. */
static int sq_characteristics(sqlite3_file *file)
{
    const sq_file *s = (const sq_file *)file;
    /* (And that an open journal of an own database is removed by nobody: "Journals that stay".) */
    return SQLITE_IOCAP_POWERSAFE_OVERWRITE | (((s->node && s->node->own) || s->journal_of) && mg_sqlite_journals_stay() ? SQLITE_IOCAP_UNDELETABLE_WHEN_OPEN : 0);
}

/* ------------------------------------------- the write-ahead log's shared memory */

/*
 * A database in the write-ahead log's mode has its log's index in memory that all of its connections share: which page's newest copy is where in the
 * log, how far the log goes, how far each reader reads. To SQLite that is the file named after the database with "-shm" at its end, in pieces of 32 KB,
 * and eight locks. As in SQLite's own Windows layer (os_win.c, winShmMap and winShmLock) the pieces are views of that file (mg_file_map_shared), which
 * is one memory for every view of it, in this process and another's; and the locks are bytes of the file, at the places both of SQLite's own layers
 * have them, taken through one handle a process (what this process's connections hold among themselves is counted beside it). One byte more says who
 * has the file open: each process holds it shared, and who can have it alone is the first and starts the file over, whatever was left in it: the index
 * is made again from the log.
 *
 * An own database (above) has its index in this process's memory, no file, and the locks as they are counted here: there is no other process to share
 * either with, and nobody to keep waiting when Windows suspends the app. The databases every app shares, Google
 * Play services', stay with the rollback journal (wal_place below): the apps' packages are of different ages while Megler is brought up to date, those to
 * 0.1.0.1001 cannot open a database in the log's format, and a connection that has one open keeps it from being made the journal's again.
 */
#define SQ_SHM_FIRST ((22 + SQLITE_SHM_NLOCK) * 4)     /* the locks' bytes: 120 to 127 */
#define SQ_SHM_OPEN (SQ_SHM_FIRST + SQLITE_SHM_NLOCK)

typedef struct sq_shm {                /* one such memory, for the connections of this process */
    char *path;
    int refs;
    mg_file *f;                        /* NULL: an own database's, which is in memory alone */
    mg_lock lock;                      /* over what follows */
    int views, room;
    u8 **at;                           /* the pieces */
    void **base;                       /* and what each is given back by */
    size_t *mapped;
    int shared[SQLITE_SHM_NLOCK];      /* how many connections hold the lock shared, */
    bool alone[SQLITE_SHM_NLOCK];      /* or that one has it to itself */
    struct sq_shm *next;
} sq_shm;

static mg_lock g_shms_lock = MG_LOCK_NAMED("SQLite's shared memories' lock");
static sq_shm *g_shms;

static void shm_free(sq_shm *m)
{
    int i;
    for (i = 0; i < m->views; i++) {
        if (m->f) mg_section_unmap(m->base[i], m->mapped[i]);
        else free(m->at[i]);
    }
    if (m->f) mg_file_close(m->f);
    free(m->at);
    free(m->base);
    free(m->mapped);
    free(m->path);
    free(m);
}

static mg_file *open_again(const char *name, int how, int *err, int *tries, int *first);

/* The connection's shared memory: this process's, or opened. */
static int shm_open(sq_file *s)
{
    char *path = mg_sprintf("%s-shm", s->path);
    int rc = SQLITE_OK, err = 0, tries = 0, first = 0, i;
    sq_shm *m;
    mg_lock_acquire(&g_shms_lock);
    for (m = g_shms; m; m = m->next)
        if (!strcmp(m->path, path)) break;
    if (!m) {
        m = (sq_shm *)mg_alloc(sizeof(*m));
        mg_lock_init(&m->lock);
        m->path = mg_strdup(path);
        if (!s->node->own) {
            m->f = open_again(path, MG_O_READ | MG_O_WRITE | MG_O_CREATE, &err, &tries, &first);
            if (!m->f) rc = err == MG_E_NOSPC ? SQLITE_FULL : SQLITE_CANTOPEN;
        }
        /* (Another process may be between the two: alone for a moment, as this one is here. It is soon through.) */
        for (i = 0; m->f && rc == SQLITE_OK; i++) {
            if (mg_file_lock(m->f, SQ_SHM_OPEN, 1, true, &err)) {
                if (!mg_file_truncate(m->f, 0, NULL)) rc = SQLITE_IOERR_SHMOPEN;
                mg_file_unlock(m->f, SQ_SHM_OPEN, 1);
            }
            if (rc != SQLITE_OK || mg_file_lock(m->f, SQ_SHM_OPEN, 1, false, &err)) break;
            if (err != MG_E_BUSY) rc = SQLITE_IOERR_SHMLOCK;
            else if (i == 200) rc = SQLITE_BUSY;
            else mg_sleep_ns(5000000ull);
        }
        if (rc == SQLITE_OK) {
            m->next = g_shms;
            g_shms = m;
        } else {
            shm_free(m);
            m = NULL;
        }
    }
    if (m) m->refs++;
    mg_lock_release(&g_shms_lock);
    if (rc != SQLITE_OK) {
        free(path);
        return rc;
    }
    free(path);
    s->shm = m;
    s->shm_shared = s->shm_alone = 0;
    /* (Its database's SHARED, which a connection in this mode holds for as long as it is open, keeps nobody waiting: not counted as a lock to be let go.) */
    mg_lock_acquire(&g_nodes_lock);
    if (s->held >= SQLITE_LOCK_SHARED && !s->node->own) g_locking--;
    mg_lock_release(&g_nodes_lock);
    return SQLITE_OK;
}

/* The locks of the file, where another process may hold them. */
static bool shm_os_lock(sq_shm *m, int first, int n, bool alone, int *rc)
{
    int err = 0;
    if (!m->f || mg_file_lock(m->f, (u64)(SQ_SHM_FIRST + first), (u64)n, alone, &err)) return true;
    *rc = err == MG_E_BUSY ? SQLITE_BUSY : SQLITE_IOERR_SHMLOCK;
    return false;
}

static void shm_os_unlock(sq_shm *m, int first, int n)
{
    if (m->f) mg_file_unlock(m->f, (u64)(SQ_SHM_FIRST + first), (u64)n);
}

static int sq_shm_map(sqlite3_file *file, int piece, int size, int extend, void volatile **out)
{
    sq_file *s = (sq_file *)file;
    sq_shm *m;
    mg_stat st;
    int rc = SQLITE_OK;
    *out = NULL;
    if (!s->shm && (rc = shm_open(s)) != SQLITE_OK) return rc;
    m = s->shm;
    mg_lock_acquire(&m->lock);
    if (piece >= m->views) {
        const u64 need = (u64)(piece + 1) * (u64)size;
        if (!m->f) rc = extend ? SQLITE_OK : SQLITE_DONE;
        else if (!mg_file_stat(m->f, &st)) rc = SQLITE_IOERR_SHMSIZE;
        else if (st.size < need && !extend) rc = SQLITE_DONE;          /* (not there yet, which is no error) */
        else if (st.size < need && !mg_file_truncate(m->f, need, NULL)) rc = SQLITE_IOERR_SHMSIZE;
        while (rc == SQLITE_OK && m->views <= piece) {
            if (m->views == m->room) {
                m->room = m->room ? m->room * 2 : 4;
                m->at = (u8 **)mg_realloc(m->at, (size_t)m->room * sizeof(*m->at));
                m->base = (void **)mg_realloc(m->base, (size_t)m->room * sizeof(*m->base));
                m->mapped = (size_t *)mg_realloc(m->mapped, (size_t)m->room * sizeof(*m->mapped));
            }
            m->at[m->views] = !m->f ? (u8 *)calloc(1, (size_t)size)
                                    : (u8 *)mg_file_map_shared(m->f, (u64)m->views * (u64)size, (size_t)size, &m->base[m->views], &m->mapped[m->views]);
            if (m->at[m->views]) m->views++;
            else rc = SQLITE_IOERR_SHMMAP;
        }
    }
    if (rc == SQLITE_OK) *out = m->at[piece];
    mg_lock_release(&m->lock);
    return rc == SQLITE_DONE ? SQLITE_OK : rc;
}

static int sq_shm_lock(sqlite3_file *file, int first, int n, int flags)
{
    sq_file *s = (sq_file *)file;
    sq_shm *m = s->shm;
    const u8 mask = (u8)((1u << (first + n)) - (1u << first));
    int rc = SQLITE_OK, i;
    if (!m) return SQLITE_IOERR_SHMLOCK;
    mg_lock_acquire(&m->lock);
    if (flags & SQLITE_SHM_UNLOCK) {
        if (s->shm_alone & mask) {
            shm_os_unlock(m, first, n);
            for (i = first; i < first + n; i++) m->alone[i] = false;
            s->shm_alone &= (u8)~mask;
        }
        for (i = first; i < first + n; i++)
            if (s->shm_shared >> i & 1) {
                if (--m->shared[i] == 0) shm_os_unlock(m, i, 1);
                s->shm_shared &= (u8)~(1u << i);
            }
    } else if (flags & SQLITE_SHM_SHARED) {
        /* (One at a time, as SQLite asks for them.) */
        if (!(s->shm_shared & mask)) {
            if (m->alone[first]) rc = SQLITE_BUSY;
            if (rc == SQLITE_OK && (m->shared[first] || shm_os_lock(m, first, 1, false, &rc))) {
                m->shared[first]++;
                s->shm_shared |= mask;
            }
        }
    } else {
        for (i = first; i < first + n; i++)
            if (m->alone[i] || m->shared[i]) rc = SQLITE_BUSY;
        if (rc == SQLITE_OK && shm_os_lock(m, first, n, true, &rc)) {
            for (i = first; i < first + n; i++) m->alone[i] = true;
            s->shm_alone |= mask;
        }
    }
    mg_lock_release(&m->lock);
    return rc;
}

static void sq_shm_barrier(sqlite3_file *file)
{
    static volatile i32 all;
    sq_file *s = (sq_file *)file;
    mg_atomic_add(&all, 1);
    /* (And the lock taken, as SQLite's own layers do.) */
    if (s->shm) {
        mg_lock_acquire(&s->shm->lock);
        mg_lock_release(&s->shm->lock);
    }
}

/* The connection is done with it; `gone`: and the file with the last of them, the log having been written into the database. */
static int sq_shm_unmap(sqlite3_file *file, int gone)
{
    sq_file *s = (sq_file *)file;
    sq_shm *m = s->shm, **at;
    int i, n;
    if (!m) return SQLITE_OK;
    /* (What it still holds, if anything: each run of locks as it was taken, which is how Windows gives them back.) */
    for (i = 0; i < SQLITE_SHM_NLOCK; i += n) {
        for (n = 1; (s->shm_alone >> i & 1) && i + n < SQLITE_SHM_NLOCK && (s->shm_alone >> (i + n) & 1);) n++;
        sq_shm_lock(file, i, n, SQLITE_SHM_UNLOCK | SQLITE_SHM_SHARED);
    }
    s->shm = NULL;
    mg_lock_acquire(&g_nodes_lock);
    if (s->held >= SQLITE_LOCK_SHARED && !s->node->own) g_locking++;
    mg_lock_release(&g_nodes_lock);
    mg_lock_acquire(&g_shms_lock);
    if (--m->refs == 0) {
        char *path = m->f && gone ? mg_strdup(m->path) : NULL;
        for (at = &g_shms; *at && *at != m; at = &(*at)->next) { }
        if (*at) *at = m->next;
        shm_free(m);
        if (path) mg_path_remove(path, NULL);
        free(path);
    }
    mg_lock_release(&g_shms_lock);
    return SQLITE_OK;
}

/* Version 1: no shared memory, so no write-ahead log. */
static const sqlite3_io_methods k_io = { 1, sq_close, sq_read, sq_write, sq_truncate, sq_sync, sq_size, sq_lock, sq_unlock, sq_check_reserved, sq_control, sq_sector, sq_characteristics,
                                         NULL, NULL, NULL, NULL, NULL, NULL };
/* Version 2: with it. */
static const sqlite3_io_methods k_io_wal = { 2, sq_close, sq_read, sq_write, sq_truncate, sq_sync, sq_size, sq_lock, sq_unlock, sq_check_reserved, sq_control, sq_sector, sq_characteristics,
                                             sq_shm_map, sq_shm_lock, sq_shm_barrier, sq_shm_unmap, NULL, NULL };

/* Whether `host` lies in the folder on the host that the guest's folder `guest` is. */
static bool in_folder(const char *host, const char *guest)
{
    char *root = mg_fs_host_path(guest);
    size_t n = root ? strlen(root) : 0;
    bool in = n && !strncmp(host, root, n) && (host[n] == '/' || host[n] == '\\');
    free(root);
    return in;
}

/* A database that may have a write-ahead log: one that no app of another package opens. */
static bool wal_place(const char *host)
{
    return !mg_path_is_foreign(host) && !in_folder(host, "/data/megler-services") && !in_folder(host, "/storage/emulated/0") && !mg_flag("no-sqlite-wal");
}

/*
 * One in the app's private folder, which no other process opens -- where the app's own native code has it not open: a SQLite
 * of the app's writes such a file with no word to this one.
 */
static bool own_place(const char *host)
{
    const char *internal = mg_fs_internal_dir();
    return internal && internal[0] && !mg_path_is_foreign(host) && in_folder(host, internal) && !in_folder(host, "/data/megler-services") && !mg_fs_host_file_open(host) &&
           !mg_flag("sqlite-file-locks");
}

bool mg_sqlite_wal_place(const char *host) { return host && wal_place(host); }

static const char *path_tail(const char *path);

/* The host's refusal for the log. */
static const char *refusal_said(int err)
{
    switch (err) {
    case MG_E_NOENT: return "no such file";
    case MG_E_ACCESS: return "access denied";
    case MG_E_BUSY: return "in use";
    case MG_E_ISDIR: return "a directory";
    case MG_E_NOSPC: return "no space";
    case MG_E_EXIST: return "exists";
    default: return "an I/O error";
    }
}

/*
 * How many times more a file is asked for once Windows has refused it for access or as in use, and how long the wait before
 * try N is, in N of them: as SQLite's own Windows layer (winRetryIoerr: ten, 25 ms), 1.4 s in all. A file just deleted
 * stays in its folder, refusing every open for access, until the last handle to it is closed -- a scanner's or an indexer's,
 * another thread's, another app's -- and the next transaction's journal has the name of the last one's, deleted a moment
 * ago. Asked once, Total Commander's media scan (0.1.0.699) had 88 of its MediaStore rows refused "unable to open database
 * file (code 14)" in three minutes, each between rows that were taken.
 */
enum { SQ_OPEN_TRIES_MORE = 10, SQ_OPEN_WAIT_MS = 25 };
/* (The log is told of the first of each: a scan can meet hundreds.) */
static volatile i32 g_open_retried, g_open_refused;

static mg_file *open_again(const char *name, int how, int *err, int *tries, int *first)
{
    mg_file *f;
    for (*tries = 0;;) {
        f = mg_file_open(name, how, err);
        if (f || (*err != MG_E_ACCESS && *err != MG_E_BUSY) || *tries == SQ_OPEN_TRIES_MORE) return f;
        if (!*tries) *first = *err;
        ++*tries;
        mg_sleep_ns((u64)(SQ_OPEN_WAIT_MS * *tries) * 1000000u);
    }
}

static int vfs_open(sqlite3_vfs *vfs, const char *name, sqlite3_file *file, int flags, int *out_flags)
{
    sq_file *s = (sq_file *)file;
    char temp[700];
    int how = MG_O_READ, err = 0, first = 0, tries = 0;
    (void)vfs;
    memset(s, 0, sizeof(*s));
    if (!name) {
        /* A file with no name is a scratch file SQLite wants gone when it closes it; it goes into the layer's data folder. */
        const char *dir = megler_data_dir();
        u32 r[2];
        mg_random(r, sizeof(r));
        snprintf(temp, sizeof(temp), "%s%smegler-sqlite-%08x%08x.tmp", dir ? dir : "", dir && dir[0] ? "/" : "", (unsigned)r[0], (unsigned)r[1]);
        name = temp;
        flags |= SQLITE_OPEN_DELETEONCLOSE | SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE;
    }
    if (flags & SQLITE_OPEN_READWRITE) how |= MG_O_WRITE;
    if (flags & SQLITE_OPEN_CREATE) how |= MG_O_CREATE;
    if (flags & SQLITE_OPEN_EXCLUSIVE) how |= MG_O_EXCL;
    for (;;) {
        s->f = mg_file_open(name, how, &err);
        if (!s->f && (flags & SQLITE_OPEN_READWRITE) && !(flags & SQLITE_OPEN_CREATE) && err == MG_E_ACCESS) {
            /* It is there and may only be read: SQLite is given it so, and told. (Refused that too, it is asked for again
               below as it was: to read and write.) */
            s->f = mg_file_open(name, MG_O_READ, &err);
            if (s->f) flags = (flags & ~SQLITE_OPEN_READWRITE) | SQLITE_OPEN_READONLY;
        }
        if (s->f || (err != MG_E_ACCESS && err != MG_E_BUSY) || tries == SQ_OPEN_TRIES_MORE) break;
        if (!tries) first = err;
        tries++;
        mg_sleep_ns((u64)(SQ_OPEN_WAIT_MS * tries) * 1000000u);
    }
    if (s->f && tries && mg_atomic_add(&g_open_retried, 1) <= 20)
        mg_info("sqlite: %s was refused (%s) and opened at try %d", path_tail(name), refusal_said(first), tries + 1);
    if (!s->f) {
        if (err != MG_E_NOENT && mg_atomic_add(&g_open_refused, 1) <= 20)
            mg_warn("sqlite: %s could not be opened%s%s%s: %s, asked %d time(s)", path_tail(name), flags & SQLITE_OPEN_READWRITE ? " to write" : "",
                    flags & SQLITE_OPEN_CREATE ? ", or made" : "", flags & SQLITE_OPEN_MAIN_DB ? "" : " (a journal or a scratch file)",
                    refusal_said(err), tries + 1);
        return SQLITE_CANTOPEN;
    }
    s->path = mg_strdup(name);
    s->delete_on_close = (flags & SQLITE_OPEN_DELETEONCLOSE) != 0;
    /* Only a database itself is locked; its journal belongs to whoever holds the database. */
    if (flags & SQLITE_OPEN_MAIN_DB) s->node = node_get(name);
    if (out_flags) *out_flags = flags;
    s->whose = (u8)(!own_place(name) ? MG_SQLITE_SHARED : flags & SQLITE_OPEN_WAL ? MG_SQLITE_LOGS : MG_SQLITE_OWN);
    if (flags & (SQLITE_OPEN_MAIN_JOURNAL | SQLITE_OPEN_WAL)) {
        beside_is(name, false);
        if (flags & SQLITE_OPEN_MAIN_JOURNAL) {
            mg_lock_acquire(&g_nodes_lock);
            s->journal_of = node_beside(name, "-journal");
            if (s->journal_of) s->journal_of->refs++, s->journal_of->journals++;
            mg_lock_release(&g_nodes_lock);
        } else {
            mg_lock_acquire(&g_nodes_lock);
            s->log_of = node_beside(name, "-wal");
            if (s->log_of) s->log_of->refs++;
            mg_lock_release(&g_nodes_lock);
        }
    }
    s->base.pMethods = (flags & SQLITE_OPEN_MAIN_DB) && wal_place(name) ? &k_io_wal : &k_io;
    return SQLITE_OK;
}

/* A journal that another connection of this process has open, to be removed: cut to nothing ("Journals that stay"). False: nobody has, or it could not be. */
static bool journal_cut(const char *name)
{
    const sq_node *n;
    mg_file *f;
    bool open, cut;
    mg_lock_acquire(&g_nodes_lock);
    n = node_beside(name, "-journal");
    open = n && n->journals > 0;
    mg_lock_release(&g_nodes_lock);
    if (!open || !(f = mg_file_open(name, MG_O_READ | MG_O_WRITE, NULL))) return false;
    cut = mg_file_truncate(f, 0, NULL);
    mg_file_close(f);
    return cut;
}

static int vfs_delete(sqlite3_vfs *vfs, const char *name, int sync_dir)
{
    int err = 0;
    (void)vfs; (void)sync_dir;
    if (journal_cut(name)) {
        beside_is(name, true);
        return SQLITE_OK;
    }
    if (mg_path_remove(name, &err)) {
        beside_is(name, true);
        return SQLITE_OK;
    }
    if (err == MG_E_NOENT) beside_is(name, true);
    return err == MG_E_NOENT ? SQLITE_IOERR_DELETE_NOENT : SQLITE_IOERR_DELETE;
}

static int vfs_access(sqlite3_vfs *vfs, const char *name, int flags, int *out)
{
    mg_stat st;
    const sq_node *n;
    const size_t len = strlen(name);
    const bool journal = len > 8 && !strcmp(name + len - 8, "-journal");
    bool gone = false;
    (void)vfs;
    /* (Before each read of a database: is there a journal, is there a log?) */
    mg_lock_acquire(&g_nodes_lock);
    if ((n = node_beside(name, "-journal")) != NULL) gone = n->no_journal;
    else if ((n = node_beside(name, "-wal")) != NULL) gone = n->no_log;
    mg_lock_release(&g_nodes_lock);
    if (gone) {
        *out = 0;
        return SQLITE_OK;
    }
    *out = mg_path_stat(name, &st, NULL) && !st.is_dir && (!journal || flags != SQLITE_ACCESS_EXISTS || st.size > 0);
    if (n && !*out) beside_is(name, true);
    return SQLITE_OK;
}

/*
 * Names come here as the host's own full paths (the Java side has turned the app's path into one), and are left as they are;
 * but a name in the app's SQL is the app's path, which is turned into the host's here: Gmail's EmailProvider attaches
 * "/data/data/com.google.android.gm/databases/EmailProviderBody.db", which could not be opened (SQLITE_CANTOPEN), and Gmail
 * ended at its start (package 509).
 */
static int vfs_full_path(sqlite3_vfs *vfs, const char *name, int n, char *out)
{
    char *host = mg_fs_app_path_host(name);
    const char *use = host ? host : name;
    int rc = SQLITE_OK;
    (void)vfs;
    if ((int)strlen(use) >= n) rc = SQLITE_CANTOPEN;
    else memcpy(out, use, strlen(use) + 1);
    free(host);
    return rc;
}

static int vfs_randomness(sqlite3_vfs *vfs, int n, char *out) { (void)vfs; mg_random(out, (size_t)n); return n; }
static int vfs_sleep(sqlite3_vfs *vfs, int microseconds) { (void)vfs; mg_sleep_ns((u64)microseconds * 1000u); return microseconds; }

/* Milliseconds since noon, 24 November 4714 BC, which is how SQLite counts days. */
static int vfs_time64(sqlite3_vfs *vfs, sqlite3_int64 *out)
{
    (void)vfs;
    *out = (sqlite3_int64)(mg_time_realtime_ns() / 1000000u) + (sqlite3_int64)24405875 * 8640000;
    return SQLITE_OK;
}

static int vfs_time(sqlite3_vfs *vfs, double *out)
{
    sqlite3_int64 t = 0;
    vfs_time64(vfs, &t);
    *out = (double)t / 86400000.0;
    return SQLITE_OK;
}

static int vfs_last_error(sqlite3_vfs *vfs, int n, char *out) { (void)vfs; if (n > 0) out[0] = 0; return 0; }

static sqlite3_vfs g_vfs = { 2, (int)sizeof(sq_file), 1024, NULL, "megler", NULL, vfs_open, vfs_delete, vfs_access, vfs_full_path, NULL, NULL, NULL, NULL,
                             vfs_randomness, vfs_sleep, vfs_time, vfs_last_error, vfs_time64, NULL, NULL, NULL };

/* What SQLite calls where it has no operating system of its own (SQLITE_OS_OTHER). */
int sqlite3_os_init(void) { return sqlite3_vfs_register(&g_vfs, 1); }
int sqlite3_os_end(void) { return SQLITE_OK; }

bool mg_sqlite_available(void) { return true; }

int mg_sqlite_locks_held(void) { return g_locking; }
int mg_sqlite_waiting(void) { return g_waiting; }

/* A database for the log: its name and the two folders it is in (the app's package and "databases"), not the host's whole path. */
static const char *path_tail(const char *path)
{
    const char *p;
    int folders = 0;
    if (!path) return "(no name)";
    for (p = path + strlen(path); p > path; p--)
        if ((p[-1] == '/' || p[-1] == '\\') && ++folders == 3) break;
    return p;
}

/* A lock's level for the log, and what the other apps cannot do while it is held. */
static const char *level_said(int held)
{
    switch (held) {
    case SQLITE_LOCK_SHARED: return "SHARED (a read: the other apps can read it, and cannot end a write)";
    case SQLITE_LOCK_RESERVED: return "RESERVED (a write begun: the other apps can read it, and cannot write)";
    case SQLITE_LOCK_PENDING: return "PENDING (a write waiting for readers: the other apps can neither read nor write)";
    case SQLITE_LOCK_EXCLUSIVE: return "EXCLUSIVE (a write being put into the file: the other apps can neither read nor write)";
    default: return "none";
    }
}

/* A lock still held when the time to settle is up, as the log is to say it: copied under g_nodes_lock, said without it. */
typedef struct sq_kept {
    char file[200];
    int held;
    u32 thread, ms;
} sq_kept;

bool mg_sqlite_settle(int ms)
{
    u64 until = mg_time_monotonic_ns() + (u64)(ms > 0 ? ms : 0) * 1000000u, now;
    sq_kept kept[8];
    sq_file *s;
    int n = 0, more = 0, i;
    mg_lock_acquire(&g_nodes_lock);
    g_settling = true;
    /* (A writer waiting for readers now: it keeps what it writes, and lets the readers of the other apps in.) */
    for (s = g_held; s; s = s->held_next) pending_drop(s);
    mg_lock_release(&g_nodes_lock);
    while (g_locking > 0 && mg_time_monotonic_ns() < until) mg_sleep_ns(5000000ull);
    mg_lock_acquire(&g_nodes_lock);
    now = mg_time_monotonic_ns();
    for (s = g_held; s; s = s->held_next) {
        if (s->shm) continue;
        if (n == (int)MG_COUNT(kept)) {
            more++;
            continue;
        }
        mg_strlcpy(kept[n].file, path_tail(s->path), sizeof(kept[n].file));
        kept[n].held = s->held;
        kept[n].thread = s->owner;
        kept[n].ms = (u32)((now - s->since) / 1000000u);
        n++;
    }
    mg_lock_release(&g_nodes_lock);
    for (i = 0; i < n; i++)
        mg_warn("sqlite: a lock is kept as the app is suspended: %s, %s, taken %u ms ago by thread %u", kept[i].file, level_said(kept[i].held),
                (unsigned)kept[i].ms, (unsigned)kept[i].thread);
    if (more) mg_warn("sqlite: and %d more locks are kept", more);
    return n == 0;
}

void mg_sqlite_resume(void)
{
    bool was;
    int waiting;
    mg_lock_acquire(&g_nodes_lock);
    was = g_settling;
    waiting = g_waiting;
    g_settling = false;
    mg_cond_broadcast(&g_gate);
    mg_lock_release(&g_nodes_lock);
    if (was && waiting > 0) mg_info("sqlite: the app is back: %d of its threads waited to read a database, and go on", waiting);
}

/* What SQLite has to say of an error or a repair, which a developer sees in Android's log under the same name. */
static void sqlite_said(void *user, int code, const char *text)
{
    static volatile i32 said;
    const int kind = code & 255;
    (void)user;
    if (kind == SQLITE_OK || kind == SQLITE_CONSTRAINT || kind == SQLITE_SCHEMA || kind == SQLITE_NOTICE || code == SQLITE_WARNING_AUTOINDEX) return;
    if (mg_atomic_add(&said, 1) <= 200) mg_info("%s/SQLiteLog: (%d) %s", kind == SQLITE_WARNING ? "W" : "E", code, text);
}

bool mg_sqlite_start(void)
{
    static mg_lock once = MG_LOCK_INIT;
    static int state;                  /* 0 not yet, 1 started, -1 would not */
    mg_lock_acquire(&once);
    if (!state) {
        /* The mutexes must be named before SQLite makes its first one. */
        int rc = sqlite3_config(SQLITE_CONFIG_MUTEX, &k_mutexes);
        if (rc == SQLITE_OK) rc = sqlite3_config(SQLITE_CONFIG_MALLOC, &k_memory);
        if (rc == SQLITE_OK) rc = sqlite3_config(SQLITE_CONFIG_LOG, sqlite_said, NULL);
        /* (Android's limit: four times the largest cursor window.) */
        sqlite3_soft_heap_limit64(8 << 20);
        if (rc == SQLITE_OK) rc = sqlite3_initialize();
        state = rc == SQLITE_OK ? 1 : -1;
        if (rc != SQLITE_OK) mg_err("sqlite: it would not start (%d)", rc);
        else mg_info("sqlite: SQLite %s, on the host layer's files", sqlite3_libversion());
    }
    mg_lock_release(&once);
    return state == 1;
}

/*
 * A connection opened only to read a database in the write-ahead log's format, made able to: SQLite reads such a file
 * only with the log's index in memory shared between connections, which this layer does not give (the k_io above has no
 * xShmMap), or in exclusive locking mode, where the connection keeps the index in its own memory -- built from the -wal
 * file as it first reads, so it reads what was committed there too. Exclusive mode would hold the database locked against
 * every other connection for as long as it is open, readers too, so this one takes no lock at all (no_lock): it writes
 * nothing, and with checkpointing at its close off it leaves the file and its log as they were -- converted to a rollback
 * journal's, as a connection opened to write converts one (drivers/mg_java_sqlite.c, unwal), they would be no longer the
 * log's whose writer may be the app's own SQLite, which has it open as it is. What it does not see is what is committed
 * after it first reads: a snapshot of the file then, where Android's connection, sharing the index, sees each commit. And
 * kept open while the writer checkpoints and starts its log over, it would read the new log's frames where its index has
 * the old one's: it suits a read made at once, as Apple Music's is, and one kept open across another SQLite's writing is
 * not made safe here.
 * Before any statement; false when the file is not one of this layer's or the mode was refused.
 */
bool mg_sqlite_read_wal(void *handle)
{
    sqlite3 *db = (sqlite3 *)handle;
    sqlite3_file *f = NULL;
    if (!db || sqlite3_file_control(db, "main", SQLITE_FCNTL_FILE_POINTER, &f) != SQLITE_OK || !f ||
        (f->pMethods != &k_io && f->pMethods != &k_io_wal)) return false;
    ((sq_file *)f)->no_lock = true;
    sqlite3_db_config(db, SQLITE_DBCONFIG_NO_CKPT_ON_CLOSE, 1, (int *)0);
    return sqlite3_exec(db, "PRAGMA locking_mode=EXCLUSIVE", NULL, NULL, NULL) == SQLITE_OK;
}

#else

bool mg_sqlite_available(void) { return false; }
int mg_sqlite_locks_held(void) { return 0; }
int mg_sqlite_waiting(void) { return 0; }
bool mg_sqlite_settle(int ms) { (void)ms; return true; }
void mg_sqlite_resume(void) { }
bool mg_sqlite_start(void) { return false; }
bool mg_sqlite_read_wal(void *handle) { (void)handle; return false; }
bool mg_sqlite_wal_place(const char *host) { (void)host; return false; }
void mg_sqlite_costs(mg_sqlite_cost out[MG_SQLITE_KINDS]) { memset(out, 0, sizeof(*out) * MG_SQLITE_KINDS); }

#endif

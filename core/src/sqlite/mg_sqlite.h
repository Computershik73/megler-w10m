/*
 * SQLite inside the core.
 *
 * SQLite is not part of this repository. Where its amalgamation has been put
 * (build/sqlite/sqlite3.c and sqlite3.h, tools/sqlite-fetch.sh) the build
 * scripts define MG_HAVE_SQLITE and name that folder as an include path, and
 * mg_sqlite.c compiles the amalgamation into the core with an operating
 * system layer of this core's own under it: files through the host layer
 * (mg_file), so that a database is the same file handled the same way on
 * every host, locks kept for the process's connections and taken on the file
 * for other processes' (Google Play services' databases are every app's), and
 * mutexes that are the host layer's locks. Where it has not, everything here
 * compiles to nothing, mg_sqlite_available is false, and whoever wants a
 * database says so in the log (drivers/mg_java_sqlite.c).
 *
 * Built: thread-safe (serialized), no loading of extensions, no shared
 * libraries of any kind, temporary tables in memory, full-text search (FTS3,
 * FTS4, FTS5) as Android's own build has it. An app's own databases may have a
 * write-ahead log, whose index its connections share as views of the -shm file
 * (mg_sqlite.c, "the write-ahead log's shared memory"); those that every app
 * shares, in Google Play services' folder, and those in the shared storage may
 * not: asked for one, such a database stays with its rollback journal, which is
 * what SQLite itself does on a file system without shared memory. The flag
 * no-sqlite-wal: none has it.
 */
#ifndef MG_SQLITE_H
#define MG_SQLITE_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Whether this build has SQLite in it. */
bool mg_sqlite_available(void);
/*
 * Makes SQLite ready: its mutexes and its file layer are this core's, said to
 * it before its first use. Safe to call any number of times, from any thread.
 * False where there is no SQLite, or it would not start.
 */
bool mg_sqlite_start(void);
/* For the tests: the next `n` blocks SQLite asks for find no room at first (mg_sqlite.c, "SQLite's memory"). */
void mg_sqlite_mem_out(int n);
/* How many of this process's connections hold a lock on their database now, which other processes' may be waiting on. */
int mg_sqlite_locks_held(void);
/*
 * The app is being suspended, and Windows will freeze its process as it is: from this call until mg_sqlite_resume no
 * thread begins to read or write a database (it waits, holding no lock), those in the middle of a read or a transaction
 * go on to its end, and a writer waiting for readers does not keep them out while it waits (mg_sqlite.c, "The app
 * suspended"). Waits up to `ms` for the locks held to be let go: true when none is left, and where one is, false, with
 * the log saying which file, at what level, and by which thread.
 */
bool mg_sqlite_settle(int ms);
/* The app is back: the threads that waited go on. (Left uncalled, they go on by themselves after ten seconds of running.) */
void mg_sqlite_resume(void);
/* How many threads wait to begin reading a database now, between the two. */
int mg_sqlite_waiting(void);
/*
 * Text in SQL as Android's SQLite has it (mg_sqlite_text.c). _init: LIKE, lower(), upper(), REGEXP and the full-text tokenizer "icu", on every connection by
 * itself. _android: what Android's database classes add, the collation UNICODE and the comparisons of phone numbers; _localized: LOCALIZED and PHONEBOOK
 * for a language. Each SQLite's result.
 */
struct sqlite3;
int mg_sqlite_text_init(struct sqlite3 *db);
/* A tokenizer for FTS3 and FTS4 by its module (a sqlite3_tokenizer_module), without a look at the database (mg_sqlite3.c). */
int mg_sqlite3_tokenizer(struct sqlite3 *db, const char *name, const void *module);
int mg_sqlite_text_android(struct sqlite3 *db);
int mg_sqlite_text_localized(struct sqlite3 *db, const char *locale);
/* The two ways Android compares phone numbers, and a number's digits from its end (mg_sqlite_phone.c). */
bool mg_phone_compare_strict(const char *a, const char *b);
bool mg_phone_compare_loose(const char *a, const char *b, int min_match);
void mg_phone_stripped_reversed(const char *in, char *out, const int len, int *outlen);
/*
 * A connection (an sqlite3 *) just opened only to read a database in the write-ahead log's format, made able to read it
 * without memory shared between connections: exclusive locking mode, the log's index in its own memory, no lock taken
 * and no checkpoint at its close (mg_sqlite.c says why). Before any statement on it; false where that could not be done.
 */
bool mg_sqlite_read_wal(void *handle);
/*
 * What the databases have cost so far: pieces read and written, and how often what was written had to be on the disk before the app went
 * on, which is what a write costs (9 ms on the HP Elite x3), with the time those took, and the time the reads took. For the log (run/mg_cpu.c).
 */
enum {
    MG_SQLITE_OWN,         /* the app's own databases and their journals */
    MG_SQLITE_LOGS,        /* their write-ahead logs */
    MG_SQLITE_SHARED,      /* the ones other apps open too, and those outside its folder */
    MG_SQLITE_KINDS
};
typedef struct mg_sqlite_cost {
    u32 reads, writes, syncs, ahead;   /* ahead: pages that came with another (mg_sqlite.c, "Read ahead") */
    u64 sync_us, read_us;
} mg_sqlite_cost;
void mg_sqlite_costs(mg_sqlite_cost out[MG_SQLITE_KINDS]);
/* For the tests: databases read in pieces larger than a page (1) or not (0), whatever the host; -1: as the host has it. */
void mg_sqlite_ahead_want(int want);
/* Whether the database at this path of the host's may have a write-ahead log. */
bool mg_sqlite_wal_place(const char *host);
/*
 * Whether a rollback journal is cut to nothing at the end of a transaction and stays, as Android has it (journal_mode TRUNCATE), open for the next one where no other
 * process can have the database open: SQLiteGlobal's default asks (mg_sqlite.c, "Journals that stay"). False: it is removed each time (DELETE), as SQLite has it itself.
 */
bool mg_sqlite_journals_stay(void);

#ifdef __cplusplus
}
#endif

#endif

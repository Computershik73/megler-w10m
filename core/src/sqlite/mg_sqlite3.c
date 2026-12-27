/*
 * SQLite's amalgamation, compiled into the core when it is there (see
 * mg_sqlite.h). Nothing else is in this file, and nothing of the core's is
 * included before it: SQLite has names of its own for the integer types
 * (u8, u32, i64) and must not see the core's, nor the core's macros.
 * What stands under it in place of an operating system is mg_sqlite.c.
 */
#if defined(MG_HAVE_SQLITE) && MG_HAVE_SQLITE

/* No operating system layer of SQLite's own, neither Unix's nor Windows': the one below, on every host. */
#define SQLITE_OS_OTHER 1
#define SQLITE_THREADSAFE 1
#define SQLITE_OMIT_LOAD_EXTENSION 1
#define SQLITE_OMIT_DEPRECATED 1
/*
 * (Not SQLITE_DEFAULT_MEMSTATUS=0, common as it is: with it this version's full-text search corrupted the heap on 32-bit
 * ARM the second time a connection used it -- glibc's "double free or corruption", found by building SQLite with one option
 * at a time. The statistics cost a mutex for each allocation.)
 */
/* Temporary tables and indices in memory: nothing here hands out names for temporary files worth having. */
#define SQLITE_TEMP_STORE 3
/* As Android builds it, where an app's schema or its queries would notice. */
#define SQLITE_ENABLE_FTS3 1
/* (Not SQLITE_ENABLE_FTS3_PARENTHESIS, which Android's has not: with it "cat -dog" and "a AND b" say something else to MATCH.) */
#define SQLITE_ENABLE_FTS4 1
#define SQLITE_ENABLE_FTS5 1
#define SQLITE_DEFAULT_AUTOVACUUM 1
#define SQLITE_DEFAULT_JOURNAL_SIZE_LIMIT 1048576
#define SQLITE_HAVE_ISNAN 1
/*
 * And where its migrations would: with SQLite's own way of today ALTER TABLE ... RENAME writes the new name into the other tables' foreign keys and
 * refuses where a view or a trigger names a table that is gone for the moment, which is how an app that makes a table anew leaves its schema halfway.
 */
#define SQLITE_DEFAULT_LEGACY_ALTER_TABLE 1
#define SQLITE_ALLOW_ROWID_IN_VIEW 1
/* LIKE, lower(), upper(), REGEXP and the tokenizer "icu" as Android's build with ICU has them (mg_sqlite_text.c), on every connection. */
#define SQLITE_EXTRA_AUTOEXT mg_sqlite_text_init
/* The pages all of the connections keep in memory share one limit (sqlite3_soft_heap_limit64, mg_sqlite.c). */
#define SQLITE_ENABLE_MEMORY_MANAGEMENT 1

/* It is somebody else's code, and compiles with warnings of its own at the levels this core is built at. */
#if defined(_MSC_VER)
#pragma warning(push, 0)
#elif defined(__GNUC__)
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-variable"
#pragma GCC diagnostic ignored "-Wimplicit-fallthrough"
#pragma GCC diagnostic ignored "-Wcast-function-type"
#pragma GCC diagnostic ignored "-Wstringop-overflow"
#pragma GCC diagnostic ignored "-Warray-bounds"
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#pragma GCC diagnostic ignored "-Wmaybe-uninitialized"
#pragma GCC diagnostic ignored "-Wunused-but-set-variable"
#pragma GCC diagnostic ignored "-Wempty-body"
#pragma GCC diagnostic ignored "-Wtype-limits"
#endif
#include "sqlite3.c"

/*
 * A tokenizer of the core's for FTS3 and FTS4 (mg_sqlite_text.c), put where FTS3 keeps them, which nothing outside of this file can. SQL's own way there,
 * SELECT fts3_tokenizer(name, module), reads the database's file first, as every SELECT of a new connection's does: one opened while another connection
 * wrote was refused, "database is locked", before it had so much as a busy timeout.
 */
int mg_sqlite3_tokenizer(sqlite3 *db, const char *name, const void *module)
{
    FuncDef *f = sqlite3FindFunction(db, "fts3_tokenizer", 2, SQLITE_UTF8, 0);
    if (!f || !f->pUserData) return SQLITE_ERROR;
    return sqlite3Fts3HashInsert((Fts3Hash *)f->pUserData, name, (int)strlen(name) + 1, (void *)module) ? SQLITE_NOMEM : SQLITE_OK;
}
#if defined(_MSC_VER)
#pragma warning(pop)
#elif defined(__GNUC__)
#pragma GCC diagnostic pop
#endif

#else

/* (A translation unit must have something in it.) */
typedef int mg_sqlite3_not_built;

#endif

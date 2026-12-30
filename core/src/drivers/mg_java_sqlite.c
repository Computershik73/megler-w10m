/*
 * Databases for a Java app: the native halves of android.database.sqlite.SQLiteConnection and android.database.CursorWindow,
 * which are Android's own Java (core/framework-overlay/android/database).
 *
 * A connection is SQLite's handle and what goes with it, a statement SQLite's own, both held by Java as longs and used by
 * one thread at a time (SQLiteConnectionPool sees to that). The methods are those of Android's
 * android_database_SQLiteConnection.cpp and android_database_CursorWindow.cpp, on the SQLite compiled into the core
 * (sqlite/mg_sqlite.h), over the host layer's files: the errors and their words are Android's, since apps read both.
 *
 * What a query answers goes into a window row by row in one call, and never more of it than the window holds; its numbers
 * are read by Java itself, straight from the window's memory (CursorWindow.java; the layout is cw and cw_slot below). It was
 * a call of Java's to C for each column of each row, and every row of every query made into objects: a list of a messenger's
 * whole history was in memory for its first screen.
 *
 * The collations and the functions Android registers on every connection -- LOCALIZED, PHONEBOOK, UNICODE, PHONE_NUMBERS_EQUAL -- are
 * Android's own ICU's and its own rules (sqlite/mg_sqlite_text.c).
 *
 * A path is the app's, as Android names it (/data/data/<package>/databases/x.db); SQLite is given the host's path for it.
 * ":memory:" and the empty name stay what they are to SQLite.
 *
 * Where the core was built without SQLite no database can be opened -- SQLiteCantOpenDatabaseException in the app, which
 * apps are written to survive -- and the log says once, in a sentence, that this build has none and what would give it one.
 */
#include <stdio.h>
#include <stdlib.h>

#include "../bionic/mg_bionic.h"
#include "../bionic/mg_fd.h"
#include "../dvm/mg_dvm_internal.h"
#include "../sqlite/mg_sqlite.h"
#include "mg_java.h"

#define N(name) static void name(mg_jcall *c)

/* ---------------------------------------------------------------- windows */

/* android.database.Cursor.FIELD_TYPE_*. */
enum { CW_NULL = 0, CW_INTEGER = 1, CW_FLOAT = 2, CW_STRING = 3, CW_BLOB = 4 };

/* A cell. CursorWindow.java reads `type` at 0 and `v` at 8. */
typedef struct cw_slot {
    i32 type;
    u32 size;                          /* of a text, the 0 at its end with it, or of a blob */
    union {
        i64 l;
        double d;
        u64 at;                        /* where in `bytes` a text or a blob is */
    } v;
} cw_slot;

/* A window. CursorWindow.java reads `rows` at 0, `cols` at 4 and `slots` at 8. */
typedef struct cw {
    i32 rows, cols;
    i64 slots;                         /* the cells' address, row after row */
    size_t slots_room;                 /* how many there is room for */
    u8 *bytes;                         /* the texts and the blobs */
    size_t used, room;
    size_t limit;                      /* what it may hold at most, as Android counts it: 16 bytes a cell, a text or a blob to whole words of four bytes */
    bool read_only;                    /* one that came in a parcel */
} cw;

#define WINDOW(i) ((cw *)(mg_addr)c->args[i].j)
#define SLOTS(w) ((cw_slot *)(mg_addr)(w)->slots)

static bool cw_fits(const cw *w, size_t more) { return (size_t)w->rows * (size_t)w->cols * sizeof(cw_slot) + w->used + more <= w->limit; }

static cw_slot *cw_cell(const cw *w, i32 row, i32 col)
{
    if (!w || row < 0 || row >= w->rows || col < 0 || col >= w->cols) return NULL;
    return SLOTS(w) + (size_t)row * (size_t)w->cols + (size_t)col;
}

static void cw_clear(cw *w)
{
    if (w->read_only) return;
    w->rows = w->cols = 0;
    w->used = 0;
}

static bool cw_columns(cw *w, i32 n)
{
    if (w->read_only || n < 0 || ((w->cols > 0 || w->rows > 0) && w->cols != n)) return false;
    w->cols = n;
    return true;
}

static bool cw_add_row(cw *w)
{
    const size_t n = (size_t)w->cols, have = (size_t)w->rows * n;
    if (w->read_only || !cw_fits(w, n * sizeof(cw_slot))) return false;
    if (have + n > w->slots_room) {
        size_t room = w->slots_room ? w->slots_room * 2 : 64;
        void *p;
        while (room < have + n) room *= 2;
        p = realloc((void *)(mg_addr)w->slots, room * sizeof(cw_slot));
        if (!p) return false;
        w->slots = (i64)(mg_addr)p;
        w->slots_room = room;
    }
    memset(SLOTS(w) + have, 0, n * sizeof(cw_slot));
    w->rows++;
    return true;
}

/* A text (its closing 0 counted in `n`) or a blob into a cell. */
static bool cw_put_bytes(cw *w, cw_slot *s, i32 type, const void *p, size_t n)
{
    const size_t whole = (n + 3) & ~(size_t)3;
    if (w->read_only || !s || !cw_fits(w, whole)) return false;
    if (w->used + whole > w->room) {
        size_t room = w->room ? w->room * 2 : 1024;
        u8 *b;
        while (room < w->used + whole) room *= 2;
        b = (u8 *)realloc(w->bytes, room);
        if (!b) return false;
        w->bytes = b;
        w->room = room;
    }
    if (n) memcpy(w->bytes + w->used, p, n);
    s->type = type;
    s->size = (u32)n;
    s->v.at = w->used;
    w->used += whole;
    return true;
}

/*
 * The cells of a window that has gone stay where they are until sixteen more have: Java reads numbers from them with no lock,
 * and an app may close a cursor on one thread while another still reads it, which Android answers with an exception.
 */
static void cw_gone(cw *w)
{
    static mg_lock lock = MG_LOCK_NAMED("the closed cursor windows' lock");
    static cw *kept[16];
    static u32 next;
    cw *old = w;
    if (!w) return;
    w->rows = w->cols = 0;
    free(w->bytes);
    w->bytes = NULL;
    w->used = w->room = 0;
    if (w->slots_room <= 4096) {
        mg_lock_acquire(&lock);
        old = kept[next % MG_COUNT(kept)];
        kept[next++ % MG_COUNT(kept)] = w;
        mg_lock_release(&lock);
    }
    if (!old) return;
    free((void *)(mg_addr)old->slots);
    free(old);
}

/* How many UTF-16 units `n` bytes of UTF-8 are; and they, where `out` is given. What is not UTF-8 is U+FFFD, a byte at a time. */
static i32 units_of(const u8 *p, size_t n, u16 *out)
{
    size_t i = 0;
    i32 k = 0;
    while (i < n) {
        u32 b = p[i], x = 0xFFFD, more = 0, j;
        if (b < 0x80) {
            if (out) out[k] = (u16)b;
            k++;
            i++;
            continue;
        }
        if (b >= 0xC0 && b < 0xE0) more = 1;
        else if (b >= 0xE0 && b < 0xF0) more = 2;
        else if (b >= 0xF0 && b < 0xF8) more = 3;
        if (more && i + more < n) {
            u32 y = b & (0x3Fu >> more);
            for (j = 1; j <= more && (p[i + j] & 0xC0) == 0x80; j++) y = y << 6 | (p[i + j] & 0x3Fu);
            if (j > more) x = y;
            else more = 0;
        } else {
            more = 0;
        }
        if (x >= 0x10000 && x < 0x110000) {
            if (out) {
                out[k] = (u16)(0xD800 + ((x - 0x10000) >> 10));
                out[k + 1] = (u16)(0xDC00 + ((x - 0x10000) & 0x3FF));
            }
            k += 2;
        } else {
            if (out) out[k] = (u16)(x < 0x10000 ? x : 0xFFFD);
            k++;
        }
        i += more + 1;
    }
    return k;
}

static mg_jobj *string_of(const u8 *p, size_t n)
{
    u16 here[512], *u = here;
    mg_jobj *s;
    i32 k;
    if (n > MG_COUNT(here)) u = (u16 *)mg_alloc(n * sizeof(u16));      /* (never more units than bytes) */
    k = units_of(p, n, u);
    s = mg_dvm_new_string_utf16(u, k);
    if (u != here) free(u);
    return s;
}

/* A Java string's text as UTF-8, malloc'd; its bytes without the 0 after them in *n. */
static char *bytes_of(mg_jobj *s, size_t *n)
{
    i32 len = 0, i;
    const u16 *u = mg_dvm_string_utf16(s, &len);
    char *b = (char *)mg_alloc((size_t)len * 3 + 1);
    size_t k = 0;
    for (i = 0; i < len; i++) {
        u32 x = u[i];
        if (x >= 0xD800 && x < 0xDC00 && i + 1 < len && u[i + 1] >= 0xDC00 && u[i + 1] < 0xE000) x = 0x10000 + ((x - 0xD800) << 10) + (u[++i] - 0xDC00u);
        if (x < 0x80) {
            b[k++] = (char)x;
        } else if (x < 0x800) {
            b[k++] = (char)(0xC0 | x >> 6);
            b[k++] = (char)(0x80 | (x & 0x3F));
        } else if (x < 0x10000) {
            b[k++] = (char)(0xE0 | x >> 12);
            b[k++] = (char)(0x80 | (x >> 6 & 0x3F));
            b[k++] = (char)(0x80 | (x & 0x3F));
        } else {
            b[k++] = (char)(0xF0 | x >> 18);
            b[k++] = (char)(0x80 | (x >> 12 & 0x3F));
            b[k++] = (char)(0x80 | (x >> 6 & 0x3F));
            b[k++] = (char)(0x80 | (x & 0x3F));
        }
    }
    b[k] = 0;
    *n = k;
    return b;
}

static void no_cell(i32 row, i32 col)
{
    mg_dvm_throw("java/lang/IllegalStateException",
                 "Couldn't read row %d, col %d from CursorWindow.  Make sure the Cursor is initialized correctly before accessing data from it.", (int)row, (int)col);
}

/* What SQLite's own errors are thrown by, without a database: "unknown error (code 0 SQLITE_OK): <what>". */
static void wrong_type(const char *what) { mg_dvm_throw("android/database/sqlite/SQLiteException", "unknown error (code 0 SQLITE_OK): %s", what); }

N(cw_nativeCreate)
{
    cw *w;
    if (c->args[1].i < 0 || !(w = (cw *)calloc(1, sizeof(*w)))) {
        const char *name = mg_dvm_string_utf8(c->args[0].l);
        mg_dvm_throw("android/database/CursorWindowAllocationException", "Could not allocate CursorWindow '%s' of size %d due to error %d.", name ? name : "", (int)c->args[1].i,
                     c->args[1].i < 0 ? -38 : -12);
        c->ret.j = 0;
        return;
    }
    w->limit = (size_t)c->args[1].i;
    c->ret.j = (i64)(mg_addr)w;
}

N(cw_nativeDispose) { cw_gone(WINDOW(0)); }
N(cw_nativeClear) { cw_clear(WINDOW(0)); }
N(cw_nativeSetNumColumns) { c->ret.z = cw_columns(WINDOW(0), c->args[1].i); }
N(cw_nativeAllocRow) { c->ret.z = cw_add_row(WINDOW(0)); }

N(cw_nativeFreeLastRow)
{
    cw *w = WINDOW(0);
    if (!w->read_only && w->rows > 0) w->rows--;
}

N(cw_nativeGetString)
{
    const cw *w = WINDOW(0);
    const cw_slot *s = cw_cell(w, c->args[1].i, c->args[2].i);
    char text[40];
    c->ret.l = NULL;
    if (!s) {
        no_cell(c->args[1].i, c->args[2].i);
        return;
    }
    switch (s->type) {
    case CW_STRING: c->ret.l = string_of(w->bytes + s->v.at, s->size ? s->size - 1 : 0); break;
    case CW_INTEGER:
        snprintf(text, sizeof(text), "%lld", (long long)s->v.l);
        c->ret.l = mg_dvm_new_string(text);
        break;
    case CW_FLOAT:
        snprintf(text, sizeof(text), "%g", s->v.d);
        c->ret.l = mg_dvm_new_string(text);
        break;
    case CW_BLOB: wrong_type("Unable to convert BLOB to string"); break;
    default: break;
    }
}

/* A text into the array, as many characters as it has: that number, or, where the array has no room for them, below 0 and nothing written. */
N(cw_nativeCopyString)
{
    const cw *w = WINDOW(0);
    const cw_slot *s = cw_cell(w, c->args[1].i, c->args[2].i);
    mg_jobj *to = c->args[3].l;
    char text[40];
    const u8 *p = NULL;
    size_t n = 0;
    i32 k;
    c->ret.i = 0;
    if (!s) {
        no_cell(c->args[1].i, c->args[2].i);
        return;
    }
    switch (s->type) {
    case CW_STRING:
        p = w->bytes + s->v.at;
        n = s->size ? s->size - 1 : 0;
        break;
    case CW_INTEGER: n = (size_t)snprintf(text, sizeof(text), "%lld", (long long)s->v.l); break;
    case CW_FLOAT: n = (size_t)snprintf(text, sizeof(text), "%g", s->v.d); break;
    case CW_BLOB: wrong_type("Unable to convert BLOB to string"); return;
    default: return;
    }
    if (!p) p = (const u8 *)text;
    k = units_of(p, n, NULL);
    if (!to || (i32)to->u.arr.len < k) {
        c->ret.i = -k - 1;
        return;
    }
    units_of(p, n, (u16 *)to->u.arr.data);
    c->ret.i = k;
}

N(cw_nativeGetBlob)
{
    const cw *w = WINDOW(0);
    const cw_slot *s = cw_cell(w, c->args[1].i, c->args[2].i);
    c->ret.l = NULL;
    if (!s) {
        no_cell(c->args[1].i, c->args[2].i);
        return;
    }
    if (s->type == CW_BLOB || s->type == CW_STRING) {
        mg_jobj *a = mg_dvm_new_array("[B", (i32)s->size);
        if (a && s->size) memcpy(a->u.arr.data, w->bytes + s->v.at, s->size);
        c->ret.l = a;
    } else if (s->type == CW_INTEGER) {
        wrong_type("INTEGER data in nativeGetBlob ");
    } else if (s->type == CW_FLOAT) {
        wrong_type("FLOAT data in nativeGetBlob ");
    }
}

/* What Java does not read by itself: a number of a text, and the errors. */
N(cw_nativeGetLong)
{
    const cw *w = WINDOW(0);
    const cw_slot *s = cw_cell(w, c->args[1].i, c->args[2].i);
    c->ret.j = 0;
    if (!s) no_cell(c->args[1].i, c->args[2].i);
    else if (s->type == CW_INTEGER) c->ret.j = s->v.l;
    else if (s->type == CW_FLOAT) c->ret.j = (i64)s->v.d;
    else if (s->type == CW_STRING) c->ret.j = s->size > 1 ? strtoll((const char *)w->bytes + s->v.at, NULL, 0) : 0;
    else if (s->type == CW_BLOB) wrong_type("Unable to convert BLOB to long");
}

N(cw_nativeGetDouble)
{
    const cw *w = WINDOW(0);
    const cw_slot *s = cw_cell(w, c->args[1].i, c->args[2].i);
    c->ret.d = 0;
    if (!s) no_cell(c->args[1].i, c->args[2].i);
    else if (s->type == CW_INTEGER) c->ret.d = (double)s->v.l;
    else if (s->type == CW_FLOAT) c->ret.d = s->v.d;
    else if (s->type == CW_STRING) c->ret.d = s->size > 1 ? strtod((const char *)w->bytes + s->v.at, NULL) : 0;
    else if (s->type == CW_BLOB) wrong_type("Unable to convert BLOB to double");
}

N(cw_nativePutBlob)
{
    cw *w = WINDOW(0);
    mg_jobj *a = c->args[1].l;
    c->ret.z = a && cw_put_bytes(w, cw_cell(w, c->args[2].i, c->args[3].i), CW_BLOB, a->u.arr.data, (size_t)a->u.arr.len);
}

N(cw_nativePutString)
{
    cw *w = WINDOW(0);
    size_t n = 0;
    char *text;
    c->ret.z = false;
    if (!c->args[1].l) return;
    text = bytes_of(c->args[1].l, &n);
    c->ret.z = cw_put_bytes(w, cw_cell(w, c->args[2].i, c->args[3].i), CW_STRING, text, n + 1);
    free(text);
}

/* A number, or nothing: Java's own bits of it. */
N(cw_nativePut)
{
    cw *w = WINDOW(0);
    cw_slot *s = w->read_only ? NULL : cw_cell(w, c->args[3].i, c->args[4].i);
    if (s) {
        s->type = c->args[1].i;
        s->size = 0;
        s->v.l = c->args[2].j;
    }
    c->ret.z = s != NULL;
}

/* For a parcel: rows, columns, the cells and the bytes, one after the other. */
N(cw_nativeWrite)
{
    const cw *w = WINDOW(0);
    const size_t cells = (size_t)w->rows * (size_t)w->cols * sizeof(cw_slot);
    mg_jobj *a = mg_dvm_new_array("[B", (i32)(8 + cells + w->used));
    if (a) {
        u8 *p = (u8 *)a->u.arr.data;
        memcpy(p, &w->rows, 4);
        memcpy(p + 4, &w->cols, 4);
        if (cells) memcpy(p + 8, SLOTS(w), cells);
        if (w->used) memcpy(p + 8 + cells, w->bytes, w->used);
    }
    c->ret.l = a;
}

N(cw_nativeRead)
{
    mg_jobj *a = c->args[0].l;
    const u8 *p = a ? (const u8 *)a->u.arr.data : NULL;
    const size_t n = a ? (size_t)a->u.arr.len : 0;
    size_t cells = 0, count = 0, i;
    i32 rows = 0, cols = 0;
    cw *w = NULL;
    bool right = n >= 8;
    if (right) {
        memcpy(&rows, p, 4);
        memcpy(&cols, p + 4, 4);
        right = rows >= 0 && cols >= 0 && (u64)rows * (u64)cols <= n / sizeof(cw_slot);
    }
    if (right) {
        count = (size_t)rows * (size_t)cols;
        cells = count * sizeof(cw_slot);
        right = cells <= n - 8 && (w = (cw *)calloc(1, sizeof(*w))) != NULL;
    }
    if (right) {
        w->slots = (i64)(mg_addr)malloc(cells ? cells : 1);
        w->bytes = (u8 *)malloc(n - 8 - cells + 1);
        right = w->slots && w->bytes;
    }
    if (right) {
        if (cells) memcpy(SLOTS(w), p + 8, cells);
        w->used = w->room = n - 8 - cells;
        if (w->used) memcpy(w->bytes, p + 8 + cells, w->used);
        w->slots_room = count;
        /* (What comes from elsewhere is looked at once: no cell reaches past the bytes.) */
        for (i = 0; i < count && right; i++) {
            const cw_slot *s = SLOTS(w) + i;
            if (s->type == CW_STRING || s->type == CW_BLOB) right = s->v.at <= w->used && s->size <= w->used - s->v.at && (s->type == CW_BLOB || s->size == 0 || w->bytes[s->v.at + s->size - 1] == 0);
        }
        w->rows = rows;
        w->cols = cols;
        w->limit = n;
        w->read_only = true;
    }
    if (!right) {
        if (w) {
            free((void *)(mg_addr)w->slots);
            free(w->bytes);
            free(w);
        }
        mg_dvm_throw("android/database/CursorWindowAllocationException", "Could not create CursorWindow from Parcel due to error %d, process fd count=%d", -2147483647, 0);
        w = NULL;
    }
    c->ret.j = (i64)(mg_addr)w;
}

static const mg_jhle k_window[] = {
    { "android/database/CursorWindow", "nativeCreate", "(Ljava/lang/String;I)J", cw_nativeCreate },
    { "android/database/CursorWindow", "nativeDispose", "(J)V", cw_nativeDispose },
    { "android/database/CursorWindow", "nativeClear", "(J)V", cw_nativeClear },
    { "android/database/CursorWindow", "nativeSetNumColumns", "(JI)Z", cw_nativeSetNumColumns },
    { "android/database/CursorWindow", "nativeAllocRow", "(J)Z", cw_nativeAllocRow },
    { "android/database/CursorWindow", "nativeFreeLastRow", "(J)V", cw_nativeFreeLastRow },
    { "android/database/CursorWindow", "nativeGetString", "(JII)Ljava/lang/String;", cw_nativeGetString },
    { "android/database/CursorWindow", "nativeCopyString", "(JII[C)I", cw_nativeCopyString },
    { "android/database/CursorWindow", "nativeGetBlob", "(JII)[B", cw_nativeGetBlob },
    { "android/database/CursorWindow", "nativeGetLong", "(JII)J", cw_nativeGetLong },
    { "android/database/CursorWindow", "nativeGetDouble", "(JII)D", cw_nativeGetDouble },
    { "android/database/CursorWindow", "nativePutBlob", "(J[BII)Z", cw_nativePutBlob },
    { "android/database/CursorWindow", "nativePutString", "(JLjava/lang/String;II)Z", cw_nativePutString },
    { "android/database/CursorWindow", "nativePut", "(JIJII)Z", cw_nativePut },
    { "android/database/CursorWindow", "nativeWrite", "(J)[B", cw_nativeWrite },
    { "android/database/CursorWindow", "nativeRead", "([B)J", cw_nativeRead },
    { NULL, NULL, NULL, NULL },
};

const mg_jhle *mg_java_window_natives(void) { return k_window; }

/* ------------------------------------------------------------- connections */

#if defined(MG_HAVE_SQLITE) && MG_HAVE_SQLITE

#include "sqlite3.h"

/* Android's flags of an opening (SQLiteDatabase). */
#define OPEN_READONLY 0x00000001
#define CREATE_IF_NECESSARY 0x10000000

/* How long a statement waits for another connection's lock before it is "database is locked", as Android's. */
enum { BUSY_MS = 2500 };

typedef struct sq_conn {
    sqlite3 *db;
    volatile i32 canceled;             /* CancellationSignal.cancel, from another thread */
} sq_conn;

#define CONN ((sq_conn *)(mg_addr)c->args[0].j)
#define STMT ((sqlite3_stmt *)(mg_addr)c->args[1].j)

/* The errors' names, as Android's exceptions say them after their numbers. */
static const char *code_name(int code)
{
    static const struct { int code; const char *name; } names[] = {
        { 4, "SQLITE_ABORT" }, { 23, "SQLITE_AUTH" }, { 5, "SQLITE_BUSY" }, { 14, "SQLITE_CANTOPEN" }, { 19, "SQLITE_CONSTRAINT" }, { 11, "SQLITE_CORRUPT" },
        { 101, "SQLITE_DONE" }, { 16, "SQLITE_EMPTY" }, { 1, "SQLITE_ERROR" }, { 24, "SQLITE_FORMAT" }, { 13, "SQLITE_FULL" }, { 2, "SQLITE_INTERNAL" },
        { 9, "SQLITE_INTERRUPT" }, { 10, "SQLITE_IOERR" }, { 6, "SQLITE_LOCKED" }, { 20, "SQLITE_MISMATCH" }, { 21, "SQLITE_MISUSE" }, { 22, "SQLITE_NOLFS" },
        { 7, "SQLITE_NOMEM" }, { 26, "SQLITE_NOTADB" }, { 12, "SQLITE_NOTFOUND" }, { 27, "SQLITE_NOTICE" }, { 0, "SQLITE_OK" }, { 3, "SQLITE_PERM" },
        { 15, "SQLITE_PROTOCOL" }, { 25, "SQLITE_RANGE" }, { 8, "SQLITE_READONLY" }, { 100, "SQLITE_ROW" }, { 17, "SQLITE_SCHEMA" }, { 18, "SQLITE_TOOBIG" },
        { 28, "SQLITE_WARNING" }, { 516, "SQLITE_ABORT_ROLLBACK" }, { 261, "SQLITE_BUSY_RECOVERY" }, { 517, "SQLITE_BUSY_SNAPSHOT" },
        { 1038, "SQLITE_CANTOPEN_CONVPATH" }, { 782, "SQLITE_CANTOPEN_FULLPATH" }, { 526, "SQLITE_CANTOPEN_ISDIR" }, { 270, "SQLITE_CANTOPEN_NOTEMPDIR" },
        { 275, "SQLITE_CONSTRAINT_CHECK" }, { 531, "SQLITE_CONSTRAINT_COMMITHOOK" }, { 787, "SQLITE_CONSTRAINT_FOREIGNKEY" }, { 1043, "SQLITE_CONSTRAINT_FUNCTION" },
        { 1299, "SQLITE_CONSTRAINT_NOTNULL" }, { 1555, "SQLITE_CONSTRAINT_PRIMARYKEY" }, { 2579, "SQLITE_CONSTRAINT_ROWID" }, { 1811, "SQLITE_CONSTRAINT_TRIGGER" },
        { 2067, "SQLITE_CONSTRAINT_UNIQUE" }, { 2323, "SQLITE_CONSTRAINT_VTAB" }, { 267, "SQLITE_CORRUPT_VTAB" }, { 3338, "SQLITE_IOERR_ACCESS" },
        { 2826, "SQLITE_IOERR_BLOCKED" }, { 3594, "SQLITE_IOERR_CHECKRESERVEDLOCK" }, { 4106, "SQLITE_IOERR_CLOSE" }, { 6666, "SQLITE_IOERR_CONVPATH" },
        { 2570, "SQLITE_IOERR_DELETE" }, { 5898, "SQLITE_IOERR_DELETE_NOENT" }, { 4362, "SQLITE_IOERR_DIR_CLOSE" }, { 1290, "SQLITE_IOERR_DIR_FSYNC" },
        { 1802, "SQLITE_IOERR_FSTAT" }, { 1034, "SQLITE_IOERR_FSYNC" }, { 6410, "SQLITE_IOERR_GETTEMPPATH" }, { 3850, "SQLITE_IOERR_LOCK" },
        { 6154, "SQLITE_IOERR_MMAP" }, { 3082, "SQLITE_IOERR_NOMEM" }, { 2314, "SQLITE_IOERR_RDLOCK" }, { 266, "SQLITE_IOERR_READ" }, { 5642, "SQLITE_IOERR_SEEK" },
        { 5130, "SQLITE_IOERR_SHMLOCK" }, { 5386, "SQLITE_IOERR_SHMMAP" }, { 4618, "SQLITE_IOERR_SHMOPEN" }, { 4874, "SQLITE_IOERR_SHMSIZE" },
        { 522, "SQLITE_IOERR_SHORT_READ" }, { 1546, "SQLITE_IOERR_TRUNCATE" }, { 2058, "SQLITE_IOERR_UNLOCK" }, { 778, "SQLITE_IOERR_WRITE" },
        { 262, "SQLITE_LOCKED_SHAREDCACHE" }, { 539, "SQLITE_NOTICE_RECOVER_ROLLBACK" }, { 283, "SQLITE_NOTICE_RECOVER_WAL" }, { 256, "SQLITE_OK_LOAD_PERMANENTLY" },
        { 520, "SQLITE_READONLY_CANTLOCK" }, { 1032, "SQLITE_READONLY_DBMOVED" }, { 264, "SQLITE_READONLY_RECOVERY" }, { 776, "SQLITE_READONLY_ROLLBACK" },
        { 284, "SQLITE_WARNING_AUTOINDEX" },
    };
    size_t i;
    for (i = 0; i < MG_COUNT(names); i++)
        if (names[i].code == code) return names[i].name;
    return NULL;
}

/* SQLite's error `code` as the exception Android throws for it; `said` SQLite's own words, `more` Android's after them. */
static void error_thrown(int code, const char *said, const char *more)
{
    const char *cls, *name = code_name(code);
    switch (code & 0xff) {
    case SQLITE_IOERR: cls = "SQLiteDiskIOException"; break;
    case SQLITE_CORRUPT:
    case SQLITE_NOTADB: cls = "SQLiteDatabaseCorruptException"; break;
    case SQLITE_CONSTRAINT: cls = "SQLiteConstraintException"; break;
    case SQLITE_ABORT: cls = "SQLiteAbortException"; break;
    case SQLITE_DONE:
        cls = "SQLiteDoneException";
        said = NULL;
        break;
    case SQLITE_FULL: cls = "SQLiteFullException"; break;
    case SQLITE_MISUSE: cls = "SQLiteMisuseException"; break;
    case SQLITE_PERM: cls = "SQLiteAccessPermException"; break;
    case SQLITE_BUSY: cls = "SQLiteDatabaseLockedException"; break;
    case SQLITE_LOCKED: cls = "SQLiteTableLockedException"; break;
    case SQLITE_READONLY: cls = "SQLiteReadOnlyDatabaseException"; break;
    case SQLITE_CANTOPEN: cls = "SQLiteCantOpenDatabaseException"; break;
    case SQLITE_TOOBIG: cls = "SQLiteBlobTooBigException"; break;
    case SQLITE_RANGE: cls = "SQLiteBindOrColumnIndexOutOfRangeException"; break;
    case SQLITE_NOMEM: cls = "SQLiteOutOfMemoryException"; break;
    case SQLITE_MISMATCH: cls = "SQLiteDatatypeMismatchException"; break;
    case SQLITE_INTERRUPT: cls = NULL; break;
    default: cls = "SQLiteException"; break;
    }
    {
        char full[100];
        snprintf(full, sizeof(full), cls ? "android/database/sqlite/%s" : "android/os/OperationCanceledException", cls ? cls : "");
        if (said) mg_dvm_throw(full, "%s (code %d%s%s)%s%s", said, code, name ? " " : "", name ? name : "", more ? ": " : "", more ? more : "");
        else mg_dvm_throw(full, "%s", more ? more : "");
    }
}

static void db_error(sqlite3 *db, const char *more) { error_thrown(sqlite3_extended_errcode(db), sqlite3_errmsg(db), more); }

/* ---- opening */

/* Whether the file is a database in the write-ahead log's format: bytes 18 and 19 of its header 2. */
static bool wal_format(const char *host)
{
    unsigned char head[20];
    int err = 0;
    bool wal;
    mg_file *f = mg_file_open(host, MG_O_READ, &err);
    if (!f) return false;
    wal = mg_file_pread(f, head, sizeof(head), 0, NULL) == (i64)sizeof(head) && head[18] == 2 && head[19] == 2;
    mg_file_close(f);
    return wal;
}

/*
 * A database that may have no write-ahead log here (mg_sqlite_wal_place: one that every app shares) and comes in its format
 * all the same, made one of the rollback journal's: SQLite cannot open it otherwise (SQLITE_CANTOPEN at the first
 * statement). In exclusive locking mode it keeps the log's index in its own memory; journal_mode=DELETE then writes whatever
 * the log holds into the database and the header's bytes as 1. Under the open lock, so that the app's threads opening the
 * same file at once convert it once.
 */
static void unwal(const char *host, const char *path)
{
    static mg_lock once = MG_LOCK_NAMED("SQLite's opening lock");
    sqlite3 *db = NULL;
    int rc;
    mg_lock_acquire(&once);
    if (wal_format(host)) {
        rc = sqlite3_open_v2(host, &db, SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX, NULL);
        if (rc == SQLITE_OK) {
            sqlite3_busy_timeout(db, 5000);
            rc = sqlite3_exec(db, "PRAGMA locking_mode=EXCLUSIVE; PRAGMA journal_mode=DELETE;", NULL, NULL, NULL);
        }
        mg_info("sqlite: %s is in the write-ahead log's format, which it cannot have where it is: %s", path,
                rc == SQLITE_OK ? "made a rollback journal's, its log written into it" : db ? sqlite3_errmsg(db) : sqlite3_errstr(rc));
        if (db) sqlite3_close(db);
    }
    mg_lock_release(&once);
}

/*
 * nativeOpen(path, flags, label, trace, profile, lookaside's size and count).
 *
 * A file in the write-ahead log's format opened only to be read, where it may have no log or where the app's own SQLite has
 * it open, is read as it is (mg_sqlite_read_wal): the log's index in the connection's own memory, the file left in its
 * format. Apple Music 4.0.0 moves its stores out of the databases its native SQLite keeps so (mpl_db/accounts.sqlitedb and
 * the like, opened OPEN_READONLY); each open failed at its first statement, "unable to open database file", the app took
 * that for a failed migration and kept its old stores for good, whose account has no status: it ended at its main screen on
 * AccountStatusNative.supportsITunesMatch() (0.1.0.826).
 */
N(sq_nativeOpen)
{
    const char *path = mg_dvm_string_utf8(c->args[0].l);
    const int asked = c->args[1].i, size = c->args[5].i, count = c->args[6].i;
    int flags = asked & CREATE_IF_NECESSARY ? SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE : asked & OPEN_READONLY ? SQLITE_OPEN_READONLY : SQLITE_OPEN_READWRITE, rc;
    char *host = NULL;
    sqlite3 *db = NULL;
    sq_conn *conn;
    bool read_wal = false;
    c->ret.j = 0;
    if (!mg_sqlite_start()) {
        error_thrown(SQLITE_CANTOPEN, "SQLite would not start", "Could not open database");
        return;
    }
    if (path && path[0] && strcmp(path, ":memory:")) host = mg_fs_host_path(path);
    if (host && !mg_sqlite_wal_place(host)) {
        if (flags & SQLITE_OPEN_READWRITE) unwal(host, path);
        else read_wal = wal_format(host);
    } else if (host && !(flags & SQLITE_OPEN_READWRITE)) {
        read_wal = mg_fs_host_file_open(host) && wal_format(host);
    }
    /* (No lock of its own to a connection: one thread at a time uses it.) */
    rc = sqlite3_open_v2(host ? host : path && path[0] ? path : ":memory:", &db, flags | SQLITE_OPEN_NOMUTEX, NULL);
    free(host);
    if (rc != SQLITE_OK) {
        if (db) sqlite3_close(db);
        error_thrown(rc, "unknown error", "Could not open database");
        return;
    }
    if (read_wal)
        mg_info("sqlite: %s is in the write-ahead log's format and opened only to be read: %s", path,
                mg_sqlite_read_wal(db) ? "read as it is, its log's index in the connection's own memory" : "it could not be made readable");
    if (size >= 0 && count >= 0 && sqlite3_db_config(db, SQLITE_DBCONFIG_LOOKASIDE, NULL, size, count) != SQLITE_OK) {
        db_error(db, "Cannot set lookaside");
        sqlite3_close(db);
        return;
    }
    if ((flags & SQLITE_OPEN_READWRITE) && sqlite3_db_readonly(db, NULL)) {
        db_error(db, "Could not open the database in read/write mode.");
        sqlite3_close(db);
        return;
    }
    sqlite3_busy_timeout(db, BUSY_MS);
    rc = mg_sqlite_text_android(db);
    if (rc != SQLITE_OK) {
        db_error(db, "Could not register Android SQL functions.");
        sqlite3_close(db);
        return;
    }
    conn = (sq_conn *)mg_alloc(sizeof(*conn));
    conn->db = db;
    c->ret.j = (i64)(mg_addr)conn;
}

N(sq_nativeClose)
{
    sq_conn *conn = CONN;
    if (!conn) return;
    if (sqlite3_close(conn->db) != SQLITE_OK) {
        /* (Something of it is not closed yet: the caller is told.) */
        db_error(conn->db, "Count not close db.");
        return;
    }
    free(conn);
}

N(sq_nativeRegisterLocalizedCollators)
{
    if (mg_sqlite_text_localized(CONN->db, mg_dvm_string_utf8(c->args[1].l)) != SQLITE_OK) db_error(CONN->db, NULL);
}

/* ---- functions of the app's in SQL: Java keeps them by number (SQLiteConnection.meglerFunction) */

static mg_jobj *value_string(sqlite3_value *v)
{
    const void *u = sqlite3_value_text16(v);
    return u ? mg_dvm_new_string_utf16((const u16 *)u, sqlite3_value_bytes16(v) / 2) : NULL;
}

static void fn_scalar(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    mg_jvalue a[2], r;
    i32 len = 0;
    const u16 *u;
    (void)n;
    memset(a, 0, sizeof(a));
    a[0].i = (i32)(mg_addr)sqlite3_user_data(ctx);
    a[1].l = value_string(v[0]);
    r.l = NULL;
    if (!mg_dvm_call_static("android/database/sqlite/SQLiteConnection", "meglerScalar", "(ILjava/lang/String;)Ljava/lang/String;", a, &r)) {
        mg_dvm_clear_pending();
        sqlite3_result_error(ctx, "Exception thrown by custom scalar function", -1);
        return;
    }
    u = r.l ? mg_dvm_string_utf16(r.l, &len) : NULL;
    if (u) sqlite3_result_text16(ctx, u, len * 2, SQLITE_TRANSIENT);
    else sqlite3_result_null(ctx);
}

/* What an aggregate has so far. */
typedef struct sq_agg {
    u16 *text;
    i32 len;
    bool begun;
} sq_agg;

static void agg_keep(sq_agg *g, const u16 *u, i32 len)
{
    free(g->text);
    g->text = NULL;
    g->len = len;
    if (!u) return;
    g->text = (u16 *)mg_alloc((size_t)len * 2 + 2);
    memcpy(g->text, u, (size_t)len * 2);
}

static void fn_step(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    sq_agg *g = (sq_agg *)sqlite3_aggregate_context(ctx, sizeof(*g));
    mg_jvalue a[3], r;
    i32 len = 0;
    const u16 *u;
    (void)n;
    if (!g) return;
    if (!g->begun || !g->text) {
        g->begun = true;
        u = (const u16 *)sqlite3_value_text16(v[0]);
        agg_keep(g, u, sqlite3_value_bytes16(v[0]) / 2);
        return;
    }
    memset(a, 0, sizeof(a));
    a[0].i = (i32)(mg_addr)sqlite3_user_data(ctx);
    a[1].l = mg_dvm_new_string_utf16(g->text, g->len);
    a[2].l = value_string(v[0]);
    r.l = NULL;
    if (!mg_dvm_call_static("android/database/sqlite/SQLiteConnection", "meglerAggregate", "(ILjava/lang/String;Ljava/lang/String;)Ljava/lang/String;", a, &r)) {
        mg_dvm_clear_pending();
        sqlite3_result_error(ctx, "Exception thrown by custom aggregate function", -1);
        return;
    }
    u = r.l ? mg_dvm_string_utf16(r.l, &len) : NULL;
    agg_keep(g, u, len);
}

static void fn_final(sqlite3_context *ctx)
{
    sq_agg *g = (sq_agg *)sqlite3_aggregate_context(ctx, 0);
    if (!g) return;
    if (g->text) sqlite3_result_text16(ctx, g->text, g->len * 2, SQLITE_TRANSIENT);
    else sqlite3_result_null(ctx);
    free(g->text);
    g->text = NULL;
}

static void fn_gone(void *user)
{
    mg_jvalue a, r;
    a.j = 0;
    a.i = (i32)(mg_addr)user;
    if (!mg_dvm_call_static("android/database/sqlite/SQLiteConnection", "meglerFunctionGone", "(I)V", &a, &r)) mg_dvm_clear_pending();
}

/* nativeRegisterFunction(connection, name, number, aggregate) */
N(sq_nativeRegisterFunction)
{
    const char *name = mg_dvm_string_utf8(c->args[1].l);
    void *user = (void *)(mg_addr)(u32)c->args[2].i;
    const bool agg = c->args[3].z != 0;
    if (sqlite3_create_function_v2(CONN->db, name ? name : "", 1, SQLITE_UTF16, user, agg ? NULL : fn_scalar, agg ? fn_step : NULL, agg ? fn_final : NULL, fn_gone) != SQLITE_OK)
        db_error(CONN->db, NULL);
}

/* ---- statements */

N(sq_nativePrepareStatement)
{
    i32 len = 0;
    const u16 *sql = mg_dvm_string_utf16(c->args[1].l, &len);
    sqlite3_stmt *st = NULL;
    c->ret.j = 0;
    if (sqlite3_prepare16_v2(CONN->db, sql, len * 2, &st, NULL) != SQLITE_OK) {
        const char *text = mg_dvm_string_utf8(c->args[1].l);
        char *more = mg_sprintf(", while compiling: %s", text ? text : "");
        db_error(CONN->db, more);
        free(more);
        return;
    }
    c->ret.j = (i64)(mg_addr)st;
}

N(sq_nativeFinalizeStatement) { sqlite3_finalize(STMT); }
N(sq_nativeGetParameterCount) { c->ret.i = sqlite3_bind_parameter_count(STMT); }
N(sq_nativeIsReadOnly) { c->ret.z = sqlite3_stmt_readonly(STMT) != 0; }
N(sq_nativeGetColumnCount) { c->ret.i = sqlite3_column_count(STMT); }

N(sq_nativeGetColumnName)
{
    const u16 *name = (const u16 *)sqlite3_column_name16(STMT, c->args[2].i);
    i32 n = 0;
    c->ret.l = NULL;
    if (!name) return;
    while (name[n]) n++;
    c->ret.l = mg_dvm_new_string_utf16(name, n);
}

N(sq_nativeBindNull) { if (sqlite3_bind_null(STMT, c->args[2].i) != SQLITE_OK) db_error(CONN->db, NULL); }
N(sq_nativeBindLong) { if (sqlite3_bind_int64(STMT, c->args[2].i, c->args[3].j) != SQLITE_OK) db_error(CONN->db, NULL); }
N(sq_nativeBindDouble) { if (sqlite3_bind_double(STMT, c->args[2].i, c->args[3].d) != SQLITE_OK) db_error(CONN->db, NULL); }

N(sq_nativeBindString)
{
    i32 n = 0;
    const u16 *s = mg_dvm_string_utf16(c->args[3].l, &n);
    if (sqlite3_bind_text16(STMT, c->args[2].i, s, n * 2, SQLITE_TRANSIENT) != SQLITE_OK) db_error(CONN->db, NULL);
}

N(sq_nativeBindBlob)
{
    const mg_jobj *b = c->args[3].l;
    /* (An empty array is an empty blob, not NULL: SQLite makes a NULL of a null pointer, so it is given a pointer.) */
    if (sqlite3_bind_blob(STMT, c->args[2].i, b && b->u.arr.len ? b->u.arr.data : (const void *)"", b ? (int)b->u.arr.len : 0, SQLITE_TRANSIENT) != SQLITE_OK) db_error(CONN->db, NULL);
}

N(sq_nativeResetStatementAndClearBindings)
{
    int rc = sqlite3_reset(STMT);
    if (rc == SQLITE_OK) rc = sqlite3_clear_bindings(STMT);
    if (rc != SQLITE_OK) db_error(CONN->db, NULL);
}

static int run_no_rows(mg_jcall *c, bool pragma)
{
    int rc = sqlite3_step(STMT);
    while (pragma && rc == SQLITE_ROW) rc = sqlite3_step(STMT);
    if (rc == SQLITE_ROW) error_thrown(SQLITE_OK, "unknown error", "Queries can be performed using SQLiteDatabase query or rawQuery methods only.");
    else if (rc != SQLITE_DONE) db_error(CONN->db, NULL);
    return rc;
}

static bool run_one_row(mg_jcall *c)
{
    const int rc = sqlite3_step(STMT);
    if (rc == SQLITE_ROW) return sqlite3_column_count(STMT) >= 1;
    db_error(CONN->db, NULL);
    return false;
}

N(sq_nativeExecute) { run_no_rows(c, c->args[2].z != 0); }
N(sq_nativeExecuteForChangedRowCount) { c->ret.i = run_no_rows(c, false) == SQLITE_DONE ? sqlite3_changes(CONN->db) : -1; }
N(sq_nativeExecuteForLastInsertedRowId) { c->ret.j = run_no_rows(c, false) == SQLITE_DONE && sqlite3_changes(CONN->db) > 0 ? sqlite3_last_insert_rowid(CONN->db) : -1; }
N(sq_nativeExecuteForLong) { c->ret.j = run_one_row(c) ? sqlite3_column_int64(STMT, 0) : -1; }

N(sq_nativeExecuteForString)
{
    const void *u;
    c->ret.l = NULL;
    if (!run_one_row(c) || !(u = sqlite3_column_text16(STMT, 0))) return;
    c->ret.l = mg_dvm_new_string_utf16((const u16 *)u, sqlite3_column_bytes16(STMT, 0) / 2);
}

/* The first column of the first row in shared memory, read only: its descriptor, or -1 for a NULL. */
N(sq_nativeExecuteForBlobFileDescriptor)
{
    const void *p;
    int n, fd;
    c->ret.i = -1;
    if (!run_one_row(c)) return;
    p = sqlite3_column_blob(STMT, 0);
    n = sqlite3_column_bytes(STMT, 0);
    if (!p && sqlite3_column_type(STMT, 0) == SQLITE_NULL) return;
    fd = mg_fd_shm_create("SQLite blob", (u64)n);
    if (fd < 0 || (n && mg_fd_write(fd, p, (u32)n) != n)) {
        if (fd >= 0) mg_fd_close(fd);
        mg_dvm_throw("java/io/IOException", "no shared memory for %d bytes", n);
        return;
    }
    mg_fd_seek(fd, 0, 0);
    mg_fd_shm_set_prot(fd, 1);
    c->ret.i = fd;
}

/* The row a statement stands at into the window: 1, or 0 where it does not fit. */
static bool row_into(cw *w, sqlite3_stmt *st, int cols)
{
    cw_slot *s;
    int i;
    if (!cw_add_row(w)) return false;
    for (i = 0; i < cols; i++) {
        s = cw_cell(w, w->rows - 1, i);
        switch (sqlite3_column_type(st, i)) {
        case SQLITE_INTEGER:
            s->type = CW_INTEGER;
            s->v.l = sqlite3_column_int64(st, i);
            break;
        case SQLITE_FLOAT:
            s->type = CW_FLOAT;
            s->v.d = sqlite3_column_double(st, i);
            break;
        case SQLITE_TEXT: {
            const void *p = sqlite3_column_text(st, i);
            if (!cw_put_bytes(w, s, CW_STRING, p ? p : "", p ? (size_t)sqlite3_column_bytes(st, i) + 1 : 1)) goto full;
            break;
        }
        case SQLITE_BLOB: {
            const void *p = sqlite3_column_blob(st, i);
            if (!cw_put_bytes(w, s, CW_BLOB, p, (size_t)sqlite3_column_bytes(st, i))) goto full;
            break;
        }
        default: break;
        }
    }
    return true;
full:
    w->rows--;
    return false;
}

/*
 * The rows from `start` on into the window, as many as fit, `required` among them; all of them counted where that is asked.
 * The answer: the first row in the window in the upper half, how many there were in the lower.
 */
N(sq_nativeExecuteForCursorWindow)
{
    sqlite3 *db = CONN->db;
    sqlite3_stmt *st = STMT;
    cw *w = WINDOW(2);
    int start = c->args[3].i, total = 0, added = 0, tries = 0, rc;
    const int required = c->args[4].i, cols = sqlite3_column_count(st);
    const bool all = c->args[5].z != 0;
    bool full = false, wrong = false;
    c->ret.j = 0;
    cw_clear(w);
    if (!cw_columns(w, cols)) {
        char more[100];
        snprintf(more, sizeof(more), "Failed to set the cursor window column count to %d, status=%d", cols, -38);
        db_error(db, more);
        return;
    }
    while (!wrong && (!full || all)) {
        rc = sqlite3_step(st);
        if (rc == SQLITE_ROW) {
            bool in;
            tries = 0;
            total++;
            if (start >= total || full) continue;
            in = row_into(w, st, cols);
            if (!in && added && start + added <= required) {
                /* (Full before the row that is wanted: from here again.) */
                cw_clear(w);
                cw_columns(w, cols);
                start += added;
                added = 0;
                in = row_into(w, st, cols);
            }
            if (in) added++;
            else full = true;
        } else if (rc == SQLITE_DONE) {
            break;
        } else if ((rc == SQLITE_LOCKED || rc == SQLITE_BUSY) && tries <= 50) {
            mg_sleep_ns(1000000ull);
            tries++;
        } else {
            db_error(db, rc == SQLITE_LOCKED || rc == SQLITE_BUSY ? "retrycount exceeded" : NULL);
            wrong = true;
        }
    }
    sqlite3_reset(st);
    if (wrong) return;
    if (total > 0 && added == 0 && start < total) {
        char more[100];
        snprintf(more, sizeof(more), "Row too big to fit into CursorWindow requiredPos=%d, totalRows=%d", required, total);
        error_thrown(SQLITE_TOOBIG, NULL, more);
        return;
    }
    c->ret.j = (i64)start << 32 | (u32)total;
}

N(sq_nativeGetDbLookaside)
{
    int now = -1, most = 0;
    sqlite3_db_status(CONN->db, SQLITE_DBSTATUS_LOOKASIDE_USED, &now, &most, 0);
    c->ret.i = now;
}

static int cancel_look(void *user) { return ((const sq_conn *)user)->canceled; }

N(sq_nativeCancel) { CONN->canceled = 1; }

N(sq_nativeResetCancel)
{
    CONN->canceled = 0;
    if (c->args[1].z) sqlite3_progress_handler(CONN->db, 4, cancel_look, CONN);
    else sqlite3_progress_handler(CONN->db, 0, NULL, NULL);
}

N(sq_nativeLastInsertRowId) { c->ret.j = sqlite3_last_insert_rowid(CONN->db); }
N(sq_nativeChanges) { c->ret.j = sqlite3_changes64(CONN->db); }
N(sq_nativeTotalChanges) { c->ret.j = sqlite3_total_changes64(CONN->db); }

/* Whether a database of this path of the app's may have a write-ahead log. */
N(sq_nativeMayHaveWal)
{
    char *host = c->args[0].l ? mg_fs_host_path(mg_dvm_string_utf8(c->args[0].l)) : NULL;
    c->ret.z = host && mg_sqlite_wal_place(host);
    free(host);
}

N(sq_nativeReleaseMemory) { c->ret.i = mg_sqlite_start() ? sqlite3_release_memory(8 << 20) : 0; }
N(sq_nativeJournalsStay) { c->ret.i = mg_sqlite_journals_stay(); }

/* megler.Gsf.databaseAsked(path): a connection of nobody else's, with its one question ready; and databaseVersion, the question. */
N(gsf_asked)
{
    char *host = mg_sqlite_start() && c->args[0].l ? mg_fs_host_path(mg_dvm_string_utf8(c->args[0].l)) : NULL;
    sqlite3 *db = NULL;
    sqlite3_stmt *st = NULL;
    if (host && !mg_sqlite_wal_place(host)) unwal(host, mg_dvm_string_utf8(c->args[0].l));
    if (host && sqlite3_open_v2(host, &db, SQLITE_OPEN_READWRITE, NULL) == SQLITE_OK) {
        sqlite3_busy_timeout(db, 0);
        if (sqlite3_prepare_v2(db, "PRAGMA data_version", -1, &st, NULL) != SQLITE_OK) st = NULL;
    }
    if (!st && db) sqlite3_close(db);
    free(host);
    c->ret.j = (i64)(mg_addr)st;
}

N(gsf_version)
{
    sqlite3_stmt *st = (sqlite3_stmt *)(mg_addr)c->args[0].j;
    c->ret.j = sqlite3_step(st) == SQLITE_ROW ? sqlite3_column_int64(st, 0) : -1;
    sqlite3_reset(st);
}

/* Whether `sql` has a row, by a connection that waits for nobody: 1, 0; -1 where it cannot be said (no such table, or somebody writes). */
static int has_row(sqlite3 *db, const char *sql)
{
    sqlite3_stmt *st = NULL;
    int rc = sqlite3_prepare_v2(db, sql, -1, &st, NULL);
    if (rc == SQLITE_OK) rc = sqlite3_step(st);
    sqlite3_finalize(st);
    return rc == SQLITE_ROW ? 1 : rc == SQLITE_DONE ? 0 : -1;
}

/*
 * megler.Gsf.databaseRead(asked): the names and the values of Google's settings over that same connection, all of them as one text: each name and each value with a 0 after it, in the names' order (by
 * their UTF-16 units, as Java's String compares). Null where Google Services Framework's own provider has to look: it has not been there yet (it writes the values' "digest"), there are
 * settings put over the server's (the table `overrides`), somebody writes just now, or it holds what such a text cannot.
 */
N(gsf_read)
{
    sqlite3 *db = c->args[0].j ? sqlite3_db_handle((sqlite3_stmt *)(mg_addr)c->args[0].j) : NULL;
    sqlite3_stmt *st = NULL;
    u16 *text = NULL;
    size_t n = 0, room = 0, before = 0, at, j;
    int rc = SQLITE_ERROR, i;
    bool good = true;
    c->ret.l = NULL;
    if (!db || has_row(db, "SELECT 1 FROM main WHERE name = 'digest'") != 1) return;
    if (has_row(db, "SELECT 1 FROM sqlite_master WHERE name = 'overrides'") != 0 && has_row(db, "SELECT 1 FROM overrides LIMIT 1") != 0) return;
    /* (+name: sorted once read, where the table's index of the names would have each row looked for by itself.) */
    if (sqlite3_prepare_v2(db, "SELECT name, value FROM main ORDER BY +name", -1, &st, NULL) != SQLITE_OK) return;
    while (good && (rc = sqlite3_step(st)) == SQLITE_ROW) {
        at = n;
        for (i = 0; i < 2 && good; i++) {
            const u16 *u = sqlite3_column_type(st, i) == SQLITE_TEXT ? (const u16 *)sqlite3_column_text16(st, i) : NULL;
            const size_t k = u ? (size_t)sqlite3_column_bytes16(st, i) / 2 : 0;
            for (j = 0; j < k && u[j]; j++) { }
            good = u && j == k;
            if (good && n + k + 1 > room) {
                u16 *more = (u16 *)realloc(text, (room = (n + k + 1) * 2 + 4096) * sizeof(u16));
                good = more != NULL;
                if (more) text = more;
            }
            if (!good) break;
            memcpy(text + n, u, k * sizeof(u16));
            text[n + k] = 0;
            n += k + 1;
        }
        /* (SQLite's order is that of the UTF-8 bytes: another where there are characters past U+FFFF.) */
        if (good && at) {
            for (j = 0; text[before + j] == text[at + j] && text[at + j]; j++) { }
            good = text[before + j] < text[at + j];
        }
        before = at;
    }
    sqlite3_finalize(st);
    if (good && rc == SQLITE_DONE && n < 1u << 26) {
        mg_jobj *a = mg_dvm_new_array("[C", (i32)n);
        if (a) memcpy(a->u.arr.data, text, n * sizeof(u16));
        c->ret.l = a;
    }
    free(text);
}

#define CONNECTION "android/database/sqlite/SQLiteConnection"

static const mg_jhle k_sqlite[] = {
    { CONNECTION, "nativeOpen", "(Ljava/lang/String;ILjava/lang/String;ZZII)J", sq_nativeOpen },
    { CONNECTION, "nativeClose", "(J)V", sq_nativeClose },
    { CONNECTION, "nativeRegisterFunction", "(JLjava/lang/String;IZ)V", sq_nativeRegisterFunction },
    { CONNECTION, "nativeRegisterLocalizedCollators", "(JLjava/lang/String;)V", sq_nativeRegisterLocalizedCollators },
    { CONNECTION, "nativePrepareStatement", "(JLjava/lang/String;)J", sq_nativePrepareStatement },
    { CONNECTION, "nativeFinalizeStatement", "(JJ)V", sq_nativeFinalizeStatement },
    { CONNECTION, "nativeGetParameterCount", "(JJ)I", sq_nativeGetParameterCount },
    { CONNECTION, "nativeIsReadOnly", "(JJ)Z", sq_nativeIsReadOnly },
    { CONNECTION, "nativeGetColumnCount", "(JJ)I", sq_nativeGetColumnCount },
    { CONNECTION, "nativeGetColumnName", "(JJI)Ljava/lang/String;", sq_nativeGetColumnName },
    { CONNECTION, "nativeBindNull", "(JJI)V", sq_nativeBindNull },
    { CONNECTION, "nativeBindLong", "(JJIJ)V", sq_nativeBindLong },
    { CONNECTION, "nativeBindDouble", "(JJID)V", sq_nativeBindDouble },
    { CONNECTION, "nativeBindString", "(JJILjava/lang/String;)V", sq_nativeBindString },
    { CONNECTION, "nativeBindBlob", "(JJI[B)V", sq_nativeBindBlob },
    { CONNECTION, "nativeResetStatementAndClearBindings", "(JJ)V", sq_nativeResetStatementAndClearBindings },
    { CONNECTION, "nativeExecute", "(JJZ)V", sq_nativeExecute },
    { CONNECTION, "nativeExecuteForLong", "(JJ)J", sq_nativeExecuteForLong },
    { CONNECTION, "nativeExecuteForString", "(JJ)Ljava/lang/String;", sq_nativeExecuteForString },
    { CONNECTION, "nativeExecuteForBlobFileDescriptor", "(JJ)I", sq_nativeExecuteForBlobFileDescriptor },
    { CONNECTION, "nativeExecuteForChangedRowCount", "(JJ)I", sq_nativeExecuteForChangedRowCount },
    { CONNECTION, "nativeExecuteForLastInsertedRowId", "(JJ)J", sq_nativeExecuteForLastInsertedRowId },
    { CONNECTION, "nativeExecuteForCursorWindow", "(JJJIIZ)J", sq_nativeExecuteForCursorWindow },
    { CONNECTION, "nativeGetDbLookaside", "(J)I", sq_nativeGetDbLookaside },
    { CONNECTION, "nativeCancel", "(J)V", sq_nativeCancel },
    { CONNECTION, "nativeResetCancel", "(JZ)V", sq_nativeResetCancel },
    { CONNECTION, "nativeLastInsertRowId", "(J)J", sq_nativeLastInsertRowId },
    { CONNECTION, "nativeChanges", "(J)J", sq_nativeChanges },
    { CONNECTION, "nativeTotalChanges", "(J)J", sq_nativeTotalChanges },
    { CONNECTION, "nativeMayHaveWal", "(Ljava/lang/String;)Z", sq_nativeMayHaveWal },
    { "android/database/sqlite/SQLiteGlobal", "nativeReleaseMemory", "()I", sq_nativeReleaseMemory },
    { "android/database/sqlite/SQLiteGlobal", "nativeJournalsStay", "()Z", sq_nativeJournalsStay },
    { "megler/Gsf", "databaseAsked", "(Ljava/lang/String;)J", gsf_asked },
    { "megler/Gsf", "databaseVersion", "(J)J", gsf_version },
    { "megler/Gsf", "databaseRead", "(J)[C", gsf_read },
    { NULL, NULL, NULL, NULL },
};

#else

#define NO_SQLITE "this build of the layer has no SQLite in it (it is compiled in when build/sqlite/sqlite3.c is there: tools/sqlite-fetch.sh)"

/* nativeOpen: no database; and the reason once, where a person reads it. */
N(sq_nativeOpen)
{
    mg_note_once("java: the app asked for a database (%s), and " NO_SQLITE ". Every database is one that cannot be opened.", mg_dvm_string_utf8(c->args[0].l) ? mg_dvm_string_utf8(c->args[0].l) : "?");
    mg_dvm_throw("android/database/sqlite/SQLiteCantOpenDatabaseException", "unknown error (code 14 SQLITE_CANTOPEN): " NO_SQLITE);
    c->ret.j = 0;
}
N(sq_nothing) { c->ret.j = 0; }

static const mg_jhle k_sqlite[] = {
    { "android/database/sqlite/SQLiteConnection", "nativeOpen", NULL, sq_nativeOpen },
    { "android/database/sqlite/SQLiteConnection", NULL, NULL, sq_nothing },
    { "android/database/sqlite/SQLiteGlobal", NULL, NULL, sq_nothing },
    { "megler/Gsf", NULL, NULL, sq_nothing },
    { NULL, NULL, NULL, NULL },
};

#endif

const mg_jhle *mg_java_sqlite_natives(void) { return k_sqlite; }

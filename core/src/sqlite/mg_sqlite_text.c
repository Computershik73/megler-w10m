/*
 * Text in SQL as on Android.
 *
 * Android's SQLite is built with ICU: LIKE has no regard to the case of any script's letters, lower() and upper() know them all, REGEXP is there,
 * full-text search has the tokenizer "icu", and the collations its database classes register -- LOCALIZED and PHONEBOOK by the phone's language, without
 * regard to case and accents, and UNICODE -- put words in their language's order. SQLite's own know the 26 letters of ASCII: a chat's search for a Russian
 * word found it only as it was typed, names were sorted by their capitals first, and a table made with "tokenize=icu" could not be made.
 *
 * It is the same ICU here: the one the Java library brought with it (/system/lib/libicuuc.so and libicui18n.so, with its data), found by its functions'
 * names once it is loaded. Where there is none (a program without Java; the core's own tests) the letters of Latin-1, Greek and Cyrillic are known, and
 * the collations compare as SQLite's NOCASE and BINARY do.
 *
 * The functions do what SQLite's ext/icu/icu.c and ext/fts3/fts3_icu.c do, and Android's external/sqlite/android/sqlite3_android.cpp; written anew, as
 * those are compiled against ICU's headers.
 */
#include "mg_sqlite.h"

#if defined(MG_HAVE_SQLITE) && MG_HAVE_SQLITE

#include "../host/mg_host.h"
#include "../ld/mg_ld.h"
#include "../bionic/mg_bionic.h"

#include "sqlite3.h"

#include <stdio.h>
#include <string.h>

/* ---- ICU, where it is */

static struct {
    mg_addr fold, lower, upper, error, space, to_utf8;
    mg_addr re_open, re_close, re_text, re_matches;
    mg_addr col_open, col_close, col_set, col_compare;
    mg_addr brk_open, brk_close, brk_first, brk_current, brk_next;
} I;
static volatile i32 g_icu;

static bool icu_there(void)
{
    static const struct { const char *name; mg_addr *to; } k[] = {
        { "u_foldCase_60", &I.fold }, { "u_strToLower_60", &I.lower }, { "u_strToUpper_60", &I.upper }, { "u_errorName_60", &I.error },
        { "u_isspace_60", &I.space }, { "u_strToUTF8_60", &I.to_utf8 },
        { "uregex_open_60", &I.re_open }, { "uregex_close_60", &I.re_close }, { "uregex_setText_60", &I.re_text }, { "uregex_matches_60", &I.re_matches },
        { "ucol_open_60", &I.col_open }, { "ucol_close_60", &I.col_close }, { "ucol_setAttribute_60", &I.col_set }, { "ucol_strcollUTF8_60", &I.col_compare },
        { "ubrk_open_60", &I.brk_open }, { "ubrk_close_60", &I.brk_close }, { "ubrk_first_60", &I.brk_first }, { "ubrk_current_60", &I.brk_current },
        { "ubrk_next_60", &I.brk_next },
    };
    int i;
    if (mg_atomic_add(&g_icu, 0)) return true;
    if (!mg_ld_find_runtime_lib("libicui18n.so")) return false;
    for (i = 0; i < (int)MG_COUNT(k); i++) {
        /* (The same address whoever finds it: two threads here at once do no harm.) */
        void *at = mg_ld_sym_among(true, k[i].name, NULL);
        if (!at) return false;
        *k[i].to = (mg_addr)at;
    }
    mg_atomic_xchg(&g_icu, 1);
    return true;
}

static void icu_error(sqlite3_context *ctx, const char *function, i32 status)
{
    char text[128];
    snprintf(text, sizeof(text), "ICU error: %s(): %s", function, MG_GFN(const char *(*)(i32), I.error)(status));
    sqlite3_result_error(ctx, text, -1);
}

/* ---- letters */

/* A character without its case, for a comparison (ICU's u_foldCase). */
static u32 fold(u32 c)
{
    if (c < 0x80) return c - 'A' < 26u ? c + 32 : c;
    if (c >= 0x400 && c < 0x460) return c < 0x410 ? c + 80 : c < 0x430 ? c + 32 : c;
    if (c >= 0xC0 && c <= 0xDE && c != 0xD7) return c + 32;
    if (I.fold || icu_there()) return (u32)MG_GFN(i32 (*)(i32, u32), I.fold)((i32)c, 0);
    return c >= 0x391 && c <= 0x3A9 && c != 0x3A2 ? c + 32 : c;
}

/* The next character of UTF-8 as SQLite reads it, 0 at the end. */
static u32 next(const u8 **at)
{
    const u8 *s = *at;
    u32 c = *s;
    if (!c) return 0;
    s++;
    if (c >= 0xC0) {
        c = c < 0xE0 ? c & 0x1F : c < 0xF0 ? c & 0x0F : c < 0xF8 ? c & 0x07 : 0;
        while ((*s & 0xC0) == 0x80) c = c << 6 | (*s++ & 0x3Fu);
        if (c < 0x80 || (c & 0xFFFFF800u) == 0xD800 || (c & 0xFFFFFFFEu) == 0xFFFE) c = 0xFFFD;
    }
    *at = s;
    return c;
}

/* ---- LIKE */

#define MOST_LIKE 50000        /* bytes of a pattern (SQLITE_MAX_LIKE_PATTERN_LENGTH) */

/*
 * Whether the text is the pattern's: % for any characters, _ for one, `esc` before either (or itself) for the character as it is. A pattern is matched
 * piece by piece: once one has fitted after a %, no earlier place of the % before it can make the rest fit any better, so that only the last is moved on.
 */
static bool like(const u8 *p, const u8 *s, u32 esc)
{
    const u8 *star = NULL, *from = NULL;
    for (;;) {
        u32 c = next(&p);
        if (esc && c == esc) {
            c = next(&p);
        } else if (c == '%') {
            if (!*p) return true;
            star = p;
            from = s;
            continue;
        } else if (c == '_') {
            if (!next(&s)) return false;
            continue;
        }
        if (c) {
            const u32 d = next(&s);
            if (!d) return false;
            if (c == d || fold(c) == fold(d)) continue;
        } else if (!*s) {
            return true;
        }
        if (!star || !next(&from)) return false;
        s = from;
        p = star;
    }
}

static void sql_like(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    const u8 *p = sqlite3_value_text(v[0]), *s = sqlite3_value_text(v[1]);
    u32 esc = 0;
    if (sqlite3_value_bytes(v[0]) > MOST_LIKE) {
        sqlite3_result_error(ctx, "LIKE or GLOB pattern too complex", -1);
        return;
    }
    if (n == 3) {
        const u8 *e = sqlite3_value_text(v[2]);
        if (!e) return;
        esc = next(&e);
        if (!esc || *e) {
            sqlite3_result_error(ctx, "ESCAPE expression must be a single character", -1);
            return;
        }
    }
    if (p && s) sqlite3_result_int(ctx, like(p, s, esc));
}

/* ---- lower() and upper() */

/* Turkish, Azeri and Lithuanian have rules of their own for i and I (`locale` NULL: the phone's language, as ICU takes it). */
static bool own_i(const char *locale)
{
    if (!locale) locale = mg_locale_tag();
    return !strncmp(locale, "tr", 2) || !strncmp(locale, "az", 2) || !strncmp(locale, "lt", 2);
}

static void sql_case(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    const bool upper = sqlite3_user_data(ctx) != NULL;
    const char *locale = n == 2 ? (const char *)sqlite3_value_text(v[1]) : NULL;
    const u8 *s = sqlite3_value_text(v[0]);
    const int bytes = sqlite3_value_bytes(v[0]);
    const u16 *in;
    int i, len, room;
    u16 *out = NULL;
    if (!s) return;
    for (i = 0; i < bytes && s[i] < 0x80; i++) { }
    if (i == bytes && !own_i(locale)) {
        char *t = (char *)sqlite3_malloc(bytes + 1);
        if (!t) {
            sqlite3_result_error_nomem(ctx);
            return;
        }
        for (i = 0; i < bytes; i++) t[i] = (char)(upper ? s[i] - 'a' < 26u ? s[i] - 32 : s[i] : s[i] - 'A' < 26u ? s[i] + 32 : s[i]);
        sqlite3_result_text(ctx, t, bytes, sqlite3_free);
        return;
    }
    in = (const u16 *)sqlite3_value_text16(v[0]);
    len = sqlite3_value_bytes16(v[0]) / 2;
    if (!in) return;
    /* (A letter may become three: twice is asked at the most, for as many as it says.) */
    for (room = len + 8;;) {
        i32 status = 0, need;
        u16 *more = (u16 *)sqlite3_realloc(out, room * 2);
        if (!more) {
            sqlite3_free(out);
            sqlite3_result_error_nomem(ctx);
            return;
        }
        out = more;
        if (icu_there()) {
            need = MG_GFN(i32 (*)(u16 *, i32, const u16 *, i32, const char *, i32 *), upper ? I.upper : I.lower)(out, room, in, len, locale, &status);
        } else {
            for (need = 0; need < len; need++) {
                const u32 c = in[need];
                out[need] = (u16)(!upper ? fold(c) : c - 'a' < 26u || (c >= 0xE0 && c <= 0xFE && c != 0xF7) || (c >= 0x3B1 && c <= 0x3C9 && c != 0x3C2) || (c >= 0x430 && c < 0x450) ? c - 32
                                  : c >= 0x450 && c < 0x460 ? c - 80 : c);
            }
        }
        if (status == 15 && need > room) {     /* U_BUFFER_OVERFLOW_ERROR */
            room = need;
            continue;
        }
        if (status > 0) {
            sqlite3_free(out);
            icu_error(ctx, upper ? "u_strToUpper" : "u_strToLower", status);
            return;
        }
        sqlite3_result_text16(ctx, out, need * 2, sqlite3_free);
        return;
    }
}

/* ---- REGEXP */

static void regexp_gone(void *re) { MG_GFN(void (*)(void *), I.re_close)(re); }

/* regexp(pattern, text), which "text REGEXP pattern" is: whether the whole text is the pattern's. */
static void sql_regexp(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    static const u16 none[1];
    const u16 *s = (const u16 *)sqlite3_value_text16(v[1]);
    void *re;
    i32 status = 0;
    int is;
    (void)n;
    if (!s) return;
    if (!icu_there()) {
        sqlite3_result_error(ctx, "no such function: REGEXP", -1);
        return;
    }
    re = sqlite3_get_auxdata(ctx, 0);
    if (!re) {
        const u16 *p = (const u16 *)sqlite3_value_text16(v[0]);
        if (!p) return;
        re = MG_GFN(void *(*)(const u16 *, i32, u32, void *, i32 *), I.re_open)(p, -1, 0, NULL, &status);
        if (status > 0 || !re) {
            icu_error(ctx, "uregex_open", status);
            return;
        }
        sqlite3_set_auxdata(ctx, 0, re, regexp_gone);
        re = sqlite3_get_auxdata(ctx, 0);
        if (!re) {
            sqlite3_result_error_nomem(ctx);
            return;
        }
    }
    MG_GFN(void (*)(void *, const u16 *, i32, i32 *), I.re_text)(re, s, -1, &status);
    is = status > 0 ? 0 : MG_GFN(i8 (*)(void *, i32, i32 *), I.re_matches)(re, 0, &status);
    if (status > 0) {
        icu_error(ctx, "uregex_matches", status);
        return;
    }
    status = 0;
    MG_GFN(void (*)(void *, const u16 *, i32, i32 *), I.re_text)(re, none, 0, &status);
    sqlite3_result_int(ctx, is != 0);
}

/* ---- the collations */

enum { BY_ITS_OWN = -1, PRIMARY = 0, SECONDARY = 1, TERTIARY = 2, QUATERNARY = 3, IDENTICAL = 15 };   /* ICU's strengths */

static int compare_icu(void *collator, int na, const void *a, int nb, const void *b)
{
    i32 status = 0;
    return MG_GFN(i32 (*)(const void *, const char *, i32, const char *, i32, i32 *), I.col_compare)(collator, (const char *)a, na, (const char *)b, nb, &status);
}

static int compare_nocase(void *user, int na, const void *a, int nb, const void *b)
{
    const int n = na < nb ? na : nb, r = sqlite3_strnicmp((const char *)a, (const char *)b, n);
    (void)user;
    return r ? r : na - nb;
}

static int compare_binary(void *user, int na, const void *a, int nb, const void *b)
{
    const int n = na < nb ? na : nb, r = memcmp(a, b, (size_t)n);
    (void)user;
    return r ? r : na - nb;
}

static void *collator_new(const char *locale, int strength)
{
    i32 status = 0;
    void *made = MG_GFN(void *(*)(const char *, i32 *), I.col_open)(locale, &status);
    if (status > 0 || !made) return NULL;
    if (strength != BY_ITS_OWN) MG_GFN(void (*)(void *, i32, i32, i32 *), I.col_set)(made, 5 /* UCOL_STRENGTH */, strength, &status);
    return made;
}

/* A language's collator, one for all connections (comparing changes nothing in it), kept for good. NULL: there is none, SQLite's own comparison then. */
static void *collator_of(const char *locale, int strength)
{
    static mg_lock lock;
    static struct { char locale[40]; int strength; void *made; } kept[8];
    static int nkept;
    void *made = NULL;
    int i;
    if (!icu_there()) return NULL;
    mg_lock_acquire(&lock);
    for (i = 0; i < nkept && !made; i++)
        if (kept[i].strength == strength && !strcmp(kept[i].locale, locale ? locale : "")) made = kept[i].made;
    if (!made && (made = collator_new(locale, strength)) != NULL && nkept < (int)MG_COUNT(kept)) {
        snprintf(kept[nkept].locale, sizeof(kept[nkept].locale), "%s", locale ? locale : "");
        kept[nkept].strength = strength;
        kept[nkept++].made = made;
    }
    mg_lock_release(&lock);
    return made;
}

/*
 * A collator is made at the first comparison by it, not as a database is opened. The first of a process is ICU's data of every language, brought in from the disk and looked through: with qemu 20 to
 * 30 ms of a processor, more than all the rest of the opening of a process's first database, which a thread waits for in nearly every app that starts. And of all the databases apps open hardly one
 * compares by LOCALIZED or UNICODE. One of these for each language and strength, for good, as the collators are. (Whether there is ICU at all is seen as the database is opened.)
 */
typedef struct later_collator { char locale[40]; int strength; void *made; volatile i32 looked; } later_collator;

static int compare_later(void *user, int na, const void *a, int nb, const void *b)
{
    later_collator *c = (later_collator *)user;
    if (!mg_atomic_add(&c->looked, 0)) {
        /* (Two threads here at once find the same one.) */
        c->made = collator_of(c->locale[0] ? c->locale : NULL, c->strength);
        mg_atomic_xchg(&c->looked, 1);
    }
    return c->made ? compare_icu(c->made, na, a, nb, b) : c->strength == BY_ITS_OWN ? compare_binary(NULL, na, a, nb, b) : compare_nocase(NULL, na, a, nb, b);
}

static later_collator *collator_later(const char *locale, int strength)
{
    static mg_lock lock;
    static later_collator all[8];
    static int n;
    later_collator *found = NULL;
    int i;
    if (!locale) locale = "";
    if (strlen(locale) >= sizeof(all[0].locale) || !icu_there()) return NULL;
    mg_lock_acquire(&lock);
    for (i = 0; i < n && !found; i++)
        if (all[i].strength == strength && !strcmp(all[i].locale, locale)) found = &all[i];
    if (!found && n < (int)MG_COUNT(all)) {
        found = &all[n++];
        snprintf(found->locale, sizeof(found->locale), "%s", locale);
        found->strength = strength;
    }
    mg_lock_release(&lock);
    return found;
}

/* The collation `name` of a connection: by ICU's collator of that language and strength, or, where there is none, as SQLite compares. */
static int collation(sqlite3 *db, const char *name, const char *locale, int strength)
{
    later_collator *later = collator_later(locale, strength);
    void *made = later ? NULL : collator_of(locale, strength);
    if (later) return sqlite3_create_collation(db, name, SQLITE_UTF8, later, compare_later);
    return sqlite3_create_collation(db, name, SQLITE_UTF8, made, made ? compare_icu : strength == BY_ITS_OWN ? compare_binary : compare_nocase);
}

int mg_sqlite_text_localized(sqlite3 *db, const char *locale)
{
    const int rc = collation(db, "LOCALIZED", locale, PRIMARY);
    return rc != SQLITE_OK ? rc : collation(db, "PHONEBOOK", locale, PRIMARY);
}

static void collator_gone(void *made) { MG_GFN(void (*)(void *), I.col_close)(made); }

/* icu_load_collation(locale, name[, strength]): a collation of the app's own name. */
static void sql_load_collation(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    static const struct { const char *name; int strength; } k[] = {
        { "PRIMARY", PRIMARY }, { "SECONDARY", SECONDARY }, { "TERTIARY", TERTIARY }, { "DEFAULT", TERTIARY }, { "QUARTERNARY", QUATERNARY }, { "IDENTICAL", IDENTICAL },
    };
    const char *locale = (const char *)sqlite3_value_text(v[0]), *name = (const char *)sqlite3_value_text(v[1]), *asked = n == 3 ? (const char *)sqlite3_value_text(v[2]) : NULL;
    int strength = BY_ITS_OWN, i;
    void *made;
    if (!locale || !name) return;
    for (i = 0; asked && i < (int)MG_COUNT(k); i++)
        if (!sqlite3_stricmp(asked, k[i].name)) strength = k[i].strength;
    if (asked && strength == BY_ITS_OWN) {
        sqlite3_result_error(ctx, "unknown collation strength - should be one of: PRIMARY SECONDARY TERTIARY DEFAULT QUARTERNARY IDENTICAL", -1);
        return;
    }
    made = icu_there() ? collator_new(locale, strength) : NULL;
    if (!made) {
        sqlite3_result_error(ctx, "ICU error: ucol_open()", -1);
        return;
    }
    if (sqlite3_create_collation_v2(sqlite3_context_db_handle(ctx), name, SQLITE_UTF8, made, compare_icu, collator_gone) != SQLITE_OK) {
        collator_gone(made);
        sqlite3_result_error(ctx, "Error registering collation function", -1);
    }
}

/* ---- full-text search's tokenizer "icu": the words as ICU finds them, in the languages that write them without spaces too */

/* (FTS3's own, fts3_tokenizer.h, which is in the amalgamation and not in sqlite3.h.) */
typedef struct tokenizer { const struct tokenizer_module *module; char *locale; } tokenizer;
typedef struct cursor { tokenizer *of; void *breaks; int nchars, *offsets, token; u16 *chars; char *text; int room; } cursor;
typedef struct tokenizer_module {
    int version;
    int (*create)(int argc, const char *const *argv, tokenizer **out);
    int (*destroy)(tokenizer *t);
    int (*open)(tokenizer *t, const char *text, int bytes, cursor **out);
    int (*close)(cursor *c);
    int (*next)(cursor *c, const char **token, int *bytes, int *start, int *end, int *position);
    int (*language)(cursor *c, int id);
} tokenizer_module;

static int words_create(int argc, const char *const *argv, tokenizer **out)
{
    const size_t n = argc > 0 ? strlen(argv[0]) + 1 : 0;
    tokenizer *t = (tokenizer *)sqlite3_malloc64(sizeof(*t) + n);
    if (!t) return SQLITE_NOMEM;
    memset(t, 0, sizeof(*t));
    if (n) t->locale = (char *)memcpy(t + 1, argv[0], n);
    *out = t;
    return SQLITE_OK;
}

static int words_destroy(tokenizer *t)
{
    sqlite3_free(t);
    return SQLITE_OK;
}

static int words_open(tokenizer *t, const char *text, int bytes, cursor **out)
{
    const int n = text ? bytes < 0 ? (int)strlen(text) : bytes : 0;
    char *whole;
    const u8 *at, *start;
    cursor *c;
    i32 status = 0;
    int k = 0;
    *out = NULL;
    if (!icu_there()) return SQLITE_ERROR;
    /* (The characters without their case in UTF-16, where each began in the text, and the text with an end to it: FTS gives a piece of a longer one.) */
    c = (cursor *)sqlite3_malloc64(sizeof(*c) + (size_t)(n + 2) * (sizeof(int) + sizeof(u16)) + (size_t)n + 1);
    if (!c) return SQLITE_NOMEM;
    memset(c, 0, sizeof(*c));
    c->offsets = (int *)(c + 1);
    c->chars = (u16 *)(c->offsets + n + 2);
    whole = (char *)(c->chars + n + 2);
    if (n) memcpy(whole, text, (size_t)n);
    whole[n] = 0;
    at = start = (const u8 *)whole;
    for (;;) {
        const int from = (int)(at - start);
        u32 ch = next(&at);
        if (!ch) break;
        ch = fold(ch);
        c->offsets[k] = from;
        if (ch >= 0x10000) {
            c->chars[k++] = (u16)(0xD7C0 + (ch >> 10));
            c->offsets[k] = from;
            ch = 0xDC00 | (ch & 0x3FF);
        }
        c->chars[k++] = (u16)ch;
    }
    c->offsets[k] = (int)(at - start);
    c->nchars = k;
    c->breaks = MG_GFN(void *(*)(i32, const char *, const u16 *, i32, i32 *), I.brk_open)(1 /* UBRK_WORD */, t->locale, c->chars, k, &status);
    if (status > 0 || !c->breaks) {
        sqlite3_free(c);
        return SQLITE_ERROR;
    }
    MG_GFN(i32 (*)(void *), I.brk_first)(c->breaks);
    *out = c;
    return SQLITE_OK;
}

static int words_close(cursor *c)
{
    MG_GFN(void (*)(void *), I.brk_close)(c->breaks);
    sqlite3_free(c->text);
    sqlite3_free(c);
    return SQLITE_OK;
}

static int words_next(cursor *c, const char **token, int *bytes, int *start, int *end, int *position)
{
    i32 from = 0, to = 0, n = 0;
    while (from == to) {
        from = MG_GFN(i32 (*)(void *), I.brk_current)(c->breaks);
        to = MG_GFN(i32 (*)(void *), I.brk_next)(c->breaks);
        if (to == -1) return SQLITE_DONE;      /* UBRK_DONE */
        while (from < to && MG_GFN(i8 (*)(i32), I.space)(c->chars[from])) from++;
    }
    for (;;) {
        i32 status = 0;
        MG_GFN(char *(*)(char *, i32, i32 *, const u16 *, i32, i32 *), I.to_utf8)(c->text, c->room, &n, c->chars + from, to - from, &status);
        if (n <= c->room) break;
        {
            char *more = (char *)sqlite3_realloc(c->text, n + 16);
            if (!more) return SQLITE_NOMEM;
            c->text = more;
            c->room = n + 16;
        }
    }
    *token = c->text;
    *bytes = n;
    *start = c->offsets[from];
    *end = c->offsets[to];
    *position = c->token++;
    return SQLITE_OK;
}

static const tokenizer_module k_words = { 0, words_create, words_destroy, words_open, words_close, words_next, NULL };

/* ---- phone numbers */

static void sql_phones_equal(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    const char *a = (const char *)sqlite3_value_text(v[0]), *b = (const char *)sqlite3_value_text(v[1]);
    const bool strict = n > 2 && sqlite3_value_int(v[2]) != 0;
    const int most = n > 3 && !strict ? sqlite3_value_int(v[3]) : 0;
    if (!a || !b) return;
    sqlite3_result_int(ctx, strict ? mg_phone_compare_strict(a, b) : mg_phone_compare_loose(a, b, most > 0 ? most : 7));
}

static void sql_phone_reversed(sqlite3_context *ctx, int n, sqlite3_value **v)
{
    const char *number = (const char *)sqlite3_value_text(v[0]);
    char out[40];
    int len = 0;
    (void)n;
    if (!number) return;
    mg_phone_stripped_reversed(number, out, (int)sizeof(out), &len);
    sqlite3_result_text(ctx, out, len, SQLITE_TRANSIENT);
}

/* ---- for each connection */

/* As Android's SQLite has them wherever it is opened from (SQLITE_EXTRA_AUTOEXT, mg_sqlite3.c). */
int mg_sqlite_text_init(sqlite3 *db)
{
    const int f = SQLITE_UTF8 | SQLITE_DETERMINISTIC | SQLITE_INNOCUOUS;
    static const struct { const char *name; int args; void (*fn)(sqlite3_context *, int, sqlite3_value **); const char *user; } k[] = {
        { "like", 2, sql_like, NULL }, { "like", 3, sql_like, NULL }, { "lower", 1, sql_case, NULL }, { "lower", 2, sql_case, NULL },
        { "upper", 1, sql_case, "upper" }, { "upper", 2, sql_case, "upper" }, { "regexp", 2, sql_regexp, NULL },
    };
    int rc = SQLITE_OK, i;
    for (i = 0; rc == SQLITE_OK && i < (int)MG_COUNT(k); i++) rc = sqlite3_create_function(db, k[i].name, k[i].args, f, (void *)k[i].user, k[i].fn, NULL, NULL);
    for (i = 2; rc == SQLITE_OK && i < 4; i++) rc = sqlite3_create_function(db, "icu_load_collation", i, SQLITE_UTF8 | SQLITE_DIRECTONLY, NULL, sql_load_collation, NULL, NULL);
    /* (Nothing here may read the database: a connection opens while another writes.) */
    return rc == SQLITE_OK ? mg_sqlite3_tokenizer(db, "icu", &k_words) : rc;
}

int mg_sqlite_text_android(sqlite3 *db)
{
    int rc = collation(db, "UNICODE", NULL, BY_ITS_OWN), i;
    for (i = 2; rc == SQLITE_OK && i <= 4; i++) rc = sqlite3_create_function(db, "PHONE_NUMBERS_EQUAL", i, SQLITE_UTF8, NULL, sql_phones_equal, NULL, NULL);
    if (rc == SQLITE_OK) rc = sqlite3_create_function(db, "_PHONE_NUMBER_STRIPPED_REVERSED", 1, SQLITE_UTF8, NULL, sql_phone_reversed, NULL, NULL);
    return rc;
}

#endif

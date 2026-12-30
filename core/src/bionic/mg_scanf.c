/*
 * scanf as bionic answers it (its vfscanf is OpenBSD's), from a text or a stream, a character at a time.
 *
 * It was the host's own. Windows' knows no %m, writes a wide character in 16 bits where Android's has 32, and a long double in 8
 * bytes where a 64-bit app has 16; and a stream was read ahead, scanned as a text and put back -- to the end of its line where the
 * scan had stopped at something else, and not at all where it was a pipe.
 */
#include "mg_bionic.h"

#include <stdarg.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct input {
    const char *text;           /* what is left of a text, or NULL: */
    void *stream;
    int (*get)(void *stream);
    int (*unget)(int c, void *stream);
    int next;                   /* the character looked at and not taken: -1 none looked at, -2 the end */
    size_t taken;
} input;

/* The next character, left where it is; below 0 at the end. */
static int look(input *in)
{
    if (in->text) return *in->text ? (u8)*in->text : -2;
    if (in->next == -1) {
        const int c = in->get(in->stream);
        in->next = c < 0 ? -2 : c;
    }
    return in->next;
}
static void take(input *in)
{
    if (in->text) in->text++;
    else in->next = -1;
    in->taken++;
}

static bool space(int c) { return c == ' ' || (c >= 9 && c <= 13); }
static bool digit(int c) { return c >= '0' && c <= '9'; }
static int hexdigit(int c) { return digit(c) ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : 99; }

/* What a number may look like, a character at a time: whether `c` goes on with it. `n` characters are there, in `b`. */
typedef struct number {
    char b[513];
    size_t n, room;             /* room: how many there may be */
    size_t good;                /* how many of them make a number: what is past them is given back */
} number;

static bool more(input *in, number *v)
{
    if (v->n >= v->room) return false;
    return look(in) >= 0;
}
static void keep(input *in, number *v)
{
    v->b[v->n++] = (char)look(in);
    take(in);
}

/* An integer of a base (0: as its beginning says); its base in *base. */
static void integer(input *in, number *v, int *base)
{
    size_t digits = 0;
    if (more(in, v) && (look(in) == '+' || look(in) == '-')) keep(in, v);
    if (more(in, v) && look(in) == '0' && (*base == 0 || *base == 16)) {
        keep(in, v);
        v->good = v->n;
        if (more(in, v) && (look(in) == 'x' || look(in) == 'X')) {
            keep(in, v);
            *base = 16;
        } else if (!*base) *base = 8;
        digits = 1;
    }
    if (!*base) *base = 10;
    while (more(in, v) && hexdigit(look(in)) < *base) {
        keep(in, v);
        digits++;
        v->good = v->n;
    }
    (void)digits;
}

/* The letters of a word in either case, as far as they are there. */
static bool word(input *in, number *v, const char *w)
{
    for (; *w; w++) {
        if (!more(in, v) || (look(in) | 0x20) != *w) return false;
        keep(in, v);
    }
    return true;
}

static void real(input *in, number *v)
{
    bool hex = false, any = false, point = false;
    size_t before;
    if (more(in, v) && (look(in) == '+' || look(in) == '-')) keep(in, v);
    if (!more(in, v)) return;
    if ((look(in) | 0x20) == 'i') {
        if (!word(in, v, "inf")) return;
        v->good = v->n;
        if (word(in, v, "inity")) v->good = v->n;
        return;
    }
    if ((look(in) | 0x20) == 'n') {
        if (!word(in, v, "nan")) return;
        v->good = v->n;
        if (more(in, v) && look(in) == '(') {
            keep(in, v);
            while (more(in, v) && (hexdigit(look(in)) < 16 || (look(in) | 0x20) >= 'a' ? (look(in) | 0x20) <= 'z' : false)) keep(in, v);
            if (more(in, v) && look(in) == ')') {
                keep(in, v);
                v->good = v->n;
            }
        }
        return;
    }
    if (look(in) == '0') {
        keep(in, v);
        any = true;
        v->good = v->n;
        if (more(in, v) && (look(in) == 'x' || look(in) == 'X')) {
            keep(in, v);
            hex = true;
            any = false;
        }
    }
    while (more(in, v)) {
        const int c = look(in);
        if (hex ? hexdigit(c) < 16 : digit(c)) {
            keep(in, v);
            any = true;
            v->good = v->n;
        } else if (c == '.' && !point) {
            keep(in, v);
            point = true;
            if (any) v->good = v->n;
        } else break;
    }
    if (!any || !more(in, v) || (look(in) | 0x20) != (hex ? 'p' : 'e')) return;
    keep(in, v);
    if (more(in, v) && (look(in) == '+' || look(in) == '-')) keep(in, v);
    before = v->n;
    while (more(in, v) && digit(look(in))) keep(in, v);
    if (v->n > before) v->good = v->n;
}

/* What was read past the number is still to be read: of a text all of it, of a stream what it takes back. */
static void give_back(input *in, number *v)
{
    while (v->n > v->good) {
        v->n--;
        in->taken--;
        if (in->text) {
            in->text--;
            continue;
        }
        if (in->next >= 0) in->unget(in->next, in->stream);
        in->next = (u8)v->b[v->n];
    }
    v->b[v->n] = 0;
}

/* The set of a '[': from past it in the format, to past its ']'. */
static const char *set_of(const char *f, bool *set)
{
    bool in = true;
    int c, last = -1;
    if (*f == '^') {
        in = false;
        f++;
    }
    memset(set, !in, 256);
    c = (u8)*f;
    if (!c) return NULL;
    f++;
    for (;;) {
        set[c] = in;
        last = c;
        c = (u8)*f++;
        if (!c) return NULL;
        if (c == ']') return f;
        if (c == '-') {
            /* A range between two characters in order; else a '-' like any other. */
            const int to = (u8)*f;
            if (!to) return NULL;
            if (to == ']' || to < last) continue;
            for (; last <= to; last++) set[last] = in;
            c = to;
            f++;
        }
    }
}

typedef struct out {
    bool skip, own, wide;       /* read and given to nobody; in memory of its own (%m); in wide characters */
    void *at;
    size_t n, cap;
    void **where;               /* (%m: the caller's pointer) */
} out;

static void out_begin(out *o)
{
    if (o->own) {
        o->cap = 32;
        o->at = ((void *(*)(size_t))mg_bionic_find("malloc"))(o->cap * (o->wide ? 4 : 1));
    }
}
static void out_put(out *o, u32 c)
{
    if (o->skip) {
        o->n++;
        return;
    }
    if (o->own && o->n == o->cap) {
        o->cap *= 2;
        o->at = ((void *(*)(void *, size_t))mg_bionic_find("realloc"))(o->at, o->cap * (o->wide ? 4 : 1));
    }
    if (o->wide) ((u32 *)o->at)[o->n++] = c;
    else ((char *)o->at)[o->n++] = (char)c;
}
static void out_end(out *o, bool good)
{
    if (!o->own || o->skip) return;
    if (!good) ((void (*)(void *))mg_bionic_find("free"))(o->at);
    else *o->where = o->at;
}

/* A character of several bytes (UTF-8), made one: how many bytes follow its first, or -1 for none. */
static int follow(int c) { return c < 0x80 ? 0 : c >= 0xC2 && c < 0xE0 ? 1 : c >= 0xE0 && c < 0xF0 ? 2 : c >= 0xF0 && c < 0xF5 ? 3 : -1; }

/*
 * Characters as long as they are of the set (NULL: all), at most `width`: how many. Wide ones are read whole; bytes that are none
 * end the scan as an error of the input (*bad).
 */
static size_t letters(input *in, const bool *set, size_t width, out *o, bool *bad)
{
    size_t n = 0;
    *bad = false;
    while (n < width && look(in) >= 0) {
        const int c = look(in);
        if (set && !set[c]) break;
        if (o->wide) {
            int k = follow(c);
            u32 w = (u32)c;
            if (k < 0) {
                *bad = true;
                break;
            }
            if (k) w &= 0x3Fu >> k;
            take(in);
            for (; k; k--) {
                if ((look(in) & ~0x3F) != 0x80) {
                    *bad = true;
                    return n;
                }
                w = w << 6 | (u32)(look(in) & 0x3F);
                take(in);
            }
            out_put(o, w);
        } else {
            out_put(o, (u32)c);
            take(in);
        }
        n++;
    }
    return n;
}

static int scan(input *in, const char *f, va_list ap)
{
    typedef u64 (*to_int)(const char *, char **, int);
    typedef gdouble (*to_double)(const char *, char **);
    typedef gfloat (*to_float)(const char *, char **);
    int stored = 0;
    bool set[256];
    while (*f) {
        size_t width = 0;
        bool skip = false, own = false;
        int len = 0, c, base = 0;
        if (space((u8)*f)) {
            while (space(look(in))) take(in);
            f++;
            continue;
        }
        if (*f != '%') {
literal:
            if (look(in) < 0) goto ended;
            if (look(in) != (u8)*f) return stored;
            take(in);
            f++;
            continue;
        }
        f++;
        if (*f == '%') {
            while (space(look(in))) take(in);
            goto literal;
        }
        for (;; f++) {
            if (*f == '*') skip = true;
            else if (*f == 'm') own = true;
            else if (*f == 'h') len = len == 'h' ? 'H' : 'h';
            else if (*f == 'l') len = len == 'l' ? 'q' : 'l';
            else if (*f == 'q' || *f == 'j' || *f == 'L' || *f == 't' || *f == 'z') len = *f;
            else if (digit(*f)) width = width * 10 + (size_t)(*f - '0');
            else break;
        }
        c = (u8)*f;
        if (!c) return stored ? stored : -1;
        f++;
        if (c == 'D' || c == 'O' || c == 'C' || c == 'S') {
            c |= 0x20;
            len = 'l';
        }
        if (c == 'n') {
            if (!skip) {
                void *at = va_arg(ap, void *);
                if (len == 'H') *(signed char *)at = (signed char)in->taken;
                else if (len == 'h') *(short *)at = (short)in->taken;
                else if (len == 'q' || len == 'j') *(i64 *)at = (i64)in->taken;
                else if (len == 'l' || len == 'z' || len == 't') *(gssize *)at = (gssize)in->taken;
                else *(int *)at = (int)in->taken;
            }
            continue;
        }
        if (c != 'c' && c != '[') while (space(look(in))) take(in);
        if (c == '[') {
            f = set_of(f, set);
            if (!f) return stored ? stored : -1;
        }
        if (look(in) < 0) goto ended;
        switch (c) {
        case 'c': case 's': case '[': {
            out o;
            bool bad;
            size_t n;
            int i;
            memset(&o, 0, sizeof(o));
            o.skip = skip;
            o.own = own && !skip;
            o.wide = len == 'l';
            if (!skip) {
                o.at = va_arg(ap, void *);
                o.where = (void **)o.at;
            }
            if (c == 's') for (i = 0; i < 256; i++) set[i] = !space(i);
            out_begin(&o);
            n = letters(in, c == 'c' ? NULL : set, width ? width : c == 'c' ? 1 : (size_t)-1, &o, &bad);
            if (bad || !n) {
                out_end(&o, false);
                if (bad) goto ended;
                return stored;
            }
            if (c != 'c') out_put(&o, 0);
            out_end(&o, true);
            if (!skip) stored++;
            break;
        }
        case 'a': case 'A': case 'e': case 'E': case 'f': case 'F': case 'g': case 'G': {
            number v;
            v.n = v.good = 0;
            v.room = width && width < sizeof(v.b) ? width : sizeof(v.b) - 1;
            real(in, &v);
            give_back(in, &v);
            if (!v.good) return stored;
            if (!skip) {
                void *at = va_arg(ap, void *);
                if (len == 'L') *(gldouble *)at = mg_gldb(mg_gd(((to_double)mg_bionic_find("strtod"))(v.b, NULL)));
                else if (len == 'l') *(gdouble *)at = ((to_double)mg_bionic_find("strtod"))(v.b, NULL);
                else *(gfloat *)at = ((to_float)mg_bionic_find("strtof"))(v.b, NULL);
                stored++;
            }
            break;
        }
        default: {
            /* (A conversion there is none of is an int's, as OpenBSD has it: "%2$d" is two digits, and then a 'd'.) */
            const bool is_signed = !(c == 'u' || c == 'o' || c == 'x' || c == 'X' || c == 'p');
            number v;
            u64 x;
            base = c == 'i' ? 0 : c == 'o' ? 8 : c == 'x' || c == 'X' || c == 'p' ? 16 : 10;
            v.n = v.good = 0;
            v.room = width && width < sizeof(v.b) ? width : sizeof(v.b) - 1;
            integer(in, &v, &base);
            give_back(in, &v);
            if (!v.good) return stored;
            if (skip) break;
            x = ((to_int)mg_bionic_find(is_signed ? "strtoll" : "strtoull"))(v.b, NULL, base);
            {
                void *at = va_arg(ap, void *);
                if (c == 'p') *(uintptr_t *)at = (uintptr_t)x;
                else if (len == 'H') *(signed char *)at = (signed char)x;
                else if (len == 'h') *(short *)at = (short)x;
                else if (len == 'q' || len == 'j' || len == 'L') *(u64 *)at = x;
                else if (len == 'l' || len == 'z' || len == 't') *(gssize *)at = (gssize)x;
                else *(int *)at = (int)x;
            }
            stored++;
            break;
        }
        }
    }
    return stored;
ended:
    return stored ? stored : -1;
}

int mg_vsscanf(const char *text, const char *fmt, va_list ap)
{
    input in;
    memset(&in, 0, sizeof(in));
    in.text = text;
    return scan(&in, fmt, ap);
}

int mg_vfscanf(void *stream, int (*get)(void *), int (*unget)(int, void *), const char *fmt, va_list ap)
{
    input in;
    int r;
    memset(&in, 0, sizeof(in));
    in.stream = stream;
    in.get = get;
    in.unget = unget;
    in.next = -1;
    r = scan(&in, fmt, ap);
    if (in.next >= 0) unget(in.next, stream);
    return r;
}

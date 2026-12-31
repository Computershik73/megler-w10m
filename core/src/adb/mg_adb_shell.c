/*
 * The adb daemon's shell (docs/ADB.md): `adb shell`, with a command or without, and `adb exec-out`.
 *
 * There is no /system/bin/sh to run, nor processes to run it in: the commands are Megler's own, done here in the app's
 * process, on the guest's paths as the app sees them. A line is words (quoted as sh quotes them), commands joined by `;`,
 * `&&`, `||` and `|` (what a command writes is the next one's input, whole), with `>`, `>>`, `2>&1` and `2>/dev/null`.
 * Assignments and `export` are taken and forgotten; `exec` runs what follows.
 *
 * shell_v2 (the feature adb asks for since Android 7): what goes each way is packets -- an id (0 stdin, 1 stdout, 2 stderr,
 * 3 the exit status, 4 stdin closed, 5 the window's size) and a little-endian length -- and the command's status reaches
 * `adb shell`. The old `shell:` and `exec:` are the bytes alone. With a pty (an interactive `adb shell`) the shell echoes
 * what is typed, takes backspace, Ctrl-C and Ctrl-D, and ends its lines with "\r\n", as a terminal's line discipline does.
 */
#include "mg_adb_internal.h"
#include "mg_sh.h"

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../apk/mg_apk.h"
#include "../bionic/mg_bionic.h"
#include "../bionic/mg_fd.h"
#include "../mg_core.h"
#include "../run/mg_run.h"

enum { OUT_V2, OUT_RAW, OUT_BUF, OUT_FD };

struct adb_out {
    int mode;
    adb_stream *s;
    bool pty;                          /* "\n" said as "\r\n" */
    char *buf;                         /* OUT_BUF: what a command of a pipe or a redirection wrote */
    size_t n, cap;
    adb_out *err_to;                   /* OUT_BUF: where its stderr goes (NULL: nowhere) */
    bool err_to_out;                   /* 2>&1 */
    bool gone;
    int fd_out, fd_err;                /* OUT_FD: the app's own descriptors (mg_sh.h) */
    volatile i32 *killed;              /* OUT_FD: the signal the app ended the command with */
};

/* What a command reads: the host's stdin, or what the command before it in a pipe wrote. */
typedef struct adb_in {
    adb_stream *s;
    bool v2;
    bool eof;
    u32 left;                          /* v2: bytes of the stdin packet not read yet */
    const char *buf;                   /* a pipe's */
    size_t n, at;
    bool of_fd;                        /* the app's own descriptor (mg_sh.h), read as it comes into `chunk` */
    int fd;
    u8 chunk[512];
} adb_in;

typedef struct sh {
    adb_out *out;
    adb_in *in;
    char cwd[512];
    int status;
    bool exit_asked;
} sh;

/* ------------------------------------------------------------------------------------------------------ output */

static bool raw_write(adb_out *o, const void *buf, size_t n)
{
    if (o->gone) return false;
    if (!adb_stream_write(o->s, buf, n)) o->gone = true;
    return !o->gone;
}

static bool packet(adb_out *o, int id, const void *buf, size_t n)
{
    const u8 *p = (const u8 *)buf;
    u8 *pk;
    bool ok = true;
    do {
        size_t k = n > 65536 ? 65536 : n;
        pk = (u8 *)mg_alloc(k + 5);
        pk[0] = (u8)id;
        pk[1] = (u8)k;
        pk[2] = (u8)(k >> 8);
        pk[3] = (u8)(k >> 16);
        pk[4] = (u8)(k >> 24);
        memcpy(pk + 5, p, k);
        ok = raw_write(o, pk, k + 5);
        free(pk);
        p += k;
        n -= k;
    } while (ok && n);
    return ok;
}

bool adb_out_gone(adb_out *o)
{
    if (o->mode == OUT_BUF) return o->err_to && adb_out_gone(o->err_to);
    if (o->mode == OUT_FD) return o->gone || (o->killed && *o->killed);
    return o->gone || (o->s && adb_stream_gone(o->s));
}

bool adb_out_buffered(adb_out *o) { return o->mode == OUT_BUF; }

static bool out_bytes(adb_out *o, int fd, const void *buf, size_t n)
{
    if (o->mode == OUT_BUF) {
        if (fd == 2 && !o->err_to_out) return o->err_to ? adb_out_write(o->err_to, 2, buf, n) : true;
        if (o->n + n + 1 > o->cap) {
            o->cap = (o->n + n + 1) * 2;
            o->buf = (char *)mg_realloc(o->buf, o->cap);
        }
        memcpy(o->buf + o->n, buf, n);
        o->n += n;
        o->buf[o->n] = 0;
        return true;
    }
    if (o->mode == OUT_V2) return packet(o, fd == 2 ? 2 : 1, buf, n);
    if (o->mode == OUT_FD) {
        const int to = fd == 2 ? o->fd_err : o->fd_out;
        const u8 *p = (const u8 *)buf;
        while (n && to >= 0 && !adb_out_gone(o)) {
            const i32 k = mg_fd_write(to, p, n > 32768 ? 32768 : (u32)n);
            if (k <= 0) {
                /* (Nobody reads any more what it writes: a program would end of SIGPIPE. What nobody reads of its errors is no end.) */
                if (fd != 2) o->gone = true;
                break;
            }
            p += k;
            n -= (size_t)k;
        }
        return !adb_out_gone(o);
    }
    return raw_write(o, buf, n);
}

bool adb_out_write(adb_out *o, int fd, const void *buf, size_t n)
{
    const char *p = (const char *)buf, *nl;
    if (!n) return !o->gone;
    if (!o->pty || o->mode == OUT_BUF) return out_bytes(o, fd, buf, n);
    /* A terminal's "\n" is "\r\n". */
    while (n && (nl = (const char *)memchr(p, '\n', n))) {
        size_t k = (size_t)(nl - p);
        if (k && !out_bytes(o, fd, p, k)) return false;
        if (!out_bytes(o, fd, "\r\n", 2)) return false;
        p = nl + 1;
        n -= k + 1;
    }
    return !n || out_bytes(o, fd, p, n);
}

bool adb_out_printf(adb_out *o, int fd, const char *fmt, ...)
{
    char small[1024], *big = NULL;
    va_list ap;
    int n;
    bool ok;
    va_start(ap, fmt);
    n = vsnprintf(small, sizeof(small), fmt, ap);
    va_end(ap);
    if (n < 0) return true;
    if ((size_t)n >= sizeof(small)) {
        big = (char *)mg_alloc((size_t)n + 1);
        va_start(ap, fmt);
        vsnprintf(big, (size_t)n + 1, fmt, ap);
        va_end(ap);
    }
    ok = adb_out_write(o, fd, big ? big : small, (size_t)n);
    free(big);
    return ok;
}

#define OUT(...) adb_out_printf(S->out, 1, __VA_ARGS__)
#define ERR(...) adb_out_printf(S->out, 2, __VA_ARGS__)

/* ------------------------------------------------------------------------------------------------------ input */

/* The next byte of stdin, -1 at its end. */
static int in_getc(adb_in *in)
{
    u8 c, h[5];
    if (!in) return -1;
    if (in->buf) return in->at < in->n ? (u8)in->buf[in->at++] : -1;
    if (in->of_fd) {
        if (in->at == in->n) {
            const i32 k = in->eof || in->fd < 0 ? 0 : mg_fd_read(in->fd, in->chunk, sizeof(in->chunk));
            if (k <= 0) {
                in->eof = true;
                return -1;
            }
            in->n = (size_t)k;
            in->at = 0;
        }
        return in->chunk[in->at++];
    }
    if (in->eof || !in->s) return -1;
    if (!in->v2) {
        if (!adb_stream_read(in->s, &c, 1)) {
            in->eof = true;
            return -1;
        }
        return c;
    }
    while (!in->left) {
        u32 len;
        if (!adb_stream_read_full(in->s, h, 5)) {
            in->eof = true;
            return -1;
        }
        len = (u32)h[1] | (u32)h[2] << 8 | (u32)h[3] << 16 | (u32)h[4] << 24;
        if (h[0] == 0) {
            in->left = len;
        } else {
            /* The window's size, or anything else: read past it. Stdin closed: the end. */
            while (len) {
                u8 skip[64];
                u32 k = len > sizeof(skip) ? (u32)sizeof(skip) : len;
                if (!adb_stream_read_full(in->s, skip, k)) break;
                len -= k;
            }
            if (h[0] == 4) {
                in->eof = true;
                return -1;
            }
        }
    }
    if (!adb_stream_read(in->s, &c, 1)) {
        in->eof = true;
        return -1;
    }
    in->left--;
    return c;
}

/* ------------------------------------------------------------------------------------------------------ helpers */

/* The API level the app's Java is told (mg_sh_set_sdk): what the program getprop reads on a phone, whatever native code is told here. */
static char g_sdk[12];
void mg_sh_set_sdk(int level) { snprintf(g_sdk, sizeof(g_sdk), "%d", level); }

static const char *prop(const char *name) { return g_sdk[0] && !strcmp(name, "ro.build.version.sdk") ? g_sdk : mg_sysprop(name); }

static const char *prop_or(const char *name, const char *fallback)
{
    const char *v = prop(name);
    return v && v[0] ? v : fallback;
}

static const char *own_package(void)
{
    const char *p = adb_options()->package;
    if (p && p[0]) return p;
    p = mg_fs_package();
    return p && p[0] ? p : NULL;
}

static char *full(sh *S, const char *path) { return adb_path_join(S->cwd, path); }

/* The host path of an argument, against the shell's folder; NULL with the message said: "<cmd>: <arg>: No such file or directory". */
static char *host_or_say(sh *S, const char *cmd, const char *arg)
{
    char *g = full(S, arg), *h = adb_host_path(g);
    free(g);
    if (!h) ERR("%s: %s: No such file or directory\n", cmd, arg);
    return h;
}

static bool flag_in(const char *arg, char f) { return arg[0] == '-' && arg[1] != '-' && strchr(arg + 1, f); }

/* ------------------------------------------------------------------------------------------------------ commands */

static int c_echo(sh *S, int argc, char **argv)
{
    int i = 1;
    bool nl = true;
    if (argc > 1 && !strcmp(argv[1], "-n")) {
        nl = false;
        i++;
    }
    for (; i < argc; i++) OUT("%s%s", argv[i], i + 1 < argc ? " " : "");
    if (nl) OUT("\n");
    return 0;
}

static int c_id(sh *S, int argc, char **argv)
{
    (void)argc;
    if (!strcmp(argv[0], "whoami")) OUT("u0_a100\n");
    else OUT("uid=10100(u0_a100) gid=10100(u0_a100) groups=10100(u0_a100),3003(inet),9997(everybody),50100(all_a100) context=u:r:untrusted_app:s0\n");
    return 0;
}

static int c_pwd(sh *S, int argc, char **argv)
{
    (void)argc;
    (void)argv;
    OUT("%s\n", S->cwd);
    return 0;
}

static int c_cd(sh *S, int argc, char **argv)
{
    const char *to = argc > 1 ? argv[1] : "/";
    char *g = full(S, to), *h = adb_host_path(g);
    mg_stat st;
    if (!h || !mg_path_stat(h, &st, NULL) || !st.is_dir) {
        ERR("cd: %s: %s\n", to, h ? "Not a directory" : "No such file or directory");
        free(g);
        free(h);
        return 1;
    }
    mg_strlcpy(S->cwd, g, sizeof(S->cwd));
    free(g);
    free(h);
    return 0;
}

static const char *machine(void)
{
#if MG_ARCH_ARM32
    return "armv7l";
#elif MG_ARCH_ARM64
    return "aarch64";
#elif MG_ARCH_X86_64
    return "x86_64";
#else
    return "i686";
#endif
}

static int c_uname(sh *S, int argc, char **argv)
{
    bool all = argc > 1 && flag_in(argv[1], 'a');
    if (argc > 1 && flag_in(argv[1], 'm') && !all) OUT("%s\n", machine());
    else if (argc > 1 && flag_in(argv[1], 'r') && !all) OUT("4.4.0-megler\n");
    else if (all) OUT("Linux localhost 4.4.0-megler #1 SMP PREEMPT %s Toybox\n", machine());
    else OUT("Linux\n");
    return 0;
}

typedef struct names {
    char **v;
    int n, cap;
} names;

static void names_add(names *ns, const char *s)
{
    if (ns->n == ns->cap) {
        ns->cap = ns->cap ? ns->cap * 2 : 32;
        ns->v = (char **)mg_realloc(ns->v, (size_t)ns->cap * sizeof(char *));
    }
    ns->v[ns->n++] = mg_strdup(s);
}

static void names_free(names *ns)
{
    int i;
    for (i = 0; i < ns->n; i++) free(ns->v[i]);
    free(ns->v);
    ns->v = NULL;
    ns->n = ns->cap = 0;
}

static int cmp_str(const void *a, const void *b) { return strcmp(*(char *const *)a, *(char *const *)b); }

static void prop_name(const void *info, void *user) { names_add((names *)user, mg_sysprop_info_name(info)); }

static int c_getprop(sh *S, int argc, char **argv)
{
    names ns = { NULL, 0, 0 };
    int i;
    if (argc > 1) {
        const char *v = prop(argv[1]);
        OUT("%s\n", v ? v : argc > 2 ? argv[2] : "");
        return 0;
    }
    mg_sysprop_foreach(prop_name, &ns);
    qsort(ns.v, (size_t)ns.n, sizeof(char *), cmp_str);
    for (i = 0; i < ns.n; i++) {
        const char *v = prop(ns.v[i]);
        if (!OUT("[%s]: [%s]\n", ns.v[i], v ? v : "")) break;
    }
    names_free(&ns);
    return 0;
}

static int c_setprop(sh *S, int argc, char **argv)
{
    (void)argc;
    (void)argv;
    ERR("setprop: failed to set property: an app may not set the phone's properties\n");
    return 1;
}

/* ls */
typedef struct entry {
    char *name;
    mg_stat st;
} entry;

typedef struct entries {
    entry *v;
    int n, cap;
    bool all;
} entries;

static void MG_HOSTCB list_one(const char *name, const mg_stat *st, void *user)
{
    entries *es = (entries *)user;
    if (!strcmp(name, ".") || (!es->all && name[0] == '.')) return;
    if (es->n == es->cap) {
        es->cap = es->cap ? es->cap * 2 : 64;
        es->v = (entry *)mg_realloc(es->v, (size_t)es->cap * sizeof(entry));
    }
    es->v[es->n].name = mg_strdup(name);
    es->v[es->n].st = *st;
    es->n++;
}

static int cmp_entry(const void *a, const void *b) { return strcmp(((const entry *)a)->name, ((const entry *)b)->name); }

/*
 * A folder as the app's own opendir lists it (the layer's C library, by the names guest code binds against): one that only
 * leads to mounts and has no folder of the host's behind it -- "/", "/data", "/storage" -- or one of the layer's own
 * (/proc). Each entry's kind from its d_type; no sizes or times. bionic's dirent is the same on every ABI: d_type at 18,
 * d_name at 19.
 */
static bool guest_list(const char *g, entries *es)
{
    void *(*od)(const char *) = (void *(*)(const char *))mg_bionic_find("opendir");
    const u8 *(*rd)(void *) = (const u8 *(*)(void *))mg_bionic_find("readdir");
    int (*cd)(void *) = (int (*)(void *))mg_bionic_find("closedir");
    void *d;
    const u8 *e;
    if (!od || !rd || !cd || !(d = od(g))) return false;
    while ((e = rd(d)) != NULL) {
        mg_stat st;
        memset(&st, 0, sizeof(st));
        st.is_dir = e[18] == 4;
        st.mtime_ns = (i64)mg_time_realtime_ns();
        if (strcmp((const char *)e + 19, "..")) list_one((const char *)e + 19, &st, es);
    }
    cd(d);
    return true;
}

/* A file as the app's own open and read have it -- one of the layer's own (/proc/cpuinfo, /proc/meminfo) -- to `out`. */
static bool guest_cat(adb_out *out, const char *g)
{
    int (*open2)(const char *, int) = (int (*)(const char *, int))mg_bionic_find("__open_2");
    char buf[4096];
    i32 n;
    int fd;
    if (!open2 || (fd = open2(g, 0)) < 0) return false;
    while ((n = mg_fd_read(fd, buf, sizeof(buf))) > 0)
        if (!adb_out_write(out, 1, buf, (size_t)n)) break;
    mg_fd_close(fd);
    return n >= 0;
}

static bool ls_line(sh *S, const char *name, const mg_stat *st, bool longf)
{
    char when[24];
    if (!longf) return OUT("%s\n", name);
    adb_say_date(st->mtime_ns, when, sizeof(when));
    return OUT("%s 1 u0_a100 u0_a100 %8llu %s %s\n", st->is_dir ? "drwxrwx--x" : st->read_only ? "-r--r-----" : "-rw-rw----",
               (unsigned long long)(st->is_dir ? 4096 : st->size), when, name);
}

static int c_ls(sh *S, int argc, char **argv)
{
    bool longf = false, all = false, dirself = false;
    int i, status = 0, paths = 0;
    for (i = 1; i < argc; i++) {
        if (argv[i][0] == '-' && argv[i][1]) {
            if (flag_in(argv[i], 'l')) longf = true;
            if (flag_in(argv[i], 'a')) all = true;
            if (flag_in(argv[i], 'd')) dirself = true;
        } else {
            paths++;
        }
    }
    for (i = 0; i < argc; i++) {
        const char *arg;
        char *g, *h;
        mg_stat st;
        int err = 0;
        if (i == 0) {
            if (paths) continue;
            arg = ".";
        } else if (argv[i][0] == '-' && argv[i][1]) {
            continue;
        } else {
            arg = argv[i];
        }
        g = full(S, arg);
        h = adb_host_path(g);
        if (!h || !mg_path_stat(h, &st, &err)) {
            entries es;
            int k;
            memset(&es, 0, sizeof(es));
            es.all = all;
            if (guest_list(g, &es)) {
                if (paths > 1) OUT("%s:\n", arg);
                qsort(es.v, (size_t)es.n, sizeof(entry), cmp_entry);
                for (k = 0; k < es.n; k++)
                    if (!ls_line(S, es.v[k].name, &es.v[k].st, longf)) break;
            } else {
                ERR("ls: %s: %s\n", arg, adb_strerror(h ? adb_errno_of(err) : 2));
                status = 1;
            }
            for (k = 0; k < es.n; k++) free(es.v[k].name);
            free(es.v);
        } else if (!st.is_dir || dirself) {
            ls_line(S, arg, &st, longf);
        } else {
            entries es;
            int k;
            memset(&es, 0, sizeof(es));
            es.all = all;
            if (!mg_path_list_stat(h, list_one, &es, &err)) {
                ERR("ls: %s: %s\n", arg, adb_strerror(adb_errno_of(err)));
                status = 1;
            } else {
                if (paths > 1) OUT("%s:\n", arg);
                if (longf) OUT("total %d\n", es.n);
                qsort(es.v, (size_t)es.n, sizeof(entry), cmp_entry);
                for (k = 0; k < es.n; k++)
                    if (!ls_line(S, es.v[k].name, &es.v[k].st, longf)) break;
                if (paths > 1) OUT("\n");
            }
            for (k = 0; k < es.n; k++) free(es.v[k].name);
            free(es.v);
        }
        free(g);
        free(h);
    }
    return status;
}

static int c_cat(sh *S, int argc, char **argv)
{
    int i, status = 0;
    if (argc < 2) {
        char buf[4096];
        size_t n = 0;
        int c;
        while ((c = in_getc(S->in)) >= 0) {
            buf[n++] = (char)c;
            if (n == sizeof(buf)) {
                if (!adb_out_write(S->out, 1, buf, n)) return 0;
                n = 0;
            }
        }
        if (n) adb_out_write(S->out, 1, buf, n);
        return 0;
    }
    for (i = 1; i < argc; i++) {
        char *g = full(S, argv[i]), *h = adb_host_path(g);
        mg_file *f = NULL;
        int err = 0;
        if (!h || !(f = mg_file_open(h, MG_O_READ, &err))) {
            /* One of the layer's own files (/proc/cpuinfo), which only the app's own open has. */
            if (!guest_cat(S->out, g)) {
                ERR("cat: %s: %s\n", argv[i], adb_strerror(h ? adb_errno_of(err) : 2));
                status = 1;
            }
        } else {
            char *buf = (char *)mg_alloc(64 * 1024);
            i64 r;
            mg_stat st;
            if (mg_file_stat(f, &st) && st.is_dir) {
                ERR("cat: %s: Is a directory\n", argv[i]);
                status = 1;
            } else {
                while ((r = mg_file_read(f, buf, 64 * 1024, &err)) > 0)
                    if (!adb_out_write(S->out, 1, buf, (size_t)r)) break;
            }
            free(buf);
            mg_file_close(f);
        }
        free(g);
        free(h);
    }
    return status;
}

static int c_ps(sh *S, int argc, char **argv)
{
    const char *p = own_package();
    (void)argc;
    (void)argv;
    OUT("USER           PID  PPID     VSZ    RSS WCHAN            ADDR S NAME                       \n");
    OUT("u0_a100       4242     1       0      0 0                   0 S %s\n", p ? p : "megler");
    return 0;
}

static int c_pidof(sh *S, int argc, char **argv)
{
    const char *p = own_package();
    if (argc > 1 && p && !strcmp(argv[1], p)) {
        OUT("4242\n");
        return 0;
    }
    return 1;
}

static int c_mkdir(sh *S, int argc, char **argv)
{
    bool parents = false;
    int i, status = 0;
    for (i = 1; i < argc; i++) {
        char *g, *h;
        int err = 0;
        if (argv[i][0] == '-') {
            if (flag_in(argv[i], 'p')) parents = true;
            continue;
        }
        g = full(S, argv[i]);
        h = host_or_say(S, "mkdir", argv[i]);
        if (h && !(parents ? mg_path_mkdirs(h) : mg_path_mkdir(h, &err))) {
            ERR("mkdir: '%s': %s\n", argv[i], adb_strerror(adb_errno_of(err)));
            status = 1;
        }
        if (!h) status = 1;
        free(g);
        free(h);
    }
    return status;
}

static void MG_HOSTCB rm_child(const char *name, bool is_dir, void *user)
{
    names *ns = (names *)user;
    char *p = mg_sprintf("%c%s", is_dir ? 'd' : 'f', name);
    names_add(ns, p);
    free(p);
}

static bool rm_tree(const char *h, int *err)
{
    names ns = { NULL, 0, 0 };
    int i;
    bool ok = true;
    mg_path_list(h, rm_child, &ns, err);
    for (i = 0; i < ns.n && ok; i++) {
        char *c = mg_sprintf("%s/%s", h, ns.v[i] + 1);
        ok = ns.v[i][0] == 'd' ? rm_tree(c, err) : mg_path_remove(c, err);
        free(c);
    }
    names_free(&ns);
    return ok && mg_path_rmdir(h, err);
}

static int c_rm(sh *S, int argc, char **argv)
{
    bool recursive = false, force = false, dir = !strcmp(argv[0], "rmdir");
    int i, status = 0;
    for (i = 1; i < argc; i++) {
        char *g, *h;
        mg_stat st;
        int err = 0;
        bool ok;
        if (argv[i][0] == '-' && argv[i][1]) {
            if (flag_in(argv[i], 'r') || flag_in(argv[i], 'R')) recursive = true;
            if (flag_in(argv[i], 'f')) force = true;
            continue;
        }
        g = full(S, argv[i]);
        h = adb_host_path(g);
        if (!h || !mg_path_stat(h, &st, &err)) {
            if (!force) {
                ERR("%s: %s: No such file or directory\n", argv[0], argv[i]);
                status = 1;
            }
        } else {
            if (st.is_dir) ok = recursive ? rm_tree(h, &err) : dir ? mg_path_rmdir(h, &err) : (err = MG_E_ISDIR, false);
            else ok = dir ? (err = MG_E_NOTDIR, false) : mg_path_remove(h, &err);
            if (!ok) {
                ERR("%s: %s: %s\n", argv[0], argv[i], adb_strerror(adb_errno_of(err)));
                status = 1;
            }
        }
        free(g);
        free(h);
    }
    return status;
}

static int c_mv(sh *S, int argc, char **argv)
{
    char *g1, *g2, *h1, *h2;
    int err = 0, status = 0;
    mg_stat st;
    if (argc != 3) {
        ERR("usage: mv SOURCE DEST\n");
        return 1;
    }
    g1 = full(S, argv[1]);
    g2 = full(S, argv[2]);
    h1 = adb_host_path(g1);
    h2 = adb_host_path(g2);
    if (h2 && mg_path_stat(h2, &st, NULL) && st.is_dir) {
        const char *base = strrchr(g1, '/');
        char *in = mg_sprintf("%s/%s", h2, base ? base + 1 : g1);
        free(h2);
        h2 = in;
    }
    if (!h1 || !h2 || !mg_path_rename(h1, h2, &err)) {
        ERR("mv: %s: %s\n", argv[1], adb_strerror(h1 && h2 ? adb_errno_of(err) : 2));
        status = 1;
    }
    free(g1);
    free(g2);
    free(h1);
    free(h2);
    return status;
}

static int c_touch(sh *S, int argc, char **argv)
{
    int i, status = 0;
    for (i = 1; i < argc; i++) {
        char *g, *h;
        mg_file *f;
        int err = 0;
        if (argv[i][0] == '-') continue;
        g = full(S, argv[i]);
        h = host_or_say(S, "touch", argv[i]);
        if (h && (f = mg_file_open(h, MG_O_WRITE | MG_O_CREATE, &err))) {
            mg_file_close(f);
            mg_path_set_times(h, (i64)mg_time_realtime_ns(), (i64)mg_time_realtime_ns(), &err);
        } else {
            if (h) ERR("touch: '%s': %s\n", argv[i], adb_strerror(adb_errno_of(err)));
            status = 1;
        }
        free(g);
        free(h);
    }
    return status;
}

static int c_date(sh *S, int argc, char **argv)
{
    char when[40];
    (void)argc;
    (void)argv;
    adb_say_date((i64)mg_time_realtime_ns(), when, sizeof(when));
    OUT("%s\n", when);
    return 0;
}

static int c_sleep(sh *S, int argc, char **argv)
{
    double secs = argc > 1 ? strtod(argv[1], NULL) : 0;
    u64 until = mg_time_monotonic_ns() + (u64)(secs * 1e9);
    while (mg_time_monotonic_ns() < until && !adb_out_gone(S->out)) mg_sleep_ns(50000000ull);
    return 0;
}

/* What it reads: its files, or its input. */
static char *read_input(sh *S, const char *cmd, int argc, char **argv, int first, size_t *len)
{
    size_t n = 0, cap = 4096;
    char *all = (char *)mg_alloc(cap);
    int i, c;
    bool files = false;
    for (i = first; i < argc; i++) {
        char *g, *h;
        size_t size = 0;
        u8 *data;
        files = true;
        g = full(S, argv[i]);
        h = host_or_say(S, cmd, argv[i]);
        data = h ? mg_file_read_all(h, &size) : NULL;
        if (data) {
            if (n + size + 1 > cap) {
                cap = n + size + 1;
                all = (char *)mg_realloc(all, cap);
            }
            memcpy(all + n, data, size);
            n += size;
            free(data);
        }
        free(g);
        free(h);
    }
    if (!files) {
        while ((c = in_getc(S->in)) >= 0) {
            if (n + 2 > cap) {
                cap *= 2;
                all = (char *)mg_realloc(all, cap);
            }
            all[n++] = (char)c;
        }
    }
    all[n] = 0;
    *len = n;
    return all;
}

static bool contains(const char *line, size_t n, const char *pat, bool icase)
{
    size_t m = strlen(pat), i, j;
    if (!m) return true;
    for (i = 0; i + m <= n; i++) {
        for (j = 0; j < m; j++) {
            char a = line[i + j], b = pat[j];
            if (icase) {
                if (a >= 'A' && a <= 'Z') a = (char)(a - 'A' + 'a');
                if (b >= 'A' && b <= 'Z') b = (char)(b - 'A' + 'a');
            }
            if (a != b) break;
        }
        if (j == m) return true;
    }
    return false;
}

/* grep [-i] [-v] [-c] [-F] PATTERN [FILE]...: the pattern a string, as -F takes it. */
static int c_grep(sh *S, int argc, char **argv)
{
    bool icase = false, invert = false, count = false;
    const char *pat = NULL;
    int i, found = 0;
    size_t len, at = 0;
    char *all;
    for (i = 1; i < argc; i++) {
        if (argv[i][0] == '-' && argv[i][1] && !pat) {
            if (flag_in(argv[i], 'i')) icase = true;
            if (flag_in(argv[i], 'v')) invert = true;
            if (flag_in(argv[i], 'c')) count = true;
            continue;
        }
        if (!pat) {
            pat = argv[i];
            i++;
            break;
        }
    }
    if (!pat) {
        ERR("usage: grep [-icvF] PATTERN [FILE]...\n");
        return 2;
    }
    all = read_input(S, "grep", argc, argv, i, &len);
    while (at < len) {
        char *nl = (char *)memchr(all + at, '\n', len - at);
        size_t n = nl ? (size_t)(nl - (all + at)) : len - at;
        if (contains(all + at, n, pat, icase) != invert) {
            found++;
            if (!count) {
                adb_out_write(S->out, 1, all + at, n);
                OUT("\n");
            }
        }
        at += n + 1;
    }
    if (count) OUT("%d\n", found);
    free(all);
    return found ? 0 : 1;
}

static int c_wc(sh *S, int argc, char **argv)
{
    size_t len, i, lines = 0, words = 0;
    bool in_word = false;
    int first = 1;
    char *all;
    bool only_lines = argc > 1 && !strcmp(argv[1], "-l");
    if (only_lines) first = 2;
    all = read_input(S, "wc", argc, argv, first, &len);
    for (i = 0; i < len; i++) {
        char c = all[i];
        if (c == '\n') lines++;
        if (c == ' ' || c == '\n' || c == '\t' || c == '\r') in_word = false;
        else if (!in_word) {
            in_word = true;
            words++;
        }
    }
    free(all);
    if (only_lines) OUT("%u\n", (unsigned)lines);
    else OUT("%7u %7u %7u\n", (unsigned)lines, (unsigned)words, (unsigned)len);
    return 0;
}

static int c_head_tail(sh *S, int argc, char **argv)
{
    long want = 10;
    int first = 1;
    size_t len, at, n = 0, starts_cap = 0;
    size_t *starts = NULL;
    char *all;
    bool head = !strcmp(argv[0], "head");
    if (argc > 2 && !strcmp(argv[1], "-n")) {
        want = strtol(argv[2], NULL, 10);
        first = 3;
    } else if (argc > 1 && argv[1][0] == '-' && argv[1][1] >= '0' && argv[1][1] <= '9') {
        want = strtol(argv[1] + 1, NULL, 10);
        first = 2;
    }
    all = read_input(S, argv[0], argc, argv, first, &len);
    for (at = 0; at < len;) {
        char *nl = (char *)memchr(all + at, '\n', len - at);
        if (n == starts_cap) {
            starts_cap = starts_cap ? starts_cap * 2 : 256;
            starts = (size_t *)mg_realloc(starts, starts_cap * sizeof(size_t));
        }
        starts[n++] = at;
        at = nl ? (size_t)(nl - all) + 1 : len;
    }
    if (want < 0) want = 0;
    if (n) {
        size_t from = head ? 0 : (n > (size_t)want ? n - (size_t)want : 0);
        size_t to = head ? ((size_t)want < n ? (size_t)want : n) : n;
        if (from < to) adb_out_write(S->out, 1, all + starts[from], (to < n ? starts[to] : len) - starts[from]);
    }
    free(starts);
    free(all);
    return 0;
}

/* The phone's apps, from apps.txt (megler_run_config.apps_dir): package, launcher activity, label, version name, code. */
static void each_app(void (*fn)(const char *package, void *user), void *user)
{
    const char *dir = adb_options()->apps_dir, *own = own_package();
    bool own_seen = false;
    if (dir) {
        char *path = mg_sprintf("%s/apps.txt", dir), *line, *next;
        size_t size = 0;
        u8 *data = mg_file_read_all(path, &size);
        free(path);
        for (line = (char *)data; line && *line; line = next) {
            size_t n;
            next = strchr(line, '\n');
            if (next) *next++ = 0;
            n = strcspn(line, "\t\r");
            line[n] = 0;
            if (!n) continue;
            if (own && !strcmp(line, own)) own_seen = true;
            fn(line, user);
        }
        free(data);
    }
    if (own && !own_seen) fn(own, user);
}

typedef struct pm_list {
    sh *S;
    bool files;
    const char *filter;
    const char *find;
    bool found;
} pm_list;

static void pm_list_one(const char *package, void *user)
{
    pm_list *l = (pm_list *)user;
    sh *S = l->S;
    if (l->find) {
        if (!strcmp(package, l->find)) l->found = true;
        return;
    }
    if (l->filter && !strstr(package, l->filter)) return;
    if (l->files) OUT("package:/data/app/%s-1/base.apk=%s\n", package, package);
    else OUT("package:%s\n", package);
}

/* The version code apps.txt has for a package: its fifth field; -1 where the app is not there. */
static long listed_version(const char *apps_dir, const char *package)
{
    char *path = mg_sprintf("%s/apps.txt", apps_dir), *line, *next;
    size_t size = 0, n = strlen(package);
    u8 *data = mg_file_read_all(path, &size);
    long version = -1;
    free(path);
    for (line = (char *)data; line && *line && version < 0; line = next) {
        int field;
        const char *p = line;
        next = strchr(line, '\n');
        if (next) *next++ = 0;
        if (strncmp(line, package, n) || line[n] != '\t') continue;
        for (field = 0; field < 4 && p; field++) {
            p = strchr(p, '\t');
            if (p) p++;
        }
        version = p ? strtol(p, NULL, 10) : 0;
    }
    free(data);
    return version;
}

/*
 * pm install [-r -t -d -g] <file> (adb install pushes the APK to /data/local/tmp and asks for this, the device having no
 * `cmd`): the APK handed to Megler's installer as an app hands one, and the answer waited for as long as the installer
 * takes -- on Windows 10 Mobile it makes a package for the app (minutes), and Megler may ask the user first. "Success" once
 * the phone's apps (apps.txt) have it at the APK's version; "Failure [...]" with what the installer wrote of it.
 */
static int pm_install(sh *S, const char *arg)
{
    const mg_adbd_options *o = adb_options();
    char *h = host_or_say(S, "pm install", arg), *said = NULL, *name;
    mg_apk_info *info;
    u64 started = mg_time_realtime_ns(), now_ns = mg_time_monotonic_ns(), until = now_ns + 1200000000000ull, settled = now_ns + 10000000000ull;
    long was;
    int status = 1;
    if (!h) return 1;
    info = (mg_apk_info *)mg_alloc(sizeof(*info));
    name = strrchr(h, '/') ? strrchr(h, '/') + 1 : h;
    if (!mg_apk_read_info(h, info) || !info->package[0]) {
        OUT("Failure [INSTALL_FAILED_INVALID_APK: %s]\n", info->error[0] ? info->error : "not an APK");
    } else if (!o->install_apk || !o->apps_dir) {
        OUT("Failure [INSTALL_FAILED_INTERNAL_ERROR: Megler's installer cannot be reached from this process]\n");
    } else {
        was = listed_version(o->apps_dir, info->package);
        mg_info("adb: pm install of %s (%s, version %d), handed to Megler's installer", name, info->package, info->version_code);
        if (!o->install_apk(o->install_user, h, name)) {
            OUT("Failure [INSTALL_FAILED_ABORTED: Megler's installer did not take it]\n");
        } else {
            char *record = mg_sprintf("%s/installs/%s.txt", o->apps_dir, name);
            for (;;) {
                long now = listed_version(o->apps_dir, info->package);
                mg_stat st;
                /* (An APK of the version the phone has already changes nothing there: ten seconds with no failure said is its success.) */
                if (now >= info->version_code && (now != was || mg_time_monotonic_ns() > settled)) {
                    OUT("Success\n");
                    status = 0;
                    break;
                }
                if (mg_path_stat(record, &st, NULL) && st.mtime_ns >= (i64)started - 2000000000) {
                    size_t size = 0;
                    said = (char *)mg_file_read_all(record, &size);
                    if (said) {
                        /* "<when>\t<what>\t<why>": declined, incompatible, failed or busy. */
                        char *what = strchr(said, '\t'), *why = what ? strchr(what + 1, '\t') : NULL;
                        if (why) *why++ = 0;
                        if (why) why[strcspn(why, "\r\n")] = 0;
                        OUT("Failure [INSTALL_FAILED_%s: %s]\n", what ? (!strcmp(what + 1, "declined") ? "ABORTED" : !strcmp(what + 1, "incompatible")
                                                                         ? "NO_MATCHING_ABIS" : "INTERNAL_ERROR") : "INTERNAL_ERROR", why ? why : "");
                        break;
                    }
                }
                if (mg_time_monotonic_ns() > until) {
                    OUT("Failure [INSTALL_FAILED_INTERNAL_ERROR: no word from Megler's installer in twenty minutes]\n");
                    break;
                }
                if (adb_out_gone(S->out)) break;
                mg_sleep_ns(500000000ull);
            }
            free(record);
        }
    }
    mg_apk_info_free(info);
    free(info);
    free(said);
    free(h);
    return status;
}

static int c_pm(sh *S, int argc, char **argv)
{
    pm_list l;
    int i;
    memset(&l, 0, sizeof(l));
    l.S = S;
    if (argc > 2 && !strcmp(argv[1], "install")) {
        for (i = 2; i < argc - 1; i++) {
            /* -r -t -d -g, and those that take a word: what an install on Megler is, is the installer's. */
            if (!strcmp(argv[i], "-i") || !strcmp(argv[i], "--user") || !strcmp(argv[i], "--install-location") || !strcmp(argv[i], "-S")) i++;
        }
        return pm_install(S, argv[argc - 1]);
    }
    if (argc > 2 && !strcmp(argv[1], "list") && !strcmp(argv[2], "packages")) {
        for (i = 3; i < argc; i++) {
            if (argv[i][0] == '-') {
                if (flag_in(argv[i], 'f')) l.files = true;
            } else {
                l.filter = argv[i];
            }
        }
        each_app(pm_list_one, &l);
        return 0;
    }
    if (argc > 2 && !strcmp(argv[1], "path")) {
        l.find = argv[2];
        each_app(pm_list_one, &l);
        if (!l.found) return 1;
        OUT("package:/data/app/%s-1/base.apk\n", argv[2]);
        return 0;
    }
    ERR("pm %s: not in Megler's adb yet (docs/ADB.md, phase 2)\n", argc > 1 ? argv[1] : "");
    return 1;
}

static int c_later(sh *S, int argc, char **argv)
{
    (void)argc;
    ERR("%s: not in Megler's adb yet (docs/ADB.md, phase 2)\n", argv[0]);
    return 1;
}

static int c_logcat(sh *S, int argc, char **argv)
{
    /* (The daemon keeps the log's lines from when it begins; an app that asks with no daemon there has those from its first ask on.) */
    adb_log_start();
    return adb_logcat(S->out, argc, argv);
}

/* ip: an app's socket may not listen to the kernel's routes since Android 11, and iproute2 says so whatever it is asked for. */
static int c_ip(sh *S, int argc, char **argv)
{
    (void)argc;
    (void)argv;
    ERR("Cannot bind netlink socket: Permission denied\n");
    return 1;
}

/* mount: the table of /proc/mounts (bionic/mg_libc_io.c, mounts_text) as toybox says it. Nothing is mounted, or mounted anew ("-o remount,rw /system"): an app may not. */
static int c_mount(sh *S, int argc, char **argv)
{
    void *(*open_)(const char *, const char *) = (void *(*)(const char *, const char *))mg_bionic_find("setmntent");
    char **(*next)(void *, char **, char *, int) = (char **(*)(void *, char **, char *, int))mg_bionic_find("getmntent_r");
    int (*close_)(void *) = (int (*)(void *))mg_bionic_find("endmntent");
    char *e[8], line[512];
    const char *type = NULL;
    void *f;
    int i;
    for (i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "-t") && i + 1 < argc) type = argv[++i];
        else {
            ERR("mount: Operation not permitted\n");
            return 1;
        }
    }
    if (!open_ || !next || !close_ || !(f = open_("/proc/mounts", "r"))) {
        ERR("mount: /proc/mounts: No such file or directory\n");
        return 1;
    }
    while (next(f, e, line, sizeof(line)))
        if (!type || !strcmp(type, e[2])) OUT("%s on %s type %s (%s)\n", e[0], e[1], e[2], e[3]);
    close_(f);
    return 0;
}

/* chmod: MODE is octal, or +x, u+w, go-r and the like; of a file's bits its write bits alone are kept here (the layer's chmod). */
static int c_chmod(sh *S, int argc, char **argv)
{
    typedef int (*chmod_fn)(const char *, unsigned);
    chmod_fn chmod_ = (chmod_fn)mg_bionic_find("chmod");
    int i = 1, status = 0;
    unsigned mode = 0;
    const char *m;
    while (i < argc && (!strcmp(argv[i], "-R") || !strcmp(argv[i], "-f") || !strcmp(argv[i], "-v"))) i++;
    if (i + 1 >= argc) {
        ERR("chmod: Needs 2 arguments\n");
        return 1;
    }
    m = argv[i++];
    if (m[0] >= '0' && m[0] <= '7') {
        for (; *m >= '0' && *m <= '7'; m++) mode = mode << 3 | (unsigned)(*m - '0');
    } else {
        mode = strstr(m, "-w") ? 0555 : 0755;
    }
    for (; i < argc; i++) {
        char *g = full(S, argv[i]);
        if (!chmod_ || chmod_(g, mode) != 0) {
            ERR("chmod: %s: No such file or directory\n", argv[i]);
            status = 1;
        }
        free(g);
    }
    return status;
}

/* file: what an ELF file is, as toybox says it, and of anything else no more than whether it is there. */
static int c_file(sh *S, int argc, char **argv)
{
    int i;
    for (i = 1; i < argc; i++) {
        char *g = full(S, argv[i]), *h = adb_host_path(g);
        mg_file *f = NULL;
        mg_stat st;
        u8 e[20];
        int err = 0;
        if (argv[i][0] == '-') {
            /* (-b, -h, -L, -s) */
        } else if (h && mg_path_stat(h, &st, &err) && st.is_dir) {
            OUT("%s: directory\n", argv[i]);
        } else if (!h || !(f = mg_file_open(h, MG_O_READ, &err))) {
            OUT("%s: cannot open\n", argv[i]);
        } else if (mg_file_read(f, e, sizeof(e), &err) == (i64)sizeof(e) && !memcmp(e, "\177ELF", 4)) {
            const int type = e[16], m = e[18] | e[19] << 8;
            OUT("%s: ELF %s, %s-bit LSB %s, dynamic (/system/bin/linker%s), for Android %s\n", argv[i], type == 3 ? "shared object" : type == 2 ? "executable" : "relocatable",
                e[4] == 2 ? "64" : "32", m == 40 ? "arm" : m == 183 ? "arm64" : m == 62 ? "x86-64" : m == 3 ? "386" : "unknown arch", e[4] == 2 ? "64" : "",
                prop_or("ro.build.version.sdk", "34"));
        } else {
            OUT("%s: %s\n", argv[i], st.size ? "data" : "empty");
        }
        if (f) mg_file_close(f);
        free(g);
        free(h);
    }
    return 0;
}

static int c_kill(sh *S, int argc, char **argv)
{
    typedef int (*kill_fn)(int, int);
    kill_fn kill_ = (kill_fn)mg_bionic_find("kill");
    int i = 1, sig = 15, status = argc > 1 ? 0 : 1;
    if (argc > 1 && !strcmp(argv[1], "-l")) {
        OUT("HUP INT QUIT ILL TRAP ABRT BUS FPE KILL USR1 SEGV USR2 PIPE ALRM TERM\n");
        return 0;
    }
    if (argc > 2 && !strcmp(argv[1], "-s")) {
        sig = atoi(argv[2]);
        i = 3;
    } else if (argc > 2 && argv[1][0] == '-') {
        sig = !strcmp(argv[1], "-KILL") ? 9 : atoi(argv[1] + 1);
        i = 2;
    }
    for (; i < argc; i++)
        if (!kill_ || kill_(atoi(argv[i]), sig) != 0) {
            ERR("kill: bad pid '%s': No such process\n", argv[i]);
            status = 1;
        }
    return status;
}

/*
 * ping: echo requests to a host and its answers, as Android's says them, for an app that looks so whether there is a network
 * ("ping -c 1 8.8.8.8", its exit status 0 when anything came back). By the ICMP socket the C library here gives a program
 * without privileges; where Windows gives an app none (a desktop's app container), what is asked of the host is a connection
 * to its port 443, 80 or 53, and a host that answers it, be it with a refusal, is there.
 */
typedef struct ping_net {
    int (*socket_)(int, int, int);
    int (*close_)(int);
    int (*connect_)(int, const void *, u32);
    int (*poll_)(void *, unsigned, int);
    int (*fcntl_)(int, int, uintptr_t);
    int (*getsockopt_)(int, int, int, void *, u32 *);
    long (*sendto_)(int, const void *, size_t, int, const void *, u32);
    long (*recv_)(int, void *, size_t, int);
} ping_net;

/* One readable (or writable) descriptor waited for, `ms` at the most. */
static bool ping_ready(const ping_net *N, int fd, int events, int ms)
{
    struct { int fd; short events, revents; } p;
    p.fd = fd;
    p.events = (short)events;
    p.revents = 0;
    return N->poll_(&p, 1, ms) == 1 && p.revents;
}

/* Milliseconds until the host answered echo request `seq` of `size` bytes, or -1. */
static double ping_echo(const ping_net *N, int fd, bool six, const u8 *sa, u32 sa_len, int seq, int size, int wait_ms)
{
    u8 *pk = (u8 *)mg_alloc((size_t)size + 8), back[1500];
    const u64 at = mg_time_monotonic_ns();
    double took = -1;
    memset(pk, 0, (size_t)size + 8);
    pk[0] = six ? 128 : 8;
    pk[6] = (u8)(seq >> 8);
    pk[7] = (u8)seq;
    if (N->sendto_(fd, pk, (size_t)size + 8, 0, sa, sa_len) > 0) {
        for (;;) {
            const int left = wait_ms - (int)((mg_time_monotonic_ns() - at) / 1000000);
            long n;
            if (left <= 0 || !ping_ready(N, fd, 1 /* POLLIN */, left)) break;
            n = N->recv_(fd, back, sizeof(back), 0);
            if (n < 8) break;
            if (back[0] == (six ? 129 : 0) && back[6] == pk[6] && back[7] == pk[7]) {
                took = (double)(mg_time_monotonic_ns() - at) / 1e6;
                break;
            }
        }
    }
    free(pk);
    return took;
}

/* The same by a connection asked for. */
static double ping_connect(const ping_net *N, bool six, u8 *sa, u32 sa_len, int *port, int wait_ms)
{
    static const int ports[] = { 443, 80, 53 };
    size_t k;
    for (k = 0; k < MG_COUNT(ports); k++) {
        const u64 at = mg_time_monotonic_ns();
        int fd, e = 0;
        u32 len = sizeof(e);
        if (*port && *port != ports[k]) continue;
        fd = N->socket_(six ? 10 : 2, 1, 0);
        if (fd < 0) return -1;
        sa[2] = (u8)(ports[k] >> 8);
        sa[3] = (u8)ports[k];
        N->fcntl_(fd, 4 /* F_SETFL */, 04000 /* O_NONBLOCK */);
        if (N->connect_(fd, sa, sa_len) != 0) {
            e = *mg_errno_ptr();
            if (e == 115 /* EINPROGRESS */) e = !ping_ready(N, fd, 4 /* POLLOUT */, wait_ms) ? 110 : N->getsockopt_(fd, 1, 4 /* SO_ERROR */, &e, &len) == 0 ? e : 5;
        }
        N->close_(fd);
        if (e == 0 || e == 111 /* ECONNREFUSED */) {
            *port = ports[k];
            return (double)(mg_time_monotonic_ns() - at) / 1e6;
        }
        if (e != 110) return -1;                 /* (no way to it: the other ports have none either) */
    }
    return -1;
}

static int c_ping(sh *S, int argc, char **argv)
{
    typedef int (*lookup_fn)(const char *, const char *, const void *, void **);
    typedef void (*free_fn)(void *);
    typedef const char *(*ntop_fn)(int, const void *, char *, u32);
    lookup_fn lookup = (lookup_fn)mg_bionic_find("getaddrinfo");
    free_fn drop = (free_fn)mg_bionic_find("freeaddrinfo");
    ntop_fn ntop = (ntop_fn)mg_bionic_find("inet_ntop");
    /* (bionic's addrinfo: flags, family, type, protocol, the address's length, the name, the address, the next.) */
    struct { int flags, family, type, protocol; u32 len; char *name; u8 *sa; void *next; } hints, *found = NULL;
    ping_net N;
    const char *host = NULL;
    char ip[64] = "?";
    u8 sa[28];
    int i, count = 0, size = 56, wait_ms = 10000, port = 0, fd, sent = 0, got = 0, family = strstr(argv[0], "6") ? 10 : 0;
    double least = 0, most = 0, sum = 0, every = 1, deadline = 0;
    u32 sa_len;
    bool quiet = false, six;
    u64 start;
    for (i = 1; i < argc; i++) {
        const char *a = argv[i], *v;
        if (a[0] != '-' || !a[1]) {
            host = a;
            continue;
        }
        if (strchr("cswWitIlMpQST", a[1])) {
            v = a[2] ? a + 2 : i + 1 < argc ? argv[++i] : "";
            if (a[1] == 'c') count = atoi(v);
            else if (a[1] == 's') size = atoi(v) < 0 ? 0 : atoi(v) > 1400 ? 1400 : atoi(v);
            else if (a[1] == 'W') wait_ms = (int)(atof(v) * 1000);
            else if (a[1] == 'w') deadline = atof(v);
            else if (a[1] == 'i') every = atof(v) < 0.2 ? 0.2 : atof(v);
        } else {
            if (strchr(a, 'q')) quiet = true;
            if (strchr(a, '6')) family = 10;
            if (strchr(a, '4')) family = 2;
        }
    }
    if (!host) {
        ERR("usage: ping [-46nq] [-c count] [-i interval] [-s size] [-W timeout] [-w deadline] destination\n");
        return 2;
    }
    if (wait_ms <= 0) wait_ms = 10000;
    N.socket_ = (int (*)(int, int, int))mg_bionic_find("socket");
    N.close_ = (int (*)(int))mg_bionic_find("close");
    N.connect_ = (int (*)(int, const void *, u32))mg_bionic_find("connect");
    N.poll_ = (int (*)(void *, unsigned, int))mg_bionic_find("poll");
    N.fcntl_ = (int (*)(int, int, uintptr_t))mg_bionic_find("fcntl");
    N.getsockopt_ = (int (*)(int, int, int, void *, u32 *))mg_bionic_find("getsockopt");
    N.sendto_ = (long (*)(int, const void *, size_t, int, const void *, u32))mg_bionic_find("sendto");
    N.recv_ = (long (*)(int, void *, size_t, int))mg_bionic_find("recv");
    memset(&hints, 0, sizeof(hints));
    hints.family = family;
    hints.type = 1;
    if (!lookup || lookup(host, NULL, &hints, (void **)&found) != 0 || !found || found->len > sizeof(sa)) {
        ERR("ping: unknown host %s\n", host);
        return 2;
    }
    sa_len = found->len;
    memcpy(sa, found->sa, sa_len);
    six = found->family == 10;
    if (ntop) ntop(found->family, sa + (six ? 8 : 4), ip, sizeof(ip));
    drop(found);
    fd = N.socket_(six ? 10 : 2, 2, six ? 58 : 1);
    OUT("PING %s (%s) %d(%d) bytes of data.\n", host, ip, size, size + 28);
    start = mg_time_monotonic_ns();
    while ((!count || sent < count) && !adb_out_gone(S->out)) {
        double ms;
        if (deadline && (double)(mg_time_monotonic_ns() - start) / 1e9 >= deadline) break;
        if (sent) mg_sleep_ns((u64)(every * 1e9));
        sent++;
        ms = fd >= 0 ? ping_echo(&N, fd, six, sa, sa_len, sent, size, wait_ms) : ping_connect(&N, six, sa, sa_len, &port, wait_ms);
        if (ms < 0) continue;
        got++;
        sum += ms;
        if (got == 1 || ms < least) least = ms;
        if (got == 1 || ms > most) most = ms;
        if (!quiet) OUT("%d bytes from %s: icmp_seq=%d ttl=64 time=%.1f ms\n", size + 8, ip, sent, ms);
    }
    if (fd >= 0) N.close_(fd);
    OUT("\n--- %s ping statistics ---\n%d packets transmitted, %d received, %d%% packet loss, time %dms\n", host, sent, got, sent ? (sent - got) * 100 / sent : 0,
        (int)((mg_time_monotonic_ns() - start) / 1000000));
    if (got) OUT("rtt min/avg/max/mdev = %.3f/%.3f/%.3f/%.3f ms\n", least, sum / got, most, (most - least) / 2);
    return got ? 0 : 1;
}

static int c_toybox(sh *S, int argc, char **argv);
static int c_true(sh *S, int argc, char **argv) { (void)S; (void)argc; (void)argv; return 0; }
static int c_false(sh *S, int argc, char **argv) { (void)S; (void)argc; (void)argv; return 1; }

static int c_exit(sh *S, int argc, char **argv)
{
    S->exit_asked = true;
    return argc > 1 ? atoi(argv[1]) : S->status;
}

static int c_which(sh *S, int argc, char **argv);
static int c_help(sh *S, int argc, char **argv);

typedef struct command {
    const char *name;
    int (*fn)(sh *S, int argc, char **argv);
} command;

static const command k_commands[] = {
    { "am", c_later },        { "cat", c_cat },       { "cd", c_cd },           { "chmod", c_chmod },   { "cmd", c_later },
    { "date", c_date },       { "dumpsys", c_later }, { "echo", c_echo },       { "exit", c_exit },     { "false", c_false },
    { "file", c_file },       { "getprop", c_getprop }, { "grep", c_grep },     { "head", c_head_tail }, { "help", c_help },
    { "id", c_id },           { "input", c_later },   { "ip", c_ip },           { "kill", c_kill },     { "logcat", c_logcat },
    { "ls", c_ls },           { "mkdir", c_mkdir },   { "mount", c_mount },     { "mv", c_mv },         { "pidof", c_pidof },   { "ping", c_ping },
    { "ping6", c_ping },      { "pm", c_pm },         { "ps", c_ps },           { "pwd", c_pwd },       { "rm", c_rm },
    { "rmdir", c_rm },        { "toybox", c_toybox },
    { "run-as", c_later },    { "screencap", c_later }, { "setprop", c_setprop }, { "sleep", c_sleep }, { "tail", c_head_tail },
    { "touch", c_touch },     { "true", c_true },     { "uname", c_uname },     { "wc", c_wc },         { "which", c_which },
    { "whoami", c_id },
};

static const command *find_command(const char *name)
{
    size_t i;
    const char *base = strrchr(name, '/');
    if (base) name = base + 1;
    for (i = 0; i < MG_COUNT(k_commands); i++)
        if (!strcmp(k_commands[i].name, name)) return &k_commands[i];
    return NULL;
}

/* Whether Android has a program of that name below /system/bin that is done here: the shell, and its commands but for its own words. */
static bool is_program(const char *name)
{
    const command *c = strchr(name, '/') ? NULL : find_command(name);
    if (!strcmp(name, "sh")) return true;
    return c && c->fn != c_later && strcmp(name, "cd") && strcmp(name, "exit") && strcmp(name, "help");
}

/* toybox ls -l: the command by its second word; toybox alone, what there is. */
static int c_toybox(sh *S, int argc, char **argv)
{
    const command *c = argc > 1 ? find_command(argv[1]) : NULL;
    if (argc < 2) return c_help(S, argc, argv);
    if (c && c->fn != c_toybox) return c->fn(S, argc - 1, argv + 1);
    ERR("toybox: Unknown command %s (see \"toybox --help\")\n", argv[1]);
    return 127;
}

static int c_which(sh *S, int argc, char **argv)
{
    int i, status = 0;
    for (i = 1; i < argc; i++) {
        if (is_program(argv[i])) OUT("/system/bin/%s\n", argv[i]);
        else status = 1;
    }
    return status;
}

static int c_help(sh *S, int argc, char **argv)
{
    size_t i;
    (void)argc;
    (void)argv;
    OUT("Megler's adb shell: its own commands, run in the app's process (docs/ADB.md):\n");
    for (i = 0; i < MG_COUNT(k_commands); i++) OUT("%s%s", k_commands[i].name, i + 1 < MG_COUNT(k_commands) ? " " : "\n");
    return 0;
}

/* ------------------------------------------------------------------------------------------------------ the line */

enum { T_WORD, T_SEMI, T_AND, T_OR, T_PIPE, T_GT, T_GTGT, T_ERR_GT, T_ERR_OUT, T_LT, T_END };

typedef struct token {
    int kind;
    char *word;
} token;

typedef struct tokens {
    token *v;
    int n, cap;
} tokens;

static void tok_add(tokens *t, int kind, char *word)
{
    if (t->n == t->cap) {
        t->cap = t->cap ? t->cap * 2 : 32;
        t->v = (token *)mg_realloc(t->v, (size_t)t->cap * sizeof(token));
    }
    t->v[t->n].kind = kind;
    t->v[t->n].word = word;
    t->n++;
}

/* Where a word has $?: the status of the command before the one it is a word of, put in as that command is run. */
#define STATUS_MARK '\001'

/*
 * $NAME or ${NAME} at `p` (after the '$'): the app's environment's value, "" for one it has not; *end past the name. NULL where no name
 * follows (a '$' by itself). Only as a word's part: it is not split into words again.
 */
static const char *variable(const char *p, const char **end)
{
    char *(*getenv_)(const char *) = (char *(*)(const char *))mg_bionic_find("getenv");
    const bool braced = *p == '{';
    char name[128];
    size_t n = 0;
    const char *v;
    if (braced) p++;
    while (((*p >= 'A' && *p <= 'Z') || (*p >= 'a' && *p <= 'z') || *p == '_' || (n && *p >= '0' && *p <= '9')) && n + 1 < sizeof(name)) name[n++] = *p++;
    if (!n || (braced && *p != '}')) return NULL;
    name[n] = 0;
    *end = braced ? p + 1 : p;
    v = getenv_ ? getenv_(name) : NULL;
    return v ? v : "";
}

/* `v` put at the end of the word `*w` of *n bytes, which has room for *cap, the rest of the line still to come among them. */
static void word_add(char **w, size_t *n, size_t *cap, const char *v)
{
    const size_t k = strlen(v);
    *cap += k;
    *w = (char *)mg_realloc(*w, *cap);
    memcpy(*w + *n, v, k);
    *n += k;
}

/* The line into words and operators, as sh quotes: '...' as it is, "..." with \ before " \ $ `, \ outside quotes. */
static bool tokenize(const char *line, tokens *t, const char **why)
{
    const char *p = line;
    for (;;) {
        char *w;
        const char *v, *after = p;
        size_t n = 0, cap;
        bool any = false;
        while (*p == ' ' || *p == '\t' || *p == '\r') p++;
        if (*p == '#')
            while (*p && *p != '\n') p++;
        if (!*p) break;
        if (p[0] == ';' || p[0] == '\n') { tok_add(t, T_SEMI, NULL); p++; continue; }
        if (p[0] == '&' && p[1] == '&') { tok_add(t, T_AND, NULL); p += 2; continue; }
        if (p[0] == '|' && p[1] == '|') { tok_add(t, T_OR, NULL); p += 2; continue; }
        if (p[0] == '|') { tok_add(t, T_PIPE, NULL); p++; continue; }
        if (p[0] == '2' && p[1] == '>' && p[2] == '&' && p[3] == '1') { tok_add(t, T_ERR_OUT, NULL); p += 4; continue; }
        if (p[0] == '2' && p[1] == '>') { tok_add(t, T_ERR_GT, NULL); p += 2; if (*p == '>') p++; continue; }
        if (p[0] == '>' && p[1] == '>') { tok_add(t, T_GTGT, NULL); p += 2; continue; }
        if (p[0] == '>') { tok_add(t, T_GT, NULL); p++; if (*p == '&') p++; continue; }
        if (p[0] == '<') { tok_add(t, T_LT, NULL); p++; continue; }
        if (p[0] == '&') { p++; continue; }           /* (no background here: run in the foreground) */
        cap = strlen(p) + 16;
        w = (char *)mg_alloc(cap);
        while (*p && !strchr(" \t\r\n;&|<>", *p)) {
            any = true;
            if (*p == '\'') {
                const char *e = strchr(p + 1, '\'');
                if (!e) { *why = "unterminated '"; free(w); return false; }
                memcpy(w + n, p + 1, (size_t)(e - p - 1));
                n += (size_t)(e - p - 1);
                p = e + 1;
            } else if (*p == '"') {
                p++;
                while (*p && *p != '"') {
                    if (*p == '\\' && p[1] && strchr("\"\\$`", p[1])) {
                        w[n++] = p[1];
                        p += 2;
                        continue;
                    }
                    if (*p == '$' && p[1] == '?') {
                        w[n++] = STATUS_MARK;
                        p += 2;
                        continue;
                    }
                    if (*p == '$' && (v = variable(p + 1, &after)) != NULL) {
                        word_add(&w, &n, &cap, v);
                        p = after;
                        continue;
                    }
                    w[n++] = *p++;
                }
                if (*p != '"') { *why = "unterminated \""; free(w); return false; }
                p++;
            } else if (*p == '\\' && p[1]) {
                w[n++] = p[1];
                p += 2;
            } else if (*p == '$' && p[1] == '?') {
                w[n++] = STATUS_MARK;
                p += 2;
            } else if (*p == '$' && (v = variable(p + 1, &after)) != NULL) {
                word_add(&w, &n, &cap, v);
                p = after;
            } else {
                w[n++] = *p++;
            }
        }
        w[n] = 0;
        if (any) tok_add(t, T_WORD, w);
        else free(w);
    }
    return true;
}

static bool is_assignment(const char *w)
{
    const char *eq = strchr(w, '=');
    const char *c;
    if (!eq || eq == w) return false;
    for (c = w; c < eq; c++)
        if (!((*c >= 'A' && *c <= 'Z') || (*c >= 'a' && *c <= 'z') || (*c >= '0' && *c <= '9') || *c == '_')) return false;
    return true;
}

/*
 * A program of the app's own by its path ("./ffmpeg -i ..."), as exec runs one: in a process of its own, a fork's, with what it
 * writes read here, for the pipe or the file it goes to. Its exit status; -1 where the path is no program that can be run.
 */
static int run_program(sh *S, char **argv)
{
    int (*pipe2_)(int *, int) = (int (*)(int *, int))mg_bionic_find("pipe2");
    int (*dup2_)(int, int) = (int (*)(int, int))mg_bionic_find("dup2");
    int (*chdir_)(const char *) = (int (*)(const char *))mg_bionic_find("chdir");
    int (*waitpid_)(int, int *, int) = (int (*)(int, int *, int))mg_bionic_find("waitpid");
    char *g = full(S, argv[0]), buf[4096];
    int fds[2], pid, st = 0;
    i32 n;
    if (mg_proc_exec_check(g, "sh") != 0 || pipe2_(fds, 02000000 /* O_CLOEXEC */) != 0) {
        free(g);
        return -1;
    }
    pid = mg_proc_fork(17 /* SIGCHLD */, NULL, NULL, "sh");
    if (pid == 0) {
        if (S->in && S->in->of_fd && S->in->fd >= 0) dup2_(S->in->fd, 0);
        dup2_(fds[1], 1);
        dup2_(fds[1], 2);
        chdir_(S->cwd);
        mg_proc_exec(g, argv, *(char ***)mg_bionic_find("environ"), "sh");
        ((void (*)(int))mg_bionic_find("_exit"))(127);
    }
    mg_fd_close(fds[1]);
    while (pid > 0 && (n = mg_fd_read(fds[0], buf, sizeof(buf))) > 0)
        if (!adb_out_write(S->out, 1, buf, (size_t)n)) break;
    mg_fd_close(fds[0]);
    free(g);
    if (pid < 0) return -1;
    while (waitpid_(pid, &st, 0) < 0)
        if (*mg_errno_ptr() != GE_INTR) return 127;
    return (st & 0x7f) ? 128 + (st & 0x7f) : st >> 8 & 255;
}

/* One command of a pipe: its words [from, to) of the tokens, its input and its output. */
static int run_simple(sh *S, tokens *t, int from, int to, adb_in *in, adb_out *out)
{
    char **argv = (char **)mg_alloc(sizeof(char *) * (size_t)(to - from + 1));
    int argc = 0, i, status;
    const char *redirect = NULL, *err_redirect = NULL;
    bool append = false, err_to_out = false;
    adb_out buf, *was_out = S->out;
    adb_in *was_in = S->in, file_in;
    char *in_data = NULL;
    const command *cmd;
    for (i = from; i < to; i++) {
        int k = t->v[i].kind;
        if ((k == T_GT || k == T_GTGT || k == T_ERR_GT || k == T_LT) && i + 1 < to && t->v[i + 1].kind == T_WORD) {
            if (k == T_ERR_GT) err_redirect = t->v[i + 1].word;
            else if (k == T_LT) {
                char *g = full(S, t->v[i + 1].word), *h = adb_host_path(g);
                size_t size = 0;
                in_data = h ? (char *)mg_file_read_all(h, &size) : NULL;
                memset(&file_in, 0, sizeof(file_in));
                file_in.buf = in_data ? in_data : "";
                file_in.n = in_data ? size : 0;
                in = &file_in;
                free(g);
                free(h);
            } else {
                redirect = t->v[i + 1].word;
                append = k == T_GTGT;
            }
            i++;
        } else if (k == T_ERR_OUT) {
            err_to_out = true;
        } else if (k == T_WORD) {
            if (strchr(t->v[i].word, STATUS_MARK)) {
                /* $? now, as the command before this one left it. */
                const char *w = t->v[i].word;
                char *x = (char *)mg_alloc(strlen(w) * 12 + 1), *o = x;
                for (; *w; w++) {
                    if (*w == STATUS_MARK) o += sprintf(o, "%d", S->status);
                    else *o++ = *w;
                }
                *o = 0;
                free(t->v[i].word);
                t->v[i].word = x;
            }
            argv[argc++] = t->v[i].word;
        }
    }
    argv[argc] = NULL;
    /* Assignments, `export`, `exec`: taken and forgotten, the rest run. */
    i = 0;
    while (i < argc && is_assignment(argv[i])) i++;
    if (i < argc && !strcmp(argv[i], "export")) {
        free(argv);
        free(in_data);
        return 0;
    }
    if (i < argc && !strcmp(argv[i], "exec")) i++;
    if (i >= argc) {
        free(argv);
        free(in_data);
        return 0;
    }
    memset(&buf, 0, sizeof(buf));
    buf.mode = OUT_BUF;
    buf.err_to = err_redirect && !strcmp(err_redirect, "/dev/null") ? NULL : out;
    buf.err_to_out = err_to_out;
    if (redirect || err_to_out || err_redirect) S->out = &buf;
    else S->out = out;
    S->in = in;
    cmd = find_command(argv[i]);
    if (cmd) {
        status = cmd->fn(S, argc - i, argv + i);
    } else if (strchr(argv[i], '/') && (status = run_program(S, argv + i)) >= 0) {
        /* (a program of the app's own) */
    } else {
        adb_out_printf(S->out, 2, "/system/bin/sh: %s: inaccessible or not found\n", argv[i]);
        status = 127;
    }
    S->out = was_out;
    S->in = was_in;
    if (redirect) {
        if (!strcmp(redirect, "/dev/null")) {
            /* nothing */
        } else {
            char *g = full(S, redirect), *h = adb_host_path(g);
            mg_file *f;
            int err = 0;
            if (h && (f = mg_file_open(h, MG_O_WRITE | MG_O_CREATE | (append ? MG_O_APPEND : MG_O_TRUNC), &err))) {
                if (append) mg_file_seek(f, 0, 2, &err);
                if (buf.n) mg_file_write(f, buf.buf, buf.n, &err);
                mg_file_close(f);
            } else {
                adb_out_printf(out, 2, "/system/bin/sh: %s: %s\n", redirect, adb_strerror(h ? adb_errno_of(err) : 2));
                status = 1;
            }
            free(g);
            free(h);
        }
    } else if (buf.n) {
        /* (What was kept because its errors go another way: until 2026-12-27 `ls x 2>&1` and `ls 2>/dev/null` said nothing at all.) */
        adb_out_write(out, 1, buf.buf, buf.n);
    }
    free(buf.buf);
    free(argv);
    free(in_data);
    return status;
}

/* A pipe: each command's output the next one's input, whole. */
static int run_pipe(sh *S, tokens *t, int from, int to)
{
    int start = from, i, status = 0;
    adb_out carry;
    adb_in pin;
    bool have = false;
    memset(&carry, 0, sizeof(carry));
    for (i = from; i <= to; i++) {
        if (i < to && t->v[i].kind != T_PIPE) continue;
        if (i == to) {
            adb_in *in = S->in;
            if (have) {
                memset(&pin, 0, sizeof(pin));
                pin.buf = carry.buf ? carry.buf : "";
                pin.n = carry.n;
                in = &pin;
            }
            status = run_simple(S, t, start, i, in, S->out);
        } else {
            adb_out next;
            adb_in *in = S->in;
            memset(&next, 0, sizeof(next));
            next.mode = OUT_BUF;
            next.err_to = S->out;
            if (have) {
                memset(&pin, 0, sizeof(pin));
                pin.buf = carry.buf ? carry.buf : "";
                pin.n = carry.n;
                in = &pin;
            }
            run_simple(S, t, start, i, in, &next);
            free(carry.buf);
            carry = next;
            have = true;
            start = i + 1;
        }
    }
    free(carry.buf);
    return status;
}

static int run_line(sh *S, const char *line)
{
    tokens t;
    const char *why = NULL;
    int i, start = 0, op = T_SEMI;
    memset(&t, 0, sizeof(t));
    if (!tokenize(line, &t, &why)) {
        adb_out_printf(S->out, 2, "/system/bin/sh: syntax error: %s\n", why);
        S->status = 2;
    } else {
        for (i = 0; i <= t.n && !S->exit_asked; i++) {
            int k = i < t.n ? t.v[i].kind : T_END;
            if (k != T_SEMI && k != T_AND && k != T_OR && k != T_END) continue;
            if (i > start && (op == T_SEMI || (op == T_AND && S->status == 0) || (op == T_OR && S->status != 0))) S->status = run_pipe(S, &t, start, i);
            op = k;
            start = i + 1;
            if (adb_out_gone(S->out)) break;
        }
    }
    for (i = 0; i < t.n; i++) free(t.v[i].word);
    free(t.v);
    return S->status;
}

/* ------------------------------------------------------------------------------------------------------ interactive */

static void prompt(sh *S)
{
    adb_out_printf(S->out, 1, "%s:%s $ ", prop_or("ro.product.device", "megler"), S->cwd);
}

static void interactive(sh *S, bool echo)
{
    char line[4096];
    size_t n = 0;
    if (echo) prompt(S);
    for (;;) {
        int c = in_getc(S->in);
        if (c < 0) break;
        if (c == '\r' || c == '\n') {
            if (echo) adb_out_write(S->out, 1, "\n", 1);
            line[n] = 0;
            run_line(S, line);
            n = 0;
            if (S->exit_asked || adb_out_gone(S->out)) break;
            if (echo) prompt(S);
        } else if (c == 3) {             /* Ctrl-C: the line goes */
            if (echo) adb_out_write(S->out, 1, "^C\n", 3);
            n = 0;
            if (echo) prompt(S);
        } else if (c == 4) {             /* Ctrl-D on an empty line: the end */
            if (!n) break;
        } else if (c == 127 || c == 8) {
            if (n) {
                n--;
                if (echo) adb_out_write(S->out, 1, "\b \b", 3);
            }
        } else if (c == 27) {
            /* An escape sequence (the arrows): read past it, no history here. */
            int d = in_getc(S->in);
            if (d == '[' || d == 'O')
                while ((d = in_getc(S->in)) >= 0 && !(d >= '@' && d <= '~')) {}
        } else if (n + 1 < sizeof(line) && (c >= 32 || c == '\t')) {
            line[n++] = (char)c;
            if (echo) {
                char ch = (char)c;
                adb_out_write(S->out, 1, &ch, 1);
            }
        }
    }
}

void adb_service_shell(adb_stream *s, const char *name)
{
    sh S;
    adb_out out;
    adb_in in;
    const char *cmd = strchr(name, ':');
    bool v2 = false, pty = false;
    memset(&S, 0, sizeof(S));
    memset(&out, 0, sizeof(out));
    memset(&in, 0, sizeof(in));
    cmd = cmd ? cmd + 1 : "";
    if (!strncmp(name, "shell,", 6)) {
        /* shell,v2,TERM=xterm-256color,pty:  or  shell,v2,raw:ls -l */
        const char *args = name + 5, *end = strchr(name, ':');
        size_t n = end ? (size_t)(end - args) : strlen(args);
        char *a = (char *)mg_alloc(n + 1);
        memcpy(a, args, n);
        a[n] = 0;
        v2 = strstr(a, ",v2") != NULL;
        pty = strstr(a, ",pty") != NULL || (!strstr(a, ",raw") && !cmd[0]);
        free(a);
    } else if (!strncmp(name, "shell:", 6)) {
        pty = !cmd[0];
    }
    out.mode = v2 ? OUT_V2 : OUT_RAW;
    out.s = s;
    out.pty = pty;
    in.s = s;
    in.v2 = v2;
    S.out = &out;
    S.in = &in;
    mg_strlcpy(S.cwd, "/", sizeof(S.cwd));
    if (cmd[0]) run_line(&S, cmd);
    else interactive(&S, pty);
    if (v2 && !out.gone) {
        u8 code = (u8)S.status;
        packet(&out, 3, &code, 1);
    }
}

/* ------------------------------------------------------------------------------------------------------ for the app itself (mg_sh.h) */

#define SH_TASKS 64
#define SH_PID_BASE 18000

typedef struct sh_task {
    int pid;                           /* 0: free */
    bool ended;
    volatile i32 killed;               /* the signal it was ended with */
    int status;                        /* once ended, as waitpid has it */
    char **argv;
    char cwd[512];
    int in, out, err;
} sh_task;

static sh_task g_tasks[SH_TASKS];
static mg_lock g_tasks_lock = MG_LOCK_INIT;
static mg_cond g_tasks_ended;
static bool g_tasks_ready;
static int g_next_pid = SH_PID_BASE;

bool mg_sh_has(const char *prog)
{
    static const char *const dirs[] = { "/system/bin/", "/bin/" };
    const char *name = prog;
    size_t i;
    if (!prog || !prog[0] || mg_flag_kept("no-shell")) return false;
    if (strchr(prog, '/')) {
        for (i = 0; i < MG_COUNT(dirs); i++)
            if (!strncmp(prog, dirs[i], strlen(dirs[i]))) break;
        if (i == MG_COUNT(dirs)) return false;
        name = prog + strlen(dirs[i]);
        if (strchr(name, '/')) return false;
    }
    return is_program(name);
}

/* A script's lines, or those that come in on standard input, one after the other: sh with no -c. */
static void run_lines(sh *S)
{
    size_t n = 0, cap = 256;
    char *line = (char *)mg_alloc(cap);
    int c;
    do {
        c = in_getc(S->in);
        if (c >= 0 && c != '\n') {
            if (n + 1 == cap) line = (char *)mg_realloc(line, cap *= 2);
            line[n++] = (char)c;
            continue;
        }
        line[n] = 0;
        if (n) run_line(S, line);
        n = 0;
    } while (c >= 0 && !S->exit_asked && !adb_out_gone(S->out));
    free(line);
}

static int sh_run(char *const *argv, int in, int out, int err, const char *cwd, volatile i32 *killed)
{
    sh *S = (sh *)mg_alloc(sizeof(*S));
    adb_out o;
    adb_in *i = (adb_in *)mg_alloc(sizeof(*i));
    const char *name = strrchr(argv[0], '/');
    int argc = 0, k = 1, status;
    name = name ? name + 1 : argv[0];
    while (argv[argc]) argc++;
    memset(S, 0, sizeof(*S));
    memset(&o, 0, sizeof(o));
    memset(i, 0, sizeof(*i));
    o.mode = OUT_FD;
    o.fd_out = out;
    o.fd_err = err;
    o.killed = killed;
    i->of_fd = true;
    i->fd = in;
    S->out = &o;
    S->in = i;
    if (cwd && cwd[0]) mg_strlcpy(S->cwd, cwd, sizeof(S->cwd));
    else if (!((char *(*)(char *, size_t))mg_bionic_find("getcwd"))(S->cwd, sizeof(S->cwd))) mg_strlcpy(S->cwd, "/", sizeof(S->cwd));
    if (strcmp(name, "sh") != 0) {
        const command *c = find_command(name);
        status = c ? c->fn(S, argc, (char **)argv) : 127;
    } else {
        /* sh -c 'line' [name [argument...]], sh script [argument...], sh: its lines from standard input. */
        while (k < argc && argv[k][0] == '-' && argv[k][1] && !strchr(argv[k], 'c')) k++;
        if (k < argc && argv[k][0] == '-' && argv[k][1]) {
            if (k + 1 < argc) run_line(S, argv[k + 1]);
        } else if (k < argc) {
            char *g = full(S, argv[k]), *h = adb_host_path(g);
            size_t size = 0;
            u8 *script = h ? mg_file_read_all(h, &size) : NULL;
            if (script) {
                adb_in from;
                memset(&from, 0, sizeof(from));
                from.buf = (const char *)script;
                from.n = size;
                S->in = &from;
                run_lines(S);
                free(script);
            } else {
                ERR("/system/bin/sh: %s: No such file or directory\n", argv[k]);
                S->status = 127;
            }
            free(g);
            free(h);
        } else {
            run_lines(S);
        }
        status = S->status;
    }
    free(i);
    free(S);
    return status & 255;
}

int mg_sh_main(char *const *argv, int in, int out, int err, const char *cwd) { return sh_run(argv, in, out, err, cwd, NULL); }

static void sh_close(int in, int out, int err)
{
    if (in >= 0) mg_fd_close(in);
    if (out >= 0 && out != in) mg_fd_close(out);
    if (err >= 0 && err != in && err != out) mg_fd_close(err);
}

static MG_HOSTCB void sh_thread(void *arg)
{
    sh_task *t = (sh_task *)arg;
    const int status = sh_run(t->argv, t->in, t->out, t->err, t->cwd, &t->killed);
    int i;
    sh_close(t->in, t->out, t->err);
    for (i = 0; t->argv[i]; i++) free(t->argv[i]);
    free(t->argv);
    mg_lock_acquire(&g_tasks_lock);
    t->argv = NULL;
    t->status = t->killed ? t->killed : status << 8;
    t->ended = true;
    mg_cond_broadcast(&g_tasks_ended);
    mg_lock_release(&g_tasks_lock);
}

int mg_sh_start(char *const *argv, int in, int out, int err, const char *cwd, const char *how)
{
    sh_task *t = NULL;
    mg_thread *h;
    int i, argc = 0, pid = -1;
    char said[200] = "";
    while (argv[argc]) argc++;
    for (i = 0; i < argc && strlen(said) + 2 < sizeof(said); i++) snprintf(said + strlen(said), sizeof(said) - strlen(said), "%s%s", i ? " " : "", argv[i]);
    mg_lock_acquire(&g_tasks_lock);
    if (!g_tasks_ready) {
        mg_cond_init(&g_tasks_ended);
        g_tasks_ready = true;
    }
    for (i = 0; i < SH_TASKS && !t; i++)
        if (!g_tasks[i].pid) t = &g_tasks[i];
    if (t) {
        memset(t, 0, sizeof(*t));
        pid = t->pid = g_next_pid++;
        if (g_next_pid >= SH_PID_BASE + 1900) g_next_pid = SH_PID_BASE;
    }
    mg_lock_release(&g_tasks_lock);
    if (!t) {
        sh_close(in, out, err);
        mg_set_errno(GE_AGAIN);
        return -1;
    }
    t->argv = (char **)mg_alloc(sizeof(char *) * (size_t)(argc + 1));
    for (i = 0; i < argc; i++) t->argv[i] = mg_strdup(argv[i]);
    t->argv[argc] = NULL;
    t->in = in;
    t->out = out;
    t->err = err;
    if (cwd) mg_strlcpy(t->cwd, cwd, sizeof(t->cwd));
    h = mg_thread_start(sh_thread, t, (size_t)256 << 10, "sh");
    if (!h) {
        sh_close(in, out, err);
        for (i = 0; i < argc; i++) free(t->argv[i]);
        free(t->argv);
        mg_lock_acquire(&g_tasks_lock);
        t->pid = 0;
        mg_lock_release(&g_tasks_lock);
        mg_set_errno(GE_AGAIN);
        return -1;
    }
    mg_thread_detach(h);
    mg_info("%s: \"%s\" is run by Megler's own shell, as process %d", how, said, pid);
    return pid;
}

int mg_sh_wait(int pid, bool nohang, int *status)
{
    int i, r = -1;
    if (pid < SH_PID_BASE || pid >= SH_PID_BASE + 1900) return -1;
    mg_lock_acquire(&g_tasks_lock);
    for (i = 0; i < SH_TASKS && g_tasks[i].pid != pid; i++) {}
    if (i < SH_TASKS) {
        sh_task *t = &g_tasks[i];
        while (!t->ended && !nohang) mg_cond_wait(&g_tasks_ended, &g_tasks_lock);
        r = t->ended ? pid : 0;
        if (t->ended) {
            if (status) *status = t->status;
            t->pid = 0;
        }
    }
    mg_lock_release(&g_tasks_lock);
    return r;
}

bool mg_sh_kill(int pid, int sig)
{
    int i;
    bool there = false;
    if (pid < SH_PID_BASE || pid >= SH_PID_BASE + 1900) return false;
    mg_lock_acquire(&g_tasks_lock);
    for (i = 0; i < SH_TASKS && !there; i++)
        if (g_tasks[i].pid == pid) {
            there = true;
            if (sig > 0 && !g_tasks[i].ended && !g_tasks[i].killed) mg_atomic_xchg(&g_tasks[i].killed, sig);
        }
    mg_lock_release(&g_tasks_lock);
    return there;
}

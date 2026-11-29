/*
 * The system's libc.so as an app's code finds it (ld/mg_ld.c, "the system's libc.so"; tools/libc-so.py): a library of its
 * own, mapped from /system/lib/libc.so (lib64 on the 64-bit ABIs), and every way of asking about it saying the same.
 *
 * Linked against that libc.so itself (tools/build-guest.sh), so that its imports carry Android's symbol versions -- LIBC,
 * LIBC_N, LIBC_O, LIBC_P -- as an app's built with the NDK do.
 */
#include "t_abi.h"

extern int open(const char *, int, ...);
extern int close(int);
extern ssize_t read(int, void *, size_t);
extern ssize_t pread(int, void *, size_t, long);
extern int memcmp(const void *, const void *, size_t);
extern size_t strlen(const char *);
extern char *strstr(const char *, const char *);
extern char *strchr(const char *, int);
extern int strcmp(const char *, const char *);
extern unsigned long strtoul(const char *, char **, int);
extern void *dlopen(const char *, int);
extern void *dlsym(void *, const char *);
/* Versioned imports: LIBC_N, LIBC_O, LIBC_P (the versions the NDK's libc.so of API level 28 gives them). */
extern ssize_t __write_chk(int, const void *, size_t, size_t);
extern int __system_property_read_callback(const void *, void (*)(void *, const char *, const char *, unsigned), void *);
extern void *aligned_alloc(size_t, size_t);
extern ssize_t getrandom(void *, size_t, unsigned);

typedef struct t_dl_info {
    const char *fname;
    void *fbase;
    const char *sname;
    void *saddr;
} t_dl_info;
extern int dladdr(const void *, t_dl_info *);

typedef struct t_phdr_info {
    t_word addr;
    const char *name;
    const void *phdr;
    unsigned short phnum;
} t_phdr_info;
extern int dl_iterate_phdr(int (*)(t_phdr_info *, size_t, void *), void *);

#if defined(__LP64__)
#define LIBC_PATH "/system/lib64/libc.so"
#else
#define LIBC_PATH "/system/lib/libc.so"
#endif

/* libc.so's lines of /proc/self/maps: where each is, its access and its offset in the file. */
typedef struct t_map_line {
    t_word lo, hi, offset;
    char perms[5];
} t_map_line;

static int libc_lines(t_map_line *out, int cap)
{
    static char text[256 * 1024];
    int fd = open("/proc/self/maps", 0), n = 0;
    ssize_t got, total = 0;
    char *line, *next;
    if (fd < 0) return -1;
    while (total < (ssize_t)sizeof(text) - 1 && (got = read(fd, text + total, sizeof(text) - 1 - total)) > 0) total += got;
    close(fd);
    text[total] = 0;
    for (line = text; *line && n < cap; line = next) {
        char *p = line;
        next = strchr(line, '\n');
        if (next) *next++ = 0;
        else next = line + strlen(line);
        if (!strstr(line, LIBC_PATH) || strcmp(strstr(line, LIBC_PATH), LIBC_PATH)) continue;
        out[n].lo = strtoul(p, &p, 16);
        out[n].hi = strtoul(p + 1, &p, 16);
        out[n].perms[0] = p[1];
        out[n].perms[1] = p[2];
        out[n].perms[2] = p[3];
        out[n].perms[3] = p[4];
        out[n].perms[4] = 0;
        out[n].offset = strtoul(p + 6, &p, 16);
        n++;
    }
    return n;
}

static int in_line(const t_map_line *l, int n, const void *p, char perm)
{
    int i;
    for (i = 0; i < n; i++)
        if ((t_word)(size_t)p >= l[i].lo && (t_word)(size_t)p < l[i].hi && (!perm || strchr(l[i].perms, perm))) return 1;
    return 0;
}

typedef struct t_found {
    t_word addr;
    int at, n;
} t_found;

static int found_libc(t_phdr_info *info, size_t size, void *data)
{
    t_found *f = (t_found *)data;
    (void)size;
    f->n++;
    if (info->name && !strcmp(info->name, LIBC_PATH) && !f->at) {
        f->addr = info->addr;
        f->at = f->n;
    }
    return 0;
}

/*
 * 0, or the step that failed: 1-3 maps' lines of libc.so (none; no r-xp one; none at offset 0), 4-5 the file read at each
 * line of its not written (the headers and symbols, the code) against memory, 6-7 the GOT's entries of imports (open,
 * strlen) in libc.so's code, 8 dladdr of open, 9 dl_iterate_phdr, 10 dlopen("libc.so") and dlsym on it, 11-15 the
 * versioned imports bound into libc.so's code and working.
 */
int t_libc_real(void)
{
    static unsigned char buf[4096];
    t_map_line lines[16];
    t_dl_info info;
    t_found found;
    void *libc, *p;
    int n = libc_lines(lines, 16), i, fd, base_line = -1;
    if (n <= 0) return 1;
    for (i = 0; i < n && !strchr(lines[i].perms, 'x'); i++) { }
    if (i == n) return 2;
    for (i = 0; i < n; i++)
        if (!lines[i].offset) base_line = i;
    if (base_line < 0) return 3;
    /* What the file holds at each line's offset is what is mapped there -- the lines not made writable at any time: the
       headers, symbols and code (the RELRO's r--p is the GOT, relocated). */
    fd = open(LIBC_PATH, 0);
    if (fd < 0) return 4;
    for (i = 0; i < n; i++) {
        t_word at;
        if (strchr(lines[i].perms, 'w') || (!strchr(lines[i].perms, 'x') && i != base_line)) continue;
        for (at = lines[i].lo; at < lines[i].hi; at += sizeof(buf)) {
            ssize_t got = pread(fd, buf, sizeof(buf), (long)(lines[i].offset + (at - lines[i].lo)));
            if (got <= 0) break;                                   /* (the line's last page may be past the file's end) */
            if (memcmp(buf, (const void *)(size_t)at, (size_t)got)) {
                close(fd);
                return 5;
            }
        }
    }
    close(fd);
    /* An import's GOT entry: the address of open as this library takes it (through its GOT), in libc.so's code. */
    if (!in_line(lines, n, (const void *)open, 'x')) return 6;
    if (!in_line(lines, n, (const void *)strlen, 'x') || strlen("libc") != 4) return 7;
    if (!dladdr((const void *)open, &info) || !info.fname || strcmp(info.fname, LIBC_PATH) || !info.sname || strcmp(info.sname, "open") ||
        info.saddr != (void *)open || (t_word)(size_t)info.fbase != lines[base_line].lo)
        return 8;
    found.addr = 0;
    found.at = found.n = 0;
    dl_iterate_phdr(found_libc, &found);
    if (!found.at || found.addr != lines[base_line].lo) return 9;
    libc = dlopen("libc.so", 0);
    if (!libc || dlsym(libc, "open") != (void *)open || dlsym(0, "strlen") != (void *)strlen) return 10;
    if (!in_line(lines, n, (const void *)__write_chk, 'x') || __write_chk(1, "", 0, 0) != 0) return 11;
    if (!in_line(lines, n, (const void *)__system_property_read_callback, 'x')) return 12;
    p = aligned_alloc(64, 64);
    if (!in_line(lines, n, (const void *)aligned_alloc, 'x') || !p || ((size_t)p & 63)) return 13;
    if (!in_line(lines, n, (const void *)getrandom, 'x') || getrandom(buf, 16, 0) != 16) return 14;
    if (dlsym(libc, "getrandom") != (void *)getrandom) return 15;
    return 0;
}

/* `n` calls of `fn` (strlen) through a pointer: what one costs, libc.so's stub against the core's function (the tests time it). */
size_t t_libc_calls(size_t (*fn)(const char *), long n)
{
    size_t sum = 0;
    long i;
    for (i = 0; i < n; i++) sum += fn("abc");
    return sum;
}

/* The address this library's import of strlen is bound to: libc.so's export, or the core's function with libc-direct. */
void *t_libc_strlen(void) { return (void *)strlen; }

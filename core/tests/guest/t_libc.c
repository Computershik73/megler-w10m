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

/*
 * bionic's own system calls behind open() and close(), hooked where an app finds them: AppGuard (Ark ReCode's protection)
 * reads /system/lib/libc.so into memory, takes its SYMTAB section and the last STRTAB section, looks among the FUNCs for
 * __openat and ___close (Android 9's names; ___close is local, no export), and hooks each at libc.so's base in maps plus
 * its value. Done so here: both found, ___close local; each hooked as a hook installer does -- the bytes its jump covers
 * (8 on 32-bit ARM, 16 on ARM64, 14 on x86_64, 5 on x86) copied as they are into a trampoline that jumps back past them,
 * the page made writable, the jump written -- and called through the address found: openat of libc.so itself and close of
 * that descriptor, each reaching its hook, which calls the original through its trampoline. Then put back. dlsym finds
 * neither ___close nor, where Android has it local, __openat. 0, or the step that failed.
 */
extern int mprotect(void *, size_t, int);
extern void *mmap(void *, size_t, int, int, int, long);
extern int munmap(void *, size_t);
extern void *memcpy(void *, const void *, size_t);
extern void *memset(void *, int, size_t);

static int (*internal_close)(int);
static int (*internal_openat)(int, const char *, int, int);
static int close_hooked, openat_hooked;
static int hook_close(int fd) { close_hooked++; return internal_close(fd); }
static int hook_openat(int dirfd, const char *path, int flags, int mode) { openat_hooked++; return internal_openat(dirfd, path, flags, mode); }

static void code_flush(unsigned char *start, unsigned char *end)
{
#if defined(__arm__)
    void *libc = dlopen("libc.so", 0);
    int (*flush)(long, long, long) = libc ? (int (*)(long, long, long))dlsym(libc, "cacheflush") : 0;
    if (flush) flush((long)start, (long)end, 0);
#elif defined(__aarch64__)
    unsigned char *p;
    for (p = (unsigned char *)((size_t)start & ~(size_t)63); p < end; p += 64) __asm__ volatile("dc cvau, %0" : : "r"(p) : "memory");
    __asm__ volatile("dsb ish" : : : "memory");
    for (p = (unsigned char *)((size_t)start & ~(size_t)63); p < end; p += 64) __asm__ volatile("ic ivau, %0" : : "r"(p) : "memory");
    __asm__ volatile("dsb ish\n isb" : : : "memory");
#else
    (void)start;
    (void)end;
#endif
}

/* The jump to `to` a hook writes at `at` (`thumb`: Thumb state, `to` with its bit); its length. */
static size_t code_jump(unsigned char *at, size_t to, int thumb)
{
#if defined(__arm__)
    unsigned op = 0xe51ff004u;                                      /* ldr pc, [pc, #-4] */
    unsigned short op16[2] = { 0xf8df, 0xf000 };                    /* ldr.w pc, [pc, #0] */
    unsigned addr = (unsigned)to;
    if (thumb) memcpy(at, op16, 4);
    else memcpy(at, &op, 4);
    memcpy(at + 4, &addr, 4);
    return 8;
#elif defined(__aarch64__)
    static const unsigned op[2] = { 0x58000051u, 0xd61f0220u };     /* ldr x17, #8; br x17; the address after them */
    (void)thumb;
    memcpy(at, op, 8);
    memcpy(at + 8, &to, 8);
    return 16;
#elif defined(__x86_64__)
    (void)thumb;
    at[0] = 0xff;                                                   /* jmp *0(%rip), the address after it */
    at[1] = 0x25;
    memset(at + 2, 0, 4);
    memcpy(at + 6, &to, 8);
    return 14;
#else
    int rel = (int)(to - ((size_t)at + 5));                         /* jmp rel32 */
    (void)thumb;
    at[0] = 0xe9;
    memcpy(at + 1, &rel, 4);
    return 5;
#endif
}

/* The hook at `fn` (a function's address, Thumb bit and all) to `to`: the trampoline made, its original in *orig, the jump written. 0, or a step. */
static int hook_at(size_t fn, size_t to, void **orig, unsigned char *tramp, unsigned char *saved, size_t *n)
{
    int thumb = 0;
    unsigned char *code, jump[16];
    void *page;
#if defined(__arm__)
    thumb = (int)(fn & 1);
#endif
    code = (unsigned char *)(fn & ~(size_t)1);
    page = (void *)((size_t)code & ~(size_t)4095);
    *n = code_jump(jump, to, thumb);
    if (((size_t)code & 4095) + *n > 4096 || (thumb && ((size_t)code & 3))) return 1;
    memcpy(saved, code, *n);
    memcpy(tramp, saved, *n);
    code_jump(tramp + *n, ((size_t)(code + *n)) | (size_t)thumb, thumb);
    code_flush(tramp, tramp + 32);
    *orig = (void *)((size_t)tramp | (size_t)thumb);
    if (mprotect(page, 4096, 7)) return 2;
    memcpy(code, jump, *n);
    code_flush(code, code + *n);
    if (mprotect(page, 4096, 5)) return 3;
    return 0;
}

static int unhook_at(size_t fn, const unsigned char *saved, size_t n)
{
    unsigned char *code = (unsigned char *)(fn & ~(size_t)1);
    void *page = (void *)((size_t)code & ~(size_t)4095);
    if (mprotect(page, 4096, 7)) return 1;
    memcpy(code, saved, n);
    code_flush(code, code + n);
    return mprotect(page, 4096, 5) ? 1 : 0;
}

int t_libc_internal_hooks(void)
{
    static unsigned char file[1 << 20];
    t_map_line lines[16];
    unsigned char *tramp, saved_close[16], saved_openat[16], magic[4];
    size_t total = 0, shoff, shnum, shentsize, symoff = 0, symsize = 0, strtaboff = 0, i, n_close = 0, n_openat = 0;
    size_t close_at = 0, openat_at = 0;
    int close_local = 0, nlines, fd, result = 0, k;
    t_word base = 0;
    ssize_t got;
    void *libc = dlopen("libc.so", 0);
    /* The file, whole. */
    fd = open(LIBC_PATH, 0);
    if (fd < 0) return 1;
    while (total < sizeof(file) && (got = read(fd, file + total, sizeof(file) - total)) > 0) total += (size_t)got;
    close(fd);
    if (total < 64 || memcmp(file, "\177ELF", 4)) return 2;
    /* Its section headers: the SYMTAB, and the last STRTAB, as AppGuard takes them. */
#if defined(__LP64__)
    shoff = (size_t)*(const unsigned long long *)(file + 0x28);
    shentsize = *(const unsigned short *)(file + 0x3a);
    shnum = *(const unsigned short *)(file + 0x3c);
#else
    shoff = *(const unsigned *)(file + 0x20);
    shentsize = *(const unsigned short *)(file + 0x2e);
    shnum = *(const unsigned short *)(file + 0x30);
#endif
    if (!shoff || shoff + shnum * shentsize > total) return 3;
    for (i = 0; i < shnum; i++) {
        const unsigned char *sh = file + shoff + i * shentsize;
        unsigned type = *(const unsigned *)(sh + 4);
#if defined(__LP64__)
        size_t off = (size_t)*(const unsigned long long *)(sh + 0x18), size = (size_t)*(const unsigned long long *)(sh + 0x20);
#else
        size_t off = *(const unsigned *)(sh + 0x10), size = *(const unsigned *)(sh + 0x14);
#endif
        if (type == 2) {
            symoff = off;
            symsize = size;
        } else if (type == 3) {
            strtaboff = off;
        }
    }
    if (!symoff || !strtaboff || symoff + symsize > total) return 4;
    /* The FUNCs of those names, ___close local. */
#if defined(__LP64__)
    for (i = 0; i + 24 <= symsize; i += 24) {
        const unsigned char *s = file + symoff + i;
        unsigned name = *(const unsigned *)s, info = s[4];
        size_t value = (size_t)*(const unsigned long long *)(s + 8);
#else
    for (i = 0; i + 16 <= symsize; i += 16) {
        const unsigned char *s = file + symoff + i;
        unsigned name = *(const unsigned *)s, info = s[12];
        size_t value = *(const unsigned *)(s + 4);
#endif
        const char *sname = (const char *)file + strtaboff + name;
        if ((info & 15) != 2 || strtaboff + name >= total) continue;
        if (!strcmp(sname, "___close")) {
            close_at = value;
            close_local = (info >> 4) == 0;
        } else if (!strcmp(sname, "__openat")) {
            openat_at = value;
        }
    }
    if (!close_at || !openat_at) return 5;
    if (!close_local) return 6;
    /* libc.so's base, its line at offset 0 in maps. */
    nlines = libc_lines(lines, 16);
    for (k = 0; k < nlines; k++)
        if (!lines[k].offset && (!base || lines[k].lo < base)) base = lines[k].lo;
    if (!base) return 7;
    close_at += (size_t)base;
    openat_at += (size_t)base;
    /* Neither is dlsym's where Android has it local. */
    if (!libc || dlsym(libc, "___close")) return 8;
#if defined(__LP64__)
    if (dlsym(libc, "__openat")) return 8;
#else
    if (dlsym(libc, "__openat") != (void *)openat_at) return 8;
#endif
    /* Hooked, called through the addresses found, and put back. */
    tramp = mmap(0, 4096, 3, 0x22, -1, 0);
    if (tramp == (void *)-1) return 9;
    memset(tramp, 0, 4096);
    if (hook_at(close_at, (size_t)hook_close, (void **)&internal_close, tramp, saved_close, &n_close) ||
        hook_at(openat_at, (size_t)hook_openat, (void **)&internal_openat, tramp + 64, saved_openat, &n_openat))
        result = 10;
    if (!result && mprotect(tramp, 4096, 5)) result = 11;
    close_hooked = openat_hooked = 0;
    if (!result) {
        fd = ((int (*)(int, const char *, int, int))openat_at)(-100, LIBC_PATH, 0, 0);     /* AT_FDCWD, O_RDONLY */
        if (fd < 0 || openat_hooked != 1) result = 12;
        else if (read(fd, magic, 4) != 4 || memcmp(magic, "\177ELF", 4)) result = 13;
        if (fd >= 0 && (((int (*)(int))close_at)(fd) != 0 || close_hooked != 1)) result = result ? result : 14;
    }
    if (n_close && unhook_at(close_at, saved_close, n_close)) result = result ? result : 15;
    if (n_openat && unhook_at(openat_at, saved_openat, n_openat)) result = result ? result : 15;
    /* Unhooked, as before. */
    if (!result) {
        fd = ((int (*)(int, const char *, int, int))openat_at)(-100, LIBC_PATH, 0, 0);
        if (fd < 0 || ((int (*)(int))close_at)(fd) != 0 || openat_hooked != 1 || close_hooked != 1) result = 16;
    }
    munmap(tramp, 4096);
    return result;
}

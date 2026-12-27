/*
 * vfork by its number, as TikTok's libmetasec_ov.so makes it in a popen of its own: the child's part run in the thread that made it, with no copy of the process
 * (core/src/bionic/mg_proc.c). Nothing here of libc's exec, _exit or dup2, as that library has none: with them the loader's side has a copy made at once.
 *
 * Each test comes to 0, or the step that failed; `mark` is set by the child, and seen by the parent only where the two had one memory.
 */
#include "t_abi.h"

int pipe(int *);
long read(int, void *, size_t);
long write(int, const void *, size_t);
int close(int);
int getpid(void);
int waitpid(int, int *, int);
int fcntl(int, int, ...);

enum { NR_exit = 1, NR_write = 4, NR_close = 6, NR_execve = 11, NR_getpid = 20, NR_dup = 41, NR_fcntl = 55, NR_dup2 = 63, NR_exit_group = 248, NR_dup3 = 358 };
enum { F_DUPFD_ = 0, F_GETFD_ = 1, F_SETFD_ = 2, O_CLOEXEC_ = 02000000 };

__attribute__((naked, noinline)) static int call(int nr, long a, long b, long c)
{
    __asm__ volatile("push {r7}\nmov r7, r0\nmov r0, r1\nmov r1, r2\nmov r2, r3\nsvc 0\npop {r7}\nbx lr\n");
}

/* bionic's: what it was in r7 is kept in r12, which a system call leaves alone. */
__attribute__((naked, noinline, returns_twice)) static int vfork_(void)
{
    __asm__ volatile("mov r12, r7\nmovs r7, #190\nsvc 0\nmov r7, r12\nbx lr\n");
}

static volatile int mark;

/* A command given to Android's shell, which Megler has of its own (adb/mg_sh.h): what it writes comes through the child's descriptors, and its end is the child's. */
int t_vfork_sh(void)
{
    static char *const argv[] = { (char *)"sh", (char *)"-c", (char *)"echo out; exit 3", 0 }, *const envp[] = { 0 };
    int p[2], pid, st = 0;
    char b[8];
    mark = 0;
    if (pipe(p)) return 1;
    pid = vfork_();
    if (!pid) {
        mark = 1;
        call(NR_close, p[0], 0, 0);
        if (call(NR_dup2, p[1], 1, 0) != 1) call(NR_exit, 99, 0, 0);
        call(NR_close, p[1], 0, 0);
        call(NR_execve, (long)"/system/bin/sh", (long)argv, (long)envp);
        call(NR_exit, 97, 0, 0);
    }
    if (pid <= 4242) return 2;
    if (mark != 1) return 3;
    if (waitpid(pid, &st, 0) != pid) return 4;
    if (st != 3 << 8) return 100 + (st >> 8);
    if (waitpid(pid, &st, 0) != -1) return 5;
    if (close(p[1])) return 6;
    if (read(p[0], b, sizeof(b)) != 4 || b[0] != 'o' || b[3] != '\n') return 7;
    if (read(p[0], b, sizeof(b)) != 0) return 8;            /* (nobody has the other end any more) */
    return close(p[0]) ? 9 : 0;
}

/* A program that is not here. */
int t_vfork_none(void)
{
    static char *const argv[] = { (char *)"su", (char *)"-c", (char *)"id", 0 }, *const envp[] = { 0 };
    int p[2], pid, st = 0;
    char b[8];
    mark = 0;
    if (pipe(p)) return 1;
    pid = vfork_();
    if (!pid) {
        mark = 1;
        call(NR_close, p[0], 0, 0);
        if (call(NR_dup2, p[1], 1, 0) != 1) call(NR_exit, 99, 0, 0);
        call(NR_close, p[1], 0, 0);
        if (call(NR_close, p[1], 0, 0) != -9) call(NR_exit, 98, 0, 0);
        call(NR_exit, call(NR_execve, (long)"/system/bin/su", (long)argv, (long)envp) == -2 ? 127 : 97, 0, 0);
    }
    if (pid <= 4242) return 2;
    if (mark != 1) return 3;
    if (waitpid(pid, &st, 0) != pid) return 4;
    if (st != 127 << 8) return 100 + (st >> 8);
    if (waitpid(pid, &st, 0) != -1) return 5;
    /* The parent's descriptors are what they were. */
    if (write(p[1], "ab", 2) != 2 || read(p[0], b, sizeof(b)) != 2 || b[1] != 'b') return 6;
    return close(p[0]) || close(p[1]) ? 7 : 0;
}

/* The child's own numbers: F_DUPFD, dup3 and dup by them, close-on-exec, a write by one. */
int t_vfork_fds(void)
{
    int p[2], pid, st = 0;
    char b[8];
    if (pipe(p)) return 1;
    pid = vfork_();
    if (!pid) {
        const int low = p[0] < p[1] ? p[0] : p[1];
        int e = 0;
        if (call(NR_fcntl, p[1], F_DUPFD_, 40) != 40) e = 90;
        call(NR_close, p[0], 0, 0);
        call(NR_close, p[1], 0, 0);
        if (call(NR_write, p[1], (long)"-", 1) != -9) e = 91;
        if (call(NR_write, 40, (long)"x", 1) != 1) e = 92;
        if (call(NR_fcntl, 40, F_GETFD_, 0) != 0) e = 93;
        if (call(NR_dup3, 40, 41, O_CLOEXEC_) != 41 || call(NR_fcntl, 41, F_GETFD_, 0) != 1) e = 94;
        if (call(NR_fcntl, 41, F_SETFD_, 0) != 0 || call(NR_fcntl, 41, F_GETFD_, 0) != 0) e = 95;
        if (call(NR_dup, 41, 0, 0) != low || call(NR_write, low, (long)"y", 1) != 1) e = 96;
        call(NR_exit_group, e ? e : 5, 0, 0);
    }
    if (waitpid(pid, &st, 0) != pid) return 2;
    if (st != 5 << 8) return 100 + (st >> 8);
    if (fcntl(40, F_GETFD_) != -1 || fcntl(41, F_GETFD_) != -1) return 3;
    if (read(p[0], b, sizeof(b)) != 2 || b[0] != 'x' || b[1] != 'y') return 4;
    return close(p[0]) || close(p[1]) ? 5 : 0;
}

/* Something else asked of the system (its pid, by number, or libc's close): a process of its own from there on, with the descriptors it had made its own. */
static int copied(int by_libc)
{
    int p[2], pid, st = 0, me = 0;
    mark = 0;
    if (pipe(p)) return 1;
    pid = vfork_();
    if (!pid) {
        mark = 1;
        call(NR_dup2, p[1], 50, 0);
        call(NR_close, p[1], 0, 0);
        if (by_libc) {
            close(p[0]);
            me = getpid();
        } else {
            call(NR_close, p[0], 0, 0);
            me = call(NR_getpid, 0, 0, 0);
        }
        mark = 2;
        call(NR_write, 50, (long)&me, 4);
        call(NR_exit, call(NR_write, p[1], (long)&me, 4) == -9 ? 6 : 96, 0, 0);
    }
    if (pid <= 4242) return 2;
    if (mark != 1) return 3;
    close(p[1]);
    if (read(p[0], &me, 4) != 4 || me != pid) return 4;
    if (read(p[0], &me, 4) != 0) return 5;                  /* (its end is with the child, which ended) */
    if (waitpid(pid, &st, 0) != pid) return 6;
    if (st != 6 << 8) return 100 + (st >> 8);
    return close(p[0]) ? 7 : 0;
}
int t_vfork_copy(void) { return copied(0); }
int t_vfork_libc(void) { return copied(1); }

/* Every register but r0 as at the vfork when the parent goes on, whatever the child did with them: the pid, or -(the first that is not). */
__attribute__((naked, noinline)) static int regs_(void)
{
    __asm__ volatile(
        "push {r4-r11, lr}\n"
        "movw r1, #0x1111\nmovw r2, #0x2222\nmovw r3, #0x3333\nmovw r4, #0x4444\nmovw r5, #0x5555\nmovw r6, #0x6666\n"
        "movw r8, #0x8888\nmovw r9, #0x9999\nmovw r10, #0xaaaa\nmovw r11, #0xbbbb\nmovw r12, #0xcccc\n"
        "movs r7, #190\nsvc 0\n"
        "cmp r0, #0\nbne 1f\n"
        "movs r4, #0\nmovs r1, #0\nmovs r2, #0\nmovs r3, #0\nmovs r5, #0\nmovs r6, #0\nmov r8, r4\nmov r9, r4\nmov r10, r4\nmov r11, r4\nmov r12, r4\nmov lr, r4\n"
        "push {r1-r6, r8-r12}\npush {r1-r6, r8-r12}\n"
        "movs r0, #9\nmovs r7, #1\nsvc 0\nudf #0\n"
        "1: movw lr, #0xcccc\ncmp r12, lr\nmov r12, #12\nbne 9f\n"
        "movw lr, #0x1111\ncmp r1, lr\nmov r12, #1\nbne 9f\n"
        "movw lr, #0x2222\ncmp r2, lr\nmov r12, #2\nbne 9f\n"
        "movw lr, #0x3333\ncmp r3, lr\nmov r12, #3\nbne 9f\n"
        "movw lr, #0x4444\ncmp r4, lr\nmov r12, #4\nbne 9f\n"
        "movw lr, #0x5555\ncmp r5, lr\nmov r12, #5\nbne 9f\n"
        "movw lr, #0x6666\ncmp r6, lr\nmov r12, #6\nbne 9f\n"
        "cmp r7, #190\nmov r12, #7\nbne 9f\n"
        "movw lr, #0x8888\ncmp r8, lr\nmov r12, #8\nbne 9f\n"
        "movw lr, #0x9999\ncmp r9, lr\nmov r12, #9\nbne 9f\n"
        "movw lr, #0xaaaa\ncmp r10, lr\nmov r12, #10\nbne 9f\n"
        "movw lr, #0xbbbb\ncmp r11, lr\nmov r12, #11\nbne 9f\n"
        "pop {r4-r11, pc}\n"
        "9: rsb r0, r12, #0\npop {r4-r11, pc}\n");
}

int t_vfork_regs(void)
{
    int st = 0, pid = regs_();
    if (pid < 0) return -pid;
    if (waitpid(pid, &st, 0) != pid) return 50;
    return st == 9 << 8 ? 0 : 100 + (st >> 8);
}

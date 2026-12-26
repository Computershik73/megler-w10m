/*
 * The native library of the test app `forks`. Each step makes a copy of the process and returns 0, or a number that says
 * where it went wrong (100 + the child's exit code where the child said it; 1000 + the signal it ended by; 2000: the child
 * did not end in 10 seconds and was killed). None waits for ever: a copy that hangs is what the app is there to find.
 */
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/ptrace.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

static volatile int g_word;
static volatile unsigned long g_slot[2];

/* The child's end, waited for up to 10 s. */
static int ended(pid_t pid, int flags)
{
    int status = 0, i;
    for (i = 0; i < 1000; i++) {
        pid_t r = waitpid(pid, &status, WNOHANG | flags);
        if (r < 0) return 3000 + errno;
        if (r == pid) {
            if (WIFSIGNALED(status)) return 1000 + WTERMSIG(status);
            return WEXITSTATUS(status) ? 100 + WEXITSTATUS(status) : 0;
        }
        usleep(10000);
    }
    kill(pid, SIGKILL);
    waitpid(pid, &status, flags);
    return 2000;
}

/* The child sees its parent's memory, and the parent does not see the child's write. */
JNIEXPORT jint JNICALL Java_megler_test_forks_Lib_plain(JNIEnv *env, jclass cls)
{
    pid_t self = getpid(), pid;
    int r;
    (void)env; (void)cls;
    g_word = 5;
    pid = fork();
    if (pid < 0) return 4000 + errno;
    if (pid == 0) {
        if (getpid() == self) _exit(1);
        if (getppid() != self) _exit(2);
        if (g_word != 5) _exit(3);
        g_word = 6;
        _exit(0);
    }
    r = ended(pid, 0);
    return r ? r : g_word == 5 ? 0 : 1;
}

/* The child does an app's ordinary work: memory of every size, text, the time, a mapping, a thread of its own. */
static void *child_thread(void *arg)
{
    void *p = malloc(5000);
    if (!p) return NULL;
    memset(p, 1, 5000);
    free(p);
    return arg;
}

JNIEXPORT jint JNICALL Java_megler_test_forks_Lib_works(JNIEnv *env, jclass cls)
{
    pid_t pid;
    (void)env; (void)cls;
    pid = fork();
    if (pid < 0) return 4000 + errno;
    if (pid == 0) {
        char text[64];
        struct timespec ts;
        struct tm tm;
        time_t now;
        pthread_t t;
        void *map, *back = NULL;
        int i;
        for (i = 1; i < 2000; i++) {
            char *p = (char *)malloc((size_t)i * 37);
            if (!p) _exit(1);
            memset(p, i, (size_t)i * 37);
            free(p);
        }
        if (snprintf(text, sizeof(text), "%d %s %.3f", 42, "text", 1.5) != 13) _exit(2);
        if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) _exit(3);
        now = time(NULL);
        if (!localtime_r(&now, &tm)) _exit(4);
        map = mmap(NULL, 1 << 20, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (map == MAP_FAILED) _exit(5);
        memset(map, 7, 1 << 20);
        munmap(map, 1 << 20);
        if (pthread_create(&t, NULL, child_thread, text) != 0) _exit(6);
        if (pthread_join(t, &back) != 0 || back != text) _exit(7);
        _exit(0);
    }
    return ended(pid, 0);
}

/* What the child writes to a pipe, the parent reads; then the end of it. */
JNIEXPORT jint JNICALL Java_megler_test_forks_Lib_pipe(JNIEnv *env, jclass cls)
{
    int fds[2], r;
    char got[32];
    size_t n = 0;
    ssize_t k;
    pid_t pid;
    (void)env; (void)cls;
    if (pipe(fds) != 0) return 1;
    pid = fork();
    if (pid < 0) return 4000 + errno;
    if (pid == 0) {
        close(fds[0]);
        if (write(fds[1], "from the child", 14) != 14) _exit(1);
        close(fds[1]);
        _exit(0);
    }
    close(fds[1]);
    r = ended(pid, 0);
    if (r) { close(fds[0]); return r; }
    while (n < sizeof(got) && (k = read(fds[0], got + n, sizeof(got) - n)) > 0) n += (size_t)k;
    close(fds[0]);
    return n == 14 && !memcmp(got, "from the child", 14) ? 0 : 2;
}

/* A file the child writes in the app's folder. */
JNIEXPORT jint JNICALL Java_megler_test_forks_Lib_file(JNIEnv *env, jclass cls, jstring path)
{
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    char got[16];
    int fd, r;
    ssize_t n;
    pid_t pid;
    (void)cls;
    unlink(p);
    pid = fork();
    if (pid == 0) {
        fd = open(p, O_CREAT | O_WRONLY | O_TRUNC, 0600);
        if (fd < 0) _exit(1);
        if (write(fd, "a file", 6) != 6) _exit(2);
        close(fd);
        _exit(0);
    }
    r = pid < 0 ? 4000 + errno : ended(pid, 0);
    if (!r) {
        fd = open(p, O_RDONLY);
        n = fd >= 0 ? read(fd, got, sizeof(got)) : -1;
        if (fd >= 0) close(fd);
        r = n == 6 && !memcmp(got, "a file", 6) ? 0 : 1;
    }
    unlink(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return r;
}

/* PairIP's way: a child by clone(0) attaches to its parent, reads a word of it and writes another, and lets it go. */
JNIEXPORT jint JNICALL Java_megler_test_forks_Lib_trace(JNIEnv *env, jclass cls)
{
    const unsigned long value = 0x5A5A1234ul;
    pid_t pid;
    int r;
    (void)env; (void)cls;
    prctl(PR_SET_DUMPABLE, 1, 0, 0, 0);
    prctl(0x59616d61 /* PR_SET_PTRACER */, (unsigned long)-1, 0, 0, 0);
    g_slot[0] = value;
    g_slot[1] = 0;
    pid = (pid_t)syscall(__NR_clone, 0, 0, 0, 0, 0);
    if (pid < 0) return 4000 + errno;
    if (pid == 0) {
        pid_t pp = getppid();
        int st = 0;
        long w;
        if (ptrace(PTRACE_ATTACH, pp, 0, 0) != 0) _exit(1);
        for (;;) {
            if (waitpid(pp, &st, __WALL) != pp) _exit(2);
            if (WIFSTOPPED(st) && WSTOPSIG(st) == SIGSTOP) break;
            ptrace(PTRACE_CONT, pp, 0, (void *)(long)WSTOPSIG(st));
        }
        errno = 0;
        w = ptrace(PTRACE_PEEKDATA, pp, (void *)&g_slot[0], 0);
        if ((unsigned long)w != value || errno) _exit(3);
        if (ptrace(PTRACE_POKEDATA, pp, (void *)&g_slot[1], (void *)(w ^ 0xFFFF)) != 0) _exit(4);
        if (ptrace(PTRACE_DETACH, pp, 0, 0) != 0) _exit(5);
        _exit(0);
    }
    r = ended(pid, __WCLONE);
    return r ? r : g_slot[1] == (value ^ 0xFFFF) ? 0 : 1;
}

/* A child that lives on for `ms` (what the copy costs while it does), then is killed. */
JNIEXPORT jint JNICALL Java_megler_test_forks_Lib_lives(JNIEnv *env, jclass cls, jint ms)
{
    int status = 0;
    pid_t pid;
    (void)env; (void)cls;
    pid = fork();
    if (pid < 0) return 4000 + errno;
    if (pid == 0) for (;;) usleep(1000);
    usleep((useconds_t)ms * 1000);
    if (waitpid(pid, &status, WNOHANG) != 0) return 1;
    if (kill(pid, SIGKILL) != 0) return 2;
    if (waitpid(pid, &status, 0) != pid) return 3;
    return WIFSIGNALED(status) && WTERMSIG(status) == SIGKILL ? 0 : 4;
}

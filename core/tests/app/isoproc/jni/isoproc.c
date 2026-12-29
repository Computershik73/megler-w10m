/*
 * The native library of the test app `isoproc`. Each process has its own copy of it, as each of Chrome's renderers has its
 * own libchrome.so: its count starts at 0 in each, its getpid is its process's, and a thread it makes finds this copy's
 * symbols by dlsym. exitSoon _exits from a thread of its own, as Chrome's renderer does when its browser lets it go.
 */
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

static int g_count;
__attribute__((visibility("default"))) int isoproc_marker;

JNIEXPORT jint JNICALL Java_megler_test_isoproc_Lib_bump(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;
    return ++g_count;
}

JNIEXPORT jint JNICALL Java_megler_test_isoproc_Lib_pid(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;
    return getpid();
}

static void *thread_check(void *arg)
{
    int *out = (int *)arg;
    out[0] = dlsym(RTLD_DEFAULT, "isoproc_marker") == (void *)&isoproc_marker;
    out[1] = getpid();
    return NULL;
}

/* 1 when a thread made here finds this copy's marker and has this process's pid. */
JNIEXPORT jint JNICALL Java_megler_test_isoproc_Lib_threadOwn(JNIEnv *env, jclass cls)
{
    pthread_t t;
    int out[2] = { 0, 0 };
    (void)env;
    (void)cls;
    if (pthread_create(&t, NULL, thread_check, out) != 0) return -1;
    pthread_join(t, NULL);
    return out[0] && out[1] == getpid();
}

static void *exiter(void *arg)
{
    usleep(50000);
    _exit((int)(intptr_t)arg);
    return NULL;
}

/*
 * What a renderer holds when it ends, which the end of its process gives back (bionic/mg_libc_misc.c, mg_bionic_end_process):
 * 4 MB it mapped, an exit function and a thread key with a destructor of this copy's, and four threads -- one waiting on a
 * condition for good, one sleeping by turns, one in timed waits, one spinning in its own code. Answers the mapping's address.
 */
static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_cv = PTHREAD_COND_INITIALIZER;
static volatile unsigned g_spins;
static pthread_key_t g_key;

static void at_exit(void) { g_spins++; }
static void key_gone(void *v) { (void)v; g_spins++; }

static void *forever(void *arg)
{
    (void)arg;
    pthread_setspecific(g_key, (void *)1);
    pthread_mutex_lock(&g_mu);
    for (;;) pthread_cond_wait(&g_cv, &g_mu);
    return NULL;
}

static void *sleeper(void *arg)
{
    (void)arg;
    for (;;) usleep(20000);
    return NULL;
}

static void *timed(void *arg)
{
    (void)arg;
    pthread_mutex_lock(&g_mu);
    for (;;) {
        struct timespec ts;
        clock_gettime(CLOCK_REALTIME, &ts);
        ts.tv_nsec += 10000000;
        if (ts.tv_nsec >= 1000000000) {
            ts.tv_sec++;
            ts.tv_nsec -= 1000000000;
        }
        pthread_cond_timedwait(&g_cv, &g_mu, &ts);
    }
    return NULL;
}

static void *spinner(void *arg)
{
    (void)arg;
    for (;;) {
        unsigned i;
        for (i = 0; i < 100000; i++) g_spins++;
        sched_yield();
    }
    return NULL;
}

/*
 * Four more, none of them stopped where it would hold up the others: a thread that asks Java of its classes all the time, as a renderer does in its
 * JNI_OnLoad, is nearly always in the middle of the machine's own code, which a collection waits for (mg_process_may_stop).
 */
static JavaVM *g_vm;
static volatile unsigned g_asked;

static void *asker(void *arg)
{
    JNIEnv *env = NULL;
    (void)arg;
    if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != 0) return NULL;
    for (;;) {
        jclass c = (*env)->FindClass(env, "java/util/HashMap");
        if (!c || !(*env)->GetMethodID(env, c, "containsKey", "(Ljava/lang/Object;)Z")) return NULL;
        (*env)->DeleteLocalRef(env, c);
        g_asked++;
    }
    return NULL;
}

/* A native method that does not come back, as the one Chrome's renderer runs its main thread in. */
JNIEXPORT void JNICALL Java_megler_test_isoproc_Lib_stay(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;
    forever(NULL);
}

/* How often they have asked so far. */
JNIEXPORT jint JNICALL Java_megler_test_isoproc_Lib_ask(JNIEnv *env, jclass cls)
{
    int i;
    (void)cls;
    if (!g_vm) {
        (*env)->GetJavaVM(env, &g_vm);
        for (i = 0; i < 4; i++) {
            pthread_t t;
            if (pthread_create(&t, NULL, asker, NULL) != 0) return -1;
            pthread_detach(t);
        }
    }
    return (jint)g_asked;
}

JNIEXPORT jint JNICALL Java_megler_test_isoproc_Lib_hold(JNIEnv *env, jclass cls)
{
    void *(*fns[4])(void *) = { forever, sleeper, timed, spinner };
    size_t size = 4u << 20, i;
    unsigned char *p = (unsigned char *)mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    (void)env;
    (void)cls;
    if (p == MAP_FAILED) return 0;
    for (i = 0; i < size; i += 4096) p[i] = 1;
    atexit(at_exit);
    pthread_key_create(&g_key, key_gone);
    for (i = 0; i < 4; i++) {
        pthread_t t;
        if (pthread_create(&t, NULL, fns[i], NULL) != 0) return 0;
        pthread_detach(t);
    }
    return (jint)(intptr_t)p;
}

/*
 * The resident size /proc/self/statm says, in KB: this process's own, as Chrome's renderer reads it to judge its page's
 * memory -- not the whole app's, which Windows counts as one process (bionic/mg_libc_io.c, process_sizes). -1 unread.
 */
JNIEXPORT jint JNICALL Java_megler_test_isoproc_Lib_statmKb(JNIEnv *env, jclass cls)
{
    unsigned long size = 0, resident = 0;
    FILE *f = fopen("/proc/self/statm", "r");
    (void)env;
    (void)cls;
    if (!f) return -1;
    if (fscanf(f, "%lu %lu", &size, &resident) != 2) resident = 0;
    fclose(f);
    return (jint)(resident * 4);
}

/* Whether the first string of the process's arguments in the file `path` is `name`. */
static int says(const char *path, const char *name)
{
    char text[256];
    size_t n;
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    n = fread(text, 1, sizeof(text) - 1, f);
    fclose(f);
    text[n] = 0;
    return n > strlen(name) && !strcmp(text, name);
}

/* What the kernel's files say this process is called: 1 where /proc/self/cmdline says `name`, 2 where that of its getpid does. */
JNIEXPORT jint JNICALL Java_megler_test_isoproc_Lib_named(JNIEnv *env, jclass cls, jstring name)
{
    const char *want = (*env)->GetStringUTFChars(env, name, NULL);
    char path[32];
    int r;
    (void)cls;
    snprintf(path, sizeof(path), "/proc/%d/cmdline", (int)getpid());
    r = (says("/proc/self/cmdline", want) ? 1 : 0) | (says(path, want) ? 2 : 0);
    (*env)->ReleaseStringUTFChars(env, name, want);
    return r;
}

JNIEXPORT void JNICALL Java_megler_test_isoproc_Lib_exitSoon(JNIEnv *env, jclass cls, jint status)
{
    pthread_t t;
    (void)env;
    (void)cls;
    if (pthread_create(&t, NULL, exiter, (void *)(intptr_t)status) == 0) pthread_detach(t);
}

/* Java's code called by a native method's, and an _exit there: how the main threads of Chromium's processes end. */
JNIEXPORT void JNICALL Java_megler_test_isoproc_Lib_through(JNIEnv *env, jclass cls, jobject r)
{
    jclass c = (*env)->GetObjectClass(env, r);
    (void)cls;
    (*env)->CallVoidMethod(env, r, (*env)->GetMethodID(env, c, "run", "()V"));
}
JNIEXPORT void JNICALL Java_megler_test_isoproc_Lib_exitHere(JNIEnv *env, jclass cls, jint status)
{
    (void)env;
    (void)cls;
    usleep(50000);
    _exit(status);
}

static void *crasher(void *arg)
{
    usleep(50000);
    if ((intptr_t)arg == 1) abort();
    /* An undefined instruction, as Chromium's IMMEDIATE_CRASH ends a renderer that ran out of memory. */
    __builtin_trap();
    return NULL;
}

/*
 * A thread of its own that ends on a fatal signal: 0 an undefined instruction (SIGILL), 1 abort() (SIGABRT). On Android the
 * signal ends this process alone; here too (bionic/mg_libc_misc.c, mg_bionic_fault_process), and the app runs on.
 */
JNIEXPORT void JNICALL Java_megler_test_isoproc_Lib_crashSoon(JNIEnv *env, jclass cls, jint how)
{
    pthread_t t;
    (void)env;
    (void)cls;
    if (pthread_create(&t, NULL, crasher, (void *)(intptr_t)how) == 0) pthread_detach(t);
}

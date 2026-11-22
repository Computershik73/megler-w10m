/*
 * The native library of the test app `isoproc`. Each process has its own copy of it, as each of Chrome's renderers has its
 * own libchrome.so: its count starts at 0 in each, its getpid is its process's, and a thread it makes finds this copy's
 * symbols by dlsym. exitSoon _exits from a thread of its own, as Chrome's renderer does when its browser lets it go.
 */
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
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

JNIEXPORT void JNICALL Java_megler_test_isoproc_Lib_exitSoon(JNIEnv *env, jclass cls, jint status)
{
    pthread_t t;
    (void)env;
    (void)cls;
    if (pthread_create(&t, NULL, exiter, (void *)(intptr_t)status) == 0) pthread_detach(t);
}

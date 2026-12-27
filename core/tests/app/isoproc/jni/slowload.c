/*
 * A library whose JNI_OnLoad lasts a second and asks Java of its classes all along (Slow.java), and waits for two threads it starts, one at its beginning and
 * one half-way. A process that loads it ends between the two: its thread stops there, not in the middle of what it asks Java, and lets go of what every
 * later loading of a library needs. The app loads it too, to the end.
 */
#include <jni.h>
#include <pthread.h>
#include <time.h>
#include <unistd.h>

static int g_asked, g_worked[2];

static void *work(void *arg)
{
    int i;
    for (i = 0; i < 500; i++) {
        usleep(1000);
        ++*(int *)arg;
    }
    return arg;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
    JNIEnv *env = NULL;
    struct timespec from, now;
    pthread_t worker, late;
    void *answer = NULL, *second = NULL;
    int begun = 0;
    (void)reserved;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK || pthread_create(&worker, NULL, work, &g_worked[0])) return -1;
    clock_gettime(CLOCK_MONOTONIC, &from);
    do {
        jclass c = (*env)->FindClass(env, "java/util/HashMap");
        if (!c) return -1;
        (*env)->DeleteLocalRef(env, c);
        if (!(++g_asked & 63)) usleep(1000);
        clock_gettime(CLOCK_MONOTONIC, &now);
        if (!begun && (now.tv_sec - from.tv_sec) * 1000 + (now.tv_nsec - from.tv_nsec) / 1000000 >= 500) {
            begun = 1;
            if (pthread_create(&late, NULL, work, &g_worked[1])) return -1;
        }
    } while ((now.tv_sec - from.tv_sec) * 1000 + (now.tv_nsec - from.tv_nsec) / 1000000 < 1000);
    pthread_join(worker, &answer);
    if (begun) pthread_join(late, &second);
    return answer == &g_worked[0] && second == &g_worked[1] ? JNI_VERSION_1_6 : -1;
}

JNIEXPORT jint JNICALL Java_megler_test_isoproc_Slow_value(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;
    return g_asked > 0 && g_worked[0] == 500 && g_worked[1] == 500 ? 7 : 0;
}

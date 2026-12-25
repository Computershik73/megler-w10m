/* A library whose JNI_OnLoad never ends, its process ended by another thread meanwhile (Renderer, CRASH 4): what its loading holds is let go of, for the
   next process loads its own library at once. */
#include <jni.h>
#include <pthread.h>
#include <unistd.h>

static void *leave(void *arg)
{
    (void)arg;
    usleep(100000);
    _exit(6);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
    pthread_t t;
    (void)vm;
    (void)reserved;
    pthread_create(&t, NULL, leave, NULL);
    for (;;) usleep(20000);
}

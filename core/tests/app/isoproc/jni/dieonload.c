/* A library whose JNI_OnLoad ends its process (Renderer, CRASH 2): what its loading holds is let go of, and the app loads libraries after. */
#include <jni.h>
#include <unistd.h>

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
    (void)vm;
    (void)reserved;
    _exit(5);
}

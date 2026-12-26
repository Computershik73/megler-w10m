/*
 * A second library of the test app `isoproc`, loaded by its path into the APK ("<apk>!/lib/<abi>/libbypath.so"), as SoLoader loads
 * the libraries an APK stores: each process has its own copy of it too, whose count starts at 0.
 */
#include <jni.h>

static int g_count;

JNIEXPORT jint JNICALL Java_megler_test_isoproc_ByPath_bump(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;
    return ++g_count;
}

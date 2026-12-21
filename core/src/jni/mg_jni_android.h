#ifndef MG_JNI_ANDROID_H
#define MG_JNI_ANDROID_H

#include "mg_jni.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * Sets up the Java world every driver starts from -- the activity, its
 * Context methods, files, the device's Build, the display -- and returns the
 * activity object. `activity_class` is a JNI name ("com/example/MainActivity").
 */
mg_jobj *mg_jni_android_setup(const char *activity_class, const char *package, const char *apk_host_path, int width, int height, int density_dpi);
/* The screen resized or turned (megler_set_surface): what the Display, DisplayMetrics and the NDK's AConfiguration say from now on. */
void mg_jni_android_set_screen(int width, int height, int density_dpi, int rotation);
mg_jobj *mg_jni_android_activity(void);
/* The objects a driver adds answers to: the default Display, the app's ApplicationInfo. */
mg_jobj *mg_jni_android_display(void);
mg_jobj *mg_jni_android_app_info(void);
/* The first certificate of a PEM text, as DER (malloc'd, *len its size); NULL when the text holds none. */
u8 *mg_jni_pem_certificate(const char *text, size_t size, u32 *len);
/* The Android root of the run (megler_run_config.android_root; NULL: the package's `android`), for what native code is given
   of it with no /system mounted: the system's certificate authorities (TrustManagerFactory). */
void mg_jni_android_set_root(const char *root);
/* Fills a DisplayMetrics object's fields. */
void mg_jni_android_fill_metrics(mg_jobj *metrics);
/* Where the app's native libraries are, as Android would have unpacked them ("/data/app/<package>-1/lib/<isa>"). */
const char *mg_jni_android_lib_dir(void);
/*
 * System.loadLibrary(name) as Android does it for a class of the app's: the library of the app's library folder or the
 * system's loaded, its JNI_OnLoad run once; false, with an UnsatisfiedLinkError pending, where Android throws one.
 */
bool mg_jni_android_load_library(const char *name);

#ifdef __cplusplus
}
#endif

#endif

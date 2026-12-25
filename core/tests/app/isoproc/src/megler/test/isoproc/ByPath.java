package megler.test.isoproc;

import android.content.Context;

/** A library of the app's loaded by its path into the APK (jni/bypath.c), as SoLoader loads one: a copy of its own in each process. */
final class ByPath {
    private static boolean loaded;
    private ByPath() {}
    static synchronized int next(Context c) {
        if (!loaded) System.load(c.getPackageCodePath() + "!/lib/armeabi-v7a/libbypath.so");
        loaded = true;
        return bump();
    }
    private static native int bump();
}

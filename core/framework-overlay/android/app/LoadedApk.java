// Overlay of core/framework/gen-src/android/app/LoadedApk.java, which was the platform's class as a stub with nothing in it.
// Android's hidden record of a loaded package, which apps reach by reflection through ActivityThread.mBoundApplication's
// `info` (ActivityThread, overlaid): the one of the app's own package, made as the process is bound to it, answering for
// its ApplicationInfo, package name, class loader and Application from what megler.AppRunner set up. Google Play's PairIP
// hands it to ContextImpl.createAppContext (android.app.ContextImpl) for the app's Context before the Application exists.
package android.app;

import android.content.pm.ApplicationInfo;

/** The app's own package as Android's LoadedApk describes it: one per process here. */
public final class LoadedApk {
    private final ApplicationInfo mApplicationInfo;

    LoadedApk(ApplicationInfo info) { mApplicationInfo = info; }

    public ApplicationInfo getApplicationInfo() { return mApplicationInfo; }
    public String getPackageName() { return mApplicationInfo != null ? mApplicationInfo.packageName : null; }
    public ClassLoader getClassLoader() { return megler.AppRunner.classLoader(); }
    public String getAppDir() { return mApplicationInfo != null ? mApplicationInfo.sourceDir : null; }
    public String getResDir() { return getAppDir(); }
    public String getDataDir() { return mApplicationInfo != null ? mApplicationInfo.dataDir : null; }
    /** The process's Application once it is made (null before), as Android's gives the one it made. */
    public Application makeApplication(boolean forceDefaultAppClass, Instrumentation instrumentation) { return ActivityThread.currentApplication(); }
}

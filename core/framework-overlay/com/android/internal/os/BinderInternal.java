// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden BinderInternal, for the one thing apps want of
// it: getContextObject, the binder of the service manager itself.
//
// Why. Code that wants the package manager's own answer, past whatever an app may have put in the way of PackageManager, goes down to the binders: BinderInternal
// .getContextObject(), ServiceManagerNative.asInterface() of it, getService("package") of that, and IPackageManager.Stub.asInterface() of the binder it gives. 360's packer
// (libjiagu.so, in a great many apps of China) reads its own package's path and signature so in its JNI_OnLoad; with no such class it answered JNI_ERR, and the app ended
// before a line of its own had run: "UnsatisfiedLinkError: JNI_ERR returned from JNI_OnLoad" (IT Home 8.99.10).
package com.android.internal.os;

import android.os.IBinder;
import android.os.SystemClock;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

/** Private and debugging Binder APIs (Android's). */
public class BinderInternal {
    private static WeakReference<GcWatcher> sGcWatcher;
    private static final ArrayList<Runnable> sGcWatchers = new ArrayList<>();
    private static long sLastGcTime;

    /* Told of a collection by being collected, and another one put in its place, as Android's. */
    private static final class GcWatcher {
        @Override protected void finalize() throws Throwable {
            Runnable[] told;
            sLastGcTime = SystemClock.uptimeMillis();
            synchronized (sGcWatchers) { told = sGcWatchers.toArray(new Runnable[0]); }
            for (Runnable r : told) r.run();
            synchronized (sGcWatchers) { sGcWatcher = new WeakReference<>(new GcWatcher()); }
        }
    }

    /** `watcher` run after each collection of the Java heap. (Nothing watches for one until somebody asks.) */
    public static void addGcWatcher(Runnable watcher) {
        synchronized (sGcWatchers) {
            sGcWatchers.add(watcher);
            if (sGcWatcher == null) sGcWatcher = new WeakReference<>(new GcWatcher());
        }
    }

    /** When the last collection was, as uptimeMillis says it; 0 where nobody watched for one. */
    public static long getLastGcTime() { return sLastGcTime; }

    /** The system's "context object": the service manager's binder, by which every other service is found (android.os.ServiceManagerNative). */
    public static final IBinder getContextObject() { return android.os.ServiceManager.meglerContextObject(); }

    public static void forceGc(String reason) { Runtime.getRuntime().gc(); }

    public static final void joinThreadPool() { android.os.Binder.joinThreadPool(); }
    /* (There is no pool of threads for calls here: a call is made on its caller's.) */
    public static final void disableBackgroundScheduling(boolean disable) {}
    public static final void setMaxThreads(int numThreads) {}
}

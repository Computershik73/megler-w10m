// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden
// ResourcesManager, as Android 7 to 9 have it, as far as apps reach into it: the process's one instance (getInstance), and
// the Resources it knows (mResourceReferences, weak references of Android's ArrayList), which it updates when the
// configuration changes. Here that list begins with the app's own Resources, the ones its activities share; a Resources an
// app adds to it is kept there. The updating is the implementations' (android.content.res.ResourcesImpl: every one takes the
// screen's changes), and a Resources an app adds has the implementation of the platform's that it copied, as Facebook's do.
//
// Why. Facebook makes Resources of its own over the activity's (Resources.getImpl, setImpl) and adds them to
// mResourceReferences, by reflection, at an activity's first getResources -- Class.forName("android.app.ResourcesManager"),
// getInstance, the field -- and with no such class its main activity ended the app with ClassNotFoundException as it was
// attached (ContextThemeWrapper.setTheme, issue #33).
//
// And the implementations of the process's resources by what each is made of (mResourceImpls: a key of paths and a configuration,
// android.content.res.ResourcesKey, and the implementation, weakly), brought up to date whenever the instance is asked for. What
// adds an APK to the app's resources goes through them and puts its path among each key's: Kuaishou, whose table lies for the
// most part in an APK it fetches, found no such field, and stayed on its page for missing resources (report 191).
package android.app;

import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.ResourcesImpl;
import android.content.res.ResourcesKey;
import android.util.ArrayMap;
import android.util.DisplayMetrics;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

/** The process's resources, as Android's hidden ResourcesManager has them for the apps that reflect into it. */
public class ResourcesManager {
    private static ResourcesManager sResourcesManager;
    /* Android's: the Resources made so far (and those an app adds), weakly. */
    private final ArrayList<WeakReference<Resources>> mResourceReferences = new ArrayList<>();

    /* Android's: every implementation by what it is made of, weakly. */
    private final ArrayMap<ResourcesKey, WeakReference<ResourcesImpl>> mResourceImpls = new ArrayMap<>();
    /* Android's: what an activity has of its own, by its token; nothing here, where activities share the app's. */
    private final java.util.WeakHashMap<android.os.IBinder, Object> mActivityResourceReferences = new java.util.WeakHashMap<>();
    /* The implementations made since the last time are given their keys, and those gone leave. */
    private void implementations() {
        synchronized (this) {
            final ArrayList<ResourcesImpl> known = new ArrayList<>();
            for (int i = mResourceImpls.size() - 1; i >= 0; i--) {
                final WeakReference<ResourcesImpl> r = mResourceImpls.valueAt(i);
                final ResourcesImpl there = r != null ? r.get() : null;
                if (there == null) mResourceImpls.removeAt(i);
                else known.add(there);
            }
            final ResourcesImpl app = megler.ContextImpl.app().getResources().getImpl();
            for (ResourcesImpl r : ResourcesImpl.meglerLive()) {
                if (known.contains(r)) continue;
                final String[] paths = r.getAssets().getApkPaths();
                final ResourcesKey key = new ResourcesKey(paths.length > 0 ? paths[0] : null, r == app ? megler.Native.splitPaths() : null, null, null, android.view.Display.INVALID_DISPLAY,
                    r == app ? null : r.getConfiguration(), null, null);
                if (!mResourceImpls.containsKey(key)) mResourceImpls.put(key, new WeakReference<>(r));
            }
        }
    }

    private ResourcesManager() {
        Resources app = megler.ContextImpl.app().getResources();
        if (app != null) mResourceReferences.add(new WeakReference<>(app));
    }

    public static ResourcesManager getInstance() {
        synchronized (ResourcesManager.class) {
            if (sResourcesManager == null) sResourcesManager = new ResourcesManager();
            sResourcesManager.implementations();
            return sResourcesManager;
        }
    }

    /** The configuration the process's resources have: the app's own. */
    public Configuration getConfiguration() {
        synchronized (this) {
            return megler.ContextImpl.app().getResources().getConfiguration();
        }
    }

    DisplayMetrics getDisplayMetrics() {
        return megler.ContextImpl.app().getResources().getDisplayMetrics();
    }
}

// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden keeper of the process's windows, for what others take
// from it: the root view of each window, in the order they came (mViews), its layout (mParams), and their names.
//
// Why. Libraries that watch an app's windows reach the list by reflection, and put one of their own in its place that hears of each root as it comes and goes: Square's Curtains
// in LeakCanary, and those that record a session or find leaks (AnkiDroid's debugging part looked for the class, which was not there). The list is this layer's word of what
// windows there are, not what it draws by: that is megler.ViewRoot's.
package android.view;

import java.util.ArrayList;

public final class WindowManagerGlobal {
    private static WindowManagerGlobal sDefaultWindowManager;
    private final Object mLock = new Object();
    private final ArrayList<View> mViews = new ArrayList<View>();
    private final ArrayList<ViewRootImpl> mRoots = new ArrayList<ViewRootImpl>();
    private final ArrayList<WindowManager.LayoutParams> mParams = new ArrayList<WindowManager.LayoutParams>();

    private WindowManagerGlobal() {}

    public static void initialize() {}

    public static WindowManagerGlobal getInstance() {
        synchronized (WindowManagerGlobal.class) {
            if (sDefaultWindowManager == null) sDefaultWindowManager = new WindowManagerGlobal();
            return sDefaultWindowManager;
        }
    }

    /**
     * The window manager's service, for an app of the platform's own (megler.PlatformInterfaces): null for any other, as
     * ActivityManager.getService. Android's Settings asks it for the screen's density, and ended at its page "Display" once this
     * class took the place of Android 9's own, which has it.
     */
    public static IWindowManager getWindowManagerService() { return (IWindowManager) megler.PlatformInterfaces.service("window"); }

    /** Each window's root by the name Android gives it: "<its title>/android.view.ViewRootImpl@<number>". */
    public String[] getViewRootNames() {
        synchronized (mLock) {
            final String[] names = new String[mViews.size()];
            for (int i = 0; i < names.length; i++) names[i] = name(i);
            return names;
        }
    }
    public View getRootView(String name) {
        synchronized (mLock) {
            for (int i = mViews.size() - 1; i >= 0; i--) if (name(i).equals(name)) return mViews.get(i);
        }
        return null;
    }
    private String name(int i) {
        final CharSequence title = i < mParams.size() ? mParams.get(i).getTitle() : null;
        return (title == null || title.length() == 0 ? "" : title) + "/android.view.ViewRootImpl@" + Integer.toHexString(System.identityHashCode(mViews.get(i)));
    }
    /** The roots there are now, those a window was given and has not lost. */
    public ArrayList<View> getWindowViews() { synchronized (mLock) { return new ArrayList<View>(mViews); } }

    public void trimMemory(int level) {}

    /** megler.ViewRoot: a window has come, and one has gone. (Its list may be somebody's own by now, which is told by being changed.) */
    public static void meglerAdded(View root, ViewRootImpl impl, WindowManager.LayoutParams lp) {
        final WindowManagerGlobal g = getInstance();
        synchronized (g.mLock) {
            g.mRoots.add(impl);
            g.mParams.add(lp);
            g.mViews.add(root);
        }
    }
    public static void meglerRemoved(View root) {
        final WindowManagerGlobal g = getInstance();
        synchronized (g.mLock) {
            final int i = g.mViews.indexOf(root);
            if (i < 0) return;
            if (i < g.mParams.size()) g.mParams.remove(i);
            if (i < g.mRoots.size()) g.mRoots.remove(i);
            g.mViews.remove(i);
        }
    }
}

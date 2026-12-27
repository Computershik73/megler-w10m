package megler;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.util.ArrayList;

/**
 * A window's OnBackInvokedDispatcher: the highest-priority callback registered last gets the back gesture. Only where the app's manifest asks for it
 * (android:enableOnBackInvokedCallback, of the activity or else of the application): elsewhere Android takes no callback, and Back is a key
 * that comes to onBackPressed. AndroidX registers its own without asking; taken all the same, Back went past an activity's own
 * onBackPressed and its views' key listeners as soon as a fragment was on the back stack.
 */
public final class BackDispatcher implements OnBackInvokedDispatcher {
    private final ArrayList<Object[]> mCallbacks = new ArrayList<>();
    private final Context mContext;
    private boolean mAsked, mOn;
    private static boolean sSaid;

    public BackDispatcher(Context c) { mContext = c; }

    private boolean on() {
        if (mAsked) return mOn;
        mAsked = true;
        Context c = mContext;
        while (c instanceof ContextWrapper && !(c instanceof Activity)) c = ((ContextWrapper) c).getBaseContext();
        final Activity a = c instanceof Activity ? (Activity) c : null;
        final Manifest.Component k = a == null ? null : Manifest.activity(a.getClass().getName());
        // (A hosted service's activity is none of the app's manifest's.)
        mOn = k != null && k.backCallbacks != null ? k.backCallbacks : (a == null || k != null) && Manifest.backCallbacks;
        return mOn;
    }
    public void registerOnBackInvokedCallback(int priority, OnBackInvokedCallback cb) {
        if (!on()) {
            if (!sSaid) android.util.Log.w("WindowOnBackDispatcher", "OnBackInvokedCallback is not enabled for the application.\nSet 'android:enableOnBackInvokedCallback=\"true\"' in the application manifest.");
            sSaid = true;
            return;
        }
        unregisterOnBackInvokedCallback(cb);
        mCallbacks.add(new Object[] { priority, cb });
    }
    public void unregisterOnBackInvokedCallback(OnBackInvokedCallback cb) { for (int i = mCallbacks.size() - 1; i >= 0; i--) if (mCallbacks.get(i)[1] == cb) mCallbacks.remove(i); }
    /** True when a callback took it. */
    public boolean dispatch() {
        Object[] best = null;
        for (Object[] e : mCallbacks) if (best == null || (Integer) e[0] >= (Integer) best[0]) best = e;
        if (best == null || (Integer) best[0] < 0) return false;
        ((OnBackInvokedCallback) best[1]).onBackInvoked();
        return true;
    }
}

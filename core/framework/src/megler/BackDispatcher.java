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
    private Object[] top() {
        Object[] best = null;
        for (Object[] e : mCallbacks) if (best == null || (Integer) e[0] >= (Integer) best[0]) best = e;
        return best == null || (Integer) best[0] < 0 ? null : best;
    }
    /** True when a callback took it. */
    public boolean dispatch() {
        Object[] best = top();
        if (best == null) return false;
        ((OnBackInvokedCallback) best[1]).onBackInvoked();
        return true;
    }
    /**
     * A KEYCODE_BACK key through the window while OnBackInvoked is enabled, as ViewRootImpl's NativePreImeInputStage does: a
     * plain callback takes the key up (when not canceled); an animation callback hears the key down start it and the key up
     * invoke or cancel it. False when the key goes on to the app (a plain callback's down, or no callback).
     */
    public boolean dispatchKey(android.view.KeyEvent e) {
        if (!on()) return false;
        Object[] best = top();
        if (best == null) return false;
        final OnBackInvokedCallback cb = (OnBackInvokedCallback) best[1];
        if (cb instanceof android.window.OnBackAnimationCallback) {
            final android.window.OnBackAnimationCallback ac = (android.window.OnBackAnimationCallback) cb;
            if (e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                if (e.getRepeatCount() == 0) ac.onBackStarted(new android.window.BackEvent(0f, 0f, 0f, android.window.BackEvent.EDGE_LEFT));
                return false;
            }
            if (e.getAction() == android.view.KeyEvent.ACTION_UP) {
                if (e.isCanceled()) ac.onBackCancelled();
                else { ac.onBackInvoked(); e.cancel(); }
            }
            return false;
        }
        if (e.getAction() == android.view.KeyEvent.ACTION_UP) {
            if (!e.isCanceled()) { cb.onBackInvoked(); e.cancel(); }
        }
        return false;
    }
}

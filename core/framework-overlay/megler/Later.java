/*
 * Megler: what an app's main thread does for Google Play services, which on a phone is another process's work: not before the app is seen.
 *
 * Google Play services run in the app's own process here (megler.MicroG), and their services are made and bound on its main thread, as Android makes a process's services on its main one. An app that binds them as
 * it starts -- nearly every one of Google's, and those with Firebase -- so had GmsCore's Application made and its services created between its activity's onResume and its first frame: Google's Calculator on the
 * BlackBerry Leap, a second of the 3.3 until it was seen, half of that the main thread waiting for another that was attaching GmsCore's Application for the fonts. On Android the answers come when that other process has
 * them, and the app has been drawn long before, as a rule.
 *
 * So such work waits, in its order, until the main thread has been through the app's first frame: one that was drawn, or that the app holds back itself (an OnPreDrawListener that says no, androidx's splash screen: what it
 * waits for may be Google Play services'). It does not wait where nothing of the app's is before it: once the main thread has no message to go on with and no window is to be drawn, as in an app's service or an
 * activity that goes on to another; nor longer than a second. After the first frame all of it is posted at once, as ever.
 *
 * Not for what somebody waits for on the spot (MicroG.bindAsSystemNow, the attaching for a provider). The flag no-later leaves it out.
 */
package megler;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;

final class Later {
    private Later() {}
    /** The longest it waits for the first frame, from the first of it asked for. */
    private static final int MOST_MS = 1000;
    /* What waits; null once the first frame is past, or there is no waiting for it any more. */
    private static ArrayList<Runnable> sWaiting = new ArrayList<>();
    private static long sSince;

    static void onMain(Runnable r) {
        final Handler main = new Handler(Looper.getMainLooper());
        synchronized (Later.class) {
            if (sWaiting != null && Native.flag("no-later")) sWaiting = null;
            if (sWaiting == null) { main.post(r); return; }
            sWaiting.add(r);
            if (sWaiting.size() > 1) return;
            sSince = SystemClock.uptimeMillis();
        }
        main.postDelayed(() -> go("a second has passed"), MOST_MS);
        main.post(() -> Looper.myQueue().addIdleHandler(() -> {
            synchronized (Later.class) { if (sWaiting == null) return false; }
            if (ViewRoot.awaitsFrame()) return true;
            go("the main thread has nothing else to do");
            return false;
        }));
    }
    /** The app's main thread has been through a frame of its windows (ViewRoot.doFrame, the first time). */
    static void framePassed() { go("the app's first frame is past"); }

    private static void go(String why) {
        final ArrayList<Runnable> list;
        synchronized (Later.class) {
            list = sWaiting;
            sWaiting = null;
        }
        if (list == null || list.isEmpty()) return;
        android.util.Log.i("Megler", "Google Play services: " + list.size() + " things of theirs on the main thread waited " + (SystemClock.uptimeMillis() - sSince) + " ms: " + why);
        final Handler main = new Handler(Looper.getMainLooper());
        for (Runnable r : list) main.post(r);
    }
}

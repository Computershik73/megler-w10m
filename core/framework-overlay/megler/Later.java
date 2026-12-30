/*
 * Megler: what an app's main thread does for Google Play services, which on a phone is another process's work: not before the app is seen.
 *
 * Google Play services run in the app's own process here (megler.MicroG), and their services are made and bound on its main thread, as Android makes a process's services on its main one. An app that binds them as
 * it starts -- nearly every one of Google's, and those with Firebase -- so had GmsCore's Application made and its services created between its activity's onResume and its first frame: Google's Calculator on the
 * BlackBerry Leap, a second of the 3.3 until it was seen, half of that the main thread waiting for another that was attaching GmsCore's Application for the fonts. On Android the answers come when that other process has
 * them, and the app has been drawn long before, as a rule.
 *
 * So such work -- a service bound or started, a receiver told -- waits, in its order, until the main thread has been through the app's first frame: one that was drawn, or that the app holds back itself (an OnPreDrawListener that says no, androidx's splash screen: what it
 * waits for may be Google Play services'). It does not wait where nothing of the app's is before it: once the main thread has no message to go on with and no window is to be drawn, as in an app's service or an
 * activity that goes on to another; nor longer than a second. After the first frame all of it is posted at once, as ever.
 *
 * But GmsCore's Application is made before that, where it is not there yet, on a thread of theirs (MicroG.prepare): its flags, its module configuration and what its onCreate waits for are a second and more, and the main
 * thread stood for it right after the app's first frame, or waited for whichever thread was at it. In a BlackBerry Passport's logs of sixty apps the first of their services was bound 1.1 to 5.5 s after the first frame, in
 * ChatGPT, Patreon and Discord 2.5 to 4.9, and what the user touched meanwhile was heard after it. And so it is where an app asks for the first thing of theirs only once it is used, long after that frame (past): the main
 * thread made their Application then, and stood for it in the middle of what the user was doing.
 *
 * Not for what somebody waits for on the spot (MicroG.bindAsSystemNow, the attaching for a provider). The flag no-later leaves it out.
 *
 * And the answer to a binding (answer) is not left to a main thread that waits itself. Google Maps, on a phone signed in to Google, asks for the number of its user's account on a thread of its own, by GoogleAuthUtil, which
 * binds Google Play services' GetToken and waits for the answer; that comes on the main thread, and there the check of Maps' first pages waits for that very thread. On Android the answer has come long before the check. Here
 * it was behind it, held back until the first frame, and Maps stood white at every start (two of a BlackBerry Passport's logs, 0.1.0.84). So where the main thread is found standing in a wait of its own, on a latch, a future or
 * a lock, with such answers behind it, a thread of theirs gives them: it has a looper and plays the part of their process's main thread, whose work goes on whatever an app's main thread does. First the answers whose askers
 * wait for them, then the others. What goes wrong there -- a connection that will be told on the main thread and nowhere else, a service that will be made there -- is done on the main thread after all, once that goes on.
 */
package megler;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;

final class Later {
    private Later() {}
    /** The longest it waits for the first frame, from the first of it asked for. */
    private static final int MOST_MS = 1000;
    /* What waits; null once the first frame is past, or there is no waiting for it any more. sPreparing: it is past, and their Application is being made; sPrepared: that was gone about, whatever came of it. */
    private static ArrayList<Runnable> sWaiting = new ArrayList<>();
    private static boolean sPreparing;
    private static volatile boolean sPrepared;
    private static long sSince;

    static void onMain(Runnable r) {
        final Handler main = new Handler(Looper.getMainLooper());
        final boolean waits;
        synchronized (Later.class) {
            if (sWaiting != null && Native.flag("no-later")) sWaiting = null;
            waits = sWaiting != null;
            if (waits) {
                sWaiting.add(r);
                if (sPreparing || sWaiting.size() > 1) return;
                sSince = SystemClock.uptimeMillis();
            }
        }
        if (!waits) { past(main, r); return; }
        main.postDelayed(() -> go("a second has passed"), MOST_MS);
        main.post(() -> Looper.myQueue().addIdleHandler(() -> {
            synchronized (Later.class) { if (sWaiting == null) return false; }
            if (ViewRoot.awaitsFrame()) return true;
            go("the main thread has nothing else to do");
            return false;
        }));
    }
    /* After the first frame: at once; but the first thing of theirs that is asked for after their Application is made, on that thread of theirs, and what is asked for meanwhile after it. */
    private static void past(Handler main, Runnable r) {
        // (Asked outside the lock: whether they run elsewhere is settled under MicroG's own.)
        final boolean now = sPrepared || MicroG.prepared() || Native.flag("no-later") || Native.flag("no-gms-prepare");
        synchronized (Later.class) {
            if (sWaiting != null) { sWaiting.add(r); return; }
            if (now) { main.post(r); return; }
            sWaiting = new ArrayList<>();
            sWaiting.add(r);
            sPreparing = true;
        }
        prepare();
    }
    private static void prepare() {
        theirs().post(() -> {
            try { MicroG.prepare(); }
            finally { sPrepared = true; letOn(); }
        });
    }
    /** The app's main thread has been through a frame of its windows (ViewRoot.doFrame, the first time). */
    static void framePassed() { go("the app's first frame is past"); }

    private static void go(String why) {
        final int n;
        synchronized (Later.class) {
            if (sWaiting == null || sPreparing) return;
            n = sWaiting.size();
            if (n == 0) { sWaiting = null; return; }
            sPreparing = true;
        }
        android.util.Log.i("Megler", "Google Play services: " + n + " things of theirs on the main thread waited " + (SystemClock.uptimeMillis() - sSince) + " ms: " + why);
        if (MicroG.prepared() || Native.flag("no-gms-prepare")) letOn();
        else prepare();
    }
    private static void letOn() {
        final Handler main = new Handler(Looper.getMainLooper());
        synchronized (Later.class) {
            // (Posted under the lock: what is asked for from here on comes after them.)
            if (sWaiting != null) for (Runnable r : sWaiting) main.post(r);
            sWaiting = null;
            sPreparing = false;
        }
    }
    /** Something of theirs that belongs on their process's main thread and not on the app's. */
    static void onTheirs(Runnable r) { theirs().post(r); }
    /** Whether this is that thread. */
    static synchronized boolean isTheirs() { return sTheirs != null && sTheirs.getLooper() == Looper.myLooper(); }
    /* The thread that plays the part of their process's main one: made at the first need, and again should it have ended. */
    private static Handler sTheirs;
    private static synchronized Handler theirs() {
        if (sTheirs == null || !sTheirs.getLooper().getThread().isAlive()) {
            final HandlerThread t = new HandlerThread("megler-gms-main");
            t.start();
            sTheirs = new Handler(t.getLooper());
        }
        return sTheirs;
    }

    /** An answer to a binding, given on the main thread or, `elsewhere`, on the thread that does it for one that stands: false there when it is to be given on the main thread after all. */
    interface Answer { boolean give(boolean elsewhere); }

    private static final class Due implements Runnable {
        final Answer answer;
        final Thread asker;
        private boolean begun;
        Due(Answer answer, Thread asker) { this.answer = answer; this.asker = asker; }
        synchronized boolean take() { return !begun && (begun = true); }
        @Override public void run() {
            if (!take()) return;
            synchronized (sDue) { sDue.remove(this); }
            answer.give(false);
        }
    }
    /* The answers nobody has begun to give; how many looks in a row have found the main thread standing; the thread that looks, and gives them then. */
    private static final ArrayList<Due> sDue = new ArrayList<>();
    private static int sStood;
    private static boolean sLooks, sSaid;
    private static Handler sLooker;
    /** How often it is looked while an answer is due, and after how many looks that found the main thread standing answers are given elsewhere: those that are waited for, and all. */
    private static final int LOOK_MS = 80, STOOD = 3, STOOD_LONG = 8;

    static void answer(Answer a) { onMain(due(a)); }
    /** The same with no waiting for the first frame: somebody waits for it. */
    static void answerNow(Answer a) { new Handler(Looper.getMainLooper()).post(due(a)); }

    private static Due due(Answer a) {
        final Due due = new Due(a, Thread.currentThread());
        synchronized (sDue) {
            sDue.add(due);
            if (Native.flag("no-answers-elsewhere")) return due;
            final Handler theirs = theirs();
            if (sLooks && theirs == sLooker) return due;
            sLooks = true;
            sLooker = theirs;
            theirs.postDelayed(Later::look, LOOK_MS);
        }
        return due;
    }

    private static void look() {
        final ArrayList<Due> now = new ArrayList<>();
        final boolean stands = Stuck.mainStands();
        final Handler looker;
        synchronized (sDue) {
            looker = sLooker;
            sStood = stands ? sStood + 1 : 0;
            if (sDue.isEmpty()) { sLooks = false; sStood = 0; return; }
            if (sStood >= STOOD) {
                for (Due d : sDue) if (d.asker != Looper.getMainLooper().getThread() && Stuck.waits(d.asker)) now.add(d);
                if (now.isEmpty() && sStood >= STOOD_LONG) now.addAll(sDue);
            }
        }
        for (Due d : now) {
            /* (It goes on: what is left is its own again.) */
            if (!Stuck.mainStands()) break;
            if (!d.take()) continue;
            synchronized (sDue) { sDue.remove(d); }
            if (!sSaid) {
                sSaid = true;
                android.util.Log.i("Megler", "Google Play services: the main thread stands in a wait with " + now.size() + " answer(s) of theirs behind it: given on a thread of theirs, the first to \"" + d.asker.getName() + "\"");
            }
            if (!d.answer.give(true)) new Handler(Looper.getMainLooper()).post(() -> d.answer.give(false));
        }
        looker.postDelayed(Later::look, now.isEmpty() ? LOOK_MS : 10);
    }
}

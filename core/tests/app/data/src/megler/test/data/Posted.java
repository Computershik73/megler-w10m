package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.os.MessageQueue;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** What is posted, and when it is run: the queue's own rules ("message-queue"), and what is posted to views before there is a window and while a layout is asked for ("posted-in-time"). */
final class Posted {
    private static final String NAME = "posted-in-time";
    private static Activity sActivity;
    private Posted() {}

    /** The queue of a thread of its own, held while things are put into it. */
    static String queue() throws Exception {
        final List<String> heard = new ArrayList<>();
        final HandlerThread t = new HandlerThread("queue");
        t.start();
        final Handler h = new Handler(t.getLooper()) {
            @Override public void handleMessage(Message m) { heard.add("message " + m.what); }
        };
        final Object token = new Object();
        StringBuilder said = new StringBuilder();
        CountDownLatch go = held(h);
        // A callback that is null takes nothing away, and one that is posted is an empty message.
        h.sendEmptyMessage(7);
        h.post(() -> heard.add("task"));
        h.removeCallbacks(null);
        h.removeCallbacks(null, token);
        h.post(null);
        h.postAtTime(() -> heard.add("of the token"), token, 0);
        h.postAtTime(() -> heard.add("of the token too"), token, android.os.SystemClock.uptimeMillis());
        h.removeCallbacksAndMessages(token);
        said.append(through(h, go, heard));
        // The front: the last put there is the first.
        go = held(h);
        h.post(() -> heard.add("c"));
        h.postAtFrontOfQueue(() -> heard.add("a"));
        h.postAtFrontOfQueue(() -> heard.add("b"));
        said.append("; ").append(through(h, go, heard));
        // A barrier: what is asynchronous passes, the rest waits until it is gone.
        final MessageQueue q = t.getLooper().getQueue();
        final int barrier = (Integer) MessageQueue.class.getMethod("postSyncBarrier").invoke(q);
        h.post(() -> heard.add("behind"));
        final CountDownLatch passed = new CountDownLatch(1);
        Handler.createAsync(t.getLooper()).postDelayed(() -> { heard.add("passes"); passed.countDown(); }, 100);
        said.append("; barrier: ").append(passed.await(10, TimeUnit.SECONDS)).append(' ').append(heard);
        heard.clear();
        MessageQueue.class.getMethod("removeSyncBarrier", int.class).invoke(q, barrier);
        String again;
        try { MessageQueue.class.getMethod("removeSyncBarrier", int.class).invoke(q, barrier); again = "taken"; } catch (java.lang.reflect.InvocationTargetException e) { again = e.getCause().getClass().getSimpleName(); }
        said.append(' ').append(through(h, null, heard)).append(' ').append(again);
        // Who listens to the loop hears each message and its end.
        final List<String> lines = new ArrayList<>();
        t.getLooper().setMessageLogging(lines::add);
        through(h, null, heard);
        h.sendEmptyMessage(9);
        through(h, null, heard);
        t.getLooper().setMessageLogging(null);
        through(h, null, heard);
        int begun = 0, ended = 0;
        for (String l : lines) { if (l.startsWith(">>>>> Dispatching to Handler (") && l.endsWith(" null: 9")) begun++; if (l.startsWith("<<<<< Finished to Handler (") && l.endsWith(" null")) ended++; }
        said.append("; told=").append(begun).append(',').append(ended);
        t.quit();
        return said.toString();
    }
    private static CountDownLatch held(Handler h) throws InterruptedException {
        final CountDownLatch here = new CountDownLatch(1), go = new CountDownLatch(1);
        h.post(() -> { here.countDown(); try { go.await(); } catch (InterruptedException e) { } });
        here.await();
        return go;
    }
    private static String through(Handler h, CountDownLatch go, List<String> heard) throws InterruptedException {
        final CountDownLatch end = new CountDownLatch(1);
        h.post(end::countDown);
        if (go != null) go.countDown();
        end.await(10, TimeUnit.SECONDS);
        String s = heard.toString();
        heard.clear();
        return s;
    }

    /** What a dialog says of its end by a message (Dialog.mCancelMessage, mDismissMessage), said within this call, for a step that waits for it. */
    static void ended(Dialog d, boolean cancelled) throws ReflectiveOperationException {
        for (String name : cancelled ? new String[] { "mCancelMessage", "mDismissMessage" } : new String[] { "mDismissMessage" }) {
            final java.lang.reflect.Field f = Dialog.class.getDeclaredField(name);
            f.setAccessible(true);
            final Message m = (Message) f.get(d);
            if (m != null) m.getTarget().dispatchMessage(m);
        }
    }
    /** A button of an alert pressed: what it does is said by a message (AlertController), and so is that the alert goes; both within this call. */
    static void pressed(android.app.AlertDialog d, int which) throws ReflectiveOperationException {
        final java.lang.reflect.Field alert = android.app.AlertDialog.class.getDeclaredField("mAlert");
        alert.setAccessible(true);
        final java.lang.reflect.Field of = alert.getType().getDeclaredField(which == android.content.DialogInterface.BUTTON_POSITIVE ? "mButtonPositiveMessage"
            : which == android.content.DialogInterface.BUTTON_NEGATIVE ? "mButtonNegativeMessage" : "mButtonNeutralMessage");
        of.setAccessible(true);
        final Message m = Message.obtain((Message) of.get(alert.get(d)));
        m.getTarget().dispatchMessage(m);
        d.dismiss();
        ended(d, false);
    }
    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final List<String> heard = new ArrayList<>();
        sActivity = a;
        final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        final TextView text = new TextView(a), never = new TextView(a);
        text.setText("one");
        page.addView(text, 200, LinearLayout.LayoutParams.WRAP_CONTENT);
        final Runnable gone = () -> heard.add("taken away");
        // Before there is a window: each is run once the view has been laid out in it, the one taken away and the one of a view that is never shown not at all.
        text.post(() -> heard.add("first " + text.isAttachedToWindow() + " " + text.getWidth() + " " + (text.getHeight() > 0)));
        text.post(gone);
        text.postDelayed(() -> heard.add("later " + text.getWidth()), 40);
        text.postOnAnimation(() -> heard.add("a frame's " + text.getWidth()));
        never.post(() -> heard.add("never"));
        text.removeCallbacks(gone);
        d.setContentView(page);
        Shadows.place(d.getWindow(), 0, 0);
        d.show();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                Animations.is(bad, "before the window", "[first true 200 true, a frame's 200, later 200]", heard);
                heard.clear();
                changed(bad, d, page, text, heard);
            } catch (RuntimeException e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        }, 700);
    }
    private static int sTries;
    private static boolean frameAwaited() {
        try {
            java.lang.reflect.Method m = Class.forName("megler.ViewRoot").getDeclaredMethod("awaitsFrame");
            m.setAccessible(true);
            return (Boolean) m.invoke(null);
        } catch (ReflectiveOperationException e) { return false; }
    }
    /** While a layout is asked for: what is posted after it was asked sees it done; what had been posted before, does not. */
    private static void changed(StringBuilder bad, Dialog d, LinearLayout page, TextView text, List<String> heard) {
        final Handler main = new Handler(Looper.getMainLooper());
        /* (Where a frame is on its way already, for something that still moves, the first message is behind its barrier and comes after the layout, as on Android: not now, then.) */
        if (frameAwaited() && ++sTries < 100) {
            main.postDelayed(() -> changed(bad, d, page, text, heard), 10);
            return;
        }
        if (sTries > 0) Log.i("DataTest", NAME + ": a frame was on its way " + sTries + " times");
        final int one = text.getHeight();
        final TextView added = new TextView(page.getContext());
        added.setText("more");
        main.post(() -> heard.add("asked before " + (text.getHeight() == one)));
        text.setText("one\ntwo\nthree");
        text.post(() -> heard.add("the view's " + (text.getHeight() > 2 * one) + " " + text.getLineCount()));
        main.post(() -> heard.add("a handler's " + (text.getHeight() > 2 * one)));
        added.post(() -> heard.add("a new view's " + added.getWidth()));
        page.addView(added, new FrameLayout.LayoutParams(120, 30));
        main.postDelayed(() -> {
            try {
                Animations.is(bad, "with a layout asked for", "[asked before true, the view's true 3, a handler's true, a new view's 120]", heard);
                // Who listens to the dialog hears of its end once what ended it is through.
                heard.clear();
                d.setOnDismissListener(gone -> heard.add("told " + (gone == d)));
                d.dismiss();
                heard.add("dismissed");
                main.post(() -> {
                    Animations.is(bad, "a dialog's end", "[dismissed, told true]", heard);
                    Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                    held(sActivity);
                });
            } catch (RuntimeException e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        }, 500);
    }
    /** A frame that who is asked before it holds back is not drawn until that says yes: a splash that stays until there is something to see. */
    private static void held(Activity a) {
        final View decor = a.getWindow().getDecorView();
        final List<String> heard = new ArrayList<>();
        final android.view.ViewTreeObserver.OnDrawListener drawn = () -> heard.add("drawn");
        decor.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                final boolean yes = heard.size() == 3;
                heard.add(yes ? "yes" : "no");
                if (yes) decor.getViewTreeObserver().removeOnPreDrawListener(this);
                return yes;
            }
        });
        decor.getViewTreeObserver().addOnDrawListener(drawn);
        decor.invalidate();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            decor.getViewTreeObserver().removeOnDrawListener(drawn);
            final String is = heard.size() > 5 ? heard.subList(0, 5).toString() : heard.toString();
            Log.i("DataTest", "frame-held " + ("[no, no, no, yes, drawn]".equals(is) ? "ok" : "FAILED " + heard));
            Edges.start(a);
        }, 600);
    }
}

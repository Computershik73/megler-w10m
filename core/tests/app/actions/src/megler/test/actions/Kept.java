package megler.test.actions;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.Fragment;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;

/**
 * An activity made again in its place, as a turned screen has it: its dialog (showDialog) with what was written in it and what it was asked for with, a fragment that is kept, and
 * one within another that is made again. Then keys the app sends itself from a thread: a word into the dialog's field, Back for the dialog, Back for the activity.
 */
public class Kept extends Activity {
    static final StringBuilder heard = new StringBuilder();
    static Kept now;
    static Stays stays;
    static int made;
    static volatile String sent;

    public static class Stays extends Fragment {
        int created;
        @Override public void onCreate(Bundle state) { super.onCreate(state); setRetainInstance(true); created++; }
    }
    public static class Outer extends Fragment {
        @Override public void onCreate(Bundle state) {
            super.onCreate(state);
            if (state == null) {
                final Inner in = new Inner();
                final Bundle args = new Bundle();
                args.putString("name", "within");
                in.setArguments(args);
                getChildFragmentManager().beginTransaction().add(in, "in").commit();
            }
        }
    }
    public static class Inner extends Fragment {
        String was = "new";
        @Override public void onCreate(Bundle state) { super.onCreate(state); if (state != null) was = state.getString("was"); }
        @Override public void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putString("was", "saved"); }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        now = this;
        made++;
        setContentView(new FrameLayout(this));
        if (state != null) return;
        getFragmentManager().beginTransaction().add(stays = new Stays(), "stays").add(new Outer(), "outer").commit();
        final Bundle args = new Bundle();
        args.putString("who", "Ann");
        showDialog(7, args);
    }
    @Override protected Dialog onCreateDialog(int id, Bundle args) {
        heard.append(" made ").append(args.getString("who"));
        final EditText field = new EditText(this);
        field.setId(android.R.id.edit);
        field.setSingleLine();
        return new AlertDialog.Builder(this).setTitle("To " + args.getString("who")).setView(field).create();
    }
    private Dialog mDialog;
    @Override protected void onPrepareDialog(int id, Dialog d, Bundle args) {
        super.onPrepareDialog(id, d, args);
        mDialog = d;
        heard.append(" ready ").append(args.getString("who"));
        d.setOnCancelListener(x -> heard.append(" cancelled"));
    }
    EditText field() { return mDialog.findViewById(android.R.id.edit); }
    boolean dialogShown() { return mDialog != null && mDialog.isShowing(); }
    @Override protected void onDestroy() { heard.append(isChangingConfigurations() ? " again" : " over"); super.onDestroy(); }
    String fragments() {
        final Fragment again = getFragmentManager().findFragmentByTag("stays"), outer = getFragmentManager().findFragmentByTag("outer");
        final Inner in = outer == null ? null : (Inner) outer.getChildFragmentManager().findFragmentByTag("in");
        return (again == stays && again != null ? "the same, made " + stays.created + ", here " + (stays.getActivity() == this) : "another " + again) + "; "
            + (in == null ? "none" : in.getArguments().getString("name") + " " + in.was + " in " + (in.getParentFragment() == outer));
    }

    /** From a thread, each call when the one before it has returned; the main thread is refused. */
    void keys() {
        sent = null;
        String refused = "not refused";
        try { new Instrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_A); } catch (RuntimeException e) { refused = "refused"; }
        final String r = refused;
        new Thread(() -> {
            final StringBuilder b = new StringBuilder(r);
            try {
                final Instrumentation i = new Instrumentation();
                i.sendStringSync(" Hi5");
                b.append(", written ").append(field().getText());
                i.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                i.waitForIdleSync();
                b.append(", then the dialog ").append(dialogShown() ? "there" : "gone").append(isFinishing() ? " and the activity" : "");
                i.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                b.append(", then finishing ").append(isFinishing());
            } catch (Throwable e) { Log.w("ActionsTest", "keys", e); b.append(' ').append(e); }
            sent = b.toString();
        }, "keys").start();
    }

    /** A screen that looks like a dialog, nothing in it that takes a touch: one within it, as the shell gives one, leaves it there; one beside it, sent by the app itself, puts it away. */
    public static class Small extends Activity {
        static volatile String said;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            setContentView(new View(this), new ViewGroup.LayoutParams(200, 200));
        }
        @Override public void onWindowFocusChanged(boolean has) {
            super.onWindowFocusChanged(has);
            if (!has || said != null) return;
            said = "";
            final View decor = getWindow().getDecorView();
            decor.post(() -> {
                final int[] at = new int[2];
                decor.getLocationOnScreen(at);
                final float x = at[0] + decor.getWidth() / 2f, y = at[1] + decor.getHeight() / 2f;
                new Thread(() -> {
                    final String within = tap(false, x, y), beside = tap(true, at[0] / 2f, at[1] / 2f);
                    said = "within it " + within + ", beside it " + beside;
                }, "taps").start();
            });
        }
        private String tap(boolean own, float x, float y) {
            final long t = SystemClock.uptimeMillis();
            touch(own, MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0));
            final String down = isFinishing() ? "going" : "there";
            touch(own, MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0));
            return down + "/" + (isFinishing() ? "gone" : "there");
        }
        private void touch(boolean own, MotionEvent e) {
            if (own) { new Instrumentation().sendPointerSync(e); return; }
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            runOnUiThread(() -> {
                try { Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class).invoke(null, e); }
                catch (ReflectiveOperationException x) { Log.w("ActionsTest", "touch", x); }
                done.countDown();
            });
            try { done.await(); } catch (InterruptedException x) { Thread.currentThread().interrupt(); }
        }
    }
}

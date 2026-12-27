package megler.test.data;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

/**
 * A screen another one covers (step covered-screen): on Android its window is hidden, not taken away. Its views stay attached,
 * hear once that they are not seen, and once that they are again; what is posted to them runs, their window's insets are
 * known, a SurfaceView's surface goes and comes, a TextureView's texture stays, a layout asked for waits; and a list is
 * touched as before once the screen is back. The covered one brought to the front lies over the other. One that ends leaves
 * its window after its onDestroy; and where that takes all its views out and one of them fails as it leaves the window, which
 * the app catches, none of them is left to be taken out again.
 */
public final class Covers {
    private static final String NAME = "covered-screen";
    private static final StringBuilder sBad = new StringBuilder();
    private static final java.util.ArrayList<String> sHeard = new java.util.ArrayList<>();
    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static Below sBelow;
    private static Above sAbove;
    private static Runnable sThen;
    private static String sWaits = "";
    private static int sStage;

    private Covers() {}
    private static void is(String what, Object want, Object got) { if (!String.valueOf(want).equals(String.valueOf(got))) sBad.append(what).append(": ").append(got).append(", not ").append(want).append("; "); }
    private static void heard(String what) { sHeard.add(what); }
    private static String all() { final String s = String.join(" ", sHeard); sHeard.clear(); return s; }
    private interface Is { boolean so(); }
    private interface Checks { void run() throws ReflectiveOperationException; }
    /* What is waited for comes, 20 s at the most; then the checks, `after` ms later. */
    private static void when(final String what, final Is is, final int after, final Checks then) {
        final long until = SystemClock.uptimeMillis() + 20000;
        sWaits = what;
        sMain.post(new Runnable() {
            @Override public void run() {
                if (!is.so() && SystemClock.uptimeMillis() < until) { sMain.postDelayed(this, 20); return; }
                if (!is.so()) sBad.append(what).append(" did not come; ");
                sMain.postDelayed(() -> {
                    try { then.run(); } catch (ReflectiveOperationException | RuntimeException e) { Log.i("DataTest", NAME + " FAILED " + sBad + e, e); }
                }, after);
            }
        });
    }
    static void start(Activity a, Runnable then) {
        sThen = then;
        a.startActivity(new Intent(a, Below.class));
        when("the screen", () -> sBelow != null && sBelow.word.isLaidOut() && sBelow.surface.getHolder().getSurface().isValid() && sBelow.texture.isAvailable() && sBelow.hasWindowFocus(), 100, () -> {
            is("what it heard as it came", "attached window=0 shown=true", all());
            sBelow.kept = sBelow.texture.getSurfaceTexture();
            sBelow.field.requestFocus();
            sBelow.startActivity(new Intent(sBelow, Above.class));
            covered();
        });
    }
    private static void covered() {
        when("the one over it", () -> sAbove != null && sAbove.word.isLaidOut() && sBelow.stopped, 100, () -> {
            final TextView v = sBelow.word;
            is("what a covered screen hears", "stopped window=8 shown=false", all());
            is("whether it is attached, and seen", "true 8 true", v.isAttachedToWindow() + " " + v.getWindowVisibility() + " " + v.isShown());
            is("what it knows of its window", "true true true", (v.getRootWindowInsets() != null) + " " + (v.getWindowToken() != null) + " " + v.getViewTreeObserver().isAlive());
            is("its surface", false, sBelow.surface.getHolder().getSurface().isValid());
            is("its texture", "true true 0", sBelow.texture.isAvailable() + " " + (sBelow.texture.getSurfaceTexture() == sBelow.kept) + " " + sBelow.gone);
            final int was = v.getWidth();
            final boolean[] ran = new boolean[1];
            v.setText("as long a line as fits into the width of a screen");
            v.post(() -> ran[0] = true);
            when("what is posted to a covered view", () -> ran[0], 100, () -> {
                is("a layout asked for while it is covered", "true " + was, v.isLayoutRequested() + " " + v.getWidth());
                sAbove.finish();
                back(was);
            });
        });
    }
    private static void back(int was) {
        when("the screen again", () -> !sBelow.stopped && sBelow.resumes == 2 && sBelow.hasWindowFocus() && !sBelow.word.isLayoutRequested() && sBelow.surface.getHolder().getSurface().isValid(), 100, () -> {
            is("what it hears as it comes back", "started window=0 shown=true", all());
            is("the layout asked for", true, sBelow.word.getWidth() > was);
            is("its texture and its focus", "true true true", (sBelow.texture.getSurfaceTexture() == sBelow.kept) + " " + sBelow.field.isFocused() + " " + (sBelow.gone == 0));
            tap(sBelow.list, 1);
            when("a touch of its list", () -> sBelow.clicked == 1, 0, () -> {
                // Covered once more, and brought to the front by the one over it.
                sAbove = null;
                sBelow.startActivity(new Intent(sBelow, Above.class));
                when("the one over it again", () -> sAbove != null && sAbove.word.isLaidOut() && sBelow.stopped && sAbove.hasWindowFocus(), 100, () -> {
                    sHeard.clear();
                    sAbove.startActivity(new Intent(sAbove, Below.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                    when("the lower one brought to the front", () -> !sBelow.stopped && sBelow.hasWindowFocus() && sAbove.stopped, 100, () -> {
                        is("what the two hear", "started window=0 shown=true", all());
                        is("whether each is seen", "0 8", sBelow.word.getWindowVisibility() + " " + sAbove.word.getWindowVisibility());
                        tap(sBelow.list, 2);
                        when("a touch of the list in front", () -> sBelow.clicked == 2, 0, () -> {
                            sBelow.finish();
                            ended();
                        });
                    });
                });
            });
        });
    }
    private static void ended() {
        when("the end of the lower one", () -> sBelow.isDestroyed() && !sBelow.word.isAttachedToWindow() && sAbove.hasWindowFocus(), 100, () -> {
            final String said = all();
            is("its window after its end", true, said.endsWith("destroyed detached") && said.indexOf("window=8") == said.lastIndexOf("window=8") && said.contains("window=8 shown=false"));
            if (!said.endsWith("destroyed detached")) sBad.append(said).append("; ");
            is("the other one", "0 true", sAbove.word.getWindowVisibility() + " " + sAbove.word.isAttachedToWindow());
            sAbove.finish();
            when("the first screen", () -> sAbove.isDestroyed(), 100, () -> {
                is("a view that fails as it goes, let go of by its app", "as it goes, 0 left; went 1 time", sAbove.said + "; went " + sAbove.went + " time" + (sAbove.went == 1 ? "" : "s"));
                Log.i("DataTest", NAME + " " + (sBad.length() == 0 ? "ok" : "FAILED " + sBad));
                sBelow = null;
                sAbove = null;
                sThen.run();
            });
        });
    }
    /* A finger on a row of a list, down and up. */
    private static void tap(ListView of, int row) throws ReflectiveOperationException {
        final int[] at = new int[2];
        final View v = of.getChildAt(row);
        v.getLocationOnScreen(at);
        final long down = SystemClock.uptimeMillis();
        touch(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, at[0] + v.getWidth() / 2, at[1] + v.getHeight() / 2, 0));
        touch(MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, at[0] + v.getWidth() / 2, at[1] + v.getHeight() / 2, 0));
    }
    private static void touch(MotionEvent e) throws ReflectiveOperationException { Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class).invoke(null, e); }

    /* A view that says what it hears of its window. */
    private static final class Word extends TextView {
        private final boolean says;
        Word(Context c, String text, boolean says) { super(c); this.says = says; setText(text); }
        private void say(String what) { if (says) heard(what); }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); say("attached"); }
        @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); say("detached"); }
        @Override protected void onWindowVisibilityChanged(int v) { super.onWindowVisibilityChanged(v); say("window=" + v); }
        @Override public void onVisibilityAggregated(boolean v) { super.onVisibilityAggregated(v); say("shown=" + v); }
    }
    public static final class Below extends Activity implements SurfaceHolder.Callback, TextureView.SurfaceTextureListener {
        Word word;
        SurfaceView surface;
        TextureView texture;
        SurfaceTexture kept;
        EditText field;
        ListView list;
        boolean stopped;
        int resumes, clicked, gone;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            final LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            word = new Word(this, "short", true);
            surface = new SurfaceView(this);
            surface.getHolder().addCallback(this);
            texture = new TextureView(this);
            texture.setSurfaceTextureListener(this);
            field = new EditText(this);
            list = new ListView(this);
            list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new String[] { "none", "one", "two", "three" }));
            list.setOnItemClickListener((l, v, at, id) -> clicked = at);
            page.addView(word, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            page.addView(surface, 40, 40);
            page.addView(texture, 40, 40);
            page.addView(field, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            page.addView(list, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            setContentView(page);
            getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            sBelow = this;
        }
        @Override protected void onRestart() { super.onRestart(); heard("started"); }
        @Override protected void onStart() { super.onStart(); stopped = false; }
        @Override protected void onResume() { super.onResume(); resumes++; }
        @Override protected void onStop() { super.onStop(); stopped = true; heard("stopped"); }
        @Override protected void onDestroy() { super.onDestroy(); heard("destroyed"); }
        @Override public void surfaceCreated(SurfaceHolder h) {}
        @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int height) {}
        @Override public void surfaceDestroyed(SurfaceHolder h) {}
        @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {}
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {}
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { gone++; return true; }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {}
    }
    public static final class Above extends Activity {
        Word word;
        boolean stopped;
        int went;
        String said = "nothing";
        private LinearLayout page;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            page = new LinearLayout(this);
            page.addView(word = new Word(this, "over it", false));
            page.addView(new View(this) { @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); went++; throw new IllegalStateException("as it goes"); } }, 1, 1);
            page.addView(new View(this), 1, 1);
            setContentView(page);
            sAbove = this;
        }
        @Override protected void onStart() { super.onStart(); stopped = false; }
        @Override protected void onStop() { super.onStop(); stopped = true; }
        @Override protected void onDestroy() {
            super.onDestroy();
            try { page.removeAllViews(); } catch (IllegalStateException e) { said = e.getMessage() + ", " + page.getChildCount() + " left"; }
        }
    }
}

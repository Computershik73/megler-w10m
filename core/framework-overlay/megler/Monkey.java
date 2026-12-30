package megler;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.regex.Pattern;

/**
 * For the tests alone, in no package (tools/build-framework.sh, MEGLER_TEST_TOOLS=1): with the flag "monkey" it uses an app as a person who tries everything
 * does -- presses what it has not pressed yet, types into its fields, scrolls, holds, and goes back --, sixty times, one a turn once the app stands
 * still, and says each in the log. What says that it agrees, signs in, sends, buys, deletes or shares is left alone.
 */
public final class Monkey implements Runnable {
    private static final Pattern NOT = Pattern.compile("\\b(accept|agree|allow|consent|sign|log ?in|log ?on|register|buy|donat\\w*|purchas\\w*|send|delet\\w*|remov\\w*|uninstall|erase|reset|pay|"
        + "subscri\\w*|share|install|call|rate|review|terms|privacy|licen[cs]e|upgrade|premium|sponsor|support us)\\b", Pattern.CASE_INSENSITIVE);
    private static final int STEPS = 60, TURN = 700;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Random mRandom = new Random(7);
    private final Map<String, Integer> mDone = new HashMap<>();
    private final List<String> mPages = new ArrayList<>();
    private int mStep;
    private static Method sDeliver;

    static void start() { new Monkey().begin(); }
    private void begin() { mHandler.postDelayed(this, 8000); }

    @Override public void run() {
        if (mStep >= STEPS) { Log.i("Monkey", "done " + mStep + " steps, pages " + mPages); return; }
        mStep++;
        try { step(); } catch (ReflectiveOperationException e) { Log.w("Monkey", "it cannot go on", e); return; }
        mHandler.postDelayed(this, TURN);
    }

    /* The window that hears a touch, the last put up that takes one. */
    private static View window() {
        View top = null;
        for (View v : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
            final ViewGroup.LayoutParams p = v.getLayoutParams();
            if (p instanceof WindowManager.LayoutParams) {
                final WindowManager.LayoutParams w = (WindowManager.LayoutParams) p;
                if (w.type == WindowManager.LayoutParams.TYPE_TOAST || (w.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) continue;
            }
            if (v.isShown() && v.getWidth() > 0) top = v;
        }
        return top;
    }
    private static String page(View window) {
        for (Context c = window.getContext(); c instanceof ContextWrapper; c = ((ContextWrapper) c).getBaseContext()) if (c instanceof Activity) return c.getClass().getSimpleName();
        final Activity a = AppRunner.top();
        return a == null ? "?" : a.getClass().getSimpleName();
    }
    private static void words(View v, StringBuilder b) {
        if (v.getContentDescription() != null) b.append(v.getContentDescription()).append(' ');
        if (v instanceof TextView) b.append(((TextView) v).getText()).append(' ');
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount() && b.length() < 200; i++) words(((ViewGroup) v).getChildAt(i), b);
    }
    private static boolean onScreen(View v, View window, Rect r) {
        if (!v.isShown() || v.getAlpha() == 0 || !v.getGlobalVisibleRect(r) || r.width() < 8 || r.height() < 8) return false;
        final int[] at = new int[2];
        window.getLocationOnScreen(at);
        r.offset(at[0], at[1]);
        return true;
    }
    private static void what(View v, View window, List<View> press, List<View> scroll) {
        final Rect r = new Rect();
        if (v.getVisibility() != View.VISIBLE || !v.isEnabled() && !(v instanceof ViewGroup)) return;
        if (v.isEnabled() && (v.isClickable() || v.isLongClickable() || v.getParent() instanceof AdapterView || v instanceof EditText) && onScreen(v, window, r)) press.add(v);
        if ((v.canScrollVertically(1) || v.canScrollHorizontally(1) || v.canScrollVertically(-1)) && onScreen(v, window, r) && r.height() > 60) scroll.add(v);
        /* (Compose's page is one view, whose buttons only it knows.) */
        if (v.getClass().getName().endsWith("AndroidComposeView") && onScreen(v, window, r)) for (int i = 0; i < 3; i++) press.add(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) what(((ViewGroup) v).getChildAt(i), window, press, scroll);
    }

    private void step() throws ReflectiveOperationException {
        final View w = window();
        if (w == null) { say("no window"); return; }
        final String page = page(w);
        if (!mPages.contains(page)) mPages.add(page);
        final boolean inside = AppRunner.stackSize() > 1 || w.getLayoutParams() instanceof WindowManager.LayoutParams && ((WindowManager.LayoutParams) w.getLayoutParams()).type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION;
        final int dice = mRandom.nextInt(100);
        if (inside && dice < 12) { say(page + ": back"); send(5, 0, 0, 0); return; }
        final List<View> press = new ArrayList<>(), scroll = new ArrayList<>();
        what(w, w, press, scroll);
        if (dice < 22 && !scroll.isEmpty()) {
            final View v = scroll.get(mRandom.nextInt(scroll.size()));
            final Rect r = new Rect();
            onScreen(v, w, r);
            final boolean side = !v.canScrollVertically(1) && !v.canScrollVertically(-1);
            say(page + ": scrolls " + name(v));
            if (side) drag(r.right - r.width() / 8, r.centerY(), r.left + r.width() / 8, r.centerY());
            else if (dice < 18) drag(r.centerX(), r.bottom - r.height() / 6, r.centerX(), r.top + r.height() / 6);
            else drag(r.centerX(), r.top + r.height() / 6, r.centerX(), r.bottom - r.height() / 6);
            return;
        }
        /* What was pressed least, the first of them by chance. */
        View best = null;
        String key = null;
        int least = Integer.MAX_VALUE, n = 0;
        for (View v : press) {
            final StringBuilder b = new StringBuilder();
            words(v, b);
            if (NOT.matcher(b).find()) continue;
            final String k = page + "/" + name(v) + "/" + b.toString().toLowerCase(Locale.ROOT);
            final int had = mDone.containsKey(k) ? mDone.get(k) : 0;
            if (had > least) continue;
            if (had < least) { least = had; n = 0; }
            if (mRandom.nextInt(++n) == 0) { best = v; key = k; }
        }
        if (best == null || least > 3) {
            if (inside) { say(page + ": back, nothing new here"); send(5, 0, 0, 0); return; }
            if (best == null) { say(page + ": nothing to press"); return; }
        }
        mDone.put(key, least + 1);
        final Rect r = new Rect();
        onScreen(best, w, r);
        float x = r.exactCenterX(), y = r.exactCenterY();
        if (best.getClass().getName().endsWith("AndroidComposeView")) { x = r.left + mRandom.nextInt(r.width()); y = r.top + mRandom.nextInt(r.height()); }
        if (best instanceof EditText && best.isFocused()) {
            final InputConnection in = best.onCreateInputConnection(new EditorInfo());
            say(page + ": types into " + name(best));
            if (in != null) in.commitText("Abc 12", 1);
            return;
        }
        final boolean hold = best.isLongClickable() && mRandom.nextInt(6) == 0;
        say(page + ": " + (hold ? "holds " : "presses ") + key.substring(key.indexOf('/') + 1) + " at " + (int) x + "," + (int) y);
        send(0, 0, x, y);
        final float px = x, py = y;
        mHandler.postDelayed(() -> { try { send(2, 0, px, py); } catch (ReflectiveOperationException e) { Log.w("Monkey", "the finger is not let go", e); } }, hold ? 600 : 60);
    }
    private static String name(View v) {
        String id = "";
        try { if (v.getId() > 0) id = "#" + v.getResources().getResourceEntryName(v.getId()); } catch (RuntimeException e) { }
        final String c = v.getClass().getName();
        return c.substring(c.lastIndexOf('.') + 1) + id;
    }
    private void say(String what) { Log.i("Monkey", mStep + ". " + what.replace('\n', ' ')); }

    private void drag(final int x, final int y, final int tx, final int ty) throws ReflectiveOperationException {
        send(0, 0, x, y);
        for (int i = 1; i <= 8; i++) {
            final int k = i;
            mHandler.postDelayed(() -> {
                try { send(k == 8 ? 2 : 1, 0, x + (tx - x) * k / 8f, y + (ty - y) * k / 8f); } catch (ReflectiveOperationException e) { Log.w("Monkey", "the finger is not moved", e); }
            }, 16 * i);
        }
    }
    /* As the shell hands them over (AppRunner.deliver): 0 down, 1 moved, 2 up, 5 the key Back. */
    private static void send(int phase, int id, float x, float y) throws ReflectiveOperationException {
        if (sDeliver == null) { sDeliver = AppRunner.class.getDeclaredMethod("deliver", int[].class); sDeliver.setAccessible(true); }
        final long t = SystemClock.uptimeMillis();
        try { sDeliver.invoke(null, (Object) new int[] { 1, phase, id, Float.floatToIntBits(x), Float.floatToIntBits(y), (int) t, (int) (t >> 32) }); }
        catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
            if (e.getCause() instanceof Error) throw (Error) e.getCause();
            throw e;
        }
    }
}

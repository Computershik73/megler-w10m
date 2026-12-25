package megler.test.data;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager.LayoutParams;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * What the keyboard types to, and when it comes and goes with a window, as Android's InputMethodManager and the service behind it have it: what each state
 * of a window's softInputMode does as the window opens; the keyboard going from field to field with the focus, staying for a field that lost it to none,
 * and left alone by a dialog that takes no text; what an app may ask of it, and for which view; and a view that takes no text, which hears keys. (The
 * test types those once this says "keyboard-states typing": mg_java_tests.c.) And a window that adds another as it hears that it has lost the focus, as
 * DAVA's DavaActivity does: megler.ViewRoot walked the list of windows as it told them, and World of Tanks Blitz's consent banner never came up whole, a
 * ConcurrentModificationException out of Dialog.show.
 */
final class Keyboards {
    private static final String NAME = "keyboard-states";

    /** Two fields and a button, in a window of a softInputMode; the first field with the focus or not. */
    private static final class Page extends Dialog {
        final EditText f, g;
        final Button b;
        final List<Boolean> focus = new ArrayList<>();
        View adds;
        Page(Activity a, int mode, boolean focused) {
            super(a, android.R.style.Theme_Material_Light_Dialog);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            getWindow().setSoftInputMode(mode);
            LinearLayout l = new LinearLayout(a);
            l.setOrientation(LinearLayout.VERTICAL);
            l.addView(f = new EditText(a), 300, 60);
            l.addView(g = new EditText(a), 300, 60);
            l.addView(b = new Button(a), 300, 60);
            f.setInputType(InputType.TYPE_CLASS_TEXT);
            g.setInputType(InputType.TYPE_CLASS_NUMBER);
            b.setFocusableInTouchMode(true);
            setContentView(l);
            if (focused) f.requestFocus();
        }
        @Override public void onWindowFocusChanged(boolean has) {
            super.onWindowFocusChanged(has);
            if (focus != null) focus.add(has);
            if (has || adds == null || adds.isAttachedToWindow()) return;
            getWindow().getWindowManager().addView(adds, new LayoutParams(8, 8, LayoutParams.TYPE_APPLICATION, LayoutParams.FLAG_NOT_FOCUSABLE, android.graphics.PixelFormat.TRANSLUCENT));
        }
    }

    private Keyboards() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static Object keyboard(String what) throws ReflectiveOperationException { return Class.forName("megler.InputMethods").getMethod(what).invoke(null); }
    /** Whether it is up; which view of the page it types to, or its window; and whether as text or as keys. */
    private static String now(Page p) throws ReflectiveOperationException {
        Object v = keyboard("focused");
        return ((Boolean) keyboard("shown") ? "up" : "down") + (v == p.f ? " f" : v == p.g ? " g" : v == p.b ? " b" : v == p.getWindow().getDecorView() ? " window" : " elsewhere")
                + ((Boolean) keyboard("accepts") ? " text" : " keys");
    }

    private static final int ROOM = LayoutParams.SOFT_INPUT_ADJUST_RESIZE, NO_ROOM = LayoutParams.SOFT_INPUT_ADJUST_PAN;
    private static final Object[][] OPENED = {
        { ROOM, true, "up f text" }, { NO_ROOM, true, "down f text" }, { ROOM, false, "down window keys" },
        { LayoutParams.SOFT_INPUT_STATE_VISIBLE | NO_ROOM, true, "up f text" }, { LayoutParams.SOFT_INPUT_STATE_VISIBLE | ROOM, false, "down window keys" },
        { LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | NO_ROOM, true, "up f text" }, { LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | ROOM, true, "down f text" },
        { LayoutParams.SOFT_INPUT_STATE_HIDDEN | ROOM, true, "down f text" }, { LayoutParams.SOFT_INPUT_STATE_UNCHANGED | ROOM, true, "down f text" },
    };
    static void start(Activity a) { opened(a, new StringBuilder(), 0); }
    private static void opened(Activity a, StringBuilder bad, int i) {
        if (i == OPENED.length) { within(a, bad); return; }
        Object[] o = OPENED[i];
        Page p = new Page(a, (Integer) o[0], (Boolean) o[1]);
        p.show();
        Focus.laid(NAME, p, bad, () -> {
            is(bad, "opened as 0x" + Integer.toHexString((Integer) o[0]) + ((Boolean) o[1] ? "" : " without the focus"), o[2], now(p));
            p.dismiss();
            is(bad, "then closed", "false false", keyboard("shown") + " " + (keyboard("focused") == p.f));
            opened(a, bad, i + 1);
        });
    }
    private static void within(Activity a, StringBuilder bad) {
        final InputMethodManager m = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        final Page p = new Page(a, ROOM, true);
        p.show();
        Focus.laid(NAME, p, bad, () -> {
            is(bad, "its first field", "up f text", now(p));
            p.g.requestFocus();
            is(bad, "on to the second", "up g text", now(p));
            p.g.clearFocus();
            is(bad, "which lets go of it", "null up g text", p.getCurrentFocus() + " " + now(p));
            is(bad, "asked for by the first", "false up g text", m.showSoftInput(p.f, 0) + " " + now(p));
            p.g.requestFocus();
            final AlertDialog told = new AlertDialog.Builder(a).setMessage("no text here").create();
            told.show();
            Focus.laid(NAME, told, bad, () -> {
                is(bad, "a dialog without text over it", "up g text false", now(p) + " " + p.g.hasWindowFocus());
                told.dismiss();
                is(bad, "gone again", "up g text true", now(p) + " " + p.g.hasWindowFocus());
                final Page over = new Page(a, ROOM, false);
                p.adds = new View(a);
                p.focus.clear();
                over.show();
                Focus.laid(NAME, over, bad, () -> {
                    is(bad, "a page over it", "down window keys", now(over));
                    is(bad, "a window added as it came", "[false] [true] true true", p.focus + " " + over.focus + " " + p.adds.isAttachedToWindow() + " " + over.getWindow().getDecorView().hasWindowFocus());
                    p.getWindow().getWindowManager().removeView(p.adds);
                    p.adds = null;
                    over.dismiss();
                    is(bad, "gone again", "down g text", now(p));
                    asked(a, bad, p, m);
                });
            });
        });
    }
    private static void asked(Activity a, StringBuilder bad, Page p, InputMethodManager m) throws ReflectiveOperationException {
        is(bad, "asked for", "true up g text", m.showSoftInput(p.g, 0) + " " + now(p));
        is(bad, "sent away by another window", "false up g text", m.hideSoftInputFromWindow(a.getWindow().getDecorView().getWindowToken(), 0) + " " + now(p));
        is(bad, "or only if nobody asked", "false up g text", m.hideSoftInputFromWindow(p.g.getWindowToken(), InputMethodManager.HIDE_IMPLICIT_ONLY) + " " + now(p));
        is(bad, "by its own", "true down g text", m.hideSoftInputFromWindow(p.g.getWindowToken(), InputMethodManager.HIDE_NOT_ALWAYS) + " " + now(p));
        m.showSoftInput(p.g, 0);
        ((LinearLayout) p.g.getParent()).removeView(p.g);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                is(bad, "its field taken away: on to the first", "up f text", now(p));
                ((LinearLayout) p.f.getParent()).removeView(p.f);
                is(bad, "that one too: on to what takes no text", "up b keys", now(p));
                m.hideSoftInputFromWindow(p.b.getWindowToken(), 0);
                final List<String> heard = new ArrayList<>();
                p.b.setOnKeyListener((v, code, e) -> { heard.add(KeyEvent.keyCodeToString(code).substring(8) + " " + e.getAction()); return true; });
                p.b.requestFocus();
                is(bad, "a button asks", "true up b keys", m.showSoftInput(p.b, 0) + " " + now(p));
                // Opened not to be focused, and made so once it is there, as full-screen games do it.
                final Page late = new Page(a, ROOM, true);
                late.getWindow().addFlags(LayoutParams.FLAG_NOT_FOCUSABLE);
                late.show();
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                  try {
                    is(bad, "a page that is not to be focused", "[] up b keys", late.focus + " " + now(p));
                    late.getWindow().clearFlags(LayoutParams.FLAG_NOT_FOCUSABLE);
                    is(bad, "and then is", "[true] up f text", late.focus + " " + now(late));
                    late.dismiss();
                    m.showSoftInput(p.b, 0);
                    Log.i("DataTest", NAME + " typing");
                    typed(a, bad, p, heard, 0);
                  } catch (ReflectiveOperationException | RuntimeException e) {
                    Log.i("DataTest", NAME + " FAILED " + bad + e, e);
                  }
                }, 500);
            } catch (ReflectiveOperationException | RuntimeException e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        });
    }
    private static final String TYPED = "[A 0, A 1, SHIFT_LEFT 0, B 0, B 1, SHIFT_LEFT 1, DEL 0, DEL 1, C 0, C 1, ENTER 0, ENTER 1]";
    private static void typed(Activity a, StringBuilder bad, Page p, List<String> heard, int waited) {
        if (heard.size() < 12 && waited < 2400) { new Handler(Looper.getMainLooper()).postDelayed(() -> typed(a, bad, p, heard, waited + 1), 50); return; }
        is(bad, "typed to the button", TYPED, heard);
        ((LinearLayout) p.b.getParent()).removeView(p.b);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                is(bad, "the last taken away", "false null", keyboard("shown") + " " + keyboard("focused"));
            } catch (ReflectiveOperationException e) {
                bad.append(e);
            }
            p.dismiss();
            Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
            ListKeys.start(a);
        });
    }
}

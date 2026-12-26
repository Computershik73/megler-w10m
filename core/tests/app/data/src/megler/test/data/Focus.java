package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.FocusFinder;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * The focus as on Android 14: who is next in each direction, by where the views lie, by what an app names, and in reading order; who can have
 * it and who loses it (all: views in no window). And in a window (start): the touch mode, which a key ends and a finger begins; the first
 * focus; the arrows, Tab, and Ctrl+Tab from group to group; where the focus goes when its view is disabled, hidden or taken out; and what a
 * key does that no view takes. (No key moved the focus; what had lost it, nobody had.)
 */
final class Focus {
    private static final int DOWN = View.FOCUS_DOWN, UP = View.FOCUS_UP, LEFT = View.FOCUS_LEFT, RIGHT = View.FOCUS_RIGHT, FORWARD = View.FOCUS_FORWARD, BACKWARD = View.FOCUS_BACKWARD;
    private static final int SHIFT = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON, CTRL = KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;

    private Focus() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    // ---- views in no window, which are in the touch mode
    /** A group as the root of a window's views is one: a search for the next view ends there. */
    static void root(ViewGroup g) throws ReflectiveOperationException { View.class.getMethod("setIsRootNamespace", boolean.class).invoke(g, true); }
    private static View at(FrameLayout in, String name, int l, int t, int r, int b) {
        View v = new View(in.getContext());
        v.setTag(name);
        v.setId(View.generateViewId());
        v.setFocusableInTouchMode(true);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(r - l, b - t);
        p.leftMargin = l;
        p.topMargin = t;
        in.addView(v, p);
        return v;
    }
    private static FrameLayout page(Context c) {
        FrameLayout f = new FrameLayout(c);
        f.setTag("page");
        return f;
    }
    private static void lay(View v, int w, int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
    }
    private static Object name(View v) { return v == null ? "none" : v.getTag() != null ? v.getTag() : v.getClass().getSimpleName(); }
    private static Object next(ViewGroup root, View from, int dir) { return name(FocusFinder.getInstance().findNextFocus(root, from, dir)); }

    static String all(Context c) {
        StringBuilder bad = new StringBuilder();
        try {
            nearest(bad, c);
            named(bad, c);
            order(bad, c);
            who(bad, c);
            before(bad, c);
            scrolled(bad, c);
        } catch (Exception | LinkageError e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }

    private static void nearest(StringBuilder bad, Context c) {
        FrameLayout page = page(c);
        View from = at(page, "from", 200, 200, 250, 250);
        at(page, "beside", 260, 260, 300, 300);         /* nearest going right, but not straight ahead */
        at(page, "ahead", 350, 240, 400, 280);
        at(page, "under", 210, 330, 240, 360);          /* straight ahead going down, but wholly behind the next */
        at(page, "aside", 100, 255, 190, 300);
        at(page, "over", 0, 0, 400, 20);
        at(page, "left", 20, 210, 60, 230);
        lay(page, 400, 400);
        is(bad, "right", "ahead", next(page, from, RIGHT));
        is(bad, "down", "beside", next(page, from, DOWN));
        is(bad, "up", "over", next(page, from, UP));
        is(bad, "left", "left", next(page, from, LEFT));
        is(bad, "right of the last", "none", next(page, page.findViewWithTag("over"), RIGHT));
        is(bad, "down from the top edge", "over", name(FocusFinder.getInstance().findNextFocusFromRect(page, new Rect(0, -10, 400, -5), DOWN)));
        is(bad, "from nowhere: down, up, right, left", "over under over ahead", next(page, null, DOWN) + " " + next(page, null, UP) + " " + next(page, null, RIGHT) + " " + next(page, null, LEFT));
        // (Two straight ahead: by 13 times the way there squared and the way aside squared.)
        page = page(c);
        from = at(page, "from", 0, 100, 40, 140);
        at(page, "near and aside", 60, 20, 100, 105);
        at(page, "far and level", 64, 100, 104, 140);
        lay(page, 200, 200);
        is(bad, "two ahead", "far and level", next(page, from, RIGHT));
    }

    private static void named(StringBuilder bad, Context c) {
        FrameLayout page = page(c);
        View a = at(page, "a", 0, 0, 50, 50), b = at(page, "b", 100, 0, 150, 50), far = at(page, "far", 0, 300, 50, 350);
        lay(page, 400, 400);
        is(bad, "nothing named", "b", next(page, a, RIGHT));
        a.setNextFocusRightId(far.getId());
        is(bad, "named", "far", next(page, a, RIGHT));
        far.setVisibility(View.INVISIBLE);
        far.setNextFocusRightId(b.getId());
        is(bad, "the one named names another", "b", next(page, a, RIGHT));
        b.setVisibility(View.INVISIBLE);
        b.setNextFocusRightId(far.getId());
        is(bad, "a ring of what is not there", "none", next(page, a, RIGHT));
        b.setVisibility(View.VISIBLE);
        far.setVisibility(View.VISIBLE);
        a.setNextFocusRightId(View.NO_ID);
        a.setNextFocusForwardId(far.getId());
        is(bad, "forward, and back from there", "far a", next(page, a, FORWARD) + " " + next(page, far, BACKWARD));
        // (The nearest of that id: from the view out.)
        FrameLayout inner = new FrameLayout(c);
        page.addView(inner, new FrameLayout.LayoutParams(400, 400));
        View one = at(inner, "one", 200, 0, 250, 50), two = at(inner, "two", 300, 0, 350, 50);
        two.setId(far.getId());
        one.setNextFocusDownId(far.getId());
        lay(page, 400, 400);
        is(bad, "one id twice", "two", next(page, one, DOWN));
    }

    private static String walk(ViewGroup root, View from, int dir, int steps) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < steps && from != null; i++) {
            from = FocusFinder.getInstance().findNextFocus(root, from, dir);
            s.append(i > 0 ? " " : "").append(name(from));
        }
        return s.toString();
    }
    private static void order(StringBuilder bad, Context c) throws ReflectiveOperationException {
        // (Added in another order than they lie; "b" begins a little lower than "a", in its row still.)
        FrameLayout page = page(c);
        View e = at(page, "e", 0, 100, 50, 150), b = at(page, "b", 100, 10, 150, 60), a = at(page, "a", 0, 0, 50, 50), d = at(page, "d", 200, 90, 250, 130), last = at(page, "f", 0, 200, 50, 250);
        FrameLayout group = new FrameLayout(c);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(100, 50);
        p.leftMargin = 300;
        page.addView(group, 0, p);
        at(group, "g2", 50, 0, 100, 50);
        at(group, "g1", 0, 0, 50, 50);
        lay(page, 400, 400);
        is(bad, "forward", "b g1 g2 e d f a", walk(page, a, FORWARD, 7));
        is(bad, "backward", "f d e g2 g1 b a", walk(page, a, BACKWARD, 7));
        ArrayList<View> found = page.getFocusables(FORWARD);
        StringBuilder s = new StringBuilder();
        for (View v : found) s.append(name(v)).append(' ');
        is(bad, "what can have it", "a b g1 g2 e d f ", s);
        // (A chain stands where its first view does.)
        b.setNextFocusForwardId(last.getId());
        last.setNextFocusForwardId(e.getId());
        is(bad, "forward along a chain", "b f e g1 g2 d a", walk(page, a, FORWARD, 7));
        is(bad, "backward along it", "d g2 g1 e f b a", walk(page, a, BACKWARD, 7));
        is(bad, "one alone", "none none", next(group, null, LEFT).equals("g2") ? next(only(c), null, FORWARD) + " " + next(only(c), null, BACKWARD) : next(group, null, LEFT));
        root(page);
        is(bad, "a view asked", "b e", name(a.focusSearch(FORWARD)) + " " + name(a.focusSearch(DOWN)));
        // (Asked for it, a group goes by its children's order, not by where they lie.)
        is(bad, "a group that comes first", "page", asked(page, ViewGroup.FOCUS_BEFORE_DESCENDANTS));
        is(bad, "a group that comes after", "g2", asked(page, ViewGroup.FOCUS_AFTER_DESCENDANTS));
        is(bad, "a group that shuts its views out", "page", asked(page, ViewGroup.FOCUS_BLOCK_DESCENDANTS));
    }
    private static ViewGroup only(Context c) {
        FrameLayout page = page(c);
        at(page, "only", 0, 0, 50, 50);
        lay(page, 100, 100);
        return page;
    }
    private static Object asked(FrameLayout page, int how) {
        page.clearFocus();
        page.setFocusableInTouchMode(true);
        page.setDescendantFocusability(how);
        page.requestFocus();
        Object got = name(page.findFocus());
        page.clearFocus();
        page.setFocusable(false);
        page.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        return got;
    }

    private static void who(StringBuilder bad, Context c) {
        View v = new View(c);
        is(bad, "a view", "16 false false false", v.getFocusable() + " " + v.isFocusable() + " " + v.isFocusableInTouchMode() + " " + v.hasFocusable());
        v.setOnClickListener(x -> { });
        is(bad, "one that can be clicked", "16 true true false", v.getFocusable() + " " + v.isFocusable() + " " + v.hasFocusable() + " " + v.hasExplicitFocusable());
        v.setClickable(false);
        is(bad, "no more", "16 false", v.getFocusable() + " " + v.isFocusable());
        v.setFocusable(true);
        is(bad, "one made focusable", "1 true true", v.getFocusable() + " " + v.isFocusable() + " " + v.hasExplicitFocusable());
        v.setFocusable(false);
        v.setClickable(true);
        is(bad, "one that is not to be", "0 false", v.getFocusable() + " " + v.isFocusable());
        v.setFocusableInTouchMode(true);
        is(bad, "one focusable in touch mode", "1 true true", v.getFocusable() + " " + v.isFocusable() + " " + v.isFocusableInTouchMode());
        v.setFocusable(View.FOCUSABLE_AUTO);
        is(bad, "by itself again", "16 true true", v.getFocusable() + " " + v.isFocusable() + " " + v.isFocusableInTouchMode());
        v.setFocusable(View.NOT_FOCUSABLE);
        is(bad, "not at all", "0 false false", v.getFocusable() + " " + v.isFocusable() + " " + v.isFocusableInTouchMode());

        FrameLayout page = page(c);
        View a = at(page, "a", 0, 0, 50, 50), b = at(page, "b", 0, 60, 50, 110);
        List<String> heard = new ArrayList<>();
        for (View x : new View[] { a, b }) x.setOnFocusChangeListener((w, has) -> heard.add((has ? "+" : "-") + w.getTag()));
        lay(page, 100, 200);
        is(bad, "the first from above", "true a", page.requestFocus(DOWN) + " " + name(page.findFocus()));
        page.clearFocus();
        is(bad, "the last from below", "true b", page.requestFocus(UP) + " " + name(page.findFocus()));
        a.requestFocus();
        is(bad, "one after the other", "a [+a, -a, +b, -b, +a]", name(page.getFocusedChild()) + " " + heard);
        a.setEnabled(false);
        is(bad, "disabled", "false false", a.isFocused() + " " + page.hasFocus());
        a.setEnabled(true);
        a.requestFocus();
        a.setFocusable(false);
        is(bad, "made not focusable", "false", page.hasFocus());
        a.setFocusableInTouchMode(true);
        a.requestFocus();
        a.setVisibility(View.INVISIBLE);
        is(bad, "hidden", "false false", page.hasFocus() + " " + a.requestFocus());
        a.setVisibility(View.VISIBLE);
        a.requestFocus();
        a.layout(0, 0, 0, 0);
        is(bad, "with no size", "false false", page.hasFocus() + " " + a.requestFocus());
        a.layout(0, 0, 50, 50);
        a.requestFocus();
        page.removeView(a);
        is(bad, "taken out: the next one has it", "b false", name(page.findFocus()) + " " + a.isFocused());
        page.addView(a, 0);
        page.clearFocus();
        is(bad, "cleared, in the touch mode", "none", name(page.findFocus()));
        // The one that is to have it first, wherever it is.
        FrameLayout in = new FrameLayout(c);
        View deep = at(in, "deep", 0, 120, 50, 170);
        deep.setFocusedByDefault(true);
        page.addView(in);
        is(bad, "first by default", "true deep", page.restoreDefaultFocus() + " " + name(page.findFocus()));
        page.clearFocus();
        deep.setFocusedByDefault(false);
        is(bad, "no more by default", "true a", page.restoreDefaultFocus() + " " + name(page.findFocus()));
        page.clearFocus();
        // The groups for the keyboard, one after the other, and what is in none.
        ViewGroup bar = new FrameLayout(c), foot = new FrameLayout(c);
        bar.setTag("bar");
        foot.setTag("foot");
        at((FrameLayout) bar, "one", 0, 0, 20, 20);
        at((FrameLayout) foot, "two", 0, 0, 20, 20);
        bar.setKeyboardNavigationCluster(true);
        foot.setKeyboardNavigationCluster(true);
        FrameLayout.LayoutParams low = new FrameLayout.LayoutParams(20, 20);
        low.topMargin = 180;
        page.addView(foot, low);
        page.addView(bar, new FrameLayout.LayoutParams(20, 20));
        lay(page, 100, 200);
        FocusFinder f = FocusFinder.getInstance();
        try {
            java.lang.reflect.Method m = FocusFinder.class.getMethod("findNextKeyboardNavigationCluster", View.class, View.class, int.class);
            is(bad, "groups forward", "bar foot page", name((View) m.invoke(f, page, null, FORWARD)) + " " + name((View) m.invoke(f, page, bar, FORWARD)) + " " + name((View) m.invoke(f, page, foot, FORWARD)));
            is(bad, "groups backward", "foot bar page", name((View) m.invoke(f, page, null, BACKWARD)) + " " + name((View) m.invoke(f, page, foot, BACKWARD)) + " " + name((View) m.invoke(f, page, bar, BACKWARD)));
        } catch (ReflectiveOperationException e) {
            bad.append(e).append("; ");
        }
        // A field an app makes a button of keeps what its layout says of the focus.
        View field = android.view.LayoutInflater.from(c).inflate(R.layout.focus_field, null);
        is(bad, "a field with focusable=\"false\"", "false false true true", field.isFocusable() + " " + field.isFocusableInTouchMode() + " " + field.isClickable() + " " + field.isEnabled());
        TextView text = new TextView(c);
        text.setTextIsSelectable(true);
        is(bad, "a text to select in", "1 true true true", text.getFocusable() + " " + text.isFocusable() + " " + text.isFocusableInTouchMode() + " " + text.isClickable());
    }

    /** The focus asked for before the layout, as an activity's onCreate does: a view that turns out to have no size gives it up. */
    private static void before(StringBuilder bad, Context c) {
        FrameLayout page = page(c);
        View a = at(page, "a", 0, 0, 0, 50), b = at(page, "b", 0, 60, 50, 110);
        is(bad, "before the layout", "true a", page.requestFocus() + " " + name(page.findFocus()));
        lay(page, 100, 200);
        is(bad, "laid out with no size, in no window", "none", name(page.findFocus()));
        is(bad, "laid out", "true true", a.isLaidOut() + " " + b.isLaidOut());
        b.requestLayout();
        is(bad, "asked to be again", "true true", b.isLaidOut() + " " + b.isLayoutRequested());
    }

    /**
     * A page that scrolls: an arrow goes to the next view where that is near, scrolls by half a page where it is not, and Page and Home take the focus
     * along. (The page is as long as what is on it, 530, whatever its LayoutParams say.)
     */
    private static void scrolled(StringBuilder bad, Context c) {
        FrameLayout page = page(c);
        View a = at(page, "a", 0, 10, 50, 40);
        at(page, "b", 0, 120, 50, 150);
        at(page, "c", 0, 500, 50, 530);
        ScrollView s = new ScrollView(c);
        s.setTag("scroll");
        s.setFocusableInTouchMode(true);
        s.setSmoothScrollingEnabled(false);
        s.addView(page, new FrameLayout.LayoutParams(100, 600));
        lay(s, 100, 100);
        StringBuilder went = new StringBuilder();
        s.requestFocus();
        went.append(name(s.findFocus()));
        for (int code : new int[] { DOWN_KEY, DOWN_KEY, DOWN_KEY, DOWN_KEY, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MOVE_HOME, UP_KEY }) {
            boolean took = s.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            went.append(took ? ", " : ", no ").append(name(s.findFocus())).append(' ').append(s.getScrollY());
        }
        is(bad, "a page's keys", "a, b 50, b 100, b 150, scroll 200, c 430, scroll 330, a 0, no a 0", went);
        s.clearFocus();
        page.removeView(a);
        s.clearFocus();
        s.requestFocus();
        is(bad, "a page nothing of which is in sight", "scroll 0", name(s.findFocus()) + " " + s.getScrollY());
        page = page(c);
        at(page, "a", 10, 0, 40, 50);
        at(page, "b", 120, 0, 150, 50);
        at(page, "c", 500, 0, 530, 50);
        HorizontalScrollView h = new HorizontalScrollView(c);
        h.setTag("scroll");
        h.setFocusableInTouchMode(true);
        h.setSmoothScrollingEnabled(false);
        h.addView(page, new FrameLayout.LayoutParams(600, 100));
        lay(h, 100, 100);
        h.requestFocus();
        went.setLength(0);
        went.append(name(h.findFocus()));
        for (int code : new int[] { KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT }) {
            boolean took = h.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            went.append(took ? ", " : ", no ").append(name(h.findFocus())).append(' ').append(h.getScrollX());
        }
        is(bad, "sideways", "a, b 50, b 100, b 150, scroll 200, b 120", went);
        h.fullScroll(RIGHT);
        is(bad, "all the way right", "c 430", name(h.findFocus()) + " " + h.getScrollX());
    }
    private static final int DOWN_KEY = KeyEvent.KEYCODE_DPAD_DOWN, UP_KEY = KeyEvent.KEYCODE_DPAD_UP;

    // ---- in a window
    private static final class Page extends Dialog {
        final List<String> keys = new ArrayList<>(), modes = new ArrayList<>(), went = new ArrayList<>();
        Page(Activity a) {
            super(a, android.R.style.Theme_Material_Light_Dialog);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            setContentView(R.layout.focus);
            Shadows.place(getWindow(), 0, 0);
            getWindow().setLayout(300, 240);
            ViewTreeObserver o = getWindow().getDecorView().getViewTreeObserver();
            o.addOnTouchModeChangeListener(in -> modes.add(in ? "touch" : "keys"));
            o.addOnGlobalFocusChangeListener((was, is) -> went.add(name(was) + ">" + name(is)));
        }
        String name(View v) {
            if (v == null) return "none";
            if (v.getId() == View.NO_ID) return v.getClass().getSimpleName();
            return getContext().getResources().getResourceEntryName(v.getId()).replace("focus_", "");
        }
        String now() { return name(getCurrentFocus()); }
        <T extends View> T view(int id) { return findViewById(id); }
        /* (Shift+Tab is offered as a shortcut too, before it moves the focus.) */
        @Override public boolean onKeyShortcut(int code, KeyEvent e) {
            if (code != KeyEvent.KEYCODE_TAB) keys.add("shortcut " + KeyEvent.keyCodeToString(code));
            return code == KeyEvent.KEYCODE_K;
        }
    }
    static boolean send(int action, int code, int meta) throws ReflectiveOperationException {
        long now = SystemClock.uptimeMillis();
        return (Boolean) Class.forName("megler.ViewRoot").getMethod("dispatchKey", KeyEvent.class).invoke(null, new KeyEvent(now, now, action, code, 0, meta));
    }
    /** Pressed and let go; whether pressing it did something. */
    private static boolean key(int code, int meta) throws ReflectiveOperationException {
        boolean took = send(KeyEvent.ACTION_DOWN, code, meta);
        send(KeyEvent.ACTION_UP, code, meta);
        return took;
    }
    /** The view with the focus after each of these. */
    private static String after(Page p, int meta, int... codes) throws ReflectiveOperationException {
        StringBuilder s = new StringBuilder();
        for (int code : codes) {
            key(code, meta);
            s.append(s.length() > 0 ? " " : "").append(p.now());
        }
        return s.toString();
    }
    static void touch(float x, float y) throws ReflectiveOperationException {
        long now = SystemClock.uptimeMillis();
        java.lang.reflect.Method m = Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class);
        m.invoke(null, MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0));
        m.invoke(null, MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_CANCEL, x, y, 0));
    }
    private static void target(int sdk) throws ReflectiveOperationException { Class.forName("megler.Manifest").getField("targetSdk").setInt(null, sdk); }

    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final Page p = new Page(a);
        p.show();
        laid(p, bad, () -> {
            keys(bad, p);
            p.dismiss();
            /* A group asked for it in onCreate, whose first view turns out to have no size: its next one has it. */
            final FrameLayout page = page(a);
            at(page, "a", 0, 0, 0, 50);
            at(page, "b", 0, 60, 50, 110);
            final Dialog zero = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
            zero.setContentView(page);
            is(bad, "before the layout", "true a", page.requestFocus() + " " + name(page.findFocus()));
            zero.show();
            laid(zero, bad, () -> {
                is(bad, "laid out with no size", "b", name(page.findFocus()));
                zero.dismiss();
                target(27);
                final Page old = new Page(a);
                old.show();
                laid(old, bad, () -> {
                    before28(bad, old);
                    old.dismiss();
                    target(28);
                    Log.i("DataTest", "focus-keys " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                    Fields.start(a);
                });
            });
        });
    }
    interface Checks { void run() throws Exception; }
    private static void laid(Dialog p, StringBuilder bad, Checks then) { laid("focus-keys", p, bad, then); }
    static void laid(String name, Dialog p, StringBuilder bad, Checks then) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            View decor = p.getWindow().getDecorView();
            if (!decor.hasWindowFocus() || decor.getHeight() == 0 || decor.isLayoutRequested()) { laid(name, p, bad, then); return; }
            // (After what the layout itself posted: a list tells of the row it chose so, and on a busy PC the frame may have come only now.)
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    then.run();
                } catch (Exception | LinkageError e) {
                    Throwable t = e.getCause() != null ? e.getCause() : e;
                    Log.i("DataTest", name + " FAILED " + bad + t + " at " + (t.getStackTrace().length > 0 ? t.getStackTrace()[0] : "?"), t);
                }
            });
        }, 60);
    }

    private static void keys(StringBuilder bad, Page p) throws ReflectiveOperationException {
        final int tab = KeyEvent.KEYCODE_TAB, up = KeyEvent.KEYCODE_DPAD_UP, down = KeyEvent.KEYCODE_DPAD_DOWN, right = KeyEvent.KEYCODE_DPAD_RIGHT, left = KeyEvent.KEYCODE_DPAD_LEFT;
        final View a = p.view(R.id.focus_a), b = p.view(R.id.focus_b), e = p.view(R.id.focus_e), f = p.view(R.id.focus_f);
        final EditText field = p.view(R.id.focus_field);
        final ViewGroup row = p.view(R.id.focus_row);
        touch(250, 60);
        p.modes.clear();
        p.went.clear();
        is(bad, "at its opening, in the touch mode", "none false false", p.now() + " " + a.requestFocus() + " " + e.requestFocus());
        is(bad, "the first key", "true e false", send(KeyEvent.ACTION_DOWN, down, 0) + " " + p.now() + " " + a.isInTouchMode());
        send(KeyEvent.ACTION_UP, down, 0);
        is(bad, "its listeners", "[keys] [none>e]", p.modes + " " + p.went);
        is(bad, "Tab", "field f a b e", after(p, 0, tab, tab, tab, tab, tab));
        is(bad, "Shift+Tab", "b a f field e", after(p, SHIFT, tab, tab, tab, tab, tab));
        // (Right of the last there is nothing level with it, and the nearest that way is far up. A keyboard's arrow in a text stays in it.)
        is(bad, "the arrows", "f e field field", after(p, 0, down, up, up, up));
        f.requestFocus();
        is(bad, "the arrows aside", "b a field", after(p, 0, right, left, down));
        a.requestFocus();
        is(bad, "the arrows in a row", "b b field", after(p, 0, right, right, down));
        p.went.clear();
        a.requestFocus();
        is(bad, "a change told once", "[field>a]", p.went);
        is(bad, "Ctrl+Tab to the toolbar, and in it", "up menu up menu", after(p, CTRL, tab) + " " + after(p, 0, right, tab, right));
        is(bad, "Ctrl+Tab back, there again, back", "a menu a", after(p, CTRL, tab, tab) + " " + after(p, CTRL | SHIFT, tab));
        // Lost, out of the touch mode: the first that can have it.
        a.setEnabled(false);
        is(bad, "disabled", "b", p.now());
        a.setEnabled(true);
        row.removeView(b);
        is(bad, "taken out", "a", p.now());
        a.setVisibility(View.INVISIBLE);
        is(bad, "hidden", "field", p.now());
        field.setFocusable(false);
        is(bad, "made not focusable", "e", p.now());
        e.setVisibility(View.GONE);
        is(bad, "gone", "f", p.now());
        f.setClickable(false);
        is(bad, "focusable no more: nothing is left", "none", p.now());
        f.setClickable(true);
        is(bad, "focusable again", "f", p.now());
        a.setVisibility(View.VISIBLE);
        is(bad, "another back", "f", p.now());
        p.modes.clear();
        p.went.clear();
        touch(250, 60);
        is(bad, "a finger", "none true [touch] [f>none]", p.now() + " " + a.isInTouchMode() + " " + p.modes + " " + p.went);
        // What a key does that no view takes.
        final List<String> heard = p.keys;
        a.setOnKeyListener((v, code, k) -> { heard.add("a " + KeyEvent.keyCodeToString(code) + " " + k.getAction()); return false; });
        row.setOnKeyListener((v, code, k) -> { heard.add("row"); return false; });
        key(KeyEvent.KEYCODE_X, 0);
        is(bad, "a letter in the touch mode", "a false [a KEYCODE_X 0, a KEYCODE_X 1]", p.now() + " " + a.isInTouchMode() + " " + heard);
        heard.clear();
        key(KeyEvent.KEYCODE_K, CTRL);
        is(bad, "a shortcut", "[a KEYCODE_K 0, shortcut KEYCODE_K, a KEYCODE_K 1]", heard);
        heard.clear();
        View.OnUnhandledKeyEventListener takes = (v, k) -> { heard.add("page " + k.getAction()); return true; };
        View page = p.view(R.id.focus_page);
        page.addOnUnhandledKeyEventListener(takes);
        key(KeyEvent.KEYCODE_F5, 0);
        is(bad, "a key nobody takes", "[a KEYCODE_F5 0, page 0, page 1]", heard);
        page.removeOnUnhandledKeyEventListener(takes);
        heard.clear();
        final int[] clicks = new int[2];
        a.setOnClickListener(v -> clicks[0]++);
        row.setOnClickListener(v -> clicks[1]++);
        key(KeyEvent.KEYCODE_ENTER, 0);
        key(KeyEvent.KEYCODE_SPACE, 0);
        key(KeyEvent.KEYCODE_DPAD_CENTER, CTRL);
        is(bad, "Enter, Space, and the centre with Ctrl", "2 0 a", clicks[0] + " " + clicks[1] + " " + p.now());
        is(bad, "left of all", "false a", key(left, 0) + " " + p.now());
        touch(250, 60);
    }

    /** An app for Android 8.1 or earlier: something in its windows has the focus whenever something can, in the touch mode too. */
    private static void before28(StringBuilder bad, Page p) throws ReflectiveOperationException {
        final EditText field = p.view(R.id.focus_field);
        final Class<?> input = Class.forName("megler.InputMethods");
        is(bad, "target 27: the first field", "field true true", p.now() + " " + field.isInTouchMode() + " " + (input.getMethod("focused").invoke(null) == field));
        field.clearFocus();
        is(bad, "target 27: cleared", "field", p.now());
        field.setEnabled(false);
        is(bad, "target 27: disabled", "none", p.now());
        field.setEnabled(true);
        is(bad, "target 27: enabled", "field true", p.now() + " " + (input.getMethod("focused").invoke(null) == field));
    }
}

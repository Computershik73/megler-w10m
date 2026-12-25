package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.FrameLayout;
import android.widget.ListPopupWindow;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

/** What drops down from a view: a popup that goes with it, above it where there is no room below; a spinner's rows; what a field offers as it is written in, and its keys. */
final class Drops {
    private static final String NAME = "dropped-down";
    private Drops() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private interface Checks { void run() throws ReflectiveOperationException; }
    private static void later(StringBuilder bad, int ms, Checks then) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try { then.run(); } catch (ReflectiveOperationException | RuntimeException e) { Log.i("DataTest", NAME + " FAILED " + bad + e, e); }
        }, ms);
    }
    private static String place(View v) { final int[] at = new int[2]; v.getLocationOnScreen(at); return at[0] + "," + at[1]; }
    private static String from(View of, View v) { final int[] a = new int[2], b = new int[2]; of.getLocationOnScreen(a); v.getLocationOnScreen(b); return (b[0] - a[0]) + "," + (b[1] - a[1]); }
    private static void touch(View of, float x, float y) throws ReflectiveOperationException {
        final int[] at = new int[2];
        of.getLocationOnScreen(at);
        final long now = SystemClock.uptimeMillis();
        final java.lang.reflect.Method m = Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class);
        m.invoke(null, MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, at[0] + x, at[1] + y, 0));
        m.invoke(null, MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, at[0] + x, at[1] + y, 0));
    }
    private static int flags(PopupWindow p) { return ((WindowManager.LayoutParams) p.getContentView().getRootView().getLayoutParams()).flags; }

    /** A page that scrolls, a view on it, and room for others. */
    private static final class Page extends Dialog {
        final ScrollView scroll;
        final FrameLayout all;
        final View anchor;
        int clicks;
        Page(Activity a) {
            super(a, android.R.style.Theme_Material_Light_NoActionBar);
            scroll = new ScrollView(a);
            all = new FrameLayout(a) { @Override protected void onMeasure(int w, int h) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(2000, MeasureSpec.EXACTLY)); } };
            anchor = new View(a);
            anchor.setOnClickListener(v -> clicks++);
            put(anchor, 40, 300, 100, 50);
            scroll.addView(all);
            setContentView(scroll);
        }
        void put(View v, int x, int y, int w, int h) { final FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h); p.leftMargin = x; p.topMargin = y; all.addView(v, p); }
    }
    private static View box(Activity a, int w, int h) {
        final View v = new View(a);
        v.setLayoutParams(new ViewGroup.LayoutParams(w, h));
        return v;
    }

    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final Page p = new Page(a);
        p.show();
        Focus.laid(NAME, p, bad, () -> {
            final StateListDrawable ground = new StateListDrawable();
            ground.addState(new int[] { android.R.attr.state_above_anchor }, new InsetDrawable(new ColorDrawable(Color.RED), 0, 0, 0, 7));
            ground.addState(new int[0], new InsetDrawable(new ColorDrawable(Color.BLUE), 0, 5, 0, 0));
            final PopupWindow w = new PopupWindow(box(a, 60, 40), 60, 40);
            w.setBackgroundDrawable(ground);
            w.showAsDropDown(p.anchor, 3, 4);
            later(bad, 300, () -> {
                is(bad, "under it, with room for its background", "3,59 false", from(p.anchor, w.getContentView()) + " " + w.isAboveAnchor());
                p.scroll.scrollTo(0, 120);
                later(bad, 200, () -> {
                    is(bad, "goes with it as the page is scrolled", "3,59", from(p.anchor, w.getContentView()));
                    /* (Lower than there is room for it: over its anchor, and its background is the one for that.) */
                    p.scroll.scrollTo(0, 0);
                    final int low = p.scroll.getHeight() - 60;
                    p.anchor.setTranslationY(low - 300);
                    w.update(p.anchor, 60, 40);
                    later(bad, 200, () -> {
                        is(bad, "above it", "3,-36 true", from(p.anchor, w.getContentView()) + " " + w.isAboveAnchor());
                        p.anchor.setTranslationY(0);
                        final int none = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                        is(bad, "without the focus", none, flags(w) & (none | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH));
                        w.setFocusable(true);
                        w.setOutsideTouchable(true);
                        w.update();
                        is(bad, "with it, once told", WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, flags(w) & (none | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH));
                        later(bad, 100, () -> {
                            touch(p.anchor, 90, 10);
                            is(bad, "a touch elsewhere puts it away, and does nothing else", "false 0", w.isShowing() + " " + p.clicks);
                            touch(p.anchor, 90, 10);
                            later(bad, 100, () -> {
                                is(bad, "the next one does", 1, p.clicks);
                                lists(a, bad, p);
                            });
                        });
                    });
                });
            });
        });
    }

    private static ArrayAdapter<String> rows(Activity a, String... all) {
        return new ArrayAdapter<String>(a, 0, all) {
            private View made(int at, int width) {
                final TextView t = new TextView(a);
                t.setText(getItem(at));
                t.setMinWidth(width);
                t.setLayoutParams(new AdapterView.LayoutParams(width, 30));
                return t;
            }
            @Override public View getView(int at, View old, ViewGroup in) { return made(at, 50 + 10 * at); }
            @Override public View getDropDownView(int at, View old, ViewGroup in) { return made(at, 100 + 30 * at); }
        };
    }
    private static void lists(Activity a, StringBuilder bad, Page p) {
        final ListPopupWindow l = new ListPopupWindow(a);
        l.setBackgroundDrawable(new InsetDrawable(new ColorDrawable(Color.WHITE), 2, 3, 4, 5));
        l.setAnchorView(p.anchor);
        l.setAdapter(rows(a, "one", "two", "three"));
        l.show();
        later(bad, 300, () -> {
            final ListView list = l.getListView();
            is(bad, "as wide as its anchor, as high as its rows", "94 90 90", list.getWidth() + " " + list.getHeight() + " " + (list.getChildAt(2).getBottom()));
            is(bad, "its rows from where the anchor ends", "2,50", from(p.anchor, list));
            l.dismiss();
            spinner(a, bad, p);
        });
    }
    private static void spinner(Activity a, StringBuilder bad, Page p) {
        final StringBuilder heard = new StringBuilder();
        final Spinner s = new Spinner(a, null, 0, R.style.Drops, Spinner.MODE_DROPDOWN);
        s.setAdapter(rows(a, "one", "two", "three"));
        s.setSelection(1);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> l, View row, int at, long id) { heard.append(((TextView) row).getText()).append(' '); }
            @Override public void onNothingSelected(AdapterView<?> l) { heard.append("none "); }
        });
        p.put(s, 40, 400, ViewGroup.LayoutParams.WRAP_CONTENT, 40);
        later(bad, 300, () -> {
            is(bad, "a spinner's row, and the width of the widest", "two 90 6,5", heard + "" + s.getWidth() + " " + from(s, s.getSelectedView()));
            s.performClick();
            later(bad, 300, () -> {
                final View over = top();
                final ListView list = list(over);
                is(bad, "its rows, over it", "3 164 1 6,0", list.getCount() + " " + list.getWidth() + " " + list.getCheckedItemPosition() + " " + from(s, list));
                heard.setLength(0);
                list.performItemClick(list.getChildAt(2), 2, 2);
                later(bad, 200, () -> {
                    is(bad, "one taken", "three 2 true", heard + "" + s.getSelectedItemPosition() + " " + (top() != over));
                    final SparseArray<Parcelable> kept = new SparseArray<>();
                    s.setId(R.id.tint_progress);
                    s.saveHierarchyState(kept);
                    s.setSelection(0);
                    s.restoreHierarchyState(kept);
                    is(bad, "kept with the page", 2, s.getSelectedItemPosition());
                    /* One that has no background draws nothing of its own. */
                    final Spinner bare = new Spinner(a, null, 0, 0, Spinner.MODE_DROPDOWN);
                    bare.setAdapter(rows(a, ""));
                    bare.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY));
                    bare.layout(0, 0, 100, 40);
                    final android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(100, 40, android.graphics.Bitmap.Config.ARGB_8888);
                    bare.draw(new android.graphics.Canvas(b));
                    int seen = 0;
                    for (int x = 0; x < 100; x++) for (int y = 0; y < 40; y++) if (b.getPixel(x, y) != 0) seen++;
                    is(bad, "no arrow where the app has no background", 0, seen);
                    field(a, bad, p);
                });
            });
        });
    }
    /* The window on top. */
    private static View top() throws ReflectiveOperationException {
        final java.lang.reflect.Field f = Class.forName("megler.ViewRoot").getDeclaredField("sRoots"), v = Class.forName("megler.ViewRoot").getDeclaredField("mView");
        f.setAccessible(true);
        v.setAccessible(true);
        final java.util.List<?> all = (java.util.List<?>) f.get(null);
        return (View) v.get(all.get(all.size() - 1));
    }
    private static ListView list(View v) {
        if (v instanceof ListView) return (ListView) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { final ListView l = list(((ViewGroup) v).getChildAt(i)); if (l != null) return l; }
        return null;
    }
    private static boolean key(int code) throws ReflectiveOperationException { final boolean took = Focus.send(KeyEvent.ACTION_DOWN, code, 0); Focus.send(KeyEvent.ACTION_UP, code, 0); return took; }

    private static void field(Activity a, StringBuilder bad, Page p) {
        final StringBuilder heard = new StringBuilder();
        final AutoCompleteTextView t = new AutoCompleteTextView(a);
        t.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_dropdown_item_1line, new String[] { "anna", "anton", "boris" }));
        t.setThreshold(1);
        t.setOnItemClickListener((l, row, at, id) -> heard.append(at).append(' '));
        p.put(t, 40, 500, 200, 60);
        later(bad, 200, () -> {
            t.requestFocus();
            t.append("an");
            later(bad, 700, () -> {
                is(bad, "what fits is offered, none of it marked", "true -1 true", t.isPopupShowing() + " " + t.getListSelection() + " " + t.isFocused());
                is(bad, "down marks the first, and the next; up again", "0 1 0", (key(KeyEvent.KEYCODE_DPAD_DOWN) ? "" : "!") + t.getListSelection() + (key(KeyEvent.KEYCODE_DPAD_DOWN) ? " " : " !") + t.getListSelection()
                    + (key(KeyEvent.KEYCODE_DPAD_UP) ? " " : " !") + t.getListSelection());
                key(KeyEvent.KEYCODE_DPAD_DOWN);
                key(KeyEvent.KEYCODE_ENTER);
                later(bad, 200, () -> {
                    is(bad, "Enter takes it", "anton 1 false", t.getText() + " " + heard + t.isPopupShowing());
                    t.setText("");
                    t.append("b");
                    later(bad, 700, () -> {
                        is(bad, "offered again", "true", t.isPopupShowing());
                        key(KeyEvent.KEYCODE_BACK);
                        is(bad, "Back puts it away and no more", "false true b", t.isPopupShowing() + " " + p.isShowing() + " " + t.getText());
                        p.dismiss();
                        Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                        Comings.start(a);
                    });
                });
            });
        });
    }
}

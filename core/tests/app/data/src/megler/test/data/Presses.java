package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * A ripple as Android 14 draws one -- a circle with a soft edge from the finger towards the middle, by what of its way it has gone, within the mask's
 * shape or the content's -- and a finger on a view (start): in what scrolls the view is pressed only when the finger has stayed for a moment, a touch
 * that brings the focus is no click, and the circle comes, waits for the finger and goes.
 */
final class Presses {
    private static final String NAME = "finger-presses";
    private static final int ENABLED = android.R.attr.state_enabled, PRESSED = android.R.attr.state_pressed, FOCUSED = android.R.attr.state_focused,
            HOVERED = android.R.attr.state_hovered, WINDOW = android.R.attr.state_window_focused;

    private Presses() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    /** What a ripple asks of a canvas: its clips, its layers and its circles. */
    private static final class Seen extends Canvas {
        final StringBuilder said = new StringBuilder();
        Seen() { super(Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888)); }
        private void say(String s) { said.append(said.length() == 0 ? "" : ", ").append(s); }
        @Override public boolean clipRect(Rect r) { say("clip " + r.toShortString()); return super.clipRect(r); }
        @Override public boolean clipPath(Path p) { say("clip a path"); return super.clipPath(p); }
        @Override public int saveLayer(float l, float t, float r, float b, Paint p) { say(p == null ? "layer" : "mask"); return super.saveLayer(l, t, r, b, p); }
        @Override public void drawCircle(float x, float y, float r, Paint p) {
            say(String.format(java.util.Locale.ROOT, "%s %.1f,%.1f r%.1f a%d", p.getShader() != null ? "soft" : "circle", x, y, r, p.getColor() >>> 24));
            super.drawCircle(x, y, r, p);
        }
        static String of(Drawable d) { Seen c = new Seen(); d.draw(c); return c.said.toString(); }
    }
    /* Where the ripple's circles are on their way; and the first of them put somewhere on it. */
    private static List<?> circles(RippleDrawable r) throws ReflectiveOperationException {
        Field f = RippleDrawable.class.getDeclaredField("mCircles");
        f.setAccessible(true);
        List<?> l = (List<?>) f.get(r);
        return l == null ? new ArrayList<>() : l;
    }
    private static Field way(Object circle) throws ReflectiveOperationException {
        Field f = circle.getClass().getDeclaredField("way");
        f.setAccessible(true);
        return f;
    }
    private static void put(RippleDrawable r, float way) throws ReflectiveOperationException { Object c = circles(r).get(0); way(c).setFloat(c, way); }
    /* A mask of a shape only drawing it tells. */
    private static final class Odd extends Drawable {
        @Override public void draw(Canvas c) { c.drawRect(getBounds(), new Paint()); }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
    private static RippleDrawable ripple(Drawable content, Drawable mask) {
        RippleDrawable r = new RippleDrawable(ColorStateList.valueOf(0x40FF0000), content, mask);
        r.setBounds(0, 0, 100, 60);
        return r;
    }

    /* Whether each circle there is goes already. */
    private static String going(RippleDrawable r) throws Exception {
        final List<Boolean> all = new ArrayList<>();
        for (Object o : circles(r)) { final Field f = o.getClass().getDeclaredField("goes"); f.setAccessible(true); all.add(f.getBoolean(o)); }
        return all.toString();
    }

    static String drawn(Context c) {
        StringBuilder bad = new StringBuilder();
        try {
            final int white = 0xFFFFFFFF;
            RippleDrawable r = ripple(null, new ColorDrawable(white));
            is(bad, "at rest", "clip [0,0][100,60]", Seen.of(r));
            r.setHotspot(20, 30);
            r.setState(new int[] { ENABLED, PRESSED });
            is(bad, "pressed", "clip [0,0][100,60]", Seen.of(r));
            is(bad, "a circle", 1, circles(r).size());
            put(r, 0.25f);
            is(bad, "a quarter of the way", "clip [0,0][100,60], soft 35.0,30.0 r21.9 a64", Seen.of(r));
            put(r, 0.5f);
            is(bad, "half", "clip [0,0][100,60], soft 50.0,30.0 r43.7 a53", Seen.of(r));
            put(r, 0.7f);
            is(bad, "going", "clip [0,0][100,60], soft 50.0,30.0 r58.3 a32", Seen.of(r));
            r.setRadius(20);
            put(r, 0.5f);
            is(bad, "a radius of its own", "clip [0,0][100,60], soft 50.0,30.0 r15.0 a53", Seen.of(r));
            r.setHotspotBounds(0, 0, 40, 60);
            is(bad, "and a place", "clip [0,0][100,60], soft 20.0,30.0 r15.0 a53", Seen.of(r));
            r.jumpToCurrentState();
            is(bad, "shown at once", "clip [0,0][100,60]", Seen.of(r));
            r.setState(new int[] { PRESSED });
            Seen.of(r);
            is(bad, "one that is not enabled", 0, circles(r).size());

            /* A list takes its selector out of the pressed state and back as it puts it round the row, before anything is drawn. */
            r = ripple(null, new ColorDrawable(white));
            r.setState(new int[] { ENABLED, PRESSED });
            r.setState(new int[0]);
            r.setState(new int[] { ENABLED, PRESSED });
            Seen.of(r);
            is(bad, "pressed again before it is drawn, it stays", "[false]", going(r));
            r.setState(new int[0]);
            r.setState(new int[] { ENABLED, PRESSED });
            Seen.of(r);
            is(bad, "the next one stays, that one goes", "[true, false]", going(r));
            r = ripple(null, new ColorDrawable(white));
            r.setState(new int[] { ENABLED, PRESSED });
            r.setState(new int[0]);
            Seen.of(r);
            is(bad, "pressed and let go of before it is drawn", "[true]", going(r));

            GradientDrawable round = new GradientDrawable();
            round.setColor(white);
            round.setCornerRadius(10);
            r = ripple(null, round);
            r.setState(new int[] { ENABLED, FOCUSED, WINDOW });
            r.jumpToCurrentState();
            is(bad, "focused, within round corners", "clip [0,0][100,60], clip a path, circle 50.0,30.0 r58.3 a38", Seen.of(r));
            r.setState(new int[] { ENABLED, FOCUSED });
            r.jumpToCurrentState();
            is(bad, "in a window without the focus", "clip [0,0][100,60], clip a path, circle 50.0,30.0 r58.3 a13", Seen.of(r));
            r = ripple(new Odd(), null);
            r.setState(new int[] { ENABLED, HOVERED });
            r.jumpToCurrentState();
            is(bad, "a mouse over it, within the content's shape", "clip [0,0][100,60], layer, circle 50.0,30.0 r58.3 a13, mask", Seen.of(r));
            r = ripple(null, null);
            r.setState(new int[] { ENABLED, HOVERED });
            r.jumpToCurrentState();
            is(bad, "one of nothing", "circle 50.0,30.0 r50.0 a13", Seen.of(r));
            is(bad, "which reaches out", "Rect(-9, -29 - 109, 89)", r.getDirtyBounds());
            r = ripple(new ColorDrawable(0), new ColorDrawable(white));
            is(bad, "its layers", "2 1 true", r.getNumberOfLayers() + " " + r.findIndexByLayerId(android.R.id.mask) + " " + (r.findDrawableByLayerId(android.R.id.mask) instanceof ColorDrawable));

            /* A box is at the edge of its view, the padding between it and the text. */
            CheckBox box = new CheckBox(c);
            GradientDrawable mark = new GradientDrawable();
            mark.setSize(20, 20);
            box.setButtonDrawable(mark);
            box.setMinHeight(0);
            box.setPadding(30, 0, 0, 0);
            box.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY));
            box.layout(0, 0, 200, 20);
            box.draw(new Canvas(Bitmap.createBitmap(200, 20, Bitmap.Config.ARGB_8888)));
            is(bad, "a checkbox with a padding", "0 20 50", mark.getBounds().left + " " + mark.getBounds().right + " " + box.getTotalPaddingLeft());
        } catch (Exception | LinkageError e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }

    // ---- in a window
    private static final class Page extends Dialog {
        final Button free, inside, fields;
        final RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(0x40FF0000), null, new ColorDrawable(0xFFFFFFFF));
        final List<String> clicks = new ArrayList<>();
        Page(Activity a) {
            super(a, android.R.style.Theme_Material_Light_Dialog);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout l = new LinearLayout(a);
            l.setOrientation(LinearLayout.VERTICAL);
            l.addView(free = button(a, "free"), 200, 60);
            l.addView(fields = button(a, "focus"), 200, 60);
            fields.setFocusableInTouchMode(true);
            free.setBackground(ripple);
            ScrollView s = new ScrollView(a);
            LinearLayout in = new LinearLayout(a);
            in.setOrientation(LinearLayout.VERTICAL);
            in.addView(inside = button(a, "inside"), 200, 60);
            in.addView(new View(a), 200, 300);
            s.addView(in);
            l.addView(s, 200, 100);
            setContentView(l);
        }
        private Button button(Activity a, String name) {
            Button b = new Button(a);
            b.setOnClickListener(v -> clicks.add(name));
            return b;
        }
    }
    private static long sDown;
    private static void touch(int action, View v, float x, float y) throws ReflectiveOperationException {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) sDown = now;
        Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class).invoke(null, MotionEvent.obtain(sDown, now, action, at[0] + x, at[1] + y, 0));
    }
    private static void later(StringBuilder bad, long in, Focus.Checks then) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                then.run();
            } catch (Exception | LinkageError e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        }, in);
    }
    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final Page p = new Page(a);
        p.show();
        Focus.laid(NAME, p, bad, () -> {
            touch(MotionEvent.ACTION_DOWN, p.free, 20, 30);
            is(bad, "a finger on a button", true, p.free.isPressed());
            later(bad, 900, () -> held(a, bad, p));
        });
    }
    private static void held(Activity a, StringBuilder bad, Page p) throws ReflectiveOperationException {
        List<?> l = circles(p.ripple);
        is(bad, "its circle waits", "1 0.5", l.size() + (l.isEmpty() ? "" : " " + way(l.get(0)).getFloat(l.get(0))));
        touch(MotionEvent.ACTION_UP, p.free, 20, 30);
        later(bad, 100, () -> {
            is(bad, "let go", "false [free] true", p.free.isPressed() + " " + p.clicks + " " + (circles(p.ripple).size() == 1));
            later(bad, 900, () -> {
                is(bad, "and it is gone", 0, circles(p.ripple).size());
                p.clicks.clear();
                touch(MotionEvent.ACTION_DOWN, p.fields, 20, 30);
                touch(MotionEvent.ACTION_UP, p.fields, 20, 30);
                later(bad, 100, () -> {
                    is(bad, "a touch that brings the focus", "[] true", p.clicks + " " + p.fields.isFocused());
                    touch(MotionEvent.ACTION_DOWN, p.fields, 20, 30);
                    touch(MotionEvent.ACTION_UP, p.fields, 20, 30);
                    later(bad, 100, () -> {
                        is(bad, "and the next one", "[focus]", p.clicks);
                        p.clicks.clear();
                        scrolled(a, bad, p);
                    });
                });
            });
        });
    }
    private static void scrolled(Activity a, StringBuilder bad, Page p) throws ReflectiveOperationException {
        touch(MotionEvent.ACTION_DOWN, p.inside, 20, 40);
        is(bad, "a finger in what scrolls", false, p.inside.isPressed());
        touch(MotionEvent.ACTION_MOVE, p.inside, 20, 10);
        later(bad, 200, () -> {
            is(bad, "which drags it", false, p.inside.isPressed());
            touch(MotionEvent.ACTION_UP, p.fields, 20, 100);
            later(bad, 1000, () -> {
                is(bad, "is no click", "[]", p.clicks);
                ((ScrollView) p.inside.getParent().getParent()).scrollTo(0, 0);
                touch(MotionEvent.ACTION_DOWN, p.inside, 20, 30);
                later(bad, 250, () -> {
                    is(bad, "one that stays", true, p.inside.isPressed());
                    touch(MotionEvent.ACTION_UP, p.inside, 20, 30);
                    later(bad, 100, () -> {
                        is(bad, "is one", "[inside] false", p.clicks + " " + p.inside.isPressed());
                        touch(MotionEvent.ACTION_DOWN, p.inside, 20, 30);
                        touch(MotionEvent.ACTION_UP, p.inside, 20, 30);
                        is(bad, "a quick one is seen", true, p.inside.isPressed());
                        later(bad, 200, () -> {
                            is(bad, "and is one too", "[inside, inside] false", p.clicks + " " + p.inside.isPressed());
                            p.dismiss();
                            Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                            ListKeys.start(a);
                        });
                    });
                });
            });
        });
    }
}

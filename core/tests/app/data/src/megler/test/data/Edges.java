package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.Choreographer;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * What shows at the edges of a view that scrolls, by what Android 14 makes of it: its bars, the content fading out, the thin lines, a line of text that
 * runs through it; that a view is scrolled before it is drawn, and which groups draw themselves. And (start) the bars as they come and go in a window,
 * and the text running there.
 */
final class Edges {
    private static final String NAME = "edges-alive";
    private static final int RED = 0xffff0000, GREEN = 0xff00ff00, BLUE = 0xff0000ff;

    private Edges() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static <T extends View> T laid(T v, int w, int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        return v;
    }
    private static View coloured(Context c, int colour) { View v = new View(c); v.setBackgroundColor(colour); return v; }
    /* (What is in a view that scrolls is as long as it wants to be itself, whatever its parameters say.) */
    private static View coloured(Context c, int colour, int w, int h) { View v = coloured(c, colour); v.setMinimumWidth(w); v.setMinimumHeight(h); return v; }

    /** What the edges ask of a canvas: layers, where it is moved to, and rectangles of a gradient with where that begins and ends. */
    private static final class Seen extends Canvas {
        final StringBuilder said = new StringBuilder();
        Seen(Bitmap b) { super(b); }
        private void say(String s) { said.append(said.length() == 0 ? "" : "; ").append(s); }
        private static String n(float f) { return String.format(java.util.Locale.ROOT, "%.0f", f); }
        @Override public int saveLayer(float l, float t, float r, float b, Paint p) { say("layer " + n(l) + "," + n(t) + "-" + n(r) + "," + n(b)); return super.saveLayer(l, t, r, b, p); }
        @Override public void drawRect(float l, float t, float r, float b, Paint p) {
            if (p.getShader() != null) {
                Matrix m = new Matrix();
                p.getShader().getLocalMatrix(m);
                float[] v = { 0, 0, 0, 1 };
                m.mapPoints(v);
                say((p.getXfermode() != null ? "less " : "over ") + n(l) + "," + n(t) + "-" + n(r) + "," + n(b) + " from " + n(v[0]) + "," + n(v[1]) + " to " + n(v[2]) + "," + n(v[3]));
            }
            super.drawRect(l, t, r, b, p);
        }
    }
    private static String drawn(View v) { Seen c = new Seen(Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)); v.draw(c); return c.said.toString(); }
    /* The view drawn as its parent draws it, scrolled. */
    private static Bitmap shot(View v) {
        Bitmap b = Bitmap.createBitmap(Math.max(1, v.getWidth()), Math.max(1, v.getHeight()), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.translate(-v.getScrollX(), -v.getScrollY());
        v.draw(c);
        return b;
    }
    /* Where the green is in it. */
    private static String green(Bitmap b) {
        int l = Integer.MAX_VALUE, t = l, r = -1, d = -1;
        for (int y = 0; y < b.getHeight(); y++)
            for (int x = 0; x < b.getWidth(); x++)
                if (b.getPixel(x, y) == GREEN) { l = Math.min(l, x); t = Math.min(t, y); r = Math.max(r, x + 1); d = Math.max(d, y + 1); }
        return r < 0 ? "none" : l + "," + t + "-" + r + "," + d;
    }

    // ---- scrolled first, then drawn; and who draws
    /* A page that a Scroller would scroll, and a view that is asked to scroll itself. */
    private static final class Flung extends FrameLayout {
        int to;
        Flung(Context c) { super(c); }
        @Override public void computeScroll() { if (getScrollY() != to) scrollTo(0, to); }
    }
    private static final class Asked extends View {
        int times;
        Asked(Context c) { super(c); }
        @Override public void computeScroll() { times++; }
    }
    private static final class Own extends FrameLayout {
        String said = "";
        Own(Context c) { super(c); addView(coloured(c, GREEN), new FrameLayout.LayoutParams(5, 5)); }
        @Override public void draw(Canvas c) { said += "draw "; super.draw(c); }
        @Override protected void onDraw(Canvas c) { said += "onDraw "; }
        @Override protected void dispatchDraw(Canvas c) { said += "children"; super.dispatchDraw(c); }
    }
    static String order(Context c) {
        final StringBuilder bad = new StringBuilder();
        final FrameLayout room = new FrameLayout(c);
        final Flung page = new Flung(c);
        page.setBackgroundColor(RED);
        final FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(40, 10);
        at.topMargin = 60;
        page.addView(coloured(c, GREEN), at);
        final Asked asked = new Asked(c);
        room.addView(page, new FrameLayout.LayoutParams(40, 40));
        room.addView(asked, new FrameLayout.LayoutParams(10, 10));
        laid(room, 40, 40);
        page.to = 50;
        Bitmap b = shot(room);
        is(bad, "a page flung on, its ground with it", "ffff0000 ff00ff00 ffff0000", Integer.toHexString(b.getPixel(30, 2)) + " " + Integer.toHexString(b.getPixel(30, 15)) + " " + Integer.toHexString(b.getPixel(30, 38)));
        is(bad, "a view that is no group asked too", "true", String.valueOf(asked.times > 0));
        final String[] want = { "children", "draw onDraw children", "draw onDraw children", "draw onDraw children" };
        for (int i = 0; i < want.length; i++) {
            Own own = new Own(c);
            if (i == 1) own.setBackgroundColor(RED);
            if (i == 2) own.setForeground(new ColorDrawable(0));
            if (i == 3) own.setWillNotDraw(false);
            room.removeAllViews();
            room.addView(own, new FrameLayout.LayoutParams(10, 10));
            laid(room, 40, 40);
            shot(room);
            is(bad, new String[] { "a group with nothing of its own", "with a background", "with a foreground", "that says it draws" }[i], want[i], own.said);
        }
        return bad.toString();
    }

    // ---- the bars
    private static final class Scroll extends ScrollView {
        int solid;
        Scroll(Context c) { super(c); }
        @Override public int getSolidColor() { return solid; }
        String strengths() { return getTopFadingEdgeStrength() + " " + getBottomFadingEdgeStrength(); }
        boolean awaken() { return awakenScrollBars(); }
    }
    private static final class Aside extends HorizontalScrollView {
        Aside(Context c) { super(c); }
        String strengths() { return getLeftFadingEdgeStrength() + " " + getRightFadingEdgeStrength(); }
    }
    private static final class Rows extends ListView {
        Rows(Context c) { super(c); }
        String strengths() { return getTopFadingEdgeStrength() + " " + getBottomFadingEdgeStrength(); }
    }
    private static final class Bare extends View {
        Bare(Context c) { super(c); }
        boolean awaken() { return awakenScrollBars(); }
    }
    private static Scroll scroll(Context c, int content) {
        Scroll s = new Scroll(c);
        s.addView(coloured(c, BLUE, 100, content));
        return laid(s, 100, 100);
    }
    static String bars(Context c) {
        final StringBuilder bad = new StringBuilder();
        Scroll s = scroll(c, 400);
        is(bad, "the theme's", "true true true false", s.isVerticalScrollBarEnabled() + " " + s.isScrollbarFadingEnabled() + " " + (s.getVerticalScrollbarThumbDrawable() != null) + " " + s.isHorizontalScrollBarEnabled());
        is(bad, "its times and its size", "4 250 4", s.getVerticalScrollbarWidth() + " " + s.getScrollBarFadeDuration() + " " + s.getScrollBarSize());
        s.setVerticalScrollbarThumbDrawable(new ColorDrawable(GREEN));
        s.setScrollBarSize(6);
        is(bad, "nobody has scrolled", "none", green(shot(s)));
        s.scrollTo(0, 100);
        is(bad, "scrolled by a quarter", "94,25-100,50", green(shot(s)));
        s.setPadding(10, 10, 10, 10);
        laid(s, 100, 100);
        is(bad, "within the paddings", "84,29-90,49", green(shot(s)));
        s.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        is(bad, "or at the edge", "94,25-100,49", green(shot(s)));
        s.setVerticalScrollbarPosition(View.SCROLLBAR_POSITION_LEFT);
        is(bad, "at the left one", "0,25-6,49", green(shot(s)));
        s.setVerticalScrollBarEnabled(false);
        is(bad, "not wanted", "none", green(shot(s)));
        s = scroll(c, 80);
        s.setVerticalScrollbarThumbDrawable(new ColorDrawable(GREEN));
        is(bad, "nothing to scroll", "true none", s.awaken() + " " + green(shot(s)));
        s = scroll(c, 10000);
        s.setVerticalScrollbarThumbDrawable(new ColorDrawable(GREEN));
        s.setScrollBarSize(6);
        s.setScrollbarFadingEnabled(false);
        is(bad, "a long page's, there without a scroll: no shorter than twice its width", "false 94,0-100,12", s.awaken() + " " + green(shot(s)));
        s.setVerticalScrollbarTrackDrawable(new ColorDrawable(GREEN));
        is(bad, "on its track", "94,0-100,100", green(shot(s)));
        final Aside a = new Aside(c);
        a.addView(coloured(c, BLUE, 400, 100));
        laid(a, 100, 100);
        a.setHorizontalScrollbarThumbDrawable(new ColorDrawable(GREEN));
        a.setScrollBarSize(6);
        a.scrollTo(300, 0);
        is(bad, "a row's, at its end", "75,94-100,100", green(shot(a)));
        final Rows r = rows(c);
        r.setVerticalScrollbarThumbDrawable(new ColorDrawable(GREEN));
        r.setScrollBarSize(6);
        r.scrollListBy(50);
        is(bad, "a list's, five rows of twenty seen and two and a half passed", "94,13-100,38", green(shot(r)));
        final GridView grid = new GridView(c);
        grid.setNumColumns(2);
        fill(grid, c, 40);
        laid(grid, 100, 100);
        grid.setVerticalScrollbarThumbDrawable(new ColorDrawable(GREEN));
        grid.setScrollBarSize(6);
        grid.scrollListBy(50);
        is(bad, "a grid's, of as many rows", "94,13-100,38", green(shot(grid)));
        final Bare v = new Bare(c);
        v.setVerticalScrollBarEnabled(true);
        is(bad, "a view made in code has none", "false 0 false", v.awaken() + " " + v.getVerticalScrollbarWidth() + " " + v.isScrollbarFadingEnabled());
        final ViewGroup g = (ViewGroup) LayoutInflater.from(c).inflate(R.layout.edges, null);
        final View own = g.getChildAt(1);
        is(bad, "a layout's", "true true 33554432 1 8 false 70 90 ff99cc00", own.isVerticalScrollBarEnabled() + " " + own.isHorizontalScrollBarEnabled() + " " + own.getScrollBarStyle() + " " + own.getVerticalScrollbarPosition()
            + " " + own.getScrollBarSize() + " " + own.isScrollbarFadingEnabled() + " " + own.getScrollBarFadeDuration() + " " + own.getScrollBarDefaultDelayBeforeFade()
            + " " + (own.getVerticalScrollbarThumbDrawable() instanceof ColorDrawable ? Integer.toHexString(((ColorDrawable) own.getVerticalScrollbarThumbDrawable()).getColor()) : "none"));
        is(bad, "its lines", String.valueOf(View.SCROLL_INDICATOR_TOP | View.SCROLL_INDICATOR_BOTTOM), String.valueOf(g.getChildAt(3).getScrollIndicators()));
        return bad.toString();
    }
    private static Rows rows(Context c) {
        final Rows r = new Rows(c);
        r.setDividerHeight(0);
        fill(r, c, 20);
        return laid(r, 100, 100);
    }
    private static void fill(android.widget.AbsListView r, Context c, int items) {
        r.setAdapter(new ArrayAdapter<String>(c, 0, new String[items]) {
            @Override public View getView(int at, View old, ViewGroup p) {
                View v = old != null ? old : coloured(c, BLUE);
                v.setLayoutParams(new android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20));
                return v;
            }
        });
    }

    // ---- the content fading out
    static String fading(Context c) {
        final StringBuilder bad = new StringBuilder();
        final Scroll s = scroll(c, 400);
        is(bad, "not wanted: no length", "false 0 ", s.isVerticalFadingEdgeEnabled() + " " + s.getVerticalFadingEdgeLength() + " " + drawn(s));
        s.setVerticalFadingEdgeEnabled(true);
        s.setFadingEdgeLength(20);
        is(bad, "its length", "20 0", s.getVerticalFadingEdgeLength() + " " + s.getHorizontalFadingEdgeLength());
        is(bad, "at the top", "0.0 1.0", s.strengths());
        is(bad, "drawn there", "layer 0,0-100,100; less 0,80-100,100 from 0,100 to 0,80", drawn(s));
        s.scrollTo(0, 10);
        is(bad, "a little down", "0.5 1.0", s.strengths());
        is(bad, "drawn there", "layer 0,10-100,110; less 0,10-100,30 from 0,10 to 0,20; less 0,90-100,110 from 0,110 to 0,90", drawn(s));
        s.scrollTo(0, 295);
        is(bad, "nearly at the end", "1.0 0.25", s.strengths());
        s.solid = 0xffffffff;
        is(bad, "on a ground it says", "over 0,295-100,315 from 0,295 to 0,315; over 0,375-100,395 from 0,395 to 0,390", drawn(s));
        s.solid = 0;
        s.setPadding(5, 10, 5, 10);
        laid(s, 100, 25);
        s.scrollTo(0, 100);
        is(bad, "in too little room: up to the middle", "layer 0,100-100,125; less 5,110-95,112 from 5,110 to 5,130; less 5,113-95,115 from 5,115 to 5,95", drawn(s));
        final Aside a = new Aside(c);
        a.addView(coloured(c, BLUE, 400, 100));
        laid(a, 100, 100);
        a.setHorizontalFadingEdgeEnabled(true);
        a.setFadingEdgeLength(20);
        a.scrollTo(10, 0);
        is(bad, "sideways", "0.5 1.0", a.strengths());
        is(bad, "drawn so", "layer 10,0-110,100; less 10,0-30,100 from 10,0 to 20,0; less 90,0-110,100 from 110,0 to 90,0", drawn(a));
        final Rows r = rows(c);
        r.setVerticalFadingEdgeEnabled(true);
        r.setFadingEdgeLength(20);
        is(bad, "a list at its beginning", "0.0 1.0", r.strengths());
        r.scrollListBy(5);
        is(bad, "a little on", "0.25 1.0", r.strengths());
        r.scrollListBy(45);
        is(bad, "rows passed", "1.0 1.0", r.strengths());
        for (int i = 0; i < 10; i++) r.scrollListBy(90);
        is(bad, "at its end", "1.0 0.0", r.strengths());
        final ViewGroup g = (ViewGroup) LayoutInflater.from(c).inflate(R.layout.edges, null);
        final View own = g.getChildAt(0);
        is(bad, "a layout's; and the old attribute, which counts no more", "true 30 false false", own.isVerticalFadingEdgeEnabled() + " " + own.getVerticalFadingEdgeLength() + " " + own.isVerticalScrollBarEnabled() + " "
            + g.getChildAt(1).isHorizontalFadingEdgeEnabled());
        return bad.toString();
    }

    // ---- a line that runs through its view
    /* Fifty letters: 300 pixels, as wide as three of the view. */
    private static final String LINE = "abcdefghijabcdefghijabcdefghijabcdefghijabcdefghij";
    private static TextView line(TextView v) {
        v.setText(LINE);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 10);
        v.setTypeface(android.graphics.Typeface.MONOSPACE);
        return v;
    }
    static String lines(Context c) {
        final StringBuilder bad = new StringBuilder();
        final ViewGroup g = (ViewGroup) LayoutInflater.from(c).inflate(R.layout.edges, null);
        final TextView v = line((TextView) g.getChildAt(2));
        is(bad, "a layout's", "MARQUEE -1 true", v.getEllipsize() + " " + v.getMarqueeRepeatLimit() + " " + v.isHorizontalFadingEdgeEnabled());
        laid(v, 100, 20);
        final float wide = v.getLayout().getLineWidth(0);
        is(bad, "whole, on one line", "1 0 true", v.getLayout().getLineCount() + " " + v.getLayout().getEllipsisCount(0) + " " + (wide > 250));
        v.setFadingEdgeLength(20);
        is(bad, "fading where it goes on", "layer 0,0-100,20; less 80,0-100," + v.getLayout().getHeight() + " from 100,0 to 80,0", drawn(v));
        final TextView made = line(new TextView(c));
        is(bad, "made in code", "3 false", made.getMarqueeRepeatLimit() + " " + made.isHorizontalFadingEdgeEnabled());
        made.setSingleLine();
        made.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        made.setText("ab");
        laid(made, 100, 20);
        made.onPreDraw();       /* (as before a frame: it is scrolled to where its text is, on a line without an end) */
        final float wider = made.getLayout().getLineLeft(0) - made.getScrollX();
        laid(made, 60, 20);
        made.onPreDraw();
        is(bad, "a short one in the middle of a view made narrower", "44.0 24.0", wider + " " + (made.getLayout().getLineLeft(0) - made.getScrollX()));
        return bad.toString();
    }

    // ---- frames
    /** A callback put off: no frame comes before it is due, and one for now comes at once all the same. */
    static String frames() throws Exception {
        final StringBuilder bad = new StringBuilder();
        final HandlerThread t = new HandlerThread("edges-frames");
        t.start();
        final Handler h = new Handler(t.getLooper());
        final CountDownLatch late = new CountDownLatch(1), soon = new CountDownLatch(1);
        final long[] at = new long[5];
        final Field last = Choreographer.class.getDeclaredField("mLastFrameTimeNanos");
        last.setAccessible(true);
        h.post(() -> {
            at[0] = SystemClock.uptimeMillis();
            Choreographer.getInstance().postFrameCallbackDelayed(n -> { at[1] = SystemClock.uptimeMillis(); late.countDown(); }, 600);
        });
        h.postDelayed(() -> {
            try { at[2] = last.getLong(Choreographer.getInstance()); } catch (IllegalAccessException e) { at[2] = -1; }
            at[3] = SystemClock.uptimeMillis();
            Choreographer.getInstance().postFrameCallback(n -> { at[4] = SystemClock.uptimeMillis(); soon.countDown(); });
        }, 300);
        is(bad, "both come", "true true", soon.await(20, TimeUnit.SECONDS) + " " + late.await(20, TimeUnit.SECONDS));
        is(bad, "none before anybody is due", "0", String.valueOf(at[2]));
        is(bad, "the one for now does not wait for the other", "true", String.valueOf(at[4] < at[1]));
        is(bad, "nor does that come early", "true", String.valueOf(at[1] - at[0] >= 599));
        t.quit();
        return bad.toString();
    }

    // ---- in a window
    private static Field of(Object o, String name) throws ReflectiveOperationException {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    private static Object marquee(TextView v) throws ReflectiveOperationException {
        Field f = TextView.class.getDeclaredField("mMarquee");
        f.setAccessible(true);
        return f.get(v);
    }
    private static String running(TextView v) throws ReflectiveOperationException { Object m = marquee(v); return m == null ? "none" : String.valueOf(of(m, "mStatus").getByte(m) != 0); }
    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        /* (By a finger: what has the focus by a key is lit up all over.) */
        try { Focus.touch(1, 1); } catch (ReflectiveOperationException e) { bad.append(e); }
        final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        final Scroll s = new Scroll(a);
        s.addView(coloured(a, BLUE, 100, 400));
        s.setVerticalScrollbarThumbDrawable(new ColorDrawable(GREEN));
        s.setScrollBarSize(6);
        s.setScrollIndicators(View.SCROLL_INDICATOR_TOP | View.SCROLL_INDICATOR_BOTTOM);
        final TextView v = line(new TextView(a));
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        v.setMarqueeRepeatLimit(2);
        page.addView(s, new LinearLayout.LayoutParams(100, 100));
        page.addView(v, new LinearLayout.LayoutParams(100, 20));
        d.setContentView(page);
        d.show();
        final long shown = SystemClock.uptimeMillis();
        Focus.laid(NAME, d, bad, () -> {
            Bitmap b = shot(s);
            is(bad, "the bar as the view comes", "94,0-100,25", green(b));
            is(bad, "the line at the bottom alone", "true false", (b.getPixel(50, 0) == BLUE) + " " + (b.getPixel(50, 99) == BLUE));
            is(bad, "a line that is not selected", "none", running(v));
            v.setSelected(true);
            gone(bad, d, s, v, shown, 0);
        });
    }
    /* The bar goes by itself, not at once; and comes again with a scroll, for less long (the theme's 400 ms where it was not quite gone). */
    private static void gone(StringBuilder bad, Dialog d, Scroll s, TextView v, long since, int times) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                final long now = SystemClock.uptimeMillis() - since;
                if (!green(shot(s)).equals("none") && now < 20000) { gone(bad, d, s, v, since, times); return; }
                is(bad, times == 0 ? "gone again, not at once" : "after a scroll too", "true", String.valueOf(now > (times == 0 ? 1200 : 380) && now < 20000));
                if (times == 0) {
                    // (From before the scroll: the picture taken of it is of the bar's own time, and on a busy machine takes a good part of it.)
                    final long scrolled = SystemClock.uptimeMillis();
                    s.scrollBy(0, 4);
                    is(bad, "back as it is scrolled", "94,1-100,26", green(shot(s)));
                    gone(bad, d, s, v, scrolled, 1);
                    return;
                }
                runs(bad, d, v);
            } catch (Exception e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        }, 50);
    }
    private static void runs(StringBuilder bad, Dialog d, TextView v) throws ReflectiveOperationException {
        final Object m = marquee(v);
        is(bad, "the line runs, being selected", "true", running(v));
        v.setSelected(false);
        is(bad, "and stops, let go", "false 0.0", running(v) + " " + of(m, "mScroll").getFloat(m));
        v.setSelected(true);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                final float first = of(m, "mScroll").getFloat(m), wide = v.getLayout().getLineWidth(0);
                is(bad, "again", "true", String.valueOf(first > 0 && first < wide));
                /* Somewhere on its way, where the second copy is coming in: a third of the view after the first. */
                final float at = wide - 60;
                of(m, "mScroll").setFloat(m, at);
                final StringBuilder moved = new StringBuilder();
                v.draw(new Canvas(Bitmap.createBitmap(100, 20, Bitmap.Config.ARGB_8888)) {
                    @Override public void translate(float x, float y) { if (y == 0 && x != 0) moved.append(Math.round(x)).append(' '); super.translate(x, y); }
                });
                is(bad, "the text and its copy", Math.round(-at) + " " + Math.round(wide + 100 / 3f) + " ", moved);
                /* An app's own speed: to the end of both its runs, with the pause after each. */
                of(m, "mPixelsPerMs").setFloat(m, 2);
                final long since = SystemClock.uptimeMillis();
                over(bad, d, v, m, since);
            } catch (Exception e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        }, 300);
    }
    private static void over(StringBuilder bad, Dialog d, TextView v, Object m, long since) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                final long now = SystemClock.uptimeMillis() - since;
                if (running(v).equals("true") && now < 30000) { over(bad, d, v, m, since); return; }
                is(bad, "twice, and still after that", "true 0.0", (now >= 2400 && now < 30000) + " " + of(m, "mScroll").getFloat(m));
                d.dismiss();
                Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                Menus.start((Activity) v.getContext());
            } catch (Exception e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        }, 50);
    }
}

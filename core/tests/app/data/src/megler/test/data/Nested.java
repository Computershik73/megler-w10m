package megler.test.data;

import android.app.Activity;
import android.content.res.XmlResourceParser;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;

/** What an app asks of a view and a parent hears of: scrolling with a parent that takes part, layouts put off, a state that is its own, a transition's looks. */
final class Nested {
    private static final int BAR = 40, HIGH = 300, WIDE = 200, ROW = 50;
    private static final int EXACTLY = View.MeasureSpec.EXACTLY;
    private Nested() {}

    /** In the activity's window, for a list takes no touch outside of one. */
    private static void show(Activity a, View v, int wide, int high) {
        ((ViewGroup) a.findViewById(android.R.id.content)).addView(v, wide, high);
        v.measure(View.MeasureSpec.makeMeasureSpec(wide, EXACTLY), View.MeasureSpec.makeMeasureSpec(high, EXACTLY));
        v.layout(0, 0, wide, high);
    }
    private static void gone(View... views) { for (View v : views) ((ViewGroup) v.getParent()).removeView(v); }

    /** A parent with a bar over what scrolls in it, that goes first as that is scrolled up, and comes back with what is left over at its top: AppBarLayout's way. */
    private static final class Bar extends FrameLayout {
        final View scrolls;
        int starts, stops, left = BAR;
        Bar(Activity a, View scrolls) {
            super(a);
            this.scrolls = scrolls;
            final LayoutParams p = new LayoutParams(WIDE, HIGH - BAR);
            p.topMargin = BAR;
            addView(scrolls, p);
            show(a, this, WIDE, HIGH);
        }
        private int takes(int by) { left -= by; scrolls.offsetTopAndBottom(-by); return by; }
        @Override public boolean onStartNestedScroll(View child, View target, int axes) { return child == scrolls && target == scrolls && axes == SCROLL_AXIS_VERTICAL; }
        @Override public void onNestedScrollAccepted(View child, View target, int axes) { super.onNestedScrollAccepted(child, target, axes); starts++; }
        @Override public void onStopNestedScroll(View target) { super.onStopNestedScroll(target); stops++; }
        @Override public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) { if (dy > 0) consumed[1] = takes(Math.min(dy, left)); }
        @Override public void onNestedScroll(View target, int dxConsumed, int dyConsumed, int dxUnconsumed, int dyUnconsumed) { if (dyUnconsumed < 0) takes(Math.max(dyUnconsumed, left - BAR)); }
    }
    private static class Rows extends BaseAdapter {
        final int count;
        Rows(int count) { this.count = count; }
        @Override public int getCount() { return count; }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View was, ViewGroup parent) {
            final View v = was != null ? was : new View(parent.getContext());
            v.setLayoutParams(new ListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
            return v;
        }
    }
    private static ListView list(Activity a, int rows) {
        final ListView l = new ListView(a);
        l.setDividerHeight(0);
        l.setAdapter(new Rows(rows));
        return l;
    }
    /** A finger from one height to another by tens of pixels, still for a while before it goes. */
    private static void drag(View v, int from, int to) {
        final long down = android.os.SystemClock.uptimeMillis();
        long at = down;
        send(v, down, at, MotionEvent.ACTION_DOWN, from);
        for (int y = from; y != to; ) { y += to > y ? Math.min(10, to - y) : Math.max(-10, to - y); at += 10; send(v, down, at, MotionEvent.ACTION_MOVE, y); }
        for (int i = 0; i < 10; i++) { at += 40; send(v, down, at, MotionEvent.ACTION_MOVE, to); }
        send(v, down, at + 10, MotionEvent.ACTION_UP, to);
    }
    private static void send(View v, long down, long at, int action, int y) {
        final MotionEvent e = MotionEvent.obtain(down, at, action, 50, y, 0);
        v.dispatchTouchEvent(e);
        e.recycle();
    }
    private static String where(ListView l) { return l.getTop() + " " + l.getFirstVisiblePosition() + ":" + l.getChildAt(0).getTop(); }

    /** Once the activity's window is there: a list takes no touch outside of one. */
    static void start(Activity a) {
        final int slop = android.view.ViewConfiguration.get(a).getScaledTouchSlop(), first = 100 - slop, all = 116 - slop;
        ended("list-drag", dragged(a), "list 0 " + first + ' ' + all + " 0; rows 0 " + first + ' ' + all + " 0; ");
        ended("nested-scroll", scrolls(a), "false 40 1:-50 0; true 0 1:-10 0 220, 40 0:0 40; 0 60, 40 0; 4 28");
        Posted.start(a);
    }
    private static void ended(String name, String said, String wanted) { android.util.Log.i("DataTest", name + (said.equals(wanted) ? " ok" : " FAILED: " + said + ", not " + wanted)); }

    /**
     * A list dragged by a finger whose first move is long (moves come batched, one event a frame): it follows from that move on, all but the slop -- where
     * its rows take the finger down, and where the list has it. The first move was left out whole.
     */
    private static String dragged(Activity a) {
        final StringBuilder said = new StringBuilder();
        final int[] at = { 250, 150, 148, 146, 145, 143, 142, 140, 138, 137, 135, 134, 250, 250 };
        for (int k = 0; k < 2; k++) {
            final boolean rowsTake = k == 1;
            final ListView list = new ListView(a);
            list.setDividerHeight(0);
            list.setAdapter(new Rows(40) {
                @Override public View getView(int i, View was, ViewGroup parent) {
                    final View v = super.getView(i, was, parent);
                    if (rowsTake) v.setOnClickListener(x -> { });
                    return v;
                }
            });
            show(a, list, HIGH, HIGH);
            final long down = android.os.SystemClock.uptimeMillis();
            said.append(rowsTake ? "rows" : "list");
            for (int i = 0; i < at.length; i++) {
                send(list, down, down + i * 16 + (i == at.length - 1 ? 500 : 0), i == 0 ? MotionEvent.ACTION_DOWN : i == at.length - 1 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE, at[i]);
                if (i == 0 || i == 1 || i == 11 || i == 13) said.append(' ').append(list.getFirstVisiblePosition() * ROW - list.getChildAt(0).getTop());
            }
            said.append("; ");
            gone(list);
        }
        return said.toString();
    }

    static String scrolls(Activity a) {
        final StringBuilder said = new StringBuilder();
        final int slop = android.view.ViewConfiguration.get(a).getScaledTouchSlop();
        // A list that takes no part scrolls by itself: its parent hears nothing.
        final ListView own = list(a, 40);
        final Bar still = new Bar(a, own);
        drag(still, 250, 150 - slop);
        said.append(own.isNestedScrollingEnabled()).append(' ').append(where(own)).append(' ').append(still.starts);
        // One that does: the bar first, then the list; and back, the list first and then the bar.
        final ListView l = list(a, 40);
        l.setNestedScrollingEnabled(true);
        final Bar bar = new Bar(a, l);
        drag(bar, 250, 150 - slop);
        said.append("; ").append(l.isNestedScrollingEnabled()).append(' ').append(where(l)).append(' ').append(bar.left).append(' ').append(bar.starts).append(bar.stops).append(bar.getNestedScrollAxes());
        drag(bar, 50, 280);
        said.append(", ").append(where(l)).append(' ').append(bar.left);
        // A ScrollView likewise.
        final ScrollView s = new ScrollView(a);
        final View high = new View(a);
        high.setMinimumHeight(1000);
        s.addView(high);
        s.setNestedScrollingEnabled(true);
        final Bar over = new Bar(a, s);
        drag(over, 250, 150 - slop);
        said.append("; ").append(s.getTop()).append(' ').append(s.getScrollY());
        drag(over, 50, 280);
        said.append(", ").append(s.getTop()).append(' ').append(s.getScrollY());
        // And as the parent: a list in it that has come to its end goes on with the whole page.
        final ListView in = list(a, 5);
        in.setNestedScrollingEnabled(true);
        final LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(in, WIDE, 150);
        page.addView(new View(a), WIDE, 400);
        final ScrollView whole = new ScrollView(a);
        whole.addView(page);
        show(a, whole, WIDE, 200);
        drag(whole, 140, 140 - 130 - slop);
        said.append("; ").append(in.getLastVisiblePosition()).append(' ').append(whole.getScrollY());
        gone(still, bar, over, whole);
        return said.toString();
    }

    static String wishes(Activity a) throws Exception {
        final StringBuilder said = new StringBuilder();
        final FrameLayout top = new FrameLayout(a), g = new FrameLayout(a);
        final View v = new View(a);
        g.addView(v, 10, 10);
        top.addView(g, 50, 50);
        final int s = View.MeasureSpec.makeMeasureSpec(100, EXACTLY);
        top.measure(s, s);
        top.layout(0, 0, 100, 100);
        // Its layouts are put off, and made up for once.
        g.suppressLayout(true);
        g.layout(0, 0, 80, 80);
        said.append(g.isLayoutSuppressed()).append(' ').append(g.getWidth()).append(' ').append(g.isLayoutRequested());
        g.suppressLayout(false);
        said.append(' ').append(g.isLayoutRequested()).append(top.isLayoutRequested());
        top.measure(s, s);
        top.layout(0, 0, 100, 100);
        // A state that is not in its data: counted, and all of its parents' too while it is in them.
        v.setHasTransientState(true);
        v.setHasTransientState(true);
        v.setHasTransientState(false);
        said.append("; ").append(v.hasTransientState()).append(top.hasTransientState());
        g.removeView(v);
        said.append(top.hasTransientState());
        g.addView(v, 10, 10);
        said.append(top.hasTransientState());
        v.setHasTransientState(false);
        said.append(top.hasTransientState());
        // A transition's alpha is beside its own, and its being shown is nobody's layout.
        v.setBackgroundColor(Color.RED);
        top.measure(s, s);
        top.layout(0, 0, 100, 100);
        v.setAlpha(0.5f);
        v.setTransitionAlpha(0.5f);
        final Bitmap b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        top.draw(new Canvas(b));
        final int alpha = Color.alpha(b.getPixel(5, 5));
        said.append("; ").append(v.getAlpha()).append(' ').append(v.getTransitionAlpha()).append(' ').append(alpha > 58 && alpha < 70);
        v.setVisibility(View.INVISIBLE);
        v.setTransitionVisibility(View.VISIBLE);
        said.append(' ').append(v.getVisibility() == View.VISIBLE).append(top.isLayoutRequested());
        v.dispatchStartTemporaryDetach();
        said.append("; ").append(v.isTemporarilyDetached());
        v.dispatchFinishTemporaryDetach();
        said.append(v.isTemporarilyDetached());
        // A bundle's values in an XML of the app's.
        final Bundle extras = new Bundle();
        try (XmlResourceParser p = a.getResources().getXml(R.xml.extras)) {
            while (p.next() != XmlResourceParser.START_TAG) { }
            a.getResources().parseBundleExtras(p, extras);
        }
        said.append("; ").append(extras.size()).append(' ').append(extras.getCharSequence("text")).append(' ').append(extras.getBoolean("on")).append(' ').append(extras.getInt("number")).append(' ').append(extras.getFloat("part"));
        return said.toString();
    }
}

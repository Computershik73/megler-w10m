package megler.test.data;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

/** How often a view is measured, what makes it be laid out again, and layouts that go from the right to the left. */
final class LaidOut {
    private static final int EXACTLY = View.MeasureSpec.EXACTLY, AT_MOST = View.MeasureSpec.AT_MOST;
    private LaidOut() {}

    /** A view that counts, and wants half of what it may have. */
    private static class Counted extends View {
        int measured;
        Counted(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            measured++;
            setMeasuredDimension(resolveSize(MeasureSpec.getSize(w) / 2, w), resolveSize(20, h));
        }
    }
    private static void laid(View v, int wide, int high) {
        v.measure(View.MeasureSpec.makeMeasureSpec(wide, EXACTLY), View.MeasureSpec.makeMeasureSpec(high, EXACTLY));
        v.layout(0, 0, wide, high);
    }

    static String once(Activity a) {
        final StringBuilder said = new StringBuilder();
        // Six rows, each in the one before, whose children share what is left over by their weights: each measures its children twice.
        final LinearLayout top = new LinearLayout(a);
        LinearLayout in = top;
        for (int i = 0; i < 6; i++) {
            final LinearLayout next = new LinearLayout(a);
            in.addView(next, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            in = next;
        }
        final Counted deep = new Counted(a), other = new Counted(a);
        in.addView(deep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(other, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        laid(top, 400, 100);
        deep.measured = other.measured = 0;
        // Its neighbour asks for a layout: nothing has changed in the rows, which measure what is in them once at the most.
        other.requestLayout();
        laid(top, 400, 100);
        said.append(deep.measured <= 1).append(other.measured > 0);
        // Asked for its own, it is measured.
        deep.measured = 0;
        deep.requestLayout();
        laid(top, 400, 100);
        said.append(deep.measured > 0);
        // For exactly the size it has it is not measured, for another it is; and for one of before, no more than as it is laid out.
        final Counted c = new Counted(a);
        c.measure(View.MeasureSpec.makeMeasureSpec(100, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        c.layout(0, 0, c.getMeasuredWidth(), 20);
        said.append("; ").append(c.getMeasuredWidth()).append(' ').append(c.measured);
        c.measure(View.MeasureSpec.makeMeasureSpec(50, EXACTLY), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        said.append(' ').append(c.measured);
        c.measure(View.MeasureSpec.makeMeasureSpec(60, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        said.append(' ').append(c.getMeasuredWidth()).append(' ').append(c.measured);
        c.measure(View.MeasureSpec.makeMeasureSpec(100, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        said.append(' ').append(c.getMeasuredWidth()).append(' ').append(c.measured);
        c.layout(0, 0, 50, 20);
        said.append(' ').append(c.measured);
        c.forceLayout();
        c.measure(View.MeasureSpec.makeMeasureSpec(100, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        said.append(' ').append(c.measured);
        // One that asks for a layout as it is told its direction, between two measures (Opera Mini's start page has such a one): what was measured is forgotten under the measure.
        final Turned t = new Turned(a);
        t.measure(View.MeasureSpec.makeMeasureSpec(100, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        t.measure(View.MeasureSpec.makeMeasureSpec(60, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        t.layout(0, 0, 30, 20);
        t.measure(View.MeasureSpec.makeMeasureSpec(100, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        t.measure(View.MeasureSpec.makeMeasureSpec(60, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        t.measured = 0;
        t.setPaddingRelative(0, 0, 0, 0);
        t.measure(View.MeasureSpec.makeMeasureSpec(80, AT_MOST), View.MeasureSpec.makeMeasureSpec(20, EXACTLY));
        said.append("; ").append(t.getMeasuredWidth()).append(' ').append(t.measured);
        return said.toString();
    }

    private static final class Turned extends Counted {
        Turned(Activity a) { super(a); }
        @Override public void onRtlPropertiesChanged(int d) { requestLayout(); }
    }

    static String backgrounds(Activity a) {
        final StringBuilder said = new StringBuilder();
        final View v = new View(a);
        v.setBackground(new ColorDrawable(0xffff0000));
        laid(v, 40, 40);
        // Another of the same least size is no layout, one of another size is; none is.
        v.setBackground(new ColorDrawable(0xff00ff00));
        said.append(v.isLayoutRequested());
        v.setBackground(a.getDrawable(android.R.drawable.btn_star));
        said.append(v.isLayoutRequested());
        laid(v, 40, 40);
        v.setBackground(null);
        said.append(v.isLayoutRequested());
        // The same resource again is the drawable that is there.
        v.setBackgroundResource(android.R.drawable.btn_star);
        final Object one = v.getBackground();
        v.setBackgroundResource(android.R.drawable.btn_star);
        said.append("; ").append(v.getBackground() == one);
        v.setBackgroundColor(0xff0000ff);
        v.setBackgroundResource(android.R.drawable.btn_star);
        said.append(v.getBackground() != one);
        // What it keeps clear is the padding, but for a start and an end the view was given.
        final View w = new View(a);
        w.setBackground(new InsetDrawable(new ColorDrawable(0xff00ff00), 1, 2, 3, 4));
        said.append("; ").append(pads(w));
        w.setPaddingRelative(7, 8, 9, 10);
        w.setBackground(new InsetDrawable(new ColorDrawable(0xffff0000), 5, 6, 7, 8));
        said.append(' ').append(pads(w));
        w.setPadding(1, 1, 1, 1);
        said.append(' ').append(pads(w)).append(' ').append(w.isPaddingRelative());
        return said.toString();
    }
    private static String pads(View v) { return v.getPaddingLeft() + "," + v.getPaddingTop() + "," + v.getPaddingRight() + "," + v.getPaddingBottom(); }

    /** From the right to the left: said by a parent, for its children too that say nothing. */
    static String right(Activity a) {
        final StringBuilder said = new StringBuilder();
        final FrameLayout page = new FrameLayout(a);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        final LinearLayout row = new LinearLayout(a);
        row.setPaddingRelative(10, 0, 20, 0);
        final TextView first = new TextView(a), second = new TextView(a);
        row.addView(first, new LinearLayout.LayoutParams(30, 20));
        final LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(40, 20);
        p.setMarginStart(5);
        row.addView(second, p);
        second.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        page.addView(row, new FrameLayout.LayoutParams(200, 20, Gravity.TOP | Gravity.START));
        page.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        laid(page, 300, 100);
        // The row begins at the right, 10 from its edge there; its second is left of the first, 5 away from it.
        said.append(row.getLeft()).append(' ').append(first.getLeft()).append(' ').append(second.getLeft());
        said.append("; ").append(pads(row)).append(' ').append(row.getPaddingStart()).append(' ').append(row.getPaddingEnd());
        said.append("; ").append(first.getLayoutDirection()).append(second.getLayoutDirection()).append(' ').append(first.getTextAlignment()).append(first.getTextDirection());
        // (The alignment of a text is its parent's only where it says so, unlike the direction.)
        row.setTextAlignment(View.TEXT_ALIGNMENT_INHERIT);
        second.setTextAlignment(View.TEXT_ALIGNMENT_INHERIT);
        said.append(' ').append(second.getTextAlignment());
        final RelativeLayout r = new RelativeLayout(a);
        final View at = new View(a), beside = new View(a);
        at.setId(7);
        final RelativeLayout.LayoutParams start = new RelativeLayout.LayoutParams(20, 20), after = new RelativeLayout.LayoutParams(20, 20);
        start.addRule(RelativeLayout.ALIGN_PARENT_START);
        after.addRule(RelativeLayout.END_OF, 7);
        r.addView(at, start);
        r.addView(beside, after);
        page.addView(r, new FrameLayout.LayoutParams(100, 20));
        laid(page, 300, 100);
        said.append("; ").append(at.getLeft()).append(' ').append(beside.getLeft());
        // Left to right again, all of it.
        page.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        r.requestLayout();
        laid(page, 300, 100);
        said.append("; ").append(row.getLeft()).append(' ').append(first.getLeft()).append(' ').append(second.getLeft()).append(' ').append(at.getLeft()).append(' ').append(beside.getLeft());
        return said.toString();
    }

    /** What a view may be, as Android names it for a selector; and the platform's own numbers by their class, where apps look for the status bar's height. */
    static String names(Activity a) throws ReflectiveOperationException {
        final StringBuilder said = new StringBuilder();
        final int[][] sets = new int[3][];
        new View(a) { { sets[0] = PRESSED_ENABLED_STATE_SET; sets[1] = PRESSED_FOCUSED_SELECTED_WINDOW_FOCUSED_STATE_SET; sets[2] = ENABLED_FOCUSED_SELECTED_STATE_SET; } };
        for (int[] set : sets) {
            java.util.Arrays.sort(set = set.clone());
            for (int s : set) said.append(Integer.toHexString(s & 0xffff)).append(' ');
        }
        final Object r = Class.forName("com.android.internal.R$dimen").newInstance();
        final int bar = r.getClass().getField("status_bar_height").getInt(r);
        said.append("; ").append(bar == a.getResources().getIdentifier("status_bar_height", "dimen", "android")).append(a.getResources().getDimensionPixelSize(bar) > 0);
        final Class<?> styleable = Class.forName("com.android.internal.R$styleable");
        said.append("; ").append(((int[]) styleable.getField("TextView").get(null)).length > 50).append(((int[]) styleable.getField("TextView").get(null))[styleable.getField("TextView_text").getInt(null)] == android.R.attr.text);
        return said.toString();
    }
}

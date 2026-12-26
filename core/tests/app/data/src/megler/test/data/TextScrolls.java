package megler.test.data;

import android.content.Context;
import android.graphics.Rect;
import android.text.InputType;
import android.text.Selection;
import android.text.Spannable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Scroller;
import android.widget.TextView;

/**
 * A text longer or higher than its view, scrolled to its cursor before each frame, as Android's TextView does it: a field of one line as it is
 * typed into and as its cursor goes about in it, one of several lines that shows three of them, a text at the bottom of its view, one that a
 * finger has scrolled; and what the page round it is asked to show. (What was typed past the edge was not seen. Letters of 20 pixels, 12 wide.)
 */
final class TextScrolls {
    private static final int LINE = InputType.TYPE_CLASS_TEXT, LINES = LINE | InputType.TYPE_TEXT_FLAG_MULTI_LINE;

    private TextScrolls() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    static String all(Context c) {
        StringBuilder bad = new StringBuilder();
        try {
            line(bad, c);
            lines(bad, c);
            finger(bad, c);
            around(bad, c);
        } catch (Exception | LinkageError e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }

    private static <T extends TextView> T text(T v, String text) {
        v.setPadding(0, 0, 0, 0);
        v.setBackground(null);
        v.setMinHeight(0);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        v.setText(text);
        return v;
    }
    private static EditText field(Context c, String text, int type) {
        EditText f = new EditText(c);
        f.setInputType(type);
        if (type == LINES) f.setSingleLine(false);
        return text(f, text);
    }
    /** Laid out and drawn once, as in a window: where the text is scrolled to then, from the left of its first line (a line without an end begins far to the right where it is centred). */
    private static String frame(TextView v, int width, int height) {
        if (v.getLayoutParams() == null) v.setLayoutParams(new android.view.ViewGroup.LayoutParams(width, height > 0 ? height : android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                  height > 0 ? View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY) : View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        v.layout(0, 0, width, v.getMeasuredHeight());
        return frame(v);
    }
    private static String frame(TextView v) {
        v.getViewTreeObserver().dispatchOnPreDraw();
        return v.getScrollX() - (int) Math.floor(v.getLayout().getLineLeft(0)) + "," + v.getScrollY();
    }
    private static String to(EditText f, int... places) {
        StringBuilder s = new StringBuilder();
        for (int p : places) {
            f.setSelection(p);
            s.append(s.length() > 0 ? " " : "").append(frame(f));
        }
        return s.toString();
    }

    private static void line(StringBuilder bad, Context c) {
        EditText f = field(c, "abcdefghijklmnopqrst", LINE);
        f.setSelection(0);
        is(bad, "a line of 240 in 120", "0,0", frame(f, 120, 20));
        // (Ten pixels of room beside the cursor, but none past the text's end.)
        is(bad, "its cursor about", "10,0 70,0 70,0 120,0 110,0 0,0", to(f, 10, 15, 14, 20, 10, 0));
        f.setSelection(20);
        f.getText().append("uvw");
        is(bad, "typed at the end", "156,0", frame(f, 120, 20));
        is(bad, "how far it goes", "true false", f.canScrollHorizontally(-1) + " " + f.canScrollHorizontally(1));
        f.getText().clear();
        is(bad, "emptied", "0,0", frame(f, 120, 20));
        f = field(c, "abcdefghijklmnopqrst", LINE);
        f.setGravity(Gravity.CENTER);
        f.setSelection(20);
        String s = frame(f, 120, 20);
        is(bad, "in the middle", "120,0 0,0", s + " " + to(f, 0));
        f.setText("abc");
        is(bad, "short, in the middle", "-42,0", frame(f, 120, 20));
        f = field(c, "abcdefghijklmnopqrst", LINE);
        f.setGravity(Gravity.RIGHT);
        f.setSelection(0);
        s = frame(f, 120, 20);
        is(bad, "at the right", "0,0 120,0", s + " " + to(f, 20));
        Scroller slow = new Scroller(c);
        f = field(c, "abcdefghijklmnopqrst", LINE);
        f.setScroller(slow);
        f.setSelection(20);
        is(bad, "an app's own way of scrolling", "0,0 120", frame(f, 120, 20) + " " + slow.getFinalX());
    }

    private static void lines(StringBuilder bad, Context c) {
        EditText f = field(c, "1\n2\n3\n4\n5", LINES);
        f.setMaxLines(3);
        f.setSelection(9);
        String s = frame(f, 120, 0);
        is(bad, "three of five lines", "0,40 60 5", s + " " + f.getHeight() + " " + f.getLineCount());
        is(bad, "its cursor about", "0,0 0,10 0,30 0,30", to(f, 0, 4, 6, 5));
        f.setSelection(9);
        f.getText().append("\n6");
        is(bad, "one more line", "0,60", frame(f, 120, 0));
        is(bad, "how far it goes", "true false", f.canScrollVertically(-1) + " " + f.canScrollVertically(1));
        TextView v = text(new TextView(c), "1\n2\n3\n4\n5");
        is(bad, "a text without a cursor", "0,0", frame(v, 120, 60));
        v = text(new TextView(c), "1\n2\n3\n4\n5");
        v.setGravity(Gravity.BOTTOM);
        is(bad, "at the bottom", "0,40", frame(v, 120, 60));
    }

    private static MotionEvent touch(int action, long at, float x) { return MotionEvent.obtain(1000, 1000 + at, action, x, 10, 0); }
    private static void finger(StringBuilder bad, Context c) {
        EditText f = field(c, "abcdefghijklmnopqrst", LINE);
        frame(f, 120, 20);
        f.requestFocus();                   /* (else the finger that brings it puts the cursor under itself) */
        f.setSelection(0);
        frame(f);
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_DOWN, 0, 110));
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_MOVE, 20, 60));
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_MOVE, 40, 20));
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_UP, 400, 20));
        /* (The cursor goes along, to the letter the view begins with now, and the text comes back by as much as shows what is before that.) */
        is(bad, "a finger", "90 7 74,0", f.getScrollX() + " " + f.getSelectionStart() + " " + frame(f));
        is(bad, "seen already", "false 7", f.moveCursorToVisibleOffset() + " " + f.getSelectionStart());
        f.scrollTo(0, 0);
        is(bad, "back to what is seen", "false 7", f.moveCursorToVisibleOffset() + " " + f.getSelectionStart());
        f.setSelection(20);
        frame(f);
        f.scrollTo(12, 0);
        is(bad, "the last that is seen", "true 11", f.moveCursorToVisibleOffset() + " " + f.getSelectionStart());
    }

    private static void around(StringBuilder bad, Context c) {
        final Rect[] asked = new Rect[1];
        FrameLayout page = new FrameLayout(c) {
            @Override public boolean requestChildRectangleOnScreen(View child, Rect r, boolean now) { asked[0] = new Rect(r); return false; }
        };
        EditText f = field(c, "1\n2\n3\n4\n5", LINES);
        f.setPadding(3, 5, 3, 7);
        page.addView(f, new FrameLayout.LayoutParams(126, 112));
        page.measure(View.MeasureSpec.makeMeasureSpec(126, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
        page.layout(0, 0, 126, 60);
        f.setSelection(9);
        frame(f);
        is(bad, "not asked for without the focus", "null", asked[0]);
        f.requestFocus();
        f.setSelection(5);
        frame(f);
        is(bad, "the cursor's place asked for", "Rect(13, 45 - 17, 65)", asked[0]);
        f.setSelection(9);
        frame(f);
        is(bad, "with the padding below the last line", "Rect(13, 85 - 17, 112)", asked[0]);
        Rect r = new Rect();
        f.setSelection(4);
        f.getFocusedRect(r);
        is(bad, "where the cursor is", "Rect(1, 45 - 5, 72)", r);
        Selection.setSelection((Spannable) f.getText(), 4, 5);
        f.getFocusedRect(r);
        is(bad, "where a selection is", "Rect(3, 45 - 15, 72)", r);
    }
}

package android.text.method;

import android.text.Layout;
import android.text.NoCopySpan;
import android.text.Selection;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

/** Text with links, as Android's: a tap on a ClickableSpan clicks it; the arrow keys go from link to link and scroll, Enter clicks the one they are at. */
public class LinkMovementMethod extends ScrollingMovementMethod {
    private static final int CLICK = 1, UP = 2, DOWN = 3;
    /* The focus came from below: the first key up goes to the last link that shows. */
    private static final Object FROM_BELOW = new NoCopySpan.Concrete();
    private static LinkMovementMethod sInstance;
    public static MovementMethod getInstance() { if (sInstance == null) sInstance = new LinkMovementMethod(); return sInstance; }

    @Override public boolean canSelectArbitrarily() { return true; }
    @Override public void initialize(TextView w, Spannable t) { Selection.removeSelection(t); t.removeSpan(FROM_BELOW); }
    @Override public void onTakeFocus(TextView w, Spannable t, int direction) {
        Selection.removeSelection(t);
        if ((direction & View.FOCUS_BACKWARD) != 0) t.setSpan(FROM_BELOW, 0, 0, Spanned.SPAN_POINT_POINT); else t.removeSpan(FROM_BELOW);
    }
    @Override protected boolean handleMovementKey(TextView w, Spannable t, int code, int state, KeyEvent e) {
        if ((code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) && KeyEvent.metaStateHasNoModifiers(state)
                && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && action(CLICK, w, t)) return true;
        return super.handleMovementKey(w, t, code, state, e);
    }
    @Override protected boolean up(TextView w, Spannable t) { return action(UP, w, t) || super.up(w, t); }
    @Override protected boolean down(TextView w, Spannable t) { return action(DOWN, w, t) || super.down(w, t); }
    @Override protected boolean left(TextView w, Spannable t) { return action(UP, w, t) || super.left(w, t); }
    @Override protected boolean right(TextView w, Spannable t) { return action(DOWN, w, t) || super.right(w, t); }

    private static boolean action(int what, TextView w, Spannable t) {
        Layout l = w.getLayout();
        int y = w.getScrollY(), first = l.getLineStart(l.getLineForVertical(y)),
                last = l.getLineEnd(l.getLineForVertical(y + w.getHeight() - w.getTotalPaddingTop() - w.getTotalPaddingBottom()));
        int a = Selection.getSelectionStart(t), b = Selection.getSelectionEnd(t), start = Math.min(a, b), end = Math.max(a, b);
        if (start < 0 && t.getSpanStart(FROM_BELOW) >= 0) start = end = t.length();
        if (start > last) start = end = Integer.MAX_VALUE;   /* what is selected is out of sight */
        if (end < first) start = end = -1;
        if (what == CLICK) {
            if (start == end) return false;
            ClickableSpan[] at = t.getSpans(start, end, ClickableSpan.class);
            if (at.length == 1) at[0].onClick(w);
            return false;
        }
        int bestStart = what == UP ? -1 : Integer.MAX_VALUE, bestEnd = bestStart;
        for (ClickableSpan link : t.getSpans(first, last, ClickableSpan.class)) {
            int s = t.getSpanStart(link), e = t.getSpanEnd(link);
            if (what == UP ? (e < end || start == end) && e > bestEnd : (s > start || start == end) && s < bestStart) { bestStart = s; bestEnd = e; }
        }
        if (what == UP) { if (bestStart < 0) return false; Selection.setSelection(t, bestEnd, bestStart); return true; }
        if (bestEnd == Integer.MAX_VALUE) return false;
        Selection.setSelection(t, bestStart, bestEnd);
        return true;
    }
    @Override public boolean onTouchEvent(TextView w, Spannable t, MotionEvent e) {
        int action = e.getAction();
        Layout l = w.getLayout();
        if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_DOWN) && l != null) {
            int x = (int) e.getX() - w.getTotalPaddingLeft() + w.getScrollX(), y = (int) e.getY() - w.getTotalPaddingTop() + w.getScrollY();
            int at = l.getOffsetForHorizontal(l.getLineForVertical(y), x);
            ClickableSpan[] links = t.getSpans(at, at, ClickableSpan.class);
            if (links.length != 0) {
                if (action == MotionEvent.ACTION_UP) links[0].onClick(w);
                else Selection.setSelection(t, t.getSpanStart(links[0]), t.getSpanEnd(links[0]));
                return true;
            }
            Selection.removeSelection(t);
        }
        return super.onTouchEvent(w, t, e);
    }
}

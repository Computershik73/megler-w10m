package android.text.method;

import android.text.Layout;
import android.text.Spannable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

/** Text longer than its view, scrolled by a finger and by the keys that would move a cursor, as Android's. */
public class ScrollingMovementMethod extends BaseMovementMethod implements MovementMethod {
    private static ScrollingMovementMethod sInstance;
    public static MovementMethod getInstance() { if (sInstance == null) sInstance = new ScrollingMovementMethod(); return sInstance; }

    @Override protected boolean left(TextView w, Spannable t) { return scrollLeft(w, t, 1); }
    @Override protected boolean right(TextView w, Spannable t) { return scrollRight(w, t, 1); }
    @Override protected boolean up(TextView w, Spannable t) { return scrollUp(w, t, 1); }
    @Override protected boolean down(TextView w, Spannable t) { return scrollDown(w, t, 1); }
    @Override protected boolean pageUp(TextView w, Spannable t) { return scrollPageUp(w, t); }
    @Override protected boolean pageDown(TextView w, Spannable t) { return scrollPageDown(w, t); }
    @Override protected boolean top(TextView w, Spannable t) { return scrollTop(w, t); }
    @Override protected boolean bottom(TextView w, Spannable t) { return scrollBottom(w, t); }
    @Override protected boolean lineStart(TextView w, Spannable t) { return scrollLineStart(w, t); }
    @Override protected boolean lineEnd(TextView w, Spannable t) { return scrollLineEnd(w, t); }
    @Override protected boolean home(TextView w, Spannable t) { return top(w, t); }
    @Override protected boolean end(TextView w, Spannable t) { return bottom(w, t); }

    @Override public boolean onTouchEvent(TextView w, Spannable t, MotionEvent e) { return Touch.onTouchEvent(w, t, e); }
    /** Come to forwards the text shows its beginning, backwards its end. */
    @Override public void onTakeFocus(TextView w, Spannable t, int direction) {
        Layout l = w.getLayout();
        if (l == null) return;
        if ((direction & View.FOCUS_FORWARD) != 0) w.scrollTo(w.getScrollX(), l.getLineTop(0));
        if ((direction & View.FOCUS_BACKWARD) != 0)
            w.scrollTo(w.getScrollX(), l.getLineTop(l.getLineCount()) - (w.getHeight() - w.getTotalPaddingTop() - w.getTotalPaddingBottom()));
    }
}

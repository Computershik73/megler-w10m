package android.text.method;

import android.text.Layout;
import android.text.NoCopySpan;
import android.text.Spannable;
import android.text.Spanned;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.TextView;

/** A text drawn along by a finger, as Android's: where it went down and how the text was scrolled then is kept with the text, as a span. */
public class Touch {
    private Touch() {}
    private static final class Drag implements NoCopySpan {
        float x, y;
        final int scrollX, scrollY;
        boolean farEnough, used;
        Drag(float x, float y, int scrollX, int scrollY) { this.x = x; this.y = y; this.scrollX = scrollX; this.scrollY = scrollY; }
    }
    private static Drag[] drags(Spannable t) { return t.getSpans(0, t.length(), Drag.class); }

    /** Scrolled there, but sideways no further than the lines that show go, or as they are aligned where they are narrower than the view. */
    public static void scrollTo(TextView w, Layout l, int x, int y) {
        int across = w.getWidth() - w.getTotalPaddingLeft() - w.getTotalPaddingRight();
        int first = l.getLineForVertical(y), left = 0, right = across;
        Layout.Alignment a = l.getParagraphAlignment(first);
        boolean ltr = l.getParagraphDirection(first) > 0;
        if (w.isHorizontallyScrollable()) {
            int last = l.getLineForVertical(y + w.getHeight() - w.getTotalPaddingTop() - w.getTotalPaddingBottom());
            left = Integer.MAX_VALUE;
            right = 0;
            for (int i = first; i <= last; i++) {
                left = (int) Math.min(left, l.getLineLeft(i));
                right = (int) Math.max(right, l.getLineRight(i));
            }
        }
        int spare = across - (right - left);
        if (spare <= 0) x = Math.max(Math.min(x, right - across), left);
        else if (a == Layout.Alignment.ALIGN_CENTER) x = left - spare / 2;
        else if (a == Layout.Alignment.ALIGN_RIGHT || a == (ltr ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL)) x = left - spare;
        else x = left;
        w.scrollTo(x, y);
    }

    public static boolean onTouchEvent(TextView w, Spannable t, MotionEvent e) {
        Drag[] drags;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                for (Drag d : drags(t)) t.removeSpan(d);
                t.setSpan(new Drag(e.getX(), e.getY(), w.getScrollX(), w.getScrollY()), 0, 0, Spanned.SPAN_MARK_MARK);
                return true;
            case MotionEvent.ACTION_UP:
                drags = drags(t);
                for (Drag d : drags) t.removeSpan(d);
                return drags.length > 0 && drags[0].used;
            case MotionEvent.ACTION_MOVE:
                drags = drags(t);
                if (drags.length == 0) return false;
                Drag d = drags[0];
                if (!d.farEnough) {
                    int slop = ViewConfiguration.get(w.getContext()).getScaledTouchSlop();
                    d.farEnough = Math.abs(e.getX() - d.x) >= slop || Math.abs(e.getY() - d.y) >= slop;
                }
                if (!d.farEnough) return false;
                d.used = true;
                /* (With Shift a drag selects, and the text goes with the finger past the edge of the view.) */
                boolean selects = (e.getMetaState() & KeyEvent.META_SHIFT_ON) != 0 || MetaKeyKeyListener.getMetaState(t, MetaKeyKeyListener.META_SHIFT_ON) == 1
                        || MetaKeyKeyListener.getMetaState(t, MetaKeyKeyListener.META_SELECTING) != 0;
                int dx = (int) (selects ? e.getX() - d.x : d.x - e.getX()), dy = (int) (selects ? e.getY() - d.y : d.y - e.getY());
                d.x = e.getX();
                d.y = e.getY();
                Layout l = w.getLayout();
                int x = w.getScrollX(), y = w.getScrollY(), room = w.getHeight() - w.getTotalPaddingTop() - w.getTotalPaddingBottom();
                scrollTo(w, l, x + dx, Math.max(Math.min(y + dy, l.getHeight() - room), 0));
                if (x != w.getScrollX() || y != w.getScrollY()) w.cancelLongPress();
                return true;
            default: return false;
        }
    }
    /** How the text was scrolled when the finger went down; -1 where none is down. */
    public static int getInitialScrollX(TextView w, Spannable t) { Drag[] d = drags(t); return d.length > 0 ? d[0].scrollX : -1; }
    public static int getInitialScrollY(TextView w, Spannable t) { Drag[] d = drags(t); return d.length > 0 ? d[0].scrollY : -1; }
}

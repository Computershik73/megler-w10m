package android.text.method;

import android.text.Layout;
import android.text.Spannable;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.TextView;

/**
 * What the keys that move about a text ask of a movement method, by name (left, lineStart, pageDown ...), and how a text is scrolled by lines and
 * pages, as Android's: the arrow keys, Home, End, Page Up and Page Down alone, with Ctrl and with Alt; a mouse's wheel. (The keys did nothing.)
 */
public class BaseMovementMethod implements MovementMethod {
    @Override public boolean canSelectArbitrarily() { return false; }
    @Override public void initialize(TextView w, Spannable t) {}
    @Override public void onTakeFocus(TextView w, Spannable t, int direction) {}
    @Override public boolean onTouchEvent(TextView w, Spannable t, MotionEvent e) { return false; }
    @Override public boolean onTrackballEvent(TextView w, Spannable t, MotionEvent e) { return false; }

    @Override public boolean onKeyDown(TextView w, Spannable t, int code, KeyEvent e) { return used(t, handleMovementKey(w, t, code, getMovementMetaState(t, e), e)); }
    @Override public boolean onKeyUp(TextView w, Spannable t, int code, KeyEvent e) { return false; }
    /** A key that was pressed so many times at once. */
    @Override public boolean onKeyOther(TextView w, Spannable t, KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_UNKNOWN || e.getAction() != KeyEvent.ACTION_MULTIPLE) return false;
        int state = getMovementMetaState(t, e);
        boolean any = false;
        for (int i = e.getRepeatCount(); i > 0 && handleMovementKey(w, t, e.getKeyCode(), state, e); i--) any = true;
        return used(t, any);
    }
    private static boolean used(Spannable t, boolean handled) {
        if (handled) { MetaKeyKeyListener.adjustMetaAfterKeypress(t); MetaKeyKeyListener.resetLockedMeta(t); }
        return handled;
    }
    /** The modifiers held but Shift, which only says that the text is selected on the way. */
    protected int getMovementMetaState(Spannable t, KeyEvent e) {
        int state = MetaKeyKeyListener.getMetaState(t, e) & ~(MetaKeyKeyListener.META_ALT_LOCKED | MetaKeyKeyListener.META_SYM_LOCKED);
        return KeyEvent.normalizeMetaState(state) & ~KeyEvent.META_SHIFT_MASK;
    }
    protected boolean handleMovementKey(TextView w, Spannable t, int code, int state, KeyEvent e) {
        boolean plain = KeyEvent.metaStateHasNoModifiers(state), ctrl = KeyEvent.metaStateHasModifiers(state, KeyEvent.META_CTRL_ON),
                alt = KeyEvent.metaStateHasModifiers(state, KeyEvent.META_ALT_ON);
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: return plain ? left(w, t) : ctrl ? leftWord(w, t) : alt && lineStart(w, t);
            case KeyEvent.KEYCODE_DPAD_RIGHT: return plain ? right(w, t) : ctrl ? rightWord(w, t) : alt && lineEnd(w, t);
            case KeyEvent.KEYCODE_DPAD_UP: return plain ? up(w, t) : alt ? top(w, t) : ctrl && previousParagraph(w, t);
            case KeyEvent.KEYCODE_DPAD_DOWN: return plain ? down(w, t) : alt ? bottom(w, t) : ctrl && nextParagraph(w, t);
            case KeyEvent.KEYCODE_PAGE_UP: return plain ? pageUp(w, t) : alt && top(w, t);
            case KeyEvent.KEYCODE_PAGE_DOWN: return plain ? pageDown(w, t) : alt && bottom(w, t);
            case KeyEvent.KEYCODE_MOVE_HOME: return plain ? home(w, t) : ctrl && top(w, t);
            case KeyEvent.KEYCODE_MOVE_END: return plain ? end(w, t) : ctrl && bottom(w, t);
            default: return false;
        }
    }
    /** A mouse's wheel; with Shift it goes sideways. */
    @Override public boolean onGenericMotionEvent(TextView w, Spannable t, MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_CLASS_POINTER) == 0 || e.getAction() != MotionEvent.ACTION_SCROLL) return false;
        boolean sideways = (e.getMetaState() & KeyEvent.META_SHIFT_ON) != 0;
        float wheel = e.getAxisValue(MotionEvent.AXIS_VSCROLL), v = sideways ? 0 : -wheel, h = sideways ? wheel : e.getAxisValue(MotionEvent.AXIS_HSCROLL);
        boolean any = false;
        if (h < 0) any = scrollLeft(w, t, (int) Math.ceil(-h)); else if (h > 0) any = scrollRight(w, t, (int) Math.ceil(h));
        if (v < 0) any |= scrollUp(w, t, (int) Math.ceil(-v)); else if (v > 0) any |= scrollDown(w, t, (int) Math.ceil(v));
        return any;
    }

    protected boolean left(TextView w, Spannable t) { return false; }
    protected boolean right(TextView w, Spannable t) { return false; }
    protected boolean up(TextView w, Spannable t) { return false; }
    protected boolean down(TextView w, Spannable t) { return false; }
    protected boolean pageUp(TextView w, Spannable t) { return false; }
    protected boolean pageDown(TextView w, Spannable t) { return false; }
    protected boolean top(TextView w, Spannable t) { return false; }
    protected boolean bottom(TextView w, Spannable t) { return false; }
    protected boolean lineStart(TextView w, Spannable t) { return false; }
    protected boolean lineEnd(TextView w, Spannable t) { return false; }
    protected boolean leftWord(TextView w, Spannable t) { return false; }
    protected boolean rightWord(TextView w, Spannable t) { return false; }
    protected boolean home(TextView w, Spannable t) { return false; }
    protected boolean end(TextView w, Spannable t) { return false; }
    public boolean previousParagraph(TextView w, Spannable t) { return false; }
    public boolean nextParagraph(TextView w, Spannable t) { return false; }

    // ---- the text scrolled in its view; each says whether there was anywhere to go
    private static int room(TextView w) { return w.getHeight() - w.getTotalPaddingTop() - w.getTotalPaddingBottom(); }
    private static int across(TextView w) { return w.getWidth() - w.getTotalPaddingLeft() - w.getTotalPaddingRight(); }
    private static int firstLine(TextView w) { return w.getLayout().getLineForVertical(w.getScrollY()); }
    private static int lastLine(TextView w) { return w.getLayout().getLineForVertical(w.getScrollY() + room(w)); }
    private static int character(TextView w) { return (int) Math.ceil(w.getPaint().getFontSpacing()); }
    /** How far the lines that show go to the left, to the right. */
    private static int leftmost(TextView w) {
        int x = Integer.MAX_VALUE;
        for (int i = firstLine(w), last = lastLine(w); i <= last; i++) x = Math.min(x, (int) Math.floor(w.getLayout().getLineLeft(i)));
        return x;
    }
    private static int rightmost(TextView w) {
        int x = Integer.MIN_VALUE;
        for (int i = firstLine(w), last = lastLine(w); i <= last; i++) x = Math.max(x, (int) Math.ceil(w.getLayout().getLineRight(i)));
        return x;
    }
    protected boolean scrollLeft(TextView w, Spannable t, int amount) {
        int x = w.getScrollX(), least = leftmost(w);
        if (x <= least) return false;
        w.scrollTo(Math.max(x - character(w) * amount, least), w.getScrollY());
        return true;
    }
    protected boolean scrollRight(TextView w, Spannable t, int amount) {
        int x = w.getScrollX(), most = rightmost(w) - across(w);
        if (x >= most) return false;
        w.scrollTo(Math.min(x + character(w) * amount, most), w.getScrollY());
        return true;
    }
    protected boolean scrollUp(TextView w, Spannable t, int amount) {
        Layout l = w.getLayout();
        int y = w.getScrollY(), line = l.getLineForVertical(y);
        if (l.getLineTop(line) == y) line--;   /* it shows whole: the one above it */
        if (line < 0) return false;
        Touch.scrollTo(w, l, w.getScrollX(), l.getLineTop(Math.max(line - amount + 1, 0)));
        return true;
    }
    protected boolean scrollDown(TextView w, Spannable t, int amount) {
        Layout l = w.getLayout();
        int room = room(w), bottom = w.getScrollY() + room, line = l.getLineForVertical(bottom), last = l.getLineCount() - 1;
        if (l.getLineTop(line + 1) < bottom + 1) line++;   /* it shows whole: the one below it */
        if (line > last) return false;
        Touch.scrollTo(w, l, w.getScrollX(), l.getLineTop(Math.min(line + amount - 1, last) + 1) - room);
        return true;
    }
    protected boolean scrollPageUp(TextView w, Spannable t) {
        Layout l = w.getLayout();
        Touch.scrollTo(w, l, w.getScrollX(), l.getLineTop(l.getLineForVertical(w.getScrollY() - room(w))));
        return true;
    }
    protected boolean scrollPageDown(TextView w, Spannable t) {
        Layout l = w.getLayout();
        int room = room(w);
        Touch.scrollTo(w, l, w.getScrollX(), l.getLineTop(l.getLineForVertical(w.getScrollY() + room + room) + 1) - room);
        return true;
    }
    protected boolean scrollTop(TextView w, Spannable t) {
        Touch.scrollTo(w, w.getLayout(), w.getScrollX(), 0);
        return true;
    }
    protected boolean scrollBottom(TextView w, Spannable t) {
        Layout l = w.getLayout();
        Touch.scrollTo(w, l, w.getScrollX(), l.getLineTop(l.getLineCount()) - room(w));
        return true;
    }
    protected boolean scrollLineStart(TextView w, Spannable t) {
        int least = leftmost(w);
        if (w.getScrollX() <= least) return false;
        w.scrollTo(least, w.getScrollY());
        return true;
    }
    protected boolean scrollLineEnd(TextView w, Spannable t) {
        int most = rightmost(w) - across(w);
        if (w.getScrollX() >= most) return false;
        w.scrollTo(most, w.getScrollY());
        return true;
    }
}

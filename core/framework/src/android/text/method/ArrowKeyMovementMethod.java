package android.text.method;

import android.graphics.Rect;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.Spanned;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

/**
 * Editable and selectable text, as Android's: the arrow keys move the cursor by characters and lines, with Ctrl by words and paragraphs, with Alt
 * to the ends, and select with Shift; a tap puts the cursor where it lands; a finger drawn over a text longer than its view scrolls it, and the
 * cursor then goes to the nearest place that shows. (A finger scrolled nothing: what a field did not show could not be reached.)
 */
public class ArrowKeyMovementMethod extends BaseMovementMethod implements MovementMethod {
    private static ArrowKeyMovementMethod sInstance;
    public static MovementMethod getInstance() { if (sInstance == null) sInstance = new ArrowKeyMovementMethod(); return sInstance; }

    private static boolean selecting(Spannable t) {
        return MetaKeyKeyListener.getMetaState(t, MetaKeyKeyListener.META_SHIFT_ON) == 1 || MetaKeyKeyListener.getMetaState(t, MetaKeyKeyListener.META_SELECTING) != 0;
    }
    private static void put(Spannable t, int at) { if (selecting(t)) Selection.extendSelection(t, at); else Selection.setSelection(t, at); }

    @Override public boolean canSelectArbitrarily() { return true; }
    @Override public void initialize(TextView w, Spannable t) { Selection.setSelection(t, 0); }
    /** By the keys, but down from above, the cursor goes to the end; a finger puts it where it is. */
    @Override public void onTakeFocus(TextView w, Spannable t, int direction) {
        if ((direction & (View.FOCUS_FORWARD | View.FOCUS_DOWN)) == 0 || w.getLayout() == null) Selection.setSelection(t, t.length());
    }
    @Override protected boolean handleMovementKey(TextView w, Spannable t, int code, int state, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_DPAD_CENTER && KeyEvent.metaStateHasNoModifiers(state) && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                && MetaKeyKeyListener.getMetaState(t, MetaKeyKeyListener.META_SELECTING, e) != 0) return w.showContextMenu();
        return super.handleMovementKey(w, t, code, state, e);
    }
    @Override protected boolean left(TextView w, Spannable t) { return selecting(t) ? Selection.extendLeft(t, w.getLayout()) : Selection.moveLeft(t, w.getLayout()); }
    @Override protected boolean right(TextView w, Spannable t) { return selecting(t) ? Selection.extendRight(t, w.getLayout()) : Selection.moveRight(t, w.getLayout()); }
    @Override protected boolean up(TextView w, Spannable t) { return selecting(t) ? Selection.extendUp(t, w.getLayout()) : Selection.moveUp(t, w.getLayout()); }
    @Override protected boolean down(TextView w, Spannable t) { return selecting(t) ? Selection.extendDown(t, w.getLayout()) : Selection.moveDown(t, w.getLayout()); }
    @Override protected boolean top(TextView w, Spannable t) { put(t, 0); return true; }
    @Override protected boolean bottom(TextView w, Spannable t) { put(t, t.length()); return true; }
    @Override protected boolean lineStart(TextView w, Spannable t) { return selecting(t) ? Selection.extendToLeftEdge(t, w.getLayout()) : Selection.moveToLeftEdge(t, w.getLayout()); }
    @Override protected boolean lineEnd(TextView w, Spannable t) { return selecting(t) ? Selection.extendToRightEdge(t, w.getLayout()) : Selection.moveToRightEdge(t, w.getLayout()); }
    @Override protected boolean home(TextView w, Spannable t) { return lineStart(w, t); }
    @Override protected boolean end(TextView w, Spannable t) { return lineEnd(w, t); }
    @Override protected boolean leftWord(TextView w, Spannable t) { return Selection.moveToPreceding(t, words(w, t), selecting(t)); }
    @Override protected boolean rightWord(TextView w, Spannable t) { return Selection.moveToFollowing(t, words(w, t), selecting(t)); }
    private static WordIterator words(TextView w, Spannable t) {
        WordIterator words = w.getWordIterator();
        words.setCharSequence(t, w.getSelectionEnd(), w.getSelectionEnd());
        return words;
    }
    @Override public boolean previousParagraph(TextView w, Spannable t) { return selecting(t) ? Selection.extendToParagraphStart(t) : Selection.moveToParagraphStart(t, w.getLayout()); }
    @Override public boolean nextParagraph(TextView w, Spannable t) { return selecting(t) ? Selection.extendToParagraphEnd(t) : Selection.moveToParagraphEnd(t, w.getLayout()); }
    @Override protected boolean pageUp(TextView w, Spannable t) { return page(w, t, -1); }
    @Override protected boolean pageDown(TextView w, Spannable t) { return page(w, t, 1); }
    /** Line by line until the cursor's has gone as far as the view shows of the text. */
    private boolean page(TextView w, Spannable t, int by) {
        Layout l = w.getLayout();
        Rect shown = new Rect();
        int target = lineTop(t, l) + by * (w.getGlobalVisibleRect(shown) ? shown.height() : 0);
        boolean moved = false;
        while (true) {
            int was = Selection.getSelectionEnd(t);
            if (by < 0) up(w, t); else down(w, t);
            if (Selection.getSelectionEnd(t) == was) return moved;
            moved = true;
            if (by < 0 ? lineTop(t, l) <= target : lineTop(t, l) >= target) return true;
        }
    }
    private static int lineTop(Spannable t, Layout l) { return l.getLineTop(l.getLineForOffset(Selection.getSelectionEnd(t))); }

    /* Where a drag that selects (with Shift held) began. */
    private static final Object LAST_TAP_DOWN = new android.text.NoCopySpan.Concrete();
    private static void between(TextView w, Spannable t, MotionEvent e) {
        int from = t.getSpanStart(LAST_TAP_DOWN), to = w.getOffsetForPosition(e.getX(), e.getY());
        Selection.setSelection(t, Math.min(from, to), Math.max(from, to));
    }
    @Override public boolean onTouchEvent(TextView w, Spannable t, MotionEvent e) {
        int action = e.getAction(), scrollX = -1, scrollY = -1;
        if (action == MotionEvent.ACTION_UP) { scrollX = Touch.getInitialScrollX(w, t); scrollY = Touch.getInitialScrollY(w, t); }
        boolean selected = selecting(t), handled = Touch.onTouchEvent(w, t, e);
        if (w.didTouchFocusSelect()) return handled;
        if (action == MotionEvent.ACTION_DOWN) {
            if (!selecting(t) || !w.isFocused() && !w.requestFocus()) return handled;
            int at = w.getOffsetForPosition(e.getX(), e.getY());
            t.setSpan(LAST_TAP_DOWN, at, at, Spanned.SPAN_POINT_POINT);
            w.getParent().requestDisallowInterceptTouchEvent(true);
        } else if (w.isFocused()) {
            if (action == MotionEvent.ACTION_MOVE) {
                if (!selecting(t) || !handled || t.getSpanStart(LAST_TAP_DOWN) < 0) return handled;
                w.cancelLongPress();
                between(w, t, e);
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                /* A finger that scrolled the text puts no cursor: where that is out of sight now, it goes to the nearest place in it. */
                if (scrollY >= 0 && scrollY != w.getScrollY() || scrollX >= 0 && scrollX != w.getScrollX()) { w.moveCursorToVisibleOffset(); return true; }
                if (selected && t.getSpanStart(LAST_TAP_DOWN) >= 0) { between(w, t, e); t.removeSpan(LAST_TAP_DOWN); }
                MetaKeyKeyListener.adjustMetaAfterKeypress(t);
                MetaKeyKeyListener.resetLockedMeta(t);
                return true;
            }
        }
        return handled;
    }
}

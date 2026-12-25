package android.text.method;
import android.text.Editable;
import android.text.Selection;
import android.view.KeyEvent;
import android.view.View;
/**
 * Typing into an Editable from key events: printable keys insert, delete removes before the cursor. Enter types a line end where the listener takes
 * one, as Android's do: a view keeps the Enters of one line to itself (TextView.doKeyDown). It typed none, and the text view did it for some fields.
 */
public abstract class BaseKeyListener extends MetaKeyKeyListener implements KeyListener {
    public boolean backspace(View v, Editable c, int code, KeyEvent e) { return delete(v, c, e, false); }
    public boolean forwardDelete(View v, Editable c, int code, KeyEvent e) { return delete(v, c, e, true); }
    /** What is selected; with Ctrl a word, with Alt the line; else the character before the cursor, an emoji whole (megler.Backspace), or the one after it. */
    private static boolean delete(View v, Editable c, KeyEvent e, boolean forward) {
        if (!KeyEvent.metaStateHasNoModifiers(e.getMetaState() & ~(KeyEvent.META_SHIFT_MASK | KeyEvent.META_ALT_MASK | KeyEvent.META_CTRL_MASK))) return false;
        final int a = Selection.getSelectionStart(c), b = Selection.getSelectionEnd(c);
        if (a < 0) return false;
        if (a != b) { c.delete(Math.min(a, b), Math.max(a, b)); return true; }
        final boolean shift = getMetaState(c, META_SHIFT_ON, e) == 1, alt = getMetaState(c, META_ALT_ON, e) == 1;
        if (e.isCtrlPressed()) return !shift && !alt && word(v, c, a, forward);
        final android.text.Layout l = alt && v instanceof android.widget.TextView ? ((android.widget.TextView) v).getLayout() : null;
        if (l != null) {
            final int line = l.getLineForOffset(a), start = l.getLineStart(line), end = l.getLineEnd(line);
            if (end != start) { c.delete(start, end); return true; }
        }
        final int to = forward ? megler.Backspace.to(c, a) : megler.Backspace.from(c, a);
        if (to == a) return false;
        c.delete(Math.min(a, to), Math.max(a, to));
        return true;
    }
    private static boolean word(View v, Editable c, int at, boolean forward) {
        if (at == (forward ? c.length() : 0)) return false;
        final WordIterator words = v instanceof android.widget.TextView ? ((android.widget.TextView) v).getWordIterator() : new WordIterator();
        words.setCharSequence(c, forward ? at : 0, forward ? c.length() : at);
        int to = forward ? words.following(at) : words.preceding(at);
        if (to == java.text.BreakIterator.DONE) to = forward ? c.length() : 0;
        c.delete(Math.min(at, to), Math.max(at, to));
        return true;
    }
    @Override public boolean onKeyDown(View v, Editable c, int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_DEL && backspace(v, c, code, e) || code == KeyEvent.KEYCODE_FORWARD_DEL && forwardDelete(v, c, code, e)) {
            adjustMetaAfterKeypress(c);
            return true;
        }
        int ch = e.getUnicodeChar(getMetaState(c, e));
        if (ch != 0 && acceptChar((char) ch)) {
            int a = Selection.getSelectionStart(c), b = Selection.getSelectionEnd(c);
            if (a < 0) { a = b = c.length(); }
            // As Android's QwertyKeyListener and NumberKeyListener: a selection typed over is first made a cursor at its end,
            // which ends up after the character typed; the selection's start, at the start of what is replaced, would stay.
            if (a != b) Selection.setSelection(c, Math.max(a, b));
            c.replace(Math.min(a, b), Math.max(a, b), String.valueOf((char) ch));
            adjustMetaAfterKeypress(c);
            return true;
        }
        return super.onKeyDown(v, c, code, e);
    }
    protected boolean acceptChar(char c) { return true; }
    public boolean onKeyOther(View v, Editable c, KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_MULTIPLE || e.getKeyCode() != KeyEvent.KEYCODE_UNKNOWN) return false;
        int a = Selection.getSelectionStart(c), b = Selection.getSelectionEnd(c);
        if (a < 0) a = b = c.length();
        String t = e.getCharacters();
        if (t == null) return false;
        c.replace(Math.min(a, b), Math.max(a, b), t);
        return true;
    }
}

package android.text;

/**
 * The cursor and selection of an Editable, kept as two spans on it; and how the arrow keys move them, as Android's: by what a reader sees as a
 * character, by lines -- to the place in the next line under the one the first of such steps began at, which a third span remembers (MEMORY) --
 * to a line's ends, by words and by paragraphs. (Up and down did nothing, a line's ends were the text's, and left and right went by chars,
 * into the middle of an emoji.)
 */
public class Selection {
    private static final class START implements NoCopySpan {}
    private static final class END implements NoCopySpan {}
    private static final class MEMORY implements NoCopySpan {}
    public static final Object SELECTION_START = new START(), SELECTION_END = new END();
    /* Where the cursor was when it first went up or down: a short line between two long ones does not keep it at its end. */
    private static final Object SELECTION_MEMORY = new MEMORY();
    private Selection() {}
    public static final int getSelectionStart(CharSequence t) { return t instanceof Spanned ? ((Spanned) t).getSpanStart(SELECTION_START) : -1; }
    public static final int getSelectionEnd(CharSequence t) { return t instanceof Spanned ? ((Spanned) t).getSpanStart(SELECTION_END) : -1; }
    /*
     * As Android's: a selection already where it is asked to be is left alone, and the start is moved as an intermediate
     * change (SPAN_INTERMEDIATE), so that a TextView tells onSelectionChanged once, when both ends are in place. Both spans
     * were set every time, and TextView told each: WhatsApp's MentionableEntry calls setSelection from its own
     * onSelectionChanged, with the very ends it was told when the cursor is in no mention, and that called it again, until a
     * StackOverflowError 12315 frames deep ended WhatsApp.
     */
    public static void setSelection(Spannable t, int start, int stop) { setSelection(t, start, stop, -1); }
    private static void setSelection(Spannable t, int start, int stop, int memory) {
        int len = t.length();
        start = Math.max(0, Math.min(start, len)); stop = Math.max(0, Math.min(stop, len));
        if (getSelectionStart(t) == start && getSelectionEnd(t) == stop) return;
        t.setSpan(SELECTION_START, start, start, Spanned.SPAN_POINT_POINT | Spanned.SPAN_INTERMEDIATE);
        t.setSpan(SELECTION_END, stop, stop, Spanned.SPAN_POINT_POINT);
        remember(t, memory);
    }
    public static final void setSelection(Spannable t, int index) { setSelection(t, index, index); }
    public static final void selectAll(Spannable t) { setSelection(t, 0, t.length()); }
    public static final void extendSelection(Spannable t, int index) { extendSelection(t, index, -1); }
    private static void extendSelection(Spannable t, int index, int memory) {
        if (t.getSpanStart(SELECTION_END) != index) t.setSpan(SELECTION_END, index, index, Spanned.SPAN_POINT_POINT);
        remember(t, memory);
    }
    public static final void removeSelection(Spannable t) { t.removeSpan(SELECTION_START); t.removeSpan(SELECTION_END); remember(t, -1); }

    /** The place the steps up and down keep to from now on; -1: none, as after any other movement or an edit. */
    private static void remember(Spannable t, int at) {
        int was = t.getSpanStart(SELECTION_MEMORY);
        if (at < 0) {
            if (was < 0) return;
            t.removeSpan(SELECTION_MEMORY);
            for (MemoryTextWatcher w : t.getSpans(0, t.length(), MemoryTextWatcher.class)) t.removeSpan(w);
        } else if (at != was) {
            t.setSpan(SELECTION_MEMORY, at, at, Spanned.SPAN_POINT_POINT);
            if (was < 0) t.setSpan(new MemoryTextWatcher(), 0, t.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        }
    }
    /** An edit forgets it. */
    public static final class MemoryTextWatcher implements TextWatcher {
        public MemoryTextWatcher() {}
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable s) { s.removeSpan(SELECTION_MEMORY); s.removeSpan(this); }
    }

    /** One line up or down (by): to what stands under the remembered place there, or to the line's start where it is written the other way. */
    private static void toLine(Spannable t, Layout l, int line, int end, int by, boolean extend) {
        int to = line + by, memory = -1, index;
        if (l.getParagraphDirection(line) == l.getParagraphDirection(to)) {
            memory = t.getSpanStart(SELECTION_MEMORY);
            if (memory < 0) memory = end;
            index = l.getOffsetForHorizontal(to, l.getPrimaryHorizontal(memory));
        } else index = l.getLineStart(to);
        if (extend) extendSelection(t, index, memory); else setSelection(t, index, index, memory);
    }
    /** Which end of a selection a key to the left (-1) or to the right (1) makes a cursor of. */
    private static int farther(Layout l, int way, int a, int b) {
        int line = l.getLineForOffset(a);
        if (line != l.getLineForOffset(b)) return l.getParagraphDirection(line) == way ? Math.max(a, b) : Math.min(a, b);
        float x = l.getPrimaryHorizontal(a), y = l.getPrimaryHorizontal(b);
        return way < 0 ? x < y ? a : b : x > y ? a : b;
    }
    /** The end of the cursor's line to the left (-1) or to the right (1); the right one of any line but the last is before its last char. */
    private static int edge(Spannable t, Layout l, int way) {
        int line = l.getLineForOffset(getSelectionEnd(t));
        if (way * l.getParagraphDirection(line) < 0) return l.getLineStart(line);
        int end = l.getLineEnd(line);
        return line == l.getLineCount() - 1 ? end : end - 1;
    }
    private static int paragraphEnd(Spannable t, int from) { int i = TextUtils.indexOf(t, '\n', from + 1); return i < 0 ? t.length() : i; }
    private static int paragraphStart(Spannable t, int from) { int i = TextUtils.lastIndexOf(t, '\n', from - 1); return i < 0 ? 0 : i; }
    /** What the keys do with a selection: it becomes a cursor at that end; whether anything changed. */
    private static boolean to(Spannable t, int index, int was) { if (index != was) setSelection(t, index); return index != was; }

    public static boolean moveUp(Spannable t, Layout l) {
        int start = getSelectionStart(t), end = getSelectionEnd(t);
        if (start != end) { boolean all = Math.abs(start - end) == t.length(); setSelection(t, Math.min(start, end)); return !all; }
        int line = l.getLineForOffset(end);
        if (line > 0) { toLine(t, l, line, end, -1, false); return true; }
        return to(t, 0, end);
    }
    public static boolean moveDown(Spannable t, Layout l) {
        int start = getSelectionStart(t), end = getSelectionEnd(t);
        if (start != end) { boolean all = Math.abs(start - end) == t.length(); setSelection(t, Math.max(start, end)); return !all; }
        int line = l.getLineForOffset(end);
        if (line < l.getLineCount() - 1) { toLine(t, l, line, end, 1, false); return true; }
        return to(t, t.length(), end);
    }
    public static boolean moveLeft(Spannable t, Layout l) {
        int start = getSelectionStart(t), end = getSelectionEnd(t);
        if (start != end) { setSelection(t, farther(l, -1, start, end)); return true; }
        return to(t, l.getOffsetToLeftOf(end), end);
    }
    public static boolean moveRight(Spannable t, Layout l) {
        int start = getSelectionStart(t), end = getSelectionEnd(t);
        if (start != end) { setSelection(t, farther(l, 1, start, end)); return true; }
        return to(t, l.getOffsetToRightOf(end), end);
    }
    public static boolean moveToParagraphStart(Spannable t, Layout l) {
        int start = getSelectionStart(t), end = getSelectionEnd(t);
        if (start != end) { setSelection(t, farther(l, -1, start, end)); return true; }
        return to(t, paragraphStart(t, start), end);
    }
    public static boolean moveToParagraphEnd(Spannable t, Layout l) {
        int start = getSelectionStart(t), end = getSelectionEnd(t);
        if (start != end) { setSelection(t, farther(l, 1, start, end)); return true; }
        return to(t, paragraphEnd(t, end), end);
    }
    public static boolean extendUp(Spannable t, Layout l) {
        int end = getSelectionEnd(t), line = l.getLineForOffset(end);
        if (line > 0) toLine(t, l, line, end, -1, true); else if (end != 0) extendSelection(t, 0);
        return true;
    }
    public static boolean extendDown(Spannable t, Layout l) {
        int end = getSelectionEnd(t), line = l.getLineForOffset(end);
        if (line < l.getLineCount() - 1) toLine(t, l, line, end, 1, true); else if (end != t.length()) extendSelection(t, t.length());
        return true;
    }
    public static boolean extendLeft(Spannable t, Layout l) { int end = getSelectionEnd(t), to = l.getOffsetToLeftOf(end); if (to != end) extendSelection(t, to); return true; }
    public static boolean extendRight(Spannable t, Layout l) { int end = getSelectionEnd(t), to = l.getOffsetToRightOf(end); if (to != end) extendSelection(t, to); return true; }
    public static boolean extendToParagraphStart(Spannable t) { int end = getSelectionEnd(t), to = paragraphStart(t, end); if (to != end) extendSelection(t, to); return to != end; }
    public static boolean extendToParagraphEnd(Spannable t) { int end = getSelectionEnd(t), to = paragraphEnd(t, end); if (to != end) extendSelection(t, to); return to != end; }
    public static boolean moveToLeftEdge(Spannable t, Layout l) { setSelection(t, edge(t, l, -1)); return true; }
    public static boolean moveToRightEdge(Spannable t, Layout l) { setSelection(t, edge(t, l, 1)); return true; }
    public static boolean extendToLeftEdge(Spannable t, Layout l) { extendSelection(t, edge(t, l, -1)); return true; }
    public static boolean extendToRightEdge(Spannable t, Layout l) { extendSelection(t, edge(t, l, 1)); return true; }

    /** Where the words of a text begin and end (method.WordIterator). */
    public interface PositionIterator {
        int DONE = -1;
        int preceding(int position);
        int following(int position);
    }
    public static boolean moveToPreceding(Spannable t, PositionIterator i, boolean extend) { return toPosition(t, i.preceding(getSelectionEnd(t)), extend); }
    public static boolean moveToFollowing(Spannable t, PositionIterator i, boolean extend) { return toPosition(t, i.following(getSelectionEnd(t)), extend); }
    private static boolean toPosition(Spannable t, int at, boolean extend) {
        if (at != PositionIterator.DONE) { if (extend) extendSelection(t, at); else setSelection(t, at); }
        return true;
    }
}

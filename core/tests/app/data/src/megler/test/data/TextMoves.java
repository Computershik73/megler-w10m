package megler.test.data;

import android.content.Context;
import android.text.InputType;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.method.MetaKeyKeyListener;
import android.text.method.ScrollingMovementMethod;
import android.text.style.ClickableSpan;
import android.util.TypedValue;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * A text's keys, its focus and a finger on it, as Android's TextView has them: the cursor by characters, words, lines and to the ends, what Shift
 * selects, what is typed and what is not, whom Enter asks and where it goes, what of a selection the focus and a finger's lift leave, links gone
 * through by the arrow keys, and a text longer than its view drawn along.
 */
final class TextMoves {
    private static final int SHIFT = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON, CTRL = KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON,
            ALT = KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
    private static final int LEFT = KeyEvent.KEYCODE_DPAD_LEFT, RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT, UP = KeyEvent.KEYCODE_DPAD_UP, DOWN = KeyEvent.KEYCODE_DPAD_DOWN,
            HOME = KeyEvent.KEYCODE_MOVE_HOME, END = KeyEvent.KEYCODE_MOVE_END, ENTER = KeyEvent.KEYCODE_ENTER;
    private static final int LINE = InputType.TYPE_CLASS_TEXT, LINES = LINE | InputType.TYPE_TEXT_FLAG_MULTI_LINE;

    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        try {
            cursor(bad, context);
            selects(bad, context);
            types(bad, context);
            enter(bad, context);
            focus(bad, context);
            finger(bad, context);
            links(bad, context);
            scrolls(bad, context);
            states(bad, context);
        } catch (Exception | LinkageError e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        context.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(null, 0);
        return bad.toString();
    }

    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    /* Letters of 20 pixels, nothing round them, laid out. */
    private static <T extends TextView> T laid(T v, int width, int height) {
        v.setBackground(null);
        v.setPadding(0, 0, 0, 0);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, width, height);
        return v;
    }
    private static EditText field(Context c, String text, int type) {
        EditText f = new EditText(c);
        f.setInputType(type);
        f.setSingleLine((type & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        f.setText(text);
        return laid(f, 300, 120);
    }
    private static KeyEvent event(int action, int code, int meta, int repeat, int source) { return new KeyEvent(1, 2, action, code, repeat, meta, 0, 0, 0, source); }
    private static boolean down(View v, int code, int meta) { return v.dispatchKeyEvent(event(KeyEvent.ACTION_DOWN, code, meta, 0, InputDevice.SOURCE_KEYBOARD)); }
    private static boolean up(View v, int code, int meta) { return v.dispatchKeyEvent(event(KeyEvent.ACTION_UP, code, meta, 0, InputDevice.SOURCE_KEYBOARD)); }
    /* A key pressed and let go: whether its press was the view's. */
    private static boolean key(View v, int code, int meta) { boolean took = down(v, code, meta); up(v, code, meta); return took; }
    private static String place(CharSequence t) { int a = Selection.getSelectionStart(t), b = Selection.getSelectionEnd(t); return a == b ? "" + a : a + ".." + b; }
    /* Where the cursor is after each of the keys. */
    private static String after(TextView v, int meta, int... codes) {
        StringBuilder s = new StringBuilder();
        for (int code : codes) s.append(key(v, code, meta) ? "" : "(not taken) ").append(place(v.getText())).append(' ');
        return s.toString().trim();
    }

    private static void cursor(StringBuilder bad, Context c) {
        // Lines of 0..17, 18..20 and 21..38: the short one keeps no step up or down from the place it began at.
        EditText f = field(c, "a long first line\nab\nanother long line", LINES);
        f.setSelection(10);
        is(bad, "down, the last line's end, up", "20 31 38 20 17 0 0", after(f, 0, DOWN, DOWN, DOWN, UP, UP, UP, UP));
        f.setSelection(19);
        is(bad, "a line's ends", "18 20", after(f, 0, HOME, END));
        is(bad, "the text's ends", "0 38", after(f, CTRL, HOME, END));
        is(bad, "the text's ends with Alt", "0 38", after(f, ALT, UP, DOWN));
        f.setSelection(5);
        is(bad, "a line's ends with Alt", "0 17", after(f, ALT, LEFT, RIGHT));
        f.setSelection(25);
        is(bad, "paragraphs", "20 38", after(f, CTRL, UP, DOWN));
        f = field(c, "a\uD83D\uDE00b", LINES);
        f.setSelection(0);
        is(bad, "over an emoji", "1 3 4 4 3 1 0 0", after(f, 0, RIGHT, RIGHT, RIGHT, RIGHT, LEFT, LEFT, LEFT, LEFT));
        f = field(c, "one two, three", LINE);
        f.setSelection(0);
        is(bad, "words", "3 7 14 14 9 4 0", after(f, CTRL, RIGHT, RIGHT, RIGHT, RIGHT, LEFT, LEFT, LEFT));
        // At the text's end a keyboard's arrow stays with the field; a game controller's goes on to the next view, but not while it is held.
        f.setSelection(13);
        KeyEvent pad = event(KeyEvent.ACTION_DOWN, RIGHT, 0, 0, InputDevice.SOURCE_GAMEPAD), held = event(KeyEvent.ACTION_DOWN, RIGHT, 0, 1, InputDevice.SOURCE_GAMEPAD);
        String took = f.onKeyDown(RIGHT, pad) + " " + f.onKeyDown(RIGHT, held) + " ";
        f.onKeyUp(RIGHT, event(KeyEvent.ACTION_UP, RIGHT, 0, 0, InputDevice.SOURCE_GAMEPAD));
        is(bad, "a controller's arrow to the end, held and once more", "true true false", took + f.onKeyDown(RIGHT, pad));
    }

    private static void selects(StringBuilder bad, Context c) {
        EditText f = field(c, "a long first line\nab", LINES);
        f.setSelection(2);
        down(f, KeyEvent.KEYCODE_SHIFT_LEFT, SHIFT);
        is(bad, "Shift and the arrows", "2..3 2..4 2..3 2..17", after(f, SHIFT, RIGHT, RIGHT, LEFT, END));
        is(bad, "Shift, Ctrl and an arrow", "2..13 2..7", after(f, SHIFT | CTRL, LEFT, LEFT));
        up(f, KeyEvent.KEYCODE_SHIFT_LEFT, 0);
        is(bad, "an arrow after it", "2 1", after(f, 0, LEFT, LEFT));
        f.setSelection(2, 6);
        is(bad, "the other arrow", "6 7", after(f, 0, RIGHT, RIGHT));
        f.requestFocus();           /* (without the focus the whole text is cut) */
        f.setSelection(0, 6);
        is(bad, "Shift+Delete, Shift+Insert twice", "true true true", key(f, KeyEvent.KEYCODE_FORWARD_DEL, SHIFT) + " " + key(f, KeyEvent.KEYCODE_INSERT, SHIFT) + " "
                + key(f, KeyEvent.KEYCODE_INSERT, SHIFT));
        is(bad, "cut and pasted twice", "a longa long first line\nab 12", f.getText() + " " + place(f.getText()));
        f.setSelection(8, 12);
        key(f, KeyEvent.KEYCODE_INSERT, CTRL);
        f.setSelection(0);
        key(f, KeyEvent.KEYCODE_PASTE, 0);
        is(bad, "Ctrl+Insert and Paste", "longa longa long first line\nab", f.getText());
    }

    private static void types(StringBuilder bad, Context c) {
        EditText f = field(c, "", LINES);
        String took = key(f, KeyEvent.KEYCODE_A, 0) + " " + key(f, KeyEvent.KEYCODE_A, SHIFT) + " " + key(f, KeyEvent.KEYCODE_B, CTRL) + " " + key(f, KeyEvent.KEYCODE_B, ALT) + " "
                + key(f, KeyEvent.KEYCODE_TAB, 0) + " " + key(f, KeyEvent.KEYCODE_TAB, SHIFT) + " " + key(f, KeyEvent.KEYCODE_ENTER, 0) + " "
                + f.dispatchKeyEvent(new KeyEvent(1, "\u0436\u044B", 0, 0));
        is(bad, "a, A, Ctrl+B, Alt+B, Tab, Shift+Tab, Enter, two letters at once", "true true false false false false true true", took);
        is(bad, "typed", "aA\n\u0436\u044B", f.getText());
        f.setSelection(1, 4);
        key(f, KeyEvent.KEYCODE_DEL, 0);
        is(bad, "a selection deleted", "a\u044B 1", f.getText() + " " + place(f.getText()));
        f.setEnabled(false);
        is(bad, "a key to a disabled field", "false a\u044B", key(f, KeyEvent.KEYCODE_A, 0) + " " + f.getText());
    }

    private static void enter(StringBuilder bad, Context c) throws ReflectiveOperationException {
        LinearLayout form = new LinearLayout(c);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText first = field(c, "one", LINE), second = field(c, "two", LINE);
        form.addView(first, 300, 40);
        form.addView(second, 300, 40);
        form.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY));
        form.layout(0, 0, 300, 80);
        Focus.root(form);
        List<String> told = new ArrayList<>();
        boolean[] takes = new boolean[1];
        TextView.OnEditorActionListener asked = (v, action, e) -> { told.add(action + (e == null ? "" : e.getAction() == KeyEvent.ACTION_DOWN ? " down" : " up")); return takes[0]; };
        first.requestFocus();
        boolean took = down(first, ENTER, 0);
        is(bad, "Enter in a line, pressed", "true first", took + (first.isFocused() ? " first" : " not first"));
        took = up(first, ENTER, 0);
        is(bad, "Enter in a line, let go", "true second one", took + (second.isFocused() ? " second " : " not second ") + first.getText());
        first.requestFocus();
        first.setImeOptions(EditorInfo.IME_ACTION_SEND);
        first.setOnEditorActionListener(asked);
        key(first, ENTER, 0);
        is(bad, "its listener asked", "[4 down] second", told + (second.isFocused() ? " second" : " not second"));
        told.clear();
        takes[0] = true;
        first.requestFocus();
        key(first, KeyEvent.KEYCODE_NUMPAD_ENTER, 0);
        is(bad, "a listener that takes it", "[4 down, 4 up] first", told + (first.isFocused() ? " first" : " not first"));
        told.clear();
        EditText lines = field(c, "a", LINES);
        lines.setImeOptions(EditorInfo.IME_ACTION_SEND);
        lines.setOnEditorActionListener(asked);
        lines.setSelection(1);
        key(lines, ENTER, 0);
        takes[0] = false;
        key(lines, ENTER, 0);
        is(bad, "in several lines", "[0 down, 0 up, 0 down] a\n", told + " " + lines.getText());
        int[] clicks = new int[1];
        second.setOnClickListener(v -> clicks[0]++);
        second.requestFocus();
        key(second, ENTER, 0);
        is(bad, "a field with a click listener", "1 two", clicks[0] + " " + second.getText());
    }

    /* (Each finger long after the one before: two taps within a moment take a word.) */
    private static long sNow;
    private static MotionEvent touch(int action, float x, float y) {
        if (action == MotionEvent.ACTION_DOWN) sNow += 5000;
        return MotionEvent.obtain(sNow, sNow + (action == MotionEvent.ACTION_DOWN ? 0 : 10), action, x, y, 0);
    }
    private static void tap(View v, float x, float y) { v.dispatchTouchEvent(touch(MotionEvent.ACTION_DOWN, x, y)); v.dispatchTouchEvent(touch(MotionEvent.ACTION_UP, x, y)); }

    private static void focus(StringBuilder bad, Context c) {
        EditText f = field(c, "hello world", LINE);
        f.setSelectAllOnFocus(true);
        f.setOnFocusChangeListener((v, focused) -> { if (focused) ((EditText) v).setSelection(1, 3); });
        f.requestFocus();
        is(bad, "what the focus listener selects", "1..3", place(f.getText()));
        // (Not laid out yet: as an activity's onCreate has it.)
        f = new EditText(c);
        f.setText("hello world");
        f.setSelection(2);
        f.requestFocus();
        is(bad, "a cursor put before the focus", "2", place(f.getText()));
        f = field(c, "hello world", LINE);
        f.setSelectAllOnFocus(true);
        tap(f, 49, 10);
        is(bad, "a tap that brings the focus to a field that selects all", "0..11 true", place(f.getText()) + " " + f.isFocused());
        tap(f, 49, 10);
        is(bad, "a second tap", "4", place(f.getText()));
    }

    private static void finger(StringBuilder bad, Context c) {
        EditText f = field(c, "hello world", LINE);
        tap(f, 37, 10);
        is(bad, "a tap", "3 true", place(f.getText()) + " " + f.isFocused());
        f.setSelection(0);
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_DOWN, 49, 10));
        f.cancelLongPress();
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_UP, 49, 10));
        is(bad, "a lift after cancelLongPress", "0", place(f.getText()));
        f.setOnLongClickListener(v -> true);
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_DOWN, 49, 10));
        f.performLongClick();
        f.dispatchTouchEvent(touch(MotionEvent.ACTION_UP, 49, 10));
        is(bad, "a lift after a long press the app took", "0", place(f.getText()));
        is(bad, "places beyond the view", "0 11", f.getOffsetForPosition(-40, -40) + " " + f.getOffsetForPosition(4000, 4000));
    }

    private static void links(StringBuilder bad, Context c) {
        List<String> clicked = new ArrayList<>();
        SpannableString s = new SpannableString("see one and two");
        for (int at : new int[] { 4, 12 }) s.setSpan(new ClickableSpan() {
            @Override public void onClick(View v) { clicked.add(s.subSequence(at, at + 3).toString()); }
        }, at, at + 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView t = new TextView(c);
        t.setText(s);
        t.setMovementMethod(LinkMovementMethod.getInstance());
        laid(t, 300, 40);
        is(bad, "links by the arrows", "4..7 12..15 7..4", after(t, 0, DOWN, DOWN, UP));
        key(t, KeyEvent.KEYCODE_DPAD_CENTER, 0);
        t.dispatchTouchEvent(touch(MotionEvent.ACTION_DOWN, 13 * 12 + 1, 10));
        is(bad, "a link under a finger", "12..15", place(t.getText()));
        t.dispatchTouchEvent(touch(MotionEvent.ACTION_UP, 13 * 12 + 1, 10));
        is(bad, "clicked by the middle key and by a finger", "[one, two]", clicked);
        t.setMovementMethod(null);
        is(bad, "without a movement method", "false false", t.isFocusable() + " " + t.isClickable());
    }

    private static void scrolls(StringBuilder bad, Context c) {
        TextView t = new TextView(c);
        t.setText("0\n1\n2\n3\n4\n5\n6\n7\n8\n9");
        t.setMovementMethod(new ScrollingMovementMethod());
        laid(t, 300, 60);
        int line = t.getLayout().getLineTop(1), room = 60, all = t.getLayout().getHeight();
        StringBuilder at = new StringBuilder();
        for (int code : new int[] { DOWN, UP, END, UP, HOME }) at.append(key(t, code, 0) ? "" : "(not taken) ").append(t.getScrollY()).append(' ');
        // (By lines: the one below comes to stand on the view's bottom, the one above at its top.)
        int below = (room / line + 1) * line - room, last = all - room;
        is(bad, "scrolled by the keys, lines of " + line, below + " 0 " + last + " " + (last - 1) / line * line + " 0", at.toString().trim());
        key(t, KeyEvent.KEYCODE_PAGE_DOWN, 0);
        int page = t.getScrollY();
        is(bad, "a page", "true true", (page > room / 2) + " " + (page <= 2 * room));
        key(t, HOME, 0);
        t.dispatchTouchEvent(touch(MotionEvent.ACTION_DOWN, 10, 55));
        t.dispatchTouchEvent(touch(MotionEvent.ACTION_MOVE, 10, 25));
        int drawn = t.getScrollY();
        t.dispatchTouchEvent(touch(MotionEvent.ACTION_MOVE, 10, -1000));
        t.dispatchTouchEvent(touch(MotionEvent.ACTION_UP, 10, -1000));
        is(bad, "drawn along by a finger, and to the end", "30 " + last, drawn + " " + t.getScrollY());
    }

    /* Shift held, as the text and an input method's long remember it. */
    private static void states(StringBuilder bad, Context c) {
        EditText f = field(c, "abc", LINE);
        int[] shift = new int[4];
        shift[0] = MetaKeyKeyListener.getMetaState(f.getText(), MetaKeyKeyListener.META_SHIFT_ON);
        down(f, KeyEvent.KEYCODE_SHIFT_LEFT, SHIFT);
        shift[1] = MetaKeyKeyListener.getMetaState(f.getText(), MetaKeyKeyListener.META_SHIFT_ON);
        boolean cleared = f.onCreateInputConnection(new EditorInfo()).clearMetaKeyStates(KeyEvent.META_SHIFT_ON);
        shift[2] = MetaKeyKeyListener.getMetaState(f.getText(), MetaKeyKeyListener.META_SHIFT_ON);
        down(f, KeyEvent.KEYCODE_SHIFT_LEFT, SHIFT);
        up(f, KeyEvent.KEYCODE_SHIFT_LEFT, 0);
        shift[3] = MetaKeyKeyListener.getMetaState(f.getText(), MetaKeyKeyListener.META_SHIFT_ON);
        is(bad, "Shift held, cleared by an input method, let go", "[0, 1, 0, 0] true", java.util.Arrays.toString(shift) + " " + cleared);
        KeyEvent e = event(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, SHIFT, 0, InputDevice.SOURCE_KEYBOARD);
        long held = MetaKeyKeyListener.handleKeyDown(0L, KeyEvent.KEYCODE_SHIFT_LEFT, e), used = MetaKeyKeyListener.adjustMetaAfterKeypress(held),
                free = MetaKeyKeyListener.handleKeyUp(used, KeyEvent.KEYCODE_SHIFT_LEFT, e);
        is(bad, "the same in a long", "1 1 0", MetaKeyKeyListener.getMetaState(held, KeyEvent.META_SHIFT_ON) + " " + MetaKeyKeyListener.getMetaState(used, KeyEvent.META_SHIFT_ON) + " " + free);
    }
}

package megler.test.data;

import android.content.Context;
import android.graphics.Paint;
import android.os.LocaleList;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.view.ActionMode;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a text view makes of what it is told, by what Android 14 makes of it: how far its lines are from each other and from its edges, what a text
 * goes through as it is set and as it is typed. And the words that a press, two taps and a mouse take of it.
 */
final class Words {
    private Words() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static <T extends View> T laid(T v, int w, int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        return v;
    }

    // ---- what it is told
    private static final class Mine extends SpannableStringBuilder { Mine(CharSequence s) { super(s); } }
    private static final class Shown extends SpannableString { Shown(CharSequence s) { super(s); } }
    private static final class Heard implements TextWatcher {
        String said = "";
        Editable text;
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable s) {
            text = s;
            said += s + " ";
            if (s.toString().endsWith("!")) s.delete(s.length() - 1, s.length());
        }
    }
    static String told(Context c) {
        final StringBuilder bad = new StringBuilder();
        final ViewGroup g = (ViewGroup) LayoutInflater.from(c).inflate(R.layout.settings, null);
        final TextView own = (TextView) g.getChildAt(0);
        final Paint.FontMetricsInt f = own.getPaint().getFontMetricsInt();
        is(bad, "a layout's text, no longer than it may be", "abc", own.getText());
        is(bad, "its lines' height", 50, own.getLineHeight());
        is(bad, "over the first line and under the last", (60 + f.top) + " " + (40 - f.bottom), own.getPaddingTop() + " " + own.getPaddingBottom());
        is(bad, "asked", "60 40", own.getFirstBaselineToTopHeight() + " " + own.getLastBaselineToBottomHeight());
        final TextView v = new TextView(c);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 20);
        v.setPadding(1, 2, 3, 4);
        v.setFirstBaselineToTopHeight(1);
        is(bad, "less than the letters need", "1 2 3 4", v.getPaddingLeft() + " " + v.getPaddingTop() + " " + v.getPaddingRight() + " " + v.getPaddingBottom());
        v.setIncludeFontPadding(false);
        v.setFirstBaselineToTopHeight(70);
        v.setLastBaselineToBottomHeight(30);
        is(bad, "by the letters alone", "1 " + (70 + f.ascent) + " 3 " + (30 - f.descent), v.getPaddingLeft() + " " + v.getPaddingTop() + " " + v.getPaddingRight() + " " + v.getPaddingBottom());
        v.setLineHeight(50);
        is(bad, "a line's height is spacing", (float) (50 - v.getPaint().getFontMetricsInt(null)) + " 1.0", v.getLineSpacingExtra() + " " + v.getLineSpacingMultiplier());

        // Who makes the text, and what it goes through.
        v.setSpannableFactory(new Spannable.Factory() { @Override public Spannable newSpannable(CharSequence s) { return new Shown(s); } });
        v.setText("shown", TextView.BufferType.SPANNABLE);
        is(bad, "an app's own kind of text", "Shown", v.getText().getClass().getSimpleName());
        final EditText e = new EditText(c);
        e.setEditableFactory(new Editable.Factory() { @Override public Editable newEditable(CharSequence s) { return new Mine(s); } });
        e.setText("mine");
        is(bad, "and of one that is edited", "Mine mine", e.getText().getClass().getSimpleName() + " " + e.getText());
        final Heard h = new Heard();
        final TextView listened = new TextView(c);
        listened.addTextChangedListener(h);
        listened.setText("told!");
        is(bad, "who listens may change it", "told! told  true told", h.said + " " + (h.text == listened.getText()) + " " + listened.getText());
        final SpannableString run = new SpannableString("runs");
        run.setSpan(TextUtils.TruncateAt.MARQUEE, 0, 0, 0);
        v.setText(run);
        is(bad, "a text that says it runs", "MARQUEE true", v.getEllipsize() + " " + v.isHorizontalFadingEdgeEnabled());
        final int[] kinds = { InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME, InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE, InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME,
            InputType.TYPE_CLASS_TEXT };
        final String[] want = { "12", "1+2/. ", "12:/ am", "12/.", "12:am", "1+2:/. amz" };
        for (int i = 0; i < kinds.length; i++) {
            final EditText field = new EditText(c);
            field.setInputType(kinds[i]);
            field.setText("");
            field.getText().append("1+2:/. amz");
            is(bad, "what a field of the kind " + Integer.toHexString(kinds[i]) + " takes", want[i], field.getText());
        }

        // What the keyboard is told.
        final EditText calc = new EditText(c);
        calc.setShowSoftInputOnFocus(false);
        is(bad, "a field with keys of its own", "false true", calc.getShowSoftInputOnFocus() + " " + e.getShowSoftInputOnFocus());
        calc.setImeHintLocales(new LocaleList(Locale.FRENCH, Locale.GERMAN));
        final EditorInfo info = new EditorInfo();
        calc.onCreateInputConnection(info);
        is(bad, "its languages", "[fr,de]", String.valueOf(info.hintLocales));
        BaseInputConnection.setComposingSpans(e.getText());
        final int composing = BaseInputConnection.getComposingSpanEnd(e.getText());
        e.clearComposingText();
        is(bad, "what was being composed is let be", "4 -1", composing + " " + BaseInputConnection.getComposingSpanEnd(e.getText()));
        return bad.toString();
    }

    // ---- what a Backspace takes of it
    private static String at(EditText e, int code, int meta) {
        final long now = SystemClock.uptimeMillis();
        e.onKeyDown(code, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta));
        return e.getText().toString();
    }
    private static String escaped(String s) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < 0x7f && s.charAt(i) >= 0x20) b.append(s.charAt(i)); else b.append(String.format("\\u%04x", (int) s.charAt(i)));
        return b.toString();
    }
    static String deleted(Context c) {
        final StringBuilder bad = new StringBuilder();
        final String man = "\uD83D\uDC68", woman = "\uD83D\uDC69", girl = "\uD83D\uDC67", thumb = "\uD83D\uDC4D", skin = "\uD83C\uDFFD", with = "\u200D", look = "\uFE0F", screen = "\uD83D\uDCBB",
            de = "\uD83C\uDDE9\uD83C\uDDEA", fr = "\uD83C\uDDEB\uD83C\uDDF7", england = "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F";
        final String[][] all = {
            { "a letter", "ab", "a" }, { "an accent before its letter", "e\u0301", "e" }, { "a pair", "a" + thumb, "a" }, { "one with its skin", "a" + thumb + skin, "a" }, { "a skin alone", "a" + skin, "a" },
            { "a family", "a" + man + with + woman + with + girl, "a" }, { "one at work, with her skin", "a" + woman + skin + with + screen, "a" }, { "two flags", de + fr, de }, { "one and a half", de + "\uD83C\uDDEB", de },
            { "a key's cap", "a1" + look + "\u20E3", "a" }, { "a heart that is a picture", "a\u2764" + look, "a" }, { "an eye in a bubble", "a\uD83D\uDC41" + look + with + "\uD83D\uDDE8" + look, "a" }, { "a flag of tags", "a" + england, "a" },
            { "a line's end of two", "a\r\n", "a" }, { "a new one", "a\uD83E\uDEE1", "a" }, { "a joiner after a letter", "ab" + with, "ab" },
        };
        for (String[] one : all) {
            final EditText e = new EditText(c);
            e.setSingleLine(false);
            e.setText(one[1]);
            e.setSelection(one[1].length());
            is(bad, one[0], escaped(one[2]), escaped(at(e, KeyEvent.KEYCODE_DEL, 0)));
        }
        final EditText e = new EditText(c);
        e.setSingleLine(false);
        e.setText("one two-three\nfour");
        e.setSelection(13);
        is(bad, "with Ctrl, a word", "one two-\\u000afour", escaped(at(e, KeyEvent.KEYCODE_DEL, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON)));
        e.setSelection(4);
        is(bad, "and the one after", "one -\\u000afour", escaped(at(e, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON)));
        laid(e, 300, 100);
        is(bad, "with Alt, the line up to the cursor", "-\\u000afour", escaped(at(e, KeyEvent.KEYCODE_DEL, KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON)));
        e.setText(man + with + woman + with + girl + "x");
        e.setSelection(0);
        is(bad, "forwards, a family", "x", escaped(at(e, KeyEvent.KEYCODE_FORWARD_DEL, 0)));
        e.setText("a" + thumb + "b" + thumb + "c");
        e.setSelection(4);
        final android.view.inputmethod.InputConnection in = e.onCreateInputConnection(new EditorInfo());
        in.deleteSurroundingTextInCodePoints(2, 1);
        is(bad, "by code points, as a keyboard asks", "ac", escaped(e.getText().toString()));
        return bad.toString();
    }

    // ---- links in it, and the languages it may be in
    private static String links(CharSequence t) {
        final StringBuilder b = new StringBuilder();
        final android.text.Spanned s = (android.text.Spanned) t;
        final URLSpan[] all = s.getSpans(0, s.length(), URLSpan.class);
        java.util.Arrays.sort(all, (x, y) -> s.getSpanStart(x) - s.getSpanStart(y));
        for (URLSpan l : all) b.append(s.subSequence(s.getSpanStart(l), s.getSpanEnd(l))).append(" -> ").append(l.getURL()).append("; ");
        return b.toString();
    }
    static String linked(Context c) {
        final StringBuilder bad = new StringBuilder();
        final int all = Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES | Linkify.PHONE_NUMBERS;
        final SpannableString s = new SpannableString("see http://x.org/a?b=1, www.example.com or foo.sure. mail me@x.org or call +7 (912) 345-67-89. In 2024-12-25 at 10.");
        is(bad, "made", true, Linkify.addLinks(s, all));
        is(bad, "of a text of all kinds", "http://x.org/a?b=1 -> http://x.org/a?b=1; www.example.com -> http://www.example.com; me@x.org -> mailto:me@x.org; +7 (912) 345-67-89 -> tel:+79123456789; ", links(s));
        final SpannableString days = new SpannableString("2024-12-25, 2024-12-25 10:30, 25.12.2024 10:30, 1-2-34, order 12345678901234567, +44 20 7946 0958 and +33 1 05 67 89 10");
        Linkify.addLinks(days, Linkify.PHONE_NUMBERS);
        is(bad, "a day is no number to call, nor an order's", "+44 20 7946 0958 -> tel:+442079460958; +33 1 05 67 89 10 -> tel:+33105678910; ", links(days));
        is(bad, "again, by one kind: the others go", "true me@x.org -> mailto:me@x.org; ", Linkify.addLinks(s, Linkify.EMAIL_ADDRESSES) + " " + links(s));
        final SpannableString mails = new SpannableString("me@sub.domain.co.uk and a.sub.domain.co.uk");
        Linkify.addLinks(mails, Linkify.WEB_URLS);
        is(bad, "a mail's domain is none", "a.sub.domain.co.uk -> http://a.sub.domain.co.uk; ", links(mails));
        is(bad, "a text that turns round", false, Linkify.addLinks(new SpannableString("http://x.org/\u202Egpj.exe"), all));
        final TextView v = new TextView(c);
        v.setText("hi @ann, see #tag or HTTPS://a.b");
        Linkify.addLinks(v, Pattern.compile("@(\\w+)"), "app://user/", null, (m, url) -> m.group(1));
        Linkify.addLinks(v, Pattern.compile("#\\w+"), "app://tag/");
        Linkify.addLinks(v, Pattern.compile("(?i)https?://\\S+"), "http://", new String[] { "https://" }, (t, a, b) -> b - a > 3, null);
        is(bad, "by an app's own patterns", "@ann -> app://user/ann; #tag -> app://tag/#tag; HTTPS://a.b -> https://a.b; ", links(v.getText()));
        is(bad, "and they can be touched", true, v.getMovementMethod() instanceof android.text.method.LinkMovementMethod);

        final LocaleList l = LocaleList.forLanguageTags("zh-TW,en-GB,fr");
        is(bad, "the first of them an app has", "en-GB fr zh-TW", l.getFirstMatch(new String[] { "zh-CN", "fr", "en" }).toLanguageTag() + " " + l.getFirstMatch(new String[] { "de", "fr-CA" }).toLanguageTag() + " " + l.getFirstMatch(new String[] { "de" }).toLanguageTag());
        is(bad, "by the way it is written", "zh-TW", l.getFirstMatch(new String[] { "zh-HK", "en" }).toLanguageTag());
        return bad.toString();
    }

    // ---- what can be drawn of it
    static String glyphs() {
        final StringBuilder bad = new StringBuilder();
        final Paint p = new Paint();
        final String[][] all = { { "a letter", "a", "true" }, { "a picture", "\uD83D\uDE00", "true" }, { "one no font has", "\uF8F3", "false" }, { "two letters", "ab", "false" }, { "nothing", "", "false" },
            { "half of a pair", "\uD83D", "false" }, { "its other half", "\uDE00a", "false" }, { "a look of nothing", "\uFE0F", "false" } };
        for (String[] one : all) is(bad, one[0], one[2], String.valueOf(p.hasGlyph(one[1])));
        return bad.toString();
    }

    // ---- what is taken of it
    /* Where the text's commands would come up. */
    private static final class Room extends FrameLayout {
        int commands;
        Room(Context c) { super(c); }
        @Override public ActionMode startActionModeForChild(View v, ActionMode.Callback asked, int type) { commands++; return new Commands(asked); }
    }
    private static final class Commands extends ActionMode {
        private final ActionMode.Callback asked;
        Commands(ActionMode.Callback asked) { this.asked = asked; }
        @Override public void setTitle(CharSequence t) {}
        @Override public void setTitle(int t) {}
        @Override public void setSubtitle(CharSequence t) {}
        @Override public void setSubtitle(int t) {}
        @Override public void setCustomView(View v) {}
        @Override public void invalidate() {}
        @Override public void finish() { asked.onDestroyActionMode(this); }
        @Override public Menu getMenu() { return null; }
        @Override public CharSequence getTitle() { return null; }
        @Override public CharSequence getSubtitle() { return null; }
        @Override public View getCustomView() { return null; }
        @Override public MenuInflater getMenuInflater() { return null; }
    }
    private static final class Field extends EditText {
        private long now = SystemClock.uptimeMillis();
        private long down;
        final Room room;
        Field(Context c, String text) {
            super(c);
            setBackground(null);
            setPadding(0, 0, 0, 0);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 10);
            setTypeface(android.graphics.Typeface.MONOSPACE);
            setText(text);
            room = new Room(c);
            room.addView(this, new FrameLayout.LayoutParams(400, 60));
            room.setLayoutParams(new android.view.WindowManager.LayoutParams());      /* (a window of its own, so far as the text can tell: only there it is chosen by the finger) */
            laid(room, 400, 60);
        }
        /* The middle of a letter; and a finger or a mouse there. */
        private float x(int offset) { return getTotalPaddingLeft() + (getLayout().getPrimaryHorizontal(offset) + getLayout().getPrimaryHorizontal(offset + 1)) / 2 - 0.2f; }
        private float y(int offset) { int l = getLayout().getLineForOffset(offset); return getTotalPaddingTop() + (getLayout().getLineTop(l) + getLayout().getLineBottom(l)) / 2f; }
        void send(int action, float x, float y, boolean mouse) {
            if (action == MotionEvent.ACTION_DOWN) down = now;
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            p.id = 0;
            p.toolType = mouse ? MotionEvent.TOOL_TYPE_MOUSE : MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerCoords at = new MotionEvent.PointerCoords();
            at.x = x; at.y = y; at.pressure = at.size = 1;
            onTouchEvent(MotionEvent.obtain(down, now, action, 1, new MotionEvent.PointerProperties[] { p }, new MotionEvent.PointerCoords[] { at }, 0,
                mouse && action != MotionEvent.ACTION_UP ? MotionEvent.BUTTON_PRIMARY : 0, 1, 1, 1, 0, mouse ? InputDevice.SOURCE_MOUSE : InputDevice.SOURCE_TOUCHSCREEN, 0));
        }
        void send(int action, int offset, boolean mouse) { send(action, x(offset), y(offset), mouse); }
        /* So many taps there, so long from one to the next; the last finger stays. */
        void taps(int offset, int times, int apart, boolean mouse) {
            now += 5000;
            for (int i = 0; i < times; i++) {
                if (i > 0) { now += 40; send(MotionEvent.ACTION_UP, offset, mouse); now += apart; }
                send(MotionEvent.ACTION_DOWN, offset, mouse);
            }
        }
        void up(int offset, boolean mouse) { now += 40; send(MotionEvent.ACTION_UP, offset, mouse); }
        String taken() { int a = getSelectionStart(), b = getSelectionEnd(); return a == b ? "at " + a : "[" + getText().subSequence(Math.min(a, b), Math.max(a, b)) + "]"; }
    }
    /*                                            0123456789012345678901234567890123456789 */
    private static final String TEXT =           "one two-three, four  5 ... six\nseven\neight";
    static String taken(Context c) {
        final StringBuilder bad = new StringBuilder();
        Field f = new Field(c, TEXT);
        f.taps(5, 1, 0, false);
        f.up(5, false);
        is(bad, "a tap", "at 5", f.taken());
        is(bad, "no commands for it", 0, f.room.commands);
        f.taps(5, 2, 100, false);
        is(bad, "two", "[two]", f.taken());
        f.send(MotionEvent.ACTION_MOVE, 17, false);
        is(bad, "and on", "[two-three, four]", f.taken());
        f.send(MotionEvent.ACTION_MOVE, 1, false);
        is(bad, "and back over it", "[one two]", f.taken());
        f.up(1, false);
        is(bad, "let go, with commands for it", "[one two] 1", f.taken() + " " + f.room.commands);
        f.taps(5, 2, 500, false);
        f.up(5, false);
        is(bad, "two, one long after the other", "at 5", f.taken());
        f.taps(5, 1, 0, false);
        f.up(5, false);
        f.now += 100;
        f.send(MotionEvent.ACTION_DOWN, f.x(5), f.y(5) + 2000, false);
        f.up(5, false);
        is(bad, "two at two places", "at 5", f.taken());
        f.taps(13, 2, 100, false);
        is(bad, "after a word: that one", "[three]", f.taken());
        f.up(13, false);
        f.taps(24, 2, 100, false);
        is(bad, "where no word is: the letter", "[.]", f.taken());
        f.up(24, false);
        f.now += 5000;
        for (int i = 0; i < 2; i++) { f.send(MotionEvent.ACTION_DOWN, 390, f.y(32), false); f.now += 40; f.send(MotionEvent.ACTION_UP, 390, f.y(32), false); f.now += 100; }
        is(bad, "beside the text", "at 36", f.taken());

        f.now += 5000;
        f.send(MotionEvent.ACTION_DOWN, 27, false);
        f.room.commands = 0;
        is(bad, "a long press", "true [six] 0", f.performLongClick() + " " + f.taken() + " " + f.room.commands);
        /* (On another line the finger is over what it chooses, by as much as a handle would stand under it: the first move there tells only that it is.) */
        int y = 0;
        while (y < 60 && !f.taken().endsWith("seven]")) f.send(MotionEvent.ACTION_MOVE, f.x(33), f.y(33) + ++y, false);
        is(bad, "and on, the lines too", "[six\nseven]", f.taken());
        f.now += 40;
        f.send(MotionEvent.ACTION_UP, f.x(33), f.y(33) + y, false);
        is(bad, "let go, with commands for it", "[six\nseven] 1", f.taken() + " " + f.room.commands);
        f.now += 5000;
        f.send(MotionEvent.ACTION_DOWN, 390, f.y(32), false);
        f.performLongClick();
        is(bad, "a long press beside the text", "at 36", f.taken());
        f.up(33, false);

        f.taps(5, 3, 100, true);
        is(bad, "a mouse's third click", "[one two-three, four  5 ... six\n]", f.taken());
        f.up(5, true);
        f.setSelection(0);                  /* (what is chosen would be dragged) */
        f.taps(4, 1, 0, true);
        f.send(MotionEvent.ACTION_MOVE, 9, true);
        is(bad, "a mouse drawn over it", "[two-t]", f.taken());
        f.up(9, true);
        is(bad, "let go", "[two-t]", f.taken());

        f = new Field(c, "see x.org/a?b here");
        f.getText().setSpan(new URLSpan("http://x.org/a?b"), 4, 13, 0);
        f.taps(6, 2, 100, false);
        is(bad, "a link", "[x.org/a?b]", f.taken());
        final int[] whole = { InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD };
        for (int kind : whole) {
            f = new Field(c, "12 3.4");
            f.setInputType(kind);
            laid(f.room, 400, 60);
            f.taps(1, 2, 100, false);
            is(bad, "all of the kind " + Integer.toHexString(kind), "[12 3.4]", f.taken());
        }
        return bad.toString();
    }
}

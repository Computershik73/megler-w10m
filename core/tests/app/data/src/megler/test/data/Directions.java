package megler.test.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.text.DynamicLayout;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.view.View;
import android.widget.TextView;

/**
 * Text that goes from right to left, or both ways in one line; lines ended within a word, at a hyphen or at a soft one; lines made as wide as their
 * paragraph, and lines made even; and a long text that is edited: as Android lays them out (the stand-in's letters are 12 pixels each at a size of 20,
 * their ink 10). Every text went from left to right here, whatever its letters; a line ended after a space and nowhere else but within any word; and a
 * text of a thousand lines was laid out from its beginning for each letter typed.
 */
final class Directions {
    private static final TextPaint PAINT = new TextPaint();
    private static final String HEBREW = "\u05E9\u05DC\u05D5\u05DD";
    private Directions() {}

    static String all(Context c) {
        final StringBuilder bad = new StringBuilder();
        PAINT.setTextSize(20);
        PAINT.setColor(Color.BLACK);
        try {
            leftward(bad);
            bothWays(bad);
            wide(bad);
            hyphens(bad);
            even(bad);
            edited(bad);
            view(bad, c);
        } catch (Exception | LinkageError e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }
    private static void is(StringBuilder bad, String what, String want, String got) { if (!want.equals(got)) bad.append(what).append(": ").append(got).append(", not ").append(want).append("; "); }
    private static StaticLayout.Builder lines(CharSequence t, int width) { return StaticLayout.Builder.obtain(t, 0, t.length(), PAINT, width); }
    private static String cursors(Layout l) {
        final StringBuilder s = new StringBuilder();
        for (int i = 0; i <= l.getText().length(); i++) s.append(i > 0 ? " " : "").append(Math.round(l.getPrimaryHorizontal(i)));
        return s.toString();
    }
    private static String ends(Layout l) {
        final StringBuilder s = new StringBuilder();
        for (int i = 0; i < l.getLineCount(); i++) s.append(i > 0 ? " " : "").append(l.getLineEnd(i));
        return s.toString();
    }
    /* Where the letters of a line begin, as they are drawn. */
    private static String drawn(Layout l, int line) {
        final Bitmap b = Bitmap.createBitmap(l.getWidth() + 20, l.getHeight(), Bitmap.Config.ARGB_8888);
        l.draw(new Canvas(b));
        final StringBuilder s = new StringBuilder();
        final int y = l.getLineBaseline(line) - 5;
        boolean ink = false;
        for (int x = 0; x < b.getWidth(); x++) {
            final boolean now = Color.alpha(b.getPixel(x, y)) > 128;
            if (now && !ink) s.append(s.length() > 0 ? " " : "").append(x);
            ink = now;
        }
        b.recycle();
        return s.toString();
    }

    private static void leftward(StringBuilder bad) {
        Layout l = lines(HEBREW, 240).build();
        is(bad, "a Hebrew word", "-1 192 240", l.getParagraphDirection(0) + " " + Math.round(l.getLineLeft(0)) + " " + Math.round(l.getLineRight(0)));
        is(bad, "its cursors", "240 228 216 204 192", cursors(l));
        is(bad, "a finger on it", "1 3", l.getOffsetForHorizontal(0, 230) + " " + l.getOffsetForHorizontal(0, 203));
        is(bad, "left and right of its first letter's end", "2 0", l.getOffsetToLeftOf(1) + " " + l.getOffsetToRightOf(1));
        l = lines(HEBREW, 240).setAlignment(Layout.Alignment.ALIGN_OPPOSITE).build();
        is(bad, "it at the other side", "0 48", Math.round(l.getLineLeft(0)) + " " + Math.round(l.getLineRight(0)));
        l = lines(HEBREW, 240).setTextDirection(TextDirectionHeuristics.LTR).build();
        is(bad, "it in a paragraph from the left", "1 0 48 | 0 36 24 12 48", l.getParagraphDirection(0) + " " + Math.round(l.getLineLeft(0)) + " " + Math.round(l.getLineRight(0)) + " | " + cursors(l));
        is(bad, "a digit first", "-1", "" + lines("1 " + HEBREW, 240).build().getParagraphDirection(0));
    }
    private static void bothWays(StringBuilder bad) {
        is(bad, "a Hebrew word among English ones", "0 12 24 36 60 48 72 84 96 108", cursors(lines("ab \u05D0\u05D1\u05D2 cd", 240).build()));
        is(bad, "an English word after a Hebrew one", "240 228 216 204 192 180", cursors(lines("\u05D0\u05D1 cd", 240).build()));
    }
    private static void wide(StringBuilder bad) {
        final Layout l = lines("aa bb cc dd", 110).setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD).build();
        is(bad, "a line as wide as its paragraph", "0 12 43 55 86 98", drawn(l, 0));
        is(bad, "and its last", "0 12", drawn(l, 1));
        is(bad, "a cursor in it: where it would be otherwise, in Android 14 too", "36", "" + Math.round(l.getPrimaryHorizontal(3)));
        is(bad, "a line as it is", "0 12 36 48 72 84", drawn(lines("aa bb cc dd", 110).build(), 0));
    }
    private static void hyphens(StringBuilder bad) {
        Layout l = lines("aaaaa\u00ADaaaaa", 90).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL).build();
        is(bad, "a word with a soft hyphen", "6 11", ends(l));
        is(bad, "the hyphen there", "0 12 24 36 48 60", drawn(l, 0));
        is(bad, "a word with a soft hyphen that is not asked", "8 11", ends(lines("aaaaa\u00ADaaaaa", 90).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build()));
        is(bad, "a word with a hyphen", "4 8", ends(lines("aaa-aaaa", 60).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL).build()));
        is(bad, "an address", "7 15", ends(lines("ab.com/abcdefgh", 100).build()));
    }
    private static void even(StringBuilder bad) {
        is(bad, "lines each as long as it can be", "7 10 15", ends(lines("aaa bb cc ddddd", 72).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build()));
        is(bad, "lines as even as they can be", "4 10 15", ends(lines("aaa bb cc ddddd", 72).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build()));
    }
    private static void edited(StringBuilder bad) {
        final SpannableStringBuilder t = new SpannableStringBuilder();
        for (int i = 0; i < 2000; i++) t.append("aaa bbb ccc\n");
        long began = System.nanoTime();
        final DynamicLayout l = new DynamicLayout(t, PAINT, 100, Layout.Alignment.ALIGN_NORMAL, 1, 0, false);
        final int had = l.getLineCount();
        final long first = System.nanoTime() - began;
        began = System.nanoTime();
        final int at = 12 * 1000;
        for (int i = 0; i < 100; i++) { t.insert(at, "x"); l.getLineCount(); }
        final long hundred = System.nanoTime() - began;
        is(bad, "the lines of a long text", "4001 4013", had + " " + l.getLineCount());
        if (hundred > first * 20) bad.append("a letter in a text of 2000 paragraphs takes ").append(hundred / 100000).append(" us, the whole text ").append(first / 1000).append("; ");
        t.delete(at, at + 100);
        is(bad, "and without them again", "4001", "" + l.getLineCount());
    }
    private static void view(StringBuilder bad, Context c) {
        final TextView v = new TextView(c);
        v.setPadding(0, 0, 0, 0);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 20);
        v.setText(HEBREW);
        v.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        is(bad, "a view's", "192", "" + Math.round(v.getLayout().getLineLeft(0)));
        v.setTextDirection(View.TEXT_DIRECTION_LTR);
        v.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        is(bad, "a view's told to go from the left", "0", "" + Math.round(v.getLayout().getLineLeft(0)));
        v.setTextDirection(View.TEXT_DIRECTION_INHERIT);
        v.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD);
        v.setText("aa bb cc dd");
        v.measure(View.MeasureSpec.makeMeasureSpec(110, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        is(bad, "a view's that is justified", "0 12 43 55 86 98", drawn(v.getLayout(), 0));
    }
}

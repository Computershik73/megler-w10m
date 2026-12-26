package megler.test.data;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.LocaleList;
import android.text.PrecomputedText;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.widget.TextView;
import java.util.Locale;

/** What a paint is when it is new, what a copy of it keeps, and how it measures a text by its chars: their widths, and where a cursor may stand. */
final class Measures {
    /* The kinds of a cursor's move: Paint's constants are in no SDK's Paint.java that this is compiled with, their numbers are in its documentation. */
    private static final int AFTER = 0, AT_OR_AFTER = 1, BEFORE = 2, AT_OR_BEFORE = 3, AT = 4;

    static String all(Context c) throws Exception {
        StringBuilder bad = new StringBuilder();
        fresh(bad);
        copies(bad);
        same(bad, c);
        cursors(bad);
        clusters(bad);
        widths(bad);
        breaks(bad);
        return bad.toString();
    }

    private static void is(StringBuilder bad, String what, Object want, Object got) {
        if (want == null ? got != null : !want.equals(got)) bad.append(what).append(": ").append(got).append(", not ").append(want).append("; ");
    }
    private static void near(StringBuilder bad, String what, float want, float got) {
        if (Math.abs(want - got) > 0.01f) bad.append(what).append(": ").append(got).append(", not ").append(want).append("; ");
    }
    private static void throwing(StringBuilder bad, String what, Class<? extends Throwable> want, Runnable r) {
        try { r.run(); bad.append(what).append(": nothing thrown; "); }
        catch (Throwable t) { if (!want.isInstance(t)) bad.append(what).append(": ").append(t).append("; "); }
    }

    /* Edges are smooth and pictures too in a new paint, as since Android 12 and 10; asked for without flags the edges are not. */
    private static void fresh(StringBuilder bad) {
        Paint p = new Paint();
        is(bad, "a new paint smooths", "true true", p.isAntiAlias() + " " + p.isFilterBitmap());
        is(bad, "a paint made with no flags", "false true", new Paint(0).isAntiAlias() + " " + new Paint(0).isFilterBitmap());
        is(bad, "a new text paint", "true true", new TextPaint().isAntiAlias() + " " + new TextPaint().isFilterBitmap());
        p.setFlags(0);
        is(bad, "its flags taken away", "false false", p.isAntiAlias() + " " + p.isFilterBitmap());
        is(bad, "a copy of it", "false false", new Paint(p).isAntiAlias() + " " + new Paint(p).isFilterBitmap());
        p.reset();
        is(bad, "reset", "true true", p.isAntiAlias() + " " + p.isFilterBitmap());
    }

    private static void copies(StringBuilder bad) {
        TextPaint p = new TextPaint();
        LocaleList two = new LocaleList(Locale.FRENCH, Locale.JAPANESE);
        is(bad, "a new paint's locales", LocaleList.getDefault().get(0), p.getTextLocale());
        p.setFontFeatureSettings("tnum");
        p.setHinting(Paint.HINTING_OFF);
        p.setElegantTextHeight(true);
        p.setTextLocales(two);
        p.setWordSpacing(3);
        TextPaint q = new TextPaint(p), r = new TextPaint();
        r.set(p);
        for (TextPaint of : new TextPaint[] { q, r })
            is(bad, "a copy", "tnum 0 true [fr,ja] fr 3.0", of.getFontFeatureSettings() + " " + of.getHinting() + " " + of.isElegantTextHeight() + " "
                + of.getTextLocales() + " " + of.getTextLocale() + " " + of.getWordSpacing());
        q.setTextLocale(Locale.GERMAN);
        is(bad, "one locale", "[de] de", q.getTextLocales() + " " + q.getTextLocale());
        q.setFontFeatureSettings("");
        is(bad, "features taken away", null, q.getFontFeatureSettings());
        p.reset();
        is(bad, "reset", "null 1 false", p.getFontFeatureSettings() + " " + p.getHinting() + " " + p.isElegantTextHeight());
        is(bad, "reset's locale", LocaleList.getDefault().get(0), p.getTextLocale());
        throwing(bad, "no locale", IllegalArgumentException.class, () -> new Paint().setTextLocale(null));
        throwing(bad, "no locales", IllegalArgumentException.class, () -> new Paint().setTextLocales(new LocaleList()));
    }

    /* What a text measures with does not hang on its colour: a text made ready with a view's paint goes into the view when it is red by then. */
    private static void same(StringBuilder bad, Context c) {
        Paint p = new Paint(), q = new Paint();
        q.setColor(Color.RED);
        q.setStyle(Paint.Style.STROKE);
        q.setUnderlineText(true);
        q.setShadowLayer(3, 1, 1, Color.BLUE);
        is(bad, "another colour, style and shadow measure the same", true, p.equalsForTextMeasurement(q));
        q.setTextSize(p.getTextSize() + 1);
        is(bad, "another size", false, p.equalsForTextMeasurement(q));
        q.set(p);
        q.setLetterSpacing(0.1f);
        is(bad, "another letter spacing", false, p.equalsForTextMeasurement(q));
        q.set(p);
        q.setFakeBoldText(true);
        is(bad, "bold", false, p.equalsForTextMeasurement(q));
        q.set(p);
        q.setTextLocale(Locale.JAPANESE);
        p.setTextLocale(Locale.GERMAN);
        is(bad, "another locale", false, p.equalsForTextMeasurement(q));

        TextView v = new TextView(c);
        PrecomputedText.Params then = v.getTextMetricsParams();
        PrecomputedText ready = PrecomputedText.create("made ready", then);
        v.setTextColor(Color.RED);
        is(bad, "the view's parameters, red", true, then.equals(v.getTextMetricsParams()));
        v.setText(ready);
        is(bad, "its text", "made ready", v.getText().toString());
        v.setTextLocales(new LocaleList(Locale.FRENCH, Locale.JAPANESE));
        is(bad, "a view's locales", "[fr,ja] fr", v.getTextLocales() + " " + v.getTextLocale());
        is(bad, "its paint's", "[fr,ja]", v.getPaint().getTextLocales().toString());
        v.setTextLocale(Locale.GERMAN);
        is(bad, "a view's locale", "[de]", v.getTextLocales().toString());
    }

    /* e and an accent on it, a smile, a line's end written as two: characters 0, 1-2, 3, 4-5, 6, 7-8, 9. */
    private static final String TEXT = "ae\u0301b\uD83D\uDE00c\r\nd";
    private static final int[] PLACES = { 0, 1, 3, 4, 6, 7, 9, 10 };

    private static void cursors(StringBuilder bad) {
        Paint p = new Paint();
        SpannableStringBuilder edited = new SpannableStringBuilder("xx" + TEXT).replace(0, 2, "");
        for (int i = 0; i <= TEXT.length(); i++) {
            int before = 0, after = TEXT.length(), at = -1;
            for (int place : PLACES) {
                if (place < i) before = place;
                if (place > i && place < after) after = place;
                if (place == i) at = i;
            }
            String want = after + " " + (at >= 0 ? at : after) + " " + before + " " + (at >= 0 ? at : before) + " " + at;
            is(bad, "from " + i, want, cursor(p, TEXT, i));
            is(bad, "from " + i + ", a builder's", want, cursor(p, edited, i));
        }
        char[] chars = ("--" + TEXT + "--").toCharArray();
        is(bad, "among other chars", "5 3 -1", p.getTextRunCursor(chars, 2, TEXT.length(), false, 3, AFTER) + " " + p.getTextRunCursor(chars, 2, TEXT.length(), false, 5, BEFORE)
            + " " + p.getTextRunCursor(chars, 2, TEXT.length(), false, 4, AT));
        is(bad, "not beyond the context", "12 2", p.getTextRunCursor(chars, 2, TEXT.length(), false, 12, AFTER) + " " + p.getTextRunCursor(chars, 2, TEXT.length(), false, 2, BEFORE));
        throwing(bad, "outside the context", IndexOutOfBoundsException.class, () -> p.getTextRunCursor(chars, 2, 3, false, 6, AFTER));
        throwing(bad, "a move there is not", IndexOutOfBoundsException.class, () -> p.getTextRunCursor(TEXT, 0, 3, false, 1, 5));
    }

    private static String cursor(Paint p, CharSequence s, int from) {
        StringBuilder all = new StringBuilder();
        for (int how : new int[] { AFTER, AT_OR_AFTER, BEFORE, AT_OR_BEFORE, AT }) all.append(all.length() > 0 ? " " : "").append(p.getTextRunCursor(s, 0, s.length(), false, from, how));
        return all.toString();
    }

    /* Emoji that several make one: where the widths are not known, and where the font has a glyph for all of them, and where it draws each. */
    private static void clusters(StringBuilder bad) throws Exception {
        String family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67", flags = "\uD83C\uDDF7\uD83C\uDDFA\uD83C\uDDEB\uD83C\uDDF7", thumb = "\uD83D\uDC4D\uD83C\uDFFD";
        is(bad, "a family", "8", places(family, null));
        is(bad, "two flags", "4 8", places(flags, null));
        is(bad, "a thumb of a colour", "4", places(thumb, null));
        is(bad, "a thumb of a colour, one glyph", "4", places(thumb, new float[] { 20, 0, 0, 0 }));
        is(bad, "a thumb and its colour, two glyphs: one character all the same", "4", places(thumb, new float[] { 20, 0, 20, 0 }));
        is(bad, "a flag drawn as two letters: one, too", "4", places(flags.substring(0, 4), new float[] { 9, 0, 9, 0 }));
        is(bad, "two words", "1 2 3 4 5", places("ab cd", new float[] { 1, 1, 1, 1, 1 }));
    }

    private static String places(String s, float[] widths) throws Exception {
        Class<?> c = Class.forName("megler.Graphemes");
        Object g = c.getConstructor(String.class, float[].class).newInstance(s, widths);
        java.lang.reflect.Method cursor = c.getMethod("cursor", int.class, int.class);
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < s.length(); ) { i = (Integer) cursor.invoke(g, i, AFTER); all.append(all.length() > 0 ? " " : "").append(i); }
        return all.toString();
    }

    private static void widths(StringBuilder bad) {
        Paint p = new Paint();
        p.setTextSize(20);
        String s = "Some words";
        int n = s.length();
        float whole = p.measureText(s);
        char[] chars = ("--" + s + "--").toCharArray();
        float[] out = new float[n + 3];
        java.util.Arrays.fill(out, -1);
        near(bad, "the chars' widths together", whole, p.getTextRunAdvances(chars, 2, n, 0, n + 4, false, out, 1));
        is(bad, "round them", "-1.0 -1.0 -1.0", out[0] + " " + out[n + 1] + " " + out[n + 2]);
        near(bad, "asked for without an array", whole, p.getTextRunAdvances(chars, 2, n, 0, n + 4, false, null, 0));
        float[] own = new float[n];
        is(bad, "how many", n, p.getTextWidths(s, own));
        float along = 0;
        for (int i = 0; i < n; i++) {
            near(bad, "the width of " + i, own[i], out[i + 1]);
            near(bad, "a cursor before " + i, along, p.getRunAdvance(s, 0, n, 0, n, false, i));
            near(bad, "a cursor before " + i + ", chars", along, p.getRunAdvance(chars, 2, n + 2, 0, n + 4, false, i + 2));
            is(bad, "the place there", i, p.getOffsetForAdvance(s, 0, n, 0, n, false, along));
            is(bad, "the place a little on", i, p.getOffsetForAdvance(s, 0, n, 0, n, false, along + own[i] * 0.3f));
            is(bad, "the place nearly at the next", i + 3, p.getOffsetForAdvance(chars, 2, n + 2, 0, n + 4, false, along + own[i] * 0.7f));
            along += own[i];
        }
        is(bad, "the place beyond the end", n, p.getOffsetForAdvance(s, 0, n, 0, n, false, whole + 100));
        is(bad, "the place before the start", 0, p.getOffsetForAdvance(s, 0, n, 0, n, false, -5));
        is(bad, "a smile's place, never in it", "4 6", p.getOffsetForAdvance(TEXT, 4, 6, 0, 10, false, 1) + " " + p.getOffsetForAdvance(TEXT, 4, 6, 0, 10, false, 500));
        SpannableStringBuilder b = new SpannableStringBuilder(s);
        near(bad, "a builder's text", p.measureText(s, 2, 7), p.measureText(b, 2, 7));
        Paint.FontMetricsInt m = p.getFontMetricsInt();
        is(bad, "metrics are alike", "true true", m.equals(p.getFontMetricsInt()) + " " + (m.hashCode() == p.getFontMetricsInt().hashCode()));
        throwing(bad, "no text", IllegalArgumentException.class, () -> p.getRunAdvance((CharSequence) null, 0, 0, 0, 0, false, 0));
        throwing(bad, "an offset outside the run", IndexOutOfBoundsException.class, () -> p.getRunAdvance(s, 0, 3, 0, 3, false, 4));
    }

    /* How much of a line has room, from its start and from its end. */
    private static void breaks(StringBuilder bad) {
        Paint p = new Paint();
        p.setTextSize(20);
        String s = "abcdef";
        float two = p.measureText("ef") + 1;
        float[] got = new float[1];
        is(bad, "from the start", 2, p.breakText(s, true, two, got));
        near(bad, "their width", p.measureText("ab"), got[0]);
        is(bad, "from the end", 2, p.breakText(s, false, two, got));
        near(bad, "their width, from the end", p.measureText("ef"), got[0]);
        is(bad, "a part's end", 2, p.breakText("abcdefgh", 1, 5, false, two, null));
        is(bad, "chars, from the end", 2, p.breakText(s.toCharArray(), 1, -4, two, null));
        is(bad, "all of them", 6, p.breakText(s, false, 1000, null));
        is(bad, "none", 0, p.breakText(s, false, 1, null));
        is(bad, "a smile goes in whole or not at all", "2 0", p.breakText("a\uD83D\uDE00", false, p.measureText("\uD83D\uDE00") + 1, null) + " "
            + p.breakText("a\uD83D\uDE00", false, 0.5f, null));
        throwing(bad, "more chars than there are", ArrayIndexOutOfBoundsException.class, () -> p.breakText(s.toCharArray(), 3, -4, two, null));
    }
}

package megler.test.data;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Parcel;
import android.text.Annotation;
import android.text.BidiFormatter;
import android.text.Html;
import android.text.Layout;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.Time;
import android.text.style.BulletSpan;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LocaleSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.SuggestionSpan;
import android.text.style.TextAppearanceSpan;
import android.text.style.URLSpan;
import android.text.style.UnderlineSpan;
import android.text.util.Linkify;
import android.text.util.Rfc822Token;
import android.text.util.Rfc822Tokenizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

/**
 * Android's own classes of texts and their spans (android.text), of clips and of times, as an app meets them: the words that they were given in Android 14's
 * sources. (Android's own tests of them are the measure, D:/megler-fastaot/tools/ctsrun.sh text; these are what was wrong here before.)
 */
final class Texts {
    private Texts() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    /** A text's spans, each by its class's name, where it is and how it behaves at its ends, in the order getSpans has them. */
    private static String spans(CharSequence s) {
        final Spanned t = (Spanned) s;
        final StringBuilder b = new StringBuilder();
        for (Object o : t.getSpans(0, t.length(), Object.class)) {
            final String more = o instanceof ForegroundColorSpan ? "#" + Integer.toHexString(((ForegroundColorSpan) o).getForegroundColor()) : o instanceof StyleSpan ? "" + ((StyleSpan) o).getStyle()
                : o instanceof URLSpan ? ((URLSpan) o).getURL() : o instanceof RelativeSizeSpan ? "" + ((RelativeSizeSpan) o).getSizeChange() : o instanceof Annotation ? ((Annotation) o).getKey() + "="
                + ((Annotation) o).getValue() : o instanceof LocaleSpan ? "" + ((LocaleSpan) o).getLocale() : o instanceof SuggestionSpan ? Arrays.toString(((SuggestionSpan) o).getSuggestions()) : "";
            b.append(o.getClass().getSimpleName()).append(more.isEmpty() ? "" : "(" + more + ")").append(' ').append(t.getSpanStart(o)).append('-').append(t.getSpanEnd(o)).append(' ').append(t.getSpanFlags(o)).append("; ");
        }
        return b.toString();
    }
    private static final class Mine extends CharacterStyle { @Override public void updateDrawState(TextPaint p) {} }

    static String all(Activity a) {
        final StringBuilder bad = new StringBuilder();
        // A text goes through a parcel with the spans a parcel can carry, and without an app's own.
        final SpannableStringBuilder t = new SpannableStringBuilder("one two three four");
        t.setSpan(new ForegroundColorSpan(0xff112233), 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setSpan(new Mine(), 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setSpan(new StyleSpan(Typeface.BOLD), 4, 7, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        t.setSpan(new URLSpan("https://x.org"), 4, 7, 0);
        t.setSpan(new Annotation("k", "v"), 8, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setSpan(new LocaleSpan(new Locale("ru", "RU")), 14, 18, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setSpan(new SuggestionSpan(a, new String[] { "for", "fore" }, SuggestionSpan.FLAG_MISSPELLED), 14, 18, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        final String kept = "ForegroundColorSpan(#ff112233) 0-3 33; StyleSpan(1) 4-7 18; URLSpan(https://x.org) 4-7 0; Annotation(k=v) 8-13 33; LocaleSpan(ru_RU) 14-18 33; SuggestionSpan([for, fore]) 14-18 33; ";
        for (int how = 0; how < 2; how++) {
            final Parcel p = Parcel.obtain();
            if (how == 0) TextUtils.writeToParcel(t, p, 0); else p.writeValue(new android.os.Bundle());
            if (how == 1) TextUtils.writeToParcel(t, p, 0);
            p.setDataPosition(0);
            if (how == 1) p.readValue(null);
            final CharSequence back = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(p);
            p.recycle();
            is(bad, "a text out of a parcel", "one two three four " + kept, back + " " + spans(back));
        }
        // What an edit does to the spans, by how they were set; and what is replaced whole.
        final SpannableStringBuilder e = new SpannableStringBuilder("abcdef");
        e.setSpan(new UnderlineSpan(), 2, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        e.setSpan(new StyleSpan(2), 2, 4, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        e.insert(2, "x").insert(5, "y");
        is(bad, "typed at a span's ends", "abxcdyef UnderlineSpan 3-5 33; StyleSpan(2) 2-6 18; ", e + " " + spans(e));
        e.delete(2, 6);
        is(bad, "deleted with what they were on", "abef StyleSpan(2) 2-2 18; ", e + " " + spans(e));
        e.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(6), new android.text.InputFilter.AllCaps() });
        is(bad, "filtered", "abQWef", e.insert(2, "qwerty").toString());
        is(bad, "in capitals, its spans with it", "STRASSE UnderlineSpan 4-6 33; ", upper("stra\u00dfe"));
        // Lists of what does not fit, and names made safe to be shown.
        final TextPaint paint = new TextPaint();
        paint.setTextSize(20);
        is(bad, "a list", "a, b, c", TextUtils.listEllipsize(null, Arrays.asList("a", "b", "c"), ", ", paint, 1000, 0).toString());
        is(bad, "reversed", "cb", TextUtils.getReverse("abcd", 1, 3).toString());
        is(bad, "an app's name", "Pay me", TextUtils.makeSafeForPresentation(" <b>Pay</b>\u0007 me<br>now ", 100, 0, TextUtils.SAFE_STRING_FLAG_TRIM | TextUtils.SAFE_STRING_FLAG_FIRST_LINE).toString());
        is(bad, "apart", "[, a, b, ]", Arrays.toString(TextUtils.split("ab", "")));
        // HTML by Android's own parser: a list, a style, what is not closed, and what a text is written as.
        final Spanned h = Html.fromHtml("<h1>Head</h1><p style=\"text-align:center; color:#00ff00\">mid <u>under<i>both</u></i></p><ul><li>one</li><li>two</li></ul>", Html.FROM_HTML_MODE_COMPACT, null, null);
        is(bad, "its text", "Head|mid underboth|one|two|", h.toString().replace('\n', '|'));
        is(bad, "its spans", "2 1 1 1", h.getSpans(0, h.length(), BulletSpan.class).length + " " + h.getSpans(0, h.length(), UnderlineSpan.class).length + " " + h.getSpans(0, h.length(), RelativeSizeSpan.class).length + " "
            + h.getSpans(0, h.length(), android.text.style.AlignmentSpan.class).length);
        final SpannableString w = new SpannableString("a<b & c");
        w.setSpan(new StyleSpan(Typeface.BOLD), 0, 3, 0);
        is(bad, "written as HTML", "<p dir=\"ltr\"><b>a&lt;b</b> &amp; c</p>\n", Html.toHtml(w));
        is(bad, "a line from the right", "<p dir=\"rtl\">&#1513;&#1500;&#1493;&#1501;</p>\n", Html.toHtml(new SpannableString("\u05e9\u05dc\u05d5\u05dd")));
        is(bad, "within a text the other way", "\u200e\u202b\u05e9\u05dc.\u202c\u200e", BidiFormatter.getInstance(Locale.US).unicodeWrap("\u05e9\u05dc.").replaceAll("^(?!\u200e)", "\u200e"));
        // Links: addresses in letters other than Latin's, ends of names that came later, and what is none.
        is(bad, "links", "\u043f\u0440\u0438\u043c\u0435\u0440.\u0440\u0444 -> http://\u043f\u0440\u0438\u043c\u0435\u0440.\u0440\u0444; shop.app/a_b -> http://shop.app/a_b; me@\u043f\u043e\u0447\u0442\u0430.\u0440\u0444 -> mailto:me@\u043f\u043e\u0447\u0442\u0430.\u0440\u0444; ",
            links("see \u043f\u0440\u0438\u043c\u0435\u0440.\u0440\u0444, shop.app/a_b or me@\u043f\u043e\u0447\u0442\u0430.\u0440\u0444; not end.of nor 1.5"));
        final Rfc822Token[] to = Rfc822Tokenizer.tokenize("\"Doe, John\" <john@x.org> (at work), jane@x.org");
        is(bad, "addresses", "2 Doe, John|john@x.org|at work null|jane@x.org|", to.length + " " + to[0].getName() + "|" + to[0].getAddress() + "|" + to[0].getComment() + " " + to[1].getName() + "|" + to[1].getAddress() + "|" + to[1].getComment());
        // A time that is not there -- an hour that a clock put on skips -- is none, and one that is, is.
        final Time time = new Time("America/Los_Angeles");
        time.set(0, 30, 2, 11, 2, 2007);
        is(bad, "an hour skipped", -1L, time.toMillis(false));
        time.set(0, 30, 12, 11, 2, 2007);
        is(bad, "noon of that day", "1173641400000 2007-03-11 12:30", time.toMillis(false) + " " + time.format("%Y-%m-%d %H:%M"));
        // What is shared is in the intent's clip as well; an activity's name in short.
        final Intent send = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://x/1"));
        try { a.startActivity(send.setComponent(new ComponentName("no.such.app", "no.such.app.Screen"))); } catch (android.content.ActivityNotFoundException gone) { }
        final ClipData clip = send.getClipData();
        is(bad, "its clip", "1 content://x/1 image/png 1", clip == null ? null : clip.getItemCount() + " " + clip.getItemAt(0).getUri() + " " + clip.getDescription().getMimeType(0) + " " + (send.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION));
        is(bad, "a clip's text", "from a <b>file", new ClipData.Item("from a <b>file").coerceToText(a).toString());
        is(bad, "and as HTML", "from a &lt;b&gt;file", new ClipData.Item("from a <b>file").coerceToHtmlText(a));
        is(bad, "a kind among kinds", true, new ClipDescription("l", new String[] { "text/plain", "image/png" }).hasMimeType("image/*"));
        is(bad, "in short", "{x.y/x.y.Z}", new ComponentName("x.y", "x.y.Z").toShortString());
        return bad.toString();
    }
    private static String upper(String s) {
        final SpannableString t = new SpannableString(s);
        t.setSpan(new UnderlineSpan(), 4, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        final CharSequence up = new android.text.InputFilter.AllCaps(Locale.ROOT).filter(t, 0, t.length(), new SpannableString(""), 0, 0);
        return up + " " + (up instanceof Spanned ? spans(up) : "");
    }
    private static String links(String s) {
        final SpannableString t = new SpannableString(s);
        Linkify.addLinks(t, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES);
        final StringBuilder b = new StringBuilder();
        for (URLSpan u : t.getSpans(0, t.length(), URLSpan.class)) b.append(s, t.getSpanStart(u), t.getSpanEnd(u)).append(" -> ").append(u.getURL()).append("; ");
        return b.toString();
    }

    /** A text of very many letters and no line's end: laid out in a time that goes by its length. */
    static String longLine() {
        final TextPaint paint = new TextPaint();
        paint.setTextSize(20);
        final long[] took = new long[2];
        final int[] lines = new int[2];
        for (int k = 0; k < 2; k++) {
            final int n = k == 0 ? 30000 : 240000;
            final StringBuilder b = new StringBuilder(n);
            for (int i = 0; i < n; i++) b.append(i % 9 == 8 ? ' ' : (char) ('a' + i % 26));
            final long from = System.nanoTime();
            lines[k] = StaticLayout.Builder.obtain(b, 0, n, paint, 400).build().getLineCount();
            took[k] = System.nanoTime() - from;
        }
        final boolean straight = took[1] < took[0] * 24 + 200000000L;
        return (lines[1] / lines[0]) + " " + straight + (straight ? "" : " " + took[0] / 1000000 + " ms, " + took[1] / 1000000 + " ms");
    }

    /** What a span does to the letters as they are drawn: a suggestion's line under a word, and a text appearance's own colour. */
    static String drawn(Activity a) {
        final TextPaint paint = new TextPaint();
        paint.setTextSize(30);
        paint.setColor(Color.BLACK);
        paint.density = 1;
        final SpannableString t = new SpannableString("words mmmm");
        t.setSpan(new SuggestionSpan(a, new String[0], SuggestionSpan.FLAG_MISSPELLED), 0, 5, 0);
        t.setSpan(new TextAppearanceSpan("sans", Typeface.NORMAL, 30, android.content.res.ColorStateList.valueOf(Color.BLUE), null), 6, 10, 0);
        final Bitmap b = Bitmap.createBitmap(300, 60, Bitmap.Config.ARGB_8888);
        final Canvas c = new Canvas(b);
        c.drawColor(Color.WHITE);
        StaticLayout.Builder.obtain(t, 0, t.length(), paint, 300).build().draw(c);
        int red = 0, blue = 0;
        for (int y = 0; y < 60; y++) for (int x = 0; x < 300; x++) {
            final int p = b.getPixel(x, y);
            if (Color.red(p) > 200 && Color.blue(p) < 120) red++;
            if (Color.blue(p) > 200 && Color.red(p) < 120) blue++;
        }
        return (red > 20) + " " + (blue > 20);
    }
}

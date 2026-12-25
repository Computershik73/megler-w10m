package megler.test.data;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.DynamicLayout;
import android.text.Layout;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * A text's lines as Android's StaticLayout makes them: how high each is, with the font's padding above the first and below the last alone; how
 * many there are where the view shows no more than so many; what an ellipsis stands for, at the end, at the beginning, in the middle, and with
 * more paragraphs to come; where they begin; and where a styled text breaks. (Letters of 20 pixels here: 12 wide, 16 above the line, 4 below.)
 */
final class TextLines {
    private static final int LEFT_TO_RIGHT = Spanned.SPAN_INCLUSIVE_EXCLUSIVE;
    private static final TextPaint PAINT = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private TextLines() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    static String all(Context c) {
        StringBuilder bad = new StringBuilder();
        PAINT.setTextSize(20);
        try {
            heights(bad);
            ellipses(bad);
            places(bad);
            breaks(bad);
            changing(bad);
            views(bad, c);
        } catch (Exception | LinkageError e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }

    private static StaticLayout.Builder lines(CharSequence text, int width) { return StaticLayout.Builder.obtain(text, 0, text.length(), PAINT, width); }
    private static String tops(Layout l) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i <= l.getLineCount(); i++) s.append(i > 0 ? " " : "").append(l.getLineTop(i));
        return s.toString();
    }
    private static List<Integer> pixels(float... at) {
        List<Integer> l = new ArrayList<>();
        for (float f : at) l.add(Math.round(f));
        return l;
    }
    /** Each line as it is seen: its text, with the ellipsis for what that stands for. */
    private static String seen(Layout l) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < l.getLineCount(); i++) {
            String line = l.getText().subSequence(l.getLineStart(i), l.getLineEnd(i)).toString();
            int from = l.getEllipsisStart(i), n = l.getEllipsisCount(i);
            if (n > 0) line = line.substring(0, from) + "…" + line.substring(from + n);
            s.append(i > 0 ? "|" : "").append(line.replace('\n', '/'));
        }
        return s.toString();
    }

    /* A font of its own measures, which the test's has not: padding above and below. */
    private static CharSequence tall(String text) {
        SpannableString s = new SpannableString(text);
        s.setSpan(new LineHeightSpan() {
            @Override public void chooseHeight(CharSequence t, int start, int end, int spanTop, int top, Paint.FontMetricsInt fm) { fm.top = -40; fm.ascent = -30; fm.descent = 8; fm.bottom = 12; }
        }, 0, text.length(), LEFT_TO_RIGHT);
        return s;
    }
    private static void heights(StringBuilder bad) {
        Layout l = lines(tall("a\nb\nc"), 120).build();
        is(bad, "three lines", "0 48 86 128 -10 4 40", tops(l) + " " + l.getTopPadding() + " " + l.getBottomPadding() + " " + l.getLineBaseline(0));
        is(bad, "one line", "0 52", tops(lines(tall("a"), 120).build()));
        l = lines(tall("a\nb\nc"), 120).setIncludePad(false).build();
        is(bad, "without the padding", "0 38 76 114 0 0", tops(l) + " " + l.getTopPadding() + " " + l.getBottomPadding());
        l = lines(tall("a\nb\nc"), 120).setLineSpacing(10, 1).build();
        is(bad, "with spacing", "0 58 106 148 -30 88 18 12", tops(l) + " " + l.getLineAscent(1) + " " + l.getLineBaseline(1) + " " + l.getLineDescent(0) + " " + l.getLineDescent(2));
        is(bad, "a line end at the end", "0 48 68", tops(lines(tall("a\n"), 120).build()));
        is(bad, "nothing", "0 20 1", tops(lines("", 120).build()) + " " + lines("", 120).build().getLineCount());
        l = lines(tall("a\nb\nc\nd"), 120).setMaxLines(2).build();
        is(bad, "more than may be, and no ellipsis", "4 0 48 86 124 166", l.getLineCount() + " " + tops(l));
        l = lines(tall("a\nb\nc\nd"), 120).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
        is(bad, "and with one", "2 0 48 90", l.getLineCount() + " " + tops(l));
    }

    private static Layout cut(CharSequence text, int max, TextUtils.TruncateAt where) { return lines(text, 120).setMaxLines(max).setEllipsize(where).build(); }
    private static void ellipses(StringBuilder bad) {
        final TextUtils.TruncateAt end = TextUtils.TruncateAt.END, start = TextUtils.TruncateAt.START, middle = TextUtils.TruncateAt.MIDDLE;
        is(bad, "at the end", "abcdefghi…", seen(cut("abcdefghijkl", 1, end)));
        is(bad, "nowhere: it fits", "abcdefghij", seen(cut("abcdefghij", 1, end)));
        is(bad, "nowhere: but for its spaces", "abcdefghij   ", seen(cut("abcdefghij   ", 1, end)));
        is(bad, "at the beginning", "…defghijkl", seen(cut("abcdefghijkl", 1, start)));
        is(bad, "in the middle", "abcde…ijkl", seen(cut("abcdefghijkl", 1, middle)));
        is(bad, "in the second line", "aaa bbb |ccc ddd e…", seen(cut("aaa bbb ccc ddd eee fff", 2, end)));
        is(bad, "at the beginning of two lines: none", "aaa bbb |ccc ddd |eee fff", seen(cut("aaa bbb ccc ddd eee fff", 2, start)));
        is(bad, "with a paragraph to come", "aaa/|bbb…", seen(cut("aaa\nbbb\nccc", 2, end)));
        is(bad, "with one to come after a line that is full", "aaa/|bcdefghij…", seen(cut("aaa\nbcdefghijk\nccc", 2, end)));
        is(bad, "with one to come after the only line", "aaa…", seen(cut("aaa\nbbb", 1, end)));
        is(bad, "an emoji, whole or not at all", "abcdefgh…", seen(cut("abcdefgh\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00", 1, end)).replace("\uD83D\uDE00", ":"));
        Layout l = cut("abcdefghijkl", 1, end);
        is(bad, "how wide, and where", "[120, 120, 108, 120] 5", pixels(l.getLineWidth(0), l.getLineMax(0), l.getPrimaryHorizontal(9), l.getPrimaryHorizontal(11)) + " " + l.getOffsetForHorizontal(0, 60));
        // (A part of a text: the places stay the text's.)
        l = StaticLayout.Builder.obtain("xx abcdefghijkl", 3, 15, PAINT, 120).setMaxLines(1).setEllipsize(end).build();
        is(bad, "a part of a text", "3 15 9 3", l.getLineStart(0) + " " + l.getLineEnd(0) + " " + l.getEllipsisStart(0) + " " + l.getEllipsisCount(0));
        StringBuilder longer = new StringBuilder();
        for (int i = 0; i < 3000; i++) longer.append("word ");
        is(bad, "a long text", "word word |word word |word word…", seen(cut(longer, 3, end)));
    }

    private static void places(StringBuilder bad) {
        Layout l = lines("abc", 121).setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        is(bad, "centred", "[42, 79, 42]", pixels(l.getLineLeft(0), l.getLineRight(0), l.getPrimaryHorizontal(0)));
        l = lines("abc", 121).setAlignment(Layout.Alignment.ALIGN_OPPOSITE).build();
        is(bad, "at the right", "[85, 121, 85, 121]", pixels(l.getLineLeft(0), l.getLineRight(0), l.getPrimaryHorizontal(0), l.getPrimaryHorizontal(3)));
        SpannableString s = new SpannableString("aaa bbb ccc\nddd");
        s.setSpan(new LeadingMarginSpan.Standard(20, 10), 0, s.length(), LEFT_TO_RIGHT);
        l = lines(s, 120).build();
        is(bad, "a list's lines", "aaa bbb |ccc/|ddd", seen(l));
        is(bad, "their margins", "20 10 20", l.getParagraphLeft(0) + " " + l.getParagraphLeft(1) + " " + l.getParagraphLeft(2));
        is(bad, "where they are", "[0, 104, 116, 20, 10, 46]", pixels(l.getLineLeft(0), l.getLineRight(0), l.getLineWidth(0), l.getPrimaryHorizontal(0), l.getPrimaryHorizontal(8), l.getPrimaryHorizontal(11)));
        is(bad, "a tap in them", "4 11", l.getOffsetForHorizontal(0, 68) + " " + l.getOffsetForHorizontal(1, 45));
        is(bad, "how wide it would be", "[152]", pixels(Layout.getDesiredWidth(s, PAINT)));
        s = new SpannableString("aaa bbb ccc ddd");
        s.setSpan(new Beside(2), 0, s.length(), LEFT_TO_RIGHT);
        l = lines(s, 120).build();
        is(bad, "a text beside a picture of two lines", "aaa |bbb |ccc ddd 60 60 0", seen(l) + " " + l.getParagraphLeft(0) + " " + l.getParagraphLeft(1) + " " + l.getParagraphLeft(2));
        Path p = new Path();
        RectF r = new RectF();
        l = lines("aaa\nbbb\nccc", 120).build();
        l.getSelectionPath(1, 9, p);
        p.computeBounds(r, true);
        is(bad, "a selection of three lines", "[0, 0, 120, 60]", pixels(r.left, r.top, r.right, r.bottom));
        l.getSelectionPath(4, 6, p);
        p.computeBounds(r, true);
        is(bad, "one in a line", "[0, 20, 24, 40]", pixels(r.left, r.top, r.right, r.bottom));
    }
    /** What keeps 60 pixels clear beside its first lines. */
    private static final class Beside implements LeadingMarginSpan.LeadingMarginSpan2 {
        private final int mLines;
        Beside(int lines) { mLines = lines; }
        @Override public int getLeadingMarginLineCount() { return mLines; }
        @Override public int getLeadingMargin(boolean first) { return first ? 60 : 0; }
        @Override public void drawLeadingMargin(android.graphics.Canvas c, Paint p, int x, int dir, int top, int baseline, int bottom, CharSequence text, int start, int end, boolean first, Layout layout) {}
    }

    private static void breaks(StringBuilder bad) {
        is(bad, "words", "aaa bbb |ccc", seen(lines("aaa bbb ccc", 120).build()));
        is(bad, "a word too long", "abcdefghij|klm no", seen(lines("abcdefghijklm no", 120).build()));
        is(bad, "spaces at an end", "aaaaaaaaaa   |b", seen(lines("aaaaaaaaaa   b", 120).build()));
        SpannableString s = new SpannableString("aaa bbb ccc");
        s.setSpan(new RelativeSizeSpan(2), 4, 7, LEFT_TO_RIGHT);
        Layout l = lines(s, 120).build();
        is(bad, "a larger word", "aaa bbb |ccc 0 40 60 [120]", seen(l) + " " + tops(l) + " " + pixels(l.getLineMax(0)));
        s = new SpannableString("aaaaaa bbcc d");
        s.setSpan(new StyleSpan(Typeface.BOLD), 7, 9, LEFT_TO_RIGHT);
        is(bad, "a word of two styles", "aaaaaa |bbcc d", seen(lines(s, 120).build()));
        s = new SpannableString("abcdefghijklm no");
        s.setSpan(new StyleSpan(Typeface.BOLD), 2, 9, LEFT_TO_RIGHT);
        is(bad, "a styled word too long", "abcdefghij|klm no", seen(lines(s, 120).build()));
        s = new SpannableString("a \uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00");
        s.setSpan(new StyleSpan(Typeface.BOLD), 0, 1, LEFT_TO_RIGHT);
        l = lines(s, 5).build();
        boolean whole = true;
        for (int i = 0; i < l.getLineCount(); i++) whole &= !Character.isLowSurrogate((s + " ").charAt(l.getLineStart(i)));
        is(bad, "emojis in no room", "true true", whole + " " + (l.getLineCount() > 5));
    }

    private static void changing(StringBuilder bad) {
        SpannableStringBuilder b = new SpannableStringBuilder("aaa");
        DynamicLayout l = new DynamicLayout(b, PAINT, 120, Layout.Alignment.ALIGN_NORMAL, 1, 0, true);
        int one = l.getLineCount();
        b.append("\nbbb");
        int two = l.getLineCount();
        b.setSpan(new RelativeSizeSpan(2), 0, 3, LEFT_TO_RIGHT);
        is(bad, "a text that changes", "1 2 0 40 60", one + " " + two + " " + tops(l));
    }

    private static <T extends TextView> T view(T v, CharSequence text) {
        v.setPadding(0, 0, 0, 0);
        v.setBackground(null);
        v.setMinHeight(0);
        v.setMinWidth(0);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        v.setText(text);
        return v;
    }
    private static String measured(View v, int width) {
        v.measure(width > 0 ? View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY) : View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                  View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return v.getMeasuredWidth() + "x" + v.getMeasuredHeight();
    }
    private static void views(StringBuilder bad, Context c) {
        TextView v = view(new TextView(c), tall("a\nb\nc\nd"));
        v.setMaxLines(2);
        is(bad, "a view of two lines", "120x90 4", measured(v, 120) + " " + v.getLineCount());
        v.setEllipsize(TextUtils.TruncateAt.END);
        is(bad, "ellipsized", "120x90 2", measured(v, 120) + " " + v.getLineCount());
        v = view(new TextView(c), "a\nb\nc");
        v.setMaxLines(1);
        StringBuilder s = new StringBuilder();
        for (int g : new int[] { Gravity.TOP, Gravity.CENTER_VERTICAL, Gravity.BOTTOM }) {
            v.setGravity(g);
            v.measure(View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
            v.layout(0, 0, 120, 60);
            s.append(v.getExtendedPaddingTop()).append(' ').append(v.getExtendedPaddingBottom()).append(' ');
        }
        is(bad, "one of three lines in the room of three", "0 40 20 20 40 0 ", s);
        EditText field = view(new EditText(c), "");
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setSingleLine(false);
        field.setHint("a longer hint\nof two");
        String empty = measured(field, 0);
        field.setText("ab");
        is(bad, "a field's hint counts when it is not seen", empty, measured(field, 0));
        is(bad, "its size", "156x40", empty);
    }
}

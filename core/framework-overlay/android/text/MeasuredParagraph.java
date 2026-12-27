// Megler: in place of the platform's class of signatures alone (core/framework-overlay; tools/build-framework.sh).
package android.text;

import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;

/**
 * A text's characters and how far each goes on in its line, with what its spans make of the paint, for TextUtils' ellipsis and lists: the part of Android's
 * class of this name that measures (its layouts are Megler's own: StaticLayout).
 */
public class MeasuredParagraph {
    private static final char REPLACED = '\uFFFC';
    private char[] mChars;
    private float[] mWidths;
    private float mWhole;
    private MeasuredParagraph() {}

    /** What getWidths gives: an array, by Android's name for it. */
    public static final class Widths { private final float[] mAll; Widths(float[] all) { mAll = all; } public float[] getRawArray() { return mAll; } public float get(int i) { return mAll[i]; } }

    public static MeasuredParagraph buildForMeasurement(TextPaint paint, CharSequence text, int start, int end, TextDirectionHeuristic direction, MeasuredParagraph recycle) {
        final MeasuredParagraph m = new MeasuredParagraph();
        final int n = end - start;
        m.mChars = new char[n];
        m.mWidths = new float[n];
        TextUtils.getChars(text, start, end, m.mChars, 0);
        final Spanned spanned = text instanceof Spanned ? (Spanned) text : null;
        for (int from = start, to; from < end; from = to) {
            to = spanned == null ? end : spanned.nextSpanTransition(from, end, MetricAffectingSpan.class);
            m.run(paint, spanned, text, from, to, start);
        }
        for (float w : m.mWidths) m.mWhole += w;
        return m;
    }
    private void run(TextPaint paint, Spanned spanned, CharSequence text, int from, int to, int start) {
        final MetricAffectingSpan[] spans = spanned == null ? null : TextUtils.removeEmptySpans(spanned.getSpans(from, to, MetricAffectingSpan.class), spanned, MetricAffectingSpan.class);
        TextPaint p = paint;
        ReplacementSpan instead = null;
        if (spans != null && spans.length > 0) {
            p = new TextPaint(paint);
            p.baselineShift = 0;
            for (MetricAffectingSpan s : spans) { if (s instanceof ReplacementSpan) instead = (ReplacementSpan) s; else s.updateMeasureState(p); }
        }
        if (instead != null) {
            mWidths[from - start] = instead.getSize(p, text, from, to, p.getFontMetricsInt());
            for (int i = from; i < to; i++) mChars[i - start] = REPLACED;
        } else if (from == start && to - from == mChars.length) {
            p.getTextWidths(mChars, 0, mChars.length, mWidths);
        } else {
            final float[] w = new float[to - from];
            p.getTextWidths(mChars, from - start, to - from, w);
            System.arraycopy(w, 0, mWidths, from - start, w.length);
        }
    }
    public void recycle() {}
    public char[] getChars() { return mChars; }
    public Widths getWidths() { return new Widths(mWidths); }
    public float getWholeWidth() { return mWhole; }
    float measure(int start, int limit) { float w = 0; for (int i = start; i < limit; i++) w += mWidths[i]; return w; }
    /** How many characters fit in the width, from the text's beginning (or from `limit` back), less the spaces where it is cut. */
    int breakText(int limit, boolean forwards, float width) {
        if (forwards) {
            int i = 0;
            while (i < limit) { width -= mWidths[i]; if (width < 0f) break; i++; }
            while (i > 0 && mChars[i - 1] == ' ') i--;
            return i;
        }
        int i = limit - 1;
        while (i >= 0) { width -= mWidths[i]; if (width < 0f) break; i--; }
        while (i < limit - 1 && (mChars[i + 1] == ' ' || mWidths[i + 1] == 0f)) i++;
        return limit - i - 1;
    }
}

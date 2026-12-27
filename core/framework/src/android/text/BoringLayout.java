package android.text;

/**
 * One line of plain text: what StaticLayout does with a single line, measured directly. One line whatever the width, as
 * Android's (its width places the line, and an ellipsis shortens it to the ellipsized width): the line inside is never
 * broken. It was a StaticLayout's at the width, broken wherever the shell's line breaking found the text wider than that.
 * Facebook's TextLayoutBuilder makes a BoringLayout of a single-line text at its own measured width (the ceiling of
 * Layout.getDesiredWidth), and Messenger's time badge on a story circle ("3 ч.") came out in two lines in its pill
 * (0.1.0.687).
 */
public class BoringLayout extends Layout implements TextUtils.EllipsizeCallback {
    public static class Metrics extends android.graphics.Paint.FontMetricsInt { public int width; public android.graphics.RectF getDrawingBoundingBox() { return new android.graphics.RectF(0, top, width, bottom); } }
    private StaticLayout mInner;
    private boolean mFallbackSpacing;
    public BoringLayout(CharSequence source, TextPaint paint, int outerwidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad) {
        super(source, paint, outerwidth, align, mult, add);
        mInner = oneLine(StaticLayout.Builder.obtain(source, 0, source.length(), paint, outerwidth).setAlignment(align).setLineSpacing(add, mult).setIncludePad(includePad));
    }
    public BoringLayout(CharSequence source, TextPaint paint, int outerwidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth) {
        super(source, paint, outerwidth, align, mult, add);
        mInner = oneLine(StaticLayout.Builder.obtain(source, 0, source.length(), paint, outerwidth).setAlignment(align).setLineSpacing(add, mult).setIncludePad(includePad)
                .setEllipsize(ellipsize).setEllipsizedWidth(ellipsizedWidth).setMaxLines(ellipsize != null ? 1 : Integer.MAX_VALUE));
    }
    /** Android 13's: whether a line is as high as the fonts its characters fall back to ask is only kept, as StaticLayout's is not heeded. */
    public BoringLayout(CharSequence source, TextPaint paint, int outerWidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth,
                        boolean useFallbackLineSpacing) {
        super(source, paint, outerWidth, align, mult, add);
        mFallbackSpacing = useFallbackLineSpacing;
        mInner = oneLine(StaticLayout.Builder.obtain(source, 0, source.length(), paint, outerWidth).setAlignment(align).setLineSpacing(add, mult).setIncludePad(includePad)
                .setUseLineSpacingFromFallbacks(useFallbackLineSpacing).setEllipsize(ellipsize).setEllipsizedWidth(ellipsizedWidth).setMaxLines(ellipsize != null ? 1 : Integer.MAX_VALUE));
    }
    private static StaticLayout oneLine(StaticLayout.Builder b) {
        b.oneLine = true;
        return b.build();
    }
    public static BoringLayout make(CharSequence source, TextPaint paint, int outerwidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad) { return new BoringLayout(source, paint, outerwidth, align, mult, add, metrics, includePad); }
    public static BoringLayout make(CharSequence source, TextPaint paint, int outerwidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth) { return new BoringLayout(source, paint, outerwidth, align, mult, add, metrics, includePad, ellipsize, ellipsizedWidth); }
    public BoringLayout replaceOrMake(CharSequence source, TextPaint paint, int outerwidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad) { return make(source, paint, outerwidth, align, mult, add, metrics, includePad); }
    public BoringLayout replaceOrMake(CharSequence source, TextPaint paint, int outerwidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad, TextUtils.TruncateAt e, int ew) { return make(source, paint, outerwidth, align, mult, add, metrics, includePad, e, ew); }
    // Android 13's, whose line spacing is always the font's own (1 and 0).
    public static BoringLayout make(CharSequence source, TextPaint paint, int outerWidth, Alignment align, Metrics metrics, boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth, boolean useFallbackLineSpacing) {
        return new BoringLayout(source, paint, outerWidth, align, 1f, 0f, metrics, includePad, ellipsize, ellipsizedWidth, useFallbackLineSpacing);
    }
    public BoringLayout replaceOrMake(CharSequence source, TextPaint paint, int outerWidth, Alignment align, Metrics metrics, boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth, boolean useFallbackLineSpacing) {
        return make(source, paint, outerWidth, align, metrics, includePad, ellipsize, ellipsizedWidth, useFallbackLineSpacing);
    }
    public BoringLayout replaceOrMake(CharSequence source, TextPaint paint, int outerWidth, Alignment align, float mult, float add, Metrics metrics, boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth,
                                      boolean useFallbackLineSpacing, boolean useBoundsForWidth, android.graphics.Paint.FontMetrics minimumFontMetrics) {
        return new BoringLayout(source, paint, outerWidth, align, mult, add, metrics, includePad, ellipsize, ellipsizedWidth, useFallbackLineSpacing);
    }
    public boolean isFallbackLineSpacingEnabled() { return mFallbackSpacing; }
    public static Metrics isBoring(CharSequence text, TextPaint paint) { return isBoring(text, paint, null); }
    public static Metrics isBoring(CharSequence text, TextPaint paint, Metrics metrics) {
        if (TextUtils.indexOf(text, '\n') >= 0 || TextUtils.indexOf(text, '\t') >= 0) return null;
        if (text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), android.text.style.ParagraphStyle.class).length > 0) return null;
        Metrics m = metrics != null ? metrics : new Metrics();
        paint.getFontMetricsInt(m);
        m.width = (int) Math.ceil(megler.TextRuns.measure(text, 0, text.length(), paint));
        return m;
    }
    public static Metrics isBoring(CharSequence text, TextPaint paint, TextDirectionHeuristic d, Metrics m) { return isBoring(text, paint, m); }
    /** Android 13's, which Compose asks: it was "no" here, and every word of a Compose screen was broken into lines. */
    public static Metrics isBoring(CharSequence text, TextPaint paint, TextDirectionHeuristic d, boolean useFallbackLineSpacing, Metrics m) { return isBoring(text, paint, m); }
    public static Metrics isBoring(CharSequence text, TextPaint paint, TextDirectionHeuristic d, boolean useFallbackLineSpacing, android.graphics.Paint.FontMetrics least, Metrics m) { return isBoring(text, paint, m); }
    public int getHeight() { return mInner.getHeight(); }
    public int getLineCount() { return mInner.getLineCount(); }
    public int getLineTop(int l) { return mInner.getLineTop(l); }
    public int getLineDescent(int l) { return mInner.getLineDescent(l); }
    public int getLineStart(int l) { return mInner.getLineStart(l); }
    public int getParagraphDirection(int l) { return DIR_LEFT_TO_RIGHT; }
    public boolean getLineContainsTab(int l) { return false; }
    public float getLineMax(int l) { return mInner.getLineMax(l); }
    public float getLineWidth(int l) { return mInner.getLineWidth(l); }
    public Directions getLineDirections(int l) { return DIRS_ALL_LEFT_TO_RIGHT; }
    public int getTopPadding() { return mInner.getTopPadding(); }
    public int getBottomPadding() { return mInner.getBottomPadding(); }
    public int getEllipsisCount(int l) { return mInner.getEllipsisCount(l); }
    public int getEllipsisStart(int l) { return mInner.getEllipsisStart(l); }
    public int getEllipsizedWidth() { return mInner.getEllipsizedWidth(); }
    @Override public boolean isFontPaddingIncluded() { return mInner.isFontPaddingIncluded(); }
    @Override public TextUtils.TruncateAt getEllipsize() { return mInner.getEllipsize(); }
    public void draw(android.graphics.Canvas c, android.graphics.Path h, android.graphics.Paint hp, int off) { mInner.draw(c, h, hp, off); }
    public void ellipsized(int s, int e) {}
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public android.graphics.RectF computeDrawingBoundingBox() { return null; }
    // ---- end of generated members
}

package android.graphics;

/**
 * Text along a path (Canvas.drawTextOnPath). Each glyph stands on the path where its middle comes, turned with it and not bent, as Android's
 * canvas places it; what comes past an end of the path stands at that end, and of several contours the first is the path. A script whose
 * letters join, or that runs from right to left, is bent along the path as a whole, as Android did before 8: so its letters stay joined and in
 * their order. The glyphs are their outlines, drawn as one path with the paint, so that its shader lies over the whole of the text; an
 * emoji, whose colours are in no outline, is drawn as text on a canvas turned for it.
 */
final class TextOnPath {
    private static final int MOVE = 0, LINE = 1, QUAD = 2, CUBIC = 3, CLOSE = 4;
    private final PathMeasure mMeasure;
    private final float mV;
    private final float[] mPos = new float[2], mTan = new float[2];

    private TextOnPath(PathMeasure measure, float v) { mMeasure = measure; mV = v; }

    static void draw(Canvas c, String s, Path path, float h, float v, Paint p) {
        int n = s.length();
        if (n == 0 || c.meglerNative() == 0) return;
        /* Where each char's glyph ends, from the text's start: a char of no width is of the glyph before it. */
        float[] ends = new float[n];
        megler.Gfx.txWidths(s, 0, n, p.mP, p.meglerFace(), ends);
        for (int i = 1; i < n; i++) ends[i] += ends[i - 1];
        PathMeasure measure = new PathMeasure(path, false);
        float room = measure.getLength() - ends[n - 1];
        if (p.getTextAlign() == Paint.Align.CENTER) h += room / 2;
        else if (p.getTextAlign() == Paint.Align.RIGHT) h += room;
        int[] packet = p.mP.clone();
        packet[Paint.P_ALIGN] = Paint.Align.LEFT.ordinal();
        packet[Paint.P_FLAGS] &= ~(Paint.PF_UNDERLINE | Paint.PF_STRIKE);       /* (no line under a text on a path, as Android) */
        TextOnPath on = new TextOnPath(measure, v);
        float[] outlines = megler.Gfx.txPath(s, 0, n, 0, 0, packet, p.meglerFace());
        if (outlines != null && joined(s)) {
            c.meglerDrawOutlines(on.bent(outlines, h), p);
            return;
        }
        /* The glyphs drawn as text: every one where the shell gives no outlines, else the emoji. */
        boolean[] coloured = null;
        for (int i = 0, next; i < n; i = next) {
            for (next = i + 1; next < n && ends[next] <= ends[next - 1]; next++) {}
            if (outlines != null && !emoji(s, i, next)) continue;
            if (coloured == null) coloured = new boolean[n];
            java.util.Arrays.fill(coloured, i, next, true);
            float from = i == 0 ? 0 : ends[i - 1], half = (ends[next - 1] - from) / 2;
            on.at(h + from + half);
            long cv = c.meglerNative();
            int save = megler.Gfx.cvSave(cv);
            megler.Gfx.cvMatrix(cv, new float[] { on.mTan[0], -on.mTan[1], on.mPos[0], on.mTan[1], on.mTan[0], on.mPos[1] }, false);
            c.meglerDrawText(s, i, next, -half, v, packet, p);
            megler.Gfx.cvRestoreTo(cv, save);
        }
        if (outlines != null) c.meglerDrawOutlines(on.turned(outlines, ends, coloured, h), p);
    }

    /* The path at distance d: pinned to its ends; without a length, the line the text starts on. */
    private void at(float d) {
        if (mMeasure.getPosTan(d, mPos, mTan)) return;
        mPos[0] = d; mPos[1] = 0;
        mTan[0] = 1; mTan[1] = 0;
    }

    private static int floats(int verb) { return verb == MOVE || verb == LINE ? 2 : verb == QUAD ? 4 : verb == CUBIC ? 6 : 0; }

    /* Each figure of the outlines moved with the glyph its middle is in; those of the glyphs drawn as text left out. */
    private float[] turned(float[] o, float[] ends, boolean[] coloured, float h) {
        float[] out = new float[o.length];
        int count = 0;
        for (int i = 0, next; i < o.length; i = next) {
            float l = Float.MAX_VALUE, r = -Float.MAX_VALUE;
            for (next = i; next < o.length && (next == i || (int) o[next] != MOVE); next += 1 + floats((int) o[next]))
                for (int k = 0, m = floats((int) o[next]); k < m; k += 2) { l = Math.min(l, o[next + 1 + k]); r = Math.max(r, o[next + 1 + k]); }
            float middle = (l + r) / 2;
            int glyph = 0;
            while (glyph < ends.length - 1 && middle >= ends[glyph]) glyph++;
            if (coloured != null && coloured[glyph]) continue;
            float from = glyph == 0 ? 0 : ends[glyph - 1], centre = (from + ends[glyph]) / 2;
            at(h + centre);
            for (int k = i; k < next; ) {
                int verb = (int) o[k], m = floats(verb);
                out[count++] = o[k++];
                for (int e = k + m; k < e; k += 2) {
                    float x = o[k] - centre, y = o[k + 1] + mV;
                    out[count++] = mPos[0] + mTan[0] * x - mTan[1] * y;
                    out[count++] = mPos[1] + mTan[1] * x + mTan[0] * y;
                }
            }
        }
        return java.util.Arrays.copyOf(out, count);
    }

    /* Every point of the outlines moved to where the path is at its distance; a line becomes a curve that follows the path. */
    private float[] bent(float[] o, float h) {
        float[] out = new float[o.length * 2];
        int count = 0;
        float x = 0, y = 0, sx = 0, sy = 0;
        for (int i = 0; i < o.length; ) {
            int verb = (int) o[i++], m = floats(verb);
            boolean line = verb == LINE || verb == CLOSE;
            float ex = verb == CLOSE ? sx : o[i + m - 2], ey = verb == CLOSE ? sy : o[i + m - 1];
            if (line && (ex != x || ey != y)) {
                /* (The curve goes through the path's point at the line's middle.) */
                out[count++] = QUAD;
                float[] a = new float[2], b = new float[2], mid = new float[2];
                bend(x, y, h, a); bend(ex, ey, h, b); bend((x + ex) / 2, (y + ey) / 2, h, mid);
                out[count++] = 2 * mid[0] - (a[0] + b[0]) / 2;
                out[count++] = 2 * mid[1] - (a[1] + b[1]) / 2;
                out[count++] = b[0];
                out[count++] = b[1];
            }
            if (!line) {
                out[count++] = verb;
                float[] at = new float[2];
                for (int k = 0; k < m; k += 2) { bend(o[i + k], o[i + k + 1], h, at); out[count++] = at[0]; out[count++] = at[1]; }
            }
            if (verb == CLOSE) out[count++] = CLOSE;
            i += m;
            x = ex; y = ey;
            if (verb == MOVE) { sx = x; sy = y; }
        }
        return java.util.Arrays.copyOf(out, count);
    }
    private void bend(float x, float y, float h, float[] out) {
        at(h + x);
        out[0] = mPos[0] - mTan[1] * (y + mV);
        out[1] = mPos[1] + mTan[0] * (y + mV);
    }

    /* Whether the text is of a script whose letters join, stack or run from right to left. */
    private static boolean joined(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x590) continue;
            if (c < 0xE00 || (c >= 0xF00 && c < 0x10A0) || (c >= 0x1780 && c < 0x18B0) || (c >= 0xFB1D && c < 0xFE00) || (c >= 0xFE70 && c < 0xFF00)) return true;
        }
        return false;
    }
    private static boolean emoji(String s, int start, int end) {
        for (int i = start; i < end; i++) {
            int c = s.codePointAt(i);
            if (c == 0xFE0F || (c >= 0x1F000 && c < 0x1FB00)) return true;
        }
        return false;
    }
}

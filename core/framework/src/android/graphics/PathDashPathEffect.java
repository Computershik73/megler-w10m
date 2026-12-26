package android.graphics;

/** A shape stamped along a path every `advance`, moved there, turned with the path as well, or bent along it. The stamps are filled. */
public class PathDashPathEffect extends PathEffect {
    public enum Style {
        TRANSLATE(0), ROTATE(1), MORPH(2);
        Style(int value) { native_style = value; }
        int native_style;
    }

    /* More stamps than this on one contour are not made, as in Skia: the path is drawn as it is. */
    private static final int MOST = 100000;
    private final Path mShape;
    private final float mAdvance, mFirst;       /* mFirst: where on a contour its first stamp is */
    private final Style mStyle;

    public PathDashPathEffect(Path shape, float advance, float phase, Style style) {
        mShape = new Path(shape);
        mAdvance = advance > 0 && !Float.isInfinite(advance) && !Float.isNaN(phase) && !Float.isInfinite(phase) ? advance : 0;
        float first = 0;
        if (mAdvance > 0) {
            first = phase < 0 ? -phase % advance : advance - phase % advance;
            if (first >= advance) first = 0;
        }
        mFirst = first;
        mStyle = style;
    }

    @Override boolean meglerMake(Path src, Path dst, How how) {
        if (!(mAdvance > 0) || mShape.n == 0) return false;
        PathMeasure m = new PathMeasure(src, false);
        float[] shape = mStyle == Style.MORPH ? megler.Gfx.pathSegments(mShape.ops, mShape.n) : null, pos = new float[2];
        Matrix at = new Matrix();
        Path made = new Path();
        do {
            float length = m.getLength();
            if ((length - mFirst) / mAdvance > MOST) return false;
            for (int i = 0; ; i++) {
                float d = mFirst + i * mAdvance;
                if (!(d < length)) break;
                if (mStyle == Style.MORPH) bend(shape, m, d, made);
                else if (mStyle == Style.ROTATE) { if (m.getMatrix(d, at, PathMeasure.POSITION_MATRIX_FLAG | PathMeasure.TANGENT_MATRIX_FLAG)) made.addPath(mShape, at); }
                else if (m.getPosTan(d, pos, null)) made.addPath(mShape, pos[0], pos[1]);
            }
        } while (m.nextContour());
        dst.addPath(made);
        how.style = Paint.Style.FILL;
        return true;
    }

    /* The shape with each of its points moved to where the path is that far on, as far from the path as the point was from the x axis; a line
       of it becomes a curve, for the path may bend under it. */
    private static void bend(float[] s, PathMeasure m, float d, Path dst) {
        float x = 0, y = 0, sx = 0, sy = 0;
        float[] p = new float[6], pos = new float[2], tan = new float[2];
        for (int i = 0; i < s.length; ) {
            int verb = (int) s[i++], count = verb == 2 ? 4 : verb == 3 ? 6 : verb == 4 ? 0 : 2;
            if (verb == 4) {
                dst.close();
                x = sx; y = sy;
                continue;
            }
            System.arraycopy(s, i, p, 0, count);
            i += count;
            float ex = p[count - 2], ey = p[count - 1];
            if (verb == 1) {
                p[2] = ex; p[3] = ey;
                p[0] = (x + ex) / 2; p[1] = (y + ey) / 2;
                count = 4;
            }
            for (int k = 0; k < count; k += 2) {
                if (!m.getPosTan(d + p[k], pos, tan)) return;
                float off = p[k + 1];
                p[k] = pos[0] - tan[1] * off;
                p[k + 1] = pos[1] + tan[0] * off;
            }
            if (verb == 0) { dst.moveTo(p[0], p[1]); sx = ex; sy = ey; }
            else if (verb == 3) dst.cubicTo(p[0], p[1], p[2], p[3], p[4], p[5]);
            else dst.quadTo(p[0], p[1], p[2], p[3]);
            x = ex; y = ey;
        }
    }
}

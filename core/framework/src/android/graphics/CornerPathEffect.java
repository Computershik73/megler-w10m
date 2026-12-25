package android.graphics;

/** The corners between a path's straight lines made round, with a radius of at most half of the shorter line. Curves are left as they are. */
public class CornerPathEffect extends PathEffect {
    private final float mRadius;
    public CornerPathEffect(float radius) { mRadius = radius; }

    @Override boolean meglerMake(Path src, Path dst, How how) {
        if (!(mRadius > 0) || src.n == 0) return false;
        float[] s = megler.Gfx.pathSegments(src.ops, src.n);
        for (int i = 0; i < s.length;) i = contour(s, i, dst);
        return true;
    }

    /* From a to b: the step from a that its corner is rounded within; true where a straight piece is left between the two corners'. */
    private boolean step(float ax, float ay, float bx, float by, float[] step) {
        float dx = bx - ax, dy = by - ay, length = (float) Math.hypot(dx, dy);
        boolean left = length > mRadius * 2;
        float k = left ? mRadius / length : 0.5f;
        step[0] = dx * k; step[1] = dy * k;
        return left;
    }

    /* One contour from s[at] (its move first), rounded, onto dst; where the next one begins. */
    private int contour(float[] s, int at, Path dst) {
        int end = at + 3;
        boolean closed = false;
        while (end < s.length && !closed && s[end] != 0) {
            closed = s[end] == 4;
            end += s[end] == 1 ? 3 : s[end] == 2 ? 5 : s[end] == 3 ? 7 : 1;
        }
        float sx = s[at + 1], sy = s[at + 2], x = sx, y = sy;
        float[] step = new float[2];
        float firstX = 0, firstY = 0;          /* the first line's step, where a closed contour's last corner ends */
        boolean begun = !closed, first = true, line = false;
        if (begun) dst.moveTo(x, y);
        for (int i = at + 3; i < end; ) {
            int verb = (int) s[i];
            if (verb == 1 || verb == 4 && (x != sx || y != sy)) {
                float ex = verb == 1 ? s[i + 1] : sx, ey = verb == 1 ? s[i + 2] : sy;
                boolean straight = step(x, y, ex, ey, step);
                if (begun) dst.quadTo(x, y, x + step[0], y + step[1]);
                else dst.moveTo(x + step[0], y + step[1]);
                begun = true;
                if (first) { firstX = step[0]; firstY = step[1]; }
                if (straight) dst.lineTo(ex - step[0], ey - step[1]);
                x = ex; y = ey;
                line = true;
            } else if (verb == 2 || verb == 3) {
                if (!begun) dst.moveTo(x, y);
                begun = true;
                if (verb == 2) dst.quadTo(s[i + 1], s[i + 2], s[i + 3], s[i + 4]);
                else dst.cubicTo(s[i + 1], s[i + 2], s[i + 3], s[i + 4], s[i + 5], s[i + 6]);
                x = s[i + (verb == 2 ? 3 : 5)]; y = s[i + (verb == 2 ? 4 : 6)];
                firstX = firstY = 0;
                line = false;
            }
            first = false;
            if (verb == 4) {
                if (firstX != 0 || firstY != 0) dst.quadTo(x, y, x + firstX, y + firstY);
                if (begun) dst.close();
            }
            i += verb == 1 ? 3 : verb == 2 ? 5 : verb == 3 ? 7 : 1;
        }
        if (!closed && line) dst.lineTo(x, y);
        return end;
    }
}

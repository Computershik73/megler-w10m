package android.graphics;

/**
 * What a stroke of a path covers, as a path to fill by winding (Paint.getFillPath): for each contour the line half the width to its left all
 * along it and, back, the one to its right, joined at the corners and closed by the caps; two loops where the contour is closed. Curves
 * are offset in pieces that turn by no more than a sixteenth of a turn, each by a quadratic curve.
 */
final class PathStroker {
    private static final double TURN = Math.PI / 8;
    private final float mHalf, mMiter;
    private final Paint.Cap mCap;
    private final Paint.Join mJoin;
    private final Path mOut;
    /* The right side of the contour being stroked, from its start on, which is put onto the outline backwards: x y of its start, then for
       each piece the control point (NaN: a line) and the end. */
    private float[] mBack = new float[64];
    private int mBacks;
    private boolean mBegun;
    private double mStartX, mStartY, mFirstX, mFirstY;      /* the contour's start, its first direction */
    private double mAtX, mAtY, mDirX, mDirY;                /* where it is now and its direction there */

    PathStroker(float width, Paint.Cap cap, Paint.Join join, float miter, Path out) {
        mHalf = width / 2; mCap = cap; mJoin = join; mMiter = miter; mOut = out;
    }

    void stroke(Path src) {
        float[] s = megler.Gfx.pathSegments(src.ops, src.n);
        float x = 0, y = 0, sx = 0, sy = 0;
        boolean dot = false;            /* a contour of no length: caps alone are drawn of it */
        for (int i = 0; i < s.length; ) {
            int verb = (int) s[i++];
            if (verb == 0) {
                end(false, dot, x, y);
                sx = x = s[i]; sy = y = s[i + 1];
                dot = false;
                i += 2;
            } else if (verb == 1) {
                if (s[i] == x && s[i + 1] == y) dot |= !mBegun; else line(x, y, s[i], s[i + 1]);
                x = s[i]; y = s[i + 1];
                i += 2;
            } else if (verb == 2 || verb == 3) {
                int n = verb == 2 ? 6 : 8;
                double[] c = new double[n];
                c[0] = x; c[1] = y;
                boolean still = true;
                for (int k = 2; k < n; k++) { c[k] = s[i + k - 2]; still &= c[k] == c[k & 1]; }
                if (still) dot |= !mBegun; else curve(c, 0);
                i += n - 2;
                x = s[i - 2]; y = s[i - 1];
            } else {
                if (x != sx || y != sy) line(x, y, sx, sy);
                end(true, dot, sx, sy);
                x = sx; y = sy;
                dot = false;
            }
        }
        end(false, dot, x, y);
    }

    private void line(double x0, double y0, double x1, double y1) {
        double dx = x1 - x0, dy = y1 - y0, length = Math.hypot(dx, dy);
        if (!(length > 0)) return;
        dx /= length; dy /= length;
        turn(x0, y0, dx, dy);
        left(Double.NaN, 0, x1, y1, dx, dy);
        right(Double.NaN, 0, x1, y1, dx, dy);
        mAtX = x1; mAtY = y1;
    }

    private void curve(double[] c, int depth) {
        double[] a = new double[2], b = new double[2];
        if (!direction(c, true, a) || !direction(c, false, b)) return;
        double turned = Math.abs(Math.atan2(a[0] * b[1] - a[1] * b[0], a[0] * b[0] + a[1] * b[1]));
        /* (A cubic's ends may point the same way with a bend between them: once cut, its halves tell.) */
        if (depth < 12 && (turned > TURN || depth == 0 && c.length == 8)) {
            double[] one = new double[c.length], two = new double[c.length];
            halve(c, one, two);
            curve(one, depth + 1);
            curve(two, depth + 1);
            return;
        }
        int e = c.length - 2;
        turn(c[0], c[1], a[0], a[1]);
        /* The offset curve's control point is where its ends' tangents meet: along the first one from its start by the half width's share. */
        double cross = a[0] * b[1] - a[1] * b[0];
        for (int side = 1; side >= -1; side -= 2) {
            double h = mHalf * side, x0 = c[0] + a[1] * h, y0 = c[1] - a[0] * h, x1 = c[e] + b[1] * h, y1 = c[e + 1] - b[0] * h, cx = Double.NaN, cy = 0;
            if (Math.abs(cross) > 1e-9) {
                double t = ((x1 - x0) * b[1] - (y1 - y0) * b[0]) / cross;
                if (t > 0) { cx = x0 + a[0] * t; cy = y0 + a[1] * t; }
            }
            if (side > 0) left(cx, cy, c[e], c[e + 1], b[0], b[1]); else right(cx, cy, c[e], c[e + 1], b[0], b[1]);
        }
        mDirX = b[0]; mDirY = b[1];
        mAtX = c[e]; mAtY = c[e + 1];
    }

    /* The curve's direction at its start or its end: towards the first of its points that is another one. */
    private static boolean direction(double[] c, boolean start, double[] out) {
        int n = c.length / 2;
        for (int k = 1; k < n; k++) {
            double dx = start ? c[2 * k] - c[0] : c[2 * n - 2] - c[2 * (n - 1 - k)], dy = start ? c[2 * k + 1] - c[1] : c[2 * n - 1] - c[2 * (n - 1 - k) + 1];
            double length = Math.hypot(dx, dy);
            if (length > 1e-9) { out[0] = dx / length; out[1] = dy / length; return true; }
        }
        return false;
    }

    private static void halve(double[] c, double[] one, double[] two) {
        int n = c.length / 2;
        double[] p = c.clone();
        for (int level = 0; level < n; level++) {
            one[2 * level] = p[0]; one[2 * level + 1] = p[1];
            two[2 * (n - 1 - level)] = p[2 * (n - 1 - level)]; two[2 * (n - 1 - level) + 1] = p[2 * (n - 1 - level) + 1];
            for (int k = 0; k + 1 < n - level; k++) {
                p[2 * k] = (p[2 * k] + p[2 * k + 2]) / 2;
                p[2 * k + 1] = (p[2 * k + 1] + p[2 * k + 3]) / 2;
            }
        }
    }

    /* At a piece's start: the contour begins there, or the piece before is joined to it. */
    private void turn(double x, double y, double dx, double dy) {
        if (!mBegun) {
            mBegun = true;
            mStartX = x; mStartY = y; mFirstX = dx; mFirstY = dy;
            mOut.moveTo((float) (x + dy * mHalf), (float) (y - dx * mHalf));
            mBacks = 0;
            back((float) (x - dy * mHalf), (float) (y + dx * mHalf));
        } else {
            join(x, y, mDirX, mDirY, dx, dy);
        }
        mDirX = dx; mDirY = dy;
    }

    /* From direction a to direction b at x, y: the outer side goes round by the join, the inner one by the corner itself. */
    private void join(double x, double y, double ax, double ay, double bx, double by) {
        double cross = ax * by - ay * bx, dot = ax * bx + ay * by;
        if (Math.abs(cross) < 1e-6 && dot > 0) return;
        double side = cross > 0 ? 1 : -1;           /* turning right (y goes down): the left side is the outer one */
        double h = mHalf * side, ox = x + by * h, oy = y - bx * h;
        if (mJoin == Paint.Join.ROUND) {
            arc(x, y, ax, ay, bx, by, side);
        } else if (mJoin == Paint.Join.MITER) {
            double half = Math.sqrt(Math.max(0, (1 + dot) / 2));        /* the cosine of half the turn = the miter's length, inverted */
            if (half > 0 && 1 / half <= mMiter) {
                double k = mHalf / half, mx = ax + bx, my = ay + by, length = Math.hypot(mx, my);
                point(side > 0, x + my / length * k * side, y - mx / length * k * side);
            }
        }
        point(side > 0, ox, oy);
        point(side < 0, x, y);
        point(side < 0, x - by * h, y + bx * h);
    }

    /* Round x, y at half the width from beside direction a to beside direction b, on that side: pieces of a sixteenth of a turn. */
    private void arc(double x, double y, double ax, double ay, double bx, double by, double side) {
        double from = Math.atan2(-ax * side, ay * side), by2 = Math.atan2(ax * by - ay * bx, ax * bx + ay * by);
        if (Math.abs(by2) < 1e-9) by2 = Math.PI * side;
        if (Math.abs(ax * by - ay * bx) < 1e-6 && ax * bx + ay * by < 0) by2 = Math.PI * side;
        int n = Math.max(1, (int) Math.ceil(Math.abs(by2) / TURN));
        double step = by2 / n, reach = mHalf / Math.cos(step / 2);
        for (int i = 0; i < n; i++) {
            double mid = from + (i + 0.5) * step, to = from + (i + 1) * step;
            float cx = (float) (x + Math.cos(mid) * reach), cy = (float) (y + Math.sin(mid) * reach);
            float ex = (float) (x + Math.cos(to) * mHalf), ey = (float) (y + Math.sin(to) * mHalf);
            if (side > 0) mOut.quadTo(cx, cy, ex, ey); else back(cx, cy, ex, ey);
        }
    }

    private void point(boolean left, double x, double y) {
        if (left) mOut.lineTo((float) x, (float) y); else back(Float.NaN, 0, (float) x, (float) y);
    }
    private void left(double cx, double cy, double x, double y, double dx, double dy) {
        float ex = (float) (x + dy * mHalf), ey = (float) (y - dx * mHalf);
        if (cx != cx) mOut.lineTo(ex, ey); else mOut.quadTo((float) cx, (float) cy, ex, ey);
    }
    private void right(double cx, double cy, double x, double y, double dx, double dy) {
        back((float) cx, (float) cy, (float) (x - dy * mHalf), (float) (y + dx * mHalf));
    }
    private void back(float... v) {
        if (mBacks + v.length > mBack.length) mBack = java.util.Arrays.copyOf(mBack, mBack.length * 2);
        for (float f : v) mBack[mBacks++] = f;
    }

    /* The contour is over: closed, its last corner joined and its two sides made loops; or its ends capped and the right side led back. */
    private void end(boolean closed, boolean dot, float x, float y) {
        if (!mBegun) {
            if (!dot || mCap == Paint.Cap.BUTT) return;
            if (mCap == Paint.Cap.ROUND) mOut.addCircle(x, y, mHalf, Path.Direction.CW);
            else mOut.addRect(x - mHalf, y - mHalf, x + mHalf, y + mHalf, Path.Direction.CW);
            return;
        }
        if (closed) {
            join(mStartX, mStartY, mDirX, mDirY, mFirstX, mFirstY);
            mOut.close();
            mOut.moveTo(mBack[mBacks - 2], mBack[mBacks - 1]);
        } else {
            cap(mAtX, mAtY, mDirX, mDirY, mBack[mBacks - 2], mBack[mBacks - 1]);
        }
        for (int i = mBacks - 4; i >= 2; i -= 4) {
            float ex = mBack[i - 2], ey = mBack[i - 1];
            if (mBack[i] != mBack[i]) mOut.lineTo(ex, ey); else mOut.quadTo(mBack[i], mBack[i + 1], ex, ey);
        }
        if (!closed) cap(mStartX, mStartY, -mFirstX, -mFirstY, Float.NaN, 0);
        mOut.close();
        mBegun = false;
    }

    /* At an end, going on in direction d: from the left side round to the right one, at (toX, toY) (NaN: where the outline is closed). */
    private void cap(double x, double y, double dx, double dy, float toX, float toY) {
        if (mCap == Paint.Cap.ROUND) {
            arc(x, y, dx, dy, -dx, -dy, 1);
            return;
        }
        if (mCap == Paint.Cap.SQUARE) {
            mOut.lineTo((float) (x + (dy + dx) * mHalf), (float) (y + (dy - dx) * mHalf));
            mOut.lineTo((float) (x + (dx - dy) * mHalf), (float) (y + (dx + dy) * mHalf));
        }
        if (toX == toX) mOut.lineTo(toX, toY);
    }
}

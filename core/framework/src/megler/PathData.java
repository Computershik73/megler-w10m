package megler;

import android.graphics.Path;
import java.util.Arrays;

/**
 * SVG path data ("M10,10 L20,20 z", as vector drawables have it): its commands and their numbers, and the Path they draw. Two of
 * the same commands may be gone between, number by number: so one shape turns into another.
 */
public final class PathData {
    private char[] mVerbs = new char[16];
    private int[] mCounts = new int[16];
    private float[] mNumbers = new float[64];
    private int mVerbCount, mNumberCount;

    private PathData() {}
    public PathData(String d) { read(d); }
    public static Path parse(String d) { return d == null ? new Path() : new PathData(d).path(); }

    /* How many numbers a command takes at a time. */
    private static int numbers(char lower) {
        switch (lower) {
        case 'm': case 'l': case 't': return 2;
        case 'h': case 'v': return 1;
        case 'c': return 6;
        case 's': case 'q': return 4;
        case 'a': return 7;
        default: return 0;
        }
    }
    private void read(String d) {
        int n = d.length(), i = 0, need = 0;
        while (i < n) {
            char c = d.charAt(i);
            if (c <= ' ' || c == ',') { i++; continue; }
            if ((c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') && c != 'e' && c != 'E') {
                if (mVerbCount == mVerbs.length) { mVerbs = Arrays.copyOf(mVerbs, 2 * mVerbCount); mCounts = Arrays.copyOf(mCounts, 2 * mVerbCount); }
                mVerbs[mVerbCount++] = c;
                need = numbers(Character.toLowerCase(c));
                i++;
                continue;
            }
            int began = i;
            if (need == 0) { i++; continue; }
            if (mNumberCount + need > mNumbers.length) mNumbers = Arrays.copyOf(mNumbers, 2 * mNumbers.length);
            for (int k = 0; k < need; k++) {
                while (i < n && ((c = d.charAt(i)) <= ' ' || c == ',')) i++;
                float f = 0;
                if (need == 7 && (k == 3 || k == 4) && i < n && (d.charAt(i) == '0' || d.charAt(i) == '1')) f = d.charAt(i++) - '0';       /* an arc's flags may stand close together */
                else {
                    int end = end(d, i);
                    f = number(d, i, end);
                    i = end;
                }
                mNumbers[mNumberCount++] = f;
            }
            mCounts[mVerbCount - 1] += need;
            if (i == began) i++;                /* nothing that can be read */
        }
    }
    private static int end(String d, int i) {
        int n = d.length();
        boolean dot = false, exponent = false;
        if (i < n && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++;
        for (; i < n; i++) {
            char c = d.charAt(i);
            if (c >= '0' && c <= '9') continue;
            if (c == '.' && !dot && !exponent) dot = true;
            else if ((c == 'e' || c == 'E') && !exponent) { exponent = true; if (i + 1 < n && (d.charAt(i + 1) == '-' || d.charAt(i + 1) == '+')) i++; }
            else break;
        }
        return i;
    }
    private static final double[] TENS = { 1, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12, 1e13, 1e14, 1e15 };
    /* (An app's icons are thousands of short numbers: those are read without a string and a parser for each.) */
    private static float number(String d, int from, int to) {
        long digits = 0;
        int count = 0, behind = -1, i = from;
        boolean minus = i < to && d.charAt(i) == '-';
        if (i < to && (minus || d.charAt(i) == '+')) i++;
        for (; i < to; i++) {
            char c = d.charAt(i);
            if (c == '.') { behind = 0; continue; }
            if (c < '0' || c > '9' || count == 15) break;
            digits = 10 * digits + (c - '0');
            if (digits != 0) count++;
            if (behind >= 0 && ++behind == 15) { i++; break; }
        }
        if (i < to) try { return Float.parseFloat(d.substring(from, to)); } catch (NumberFormatException e) { return 0; }
        float f = (float) (behind > 0 ? digits / TENS[behind] : digits);
        return minus ? -f : f;
    }

    public boolean canMorph(PathData to) {
        if (mVerbCount != to.mVerbCount) return false;
        for (int i = 0; i < mVerbCount; i++) if (mVerbs[i] != to.mVerbs[i] || mCounts[i] != to.mCounts[i]) return false;
        return true;
    }
    /** What is a fraction of the way from one to the other, in `into` (null: a new one). */
    public static PathData between(PathData into, PathData from, PathData to, float fraction) {
        if (!from.canMorph(to)) throw new IllegalArgumentException("Can't interpolate between two incompatible pathData");
        if (into == null) into = new PathData();
        int n = from.mNumberCount;
        into.mVerbs = from.mVerbs;              /* (never changed once read) */
        into.mCounts = from.mCounts;
        into.mVerbCount = from.mVerbCount;
        into.mNumberCount = n;
        if (into.mNumbers.length < n) into.mNumbers = new float[n];
        for (int i = 0; i < n; i++) into.mNumbers[i] = from.mNumbers[i] * (1 - fraction) + to.mNumbers[i] * fraction;
        return into;
    }

    public Path path() {
        Path p = new Path();
        float[] a = mNumbers;
        float cx = 0, cy = 0, sx = 0, sy = 0, lcx = 0, lcy = 0;   /* current point, subpath start, last control point */
        char last = 0;
        for (int v = 0, k = 0; v < mVerbCount; v++) {
            char cmd = Character.toLowerCase(mVerbs[v]);
            boolean rel = mVerbs[v] == cmd;
            if (cmd == 'z') { p.close(); cx = sx; cy = sy; last = cmd; continue; }
            int need = numbers(cmd);
            for (int end = k + mCounts[v]; k < end; k += need, last = cmd) {
                float ox = rel ? cx : 0, oy = rel ? cy : 0;
                switch (cmd) {
                case 'm':
                    cx = a[k] + ox; cy = a[k + 1] + oy;
                    if (k + mCounts[v] == end) { p.moveTo(cx, cy); sx = cx; sy = cy; } else p.lineTo(cx, cy);        /* a move's further points are lines */
                    break;
                case 'l': cx = a[k] + ox; cy = a[k + 1] + oy; p.lineTo(cx, cy); break;
                case 'h': cx = a[k] + ox; p.lineTo(cx, cy); break;
                case 'v': cy = a[k] + oy; p.lineTo(cx, cy); break;
                case 'c': case 's': {
                    float x = cx, y = cy;
                    int at = k;
                    if (cmd == 'c') { x = a[at++] + ox; y = a[at++] + oy; }
                    else if (last == 'c' || last == 's') { x = 2 * cx - lcx; y = 2 * cy - lcy; }
                    lcx = a[at] + ox; lcy = a[at + 1] + oy; cx = a[at + 2] + ox; cy = a[at + 3] + oy;
                    p.cubicTo(x, y, lcx, lcy, cx, cy);
                    break;
                }
                case 'q': case 't': {
                    int at = k;
                    if (cmd == 'q') { lcx = a[at++] + ox; lcy = a[at++] + oy; }
                    else if (last == 'q' || last == 't') { lcx = 2 * cx - lcx; lcy = 2 * cy - lcy; }
                    else { lcx = cx; lcy = cy; }
                    cx = a[at] + ox; cy = a[at + 1] + oy;
                    p.quadTo(lcx, lcy, cx, cy);
                    break;
                }
                case 'a': {
                    float x = a[k + 5] + ox, y = a[k + 6] + oy;
                    arc(p, cx, cy, x, y, a[k], a[k + 1], a[k + 2], a[k + 3] != 0, a[k + 4] != 0);
                    cx = x; cy = y;
                    break;
                }
                }
            }
        }
        return p;
    }
    /** An SVG elliptical arc as cubic Beziers. */
    private static void arc(Path p, float x0, float y0, float x1, float y1, float a, float b, float theta, boolean large, boolean sweep) {
        if (x0 == x1 && y0 == y1) return;
        if (a == 0 || b == 0) { p.lineTo(x1, y1); return; }
        double th = Math.toRadians(theta), cos = Math.cos(th), sin = Math.sin(th);
        double x0p = (x0 * cos + y0 * sin) / a, y0p = (-x0 * sin + y0 * cos) / b, x1p = (x1 * cos + y1 * sin) / a, y1p = (-x1 * sin + y1 * cos) / b;
        double dx = x0p - x1p, dy = y0p - y1p, xm = (x0p + x1p) / 2, ym = (y0p + y1p) / 2, dsq = dx * dx + dy * dy;
        if (dsq == 0) return;
        double disc = 1.0 / dsq - 1.0 / 4.0;
        if (disc < 0) { float adj = (float) (Math.sqrt(dsq) / 1.99999); arc(p, x0, y0, x1, y1, a * adj, b * adj, theta, large, sweep); return; }
        double s = Math.sqrt(disc), sdx = s * dx, sdy = s * dy, cx, cy;
        if (large == sweep) { cx = xm - sdy; cy = ym + sdx; } else { cx = xm + sdy; cy = ym - sdx; }
        double e0 = Math.atan2(y0p - cy, x0p - cx), e1 = Math.atan2(y1p - cy, x1p - cx), sw = e1 - e0;
        if (sweep != (sw >= 0)) sw += sw > 0 ? -2 * Math.PI : 2 * Math.PI;
        cx *= a; cy *= b;
        double tcx = cx;
        cx = cx * cos - cy * sin; cy = tcx * sin + cy * cos;
        int segs = (int) Math.ceil(Math.abs(sw * 4 / Math.PI));
        double eta1 = e0, cosT = cos, sinT = sin, cosE1 = Math.cos(eta1), sinE1 = Math.sin(eta1);
        double ep1x = -a * cosT * sinE1 - b * sinT * cosE1, ep1y = -a * sinT * sinE1 + b * cosT * cosE1;
        double ex = x0, ey = y0, delta = sw / segs;
        for (int i = 0; i < segs; i++) {
            double eta2 = eta1 + delta, sinE2 = Math.sin(eta2), cosE2 = Math.cos(eta2);
            double e2x = cx + a * cosT * cosE2 - b * sinT * sinE2, e2y = cy + a * sinT * cosE2 + b * cosT * sinE2;
            double ep2x = -a * cosT * sinE2 - b * sinT * cosE2, ep2y = -a * sinT * sinE2 + b * cosT * cosE2;
            double tanD = Math.tan((eta2 - eta1) / 2), alpha = Math.sin(eta2 - eta1) * (Math.sqrt(4 + 3 * tanD * tanD) - 1) / 3;
            p.cubicTo((float) (ex + alpha * ep1x), (float) (ey + alpha * ep1y), (float) (e2x - alpha * ep2x), (float) (e2y - alpha * ep2y), (float) e2x, (float) e2y);
            eta1 = eta2; ex = e2x; ey = e2y; ep1x = ep2x; ep1y = ep2y;
        }
    }
}

package android.graphics;

/**
 * An area made of whole pixels, kept as Skia keeps it: bands from the top down, each with the runs of pixels it has from the left to the
 * right. (It was its bounds alone: the shape of a chart's slice answered for its whole rectangle, and what one area leaves of another was
 * that other's bounds.)
 */
public class Region implements android.os.Parcelable {
    public enum Op {
        DIFFERENCE(0), INTERSECT(1), UNION(2), XOR(3), REVERSE_DIFFERENCE(4), REPLACE(5);
        Op(int nativeInt) { this.nativeInt = nativeInt; }
        public final int nativeInt;
    }
    private static final int[] NONE = {};
    /* For each band its top, its bottom, how many runs it has, and each one's left and right. No band and no run is empty, no run touches the
       next one, and no band the next one with the same runs: one area is always the same numbers. An array is never changed once it is here. */
    private int[] mBands = NONE;
    private final Rect mBounds = new Rect();

    public Region() {}
    public Region(Rect r) { become(rect(r.left, r.top, r.right, r.bottom)); } // no set(): a subclass's is not called, as on Android
    public Region(int left, int top, int right, int bottom) { become(rect(left, top, right, bottom)); }
    public Region(Region region) { become(region.mBands); }

    int[] meglerBands() { return mBands; }
    private static int[] rect(int l, int t, int r, int b) { return l < r && t < b ? new int[] { t, b, 1, l, r } : NONE; }
    private boolean become(int[] bands) {
        mBands = bands;
        if (bands.length == 0) { mBounds.setEmpty(); return false; }
        int l = Integer.MAX_VALUE, r = Integer.MIN_VALUE, bottom = 0;
        for (int i = 0; i < bands.length; i += 3 + 2 * bands[i + 2]) {
            l = Math.min(l, bands[i + 3]);
            r = Math.max(r, bands[i + 2 + 2 * bands[i + 2]]);
            bottom = bands[i + 1];
        }
        mBounds.set(l, bands[0], r, bottom);
        return true;
    }

    public void setEmpty() { become(NONE); }
    public boolean set(Region region) { return become(region.mBands); }
    public boolean set(Rect r) { return become(rect(r.left, r.top, r.right, r.bottom)); }
    public boolean set(int left, int top, int right, int bottom) { return become(rect(left, top, right, bottom)); }
    public boolean isEmpty() { return mBands.length == 0; }
    public boolean isRect() { return mBands.length == 5; }
    public boolean isComplex() { return mBands.length > 5; }
    public Rect getBounds() { return new Rect(mBounds); }
    public boolean getBounds(Rect r) {
        if (r == null) throw new NullPointerException();
        r.set(mBounds);
        return mBands.length != 0;
    }
    public boolean contains(int x, int y) {
        if (!mBounds.contains(x, y)) return false;
        int[] b = mBands;
        for (int i = 0; i < b.length && b[i] <= y; i += 3 + 2 * b[i + 2]) {
            if (y >= b[i + 1]) continue;
            for (int k = i + 3, end = k + 2 * b[i + 2]; k < end && b[k] <= x; k += 2) if (x < b[k + 1]) return true;
            return false;
        }
        return false;
    }
    /** Whether this is one rectangle and the other is within it. */
    public boolean quickContains(Rect r) { return quickContains(r.left, r.top, r.right, r.bottom); }
    public boolean quickContains(int left, int top, int right, int bottom) { return isRect() && mBounds.contains(left, top, right, bottom); }
    /** Whether the bounds alone tell that the two have nothing in common. */
    public boolean quickReject(Rect r) { return quickReject(r.left, r.top, r.right, r.bottom); }
    public boolean quickReject(int left, int top, int right, int bottom) {
        return isEmpty() || left >= right || top >= bottom || !mBounds.intersects(left, top, right, bottom);
    }
    public boolean quickReject(Region region) { return isEmpty() || region.isEmpty() || !Rect.intersects(mBounds, region.mBounds); }

    public void translate(int dx, int dy) { translate(dx, dy, null); }
    public void translate(int dx, int dy, Region dst) {
        int[] b = mBands.clone();
        for (int i = 0; i < b.length; ) {
            b[i++] += dy; b[i++] += dy;
            for (int n = 2 * b[i++]; n > 0; n--) b[i++] += dx;
        }
        (dst != null ? dst : this).become(b);
    }
    public void scale(float scale) { scale(scale, null); }
    public void scale(float scale, Region dst) {
        int[] all = NONE;
        Rect r = new Rect();
        for (RegionIterator i = new RegionIterator(this); i.next(r); )
            all = combine(all, rect(Math.round(r.left * scale), Math.round(r.top * scale), Math.round(r.right * scale), Math.round(r.bottom * scale)), Op.UNION);
        (dst != null ? dst : this).become(all);
    }

    // ---- one area and another
    public final boolean union(Rect r) { return op(r, Op.UNION); }
    public boolean op(Rect r, Op op) { return op(r.left, r.top, r.right, r.bottom, op); }
    public boolean op(int left, int top, int right, int bottom, Op op) { return become(combine(mBands, rect(left, top, right, bottom), op)); }
    public boolean op(Region region, Op op) { return become(combine(mBands, region.mBands, op)); }
    public boolean op(Rect rect, Region region, Op op) { return become(combine(rect(rect.left, rect.top, rect.right, rect.bottom), region.mBands, op)); }
    public boolean op(Region region1, Region region2, Op op) { return become(combine(region1.mBands, region2.mBands, op)); }

    private static final class Bands {
        int[] v;
        int n, last = -1;       /* last: where the band before the one being written begins */
        Bands(int size) { v = new int[Math.max(16, size)]; }
        void put(int x) {
            if (n == v.length) v = java.util.Arrays.copyOf(v, n * 2);
            v[n++] = x;
        }
        int begin(int top, int bottom) { int at = n; put(top); put(bottom); put(0); return at; }
        /* The band's runs are written: it goes if it has none, and makes the one before longer if that ends where it begins with the same runs. */
        void end(int at) {
            int count = (n - at - 3) / 2;
            v[at + 2] = count;
            if (count == 0) { n = at; return; }
            if (last >= 0 && v[last + 1] == v[at] && v[last + 2] == count) {
                int k = 3;
                while (k < 3 + 2 * count && v[last + k] == v[at + k]) k++;
                if (k == 3 + 2 * count) { v[last + 1] = v[at + 1]; n = at; return; }
            }
            last = at;
        }
        int[] done() { return n == 0 ? NONE : java.util.Arrays.copyOf(v, n); }
    }

    private static boolean in(Op op, boolean a, boolean b) {
        switch (op) {
        case DIFFERENCE: return a && !b;
        case INTERSECT: return a && b;
        case UNION: return a || b;
        case XOR: return a != b;
        case REVERSE_DIFFERENCE: return b && !a;
        default: return b;
        }
    }

    private static int[] combine(int[] a, int[] b, Op op) {
        Bands out = new Bands(a.length + b.length);
        int i = 0, j = 0, y = Integer.MIN_VALUE;
        while (i < a.length || j < b.length) {
            int at = i < a.length ? Math.max(y, a[i]) : Integer.MAX_VALUE, bt = j < b.length ? Math.max(y, b[j]) : Integer.MAX_VALUE;
            y = Math.min(at, bt);
            boolean inA = at == y && i < a.length, inB = bt == y && j < b.length;
            int bottom = Math.min(inA ? a[i + 1] : at, inB ? b[j + 1] : bt), band = out.begin(y, bottom);
            int p = i + 3, pe = inA ? p + 2 * a[i + 2] : p, q = j + 3, qe = inB ? q + 2 * b[j + 2] : q;
            boolean ina = false, inb = false, was = false;
            while (p < pe || q < qe) {
                int x = Math.min(p < pe ? a[p] : Integer.MAX_VALUE, q < qe ? b[q] : Integer.MAX_VALUE);
                if (p < pe && a[p] == x) { ina = !ina; p++; }
                if (q < qe && b[q] == x) { inb = !inb; q++; }
                boolean now = in(op, ina, inb);
                if (now != was) out.put(x);
                was = now;
            }
            out.end(band);
            y = bottom;
            if (inA && a[i + 1] <= y) i += 3 + 2 * a[i + 2];
            if (inB && b[j + 1] <= y) j += 3 + 2 * b[j + 2];
        }
        return out.done();
    }

    // ---- paths
    /** The pixels of clip whose centres are within the path. */
    public boolean setPath(Path path, Region clip) {
        int[] within = fill(path, clip.mBounds);
        return become(combine(clip.mBands, within, path.isInverseFillType() ? Op.DIFFERENCE : Op.INTERSECT));
    }

    private static int[] fill(Path path, Rect clip) {
        if (path.n == 0 || clip.isEmpty()) return NONE;
        float[] e = edges(megler.Gfx.pathSegments(path.ops, path.n));     /* x and y at the top, x and y at the bottom, and its way */
        int n = e.length / 5;
        Integer[] byTop = new Integer[n];
        float top = Float.MAX_VALUE, bottom = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            byTop[i] = i;
            top = Math.min(top, e[5 * i + 1]);
            bottom = Math.max(bottom, e[5 * i + 3]);
        }
        java.util.Arrays.sort(byTop, (x, y) -> Float.compare(e[5 * x + 1], e[5 * y + 1]));
        boolean odd = path.getFillType() == Path.FillType.EVEN_ODD || path.getFillType() == Path.FillType.INVERSE_EVEN_ODD;
        Bands out = new Bands(64);
        int[] now = new int[Math.max(4, n)];       /* the edges the row crosses */
        double[] at = new double[Math.max(4, n)];
        int[] way = new int[Math.max(4, n)];
        int next = 0, active = 0;
        for (int y = Math.max(clip.top, (int) Math.floor(top)), end = Math.min(clip.bottom, (int) Math.ceil(bottom)); y < end; y++) {
            double middle = y + 0.5;
            while (next < n && e[5 * byTop[next] + 1] <= middle) now[active++] = byTop[next++];
            int kept = 0, crossed = 0;
            for (int i = 0; i < active; i++) {
                int k = 5 * now[i];
                if (e[k + 3] <= middle) continue;
                now[kept++] = now[i];
                double x = e[k] + (middle - e[k + 1]) * ((double) e[k + 2] - e[k]) / ((double) e[k + 3] - e[k + 1]);
                int j = crossed++;
                for (; j > 0 && at[j - 1] > x; j--) { at[j] = at[j - 1]; way[j] = way[j - 1]; }
                at[j] = x;
                way[j] = (int) e[k + 4];
            }
            active = kept;
            if (crossed == 0) continue;
            int band = out.begin(y, y + 1), winding = 0;
            for (int i = 0; i + 1 < crossed; i++) {
                winding += way[i];
                if (odd ? (i & 1) != 0 : winding == 0) continue;
                /* (A pixel is within when its centre is: from the first centre at or after the one edge to the last before the other.) */
                int l = Math.max(clip.left, (int) Math.ceil(at[i] - 0.5)), r = Math.min(clip.right, (int) Math.ceil(at[i + 1] - 0.5));
                if (l >= r) continue;
                if (out.n > band + 3 && out.v[out.n - 1] >= l) out.v[out.n - 1] = Math.max(r, out.v[out.n - 1]);
                else { out.put(l); out.put(r); }
            }
            out.end(band);
        }
        return out.done();
    }

    /* The path's lines, its curves cut into short ones, every figure closed; those that go level are left out. */
    private static float[] edges(float[] s) {
        float[][] out = { new float[64] };
        int[] n = { 0 };
        float x = 0, y = 0, sx = 0, sy = 0;
        for (int i = 0; i < s.length; ) {
            int verb = (int) s[i++], count = verb == 2 ? 4 : verb == 3 ? 6 : verb == 4 ? 0 : 2;
            if (verb == 0 || verb == 4) {
                edge(out, n, x, y, sx, sy);
                if (verb == 0) { sx = s[i]; sy = s[i + 1]; }
                x = sx; y = sy;
            } else {
                float ex = s[i + count - 2], ey = s[i + count - 1];
                if (count > 2) {
                    float reach = 0, px = x, py = y;
                    for (int k = 0; k < count; k += 2) { reach += Math.abs(s[i + k] - px) + Math.abs(s[i + k + 1] - py); px = s[i + k]; py = s[i + k + 1]; }
                    int steps = Math.max(4, Math.min(128, (int) Math.sqrt(reach * 4)));
                    float fx = x, fy = y;
                    for (int k = 1; k < steps; k++) {
                        float t = (float) k / steps, u = 1 - t, qx, qy;
                        if (count == 4) {
                            qx = u * u * x + 2 * u * t * s[i] + t * t * ex;
                            qy = u * u * y + 2 * u * t * s[i + 1] + t * t * ey;
                        } else {
                            qx = u * u * u * x + 3 * u * u * t * s[i] + 3 * u * t * t * s[i + 2] + t * t * t * ex;
                            qy = u * u * u * y + 3 * u * u * t * s[i + 1] + 3 * u * t * t * s[i + 3] + t * t * t * ey;
                        }
                        edge(out, n, fx, fy, qx, qy);
                        fx = qx; fy = qy;
                    }
                    edge(out, n, fx, fy, ex, ey);
                } else {
                    edge(out, n, x, y, ex, ey);
                }
                x = ex; y = ey;
            }
            i += count;
        }
        edge(out, n, x, y, sx, sy);
        return java.util.Arrays.copyOf(out[0], n[0]);
    }
    private static void edge(float[][] out, int[] n, float x0, float y0, float x1, float y1) {
        if (y0 == y1 || x0 != x0 || y0 != y0 || x1 != x1 || y1 != y1) return;
        int at = n[0];
        if (at + 5 > out[0].length) out[0] = java.util.Arrays.copyOf(out[0], at * 2);
        float[] v = out[0];
        boolean down = y1 > y0;
        v[at] = down ? x0 : x1; v[at + 1] = down ? y0 : y1;
        v[at + 2] = down ? x1 : x0; v[at + 3] = down ? y1 : y0;
        v[at + 4] = down ? 1 : -1;
        n[0] = at + 5;
    }

    /*
     * The region's outline as a path; an empty path for an empty region, never null. Messenger's call screen makes its shape
     * from getBoundaryPath() and ended on its null ("INVOKE_RETURN must not be null" in a Kotlin check, Megler 758, Lumia 930), as
     * the rest of these answered nothing where Android answers.
     */
    public Path getBoundaryPath() { Path p = new Path(); getBoundaryPath(p); return p; }
    public boolean getBoundaryPath(Path path) {
        path.reset();
        if (isEmpty()) return false;
        if (isRect()) {
            path.addRect(mBounds.left, mBounds.top, mBounds.right, mBounds.bottom, Path.Direction.CW);
            return true;
        }
        /*
         * Every run has a side that goes up at its left and one that goes down at its right. On each line between two bands the sides that end
         * there and those that begin there, sorted, are the ends of the stretches where one band has pixels and the other has not: the
         * outline goes along each of these, from the side that ends on it to the one that begins. A side that ends where one of the same
         * way begins goes straight on.
         */
        int[] b = mBands;
        int runs = 0;
        for (int i = 0; i < b.length; i += 3 + 2 * b[i + 2]) runs += b[i + 2];
        int[] x = new int[2 * runs], from = new int[2 * runs], to = new int[2 * runs], next = new int[2 * runs];
        java.util.Arrays.fill(next, -1);
        int above = -1, aboveFirst = 0, first = 0;      /* the band above, its first side's number, and this one's */
        for (int i = 0; ; ) {
            boolean more = i < b.length;
            if (above >= 0 && (!more || b[i] != b[above + 1])) {
                meet(b, above, aboveFirst, -1, 0, next);
                above = -1;
            }
            if (!more) break;
            for (int k = 0; k < b[i + 2]; k++) {
                int left = first + 2 * k, right = left + 1;
                x[left] = b[i + 3 + 2 * k]; from[left] = b[i + 1]; to[left] = b[i];
                x[right] = b[i + 4 + 2 * k]; from[right] = b[i]; to[right] = b[i + 1];
            }
            meet(b, above, aboveFirst, i, first, next);
            above = i;
            aboveFirst = first;
            first += 2 * b[i + 2];
            i += 3 + 2 * b[i + 2];
        }
        boolean[] done = new boolean[2 * runs];
        for (int s = 0; s < 2 * runs; s++) {
            if (done[s]) continue;
            boolean begun = false;
            int side = s;
            do {
                done[side] = true;
                int then = next[side];
                if (!begun) path.moveTo(x[side], from[side]);
                begun = true;
                if (x[then] != x[side] || from[then] != to[side] || (to[then] > from[then]) != (to[side] > from[side])) {
                    path.lineTo(x[side], to[side]);
                    if (then != s) path.lineTo(x[then], from[then]);
                }
                side = then;
            } while (side != s);
            path.close();
        }
        return true;
    }
    /* The line between the band above and the one below it (either may be none, -1): which side goes on with which. */
    private static void meet(int[] b, int above, int aboveFirst, int below, int belowFirst, int[] next) {
        int n = above >= 0 ? 2 * b[above + 2] : 0, m = below >= 0 ? 2 * b[below + 2] : 0, i = 0, j = 0;
        int pending = -1;
        boolean pendingEnds = false;
        while (i < n || j < m) {
            int xa = i < n ? b[above + 3 + i] : Integer.MAX_VALUE, xb = j < m ? b[below + 3 + j] : Integer.MAX_VALUE;
            if (xa == xb && (i & 1) == (j & 1)) {
                /* The left sides go up from below to above, the right ones down. */
                if ((i & 1) == 0) next[belowFirst + j] = aboveFirst + i; else next[aboveFirst + i] = belowFirst + j;
                i++; j++;
                continue;
            }
            /* (Where the one ends just where the other begins, the end comes first: each stretch keeps its own two sides.) */
            boolean ofAbove = xa < xb || xa == xb && (i & 1) == 1;
            int side = ofAbove ? aboveFirst + i : belowFirst + j;
            boolean ends = ofAbove == ((ofAbove ? i : j) % 2 == 1);     /* above: its right side comes down to here; below: its left one goes up to here */
            if (ofAbove) i++; else j++;
            if (pending < 0) { pending = side; pendingEnds = ends; continue; }
            if (pendingEnds) next[pending] = side; else next[side] = pending;
            pending = -1;
        }
    }

    public static Region obtain() { return new Region(); }
    public static Region obtain(Region other) { return new Region(other); }
    public void recycle() {}
    @Override public String toString() {
        StringBuilder s = new StringBuilder("SkRegion(");
        Rect r = new Rect();
        for (RegionIterator i = new RegionIterator(this); i.next(r); ) s.append('(').append(r.left).append(',').append(r.top).append(',').append(r.right).append(',').append(r.bottom).append(')');
        return s.append(')').toString();
    }
    @Override public boolean equals(Object o) { return o instanceof Region && java.util.Arrays.equals(mBands, ((Region) o).mBands); }

    // ---- through a parcel: the bands
    public static final android.os.Parcelable.Creator<Region> CREATOR = new android.os.Parcelable.Creator<Region>() {
        @Override public Region createFromParcel(android.os.Parcel p) {
            Region r = new Region();
            int[] bands = p.createIntArray();
            if (bands != null) r.become(bands);
            return r;
        }
        @Override public Region[] newArray(int size) { return new Region[size]; }
    };
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel p, int flags) { p.writeIntArray(mBands); }
}

package android.graphics;
/** A nine-patch: stretchable regions from its chunk (res_png9 compiled form). */
public class NinePatch {
    private final Bitmap mBitmap;
    private final int[] xDivs, yDivs, mColors;
    private final String mSrcName;
    private Paint mPaint;
    public NinePatch(Bitmap b, byte[] chunk) { this(b, chunk, null); }
    public NinePatch(Bitmap b, byte[] chunk, String src) {
        mBitmap = b;
        mSrcName = src;
        int[][] d = parse(chunk);
        xDivs = d[0]; yDivs = d[1]; mColors = d[2];
    }
    public static boolean isNinePatchChunk(byte[] c) { return c != null && c.length >= 32 && c[0] != 0; }
    /** The serialized Res_png_9patch: wasDeserialized, numXDivs, numYDivs, numColors, 2 x int offsets, padding l r t b, color offset, then the divs and the colors. */
    private static int[][] parse(byte[] c) {
        if (c == null || c.length < 32) return new int[][] { new int[0], new int[0], new int[0] };
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(c).order(java.nio.ByteOrder.nativeOrder());
        int[][] d = { new int[c[1] & 255], new int[c[2] & 255], new int[c[3] & 255] };
        b.position(32);
        for (int[] a : d) for (int i = 0; i < a.length && b.remaining() >= 4; i++) a[i] = b.getInt();
        return d;
    }
    public Bitmap getBitmap() { return mBitmap; }
    public int getWidth() { return mBitmap.getWidth(); }
    public int getHeight() { return mBitmap.getHeight(); }
    public int getDensity() { return mBitmap.getDensity(); }
    public String getName() { return mSrcName; }
    public final boolean hasAlpha() { return mBitmap.hasAlpha(); }
    /** The paint it is drawn with where the call gives none. */
    public void setPaint(Paint p) { mPaint = p; }
    public Paint getPaint() { return mPaint; }
    public void draw(Canvas c, RectF dst) { c.drawPatch(this, dst, mPaint); }
    public void draw(Canvas c, Rect dst) { c.drawPatch(this, dst, mPaint); }
    public void draw(Canvas c, Rect dst, Paint p) { c.drawPatch(this, dst, p); }
    /* (Hidden on Android from 14 on, which apps built before call.) */
    public void draw(Canvas c, RectF dst, Paint p) { c.drawPatch(this, dst, p); }
    private static final Paint sPlain = new Paint(Paint.FILTER_BITMAP_FLAG);
    /**
     * Megler: Canvas.drawPatch. On a canvas that has a density the patch is drawn at it, as Android's native code does; a window's has none,
     * and there NinePatchDrawable sees to it. The parts are drawn without smooth edges whatever the paint says, as Android's are: where two
     * of them meet between two pixels, each with its edge half clear, what is under them showed through as a line.
     */
    void meglerDraw(Canvas c, float l, float t, float r, float b, Paint p) {
        if (mBitmap.isRecycled()) throw new RuntimeException("Canvas: trying to use a recycled bitmap " + mBitmap);
        int to = c.getDensity(), from = getDensity();
        boolean smooth = p != null && p.isAntiAlias();
        if (smooth) p.setAntiAlias(false);
        if (to == 0 || from == 0 || to == from) parts(c, l, t, r, b, p == null ? sPlain : p);
        else {
            float k = to / (float) from;
            int save = c.save();
            c.translate(l, t);
            c.scale(k, k);
            parts(c, 0, 0, (r - l) / k, (b - t) / k, p == null ? sPlain : p);
            c.restoreToCount(save);
        }
        if (smooth) p.setAntiAlias(true);
    }
    private void parts(Canvas c, float l, float t, float r, float b, Paint p) {
        int w = mBitmap.getWidth(), h = mBitmap.getHeight();
        float[] sx = segs(xDivs, w), sy = segs(yDivs, h);
        float[] dx = place(xDivs, sx, w, l, r - l), dy = place(yDivs, sy, h, t, b - t);
        // aapt's word on each part that is not empty, a row after the other: 0 is a part with nothing in it, which need not be drawn
        int cols = 0, rows = 0, at = 0;
        for (int i = 0; i + 1 < sx.length; i++) if (sx[i + 1] > sx[i]) cols++;
        for (int j = 0; j + 1 < sy.length; j++) if (sy[j + 1] > sy[j]) rows++;
        boolean told = mColors.length > 0 && mColors.length == cols * rows;
        Rect s = new Rect(); RectF d = new RectF();
        for (int j = 0; j + 1 < sy.length; j++) for (int i = 0; i + 1 < sx.length; i++) {
            s.set((int) sx[i], (int) sy[j], (int) sx[i + 1], (int) sy[j + 1]);
            if (s.width() <= 0 || s.height() <= 0) continue;
            if (told && mColors[at++] == 0) continue;
            d.set(dx[i], dy[j], dx[i + 1], dy[j + 1]);
            if (d.width() > 0 && d.height() > 0) c.drawBitmap(mBitmap, s, d, p);
        }
    }
    private static float[] segs(int[] divs, int size) {
        float[] o = new float[divs.length + 2];
        o[0] = 0; for (int i = 0; i < divs.length; i++) o[i + 1] = Math.min(size, Math.max(0, divs[i])); o[o.length - 1] = size;
        return o;
    }
    /** The destination edges: fixed segments keep their size, stretchable (odd) ones share what is left. */
    private static float[] place(int[] divs, float[] s, int size, float start, float len) {
        float fixed = 0, stretch = 0;
        for (int i = 0; i + 1 < s.length; i++) { float l = s[i + 1] - s[i]; if ((i & 1) == 1) stretch += l; else fixed += l; }
        float k = stretch > 0 ? Math.max(0, len - fixed) / stretch : 0, shrink = fixed > len && fixed > 0 ? len / fixed : 1;
        float[] o = new float[s.length];
        o[0] = start;
        for (int i = 0; i + 1 < s.length; i++) { float l = s[i + 1] - s[i]; o[i + 1] = o[i] + ((i & 1) == 1 ? l * k : l * shrink); }
        return o;
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public long mNativeChunk;
    public android.graphics.Region getTransparentRegion(android.graphics.Rect p0) { return null; }
    // ---- end of generated members
    /** What a compiled nine-patch says of the picture's edges beside the patch: the insets of its layout bounds and of its outline, at the density the picture was decoded for. */
    public static class InsetStruct {
        public final Rect opticalRect, outlineRect;
        public final float outlineRadius, outlineAlpha;
        InsetStruct(int opticalLeft, int opticalTop, int opticalRight, int opticalBottom, int outlineLeft, int outlineTop, int outlineRight, int outlineBottom,
                    float outlineRadius, int outlineAlpha, float decodeScale) {
            opticalRect = new Rect(opticalLeft, opticalTop, opticalRight, opticalBottom);
            opticalRect.scale(decodeScale);
            outlineRect = scaleInsets(outlineLeft, outlineTop, outlineRight, outlineBottom, decodeScale);
            this.outlineRadius = outlineRadius * decodeScale;
            this.outlineAlpha = outlineAlpha / 255f;
        }
        /** Insets at another scale, each made a whole number by going inwards. */
        public static Rect scaleInsets(int left, int top, int right, int bottom, float scale) {
            if (scale == 1f) return new Rect(left, top, right, bottom);
            return new Rect((int) Math.ceil(left * scale), (int) Math.ceil(top * scale), (int) Math.ceil(right * scale), (int) Math.ceil(bottom * scale));
        }
    }
    /**
     * Megler: what a PNG carries beside its picture: aapt's three chunks (npTc, the patch; npLb, the layout bounds; npOl, the outline), which stand before
     * the picture's data, as Android's decoder reads them.
     */
    static final class Parts {
        private byte[] chunk;
        private int[] bounds, outline;
        private float radius;
        private int alpha;
        /** Those of a PNG at off; null for any other picture, and for a PNG that has none. */
        static Parts of(byte[] d, int off, int len) {
            int end = off + len, at = off + 8;
            if (len < 45 || (d[off] & 255) != 0x89 || d[off + 1] != 'P' || d[off + 2] != 'N' || d[off + 3] != 'G') return null;
            Parts p = null;
            java.nio.ByteBuffer b = null;
            while (at + 12 <= end) {
                int n = (d[at] & 255) << 24 | (d[at + 1] & 255) << 16 | (d[at + 2] & 255) << 8 | d[at + 3] & 255;
                int type = d[at + 4] << 24 | d[at + 5] << 16 | d[at + 6] << 8 | d[at + 7];
                if (n < 0 || n > end - at - 12 || type == 0x49444154 /* IDAT */ || type == 0x49454e44 /* IEND */) break;
                if (d[at + 4] == 'n' && d[at + 5] == 'p') {
                    if (p == null) { p = new Parts(); b = java.nio.ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN); }
                    b.position(at + 8);
                    if (type == 0x6e705463 /* npTc */) p.chunk = patch(d, at + 8, n);
                    else if (type == 0x6e704c62 /* npLb */ && n == 16) p.bounds = new int[] { b.getInt(), b.getInt(), b.getInt(), b.getInt() };
                    else if (type == 0x6e704f6c /* npOl */ && n == 24) {
                        p.outline = new int[] { b.getInt(), b.getInt(), b.getInt(), b.getInt() };
                        p.radius = b.getFloat();
                        p.alpha = b.getInt() & 255;
                    }
                }
                at += 12 + n;
            }
            return p == null || (p.chunk == null && p.bounds == null && p.outline == null) ? null : p;
        }
        /* The patch as it lies in the memory of an app: the file's numbers have their high byte first, and the offsets are filled in. */
        private static byte[] patch(byte[] d, int at, int n) {
            if (n < 32) return null;
            int nx = d[at + 1] & 255, ny = d[at + 2] & 255, nc = d[at + 3] & 255;
            if (n != 32 + 4 * (nx + ny + nc)) return null;
            java.nio.ByteBuffer in = java.nio.ByteBuffer.wrap(d, at, n).order(java.nio.ByteOrder.BIG_ENDIAN);
            java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(n).order(java.nio.ByteOrder.nativeOrder());
            while (in.hasRemaining()) out.putInt(in.getInt());
            out.put(0, (byte) 1).put(1, (byte) nx).put(2, (byte) ny).put(3, (byte) nc);
            out.putInt(4, 32).putInt(8, 32 + 4 * nx).putInt(28, 32 + 4 * (nx + ny));
            return out.array();
        }
        boolean isPatch() { return chunk != null; }
        /** The parts of the picture made another size, w x h, sx and sy times what it was. */
        void scale(float sx, float sy, int w, int h) {
            if (chunk == null) return;
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(chunk).order(java.nio.ByteOrder.nativeOrder());
            for (int i = 0; i < 4; i++) b.putInt(12 + 4 * i, (int) (b.getInt(12 + 4 * i) * (i < 2 ? sx : sy) + 0.5f));
            int nx = chunk[1] & 255, ny = chunk[2] & 255;
            divs(b, 32, nx, sx, w);
            divs(b, 32 + 4 * nx, ny, sy, h);
        }
        /* (No two of the edges on one place, and none outside the picture: a part that was there stays.) */
        private static void divs(java.nio.ByteBuffer b, int at, int n, float k, int most) {
            for (int i = 0; i < n; i++) {
                int v = (int) (b.getInt(at + 4 * i) * k + 0.5f);
                if (i > 0 && v == b.getInt(at + 4 * i - 4)) v++;
                b.putInt(at + 4 * i, v);
            }
            for (int i = n - 1; i >= 0 && b.getInt(at + 4 * i) > most; i--, most--) b.putInt(at + 4 * i, most);
        }
        /** Given to the bitmap decoded, `scale` times the file's picture; and its padding, or four times -1 where it has none. */
        static void give(Parts p, Bitmap to, float scale, Rect outPadding) {
            byte[] c = p == null ? null : p.chunk;
            InsetStruct insets = null;
            if (p != null && (p.bounds != null || p.outline != null)) {
                int[] b = p.bounds != null ? p.bounds : new int[4], o = p.outline != null ? p.outline : new int[4];
                insets = new InsetStruct(b[0], b[1], b[2], b[3], o[0], o[1], o[2], o[3], p.radius, p.alpha, scale);
            }
            to.meglerNinePatch(c, insets);
            if (outPadding == null) return;
            if (c == null) { outPadding.set(-1, -1, -1, -1); return; }
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(c).order(java.nio.ByteOrder.nativeOrder());
            outPadding.set(b.getInt(12), b.getInt(20), b.getInt(16), b.getInt(24));
        }
    }
}

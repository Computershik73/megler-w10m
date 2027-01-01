// Overlay of core/framework/src/android/graphics/Canvas.java (tools/build-framework.sh).
// It differs in saying, with the flag trace-readbacks, who made a canvas on a large bitmap or drew one
// (Bitmap.meglerTraceRead): the core reads back what other canvases drew there first (bm_settle); and with the flag
// trace-colors, who fills with a translucent colour or with opaque black (meglerTraceColor); with the flag trace-text, who
// is told by getClipBounds that nothing is left of the clip (meglerTraceNoClip); and in drawColor(long,
// BlendMode), which draws, where the original's was a signature alone; and in drawMesh, which Android 14 has and the
// original lacked (drawn by the core's AGSL engine); and in drawing an ALPHA_8 bitmap as a mask in the paint's colour
// (meglerMaskPaint); and in drawing what a paint's path effect makes of a shape (meglerEffect), clipRegion and drawRegion; and in
// drawTextOnPath (TextOnPath), which drew the text straight; and in drawPatch, which draws; and in enableZ and disableZ, between
// which nodes that stand higher are drawn above the others, with their shadows (Compose raises its layers so). Everything else is
// the original's.
package android.graphics;

/** Drawing into a Bitmap through megler.Gfx. The view system draws the window through one of these each frame. */
public class Canvas {
    public static final int ALL_SAVE_FLAG = 0x1F, MATRIX_SAVE_FLAG = 1, CLIP_SAVE_FLAG = 2, HAS_ALPHA_LAYER_SAVE_FLAG = 4, FULL_COLOR_LAYER_SAVE_FLAG = 8,
        CLIP_TO_LAYER_SAVE_FLAG = 16;
    public enum EdgeType { BW, AA }
    public enum VertexMode { TRIANGLES, TRIANGLE_STRIP, TRIANGLE_FAN }

    private long mNative;
    private Bitmap mBitmap;
    private int mDensity = Bitmap.DENSITY_NONE;
    private final float[] mAff = new float[6];
    private final int[] mClip = new int[4];
    private static final Paint sBitmapPaint = null;

    public Canvas() {}
    public Canvas(Bitmap b) { attach(b); } // no setBitmap(): a subclass's is not called, as on Android
    public long meglerNative() { return mNative; }

    public void setBitmap(Bitmap b) { attach(b); }
    private void attach(Bitmap b) {
        if (mNative != 0) { megler.Gfx.cvFree(mNative); mNative = 0; }
        mBitmap = b;
        if (b != null) {
            if (!b.isMutable() && false) throw new IllegalStateException("Immutable bitmap passed to Canvas constructor");
            Bitmap.meglerTraceRead(b, "a Canvas on it");
            mNative = megler.Gfx.cvNew(b.meglerNative());
            mDensity = b.getDensity();
        }
    }
    /** Megler: done with this canvas (its native state is freed; the bitmap is kept). */
    public void meglerRelease() { attach(null); }
    @Override protected void finalize() throws Throwable { if (mNative != 0) megler.Gfx.cvFree(mNative); mNative = 0; super.finalize(); }

    public boolean isHardwareAccelerated() { return false; }
    public boolean isOpaque() { return false; }
    public int getWidth() { return mBitmap == null ? 0 : mBitmap.getWidth(); }
    public int getHeight() { return mBitmap == null ? 0 : mBitmap.getHeight(); }
    public int getDensity() { return mDensity; }
    public void setDensity(int d) { mDensity = d; }
    public void setScreenDensity(int d) {}
    public int getMaximumBitmapWidth() { return 16384; }
    public int getMaximumBitmapHeight() { return 16384; }
    /*
     * Megler: from enableZ to disableZ what is drawn is put in order by how high it stands, and has its shadow, as Android's
     * renderer does it. A RenderNode raised above 0 waits for disableZ, where those that waited are drawn, the lower ones first,
     * each where the canvas's matrix was as it was given; the shadows of all of like height lie under all of those
     * (meglerZSection). Compose draws each layer with a shadowElevation so, one layer to a section. The raised children of a
     * ViewGroup wait likewise, in the section its dispatchDraw opens around them all -- which an app may end sooner: React Native
     * calls enableZ and disableZ around each raised child (ReactViewGroup.drawChild), so that what comes after one lies on it.
     */
    private java.util.ArrayList<Object> mMeglerRaised;   // RenderNodes, and MeglerRaised
    /** Megler: a view that waits in a section, as a RenderNode does (View.drawFromParent). */
    public interface MeglerRaised {
        float meglerHeight();
        void meglerCast(Canvas c);
        void meglerPut(Canvas c);
    }
    private java.util.ArrayList<Matrix> mMeglerRaisedAt;
    private boolean mMeglerInZ;
    public void enableZ() { if (meglerShadows()) mMeglerInZ = true; }
    public void disableZ() {
        mMeglerInZ = false;
        if (mMeglerRaised != null && !mMeglerRaised.isEmpty()) meglerZSection();
    }
    /** Megler: whether the canvas is between enableZ and disableZ. */
    public boolean meglerInZ() { return mMeglerInZ; }
    /** Megler: what is raised above 0 waits for the end of the section that is open. */
    public void meglerRaise(Object raised) {
        if (mMeglerRaised == null) { mMeglerRaised = new java.util.ArrayList<>(2); mMeglerRaisedAt = new java.util.ArrayList<>(2); }
        mMeglerRaised.add(raised);
        mMeglerRaisedAt.add(getMatrix());
    }
    /**
     * Megler: a section of a group's own, `open` or not yet, on a canvas that another's may be open on: a view without a list of its own draws straight into
     * its parent's canvas, and its sections are none of the parent's, as Android's views each have a canvas. What was open, for meglerEndZ.
     */
    public Object[] meglerBeginZ(boolean open) {
        final Object[] was = { mMeglerRaised, mMeglerRaisedAt, mMeglerInZ };
        mMeglerRaised = null;
        mMeglerRaisedAt = null;
        mMeglerInZ = open && meglerShadows();
        return was;
    }
    @SuppressWarnings("unchecked")
    public void meglerEndZ(Object[] was) {
        disableZ();
        mMeglerRaised = (java.util.ArrayList<Object>) was[0];
        mMeglerRaisedAt = (java.util.ArrayList<Matrix>) was[1];
        mMeglerInZ = (Boolean) was[2];
    }
    private static float meglerHeightOf(Object o) { return o instanceof RenderNode ? ((RenderNode) o).meglerZ() : ((MeglerRaised) o).meglerHeight(); }
    /** Megler: whether what is raised has a shadow on this canvas: a view's list, a RenderNode's, the window's frame. A bitmap has none, as on Android. */
    public boolean meglerShadows() { return isHardwareAccelerated(); }
    private void meglerZSection() {
        java.util.ArrayList<Object> kept = mMeglerRaised;
        java.util.ArrayList<Matrix> keptAt = mMeglerRaisedAt;
        mMeglerRaised = null;                    // (one that draws a section of its own in here starts anew)
        mMeglerRaisedAt = null;
        int n = kept.size();
        Object[] node = new Object[n];
        float[] z = new float[n];
        Matrix[] at = new Matrix[n];
        for (int i = 0; i < n; i++) {
            Object r = kept.get(i);
            float up = meglerHeightOf(r);
            int k = i;
            for (; k > 0 && z[k - 1] > up; k--) { node[k] = node[k - 1]; z[k] = z[k - 1]; at[k] = at[k - 1]; }
            node[k] = r;
            z[k] = up;
            at[k] = keptAt.get(i);
        }
        Matrix now = getMatrix();
        float last = 0;
        for (int drawn = 0, cast = 0; drawn < n; ) {
            boolean shadow = cast < n && (cast == drawn || z[cast] - last < 0.1f);
            int i = shadow ? cast++ : drawn++;
            boolean moved = !at[i].equals(now);
            int save = moved ? save() : 0;
            if (moved) setMatrix(at[i]);
            if (shadow) {
                last = z[i];
                if (node[i] instanceof RenderNode) ((RenderNode) node[i]).meglerDrawShadow(this, 1, 0, 0, 0, 0, -1);
                else ((MeglerRaised) node[i]).meglerCast(this);
            } else if (node[i] instanceof RenderNode) {
                ((RenderNode) node[i]).meglerDraw(this);
            } else {
                ((MeglerRaised) node[i]).meglerPut(this);
            }
            if (moved) restoreToCount(save);
        }
    }
    /* A filter for all that is drawn (PaintFlagsDrawFilter: bits of the paint's flags taken away and added, as smooth pictures for a whole canvas). */
    private DrawFilter mDrawFilter;
    public DrawFilter getDrawFilter() { return mDrawFilter; }
    public void setDrawFilter(DrawFilter f) { mDrawFilter = f; }
    /*
     * Megler: whether anything was drawn that takes away or replaces what is under it (PorterDuff's CLEAR, SRC, the IN, OUT and ATOP ones, XOR, MODULATE), into no layer and no bitmap, since somebody
     * set this to false: megler.ViewRoot, for a window over others, which has a surface of its own on Android. Telegram's sheets paint what is behind them black at a fifth with SRC: under them it is
     * dimmed there, and was black here, where all windows are drawn into one picture. (Not a surface's hole, which is meant to go through: sMeglerHole.)
     */
    public static boolean sMeglerReplaced, sMeglerHole;
    private static final int REPLACES = 1 | 1 << 1 | 1 << 4 | 1 << 5 | 1 << 6 | 1 << 7 | 1 << 8 | 1 << 9 | 1 << 10 | 1 << 11 | 1 << 13;
    private void replaces(int mode) { if (mBitmap == null && mLayerAt == 0 && !sMeglerHole && mode >= 0 && mode < 32 && (REPLACES >> mode & 1) != 0) sMeglerReplaced = true; }
    /* The save count at which the outermost layer was opened, 0 where none is open. */
    private int mLayerAt;
    private int layer(int count) { if (mLayerAt == 0) mLayerAt = Math.max(1, count); return count; }
    private int[] packetOf(Paint p) { if (p.meglerXfer() != 3) replaces(p.meglerXfer()); return mDrawFilter instanceof PaintFlagsDrawFilter ? ((PaintFlagsDrawFilter) mDrawFilter).meglerOver(p.mP) : p.mP; }

    private void touched() { if (mBitmap != null) mBitmap.meglerTouched(); }

    // ---- state
    public int save() { return mNative == 0 ? 1 : megler.Gfx.cvSave(mNative); }
    public int save(int flags) { return save(); }
    public int saveLayer(RectF b, Paint p, int flags) { return saveLayer(b, p); }
    public int saveLayer(RectF b, Paint p) { return b == null ? saveLayer(0, 0, 0, 0, p) : saveLayer(b.left, b.top, b.right, b.bottom, p); }
    /* the layer is composited with the paint's alpha, blend mode (Lottie's mattes and masks restore with DST_IN / DST_OUT) and colour filter (a screen shown in grey) */
    public int saveLayer(float l, float t, float r, float b, Paint p, int flags) {
        if (mNative == 0) return 1;
        if (p != null && p.meglerXfer() != 3) replaces(p.meglerXfer());
        if (p != null && p.getColorFilter() != null) return layer(megler.Gfx.cvSaveLayerPaint(mNative, l, t, r, b, packetOf(p)));
        return layer(megler.Gfx.cvSaveLayerMode(mNative, l, t, r, b, p == null ? 255 : p.getAlpha(), p == null ? 3 : p.meglerXfer()));
    }
    public int saveLayer(float l, float t, float r, float b, Paint p) { return saveLayer(l, t, r, b, p, ALL_SAVE_FLAG); }
    public int saveLayerAlpha(RectF b, int alpha, int flags) { return saveLayerAlpha(b, alpha); }
    public int saveLayerAlpha(RectF b, int alpha) { return b == null ? saveLayerAlpha(0, 0, 0, 0, alpha) : saveLayerAlpha(b.left, b.top, b.right, b.bottom, alpha); }
    public int saveLayerAlpha(float l, float t, float r, float b, int alpha, int flags) { return saveLayerAlpha(l, t, r, b, alpha); }
    public int saveLayerAlpha(float l, float t, float r, float b, int alpha) { return mNative == 0 ? 1 : layer(megler.Gfx.cvSaveLayer(mNative, l, t, r, b, Math.max(0, Math.min(255, alpha)))); }
    public void restore() {
        if (mNative == 0) return;
        megler.Gfx.cvRestore(mNative);
        if (mLayerAt != 0 && megler.Gfx.cvSaveCount(mNative) <= mLayerAt) mLayerAt = 0;
    }
    public int getSaveCount() { return mNative == 0 ? 1 : megler.Gfx.cvSaveCount(mNative); }
    public void restoreToCount(int n) {
        if (mNative == 0) return;
        megler.Gfx.cvRestoreTo(mNative, Math.max(1, n));
        if (n <= mLayerAt) mLayerAt = 0;
    }

    // ---- matrix
    private void concat6(float a, float b, float c, float d, float e, float f) {
        if (mNative == 0) return;
        mAff[0] = a; mAff[1] = b; mAff[2] = c; mAff[3] = d; mAff[4] = e; mAff[5] = f;
        megler.Gfx.cvMatrix(mNative, mAff, false);
    }
    public void translate(float dx, float dy) { if (dx != 0 || dy != 0) concat6(1, 0, dx, 0, 1, dy); }
    public void scale(float sx, float sy) { if (sx != 1 || sy != 1) concat6(sx, 0, 0, 0, sy, 0); }
    public final void scale(float sx, float sy, float px, float py) { translate(px, py); scale(sx, sy); translate(-px, -py); }
    public void rotate(float deg) { if (deg != 0) { double r = Math.toRadians(deg); float c = Matrix.snap(Math.cos(r)), s = Matrix.snap(Math.sin(r)); concat6(c, -s, 0, s, c, 0); } }
    public final void rotate(float deg, float px, float py) { translate(px, py); rotate(deg); translate(-px, -py); }
    public void skew(float sx, float sy) { concat6(1, sx, 0, sy, 1, 0); }
    public void concat(Matrix m) { if (m != null && !m.isIdentity() && mNative != 0) megler.Gfx.cvMatrix(mNative, m.meglerAffine(), false); }
    public void setMatrix(Matrix m) { if (mNative != 0) megler.Gfx.cvMatrix(mNative, (m == null ? new Matrix() : m).meglerAffine(), true); }
    public void getMatrix(Matrix m) {
        if (mNative == 0) { m.reset(); return; }
        megler.Gfx.cvGetMatrix(mNative, mAff);
        m.setValues(new float[] { mAff[0], mAff[1], mAff[2], mAff[3], mAff[4], mAff[5], 0, 0, 1 });
    }
    public final Matrix getMatrix() { Matrix m = new Matrix(); getMatrix(m); return m; }

    // ---- clip
    public boolean clipRect(float l, float t, float r, float b) { return mNative == 0 || megler.Gfx.cvClipRect(mNative, l, t, r, b, 1); }
    public boolean clipRect(int l, int t, int r, int b) { return clipRect((float) l, t, r, b); }
    public boolean clipRect(RectF r) { return clipRect(r.left, r.top, r.right, r.bottom); }
    public boolean clipRect(Rect r) { return clipRect((float) r.left, r.top, r.right, r.bottom); }
    public boolean clipRect(RectF r, Region.Op op) { return op == Region.Op.DIFFERENCE ? clipOutRect(r) : clipRect(r); }
    public boolean clipRect(Rect r, Region.Op op) { return op == Region.Op.DIFFERENCE ? clipOutRect(r) : clipRect(r); }
    public boolean clipRect(float l, float t, float r, float b, Region.Op op) { return op == Region.Op.DIFFERENCE ? clipOutRect(l, t, r, b) : clipRect(l, t, r, b); }
    public boolean clipOutRect(float l, float t, float r, float b) { return mNative == 0 || megler.Gfx.cvClipRect(mNative, l, t, r, b, 0); }
    public boolean clipOutRect(int l, int t, int r, int b) { return clipOutRect((float) l, t, r, b); }
    public boolean clipOutRect(RectF r) { return clipOutRect(r.left, r.top, r.right, r.bottom); }
    public boolean clipOutRect(Rect r) { return clipOutRect((float) r.left, r.top, r.right, r.bottom); }
    public boolean clipPath(Path p) { return mNative == 0 || megler.Gfx.cvClipPath(mNative, p.ops, p.n, p.meglerFill(), 1); }
    public boolean clipPath(Path p, Region.Op op) { return op == Region.Op.DIFFERENCE ? clipOutPath(p) : clipPath(p); }
    /** (A region is in the canvas's coordinates here; Android's old clipRegion took it in the screen's pixels.) */
    public boolean clipRegion(Region region) { return clipPath(region.getBoundaryPath()); }
    public boolean clipRegion(Region region, Region.Op op) { return clipPath(region.getBoundaryPath(), op); }
    public void drawRegion(Region region, Paint p) {
        Rect r = new Rect();
        for (RegionIterator i = new RegionIterator(region); i.next(r); ) drawRect(r, p);
    }
    public boolean clipOutPath(Path p) { return mNative == 0 || megler.Gfx.cvClipPath(mNative, p.ops, p.n, p.meglerFill(), 0); }
    public boolean getClipBounds(Rect r) {
        boolean ok = mNative != 0 && megler.Gfx.cvClipBounds(mNative, mClip);
        if (r != null) r.set(mClip[0], mClip[1], mClip[2], mClip[3]);
        if (!ok) meglerTraceNoClip();
        return ok;
    }
    /*
     * trace-text (LocalState\flags): who was told the clip has nothing left in it -- each caller once, forty at most, with its
     * stack, in the log (MeglerText). Compose draws a paragraph only where getClipBounds says there is a clip (its TextLayout's
     * paint), and the core's own half of the flag (mg_java_gfx.c, trace_text) says what reached the shell.
     */
    private static volatile Boolean sTraceText;
    private static final java.util.HashSet<String> sNoClipTraced = new java.util.HashSet<>();
    private void meglerTraceNoClip() {
        Boolean on = sTraceText;
        if (on == null) { on = megler.Native.flag("trace-text"); sTraceText = on; }
        if (!on) return;
        Throwable t = new Throwable("getClipBounds: nothing left of the clip, on " + getClass().getName() + (mNative == 0 ? " without a canvas of the core's" : ""));
        StackTraceElement[] st = t.getStackTrace();
        String key = st.length > 2 ? st[2].toString() : "";
        synchronized (sNoClipTraced) { if (sNoClipTraced.size() >= 40 || !sNoClipTraced.add(key)) return; }
        android.util.Log.i("MeglerText", t.getMessage(), t);
    }
    public final Rect getClipBounds() { Rect r = new Rect(); getClipBounds(r); return r; }
    public boolean quickReject(RectF r, EdgeType t) { return quickReject(r.left, r.top, r.right, r.bottom); }
    public boolean quickReject(RectF r) { return quickReject(r.left, r.top, r.right, r.bottom); }
    public boolean quickReject(Path p, EdgeType t) { return quickReject(p); }
    /** Nothing of the path would be seen: it is empty, or its bounds are outside. */
    public boolean quickReject(Path p) {
        if (p.isEmpty()) return true;
        final RectF r = new RectF();
        p.computeBounds(r, true);
        return quickReject(r.left, r.top, r.right, r.bottom);
    }
    public boolean quickReject(float l, float t, float r, float b, EdgeType e) { return quickReject(l, t, r, b); }
    public boolean quickReject(float l, float t, float r, float b) {
        // only when the matrix is a translation and scale: the clip bounds are in the current coordinates
        if (mNative == 0 || !megler.Gfx.cvClipBounds(mNative, mClip)) return true;
        return r <= mClip[0] || l >= mClip[2] || b <= mClip[1] || t >= mClip[3];
    }

    /*
     * trace-colors (LocalState\flags): who fills with a translucent colour, or with opaque black -- each caller and colour
     * once, sixty at most, with its stack, in the log (MeglerColors); a paint with a shader is left out. YouTube's buttons
     * under a video are black in its light theme, where their colour is 5% black (#0d000000).
     */
    private static volatile Boolean sTraceColors;
    private static final java.util.HashSet<String> sColorsTraced = new java.util.HashSet<>();
    private static void meglerTraceColor(int color, Paint p, String what) {
        Boolean on = sTraceColors;
        if (on == null) { on = megler.Native.flag("trace-colors"); sTraceColors = on; }
        if (!on || (p != null && p.getShader() != null)) return;
        int a = color >>> 24;
        if (a == 0 || (a == 255 && (color & 0xFFFFFF) != 0)) return;
        Throwable t = new Throwable(what + " #" + Integer.toHexString(color) + (p != null && p.getColorFilter() != null ? " filtered" : ""));
        StackTraceElement[] st = t.getStackTrace();
        String key = Integer.toHexString(color) + (st.length > 2 ? st[2].toString() : "");
        synchronized (sColorsTraced) { if (sColorsTraced.size() >= 60 || !sColorsTraced.add(key)) return; }
        android.util.Log.i("MeglerColors", t.getMessage(), t);
    }
    // ---- drawing
    public void drawColor(int c) { meglerTraceColor(c, null, "drawColor"); if (mNative != 0) { megler.Gfx.cvDrawColor(mNative, c, 3); touched(); } }
    public void drawColor(long c) { drawColor(Color.toArgb(c)); }
    public void drawColor(int c, PorterDuff.Mode m) { if (mNative != 0) { replaces(m.nativeInt); megler.Gfx.cvDrawColor(mNative, c, m.nativeInt); touched(); } }
    public void drawColor(int c, BlendMode m) { if (mNative != 0) { replaces(m.n); megler.Gfx.cvDrawColor(mNative, c, m.n); touched(); } }
    /* (Generated as a signature that drew nothing, here and in BaseRecordingCanvas: a long colour of any space, by the int it is in sRGB.) */
    public void drawColor(long c, BlendMode m) { drawColor(Color.toArgb(c), m); }
    public void drawRGB(int r, int g, int b) { drawColor(Color.rgb(r, g, b)); }
    public void drawARGB(int a, int r, int g, int b) { drawColor(Color.argb(a, r, g, b)); }
    public void drawPaint(Paint p) {
        meglerTraceColor(p.getColor(), p, "drawPaint");
        if (mNative == 0) return;
        megler.Gfx.cvClipBounds(mNative, mClip);
        megler.Gfx.cvDrawRect(mNative, mClip[0], mClip[1], mClip[2], mClip[3], packetOf(p), p.meglerShader(this, mClip[0], mClip[1], mClip[2], mClip[3]));
        touched();
    }
    public void drawRect(float l, float t, float r, float b, Paint p) { meglerTraceColor(p.getColor(), p, "drawRect"); if (p.getPathEffect() != null && meglerEffect(meglerShape(0, l, t, r, b, 0, 0), p)) return; if (mNative != 0) { megler.Gfx.cvDrawRect(mNative, l, t, r, b, packetOf(p), p.meglerShader(this, l, t, r, b)); touched(); } }
    public void drawRect(RectF r, Paint p) { drawRect(r.left, r.top, r.right, r.bottom, p); }
    public void drawRect(Rect r, Paint p) { drawRect(r.left, r.top, r.right, r.bottom, p); }
    public void drawRoundRect(float l, float t, float r, float b, float rx, float ry, Paint p) { meglerTraceColor(p.getColor(), p, "drawRoundRect"); if (p.getPathEffect() != null && meglerEffect(meglerShape(1, l, t, r, b, rx, ry), p)) return; if (mNative != 0) { megler.Gfx.cvDrawRRect(mNative, l, t, r, b, rx, ry, packetOf(p), p.meglerShader(this, l, t, r, b)); touched(); } }
    public void drawRoundRect(RectF r, float rx, float ry, Paint p) { drawRoundRect(r.left, r.top, r.right, r.bottom, rx, ry, p); }
    public void drawDoubleRoundRect(RectF outer, float orx, float ory, RectF inner, float irx, float iry, Paint p) {
        Path path = new Path();
        path.addRoundRect(outer, orx, ory, Path.Direction.CW);
        path.addRoundRect(inner, irx, iry, Path.Direction.CCW);
        path.setFillType(Path.FillType.EVEN_ODD);
        drawPath(path, p);
    }
    /** The ring between two rectangles whose corners have radii of their own (eight numbers each). */
    public void drawDoubleRoundRect(RectF outer, float[] outerRadii, RectF inner, float[] innerRadii, Paint p) {
        if (outerRadii == null || innerRadii == null || outerRadii.length != 8 || innerRadii.length != 8)
            throw new IllegalArgumentException("Both inner and outer radii arrays must contain exactly 8 values");
        final Path path = new Path();
        path.addRoundRect(outer, outerRadii, Path.Direction.CW);
        path.addRoundRect(inner, innerRadii, Path.Direction.CCW);
        path.setFillType(Path.FillType.EVEN_ODD);
        drawPath(path, p);
    }
    public void drawOval(float l, float t, float r, float b, Paint p) { meglerTraceColor(p.getColor(), p, "drawOval"); if (p.getPathEffect() != null && meglerEffect(meglerShape(2, l, t, r, b, 0, 0), p)) return; if (mNative != 0) { megler.Gfx.cvDrawOval(mNative, l, t, r, b, packetOf(p), p.meglerShader(this, l, t, r, b)); touched(); } }
    public void drawOval(RectF r, Paint p) { drawOval(r.left, r.top, r.right, r.bottom, p); }
    public void drawCircle(float cx, float cy, float radius, Paint p) { drawOval(cx - radius, cy - radius, cx + radius, cy + radius, p); }
    public void drawArc(float l, float t, float r, float b, float start, float sweep, boolean useCenter, Paint p) {
        if (p.getPathEffect() != null && meglerEffect(meglerArc(l, t, r, b, start, sweep, useCenter), p)) return;
        if (mNative != 0) { megler.Gfx.cvDrawArc(mNative, l, t, r, b, start, sweep, useCenter, packetOf(p), p.meglerShader(this, l, t, r, b)); touched(); }
    }
    public void drawArc(RectF o, float start, float sweep, boolean useCenter, Paint p) { drawArc(o.left, o.top, o.right, o.bottom, start, sweep, useCenter, p); }
    public void drawPath(Path path, Paint p) { meglerTraceColor(p.getColor(), p, "drawPath"); if (p.getPathEffect() != null && meglerEffect(path, p)) return; if (mNative != 0 && path.n > 0) { megler.Gfx.cvDrawPath(mNative, path.ops, path.n, path.meglerFill(), packetOf(p), meglerShaderOver(p, path)); touched(); } }
    /*
     * A paint with a path effect draws what the effect makes of the shape -- dashes, a polygon with round corners, stamps along it
     * (PathEffect) -- in place of it; false where the effect leaves the shape as it is. Only so much of a long line is dashed as can be
     * seen: what is within the clip, and as much again round it, for a list that is drawn again elsewhere.
     */
    private boolean meglerEffect(Path shape, Paint p) {
        if (mNative == 0) return true;
        PathEffect.How how = new PathEffect.How(p);
        if (megler.Gfx.cvClipBounds(mNative, mClip)) {
            float w = mClip[2] - mClip[0] + 2 * p.getStrokeWidth(), h = mClip[3] - mClip[1] + 2 * p.getStrokeWidth();
            how.seen = new float[] { mClip[0] - w, mClip[1] - h, mClip[2] + w, mClip[3] + h };
        }
        Path made = p.meglerEffect(shape, how);
        if (made == null) return false;
        if (made.n == 0) return true;
        long shader = meglerShaderOver(p, made);
        int[] packet = packetOf(p);        /* (read after the shader is asked: it says in it whether it can be drawn) */
        if (how.style != p.getStyle()) {
            packet = packet.clone();
            packet[Paint.P_STYLE] = how.style.ordinal();
        }
        megler.Gfx.cvDrawPath(mNative, made.ops, made.n, made.meglerFill(), packet, shader);
        touched();
        return true;
    }
    private static Path meglerShape(int kind, float l, float t, float r, float b, float rx, float ry) {
        Path s = new Path();
        if (kind == 0) s.addRect(l, t, r, b, Path.Direction.CW);
        else if (kind == 1) s.addRoundRect(l, t, r, b, rx, ry, Path.Direction.CW);
        else s.addOval(l, t, r, b, Path.Direction.CW);
        return s;
    }
    private static Path meglerArc(float l, float t, float r, float b, float start, float sweep, boolean center) {
        Path s = new Path();
        if (Math.abs(sweep) >= 360) {
            s.addOval(l, t, r, b, sweep < 0 ? Path.Direction.CCW : Path.Direction.CW);
        } else if (center) {
            s.moveTo((l + r) / 2, (t + b) / 2);
            s.arcTo(l, t, r, b, start, sweep, false);
            s.close();
        } else {
            s.addArc(l, t, r, b, start, sweep);
        }
        return s;
    }
    private static Path meglerLines(float[] pts, int offset, int count) {
        Path s = new Path();
        for (int i = offset; i + 3 < offset + count && i + 3 < pts.length; i += 4) {
            s.moveTo(pts[i], pts[i + 1]);
            s.lineTo(pts[i + 2], pts[i + 3]);
        }
        return s;
    }
    /* The paint's shader for a path or for lines: a RuntimeShader is run over their bounds (Paint.meglerShader). */
    private long meglerShaderOver(Paint p, Path path) {
        if (!p.meglerShaderWantsBounds()) return p.meglerShader();
        float[] b = new float[4];
        megler.Gfx.pathBounds(path.ops, path.n, b);
        return p.meglerShader(this, b[0], b[1], b[2], b[3]);
    }
    private long meglerShaderOver(Paint p, float[] pts, int offset, int count) {
        if (!p.meglerShaderWantsBounds()) return p.meglerShader();
        float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
        for (int i = offset; i + 1 < offset + count && i + 1 < pts.length; i += 2) {
            l = Math.min(l, pts[i]); r = Math.max(r, pts[i]); t = Math.min(t, pts[i + 1]); b = Math.max(b, pts[i + 1]);
        }
        return l <= r ? p.meglerShader(this, l, t, r, b) : p.meglerShader(this, Float.NaN, Float.NaN, Float.NaN, Float.NaN);
    }
    /* For a RuntimeShader: the clip's bounds in the canvas's coordinates, quietly (false: none known), and the matrix. */
    boolean meglerClipBounds(int[] out) { return mNative != 0 && megler.Gfx.cvClipBounds(mNative, out); }
    boolean meglerMatrix(float[] out) { if (mNative == 0) return false; megler.Gfx.cvGetMatrix(mNative, out); return true; }
    public void drawLine(float x0, float y0, float x1, float y1, Paint p) { drawLines(new float[] { x0, y0, x1, y1 }, 0, 4, p); }
    public void drawLines(float[] pts, int offset, int count, Paint p) { if (p.getPathEffect() != null && meglerEffect(meglerLines(pts, offset, count), p)) return; if (mNative != 0) { megler.Gfx.cvDrawLines(mNative, pts, offset, count, packetOf(p), meglerShaderOver(p, pts, offset, count), false); touched(); } }
    public void drawLines(float[] pts, Paint p) { drawLines(pts, 0, pts.length, p); }
    public void drawPoint(float x, float y, Paint p) { drawPoints(new float[] { x, y }, 0, 2, p); }
    public void drawPoints(float[] pts, int offset, int count, Paint p) { if (mNative != 0) { megler.Gfx.cvDrawLines(mNative, pts, offset, count, packetOf(p), meglerShaderOver(p, pts, offset, count), true); touched(); } }
    public void drawPoints(float[] pts, Paint p) { drawPoints(pts, 0, pts.length, p); }

    // ---- bitmaps
    private int[] paintOf(Paint p) { return p == null ? null : packetOf(p); }
    /*
     * The packet a bitmap is drawn with. An ALPHA_8 bitmap is a mask on Android: Skia draws its alpha in the paint's colour (opaque
     * black for no paint), through the paint's colour filter. Every bitmap here keeps four bytes a pixel and the colours drawn into
     * it, so such a bitmap drew the colours it was drawn with: Instagram Lite and Facebook Lite rasterise their icon font's glyphs
     * into ALPHA_8 bitmaps with a black paint and draw them in the colour of the text, and on a dark theme they were black on black
     * (the bottom bar's and the top bar's icons). A copy of the packet says so to the core (Paint.PF_ALPHA_MASK), which draws the
     * bitmap's alpha in the paint's colour (mg_java_gfx.c, bitmap_paint).
     */
    private int[] mMaskPaint;
    private static final Paint sMaskDefault = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private int[] meglerMaskPaint(Bitmap b, Paint p) {
        if (b.getConfig() != Bitmap.Config.ALPHA_8) return paintOf(p);
        int[] m = mMaskPaint, of = packetOf(p == null ? sMaskDefault : p);
        if (m == null || m.length < of.length) mMaskPaint = m = new int[of.length];
        System.arraycopy(of, 0, m, 0, of.length);
        m[Paint.P_FLAGS] |= Paint.PF_ALPHA_MASK;
        return m;
    }
    public void drawBitmap(Bitmap b, float left, float top, Paint p) {
        if (mNative == 0 || b == null || b.isRecycled()) return;
        Bitmap.meglerTraceRead(b, "drawBitmap");
        float w = b.getWidth(), h = b.getHeight();
        if (mDensity != 0 && b.getDensity() != 0 && mDensity != b.getDensity()) { w = b.getScaledWidth(mDensity); h = b.getScaledHeight(mDensity); }
        megler.Gfx.cvDrawBitmap(mNative, b.meglerNative(), 0, 0, b.getWidth(), b.getHeight(), left, top, left + w, top + h, meglerMaskPaint(b, p));
        touched();
    }
    public void drawBitmap(Bitmap b, Rect src, RectF dst, Paint p) {
        if (mNative == 0 || b == null || b.isRecycled()) return;
        Bitmap.meglerTraceRead(b, "drawBitmap");
        float sl = 0, st = 0, sr = b.getWidth(), sb = b.getHeight();
        if (src != null) { sl = src.left; st = src.top; sr = src.right; sb = src.bottom; }
        megler.Gfx.cvDrawBitmap(mNative, b.meglerNative(), sl, st, sr, sb, dst.left, dst.top, dst.right, dst.bottom, meglerMaskPaint(b, p));
        touched();
    }
    public void drawBitmap(Bitmap b, Rect src, Rect dst, Paint p) { drawBitmap(b, src, new RectF(dst), p); }
    public void drawBitmap(Bitmap b, Matrix m, Paint p) {
        if (mNative == 0 || b == null || b.isRecycled()) return;
        Bitmap.meglerTraceRead(b, "drawBitmap");
        megler.Gfx.cvDrawBitmapM(mNative, b.meglerNative(), (m == null ? new Matrix() : m).meglerAffine(), meglerMaskPaint(b, p));
        touched();
    }
    public void drawBitmap(int[] colors, int offset, int stride, float x, float y, int w, int h, boolean alpha, Paint p) {
        if (w <= 0 || h <= 0) return;
        Bitmap b = Bitmap.createBitmap(colors, offset, stride, w, h, Bitmap.Config.ARGB_8888);
        drawBitmap(b, x, y, p);
        b.recycle();
    }
    public void drawBitmap(int[] colors, int offset, int stride, int x, int y, int w, int h, boolean alpha, Paint p) { drawBitmap(colors, offset, stride, (float) x, (float) y, w, h, alpha, p); }
    public void drawBitmapMesh(Bitmap b, int mw, int mh, float[] verts, int vo, int[] colors, int co, Paint p) { drawBitmap(b, 0, 0, p); }
    public void drawPatch(NinePatch patch, Rect dst, Paint p) { patch.meglerDraw(this, dst.left, dst.top, dst.right, dst.bottom, p); }
    public void drawPatch(NinePatch patch, RectF dst, Paint p) { patch.meglerDraw(this, dst.left, dst.top, dst.right, dst.bottom, p); }
    public void drawPicture(Picture pic) { if (pic != null) pic.draw(this); }
    public void drawPicture(Picture pic, RectF dst) { save(); translate(dst.left, dst.top); if (pic.getWidth() > 0 && pic.getHeight() > 0) scale(dst.width() / pic.getWidth(), dst.height() / pic.getHeight()); drawPicture(pic); restore(); }
    public void drawPicture(Picture pic, Rect dst) { drawPicture(pic, new RectF(dst)); }
    public void drawVertices(VertexMode mode, int vc, float[] verts, int vo, float[] tex, int to, int[] colors, int co, short[] idx, int io, int ic, Paint p) {}
    public void drawRenderNode(android.graphics.RenderNode n) {
        if (n == null) return;
        if (mMeglerInZ && !n.meglerIsView() && n.meglerZ() > 0.001f) {
            meglerRaise(n);
            return;
        }
        n.meglerDraw(this);
    }

    // ---- text
    public void drawText(String s, float x, float y, Paint p) { drawText(s, 0, s.length(), x, y, p); }
    public void drawText(String s, int start, int end, float x, float y, Paint p) {
        if (mNative == 0 || s == null || end <= start) return;
        meglerRun(s, start, end, x, y, p.meglerRtl(s, start, end), p);
    }
    /* A text whose direction is known, from x on (its left end, whichever way it goes, or what the paint's alignment says). */
    private void meglerRun(String s, int start, int end, float x, float y, boolean rtl, Paint p) {
        if (mNative == 0 || end <= start) return;
        if (p.meglerEdited()) {
            if (p.getWordSpacing() != 0) { meglerSpacedRun(s, start, end, x, y, rtl, p); return; }
            s = p.meglerHyphenated(s, start, end);
            start = 0;
            end = s.length();
        }
        if (p.getPathEffect() != null && meglerTextEffect(s, start, end, x, y, p)) return;
        megler.Gfx.cvDrawText(mNative, s, start, end, x, y, p.meglerPacket(rtl), p.meglerFace(), p.meglerShader(this, Float.NaN, Float.NaN, Float.NaN, Float.NaN));
        touched();
    }
    /* A justified line's: word by word, each space as much wider as the paint says. */
    private void meglerSpacedRun(String s, int start, int end, float x, float y, boolean rtl, Paint p) {
        final Paint plain = new Paint(p);
        plain.setWordSpacing(0);
        plain.setStartHyphenEdit(Paint.START_HYPHEN_EDIT_NO_EDIT);
        plain.setEndHyphenEdit(Paint.END_HYPHEN_EDIT_NO_EDIT);
        plain.setTextAlign(Paint.Align.LEFT);
        final float all = p.meglerWidth(s, start, end);
        if (p.getTextAlign() == Paint.Align.CENTER) x -= all / 2; else if (p.getTextAlign() == Paint.Align.RIGHT) x -= all;
        float at = rtl ? x + all : x;
        for (int from = start, to; from < end; from = to) {
            for (to = from; to < end && s.charAt(to) != ' ' && s.charAt(to) != 0xA0; ) to++;
            int spaces = 0;
            for (; to < end && (s.charAt(to) == ' ' || s.charAt(to) == 0xA0); to++) spaces++;
            plain.setStartHyphenEdit(from == start ? p.getStartHyphenEdit() : Paint.START_HYPHEN_EDIT_NO_EDIT);
            plain.setEndHyphenEdit(to == end ? p.getEndHyphenEdit() : Paint.END_HYPHEN_EDIT_NO_EDIT);
            final float wide = plain.meglerWidth(s, from, to), more = spaces * p.getWordSpacing();
            if (rtl) at -= wide + more;
            meglerRun(s, from, to, rtl ? at + more : at, y, rtl, plain);
            if (!rtl) at += wide + more;
        }
    }
    /* Text with a path effect is its glyphs' outlines with it. */
    private boolean meglerTextEffect(String s, int start, int end, float x, float y, Paint p) {
        float[] outlines = megler.Gfx.txPath(s, start, end, x, y, p.mP, p.meglerFace());
        if (outlines == null) return false;
        Path glyphs = new Path();
        glyphs.meglerSetOutlines(outlines);
        return glyphs.n != 0 && meglerEffect(glyphs, p);
    }
    public void drawText(CharSequence s, int start, int end, float x, float y, Paint p) { drawText(s.toString(), start, end, x, y, p); }
    public void drawText(char[] t, int index, int count, float x, float y, Paint p) { drawText(new String(t, index, count), x, y, p); }
    /** A run of text of one direction. What of the text round it its letters' shapes may depend on (cs, ce) is checked, and not used. */
    public void drawTextRun(CharSequence s, int start, int end, int cs, int ce, float x, float y, boolean rtl, Paint p) {
        if (s == null) throw new NullPointerException("text is null");
        if (p == null) throw new NullPointerException("paint is null");
        if ((start | end | cs | ce | start - cs | end - start | ce - end | s.length() - ce) < 0) throw new IndexOutOfBoundsException();
        meglerRun(s.toString(), start, end, x, y, rtl, p);
    }
    public void drawTextRun(char[] t, int index, int count, int cs, int cc, float x, float y, boolean rtl, Paint p) {
        if (t == null) throw new NullPointerException("text is null");
        if (p == null) throw new NullPointerException("paint is null");
        if ((index | count | cs | cc | index - cs | (cs + cc) - (index + count) | t.length - (cs + cc)) < 0) throw new IndexOutOfBoundsException();
        meglerRun(new String(t, index, count), 0, count, x, y, rtl, p);
    }
    public void drawTextRun(android.graphics.text.MeasuredText t, int start, int end, int cs, int ce, float x, float y, boolean rtl, Paint p) {
        drawTextRun(t.getChars(), start, end - start, cs, ce - cs, x, y, rtl, p);
    }
    public void drawTextOnPath(String s, Path path, float h, float v, Paint p) { TextOnPath.draw(this, s, path, h, v, p); }
    public void drawTextOnPath(char[] t, int index, int count, Path path, float h, float v, Paint p) {
        if ((index | count) < 0 || index + count > t.length) throw new ArrayIndexOutOfBoundsException();
        TextOnPath.draw(this, new String(t, index, count), path, h, v, p);
    }
    /* For TextOnPath: outlines of glyphs (megler.Gfx.txPath's stream) drawn with the paint, and text with a packet that is not the paint's own. */
    void meglerDrawOutlines(float[] outlines, Paint p) {
        Path glyphs = new Path();
        glyphs.meglerSetOutlines(outlines);
        if (glyphs.n == 0 || (p.getPathEffect() != null && meglerEffect(glyphs, p))) return;
        long shader = meglerShaderOver(p, glyphs);
        megler.Gfx.cvDrawPath(mNative, glyphs.ops, glyphs.n, glyphs.meglerFill(), packetOf(p), shader);
        touched();
    }
    void meglerDrawText(String s, int start, int end, float x, float y, int[] packet, Paint p) {
        megler.Gfx.cvDrawText(mNative, s, start, end, x, y, packet, p.meglerFace(), p.meglerShader(this, Float.NaN, Float.NaN, Float.NaN, Float.NaN));
        touched();
    }
    public void drawPosText(char[] t, int index, int count, float[] pos, Paint p) { for (int i = 0; i < count; i++) drawText(t, index + i, 1, pos[2 * i], pos[2 * i + 1], p); }
    public void drawPosText(String s, float[] pos, Paint p) { drawPosText(s.toCharArray(), 0, s.length(), pos, p); }
    public void drawGlyphs(int[] ids, int io, float[] pos, int po, int n, android.graphics.fonts.Font font, Paint p) {}
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public Canvas(long p0) { this(); }
    public static void freeCaches() {}
    public static void freeTextLayoutCaches() {}
    public void clipOutShader(android.graphics.Shader p0) {}
    public boolean clipRectUnion(android.graphics.Rect p0) { return false; }
    public void clipShader(android.graphics.Shader p0) {}
    public void concat(android.graphics.Matrix44 p0) {}
    /* Android 14's custom mesh, drawn by its vertex and fragment AGSL programs in the core (mg_agsl.c; issue #129). */
    public void drawMesh(android.graphics.Mesh mesh, android.graphics.BlendMode mode, android.graphics.Paint paint) {
        if (mNative == 0 || mesh == null || mesh.meglerNative == 0 || paint == null) return;
        int blend = mode == null ? BlendMode.MODULATE.n : mode.n;
        Shader s = paint.getShader();
        long sh = 0, bm = 0, rs = 0;
        int tx = 0, ty = 0;
        boolean filter = false;
        float[] inv = null;
        if (s instanceof BitmapShader) {
            BitmapShader bs = (BitmapShader) s;
            bm = bs.meglerBitmap == null ? 0 : bs.meglerBitmap.meglerNative();
            if (bm != 0) {
                Bitmap.meglerTraceRead(bs.meglerBitmap, "drawMesh");
                tx = bs.meglerTileX;
                ty = bs.meglerTileY;
                filter = bs.meglerFilterMode == BitmapShader.FILTER_MODE_LINEAR ||
                    (bs.meglerFilterMode == BitmapShader.FILTER_MODE_DEFAULT && paint.isFilterBitmap());
                inv = bs.meglerInverse();
            }
        } else if (s instanceof RuntimeShader) {
            RuntimeShader rsh = (RuntimeShader) s;
            rs = rsh.meglerMeshProgram();
            if (rs != 0) inv = rsh.meglerInverse();
            else sh = paint.meglerShader(this, mesh.mLeft, mesh.mTop, mesh.mRight, mesh.mBottom);
        } else if (s != null) {
            sh = paint.meglerShader(this, mesh.mLeft, mesh.mTop, mesh.mRight, mesh.mBottom);
        }
        megler.Gfx.cvDrawMesh(mNative, mesh.meglerNative, blend, packetOf(paint), sh, bm, tx, ty, filter, rs, inv);
        touched();
    }
    public long getNativeCanvasWrapper() { return 0L; }
    public boolean isHighContrastTextEnabled() { return false; }
    public void release() {}
    public void restoreUnclippedLayer(int p0, android.graphics.Paint p1) {}
    public int saveUnclippedLayer(int p0, int p1, int p2, int p3) { return 0; }
    // ---- end of generated members
}

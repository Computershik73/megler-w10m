package android.graphics.drawable;

import android.content.res.Resources;
import android.graphics.*;

public class BitmapDrawable extends Drawable {
    private Bitmap mBitmap;
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    /* (Without resources it is shown at the default density, 160, as on Android: a bitmap of the screen's own density is that much smaller there.) */
    private int mGravity = android.view.Gravity.FILL, mTargetDensity = android.util.DisplayMetrics.DENSITY_DEFAULT;
    private Shader.TileMode mTileX, mTileY;
    private boolean mRebuildShader, mAutoMirrored;
    private float mBaseAlpha = 1; // the XML's own, under the alpha it is given
    /** Megler: its XML's alpha, which what sets its alpha later (a view that fades) does not take away. */
    public void meglerBaseAlpha(float a) { mBaseAlpha = a; invalidateSelf(); }
    private final Rect mDst = new Rect();

    public BitmapDrawable() {}
    public BitmapDrawable(Resources r) { this(r, (Bitmap) null); }
    public BitmapDrawable(Bitmap b) { this(null, b); }
    public BitmapDrawable(Resources r, Bitmap b) { mBitmap = b; mTargetDensity = resolveDensity(r, 0); }
    public BitmapDrawable(String path) { this(null, BitmapFactory.decodeFile(path)); }
    public BitmapDrawable(Resources r, String path) { this(r, BitmapFactory.decodeFile(path)); }
    public BitmapDrawable(java.io.InputStream in) { this(null, BitmapFactory.decodeStream(in)); }
    public BitmapDrawable(Resources r, java.io.InputStream in) { this(r, BitmapFactory.decodeStream(in)); }
    public final Paint getPaint() { return mPaint; }
    public final Bitmap getBitmap() { return mBitmap; }
    public void setBitmap(Bitmap b) { mRebuildShader |= mBitmap != b && (mTileX != null || mTileY != null); mBitmap = b; invalidateSelf(); }
    public void setTargetDensity(int d) {
        if (d == 0) d = android.util.DisplayMetrics.DENSITY_DEFAULT;
        if (mTargetDensity != d) { mTargetDensity = d; invalidateSelf(); }
    }
    public void setTargetDensity(Canvas c) { setTargetDensity(c.getDensity()); }
    public void setTargetDensity(android.util.DisplayMetrics m) { setTargetDensity(m.densityDpi); }
    public int getGravity() { return mGravity; }
    public void setGravity(int g) { mGravity = g; invalidateSelf(); }
    public void setMipMap(boolean m) { if (mBitmap != null) { mBitmap.setHasMipMap(m); invalidateSelf(); } }
    public boolean hasMipMap() { return mBitmap != null && mBitmap.hasMipMap(); }
    public void setAntiAlias(boolean aa) { mPaint.setAntiAlias(aa); invalidateSelf(); }
    public boolean hasAntiAlias() { return mPaint.isAntiAlias(); }
    @Override public void setFilterBitmap(boolean f) { mPaint.setFilterBitmap(f); invalidateSelf(); }
    @Override public boolean isFilterBitmap() { return mPaint.isFilterBitmap(); }
    @Override public void setDither(boolean d) { mPaint.setDither(d); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { mPaint.setColorFilter(f); invalidateSelf(); }
    @Override public ColorFilter getColorFilter() { return mPaint.getColorFilter(); }
    /** (Hidden, as Android's.) */
    public void setXfermode(Xfermode x) { mPaint.setXfermode(x); invalidateSelf(); }
    @Override public void setAutoMirrored(boolean m) { if (mAutoMirrored != m) { mAutoMirrored = m; invalidateSelf(); } }
    @Override public boolean isAutoMirrored() { return mAutoMirrored; }
    private boolean mirrored() { return mAutoMirrored && getLayoutDirection() == android.util.LayoutDirection.RTL; }
    public Shader.TileMode getTileModeX() { return mTileX; }
    public Shader.TileMode getTileModeY() { return mTileY; }
    public void setTileModeX(Shader.TileMode m) { setTileModeXY(m, mTileY); }
    public void setTileModeY(Shader.TileMode m) { setTileModeXY(mTileX, m); }
    public void setTileModeXY(Shader.TileMode x, Shader.TileMode y) {
        if (mTileX == x && mTileY == y) return;
        mTileX = x;
        mTileY = y;
        mRebuildShader = true;
        invalidateSelf();
    }
    @Override public void setAlpha(int a) { mPaint.setAlpha(a); invalidateSelf(); }
    @Override public int getAlpha() { return mPaint.getAlpha(); }
    private int scaled(int v) { if (mBitmap == null) return -1; int d = mBitmap.getDensity(); return d == 0 || d == mTargetDensity ? v : (v * mTargetDensity + d / 2) / d; }
    @Override public int getIntrinsicWidth() { return mBitmap == null ? -1 : scaled(mBitmap.getWidth()); }
    @Override public int getIntrinsicHeight() { return mBitmap == null ? -1 : scaled(mBitmap.getHeight()); }
    /* Where it is drawn, and whether something under it shows through. */
    @Override public void getOutline(Outline o) {
        if (mTileX == null && mTileY == null) android.view.Gravity.apply(mGravity, getIntrinsicWidth(), getIntrinsicHeight(), getBounds(), mDst);
        else mDst.set(getBounds());
        o.setRect(mDst);
        o.setAlpha(mBitmap != null && !mBitmap.hasAlpha() ? mPaint.getAlpha() / 255f : 0f);
    }
    @Override public int getOpacity() {
        return mGravity != android.view.Gravity.FILL || mBitmap == null || mBitmap.hasAlpha() || mPaint.getAlpha() < 255 || mBaseAlpha < 1 ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE;
    }
    /*
     * Tiled, or with a shader an app gave its paint, the bounds are filled with the paint; else the bitmap is drawn where its gravity has it. A tile
     * of another density than the target's is as much larger or smaller as the bitmap alone would be.
     */
    @Override public void draw(Canvas c) {
        if (mBitmap == null || mBitmap.isRecycled()) return;
        if (mRebuildShader) {
            mPaint.setShader(mTileX == null && mTileY == null ? null
                : new BitmapShader(mBitmap, mTileX == null ? Shader.TileMode.CLAMP : mTileX, mTileY == null ? Shader.TileMode.CLAMP : mTileY));
            mRebuildShader = false;
        }
        final int alpha = mPaint.getAlpha();
        if (mBaseAlpha != 1) mPaint.setAlpha((int) (alpha * mBaseAlpha + 0.5f));
        boolean tinted = meglerTintOn(mPaint), mirrored = mirrored();
        if (mTileX == null && mTileY == null) android.view.Gravity.apply(mGravity, getIntrinsicWidth(), getIntrinsicHeight(), getBounds(), mDst);
        else mDst.set(getBounds());
        Shader shader = mPaint.getShader();
        if (mirrored) {
            c.save();
            c.scale(-1, 1, (mDst.left + mDst.right) / 2f, (mDst.top + mDst.bottom) / 2f);
        }
        if (shader == null) c.drawBitmap(mBitmap, null, mDst, mPaint);
        else {
            int d = mBitmap.getDensity();
            Matrix m = null;
            if (d != 0 && d != mTargetDensity) {
                m = new Matrix();
                m.setScale(mTargetDensity / (float) d, mTargetDensity / (float) d);
            }
            shader.setLocalMatrix(m);
            c.drawRect(mDst, mPaint);
        }
        if (mirrored) c.restore();
        if (tinted) mPaint.setColorFilter(null);
        if (mBaseAlpha != 1) mPaint.setAlpha(alpha);
    }
    /*
     * The constant state: the bitmap with its gravity, tiling, density, alpha, the paint's flags and the tint, as Android's
     * BitmapState holds them, as they are when the state is asked for; a copy has them all (and another Resources' density
     * where one is given). It had the bitmap alone: WhatsApp's dim slider gives Material's Slider a thumb whose icon is a
     * tinted <bitmap>, which the Slider copies through the state, and the copy was drawn untinted. (Taken when asked, not
     * when a copy is made: Resources keeps the state of an image it read first, and mutate() here is the drawable itself,
     * so what an app sets on that one after mutate() must not reach the copies Resources gives later.)
     */
    @Override protected ConstantState meglerState() { return new BitmapState(this); }
    static final class BitmapState extends ConstantState {
        private final Bitmap mBitmap;
        private final int mGravity, mDensity, mAlpha;
        private final Shader.TileMode mTileX, mTileY;
        private final float mBaseAlpha;
        private final boolean mAntiAlias, mFilter, mDither, mAutoMirrored;
        private final Xfermode mXfermode;
        private final android.content.res.ColorStateList mTint;
        private final BlendMode mTintMode;
        BitmapState(BitmapDrawable d) {
            mBitmap = d.mBitmap; mGravity = d.mGravity; mDensity = d.mTargetDensity; mAlpha = d.mPaint.getAlpha(); mBaseAlpha = d.mBaseAlpha;
            mTileX = d.mTileX; mTileY = d.mTileY;
            mAntiAlias = d.mPaint.isAntiAlias(); mFilter = d.mPaint.isFilterBitmap(); mDither = d.mPaint.isDither();
            mXfermode = d.mPaint.getXfermode(); mAutoMirrored = d.mAutoMirrored;
            mTint = d.mTintList; mTintMode = d.mTintMode;
        }
        @Override public Drawable newDrawable() { return newDrawable(null); }
        @Override public Drawable newDrawable(Resources r) {
            BitmapDrawable c = new BitmapDrawable(r, mBitmap);
            if (r == null) c.mTargetDensity = mDensity;
            c.mGravity = mGravity;
            c.mTileX = mTileX;
            c.mTileY = mTileY;
            c.mRebuildShader = mTileX != null || mTileY != null;
            c.mAutoMirrored = mAutoMirrored;
            c.mPaint.setXfermode(mXfermode);
            c.mPaint.setAntiAlias(mAntiAlias);
            c.mPaint.setFilterBitmap(mFilter);
            c.mPaint.setDither(mDither);
            c.mPaint.setAlpha(mAlpha);
            c.mBaseAlpha = mBaseAlpha;
            c.mTintList = mTint;
            c.mTintMode = mTintMode;
            return c;
        }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public void clearMutated() {}
    // ---- end of generated members
}

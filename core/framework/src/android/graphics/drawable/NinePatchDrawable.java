package android.graphics.drawable;

import android.content.res.Resources;
import android.graphics.*;

/**
 * A nine-patch as a drawable: the padding and the insets its picture says and its size, all at the density it is shown at. A patch made for
 * another density than the target's is drawn larger or smaller by a window's canvas, which has none of its own (NinePatch.meglerDraw for the others).
 */
public class NinePatchDrawable extends Drawable {
    private final NinePatch mPatch;
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    /* What it was made with, at the patch's density ... */
    private final Rect mSourcePadding, mSourceInsets;
    private int mTargetDensity;
    private boolean mAutoMirrored;
    /* ... and at the target's (measure). */
    private Rect mPadding, mOutlineInsets;
    private Insets mOpticalInsets = Insets.NONE;
    private float mOutlineRadius;
    private int mWidth, mHeight;

    public NinePatchDrawable(Resources r, Bitmap b, byte[] chunk, Rect padding, String src) { this(new NinePatch(b, chunk, src), padding, null, density(r, b.getDensity())); }
    public NinePatchDrawable(Resources r, Bitmap b, byte[] chunk, Rect padding, Rect opticalInsets, String src) { this(new NinePatch(b, chunk, src), padding, opticalInsets, density(r, b.getDensity())); }
    // Without Resources it is shown at its own density. Telegram builds its message bubbles with the first of these, in a try that keeps quiet: with it
    // missing it had no bubble, and every message cell drew neither bubble nor text, only the dates and the avatars (package 570).
    @Deprecated
    public NinePatchDrawable(Bitmap b, byte[] chunk, Rect padding, String src) { this(null, b, chunk, padding, src); }
    @Deprecated
    public NinePatchDrawable(NinePatch p) { this(null, p); }
    /* (A patch given as such has no padding for it: the chunk's is not asked, as on Android.) */
    public NinePatchDrawable(Resources r, NinePatch p) { this(p, new Rect(), null, density(r, p.getDensity())); }
    private NinePatchDrawable(NinePatch p, Rect padding, Rect insets, int target) {
        mPatch = p;
        mSourcePadding = padding == null ? null : new Rect(padding);
        mSourceInsets = insets == null ? null : new Rect(insets);
        mTargetDensity = target;
        measure();
    }
    private static int density(Resources r, int none) { return r == null ? none : resolveDensity(r, 0); }

    public void setTargetDensity(Canvas c) { setTargetDensity(c.getDensity()); }
    public void setTargetDensity(android.util.DisplayMetrics m) { setTargetDensity(m.densityDpi); }
    public void setTargetDensity(int density) {
        if (density == 0) density = android.util.DisplayMetrics.DENSITY_DEFAULT;
        if (mTargetDensity == density) return;
        mTargetDensity = density;
        measure();
        invalidateSelf();
    }
    private void measure() {
        int to = mTargetDensity, from = mPatch.getDensity() == 0 ? to : mPatch.getDensity();
        mWidth = scaleFromDensity(mPatch.getWidth(), from, to, true);
        mHeight = scaleFromDensity(mPatch.getHeight(), from, to, true);
        mPadding = scaled(mSourcePadding, from, to);
        Rect o = scaled(mSourceInsets, from, to);
        mOpticalInsets = o == null ? Insets.NONE : Insets.of(o);
        NinePatch.InsetStruct i = mPatch.getBitmap().getNinePatchInsets();
        mOutlineInsets = i == null ? null : NinePatch.InsetStruct.scaleInsets(i.outlineRect.left, i.outlineRect.top, i.outlineRect.right, i.outlineRect.bottom, from == to ? 1 : to / (float) from);
        mOutlineRadius = i == null ? 0 : from == to ? i.outlineRadius : scaleFromDensity(i.outlineRadius, from, to);
    }
    private static Rect scaled(Rect r, int from, int to) {
        return r == null ? null : new Rect(scaleFromDensity(r.left, from, to, true), scaleFromDensity(r.top, from, to, true),
                                           scaleFromDensity(r.right, from, to, true), scaleFromDensity(r.bottom, from, to, true));
    }

    private float mBaseAlpha = 1; // the XML's own, under the alpha it is given
    /** Megler: its XML's alpha, which what sets its alpha later does not take away. */
    public void meglerBaseAlpha(float a) { mBaseAlpha = a; invalidateSelf(); }
    private boolean mirrored() { return mAutoMirrored && getLayoutDirection() == android.util.LayoutDirection.RTL; }
    @Override public void setColorFilter(ColorFilter f) { mPaint.setColorFilter(f); invalidateSelf(); }
    @Override public ColorFilter getColorFilter() { return mPaint.getColorFilter(); }
    @Override public void draw(Canvas c) {
        final int alpha = mPaint.getAlpha();
        if (mBaseAlpha != 1) mPaint.setAlpha((int) (alpha * mBaseAlpha + 0.5f));
        boolean tinted = meglerTintOn(mPaint);
        Rect b = getBounds();
        int save = -1, from = mPatch.getDensity();
        if (c.getDensity() == 0 && from != 0 && from != mTargetDensity) {
            save = c.save();
            float k = mTargetDensity / (float) from;
            c.scale(k, k, b.left, b.top);
            b = new Rect(b.left, b.top, b.left + Math.round(b.width() / k), b.top + Math.round(b.height() / k));
        }
        if (mirrored()) {
            if (save < 0) save = c.save();
            c.scale(-1, 1, (b.left + b.right) / 2f, (b.top + b.bottom) / 2f);
        }
        mPatch.draw(c, b, mPaint);
        if (save >= 0) c.restoreToCount(save);
        if (tinted) mPaint.setColorFilter(null);
        if (mBaseAlpha != 1) mPaint.setAlpha(alpha);
    }

    /*
     * Megler: the constant state, which Android's has: the nine-patch and its padding, the alpha and the tint as they are
     * when the state is asked for (BitmapDrawable's says why then; a colour filter is each copy's own). Apps copy a
     * drawable through its state without asking whether there is one (DrawableWrapper has an instance), and Resources
     * keeps an image's state and gives every later asker a copy (loadDrawable), so the image of a nine-patch is read and
     * kept once, not once for each view that has it as a background.
     */
    private NinePatchState mMeglerState;
    /* (The state it gave last, as long as nothing has changed: asked twice it is the same one, as Android's is.) */
    @Override protected ConstantState meglerState() {
        NinePatchState s = mMeglerState;
        if (s == null || !s.still(this)) mMeglerState = s = new NinePatchState(this);
        return s;
    }
    static final class NinePatchState extends ConstantState {
        private final NinePatch mPatch;
        private final Rect mPadding, mInsets;
        private final int mAlpha, mDensity;
        private final float mBaseAlpha;
        private final boolean mFilter, mDither, mAutoMirrored;
        private final android.content.res.ColorStateList mTint;
        private final BlendMode mTintMode;
        NinePatchState(NinePatchDrawable d) {
            mPatch = d.mPatch; mPadding = d.mSourcePadding; mInsets = d.mSourceInsets;
            mAlpha = d.getAlpha(); mDensity = d.mTargetDensity; mBaseAlpha = d.mBaseAlpha;
            mFilter = d.mPaint.isFilterBitmap(); mDither = d.mPaint.isDither(); mAutoMirrored = d.mAutoMirrored;
            mTint = d.mTintList; mTintMode = d.mTintMode;
        }
        boolean still(NinePatchDrawable d) {
            return mAlpha == d.getAlpha() && mBaseAlpha == d.mBaseAlpha && mDensity == d.mTargetDensity && mFilter == d.mPaint.isFilterBitmap() && mDither == d.mPaint.isDither()
                && mAutoMirrored == d.mAutoMirrored && mTint == d.mTintList && mTintMode == d.mTintMode;
        }
        @Override public Drawable newDrawable() { return newDrawable(null); }
        @Override public Drawable newDrawable(Resources r) {
            NinePatchDrawable d = new NinePatchDrawable(mPatch, mPadding, mInsets, r == null ? mDensity : resolveDensity(r, 0));
            d.mPaint.setAlpha(mAlpha);
            d.mBaseAlpha = mBaseAlpha;
            d.mPaint.setFilterBitmap(mFilter);
            d.mPaint.setDither(mDither);
            d.mAutoMirrored = mAutoMirrored;
            d.mTintList = mTint;
            d.mTintMode = mTintMode;
            return d;
        }
    }

    @Override public boolean getPadding(Rect p) {
        if (mPadding == null) return super.getPadding(p);
        p.set(mPadding);
        return (p.left | p.top | p.right | p.bottom) != 0;
    }
    /** What the compiled picture says of its shape; none said, its bounds, through which light goes. */
    @Override public void getOutline(Outline o) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        if (mOutlineInsets == null) { super.getOutline(o); return; }
        o.setRoundRect(b.left + mOutlineInsets.left, b.top + mOutlineInsets.top, b.right - mOutlineInsets.right, b.bottom - mOutlineInsets.bottom, mOutlineRadius);
        o.setAlpha(mPatch.getBitmap().getNinePatchInsets().outlineAlpha * getAlpha() / 255f);
    }
    @Override public Insets getOpticalInsets() {
        Insets i = mOpticalInsets;
        return mirrored() ? Insets.of(i.right, i.top, i.left, i.bottom) : i;
    }
    @Override public int getIntrinsicWidth() { return mWidth; }
    @Override public int getIntrinsicHeight() { return mHeight; }
    @Override public int getOpacity() { return mPatch.hasAlpha() || mPaint.getAlpha() < 255 || mBaseAlpha < 1 ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE; }
    @Override public Region getTransparentRegion() { return mPatch.getTransparentRegion(getBounds()); }
    @Override public void setAlpha(int a) { mPaint.setAlpha(a); invalidateSelf(); }
    @Override public int getAlpha() { return mPaint.getAlpha(); }
    @Override public void setDither(boolean d) { mPaint.setDither(d); invalidateSelf(); }
    @Override public void setFilterBitmap(boolean f) { mPaint.setFilterBitmap(f); invalidateSelf(); }
    @Override public boolean isFilterBitmap() { return mPaint.isFilterBitmap(); }
    @Override public void setAutoMirrored(boolean m) { if (mAutoMirrored != m) { mAutoMirrored = m; invalidateSelf(); } }
    @Override public boolean isAutoMirrored() { return mAutoMirrored; }
    public Paint getPaint() { return mPaint; }
    public void clearMutated() {}
}

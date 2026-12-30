package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.*;

public abstract class Drawable {
    public interface Callback {
        void invalidateDrawable(Drawable who);
        void scheduleDrawable(Drawable who, Runnable what, long when);
        void unscheduleDrawable(Drawable who, Runnable what);
    }
    public static abstract class ConstantState {
        public abstract Drawable newDrawable();
        public Drawable newDrawable(Resources res) { return newDrawable(); }
        public Drawable newDrawable(Resources res, Resources.Theme t) { return newDrawable(res); }
        public int getChangingConfigurations() { return 0; }
        public boolean canApplyTheme() { return false; }
    }
    private static final Rect ZERO = new Rect();
    private final Rect mBounds = new Rect();
    private int[] mState = android.util.StateSet.WILD_CARD;
    private int mLevel, mChangingConfigurations, mLayoutDirection;
    private boolean mVisible = true;
    private java.lang.ref.WeakReference<Callback> mCallback;
    protected ColorStateList mTintList;
    protected BlendMode mTintMode = BlendMode.SRC_IN;
    protected ColorFilter mColorFilter;

    public abstract void draw(Canvas c);
    public void setAlpha(int a) {}
    public int getAlpha() { return 255; }
    public void setColorFilter(ColorFilter f) { mColorFilter = f; invalidateSelf(); }
    public void setColorFilter(int color, PorterDuff.Mode m) { setColorFilter(new PorterDuffColorFilter(color, m)); }
    public ColorFilter getColorFilter() { return mColorFilter; }
    public void clearColorFilter() { setColorFilter(null); }
    public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    public void setBounds(int l, int t, int r, int b) {
        if (mBounds.left != l || mBounds.top != t || mBounds.right != r || mBounds.bottom != b) {
            mBounds.set(l, t, r, b);
            onBoundsChange(mBounds);
        }
    }
    public void setBounds(Rect r) { setBounds(r.left, r.top, r.right, r.bottom); }
    public final void copyBounds(Rect out) { out.set(mBounds); }
    public final Rect copyBounds() { return new Rect(mBounds); }
    public final Rect getBounds() { return mBounds; }
    public Rect getDirtyBounds() { return mBounds; }
    protected void onBoundsChange(Rect b) {}

    public void setChangingConfigurations(int c) { mChangingConfigurations = c; }
    public int getChangingConfigurations() { return mChangingConfigurations; }
    public void setDither(boolean d) {}
    public void setFilterBitmap(boolean f) {}
    public boolean isFilterBitmap() { return false; }
    public final void setCallback(Callback cb) { mCallback = cb == null ? null : new java.lang.ref.WeakReference<>(cb); }
    public Callback getCallback() { return mCallback == null ? null : mCallback.get(); }
    public void invalidateSelf() { Callback c = getCallback(); if (c != null) c.invalidateDrawable(this); }
    public void scheduleSelf(Runnable what, long when) { Callback c = getCallback(); if (c != null) c.scheduleDrawable(this, what, when); }
    public void unscheduleSelf(Runnable what) { Callback c = getCallback(); if (c != null) c.unscheduleDrawable(this, what); }
    public int getLayoutDirection() { return mLayoutDirection; }
    public final boolean setLayoutDirection(int d) { if (mLayoutDirection == d) return false; mLayoutDirection = d; return onLayoutDirectionChanged(d); }
    public boolean onLayoutDirectionChanged(int d) { return false; }
    public void setAutoMirrored(boolean m) {}
    public boolean isAutoMirrored() { return false; }

    public void setTint(int c) { setTintList(ColorStateList.valueOf(c)); }
    public void setTintList(ColorStateList t) { mTintList = t; updateTint(); invalidateSelf(); }
    /*
     * The tint's mode, by either of its two names. Each tells the other, as Android's do, and neither goes round: a drawable that has one of
     * them of its own -- an app's has setTintMode, those that hold others here have setTintBlendMode -- is told by both. (setTintBlendMode did
     * nothing; 11 of 31 apps call it.)
     */
    private boolean mInTintMode, mInTintBlendMode;
    public void setTintMode(PorterDuff.Mode m) {
        if (mInTintMode) return;
        mInTintMode = true;
        BlendMode b = megler.Tint.blend(m);
        setTintBlendMode(b != null ? b : BlendMode.SRC_IN);
        mInTintMode = false;
    }
    public void setTintBlendMode(BlendMode m) {
        if (mInTintBlendMode) return;
        mInTintBlendMode = true;
        mTintMode = m != null ? m : BlendMode.SRC_IN;
        PorterDuff.Mode p = BlendMode.blendModeToPorterDuffMode(m);
        setTintMode(p != null ? p : PorterDuff.Mode.SRC_IN);
        mInTintBlendMode = false;
        updateTint();
        invalidateSelf();
    }
    /** The tint as a colour filter for this state, or the colour filter set; subclasses draw with it. */
    protected ColorFilter meglerTintFilter() {
        if (mColorFilter != null) return mColorFilter;
        if (mTintList == null) return null;
        return new BlendModeColorFilter(mTintList.getColorForState(getState(), mTintList.getDefaultColor()), mTintMode);
    }
    /*
     * For a drawable whose paint an app can have (getPaint): a colour filter is the paint's own, whoever put it there, and the tint's goes on it
     * for one drawing, where it has none. True: it was put on, and is to be taken off after the drawing. (The paint's was written over at every
     * drawing: an icon greyed with getPaint().setColorFilter had its own colours.)
     */
    boolean meglerTintOn(Paint paint) {
        if (mTintList == null || paint.getColorFilter() != null) return false;
        paint.setColorFilter(meglerTintFilter());
        return true;
    }
    void updateTint() {}
    public void setHotspot(float x, float y) {}
    public void setHotspotBounds(int l, int t, int r, int b) {}
    public void getHotspotBounds(Rect out) { out.set(mBounds); }

    public boolean isStateful() { return mTintList != null && mTintList.isStateful(); }
    /** Whether what is drawn says itself that the focus is there (View draws a highlight where nothing does). */
    public boolean hasFocusStateSpecified() { return mTintList != null && mTintList.hasFocusStateSpecified(); }
    public boolean setState(int[] state) {
        if (!java.util.Arrays.equals(mState, state)) { mState = state; return onStateChange(state); }
        return false;
    }
    public int[] getState() { return mState; }
    protected boolean onStateChange(int[] state) { if (mTintList != null && mTintList.isStateful()) { invalidateSelf(); return true; } return false; }
    public void jumpToCurrentState() {}
    public Drawable getCurrent() { return this; }
    public final boolean setLevel(int level) { if (mLevel != level) { mLevel = level; return onLevelChange(level); } return false; }
    public final int getLevel() { return mLevel; }
    protected boolean onLevelChange(int level) { return false; }
    public boolean setVisible(boolean visible, boolean restart) { boolean changed = mVisible != visible; mVisible = visible; if (changed) invalidateSelf(); return changed; }
    public final boolean isVisible() { return mVisible; }
    public int getIntrinsicWidth() { return -1; }
    public int getIntrinsicHeight() { return -1; }
    public int getMinimumWidth() { int w = getIntrinsicWidth(); return w > 0 ? w : 0; }
    public int getMinimumHeight() { int h = getIntrinsicHeight(); return h > 0 ? h : 0; }
    public boolean getPadding(Rect padding) { padding.set(0, 0, 0, 0); return false; }
    public Insets getOpticalInsets() { return Insets.NONE; }
    public void getOutline(Outline o) { o.setRect(getBounds()); o.setAlpha(0); }
    /**
     * Megler: what the drawables of one resource have in common until they are made their own (mutate): one constant state, as Android's Resources hands
     * out drawables of one state from its cache. An app asks it which picture a view has -- "is this button the filled star?" -- by
     * view.getDrawable().getConstantState() == getDrawable(R.drawable.star).getConstantState(), and it never was. A copy is of the one that was asked last.
     */
    public static final class Same extends ConstantState {
        private ConstantState now;
        @Override public Drawable newDrawable() { return now.newDrawable(); }
        @Override public Drawable newDrawable(Resources res) { return now.newDrawable(res); }
        @Override public Drawable newDrawable(Resources res, Resources.Theme t) { return now.newDrawable(res, t); }
        @Override public int getChangingConfigurations() { return now.getChangingConfigurations(); }
        @Override public boolean canApplyTheme() { return now.canApplyTheme(); }
    }
    private Same mMeglerSame;
    public final void meglerSame(Same s) { mMeglerSame = s; }
    public Drawable mutate() { mMeglerSame = null; return this; }
    /* (A container's has its children, which an app may change by it: each its own.) */
    public ConstantState getConstantState() {
        final ConstantState own = meglerState();
        if (mMeglerSame == null || own == null || own instanceof DrawableContainer.DrawableContainerState) return own;
        mMeglerSame.now = own;
        return mMeglerSame;
    }
    /** This kind's constant state, null where it has none. */
    protected ConstantState meglerState() { return null; }
    public boolean canApplyTheme() { return false; }
    public void applyTheme(Resources.Theme t) {}
    public Region getTransparentRegion() { return null; }
    // As Android's: the one without a theme calls the one with, never the other way round. A drawable that overrides both
    // and calls super from each (Material's FocusRingDrawable, in Google's Clock) went round between them until the stack
    // ran out (StackOverflowError, 12157 frames).
    public void inflate(Resources r, org.xmlpull.v1.XmlPullParser p, android.util.AttributeSet a) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException { inflate(r, p, a, null); }
    public void inflate(Resources r, org.xmlpull.v1.XmlPullParser p, android.util.AttributeSet a, Resources.Theme t) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {}

    public static int resolveOpacity(int a, int b) { if (a == b) return a; if (a == PixelFormat.UNKNOWN || b == PixelFormat.UNKNOWN) return PixelFormat.UNKNOWN; if (a == PixelFormat.TRANSLUCENT || b == PixelFormat.TRANSLUCENT) return PixelFormat.TRANSLUCENT; if (a == PixelFormat.TRANSPARENT || b == PixelFormat.TRANSPARENT) return PixelFormat.TRANSPARENT; return PixelFormat.OPAQUE; }
    /*
     * A picture read by the app itself, as Android's: a nine-patch where the picture is one, scaled from the density its value says. Without resources
     * there is no density to show it at but the default's: it is as large as its pixels at 160 dots an inch.
     */
    public static Drawable createFromStream(java.io.InputStream in, String src) { return createFromResourceStream(null, null, in, src); }
    public static Drawable createFromPath(String path) {
        if (path == null) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(path)) { return createFromStream(in, path); } catch (java.io.IOException e) { return null; }
    }
    public static Drawable createFromResourceStream(Resources res, android.util.TypedValue v, java.io.InputStream in, String src) { return createFromResourceStream(res, v, in, src, null); }
    public static Drawable createFromResourceStream(Resources res, android.util.TypedValue v, java.io.InputStream in, String src, BitmapFactory.Options o) {
        if (in == null) return null;
        if (o == null) {
            // (A picture that moves, as since Android 9: it stands at its first frame till it is started.)
            final byte[] all;
            try { all = android.graphics.ImageDecoder.meglerReadAll(in); } catch (java.io.IOException e) { return null; }
            final megler.AnimatedPicture moving = megler.AnimatedPicture.of(all, false);
            if (moving != null)
                return new AnimatedImageDrawable(moving, moving.width, moving.height, v == null ? android.util.DisplayMetrics.DENSITY_DEVICE_STABLE
                    : v.density == android.util.TypedValue.DENSITY_NONE ? 0 : v.density == android.util.TypedValue.DENSITY_DEFAULT ? android.util.DisplayMetrics.DENSITY_DEFAULT : v.density,
                    res != null ? res.getDisplayMetrics().densityDpi : android.util.DisplayMetrics.DENSITY_DEVICE_STABLE, null, null);
            in = new java.io.ByteArrayInputStream(all);
            o = new BitmapFactory.Options();
        }
        o.inScreenDensity = resolveDensity(res, 0);
        Rect pad = new Rect();
        Bitmap b = BitmapFactory.decodeResourceStream(res, v, in, pad, o);
        return b == null ? null : meglerOf(res, b, pad, src);
    }
    /** Megler: a decoded picture as a drawable: a nine-patch where it is one (padding: BitmapFactory's outPadding), otherwise a bitmap's. */
    public static Drawable meglerOf(Resources res, Bitmap b, Rect padding, String src) {
        byte[] chunk = b.getNinePatchChunk();
        if (!NinePatch.isNinePatchChunk(chunk)) return new BitmapDrawable(res, b);
        Rect insets = new Rect();
        b.getOpticalInsets(insets);
        return new NinePatchDrawable(res, b, chunk, padding, insets, src);
    }
    /* The density something is shown at: the resources', or the one given, or the default. */
    static int resolveDensity(Resources r, int density) {
        if (r != null) density = r.getDisplayMetrics().densityDpi;
        return density == 0 ? android.util.DisplayMetrics.DENSITY_DEFAULT : density;
    }
    static float scaleFromDensity(float size, int from, int to) { return size * to / from; }
    /* (A size -- `size` -- is rounded, and never to nothing; an offset is cut.) */
    static int scaleFromDensity(int pixels, int from, int to, boolean size) {
        if (pixels == 0 || from == to) return pixels;
        float v = pixels * to / (float) from;
        if (!size) return (int) v;
        int r = Math.round(v);
        return r != 0 ? r : pixels > 0 ? 1 : -1;
    }
    public static Drawable createFromXml(Resources r, org.xmlpull.v1.XmlPullParser p) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException { return createFromXml(r, p, null); }
    public static Drawable createFromXml(Resources r, org.xmlpull.v1.XmlPullParser p, Resources.Theme t) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException { return r.meglerInflateDrawable(p, t); }
    /*
     * The drawable of the element the parser is on, and of an XML at a density, as Android's: a drawable that holds others
     * inflates each child so -- AndroidX's AnimatedStateListDrawableCompat and Material's drawables, in 89 of 205 apps
     * (stubaudit, 2026-11-23). They answered null, and an <item> of no drawable is an XmlPullParserException there.
     */
    public static Drawable createFromXmlInner(Resources r, org.xmlpull.v1.XmlPullParser p, android.util.AttributeSet a) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException { return createFromXmlInner(r, p, a, null); }
    public static Drawable createFromXmlInner(Resources r, org.xmlpull.v1.XmlPullParser p, android.util.AttributeSet a, Resources.Theme t) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException { return megler.ResInflate.inner(r, p, t); }
    public static Drawable createFromXmlForDensity(Resources r, org.xmlpull.v1.XmlPullParser p, int density, Resources.Theme t) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException { return createFromXml(r, p, t); }
    /* A drawable's attributes, themed where there is a theme (as AndroidX's TypedArrayUtils.obtainAttributes). */
    protected static android.content.res.TypedArray obtainAttributes(Resources r, Resources.Theme t, android.util.AttributeSet a, int[] attrs) { return t == null ? r.obtainAttributes(a, attrs) : t.obtainStyledAttributes(a, attrs, 0, 0); }
    /* An XML's android:tintMode value as a mode, as Android's parses it. */
    public static PorterDuff.Mode parseTintMode(int value, PorterDuff.Mode defaultMode) {
        switch (value) {
        case 3: return PorterDuff.Mode.SRC_OVER;
        case 5: return PorterDuff.Mode.SRC_IN;
        case 9: return PorterDuff.Mode.SRC_ATOP;
        case 14: return PorterDuff.Mode.MULTIPLY;
        case 15: return PorterDuff.Mode.SCREEN;
        case 16: return PorterDuff.Mode.ADD;
        default: return defaultMode;
        }
    }
    public static BlendMode parseBlendMode(int value, BlendMode defaultMode) {
        PorterDuff.Mode m = parseTintMode(value, null);
        return m == null ? defaultMode : megler.Tint.blend(m);
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected int mSrcDensityOverride;
    public void setXfermode(android.graphics.Xfermode p0) {}
    // ---- end of generated members
}

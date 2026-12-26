// Overlay of core/framework/src/android/widget/ProgressBar.java (tools/build-framework.sh).
// It differs in what getIndeterminateDrawable gives when the app set no indeterminate drawable: a drawable (Spinner below)
// that draws the original's own spinner, coloured by a colour filter or tint set on it; the original gave null. onMeasure
// and onDraw do with it what they did with none, and setIndeterminateDrawable(null) puts it back.
//
// Why. On Android a ProgressBar always has one, from its style (progress_medium_material, an animated vector), and apps
// colour it: Instagram's follow button on a profile does getIndeterminateDrawable().setColorFilter(...) and throws
// "Required value was null" when there is none (FollowChainingButton.A01), which ended the app on opening one's profile.
// But a subclass that overrides getIndeterminateDrawable gets null, as Android, whose style for it gives none, has it:
// Material's progress indicators override it to cast what it gives to their own drawable, and Organic Maps'
// LinearProgressIndicator ended on "ClassCastException: ProgressBar$Spinner" as it was made. And a drawable the app gives
// that animates itself (Animatable: Material's) is drawn as it is, not turned as the original turns one that does not.
// And the theme's accent, when it is a colour file, is read from the value the theme gives (Resources.loadColorStateList),
// not asked for by its number, for which a platform colour of Android 12's would be given in its stead.
// And the tints (megler.Tint): see setIndeterminateTintList. Everything else is the original's, unchanged.
package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.AttributeSet;
import android.view.View;

/**
 * Determinate bars draw the app's progressDrawable (a layer list whose progress layer is clipped by level) when it gives one,
 * else a plain Material track; indeterminate ones spin a Material arc (or a horizontal sweep) unless the app supplied a drawable.
 */
public class ProgressBar extends View {
    private static final int MAX_LEVEL = 10000;
    int mMinWidth = 24, mMaxWidth = 48, mMinHeight = 24, mMaxHeight = 48;
    private int mProgress, mSecondaryProgress, mMax = 100, mMin;
    private boolean mIndeterminate, mOnlyIndeterminate, mHorizontal, mAppDrawable, mAppIndeterminate;
    private Drawable mProgressDrawable, mIndeterminateDrawable, mCurrentDrawable;
    private megler.Tint mProgressTint, mProgressBgTint, mSecondaryTint, mIndeterminateTint;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private long mStart = android.os.SystemClock.uptimeMillis();
    private boolean mAnimating;
    private final Spinner mSpinner = new Spinner();
    public ProgressBar(Context c) { this(c, null); }
    public ProgressBar(Context c, AttributeSet a) { this(c, a, android.R.attr.progressBarStyle); }
    public ProgressBar(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public ProgressBar(Context c, AttributeSet attrs, int s, int r) {
        super(c, attrs, s, r);
        float d = c.getResources().getDisplayMetrics().density;
        mMinWidth = mMinHeight = (int) (24 * d); mMaxWidth = mMaxHeight = (int) (48 * d);
        mHorizontal = s == android.R.attr.progressBarStyleHorizontal;
        if (attrs != null) for (int i = 0; i < attrs.getAttributeCount(); i++) if ("style".equals(attrs.getAttributeName(i))) { String v = attrs.getAttributeValue(i); if (v != null && v.toLowerCase().contains("horizontal")) mHorizontal = true; }
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.ProgressBar, s, r);
        Drawable pd = null;
        try { pd = a.getDrawable(megler.S.ProgressBar_progressDrawable); } catch (RuntimeException e) {}
        if (pd != null) { mHorizontal = true; setProgressDrawable(pd); }
        Drawable id = null;
        try { id = a.getDrawable(megler.S.ProgressBar_indeterminateDrawable); } catch (RuntimeException e) {}
        // the platform's own indeterminate drawables are animated vectors Megler draws itself; take the app's
        if (id != null && !(id instanceof Animatable) || id instanceof AnimationDrawable) { mIndeterminateDrawable = id; mAppIndeterminate = true; id.setCallback(this); }
        else { mIndeterminateDrawable = mSpinner; mSpinner.setCallback(this); }
        mMinWidth = a.getDimensionPixelSize(megler.S.ProgressBar_minWidth, mMinWidth);
        mMaxWidth = a.getDimensionPixelSize(megler.S.ProgressBar_maxWidth, mMaxWidth);
        mMinHeight = a.getDimensionPixelSize(megler.S.ProgressBar_minHeight, mMinHeight);
        mMaxHeight = a.getDimensionPixelSize(megler.S.ProgressBar_maxHeight, mMaxHeight);
        if (mHorizontal && !a.hasValue(megler.S.ProgressBar_minHeight)) { mMinHeight = (int) (4 * d); mMaxHeight = (int) (16 * d); }
        mMin = a.getInt(megler.S.ProgressBar_min, 0);
        mMax = a.getInt(megler.S.ProgressBar_max, 100);
        mProgress = a.getInt(megler.S.ProgressBar_progress, 0);
        mSecondaryProgress = a.getInt(megler.S.ProgressBar_secondaryProgress, 0);
        mOnlyIndeterminate = a.getBoolean(megler.S.ProgressBar_indeterminateOnly, false);
        mIndeterminate = mOnlyIndeterminate || a.getBoolean(megler.S.ProgressBar_indeterminate, !mHorizontal);
        mProgressTint = megler.Tint.of(a, megler.S.ProgressBar_progressTint, megler.S.ProgressBar_progressTintMode);
        mProgressBgTint = megler.Tint.of(a, megler.S.ProgressBar_progressBackgroundTint, megler.S.ProgressBar_progressBackgroundTintMode);
        mSecondaryTint = megler.Tint.of(a, megler.S.ProgressBar_secondaryProgressTint, megler.S.ProgressBar_secondaryProgressTintMode);
        mIndeterminateTint = megler.Tint.of(a, megler.S.ProgressBar_indeterminateTint, megler.S.ProgressBar_indeterminateTintMode);
        a.recycle();
        if (!mHorizontal) mIndeterminate = true;
        applyProgressTints();
        applyIndeterminateTint();
        refreshProgress();
    }
    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    public synchronized boolean isIndeterminate() { return mIndeterminate; }
    public synchronized void setIndeterminate(boolean i) { if ((!mOnlyIndeterminate || i) && i != mIndeterminate) { mIndeterminate = i; if (i) startAnimation(); else stopAnimation(); invalidate(); } }
    public Drawable getIndeterminateDrawable() { return mIndeterminateDrawable == mSpinner && overridesIndeterminate() ? null : mIndeterminateDrawable; }
    private static final java.util.Map<Class<?>, Boolean> sOverrides = new java.util.concurrent.ConcurrentHashMap<>();
    /* Whether this view's class overrides getIndeterminateDrawable (a covariant override's bridge method counts). */
    private boolean overridesIndeterminate() {
        Class<?> k = getClass();
        if (k == ProgressBar.class) return false;
        Boolean o = sOverrides.get(k);
        if (o == null) {
            try {
                o = k.getMethod("getIndeterminateDrawable").getDeclaringClass() != ProgressBar.class;
            } catch (NoSuchMethodException e) {
                o = false;
            }
            sOverrides.put(k, o);
        }
        return o;
    }
    public void setIndeterminateDrawable(Drawable d) { if (mIndeterminateDrawable != null) mIndeterminateDrawable.setCallback(null); mAppIndeterminate = d != null && d != mSpinner; mIndeterminateDrawable = d != null ? d : mSpinner; mIndeterminateDrawable.setCallback(this); applyIndeterminateTint(); requestLayout(); }
    public void setIndeterminateDrawableTiled(Drawable d) { setIndeterminateDrawable(d); }
    /*
     * The tints, each of the drawable's layer of its own, as Android's ProgressTintInfo keeps them: put on what is there and on what is set
     * later, taken off by a null. (The modes did nothing, nor did the secondary progress' tint; a bar whose drawable came after its tint, or
     * was no list of layers, had none.) The spinner drawn here where the app gave no drawable takes its colours alone.
     */
    private static megler.Tint tint(megler.Tint t) { return t != null ? t : new megler.Tint(); }
    public void setIndeterminateTintList(ColorStateList t) { mIndeterminateTint = tint(mIndeterminateTint).colours(t); applyIndeterminateTint(); }
    public ColorStateList getIndeterminateTintList() { return megler.Tint.colours(mIndeterminateTint); }
    public void setIndeterminateTintMode(PorterDuff.Mode m) { setIndeterminateTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getIndeterminateTintMode() { return megler.Tint.porterDuff(mIndeterminateTint); }
    public void setIndeterminateTintBlendMode(BlendMode m) { mIndeterminateTint = tint(mIndeterminateTint).mode(m); applyIndeterminateTint(); }
    public BlendMode getIndeterminateTintBlendMode() { return megler.Tint.mode(mIndeterminateTint); }
    private void applyIndeterminateTint() {
        if (mIndeterminateDrawable != null && mIndeterminateDrawable != mSpinner) mIndeterminateDrawable = megler.Tint.apply(mIndeterminateTint, mIndeterminateDrawable, getDrawableState());
        invalidate();
    }
    private void applyProgressTints() {
        applyProgressTint(mProgressTint, android.R.id.progress, true);
        applyProgressTint(mProgressBgTint, android.R.id.background, false);
        applyProgressTint(mSecondaryTint, android.R.id.secondaryProgress, false);
    }
    /* (The progress' tint is the whole drawable's where that has no such layer.) */
    private void applyProgressTint(megler.Tint t, int id, boolean whole) {
        if (t != null && mProgressDrawable != null) {
            mProgressDrawable = mProgressDrawable.mutate();
            Drawable on = layer(id);
            megler.Tint.apply(t, on == null && whole ? mProgressDrawable : on, getDrawableState());
        }
        invalidate();
    }
    public Drawable getProgressDrawable() { return mProgressDrawable; }
    public void setProgressDrawable(Drawable d) {
        if (mProgressDrawable == d) return;
        if (mProgressDrawable != null) mProgressDrawable.setCallback(null);
        mProgressDrawable = d; mAppDrawable = d != null;
        if (d != null) { d.setCallback(this); if (d.isStateful()) d.setState(getDrawableState()); int h = d.getMinimumHeight(); if (mMaxHeight < h) { mMaxHeight = h; requestLayout(); } applyProgressTints(); }
        updateDrawableBounds(getWidth(), getHeight());
        refreshProgress();
    }
    public void setProgressDrawableTiled(Drawable d) { setProgressDrawable(d); }
    public Drawable getCurrentDrawable() { return mIndeterminate ? mIndeterminateDrawable : mProgressDrawable; }
    public void setProgressTintList(ColorStateList t) { mProgressTint = tint(mProgressTint).colours(t); applyProgressTint(mProgressTint, android.R.id.progress, true); }
    public ColorStateList getProgressTintList() { return megler.Tint.colours(mProgressTint); }
    public void setProgressTintMode(PorterDuff.Mode m) { setProgressTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getProgressTintMode() { return megler.Tint.porterDuff(mProgressTint); }
    public void setProgressTintBlendMode(BlendMode m) { mProgressTint = tint(mProgressTint).mode(m); applyProgressTint(mProgressTint, android.R.id.progress, true); }
    public BlendMode getProgressTintBlendMode() { return megler.Tint.mode(mProgressTint); }
    public void setProgressBackgroundTintList(ColorStateList t) { mProgressBgTint = tint(mProgressBgTint).colours(t); applyProgressTint(mProgressBgTint, android.R.id.background, false); }
    public ColorStateList getProgressBackgroundTintList() { return megler.Tint.colours(mProgressBgTint); }
    public void setProgressBackgroundTintMode(PorterDuff.Mode m) { setProgressBackgroundTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getProgressBackgroundTintMode() { return megler.Tint.porterDuff(mProgressBgTint); }
    public void setProgressBackgroundTintBlendMode(BlendMode m) { mProgressBgTint = tint(mProgressBgTint).mode(m); applyProgressTint(mProgressBgTint, android.R.id.background, false); }
    public BlendMode getProgressBackgroundTintBlendMode() { return megler.Tint.mode(mProgressBgTint); }
    public void setSecondaryProgressTintList(ColorStateList t) { mSecondaryTint = tint(mSecondaryTint).colours(t); applyProgressTint(mSecondaryTint, android.R.id.secondaryProgress, false); }
    public ColorStateList getSecondaryProgressTintList() { return megler.Tint.colours(mSecondaryTint); }
    public void setSecondaryProgressTintMode(PorterDuff.Mode m) { setSecondaryProgressTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getSecondaryProgressTintMode() { return megler.Tint.porterDuff(mSecondaryTint); }
    public void setSecondaryProgressTintBlendMode(BlendMode m) { mSecondaryTint = tint(mSecondaryTint).mode(m); applyProgressTint(mSecondaryTint, android.R.id.secondaryProgress, false); }
    public BlendMode getSecondaryProgressTintBlendMode() { return megler.Tint.mode(mSecondaryTint); }
    public void setInterpolator(Context c, int r) {}
    public void setInterpolator(android.view.animation.Interpolator i) {}
    public android.view.animation.Interpolator getInterpolator() { return null; }
    private Drawable layer(int id) { return mProgressDrawable instanceof LayerDrawable ? ((LayerDrawable) mProgressDrawable).findDrawableByLayerId(id) : null; }
    private void refreshProgress() {
        if (mProgressDrawable != null) {
            int range = mMax - mMin;
            float scale = range > 0 ? (mProgress - mMin) / (float) range : 0, scale2 = range > 0 ? (mSecondaryProgress - mMin) / (float) range : 0;
            if (mProgressDrawable instanceof LayerDrawable) {
                Drawable p = layer(android.R.id.progress), sp = layer(android.R.id.secondaryProgress);
                if (p != null) p.setLevel((int) (scale * MAX_LEVEL)); else mProgressDrawable.setLevel((int) (scale * MAX_LEVEL));
                if (sp != null) sp.setLevel((int) (scale2 * MAX_LEVEL));
            } else mProgressDrawable.setLevel((int) (scale * MAX_LEVEL));
        }
        invalidate();
    }
    void onProgressRefresh(float scale, boolean fromUser, int progress) {}
    public synchronized void setProgress(int p) { setProgressInternal(p, false, false); }
    public void setProgress(int p, boolean animate) { setProgressInternal(p, false, animate); }
    synchronized boolean setProgressInternal(int p, boolean fromUser, boolean animate) {
        if (mIndeterminate) return false;
        p = Math.max(mMin, Math.min(mMax, p));
        if (p == mProgress) return false;
        mProgress = p;
        refreshProgress();
        onProgressRefresh(getScale(), fromUser, p);
        return true;
    }
    float getScale() { int range = mMax - mMin; return range > 0 ? (mProgress - mMin) / (float) range : 0; }
    public synchronized void setSecondaryProgress(int p) { if (mIndeterminate) return; p = Math.max(mMin, Math.min(mMax, p)); if (p != mSecondaryProgress) { mSecondaryProgress = p; refreshProgress(); } }
    public synchronized int getProgress() { return mIndeterminate ? 0 : mProgress; }
    public synchronized int getSecondaryProgress() { return mIndeterminate ? 0 : mSecondaryProgress; }
    public synchronized int getMin() { return mMin; }
    public synchronized int getMax() { return mMax; }
    public synchronized void setMin(int m) { if (m > mMax) m = mMax; if (m != mMin) { mMin = m; if (mProgress < m) mProgress = m; refreshProgress(); } }
    public synchronized void setMax(int m) { if (m < mMin) m = mMin; if (m != mMax) { mMax = m; if (mProgress > m) mProgress = m; refreshProgress(); } }
    public final synchronized void incrementProgressBy(int d) { setProgress(mProgress + d); }
    public final synchronized void incrementSecondaryProgressBy(int d) { setSecondaryProgress(mSecondaryProgress + d); }
    public boolean isAnimating() { return mAnimating; }
    void startAnimation() { if (getVisibility() != VISIBLE || getWindowVisibility() != VISIBLE) return; mAnimating = true; if (mIndeterminateDrawable instanceof Animatable) ((Animatable) mIndeterminateDrawable).start(); postInvalidateOnAnimation(); }
    void stopAnimation() { mAnimating = false; if (mIndeterminateDrawable instanceof Animatable) ((Animatable) mIndeterminateDrawable).stop(); }
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (mIndeterminate) startAnimation(); }
    @Override protected void onDetachedFromWindow() { stopAnimation(); super.onDetachedFromWindow(); }
    @Override protected void onVisibilityChanged(View v, int vis) { super.onVisibilityChanged(v, vis); if (mIndeterminate) { if (vis == VISIBLE && getVisibility() == VISIBLE) startAnimation(); else stopAnimation(); } }
    @Override protected boolean verifyDrawable(Drawable who) { return who == mProgressDrawable || who == mIndeterminateDrawable || super.verifyDrawable(who); }
    @Override public void jumpDrawablesToCurrentState() { super.jumpDrawablesToCurrentState(); if (mProgressDrawable != null) mProgressDrawable.jumpToCurrentState(); if (mIndeterminateDrawable != null) mIndeterminateDrawable.jumpToCurrentState(); }
    @Override public void invalidateDrawable(Drawable d) { if (verifyDrawable(d)) { Rect b = d.getBounds(); invalidate(b.left, b.top, b.right, b.bottom); } else super.invalidateDrawable(d); }
    @Override protected void drawableStateChanged() { super.drawableStateChanged(); int[] s = getDrawableState(); if (mProgressDrawable != null && mProgressDrawable.isStateful()) mProgressDrawable.setState(s); if (mIndeterminateDrawable != null && mIndeterminateDrawable.isStateful()) mIndeterminateDrawable.setState(s); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { updateDrawableBounds(w, h); }
    private void updateDrawableBounds(int w, int h) {
        w -= getPaddingLeft() + getPaddingRight(); h -= getPaddingTop() + getPaddingBottom();
        if (mProgressDrawable != null) mProgressDrawable.setBounds(0, 0, w, h);
        if (mIndeterminateDrawable != null) {
            int right = w, bottom = h, top = 0, left = 0;
            int iw = mIndeterminateDrawable.getIntrinsicWidth(), ih = mIndeterminateDrawable.getIntrinsicHeight();
            if (iw > 0 && ih > 0 && !(mIndeterminateDrawable instanceof AnimationDrawable && mHorizontal)) {
                float ia = (float) iw / ih, ba = (float) w / h;
                if (ia != ba) { if (ba > ia) { int width = (int) (h * ia); left = (w - width) / 2; right = left + width; } else { int height = (int) (w / ia); top = (h - height) / 2; bottom = top + height; } }
            }
            mIndeterminateDrawable.setBounds(left, top, right, bottom);
        }
    }
    private int accent() {
        android.util.TypedValue v = new android.util.TypedValue();
        if (getContext().getTheme().resolveAttribute(android.R.attr.colorAccent, v, true) && v.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT && v.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) return v.data;
        if (getContext().getTheme().resolveAttribute(android.R.attr.colorAccent, v, true) && v.resourceId != 0) { try { return getResources().loadColorStateList(v, v.resourceId, getContext().getTheme()).getDefaultColor(); } catch (Exception e) {} }
        return 0xFF6750A4;
    }
    private int tint(ColorStateList t, int def) { return t != null ? t.getColorForState(getDrawableState(), def) : def; }
    @Override protected synchronized void onDraw(Canvas c) {
        super.onDraw(c);
        int save = c.save();
        c.translate(getPaddingLeft(), getPaddingTop());
        int w = getWidth() - getPaddingLeft() - getPaddingRight(), h = getHeight() - getPaddingTop() - getPaddingBottom();
        long t = android.os.SystemClock.uptimeMillis() - mStart;
        if (mIndeterminate) {
            if (mIndeterminateDrawable != null && mAppIndeterminate) {
                if (mIndeterminateDrawable instanceof AnimationDrawable || mIndeterminateDrawable instanceof Animatable) mIndeterminateDrawable.draw(c);
                else { c.rotate((t % 1333) / 1333f * 360f, w / 2f, h / 2f); mIndeterminateDrawable.draw(c); }
            } else drawSpinner(c, w, h, t);
            if (mAnimating) postInvalidateOnAnimation();
        } else if (mProgressDrawable != null) {
            mProgressDrawable.draw(c);
        } else {
            int col = tint(getProgressTintList(), accent());
            int bg = tint(getProgressBackgroundTintList(), (col & 0xFFFFFF) | 0x40000000);
            float th = Math.min(h, dp(4)), top = (h - th) / 2;
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor(bg); c.drawRect(0, top, w, top + th, mPaint);
            int range = mMax - mMin;
            if (range > 0 && mSecondaryProgress > mMin) { mPaint.setColor(tint(getSecondaryProgressTintList(), (col & 0xFFFFFF) | 0x80000000)); c.drawRect(0, top, w * (mSecondaryProgress - mMin) / (float) range, top + th, mPaint); }
            mPaint.setColor(col);
            c.drawRect(0, top, w * getScale(), top + th, mPaint);
        }
        c.restoreToCount(save);
    }
    /* The original's own spinner, w by h: a Material arc, or a sweep for a horizontal bar; in the colour filter or tint set on Spinner, if any. */
    private void drawSpinner(Canvas c, int w, int h, long t) {
        int col = tint(getIndeterminateTintList(), accent());
        mPaint.setColorFilter(mSpinner.filter());
        if (mHorizontal) {
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor((col & 0xFFFFFF) | 0x40000000);
            float th = Math.min(h, dp(4)), top = (h - th) / 2;
            c.drawRect(0, top, w, top + th, mPaint);
            mPaint.setColor(col);
            float f = (t % 2000) / 2000f, start = (f * 1.5f - 0.5f) * w, end = start + w * 0.5f;
            c.drawRect(Math.max(0, start), top, Math.min(w, end), top + th, mPaint);
        } else {
            float size = Math.min(w, h), stroke = Math.max(dp(2), size / 12f), r = size / 2 - stroke;
            mPaint.setStyle(Paint.Style.STROKE); mPaint.setStrokeWidth(stroke); mPaint.setStrokeCap(Paint.Cap.ROUND); mPaint.setColor(col);
            float cx = w / 2f, cy = h / 2f;
            float cycle = (t % 1333) / 1333f, sweep = 20 + 250 * (float) (0.5 - 0.5 * Math.cos(cycle * 2 * Math.PI)), rot = (t % 2000) / 2000f * 360f + cycle * 180f;
            c.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r), rot, sweep, false, mPaint);
            mPaint.setStrokeCap(Paint.Cap.BUTT);
        }
        mPaint.setColorFilter(null);
    }
    /* The indeterminate drawable when the app set none (see the top of the file). Drawn on its own, it draws the spinner in its bounds. */
    private final class Spinner extends Drawable {
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            int save = c.save();
            c.translate(b.left, b.top);
            drawSpinner(c, b.width(), b.height(), android.os.SystemClock.uptimeMillis() - mStart);
            c.restoreToCount(save);
        }
        @Override public void setColorFilter(ColorFilter f) { super.setColorFilter(f); invalidateSelf(); }
        ColorFilter filter() { return meglerTintFilter(); }
    }
    @Override protected synchronized void onMeasure(int ws, int hs) {
        int dw = 0, dh = 0;
        Drawable d = mIndeterminate ? mIndeterminateDrawable : mProgressDrawable;
        if (d == mSpinner) d = null;
        if (d != null) { dw = Math.max(mMinWidth, Math.min(mMaxWidth, d.getIntrinsicWidth())); dh = Math.max(mMinHeight, Math.min(mMaxHeight, d.getIntrinsicHeight())); }
        else if (mHorizontal) { dw = mMinWidth; dh = mMinHeight; }
        else { dw = mMaxWidth; dh = mMaxHeight; }
        dw += getPaddingLeft() + getPaddingRight(); dh += getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSizeAndState(dw, ws, 0), resolveSizeAndState(dh, hs, 0));
    }
    public int getMinWidth() { return mMinWidth; } public int getMaxWidth() { return mMaxWidth; } public int getMinHeight() { return mMinHeight; } public int getMaxHeight() { return mMaxHeight; }
    public void setMinWidth(int v) { mMinWidth = v; requestLayout(); } public void setMaxWidth(int v) { mMaxWidth = v; requestLayout(); } public void setMinHeight(int v) { mMinHeight = v; requestLayout(); } public void setMaxHeight(int v) { mMaxHeight = v; requestLayout(); }
    boolean isHorizontalMegler() { return mHorizontal; }
    @Override public CharSequence getAccessibilityClassName() { return ProgressBar.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    public boolean getMirrorForRtl() { return false; }
    public void onInitializeAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent p0) {}
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo p0) {}
    public void onResolveDrawables(int p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.ProgressBar p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

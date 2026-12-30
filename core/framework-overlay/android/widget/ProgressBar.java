// Overlay of core/framework/src/android/widget/ProgressBar.java (tools/build-framework.sh): Android 14's ProgressBar, but that what the platform's own
// styles have for a wait of unknown length -- animated vectors, a ring and a sweep -- is drawn here (Spinner), which costs less. An app's own animated
// vector is drawn as it is; so is any other drawable, whose level goes from 0 to 10000 in the time the style gives (indeterminateDuration, 4 seconds
// where it gives none): a <rotate> turns by it. (All of them were turned as a whole, once in 1.3 seconds: a picture that is not to turn did, two rings
// that turn against each other went the same way; and an app's animated vector was not drawn at all, but the ring.)
//
// A bar whose style gives no drawable has none: Material's indicators have their own, and cast what getIndeterminateDrawable gives to it (Organic Maps
// ended on a drawable of ours there); where the platform's style gives one it is never null, as apps colour it (Instagram's follow button on a profile:
// "Required value was null"). And a bar waits only if it is told so: Material's determinate ring, whose drawables come after the bar is made, went
// round for ever.
//
// Progress set from another thread is shown, and told to a listener, in the bar's own; a new maximum or minimum is told too; the position is kept with the
// state of the page. The tints are megler.Tint: see setIndeterminateTintList. The theme's accent, when it is a colour file, is read from the value the theme
// gives (Resources.loadColorStateList), not asked for by its number, for which a platform colour of Android 12's would be given in its stead.
package android.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.View;
import android.view.animation.AlphaAnimation;
import android.view.animation.AnimationUtils;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import java.util.ArrayList;

/** How far something has come, or that it goes on: the app's or the style's drawable, whose layers of progress are clipped by their level. */
public class ProgressBar extends View {
    private static final int MAX_LEVEL = 10000;
    int mMinWidth = 24, mMaxWidth = 48, mMinHeight = 24, mMaxHeight = 48;
    private int mProgress, mSecondaryProgress, mMin, mMax = 100;
    private boolean mMinGiven, mMaxGiven;
    private boolean mIndeterminate, mOnlyIndeterminate;
    private Drawable mProgressDrawable, mIndeterminateDrawable, mCurrentDrawable;
    private megler.Tint mProgressTint, mProgressBgTint, mSecondaryTint, mIndeterminateTint;
    /* How a drawable that does not move of itself is moved. */
    private int mDuration = 4000, mBehavior = AlphaAnimation.RESTART;
    private Interpolator mInterpolator;
    private long mMovesSince = -1;
    private boolean mMoves, mStartsDrawable;
    private boolean mNoInvalidate, mInDrawing, mAttached, mSeen;
    private final long mThread = Thread.currentThread().getId();
    private final ArrayList<int[]> mLater = new ArrayList<>(); // progress set by other threads: {layer, progress, by the user, animated}
    private Runnable mLaterShown;
    private boolean mLaterPosted;
    private ValueAnimator mGoes;
    private float mVisualProgress;

    public ProgressBar(Context c) { this(c, null); }
    public ProgressBar(Context c, AttributeSet a) { this(c, a, android.R.attr.progressBarStyle); }
    public ProgressBar(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public ProgressBar(Context c, AttributeSet attrs, int s, int r) {
        super(c, attrs, s, r);
        final TypedArray a = c.obtainStyledAttributes(attrs, megler.S.ProgressBar, s, r);
        mNoInvalidate = true;
        final Drawable pd = read(a, megler.S.ProgressBar_progressDrawable);
        if (pd != null) { if (tiled(pd)) setProgressDrawableTiled(pd); else setProgressDrawable(pd); }
        mDuration = a.getInt(megler.S.ProgressBar_indeterminateDuration, mDuration);
        mMinWidth = a.getDimensionPixelSize(megler.S.ProgressBar_minWidth, mMinWidth);
        mMaxWidth = a.getDimensionPixelSize(megler.S.ProgressBar_maxWidth, mMaxWidth);
        mMinHeight = a.getDimensionPixelSize(megler.S.ProgressBar_minHeight, mMinHeight);
        mMaxHeight = a.getDimensionPixelSize(megler.S.ProgressBar_maxHeight, mMaxHeight);
        mBehavior = a.getInt(megler.S.ProgressBar_indeterminateBehavior, mBehavior);
        final int way = a.getResourceId(megler.S.ProgressBar_interpolator, 0);
        if (way > 0 && way != android.R.anim.linear_interpolator) setInterpolator(c, way);
        setMin(a.getInt(megler.S.ProgressBar_min, mMin));
        setMax(a.getInt(megler.S.ProgressBar_max, mMax));
        setProgress(a.getInt(megler.S.ProgressBar_progress, mProgress));
        setSecondaryProgress(a.getInt(megler.S.ProgressBar_secondaryProgress, mSecondaryProgress));
        final Drawable id = waiting(a);
        if (id != null) { if (tiled(id)) setIndeterminateDrawableTiled(id); else setIndeterminateDrawable(id); }
        mOnlyIndeterminate = a.getBoolean(megler.S.ProgressBar_indeterminateOnly, mOnlyIndeterminate);
        mNoInvalidate = false;
        setIndeterminate(mOnlyIndeterminate || a.getBoolean(megler.S.ProgressBar_indeterminate, mIndeterminate));
        mProgressTint = megler.Tint.of(a, megler.S.ProgressBar_progressTint, megler.S.ProgressBar_progressTintMode);
        mProgressBgTint = megler.Tint.of(a, megler.S.ProgressBar_progressBackgroundTint, megler.S.ProgressBar_progressBackgroundTintMode);
        mSecondaryTint = megler.Tint.of(a, megler.S.ProgressBar_secondaryProgressTint, megler.S.ProgressBar_secondaryProgressTintMode);
        mIndeterminateTint = megler.Tint.of(a, megler.S.ProgressBar_indeterminateTint, megler.S.ProgressBar_indeterminateTintMode);
        a.recycle();
        applyProgressTints();
        applyIndeterminateTint();
        if (getImportantForAccessibility() == IMPORTANT_FOR_ACCESSIBILITY_AUTO) setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    /* (A drawable that cannot be read is none: the page is not lost for it.) */
    private static Drawable read(TypedArray a, int which) { try { return a.getDrawable(which); } catch (RuntimeException e) { android.util.Log.w("ProgressBar", "a style's drawable could not be read", e); return null; } }
    /* The style's drawable for a wait. The platform's own animated vectors, by their numbers, are read once for their size: what is drawn is a Spinner of it. */
    private static final SparseArray<Point> sOwn = new SparseArray<>();
    private Drawable waiting(TypedArray a) {
        final int id = a.getResourceId(megler.S.ProgressBar_indeterminateDrawable, 0);
        if (id >>> 24 != 1) return read(a, megler.S.ProgressBar_indeterminateDrawable);
        final float density = getResources().getDisplayMetrics().density;
        Point size;
        synchronized (sOwn) { size = sOwn.get(id); }
        if (size == null) {
            final Drawable d = read(a, megler.S.ProgressBar_indeterminateDrawable);
            if (!(d instanceof Animatable) || d instanceof AnimationDrawable) return d;
            size = new Point(Math.round(d.getIntrinsicWidth() / density), Math.round(d.getIntrinsicHeight() / density));
            synchronized (sOwn) { sOwn.put(id, size); }
        }
        return new Spinner(Math.round(size.x * density), Math.round(size.y * density), density, accent(getContext()));
    }

    // ---- what is drawn
    public synchronized boolean isIndeterminate() { return mIndeterminate; }
    public synchronized void setIndeterminate(boolean i) {
        if (mOnlyIndeterminate && mIndeterminate || i == mIndeterminate) return;
        mIndeterminate = i;
        swap(i ? mIndeterminateDrawable : mProgressDrawable);
        if (i) startAnimation(); else stopAnimation();
    }
    private void swap(Drawable d) {
        final Drawable was = mCurrentDrawable;
        mCurrentDrawable = d;
        if (was == d) return;
        if (was != null) was.setVisible(false, false);
        if (d != null) d.setVisible(getWindowVisibility() == VISIBLE && isShown(), false);
    }
    public Drawable getCurrentDrawable() { return mCurrentDrawable; }
    public Drawable getIndeterminateDrawable() { return mIndeterminateDrawable; }
    public void setIndeterminateDrawable(Drawable d) {
        if (mIndeterminateDrawable == d) return;
        if (mIndeterminateDrawable != null) { mIndeterminateDrawable.setCallback(null); unscheduleDrawable(mIndeterminateDrawable); }
        mIndeterminateDrawable = d;
        if (d != null) { d.setCallback(this); if (d.isStateful()) d.setState(getDrawableState()); applyIndeterminateTint(); }
        if (mIndeterminate) { swap(mIndeterminateDrawable); postInvalidate(); }
    }
    public void setIndeterminateDrawableTiled(Drawable d) {
        if (d instanceof AnimationDrawable) {
            final AnimationDrawable from = (AnimationDrawable) d, to = new AnimationDrawable();
            to.setOneShot(from.isOneShot());
            for (int i = 0; i < from.getNumberOfFrames(); i++) { final Drawable frame = tile(from.getFrame(i), true); frame.setLevel(MAX_LEVEL); to.addFrame(frame, from.getDuration(i)); }
            to.setLevel(MAX_LEVEL);
            d = to;
        }
        setIndeterminateDrawable(d);
    }
    /*
     * The tints, each of the drawable's layer of its own, as Android's ProgressTintInfo keeps them: put on what is there and on what is set
     * later, taken off by a null.
     */
    private static megler.Tint tint(megler.Tint t) { return t != null ? t : new megler.Tint(); }
    public void setIndeterminateTintList(ColorStateList t) { mIndeterminateTint = tint(mIndeterminateTint).colours(t); applyIndeterminateTint(); }
    public ColorStateList getIndeterminateTintList() { return megler.Tint.colours(mIndeterminateTint); }
    public void setIndeterminateTintMode(PorterDuff.Mode m) { setIndeterminateTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getIndeterminateTintMode() { return megler.Tint.porterDuff(mIndeterminateTint); }
    public void setIndeterminateTintBlendMode(BlendMode m) { mIndeterminateTint = tint(mIndeterminateTint).mode(m); applyIndeterminateTint(); }
    public BlendMode getIndeterminateTintBlendMode() { return megler.Tint.mode(mIndeterminateTint); }
    private void applyIndeterminateTint() {
        if (mIndeterminateDrawable != null) {
            final boolean current = mCurrentDrawable == mIndeterminateDrawable;
            mIndeterminateDrawable = megler.Tint.apply(mIndeterminateTint, mIndeterminateDrawable, getDrawableState());
            if (current) mCurrentDrawable = mIndeterminateDrawable;
        }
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
            final boolean current = mCurrentDrawable == mProgressDrawable;
            mProgressDrawable = mProgressDrawable.mutate();
            if (current) mCurrentDrawable = mProgressDrawable;
            Drawable on = layer(id);
            megler.Tint.apply(t, on == null && whole ? mProgressDrawable : on, getDrawableState());
        }
        invalidate();
    }
    public Drawable getProgressDrawable() { return mProgressDrawable; }
    public void setProgressDrawable(Drawable d) {
        if (mProgressDrawable == d) return;
        if (mProgressDrawable != null) { mProgressDrawable.setCallback(null); unscheduleDrawable(mProgressDrawable); }
        mProgressDrawable = d;
        if (d != null) {
            d.setCallback(this);
            if (d.isStateful()) d.setState(getDrawableState());
            /* (Room for the whole of it.) */
            final int h = d.getMinimumHeight();
            if (mMaxHeight < h) { mMaxHeight = h; requestLayout(); }
            applyProgressTints();
        }
        if (!mIndeterminate) { swap(mProgressDrawable); postInvalidate(); }
        updateDrawableBounds(getWidth(), getHeight());
        updateDrawableState();
        doRefresh(android.R.id.progress, mProgress, false, false, false);
        doRefresh(android.R.id.secondaryProgress, mSecondaryProgress, false, false, false);
    }
    public void setProgressDrawableTiled(Drawable d) { setProgressDrawable(d != null ? tile(d, false) : null); }
    /** How wide the picture is that the bar is made of side by side: a star of a rating bar. */
    int mSampleWidth;
    /* Whether a drawable is pictures, which are laid side by side along the bar, as Android's are (needsTileify, tileify). */
    private static boolean tiled(Drawable d) {
        if (d instanceof LayerDrawable) { for (int i = 0; i < ((LayerDrawable) d).getNumberOfLayers(); i++) if (tiled(((LayerDrawable) d).getDrawable(i))) return true; return false; }
        if (d instanceof StateListDrawable) { for (int i = 0; i < ((StateListDrawable) d).getStateCount(); i++) if (tiled(((StateListDrawable) d).getStateDrawable(i))) return true; return false; }
        return d instanceof BitmapDrawable;
    }
    private Drawable tile(Drawable d, boolean clips) {
        if (d instanceof LayerDrawable) {
            final LayerDrawable from = (LayerDrawable) d;
            final Drawable[] all = new Drawable[from.getNumberOfLayers()];
            for (int i = 0; i < all.length; i++) all[i] = tile(from.getDrawable(i), from.getId(i) == android.R.id.progress || from.getId(i) == android.R.id.secondaryProgress);
            final LayerDrawable to = new LayerDrawable(all);
            for (int i = 0; i < all.length; i++) {
                to.setId(i, from.getId(i));
                to.setLayerGravity(i, from.getLayerGravity(i));
                to.setLayerSize(i, from.getLayerWidth(i), from.getLayerHeight(i));
                to.setLayerInset(i, from.getLayerInsetLeft(i), from.getLayerInsetTop(i), from.getLayerInsetRight(i), from.getLayerInsetBottom(i));
                to.setLayerInsetStart(i, from.getLayerInsetStart(i));
                to.setLayerInsetEnd(i, from.getLayerInsetEnd(i));
            }
            return to;
        }
        if (d instanceof StateListDrawable) {
            final StateListDrawable from = (StateListDrawable) d, to = new StateListDrawable();
            for (int i = 0; i < from.getStateCount(); i++) to.addState(from.getStateSet(i), tile(from.getStateDrawable(i), clips));
            return to;
        }
        if (!(d instanceof BitmapDrawable)) return d;
        final BitmapDrawable b = (BitmapDrawable) d.getConstantState().newDrawable(getResources());
        b.setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.CLAMP);
        if (mSampleWidth <= 0) mSampleWidth = b.getIntrinsicWidth();
        return clips ? new ClipDrawable(b, android.view.Gravity.LEFT, ClipDrawable.HORIZONTAL) : b;
    }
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
    private Drawable layer(int id) { return mProgressDrawable instanceof LayerDrawable ? ((LayerDrawable) mProgressDrawable).findDrawableByLayerId(id) : null; }

    // ---- the progress
    /** The progress as it is seen has changed: for a seek bar's thumb. */
    void onVisualProgressChanged(int id, float scale) {}
    void onProgressRefresh(float scale, boolean fromUser, int progress) {}
    private float scaleOf(int progress) { final int range = mMax - mMin; return range > 0 ? (progress - mMin) / (float) range : 0; }
    private synchronized void doRefresh(int id, int progress, boolean fromUser, boolean told, boolean animate) {
        final float scale = scaleOf(progress);
        final boolean first = id == android.R.id.progress;
        if (first && mGoes != null) { mGoes.cancel(); mGoes = null; }
        if (first && animate) {
            mGoes = ValueAnimator.ofFloat(mVisualProgress, scale);
            mGoes.setDuration(80);
            mGoes.setInterpolator(new DecelerateInterpolator());
            mGoes.addUpdateListener(v -> setVisualProgress(id, (Float) v.getAnimatedValue()));
            mGoes.start();
        } else setVisualProgress(id, scale);
        if (first && told) onProgressRefresh(scale, fromUser, progress);
    }
    private void setVisualProgress(int id, float scale) {
        if (id == android.R.id.progress) mVisualProgress = scale;
        Drawable d = mCurrentDrawable;
        if (d instanceof LayerDrawable) { d = ((LayerDrawable) d).findDrawableByLayerId(id); if (d == null) d = mCurrentDrawable; }
        if (d != null) d.setLevel((int) (scale * MAX_LEVEL)); else invalidate();
        onVisualProgressChanged(id, scale);
    }
    private synchronized void refreshProgress(int id, int progress, boolean fromUser, boolean animate) {
        if (mThread == Thread.currentThread().getId()) { doRefresh(id, progress, fromUser, true, animate); return; }
        mLater.add(new int[] { id, progress, fromUser ? 1 : 0, animate ? 1 : 0 });
        if (mLaterShown == null) mLaterShown = this::showLater;
        if (mAttached && !mLaterPosted) { post(mLaterShown); mLaterPosted = true; }
    }
    private synchronized void showLater() {
        for (int[] l : mLater) doRefresh(l[0], l[1], l[2] != 0, true, l[3] != 0);
        mLater.clear();
        mLaterPosted = false;
    }
    public synchronized void setProgress(int p) { setProgressInternal(p, false, false); }
    public void setProgress(int p, boolean animate) { setProgressInternal(p, false, animate); }
    synchronized boolean setProgressInternal(int p, boolean fromUser, boolean animate) {
        if (mIndeterminate) return false;
        p = Math.max(mMin, Math.min(mMax, p));
        if (p == mProgress) return false;
        mProgress = p;
        refreshProgress(android.R.id.progress, p, fromUser, animate);
        return true;
    }
    float meglerScale() { return scaleOf(mProgress); }
    boolean mMirrorForRtl;                  /* (where it goes from the right to the left with the layout) */
    public synchronized void setSecondaryProgress(int p) {
        if (mIndeterminate) return;
        p = Math.max(mMin, Math.min(mMax, p));
        if (p != mSecondaryProgress) { mSecondaryProgress = p; refreshProgress(android.R.id.secondaryProgress, p, false, false); }
    }
    public synchronized int getProgress() { return mIndeterminate ? 0 : mProgress; }
    public synchronized int getSecondaryProgress() { return mIndeterminate ? 0 : mSecondaryProgress; }
    public synchronized int getMin() { return mMin; }
    public synchronized int getMax() { return mMax; }
    public synchronized void setMin(int m) {
        if (mMaxGiven && m > mMax) m = mMax;
        mMinGiven = true;
        final boolean shown = mMaxGiven && m != mMin;
        mMin = m;
        if (!shown) return;
        postInvalidate();
        if (mProgress < m) mProgress = m;
        refreshProgress(android.R.id.progress, mProgress, false, false);
    }
    public synchronized void setMax(int m) {
        if (mMinGiven && m < mMin) m = mMin;
        mMaxGiven = true;
        final boolean shown = mMinGiven && m != mMax;
        mMax = m;
        if (!shown) return;
        postInvalidate();
        if (mProgress > m) mProgress = m;
        refreshProgress(android.R.id.progress, mProgress, false, false);
    }
    public final synchronized void incrementProgressBy(int d) { setProgress(mProgress + d); }
    public final synchronized void incrementSecondaryProgressBy(int d) { setSecondaryProgress(mSecondaryProgress + d); }

    static class SavedState extends BaseSavedState {
        int progress, secondaryProgress;
        SavedState(Parcelable s) { super(s); }
        private SavedState(Parcel in) { super(in); progress = in.readInt(); secondaryProgress = in.readInt(); }
        @Override public void writeToParcel(Parcel out, int flags) { super.writeToParcel(out, flags); out.writeInt(progress); out.writeInt(secondaryProgress); }
        public static final Parcelable.Creator<SavedState> CREATOR = new Parcelable.Creator<SavedState>() {
            @Override public SavedState createFromParcel(Parcel in) { return new SavedState(in); }
            @Override public SavedState[] newArray(int n) { return new SavedState[n]; }
        };
    }
    @Override public Parcelable onSaveInstanceState() {
        final SavedState s = new SavedState(super.onSaveInstanceState());
        s.progress = mProgress;
        s.secondaryProgress = mSecondaryProgress;
        return s;
    }
    @Override public void onRestoreInstanceState(Parcelable state) {
        if (!(state instanceof SavedState)) { super.onRestoreInstanceState(state); return; }
        final SavedState s = (SavedState) state;
        super.onRestoreInstanceState(s.getSuperState());
        setProgress(s.progress);
        setSecondaryProgress(s.secondaryProgress);
    }

    // ---- its movement
    public void setInterpolator(Context c, int r) { setInterpolator(AnimationUtils.loadInterpolator(c, r)); }
    public void setInterpolator(Interpolator i) { mInterpolator = i; }
    public Interpolator getInterpolator() { return mInterpolator; }
    public boolean isAnimating() { return isIndeterminate() && getWindowVisibility() == VISIBLE && isShown(); }
    void startAnimation() {
        if (getVisibility() != VISIBLE || getWindowVisibility() != VISIBLE) return;
        /* (One that moves of itself is started as it has been drawn.) */
        if (mIndeterminateDrawable instanceof Animatable) { mStartsDrawable = true; mMoves = false; }
        else { mMoves = true; mMovesSince = -1; }
        postInvalidate();
    }
    void stopAnimation() {
        mMoves = false;
        if (mIndeterminateDrawable instanceof Animatable) { ((Animatable) mIndeterminateDrawable).stop(); mStartsDrawable = false; }
        postInvalidate();
    }
    @Override public void onVisibilityAggregated(boolean seen) {
        super.onVisibilityAggregated(seen);
        if (seen == mSeen) return;
        mSeen = seen;
        if (mIndeterminate) { if (seen) startAnimation(); else stopAnimation(); }
        if (mCurrentDrawable != null) mCurrentDrawable.setVisible(seen, false);
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mIndeterminate) startAnimation();
        synchronized (this) { showLater(); mAttached = true; }
    }
    @Override protected void onDetachedFromWindow() {
        if (mIndeterminate) stopAnimation();
        synchronized (this) { if (mLaterShown != null) { removeCallbacks(mLaterShown); mLaterPosted = false; } }
        super.onDetachedFromWindow();
        mAttached = false;
    }
    @Override public void postInvalidate() { if (!mNoInvalidate) super.postInvalidate(); }

    // ---- its drawables
    @Override protected boolean verifyDrawable(Drawable who) { return who == mProgressDrawable || who == mIndeterminateDrawable || super.verifyDrawable(who); }
    @Override public void jumpDrawablesToCurrentState() { super.jumpDrawablesToCurrentState(); if (mProgressDrawable != null) mProgressDrawable.jumpToCurrentState(); if (mIndeterminateDrawable != null) mIndeterminateDrawable.jumpToCurrentState(); }
    @Override public void invalidateDrawable(Drawable d) {
        if (mInDrawing) return;
        if (!verifyDrawable(d)) { super.invalidateDrawable(d); return; }
        final Rect b = d.getBounds();
        final int x = getScrollX() + getPaddingLeft(), y = getScrollY() + getPaddingTop();
        invalidate(b.left + x, b.top + y, b.right + x, b.bottom + y);
    }
    @Override protected void drawableStateChanged() { super.drawableStateChanged(); updateDrawableState(); }
    private void updateDrawableState() {
        final int[] s = getDrawableState();
        boolean changed = false;
        if (mProgressDrawable != null && mProgressDrawable.isStateful()) changed = mProgressDrawable.setState(s);
        if (mIndeterminateDrawable != null && mIndeterminateDrawable.isStateful()) changed |= mIndeterminateDrawable.setState(s);
        if (changed) invalidate();
    }
    @Override public void drawableHotspotChanged(float x, float y) {
        super.drawableHotspotChanged(x, y);
        if (mProgressDrawable != null) mProgressDrawable.setHotspot(x, y);
        if (mIndeterminateDrawable != null) mIndeterminateDrawable.setHotspot(x, y);
    }
    @Override public void onResolveDrawables(int direction) {
        if (mProgressDrawable != null) mProgressDrawable.setLayoutDirection(direction);
        if (mIndeterminateDrawable != null) mIndeterminateDrawable.setLayoutDirection(direction);
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { updateDrawableBounds(w, h); }
    private void updateDrawableBounds(int w, int h) {
        w -= getPaddingLeft() + getPaddingRight();
        h -= getPaddingTop() + getPaddingBottom();
        int left = 0, top = 0, right = w, bottom = h;
        if (mIndeterminateDrawable != null) {
            /* (What only waits keeps its shape; the frames of a film are laid over the whole.) */
            final int iw = mIndeterminateDrawable.getIntrinsicWidth(), ih = mIndeterminateDrawable.getIntrinsicHeight();
            if (mOnlyIndeterminate && iw > 0 && ih > 0 && h != 0 && !(mIndeterminateDrawable instanceof AnimationDrawable)) {
                final float shape = (float) iw / ih, room = (float) w / h;
                if (room > shape) { final int width = (int) (h * shape); left = (w - width) / 2; right = left + width; }
                else if (room < shape) { final int height = (int) (w * (1 / shape)); top = (h - height) / 2; bottom = top + height; }
            }
            mIndeterminateDrawable.setBounds(left, top, right, bottom);
        }
        if (mProgressDrawable != null) mProgressDrawable.setBounds(0, 0, right, bottom);
    }
    @Override protected synchronized void onDraw(Canvas c) {
        super.onDraw(c);
        drawTrack(c);
    }
    void drawTrack(Canvas c) {
        final Drawable d = mCurrentDrawable;
        if (d == null) return;
        final int save = c.save();
        c.translate(getPaddingLeft(), getPaddingTop());
        if (mMoves) {
            final long now = getDrawingTime();
            if (mMovesSince < 0) mMovesSince = now;
            final int time = Math.max(1, mDuration);
            final long gone = Math.max(0, now - mMovesSince);
            float at = gone % time / (float) time;
            if (mBehavior == AlphaAnimation.REVERSE && gone / time % 2 == 1) at = 1 - at;
            if (mInterpolator != null) at = mInterpolator.getInterpolation(at);
            mInDrawing = true;
            try { d.setLevel((int) (at * MAX_LEVEL)); } finally { mInDrawing = false; }
            postInvalidateOnAnimation();
        }
        d.draw(c);
        c.restoreToCount(save);
        if (mStartsDrawable && d instanceof Animatable) { ((Animatable) d).start(); mStartsDrawable = false; }
    }
    @Override protected synchronized void onMeasure(int ws, int hs) {
        final Drawable d = mCurrentDrawable;
        int dw = 0, dh = 0;
        if (d != null) { dw = Math.max(mMinWidth, Math.min(mMaxWidth, d.getIntrinsicWidth())); dh = Math.max(mMinHeight, Math.min(mMaxHeight, d.getIntrinsicHeight())); }
        updateDrawableState();
        setMeasuredDimension(resolveSizeAndState(dw + getPaddingLeft() + getPaddingRight(), ws, 0), resolveSizeAndState(dh + getPaddingTop() + getPaddingBottom(), hs, 0));
    }
    public int getMinWidth() { return mMinWidth; }
    public int getMaxWidth() { return mMaxWidth; }
    public int getMinHeight() { return mMinHeight; }
    public int getMaxHeight() { return mMaxHeight; }
    public void setMinWidth(int v) { mMinWidth = v; requestLayout(); }
    public void setMaxWidth(int v) { mMaxWidth = v; requestLayout(); }
    public void setMinHeight(int v) { mMinHeight = v; requestLayout(); }
    public void setMaxHeight(int v) { mMaxHeight = v; requestLayout(); }

    // ---- what the platform's own styles wait with
    private static int accent(Context c) {
        final android.util.TypedValue v = new android.util.TypedValue();
        if (!c.getTheme().resolveAttribute(android.R.attr.colorAccent, v, true)) return 0xFF6750A4;
        if (v.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT && v.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) return v.data;
        if (v.resourceId != 0) try { return c.getResources().loadColorStateList(v, v.resourceId, c.getTheme()).getDefaultColor(); } catch (Exception e) {}
        return 0xFF6750A4;
    }
    /** A ring of the theme's accent that is drawn and taken away as it turns; or, where it is wider than high, a sweep along a line. */
    private static final class Spinner extends Drawable implements Animatable {
        private final int mWidth, mHeight, mColour;
        private final float mDensity;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable mNext = this::invalidateSelf;
        private long mStart = SystemClock.uptimeMillis();
        private boolean mRuns;
        private int mAlpha = 255;
        private ColorFilter mFilter;
        Spinner(int w, int h, float density, int colour) { mWidth = w; mHeight = h; mDensity = density; mColour = colour; }
        @Override public int getIntrinsicWidth() { return mWidth; }
        @Override public int getIntrinsicHeight() { return mHeight; }
        @Override public void setAlpha(int a) { mAlpha = a; invalidateSelf(); }
        @Override public int getAlpha() { return mAlpha; }
        @Override public void setColorFilter(ColorFilter f) { mFilter = f; super.setColorFilter(f); invalidateSelf(); }
        @Override public ColorFilter getColorFilter() { return mFilter; }
        @Override public void start() { if (mRuns) return; mRuns = true; mStart = SystemClock.uptimeMillis(); invalidateSelf(); }
        @Override public void stop() { mRuns = false; unscheduleSelf(mNext); }
        @Override public boolean isRunning() { return mRuns; }
        private int faded(int alpha) { return mColour & 0xFFFFFF | (mColour >>> 24) * alpha / 255 * mAlpha / 255 << 24; }
        @Override public void draw(Canvas c) {
            final Rect b = getBounds();
            final float w = b.width(), h = b.height();
            final long t = SystemClock.uptimeMillis() - mStart;
            mPaint.setColorFilter(mFilter != null ? mFilter : meglerTintFilter());
            if (mWidth > mHeight) {
                final float thick = Math.min(h, 4 * mDensity), top = b.top + (h - thick) / 2, start = (t % 2000 / 2000f * 1.5f - 0.5f) * w, end = start + w * 0.5f;
                mPaint.setStyle(Paint.Style.FILL);
                mPaint.setColor(faded(64));
                c.drawRect(b.left, top, b.right, top + thick, mPaint);
                mPaint.setColor(faded(255));
                c.drawRect(b.left + Math.max(0, start), top, b.left + Math.min(w, end), top + thick, mPaint);
            } else {
                final float size = Math.min(w, h), stroke = Math.max(2 * mDensity, size / 12), r = size / 2 - stroke, x = b.left + w / 2, y = b.top + h / 2;
                final float at = t % 1333 / 1333f, sweep = 20 + 250 * (float) (0.5 - 0.5 * Math.cos(at * 2 * Math.PI)), turn = t % 2000 / 2000f * 360 + at * 180;
                mPaint.setStyle(Paint.Style.STROKE);
                mPaint.setStrokeWidth(stroke);
                mPaint.setStrokeCap(Paint.Cap.ROUND);
                mPaint.setColor(faded(255));
                c.drawArc(x - r, y - r, x + r, y + r, turn, sweep, false, mPaint);
                mPaint.setStrokeCap(Paint.Cap.BUTT);
            }
            if (mRuns) scheduleSelf(mNext, SystemClock.uptimeMillis() + 1);
        }
    }
    @Override public CharSequence getAccessibilityClassName() { return ProgressBar.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    public boolean getMirrorForRtl() { return false; }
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

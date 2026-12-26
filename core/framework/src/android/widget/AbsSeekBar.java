package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.Region;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

/**
 * A progress bar whose thumb is dragged, as Android 14's: the track goes from one padding to the other, as thick as it may be, and the thumb hangs over its
 * ends by its offset; a finger in what scrolls moves the thumb only once it has gone sideways, or when it is lifted; tick marks, and a track that leaves
 * room round the thumb. (The track ended a thumb's half before the paddings; a page could not be scrolled by a finger on a bar without the bar being set;
 * marks and split tracks were not drawn.)
 */
public abstract class AbsSeekBar extends ProgressBar {
    private final Rect mTempRect = new Rect();
    private Drawable mThumb, mTickMark;
    private megler.Tint mThumbTint, mTickMarkTint;
    private int mThumbOffset, mKeyProgressIncrement = 1;
    private boolean mSplitTrack, mIsDragging;
    float mTouchProgressOffset;
    boolean mIsUserSeekable = true;
    private float mDisabledAlpha = 1, mTouchDownX, mTouchThumbOffset;

    public AbsSeekBar(Context c) { this(c, null); }
    public AbsSeekBar(Context c, AttributeSet a) { this(c, a, 0); }
    public AbsSeekBar(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public AbsSeekBar(Context c, AttributeSet attrs, int s, int r) {
        super(c, attrs, s, r);
        final TypedArray a = c.obtainStyledAttributes(attrs, megler.S.AbsSeekBar, s, r);
        setThumb(a.getDrawable(megler.S.AbsSeekBar_thumb));
        mThumbTint = megler.Tint.of(a, megler.S.AbsSeekBar_thumbTint, megler.S.AbsSeekBar_thumbTintMode);
        setTickMark(a.getDrawable(megler.S.AbsSeekBar_tickMark));
        mTickMarkTint = megler.Tint.of(a, megler.S.AbsSeekBar_tickMarkTint, megler.S.AbsSeekBar_tickMarkTintMode);
        mSplitTrack = a.getBoolean(megler.S.AbsSeekBar_splitTrack, false);
        setThumbOffset(a.getDimensionPixelOffset(megler.S.AbsSeekBar_thumbOffset, getThumbOffset()));
        a.recycle();
        /* (Paler where it is disabled, unless the style has drawables for that: useDisabledAlpha, the framework's own.) */
        final TypedArray t = c.obtainStyledAttributes(attrs, new int[] { android.R.attr.disabledAlpha, 0x011100e5 }, s, r);
        if (t.getBoolean(1, true)) mDisabledAlpha = t.getFloat(0, 0.5f);
        t.recycle();
        applyThumbTint();
        applyTickMarkTint();
    }

    public void setThumb(Drawable t) {
        final Drawable was = mThumb;
        if (was != null && t != was) was.setCallback(null);
        if (t != null) {
            t.setCallback(this);
            /* (Half of it beyond either end.) */
            mThumbOffset = t.getIntrinsicWidth() / 2;
            if (was != null && t != was && (t.getIntrinsicWidth() != was.getIntrinsicWidth() || t.getIntrinsicHeight() != was.getIntrinsicHeight())) requestLayout();
        }
        mThumb = t;
        applyThumbTint();
        if (was != null && t != was) {
            updateThumbAndTrackPos(getWidth(), getHeight());
            if (t != null && t.isStateful()) t.setState(getDrawableState());
        }
    }
    public Drawable getThumb() { return mThumb; }
    private megler.Tint thumbTint() { if (mThumbTint == null) mThumbTint = new megler.Tint(); return mThumbTint; }
    public void setThumbTintList(ColorStateList t) { thumbTint().colours(t); applyThumbTint(); }
    public ColorStateList getThumbTintList() { return megler.Tint.colours(mThumbTint); }
    public void setThumbTintMode(PorterDuff.Mode m) { setThumbTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getThumbTintMode() { return megler.Tint.porterDuff(mThumbTint); }
    public void setThumbTintBlendMode(BlendMode m) { thumbTint().mode(m); applyThumbTint(); }
    public BlendMode getThumbTintBlendMode() { return megler.Tint.mode(mThumbTint); }
    private void applyThumbTint() { mThumb = megler.Tint.apply(mThumbTint, mThumb, getDrawableState()); invalidate(); }
    public int getThumbOffset() { return mThumbOffset; }
    public void setThumbOffset(int o) { mThumbOffset = o; updateThumbAndTrackPos(getWidth(), getHeight()); invalidate(); }
    public void setSplitTrack(boolean s) { mSplitTrack = s; invalidate(); }
    public boolean getSplitTrack() { return mSplitTrack; }
    public void setTickMark(Drawable d) {
        if (mTickMark != null) mTickMark.setCallback(null);
        mTickMark = d;
        if (d != null) {
            d.setCallback(this);
            if (d.isStateful()) d.setState(getDrawableState());
            applyTickMarkTint();
        }
        invalidate();
    }
    public Drawable getTickMark() { return mTickMark; }
    private megler.Tint tickMarkTint() { if (mTickMarkTint == null) mTickMarkTint = new megler.Tint(); return mTickMarkTint; }
    public void setTickMarkTintList(ColorStateList t) { tickMarkTint().colours(t); applyTickMarkTint(); }
    public ColorStateList getTickMarkTintList() { return megler.Tint.colours(mTickMarkTint); }
    public void setTickMarkTintMode(PorterDuff.Mode m) { setTickMarkTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getTickMarkTintMode() { return megler.Tint.porterDuff(mTickMarkTint); }
    public void setTickMarkTintBlendMode(BlendMode m) { tickMarkTint().mode(m); applyTickMarkTint(); }
    public BlendMode getTickMarkTintBlendMode() { return megler.Tint.mode(mTickMarkTint); }
    private void applyTickMarkTint() { mTickMark = megler.Tint.apply(mTickMarkTint, mTickMark, getDrawableState()); }
    public void setKeyProgressIncrement(int i) { mKeyProgressIncrement = i < 0 ? -i : i; }
    public int getKeyProgressIncrement() { return mKeyProgressIncrement; }
    /* (Twenty presses of a key go from one end to the other.) */
    private void keySteps() { final int range = getMax() - getMin(); if (mKeyProgressIncrement == 0 || range / mKeyProgressIncrement > 20) setKeyProgressIncrement(Math.max(1, Math.round(range / 20f))); }
    @Override public synchronized void setMin(int m) { super.setMin(m); keySteps(); }
    @Override public synchronized void setMax(int m) { super.setMax(m); keySteps(); }

    @Override protected boolean verifyDrawable(Drawable who) { return who == mThumb || who != null && who == mTickMark || super.verifyDrawable(who); }
    @Override public void jumpDrawablesToCurrentState() { super.jumpDrawablesToCurrentState(); if (mThumb != null) mThumb.jumpToCurrentState(); if (mTickMark != null) mTickMark.jumpToCurrentState(); }
    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        final Drawable track = getProgressDrawable();
        if (track != null && mDisabledAlpha < 1) track.setAlpha(isEnabled() ? 255 : (int) (255 * mDisabledAlpha));
        if (mThumb != null && mThumb.isStateful() && mThumb.setState(getDrawableState())) invalidate();
        if (mTickMark != null && mTickMark.isStateful() && mTickMark.setState(getDrawableState())) invalidate();
    }
    @Override public void drawableHotspotChanged(float x, float y) { super.drawableHotspotChanged(x, y); if (mThumb != null) mThumb.setHotspot(x, y); }

    // ---- where the track and the thumb are
    @Override void onVisualProgressChanged(int id, float scale) {
        super.onVisualProgressChanged(id, scale);
        if (id == android.R.id.progress && mThumb != null) { setThumbPos(getWidth(), mThumb, scale, Integer.MIN_VALUE); invalidate(); }
    }
    @Override public void setProgressDrawable(Drawable d) { super.setProgressDrawable(d); updateThumbAndTrackPos(getWidth(), getHeight()); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); updateThumbAndTrackPos(w, h); }
    private void updateThumbAndTrackPos(int w, int h) {
        final int room = h - getPaddingTop() - getPaddingBottom();
        final Drawable track = getCurrentDrawable();
        final int trackHeight = Math.min(getMaxHeight(), room), thumbHeight = mThumb == null ? 0 : mThumb.getIntrinsicHeight();
        /* (The taller of the two is in the middle, the other in the middle of that.) */
        final int taller = (room - Math.max(trackHeight, thumbHeight)) / 2;
        final int trackTop = thumbHeight > trackHeight ? taller + (thumbHeight - trackHeight) / 2 : taller, thumbTop = thumbHeight > trackHeight ? taller : taller + (trackHeight - thumbHeight) / 2;
        if (track != null) track.setBounds(0, trackTop, w - getPaddingLeft() - getPaddingRight(), trackTop + trackHeight);
        if (mThumb != null) setThumbPos(w, mThumb, getScale(), thumbTop);
    }
    /* The thumb's bounds are from the paddings, less its offset (drawThumb); `top` MIN_VALUE: as high as it is. */
    private void setThumbPos(int w, Drawable thumb, float scale, int top) {
        final int tw = thumb.getIntrinsicWidth(), th = thumb.getIntrinsicHeight(), room = w - getPaddingLeft() - getPaddingRight() - tw + 2 * mThumbOffset, left = (int) (scale * room + 0.5f);
        final int bottom = top == Integer.MIN_VALUE ? thumb.getBounds().bottom : top + th;
        if (top == Integer.MIN_VALUE) top = thumb.getBounds().top;
        final int dx = getPaddingLeft() - mThumbOffset, dy = getPaddingTop();
        /* (What shows it held is round the thumb.) */
        if (getBackground() != null) getBackground().setHotspotBounds(left + dx, top + dy, left + tw + dx, bottom + dy);
        thumb.setBounds(left, top, left + tw, bottom);
    }
    @Override protected synchronized void onDraw(Canvas c) { super.onDraw(c); drawThumb(c); }
    @Override void drawTrack(Canvas c) {
        if (mThumb == null || !mSplitTrack) {
            super.drawTrack(c);
            drawTickMarks(c);
            return;
        }
        final Insets own = mThumb.getOpticalInsets();
        mThumb.copyBounds(mTempRect);
        mTempRect.offset(getPaddingLeft() - mThumbOffset, getPaddingTop());
        mTempRect.left += own.left;
        mTempRect.right -= own.right;
        final int save = c.save();
        c.clipRect(mTempRect, Region.Op.DIFFERENCE);
        super.drawTrack(c);
        drawTickMarks(c);
        c.restoreToCount(save);
    }
    protected void drawTickMarks(Canvas c) {
        final int count = getMax() - getMin();
        if (mTickMark == null || count <= 1) return;
        final int w = mTickMark.getIntrinsicWidth(), h = mTickMark.getIntrinsicHeight(), x = w >= 0 ? w / 2 : 1, y = h >= 0 ? h / 2 : 1;
        mTickMark.setBounds(-x, -y, x, y);
        final float apart = (getWidth() - getPaddingLeft() - getPaddingRight()) / (float) count;
        final int save = c.save();
        c.translate(getPaddingLeft(), getHeight() / 2);
        for (int i = 0; i <= count; i++) { mTickMark.draw(c); c.translate(apart, 0); }
        c.restoreToCount(save);
    }
    void drawThumb(Canvas c) {
        if (mThumb == null) return;
        final int save = c.save();
        c.translate(getPaddingLeft() - mThumbOffset, getPaddingTop());
        mThumb.draw(c);
        c.restoreToCount(save);
    }
    @Override protected synchronized void onMeasure(int ws, int hs) {
        final Drawable d = getCurrentDrawable();
        int dw = 0, dh = 0;
        if (d != null) {
            dw = Math.max(getMinWidth(), Math.min(getMaxWidth(), d.getIntrinsicWidth()));
            dh = Math.max(mThumb == null ? 0 : mThumb.getIntrinsicHeight(), Math.max(getMinHeight(), Math.min(getMaxHeight(), d.getIntrinsicHeight())));
        }
        setMeasuredDimension(resolveSizeAndState(dw + getPaddingLeft() + getPaddingRight(), ws, 0), resolveSizeAndState(dh + getPaddingTop() + getPaddingBottom(), hs, 0));
    }

    // ---- a finger, and keys
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!mIsUserSeekable || !isEnabled()) return false;
        switch (e.getAction()) {
        case MotionEvent.ACTION_DOWN:
            if (mThumb != null) {
                /* (A thumb that is touched beside its middle stays where it is under the finger.) */
                final int room = getWidth() - getPaddingLeft() - getPaddingRight();
                mTouchThumbOffset = getScale() - (e.getX() - getPaddingLeft()) / room;
                if (Math.abs(mTouchThumbOffset * room) > getThumbOffset()) mTouchThumbOffset = 0;
            }
            if (isInScrollingContainer()) mTouchDownX = e.getX(); else startDrag(e);
            break;
        case MotionEvent.ACTION_MOVE:
            if (mIsDragging) trackTouchEvent(e);
            else if (Math.abs(e.getX() - mTouchDownX) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) startDrag(e);
            break;
        case MotionEvent.ACTION_UP:
            /* (A finger that went nowhere has the thumb go there.) */
            if (!mIsDragging) onStartTrackingTouch();
            trackTouchEvent(e);
            onStopTrackingTouch();
            setPressed(false);
            invalidate();
            break;
        case MotionEvent.ACTION_CANCEL:
            if (mIsDragging) { onStopTrackingTouch(); setPressed(false); }
            invalidate();
            break;
        }
        return true;
    }
    private void startDrag(MotionEvent e) {
        setPressed(true);
        invalidate();
        onStartTrackingTouch();
        trackTouchEvent(e);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
    }
    private void trackTouchEvent(MotionEvent e) {
        final int x = Math.round(e.getX()), left = getPaddingLeft(), right = getWidth() - getPaddingRight();
        float scale, progress = 0;
        if (x < left) scale = 0;
        else if (x > right) scale = 1;
        else {
            scale = Math.max(0, Math.min(1, (x - left) / (float) (right - left) + mTouchThumbOffset));
            progress = mTouchProgressOffset;
        }
        progress += scale * (getMax() - getMin()) + getMin();
        drawableHotspotChanged(x, Math.round(e.getY()));
        setProgressInternal(Math.round(progress), true, false);
    }
    void onStartTrackingTouch() { mIsDragging = true; }
    void onStopTrackingTouch() { mIsDragging = false; }
    void onKeyChange() {}
    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        if (isEnabled()) {
            int inc = mKeyProgressIncrement;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MINUS) inc = -inc;
            else if (!(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_PLUS || keyCode == KeyEvent.KEYCODE_EQUALS)) return super.onKeyDown(keyCode, e);
            if (setProgressInternal(getProgress() + inc, true, true)) { onKeyChange(); return true; }
        }
        return super.onKeyDown(keyCode, e);
    }
    @Override public CharSequence getAccessibilityClassName() { return AbsSeekBar.class.getName(); }
    /** A rectangle made as large as that at least, its middle where it was. */
    public void growRectTo(Rect r, int least) {
        final int dy = least - r.height(), dx = least - r.width();
        if (dy > 0) { r.top -= (dy + 1) / 2; r.bottom += dy / 2; }
        if (dx > 0) { r.left -= (dx + 1) / 2; r.right += dx / 2; }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo p0) {}
    public void onResolveDrawables(int p0) {}
    public boolean performAccessibilityActionInternal(int p0, android.os.Bundle p1) { return false; }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.AbsSeekBar p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

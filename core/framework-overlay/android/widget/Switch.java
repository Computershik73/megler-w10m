// Overlay of core/framework/src/android/widget/Switch.java (tools/build-framework.sh): Android 14's Switch.
//
// As wide as two thumbs and the track's padding, whose drawable is a nine-patch a few pixels wide that is meant to be stretched (Apktool M's preference
// screens showed a sliver of each switch while it was as wide as that); beside its text by switchPadding; with the words textOn and textOff on the thumb
// where the style shows them. The thumb slides to its side in a quarter of a second, and is dragged by the finger that took hold of it, or thrown. (It was there
// at once; and a finger that went over a switch, down a page, took hold of it anywhere.) The tints are megler.Tint.
package android.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.Region;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;

/** On or off: a thumb at one side of its track or the other, tapped or dragged there. */
public class Switch extends CompoundButton {
    private static final int IDLE = 0, HELD = 1, DRAGGED = 2;
    private static final int[] CHECKED = { android.R.attr.state_checked };
    private Drawable mThumb, mTrack;
    private megler.Tint mThumbTint, mTrackTint;
    private CharSequence mTextOn, mTextOff;
    private boolean mShowText, mSplitTrack;
    private int mSwitchMinWidth, mSwitchPadding, mThumbTextPadding;
    private int mSwitchWidth, mSwitchHeight, mThumbWidth; // (the thumb's without its padding)
    private int mLeftEdge, mTopEdge, mRightEdge, mBottomEdge;
    private final TextPaint mTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private ColorStateList mTextColours;
    private boolean mCapitals;
    private Layout mOn, mOff;
    private float mPosition;
    private ValueAnimator mSlides;
    private int mTouch;
    private float mTouchX, mTouchY;
    private VelocityTracker mVelocity;
    private final Rect mTmp = new Rect();

    public Switch(Context c) { this(c, null); }
    public Switch(Context c, AttributeSet a) { this(c, a, android.R.attr.switchStyle); }
    public Switch(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public Switch(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        mTextPaint.density = getResources().getDisplayMetrics().density;
        final TypedArray a = c.obtainStyledAttributes(attrs, megler.S.Switch, defStyleAttr, defStyleRes);
        mThumb = a.getDrawable(megler.S.Switch_thumb);
        if (mThumb != null) mThumb.setCallback(this);
        mTrack = a.getDrawable(megler.S.Switch_track);
        if (mTrack != null) mTrack.setCallback(this);
        mTextOn = a.getText(megler.S.Switch_textOn);
        mTextOff = a.getText(megler.S.Switch_textOff);
        mShowText = a.getBoolean(megler.S.Switch_showText, true);
        mThumbTextPadding = a.getDimensionPixelSize(megler.S.Switch_thumbTextPadding, 0);
        mSwitchMinWidth = a.getDimensionPixelSize(megler.S.Switch_switchMinWidth, 0);
        mSwitchPadding = a.getDimensionPixelSize(megler.S.Switch_switchPadding, 0);
        mSplitTrack = a.getBoolean(megler.S.Switch_splitTrack, false);
        mThumbTint = megler.Tint.of(a, megler.S.Switch_thumbTint, megler.S.Switch_thumbTintMode);
        mTrackTint = megler.Tint.of(a, megler.S.Switch_trackTint, megler.S.Switch_trackTintMode);
        final int looks = a.getResourceId(megler.S.Switch_switchTextAppearance, 0);
        a.recycle();
        applyTints();
        if (looks != 0) setSwitchTextAppearance(c, looks);
        refreshDrawableState();
        setChecked(isChecked());
    }

    // ---- what it is told
    public void setThumbDrawable(Drawable d) { if (mThumb != null) mThumb.setCallback(null); mThumb = d; if (d != null) d.setCallback(this); applyTints(); requestLayout(); }
    public Drawable getThumbDrawable() { return mThumb; }
    public void setThumbResource(int r) { setThumbDrawable(getContext().getDrawable(r)); }
    public void setThumbIcon(Icon i) { setThumbDrawable(i == null ? null : i.loadDrawable(getContext())); }
    public void setTrackDrawable(Drawable d) { if (mTrack != null) mTrack.setCallback(null); mTrack = d; if (d != null) d.setCallback(this); applyTints(); requestLayout(); }
    public Drawable getTrackDrawable() { return mTrack; }
    public void setTrackResource(int r) { setTrackDrawable(getContext().getDrawable(r)); }
    public void setTrackIcon(Icon i) { setTrackDrawable(i == null ? null : i.loadDrawable(getContext())); }
    private megler.Tint thumbTint() { if (mThumbTint == null) mThumbTint = new megler.Tint(); return mThumbTint; }
    private megler.Tint trackTint() { if (mTrackTint == null) mTrackTint = new megler.Tint(); return mTrackTint; }
    private void applyTints() {
        mThumb = megler.Tint.apply(mThumbTint, mThumb, getDrawableState());
        mTrack = megler.Tint.apply(mTrackTint, mTrack, getDrawableState());
        invalidate();
    }
    public void setThumbTintList(ColorStateList t) { thumbTint().colours(t); applyTints(); }
    public ColorStateList getThumbTintList() { return megler.Tint.colours(mThumbTint); }
    public void setThumbTintMode(PorterDuff.Mode m) { setThumbTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getThumbTintMode() { return megler.Tint.porterDuff(mThumbTint); }
    public void setThumbTintBlendMode(BlendMode m) { thumbTint().mode(m); applyTints(); }
    public BlendMode getThumbTintBlendMode() { return megler.Tint.mode(mThumbTint); }
    public void setTrackTintList(ColorStateList t) { trackTint().colours(t); applyTints(); }
    public ColorStateList getTrackTintList() { return megler.Tint.colours(mTrackTint); }
    public void setTrackTintMode(PorterDuff.Mode m) { setTrackTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getTrackTintMode() { return megler.Tint.porterDuff(mTrackTint); }
    public void setTrackTintBlendMode(BlendMode m) { trackTint().mode(m); applyTints(); }
    public BlendMode getTrackTintBlendMode() { return megler.Tint.mode(mTrackTint); }
    public void setTextOn(CharSequence t) { mTextOn = t; mOn = null; requestLayout(); invalidate(); }
    public CharSequence getTextOn() { return mTextOn; }
    public void setTextOff(CharSequence t) { mTextOff = t; mOff = null; requestLayout(); invalidate(); }
    public CharSequence getTextOff() { return mTextOff; }
    public void setShowText(boolean s) { if (mShowText != s) { mShowText = s; requestLayout(); } }
    public boolean getShowText() { return mShowText; }
    public void setSwitchMinWidth(int w) { mSwitchMinWidth = w; requestLayout(); }
    public int getSwitchMinWidth() { return mSwitchMinWidth; }
    public void setSwitchPadding(int p) { mSwitchPadding = p; requestLayout(); }
    public int getSwitchPadding() { return mSwitchPadding; }
    public void setThumbTextPadding(int p) { mThumbTextPadding = p; requestLayout(); }
    public int getThumbTextPadding() { return mThumbTextPadding; }
    public void setSplitTrack(boolean s) { mSplitTrack = s; invalidate(); }
    public boolean getSplitTrack() { return mSplitTrack; }
    public void setSwitchTextAppearance(Context c, int r) {
        final TypedArray a = c.obtainStyledAttributes(r, new int[] { android.R.attr.textSize, android.R.attr.typeface, android.R.attr.textStyle, android.R.attr.textColor, android.R.attr.textAllCaps });
        final ColorStateList colours = a.getColorStateList(3);
        mTextColours = colours != null ? colours : getTextColors();
        final int size = a.getDimensionPixelSize(0, 0), face = a.getInt(1, -1), style = a.getInt(2, -1);
        if (size != 0 && size != mTextPaint.getTextSize()) { mTextPaint.setTextSize(size); requestLayout(); }
        setSwitchTypeface(face == 1 ? Typeface.SANS_SERIF : face == 2 ? Typeface.SERIF : face == 3 ? Typeface.MONOSPACE : null, style);
        mCapitals = a.getBoolean(4, false);
        a.recycle();
    }
    public void setSwitchTypeface(Typeface t, int style) {
        if (style <= 0) { mTextPaint.setFakeBoldText(false); mTextPaint.setTextSkewX(0); setSwitchTypeface(t); return; }
        t = t == null ? Typeface.defaultFromStyle(style) : Typeface.create(t, style);
        setSwitchTypeface(t);
        /* (What the face has not is made of it.) */
        final int need = style & ~(t != null ? t.getStyle() : 0);
        mTextPaint.setFakeBoldText((need & Typeface.BOLD) != 0);
        mTextPaint.setTextSkewX((need & Typeface.ITALIC) != 0 ? -0.25f : 0);
    }
    public void setSwitchTypeface(Typeface t) { if (mTextPaint.getTypeface() != t) { mTextPaint.setTypeface(t); requestLayout(); invalidate(); } }

    // ---- its drawables
    @Override protected boolean verifyDrawable(Drawable who) { return super.verifyDrawable(who) || who != null && (who == mThumb || who == mTrack); }
    @Override public void jumpDrawablesToCurrentState() {
        super.jumpDrawablesToCurrentState();
        if (mThumb != null) mThumb.jumpToCurrentState();
        if (mTrack != null) mTrack.jumpToCurrentState();
        if (mSlides != null && mSlides.isStarted()) { mSlides.end(); mSlides = null; }
    }
    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        final int[] s = getDrawableState();
        boolean changed = mThumb != null && mThumb.isStateful() && mThumb.setState(s);
        changed |= mTrack != null && mTrack.isStateful() && mTrack.setState(s);
        if (changed) invalidate();
    }
    @Override public void drawableHotspotChanged(float x, float y) {
        super.drawableHotspotChanged(x, y);
        if (mThumb != null) mThumb.setHotspot(x, y);
        if (mTrack != null) mTrack.setHotspot(x, y);
    }
    private Insets around() { return mThumb != null ? mThumb.getOpticalInsets() : Insets.NONE; }
    private Rect trackPadding() { if (mTrack != null) mTrack.getPadding(mTmp); else mTmp.setEmpty(); return mTmp; }

    // ---- how large, and where
    private Layout words(CharSequence t) {
        if (t == null) t = "";
        if (mCapitals) t = t.toString().toUpperCase(getTextLocale());
        final int w = (int) Math.ceil(Layout.getDesiredWidth(t, mTextPaint));
        return StaticLayout.Builder.obtain(t, 0, t.length(), mTextPaint, w).build();
    }
    @Override protected void onMeasure(int ws, int hs) {
        int text = 0;
        if (mShowText) {
            if (mOn == null) mOn = words(mTextOn);
            if (mOff == null) mOff = words(mTextOff);
            text = Math.max(mOn.getWidth(), mOff.getWidth()) + 2 * mThumbTextPadding;
        }
        int thumb = 0;
        if (mThumb != null) { mThumb.getPadding(mTmp); thumb = mThumb.getIntrinsicWidth() - mTmp.left - mTmp.right; }
        mThumbWidth = Math.max(text, thumb);
        final Rect pad = trackPadding();
        final Insets in = around();
        mSwitchWidth = Math.max(mSwitchMinWidth, 2 * mThumbWidth + Math.max(pad.left, in.left) + Math.max(pad.right, in.right));
        mSwitchHeight = Math.max(mTrack != null ? mTrack.getIntrinsicHeight() : 0, mThumb != null ? mThumb.getIntrinsicHeight() : 0);
        super.onMeasure(ws, hs);
        if (getMeasuredHeight() < mSwitchHeight) setMeasuredDimension(getMeasuredWidthAndState(), mSwitchHeight);
    }
    @Override public int getCompoundPaddingRight() { return super.getCompoundPaddingRight() + mSwitchWidth + (TextUtils.isEmpty(getText()) ? 0 : mSwitchPadding); }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int left = 0, right = 0;
        if (mThumb != null) { final Rect pad = trackPadding(); final Insets in = around(); left = Math.max(0, in.left - pad.left); right = Math.max(0, in.right - pad.right); }
        mRightEdge = getWidth() - getPaddingRight() - right;
        mLeftEdge = mRightEdge - mSwitchWidth + left + right;
        switch (getGravity() & Gravity.VERTICAL_GRAVITY_MASK) {
        case Gravity.CENTER_VERTICAL: mTopEdge = (getPaddingTop() + getHeight() - getPaddingBottom()) / 2 - mSwitchHeight / 2; break;
        case Gravity.BOTTOM: mTopEdge = getHeight() - getPaddingBottom() - mSwitchHeight; break;
        default: mTopEdge = getPaddingTop();
        }
        mBottomEdge = mTopEdge + mSwitchHeight;
    }
    private int range() {
        if (mTrack == null) return 0;
        final Rect pad = trackPadding();
        final Insets in = around();
        return mSwitchWidth - mThumbWidth - pad.left - pad.right - in.left - in.right;
    }
    private int offset() { return (int) (mPosition * range() + 0.5f); }

    // ---- drawn
    @Override public void draw(Canvas c) {
        int thumb = mLeftEdge + offset();
        final Insets in = around();
        if (mTrack != null) {
            final Rect pad = trackPadding();
            thumb += pad.left;
            mTrack.setBounds(mLeftEdge + Math.max(0, in.left - pad.left), mTopEdge + Math.max(0, in.top - pad.top), mRightEdge - Math.max(0, in.right - pad.right), mBottomEdge - Math.max(0, in.bottom - pad.bottom));
        }
        if (mThumb != null) {
            mThumb.getPadding(mTmp);
            final int left = thumb - mTmp.left, right = thumb + mThumbWidth + mTmp.right;
            mThumb.setBounds(left, mTopEdge, right, mBottomEdge);
            if (getBackground() != null) getBackground().setHotspotBounds(left, mTopEdge, right, mBottomEdge);
        }
        super.draw(c);
    }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        final Rect pad = trackPadding();
        final int top = mTopEdge + pad.top, bottom = mBottomEdge - pad.bottom;
        if (mTrack != null) {
            final int save = c.save();
            if (mSplitTrack && mThumb != null) {
                final Insets in = around();
                mThumb.copyBounds(mTmp);
                mTmp.left += in.left;
                mTmp.right -= in.right;
                c.clipRect(mTmp, Region.Op.DIFFERENCE);
            }
            mTrack.draw(c);
            c.restoreToCount(save);
        }
        if (mThumb != null) mThumb.draw(c);
        final Layout words = !mShowText ? null : mPosition > 0.5f ? mOn : mOff;
        if (words == null) return;
        final int[] state = getDrawableState();
        if (mTextColours != null) mTextPaint.setColor(mTextColours.getColorForState(state, 0));
        mTextPaint.drawableState = state;
        final int twice = mThumb != null ? mThumb.getBounds().left + mThumb.getBounds().right : getWidth(), save = c.save();
        c.translate(twice / 2 - words.getWidth() / 2, (top + bottom) / 2 - words.getHeight() / 2);
        words.draw(c);
        c.restoreToCount(save);
    }

    // ---- moved
    private void position(float p) { mPosition = p; invalidate(); }
    @Override public void toggle() { setChecked(!isChecked()); }
    @Override public void setChecked(boolean on) {
        super.setChecked(on);
        /* (One who hears of it may have set it otherwise.) */
        on = isChecked();
        final float to = on ? 1 : 0;
        if (mSlides != null) { mSlides.cancel(); mSlides = null; }
        if (!isAttachedToWindow() || !isLaidOut() || mPosition == to) { position(to); return; }
        mSlides = ValueAnimator.ofFloat(mPosition, to);
        mSlides.setDuration(250);
        mSlides.addUpdateListener(a -> position((Float) a.getAnimatedValue()));
        mSlides.start();
    }
    private boolean onThumb(float x, float y) {
        if (mThumb == null) return false;
        final int at = mLeftEdge + offset(), slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        mThumb.getPadding(mTmp);
        return x > at - slop && x < at + mThumbWidth + mTmp.left + mTmp.right && y > mTopEdge - slop && y < mBottomEdge + slop;
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (mVelocity == null) mVelocity = VelocityTracker.obtain();
        mVelocity.addMovement(e);
        final float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
            if (isEnabled() && onThumb(x, y)) { mTouch = HELD; mTouchX = x; mTouchY = y; }
            break;
        case MotionEvent.ACTION_MOVE:
            if (mTouch == HELD) {
                final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (Math.abs(x - mTouchX) > slop || Math.abs(y - mTouchY) > slop) {
                    mTouch = DRAGGED;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    mTouchX = x;
                    mTouchY = y;
                    return true;
                }
            } else if (mTouch == DRAGGED) {
                final int range = range();
                final float to = Math.max(0, Math.min(1, mPosition + (range != 0 ? (x - mTouchX) / range : x > mTouchX ? 1 : -1)));
                if (to != mPosition) { mTouchX = x; position(to); }
                return true;
            }
            break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
            if (mTouch == DRAGGED) { letGo(e); super.onTouchEvent(e); return true; }
            mTouch = IDLE;
            mVelocity.clear();
            break;
        }
        return super.onTouchEvent(e);
    }
    private void letGo(MotionEvent e) {
        mTouch = IDLE;
        final boolean was = isChecked();
        boolean on = was;
        if (e.getAction() == MotionEvent.ACTION_UP && isEnabled()) {
            mVelocity.computeCurrentVelocity(1000);
            final float speed = mVelocity.getXVelocity();
            on = Math.abs(speed) > ViewConfiguration.get(getContext()).getScaledMinimumFlingVelocity() ? speed > 0 : mPosition > 0.5f;
        }
        if (on != was) playSoundEffect(SoundEffectConstants.CLICK);
        /* (Set either way: the thumb goes to its side.) */
        setChecked(on);
        final MotionEvent none = MotionEvent.obtain(e);
        none.setAction(MotionEvent.ACTION_CANCEL);
        super.onTouchEvent(none);
        none.recycle();
    }
    @Override public CharSequence getAccessibilityClassName() { return Switch.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected java.lang.CharSequence getButtonStateDescription() { return null; }
    public void onPopulateAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent p0) {}
    protected void onProvideStructure(android.view.ViewStructure p0, int p1, int p2) {}
    public java.lang.Runnable setThumbIconAsync(android.graphics.drawable.Icon p0) { return null; }
    public java.lang.Runnable setThumbResourceAsync(int p0) { return null; }
    public java.lang.Runnable setTrackIconAsync(android.graphics.drawable.Icon p0) { return null; }
    public java.lang.Runnable setTrackResourceAsync(int p0) { return null; }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.Switch p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

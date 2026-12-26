package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.Gravity;

/** A button with a checked state, its check mark (the button drawable) at its start. */
public abstract class CompoundButton extends Button implements Checkable {
    public interface OnCheckedChangeListener { void onCheckedChanged(CompoundButton b, boolean checked); }
    private static final int[] CHECKED_STATE_SET = { android.R.attr.state_checked };
    private boolean mChecked, mBroadcasting;
    private Drawable mButtonDrawable;
    private megler.Tint mButtonTint;
    private OnCheckedChangeListener mOnChecked, mOnCheckedInternal;
    public CompoundButton(Context c) { this(c, null); }
    public CompoundButton(Context c, AttributeSet a) { this(c, a, 0); }
    public CompoundButton(Context c, AttributeSet a, int defStyleAttr) { this(c, a, defStyleAttr, 0); }
    public CompoundButton(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.CompoundButton, defStyleAttr, defStyleRes);
        Drawable d = a.getDrawable(megler.S.CompoundButton_button);
        if (d != null) setButtonDrawable(d);
        mButtonTint = megler.Tint.of(a, megler.S.CompoundButton_buttonTint, megler.S.CompoundButton_buttonTintMode);
        boolean checked = a.getBoolean(megler.S.CompoundButton_checked, false);
        a.recycle();
        setChecked(checked);
        applyButtonTint();
    }
    public void toggle() { setChecked(!mChecked); }
    @Override public boolean performClick() { toggle(); boolean h = super.performClick(); if (!h) playSoundEffect(android.view.SoundEffectConstants.CLICK); return h; }
    public boolean isChecked() { return mChecked; }
    public void setChecked(boolean checked) {
        if (mChecked != checked) {
            mChecked = checked;
            refreshDrawableState();
            if (mBroadcasting) return;
            mBroadcasting = true;
            if (mOnChecked != null) mOnChecked.onCheckedChanged(this, mChecked);
            if (mOnCheckedInternal != null) mOnCheckedInternal.onCheckedChanged(this, mChecked);
            mBroadcasting = false;
        }
    }
    public void setOnCheckedChangeListener(OnCheckedChangeListener l) { mOnChecked = l; }
    void setOnCheckedChangeWidgetListener(OnCheckedChangeListener l) { mOnCheckedInternal = l; }
    public void setButtonDrawable(int resId) { setButtonDrawable(resId != 0 ? getContext().getDrawable(resId) : null); }
    public void setButtonDrawable(Drawable d) {
        if (mButtonDrawable != d) {
            if (mButtonDrawable != null) { mButtonDrawable.setCallback(null); unscheduleDrawable(mButtonDrawable); }
            mButtonDrawable = d;
            if (d != null) { d.setCallback(this); if (d.isStateful()) d.setState(getDrawableState()); d.setVisible(getVisibility() == VISIBLE, false); setMinHeight(d.getIntrinsicHeight()); applyButtonTint(); }
            requestLayout();
        }
    }
    public void setButtonIcon(android.graphics.drawable.Icon i) { setButtonDrawable(i == null ? null : i.loadDrawable(getContext())); }
    public Drawable getButtonDrawable() { return mButtonDrawable; }
    private megler.Tint buttonTint() { if (mButtonTint == null) mButtonTint = new megler.Tint(); return mButtonTint; }
    public void setButtonTintList(ColorStateList t) { buttonTint().colours(t); applyButtonTint(); }
    public ColorStateList getButtonTintList() { return megler.Tint.colours(mButtonTint); }
    public void setButtonTintMode(PorterDuff.Mode m) { setButtonTintBlendMode(megler.Tint.blend(m)); }
    public PorterDuff.Mode getButtonTintMode() { return megler.Tint.porterDuff(mButtonTint); }
    public void setButtonTintBlendMode(android.graphics.BlendMode m) { buttonTint().mode(m); applyButtonTint(); }
    public android.graphics.BlendMode getButtonTintBlendMode() { return megler.Tint.mode(mButtonTint); }
    private void applyButtonTint() { if (mButtonDrawable != null) mButtonDrawable = megler.Tint.apply(mButtonTint, mButtonDrawable, getDrawableState()); }
    @Override public int getCompoundPaddingLeft() { int p = super.getCompoundPaddingLeft(); Drawable d = mButtonDrawable; if (d != null) p += d.getIntrinsicWidth(); return p; }
    @Override protected void onDraw(Canvas c) {
        Drawable d = mButtonDrawable;
        if (d != null) {
            int vg = getGravity() & Gravity.VERTICAL_GRAVITY_MASK, h = d.getIntrinsicHeight(), w = d.getIntrinsicWidth();
            int top = vg == Gravity.BOTTOM ? getHeight() - h : vg == Gravity.CENTER_VERTICAL ? (getHeight() - h) / 2 : 0;
            /* (At the view's edge, as Android's: the padding is between it and the text, which apps set for that. It took the padding along, and
               the text stood right beside it.) */
            d.setBounds(0, top, w, top + h);
            if (getBackground() != null) getBackground().setHotspotBounds(0, top, w, top + h);
        }
        super.onDraw(c);
        if (d == null) return;
        if (getScrollX() == 0 && getScrollY() == 0) d.draw(c);
        else { c.translate(getScrollX(), getScrollY()); d.draw(c); c.translate(-getScrollX(), -getScrollY()); }
    }
    @Override protected int[] onCreateDrawableState(int extra) { int[] s = super.onCreateDrawableState(extra + 1); if (isChecked()) mergeDrawableStates(s, CHECKED_STATE_SET); return s; }
    @Override protected void drawableStateChanged() { super.drawableStateChanged(); if (mButtonDrawable != null && mButtonDrawable.isStateful() && mButtonDrawable.setState(getDrawableState())) invalidate(); }
    @Override protected boolean verifyDrawable(android.graphics.drawable.Drawable who) { return super.verifyDrawable(who) || who == mButtonDrawable; }
    @Override public void jumpDrawablesToCurrentState() { super.jumpDrawablesToCurrentState(); if (mButtonDrawable != null) mButtonDrawable.jumpToCurrentState(); }
    /* What it keeps with the page's state, for the page made again and for a fragment that is come back to. */
    static class SavedState extends BaseSavedState {
        boolean checked;
        SavedState(android.os.Parcelable s) { super(s); }
        private SavedState(android.os.Parcel in) { super(in); checked = in.readInt() != 0; }
        @Override public void writeToParcel(android.os.Parcel out, int flags) { super.writeToParcel(out, flags); out.writeInt(checked ? 1 : 0); }
        public static final android.os.Parcelable.Creator<SavedState> CREATOR = new android.os.Parcelable.Creator<SavedState>() {
            @Override public SavedState createFromParcel(android.os.Parcel in) { return new SavedState(in); }
            @Override public SavedState[] newArray(int n) { return new SavedState[n]; }
        };
    }
    @Override public android.os.Parcelable onSaveInstanceState() {
        final SavedState s = new SavedState(super.onSaveInstanceState());
        s.checked = isChecked();
        return s;
    }
    @Override public void onRestoreInstanceState(android.os.Parcelable state) {
        if (!(state instanceof SavedState)) { super.onRestoreInstanceState(state); return; }
        final SavedState s = (SavedState) state;
        super.onRestoreInstanceState(s.getSuperState());
        setChecked(s.checked);
        requestLayout();
    }
    @Override public CharSequence getAccessibilityClassName() { return CompoundButton.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    public android.view.autofill.AutofillValue getAutofillValue() { return null; }
    protected java.lang.CharSequence getButtonStateDescription() { return null; }
    public int getHorizontalOffsetForDrawables() { return 0; }
    public void onInitializeAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent p0) {}
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo p0) {}
    protected void onProvideStructure(android.view.ViewStructure p0, int p1, int p2) {}
    public void onResolveDrawables(int p0) {}
    public java.lang.Runnable setButtonDrawableAsync(int p0) { return null; }
    public java.lang.Runnable setButtonIconAsync(android.graphics.drawable.Icon p0) { return null; }
    protected void setDefaultStateDescription() {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.CompoundButton p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

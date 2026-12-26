package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

public class CheckedTextView extends TextView implements Checkable {
    private static final int[] CHECKED_STATE_SET = { android.R.attr.state_checked };
    private boolean mChecked;
    private Drawable mCheckMark;
    public CheckedTextView(Context c) { this(c, null); }
    public CheckedTextView(Context c, AttributeSet a) { this(c, a, android.R.attr.checkedTextViewStyle); }
    public CheckedTextView(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public CheckedTextView(Context c, AttributeSet attrs, int s, int r) {
        super(c, attrs, s, r);
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.CheckedTextView, s, r);
        Drawable d = a.getDrawable(megler.S.CheckedTextView_checkMark);
        mCheckMarkTint = megler.Tint.of(a, megler.S.CheckedTextView_checkMarkTint, megler.S.CheckedTextView_checkMarkTintMode);
        if (d != null) setCheckMarkDrawable(d);
        setChecked(a.getBoolean(megler.S.CheckedTextView_checked, false));
        a.recycle();
    }
    public void toggle() { setChecked(!mChecked); }
    public boolean isChecked() { return mChecked; }
    public void setChecked(boolean c) { if (mChecked != c) { mChecked = c; refreshDrawableState(); } }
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
    public void setCheckMarkDrawable(int r) { setCheckMarkDrawable(r != 0 ? getContext().getDrawable(r) : null); }
    public void setCheckMarkDrawable(Drawable d) { if (mCheckMark != null) mCheckMark.setCallback(null); mCheckMark = d; if (d != null) { d.setCallback(this); if (d.isStateful()) d.setState(getDrawableState()); applyCheckMarkTint(); } requestLayout(); }
    public Drawable getCheckMarkDrawable() { return mCheckMark; }
    private megler.Tint mCheckMarkTint;
    private megler.Tint checkMarkTint() { if (mCheckMarkTint == null) mCheckMarkTint = new megler.Tint(); return mCheckMarkTint; }
    public void setCheckMarkTintList(android.content.res.ColorStateList t) { checkMarkTint().colours(t); applyCheckMarkTint(); }
    public android.content.res.ColorStateList getCheckMarkTintList() { return megler.Tint.colours(mCheckMarkTint); }
    public void setCheckMarkTintMode(android.graphics.PorterDuff.Mode m) { setCheckMarkTintBlendMode(megler.Tint.blend(m)); }
    public android.graphics.PorterDuff.Mode getCheckMarkTintMode() { return megler.Tint.porterDuff(mCheckMarkTint); }
    public void setCheckMarkTintBlendMode(android.graphics.BlendMode m) { checkMarkTint().mode(m); applyCheckMarkTint(); }
    public android.graphics.BlendMode getCheckMarkTintBlendMode() { return megler.Tint.mode(mCheckMarkTint); }
    private void applyCheckMarkTint() { if (mCheckMark != null) mCheckMark = megler.Tint.apply(mCheckMarkTint, mCheckMark, getDrawableState()); }
    @Override public int getCompoundPaddingRight() { return super.getCompoundPaddingRight() + (mCheckMark != null ? mCheckMark.getIntrinsicWidth() : 0); }
    @Override protected int[] onCreateDrawableState(int extra) { int[] s = super.onCreateDrawableState(extra + 1); if (isChecked()) mergeDrawableStates(s, CHECKED_STATE_SET); return s; }
    @Override protected void drawableStateChanged() { super.drawableStateChanged(); if (mCheckMark != null && mCheckMark.isStateful()) mCheckMark.setState(getDrawableState()); invalidate(); }
    @Override protected boolean verifyDrawable(Drawable who) { return who == mCheckMark || super.verifyDrawable(who); }
    @Override public void jumpDrawablesToCurrentState() { super.jumpDrawablesToCurrentState(); if (mCheckMark != null) mCheckMark.jumpToCurrentState(); }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (mCheckMark != null) {
            int h = mCheckMark.getIntrinsicHeight(), w = mCheckMark.getIntrinsicWidth(), top = (getHeight() - h) / 2, right = getWidth() - getPaddingRight();
            mCheckMark.setBounds(right - w + getScrollX(), top, right + getScrollX(), top + h);
            mCheckMark.draw(c);
        }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    protected void internalSetPadding(int p0, int p1, int p2, int p3) {}
    public void onInitializeAccessibilityEventInternal(android.view.accessibility.AccessibilityEvent p0) {}
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.CheckedTextView p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

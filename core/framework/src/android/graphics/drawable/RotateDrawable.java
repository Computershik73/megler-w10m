package android.graphics.drawable;

import android.graphics.*;

public class RotateDrawable extends DrawableWrapper {
    private float mFrom = 0, mTo = 360, mPx = 0.5f, mPy = 0.5f;
    private boolean mPxRelative = true, mPyRelative = true;
    public RotateDrawable() { super(null); }
    public void setFromDegrees(float d) { if (mFrom != d) { mFrom = d; invalidateSelf(); } }
    public void setToDegrees(float d) { if (mTo != d) { mTo = d; invalidateSelf(); } }
    /** The point it turns round: a part of its width and height, or pixels from its left and top where it is told so. */
    public void setPivotX(float x) { if (mPx != x) { mPx = x; invalidateSelf(); } }
    public void setPivotY(float y) { if (mPy != y) { mPy = y; invalidateSelf(); } }
    public float getPivotX() { return mPx; }
    public float getPivotY() { return mPy; }
    public void setPivotXRelative(boolean r) { if (mPxRelative != r) { mPxRelative = r; invalidateSelf(); } }
    public void setPivotYRelative(boolean r) { if (mPyRelative != r) { mPyRelative = r; invalidateSelf(); } }
    public boolean isPivotXRelative() { return mPxRelative; }
    public boolean isPivotYRelative() { return mPyRelative; }
    public float getFromDegrees() { return mFrom; } public float getToDegrees() { return mTo; }
    /** Megler: a rotation of this one's angles and pivot round that drawable, for a copy through the constant state (DrawableWrapper). */
    @Override DrawableWrapper meglerNewAround(Drawable d) {
        RotateDrawable r = new RotateDrawable();
        r.mFrom = mFrom; r.mTo = mTo; r.mPx = mPx; r.mPy = mPy; r.mPxRelative = mPxRelative; r.mPyRelative = mPyRelative;
        r.setDrawable(d);
        return r;
    }
    @Override protected boolean onLevelChange(int l) { super.onLevelChange(l); invalidateSelf(); return true; }
    @Override public void draw(Canvas c) {
        Drawable d = getDrawable(); if (d == null) return;
        Rect b = getBounds();
        c.save();
        c.rotate(mFrom + (mTo - mFrom) * getLevel() / 10000f, b.left + (mPxRelative ? b.width() * mPx : mPx), b.top + (mPyRelative ? b.height() * mPy : mPy));
        d.draw(c);
        c.restore();
    }
}

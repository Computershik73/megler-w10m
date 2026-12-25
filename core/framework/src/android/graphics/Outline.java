package android.graphics;

/**
 * The shape a view or a node has for its shadow and for what is clipped to it: nothing, a rectangle with round corners of one radius, or a path.
 * What it is set to is copied, and the shape says which of the three it is: a rectangle without an area, or a path with nothing in it, is nothing.
 */
public final class Outline {
    public static final int MODE_EMPTY = 0, MODE_ROUND_RECT = 1, MODE_PATH = 2;
    private static final float RADIUS_UNDEFINED = Float.NEGATIVE_INFINITY;
    public int mMode = MODE_EMPTY;
    /** The path, only where the mode is MODE_PATH; the rectangle and its corners only where it is MODE_ROUND_RECT. */
    public Path mPath;
    public final Rect mRect = new Rect();
    public float mRadius = RADIUS_UNDEFINED;
    public float mAlpha;

    public Outline() {}
    public Outline(Outline src) { set(src); }
    public void set(Outline src) {
        mMode = src.mMode;
        if (src.mMode == MODE_PATH) {
            if (mPath == null) mPath = new Path();
            mPath.set(src.mPath);
        }
        mRect.set(src.mRect);
        mRadius = src.mRadius;
        mAlpha = src.mAlpha;
    }
    /** Nothing. The alpha stays. */
    public void setEmpty() {
        if (mPath != null) mPath.rewind();
        mMode = MODE_EMPTY;
        mRect.setEmpty();
        mRadius = RADIUS_UNDEFINED;
    }
    public boolean isEmpty() { return mMode == MODE_EMPTY; }
    public boolean canClip() { return true; }
    public void setAlpha(float alpha) { mAlpha = alpha; }
    public float getAlpha() { return mAlpha; }
    public void setRect(int left, int top, int right, int bottom) { setRoundRect(left, top, right, bottom, 0f); }
    public void setRect(Rect rect) { setRect(rect.left, rect.top, rect.right, rect.bottom); }
    public void setRoundRect(int left, int top, int right, int bottom, float radius) {
        if (left >= right || top >= bottom) { setEmpty(); return; }
        if (mMode == MODE_PATH) mPath.rewind();
        mMode = MODE_ROUND_RECT;
        mRect.set(left, top, right, bottom);
        mRadius = radius;
    }
    public void setRoundRect(Rect rect, float radius) { setRoundRect(rect.left, rect.top, rect.right, rect.bottom, radius); }
    /** The rectangle, false where the outline is none. */
    public boolean getRect(Rect out) {
        if (mMode != MODE_ROUND_RECT) return false;
        out.set(mRect);
        return true;
    }
    /** The radius of a rectangle's corners, less than nothing where the outline is none. */
    public float getRadius() { return mRadius; }
    /** A circle is a rectangle with round corners; another oval is a path. */
    public void setOval(int left, int top, int right, int bottom) {
        if (left >= right || top >= bottom) { setEmpty(); return; }
        if (bottom - top == right - left) { setRoundRect(left, top, right, bottom, (bottom - top) / 2f); return; }
        path().addOval(left, top, right, bottom, Path.Direction.CW);
    }
    public void setOval(Rect rect) { setOval(rect.left, rect.top, rect.right, rect.bottom); }
    @Deprecated public void setConvexPath(Path convexPath) { setPath(convexPath); }
    public void setPath(Path path) {
        if (path.isEmpty()) { setEmpty(); return; }
        path().set(path);
    }
    /* A path from now on, with nothing in it yet. */
    private Path path() {
        if (mPath == null) mPath = new Path();
        else mPath.rewind();
        mMode = MODE_PATH;
        mRect.setEmpty();
        mRadius = RADIUS_UNDEFINED;
        return mPath;
    }
    public void offset(int dx, int dy) {
        if (mMode == MODE_ROUND_RECT) mRect.offset(dx, dy);
        else if (mMode == MODE_PATH) mPath.offset(dx, dy);
    }
}

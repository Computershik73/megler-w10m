// Overlay of core/framework/gen-src/android/view/animation/GridLayoutAnimationController.java, which was signatures alone: the animation of a group's
// children by their column and row, as Android's.
package android.view.animation;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.View;

public class GridLayoutAnimationController extends LayoutAnimationController {
    public static final int DIRECTION_LEFT_TO_RIGHT = 0, DIRECTION_RIGHT_TO_LEFT = 1, DIRECTION_TOP_TO_BOTTOM = 0, DIRECTION_BOTTOM_TO_TOP = 2, DIRECTION_HORIZONTAL_MASK = 1, DIRECTION_VERTICAL_MASK = 2;
    public static final int PRIORITY_NONE = 0, PRIORITY_COLUMN = 1, PRIORITY_ROW = 2;
    public static class AnimationParameters extends LayoutAnimationController.AnimationParameters { public int column, row, columnsCount, rowsCount; }
    private float mColumnDelay, mRowDelay;
    private int mDirection, mDirectionPriority;

    public GridLayoutAnimationController(Context c, AttributeSet attrs) {
        super(c, attrs);
        final TypedArray a = c.obtainStyledAttributes(attrs, new int[] { android.R.attr.columnDelay, android.R.attr.rowDelay, android.R.attr.direction, android.R.attr.directionPriority });
        mColumnDelay = part(a.peekValue(0), 0);
        mRowDelay = part(a.peekValue(1), 0);
        mDirection = a.getInt(2, DIRECTION_LEFT_TO_RIGHT | DIRECTION_TOP_TO_BOTTOM);
        mDirectionPriority = a.getInt(3, PRIORITY_NONE);
        a.recycle();
    }
    public GridLayoutAnimationController(Animation a) { this(a, 0.5f, 0.5f); }
    public GridLayoutAnimationController(Animation a, float columnDelay, float rowDelay) { super(a); mColumnDelay = columnDelay; mRowDelay = rowDelay; }

    public float getColumnDelay() { return mColumnDelay; }
    public void setColumnDelay(float d) { mColumnDelay = d; }
    public float getRowDelay() { return mRowDelay; }
    public void setRowDelay(float d) { mRowDelay = d; }
    public int getDirection() { return mDirection; }
    public void setDirection(int d) { mDirection = d; }
    public int getDirectionPriority() { return mDirectionPriority; }
    public void setDirectionPriority(int p) { mDirectionPriority = p; }
    @Override public boolean willOverlap() { return mColumnDelay < 1 || mRowDelay < 1; }

    @Override protected long getDelayForView(View v) {
        final AnimationParameters p = (AnimationParameters) v.getLayoutParams().layoutAnimationParameters;
        if (p == null) return 0;
        int column = place(p.column, p.columnsCount), row = place(p.row, p.rowsCount);
        if ((mDirection & DIRECTION_HORIZONTAL_MASK) == DIRECTION_RIGHT_TO_LEFT) column = p.columnsCount - 1 - column;
        if ((mDirection & DIRECTION_VERTICAL_MASK) == DIRECTION_BOTTOM_TO_TOP) row = p.rowsCount - 1 - row;
        final long time = mAnimation.getDuration();
        final float across = mColumnDelay * time, down = mRowDelay * time;
        if (mDirectionPriority == PRIORITY_COLUMN) return spread((long) (row * down + column * p.rowsCount * down), p.rowsCount * down + p.columnsCount * p.rowsCount * down);
        if (mDirectionPriority == PRIORITY_ROW) return spread((long) (column * across + row * p.columnsCount * across), p.columnsCount * across + p.rowsCount * p.columnsCount * across);
        return spread((long) (column * across + row * down), p.columnsCount * across + p.rowsCount * down);
    }
}

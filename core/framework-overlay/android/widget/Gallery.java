package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.ContextMenu.ContextMenuInfo;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.Transformation;

/**
 * Megler: a row of items of which the one in the middle is selected, as Android's class of the name lays it out, scrolls and throws it: out of use since
 * Android 4.1, and in the picture viewers, players and shops of the years before. The items are laid out from the selected one to both edges;
 * dragged, those that leave are let go of and the ones that come are made; let go of, the row comes to rest with an item in the
 * middle. A tap brings its item there, the others are drawn as strong as unselectedAlpha says.
 */
@Deprecated
public class Gallery extends AbsSpinner implements GestureDetector.OnGestureListener {
    /* How long a drag may be the beginning of a throw, during which the listener is not told (setCallbackDuringFling(false)). */
    private static final int MAY_BE_A_FLING_MS = 250;
    private int mSpacing, mAnimationDuration = 400, mGravity;
    private float mUnselectedAlpha;
    private GestureDetector mGestureDetector;
    private int mDownTouchPosition = INVALID_POSITION;
    private View mDownTouchView, mSelectedChild;
    private boolean mCallbackDuringFling = true, mCallbackOnUnselectedItemClick = true, mSuppressSelectionChanged, mFirstScroll, mInvokeKeyDown, mStopFling;
    private int mSelectedCenterOffset, mWidthSpec, mHeightSpec;
    private AdapterContextMenuInfo mContextMenuInfo;
    private final Flinger mFlinger = new Flinger();
    private final Runnable mTellAgain = () -> {
        mSuppressSelectionChanged = false;
        selectionChanged();
    };
    private final Runnable mUnpress = this::unpress;

    public Gallery(Context c) { this(c, null); }
    public Gallery(Context c, AttributeSet attrs) { this(c, attrs, android.R.attr.galleryStyle); }
    public Gallery(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public Gallery(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        final TypedArray a = c.obtainStyledAttributes(attrs, android.R.styleable.Gallery, defStyleAttr, defStyleRes);
        final int gravity = a.getInt(android.R.styleable.Gallery_gravity, -1), ms = a.getInt(android.R.styleable.Gallery_animationDuration, -1);
        if (gravity >= 0) setGravity(gravity);
        if (ms > 0) setAnimationDuration(ms);
        setSpacing(a.getDimensionPixelOffset(android.R.styleable.Gallery_spacing, 0));
        setUnselectedAlpha(a.getFloat(android.R.styleable.Gallery_unselectedAlpha, 0.5f));
        a.recycle();
        setChildrenDrawingOrderEnabled(true);
        setStaticTransformationsEnabled(true);
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mGestureDetector != null) return;
        mGestureDetector = new GestureDetector(getContext(), this);
        mGestureDetector.setIsLongpressEnabled(true);
    }
    public void setCallbackDuringFling(boolean tell) { mCallbackDuringFling = tell; }
    public void setCallbackOnUnselectedItemClick(boolean tell) { mCallbackOnUnselectedItemClick = tell; }
    public void setAnimationDuration(int ms) { mAnimationDuration = ms; }
    public void setSpacing(int spacing) { mSpacing = spacing; }
    public void setUnselectedAlpha(float alpha) { mUnselectedAlpha = alpha; }
    public void setGravity(int gravity) {
        if (mGravity == gravity) return;
        mGravity = gravity;
        requestLayout();
    }
    @Override protected boolean getChildStaticTransformation(View child, Transformation t) {
        t.clear();
        t.setAlpha(child == mSelectedChild ? 1f : mUnselectedAlpha);
        return true;
    }
    @Override protected int computeHorizontalScrollExtent() { return 1; }
    @Override protected int computeHorizontalScrollOffset() { return mSelectedPosition; }
    @Override protected int computeHorizontalScrollRange() { return mItemCount; }
    @Override protected boolean checkLayoutParams(ViewGroup.LayoutParams p) { return p instanceof LayoutParams; }
    @Override protected ViewGroup.LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) { return new LayoutParams(p); }
    @Override public ViewGroup.LayoutParams generateLayoutParams(AttributeSet attrs) { return new LayoutParams(getContext(), attrs); }
    @Override protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    // ---- its size: the selected item's
    @Override protected void onMeasure(int ws, int hs) {
        int w = 0, h = 0;
        final int at = getSelectedItemPosition();
        if (mAdapter != null && at >= 0 && at < mAdapter.getCount()) {
            View v = mDataChanged ? null : childOf(at);
            if (v == null && !mDataChanged && mMeasuredAt == at) v = mMeasured;
            /* (Kept for the layout that follows.) */
            if (v == null) v = mMeasured = mAdapter.getView(mMeasuredAt = at, null, this);
            if (v != null) {
                if (v.getLayoutParams() == null) v.setLayoutParams(generateDefaultLayoutParams());
                measureItem(v, ws, hs);
                w = v.getMeasuredWidth();
                h = v.getMeasuredHeight();
            }
        }
        w = Math.max(w + mPaddingLeft + mPaddingRight, getSuggestedMinimumWidth());
        h = Math.max(h + mPaddingTop + mPaddingBottom, getSuggestedMinimumHeight());
        setMeasuredDimension(resolveSizeAndState(w, ws, 0), resolveSizeAndState(h, hs, 0));
        mWidthSpec = ws;
        mHeightSpec = hs;
    }
    private View mMeasured;
    private int mMeasuredAt = INVALID_POSITION;
    private void measureItem(View v, int ws, int hs) {
        final ViewGroup.LayoutParams p = v.getLayoutParams();
        v.measure(getChildMeasureSpec(ws, mPaddingLeft + mPaddingRight, p.width), getChildMeasureSpec(hs, mPaddingTop + mPaddingBottom, p.height));
    }

    // ---- the row
    private View childOf(int position) { return getChildAt(position - mFirstPosition); }
    private int center() { return (getWidth() - mPaddingLeft - mPaddingRight) / 2 + mPaddingLeft; }
    private static int centerOf(View v) { return v.getLeft() + v.getWidth() / 2; }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        mInLayout = true;
        try { layoutRow(); } finally { mInLayout = false; }
    }
    private void layoutRow() {
        mItemCount = mAdapter == null ? 0 : mAdapter.getCount();
        final View[] had = new View[getChildCount()];
        final int hadFrom = mFirstPosition;
        for (int i = 0; i < had.length; i++) had[i] = getChildAt(i);
        detachAllViewsFromParent();
        if (mItemCount == 0) {
            for (View v : had) removeDetachedView(v, false);
            mSelectedChild = null;
            mDataChanged = false;
            mFirstPosition = 0;
            setSelectedPositionInt(INVALID_POSITION);
            setNextSelectedPositionInt(INVALID_POSITION);
            checkSelectionChanged();
            invalidate();
            return;
        }
        if (mNextSelectedPosition >= mItemCount) setNextSelectedPositionInt(mItemCount - 1);
        if (mNextSelectedPosition >= 0) super.setSelectedPositionInt(mNextSelectedPosition);
        else if (mSelectedPosition < 0) super.setSelectedPositionInt(0);
        /* (The rows that were there are the same items' again, while the data is.) */
        mHad = mDataChanged ? null : had;
        mHadFrom = hadFrom;
        mFirstPosition = mSelectedPosition;
        final View selected = addItem(mSelectedPosition, 0, true);
        selected.offsetLeftAndRight(center() - selected.getWidth() / 2 - selected.getLeft() + mSelectedCenterOffset);
        fillRight();
        fillLeft();
        mHad = null;
        for (View v : had) if (v != null && v.getParent() == null) removeDetachedView(v, false);
        mDataChanged = false;
        setNextSelectedPositionInt(mSelectedPosition);
        selectedChild();
        invalidate();
        checkSelectionChanged();
    }
    private View[] mHad;
    private int mHadFrom;
    /* Its view, added to the row's end or beginning with its edge at x. */
    private View addItem(int position, int x, boolean fromLeft) {
        View v = null;
        final int i = position - mHadFrom;
        if (mHad != null && i >= 0 && i < mHad.length) {
            v = mHad[i];
            mHad[i] = null;
        }
        final boolean known = v != null;
        if (!known && position == mMeasuredAt) v = mMeasured;
        if (position == mMeasuredAt) {
            mMeasured = null;
            mMeasuredAt = INVALID_POSITION;
        }
        if (v == null) v = mAdapter.getView(position, null, this);
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p == null) p = generateDefaultLayoutParams();
        else if (!checkLayoutParams(p)) p = generateLayoutParams(p);
        /* (Always after or before the others, on the side it is on.) */
        final int index = fromLeft != (getLayoutDirection() == LAYOUT_DIRECTION_RTL) ? -1 : 0;
        if (known) attachViewToParent(v, index, p);
        else addViewInLayout(v, index, p, true);
        v.setSelected(position == mSelectedPosition);
        measureItem(v, mWidthSpec, mHeightSpec);
        final int w = v.getMeasuredWidth(), h = v.getMeasuredHeight(), room = getMeasuredHeight() - mPaddingTop - mPaddingBottom - h;
        int top = 0;
        switch (mGravity & Gravity.VERTICAL_GRAVITY_MASK) {
        case Gravity.TOP: top = mPaddingTop; break;
        case Gravity.CENTER_VERTICAL: top = mPaddingTop + room / 2; break;
        case Gravity.BOTTOM: top = mPaddingTop + room; break;
        }
        final int left = fromLeft ? x : x - w;
        v.layout(left, top, left + w, top + h);
        return v;
    }
    private void fillLeft() {
        final View first = getChildAt(0);
        if (first == null) { mStopFling = true; return; }
        int edge = first.getLeft() - mSpacing;
        for (int at = mFirstPosition - 1; at >= 0 && edge > mPaddingLeft; at--) {
            final View v = addItem(at, edge, false);
            mFirstPosition = at;
            edge = v.getLeft() - mSpacing;
        }
    }
    private void fillRight() {
        final int n = getChildCount(), right = getWidth() - mPaddingRight;
        final View last = getChildAt(n - 1);
        if (last == null) { mStopFling = true; return; }
        int edge = last.getRight() + mSpacing;
        for (int at = mFirstPosition + n; at < mItemCount && edge < right; at++) edge = addItem(at, edge, true).getRight() + mSpacing;
    }
    /* The row moved by the finger or a throw: no further than its first or last item comes to the middle. */
    private void moveRow(int by) {
        if (getChildCount() == 0) return;
        final boolean toLeft = by < 0;
        final View end = childOf(toLeft ? mItemCount - 1 : 0);
        int may = by;
        if (end != null) {
            final int left = center() - centerOf(end);
            may = toLeft ? Math.min(0, Math.max(left, by)) : Math.max(0, Math.min(left, by));
        }
        if (may != by) {
            mFlinger.end(false);
            cameToRest();
        }
        for (int i = getChildCount() - 1; i >= 0; i--) getChildAt(i).offsetLeftAndRight(may);
        dropItems(toLeft);
        if (toLeft) fillRight();
        else fillLeft();
        selectCentered();
        if (mSelectedChild != null) mSelectedCenterOffset = centerOf(mSelectedChild) - getWidth() / 2;
        onScrollChanged(0, 0, 0, 0);
        invalidate();
    }
    /* Those that left the row's edge (one always stays: where a throw took them all out in one step, the next to come). */
    private void dropItems(boolean left) {
        final int n = getChildCount(), edgeLeft = mPaddingLeft, edgeRight = getWidth() - mPaddingRight;
        int start = 0, count = 0;
        if (left) {
            while (count < n - 1 && getChildAt(count).getRight() < edgeLeft) count++;
            mFirstPosition += count;
        } else {
            while (count < n - 1 && getChildAt(n - 1 - count).getLeft() > edgeRight) count++;
            start = n - count;
        }
        if (count > 0) removeViewsInLayout(start, count);
    }
    private void selectCentered() {
        if (mSelectedChild == null) return;
        final int middle = center();
        if (mSelectedChild.getParent() == this && mSelectedChild.getLeft() <= middle && mSelectedChild.getRight() >= middle) return;
        int nearest = 0, least = Integer.MAX_VALUE;
        for (int i = getChildCount() - 1; i >= 0; i--) {
            final View v = getChildAt(i);
            if (v.getLeft() <= middle && v.getRight() >= middle) { nearest = i; break; }
            final int d = Math.min(Math.abs(v.getLeft() - middle), Math.abs(v.getRight() - middle));
            if (d < least) { least = d; nearest = i; }
        }
        final int at = mFirstPosition + nearest;
        if (at == mSelectedPosition) return;
        setSelectedPositionInt(at);
        setNextSelectedPositionInt(at);
        checkSelectionChanged();
    }
    private void toSlots() {
        if (getChildCount() == 0 || mSelectedChild == null) return;
        final int by = center() - centerOf(mSelectedChild);
        if (by != 0) mFlinger.go(by);
        else cameToRest();
    }
    private void cameToRest() {
        if (mSuppressSelectionChanged) {
            mSuppressSelectionChanged = false;
            super.selectionChanged();
        }
        mSelectedCenterOffset = 0;
        invalidate();
    }
    @Override void selectionChanged() { if (!mSuppressSelectionChanged) super.selectionChanged(); }
    @Override void setSelectedPositionInt(int position) {
        super.setSelectedPositionInt(position);
        selectedChild();
    }
    private void selectedChild() {
        final View was = mSelectedChild, now = mSelectedChild = childOf(mSelectedPosition);
        if (now == null) return;
        now.setSelected(true);
        now.setFocusable(true);
        if (hasFocus()) now.requestFocus();
        /* (The one before, if it is one of the row's still: its own state is what it goes back to.) */
        if (was != null && was != now) {
            was.setSelected(false);
            was.setFocusable(false);
        }
    }
    @Override public View getSelectedView() { return mItemCount > 0 && mSelectedPosition >= 0 ? childOf(mSelectedPosition) : null; }
    @Override public int pointToPosition(int x, int y) {
        final Rect r = new Rect();
        for (int i = getChildCount() - 1; i >= 0; i--) {
            final View v = getChildAt(i);
            if (v.getVisibility() != VISIBLE) continue;
            v.getHitRect(r);
            if (r.contains(x, y)) return mFirstPosition + i;
        }
        return INVALID_POSITION;
    }
    /* (The selected one last, over its neighbours.) */
    @Override protected int getChildDrawingOrder(int n, int i) {
        final int selected = mSelectedPosition - mFirstPosition;
        if (selected < 0 || selected >= n) return i;
        return i == n - 1 ? selected : i >= selected ? i + 1 : i;
    }

    // ---- the finger
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (mGestureDetector == null) return false;
        final boolean took = mGestureDetector.onTouchEvent(e);
        if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
            if (mFlinger.finished()) toSlots();
            unpress();
        }
        return took;
    }
    @Override public boolean onDown(MotionEvent e) {
        mFlinger.stop(false);
        mDownTouchPosition = pointToPosition((int) e.getX(), (int) e.getY());
        if (mDownTouchPosition >= 0) {
            mDownTouchView = childOf(mDownTouchPosition);
            mDownTouchView.setPressed(true);
        }
        mFirstScroll = true;
        return true;
    }
    @Override public void onShowPress(MotionEvent e) {}
    @Override public boolean onSingleTapUp(MotionEvent e) {
        if (mDownTouchPosition < 0) return false;
        scrollToChild(mDownTouchPosition - mFirstPosition);
        if (mCallbackOnUnselectedItemClick || mDownTouchPosition == mSelectedPosition)
            performItemClick(mDownTouchView, mDownTouchPosition, mAdapter.getItemId(mDownTouchPosition));
        return true;
    }
    @Override public boolean onScroll(MotionEvent from, MotionEvent to, float dx, float dy) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        if (mCallbackDuringFling) {
            mSuppressSelectionChanged = false;
        } else if (mFirstScroll) {
            mSuppressSelectionChanged = true;
            postDelayed(mTellAgain, MAY_BE_A_FLING_MS);
        }
        moveRow(-(int) dx);
        mFirstScroll = false;
        return true;
    }
    @Override public boolean onFling(MotionEvent from, MotionEvent to, float vx, float vy) {
        if (!mCallbackDuringFling) {
            removeCallbacks(mTellAgain);
            mSuppressSelectionChanged = true;
        }
        mFlinger.fling((int) -vx);
        return true;
    }
    @Override public void onLongPress(MotionEvent e) {
        if (mDownTouchPosition < 0) return;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        longPress(mDownTouchView, mDownTouchPosition, getItemIdAtPosition(mDownTouchPosition), e.getX(), e.getY(), true);
    }
    private boolean longPress(View v, int position, long id, float x, float y, boolean at) {
        boolean done = mOnItemLongClickListener != null && mOnItemLongClickListener.onItemLongClick(this, mDownTouchView, mDownTouchPosition, id);
        if (!done) {
            mContextMenuInfo = new AdapterContextMenuInfo(v, position, id);
            done = at ? super.showContextMenuForChild(v, x, y) : super.showContextMenuForChild(this);
        }
        if (done) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        return done;
    }
    private void press(View v) {
        if (v != null) v.setPressed(true);
        setPressed(true);
    }
    private void unpress() {
        for (int i = getChildCount() - 1; i >= 0; i--) getChildAt(i).setPressed(false);
        setPressed(false);
    }
    /* (Its state is its items' own; pressed is the selected one's.) */
    @Override public void dispatchSetSelected(boolean selected) {}
    @Override protected void dispatchSetPressed(boolean pressed) { if (mSelectedChild != null) mSelectedChild.setPressed(pressed); }
    @Override protected ContextMenuInfo getContextMenuInfo() { return mContextMenuInfo; }
    @Override public boolean showContextMenuForChild(View v) { return menuOf(v, 0, 0, false); }
    @Override public boolean showContextMenuForChild(View v, float x, float y) { return menuOf(v, x, y, true); }
    private boolean menuOf(View v, float x, float y, boolean at) {
        final int position = getPositionForView(v);
        return position >= 0 && longPress(v, position, mAdapter.getItemId(position), x, y, at);
    }
    @Override public boolean showContextMenu() { return selectedMenu(0, 0, false); }
    @Override public boolean showContextMenu(float x, float y) { return selectedMenu(x, y, true); }
    private boolean selectedMenu(float x, float y, boolean at) {
        final View v = isPressed() && mSelectedPosition >= 0 ? childOf(mSelectedPosition) : null;
        return v != null && longPress(v, mSelectedPosition, mSelectedRowId, x, y, at);
    }

    // ---- the keys: its own, not its items'
    @Override public boolean dispatchKeyEvent(KeyEvent e) { return e.dispatch(this, null, null); }
    @Override public boolean onKeyDown(int code, KeyEvent e) {
        switch (code) {
        case KeyEvent.KEYCODE_DPAD_LEFT:
            if (moveTo(-1)) { playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT); return true; }
            break;
        case KeyEvent.KEYCODE_DPAD_RIGHT:
            if (moveTo(1)) { playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT); return true; }
            break;
        case KeyEvent.KEYCODE_DPAD_CENTER:
        case KeyEvent.KEYCODE_ENTER:
            mInvokeKeyDown = true;
            break;
        }
        return super.onKeyDown(code, e);
    }
    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (!KeyEvent.isConfirmKey(code)) return super.onKeyUp(code, e);
        if (mInvokeKeyDown && mItemCount > 0) {
            press(mSelectedChild);
            postDelayed(mUnpress, ViewConfiguration.getPressedStateDuration());
            performItemClick(childOf(mSelectedPosition), mSelectedPosition, mAdapter.getItemId(mSelectedPosition));
        }
        mInvokeKeyDown = false;
        return true;
    }
    private boolean moveTo(int by) {
        final int at = mSelectedPosition + (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -by : by);
        if (mItemCount <= 0 || at < 0 || at >= mItemCount) return false;
        scrollToChild(at - mFirstPosition);
        return true;
    }
    private void scrollToChild(int index) {
        final View v = getChildAt(index);
        if (v != null) mFlinger.go(center() - centerOf(v));
    }
    @Override protected void onFocusChanged(boolean gain, int direction, Rect from) {
        super.onFocusChanged(gain, direction, from);
        if (!gain || mSelectedChild == null) return;
        mSelectedChild.requestFocus(direction);
        mSelectedChild.setSelected(true);
    }
    @Override public CharSequence getAccessibilityClassName() { return Gallery.class.getName(); }

    /* The row on its way by itself: thrown, or to where an item is in the middle. */
    private final class Flinger implements Runnable {
        private final Scroller mScroller = new Scroller(getContext());
        private int mLast;
        boolean finished() { return mScroller.isFinished(); }
        void fling(int velocity) {
            if (velocity == 0) return;
            removeCallbacks(this);
            mLast = velocity < 0 ? Integer.MAX_VALUE : 0;
            mScroller.fling(mLast, 0, velocity, 0, 0, Integer.MAX_VALUE, 0, Integer.MAX_VALUE);
            post(this);
        }
        void go(int by) {
            if (by == 0) return;
            removeCallbacks(this);
            mLast = 0;
            mScroller.startScroll(0, 0, -by, 0, mAnimationDuration);
            post(this);
        }
        void stop(boolean slots) {
            removeCallbacks(this);
            end(slots);
        }
        void end(boolean slots) {
            mScroller.forceFinished(true);
            if (slots) toSlots();
        }
        @Override public void run() {
            if (mItemCount == 0) {
                end(true);
                return;
            }
            mStopFling = false;
            final boolean more = mScroller.computeScrollOffset();
            final int x = mScroller.getCurrX(), page = getWidth() - mPaddingLeft - mPaddingRight - 1;
            /* (Never by more than what is seen: an item at least stays to go on from.) */
            final int by = Math.max(-page, Math.min(mLast - x, page));
            mDownTouchPosition = by > 0 ? mFirstPosition : mFirstPosition + getChildCount() - 1;
            moveRow(by);
            if (more && !mStopFling && !mScroller.isFinished()) {
                mLast = x;
                post(this);
            } else {
                end(true);
            }
        }
    }
    public static class LayoutParams extends ViewGroup.LayoutParams {
        public LayoutParams(Context c, AttributeSet attrs) { super(c, attrs); }
        public LayoutParams(int w, int h) { super(w, h); }
        public LayoutParams(ViewGroup.LayoutParams p) { super(p); }
    }
}

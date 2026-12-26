package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;

/**
 * Megler: a handle that is dragged across its parent and brings its content along, as Android's class of the name has it: out of use since Android 4.2,
 * and in the players and launchers of 2010 to 2012. With its signatures alone Winamp 0.9 ended at its start (report #357: getContent() was null).
 *
 * The content has what the handle and topOffset leave of the drawer, and lies where it is when the drawer is open. It is hidden while it is not open; while the
 * handle moves it is drawn behind it. Let go of, the handle goes on by its speed and a constant acceleration, to the end it is
 * nearer to or was thrown at.
 */
@Deprecated
public class SlidingDrawer extends ViewGroup {
    public static final int ORIENTATION_HORIZONTAL = 0;
    public static final int ORIENTATION_VERTICAL = 1;
    public interface OnDrawerOpenListener { void onDrawerOpened(); }
    public interface OnDrawerCloseListener { void onDrawerClosed(); }
    public interface OnDrawerScrollListener {
        void onScrollStarted();
        void onScrollEnded();
    }

    private static final int STEP_MS = 1000 / 60;
    private final int mHandleId, mContentId, mBottomOffset, mTopOffset;
    private final boolean mVertical, mAllowSingleTap, mAnimateOnClick;
    /* (In pixels, and pixels a second.) */
    private final int mTapDistance, mTapVelocity, mMinorVelocity, mMajorVelocity, mMaximumAcceleration, mVelocityUnits;
    private View mHandle, mContent;
    private boolean mTracking, mAnimating, mExpanded, mLocked;
    private VelocityTracker mVelocityTracker;
    private float mPosition, mVelocity, mAcceleration;
    private long mSteppedAt;
    private int mTouchDelta;
    private OnDrawerOpenListener mOpenListener;
    private OnDrawerCloseListener mCloseListener;
    private OnDrawerScrollListener mScrollListener;
    private final Runnable mStep = this::step;

    public SlidingDrawer(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public SlidingDrawer(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public SlidingDrawer(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        final TypedArray a = c.obtainStyledAttributes(attrs, android.R.styleable.SlidingDrawer, defStyleAttr, defStyleRes);
        mVertical = a.getInt(android.R.styleable.SlidingDrawer_orientation, ORIENTATION_VERTICAL) == ORIENTATION_VERTICAL;
        mBottomOffset = (int) a.getDimension(android.R.styleable.SlidingDrawer_bottomOffset, 0);
        mTopOffset = (int) a.getDimension(android.R.styleable.SlidingDrawer_topOffset, 0);
        mAllowSingleTap = a.getBoolean(android.R.styleable.SlidingDrawer_allowSingleTap, true);
        mAnimateOnClick = a.getBoolean(android.R.styleable.SlidingDrawer_animateOnClick, true);
        mHandleId = a.getResourceId(android.R.styleable.SlidingDrawer_handle, 0);
        mContentId = a.getResourceId(android.R.styleable.SlidingDrawer_content, 0);
        a.recycle();
        if (mHandleId == 0) throw new IllegalArgumentException("The handle attribute is required and must refer to a valid child.");
        if (mContentId == 0) throw new IllegalArgumentException("The content attribute is required and must refer to a valid child.");
        if (mHandleId == mContentId) throw new IllegalArgumentException("The content and handle attributes must refer to different children.");
        final float density = getResources().getDisplayMetrics().density;
        mTapDistance = (int) (6 * density + 0.5f);
        mTapVelocity = (int) (100 * density + 0.5f);
        mMinorVelocity = (int) (150 * density + 0.5f);
        mMajorVelocity = (int) (200 * density + 0.5f);
        mMaximumAcceleration = (int) (2000 * density + 0.5f);
        mVelocityUnits = (int) (1000 * density + 0.5f);
        setAlwaysDrawnWithCacheEnabled(false);
    }
    @Override protected void onFinishInflate() {
        mHandle = findViewById(mHandleId);
        if (mHandle == null) throw new IllegalArgumentException("The handle attribute is must refer to an existing child.");
        /* (A click of a key's: the drawer's own touches never come to the handle.) */
        mHandle.setOnClickListener(v -> {
            if (mLocked) return;
            if (mAnimateOnClick) animateToggle();
            else toggle();
        });
        mContent = findViewById(mContentId);
        if (mContent == null) throw new IllegalArgumentException("The content attribute is must refer to an existing child.");
        mContent.setVisibility(GONE);
    }

    // ---- where things are, along the way the handle goes
    private int length() { return mVertical ? getHeight() : getWidth(); }
    private int handleSize() { return mVertical ? mHandle.getHeight() : mHandle.getWidth(); }
    private int handleAt() { return mVertical ? mHandle.getTop() : mHandle.getLeft(); }
    private int closedAt() { return mBottomOffset + length() - handleSize(); }

    @Override protected void onMeasure(int ws, int hs) {
        final int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        if (MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED || MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED)
            throw new RuntimeException("SlidingDrawer cannot have UNSPECIFIED dimensions");
        measureChild(mHandle, ws, hs);
        measureContent(w, h, mHandle.getMeasuredWidth(), mHandle.getMeasuredHeight());
        setMeasuredDimension(w, h);
    }
    private void measureContent(int w, int h, int handleW, int handleH) {
        if (mVertical) h -= handleH + mTopOffset;
        else w -= handleW + mTopOffset;
        mContent.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
    }
    private void layoutContent(int handleW, int handleH) {
        final int x = mVertical ? 0 : mTopOffset + handleW, y = mVertical ? mTopOffset + handleH : 0;
        mContent.layout(x, y, x + mContent.getMeasuredWidth(), y + mContent.getMeasuredHeight());
    }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (mTracking) return;
        final int w = r - l, h = b - t, handleW = mHandle.getMeasuredWidth(), handleH = mHandle.getMeasuredHeight();
        final int at = mExpanded ? mTopOffset : (mVertical ? h - handleH : w - handleW) + mBottomOffset;
        final int x = mVertical ? (w - handleW) / 2 : at, y = mVertical ? at : (h - handleH) / 2;
        layoutContent(handleW, handleH);
        mHandle.layout(x, y, x + handleW, y + handleH);
    }

    @Override protected void dispatchDraw(Canvas c) {
        final long time = getDrawingTime();
        drawChild(c, mHandle, time);
        if (mTracking || mAnimating) {
            final Bitmap cache = mContent.getDrawingCache();
            if (cache != null) {
                c.drawBitmap(cache, mVertical ? 0 : mHandle.getRight(), mVertical ? mHandle.getBottom() : 0, null);
            } else {
                c.save();
                c.translate(mVertical ? 0 : mHandle.getLeft() - mTopOffset, mVertical ? mHandle.getTop() - mTopOffset : 0);
                drawChild(c, mContent, time);
                c.restore();
            }
        } else if (mExpanded) {
            drawChild(c, mContent, time);
        }
    }

    // ---- the finger
    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (mLocked) return false;
        final Rect handle = new Rect();
        mHandle.getHitRect(handle);
        if (!mTracking && !handle.contains((int) e.getX(), (int) e.getY())) return false;
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            mTracking = true;
            mHandle.setPressed(true);
            prepareContent();
            if (mScrollListener != null) mScrollListener.onScrollStarted();
            final int at = handleAt();
            mTouchDelta = (int) (mVertical ? e.getY() : e.getX()) - at;
            prepareTracking(at);
            mVelocityTracker.addMovement(e);
        }
        return true;
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (mLocked) return true;
        if (mTracking) {
            mVelocityTracker.addMovement(e);
            switch (e.getAction()) {
            case MotionEvent.ACTION_MOVE:
                moveHandle((int) (mVertical ? e.getY() : e.getX()) - mTouchDelta);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                letGo();
                break;
            }
        }
        return mTracking || mAnimating || super.onTouchEvent(e);
    }
    private void letGo() {
        mVelocityTracker.computeCurrentVelocity(mVelocityUnits);
        final float along = mVertical ? mVelocityTracker.getYVelocity() : mVelocityTracker.getXVelocity();
        final float across = Math.min(Math.abs(mVertical ? mVelocityTracker.getXVelocity() : mVelocityTracker.getYVelocity()), mMinorVelocity);
        float velocity = (float) Math.hypot(along, across);
        if (along < 0) velocity = -velocity;
        final int at = handleAt();
        /* (A tap: the handle where it was, open or closed.) */
        final boolean tap = Math.abs(velocity) < mTapVelocity && (mExpanded ? at < mTapDistance + mTopOffset : at > closedAt() - mTapDistance);
        if (tap && mAllowSingleTap) {
            playSoundEffect(SoundEffectConstants.CLICK);
            if (mExpanded) animateClose(at, true);
            else animateOpen(at, true);
        } else {
            fling(at, velocity, false, true);
        }
    }

    // ---- the way it goes by itself
    private void animateClose(int position, boolean tell) {
        prepareTracking(position);
        fling(position, mMaximumAcceleration, true, tell);
    }
    private void animateOpen(int position, boolean tell) {
        prepareTracking(position);
        fling(position, -mMaximumAcceleration, true, tell);
    }
    /* `always`: to the other end, wherever it is. */
    private void fling(int position, float velocity, boolean always, boolean tell) {
        final boolean closes = mExpanded
            ? always || velocity > mMajorVelocity || (position > mTopOffset + handleSize() && velocity > -mMajorVelocity)
            : !always && (velocity > mMajorVelocity || (position > length() / 2 && velocity > -mMajorVelocity));
        mPosition = position;
        mVelocity = closes ? Math.max(velocity, 0) : Math.min(velocity, 0);
        mAcceleration = closes ? mMaximumAcceleration : -mMaximumAcceleration;
        mSteppedAt = SystemClock.uptimeMillis();
        mAnimating = true;
        removeCallbacks(mStep);
        postDelayed(mStep, STEP_MS);
        stopTracking(tell);
    }
    private void step() {
        if (!mAnimating) return;
        final long now = SystemClock.uptimeMillis();
        final float t = (now - mSteppedAt) / 1000f;
        mPosition += mVelocity * t + 0.5f * mAcceleration * t * t;
        mVelocity += mAcceleration * t;
        mSteppedAt = now;
        if (mPosition >= mBottomOffset + length() - 1) {
            mAnimating = false;
            closeDrawer();
        } else if (mPosition < mTopOffset) {
            mAnimating = false;
            openDrawer();
        } else {
            moveHandle((int) mPosition);
            postDelayed(mStep, STEP_MS);
        }
    }
    private void prepareTracking(int position) {
        mTracking = true;
        mVelocityTracker = VelocityTracker.obtain();
        removeCallbacks(mStep);
        mAnimating = !mExpanded;
        if (mExpanded) {
            moveHandle(position);
            return;
        }
        mAcceleration = mMaximumAcceleration;
        mVelocity = mMajorVelocity;
        mPosition = closedAt();
        moveHandle((int) mPosition);
        mSteppedAt = SystemClock.uptimeMillis();
    }
    private void stopTracking(boolean tell) {
        mHandle.setPressed(false);
        mTracking = false;
        if (tell && mScrollListener != null) mScrollListener.onScrollEnded();
        if (mVelocityTracker != null) mVelocityTracker.recycle();
        mVelocityTracker = null;
    }
    private void moveHandle(int position) {
        final int by = Math.max(mTopOffset, Math.min(position, closedAt())) - handleAt();
        if (mVertical) mHandle.offsetTopAndBottom(by);
        else mHandle.offsetLeftAndRight(by);
        invalidate();
    }
    /* The content as it is to be seen while it moves: laid out where something in it changed, and hidden from now on. */
    private void prepareContent() {
        if (mAnimating) return;
        if (mContent.isLayoutRequested()) {
            measureContent(getWidth(), getHeight(), mHandle.getWidth(), mHandle.getHeight());
            layoutContent(mHandle.getWidth(), mHandle.getHeight());
        }
        mContent.getViewTreeObserver().dispatchOnPreDraw();
        if (!mContent.isHardwareAccelerated()) mContent.buildDrawingCache();
        mContent.setVisibility(GONE);
    }
    private void closeDrawer() {
        moveHandle(closedAt());
        mContent.setVisibility(GONE);
        mContent.destroyDrawingCache();
        if (!mExpanded) return;
        mExpanded = false;
        if (mCloseListener != null) mCloseListener.onDrawerClosed();
    }
    private void openDrawer() {
        moveHandle(mTopOffset);
        mContent.setVisibility(VISIBLE);
        if (mExpanded) return;
        mExpanded = true;
        if (mOpenListener != null) mOpenListener.onDrawerOpened();
    }

    public void toggle() {
        if (mExpanded) closeDrawer();
        else openDrawer();
        invalidate();
        requestLayout();
    }
    public void animateToggle() {
        if (mExpanded) animateClose();
        else animateOpen();
    }
    public void open() {
        openDrawer();
        invalidate();
        requestLayout();
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
    }
    public void close() {
        closeDrawer();
        invalidate();
        requestLayout();
    }
    public void animateClose() {
        final OnDrawerScrollListener l = mScrollListener;
        prepareContent();
        if (l != null) l.onScrollStarted();
        animateClose(handleAt(), false);
        if (l != null) l.onScrollEnded();
    }
    public void animateOpen() {
        final OnDrawerScrollListener l = mScrollListener;
        prepareContent();
        if (l != null) l.onScrollStarted();
        animateOpen(handleAt(), false);
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        if (l != null) l.onScrollEnded();
    }
    public void setOnDrawerOpenListener(OnDrawerOpenListener l) { mOpenListener = l; }
    public void setOnDrawerCloseListener(OnDrawerCloseListener l) { mCloseListener = l; }
    public void setOnDrawerScrollListener(OnDrawerScrollListener l) { mScrollListener = l; }
    public View getHandle() { return mHandle; }
    public View getContent() { return mContent; }
    public void unlock() { mLocked = false; }
    public void lock() { mLocked = true; }
    public boolean isOpened() { return mExpanded; }
    public boolean isMoving() { return mTracking || mAnimating; }
    @Override public CharSequence getAccessibilityClassName() { return SlidingDrawer.class.getName(); }
}

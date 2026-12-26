package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;

/** Megler: an AdapterViewAnimator that goes on to the next item by itself, every flipInterval, while it is seen, as Android's. */
public class AdapterViewFlipper extends AdapterViewAnimator {
    private int mFlipInterval;
    private boolean mAutoStart, mStarted, mRunning, mSeen, mByHost;
    private final Runnable mFlip = () -> { if (mRunning) showNext(); };
    public AdapterViewFlipper(Context c) { this(c, null); }
    public AdapterViewFlipper(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public AdapterViewFlipper(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public AdapterViewFlipper(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        final TypedArray a = c.obtainStyledAttributes(attrs, android.R.styleable.AdapterViewFlipper, defStyleAttr, defStyleRes);
        mFlipInterval = a.getInt(android.R.styleable.AdapterViewFlipper_flipInterval, 10000);
        mAutoStart = a.getBoolean(android.R.styleable.AdapterViewFlipper_autoStart, false);
        a.recycle();
        /* (Round and round, whatever loopViews says.) */
        mLoopViews = true;
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mAutoStart) startFlipping();
    }
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mSeen = false;
        update();
    }
    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        mSeen = visibility == VISIBLE;
        update();
    }
    @Override public void setAdapter(Adapter adapter) {
        super.setAdapter(adapter);
        update();
    }
    public int getFlipInterval() { return mFlipInterval; }
    public void setFlipInterval(int ms) { mFlipInterval = ms; }
    public void startFlipping() {
        mStarted = true;
        update();
    }
    public void stopFlipping() {
        mStarted = false;
        update();
    }
    private void update() {
        final boolean running = !mByHost && mSeen && mStarted && getAdapter() != null;
        if (running == mRunning) return;
        mRunning = running;
        again();
    }
    private void again() {
        removeCallbacks(mFlip);
        if (mRunning) postDelayed(mFlip, mFlipInterval);
    }
    @Override public void showNext() {
        super.showNext();
        again();
    }
    @Override public void showPrevious() {
        super.showPrevious();
        again();
    }
    public boolean isFlipping() { return mStarted; }
    public void setAutoStart(boolean start) { mAutoStart = start; }
    public boolean isAutoStart() { return mAutoStart; }
    @Override public void fyiWillBeAdvancedByHostKThx() {
        mByHost = true;
        update();
    }
    @Override public CharSequence getAccessibilityClassName() { return AdapterViewFlipper.class.getName(); }
}

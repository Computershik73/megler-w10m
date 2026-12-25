package android.animation;

import android.view.animation.AnimationUtils;

/*
 * As Android's: the listener is called once a frame from the animation's time (and once as it starts, without a start delay,
 * total and delta 0), never from a value -- it has none, so end() calls no listener -- and it never ends by itself. Called
 * from animateValue, a listener that ends the animator in onTimeUpdate (Kotatsu's AnimatedFaviconDrawable.stop:
 * TimeAnimator.end()) was called again from end, which ended it again, until the stack was full (Kaisoku, compatibility
 * report #177, 0.1.0.884).
 */
public class TimeAnimator extends ValueAnimator {
    public interface TimeListener { void onTimeUpdate(TimeAnimator a, long total, long delta); }
    private TimeListener mListener;
    private long mPrevious = -1;
    public TimeAnimator() {}
    public void setTimeListener(TimeListener l) { mListener = l; }
    @Override public void start() { mPrevious = -1; super.start(); }
    @Override void initAnimation() {}
    @Override void animateValue(float f) {}
    @Override boolean animateBasedOnTime(long now) {
        if (mListener != null) {
            long delta = mPrevious < 0 ? 0 : now - mPrevious;
            mPrevious = now;
            mListener.onTimeUpdate(this, now - mStartTime, delta);
        }
        return false;
    }
    /* Its time is the clock's: a long frame is told as one. */
    @Override public void commitAnimationFrame(long frame) {}
    @Override public void setCurrentPlayTime(long t) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        mStartTime = Math.max(mStartTime, now - t);
        animateBasedOnTime(now);
    }
}

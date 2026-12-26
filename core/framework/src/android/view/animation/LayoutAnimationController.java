package android.view.animation;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import java.util.Random;

/**
 * One animation for all of a group's children, each a while after the one before it, as Android's: the group gives every child a copy of it with a start
 * of its own (ViewGroup.dispatchDraw) by how many there are, which one it is, the order and the interpolator. (The children had none of it: a list whose
 * rows come in one by one was there at once.)
 */
public class LayoutAnimationController {
    public static final int ORDER_NORMAL = 0, ORDER_REVERSE = 1, ORDER_RANDOM = 2;
    /** What a child knows of its place among the others, in its layout parameters. */
    public static class AnimationParameters { public int count, index; }
    protected Animation mAnimation;
    protected Interpolator mInterpolator;
    protected Random mRandomizer;
    private float mDelay;
    private int mOrder;
    private long mDuration, mMaxDelay;

    public LayoutAnimationController(Context c, AttributeSet attrs) {
        final TypedArray a = c.obtainStyledAttributes(attrs, new int[] { android.R.attr.interpolator, android.R.attr.delay, android.R.attr.animation, android.R.attr.animationOrder });
        mDelay = part(a.peekValue(1), 0);
        mOrder = a.getInt(3, ORDER_NORMAL);
        int id = a.getResourceId(2, 0);
        if (id > 0) setAnimation(c, id);
        id = a.getResourceId(0, 0);
        if (id > 0) setInterpolator(c, id);
        a.recycle();
    }
    public LayoutAnimationController(Animation a) { this(a, 0.5f); }
    public LayoutAnimationController(Animation a, float delay) { mDelay = delay; setAnimation(a); }
    /* A number of a layout animation's XML: a part of the animation's time, or the time itself. */
    static float part(TypedValue v, float none) {
        if (v == null) return none;
        if (v.type == TypedValue.TYPE_FRACTION) return TypedValue.complexToFloat(v.data);
        if (v.type == TypedValue.TYPE_FLOAT) return v.getFloat();
        return v.type >= TypedValue.TYPE_FIRST_INT && v.type <= TypedValue.TYPE_LAST_INT ? v.data : none;
    }

    public int getOrder() { return mOrder; }
    public void setOrder(int o) { mOrder = o; }
    public void setAnimation(Context c, int id) { setAnimation(AnimationUtils.loadAnimation(c, id)); }
    public void setAnimation(Animation a) { mAnimation = a; mAnimation.setFillBefore(true); }
    public Animation getAnimation() { return mAnimation; }
    public void setInterpolator(Context c, int id) { setInterpolator(AnimationUtils.loadInterpolator(c, id)); }
    public void setInterpolator(Interpolator i) { mInterpolator = i; }
    public Interpolator getInterpolator() { return mInterpolator; }
    public float getDelay() { return mDelay; }
    public void setDelay(float d) { mDelay = d; }
    public boolean willOverlap() { return mDelay < 1; }

    /** The children have their animations now: they begin. */
    public void start() {
        mDuration = mAnimation.getDuration();
        mMaxDelay = Long.MIN_VALUE;
        mAnimation.setStartTime(Animation.START_ON_FIRST_FRAME);
    }
    /** A child's own copy, to begin when it is its turn. */
    public final Animation getAnimationForView(View v) {
        final long delay = getDelayForView(v) + mAnimation.getStartOffset();
        mMaxDelay = Math.max(mMaxDelay, delay);
        try {
            final Animation a = mAnimation.clone();
            a.setStartOffset(delay);
            return a;
        } catch (CloneNotSupportedException e) {
            return null;
        }
    }
    public boolean isDone() { return AnimationUtils.currentAnimationTimeMillis() > mAnimation.getStartTime() + mMaxDelay + mDuration; }
    protected long getDelayForView(View v) {
        final AnimationParameters p = v.getLayoutParams().layoutAnimationParameters;
        if (p == null) return 0;
        final float delay = mDelay * mAnimation.getDuration();
        return spread((long) (getTransformedIndex(p) * delay), delay * p.count);
    }
    /* A turn's time among all the turns', by the interpolator. */
    final long spread(long turn, float all) {
        if (mInterpolator == null) mInterpolator = new LinearInterpolator();
        return (long) (mInterpolator.getInterpolation(turn / all) * all);
    }
    protected int getTransformedIndex(AnimationParameters p) { return place(p.index, p.count); }
    final int place(int index, int count) {
        if (mOrder == ORDER_REVERSE) return count - 1 - index;
        if (mOrder != ORDER_RANDOM) return index;
        if (mRandomizer == null) mRandomizer = new Random();
        return (int) (count * mRandomizer.nextFloat());
    }
}

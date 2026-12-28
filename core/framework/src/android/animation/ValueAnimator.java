package android.animation;

import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.AnimationUtils;
import android.view.animation.LinearInterpolator;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;

/*
 * Values worked out over a time, frame by frame: by the thread's own frames (AnimationHandler), or by those of the
 * AnimatorSet it is a child of (startDriven, drive), whose clock starts at 0 as the set starts it.
 *
 * As Android's: started, it sets its first value and tells its start listeners at once (after a start delay, at the frame
 * the delay is over); its time counts from its first FRAME, so one started before a long piece of work, an activity's
 * onCreate, is shown from its beginning after it (it counted from start(), and was over before anything was seen).
 * start() of one that runs begins it again without telling the start listeners again. Fractions: the overall one is counted
 * in iterations, and a whole number of them is the end of the iteration before, not the beginning of the next. Update
 * listeners hear of a value only of an animator that has been started or moved (setCurrentFraction), not of the values an
 * AnimatorSet puts back before it starts.
 */
public class ValueAnimator extends Animator implements AnimationHandler.AnimationFrameCallback {
    public static final int RESTART = 1, REVERSE = 2, INFINITE = -1;
    public interface AnimatorUpdateListener { void onAnimationUpdate(ValueAnimator a); }
    /** Hidden API (Compose and Material read it to follow the animator duration scale setting). */
    public interface DurationScaleChangeListener { void onChanged(float scale); }
    private static float sDurationScale = 1;
    private static final ArrayList<WeakReference<DurationScaleChangeListener>> sScaleListeners = new ArrayList<>();
    private static final TimeInterpolator sDefault = new AccelerateDecelerateInterpolator(), sLinear = new LinearInterpolator();

    PropertyValuesHolder[] mValues;
    HashMap<String, PropertyValuesHolder> mValuesMap;
    /* Whether the values' starts have been read and their evaluators found; new values, a new target or property undo it. */
    boolean mInitialized;
    private long mDuration = 300, mStartDelay;
    private int mRepeatCount, mRepeatMode = RESTART;
    private TimeInterpolator mInterpolator = sDefault;
    private ArrayList<AnimatorUpdateListener> mUpdateListeners;
    private float mScale = -1;          /* a duration scale of its own (overrideDurationScale) */

    /* The time by clock() at which it began, its start delay counted, -1 before its first frame; its last frame's, -1 likewise. */
    long mStartTime = -1;
    private long mLastFrame = -1, mPauseTime = -1;
    /* Where it was moved to before it had a frame, in iterations: it begins there. -1: not moved. */
    private float mSeek = -1;
    private float mOverall, mFraction;
    /* mStarted from start() to the end, mRunning from the end of the start delay; mEnded once it is told to end. */
    private boolean mStarted, mRunning, mEnded, mReversing, mResumed, mCommitted;
    private boolean mSelfPulse = true, mStartDriven;
    private boolean mCancelling;
    private int mRun;                   /* the number of its starts: a listener may have started it anew meanwhile */

    public ValueAnimator() {}
    public static void setDurationScale(float s) {
        if (s == sDurationScale) return;
        sDurationScale = s;
        ArrayList<DurationScaleChangeListener> tell = new ArrayList<>();
        synchronized (sScaleListeners) {
            for (WeakReference<DurationScaleChangeListener> r : sScaleListeners) { DurationScaleChangeListener l = r.get(); if (l != null) tell.add(l); }
        }
        for (DurationScaleChangeListener l : tell) l.onChanged(s);
    }
    public static float getDurationScale() { return sDurationScale; }
    public static boolean areAnimatorsEnabled() { return sDurationScale != 0; }
    public static boolean registerDurationScaleChangeListener(DurationScaleChangeListener l) {
        synchronized (sScaleListeners) {
            unregisterDurationScaleChangeListener(null);
            for (WeakReference<DurationScaleChangeListener> r : sScaleListeners) if (r.get() == l) return false;     /* it hears already */
            return sScaleListeners.add(new WeakReference<>(l));
        }
    }
    public static boolean unregisterDurationScaleChangeListener(DurationScaleChangeListener l) {
        synchronized (sScaleListeners) {
            boolean found = false;
            for (int i = sScaleListeners.size() - 1; i >= 0; i--) if (sScaleListeners.get(i).get() == l) { sScaleListeners.remove(i); found = true; }
            return found;
        }
    }
    public void overrideDurationScale(float s) { mScale = s; }
    float scale() { return mScale >= 0 ? mScale : sDurationScale; }
    private long scaled() { return (long) (mDuration * scale()); }
    /** What is asked for between two frames: 10 ms till somebody asks for another. The screen's frames come as they do. */
    public static long getFrameDelay() { return android.view.Choreographer.getFrameDelay(); }
    public static void setFrameDelay(long d) { android.view.Choreographer.setFrameDelay(d); }
    public static int getCurrentAnimationsCount() { return AnimationHandler.get().count(); }

    public static ValueAnimator ofInt(int... v) { ValueAnimator a = new ValueAnimator(); a.setIntValues(v); return a; }
    public static ValueAnimator ofArgb(int... v) { ValueAnimator a = new ValueAnimator(); a.setIntValues(v); a.setEvaluator(ArgbEvaluator.getInstance()); return a; }
    public static ValueAnimator ofFloat(float... v) { ValueAnimator a = new ValueAnimator(); a.setFloatValues(v); return a; }
    public static ValueAnimator ofPropertyValuesHolder(PropertyValuesHolder... v) { ValueAnimator a = new ValueAnimator(); a.setValues(v); return a; }
    public static ValueAnimator ofObject(TypeEvaluator e, Object... v) { ValueAnimator a = new ValueAnimator(); a.setObjectValues(v); a.setEvaluator(e); return a; }

    /*
     * New values are worked out afresh at the next start, as Android's setters have it (mInitialized cleared): an animator
     * started once and given new holders went on as initialised, and its start listeners read a value the new holders had
     * never worked out, null. (YouTube's watch panel, package 606, ended with a NullPointerException in a listener of its
     * animator's start, when a video was opened on one phone and when the panel was minimised on another; that this was
     * the null is likely, not proven.)
     */
    public void setIntValues(int... v) {
        if (v == null || v.length == 0) return;
        if (mValues == null || mValues.length == 0) setValues(PropertyValuesHolder.ofInt("", v)); else mValues[0].setIntValues(v);
        mInitialized = false;
    }
    public void setFloatValues(float... v) {
        if (v == null || v.length == 0) return;
        if (mValues == null || mValues.length == 0) setValues(PropertyValuesHolder.ofFloat("", v)); else mValues[0].setFloatValues(v);
        mInitialized = false;
    }
    public void setObjectValues(Object... v) {
        if (v == null || v.length == 0) return;
        if (mValues == null || mValues.length == 0) setValues(PropertyValuesHolder.ofObject("", null, v)); else mValues[0].setObjectValues(v);
        mInitialized = false;
    }
    public void setValues(PropertyValuesHolder... v) {
        mValues = v;
        mValuesMap = new HashMap<>();
        for (PropertyValuesHolder h : v) mValuesMap.put(h.getPropertyName(), h);
        mInitialized = false;
    }
    public PropertyValuesHolder[] getValues() { return mValues; }
    public void setEvaluator(TypeEvaluator e) { if (e != null && mValues != null && mValues.length > 0) mValues[0].setEvaluator(e); }
    @Override public ValueAnimator setDuration(long d) { if (d < 0) throw new IllegalArgumentException("Animators cannot have negative duration: " + d); mDuration = d; return this; }
    @Override public long getDuration() { return mDuration; }
    @Override public long getTotalDuration() { return mRepeatCount == INFINITE ? DURATION_INFINITE : mStartDelay + mDuration * (mRepeatCount + 1); }
    @Override public long getStartDelay() { return mStartDelay; }
    @Override public void setStartDelay(long d) { mStartDelay = Math.max(0, d); }
    @Override public void setInterpolator(TimeInterpolator i) { mInterpolator = i != null ? i : sLinear; }
    @Override public TimeInterpolator getInterpolator() { return mInterpolator; }
    public void setRepeatCount(int n) { mRepeatCount = n; }
    public int getRepeatCount() { return mRepeatCount; }
    public void setRepeatMode(int m) { mRepeatMode = m; }
    public int getRepeatMode() { return mRepeatMode; }
    public void addUpdateListener(AnimatorUpdateListener l) { if (mUpdateListeners == null) mUpdateListeners = new ArrayList<>(); mUpdateListeners.add(l); }
    public void removeUpdateListener(AnimatorUpdateListener l) { if (mUpdateListeners != null) { mUpdateListeners.remove(l); if (mUpdateListeners.isEmpty()) mUpdateListeners = null; } }
    public void removeAllUpdateListeners() { mUpdateListeners = null; }
    public Object getAnimatedValue() { return mValues != null && mValues.length > 0 ? mValues[0].getAnimatedValue() : null; }
    public Object getAnimatedValue(String name) { PropertyValuesHolder h = mValuesMap == null ? null : mValuesMap.get(name); return h == null ? null : h.getAnimatedValue(); }
    public float getAnimatedFraction() { return mFraction; }
    @Override public boolean isRunning() { return mRunning; }
    @Override public boolean isStarted() { return mStarted; }
    @Override public boolean canReverse() { return true; }

    /* The clock its start time is by: the frames' own, or that of the set that drives it, as of the set's last frame. */
    private long clock() { return mSelfPulse || mLastFrame < 0 ? AnimationUtils.currentAnimationTimeMillis() : mLastFrame; }
    public long getCurrentPlayTime() {
        if (!mInitialized || !mStarted && mSeek < 0) return 0;
        if (mSeek >= 0) return (long) (mDuration * mSeek);
        if (mStartTime < 0) return 0;
        float s = scale();
        return (long) ((clock() - mStartTime) / (s == 0 ? 1 : s));
    }
    public void setCurrentPlayTime(long t) { setCurrentFraction(mDuration > 0 ? (float) t / mDuration : 1); }
    /** Moved there: in iterations, so 1.5 is the middle of the second. */
    public void setCurrentFraction(float fraction) {
        initAnimation();
        fraction = clamp(fraction);
        mCommitted = true;              /* its time is as asked for from here on */
        if (mLastFrame >= 0) mStartTime = clock() - (long) (scaled() * fraction);
        else mSeek = fraction;
        mOverall = fraction;
        animateValue(inIteration(fraction, mReversing));
    }
    private float clamp(float f) { return f < 0 ? 0 : mRepeatCount != INFINITE ? Math.min(f, mRepeatCount + 1) : f; }
    /* The fraction of the iteration an overall fraction is in, turned round where that one plays backwards. */
    private float inIteration(float overall, boolean reversing) {
        overall = clamp(overall);
        double whole = Math.floor(overall);
        if (overall == whole && overall > 0) whole--;
        float f = overall - (int) whole;
        return playsBackward((int) whole, reversing) ? 1 - f : f;
    }
    private boolean playsBackward(int iteration, boolean reversing) {
        boolean turned = iteration > 0 && mRepeatMode == REVERSE && (iteration < mRepeatCount + 1 || mRepeatCount == INFINITE) && iteration % 2 != 0;
        return reversing != turned;
    }

    void initAnimation() {
        if (mInitialized) return;
        if (mValues != null) for (PropertyValuesHolder h : mValues) {
            h.init();
            // (An object's holder has a value for the start listeners too: see setIntValues.)
            if (h.getAnimatedValue() == null && h.hasValues()) h.calculateValue(0);
        }
        mInitialized = true;
    }
    @Override boolean isInitialized() { return mInitialized; }

    @Override public void start() { start(false); }
    private void start(boolean backwards) {
        needLooper();
        mReversing = backwards;
        mSelfPulse = !mStartDriven;
        // Moved to a place and played backwards from there: the same place, counted from the other end.
        if (backwards && mSeek > 0) mSeek = mRepeatCount == INFINITE ? 1 - (float) (mSeek - Math.floor(mSeek)) : 1 + mRepeatCount - mSeek;
        mRun++;
        mStarted = true;
        mPaused = mRunning = mEnded = false;
        mStartTime = mLastFrame = mPauseTime = -1;
        if (mSelfPulse) AnimationHandler.get().add(this);
        if (mStartDelay == 0 || mSeek >= 0 || backwards) {
            int run = mRun;
            begin();
            if (run != mRun || mEnded) return;      /* a start listener ended it, or began it anew */
            if (mSeek == -1) setCurrentPlayTime(0); else setCurrentFraction(mSeek);
        }
    }
    @Override void startDriven(boolean backwards) {
        mStartDriven = true;
        try { super.startDriven(backwards); } finally { mStartDriven = false; }
    }
    @Override void halt() {
        if (mSelfPulse) AnimationHandler.get().remove(this);
        mStarted = mRunning = mPaused = false;
        mStartTime = mLastFrame = mPauseTime = -1;
        mSeek = -1;
    }
    private void begin() {
        mEnded = false;
        initAnimation();
        mRunning = true;
        mOverall = Math.max(0, mSeek);
        tellStart(mReversing);
    }
    @Override public void cancel() {
        needLooper();
        if (mEnded || mCancelling) return;                      /* a listener may cancel it again */
        mCancelling = true;
        try {
            if ((mStarted || mRunning || mStartListenersCalled) && mListeners != null) {
                if (!mRunning) tellStart(mReversing);
                tellCancel();
            }
            finish();
        } finally { mCancelling = false; }
    }
    @Override public void end() {
        needLooper();
        if (!mRunning) {
            begin();
            if (mEnded) return;                                 /* by a start listener */
            mStarted = true;
        } else if (!mInitialized) initAnimation();
        animateValue(playsBackward(mRepeatCount, mReversing) ? 0 : 1);
        finish();
    }
    private void finish() {
        if (mEnded) return;
        mEnded = true;
        if (mSelfPulse) AnimationHandler.get().remove(this);
        mPaused = false;
        int run = mRun;
        if (mStarted && !mRunning && mListeners != null) tellStart(mReversing);
        mStartTime = mLastFrame = -1;
        if (mStarted) mSeek = -1;                               /* where it was to begin: it has */
        mStarted = mRunning = false;
        tellEnd(mReversing);
        if (run == mRun) mReversing = false;
    }
    @Override public void pause() {
        boolean was = mPaused;
        super.pause();
        if (mPaused && !was) { mPauseTime = -1; mResumed = false; }
    }
    @Override public void resume() {
        if (android.os.Looper.myLooper() == null) throw new android.util.AndroidRuntimeException("Animators may only be resumed from the same thread that the animator was started on");
        if (mPaused && !mResumed) {
            mResumed = true;
            if (mPauseTime >= 0 && mSelfPulse) AnimationHandler.get().add(this);
        }
        super.resume();
    }
    /** From where it is back to its beginning, or, not started, from its end. */
    @Override public void reverse() {
        if (mLastFrame >= 0) {
            long now = clock();
            mStartTime = now - (scaled() - (now - mStartTime));
            mCommitted = true;
            mReversing = !mReversing;
        } else if (mStarted) { mReversing = !mReversing; end(); }
        else start(true);
    }

    @Override boolean drive(long time) { return !mSelfPulse && doAnimationFrame(time); }
    @Override public boolean doAnimationFrame(long frame) {
        if (mStartTime < 0) mStartTime = mReversing ? frame : frame + (long) (mStartDelay * scale());
        if (mPaused) {
            mPauseTime = frame;
            if (mSelfPulse) AnimationHandler.get().remove(this);
            return false;
        }
        if (mResumed) {
            mResumed = false;
            if (mPauseTime >= 0) mStartTime += frame - mPauseTime;
            mPauseTime = -1;
        }
        int run = mRun;
        if (!mRunning) {
            if (mStartTime > frame && mSeek == -1) return false;        /* its start delay */
            begin();
            if (run != mRun || mEnded) return mEnded;
        }
        if (mLastFrame < 0) {
            mCommitted = !mSelfPulse;
            if (mSeek >= 0) { mStartTime = frame - (long) (scaled() * mSeek); mSeek = -1; }
            if (!mCommitted) AnimationHandler.get().commit(this);
        }
        mLastFrame = frame;
        boolean over = animateBasedOnTime(Math.max(frame, mStartTime));
        if (over && run == mRun) finish();
        return over;
    }
    @Override public void commitAnimationFrame(long frame) {
        if (mCommitted) return;
        mCommitted = true;
        if (mLastFrame >= 0 && frame > mLastFrame) mStartTime += frame - mLastFrame;
    }
    /* A frame's values by its time; true where they are the last. */
    boolean animateBasedOnTime(long now) {
        if (!mRunning) return false;
        long d = scaled();
        float f = d > 0 ? (float) (now - mStartTime) / d : 1;
        boolean over = d == 0 || mRepeatCount != INFINITE && f >= mRepeatCount + 1;
        if (!over && (int) f > (int) mOverall) tellRepeat();
        mOverall = clamp(f);
        animateValue(inIteration(mOverall, mReversing));
        return over;
    }
    void animateValue(float fraction) {
        if (mValues == null) return;
        fraction = mInterpolator.getInterpolation(fraction);
        mFraction = fraction;
        for (PropertyValuesHolder h : mValues) h.calculateValue(fraction);
        ArrayList<AnimatorUpdateListener> l = mUpdateListeners;
        if (l == null || mSeek < 0 && !mStartListenersCalled) return;
        if (l.size() == 1) l.get(0).onAnimationUpdate(this);
        else for (Object o : l.toArray()) ((AnimatorUpdateListener) o).onAnimationUpdate(this);
    }

    @Override void skipTo(boolean end) {
        initAnimation();
        animateValue(end && !(mRepeatMode == REVERSE && mRepeatCount % 2 == 1) ? 1 : 0);
    }
    @Override void seekEnds(long now, long before) {
        boolean back = now < before;
        long total = getTotalDuration();
        if (now <= 0 && before > 0 || total >= 0 && now >= total && before < total) {
            tellStart(back);
            skipTo(!back);
            tellEnd(back);
        }
    }
    @Override void seekValues(long now, long before) {
        initAnimation();
        long total = getTotalDuration();
        if (before < 0 || before == 0 && now > 0) tellStart(false);
        else if (total >= 0 && (before > total || before == total && now < total)) tellStart(true);
        if (mDuration == 0) {           /* of no length: over from its moment on, and coming back not begun from it on */
            skipTo(now > mStartDelay || now == mStartDelay && before < now);
            return;
        }
        if (total >= 0) before = Math.min(before, total);
        now = Math.max(0, now - mStartDelay);
        before = Math.max(0, before - mStartDelay);
        if (mRepeatCount > 0 && Math.min(now / mDuration, mRepeatCount) != Math.min(before / mDuration, mRepeatCount)) tellRepeat();
        animateValue(inIteration(now / (float) mDuration, false));
    }

    @Override public ValueAnimator clone() {
        ValueAnimator a = (ValueAnimator) super.clone();
        if (mUpdateListeners != null) a.mUpdateListeners = new ArrayList<>(mUpdateListeners);
        a.mStartTime = a.mLastFrame = a.mPauseTime = -1;
        a.mSeek = -1;
        a.mOverall = a.mFraction = 0;
        a.mStarted = a.mRunning = a.mEnded = a.mReversing = a.mResumed = a.mCommitted = a.mPaused = a.mInitialized = a.mStartDriven = false;
        a.mSelfPulse = true;
        if (mValues != null) {
            PropertyValuesHolder[] v = new PropertyValuesHolder[mValues.length];
            for (int i = 0; i < v.length; i++) v[i] = mValues[i].clone();
            a.mValues = v;
            a.mValuesMap = new HashMap<>();
            for (PropertyValuesHolder h : v) a.mValuesMap.put(h.getPropertyName(), h);
        }
        return a;
    }
    @Override public String toString() {
        StringBuilder b = new StringBuilder("ValueAnimator@").append(Integer.toHexString(hashCode()));
        if (mValues != null) for (PropertyValuesHolder h : mValues) b.append("\n    ").append(h);
        return b.toString();
    }
}

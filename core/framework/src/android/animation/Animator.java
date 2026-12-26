package android.animation;

import java.util.ArrayList;

/*
 * What every animator has: its listeners and what they have been told, pausing, and -- package-private, as Android's own
 * are -- the ways an AnimatorSet has of running a child by the set's clock (startDriven, drive), of putting it at one of
 * its ends without telling anybody (skipTo) and of moving it about in time (seekEnds, seekValues). An animator of an app's
 * own class has none of these: a set starts it and hears of its end from its listener.
 */
public abstract class Animator implements Cloneable {
    public static final long DURATION_INFINITE = -1;
    public interface AnimatorListener {
        default void onAnimationStart(Animator a, boolean isReverse) { onAnimationStart(a); }
        default void onAnimationEnd(Animator a, boolean isReverse) { onAnimationEnd(a); }
        void onAnimationStart(Animator a); void onAnimationEnd(Animator a); void onAnimationCancel(Animator a); void onAnimationRepeat(Animator a);
    }
    public interface AnimatorPauseListener { void onAnimationPause(Animator a); void onAnimationResume(Animator a); }
    ArrayList<AnimatorListener> mListeners;
    ArrayList<AnimatorPauseListener> mPauseListeners;
    boolean mPaused;
    /* Whether the start listeners have heard of this run: they hear of it once, and the end listeners only after them. */
    boolean mStartListenersCalled;
    private int mChangingConfigurations;

    public void start() {}
    public void cancel() {}
    public void end() {}
    public void pause() {
        if (mPaused || !isStarted() && !mStartListenersCalled) return;
        mPaused = true;
        if (mPauseListeners != null) for (Object l : mPauseListeners.toArray()) ((AnimatorPauseListener) l).onAnimationPause(this);
    }
    public void resume() {
        if (!mPaused) return;
        mPaused = false;
        if (mPauseListeners != null) for (Object l : mPauseListeners.toArray()) ((AnimatorPauseListener) l).onAnimationResume(this);
    }
    public boolean isPaused() { return mPaused; }
    public abstract long getStartDelay();
    public abstract void setStartDelay(long d);
    public abstract Animator setDuration(long d);
    public abstract long getDuration();
    public abstract void setInterpolator(TimeInterpolator i);
    public TimeInterpolator getInterpolator() { return null; }
    public abstract boolean isRunning();
    public boolean isStarted() { return isRunning(); }
    public long getTotalDuration() { long d = getDuration(); return d == DURATION_INFINITE ? DURATION_INFINITE : getStartDelay() + d; }
    public void addListener(AnimatorListener l) { if (mListeners == null) mListeners = new ArrayList<>(); mListeners.add(l); }
    public void removeListener(AnimatorListener l) { if (mListeners != null) { mListeners.remove(l); if (mListeners.isEmpty()) mListeners = null; } }
    public ArrayList<AnimatorListener> getListeners() { return mListeners; }
    public void addPauseListener(AnimatorPauseListener l) { if (mPauseListeners == null) mPauseListeners = new ArrayList<>(); mPauseListeners.add(l); }
    public void removePauseListener(AnimatorPauseListener l) { if (mPauseListeners != null) { mPauseListeners.remove(l); if (mPauseListeners.isEmpty()) mPauseListeners = null; } }
    public void removeAllListeners() { mListeners = null; mPauseListeners = null; }
    public void setTarget(Object target) {}
    public void setupStartValues() {}
    public void setupEndValues() {}
    public boolean canReverse() { return false; }
    public void reverse() { throw new IllegalStateException("Reverse is not supported"); }
    @Override public Animator clone() {
        try {
            Animator a = (Animator) super.clone();
            if (mListeners != null) a.mListeners = new ArrayList<>(mListeners);
            if (mPauseListeners != null) a.mPauseListeners = new ArrayList<>(mPauseListeners);
            a.mStartListenersCalled = false;
            return a;
        } catch (CloneNotSupportedException e) { throw new AssertionError(); }
    }

    /* Each listener as the list stands now: one that takes itself or another away meanwhile leaves the rest to be told. */
    void tellStart(boolean reverse) {
        boolean told = mStartListenersCalled;
        mStartListenersCalled = true;
        if (!told && mListeners != null) for (Object l : mListeners.toArray()) ((AnimatorListener) l).onAnimationStart(this, reverse);
    }
    void tellEnd(boolean reverse) {
        boolean told = mStartListenersCalled;
        mStartListenersCalled = false;
        if (told && mListeners != null) for (Object l : mListeners.toArray()) ((AnimatorListener) l).onAnimationEnd(this, reverse);
    }
    void tellCancel() { if (mListeners != null) for (Object l : mListeners.toArray()) ((AnimatorListener) l).onAnimationCancel(this); }
    void tellRepeat() { if (mListeners != null) for (Object l : mListeners.toArray()) ((AnimatorListener) l).onAnimationRepeat(this); }
    static void needLooper() { if (android.os.Looper.myLooper() == null) throw new android.util.AndroidRuntimeException("Animators may only be run on Looper threads"); }

    /* Started by a set, which drives it: no frames of its own. */
    void startDriven(boolean reverse) { if (reverse) reverse(); else start(); }
    /* Stopped where it is without a word: the set that drives it goes on from another place. */
    void halt() { cancel(); }
    /* A frame of the set that drives it, `time` ms (by the duration scale) after the set started it; true once it is over. */
    boolean drive(long time) { return false; }
    /* Its values set (its property too) as they are at its beginning or its end, nobody told unless it runs. */
    void skipTo(boolean end) {}
    /* Whether the values it starts from have been read. */
    boolean isInitialized() { return true; }
    /*
     * A set's seek past or into this animator, from `before` to `now`, both counted from its beginning with its start delay:
     * seekEnds tells the listeners of a beginning or an end that was passed and leaves the values there, seekValues sets the
     * values in between.
     */
    void seekEnds(long now, long before) {}
    void seekValues(long now, long before) {}
    /* The times at which this animator, begun at `from`, begins and ends, its children's too. */
    void addEnds(ArrayList<Long> to, long from) {
        to.add(from);
        long total = getTotalDuration();
        if (total != DURATION_INFINITE) to.add(from + total);
    }

    public int getChangingConfigurations() { return mChangingConfigurations; }
    public void setChangingConfigurations(int c) { mChangingConfigurations = c; }
    public void appendChangingConfigurations(int c) { mChangingConfigurations |= c; }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static long getBackgroundPauseDelay() { return 1000L; }
    public static boolean isPostNotifyEndListenerEnabled() { return false; }
    public static void setAnimatorPausingEnabled(boolean p0) {}
    public static void setBackgroundPauseDelay(long p0) {}
    public static void setPostNotifyEndListenerEnabled(boolean p0) {}
    public void setAllowRunningAsynchronously(boolean p0) {}
    // ---- end of generated members
}

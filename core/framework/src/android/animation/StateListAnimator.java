package android.animation;

import android.util.StateSet;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * An animator for each state of a view: as the view comes to a state that another of them matches, the one that plays is cancelled and that
 * one is started (a button that rises as it is pressed, an app bar that rises as something goes under it).
 */
public class StateListAnimator implements Cloneable {
    private ArrayList<Tuple> mTuples = new ArrayList<>();
    private Tuple mLast;                        /* the one whose state the view is in */
    private Animator mRunning;
    private WeakReference<View> mView;
    private int mConfigurations;
    private Over mOver = new Over(this);
    /* Hears of an animator's end; not of that of one taken to another list, which has its own. */
    private static final class Over extends AnimatorListenerAdapter {
        private final StateListAnimator mOf;
        Over(StateListAnimator of) { mOf = of; }
        @Override public void onAnimationEnd(Animator a) {
            a.setTarget(null);
            if (mOf.mRunning == a) mOf.mRunning = null;
        }
    }
    /** (Hidden.) An animator with its states. */
    public static class Tuple {
        final int[] mSpecs;
        final Animator mAnimator;
        Tuple(int[] specs, Animator a) { mSpecs = specs; mAnimator = a; }
        public int[] getSpecs() { return mSpecs; }
        public Animator getAnimator() { return mAnimator; }
    }

    public void addState(int[] specs, Animator a) {
        a.addListener(mOver);
        mTuples.add(new Tuple(specs, a));
        mConfigurations |= a.getChangingConfigurations();
    }
    public Animator getRunningAnimator() { return mRunning; }
    public View getTarget() { return mView == null ? null : mView.get(); }
    public ArrayList<Tuple> getTuples() { return mTuples; }
    public void setTarget(View v) {
        View now = getTarget();
        if (now == v) return;
        if (now != null) {
            for (Tuple t : mTuples) t.mAnimator.setTarget(null);
            mView = null;
            mLast = null;
            mRunning = null;
        }
        if (v != null) mView = new WeakReference<>(v);
    }
    public void setState(int[] state) {
        Tuple match = null;
        for (int i = 0; i < mTuples.size() && match == null; i++) if (StateSet.stateSetMatches(mTuples.get(i).mSpecs, state)) match = mTuples.get(i);
        if (match == mLast) return;
        if (mLast != null && mRunning != null) {
            mRunning.cancel();
            mRunning = null;
        }
        mLast = match;
        if (match == null) return;
        match.mAnimator.setTarget(getTarget());
        mRunning = match.mAnimator;
        match.mAnimator.start();
    }
    public void jumpToCurrentState() { if (mRunning != null) mRunning.end(); }
    @Override public StateListAnimator clone() {
        try {
            StateListAnimator c = (StateListAnimator) super.clone();
            c.mTuples = new ArrayList<>(mTuples.size());
            c.mLast = null;
            c.mRunning = null;
            c.mView = null;
            c.mOver = new Over(c);
            for (Tuple t : mTuples) {
                Animator a = t.mAnimator.clone();
                a.removeListener(mOver);
                c.addState(t.mSpecs, a);
            }
            return c;
        } catch (CloneNotSupportedException e) { throw new AssertionError("cannot clone state list animator", e); }
    }
    public int getChangingConfigurations() { return mConfigurations; }
    public void setChangingConfigurations(int c) { mConfigurations = c; }
    public void appendChangingConfigurations(int c) { mConfigurations |= c; }
}

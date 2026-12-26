package android.animation;

import android.view.Choreographer;
import java.util.ArrayList;

/*
 * The frames of a thread's animators: one frame callback of the thread's Choreographer runs every animator that is going, in
 * the order they were started, by the frame's time. An animator started within a frame has its first at the next one.
 *
 * An animator whose first frame was a long one (an activity's first layout and draw, most of a second on a slow phone) goes
 * on from that frame's end, not from its beginning (`committed`): else what was to be seen moving would have been over by
 * the time anything was shown. Android keeps the callback for it, but its animators do not ask for it now.
 */
final class AnimationHandler implements Choreographer.FrameCallback, Runnable {
    interface AnimationFrameCallback {
        /** A frame; true once the animator is over (it has then taken itself away). */
        boolean doAnimationFrame(long frameTime);
        /** The frame that was the animator's first has been drawn: the time then, by the frame's clock. */
        void commitAnimationFrame(long frameTime);
    }
    private static final ThreadLocal<AnimationHandler> sHandler = new ThreadLocal<>();
    private final ArrayList<AnimationFrameCallback> mAnimators = new ArrayList<>(), mFirst = new ArrayList<>();
    private boolean mPosted, mCommitPosted, mInFrame, mHoles;

    static AnimationHandler get() {
        AnimationHandler h = sHandler.get();
        if (h == null) sHandler.set(h = new AnimationHandler());
        return h;
    }
    void add(AnimationFrameCallback a) {
        if (!mAnimators.contains(a)) mAnimators.add(a);
        post();
    }
    /* Within a frame its place is only emptied: those behind it keep theirs. */
    void remove(AnimationFrameCallback a) {
        mFirst.remove(a);
        int i = mAnimators.indexOf(a);
        if (i < 0) return;
        if (mInFrame) { mAnimators.set(i, null); mHoles = true; }
        else mAnimators.remove(i);
    }
    /** To be told when the frame it is in has been drawn. */
    void commit(AnimationFrameCallback a) {
        if (!mFirst.contains(a)) mFirst.add(a);
        if (!mCommitPosted) { mCommitPosted = true; Choreographer.getInstance().postCallback(Choreographer.CALLBACK_COMMIT, this, null); }
    }
    int count() {
        int n = 0;
        for (AnimationFrameCallback a : mAnimators) if (a != null) n++;
        return n;
    }
    /* The animators of the same properties of the same object give way to one that is starting (ObjectAnimator.setAutoCancel). */
    void autoCancel(ObjectAnimator starting) {
        for (int i = mAnimators.size() - 1; i >= 0; i--) {
            AnimationFrameCallback a = i < mAnimators.size() ? mAnimators.get(i) : null;
            if (a instanceof ObjectAnimator && starting.takesOver((ObjectAnimator) a)) ((ObjectAnimator) a).cancel();
        }
    }
    private void post() { if (!mPosted) { mPosted = true; Choreographer.getInstance().postFrameCallback(this); } }

    @Override public void doFrame(long nanos) {
        mPosted = false;
        boolean outer = !mInFrame;
        mInFrame = true;
        long now = nanos / 1000000L;
        int i = 0;
        try {
            for (int n = mAnimators.size(); i < n; i++) {
                AnimationFrameCallback a = mAnimators.get(i);
                if (a != null) a.doAnimationFrame(now);
            }
        } catch (Throwable t) {
            // An exception out of an animator's listener ends the app, or its frame alone where the app catches what its main
            // loop throws: that animator goes, or it would throw at every frame, and the others go on.
            if (i < mAnimators.size()) { mAnimators.set(i, null); mHoles = true; }
            throw t;
        } finally {
            if (outer) {
                mInFrame = false;
                if (mHoles) { mHoles = false; mAnimators.removeAll(java.util.Collections.singleton(null)); }
            }
            if (!mAnimators.isEmpty()) post();
        }
    }
    @Override public void run() {
        mCommitPosted = false;
        AnimationFrameCallback[] first = mFirst.toArray(new AnimationFrameCallback[0]);
        mFirst.clear();
        long now = Choreographer.getInstance().getFrameTime();
        for (AnimationFrameCallback a : first) a.commitAnimationFrame(now);
    }
}

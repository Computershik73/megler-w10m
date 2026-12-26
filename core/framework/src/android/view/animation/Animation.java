package android.view.animation;

/** The old view animations: a transformation applied while the view draws; the view itself does not move. */
public abstract class Animation implements Cloneable {
    public static final int INFINITE = -1, RESTART = 1, REVERSE = 2, START_ON_FIRST_FRAME = -1, ABSOLUTE = 0, RELATIVE_TO_SELF = 1, RELATIVE_TO_PARENT = 2,
        ZORDER_NORMAL = 0, ZORDER_TOP = 1, ZORDER_BOTTOM = -1;
    public interface AnimationListener { void onAnimationStart(Animation a); void onAnimationEnd(Animation a); void onAnimationRepeat(Animation a); }
    protected static class Description { public int type; public float value; }
    long mStartTime = -1, mStartOffset, mDuration;
    int mRepeatCount, mRepeated, mRepeatMode = RESTART;
    boolean mFillBefore = true, mFillAfter, mFillEnabled, mStarted, mEnded, mInitialized, mCycleFlip;
    private boolean mMore = true, mOneMoreTime = true;
    protected Interpolator mInterpolator;
    private AnimationListener mListener;
    public Animation() { mInterpolator = new AccelerateDecelerateInterpolator(); }
    public Animation(android.content.Context c, android.util.AttributeSet a) { this(); }
    /*
     * A new round, as Android's: initialized again as its view next draws, with one more frame to give at its end. Whether it
     * has started or ended, and when, is setStartTime's to change: an animation given a start time keeps it.
     */
    public void reset() { mInitialized = false; mCycleFlip = false; mRepeated = 0; mMore = mOneMoreTime = true; mListenerHandler = null; }
    public void cancel() {
        if (mStarted && !mEnded) { fireEnd(); mEnded = true; }
        mStartTime = Long.MIN_VALUE;                                /* at its end, whenever it is asked next */
        mMore = mOneMoreTime = false;
    }
    /*
     * Its view lets go of it (View.clearAnimation): the end told, if it had started and not ended. A set has not ended yet, by
     * this, while it tells its listener that it has (AnimationSet.getTransformation).
     */
    public void detach() { if (mStarted && !mEnded) { mEnded = true; fireEnd(); } }
    public boolean isInitialized() { return mInitialized; }
    public void initialize(int w, int h, int pw, int ph) { reset(); mInitialized = true; }
    public void setInterpolator(android.content.Context c, int id) { setInterpolator(AnimationUtils.loadInterpolator(c, id)); }
    public void setInterpolator(Interpolator i) { mInterpolator = i; }
    public Interpolator getInterpolator() { return mInterpolator; }
    public void setStartOffset(long o) { mStartOffset = o; }
    public long getStartOffset() { return mStartOffset; }
    public void setDuration(long d) { mDuration = Math.max(0, d); }
    public long getDuration() { return mDuration; }
    public long computeDurationHint() { return (mStartOffset + mDuration) * (mRepeatCount < 0 ? 1 : mRepeatCount + 1); }
    /** No longer than that in all: cut, and repeated no more than there is time for. */
    public void restrictDuration(long d) {
        if (mStartOffset > d) { mStartOffset = d; mDuration = 0; mRepeatCount = 0; return; }
        long once = mDuration + mStartOffset;
        if (once > d) { mDuration = d - mStartOffset; once = d; }
        if (mDuration <= 0) { mDuration = 0; mRepeatCount = 0; return; }
        if (mRepeatCount < 0 || mRepeatCount > d || once * mRepeatCount > d) mRepeatCount = Math.max(0, (int) (d / once) - 1);
    }
    public void scaleCurrentDuration(float s) { mDuration = (long) (mDuration * s); mStartOffset = (long) (mStartOffset * s); }
    public void setStartTime(long t) { mStartTime = t; mStarted = mEnded = false; mRepeated = 0; mCycleFlip = false; mMore = true; }
    public long getStartTime() { return mStartTime; }
    public void start() { setStartTime(-1); }
    public void startNow() { setStartTime(AnimationUtils.currentAnimationTimeMillis()); }
    public void setRepeatMode(int m) { mRepeatMode = m; }
    public int getRepeatMode() { return mRepeatMode; }
    public void setRepeatCount(int c) { mRepeatCount = c < 0 ? INFINITE : c; }
    public int getRepeatCount() { return mRepeatCount; }
    public void setFillEnabled(boolean f) { mFillEnabled = f; }
    public boolean isFillEnabled() { return mFillEnabled; }
    public void setFillBefore(boolean f) { mFillBefore = f; }
    public boolean getFillBefore() { return mFillBefore; }
    public void setFillAfter(boolean f) { mFillAfter = f; }
    public boolean getFillAfter() { return mFillAfter; }
    private int mZAdjustment;
    public void setZAdjustment(int z) { mZAdjustment = z; }
    public void setBackgroundColor(int c) {}
    public void setDetachWallpaper(boolean d) {}
    public boolean willChangeTransformationMatrix() { return true; }
    public boolean willChangeBounds() { return true; }
    public boolean hasStarted() { return mStarted; }
    public boolean hasEnded() { return mEnded; }
    public void setAnimationListener(AnimationListener l) { mListener = l; }
    protected void applyTransformation(float t, Transformation out) {}
    protected float resolveSize(int type, float value, int size, int parentSize) { return type == RELATIVE_TO_SELF ? size * value : type == RELATIVE_TO_PARENT ? parentSize * value : value; }
    protected void ensureInterpolator() { if (mInterpolator == null) mInterpolator = new AccelerateDecelerateInterpolator(); }
    /**
     * True while it still has frames to give -- and, as Android's, once more as it ends (mOneMoreTime): its view keeps it, at
     * its last transformation, for the frame its end came in, and lets go of it with the frame after. A listener told of the
     * end after that frame, which hides the view or starts its next animation, is in time: a view that had faded out was
     * drawn whole for a frame otherwise, and an animation started from a set's listener was cleared with the set.
     */
    public boolean getTransformation(long now, Transformation out) {
        if (mStartTime == -1) mStartTime = now;
        float t = mDuration != 0 ? (float) (now - (mStartTime + getStartOffset())) / mDuration : now < mStartTime ? 0 : 1;
        boolean expired = t >= 1 || mStartTime == Long.MIN_VALUE;
        mMore = !expired;
        if (!mFillEnabled) t = Math.max(Math.min(t, 1), 0);
        if ((t >= 0 || mFillBefore) && (t <= 1 || mFillAfter)) {
            if (!mStarted) { fireStart(); mStarted = true; }
            if (mFillEnabled) t = Math.max(Math.min(t, 1), 0);
            if (mCycleFlip) t = 1 - t;
            getTransformationAt(t, out);
        }
        if (expired) {
            if (mRepeatCount == mRepeated || mStartTime == Long.MIN_VALUE) {
                if (!mEnded) { mEnded = true; fireEnd(); }
            } else {
                if (mRepeatCount > 0) mRepeated++;
                if (mRepeatMode == REVERSE) mCycleFlip = !mCycleFlip;
                mStartTime = -1; mMore = true;
                fireRepeat();
            }
        }
        if (!mMore && mOneMoreTime) { mOneMoreTime = false; return true; }
        return mMore;
    }
    /** What it does to its view at t of its way, 0 to 1. */
    public void getTransformationAt(float t, Transformation out) { applyTransformation(mInterpolator.getInterpolation(t), out); }
    /** As a view or a set asks it (Android's View.applyLegacyAnimation, AnimationSet.getTransformation): the scale kept for getScaleFactor. */
    public boolean getTransformation(long now, Transformation out, float scale) { mScaleFactor = scale; return getTransformation(now, out); }
    private float mScaleFactor = 1f;
    protected float getScaleFactor() { return mScaleFactor; }
    /*
     * Its listener told as Android tells it: at once, or, with a handler (the one of the view that runs it: View.drawFromParent
     * gives it, as View.applyLegacyAnimation does), at the front of that handler's queue -- after the frame that started or
     * ended it is drawn, not inside its drawing. Telegram's settings change their list from such a listener, and done inside
     * a RecyclerView's layout that ends in "Cannot call this method while RecyclerView is computing a layout or scrolling".
     */
    private android.os.Handler mListenerHandler;
    private void fireStart() {
        if (mListener == null) return;
        if (mListenerHandler == null) mListener.onAnimationStart(this);
        else mListenerHandler.postAtFrontOfQueue(() -> { if (mListener != null) mListener.onAnimationStart(this); });
    }
    private void fireRepeat() {
        if (mListener == null) return;
        if (mListenerHandler == null) mListener.onAnimationRepeat(this);
        else mListenerHandler.postAtFrontOfQueue(() -> { if (mListener != null) mListener.onAnimationRepeat(this); });
    }
    private void fireEnd() {
        if (mListener == null) return;
        if (mListenerHandler == null) mListener.onAnimationEnd(this);
        else mListenerHandler.postAtFrontOfQueue(() -> { if (mListener != null) mListener.onAnimationEnd(this); });
    }
    /*
     * The listener told at once, whatever the handler: how a set tells its own (AnimationSet.getTransformation), as Android's
     * does -- dispatchAnimationStart and dispatchAnimationEnd there, inside the drawing that started or ended it.
     */
    void tellStart() { if (mListener != null) mListener.onAnimationStart(this); }
    void tellEnd() { if (mListener != null) mListener.onAnimationEnd(this); }
    @Override protected Animation clone() throws CloneNotSupportedException { return (Animation) super.clone(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public int getBackdropColor() { return (megler.Fill.get(meglerFill, "BackdropColor") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "BackdropColor") : 0); }
    public int getBackgroundColor() { return 0; }
    public boolean getDetachWallpaper() { return false; }
    public int getExtensionEdges() { return 0; }
    public void getInvalidateRegion(int p0, int p1, int p2, int p3, android.graphics.RectF p4, android.view.animation.Transformation p5) {}
    public boolean getShowBackdrop() { return (megler.Fill.get(meglerFill, "ShowBackdrop") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "ShowBackdrop") : false); }
    public boolean getShowWallpaper() { return (megler.Fill.get(meglerFill, "ShowWallpaper") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "ShowWallpaper") : false); }
    public int getZAdjustment() { return mZAdjustment; }
    public boolean hasAlpha() { return false; }
    public boolean hasRoundedCorners() { return false; }
    public void initializeInvalidateRegion(int p0, int p1, int p2, int p3) {}
    public void setBackdropColor(int p0) { meglerFill = megler.Fill.put(meglerFill, "BackdropColor", Integer.valueOf(p0)); }
    public void setHasRoundedCorners(boolean p0) {}
    public void setListenerHandler(android.os.Handler handler) {
        mListenerHandler = handler;
    }
    public void setShowBackdrop(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "ShowBackdrop", Boolean.valueOf(p0)); }
    public void setShowWallpaper(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "ShowWallpaper", Boolean.valueOf(p0)); }
    // ---- end of generated members
}

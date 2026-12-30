package android.animation;

import android.util.Log;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;

/*
 * Animators played together and one after another, by one clock, as Android's since its 8.0: from the children's lengths it
 * is worked out when each begins, when its start delay is over and when it ends (schedule), and the set's own frames run
 * them by that (startDriven, drive). So all begin and follow one another without a frame lost between, and a set knows its
 * length, plays backwards, and can be put anywhere in time (setCurrentPlayTime, which AndroidX's fragments use for the
 * predictive back gesture). A child of an app's own class, which cannot be driven, is started at its time and has its own.
 *
 * (Each child was started in the end listener of the one before, a frame later each time; the set said that it lasted a
 * second whatever was in it, could not be reversed, and paused without its children.)
 *
 * Times here count from the end of the set's own start delay; -1 is never.
 */
public final class AnimatorSet extends Animator implements AnimationHandler.AnimationFrameCallback {
    private static final int START = 0, DELAY_ENDED = 1, END = 2;
    /*
     * A child, those it follows, those that follow it, those it is played with, and its place in time. It is also the
     * listener that hears of the child's end: an animator that wraps another may tell its listeners of that one.
     */
    private static final class Node extends AnimatorListenerAdapter {
        final Animator animator;
        final ArrayList<Node> after = new ArrayList<>(), before = new ArrayList<>(), with = new ArrayList<>();
        int index, order;
        long start, begun, end, total = -2, delay = -2;     /* begun: its start delay over */
        boolean ended;
        Node(Animator a) { animator = a; }
        @Override public void onAnimationEnd(Animator a) { ended = true; }
    }
    /*
     * What happens to a child at a time. At one and the same time what ends then comes first, and the rest child by child,
     * each after those it follows, its start before its end: one of no length begins and ends between its neighbours.
     */
    private static final class Event implements Comparable<Event> {
        final Node node;
        final int what;
        final long time;
        Event(Node n, int w) { node = n; what = w; time = w == START ? n.start : w == END ? n.end : n.begun; }
        private boolean plainEnd() { return what == END && node.begun != node.end; }
        @Override public int compareTo(Event o) {
            if (time != o.time) return time < 0 ? 1 : o.time < 0 ? -1 : Long.compare(time, o.time);
            if (plainEnd() != o.plainEnd()) return plainEnd() ? -1 : 1;
            return node != o.node ? Integer.compare(node.order, o.node.order) : Integer.compare(what, o.what);
        }
    }

    private ArrayList<Node> mNodes = new ArrayList<>();
    private IdentityHashMap<Animator, Node> mNodeOf = new IdentityHashMap<>();
    private long mStartDelay, mDuration = -1;
    private TimeInterpolator mInterpolator;
    /* The children's schedule: their events in order, how long all of them take, and the times one begins or ends at. */
    private boolean mDirty = true;
    private Event[] mEvents = {};
    private long mLength;
    private long[] mEnds;

    private boolean mStarted, mReversing, mStartDriven, mSelfPulse = true, mCommitted, mEnding;
    private long mFirstFrame = -1, mLastFrame = -1, mPauseTime = -1;
    /* Where it was moved to (setCurrentPlayTime), counted forwards; -1: it was not. */
    private long mSeek = -1;
    /* How many events are over, counted from the beginning: those behind it when it plays backwards. */
    private int mDone;
    private ArrayList<Node> mPlaying = new ArrayList<>();
    private boolean mInitialized;       /* every child has read what it starts from */
    private int mRun;                   /* the number of its starts: a listener may have started it anew meanwhile */
    private boolean mRewinds;           /* every start finds all of them at their first values */

    public AnimatorSet() {}
    /** (Hidden: an animated vector's.) Played together; every start finds all of them at their first values, also those that begin later. */
    public static AnimatorSet meglerOfParts(List<Animator> all) {
        AnimatorSet s = new AnimatorSet();
        s.mRewinds = true;
        s.playTogether(all);
        return s;
    }
    /** (Hidden, likewise.) At rest, and at the first values or at the last. */
    public void meglerPlace(boolean end) { if (mStarted) cancel(); skipTo(end); }

    /*
     * A null child is no child: Chrome's WindowAndroid started a set one of whose children was null, and the set ended the
     * app with a NullPointerException as it started that child (HP Elite x3, 0.1.0.804).
     */
    private Node node(Animator a) {
        if (a == null) return null;
        Node n = mNodeOf.get(a);
        if (n == null) {
            mNodeOf.put(a, n = new Node(a));
            mNodes.add(n);
            mDirty = true;
            mInitialized = false;
        }
        return n;
    }
    private void follow(Node then, Node first) {
        if (then == null || first == null || then.after.contains(first)) return;
        then.after.add(first);
        first.before.add(then);
        mDirty = true;
    }
    private void together(Node a, Node b) {
        if (a == null || b == null || a == b || a.with.contains(b)) return;
        a.with.add(b);
        b.with.add(a);
        mDirty = true;
    }
    public void playTogether(Animator... items) {
        if (items == null) return;
        Node first = null;
        for (Animator a : items) { Node n = node(a); if (first == null) first = n; else together(first, n); }
    }
    public void playTogether(Collection<Animator> items) { if (items != null) playTogether(items.toArray(new Animator[0])); }
    public void playSequentially(Animator... items) {
        if (items == null) return;
        Node last = null;
        for (Animator a : items) { Node n = node(a); if (n == null) continue; follow(n, last); last = n; }
    }
    public void playSequentially(List<Animator> items) { if (items != null) playSequentially(items.toArray(new Animator[0])); }
    public ArrayList<Animator> getChildAnimations() {
        ArrayList<Animator> all = new ArrayList<>();
        for (Node n : mNodes) all.add(n.animator);
        return all;
    }
    public Builder play(Animator a) { return new Builder(node(a)); }
    public class Builder {
        private final Node mCurrent;
        Builder(Node n) { mCurrent = n; }
        public Builder with(Animator a) { together(mCurrent, node(a)); return this; }
        public Builder before(Animator a) { follow(node(a), mCurrent); return this; }
        public Builder after(Animator a) { follow(mCurrent, node(a)); return this; }
        public Builder after(long delay) { ValueAnimator d = ValueAnimator.ofFloat(0, 1); d.setDuration(delay); return after(d); }
    }

    @Override public long getStartDelay() { return mStartDelay; }
    @Override public void setStartDelay(long d) {
        if (d < 0) { Log.w("AnimatorSet", "Start delay should always be non-negative"); d = 0; }
        if (mStartDelay != d) mEnds = null;
        mStartDelay = d;
    }
    /** For the children, given to each of them as the set starts. */
    @Override public AnimatorSet setDuration(long d) {
        if (d < 0) throw new IllegalArgumentException("duration must be a value of zero or greater");
        mDirty = true;
        mDuration = d;
        return this;
    }
    @Override public long getDuration() { return mDuration; }
    @Override public void setInterpolator(TimeInterpolator i) { mInterpolator = i; }
    @Override public TimeInterpolator getInterpolator() { return mInterpolator; }
    @Override public void setTarget(Object t) { for (Node n : mNodes) if (n.animator instanceof AnimatorSet || n.animator instanceof ObjectAnimator) n.animator.setTarget(t); }
    @Override public void setupStartValues() { for (Node n : mNodes) n.animator.setupStartValues(); }
    @Override public void setupEndValues() { for (Node n : mNodes) n.animator.setupEndValues(); }
    @Override public int getChangingConfigurations() { int c = super.getChangingConfigurations(); for (Node n : mNodes) c |= n.animator.getChangingConfigurations(); return c; }
    @Override public long getTotalDuration() { schedule(); return mLength < 0 ? DURATION_INFINITE : mStartDelay + mLength; }
    @Override public boolean canReverse() { return getTotalDuration() != DURATION_INFINITE; }
    @Override public boolean isStarted() { return mStarted; }
    @Override public boolean isRunning() { return mStartDelay == 0 ? mStarted : mLastFrame >= 0; }
    @Override public AnimatorSet clone() {
        AnimatorSet s = (AnimatorSet) super.clone();
        s.mNodes = new ArrayList<>();
        s.mNodeOf = new IdentityHashMap<>();
        s.mPlaying = new ArrayList<>();
        s.mEvents = new Event[0];
        s.mEnds = null;
        s.mDirty = s.mSelfPulse = true;
        s.mStarted = s.mReversing = s.mStartDriven = s.mCommitted = s.mEnding = s.mPaused = s.mInitialized = false;
        s.mFirstFrame = s.mLastFrame = s.mPauseTime = s.mSeek = -1;
        s.mDone = 0;
        for (int i = 0; i < mNodes.size(); i++) {
            Node n = mNodes.get(i);
            n.index = i;
            Animator a = n.animator.clone();
            a.removeListener(n);
            s.node(a);
        }
        for (Node n : mNodes) {
            Node copy = s.mNodes.get(n.index);
            for (Node o : n.after) copy.after.add(s.mNodes.get(o.index));
            for (Node o : n.before) copy.before.add(s.mNodes.get(o.index));
            for (Node o : n.with) copy.with.add(s.mNodes.get(o.index));
        }
        return s;
    }
    @Override public String toString() {
        StringBuilder b = new StringBuilder("AnimatorSet@").append(Integer.toHexString(hashCode())).append('{');
        for (Node n : mNodes) b.append("\n    ").append(n.animator);
        return b.append("\n}").toString();
    }
    /** Whether none of the children waits for another (hidden: animated vector drawables run such sets otherwise). */
    public boolean shouldPlayTogether() { for (Node n : mNodes) if (!n.after.isEmpty()) return false; return true; }

    /* The schedule made, unless nothing has changed; a set that runs keeps the one it was started with. */
    private void schedule() {
        if (mStarted) return;
        if (mDuration >= 0) for (Node n : mNodes) n.animator.setDuration(mDuration);
        boolean same = !mDirty;
        for (int i = 0; same && i < mNodes.size(); i++) { Node n = mNodes.get(i); same = n.total == n.animator.getTotalDuration() && n.delay == n.animator.getStartDelay(); }
        if (same) return;
        mDirty = false;
        mEnds = null;
        // Those played with one another begin together, after all that any of them follows: a group, known by its first member.
        int count = mNodes.size(), placed = 0;
        int[] group = new int[count], waits = new int[count];
        long[] start = new long[count];
        ArrayList<ArrayList<Node>> members = new ArrayList<>();
        for (int i = 0; i < count; i++) { mNodes.get(i).index = i; group[i] = i; members.add(new ArrayList<>()); }
        for (Node n : mNodes) for (Node w : n.with) {
            int a = first(group, n.index), b = first(group, w.index);
            group[Math.max(a, b)] = Math.min(a, b);
        }
        for (Node n : mNodes) { int g = first(group, n.index); members.get(g).add(n); waits[g] += n.after.size(); }
        // A group's turn comes when all it follows have theirs.
        ArrayDeque<Integer> next = new ArrayDeque<>();
        for (int i = 0; i < count; i++) if (group[i] == i && waits[i] == 0) next.add(i);
        mLength = 0;
        for (Integer g; (g = next.poll()) != null; ) for (Node n : members.get(g)) {
            place(n, start[g], placed++);
            for (Node then : n.before) {
                int t = first(group, then.index);
                start[t] = n.end < 0 || start[t] < 0 ? -1 : Math.max(start[t], n.end);
                if (--waits[t] == 0) next.add(t);
            }
        }
        if (placed < count) {
            Log.w("AnimatorSet", "Cycle found in AnimatorSet: " + this);
            for (Node n : mNodes) if (waits[first(group, n.index)] > 0) place(n, -1, placed++);
        }
        mEvents = new Event[3 * count];
        for (Node n : mNodes) for (int what = START; what <= END; what++) mEvents[3 * n.index + what] = new Event(n, what);
        Arrays.sort(mEvents);
    }
    private static int first(int[] group, int i) { while (group[i] != i) i = group[i]; return i; }
    private void place(Node n, long start, int order) {
        n.order = order;
        n.start = start;
        n.total = n.animator.getTotalDuration();
        n.delay = n.animator.getStartDelay();
        n.begun = start < 0 ? -1 : start + n.delay;
        n.end = start < 0 || n.total < 0 ? -1 : start + n.total;
        mLength = n.end < 0 || mLength < 0 ? -1 : Math.max(mLength, n.end);
    }
    private void prepare() {
        if (mInterpolator != null && !mStarted) for (Node n : mNodes) n.animator.setInterpolator(mInterpolator);
        schedule();
    }
    @Override boolean isInitialized() {
        if (mInitialized) return true;
        for (Node n : mNodes) if (!n.animator.isInitialized()) return false;
        return mInitialized = true;
    }
    /*
     * Every child put at its end once, in the order they end, before any is put at its start: a child given only where to
     * go starts from where the one before leaves their property.
     */
    private void initChildren() {
        if (isInitialized()) return;
        mInitialized = true;
        for (Event e : mEvents) if (e.what == END) e.node.animator.skipTo(true);
    }
    @Override void skipTo(boolean end) {
        prepare();
        initChildren();
        if (end) { for (Event e : mEvents) if (e.what == END) e.node.animator.skipTo(true); }
        else for (int i = mEvents.length - 1; i >= 0; i--) if (mEvents[i].what == DELAY_ENDED) mEvents[i].node.animator.skipTo(false);
    }

    @Override public void start() { start(false, !mStartDriven); }
    /** From the end back to the beginning; from where it was moved to; or, on its way, from where it is. */
    @Override public void reverse() { start(true, !mStartDriven); }
    @Override void startDriven(boolean backwards) {
        mStartDriven = true;
        try { super.startDriven(backwards); } finally { mStartDriven = false; }
    }
    /* A set of nothing, or of such sets: it is over as it starts. */
    private static boolean nothing(AnimatorSet s) {
        if (s.mStartDelay > 0) return false;
        for (Node n : s.mNodes) if (!(n.animator instanceof AnimatorSet) || !nothing((AnimatorSet) n.animator)) return false;
        return true;
    }
    private void start(boolean backwards, boolean selfPulse) {
        needLooper();
        if (mStarted && mReversing == backwards && mSelfPulse == selfPulse) return;
        prepare();
        if (backwards && mLength < 0) throw new UnsupportedOperationException("Cannot reverse infinite AnimatorSet");
        if (mStarted) {
            long at = mReversing != backwards ? position() : -1;
            halt();
            mSeek = at;
        }
        if (backwards && mSeek == 0) mSeek = -1;        /* at its beginning there is nothing to go back: all of it */
        int run = ++mRun;
        mStarted = true;
        mReversing = backwards;
        mSelfPulse = selfPulse;
        mPaused = mEnding = false;
        mPauseTime = -1;
        boolean nothing = nothing(this);
        if (!nothing) begin();
        if (run != mRun || !mStarted) return;           /* a child's listener ended it, or began it anew */
        tellStart(backwards);
        if (nothing && run == mRun) end();
    }
    /* The children taken to where the set is: those that begin with it (or are begun by then) begin. */
    private void begin() {
        int run = mRun;
        mPlaying.clear();
        mFirstFrame = mLastFrame = -1;
        mCommitted = false;
        for (Node n : mNodes) { n.ended = false; n.animator.removeListener(n); n.animator.addListener(n); }
        if (mSelfPulse) AnimationHandler.get().add(this);
        /*
         * An app made for Android 8 or later finds every property where its animation begins, a later child's too -- of the children that have run
         * before. The rest are left alone till their time comes, when they read what they start from: all of them were put at their ends first, and
         * then at their beginnings, at a set's first start too (a view's scroll listener heard 150,300 and then 0,0 before anything moved).
         */
        if (mRewinds || megler.Manifest.targetSdk >= 26) {
            if (mRewinds || mReversing || isInitialized()) skipTo(mReversing);
            else for (int i = mEvents.length - 1; i >= 0; i--) if (mEvents[i].what == DELAY_ENDED && mEvents[i].node.animator.isInitialized()) mEvents[i].node.animator.skipTo(false);
        }
        mDone = mReversing ? mEvents.length : 0;
        if (run == mRun && mStarted && (mReversing || mStartDelay == 0 || mSeek >= 0)) play(mSeek < 0 ? 0 : mReversing ? mLength - mSeek : mSeek);
    }
    /* A time of the way it plays: what begins and ends up to then does, in its order, and those that play are where they are then. */
    private void play(long now) {
        int run = mRun;
        while (mReversing ? mDone > 0 : mDone < mEvents.length) {
            Event e = mEvents[mReversing ? mDone - 1 : mDone];
            if (mReversing ? e.time < mLength - now : e.time < 0 || e.time > now) break;
            mDone += mReversing ? -1 : 1;
            Node n = e.node;
            if (e.what == (mReversing ? END : START)) {
                Animator a = n.animator;
                if (a.isRunning() || mReversing && a.isStarted()) a.cancel();       /* started by somebody else */
                n.ended = false;
                if (!mPlaying.contains(n)) mPlaying.add(n);
                a.startDriven(mReversing);
                drive(n, 0);
            } else if (e.what == (mReversing ? DELAY_ENDED : END)) drive(n, timeOf(n, now));
            if (run != mRun || !mStarted) return;
        }
        for (int i = 0; i < mPlaying.size(); i++) {
            drive(mPlaying.get(i), timeOf(mPlaying.get(i), now));
            if (run != mRun || !mStarted) return;
        }
        for (int i = mPlaying.size() - 1; i >= 0; i--) if (mPlaying.get(i).ended) mPlaying.remove(i);
    }
    private long timeOf(Node n, long now) { return mReversing ? now - (mLength - n.end) : now - n.start; }
    private static void drive(Node n, long time) {
        float scale = ValueAnimator.getDurationScale();
        if (!n.ended && n.animator.drive((long) (time * (scale == 0 ? 1 : scale)))) n.ended = true;
    }

    @Override boolean drive(long time) { return !mSelfPulse && doAnimationFrame(time); }
    @Override public boolean doAnimationFrame(long frame) {
        float scale = ValueAnimator.getDurationScale();
        if (scale == 0) { end(); return true; }                 /* animations were turned off meanwhile */
        if (mFirstFrame < 0) mFirstFrame = frame;
        if (mPaused) {
            mPauseTime = frame;
            if (mSelfPulse) AnimationHandler.get().remove(this);
            return false;
        }
        if (mPauseTime >= 0) { mFirstFrame += frame - mPauseTime; mPauseTime = -1; }
        long delay = mReversing ? 0 : (long) (mStartDelay * scale);
        if (mSeek >= 0) {
            mFirstFrame = frame - delay - (long) ((mReversing ? mLength - mSeek : mSeek) * scale);
            mSeek = -1;
        }
        long since = frame - mFirstFrame - delay;
        if (since < 0) return false;
        if (mLastFrame < 0 && !mCommitted && mSelfPulse) AnimationHandler.get().commit(this);
        mLastFrame = frame;
        int run = mRun;
        play((long) (since / scale));
        if (run != mRun) return false;
        if (!mStarted) return true;
        if (!mPlaying.isEmpty() || (mReversing ? mDone > 0 : mDone < mEvents.length)) return false;
        finish();
        return true;
    }
    @Override public void commitAnimationFrame(long frame) {
        if (mCommitted) return;
        mCommitted = true;
        if (mLastFrame >= 0 && frame > mLastFrame) mFirstFrame += frame - mLastFrame;
    }

    @Override public void cancel() {
        needLooper();
        if (!mStarted && !mStartListenersCalled || mEnding) return;
        mEnding = true;                                         /* a listener may cancel it again */
        int run = mRun;
        tellStart(mReversing);                                  /* cancelled by a child's listener before its own had heard */
        tellCancel();
        Node[] playing = mPlaying.toArray(new Node[0]);
        mPlaying.clear();
        for (Node n : playing) if (run == mRun) n.animator.cancel();
        if (run == mRun) finish();
    }
    /** What is left of its children begun and ended, in their order. One that was not started has nothing to end. */
    @Override public void end() {
        needLooper();
        if (mStarted) {
            mStarted = false;                                   /* a listener may end it again */
            int run = mRun;
            tellStart(mReversing);
            Node[] playing = mPlaying.toArray(new Node[0]);
            for (int i = mReversing ? mDone - 1 : mDone; run == mRun && (mReversing ? i >= 0 : i < mEvents.length); i += mReversing ? -1 : 1) {
                Event e = mEvents[i];
                Animator a = e.node.animator;
                if (e.node.ended) continue;
                if (e.what == (mReversing ? END : START)) { if (mReversing) a.reverse(); else a.start(); }
                else if (e.what == (mReversing ? DELAY_ENDED : END) && a.isStarted()) a.end();
            }
            for (Node n : playing) if (run == mRun && !n.ended && n.animator.isStarted()) n.animator.end();
            if (run != mRun) return;
        }
        finish();
    }
    private void finish() {
        for (Node n : mNodes) n.animator.removeListener(n);
        if (mSelfPulse) AnimationHandler.get().remove(this);
        mStarted = mPaused = mEnding = false;
        mFirstFrame = mLastFrame = mPauseTime = mSeek = -1;
        mDone = 0;
        mPlaying.clear();
        int run = mRun;
        tellEnd(mReversing);
        if (run == mRun) { mReversing = false; mSelfPulse = true; }
    }
    /* Stopped where it is, and nobody told: it goes on from another place, or the other way. */
    @Override void halt() {
        for (Node n : mPlaying) { n.animator.removeListener(n); if (!n.ended) n.animator.halt(); }
        for (Node n : mNodes) n.animator.removeListener(n);
        if (mSelfPulse) AnimationHandler.get().remove(this);
        mPlaying.clear();
        mStarted = false;
        mFirstFrame = mLastFrame = mSeek = -1;
    }
    @Override public void pause() {
        needLooper();
        boolean was = mPaused;
        super.pause();
        if (was || !mPaused) return;
        mPauseTime = -1;
        for (Node n : mPlaying.toArray(new Node[0])) n.animator.pause();
    }
    @Override public void resume() {
        needLooper();
        boolean was = mPaused;
        super.resume();
        if (!was || mPaused) return;
        if (mPauseTime >= 0 && mSelfPulse) AnimationHandler.get().add(this);
        for (Node n : mPlaying.toArray(new Node[0])) n.animator.resume();
    }

    /* Where it is, counted forwards from the end of its start delay. */
    private long position() {
        if (mSeek >= 0) return mSeek;
        long at = 0;
        if (mLastFrame >= 0) {
            float scale = ValueAnimator.getDurationScale();
            at = Math.max(0, (long) ((mLastFrame - mFirstFrame) / (scale == 0 ? 1 : scale)) - (mReversing ? 0 : mStartDelay));
            if (mLength >= 0) at = Math.min(at, mLength);
        }
        return mReversing ? mLength - at : at;
    }
    /** How long it has played, its start delay not counted, the way it plays. */
    public long getCurrentPlayTime() { return mReversing ? mLength - position() : position(); }
    /**
     * Moved there, whether it was started or not. One that was not tells its listeners and its children's what is passed on
     * the way, and starts from there when it is started; one that runs has its children begin anew up to there.
     */
    public void setCurrentPlayTime(long time) {
        if (mReversing && getTotalDuration() == DURATION_INFINITE) throw new UnsupportedOperationException("Error: Cannot seek in reverse in an infinite AnimatorSet");
        prepare();
        if (time < 0 || mLength >= 0 && time > mLength) throw new UnsupportedOperationException("Error: Play time should always be in between 0 and duration.");
        if (mStarted) {
            boolean paused = mPaused;
            halt();
            mStarted = true;
            mSeek = mReversing ? mLength - time : time;
            begin();
            mPaused = paused;
            return;
        }
        long before = mSeek;
        if (before < 0) skipTo(false);
        mSeek = time;
        // (The set's own start delay is a part of that time here, as Android has it -- seekSequentially of its tests -- though its documentation says otherwise.)
        // Step by step over every beginning and end of a child: of two that move the same thing the later one has it.
        if (mEnds == null) {
            ArrayList<Long> ends = new ArrayList<>();
            for (Node n : mNodes) if (n.start >= 0) n.animator.addEnds(ends, mStartDelay + n.start);
            mEnds = new long[ends.size()];
            for (int i = 0; i < mEnds.length; i++) mEnds[i] = ends.get(i);
            Arrays.sort(mEnds);
        }
        long[] ends = mEnds;
        if (time > before) { for (long e : ends) if (e > before && e < time) { step(e, before); before = e; } }
        else for (int i = ends.length - 1; i >= 0; i--) if (ends[i] < before && ends[i] > time) { step(ends[i], before); before = ends[i]; }
        if (time != before) step(time, before);
    }
    private void step(long now, long before) {
        seekEnds(now, before);
        passValues(now - mStartDelay, before - mStartDelay);
    }
    @Override void seekEnds(long now, long before) {
        prepare();
        passEnds(now - mStartDelay, before - mStartDelay, now <= 0, mLength >= 0 && now >= mStartDelay + mLength);
    }
    @Override void seekValues(long now, long before) {
        prepare();
        long total = mStartDelay + mLength;
        if (before < 0 || before == 0 && now > 0) tellStart(false);
        else if (mLength >= 0 && (before > total || before == total && now < total)) tellStart(true);
        passValues(now - mStartDelay, before - mStartDelay);
    }
    /* The children's beginnings and ends that are passed on the way: told, and their values left there. */
    private void passEnds(long now, long before, boolean toBeginning, boolean toEnd) {
        boolean back = before > now;
        tellStart(back);
        for (int i = 0; i < mEvents.length; i++) {
            Event e = mEvents[back ? mEvents.length - 1 - i : i];
            Node n = e.node;
            if (e.what != (back ? END : DELAY_ENDED) || n.start < 0) continue;
            long end = n.end < 0 ? Long.MAX_VALUE : n.end;
            if (back ? now <= n.start && n.start < before : before < end && end <= now) {
                n.animator.seekEnds(back ? 0 : end - n.start, before - n.start);
                mPlaying.remove(n);
            } else if (n.start <= now && now <= end) {
                n.animator.seekEnds(now - n.start, before - n.start);
                if (!mPlaying.contains(n)) mPlaying.add(n);
            }
        }
        if (back ? toBeginning : toEnd) tellEnd(back);
    }
    /* The values of those it is in the middle of by then, or that it has just come to. */
    private void passValues(long now, long before) {
        for (Event e : mEvents) {
            Node n = e.node;
            if (e.what != DELAY_ENDED || n.start < 0) continue;
            long end = n.end < 0 ? Long.MAX_VALUE : n.end;
            if (n.start < now && now < end || n.start == now && before < n.start || end == now && before > end)
                n.animator.seekValues(now - n.start, Math.max(-1, before - n.start));
        }
    }
    @Override void addEnds(ArrayList<Long> to, long from) {
        prepare();
        for (Node n : mNodes) if (n.start >= 0) n.animator.addEnds(to, from + mStartDelay + n.start);
    }
}

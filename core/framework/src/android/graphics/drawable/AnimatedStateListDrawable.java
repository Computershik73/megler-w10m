package android.graphics.drawable;

import android.animation.ValueAnimator;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.util.SparseIntArray;
import megler.ResInflate;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A state list whose changes are played (an <animated-selector>): its items have ids, and between two of them there may be a transition, a
 * drawable that moves. That one is shown as the state changes and stays, over, until the next change. A change back turns it round, if it
 * may be, where it is; any other change starts from where it was going. (Megler switched straight to the new state's picture: a tick was
 * not drawn, a play button did not turn.)
 */
public class AnimatedStateListDrawable extends StateListDrawable {
    private SparseIntArray mIds = new SparseIntArray();                             /* by child: its item's id */
    private final java.util.ArrayList<Way> mWays = new java.util.ArrayList<>();
    private Passage mPassage;                                                       /* the one that was last shown, playing or over */
    private int mFrom = -1, mTo = -1;                                               /* and the children it is between */

    /* A transition from one item to another, by their ids: the child that shows it, which goes backwards for the way back. */
    private static final class Way {
        final int from, to, child;
        final boolean reversible, back;
        Way(int f, int t, int c, boolean r, boolean b) { from = f; to = t; child = c; reversible = r; back = b; }
    }

    public AnimatedStateListDrawable() { super(); }
    public void addState(int[] states, Drawable d, int id) {
        if (d == null) throw new IllegalArgumentException("Drawable must not be null");
        mIds.put(add(states, d), id);
        onStateChange(getState());
    }
    public <T extends Drawable & Animatable> void addTransition(int fromId, int toId, T transition, boolean reversible) {
        if (transition == null) throw new IllegalArgumentException("Transition drawable must not be null");
        way(fromId, toId, transition, reversible);
    }
    private void way(int from, int to, Drawable d, boolean reversible) {
        int child = add(null, d);
        mWays.add(new Way(from, to, child, reversible, false));
        if (reversible) mWays.add(new Way(to, from, child, true, true));
    }

    @Override protected boolean onStateChange(int[] s) {
        int to = indexFor(s);
        boolean changed = to != getCurrentIndex() && (pass(to) || selectDrawable(to));
        Drawable d = getCurrent();
        return d != null && d.setState(s) || changed;
    }
    /* Shows the transition from the item shown, or gone to, to another; false where there is none, or on a thread without frames (a view made aside). */
    private boolean pass(int to) {
        int from = getCurrentIndex();
        if (mPassage != null) {
            if (to == mTo) return true;
            if (to == mFrom && mPassage.canTurn()) {
                mPassage.turn();
                mFrom = mTo;
                mTo = to;
                return true;
            }
            from = mTo;
            mPassage.stop();
        }
        mPassage = null;
        mFrom = mTo = -1;
        int fromId = mIds.get(from), toId = mIds.get(to);
        if (fromId == 0 || toId == 0) return false;
        if (android.os.Looper.myLooper() == null) return false;
        Way way = null;
        for (int i = 0; i < mWays.size() && way == null; i++) if (mWays.get(i).from == fromId && mWays.get(i).to == toId) way = mWays.get(i);
        if (way == null) return false;
        selectDrawable(way.child);
        Drawable d = getCurrent();
        if (d instanceof AnimationDrawable) mPassage = new Frames((AnimationDrawable) d, way);
        else if (d instanceof AnimatedVectorDrawable) mPassage = new Vector((AnimatedVectorDrawable) d, way);
        else if (d instanceof Animatable) mPassage = new Other((Animatable) d, way);
        else return false;
        mPassage.start();
        mFrom = from;
        mTo = to;
        return true;
    }
    @Override public void jumpToCurrentState() {
        super.jumpToCurrentState();
        if (mPassage == null) return;
        mPassage.stop();
        mPassage = null;
        selectDrawable(mTo);
        mFrom = mTo = -1;
    }
    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (mPassage != null && (changed || restart)) { if (visible) mPassage.start(); else jumpToCurrentState(); }
        return changed;
    }

    /* A transition played by what its drawable is, forwards or backwards. */
    private abstract static class Passage {
        final Way way;
        boolean back;
        Passage(Way w) { way = w; back = w.back; }
        abstract void start();
        abstract void stop();
        boolean canTurn() { return false; }
        /** Goes the other way: from where it is, or if it is over from there. */
        void turn() { back = !back; start(); }
    }
    private static final class Other extends Passage {
        private final Animatable mOf;
        Other(Animatable of, Way way) { super(way); mOf = of; }
        @Override void start() { mOf.start(); }
        @Override void stop() { mOf.stop(); }
    }
    private static final class Vector extends Passage {
        private final AnimatedVectorDrawable mOf;
        Vector(AnimatedVectorDrawable of, Way way) { super(way); mOf = of; }
        @Override boolean canTurn() { return way.reversible && mOf.canReverse(); }
        @Override void start() { if (back) mOf.reverse(); else mOf.start(); }
        @Override void stop() { mOf.stop(); }
    }
    /* A frame animation, each frame for its time. */
    private static final class Frames extends Passage {
        private final ValueAnimator mTime;
        Frames(final AnimationDrawable of, Way way) {
            super(way);
            int all = (int) of.getTotalDuration();
            mTime = ValueAnimator.ofInt(0, all);
            mTime.setDuration(all);
            mTime.setInterpolator(null);
            mTime.addUpdateListener(a -> {
                int ms = (Integer) a.getAnimatedValue(), i = 0;
                while (i < of.getNumberOfFrames() - 1 && ms >= of.getDuration(i)) ms -= of.getDuration(i++);
                of.selectDrawable(i);
            });
        }
        @Override boolean canTurn() { return way.reversible; }
        @Override void start() { mTime.cancel(); if (back) mTime.reverse(); else mTime.start(); }
        @Override void turn() { if (mTime.isStarted()) { back = !back; mTime.reverse(); } else super.turn(); }
        @Override void stop() { mTime.cancel(); }
    }

    /* A copy (DrawableContainer's constant state) is one of these, with the same ids and transitions between its children. */
    @Override DrawableContainer meglerNewEmpty() {
        AnimatedStateListDrawable c = new AnimatedStateListDrawable();
        c.mIds = mIds.clone();
        c.mWays.addAll(mWays);
        return c;
    }
    @Override void meglerElement(String name, Resources r, XmlPullParser p, AttributeSet set, Resources.Theme t) throws XmlPullParserException, java.io.IOException {
        if ("item".equals(name)) {
            int[] states = ResInflate.stateSpec(set);
            TypedArray a = obtainAttributes(r, t, set, android.R.styleable.AnimatedStateListDrawableItem);
            int id = a.getResourceId(android.R.styleable.AnimatedStateListDrawableItem_id, 0);
            Drawable d = a.getDrawable(android.R.styleable.AnimatedStateListDrawableItem_drawable);
            a.recycle();
            mIds.put(add(states, ResInflate.item(r, p, t, d)), id);
        } else if ("transition".equals(name)) {
            TypedArray a = obtainAttributes(r, t, set, android.R.styleable.AnimatedStateListDrawableTransition);
            int from = a.getResourceId(android.R.styleable.AnimatedStateListDrawableTransition_fromId, 0), to = a.getResourceId(android.R.styleable.AnimatedStateListDrawableTransition_toId, 0);
            boolean reversible = a.getBoolean(android.R.styleable.AnimatedStateListDrawableTransition_reversible, false);
            Drawable d = a.getDrawable(android.R.styleable.AnimatedStateListDrawableTransition_drawable);
            a.recycle();
            way(from, to, ResInflate.item(r, p, t, d), reversible);
        }
    }
}

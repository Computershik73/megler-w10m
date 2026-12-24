package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.*;
import android.os.SystemClock;

/**
 * A drawable that shows one of its children at a time: the base of state lists, level lists and frame animations. As Android's, what it is
 * told -- state, level, bounds, visibility, and alpha, colour filter and tint if it was told any -- goes to the child it shows, and to
 * another as that one comes; so a child keeps an alpha or a tint of its own as long as the container has none. Where a duration is set the
 * new child comes in as the old one goes out -- if there is a view that asks for its frames: on Android a picture that comes in before it
 * has one is not seen until something changes it. (Changes were at once, every child was given the container's alpha, full or not, and a
 * tint went only to the children there were.)
 */
public class DrawableContainer extends Drawable implements Drawable.Callback {
    final java.util.ArrayList<Drawable> mChildren = new java.util.ArrayList<>();
    private int mCurIndex = -1;
    private Drawable mCurrent, mLast;               /* mLast: the one that goes out */
    private int mEnterFade, mExitFade;
    private long mEnterEnd, mExitEnd;               /* when the fades are over, by the uptime; 0 for none */
    private Runnable mFade;
    private int mAlpha = 255;
    private boolean mHasAlpha, mHasFilter, mHasTint, mHasTintMode, mDither = true, mAutoMirrored;
    private boolean mConstantSize, mVariablePadding, mBringing;
    private Rect mHotspotBounds;

    public int addChild(Drawable d) {
        mChildren.add(d);
        if (d != null) {
            d.mutate();
            d.setVisible(false, true);
            d.setCallback(this);
        }
        return mChildren.size() - 1;
    }
    public void setEnterFadeDuration(int ms) { mEnterFade = ms; }
    public void setExitFadeDuration(int ms) { mExitFade = ms; }

    public boolean selectDrawable(int i) {
        if (i == mCurIndex) return false;
        boolean fades = (mEnterFade > 0 || mExitFade > 0) && getCallback() != null, comes = fades && mEnterFade > 0;
        long now = fades ? SystemClock.uptimeMillis() : 0;
        if (fades && mExitFade > 0) {
            if (mLast != null) mLast.setVisible(false, false);
            mLast = mCurrent;
            mExitEnd = mLast != null ? now + mExitFade : 0;
        } else {
            if (mCurrent != null) mCurrent.setVisible(false, false);
            if (mLast != null && !fades) {                              /* it was going out for a view that it has no more */
                mLast.setVisible(false, false);
                mLast = null;
                mExitEnd = 0;
            }
        }
        if (i >= 0 && i < mChildren.size()) {
            mCurrent = mChildren.get(i);
            mCurIndex = i;
            mEnterEnd = comes && mCurrent != null ? now + mEnterFade : 0;
            if (mCurrent != null) bring(mCurrent);
        } else {
            mCurrent = null;
            mCurIndex = -1;
        }
        if (mEnterEnd != 0 || mExitEnd != 0) {
            if (mFade == null) mFade = new Runnable() { @Override public void run() { fade(true); invalidateSelf(); } };
            else unscheduleSelf(mFade);
            fade(true);
        }
        invalidateSelf();
        return true;
    }
    /* A child made ready to be shown; what it says of itself meanwhile is not passed on. */
    private void bring(Drawable d) {
        mBringing = true;
        try {
            if (mEnterEnd == 0 && mHasAlpha) d.setAlpha(mAlpha);
            if (mHasFilter) d.setColorFilter(mColorFilter);
            else {
                if (mHasTint) d.setTintList(mTintList);
                if (mHasTintMode) d.setTintBlendMode(mTintMode);
            }
            d.setVisible(isVisible(), true);
            d.setDither(mDither);
            d.setState(getState());
            d.setLevel(getLevel());
            d.setBounds(getBounds());
            d.setLayoutDirection(getLayoutDirection());
            d.setAutoMirrored(mAutoMirrored);
            if (mHotspotBounds != null) d.setHotspotBounds(mHotspotBounds.left, mHotspotBounds.top, mHotspotBounds.right, mHotspotBounds.bottom);
        } finally {
            mBringing = false;
        }
    }
    /* The fades' alphas for this moment, and the next moment asked for as long as one goes on. */
    private void fade(boolean again) {
        mHasAlpha = true;
        long now = SystemClock.uptimeMillis();
        boolean going = false;
        if (mCurrent == null) mEnterEnd = 0;
        else if (mEnterEnd != 0) {
            if (mEnterEnd <= now) {
                mCurrent.setAlpha(mAlpha);
                mEnterEnd = 0;
            } else {
                mCurrent.setAlpha((255 - left(mEnterEnd - now, mEnterFade)) * mAlpha / 255);
                going = true;
            }
        }
        if (mLast == null) mExitEnd = 0;
        else if (mExitEnd != 0) {
            if (mExitEnd <= now) {
                mLast.setVisible(false, false);
                mLast = null;
                mExitEnd = 0;
            } else {
                mLast.setAlpha(left(mExitEnd - now, mExitFade) * mAlpha / 255);
                going = true;
            }
        }
        if (again && going) scheduleSelf(mFade, now + 1000 / 60);
    }
    private static int left(long ms, int of) { return of > 0 ? (int) Math.min(255, ms * 255 / of) : 0; }
    @Override public void jumpToCurrentState() {
        boolean changed = mLast != null || mExitEnd != 0 || mEnterEnd != 0;
        if (mLast != null) mLast.jumpToCurrentState();
        mLast = null;
        if (mCurrent != null) {
            mCurrent.jumpToCurrentState();
            if (mHasAlpha) mCurrent.setAlpha(mAlpha);
        }
        mExitEnd = mEnterEnd = 0;
        if (changed) invalidateSelf();
    }

    @Override public Drawable getCurrent() { return mCurrent; }
    public int getCurrentIndex() { return mCurIndex; }
    public void setCurrentIndex(int i) { selectDrawable(i); }
    @Override public void draw(Canvas c) {
        if (mCurrent != null) mCurrent.draw(c);
        if (mLast != null) mLast.draw(c);
    }
    @Override protected void onBoundsChange(Rect b) {
        if (mLast != null) mLast.setBounds(b);
        if (mCurrent != null) mCurrent.setBounds(b);
    }
    /* A state or a level: for the one that goes out while there is one, for the one shown else. */
    private Drawable changing() { return mLast != null ? mLast : mCurrent; }
    @Override protected boolean onLevelChange(int l) { Drawable d = changing(); return d != null && d.setLevel(l); }
    @Override protected boolean onStateChange(int[] s) { Drawable d = changing(); return d != null && d.setState(s); }
    @Override public boolean isStateful() {
        if (mTintList != null && mTintList.isStateful()) return true;
        for (int i = 0; i < mChildren.size(); i++) { Drawable d = mChildren.get(i); if (d != null && d.isStateful()) return true; }
        return false;
    }
    @Override public boolean hasFocusStateSpecified() { Drawable d = mCurrent != null ? mCurrent : mLast; return d != null && d.hasFocusStateSpecified(); }
    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (mLast != null) mLast.setVisible(visible, restart);
        if (mCurrent != null) mCurrent.setVisible(visible, restart);
        return changed;
    }

    @Override public void setAlpha(int a) {
        if (mHasAlpha && mAlpha == a) return;
        mHasAlpha = true;
        mAlpha = a;
        if (mCurrent == null) return;
        if (mEnterEnd == 0) mCurrent.setAlpha(a); else fade(false);
    }
    @Override public int getAlpha() { return mAlpha; }
    @Override public void setColorFilter(ColorFilter f) {
        mHasFilter = true;
        if (mColorFilter == f) return;
        mColorFilter = f;
        if (mCurrent != null) mCurrent.setColorFilter(f);
    }
    @Override public void setTintList(ColorStateList t) {
        mHasTint = true;
        if (mTintList == t) return;
        mTintList = t;
        if (mCurrent != null) mCurrent.setTintList(t);
    }
    @Override public void setTintBlendMode(BlendMode m) {
        if (mHasTintMode && mTintMode == m) return;
        mHasTintMode = true;
        mTintMode = m;
        if (mCurrent != null) mCurrent.setTintBlendMode(m);
    }
    @Override public void setDither(boolean d) {
        if (mDither == d) return;
        mDither = d;
        if (mCurrent != null) mCurrent.setDither(d);
    }
    @Override public void setAutoMirrored(boolean m) {
        if (mAutoMirrored == m) return;
        mAutoMirrored = m;
        if (mCurrent != null) mCurrent.setAutoMirrored(m);
    }
    @Override public boolean isAutoMirrored() { return mAutoMirrored; }
    @Override public boolean onLayoutDirectionChanged(int direction) {
        boolean changed = false;
        for (int i = 0; i < mChildren.size(); i++) {
            Drawable d = mChildren.get(i);
            if (d != null && d.setLayoutDirection(direction) && i == mCurIndex) changed = true;
        }
        return changed;
    }
    @Override public void setHotspot(float x, float y) { if (mCurrent != null) mCurrent.setHotspot(x, y); }
    @Override public void setHotspotBounds(int l, int t, int r, int b) {
        if (mHotspotBounds == null) mHotspotBounds = new Rect(l, t, r, b); else mHotspotBounds.set(l, t, r, b);
        if (mCurrent != null) mCurrent.setHotspotBounds(l, t, r, b);
    }
    @Override public void getHotspotBounds(Rect out) { if (mHotspotBounds != null) out.set(mHotspotBounds); else super.getHotspotBounds(out); }

    /* The size: the one shown's, or where it is constant the largest there is. */
    private static final int WIDTH = 0, HEIGHT = 1, MIN_WIDTH = 2, MIN_HEIGHT = 3;
    private static int size(Drawable d, int which) {
        switch (which) {
        case WIDTH: return d.getIntrinsicWidth();
        case HEIGHT: return d.getIntrinsicHeight();
        case MIN_WIDTH: return d.getMinimumWidth();
        default: return d.getMinimumHeight();
        }
    }
    private int largest(int which) {
        int n = which < MIN_WIDTH ? -1 : 0;
        for (int i = 0; i < mChildren.size(); i++) { Drawable d = mChildren.get(i); if (d != null) n = Math.max(n, size(d, which)); }
        return n;
    }
    private int size(int which) { return mConstantSize ? largest(which) : mCurrent != null ? size(mCurrent, which) : which < MIN_WIDTH ? -1 : 0; }
    @Override public int getIntrinsicWidth() { return size(WIDTH); }
    @Override public int getIntrinsicHeight() { return size(HEIGHT); }
    @Override public int getMinimumWidth() { return size(MIN_WIDTH); }
    @Override public int getMinimumHeight() { return size(MIN_HEIGHT); }
    /* The largest of all children's paddings, so that a button's text stays where it is as it is pressed; null for none, or where each has its own. */
    private Rect constantPadding() {
        if (mVariablePadding) return null;
        Rect all = null, one = new Rect();
        for (int i = 0; i < mChildren.size(); i++) {
            Drawable d = mChildren.get(i);
            if (d == null || !d.getPadding(one)) continue;
            if (all == null) all = new Rect();
            all.set(Math.max(all.left, one.left), Math.max(all.top, one.top), Math.max(all.right, one.right), Math.max(all.bottom, one.bottom));
        }
        return all;
    }
    @Override public boolean getPadding(Rect p) {
        Rect all = constantPadding();
        boolean any;
        if (all != null) {
            p.set(all);
            any = (all.left | all.top | all.right | all.bottom) != 0;
        } else any = mCurrent != null ? mCurrent.getPadding(p) : super.getPadding(p);
        if (mAutoMirrored && getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL) p.set(p.right, p.top, p.left, p.bottom);
        return any;
    }
    @Override public Insets getOpticalInsets() { return mCurrent != null ? mCurrent.getOpticalInsets() : Insets.NONE; }
    @Override public void getOutline(Outline o) { if (mCurrent != null) mCurrent.getOutline(o); }
    @Override public int getOpacity() { return mCurrent == null || !mCurrent.isVisible() ? PixelFormat.TRANSPARENT : opacity(); }
    private int opacity() {
        int n = mChildren.size(), op = n > 0 && mChildren.get(0) != null ? mChildren.get(0).getOpacity() : PixelFormat.TRANSPARENT;
        for (int i = 1; i < n; i++) if (mChildren.get(i) != null) op = resolveOpacity(op, mChildren.get(i).getOpacity());
        return op;
    }

    private Callback told(Drawable who) { return who == mCurrent && who != null ? getCallback() : null; }
    @Override public void invalidateDrawable(Drawable who) { Callback c = mBringing ? null : told(who); if (c != null) c.invalidateDrawable(this); }
    @Override public void scheduleDrawable(Drawable who, Runnable what, long when) { Callback c = told(who); if (c != null) c.scheduleDrawable(this, what, when); }
    @Override public void unscheduleDrawable(Drawable who, Runnable what) { Callback c = told(who); if (c != null) c.unscheduleDrawable(this, what); }

    /* What an XML says of a container of any kind (attributes in the order the state lists' have them). */
    final void meglerRead(boolean visible, boolean variablePadding, boolean constantSize, int enterFade, int exitFade, boolean dither, boolean autoMirrored) {
        super.setVisible(visible, false);
        mVariablePadding = variablePadding;
        mConstantSize = constantSize;
        mEnterFade = enterFade;
        mExitFade = exitFade;
        mDither = dither;
        mAutoMirrored = autoMirrored;
    }

    /*
     * The container's constant state: Android's DrawableContainerState over its children as they are, for an app that reads
     * them through it -- Spotify's SecondaryButtonView takes its selector's children so (getChildren), and ended on the null
     * the base Drawable's getConstantState() gave -- and for a copy (newDrawable): a container of the same kind with each
     * child's own copy, or the child itself where it has no constant state, as Android's copy shares such a child. Android's
     * container has none where a child has none (canConstantState); this one has one whatever its children are, since
     * several of Megler's drawables have no constant state where Android's have.
     */
    private ContainerState mMeglerState;
    @Override public ConstantState getConstantState() {
        if (mMeglerState == null) mMeglerState = new ContainerState(this);
        return mMeglerState;
    }
    /** A new empty container of this one's kind, for a copy: its children are added by meglerAddCopy. */
    DrawableContainer meglerNewEmpty() { return new DrawableContainer(); }
    /** The copy of child `i` added to the copy `to`, as this kind of container adds one (with its state set, its levels, its duration). */
    void meglerAddCopy(DrawableContainer to, int i, Drawable child) { to.addChild(child); }
    /** A copy that has its children: it shows the one for its state, its level or its beginning. */
    void meglerCopied() {}
    final DrawableContainer meglerCopy(Resources res) {
        DrawableContainer c = meglerNewEmpty();
        for (int i = 0; i < mChildren.size(); i++) {
            Drawable d = mChildren.get(i);
            ConstantState s = d != null ? d.getConstantState() : null;
            meglerAddCopy(c, i, s != null ? s.newDrawable(res) : d);
        }
        c.mEnterFade = mEnterFade;
        c.mExitFade = mExitFade;
        c.mConstantSize = mConstantSize;
        c.mVariablePadding = mVariablePadding;
        c.mDither = mDither;
        c.mAutoMirrored = mAutoMirrored;
        c.mHasFilter = mHasFilter;
        c.mColorFilter = mColorFilter;
        c.mHasTint = mHasTint;
        c.mTintList = mTintList;
        c.mHasTintMode = mHasTintMode;
        c.mTintMode = mTintMode;
        if (mHasAlpha && mAlpha != 255) c.setAlpha(mAlpha);
        c.meglerCopied();
        return c;
    }
    static final class ContainerState extends DrawableContainerState {
        private final DrawableContainer mOwner;
        ContainerState(DrawableContainer owner) { mOwner = owner; }
        @Override public Drawable newDrawable() { return mOwner.meglerCopy(null); }
        @Override public Drawable newDrawable(Resources res) { return mOwner.meglerCopy(res); }
        @Override public int addChild(Drawable d) { return mOwner.addChild(d); }
        @Override public Drawable getChild(int i) { return i >= 0 && i < mOwner.mChildren.size() ? mOwner.mChildren.get(i) : null; }
        @Override public int getChildCount() { return mOwner.mChildren.size(); }
        /*
         * The children in an array as long as Android's DrawableContainerState keeps its own (mDrawables): 10 to begin with,
         * 10 more each time it is full, nulls past the children -- an app that walks it from 0 to getChildCount() inclusive
         * reads a null there on Android: Snapchat's SnapButtonView set its selector's corners so, and ended at its start on
         * "ArrayIndexOutOfBoundsException: length=3; index=3" with an array of the children alone (reports #40, #80, #120, #186).
         */
        @Override public Drawable[] getChildren() {
            int n = mOwner.mChildren.size();
            return mOwner.mChildren.toArray(new Drawable[Math.max(10, (n + 9) / 10 * 10)]);
        }
        @Override public boolean canConstantState() {
            for (Drawable d : mOwner.mChildren) if (d == null || d.getConstantState() == null) return false;
            return true;
        }
        @Override public boolean isStateful() { return mOwner.isStateful(); }
        @Override public int getOpacity() { return mOwner.opacity(); }
        @Override public int getEnterFadeDuration() { return mOwner.mEnterFade; }
        @Override public int getExitFadeDuration() { return mOwner.mExitFade; }
        @Override public void setEnterFadeDuration(int ms) { mOwner.mEnterFade = ms; }
        @Override public void setExitFadeDuration(int ms) { mOwner.mExitFade = ms; }
        @Override public boolean isConstantSize() { return mOwner.mConstantSize; }
        @Override public void setConstantSize(boolean constant) { mOwner.mConstantSize = constant; }
        @Override public void setVariablePadding(boolean variable) { mOwner.mVariablePadding = variable; }
        @Override public Rect getConstantPadding() { return mOwner.constantPadding(); }
        @Override public int getConstantWidth() { return mOwner.largest(WIDTH); }
        @Override public int getConstantHeight() { return mOwner.largest(HEIGHT); }
        @Override public int getConstantMinimumWidth() { return mOwner.largest(MIN_WIDTH); }
        @Override public int getConstantMinimumHeight() { return mOwner.largest(MIN_HEIGHT); }
    }
    // ---- generated by tools/compat/genstubs.py: signatures only
    public static abstract class DrawableContainerState extends android.graphics.drawable.Drawable.ConstantState {
        protected DrawableContainerState() { super(); }
        // ---- generated by tools/compat/fillmembers.py (DrawableContainerState): the platform's members this class does not write (signatures only)
        private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
        protected DrawableContainerState(android.graphics.drawable.DrawableContainer.DrawableContainerState p0, android.graphics.drawable.DrawableContainer p1, android.content.res.Resources p2) { this(); }
        public int addChild(android.graphics.drawable.Drawable p0) { return 0; }
        public boolean canConstantState() { return false; }
        protected void computeConstantSize() {}
        public android.graphics.drawable.Drawable getChild(int p0) { return null; }
        public int getChildCount() { return 0; }
        public android.graphics.drawable.Drawable[] getChildren() { return null; }
        public int getConstantHeight() { return 0; }
        public int getConstantMinimumHeight() { return 0; }
        public int getConstantMinimumWidth() { return 0; }
        public android.graphics.Rect getConstantPadding() { return null; }
        public int getConstantWidth() { return 0; }
        public int getEnterFadeDuration() { return (megler.Fill.get(meglerFill, "EnterFadeDuration") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "EnterFadeDuration") : 0); }
        public int getExitFadeDuration() { return (megler.Fill.get(meglerFill, "ExitFadeDuration") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "ExitFadeDuration") : 0); }
        public int getOpacity() { return 0; }
        public void growArray(int p0, int p1) {}
        public boolean isConstantSize() { return (megler.Fill.get(meglerFill, "ConstantSize") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "ConstantSize") : false); }
        public boolean isStateful() { return false; }
        public void setConstantSize(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "ConstantSize", Boolean.valueOf(p0)); }
        public void setEnterFadeDuration(int p0) { meglerFill = megler.Fill.put(meglerFill, "EnterFadeDuration", Integer.valueOf(p0)); }
        public void setExitFadeDuration(int p0) { meglerFill = megler.Fill.put(meglerFill, "ExitFadeDuration", Integer.valueOf(p0)); }
        public void setVariablePadding(boolean p0) {}
        // ---- end of generated members (DrawableContainerState)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected void updateDensity(android.content.res.Resources p0) {}
    // ---- end of generated members
}

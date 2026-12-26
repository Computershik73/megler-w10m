package android.graphics.drawable;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.util.StateSet;
import megler.ResInflate;
import megler.S;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/** A picture for each state of a view: the first whose states match is shown (a <selector>). */
public class StateListDrawable extends DrawableContainer {
    private final java.util.ArrayList<int[]> mSets = new java.util.ArrayList<>();       /* by child; null for one that is no state's */
    public StateListDrawable() {}
    public void addState(int[] set, Drawable d) {
        if (d == null) return;
        add(set, d);
        onStateChange(getState());
    }
    /* A child with its states, or null for one that is no state's; what is shown stays. */
    final int add(int[] set, Drawable d) {
        int i = addChild(d);
        while (mSets.size() < i) mSets.add(null);
        mSets.add(set);
        return i;
    }
    public int getStateCount() { return mChildren.size(); }
    public int[] getStateSet(int i) { return i < mSets.size() ? mSets.get(i) : null; }
    public Drawable getStateDrawable(int i) { return mChildren.get(i); }
    public int findStateDrawableIndex(int[] s) {
        for (int i = 0; i < mSets.size(); i++) if (mSets.get(i) != null && StateSet.stateSetMatches(mSets.get(i), s)) return i;
        return -1;
    }
    /* The one to show for a state: the first that matches, else the one for no state. */
    final int indexFor(int[] s) { int i = findStateDrawableIndex(s); return i >= 0 ? i : findStateDrawableIndex(StateSet.WILD_CARD); }
    @Override protected boolean onStateChange(int[] s) {
        boolean changed = super.onStateChange(s);
        return selectDrawable(indexFor(s)) || changed;
    }
    @Override public boolean isStateful() { return true; }
    @Override public boolean hasFocusStateSpecified() {
        for (int[] set : mSets) if (set != null) for (int state : set) if (Math.abs(state) == android.R.attr.state_focused) return true;
        return false;
    }

    /* A copy (DrawableContainer's constant state): a StateListDrawable with the same state sets, as Android's StateListState makes. */
    @Override DrawableContainer meglerNewEmpty() { return new StateListDrawable(); }
    @Override void meglerAddCopy(DrawableContainer to, int i, Drawable child) { ((StateListDrawable) to).add(getStateSet(i), child); }
    @Override void meglerCopied() { onStateChange(getState()); }

    @Override public void inflate(Resources r, XmlPullParser p, AttributeSet set, Resources.Theme t) throws XmlPullParserException, java.io.IOException {
        TypedArray a = obtainAttributes(r, t, set, S.StateListDrawable);
        meglerRead(a.getBoolean(S.StateListDrawable_visible, true), a.getBoolean(S.StateListDrawable_variablePadding, false), a.getBoolean(S.StateListDrawable_constantSize, false),
            a.getInt(S.StateListDrawable_enterFadeDuration, 0), a.getInt(S.StateListDrawable_exitFadeDuration, 0), a.getBoolean(S.StateListDrawable_dither, true),
            a.getBoolean(S.StateListDrawable_autoMirrored, false));
        a.recycle();
        int depth = p.getDepth() + 1, type;
        while ((type = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || type != XmlPullParser.END_TAG))
            if (type == XmlPullParser.START_TAG && p.getDepth() == depth) meglerElement(p.getName(), r, p, set, t);
        onStateChange(getState());
    }
    /* One element of the <selector>. */
    void meglerElement(String name, Resources r, XmlPullParser p, AttributeSet set, Resources.Theme t) throws XmlPullParserException, java.io.IOException {
        if (!"item".equals(name)) return;
        int[] states = ResInflate.stateSpec(set);
        TypedArray a = obtainAttributes(r, t, set, S.StateListDrawableItem);
        Drawable d = a.getDrawable(S.StateListDrawableItem_drawable);
        a.recycle();
        add(states, ResInflate.item(r, p, t, d));
    }
}

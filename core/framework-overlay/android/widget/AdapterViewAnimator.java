package android.widget;

import android.animation.Animator;
import android.animation.AnimatorInflater;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.res.TypedArray;
import android.database.DataSetObserver;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * Megler: one item of an adapter at a time, the next coming in as the one before goes out, each by an animation of the app's or a fade, as Android's
 * (AdapterViewFlipper's and StackView's ground). Android keeps the neighbours of the item that is shown as well, for StackView to stack; here there is the shown one,
 * and those still on their way out.
 */
public abstract class AdapterViewAnimator extends AdapterView<Adapter> implements RemoteViewsAdapter.RemoteAdapterConnectionCallback, Advanceable {
    private static final int FADE_MS = 200;
    int mWhichChild;
    boolean mLoopViews = true, mAnimateFirstTime = true;
    private boolean mFirstTime = true;
    private Adapter mAdapter;
    private DataSetObserver mObserver;
    private View mShown;
    private ObjectAnimator mIn, mOut;
    public AdapterViewAnimator(Context c) { this(c, null); }
    public AdapterViewAnimator(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public AdapterViewAnimator(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public AdapterViewAnimator(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        final TypedArray a = c.obtainStyledAttributes(attrs, android.R.styleable.AdapterViewAnimator, defStyleAttr, defStyleRes);
        final int in = a.getResourceId(android.R.styleable.AdapterViewAnimator_inAnimation, 0), out = a.getResourceId(android.R.styleable.AdapterViewAnimator_outAnimation, 0);
        if (in > 0) setInAnimation(c, in);
        else setInAnimation(fade(0, 1));
        if (out > 0) setOutAnimation(c, out);
        else setOutAnimation(fade(1, 0));
        setAnimateFirstView(a.getBoolean(android.R.styleable.AdapterViewAnimator_animateFirstView, true));
        mLoopViews = a.getBoolean(android.R.styleable.AdapterViewAnimator_loopViews, false);
        a.recycle();
    }
    private static ObjectAnimator fade(float from, float to) {
        final ObjectAnimator a = ObjectAnimator.ofFloat(null, "alpha", from, to);
        a.setDuration(FADE_MS);
        return a;
    }
    @Override public Adapter getAdapter() { return mAdapter; }
    @Override public void setAdapter(Adapter adapter) {
        if (mAdapter != null && mObserver != null) mAdapter.unregisterDataSetObserver(mObserver);
        mAdapter = adapter;
        checkFocus();
        if (adapter != null) {
            mObserver = new DataSetObserver() {
                @Override public void onChanged() { dataChanged(); }
                @Override public void onInvalidated() { dataChanged(); }
            };
            adapter.registerDataSetObserver(mObserver);
            mItemCount = adapter.getCount();
        } else {
            mItemCount = 0;
        }
        setFocusable(true);
        mWhichChild = 0;
        show(false);
    }
    private void dataChanged() {
        mOldItemCount = mItemCount;
        mItemCount = mAdapter == null ? 0 : mAdapter.getCount();
        checkFocus();
        if (mWhichChild >= mItemCount) mWhichChild = Math.max(0, mItemCount - 1);
        show(false);
    }
    public void setDisplayedChild(int which) { setDisplayedChild(which, true); }
    private void setDisplayedChild(int which, boolean animate) {
        if (mAdapter == null) return;
        final int n = mItemCount;
        if (which >= n) which = mLoopViews ? 0 : n - 1;
        else if (which < 0) which = mLoopViews ? n - 1 : 0;
        if (which == mWhichChild && mShown != null) return;
        mWhichChild = which;
        final boolean focus = getFocusedChild() != null;
        show(animate);
        if (focus) requestFocus(FOCUS_FORWARD);
    }
    /* The item that is to be shown made and brought in, the one that was sent out. */
    private void show(boolean animate) {
        final View was = mShown;
        View now = null;
        if (mAdapter != null && mItemCount > 0 && mWhichChild >= 0) {
            now = mAdapter.getView(mWhichChild, null, this);
            if (now != null) {
                ViewGroup.LayoutParams p = now.getLayoutParams();
                if (p == null) p = generateDefaultLayoutParams();
                addViewInLayout(now, -1, p, true);
            }
        }
        mShown = now;
        mSelectedPosition = mNextSelectedPosition = now == null ? INVALID_POSITION : mWhichChild;
        if (was != null && was != now) {
            if (animate && mOut != null && isShown()) {
                final ObjectAnimator out = mOut.clone();
                out.setTarget(was);
                out.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator a) { remove(was); } });
                out.start();
            } else {
                remove(was);
            }
        }
        if (now != null && mIn != null && isShown() && (mFirstTime ? mAnimateFirstTime : animate)) {
            final ObjectAnimator in = mIn.clone();
            in.setTarget(now);
            in.start();
        }
        if (now != null) mFirstTime = false;
        requestLayout();
        invalidate();
    }
    private void remove(View v) { if (v.getParent() == this) removeViewInLayout(v); }
    @Override protected ViewGroup.LayoutParams generateDefaultLayoutParams() { return new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT); }
    @Override protected void onMeasure(int ws, int hs) {
        final int w = mPaddingLeft + mPaddingRight, h = mPaddingTop + mPaddingBottom;
        int most = 0, tallest = 0;
        for (int i = 0; i < getChildCount(); i++) {
            final View v = getChildAt(i);
            final ViewGroup.LayoutParams p = v.getLayoutParams();
            v.measure(getChildMeasureSpec(ws, w, p.width), getChildMeasureSpec(hs, h, p.height));
            most = Math.max(most, v.getMeasuredWidth());
            tallest = Math.max(tallest, v.getMeasuredHeight());
        }
        setMeasuredDimension(resolveSizeAndState(Math.max(most + w, getSuggestedMinimumWidth()), ws, 0), resolveSizeAndState(Math.max(tallest + h, getSuggestedMinimumHeight()), hs, 0));
    }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            final View v = getChildAt(i);
            v.layout(mPaddingLeft, mPaddingTop, mPaddingLeft + v.getMeasuredWidth(), mPaddingTop + v.getMeasuredHeight());
        }
    }
    public int getDisplayedChild() { return mWhichChild; }
    public void showNext() { setDisplayedChild(mWhichChild + 1); }
    public void showPrevious() { setDisplayedChild(mWhichChild - 1); }
    public View getCurrentView() { return mShown; }
    @Override public View getSelectedView() { return mShown; }
    @Override public void setSelection(int position) { setDisplayedChild(position); }
    public ObjectAnimator getInAnimation() { return mIn; }
    public void setInAnimation(ObjectAnimator a) { mIn = a; }
    public void setInAnimation(Context c, int resource) { setInAnimation((ObjectAnimator) AnimatorInflater.loadAnimator(c, resource)); }
    public ObjectAnimator getOutAnimation() { return mOut; }
    public void setOutAnimation(ObjectAnimator a) { mOut = a; }
    public void setOutAnimation(Context c, int resource) { setOutAnimation((ObjectAnimator) AnimatorInflater.loadAnimator(c, resource)); }
    public void setAnimateFirstView(boolean animate) { mAnimateFirstTime = animate; }
    @Override public int getBaseline() { return mShown != null ? mShown.getBaseline() : super.getBaseline(); }
    @Override public void advance() { showNext(); }
    @Override public void fyiWillBeAdvancedByHostKThx() {}
    @Override public CharSequence getAccessibilityClassName() { return AdapterViewAnimator.class.getName(); }
    /* (An app widget's items from another app: Megler hosts none.) */
    public void setRemoteViewsAdapter(Intent intent) {}
    public void setRemoteViewsAdapter(Intent intent, boolean isAsync) {}
    public Runnable setRemoteViewsAdapterAsync(Intent intent) { return () -> {}; }
    public void setRemoteViewsOnClickHandler(RemoteViews.InteractionHandler handler) {}
    public void deferNotifyDataSetChanged() {}
    public boolean onRemoteAdapterConnected() { return false; }
    public void onRemoteAdapterDisconnected() {}

    static class SavedState extends BaseSavedState {
        final int which;
        SavedState(Parcelable s, int which) { super(s); this.which = which; }
        SavedState(Parcel in) { super(in); which = in.readInt(); }
        @Override public void writeToParcel(Parcel out, int flags) { super.writeToParcel(out, flags); out.writeInt(which); }
        public static final Parcelable.Creator<SavedState> CREATOR = new Parcelable.Creator<SavedState>() {
            @Override public SavedState createFromParcel(Parcel in) { return new SavedState(in); }
            @Override public SavedState[] newArray(int n) { return new SavedState[n]; }
        };
    }
    @Override public Parcelable onSaveInstanceState() { return new SavedState(super.onSaveInstanceState(), mWhichChild); }
    @Override public void onRestoreInstanceState(Parcelable state) {
        if (!(state instanceof SavedState)) { super.onRestoreInstanceState(state); return; }
        super.onRestoreInstanceState(((SavedState) state).getSuperState());
        mWhichChild = ((SavedState) state).which;
        if (mAdapter == null) return;
        if (mWhichChild >= mItemCount) mWhichChild = Math.max(0, mItemCount - 1);
        show(false);
    }
}

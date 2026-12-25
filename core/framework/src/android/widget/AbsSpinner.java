package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

public abstract class AbsSpinner extends AdapterView<SpinnerAdapter> {
    SpinnerAdapter mAdapter;
    private AdapterDataSetObserver mObserver;
    public AbsSpinner(Context c) { this(c, null); }
    public AbsSpinner(Context c, AttributeSet a) { this(c, a, 0); }
    public AbsSpinner(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public AbsSpinner(Context c, AttributeSet a, int s, int r) {
        super(c, a, s, r);
        setFocusable(true);
        setWillNotDraw(false);
        /*
         * android:entries, as Android's AbsSpinner reads it: an adapter of those texts in the platform's spinner items, the
         * first selected. A spinner a layout gave its items so had none and nothing selected: the type of Android's Settings'
         * VPN dialog was blank, and its Save, which asks the type's position, could not be pressed.
         */
        TypedArray t = c.obtainStyledAttributes(a, new int[] { android.R.attr.entries }, s, r);
        CharSequence[] entries = t.getTextArray(0);
        t.recycle();
        if (entries != null) {
            ArrayAdapter<CharSequence> adapter = new ArrayAdapter<>(c, android.R.layout.simple_spinner_item, entries);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            setAdapter(adapter);
        }
    }
    @Override public SpinnerAdapter getAdapter() { return mAdapter; }
    @Override public void setAdapter(SpinnerAdapter adapter) {
        if (mAdapter != null && mObserver != null) mAdapter.unregisterDataSetObserver(mObserver);
        mAdapter = adapter;
        mOldSelectedPosition = INVALID_POSITION; mOldSelectedRowId = INVALID_ROW_ID; mOldItemCount = mItemCount;
        if (adapter != null) {
            mItemCount = adapter.getCount();
            mObserver = new AdapterDataSetObserver();
            adapter.registerDataSetObserver(mObserver);
            int position = mItemCount > 0 ? 0 : INVALID_POSITION;
            setSelectedPositionInt(position); setNextSelectedPositionInt(position);
            if (mItemCount == 0) checkSelectionChanged();
        } else { mItemCount = 0; setSelectedPositionInt(INVALID_POSITION); setNextSelectedPositionInt(INVALID_POSITION); checkSelectionChanged(); }
        mDataChanged = true;
        requestLayout();
    }
    @Override public void setSelection(int position) { setSelection(position, false); }
    public void setSelection(int position, boolean animate) {
        if (position < 0 || position >= mItemCount) return;
        setNextSelectedPositionInt(position);
        setSelectedPositionInt(position);
        requestLayout(); invalidate();
        post(this::checkSelectionChanged);
    }
    /* What is chosen is kept with the page's state: the row of that number, wherever it is then. */
    static class SavedState extends BaseSavedState {
        long selectedId;
        int position;
        SavedState(Parcelable s) { super(s); }
        SavedState(Parcel in) { super(in); selectedId = in.readLong(); position = in.readInt(); }
        @Override public void writeToParcel(Parcel out, int flags) { super.writeToParcel(out, flags); out.writeLong(selectedId); out.writeInt(position); }
        public static final Parcelable.Creator<SavedState> CREATOR = new Parcelable.Creator<SavedState>() {
            @Override public SavedState createFromParcel(Parcel in) { return new SavedState(in); }
            @Override public SavedState[] newArray(int n) { return new SavedState[n]; }
        };
    }
    @Override public Parcelable onSaveInstanceState() {
        final SavedState s = new SavedState(super.onSaveInstanceState());
        s.selectedId = getSelectedItemId();
        s.position = s.selectedId >= 0 ? getSelectedItemPosition() : INVALID_POSITION;
        return s;
    }
    @Override public void onRestoreInstanceState(Parcelable state) {
        if (!(state instanceof SavedState)) { super.onRestoreInstanceState(state); return; }
        final SavedState s = (SavedState) state;
        super.onRestoreInstanceState(s.getSuperState());
        if (s.selectedId < 0 || mAdapter == null) return;
        /* (There, or as near to it as it is now.) */
        for (int by = 0; by < Math.max(mItemCount, s.position + 1); by++) {
            if (s.position + by < mItemCount && mAdapter.getItemId(s.position + by) == s.selectedId) { setSelection(s.position + by); return; }
            if (s.position - by >= 0 && s.position - by < mItemCount && mAdapter.getItemId(s.position - by) == s.selectedId) { setSelection(s.position - by); return; }
        }
    }
    @Override protected ViewGroup.LayoutParams generateDefaultLayoutParams() { return new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    @Override public View getSelectedView() { return getChildCount() > 0 ? getChildAt(0) : null; }
    @Override public int getCount() { return mItemCount; }
    public int pointToPosition(int x, int y) { return mSelectedPosition; }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public android.view.autofill.AutofillValue getAutofillValue() { return null; }
    // ---- end of generated members
}

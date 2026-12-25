package android.widget;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.AttributeSet;
import android.view.*;

/**
 * One of a list's rows, and the list over it when it is touched, as Android 14's: the popup of its style, over the spinner or under it as the style has it, and
 * as wide as the widest row; or a dialog. (Without a background of its own it drew an arrow, beside the app's; its popup had no offsets, and the theme of
 * popupTheme was not used.)
 */
public class Spinner extends AbsSpinner implements DialogInterface.OnClickListener {
    public static final int MODE_DIALOG = 0, MODE_DROPDOWN = 1;
    private final Context mPopupContext;
    private int mDropDownWidth, mGravity;
    private boolean mPalesChildren;
    private ListPopupWindow mPopup; // null: a dialog
    private DropDownAdapter mDropped;
    private AlertDialog mDialog;
    private CharSequence mPrompt;
    private View mSelectedView;
    private final Rect mTmp = new Rect();
    private final ViewTreeObserver.OnGlobalLayoutListener mFollows = this::follow;

    public Spinner(Context c) { this(c, null); }
    public Spinner(Context c, int mode) { this(c, null, android.R.attr.spinnerStyle, mode); }
    public Spinner(Context c, AttributeSet a) { this(c, a, android.R.attr.spinnerStyle); }
    public Spinner(Context c, AttributeSet a, int s) { this(c, a, s, 0, -1); }
    public Spinner(Context c, AttributeSet a, int s, int mode) { this(c, a, s, 0, mode); }
    public Spinner(Context c, AttributeSet a, int s, int r, int mode) { this(c, a, s, r, mode, null); }
    public Spinner(Context c, AttributeSet attrs, int s, int r, int mode, Resources.Theme popupTheme) {
        super(c, attrs, s, r);
        final TypedArray a = c.obtainStyledAttributes(attrs, megler.S.Spinner, s, r);
        /* (Its gravity, the theme of its popup, and whether its row is pale with it: disableChildrenWhenDisabled, the framework's own.) */
        final TypedArray b = c.obtainStyledAttributes(attrs, new int[] { android.R.attr.gravity, android.R.attr.popupTheme, 0x01110027 }, s, r);
        mGravity = b.getInt(0, Gravity.CENTER);
        final int theme = b.getResourceId(1, 0);
        mPalesChildren = b.getBoolean(2, false);
        b.recycle();
        mPopupContext = popupTheme != null ? new ContextThemeWrapper(c, popupTheme) : theme != 0 ? new ContextThemeWrapper(c, theme) : c;
        if (mode == -1) mode = a.getInt(megler.S.Spinner_spinnerMode, MODE_DIALOG);
        mPrompt = a.getText(megler.S.Spinner_prompt);
        a.recycle();
        if (mode == MODE_DROPDOWN) {
            final TypedArray p = mPopupContext.obtainStyledAttributes(attrs, megler.S.Spinner, s, r);
            mDropDownWidth = p.getLayoutDimension(megler.S.Spinner_dropDownWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            mPopup = new ListPopupWindow(mPopupContext, attrs, s, r);
            try { final Drawable d = p.getDrawable(megler.S.Spinner_popupBackground); if (d != null) mPopup.setBackgroundDrawable(d); } catch (RuntimeException e) {}
            p.recycle();
            final TypedArray q = mPopupContext.obtainStyledAttributes(attrs, new int[] { android.R.attr.dropDownSelector }, s, r);
            try { final Drawable d = q.getDrawable(0); if (d != null) mPopup.setListSelector(d); } catch (RuntimeException e) {}
            q.recycle();
            /* (The rows a layout gave are there already.) */
            if (mAdapter != null) mPopup.setAdapter(mDropped = new DropDownAdapter(mAdapter, mPopupContext.getTheme()));
            mPopup.setAnchorView(this);
            mPopup.setModal(true);
            mPopup.setInputMethodMode(ListPopupWindow.INPUT_METHOD_NOT_NEEDED);
            mPopup.setPromptPosition(ListPopupWindow.POSITION_PROMPT_ABOVE);
            mPopup.setOnItemClickListener((parent, v, at, id) -> {
                setSelection(at);
                if (getOnItemClickListener() != null) performItemClick(v, at, mAdapter.getItemId(at));
                mPopup.dismiss();
            });
            mPopup.setOnDismissListener(() -> { final ViewTreeObserver o = getViewTreeObserver(); if (o != null) o.removeOnGlobalLayoutListener(mFollows); });
        }
        setClickable(true);
    }
    public Context getPopupContext() { return mPopupContext; }
    public void setPopupBackgroundDrawable(Drawable d) { if (mPopup != null) mPopup.setBackgroundDrawable(d); }
    public void setPopupBackgroundResource(int r) { setPopupBackgroundDrawable(mPopupContext.getDrawable(r)); }
    public Drawable getPopupBackground() { return mPopup != null ? mPopup.getBackground() : null; }
    public void setDropDownVerticalOffset(int o) { if (mPopup != null) mPopup.setVerticalOffset(o); }
    public int getDropDownVerticalOffset() { return mPopup != null ? mPopup.getVerticalOffset() : 0; }
    private int mOffsetX;
    public void setDropDownHorizontalOffset(int o) { mOffsetX = o; }
    public int getDropDownHorizontalOffset() { return mOffsetX; }
    public void setDropDownWidth(int w) { if (mPopup != null) mDropDownWidth = w; }
    public int getDropDownWidth() { return mDropDownWidth; }
    public void setGravity(int g) {
        if (mGravity == g) return;
        if ((g & Gravity.HORIZONTAL_GRAVITY_MASK) == 0) g |= Gravity.START;
        mGravity = g;
        requestLayout();
    }
    public int getGravity() { return mGravity; }
    public void setPrompt(CharSequence p) { mPrompt = p; }
    public void setPromptId(int r) { setPrompt(getContext().getText(r)); }
    public CharSequence getPrompt() { return mPrompt; }
    @Override public void setOnItemClickListener(OnItemClickListener l) { throw new RuntimeException("setOnItemClickListener cannot be used with a spinner."); }
    public void setOnItemClickListenerInt(OnItemClickListener l) { super.setOnItemClickListener(l); }
    @Override public void setEnabled(boolean e) {
        super.setEnabled(e);
        if (mPalesChildren) for (int i = 0; i < getChildCount(); i++) getChildAt(i).setEnabled(e);
    }
    @Override public void setAdapter(SpinnerAdapter a) {
        super.setAdapter(a);
        if (mPopup != null) mPopup.setAdapter(mDropped = new DropDownAdapter(a, mPopupContext.getTheme()));
    }
    @Override public int getBaseline() {
        final View v = mSelectedView;
        if (v == null) return -1;
        final int at = v.getBaseline();
        return at >= 0 ? v.getTop() + at : -1;
    }

    // ---- the row that is chosen
    private void syncSelectedView() {
        if (mAdapter == null || mItemCount == 0 || mSelectedPosition < 0) { removeAllViewsInLayout(); mSelectedView = null; return; }
        View v = mAdapter.getView(mSelectedPosition, mSelectedView, this);
        if (v != mSelectedView || v.getParent() != this) {
            removeAllViewsInLayout();
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp == null) lp = generateDefaultLayoutParams();
            addViewInLayout(v, 0, lp, true);
            mSelectedView = v;
        }
        v.setSelected(hasFocus());
        if (mPalesChildren) v.setEnabled(isEnabled());
    }
    @Override protected void onMeasure(int ws, int hs) {
        syncSelectedView();
        final int beside = getPaddingLeft() + getPaddingRight(), over = getPaddingTop() + getPaddingBottom();
        int w = 0, h = 0;
        if (mSelectedView != null) {
            final ViewGroup.LayoutParams lp = mSelectedView.getLayoutParams();
            mSelectedView.measure(getChildMeasureSpec(ws, beside, lp.width), getChildMeasureSpec(hs, over, lp.height));
            w = mSelectedView.getMeasuredWidth();
            h = mSelectedView.getMeasuredHeight();
        }
        w = resolveSizeAndState(Math.max(w + beside, getSuggestedMinimumWidth()), ws, 0);
        setMeasuredDimension(w, resolveSizeAndState(Math.max(h + over, getSuggestedMinimumHeight()), hs, 0));
        /* (As wide as the widest row, where it may be as wide as it is.) */
        if (mPopup != null && MeasureSpec.getMode(ws) == MeasureSpec.AT_MOST) setMeasuredDimension(Math.min(Math.max(getMeasuredWidth(), measureContentWidth(mAdapter, getBackground())), MeasureSpec.getSize(ws)), getMeasuredHeight());
    }
    /* The widest of the rows about the chosen one, with that background's paddings. */
    int measureContentWidth(SpinnerAdapter adapter, Drawable background) {
        if (adapter == null) return 0;
        final int ws = MeasureSpec.makeSafeMeasureSpec(getMeasuredWidth(), MeasureSpec.UNSPECIFIED), hs = MeasureSpec.makeSafeMeasureSpec(getMeasuredHeight(), MeasureSpec.UNSPECIFIED);
        final int from = Math.max(0, getSelectedItemPosition()), end = Math.min(adapter.getCount(), from + 15);
        int width = 0, type = 0;
        View row = null;
        for (int i = Math.max(0, from - (15 - (end - from))); i < end; i++) {
            final int other = adapter.getItemViewType(i);
            if (other != type) { type = other; row = null; }
            row = adapter.getView(i, row, this);
            if (row.getLayoutParams() == null) row.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.measure(ws, hs);
            width = Math.max(width, row.getMeasuredWidth());
        }
        if (background == null) return width;
        final Rect pad = new Rect();
        background.getPadding(pad);
        return width + pad.left + pad.right;
    }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        mInLayout = true;
        syncSelectedView();
        if (mSelectedView != null) {
            if (mSelectedView.isLayoutRequested()) {
                final ViewGroup.LayoutParams lp = mSelectedView.getLayoutParams();
                mSelectedView.measure(getChildMeasureSpec(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), getPaddingLeft() + getPaddingRight(), lp.width),
                                      getChildMeasureSpec(MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY), getPaddingTop() + getPaddingBottom(), lp.height));
            }
            final int w = mSelectedView.getMeasuredWidth(), h = mSelectedView.getMeasuredHeight(), room = r - l - getPaddingLeft() - getPaddingRight();
            int left = getPaddingLeft();
            switch (Gravity.getAbsoluteGravity(mGravity, getLayoutDirection()) & Gravity.HORIZONTAL_GRAVITY_MASK) {
            case Gravity.CENTER_HORIZONTAL: left += room / 2 - w / 2; break;
            case Gravity.RIGHT: left += room - w; break;
            }
            final int top = getPaddingTop() + (b - t - getPaddingTop() - getPaddingBottom() - h) / 2;
            mSelectedView.layout(left, top, left + w, top + h);
        }
        mDataChanged = false;
        checkSelectionChanged();
        mInLayout = false;
    }

    // ---- its list
    @Override public boolean performClick() {
        if (super.performClick() || isPopupShowing() || mAdapter == null) return true;
        if (mPopup == null) showDialog(); else showDropDown();
        return true;
    }
    public boolean isPopupShowing() { return mPopup != null ? mPopup.isShowing() : mDialog != null && mDialog.isShowing(); }
    private void place() {
        final Drawable b = mPopup.getBackground();
        mTmp.setEmpty();
        if (b != null) b.getPadding(mTmp);
        final int own = getWidth() - getPaddingLeft() - getPaddingRight();
        if (mDropDownWidth == ViewGroup.LayoutParams.WRAP_CONTENT) mPopup.setContentWidth(Math.max(Math.min(measureContentWidth(mDropped, b), getResources().getDisplayMetrics().widthPixels - mTmp.left - mTmp.right), own));
        else mPopup.setContentWidth(mDropDownWidth == ViewGroup.LayoutParams.MATCH_PARENT ? own : mDropDownWidth);
        mPopup.setHorizontalOffset(mOffsetX + getPaddingLeft() - mTmp.left);
    }
    private void showDropDown() {
        place();
        mPopup.show();
        if (!mPopup.isShowing()) return;
        mPopup.getListView().setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        mPopup.setSelection(getSelectedItemPosition());
        final ViewTreeObserver o = getViewTreeObserver();
        if (o != null) o.addOnGlobalLayoutListener(mFollows);
    }
    /* (It goes where the spinner goes, and away with it.) */
    private void follow() {
        if (mPopup == null || !mPopup.isShowing()) return;
        if (!isAttachedToWindow() || !isShown() || !getGlobalVisibleRect(mTmp)) { mPopup.dismiss(); return; }
        final int w = mPopup.getWidth(), x = mPopup.getHorizontalOffset();
        place();
        if (w != mPopup.getWidth() || x != mPopup.getHorizontalOffset()) mPopup.show();
    }
    private void showDialog() {
        final AlertDialog.Builder b = new AlertDialog.Builder(mPopupContext);
        if (mPrompt != null) b.setTitle(mPrompt);
        mDialog = b.setSingleChoiceItems(new DropDownAdapter(mAdapter, mPopupContext.getTheme()), getSelectedItemPosition(), this).create();
        mDialog.show();
    }
    @Override public void onClick(DialogInterface dialog, int which) {
        setSelection(which);
        if (getOnItemClickListener() != null) performItemClick(null, which, mAdapter.getItemId(which));
        if (mDialog != null) { mDialog.dismiss(); mDialog = null; }
    }
    public void onClick(int which) { setSelection(which); if (mDialog != null) { mDialog.dismiss(); mDialog = null; } }
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mPopup != null && mPopup.isShowing()) mPopup.dismiss();
    }
    static class SavedState extends AbsSpinner.SavedState {
        boolean showDropdown;
        SavedState(Parcelable s) { super(s); }
        private SavedState(Parcel in) { super(in); showDropdown = in.readByte() != 0; }
        @Override public void writeToParcel(Parcel out, int flags) { super.writeToParcel(out, flags); out.writeByte((byte) (showDropdown ? 1 : 0)); }
        public static final Parcelable.Creator<SavedState> CREATOR = new Parcelable.Creator<SavedState>() {
            @Override public SavedState createFromParcel(Parcel in) { return new SavedState(in); }
            @Override public SavedState[] newArray(int n) { return new SavedState[n]; }
        };
    }
    @Override public Parcelable onSaveInstanceState() {
        final SavedState s = new SavedState(super.onSaveInstanceState());
        s.showDropdown = mPopup != null && mPopup.isShowing();
        return s;
    }
    @Override public void onRestoreInstanceState(Parcelable state) {
        if (!(state instanceof SavedState)) { super.onRestoreInstanceState(state); return; }
        super.onRestoreInstanceState(((SavedState) state).getSuperState());
        if (((SavedState) state).showDropdown && mPopup != null) {
            final ViewTreeObserver o = getViewTreeObserver();
            if (o != null) o.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() { if (!mPopup.isShowing()) showDropDown(); final ViewTreeObserver v = getViewTreeObserver(); if (v != null) v.removeOnGlobalLayoutListener(this); }
            });
        }
    }
    @Override public CharSequence getAccessibilityClassName() { return Spinner.class.getName(); }
    private static class DropDownAdapter implements ListAdapter, SpinnerAdapter {
        private final SpinnerAdapter mAdapter;
        DropDownAdapter(SpinnerAdapter a, Resources.Theme theme) {
            mAdapter = a;
            /* (Its rows are in the popup's theme.) */
            if (theme != null && a instanceof ThemedSpinnerAdapter && ((ThemedSpinnerAdapter) a).getDropDownViewTheme() == null) ((ThemedSpinnerAdapter) a).setDropDownViewTheme(theme);
        }
        public int getCount() { return mAdapter == null ? 0 : mAdapter.getCount(); }
        public Object getItem(int p) { return mAdapter == null ? null : mAdapter.getItem(p); }
        public long getItemId(int p) { return mAdapter == null ? -1 : mAdapter.getItemId(p); }
        public View getView(int p, View cv, ViewGroup parent) { return getDropDownView(p, cv, parent); }
        public View getDropDownView(int p, View cv, ViewGroup parent) { return mAdapter == null ? null : mAdapter.getDropDownView(p, cv, parent); }
        public boolean hasStableIds() { return mAdapter != null && mAdapter.hasStableIds(); }
        public void registerDataSetObserver(android.database.DataSetObserver o) { if (mAdapter != null) mAdapter.registerDataSetObserver(o); }
        public void unregisterDataSetObserver(android.database.DataSetObserver o) { if (mAdapter != null) mAdapter.unregisterDataSetObserver(o); }
        public boolean areAllItemsEnabled() { return !(mAdapter instanceof ListAdapter) || ((ListAdapter) mAdapter).areAllItemsEnabled(); }
        public boolean isEnabled(int p) { return !(mAdapter instanceof ListAdapter) || ((ListAdapter) mAdapter).isEnabled(p); }
        public int getItemViewType(int p) { return 0; }
        public int getViewTypeCount() { return 1; }
        public boolean isEmpty() { return getCount() == 0; }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.Spinner p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

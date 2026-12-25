package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;

/** An edit text that filters an adapter as the user types and shows the matches in a drop-down, whose rows its keys mark and take; as Android 14's. */
public class AutoCompleteTextView extends EditText implements Filter.FilterListener {
    public interface Validator { boolean isValid(CharSequence t); CharSequence fixText(CharSequence invalid); }
    public interface OnDismissListener { void onDismiss(); }
    private ListAdapter mAdapter;
    private Filter mFilter;
    private int mThreshold = 2;
    private final ListPopupWindow mPopup;
    private AdapterView.OnItemClickListener mItemClickListener;
    private AdapterView.OnItemSelectedListener mItemSelectedListener;
    private boolean mBlockCompletion, mPopupCanBeUpdated = true, mGoesWhenTaken = true;
    private int mLastKey = KeyEvent.KEYCODE_UNKNOWN, mHintLayout;
    private TextView mHintView;
    private android.database.DataSetObserver mObserver;
    private Validator mValidator;
    private CharSequence mHintText;
    private int mDropDownAnchorId = View.NO_ID;
    public AutoCompleteTextView(Context c) { this(c, null); }
    public AutoCompleteTextView(Context c, AttributeSet a) { this(c, a, android.R.attr.autoCompleteTextViewStyle); }
    public AutoCompleteTextView(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public AutoCompleteTextView(Context c, AttributeSet attrs, int s, int r) { this(c, attrs, s, r, null); }
    /*
     * Android 7's: the drop-down's own theme (the popupTheme of an AppCompat toolbar's field). Instagram's composer
     * (ComposerAutoCompleteTextView, the field of every Direct thread) calls it from its constructor, and the app ended on a
     * NoSuchMethodError at each opening of the messages (0.1.0.826). The drop-down is made in a context of that theme.
     */
    public AutoCompleteTextView(Context c, AttributeSet attrs, int s, int r, android.content.res.Resources.Theme popupTheme) {
        super(c, attrs, s, r);
        mPopup = new ListPopupWindow(popupTheme != null ? new android.view.ContextThemeWrapper(c, popupTheme) : c, attrs, s, r);
        mPopup.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        mPopup.setPromptPosition(ListPopupWindow.POSITION_PROMPT_BELOW);
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.AutoCompleteTextView, s, r);
        mThreshold = a.getInt(megler.S.AutoCompleteTextView_completionThreshold, 2);
        mPopup.setWidth(a.getLayoutDimension(megler.S.AutoCompleteTextView_dropDownWidth, ListPopupWindow.WRAP_CONTENT));
        mPopup.setHeight(a.getLayoutDimension(megler.S.AutoCompleteTextView_dropDownHeight, ListPopupWindow.WRAP_CONTENT));
        final CharSequence hint = a.getText(megler.S.AutoCompleteTextView_completionHint);
        a.recycle();
        TypedArray b = c.obtainStyledAttributes(attrs, new int[] { android.R.attr.completionHintView, android.R.attr.dropDownSelector, android.R.attr.dropDownAnchor }, s, r);
        mHintLayout = b.getResourceId(0, megler.IR.layout.simple_dropdown_hint);
        try { final android.graphics.drawable.Drawable marked = b.getDrawable(1); if (marked != null) mPopup.setListSelector(marked); } catch (RuntimeException e) {}
        mDropDownAnchorId = b.getResourceId(2, View.NO_ID);
        b.recycle();
        setCompletionHint(hint);
        mPopup.setOnItemClickListener((parent, v, position, id) -> performCompletion(v, position, id));
        addTextChangedListener(new TextWatcher() {
            private boolean mWasOpen;
            public void beforeTextChanged(CharSequence s, int st, int c, int a) { mWasOpen = isPopupShowing(); }
            public void onTextChanged(CharSequence s, int st, int b, int c) {}
            /* (A row taken by what was typed is the end of it.) */
            public void afterTextChanged(Editable s) { if (!mBlockCompletion && (!mWasOpen || isPopupShowing())) doAfterTextChanged(); }
        });
        setRawInputType(getInputType() | android.text.InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE);
    }
    public void setCompletionHint(CharSequence h) {
        mHintText = h;
        if (h == null) { mHintView = null; mPopup.setPromptView(null); return; }
        if (mHintView == null) {
            mHintView = android.view.LayoutInflater.from(getContext()).inflate(mHintLayout, null).findViewById(android.R.id.text1);
            mHintView.setText(h);
            mPopup.setPromptView(mHintView);
        } else mHintView.setText(h);
    }
    public CharSequence getCompletionHint() { return mHintText; }
    public int getDropDownWidth() { return mPopup.getWidth(); } public void setDropDownWidth(int w) { mPopup.setWidth(w); }
    public int getDropDownHeight() { return mPopup.getHeight(); } public void setDropDownHeight(int h) { mPopup.setHeight(h); }
    public int getDropDownAnchor() { return mDropDownAnchorId; } public void setDropDownAnchor(int id) { mDropDownAnchorId = id; }
    public android.graphics.drawable.Drawable getDropDownBackground() { return mPopup.getBackground(); }
    public void setDropDownBackgroundDrawable(android.graphics.drawable.Drawable d) { mPopup.setBackgroundDrawable(d); }
    public void setDropDownBackgroundResource(int id) { mPopup.setBackgroundDrawable(getContext().getDrawable(id)); }
    public void setDropDownVerticalOffset(int o) { mPopup.setVerticalOffset(o); } public int getDropDownVerticalOffset() { return mPopup.getVerticalOffset(); }
    public void setDropDownHorizontalOffset(int o) { mPopup.setHorizontalOffset(o); } public int getDropDownHorizontalOffset() { return mPopup.getHorizontalOffset(); }
    public void setDropDownAnimationStyle(int a) { mPopup.setAnimationStyle(a); }
    public int getDropDownAnimationStyle() { return mPopup.getAnimationStyle(); }
    public boolean isDropDownAlwaysVisible() { return mPopup.isDropDownAlwaysVisible(); }
    public void setDropDownAlwaysVisible(boolean v) { mPopup.setDropDownAlwaysVisible(v); }
    public boolean isDropDownDismissedOnCompletion() { return mGoesWhenTaken; }
    public void setDropDownDismissedOnCompletion(boolean d) { mGoesWhenTaken = d; }
    public void setForceIgnoreOutsideTouch(boolean f) { mPopup.setForceIgnoreOutsideTouch(f); }
    public int getInputMethodMode() { return mPopup.getInputMethodMode(); }
    public void setInputMethodMode(int m) { mPopup.setInputMethodMode(m); }
    public boolean isInputMethodNotNeeded() { return mPopup.isInputMethodNotNeeded(); }
    @Deprecated public AdapterView.OnItemClickListener getItemClickListener() { return mItemClickListener; }
    @Deprecated public AdapterView.OnItemSelectedListener getItemSelectedListener() { return mItemSelectedListener; }
    public int getThreshold() { return mThreshold; } public void setThreshold(int t) { mThreshold = Math.max(1, t); }
    public void setOnItemClickListener(AdapterView.OnItemClickListener l) { mItemClickListener = l; }
    public void setOnItemSelectedListener(AdapterView.OnItemSelectedListener l) { mItemSelectedListener = l; }
    public AdapterView.OnItemClickListener getOnItemClickListener() { return mItemClickListener; }
    public AdapterView.OnItemSelectedListener getOnItemSelectedListener() { return mItemSelectedListener; }
    public void setOnDismissListener(OnDismissListener l) { mPopup.setOnDismissListener(l == null ? null : l::onDismiss); }
    public ListAdapter getAdapter() { return mAdapter; }
    public <T extends ListAdapter & Filterable> void setAdapter(T adapter) {
        if (mObserver == null) mObserver = new android.database.DataSetObserver() {
            @Override public void onChanged() { if (mAdapter != null) post(() -> { if (mAdapter != null) updateDropDownForFilter(mAdapter.getCount()); }); }
        };
        else if (mAdapter != null) mAdapter.unregisterDataSetObserver(mObserver);
        mAdapter = adapter;
        if (adapter != null) adapter.registerDataSetObserver(mObserver);
        mFilter = adapter != null ? ((Filterable) adapter).getFilter() : null;
        mPopup.setAdapter(mAdapter);
    }
    public boolean enoughToFilter() { return getText().length() >= mThreshold; }
    void doAfterTextChanged() { if (!mBlockCompletion) refreshAutoCompleteResults(); }
    /** What fits what is written now is looked for, as if it had just been written. */
    public final void refreshAutoCompleteResults() {
        if (enoughToFilter()) { if (mFilter != null) { mPopupCanBeUpdated = true; performFiltering(getText(), mLastKey); } }
        else { if (!mPopup.isDropDownAlwaysVisible()) dismissDropDown(); if (mFilter != null) mFilter.filter(null); }
    }
    public boolean isPopupShowing() { return mPopup.isShowing(); }
    protected CharSequence convertSelectionToString(Object selectedItem) { return mFilter.convertResultToString(selectedItem); }
    public void clearListSelection() { mPopup.clearListSelection(); }
    public void setListSelection(int p) { mPopup.setSelection(p); }
    public int getListSelection() { return mPopup.getSelectedItemPosition(); }
    protected void performFiltering(CharSequence text, int keyCode) { mFilter.filter(text, this); }
    public void performCompletion() { performCompletion(null, -1, -1); }
    private void performCompletion(View selectedView, int position, long id) {
        if (isPopupShowing()) {
            Object selectedItem = position < 0 ? mPopup.getSelectedItem() : mAdapter.getItem(position);
            if (selectedItem == null) return;
            mBlockCompletion = true;
            replaceText(convertSelectionToString(selectedItem));
            mBlockCompletion = false;
            if (mItemClickListener != null) { final ListPopupWindow list = mPopup; if (selectedView == null || position < 0) { selectedView = list.getSelectedView(); position = list.getSelectedItemPosition(); id = list.getSelectedItemId(); } mItemClickListener.onItemClick(list.getListView(), selectedView, position, id); }
        }
        if (mGoesWhenTaken && !mPopup.isDropDownAlwaysVisible()) dismissDropDown();
    }
    public boolean isPerformingCompletion() { return mBlockCompletion; }
    public void setText(CharSequence text, boolean filter) { if (filter) setText(text); else { mBlockCompletion = true; setText(text); mBlockCompletion = false; } }
    protected void replaceText(CharSequence text) { clearComposingText(); setText(text); Editable spannable = getText(); android.text.Selection.setSelection(spannable, spannable.length()); }
    public void onFilterComplete(int count) { updateDropDownForFilter(count); }
    private void updateDropDownForFilter(int count) {
        if (getWindowVisibility() == View.GONE) return;
        final boolean enough = enoughToFilter();
        if ((count > 0) && enough) { if (hasFocus() && hasWindowFocus() && mPopupCanBeUpdated) showDropDown(); }
        else if (mPopup.isShowing()) { dismissDropDown(); mPopupCanBeUpdated = true; }
    }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (!f && !mPopup.isDropDownAlwaysVisible()) dismissDropDown(); }
    @Override protected void onDisplayHint(int hint) { super.onDisplayHint(hint); if (hint == INVISIBLE && !mPopup.isDropDownAlwaysVisible()) dismissDropDown(); }
    @Override public boolean onKeyDown(int key, KeyEvent e) {
        if (mPopup.onKeyDown(key, e)) return true;
        if (!isPopupShowing() && key == KeyEvent.KEYCODE_DPAD_DOWN && e.hasNoModifiers()) performValidation();
        if (isPopupShowing() && key == KeyEvent.KEYCODE_TAB && e.hasNoModifiers()) return true;
        mLastKey = key;
        final boolean taken = super.onKeyDown(key, e);
        mLastKey = KeyEvent.KEYCODE_UNKNOWN;
        if (taken && isPopupShowing()) clearListSelection();
        return taken;
    }
    @Override public boolean onKeyUp(int key, KeyEvent e) {
        /* (Enter on a marked row, and Tab, take it.) */
        if (mPopup.onKeyUp(key, e) && (key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_TAB)) { if (e.hasNoModifiers()) performCompletion(); return true; }
        if (isPopupShowing() && key == KeyEvent.KEYCODE_TAB && e.hasNoModifiers()) { performCompletion(); return true; }
        return super.onKeyUp(key, e);
    }
    @Override protected void onFocusChanged(boolean focused, int direction, android.graphics.Rect previous) { super.onFocusChanged(focused, direction, previous); if (!focused && !isTemporarilyDetached()) { performValidation(); if (!mPopup.isDropDownAlwaysVisible()) dismissDropDown(); } }
    @Override protected void onDetachedFromWindow() { dismissDropDown(); super.onDetachedFromWindow(); }
    public void dismissDropDown() { mPopup.dismiss(); mPopupCanBeUpdated = false; }
    public void showDropDownAfterLayout() { mPopup.postShow(); }
    public void showDropDown() {
        View anchor = mDropDownAnchorId != View.NO_ID ? getRootView().findViewById(mDropDownAnchorId) : null;
        mPopup.setAnchorView(anchor != null ? anchor : this);
        if (!isPopupShowing()) { mPopup.setInputMethodMode(ListPopupWindow.INPUT_METHOD_NEEDED); }
        mPopup.show();
    }
    public void setValidator(Validator v) { mValidator = v; }
    public Validator getValidator() { return mValidator; }
    public void performValidation() { if (mValidator == null) return; CharSequence text = getText(); if (!android.text.TextUtils.isEmpty(text) && !mValidator.isValid(text)) setText(mValidator.fixText(text)); }
    protected Filter getFilter() { return mFilter; }
    @Override public boolean onKeyPreIme(int keyCode, KeyEvent e) { if (keyCode == KeyEvent.KEYCODE_BACK && isPopupShowing()) { if (e.getAction() == KeyEvent.ACTION_UP) dismissDropDown(); return true; } return super.onKeyPreIme(keyCode, e); }
    @Override public CharSequence getAccessibilityClassName() { return AutoCompleteTextView.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public void ensureImeVisible(boolean p0) {}
    public void onCommitCompletion(android.view.inputmethod.CompletionInfo p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.AutoCompleteTextView p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

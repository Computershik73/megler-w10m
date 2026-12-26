// Overlay of core/framework/src/android/widget/ListPopupWindow.java (tools/build-framework.sh): Android 14's.
//
// Its list is in the platform's drop-down style and has nothing round its rows but what the popup's background keeps clear; as high as its rows, no
// higher than there is room for; as wide as its anchor where no width is given (it was as wide as its rows); and a field's keys go to it: down and up
// mark a row, Enter takes it. A list whose popup has no focus of its own -- a field's, which keeps it -- looks as one that has it. The mouse marks the
// row it is over.
//
// The theme's floating background, for a style that gives none, is read from the value the theme gives when it is a colour file
// (Resources.loadColorStateList), not asked for by its number, for which a platform colour of Android 12's would be given in its stead.
package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.database.DataSetObserver;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.*;

/** A popup with a list of an adapter's items, dropped under an anchor (menus, spinners, auto-complete). */
public class ListPopupWindow {
    public static final int MATCH_PARENT = -1, WRAP_CONTENT = -2, POSITION_PROMPT_ABOVE = 0, POSITION_PROMPT_BELOW = 1, INPUT_METHOD_FROM_FOCUSABLE = 0, INPUT_METHOD_NEEDED = 1, INPUT_METHOD_NOT_NEEDED = 2;
    private final Context mContext;
    private final PopupWindow mPopup;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private ListAdapter mAdapter;
    private DataSetObserver mObserver;
    private DropDown mList;
    private int mWidth = WRAP_CONTENT, mHeight = WRAP_CONTENT, mOffsetX, mOffsetY, mGravity = Gravity.NO_GRAVITY, mPromptPosition = POSITION_PROMPT_ABOVE, mLayoutType = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;
    private boolean mOffsetYGiven, mModal, mAlwaysVisible, mIgnoresOutside;
    private View mAnchor, mPrompt;
    private Drawable mSelector;
    private Rect mEpicenter;
    private AdapterView.OnItemClickListener mItemClickListener;
    private AdapterView.OnItemSelectedListener mItemSelectedListener;
    private final Rect mTmp = new Rect();
    private final Runnable mUnmark = this::clearListSelection;
    private final Runnable mShow = () -> { if (mAnchor != null && mAnchor.getWindowToken() != null) show(); };
    /* A list of which few rows are to be seen goes over the keyboard when it is held or scrolled. */
    private int mExpands = Integer.MAX_VALUE;
    private final Runnable mExpand = this::expand;
    private void expand() {
        if (mList == null || !mList.isAttachedToWindow() || mList.getCount() <= mList.getChildCount() || mList.getChildCount() > mExpands) return;
        mPopup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        show();
    }

    public ListPopupWindow(Context c) { this(c, null, android.R.attr.listPopupWindowStyle, 0); }
    public ListPopupWindow(Context c, AttributeSet a) { this(c, a, android.R.attr.listPopupWindowStyle, 0); }
    public ListPopupWindow(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public ListPopupWindow(Context c, AttributeSet attrs, int s, int r) {
        mContext = c;
        final TypedArray a = c.obtainStyledAttributes(attrs, megler.S.ListPopupWindow, s, r);
        mOffsetX = a.getDimensionPixelOffset(megler.S.ListPopupWindow_dropDownHorizontalOffset, 0);
        mOffsetY = a.getDimensionPixelOffset(megler.S.ListPopupWindow_dropDownVerticalOffset, 0);
        mOffsetYGiven = mOffsetY != 0;
        a.recycle();
        mPopup = new PopupWindow(c, attrs, s, r);
        mPopup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        if (mPopup.getBackground() == null) mPopup.setBackgroundDrawable(defaultBackground(c));
        if (mPopup.getElevation() == 0) mPopup.setElevation(8 * c.getResources().getDisplayMetrics().density);
    }
    static Drawable defaultBackground(Context c) {
        final GradientDrawable g = new GradientDrawable();
        final TypedValue v = new TypedValue();
        int colour = 0xFFFFFFFF;
        if (c.getTheme().resolveAttribute(android.R.attr.colorBackgroundFloating, v, true)) {
            if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) colour = v.data;
            else if (v.resourceId != 0) try { colour = c.getResources().loadColorStateList(v, v.resourceId, c.getTheme()).getDefaultColor(); } catch (Exception e) {}
        }
        g.setColor(colour);
        g.setCornerRadius(4 * c.getResources().getDisplayMetrics().density);
        return g;
    }

    // ---- what it is told
    public void setAdapter(ListAdapter adapter) {
        if (mObserver == null) mObserver = new DataSetObserver() { @Override public void onChanged() { if (isShowing()) show(); } @Override public void onInvalidated() { dismiss(); } };
        else if (mAdapter != null) mAdapter.unregisterDataSetObserver(mObserver);
        mAdapter = adapter;
        if (adapter != null) adapter.registerDataSetObserver(mObserver);
        if (mList != null) mList.setAdapter(mAdapter);
    }
    public void setPromptPosition(int p) { mPromptPosition = p; }
    public int getPromptPosition() { return mPromptPosition; }
    public void setModal(boolean m) { mModal = m; mPopup.setFocusable(m); }
    public boolean isModal() { return mModal; }
    public void setForceIgnoreOutsideTouch(boolean f) { mIgnoresOutside = f; }
    public void setDropDownAlwaysVisible(boolean v) { mAlwaysVisible = v; }
    public boolean isDropDownAlwaysVisible() { return mAlwaysVisible; }
    public void setSoftInputMode(int m) { mPopup.setSoftInputMode(m); }
    public int getSoftInputMode() { return mPopup.getSoftInputMode(); }
    public void setListSelector(Drawable d) { mSelector = d; }
    public Drawable getBackground() { return mPopup.getBackground(); }
    public void setBackgroundDrawable(Drawable d) { mPopup.setBackgroundDrawable(d); }
    public void setAnimationStyle(int a) { mPopup.setAnimationStyle(a); }
    public int getAnimationStyle() { return mPopup.getAnimationStyle(); }
    public View getAnchorView() { return mAnchor; }
    public void setAnchorView(View a) { mAnchor = a; }
    public int getHorizontalOffset() { return mOffsetX; }
    public void setHorizontalOffset(int o) { mOffsetX = o; }
    public int getVerticalOffset() { return mOffsetYGiven ? mOffsetY : 0; }
    public void setVerticalOffset(int o) { mOffsetY = o; mOffsetYGiven = true; }
    public void setEpicenterBounds(Rect b) { mEpicenter = b != null ? new Rect(b) : null; }
    public Rect getEpicenterBounds() { return mEpicenter != null ? new Rect(mEpicenter) : null; }
    public void setDropDownGravity(int g) { mGravity = g; }
    public int getWidth() { return mWidth; }
    public void setWidth(int w) { mWidth = w; }
    /** The width of what is in it: with the background's paddings. */
    public void setContentWidth(int w) {
        final Drawable b = mPopup.getBackground();
        if (b == null) { mWidth = w; return; }
        b.getPadding(mTmp);
        mWidth = mTmp.left + mTmp.right + w;
    }
    public int getHeight() { return mHeight; }
    public void setHeight(int h) { mHeight = h; }
    public void setWindowLayoutType(int t) { mLayoutType = t; }
    public void setOverlapAnchor(boolean o) { mPopup.setOverlapAnchor(o); }
    public void setOnItemClickListener(AdapterView.OnItemClickListener l) { mItemClickListener = l; }
    public void setOnItemSelectedListener(AdapterView.OnItemSelectedListener l) { mItemSelectedListener = l; }
    public void setPromptView(View p) {
        final boolean showing = isShowing();
        if (showing && mPrompt != null && mPrompt.getParent() instanceof ViewGroup) ((ViewGroup) mPrompt.getParent()).removeView(mPrompt);
        mPrompt = p;
        if (showing) show();
    }
    public void postShow() { mHandler.post(mShow); }
    void setListItemExpandMax(int max) { mExpands = max; }

    // ---- shown
    public void show() {
        final int height = build();
        final boolean noKeyboard = isInputMethodNotNeeded();
        mPopup.setWindowLayoutType(mLayoutType);
        mPopup.setOutsideTouchable(!mIgnoresOutside && !mAlwaysVisible);
        if (mPopup.isShowing()) {
            if (!mAnchor.isAttachedToWindow()) return;
            final int w = mWidth == MATCH_PARENT ? -1 : mWidth == WRAP_CONTENT ? mAnchor.getWidth() : mWidth, h = mHeight == MATCH_PARENT ? noKeyboard ? height : -1 : mHeight == WRAP_CONTENT ? height : mHeight;
            if (mHeight == MATCH_PARENT) { mPopup.setWidth(mWidth == MATCH_PARENT ? MATCH_PARENT : 0); mPopup.setHeight(noKeyboard ? 0 : MATCH_PARENT); }
            mPopup.update(mAnchor, mOffsetX, mOffsetY, w < 0 ? -1 : w, h < 0 ? -1 : h);
            return;
        }
        mPopup.setWidth(mWidth == WRAP_CONTENT ? mAnchor.getWidth() : mWidth);
        mPopup.setHeight(mHeight == WRAP_CONTENT ? height : mHeight);
        mPopup.setIsClippedToScreen(true);
        mPopup.setTouchInterceptor((v, e) -> {
            final int what = e.getAction(), x = (int) e.getX(), y = (int) e.getY();
            if (what == MotionEvent.ACTION_DOWN && mPopup.isShowing() && x >= 0 && x < mPopup.getWidth() && y >= 0 && y < mPopup.getHeight()) mHandler.postDelayed(mExpand, 250);
            else if (what == MotionEvent.ACTION_UP) mHandler.removeCallbacks(mExpand);
            return false;
        });
        mPopup.setEpicenterBounds(mEpicenter);
        mPopup.showAsDropDown(mAnchor, mOffsetX, mOffsetY, mGravity);
        mList.setSelection(ListView.INVALID_POSITION);
        if (!mModal || mList.isInTouchMode()) clearListSelection();
        if (!mModal) mHandler.post(mUnmark);
    }
    /* The list, made where there is none, and how high the window is. */
    private int build() {
        int others = 0;
        if (mList == null) {
            mList = new DropDown(mContext, !mModal);
            if (mSelector != null) mList.setSelector(mSelector);
            mList.setAdapter(mAdapter);
            mList.setOnItemClickListener(mItemClickListener);
            mList.setFocusable(true);
            mList.setFocusableInTouchMode(true);
            mList.setOnItemSelectedListener(mItemSelectedListener != null ? mItemSelectedListener : new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int at, long id) { if (at != -1 && mList != null) mList.hidden = false; }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });
            mList.setOnScrollListener(new AbsListView.OnScrollListener() {
                @Override public void onScroll(AbsListView l, int first, int seen, int all) {}
                @Override public void onScrollStateChanged(AbsListView l, int state) {
                    if (state != SCROLL_STATE_TOUCH_SCROLL || isInputMethodNotNeeded() || mPopup.getContentView() == null) return;
                    mHandler.removeCallbacks(mExpand);
                    mExpand.run();
                }
            });
            View content = mList;
            if (mPrompt != null) {
                final LinearLayout both = new LinearLayout(mContext);
                both.setOrientation(LinearLayout.VERTICAL);
                final LinearLayout.LayoutParams rest = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
                if (mPromptPosition == POSITION_PROMPT_BELOW) { both.addView(mList, rest); both.addView(mPrompt); } else { both.addView(mPrompt); both.addView(mList, rest); }
                mPrompt.measure(mWidth >= 0 ? View.MeasureSpec.makeMeasureSpec(mWidth, View.MeasureSpec.AT_MOST) : 0, 0);
                content = both;
            }
            mPopup.setContentView(content);
        }
        if (mPrompt != null) {
            final ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) mPrompt.getLayoutParams();
            others = mPrompt.getMeasuredHeight() + p.topMargin + p.bottomMargin;
        }
        int around = 0;
        mTmp.setEmpty();
        final Drawable background = mPopup.getBackground();
        if (background != null) {
            background.getPadding(mTmp);
            around = mTmp.top + mTmp.bottom;
            /* (Where no offset was given, what is in it begins where the window would.) */
            if (!mOffsetYGiven) mOffsetY = -mTmp.top;
        }
        final int beside = mTmp.left + mTmp.right, screen = mContext.getResources().getDisplayMetrics().widthPixels;
        final int room = mPopup.getMaxAvailableHeight(mAnchor, mOffsetY, isInputMethodNotNeeded());
        if (mAlwaysVisible || mHeight == MATCH_PARENT) return room + around;
        final int across = mWidth == WRAP_CONTENT ? View.MeasureSpec.makeMeasureSpec(screen - beside, View.MeasureSpec.AT_MOST) : View.MeasureSpec.makeMeasureSpec(mWidth == MATCH_PARENT ? screen - beside : mWidth, View.MeasureSpec.EXACTLY);
        /* Once it has been measured the list adds its padding to what it answers; before, it does not. Taken off either way, so that it is counted once. */
        final int counted = mList.mListPadding.top + mList.mListPadding.bottom;
        final int rows = mList.measureHeightOfChildren(across, 0, -1, Math.max(0, room - others) + counted, -1) - counted;
        if (rows > 0) others += around + mList.getPaddingTop() + mList.getPaddingBottom();
        return rows + others;
    }
    public void dismiss() {
        mPopup.dismiss();
        if (mPrompt != null && mPrompt.getParent() instanceof ViewGroup) ((ViewGroup) mPrompt.getParent()).removeView(mPrompt);
        mPopup.setContentView(null);
        mList = null;
        mHandler.removeCallbacks(mUnmark);
    }
    public void dismissImmediate() { dismiss(); }
    public void setOnDismissListener(PopupWindow.OnDismissListener l) { mPopup.setOnDismissListener(l); }
    public void setInputMethodMode(int m) { mPopup.setInputMethodMode(m); }
    public int getInputMethodMode() { return mPopup.getInputMethodMode(); }
    public boolean isInputMethodNotNeeded() { return mPopup.getInputMethodMode() == INPUT_METHOD_NOT_NEEDED; }
    public boolean isShowing() { return mPopup.isShowing(); }

    // ---- its rows
    public void setSelection(int p) {
        if (!isShowing() || mList == null) return;
        mList.hidden = false;
        mList.setSelection(p);
        if (mList.getChoiceMode() != ListView.CHOICE_MODE_NONE) mList.setItemChecked(p, true);
    }
    /** No row is marked, until a key marks one. */
    public void clearListSelection() {
        if (mList == null) return;
        mList.hidden = true;
        mList.hideSelector();
        mList.requestLayout();
    }
    public boolean performItemClick(int position) {
        if (!isShowing()) return false;
        if (mItemClickListener != null) mItemClickListener.onItemClick(mList, mList.getChildAt(position - mList.getFirstVisiblePosition()), position, mList.getAdapter().getItemId(position));
        return true;
    }
    public Object getSelectedItem() { return isShowing() ? mList.getSelectedItem() : null; }
    public int getSelectedItemPosition() { return isShowing() ? mList.getSelectedItemPosition() : ListView.INVALID_POSITION; }
    public long getSelectedItemId() { return isShowing() ? mList.getSelectedItemId() : ListView.INVALID_ROW_ID; }
    public View getSelectedView() { return isShowing() ? mList.getSelectedView() : null; }
    public ListView getListView() { return mList; }

    // ---- the keys of the field it belongs to
    public boolean onKeyDown(int key, KeyEvent e) {
        /* (A space is written; so is what Enter does while no row is marked.) */
        if (!isShowing() || key == KeyEvent.KEYCODE_SPACE || mList.getSelectedItemPosition() < 0 && KeyEvent.isConfirmKey(key)) return false;
        final int at = mList.getSelectedItemPosition();
        final boolean below = !mPopup.isAboveAnchor(), up = key == KeyEvent.KEYCODE_DPAD_UP, down = key == KeyEvent.KEYCODE_DPAD_DOWN;
        int first = Integer.MAX_VALUE, last = Integer.MIN_VALUE;
        if (mAdapter != null) {
            final boolean all = mAdapter.areAllItemsEnabled();
            first = all ? 0 : mList.lookForSelectablePosition(0, true);
            last = all ? mAdapter.getCount() - 1 : mList.lookForSelectablePosition(mAdapter.getCount() - 1, false);
        }
        if (below && up && at <= first || !below && down && at >= last) {
            /* Back to the field: nothing marked. */
            clearListSelection();
            mPopup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
            show();
            return true;
        }
        mList.hidden = false;
        if (mList.onKeyDown(key, e)) {
            mPopup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
            mList.requestFocusFromTouch();
            show();
            return KeyEvent.isConfirmKey(key) && key != KeyEvent.KEYCODE_SPACE || up || down;
        }
        /* (The focus does not go from the field past the list's ends.) */
        return below && down && at == last || !below && up && at == first;
    }
    public boolean onKeyUp(int key, KeyEvent e) {
        if (!isShowing() || mList.getSelectedItemPosition() < 0) return false;
        final boolean taken = mList.onKeyUp(key, e);
        if (taken && KeyEvent.isConfirmKey(key)) dismiss();
        return taken;
    }
    public boolean onKeyPreIme(int key, KeyEvent e) {
        if (key != KeyEvent.KEYCODE_BACK || !isShowing()) return false;
        final KeyEvent.DispatcherState s = mAnchor != null ? mAnchor.getKeyDispatcherState() : null;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) { if (s != null) s.startTracking(e, this); return true; }
        if (e.getAction() != KeyEvent.ACTION_UP) return false;
        if (s != null) s.handleUpEvent(e);
        if (s != null && (!e.isTracking() || e.isCanceled())) return false;
        dismiss();
        return true;
    }
    public View.OnTouchListener createDragToOpenListener(View src) { return null; }

    /** The list: of a popup that has no focus of its own it looks as one that has, and in the touch mode while no row is marked by a key. */
    static final class DropDown extends ListView {
        private final boolean mHijacks;
        boolean hidden;
        DropDown(Context c, boolean hijacks) { super(c, null, android.R.attr.dropDownListViewStyle); mHijacks = hijacks; setCacheColorHint(0); }
        @Override public boolean isInTouchMode() { return mHijacks && hidden || super.isInTouchMode(); }
        @Override public boolean hasWindowFocus() { return mHijacks || super.hasWindowFocus(); }
        @Override public boolean isFocused() { return mHijacks || super.isFocused(); }
        @Override public boolean hasFocus() { return mHijacks || super.hasFocus(); }
        @Override public boolean onHoverEvent(MotionEvent e) {
            final int what = e.getActionMasked();
            final boolean taken = super.onHoverEvent(e);
            if (what == MotionEvent.ACTION_HOVER_ENTER || what == MotionEvent.ACTION_HOVER_MOVE) {
                final int at = pointToPosition((int) e.getX(), (int) e.getY());
                final View row = at < 0 ? null : getChildAt(at - getFirstVisiblePosition());
                if (row != null && at != getSelectedItemPosition() && row.isEnabled() && getAdapter().isEnabled(at)) { requestFocus(); meglerMark(at, row); }
            } else if (!super.shouldShowSelector()) meglerMark(INVALID_POSITION, null);
            return taken;
        }
    }
}

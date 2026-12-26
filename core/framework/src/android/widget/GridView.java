package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.*;

public class GridView extends AbsListView {
    public static final int NO_STRETCH = 0, STRETCH_SPACING = 1, STRETCH_COLUMN_WIDTH = 2, STRETCH_SPACING_UNIFORM = 3, AUTO_FIT = -1;
    private int mNumColumns = AUTO_FIT, mHorizontalSpacing, mRequestedHorizontalSpacing, mVerticalSpacing, mStretchMode = STRETCH_COLUMN_WIDTH, mColumnWidth, mRequestedColumnWidth, mRequestedNumColumns, mGravity = Gravity.START;
    private final boolean[] mIsScrap = new boolean[1];
    public GridView(Context c) { this(c, null); }
    public GridView(Context c, AttributeSet a) { this(c, a, android.R.attr.gridViewStyle); }
    public GridView(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public GridView(Context c, AttributeSet attrs, int s, int r) {
        super(c, attrs, s, r);
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.GridView, s, r);
        setHorizontalSpacing(a.getDimensionPixelOffset(megler.S.GridView_horizontalSpacing, 0));
        setVerticalSpacing(a.getDimensionPixelOffset(megler.S.GridView_verticalSpacing, 0));
        int index = a.getInt(megler.S.GridView_stretchMode, STRETCH_COLUMN_WIDTH);
        if (index >= 0) setStretchMode(index);
        int columnWidth = a.getDimensionPixelOffset(megler.S.GridView_columnWidth, -1);
        if (columnWidth > 0) setColumnWidth(columnWidth);
        setNumColumns(a.getInt(megler.S.GridView_numColumns, 1));
        index = a.getInt(megler.S.GridView_gravity, -1);
        if (index >= 0) setGravity(index);
        a.recycle();
    }
    @Override public ListAdapter getAdapter() { return mAdapter; }
    @Override public void setSelection(int position) { setSelectionFromTop(position, 0); }
    public void setGravity(int g) { if (mGravity != g) { mGravity = g; requestLayout(); } }
    public int getGravity() { return mGravity; }
    public void setHorizontalSpacing(int s) { if (s != mRequestedHorizontalSpacing) { mRequestedHorizontalSpacing = s; requestLayout(); } }
    public int getHorizontalSpacing() { return mHorizontalSpacing; }
    public int getRequestedHorizontalSpacing() { return mRequestedHorizontalSpacing; }
    public void setVerticalSpacing(int s) { if (s != mVerticalSpacing) { mVerticalSpacing = s; requestLayout(); } }
    public int getVerticalSpacing() { return mVerticalSpacing; }
    public void setStretchMode(int m) { if (m != mStretchMode) { mStretchMode = m; requestLayout(); } }
    public int getStretchMode() { return mStretchMode; }
    public void setColumnWidth(int w) { if (w != mRequestedColumnWidth) { mRequestedColumnWidth = w; requestLayout(); } }
    public int getColumnWidth() { return mColumnWidth; }
    public int getRequestedColumnWidth() { return mRequestedColumnWidth; }
    public void setNumColumns(int n) { if (n != mRequestedNumColumns) { mRequestedNumColumns = n; requestLayout(); } }
    public int getNumColumns() { return mNumColumns; }
    /* (By rows, as a list's are, not by what is in them.) */
    private int rows(int items) { return mNumColumns > 0 ? (items + mNumColumns - 1) / mNumColumns : items; }
    @Override protected int computeVerticalScrollExtent() { return getChildCount() == 0 ? 0 : rowsSeen(rows(getChildCount())); }
    @Override protected int computeVerticalScrollOffset() {
        if (getChildCount() == 0 || getChildAt(0).getHeight() == 0 || mNumColumns <= 0) return 0;
        final View first = getChildAt(0);
        /* (Filled from the bottom, the first row is the one that is not full.) */
        final int short_ = isStackFromBottom() ? rows(mItemCount) * mNumColumns - mItemCount : 0;
        return Math.max(0, (mFirstPosition + short_) / mNumColumns * 100 - first.getTop() * 100 / first.getHeight());
    }
    @Override protected int computeVerticalScrollRange() { return Math.max(0, rows(mItemCount) * 100); }
    private boolean determineColumns(int availableSpace) {
        final int requestedHorizontalSpacing = mRequestedHorizontalSpacing, stretchMode = mStretchMode, requestedColumnWidth = mRequestedColumnWidth;
        boolean didNotInitiallyFit = false;
        if (mRequestedNumColumns == AUTO_FIT) { if (requestedColumnWidth > 0) mNumColumns = (availableSpace + requestedHorizontalSpacing) / (requestedColumnWidth + requestedHorizontalSpacing); else mNumColumns = 2; }
        else mNumColumns = mRequestedNumColumns;
        if (mNumColumns <= 0) mNumColumns = 1;
        switch (stretchMode) {
        case NO_STRETCH: mColumnWidth = requestedColumnWidth; mHorizontalSpacing = requestedHorizontalSpacing; break;
        default:
            int spaceLeftOver = availableSpace - (mNumColumns * requestedColumnWidth) - ((mNumColumns - 1) * requestedHorizontalSpacing);
            if (spaceLeftOver < 0) didNotInitiallyFit = true;
            switch (stretchMode) {
            case STRETCH_COLUMN_WIDTH: mColumnWidth = requestedColumnWidth + spaceLeftOver / mNumColumns; mHorizontalSpacing = requestedHorizontalSpacing; break;
            case STRETCH_SPACING: mColumnWidth = requestedColumnWidth; mHorizontalSpacing = mNumColumns > 1 ? requestedHorizontalSpacing + spaceLeftOver / (mNumColumns - 1) : requestedHorizontalSpacing + spaceLeftOver; break;
            case STRETCH_SPACING_UNIFORM: mColumnWidth = requestedColumnWidth; mHorizontalSpacing = mNumColumns > 1 ? requestedHorizontalSpacing + spaceLeftOver / (mNumColumns + 1) : requestedHorizontalSpacing + spaceLeftOver; break;
            }
        }
        return didNotInitiallyFit;
    }
    @Override protected void onMeasure(int ws, int hs) {
        super.onMeasure(ws, hs);
        int widthMode = MeasureSpec.getMode(ws), heightMode = MeasureSpec.getMode(hs), widthSize = MeasureSpec.getSize(ws), heightSize = MeasureSpec.getSize(hs);
        if (widthMode == MeasureSpec.UNSPECIFIED) { widthSize = mColumnWidth > 0 ? mColumnWidth + mListPadding.left + mListPadding.right : mListPadding.left + mListPadding.right; }
        int childWidth = widthSize - mListPadding.left - mListPadding.right;
        boolean didNotInitiallyFit = determineColumns(childWidth);
        int childHeight = 0;
        mItemCount = mAdapter == null ? 0 : mAdapter.getCount();
        final int count = mItemCount;
        if (count > 0) {
            final View child = obtainView(0, mIsScrap);
            AbsListView.LayoutParams p = (AbsListView.LayoutParams) child.getLayoutParams();
            if (p == null) { p = (AbsListView.LayoutParams) generateDefaultLayoutParams(); child.setLayoutParams(p); }
            p.viewType = mAdapter.getItemViewType(0); p.forceAdd = true;
            int childHeightSpec = getChildMeasureSpec(MeasureSpec.makeSafeMeasureSpec(MeasureSpec.getSize(hs), MeasureSpec.UNSPECIFIED), 0, p.height);
            int childWidthSpec = getChildMeasureSpec(MeasureSpec.makeMeasureSpec(mColumnWidth, MeasureSpec.EXACTLY), 0, p.width);
            child.measure(childWidthSpec, childHeightSpec);
            childHeight = child.getMeasuredHeight();
            mRecycler.addScrapView(child, -1);
        }
        if (heightMode == MeasureSpec.UNSPECIFIED) heightSize = mListPadding.top + mListPadding.bottom + childHeight + getVerticalFadingEdgeLength() * 2;
        if (heightMode == MeasureSpec.AT_MOST) {
            int ourSize = mListPadding.top + mListPadding.bottom;
            final int numColumns = mNumColumns;
            for (int i = 0; i < count; i += numColumns) { ourSize += childHeight; if (i + numColumns < count) ourSize += mVerticalSpacing; if (ourSize >= heightSize) { ourSize = heightSize; break; } }
            heightSize = ourSize;
        }
        if (widthMode == MeasureSpec.AT_MOST && mRequestedNumColumns != AUTO_FIT) {
            int ourSize = (mRequestedNumColumns * mColumnWidth) + ((mRequestedNumColumns - 1) * mHorizontalSpacing) + mListPadding.left + mListPadding.right;
            if (ourSize > widthSize || didNotInitiallyFit) widthSize |= MEASURED_STATE_TOO_SMALL;
        }
        setMeasuredDimension(widthSize, heightSize);
        mWidthMeasureSpec = ws;
    }
    @Override int findMotionRow(int y) {
        final int childCount = getChildCount();
        if (childCount > 0) for (int i = 0; i < childCount; i += mNumColumns) {
            int rowBottom = 0; for (int k = i; k < Math.min(childCount, i + mNumColumns); k++) rowBottom = Math.max(rowBottom, getChildAt(k).getBottom());
            if (y <= rowBottom) return mFirstPosition + Math.min(childCount - 1, i + columnAt(mMotionXMegler));
        }
        return INVALID_POSITION;
    }
    private int mMotionXMegler;
    @Override public boolean onInterceptTouchEvent(MotionEvent ev) { if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) mMotionXMegler = (int) ev.getX(); return super.onInterceptTouchEvent(ev); }
    @Override public boolean onTouchEvent(MotionEvent ev) { if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) mMotionXMegler = (int) ev.getX(); return super.onTouchEvent(ev); }
    /** The row start from findMotionRow, plus the column under the finger. */
    int columnAt(int x) { int left = mListPadding.left; for (int c = 0; c < mNumColumns; c++) { int r = left + mColumnWidth + mHorizontalSpacing / 2; if (x < r) return c; left += mColumnWidth + mHorizontalSpacing; } return mNumColumns - 1; }
    @Override protected void layoutChildren() {
        if (mBlockLayoutRequests) return;
        mBlockLayoutRequests = true;
        try {
            invalidate();
            if (mAdapter == null) { resetList(); invokeOnItemScrollListener(); return; }
            final int childrenTop = mListPadding.top;
            final int childCount = getChildCount(), shown = mFirstPosition;
            int topOffset = childCount > 0 ? getChildAt(0).getTop() : childrenTop;
            if (mDataChanged) handleDataChanged();
            mItemCount = mAdapter.getCount();
            if (mItemCount == 0) { resetList(); invokeOnItemScrollListener(); return; }
            setSelectedPositionInt(mNextSelectedPosition);
            int first = mFirstPosition;
            if (mNeedSync) { first = Math.min(mSyncPosition, mItemCount - 1); first -= first % mNumColumns; topOffset = meglerSync(first); }
            for (int i = 0; i < childCount; i++) mRecycler.addScrapView(getChildAt(i), shown + i);
            detachAllViewsFromParent();
            mRecycler.removeSkippedScrap();
            if (mScrollToEnd || first >= mItemCount) { mScrollToEnd = false; int last = mItemCount - 1; fillUp(last - last % mNumColumns, getHeight() - mListPadding.bottom); }
            else {
                int p = Math.max(0, first);
                p -= p % mNumColumns;
                mFirstPosition = p;
                fillDown(p, topOffset);
                if (p > 0) fillUp(p - mNumColumns, topOffset - mVerticalSpacing);
                correctTooLow();
            }
            java.util.ArrayList<View> l = new java.util.ArrayList<>(); mRecycler.reclaimScrapViews(l);
            for (View v : l) if (v.getParent() == null && v.isAttachedToWindow()) v.meglerDetach();
            layoutSelection(false);
            mDataChanged = false;
            setNextSelectedPositionInt(mSelectedPosition);
            updateOnScreenCheckedViews();
            checkSelectionChanged();
            invokeOnItemScrollListener();
        } finally { mBlockLayoutRequests = false; }
    }
    private void correctTooLow() {
        final int childCount = getChildCount();
        if (childCount == 0 || mFirstPosition + childCount != mItemCount) return;
        int bottomOffset = (getHeight() - mListPadding.bottom) - getChildAt(childCount - 1).getBottom();
        int firstTop = getChildAt(0).getTop();
        if (bottomOffset > 0 && (mFirstPosition > 0 || firstTop < mListPadding.top)) {
            if (mFirstPosition == 0) bottomOffset = Math.min(bottomOffset, mListPadding.top - firstTop);
            offsetChildrenTopAndBottom(bottomOffset);
            if (mFirstPosition > 0) fillUp(mFirstPosition - mNumColumns, getChildAt(0).getTop() - mVerticalSpacing);
        }
    }
    @Override void fillGap(boolean down) {
        final int numColumns = mNumColumns, count = getChildCount();
        if (down) { int startOffset = count > 0 ? getChildAt(count - 1).getBottom() + mVerticalSpacing : mListPadding.top; int position = mFirstPosition + count; fillDown(position, startOffset); }
        else { int startOffset = count > 0 ? getChildAt(0).getTop() - mVerticalSpacing : getHeight() - mListPadding.bottom; int position = mFirstPosition - numColumns; fillUp(position, startOffset); }
    }
    private void fillDown(int pos, int nextTop) {
        int end = mBottom - mTop - mListPadding.bottom;
        while (nextTop < end && pos < mItemCount) { int bottom = makeRow(pos, nextTop, true); nextTop = bottom + mVerticalSpacing; pos += mNumColumns; }
    }
    private void fillUp(int pos, int nextBottom) {
        int end = mListPadding.top;
        while (nextBottom > end && pos >= 0) { int top = makeRow(pos, nextBottom, false); nextBottom = top - mVerticalSpacing; mFirstPosition = pos; pos -= mNumColumns; }
    }
    /** One row starting at startPos; returns its bottom (flowing down) or top (flowing up). */
    private int makeRow(int startPos, int y, boolean flow) {
        final int columnWidth = mColumnWidth, horizontalSpacing = mHorizontalSpacing;
        int nextLeft = mListPadding.left + (mStretchMode == STRETCH_SPACING_UNIFORM ? horizontalSpacing : 0);
        final int last = Math.min(startPos + mNumColumns, mItemCount);
        View[] row = new View[last - startPos];
        int rowHeight = 0;
        for (int pos = startPos; pos < last; pos++) {
            View child = obtainView(pos, mIsScrap);
            AbsListView.LayoutParams p = (AbsListView.LayoutParams) child.getLayoutParams();
            if (p == null) p = (AbsListView.LayoutParams) generateDefaultLayoutParams();
            p.viewType = mAdapter.getItemViewType(pos);
            if (child.getParent() != null) ((ViewGroup) child.getParent()).removeView(child);
            int index = flow ? -1 : pos - startPos;
            setupChildChecked(child, pos);
            addViewInLayout(child, index, p, true);
            meglerJump(child, mIsScrap[0], pos);
            int childHeightSpec = getChildMeasureSpec(MeasureSpec.makeSafeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0, p.height);
            int childWidthSpec = getChildMeasureSpec(MeasureSpec.makeMeasureSpec(columnWidth, MeasureSpec.EXACTLY), 0, p.width);
            child.measure(childWidthSpec, childHeightSpec);
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight());
            row[pos - startPos] = child;
        }
        int top = flow ? y : y - rowHeight;
        for (int i = 0; i < row.length; i++) {
            View child = row[i];
            int w = child.getMeasuredWidth(), h = child.getMeasuredHeight();
            int childLeft;
            switch (Gravity.getAbsoluteGravity(mGravity, getLayoutDirection()) & Gravity.HORIZONTAL_GRAVITY_MASK) {
            case Gravity.CENTER_HORIZONTAL: childLeft = nextLeft + (columnWidth - w) / 2; break;
            case Gravity.RIGHT: childLeft = nextLeft + columnWidth - w; break;
            default: childLeft = nextLeft;
            }
            child.layout(childLeft, top, childLeft + w, top + h);
            nextLeft += columnWidth + horizontalSpacing;
        }
        return flow ? top + rowHeight : top;
    }
    @Override int rowAlign() { return Math.max(1, mNumColumns); }
    // ---- keys: the selection goes from item to item (Android's commonKey and what it calls)
    @Override public boolean onKeyDown(int code, KeyEvent e) { return selectionKey(code, e) || super.onKeyDown(code, e); }
    @Override public boolean onKeyMultiple(int code, int count, KeyEvent e) { return selectionKey(code, e) || super.onKeyMultiple(code, count, e); }
    private boolean selectionKey(int code, KeyEvent e) {
        if (mAdapter == null) return false;
        if (mDataChanged) layoutChildren();
        if (confirmed(code, e)) return true;
        final boolean plain = e.hasNoModifiers(), alt = e.hasModifiers(KeyEvent.META_ALT_ON);
        switch (code) {
        case KeyEvent.KEYCODE_DPAD_LEFT: return plain && (resurrectSelectionIfNeeded() || arrowScroll(FOCUS_LEFT));
        case KeyEvent.KEYCODE_DPAD_RIGHT: return plain && (resurrectSelectionIfNeeded() || arrowScroll(FOCUS_RIGHT));
        case KeyEvent.KEYCODE_DPAD_UP: return (plain || alt) && (resurrectSelectionIfNeeded() || (alt ? fullScroll(FOCUS_UP) : arrowScroll(FOCUS_UP)));
        case KeyEvent.KEYCODE_DPAD_DOWN: return (plain || alt) && (resurrectSelectionIfNeeded() || (alt ? fullScroll(FOCUS_DOWN) : arrowScroll(FOCUS_DOWN)));
        case KeyEvent.KEYCODE_PAGE_UP: return (plain || alt) && (resurrectSelectionIfNeeded() || (alt ? fullScroll(FOCUS_UP) : pageScroll(FOCUS_UP)));
        case KeyEvent.KEYCODE_PAGE_DOWN: return (plain || alt) && (resurrectSelectionIfNeeded() || (alt ? fullScroll(FOCUS_DOWN) : pageScroll(FOCUS_DOWN)));
        case KeyEvent.KEYCODE_MOVE_HOME: return plain && (resurrectSelectionIfNeeded() || fullScroll(FOCUS_UP));
        case KeyEvent.KEYCODE_MOVE_END: return plain && (resurrectSelectionIfNeeded() || fullScroll(FOCUS_DOWN));
        case KeyEvent.KEYCODE_TAB: {
            final boolean back = e.hasModifiers(KeyEvent.META_SHIFT_ON);
            if (!plain && !back) return false;
            if (resurrectSelectionIfNeeded()) return true;
            return (back ? mSelectedPosition > 0 : mSelectedPosition < mItemCount - 1) && moveTo(mSelectedPosition + (back ? -1 : 1));
        }
        }
        return false;
    }
    private boolean arrowScroll(int direction) {
        final int at = mSelectedPosition, start = at - at % mNumColumns, end = Math.min(start + mNumColumns - 1, mItemCount - 1);
        int to = at;
        switch (direction) {
        case FOCUS_UP: if (start > 0) to = Math.max(0, at - mNumColumns); break;
        case FOCUS_DOWN: if (end < mItemCount - 1) to = Math.min(at + mNumColumns, mItemCount - 1); break;
        case FOCUS_LEFT: if (at > start) to = at - 1; break;
        case FOCUS_RIGHT: if (at < end) to = at + 1; break;
        }
        if (to == at) return false;
        playSoundEffect(SoundEffectConstants.getContantForFocusDirection(direction));
        return moveTo(to);
    }
    boolean pageScroll(int direction) { return moveTo(direction == FOCUS_UP ? Math.max(0, mSelectedPosition - getChildCount()) : Math.min(mItemCount - 1, mSelectedPosition + getChildCount())); }
    boolean fullScroll(int direction) { select(direction == FOCUS_UP ? 0 : mItemCount - 1, direction == FOCUS_UP ? TO_FIRST : TO_LAST); return true; }
    /* Selected, and the grid scrolled no further than shows all of its row. */
    private boolean moveTo(int position) {
        final int top = mListPadding.top, bottom = getHeight() - mListPadding.bottom;
        setNextSelectedPositionInt(position);
        setSelectedPositionInt(position);
        for (int left = mItemCount; left > 0 && getChildCount() > 0 && position > getLastVisiblePosition(); left--) {
            final int by = getChildAt(getChildCount() - 1).getBottom() - bottom + mVerticalSpacing + 1;
            if (trackMotionScroll(-by, -by)) break;
        }
        for (int left = mItemCount; left > 0 && getChildCount() > 0 && position < mFirstPosition; left--) {
            final int by = top - getChildAt(0).getTop() + mVerticalSpacing + 1;
            if (trackMotionScroll(by, by)) break;
        }
        final View v = getSelectedView();
        if (v != null) {
            final int below = Math.min(v.getBottom() - bottom, v.getTop() - top), above = Math.min(top - v.getTop(), bottom - v.getBottom());
            if (below > 0) trackMotionScroll(-below, -below);
            else if (above > 0) trackMotionScroll(above, above);
        }
        layoutSelection(false);
        checkSelectionChanged();
        invalidate();
        return true;
    }
    /** The focus comes: to the nearest item of the edge it comes over. */
    @Override protected void onFocusChanged(boolean gain, int direction, android.graphics.Rect from) {
        super.onFocusChanged(gain, direction, from);
        int best = -1, least = Integer.MAX_VALUE;
        if (gain && from != null) {
            from.offset(mScrollX, mScrollY);
            final android.graphics.Rect r = new android.graphics.Rect();
            final int n = getChildCount();
            for (int i = 0; i < n; i++) {
                final int start = i - i % mNumColumns, end = Math.min(start + mNumColumns - 1, n - 1);
                final boolean edge;
                switch (direction) {
                case FOCUS_RIGHT: edge = i == start; break;
                case FOCUS_DOWN: edge = start == 0; break;
                case FOCUS_LEFT: edge = i == end; break;
                case FOCUS_UP: edge = end == n - 1; break;
                case FOCUS_FORWARD: edge = i == 0; break;
                default: edge = i == n - 1; break;
                }
                if (!edge) continue;
                getChildAt(i).getDrawingRect(r);
                offsetDescendantRectToMyCoords(getChildAt(i), r);
                final int d = getDistance(from, r, direction);
                if (d < least) { least = d; best = i; }
            }
        }
        if (best >= 0) setSelection(mFirstPosition + best); else requestLayout();
    }
    @Override public CharSequence getAccessibilityClassName() { return GridView.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    /* (A child's column and row too, from the end where the grid is filled from there.) */
    @Override protected void attachLayoutAnimationParameters(View child, ViewGroup.LayoutParams params, int index, int count) {
        android.view.animation.GridLayoutAnimationController.AnimationParameters p = (android.view.animation.GridLayoutAnimationController.AnimationParameters) params.layoutAnimationParameters;
        if (p == null) params.layoutAnimationParameters = p = new android.view.animation.GridLayoutAnimationController.AnimationParameters();
        p.count = count;
        p.index = index;
        p.columnsCount = mNumColumns;
        p.rowsCount = count / mNumColumns;
        final int back = count - 1 - index;
        p.column = isStackFromBottom() ? mNumColumns - 1 - back % mNumColumns : index % mNumColumns;
        p.row = isStackFromBottom() ? p.rowsCount - 1 - back / mNumColumns : index / mNumColumns;
    }
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    public void onInitializeAccessibilityNodeInfoForItem(android.view.View p0, int p1, android.view.accessibility.AccessibilityNodeInfo p2) {}
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo p0) {}
    public boolean performAccessibilityActionInternal(int p0, android.os.Bundle p1) { return false; }
    public void smoothScrollByOffset(int p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.GridView p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.*;
import java.util.ArrayList;

public class ListView extends AbsListView {
    public class FixedViewInfo { public View view; public Object data; public boolean isSelectable; }
    ArrayList<FixedViewInfo> mHeaderViewInfos = new ArrayList<>(), mFooterViewInfos = new ArrayList<>();
    Drawable mDivider;
    int mDividerHeight;
    private boolean mHeaderDividersEnabled = true, mFooterDividersEnabled = true, mItemsCanFocus;
    private final boolean[] mIsScrap = new boolean[1];
    private final Rect mTempRect = new Rect();
    public ListView(Context c) { this(c, null); }
    public ListView(Context c, AttributeSet a) { this(c, a, android.R.attr.listViewStyle); }
    public ListView(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public ListView(Context c, AttributeSet attrs, int s, int r) {
        super(c, attrs, s, r);
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.ListView, s, r);
        CharSequence[] entries = a.getTextArray(megler.S.ListView_entries);
        if (entries != null) setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_list_item_1, entries));
        Drawable d = null;
        try { d = a.getDrawable(megler.S.ListView_divider); } catch (RuntimeException e) {}
        if (d != null) setDivider(d);
        int dh = a.getDimensionPixelSize(megler.S.ListView_dividerHeight, 0);
        if (dh != 0) setDividerHeight(dh);
        mHeaderDividersEnabled = a.getBoolean(megler.S.ListView_headerDividersEnabled, true);
        mFooterDividersEnabled = a.getBoolean(megler.S.ListView_footerDividersEnabled, true);
        a.recycle();
    }
    public int getMaxScrollAmount() { return (int) (0.33f * (mBottom - mTop)); }
    public void addHeaderView(View v, Object data, boolean isSelectable) {
        final FixedViewInfo info = new FixedViewInfo(); info.view = v; info.data = data; info.isSelectable = isSelectable;
        mHeaderViewInfos.add(info);
        if (mAdapter != null) { if (!(mAdapter instanceof HeaderViewListAdapter)) wrapHeaderListAdapterInternal(); if (mDataSetObserver != null) mDataSetObserver.onChanged(); }
    }
    public void addHeaderView(View v) { addHeaderView(v, null, true); }
    public int getHeaderViewsCount() { return mHeaderViewInfos.size(); }
    public boolean removeHeaderView(View v) { if (mHeaderViewInfos.size() > 0) { boolean result = false; if (mAdapter != null && ((HeaderViewListAdapter) mAdapter).removeHeader(v)) { if (mDataSetObserver != null) mDataSetObserver.onChanged(); result = true; } removeFixedViewInfo(v, mHeaderViewInfos); return result; } return false; }
    private void removeFixedViewInfo(View v, ArrayList<FixedViewInfo> where) { for (int i = 0; i < where.size(); i++) if (where.get(i).view == v) { where.remove(i); break; } }
    public void addFooterView(View v, Object data, boolean isSelectable) {
        final FixedViewInfo info = new FixedViewInfo(); info.view = v; info.data = data; info.isSelectable = isSelectable;
        mFooterViewInfos.add(info);
        if (mAdapter != null) { if (!(mAdapter instanceof HeaderViewListAdapter)) wrapHeaderListAdapterInternal(); if (mDataSetObserver != null) mDataSetObserver.onChanged(); }
    }
    public void addFooterView(View v) { addFooterView(v, null, true); }
    public int getFooterViewsCount() { return mFooterViewInfos.size(); }
    public boolean removeFooterView(View v) { if (mFooterViewInfos.size() > 0) { boolean result = false; if (mAdapter != null && ((HeaderViewListAdapter) mAdapter).removeFooter(v)) { if (mDataSetObserver != null) mDataSetObserver.onChanged(); result = true; } removeFixedViewInfo(v, mFooterViewInfos); return result; } return false; }
    @Override public ListAdapter getAdapter() { return mAdapter; }
    @Override protected boolean canAnimate() { return super.canAnimate() && mItemCount > 0; }
    private void wrapHeaderListAdapterInternal() { mAdapter = new HeaderViewListAdapter(mHeaderViewInfos, mFooterViewInfos, mAdapter); }
    @Override public void setAdapter(ListAdapter adapter) {
        if (mHeaderViewInfos.size() > 0 || mFooterViewInfos.size() > 0) adapter = new HeaderViewListAdapter(mHeaderViewInfos, mFooterViewInfos, adapter);
        super.setAdapter(adapter);
    }
    public Drawable getDivider() { return mDivider; }
    public void setDivider(Drawable d) { mDividerHeight = d != null ? d.getIntrinsicHeight() : 0; mDivider = d; requestLayout(); invalidate(); }
    public int getDividerHeight() { return mDividerHeight; }
    public void setDividerHeight(int h) { mDividerHeight = h; requestLayout(); invalidate(); }
    public void setHeaderDividersEnabled(boolean e) { mHeaderDividersEnabled = e; invalidate(); }
    public boolean areHeaderDividersEnabled() { return mHeaderDividersEnabled; }
    public void setFooterDividersEnabled(boolean e) { mFooterDividersEnabled = e; invalidate(); }
    public boolean areFooterDividersEnabled() { return mFooterDividersEnabled; }
    public void setItemsCanFocus(boolean f) { mItemsCanFocus = f; if (!f) setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS); }
    public boolean getItemsCanFocus() { return mItemsCanFocus; }
    public void setOverscrollHeader(Drawable d) {} public void setOverscrollFooter(Drawable d) {}
    public long[] getCheckItemIds() { return getCheckedItemIds(); }
    @Override public void setSelection(int position) { setSelectionFromTop(position, 0); }
    public void smoothScrollByOffset(int offset) { smoothScrollToPosition(Math.max(0, Math.min(mItemCount - 1, mFirstPosition + offset))); }
    @Override protected void onMeasure(int ws, int hs) {
        super.onMeasure(ws, hs);
        int widthMode = MeasureSpec.getMode(ws), heightMode = MeasureSpec.getMode(hs), widthSize = MeasureSpec.getSize(ws), heightSize = MeasureSpec.getSize(hs);
        int childWidth = 0, childHeight = 0, childState = 0;
        mItemCount = mAdapter == null ? 0 : mAdapter.getCount();
        if (mItemCount > 0 && (widthMode == MeasureSpec.UNSPECIFIED || heightMode == MeasureSpec.UNSPECIFIED)) {
            final View child = obtainView(0, mIsScrap);
            measureScrapChild(child, 0, ws, heightSize);
            childWidth = child.getMeasuredWidth(); childHeight = child.getMeasuredHeight();
            childState = combineMeasuredStates(childState, child.getMeasuredState());
            mRecycler.addScrapView(child, 0);
        }
        if (widthMode == MeasureSpec.UNSPECIFIED) widthSize = mListPadding.left + mListPadding.right + childWidth + getVerticalScrollbarWidth();
        else widthSize |= (childState & MEASURED_STATE_MASK);
        if (heightMode == MeasureSpec.UNSPECIFIED) heightSize = mListPadding.top + mListPadding.bottom + childHeight + getVerticalFadingEdgeLength() * 2;
        if (heightMode == MeasureSpec.AT_MOST) heightSize = measureHeightOfChildren(ws, 0, -1, heightSize, -1);
        setMeasuredDimension(widthSize, heightSize);
        mWidthMeasureSpec = ws;
    }
    private void measureScrapChild(View child, int position, int ws, int heightHint) {
        LayoutParams p = (LayoutParams) child.getLayoutParams();
        if (p == null) { p = (LayoutParams) generateDefaultLayoutParams(); child.setLayoutParams(p); }
        p.viewType = mAdapter.getItemViewType(position);
        p.forceAdd = true;
        final int childWidthSpec = ViewGroup.getChildMeasureSpec(ws, mListPadding.left + mListPadding.right, p.width);
        final int lpHeight = p.height;
        final int childHeightSpec = lpHeight > 0 ? MeasureSpec.makeMeasureSpec(lpHeight, MeasureSpec.EXACTLY) : MeasureSpec.makeSafeMeasureSpec(heightHint, MeasureSpec.UNSPECIFIED);
        child.measure(childWidthSpec, childHeightSpec);
    }
    final int measureHeightOfChildren(int ws, int startPosition, int endPosition, final int maxHeight, int disallowPartialChildPosition) {
        final ListAdapter adapter = mAdapter;
        if (adapter == null) return mListPadding.top + mListPadding.bottom;
        int returnedHeight = mListPadding.top + mListPadding.bottom;
        final int dividerHeight = mDividerHeight;
        int prevHeightWithoutPartialChild = 0;
        endPosition = endPosition == -1 ? adapter.getCount() - 1 : endPosition;
        for (int i = startPosition; i <= endPosition; ++i) {
            View child = obtainView(i, mIsScrap);
            measureScrapChild(child, i, ws, maxHeight);
            if (i > 0) returnedHeight += dividerHeight;
            mRecycler.addScrapView(child, -1);
            returnedHeight += child.getMeasuredHeight();
            if (returnedHeight >= maxHeight) return (disallowPartialChildPosition >= 0 && i > disallowPartialChildPosition && prevHeightWithoutPartialChild > 0 && returnedHeight != maxHeight) ? prevHeightWithoutPartialChild : maxHeight;
            if (disallowPartialChildPosition >= 0 && i >= disallowPartialChildPosition) prevHeightWithoutPartialChild = returnedHeight;
        }
        return returnedHeight;
    }
    @Override int findMotionRow(int y) {
        int childCount = getChildCount();
        if (childCount > 0) {
            if (!mStackFromBottom) { for (int i = 0; i < childCount; i++) { View v = getChildAt(i); if (y <= v.getBottom()) return mFirstPosition + i; } }
            else { for (int i = childCount - 1; i >= 0; i--) { View v = getChildAt(i); if (y >= v.getTop()) return mFirstPosition + i; } }
        }
        return INVALID_POSITION;
    }
    @Override protected void layoutChildren() {
        final boolean blockLayoutRequests = mBlockLayoutRequests;
        if (blockLayoutRequests) return;
        mBlockLayoutRequests = true;
        try {
            invalidate();
            if (mAdapter == null) { resetList(); invokeOnItemScrollListener(); return; }
            final int childrenTop = mListPadding.top, childrenBottom = mBottom - mTop - mListPadding.bottom;
            final int childCount = getChildCount(), shown = mFirstPosition;             /* (the rows there are this one's and the next ones', wherever the list goes) */
            int topOffset = childCount > 0 ? getChildAt(0).getTop() : childrenTop;
            if (mDataChanged) handleDataChanged();
            mItemCount = mAdapter.getCount();
            if (mItemCount == 0) { resetList(); invokeOnItemScrollListener(); return; }
            setSelectedPositionInt(mNextSelectedPosition);
            int first = mFirstPosition;
            final boolean moved = mNeedSync;
            if (moved) { first = Math.min(mSyncPosition, mItemCount - 1); topOffset = meglerSync(first); }
            // every child back to the recycler, then fill again from the first position
            for (int i = 0; i < childCount; i++) {
                View c = getChildAt(i);
                LayoutParams lp = (LayoutParams) c.getLayoutParams();
                if (lp != null && lp.viewType == ITEM_VIEW_TYPE_HEADER_OR_FOOTER) continue;
                mRecycler.addScrapView(c, shown + i);
            }
            detachAllViewsFromParent();
            for (int i = 0; i < childCount; i++) {}
            mRecycler.removeSkippedScrap();
            if (mScrollToEnd || first >= mItemCount) {
                mScrollToEnd = false;
                fillUp(mItemCount - 1, childrenBottom);
                adjustViewsUpOrDown();
            } else if (mStackFromBottom && childCount == 0 && !moved) {
                fillUp(mItemCount - 1, childrenBottom);
                adjustViewsUpOrDown();
            } else {
                mFirstPosition = Math.max(0, first);
                fillDown(mFirstPosition, topOffset);
                if (mFirstPosition > 0) fillUp(mFirstPosition - 1, topOffset - mDividerHeight);       /* those above it, where it is not at the top */
                correctTooLow();
                adjustViewsUpOrDown();
            }
            detachLeftoverScrap();
            layoutSelection(mItemsCanFocus);
            mDataChanged = false;
            setNextSelectedPositionInt(mSelectedPosition);
            updateOnScreenCheckedViews();
            checkSelectionChanged();
            invokeOnItemScrollListener();
        } finally {
            mBlockLayoutRequests = false;
        }
    }
    private void detachLeftoverScrap() {
        // views the recycler still holds were detached from the parent; make sure they are out of the window
        java.util.ArrayList<View> l = new java.util.ArrayList<>();
        mRecycler.reclaimScrapViews(l);
        for (View v : l) if (v.getParent() == null && v.isAttachedToWindow()) v.meglerDetach();
    }
    /** After filling from the top, a list that ends above the bottom edge moves down (when items are above), so the last item touches the bottom. */
    private void correctTooLow() {
        final int childCount = getChildCount();
        if (childCount == 0) return;
        final int lastPosition = mFirstPosition + childCount - 1;
        if (lastPosition != mItemCount - 1) return;
        final View lastChild = getChildAt(childCount - 1);
        final int lastBottom = lastChild.getBottom(), end = (mBottom - mTop) - mListPadding.bottom;
        int bottomOffset = end - lastBottom;
        View firstChild = getChildAt(0);
        final int firstTop = firstChild.getTop();
        if (bottomOffset > 0 && (mFirstPosition > 0 || firstTop < mListPadding.top)) {
            if (mFirstPosition == 0) bottomOffset = Math.min(bottomOffset, mListPadding.top - firstTop);
            offsetChildrenTopAndBottom(bottomOffset);
            if (mFirstPosition > 0) { fillUp(mFirstPosition - 1, getChildAt(0).getTop() - mDividerHeight); adjustViewsUpOrDown(); }
        }
    }
    private void adjustViewsUpOrDown() {
        final int childCount = getChildCount();
        if (childCount == 0) return;
        int delta;
        if (!mStackFromBottom) { View child = getChildAt(0); delta = child.getTop() - mListPadding.top; if (mFirstPosition != 0) delta -= mDividerHeight; if (delta < 0) delta = 0; }
        else { View child = getChildAt(childCount - 1); delta = child.getBottom() - (getHeight() - mListPadding.bottom); if (mFirstPosition + childCount < mItemCount) delta += mDividerHeight; if (delta > 0) delta = 0; }
        if (delta != 0) offsetChildrenTopAndBottom(-delta);
    }
    @Override void fillGap(boolean down) {
        final int count = getChildCount();
        if (down) { final int startOffset = count > 0 ? getChildAt(count - 1).getBottom() + mDividerHeight : mListPadding.top; fillDown(mFirstPosition + count, startOffset); }
        else { final int startOffset = count > 0 ? getChildAt(0).getTop() - mDividerHeight : getHeight() - mListPadding.bottom; fillUp(mFirstPosition - 1, startOffset); }
    }
    private void fillDown(int pos, int nextTop) {
        int end = mBottom - mTop - mListPadding.bottom;
        while (nextTop < end && pos < mItemCount) {
            View child = makeAndAddView(pos, nextTop, true);
            nextTop = child.getBottom() + mDividerHeight;
            pos++;
        }
    }
    private void fillUp(int pos, int nextBottom) {
        int end = mListPadding.top;
        while (nextBottom > end && pos >= 0) {
            View child = makeAndAddView(pos, nextBottom, false);
            nextBottom = child.getTop() - mDividerHeight;
            pos--;
        }
        mFirstPosition = pos + 1;
    }
    private View makeAndAddView(int position, int y, boolean flow) {
        final View child = obtainView(position, mIsScrap);
        setupChild(child, position, y, flow, mListPadding.left);
        return child;
    }
    private void setupChild(View child, int position, int y, boolean flowDown, int childrenLeft) {
        LayoutParams p = (LayoutParams) child.getLayoutParams();
        if (p == null) p = (LayoutParams) generateDefaultLayoutParams();
        p.viewType = mAdapter.getItemViewType(position);
        if (child.getParent() == this) detachViewFromParent(child);
        if (child.getParent() != null) ((ViewGroup) child.getParent()).removeView(child);
        /* The state first: what is added is at once drawn as it says (View.onAttachedToWindow), a tick is not drawn anew in every row that comes. */
        setupChildChecked(child, position);
        addViewInLayout(child, flowDown ? -1 : 0, p, true);
        meglerJump(child, mIsScrap[0], position);
        int childWidthSpec = ViewGroup.getChildMeasureSpec(mWidthMeasureSpec, mListPadding.left + mListPadding.right, p.width);
        int lpHeight = p.height;
        int childHeightSpec = lpHeight > 0 ? MeasureSpec.makeMeasureSpec(lpHeight, MeasureSpec.EXACTLY) : MeasureSpec.makeSafeMeasureSpec(getMeasuredHeight(), MeasureSpec.UNSPECIFIED);
        child.measure(childWidthSpec, childHeightSpec);
        final int w = child.getMeasuredWidth(), h = child.getMeasuredHeight(), childTop = flowDown ? y : y - h;
        child.layout(childrenLeft, childTop, childrenLeft + w, childTop + h);
    }
    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        final int dividerHeight = mDividerHeight;
        if (dividerHeight > 0 && mDivider != null) {
            final Rect bounds = mTempRect;
            bounds.left = mPaddingLeft; bounds.right = mRight - mLeft - mPaddingRight;
            final int count = getChildCount(), headerCount = getHeaderViewsCount(), itemCount = mItemCount, footerLimit = itemCount - mFooterViewInfos.size();
            for (int i = 0; i < count; i++) {
                final int itemIndex = mFirstPosition + i;
                final boolean isHeader = itemIndex < headerCount, isFooter = itemIndex >= footerLimit;
                if ((mHeaderDividersEnabled || !isHeader) && (mFooterDividersEnabled || !isFooter) && itemIndex < itemCount - 1) {
                    final View child = getChildAt(i);
                    bounds.top = child.getBottom(); bounds.bottom = bounds.top + dividerHeight;
                    mDivider.setBounds(bounds); mDivider.draw(canvas);
                }
            }
        }
    }
    // ---- keys: the selection goes from row to row (Android's commonKey and what it calls)
    @Override public boolean onKeyDown(int code, KeyEvent e) { return selectionKey(code, 1, e) || super.onKeyDown(code, e); }
    @Override public boolean onKeyMultiple(int code, int count, KeyEvent e) { return selectionKey(code, count, e) || super.onKeyMultiple(code, count, e); }
    /* (What has the focus in a row leaves a key to the list where it does nothing with it.) */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        return super.dispatchKeyEvent(e) || getFocusedChild() != null && e.getAction() == KeyEvent.ACTION_DOWN && onKeyDown(e.getKeyCode(), e);
    }
    private boolean selectionKey(int code, int count, KeyEvent e) {
        if (mAdapter == null || !isAttachedToWindow()) return false;
        if (mDataChanged) layoutChildren();
        if (confirmed(code, e)) return true;
        final boolean plain = e.hasNoModifiers(), alt = e.hasModifiers(KeyEvent.META_ALT_ON);
        switch (code) {
        case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: {
            final int way = code == KeyEvent.KEYCODE_DPAD_UP ? FOCUS_UP : FOCUS_DOWN;
            if (alt) return resurrectSelectionIfNeeded() || fullScroll(way);
            if (!plain) return false;
            boolean moved = resurrectSelectionIfNeeded();
            if (!moved) while (count-- > 0 && arrowScroll(way)) moved = true;
            return moved;
        }
        case KeyEvent.KEYCODE_DPAD_LEFT: return plain && sideways(FOCUS_LEFT);
        case KeyEvent.KEYCODE_DPAD_RIGHT: return plain && sideways(FOCUS_RIGHT);
        case KeyEvent.KEYCODE_PAGE_UP: return (plain || alt) && (resurrectSelectionIfNeeded() || (alt ? fullScroll(FOCUS_UP) : pageScroll(FOCUS_UP)));
        case KeyEvent.KEYCODE_PAGE_DOWN: return (plain || alt) && (resurrectSelectionIfNeeded() || (alt ? fullScroll(FOCUS_DOWN) : pageScroll(FOCUS_DOWN)));
        case KeyEvent.KEYCODE_MOVE_HOME: return plain && (resurrectSelectionIfNeeded() || fullScroll(FOCUS_UP));
        case KeyEvent.KEYCODE_MOVE_END: return plain && (resurrectSelectionIfNeeded() || fullScroll(FOCUS_DOWN));
        case KeyEvent.KEYCODE_TAB:
            if (plain) return resurrectSelectionIfNeeded() || arrowScroll(FOCUS_DOWN);
            return e.hasModifiers(KeyEvent.META_SHIFT_ON) && (resurrectSelectionIfNeeded() || arrowScroll(FOCUS_UP));
        }
        return false;
    }
    @Override int lookForSelectablePosition(int position, boolean down) {
        if (mAdapter == null || isInTouchMode()) return INVALID_POSITION;
        final int count = mAdapter.getCount();
        if (down) { position = Math.max(0, position); while (position < count && !mAdapter.isEnabled(position)) position++; }
        else { position = Math.min(position, count - 1); while (position >= 0 && !mAdapter.isEnabled(position)) position--; }
        return position >= 0 && position < count ? position : INVALID_POSITION;
    }
    /* The one there, or the first after it that way that can be; where none is, the last before it on the way from the selected one. */
    private int lookForSelectablePositionAfter(int current, int position, boolean down) {
        if (mAdapter == null || isInTouchMode()) return INVALID_POSITION;
        final int after = lookForSelectablePosition(position, down), count = mAdapter.getCount();
        if (after != INVALID_POSITION) return after;
        current = Math.max(-1, Math.min(current, count - 1));
        if (down) { position = Math.min(position - 1, count - 1); while (position > current && !mAdapter.isEnabled(position)) position--; return position <= current ? INVALID_POSITION : position; }
        position = Math.max(0, position + 1);
        while (position < current && !mAdapter.isEnabled(position)) position++;
        return position >= current ? INVALID_POSITION : position;
    }
    boolean pageScroll(int direction) {
        final boolean down = direction == FOCUS_DOWN;
        final int rows = getChildCount(), next = down ? Math.min(mItemCount - 1, mSelectedPosition + rows - 1) : Math.max(0, mSelectedPosition - rows - 1);
        final int position = next < 0 ? next : lookForSelectablePositionAfter(mSelectedPosition, next, down);
        if (position < 0) return false;
        select(position, down && position > mItemCount - rows ? TO_LAST : !down && position < rows ? TO_FIRST : mPaddingTop + getVerticalFadingEdgeLength());
        return true;
    }
    boolean fullScroll(int direction) {
        final boolean up = direction == FOCUS_UP;
        if (up ? mSelectedPosition == 0 : mSelectedPosition >= mItemCount - 1) return false;
        final int position = lookForSelectablePositionAfter(mSelectedPosition, up ? 0 : mItemCount - 1, up);
        if (position >= 0) select(position, up ? TO_FIRST : TO_LAST);
        return true;
    }
    /** The focus within a row, left or right; a key that would take it out of the row to something else in the list does nothing. */
    private boolean sideways(int direction) {
        final View row = getSelectedView();
        if (!mItemsCanFocus || row == null || !row.hasFocus() || !(row instanceof ViewGroup)) return false;
        final View had = row.findFocus(), next = FocusFinder.getInstance().findNextFocus((ViewGroup) row, had, direction);
        if (next != null) {
            Rect r = null;
            if (had != null) { had.getFocusedRect(r = mTempRect); offsetDescendantRectToMyCoords(had, r); offsetRectIntoDescendantCoords(next, r); }
            if (next.requestFocus(direction, r)) return true;
        }
        final View beyond = FocusFinder.getInstance().findNextFocus((ViewGroup) getRootView(), had, direction);
        return beyond != null && within(beyond);
    }
    private boolean within(View v) { for (ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == this) return true; return false; }
    private boolean arrowScroll(int direction) {
        if (getChildCount() <= 0) return false;
        final boolean blocked = mBlockLayoutRequests, in = mInLayout;
        mInLayout = true;
        try {
            final boolean moved = arrowScrollImpl(direction);
            if (moved) playSoundEffect(SoundEffectConstants.getContantForFocusDirection(direction));
            return moved;
        } finally { mInLayout = in; mBlockLayoutRequests = blocked; }
    }
    /* What of the next row is to be seen under or over the selected one. */
    private int preview() { return Math.max(2, getVerticalFadingEdgeLength()); }
    private int mFocusPosition, mFocusScroll;             /* where focusRow took the focus: its row, and how far the list is to go for it */
    private boolean arrowScrollImpl(int direction) {
        View row = getSelectedView();
        int at = mSelectedPosition, next = nextSelected(row, at, direction), scroll = toScroll(direction, next);
        final boolean focused = mItemsCanFocus && focusRow(direction);
        if (focused) { next = mFocusPosition; scroll = mFocusScroll; }
        boolean changed = focused;
        if (next != INVALID_POSITION) {
            final View to = getChildAt(next - mFirstPosition);
            if (row != null) row.setSelected(false);
            if (to != null) to.setSelected(!focused);
            setSelectedPositionInt(next);
            setNextSelectedPositionInt(next);
            row = getSelectedView();
            at = next;
            final View f = getFocusedChild();
            if (mItemsCanFocus && !focused && f != null) f.clearFocus();
            changed = true;
            checkSelectionChanged();
        }
        if (scroll > 0) { trackMotionScroll(direction == FOCUS_UP ? scroll : -scroll, direction == FOCUS_UP ? scroll : -scroll); changed = true; }
        if (mItemsCanFocus && !focused && row != null && row.hasFocus()) {
            final View f = row.findFocus();
            if (f != null && (!within(f) || distance(f) > 0)) f.clearFocus();
        }
        if (next == INVALID_POSITION && row != null && !within(row)) {
            /* (Scrolled off: selected no more, and no key brings it back.) */
            row = null;
            hideSelector();
            mResurrectToPosition = INVALID_POSITION;
        }
        if (!changed) return false;
        if (row != null) {
            mSelectorPosition = at;
            if (row.hasFocus()) mSelectorRect.setEmpty(); else positionSelector(row);
            mSelectedTop = row.getTop();
        }
        refreshDrawableState();
        invalidate();
        if (scroll <= 0) invokeOnItemScrollListener();
        return true;
    }
    private int nextSelected(View row, int at, int direction) {
        final int last = mFirstPosition + getChildCount() - 1;
        int next;
        if (direction == FOCUS_DOWN) {
            if (row == null || row.getBottom() > getHeight() - mListPadding.bottom) return INVALID_POSITION;
            next = at != INVALID_POSITION && at >= mFirstPosition ? at + 1 : mFirstPosition;
        } else {
            if (row == null || row.getTop() < mListPadding.top) return INVALID_POSITION;
            next = at != INVALID_POSITION && at <= last ? at - 1 : last;
        }
        return next < 0 || next >= mAdapter.getCount() ? INVALID_POSITION : lookForSelectablePosition(next, direction == FOCUS_DOWN);
    }
    /* How far the list goes for a row to be selected (or for none: on by as much as it may), the rows as far as that one put there first. */
    private int toScroll(int direction, int next) {
        final int bottom = getHeight() - mListPadding.bottom, top = mListPadding.top;
        int n = getChildCount();
        if (direction == FOCUS_DOWN) {
            final int i = next != INVALID_POSITION ? next - mFirstPosition : n - 1;
            for (; n <= i; n++) makeAndAddView(mFirstPosition + n, getChildAt(n - 1).getBottom() + mDividerHeight, true);
            final View v = getChildAt(i);
            final int goal = bottom - (mFirstPosition + i < mItemCount - 1 ? preview() : 0);
            if (v.getBottom() <= goal || next != INVALID_POSITION && goal - v.getTop() >= getMaxScrollAmount()) return 0;
            int by = v.getBottom() - goal;
            if (mFirstPosition + n == mItemCount) by = Math.min(by, getChildAt(n - 1).getBottom() - bottom);
            return Math.min(by, getMaxScrollAmount());
        }
        while (next != INVALID_POSITION && next < mFirstPosition) { final int y = getChildAt(0).getTop() - mDividerHeight; makeAndAddView(--mFirstPosition, y, false); }
        final int i = next != INVALID_POSITION ? next - mFirstPosition : 0;
        final View v = getChildAt(i);
        final int goal = top + (mFirstPosition + i > 0 ? preview() : 0);
        if (v.getTop() >= goal || next != INVALID_POSITION && v.getBottom() - goal >= getMaxScrollAmount()) return 0;
        int by = goal - v.getTop();
        if (mFirstPosition == 0) by = Math.min(by, top - getChildAt(0).getTop());
        return Math.min(by, getMaxScrollAmount());
    }
    /* In a list whose rows may have the focus: the next thing that way that can have it does, unless a row that can be selected lies before it, or it is too far. */
    private boolean focusRow(int direction) {
        final View row = getSelectedView();
        final boolean down = direction == FOCUS_DOWN;
        final View to;
        if (row != null && row.hasFocus()) to = FocusFinder.getInstance().findNextFocus(this, row.findFocus(), direction);
        else {
            int y = down ? mListPadding.top + (mFirstPosition > 0 ? preview() : 0) : getHeight() - mListPadding.bottom - (mFirstPosition + getChildCount() - 1 < mItemCount ? preview() : 0);
            if (row != null) y = down ? Math.max(y, row.getTop()) : Math.min(y, row.getBottom());
            mTempRect.set(0, y, 0, y);
            to = FocusFinder.getInstance().findNextFocusFromRect(this, mTempRect, direction);
        }
        if (to == null) return false;
        int in = INVALID_POSITION;
        for (int i = getChildCount() - 1; i >= 0 && in < 0; i--) if (getChildAt(i) == to || holds(getChildAt(i), to)) in = mFirstPosition + i;
        if (in < 0) return false;
        if (mSelectedPosition != INVALID_POSITION && in != mSelectedPosition) {
            final int before = onScreen(down);
            if (before != INVALID_POSITION && (down ? before < in : before > in)) return false;
        }
        to.getDrawingRect(mTempRect);
        offsetDescendantRectToMyCoords(to, mTempRect);
        int by = 0;
        final int bottom = getHeight() - mListPadding.bottom;
        if (!down && mTempRect.top < mListPadding.top) by = mListPadding.top - mTempRect.top + (in > 0 ? preview() : 0);
        else if (down && mTempRect.bottom > bottom) by = mTempRect.bottom - bottom + (in < mItemCount - 1 ? preview() : 0);
        if (by >= getMaxScrollAmount()) { if (distance(to) >= getMaxScrollAmount()) return false; by = getMaxScrollAmount(); }
        to.requestFocus(direction);
        mFocusPosition = in;
        mFocusScroll = by;
        return true;
    }
    private static boolean holds(View c, View v) { for (ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == c) return true; return false; }
    /* The next row that can be selected of those on the screen. */
    private int onScreen(boolean down) {
        final int first = mFirstPosition, last = getLastVisiblePosition();
        if (down) for (int i = Math.max(first, mSelectedPosition != INVALID_POSITION ? mSelectedPosition + 1 : first); i <= last; i++) { if (mAdapter.isEnabled(i) && getChildAt(i - first).getVisibility() == VISIBLE) return i; }
        else for (int i = Math.min(last, mSelectedPosition != INVALID_POSITION ? mSelectedPosition - 1 : last); i >= first; i--) if (mAdapter.isEnabled(i) && getChildAt(i - first).getVisibility() == VISIBLE) return i;
        return INVALID_POSITION;
    }
    /* How far a view is out of the list. */
    private int distance(View v) {
        v.getDrawingRect(mTempRect);
        offsetDescendantRectToMyCoords(v, mTempRect);
        final int bottom = getHeight() - mListPadding.bottom;
        return mTempRect.bottom < mListPadding.top ? mListPadding.top - mTempRect.bottom : Math.max(0, mTempRect.top - bottom);
    }
    /** The focus comes: to the row nearest to where it was. */
    @Override protected void onFocusChanged(boolean gain, int direction, Rect from) {
        super.onFocusChanged(gain, direction, from);
        int best = -1, top = 0, least = Integer.MAX_VALUE;
        if (mAdapter != null && gain && from != null) {
            from.offset(mScrollX, mScrollY);
            for (int i = 0; i < getChildCount() && mFirstPosition + i < mAdapter.getCount(); i++) {
                if (!mAdapter.isEnabled(mFirstPosition + i)) continue;
                final View v = getChildAt(i);
                v.getDrawingRect(mTempRect);
                offsetDescendantRectToMyCoords(v, mTempRect);
                final int d = getDistance(from, mTempRect, direction);
                if (d < least) { least = d; best = i; top = v.getTop(); }
            }
        }
        if (best >= 0) setSelectionFromTop(mFirstPosition + best, top - mListPadding.top); else requestLayout();
    }
    @Override public CharSequence getAccessibilityClassName() { return ListView.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    protected void dispatchDataSetObserverOnChangedInternal() {}
    protected void encodeProperties(android.view.ViewHierarchyEncoder p0) {}
    protected android.view.View findViewByPredicateTraversal(java.util.function.Predicate p0, android.view.View p1) { return null; }
    public android.graphics.drawable.Drawable getOverscrollFooter() { return null; }
    public android.graphics.drawable.Drawable getOverscrollHeader() { return null; }
    public void onInitializeAccessibilityNodeInfoForItem(android.view.View p0, int p1, android.view.accessibility.AccessibilityNodeInfo p2) {}
    public void onInitializeAccessibilityNodeInfoInternal(android.view.accessibility.AccessibilityNodeInfo p0) {}
    public boolean performAccessibilityActionInternal(int p0, android.os.Bundle p1) { return false; }
    protected boolean recycleOnMeasure() { return false; }
    public void setSelectionAfterHeaderView() {}
    protected android.widget.HeaderViewListAdapter wrapHeaderListAdapterInternal(java.util.ArrayList p0, java.util.ArrayList p1, android.widget.ListAdapter p2) { return null; }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.ListView p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

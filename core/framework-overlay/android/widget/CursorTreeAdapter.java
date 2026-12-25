package android.widget;

import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.database.DataSetObserver;
import android.os.Handler;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;

/**
 * Megler: an ExpandableListView's groups from one cursor and each group's children from another, asked for as the group is opened, as Android's. A group's cursor is
 * given back when the group is closed or the data changes; each cursor's "_id" is its rows' id.
 */
public abstract class CursorTreeAdapter extends BaseExpandableListAdapter implements Filterable, CursorFilter.CursorFilterClient {
    private Context mContext;
    private Handler mHandler;
    private boolean mAutoRequery;
    private Rows mGroups;
    private SparseArray<Rows> mChildren;
    private CursorFilter mCursorFilter;
    private FilterQueryProvider mFilterQueryProvider;
    public CursorTreeAdapter(Cursor cursor, Context context) { init(cursor, context, true); }
    public CursorTreeAdapter(Cursor cursor, Context context, boolean autoRequery) { init(cursor, context, autoRequery); }
    private void init(Cursor cursor, Context context, boolean autoRequery) {
        mContext = context;
        mHandler = new Handler(android.os.Looper.myLooper() != null ? android.os.Looper.myLooper() : android.os.Looper.getMainLooper());
        mAutoRequery = autoRequery;
        mGroups = new Rows(cursor);
        mChildren = new SparseArray<>();
    }
    /* The children's of that group, asked for where there are none yet and `ask`; its cursor may come later (setChildrenCursor). */
    private synchronized Rows children(int group, boolean ask) {
        Rows r = mChildren.get(group);
        if (r == null) {
            if (mGroups.moveTo(group) == null) return null;
            r = new Rows(getChildrenCursor(mGroups.cursor));
            mChildren.put(group, r);
        }
        return r;
    }
    protected abstract Cursor getChildrenCursor(Cursor groupCursor);
    public void setGroupCursor(Cursor cursor) { mGroups.change(cursor, false); }
    public void setChildrenCursor(int groupPosition, Cursor cursor) {
        /* (Asked for here if they were not before, the groups' cursor's place left.) */
        final Rows r = children(groupPosition, false);
        if (r != null) r.change(cursor, false);
    }
    @Override public Cursor getChild(int group, int child) {
        final Rows r = children(group, true);
        return r == null ? null : r.moveTo(child);
    }
    @Override public long getChildId(int group, int child) {
        final Rows r = children(group, true);
        return r == null ? 0 : r.idOf(child);
    }
    @Override public int getChildrenCount(int group) {
        final Rows r = children(group, true);
        return mGroups.valid && r != null ? r.count() : 0;
    }
    @Override public Cursor getGroup(int group) { return mGroups.moveTo(group); }
    @Override public int getGroupCount() { return mGroups.count(); }
    @Override public long getGroupId(int group) { return mGroups.idOf(group); }
    @Override public View getGroupView(int group, boolean expanded, View old, ViewGroup parent) {
        final Cursor c = mGroups.moveTo(group);
        if (c == null) throw new IllegalStateException("this should only be called when the cursor is valid");
        final View v = old != null ? old : newGroupView(mContext, c, expanded, parent);
        bindGroupView(v, mContext, c, expanded);
        return v;
    }
    protected abstract View newGroupView(Context context, Cursor cursor, boolean isExpanded, ViewGroup parent);
    protected abstract void bindGroupView(View view, Context context, Cursor cursor, boolean isExpanded);
    @Override public View getChildView(int group, int child, boolean last, View old, ViewGroup parent) {
        final Rows r = children(group, true);
        final Cursor c = r == null ? null : r.moveTo(child);
        if (c == null) throw new IllegalStateException("this should only be called when the cursor is valid");
        final View v = old != null ? old : newChildView(mContext, c, last, parent);
        bindChildView(v, mContext, c, last);
        return v;
    }
    protected abstract View newChildView(Context context, Cursor cursor, boolean isLastChild, ViewGroup parent);
    protected abstract void bindChildView(View view, Context context, Cursor cursor, boolean isLastChild);
    @Override public boolean isChildSelectable(int group, int child) { return true; }
    @Override public boolean hasStableIds() { return true; }
    private synchronized void dropChildren() {
        for (int i = mChildren.size() - 1; i >= 0; i--) mChildren.valueAt(i).close();
        mChildren.clear();
    }
    @Override public void notifyDataSetChanged() { notifyDataSetChanged(true); }
    public void notifyDataSetChanged(boolean releaseCursors) {
        if (releaseCursors) dropChildren();
        super.notifyDataSetChanged();
    }
    @Override public void notifyDataSetInvalidated() {
        dropChildren();
        super.notifyDataSetInvalidated();
    }
    @Override public void onGroupCollapsed(int group) {
        synchronized (this) {
            final Rows r = mChildren.get(group);
            mChildren.remove(group);
            if (r != null) r.close();
        }
    }
    @Override public String convertToString(Cursor cursor) { return cursor == null ? "" : cursor.toString(); }
    @Override public Cursor runQueryOnBackgroundThread(CharSequence constraint) {
        return mFilterQueryProvider != null ? mFilterQueryProvider.runQuery(constraint) : mGroups.cursor;
    }
    @Override public Filter getFilter() {
        if (mCursorFilter == null) mCursorFilter = new CursorFilter(this);
        return mCursorFilter;
    }
    public FilterQueryProvider getFilterQueryProvider() { return mFilterQueryProvider; }
    public void setFilterQueryProvider(FilterQueryProvider p) { mFilterQueryProvider = p; }
    @Override public void changeCursor(Cursor cursor) { mGroups.change(cursor, true); }
    @Override public Cursor getCursor() { return mGroups.cursor; }

    /* One cursor's rows, and what is heard of their changes. */
    private final class Rows {
        Cursor cursor;
        boolean valid;
        private int mId;
        private final ContentObserver mContent = new ContentObserver(mHandler) {
            @Override public boolean deliverSelfNotifications() { return true; }
            @Override public void onChange(boolean selfChange) { if (mAutoRequery && cursor != null && !cursor.isClosed()) valid = cursor.requery(); }
        };
        private final DataSetObserver mData = new DataSetObserver() {
            @Override public void onChanged() {
                valid = true;
                notifyDataSetChanged();
            }
            @Override public void onInvalidated() {
                valid = false;
                notifyDataSetInvalidated();
            }
        };
        Rows(Cursor c) { take(c); }
        private void take(Cursor c) {
            cursor = c;
            valid = c != null;
            mId = c == null ? -1 : c.getColumnIndex("_id");
            if (c == null) return;
            c.registerContentObserver(mContent);
            c.registerDataSetObserver(mData);
        }
        void close() {
            if (cursor == null) return;
            cursor.unregisterContentObserver(mContent);
            cursor.unregisterDataSetObserver(mData);
            cursor.close();
            cursor = null;
            valid = false;
        }
        void change(Cursor c, boolean releaseCursors) {
            if (c == cursor) return;
            close();
            take(c);
            if (c != null) CursorTreeAdapter.this.notifyDataSetChanged(releaseCursors);
            else notifyDataSetInvalidated();
        }
        Cursor moveTo(int position) { return valid && cursor != null && cursor.moveToPosition(position) ? cursor : null; }
        int count() { return valid && cursor != null ? cursor.getCount() : 0; }
        long idOf(int position) { return moveTo(position) != null ? cursor.getLong(mId) : 0; }
    }
}

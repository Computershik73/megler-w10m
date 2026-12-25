package android.widget;

import android.content.Context;
import android.database.Cursor;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

/** Megler: a CursorTreeAdapter whose rows are layouts, one for a closed and an open group and one for a child and the last child, as Android's. */
public abstract class ResourceCursorTreeAdapter extends CursorTreeAdapter {
    private final int mClosedGroup, mOpenGroup, mChild, mLastChild;
    private final LayoutInflater mInflater;
    public ResourceCursorTreeAdapter(Context c, Cursor cursor, int collapsedGroupLayout, int expandedGroupLayout, int childLayout, int lastChildLayout) {
        super(cursor, c);
        mClosedGroup = collapsedGroupLayout;
        mOpenGroup = expandedGroupLayout;
        mChild = childLayout;
        mLastChild = lastChildLayout;
        mInflater = (LayoutInflater) c.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
    }
    public ResourceCursorTreeAdapter(Context c, Cursor cursor, int collapsedGroupLayout, int expandedGroupLayout, int childLayout) {
        this(c, cursor, collapsedGroupLayout, expandedGroupLayout, childLayout, childLayout);
    }
    public ResourceCursorTreeAdapter(Context c, Cursor cursor, int groupLayout, int childLayout) { this(c, cursor, groupLayout, groupLayout, childLayout, childLayout); }
    @Override public View newChildView(Context c, Cursor cursor, boolean last, ViewGroup parent) { return mInflater.inflate(last ? mLastChild : mChild, parent, false); }
    @Override public View newGroupView(Context c, Cursor cursor, boolean expanded, ViewGroup parent) { return mInflater.inflate(expanded ? mOpenGroup : mClosedGroup, parent, false); }
}

package android.widget;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.view.View;

/** Megler: a ResourceCursorTreeAdapter whose rows' views take the columns named for them, texts and pictures, as Android's. */
public abstract class SimpleCursorTreeAdapter extends ResourceCursorTreeAdapter {
    public interface ViewBinder { boolean setViewValue(View view, Cursor cursor, int columnIndex); }
    private final String[] mGroupNames, mChildNames;
    private final int[] mGroupViews, mChildViews;
    private ViewBinder mViewBinder;
    public SimpleCursorTreeAdapter(Context c, Cursor cursor, int collapsedGroupLayout, int expandedGroupLayout, String[] groupFrom, int[] groupTo, int childLayout,
            int lastChildLayout, String[] childFrom, int[] childTo) {
        super(c, cursor, collapsedGroupLayout, expandedGroupLayout, childLayout, lastChildLayout);
        mGroupNames = groupFrom;
        mGroupViews = groupTo;
        mChildNames = childFrom;
        mChildViews = childTo;
    }
    public SimpleCursorTreeAdapter(Context c, Cursor cursor, int collapsedGroupLayout, int expandedGroupLayout, String[] groupFrom, int[] groupTo, int childLayout,
            String[] childFrom, int[] childTo) {
        this(c, cursor, collapsedGroupLayout, expandedGroupLayout, groupFrom, groupTo, childLayout, childLayout, childFrom, childTo);
    }
    public SimpleCursorTreeAdapter(Context c, Cursor cursor, int groupLayout, String[] groupFrom, int[] groupTo, int childLayout, String[] childFrom, int[] childTo) {
        this(c, cursor, groupLayout, groupLayout, groupFrom, groupTo, childLayout, childLayout, childFrom, childTo);
    }
    public ViewBinder getViewBinder() { return mViewBinder; }
    public void setViewBinder(ViewBinder b) { mViewBinder = b; }
    private void bind(View row, Cursor c, String[] names, int[] views) {
        for (int i = 0; i < views.length; i++) {
            final View v = row.findViewById(views[i]);
            if (v == null) continue;
            final int column = c.getColumnIndexOrThrow(names[i]);
            if (mViewBinder != null && mViewBinder.setViewValue(v, c, column)) continue;
            final String text = c.getString(column) == null ? "" : c.getString(column);
            if (v instanceof TextView) setViewText((TextView) v, text);
            else if (v instanceof ImageView) setViewImage((ImageView) v, text);
            else throw new IllegalStateException("SimpleCursorTreeAdapter can bind values only to TextView and ImageView!");
        }
    }
    @Override protected void bindChildView(View v, Context c, Cursor cursor, boolean last) { bind(v, cursor, mChildNames, mChildViews); }
    @Override protected void bindGroupView(View v, Context c, Cursor cursor, boolean expanded) { bind(v, cursor, mGroupNames, mGroupViews); }
    /* (A picture's number among the app's resources, or where it is.) */
    protected void setViewImage(ImageView v, String value) {
        try { v.setImageResource(Integer.parseInt(value)); }
        catch (NumberFormatException e) { v.setImageURI(Uri.parse(value)); }
    }
    public void setViewText(TextView v, String text) { v.setText(text); }
}

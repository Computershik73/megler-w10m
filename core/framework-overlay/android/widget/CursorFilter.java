package android.widget;

import android.database.Cursor;

/** Megler: what a cursor's adapter filters by (CursorAdapter, CursorTreeAdapter): its query run off the main thread, its cursor changed for the answer, as Android's. */
class CursorFilter extends Filter {
    interface CursorFilterClient {
        CharSequence convertToString(Cursor cursor);
        Cursor runQueryOnBackgroundThread(CharSequence constraint);
        Cursor getCursor();
        void changeCursor(Cursor cursor);
    }
    private final CursorFilterClient mClient;
    CursorFilter(CursorFilterClient client) { mClient = client; }
    @Override public CharSequence convertResultToString(Object result) { return mClient.convertToString((Cursor) result); }
    @Override protected FilterResults performFiltering(CharSequence constraint) {
        final Cursor c = mClient.runQueryOnBackgroundThread(constraint);
        final FilterResults r = new FilterResults();
        r.count = c == null ? 0 : c.getCount();
        r.values = c;
        return r;
    }
    @Override protected void publishResults(CharSequence constraint, FilterResults r) {
        if (r.values != null && r.values != mClient.getCursor()) mClient.changeCursor((Cursor) r.values);
    }
}

package com.google.android.gsf.gservices;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import java.util.Map;
import java.util.TreeMap;

/**
 * Google's settings (GServices) as Google Services Framework's provider has them: read from its database into memory when it is
 * made and after a write of its own, and answered from there. What the provider of another process writes to the same database it
 * does not see by itself.
 *
 *   query   the names asked for, a row for each with its value or null; under the path "prefix" those that begin so
 *   update  main_diff: the values given set, those that are null taken away; whoever watches the settings is told
 */
public class GservicesProvider extends ContentProvider {
    private static final Uri SETTINGS = Uri.parse("content://com.google.android.gsf.gservices");
    private SQLiteOpenHelper helper;
    private volatile TreeMap<String, String> values = new TreeMap<>();

    @Override public boolean onCreate() {
        helper = new Settings(getContext());
        read();
        return true;
    }
    private static final class Settings extends SQLiteOpenHelper {
        Settings(Context c) { super(c, "gservices.db", null, 1); }
        @Override public void onCreate(SQLiteDatabase db) { db.execSQL("CREATE TABLE main (name TEXT PRIMARY KEY, value TEXT)"); }
        @Override public void onUpgrade(SQLiteDatabase db, int from, int to) { }
    }
    private void read() {
        TreeMap<String, String> now = new TreeMap<>();
        try (Cursor c = helper.getWritableDatabase().rawQuery("SELECT name, value FROM main", null)) {
            while (c.moveToNext()) now.put(c.getString(0), c.getString(1));
        }
        // (Among them a digest of them all, which Google's provider makes as it reads them, and writes where it is another.)
        String was = now.remove("digest"), digest = "1-" + Integer.toHexString(now.hashCode());
        now.put("digest", digest);
        if (!digest.equals(was)) helper.getWritableDatabase().execSQL("INSERT OR REPLACE INTO main (name, value) VALUES ('digest', ?)", new Object[] { digest });
        values = now;
    }

    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] names, String order) {
        MatrixCursor rows = new MatrixCursor(new String[] { "key", "value" });
        TreeMap<String, String> now = values;
        if (names == null) return rows;
        for (String name : names) {
            if (uri.getLastPathSegment() == null) rows.addRow(new Object[] { name, now.get(name) });
            else for (Map.Entry<String, String> e : now.tailMap(name).entrySet()) {
                if (!e.getKey().startsWith(name)) break;
                rows.addRow(new Object[] { e.getKey(), e.getValue() });
            }
        }
        return rows;
    }
    @Override public int update(Uri uri, ContentValues set, String where, String[] args) {
        if (!"main_diff".equals(uri.getLastPathSegment())) throw new UnsupportedOperationException(uri.toString());
        SQLiteDatabase db = helper.getWritableDatabase();
        for (String name : set.keySet()) {
            if (set.getAsString(name) == null) db.execSQL("DELETE FROM main WHERE name = ?", new Object[] { name });
            else db.execSQL("INSERT OR REPLACE INTO main (name, value) VALUES (?, ?)", new Object[] { name, set.getAsString(name) });
        }
        read();
        getContext().getContentResolver().notifyChange(SETTINGS, null);
        return 1;
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
}

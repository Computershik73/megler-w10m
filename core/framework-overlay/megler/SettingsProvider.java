package megler;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The settings by their addresses (content://settings/system, /secure and /global), as Android 14's SettingsProvider
 * (com.android.providers.settings) answers them: one setting by its name or a table whole, what else is asked refused with
 * its IllegalArgumentException, and call()'s methods ("GET_secure" and the rest), which is how Android's own Settings class
 * reads them and some libraries do themselves -- one that asks for ANDROID_ID that way got null, and a table whole was
 * empty. The values are android.provider.Settings' own (meglerGet, meglerPut), one for this process or the phone's.
 *
 * An app may write what it may there (Settings' notes: the phone's own settings are Android's Settings' alone); Android's
 * refusal of every write of Secure and Global by an app is not made, for Google Play services write there as the part of the
 * system they are, in the app's process.
 */
public final class SettingsProvider extends ContentProvider {
    public static final SettingsProvider INSTANCE = new SettingsProvider();
    private static final String[] COLUMNS = { Settings.NameValueTable._ID, Settings.NameValueTable.NAME, Settings.NameValueTable.VALUE };
    /* A query's selection: a name alone, as a parameter or in quotes, with brackets or without. */
    private static final Pattern BY_PARAMETER = Pattern.compile("\\s*(\\(\\s*)?name\\s*=\\s*\\?\\s*(\\)\\s*)?");
    private static final Pattern BY_NAME = Pattern.compile("\\s*(\\(\\s*)?name\\s*=\\s*(?:'([^']*)'|\"([^\"]*)\")\\s*(\\)\\s*)?");
    private static final String NO_MATCH = "\u0000";

    private SettingsProvider() {}
    @Override public boolean onCreate() { return true; }

    private static String table(Uri uri) {
        List<String> parts = uri.getPathSegments();
        if (parts.isEmpty()) throw new IllegalArgumentException("Invalid URI:" + uri);
        String name = parts.get(0);
        if ("system".equals(name) || "secure".equals(name) || "global".equals(name)) return name;
        throw new IllegalArgumentException("Bad root path: " + name);
    }

    /** The one setting an address and its selection name; null for all of the table, where that may be. */
    private static String name(Uri uri, String where, String[] args, boolean all) {
        List<String> parts = uri.getPathSegments();
        if (parts.size() == 1) {
            if (where != null && BY_PARAMETER.matcher(where).matches() && args != null && args.length == 1) return args[0] == null ? NO_MATCH : args[0];
            if (where != null) {
                java.util.regex.Matcher m = BY_NAME.matcher(where);
                if (m.matches()) return m.group(2) != null ? m.group(2) : m.group(3);
            }
            if (all && where == null && args == null) return null;
        } else if (parts.size() == 2 && where == null && args == null) {
            return parts.get(1);
        }
        throw new IllegalArgumentException("Supported SQL:\n"
            + "  uri content://some_table/some_property with null where and where args\n"
            + "  uri content://some_table with query name=? and single name as arg\n"
            + "  uri content://some_table with query name=some_name and null args\n"
            + "  but got - uri:" + uri + ", where:" + where + " whereArgs:" + Arrays.toString(args));
    }

    private static String get(String table, String name) {
        if ("system".equals(table)) return Settings.System.getString(null, name);
        if ("secure".equals(table)) return Settings.Secure.getString(null, name);
        return Settings.Global.getString(null, name);
    }
    private static boolean put(String table, String name, String value) {
        if (TextUtils.isEmpty(name)) return false;
        if ("system".equals(table)) return Settings.System.putString(null, name, value);
        if ("secure".equals(table)) return Settings.Secure.putString(null, name, value);
        return Settings.Global.putString(null, name, value);
    }

    @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String order) {
        String table = table(uri), name = name(uri, where, args, true);
        String[] columns = projection == null ? COLUMNS : projection;
        for (String c : columns) if (!Arrays.asList(COLUMNS).contains(c)) throw new IllegalArgumentException("Invalid column: " + c);
        MatrixCursor rows = new MatrixCursor(columns);
        int id = 0;
        for (Map.Entry<String, String> e : name == null ? Settings.meglerAll(table).entrySet() : NO_MATCH.equals(name) ? java.util.Collections.<String, String>emptyMap().entrySet() : one(name, get(table, name))) {
            Object[] row = new Object[columns.length];
            id++;
            for (int k = 0; k < columns.length; k++)
                row[k] = COLUMNS[0].equals(columns[k]) ? Integer.toString(id) : COLUMNS[1].equals(columns[k]) ? e.getKey() : e.getValue();
            rows.addRow(row);
        }
        return rows;
    }
    private static java.util.Set<Map.Entry<String, String>> one(String name, String value) {
        return value == null ? java.util.Collections.<String, String>emptyMap().entrySet() : java.util.Collections.singletonMap(name, value).entrySet();
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        String table = table(uri), name = values.getAsString("name");
        return put(table, name, values.getAsString("value")) ? Uri.parse("content://settings/" + table).buildUpon().appendPath(name).build() : null;
    }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
        String table = table(uri), name = name(uri, where, args, false);
        return !NO_MATCH.equals(name) && put(table, name, values.getAsString("value")) ? 1 : 0;
    }
    @Override public int delete(Uri uri, String where, String[] args) {
        String table = table(uri), name = name(uri, where, args, false);
        return !NO_MATCH.equals(name) && !TextUtils.isEmpty(name) && get(table, name) != null && put(table, name, null) ? 1 : 0;
    }
    @Override public String getType(Uri uri) {
        String table = table(uri), name = name(uri, null, null, true);
        return (TextUtils.isEmpty(name) ? "vnd.android.cursor.dir/" : "vnd.android.cursor.item/") + table;
    }

    /** "GET_system", "PUT_secure", "DELETE_global", "LIST_system" and so on: android.provider.Settings' own way to its provider. */
    @Override public Bundle call(String method, String name, Bundle args) {
        int cut = method == null ? -1 : method.indexOf('_');
        String what = cut < 0 ? "" : method.substring(0, cut), table = cut < 0 ? "" : method.substring(cut + 1);
        if ("system".equals(table) || "secure".equals(table) || "global".equals(table)) {
            Bundle b = new Bundle();
            switch (what) {
                case "GET":
                    b.putString(Settings.NameValueTable.VALUE, get(table, name));
                    return b;
                case "PUT":
                    put(table, name, args == null ? null : args.getString(Settings.NameValueTable.VALUE));
                    return null;
                case "DELETE":
                    b.putInt("result_rows_deleted", get(table, name) != null && put(table, name, null) ? 1 : 0);
                    return b;
                case "LIST": {
                    ArrayList<String> lines = new ArrayList<>();
                    for (Map.Entry<String, String> e : Settings.meglerAll(table).entrySet()) lines.add(e.getKey() + "=" + e.getValue());
                    b.putStringArrayList("result_settings_list", lines);
                    return b;
                }
            }
        }
        Log.w("SettingsProvider", "call() with invalid method: " + method);
        return null;
    }

    // The default sounds' addresses (Settings.System.DEFAULT_RINGTONE_URI and the others, and Android's copies of them, "..._cache") open
    // the sounds, as Android's settings provider opens them for MediaPlayer, SoundPool and android.media.Ringtone (megler.Sounds). Every
    // other setting is no file.
    @Override public android.os.ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        List<String> parts = uri.getPathSegments();
        return Sounds.openDefault(parts.size() == 2 && "system".equals(parts.get(0)) ? parts.get(1) : null, mode);
    }
}

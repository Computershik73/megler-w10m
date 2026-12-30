package megler.test.gsettings;

import android.app.Activity;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Google's settings, a table of names and values, asked for as Google's Gservices class asks: by names, a row for each with its value or null, and by the beginnings of names (the path "prefix"), every
 * name that begins so and its value, in the names' order. Megler answers out of the database itself (megler.Gsf, Gservices), and what is written goes to the framework's own provider: what is read
 * after each write is held against what was written, for names and values of every kind, some hundred questions made at random.
 *
 * Two answers are not the table's: the offer of a system update is not there, and enable_droidguard is true (megler.Gsf says why).
 */
public class Main extends Activity {
    private static final Uri SETTINGS = Uri.parse("content://com.google.android.gsf.gservices"), PREFIX = Uri.withAppendedPath(SETTINGS, "prefix");
    private final TreeMap<String, String> expected = new TreeMap<>();
    private final Random random = new Random(20261229);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setText("Google's settings");
        setContentView(text);
        new Thread(this::steps, "gsettings").start();
    }
    private void steps() {
        try {
            rows(SETTINGS, "android_id");   // (the first question of all: the database is made for it)
            write("android_id", "4027581937", "megler:a", "1", "megler:b", "zwei \u00fc \ud83d\ude00", "megler:", "", "megler;c", "after the colon", "meglerz", "the last", "megler", "the first",
                "\u043c\u0435\u0433\u043b\u0435\u0440", "\u043a\u043b\u044e\u0447", "update_url", "https://example.invalid/", "update_size", "1", "enable_droidguard", "false");
            for (String[] names : new String[][] { { "megler:a" }, { "megler:b", "megler:", "nothing such", "megler;c" }, { "update_url", "enable_droidguard", "update_size" }, { "" }, {},
                { "megle", "meglers", "meglerz", "MEGLER" }, { "\u043c\u0435\u0433\u043b\u0435\u0440", "\uffff", "megler:a", "megler:a" } }) {
                same(false, names);
                same(true, names);
            }
            ContentValues many = new ContentValues();
            for (int i = 0; i < 1600; i++) put(many, name(), value());
            update(many);
            int asked = questions(150);
            many = new ContentValues();
            for (String name : new ArrayList<>(expected.keySet()))
                if (random.nextInt(3) == 0 && !name.equals("digest") && !name.equals("enable_droidguard")) put(many, name, random.nextBoolean() ? null : value());
            update(many);
            asked += questions(150);
            long t0 = System.nanoTime();
            for (int i = 0; i < 200; i++) rows(SETTINGS, "megler:a", "android_id", "nothing such");
            Log.i("GSettings", "PASS: " + expected.size() + " settings, " + asked + " questions of names and beginnings; one of three names " + (System.nanoTime() - t0) / 200000 + " us");
        } catch (Throwable t) {
            Log.i("GSettings", "FAIL: " + t, t);
        }
    }

    private String name() {
        String[] begin = { "gms:", "gms:auth:", "finsky.", "gmscore_", "vending_", "a", "" };
        StringBuilder s = new StringBuilder(begin[random.nextInt(begin.length)]);
        for (int n = 1 + random.nextInt(9); n > 0; n--) s.append("abc_:.;AZ\u00e9\u0416".charAt(random.nextInt(11)));
        return s.toString();
    }
    private String value() {
        StringBuilder s = new StringBuilder();
        for (int n = random.nextInt(random.nextInt(20) == 0 ? 900 : 60); n > 0; n--) s.append((char) (random.nextInt(12) == 0 ? 0x400 + random.nextInt(80) : 32 + random.nextInt(95)));
        return s.toString();
    }
    private void put(ContentValues v, String name, String value) {
        v.put(name, value);
        if (value == null) expected.remove(name); else expected.put(name, value);
    }
    private void write(String... pairs) {
        ContentValues v = new ContentValues();
        for (int i = 0; i < pairs.length; i += 2) put(v, pairs[i], pairs[i + 1]);
        update(v);
    }
    private void update(ContentValues v) {
        getContentResolver().update(Uri.withAppendedPath(SETTINGS, "main_diff"), v, null, null);
        // (The digest of them all, which the provider itself keeps among them.)
        List<String> digest = rows(SETTINGS, "digest");
        if (digest.size() != 1 || digest.get(0).endsWith("=null")) throw new AssertionError("no digest: " + digest);
        expected.put("digest", digest.get(0).substring("digest=".length()));
    }
    private int questions(int count) {
        List<String> names = new ArrayList<>(expected.keySet());
        for (int i = 0; i < count; i++) {
            String[] ask = new String[1 + random.nextInt(4)];
            for (int k = 0; k < ask.length; k++) {
                String name = random.nextInt(4) == 0 ? name() : names.get(random.nextInt(names.size()));
                ask[k] = random.nextInt(3) == 0 ? name.substring(0, random.nextInt(name.length() + 1)) : name;
            }
            same(false, ask);
            same(true, ask);
        }
        return 2 * count;
    }
    private void same(boolean prefix, String... ask) {
        List<String> want = new ArrayList<>(), are = rows(prefix ? PREFIX : SETTINGS, ask);
        for (String a : ask) {
            if (!prefix) want.add(a + "=" + (a.startsWith("update_") ? null : a.equals("enable_droidguard") ? "true" : expected.get(a)));
            else for (Map.Entry<String, String> e : expected.tailMap(a).entrySet()) {
                if (!e.getKey().startsWith(a)) break;
                if (!e.getKey().startsWith("update_")) want.add(e.getKey() + "=" + (e.getKey().equals("enable_droidguard") ? "true" : e.getValue()));
            }
        }
        if (want.equals(are)) return;
        int i = 0;
        while (i < want.size() && i < are.size() && want.get(i).equals(are.get(i))) i++;
        throw new AssertionError((prefix ? "beginnings " : "names ") + Arrays.toString(ask) + ": " + are.size() + " answers of " + want.size() + ", number " + i + " is "
            + (i < are.size() ? are.get(i) : "missing") + ", not " + (i < want.size() ? want.get(i) : "there"));
    }
    private List<String> rows(Uri from, String... ask) {
        List<String> out = new ArrayList<>();
        try (Cursor c = getContentResolver().query(from, null, null, ask, null)) {
            if (c == null) throw new AssertionError("no provider");
            if (!Arrays.equals(new String[] { "key", "value" }, c.getColumnNames())) throw new AssertionError("columns " + Arrays.toString(c.getColumnNames()));
            while (c.moveToNext()) out.add(c.getString(0) + "=" + c.getString(1));
        }
        return out;
    }
}

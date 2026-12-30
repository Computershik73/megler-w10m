package megler.test.procs;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcelable;
import android.util.Log;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * A provider in each process, asked by the first activity's code with objects of the app's own classes: a Parcelable, a list of them, a Serializable, a map of those. Each is of a class of the
 * provider's own process there, as Android unparcels it, and so is what it answers for the one who asked; and what is sent to a Handler of its process through a Messenger it gave. UC Browser's
 * ":resident" could not cast what its main process called it with.
 */
public class Asked extends ContentProvider {
    /** In the package's own process, and in ":far". */
    public static class Near extends Asked {}
    public static class Far extends Asked {}

    /** An object that goes by its serial form. */
    static final class Said implements Serializable {
        final String word;
        Said(String word) { this.word = word; }
    }

    private static Bundle carried() {
        final String by = Application.getProcessName();
        final ArrayList<Parcelable> notes = new ArrayList<>();
        notes.add(new Note("listed by " + by));
        final HashMap<String, Said> map = new HashMap<>();
        map.put("one", new Said("mapped by " + by));
        final Bundle b = new Bundle();
        b.putParcelable("note", new Note("made by " + by));
        b.putParcelableArrayList("notes", notes);
        b.putSerializable("said", new Said("said by " + by));
        b.putSerializable("map", map);
        return b;
    }

    private static String read(Bundle b) {
        try {
            b.setClassLoader(Asked.class.getClassLoader());
            final Note note = b.getParcelable("note"), listed = (Note) b.getParcelableArrayList("notes").get(0);
            final Said said = (Said) b.getSerializable("said"), mapped = ((HashMap<String, Said>) b.getSerializable("map")).get("one");
            return note.text + ", " + listed.text + ", " + said.word + ", " + mapped.word;
        } catch (ClassCastException e) {
            return String.valueOf(e);
        }
    }

    static void ask(Context c, String whom) {
        final Bundle asked = carried();
        final Object kept = asked.get("note");
        final Bundle answer = c.getContentResolver().call(Uri.parse("content://megler.test.procs." + whom), "ask", whom, asked);
        Log.i("ProcsTest", "answered in " + Application.getProcessName() + ": " + read(answer) + (asked.get("note") == kept ? "" : "; what it asked with is another"));
        final Message m = Message.obtain(null, 1);
        m.setData(carried());
        try { ((Messenger) answer.getParcelable("to")).send(m); } catch (android.os.RemoteException e) { Log.e("ProcsTest", "not sent", e); }
    }

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Log.i("ProcsTest", "asked in " + Application.getProcessName() + ": " + read(extras));
        final Bundle b = carried();
        b.putParcelable("to", new Messenger(new Handler(Looper.getMainLooper()) {
            @Override public void handleMessage(Message m) { Log.i("ProcsTest", "told in " + Application.getProcessName() + ": " + read(m.getData())); }
        }));
        return b;
    }

    @Override public Cursor query(Uri u, String[] columns, String where, String[] args, String order) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String where, String[] args) { return 0; }
    @Override public int update(Uri u, ContentValues v, String where, String[] args) { return 0; }
}

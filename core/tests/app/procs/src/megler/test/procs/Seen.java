package megler.test.procs;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * An activity started from the code of the app's other process with a Note among its extras, and sent a second intent with
 * another while it is there: each Note is of a class of this activity's process, as Android unparcels it there. WeChat's
 * WebViewStubProxyUI, of the package's own process, could not cast the callback ":tools" had given it (report #337).
 */
public class Seen extends Activity {
    /** In the package's own process, started from ":far". */
    public static class Near extends Seen {}
    /** In ":far", started from the package's own process. */
    public static class Far extends Seen {}

    /** `seen`, of the other process, started from this one's code, and sent a second intent. */
    static void show(Context c, Class<? extends Seen> seen) {
        final Intent i = new Intent(c, seen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(new Intent(i).putExtra("note", new Note("made from " + Application.getProcessName())));
        c.startActivity(new Intent(i).putExtra("note", new Note("told from " + Application.getProcessName())));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        say(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        say(i);
        finish();
    }

    private void say(Intent i) {
        final Object note = i.getExtras().get("note");
        Log.i("ProcsTest", "seen in " + Application.getProcessName() + ": "
            + (note instanceof Note ? ((Note) note).text : note == null ? "no note" : "another process's " + note.getClass().getName()));
    }
}

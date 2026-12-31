package megler.test.kept;

import android.app.Application;
import android.util.Log;

/** Says that a process begins, and holds what the pages ask of the run they are in. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Log.i("KeptTest", "a process begins");
    }
    /** Whether the test's C side put a file of that name into the app's data folder. */
    static boolean told(android.content.Context c, String what) { return new java.io.File(c.getApplicationInfo().dataDir, what).exists(); }
}

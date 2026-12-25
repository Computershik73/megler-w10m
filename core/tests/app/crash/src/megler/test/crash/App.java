package megler.test.crash;

import android.app.Application;
import android.util.Log;

/**
 * In the test's second run (the flag test-crash-early) its onCreate throws, before there is an activity or a main loop, as an app whose start fails does: an
 * exception with a trace of twenty thousand frames, of a recursion without an end. The layer must say where it was, and end as it ends for any other: reading so
 * long a trace, it wrote into memory it had freed itself, and the app ended on that (NetEase Music, IThome).
 */
public class App extends Application {
    static int deeper(int n) { return deeper(n + 1) + n; }

    @Override
    public void onCreate() {
        super.onCreate();
        boolean early = false;
        try { early = Boolean.TRUE.equals(Class.forName("megler.Native").getMethod("flag", String.class).invoke(null, "test-crash-early")); }
        catch (ReflectiveOperationException e) { Log.w("CrashTest", "which run this is: " + e); }
        if (!early) return;
        StackOverflowError deep = null;
        try { Log.i("CrashTest", "deeper: " + deeper(0)); } catch (StackOverflowError e) { deep = e; }
        final IllegalStateException e = new IllegalStateException("thrown in the application's onCreate", deep);
        final StackTraceElement[] at = new StackTraceElement[20000];
        for (int i = 0; i < at.length; i++) at[i] = new StackTraceElement("megler.test.crash.App", "level" + i, "App.java", i + 1);
        e.setStackTrace(at);
        Log.i("CrashTest", "application onCreate, about to throw");
        throw e;
    }
}

package megler.test.crash;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * In the test's second run (the flag test-crash-early) its onCreate throws, before there is an activity or a main loop, as an app whose start fails does: an
 * exception with a trace of twenty thousand frames, of a recursion without an end. The layer must say where it was, and end as it ends for any other: reading so
 * long a trace, it wrote into memory it had freed itself, and the app ended on that (NetEase Music, IThome).
 *
 * In the third and the fourth it has a handler of uncaught exceptions of its own, as crash reporters and "never crash" libraries set one, which Android gives the
 * main thread's to: one goes back into the main loop, and the app goes on until it exits by itself (test-crash-handled); one ends the process (test-crash-reported),
 * and what the app ended for is the exception still.
 */
public class App extends Application {
    static int deeper(int n) { return deeper(n + 1) + n; }
    private static boolean run(String flag) {
        try { return Boolean.TRUE.equals(Class.forName("megler.Native").getMethod("flag", String.class).invoke(null, flag)); }
        catch (ReflectiveOperationException e) { Log.w("CrashTest", "which run this is: " + e); return false; }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (run("test-crash-handled")) {
            final Thread.UncaughtExceptionHandler platform = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                Log.i("CrashTest", "handler has " + e.getMessage() + " of " + t.getName() + ", main " + (Looper.myLooper() == Looper.getMainLooper()) + ", platform's " + (platform != null));
                new Handler().post(() -> Log.i("CrashTest", "a message after it"));
                new Handler().post(() -> { throw new IllegalStateException("another"); });
                try { Looper.loop(); }
                catch (Throwable again) {
                    Log.i("CrashTest", "the loop ended of " + again.getMessage());
                    System.exit(5);
                }
            });
            throw new IllegalStateException("thrown in the application's onCreate");
        }
        if (run("test-crash-reported")) {
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                Log.i("CrashTest", "handler reports " + e.getMessage());
                System.exit(10);
            });
            throw new IllegalStateException("thrown in the application's onCreate");
        }
        if (!run("test-crash-early")) return;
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

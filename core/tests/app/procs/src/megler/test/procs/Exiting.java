package megler.test.procs;

import android.app.Application;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * A service in the process ":exiting" that ends its process: with System.exit(0) as it is destroyed, as Gecko's child
 * processes do (GeckoServiceChildProcess.onDestroy), or with Process.killProcess of its own pid when a start asks it to, as
 * older Geckos did as they were unbound (by Process.sendSignal's SIGNAL_KILL here, which is the same), or with an exception a thread of its hands to its handler, as kotlinx.coroutines
 * does with one no coroutine handles. On Android each ends ":exiting" alone.
 */
public class Exiting extends Service {
    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        Log.i("ProcsTest", "exiting-service started in " + Application.getProcessName() + " exit=" + i.getBooleanExtra("exit", false));
        if (i.getBooleanExtra("exit", false)) {
            android.os.Process.sendSignal(android.os.Process.myPid(), 0);                                  // (asks whether it is there, and does nothing to it)
            android.os.Process.sendSignal(android.os.Process.myPid(), android.os.Process.SIGNAL_QUIT);     // (Android's runtime writes its threads' stacks for it, and goes on)
            Log.i("ProcsTest", "exiting-service there still");
            android.os.Process.sendSignal(android.os.Process.myPid(), android.os.Process.SIGNAL_KILL);
            Log.i("ProcsTest", "exiting-service FAILED: the signal to end it returned");
        }
        if (i.getBooleanExtra("hand", false))
            new Thread(() -> {
                Thread t = Thread.currentThread();
                t.getUncaughtExceptionHandler().uncaughtException(t, new IllegalStateException("procs: handed over on purpose"));
            }, "Coroutine").start();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) {
        return new Binder();
    }

    @Override
    public void onDestroy() {
        Log.i("ProcsTest", "exiting-service onDestroy in " + Application.getProcessName());
        System.exit(0);
        Log.i("ProcsTest", "exiting-service FAILED: exit returned");
    }
}

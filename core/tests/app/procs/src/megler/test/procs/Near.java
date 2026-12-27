package megler.test.procs;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/** A service in the package's own process: it says its process as it is bound. */
public class Near extends Service {
    @Override
    public IBinder onBind(Intent i) {
        Log.i("ProcsTest", "near-service " + App.report(this));
        return new Binder();
    }

    /*
     * Threads made by several threads at the same time, `each` by each: for every one Megler looks whose code makes it, by the class loader on the stack, which is the same for
     * them all. One's reference to it went as another's call ended, and ART ended the app: "accessed deleted Global", in Thread.nativeCreate (the Play Store, 2026-12-28).
     */
    private static void threadsAtOnce(int makers, int each) {
        final java.util.concurrent.atomic.AtomicInteger ran = new java.util.concurrent.atomic.AtomicInteger();
        final Thread[] all = new Thread[makers];
        for (int k = 0; k < makers; k++) {
            all[k] = new Thread(() -> {
                for (int n = 0; n < each; n++) {
                    final Thread t = new Thread(ran::incrementAndGet);
                    t.start();
                    try { t.join(); } catch (InterruptedException e) { return; }
                }
            });
            all[k].start();
        }
        for (Thread t : all) try { t.join(); } catch (InterruptedException e) { return; }
        Log.i("ProcsTest", "near-service threads at once: " + ran.get() + " of " + makers * each);
    }

    /* Started with "throw": a thread of its process's throws to its end, which ends that process, as on Android (Shown). With
       "show": an activity of the other process, given an object of the app's own class (Seen). */
    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && i.getBooleanExtra("throw", false)) {
            final String process = android.app.Application.getProcessName();
            App.kept("near-service");
            Log.i("ProcsTest", "near-service throws on a thread in " + process);
            new Thread(() -> { throw new IllegalStateException("procs: a thread of " + process + " throws on purpose"); }, "Thrower").start();
        }
        if (i != null && i.getBooleanExtra("show", false)) {
            new Thread(() -> threadsAtOnce(4, 400), "Makers").start();
            Seen.show(this, Seen.Far.class);
        }
        return START_NOT_STICKY;
    }
}

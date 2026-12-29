package megler.test.procs;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import android.widget.TextView;

/**
 * Main and Far: each says its process (App.report) and what its code finds of the security provider its process's Application
 * put first (App.providers). The first of them -- started from the launcher, or for another app's request -- binds both
 * services, sends the broadcast both receivers take, and starts the other for a result; the other takes its provider out of
 * its process's list, answers with the name of its process and finishes, and then the first, its own provider still there,
 * does, and the app ends.
 */
abstract class Shown extends Activity {
    abstract String who();
    abstract Class<? extends Activity> other();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView v = new TextView(this);
        v.setText(who());
        setContentView(v);
        // (the component it was started as: an alias of it that another app's intent reached, as on Android)
        Log.i("ProcsTest", who() + " intent " + getIntent().getComponent().getClassName() + " via=" + getIntent().getStringExtra("via"));
        Log.i("ProcsTest", who() + " " + App.report(this));
        Log.i("ProcsTest", who() + " providers " + App.providers());
        Log.i("ProcsTest", who() + " pid " + App.pid());
        // Contexts made from the activity's are its process's: their Application and class loader (the Google app's Gemini
        // screen asks the Application of a configuration context for its object graph).
        android.content.Context config = createConfigurationContext(new android.content.res.Configuration(getResources().getConfiguration()));
        android.content.Context own;
        try { own = createPackageContext(getPackageName(), 0); } catch (Exception e) { own = null; }
        Log.i("ProcsTest", who() + " derived config=" + App.which(config.getApplicationContext()) + " loader=" + (config.getClassLoader() == App.class.getClassLoader())
            + " package=" + (own == null ? "none" : App.which(own.getApplicationContext()) + " loader=" + (own.getClassLoader() == App.class.getClassLoader())));
        if (getCallingActivity() != null) {
            // (its process's provider taken out of its list: the first process's list keeps its own, onActivityResult)
            java.security.Security.removeProvider("ProcsTest");
            Log.i("ProcsTest", who() + " removed its provider: " + App.providers());
            setResult(RESULT_OK, new Intent().putExtra("process", android.app.Application.getProcessName()).putExtra("pid", android.os.Process.myPid()));
            finish();
            return;
        }
        bind(Near.class);
        bind(FarService.class);
        sendBroadcast(new Intent("megler.test.procs.PING").setPackage(getPackageName()));
        startActivityForResult(new Intent(this, other()), 1);
    }

    private void bind(Class<?> service) {
        bindService(new Intent(this, service), new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder b) {
                Log.i("ProcsTest", who() + " bound " + name.getShortClassName());
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                Log.i("ProcsTest", who() + " disconnected " + name.getShortClassName());
                if (throwing != null && throwing == service) finish();
            }
        }, BIND_AUTO_CREATE);
    }

    /* The other process's service started to throw on a thread of its process (throwing), whose end the first activity waits for. */
    private Class<?> throwing;

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == 2) {
            Log.i("ProcsTest", who() + " heard Broken: " + result + " " + data);
            Asked.ask(this, "near");
            Asked.ask(this, "far");
            threadsAtOnce(4, 250);
            startService(new Intent(this, Near.class).putExtra("show", true));
            startService(new Intent(this, FarService.class).putExtra("show", true));
            exiting();
            return;
        }
        Log.i("ProcsTest", who() + " heard " + other().getSimpleName() + ": " + result + " from " + (data == null ? null : data.getStringExtra("process")));
        // (Each process has a pid of its own, as on Android: Gecko keeps its child processes by pid, issue #93.)
        Log.i("ProcsTest", who() + " pids differ=" + (data != null && data.getIntExtra("pid", -1) > 0 && data.getIntExtra("pid", -1) != android.os.Process.myPid()));
        Log.i("ProcsTest", who() + " providers after " + other().getSimpleName() + " removed its: " + App.providers());
        startActivityForResult(new Intent(this, Broken.class), 2);
    }

    /*
     * Threads made by several threads at the same time, `each` by each, while two others look for a security provider: for either Megler looks whose code asks, by the class
     * loader on the stack, which is the same for them all. A maker's reference to it went as a looker's call ended, and ART ended the app: "accessed deleted Global", in
     * Thread.nativeCreate (the Play Store, 2026-12-28). This activity waits for them: nothing else of the test's goes by time meanwhile.
     */
    private void threadsAtOnce(int makers, int each) {
        final java.util.concurrent.atomic.AtomicInteger ran = new java.util.concurrent.atomic.AtomicInteger(), found = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicBoolean made = new java.util.concurrent.atomic.AtomicBoolean();
        final Thread[] all = new Thread[makers], lookers = new Thread[2];
        for (int k = 0; k < lookers.length; k++) {
            lookers[k] = new Thread(() -> {
                while (!made.get()) try { java.security.MessageDigest.getInstance("SHA-256"); found.incrementAndGet(); }
                catch (java.security.NoSuchAlgorithmException e) { return; }
            });
            lookers[k].start();
        }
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
        try {
            for (Thread t : all) t.join();
            made.set(true);
            for (Thread t : lookers) t.join();
        } catch (InterruptedException e) { return; }
        Log.i("ProcsTest", who() + " threads at once: " + ran.get() + " of " + makers * each + ", providers found meanwhile: " + (found.get() > 0));
    }

    /*
     * Exiting, in ":exiting", started and stopped: its onDestroy calls System.exit(0), which ends that process alone, and this
     * activity goes on. Bound again, Exiting is in a fresh ":exiting" -- its Application made again, the first of its process --
     * and, asked to end as it is started (Process.killProcess of its own pid), ends that one too: this activity hears it
     * disconnected. Bound once more, it has a thread hand an exception to its handler, which ends the third. Then the other
     * process's service has a thread throw to its end, which ends that process: this activity hears its service disconnected,
     * and finishes, its own process's default handler never told of any of them.
     */
    private void exiting() {
        final android.os.Handler h = new android.os.Handler();
        final Intent exiting = new Intent(this, Exiting.class);
        startService(exiting);
        h.postDelayed(() -> stopService(exiting), 300);
        h.postDelayed(() -> {
            Log.i("ProcsTest", who() + " alive after :exiting ended");
            bindExiting("exit", () -> bindExiting("hand", () -> {
                // Then the other process's service, bound since the start, has a thread of its process throw to its end:
                // that process ends, as on Android, and this activity hears its service disconnected, and finishes.
                Log.i("ProcsTest", who() + " handler=" + App.handler());
                throwing = other() == Far.class ? FarService.class : Near.class;
                startService(new Intent(this, throwing).putExtra("throw", true));
            }));
        }, 900);
    }

    /* Exiting bound, asked to end its process the way `how` once it is, and `then` as it is heard disconnected (and let go of:
       Android would start its process again for the binding). */
    private void bindExiting(String how, Runnable then) {
        final Intent exiting = new Intent(this, Exiting.class);
        bindService(exiting, new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder b) {
                Log.i("ProcsTest", who() + " bound " + name.getShortClassName());
                startService(new Intent(exiting).putExtra(how, true));
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                Log.i("ProcsTest", who() + " disconnected " + name.getShortClassName());
                unbindService(this);
                then.run();
            }
        }, BIND_AUTO_CREATE);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.i("ProcsTest", who() + " onDestroy");
    }
}

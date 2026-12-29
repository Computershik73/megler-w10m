package megler.test.gmsown;

import android.app.Application;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;
import com.google.android.gms.libs.identity.ClientIdentity;

/**
 * A service of Google Play services' package, run where an app hosts them: what their code is told of its process. Google's
 * own take the process whose name is their application's process name for their main one (GmsModuleFinder: only there is
 * their module configuration made again at once; elsewhere a scan that finds a change asks for another, without end). Hosted
 * in an app, their application runs in the app's process, which Application.getProcessName names to their code.
 *
 * And the attribution tag of their package context, of which the identity of a location request of their own is made
 * (ClientIdentity): none while the user has not said whether their own features may have the location, the user asked
 * the first time such an identity is made, and the tag given from the answer on where it is yes. Asked for plainly first,
 * which asks no one (Megler's framework says whether it has asked); then for an identity, at once (none yet: the question is
 * on its way); then until the answer has come, ten seconds at most. An attribution context keeps its own tag whatever was
 * answered.
 *
 * And, after that, who a provider of the hosting app's is told asks it when their code does (askTheApp); then what their daily
 * sync of keys asks of Android (keyStore), an Error of a background task of theirs handed to the main thread (rethrown), and
 * their process ended by themselves (reaped).
 */
public class Probe extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        String application = getApplicationInfo().processName, current = Application.getProcessName();
        Log.i("GmsOwnTest", "main process " + (application != null && application.equals(current)) + " application=" + application + " current=" + current);
        final Context base = getBaseContext();
        final String plain = tagOf(base);
        final Object askedAfterPlain = asked();
        final String first = ClientIdentity.c(base);
        Log.i("GmsOwnTest", "attribution tag plain=" + plain + " asked=" + askedAfterPlain + " first=" + first + " asked=" + asked());
        Thread later = new Thread(() -> {
            String tag = null;
            for (int i = 0; i < 100 && tag == null; i++) {
                tag = ClientIdentity.c(base);
                if (tag == null) try { Thread.sleep(100); } catch (InterruptedException e) { break; }
            }
            Context attributed = null;
            try {
                attributed = (Context) Context.class.getMethod("createAttributionContext", String.class).invoke(base, "probe");
            } catch (Exception e) {
                Log.i("GmsOwnTest", "attribution context FAILED " + e);
            }
            Log.i("GmsOwnTest", "attribution tag later=" + tag + " again=" + ClientIdentity.c(base) + " attributed=" + (attributed == null ? null : tagOf(attributed)));
            askTheApp();
            keyStore();
            rethrown();
            reaped();
        }, "gms-own-probe");
        later.start();
        stopSelf(id);
        return START_NOT_STICKY;
    }

    /*
     * A provider of the hosting app's asked by their code, on a thread of theirs: the provider is told that Google Play
     * services ask it, their package and their uid, as on Android, where the call comes from their process (the gms-host
     * app's WhoAsks says what it was told; with an app that has no such provider it is null). And nothing of that stays
     * with the thread once the call is over: the uid is the app's again.
     */
    private void askTheApp() {
        String said = null;
        try (Cursor c = getContentResolver().query(Uri.parse("content://megler.test.gmshost.whoasks/caller"), null, null, null, null)) {
            if (c != null && c.moveToFirst()) said = c.getString(0);
        } catch (Throwable t) {
            said = "FAILED " + t;
        }
        Log.i("GmsOwnTest", "the app's provider asked by Google Play services: " + said + "; after the call uid " + Binder.getCallingUid());
    }

    /*
     * The recoverable key store, which their daily sync of keys asks (auth_folsom): each method of it is there, and fails as it
     * is declared to where there is none. A method that was not there ended every app that hosted them (initRecoveryService).
     */
    private void keyStore() {
        java.util.TreeMap<String, java.util.TreeSet<String>> said = new java.util.TreeMap<>();
        int methods = 0;
        try {
            Class<?> c = Class.forName("android.security.keystore.recovery.RecoveryController");
            Object store = c.getMethod("getInstance", Context.class).invoke(null, this);
            c.getMethod("initRecoveryService", String.class, byte[].class, byte[].class);
            for (java.lang.reflect.Method m : c.getMethods()) {
                if (m.getDeclaringClass() != c || java.lang.reflect.Modifier.isStatic(m.getModifiers())) continue;
                Class<?>[] p = m.getParameterTypes();
                Object[] a = new Object[p.length];
                for (int i = 0; i < p.length; i++) if (p[i] == int.class) a[i] = 0;
                String what;
                try { m.invoke(store, a); what = "answers"; }
                catch (java.lang.reflect.InvocationTargetException e) { what = e.getCause().getClass().getSimpleName(); }
                methods++;
                java.util.TreeSet<String> of = said.get(what);
                if (of == null) said.put(what, of = new java.util.TreeSet<>());
                of.add(m.getName());
            }
        } catch (Throwable t) {
            Log.i("GmsOwnTest", "key store FAILED " + t);
            return;
        }
        Log.i("GmsOwnTest", "key store: SecurityException " + said.remove("SecurityException") + ", answers " + said.remove("answers") + ", InternalRecoveryServiceException "
            + said.remove("InternalRecoveryServiceException") + ", anything else " + said + "; " + methods + " methods");
    }

    /* What GmsCore's own threads do with an Error of a task: their main thread is handed it, for their process to end of it. */
    private void rethrown() {
        final Error of = new NoSuchMethodError("an Error of a task of theirs");
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        main.post(new Runnable() {
            @Override public void run() { throw new Error("rethrowing error from gms-own-probe", of); }
        });
        main.post(() -> Log.i("GmsOwnTest", "the main thread goes on after an Error of theirs"));
    }

    /*
     * What their PhenotypeProcessReaper does when new experiment settings have come: their process ends itself, to be started
     * again with them -- killProcess, and exit should that not have done it. The thread goes no further, and the app goes on.
     */
    private void reaped() {
        final boolean[] on = new boolean[1];
        Thread reaper = new Thread(() -> {
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(0);
            on[0] = true;
        }, "gms-own-reaper");
        reaper.start();
        try { reaper.join(20000); } catch (InterruptedException e) { }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> Log.i("GmsOwnTest", "the app goes on after their process ended itself; the thread that did "
            + (reaper.isAlive() ? "still runs" : on[0] ? "went on" : "ended there")));
    }

    /** Whether the user has been asked in this process (Megler's framework, megler.Permissions.gmsAsked). */
    private static Object asked() {
        try {
            return Class.forName("megler.Permissions").getMethod("gmsAsked").invoke(null);
        } catch (Exception e) {
            return "FAILED " + e;
        }
    }

    /** The context's own tag, asked for not by an identity: Android 11's Context.getAttributionTag, through reflection. */
    private static String tagOf(Context c) {
        try {
            return (String) Context.class.getMethod("getAttributionTag").invoke(c);
        } catch (Exception e) {
            return "FAILED " + e;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

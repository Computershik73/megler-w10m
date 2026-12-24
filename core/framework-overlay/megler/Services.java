// Overlay of core/framework/src/megler/Services.java (tools/build-framework.sh). It differs in one thing: a service of the
// app's is made by the app's component factory (megler.AppRunner.componentFactory: the manifest's
// android:appComponentFactory), as Android 9's ActivityThread makes it, not from its class directly. Facebook's factory holds
// a component back until the code it loads after the start is there. And a service stopped from another thread is destroyed
// on the main thread, as on Android, and a start has its id when it is asked for (postStart). And a service the manifest puts in
// another process (android:process) is made in that process's class scope, with its Application (megler.Processes). And the
// services running can be listed (running), for a configuration change they hear (megler.Screen). And a service that is
// none of the app's own nor Google's is asked of megler.HostedApps, which runs another app's service inside this one (Total
// Commander's plug-ins): one call where each of bind, unbind, start, stop and stopSelf finds none. And a service an isolated
// split declares is made by the split's class loader, on the split's context (megler.Splits). And an isolated service bound
// with an instance name (Context.bindIsolatedService: Chrome's renderers) is made in a process of its own for that name
// (megler.Processes.instance), its connection told on the executor it was bound with; its last binding going ends that
// process, as Android kills an isolated process with no service left, and a process that ends tells its connections
// onServiceDisconnected (died); the WebView package's renderer service (isolated and external: Chromium's renderer in
// multiprocess mode) is bound so too, in a process of the app's over the WebView's APK (megler.Processes.webView), with or
// without an instance name. And the services of a process that called exit go with it, their clients told
// (ended). And Megler's text-to-speech engine, the service of a package of the system's that every app's TextToSpeech binds,
// is bound first (megler.Speech). And the Play Store's licensing service, which an app binds for Google Play's licence
// check, is the stand-in megler.PlayLicensing passes the app's checks through to the Play Store the phone has, its
// connection told once that Play Store has its own service bound (or the bind refused as Android refuses it). And an app's
// service lives as on Android while it is started or bound: a stop (stopService, stopSelf) ends only its started state, and
// it is destroyed once nothing is bound to it either; the last client's unbind tells it onUnbind and destroys it when it is
// not started (destroyIfUnused). And a browser's Custom Tabs connection is Megler's (megler.CustomTabs), never a browser's own
// service hosted here. Everything else is the original's, unchanged.
package megler;

import android.app.Service;
import android.content.*;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.util.HashMap;

/** The app's own services (started and bound in this process, as on Android) and the system services Megler answers for. */
public final class Services {
    private static final HashMap<String, Service> sRunning = new HashMap<>();
    private static final HashMap<ServiceConnection, String> sBound = new HashMap<>();
    /* The intent each binding was made with, for the service's onUnbind; and the services started and not stopped since
       (all three under sRunning's lock). */
    private static final HashMap<ServiceConnection, Intent> sBoundWith = new HashMap<>();
    private static final java.util.HashSet<String> sStarted = new java.util.HashSet<>();
    /* The id of the latest start of each of the app's services (postStart). */
    private static final HashMap<String, Integer> sLastStart = new HashMap<>();
    private Services() {}
    /** The app's services that are running now (main thread). */
    public static java.util.List<Service> running() { return new java.util.ArrayList<>(sRunning.values()); }
    private static Manifest.Component find(Intent i) {
        String pkg = i.getComponent() == null ? i.getPackage() : i.getComponent().getPackageName();
        if (pkg != null && !pkg.equals(Native.packageName())) return null;
        if (i.getComponent() != null) { for (Manifest.Component c : Manifest.services) if (c.name.equals(i.getComponent().getClassName())) return c; }
        if (i.getAction() != null) for (Manifest.Component c : Manifest.services) for (Manifest.Filter f : c.filters) if (f.actions.contains(i.getAction())) return c;
        return null;
    }
    private static Service create(Manifest.Component c) throws Exception {
        Service s = sRunning.get(c.name);
        if (s == null) {
            Processes.Scope process = Processes.of(c);
            if (process != null) {
                // (made and created with its process's loader the thread's context class loader: Processes.InScope)
                try (Processes.InScope in = new Processes.InScope(process.classLoader())) {
                    s = (Service) process.classLoader().loadClass(c.name).getDeclaredConstructor().newInstance();
                    s.meglerAttach(process.application());
                    synchronized (sRunning) { sRunning.put(c.name, s); }
                    s.onCreate();
                }
                return s;
            } else {
                // (one of an isolated split's: made by the split's class loader, on the split's context, as handleCreateService
                // makes it -- megler.Splits)
                s = AppRunner.componentFactory().instantiateService(Splits.loaderOf(c), c.name, null);
                s.meglerAttach(Splits.contextOf(AppRunner.application() != null ? AppRunner.application() : ContextImpl.app(), c));
            }
            synchronized (sRunning) { sRunning.put(c.name, s); }
            s.onCreate();
        }
        return s;
    }
    /** A job's service (android.app.job.JobScheduler, overlaid, runs the job): the app's service of that class, made as a
     *  started or bound one is (in its process's scope), or null when the app has none such. On the main thread. */
    public static Service service(ComponentName c) throws Exception {
        if (c == null) return null;
        Manifest.Component m = find(new Intent().setComponent(c));
        return m == null ? null : create(m);
    }
    public static ComponentName start(Context from, Intent i) {
        ComponentName external = MicroG.start(from, i);
        if (external != null) return external;
        Manifest.Component c = find(i);
        if (c == null) return HostedApps.start(from, i);
        postStart(sLastStart, c.name, id -> {
            try {
                Service s = create(c);
                synchronized (sRunning) { sStarted.add(c.name); }
                try (Processes.InScope in = new Processes.InScope(s.getClass().getClassLoader())) {
                    s.onStartCommand(Processes.forLoader(i, s.getClass().getClassLoader()), 0, id);
                }
            }
            catch (Processes.Exited e) { throw e; }
            catch (Processes.Ended e) { android.util.Log.w("Megler", "service " + c.name + " not started: " + e.getMessage()); }
            catch (Throwable t) { android.util.Log.e("Megler", "service " + c.name + " failed", t); }
        });
        return new ComponentName(Native.packageName(), c.name);
    }
    /*
     * A start of a service has its id when it is asked for, one more than its last start's, as Android's activity manager gives
     * it, and a stop by a start's id is decided then too (postStop); each posts to the main thread under the same lock, so the
     * service has them in the order they were decided. GmsCore's IntentOperationService starts itself again for the work it
     * still runs and then stops by the id of the work that ended: with ids given as the starts reached the service, that stop
     * ended it under its running work, which its next instance began again from the start; Play Store ran GmsCore's module
     * setup twenty times over, with threads of its own each time, until its memory ran out. The ids go on from one instance
     * of the service to the next.
     */
    static void postStart(HashMap<String, Integer> last, String name, java.util.function.IntConsumer start) {
        synchronized (last) {
            Integer was = last.get(name);
            int id = was == null ? 1 : was + 1;
            last.put(name, id);
            MicroG.onMain(() -> start.accept(id));
        }
    }
    /** Posts the stop when the id is the latest start's, or with none (-1); false when a later start keeps the service. */
    static boolean postStop(HashMap<String, Integer> last, String name, int id, Runnable stop) {
        synchronized (last) {
            Integer was = last.get(name);
            if (id >= 0 && was != null && was != id) return false;
            MicroG.onMain(stop);
            return true;
        }
    }
    /* Stopped on the main thread, whichever thread asks, and later, as on Android (megler.MicroG.onMain). */
    public static boolean stop(Intent i) {
        if (MicroG.stop(i)) return true;
        Manifest.Component c = find(i);
        if (c == null) return HostedApps.stop(i);
        if (!sRunning.containsKey(c.name)) return false;
        MicroG.onMain(() -> { synchronized (sRunning) { sStarted.remove(c.name); } destroyIfUnused(c.name); });
        return true;
    }
    /*
     * The service of that name destroyed when it is neither started nor bound, as Android's activity manager decides it (main
     * thread). Fennec's Gecko child service calls stopSelf in its own onBind, to go as soon as the browser lets go of it:
     * destroyed at once, it ended its process (System.exit in onDestroy) right after the browser had bound it (issue #32).
     */
    /* A binding that never connected: it keeps nothing alive. */
    private static void forget(ServiceConnection conn) {
        synchronized (sRunning) { sBound.remove(conn); sBoundWith.remove(conn); }
    }
    private static void destroyIfUnused(String name) {
        Service s;
        synchronized (sRunning) {
            if (sStarted.contains(name) || sBound.containsValue(name)) return;
            s = sRunning.remove(name);
        }
        if (s != null) s.onDestroy();
    }
    /** Service.stopSelfResult: true when the service stops, false when a later start keeps it or it is not running. */
    public static boolean stopSelf(Service s, int id) {
        // (Another app's service hosted here is asked first: MicroG.stopSelf reads Google Play services to answer.)
        int hosted = HostedApps.stopSelf(s, id);
        if (hosted < 0) hosted = MicroG.stopSelf(s, id);
        if (hosted >= 0) return hosted > 0;
        String k = null;
        synchronized (sRunning) { for (java.util.Map.Entry<String, Service> e : sRunning.entrySet()) if (e.getValue() == s) k = e.getKey(); }
        if (k == null) return false;
        final String name = k;
        return postStop(sLastStart, name, id, () -> {
            boolean still;
            synchronized (sRunning) { still = sRunning.get(name) == s; if (still) sStarted.remove(name); }
            if (still) destroyIfUnused(name);
        });
    }
    public static boolean bind(Context from, Intent i, ServiceConnection conn) {
        // (The WebView's renderer service, bound without an instance name: an isolated process of the app's, bindIsolated.)
        android.content.pm.ServiceInfo web = android.webkit.WebViewFactory.meglerRendererService(i.getComponent());
        if (web != null) return bindIsolated(i, web, null, null, null, conn);
        // (Megler's text-to-speech engine, a system package's service made in this process: megler.Speech)
        if (Speech.bind(from, i, conn)) return true;
        // (a service of another app's process, over a channel to it: megler.Ipc, the flag ipc-bind-<its package>)
        if (Ipc.routes(i)) return Ipc.bind(from, i, conn, false);
        if (MicroG.bind(from, i, conn)) return true;
        // (the Play Store's licensing service, whose checks go to the Play Store the phone has: megler.PlayLicensing)
        Boolean licensing = PlayLicensing.bind(from, i, conn);
        if (licensing != null) return licensing;
        final IBinder play = PlayStore.bind(i);
        if (play != null) {
            final ComponentName cn = new ComponentName(GooglePackages.VENDING, i.getAction());
            new Handler(Looper.getMainLooper()).post(() -> conn.onServiceConnected(cn, play));
            return true;
        }
        Manifest.Component c = find(i);
        // (a browser's Custom Tabs connection, Megler's: megler.CustomTabs)
        if (c == null && CustomTabs.bind(from, i, conn)) return true;
        if (c == null) return HostedApps.bind(from, i, conn);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Service s = create(c);
                Intent with = Processes.forLoader(i, s.getClass().getClassLoader());
                synchronized (sRunning) { sBound.put(conn, c.name); sBoundWith.put(conn, with); }
                IBinder b;
                try (Processes.InScope in = new Processes.InScope(s.getClass().getClassLoader())) { b = s.onBind(with); }
                ComponentName cn = new ComponentName(Native.packageName(), c.name);
                if (b != null) conn.onServiceConnected(cn, b); else conn.onNullBinding(cn);
            }
            // (its process called exit: megler.Processes.exiting, which the main thread's Looper goes on past)
            catch (Processes.Exited e) { throw e; }
            // (its process ended as its Application was made, megler.Processes: on Android the binding never connects)
            catch (Processes.Ended e) { forget(conn); android.util.Log.w("Megler", "binding " + c.name + " failed: " + e.getMessage()); }
            catch (Throwable t) { forget(conn); android.util.Log.e("Megler", "binding " + c.name + " failed", t); }
        });
        return true;
    }
    public static void unbind(ServiceConnection conn) {
        Isolated b;
        boolean lastIsolated = true;
        synchronized (sIsolated) {
            // (A binding not made yet -- bindIsolated makes it on the main thread -- is dropped and keeps nothing alive.)
            if (sPendingIsolated.remove(conn) != null) return;
            b = sIsolated.remove(conn);
            if (b != null) {
                for (Isolated o : sIsolated.values()) if (o.process == b.process) lastIsolated = false;
                // (Nor is it the last while another binding of that instance is asked for and not made yet, as Android's
                // activity manager has a binding from the moment bindService returns: Chromium binds its renderer anew at
                // each change of its importance and lets the old binding go at once, and the renderer ended under it.)
                if (sPendingIsolated.containsValue(b.key)) lastIsolated = false;
            }
        }
        if (b != null) {
            // (Android destroys the service, whose process then has none and is killed: Chrome's renderer service exits the
            // process itself in its onDestroy, and here that would be the app's. The process ends without it.)
            if (lastIsolated) Processes.end(b.process, "its last binding went (" + b.cn.getClassName() + ")");
            return;
        }
        if (Speech.unbind(conn) || Ipc.unbind(conn) || MicroG.unbind(conn) || PlayLicensing.unbind(conn) || CustomTabs.unbind(conn) || HostedApps.unbind(conn)) return;
        final String name;
        final Intent with;
        final boolean last;
        synchronized (sRunning) {
            name = sBound.remove(conn);
            with = sBoundWith.remove(conn);
            last = name != null && !sBound.containsValue(name);
        }
        if (!last) return;
        // (Its last client gone: onUnbind, and destroyed unless it is started -- later, on the main thread, as on Android.)
        MicroG.onMain(() -> {
            Service s;
            synchronized (sRunning) { s = sBound.containsValue(name) ? null : sRunning.get(name); }
            if (s == null) return;
            try { s.onUnbind(with != null ? with : new Intent().setComponent(new ComponentName(Native.packageName(), name))); }
            catch (Throwable t) { android.util.Log.e("Megler", "onUnbind of " + name + " failed", t); }
            destroyIfUnused(name);
        });
    }

    /* A binding of an isolated service's instance: its process, its service's name, and where its connection is told. */
    private static final class Isolated {
        final Processes.Scope process;
        final ComponentName cn;
        final java.util.concurrent.Executor executor;
        /* The service and instance it binds (pendingKey). */
        final String key;
        Isolated(Processes.Scope process, ComponentName cn, java.util.concurrent.Executor executor, String key) {
            this.process = process;
            this.cn = cn;
            this.executor = executor;
            this.key = key;
        }
    }
    private static final HashMap<ServiceConnection, Isolated> sIsolated = new HashMap<>();
    /* The bindings of isolated services asked for and not made yet (bindIsolated makes each on the main thread), by the service
       and instance each binds; under sIsolated's lock. */
    private static final HashMap<ServiceConnection, String> sPendingIsolated = new HashMap<>();

    /**
     * Context.bindIsolatedService: the service, isolated (android:isolatedProcess), made in the process of its own for `instance`
     * (megler.Processes.instance) on the main thread, and bound there; `conn` hears it on `executor` (the main thread's when
     * null). A service that is not isolated, or another package's, is bound as bindService binds it. False when the app has
     * no such service.
     */
    public static boolean bindIsolated(Context from, Intent i, String instance, java.util.concurrent.Executor executor, ServiceConnection conn) {
        if (instance == null) throw new NullPointerException("instanceName must not be null");
        android.content.pm.ServiceInfo web = android.webkit.WebViewFactory.meglerRendererService(i.getComponent());
        if (web != null) return bindIsolated(i, web, null, instance, executor, conn);
        Manifest.Component c = find(i);
        if (c == null || !c.isolatedProcess) return bind(from, i, conn);
        return bindIsolated(i, null, c, instance, executor, conn);
    }

    /*
     * An isolated service bound as `instance` (null for none: the WebView's renderer through bindService): the app's own `c`, or
     * the WebView package's renderer service `web` (android.webkit.WebViewFactory.meglerRendererService), which Android runs
     * in an isolated process of the calling app with the WebView's code -- here a scope over the WebView's APK, whose
     * libwebviewchromium.so is a copy of its own (megler.Processes.webView) -- and names as the app's component.
     */
    private static boolean bindIsolated(Intent i, android.content.pm.ServiceInfo web, Manifest.Component c, String instance,
                                        java.util.concurrent.Executor executor, ServiceConnection conn) {
        final java.util.concurrent.Executor run = executor != null ? executor : r -> new Handler(Looper.getMainLooper()).post(r);
        final String name = web != null ? web.name : c.name;
        final ComponentName cn = new ComponentName(Native.packageName(), name);
        final String key = (web != null ? web.packageName + "/" : "") + name + ":" + instance;
        synchronized (sIsolated) { sPendingIsolated.put(conn, key); }
        MicroG.onMain(() -> {
            try {
                synchronized (sIsolated) { if (!sPendingIsolated.containsKey(conn)) return; }
                Processes.Scope p = web != null ? Processes.webView(web, instance) : Processes.instance(c, instance);
                if (p == null) { synchronized (sIsolated) { sPendingIsolated.remove(conn); } return; }
                IBinder b;
                synchronized (p.services) {
                  try (Processes.InScope in = new Processes.InScope(p.classLoader())) {
                    android.app.Service s = p.services.get(name);
                    if (s == null) {
                        s = (android.app.Service) p.classLoader().loadClass(name).getDeclaredConstructor().newInstance();
                        s.meglerAttach(p.application());
                        p.services.put(name, s);
                        Processes.keepDefaultHandler(p, s::onCreate);
                    }
                    // (onBind once for a service, as Android asks it once and gives every binding that binder.)
                    if (!p.binders.containsKey(name)) p.binders.put(name, s.onBind(Processes.forLoader(i, p.classLoader())));
                    b = p.binders.get(name);
                  }
                }
                synchronized (sIsolated) {
                    // (let go of while it was made: nothing to tell)
                    if (sPendingIsolated.remove(conn) == null) return;
                    sIsolated.put(conn, new Isolated(p, cn, run, key));
                }
                run.execute(() -> { if (b != null) conn.onServiceConnected(cn, b); else conn.onNullBinding(cn); });
            }
            catch (Processes.Ended e) {
                synchronized (sIsolated) { sPendingIsolated.remove(conn); }
                android.util.Log.w("Megler", "binding " + name + " (" + instance + ") failed: " + e.getMessage());
            }
            catch (Throwable t) {
                synchronized (sIsolated) { sPendingIsolated.remove(conn); }
                android.util.Log.e("Megler", "binding " + name + " (" + instance + ") failed", t);
            }
        });
        return true;
    }

    /** An isolated process ended (megler.Processes.end): each connection bound to a service of it hears onServiceDisconnected. */
    static void died(Processes.Scope process) {
        java.util.ArrayList<java.util.Map.Entry<ServiceConnection, Isolated>> told = new java.util.ArrayList<>();
        synchronized (sIsolated) { for (java.util.Map.Entry<ServiceConnection, Isolated> e : sIsolated.entrySet()) if (e.getValue().process == process) told.add(e); }
        for (java.util.Map.Entry<ServiceConnection, Isolated> e : told) {
            final ServiceConnection conn = e.getKey();
            final Isolated b = e.getValue();
            b.executor.execute(() -> conn.onServiceDisconnected(b.cn));
        }
    }

    /**
     * One of the app's other processes ended (megler.Processes.end): its services are gone with it, without their onDestroy, as
     * when a process dies, and each client bound to one of them from another process is told onServiceDisconnected, on the
     * main thread, as Android tells a client whose service's process died.
     */
    static void ended(Processes.Scope process) {
        final ClassLoader scope = process.classLoader();
        java.util.HashSet<String> gone = new java.util.HashSet<>();
        synchronized (sRunning) {
            for (java.util.Iterator<java.util.Map.Entry<String, Service>> i = sRunning.entrySet().iterator(); i.hasNext();) {
                java.util.Map.Entry<String, Service> e = i.next();
                if (!Processes.isOf(e.getValue().getClass().getClassLoader(), scope)) continue;
                gone.add(e.getKey());
                i.remove();
            }
            sStarted.removeAll(gone);
        }
        if (gone.isEmpty()) return;
        android.util.Log.i("Megler", "services gone with their process: " + gone);
        MicroG.onMain(() -> {
            java.util.ArrayList<java.util.Map.Entry<ServiceConnection, String>> told = new java.util.ArrayList<>();
            synchronized (sRunning) {
                for (java.util.Map.Entry<ServiceConnection, String> e : sBound.entrySet()) if (gone.contains(e.getValue())) told.add(new java.util.AbstractMap.SimpleEntry<>(e));
                for (java.util.Map.Entry<ServiceConnection, String> e : told) { sBound.remove(e.getKey()); sBoundWith.remove(e.getKey()); }
            }
            for (java.util.Map.Entry<ServiceConnection, String> e : told) {
                if (Processes.isOf(e.getKey().getClass().getClassLoader(), scope)) continue;
                try { e.getKey().onServiceDisconnected(new ComponentName(Native.packageName(), e.getValue())); }
                catch (Throwable t) { android.util.Log.e("Megler", "onServiceDisconnected of " + e.getValue() + " failed", t); }
            }
        });
    }

    /** A system service by name, or null for those Megler has nothing for. */
    public static Object system(String name, Context c) {
        switch (name) {
        case Context.AUDIO_SERVICE: return new android.media.AudioManager();
        case Context.VIBRATOR_SERVICE: return new android.os.Vibrator();
        case Context.VIBRATOR_MANAGER_SERVICE: return new android.os.VibratorManager();
        case Context.CLIPBOARD_SERVICE: return new ClipboardManager();
        case Context.INPUT_METHOD_SERVICE: return new android.view.inputmethod.InputMethodManager();
        case Context.SENSOR_SERVICE: return new android.hardware.SensorManager();
        case Context.POWER_SERVICE: return new android.os.PowerManager();
        case Context.ACTIVITY_SERVICE: return new android.app.ActivityManager();
        case Context.CONNECTIVITY_SERVICE: return new android.net.ConnectivityManager();
        case Context.NOTIFICATION_SERVICE: return new android.app.NotificationManager();
        case Context.ALARM_SERVICE: return new android.app.AlarmManager();
        case Context.ACCESSIBILITY_SERVICE: return new android.view.accessibility.AccessibilityManager();
        case Context.UI_MODE_SERVICE: return new android.app.UiModeManager();
        case Context.DISPLAY_SERVICE: return new android.hardware.display.DisplayManager();
        case Context.KEYGUARD_SERVICE: return new android.app.KeyguardManager();
        case Context.USER_SERVICE: return new android.os.UserManager();
        case Context.USAGE_STATS_SERVICE: return new android.app.usage.UsageStatsManager(ContextImpl.app(), null);
        /* statsd's, which is not here: each call throws StatsUnavailableException (Google Play services' anomaly configurations). */
        case "stats": return new android.app.StatsManager(ContextImpl.app());
        case Context.BATTERY_SERVICE: return new android.os.BatteryManager();
        case Context.STORAGE_SERVICE: return new android.os.storage.StorageManager();
        case Context.TELEPHONY_SERVICE: return new android.telephony.TelephonyManager();
        case Context.JOB_SCHEDULER_SERVICE: return new android.app.job.JobScheduler.Impl();
        case Context.ROLLBACK_SERVICE: return new android.content.rollback.RollbackManager();
        case Context.APP_OPS_SERVICE: return new android.app.AppOpsManager();
        case Context.INPUT_SERVICE: return new android.hardware.input.InputManager();
        default: return null;
        }
    }
}

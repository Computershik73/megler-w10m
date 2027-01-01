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
// it is destroyed once nothing is bound to it either (destroyIfUnused); and it is bound as Android binds one, onBind once for
// each intent, onUnbind as the last client of an intent goes, onRebind (Binding). A connection hears on the executor it was
// bound with (OnExecutor). And a browser's Custom Tabs connection is Megler's (megler.CustomTabs), never a browser's own
// service hosted here. And an intent that names a service the app has not is for no service (find): it was for any other
// whose filter has its action. Everything else is the original's, unchanged.
package megler;

import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.Service;
import android.content.*;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.util.HashMap;

/** The app's own services (started and bound in this process, as on Android) and the system services Megler answers for. */
public final class Services {
    private static final HashMap<String, Service> sRunning = new HashMap<>();
    /* The services started and not stopped since (under sRunning's lock, as what follows). */
    private static final java.util.HashSet<String> sStarted = new java.util.HashSet<>();
    /* Starts asked for and not yet done (under sRunning's lock): a stop before the start reaches the main thread stops it. */
    private static final HashMap<String, Integer> sStarting = new HashMap<>();

    /*
     * What the app's services are bound for, as Android's activity manager keeps it: for each service a Binding for each intent
     * (Intent.FilterComparison: its extras do not count). Its onBind is called once, for the first client, and the binder it
     * gave is every client's of that intent; the last of them gone, onUnbind is, and where that answered true the next client
     * is told of by onRebind. (Its onBind was called for every client: a service that makes a binder there made one for each,
     * and none of its clients shared it.) A Client is one bindService's; one without BIND_AUTO_CREATE neither makes the service
     * nor keeps it: it waits until something else makes it, and hears of its end.
     */
    private static final class Binding {
        final String service;
        Intent intent;             // the first client's, its extras of the service's class loader
        IBinder binder;
        boolean asked, bound;      // onBind called; and no onUnbind since
        boolean again;             // the next client is told of by onRebind
        final java.util.ArrayList<Client> clients = new java.util.ArrayList<>();
        Binding(String service, Intent intent) { this.service = service; this.intent = intent; }
    }
    private static final class Client {
        final ServiceConnection conn;
        final boolean creates;
        Binding binding;           // null until the main thread has made it
        volatile boolean gone;     // let go of
        boolean told;
        final String service;      // the service it was asked for
        Client(ServiceConnection conn, String service, boolean creates) { this.conn = conn; this.service = service; this.creates = creates; }
    }
    private static final HashMap<String, HashMap<Intent.FilterComparison, Binding>> sBindings = new HashMap<>();
    private static final HashMap<ServiceConnection, java.util.ArrayList<Client>> sClients = new HashMap<>();
    /* The id of the latest start of each of the app's services (postStart). */
    private static final HashMap<String, Integer> sLastStart = new HashMap<>();
    private Services() {}
    /** The app's services that are running now. */
    public static java.util.List<Service> running() { synchronized (sRunning) { return new java.util.ArrayList<>(sRunning.values()); } }
    /* When each was made, by its name (under sRunning's lock). */
    private static final HashMap<String, Long> sSince = new HashMap<>();
    private static void runs(String name, Service s) { synchronized (sRunning) { sRunning.put(name, s); sSince.put(name, android.os.SystemClock.elapsedRealtime()); } }
    /** What the activity manager says of them (ActivityManager.getRunningServices). */
    public static java.util.List<android.app.ActivityManager.RunningServiceInfo> infos(int max) {
        final java.util.ArrayList<android.app.ActivityManager.RunningServiceInfo> l = new java.util.ArrayList<>();
        synchronized (sRunning) {
            for (java.util.Map.Entry<String, Service> e : sRunning.entrySet()) {
                if (l.size() >= max) break;
                final android.app.ActivityManager.RunningServiceInfo i = new android.app.ActivityManager.RunningServiceInfo();
                i.process = Native.packageName();
                for (Manifest.Component c : Manifest.services)
                    if (c.name.equals(e.getKey()) && c.process != null && !c.process.isEmpty()) i.process = c.process.startsWith(":") ? Native.packageName() + c.process : c.process;
                i.service = new ComponentName(Native.packageName(), e.getKey());
                i.pid = android.os.Process.myPid();
                i.uid = android.os.Process.myUid();
                i.foreground = e.getValue().meglerInForeground();
                i.started = sStarted.contains(e.getKey());
                i.flags = (i.started ? android.app.ActivityManager.RunningServiceInfo.FLAG_STARTED : 0) | (i.foreground ? android.app.ActivityManager.RunningServiceInfo.FLAG_FOREGROUND : 0);
                final Long since = sSince.get(e.getKey());
                i.activeSince = i.lastActivityTime = since == null ? 0 : since;
                l.add(i);
            }
        }
        return l;
    }
    /** What the app's services make its process to the system while no window of the app's is seen (megler.Importance). */
    static int importance() {
        synchronized (sRunning) {
            for (Service s : sRunning.values()) if (s.meglerInForeground()) return RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE;
            return sStarted.isEmpty() && sEnding == 0 ? RunningAppProcessInfo.IMPORTANCE_CACHED : RunningAppProcessInfo.IMPORTANCE_SERVICE;
        }
    }
    /** One was started or stopped, or went into the foreground or out of it. */
    public static void changed() { Importance.changed(); }
    /* The app's service an intent names, or the first whose filters take it (as megler.Broadcasts finds the receivers); null: none of the app's. */
    private static Manifest.Component find(Intent i) {
        java.util.List<Manifest.Component> found = Manifest.match(Manifest.services, i);
        if (found.isEmpty()) return null;
        Manifest.Component c = null;
        for (Manifest.Component x : found) if (android.content.pm.PackageManager.enabledNow(x)) { c = x; break; }
        if (c == null) return null;
        // (Google Play services' own app started for a sign-in: without their search index, whose 118 MB of addresses are the
        // sign-in's. megler.MicroG, icingRefused; started any other way that app has it.)
        if (AppRunner.signingIn() && MicroG.icingRefused(i, c.name)) return null;
        return c;
    }
    private static Service create(Manifest.Component c) throws Exception {
        Service s;
        synchronized (sRunning) { s = sRunning.get(c.name); }
        if (s == null) {
            Processes.Scope process = Processes.of(c);
            if (process != null) {
                // (made and created with its process's loader the thread's context class loader: Processes.InScope)
                try (Processes.InScope in = new Processes.InScope(process.classLoader())) {
                    s = (Service) process.classLoader().loadClass(c.name).getDeclaredConstructor().newInstance();
                    s.meglerAttach(process.application());
                    begin(c.name, s);
                }
                waited(s, c.name);
                return s;
            } else {
                // (one of an isolated split's: made by the split's class loader, on the split's context, as handleCreateService
                // makes it -- megler.Splits)
                s = AppRunner.componentFactory().instantiateService(Splits.loaderOf(c), c.name, null);
                s.meglerAttach(Splits.contextOf(AppRunner.application() != null ? AppRunner.application() : ContextImpl.app(), c));
            }
            begin(c.name, s);
            waited(s, c.name);
        }
        return s;
    }
    /* The service in sRunning and its onCreate: one whose onCreate throws is taken out again, so a later start makes it anew. */
    private static void begin(String name, Service s) throws Exception {
        runs(name, s);
        try {
            s.onCreate();
        } catch (Throwable t) {
            synchronized (sRunning) {
                if (sRunning.get(name) == s) { sRunning.remove(name); sSince.remove(name); }
            }
            try { s.meglerEnded(); } catch (Throwable ignored) { }
            if (t instanceof Error) throw (Error) t;
            if (t instanceof Exception) throw (Exception) t;
            throw new RuntimeException(t);
        }
    }
    /** A job's service (android.app.job.JobScheduler, overlaid, runs the job): the app's service of that class, made as a
     *  started or bound one is (in its process's scope), or null when the app has none such. On the main thread. */
    public static Service service(ComponentName c) throws Exception {
        if (c == null) return null;
        Manifest.Component m = find(new Intent().setComponent(c));
        return m == null ? null : create(m);
    }
    /** A job's service is done with: destroy it if nothing else (a start or binding) keeps it. Main thread. */
    public static void releaseJob(ComponentName c) {
        if (c == null) return;
        final String name = c.getClassName();
        if (Looper.myLooper() == Looper.getMainLooper()) destroyIfUnused(name, false, "a start of it is over, and nothing keeps it");
        else MicroG.onMain(() -> destroyIfUnused(name, false, "a start of it is over, and nothing keeps it"));
    }
    public static ComponentName start(Context from, Intent i) {
        ComponentName external = MicroG.start(from, i);
        if (external != null) return external;
        Manifest.Component c = find(i);
        if (c == null) return HostedApps.start(from, i);
        synchronized (sRunning) {
            Integer n = sStarting.get(c.name);
            sStarting.put(c.name, n == null ? 1 : n + 1);
            postStart(sLastStart, c.name, id -> {
                try {
                    Service s = create(c);
                    synchronized (sRunning) { sStarted.add(c.name); }
                    changed();
                    try (Processes.InScope in = new Processes.InScope(s.getClass().getClassLoader())) {
                        s.onStartCommand(Processes.forLoader(i, s.getClass().getClassLoader()), 0, id);
                    }
                }
                catch (Processes.Exited e) { throw e; }
                catch (Processes.Ended e) { android.util.Log.w("Megler", "service " + c.name + " not started: " + e.getMessage()); }
                catch (Throwable t) { android.util.Log.e("Megler", "service " + c.name + " failed", t); }
                finally {
                    synchronized (sRunning) {
                        Integer left = sStarting.get(c.name);
                        if (left != null && left <= 1) sStarting.remove(c.name);
                        else if (left != null) sStarting.put(c.name, left - 1);
                    }
                }
            });
        }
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
    static void postStart(HashMap<String, Integer> last, String name, java.util.function.IntConsumer start) { postStart(last, name, MicroG::onMain, start); }
    /** The same, posted by `onto`: a service of Google Play services' in an app's process waits for the app's first frame (megler.Later). */
    static void postStart(HashMap<String, Integer> last, String name, java.util.function.Consumer<Runnable> onto, java.util.function.IntConsumer start) {
        synchronized (last) {
            Integer was = last.get(name);
            int id = was == null ? 1 : was + 1;
            last.put(name, id);
            onto.accept(() -> start.accept(id));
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
        final String by = by("stopService");
        synchronized (sRunning) {
            Integer starting = sStarting.get(c.name);
            if ((starting == null || starting <= 0) && !sRunning.containsKey(c.name)) return false;
            MicroG.onMain(() -> { if (!destroyIfUnused(c.name, true, by)) changed(); });
        }
        return true;
    }
    /*
     * The service of that name destroyed when it is neither started nor bound, as Android's activity manager decides it (main
     * thread). Fennec's Gecko child service calls stopSelf in its own onBind, to go as soon as the browser lets go of it:
     * destroyed at once, it ended its process (System.exit in onDestroy) right after the browser had bound it (issue #32).
     * What it is still bound for is unbound first, and the clients that did not keep it are told. `stopped`: it is no longer
     * started from now on. From the same moment it is none of the services running (infos), and it keeps the process as
     * important as a started one until its onDestroy is over, as Android counts a service that is at work. Whether it was.
     */
    private static boolean destroyIfUnused(String name, boolean stopped, String by) {
        Service s;
        HashMap<Intent.FilterComparison, Binding> was;
        synchronized (sRunning) {
            if (stopped) sStarted.remove(name);
            if (sStarted.contains(name) || !sRunning.containsKey(name)) return false;
            was = sBindings.get(name);
            if (was != null) for (Binding b : was.values()) for (Client k : b.clients) if (k.creates) return false;
            // (Nor while a binding of it is asked for and not made yet: it is bound from the moment bindService returns. Alibaba's push library
            // has its service bind itself in its first onBind, to stay, and lets go of its own binding as that is connected.)
            for (java.util.ArrayList<Client> all : sClients.values()) for (Client k : all) if (k.creates && k.binding == null && name.equals(k.service)) return false;
            s = sRunning.remove(name);
            sBindings.remove(name);
            sEnding++;
        }
        // (An app's push library ends the process it runs in from its service's onDestroy: whose doing that was is asked of the log then.)
        android.util.Log.i("Megler", "service " + name + " is destroyed: " + by);
        try {
            if (was != null) {
                for (Binding b : was.values()) for (Client k : new java.util.ArrayList<>(b.clients)) if (drop(k)) disconnected(k, name, true);
                for (Binding b : was.values()) if (b.bound) unbound(s, b);
            }
            try { s.onDestroy(); }
            catch (Processes.Exited e) { throw e; }
            catch (Throwable t) { android.util.Log.e("Megler", "onDestroy of " + name + " failed", t); }
        } finally {
            try { s.meglerEnded(); } catch (Throwable t) { android.util.Log.e("Megler", "foreground end of " + name + " failed", t); }
            synchronized (sRunning) { sEnding--; }
            changed();
        }
        return true;
    }
    /* Who asks: the call, and the nearest code of the app's that led to it. */
    private static String by(String call) {
        StringBuilder out = new StringBuilder(call);
        int n = 0;
        for (StackTraceElement e : new Throwable().getStackTrace()) {
            String c = e.getClassName();
            if (c.startsWith("megler.") || c.startsWith("android.app.") || c.startsWith("android.content.")) continue;
            out.append(n == 0 ? " by " : " < ").append(c).append('.').append(e.getMethodName());
            if (++n == 4) break;
        }
        return out.toString();
    }
    /* How many are being destroyed (destroyIfUnused), under sRunning's lock. */
    private static int sEnding;
    /** Service.stopSelfResult: true when the service stops, false when a later start keeps it or it is not running. */
    public static boolean stopSelf(Service s, int id) {
        // (Another app's service hosted here is asked first: MicroG.stopSelf reads Google Play services to answer.)
        int hosted = HostedApps.stopSelf(s, id);
        if (hosted < 0) hosted = MicroG.stopSelf(s, id);
        if (hosted >= 0) return hosted > 0;
        String k = null;
        synchronized (sRunning) { for (java.util.Map.Entry<String, Service> e : sRunning.entrySet()) if (e.getValue() == s) k = e.getKey(); }
        if (k == null) return false;
        final String name = k, by = by("stopSelf");
        return postStop(sLastStart, name, id, () -> {
            boolean still;
            synchronized (sRunning) { still = sRunning.get(name) == s; }
            if (still && !destroyIfUnused(name, true, by)) changed();
        });
    }
    public static boolean bind(Context from, Intent i, ServiceConnection conn) { return bind(from, i, conn, Context.BIND_AUTO_CREATE); }
    /** With an executor (Context.bindService's, since Android 10): the connection hears of the service on it, whoever binds it here. */
    public static boolean bind(Context from, Intent i, ServiceConnection conn, int flags, java.util.concurrent.Executor executor) {
        if (executor == null) throw new NullPointerException("executor must not be null");
        final OnExecutor on;
        synchronized (sOnExecutor) {
            OnExecutor had = sOnExecutor.get(conn);
            on = had != null ? had : new OnExecutor(conn, executor);
            sOnExecutor.put(conn, on);
        }
        boolean bound = bind(from, i, on, flags);
        if (!bound) synchronized (sOnExecutor) { if (sOnExecutor.get(conn) == on) sOnExecutor.remove(conn); }
        return bound;
    }
    private static final HashMap<ServiceConnection, OnExecutor> sOnExecutor = new HashMap<>();
    private static final class OnExecutor implements ServiceConnection {
        private final ServiceConnection conn;
        private final java.util.concurrent.Executor executor;
        volatile boolean gone;
        OnExecutor(ServiceConnection conn, java.util.concurrent.Executor executor) { this.conn = conn; this.executor = executor; }
        static ServiceConnection whose(ServiceConnection c) { return c instanceof OnExecutor ? ((OnExecutor) c).conn : c; }
        private void tell(Runnable r) { executor.execute(() -> { if (!gone) r.run(); }); }
        @Override public void onServiceConnected(ComponentName name, IBinder b) { tell(() -> conn.onServiceConnected(name, b)); }
        @Override public void onServiceDisconnected(ComponentName name) { tell(() -> conn.onServiceDisconnected(name)); }
        @Override public void onBindingDied(ComponentName name) { tell(() -> conn.onBindingDied(name)); }
        @Override public void onNullBinding(ComponentName name) { tell(() -> conn.onNullBinding(name)); }
    }

    public static boolean bind(Context from, Intent i, ServiceConnection conn, int flags) {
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
        final Intent copy = new Intent(i);
        final Client k = new Client(conn, c.name, (flags & Context.BIND_AUTO_CREATE) != 0);
        if (TRACE) android.util.Log.i("Megler", by("services: " + c.name + " is bound, flags " + flags + ", " + i.getAction() + ", " + conn));
        synchronized (sRunning) {
            java.util.ArrayList<Client> all = sClients.get(conn);
            if (all == null) sClients.put(conn, all = new java.util.ArrayList<>());
            all.add(k);
        }
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Service s;
                synchronized (sRunning) { s = sRunning.get(c.name); }
                if (s == null && k.creates) s = create(c);
                if (s != null) connect(s, c.name, copy, k);
                else synchronized (sRunning) { if (!k.gone) join(k, binding(c.name, copy, null)); }   // (until something else makes it: waited)
            }
            // (its process called exit: megler.Processes.exiting, which the main thread's Looper goes on past)
            catch (Processes.Exited e) { throw e; }
            // (its process ended as its Application was made, megler.Processes: on Android the binding never connects)
            catch (Processes.Ended e) { drop(k); android.util.Log.w("Megler", "binding " + c.name + " failed: " + e.getMessage()); }
            catch (Throwable t) { drop(k); android.util.Log.e("Megler", "binding " + c.name + " failed", t); }
        });
        return true;
    }

    // ---- the bindings of the app's services (Binding), on the main thread; their tables under sRunning's lock

    /* The binding of the service for that intent, made where there is none yet. */
    private static Binding binding(String name, Intent i, ClassLoader of) {
        HashMap<Intent.FilterComparison, Binding> all = sBindings.get(name);
        if (all == null) sBindings.put(name, all = new HashMap<>());
        Intent.FilterComparison key = new Intent.FilterComparison(i);
        Binding b = all.get(key);
        if (b == null) all.put(key, b = new Binding(name, of == null ? i : Processes.forLoader(i, of)));
        return b;
    }
    private static void join(Client k, Binding b) { k.binding = b; b.clients.add(k); }
    /* A client let go of: whether it was still there. */
    private static boolean drop(Client k) {
        synchronized (sRunning) {
            if (k.gone) return false;
            k.gone = true;
            if (k.binding != null) k.binding.clients.remove(k);
            java.util.ArrayList<Client> all = sClients.get(k.conn);
            if (all != null && all.remove(k) && all.isEmpty()) sClients.remove(k.conn);
            return true;
        }
    }

    /* A client joined to its binding of a service that is there, and told of its binder. One let go of meanwhile is told
       nothing; the service was bound for it all the same, and is let go of. */
    private static void connect(Service s, String name, Intent i, Client k) {
        final Binding b;
        boolean ask, again;
        synchronized (sRunning) {
            b = binding(name, i, s.getClass().getClassLoader());
            if (!k.gone) join(k, b);
            ask = !b.asked;
            again = !ask && !k.gone && b.again && b.clients.size() == 1;
            if (ask) b.asked = true;
            if (ask || again) { b.bound = true; b.again = false; }
        }
        if (ask) ask(s, b);
        else tell(k, b);
        if (again) try (Processes.InScope in = new Processes.InScope(s.getClass().getClassLoader())) { s.onRebind(b.intent); }
        if (k.gone) letGo(b);
    }
    /* onBind, and all that wait for its binder told. */
    private static void ask(Service s, Binding b) {
        IBinder binder = null;
        boolean made = false;
        try (Processes.InScope in = new Processes.InScope(s.getClass().getClassLoader())) { binder = s.onBind(b.intent); made = true; }
        finally { if (!made) synchronized (sRunning) { b.asked = b.bound = false; } }   // (thrown: the next client asks again)
        java.util.ArrayList<Client> all;
        synchronized (sRunning) { b.binder = binder; all = new java.util.ArrayList<>(b.clients); }
        for (Client k : all) tell(k, b);
    }
    /* A service just made: bound for the clients that waited for that (without BIND_AUTO_CREATE). */
    private static void waited(Service s, String name) {
        java.util.ArrayList<Binding> all = new java.util.ArrayList<>();
        synchronized (sRunning) {
            HashMap<Intent.FilterComparison, Binding> of = sBindings.get(name);
            if (of != null) for (Binding b : of.values()) if (!b.asked && !b.clients.isEmpty()) {
                b.asked = b.bound = true;
                b.intent = Processes.forLoader(b.intent, s.getClass().getClassLoader());
                all.add(b);
            }
        }
        for (Binding b : all) ask(s, b);
    }
    /* The binder told, once for a connection however many times it was bound to it. */
    private static void tell(Client k, Binding b) {
        synchronized (sRunning) {
            if (k.gone || k.told) return;
            k.told = true;
            for (Client o : sClients.get(k.conn)) if (o != k && o.told && o.binding != null && o.binding.service.equals(b.service) && o.binding.binder == b.binder) return;
        }
        ComponentName name = new ComponentName(Native.packageName(), b.service);
        try { if (b.binder != null) k.conn.onServiceConnected(name, b.binder); else k.conn.onNullBinding(name); }
        catch (Processes.Exited e) { throw e; }
        catch (Throwable t) { android.util.Log.e("Megler", "onServiceConnected of " + b.service + " failed", t); }
    }
    /* The service of a client's gone, for good (its binding dead: it is not connected again) or with its process. */
    private static void disconnected(Client k, String service, boolean dead) {
        if (!k.told) return;
        ComponentName name = new ComponentName(Native.packageName(), service);
        try {
            k.conn.onServiceDisconnected(name);
            if (dead) k.conn.onBindingDied(name);
        } catch (Throwable t) { android.util.Log.e("Megler", "onServiceDisconnected of " + service + " failed", t); }
    }
    private static void unbound(Service s, Binding b) {
        boolean again = false;
        b.bound = false;
        try (Processes.InScope in = new Processes.InScope(s.getClass().getClassLoader())) { again = s.onUnbind(b.intent); }
        catch (Processes.Exited e) { throw e; }
        catch (Throwable t) { android.util.Log.e("Megler", "onUnbind of " + b.service + " failed", t); }
        b.again = again;
    }
    /* A client of the binding has gone: onUnbind where it was the last, and the service destroyed where nothing keeps it. */
    private static void letGo(Binding b) {
        Service s;
        synchronized (sRunning) {
            HashMap<Intent.FilterComparison, Binding> of = sBindings.get(b.service);
            s = b.bound && b.clients.isEmpty() && of != null && of.containsValue(b) ? sRunning.get(b.service) : null;
        }
        if (s != null) unbound(s, b);
        destroyIfUnused(b.service, false, "its last binding went, and it is not started");
    }

    /** The flag trace-services: who binds an app's services and who lets them go is said. */
    private static final boolean TRACE = Native.flag("trace-services");

    public static void unbind(ServiceConnection conn) {
        if (TRACE) android.util.Log.i("Megler", by("services: let go of by " + conn));
        synchronized (sOnExecutor) {
            OnExecutor on = sOnExecutor.remove(conn);
            if (on != null) { on.gone = true; conn = on; }
        }
        unbindIt(conn);
    }
    private static void unbindIt(ServiceConnection conn) {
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
        final java.util.ArrayList<Binding> of = new java.util.ArrayList<>();
        synchronized (sRunning) {
            java.util.ArrayList<Client> all = sClients.get(conn);
            if (all == null) return;
            for (Client k : new java.util.ArrayList<>(all)) {
                // (one not made yet lets go as it is made: connect)
                if (k.binding != null && !of.contains(k.binding)) of.add(k.binding);
                drop(k);
            }
        }
        // (onUnbind, and destroyed unless something keeps it -- later, on the main thread, as on Android)
        if (!of.isEmpty()) MicroG.onMain(() -> { for (Binding one : of) letGo(one); });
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
                        try { s.onCreate(); }
                        catch (Throwable t) {
                            try { s.meglerEnded(); } catch (Throwable ignored) { }
                            if (t instanceof Error) throw (Error) t;
                            if (t instanceof Exception) throw (Exception) t;
                            throw new RuntimeException(t);
                        }
                        p.services.put(name, s);
                    }
                    // (onBind once for a service, as Android asks it once and gives every binding that binder.)
                    if (!p.binders.containsKey(name)) p.binders.put(name, s.onBind(Processes.forLoader(i, p.classLoader())));
                    b = p.binders.get(name);
                  }
                }
                boolean letGo = false;
                synchronized (sIsolated) {
                    // (let go of while it was made: nothing to tell, and the process ends unless another binding keeps it)
                    if (sPendingIsolated.remove(conn) == null) {
                        boolean kept = sPendingIsolated.containsValue(key);
                        if (!kept) for (Isolated o : sIsolated.values()) if (o.process == p || key.equals(o.key)) { kept = true; break; }
                        letGo = !kept;
                    } else {
                        sIsolated.put(conn, new Isolated(p, cn, run, key));
                    }
                }
                if (letGo) { Processes.end(p, "its binding was let go while it was made (" + name + ")"); return; }
                if (!sIsolated.containsKey(conn)) return;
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
        synchronized (sIsolated) {
            for (java.util.Iterator<java.util.Map.Entry<ServiceConnection, Isolated>> i = sIsolated.entrySet().iterator(); i.hasNext(); ) {
                java.util.Map.Entry<ServiceConnection, Isolated> e = i.next();
                if (e.getValue().process == process) { told.add(e); i.remove(); }
            }
        }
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
        changed();
        final java.util.ArrayList<Client> left = new java.util.ArrayList<>();
        synchronized (sRunning) {
            for (String name : gone) {
                HashMap<Intent.FilterComparison, Binding> was = sBindings.remove(name);
                if (was != null) for (Binding b : was.values()) for (Client k : new java.util.ArrayList<>(b.clients)) if (drop(k)) left.add(k);
            }
        }
        if (!left.isEmpty()) MicroG.onMain(() -> {
            for (Client k : left) if (!Processes.isOf(OnExecutor.whose(k.conn).getClass().getClassLoader(), scope)) disconnected(k, k.binding.service, false);
        });
    }

    /** A system service by name, or null for those Megler has nothing for. */
    public static Object system(String name, Context c) {
        switch (name) {
        case Context.AUDIO_SERVICE: return new android.media.AudioManager();
        case Context.VIBRATOR_SERVICE: return new android.os.Vibrator();
        case Context.VIBRATOR_MANAGER_SERVICE: return new android.os.VibratorManager();
        case Context.CLIPBOARD_SERVICE: return new ClipboardManager(ContextImpl.app(), null);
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

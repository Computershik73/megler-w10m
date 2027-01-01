// Megler: the app's other processes -- a component's android:process, Play Store's ":download_service" -- each a class scope
// of the app's own APK (megler.ServiceClassLoader) with an Application of its own, as Android runs them apart: the code there
// has statics of its own and an Application made for that process, whose ActivityManager names it (getRunningAppProcesses
// has it for this pid).
//
// Why. Play Store's Application builds an object graph of its own for each of its processes, by the name ActivityManager gives
// the process it runs in (its afuu), and keeps it in statics (its xlr); its download service, made in the app's own process
// here, asked that graph for the download service's part and had the main process's ("dph cannot be cast to qdh"), and Play
// Store had nothing to download with. A service whose process is another one is made in that process's scope
// (megler.Services). Its binder reaches the rest of the app through transact: AIDL's asInterface takes an object of another
// scope for a remote one, its interface being another class there, as Google Play services' binders do (docs/MICROG.md).
//
// The scope's Application is made, attached and created once, on the main thread, the first time a component of that process
// is; its context is the app's, but for its class loader, its Application and its ActivityManager.
//
// Which process the app's own scope is. Android starts the process an activity's manifest names for it, and the app runs as
// the process of the activity it is started for (own, started): its launcher activity's, or the one's another app asked for.
// That is the package's own for most apps; the Google app has its launcher's GoogleAppActivity in ":googleapp", Gemini's link
// opens its GatewayActivity in ":search", and only three services are in the package's own process. Its Application
// builds the object graph (Hilt's component) of the process it is told it runs in; told the package's own, it built that
// one, without the entry points of ":googleapp", and GoogleAppActivity ended its start with "Cannot cast tdd to bkxw". Every
// place that names the process says the own scope's then: Application.getProcessName, ActivityThread.currentProcessName,
// Process.myProcessName, ActivityManager, and /proc/self's cmdline and status (Native.setProcessName). The package's own
// process is then a scope like any other, for its components.
//
// An activity of another process than the own scope's runs in that process's scope, with its Application, as its services
// do (megler.AppRunner.make; activityBase): the Google app's ":googleapp" opens activities of ":search". The providers of
// every process are made in the app's own scope as it starts, as before, and a receiver of the manifest's in another process
// is not run (megler.Broadcasts) -- but for a provider of a process other than the package's own and the own scope's
// (deferProvider), made in that process's scope as the process starts, or as the provider is first asked for, which starts
// it, as Android does. Yandex Passport keeps its InternalProvider in ":passport" and takes the process whose provider was
// created for the passport's own: made in the app's scope, it told Yandex Market's main activity it was not in the main
// process ("You must init passport api only on main application process", reports #269 #270 #281), and Yandex Smart Home's
// ":passport" sign-in waited a minute for its graph and ended ("Dagger init timeout", report #284). Google Play services'
// own package, run as an app, keeps its processes one (apart), as in
// every app that hosts them (megler.MicroG). A process whose Application throws as it is made ends, as it crashes on
// Android: its components are not made from then on (Ended), and the app's other processes go on. A process whose code calls
// System.exit ends alone too, and a component of it made later starts it again (exiting, end).
//
// Each of these processes has a pid of its own (make), as on Android: Process.myPid and getpid in its native code say it,
// /proc/<it> is its /proc/self, for its Java code too, which opens a file in a native method of libcore's
// (mg_bionic_code_process), its native exit and _exit end it alone, and Process.killProcess of it ends it. Gecko keeps its
// child processes by pid, and with the app's in every one Fennec's parent took a child for itself (issue #93).
//
// An intent that goes from one scope to another -- a broadcast, a service's start or binding, an activity's start, a new
// intent for one that is there -- has the objects among its extras made again by the receiving scope's classes (forLoader),
// as Android's parcelling of it between processes makes them: Play Store's download service broadcasts its progress with a
// parcelled proto of its own scope's class, and the main process's receiver ended casting it to its own
// ("ProtoParsers$InternalDontUse cannot be cast to ProtoParsers$InternalDontUse"); and WeChat ended as an activity of the
// package's own process was started with a callback of the class ":tools" has (report #337).
//
// An isolated service (android:isolatedProcess) bound with an instance name (Context.bindIsolatedService) runs in a process of
// its own for each name, as Android starts one for each (instance): Chrome's renderers, each a SandboxedProcessService0 bound
// as instance "0", "1"... Its native code is a scope of the linker's own too -- its own copy of each library, Chrome's
// libchrome.so with its own globals, command line and Mojo -- and is told a pid of its own (getpid, Process.myPid), its process
// isolated (Process.isIsolated). Its exit or _exit ends it alone (exited: the core parks the calling thread for good), as do its
// last binding going (megler.Services.unbind: Android kills an isolated process that has no service left) and
// Process.killProcess of its pid; those who had bound its services hear onServiceDisconnected, as on Android. What it held goes
// back then, as the kernel gives back a process that dies (Native.processEnded): its threads stop for good at their next wait
// or in the middle of its code, and its own copies of the native libraries are unloaded, with what they mapped.
//
// Each process has a list of security providers of its own (java.security.Security), as on Android: libcore keeps one for
// each of these scopes, a fresh process's at first (ownProviders; core/libcore-overlay/sun/security/jca/Providers.java.members).
// The Google app's Application puts Google's SslGuard first in the list of every process it runs in and ends when it cannot;
// with one list for all, its ":search" ended so whenever ":googleapp" had put SslGuard there before it. And a default handler
// of uncaught exceptions of its own (Thread.setDefaultUncaughtExceptionHandler: core/libcore-overlay/java/lang/
// Thread.java.members), at first the platform's, which ends that process alone (Crash): a crash reporter in a process made
// later stood over the app's own, and what nothing caught there went down both and ended the app (issue #141).
package megler;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import java.util.HashMap;

public final class Processes {
    private Processes() {}

    /** One of the app's other processes: its name, its class scope, its Application. */
    public static final class Scope {
        public final String name;
        final ClassLoader loader;
        Application app;
        /* What its Application threw as it was made: the process ended there, as it would on Android (make). */
        Throwable ended;
        /* A process that has ended (end): a component of it made later starts it again, in a scope of its own (of); an isolated
           one's services are not bound again, and a new binding gets a new process. */
        volatile boolean dead;
        final Context context;
        /* Its own pid (PID_BASE and its class scope's number), as every process of Android's has one; 0 for a scope made by a
           build that gave none. */
        final int pid;
        /* An isolated process's (instance): its services bound by instance name, ended when the last binding goes. */
        final boolean isolated;
        /* The services made in an isolated process, by class (megler.Services.bindIsolated), and the binder each gave. */
        final HashMap<String, android.app.Service> services = new HashMap<>();
        final HashMap<String, android.os.IBinder> binders = new HashMap<>();
        /* Another package's whose code runs here (webView): its ApplicationInfo, as Android gives an external service's process
           -- that package's, under the app's name; null for the app's own processes. */
        volatile android.content.pm.ApplicationInfo appInfo;
        Scope(String name, ClassLoader loader, int pid, boolean isolated) {
            this.name = name;
            this.loader = loader;
            this.pid = pid;
            this.isolated = isolated;
            this.context = new ProcessContext(this, ContextImpl.app());
        }
        /* The package's LoadedApk in this process, as each process of Android's has one. */
        private android.app.LoadedApk mLoaded;
        synchronized android.app.LoadedApk loaded() { if (mLoaded == null) mLoaded = android.app.ActivityThread.meglerOfProcess(loader, appInfo); return mLoaded; }
        public boolean isolated() { return isolated; }
        public ClassLoader classLoader() { return loader; }
        public Application application() { return app; }
        /** The base context of an activity of this process (megler.AppRunner.make): one of its own, as an activity's is, with its
         *  own theme, and this process's class loader, Application and ActivityManager. */
        public Context activityBase() { return new ProcessContext(this, ContextImpl.forActivity()); }
    }

    /* The process the app's own scope runs as (own); null until megler.AppRunner names it (started). */
    private static volatile String sOwn;

    /** The Android process the app's own scope is (its class loader, its Application, the core's /proc/self): the process of the
     *  activity it was started for (started); the package's own before that, and for an app whose activities name none. */
    public static String own() {
        String o = sOwn;
        return o != null ? o : Native.packageName();
    }

    /**
     * The app runs as the process of `first`, the activity it is started for (its launcher activity, or the one another app asked
     * for): megler.AppRunner.run, before any of the app's code runs or its Application is made. Null: the package's own.
     */
    static void started(Manifest.Component first) {
        String process = first != null && apart() ? Manifest.processOf(first) : Native.packageName();
        sOwn = process;
        if (process.equals(Native.packageName())) return;
        Native.setProcessName(process);
        android.util.Log.i("Megler", "the app runs as the process " + process + ", its first activity's (" + first.name
            + "); its package's own process and its others are class scopes of their own");
    }

    /* Whether the app's processes run apart: not those of Google Play services' own package run as an app, whose processes
       are one here, as in every app that hosts them (megler.MicroG; megler.Broadcasts runs their receivers of every process). */
    private static boolean apart() { return !GooglePackages.GMS.equals(Native.packageName()); }

    /** The process of the code that asks, as Application.getProcessName tells it: the scope's of the closest of the app's classes
     *  up the stack (nameOf), else the own scope's. */
    public static String current() {
        String scoped = nameOf(dalvik.system.VMStack.getClosestUserClassLoader());
        return scoped != null ? scoped : own();
    }

    /** Whether a call into `binder` crosses from the calling code's process (current) to another: the binder's class is of
     *  another scope (nameOf; the own scope's where none). Asked by Binder.transact as the callee threw. */
    public static boolean otherProcess(Object binder) {
        String callee = nameOf(binder.getClass().getClassLoader());
        return !(callee != null ? callee : own()).equals(current());
    }

    /** The scope of the process an activity of the app's runs in (megler.AppRunner.make): null for the own scope's, and for
     *  Google Play services' own package. */
    public static Scope ofActivity(Manifest.Component c) { return apart() ? of(c) : null; }

    /** The context a process's context is over (Scope.activityBase: an activity's own); any other context itself. */
    public static Context ownBase(Context c) { return c instanceof ProcessContext ? ((ProcessContext) c).getBaseContext() : c; }

    /** The Applications of the app's other processes made so far, for what the platform tells every one (megler.Screen's
     *  configuration, megler.AppRunner's trimMemory). */
    public static java.util.List<Application> applications() {
        java.util.ArrayList<Application> l = new java.util.ArrayList<>();
        for (Scope s : sNamed) if (s.app != null && s.ended == null && !s.dead) l.add(s.app);
        return l;
    }

    /**
     * What a component of a process that ended as its Application was made gets (of): on Android that process crashed as it
     * started, the component was never made, and the app's other processes go on.
     */
    public static final class Ended extends RuntimeException {
        Ended(Scope s, String component) {
            super("process " + s.name + " ended as its Application was made (" + s.ended + "), as it crashes on Android: " + component
                + " is not made", s.ended);
        }
    }

    /**
     * What unwinds the thread that called exit in one of the app's other processes (exiting): that process has ended, and the
     * thread goes no further in its code. The main thread's Looper goes on past it to its next message (android.os.Looper),
     * another Looper's thread ends with its loop, and any other thread ends quietly (megler.AppRunner's uncaught handler).
     */
    public static final class Exited extends Error {
        public final String process;
        Exited(String process, int status) {
            super("process " + process + " called exit(" + status + ") and ended, as on Android: the app's other processes go on");
            this.process = process;
        }
        /** Of the main thread, taken out of a process that ended as it was starting it (leave). */
        Exited(String process) {
            super("process " + process + " ended with the main thread in its code: the app's other processes go on");
            this.process = process;
        }
    }

    /**
     * Runtime.exit, System.exit or Runtime.halt as the core's JVM_Exit is about to end the app (core/src/dvm/mg_dvm_jvm.c asks
     * here first). Called by code of one of the app's other processes -- the closest of the app's classes up the stack being
     * of that process's scope -- it ends that process alone, as Android ends only the process that calls it (end), the
     * runtime is not left shutting down, and Exited is thrown, unwinding the thread that called it: the main thread, which is
     * every process's here, goes on (android.os.Looper). Called by the app's own process's code, it returns, and the app
     * ends as before -- to be started again, a new process, where it ends with activities still to come or with one of
     * another of its processes on the stack (megler.Restarts: ProcessPhoenix's way).
     *
     * Why. Fennec (Firefox's Gecko) runs its GPU and content processes as services in processes of their own
     * (GeckoServiceChildProcess), and such a service calls System.exit(0) in its onDestroy, on the main thread: the whole
     * app ended with it as its first screen was left (issue #32).
     *
     * And called by Google Play services' own code, hosted here, it ends nothing either, as Process.killProcess does not: they
     * end their process now and then to have it started again with new settings (their PhenotypeProcessReaper: "Killing process
     * to refresh experiment configuration"), by killProcess and then exit, and that process is the app's, which closed with no
     * word of why.
     */
    static void exiting(int status) {
        Scope s = scopeOf(dalvik.system.VMStack.getClosestUserClassLoader());
        if (s == null && (MicroG.calledByHosted() || MicroG.calledByModule())) {
            android.util.Log.w("Megler", "System.exit(" + status + "): Google Play services' own code ends their process to start them again; "
                + "here that process is the app's, which goes on", new Throwable("asked here"));
            runtimeGoesOn();
            throw new Exited(GooglePackages.GMS, status);
        }
        if (s == null) {
            try { Restarts.atExit(status); }
            catch (Throwable t) { android.util.Log.w("Megler", "the app ends; whether it is to be started again could not be told: " + t); }
            return;
        }
        end(s, "its code called exit(" + status + ")");
        runtimeGoesOn();
        // (The main process has ended before it: nothing of the app is left. Ahead of what is posted, the activities it started among it.)
        if (sMainEndedBy != null) new android.os.Handler(android.os.Looper.getMainLooper()).postAtFrontOfQueue(Processes::leave);
        throw new Exited(s.name, status);
    }

    /* The other process of the app's that ended the main one (mainKilled); and how long it goes on at most, one that does not end itself. */
    private static volatile String sMainEndedBy;
    private static final long GOES_ON_MS = 3000;

    /**
     * android.os.Process.killProcess of the app's main process: whether another of the app's processes asks, by the pid the main one gave it. That process goes on, as on Android, and what it starts
     * makes a new main process. The two are one native process here, which ends as the other does, or a moment later, and is started again for the activities still to come (megler.Restarts).
     *
     * ProcessPhoenix 3 restarts an app so: its activity, of ":phoenix", ends the main process -- which only started it, and no longer exits itself as with ProcessPhoenix 1 and 2 --, starts the
     * intents it was given and exits. The call ended ":phoenix" instead, before the intents, and the app stayed as it was: "Finish" on Aurora Store's first pages did nothing.
     */
    public static boolean mainKilled() {
        Scope s = scopeOf(dalvik.system.VMStack.getClosestUserClassLoader());
        if (s == null || s.pid == 0) return false;
        if (sMainEndedBy != null) return true;
        sMainEndedBy = s.name;
        android.util.Log.i("Megler", "Process.killProcess: the process " + s.name + " ends the app's main process and goes on: what it starts, the app is started again for");
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(Processes::leave, GOES_ON_MS);
        return true;
    }
    static String mainEndedBy() { return sMainEndedBy; }
    /* (On the main thread, from no code of the app's: the end is the app's own process's, Restarts.atExit.) */
    /** The process has nothing left to do (megler.Push), and ends as an app's does whose main process was ended. */
    static void finished() { leave(); }
    private static void leave() {
        Installs.settle();
        Native.killing();
        Runtime.getRuntime().halt(0);
    }

    /**
     * Whether class scope `scope` (Native.thrownInService) is that of one of the app's other processes, which has a pid of its
     * own (make) and ends when a thread of it ends with an uncaught exception (endForUncaught, and Crash below).
     */
    static boolean ownPid(int scope) {
        Scope s = scopeOf(ServiceClassLoader.ofScope(scope));
        return s != null && s.pid != 0;
    }

    /**
     * A thread of a process with a pid of its own (ownPid) ended with an uncaught exception: the process ends, as Android's
     * runtime ends a process whose thread throws to its end, and those who bound its services are told it died
     * (Services.died): Chrome then shows the tab as crashed, and loads it again when asked. It ran on without that thread:
     * Chrome's renderer for Speedometer faulted in its native code on its main thread (the fault contained, the native call's
     * exception) and the page stayed as it was, Chrome never told (HP Elite x3, 0.1.0.798). So does a process that is not
     * isolated, its clients told onServiceDisconnected (Services.ended): Fennec's GPU process (:gpu) faulted in its Gecko
     * thread's native code and went on with no Gecko, and the browser, never told, waited for it with a white page (issue
     * #93; Gecko starts a GPU process again, or draws without one, when it hears its GPU process died). Its other threads
     * run on, as for any process that ends here (end). False for a thread of the app's own process.
     */
    static boolean endForUncaught(int scope, String thread) {
        Scope s = scopeOf(ServiceClassLoader.ofScope(scope));
        return s != null && s.pid != 0 && end(s, "its thread " + thread + " ended with an uncaught exception");
    }

    /*
     * The default handler of uncaught exceptions of the process of class scope `scope`, 0: the app's own process, told of or
     * set whoever asks; Thread.getDefaultUncaughtExceptionHandler and set... are those of the process of the code that asks
     * (core/libcore-overlay/java/lang/Thread.java.members).
     */
    static Thread.UncaughtExceptionHandler defaultHandler(int scope) {
        try {
            return (Thread.UncaughtExceptionHandler) Thread.class.getMethod("meglerDefaultHandler", int.class).invoke(null, scope);
        } catch (ReflectiveOperationException e) {
            android.util.Log.w("Megler", "the app's processes have one default uncaught-exception handler between them: " + e);
            return Thread.getDefaultUncaughtExceptionHandler();
        }
    }
    static void defaultHandler(int scope, Thread.UncaughtExceptionHandler h) {
        try {
            Thread.class.getMethod("meglerDefaultHandler", int.class, Thread.UncaughtExceptionHandler.class).invoke(null, scope, h);
        } catch (ReflectiveOperationException e) {
            android.util.Log.w("Megler", "the app's processes have one default uncaught-exception handler between them: " + e);
        }
    }

    /* A process's default handler until its code sets another, which then mostly passes on to it: the platform's, which ends
       the process on Android (RuntimeInit's KillApplicationHandler), and ends it alone here. */
    private static final class Crash implements Thread.UncaughtExceptionHandler {
        private final Scope s;
        Crash(Scope s) { this.s = s; }
        @Override public void uncaughtException(Thread t, Throwable e) {
            if (e instanceof Exited) return;
            android.util.Log.e("Megler", "process " + s.name + "'s thread " + t.getName()
                + " ended with an uncaught exception; its process ends with it, as on Android, and the app goes on", e);
            end(s, "its thread " + t.getName() + " ended with an uncaught exception");
        }
    }
    /* What a thread that still runs in a process that has ended, or in one whose default handler is none, ends with. */
    private static final Thread.UncaughtExceptionHandler LOGGED = (t, e) -> { };

    /**
     * A thread ends with an exception nothing caught, thrown in the process of class scope `scope`, one with a pid of its own
     * (ownPid; megler.AppRunner's pre-handler, on that thread): it is logged as Android's runtime logs it, and the thread's own
     * handler has it, or else its process's default one. That is given to the thread here, as it has no frame of its process's
     * code left by which Thread would know whose it is.
     */
    static void uncaught(int scope, Thread t, Throwable e) {
        Scope s = scopeOf(ServiceClassLoader.ofScope(scope));
        if (s == null) return;
        android.util.Log.e("AndroidRuntime", "FATAL EXCEPTION: " + t.getName() + "\nProcess: " + s.name + ", PID: " + s.pid, e);
        Thread.UncaughtExceptionHandler own = t.getUncaughtExceptionHandler();
        if (own != null && !(own instanceof ThreadGroup)) return;
        for (ThreadGroup g = (ThreadGroup) own; g != null; g = g.getParent()) if (g.getClass() != ThreadGroup.class) return;
        Thread.UncaughtExceptionHandler h = s.dead ? null : defaultHandler(scope);
        t.setUncaughtExceptionHandler(h != null ? h : LOGGED);
    }

    /**
     * An exception nothing caught on the main thread (android.os.Looper.loop), which runs every process's messages here: when
     * the code that threw is that of another of the app's processes, one with a pid of its own (Native.thrownInService,
     * ownPid) and no activity -- a process of services, receivers or providers alone, whose main thread on Android is its own
     * --, that process ends alone (endForUncaught), as Android ends a process whose main thread throws, and true: the main
     * thread goes on with the rest. exteraGram's ":widgets" process posts its Crashlytics start to its main thread, where
     * FirebaseApp has never been made (its FirebaseInitProvider is the app's process's): the IllegalStateException ended the
     * whole app at its start (report #240). False for anything else, which ends the app as before: an exception of the app's
     * own process, or of a process with activities, whose window would stay on the screen with its process gone.
     */
    public static boolean endForMainThread(Throwable t) {
        int scope;
        try {
            scope = Native.thrownInService(t);
        } catch (Throwable e) {
            return false;
        }
        if (scope == 0 || !ownPid(scope)) return false;
        Scope s = scopeOf(ServiceClassLoader.ofScope(scope));
        if (s == null || s.dead) return false;
        for (Manifest.Component a : Manifest.activities)
            if (s.name.equals(Manifest.processOf(a))) return false;
        android.util.Log.e("Megler", threadsOf(scope) + " code on the main thread ended with an uncaught exception; its process ends with it, as on Android, and the app goes on", t);
        return endForUncaught(scope, "main");
    }

    /**
     * An exception nothing caught on the main thread out of a message that is a hosted package's own (Google Play services':
     * ServiceClassLoader): its Runnable, or its Handler where it has none (`of`), is of their code, and the outermost code of the
     * throw is (Native.thrownInService). On Android such a message runs on the main thread of their process, which ends of it and
     * is started again when it is next asked for, and the app that uses them goes on: so does it here, the main thread with the
     * next message. What an app's or the framework's own message ran of theirs is not one: an activity of theirs being
     * started, say (megler.AppRunner).
     *
     * GmsCore makes such exceptions on purpose: an Error in a task of its background threads is posted to its main thread to be
     * thrown there ("rethrowing error from lowpool[12]"). One such Error, a method of Android's that was not here, ended every
     * app of a phone signed in to Google, again and again (android.security.keystore.recovery.RecoveryController).
     */
    public static boolean serviceThrew(Throwable t, Object of) {
        int scope = 0;
        try {
            for (ClassLoader l = of == null ? null : of.getClass().getClassLoader(); l != null && scope == 0; l = l.getParent())
                if (l instanceof ServiceClassLoader) scope = Native.thrownInService(t);
        } catch (Throwable e) {
            return false;
        }
        if (scope == 0 || ownPid(scope)) return false;
        android.util.Log.e("Megler", threadsOf(scope) + " code on the main thread ended with an uncaught exception; on Android its process would, and the app goes on", t);
        return true;
    }

    /**
     * While it is open, the thread's context class loader is that of the process whose code (of class loader `code`) runs on
     * it, when that is another of the app's processes: on Android each process's main thread has its own loader there, and the
     * threads its code starts take it from the thread that starts them. The main thread here is the app's own scope's, so a
     * service of another process made, started or bound on it ran with the app's own loader there: java.util.ServiceLoader and
     * code like it loaded that scope's class for a name, which is not the class the process's own code has -- Bilibili concept's
     * ":ijkservice" ended on "BuvidHelperImpl cannot be cast to IBuvid" (issue #102), as CCTV News' ":channel" did in its
     * Application before (make). Nothing changes where the code is the own scope's, or the loader is that process's already.
     * The main thread can be taken out of that code while it is open, should the process end (inside).
     */
    static final class InScope implements AutoCloseable {
        private final Thread thread = Thread.currentThread();
        private final ClassLoader before = thread.getContextClassLoader();
        private final boolean set, main;
        private final Scope outer;
        InScope(ClassLoader code) {
            Scope s = scopeOf(code);
            set = s != null && !isOf(before, s.loader);
            if (set) thread.setContextClassLoader(s.loader);
            main = s != null && android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
            outer = main ? inside(s) : null;
        }
        @Override public void close() {
            if (main) inside(outer);
            if (set) thread.setContextClassLoader(before);
        }
    }

    /* The scope of class loader `l` (or one under it); null for the app's own process. (As nameOf.) */
    private static Scope scopeOf(ClassLoader l) {
        Scope[] named = sNamed;
        if (l == null || named.length == 0) return null;
        for (ClassLoader at = l; at != null; at = at.getParent())
            for (Scope s : named)
                if (s.loader == at) return s;
        return null;
    }

    /**
     * A process of the app's ends: it is dead from now on, so that the next component of it makes a fresh scope with an
     * Application of its own (of), as Android starts the process again; its services go with it, their clients told
     * onServiceDisconnected (megler.Services.ended). It keeps its name for the threads it started, which go on running, as for
     * a process whose Application failed (make): there is one native process here, and nothing can stop a thread from
     * outside. An isolated process (exited, killed, Services.unbind) also has those who bound its services told it is gone
     * (megler.Services.died), as Android tells them when the process dies; its native code's own exit, should it come later,
     * parks the thread that calls it (the core keeps the scope a process's). False when it had ended.
     */
    static boolean end(Scope s, String why) {
        synchronized (s) {
            if (s.dead) return false;
            s.dead = true;
        }
        android.util.Log.i("Megler", "process " + s.name + (s.pid != 0 ? " (pid " + s.pid + ")" : "") + " ends: " + why
            + ", as Android ends that process alone; its services are gone, and the app's other processes go on");
        // (Its handler with it: a thread of it that runs on and throws has nobody to tell.)
        if (s.pid != 0) defaultHandler(s.pid - PID_BASE, LOGGED);
        if (sInside == s && android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) leave(s);
        Services.ended(s);
        if (s.isolated) {
            Services.died(s);
            // Its threads stop and its own copies of the native libraries go, with what they mapped, as the kernel frees a
            // process that dies: each of Chrome's renderers held a libchrome.so of 101 MB that stayed (and its linker's 192 MB
            // reservation), and the fourth found no room in the app's 2 GB (0.1.0.765).
            if (s.loader instanceof ServiceClassLoader) Native.processEnded(((ServiceClassLoader) s.loader).scope());
        }
        return true;
    }

    /*
     * The main thread is every process's here: it makes its Application and runs its onCreate (make), and its services' code (InScope). Where that waits for a thread of the process's
     * own, and the process has ended by that thread -- a fault of its native code, which stops it for good, or its exit --, nobody ever answers, and with the main thread the whole app
     * stood still: WeChat's ":tools" ended so as its first tasks ran beside its Application (site report #402). On Android that process dies with all its threads, its main one among
     * them. So the main thread is taken out of it: whatever wait it is in ends with Exited, again and again until it has left, as code that catches what it does not know may wait
     * once more. (One process may start another from its code, on the same thread: the innermost is the one it can be taken out of, then the one around it.)
     */
    private static volatile Scope sInside;
    /* On the main thread: it runs the code of `s` from now on, null: the app's own; what it ran before. */
    private static Scope inside(Scope s) {
        final Scope before = sInside;
        sInside = s;
        Native.mayLeave(s != null);
        if (s != null && s.dead) leave(s);
        return before;
    }
    private static void leave(Scope s) {
        Thread t = new Thread(() -> {
            boolean said = false;
            while (sInside == s) {
                if (Native.leaveWait(new Exited(s.name)) && !said) {
                    said = true;
                    android.util.Log.i("Megler", "process " + s.name + " has ended with the main thread in its code: it is taken out of what it waits for there");
                }
                try { Thread.sleep(20); } catch (InterruptedException e) { /* nobody's */ }
            }
        }, "megler-leave");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Whether `o` -- a message's callback, else its handler -- is code of an isolated process of the app's that has ended (its
     * class's loader is that process's): then the main thread, every process's here, does not run that message
     * (android.os.Looper.loop), as on Android it was in that process's own queue and went with it. Chrome's short sandboxed
     * process called exit(0) ten seconds after Chrome started, a Runnable of its code it had posted ran 200 ms later and called
     * its native code, which the call refused as the process had ended (IllegalStateException), and that ended the app (HP
     * Elite x3, 0.1.0.804). Said once for each process.
     */
    public static boolean droppedForEnded(Object o) {
        // (The flag keep-ended-messages runs them as before 0.1.0.806, to tell what dropping them does.)
        if (sKeepEnded < 0) sKeepEnded = Native.flag("keep-ended-messages") ? 1 : 0;
        if (sKeepEnded == 1) return false;
        Scope s = o == null ? null : scopeOf(o.getClass().getClassLoader());
        if (s == null || !s.dead || !s.isolated) return false;
        droppedSaid(s.name, "a message of its code (" + o.getClass().getName() + ")");
        return true;
    }

    /** Whether `t` is the refusal of a call into an ended isolated process's native code (mg_dvm_interp.c), or to load a library of it, which the main thread drops with that process's work. */
    public static boolean endedCodeRefused(Throwable t) {
        String m = t instanceof IllegalStateException || t instanceof UnsatisfiedLinkError ? t.getMessage() : null;
        if (m == null || !m.contains(": the process of its code (pid ") || !m.endsWith(") has ended")) return false;
        droppedSaid(m.substring(m.indexOf("(pid "), m.length() - " has ended".length()), "a message whose code called into it (" + m + ")");
        return true;
    }

    private static int sKeepEnded = -1;
    private static final java.util.Set<String> sDroppedSaid = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private static void droppedSaid(String process, String what) {
        if (sDroppedSaid.add(process))
            android.util.Log.i("Megler", "process " + process + " has ended: " + what + " is not run on the main thread, as its own queue went with it on Android");
    }

    /** Whether class loader `l` is `scope`'s or under it. */
    static boolean isOf(ClassLoader l, ClassLoader scope) {
        for (ClassLoader at = l; at != null; at = at.getParent()) if (at == scope) return true;
        return false;
    }

    /*
     * Runtime.exit marked the runtime as shutting down and ran the shutdown hooks before it reached the core: the mark is taken
     * off, as the app's process does not end, and the hooks that ran are taken out of the list, as a thread cannot be started
     * twice (the app's own exit later starts those still there).
     */
    private static void runtimeGoesOn() {
        try {
            Runtime r = Runtime.getRuntime();
            java.lang.reflect.Field down = Runtime.class.getDeclaredField("shuttingDown");
            down.setAccessible(true);
            down.setBoolean(r, false);
            java.lang.reflect.Field hooks = Runtime.class.getDeclaredField("shutdownHooks");
            hooks.setAccessible(true);
            Object l = hooks.get(r);
            if (l instanceof java.util.List)
                synchronized (l) { ((java.util.List<?>) l).removeIf(t -> t instanceof Thread && ((Thread) t).getState() == Thread.State.TERMINATED); }
        } catch (ReflectiveOperationException | RuntimeException e) {
            android.util.Log.w("Megler", "the runtime stays marked as shutting down after a process's exit: " + e);
        }
    }

    /**
     * The platform has put its security providers in (AndroidKeyStore, the app's network security configuration's) and the
     * app's code is about to run (megler.AppRunner.run): another of the app's processes, made later, begins with the list of
     * providers as it is now, as a fresh process of Android's would. Each of them has a list of its own
     * (java.security.Security: core/libcore-overlay/sun/security/jca/Providers.java.members), which libcore keeps.
     */
    static void providersReady() {
        try {
            Class.forName("sun.security.jca.Providers").getMethod("meglerProcessStarted").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            android.util.Log.w("Megler", "the app's processes have one list of security providers between them: " + e);
        }
    }

    /*
     * The list of security providers of class scope `s` its own from now on, a fresh process's (providersReady), before any of
     * its code runs. The Google app's Application puts Google's SslGuard first in the list of every process it runs in, and
     * ends when a provider of that name is there: with one list for the whole app, its ":search" (Gemini's screens) ended so
     * whenever ":googleapp", its launcher's, was the app's own process, which had put SslGuard there first.
     */
    private static void ownProviders(Scope s) {
        int scope = s.loader instanceof ServiceClassLoader ? ((ServiceClassLoader) s.loader).scope() : 0;
        try {
            Class.forName("sun.security.jca.Providers").getMethod("meglerProcess", int.class).invoke(null, scope);
        } catch (ReflectiveOperationException | RuntimeException e) {
            android.util.Log.w("Megler", "process " + s.name + ": no list of security providers of its own (" + e + "); it has the app's");
        }
    }

    /* Each process's scope once made; null for one that could not be. */
    private static final HashMap<String, Scope> sScopes = new HashMap<>();
    /*
     * The scopes whose loaders nameOf knows, read without a lock: a scope is in it from before its Application is made, since
     * that Application asks its process's name in its onCreate (Play Store's chooses its graph of services by it, and built its
     * main process's in its background process while the scope was put in sScopes only after onCreate had returned).
     */
    private static volatile Scope[] sNamed = new Scope[0];

    /**
     * The name of the process whose scope class loader `l` is (or is under); null for the app's own process. The framework
     * asks it of the closest of the app's classes up the stack (VMStack.getClosestUserClassLoader): Play Store asks
     * ActivityThread.currentProcessName through reflection, whose caller is the boot class path's Method.invoke, and its
     * background process's Application was told the main process's name and built that process's graph of services
     * ("Cannot cast sum to rqc", package 552).
     */
    public static String nameOf(ClassLoader l) {
        Scope[] named = sNamed;
        if (l == null || named.length == 0) return null;
        for (ClassLoader at = l; at != null; at = at.getParent())
            for (Scope s : named)
                if (s.loader == at) return s.name;
        return null;
    }

    /**
     * Whose the threads of class scope `scope` are, for the log (Native.thrownInService says the scope): "process <name>'s" for
     * one of the app's other processes, and a service hosted here by its package. An uncaught exception of Facebook Lite's
     * ":fbns" was logged as that of "Google Play services' thread AppCreate".
     */
    public static String threadsOf(int scope) {
        ServiceClassLoader l = ServiceClassLoader.ofScope(scope);
        String process = nameOf(l);
        if (process != null) return "process " + process + "'s";
        if (l == null || MicroG.APK.equals(l.apk())) return "Google Play services'";
        if (Gsf.APK.equals(l.apk())) return "the Google Services Framework's";
        return "the hosted " + l.apk().substring(l.apk().lastIndexOf('/') + 1) + "'s";
    }

    private static void named(Scope s, boolean in) {
        synchronized (sScopes) {
            java.util.ArrayList<Scope> l = new java.util.ArrayList<>(java.util.Arrays.asList(sNamed));
            l.remove(s);
            if (in) l.add(s);
            sNamed = l.toArray(new Scope[0]);
        }
    }

    /** The scope of the process a component runs in, made the first time (on the main thread); null for the own scope's process
     *  (own: the package's, unless the app was started for an activity of another), and for one whose scope could not be made
     *  (the component then runs in the app's, as before). Ended, for a process that ended as its Application was made. */
    public static Scope of(Manifest.Component c) {
        String process = Manifest.processOf(c);
        if (process == null || process.equals(own())) return null;
        Scope s;
        synchronized (sScopes) {
            // (one that ended is made again, as Android starts a process that died again: end)
            if (sScopes.containsKey(process) && (sScopes.get(process) == null || !sScopes.get(process).dead)) {
                s = sScopes.get(process);
            } else {
                s = make(process);
                sScopes.put(process, s);
            }
        }
        // (The process whose code asks for it has ended meanwhile, this thread not waiting for anything just then: leave.)
        final Scope asks = sInside;
        if (asks != null && asks.dead && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) throw new Exited(asks.name);
        if (s != null && s.ended != null) throw new Ended(s, c.name);
        return s;
    }

    /* A process's pid: the class scope's number above PID_BASE, never the app's (4242) nor a thread's id. */
    private static final int PID_BASE = 30000;
    /* Isolated processes by service and instance name (instance), the latest of each. */
    private static final HashMap<String, Scope> sInstances = new HashMap<>();
    /* Whether any other process was made: until one is, every pid asked for is the app's. */
    private static volatile boolean sAnyOther;

    /**
     * The isolated process of service `c` bound as `instance` (Context.bindIsolatedService), made the first time and again once
     * that one has ended, as Android starts a process for each instance name of an isolated service and a new one when it
     * died; null when no scope could be made. Ended, when its Application threw as it was made. On the main thread.
     */
    public static Scope instance(Manifest.Component c, String instance) {
        String key = c.name + ":" + instance;
        Scope s;
        synchronized (sScopes) {
            s = sInstances.get(key);
            if (s == null || s.dead) {
                s = make(Manifest.processOf(c) + ":" + c.name + ":" + instance, true);
                if (s != null) sInstances.put(key, s);
            }
        }
        if (s != null && s.ended != null) throw new Ended(s, c.name);
        return s;
    }

    /**
     * The isolated process of the WebView package's renderer service `si` (android.webkit.WebViewFactory.meglerRendererService)
     * bound as `instance` (null: bound without one), made the first time and again once that one has ended. Android runs
     * such a service -- isolated and external, bound with BIND_EXTERNAL_SERVICE as Chromium binds its renderer in
     * multiprocess mode -- in an isolated process of the calling app's, named by the WebView's process for it, with the
     * WebView package's code and Application (WebViewApkApplication): here a scope over the WebView's APK, whose native
     * library is a copy of its own, as Chrome's renderers have theirs. Null when no scope could be made; Ended, when its
     * Application threw as it was made. On the main thread.
     */
    public static Scope webView(android.content.pm.ServiceInfo si, String instance) {
        String key = si.packageName + "/" + si.name + ":" + instance;
        Scope s;
        synchronized (sScopes) {
            s = sInstances.get(key);
            if (s == null || s.dead) {
                String process = si.processName + (instance != null ? ":" + si.name + ":" + instance : "");
                // (Its context's ApplicationInfo is the WebView's under the app's name, as Android runs an external service:
                // Chromium's browser compares the renderer's code path with the WebView's, and said "the child is likely to
                // be broken" for the app's.)
                android.content.pm.ApplicationInfo ai = new android.content.pm.ApplicationInfo(si.applicationInfo);
                ai.packageName = Native.packageName();
                ai.uid = ContextImpl.app().getApplicationInfo().uid;
                ai.processName = process;
                ai.dataDir = ContextImpl.app().getApplicationInfo().dataDir;
                s = make(process, true, si.applicationInfo.sourceDir, null, si.applicationInfo.className, ai);
                if (s != null) sInstances.put(key, s);
            }
        }
        if (s != null && s.ended != null) throw new Ended(s, si.name);
        return s;
    }

    /** The pid of the code that asks (android.os.Process.myPid): its process's, the app's own scope's 4242. */
    public static int currentPid() {
        if (!sAnyOther) return 4242;
        Scope s = scopeOf(dalvik.system.VMStack.getClosestUserClassLoader());
        return s != null && s.pid != 0 ? s.pid : 4242;
    }
    /** Whether the code that asks runs in an isolated process (android.os.Process.isIsolated). */
    public static boolean currentIsolated() {
        if (!sAnyOther) return false;
        Scope s = scopeOf(dalvik.system.VMStack.getClosestUserClassLoader());
        return s != null && s.isolated;
    }

    /**
     * A descriptor that code of one of the app's isolated processes takes out of a parcel, or detaches (ParcelFileDescriptor.detachFd), is that process's
     * own from now on, as the one a process was handed is on Android: its end closes it (Native.fdProcess). Nothing for the
     * app's own process's code. (Out of a parcel too since 0.1.0.1041: a renderer of Chromium's that ends before it has detached its end of the channel, as its
     * library found no room, was never heard to have ended, and the page it was for stayed black.)
     */
    public static void claimDescriptor(int fd) {
        if (!sAnyOther) return;
        Scope s = scopeOf(dalvik.system.VMStack.getClosestUserClassLoader());
        if (s != null && s.isolated && s.loader instanceof ServiceClassLoader) Native.fdProcess(fd, ((ServiceClassLoader) s.loader).scope());
    }

    /**
     * The core: code of the process of class scope `scope` called exit or _exit with `status`, or a fatal signal ended it -- a
     * fault in its code on a thread of its own, or its abort() -- whose number is -`status` (mg_bionic.h). Any thread.
     */
    static void exited(int scope, int status) {
        for (Scope s : sNamed)
            if (s.pid != 0 && s.loader instanceof ServiceClassLoader && ((ServiceClassLoader) s.loader).scope() == scope)
                end(s, status < 0 ? "signal " + -status + " ended it (a fatal fault in its code, or its abort)" : "its code called exit(" + status + ")");
    }

    /**
     * android.os.Process.killProcess(pid) of another of the app's processes: it ends. False when no process of the app's but its
     * own scope's has that pid. Asked by that process's own code, the call does not return, as the process it runs in is gone
     * on Android: Exited unwinds the thread, as System.exit does there (exiting).
     */
    public static boolean kill(int pid) {
        if (pid == 4242 || !sAnyOther) return false;
        for (Scope s : sNamed)
            if (s.pid == pid) {
                boolean own = scopeOf(dalvik.system.VMStack.getClosestUserClassLoader()) == s;
                end(s, "Process.killProcess");
                if (own) throw new Exited(s.name, 9);
                return true;
            }
        return false;
    }

    private static Scope make(String process) { return make(process, false); }

    private static Scope make(String process, boolean isolated) {
        return make(process, isolated, ContextImpl.app().getPackageCodePath(), ContextImpl.app().getApplicationInfo().nativeLibraryDir,
            Manifest.applicationClass, null);
    }

    /*
     * A process over `apk`: the app's own, whose native libraries are in the app's library folder (`libraries`), those of the
     * splits too (ServiceClassLoader's second argument); or another package's whose code Android runs in a process of the
     * app's (webView: the WebView's renderer), its libraries in its APK (`libraries` null), its Application `appClass`
     * (null: android.app.Application) and its context's ApplicationInfo `appInfo` (null: the app's).
     */
    private static Scope make(String process, boolean isolated, String apk, String libraries, String appClass,
                              android.content.pm.ApplicationInfo appInfo) {
        Scope s;
        try {
            // Its loader has the DEX files as the app's own has them open. The code compiled from them each loader maps anew,
            // 90 MB of addresses for Edge, for a renderer that runs a few hundred of its methods: a sandboxed process goes
            // without, and any other where addresses are few.
            ServiceClassLoader loader;
            Native.shareCode(isolated ? 1 : 2);
            try {
                loader = libraries != null ? new ServiceClassLoader(apk, libraries) : new ServiceClassLoader(apk);
            } finally {
                Native.shareCode(0);
            }
            // A pid of its own, isolated or not, as each process on Android has: Gecko keeps its child processes by pid
            // (GeckoProcessManager's content processes, its IPC's endpoints), and with the app's pid in every one of them
            // Fennec's parent took its own process for a child's (issue #93).
            int pid = PID_BASE + loader.scope();
            s = new Scope(process, loader, pid, isolated);
            s.appInfo = appInfo;
            // (Before any of its code runs: its native code's getpid and exit are the process's from the first.)
            Native.processScope(loader.scope(), pid, process);
            sAnyOther = true;
            android.util.Log.i("Megler", "process " + process + ": " + (isolated ? "isolated, " : "") + "pid " + pid + ", class scope "
                + loader.scope() + ", its native libraries copies of its own");
        } catch (Throwable t) {
            android.util.Log.w("Megler", "process " + process + ": no class scope of its own (" + t + "); its components run in the app's");
            return null;
        }
        String cls = appClass != null ? appClass : Application.class.getName();
        named(s, true);
        ownProviders(s);
        defaultHandler(s.pid - PID_BASE, new Crash(s));
        /*
         * While its Application is made and created, the thread's context class loader is the process's, as the main thread of
         * that process has its own loader on Android (handleBindApplication): java.util.ServiceLoader and its copies load the
         * providers they find by the context class loader. With the app's own scope's there, CCTV News' ":channel" process found
         * its KeyCenterServiceImpl of the app's scope "not a subtype" of its own scope's IKeyCenterService, and its Application
         * ended ("toc-signer must config none-empty appKey!", 0.1.0.880).
         */
        Thread thread = Thread.currentThread();
        ClassLoader context = thread.getContextClassLoader();
        thread.setContextClassLoader(s.loader);
        final boolean main = android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
        final Scope outer = main ? inside(s) : null;
        try {
            Application a = Application.class.getName().equals(cls) ? new Application()
                : (Application) s.loader.loadClass(cls).getDeclaredConstructor().newInstance();
            a.meglerAttach(s.context);
            s.app = a;
            android.app.ActivityThread.meglerProcessApplication(s.loaded(), a);
            // (Its providers after its Application's attach and before its onCreate, as handleBindApplication installs them.)
            if (!isolated && appInfo == null) installDeferred(s);
            android.util.Log.i("Megler", "process " + process + ": a class scope of its own, and its Application, " + cls);
            a.onCreate();
        } catch (Throwable t) {
            /*
             * On Android the process ends here: ActivityThread.handleBindApplication throws "Unable to create application"
             * (or "Unable to instantiate"), the process crashes before the activity, service or receiver it was started for
             * is made, and the app's other processes go on. So it ends here too: its components are not made from now on
             * (of: Ended), where they were made in it with its Application half made, or, when that was not made at all, in
             * the app's own scope with another process's: the Google app's ":search", whose Application could not put its
             * SslGuard first (0.1.0.739), had its Gemini screen made so, and the screen's failure ended the whole app.
             * Threads its Application started run on, there being one native process; the scope keeps its name for them.
             */
            s.ended = t;
            // (Taken out of a process that had ended by another thread, which has been said: leave.)
            if (!(t instanceof Exited && s.dead)) android.util.Log.e("AndroidRuntime", "FATAL EXCEPTION: main\nProcess: " + process + ", PID: " + android.os.Process.myPid(),
                new RuntimeException("Unable to " + (s.app == null ? "instantiate" : "create") + " application " + cls + ": " + t, t));
            android.util.Log.e("Megler", "process " + process + " ended as its Application was made, as it crashes on Android: its"
                + " activities and services are not made from now on, and the app's other processes go on");
        } finally {
            if (main) inside(outer);
            thread.setContextClassLoader(context);
        }
        // (It ended meanwhile, whatever its Application made of it: of.)
        if (main && s.dead && s.ended == null) s.ended = new Exited(s.name);
        return s;
    }

    /* A provider of another of the app's processes (deferProvider): its manifest's entry, what installProvider is given, and
       the provider once made, in its process's scope (or in the app's, where that process could have none). */
    private static final class Deferred {
        final Manifest.Component c;
        final android.content.pm.ProviderInfo info;
        final String process;
        volatile android.content.ContentProvider made;
        volatile boolean done;
        Deferred(Manifest.Component c, android.content.pm.ProviderInfo info, String process) { this.c = c; this.info = info; this.process = process; }
    }
    /* By authority. */
    private static final HashMap<String, Deferred> sDeferred = new HashMap<>();

    /**
     * Whether provider `c` is one of a process other than the package's own and the own scope's (android:process), which the
     * app's start leaves (megler.AppRunner.installProviders): it is made in that process's scope -- as the process starts for
     * a component of it (make), or as the provider is first asked for (providerElsewhere), which starts the process -- as
     * Android makes a process's providers in that process alone. Not for Google Play services' own package (apart).
     */
    public static boolean deferProvider(Manifest.Component c, android.content.pm.ProviderInfo info) {
        if (c == null || info == null || info.authority == null || !apart()) return false;
        String process = Manifest.processOf(c);
        if (process.equals(own()) || process.equals(Native.packageName())) return false;
        Deferred d = new Deferred(c, info, process);
        synchronized (sDeferred) { for (String a : info.authority.split(";")) sDeferred.put(a.trim(), d); }
        android.util.Log.i("Megler", "content provider " + c.name + " is of process " + process + ": made there, as that process"
            + " starts or as the provider is first asked for");
        return true;
    }

    /* The providers of process `s` (deferProvider), made by its class loader on its context, between its Application's attach
       and its onCreate; again in a process made again after it ended. */
    private static void installDeferred(Scope s) {
        java.util.LinkedHashSet<Deferred> mine = new java.util.LinkedHashSet<>();
        synchronized (sDeferred) { for (Deferred d : sDeferred.values()) if (d.process.equals(s.name)) mine.add(d); }
        for (Deferred d : mine) {
            try (InScope in = new InScope(s.loader)) {
                android.content.ContentProvider cp = (android.content.ContentProvider) s.loader.loadClass(d.c.name).getDeclaredConstructor().newInstance();
                cp.attachInfo(s.context, d.info);
                android.content.ContentResolver.register(d.info.authority, cp);
                d.made = cp;
                android.util.Log.i("Megler", "process " + s.name + ": content provider " + d.c.name + " made there");
            } catch (Throwable t) {
                android.util.Log.w("Megler", "process " + s.name + ": content provider " + d.c.name + " did not start", t);
                if (t instanceof Exited && s.dead) { d.done = true; throw (Exited) t; }
            }
            d.done = true;
        }
    }

    /**
     * The provider of `authority` when it is one of another of the app's processes (deferProvider), that process started for
     * it now if it was not yet (of, on the main thread, as every process's Application is made); null for any other authority,
     * and for a process that ended as its Application was made (its provider is never published, as on Android). Asked on
     * another thread, the main thread makes it, and the caller waits for it as Android's acquireProvider waits for the
     * process to publish it: up to 20 seconds, as there. A main thread that stands still for 5 of them, in a wait or for a
     * lock, may be waiting for this very one, and the process is made on this thread. (It was so whenever the main thread
     * had not come to it in 5 seconds, busy or not, and an Application made on another thread is one Android has none of:
     * Yandex Market's asks at once whether it is on the main one, and its ":passport" process ended, "This is not a main
     * thread!", where the app's own start took longer than that.) It is the next thing the main thread does, ahead of what
     * waits in its queue: on Android a process starts beside that queue, not behind it.
     */
    public static android.content.ContentProvider providerElsewhere(String authority) {
        Deferred d;
        synchronized (sDeferred) { d = authority == null || sDeferred.isEmpty() ? null : sDeferred.get(authority); }
        if (d == null) return null;
        if (d.done) return d.made;
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            final Deferred w = d;
            final java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
            new android.os.Handler(android.os.Looper.getMainLooper()).postAtFrontOfQueue(() -> { try { start(w); } finally { started.countDown(); } });
            final Thread main = android.os.Looper.getMainLooper().getThread();
            int still = 0, waited = 0;
            try {
                while (still < 5000 && waited < 20000) {
                    if (started.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) return d.made;
                    waited += 100;
                    still = main.getState() == Thread.State.RUNNABLE ? 0 : still + 100;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            android.util.Log.w("Megler", "content provider " + d.c.name + ": the main thread did not start process " + d.process
                + " for it in " + waited / 1000 + " s, " + (still > 0 ? "standing still for " + still / 1000 : "busy") + "; started on " + Thread.currentThread().getName());
        }
        start(d);
        return d.made;
    }

    /* Provider `d`'s process started (of), which makes it there (installDeferred); where that process has no scope of its own,
       or had one before the provider was left for it, the provider is made now, in it or in the app's own scope. */
    private static synchronized void start(Deferred d) {
        if (d.done) return;
        Scope s;
        try {
            s = of(d.c);
        } catch (Ended e) {
            android.util.Log.w("Megler", "content provider " + d.c.name + " is not made: " + e.getMessage());
            d.done = true;
            return;
        }
        if (d.done) return;
        if (s != null) {
            installDeferred(s);
            return;
        }
        d.made = AppRunner.installProvider(ContextImpl.app(), d.info, d.c);
        d.done = true;
    }

    /**
     * A provider's answer to call(), as the caller's code has it: where the provider and the code that called are of two of the
     * app's processes, the bundle's objects of the provider's scope made again by the caller's classes (adaptBundle), as the
     * answer comes through a Parcel between two processes on Android.
     */
    public static android.os.Bundle answerFor(android.os.Bundle answer, android.content.ContentProvider p) {
        if (answer == null || p == null || sNamed.length == 0) return answer;
        ClassLoader caller = dalvik.system.VMStack.getClosestUserClassLoader();
        if (caller != null && scopeOf(caller) != scopeOf(p.getClass().getClassLoader())) adaptBundle(answer, caller);
        return answer;
    }

    /**
     * And what call() is given, for the provider's code: the same the other way, in a bundle of its own where it holds something of the caller's scope. UC Browser's main process hands its ":resident"
     * one its records so, some forty as it starts, and each ended in a ClassCastException, "id0.h cannot be cast to id0.h" (a BlackBerry with a screen of 720 x 720, 2026-12-28).
     */
    public static android.os.Bundle argumentsFor(android.os.Bundle extras, android.content.ContentProvider p) {
        if (extras == null || p == null || sNamed.length == 0) return extras;
        final ClassLoader theirs = p.getClass().getClassLoader();
        return theirs == null || scopeOf(dalvik.system.VMStack.getClosestUserClassLoader()) == scopeOf(theirs) ? extras : adapt(extras, theirs);
    }

    /** A message sent through a Messenger to a Handler of another of the app's processes: what its bundle and its obj hold made again by that one's classes, as through a Parcel. */
    public static void messageFor(android.os.Message m, android.os.Handler target, android.os.Handler.Callback callback) {
        if (m == null || sNamed.length == 0) return;
        final ClassLoader platform = android.app.Activity.class.getClassLoader();
        ClassLoader theirs = target.getClass().getClassLoader();
        if ((theirs == null || theirs == platform) && callback != null) theirs = callback.getClass().getClassLoader();
        if (theirs == null || theirs == platform || scopeOf(dalvik.system.VMStack.getClosestUserClassLoader()) == scopeOf(theirs)) return;
        final android.os.Bundle data = m.peekData();
        if (data != null) m.setData(adapt(data, theirs));
        m.obj = adaptValue(m.obj, theirs);
    }

    /**
     * The intent for code of class loader `l`: itself when its extras hold nothing of another class scope's, else a copy whose
     * extras' objects of other scopes -- Parcelables, in arrays, lists and bundles too -- are made again by `l`'s classes of
     * their names, through a Parcel (android.os.Parcel.readParcelable adapts an object to a loader), as a Parcel between two
     * processes makes them. An object `l` has no class of is left as it is.
     */
    public static android.content.Intent forLoader(android.content.Intent i, ClassLoader l) {
        if (i == null || l == null) return i;
        android.os.Bundle extras = i.getExtras();
        if (extras == null) return i;
        android.os.Bundle adapted = adapt(extras, l);
        if (adapted == extras) return i;
        android.content.Intent copy = new android.content.Intent(i);
        copy.replaceExtras(adapted);
        return copy;
    }

    /**
     * Bundle.setClassLoader: the bundle's own values of another class scope -- Parcelables, in arrays, lists and bundles too --
     * made again by `l`'s classes of their names, in place, as Android unparcels a bundle with the loader it is given.
     */
    public static void adaptBundle(android.os.Bundle b, ClassLoader l) {
        if (b == null || l == null) return;
        for (String key : new java.util.ArrayList<>(b.keySet())) {
            Object v = b.get(key), a = adaptValue(v, l);
            if (a != v) putValue(b, key, a);
        }
    }

    /* The bundle with its foreign objects made again, or itself when it has none. */
    private static android.os.Bundle adapt(android.os.Bundle b, ClassLoader l) {
        android.os.Bundle out = null;
        for (String key : b.keySet()) {
            Object v = b.get(key), a = adaptValue(v, l);
            if (a == v) continue;
            if (out == null) out = new android.os.Bundle(b);
            putValue(out, key, a);
        }
        return out != null ? out : b;
    }

    private static Object adaptValue(Object v, ClassLoader l) {
        // (what came from Google Play services' process for a screen of theirs: megler.Flat.Unread)
        if (v instanceof Flat.Unread) { Object made = ((Flat.Unread) v).by(l); return made != null ? made : v; }
        if (v instanceof android.os.Bundle) return adapt((android.os.Bundle) v, l);
        if (v instanceof android.os.Parcelable) return foreign(v, l) ? adaptParcelable((android.os.Parcelable) v, l) : v;
        if (v instanceof android.os.Parcelable[]) {
            android.os.Parcelable[] a = (android.os.Parcelable[]) v;
            Class<?> component = a.getClass().getComponentType(), target = component;
            if (component != null && component != android.os.Parcelable.class && l != null) {
                ClassLoader own = component.getClassLoader();
                if (own != null && own != Object.class.getClassLoader() && own != android.app.Activity.class.getClassLoader()) {
                    boolean same = false;
                    for (ClassLoader at = l; at != null; at = at.getParent()) if (at == own) { same = true; break; }
                    if (!same) {
                        try {
                            Class<?> local = Class.forName(component.getName(), false, l);
                            target = android.os.Parcelable.class.isAssignableFrom(local) ? local : android.os.Parcelable.class;
                        } catch (Throwable t) { target = android.os.Parcelable.class; }
                    }
                }
            }
            android.os.Parcelable[] items = null;
            for (int k = 0; k < a.length; k++) {
                Object n = adaptValue(a[k], l);
                if (n != a[k]) {
                    // (Of Parcelable and not a clone, whose type is the sender's class: the receiver's objects cannot be stored in it.)
                    if (items == null) items = java.util.Arrays.copyOf(a, a.length, android.os.Parcelable[].class);
                    items[k] = (android.os.Parcelable) n;
                }
            }
            if (items == null && target == component) return v;
            if (items == null) items = a;
            Class<?> arrayType = target != null && android.os.Parcelable.class.isAssignableFrom(target) ? target : android.os.Parcelable.class;
            if (arrayType != android.os.Parcelable.class) {
                boolean fits = true;
                for (android.os.Parcelable x : items) if (x != null && !arrayType.isInstance(x)) { fits = false; break; }
                if (fits) {
                    android.os.Parcelable[] c = (android.os.Parcelable[]) java.lang.reflect.Array.newInstance(arrayType, items.length);
                    System.arraycopy(items, 0, c, 0, items.length);
                    return c;
                }
            }
            if (items == a && component == android.os.Parcelable.class) return v;
            return java.util.Arrays.copyOf(items, items.length, android.os.Parcelable[].class);
        }
        if (v instanceof java.util.ArrayList) {
            java.util.ArrayList<?> a = (java.util.ArrayList<?>) v;
            java.util.ArrayList<Object> c = null;
            for (int k = 0; k < a.size(); k++) {
                Object n = adaptValue(a.get(k), l);
                if (n != a.get(k)) { if (c == null) c = new java.util.ArrayList<>(a); c.set(k, n); }
            }
            return c != null ? c : v;
        }
        return v instanceof java.io.Serializable && holdsForeign(v, l) ? adaptSerializable(v, l) : v;
    }

    /* An object of another scope's class, or one of the platform's that has some: a map's keys and values, a collection's, an array's. */
    private static boolean holdsForeign(Object v, ClassLoader l) {
        if (v == null) return false;
        if (foreign(v, l)) return true;
        if (v instanceof java.util.Map) {
            for (java.util.Map.Entry<?, ?> e : ((java.util.Map<?, ?>) v).entrySet()) if (holdsForeign(e.getKey(), l) || holdsForeign(e.getValue(), l)) return true;
        } else if (v instanceof java.util.Collection) {
            for (Object o : (java.util.Collection<?>) v) if (holdsForeign(o, l)) return true;
        } else if (v instanceof Object[]) {
            for (Object o : (Object[]) v) if (holdsForeign(o, l)) return true;
        }
        return false;
    }

    /* A Serializable by its own form, read with `l`'s classes, as Parcel.readSerializable reads one that came from another process. */
    private static Object adaptSerializable(Object v, ClassLoader l) {
        try {
            final java.io.ByteArrayOutputStream form = new java.io.ByteArrayOutputStream();
            try (java.io.ObjectOutputStream out = new java.io.ObjectOutputStream(form)) { out.writeObject(v); }
            try (java.io.ObjectInputStream in = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(form.toByteArray())) {
                @Override protected Class<?> resolveClass(java.io.ObjectStreamClass of) throws java.io.IOException, ClassNotFoundException {
                    try { return Class.forName(of.getName(), false, l); } catch (ClassNotFoundException e) { return super.resolveClass(of); }
                }
            }) { return in.readObject(); }
        } catch (Throwable t) {
            return v;
        }
    }

    /* Whether an object's class is of another app scope than `l`'s (the platform's classes are every scope's, and what a loader
       above `l` has is `l`'s too: an isolated split's loader and the app's). */
    private static boolean foreign(Object v, ClassLoader l) {
        ClassLoader own = v.getClass().getClassLoader();
        if (own == null || own == Object.class.getClassLoader() || own == android.app.Activity.class.getClassLoader()) return false;
        for (ClassLoader at = l; at != null; at = at.getParent()) if (at == own) return false;
        return true;
    }

    private static Object adaptParcelable(android.os.Parcelable v, ClassLoader l) {
        android.os.Parcel p = android.os.Parcel.obtain();
        try {
            p.meglerWriteItself(v);   // (its descriptors go over, Parcel.meglerMoves)
            p.setDataPosition(0);
            Object o = p.readParcelable(l);
            return o != null ? o : v;
        } catch (Throwable t) {
            return v;
        } finally {
            p.recycle();
        }
    }

    @SuppressWarnings("unchecked")
    private static void putValue(android.os.Bundle b, String key, Object v) {
        if (v instanceof android.os.Bundle) b.putBundle(key, (android.os.Bundle) v);
        else if (v instanceof android.os.Parcelable) b.putParcelable(key, (android.os.Parcelable) v);
        else if (v instanceof android.os.Parcelable[]) b.putParcelableArray(key, (android.os.Parcelable[]) v);
        else if (v instanceof java.util.ArrayList) b.putParcelableArrayList(key, (java.util.ArrayList<android.os.Parcelable>) v);
        else b.putObject(key, v);   // (a Serializable that was unread)
    }

    /** The context of a process's scope: the app's (or an activity's base, Scope.activityBase), but for the class loader, the
     *  Application and the ActivityManager. */
    static final class ProcessContext extends ContextWrapper {
        private final Scope scope;
        private ActivityManager activities;
        /*
         * Android's ContextImpl fields that code reads by reflection, as megler.ContextImpl has them: Alipay's quinox reads
         * mPackageInfo of its Application's base context in every process, and ":tools" ended there ("No field mPackageInfo in
         * class Lmegler/Processes$ProcessContext;", report #350). The LoadedApk is this process's; Resources put into the
         * field are the context's from then on, as on Android.
         */
        android.app.LoadedApk mPackageInfo;
        final android.app.ActivityThread mMainThread = android.app.ActivityThread.currentActivityThread();
        private android.content.res.Resources mResources;
        private Context mOuterContext;
        ProcessContext(Scope scope, Context base) {
            super(base);
            this.scope = scope;
            mPackageInfo = scope.loaded();
            mResources = base.getResources();
            mOuterContext = this;
        }
        final void setOuterContext(Context c) { mOuterContext = c; }
        final Context getOuterContext() { return mOuterContext; }
        @Override public android.content.res.Resources getResources() { return mResources != null ? mResources : super.getResources(); }
        @Override public ClassLoader getClassLoader() { return scope.loader; }
        @Override public android.content.pm.ApplicationInfo getApplicationInfo() {
            return scope.appInfo != null ? scope.appInfo : super.getApplicationInfo();
        }
        @Override public String getPackageCodePath() { return scope.appInfo != null ? scope.appInfo.sourceDir : super.getPackageCodePath(); }
        @Override public String getPackageResourcePath() { return scope.appInfo != null ? scope.appInfo.sourceDir : super.getPackageResourcePath(); }
        @Override public Context getApplicationContext() { return scope.app != null ? scope.app : this; }
        @Override public Object getSystemService(String name) {
            if (!Context.ACTIVITY_SERVICE.equals(name)) return super.getSystemService(name);
            synchronized (this) {
                if (activities == null) activities = new ProcessActivityManager(scope.name);
                return activities;
            }
        }
        /*
         * A context made from this one -- of another configuration, storage, attribution, split, or the package's own again --
         * is this process's too, as each is on Android: the base's would be a context of the app's own scope, whose
         * Application and class loader are the own process's. The Google app's Gemini screen (robin.main.MainActivity, in
         * ":search") asks the Application of such a context for its object graph, and had the own ":googleapp"'s, of
         * another class scope: "Given component holder class VelvetMultiprocessRoot_Application does not implement
         * interface fhmq or interface fhmr", and the whole app ended with it (0.1.0.739). Another package's context is that
         * package's, as it was.
         */
        private Context ours(Context made) {
            if (made == null || made == this) return made;
            if (made == getBaseContext()) return this;
            return made instanceof ContextImpl ? new ProcessContext(scope, made) : made;
        }
        @Override public Context createConfigurationContext(android.content.res.Configuration c) { return ours(super.createConfigurationContext(c)); }
        @Override public Context createDeviceProtectedStorageContext() { return ours(super.createDeviceProtectedStorageContext()); }
        @Override public Context createCredentialProtectedStorageContext() { return ours(super.createCredentialProtectedStorageContext()); }
        @Override public Context createPackageContext(String pkg, int flags) throws android.content.pm.PackageManager.NameNotFoundException {
            return ours(super.createPackageContext(pkg, flags));
        }
        @Override public Context createAttributionContext(String tag) { return ours(super.createAttributionContext(tag)); }
        @Override public Context createContext(android.content.ContextParams params) { return ours(super.createContext(params)); }
        @Override public Context createContextForSplit(String split) throws android.content.pm.PackageManager.NameNotFoundException {
            return ours(super.createContextForSplit(split));
        }
    }

    /** The LoadedApk of the process a context of one of the app's other processes is of; null for any other context. */
    public static android.app.LoadedApk packageInfoOf(Context c) { return c instanceof ProcessContext ? ((ProcessContext) c).mPackageInfo : null; }

    /** An ActivityManager that has the process running with this pid named as the scope's. */
    private static final class ProcessActivityManager extends ActivityManager {
        private final String process;
        ProcessActivityManager(String process) { this.process = process; }
        @Override public java.util.List<RunningAppProcessInfo> getRunningAppProcesses() {
            java.util.ArrayList<RunningAppProcessInfo> l = new java.util.ArrayList<>();
            RunningAppProcessInfo i = new RunningAppProcessInfo(process, android.os.Process.myPid(), new String[] { Native.packageName() });
            i.importance = Importance.mine();
            i.uid = android.os.Process.myUid();
            l.add(i);
            return l;
        }
    }
}

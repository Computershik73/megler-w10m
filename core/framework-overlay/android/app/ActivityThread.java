// Overlay of core/framework/src/android/app/ActivityThread.java (tools/build-framework.sh). It differs in
// currentProcessName, which is the process of the code that asks, as Application.getProcessName (overlaid) says why.
// And in Android's hidden fields that hold the process's ActivityThread and Application, which apps read by reflection as
// well as the methods: sCurrentActivityThread, mInitialApplication and mAllApplications. The Application is put in them once
// megler.AppRunner has made and attached it -- after its attachBaseContext, before its content providers and its onCreate,
// as Android's LoadedApk.makeApplication and handleBindApplication put it -- and currentApplication and getApplication
// answer from mInitialApplication, as Android's do. Tuya Smart's library loader (ThingLibraryLoader.getContext) takes its
// Context from currentActivityThread()'s mInitialApplication, on a worker thread while the Application starts: the field
// was not there (NoSuchFieldException), it had no Context, and the thread ended with "context is null" (0.1.0.673). In
// attachBaseContext the field is null, as on Android: Mir Pay's protection (its unpacked code's JNI_OnLoad, from
// attachBaseContext) checks that it is before it puts its own Application there, and with Megler's already in it took its
// error path (120), leaving the linker's list it reads in onCreate unread (kH read through null). getSystemContext and
// getConfiguration answer from the process's base context meanwhile, as Android's system context is there all along.
// And in mInstrumentation, Android's hidden field of the process's Instrumentation, with getInstrumentation: the one that
// makes the app's Application and activities and calls their lifecycle (android.app.Instrumentation, overlaid, says how),
// which an app replaces with its own by reflection. TikTok Lite from Google Play (its "mini" app) does, while its
// Application is attached: the field was not there (NoSuchFieldException: mInstrumentation, 0.1.0.699), and its own was
// never in place.
// Everything else is the original's, unchanged.
// And getPackageManager, the package service's hidden interface, which an app of the platform's own (Android's Settings)
// calls, kept in sPackageManager as Android keeps it.
// And in mBoundApplication (AppBindData) and mPackages, which hold the package's LoadedApk (overlaid) from the moment the
// process is bound, before the Application is made, with peekPackageInfo and getPackageInfoNoCheck answering from them:
// Mir Pay's protection library reads mBoundApplication.info.mClassLoader through JNI in its JNI_OnLoad, from
// attachBaseContext, and without the field its JNI_OnLoad answered -1206 (0.1.0.766).
// Set early too (meglerBound), Android's hidden record of what the process was bound to (AppBindData, its LoadedApk in `info`),
// set before the app's component factory is made, as handleBindApplication sets it: Google Play's PairIP
// (com.pairip.InitContextProvider) makes the app's Context from it with ContextImpl.createAppContext, by reflection, in the
// factory's static initialiser, before the Application exists. The field was not there (NoSuchFieldException), and
// PairIP's startup program ran with no Context (DevCheck, Knowunity; issue 20).
package android.app;

/** The hidden ActivityThread apps reach by reflection for the process's Application (ActivityThread.currentApplication() and
 *  friends): one per process, answering from what AppRunner set up. */
public final class ActivityThread {
    /* Megler: the platform's own Instrumentation, which mInstrumentation holds until an app puts another there. */
    private static final Instrumentation sPlatformInstrumentation = new Instrumentation();
    /** Android's: the process's ActivityThread, which apps read as a field too (currentActivityThread gives it). */
    private static volatile ActivityThread sCurrentActivityThread = new ActivityThread();
    /** Android's: the process's Application, once it is made and attached (meglerApplicationAttached), as Android sets it. */
    Application mInitialApplication;
    /** Android's: the Applications made in the process. */
    final java.util.ArrayList<Application> mAllApplications = new java.util.ArrayList<>();
    /** Android's: the process's Instrumentation, which the app's Application and activities are made and called through.
     *  An app may put its own here; whoever makes or calls one takes what is here at that moment (meglerInstrumentation). */
    Instrumentation mInstrumentation = sPlatformInstrumentation;
    /** Android's: what the process was bound to run (handleBindApplication), the package's LoadedApk in its info; set by
     *  meglerBind before the app's Application is made. */
    AppBindData mBoundApplication;
    /** Android's: the LoadedApk of each package the process has code of, by package name (here the app's own). */
    final android.util.ArrayMap<String, java.lang.ref.WeakReference<LoadedApk>> mPackages = new android.util.ArrayMap<>();
    /** Android's: the same for packages only the resources of which it has (none here). */
    final android.util.ArrayMap<String, java.lang.ref.WeakReference<LoadedApk>> mResourcePackages = new android.util.ArrayMap<>();
    /** Android's: the handler the system's messages to the process come by, once it is bound. Apps take it to post to the main thread past the app's own handlers, or put a
     *  callback of theirs in its mCallback (APKPure's guard of its crashes); Megler's own events do not come this way. */
    H mH;
    /** Android's: whether the user was told that the app uses hidden methods; apps set it, so that nobody is (Wandoujia). Megler tells nobody. */
    boolean mHiddenApiWarningShown;
    /* Megler: the base context the app's Application is attached to (meglerBind), whose Application.mLoadedApk is the package's. */
    private android.content.Context mBoundContext;

    /**
     * Android's: a record of each activity the process has, by its token, from before it is attached until it has been destroyed. An app's code finds the activities there are, and
     * which one is on top, by these two hidden names (the first whose `paused` is false): AndroidUtilCode, a library of very many Chinese apps, and what is copied from page to page
     * for "the current activity". IT Home's first screen asked it for the list from its onCreate, which was empty without them, and ended on the last of nothing.
     */
    final android.util.ArrayMap<android.os.IBinder, ActivityClientRecord> mActivities = new android.util.ArrayMap<>();
    /** Android's record of an activity, of what it keeps in it what Megler has. */
    public static final class ActivityClientRecord {
        public android.os.IBinder token;
        public android.os.IBinder assistToken;
        public android.os.IBinder shareableActivityToken;
        public android.os.IBinder mTaskFragmentToken;
        public android.os.IBinder initialCallerInfoAccessToken;
        int ident;
        android.content.Intent intent;
        String referrer;
        android.os.Bundle state;
        Activity activity;
        android.view.Window window;
        Activity parent;
        String embeddedID;
        boolean paused, stopped, hideForNow;
        android.content.res.Configuration createdConfig, overrideConfig;
        boolean isTopResumedActivity;
        android.content.pm.ActivityInfo activityInfo;
        public LoadedApk packageInfo;
        boolean startsNotResumed;
        public final boolean isForward;
        int pendingConfigChanges;
        boolean mPreserveWindow;
        private int mLifecycleState;
        public ActivityClientRecord() { isForward = false; }
        public int getLifecycleState() { return mLifecycleState; }
        public void setState(int s) {
            mLifecycleState = s;
            paused = s != 3;
            stopped = s == 1 || s == 5;
        }
        public boolean isPersistable() { return false; }
        public boolean isVisibleFromServer() { return activity != null && !stopped; }
        public String getStateString() {
            return "ActivityClientRecord{paused=" + paused + ", stopped=" + stopped + ", hideForNow=" + hideForNow + ", startsNotResumed=" + startsNotResumed + ", isForward=" + isForward
                + ", pendingConfigChanges=" + pendingConfigChanges + ", preserveWindow=" + mPreserveWindow + "}";
        }
        public android.window.ActivityWindowInfo getActivityWindowInfo() { return null; }
        @Override public String toString() {
            return "ActivityRecord{" + Integer.toHexString(System.identityHashCode(this)) + " token=" + token + " " + (intent != null && intent.getComponent() != null ? intent.getComponent().toShortString() : "no component name") + "}";
        }
    }
    /** Megler: an activity is about to be attached, and one has been destroyed (the overlaid Activity). */
    static Object meglerLaunching(android.os.IBinder token, android.content.Intent intent) {
        final ActivityClientRecord r = new ActivityClientRecord();
        r.token = r.assistToken = r.shareableActivityToken = token;
        r.ident = System.identityHashCode(token);
        r.intent = intent;
        r.packageInfo = meglerPackageInfo();
        final ActivityThread t = sCurrentActivityThread;
        synchronized (t.mActivities) { t.mActivities.put(token, r); }
        return r;
    }
    static void meglerAttached(Object record, Activity a, String referrer, android.content.pm.ActivityInfo info) {
        final ActivityClientRecord r = (ActivityClientRecord) record;
        r.activity = a;
        r.intent = a.getIntent();
        r.referrer = referrer;
        r.activityInfo = info;
        r.createdConfig = new android.content.res.Configuration(megler.Screen.configuration());
    }
    /* A step of its life is over, by Android's numbers (ActivityLifecycleItem): 1 created, 2 started, 3 resumed, 4 paused, 5 stopped. */
    static void meglerRecordState(Object record, int s, Activity a) {
        final ActivityClientRecord r = (ActivityClientRecord) record;
        r.setState(s);
        if (s == 3) r.window = a.getWindow();
    }
    static void meglerDestroyed(Object record) {
        final ActivityThread t = sCurrentActivityThread;
        synchronized (t.mActivities) { t.mActivities.remove(((ActivityClientRecord) record).token); }
    }
    /** Android's: the record of a token, null for none. */
    public ActivityClientRecord getActivityClient(android.os.IBinder token) { synchronized (mActivities) { return mActivities.get(token); } }
    /** Android's: the activity of a token, null for none. */
    public final Activity getActivity(android.os.IBinder token) {
        synchronized (mActivities) {
            final ActivityClientRecord r = mActivities.get(token);
            return r != null ? r.activity : null;
        }
    }

    /** Android's, with the numbers of its messages as Android 14 has them. */
    static final class H extends android.os.Handler {
        public static final int BIND_APPLICATION = 110, EXIT_APPLICATION = 111, RECEIVER = 113, CREATE_SERVICE = 114, SERVICE_ARGS = 115, STOP_SERVICE = 116, CONFIGURATION_CHANGED = 118,
            CLEAN_UP_CONTEXT = 119, GC_WHEN_IDLE = 120, BIND_SERVICE = 121, UNBIND_SERVICE = 122, DUMP_SERVICE = 123, LOW_MEMORY = 124, PROFILER_CONTROL = 127, CREATE_BACKUP_AGENT = 128,
            DESTROY_BACKUP_AGENT = 129, SUICIDE = 130, REMOVE_PROVIDER = 131, DISPATCH_PACKAGE_BROADCAST = 133, SCHEDULE_CRASH = 134, DUMP_HEAP = 135, DUMP_ACTIVITY = 136, SLEEPING = 137,
            SET_CORE_SETTINGS = 138, UPDATE_PACKAGE_COMPATIBILITY_INFO = 139, DUMP_PROVIDER = 141, UNSTABLE_PROVIDER_DIED = 142, REQUEST_ASSIST_CONTEXT_EXTRAS = 143,
            TRANSLUCENT_CONVERSION_COMPLETE = 144, INSTALL_PROVIDER = 145, ON_NEW_ACTIVITY_OPTIONS = 146, ENTER_ANIMATION_COMPLETE = 149, START_BINDER_TRACKING = 150,
            STOP_BINDER_TRACKING_AND_DUMP = 151, LOCAL_VOICE_INTERACTION_STARTED = 154, ATTACH_AGENT = 155, APPLICATION_INFO_CHANGED = 156, RUN_ISOLATED_ENTRY_POINT = 158,
            EXECUTE_TRANSACTION = 159, RELAUNCH_ACTIVITY = 160, PURGE_RESOURCES = 161, ATTACH_STARTUP_AGENTS = 162, UPDATE_UI_TRANSLATION_STATE = 163,
            SET_CONTENT_CAPTURE_OPTIONS_CALLBACK = 164, DUMP_GFXINFO = 165, DUMP_RESOURCES = 166, TIMEOUT_SERVICE = 167, PING = 168;
        H() { super(android.os.Looper.getMainLooper()); }
        @Override public void handleMessage(android.os.Message msg) {
            if (msg.what == GC_WHEN_IDLE || msg.what == LOW_MEMORY || msg.what == PURGE_RESOURCES) return;
            android.util.Log.i("ActivityThread", "message " + msg.what + " of the system's, sent by the app itself: nothing here answers it");
        }
    }
    /** Android's: what handleBindApplication was given and made for the process. Megler fills what it has (meglerBind). */
    static final class AppBindData {
        AppBindData() {}
        LoadedApk info;
        String processName;
        android.content.pm.ApplicationInfo appInfo;
        java.util.List<android.content.pm.ProviderInfo> providers;
        android.content.ComponentName instrumentationName;
        android.os.Bundle instrumentationArgs;
        int debugMode;
        boolean enableBinderTracking;
        boolean trackAllocation;
        boolean restrictedBackupMode;
        boolean persistent;
        android.content.res.Configuration config;
        String buildSerial;
        ProfilerInfo initProfilerInfo;
        long[] disabledCompatChanges;
        long startRequestedElapsedTime;
        long startRequestedUptime;
        @Override public String toString() { return "AppBindData{appInfo=" + appInfo + "}"; }
    }

    /**
     * Megler: the process is bound to the app's package, as Android's handleBindApplication binds it before the Application is
     * made: mBoundApplication with the package's LoadedApk (its directories, the class loader before and after the component
     * factory, the base context's Resources), in mPackages too. megler.AppRunner calls it once its class loader and factory
     * are made.
     */
    public static void meglerBind(android.content.pm.ApplicationInfo ai, String processName, ClassLoader defaultLoader, ClassLoader loader, AppComponentFactory factory,
            android.content.Context base, java.util.List<android.content.pm.ProviderInfo> providers) {
        ActivityThread t = sCurrentActivityThread;
        android.content.res.Resources res = null;
        try { res = base.getResources(); } catch (RuntimeException e) { android.util.Log.w("Megler", "the package's Resources for its LoadedApk: " + e); }
        LoadedApk info = new LoadedApk(t, ai, defaultLoader, loader, factory, res);
        AppBindData data = new AppBindData();
        data.info = info;
        data.processName = processName;
        data.appInfo = ai;
        data.providers = providers;
        data.config = res != null ? res.getConfiguration() : null;
        data.buildSerial = android.os.Build.UNKNOWN;
        data.startRequestedElapsedTime = android.os.SystemClock.elapsedRealtime();
        data.startRequestedUptime = android.os.SystemClock.uptimeMillis();
        synchronized (t.mPackages) { t.mPackages.put(ai.packageName, new java.lang.ref.WeakReference<>(info)); }
        t.mBoundContext = base;
        t.mBoundApplication = data;
        if (t.mH == null) t.mH = new H();
    }
    /** Megler: the providers mBoundApplication holds now, which megler.AppRunner installs once the Application is made and
     *  attached, as handleBindApplication does: the app may have changed them meanwhile. */
    public static java.util.List<android.content.pm.ProviderInfo> meglerBoundProviders() {
        AppBindData data = sCurrentActivityThread.mBoundApplication;
        return data != null ? data.providers : null;
    }
    /** Android's, which apps call by reflection and JNI (Mir Pay's protection asks for it from its attachBaseContext): the
     *  providers given, made and attached in `context`'s package (megler.AppRunner). */
    private void installContentProviders(android.content.Context context, java.util.List<android.content.pm.ProviderInfo> providers) {
        if (providers != null) megler.AppRunner.installProviders(context, providers);
    }
    /**
     * Megler: the app's Application has been made and attached (megler.AppRunner): its LoadedApk keeps it and mAllApplications
     * has it, as LoadedApk.makeApplication has them once Instrumentation.newApplication has attached it, and it is the
     * process's (mInitialApplication), as handleBindApplication sets it then -- before the providers and onCreate, not before
     * its attachBaseContext.
     */
    public static void meglerApplicationAttached(Application app) {
        ActivityThread t = sCurrentActivityThread;
        AppBindData data = t.mBoundApplication;
        if (data != null && data.info != null) data.info.meglerApplicationMade(app);
        synchronized (t.mAllApplications) {
            if (!t.mAllApplications.contains(app)) t.mAllApplications.add(app);
        }
        t.mInitialApplication = app;
    }
    /** Megler: the package's LoadedApk the process is bound to (mBoundApplication.info), null before it is bound. */
    public static LoadedApk meglerPackageInfo() {
        AppBindData data = sCurrentActivityThread.mBoundApplication;
        return data != null ? data.info : null;
    }
    /** Megler: the Application that LoadedApk holds now, which code changes by reflection and JNI (packers do); null before one is attached. */
    public static Application meglerPackageApplication() {
        LoadedApk info = meglerPackageInfo();
        return info != null ? info.getApplication() : null;
    }
    /** Megler: the package's LoadedApk in another of the app's processes (megler.Processes), one of its own as on Android: that
     *  process's class loader; `ai` another package's whose code runs there, null for the app's. Null before the app is bound. */
    public static LoadedApk meglerOfProcess(ClassLoader loader, android.content.pm.ApplicationInfo ai) {
        LoadedApk own = meglerPackageInfo();
        if (own == null) return null;
        return new LoadedApk(sCurrentActivityThread, ai != null ? ai : own.getApplicationInfo(), loader, loader, null, own.getResources());
    }
    /** Megler: that process's Application, made and attached, which its LoadedApk keeps. */
    public static void meglerProcessApplication(LoadedApk of, Application app) { if (of != null) of.meglerApplicationMade(app); }
    /** Megler: the LoadedApk of the package `base` is the base context of (Application.attach's mLoadedApk), null for another. */
    static LoadedApk meglerPackageInfoOf(android.content.Context base) {
        ActivityThread t = sCurrentActivityThread;
        AppBindData data = t.mBoundApplication;
        return data != null && base != null && base == t.mBoundContext ? data.info : megler.Processes.packageInfoOf(base);
    }
    /** Android's: the LoadedApk of a package the process has code of (here the app's own, else null). */
    public final LoadedApk peekPackageInfo(String packageName, boolean includeCode) {
        java.lang.ref.WeakReference<LoadedApk> ref;
        synchronized (mPackages) { ref = (includeCode ? mPackages : mResourcePackages).get(packageName); }
        return ref != null ? ref.get() : null;
    }
    /** Android's: the LoadedApk for an ApplicationInfo; the process's own package is the one it has (no other is made here). */
    public final LoadedApk getPackageInfoNoCheck(android.content.pm.ApplicationInfo ai) { return ai != null ? peekPackageInfo(ai.packageName, true) : null; }
    /**
     * Megler: the process bound early, before the app's component factory is made, as handleBindApplication sets
     * mBoundApplication first thing: Google Play's PairIP (com.pairip.InitContextProvider) makes the app's Context from it
     * with ContextImpl.createAppContext, by reflection, in the factory's static initialiser, before the Application exists
     * (DevCheck, Knowunity; issue 20). Its LoadedApk has the class loader of the APK alone; meglerBind gives the whole one.
     */
    public static void meglerBound(android.content.pm.ApplicationInfo ai, String processName, ClassLoader loader) {
        ActivityThread t = sCurrentActivityThread;
        LoadedApk info = new LoadedApk(t, ai, loader, loader, null, null);
        AppBindData data = new AppBindData();
        data.info = info;
        data.processName = processName;
        data.appInfo = ai;
        synchronized (t.mPackages) { t.mPackages.put(ai.packageName, new java.lang.ref.WeakReference<>(info)); }
        t.mBoundApplication = data;
        if (t.mH == null) t.mH = new H();
    }

    public static ActivityThread currentActivityThread() { return sCurrentActivityThread; }
    public static Application currentApplication() { ActivityThread t = sCurrentActivityThread; return t != null ? t.mInitialApplication : null; }
    /** Android's hidden field of the package service's interface, the one everybody in the process is given (getPackageManager, AppGlobals', ApplicationPackageManager's mPM). */
    static volatile android.content.pm.IPackageManager sPackageManager;
    /** The package service's hidden interface, on the binder the service manager gives for it. */
    public static android.content.pm.IPackageManager getPackageManager() {
        android.content.pm.IPackageManager pm = sPackageManager;
        if (pm == null) sPackageManager = pm = android.content.pm.IPackageManager.Stub.asInterface(android.os.ServiceManager.getService("package"));
        return pm;
    }
    /* (Android's answers from mBoundApplication, which is there before the Application is: in its attachBaseContext too.) */
    public static String currentPackageName() {
        ActivityThread t = sCurrentActivityThread;
        AppBindData data = t != null ? t.mBoundApplication : null;
        if (data != null && data.appInfo != null) return data.appInfo.packageName;
        Application a = currentApplication();
        return a != null ? a.getPackageName() : null;
    }
    public static String currentOpPackageName() { return currentPackageName(); }
    /* As Application.getProcessName (overlaid): the process of the code that asks, a class scope's for code of one, the own
       scope's (megler.Processes.own) for the app's. */
    public static String currentProcessName() { return megler.Processes.current(); }
    public static boolean isSystem() { return false; }

    public Application getApplication() { return mInitialApplication; }
    public Instrumentation getInstrumentation() { return mInstrumentation; }
    /** Megler: the Instrumentation the app's components are made and called through now: what mInstrumentation holds, the
     *  app's own if it has put one there (the platform's, should it have left the field empty). */
    public static Instrumentation meglerInstrumentation() {
        ActivityThread t = sCurrentActivityThread;
        Instrumentation i = t != null ? t.mInstrumentation : null;
        return i != null ? i : sPlatformInstrumentation;
    }
    /** Megler: the platform's own, for what is another process's on Android and no business of the app's Instrumentation:
     *  the activities of Google Play services hosted here, and Megler's screens of Android's Settings. */
    public static Instrumentation meglerPlatformInstrumentation() { return sPlatformInstrumentation; }
    public String getProcessName() { return currentProcessName(); }
    /* (The Application once there is one, the process's base context before: an Android process has its system context all along.) */
    public android.content.Context getSystemContext() { Application a = mInitialApplication; return a != null ? a : mBoundContext; }
    public android.os.Looper getLooper() { return android.os.Looper.getMainLooper(); }
    public android.os.Handler getHandler() { return mH != null ? mH : new android.os.Handler(android.os.Looper.getMainLooper()); }
    public android.content.res.Configuration getConfiguration() { android.content.Context c = getSystemContext(); return c != null ? c.getResources().getConfiguration() : new android.content.res.Configuration(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final boolean DEBUG_BROADCAST = false;
    public static final boolean DEBUG_CONFIGURATION = false;
    public static final boolean DEBUG_MEMORY_TRIM = false;
    public static final boolean DEBUG_ORDER = false;
    public static final long INVALID_PROC_STATE_SEQ = -1L;
    public static final java.lang.String PROC_START_SEQ_IDENT = "seq=";
    public static final int SERVICE_DONE_EXECUTING_ANON = 0;
    public static final int SERVICE_DONE_EXECUTING_REBIND = 3;
    public static final int SERVICE_DONE_EXECUTING_START = 1;
    public static final int SERVICE_DONE_EXECUTING_STOP = 2;
    public static final int SERVICE_DONE_EXECUTING_UNBIND = 4;
    public static final java.lang.String TAG = "ActivityThread";
    public static android.app.ActivityThread createSystemActivityThreadForTesting() { return null; }
    public static android.content.AttributionSource currentAttributionSource() { return null; }
    public static android.content.Context currentSystemContext() { return null; }
    public static void dumpBitmapsProto(android.util.proto.ProtoOutputStream p0, int p1, java.lang.String p2, java.lang.String p3) {}
    public static void dumpMemInfoTable(android.util.proto.ProtoOutputStream p0, android.os.Debug.MemoryInfo p1, boolean p2, boolean p3, long p4, long p5, long p6, long p7, long p8, long p9) {}
    public static void dumpMemInfoTable(java.io.PrintWriter p0, android.os.Debug.MemoryInfo p1, boolean p2, boolean p3, boolean p4, boolean p5, int p6, java.lang.String p7, long p8, long p9, long p10, long p11, long p12, long p13) {}
    public static android.content.Intent getIntentBeingBroadcast() { return null; }
    public static void initializeMainlineModules() {}
    public static boolean isProtectedBroadcast(android.content.Intent p0) { return false; }
    public static boolean isProtectedComponent(android.content.pm.ActivityInfo p0) { return false; }
    public static boolean isProtectedComponent(android.content.pm.ServiceInfo p0) { return false; }
    public static void main(java.lang.String[] p0) {}
    public static android.app.ActivityThread systemMain() { return null; }
    public static void throwIfNotInstrumenting() {}
    public static void updateHttpProxy(android.content.Context p0) {}
    public void addConfigurationChangedListener(java.util.concurrent.Executor p0, java.util.function.Consumer p1) {}
    public void applyConfigurationToResources(android.content.res.Configuration p0) {}
    public java.util.ArrayList collectComponentCallbacks(boolean p0) { return new java.util.ArrayList(); }
    public void countLaunchingActivities(int p0) {}
    public android.content.Context createDisplayContextIfNeeded(android.content.Context p0, android.app.ActivityThread.ReceiverData p1) { return null; }
    public android.content.Context createSystemUiContextForTesting(int p0) { return null; }
    public java.util.Map getActivitiesToBeDestroyed() { return new java.util.HashMap(); }
    public java.util.concurrent.Executor getExecutor() { return null; }
    public android.app.Activity getLastCreatedActivity() { return null; }
    public java.lang.String getProfileFilePath() { return null; }
    public android.content.Context getSystemUiContext() { return null; }
    public android.content.Context getSystemUiContext(int p0) { return null; }
    public android.content.Context getSystemUiContextNoCreate() { return null; }
    public void handleActivityConfigurationChanged(android.app.ActivityThread.ActivityClientRecord p0, android.content.res.Configuration p1, int p2, android.window.ActivityWindowInfo p3) {}
    public void handleApplicationInfoChanged(android.content.pm.ApplicationInfo p0) {}
    public void handleAttachSplashScreenView(android.app.ActivityThread.ActivityClientRecord p0, android.window.SplashScreenView.SplashScreenViewParcelable p1, android.view.SurfaceControl p2) {}
    public void handleConfigurationChanged(android.content.res.Configuration p0, int p1) {}
    public void handleDestroyActivity(android.app.ActivityThread.ActivityClientRecord p0, boolean p1, boolean p2, java.lang.String p3) {}
    public void handleInstallProvider(android.content.pm.ProviderInfo p0) {}
    public void handleNewIntent(android.app.ActivityThread.ActivityClientRecord p0, java.util.List p1) {}
    public void handlePictureInPictureRequested(android.app.ActivityThread.ActivityClientRecord p0) {}
    public void handlePictureInPictureStateChanged(android.app.ActivityThread.ActivityClientRecord p0, android.app.PictureInPictureUiState p1) {}
    public void handleRelaunchActivityLocally(android.os.IBinder p0) {}
    public void handleResumeActivity(android.app.ActivityThread.ActivityClientRecord p0, boolean p1, boolean p2, boolean p3, java.lang.String p4) {}
    public void handleSendResult(android.app.ActivityThread.ActivityClientRecord p0, java.util.List p1, java.lang.String p2) {}
    public void handleSystemApplicationInfoChanged(android.content.pm.ApplicationInfo p0) {}
    public void handleTopResumedActivityChanged(android.app.ActivityThread.ActivityClientRecord p0, boolean p1, java.lang.String p2) {}
    public void handleTranslucentConversionComplete(android.os.IBinder p0, boolean p1) {}
    public void handleWindowContextWindowRemoval(android.os.IBinder p0) {}
    public void installSystemApplicationInfo(android.content.pm.ApplicationInfo p0, java.lang.ClassLoader p1) {}
    public void installSystemProviders(java.util.List p0) {}
    public boolean isHandleSplashScreenExit(android.os.IBinder p0) { return false; }
    public boolean isInDensityCompatMode() { return false; }
    public boolean isProfiling() { return false; }
    public void onNewSceneTransitionInfo(android.os.IBinder p0, android.app.ActivityOptions.SceneTransitionInfo p1) {}
    public void performRestartActivity(android.app.ActivityThread.ActivityClientRecord p0, boolean p1) {}
    public boolean performResumeActivity(android.app.ActivityThread.ActivityClientRecord p0, boolean p1, java.lang.String p2) { return false; }
    public void registerSplashScreenManager(android.window.SplashScreen.SplashScreenManagerGlobal p0) {}
    public void removeConfigurationChangedListener(java.util.function.Consumer p0) {}
    public void reportRefresh(android.app.ActivityThread.ActivityClientRecord p0) {}
    public void reportRelaunch(android.app.ActivityThread.ActivityClientRecord p0) {}
    public android.content.pm.ActivityInfo resolveActivityInfo(android.content.Intent p0) { return null; }
    public void sendActivityResult(android.os.IBinder p0, java.lang.String p1, int p2, int p3, android.content.Intent p4) {}
    public void stopProfiling() {}
    public void updatePendingActivityConfiguration(android.os.IBinder p0, android.content.res.Configuration p1) {}
    public void updatePendingConfiguration(android.content.res.Configuration p0) {}
    public void updateProcessState(int p0, boolean p1) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class ReceiverData extends android.content.BroadcastReceiver.PendingResult {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public ReceiverData(android.content.Intent p0, int p1, java.lang.String p2, android.os.Bundle p3, boolean p4, boolean p5, boolean p6, android.os.IBinder p7, int p8, int p9, java.lang.String p10) { super(); }
        ReceiverData() { this((android.content.Intent) null, (int) 0, (java.lang.String) null, (android.os.Bundle) null, (boolean) false, (boolean) false, (boolean) false, (android.os.IBinder) null, (int) 0, (int) 0, (java.lang.String) null); }
    }
    // ---- end of generated nested classes
}

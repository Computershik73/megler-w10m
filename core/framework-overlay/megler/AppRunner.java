// Overlay of core/framework/src/megler/AppRunner.java (tools/build-framework.sh). It differs in one thing:
// startActivity with FLAG_ACTIVITY_CLEAR_TOP for an activity already in the stack does what Android does. The activities
// above it go; then, when its launch mode is standard and the intent has no FLAG_ACTIVITY_SINGLE_TOP, it is finished too
// and started again with the new intent, and otherwise the intent comes to it through onNewIntent. The original kept the
// old one, gave it the intent by setIntent alone, and called its onActivityResult(-1, RESULT_CANCELED, null), which
// Android never does. Instagram's signed-out screen, started again so, took that for its flow cancelled and finished,
// and with no activity left the app ended (status 0). The activity is found by its class, as Android compares
// realActivity: one started through an <activity-alias> is found by an intent that names the activity itself, where the
// original compared the names they were started as. An activity of launch mode singleTask or singleInstance already in
// the stack is brought back so too, with or without the flag, as Android brings back the one in its task (the original
// made another).
//
// And in one more: a media key from the phone (its media controls: the lock screen's and the volume flyout's play and
// pause) goes to the app's active media session first, as Android hands it to the session rather than to the window
// (android.media.session.MediaSession.meglerMediaKey); an app with none gets it as any other key.
//
// And an intent to install an APK (ACTION_INSTALL_PACKAGE, or ACTION_VIEW of an APK, naming no activity) goes to Megler's
// installer first (megler.Installs), as Android hands it to its package installer, rather than to an activity of the app's
// that takes the content or file scheme. And an intent for an activity of another app the phone has goes to the shell,
// which starts that app (megler.PhoneApps). Started for a result, its result comes back to the caller as the caller is in
// front again (megler.AppResults): Play Store hears so that microG's sign-in, in microG's app, added the account. And an
// implicit intent with data -- a link, an address, a file of a type -- is resolved as Android resolves it, among the app's
// activities and the other apps' (megler.Resolver): a web link to the apps approved for its domain, else to the default
// browser; "Open with" where several take it.
//
// And the app's components are made by the factory its manifest names (android:appComponentFactory), as Android 9's
// ActivityThread makes them: the factory is made with the app's class loader and asked for the class loader first
// (instantiateClassLoader), then for the Application, the content providers, the activities, and the services and receivers
// (megler.Services, megler.Broadcasts). They had been made from their classes directly. Facebook's factory puts its own
// class loaders in place when asked for the class loader, and holds back each component until the code it loads after the
// start is there (most of its classes are in a second DEX file it unpacks itself); made directly, its first activity was
// not found yet and the app ended at once (ClassNotFoundException: com.facebook.katana.activity.FbMainTabActivity).
//
// And the screens of Android's Settings an app opens -- the accounts, the app's info -- are Megler's own (megler.SystemScreens),
// shown on top of the app as Android shows the Settings app's: they had opened nothing.
//
// And Android's location settings (android.settings.LOCATION_SOURCE_SETTINGS: an app's "turn the location on", after it was
// told the location is off) open Windows' page of them (ms-settings:privacy-location), where the phone's location is switched
// on; a caller that asked for a result hears RESULT_CANCELED once it is in front again, as from Android's Settings' Back. They
// had opened nothing. Android's screens of the phone's lock (SET_NEW_PASSWORD, the security settings, enrolling a fingerprint)
// open Windows' sign-in options (ms-settings:signinoptions) so, and Android's "free up space"
// (StorageManager.ACTION_MANAGE_STORAGE) Megler's page Free Up Space (megler:storage).
//
// And the app's network security configuration is put in place before its Application is made, where Android 9's
// handleBindApplication does it (android.security.net.config.NetworkSecurityConfigProvider says why): the authorities its
// XML names, Ozon's Russian Trusted Root CA among them, are trusted by TLS.
//
// And the screen's changes (megler.Screen: the shell resized or turned the app's surface, EV_SURFACE): each activity on the
// screen meets the new configuration at once, the others as they come back (ensureConfiguration), as Android's
// ActivityRecord.ensureActivityConfiguration has it -- one that does not take all that changed is made again in its place,
// at its place in the stack, with its saved state and its retained object, and brought back to where it was in its
// lifecycle (relaunch, as ActivityThread.handleRelaunchActivity; Activity.recreate goes the same way, where it made the new
// one on top of the stack, resumed, whatever the old one had been, and dropped what it retained). And how the activity in
// front wants the screen held -- its android:screenOrientation or setRequestedOrientation, "behind" and an activity that
// does not fill the screen leaving it to the one below -- is told to the shell as it changes (updateOrientation).
//
// And Android's screens about the Bluetooth radio an app starts (BluetoothAdapter.ACTION_REQUEST_ENABLE, the Bluetooth
// settings) are the phone's Bluetooth settings, the request's result RESULT_OK once the radio is on (megler.Bluetooth).
//
// And the Application, once made and attached, is put in ActivityThread's fields (mInitialApplication, mAllApplications:
// ActivityThread.meglerApplicationAttached) before its providers and its onCreate, as Android's handleBindApplication puts
// it there: code that reads them by reflection on another thread while the Application starts finds it, and code in its
// attachBaseContext finds them empty, as on Android (android/app/ActivityThread.java says who).
//
// And an intent for the phone's home screen (ACTION_MAIN with CATEGORY_HOME) sends the app to the back, as the launcher
// coming in front does on Android (isHome): Facebook's Back goes home so on Facebook Lite's sign-in screen and Messenger's
// first-run screen, and found no home.
//
// And Activity.finishAffinity finishes the activities of the caller's task affinity at once, none of them resumed on the
// way, and stops at one of another affinity (finishAffinity): it finished them one by one, each the top in its turn, and
// the one under each was resumed before it went too.
//
// And an activity whose onCreate throws is taken off the stack at once and never stopped or destroyed, the one below
// resumed (launch): one of Google Play services', which the app outlives, was destroyed later with no onCreate behind it.
//
// And each activity knows the package that started it (Activity.getReferrer): the app's own, or the system's for the one the
// shell starts for the user's tap on the app's tile (SHELL_REFERRER); one made again in its place keeps it (relaunch).
// And the intents for Android's documents UI, gallery, photo picker and camera app (ACTION_GET_CONTENT, ACTION_OPEN_DOCUMENT,
// ACTION_PICK of pictures, MediaStore.ACTION_PICK_IMAGES, ACTION_IMAGE_CAPTURE, ACTION_VIDEO_CAPTURE, the camera app's own) go
// to Windows' picker and camera (megler.Pickers), before the activities of the app's own and of others: they threw
// ActivityNotFoundException. Their answer comes as an event of the shell's (deliver, phase 12) and goes to the activity that
// asked once the app is in front again (hostPause), to the one made again in its place where it was (relaunch); and the
// provider of what was picked is the app's from its start (run).
//
// And the app runs as the Android process its manifest names for the activity it is started for (run, megler.Processes.own):
// the Google app's launcher activity is in ":googleapp", whose Application builds that process's object graph; told the
// package's own process, it built that one and GoogleAppActivity ended its start with "Cannot cast tdd to bkxw". An activity
// of another of the app's processes is made in that process's class scope, with its Application (make), as its services are.
//
// And Android's sound picker (RingtoneManager.ACTION_RINGTONE_PICKER) is Megler's (megler.RingtonePicker), over the app,
// its answer the caller's result: it threw ActivityNotFoundException, and WhatsApp ended at its "Notification tone".
//
// And an app that loads its splits in isolation (android:isolatedSplits, megler.Splits) has the base alone in its class loader,
// as Android's LoadedApk makes it; an activity or a content provider its feature split declares is made by the split's class
// loader and given the split's context, as ActivityThread makes them. Chrome 158's browser is in its split "chrome".
//
// And the activities a text-to-speech engine has, which apps start to check for voices (ACTION_CHECK_TTS_DATA and the
// like), are answered by Megler's engine (megler.Speech.request), where they ended in ActivityNotFoundException.
//
// Everything else is the original's, unchanged.
package megler;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.content.*;
import android.content.pm.ProviderInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.util.ArrayList;

/**
 * Runs the app as ActivityThread would: the Application (with its content providers first), then the launcher activity, then the
 * main looper; activities started later go on a stack and come back off it as they finish. Input from Megler is delivered here.
 */
public final class AppRunner {
    private static final ArrayList<Activity> sStack = new ArrayList<>();
    private static final java.util.WeakHashMap<Activity, java.lang.ref.WeakReference<Activity>> sReplacedActivities = new java.util.WeakHashMap<>();
    private static void rememberReplaced(Activity old, Activity now) {
        if (old != null && now != null && old != now) synchronized (sReplacedActivities) { sReplacedActivities.put(old, new java.lang.ref.WeakReference<>(now)); }
    }
    /** The activity now in a's place, after a relaunch, or a itself. */
    public static Activity currentActivity(Activity a) {
        if (a == null) return null;
        synchronized (sReplacedActivities) {
            for (int i = 0; i < 100; i++) {
                java.lang.ref.WeakReference<Activity> r = sReplacedActivities.get(a);
                Activity n = r == null ? null : r.get();
                if (n == null || n == a) break;
                a = n;
            }
        }
        return a;
    }
    /*
     * The screens of Android's permission controller (its package's, by action alone): the permissions and the apps that
     * hold them, an app's permissions, those of an app that wants to review them. Android's own Settings (AOSP 9) opens
     * them from Apps & notifications' "App permissions", an app's App info and Location's "App-level permissions", and ended
     * on the ActivityNotFoundException: Megler has none of them (the app's permissions are the shell's, in its App
     * Permissions), and they are the system's as the screens of android.settings.* are. Where the shell opens its own pages of
     * them (Native.shellPage), the lists of permissions and of apps are those.
     */
    private static final java.util.Set<String> PERMISSION_SCREENS = new java.util.HashSet<>(java.util.Arrays.asList(
        "android.intent.action.MANAGE_PERMISSIONS", "android.intent.action.MANAGE_APP_PERMISSIONS", "android.intent.action.MANAGE_PERMISSION_APPS",
        "android.intent.action.REVIEW_PERMISSIONS", "android.intent.action.REVIEW_PERMISSION_USAGE", "android.intent.action.MANAGE_PERMISSION_USAGE",
        "android.intent.action.MANAGE_APP_PERMISSION", "android.intent.action.REVIEW_PERMISSION_HISTORY", "android.intent.action.REVIEW_PERMISSION_DECISIONS",
        "android.intent.action.AUTO_REVOKE_PERMISSIONS", Intent.ACTION_MANAGE_UNUSED_APPS));
    /*
     * Android's screens where the phone's lock is set (DevicePolicyManager.ACTION_SET_NEW_PASSWORD, Settings' security page)
     * and its fingerprints or face enrolled: Windows' sign-in options, where the phone's PIN and Windows Hello are set up --
     * the lock KeyguardManager tells of (megler.Biometrics). Sberbank Online's "set up a screen lock" before SberPay asks for
     * SET_NEW_PASSWORD, which ended on ActivityNotFoundException; its security settings opened nothing.
     */
    private static final java.util.Set<String> LOCK_SCREENS = new java.util.HashSet<>(java.util.Arrays.asList(
        "android.app.action.SET_NEW_PASSWORD", "android.settings.SECURITY_SETTINGS", "android.settings.BIOMETRIC_ENROLL",
        "android.settings.FINGERPRINT_ENROLL", "android.settings.FACE_ENROLL"));
    /*
     * What PackageManager answers for one of LOCK_SCREENS, as on a phone, where Android's Settings has every one of them: its
     * activity, a system app's (and starting it opens Windows' sign-in options, as the action does). Google Play services'
     * Password Manager checks resolveActivity(SET_NEW_PASSWORD) as it opens and, with no answer, sent the user to
     * passwords.google.com in the browser and finished ("Need to start password manager in browser", 0.1.0.957: its entry in
     * the Credential Manager's chooser closed at once).
     */
    /** And the phone's equalizer (EqualizerPanel). */
    public static android.content.pm.ResolveInfo equalizerResolveInfo(Intent i) { return EqualizerPanel.resolveInfo(i); }
    public static android.content.pm.ResolveInfo lockScreenResolveInfo(Intent i) {
        if (!isLockScreen(i)) return null;
        String action = i.getAction();
        String cls = "android.app.action.SET_NEW_PASSWORD".equals(action) ? "com.android.settings.password.SetNewPasswordActivity"
            : "android.settings.SECURITY_SETTINGS".equals(action) ? "com.android.settings.Settings$SecurityDashboardActivity"
            : "android.settings.BIOMETRIC_ENROLL".equals(action) ? "com.android.settings.biometrics.BiometricEnrollActivity"
            : "android.settings.FINGERPRINT_ENROLL".equals(action) ? "com.android.settings.biometrics.fingerprint.FingerprintEnrollIntroduction"
            : "com.android.settings.biometrics.face.FaceEnrollIntroduction";
        android.content.pm.ApplicationInfo app = new android.content.pm.ApplicationInfo();
        app.packageName = SETTINGS;
        app.processName = SETTINGS;
        app.flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM | android.content.pm.ApplicationInfo.FLAG_INSTALLED
            | android.content.pm.ApplicationInfo.FLAG_HAS_CODE;
        app.enabled = true;
        app.nonLocalizedLabel = "Settings";
        android.content.pm.ActivityInfo a = new android.content.pm.ActivityInfo();
        a.packageName = SETTINGS;
        a.name = cls;
        a.processName = SETTINGS;
        a.exported = true;
        a.enabled = true;
        a.nonLocalizedLabel = "Settings";
        a.applicationInfo = app;
        android.content.pm.ResolveInfo r = new android.content.pm.ResolveInfo();
        r.activityInfo = a;
        r.nonLocalizedLabel = "Settings";
        r.system = true;
        r.isDefault = true;
        r.match = 0x00108000;   /* IntentFilter.MATCH_CATEGORY_EMPTY | MATCH_ADJUSTMENT_NORMAL */
        return r;
    }
    private static final String SETTINGS = "com.android.settings";
    /* The packages PackageManager names the activities of the phone's own by (systemResolveInfo, megler.WindowsApps). */
    private static final java.util.Set<String> SYSTEM = new java.util.HashSet<>(java.util.Arrays.asList("android", SETTINGS, "com.android.browser", "com.android.email", "com.android.dialer",
        "com.android.messaging", "com.android.maps", "com.android.calendar", "com.android.contacts", "com.android.deskclock", "com.android.music", "com.android.soundpicker",
        "com.android.packageinstaller", "com.android.systemui", "com.android.documentsui"));
    /* What startActivity answers with a screen of its own, besides Settings' (SystemScreens) and Windows' (WindowsApps). */
    private static final java.util.Set<String> ANSWERED = new java.util.HashSet<>(java.util.Arrays.asList("android.bluetooth.adapter.action.REQUEST_ENABLE", "android.bluetooth.adapter.action.REQUEST_DISABLE",
        "android.bluetooth.adapter.action.REQUEST_DISCOVERABLE", "android.settings.BLUETOOTH_SETTINGS", "android.nfc.cardemulation.action.ACTION_CHANGE_DEFAULT", "android.settings.NFC_SETTINGS",
        "android.settings.NFC_PAYMENT_SETTINGS", "android.settings.panel.action.NFC", "com.android.intent.action.SHOW_BRIGHTNESS_DIALOG"));
    /**
     * What PackageManager answers for an intent that no activity of this app's or another's takes and startActivity does something with all the same: the
     * system app's activity a phone has there. Until 0.1.0.1034 it answered that nobody takes it, and an app that asks before it starts one, as Android's
     * documentation has it, said there is no app for it or left the button out: the choice of a sound, the settings of the phone's networks, a call.
     */
    public static android.content.pm.ResolveInfo systemResolveInfo(Intent i) {
        final String pkg = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage(), action = i.getAction();
        if (isHome(i)) return homeResolveInfo(i);
        if (pkg != null && !SYSTEM.contains(pkg)) return null;
        if (DocumentPicker.shown(i) != null) return WindowsApps.activity("com.android.documentsui", "com.android.documentsui.files.FilesActivity", Words.of("Files"));
        if (action != null && (SystemScreens.screenFor(i) != null || ANSWERED.contains(action))) return WindowsApps.activity(SETTINGS, "com.android.settings.Settings", Words.of("Settings"));
        if (android.media.RingtoneManager.ACTION_RINGTONE_PICKER.equals(action)) return WindowsApps.activity("com.android.soundpicker", "com.android.soundpicker.RingtonePickerActivity", Words.of("Notification sounds"));
        if (Installs.isInstall(i) || Installs.isUninstall(i)) return WindowsApps.activity("com.android.packageinstaller", "com.android.packageinstaller.InstallStart", "Megler");
        return WindowsApps.takes(i) ? WindowsApps.resolveInfo(i) : null;
    }
    /** One of LOCK_SCREENS, for no component or Android's Settings' (what PackageManager answered for it). */
    static boolean isLockScreen(Intent i) {
        if (i == null || !LOCK_SCREENS.contains(i.getAction())) return false;
        String pkg = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
        return pkg == null || SETTINGS.equals(pkg);
    }
    private static Application sApp;
    private static Handler sHandler;
    private static final int[] ids = new int[16];
    private static final float[] xs = new float[16], ys = new float[16];
    private static int down;
    private static long downTime;
    private static volatile boolean sPausedByHost;
    private static volatile int sHides;

    private static ClassLoader sLoader;
    /** The app's class loader, as Android gives every app: a PathClassLoader over its APK and splits. Its classes say they come from
     *  it (Class.getClassLoader), and resources in the APKs are found through it. */
    public static ClassLoader classLoader() { return sLoader != null ? sLoader : AppRunner.class.getClassLoader(); }
    private static ClassLoader makeClassLoader() throws Exception {
        String libraries = Native.appLibraryPaths();
        StringBuilder path = new StringBuilder(libraries != null ? libraries + java.io.File.pathSeparatorChar : "").append(Native.apkPath());
        String[] splits = Native.splitPaths();
        // (none of the splits for an app that loads them in isolation: each feature split has a loader of its own, Splits)
        if (splits != null && splits.length > 0 && !Manifest.isolatedAtOnce()) for (String sp : splits) path.append(java.io.File.pathSeparatorChar).append(sp);
        // (ApplicationInfo.nativeLibraryDir, which is made of the manifest)
        return (ClassLoader) Class.forName("dalvik.system.PathClassLoader").getConstructor(String.class, String.class, ClassLoader.class)
                .newInstance(path.toString(), Native.dataDir() + "/lib", AppRunner.class.getClassLoader());
    }
    /*
     * The app's class loader is made from run()'s first moment on by a thread of its own, while the main thread reads the manifest and the rest: over TikTok Lite's base
     * and its 24 splits it takes 0.3 s of a BlackBerry Leap's start, half of all that is Megler's before the app's Application, and the phone has two processors. The
     * main thread waits for what is left of it (a FutureTask, whose thread has the waiter's priority meanwhile: MeglerLend). The flag no-loader-ahead: as before.
     */
    private static java.util.concurrent.FutureTask<ClassLoader> sLoaderAhead;
    /**
     * Called by the driver on the main thread before run() (mg_java.c, begun_ahead): the manifest read by a thread of its own once the APKs are open, and the class loader made by another once they are
     * `mounted`, where the app sees them. The main thread waits in Manifest.read() for what is left of the first. The flag no-manifest-ahead: read by the main thread itself.
     */
    static void ahead(boolean mounted) {
        if (mounted) classLoaderAhead();
        else if (!Native.flag("no-manifest-ahead")) new Thread(Manifest::read, "Megler manifest").start();
    }
    private static void classLoaderAhead() {
        if (sLoaderAhead != null || Native.flag("no-loader-ahead")) return;
        sLoaderAhead = new java.util.concurrent.FutureTask<>(AppRunner::makeClassLoader);
        new Thread(sLoaderAhead, "Megler loader").start();
    }
    private static void installClassLoader() {
        try {
            boolean interrupted = false;
            while (sLoaderAhead != null && sLoader == null) {
                try { sLoader = sLoaderAhead.get(); }
                catch (InterruptedException e) { interrupted = true; }
                catch (java.util.concurrent.ExecutionException e) { break; }       // (made again here, and what is wrong said)
            }
            sLoaderAhead = null;
            if (interrupted) Thread.currentThread().interrupt();
            if (sLoader == null) sLoader = makeClassLoader();
            Native.setAppClassLoader(sLoader);
            Thread.currentThread().setContextClassLoader(sLoader);
        } catch (Throwable t) { android.util.Log.w("Megler", "the app's class loader: " + t); }
        finally { sLoaderTried.countDown(); }
    }
    private static final java.util.concurrent.CountDownLatch sLoaderTried = new java.util.concurrent.CountDownLatch(1);
    /** Until the app's class loader is made, `ms` at most: a call of another app's process may come before it (megler.Ipc). */
    static void awaitClassLoader(long ms) {
        try { sLoaderTried.await(ms, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static AppComponentFactory sFactory = AppComponentFactory.DEFAULT;
    /** The factory the app's components are made by: its manifest's android:appComponentFactory, else the platform's. */
    public static AppComponentFactory componentFactory() { return sFactory; }
    /**
     * As LoadedApk makes the app's class loader: the manifest's factory made with the app's own class loader, and asked for the
     * class loader the app is to have (instantiateClassLoader), which is then the one the app's contexts give.
     */
    private static void installComponentFactory() {
        String name = Manifest.appComponentFactory;
        if (name == null) return;
        try {
            AppComponentFactory f = (AppComponentFactory) Class.forName(name, true, classLoader()).getDeclaredConstructor().newInstance();
            ClassLoader cl = f.instantiateClassLoader(classLoader(), android.content.pm.ApplicationInfo.self());
            sFactory = f;
            if (cl != null && cl != sLoader) {
                sLoader = cl;
                Thread.currentThread().setContextClassLoader(cl);
            }
            android.util.Log.i("Megler", "the app's components are made by its factory " + name);
        } catch (Throwable t) {
            android.util.Log.w("Megler", "the app's component factory " + name + " could not be made; the platform's makes them", t);
        }
    }

    /*
     * How long each part of a start took that is Megler's own, for the log: what comes before the app's Application (0.3 to 0.4 s of every app's start on the HP Elite x3, 996)
     * and between its onCreate and its first activity. Those under a millisecond are not named.
     */
    private static final StringBuilder sSteps = new StringBuilder();
    private static long sStepsBegan, sStepAt;
    private static void step(String done) {
        final long now = System.nanoTime(), took = now - sStepAt;
        if (done == null) { sSteps.setLength(0); sStepsBegan = now; }
        else if (took >= 1000000) sSteps.append(sSteps.length() == 0 ? "" : ", ").append(done).append(' ').append((took + 500000) / 1000000);
        sStepAt = now;
    }
    /* Until the thread has ended, whoever interrupts this one meanwhile. */
    private static void waitFor(Thread t) {
        boolean interrupted = false;
        for (;;) {
            try { t.join(); break; }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
    private static void sayStepsBefore(String what) {
        android.util.Log.i("Megler", "start: Megler's own part before " + what + " took " + (sStepAt - sStepsBegan + 500000) / 1000000 + " ms" + (sSteps.length() == 0 ? "" : ", of it (ms) " + sSteps));
    }

    public static void run(String activityClass, String applicationClass) throws Exception {
        step(null);
        /* As ActivityThread.main: no stack trace is taken as a file, a socket or a database is opened, for a warning should it never be closed. libcore
           begins with that on, and each open of a FileInputStream here walked its thread's whole stack. */
        dalvik.system.CloseGuard.setEnabled(false);
        // Watched from here, Application.onCreate and all: an app that stays on "starting" says in the log where its main thread is.
        Native.mainStarted();
        classLoaderAhead();
        step("the profiles");
        android.webkit.MimeTypeMap.meglerInstallDefault();
        step("MIME types");
        /* (The security providers, Conscrypt's library loaded for them, take 24 ms on an HP Elite x3 and wait for nothing here: beside the rest, on a thread
           of their own, which is waited for before the app's own code.) */
        final Thread keys = new Thread(() -> { KeyStoreProvider.install(); IntegrityTools.installProfile(); }, "Megler start");
        keys.start();
        step("the key store's thread");
        Looper.prepareMainLooper();
        sHandler = new Handler(Looper.getMainLooper());
        /* as RuntimeInit: every exception nothing caught is logged before any handler has it (its LoggingHandler, the pre-handler
           Thread.dispatchUncaughtException calls first), as the handler an app sets may end the process without a word -- Weather
           Channel's (Taboola's, under Chromium's) calls System.exit(0); and there is always a default handler (apps wrap it and
           call through). Android's kills the app; this one lets the thread end, as Megler did before. */
        UncaughtLogger uncaught = sUncaught;
        try { Thread.class.getMethod("setUncaughtExceptionPreHandler", Thread.UncaughtExceptionHandler.class).invoke(null, uncaught.logging); }
        catch (ReflectiveOperationException e) { android.util.Log.w("Megler", "no pre-handler for uncaught exceptions: " + e); }
        if (Thread.getDefaultUncaughtExceptionHandler() == null) Thread.setDefaultUncaughtExceptionHandler(uncaught);
        // As RuntimeInit.commonInit: the system property http.agent, the user agent HttpURLConnection and apps' own clients send.
        // It was not set, and TikTok 37's start read it and ended on its null (NetWorkInjectImpl.getUserAgentString).
        if (System.getProperty("http.agent") == null) System.setProperty("http.agent", defaultUserAgent());
        step("the looper and handlers");
        Manifest.read();
        step("the manifest");
        // The app's targetSdkVersion told to the runtime, as handleBindApplication tells it: libcore's compatibility checks
        // read it, and it was 10000 (in development) for every app -- WeChat 6.7.3's Tinker calls Runtime.loadLibrary(String,
        // ClassLoader), which libcore refuses only above 24, and the app ended at its start.
        dalvik.system.VMRuntime.getRuntime().setTargetSdkVersion(Manifest.targetSdk);
        android.os.Message.updateCheckRecycle(Manifest.targetSdk);
        // And its heap's growth limit, as handleBindApplication has it: clamped without largeHeap (Native.heapBound).
        Native.heapBound(Manifest.largeHeap);
        step("the heap's limit");
        // (the languages and the animator scale Android's Settings set for every app, before any of its code: megler.Look)
        Look.started();
        step("the look");
        // (the locale's formats made beside the start, as the zygote has them made on Android: megler.Preload)
        Preload.started();
        // (Display size's density, as Android's window manager gives it to every app: megler.PhoneSettings)
        PhoneSettings.started();
        step("the settings");
        Screen.started();
        step("the resources and the screen");
        installClassLoader();
        step("the class loader");
        waitFor(keys);
        step("the key store");
        // (All up to here is Megler's own, and may run while the shell still lays its window out and asks Windows what the phone is, megler_app_waits: that is
        // waited for before anything the shell is asked, or the app's own code, comes.)
        if (Native.waitForShell()) Screen.changed();
        step("the shell");
        // The process the app runs as, named before any of its code runs (megler.Processes.started): the one the manifest names
        // for the activity it is started for -- the one another app asked for, else its launcher activity -- as Android starts
        // that process for it. The Google app's launcher activity is in ":googleapp", and its Application builds the object
        // graph of the process it is told it runs in.
        // Or, started again because its process ended with activities still to come (megler.Restarts: ProcessPhoenix's way), the
        // process of the first of them, which it starts in place of its launcher activity.
        Restarts.Again again = Restarts.take();
        String request = again != null ? null : Native.requestedActivity();
        Push.begins(request);
        noteSignIn(request);
        // Or brought back, the system having ended it out of the user's sight: the process of the page it was on (megler.KeptTask).
        // (Not for a start in the background, which shows no page: the task waits for the user's.)
        // Or started again for the pages under one that ended the process, each with the state it had.
        final KeptTask.Task kept = request != null && request.startsWith(BACKGROUND) ? null : KeptTask.take(again != null);
        if (kept != null) again = null;
        step("restarts");
        // (Google Play services in a process of their own, megler.Ipc: a channel another app's process made to this one is
        // taken up at once, before the Application is made -- the other app waits for that, and each of its calls waits here
        // for what it needs; and an app that uses them asks for their process at once, which is there by the app's first ask.
        // Their own process says first that it takes such channels.)
        Ipc.hostStarted();
        if (request != null && request.startsWith(BACKGROUND + Ipc.MARKER)) Ipc.requested(request.substring(BACKGROUND.length()));
        // (and channels made for this process that no shell asks it to take up: the tests' two processes)
        Ipc.scanIfAsked();
        Ipc.warmGms();
        step("channels");
        Manifest.Component first = again != null ? again.first : request != null && !relayed(request) ? askedFor(request) : null;
        if (first == null && kept != null) first = kept.top();
        Processes.started(first != null ? first : Manifest.activity(activityClass));
        step("the process");
        ClassLoader pathLoader = classLoader();
        // (the flag cronet-netlog: Cronet's own network log of an app that carries Cronet, hooked before any of its code runs)
        CronetNetLog.install(classLoader());
        // Bound to the app, as handleBindApplication first sets mBoundApplication: what PairIP's factory reads (ActivityThread).
        android.app.ActivityThread.meglerBound(android.content.pm.ApplicationInfo.self(), Processes.current(), pathLoader);
        step("the binding");
        installComponentFactory();
        step("the component factory");
        ContextImpl base = ContextImpl.app();
        step("the context");
        // The process is bound to the package as Android's handleBindApplication binds it, before the Application is made:
        // ActivityThread.mBoundApplication and its LoadedApk, which code reads by reflection and JNI (android.app.LoadedApk).
        android.app.ActivityThread.meglerBind(android.content.pm.ApplicationInfo.self(), Processes.current(), pathLoader, classLoader(), sFactory, base, providerInfos());
        // (and the base context has that LoadedApk in mPackageInfo, as Android's ContextImpl of the package has: megler.ContextImpl)
        ContextImpl.packageBound(android.app.ActivityThread.meglerPackageInfo());
        step("the package");
        // As Android's handleBindApplication, before the app's code can make anything of TLS: the user's folder of authorities
        // for conscrypt's TrustedCertificateStore (AndroidCAStore's "user:" aliases, megler.UserCerts), and the app's network
        // security configuration.
        UserCerts.bind();
        android.security.net.config.NetworkSecurityConfigProvider.install(base);
        step("network security");
        // The security providers are as a fresh process of the app's has them: its other processes, each with a list of its
        // own here, begin with them so (megler.Processes.providersReady).
        Processes.providersReady();
        step("the security providers");
        sayStepsBefore("the app's Application");
        String appCls = applicationClass != null ? applicationClass : Manifest.applicationClass;
        // The Application is made and attached by the process's Instrumentation, as Android's LoadedApk.makeApplication has
        // it made (android.app.Instrumentation.newApplication, overlaid: the component factory makes it, applicationMade
        // below hears of it, it is attached), and its onCreate called by the one that is the process's then: the app may
        // have put its own in ActivityThread.mInstrumentation meanwhile, as TikTok Lite's "mini" app does while it is attached.
        Application app;
        Native.startStep(1);
        sMakingApplication = true;
        try {
            app = android.app.ActivityThread.meglerInstrumentation().newApplication(classLoader(), appCls != null ? appCls : Application.class.getName(), base);
        } catch (ClassNotFoundException e) {
            if (sApp != null) throw e;         // (not its class: one its attachBaseContext looked for)
            android.util.Log.w("Megler", "no application class " + appCls);
            app = new Application();
            processApplication(app);
            app.meglerAttach(base);
        } finally {
            sMakingApplication = false;
        }
        if (sApp != app) processApplication(app);       // (an Instrumentation of the app's own that made it by itself)
        android.app.ActivityThread.meglerApplicationAttached(app);
        installProviders(app);
        // (and the provider of the files picked or taken for the app, megler.Pickers: links to them kept from an earlier run work)
        Pickers.install();
        Looper.setInputSink(AppRunner::deliver);
        applyInsets();
        // (The steps of the start, for the processor's profile's startup line: Native.startStep.)
        Native.startStep(2);
        android.app.ActivityThread.meglerInstrumentation().callApplicationOnCreate(app);
        Native.startStep(3);
        step(null);
        synchronized (sCreatedLock) { sCreated = true; sCreatedLock.notifyAll(); }
        Syncs.started();
        step("syncs");
        Installs.sweep(app);
        step("installs");
        // (the AID groups of its HostApduServices registered with the phone, as Android's NFC service registers an installed
        // app's: megler.Nfc. Nothing for an app with none.)
        Nfc.appStarted();
        step("NFC");
        if (sSteps.length() > 0) sayStepsBefore("the first activity");
        Manifest.Component launcher = Manifest.activity(activityClass);
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        // started through the launcher's alias, the activity's component is the alias (Android compares that, not the class, when
        // the app later starts the target by name: LinkedIn's MainActivity starts a new one of itself and finishes)
        Manifest.Component entry = Manifest.launcher();
        String startedAs = entry != null && "activity-alias".equals(entry.kind) && activityClass.equals(entry.parentActivity) ? entry.name : activityClass;
        main.setComponent(new ComponentName(Native.packageName(), startedAs));
        main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // Started again for the activities its process ended with (megler.Restarts): those, with the intents they had, in the
        // order they were asked for, the last on top; the launcher's only should none of them be made. Another app's request
        // that came meanwhile comes after them.
        if (again != null) {
            final int launched = sLaunched;
            for (Intent i : again.intents(classLoader())) {
                try { startActivity(app, i, -1, null); }
                catch (RuntimeException e) { android.util.Log.w("Megler", "an activity the app is started again for was not started: " + i, e); }
            }
            sHandler.post(() -> {
                if (sLaunched != launched) return;
                android.util.Log.w("Megler", "none of the activities the app was started again for was made: it starts as from its launcher");
                try { launch(activityClass, main, null, -1, launcher, null, SHELL_REFERRER); }
                catch (RuntimeException e) { throw e; }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            final String later = Native.requestedActivity();
            if (later != null) sHandler.post(() -> startRequested(later));
            Looper.loop();
            return;
        }
        // Started because another app asked for one of its activities (megler_start_activity before the app ran): that activity
        // is the app's first, with the intent the other app wrote, as Android starts the process for it -- not the launcher
        // activity and then it. Total Commander wakes its plug-ins by their LoadingActivity, and each opened with its main screen
        // as well. A request for nothing this app exports, or for an activity that was not made, leaves the start the launcher's:
        // startActivity makes the activity from the main loop, so the launcher's turn comes there too, after it. (The request
        // was taken before the Application was made, which runs in that activity's process; one that came while it was made
        // is taken now, as before, and its activity runs in its own process's scope where that is another.)
        if (request == null) request = Native.requestedActivity();
        // Started out of sight for another app's request (MEGLER_BACKGROUND_PREFIX: the shell started this package in the
        // background, megler_system_host.background_app): as Android starts a process for a service another app binds, no
        // activity -- the request alone is taken up, from the main loop, and nothing is shown. (docs/PLAY-LICENSING.md)
        if (request != null && request.startsWith(BACKGROUND) && relayed(request.substring(BACKGROUND.length()))) {
            final String alone = request.substring(BACKGROUND.length());
            sBackground = true;
            android.util.Log.i("Megler", "started in the background for another app's request (" + alone + "): no activity is started");
            sHandler.post(() -> startRequested(alone));
            Looper.loop();
            return;
        }
        // (An app's requests for its feature modules, or its licence checks, which the Play Store is started for, are no
        // activity: taken up from the main loop after the launcher's activity, as they were before, megler.PlaySplits and
        // megler.PlayLicensing.)
        if (request != null && relayed(request)) {
            final String splits = request;
            sHandler.post(() -> startRequested(splits));
            request = null;
        }
        Intent asked = request == null ? null : requested(request);
        // Its task put back as the system keeps it on Android: no page of it is made but the one that is shown -- the one on top, or
        // the one another app asked for, which comes over them all as it would in the task that is there.
        if (kept != null) {
            sStack.addAll(kept.pages());
            KeptTask.begins();
        }
        if (kept != null && asked == null) {
            comeBack();
            KeptTask.done();
        } else if (asked != null) {
            final int launched = sLaunched;
            sAnotherTask = kept == null && !sAskedInNewTask;
            noteRequested(request, asked);
            try { startActivity(app, asked, -1, null); }
            catch (RuntimeException e) { android.util.Log.w("Megler", "the activity another app asked for was not started; the app starts as from its launcher", e); }
            sHandler.post(() -> {
                KeptTask.done();
                if (sLaunched != launched) return;
                if (top() instanceof KeptTask.Page) {
                    comeBack();
                    return;
                }
                try { launch(activityClass, main, null, -1, launcher, null, SHELL_REFERRER); }
                catch (RuntimeException e) { throw e; }
                catch (Exception e) { throw new RuntimeException(e); }
            });
        } else {
            launch(activityClass, main, null, -1, launcher, null, SHELL_REFERRER);
        }
        /* (For the tests: megler.Monkey, which no package has.) */
        if (Native.flag("monkey")) try {
            java.lang.reflect.Method m = Class.forName("megler.Monkey").getDeclaredMethod("start");
            m.setAccessible(true);
            m.invoke(null);
        } catch (ReflectiveOperationException e) { android.util.Log.w("Megler", "the flag monkey is on, and megler.Monkey is not in this build"); }
        Looper.loop();
    }
    /** The main thread's, for Megler's own. */
    static Handler handler() { return sHandler; }
    /**
     * The process's Application: once it is attached, what the package's LoadedApk holds, from which Android gives it to every activity (makeApplication) and answers
     * getApplicationContext. A packer's own, which the manifest names, puts the app's there when it has made it -- 360's com.stub.StubApp from native code --: IT Home's first
     * page was given the packer's, and ended as it took it for its own (ClassCastException).
     */
    public static Application application() {
        final Application a = android.app.ActivityThread.meglerPackageApplication();
        if (a != null && a != sApp && !sMakingApplication) processApplication(a);
        return sApp;
    }
    /* The Application's onCreate returned: what another app's call into this process waits for (awaitCreated). */
    private static final Object sCreatedLock = new Object();
    private static boolean sCreated;
    /** Whether the Application's onCreate has returned, waited for up to `ms` (megler.Ipc: a call of another app's process that
        came before it, which on Android would wait for the process's start). */
    public static boolean awaitCreated(long ms) {
        long until = android.os.SystemClock.uptimeMillis() + ms;
        synchronized (sCreatedLock) {
            while (!sCreated) {
                long left = until - android.os.SystemClock.uptimeMillis();
                if (left <= 0) return false;
                try { sCreatedLock.wait(left); } catch (InterruptedException e) { return sCreated; }
            }
            return true;
        }
    }
    /* run() is having the process's Application made (Instrumentation.newApplication). */
    private static boolean sMakingApplication;
    /** The process's Application from now on, for Megler: here, Application and the contexts. (ActivityThread has it once it is
     *  attached, as Android's: meglerApplicationAttached.) */
    private static void processApplication(Application app) {
        sApp = app;
        Application.meglerSet(app);
        ContextImpl.setApplication(app);
    }
    /**
     * The platform's Instrumentation has made an Application and is about to attach it: the process's own, when run() asked
     * for it, is the process's from this moment, before its attachBaseContext, where apps ask for it already (as run() set
     * it when it made it itself). One an app has made through an Instrumentation later is not the process's.
     */
    public static void applicationMade(Application app) {
        if (sMakingApplication && sApp == null) processApplication(app);
    }
    /* Android's LoggingHandler: FATAL EXCEPTION, the thread, the process and the stack. A thread of Google Play services' (or of
       another package's hosted here: the line names whose, Processes.threadsOf) ends
       alone, as GmsCore's own process would on Android: as the pre-handler runs before any other, it gives the thread a handler
       of its own that says so and goes no further. MicroG's default one (ServiceCrashes) did that, but an app's handler made
       default later sits over it: Weather Channel's Taboola handler called System.exit(0) when a thread of GmsCore's crashed.
       A thread of another of the app's own processes has its own handler, or its process's (Processes.uncaught). */
    static final class UncaughtLogging implements Thread.UncaughtExceptionHandler {
        volatile Throwable logged;
        public void uncaughtException(Thread t, Throwable e) {
            // (a thread of one of the app's other processes that called exit on it: the process ended, and so does the thread)
            if (e instanceof Processes.Exited && t != Looper.getMainLooper().getThread()) {
                t.setUncaughtExceptionHandler(PROCESS_EXITED);
                return;
            }
            int scope = t != Looper.getMainLooper().getThread() ? Native.thrownInService(e) : 0;
            if (scope != 0) {
                if (Processes.ownPid(scope)) Processes.uncaught(scope, t, e);
                else t.setUncaughtExceptionHandler(SERVICE_THREAD_ENDS);
                return;
            }
            logged = e;
            android.util.Log.e("AndroidRuntime", "FATAL EXCEPTION: " + t.getName() + "\nProcess: " + Processes.own() + ", PID: " + android.os.Process.myPid(), e);
        }
    }
    static final Thread.UncaughtExceptionHandler PROCESS_EXITED = (t, e) ->
        android.util.Log.i("Megler", "thread " + t.getName() + " ended: " + e.getMessage());
    static final Thread.UncaughtExceptionHandler SERVICE_THREAD_ENDS = (t, e) ->
        android.util.Log.e("Megler", Processes.threadsOf(Native.thrownInService(e)) + " thread " + t.getName()
            + " ended with an uncaught exception; on Android its process would, and the app goes on", e);
    private static final UncaughtLogger sUncaught = new UncaughtLogger();

    /* What nothing caught on the main thread, while the app's handler has it (uncaughtOnMain); null once the main loop runs again. */
    private static volatile Throwable sDying;
    /** The app ends for an exception nothing caught, whatever its handler does (megler.Restarts). */
    static boolean dying() { return sDying != null; }
    /**
     * Nothing caught `t` on the main thread, and it has ended AppRunner.run (drivers/mg_java.c, which has said it in the log). Android's runtime hands it to the
     * thread's handler of uncaught exceptions as the thread ends of it: the one the app has set, if any -- a crash reporter that keeps its report, one that
     * starts the app again or shows a page of its own and ends the process, one that goes back into the main loop (a "never crash" library) and the app
     * goes on. Here the app ended without a word to it. The reason stays the exception, however the handler ends the process; one that is not back in ten
     * seconds, nor in the main loop, is not waited for. What the app ends for is answered: `t`, or what came out of the loop that ran again, null where that
     * ended as an app's does.
     */
    public static Throwable uncaughtOnMain(Throwable t) {
        // (One of a page made from the state it had: the app is started again, from its first page. Its handler is not asked, which may show a page of its own that says it failed.)
        if (KeptTask.failed()) {
            Native.restartAsked("its first page");
            return t;
        }
        KeptTask.ended(true);
        final Thread main = Thread.currentThread();
        Thread.UncaughtExceptionHandler h = main.getUncaughtExceptionHandler();
        if (h == null || h == main.getThreadGroup()) h = Thread.getDefaultUncaughtExceptionHandler();
        if (h == null || h instanceof UncaughtLogger) return t;
        android.util.Log.i("Megler", "the main thread's exception goes to the app's handler of uncaught ones, " + h.getClass().getName());
        sUncaught.logging.logged = t;
        sDying = t;
        final Thread watch = new Thread(() -> {
            for (int i = 0; i < 100 && sDying == t; i++) android.os.SystemClock.sleep(100);
            if (sDying != t) return;
            android.util.Log.w("Megler", "the app's handler of uncaught exceptions is not back in ten seconds: the app ends without it");
            Native.dyingOver(true);
        }, "uncaught-watch");
        watch.setDaemon(true);
        watch.start();
        Throwable last = t;
        try {
            h.uncaughtException(main, t);
            if (sDying == null) last = null;
        } catch (Throwable more) {
            // (Android's default handler, Megler's here, is at the end of most chains, and throws it again on this thread.)
            if (sDying == null) last = more;
        }
        sDying = null;
        return last;
    }
    /** Looper.loop on the main thread: begun by the app's handler, it is the app that goes on, as on Android. */
    public static void loops() {
        if (sDying == null) return;
        android.util.Log.i("Megler", "the app's handler of uncaught exceptions goes back into the main loop: the app goes on");
        sDying = null;
        Native.dyingOver(false);
    }

    static final class UncaughtLogger implements Thread.UncaughtExceptionHandler {
        final UncaughtLogging logging = new UncaughtLogging();
        public void uncaughtException(Thread t, Throwable e) {
            if (logging.logged != e) logging.uncaughtException(t, e);   // as KillApplicationHandler's ensureLogging
            if (t == Looper.getMainLooper().getThread()) { if (e instanceof RuntimeException) throw (RuntimeException) e; if (e instanceof Error) throw (Error) e; throw new RuntimeException(e); }
        }
    }

    /**
     * The app's content providers as Android's handleBindApplication is given them (ActivityThread's mBoundApplication.providers,
     * ActivityThread.meglerBind): higher initOrder first (Reddit builds its object graph in one that the startup initializers then
     * wait for), the rest in manifest order, each described as installProvider has it.
     */
    private static java.util.List<ProviderInfo> providerInfos() {
        java.util.ArrayList<Manifest.Component> ordered = new java.util.ArrayList<>(Manifest.providers);
        java.util.Collections.sort(ordered, (x, y) -> Integer.compare(y.initOrder, x.initOrder));
        java.util.ArrayList<ProviderInfo> list = new java.util.ArrayList<>();
        for (Manifest.Component p : ordered) {
            ProviderInfo info = new ProviderInfo();
            info.name = p.name; info.authority = Manifest.authorities(p); info.packageName = Native.packageName(); info.exported = p.exported; info.metaData = p.metaData; info.grantUriPermissions = p.grantUriPermissions;
            info.splitName = p.split;
            info.initOrder = p.initOrder;
            info.applicationInfo = android.content.pm.ApplicationInfo.self();
            // As the manifest says them: android:readPermission and writePermission, else android:permission for both
            // (Android's SearchIndexablesProvider refuses to start without READ_SEARCH_INDEXABLES there).
            info.readPermission = p.readPermission != null ? p.readPermission : p.permission;
            info.writePermission = p.writePermission != null ? p.writePermission : p.permission;
            list.add(info);
        }
        return list;
    }

    /*
     * As handleBindApplication, once the Application is made and attached: the providers mBoundApplication holds then, which
     * the app may have changed meanwhile. An app whose classes a protection loads only later takes them out in its
     * attachBaseContext and installs them itself, through ActivityThread.installContentProviders, once its classes are there
     * (Mir Pay's protection asks for that method from its attachBaseContext).
     */
    private static void installProviders(Application app) {
        java.util.List<ProviderInfo> list = android.app.ActivityThread.meglerBoundProviders();
        if (list != null && !list.isEmpty()) installProviders(app, new java.util.ArrayList<>(list));
    }

    /**
     * As ActivityThread.installContentProviders: each provider made by the app's component factory and attached, in the
     * order given. One of an isolated split's is made by the split's class loader, on the split's context, as installProvider
     * makes it; one the manifest does not name, by the context's class loader.
     */
    public static void installProviders(Context context, java.util.List<ProviderInfo> providers) {
        for (ProviderInfo info : providers) {
            if (info == null || info.name == null) continue;
            Manifest.Component p = null;
            for (Manifest.Component c : Manifest.providers) if (info.name.equals(c.name)) { p = c; break; }
            if (p != null && !p.enabled) continue;
            // (One of another of the app's processes: made in that process's scope, when that process starts or the provider is
            // first asked for, as Android starts the process for it -- megler.Processes.deferProvider.)
            if (Processes.deferProvider(p, info)) continue;
            installProvider(context, info, p);
        }
    }

    /** One provider made by the app's component factory and attached in the app's own scope, as installProviders makes each. */
    static ContentProvider installProvider(Context context, ProviderInfo info, Manifest.Component p) {
        try {
            ContentProvider cp = sFactory.instantiateProvider(p != null ? Splits.loaderOf(p) : context.getClassLoader(), info.name);
            cp.attachInfo(p != null ? Splits.contextOf(context, p) : context, info);
            ContentResolver.register(info.authority, cp);
            return cp;
        } catch (Throwable t) {
            android.util.Log.w("Megler", "content provider " + info.name + " did not start", t);
            return null;
        }
    }

    // ---- activities
    public static int stackSize() { return sStack.size(); }
    public static Activity top() { return sStack.isEmpty() ? null : sStack.get(sStack.size() - 1); }
    /** The activity at `i` in the stack, the lowest 0. */
    public static Activity activityAt(int i) { return sStack.get(i); }
    /** The class an activity of the stack is of; for one that is not made yet (megler.KeptTask), the one it will be. */
    public static String nameOf(Activity a) { return KeptTask.nameOf(a); }
    /** Whether `a` is above `b` in the stack (megler.ViewRoot puts an activity's window under those of the ones above it). */
    public static boolean isAbove(Activity a, Activity b) {
        int ia = sStack.indexOf(a), ib = sStack.indexOf(b);
        return ia >= 0 && ib >= 0 && ia > ib;
    }
    /**
     * Activity.isTaskRoot, as Android answers it: the lowest activity of the task that is not finishing (the lowest of all
     * when every one is). Not "started by none": Instagram's launcher activity starts its main activity and finishes, and
     * the main activity, root then, finishes itself in onCreate unless it is ("is not the root").
     */
    public static boolean isRoot(Activity a) {
        for (Activity b : sStack) if (!b.isFinishing()) return b == a;
        return !sStack.isEmpty() && sStack.get(0) == a;
    }
    public static CharSequence appLabel(Context c) {
        // (An activity of another package that runs here, megler.HostedApps: that app's label, not this one's number read in
        // its resources.)
        CharSequence hosted = HostedApps.label(c);
        if (hosted != null) return hosted;
        try { if (Manifest.appLabel != 0) return c.getResources().getText(Manifest.appLabel); } catch (Exception e) {}
        return Manifest.appLabelText != null ? Manifest.appLabelText : Native.packageName();
    }
    /*
     * Who starts the activity the shell starts for the user's tap on the app's tile, as Activity.getReferrer says it. On
     * Android that is the launcher, an app of its own; here it is Windows' Start, which is no Android package, and the
     * platform's own name stands for it, a package every app can see (PackageManager answers for "android").
     */
    static final String SHELL_REFERRER = "android";
    /* The activities made so far (launch): run() tells by it whether the activity another app asked for was. */
    private static int sLaunched;

    static Activity launch(String cls, Intent intent, Activity caller, int request, Manifest.Component info) throws Exception {
        return launch(cls, intent, caller, request, info, null, null);
    }
    /* The highest activity of the stack that is made: the one on the screen, which pages that are not made may stand over for the moment (startActivities). */
    private static Activity topMade() {
        for (int k = sStack.size() - 1; k >= 0; k--) if (!(sStack.get(k) instanceof KeptTask.Page)) return sStack.get(k);
        return null;
    }
    /**
     * An activity made and started; `state` the one a recreated activity saved, given to onCreate and to onRestoreInstanceState;
     * `referrer` the package that started it where that is not the app (Activity.getReferrer).
     */
    static Activity launch(String cls, Intent intent, Activity caller, int request, Manifest.Component info, Bundle state, String referrer) throws Exception {
        android.util.Log.d("Megler", "launch " + cls);
        // (The first activity launched, for the processor's profile's startup line: said once.)
        if (sLaunched == 0) Native.startStep(4);
        final Activity prev = topMade();
        Activity a = make(cls, intent, caller, request, info);
        sLaunched++;
        if (referrer != null) a.meglerSetReferrer(referrer);
        final boolean prevResumed = prev != null && prev.isResumedMegler();
        if (prevResumed) prev.meglerPause();
        sStack.add(a);
        try {
            a.meglerCreate(state);
        } catch (RuntimeException | Error e) {
            /*
             * Its onCreate threw: on Android the app's process ends. Here the app goes on where the activity was Google Play
             * services' (startActivity says it failed); one of the app's own ends it still, as the exception goes on. Either
             * way the activity is taken off the stack at once, finished, any window it opened closed, and the one below
             * resumed as it was: it never was created, and is never stopped or destroyed -- Google Play services' help screen
             * failed in its layout so (a resource of theirs missing, 0.1.0.686), was finished, and its destruction at the next
             * idle ended in their lifecycle's "State must be at least 'CREATED' to be moved to 'DESTROYED'".
             */
            sStack.remove(a);
            a.meglerMarkFinished();
            ViewRoot.closeAll(a);
            if (prevResumed && top() == prev && !prev.isFinishing()) prev.meglerResume();
            updateOrientation();
            throw e;
        }
        if (!a.isFinishing()) { a.meglerStart(); if (state != null) a.meglerRestoreState(state); a.meglerPostCreate(state); a.meglerResume(); }
        if (prev != null && !a.isFinishing()) {
            final Activity p = prev;
            // the one below stops once the new one covers it (a translucent or floating window leaves it visible, as Android's
            // ActivityInfo.isTranslucentOrFloating): TikTok Lite's consent, a translucent activity, took its feed's window away,
            // and the screen behind it was black, then all black once its own view had gone (package 619)
            if (!a.getWindow().isFloating() && !a.getWindow().meglerIsTranslucent()) covered(p);
        }
        updateOrientation();
        return a;
    }
    /*
     * An activity another has covered: it stops, and one that keeps no history (its manifest's android:noHistory, or the intent
     * it was started with, FLAG_ACTIVITY_NO_HISTORY) is finished with that, as Android's ActivityRecord.stopIfPossible does: Back
     * never comes to it. A splash screen is often such a one, and says nothing itself. (Not as the window is hidden: Android
     * keeps it while the phone sleeps, and the shell does not say which it was.)
     */
    private static void covered(Activity p) {
        if (p.meglerNoHistory() && !p.isFinishing()) {
            android.util.Log.i("Megler", p.getClass().getName() + " keeps no history: it is finished as another covers it");
            finishNow(p, false);
        } else {
            p.meglerStop();
        }
    }
    /** An activity made by whoever makes it, and attached; not created yet. */
    private static Activity make(String cls, Intent intent, Activity caller, int request, Manifest.Component info) throws Exception {
        // Megler's screens of Android's Settings are the system's, not the app's: its factory does not make them. Google Play
        // services' activities hosted here are GmsCore's, made in its scope on its context with its Application (MicroG).
        // And an activity of another app whose services run here is that package's, made the same way (megler.HostedApps):
        // another process's on Android, which the app's Instrumentation is not asked for or told of (Activity.meglerOtherProcess).
        Activity other = HostedApps.newActivity(cls, intent, caller, request, info);
        if (other != null) {
            other.meglerOtherProcess();
            return other;
        }
        // The app's own are made by the process's Instrumentation (ActivityThread.mInstrumentation: the platform's asks the
        // app's component factory, as before; an app's own may make another class for the name, as TikTok Lite's "mini" app
        // does). The other two are other processes' on Android: the app's Instrumentation neither makes them nor is called
        // at the steps of their life (Activity.meglerOtherProcess).
        boolean gms = MicroG.hosts(info), screen = SystemScreens.isScreen(cls);
        // An activity the manifest puts in another process than the one the app runs as (megler.Processes.own) is made in that
        // process's class scope, on a context of that process and with its Application (megler.Processes), as its services
        // are; the app's Instrumentation, the own process's, is not asked for it or called at the steps of its life. The
        // Google app's ":googleapp" opens Gemini's screens in ":search", whose Application builds that process's object graph.
        // Its intent's objects are made again by that scope's classes, as a Parcel between two processes makes them.
        Processes.Scope process = gms || screen || info == null ? null : Processes.ofActivity(info);
        if (process != null) {
            Activity a = (Activity) process.classLoader().loadClass(cls).getDeclaredConstructor().newInstance();
            a.meglerOtherProcess();
            a.meglerAttach(process.activityBase(), process.application(), Processes.forLoader(intent, process.classLoader()), info, caller, request);
            return a;
        }
        // An activity of an isolated split's is made by the split's class loader and has the split's context as its base, as
        // ActivityThread.performLaunchActivity makes it on ContextImpl.createActivityContext (megler.Splits).
        Activity a = screen ? (Activity) Class.forName(cls).newInstance()
                : gms ? MicroG.newActivity(cls) : android.app.ActivityThread.meglerInstrumentation().newActivity(Splits.loaderOf(info), cls, intent);
        if (gms || screen) a.meglerOtherProcess();
        Context base = gms ? MicroG.activityBase() : screen ? ContextImpl.forActivity() : ContextImpl.forActivity(info);
        // (Started from another process of the app's, its intent's objects are made again by this one's classes too.)
        if (!gms && !screen) intent = Processes.forLoader(intent, a.getClass().getClassLoader());
        a.meglerAttach(base, gms ? MicroG.activityApplication() : application(), intent, info, caller, request);
        return a;
    }

    /* Where a relaunched activity is brought: started, its window not shown yet (whoever asked goes on: a result, then resume);
       resumed; resumed and paused again (on the screen under a translucent or floating one); stopped. */
    static final int TO_STARTED = 0, TO_RESUMED = 1, TO_PAUSED = 2, TO_STOPPED = 3;

    /*
     * An activity made again in its place, as ActivityThread.handleRelaunchActivity does it for a configuration change it does
     * not take (changes: what changed) and for Activity.recreate (0): the old one paused, stopped, its state saved -- its views'
     * with it (Activity.onSaveInstanceState) -- what it retains kept (onRetainNonConfigurationInstance: androidx's
     * ViewModels), and destroyed, isChangingConfigurations true all the while; the same component (its manifest's, not the
     * class the app's component factory made of it; its target, for one started through an <activity-alias>, the intent
     * keeping the alias) made again with the same intent at the same place in the stack, given the state in onCreate and
     * onRestoreInstanceState and the retained object in getLastNonConfigurationInstance, and brought to `to`. Activities that
     * started others for a result are the callers of those still; the new one is.
     */
    static Activity relaunch(Activity a, int changes, int to) {
        int idx = sStack.indexOf(a);
        if (idx < 0) return a;
        Manifest.Component info = a.meglerInfo();
        String cls = info == null ? a.getClass().getName() : "activity-alias".equals(info.kind) && info.parentActivity != null ? info.parentActivity : info.name;
        android.util.Log.i("Megler", "relaunch " + a.getClass().getName() + " as " + a.getComponentName().getClassName()
                           + (changes != 0 ? " for the configuration changes 0x" + Integer.toHexString(changes) : ""));
        a.meglerChanging(changes);
        if (a.isResumedMegler()) a.meglerPause();
        a.meglerStop();
        Bundle state = a.meglerSaveState();
        Object retained = a.meglerRetain();
        a.meglerDestroy();
        Activity n;
        try { n = make(cls, a.getIntent(), a.meglerCaller(), a.meglerRequestCode(), info); }
        catch (Exception e) { sStack.remove(idx); exitWhenLast(); throw new RuntimeException(e); }
        n.meglerSetReferrer(a.meglerReferrer());
        n.meglerSetRetained(retained);
        n.meglerTakesOver(a);
        sStack.set(idx, n);
        rememberReplaced(a, n);
        synchronized (sWindowsWaits) { for (WindowsWait w : sWindowsWaits) if (w.caller == a) w.caller = n; }
        for (Activity o : sStack) if (o.meglerCaller() == a) o.meglerSetCaller(n);
        AppResults.replaced(a, n);
        Pickers.replaced(a, n);
        n.meglerCreate(state);
        if (!n.isFinishing()) {
            n.meglerStart();
            n.meglerRestoreState(state);
            n.meglerPostCreate(state);
            if (to == TO_RESUMED || to == TO_PAUSED) n.meglerResume();
            if (to == TO_PAUSED) n.meglerPause();
            else if (to == TO_STOPPED) n.meglerStop();
        }
        updateOrientation();
        return n;
    }

    /*
     * A page of the task the system had ended the process under (megler.KeptTask) comes to the front: its activity is made in its
     * place from the state it had saved, as Android's ActivityTaskSupervisor.realStartActivityLocked launches one it has the state
     * of (ActivityThread.handleLaunchActivity: onCreate with it, onStart, onRestoreInstanceState, onPostCreate; then the
     * results it is still to have, before onResume), and brought to `to`, as relaunch brings one.
     */
    private static Activity comeBack(KeptTask.Page p, int to) {
        final int idx = sStack.indexOf(p);
        final Manifest.Component info = p.meglerInfo();
        android.util.Log.i("Megler", p.neverMade() ? "made as it comes to the front: " + p.real() + ", which was started with those over it"
                                                  : "comes back: " + p.real() + ", from the state it saved before the system ended the app");
        final Activity n;
        try { n = make(p.real(), p.getIntent(), p.meglerCaller(), p.meglerRequestCode(), info); }
        catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw new RuntimeException(e); }
        sLaunched++;
        if (p.meglerReferrer() != null) n.meglerSetReferrer(p.meglerReferrer());
        sStack.set(idx, n);
        rememberReplaced(p, n);
        synchronized (sWindowsWaits) { for (WindowsWait w : sWindowsWaits) if (w.caller == p) w.caller = n; }
        for (Activity o : sStack) if (o.meglerCaller() == p) o.meglerSetCaller(n);
        final Bundle state = p.state(n.getClass().getClassLoader());
        n.meglerCreate(state);
        if (!n.isFinishing()) {
            n.meglerStart();
            if (state != null) n.meglerRestoreState(state);
            n.meglerPostCreate(state);
            p.handOver(n);
            if (to == TO_RESUMED || to == TO_PAUSED) n.meglerResume();
            if (to == TO_PAUSED) n.meglerPause();
            else if (to == TO_STOPPED) n.meglerStop();
        }
        updateOrientation();
        return n;
    }
    /*
     * The one on top comes back, and those seen under it (a dialog's page, a translucent one) with it, started and not in front, as
     * Android makes visible what an activity that does not fill the screen leaves to be seen.
     */
    private static void comeBack() {
        // (The first activity launched, for the processor's profile's startup line: launch.)
        if (sLaunched == 0) Native.startStep(4);
        seenUnder(ensureConfiguration(top(), TO_RESUMED));
    }
    /* The one on top to the front, made first where it is not, with those it leaves to be seen. */
    private static void forward(Activity n) {
        n = ensureConfiguration(n, TO_STARTED);
        if (n.isFinishing()) return;
        if (!n.isResumedMegler()) {
            if (!n.meglerVisible()) { n.meglerRestart(); n.meglerStart(); }
            n.meglerResume();
        }
        seenUnder(n);
    }
    /* Those of the pages under `n` that it leaves to be seen, made, started and not in front. */
    private static void seenUnder(Activity n) {
        while (!n.isFinishing() && (n.getWindow().isFloating() || n.getWindow().meglerIsTranslucent())) {
            final int under = sStack.indexOf(n) - 1;
            if (under < 0 || !(sStack.get(under) instanceof KeptTask.Page)) break;
            n = ensureConfiguration(sStack.get(under), TO_PAUSED);
        }
    }

    /*
     * An activity on the screen, or coming back to it, meets the screen's configuration (megler.Screen), as Android's
     * ActivityRecord.ensureActivityConfiguration: what changed of the screen since it last met it is a relaunch (to `to`)
     * when it does not take all of it and a size it crosses is one its resources are made for (Screen.relaunchFor); heard
     * through onConfigurationChanged when it takes all of it; else only kept, its views laid out again all the same. The
     * activity in its place after it: itself, or the one made again.
     */
    static Activity ensureConfiguration(Activity a, int to) {
        if (a instanceof KeptTask.Page) return comeBack((KeptTask.Page) a, to);
        /* (the system's configuration, as Android compares it: a language the app set in its own resources is no change) */
        android.content.res.Configuration was = a.meglerSystemConfig(), now = Screen.system();
        if (was == null || a.isFinishing() || a.isDestroyed()) return a;
        /* Developer options' Don't keep activities (megler.PhoneSettings): one that was stopped comes back made again from the
           state it saved, as Android, which destroyed it as it stopped, makes it then. */
        if (!a.meglerStarted() && PhoneSettings.dontKeepActivities()) {
            android.util.Log.i("Megler", "Don't keep activities: " + a.getClass().getName() + " made again from its saved state as it comes back");
            return relaunch(a, 0, to);
        }
        int changes = Screen.changes(was, now);
        if (changes == 0) return a;
        int handled = a.meglerHandledChanges();
        if ((Screen.relaunchFor(changes, was, now) & ~handled) != 0) return relaunch(a, changes, to);
        a.meglerConfigurationChanged(Screen.configuration(), (changes & ~handled) == 0);
        return a;
    }

    /** The screen was resized or turned (megler.Screen): each activity on the screen meets it now, the lowest first; one that is stopped, as it comes back. */
    static void screenChanged() {
        for (Activity a : new ArrayList<>(sStack)) {
            if (a.isFinishing() || !a.meglerStarted() || !sStack.contains(a)) continue;
            ensureConfiguration(a, a.isResumedMegler() ? TO_RESUMED : TO_PAUSED);
        }
    }

    /* What the shell was last told the app wants of the screen; -2: nothing yet. */
    private static int sOrientation = -2;
    /** The orientation told again, auto-rotate having changed (megler.PhoneSettings). */
    static void reorient() {
        sOrientation = -2;
        updateOrientation();
    }
    /*
     * How the activity in front wants the screen held, told to the shell when it changes (Native.setOrientation, Android's
     * SCREEN_ORIENTATION_*): the top activity's android:screenOrientation or setRequestedOrientation, as Android's window
     * manager takes it -- "behind" (3), and an activity that does not fill the screen and asks for nothing (a translucent or
     * floating one), leave it to the one below. With no activity, nothing is asked (-1).
     */
    public static void updateOrientation() {
        // (Asked after every change of the stack: one that comes while nobody sees the app is one of what is kept of it.)
        if (sPausedByHost) KeptTask.again();
        int want = -1;
        long began = 0;
        for (int i = sStack.size() - 1; i >= 0; i--) {
            Activity a = sStack.get(i);
            if (a.isFinishing()) continue;
            int o = a.getRequestedOrientation();
            began = a.meglerHeldSince();
            if (o == 3) continue;
            if (a instanceof KeptTask.Page) {
                want = o;
                break;
            }
            if (o == -1 && (a.getWindow().isFloating() || a.getWindow().meglerIsTranslucent())) continue;
            want = o;
            break;
        }
        // (as Android's window manager holds it with auto-rotate off: megler.PhoneSettings)
        want = PhoneSettings.orientationFor(want);
        if (want == sOrientation) return;
        sOrientation = want;
        if (began != 0) android.hardware.display.DisplayManager.meglerTurnFor(began);
        Native.setOrientation(want);
    }
    /**
     * An activity run inside another, as android.app.LocalActivityManager runs one (a TabActivity's tab, an ActivityGroup's
     * child): made by the app's factory and attached as AppRunner.launch does, its group its parent, and not on the stack --
     * its group is. Null when the app has no such activity. Its lifecycle is the manager's to move.
     */
    public static Activity makeChild(Activity parent, Intent intent) throws Exception {
        Manifest.Component info = Manifest.resolve(intent);
        if (info == null) {
            android.util.Log.w("Megler", "no activity for the child " + intent);
            return null;
        }
        // (An <activity-alias> runs the activity it names, as launch does.)
        String cls = "activity-alias".equals(info.kind) && info.parentActivity != null ? info.parentActivity : info.name;
        android.util.Log.d("Megler", "child " + cls + " of " + parent.getClass().getName());
        Activity a = android.app.ActivityThread.meglerInstrumentation().newActivity(Splits.loaderOf(info), cls, intent);
        a.meglerSetParent(parent);
        a.meglerAttach(ContextImpl.forActivity(info), application(), intent, info, null, -1);
        return a;
    }
    /** The component an activity was started as: its class, or the alias it was reached through. */
    private static String startedAs(Activity a) {
        Intent i = a.getIntent();
        return i != null && i.getComponent() != null ? i.getComponent().getClassName() : a.getClass().getName();
    }
    /**
     * An activity another app asked this one for (megler_start_activity: microG's sign-in, which Play Store's AccountManager
     * asks for), from the main loop: started as Android starts an intent that names a component of this app -- if the
     * manifest has the activity and exports it, as Android requires of a component another app starts.
     */
    public static void startRequested(String request) {
        // (a request another app's process started this one for out of sight: taken up as any, the process shown or not)
        if (request != null && request.startsWith(BACKGROUND)) request = request.substring(BACKGROUND.length());
        // (not an activity, but an app's requests for its feature modules or its licence checks, in the Play Store:
        // megler.PlaySplits, megler.PlayLicensing)
        if (PlaySplits.requested(request) || PlayLicensing.requested(request) || Push.requested(request)) return;
        // (a channel another app's process made to this one: megler.Ipc; a notification of an earlier run of the app)
        if (Ipc.requested(request) || Notifications.requested(request)) return;
        Intent i = requested(request);
        if (i == null) return;
        noteRequested(request, i);
        startActivity(sApp != null ? sApp : ContextImpl.app(), i, -1, null);
    }
    /*
     * The intent of another app's request: the one it wrote for the activity when the request names its file
     * (megler.PhoneApps.asked: its action, data, type, categories, flags and extras, which Total Commander's Wi-Fi plug-in
     * has the files to send in), else the plain one for the class; null, with a line in the log, for an activity the manifest
     * does not have or does not export.
     */
    /* The activity of the manifest another app's request names ("<class>" or "<class>~<its intent's file>"), where the app
       exports it (as requested below starts it); null otherwise. Read before the request's intent is. */
    /* Whether another app's request is no activity's name but the word that an app has requests for the Play Store -- its
       feature modules (megler.PlaySplits) or its licence checks (megler.PlayLicensing). */
    /** RuntimeInit.getDefaultUserAgent: "Dalvik/2.1.0 (Linux; U; Android 14; Pixel Build/AP1A)", of the phone Build says. */
    static String defaultUserAgent() {
        StringBuilder b = new StringBuilder(64).append("Dalvik/").append(System.getProperty("java.vm.version", "2.1.0")).append(" (Linux; U; Android ");
        String release = android.os.Build.VERSION.RELEASE;
        b.append(release != null && !release.isEmpty() ? release : "1.0");
        String model = android.os.Build.MODEL;
        if ("REL".equals(android.os.Build.VERSION.CODENAME) && model != null && !model.isEmpty()) b.append("; ").append(model);
        String id = android.os.Build.ID;
        if (id != null && !id.isEmpty()) b.append(" Build/").append(id);
        return b.append(')').toString();
    }

    /** megler.h's MEGLER_BACKGROUND_PREFIX: what the shell puts before a request it started this package out of sight for. */
    static final String BACKGROUND = "megler.background:";
    /** This process was started out of sight for another app's request, and has no activity of its own (run). */
    private static volatile boolean sBackground;
    /** Whether this process was started out of sight for another app's request (megler.PlayLicensing, megler.PlaySplits). */
    public static boolean startedInBackground() { return sBackground; }

    private static boolean relayed(String request) {
        return request.startsWith(PlaySplits.MARKER) || request.startsWith(PlayLicensing.MARKER) || request.startsWith(Ipc.MARKER) || request.startsWith(Notifications.MARKER)
            || request.startsWith(Push.MARKER);
    }

    /** megler.h's MEGLER_LINK_PREFIX. */
    static final String LINK = "megler.link:";
    private static Intent viewIntent(String request) {
        android.net.Uri uri = android.net.Uri.parse(request.substring(LINK.length()));
        return new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE);
    }
    /* The first exported, enabled activity with no permission whose DEFAULT filter takes the intent, or null. */
    private static Manifest.Component linkTarget(Intent intent) {
        Manifest.read();
        java.util.ArrayList<Manifest.Component> open = new java.util.ArrayList<>();
        for (Manifest.Component c : Manifest.activities)
            if (c.exported && c.permission == null && android.content.pm.PackageManager.enabledNow(c)) open.add(c);
        return Manifest.resolveIn(open, intent, true);
    }
    /* Names the activity, so startActivity does not send the link back to Windows. Links are not logged. */
    private static Intent linkIntent(String request) {
        Intent i = viewIntent(request);
        String scheme = i.getData().getScheme();
        Manifest.Component c = linkTarget(i);
        if (c == null) {
            android.util.Log.w("Megler", "no activity of this app takes the " + scheme + ": link");
            return null;
        }
        android.util.Log.i("Megler", "a " + scheme + ": link opens " + c.name);
        sAskedInNewTask = true;
        return i.setComponent(new ComponentName(Native.packageName(), c.name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    /* A link expects no result (megler.AppResults). */
    private static void noteRequested(String request, Intent started) {
        if (!request.startsWith(LINK)) AppResults.requested(started.getComponent().getClassName());
    }
    private static Manifest.Component askedFor(String request) {
        if (request.startsWith(LINK)) return linkTarget(viewIntent(request));
        int at = request.indexOf('~');
        Manifest.Component c = Manifest.activity(at < 0 ? request : request.substring(0, at));
        return c != null && c.exported && android.content.pm.PackageManager.enabledNow(c) ? c : null;
    }
    /** This process was asked for a sign-in, and has few addresses for it (megler.SystemScreens.AddAccount, android.accounts.AccountManager). */
    static boolean signingIn() { return sSigningIn; }
    private static void noteSignIn(String request) {
        if (request == null || !request.startsWith(SystemScreens.ADD_ACCOUNT)) return;
        int addresses = Native.addressSpaceMb();
        if (addresses > 0 && addresses <= 1100) sSigningIn = true;
    }
    private static volatile boolean sSigningIn;
    private static Intent requested(String request) {
        if (request.startsWith(LINK)) return linkIntent(request);
        Object[] asked = PhoneApps.asked(request, classLoader());
        String cls = (String) asked[0];
        // (A screen of Megler's own that other apps may ask for: megler.SystemScreens.)
        if (SystemScreens.ADD_ACCOUNT.equals(cls)) {
            android.util.Log.i("Megler", "another app asked for the sign-in here");
            noteSignIn(cls);
            return ((Intent) asked[1]).setClassName(Native.packageName(), cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        // (the component the intent reached: the activity, or an <activity-alias> of it, whose android:exported is the one
        // Android looks at)
        Manifest.Component c = Manifest.activity(((Intent) asked[1]).getComponent().getClassName());
        if (c == null || !c.exported || !android.content.pm.PackageManager.enabledNow(c)) {
            android.util.Log.w("Megler", "another app asked for " + cls + ", which this app " + (c == null ? "does not have" : !c.exported ? "does not export" : "has disabled"));
            return null;
        }
        sAskedInNewTask = (((Intent) asked[1]).getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0;
        Intent i = ((Intent) asked[1]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // (what the intent is like, not what it says: its data and extras are the user's)
        Bundle extras = i.getExtras();
        android.util.Log.i("Megler", "another app asked for " + cls + (request.length() == cls.length() ? "" : " with its intent: action " + i.getAction()
            + ", type " + i.getType() + ", " + (i.getData() == null ? "no" : i.getData().getScheme() + ":") + " data, flags 0x" + Integer.toHexString(i.getFlags())
            + ", " + (extras == null ? 0 : extras.size()) + " extra(s)"));
        return i;
    }
    /** Context.startActivity: an activity of the app's own, or something the host can open (a web page, mail, the store). */
    public static void startActivity(Context from, Intent i, int request, Bundle opts) {
        i.migrateExtraStreamToClipData(from);
        if (i.getComponent() != null && SystemScreens.ADD_ACCOUNT.equals(i.getComponent().getClassName())) {
            sHandler.post(() -> {
                try { launch(SystemScreens.ADD_ACCOUNT, i, null, request, SystemScreens.component(SystemScreens.ADD_ACCOUNT)); }
                catch (Throwable t) { android.util.Log.e("Megler", "starting the sign-in's screen failed", t); }
            });
            return;
        }
        // FLAG_ACTIVITY_FORWARD_RESULT: the activity started takes this one's place as its caller's, as on Android -- its result
        // goes to whoever started this one, which gives its own up. GmsCore's UnpackingRedirectActivity starts the sign-in so,
        // and finishes.
        if ((i.getFlags() & Intent.FLAG_ACTIVITY_FORWARD_RESULT) != 0 && request < 0 && from instanceof Activity && ((Activity) from).meglerCaller() != null) {
            Activity a = (Activity) from;
            Activity caller = a.meglerCaller();
            int forwarded = a.meglerRequestCode();
            a.meglerForwardedResult();
            startActivity(caller, new Intent(i).setFlags(i.getFlags() & ~Intent.FLAG_ACTIVITY_FORWARD_RESULT), forwarded, opts);
            return;
        }
        // What it is to be looked for by, where that is not what the intent itself says (Intent.setSelector): Android's resolver goes by it alone. "Open your
        // mail" of a sign-in is one (Intent.makeMainSelectorActivity: MAIN and LAUNCHER for the phone's app of APP_EMAIL), which this app's own first screen
        // took. (What is shared goes on with its files to the sheet, which has the phone's mail app too.)
        if (i.getSelector() != null && i.getComponent() == null && !(i.getClipData() != null && (Intent.ACTION_SEND.equals(i.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())))) {
            final Intent by = new Intent(i.getSelector());
            if (i.getExtras() != null) by.putExtras(i.getExtras());
            by.addFlags(i.getFlags());
            android.content.pm.ResolveInfo ri = null;
            try { ri = from.getPackageManager().resolveActivity(by, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY); } catch (RuntimeException e) { }
            // (Only to an activity that is there: what stands for an app of the phone's own, its mail or its calculator, is known by what the selector says alone.)
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null && ri.activityInfo.name != null
                    && (Native.packageName().equals(ri.activityInfo.packageName) || PhoneApps.find(ri.activityInfo.packageName) != null)) {
                final Intent launched = new Intent(i);
                launched.setSelector(null);
                launched.setComponent(new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                startActivity(from, launched, request, opts);
                return;
            }
            startActivity(from, by, request, opts);
            return;
        }
        // An APK to install (a file manager's, a browser's download, an app store's): Megler's installer has it, as Android's
        // package installer would (megler.Installs). Asked for a result, the caller hears RESULT_OK: the APK went.
        // An app to uninstall (ACTION_DELETE of package:<name>), likewise: Megler asks the user.
        if (megler.Installs.isUninstall(i)) {
            android.util.Log.d("Megler", "startActivity " + i + " -> Megler's uninstaller");
            megler.Installs.uninstall(i.getData().getSchemeSpecificPart(), (android.content.IntentSender) null);
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            if (request >= 0 && caller != null) sHandler.post(() -> caller.meglerActivityResult(request, Activity.RESULT_OK, null));
            return;
        }
        if (megler.Installs.isInstall(i)) {
            android.util.Log.d("Megler", "startActivity " + i + " -> Megler's installer");
            megler.Installs.install(from, i);
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            if (request >= 0 && caller != null) sHandler.post(() -> caller.meglerActivityResult(request, Activity.RESULT_OK, null));
            return;
        }
        // Android's documents UI, gallery, photo picker and camera app (megler.Pickers): Windows' picker and camera, the result to
        // the caller once it is in front again. Before the app's own activities, as on Android, where these are the system's
        // (an app that takes GET_CONTENT itself, a file manager, asks the system's when it wants a file); and before Google
        // Play services', whose own photo picker an app may name.
        if (Pickers.start(from instanceof Activity ? (Activity) from : top(), i, request)) return;
        // What the app shares, as a rule from Intent.createChooser (megler.Share): "Share with", or Windows' share sheet.
        if (Share.start(from, i, request)) return;
        // Android's account chooser (AccountManager.newChooseAccountIntent), over the app.
        if (AccountPicker.start(from, i, request)) return;
        // An activity of Google Play services, which this app hosts (megler.MicroG.activity): it runs here, in GmsCore's class
        // scope and with its context, as GmsCore's services do -- its sign-in hands its screens objects of this process.
        final Manifest.Component hosted = MicroG.activity(i);
        if (hosted != null) {
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            // Its extras in GmsCore's class scope, as a Parcel between two processes makes them (megler.Processes.forLoader):
            // Spotify's SignInHubActivity (play-services-auth, the app's classes) handed GmsCore's sign-in its own
            // SignInConfiguration, which GmsCore cast to its class of that name: ClassCastException, and the sign-in never came.
            final Intent intent = Processes.forLoader(new Intent(i), MicroG.gmsLoader());
            if (intent.getComponent() == null) intent.setComponent(new ComponentName(GooglePackages.GMS, hosted.name));
            final String cls = "activity-alias".equals(hosted.kind) && hosted.parentActivity != null ? hosted.parentActivity : hosted.name;
            android.util.Log.d("Megler", "startActivity " + i + " -> Google Play services' " + cls + ", here");
            sHandler.post(() -> {
                try { launch(cls, intent, caller, request, hosted); }
                catch (Throwable t) { android.util.Log.e("Megler", "starting " + cls + " failed", t); canceledResult(caller, request); }
            });
            return;
        }
        // An activity of another app whose services run in this process already (megler.HostedApps.activity): it runs here
        // too, in that package's class scope, on its context and with its Application -- a plug-in's screen and its service
        // are one app. Total Commander starts the LAN plug-in's ConnectActivity for it ("New server"), which begins with
        // the service's static instance and saves the server where the service reads it: in the plug-in's own app (below)
        // neither is there.
        final Manifest.Component plugged = HostedApps.activity(from, i);
        if (plugged != null) {
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            final Intent intent = HostedApps.intentFor(plugged, i);
            final String cls = "activity-alias".equals(plugged.kind) && plugged.parentActivity != null ? plugged.parentActivity : plugged.name;
            android.util.Log.i("Megler", "hosted apps: " + intent.getComponent().getPackageName() + "/" + cls + " opens inside " + Native.packageName());
            sHandler.post(() -> {
                try { launch(cls, intent, caller, request, plugged); }
                catch (Throwable t) { android.util.Log.e("Megler", "hosted apps: starting " + cls + " failed", t); canceledResult(caller, request); }
            });
            return;
        }
        // An activity of another app the phone has (a launcher's tap, an app opening another): the shell starts that app
        // (megler.PhoneApps), as Android starts another app's activity in its own process. Asked for a result, the caller
        // has it when it is in front again (megler.AppResults).
        // (Android's screens of the phone's lock, also as the component PackageManager answered for them, Android's Settings':
        // Windows' sign-in options below, not Android's Settings app where the phone has it, whose lock is not Windows'.)
        String[] other = isLockScreen(i) ? null : megler.PhoneApps.target(i);
        if (other != null) {
            if (request >= 0) AppResults.await(from instanceof Activity ? (Activity) from : top(), request, other[0], other[1]);
            megler.PhoneApps.start(i);
            return;
        }
        // Android's screens about the Bluetooth radio (BluetoothAdapter.ACTION_REQUEST_ENABLE and the like): the phone's
        // Bluetooth settings, the result as the radio turns out (megler.Bluetooth.request).
        if (Bluetooth.request(from instanceof Activity ? (Activity) from : top(), i, request)) return;
        // Android's screens about NFC: the default payment service's dialog (CardEmulation.ACTION_CHANGE_DEFAULT: the phone's
        // own question), the NFC and tap-to-pay settings (megler.Nfc.request).
        if (Nfc.request(from instanceof Activity ? (Activity) from : top(), i, request)) return;
        // A text-to-speech engine's activities (TextToSpeech.Engine's ACTION_CHECK_TTS_DATA, GET_SAMPLE_TEXT, INSTALL_TTS_DATA),
        // Megler's engine's: its voices told, or Windows' speech settings shown (megler.Speech.request).
        if (Speech.request(from instanceof Activity ? (Activity) from : top(), i, request)) return;
        // A link, an address, a file of a type, for no package (megler.Resolver): the activity of this app's or of another
        // app's that takes it, as Android resolves it -- a web link to the apps approved for its domain, else to the browser
        // --, or "Open with" where several do. Nothing taking it, it goes on below as before.
        if (Resolver.start(from, i, request)) return;
        // (and a file for Windows' own apps, which an app that asks who takes it chose from the package manager's list)
        if (OpenFile.named(i) && OpenFile.is(i)) { OpenFile.open(from, i, request); return; }
        Manifest.Component c = Manifest.resolve(i);
        android.util.Log.d("Megler", "startActivity " + i + (c != null ? " -> " + c.name : " (not an activity of this app)"));
        if (c != null) {
            startOwn(from, i, request, c);
            return;
        }
        if (i.getComponent() != null && Native.packageName().equals(i.getComponent().getPackageName())) {
            Manifest.Component disabled = Manifest.resolveIn(Manifest.activities, i);
            if (disabled != null) {
                android.util.Log.w("Megler", "startActivity " + i + ": " + disabled.name + " is disabled");
                if (Native.platformApp()) { notHere(i, from instanceof Activity ? (Activity) from : top()); return; }
                throw new ActivityNotFoundException("No Activity found to handle " + i + " (disabled)");
            }
        }
        // The phone's home screen (ACTION_MAIN with CATEGORY_HOME, of no activity of the app's own): the app goes to the back, as
        // on Android when the launcher comes in front, and nothing of it finishes (moveTaskToBack's way).
        if (isHome(i)) {
            android.util.Log.d("Megler", "startActivity " + i + " -> the phone's home: the app goes to the back");
            toBack();
            return;
        }
        // An action of another app's alone, with nothing it is about (megler.Resolver.others): the clock's alarms, where the phone has Android's clock.
        if (Resolver.startOther(from, i, request)) return;
        String action = i.getAction();
        if (BrowserTab.takes(i)) { tab(from, i, request); return; }
        if ("android.intent.action.CHOOSER".equals(action)) { Intent inner = i.getParcelableExtra("android.intent.extra.INTENT"); if (inner != null) startActivity(from, inner, request, opts); return; }
        // Android's sound picker (RingtoneManager.ACTION_RINGTONE_PICKER, the system's SoundPicker): Megler's, over the app
        // (megler.RingtonePicker). WhatsApp's "Notification tone" ended the app on the ActivityNotFoundException below.
        if (RingtonePicker.start(from, i, request)) return;
        // (and its equalizer, which a music player opens from its settings)
        if (EqualizerPanel.start(from, i, request)) return;
        // A screen of Android's Settings that Megler has (megler.SystemScreens): shown on top of the app.
        final String screen = SystemScreens.screenFor(i);
        if (screen != null) {
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            final Intent intent = new Intent(i);
            android.util.Log.d("Megler", "startActivity " + i + " -> Megler's " + screen);
            sHandler.post(() -> {
                try { launch(screen, intent, caller, request, SystemScreens.component(screen)); }
                catch (Throwable t) { android.util.Log.e("Megler", "starting " + screen + " failed", t); canceledResult(caller, request); }
            });
            return;
        }
        // Android's screens of the phone's lock (LOCK_SCREENS): Windows' sign-in options; a caller that asked for a result hears
        // RESULT_CANCELED once it is in front again, as from Android's Settings' Back, and asks KeyguardManager again.
        if (isLockScreen(i)) {
            android.util.Log.d("Megler", "startActivity " + i + " -> Windows' sign-in options (ms-settings:signinoptions)");
            Native.openUrl("ms-settings:signinoptions");
            awaitWindowsPage(from instanceof Activity ? (Activity) from : top(), request);
            return;
        }
        // What an app of Windows' or its settings do (megler.WindowsApps): a letter, a call, a text message, a place, an event, a contact, the clock,
        // the pages of Android's Settings -- its location, where the phone's is switched on, its notifications, its networks -- and the storage's page of
        // what can go, Megler's own (ui/FreeSpaceScreen.cpp; report #278). A link of a scheme that nothing here knows goes on to the exception below, as
        // on Android: an app that sees it opens its page in the browser instead.
        if (WindowsApps.start(from, i, request, opts)) return;
        /* a screen of the system's (the account chooser, Settings pages, the permission dialog, the permission controller's lists of
           permissions and of apps, the certificate installer): Megler has none of them -- asked for a result, the caller hears the
           user backed out, as it would on a phone; otherwise nothing opens */
        String pkg = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
        // SystemUI's brightness dialog, which Android's Settings opens at Display > Brightness level: Megler's (megler.Brightness).
        if ("com.android.intent.action.SHOW_BRIGHTNESS_DIALOG".equals(action)) {
            final Activity over = from instanceof Activity ? (Activity) from : top();
            sHandler.post(() -> Brightness.showDialog(over));
            return;
        }
        // Which app may have what: the shell's pages, its list of the apps or one app's settings (megler:permissions, megler:permissions/<package>), where it opens such a page.
        // Settings' "App permissions" was tapped seven times on a BlackBerry Passport, and said each time that it is not here.
        if (action != null && action.startsWith("android.intent.action.MANAGE_") && PERMISSION_SCREENS.contains(action) && !Intent.ACTION_MANAGE_UNUSED_APPS.equals(action)
                && Native.shellPage("permissions")) {
            final String of = i.getStringExtra("android.intent.extra.PACKAGE_NAME");
            final String page = "megler:permissions" + (of != null && of.matches("[A-Za-z0-9_.]+") ? "/" + of : "");
            android.util.Log.d("Megler", "startActivity " + i + " -> Megler's page of what the apps may have (" + page + ")");
            Native.openUrl(page);
            awaitWindowsPage(from instanceof Activity ? (Activity) from : top(), request);
            return;
        }
        // Its question whether the app may see the screen (MediaProjectionManager): there is no showing it here, and the app hears no, as from a user who declines.
        if ("com.android.systemui".equals(pkg)) {
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            android.util.Log.i("Megler", "startActivity " + i + ": the app asks to see the screen, which it cannot here: it hears no");
            if (request >= 0 && caller != null) sHandler.post(() -> caller.meglerActivityResult(request, Activity.RESULT_CANCELED, null));
            if (caller != null) sHandler.post(() -> android.widget.Toast.makeText(caller, Words.of("Megler can't show the screen to an app"), android.widget.Toast.LENGTH_LONG).show());
            return;
        }
        boolean system = "android".equals(pkg) || "com.android.settings".equals(pkg) || "com.android.permissioncontroller".equals(pkg)
            || "com.google.android.permissioncontroller".equals(pkg) || "com.android.certinstaller".equals(pkg)
            || (action != null && (action.startsWith("android.settings.") || action.startsWith("android.provider.Settings") || PERMISSION_SCREENS.contains(action)));
        if (system) {
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            if (request >= 0 && caller != null) sHandler.post(() -> caller.meglerActivityResult(request, Activity.RESULT_CANCELED, null));
            /* (Play Store's settings have a row for the apps not used for long, and name Google's permission controller: it ended there with
               ActivityNotFoundException, on a BlackBerry Passport. Whoever tapped it is told why nothing opens.) */
            else notHere(i, caller);
            return;
        }
        // Android's own Settings expects no such exception where it opens a screen of another of the system's apps: on a phone each is
        // there. It ended here at Files received via Bluetooth (report #324), as it had at Free up space and Brightness level before
        // those were answered: one that nothing answers is said not to be here, and Settings goes on.
        if (Native.platformApp()) {
            final Activity caller = from instanceof Activity ? (Activity) from : top();
            if (request >= 0 && caller != null) sHandler.post(() -> caller.meglerActivityResult(request, Activity.RESULT_CANCELED, null));
            notHere(i, caller);
            return;
        }
        throw new ActivityNotFoundException("No Activity found to handle " + i);
    }
    /* A screen of the system's that Android's Settings asked for and Megler has not got: the user is told so. */
    private static void notHere(Intent i, Activity over) {
        android.util.Log.w("Megler", "startActivity " + i + ": a screen of the system's that is not here");
        if (over != null) sHandler.post(() -> android.widget.Toast.makeText(over, Words.of("This screen is not in Megler"), android.widget.Toast.LENGTH_LONG).show());
    }
    /** A browser's Custom Tab as a screen of the app's, on top of whoever opened it (megler.BrowserTab). */
    static void tab(Context from, Intent i, int request) {
        final Activity caller = from instanceof Activity ? (Activity) from : top();
        final Intent intent = new Intent(i);
        sHandler.post(() -> {
            try { launch(BrowserTab.NAME, intent, caller, request, SystemScreens.component(BrowserTab.NAME)); }
            catch (Throwable t) {
                android.util.Log.e("Megler", "a browser's tab was not opened", t);
                Native.openUrl(intent.getDataString());
            }
        });
    }
    /* The process of Android's phone app, where the platform's telephony stack lives (startOwn). */
    private static final String PHONE_PROCESS = "com.android.phone";
    /** An activity of the app's own, `c`, started with the intent: brought back where it is on the stack and its launch mode or
     *  the intent's flags say so, made anew otherwise (megler.Resolver starts one so too). */
    static void startOwn(Context from, Intent i, int request, Manifest.Component c) {
        final Activity caller = from instanceof Activity ? (Activity) from : top();
        /* An activity the platform runs in the phone's own process (android:process="com.android.phone": Android's Settings'
           Access Point Names, SIM card lock, radio information), beside the telephony stack it reaches there (UiccController,
           PhoneFactory). Megler has no such process -- the phone's cellular connection is Windows' -- and Settings ended on
           "UiccController.getInstance can't be called before make()". It is not started, as a screen of the system's that
           Megler has none of (below); Settings shows the way to none of them here, as on a phone without mobile data. */
        if (PHONE_PROCESS.equals(Manifest.processOf(c)) && !PHONE_PROCESS.equals(Native.packageName())) {
            android.util.Log.w("Megler", "startActivity " + i + ": " + c.name + " runs in the phone's own process (" + PHONE_PROCESS
                + "), which Megler has not: not started");
            if (request >= 0 && caller != null) sHandler.post(() -> caller.meglerActivityResult(request, Activity.RESULT_CANCELED, null));
            return;
        }
        final Intent intent = new Intent(i);
        if (intent.getComponent() == null) intent.setComponent(new ComponentName(Native.packageName(), c.name));
        // Still to come until the main loop gets to it: a process of the app's that ends meanwhile has the app started again for
        // it, as Android starts a process for an activity its task has (megler.Restarts: ProcessPhoenix starts its activity of
        // ":phoenix" and ends the main process).
        final Restarts.Pending pending = Restarts.posted(intent, c);
        sHandler.post(() -> {
            Restarts.taken(pending);
            try {
                // the activity itself, as Android compares realActivity: one started through an <activity-alias> is its target's,
                // whose launch mode is the one that counts
                String real = "activity-alias".equals(c.kind) && c.parentActivity != null ? c.parentActivity : c.name;
                Manifest.Component realInfo = real.equals(c.name) ? c : Manifest.activity(real);
                int mode = realInfo != null ? realInfo.launchMode : c.launchMode;
                /*
                 * FLAG_ACTIVITY_CLEAR_TASK with FLAG_ACTIVITY_NEW_TASK: the task begins again with this one, and all that were in it go
                 * (ActivityStarter.complyActivityFlags, Task.performClearTaskForReuse): what an app starts its main page with
                 * once its user has signed in, and its first one once they have signed out. They stayed under it here until
                 * 0.1.0.1046, and Back went back to them. (Those of the new one's affinity, which are one task on Android; each is
                 * finishing before the new one is made, which is the root then.)
                 */
                final int anew = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK;
                if ((intent.getFlags() & anew) == anew) {
                    final ArrayList<Activity> gone = new ArrayList<>();
                    for (Activity a : sStack) if (!a.isFinishing() && java.util.Objects.equals(affinity(a), c.taskAffinity)) gone.add(a);
                    for (Activity a : gone) a.meglerMarkFinished();
                    sAnotherTask = false;
                    launch(real, intent, caller, request, c);
                    for (int k = gone.size() - 1; k >= 0; k--) finishNow(gone.get(k), false);
                    return;
                }
                /*
                 * FLAG_ACTIVITY_CLEAR_TOP, or an activity of launch mode singleTask (2) or singleInstance (3): one of it
                 * already on the stack is brought back with the intent and the activities above it go, as Android does
                 * with an instance of it in its task -- the app's stack is its one task here, and taskAffinity is not
                 * looked at. Viber's RegistrationActivity (singleTask) was made anew at every start, four of it in one
                 * session (0.1.0.699), where Android gives the one there onNewIntent.
                 */
                if ((intent.getFlags() & Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0 || mode == 2 || mode == 3) {
                    // not one that is finishing, as Android passes over those: Instagram's main activity, finished in
                    // its onCreate, was started again (onRestart, onStart) and failed for the state it never made
                    for (int k = sStack.size() - 1; k >= 0; k--) if (!sStack.get(k).isFinishing() && KeptTask.nameOf(sStack.get(k)).equals(real)) {
                        Activity existing = sStack.get(k);
                        while (top() != existing) finishNow(top(), false);
                        if ((intent.getFlags() & 0x20000000 /* SINGLE_TOP */) != 0 || mode != 0) {
                            // singleTop, singleTask, singleInstance, or asked for: the intent comes to it
                            comesForward(existing, intent);
                            return;
                        }
                        // standard: it goes, and the activity is started again with this intent (below)
                        finishNow(existing, false);
                        break;
                    }
                }
                /*
                 * FLAG_ACTIVITY_REORDER_TO_FRONT: one of it that is there comes over the others, which stay under it, and is
                 * given the intent, as Android has it (ActivityStarter; Task.moveActivityToFront). Until 0.1.0.1005 a second
                 * one of it was made.
                 */
                if ((intent.getFlags() & (Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_CLEAR_TOP)) == Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) {
                    Activity there = null;
                    for (int k = sStack.size() - 1; k >= 0 && there == null; k--)
                        if (!sStack.get(k).isFinishing() && KeptTask.nameOf(sStack.get(k)).equals(real)) there = sStack.get(k);
                    if (there != null) {
                        final Activity was = top();
                        if (was == there) { there.meglerNewIntent(intent); return; }
                        if (was.isResumedMegler()) was.meglerPause();
                        sStack.remove(there);
                        sStack.add(there);
                        there = ensureConfiguration(there, TO_STARTED);
                        if (there.isFinishing()) { updateOrientation(); return; }      // (made just now, it finished in its onCreate: its own finish is next)
                        if (!there.meglerVisible()) { there.meglerRestart(); there.meglerStart(); }
                        there.meglerNewIntent(intent);
                        there.meglerResume();
                        seenUnder(there);
                        // (the one that was in front stops once this one covers it, as in launch)
                        if (!there.getWindow().isFloating() && !there.getWindow().meglerIsTranslucent()) covered(was);
                        updateOrientation();
                        return;
                    }
                }
                if ((intent.getFlags() & 0x20000000 /* SINGLE_TOP */) != 0 || mode == 1) {
                    Activity t = top();
                    // (Not one whose process is gone, or that was never made: another of it comes over it, as ActivityStarter.deliverToCurrentTopIfNeeded asks for attachedToProcess.)
                    if (t != null && !t.isFinishing() && !(t instanceof KeptTask.Page) && startedAs(t).equals(intent.getComponent().getClassName())) { t.meglerNewIntent(intent); return; }
                }
                // an <activity-alias> starts the activity it names; the intent keeps the alias as its component, as on Android
                launch("activity-alias".equals(c.kind) && c.parentActivity != null ? c.parentActivity : c.name, intent, caller, request, c);
            } catch (Processes.Ended e) {
                // Its process ended as its Application was made (megler.Processes): on Android that process crashed, the
                // activity was never made, and the one that asked for a result hears RESULT_CANCELED; the app goes on.
                android.util.Log.e("Megler", "starting " + c.name + " failed: " + e.getMessage());
                if (request >= 0 && caller != null) sHandler.post(() -> caller.meglerActivityResult(request, Activity.RESULT_CANCELED, null));
            } catch (Processes.Exited e) {
                // The activity's process called exit in its onCreate (megler.Processes.exiting), as ProcessPhoenix's activity of
                // ":phoenix" does once it has started the app again: that process ends, and the main loop goes on (Looper). Wrapped
                // in a RuntimeException, as it was, the Looper did not know it, and Aurora Store's main thread ended on it.
                throw e;
            } catch (Throwable t) {
                android.util.Log.e("Megler", "starting " + c.name + " failed", t);
                if (t instanceof RuntimeException) throw (RuntimeException) t;
                throw new RuntimeException(t);
            }
        });
    }
    /*
     * Context.startActivities: pages of a task at once, as a notification's with those that lead to it (TaskStackBuilder). The last is made; of the others none is until its user comes back to it, as
     * Context says of them: each stands in the stack meanwhile (megler.KeptTask.Page). They were started one after another until 0.1.0.1046, every one made, shown and covered by the next, and of a
     * PendingIntent's the last alone: Back from what a notification had opened closed the app where Android goes to the page above it. Still one after another where one of them is no page of the app's
     * own, or is there already and its launch mode or the intent brings that one back.
     */
    public static void startActivities(final Context from, Intent[] intents, final Bundle options) {
        if (intents == null) throw new NullPointerException("intents is null");
        final int last = intents.length - 1;
        final Manifest.Component[] of = new Manifest.Component[intents.length];
        final Intent[] each = new Intent[intents.length];
        boolean own = last > 0;
        for (int k = 0; k <= last && own; k++) {
            each[k] = new Intent(intents[k]);
            of[k] = Manifest.resolve(each[k]);
            own = of[k] != null && (each[k].getComponent() == null || Native.packageName().equals(each[k].getComponent().getPackageName())) && !PHONE_PROCESS.equals(Manifest.processOf(of[k]));
            if (own && each[k].getComponent() == null) each[k].setComponent(new ComponentName(Native.packageName(), of[k].name));
        }
        if (!own) {
            for (Intent i : intents) from.startActivity(i);
            return;
        }
        final Activity caller = from instanceof Activity ? (Activity) from : top();
        final Restarts.Pending pending = Restarts.posted(each[last], of[last]);
        sHandler.post(() -> {
            Restarts.taken(pending);
            // (A task begun again: startOwn. The first says it, as TaskStackBuilder has it.)
            final int anew = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK;
            final ArrayList<Activity> gone = new ArrayList<>();
            final boolean begins = (each[0].getFlags() & anew) == anew;
            if (begins) for (Activity a : sStack) if (!a.isFinishing() && java.util.Objects.equals(affinity(a), of[0].taskAffinity)) gone.add(a);
            for (int k = 0; k <= last; k++) if (bringsBack(each[k], of[k], gone)) {
                for (int j = 0; j <= last; j++) startOwn(from, each[j], -1, of[j]);
                return;
            }
            if (begins) sAnotherTask = false;
            for (Activity a : gone) a.meglerMarkFinished();
            for (int k = 0; k < last; k++) sStack.add(KeptTask.page(of[k], each[k]));
            final Manifest.Component c = of[last];
            try {
                final Activity a = launch("activity-alias".equals(c.kind) && c.parentActivity != null ? c.parentActivity : c.name, each[last], caller, -1, c);
                if (!sPausedByHost) seenUnder(a);
            } catch (Exception e) {
                android.util.Log.e("Megler", "starting " + c.name + " failed", e);
                throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e);
            }
            for (int k = gone.size() - 1; k >= 0; k--) finishNow(gone.get(k), false);
        });
    }
    /* Whether a start of `c` with `i` brings back one of it that is in the stack (not one of `gone`), in place of a new one: startOwn's rules. */
    private static boolean bringsBack(Intent i, Manifest.Component c, ArrayList<Activity> gone) {
        final String real = "activity-alias".equals(c.kind) && c.parentActivity != null ? c.parentActivity : c.name;
        final Manifest.Component info = Manifest.activity(real);
        if ((info != null ? info.launchMode : c.launchMode) == 0
            && (i.getFlags() & (Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) == 0) return false;
        for (Activity a : sStack) if (!a.isFinishing() && !gone.contains(a) && KeptTask.nameOf(a).equals(real)) return true;
        return false;
    }

    /** Activity.navigateUpTo: whether the page `up` names is in the stack under `a`, and so comes back in place of those over it; `a` alone finishes otherwise. */
    public static boolean navigateUpTo(final Activity a, final Intent up) {
        if (up == null) { a.finish(); return false; }
        ComponentName to = up.getComponent();
        if (to == null) {
            try {
                android.content.pm.ResolveInfo ri = a.getPackageManager().resolveActivity(up, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
                if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null && ri.activityInfo.name != null)
                    to = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
            } catch (RuntimeException e) {}
            if (to == null) { a.finish(); return false; }
        }
        Activity there = null;
        if (Native.packageName().equals(to.getPackageName()))
            for (int k = sStack.indexOf(a) - 1; k >= 0 && there == null; k--) {
                final Activity o = sStack.get(k);
                final Manifest.Component info = o.meglerInfo();
                if (o.isFinishing() || info == null) continue;
                final String real = "activity-alias".equals(info.kind) && info.parentActivity != null ? info.parentActivity : info.name;
                if (info.name.equals(to.getClassName()) || real.equals(to.getClassName())) there = o;
            }
        if (there == null) {
            a.finish();
            return false;
        }
        final Activity above = there;
        final Manifest.Component c = above.meglerInfo();
        android.util.Log.d("Megler", "up from " + a.getClass().getName() + " to " + nameOf(above));
        sHandler.post(() -> {
            final int from = sStack.indexOf(a), i = sStack.indexOf(above);
            if (i < 0 || from <= i) return;
            final ArrayList<Activity> going = new ArrayList<>(sStack.subList(i + 1, from + 1));
            final boolean top = from == sStack.size() - 1;
            for (Activity g : going) g.meglerMarkFinished();
            for (int k = going.size() - 1; k >= 0; k--) finishNow(going.get(k), false, going.get(k) == a);
            final String real = "activity-alias".equals(c.kind) && c.parentActivity != null ? c.parentActivity : c.name;
            final Manifest.Component info = Manifest.activity(real);
            // (Its launch mode, or the intent, has it take the intent itself: singleTop, singleTask, singleInstance, CLEAR_TOP with SINGLE_TOP. And where pages stay over this one, it only waits under them.)
            if (!top) {
                if (!(above instanceof KeptTask.Page)) above.meglerNewIntent(up);
            } else if ((info != null ? info.launchMode : c.launchMode) != 0 || (up.getFlags() & Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0) {
                comesForward(above, up);
            } else {
                try { launch(real, up, a, -1, c); }
                catch (Exception e) { throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e); }
                finishNow(above, false);
            }
        });
        return true;
    }
    /*
     * One that is in the stack, nothing over it any more, comes to the front and has the intent, as Android brings it back: onRestart and onStart when it was stopped, what those that were over it would
     * have answered it (canceled), onNewIntent, then onResume.
     */
    private static void comesForward(Activity existing, Intent intent) {
        final boolean up = existing.isResumedMegler();
        // (meeting the screen as it is now first: made again, the intent goes to the new one)
        if (!up) existing = ensureConfiguration(existing, TO_STARTED);
        // (Made just now from its state, it finished in its onCreate, as a first page does that finds its process new and opens the splash screen: its own finish is next.)
        if (existing.isFinishing()) { updateOrientation(); return; }
        if (!up && !existing.meglerVisible()) { existing.meglerRestart(); existing.meglerStart(); }
        if (!up) existing.meglerGiveAwaited();
        existing.meglerNewIntent(intent);
        if (!up) { existing.meglerResume(); seenUnder(existing); }
        updateOrientation();
    }
    /* The task the app's stack stands for is another app's, which opened a page of this one in it: a start of that app's without FLAG_ACTIVITY_NEW_TASK (run). */
    private static boolean sAnotherTask;
    /* Whether the intent another app asked with (requested) had FLAG_ACTIVITY_NEW_TASK of its own, before it is given one here. */
    private static boolean sAskedInNewTask;
    /** Activity.shouldUpRecreateTask: whether `a` is in another task than one of `affinity` (Task.shouldUpRecreateTaskLocked). */
    public static boolean inAnotherTask(Activity a, String affinity) { return sAnotherTask || sStack.isEmpty() || !affinity.equals(affinity(sStack.get(0))); }

    /** Activity.finish: the one below comes back (with the result when it asked for one). */
    public static void finish(Activity a) { sHandler.post(() -> finishNow(a, true, true)); }
    /** Activity.finishActivity: those `by` asked with that request, from the top (ActivityRecord.finishIfSubActivity). */
    public static void finishAsked(Activity by, int request) {
        sHandler.post(() -> {
            for (Activity a : new ArrayList<>(sStack)) if (a.meglerCaller() == by && a.meglerRequestCode() == request && !a.isFinishing()) finishNow(a, true, false);
        });
    }
    /* One the system takes off the task: whoever asked for it hears RESULT_CANCELED, whatever it had set (ActivityRecord.finishIfPossible(reason)). */
    private static void finishNow(Activity a, boolean resumeBelow) { finishNow(a, resumeBelow, false); }
    /** `a` goes; `resumeBelow`: the one below it comes to the front if it was on top; `own`: it finished itself, and its result is what it set. */
    private static void finishNow(Activity a, boolean resumeBelow, boolean own) {
        android.util.Log.d("Megler", "finish " + nameOf(a));
        int idx = sStack.indexOf(a);
        if (idx < 0) return;
        // (Finishing from here on, as Android's finishActivityLocked marks one: an activity cleared from above another brought
        // back -- FLAG_ACTIVITY_CLEAR_TOP, a singleTask one -- or the app's end says isFinishing() in its onPause and onDestroy.)
        a.meglerMarkFinished();
        boolean wasTop = idx == sStack.size() - 1;
        if (a.isResumedMegler()) a.meglerPause();
        sStack.remove(idx);
        // Whoever asked for its result has it when that one is in front (Activity.meglerAwaited): now, where it is right below, or once those over it have gone.
        final Activity callerOf = a.meglerCaller();
        final Activity asked = a.meglerRequestCode() >= 0 && callerOf != null && !callerOf.isFinishing()
                && (sStack.contains(callerOf) || (callerOf.getParent() != null && sStack.contains(callerOf.getParent()))) ? callerOf : null;
        if (asked != null) {
            final int code = own ? a.meglerResultCode() : Activity.RESULT_CANCELED;
            // The result in the asker's class scope where the activity was of another's (Google Play services' hosted here),
            // as a Parcel between two processes makes it: GmsCore's sign-in hands its own GoogleSignInAccount back to the app's
            // SignInHubActivity, which has a class of that name of its own (megler.Processes.forLoader).
            Intent data = own ? a.meglerResultData() : null;
            if (asked instanceof KeptTask.Page) ((KeptTask.Page) asked).result(a.meglerRequestCode(), code, data);
            else asked.meglerAwaited(a.meglerRequestCode(), code, data == null || a.getClass().getClassLoader() == asked.getClass().getClassLoader() ? data
                                                                                       : Processes.forLoader(data, asked.getClass().getClassLoader()));
        }
        // (One that is not made has nothing to be told: Android takes such a one off its task's list and starts no process for it.)
        Activity below = top();
        if (a instanceof KeptTask.Page) {
            // (The last of several that go together: the one below them comes to the front, where one that was seen went before it and left that to it.)
            if (wasTop && resumeBelow && !sPausedByHost && below != null && !below.isFinishing() && !below.isResumedMegler()) forward(below);
            updateOrientation();
            exitWhenLast();
            return;
        }
        AppResults.finished(a);
        // (one below that is finishing too stays down: it goes when its own finish comes)
        boolean back = wasTop && below != null && resumeBelow && !below.isFinishing();
        // (Out of sight nothing comes to the front: the one below is made, started and resumed once the app is seen again, hostPaused. It was resumed there, unseen, and what it had saved as it stopped was gone from the task that
        // is kept.)
        if (back && sPausedByHost) back = false;
        if (back) {
            a.meglerHideFinished();
            // It meets the screen as it is now as it comes back (the screen may have been turned meanwhile): made again first when
            // it must be, the result going to the one made again, as Android hands a relaunched activity its pending results.
            if (!below.isResumedMegler()) below = ensureConfiguration(below, TO_STARTED);
            updateOrientation();
            // (One made just now that finished in its onCreate is not started: its own finish is next. One in front already is paused for a result, as ActivityThread.handleSendResult.)
            if (below.isResumedMegler()) {
                if (!below.meglerAwaitedResults().isEmpty()) { below.meglerPause(); below.meglerResume(); }
            } else if (!below.isFinishing()) {
                if (!below.meglerVisible()) { below.meglerRestart(); below.meglerStart(); }
                below.meglerResume();
                seenUnder(below);
            }
            endWhenShown(a);
            return;
        }
        // (It is in front, the one that finished having been under it: told at once, as ActivityRecord.sendResult.)
        if (asked != null && asked.isResumedMegler()) sHandler.post(() -> {
            if (asked.isResumedMegler() && !asked.isFinishing() && !asked.meglerAwaitedResults().isEmpty()) { asked.meglerPause(); asked.meglerResume(); }
        });
        a.meglerStop();
        a.meglerDestroy();
        updateOrientation();
        exitWhenLast();
    }
    /**
     * The app ends with its last activity, unless one it started just before (finish(); startActivity(...)) is still to come.
     * The user's Back ends it on the main loop's next turn; a finish of the app's own waits a second for an activity it starts
     * a little after: on Android the process lives on when its last activity finishes, and QQ's splash screen finishes and
     * its router starts the sign-in screen 100 ms later, from a message of its own -- the app had ended by then (report #104).
     */
    private static long sBackAt;
    private static final long EXIT_GRACE_MS = 1000;
    private static void exitWhenLast() {
        if (!sStack.isEmpty()) return;
        Runnable exit = () -> {
            if (!sStack.isEmpty()) return;
            endPending();
            KeptTask.drop();
            if (KeptTask.gone()) Native.restartAsked("its first page");
            Native.exit();
        };
        if (SystemClock.uptimeMillis() - sBackAt < 500) sHandler.post(exit);
        else sHandler.postDelayed(exit, EXIT_GRACE_MS);
    }
    /*
     * A finished activity whose place the one below took (finishNow): hidden at once, and stopped and destroyed once the one
     * below has been drawn and the main thread has nothing left to do, as Android stops a finishing activity only when the
     * next one is visible, at its thread's idle report -- ten seconds at most. What the activity began as it finished goes
     * on until then: Pyaterochka's sign-in (an OIDC library's HandleRedirectActivity) saves the address it was sent back to
     * from a coroutine of its lifecycleScope, through DataStore, and finishes; destroyed in the same message, the coroutine
     * was cancelled before DataStore ran its edit on the main thread, nothing was saved, and the app's sign-in said "No
     * responseUri present" (package 576).
     */
    private static final ArrayList<Runnable> sEnding = new ArrayList<>();
    private static void endWhenShown(final Activity a) {
        final Runnable end = new Runnable() {
            private boolean mDone;
            @Override public void run() {
                if (mDone) return;
                mDone = true;
                sEnding.remove(this);
                sHandler.removeCallbacks(this);
                a.meglerStop();
                a.meglerDestroy();
                exitWhenLast();
            }
        };
        sEnding.add(end);
        android.view.Choreographer.getMainThreadInstance().postCallback(android.view.Choreographer.CALLBACK_COMMIT,
            () -> Looper.myQueue().addIdleHandler(() -> { end.run(); return false; }), null);
        sHandler.postDelayed(end, 10_000);
    }
    /** The finished activities not stopped yet, stopped and destroyed now: before the app ends. */
    private static void endPending() { for (Runnable r : new ArrayList<>(sEnding)) r.run(); }
    public static void finishAll() {
        // (All are finishing at once, as in finishAffinity: the app may end its process right after, and Restarts looks at what is not.)
        if (Looper.myLooper() == Looper.getMainLooper()) for (Activity a : new ArrayList<>(sStack)) a.meglerMarkFinished();
        sHandler.post(() -> {
            // (a process started in the background for another app's request has no activity to end with: it ends now)
            final boolean none = sStack.isEmpty();
            while (!sStack.isEmpty()) finishNow(top(), false);
            endPending();
            if (none && sBackground) Native.exit();
        });
    }
    /*
     * Activity.finishAffinity(), as Android's ActivityStack.finishActivityAffinityLocked: the activity and those under it of
     * its task affinity (android:taskAffinity, the package's unless the manifest names another) go, together; those it
     * started, above it, stay, and so does the first one down of another affinity, which comes back if the top went. None
     * of those going comes back on the way: all are finishing before the first goes, as Android marks each finishing at
     * once. They went one after another here, each the top in its turn, so the one under it was resumed before it went
     * too. Messenger's first-run screen finishes so on Back when it finds no home to go to (0.1.0.673): its main activity,
     * resumed for that moment, asked for the first-run screen again (Messenger looks for a pending first-run at every
     * resume) and finished; the one it asked for finished in its onCreate, as the first was not destroyed yet; and the app
     * ended.
     */
    public static void finishAffinity(Activity a) {
        /* (At once, as the system has them all when the call returns: an app's "Exit" ends its process in the next line, finishAffinity(); System.exit(0), and the app came up again on the page that was not finishing yet.) */
        a.meglerMarkFinished();
        if (Looper.myLooper() == Looper.getMainLooper()) for (Activity g : ofAffinity(a)) g.meglerMarkFinished();
        sHandler.post(() -> {
            final ArrayList<Activity> going = ofAffinity(a);
            for (Activity g : going) g.meglerMarkFinished();
            for (Activity g : going) finishNow(g, true);
        });
    }
    /* `a` and those right under it of its task affinity, the upper first; none where it is not in the stack. */
    private static ArrayList<Activity> ofAffinity(Activity a) {
        final ArrayList<Activity> going = new ArrayList<>();
        final String affinity = affinity(a);
        for (int k = sStack.indexOf(a); k >= 0 && java.util.Objects.equals(affinity(sStack.get(k)), affinity); k--) going.add(sStack.get(k));
        return going;
    }
    /** An activity's task affinity: its manifest's (megler.Manifest.Component.taskAffinity); the package's for one with none. */
    static String affinity(Activity a) {
        Manifest.Component c = a.meglerInfo();
        return c != null ? c.taskAffinity : Manifest.packageName;
    }
    /*
     * Activity.recreate, as Android does it: the same component made again (its manifest's, not the class the app's component
     * factory made of it) with the same intent, given the state the old one saved after it stopped. It made the old one's
     * class again with no state: Facebook's factory makes its splash screen's class for its main activity until the app is
     * ready and then recreates that activity to have the real one made -- and got its splash screen again, for good.
     */
    public static void recreate(Activity a) {
        sHandler.post(() -> {
            if (!sStack.contains(a) || a.isFinishing()) return;
            // One started through an <activity-alias> is its target made again, the intent keeping the alias, as on Android: Play
            // Store's main activity, recreated for new server flags, was looked for as the class com.android.vending.AssetBrowserActivity,
            // its launcher's alias, and the app ended on a ClassNotFoundException (package 570). (relaunch takes the target.)
            android.util.Log.d("Megler", "recreate " + a.getClass().getName() + " as " + a.getComponentName().getClassName());
            relaunch(a, 0, a.isResumedMegler() ? TO_RESUMED : a.meglerStarted() ? TO_PAUSED : TO_STOPPED);
        });
    }

    // ---- input from Megler
    /** events: [n, then n x (phase, id, xbits, ybits), optional n x (timeLow, timeHigh)] -- phase 0 down, 1 move, 2 up, 3 cancel; 4 key (id = code, x = down in bit 0 and the device + 1 above bit 8, y the meta state: key below); 5 back; 6 host pause (id 1) / resume (0); 7 text waiting; 8 insets changed; 9 web view events waiting; 10 the phone's messages and calls; 11 the surface resized or turned (megler.Screen); 12 the phone's picker or camera answered request `id` (megler.Pickers); 13 memory runs short (id the onTrimMemory level, 0 none new; x 1 for onLowMemory); 14 a mouse (mouse below); 15 the shell's input devices changed (InputDevice); 16 game controller `id`'s axes changed (joystick below); 17 every window drawn again whole (megler_redraw) */
    private static boolean deliver(int[] ev) {
        int n = ev[0];
        // Whether anything but moves was there -- a finger's, the mouse's and its wheel's, a stick's: Looper.deliverInput.
        boolean more = false;
        for (int k = 0; k < n; k++) {
            int phase = ev[1 + 4 * k], id = ev[2 + 4 * k];
            if (phase != 1 && phase != 16 && (phase != 14 || (id & 15) == 4)) more = true;
            float x = Float.intBitsToFloat(ev[3 + 4 * k]), y = Float.intBitsToFloat(ev[4 + 4 * k]);
            try {
                ViewRoot.imeKeysNow();
                // Anything but a finger: the moves kept before it go out first (moveBatched).
                if (phase >= 4) movesDispatched();
                if (phase == 5) { back(id); continue; }
                if (phase == 6) { hostPause(id != 0); continue; }
                if (phase == 7) { InputMethods.deliverPending(); continue; }
                if (phase == 8) { applyInsets(); continue; }
                if (phase == 9) { Web.deliver(); continue; }
                if (phase == 10) { Phone.deliver(); continue; }
                if (phase == 11) { Screen.changed(); continue; }
                if (phase == 12) { Pickers.answered(id); continue; }
                if (phase == 13) { memoryShort(id, ev[3 + 4 * k] != 0); continue; }
                if (phase == 14) { PhoneSettings.input(); mouse(id, x, y); continue; }
                if (phase == 15) { android.view.InputDevice.meglerDevicesChanged(); continue; }
                if (phase == 16) { PhoneSettings.input(); joystick(id); continue; }
                if (phase == 17) { ViewRoot.redrawEverything("the shell asked"); continue; }
                if (phase == 18) { Notifications.deliver(); continue; }
                if (phase == 4) {
                    PhoneSettings.input();
                    key(id, ev[3 + 4 * k], ev[4 + 4 * k]);
                    continue;
                }
                // Use the arrival time, even when several events were queued
                // during a slow frame. VelocityTracker needs the real spacing.
                int time = 1 + 4 * n + 2 * k;
                long eventTime = ev.length >= 1 + 6 * n
                        ? ((long) ev[time + 1] << 32) | (ev[time] & 0xffffffffL)
                        : SystemClock.uptimeMillis();
                // (a touch: Sleep's timeout starts again, megler.PhoneSettings)
                PhoneSettings.input();
                touch(phase, id, x, y, eventTime);
            } catch (RuntimeException e) {
                android.util.Log.e("Megler", "input threw", e);
                throw e;
            }
        }
        return more;
    }
    /*
     * A mouse over the window, from the shell (megler_mouse), in screen pixels: id's low four bits what it did -- 0 moved with
     * no button down, 1 left the window, 2 its wheel turned, 3 its wheel turned sideways -- and the rest the wheel's notches
     * in thousandths. As Android has a mouse: ACTION_HOVER_ENTER, ACTION_HOVER_MOVE and ACTION_HOVER_EXIT, and ACTION_SCROLL
     * with AXIS_VSCROLL or AXIS_HSCROLL, of SOURCE_MOUSE, to the window (dispatchGenericMotionEvent), the view under the
     * pointer first. A press and a drag come as a finger's, as before.
     */
    private static boolean sHovering;
    /* The mouse's buttons held (MotionEvent.BUTTON_*), when they went down, where it was last; the keyboard's meta state of the last key. */
    private static int sButtons, sKeyboardMeta;
    private static long sMouseDownTime;
    private static float sMouseX, sMouseY;
    private static void mouse(int id, float x, float y) {
        int what = id & 15;
        float amount = (id >> 4) / 1000f;
        if (what == 4) { mouseButtons(Math.round(amount), x, y); return; }
        if (what == 2 || what == 3) {
            ViewRoot.dispatchGeneric(MotionEvent.meglerMouse(MotionEvent.ACTION_SCROLL, x, y, sButtons, 0, sKeyboardMeta, what == 2 ? amount : 0f,
                                                             what == 3 ? amount : 0f));
            return;
        }
        if (what == 1) {
            if (sHovering) ViewRoot.dispatchGeneric(MotionEvent.meglerMouse(MotionEvent.ACTION_HOVER_EXIT, x, y, 0, 0, sKeyboardMeta, 0f, 0f));
            sHovering = false;
            return;
        }
        if (what != 0) return;
        hover(x, y);
    }
    private static void hover(float x, float y) {
        sMouseX = x; sMouseY = y;
        if (!sHovering) ViewRoot.dispatchGeneric(MotionEvent.meglerMouse(MotionEvent.ACTION_HOVER_ENTER, x, y, sButtons, 0, sKeyboardMeta, 0f, 0f));
        sHovering = true;
        ViewRoot.dispatchGeneric(MotionEvent.meglerMouse(MotionEvent.ACTION_HOVER_MOVE, x, y, sButtons, 0, sKeyboardMeta, 0f, 0f));
        pointerAgain();
    }
    /* The shape of the mouse's pointer where it is now, hovering or held down (ViewRoot.pointerMoved). */
    static void pointerAgain() {
        if (!sHovering && (sButtons & POINTER_BUTTONS) == 0) return;
        final MotionEvent e = MotionEvent.meglerMouse(sHovering ? MotionEvent.ACTION_HOVER_MOVE : MotionEvent.ACTION_MOVE, sMouseX, sMouseY, sButtons, 0, sKeyboardMeta, 0f, 0f);
        ViewRoot.pointerMoved(e);
        e.recycle();
    }
    /*
     * The mouse's buttons are `buttons` now (MEGLER_MOUSE_BUTTONS), at (x, y), as Android's CursorInputMapper and InputDispatcher
     * make a mouse's presses: each button released ACTION_BUTTON_RELEASE; the first of the primary, secondary and tertiary
     * down ACTION_HOVER_EXIT and ACTION_DOWN, the last up ACTION_UP and hovering again, the same held a drag (ACTION_MOVE,
     * batched as a finger's); each button pressed ACTION_BUTTON_PRESS -- every one of SOURCE_MOUSE and TOOL_TYPE_MOUSE, with
     * the buttons held and the keyboard's meta state. Back and Forward are also KEYCODE_BACK (the app's Back, as the phone's)
     * and KEYCODE_FORWARD. With the flag mouse-as-touch the primary button is a finger, as it was until 0.1.0.884.
     */
    private static final int POINTER_BUTTONS = MotionEvent.BUTTON_PRIMARY | MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY;
    private static Boolean sMouseAsTouch;
    private static void mouseButtons(int buttons, float x, float y) {
        if (sMouseAsTouch == null) sMouseAsTouch = Native.flag("mouse-as-touch");
        int was = sButtons;
        sMouseX = x; sMouseY = y;
        if (sMouseAsTouch) {
            long now = SystemClock.uptimeMillis();
            boolean down = (buttons & MotionEvent.BUTTON_PRIMARY) != 0, wasDown = (was & MotionEvent.BUTTON_PRIMARY) != 0;
            sButtons = buttons;
            if (down && !wasDown) { mouse(1, x, y); touch(0, MOUSE_FINGER, x, y, now); }
            else if (down) touch(1, MOUSE_FINGER, x, y, now);
            else if (wasDown) touch(2, MOUSE_FINGER, x, y, now);
            return;
        }
        boolean wasDown = (was & POINTER_BUTTONS) != 0, down = (buttons & POINTER_BUTTONS) != 0;
        if (buttons == was) {
            if (down) mouseMoveBatched(x, y);
            else hover(x, y);
            return;
        }
        movesDispatched();
        int state = was, meta = sKeyboardMeta;
        for (int b = 1; b <= MotionEvent.BUTTON_FORWARD; b <<= 1) {
            if ((was & b) == 0 || (buttons & b) != 0) continue;
            state &= ~b;
            ViewRoot.dispatchGeneric(MotionEvent.meglerMouseAt(sMouseDownTime, MotionEvent.ACTION_BUTTON_RELEASE, x, y, state, b, meta, 0f, 0f));
        }
        if (down && !wasDown) {
            if (sHovering) ViewRoot.dispatchGeneric(MotionEvent.meglerMouse(MotionEvent.ACTION_HOVER_EXIT, x, y, was, 0, meta, 0f, 0f));
            sHovering = false;
            sMouseDownTime = SystemClock.uptimeMillis();
            ViewRoot.dispatchTouch(MotionEvent.meglerMouseAt(sMouseDownTime, MotionEvent.ACTION_DOWN, x, y, buttons, 0, meta, 0f, 0f));
        } else if (!down && wasDown) {
            ViewRoot.dispatchTouch(MotionEvent.meglerMouseAt(sMouseDownTime, MotionEvent.ACTION_UP, x, y, buttons, 0, meta, 0f, 0f));
        } else if (down) {
            ViewRoot.dispatchTouch(MotionEvent.meglerMouseAt(sMouseDownTime, MotionEvent.ACTION_MOVE, x, y, buttons, 0, meta, 0f, 0f));
        }
        for (int b = 1; b <= MotionEvent.BUTTON_FORWARD; b <<= 1) {
            if ((buttons & b) == 0 || (was & b) != 0) continue;
            state |= b;
            ViewRoot.dispatchGeneric(MotionEvent.meglerMouseAt(down ? sMouseDownTime : 0, MotionEvent.ACTION_BUTTON_PRESS, x, y, state, b, meta, 0f, 0f));
        }
        sButtons = buttons;
        if (!down && wasDown) hover(x, y);
        else pointerAgain();
        // The buttons Back and Forward are those keys too, as Android's mouse has them (CursorInputMapper's synthesizeButtonKeys).
        int pressed = buttons & ~was, released = was & ~buttons;
        if ((released & MotionEvent.BUTTON_BACK) != 0) back(0);
        if ((pressed & MotionEvent.BUTTON_FORWARD) != 0) key(KeyEvent.KEYCODE_FORWARD, 1 | ((MOUSE_DEVICE + 1) << 8), meta);
        if ((released & MotionEvent.BUTTON_FORWARD) != 0) key(KeyEvent.KEYCODE_FORWARD, (MOUSE_DEVICE + 1) << 8, meta);
    }
    /* The pointer id a mouse's press has as a finger (mouse-as-touch), and the mouse's device id (megler.h, MEGLER_DEVICE_ID_MOUSE). */
    private static final int MOUSE_FINGER = 9, MOUSE_DEVICE = 3;
    /* A drag of the mouse, batched as a finger's move is (moveBatched), the samples its history. */
    private static void mouseMoveBatched(float x, float y) {
        long now = SystemClock.uptimeMillis();
        if (sMoves != null && sMoves.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            sMoves.meglerAddSample(now, new float[] { x }, new float[] { y });
        } else {
            movesDispatched();
            sMoves = MotionEvent.meglerMouseAt(sMouseDownTime, MotionEvent.ACTION_MOVE, x, y, sButtons, 0, sKeyboardMeta, 0f, 0f);
        }
        if (!sMovesAsked) {
            sMovesAsked = true;
            android.view.Choreographer.getMainThreadInstance().postCallback(android.view.Choreographer.CALLBACK_INPUT, sMovesAtFrame, null);
        }
    }

    /*
     * A key (EV_KEY): `code` from device `xbits >> 8` minus one (the virtual keyboard's, -1, for megler_key's), down in bit 0,
     * with the meta state `meta`; as Android's InputReader and InputDispatcher make one: the keys held are counted, so that a
     * down while the key is down is its repeat (getRepeatCount, FLAG_LONG_PRESS at the first, the first down's time its down
     * time), FLAG_FROM_SYSTEM, the device's source (a game controller's buttons SOURCE_GAMEPAD and a keyboard's). A media key is
     * the active media session's; any other the window's, and a game controller's left unhandled falls back as Generic.kcm says.
     */
    private static final java.util.HashMap<Integer, long[]> sKeysDown = new java.util.HashMap<>();
    private static final java.util.HashMap<Integer, Integer> sFallbacks = new java.util.HashMap<>();
    private static void key(int code, int xbits, int meta) {
        boolean down = (xbits & 1) != 0;
        int device = (xbits >>> 8) - 1;
        if (device >= 0 && !android.view.InputDevice.meglerHas(device)) device = -1;
        android.view.InputDevice dev = android.view.InputDevice.getDevice(device);
        boolean gamepad = dev != null && dev.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD);
        int source = gamepad ? android.view.InputDevice.SOURCE_GAMEPAD | android.view.InputDevice.SOURCE_KEYBOARD : android.view.InputDevice.SOURCE_KEYBOARD;
        if (!gamepad) sKeyboardMeta = meta;
        long t = SystemClock.uptimeMillis();
        int held = (device << 16) ^ code;
        long[] was = sKeysDown.get(held);
        int repeat = 0, flags = KeyEvent.FLAG_FROM_SYSTEM;
        long downTime = t;
        if (down) {
            if (was != null) { repeat = (int) ++was[1]; downTime = was[0]; if (repeat == 1) flags |= KeyEvent.FLAG_LONG_PRESS; }
            else sKeysDown.put(held, new long[] { t, 0 });
        } else {
            if (was != null) downTime = was[0];
            sKeysDown.remove(held);
        }
        KeyEvent ke = new KeyEvent(downTime, t, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, code, repeat, meta, device, 0, flags, source);
        // A media key (the phone's media controls send them) is the active media session's, as on Android;
        // with none, it is the window's like any other key.
        if (android.media.session.MediaSession.meglerMediaKey(ke)) return;
        if (InputMethods.key(ke)) return;
        boolean handled = ViewRootDispatch.key(ke);
        if (gamepad) fallback(ke, handled);
    }
    /*
     * A game controller's button the app did not take, its fallback key instead, as Android's InputDispatcher asks the key map
     * (Generic.kcm: A, C, X, Z and Start the D-pad's centre, B and Y Back, Select and Mode Menu) and sends it with
     * FLAG_FALLBACK, down and up; Back as the phone's Back (back). Its up goes as the fallback's up, whatever the app does with it.
     */
    private static void fallback(KeyEvent e, boolean handled) {
        int held = (e.getDeviceId() << 16) ^ e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (handled || e.getRepeatCount() != 0 && !sFallbacks.containsKey(held)) return;
            int to;
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_BUTTON_C: case KeyEvent.KEYCODE_BUTTON_X: case KeyEvent.KEYCODE_BUTTON_Z:
                case KeyEvent.KEYCODE_BUTTON_START: to = KeyEvent.KEYCODE_DPAD_CENTER; break;
                case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_BUTTON_Y: to = KeyEvent.KEYCODE_BACK; break;
                case KeyEvent.KEYCODE_BUTTON_SELECT: case KeyEvent.KEYCODE_BUTTON_MODE: to = KeyEvent.KEYCODE_MENU; break;
                default: return;
            }
            sFallbacks.put(held, to);
            if (to != KeyEvent.KEYCODE_BACK) ViewRootDispatch.key(fallbackOf(e, to));
            return;
        }
        Integer to = sFallbacks.remove(held);
        if (to == null) return;
        if (to == KeyEvent.KEYCODE_BACK) back(0);
        else ViewRootDispatch.key(fallbackOf(e, to));
    }
    private static KeyEvent fallbackOf(KeyEvent e, int code) {
        return new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), code, e.getRepeatCount(), e.getMetaState(), e.getDeviceId(), 0,
                            e.getFlags() | KeyEvent.FLAG_FALLBACK, e.getSource());
    }

    /*
     * A game controller's sticks, triggers and hat (EV_JOY), as they are now (Native.gamepadAxes, megler.h's MEGLER_AXIS_*
     * order): ACTION_MOVE of SOURCE_JOYSTICK to the focused window, as Android sends a gamepad's axes -- each trigger as
     * AXIS_LTRIGGER and AXIS_BRAKE, AXIS_RTRIGGER and AXIS_GAS, as Android's key layouts give both. One the app leaves
     * unhandled moves as the D-pad's keys, the hat first, then the left stick past half way, as ViewRootImpl's
     * SyntheticJoystickHandler makes them.
     */
    private static final int[] JOY_AXES = { MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, MotionEvent.AXIS_LTRIGGER,
        MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS };
    private static final java.util.HashMap<Integer, int[]> sJoyDirections = new java.util.HashMap<>();
    private static void joystick(int device) {
        float[] a = Native.gamepadAxes(device);
        if (a == null || a.length < 8 || !android.view.InputDevice.meglerHas(device)) return;
        float[] v = { a[0], a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[4], a[5] };
        MotionEvent e = MotionEvent.meglerJoystick(device, JOY_AXES, v, v.length);
        boolean handled = ViewRoot.dispatchGeneric(e);
        int[] dir = sJoyDirections.get(device);
        if (dir == null) sJoyDirections.put(device, dir = new int[2]);
        int dx = handled ? 0 : direction(a[6]), dy = handled ? 0 : direction(a[7]);
        if (!handled && dx == 0) dx = direction(a[0]);
        if (!handled && dy == 0) dy = direction(a[1]);
        dir[0] = synthDpad(device, dir[0], dx, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT);
        dir[1] = synthDpad(device, dir[1], dy, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN);
    }
    private static int direction(float v) { return v >= 0.5f ? 1 : v <= -0.5f ? -1 : 0; }
    private static int synthDpad(int device, int was, int now, int negative, int positive) {
        if (was == now) return now;
        long t = SystemClock.uptimeMillis();
        int source = android.view.InputDevice.SOURCE_DPAD;
        if (was != 0) ViewRootDispatch.key(new KeyEvent(t, t, KeyEvent.ACTION_UP, was < 0 ? negative : positive, 0, 0, device, 0, KeyEvent.FLAG_FALLBACK, source));
        if (now != 0) ViewRootDispatch.key(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, now < 0 ? negative : positive, 0, 0, device, 0, KeyEvent.FLAG_FALLBACK, source));
        return now;
    }
    /** The screen's notch / home indicator areas and the keyboard, from the host. */
    private static void applyInsets() {
        int[] in = Native.insets();
        if (in == null || in.length < 4) return;
        ViewRoot.setInsets(in[0], in[1], in[2], in[3]);
        if (in.length > 4) ViewRoot.setImeHeight(in[4]);
    }
    /*
     * The shell's Back, numbered (megler_back; 0 for megler_key's), through the top window and its activity, and then what
     * the app did with it, which the shell waits for: went to the back (moveTaskToBack below, during it), ended its last
     * activity, changed what it shows (a frame asked for meanwhile: a page or a dialog went), or none of these yet -- a React
     * Native or Flutter app's Back goes on to JavaScript or Dart, which may send it to the back a little later.
     */
    private static boolean sBackLeaves;
    private static void back(int seq) {
        sBackAt = SystemClock.uptimeMillis();
        int frames = ViewRoot.frameRequests();
        sBackLeaves = false;
        try {
            ViewRoot r = ViewRoot.keyWindow();
            Activity a = top();
            if (r != null && a != null && r.getView() == a.getWindow().peekDecorView()) { a.meglerBack(); return; }
            long t = SystemClock.uptimeMillis();
            boolean h = ViewRoot.dispatchKey(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0));
            h |= ViewRoot.dispatchKey(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0));
            if (!h && a != null) a.meglerBack();
        } finally {
            Native.backDone(seq, sBackLeaves ? 2 : sStack.isEmpty() ? 3 : ViewRoot.frameRequests() != frames ? 0 : 1);
            sBackLeaves = false;
        }
    }
    /*
     * The app's task to the back (Activity.moveTaskToBack, and Android 12's Back on a task's root activity): nothing finishes,
     * as after Home on Android. Only the system can take the window away, as its answer to the phone's Back key: a Back being
     * answered says so (back above), and one asked for at another time makes the shell's next Back the system's
     * (Native.toBack). The activities are stopped when the window is hidden (hostPause) and started again when it comes back.
     * This ended the app before: Discord and TikTok Lite went with the user's Back on their first screen, and opening them
     * again was a cold start (package 669).
     */
    public static boolean moveTaskToBack(Activity a, boolean nonRoot) {
        if (!nonRoot && !isRoot(a)) return false;
        toBack();
        return true;
    }
    /* The app to the back: said to the Back being answered (back), or making the shell's next Back the system's. */
    private static void toBack() {
        sBackLeaves = true;
        Native.toBack();
    }
    /*
     * An intent for the phone's home screen: ACTION_MAIN with CATEGORY_HOME, as an app sends itself home -- Facebook's Back on
     * Facebook Lite's sign-in screen and on Messenger's first-run screen (NeueNuxActivity) does, through its launcher of
     * activities of another signature than its own (DifferentKeyIntentScope). The phone's home here is Windows' Start, whose
     * coming in front is the app going to the back. There was none: the intent found the app's own launcher activity (a
     * filter's categories were not looked at), Facebook removed that one as its own, found nothing else ("No matching
     * different-signature components"), and went on as without a home: Facebook Lite ended its process (status 0) at its
     * sign-in screen's Back, and Messenger finished its first-run screen, whose main activity below finished as well, and the
     * app ended (0.1.0.673, the user's logs of 2026-11-08).
     */
    static boolean isHome(Intent i) {
        return Intent.ACTION_MAIN.equals(i.getAction()) && i.hasCategory(Intent.CATEGORY_HOME);
    }
    /**
     * That home for the package manager's lists, null for another intent: every phone has one, and apps read the answer without a check. Zalo asks whose it is each time the count on its icon
     * changes, and each time it was a NullPointerException, "read from field ResolveInfo.activityInfo" of none (a BlackBerry Passport's log, 2026-12-28). As Android answers where none of several is
     * the user's choice yet: its own window that asks -- no launcher, so no count on an icon is tried.
     */
    public static android.content.pm.ResolveInfo homeResolveInfo(Intent i) {
        final String of = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
        if (!isHome(i) || of != null && !"android".equals(of)) return null;
        final android.content.pm.ResolveInfo r = OpenFile.resolveInfo();
        r.nonLocalizedLabel = r.activityInfo.nonLocalizedLabel = r.activityInfo.applicationInfo.nonLocalizedLabel = "Android System";
        return r;
    }
    /** One activity waiting for Windows' own page it opened for a result. */
    private static final class WindowsWait {
        Activity caller;
        final int request;
        Runnable timer;
        WindowsWait(Activity a, int r) { caller = a; request = r; }
    }
    private static final ArrayList<WindowsWait> sWindowsWaits = new ArrayList<>();
    /** Who waits for such a page, and by which request (megler.KeptTask). */
    static void windowsPageAskedBy(java.util.function.BiConsumer<Activity, Integer> to) {
        ArrayList<WindowsWait> list;
        synchronized (sWindowsWaits) { list = new ArrayList<>(sWindowsWaits); }
        for (WindowsWait w : list) if (w.request >= 0) to.accept(w.caller, w.request);
    }
    static void awaitWindowsPage(Activity caller, int request) {
        if (request < 0 || caller == null) return;
        final WindowsWait w = new WindowsWait(caller, request);
        synchronized (sWindowsWaits) { sWindowsWaits.add(w); }
        w.timer = () -> {
            if (pausedByHost()) return;
            boolean fire;
            synchronized (sWindowsWaits) { fire = sWindowsWaits.remove(w); }
            if (fire) windowsSettingsBack(w);
        };
        sHandler.postDelayed(w.timer, 5000);
    }
    /** Whether the shell's window is hidden now (hostPause): what comes for the app waits for it to be in front again (megler.Pickers). */
    static boolean pausedByHost() { return sPausedByHost; }
    /** How often it was hidden so far. */
    static int hides() { return sHides; }
    /**
     * The answer of Windows' location settings to an activity that opened them for a result: RESULT_CANCELED, as Android's
     * Settings answers its Back, when the app is in front again (hostPause) -- or after five seconds when the page never hid
     * the app (the wait's own timer), so that the caller is not left waiting.
     */
    private static void windowsSettingsBack() {
        ArrayList<WindowsWait> list;
        synchronized (sWindowsWaits) { list = new ArrayList<>(sWindowsWaits); sWindowsWaits.clear(); }
        for (WindowsWait w : list) {
            if (w.timer != null) sHandler.removeCallbacks(w.timer);
            windowsSettingsBack(w);
        }
    }
    private static void windowsSettingsBack(WindowsWait w) {
        final Activity caller = currentActivity(w.caller);
        if (caller == null || caller.isFinishing() || caller.isDestroyed()) return;
        caller.meglerActivityResult(w.request, Activity.RESULT_CANCELED, null);
    }
    private static void canceledResult(Activity caller, int request) {
        if (request < 0 || caller == null) return;
        final Activity c = currentActivity(caller);
        if (c != null && !c.isFinishing() && !c.isDestroyed()) c.meglerActivityResult(request, Activity.RESULT_CANCELED, null);
    }
    /** The activities the host's hidden window stopped (hostPause), in the stack's order: started again as it comes back. */
    private static final ArrayList<Activity> sStoppedByHost = new ArrayList<>();
    /*
     * As Android's ActivityThread is told once no window of the process's is seen (ActivityManager's TRIM_MEMORY_UI_HIDDEN,
     * after the activities stopped): the activities, the services that run and the Application -- and through it the
     * callbacks registered with it -- are asked to let go of what only their UI needed. Glide clears its memory cache of
     * images there. It was never told, and a minimized app, which the shell keeps running (Settings, In the Background),
     * kept every cache it had. An exception of an app's there is logged, not the end of the app it would be on Android.
     */
    private static void trimMemory(int level, String why) {
        ArrayList<ComponentCallbacks2> to = memoryCallbacks();
        android.util.Log.i("Megler", why + ": onTrimMemory(" + level + ") to " + to.size() + " component(s)");
        for (ComponentCallbacks2 c : to) {
            try {
                c.onTrimMemory(level);
            } catch (RuntimeException e) {
                android.util.Log.w("Megler", "onTrimMemory of " + c.getClass().getName(), e);
            }
        }
    }
    /** The activities, the services that run and the Applications (the app's, and those of its other processes, megler.Processes). */
    private static ArrayList<ComponentCallbacks2> memoryCallbacks() {
        ArrayList<ComponentCallbacks2> to = new ArrayList<>();
        for (Activity a : sStack) if (!(a instanceof KeptTask.Page)) to.add(a);
        to.addAll(Services.running());
        if (application() != null) to.add(application());
        to.addAll(Processes.applications());
        return to;
    }
    /*
     * Memory running short, as the core measures it (drivers/mg_java.c, memory_look: the addresses free in a 32-bit process,
     * the use against the phone's limit for the app): told as Android's ActivityManager tells a process whose memory runs low
     * -- onTrimMemory(TRIM_MEMORY_RUNNING_MODERATE, _LOW, _CRITICAL) as the level rises (0: no new level) -- and, at the
     * critical level, onLowMemory, after which ActivityThread (handleLowMemory) collects the heap (here on the runtime's own
     * thread for that: the main thread stood 0.5 to 2 s in it, just as the app was short of everything). An app out of sight is told
     * what Android tells such a one: TRIM_MEMORY_BACKGROUND, _MODERATE, _COMPLETE (40, 60, 80), at which image caches go whole
     * that a RUNNING level only makes smaller (Glide's, Fresco's). Chromium's WebView answers
     * them with its memory pressure: V8 collects and gives its pages back, Blink's and Skia's caches go. An exception of an
     * app's there is logged, not the end of the app it would be on Android.
     */
    private static void memoryShort(int level, boolean low) {
        if (level > 0) trimMemory(level, "memory runs short");
        if (!low) return;
        ArrayList<ComponentCallbacks2> to = memoryCallbacks();
        android.util.Log.i("Megler", "memory runs short: onLowMemory to " + to.size() + " component(s), then a collection");
        for (ComponentCallbacks2 c : to) {
            try {
                c.onLowMemory();
            } catch (RuntimeException e) {
                android.util.Log.w("Megler", "onLowMemory of " + c.getClass().getName(), e);
            }
        }
        try {
            dalvik.system.VMRuntime.getRuntime().requestConcurrentGC();
        } catch (Throwable e) {
            // (Megler's own runtime has none such. Not here then: Runtime.gc returns when the collection has ended, and Reddit's
            // main thread stood in it for 1 to 5 s each time on an iPad 2, once a minute while the addresses stayed short.)
            Thread collection = new Thread("low memory") {
                @Override public void run() { Runtime.getRuntime().gc(); }
            };
            collection.setDaemon(true);
            try {
                collection.start();
            } catch (OutOfMemoryError none) {
                // (No room for a thread's stack: the runtime collects by itself as it needs to. It ended Reddit here.)
                android.util.Log.w("Megler", "no thread for the collection: " + none.getMessage());
            }
        }
    }
    /*
     * The heap of an app nobody has seen for five seconds is collected, on the runtime's own thread for that, as Android's
     * runtime does five seconds after ActivityManager says that a process is no longer perceived (VMRuntime.updateProcessState):
     * what its UI had is garbage by then, and nothing an app does out of sight makes enough for a collection to come by itself.
     * Facebook Lite kept 33 MB of it out of sight on a Passport, of 76, until the phone had none left (BlackBerry 10, 0.1.0.78).
     */
    private static final Runnable sCollectHidden = () -> {
        if (!sPausedByHost) return;
        try {
            dalvik.system.VMRuntime.getRuntime().requestConcurrentGC();
        } catch (Throwable e) {
            // (A runtime without it, Megler's own: its collector has rules of its own.)
            android.util.Log.i("Megler", "out of sight for five seconds: no collection asked for (" + e + ")");
        }
    };
    private static void hostPause(boolean pause) {
        if (pause == sPausedByHost) return;
        hostPaused(pause);
        if (!pause) ViewRoot.hostFocused(true);
    }
    private static void hostPaused(boolean pause) {
        if (pause) sHides++;
        sPausedByHost = pause;
        // (Before anything the app asks from here on: it is in front, or no longer.)
        Importance.changed();
        // (The other packages' processes this app speaks to run on with it: megler.Ipc.keep.)
        if (!pause) Ipc.keepNow(true);
        // Nothing laid out or drawn while the host's window is hidden, as Android draws no stopped app's windows.
        ViewRoot.hostHidden(pause);
        // (and the jobs that wait for a phone nobody uses count from here, or stop)
        android.app.job.JobScheduler.Impl.outOfSight(pause);
        // (and a request to turn the Bluetooth radio on that showed the phone's settings: the radio as it is now)
        if (!pause) Bluetooth.resumed();
        // and what the shell said of the permission groups is asked again: the user may have changed Windows' settings meanwhile
        if (!pause) { Permissions.forget(); Accounts.again(); }
        // and the apps' look (the night mode, the font size) as another app or the phone's theme may have changed it: the activities come back to it
        if (!pause) Look.check();
        // and the phone's own settings another process changed meanwhile (auto-rotate)
        if (!pause) PhoneSettings.check();
        // and Google's (GServices), which another app's check-in may have changed
        if (!pause) Gsf.check();
        Activity a = top();
        if (pause) {
            if (a != null && a.isResumedMegler()) a.meglerPause();
            ViewRoot.hostFocused(false);
            /*
             * The host pauses the app only when its window is hidden whole (minimized, the screen off, the app suspended), and
             * the activities still started stop then, as Android stops those no one sees; Compose's recomposer stops its frame
             * clock at ON_STOP. Minimized and playing, Spotify drew 15 to 25 frames a second for no one, its main thread 80 to
             * 97% busy (package 657).
             */
            for (int i = sStack.size() - 1; i >= 0; i--) {
                Activity s = sStack.get(i);
                if (!s.meglerStarted() || s.isFinishing()) continue;
                s.meglerStop(true);
                sStoppedByHost.add(0, s);
            }
            // (Windows may end the app from here on, without a word to it: what it comes back with.)
            KeptTask.keep();
            trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, "the window is hidden");
            sHandler.removeCallbacks(sCollectHidden);
            sHandler.postDelayed(sCollectHidden, 5000);
            return;
        }
        sHandler.removeCallbacks(sCollectHidden);
        KeptTask.drop();
        // Those it stopped start again, the lowest first, unless they went meanwhile or another covered them (a stop of the
        // stack's own, which hides their windows); then the top one resumes.
        ArrayList<Activity> stopped = new ArrayList<>(sStoppedByHost);
        sStoppedByHost.clear();
        // (Each meets the screen as it is now first, which may have been turned or resized while the window was hidden: made
        // again, it is where it is to be already.)
        // (The one in front that the phone's picker or camera has answered is made again only as far as started: its answer
        // comes before it resumes, below.)
        for (Activity s : stopped) {
            if (!sStack.contains(s) || s.isFinishing() || s.meglerStarted() || s.meglerWindowsHidden()) continue;
            if (ensureConfiguration(s, s != a ? TO_PAUSED : Pickers.waitsFor(s) ? TO_STARTED : TO_RESUMED) != s) continue;
            s.meglerRestart();
            s.meglerStart();
        }
        // What the phone's picker or camera answered while the app was hidden by it: to the activity that asked -- started
        // again, or made again in its place where the screen turned meanwhile -- before it resumes, as Android delivers a
        // result (onRestart, onStart, onActivityResult, onResume; to the new activity after a relaunch).
        AppResults.resumed();
        windowsSettingsBack();
        Pickers.resumed();
        a = top();
        if (a == null || a.isFinishing()) return;
        if (!a.isResumedMegler()) {
            Activity made = ensureConfiguration(a, TO_RESUMED);
            if (made != a) {
                seenUnder(made);
                Notifications.resumed();
                return;
            }
        }
        if (!a.meglerStarted()) { a.meglerRestart(); a.meglerStart(); }
        if (!a.isResumedMegler()) a.meglerResume();
        // (A notification pressed while the window was hidden: its page.)
        Notifications.resumed();
    }
    /** The fingers on the screen now, in screen pixels (x, y pairs into `out`): how many (Show taps, megler.ViewRoot). */
    static int touchesNow(float[] out) {
        int n = Math.min(down, out.length / 2);
        for (int i = 0; i < n; i++) { out[2 * i] = xs[i]; out[2 * i + 1] = ys[i]; }
        return n;
    }
    private static void touch(int phase, int id, float x, float y, long now) {
        if (PhoneSettings.showTouches()) ViewRoot.touchesChanged();
        if (PhoneSettings.pointerLocation()) ViewRoot.pointerTrace(phase, id, x, y, now);
        int idx = -1;
        for (int i = 0; i < down; i++) if (ids[i] == id) idx = i;
        int action;
        if (phase == 0) {
            if (idx >= 0 || down >= 16) return;
            idx = down++; ids[idx] = id; xs[idx] = x; ys[idx] = y;
            if (down == 1) downTime = now;
            action = down == 1 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_POINTER_DOWN | (idx << 8);
        } else if (phase == 1) {
            if (idx < 0) return;
            xs[idx] = x; ys[idx] = y;
            moveBatched(now);
            return;
        } else {
            if (idx < 0) return;
            xs[idx] = x; ys[idx] = y;
            action = phase == 3 ? MotionEvent.ACTION_CANCEL : down == 1 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_POINTER_UP | (idx << 8);
        }
        movesDispatched();
        MotionEvent e = MotionEvent.meglerObtain(downTime, now, action, down, java.util.Arrays.copyOf(ids, down), java.util.Arrays.copyOf(xs, down), java.util.Arrays.copyOf(ys, down));
        ViewRoot.dispatchTouch(e);
        if (phase >= 2) {
            for (int i = idx; i + 1 < down; i++) { ids[i] = ids[i + 1]; xs[i] = xs[i + 1]; ys[i] = ys[i + 1]; }
            down--;
            if (phase == 3) down = 0;
        }
    }
    /*
     * Moves batched as Android batches them (its InputEventReceiver's consumeBatchedInputEvents): a move is kept rather than
     * dispatched, the moves after it are added to it as its history (MotionEvent.meglerAddSample), and the one event goes out
     * at the next frame, first in it (Choreographer.CALLBACK_INPUT); anything else -- a finger down or up, a key, the host's
     * pause -- has the moves before it go out first. Each move went out on its own: pollInput hands over all that came while
     * the main thread was busy, and Spotify on a Lumia 650, whose scroll listeners took 50 to 200 ms a move, worked through a
     * backlog of hundreds of them -- one stretch of 25.6 s without a frame was input alone, and its list answered a finger
     * seconds late (package 666).
     */
    private static MotionEvent sMoves;
    private static boolean sMovesAsked;
    private static final Runnable sMovesAtFrame = () -> { sMovesAsked = false; movesDispatched(); };

    private static void moveBatched(long now) {
        if (sMoves != null && !sMoves.isFromSource(android.view.InputDevice.SOURCE_MOUSE) && sMoves.meglerSamePointers(ids, down)) {
            sMoves.meglerAddSample(now, xs, ys);
        } else {
            movesDispatched();
            sMoves = MotionEvent.meglerObtain(downTime, now, MotionEvent.ACTION_MOVE, down, java.util.Arrays.copyOf(ids, down), java.util.Arrays.copyOf(xs, down), java.util.Arrays.copyOf(ys, down));
        }
        if (!sMovesAsked) {
            sMovesAsked = true;
            android.view.Choreographer.getMainThreadInstance().postCallback(android.view.Choreographer.CALLBACK_INPUT, sMovesAtFrame, null);
        }
    }

    /** The moves kept so far (moveBatched) out now: at the frame, and before anything that came after them. */
    private static void movesDispatched() {
        MotionEvent m = sMoves;
        if (m == null) return;
        sMoves = null;
        final boolean mouse = m.isFromSource(android.view.InputDevice.SOURCE_MOUSE);
        ViewRoot.dispatchTouch(m);
        if (mouse) pointerAgain();
    }

    /**
     * A key or a touch the app itself sends to its own windows (android.app.Instrumentation, InputManager.injectInputEvent), on the main thread, after what came before it: whether
     * something took it.
     */
    public static boolean sent(android.view.InputEvent e) {
        movesDispatched();
        ViewRoot.imeKeysNow();
        if (e instanceof KeyEvent) {
            final KeyEvent k = (KeyEvent) e;
            final ViewRoot r = ViewRoot.keyWindow();
            final Activity a = top();
            /* (Back in the activity's own window as the shell's: to whom the window's dispatcher knows, else as both of the key's events.) */
            if (k.getKeyCode() == KeyEvent.KEYCODE_BACK && r != null && a != null && r.getView() == a.getWindow().peekDecorView()) {
                if (k.getAction() == KeyEvent.ACTION_UP && !k.isCanceled()) a.meglerBack();
                return true;
            }
            return ViewRootDispatch.key(k);
        }
        final MotionEvent m = (MotionEvent) e;
        if (m.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER) && !hovers(m)) return ViewRoot.dispatchTouch(m);
        final Activity a = top();
        return a != null && (m.isFromSource(android.view.InputDevice.SOURCE_CLASS_TRACKBALL) ? a.dispatchTrackballEvent(m) : a.dispatchGenericMotionEvent(m));
    }
    private static boolean hovers(MotionEvent m) {
        final int a = m.getActionMasked();
        return a == MotionEvent.ACTION_HOVER_ENTER || a == MotionEvent.ACTION_HOVER_MOVE || a == MotionEvent.ACTION_HOVER_EXIT || a == MotionEvent.ACTION_SCROLL;
    }

    static final class ViewRootDispatch {
        /** A key to the window keys go to, or to the top activity where no window took it: whether it was handled. */
        static boolean key(KeyEvent e) {
            if (ViewRoot.dispatchKey(e)) return true;
            Activity a = top();
            return a != null && a.dispatchKeyEvent(e);
        }
    }
}

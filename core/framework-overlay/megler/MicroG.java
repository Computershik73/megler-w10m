package megler;

import android.app.Activity;
import android.app.Application;
import android.app.Service;
import android.content.*;
import android.content.pm.*;
import android.content.res.*;
import android.os.*;
import java.io.File;
import java.util.*;

/** Optional GmsCore APK service host. Services execute in the client's process. */
public final class MicroG {
    public static final String APK = "/system/priv-app/GmsCore/GmsCore.apk";
    /** The folder of the services every app shares (core/src/run/mg_run.c). */
    public static final String SHARED = "/data/megler-services";
    private static final String NS = "http://schemas.android.com/apk/res/android";
    /* Read without the class's lock (loaded): get() holds it while GmsCore is read, for seconds. */
    private static volatile MicroG instance;
    private static boolean checked;
    private final PackageInfo info = new PackageInfo();
    private final ArrayList<Entry> services = new ArrayList<>();
    private final ArrayList<Receiver> receivers = new ArrayList<>();
    private final ArrayList<ProviderInfo> providers = new ArrayList<>();
    /* GmsCore's activities, which an app that hosts it starts here (activity, newActivity). */
    private ArrayList<Manifest.Component> activities;   // (null: nobody has asked for them yet, theirs)
    private final HashMap<String, ContentProvider> runningProviders = new HashMap<>();
    private final HashMap<String, Running> running = new HashMap<>();
    /* The id of the latest start of each of GmsCore's services here (megler.Services.postStart). */
    private final HashMap<String, Integer> startIds = new HashMap<>();
    /* Starts asked for and not yet done (under running's lock): a stop before the start reaches the main thread stops it. */
    private final HashMap<String, Integer> starting = new HashMap<>();
    private final Map<ServiceConnection, ArrayList<Binding>> bindings = new IdentityHashMap<>();
    private final PackageContext context;
    private Application application;
    /* The Application made and attached (attached), before it is created (application). */
    private volatile Application attached;
    private Application attaching;
    private volatile ClassLoader loader;
    private static final class Entry {
        ServiceInfo info = new ServiceInfo();
        ArrayList<IntentFilter> filters = new ArrayList<>();
    }
    /** A receiver of microG's manifest, which hears broadcasts for microG (send), and the boot's (boot). */
    private static final class Receiver {
        ActivityInfo info = new ActivityInfo();
        ArrayList<IntentFilter> filters = new ArrayList<>();
    }
    private static final class Running {
        Service service;
        int starts, clients;
        boolean started;
        long[] took;                    /* what it took to make it (ms): their application, its class, itself; until that was said */
        HashMap<String, IBinder> binders = new HashMap<>();
    }
    private static final class Binding {
        Running running;
        Intent intent;
        IBinder told;                   /* what its asker was given */
        Binding(Running r, Intent i) { running = r; intent = i; }
    }
    /*
     * GmsCore's manifest read whole -- 395 services, 80 receivers and 41 providers with their filters, 1 MB of binary XML -- the
     * first time something of it is used here; its activities and its resources when one of those is asked for (Theirs). With all of
     * them it was 2.7 to 3.8 s of an app's start on a Lumia 650. Every app paid that as it started, AIDA64 and Apktool M too, before
     * what is asked of GmsCore without its components (installed, hosts, activity's first checks, packageInfoBasic, isMicroG)
     * stopped reading it: where it still is, the log says what asked for it first.
     */
    private static synchronized MicroG get() {
        if (GooglePackages.GMS.equals(Native.packageName())) return null;
        if (!checked) {
            checked = true;
            if (new File(APK).isFile()) try {
                long began = SystemClock.uptimeMillis();
                instance = new MicroG();
                android.util.Log.i("MicroG", "GmsCore read whole for this app in " + (SystemClock.uptimeMillis() - began) + " ms, first wanted by:",
                                   new Throwable("what asked"));
            }
            catch (Exception e) { android.util.Log.e("MicroG", "Cannot read " + APK, e); }
        }
        return instance;
    }
    /**
     * GmsCore as read already (get), or nothing: what is asked of it then is not worth reading it for. Not under the class's
     * lock, which get() holds while it reads GmsCore: Spotify's and Gmail's main threads spent 28 to 31% of ten seconds of
     * their start waiting here (hosts, for each activity) while another thread read it.
     */
    private static MicroG loaded() { return instance; }
    /** Whether Google Play services are here: their APK is (not read for it). */
    public static boolean installed() { return !GooglePackages.GMS.equals(Native.packageName()) && new File(APK).isFile(); }

    /**
     * The activity of GmsCore's an intent of this app opens, when it is for GmsCore's package (by its component, or its package
     * with an action): it runs here, in GmsCore's class scope and with its context, as its services do (megler.AppRunner).
     * GmsCore's sign-in started from here hands its screens this process's own objects -- the PendingIntent its authenticator
     * wraps in UNPACKING_REDIRECT, the AccountAuthenticatorResponse -- which its separate app's process could not have: Play
     * Store's "Sign in" opened that app's settings instead. Disabled activities, and launcher intents (GmsCore's own app), are not.
     * An intent that names no package is GmsCore's when its action is not Android's own and this app has no activity for it:
     * GmsCore's sign-in finds its next screen so (PRE_ADD_ACCOUNT).
     */
    public static Manifest.Component activity(Intent i) {
        // (What tells an intent is none of GmsCore's first: every activity an app starts is asked of here.)
        if (i == null || PhoneApps.isLauncherIntent(i)) return null;
        String pkg = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
        if (pkg == null) {
            String action = i.getAction();
            if (action == null || action.startsWith("android.") || Manifest.resolve(i) != null) return null;
        } else if (!GooglePackages.GMS.equals(pkg)) return null;
        MicroG g = get();
        if (g == null) return null;
        java.util.ArrayList<Manifest.Component> on = new java.util.ArrayList<>();
        for (Manifest.Component c : g.activities()) if (enabled(c)) on.add(c);
        // (With or without the category DEFAULT: GmsCore looks for the next screen of its sign-in, PRE_ADD_ACCOUNT, by queryIntentActivities with no
        // flags, and that activity's filter has the action alone. Asked for DEFAULT nobody could sign in to Google anew, 0.1.0.1074.)
        return Manifest.resolveIn(on, i);
    }
    /* Whether one of GmsCore's components is enabled: as GmsCore set it while it ran (PackageManager.setComponentEnabledSetting,
       which the app's package manager keeps), else as its manifest says. GmsCore enables a module's activities when it sets
       the module up, and its manifest has them off: its account settings (SettingsLoaderActivity, VIEW_SETTINGS) went to
       GmsCore's own package, which showed an empty screen, where it is an activity of GmsCore's hosted here. */
    static boolean enabled(Manifest.Component c) {
        int s = ContextImpl.app().getPackageManager().getComponentEnabledSetting(new android.content.ComponentName(GooglePackages.GMS, c.name));
        return s == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            || (s == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && c.enabled);
    }
    /** Whether a component is one of GmsCore's activities (activity), which run in its scope here: asked of every activity an
        app starts, and none is until GmsCore was read for one (activity), so it is not read for the answer. */
    public static boolean hosts(Manifest.Component c) { MicroG g = loaded(); return g != null && c != null && g.activities != null && g.activities().contains(c); }
    /** An activity of GmsCore's, made in its class scope, its Application made first as for anything of GmsCore's that runs here. */
    public static Activity newActivity(String cls) throws Exception {
        MicroG g = get();
        g.application();
        return (Activity) g.loader().loadClass(cls).newInstance();
    }
    /** The context GmsCore's activities here are based on, and their Application. */
    public static Context activityBase() { MicroG g = get(); return g == null ? null : g.context; }
    public static Application activityApplication() throws Exception { MicroG g = get(); return g == null ? null : g.application(); }
    /* (The package asked for first: get() reads GmsCore's manifest the first time, 3.8 s on a Lumia 650, and Android System
       WebView's start asks for its own package's context so -- inside TikTok Lite's cookie lock, which held its every request,
       its servers' speed tests too, until then; package 628.) */
    public static PackageInfo packageInfo(String pkg) {
        if (!GooglePackages.GMS.equals(pkg)) return null;
        MicroG g = get();
        return g != null ? g.info : null;
    }
    /**
     * packageInfo for what wants none of GmsCore's components -- its version, signatures and application: an app's check that
     * Google Play services are there and new enough (GoogleApiAvailability), PackageManager.getApplicationInfo -- from its
     * manifest's first tags alone (basic) until GmsCore is read whole; its services, receivers and providers are then null.
     */
    public static PackageInfo packageInfoBasic(String pkg) {
        if (!GooglePackages.GMS.equals(pkg)) return null;
        MicroG g = loaded();
        return g != null ? g.info : basic();
    }
    private static PackageInfo sBasic;
    private static boolean sBasicRead, sBasicMicroG;
    private static final Object sBasicLock = new Object();
    /* GmsCore's PackageInfo from its manifest's tags up to <application>, read from its APK alone (not its resources), and
       whether it is microG's (its manifest names org.microg's classes). Under a lock of its own: the class's is get()'s. */
    private static PackageInfo basic() {
        synchronized (sBasicLock) { return basicLocked(); }
    }
    private static PackageInfo basicLocked() {
        if (sBasicRead) return sBasic;
        if (!installed()) return null;
        long began = SystemClock.uptimeMillis();
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(APK)) {
            java.util.zip.ZipEntry entry = zip.getEntry("AndroidManifest.xml");
            if (entry == null) return null;
            byte[] manifest;
            try (java.io.InputStream in = zip.getInputStream(entry); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                manifest = out.toByteArray();
            }
            PackageInfo info = new PackageInfo();
            ApplicationInfo a = newApplicationInfo();
            info.applicationInfo = a;
            XmlBlock.Parser p = new XmlBlock(manifest, APK).newParser();
            int event;
            while ((event = p.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (event != org.xmlpull.v1.XmlPullParser.START_TAG) continue;
                String tag = p.getName();
                if ("manifest".equals(tag)) {
                    info.packageName = p.getAttributeValue(null, "package");
                    if (!GooglePackages.GMS.equals(info.packageName)) throw new IllegalArgumentException("Not GmsCore: " + info.packageName);
                    info.versionCode = p.getAttributeIntValue(NS, "versionCode", 0);
                    info.versionName = p.getAttributeValue(NS, "versionName");
                } else if ("uses-sdk".equals(tag)) {
                    a.minSdkVersion = p.getAttributeIntValue(NS, "minSdkVersion", 19);
                    a.targetSdkVersion = p.getAttributeIntValue(NS, "targetSdkVersion", a.minSdkVersion);
                } else if ("application".equals(tag)) {
                    a.className = full(p.getAttributeValue(NS, "name"));
                    a.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
                    break;
                }
            }
            info.signatures = new Signature[] {GooglePackages.signature()};
            info.signingInfo = new SigningInfo(info.signatures);
            sBasicMicroG = contains(manifest, "org.microg.");
            sBasic = info;
            sBasicRead = true;
            android.util.Log.i("MicroG", "GmsCore " + info.versionName + (sBasicMicroG ? " (microG's)" : "") + " from its manifest's first tags, in " +
                                         (SystemClock.uptimeMillis() - began) + " ms");
        } catch (Exception e) {
            android.util.Log.e("MicroG", "Cannot read the manifest of " + APK, e);
        }
        return sBasic;
    }
    /* Whether a binary XML's bytes hold `text`, in UTF-8 or UTF-16 (its string pool's two forms). */
    private static boolean contains(byte[] bytes, String text) {
        return indexOf(bytes, text.getBytes(java.nio.charset.StandardCharsets.UTF_8)) >= 0
            || indexOf(bytes, text.getBytes(java.nio.charset.StandardCharsets.UTF_16LE)) >= 0;
    }
    private static int indexOf(byte[] bytes, byte[] what) {
        outer:
        for (int i = 0; i + what.length <= bytes.length; i++) {
            for (int j = 0; j < what.length; j++) if (bytes[i + j] != what[j]) continue outer;
            return i;
        }
        return -1;
    }
    /* GmsCore's application as this app sees it, before its manifest says its class, SDK levels and whether it is enabled. */
    private static ApplicationInfo newApplicationInfo() {
        ApplicationInfo a = new ApplicationInfo();
        a.packageName = a.processName = GooglePackages.GMS;
        a.sourceDir = a.publicSourceDir = APK;
        // microG's state is one for all apps, as on Android: the services' shared folder (mg_run.c), which microG's own app has
        // for its private files too. Where there is none, it is this app's own.
        File shared = new File(SHARED);
        a.dataDir = shared.isDirectory() ? new File(shared, GooglePackages.GMS).getPath() : new File(Native.dataDir(), "megler-services/" + GooglePackages.GMS).getPath();
        // And its two storages' folders, as Android names them: the device protected one is where its contexts keep it
        // (PackageContext.getDataDir). GmsCore's DataDirPermissionsHelper makes a File of each when the phone has started, and with null
        // its executor's thread ended on a NullPointerException.
        a.credentialProtectedDataDir = a.dataDir;
        a.deviceProtectedDataDir = new File(a.dataDir, "device_protected").getPath();
        a.nativeLibraryDir = APK + "!/lib/" + Abis.PRIMARY;
        // Their splits, as Android lists an installed app's, sorted by name (Native.gmsSplitPaths); none in one APK.
        String[] splits = Native.gmsSplitPaths();
        if (splits != null && splits.length > 0) {
            a.splitSourceDirs = splits.clone();
            a.splitPublicSourceDirs = splits.clone();
            a.splitNames = new String[splits.length];
            for (int i = 0; i < splits.length; i++) a.splitNames[i] = splitName(splits[i]);
        }
        a.enabled = true; a.uid = GooglePackages.sharedUid();
        a.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_HAS_CODE;
        a.metaData = new Bundle();
        return a;
    }
    public static Context context(String pkg) {
        if (!GooglePackages.GMS.equals(pkg)) return null;
        MicroG g = get();
        if (g == null) return null;
        boolean byApp = !calledByHosted();
        asked("package context", "", byApp);
        return byApp && remote() ? g.lent() : g.context;
    }
    /*
     * Their package's context as the app's code gets it (createPackageContext) where their services run in a process of their
     * own: the same package's resources, files and code, and what that code asks of them through it is the app's to ask, as
     * on a phone, where it runs in the app's process under the app's uid (their client library's modules do).
     */
    private PackageContext lent;
    private synchronized Context lent() { if (lent == null) lent = context.lent(); return lent; }
    /** Whether their own code asks through this context, here in an app's process: their screens' (activityBase), and none the app was lent. */
    private static boolean own(Context from) {
        for (int i = 0; from instanceof ContextWrapper && i < 32; i++) {
            if (from instanceof PackageContext) return !((PackageContext) from).isLent;
            from = ((ContextWrapper) from).getBaseContext();
        }
        return false;
    }
    /** Whether the Google Play services hosted here are microG's (its classes are org.microg's), not Google's own. */
    public static boolean isMicroG() {
        MicroG g = loaded();
        if (g != null) return g.microg();
        if (basic() == null) return false;
        synchronized (sBasicLock) { return sBasicMicroG; }
    }
    private boolean microg() {
        for (Receiver r : receivers) if (r.info.name.startsWith("org.microg.")) return true;
        for (ProviderInfo p : providers) if (p.name != null && p.name.startsWith("org.microg.")) return true;
        return false;
    }
    /**
     * Whether a provider's authority may be Google Play services': theirs are com.google's -- all 49 of Google's own 26.41, all
     * but microG's subscribedfeeds of its -- so another is not worth reading GmsCore for (until it was read for something else).
     */
    public static boolean mayBeGmsAuthority(String authority) {
        // (A microG of another name has its own at the head of its authorities: MicroG RE's app.revanced.android.gsf.gservices.)
        String other = GooglePackages.gmsPrefix();
        return authority != null && (loaded() != null || authority.startsWith("com.google.") || "subscribedfeeds".equals(authority) ||
                                     (other != null && authority.startsWith(other)));
    }
    /** `from`: the context of the resolver that asks (ContentResolver); null for the app's. */
    public static ContentProvider provider(String authority, Context from) {
        // (Every authority but the app's own and Android's few asks here: ContentResolver.)
        if (!mayBeGmsAuthority(authority)) return null;
        MicroG g = get();
        if (g == null) return null;
        // (only theirs is an ask of theirs: once they were read, every authority the app has not asks here)
        boolean theirs = false;
        for (ProviderInfo info : g.providers)
            if (info.exported && info.authority != null && Arrays.asList(info.authority.split(";")).contains(authority)) theirs = true;
        if (!theirs) return null;
        asked("provider", authority, !calledByHosted());
        if (remote()) return Ipc.provider(GooglePackages.GMS, authority, own(from));
        g.attachFirst();
        synchronized (g.runningProviders) {
            for (ProviderInfo info : g.providers) {
                if (!info.exported || info.authority == null || !Arrays.asList(info.authority.split(";")).contains(authority)) continue;
                ContentProvider running = g.runningProviders.get(info.name);
                if (running != null) return running;
                try {
                    running = (ContentProvider) g.loader().loadClass(info.name).newInstance();
                    running.attachInfo(g.context, info);
                    g.runningProviders.put(info.name, running);
                    return running;
                } catch (Throwable t) {
                    android.util.Log.e("MicroG", "Starting provider " + info.name + " failed", t);
                    return null;
                }
            }
        }
        return null;
    }
    private static String full(String name) {
        if (name == null) return null;
        return name.startsWith(".") ? GooglePackages.GMS + name : name.indexOf('.') < 0 ? GooglePackages.GMS + "." + name : name;
    }
    /* A split's name from its path, as Android installs one: /system/priv-app/GmsCore/split_config.xhdpi.apk is config.xhdpi. */
    private static String splitName(String path) {
        String n = new File(path).getName();
        if (n.endsWith(".apk")) n = n.substring(0, n.length() - 4);
        return n.startsWith("split_") ? n.substring(6) : n;
    }
    /*
     * Their splits, said once as they join their resources; and one with code or native libraries, of which nothing is taken
     * here (their classes and libraries are their base's alone): Play Store's bundle of Google's own has had none of either.
     */
    private static void saySplits(AssetManager assets, String[] splits) {
        StringBuilder names = new StringBuilder();
        for (String s : splits) {
            names.append(names.length() > 0 ? ", " : "").append(splitName(s));
            // (Its entries as the core has them already: the same path is the same APK, opened once.)
            int apk = Native.addApk(s);
            if (apk < 0) continue;
            String[] dex = Native.listApkFiles(apk, "classes"), libs = Native.listApkFiles(apk, "lib/");
            boolean code = false, native_ = libs != null && libs.length > 0;
            if (dex != null) for (String n : dex) code |= n.endsWith(".dex");
            if (code || native_) android.util.Log.w("MicroG", "Google Play services' split " + splitName(s) + " has " + (code ? native_ ? "code and native libraries" : "code" : "native libraries")
                + ", which are not taken from it here: their classes and libraries are their base's");
        }
        android.util.Log.i("MicroG", "Google Play services' splits, whose resources and files join their base's: " + names
            + " (" + assets.getApkPaths().length + " APKs)");
    }
    /*
     * What an app asks of them as it starts is what their package is and which providers and services it has. Their resources and their activities are read when the first of them is asked for: the
     * table looked through and cut took 70 ms of Play Store's main thread on the BlackBerry Leap, the manifest read a second time, for a thousand activities, 60.
     */
    private static final class Theirs {
        final AssetManager assets;
        private volatile Resources made;
        Theirs(AssetManager assets) { this.assets = assets; }
        Theirs(Resources made) { assets = made.getAssets(); this.made = made; }
        Resources get() {
            Resources r = made;
            if (r == null) synchronized (this) { if ((r = made) == null) made = r = new Resources(assets); }
            return r;
        }
    }
    private final Theirs resources;
    private synchronized ArrayList<Manifest.Component> activities() {
        if (activities == null) try {
            ArrayList<Manifest.Component> read = Manifest.activitiesIn(manifest(resources.assets), APK, GooglePackages.GMS);
            // An activity of theirs that names no theme, of an application that names none (Google's own names none), has the
            // platform's default for their target, as Android gives it (Theme.DeviceDefault.Light.DarkActionBar). Activity's own
            // default is the app's theme, a style of the app's package, under whose number theirs has something else or nothing.
            for (Manifest.Component c : read) if (c.theme == 0) c.theme = IR.style.Theme_DeviceDefault_Light_DarkActionBar;
            activities = read;
        } catch (java.io.IOException e) { throw new IllegalStateException("Google Play services' manifest", e); }
        return activities;
    }
    private static byte[] manifest(AssetManager assets) throws java.io.IOException {
        try (java.io.InputStream in = assets.openNonAsset("AndroidManifest.xml")) {
            byte[] all = new byte[in.available()];   // (a file of the APK, inflated whole)
            int n = 0, r;
            while (n < all.length && (r = in.read(all, n, all.length - n)) > 0) n += r;
            return all;
        }
    }
    private MicroG() throws Exception {
        // With their splits, where they came in several APKs (Native.gmsSplitPaths): Play Store installs Google's own as a base
        // and splits of the phone's density and languages, and a resource whose every value is a density's is in the
        // density's split alone -- their account screens' Google logo (ProductLockupView), without which "Manage your Google
        // Account" ended Play Store on Resources$NotFoundException (0.1.0.685).
        String[] splits = Native.gmsSplitPaths();
        AssetManager assets = AssetManager.meglerForPackage(APK, GooglePackages.GMS, splits);
        resources = new Theirs(assets);
        if (splits != null && splits.length > 0) saySplits(assets, splits);
        byte[] manifest = manifest(assets);
        ApplicationInfo a = newApplicationInfo();
        info.applicationInfo = a;
        XmlBlock.Parser p = new XmlBlock(manifest, APK).newParser();
        Entry current = null; Receiver receiver = null; IntentFilter filter = null; boolean inApp = false;
        java.util.LinkedHashSet<String> permissions = new java.util.LinkedHashSet<>();
        int event;
        while ((event = p.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            String tag = p.getName();
            if (event == org.xmlpull.v1.XmlPullParser.END_TAG) {
                if ("service".equals(tag)) current = null;
                if ("receiver".equals(tag)) receiver = null;
                if ("intent-filter".equals(tag)) filter = null;
                if ("application".equals(tag)) inApp = false;
                continue;
            }
            if (event != org.xmlpull.v1.XmlPullParser.START_TAG) continue;
            if ("manifest".equals(tag)) {
                info.packageName = p.getAttributeValue(null, "package");
                if (!GooglePackages.GMS.equals(info.packageName)) throw new IllegalArgumentException("Not GmsCore: " + info.packageName);
                info.versionCode = p.getAttributeIntValue(NS, "versionCode", 0);
                info.versionName = p.getAttributeValue(NS, "versionName");
            } else if ("uses-sdk".equals(tag)) {
                a.minSdkVersion = p.getAttributeIntValue(NS, "minSdkVersion", 19);
                a.targetSdkVersion = p.getAttributeIntValue(NS, "targetSdkVersion", a.minSdkVersion);
            } else if (!inApp && ("uses-permission".equals(tag) || "uses-permission-sdk-23".equals(tag) || "uses-permission-sdk-m".equals(tag))) {
                String name = p.getAttributeValue(NS, "name");
                int max = p.getAttributeIntValue(NS, "maxSdkVersion", 0);
                if (name != null && (max <= 0 || max >= Build.VERSION.SDK_INT)) permissions.add(name);
            } else if ("application".equals(tag)) {
                inApp = true; a.className = full(p.getAttributeValue(NS, "name"));
                a.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
            } else if (inApp && "service".equals(tag)) {
                current = new Entry(); ServiceInfo s = current.info;
                s.name = full(p.getAttributeValue(NS, "name")); s.packageName = info.packageName;
                s.applicationInfo = a; s.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
                s.exported = p.getAttributeBooleanValue(NS, "exported", true);
                s.permission = p.getAttributeValue(NS, "permission"); s.processName = a.processName;
                s.metaData = new Bundle(); services.add(current);
            } else if (inApp && "provider".equals(tag)) {
                ProviderInfo provider = new ProviderInfo();
                provider.name = full(p.getAttributeValue(NS, "name")); provider.packageName = info.packageName;
                provider.applicationInfo = a; provider.authority = p.getAttributeValue(NS, "authorities");
                provider.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
                provider.exported = p.getAttributeBooleanValue(NS, "exported", false);
                provider.readPermission = p.getAttributeValue(NS, "readPermission");
                provider.writePermission = p.getAttributeValue(NS, "writePermission");
                provider.processName = a.processName;
                if (provider.enabled) providers.add(provider);
            } else if (inApp && "receiver".equals(tag)) {
                receiver = new Receiver(); ActivityInfo r = receiver.info;
                r.name = full(p.getAttributeValue(NS, "name")); r.packageName = info.packageName;
                r.applicationInfo = a; r.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
                r.exported = p.getAttributeBooleanValue(NS, "exported", false);
                r.permission = p.getAttributeValue(NS, "permission"); r.processName = a.processName;
                receivers.add(receiver);
            } else if (current != null && "meta-data".equals(tag)) {
                /* A service's meta-data, as PackageManager's GET_META_DATA gives it: an account authenticator's description, by resource. */
                String key = p.getAttributeValue(NS, "name");
                int res = p.getAttributeResourceValue(NS, "resource", 0);
                if (key != null && res != 0) current.info.metaData.putInt(key, res);
                else if (key != null && p.getAttributeValue(NS, "value") != null) current.info.metaData.putString(key, p.getAttributeValue(NS, "value"));
            } else if ((current != null || receiver != null) && "intent-filter".equals(tag)) {
                filter = new IntentFilter(); (current != null ? current.filters : receiver.filters).add(filter);
                filter.setPriority(p.getAttributeIntValue(NS, "priority", 0));
            } else if (filter != null && "action".equals(tag)) filter.addAction(p.getAttributeValue(NS, "name"));
            else if (filter != null && "category".equals(tag)) filter.addCategory(p.getAttributeValue(NS, "name"));
        }
        info.services = new ServiceInfo[services.size()];
        for (int n = 0; n < services.size(); n++) info.services[n] = services.get(n).info;
        info.providers = providers.toArray(new ProviderInfo[0]);
        info.receivers = new ActivityInfo[receivers.size()];
        for (int n = 0; n < receivers.size(); n++) info.receivers[n] = receivers.get(n).info;
        if (!permissions.isEmpty()) {
            info.requestedPermissions = permissions.toArray(new String[0]);
            info.requestedPermissionsFlags = new int[permissions.size()];
            // Its package context grants these checks as the hosted system app (PackageContext.checkPermission).
            Arrays.fill(info.requestedPermissionsFlags, PackageInfo.REQUESTED_PERMISSION_GRANTED);
        }
        // The existing Google compatibility identity is also used for the separately installed replacement.
        info.signatures = new Signature[] {GooglePackages.signature()};
        info.signingInfo = new SigningInfo(info.signatures);
        /*
         * Google's own Play services run in this process, and their application is told so: its process name is the one
         * Application.getProcessName gives their code here, this process's. They take the process whose name is their
         * application's for their main one, and only there is their module configuration made again at once when something
         * changed (GmsModuleFinder's ConfigUpdateIntentOperation, bjej.i); anywhere else a scan that finds a change asks for
         * another scan (MODULE_SCAN) and leaves it to that one. With "com.google.android.gms" there and the app's name here,
         * no scan was ever the main process's: each asked for the next, five scans a second without end, and every app that
         * hosts them made 10 MB of garbage a second on that thread (Aliucord, Facebook, VTB, Ozon, Play Store: a collection
         * every three seconds, "Beginning GMS chimera module scan (logged 1000 times)"). Their components keep the process
         * name of their manifest. microG's are left as they were. This process is the app's own scope's (megler.Processes.own):
         * the package's, or the Google app's ":googleapp" when it was started at its launcher's activity there.
         */
        if (remote()) {
            // (Their own process runs them, gms-process: here their manifest alone is read, to tell what is theirs.)
            android.util.Log.i("MicroG", "Google Play services run in a process of their own: " + Native.packageName()
                + " reaches them over a channel (megler.Ipc)");
        } else runsHere();
        context = new PackageContext(resources);
        android.util.Log.i("MicroG", "GmsCore " + info.versionName + ": " + services.size() + " services, " + receivers.size() + " receivers, " + providers.size() + " providers");
    }
    /*
     * The service an intent names, or the one whose filter takes its action with the highest priority (the first of those
     * in the manifest), as PackageManager.resolveService chooses. Google Play services 26 declares an action of an API in a
     * service of its own and again in a Chimera proxy with priority -500 (GmsApiService): the proxy came first in the
     * manifest for some (Google Pay's), and took them.
     */
    /*
     * The services by the actions of their filters, in the manifest's order, and by their class names: made at the first
     * lookup (the manifest's lists do not change after it is read). Each lookup went over the 395 services and their filters,
     * an iterator each, and MicroG.query's were 2-3% of what Yandex Maps made (package 536).
     */
    private HashMap<String, ArrayList<Entry>> byAction;
    private HashMap<String, Entry> byName;
    private synchronized void index() {
        if (byAction != null) return;
        HashMap<String, ArrayList<Entry>> actions = new HashMap<>();
        HashMap<String, Entry> names = new HashMap<>();
        for (int n = 0; n < services.size(); n++) {
            Entry e = services.get(n);
            if (!names.containsKey(e.info.name)) names.put(e.info.name, e);
            for (int k = 0; k < e.filters.size(); k++) {
                IntentFilter f = e.filters.get(k);
                for (int a = 0; a < f.countActions(); a++) {
                    ArrayList<Entry> l = actions.get(f.getAction(a));
                    if (l == null) actions.put(f.getAction(a), l = new ArrayList<>());
                    if (l.isEmpty() || l.get(l.size() - 1) != e) l.add(e);
                }
            }
        }
        byName = names;
        byAction = actions;
    }
    /* The services whose filters have the intent's action (none for none), in the manifest's order. */
    private List<Entry> withAction(Intent i) {
        index();
        List<Entry> l = i.getAction() == null ? null : byAction.get(i.getAction());
        return l != null ? l : Collections.<Entry>emptyList();
    }
    private Entry named(String name) {
        index();
        return byName.get(name);
    }
    private Entry find(Intent i, boolean internal) {
        if (i == null || !info.applicationInfo.enabled) return null;
        String pkg = i.getComponent() == null ? i.getPackage() : i.getComponent().getPackageName();
        if (pkg != null && !info.packageName.equals(pkg)) return null;
        if (i.getComponent() != null) {
            Entry e = named(i.getComponent().getClassName());
            return e != null && e.info.enabled && (internal || e.info.exported) ? e : null;
        }
        Entry best = null;
        int bestPriority = Integer.MIN_VALUE;
        List<Entry> candidates = withAction(i);
        for (int n = 0; n < candidates.size(); n++) {
            Entry e = candidates.get(n);
            if (!e.info.enabled || (!internal && !e.info.exported)) continue;
            for (int k = 0; k < e.filters.size(); k++) {
                IntentFilter f = e.filters.get(k);
                if (f.hasAction(i.getAction()) && f.matchCategories(i.getCategories()) == null && f.getPriority() > bestPriority) {
                    best = e;
                    bestPriority = f.getPriority();
                }
            }
        }
        return best;
    }
    public static ServiceInfo resolve(Intent i) {
        if (!mayBeGms(i)) return null;
        MicroG g = get(); Entry e = g == null ? null : g.find(i, false); return e == null ? null : e.info;
    }
    /* Whether an intent may be for GmsCore: it names no package, or GmsCore's. One for another package's component (the app's
       own services, every one of which PackageManager and Context ask of here first) is not worth reading GmsCore for. */
    /**
     * Google's on-device search index, icing (its IndexService, AppIndexingService and lightweight index), which Google Play
     * services' own contacts indexer starts in every process that hosts them. It maps some 25 files of its index read-write,
     * four or five megabytes each, whatever they hold: 116 MB of addresses and memory in Chrome's process for an index of 56
     * KB (HP Elite x3, 0.1.0.802), half of what Chrome lacked in Speedometer. Only the Google app's search reads it, and there
     * it is started; in every other app's process its services are not there (a binding fails, a start is not made), unless
     * the app has the flag gms-icing (the owner's choice, 2026-11-25). Nor in their own app's where that was started for a
     * sign-in, in a process of few addresses (megler.Services, find; AppRunner.signingIn).
     */
    static boolean icingRefused(Intent intent, String service) {
        final String prefix = "com.google.android.gms.icing.";
        String action = intent.getAction(), app;
        if (!(action != null && action.startsWith(prefix)) && !(service != null && service.startsWith(prefix))) return false;
        app = android.app.ActivityThread.currentPackageName();
        if ("com.google.android.googlequicksearchbox".equals(app) || Native.flag("gms-icing")) return false;
        if (icingSaid.compareAndSet(false, true))
            android.util.Log.i("MicroG", "Google's on-device search index (icing) is not started in the process of " + app
                + ": only the Google app's search reads it (the flag gms-icing starts it here)");
        return true;
    }
    private static final java.util.concurrent.atomic.AtomicBoolean icingSaid = new java.util.concurrent.atomic.AtomicBoolean();

    private static boolean mayBeGms(Intent i) {
        if (i == null) return false;
        String pkg = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
        return pkg == null || GooglePackages.GMS.equals(pkg);
    }
    /**
     * What PackageManager.queryIntentServices lists of GmsCore's: as on Android, exported or not (exported matters to a
     * binding), and a disabled one only with MATCH_DISABLED_COMPONENTS. GmsCore tells an unlocked user so: it asks for its own
     * DirectBootHelperService, disabled and unexported, which Android lists with that flag once the user is unlocked; an empty
     * answer kept every API that is not direct boot aware from the client (People, Checkin). And its task scheduler looks for a
     * task's service among all those of its TASK_READY filter, none of them exported. The exported come first, so that
     * resolveService gives a client what it can bind, as before.
     */
    public static List<ServiceInfo> query(Intent i, int flags) {
        ArrayList<ServiceInfo> out = new ArrayList<>(), hidden = new ArrayList<>();
        if (!mayBeGms(i)) return out;
        MicroG g = get();
        if (g == null || i == null || !g.info.applicationInfo.enabled) return out;
        boolean disabled = (flags & PackageManager.MATCH_DISABLED_COMPONENTS) != 0;
        ComponentName c = i.getComponent();
        String pkg = c == null ? i.getPackage() : c.getPackageName();
        if (pkg != null && !g.info.packageName.equals(pkg)) return out;
        if (c != null) {
            Entry e = g.named(c.getClassName());
            if (e != null && (e.info.enabled || disabled)) out.add(e.info);
            return out;
        }
        List<Entry> candidates = g.withAction(i);
        for (int n = 0; n < candidates.size(); n++) {
            Entry e = candidates.get(n);
            if (!e.info.enabled && !disabled) continue;
            for (int k = 0; k < e.filters.size(); k++) {
                IntentFilter f = e.filters.get(k);
                if (f.hasAction(i.getAction()) && f.matchCategories(i.getCategories()) == null) { (e.info.exported ? out : hidden).add(e.info); break; }
            }
        }
        out.addAll(hidden);
        return out;
    }
    /** microG's enabled services whose filters take the action, exported or not: what the system finds by it (an account authenticator). */
    public static java.util.List<ServiceInfo> services(String action) {
        ArrayList<ServiceInfo> out = new ArrayList<>();
        MicroG g = get();
        if (g == null || action == null) return out;
        for (Entry e : g.services) {
            if (!e.info.enabled) continue;
            for (IntentFilter f : e.filters) if (f.hasAction(action)) { out.add(e.info); break; }
        }
        return out;
    }
    /**
     * A binding the system makes, as Android's account manager binds an authenticator: to a service of microG's whether it is
     * exported or not (microG's GoogleLoginService is not).
     */
    public static boolean bindAsSystem(Intent intent, ServiceConnection conn) {
        MicroG g = get();
        return g != null && g.find(intent, true) != null && bind(g.context, intent, conn);
    }
    /*
     * The services the system keeps bound (bindAsSystemNow), by service and binding key: each counted as one client of its
     * service once, so that it is never destroyed while the process lives, as the system's binding of it never ends.
     */
    private final Set<String> systemBindings = new HashSet<>();
    /**
     * A binding the system makes and keeps, as Android's location manager keeps Google Play services' geocode provider bound
     * (its GeocoderProxy): the binder of their service whose filter takes the intent, exported or not, made and bound on the
     * main thread -- at once when this is the main thread, else waited for, `timeoutMs` at most (on a thread of theirs where
     * the main one stands in a wait itself: megler.Later) -- and the same binder again after. Null where Google Play services are not here, none of their services takes it, or it failed. Nothing of theirs
     * is read for an intent of another package.
     */
    public static IBinder bindAsSystemNow(Intent intent, long timeoutMs) {
        if (!mayBeGms(intent)) return null;
        final MicroG g = get();
        final Entry e = g == null ? null : g.find(intent, true);
        if (e == null) return null;
        if (remote()) {
            IBinder there = Ipc.bindNow(GooglePackages.GMS, theirs(intent), timeoutMs);
            if (there != null || remote()) return there;
        }
        final Intent copy = new Intent(intent);
        java.util.concurrent.Callable<IBinder> bind = () -> {
            synchronized (g.making) {
                Running r = g.create(e);
                String key = bindKey(copy);
                if (!r.binders.containsKey(key)) {
                    r.binders.put(key, r.service.onBind(copy));
                    android.util.Log.i("MicroG", "bound " + e.info.name + " for " + key + ", as the system binds it");
                }
                if (g.systemBindings.add(e.info.name + "\n" + key)) synchronized (g.bindings) { r.clients++; }
                return r.binders.get(key);
            }
        };
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) return bind.call();
            java.util.concurrent.FutureTask<IBinder> task = new java.util.concurrent.FutureTask<>(bind);
            Later.answerNow(elsewhere -> { task.run(); return true; });
            return task.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException t) {
            android.util.Log.w("MicroG", "binding " + e.info.name + " as the system binds it: the main thread did not get to it in " + timeoutMs + " ms");
            return null;
        } catch (Throwable t) {
            Throwable cause = t instanceof java.util.concurrent.ExecutionException && t.getCause() != null ? t.getCause() : t;
            if (!(cause instanceof NotRestartedYet)) android.util.Log.e("MicroG", "Binding " + e.info.name + " as the system binds it failed", cause);
            return null;
        }
    }
    /**
     * Whether Google Play services here have an enabled service for the action (Geocoder.isPresent: a geocode provider), as
     * the system finds one. Until they are read for something else they are not read for this: their APK there and their
     * package enabled, Google's own and microG's both declaring a geocode provider (GmsCore's GeocodeService, microG's
     * GeocodeProviderService).
     */
    public static boolean geocoderPresent(String action) {
        if (!installed()) return false;
        MicroG g = loaded();
        if (g != null) return g.find(new Intent(action), true) != null;
        PackageInfo basic = basic();
        return basic != null && basic.applicationInfo != null && basic.applicationInfo.enabled;
    }
    /* One loader, one class scope of GmsCore's, whichever thread asks first: Play Store asked for GmsCore's flags provider on
       a thread of its own while its main thread started GmsCore, each made a loader, and GmsCore's classes were there twice,
       their statics apart -- the flags provider's PhenotypeFlag was never set up (Must call PhenotypeFlag.init() first). */
    /** GmsCore's class loader, made if it was not yet; null where there is no GmsCore (for KeyStoreProvider's old file). */
    static ClassLoader gmsLoader() {
        MicroG g = get();
        try { return g != null ? g.loader() : null; } catch (RuntimeException e) { return null; }
    }
    /** Whether an intent is for one of their components in an app's process: a screen of theirs runs there. */
    static boolean runsHere(Intent i) {
        return !GooglePackages.GMS.equals(Native.packageName())
            && GooglePackages.GMS.equals(i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage());
    }
    /**
     * Whether `l` is GmsCore's class loader or one under it (a module of its own), GmsCore as read and loaded already: never
     * reads or loads it for this. megler.LocationService tells Google Play services' own location requests from the app's so;
     * a scope of the app's own other processes is a ServiceClassLoader too, and is not theirs.
     */
    static boolean isGmsLoader(ClassLoader l) {
        MicroG g = loaded();
        ClassLoader gms = g == null ? null : g.loader;
        if (gms == null) return false;
        for (ClassLoader c = l; c != null; c = c.getParent())
            if (c == gms) return true;
        return false;
    }
    /**
     * Whether the code that called into the framework is Google Play services' own, hosted in an app's process: the closest
     * class loader up the stack is GmsCore's (isGmsLoader), and the app is not GmsCore itself. android.os.Process.killProcess
     * asks, as their call means their own process there. Where they are not loaded at all, as in most apps, the stack is not
     * looked at: every call of an app's into a provider of its own asks this (megler.Callers).
     */
    public static boolean calledByHosted() {
        MicroG g = loaded();
        if (g == null || g.loader == null) return false;
        return !GooglePackages.GMS.equals(Native.packageName()) && isGmsLoader(dalvik.system.VMStack.getClosestUserClassLoader());
    }
    /**
     * Whether the code that called is a module of Google Play services' own in the app's process, wherever they themselves run: what the app's client library loads out of
     * their files (Dynamite: the measurement module, the loader of the others), each APK by a class loader of its own. The closest class loader up the stack is of a file in
     * their folder of modules.
     */
    public static boolean calledByModule() {
        final ClassLoader l = dalvik.system.VMStack.getClosestUserClassLoader();
        return l instanceof dalvik.system.BaseDexClassLoader && l != AppRunner.classLoader() && l.toString().contains("/app_chimera/m/");
    }
    private synchronized ClassLoader loader() {
        if (loader == null) try {
            final ServiceClassLoader theirs = new ServiceClassLoader(APK);
            // (Google's own install their Conscrypt in the process they start in, which is the app's here.)
            if (!microg()) GmsSecurity.own(theirs);
            loader = theirs;
        } catch (Exception e) { throw new IllegalStateException("Loading GmsCore", e); }
        return loader;
    }
    /*
     * A service whose making failed is not made again for a while (RESTART_DELAY_MS), as Android's activity manager waits
     * before it starts a crashed service again: Google Play services 26's location service failed as it was made (a class
     * of Android's that was not here), its clients asked for it again at once, and it was made and failed 2500 times in 43
     * seconds while Play Store started. Meanwhile a start or a binding of it fails at once, said once.
     */
    private static final long RESTART_DELAY_MS = 10000;
    private final HashMap<String, Long> failedAt = new HashMap<>();
    private final Set<String> boundActions = Collections.synchronizedSet(new HashSet<>());
    private static final class NotRestartedYet extends IllegalStateException {
        NotRestartedYet(String name) { super(name + " failed as it was made, and is not made again yet"); }
    }
    /* One of their services is made at a time: on the main thread, or on the one that answers for it while it stands (give). */
    private final Object making = new Object();
    /* (running is changed where they are made and read by stop and stopSelf on any thread: they lock it.) */
    private Running create(Entry e) throws Exception { synchronized (making) { return made(e); } }
    private Running made(Entry e) throws Exception {
        Running r;
        synchronized (running) { r = running.get(e.info.name); }
        if (r != null) return r;
        synchronized (failedAt) {
            Long at = failedAt.get(e.info.name);
            if (at != null && android.os.SystemClock.uptimeMillis() - at < RESTART_DELAY_MS) throw new NotRestartedYet(e.info.name);
        }
        final long began = SystemClock.uptimeMillis();
        application();
        try {
            final long theirs = SystemClock.uptimeMillis();
            final Class<?> c = loader().loadClass(e.info.name);
            final long loaded = SystemClock.uptimeMillis();
            r = new Running(); r.service = (Service) c.newInstance();
            r.service.meglerAttach(context); r.service.onCreate();
            r.took = new long[] { theirs - began, loaded - theirs, SystemClock.uptimeMillis() - loaded };
        } catch (Exception | Error t) {
            if (r != null && r.service != null) try { r.service.meglerEnded(); } catch (Throwable ignored) { }
            synchronized (failedAt) { failedAt.put(e.info.name, android.os.SystemClock.uptimeMillis()); }
            throw t;
        }
        synchronized (running) { running.put(e.info.name, r); }
        return r;
    }
    /*
     * An uncaught exception of a thread of GmsCore's here (Native.thrownInService) ends that thread alone, as it ends GmsCore's
     * own process on Android, which Android starts again while the app that used it goes on. GmsCore's crash handler, made the
     * process's default by its Application, passes what it does not handle on to the app's, and the app's ended the app: GmsCore's
     * metrics collection and its Constellation module crashed Play Store during its sign-in. The main thread's are the app's.
     */
    private static final class ServiceCrashes implements Thread.UncaughtExceptionHandler {
        private final Thread.UncaughtExceptionHandler under;
        ServiceCrashes(Thread.UncaughtExceptionHandler under) { this.under = under; }
        @Override public void uncaughtException(Thread t, Throwable e) {
            int scope = t != Looper.getMainLooper().getThread() ? Native.thrownInService(e) : 0;
            if (scope != 0) {
                android.util.Log.e("Megler", Processes.threadsOf(scope) + " thread " + t.getName() + " ended with an uncaught exception; on Android its process would, and the app goes on", e);
                return;
            }
            if (under != null) under.uncaughtException(t, e);
        }
    }
    /**
     * microG's Application, made and attached once (attachBaseContext), as Android makes and attaches an app's before it starts
     * its providers; created (application) on the first thing of microG's that runs here. GmsCore's attachBaseContext sets up
     * its flags (PhenotypeFlag), which its providers read. One asked for while it is being attached (by what the attaching runs)
     * is that one.
     *
     * Under a lock of its own (attachLock), not this object's: GmsCore's attachBaseContext took 14 s on the BlackBerry Leap,
     * on Play Store's GoogleApiHandler, and with this object's monitor held through it every lookup of a service (index,
     * loader) waited -- an AccountManager call on a thread of Play Store's for 7.5 s. (Nothing that holds this object's
     * monitor attaches it: attachLock is taken first where both are.)
     */
    private final Object attachLock = new Object();
    private Application attached() throws Exception {
        synchronized (attachLock) {
            if (attached != null) return attached;
            if (attaching != null) return attaching;
            /* (Said before its class is loaded, which takes a while: attachFirst, on another thread, then leaves it to this one.) */
            attachingOn = Thread.currentThread();
            try {
                Application a = info.applicationInfo.className == null ? new Application() :
                    (Application) loader().loadClass(info.applicationInfo.className).newInstance();
                attaching = a;
                a.meglerAttach(context);
                attached = a;
                return a;
            } finally {
                attaching = null;
                attachingOn = null;
                synchronized (attachEnded) { attachEnded.notifyAll(); }
            }
        }
    }
    /* What attachFirst's waiters wait on: notified as an attaching ends, whichever thread and whatever made it. */
    private final Object attachEnded = new Object();
    /* The thread that is attaching it, (attachFirst); null while none is. */
    private volatile Thread attachingOn;
    /*
     * (What follows is of the time when the main thread was asked to attach it. A thread of theirs is asked now, the one that answers bindings (megler.Later): a main thread with nothing to do was one with the user's next
     * touch to hear, and one with something to do had the asking thread wait a quarter of a second for nothing. So the two waits told of below, of a main thread that stands and of one that is busy, are over at once; and
     * where their own thread is kept from it, the asking one does it still.)
     *
     * GmsCore's Application attached before its first provider starts, on the main thread, as Android does it: Play Store asks
     * GmsCore's flags provider (Phenotype) at its start, on a thread of its own, before anything else of GmsCore's runs, and
     * without it every answer was an IllegalStateException. That thread waits for the main thread, though not for long: one the
     * main thread waits on itself would not get it otherwise, and the provider then answers as before.
     *
     * It waits until GmsCore's Application is attached, by its own request or by anything else the main thread runs -- not
     * for its own request alone. Smash Hit's GoogleApiHandler asked for GmsCore's Chimera provider (the dynamic lookup of
     * the client library's service broker, with its GmsClientSupervisor's lock held) while the main thread was attaching
     * the Application for a binding of Google Play services' Games service; the main thread then delivered that binding's
     * onServiceConnected, which waits for the same lock, and the request behind it on the main thread's queue never ran: the
     * game stood still for the ten seconds of the wait at every start (0.1.0.681). On Android the provider is GmsCore's
     * process's, published once its Application is attached, and answers on a binder thread whatever the app's main thread
     * does.
     *
     * And it does not wait for a main thread that waits for it: one that stands waiting to enter a monitor this thread holds
     * (or one whose holder waits for one of this thread's: Native.mainWaitsForMe, asked every 50 ms of the wait) attaches
     * nothing until this thread goes on, and the wait was its ten seconds for nothing; the provider then answers as before.
     * Citymapper's Application.onCreate initializes Google Maps (MapsInitializer, which loads a Dynamite module under
     * DynamiteModule's class lock) while another thread, that lock held, asks the Chimera provider for a module of its own
     * (the measurement library's): the app stood ten seconds at every start, its first picture 15 s after Play (0.1.0.690).
     *
     * And a main thread that stands in a wait of another kind -- parked on a latch, a future, a lock; anywhere but in its
     * message queue -- for a quarter of a second (Native.mainStands) runs nothing posted to it either, and whether it waits
     * for this thread cannot be known: their Application is then attached here, on the asking thread, and so it is when the
     * ten seconds have passed. The provider is not handed out with no Application attached in either case. Google Drive's
     * StartupActivity.onCreate awaits a CountDownLatch that a thread of its own counts down once it has their accounts; the
     * thread waited its ten seconds for the main thread and was then given their provider with nothing attached -- their
     * flags not set up, "IllegalArgumentException: null reference" from every GoogleAuthUtil call, a NullPointerException
     * in GoogleApiHandler -- so that Drive stood black for 16 s at every start and then asked for an account to be added
     * on a phone that was signed in (0.1.0.699; Google Docs and Vendora ended the same way). On Android their Application
     * is attached on GmsCore's own main thread, which no app's main thread keeps waiting.
     *
     * And a main thread busy with the app's own work -- an activity it starts, a long message -- for a quarter of a second
     * after the asking takes nothing posted to it until that work and every message posted before is done: it has not begun
     * attaching their Application by then, and it is attached here as well (Native.mainStands then tells the two apart, for
     * the log alone). The asking thread waited for all of it, ten seconds at most. Google Maps' login controller asks their
     * accounts provider on a thread of its own as the app starts, and then has GoogleAuthUtil bind their GetToken service,
     * whose onServiceConnected comes on the main thread; the main thread, in the activity's onResume, posts the check of its
     * first-run pages, which waits for that controller (LoginPromoTutorialController.isSignedOut, a FutureTask.get). The
     * provider answered once the activity had started, the binding was posted behind the check, and the main thread waited
     * for good: a white screen at every start (HP Elite x3, 0.1.0.727 to 785). Avito's GoogleApiHandler waited the ten
     * seconds. On Android the provider answers while the app's main thread is busy, and the binding comes before the check.
     */
    private boolean saidMainWaits, saidAttachedHere;
    /*
     * Whether the main thread waits to enter a monitor that this thread holds. The core knows it of Dalvik's threads (Native.mainWaitsForMe); on ART its own account of a thread's stack says what the thread is blocked on.
     */
    private static boolean mainWaitsForMe() {
        if (!Native.art()) return Native.mainWaitsForMe();
        Object on = Stuck.mainEnters();
        return on != null && Thread.holdsLock(on);
    }
    /** Whether nothing is left to prepare before Google Play services do something here: their Application is there, or they run elsewhere, or are not here. */
    static boolean prepared() {
        final MicroG g = loaded();
        return g == null || g.created || remote();
    }
    /**
     * Their Application attached and created on this thread (megler.Later: one of theirs, before anything of theirs comes onto the main thread); where another is attaching it, that is waited for. microG's, which is little, is only
     * attached here. What fails is done again on the main thread as it is needed.
     */
    static void prepare() {
        final MicroG g = loaded();
        if (g == null || g.created) return;
        final long began = SystemClock.uptimeMillis();
        try { if (g.microg()) g.attached(); else g.application(); } catch (Throwable t) { android.util.Log.e("MicroG", "Preparing GmsCore's Application failed", t); }
        android.util.Log.i("MicroG", "their application made ready before the main thread needs it, in " + (SystemClock.uptimeMillis() - began) + " ms");
    }
    private void attachFirst() {
        if (attached != null || attachingOn == Thread.currentThread()) return;
        if (Looper.myLooper() == Looper.getMainLooper() || Later.isTheirs()) {
            try { attached(); } catch (Throwable t) { android.util.Log.e("MicroG", "Attaching GmsCore's Application failed", t); }
            return;
        }
        final boolean[] done = new boolean[1];
        Later.onTheirs(() -> {
            /*
             * (Not when another thread is attaching it by now -- the asking one, which stopped waiting for this: the main
             * thread then waited for that thread's attaching to end, Play Store's for 14 s with its first frame behind it on
             * the BlackBerry Leap, where nothing of the main thread's needed it. Whoever needs it waits in attached().)
             */
            Thread on = attachingOn;
            if (attached == null && on != null && on != Thread.currentThread()) return;     // (its end notifies attachEnded)
            try { attached(); } catch (Throwable t) { android.util.Log.e("MicroG", "Attaching GmsCore's Application failed", t); }
            finally { synchronized (attachEnded) { done[0] = true; attachEnded.notifyAll(); } }
        });
        final long asked = SystemClock.uptimeMillis();
        long until = asked + 10000, left;
        String here = null;             /* why their Application is attached on this thread, when it is */
        synchronized (attachEnded) {
            while (attached == null && !done[0]) {
                long now = SystemClock.uptimeMillis();
                if ((left = until - now) <= 0) {
                    here = "it was not attached in ten seconds";
                    break;
                }
                if (mainWaitsForMe()) {
                    if (!saidMainWaits) {
                        saidMainWaits = true;
                        android.util.Log.i("MicroG", "Google Play services' provider is asked by a thread (" + Thread.currentThread().getName()
                            + ") holding a monitor that the main thread waits to enter: it answers before their Application is attached");
                    }
                    break;
                }
                // (One attaching it already, whichever, is waited for: it is attached once.)
                if (attachingOn == null && now - asked >= 250) {
                    here = "the thread of theirs has not begun attaching it in a quarter of a second";
                    break;
                }
                try { attachEnded.wait(Math.min(left, 50)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        if (here == null) return;
        /* (Outside attachEnded's monitor: attached() takes attachLock and then that one.) */
        if (!saidAttachedHere) {
            saidAttachedHere = true;
            android.util.Log.i("MicroG", "Google Play services' provider is asked by a thread (" + Thread.currentThread().getName() + "), and their Application is not there: " + here
                + ": attached on the asking thread");
        }
        try { attached(); } catch (Throwable t) { android.util.Log.e("MicroG", "Attaching GmsCore's Application failed", t); }
    }
    /** microG's Application, made and created once, on the first thing of microG's that runs here: on the main thread, or before that on a thread of theirs (prepare), which the main one then waits for. */
    private volatile boolean created;
    private Application application() throws Exception {
        if (created) return application;
        synchronized (making) {
            if (created) return application;
            final long began = SystemClock.uptimeMillis();
            Application a = attached();
            final long there = SystemClock.uptimeMillis();
            a.onCreate(); application = a;
            android.util.Log.i("MicroG", "their application created on " + Thread.currentThread().getName() + ": waited for or attached in " + (there - began) + " ms, created in "
                + (SystemClock.uptimeMillis() - there));
            // (Over the app's own process's, which GmsCore's Application has set, whichever process of the app's asked first.)
            Processes.defaultHandler(0, new ServiceCrashes(Processes.defaultHandler(0)));
            created = true;
            boot();
            return application;
        }
    }

    /**
     * A broadcast for microG: one that names a receiver of microG's, or microG's package (CheckinPreferences.setEnabled sends one
     * to its TriggerReceiver; an alarm's PendingIntent may hold one). Its receivers that take it hear it on the main thread, as
     * on Android, with microG's Application for their context. An intent from elsewhere reaches exported receivers only. False
     * when it is not for microG: the app's own broadcasts have it then.
     */
    public static boolean send(Context from, Intent intent) {
        if (intent == null) return false;
        String pkg = intent.getComponent() == null ? intent.getPackage() : intent.getComponent().getPackageName();
        if (!GooglePackages.GMS.equals(pkg)) return false;
        MicroG g = get();
        if (g == null) return false;
        asked("broadcasts", String.valueOf(intent.getAction()), byApp(from));
        if (remote()) { Ipc.broadcast(GooglePackages.GMS, intent); return true; }
        g.deliver(intent, from != null && GooglePackages.GMS.equals(from.getPackageName()));
        return true;
    }
    /**
     * A broadcast of Android's system (megler.Accounts: the accounts changed, one was removed) to GmsCore's receivers, as the
     * system sends it to Google Play services: exported or not, whatever names the intent.
     */
    public static boolean sendAsSystem(Intent intent) {
        MicroG g = get();
        if (g == null || intent == null) return false;
        if (remote()) { Ipc.broadcast(GooglePackages.GMS, new Intent(intent).setPackage(GooglePackages.GMS)); return true; }
        g.deliver(new Intent(intent).setPackage(GooglePackages.GMS), true);
        return true;
    }
    /*
     * The implicit broadcasts Google's system configuration lets reach the receivers of an app's manifest on Android 8 and later
     * (google.xml's allow-implicit-broadcast, which BiTGApps installs). GmsCore's checkin sends CHECKIN_COMPLETE to no package,
     * and its own receiver of it starts its first sync of its server flags (Phenotype): without it every flag of GmsCore's kept
     * its default, the DroidGuard of its sign-in among them, and Google's server refused the account ("MissingDroidguard").
     */
    private static final Set<String> IMPLICIT = new HashSet<>(Arrays.asList(
        "com.google.android.checkin.CHECKIN_COMPLETE", "com.google.gservices.intent.action.GSERVICES_CHANGED",
        "com.google.gservices.intent.action.GSERVICES_OVERRIDE", "com.google.android.c2dm.intent.RECEIVE",
        "com.google.android.onetimeinitializer.ONE_TIME_INITIALIZED"));
    static boolean implicit(String action) { return IMPLICIT.contains(action); }
    /** One of those broadcasts, naming no package nor component, to microG's receivers too: from microG, to all that take it; from the app, to the exported ones. */
    public static void sendImplicit(Context from, Intent intent) {
        if (intent == null || intent.getComponent() != null || intent.getPackage() != null || !IMPLICIT.contains(intent.getAction())) return;
        MicroG g = get();
        if (g == null) return;
        asked("broadcasts", intent.getAction(), byApp(from));
        if (remote()) { Ipc.broadcast(GooglePackages.GMS, new Intent(intent).setPackage(GooglePackages.GMS)); return; }
        g.deliver(intent, from != null && GooglePackages.GMS.equals(from.getPackageName()));
    }
    private void deliver(Intent intent, boolean internal) {
        for (Receiver r : receivers) {
            if (!r.info.enabled || (!internal && !r.info.exported)) continue;
            boolean takes = false;
            if (intent.getComponent() != null) takes = r.info.name.equals(intent.getComponent().getClassName());
            else for (IntentFilter f : r.filters) if (f.hasAction(intent.getAction()) && f.matchCategories(intent.getCategories()) == null) takes = true;
            if (!takes) continue;
            final Intent copy = new Intent(intent);
            Later.onMain(() -> {
                try {
                    BroadcastReceiver b = (BroadcastReceiver) loader().loadClass(r.info.name).newInstance();
                    b.onReceive(application(), copy);
                } catch (Throwable t) { android.util.Log.e("MicroG", "Receiver " + r.info.name + " failed on " + copy.getAction(), t); }
            });
        }
    }
    /*
     * microG's device registration (its check-in) on, unless the user has set it in microG's settings: Play Store has no
     * Android ID without a check-in, and every request of its front page was refused ("Server error", package 570); microG keeps
     * it off until it is turned on, which no one who starts Play Store through Megler would know to do. Set before the boot's
     * BOOT_COMPLETED, which the check-in trigger reads it for, in the preferences microG reads (its default ones, in the
     * services' shared folder: every app's microG sees it). Google's own Play services registers the device itself.
     */
    private void registrationOn() {
        if (!microg()) return;
        SharedPreferences p = context.getSharedPreferences(GooglePackages.GMS + "_preferences", 0);
        if (p.contains("checkin_enable_service")) return;
        p.edit().putBoolean("checkin_enable_service", true).commit();
        android.util.Log.i("MicroG", "device registration turned on (checkin_enable_service), as Play Store needs it; microG's settings turn it off");
    }
    /** GmsCore's service that keeps the connection cloud messages come over (mtalk.google.com), in one of its own processes on Android from the phone's start on. */
    private static final String MESSAGES = "com.google.android.gms.gcm.GcmService";
    /**
     * What an app needs of that boot at each of its starts: the connection, which their boot work has made, for the messages
     * of an app that takes any -- a service of Firebase's kind or a receiver of Google Cloud Messaging's in its manifest. (The app
     * itself has it made only where it asks for a new token, which it seldom does: WhatsApp and Spotify never were connected
     * without that work.)
     */
    private void messages() {
        boolean takes = takes(Manifest.services, "com.google.firebase.MESSAGING_EVENT") || takes(Manifest.receivers, "com.google.android.c2dm.intent.RECEIVE");
        android.util.Log.i("MicroG", "Google Play services: " + (takes ? "the connection for the app's cloud messages is asked for" : "the app takes no cloud messages, no connection is made for them"));
        if (takes) start(context, new Intent().setClassName(GooglePackages.GMS, MESSAGES));
    }
    private static boolean takes(List<Manifest.Component> list, String action) {
        for (Manifest.Component c : list) for (Manifest.Filter f : c.filters) if (f.actions.contains(action)) return true;
        return false;
    }
    /**
     * Android's boot as microG would have heard it: BOOT_COMPLETED to its receivers that list it, once in each process that
     * hosts it, when microG's code first runs there (its Application is made: an app that only asks whether microG is there
     * does not load it). Each looks at its own setting: the check-in's (TriggerReceiver) checks in when device registration is on and
     * the last check-in is over twelve hours old; the others (cloud messaging, exposure notifications) do nothing while they
     * are off, as they are until the user turns them on.
     */
    private void boot() {
        /*
         * The flag gms-no-boot (an app's own, to compare on a phone): no boot of theirs in this app's process. Google's own Play
         * services start their modules' boot work from BOOT_COMPLETED (ModuleInitializer: Nearby's mediums, presence and
         * sharing, eSIM, TrustedTime, Tap and Pay, Wearable...), which on Android runs once in their own processes and here in
         * every app's that hosts them: in Asphalt 9's (0.1.0.841) some 70 of their services were bound, their threads, heap and
         * code among the game's in its 2 GB of addresses. Their check-in is the boot's too: an app with the flag has the Android
         * ID that another app's (Play Store's) check-in left in the services' shared folder.
         */
        if (Native.flag("gms-no-boot") && !GooglePackages.GMS.equals(android.app.ActivityThread.currentPackageName())) {
            android.util.Log.i("MicroG", "Google Play services are not told of Android's boot in the process of "
                + android.app.ActivityThread.currentPackageName() + " (the flag gms-no-boot): their modules' boot work and their check-in are not run here");
            return;
        }
        // (Done today by another app, or by this one: the core says, when it is asked for this flag -- drivers/mg_java.c, gms_boot_messages.)
        // (Nor for an app that is started for its messages alone, for a minute and out of sight: megler.Push.)
        if (Push.alone()) return;
        if (Native.flag("gms-boot-messages")) { messages(); return; }
        registrationOn();
        for (Receiver r : receivers) {
            if (!r.info.enabled) continue;
            for (IntentFilter f : r.filters) if (f.hasAction(Intent.ACTION_BOOT_COMPLETED)) {
                deliver(new Intent(Intent.ACTION_BOOT_COMPLETED).setComponent(new ComponentName(GooglePackages.GMS, r.info.name)), true);
                break;
            }
            // Google's GmsCore starts its device registration from CHECKIN, not BOOT_COMPLETED.
            // Send the same trigger Android's checkin scheduler sends after boot. The receiver
            // decides whether a checkin is due and obtains the ID from Google's server.
            if ("com.google.android.gms.checkin.CheckinServiceTriggerReceiver".equals(r.info.name)) {
                for (IntentFilter f : r.filters) if (f.hasAction("android.server.checkin.CHECKIN")) {
                    deliver(new Intent("android.server.checkin.CHECKIN")
                            .setComponent(new ComponentName(GooglePackages.GMS, r.info.name)), true);
                    break;
                }
            }
        }
    }

    /*
     * What is asked of Google Play services hosted here, and by whom: the app's own code, or their own (their boot work,
     * their modules, their services binding each other). Which of their services, providers and broadcasts an app needs of
     * them is what a process of their own would have to serve it across processes; the rest is their own work, which would
     * stay in their process. Each new pair is a line ("asked of Google Play services by the app: binds ..."), and a summary
     * of all of them is said a minute after the first ask and five minutes after it.
     */
    private static final LinkedHashMap<String, Boolean> sAsked = new LinkedHashMap<>();
    private static boolean sAskedSummary;
    static void asked(String kind, String what, boolean byApp) {
        String key = kind + " " + what;
        synchronized (sAsked) {
            Boolean was = sAsked.get(key);
            if (was != null && (was == byApp || !byApp)) return;
            // (one asked by both is the app's: the app needs it of them wherever they run)
            sAsked.put(key, byApp);
            if (!sAskedSummary) {
                sAskedSummary = true;
                Handler h = new Handler(Looper.getMainLooper());
                h.postDelayed(MicroG::sayAsked, 60000);
                h.postDelayed(MicroG::sayAsked, 300000);
            }
        }
        android.util.Log.i("MicroG", "asked of Google Play services by " + (byApp ? "the app" : "their own code") + ": " + key);
    }
    private static void sayAsked() {
        StringBuilder app = new StringBuilder(), own = new StringBuilder();
        int na = 0, no = 0;
        synchronized (sAsked) {
            for (Map.Entry<String, Boolean> e : sAsked.entrySet()) {
                StringBuilder b = e.getValue() ? app : own;
                b.append(b.length() > 0 ? "; " : "").append(e.getKey().replace("com.google.android.gms.", "~."));
                if (e.getValue()) na++; else no++;
            }
        }
        android.util.Log.i("MicroG", "Google Play services hosted in " + android.app.ActivityThread.currentPackageName() + ": " + na
            + " things asked of them by the app (" + app + "), " + no + " by their own code (" + own + ")");
    }
    /* Whether the app's code asks through `from`: not Google Play services' own context, and not their code up the stack (their
       code sends many a broadcast through the app's context, which their package context wraps). */
    private static boolean byApp(Context from) {
        return (from == null || !GooglePackages.GMS.equals(from.getPackageName())) && !calledByHosted();
    }
    /* The service an intent is bound or started for, as the summary says it: its action or data, and the service. */
    private static String askedName(Intent i, String service) {
        String what = i.getData() != null && "chimera-action".equals(i.getData().getScheme()) ? i.getData().getSchemeSpecificPart()
            : i.getAction() != null ? i.getAction() : "(by its name)";
        return what + " -> " + service.substring(service.lastIndexOf('.') + 1);
    }

    /*
     * Google Play services in a process of their own (the flag gms-process, docs/MICROG.md "A process of their own"): their
     * package's own process, started out of sight, runs them as the app it is, and an app's bindings, starts, broadcasts and
     * provider calls go there over a channel (megler.Ipc); none of their code runs in the app (but for their activities,
     * which do as before, and their code that the app's own asks for, a remote context's class loader). Their manifest is
     * still read here, to tell what is theirs -- not their code.
     */
    static boolean remote() {
        Boolean settled = sRemote;
        return settled != null ? settled : settleRemote();
    }
    /*
     * Settled at the first ask and once for the process -- some of their services here and some there would be two of them for one
     * app: there, where their package's process has said that it takes channels (Ipc.hostLevel); else here, and that process is
     * asked later, for the apps that start after this one.
     *
     * An app goes that way by the flag, or because its addresses ran out in an earlier run with their code in it (Native.gmsApart):
     * for that one their process is waited for where it has said nothing yet, as the app would end here once more. Not Google's own
     * apps, whose sign-in and store have been run in the one way alone.
     */
    private static volatile Boolean sRemote;
    private static synchronized boolean settleRemote() {
        if (sRemote != null) return sRemote;
        final String me = Native.packageName();
        if (GooglePackages.GMS.equals(me)) return sRemote = false;
        final boolean flag = Native.flag("gms-process"), needs = !flag && !me.startsWith("com.google.") && !"com.android.vending".equals(me) && Native.gmsApart(0);
        if (!flag && !needs) return sRemote = false;
        if (!installed()) return false;     // (they may be installed while this app runs)
        if (needs) Native.gmsApart(1);
        int level = Ipc.hostLevel(GooglePackages.GMS);
        if (level == 0 && needs) level = Ipc.askNow(GooglePackages.GMS, NEEDS_WAIT_MS);
        if (level == 0) {
            android.util.Log.i("MicroG", "Google Play services run in this app's process: that of their own has not said that it takes channels"
                + " (its package is of an older Megler's, or has not run since it was installed)");
            Ipc.askLater(GooglePackages.GMS);
        }
        return sRemote = level > 0;
    }
    private static final int NEEDS_WAIT_MS = 12000;
    /**
     * Their own process was asked for and did not come: they run in this app's from here on, as without the flag, and what waited
     * for that process is asked here (Ipc.hostedHere). What it said of itself is taken back, and it is asked again later.
     */
    static void hostHere() {
        synchronized (MicroG.class) {
            if (sRemote == null || !sRemote) return;
            sRemote = false;
            if (instance != null) instance.runsHere();
        }
        android.util.Log.w("MicroG", "Google Play services' own process is not to be had: they run in this app's process from here on");
        Ipc.hostGone(GooglePackages.GMS);
    }
    private void runsHere() {
        if (microg()) return;
        info.applicationInfo.processName = Processes.own();
        Native.gmsApart(2);
        android.util.Log.i("MicroG", "Google Play services' application runs in this process, " + info.applicationInfo.processName + ", as its main one");
    }
    private static Intent theirs(Intent i) {
        Intent copy = new Intent(i);
        if (copy.getComponent() == null && copy.getPackage() == null) copy.setPackage(GooglePackages.GMS);
        return copy;
    }

    public static boolean bind(Context from, Intent intent, ServiceConnection conn) {
        if (!mayBeGms(intent)) return false;
        // (The app's own binding of Google Play services' location API settles Google Location Accuracy: megler.LocationAccuracy.)
        LocationAccuracy.bound(from, intent.getAction());
        MicroG g = get(); Entry e = g == null ? null : g.find(intent, GooglePackages.GMS.equals(from.getPackageName()));
        if (e == null) {
            // a binding meant for Google Play services that none of its services takes: said, as the caller often says only that
            // it could not bind (its authenticator: "Unable to bind to auth delegate service")
            ComponentName c = intent == null ? null : intent.getComponent();
            if (g != null && c != null && (GooglePackages.GMS.equals(c.getPackageName()) || c.getClassName().startsWith("com.google.android.gms.")))
                android.util.Log.w("MicroG", "no service of Google Play services binds " + c.flattenToShortString() + " for " + from.getPackageName()
                    + (g.info.applicationInfo.enabled ? "" : ": the package is disabled"));
            return false;
        }
        // (Google's on-device search index is not started in an app's process: icingRefused.)
        if (icingRefused(intent, e.info.name)) return false;
        asked("binds", askedName(intent, e.info.name), byApp(from));
        if (remote()) return Ipc.bind(from, theirs(intent), conn, own(from));
        Intent copy = new Intent(intent);
        Binding pending = new Binding(null, copy);
        // which service an action is bound to, once each: what a client's "Unexpected service id" (a broker that does not
        // serve the API asked of it) is to be read against
        if (intent.getComponent() == null && intent.getAction() != null && g.boundActions.add(intent.getAction()))
            android.util.Log.i("MicroG", "binding " + intent.getAction() + ": " + e.info.name);
        // and a service bound by its name, once each, with the thread that asks: Google Maps' GoogleAuthUtil binds their
        // GetToken so, on a thread of its own, and the binding's work then waits for the main thread (its "bound" line)
        else if (intent.getComponent() != null && g.boundActions.add(e.info.name))
            android.util.Log.i("MicroG", "binding " + e.info.name + " by its name, asked on " + Thread.currentThread().getName());
        synchronized (g.bindings) {
            ArrayList<Binding> list = g.bindings.get(conn);
            if (list == null) { list = new ArrayList<>(); g.bindings.put(conn, list); }
            list.add(pending);
        }
        Later.answer(elsewhere -> g.give(e, copy, conn, pending, elsewhere));
        return true;
    }
    /*
     * A binding made and its asker told: on the main thread or, `elsewhere`, on a thread of theirs while the main one stands in a wait (megler.Later). False there: it was not told, for it went wrong -- a connection that
     * looks which thread it is told on (the measurement library's, "must be called on the main thread"), a service that will not be made there --, and the main thread is to do what is left of it.
     */
    private boolean pending(ServiceConnection conn, Binding pending) {
        ArrayList<Binding> list = bindings.get(conn);
        return list != null && list.contains(pending);
    }
    private boolean give(Entry e, Intent intent, ServiceConnection conn, Binding pending, boolean elsewhere) {
        final ComponentName name = new ComponentName(GooglePackages.GMS, e.info.name);
        final String key = bindKey(intent);
        synchronized (bindings) { if (!pending(conn, pending)) return true; }
        try {
            final IBinder binder;
            synchronized (making) {
                if (pending.running == null) {
                    final long began = SystemClock.uptimeMillis();
                    Running r = create(e);
                    if (!r.binders.containsKey(key)) {
                        final long made = SystemClock.uptimeMillis();
                        r.binders.put(key, r.service.onBind(intent));
                        final long bound = SystemClock.uptimeMillis();
                        android.util.Log.i("MicroG", "bound " + e.info.name + " for " + key + (bound - began < 20 ? "" : ", in " + (bound - began) + " ms on " + Thread.currentThread().getName()
                            + (r.took == null ? "" : " (their application " + r.took[0] + ", its class " + r.took[1] + ", made " + r.took[2] + ", bound " + (bound - made) + ")")));
                        r.took = null;
                    }
                    synchronized (bindings) {
                        if (!pending(conn, pending)) { destroyIfUnused(r); return true; }
                        r.clients++; pending.running = r;
                    }
                }
                binder = pending.running.binders.get(key);
            }
            // (Bound again with the same connection: one that has the binder already is not told of it once more, as on Android.)
            if (binder != null) synchronized (bindings) {
                final ArrayList<Binding> list = bindings.get(conn);
                if (list != null) for (Binding b : list) if (b.told == binder) return true;
            }
            if (binder == null) conn.onNullBinding(name); else conn.onServiceConnected(name, binder);
            pending.told = binder;
        } catch (Throwable t) {
            if (elsewhere) {
                if (!(t instanceof NotRestartedYet)) synchronized (failedAt) { failedAt.remove(e.info.name); }
                android.util.Log.i("MicroG", "Binding " + e.info.name + " on another thread than the main one: " + t + "; it is done there after all");
                return false;
            }
            if (!(t instanceof NotRestartedYet)) android.util.Log.e("MicroG", "Binding " + e.info.name + " failed", t);
            synchronized (bindings) { if (!pending(conn, pending)) return true; }
            conn.onNullBinding(name);
        }
        return true;
    }
    /*
     * Which bindings of a service share one binder: those whose intents are the same as Android's Intent.filterEquals has it
     * (its action, data, type, identifier and categories; not its extras), for each of which Android calls onBind once. They
     * were told apart by the action alone. GmsCore's container services (GmsApiService, the bound brokers) serve every API of
     * the modules they hold, one broker each, and the intent a client is given for an API (the chimera provider's dynamic
     * lookup) is told from another's by more than its action: a broker made for one API was handed to clients of others, and
     * refused them ("Unexpected service id: 343" to GoogleAuth.API, 40, 41, 270...) -- Google Play services' own sign-in did
     * not connect, and WhatsApp's search for its Google Drive backup failed until it took too long.
     */
    public static String bindKey(Intent i) {
        StringBuilder k = new StringBuilder();
        k.append(i.getAction() == null ? "" : i.getAction());
        if (i.getData() != null) k.append(" data=").append(i.getData());
        if (i.getType() != null) k.append(" type=").append(i.getType());
        String id = identifierOf(i);
        if (id != null) k.append(" id=").append(id);
        if (i.getCategories() != null && !i.getCategories().isEmpty()) {
            java.util.TreeSet<String> c = new java.util.TreeSet<>(i.getCategories());
            k.append(" categories=").append(c);
        }
        return k.toString();
    }
    private static String identifierOf(Intent i) {
        try { return (String) Intent.class.getMethod("getIdentifier").invoke(i); } catch (Throwable t) { return null; }
    }
    public static boolean unbind(ServiceConnection conn) {
        if (Ipc.unbind(conn)) return true;   // (bound in their own process, as bind does where they run there)
        // (Nothing is bound to GmsCore before it was read: Android System WebView's unbinding of its own service had Aurora
        // Store read it whole, 4.5 s on a Lumia 650.)
        MicroG g = loaded(); if (g == null) return false;
        ArrayList<Binding> list;
        synchronized (g.bindings) { list = g.bindings.remove(conn); }
        if (list == null || list.isEmpty()) return false;
        // (Under `making`, as a stop below: an answer may be given on a thread of theirs meanwhile (give, `elsewhere`), which finds the service there and is not yet counted among its clients. The last one's
        // going ended it then, and the new client had a dead service's binder.)
        new Handler(Looper.getMainLooper()).post(() -> {
            synchronized (g.making) {
                for (Binding b : list) {
                    if (b.running == null) continue;
                    final boolean last;
                    synchronized (g.bindings) { last = --b.running.clients == 0; }
                    if (last) {
                        b.running.service.onUnbind(b.intent); b.running.binders.clear();
                        g.destroyIfUnused(b.running);
                    }
                }
            }
        });
        return true;
    }
    private void destroyIfUnused(Running r) {
        if (!r.started && r.clients == 0) {
            synchronized (running) { running.values().remove(r); }
            try { r.service.onDestroy(); }
            catch (Processes.Exited e) { throw e; }
            catch (Throwable t) { android.util.Log.e("MicroG", "onDestroy of a service failed", t); }
            finally {
                try { r.service.meglerEnded(); } catch (Throwable t) { android.util.Log.e("MicroG", "foreground end of a service failed", t); }
            }
        }
    }
    /*
     * The starts of GmsCore's services by what they were started for, over ten seconds: one asked for a hundred times is said
     * (three times at most for each), with what asked -- GmsCore's code asking itself for the same work without end, as its
     * module scans did (MODULE_SCAN, five a second, in every app that hosts it), is otherwise seen only as garbage and time.
     */
    private static final HashMap<String, long[]> sStarts = new HashMap<>();
    private static void countStart(Intent intent, String service) {
        String key = (intent.getAction() != null ? intent.getAction() : "(no action)") + " -> " + service;
        long now = SystemClock.uptimeMillis();
        long[] c;
        boolean say;
        synchronized (sStarts) {
            c = sStarts.get(key);
            if (c == null) sStarts.put(key, c = new long[] { now, 0, 0 });
            if (now - c[0] > 10000) { c[0] = now; c[1] = 0; }
            say = ++c[1] == 100 && c[2]++ < 3;
        }
        if (say) android.util.Log.w("MicroG", "Google Play services asked for " + key + " 100 times in " + (now - c[0]) + " ms: the same work again and again",
                                    new Throwable("asked by"));
    }
    public static ComponentName start(Context from, Intent intent) {
        if (!mayBeGms(intent)) return null;
        MicroG g = get(); Entry e = g == null ? null : g.find(intent, GooglePackages.GMS.equals(from.getPackageName()));
        if (e == null || icingRefused(intent, e.info.name)) return null;
        countStart(intent, e.info.name);
        asked("starts", askedName(intent, e.info.name), byApp(from));
        if (remote()) {
            Ipc.start(GooglePackages.GMS, theirs(intent));
            return new ComponentName(GooglePackages.GMS, e.info.name);
        }
        Intent copy = new Intent(intent);
        synchronized (g.running) {
            Integer n = g.starting.get(e.info.name);
            g.starting.put(e.info.name, n == null ? 1 : n + 1);
            Services.postStart(g.startIds, e.info.name, Later::onMain, id -> {
                try { Running r = g.create(e); r.started = true; r.starts++; r.service.onStartCommand(copy, 0, id); }
                catch (Throwable t) { if (!(t instanceof NotRestartedYet)) android.util.Log.e("MicroG", "Starting " + e.info.name + " failed", t); }
                finally {
                    synchronized (g.running) {
                        Integer left = g.starting.get(e.info.name);
                        if (left != null && left <= 1) g.starting.remove(e.info.name);
                        else if (left != null) g.starting.put(e.info.name, left - 1);
                    }
                }
            });
        }
        return new ComponentName(GooglePackages.GMS, e.info.name);
    }
    /* Android stops a service on its process's main thread, whichever thread asked, and later, never inside the call that asked
       (a service may stop itself in onStartCommand and go on with it): GmsCore's IndexWorkerChimeraService checks the thread in
       onDestroy, and Play Store's background stop of it ended Play Store. */
    static void onMain(Runnable r) { new Handler(Looper.getMainLooper()).post(r); }
    /* (Only a GmsCore read already can have services running: an app's own stops never read it. Fennec's stopSelf of its child
       service read GmsCore whole, 204 ms, issue #32.) */
    public static boolean stop(Intent intent) {
        MicroG g = loaded(); Entry e = g == null ? null : g.find(intent, true);
        if (e == null) return false;
        if (remote()) { Ipc.stop(GooglePackages.GMS, theirs(intent)); return true; }
        synchronized (g.running) {
            Integer pending = g.starting.get(e.info.name);
            if ((pending == null || pending <= 0) && g.running.get(e.info.name) == null) return false;
            Later.onMain(() -> {
                synchronized (g.making) {
                    Running r;
                    synchronized (g.running) { r = g.running.get(e.info.name); }
                    if (r != null) { r.started = false; g.destroyIfUnused(r); }
                }
            });
        }
        return true;
    }
    /** Service.stopSelfResult for GmsCore's services: 1 when it stops, 0 when a later start keeps it, -1 when it is none of theirs running here. */
    public static int stopSelf(Service service, int id) {
        MicroG g = loaded(); if (g == null) return -1;
        String name = null; Running found = null;
        synchronized (g.running) { for (Map.Entry<String, Running> x : g.running.entrySet()) if (x.getValue().service == service) { name = x.getKey(); found = x.getValue(); } }
        if (found == null) return -1;
        final Running r = found;
        return Services.postStop(g.startIds, name, id, () -> {
            synchronized (g.making) {
                boolean still;
                synchronized (g.running) { still = g.running.containsValue(r); }
                if (still) { r.started = false; g.destroyIfUnused(r); }
            }
        }) ? 1 : 0;
    }
    /** The attribution tag of Google Play services' package context where none was asked for, given only where the user lets
     *  their own features have the location (PackageContext.getAttributionTag). */
    static final String DEFAULT_ATTRIBUTION_TAG = "megler.app";
    /* The identity of a location request of Google Play services' own, which their location service checks (gerz.h): made of
       the context's tag by ClientIdentity.c(Context). The name is kept in their code; the method's is not. */
    private static final String IDENTITY = "com.google.android.gms.libs.identity.ClientIdentity";
    /** Whether the tag is asked for on this thread to make such an identity: looked at only until the user has been asked. */
    private static boolean forIdentity() {
        if (Permissions.gmsAsked()) return false;
        for (StackTraceElement e : new Throwable().getStackTrace()) if (IDENTITY.equals(e.getClassName())) return true;
        return false;
    }
    /* A package context's attribution context: that context in everything but its tag. */
    private static final class Attributed extends ContextWrapper {
        private final String tag;
        Attributed(Context base, String tag) { super(base); this.tag = tag; }
        @Override public String getAttributionTag() { return tag; }
        @Override public android.content.AttributionSource getAttributionSource() { return ContextImpl.attributionOf(this); }
        @Override public Context createAttributionContext(String other) { return getBaseContext().createAttributionContext(other); }
    }
    private static final java.util.concurrent.atomic.AtomicBoolean classLoaderSaid = new java.util.concurrent.atomic.AtomicBoolean();
    /* Its preferences by name, those of the device-protected storage and the others: one object a file, whichever of its contexts asks (android.content.MeglerSharedPreferences.of). */
    private final HashMap<String, SharedPreferences> prefs = new HashMap<>(), devicePrefs = new HashMap<>();
    private volatile File credentialData, deviceData;
    private final class PackageContext extends ContextWrapper {
        private final Theirs resources;
        private final boolean deviceProtected;
        final boolean isLent;   /* the app's code has it (MicroG.lent) */
        PackageContext(Theirs r) { this(r, false, false); }
        private PackageContext(Theirs r, boolean deviceProtected, boolean isLent) {
            super(ContextImpl.app());
            resources = r;
            this.deviceProtected = deviceProtected;
            this.isLent = isLent;
        }
        PackageContext lent() { return new PackageContext(resources, deviceProtected, true); }
        /*
         * A resolver of its own where their services run in a process of their own: what their screens ask of their providers
         * they ask as themselves (own). Else the app's, as ever.
         */
        private android.content.ContentResolver resolver;
        @Override public synchronized android.content.ContentResolver getContentResolver() {
            if (isLent || !remote()) return super.getContentResolver();
            if (resolver == null) resolver = new android.content.ContentResolver(this);
            return resolver;
        }
        /*
         * A context of another configuration -- AppCompat's attachBaseContext2 wraps an activity's base in one where the app's
         * night mode or locales differ, Compose and Google Play services' own code make them for a locale -- is this package's
         * resources under that configuration, and this context in all else. It was the app's: ContextWrapper asks its base,
         * the app's ContextImpl, and Google Play services' activities and services hosted here were given the app's resources
         * there, its drawables and strings under their numbers, or none.
         */
        @Override public Context createConfigurationContext(Configuration c) {
            Resources r = resources.get();
            Configuration config = new Configuration(r.getConfiguration());
            if (c != null) config.updateFrom(c);
            return new PackageContext(new Theirs(new Resources(r.getAssets(), r.getDisplayMetrics(), config)), deviceProtected, isLent);
        }
        /*
         * A theme of their own, as Android's ContextImpl has: of their resources, the platform's default for their target
         * (Theme.DeviceDefault.Light.DarkActionBar) unless one was set. ContextWrapper asked the app's ContextImpl, whose theme
         * is the app's own, of the app's resources, and every activity of theirs hosted here began from a copy of it
         * (ContextThemeWrapper.initializeTheme copies its base's before it applies the activity's): the app's attributes, under
         * their numbers in the app's package, stood in theirs wherever their own theme set none under those numbers.
         */
        private Resources.Theme theme;
        private int themeId;
        @Override public synchronized void setTheme(int resid) { if (themeId != resid) { themeId = resid; theme = null; } }
        @Override public synchronized int getThemeResId() { return themeId; }
        @Override public synchronized Resources.Theme getTheme() {
            if (theme == null) {
                theme = resources.get().newTheme();
                theme.applyStyle(themeId != 0 ? themeId : IR.style.Theme_DeviceDefault_Light_DarkActionBar, true);
            }
            return theme;
        }
        @Override public String getPackageName() { return GooglePackages.GMS; }
        /* (Lent to the app's code, it is their package opened by the app, whose operations are named by the app's: AppOpsManager.checkPackage.) */
        @Override public String getOpPackageName() { return isLent ? Native.packageName() : getPackageName(); }
        @Override public String getBasePackageName() { return getOpPackageName(); }
        /* Google Play services' own, as their context on a phone has it: their package and this context's tag. */
        @Override public android.content.AttributionSource getAttributionSource() { return ContextImpl.attributionOf(this); }
        /*
         * Google Play services' own location requests must carry an attribution tag of their own on Android 11 and later
         * (GmsCore's gerz.h: "internal location usage has a forbidden attribution tag", null among the forbidden), and the
         * identity of such a request is made of this context's tag (ClientIdentity.c). On a phone a request made through this
         * context in an app's process is the app's, another uid's; here the app and Google Play services are one, so it is
         * taken for Google Play services' own. Most are: their own features in every app's process -- personal safety,
         * semantic location, place suggestions (20 apps' logs of 0.1.0.681, 1110) -- besides the my-location layer of
         * Google's maps (Transit, 0.1.0.679). A context with no tag of its own answers DEFAULT_ATTRIBUTION_TAG, none of the
         * forbidden, only where the user lets their features have the location (Permissions.gmsLocation: one answer for
         * every app, kept by Megler); null otherwise, and the request is refused, as before. The user is asked the first
         * time such an identity is made with no answer (Permissions.askGmsLocation: once in this process, over the app, on
         * a thread of its own; this one is told null meanwhile). An attribution context keeps its own tag (Attributed).
         */
        @Override public String getAttributionTag() {
            if (isLent) return null;    // (the app's, another uid's than theirs in their process)
            int s = Permissions.gmsLocation();
            if (s == Permissions.ALLOWED) return DEFAULT_ATTRIBUTION_TAG;
            if (s == Permissions.UNDECIDED && forIdentity()) Permissions.askGmsLocation();
            return null;
        }
        @Override public ApplicationInfo getApplicationInfo() { return info.applicationInfo; }
        @Override public String getPackageCodePath() { return APK; }
        @Override public String getPackageResourcePath() { return APK; }
        /* (Their code in the app's own process: the app's code that asks for it -- a remote context's code, as ProviderInstaller's
           fallback and the dynamite loader's first version take it -- would need it there even with their services elsewhere.) */
        @Override public ClassLoader getClassLoader() {
            if (!calledByHosted() && classLoaderSaid.compareAndSet(false, true))
                android.util.Log.i("MicroG", "Google Play services' class loader asked for by the app's code", new Throwable("asked by"));
            return loader();
        }
        @Override public Context getApplicationContext() {
            if (isLent) return this;   // (their Application is theirs: none of it is in the app's process on a phone)
            Application a = application != null ? application : attached; return a == null ? this : a;
        }
        @Override public Resources getResources() { return resources.get(); }
        @Override public AssetManager getAssets() { return resources.assets; }
        /* (Its folder is looked for once, not at every question of one in it.) */
        @Override public File getDataDir() {
            File data = deviceProtected ? deviceData : credentialData;
            if (data != null) return data;
            data = new File(info.applicationInfo.dataDir);
            if (deviceProtected) data = new File(data, "device_protected");
            data.mkdirs();
            if (deviceProtected) deviceData = data;
            else credentialData = data;
            return data;
        }
        private File dir(String name) { File f = new File(getDataDir(), name); f.mkdirs(); return f; }
        @Override public File getDatabasePath(String name) { return name.startsWith("/") ? Context.meglerDatabaseAt(name) : new File(dir("databases"), name); }
        @Override public boolean isDeviceProtectedStorage() { return deviceProtected; }
        @Override public boolean isCredentialProtectedStorage() { return !deviceProtected; }
        @Override public Context createDeviceProtectedStorageContext() { return deviceProtected ? this : new PackageContext(resources, true, isLent); }
        @Override public Context createCredentialProtectedStorageContext() { return deviceProtected ? new PackageContext(resources, false, isLent) : this; }
        @Override public File getFilesDir() { return dir("files"); }
        @Override public File getCacheDir() { return dir("cache"); }
        @Override public File getDir(String name, int mode) { return dir("app_" + name); }
        @Override public File getSharedPreferencesPath(String name) { return new File(dir("shared_prefs"), name + ".xml"); }
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return android.content.MeglerSharedPreferences.named(deviceProtected ? devicePrefs : prefs, this, name);
        }
        @Override public void meglerForgetPreferences(String name) {
            final HashMap<String, SharedPreferences> known = deviceProtected ? devicePrefs : prefs;
            synchronized (known) { known.remove(name); }
        }
        /* (Of its own files: the wrapper's would ask the app's context.) */
        @Override public boolean deleteSharedPreferences(String name) { return android.content.MeglerSharedPreferences.delete(this, name); }
        @Override public boolean moveSharedPreferencesFrom(Context from, String name) { return android.content.MeglerSharedPreferences.move(from, this, name); }
        @Override public boolean moveDatabaseFrom(Context from, String name) { return android.content.MeglerSharedPreferences.moveFiles(from.getDatabasePath(name), getDatabasePath(name)) != -1; }
        @Override public Context createPackageContext(String pkg, int flags) throws PackageManager.NameNotFoundException {
            return getPackageName().equals(pkg) ? this : super.createPackageContext(pkg, flags);
        }
        // An attribution context and a split's are this package's still: Context's own wrapper asks its base, which here is the
        // app's, and Google Play services 26, which makes an attribution context for much of its work, then bound its own
        // services as the app (Play Store's sign-in: "Unable to bind to auth delegate service"). An attribution context is this
        // one with its tag (Attributed), which GmsCore's location service wants of its own requests: without it each was
        // refused, "internal location usage has a forbidden attribution tag \"null\"" (Weather Channel, package 505).
        @Override public Context createAttributionContext(String tag) { return tag == null ? this : new Attributed(this, tag); }
        @Override public Context createContextForSplit(String split) { return this; }
        @Override public boolean bindService(Intent i, ServiceConnection c, int flags) { return Services.bind(this, i, c, flags); }
        @Override public ComponentName startService(Intent i) { return Services.start(this, i); }
        @Override public boolean stopService(Intent i) { return Services.stop(i); }
        @Override public ComponentName startForegroundService(Intent i) { return Services.start(this, i); }
        @Override public void sendBroadcast(Intent i) { Broadcasts.sendFrom(this, i, null, null); }
        @Override public void sendBroadcast(Intent i, String permission) { Broadcasts.sendFrom(this, i, permission, null); }
        @Override public void sendOrderedBroadcast(Intent i, String permission) { Broadcasts.sendOrderedFrom(this, i, permission, null, null, null, 0, null, null); }
        // Google Play services holds its permissions as a phone's system app does, whatever the app it is in holds: its own
        // checks (the location it uses for itself, the accounts, the text messages its SMS Retriever hears) are its own. The
        // app's context answers for the app (megler.Permissions); this one, a wrapper of it, would have answered for the app too.
        @Override public int checkPermission(String permission, int pid, int uid) { return PackageManager.PERMISSION_GRANTED; }
    }
}

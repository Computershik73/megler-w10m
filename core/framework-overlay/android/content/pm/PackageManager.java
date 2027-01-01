// Overlay: PackageManager must supply its installer even when there are no
// installation sessions. F-Droid registers callbacks during startup.
// And hasSystemFeature says what cameras the phone has (android.hardware.camera,
// .any, .front, .autofocus, .flash), from the shell's (megler.CameraNative): the
// original said no camera at all, and a scanner that asks before it opens one
// (VK mp3 mod's QR sign-in among them) would not offer to scan. Likewise the
// location (android.hardware.location, .gps, .network), wherever the shell can
// find the phone (megler.LocationNative). And a fingerprint sensor (android.hardware.fingerprint)
// where Windows Hello can check the user (megler.Biometrics). And Bluetooth and Bluetooth LE
// (android.hardware.bluetooth, .bluetooth_le) where the phone has a radio for LE's central side (megler.Bluetooth). And NFC
// (android.hardware.nfc, .nfc.any) and its host card emulation (.nfc.hce) where the phone has them (megler.Nfc). And getSystemAvailableFeatures lists those same
// features and the OpenGL ES version, and getSystemSharedLibraryNames the legacy
// Apache HTTP client and android.test.base, where both said nothing.
// And getPackageInfo names the app's split APKs (splitNames, splitRevisionCodes),
// as ApplicationInfo does: an app in several APKs that checks for its splits by
// this way of asking found none, where the original left them empty. Its version
// is the manifest's, but for Play Store's under a flag that tests its own updates
// (megler.GooglePackages.ownVersionCode).
// And the other apps the phone has (megler.PhoneApps), which a launcher lists and
// starts: queryIntentActivities of the launcher's intent (MAIN, LAUNCHER) has
// them after the app's own, and getPackageInfo, getApplicationInfo,
// getActivityInfo, getLaunchIntentForPackage, getInstalledPackages,
// getInstalledApplications and getPackageUid know them; the original knew no
// other app. Every activity of theirs that the shell described (each entry of
// a launcher, an alias's too; GET_ACTIVITIES; an intent for their package, or
// for ACTION_CREATE_SHORTCUT), and getDrawable their icons. And canRequestPackageInstalls is true: an app store may hand an APK
// to Megler's installer (megler.Installs), which asks the user. And
// getDefaultActivityIcon is the platform's sym_def_app_icon, where it was a
// transparent colour with no size. And the app's permissions are megler.Permissions':
// checkPermission and getPackageInfo's requestedPermissionsFlags say which it holds
// (every one was granted, whatever its name), getPermissionInfo which are dangerous.
// And getResourcesForApplication("android") is the platform's resources alone, a Resources of their own
// (Resources.meglerPlatform), as Android gives framework-res.apk's: it gave the app's own Resources, to which Google Play
// services' DynamiteLoader then added a module's resources (Resources.addLoaders) over the app's.
// And Android 13's calls with a flags object (ResolveInfoFlags, ComponentInfoFlags, PackageInfoFlags, ApplicationInfoFlags)
// are the calls with an int, the flags passed on: some passed 0 (getInstalledPackages gave no signatures asked for so),
// and queryIntentServices, resolveService, resolveContentProvider, queryBroadcastReceivers, getReceiverInfo,
// getProviderInfo, getPackageUid, getInstalledApplications and queryContentProviders with one were stubs that found
// nothing -- Facebook Lite's queryIntentServices and resolveContentProvider, and Messenger's resolveContentProvider.
// And checkSignatures answers SIGNATURE_UNKNOWN_PACKAGE for a package the phone does not have, where every package matched.
// And queryIntentActivities and resolveActivity answer the intents of Android's documents UI, photo picker and camera app
// (GET_CONTENT, OPEN_DOCUMENT, PICK of pictures, PICK_IMAGES, IMAGE_CAPTURE, VIDEO_CAPTURE) with the system's activity of them
// (megler.Pickers.resolveInfo: com.android.documentsui, com.android.camera2 where there is a camera), as a phone answers:
// they found nothing, and apps that ask before they offer a button ("attach", "take a photo") offered none.
// And the package "android" has the platform's signatures (megler.PlatformSigner: the certificate the platform's resources
// APK is signed with), given as Android gives a package's -- signatures with GET_SIGNATURES, signingInfo with
// GET_SIGNING_CERTIFICATES, null otherwise: its signatures were one of no bytes whatever was asked, and its signingInfo the
// running app's own. microG's location service reads the platform's signatures as certificates for each app it has a
// location for, and the empty one ended every such app's location requests ("CertData to small"; Citymapper, 0.1.0.690).
// And the other apps' services another app may bind (megler.PhoneApps.queryServices, megler.HostedApps, which binds them
// inside this app): queryIntentServices and resolveService find them after the app's own and Google's, getServiceInfo and
// getPackageInfo with GET_SERVICES tell of them, and getResourcesForApplication gives the resources of an app whose service
// runs here. Total Commander lists its plug-ins by their service's action and took each for not installed.
// And queryIntentActivities and resolveActivity of an implicit intent with data (a link, an address, a file of a type) answer
// as startActivity resolves it (megler.Resolver): the app's activities and the other apps' whose filters take it -- path,
// port and type looked at, CATEGORY_DEFAULT with MATCH_DEFAULT_ONLY --, a web link's the apps approved for its domain or else
// the default browser ("com.android.browser" for Windows' own), the one it opens first.
// And the hidden members with a user (getApplicationInfoAsUser, getInstalledApplicationsAsUser, queryIntentActivitiesAsUser,
// resolveActivityAsUser...) are the members without one, as the phone has one user, where they said null or nothing:
// Android's own Settings (AOSP 9, which Megler's package carries) asks for every app, intent and tile as the current user.
// And queryIntentActivities lists every activity of the app's own whose filters take an implicit intent, where it listed the
// first alone, each a system app's (ResolveInfo.system) where the app is one of the platform's own.
// And the default apps and an app's links as Android 9's hidden members tell of them, kept where Megler's own resolution keeps
// them (megler.Defaults' defaults.ini, through megler.Resolver): getDefaultBrowserPackageNameAsUser and
// setDefaultBrowserPackageNameAsUser the default browser (Windows' as com.android.browser, whose ApplicationInfo an app of the
// platform's own gets), getIntentVerificationStatusAsUser and updateIntentVerificationStatusAsUser whether an app opens all
// its links (ALWAYS), none (NEVER) or those of its verified domains (anything else), getPreferredActivities and
// clearPackagePreferredActivities the user's "Always" answers, getAllIntentFilters the app's filters. They said nothing and
// did nothing: Android's own Settings (AOSP 9, which Megler's package carries) shows and changes these in its Default apps and
// an app's Open by default.
// And Megler's text-to-speech engine, a package of the system's (megler.Speech.PACKAGE): queryIntentServices and resolveService
// find its service for the action TTS_SERVICE, after the app's own and the other apps', and queryIntentActivities and
// resolveActivity its activities of TextToSpeech.Engine's ACTION_CHECK_TTS_DATA, INSTALL_TTS_DATA and GET_SAMPLE_TEXT;
// getServiceInfo, getApplicationInfo and getPackageInfo know it. TextToSpeech finds its engine so, as on Android, and found
// none.
// And getText, getDrawable and getXml of a package read that package's resources (resourcesOf), and getResourcesForApplication
// gives those of another app the phone has, read from its APK: Google Play services' injected location settings, which
// Android's Settings reads through PackageItemInfo.loadXmlMetaData, were looked up in the app's own resources, and Settings >
// Location ended on Resources$NotFoundException. getXml answers null, as Android's, where the package or the XML is not there.
// And getServiceInfo knows the WebView package's renderer services (android.webkit.WebViewFactory.meglerRendererService):
// Chromium's child process launcher asks for SandboxedProcessService0 before it binds it, and ended on NameNotFoundException.
package android.content.pm;

import android.content.ComponentName;
import android.content.Intent;
import java.util.ArrayList;
import java.util.List;

/** The one package there is (the app), answered from its manifest. */
public class PackageManager {
    public static final int PERMISSION_GRANTED = 0, PERMISSION_DENIED = -1, SIGNATURE_MATCH = 0, SIGNATURE_NO_MATCH = -3, SIGNATURE_UNKNOWN_PACKAGE = -4;
    public static final int GET_ACTIVITIES = 1, GET_RECEIVERS = 2, GET_SERVICES = 4, GET_PROVIDERS = 8, GET_INSTRUMENTATION = 16, GET_INTENT_FILTERS = 32, GET_SIGNATURES = 64,
        GET_RESOLVED_FILTER = 64, GET_META_DATA = 128, GET_GIDS = 256, GET_DISABLED_COMPONENTS = 512, GET_SHARED_LIBRARY_FILES = 1024, GET_URI_PERMISSION_PATTERNS = 2048,
        GET_PERMISSIONS = 4096, MATCH_UNINSTALLED_PACKAGES = 8192, GET_UNINSTALLED_PACKAGES = 8192, GET_CONFIGURATIONS = 16384, MATCH_DISABLED_UNTIL_USED_COMPONENTS = 32768,
        MATCH_DEFAULT_ONLY = 65536, MATCH_ALL = 131072, MATCH_DIRECT_BOOT_UNAWARE = 262144, MATCH_DIRECT_BOOT_AWARE = 524288, MATCH_SYSTEM_ONLY = 1048576,
        MATCH_DISABLED_COMPONENTS = 512, MATCH_APEX = 1073741824, GET_SIGNING_CERTIFICATES = 134217728, MATCH_DIRECT_BOOT_AUTO = 268435456;
    public static final int COMPONENT_ENABLED_STATE_DEFAULT = 0, COMPONENT_ENABLED_STATE_ENABLED = 1, COMPONENT_ENABLED_STATE_DISABLED = 2, COMPONENT_ENABLED_STATE_DISABLED_USER = 3,
        COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED = 4, DONT_KILL_APP = 1, SYNCHRONOUS = 2, INSTALL_REASON_UNKNOWN = 0, VERIFICATION_ALLOW = 1, CERT_INPUT_SHA256 = 1;
    public static final String FEATURE_TOUCHSCREEN = "android.hardware.touchscreen", FEATURE_TOUCHSCREEN_MULTITOUCH = "android.hardware.touchscreen.multitouch",
        FEATURE_TOUCHSCREEN_MULTITOUCH_DISTINCT = "android.hardware.touchscreen.multitouch.distinct", FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND = "android.hardware.touchscreen.multitouch.jazzhand",
        FEATURE_CAMERA = "android.hardware.camera", FEATURE_CAMERA_ANY = "android.hardware.camera.any", FEATURE_CAMERA_FRONT = "android.hardware.camera.front", FEATURE_CAMERA_FLASH = "android.hardware.camera.flash",
        FEATURE_CAMERA_AUTOFOCUS = "android.hardware.camera.autofocus", FEATURE_TELEPHONY = "android.hardware.telephony", FEATURE_WIFI = "android.hardware.wifi", FEATURE_BLUETOOTH = "android.hardware.bluetooth",
        FEATURE_BLUETOOTH_LE = "android.hardware.bluetooth_le", FEATURE_NFC = "android.hardware.nfc", FEATURE_LOCATION = "android.hardware.location", FEATURE_LOCATION_GPS = "android.hardware.location.gps",
        FEATURE_MICROPHONE = "android.hardware.microphone", FEATURE_SENSOR_ACCELEROMETER = "android.hardware.sensor.accelerometer", FEATURE_SENSOR_GYROSCOPE = "android.hardware.sensor.gyroscope",
        FEATURE_SENSOR_COMPASS = "android.hardware.sensor.compass", FEATURE_LEANBACK = "android.software.leanback", FEATURE_TELEVISION = "android.hardware.type.television",
        FEATURE_WATCH = "android.hardware.type.watch", FEATURE_AUTOMOTIVE = "android.hardware.type.automotive", FEATURE_PC = "android.hardware.type.pc", FEATURE_FINGERPRINT = "android.hardware.fingerprint",
        FEATURE_VULKAN_HARDWARE_LEVEL = "android.hardware.vulkan.level", FEATURE_VULKAN_HARDWARE_VERSION = "android.hardware.vulkan.version", FEATURE_OPENGLES_EXTENSION_PACK = "android.hardware.opengles.aep",
        FEATURE_WEBVIEW = "android.software.webview", FEATURE_FAKETOUCH = "android.hardware.faketouch", FEATURE_SCREEN_PORTRAIT = "android.hardware.screen.portrait",
        FEATURE_SCREEN_LANDSCAPE = "android.hardware.screen.landscape", FEATURE_GAMEPAD = "android.hardware.gamepad", FEATURE_AUDIO_OUTPUT = "android.hardware.audio.output",
        FEATURE_PICTURE_IN_PICTURE = "android.software.picture_in_picture", FEATURE_FREEFORM_WINDOW_MANAGEMENT = "android.software.freeform_window_management",
        FEATURE_EMBEDDED = "android.hardware.type.embedded", FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS = "android.software.activities_on_secondary_displays",
        FEATURE_HARDWARE_KEYSTORE = "android.hardware.hardware_keystore", FEATURE_STRONGBOX_KEYSTORE = "android.hardware.strongbox_keystore", FEATURE_USB_HOST = "android.hardware.usb.host",
        FEATURE_SECURE_LOCK_SCREEN = "android.software.secure_lock_screen", FEATURE_DEVICE_ADMIN = "android.software.device_admin", FEATURE_MANAGED_USERS = "android.software.managed_users",
        FEATURE_APP_WIDGETS = "android.software.app_widgets", FEATURE_HOME_SCREEN = "android.software.home_screen", FEATURE_INPUT_METHODS = "android.software.input_methods",
        FEATURE_LIVE_WALLPAPER = "android.software.live_wallpaper", FEATURE_PRINTING = "android.software.print", FEATURE_BACKUP = "android.software.backup";
    public static final String EXTRA_VERIFICATION_ID = "android.content.pm.extra.VERIFICATION_ID";
    public static class NameNotFoundException extends android.util.AndroidException { public NameNotFoundException() {} public NameNotFoundException(String s) { super(s); } }
    private static PackageManager sSelf;
    /** The one every Context gives: of Android's class of that name, android.app.ApplicationPackageManager. */
    public static synchronized PackageManager self() { if (sSelf == null) sSelf = android.app.ApplicationPackageManager.meglerMake(); return sSelf; }
    private static boolean mine(String pkg) { return pkg != null && pkg.equals(megler.Native.packageName()); }
    /* the process a component names (android:process: ":x" is the app's own "<package>:x"), the app's process when it names none */
    private static String process(megler.Manifest.Component c) { return megler.Manifest.processOf(c); }
    private static ActivityInfo activity(megler.Manifest.Component c) {
        ActivityInfo a = new ActivityInfo();
        a.name = c.name; a.packageName = megler.Native.packageName(); a.theme = c.theme; a.labelRes = c.label; a.nonLocalizedLabel = c.labelText; a.icon = c.icon; a.screenOrientation = c.screenOrientation;
        a.configChanges = c.configChanges; a.launchMode = c.launchMode; a.exported = c.exported; a.enabled = c.enabled; a.metaData = c.metaData; a.parentActivityName = c.parentActivity;
        a.softInputMode = c.windowSoftInputMode; a.processName = process(c); a.taskAffinity = c.taskAffinity;
        a.splitName = c.split;
        a.flags = c.flags;
        return a;
    }
    /** An activity of the app's own as this tells of it (megler.Resolver's too). */
    public static ActivityInfo meglerActivityInfo(megler.Manifest.Component c) { return ownActivity(c); }
    /* (ComponentInfo.enabled is the manifest's word, as on Android; what the app set since is getComponentEnabledSetting's.) */
    private static ActivityInfo ownActivity(megler.Manifest.Component c) { ActivityInfo a = activity(c); a.enabled = enabledInManifest(c); return a; }
    private static ServiceInfo ownService(megler.Manifest.Component c) { ServiceInfo s = service(c); s.enabled = enabledInManifest(c); return s; }
    private static ProviderInfo ownProvider(megler.Manifest.Component c) { ProviderInfo p = provider(c); p.enabled = enabledInManifest(c); return p; }
    /** An activity of Google Play services that runs here (megler.MicroG.activity), as its package describes it. */
    private static ActivityInfo hosted(megler.Manifest.Component c) {
        ActivityInfo a = activity(c);
        a.packageName = a.taskAffinity = a.processName = megler.GooglePackages.GMS;
        PackageInfo gms = megler.MicroG.packageInfo(megler.GooglePackages.GMS);
        if (gms != null) a.applicationInfo = gms.applicationInfo;
        return a;
    }
    /*
     * A service's and a provider's label and icon too, as the manifest gives them: Android's Settings lists the quick
     * settings tiles of Developer options by their services' icons (DevelopmentTilePreferenceController:
     * Preference.setIcon(serviceInfo.icon)), and with 0 there it ended on Resources$NotFoundException #0x0 (Megler 775).
     */
    private static ServiceInfo service(megler.Manifest.Component c) { ServiceInfo s = new ServiceInfo(); s.name = c.name; s.packageName = megler.Native.packageName(); s.labelRes = c.label; s.nonLocalizedLabel = c.labelText; s.icon = c.icon; s.exported = c.exported; s.enabled = c.enabled; s.metaData = c.metaData; s.permission = c.permission; s.processName = process(c); s.splitName = c.split; return s; }
    private static ProviderInfo provider(megler.Manifest.Component c) {
        ProviderInfo p = new ProviderInfo(); p.name = c.name; p.packageName = megler.Native.packageName(); p.labelRes = c.label; p.nonLocalizedLabel = c.labelText; p.icon = c.icon; p.authority = megler.Manifest.authorities(c); p.exported = c.exported; p.enabled = c.enabled; p.metaData = c.metaData; p.processName = process(c);
        p.splitName = c.split;
        // (Its permissions, as Android's: permission stands for whichever of the two is not given. Yandex's account library
        // finds its own provider by its read permission, and stopped Yandex Music at its start without it.)
        p.readPermission = c.readPermission != null ? c.readPermission : c.permission;
        p.writePermission = c.writePermission != null ? c.writePermission : c.permission;
        p.grantUriPermissions = c.grantUriPermissions;
        p.initOrder = c.initOrder;
        return p;
    }
    public PackageInfo getPackageInfo(String pkg, int flags) throws NameNotFoundException {
        if ("android".equals(pkg)) {
            // the platform itself (okhttp, Play libraries and WebView checks read its version)
            PackageInfo p = new PackageInfo();
            p.packageName = "android"; p.versionCode = android.os.Build.VERSION.SDK_INT; p.versionName = android.os.Build.VERSION.RELEASE;
            ApplicationInfo a = new ApplicationInfo();
            a.packageName = a.processName = "android"; a.flags = ApplicationInfo.FLAG_SYSTEM; a.targetSdkVersion = a.minSdkVersion = android.os.Build.VERSION.SDK_INT; a.enabled = true;
            p.applicationInfo = a;
            p.signatures = (flags & GET_SIGNATURES) != 0 ? megler.PlatformSigner.signatures() : null;
            p.signingInfo = (flags & GET_SIGNING_CERTIFICATES) != 0 ? new SigningInfo(megler.PlatformSigner.signatures()) : null;
            return p;
        }
        if (!mine(pkg) && megler.GooglePackages.is(pkg)) return megler.GooglePackages.packageInfo(pkg, flags);
        if (megler.Speech.PACKAGE.equals(pkg)) return megler.Speech.packageInfo(flags);
        if (!mine(pkg)) {
            // Another app the phone has (megler.PhoneApps), or none.
            megler.PhoneApps.App other = megler.PhoneApps.find(pkg);
            if (other != null) return megler.PhoneApps.packageInfo(other, flags);
            // Windows' browser, the package the resolver names it by (megler.Resolver.WINDOWS_PACKAGE): a system app's, as AOSP's
            // browser is one, signed with the platform's certificate. AppAuth's browser choice asks every browser that
            // queryIntentActivities listed for its package and its signatures and passed over one it had no package of.
            if (megler.Resolver.WINDOWS_PACKAGE.equals(pkg)) return windowsBrowserPackage(flags);
            throw new NameNotFoundException(pkg);
        }
        megler.Manifest.read();
        PackageInfo p = new PackageInfo();
        p.packageName = pkg; p.versionCode = megler.GooglePackages.ownVersionCode(pkg, megler.Manifest.versionCode);
        p.versionName = megler.GooglePackages.ownVersionName(pkg, megler.Manifest.versionName != null ? megler.Manifest.versionName : "1.0");
        p.applicationInfo = ApplicationInfo.self();
        // (the manifest's android:installLocation, as Android's package parser records it: Yandex's Passport checks it is internalOnly)
        p.installLocation = megler.Manifest.installLocation;
        if (megler.GooglePackages.VENDING.equals(pkg) || megler.GooglePackages.GMS.equals(pkg)) {
            p.signatures = new Signature[] { megler.GooglePackages.signature() };
            p.signingInfo = new SigningInfo(p.signatures);
        }
        p.firstInstallTime = p.lastUpdateTime = new java.io.File(megler.Native.apkPath()).lastModified();
        String[] splits = ApplicationInfo.self().splitNames;
        if (splits != null) { p.splitNames = splits.clone(); p.splitRevisionCodes = new int[splits.length]; }
        p.requestedPermissions = megler.Manifest.permissions.toArray(new String[0]);
        p.requestedPermissionsFlags = new int[p.requestedPermissions.length];
        for (int i = 0; i < p.requestedPermissions.length; i++)
            p.requestedPermissionsFlags[i] = (megler.Permissions.check(p.requestedPermissions[i]) == PERMISSION_GRANTED ? PackageInfo.REQUESTED_PERMISSION_GRANTED : 0)
                | (megler.Manifest.implied.contains(p.requestedPermissions[i]) ? PackageInfo.REQUESTED_PERMISSION_IMPLICIT : 0);
        if ((flags & GET_PERMISSIONS) != 0 && !megler.Manifest.defined.isEmpty()) {
            p.permissions = new PermissionInfo[megler.Manifest.defined.size()];
            for (int i = 0; i < p.permissions.length; i++) p.permissions[i] = new PermissionInfo(megler.Manifest.defined.get(i));
        }
        if ((flags & GET_ACTIVITIES) != 0) { p.activities = new ActivityInfo[megler.Manifest.activities.size()]; for (int i = 0; i < p.activities.length; i++) p.activities[i] = ownActivity(megler.Manifest.activities.get(i)); }
        if ((flags & GET_RECEIVERS) != 0) { p.receivers = new ActivityInfo[megler.Manifest.receivers.size()]; for (int i = 0; i < p.receivers.length; i++) p.receivers[i] = ownActivity(megler.Manifest.receivers.get(i)); }
        if ((flags & GET_SERVICES) != 0) { p.services = new ServiceInfo[megler.Manifest.services.size()]; for (int i = 0; i < p.services.length; i++) p.services[i] = ownService(megler.Manifest.services.get(i)); }
        if ((flags & GET_PROVIDERS) != 0) { p.providers = new ProviderInfo[megler.Manifest.providers.size()]; for (int i = 0; i < p.providers.length; i++) p.providers[i] = ownProvider(megler.Manifest.providers.get(i)); }
        return p;
    }
    public PackageInfo getPackageInfo(String pkg, PackageInfoFlags flags) throws NameNotFoundException { return getPackageInfo(pkg, (int) flags.getValue()); }
    public PackageInfo getPackageInfo(android.content.pm.VersionedPackage v, int flags) throws NameNotFoundException { return getPackageInfo(v.getPackageName(), flags); }
    public PackageInfo getPackageInfo(android.content.pm.VersionedPackage v, PackageInfoFlags flags) throws NameNotFoundException { return getPackageInfo(v.getPackageName(), (int) flags.getValue()); }
    public static final class PackageInfoFlags { private final long v; private PackageInfoFlags(long v) { this.v = v; } public static PackageInfoFlags of(long v) { return new PackageInfoFlags(v); } public long getValue() { return v; } }
    public static final class ApplicationInfoFlags { private final long v; private ApplicationInfoFlags(long v) { this.v = v; } public static ApplicationInfoFlags of(long v) { return new ApplicationInfoFlags(v); } public long getValue() { return v; } }
    public static final class ComponentInfoFlags { private final long v; private ComponentInfoFlags(long v) { this.v = v; } public static ComponentInfoFlags of(long v) { return new ComponentInfoFlags(v); } public long getValue() { return v; } }
    public static final class ResolveInfoFlags { private final long v; private ResolveInfoFlags(long v) { this.v = v; } public static ResolveInfoFlags of(long v) { return new ResolveInfoFlags(v); } public long getValue() { return v; } }
    public ApplicationInfo getApplicationInfo(String pkg, int flags) throws NameNotFoundException {
        if (!mine(pkg) && megler.GooglePackages.is(pkg)) return megler.GooglePackages.applicationInfo(pkg);
        if (megler.Speech.PACKAGE.equals(pkg)) return megler.Speech.packageInfo(0).applicationInfo;
        if (!mine(pkg)) {
            megler.PhoneApps.App other = megler.PhoneApps.find(pkg);
            if (other != null) return megler.PhoneApps.applicationInfo(other);
            if (megler.Resolver.WINDOWS_PACKAGE.equals(pkg)) return windowsBrowser();
            throw new NameNotFoundException(pkg);
        }
        final ApplicationInfo self = ApplicationInfo.self();
        return (flags & GET_META_DATA) != 0 ? android.webkit.WebViewFactory.meglerAskedBy(dalvik.system.VMStack.getCallingClassLoader(), self) : self;
    }
    /** Windows' browser as an app (megler.Resolver.WINDOWS_PACKAGE): Android's own Settings lists the browsers to choose the
     *  default from by their ApplicationInfo, and every app that queryIntentActivities answered with it may ask for it. */
    /** The same for megler.CustomTabs, whose Custom Tabs connection of Windows' browser is a service of that package. */
    public static ApplicationInfo meglerWindowsBrowser() { return windowsBrowser(); }
    private static PackageInfo windowsBrowserPackage(int flags) {
        PackageInfo p = new PackageInfo();
        p.packageName = megler.Resolver.WINDOWS_PACKAGE;
        p.versionCode = android.os.Build.VERSION.SDK_INT;
        p.versionName = android.os.Build.VERSION.RELEASE;
        p.applicationInfo = windowsBrowser();
        p.signatures = (flags & GET_SIGNATURES) != 0 ? megler.PlatformSigner.signatures() : null;
        p.signingInfo = (flags & GET_SIGNING_CERTIFICATES) != 0 ? new SigningInfo(megler.PlatformSigner.signatures()) : null;
        return p;
    }
    /** A filter of the manifest as Android's IntentFilter (megler.Resolver's answers with GET_RESOLVED_FILTER). */
    public static android.content.IntentFilter meglerIntentFilter(megler.Manifest.Filter f) { return intentFilter(f); }
    private static ApplicationInfo windowsBrowser() {
        ApplicationInfo a = new ApplicationInfo();
        a.packageName = a.processName = megler.Resolver.WINDOWS_PACKAGE;
        a.nonLocalizedLabel = megler.Words.here("Windows' browser");
        a.flags = ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_SYSTEM;
        a.enabled = true;
        a.uid = 1000;
        return a;
    }
    /** A filter of the manifest as Android's IntentFilter: its actions, categories, schemes, hosts and ports, paths, scheme-specific
     *  parts, types and priority. */
    static android.content.IntentFilter intentFilter(megler.Manifest.Filter f) {
        android.content.IntentFilter i = new android.content.IntentFilter();
        for (String a : f.actions) i.addAction(a);
        for (String c : f.categories) i.addCategory(c);
        for (String s : f.schemes) i.addDataScheme(megler.Manifest.val(s));
        for (int k = 0; k < f.hosts.size(); k++) {
            String h = megler.Manifest.val(f.hosts.get(k));
            int port = k < f.ports.size() ? f.ports.get(k) : -1;
            if (h != null) i.addDataAuthority(h, port >= 0 ? Integer.toString(port) : null);
        }
        for (megler.IntentMatch.Part x : f.paths) i.addDataPath(megler.Manifest.val(x.value), x.kind);
        for (megler.IntentMatch.Part x : f.ssps) i.addDataSchemeSpecificPart(megler.Manifest.val(x.value), x.kind);
        for (String t : f.mimeTypes) {
            try { i.addDataType(megler.Manifest.val(t)); } catch (android.content.IntentFilter.MalformedMimeTypeException e) {}
        }
        i.setPriority(f.priority);
        return i;
    }
    /* Android 13's calls with a flags object are the calls with an int, the flags passed on (each gave 0, or was a stub that
       found nothing: Facebook Lite's queryIntentServices and resolveContentProvider, Messenger's resolveContentProvider). */
    public ApplicationInfo getApplicationInfo(String pkg, ApplicationInfoFlags flags) throws NameNotFoundException { return getApplicationInfo(pkg, (int) flags.getValue()); }
    public ActivityInfo getActivityInfo(ComponentName c, int flags) throws NameNotFoundException {
        if (!mine(c.getPackageName())) {
            // An activity of Google Play services, which runs here (megler.MicroG.activity): as GmsCore's manifest describes it.
            megler.Manifest.Component hosted = megler.MicroG.activity(new Intent().setComponent(c));
            if (hosted != null) return hosted(hosted);
            megler.PhoneApps.App other = megler.PhoneApps.find(c.getPackageName());
            if (other != null) { ActivityInfo ai = megler.PhoneApps.activityInfo(other, c.getClassName()); if (ai != null) return ai; }
            throw new NameNotFoundException(c.toString());
        }
        final String cls = ownClass(c);
        megler.Manifest.Component m = cls == null ? null : megler.Manifest.activity(cls);
        if (m == null) throw new NameNotFoundException(c.toString());
        return ownActivity(m);
    }
    public ActivityInfo getActivityInfo(ComponentName c, ComponentInfoFlags flags) throws NameNotFoundException { return getActivityInfo(c, (int) flags.getValue()); }
    public ActivityInfo getReceiverInfo(ComponentName c, ComponentInfoFlags flags) throws NameNotFoundException { return getReceiverInfo(c, (int) flags.getValue()); }
    public ProviderInfo getProviderInfo(ComponentName c, ComponentInfoFlags flags) throws NameNotFoundException { return getProviderInfo(c, (int) flags.getValue()); }
    public ActivityInfo getReceiverInfo(ComponentName c, int flags) throws NameNotFoundException {
        final String cls = ownClass(c);
        if (cls != null) for (megler.Manifest.Component r : megler.Manifest.receivers) if (r.name.equals(cls)) return ownActivity(r);
        throw new NameNotFoundException(c.toString());
    }
    public ServiceInfo getServiceInfo(ComponentName c, int flags) throws NameNotFoundException {
        ServiceInfo speech = megler.Speech.serviceInfo(c); if (speech != null) return speech;
        ServiceInfo web = android.webkit.WebViewFactory.meglerRendererService(c); if (web != null) return new ServiceInfo(web);
        ServiceInfo external = megler.MicroG.resolve(new Intent().setComponent(c)); if (external != null) return external;
        ServiceInfo other = otherService(c); if (other != null) return other;
        final String cls = ownClass(c);
        if (cls != null) for (megler.Manifest.Component s : megler.Manifest.services) if (s.name.equals(cls)) return ownService(s);
        throw new NameNotFoundException(c.toString());
    }
    public ServiceInfo getServiceInfo(ComponentName c, ComponentInfoFlags flags) throws NameNotFoundException { return getServiceInfo(c, (int) flags.getValue()); }
    public ProviderInfo getProviderInfo(ComponentName c, int flags) throws NameNotFoundException {
        final String cls = ownClass(c);
        if (cls != null) for (megler.Manifest.Component p : megler.Manifest.providers) if (p.name.equals(cls)) return ownProvider(p);
        throw new NameNotFoundException(c.toString());
    }
    private static String ownClass(ComponentName c) {
        if (c == null || !mine(c.getPackageName())) return null;
        String cls = c.getClassName();
        if (cls == null) return null;
        return cls.startsWith(".") ? c.getPackageName() + cls : cls;
    }
    private static boolean hasComponent(String cls) {
        if (cls == null) return false;
        megler.Manifest.read();
        if (megler.Manifest.activity(cls) != null) return true;
        for (megler.Manifest.Component r : megler.Manifest.receivers) if (r.name.equals(cls)) return true;
        for (megler.Manifest.Component s : megler.Manifest.services) if (s.name.equals(cls)) return true;
        for (megler.Manifest.Component p : megler.Manifest.providers) if (p.name.equals(cls)) return true;
        return false;
    }
    public ProviderInfo resolveContentProvider(String authority, int flags) {
        // The app's own first: asked for one of its providers, Google Play services were read whole for theirs (2.7 s and more
        // on a Lumia 650), which no app's authority is.
        for (megler.Manifest.Component p : megler.Manifest.providers) {
            final String its = megler.Manifest.authorities(p);
            if (its != null && java.util.Arrays.asList(its.split(";")).contains(authority)) return ownProvider(p);
        }
        // (microG's own first when it is the Google Play services here, as megler.GmsProviders answers: its GServices. Only for
        // an authority that may be theirs: Spotify's question for another had GmsCore read whole, 3.8 s on a Lumia 650.)
        android.content.pm.PackageInfo gms = megler.MicroG.mayBeGmsAuthority(authority) ? megler.MicroG.packageInfo(megler.GooglePackages.GMS) : null;
        boolean microg = megler.MicroG.isMicroG();
        if (microg && gms != null && gms.providers != null) for (ProviderInfo p : gms.providers)
            if (p.authority != null && java.util.Arrays.asList(p.authority.split(";")).contains(authority)) return p;
        android.content.pm.PackageInfo gsf = megler.Gsf.packageInfo(megler.GooglePackages.GSF);
        if (gsf != null && gsf.providers != null) for (ProviderInfo p : gsf.providers)
            if (p.authority != null && java.util.Arrays.asList(p.authority.split(";")).contains(authority)) return p;
        if (!microg && gms != null && gms.providers != null) for (ProviderInfo p : gms.providers)
            if (p.authority != null && java.util.Arrays.asList(p.authority.split(";")).contains(authority)) return p;
        return null;
    }
    public ProviderInfo resolveContentProvider(String authority, ComponentInfoFlags flags) { return resolveContentProvider(authority, (int) flags.getValue()); }
    public List<ProviderInfo> queryContentProviders(String process, int uid, int flags) { ArrayList<ProviderInfo> l = new ArrayList<>(); for (megler.Manifest.Component p : megler.Manifest.providers) l.add(ownProvider(p)); return l; }
    public List<ProviderInfo> queryContentProviders(String process, int uid, ComponentInfoFlags flags) { return queryContentProviders(process, uid, (int) flags.getValue()); }
    public boolean hasSystemFeature(String name) { return hasSystemFeature(name, 0); }
    public boolean hasSystemFeature(String name, int version) {
        if (name == null) return false;
        if (name.startsWith("android.hardware.touchscreen") || name.equals(FEATURE_FAKETOUCH) || name.equals(FEATURE_SCREEN_PORTRAIT) || name.equals(FEATURE_SCREEN_LANDSCAPE)) return true;
        if (name.equals(FEATURE_WIFI) || name.equals(FEATURE_AUDIO_OUTPUT) || name.equals(FEATURE_OPENGLES_EXTENSION_PACK) || name.equals(FEATURE_SENSOR_ACCELEROMETER)) return true;
        if (name.equals(FEATURE_GAMEPAD)) return megler.Native.requestGamepad();
        if (name.equals(FEATURE_INPUT_METHODS)) return true;
        if (name.equals(FEATURE_WEBVIEW)) return android.webkit.WebViewFactory.isWebViewSupported();
        // A phone, with or without its SIM (TelephonyManager says which); and its microphone (AudioRecord, the shell's).
        if (name.equals(FEATURE_TELEPHONY) || name.equals("android.hardware.telephony.gsm") || name.equals(FEATURE_MICROPHONE)) return true;
        // The phone's cameras, as the shell finds them (megler.CameraNative, core/src/drivers/mg_java_camera.c).
        if (name.startsWith("android.hardware.camera")) {
            int f = megler.CameraNative.features();
            if (name.equals(FEATURE_CAMERA_ANY)) return (f & megler.CameraNative.FEATURE_ANY) != 0;
            if (name.equals(FEATURE_CAMERA)) return (f & megler.CameraNative.FEATURE_BACK) != 0;
            if (name.equals(FEATURE_CAMERA_FRONT)) return (f & megler.CameraNative.FEATURE_FRONT) != 0;
            if (name.equals(FEATURE_CAMERA_AUTOFOCUS)) return (f & megler.CameraNative.FEATURE_AUTOFOCUS) != 0;
            if (name.equals(FEATURE_CAMERA_FLASH)) return (f & megler.CameraNative.FEATURE_FLASH) != 0;
            return false;
        }
        // The phone's location, where the shell can find it (megler.LocationNative, core/src/drivers/mg_java_location.c): GPS and
        // the network's alike, as LocationManager offers both.
        if (name.equals(FEATURE_LOCATION) || name.equals(FEATURE_LOCATION_GPS) || name.equals(FEATURE_LOCATION_NETWORK))
            return megler.LocationNative.there();
        // The phone's check of its user (megler.Biometrics, Windows Hello: the iris, a fingerprint, the PIN) stands for a
        // fingerprint sensor, as FingerprintManager and BiometricPrompt use it.
        if (name.equals(FEATURE_FINGERPRINT)) return megler.Biometrics.available() != megler.Biometrics.NONE;
        // Bluetooth, Low Energy's central side, where the shell has a radio for it (megler.Bluetooth): on or off, it is there;
        // and while Windows has not said yet what radio there is (RADIO_UNKNOWN), as Android answers at once from its list.
        if (name.equals(FEATURE_BLUETOOTH) || name.equals(FEATURE_BLUETOOTH_LE)) return megler.Bluetooth.state() != megler.Bluetooth.RADIO_NONE;
        // NFC where the phone has it (megler.Nfc: on or off, it is there), and host card emulation where the phone emulates
        // cards for apps (Windows' SmartCardEmulator, docs/NFC.md). Mir Pay names both in its manifest.
        if (name.equals(FEATURE_NFC) || name.equals(FEATURE_NFC_ANY)) return megler.Nfc.has();
        if (name.equals(FEATURE_NFC_HOST_CARD_EMULATION)) return megler.Nfc.hasHce();
        return false;
    }
    /*
     * The device's features as Android lists them: every one hasSystemFeature says yes to, and the OpenGL ES version of the
     * device's configuration (ConfigurationInfo.meglerDevice), as the platform adds it. And its shared libraries: those an
     * app can ask for and have, Android's legacy Apache HTTP client and android.test.base (drivers/mg_java.c). Both said
     * nothing before, and Play Store described to Google's server a device with no touchscreen, no screen, no OpenGL ES and
     * no libraries; its table of contents asked again for the device's configuration after each upload ("Failed to converge
     * on device config for TOC").
     */
    public FeatureInfo[] getSystemAvailableFeatures() {
        ArrayList<FeatureInfo> l = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (java.lang.reflect.Field f : PackageManager.class.getFields()) {
            if (!f.getName().startsWith("FEATURE_") || f.getType() != String.class || !java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            try {
                String name = (String) f.get(null);
                if (name == null || !seen.add(name)) continue;
                if (!(name.equals(FEATURE_GAMEPAD) ? megler.Native.gamepadConnected() : hasSystemFeature(name))) continue;
                FeatureInfo info = new FeatureInfo();
                info.name = name;
                l.add(info);
            } catch (IllegalAccessException e) {}
        }
        FeatureInfo gl = new FeatureInfo();
        gl.reqGlEsVersion = ConfigurationInfo.meglerDevice().reqGlEsVersion;
        l.add(gl);
        return l.toArray(new FeatureInfo[0]);
    }
    public String[] getSystemSharedLibraryNames() { return new String[] { "android.test.base", "org.apache.http.legacy" }; }
    /* The app's own as megler.Permissions has them; Google's packages hold theirs, as a phone's system apps; another app's are
       those it says it holds, once its process is connected with this one (megler.Peers), and else not known here: granted. */
    public int checkPermission(String perm, String pkg) {
        if (mine(pkg)) return megler.Permissions.check(perm);
        Integer theirs = megler.Peers.permission(pkg, perm);
        return theirs != null ? theirs : PERMISSION_GRANTED;
    }
    public boolean isPermissionRevokedByPolicy(String perm, String pkg) { return false; }
    /* A dangerous permission of Android's says so, with its group (megler.Permissions), as Android's does: an app that asks
       which of its permissions it must request reads protectionLevel. */
    /*
     * A permission's info with the package that defines it, as Android has it: "android" for the platform's, Google Play
     * services' and the Play Store's for theirs, the app's own for its own (its package's name before it, as its
     * C2D_MESSAGE); a permission none of those defines is NameNotFoundException, as on a phone without the app that defines
     * it. Its packageName was null: Aurora Store's permission screen goes by it (a switch on the name) and ended on a
     * NullPointerException in String.hashCode at its first start (report #266).
     */
    public PermissionInfo getPermissionInfo(String name, int flags) throws NameNotFoundException {
        // (The platform's and the app's own as their manifests define them, with their names, what they are for and how far they reach: megler.PermissionList.)
        PermissionInfo p = megler.PermissionList.of(name);
        if (p != null) return p;
        String definer = permissionDefiner(name);
        if (definer == null) throw new NameNotFoundException(name);
        p = new PermissionInfo();
        p.name = name;
        p.packageName = definer;
        return p;
    }
    private static String permissionDefiner(String name) {
        if (name == null) return null;
        if (name.startsWith("com.google.android.c2dm.permission.") || name.startsWith("com.google.android.gms.")
                || name.startsWith("com.google.android.providers.gsf.permission.")) return megler.GooglePackages.GMS;
        return name.startsWith("com.android.vending.") ? megler.GooglePackages.VENDING : null;
    }
    /* A group of the platform's permissions, or NameNotFoundException. It was null, which apps that show permissions by their groups read on (Aurora
       Store, report #266). */
    public PermissionGroupInfo getPermissionGroupInfo(String name, int flags) throws NameNotFoundException {
        PermissionGroupInfo g = megler.PermissionList.group(name);
        if (g == null) throw new NameNotFoundException(name);
        return g;
    }
    public java.util.List<PermissionGroupInfo> getAllPermissionGroups(int flags) { return megler.PermissionList.groups(); }
    public java.util.List<PermissionInfo> queryPermissionsByGroup(String group, int flags) throws NameNotFoundException {
        if (group != null && megler.PermissionList.group(group) == null) throw new NameNotFoundException(group);
        return megler.PermissionList.inGroup(group);
    }
    /*
     * Whether two packages are signed alike, by their certificates. (Until 0.1.0.1034 any two the phone has were said to be, so that an app that opens
     * something of its own to its maker's other apps alone opened it to every app. And Facebook Lite, which asks Google Play services for the phone's advertising id only where somebody else than its
     * maker signed them, found nobody to ask and asked again, 69 times in a session on a BlackBerry.) One the phone does not have is SIGNATURE_UNKNOWN_PACKAGE, as Android answers, where it was said to match too: Google Play
     * services 26.41 takes a match of com.google.android.pixelsystemservice with "android" (fyjd.c) for a Pixel's system
     * service on the phone, asks for its ApplicationInfo next, and logged "E/BusinessScope: Unhandled exception in #1 block
     * ... NameNotFoundException: com.google.android.pixelsystemservice" in the apps that host it (Transit, 0.1.0.675). A uid
     * with no package is unknown likewise. (has: as getPackageInfo answers, below.)
     */
    public int checkSignatures(String a, String b) {
        if (!has(a) || !has(b)) return SIGNATURE_UNKNOWN_PACKAGE;
        if (a.equals(b)) return SIGNATURE_MATCH;
        final java.util.Set<Signature> one = signers(a), other = signers(b);
        if (one.isEmpty() || other.isEmpty()) return one.isEmpty() ? other.isEmpty() ? SIGNATURE_NEITHER_SIGNED : SIGNATURE_FIRST_NOT_SIGNED : SIGNATURE_SECOND_NOT_SIGNED;
        return one.equals(other) ? SIGNATURE_MATCH : SIGNATURE_NO_MATCH;
    }
    private java.util.Set<Signature> signers(String pkg) {
        final java.util.HashSet<Signature> l = new java.util.HashSet<>();
        try {
            final Signature[] of = getPackageInfo(pkg, GET_SIGNATURES).signatures;
            if (of != null) for (Signature x : of) if (x != null && x.toByteArray().length > 0) l.add(x);
        } catch (NameNotFoundException e) {}
        return l;
    }
    public int checkSignatures(int a, int b) {
        String[] pa = getPackagesForUid(a), pb = getPackagesForUid(b);
        if (pa == null || pa.length == 0 || pb == null || pb.length == 0) return SIGNATURE_UNKNOWN_PACKAGE;
        return a == b ? SIGNATURE_MATCH : checkSignatures(pa[0], pb[0]);
    }
    /*
     * Whether a package is signed with that certificate (its DER, CERT_INPUT_RAW_X509, or its SHA-256, CERT_INPUT_SHA256), or
     * was before its key was replaced, as Android answers: by what getPackageInfo gives of it. Until 0.1.0.1014 every package
     * was signed with every certificate, those the phone does not have as well.
     */
    public boolean hasSigningCertificate(String pkg, byte[] cert, int type) {
        if (type != CERT_INPUT_RAW_X509 && type != CERT_INPUT_SHA256) return false;
        try {
            SigningInfo s = getPackageInfo(pkg, GET_SIGNING_CERTIFICATES).signingInfo;
            return s != null && s.meglerHas(cert, type == CERT_INPUT_SHA256);
        } catch (NameNotFoundException e) { return false; }
    }
    public boolean hasSigningCertificate(int uid, byte[] cert, int type) {
        String[] pkgs = getPackagesForUid(uid);
        return pkgs != null && pkgs.length > 0 && hasSigningCertificate(pkgs[0], cert, type);
    }
    public CharSequence getApplicationLabel(ApplicationInfo a) { return a.loadLabel(this); }
    public android.graphics.drawable.Drawable getApplicationIcon(ApplicationInfo a) { return a.loadIcon(this); }
    public android.graphics.drawable.Drawable getApplicationIcon(String pkg) throws NameNotFoundException { return getApplicationIcon(getApplicationInfo(pkg, 0)); }
    public android.graphics.drawable.Drawable getApplicationLogo(ApplicationInfo a) { return a.loadLogo(this); }
    /*
     * Android's hidden loadItemIcon and loadUnbadgedItemIcon (ApplicationPackageManager): an item's icon, else its
     * application's, else the platform's default -- PackageItemInfo.loadIcon's (with no work profile, nothing to badge). They
     * were generated stubs answering null, and Android's own Settings (AOSP 9), which gets every app's icon through them
     * (IconDrawableFactory.getBadgedIcon), listed the apps in App info without icons.
     */
    public android.graphics.drawable.Drawable loadItemIcon(PackageItemInfo item, ApplicationInfo app) { return loadUnbadgedItemIcon(item, app); }
    public android.graphics.drawable.Drawable loadUnbadgedItemIcon(PackageItemInfo item, ApplicationInfo app) {
        android.graphics.drawable.Drawable d = item != null ? item.loadIcon(this) : null;
        if (d == null && app != null && app != item) d = app.loadIcon(this);
        return d != null ? d : getDefaultActivityIcon();
    }
    public android.graphics.drawable.Drawable getActivityIcon(ComponentName c) throws NameNotFoundException { return getActivityInfo(c, 0).loadIcon(this); }
    // The platform's icon of an app that has none (sym_def_app_icon), as Android's; a transparent one if it cannot be read.
    public android.graphics.drawable.Drawable getDefaultActivityIcon() {
        try {
            android.graphics.drawable.Drawable d = android.content.res.Resources.getSystem().getDrawable(android.R.drawable.sym_def_app_icon);
            if (d != null) return d;
        } catch (RuntimeException e) {}
        return new android.graphics.drawable.ColorDrawable(0);
    }
    /*
     * The APK file an ApplicationInfo tells of where that is no package of the phone's -- getPackageArchiveInfo's, whose name and icon
     * a file manager shows --, else null: a package's is below /data/app, the platform's and Google's below /system and /product. Its
     * texts and pictures are its own (megler.Native.apkText, apkIcon), whatever version of the same app the phone has.
     */
    static String archiveOf(ApplicationInfo a) {
        String apk = a == null ? null : a.publicSourceDir != null ? a.publicSourceDir : a.sourceDir;
        return apk == null || apk.startsWith("/data/app/") || apk.startsWith("/system/") || apk.startsWith("/product/") || apk.equals(megler.Native.apkPath()) ? null : apk;
    }
    public android.graphics.drawable.Drawable getDrawable(String pkg, int res, ApplicationInfo a) {
        String archive = res == 0 ? null : archiveOf(a);
        if (archive != null) {
            byte[] png = megler.Native.apkIcon(archive, res);
            android.graphics.Bitmap b = png == null ? null : android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
            return b == null ? null : new android.graphics.drawable.BitmapDrawable(megler.ContextImpl.app().getResources(), b);
        }
        // Another app's picture: one of its icons, as the shell drew it (megler.PhoneApps); this app's resources have none of it.
        if (pkg != null && !mine(pkg) && megler.PhoneApps.find(pkg) != null) return res == 0 ? null : megler.PhoneApps.icon(pkg, res);
        android.content.res.Resources r = res == 0 ? null : resourcesOf(itemPackage(pkg, a));
        try { return r != null ? r.getDrawable(res) : null; } catch (RuntimeException e) { return null; }
    }
    public CharSequence getText(String pkg, int res, ApplicationInfo a) {
        String archive = res == 0 ? null : archiveOf(a);
        if (archive != null) return megler.Native.apkText(archive, res);
        android.content.res.Resources r = res == 0 ? null : resourcesOf(itemPackage(pkg, a));
        try { return r != null ? r.getText(res) : null; } catch (RuntimeException e) { return null; }
    }
    /*
     * A package's resources, as getResourcesForApplication gives them, or null where it has none to give: the app's own; the
     * platform's ("android"); those of Google Play services, Google Services Framework and a package hosted here, their own
     * Contexts'; and another app's the phone has, read from its APK as megler.HostedApps reads one
     * (/data/app/<package>-1/base.apk), the last few kept. Android's ApplicationPackageManager reads a package's resources so
     * for getText, getDrawable and getXml of that package; here they were the app's own whatever the package: Android's
     * Settings reads Google Play services' injected location settings through PackageItemInfo.loadXmlMetaData, found
     * their number in its own resources, and Settings > Location ended on "Resources$NotFoundException: Resource ID
     * #0x7f1900c6" (758).
     */
    private static final int OTHER_RESOURCES_KEPT = 4;
    private static final java.util.LinkedHashMap<String, android.content.res.Resources> sOtherResources =
        new java.util.LinkedHashMap<String, android.content.res.Resources>(8, 0.75f, true) {
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, android.content.res.Resources> e) { return size() > OTHER_RESOURCES_KEPT; }
        };
    static android.content.res.Resources resourcesOf(String pkg) {
        if (pkg == null) return null;
        if (mine(pkg)) return megler.ContextImpl.app().getResources();
        android.content.Context external = megler.MicroG.context(pkg);
        if (external == null) external = megler.Gsf.context(pkg);
        if (external == null) external = megler.HostedApps.context(pkg);
        if (external != null) return external.getResources();
        if ("android".equals(pkg)) return android.content.res.Resources.meglerPlatform();
        if (megler.PhoneApps.find(pkg) == null) return null;
        synchronized (sOtherResources) {
            android.content.res.Resources r = sOtherResources.get(pkg);
            if (r != null) return r;
            String apk = "/data/app/" + pkg + "-1/base.apk";
            if (!new java.io.File(apk).isFile()) return null;
            try {
                r = new android.content.res.Resources(android.content.res.AssetManager.meglerForPackage(apk, pkg));
            } catch (RuntimeException e) {
                android.util.Log.w("PackageManager", "the resources of " + pkg + " cannot be read from " + apk, e);
                return null;
            }
            sOtherResources.put(pkg, r);
            return r;
        }
    }
    /* The package an item's resource number is of: the one named, else its application's, else the app's own. */
    private static String itemPackage(String pkg, ApplicationInfo a) {
        if (pkg != null) return pkg;
        return a != null && a.packageName != null ? a.packageName : megler.Native.packageName();
    }
    /* Another app's service that app lets others bind (megler.PhoneApps), or null. */
    private static ServiceInfo otherService(ComponentName c) {
        if (c == null || mine(c.getPackageName()) || megler.GooglePackages.is(c.getPackageName())) return null;
        megler.PhoneApps.App a = megler.PhoneApps.find(c.getPackageName());
        megler.PhoneApps.Service s = a == null ? null : megler.PhoneApps.service(a, new Intent().setComponent(c));
        return s == null ? null : megler.PhoneApps.serviceInfo(a, s);
    }
    public android.content.res.Resources getResourcesForApplication(String pkg) throws NameNotFoundException {
        android.content.res.Resources r = resourcesOf(pkg);
        if (r == null) throw new NameNotFoundException(pkg);
        return r;
    }
    public android.content.res.Resources getResourcesForApplication(ApplicationInfo a) throws NameNotFoundException { return getResourcesForApplication(a.packageName); }
    public android.content.res.Resources getResourcesForActivity(ComponentName c) {
        android.content.res.Resources r = c != null ? resourcesOf(c.getPackageName()) : null;
        return r != null ? r : megler.ContextImpl.app().getResources();
    }
    public String getInstallerPackageName(String pkg) { return "com.android.vending"; }
    public InstallSourceInfo getInstallSourceInfo(String pkg) throws NameNotFoundException { return new InstallSourceInfo(); }
    public List<ResolveInfo> queryIntentActivities(Intent i, int flags) {
        // (By its selector alone where it has one and names no component, as Android's resolver asks.)
        if (i.getSelector() != null && i.getComponent() == null) i = i.getSelector();
        ArrayList<ResolveInfo> l = new ArrayList<>();
        String target = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
        // (VIEW and nothing more, asked by the platform's own Settings: megler.Resolver.bareView.)
        if (megler.Resolver.bareView(i) && megler.Native.platformApp()) { l.add(megler.Resolver.browserInfo(i, flags)); return l; }
        boolean other = target != null && !mine(target);
        megler.Manifest.Component c;
        if (other) c = null;
        else {
            c = megler.Manifest.resolveIn(megler.Manifest.activities, i, (flags & MATCH_DEFAULT_ONLY) != 0);
            if (c != null && i.getComponent() != null && (flags & MATCH_DISABLED_COMPONENTS) == 0 && !enabledNow(c)) return l;
        }
        // The system's documents UI, photo picker and camera app (megler.Pickers: Windows' picker and camera), first: what
        // Android's picker answers is not looked for among Google Play services' activities (read whole for it, 3.8 s on a
        // Lumia 650; and their own photo picker is not one that runs here).
        ResolveInfo system = megler.Pickers.resolveInfo(i);
        // (or the text-to-speech engine's check for voices and the like: megler.Speech, which an app asks for before it starts one)
        if (system == null) system = megler.Speech.activityResolveInfo(i);
        // (or Android's Settings' screens of the phone's lock, SET_NEW_PASSWORD and the like: Windows' sign-in options open)
        if (system == null) system = megler.AppRunner.lockScreenResolveInfo(i);
        // (or its equalizer, for a music player)
        if (system == null) system = megler.AppRunner.equalizerResolveInfo(i);
        if (system != null) {
            if (c != null) { ResolveInfo r = new ResolveInfo(); r.activityInfo = activity(c); l.add(r); }
            l.add(system);
            return l;
        }
        // What is shared: Android's sheet, which has Windows' apps besides (megler.Share) -- the answer of resolveActivity, as Android's ResolverActivity
        // is where several take it --, and the screens that take it, this app's and the other apps'.
        final ResolveInfo sheet = megler.Share.resolveInfo(i);
        if (sheet != null) {
            l.add(sheet);
            megler.Resolver.shareTakers(i, l, flags);
            return l;
        }
        megler.Manifest.Component hosted = c == null ? megler.MicroG.activity(i) : null;
        // A link, an address, a file of a type, for no package: the app's activities and the other apps' whose filters take
        // it, a web link's as Android 12 resolves it (megler.Resolver), with Windows' browser.
        if (hosted == null && megler.Resolver.applies(i)) {
            final List<ResolveInfo> of = megler.Resolver.query(i, flags);
            final ResolveInfo ours = of.isEmpty() ? megler.AppRunner.systemResolveInfo(i) : null;
            if (ours != null) of.add(ours);
            return of;
        }
        if (c != null) {
            // Every activity of the app's own whose filters take an implicit intent, as Android lists them, not the first
            // alone (Android's Settings finds its own screens for its main list so: com.android.settings.action.SETTINGS);
            // one that the intent names, alone. Each is a system app's where the app is one of the platform's own.
            java.util.List<megler.Manifest.Component> own = i.getComponent() == null ? megler.Manifest.match(megler.Manifest.activities, i, (flags & MATCH_DEFAULT_ONLY) != 0) : null;
            if (own == null || own.isEmpty()) own = java.util.Collections.singletonList(c);
            for (megler.Manifest.Component m : own) {
                // (An implicit intent does not reach an activity that is disabled, as on Android, unless the flags ask for those
                // too: Android's Settings lists the screens of its own that are on as its tiles, and the ones its manifest has
                // off -- the second About, Developer options before they are turned on, Tips & support where its configuration
                // says none -- were there.)
                if (i.getComponent() == null && (flags & MATCH_DISABLED_COMPONENTS) == 0 && !enabledNow(m)) continue;
                ResolveInfo r = new ResolveInfo();
                r.activityInfo = ownActivity(m);
                r.system = megler.Native.platformApp();
                l.add(withFilter(r, m, i, flags));
            }
        }
        else if (hosted != null) { ResolveInfo r = new ResolveInfo(); r.activityInfo = hosted(hosted); l.add(r); return l; }
        else if (i.getComponent() == null && i.getPackage() == null && megler.IntentMatch.isWebIntent(i)) {
            l.add(megler.Resolver.browserInfo(i, flags));
        }
        // The other apps the phone has (megler.PhoneApps): for the launcher's intent, every entry of all of them or of the one it
        // names; the activity an intent names in one of them; and the activities of theirs an intent is for, of the package it
        // names or that make shortcuts.
        if (i.getComponent() == null && megler.PhoneApps.isLauncherIntent(i)) {
            for (megler.PhoneApps.App a : megler.PhoneApps.all()) if (target == null || target.equals(a.packageName)) l.addAll(megler.PhoneApps.launcherEntries(a));
        } else if (other && i.getComponent() != null) {
            megler.PhoneApps.App a = megler.PhoneApps.find(target);
            if (a != null) {
                ActivityInfo ai = megler.PhoneApps.activityInfo(a, i.getComponent().getClassName());
                if (ai != null) { ResolveInfo r = new ResolveInfo(); r.activityInfo = ai; l.add(r); }
            }
        } else if (i.getComponent() == null && (other || target == null)) {
            l.addAll(megler.PhoneApps.query(i));
        }
        // (The phone's home screen, where no app is one.)
        final ResolveInfo home = l.isEmpty() ? megler.AppRunner.homeResolveInfo(i) : null;
        if (home != null) l.add(home);
        // (And what a phone's own apps are asked by with nothing it is about, the clock's alarms: the other apps' that take it. Then, where nobody does, the
        // system's own for what Megler or Windows does: megler.AppRunner.systemResolveInfo.)
        if (l.isEmpty() && i.getComponent() == null && target == null) megler.Resolver.addOthers(i, l, flags);
        if (l.isEmpty()) {
            final ResolveInfo ours = megler.AppRunner.systemResolveInfo(i);
            if (ours != null) l.add(ours);
        }
        return l;
    }
    public List<ResolveInfo> queryIntentActivities(Intent i, ResolveInfoFlags flags) { return queryIntentActivities(i, (int) flags.getValue()); }
    public ResolveInfo resolveActivity(Intent i, int flags) { List<ResolveInfo> l = queryIntentActivities(i, flags); return l.isEmpty() ? null : l.get(0); }
    public ResolveInfo resolveActivity(Intent i, ResolveInfoFlags flags) { return resolveActivity(i, (int) flags.getValue()); }
    public ResolveInfo resolveService(Intent i, int flags) { List<ResolveInfo> l = queryIntentServices(i, flags); return l.isEmpty() ? null : l.get(0); }
    public ResolveInfo resolveService(Intent i, ResolveInfoFlags flags) { return resolveService(i, (int) flags.getValue()); }
    public List<ResolveInfo> queryIntentServices(Intent i, ResolveInfoFlags flags) { return queryIntentServices(i, (int) flags.getValue()); }
    /** The app's own services the intent reaches; and an intent meant for Google Play services (push registration, its APIs)
     *  resolves to it, as it is installed (megler.GooglePackages) -- apps take the first answer without checking for none.
     *  Then the other apps' services it reaches, which would be bound here (megler.PhoneApps.queryServices). */
    public List<ResolveInfo> queryIntentServices(Intent i, int flags) {
        ArrayList<ResolveInfo> l = new ArrayList<>();
        for (megler.Manifest.Component c : megler.Manifest.match(megler.Manifest.services, i, (flags & MATCH_DEFAULT_ONLY) != 0)) {
            if ((flags & MATCH_DISABLED_COMPONENTS) == 0 && !enabledNow(c)) continue;
            ResolveInfo r = new ResolveInfo(); r.serviceInfo = ownService(c); l.add(withFilter(r, c, i, flags));
        }
        // (A browser's Custom Tabs connection: Windows' browser's and each browser app's, Megler's -- megler.CustomTabs, issue #70)
        List<ResolveInfo> tabs = megler.CustomTabs.queryServices(i);
        if (tabs != null) { l.addAll(tabs); return l; }
        for (ServiceInfo external : megler.MicroG.query(i, flags)) { ResolveInfo r = new ResolveInfo(); r.serviceInfo = external; l.add(r); }
        if (l.isEmpty() && !megler.MicroG.installed() && googleService(i)) {
            ResolveInfo r = new ResolveInfo(); ServiceInfo s = new ServiceInfo();
            s.packageName = megler.GooglePackages.GMS; s.name = "com.google.android.gms.chimera.GmsIntentOperationService"; s.exported = true; s.enabled = true;
            try { s.applicationInfo = megler.GooglePackages.applicationInfo(s.packageName); } catch (Exception e) {}
            r.serviceInfo = s; l.add(r);
        }
        l.addAll(megler.PhoneApps.queryServices(i));
        // (Megler's text-to-speech engine, a system package's, which every app's TextToSpeech finds so: megler.Speech)
        l.addAll(megler.Speech.queryServices(i));
        return l;
    }
    private static boolean googleService(Intent i) {
        String p = i.getComponent() != null ? i.getComponent().getPackageName() : i.getPackage();
        String a = i.getAction();
        return megler.GooglePackages.GMS.equals(p) || (a != null && (a.startsWith("com.google.android.c2dm.intent.") || a.startsWith("com.google.android.gms.") || a.startsWith("com.google.firebase.")));
    }
    public List<ResolveInfo> queryBroadcastReceivers(Intent i, int flags) {
        ArrayList<ResolveInfo> l = new ArrayList<>();
        for (megler.Manifest.Component c : megler.Manifest.match(megler.Manifest.receivers, i, (flags & MATCH_DEFAULT_ONLY) != 0)) {
            if ((flags & MATCH_DISABLED_COMPONENTS) == 0 && !enabledNow(c)) continue;
            ResolveInfo r = new ResolveInfo(); r.activityInfo = ownActivity(c); l.add(withFilter(r, c, i, flags));
        }
        return l;
    }
    /*
     * An implicit intent's answer for a component of the app's own, as Android's resolver gives it: the priority of the filter
     * that took the intent, and with GET_RESOLVED_FILTER that filter itself (ResolveInfo.filter). The Google app's receivers
     * (17.6.63, ekuf) check a broadcast against their own filter so, asking for it by that flag, and ended the app on the
     * first push it got: "Attempt to invoke virtual method 'Object.getClass()' on a null object reference" in onReceive, the
     * filter null. An intent that names its component takes no filter, as on Android.
     */
    private static ResolveInfo withFilter(ResolveInfo r, megler.Manifest.Component c, Intent i, int flags) {
        if (i.getComponent() != null) return r;
        String type = megler.IntentMatch.typeOf(i);
        final boolean defaultOnly = (flags & MATCH_DEFAULT_ONLY) != 0;
        for (megler.Manifest.Filter f : c.filters) {
            if (!megler.IntentMatch.matches(f, i, type, defaultOnly)) continue;
            r.priority = f.priority;
            if ((flags & GET_RESOLVED_FILTER) != 0) r.filter = intentFilter(f);
            break;
        }
        return r;
    }
    public List<ResolveInfo> queryBroadcastReceivers(Intent i, ResolveInfoFlags flags) { return queryBroadcastReceivers(i, (int) flags.getValue()); }
    public List<ResolveInfo> queryIntentContentProviders(Intent i, int flags) { return new ArrayList<>(); }
    public List<ResolveInfo> queryIntentContentProviders(Intent i, ResolveInfoFlags flags) { return queryIntentContentProviders(i, (int) flags.getValue()); }
    public Intent getLaunchIntentForPackage(String pkg) {
        if (!mine(pkg)) {
            megler.PhoneApps.App other = megler.PhoneApps.find(pkg);
            return other == null || other.activity == null ? null
                : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(pkg, other.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        megler.Manifest.Component c = megler.Manifest.launcher();
        return c == null ? null : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(pkg, c.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    public Intent getLeanbackLaunchIntentForPackage(String pkg) { return null; }
    public List<PackageInfo> getInstalledPackages(int flags) {
        ArrayList<PackageInfo> l = new ArrayList<>();
        try { l.add(getPackageInfo(megler.Native.packageName(), flags)); } catch (NameNotFoundException e) {}
        for (megler.PhoneApps.App a : megler.PhoneApps.all()) l.add(megler.PhoneApps.packageInfo(a, flags));
        return l;
    }
    public List<PackageInfo> getInstalledPackages(PackageInfoFlags flags) { return getInstalledPackages((int) flags.getValue()); }
    public List<ApplicationInfo> getInstalledApplications(ApplicationInfoFlags flags) { return getInstalledApplications((int) flags.getValue()); }
    public List<ApplicationInfo> getInstalledApplications(int flags) {
        ArrayList<ApplicationInfo> l = new ArrayList<>();
        l.add(ApplicationInfo.self());
        for (megler.PhoneApps.App a : megler.PhoneApps.all()) l.add(megler.PhoneApps.applicationInfo(a));
        return l;
    }
    /*
     * The app's uid is the one the Google packages it hosts call from as well (GmsCore and Google Services Framework run in
     * its process, and Binder.getCallingUid is the app's), so they are the uid's packages too, as Android gives every
     * package of a shared user id; their own ApplicationInfo has a uid of theirs (megler.GooglePackages.sharedUid), whose
     * packages are theirs alone. Google Play services checks that a package a caller names is one of the calling uid's: its sign-in refused its own
     * backup module a token ("GLSActivity: Package not matching uid 10100 com.google.android.gms"), and WhatsApp's search
     * for its Google Drive backup failed until it said it took too long; Play Store said the same of it.
     */
    public String[] getPackagesForUid(int uid) {
        // Google Play services' and Google Services Framework's own uid (megler.GooglePackages.sharedUid): theirs alone.
        if (uid == megler.GooglePackages.SHARED_UID && uid != android.os.Process.myUid()) {
            java.util.ArrayList<String> google = new java.util.ArrayList<>();
            if (megler.MicroG.installed()) google.add(megler.GooglePackages.GMS);
            if (megler.Gsf.packageInfo(megler.GooglePackages.GSF) != null) google.add(megler.GooglePackages.GSF);
            return google.isEmpty() ? null : google.toArray(new String[0]);
        }
        if (uid == android.os.Process.SYSTEM_UID) return new String[] { "android" };
        String other = otherOfUid(uid);
        if (other != null) return new String[] { other };
        if (uid != android.os.Process.myUid()) return null;
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        out.add(megler.Native.packageName());
        if (megler.MicroG.installed() && !out.contains(megler.GooglePackages.GMS)) out.add(megler.GooglePackages.GMS);
        if (megler.Gsf.packageInfo(megler.GooglePackages.GSF) != null && !out.contains(megler.GooglePackages.GSF)) out.add(megler.GooglePackages.GSF);
        return out.toArray(new String[0]);
    }
    public String getNameForUid(int uid) {
        if (uid == megler.GooglePackages.SHARED_UID && uid != android.os.Process.myUid()) return "com.google.uid.shared:" + uid;   /* a shared uid's name, as Android's */
        if (uid == android.os.Process.SYSTEM_UID) return "android.uid.system:" + uid;
        String other = otherOfUid(uid);
        if (other != null) return other;
        return uid == android.os.Process.myUid() ? megler.Native.packageName() : null;
    }
    /* Another app the phone has by its uid (megler.PhoneApps gives each one of its own; one connected with this process,
       megler.Peers, may not be in its list yet), else null: the running app's. */
    private static String otherOfUid(int uid) {
        if (uid == android.os.Process.myUid()) return null;
        String peer = megler.Peers.packageOfUid(uid);
        if (peer != null) return peer;
        for (megler.PhoneApps.App a : megler.PhoneApps.all()) if (a.uid == uid) return a.packageName;
        return null;
    }
    public int getPackageUid(String pkg, int flags) throws NameNotFoundException { if ("android".equals(pkg)) return android.os.Process.SYSTEM_UID; if (!mine(pkg) && megler.GooglePackages.is(pkg)) return megler.GooglePackages.applicationInfo(pkg).uid; if (!mine(pkg)) { megler.PhoneApps.App a = megler.PhoneApps.find(pkg); if (a != null) return a.uid; throw new NameNotFoundException(pkg); } return android.os.Process.myUid(); }
    public int getPackageUid(String pkg, PackageInfoFlags flags) throws NameNotFoundException { return getPackageUid(pkg, (int) flags.getValue()); }
    /* components the app enabled or disabled (Instagram turns its own on in stages and checks each took), kept across launches */
    private static java.util.Properties sStates;
    private static synchronized java.util.Properties states() {
        if (sStates == null) {
            sStates = new java.util.Properties();
            try (java.io.FileInputStream in = new java.io.FileInputStream(stateFile())) { sStates.load(in); } catch (Exception e) {}
        }
        return sStates;
    }
    private static java.io.File stateFile() { return new java.io.File(ApplicationInfo.self().dataDir, ".megler-component-states"); }
    public void setComponentEnabledSetting(ComponentName c, int state, int flags) {
        if (c == null) throw new IllegalArgumentException("ComponentName must not be null");
        if (!has(c.getPackageName())) throw unknown("component", c.getPackageName(), c.toString());
        if (!mine(c.getPackageName())) {
            // (Google Play services' code in this process asks this package manager about components of their own, which it turns on as it sets a module up: megler.MicroG.enabled reads them here.)
            if (!megler.GooglePackages.is(c.getPackageName()))
                throw new SecurityException("Attempt to change component state; pid=" + android.os.Process.myPid() + ", uid=" + android.os.Process.myUid() + ", package=" + c.getPackageName());
            keepState(c.flattenToString(), state);
            return;
        }
        final String cls = ownClass(c);
        if (!hasComponent(cls)) throw unknown("component", c.getPackageName(), c.toString());
        keepState(new ComponentName(c.getPackageName(), cls).flattenToString(), state);
    }
    private static void keepState(String k, int state) { meglerKeep(k, state == COMPONENT_ENABLED_STATE_DEFAULT ? null : Integer.toString(state)); }
    /** Megler: what the system keeps for the app's package besides its components' states -- the languages it chose for itself (megler.Look) --, in the same file; null where it is not set. */
    public static String meglerKept(String k) { synchronized (PackageManager.class) { return states().getProperty(k); } }
    public static void meglerKeep(String k, String v) {
        synchronized (PackageManager.class) {
            java.util.Properties p = states();
            if (v == null ? p.remove(k) == null : v.equals(p.setProperty(k, v))) return;    /* unchanged */
            /* written once, shortly after a burst of changes (apps set hundreds at start-up) */
            if (sSavePending) return;
            sSavePending = true;
        }
        new Thread(() -> {
            try { Thread.sleep(500); } catch (InterruptedException e) {}
            synchronized (PackageManager.class) {
                sSavePending = false;
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(stateFile())) { sStates.store(out, null); } catch (Exception e) {}
            }
        }, "megler-component-states").start();
    }
    private static boolean sSavePending;
    public void setComponentEnabledSettings(java.util.List settings) {
        for (Object o : settings) { ComponentEnabledSetting s = (ComponentEnabledSetting) o; setComponentEnabledSetting(s.getComponentName(), s.getEnabledState(), s.getEnabledFlags()); }
    }
    /*
     * A component's state: what the app set, else its manifest's (DEFAULT). A component of a package the phone does not have is
     * IllegalArgumentException("Unknown component: ..."), as Android's package manager answers, and apps take that for the
     * package's absence; an application's state likewise ("Unknown package: ..."). Facebook asks so whether Meta's App Manager
     * (com.facebook.appmanager, the updater of phones that came with Meta's apps) is there, to know whether its terms for such
     * phones come first. Told DEFAULT, it took the App Manager to be there, did not find its receivers, went on to the SIM's
     * country, and opened those terms ("Meta uses a preinstalled service to update apps...", the screen
     * oxygen_preloads_terms_of_service) each time its sign-in began: at every start signed out on the HP Elite x3
     * (0.1.0.671), and on an Italian user's phone, whose sign-in went back to them again and again. (Facebook 583: X.9RD,
     * which takes IllegalArgumentException for "no App Manager", and no terms.)
     */
    public int getComponentEnabledSetting(ComponentName c) {
        if (c == null) return COMPONENT_ENABLED_STATE_DEFAULT;
        // (The WebView's developer mode, which Megler keeps in the DevTools app's stead: megler.WebViewFlags.)
        int webView = megler.WebViewFlags.state(c);
        if (webView >= 0) return webView;
        if (!has(c.getPackageName())) throw unknown("component", c.getPackageName(), c.toString());
        final String cls = ownClass(c);
        final String key = cls != null ? new ComponentName(c.getPackageName(), cls).flattenToString() : c.flattenToString();
        synchronized (PackageManager.class) { String v = states().getProperty(key); return v == null ? COMPONENT_ENABLED_STATE_DEFAULT : Integer.parseInt(v); }
    }
    /*
     * Whether a component of the app's own is enabled now: as the app set it (setComponentEnabledSetting), else as its manifest
     * says -- android:enabled, a literal or a boolean resource of the app's (Android's Settings has its Tips & support on
     * config_support_enabled).
     */
    public static boolean enabledNow(megler.Manifest.Component m) {
        if (m == null) return false;
        try {
            String v;
            synchronized (PackageManager.class) { v = states().getProperty(new ComponentName(megler.Native.packageName(), m.name).flattenToString()); }
            int state = v == null ? COMPONENT_ENABLED_STATE_DEFAULT : Integer.parseInt(v);
            if (state != COMPONENT_ENABLED_STATE_DEFAULT) return state == COMPONENT_ENABLED_STATE_ENABLED;
            return enabledInManifest(m);
        } catch (RuntimeException e) { return m.enabled; }
    }
    private static boolean enabledInManifest(megler.Manifest.Component m) {
        if (m.enabledResource != 0) {
            try { return megler.ContextImpl.app().getResources().getBoolean(m.enabledResource); } catch (RuntimeException e) {}
        }
        return m.enabled;
    }
    /* (The app's own word on itself, kept as those on its components are; that it is off is not acted on, as it runs.) */
    public void setApplicationEnabledSetting(String pkg, int state, int flags) {
        if (!has(pkg)) throw unknown("package", pkg, pkg);
        if (!mine(pkg)) throw new SecurityException("Attempt to change component state; pid=" + android.os.Process.myPid() + ", uid=" + android.os.Process.myUid() + ", package=" + pkg);
        keepState(pkg, state);
    }
    public int getApplicationEnabledSetting(String pkg) {
        if (!has(pkg)) throw unknown("package", pkg, pkg);
        if (!mine(pkg)) return COMPONENT_ENABLED_STATE_DEFAULT;
        final String v;
        synchronized (PackageManager.class) { v = states().getProperty(pkg); }
        return v == null ? COMPONENT_ENABLED_STATE_DEFAULT : Integer.parseInt(v);
    }
    /** Whether the phone has the package, as getPackageInfo answers: the app, the platform, the Google packages, the phone's other apps. */
    private static boolean has(String pkg) {
        return mine(pkg) || "android".equals(pkg) || megler.GooglePackages.is(pkg) || megler.PhoneApps.find(pkg) != null;
    }
    private static final java.util.HashSet<String> sUnknownSaid = new java.util.HashSet<>();
    /* Android's answer for a package the phone does not have; the log says it once a package, which is often all it has to explain why an app went another way. */
    private static IllegalArgumentException unknown(String what, String pkg, String name) {
        synchronized (sUnknownSaid) {
            if (sUnknownSaid.add(pkg))
                android.util.Log.i("Megler", "the enabled state of a " + what + " of " + pkg + ", which the phone does not have: IllegalArgumentException, as Android answers");
        }
        return new IllegalArgumentException("Unknown " + what + ": " + name);
    }
    public boolean isSafeMode() { return false; }
    public boolean isInstantApp() { return false; }
    public boolean isInstantApp(String pkg) { return false; }
    // An app may ask to install others: Megler's installer has the APK and asks the user (megler.Installs).
    public boolean canRequestPackageInstalls() { return true; }
    private final PackageInstaller meglerInstaller = new PackageInstaller();
    public PackageInstaller getPackageInstaller() { return meglerInstaller; }
    /** The ART manager (a system API): no runtime profiles here (android.content.pm.dex.ArtManager); Play Store's profile job asks. */
    public android.content.pm.dex.ArtManager getArtManager() { return new android.content.pm.dex.ArtManager(); }
    public android.content.pm.ModuleInfo getModuleInfo(String pkg, int flags) throws NameNotFoundException { throw new NameNotFoundException(pkg); }
    public List<SharedLibraryInfo> getSharedLibraries(int flags) { return new ArrayList<>(); }
    public boolean isPackageSuspended() { return false; }
    public CharSequence getUserBadgedLabel(CharSequence l, android.os.UserHandle u) { return l; }
    public android.graphics.drawable.Drawable getUserBadgedIcon(android.graphics.drawable.Drawable d, android.os.UserHandle u) { return d; }
    /* (Android's: null, said in the log, where the package or the resource is not there; the caller goes on without it.) */
    public android.content.res.XmlResourceParser getXml(String pkg, int res, ApplicationInfo a) {
        String p = itemPackage(pkg, a);
        android.content.res.Resources r = resourcesOf(p);
        if (r == null) {
            android.util.Log.w("PackageManager", "Failure retrieving resources for " + p);
            return null;
        }
        try {
            return r.getXml(res);
        } catch (RuntimeException e) {
            android.util.Log.w("PackageManager", "Failure retrieving xml 0x" + Integer.toHexString(res) + " in package " + p, e);
            return null;
        }
    }
    public android.content.pm.ChangedPackages getChangedPackages(int seq) { return null; }
    public void addPermissionMegler() {}
    public Bundle_ getSuspendedPackageAppExtrasMegler() { return null; }
    interface Bundle_ {}
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final java.lang.String ACTION_REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS";
    public static final java.lang.String ACTION_REQUEST_PERMISSIONS_FOR_OTHER = "android.content.pm.action.REQUEST_PERMISSIONS_FOR_OTHER";
    public static final java.lang.String ACTION_VERIFY_DEVELOPER = "android.content.pm.action.VERIFY_DEVELOPER";
    public static final boolean APPLY_DEFAULT_TO_DEVICE_PROTECTED_STORAGE = true;
    public static java.lang.String APP_DETAILS_ACTIVITY_CLASS_NAME;
    public static final boolean APP_ENUMERATION_ENABLED_BY_DEFAULT = true;
    public static final int APP_METADATA_SOURCE_APK = 1;
    public static final int APP_METADATA_SOURCE_INSTALLER = 2;
    public static final int APP_METADATA_SOURCE_SYSTEM_IMAGE = 3;
    public static final int APP_METADATA_SOURCE_UNKNOWN = 0;
    public static final int CERT_INPUT_RAW_X509 = 0;
    public static final int DELETE_ALL_USERS = 2;
    public static final int DELETE_ARCHIVE = 16;
    public static final int DELETE_CHATTY = -2147483648;
    public static final int DELETE_DONT_KILL_APP = 8;
    public static final int DELETE_FAILED_ABORTED = -5;
    public static final int DELETE_FAILED_APP_PINNED = -7;
    public static final int DELETE_FAILED_DEVICE_POLICY_MANAGER = -2;
    public static final int DELETE_FAILED_FOR_CHILD_PROFILE = -8;
    public static final int DELETE_FAILED_INTERNAL_ERROR = -1;
    public static final int DELETE_FAILED_OWNER_BLOCKED = -4;
    public static final int DELETE_FAILED_USED_SHARED_LIBRARY = -6;
    public static final int DELETE_FAILED_USER_RESTRICTED = -3;
    public static final int DELETE_KEEP_DATA = 1;
    public static final int DELETE_SUCCEEDED = 1;
    public static final int DELETE_SYSTEM_APP = 4;
    public static final boolean ENABLE_SHARED_UID_MIGRATION = true;
    public static final java.lang.String EXTRA_FAILURE_EXISTING_PACKAGE = "android.content.pm.extra.FAILURE_EXISTING_PACKAGE";
    public static final java.lang.String EXTRA_FAILURE_EXISTING_PERMISSION = "android.content.pm.extra.FAILURE_EXISTING_PERMISSION";
    public static final java.lang.String EXTRA_INTENT_FILTER_VERIFICATION_HOSTS = "android.content.pm.extra.INTENT_FILTER_VERIFICATION_HOSTS";
    public static final java.lang.String EXTRA_INTENT_FILTER_VERIFICATION_ID = "android.content.pm.extra.INTENT_FILTER_VERIFICATION_ID";
    public static final java.lang.String EXTRA_INTENT_FILTER_VERIFICATION_PACKAGE_NAME = "android.content.pm.extra.INTENT_FILTER_VERIFICATION_PACKAGE_NAME";
    public static final java.lang.String EXTRA_INTENT_FILTER_VERIFICATION_URI_SCHEME = "android.content.pm.extra.INTENT_FILTER_VERIFICATION_URI_SCHEME";
    public static final java.lang.String EXTRA_MOVE_ID = "android.content.pm.extra.MOVE_ID";
    public static final java.lang.String EXTRA_PACKAGE_MONITOR_CALLBACK_RESULT = "android.content.pm.extra.EXTRA_PACKAGE_MONITOR_CALLBACK_RESULT";
    public static final java.lang.String EXTRA_REQUEST_PERMISSIONS_DEVICE_ID = "android.content.pm.extra.REQUEST_PERMISSIONS_DEVICE_ID";
    public static final java.lang.String EXTRA_REQUEST_PERMISSIONS_LEGACY_ACCESS_PERMISSION_NAMES = "android.content.pm.extra.REQUEST_PERMISSIONS_LEGACY_ACCESS_PERMISSION_NAMES";
    public static final java.lang.String EXTRA_REQUEST_PERMISSIONS_NAMES = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES";
    public static final java.lang.String EXTRA_REQUEST_PERMISSIONS_RESULTS = "android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS";
    public static final java.lang.String EXTRA_USER_ACTION_REQUIRED = "android.content.pm.extra.USER_ACTION_REQUIRED";
    public static final java.lang.String EXTRA_VERIFICATION_INSTALLER_PACKAGE = "android.content.pm.extra.VERIFICATION_INSTALLER_PACKAGE";
    public static final java.lang.String EXTRA_VERIFICATION_INSTALLER_UID = "android.content.pm.extra.VERIFICATION_INSTALLER_UID";
    public static final java.lang.String EXTRA_VERIFICATION_INSTALL_FLAGS = "android.content.pm.extra.VERIFICATION_INSTALL_FLAGS";
    public static final java.lang.String EXTRA_VERIFICATION_LONG_VERSION_CODE = "android.content.pm.extra.VERIFICATION_LONG_VERSION_CODE";
    public static final java.lang.String EXTRA_VERIFICATION_PACKAGE_NAME = "android.content.pm.extra.VERIFICATION_PACKAGE_NAME";
    public static final java.lang.String EXTRA_VERIFICATION_RESULT = "android.content.pm.extra.VERIFICATION_RESULT";
    public static final java.lang.String EXTRA_VERIFICATION_ROOT_HASH = "android.content.pm.extra.VERIFICATION_ROOT_HASH";
    public static final java.lang.String EXTRA_VERIFICATION_URI = "android.content.pm.extra.VERIFICATION_URI";
    public static final java.lang.String EXTRA_VERIFICATION_VERSION_CODE = "android.content.pm.extra.VERIFICATION_VERSION_CODE";
    public static final java.lang.String FEATURE_ADOPTABLE_STORAGE = "android.software.adoptable_storage";
    public static final java.lang.String FEATURE_APP_COMPAT_OVERRIDES = "android.software.app_compat_overrides";
    public static final java.lang.String FEATURE_APP_ENUMERATION = "android.software.app_enumeration";
    public static final java.lang.String FEATURE_ASSIST_GESTURE = "android.hardware.sensor.assist";
    public static final java.lang.String FEATURE_AUDIO_LOW_LATENCY = "android.hardware.audio.low_latency";
    public static final java.lang.String FEATURE_AUDIO_PRO = "android.hardware.audio.pro";
    public static final java.lang.String FEATURE_AUDIO_SPATIAL_HEADTRACKING_LOW_LATENCY = "android.hardware.audio.spatial.headtracking.low_latency";
    public static final java.lang.String FEATURE_AUTOFILL = "android.software.autofill";
    public static final java.lang.String FEATURE_BLUETOOTH_LE_CHANNEL_SOUNDING = "android.hardware.bluetooth_le.channel_sounding";
    public static final java.lang.String FEATURE_BROADCAST_RADIO = "android.hardware.broadcastradio";
    public static final java.lang.String FEATURE_CAMERA_AR = "android.hardware.camera.ar";
    public static final java.lang.String FEATURE_CAMERA_CAPABILITY_MANUAL_POST_PROCESSING = "android.hardware.camera.capability.manual_post_processing";
    public static final java.lang.String FEATURE_CAMERA_CAPABILITY_MANUAL_SENSOR = "android.hardware.camera.capability.manual_sensor";
    public static final java.lang.String FEATURE_CAMERA_CAPABILITY_RAW = "android.hardware.camera.capability.raw";
    public static final java.lang.String FEATURE_CAMERA_CONCURRENT = "android.hardware.camera.concurrent";
    public static final java.lang.String FEATURE_CAMERA_EXTERNAL = "android.hardware.camera.external";
    public static final java.lang.String FEATURE_CAMERA_LEVEL_FULL = "android.hardware.camera.level.full";
    public static final java.lang.String FEATURE_CANT_SAVE_STATE = "android.software.cant_save_state";
    public static final java.lang.String FEATURE_CAR_DISPLAY_COMPATIBILITY = "android.software.car.display_compatibility";
    public static final java.lang.String FEATURE_CAR_SPLITSCREEN_MULTITASKING = "android.software.car.splitscreen_multitasking";
    public static final java.lang.String FEATURE_CAR_TEMPLATES_HOST = "android.software.car.templates_host";
    public static final java.lang.String FEATURE_CAR_TEMPLATES_HOST_MEDIA = "android.software.car.templates_host.media";
    public static final java.lang.String FEATURE_COMMUNAL_MODE = "android.software.communal_mode";
    public static final java.lang.String FEATURE_COMPANION_DEVICE_SETUP = "android.software.companion_device_setup";
    public static final java.lang.String FEATURE_CONNECTION_SERVICE = "android.software.connectionservice";
    public static final java.lang.String FEATURE_CONSUMER_IR = "android.hardware.consumerir";
    public static final java.lang.String FEATURE_CONTEXTUAL_SEARCH_HELPER = "android.software.contextualsearch";
    public static final java.lang.String FEATURE_CONTEXT_HUB = "android.hardware.context_hub";
    public static final java.lang.String FEATURE_CONTROLS = "android.software.controls";
    public static final java.lang.String FEATURE_CREDENTIALS = "android.software.credentials";
    public static final java.lang.String FEATURE_CTS = "android.software.cts";
    public static final java.lang.String FEATURE_DEVICE_ID_ATTESTATION = "android.software.device_id_attestation";
    public static final java.lang.String FEATURE_DEVICE_LOCK = "android.software.device_lock";
    public static final java.lang.String FEATURE_DEVICE_UNIQUE_ATTESTATION = "android.hardware.device_unique_attestation";
    public static final java.lang.String FEATURE_DREAM_OVERLAY = "android.software.dream_overlay";
    public static final java.lang.String FEATURE_EROFS = "android.software.erofs";
    public static final java.lang.String FEATURE_EROFS_LEGACY = "android.software.erofs_legacy";
    public static final java.lang.String FEATURE_ETHERNET = "android.hardware.ethernet";
    public static final java.lang.String FEATURE_EXPANDED_PICTURE_IN_PICTURE = "android.software.expanded_picture_in_picture";
    public static final java.lang.String FEATURE_FACE = "android.hardware.biometrics.face";
    public static final java.lang.String FEATURE_FAKETOUCH_MULTITOUCH_DISTINCT = "android.hardware.faketouch.multitouch.distinct";
    public static final java.lang.String FEATURE_FAKETOUCH_MULTITOUCH_JAZZHAND = "android.hardware.faketouch.multitouch.jazzhand";
    public static final java.lang.String FEATURE_FELICA = "android.hardware.felica";
    public static final java.lang.String FEATURE_FILE_BASED_ENCRYPTION = "android.software.file_based_encryption";
    public static final java.lang.String FEATURE_GAME_SERVICE = "android.software.game_service";
    public static final java.lang.String FEATURE_HDMI_CEC = "android.hardware.hdmi.cec";
    public static final java.lang.String FEATURE_HIFI_SENSORS = "android.hardware.sensor.hifi_sensors";
    public static final java.lang.String FEATURE_IDENTITY_CREDENTIAL_HARDWARE = "android.hardware.identity_credential";
    public static final java.lang.String FEATURE_IDENTITY_CREDENTIAL_HARDWARE_DIRECT_ACCESS = "android.hardware.identity_credential_direct_access";
    public static final java.lang.String FEATURE_INCREMENTAL_DELIVERY = "android.software.incremental_delivery";
    public static final java.lang.String FEATURE_IPSEC_TUNNELS = "android.software.ipsec_tunnels";
    public static final java.lang.String FEATURE_IPSEC_TUNNEL_MIGRATION = "android.software.ipsec_tunnel_migration";
    public static final java.lang.String FEATURE_IRIS = "android.hardware.biometrics.iris";
    public static final java.lang.String FEATURE_KEYSTORE_APP_ATTEST_KEY = "android.hardware.keystore.app_attest_key";
    public static final java.lang.String FEATURE_KEYSTORE_LIMITED_USE_KEY = "android.hardware.keystore.limited_use_key";
    public static final java.lang.String FEATURE_KEYSTORE_SINGLE_USE_KEY = "android.hardware.keystore.single_use_key";
    public static final java.lang.String FEATURE_LEANBACK_ONLY = "android.software.leanback_only";
    public static final java.lang.String FEATURE_LIVE_TV = "android.software.live_tv";
    public static final java.lang.String FEATURE_LOCATION_NETWORK = "android.hardware.location.network";
    public static final java.lang.String FEATURE_LOWPAN = "android.hardware.lowpan";
    public static final java.lang.String FEATURE_MANAGED_PROFILES = "android.software.managed_users";
    public static final java.lang.String FEATURE_MIDI = "android.software.midi";
    public static final java.lang.String FEATURE_NFC_ANY = "android.hardware.nfc.any";
    public static final java.lang.String FEATURE_NFC_BEAM = "android.sofware.nfc.beam";
    public static final java.lang.String FEATURE_NFC_CHARGING = "android.hardware.nfc.charging";
    public static final java.lang.String FEATURE_NFC_HCE = "android.hardware.nfc.hce";
    public static final java.lang.String FEATURE_NFC_HOST_CARD_EMULATION = "android.hardware.nfc.hce";
    public static final java.lang.String FEATURE_NFC_HOST_CARD_EMULATION_NFCF = "android.hardware.nfc.hcef";
    public static final java.lang.String FEATURE_NFC_OFF_HOST_CARD_EMULATION_ESE = "android.hardware.nfc.ese";
    public static final java.lang.String FEATURE_NFC_OFF_HOST_CARD_EMULATION_UICC = "android.hardware.nfc.uicc";
    public static final java.lang.String FEATURE_OPENGLES_DEQP_LEVEL = "android.software.opengles.deqp.level";
    public static final java.lang.String FEATURE_RAM_LOW = "android.hardware.ram.low";
    public static final java.lang.String FEATURE_RAM_NORMAL = "android.hardware.ram.normal";
    public static final java.lang.String FEATURE_REBOOT_ESCROW = "android.hardware.reboot_escrow";
    public static final java.lang.String FEATURE_ROTARY_ENCODER_LOW_RES = "android.hardware.rotaryencoder.lowres";
    public static final java.lang.String FEATURE_SDK_SANDBOX_WORK_PROFILE_INSTALL = "android.software.sdksandbox.sdk_install_work_profile";
    public static final java.lang.String FEATURE_SECURELY_REMOVES_USERS = "android.software.securely_removes_users";
    public static final java.lang.String FEATURE_SECURITY_MODEL_COMPATIBLE = "android.hardware.security.model.compatible";
    public static final java.lang.String FEATURE_SENSOR_ACCELEROMETER_LIMITED_AXES = "android.hardware.sensor.accelerometer_limited_axes";
    public static final java.lang.String FEATURE_SENSOR_ACCELEROMETER_LIMITED_AXES_UNCALIBRATED = "android.hardware.sensor.accelerometer_limited_axes_uncalibrated";
    public static final java.lang.String FEATURE_SENSOR_AMBIENT_TEMPERATURE = "android.hardware.sensor.ambient_temperature";
    public static final java.lang.String FEATURE_SENSOR_BAROMETER = "android.hardware.sensor.barometer";
    public static final java.lang.String FEATURE_SENSOR_DYNAMIC_HEAD_TRACKER = "android.hardware.sensor.dynamic.head_tracker";
    public static final java.lang.String FEATURE_SENSOR_GYROSCOPE_LIMITED_AXES = "android.hardware.sensor.gyroscope_limited_axes";
    public static final java.lang.String FEATURE_SENSOR_GYROSCOPE_LIMITED_AXES_UNCALIBRATED = "android.hardware.sensor.gyroscope_limited_axes_uncalibrated";
    public static final java.lang.String FEATURE_SENSOR_HEADING = "android.hardware.sensor.heading";
    public static final java.lang.String FEATURE_SENSOR_HEART_RATE = "android.hardware.sensor.heartrate";
    public static final java.lang.String FEATURE_SENSOR_HEART_RATE_ECG = "android.hardware.sensor.heartrate.ecg";
    public static final java.lang.String FEATURE_SENSOR_HINGE_ANGLE = "android.hardware.sensor.hinge_angle";
    public static final java.lang.String FEATURE_SENSOR_LIGHT = "android.hardware.sensor.light";
    public static final java.lang.String FEATURE_SENSOR_PROXIMITY = "android.hardware.sensor.proximity";
    public static final java.lang.String FEATURE_SENSOR_RELATIVE_HUMIDITY = "android.hardware.sensor.relative_humidity";
    public static final java.lang.String FEATURE_SENSOR_STEP_COUNTER = "android.hardware.sensor.stepcounter";
    public static final java.lang.String FEATURE_SENSOR_STEP_DETECTOR = "android.hardware.sensor.stepdetector";
    public static final java.lang.String FEATURE_SE_OMAPI_ESE = "android.hardware.se.omapi.ese";
    public static final java.lang.String FEATURE_SE_OMAPI_SD = "android.hardware.se.omapi.sd";
    public static final java.lang.String FEATURE_SE_OMAPI_UICC = "android.hardware.se.omapi.uicc";
    public static final java.lang.String FEATURE_SIP = "android.software.sip";
    public static final java.lang.String FEATURE_SIP_VOIP = "android.software.sip.voip";
    public static final java.lang.String FEATURE_SLICES_DISABLED = "android.software.slices_disabled";
    public static final java.lang.String FEATURE_TELECOM = "android.software.telecom";
    public static final java.lang.String FEATURE_TELEPHONY_CALLING = "android.hardware.telephony.calling";
    public static final java.lang.String FEATURE_TELEPHONY_CARRIERLOCK = "android.hardware.telephony.carrierlock";
    public static final java.lang.String FEATURE_TELEPHONY_CDMA = "android.hardware.telephony.cdma";
    public static final java.lang.String FEATURE_TELEPHONY_DATA = "android.hardware.telephony.data";
    public static final java.lang.String FEATURE_TELEPHONY_EUICC = "android.hardware.telephony.euicc";
    public static final java.lang.String FEATURE_TELEPHONY_EUICC_MEP = "android.hardware.telephony.euicc.mep";
    public static final java.lang.String FEATURE_TELEPHONY_GSM = "android.hardware.telephony.gsm";
    public static final java.lang.String FEATURE_TELEPHONY_IMS = "android.hardware.telephony.ims";
    public static final java.lang.String FEATURE_TELEPHONY_IMS_SINGLE_REGISTRATION = "android.hardware.telephony.ims.singlereg";
    public static final java.lang.String FEATURE_TELEPHONY_MBMS = "android.hardware.telephony.mbms";
    public static final java.lang.String FEATURE_TELEPHONY_MESSAGING = "android.hardware.telephony.messaging";
    public static final java.lang.String FEATURE_TELEPHONY_RADIO_ACCESS = "android.hardware.telephony.radio.access";
    public static final java.lang.String FEATURE_TELEPHONY_SATELLITE = "android.hardware.telephony.satellite";
    public static final java.lang.String FEATURE_TELEPHONY_SUBSCRIPTION = "android.hardware.telephony.subscription";
    public static final java.lang.String FEATURE_THREAD_NETWORK = "android.hardware.thread_network";
    public static final java.lang.String FEATURE_TUNER = "android.hardware.tv.tuner";
    public static final java.lang.String FEATURE_USB_ACCESSORY = "android.hardware.usb.accessory";
    public static final java.lang.String FEATURE_UWB = "android.hardware.uwb";
    public static final java.lang.String FEATURE_VERIFIED_BOOT = "android.software.verified_boot";
    public static final java.lang.String FEATURE_VIRTUALIZATION_FRAMEWORK = "android.software.virtualization_framework";
    public static final java.lang.String FEATURE_VOICE_RECOGNIZERS = "android.software.voice_recognizers";
    public static final java.lang.String FEATURE_VR_HEADTRACKING = "android.hardware.vr.headtracking";
    public static final java.lang.String FEATURE_VR_MODE = "android.software.vr.mode";
    public static final java.lang.String FEATURE_VR_MODE_HIGH_PERFORMANCE = "android.hardware.vr.high_performance";
    public static final java.lang.String FEATURE_VULKAN_DEQP_LEVEL = "android.software.vulkan.deqp.level";
    public static final java.lang.String FEATURE_VULKAN_HARDWARE_COMPUTE = "android.hardware.vulkan.compute";
    public static final java.lang.String FEATURE_WALLET_LOCATION_BASED_SUGGESTIONS = "android.software.wallet_location_based_suggestions";
    public static final java.lang.String FEATURE_WIFI_AWARE = "android.hardware.wifi.aware";
    public static final java.lang.String FEATURE_WIFI_DIRECT = "android.hardware.wifi.direct";
    public static final java.lang.String FEATURE_WIFI_PASSPOINT = "android.hardware.wifi.passpoint";
    public static final java.lang.String FEATURE_WIFI_RTT = "android.hardware.wifi.rtt";
    public static final java.lang.String FEATURE_WINDOW_MAGNIFICATION = "android.software.window_magnification";
    public static final java.lang.String FEATURE_XR_API_OPENXR = "android.software.xr.api.openxr";
    public static final java.lang.String FEATURE_XR_API_SPATIAL = "android.software.xr.api.spatial";
    public static final java.lang.String FEATURE_XR_INPUT_CONTROLLER = "android.hardware.xr.input.controller";
    public static final java.lang.String FEATURE_XR_INPUT_EYE_TRACKING = "android.hardware.xr.input.eye_tracking";
    public static final java.lang.String FEATURE_XR_INPUT_HAND_TRACKING = "android.hardware.xr.input.hand_tracking";
    public static final java.lang.String FEATURE_XR_PERIPHERAL = "android.hardware.type.xr_peripheral";
    public static final long FILTER_APPLICATION_QUERY = 135549675L;
    public static final int FLAGS_PERMISSION_RESERVED_PERMISSION_CONTROLLER = -268435456;
    public static final int FLAGS_PERMISSION_RESTRICTION_ANY_EXEMPT = 14336;
    public static final int FLAG_PERMISSION_APPLY_RESTRICTION = 16384;
    public static final int FLAG_PERMISSION_AUTO_REVOKED = 131072;
    public static final int FLAG_PERMISSION_GRANTED_BY_DEFAULT = 32;
    public static final int FLAG_PERMISSION_GRANTED_BY_ROLE = 32768;
    public static final int FLAG_PERMISSION_ONE_TIME = 65536;
    public static final int FLAG_PERMISSION_POLICY_FIXED = 4;
    public static final int FLAG_PERMISSION_RESTRICTION_INSTALLER_EXEMPT = 2048;
    public static final int FLAG_PERMISSION_RESTRICTION_SYSTEM_EXEMPT = 4096;
    public static final int FLAG_PERMISSION_RESTRICTION_UPGRADE_EXEMPT = 8192;
    public static final int FLAG_PERMISSION_REVIEW_REQUIRED = 64;
    public static final int FLAG_PERMISSION_REVOKED_COMPAT = 8;
    public static final int FLAG_PERMISSION_REVOKE_ON_UPGRADE = 8;
    public static final int FLAG_PERMISSION_REVOKE_WHEN_REQUESTED = 128;
    public static final int FLAG_PERMISSION_SELECTED_LOCATION_ACCURACY = 524288;
    public static final int FLAG_PERMISSION_SYSTEM_FIXED = 16;
    public static final int FLAG_PERMISSION_USER_FIXED = 2;
    public static final int FLAG_PERMISSION_USER_SENSITIVE_WHEN_DENIED = 512;
    public static final int FLAG_PERMISSION_USER_SENSITIVE_WHEN_GRANTED = 256;
    public static final int FLAG_PERMISSION_USER_SET = 1;
    public static final int FLAG_PERMISSION_WHITELIST_INSTALLER = 2;
    public static final int FLAG_PERMISSION_WHITELIST_SYSTEM = 1;
    public static final int FLAG_PERMISSION_WHITELIST_UPGRADE = 4;
    public static final int FLAG_SUSPEND_QUARANTINED = 1;
    public static final int GET_ATTRIBUTIONS = -2147483648;
    public static final long GET_ATTRIBUTIONS_LONG = 2147483648L;
    public static final int GET_DISABLED_UNTIL_USED_COMPONENTS = 32768;
    public static final int INSTALL_ACTIVATION_FAILED = -128;
    public static final int INSTALL_ALLOCATE_AGGRESSIVE = 32768;
    public static final int INSTALL_ALLOW_DOWNGRADE = 1048576;
    public static final int INSTALL_ALLOW_TEST = 4;
    public static final int INSTALL_ALL_USERS = 64;
    public static final int INSTALL_ALL_WHITELIST_RESTRICTED_PERMISSIONS = 4194304;
    public static final int INSTALL_APEX = 131072;
    public static final int INSTALL_ARCHIVED = 134217728;
    public static final int INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK = 16777216;
    public static final int INSTALL_DEVELOPMENT_FORCE_NON_STAGED_APEX_UPDATE = 1;
    public static final int INSTALL_DISABLE_ALLOWED_APEX_UPDATE_CHECK = 8388608;
    public static final int INSTALL_DISABLE_VERIFICATION = 524288;
    public static final int INSTALL_DONT_KILL_APP = 4096;
    public static final int INSTALL_ENABLE_ROLLBACK = 262144;
    public static final int INSTALL_FAILED_ABORTED = -115;
    public static final int INSTALL_FAILED_ALREADY_EXISTS = -1;
    public static final int INSTALL_FAILED_BAD_DEX_METADATA = -117;
    public static final int INSTALL_FAILED_BAD_PERMISSION_GROUP = -127;
    public static final int INSTALL_FAILED_BAD_SIGNATURE = -118;
    public static final int INSTALL_FAILED_CONFLICTING_PROVIDER = -13;
    public static final int INSTALL_FAILED_CONTAINER_ERROR = -18;
    public static final int INSTALL_FAILED_CPU_ABI_INCOMPATIBLE = -16;
    public static final int INSTALL_FAILED_DEPRECATED_SDK_VERSION = -29;
    public static final int INSTALL_FAILED_DEXOPT = -11;
    public static final int INSTALL_FAILED_DUPLICATE_PACKAGE = -5;
    public static final int INSTALL_FAILED_DUPLICATE_PERMISSION = -112;
    public static final int INSTALL_FAILED_DUPLICATE_PERMISSION_GROUP = -126;
    public static final int INSTALL_FAILED_INSUFFICIENT_STORAGE = -4;
    public static final int INSTALL_FAILED_INTERNAL_ERROR = -110;
    public static final int INSTALL_FAILED_INVALID_APK = -2;
    public static final int INSTALL_FAILED_INVALID_INSTALL_LOCATION = -19;
    public static final int INSTALL_FAILED_INVALID_URI = -3;
    public static final int INSTALL_FAILED_MEDIA_UNAVAILABLE = -20;
    public static final int INSTALL_FAILED_MISSING_FEATURE = -17;
    public static final int INSTALL_FAILED_MISSING_SHARED_LIBRARY = -9;
    public static final int INSTALL_FAILED_MISSING_SPLIT = -28;
    public static final int INSTALL_FAILED_MULTIPACKAGE_INCONSISTENCY = -120;
    public static final int INSTALL_FAILED_MULTI_ARCH_NOT_MATCH_ALL_NATIVE_ABIS = -131;
    public static final int INSTALL_FAILED_NEWER_SDK = -14;
    public static final int INSTALL_FAILED_NO_MATCHING_ABIS = -113;
    public static final int INSTALL_FAILED_NO_SHARED_USER = -6;
    public static final int INSTALL_FAILED_OLDER_SDK = -12;
    public static final int INSTALL_FAILED_OTHER_STAGED_SESSION_IN_PROGRESS = -119;
    public static final int INSTALL_FAILED_PACKAGE_CHANGED = -23;
    public static final int INSTALL_FAILED_PERMISSION_MODEL_DOWNGRADE = -26;
    public static final int INSTALL_FAILED_PRE_APPROVAL_NOT_AVAILABLE = -129;
    public static final int INSTALL_FAILED_PROCESS_NOT_DEFINED = -122;
    public static final int INSTALL_FAILED_REPLACE_COULDNT_DELETE = -10;
    public static final int INSTALL_FAILED_SANDBOX_VERSION_DOWNGRADE = -27;
    public static final int INSTALL_FAILED_SESSION_INVALID = -116;
    public static final int INSTALL_FAILED_SHARED_LIBRARY_BAD_CERTIFICATE_DIGEST = -130;
    public static final int INSTALL_FAILED_SHARED_USER_INCOMPATIBLE = -8;
    public static final int INSTALL_FAILED_TEST_ONLY = -15;
    public static final int INSTALL_FAILED_UID_CHANGED = -24;
    public static final int INSTALL_FAILED_UPDATE_INCOMPATIBLE = -7;
    public static final int INSTALL_FAILED_USER_RESTRICTED = -111;
    public static final int INSTALL_FAILED_VERIFICATION_FAILURE = -22;
    public static final int INSTALL_FAILED_VERIFICATION_TIMEOUT = -21;
    public static final int INSTALL_FAILED_VERSION_DOWNGRADE = -25;
    public static final int INSTALL_FAILED_WRONG_INSTALLED_VERSION = -121;
    public static final int INSTALL_FORCE_PERMISSION_PROMPT = 1024;
    public static final int INSTALL_FORCE_VOLUME_UUID = 512;
    public static final int INSTALL_FROM_ADB = 32;
    public static final int INSTALL_FROM_MANAGED_USER_OR_PROFILE = 67108864;
    public static final int INSTALL_FULL_APP = 16384;
    public static final int INSTALL_GRANT_ALL_REQUESTED_PERMISSIONS = 256;
    public static final int INSTALL_IGNORE_DEXOPT_PROFILE = 268435456;
    public static final int INSTALL_INSTANT_APP = 2048;
    public static final int INSTALL_INTERNAL = 16;
    public static final int INSTALL_PARSE_FAILED_BAD_MANIFEST = -101;
    public static final int INSTALL_PARSE_FAILED_BAD_PACKAGE_NAME = -106;
    public static final int INSTALL_PARSE_FAILED_BAD_SHARED_USER_ID = -107;
    public static final int INSTALL_PARSE_FAILED_CERTIFICATE_ENCODING = -105;
    public static final int INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES = -104;
    public static final int INSTALL_PARSE_FAILED_MANIFEST_EMPTY = -109;
    public static final int INSTALL_PARSE_FAILED_MANIFEST_MALFORMED = -108;
    public static final int INSTALL_PARSE_FAILED_NOT_APK = -100;
    public static final int INSTALL_PARSE_FAILED_NO_CERTIFICATES = -103;
    public static final int INSTALL_PARSE_FAILED_RESOURCES_ARSC_COMPRESSED = -124;
    public static final int INSTALL_PARSE_FAILED_SKIPPED = -125;
    public static final int INSTALL_PARSE_FAILED_UNEXPECTED_EXCEPTION = -102;
    public static final int INSTALL_REASON_DEVICE_RESTORE = 2;
    public static final int INSTALL_REASON_DEVICE_SETUP = 3;
    public static final int INSTALL_REASON_POLICY = 1;
    public static final int INSTALL_REASON_ROLLBACK = 5;
    public static final int INSTALL_REASON_USER = 4;
    public static final int INSTALL_REPLACE_EXISTING = 2;
    public static final int INSTALL_REQUEST_DOWNGRADE = 128;
    public static final int INSTALL_REQUEST_UPDATE_OWNERSHIP = 33554432;
    public static final int INSTALL_SCENARIO_BULK = 2;
    public static final int INSTALL_SCENARIO_BULK_SECONDARY = 3;
    public static final int INSTALL_SCENARIO_DEFAULT = 0;
    public static final int INSTALL_SCENARIO_FAST = 1;
    public static final int INSTALL_STAGED = 2097152;
    public static final int INSTALL_SUCCEEDED = 1;
    public static final int INSTALL_UNARCHIVE = 1073741824;
    public static final int INSTALL_UNARCHIVE_DRAFT = 536870912;
    public static final int INSTALL_UNKNOWN = 0;
    public static final int INSTALL_VIRTUAL_PRELOAD = 65536;
    public static final int INTENT_FILTER_DOMAIN_VERIFICATION_STATUS_ALWAYS = 2;
    public static final int INTENT_FILTER_DOMAIN_VERIFICATION_STATUS_ALWAYS_ASK = 4;
    public static final int INTENT_FILTER_DOMAIN_VERIFICATION_STATUS_ASK = 1;
    public static final int INTENT_FILTER_DOMAIN_VERIFICATION_STATUS_NEVER = 3;
    public static final int INTENT_FILTER_DOMAIN_VERIFICATION_STATUS_UNDEFINED = 0;
    public static final int INTENT_FILTER_VERIFICATION_FAILURE = -1;
    public static final int INTENT_FILTER_VERIFICATION_SUCCESS = 1;
    public static final int MASK_PERMISSION_FLAGS = 255;
    public static final int MASK_PERMISSION_FLAGS_ALL = 261119;
    public static final int MATCH_ANY_USER = 4194304;
    public static final long MATCH_ARCHIVED_PACKAGES = 4294967296L;
    public static final int MATCH_CLONE_PROFILE = 536870912;
    public static final long MATCH_CLONE_PROFILE_LONG = 17179869184L;
    public static final int MATCH_DEBUG_TRIAGED_MISSING = 268435456;
    public static final int MATCH_EXPLICITLY_VISIBLE_ONLY = 33554432;
    public static final int MATCH_FACTORY_ONLY = 2097152;
    public static final int MATCH_HIDDEN_UNTIL_INSTALLED_COMPONENTS = 536870912;
    public static final int MATCH_INSTANT = 8388608;
    public static final int MATCH_KNOWN_PACKAGES = 4202496;
    public static final long MATCH_QUARANTINED_COMPONENTS = 8589934592L;
    public static final int MATCH_STATIC_SHARED_AND_SDK_LIBRARIES = 67108864;
    public static final int MATCH_VISIBLE_TO_INSTANT_APP_ONLY = 16777216;
    public static final long MAXIMUM_VERIFICATION_TIMEOUT = 3600000L;
    public static final int MODULE_APEX_NAME = 1;
    public static final int MOVE_EXTERNAL_MEDIA = 2;
    public static final int MOVE_FAILED_3RD_PARTY_NOT_ALLOWED_ON_INTERNAL = -9;
    public static final int MOVE_FAILED_DEVICE_ADMIN = -8;
    public static final int MOVE_FAILED_DOESNT_EXIST = -2;
    public static final int MOVE_FAILED_INSUFFICIENT_STORAGE = -1;
    public static final int MOVE_FAILED_INTERNAL_ERROR = -6;
    public static final int MOVE_FAILED_INVALID_LOCATION = -5;
    public static final int MOVE_FAILED_LOCKED_USER = -10;
    public static final int MOVE_FAILED_OPERATION_PENDING = -7;
    public static final int MOVE_FAILED_SYSTEM_PACKAGE = -3;
    public static final int MOVE_INTERNAL = 1;
    public static final int MOVE_SUCCEEDED = -100;
    public static final int NOTIFY_PACKAGE_USE_ACTIVITY = 0;
    public static final int NOTIFY_PACKAGE_USE_BACKUP = 5;
    public static final int NOTIFY_PACKAGE_USE_BROADCAST_RECEIVER = 3;
    public static final int NOTIFY_PACKAGE_USE_CONTENT_PROVIDER = 4;
    public static final int NOTIFY_PACKAGE_USE_CROSS_PACKAGE = 6;
    public static final int NOTIFY_PACKAGE_USE_FOREGROUND_SERVICE = 2;
    public static final int NOTIFY_PACKAGE_USE_INSTRUMENTATION = 7;
    public static final int NOTIFY_PACKAGE_USE_REASONS_COUNT = 8;
    public static final int NOTIFY_PACKAGE_USE_SERVICE = 1;
    public static final int NO_NATIVE_LIBRARIES = -114;
    public static final int ONLY_IF_NO_MATCH_FOUND = 4;
    public static final java.lang.String PROPERTY_ALLOW_ADB_BACKUP = "android.backup.ALLOW_ADB_BACKUP";
    public static final java.lang.String PROPERTY_ANDROID_SAFETY_LABEL = "android.content.PROPERTY_ANDROID_SAFETY_LABEL";
    public static final java.lang.String PROPERTY_COMPAT_OVERRIDE_LANDSCAPE_TO_PORTRAIT = "android.camera.PROPERTY_COMPAT_OVERRIDE_LANDSCAPE_TO_PORTRAIT";
    public static final java.lang.String PROPERTY_LEGACY_UPDATE_OWNERSHIP_DENYLIST = "android.app.PROPERTY_LEGACY_UPDATE_OWNERSHIP_DENYLIST";
    public static final java.lang.String PROPERTY_MEDIA_CAPABILITIES = "android.media.PROPERTY_MEDIA_CAPABILITIES";
    public static final java.lang.String PROPERTY_NO_APP_DATA_STORAGE = "android.internal.PROPERTY_NO_APP_DATA_STORAGE";
    public static final java.lang.String PROPERTY_SELF_CERTIFIED_NETWORK_CAPABILITIES = "android.net.PROPERTY_SELF_CERTIFIED_NETWORK_CAPABILITIES";
    public static final java.lang.String PROPERTY_SPECIAL_USE_FGS_SUBTYPE = "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE";
    public static final java.lang.String PROPERTY_USE_RESTRICTED_BACKUP_MODE = "android.app.backup.PROPERTY_USE_RESTRICTED_BACKUP_MODE";
    public static final int RESTRICTION_HIDE_FROM_SUGGESTIONS = 1;
    public static final int RESTRICTION_HIDE_NOTIFICATIONS = 2;
    public static final int RESTRICTION_NONE = 0;
    public static final int ROLLBACK_DATA_POLICY_RESTORE = 0;
    public static final int ROLLBACK_DATA_POLICY_RETAIN = 2;
    public static final int ROLLBACK_DATA_POLICY_WIPE = 1;
    public static final int ROLLBACK_USER_IMPACT_HIGH = 1;
    public static final int ROLLBACK_USER_IMPACT_LOW = 0;
    public static final int ROLLBACK_USER_IMPACT_ONLY_MANUAL = 2;
    public static final int SDK_FEATURE_COUNT = 188;
    public static final int SIGNATURE_FIRST_NOT_SIGNED = -1;
    public static final int SIGNATURE_NEITHER_SIGNED = 1;
    public static final int SIGNATURE_SECOND_NOT_SIGNED = -2;
    public static final int SKIP_CURRENT_PROFILE = 2;
    public static final int SYSTEM_APP_STATE_HIDDEN_UNTIL_INSTALLED_HIDDEN = 0;
    public static final int SYSTEM_APP_STATE_HIDDEN_UNTIL_INSTALLED_VISIBLE = 1;
    public static final int SYSTEM_APP_STATE_INSTALLED = 2;
    public static final int SYSTEM_APP_STATE_UNINSTALLED = 3;
    public static final java.lang.String SYSTEM_SHARED_LIBRARY_SERVICES = "android.ext.services";
    public static final java.lang.String SYSTEM_SHARED_LIBRARY_SHARED = "android.ext.shared";
    public static java.util.List TRUST_ALL;
    public static java.util.List TRUST_NONE;
    public static final int TYPE_ACTIVITY = 1;
    public static final int TYPE_APPLICATION = 5;
    public static final int TYPE_PROVIDER = 4;
    public static final int TYPE_RECEIVER = 2;
    public static final int TYPE_SERVICE = 3;
    public static final int TYPE_UNKNOWN = 0;
    public static final int UNINSTALL_REASON_UNKNOWN = 0;
    public static final int UNINSTALL_REASON_USER_TYPE = 1;
    public static final int USER_MIN_ASPECT_RATIO_16_9 = 4;
    public static final int USER_MIN_ASPECT_RATIO_3_2 = 5;
    public static final int USER_MIN_ASPECT_RATIO_4_3 = 3;
    public static final int USER_MIN_ASPECT_RATIO_APP_DEFAULT = 7;
    public static final int USER_MIN_ASPECT_RATIO_DISPLAY_SIZE = 2;
    public static final int USER_MIN_ASPECT_RATIO_FULLSCREEN = 6;
    public static final int USER_MIN_ASPECT_RATIO_SPLIT_SCREEN = 1;
    public static final int USER_MIN_ASPECT_RATIO_UNSET = 0;
    public static final int VERIFICATION_ALLOW_WITHOUT_SUFFICIENT = 2;
    public static final int VERIFICATION_REJECT = -1;
    public static final int VERSION_CODE_HIGHEST = -1;
    public static void corkPackageInfoCache() {}
    public static int deleteStatusToPublicStatus(int p0) { return 0; }
    public static java.lang.String deleteStatusToString(int p0) { return null; }
    public static java.lang.String deleteStatusToString(int p0, java.lang.String p1) { return null; }
    public static void disableApplicationInfoCache() {}
    public static void disablePackageInfoCache() {}
    public static android.content.pm.ApplicationInfo getApplicationInfoAsUserCached(java.lang.String p0, long p1, int p2) { return null; }
    public static android.content.pm.PackageInfo getPackageInfoAsUserCached(java.lang.String p0, long p1, int p2) { return null; }
    public static android.content.pm.SigningInfo getVerifiedSigningInfo(java.lang.String p0, int p1) { return null; }
    public static int installStatusToPublicStatus(int p0) { return 0; }
    public static java.lang.String installStatusToString(int p0) { return null; }
    public static java.lang.String installStatusToString(int p0, java.lang.String p1) { return null; }
    public static void invalidatePackageInfoCache() {}
    public static boolean isMoveStatusFinished(int p0) { return false; }
    public static int maybeGetSdkFeatureIndex(java.lang.String p0) { return 0; }
    public static java.lang.String permissionFlagToString(int p0) { return null; }
    public static void uncorkPackageInfoCache() {}
    public void addCrossProfileIntentFilter(android.content.IntentFilter p0, int p1, int p2, int p3) {}
    public void addOnPermissionsChangeListener(android.content.pm.PackageManager.OnPermissionsChangedListener p0) {}
    public void addPackageToPreferred(java.lang.String p0) {}
    /* (A package may add permissions below a <permission-tree> of its own, which no app here has; and only the system's launcher may prefer an activity.) */
    public boolean addPermission(android.content.pm.PermissionInfo p) { throw new SecurityException("No permission tree found for " + (p == null ? null : p.name)); }
    public boolean addPermissionAsync(android.content.pm.PermissionInfo p) { return addPermission(p); }
    public void addPreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3) {
        if (megler.Native.platformApp()) return;
        throw new SecurityException("Neither user " + android.os.Process.myUid() + " nor current process has android.permission.SET_PREFERRED_APPLICATIONS.");
    }
    public void addPreferredActivityAsUser(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3, int p4) {}
    public void addUniquePreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3) {}
    public boolean addWhitelistedRestrictedPermission(java.lang.String p0, java.lang.String p1, int p2) { return false; }
    public boolean arePermissionsIndividuallyControlled() { return false; }
    public android.content.Intent buildRequestPermissionsIntent(java.lang.String[] p0) { return null; }
    public boolean canPackageQuery(java.lang.String p0, java.lang.String p1) { return false; }
    public boolean[] canPackageQuery(java.lang.String p0, java.lang.String[] p1) { return null; }
    public boolean canUserUninstall(java.lang.String p0, android.os.UserHandle p1) { return false; }
    public java.lang.String[] canonicalToCurrentPackageNames(java.lang.String[] p0) { return null; }
    public void clearCrossProfileIntentFilters(int p0) {}
    public void clearInstantAppCookie() {}
    public void clearPackagePreferredActivities(java.lang.String p0) {
        // The user's "Always" answers that name the package (megler.Defaults' always.*)
        megler.Resolver.clearAlways(p0);
    }
    public java.lang.String[] currentToCanonicalPackageNames(java.lang.String[] p0) { return null; }
    public void deletePackage(java.lang.String p0, android.content.pm.IPackageDeleteObserver p1, int p2) { megler.Installs.deleteObserved(p0, p1); }
    public void deletePackageAsUser(java.lang.String p0, android.content.pm.IPackageDeleteObserver p1, int p2, int p3) { megler.Installs.deleteObserved(p0, p1); }
    /* Space freed for a download (Google Play asks before each): there is no cache of others' to clear here; the observer
       (the app's own IPackageDataObserver Stub) is told it went well, on the main thread, as Android tells it. */
    /**
     * Android's hidden way to a package's sizes of before Android 8, which later ones have for apps made for earlier ones alone, and to those say nothing (StorageStatsManager has
     * them): one made for Android 8 or later is refused. Wandoujia asked for it by reflection, another app for the observer's class (megler-reports' 360): neither was there.
     */
    public void getPackageSizeInfo(String packageName, android.content.pm.IPackageStatsObserver observer) { getPackageSizeInfoAsUser(packageName, 0, observer); }
    public void getPackageSizeInfoAsUser(String packageName, int userId, android.content.pm.IPackageStatsObserver observer) {
        if (megler.ContextImpl.app().getApplicationInfo().targetSdkVersion >= 26)
            throw new UnsupportedOperationException("Shame on you for calling the hidden API getPackageSizeInfoAsUser(). Shame!");
        if (observer == null) return;
        try { observer.onGetStatsCompleted(null, false); } catch (android.os.RemoteException e) { }
    }
    public void freeStorageAndNotify(long size, android.content.pm.IPackageDataObserver observer) { freeStorageAndNotify(null, size, observer); }
    public void freeStorageAndNotify(java.lang.String volumeUuid, long size, android.content.pm.IPackageDataObserver observer) {
        if (observer == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try { observer.onRemoveCompleted(null, true); } catch (android.os.RemoteException e) {}
        });
    }
    public void extendVerificationTimeout(int p0, int p1, long p2) {}
    public android.content.res.TypedArray extractPackageItemInfoAttributes(android.content.pm.PackageItemInfo p0, java.lang.String p1, java.lang.String p2, int[] p3) { return null; }
    public void flushPackageRestrictionsAsUser(int p0) {}
    public void freeStorage(long p0, android.content.IntentSender p1) {}
    public void freeStorage(java.lang.String p0, long p1, android.content.IntentSender p2) {}
    public android.graphics.drawable.Drawable getActivityBanner(android.content.ComponentName p0) { return null; }
    public android.graphics.drawable.Drawable getActivityBanner(android.content.Intent p0) { return null; }
    public android.graphics.drawable.Drawable getActivityIcon(android.content.Intent p0) { return null; }
    public android.graphics.drawable.Drawable getActivityLogo(android.content.ComponentName p0) { return null; }
    public android.graphics.drawable.Drawable getActivityLogo(android.content.Intent p0) { return null; }
    public java.util.List getAllIntentFilters(java.lang.String p0) {
        // The package's activities' filters, as the shell described them (megler.Resolver.filtersOfPackage)
        java.util.ArrayList<android.content.IntentFilter> l = new java.util.ArrayList<>();
        for (megler.Manifest.Filter f : megler.Resolver.filtersOfPackage(p0)) l.add(intentFilter(f));
        return l;
    }
    public android.os.PersistableBundle getAppMetadata(java.lang.String p0) { return null; }
    public int getAppMetadataSource(java.lang.String p0) { return 0; }
    public java.lang.String getAppPredictionServicePackageName() { return null; }
    public android.graphics.drawable.Drawable getApplicationBanner(android.content.pm.ApplicationInfo p0) { return null; }
    public android.graphics.drawable.Drawable getApplicationBanner(java.lang.String p0) { return null; }
    public boolean getApplicationHiddenSettingAsUser(java.lang.String p0, android.os.UserHandle p1) { return false; }
    public android.content.pm.ApplicationInfo getApplicationInfoAsUser(java.lang.String p0, int p1, int p2) throws NameNotFoundException {
        return getApplicationInfo(p0, p1);
    }
    public android.content.pm.ApplicationInfo getApplicationInfoAsUser(java.lang.String p0, int p1, android.os.UserHandle p2) throws NameNotFoundException {
        return getApplicationInfo(p0, p1);
    }
    public android.content.pm.ApplicationInfo getApplicationInfoAsUser(java.lang.String p0, android.content.pm.PackageManager.ApplicationInfoFlags p1, int p2) throws NameNotFoundException {
        return getApplicationInfo(p0, p1);
    }
    public android.content.pm.ApplicationInfo getApplicationInfoAsUser(java.lang.String p0, android.content.pm.PackageManager.ApplicationInfoFlags p1, android.os.UserHandle p2) throws NameNotFoundException {
        return getApplicationInfo(p0, p1);
    }
    public android.graphics.drawable.Drawable getApplicationLogo(java.lang.String p0) { return null; }
    public android.content.pm.ArchivedPackageInfo getArchivedPackage(java.lang.String p0) { return null; }
    public java.lang.String getAttentionServicePackageName() { return null; }
    public java.lang.CharSequence getBackgroundPermissionOptionLabel() { return megler.Words.of("Allow all the time"); }
    public android.content.Intent getCarLaunchIntentForPackage(java.lang.String p0) { return null; }
    public java.lang.String getContentCaptureServicePackageName() { return null; }
    public java.util.List getDeclaredSharedLibraries(java.lang.String p0, int p1) { return new java.util.ArrayList(); }
    public java.util.List getDeclaredSharedLibraries(java.lang.String p0, android.content.pm.PackageManager.PackageInfoFlags p1) { return new java.util.ArrayList(); }
    public java.lang.String getDefaultBrowserPackageNameAsUser(int p0) {
        return megler.Resolver.defaultBrowserPackage();
    }
    public java.lang.String getDefaultTextClassifierPackageName() { return null; }
    public void getGroupOfPlatformPermission(java.lang.String p0, java.util.concurrent.Executor p1, java.util.function.Consumer p2) {}
    public java.lang.CharSequence getHarmfulAppWarning(java.lang.String p0) { return null; }
    public android.os.IBinder getHoldLockToken() { return null; }
    public android.content.ComponentName getHomeActivities(java.util.List p0) { return null; }
    public java.lang.String getIncidentReportApproverPackageName() { return null; }
    public int getInstallReason(java.lang.String p0, android.os.UserHandle p1) { return 0; }
    public java.util.List getInstalledApplicationsAsUser(int p0, int p1) {
        return getInstalledApplications(p0);
    }
    public java.util.List getInstalledApplicationsAsUser(android.content.pm.PackageManager.ApplicationInfoFlags p0, int p1) {
        return getInstalledApplications(p0);
    }
    public java.util.List getInstalledModules(int p0) { return new java.util.ArrayList(); }
    public java.util.List getInstalledPackagesAsUser(int p0, int p1) {
        return getInstalledPackages(p0);
    }
    public java.util.List getInstalledPackagesAsUser(android.content.pm.PackageManager.PackageInfoFlags p0, int p1) {
        return getInstalledPackages(p0);
    }
    public java.lang.String getInstantAppAndroidId(java.lang.String p0, android.os.UserHandle p1) { return null; }
    public byte[] getInstantAppCookie() { return (byte[]) megler.Fill.get(meglerFill, "InstantAppCookie"); }
    public int getInstantAppCookieMaxBytes() { return 0; }
    public int getInstantAppCookieMaxSize() { return 0; }
    public android.graphics.drawable.Drawable getInstantAppIcon(java.lang.String p0) { return null; }
    public android.content.ComponentName getInstantAppInstallerComponent() { return null; }
    public android.content.ComponentName getInstantAppResolverSettingsComponent() { return null; }
    public java.util.List getInstantApps() { return new java.util.ArrayList(); }
    public android.content.pm.InstrumentationInfo getInstrumentationInfo(android.content.ComponentName p0, int p1) { return null; }
    public java.util.List getIntentFilterVerifications(java.lang.String p0) { return new java.util.ArrayList(); }
    public int getIntentVerificationStatusAsUser(java.lang.String p0, int p1) {
        return megler.Resolver.linksStatus(p0);
    }
    public android.content.Intent getLaunchIntentForPackage(java.lang.String p0, boolean p1) { return null; }
    public android.content.IntentSender getLaunchIntentSenderForPackage(java.lang.String p0) { return null; }
    public java.util.Set getMimeGroup(java.lang.String p0) { return new java.util.HashSet(); }
    public int getMoveStatus(int p0) { return 0; }
    public java.lang.String[] getNamesForUids(int[] p0) { return null; }
    public android.content.pm.PackageInfo getPackageArchiveInfo(java.lang.String path, int flags) { return megler.ArchiveInfo.read(path, flags); }
    public android.content.pm.PackageInfo getPackageArchiveInfo(java.lang.String path, android.content.pm.PackageManager.PackageInfoFlags flags) { return megler.ArchiveInfo.read(path, (int) flags.getValue()); }
    public java.util.List getPackageCandidateVolumes(android.content.pm.ApplicationInfo p0) { return new java.util.ArrayList(); }
    public int[] getPackageGids(java.lang.String p0) { return null; }
    public int[] getPackageGids(java.lang.String p0, int p1) { return null; }
    public int[] getPackageGids(java.lang.String p0, android.content.pm.PackageManager.PackageInfoFlags p1) { return null; }
    public android.content.pm.PackageInfo getPackageInfoAsUser(java.lang.String p0, int p1, int p2) throws NameNotFoundException {
        return getPackageInfo(p0, p1);
    }
    public android.content.pm.PackageInfo getPackageInfoAsUser(java.lang.String p0, android.content.pm.PackageManager.PackageInfoFlags p1, int p2) throws NameNotFoundException {
        return getPackageInfo(p0, p1);
    }
    public int getPackageUidAsUser(java.lang.String p0, int p1) throws NameNotFoundException {
        return getPackageUid(p0, 0);
    }
    public int getPackageUidAsUser(java.lang.String p0, int p1, int p2) throws NameNotFoundException {
        return getPackageUid(p0, p1);
    }
    public int getPackageUidAsUser(java.lang.String p0, android.content.pm.PackageManager.PackageInfoFlags p1, int p2) throws NameNotFoundException {
        return getPackageUid(p0, p1);
    }
    /* Those of the packages installed that hold one of them, by what each asks for and holds (getPackageInfo). */
    public java.util.List<PackageInfo> getPackagesHoldingPermissions(java.lang.String[] names, int flags) {
        final java.util.ArrayList<PackageInfo> l = new java.util.ArrayList<>();
        for (PackageInfo p : getInstalledPackages(flags | GET_PERMISSIONS)) {
            boolean holds = false;
            if (p.requestedPermissions != null) for (int k = 0; k < p.requestedPermissions.length && !holds; k++)
                holds = java.util.Arrays.asList(names).contains(p.requestedPermissions[k]) && (p.requestedPermissionsFlags == null || (p.requestedPermissionsFlags[k] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0);
            if (holds) l.add(p);
        }
        return l;
    }
    public java.util.List<PackageInfo> getPackagesHoldingPermissions(java.lang.String[] p0, android.content.pm.PackageManager.PackageInfoFlags p1) { return getPackagesHoldingPermissions(p0, (int) p1.getValue()); }
    public java.lang.String getPageSizeCompatWarningMessage(java.lang.String p0) { return null; }
    public java.lang.String getPermissionControllerPackageName() { return null; }
    public int getPermissionFlags(java.lang.String p0, java.lang.String p1, android.os.UserHandle p2) { return 0; }
    public void getPlatformPermissionsForGroup(java.lang.String p0, java.util.concurrent.Executor p1, java.util.function.Consumer p2) {}
    public int getPreferredActivities(java.util.List p0, java.util.List p1, java.lang.String p2) {
        java.util.LinkedHashMap<ComponentName, android.content.IntentFilter> m = megler.Resolver.preferredOf(p2);
        if (p1 != null) p1.addAll(m.keySet());
        if (p0 != null) p0.addAll(m.values());
        return m.size();
    }
    public java.util.List getPreferredPackages(int p0) { return new java.util.ArrayList(); }
    public java.util.List getPrimaryStorageCandidateVolumes() { return new java.util.ArrayList(); }
    public android.content.pm.PackageManager.Property getProperty(java.lang.String p0, android.content.ComponentName p1) { return null; }
    public android.content.pm.PackageManager.Property getProperty(java.lang.String p0, java.lang.String p1) { return null; }
    public android.content.pm.PackageManager.Property getPropertyAsUser(java.lang.String p0, java.lang.String p1, java.lang.String p2, int p3) { return null; }
    public android.content.res.Resources getResourcesForApplication(android.content.pm.ApplicationInfo p0, android.content.res.Configuration p1) throws NameNotFoundException {
        return getResourcesForApplication(p0);
    }
    public android.content.res.Resources getResourcesForApplicationAsUser(java.lang.String p0, int p1) throws NameNotFoundException {
        return getResourcesForApplication(p0);
    }
    public java.lang.String getRotationResolverPackageName() { return null; }
    public java.lang.String getSdkSandboxPackageName() { return null; }
    public java.lang.String getServicesSystemSharedLibraryPackageName() { return null; }
    public java.lang.String getSetupWizardPackageName() { return null; }
    public java.util.List getSharedLibraries(android.content.pm.PackageManager.PackageInfoFlags p0) { return new java.util.ArrayList(); }
    public java.util.List getSharedLibrariesAsUser(int p0, int p1) { return new java.util.ArrayList(); }
    public java.util.List getSharedLibrariesAsUser(android.content.pm.PackageManager.PackageInfoFlags p0, int p1) { return new java.util.ArrayList(); }
    public java.lang.String getSharedSystemSharedLibraryPackageName() { return null; }
    public android.os.Bundle getSuspendedPackageAppExtras() { return null; }
    public java.lang.String getSuspendingPackage(java.lang.String p0) { return null; }
    public boolean getSyntheticAppDetailsActivityEnabled(java.lang.String p0) { return false; }
    public java.lang.String getSystemCaptionsServicePackageName() { return null; }
    public java.lang.String getSystemTextClassifierPackageName() { return null; }
    public int getTargetSdkVersion(java.lang.String p0) { return 0; }
    public int getUidForSharedUser(java.lang.String p0) { return 0; }
    public java.lang.String[] getUnsuspendablePackages(java.lang.String[] p0) { return null; }
    public android.graphics.drawable.Drawable getUserBadgeForDensity(android.os.UserHandle p0, int p1) { return null; }
    public android.graphics.drawable.Drawable getUserBadgeForDensityNoBackground(android.os.UserHandle p0, int p1) { return null; }
    public android.graphics.drawable.Drawable getUserBadgedDrawableForDensity(android.graphics.drawable.Drawable p0, android.os.UserHandle p1, android.graphics.Rect p2, int p3) { return null; }
    public int getUserId() { return 0; }
    public java.lang.String getWellbeingPackageName() { return null; }
    public java.util.Set getWhitelistedRestrictedPermissions(java.lang.String p0, int p1) { return new java.util.HashSet(); }
    public void grantRuntimePermission(java.lang.String p0, java.lang.String p1, android.os.UserHandle p2) {}
    public void holdLock(android.os.IBinder p0, int p1) {}
    public int installExistingPackage(java.lang.String p0) { return 0; }
    public int installExistingPackage(java.lang.String p0, int p1) { return 0; }
    public int installExistingPackageAsUser(java.lang.String p0, int p1) { return 0; }
    public boolean isAppArchivable(java.lang.String p0) { return false; }
    public boolean isAutoRevokeWhitelisted() { return (megler.Fill.get(meglerFill, "AutoRevokeWhitelisted") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "AutoRevokeWhitelisted") : false); }
    public boolean isAutoRevokeWhitelisted(java.lang.String p0) { return false; }
    public boolean isDefaultApplicationIcon(android.graphics.drawable.Drawable p0) { return false; }
    public boolean isDeviceUpgrading() { return false; }
    public boolean isPackageAvailable(java.lang.String p0) { return false; }
    public boolean isPackageQuarantined(java.lang.String p0) { return false; }
    public boolean isPackageStateProtected(java.lang.String p0, int p1) { return false; }
    public boolean isPackageStopped(java.lang.String p0) { return false; }
    public boolean isPackageSuspended(java.lang.String p0) { return false; }
    public boolean isPackageSuspendedForUser(java.lang.String p0, int p1) { return false; }
    public boolean isPageSizeCompatEnabled(java.lang.String p0) { return false; }
    public boolean isUpgrade() { return false; }
    public boolean isWirelessConsentModeEnabled() { return false; }
    public void makeProviderVisible(int p0, java.lang.String p1) {}
    public void makeUidVisible(int p0, int p1) {}
    public java.lang.Object parseAndroidManifest(android.os.ParcelFileDescriptor p0, java.util.function.Function p1) { return null; }
    public java.lang.Object parseAndroidManifest(java.io.File p0, java.util.function.Function p1) { return null; }
    public java.util.List queryActivityProperty(java.lang.String p0) { return new java.util.ArrayList(); }
    public java.util.List queryApplicationProperty(java.lang.String p0) { return new java.util.ArrayList(); }
    public java.util.List queryBroadcastReceivers(android.content.Intent p0, int p1, int p2) { return new java.util.ArrayList(); }
    public java.util.List queryBroadcastReceiversAsUser(android.content.Intent p0, int p1, int p2) {
        return queryBroadcastReceivers(p0, p1);
    }
    public java.util.List queryBroadcastReceiversAsUser(android.content.Intent p0, int p1, android.os.UserHandle p2) {
        return queryBroadcastReceivers(p0, p1);
    }
    public java.util.List queryBroadcastReceiversAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, int p2) {
        return queryBroadcastReceivers(p0, p1);
    }
    public java.util.List queryBroadcastReceiversAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, android.os.UserHandle p2) {
        return queryBroadcastReceivers(p0, p1);
    }
    public java.util.List queryContentProviders(java.lang.String p0, int p1, int p2, java.lang.String p3) { return new java.util.ArrayList(); }
    public java.util.List queryContentProviders(java.lang.String p0, int p1, android.content.pm.PackageManager.ComponentInfoFlags p2, java.lang.String p3) { return new java.util.ArrayList(); }
    public java.util.List queryInstrumentation(java.lang.String p0, int p1) { return new java.util.ArrayList(); }
    public java.util.List queryIntentActivitiesAsUser(android.content.Intent p0, int p1, int p2) {
        return queryIntentActivities(p0, p1);
    }
    public java.util.List queryIntentActivitiesAsUser(android.content.Intent p0, int p1, android.os.UserHandle p2) {
        return queryIntentActivities(p0, p1);
    }
    public java.util.List queryIntentActivitiesAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, int p2) {
        return queryIntentActivities(p0, p1);
    }
    public java.util.List queryIntentActivitiesAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, android.os.UserHandle p2) {
        return queryIntentActivities(p0, p1);
    }
    public java.util.List<ResolveInfo> queryIntentActivityOptions(android.content.ComponentName caller, java.util.List<Intent> specifics, Intent intent, ResolveInfoFlags flags) {
        return queryIntentActivityOptions(caller, specifics == null ? null : specifics.toArray(new Intent[0]), intent, (int) flags.getValue());
    }
    /* Whom a menu offers for what is in front of the user (Menu.addIntentOptions), as Android puts the list together: first the ones for the specific intents, in their
       order, then the others that take the intent, each action once and none for the caller itself. */
    public java.util.List<ResolveInfo> queryIntentActivityOptions(android.content.ComponentName caller, Intent[] specifics, Intent intent, int flags) {
        final String wanted = intent.getAction();
        final java.util.ArrayList<ResolveInfo> l = new java.util.ArrayList<>(queryIntentActivities(intent, flags | GET_RESOLVED_FILTER));
        int first = 0;
        for (int i = 0; specifics != null && i < specifics.length; i++) {
            final Intent one = specifics[i];
            if (one == null) continue;
            final String action = wanted != null && wanted.equals(one.getAction()) ? null : one.getAction();
            android.content.ComponentName c = one.getComponent();
            ResolveInfo r = null;
            ActivityInfo a = null;
            if (c == null) {
                r = resolveActivity(one, flags);
                if (r == null) continue;
                a = r.activityInfo;
                c = new android.content.ComponentName(a.packageName, a.name);
            } else {
                try { a = getActivityInfo(c, flags); } catch (NameNotFoundException e) { continue; }
            }
            for (int j = first; j < l.size(); j++) {
                final ResolveInfo x = l.get(j);
                if (!(x.activityInfo.name.equals(c.getClassName()) && x.activityInfo.packageName.equals(c.getPackageName()) || action != null && x.filter != null && x.filter.matchAction(action))) continue;
                l.remove(j--);
                if (r == null) r = x;
            }
            if (r == null) { r = new ResolveInfo(); r.activityInfo = a; }
            r.specificIndex = i;
            l.add(first++, r);
        }
        for (int i = first; i < l.size() - 1; i++) {
            final java.util.Iterator<String> it = l.get(i).filter == null ? null : l.get(i).filter.actionsIterator();
            while (it != null && it.hasNext()) {
                final String action = it.next();
                if (action.equals(wanted)) continue;
                for (int j = i + 1; j < l.size(); j++) if (l.get(j).filter != null && l.get(j).filter.hasAction(action)) l.remove(j--);
            }
        }
        for (int i = 0; caller != null && i < l.size(); i++)
            if (caller.getPackageName().equals(l.get(i).activityInfo.packageName) && caller.getClassName().equals(l.get(i).activityInfo.name)) { l.remove(i); break; }
        if ((flags & GET_RESOLVED_FILTER) == 0) for (ResolveInfo r : l) r.filter = null;
        return l;
    }
    public java.util.List queryIntentContentProvidersAsUser(android.content.Intent p0, int p1, int p2) {
        return queryIntentContentProviders(p0, p1);
    }
    public java.util.List queryIntentContentProvidersAsUser(android.content.Intent p0, int p1, android.os.UserHandle p2) {
        return queryIntentContentProviders(p0, p1);
    }
    protected java.util.List queryIntentContentProvidersAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, int p2) { return new java.util.ArrayList(); }
    public java.util.List queryIntentContentProvidersAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, android.os.UserHandle p2) { return new java.util.ArrayList(); }
    public java.util.List queryIntentServicesAsUser(android.content.Intent p0, int p1, int p2) {
        return queryIntentServices(p0, p1);
    }
    public java.util.List queryIntentServicesAsUser(android.content.Intent p0, int p1, android.os.UserHandle p2) {
        return queryIntentServices(p0, p1);
    }
    public java.util.List queryIntentServicesAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, int p2) {
        return queryIntentServices(p0, p1);
    }
    public java.util.List queryIntentServicesAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, android.os.UserHandle p2) {
        return queryIntentServices(p0, p1);
    }
    public java.util.List queryProviderProperty(java.lang.String p0) { return new java.util.ArrayList(); }
    public java.util.List queryReceiverProperty(java.lang.String p0) { return new java.util.ArrayList(); }
    public java.util.List queryServiceProperty(java.lang.String p0) { return new java.util.ArrayList(); }
    public void registerDexModule(java.lang.String p0, android.content.pm.PackageManager.DexModuleRegisterCallback p1) {}
    public void registerMoveCallback(android.content.pm.PackageManager.MoveCallback p0, android.os.Handler p1) {}
    public void registerPackageMonitorCallback(android.os.IRemoteCallback p0, int p1) {}
    public void relinquishUpdateOwnership(java.lang.String p0) {}
    public boolean removeCrossProfileIntentFilter(android.content.IntentFilter p0, int p1, int p2, int p3) { return false; }
    public void removeOnPermissionsChangeListener(android.content.pm.PackageManager.OnPermissionsChangedListener p0) {}
    public void removePackageFromPreferred(java.lang.String p0) {}
    public void removePermission(java.lang.String p0) {}
    public boolean removeWhitelistedRestrictedPermission(java.lang.String p0, java.lang.String p1, int p2) { return false; }
    public void replacePreferredActivity(android.content.IntentFilter p0, int p1, java.util.List p2, android.content.ComponentName p3) {}
    public void replacePreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3) {}
    public void replacePreferredActivityAsUser(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3, int p4) {}
    public void requestChecksums(java.lang.String p0, boolean p1, int p2, java.util.List p3, android.content.pm.PackageManager.OnChecksumsReadyListener p4) {}
    public android.content.pm.ResolveInfo resolveActivityAsUser(android.content.Intent p0, int p1, int p2) {
        return resolveActivity(p0, p1);
    }
    public android.content.pm.ResolveInfo resolveActivityAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, int p2) {
        return resolveActivity(p0, p1);
    }
    public android.content.pm.ResolveInfo resolveActivityAsUser(android.content.Intent p0, java.lang.String p1, int p2, int p3) { return null; }
    public android.content.pm.ResolveInfo resolveActivityAsUser(android.content.Intent p0, java.lang.String p1, android.content.pm.PackageManager.ResolveInfoFlags p2, int p3) { return null; }
    public android.content.pm.ProviderInfo resolveContentProviderAsUser(java.lang.String p0, int p1, int p2) {
        return resolveContentProvider(p0, p1);
    }
    public android.content.pm.ProviderInfo resolveContentProviderAsUser(java.lang.String p0, android.content.pm.PackageManager.ComponentInfoFlags p1, int p2) { return null; }
    public android.content.pm.ProviderInfo resolveContentProviderForUid(java.lang.String p0, android.content.pm.PackageManager.ComponentInfoFlags p1, int p2) { return null; }
    public android.content.pm.ResolveInfo resolveServiceAsUser(android.content.Intent p0, int p1, int p2) {
        return resolveService(p0, p1);
    }
    public android.content.pm.ResolveInfo resolveServiceAsUser(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1, int p2) { return null; }
    public void revokeRuntimePermission(java.lang.String p0, java.lang.String p1, android.os.UserHandle p2) {}
    public void revokeRuntimePermission(java.lang.String p0, java.lang.String p1, android.os.UserHandle p2, java.lang.String p3) {}
    public void sendDeviceCustomizationReadyBroadcast() {}
    public void setApplicationCategoryHint(java.lang.String p0, int p1) {}
    public boolean setApplicationHiddenSettingAsUser(java.lang.String p0, boolean p1, android.os.UserHandle p2) { return false; }
    public boolean setAutoRevokeWhitelisted(java.lang.String p0, boolean p1) { return false; }
    public boolean setDefaultBrowserPackageNameAsUser(java.lang.String p0, int p1) {
        return megler.Resolver.setDefaultBrowserPackage(p0);
    }
    public java.lang.String[] setDistractingPackageRestrictions(java.lang.String[] p0, int p1) { return null; }
    public void setHarmfulAppWarning(java.lang.String p0, java.lang.CharSequence p1) {}
    public void setInstallerPackageName(java.lang.String p0, java.lang.String p1) {}
    public boolean setInstantAppCookie(byte[] p0) { return false; }
    public void setKeepUninstalledPackages(java.util.List p0) {}
    public void setMimeGroup(java.lang.String p0, java.util.Set p1) {}
    public java.lang.String[] setPackagesSuspended(java.lang.String[] p0, boolean p1, android.os.PersistableBundle p2, android.os.PersistableBundle p3, java.lang.String p4) { return null; }
    public void setPageSizeAppCompatFlagsSettingsOverride(java.lang.String p0, boolean p1) {}
    public void setSyntheticAppDetailsActivityEnabled(java.lang.String p0, boolean p1) {}
    public void setSystemAppState(java.lang.String p0, int p1) {}
    public void setUpdateAvailable(java.lang.String p0, boolean p1) {}
    public boolean shouldShowNewAppInstalledNotification() { return false; }
    public boolean shouldShowRequestPermissionRationale(java.lang.String p0) { return false; }
    public void unregisterMoveCallback(android.content.pm.PackageManager.MoveCallback p0) {}
    public void unregisterPackageMonitorCallback(android.os.IRemoteCallback p0) {}
    public void updateInstantAppCookie(byte[] p0) {}
    public boolean updateIntentVerificationStatusAsUser(java.lang.String p0, int p1, int p2) {
        return megler.Resolver.setLinksStatus(p0, p1);
    }
    public void updatePermissionFlags(java.lang.String p0, java.lang.String p1, int p2, int p3, android.os.UserHandle p4) {}
    public void verifyIntentFilter(int p0, int p1, java.util.List p2) {}
    public void verifyPendingInstall(int p0, int p1) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class ComponentEnabledSetting implements android.os.Parcelable {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.content.pm.PackageManager.ComponentEnabledSetting.class);
        public ComponentEnabledSetting(android.content.ComponentName p0, int p1, int p2) { meglerProps.put("ComponentName", p0); meglerProps.put("EnabledState", p1); meglerProps.put("EnabledFlags", p2); }
        public ComponentEnabledSetting(java.lang.String p0, int p1, int p2) {}
        public int describeContents() { return 0; }
        public java.lang.String getClassName() { return (java.lang.String) meglerProps.get("ClassName"); }
        public android.content.ComponentName getComponentName() { return (android.content.ComponentName) meglerProps.get("ComponentName"); }
        public int getEnabledFlags() { return (meglerProps.get("EnabledFlags") instanceof Integer ? (Integer) meglerProps.get("EnabledFlags") : 0); }
        public int getEnabledState() { return (meglerProps.get("EnabledState") instanceof Integer ? (Integer) meglerProps.get("EnabledState") : 0); }
        public java.lang.String getPackageName() { return (java.lang.String) meglerProps.get("PackageName"); }
        public boolean isComponent() { return (meglerProps.get("Component") instanceof Boolean ? (Boolean) meglerProps.get("Component") : false); }
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        ComponentEnabledSetting() { this((android.content.ComponentName) null, (int) 0, (int) 0); }
    }
    public static abstract class DexModuleRegisterCallback {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public DexModuleRegisterCallback() {}
        public abstract void onDexModuleRegistered(java.lang.String p0, boolean p1, java.lang.String p2);
    }
    public static class Flags {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        protected Flags(long p0) {}
        public long getValue() { return (meglerProps.get("Value") instanceof Long ? (Long) meglerProps.get("Value") : 0L); }
        Flags() { this((long) 0L); }
    }
    public static abstract class LegacyPackageDeleteObserver extends android.app.PackageDeleteObserver {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public LegacyPackageDeleteObserver(android.content.pm.IPackageDeleteObserver p0) { super(); }
        public void onPackageDeleted(java.lang.String p0, int p1, java.lang.String p2) {}
        LegacyPackageDeleteObserver() { this((android.content.pm.IPackageDeleteObserver) null); }
    }
    public static abstract class MoveCallback {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public MoveCallback() {}
        public void onCreated(int p0, android.os.Bundle p1) {}
        public abstract void onStatusChanged(int p0, int p1, long p2);
    }
    public interface OnChecksumsReadyListener {
        void onChecksumsReady(java.util.List p0);
    }
    public interface OnPermissionsChangedListener {
        void onPermissionsChanged(int p0);
        default void onPermissionsChanged(int p0, java.lang.String p1) {}
    }
    public static final class Property implements android.os.Parcelable {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.content.pm.PackageManager.Property.class);
        public Property(java.lang.String p0, float p1, java.lang.String p2, java.lang.String p3) {}
        public Property(java.lang.String p0, int p1, java.lang.String p2, java.lang.String p3) {}
        public Property(java.lang.String p0, int p1, boolean p2, java.lang.String p3, java.lang.String p4) {}
        public Property(java.lang.String p0, java.lang.String p1, java.lang.String p2, java.lang.String p3) {}
        public Property(java.lang.String p0, boolean p1, java.lang.String p2, java.lang.String p3) {}
        public int describeContents() { return 0; }
        public boolean getBoolean() { return (meglerProps.get("Boolean") instanceof Boolean ? (Boolean) meglerProps.get("Boolean") : false); }
        public java.lang.String getClassName() { return (java.lang.String) meglerProps.get("ClassName"); }
        public float getFloat() { return (meglerProps.get("Float") instanceof Float ? (Float) meglerProps.get("Float") : 0f); }
        public int getInteger() { return (meglerProps.get("Integer") instanceof Integer ? (Integer) meglerProps.get("Integer") : 0); }
        public java.lang.String getName() { return (java.lang.String) meglerProps.get("Name"); }
        public java.lang.String getPackageName() { return (java.lang.String) meglerProps.get("PackageName"); }
        public int getResourceId() { return (meglerProps.get("ResourceId") instanceof Integer ? (Integer) meglerProps.get("ResourceId") : 0); }
        public java.lang.String getString() { return (java.lang.String) meglerProps.get("String"); }
        public int getType() { return (meglerProps.get("Type") instanceof Integer ? (Integer) meglerProps.get("Type") : 0); }
        public boolean isBoolean() { return (meglerProps.get("Boolean") instanceof Boolean ? (Boolean) meglerProps.get("Boolean") : false); }
        public boolean isFloat() { return (meglerProps.get("Float") instanceof Boolean ? (Boolean) meglerProps.get("Float") : false); }
        public boolean isInteger() { return (meglerProps.get("Integer") instanceof Boolean ? (Boolean) meglerProps.get("Integer") : false); }
        public boolean isResourceId() { return (meglerProps.get("ResourceId") instanceof Boolean ? (Boolean) meglerProps.get("ResourceId") : false); }
        public boolean isString() { return (meglerProps.get("String") instanceof Boolean ? (Boolean) meglerProps.get("String") : false); }
        public android.os.Bundle toBundle(android.os.Bundle p0) { return null; }
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        Property() { this((java.lang.String) null, (float) 0f, (java.lang.String) null, (java.lang.String) null); }
    }
    public static final class UninstallCompleteCallback implements android.os.Parcelable {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.content.pm.PackageManager.UninstallCompleteCallback.class);
        public UninstallCompleteCallback(android.os.IBinder p0) {}
        public int describeContents() { return 0; }
        public void onUninstallComplete(java.lang.String p0, int p1, java.lang.String p2) {}
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        UninstallCompleteCallback() { this((android.os.IBinder) null); }
    }
    // ---- end of generated nested classes
}

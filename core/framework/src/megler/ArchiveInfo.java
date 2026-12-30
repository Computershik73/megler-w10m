package megler;

import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageItemInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.SigningInfo;
import android.content.res.XmlBlock;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.xmlpull.v1.XmlPullParser;

/** Package metadata of an APK on disk, without changing the running app's manifest. */
public final class ArchiveInfo {
    private static final String NS = "http://schemas.android.com/apk/res/android";
    private ArchiveInfo() {}

    public static PackageInfo read(String path) { return read(path, 0); }

    /**
     * Android's PackageManager.getPackageArchiveInfo, with what `flags` ask for: GET_META_DATA the meta-data of the application
     * (applicationInfo.metaData) and of its components, each value of its type, a resource's as its id (the archive's
     * resources are not loaded; Alibaba's SecurityGuard reads a string of each of its plug-ins' so, and Goofish ended with
     * "BaseBundle.getString on a null object reference"); GET_SIGNATURES and GET_SIGNING_CERTIFICATES whom the archive is
     * signed by; GET_PERMISSIONS what it asks for; GET_ACTIVITIES, GET_RECEIVERS, GET_SERVICES and GET_PROVIDERS its
     * components that are on (all with MATCH_DISABLED_COMPONENTS). What is not asked for is null, as on Android.
     *
     * Until 0.1.0.1014 only its names and versions were told, and the certificates given were the running app's own, whoever had
     * signed the archive: a store or an updater that compares a downloaded APK's with what it expects compared its own.
     */
    public static PackageInfo read(String path, int flags) {
        if (path == null) return null;
        byte[] manifest;
        try (ZipFile zip = new ZipFile(path)) {
            ZipEntry entry = zip.getEntry("AndroidManifest.xml");
            if (entry == null || entry.getSize() > 4 * 1024 * 1024) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = zip.getInputStream(entry)) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    if (bytes.size() + n > 4 * 1024 * 1024) return null;
                    bytes.write(chunk, 0, n);
                }
            }
            manifest = bytes.toByteArray();
        } catch (Exception e) {
            return null;
        }
        try {
            XmlBlock.Parser p = new XmlBlock(manifest, "AndroidManifest.xml").newParser();
            PackageInfo info = new PackageInfo();
            ApplicationInfo app = new ApplicationInfo();
            app.sourceDir = app.publicSourceDir = path;
            info.signatures = null;
            info.signingInfo = null;
            ArrayList<String> asked = new ArrayList<>();
            ArrayList<ActivityInfo> activities = new ArrayList<>(), receivers = new ArrayList<>();
            ArrayList<ServiceInfo> services = new ArrayList<>();
            ArrayList<ProviderInfo> providers = new ArrayList<>();
            boolean inApplication = false, said = false;
            ComponentInfo component = null;                 // the one whose elements are read, at depth 3; said: whether it is exported
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                if (p.getEventType() != XmlPullParser.START_TAG) continue;
                String tag = p.getName();
                int depth = p.getDepth();
                if (depth == 1 && "manifest".equals(tag)) {
                    info.packageName = p.getAttributeValue(null, "package");
                    if (info.packageName == null || info.packageName.isEmpty()) return null;
                    info.versionCode = p.getAttributeIntValue(NS, "versionCode", 0);
                    info.versionCodeMajor = p.getAttributeIntValue(NS, "versionCodeMajor", 0);
                    info.versionName = p.getAttributeValue(NS, "versionName");
                    info.sharedUserId = p.getAttributeValue(NS, "sharedUserId");
                    info.installLocation = p.getAttributeIntValue(NS, "installLocation", PackageInfo.INSTALL_LOCATION_UNSPECIFIED);
                    app.packageName = app.processName = info.packageName;
                } else if (depth == 2) {
                    inApplication = "application".equals(tag);
                    component = null;
                    if (inApplication) {
                        item(p, app);
                        app.className = className(info.packageName, p.getAttributeValue(NS, "name"));
                        app.theme = resource(p, "theme");
                        app.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
                        app.permission = p.getAttributeValue(NS, "permission");
                        app.processName = process(info.packageName, p.getAttributeValue(NS, "process"), info.packageName);
                        if (p.getAttributeBooleanValue(NS, "debuggable", false)) app.flags |= ApplicationInfo.FLAG_DEBUGGABLE;
                        if (p.getAttributeBooleanValue(NS, "hasCode", true)) app.flags |= ApplicationInfo.FLAG_HAS_CODE;
                        if (p.getAttributeBooleanValue(NS, "allowBackup", true)) app.flags |= ApplicationInfo.FLAG_ALLOW_BACKUP;
                        if (p.getAttributeBooleanValue(NS, "largeHeap", false)) app.flags |= ApplicationInfo.FLAG_LARGE_HEAP;
                    } else if ("uses-sdk".equals(tag)) {
                        app.minSdkVersion = p.getAttributeIntValue(NS, "minSdkVersion", app.minSdkVersion);
                        app.targetSdkVersion = p.getAttributeIntValue(NS, "targetSdkVersion", app.minSdkVersion);
                    } else if ("uses-permission".equals(tag) || "uses-permission-sdk-23".equals(tag)) {
                        // (one the app wants no more on this version of Android is not asked for)
                        String name = p.getAttributeValue(NS, "name");
                        if (name != null && p.getAttributeIntValue(NS, "maxSdkVersion", Integer.MAX_VALUE) >= Build.VERSION.SDK_INT && !asked.contains(name)) asked.add(name);
                    }
                } else if (depth == 3 && inApplication) {
                    component = null;
                    if ("activity".equals(tag) || "activity-alias".equals(tag) || "receiver".equals(tag)) {
                        ActivityInfo a = new ActivityInfo();
                        component = a;
                        a.permission = p.getAttributeValue(NS, "permission");
                        a.targetActivity = className(info.packageName, p.getAttributeValue(NS, "targetActivity"));
                        a.theme = resource(p, "theme");
                        ("receiver".equals(tag) ? receivers : activities).add(a);
                    } else if ("service".equals(tag)) {
                        ServiceInfo s = new ServiceInfo();
                        component = s;
                        s.permission = p.getAttributeValue(NS, "permission");
                        services.add(s);
                    } else if ("provider".equals(tag)) {
                        ProviderInfo r = new ProviderInfo();
                        component = r;
                        String both = p.getAttributeValue(NS, "permission");
                        r.authority = authorities(p, path);
                        r.readPermission = p.getAttributeValue(NS, "readPermission");
                        r.writePermission = p.getAttributeValue(NS, "writePermission");
                        if (r.readPermission == null) r.readPermission = both;
                        if (r.writePermission == null) r.writePermission = both;
                        r.grantUriPermissions = p.getAttributeBooleanValue(NS, "grantUriPermissions", false);
                        providers.add(r);
                    } else if ("meta-data".equals(tag) && (flags & PackageManager.GET_META_DATA) != 0) {
                        app.metaData = value(p, app.metaData);
                    }
                    if (component != null) {
                        item(p, component);
                        component.name = className(info.packageName, p.getAttributeValue(NS, "name"));
                        component.packageName = info.packageName;
                        component.applicationInfo = app;
                        component.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
                        component.exported = p.getAttributeBooleanValue(NS, "exported", false);
                        said = p.indexOf(NS, "exported") >= 0;
                        component.processName = process(info.packageName, p.getAttributeValue(NS, "process"), app.processName);
                    }
                } else if (depth == 4 && component != null) {
                    if ("meta-data".equals(tag) && (flags & PackageManager.GET_META_DATA) != 0) component.metaData = value(p, component.metaData);
                    // (One with a filter is exported where it does not say, as every one had to until Android 12.)
                    else if ("intent-filter".equals(tag) && !said) component.exported = true;
                }
            }
            if (info.packageName == null) return null;
            info.applicationInfo = app;
            // (with what comes with them, as an installed app's: megler.Manifest)
            final ArrayList<String> implied = ImpliedPermissions.add(asked, Math.max(app.targetSdkVersion, 1));
            if ((flags & PackageManager.GET_PERMISSIONS) != 0 && !asked.isEmpty()) {
                info.requestedPermissions = asked.toArray(new String[0]);
                info.requestedPermissionsFlags = new int[asked.size()];
                for (int i = 0; i < info.requestedPermissionsFlags.length; i++)
                    info.requestedPermissionsFlags[i] = PackageInfo.REQUESTED_PERMISSION_REQUIRED | (implied.contains(asked.get(i)) ? PackageInfo.REQUESTED_PERMISSION_IMPLICIT : 0);
            }
            if ((flags & PackageManager.GET_ACTIVITIES) != 0) info.activities = on(activities, flags, new ActivityInfo[0]);
            if ((flags & PackageManager.GET_RECEIVERS) != 0) info.receivers = on(receivers, flags, new ActivityInfo[0]);
            if ((flags & PackageManager.GET_SERVICES) != 0) info.services = on(services, flags, new ServiceInfo[0]);
            if ((flags & PackageManager.GET_PROVIDERS) != 0) info.providers = on(providers, flags, new ProviderInfo[0]);
            if ((flags & (PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES)) != 0) {
                ApkSigner.Signers s = ApkSigner.of(path);
                if (s != null && (flags & PackageManager.GET_SIGNATURES) != 0) info.signatures = s.signatures();
                if (s != null && (flags & PackageManager.GET_SIGNING_CERTIFICATES) != 0) info.signingInfo = new SigningInfo(s);
            }
            return info;
        } catch (Exception e) {
            android.util.Log.w("Megler", "the manifest of " + path + ": " + e);
            return null;
        }
    }

    /* What the application and its components have alike: the label (a text, or a resource's number), the icon, the logo and the banner. */
    private static void item(XmlBlock.Parser p, PackageItemInfo i) {
        int label = p.indexOf(NS, "label");
        if (label >= 0 && (i.labelRes = p.getAttributeResourceValue(label, 0)) == 0) i.nonLocalizedLabel = p.getAttributeValue(label);
        i.icon = resource(p, "icon");
        i.logo = resource(p, "logo");
        i.banner = resource(p, "banner");
    }

    /** A provider's authorities, of the APK at `path`: a string of its resources is read there, as Android reads it with the manifest. */
    public static String authorities(XmlBlock.Parser p, String path) {
        final int named = resource(p, "authorities");
        final String text = named == 0 ? null : Native.apkText(path, named);
        return text != null ? text : p.getAttributeValue(NS, "authorities");
    }

    private static int resource(XmlBlock.Parser p, String name) {
        int i = p.indexOf(NS, name);
        return i < 0 ? 0 : p.getAttributeResourceValue(i, 0);
    }

    /* A class as the manifest names it, in full. */
    private static String className(String pkg, String name) {
        if (name == null || name.isEmpty()) return null;
        return name.charAt(0) == '.' ? pkg + name : name.indexOf('.') < 0 ? pkg + "." + name : name;
    }

    private static String process(String pkg, String name, String otherwise) {
        return name == null || name.isEmpty() ? otherwise : name.charAt(0) == ':' ? pkg + name : name;
    }

    /* A meta-data element's value put into `to` (made for the first). */
    private static Bundle value(XmlBlock.Parser p, Bundle to) {
        String name = p.getAttributeValue(NS, "name");
        int value = p.indexOf(NS, "value"), resource = p.indexOf(NS, "resource");
        if (name == null) return to;
        if (to == null) to = new Bundle();
        if (resource >= 0) {
            to.putInt(name, p.getAttributeResourceValue(resource, 0));
        } else if (value >= 0) {
            TypedValue v = new TypedValue();
            p.getAttributeTypedValue(value, v);
            if (v.type == TypedValue.TYPE_STRING) to.putString(name, String.valueOf(v.string));
            else if (v.type == TypedValue.TYPE_INT_BOOLEAN) to.putBoolean(name, v.data != 0);
            else if (v.type == TypedValue.TYPE_FLOAT) to.putFloat(name, v.getFloat());
            else to.putInt(name, v.data);
        }
        return to;
    }

    /* The components that are on, or all where those that are off are asked for too; null for none, as on Android. */
    private static <T extends ComponentInfo> T[] on(ArrayList<T> all, int flags, T[] none) {
        ArrayList<T> l = new ArrayList<>();
        for (T c : all) if ((c.enabled && c.applicationInfo.enabled) || (flags & PackageManager.MATCH_DISABLED_COMPONENTS) != 0) l.add(c);
        return l.isEmpty() ? null : l.toArray(none);
    }
}

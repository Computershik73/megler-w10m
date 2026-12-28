// Megler: the permissions there are and what each is, as PackageManager tells of them (getPermissionInfo, getPermissionGroupInfo,
// queryPermissionsByGroup, getAllPermissionGroups): the platform's as its own manifest defines them (framework-res.apk's, Android 9's, with their
// names and words in the phone's language), the dangerous ones Android has had since (megler.Permissions), and the app's own (megler.Manifest).
//
// An app store or an installer shows what an app may do before it is put in, by these (Aurora Store, F-Droid): every permission was one without a
// name, a word of what it is for or a level, and any name that began with "android.permission." was one.
package megler;

import android.content.pm.PackageItemInfo;
import android.content.pm.PermissionGroupInfo;
import android.content.pm.PermissionInfo;
import android.content.res.XmlResourceParser;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.xmlpull.v1.XmlPullParser;

public final class PermissionList {
    private PermissionList() {}
    private static final String NS = "http://schemas.android.com/apk/res/android", GROUP = "android.permission-group.";

    /* Read once, as an app first asks for one. */
    private static LinkedHashMap<String, PermissionInfo> sAll;
    private static LinkedHashMap<String, PermissionGroupInfo> sGroups;

    private static synchronized void read() {
        if (sAll != null) return;
        final LinkedHashMap<String, PermissionInfo> all = new LinkedHashMap<>();
        final LinkedHashMap<String, PermissionGroupInfo> groups = new LinkedHashMap<>();
        try (XmlResourceParser p = android.content.res.Resources.getSystem().getAssets().openXmlResourceParser(1, "AndroidManifest.xml")) {
            for (int e = p.next(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (e != XmlPullParser.START_TAG || p.getDepth() != 2) continue;
                if ("permission".equals(p.getName())) {
                    final PermissionInfo x = permission(p, "android");
                    if (x.name != null) all.put(x.name, x);
                } else if ("permission-group".equals(p.getName())) {
                    final PermissionGroupInfo g = new PermissionGroupInfo();
                    item(p, g, "android");
                    g.descriptionRes = p.getAttributeResourceValue(NS, "description", 0);
                    g.requestRes = p.getAttributeResourceValue(NS, "request", 0);
                    g.flags = p.getAttributeIntValue(NS, "permissionGroupFlags", 0);
                    g.priority = p.getAttributeIntValue(NS, "priority", 0);
                    if (g.name != null) groups.put(g.name, g);
                }
            }
        } catch (Exception e) {
            Log.w("Megler", "the platform's permissions could not be read", e);
        }
        /* (The dangerous ones and their groups as Android 14 has them: some are new since that manifest, and some are in another group.) */
        for (String name : Permissions.dangerous()) {
            PermissionInfo x = all.get(name);
            if (x == null) {
                x = new PermissionInfo();
                x.name = name;
                x.packageName = "android";
                x.flags = PermissionInfo.FLAG_INSTALLED;
                all.put(name, x);
            }
            x.protectionLevel = x.protectionLevel & ~PermissionInfo.PROTECTION_MASK_BASE | PermissionInfo.PROTECTION_DANGEROUS;
            x.group = GROUP + Permissions.groupOf(name).toUpperCase(Locale.ROOT);
            if (groups.containsKey(x.group)) continue;
            final PermissionGroupInfo g = new PermissionGroupInfo();
            g.name = x.group;
            g.packageName = "android";
            final String word = x.group.substring(GROUP.length()).replace('_', ' ').toLowerCase(Locale.ROOT);
            g.nonLocalizedLabel = Character.toUpperCase(word.charAt(0)) + word.substring(1);
            groups.put(g.name, g);
        }
        sGroups = groups;
        sAll = all;
    }

    private static void item(XmlResourceParser p, PackageItemInfo x, String pkg) {
        x.packageName = pkg;
        x.name = p.getAttributeValue(NS, "name");
        x.icon = p.getAttributeResourceValue(NS, "icon", 0);
        x.labelRes = p.getAttributeResourceValue(NS, "label", 0);
        if (x.labelRes == 0) x.nonLocalizedLabel = p.getAttributeValue(NS, "label");
    }
    /** A <permission> of a manifest, at its element. */
    static PermissionInfo permission(XmlResourceParser p, String pkg) {
        final PermissionInfo x = new PermissionInfo();
        item(p, x, pkg);
        x.group = p.getAttributeValue(NS, "permissionGroup");
        x.descriptionRes = p.getAttributeResourceValue(NS, "description", 0);
        if (x.descriptionRes == 0) x.nonLocalizedDescription = p.getAttributeValue(NS, "description");
        x.protectionLevel = PermissionInfo.fixProtectionLevel(p.getAttributeIntValue(NS, "protectionLevel", PermissionInfo.PROTECTION_NORMAL));
        x.flags = p.getAttributeIntValue(NS, "permissionFlags", 0) | PermissionInfo.FLAG_INSTALLED;
        return x;
    }

    /** The platform's or the app's own permission of that name, a copy; null for one that neither defines. */
    public static PermissionInfo of(String name) {
        if (name == null) return null;
        Manifest.read();
        for (PermissionInfo x : Manifest.defined) if (name.equals(x.name)) return new PermissionInfo(x);
        read();
        final PermissionInfo x = sAll.get(name);
        return x == null ? null : new PermissionInfo(x);
    }
    /** The group of that name; null for none. */
    public static PermissionGroupInfo group(String name) {
        if (name == null) return null;
        read();
        final PermissionGroupInfo g = sGroups.get(name);
        return g == null ? null : new PermissionGroupInfo(g);
    }
    /** Those in the group (null: those in none), as queryPermissionsByGroup lists them. */
    public static List<PermissionInfo> inGroup(String group) {
        final ArrayList<PermissionInfo> l = new ArrayList<>();
        read();
        for (PermissionInfo x : sAll.values()) if (group == null ? x.group == null : group.equals(x.group)) l.add(new PermissionInfo(x));
        for (PermissionInfo x : Manifest.defined) if (group == null ? x.group == null : group.equals(x.group)) l.add(new PermissionInfo(x));
        return l;
    }
    public static List<PermissionGroupInfo> groups() {
        final ArrayList<PermissionGroupInfo> l = new ArrayList<>();
        read();
        for (PermissionGroupInfo g : sGroups.values()) l.add(new PermissionGroupInfo(g));
        return l;
    }
}

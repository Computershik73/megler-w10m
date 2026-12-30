// Megler: new in the overlay. The permissions that come with others, which Android's package parser adds to what an app's
// manifest asks for (ParsingPackageUtils.convertCompatPermissions and convertSplitPermissions). The lists are Android 14's own,
// the version apps are told of: CompatibilityPermissionInfo.COMPAT_PERMS and the split permissions of data/etc/platform.xml.
//
// Why. An app that asks to write the storage reads it too on every phone, and its manifest need not say so. My Boy! asks for
// WRITE_EXTERNAL_STORAGE alone and requests both as it runs: here it was told granted and denied, and said "Error or no
// permission listing files in this folder" (a BlackBerry Q10's owner, 2026-12-29). And an app for Android 12 and older that asks
// for the storage has the photos, the videos and the music of Android 13's own permissions, one for Android 11 and older that
// asks for Bluetooth has Android 12's: a library that goes by Build.VERSION.SDK_INT, as many do, asks for those.
package megler;

import java.util.ArrayList;
import java.util.List;

final class ImpliedPermissions {
    private ImpliedPermissions() {}

    private static final int ALWAYS = Integer.MAX_VALUE;
    /* Asked for by every app whose target is below the number, in the order of the numbers, the largest first. */
    private static final Object[][] COMPAT = { { "POST_NOTIFICATIONS", 33 }, { "WRITE_EXTERNAL_STORAGE", 4 }, { "READ_PHONE_STATE", 4 } };
    /* A permission, and what comes with it for an app whose target is below the number: in Android's order, for one may bring the next. */
    private static final Object[][] SPLIT = {
        { "ACCESS_FINE_LOCATION", ALWAYS, "ACCESS_COARSE_LOCATION" },
        { "WRITE_EXTERNAL_STORAGE", ALWAYS, "READ_EXTERNAL_STORAGE" },
        { "READ_CONTACTS", 16, "READ_CALL_LOG" },
        { "WRITE_CONTACTS", 16, "WRITE_CALL_LOG" },
        { "ACCESS_FINE_LOCATION", 29, "ACCESS_BACKGROUND_LOCATION" },
        { "ACCESS_COARSE_LOCATION", 29, "ACCESS_BACKGROUND_LOCATION" },
        { "READ_EXTERNAL_STORAGE", 29, "ACCESS_MEDIA_LOCATION" },
        { "WRITE_EXTERNAL_STORAGE", 29, "ACCESS_MEDIA_LOCATION" },
        { "BLUETOOTH", 31, "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE" },
        { "BLUETOOTH_ADMIN", 31, "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE" },
        { "BODY_SENSORS", 33, "BODY_SENSORS_BACKGROUND" },
        { "READ_EXTERNAL_STORAGE", 33, "READ_MEDIA_AUDIO", "READ_MEDIA_VIDEO", "READ_MEDIA_IMAGES" },
        { "WRITE_EXTERNAL_STORAGE", 33, "READ_MEDIA_AUDIO", "READ_MEDIA_VIDEO", "READ_MEDIA_IMAGES" },
        { "READ_MEDIA_IMAGES", ALWAYS, "READ_MEDIA_VISUAL_USER_SELECTED" },
        { "READ_MEDIA_VIDEO", ALWAYS, "READ_MEDIA_VISUAL_USER_SELECTED" },
        { "ACCESS_MEDIA_LOCATION", ALWAYS, "READ_MEDIA_VISUAL_USER_SELECTED" },
    };

    /** What comes with the permissions `asked` for, of an app of that target, is added to them; and is the answer. */
    static ArrayList<String> add(List<String> asked, int target) {
        final ArrayList<String> added = new ArrayList<>();
        for (Object[] c : COMPAT) {
            if (target >= (Integer) c[1]) break;
            one(asked, added, (String) c[0]);
        }
        for (Object[] s : SPLIT) {
            if (target >= (Integer) s[1] || !asked.contains("android.permission." + s[0])) continue;
            for (int i = 2; i < s.length; i++) one(asked, added, (String) s[i]);
        }
        return added;
    }
    private static void one(List<String> asked, List<String> added, String name) {
        final String p = "android.permission." + name;
        if (asked.contains(p)) return;
        asked.add(p);
        added.add(p);
    }
}

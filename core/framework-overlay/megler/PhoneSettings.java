// Megler: new in the overlay. What acts in this process on the phone's own settings, which android.provider.Settings keeps
// for every app (its "the phone's own settings": the shared store) -- as Android's system services act on them for every
// process:
//   accelerometer_rotation  auto-rotate: off, an activity that leaves its orientation to the user (unspecified, user,
//                           full user) is held in the phone's natural one (Android's user_rotation 0); one that asks for
//                           the sensor still turns, as on Android (orientationFor, AppRunner.updateOrientation).
//   time_12_24              the 24-hour format: DateFormat.is24HourFormat reads it from the store.
// A change made in another process comes here through the store's watcher (Settings.meglerObserving) and as the app comes
// to the front (check).
package megler;

public final class PhoneSettings {
    private PhoneSettings() {}

    /**
     * A setting of the store this process wrote (android.provider.Settings' putString and the rest, by an app of the
     * platform's own): what acts on it here, and what Android's services do once as a setting is written, not in every
     * process that sees it.
     */
    public static void written(String name) {
        changed(name);
    }

    /** A setting of the store changed (in this process, or another's as the watcher saw it): what acts on it here. */
    public static void changed(String name) {
        if ("accelerometer_rotation".equals(name)) post(AppRunner::reorient);
        // (the look and the brightness another app set: met at once, as Android tells every process of its configuration)
        else if ("night".equals(name) || "font_scale".equals(name) || "locales".equals(name) || name.endsWith("_scale")) post(Look::check);
        else if (name.startsWith("brightness")) post(() -> { Brightness.reload(); ViewRoot.scheduleFrame(); });
    }

    /** As the app comes to the front: what another process changed meanwhile and no watcher told. */
    public static void check() {
        AppRunner.updateOrientation();
    }

    // ---- the store, and auto-rotate
    private static void post(Runnable r) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    private static String setting(String name) {
        return android.provider.Settings.System.getString(null, name);
    }

    /** Auto-rotate (Settings.System.ACCELEROMETER_ROTATION): on unless Android's Settings turned it off. */
    public static boolean autoRotate() {
        return !"0".equals(setting("accelerometer_rotation"));
    }

    /**
     * The orientation the shell is to hold for an activity that asks for `requested` (ActivityInfo.SCREEN_ORIENTATION_*), as
     * Android's window manager holds it: with auto-rotate off, unspecified (-1), user (2) and full user (13) the natural
     * one (nosensor, 5), user landscape (11) and user portrait (12) landscape (0) and portrait (1); the rest as asked.
     */
    public static int orientationFor(int requested) {
        if (autoRotate()) return requested;
        switch (requested) {
            case -1: case 2: case 13: return 5;
            case 11: return 0;
            case 12: return 1;
            default: return requested;
        }
    }
}

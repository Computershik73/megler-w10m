/*
 * Megler: what Android calls special app access, as far as its user must give it to an app on a page of Android's Settings and the app is told no until then:
 *  - "Display over other apps" (SYSTEM_ALERT_WINDOW): windows of its own over everything -- a floating button, a chat's bubble, a small player, a menu over a game. Asked with Settings.canDrawOverlays, given on the page of
 *    Settings.ACTION_MANAGE_OVERLAY_PERMISSION. Such a window lies over every page and dialog of the app's own, whenever each came (megler.ViewRoot's layers), and is seen while the app is: Windows lets no app draw over another.
 *  - "Modify system settings" (WRITE_SETTINGS): Settings.System's values. Asked with Settings.System.canWrite, given on the page of ACTION_MANAGE_WRITE_SETTINGS. What the apps of Megler share of those is changed for all of them
 *    then -- the brightness, the rotation, the screen's timeout (android.provider.Settings) --, and nothing of Windows' own.
 *
 * An app for Android 5.1 and older has both with its install. Of any other, canDrawOverlays and canWrite said no whatever the user wanted, and there were no such pages: an app that insists could not be used. A changed Subway
 * Surfers, whose menu asks to display over other apps, ends the game five seconds after it is told no (report #413). The other special accesses are never refused, so that nobody asks for them.
 *
 * The pages are megler.SystemScreens' AppAccess; the answer is the user's for that app, kept in megler.Defaults (<key><package>: yes or no), where Megler's own App Permissions read and change it. AppOpsManager says how each
 * stands too, by its operation, and tells who listens of a change.
 */
package megler;

import android.app.AppOpsManager;
import android.content.Context;
import java.util.ArrayList;

public final class SpecialAccess {
    /** The permission's name after "android.permission.", which its operation has too; that operation by its string and number; where the answers are kept. */
    public final String name, op;
    public final int code;
    private final String key;
    private SpecialAccess(String name, String op, int code, String key) {
        this.name = name;
        this.op = op;
        this.code = code;
        this.key = key;
    }
    public static final SpecialAccess OVERLAYS = new SpecialAccess("SYSTEM_ALERT_WINDOW", AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, AppOpsManager.OP_SYSTEM_ALERT_WINDOW, "overlays."),
        SETTINGS = new SpecialAccess("WRITE_SETTINGS", AppOpsManager.OPSTR_WRITE_SETTINGS, AppOpsManager.OP_WRITE_SETTINGS, "write_settings.");

    /** The one of an operation, by its string or its number, or of a permission by its whole name: null for any other. */
    public static SpecialAccess ofOp(String op) { return OVERLAYS.op.equals(op) ? OVERLAYS : SETTINGS.op.equals(op) ? SETTINGS : null; }
    public static SpecialAccess ofOp(int code) { return code == OVERLAYS.code ? OVERLAYS : code == SETTINGS.code ? SETTINGS : null; }
    public static SpecialAccess ofPermission(String permission) { return OVERLAYS.permission().equals(permission) ? OVERLAYS : SETTINGS.permission().equals(permission) ? SETTINGS : null; }
    public String permission() { return "android.permission." + name; }

    /** Whether the app's manifest asks for it: one that does not has it neither from its user nor with its install. */
    boolean asked() { return Permissions.asks(permission()); }

    /** How it stands for the app, in AppOpsManager's words: MODE_ALLOWED, the user's yes; MODE_ERRORED, their no; MODE_DEFAULT, nothing said: the permission decides, which comes with the install up to Android 5.1. */
    public int mode() {
        final String said = asked() ? Defaults.get(key + Native.packageName()) : null;
        return "yes".equals(said) ? AppOpsManager.MODE_ALLOWED : "no".equals(said) ? AppOpsManager.MODE_ERRORED : AppOpsManager.MODE_DEFAULT;
    }

    /** Whether the app has it: the user's yes, or an install that brings it. */
    public boolean allowed() {
        final int mode = mode();
        return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT && asked() && Manifest.targetSdk < 23;
    }
    /** The same asked with a context: another package's, Google Play services' in the app's process, has it not. */
    public boolean allowed(Context c) { return Native.packageName().equals(c.getPackageName()) && allowed(); }
    /** The same for a caller named by its package, as Settings asks it for a provider: false, or the exception. */
    public boolean allowed(String pkg, boolean orThrow) {
        if (Native.packageName().equals(pkg) && allowed()) return true;
        if (orThrow) throw new SecurityException(pkg + " was not granted  this permission: " + permission() + ".");
        return false;
    }

    /** The user's answer, on the page. */
    void allow(boolean yes) {
        if (Defaults.set(key + Native.packageName(), yes ? "yes" : "no"))
            android.util.Log.i("Megler", "special app access: " + name + " is " + (yes ? "" : "not ") + "allowed, as the user has it on the page the app asked for");
        else
            android.util.Log.w("Megler", "special app access: the user's answer for " + name + " could not be kept");
        final ArrayList<AppOpsManager.OnOpChangedListener> all;
        synchronized (mWatching) { all = new ArrayList<>(mWatching); }
        if (all.isEmpty()) return;
        // (On a thread that is not the app's main one, as from Android's service.)
        new Thread(() -> { for (AppOpsManager.OnOpChangedListener l : all) l.onOpChanged(op, Native.packageName()); }, "megler-op-changed").start();
    }

    private final ArrayList<AppOpsManager.OnOpChangedListener> mWatching = new ArrayList<>();
    /** AppOpsManager.startWatchingMode of its operation, for the app itself or for any (null). */
    public void watch(String pkg, AppOpsManager.OnOpChangedListener l) {
        if (l == null || pkg != null && !pkg.equals(Native.packageName())) return;
        synchronized (mWatching) { if (!mWatching.contains(l)) mWatching.add(l); }
    }
    public static void unwatch(AppOpsManager.OnOpChangedListener l) {
        for (SpecialAccess a : new SpecialAccess[] { OVERLAYS, SETTINGS }) synchronized (a.mWatching) { a.mWatching.remove(l); }
    }
}

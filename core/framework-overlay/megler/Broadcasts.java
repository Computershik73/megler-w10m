// Overlay of core/framework/src/megler/Broadcasts.java (tools/build-framework.sh).
// It differs in the battery's broadcasts: what the sticky one says, that a receiver registered for it receives it, and that
// a change of the battery is broadcast at all.
//
// Why. Android keeps the last ACTION_BATTERY_CHANGED and gives it to whoever registers for it, in two ways at once: as the
// value of registerReceiver, and -- when a receiver was passed -- by a call of that receiver's onReceive soon after. The
// original did the first only, and an app that shows the battery from its receiver, which is the usual way, never heard and
// showed its zeros: Device Info's card read "Battery 0%  Voltage: 0 mV, Temperature: 0C". And the intent said four things
// (level, scale, status, plugged) with nothing for the voltage, the temperature, the health or the technology. Now the intent
// is made of what the core says the battery is (megler.Native.battery, which is mg_battery_read in the core: one place, which
// the shell can fill from the phone), with the extras Android's has, and is delivered. And registerReceiver(null, filter),
// which only asks for a sticky intent, no longer puts its null into the list of receivers. And when the battery becomes
// another -- the shell says so to the core (megler_set_battery), and the Java driver, from the main loop, calls batteryChanged
// here -- registered receivers hear ACTION_BATTERY_CHANGED again, and ACTION_POWER_CONNECTED or ACTION_POWER_DISCONNECTED
// is sent when the phone went on or off a charger: the original had a battery that never changed and sent neither.
//
// And it keeps the network's sticky broadcast as it keeps the battery's: CONNECTIVITY_ACTION, which Android keeps for the
// network it has and gives to whoever registers for it, the same two ways. The original kept none, and a receiver registered
// for it heard nothing until the network changed, which under Megler is never. Asphalt 9 registers one in its activity's
// onResume and tells its native code the connection's type from that receiver's onReceive and from nowhere else: its native
// code, never told, took the phone to have no network, never opened a socket, and said "no network" over a loading screen that
// stood still (package 275), while the game's Java side, which asks ConnectivityManager, reached its server. The intent says
// what ConnectivityManager says, with the extras Android's has: the network there is, or with none the one that went and no
// connectivity (megler.Connectivity, which also sends it when the network changes: to the receivers registered while the app
// runs, and to the manifest's only for an app that targets Android 6 or older, as Android 7 sends it -- sendSystem). And the
// Wi-Fi's state likewise:
// WIFI_STATE_CHANGED_ACTION, sticky on Android, as WifiManager says it is. Android's own Settings (AOSP 9) learns whether the
// Wi-Fi is on from it alone (settingslib's WifiStatusTracker), and said "Off" under Wi-Fi beside a switch that was on. And
// the Wi-Fi network's, NETWORK_STATE_CHANGED_ACTION, which Android 9's Wi-Fi service sends sticky with the network's
// NetworkInfo alone (WifiStateMachine.sendNetworkStateChangeBroadcast): Settings learns from it whether the Wi-Fi is
// connected, and so whether to show the network's name, and said "Not connected" under Wi-Fi. And the jack's,
// ACTION_HEADSET_PLUG, which Android's audio service keeps sticky with whether headphones are in it (megler.AudioOutput, which
// sends it again when they come or go): an app that registers for it hears at once what is plugged in.
//
// And it differs in who receives a broadcast (send). An intent that names a component goes to that component alone, as on
// Android: not to the receivers registered at run time, not to the manifest's receivers whose filters list its action.
// The original gave it to all of them. Spotify's WidgetUpdateCoordinator is a manifest receiver for its own ACTION_USER_LOGIN,
// ACTION_USER_LOGOUT and ACTION_END_SESSION, and passes each to its widget providers by an intent with the same action that names
// the provider: that intent came back to the coordinator, which passed it on again, without end, and the main thread spent
// its time on the deliveries and on the lock of its queue (one window of 63 s drew one frame). An implicit intent goes to
// the manifest's receivers whose filters take it as Android matches a filter (Manifest.match). And a receiver the manifest
// disables, or the app disabled with setComponentEnabledSetting, receives nothing, as on Android; Spotify has two.
// And a broadcast that names microG's package or one of its receivers goes to microG (megler.MicroG.send), which an app
// hosts: microG's settings send one to its check-in trigger.
// And a receiver of the manifest is made by the app's component factory (AppRunner.componentFactory), as on Android 9.
// A receiver registered at run time gets the Context that registered it, including one of microG's own. Giving all such
// receivers the client's Application made microG look up com.android.vending.microg.settings inside Play Store.
// And a receiver registered with a Handler hears on that Handler's thread, as on Android; the others on the main thread.
// GmsCore registers some of its own with a Handler of a thread of its own and makes blocking calls in onReceive, which it
// refuses to make on the main thread: run there, one ended Play Store.
// And a broadcast can be sent to the receivers that hold a permission, as Android's sendBroadcast(intent, receiverPermission)
// sends it: megler.Phone's SMS_RECEIVED to those that hold RECEIVE_SMS, PHONE_STATE with the caller's number to those that hold
// READ_CALL_LOG as well and without it to the others (a receiver's permissions are its package's, megler.Phone.holds).
// And a receiver registered for the Bluetooth radio's broadcasts (android.bluetooth.*) starts the framework's thread that
// hears the radio (megler.Bluetooth), as the adapter's first use does: an app that only listens hears the radio turn.
// And each receiver hears a broadcast with a PendingResult of its own, which says who sent it (Android 14's getSentFromUid
// and getSentFromPackage) where the sender's options share its identity (BroadcastOptions.setShareIdentityEnabled):
// Messenger's own receivers refuse a broadcast of its own that comes from no one (sharedSender).
// And a receiver an isolated split declares is made by the split's class loader and given the split's context (megler.Splits).
// And a broadcast that names a package goes to the receivers registered for that package alone, as Android's does: Google Play
// services' code hosted in the app registers receivers of its own here, for their package (packageOf). What they send their own
// package reached their manifest's receivers and never one they had registered -- an alarm of theirs, a screen's word to
// another --, and what the app sends its own reached theirs. And where they run in a process of their own, what that process
// broadcasts to all, or to its own package, reaches the receivers of it here (heardThere; megler.Ipc.toListeners).
//
// Everything else is the original's, unchanged.
package megler;

import android.content.*;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;

/** Broadcasts within the app: to receivers registered at run time and those in the manifest; the system's own few (battery, network) answered. */
public final class Broadcasts {
    private static final ArrayList<Object[]> sReceivers = new ArrayList<>();
    /** The sticky broadcasts Megler keeps, as Android keeps them: one intent for each, the last that was sent. */
    private static final String[] STICKY = { Intent.ACTION_BATTERY_CHANGED, ConnectivityManager.CONNECTIVITY_ACTION, android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION,
                                             android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION, android.media.AudioManager.ACTION_HEADSET_PLUG };
    private Broadcasts() {}
    private static final ArrayList<Intent> sKept = new ArrayList<>();
    private static ArrayList<Intent> kept() { synchronized (sKept) { return new ArrayList<>(sKept); } }
    /** A sticky broadcast of the app's, the last of each (Intent.filterEquals), for who registers for it later. */
    public static void keep(Intent i) {
        final Intent own = new Intent(i);
        synchronized (sKept) { forget(i); sKept.add(own); }
    }
    public static void forget(Intent i) {
        synchronized (sKept) { for (int k = sKept.size() - 1; k >= 0; k--) if (sKept.get(k).filterEquals(i)) sKept.remove(k); }
    }
    public static Intent register(Context context, BroadcastReceiver r, IntentFilter f) { return register(context, r, f, null, null, 0); }
    public static Intent register(Context context, BroadcastReceiver r, IntentFilter f, Handler handler) { return register(context, r, f, null, handler, 0); }
    public static Intent register(Context context, BroadcastReceiver r, IntentFilter f, String permission, Handler handler, int flags) {
        final Handler on = handler != null ? handler : new Handler(Looper.getMainLooper());
        /* With no receiver there is nothing to keep: the call only asks for the sticky intent. (A null in the list was a NullPointerException waiting for the first broadcast its filter matched.) */
        if (r != null) synchronized (sReceivers) { sReceivers.add(new Object[] { r, f, context, on, permission, flags }); }
        if (r != null && f != null) Ipc.listens(f);
        /* A receiver of the Bluetooth radio's broadcasts: the framework's thread that hears the radio runs from now on (megler.Bluetooth). */
        for (int k = 0; f != null && k < f.countActions(); k++) if (f.getAction(k) != null && f.getAction(k).startsWith("android.bluetooth.")) { Bluetooth.ensure(); break; }
        Intent first = null;
        if (f != null) for (String action : STICKY) {
            if (!f.hasAction(action)) continue;
            final Intent b = action.equals(Intent.ACTION_BATTERY_CHANGED) ? battery() : action.equals(ConnectivityManager.CONNECTIVITY_ACTION) ? connectivity()
                           : action.equals(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION) ? wifiState(context)
                           : action.equals(android.media.AudioManager.ACTION_HEADSET_PLUG) ? AudioOutput.headsetPlug() : wifiNetwork();
            if (!matches(f, b, null)) continue;
            /* A sticky broadcast reaches the receiver it was registered with as any broadcast does: later, on its thread, if it is still registered then. Each the filter takes; the first is the value. */
            if (r != null) on.post(() -> { if (registered(r)) r.onReceive(context, b); });
            if (first == null) first = b;
        }
        /* And what the app itself sent to stay (sendStickyBroadcast). */
        if (f != null) for (Intent kept : kept()) {
            if (!matches(f, kept, IntentMatch.typeOf(kept))) continue;
            final Intent b = new Intent(kept);
            if (r != null) on.post(() -> { if (registered(r)) r.onReceive(context, b); });
            if (first == null) first = b;
        }
        return first;
    }
    private static boolean registered(BroadcastReceiver r) {
        synchronized (sReceivers) { for (Object[] e : sReceivers) if (e[0] == r) return true; }
        return false;
    }
    /*
     * Whether a broadcast on its way to `target` -- sent, and waiting its turn on the receiver's thread -- has nobody to go to
     * any more: its receiver was unregistered meanwhile. Android gives it to no one then (LoadedApk's ReceiverDispatcher is
     * forgotten at unregisterReceiver, and what was posted for it returns at once; an ordered broadcast goes on to the next
     * receiver). Here it was still given: a receiver that unregisters itself at the first broadcast it hears, to hear one
     * only, heard every other that was sent before its turn came. This registration it is, not the receiver: registered
     * again, the receiver hears what is sent from then on. (A manifest's receiver is made for its broadcast, and stays.)
     */
    private static boolean gone(Object[] target) {
        if (target[3] == null) return false;
        synchronized (sReceivers) { for (Object[] e : sReceivers) if (e == target) return false; }
        return true;
    }
    /**
     * The battery has become another: its charge, its status or what it is plugged into. The driver calls this on the main thread when the
     * core's has (mg_java.c, battery_news), and here are Android's broadcasts for it, in Android's order: ACTION_POWER_CONNECTED or
     * ACTION_POWER_DISCONNECTED when the phone went on a charger or off it (power's bits 1 and 2), ACTION_BATTERY_LOW or _OKAY (16, 32), then
     * ACTION_BATTERY_CHANGED -- that one, as on Android, only to receivers registered while the app runs, never to one named in the
     * manifest --, and last ACTION_CHARGING or ACTION_DISCHARGING (4, 8), which another service of Android's sends.
     */
    public static void batteryChanged(int power) {
        if ((power & 1) != 0) send(AppRunner.application(), new Intent(Intent.ACTION_POWER_CONNECTED));
        if ((power & 2) != 0) send(AppRunner.application(), new Intent(Intent.ACTION_POWER_DISCONNECTED));
        if ((power & 16) != 0) send(AppRunner.application(), new Intent(Intent.ACTION_BATTERY_LOW));
        if ((power & 32) != 0) send(AppRunner.application(), new Intent(Intent.ACTION_BATTERY_OKAY));
        final Intent b = battery();
        final ArrayList<Object[]> targets = new ArrayList<>();
        synchronized (sReceivers) { for (Object[] e : sReceivers) if (e[1] != null && matches((IntentFilter) e[1], b, null)) targets.add(e); }
        for (Object[] target : targets) ((Handler) target[3]).post(() -> { BroadcastReceiver r = (BroadcastReceiver) target[0]; if (registered(r)) r.onReceive((Context) target[2], b); });
        if ((power & 4) != 0) send(AppRunner.application(), new Intent(android.os.BatteryManager.ACTION_CHARGING));
        if ((power & 8) != 0) send(AppRunner.application(), new Intent(android.os.BatteryManager.ACTION_DISCHARGING));
        // (and the jobs that wait for a charger, or run on one)
        android.app.job.JobScheduler.Impl.conditionsChanged();
    }
    /** The battery as Android broadcasts it, from what the core says it is now. */
    public static Intent battery() {
        int[] s = Native.battery();
        Intent b = new Intent(Intent.ACTION_BATTERY_CHANGED);
        b.putExtra("level", s[0]); b.putExtra("scale", s[1]); b.putExtra("status", s[2]); b.putExtra("plugged", s[3]); b.putExtra("health", s[4]);
        b.putExtra("voltage", s[5]); b.putExtra("temperature", s[6]); b.putExtra("present", s[7] != 0); b.putExtra("technology", Native.batteryTechnology());
        b.putExtra("battery_low", s[1] > 0 && s[0] * 100 / s[1] <= 15 && s[3] == 0); b.putExtra("invalid_charger", 0); b.putExtra("seq", 0);
        if (s[10] > 0) b.putExtra("charge_counter", s[10]);
        b.putExtra("max_charging_current", 0); b.putExtra("max_charging_voltage", 0);
        return b;
    }
    /** The network as Android's sticky CONNECTIVITY_ACTION says it: the one ConnectivityManager reports (with none, the one that went), with the same extras. */
    public static Intent connectivity() { return Connectivity.intent(); }
    /** The Wi-Fi's state as Android's sticky WIFI_STATE_CHANGED_ACTION says it: WifiManager's, the state before it unknown. */
    public static Intent wifiState(Context context) {
        android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) (context != null ? context : AppRunner.application()).getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        Intent b = new Intent(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION);
        b.putExtra(android.net.wifi.WifiManager.EXTRA_WIFI_STATE, wm != null ? wm.getWifiState() : android.net.wifi.WifiManager.WIFI_STATE_UNKNOWN);
        b.putExtra(android.net.wifi.WifiManager.EXTRA_PREVIOUS_WIFI_STATE, android.net.wifi.WifiManager.WIFI_STATE_UNKNOWN);
        return b;
    }
    /** The Wi-Fi network as Android 9's sticky NETWORK_STATE_CHANGED_ACTION says it: ConnectivityManager's Wi-Fi network, its NetworkInfo alone. */
    public static Intent wifiNetwork() {
        Intent b = new Intent(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION);
        b.putExtra(android.net.wifi.WifiManager.EXTRA_NETWORK_INFO, new ConnectivityManager().getNetworkInfo(ConnectivityManager.TYPE_WIFI));
        return b;
    }
    public static void unregister(BroadcastReceiver r) { synchronized (sReceivers) { for (int i = sReceivers.size() - 1; i >= 0; i--) if (sReceivers.get(i)[0] == r) sReceivers.remove(i); } }
    /*
     * Two kinds of senders. What Megler's own code sends (send, sendOrdered, sendSystem) is the system's word or another process's, as Android's own processes send it: a receiver's permission and RECEIVER_NOT_EXPORTED do
     * not keep it away. A bank's app that waits for its code with SmsRetriever.SEND_PERMISSION would hear nothing, were it asked whether the app itself holds that. What an app or Google Play services' code sends
     * through its context, or as a PendingIntent's, names that context as the sender (sendFrom, sendOrderedFrom, and send with a result code), and is checked.
     */
    public static void send(Context from, Intent i) { send(from, null, i, null, null, false, null, 0); }
    /**
     * A broadcast of the system's own, as Android sends it to an app: to its receivers registered while it runs, and to its
     * manifest's only while it targets an Android older than `manifestBelow` -- 24 for CONNECTIVITY_ACTION (Android 7 sends
     * it to no manifest's receiver of an app that targets 7 or later), 26 for an implicit broadcast that Android 8 keeps from
     * the manifests. Not before the app has its Application: no receiver of it is registered then.
     */
    public static void sendSystem(Intent i, int manifestBelow) {
        Context app = AppRunner.application();
        if (app != null) deliver(app, i, targets(app, null, i, null, null, false, Manifest.targetSdk < manifestBelow), null);
    }
    /** WIFI_STATE_CHANGED_ACTION sent, as the Wi-Fi turns (WifiManager.setWifiEnabled): its state and the one before. */
    public static void wifiStateChanged(int state, int previous) {
        Intent b = new Intent(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION);
        b.putExtra(android.net.wifi.WifiManager.EXTRA_WIFI_STATE, state);
        b.putExtra(android.net.wifi.WifiManager.EXTRA_PREVIOUS_WIFI_STATE, previous);
        send(AppRunner.application(), b);
    }
    /** To the receivers that hold `permission`. */
    public static void send(Context from, Intent i, String permission) { send(from, null, i, permission, null, false, null, 0); }
    /** The same, each of them given a result to begin with (BroadcastReceiver.getResultCode), as PendingIntent.send(code) gives it. */
    public static void send(Context from, Intent i, String permission, int code) { send(from, from, i, permission, null, false, null, code); }
    /** What `from` itself sends, to the receivers that hold `permission` (null: all), with its options (BroadcastOptions.toBundle, or null). */
    public static void sendFrom(Context from, Intent i, String permission, Bundle options) { send(from, from, i, permission, null, false, options, 0); }
    /** To the receivers that hold `permission` and, with `also` not null, that hold it as well (`holdsAlso`) or do not. */
    public static void send(Context from, Intent i, String permission, String also, boolean holdsAlso) { send(from, null, i, permission, also, holdsAlso, null, 0); }
    /* `sender`: whom a receiver may want a permission of; null for the system. */
    private static void send(Context from, Context sender, Intent i, String permission, String also, boolean holdsAlso, Bundle options, int code) {
        // The old way to have a saved file shown in the gallery (ACTION_MEDIA_SCANNER_SCAN_FILE, which Android's media
        // scanner hears): the media provider indexes it (megler.MediaProvider). The app's own receivers hear it too.
        MediaProvider.broadcast(i);
        // A session a music player plays in, for the phone's equalizer (megler.EqualizerPanel).
        EqualizerPanel.broadcast(i);
        // A broadcast for microG's package goes to microG's receivers (megler.MicroG), as Android sends it to that app: its
        // manifest's, and those its code has registered here.
        if (MicroG.send(from, i)) { deliver(from, i, targets(from, sender, i, permission, also, holdsAlso, false), options, code); return; }
        // And one of the implicit broadcasts Google's system configuration lets through (CHECKIN_COMPLETE) to its receivers too.
        MicroG.sendImplicit(from, i);
        // The Play Store's word to another app of the feature modules that app asked it for goes to that app (megler.PlaySplits).
        if (PlaySplits.broadcast(i)) return;
        // One for another app whose process has a channel to this one goes there (megler.Ipc: Google Play services' process
        // sends an app its FCM message so).
        if (Ipc.deliverToClient(i)) return;
        // (and Google Play services' process, what it sends to all or to itself, to the apps it serves that listen for it)
        Ipc.toListeners(i);
        deliver(from, i, targets(from, sender, i, permission, also, holdsAlso, true), options, code);
    }
    /** A broadcast that Google Play services' own process sent to all, or to its own package, whose receivers may be here: their
     *  screens run in the app. The manifest's hear what Android 8 lets reach them. */
    static void heardThere(Intent i) {
        Context app = AppRunner.application() != null ? AppRunner.application() : ContextImpl.app();
        deliver(app, i, targets(app, null, i, null, null, false, i.getPackage() == null && (Manifest.targetSdk < 26 || MicroG.implicit(i.getAction()))), null);
    }
    /** The package a receiver is registered for: the context's as Android has it, that of the app whose code runs. */
    private static String packageOf(Context c) { return c == null ? Native.packageName() : c.getBasePackageName(); }
    /** The actions of theirs that a receiver of this process's hears now (megler.Ipc.listens). */
    static ArrayList<String> heard(java.util.function.Predicate<String> which) {
        ArrayList<String> l = new ArrayList<>();
        synchronized (sReceivers) {
            for (Object[] e : sReceivers) for (int k = 0; e[1] != null && k < ((IntentFilter) e[1]).countActions(); k++) {
                String a = ((IntentFilter) e[1]).getAction(k);
                if (a != null && which.test(a) && !l.contains(a)) l.add(a);
            }
        }
        for (Manifest.Component c : Manifest.receivers) for (Manifest.Filter f : c.filters) for (String a : f.actions) if (which.test(a) && !l.contains(a)) l.add(a);
        return l;
    }
    private static void deliver(Context from, Intent i, ArrayList<Object[]> targets, Bundle options) { deliver(from, i, targets, options, 0); }
    /** `i` to each of `targets` on its thread (the main thread for one that gave none), with the sender's options and the result it begins with. */
    private static void deliver(Context from, Intent i, ArrayList<Object[]> targets, Bundle options, int code) {
        Handler main = new Handler(Looper.getMainLooper());
        final Object[] sender = sharedSender(from, options);
        // (Each receiver has the intent as a Parcel between processes would make it for it: the objects of another class scope
        // among its extras made again by its own classes, megler.Processes.forLoader.) Each hears it with a PendingResult of
        // its own, as on Android: what goAsync takes, and who sent the broadcast (getSentFromUid) where the sender shared it.
        for (Object[] target : targets) (target[3] != null ? (Handler) target[3] : main).post(() -> {
            if (gone(target)) return;
            BroadcastReceiver r = receiver(target, i);
            if (r == null) return;
            BroadcastReceiver.PendingResult p = r.meglerBegin(false, code, null, null, null);
            if (sender != null) p.meglerSentFrom((Integer) sender[0], (String) sender[1]);
            try { r.onReceive((Context) target[2], Processes.forLoader(i, r.getClass().getClassLoader())); } finally { r.meglerEnd(p); }
        });
    }

    /*
     * The receiver a broadcast is given to: the one registered, or the manifest's, made now, on the main thread, by the app's component factory, as Android's handleReceiver
     * makes it. It was made as the broadcast was sent, on the sender's thread. Facebook Lite's factory holds a receiver back until its Application's onCreate has ended;
     * where its server has the app start quickly, that onCreate runs on a thread of its own, which sends a receiver of the app's own a broadcast: the thread waited for itself and
     * the main thread for it, and the app stood at its logo from its second start on (compatibility reports #136, #154 and #217; a BlackBerry Passport, 0.1.0.52).
     * Null where it cannot be made, which is said: nobody hears it then.
     */
    private static BroadcastReceiver receiver(Object[] target, Intent i) {
        if (target[0] instanceof BroadcastReceiver) return (BroadcastReceiver) target[0];
        final Manifest.Component c = (Manifest.Component) target[0];
        try { return AppRunner.componentFactory().instantiateReceiver(Splits.loaderOf(c), c.name, i); }
        catch (Throwable t) { android.util.Log.w("Megler", "receiver " + c.name + ": " + t); return null; }
    }

    /*
     * Who sends a broadcast with these options, {uid, package}, when the options share it with the receivers (Android 14's
     * BroadcastOptions.setShareIdentityEnabled, which BroadcastReceiver.getSentFromUid and getSentFromPackage then give); null
     * when they do not, and a receiver then hears it from no one, as on Android. Messenger sends its own receivers its
     * broadcasts with the identity shared, and refuses one that comes from no one (InternalIntentScope: "cannot receive
     * broadcasts from null"): the options' bundle came here empty, and every broadcast came from no one.
     */
    private static Object[] sharedSender(Context from, Bundle options) {
        android.app.BroadcastOptions o = android.app.BroadcastOptions.fromBundleNullable(options);
        if (o == null || !o.isShareIdentityEnabled() || from == null) return null;
        int uid = android.os.Process.myUid();
        try {
            android.content.pm.ApplicationInfo a = from.getApplicationInfo();
            if (a != null && a.uid > 0) uid = a.uid;
        } catch (RuntimeException e) { }
        return new Object[] { uid, from.getPackageName() };
    }

    /**
     * An ordered broadcast, as Context.sendOrderedBroadcast sends it: to the receivers one after another, the registered ones
     * of the higher priority first, each on its thread and given the result the one before left (getResultCode,
     * getResultData, getResultExtras), which it may change or end there (abortBroadcast); one that goes asynchronous
     * (goAsync) holds the next back until its PendingResult's finish(). Then `resultReceiver`, if any, on the thread of
     * `scheduler` (the main thread when it is null), with the result as it ended -- whatever the receivers did, as Android
     * gives it. The original's did nothing with the result receiver, and Play Store, which sends its own receivers one as it
     * takes an install up, never heard its answer (package 543).
     */
    public static void sendOrdered(Context from, Intent i, String permission, BroadcastReceiver resultReceiver, Handler scheduler, int code, String data, Bundle extras) {
        sendOrdered(from, null, i, permission, null, resultReceiver, scheduler, code, data, extras);
    }
    /** What `from` itself sends (sendFrom), with its options (BroadcastOptions.toBundle, or null): who sent it is told where they share it. */
    public static void sendOrderedFrom(Context from, Intent i, String permission, Bundle options, BroadcastReceiver resultReceiver, Handler scheduler, int code, String data, Bundle extras) {
        sendOrdered(from, from, i, permission, options, resultReceiver, scheduler, code, data, extras);
    }
    private static void sendOrdered(Context from, Context sender, Intent i, String permission, Bundle options, BroadcastReceiver resultReceiver, Handler scheduler, int code, String data, Bundle extras) {
        final Context ctx = AppRunner.application() != null ? AppRunner.application() : from;
        ArrayList<Object[]> targets;
        if (MicroG.send(from, i)) targets = targets(from, sender, i, permission, null, false, false);
        else if (Ipc.deliverToClient(i)) targets = new ArrayList<>();
        else {
            MicroG.sendImplicit(from, i);
            Ipc.toListeners(i);
            targets = targets(from, sender, i, permission, null, false, true);
        }
        next(targets, 0, i, code, data, extras, resultReceiver, scheduler, ctx, sharedSender(from, options));
    }

    /** The ordered broadcast's receiver number `at` given the result, or, past the last (or ended), its result receiver. */
    private static void next(final ArrayList<Object[]> targets, final int at, final Intent i, final int code, final String data, final Bundle extras,
                             final BroadcastReceiver last, final Handler scheduler, final Context ctx, final Object[] sender) {
        final Handler main = new Handler(Looper.getMainLooper());
        if (at >= targets.size()) {
            if (last != null) (scheduler != null ? scheduler : main).post(() -> {
                BroadcastReceiver.PendingResult p = last.meglerBegin(false, code, data, extras, null);
                if (sender != null) p.meglerSentFrom((Integer) sender[0], (String) sender[1]);
                try { last.onReceive(ctx, i); } finally { last.meglerEnd(p); }
            });
            return;
        }
        final Object[] target = targets.get(at);
        (target[3] != null ? (Handler) target[3] : main).post(() -> {
            // (Unregistered since the broadcast was sent: it goes on to the next, with the result as it stands.)
            final BroadcastReceiver r = gone(target) ? null : receiver(target, i);
            if (r == null) { next(targets, at + 1, i, code, data, extras, last, scheduler, ctx, sender); return; }
            final BroadcastReceiver.PendingResult[] mine = new BroadcastReceiver.PendingResult[1];
            mine[0] = r.meglerBegin(true, code, data, extras, () -> {
                BroadcastReceiver.PendingResult p = mine[0];
                final boolean abort = p.getAbortBroadcast() && (i.getFlags() & Intent.FLAG_RECEIVER_NO_ABORT) == 0;
                next(targets, abort ? targets.size() : at + 1, i, p.getResultCode(), p.getResultData(), p.getResultExtras(false), last, scheduler, ctx, sender);
            });
            if (sender != null) mine[0].meglerSentFrom((Integer) sender[0], (String) sender[1]);
            try { r.onReceive((Context) target[2], Processes.forLoader(i, r.getClass().getClassLoader())); } finally { r.meglerEnd(mine[0]); }
        });
    }

    /** The receivers a broadcast reaches, each as {receiver, filter or null, context, handler or null}: registered ones first, by their priority; the manifest's only with `manifest`, as
     *  their Manifest.Component, each made when the broadcast is given to it (receiver). */
    private static ArrayList<Object[]> targets(Context from, Context sender, Intent i, String permission, String also, boolean holdsAlso, boolean manifest) {
        final Context ctx = AppRunner.application() != null ? AppRunner.application() : from;
        ArrayList<Object[]> targets = new ArrayList<>();
        /* Receivers registered at run time hear implicit intents only: one that names a component is for that component; and one that
           names a package, only those registered for it. */
        final String type = i.getComponent() == null ? IntentMatch.typeOf(i) : null;
        if (i.getComponent() == null)
            synchronized (sReceivers) { for (Object[] e : sReceivers) if (e[1] != null && matches((IntentFilter) e[1], i, type) && (i.getPackage() == null || i.getPackage().equals(packageOf((Context) e[2]))) && senderAllowed(sender, e) && allowed((Context) e[2], permission, also, holdsAlso)) targets.add(e); }
        if (manifest && (i.getFlags() & Intent.FLAG_RECEIVER_REGISTERED_ONLY) == 0) for (Manifest.Component c : Manifest.match(Manifest.receivers, i)) {
            if (!enabled(ctx, c) || !allowed(ctx, permission, also, holdsAlso)) continue;
            // A receiver assigned to another Android process needs that process's
            // Application. Running it in the main process gives it the wrong one
            // (Play Store's instant-app receiver casts it to its process-specific type).
            // The process is named as Android names it (Manifest.processOf): none or an
            // empty name is the app's own (Play Store's AccountRemovedBroadcastReceiver says
            // ""). GmsCore's components of its other processes (persistent, ui: nearly all
            // of them) run in its one process here, as in every client that hosts it
            // (megler.MicroG). The app's own process is the one of the activity it was started for (megler.Processes.own): the
            // Google app's ":googleapp", whose receivers are dispatched there, and those of the package's own are not.
            String process = Manifest.processOf(c);
            if (!process.equals(Processes.own()) && !GooglePackages.GMS.equals(ctx.getPackageName())) {
                android.util.Log.i("Megler", "receiver " + c.name + " belongs to process " + c.process + "; not dispatched in the main process");
                continue;
            }
            // (one of an isolated split's: made by the split's class loader and given the split's context, as handleReceiver does)
            final Manifest.Filter mf = Manifest.filterFor(c, i);
            try { targets.add(new Object[] { c, null, Splits.contextOf(ctx, c), null, mf != null ? mf.priority : 0 }); } catch (Throwable t) { android.util.Log.w("Megler", "receiver " + c.name + ": " + t); }
        }
        // (A stable sort by each filter's priority, higher first; the registered ones ahead of the manifest's when equal.)
        java.util.Collections.sort(targets, (a, b) -> Integer.compare(priorityOf(b), priorityOf(a)));
        return targets;
    }
    private static int priorityOf(Object[] t) {
        if (t[1] != null) return ((IntentFilter) t[1]).getPriority();
        return t.length > 4 && t[4] instanceof Integer ? (Integer) t[4] : 0;
    }
    /* `type`: the intent's, IntentMatch.typeOf, which may ask a provider, of another process too: not under sReceivers' lock. An intent with no action is nobody's, as Android's resolver has it; IntentFilter.match passes one. */
    private static boolean matches(IntentFilter f, Intent i, String type) {
        return i.getAction() != null && f.match(i.getAction(), type, i.getScheme(), i.getData(), i.getCategories(), "Broadcasts") >= 0;
    }
    /** Whether a registered receiver takes a broadcast of `from` (null: the system): its broadcast permission is held, and it is not private to another package. */
    private static boolean senderAllowed(Context from, Object[] e) {
        if (from == null) return true;
        if (e.length > 4 && e[4] instanceof String) {
            final String perm = (String) e[4];
            if (perm != null && !Phone.holds(from, perm)) return false;
        }
        if (e.length > 5 && e[5] instanceof Integer && (((Integer) e[5]) & Context.RECEIVER_NOT_EXPORTED) != 0) {
            final String sender = packageOf(from), receiver = packageOf((Context) e[2]);
            if (sender != null && receiver != null && !sender.equals(receiver)) return false;
        }
        return true;
    }
    private static boolean allowed(Context c, String permission, String also, boolean holdsAlso) {
        return (permission == null || Phone.holds(c, permission)) && (also == null || Phone.holds(c, also) == holdsAlso);
    }
    /** Whether a receiver of the manifest is enabled: as the app last set it (PackageManager), or else as the manifest says. */
    private static boolean enabled(Context ctx, Manifest.Component c) {
        int state = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        try { state = ctx.getPackageManager().getComponentEnabledSetting(new ComponentName(ctx.getPackageName(), c.name)); } catch (Throwable t) { }
        if (state != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        if (c.enabledResource != 0) {
            try { return ctx.getResources().getBoolean(c.enabledResource); } catch (RuntimeException e) { }
        }
        return c.enabled;
    }
}

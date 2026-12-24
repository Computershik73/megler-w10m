// Megler: who is at the other end of a channel (megler.Ipc; docs/MICROG.md, "A process of their own").
//
// Every app's process is a world of its own here: each says 10100 of its uid and 4242 of its pid (android.os.Process), and
// knows the phone's other apps by the uids megler.PhoneApps gives their packages. A call that comes over a channel is another
// app's, so its caller has that app's uid here (Binder.getCallingUid), whose package is that app (PackageManager.
// getPackagesForUid), and a pid no process here has. Told its own uid instead, Google Play services' process took every client
// for itself: "Package not matching uid" for the client's name, or its own rights for the client.
//
// What an app is, it says of itself as it opens a channel, before anything is asked there (introduce): its package as its own
// package manager has it -- version, target, meta-data, certificates, the permissions it asks for and which of them it holds.
// Google Play services read those of an app that calls them (its game's id in the meta-data, its certificate for a sign-in, the
// location permission before a place is told), and the shell's list of the phone's apps has the names and certificates alone.
// Which permissions it holds is said again as they change (permissionsChanged): Windows suspends an app out of sight, and a
// question to it would wait until it is in front again.
//
// Seen from an app, Google Play services call with their shared uid (GooglePackages.SHARED_UID) and hold every permission, as a
// phone's system app does.
//
// Google Play services' own code runs in an app's process too, as their screens do (megler.MicroG.activity). What it asks of
// their process it asks as them, not as the app: on a phone it would be in that process. Its calls go to a root of their own
// (Ipc.OWN_ROOT), every binder that comes back is theirs as well, and the callee sees its own uid.
package megler;

import android.app.ActivityManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

public final class Peers {
    private Peers() {}

    /** The uid of an app as this process knows it: the list's (megler.PhoneApps), whether the list has it yet or not. */
    static int uidOf(String pkg) {
        if (Native.packageName().equals(pkg)) return android.os.Process.myUid();
        if (GooglePackages.GMS.equals(pkg) || GooglePackages.GSF.equals(pkg)) return GooglePackages.SHARED_UID;
        return GooglePackages.is(pkg) ? GooglePackages.applicationInfo(pkg).uid : PhoneApps.uidOf(pkg);
    }

    /* The pid of another app's process, one for each channel: above every one of this process's own (megler.Processes). */
    private static final int PID_BASE = 40000;
    private static int sPids;
    static synchronized int pid() { return PID_BASE + ++sPids; }

    // ---- what this app says of itself

    /* The permissions the other end of each channel was told of. */
    private static final java.util.WeakHashMap<Ipc.Connection, HashSet<String>> sTold = new java.util.WeakHashMap<>();

    @SuppressWarnings("deprecation")
    private static PackageInfo own() throws PackageManager.NameNotFoundException {
        return ContextImpl.app().getPackageManager().getPackageInfo(Native.packageName(),
            PackageManager.GET_PERMISSIONS | PackageManager.GET_META_DATA | PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES);
    }
    private static HashSet<String> granted(PackageInfo p) {
        HashSet<String> held = new HashSet<>();
        for (int i = 0; p.requestedPermissions != null && p.requestedPermissionsFlags != null && i < p.requestedPermissions.length; i++)
            if ((p.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0) held.add(p.requestedPermissions[i]);
        return held;
    }

    /** This app told of to the process it has opened a channel to, before anything is asked over it. */
    static void introduce(Ipc.Connection c) {
        try {
            PackageInfo p = own();
            // (its name in words: the number of a string of its own says nothing in another process)
            String name = String.valueOf(ContextImpl.app().getPackageManager().getApplicationLabel(p.applicationInfo));
            synchronized (sTold) { sTold.put(c, granted(p)); }
            tell(c, Ipc.INTRODUCE, d -> { d.writeValue(p); d.writeString(name); });
        } catch (PackageManager.NameNotFoundException | RemoteException | RuntimeException e) {
            Log.w(Ipc.TAG, "this app could not be introduced to the process of " + c.peerPackage, e);
        }
    }

    /**
     * The app's permissions may be others than they were (the user was asked, or the app is in front again and Windows' settings
     * may have changed them): the processes it is connected to are told where they are. With `now` they know it as this returns
     * -- a second or two are waited -- since an app asks them at once for what it was granted. Not on the main thread then.
     */
    static void permissionsChanged(boolean now) {
        final List<Ipc.Connection> to = Ipc.connected(false);
        if (to.isEmpty()) return;
        Thread t = new Thread(() -> {
            try {
                HashSet<String> held = granted(own());
                for (Ipc.Connection c : to) {
                    synchronized (sTold) { if (held.equals(sTold.put(c, held))) continue; }
                    tell(c, Ipc.PERMISSIONS, d -> d.writeStringList(new ArrayList<>(held)));
                }
            } catch (PackageManager.NameNotFoundException | RemoteException | RuntimeException e) {
                Log.w(Ipc.TAG, "that this app's permissions changed could not be told", e);
            }
        }, "ipc-permissions");
        t.setDaemon(true);
        t.start();
        if (now) try { t.join(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private interface Says { void in(Parcel data); }
    private static void tell(Ipc.Connection c, int code, Says what) throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            what.in(data);
            c.root(false).transact(code, data, reply, 0);
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    // ---- what the others said of themselves

    private static final class Peer {
        final int uid;
        PackageInfo info;
        HashSet<String> granted;
        Peer(int uid) { this.uid = uid; }
    }
    /* The apps that have had a channel to this process, by their package: kept once their channel is closed, as what is under way
       for an app that ended is still that app's. */
    private static final HashMap<String, Peer> sPeers = new HashMap<>();

    /** An app that opened a channel to this process, by what it says of itself. */
    static void introduced(Ipc.Connection c, PackageInfo p, String name) {
        if (p == null || p.applicationInfo == null || !c.peerPackage.equals(p.packageName)) {
            Log.w(Ipc.TAG, c.peerPackage + " introduces itself as " + (p == null ? null : p.packageName) + ": not taken");
            return;
        }
        Peer peer = new Peer(c.peerUid);
        peer.info = p;
        peer.granted = granted(p);
        p.applicationInfo.uid = c.peerUid;
        p.applicationInfo.nonLocalizedLabel = name != null ? name : p.packageName;
        synchronized (sPeers) { sPeers.put(p.packageName, peer); }
        Log.i(Ipc.TAG, p.packageName + " " + p.versionName + " (uid " + c.peerUid + " here, for Android "
              + p.applicationInfo.targetSdkVersion + ") holds " + peer.granted.size() + " of the "
              + (p.requestedPermissions == null ? 0 : p.requestedPermissions.length) + " permissions it asks for");
    }

    /** The permissions the app at the other end holds from now on. */
    static void permissions(Ipc.Connection c, List<String> granted) {
        synchronized (sPeers) {
            Peer peer = sPeers.get(c.peerPackage);
            if (peer == null || granted == null) return;
            peer.granted = new HashSet<>(granted);
            String[] asked = peer.info.requestedPermissions;
            int[] flags = new int[asked == null ? 0 : asked.length];
            for (int i = 0; i < flags.length; i++) flags[i] = peer.granted.contains(asked[i]) ? PackageInfo.REQUESTED_PERMISSION_GRANTED : 0;
            peer.info.requestedPermissionsFlags = flags;
        }
        Log.i(Ipc.TAG, c.peerPackage + " holds " + granted.size() + " of its permissions now");
    }

    private static Peer ofUid(int uid) {
        synchronized (sPeers) { for (Peer p : sPeers.values()) if (p.uid == uid) return p; }
        return null;
    }

    /** The package of that uid's app, where it has had a channel to this process; else null. */
    public static String packageOfUid(int uid) {
        Peer p = ofUid(uid);
        return p == null ? null : p.info.packageName;
    }

    /** What an app that has had a channel to this process said of itself; null for any other. Not to be written to. */
    static PackageInfo info(String pkg) {
        synchronized (sPeers) { Peer p = sPeers.get(pkg); return p == null ? null : p.info; }
    }

    /** Whether the app of that uid holds a permission, as PackageManager says it; null where this process does not know. */
    public static Integer permission(int uid, String permission) {
        if (uid == GooglePackages.SHARED_UID && uid != GooglePackages.sharedUid()) return null;   // (their own process: their uid there is its own)
        if (uid == GooglePackages.SHARED_UID) return PackageManager.PERMISSION_GRANTED;
        return held(ofUid(uid), permission);
    }
    /** The same by its package. */
    public static Integer permission(String pkg, String permission) {
        Peer p;
        synchronized (sPeers) { p = sPeers.get(pkg); }
        return held(p, permission);
    }
    private static Integer held(Peer p, String permission) {
        if (p == null) return null;
        synchronized (sPeers) { return p.granted.contains(permission) ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED; }
    }

    /**
     * The options of an account request that came from another process, with who asks as this process knows him: the uid and
     * pid the account manager of an app writes there (AccountManager.KEY_CALLER_UID) are every process's of its own. An app
     * may ask in its own name alone, as Android's account manager holds it to; Google Play services' own code there asks as
     * this process.
     */
    public static android.os.Bundle callerOf(android.os.Bundle options) {
        Ipc.Connection c = Ipc.serving();
        String pkg = options == null ? null : options.getString(android.accounts.AccountManager.KEY_ANDROID_PACKAGE_NAME);
        if (c == null || pkg == null) return options;
        boolean own = Native.packageName().equals(pkg) || GooglePackages.GSF.equals(pkg);
        if (!own && !c.peerPackage.equals(pkg)) throw new SecurityException("Uid " + c.peerUid + " is attempting to illegally masquerade as package " + pkg + "!");
        options.putInt(android.accounts.AccountManager.KEY_CALLER_UID, own ? android.os.Process.myUid() : c.peerUid);
        options.putInt(android.accounts.AccountManager.KEY_CALLER_PID, own ? android.os.Process.myPid() : c.peerPid);
        return options;
    }

    /**
     * The uid and pid that came over a channel as a package's (an AttributionSource's, which its reader holds against
     * Binder.getCallingUid and getCallingPid), as this process has them. The writer's own are every process's of its own, and
     * what it has for this process is its number for it. `own`: written by Google Play services' own code in an app's process
     * or for it, which is one app with their process and stands in another than it.
     */
    static int[] here(Ipc.Connection c, boolean own, String pkg, int uid, int pid) {
        int myUid = android.os.Process.myUid(), myPid = android.os.Process.myPid();
        boolean says = pid != android.os.Process.INVALID_PID;
        if (own && GooglePackages.GMS.equals(pkg)) return new int[] { myUid, !says ? pid : pid == myPid ? c.peerPid : myPid };
        if (Native.packageName().equals(pkg)) return new int[] { myUid, says ? myPid : pid };
        if (c.peerPackage.equals(pkg)) return new int[] { c.peerUid, says ? c.peerPid : pid };
        // (another app's: by this process's uid for it, where the writer has given one)
        return new int[] { pkg == null || uid < 0 ? uid : uidOf(pkg), pid };
    }

    /** AppOpsManager.checkPackage: whether `pkg` is the package of that uid, true for a uid this process knows nothing of. */
    public static boolean isPackageOf(int uid, String pkg) {
        String theirs = packageOfUid(uid);
        return theirs == null || theirs.equals(pkg);
    }

    /**
     * The apps this process serves now, as running processes (ActivityManager.getRunningAppProcesses), each as important as it
     * says it is (megler.Importance). Google Play services refuse a client that is not in front (a credential's screen, a phone
     * number's).
     */
    public static List<ActivityManager.RunningAppProcessInfo> running() {
        List<Ipc.Connection> served = Ipc.connected(true);
        if (served.isEmpty()) return java.util.Collections.emptyList();
        ArrayList<ActivityManager.RunningAppProcessInfo> l = new ArrayList<>();
        for (Ipc.Connection c : served) {
            ActivityManager.RunningAppProcessInfo i = new ActivityManager.RunningAppProcessInfo(c.peerPackage, c.peerPid, new String[] { c.peerPackage });
            i.uid = c.peerUid;
            i.importance = Importance.of(c);
            l.add(i);
        }
        return l;
    }
}

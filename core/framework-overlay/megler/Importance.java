// Megler: how important an app's process is to the system, as Android's activity manager has it (ActivityManager.
// RunningAppProcessInfo.importance): this process's own, and those of the apps it serves over channels (megler.Ipc).
//
// An app that is out of sight said of itself that it was in front, whatever it asked with (getMyMemoryState,
// getRunningAppProcesses). Firebase's messaging library looks there when a message that is a notification comes: in front it
// hands it to the app's own code, which mostly shows nothing, and only out of sight does it show the notification. So a
// message that came to an app that plays on behind the phone's home screen was never seen. And Google Play services, which
// ask how important a client is before they show it a screen or tell it a place (getUidImportance), heard 0 for every uid.
//
// What it is: in front (100) from the process's start and as long as a window of the app's may be seen; then, the window
// hidden, what its services make it (megler.Services): one in the foreground (125, Service.startForeground), one started
// (300), or neither (400, cached). A process with no window of its own, started for other apps' requests, is what those apps
// make it: like a service of an app in front (125) while it serves one that is, as Android ranks a service bound by one.
//
// An app says it to the process that serves it by a word in their channel's file, which that process reads as it is at that
// moment (Native.ipcSay): a message would come after calls the app made later, and Windows may have suspended either process
// meanwhile. That it changed is a message all the same, for those who listen there (addOnUidImportanceListener).
package megler;

import android.app.ActivityManager;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Importance {
    private Importance() {}

    private static final int FRONT = RunningAppProcessInfo.IMPORTANCE_FOREGROUND, GONE = RunningAppProcessInfo.IMPORTANCE_GONE;

    /** This process's now. */
    public static int mine() {
        final boolean background = AppRunner.startedInBackground();
        if (!background && !AppRunner.pausedByHost()) return FRONT;
        // (Started for the messages Google sent it, megler.Push: nobody sees it, and it is what its services make it.)
        if (background && Push.alone()) return Services.importance();
        // (Started for an app's licence check or its feature modules, megler.PlayLicensing and PlaySplits: that app is in front.)
        if (background && !Ipc.served()) return RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE;
        for (Ipc.Connection c : Ipc.connected(true)) if (of(c) == FRONT) return RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE;
        return Services.importance();
    }

    /** The app's at the other end of a channel, by what it says; in front where it says nothing (an earlier Megler's). */
    static int of(Ipc.Connection c) {
        int said = Native.ipcPeer(c.ch, 3);
        return said <= 0 ? FRONT : said;
    }

    /** ActivityManager.getUidImportance: this app's, that of one this process serves, or that of the process that serves this one;
     *  gone for a uid no process of is known. */
    public static int ofUid(int uid) {
        if (uid == android.os.Process.myUid()) return mine();
        int found = GONE;
        for (Ipc.Connection c : Ipc.connected(true)) if (c.peerUid == uid) found = Math.min(found, of(c));
        for (Ipc.Connection c : Ipc.connected(false)) if (c.peerUid == uid) found = Math.min(found, RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE);
        return found;
    }
    /** ActivityManager.getPackageImportance. */
    public static int ofPackage(String pkg) { return pkg == null ? GONE : ofUid(Peers.uidOf(pkg)); }

    // ---- as it changes

    private static final class Listener {
        final ActivityManager.OnUidImportanceListener to;
        final int cut;
        final int[] uids;                                       // null: every one
        final HashMap<Integer, Integer> last = new HashMap<>();
        Listener(ActivityManager.OnUidImportanceListener to, int cut, int[] uids) { this.to = to; this.cut = cut; this.uids = uids; }
        boolean of(int uid) {
            if (uids == null) return true;
            for (int u : uids) if (u == uid) return true;
            return false;
        }
    }
    private static final ArrayList<Listener> sListeners = new ArrayList<>();

    /** ActivityManager.addOnUidImportanceListener: told as a uid's importance passes `cut`, or its process is gone; not of what is now. */
    public static void listen(ActivityManager.OnUidImportanceListener l, int cut, int[] uids) {
        if (l == null) return;
        Listener n = new Listener(l, cut, uids == null || uids.length == 0 ? null : uids.clone());
        Map<Integer, Integer> now = known();
        synchronized (sListeners) {
            for (Listener o : sListeners) if (o.to == l) throw new IllegalArgumentException("Listener already registered: " + l);
            n.last.putAll(now);
            sListeners.add(n);
        }
        sTell.execute(Importance::tell);   // (what changed since `now` was)
    }
    public static void unlisten(ActivityManager.OnUidImportanceListener l) {
        synchronized (sListeners) {
            for (int i = 0; i < sListeners.size(); i++) if (sListeners.get(i).to == l) { sListeners.remove(i); return; }
        }
        throw new IllegalArgumentException("Listener not registered: " + l);
    }

    /* Every uid a process of which is known here, with its importance. */
    private static Map<Integer, Integer> known() {
        HashMap<Integer, Integer> now = new HashMap<>();
        now.put(android.os.Process.myUid(), mine());
        for (Ipc.Connection c : Ipc.connected(true)) now.put(c.peerUid, ofUid(c.peerUid));
        for (Ipc.Connection c : Ipc.connected(false)) now.put(c.peerUid, ofUid(c.peerUid));
        return now;
    }

    private static final Object sSaying = new Object();
    /** Something this process's importance, or that of an app it serves, is made of may have changed: told where it did. */
    static void changed() {
        for (Ipc.Connection c : Ipc.connected(false)) say(c);
        synchronized (sListeners) { if (sListeners.isEmpty()) return; }
        // (On a thread of its own, as Android tells them on a binder's: what they do takes no time of the main thread's.)
        sTell.execute(Importance::tell);
    }
    /** What this app is, to the process at the other end of a channel of its own, where it knows otherwise. (As a channel opens, too:
     *  once before anything is asked over it, and once it is among those `changed` finds.) */
    static void say(Ipc.Connection c) {
        synchronized (sSaying) {
            final int mine = mine();   // (looked at in here: of two that say it, the later one's stands)
            if (c.saidToBe == mine) return;
            c.saidToBe = mine;
            Native.ipcSay(c.ch, mine);
        }
        Ipc.importanceChanged(c);
    }

    private static final java.util.concurrent.ExecutorService sTell = Ipc.Connection.inOrder("importance");
    private static void tell() {
        final Map<Integer, Integer> now = known();
        List<Listener> all;
        synchronized (sListeners) { all = new ArrayList<>(sListeners); }
        for (Listener l : all) {
            ArrayList<int[]> told = new ArrayList<>();
            synchronized (l.last) {
                for (Map.Entry<Integer, Integer> e : now.entrySet()) {
                    Integer was = l.last.put(e.getKey(), e.getValue());
                    if (was == null || (was <= l.cut) != (e.getValue() <= l.cut)) told.add(new int[] { e.getKey(), e.getValue() });
                }
                for (java.util.Iterator<Integer> i = l.last.keySet().iterator(); i.hasNext(); ) {
                    Integer uid = i.next();
                    if (now.containsKey(uid)) continue;
                    i.remove();
                    told.add(new int[] { uid, GONE });
                }
            }
            for (int[] t : told) {
                if (!l.of(t[0])) continue;
                try { l.to.onUidImportance(t[0], t[1]); }
                catch (RuntimeException e) { Log.w("Megler", "onUidImportance of " + l.to.getClass().getName(), e); }
            }
        }
    }
}

// Megler: new in the overlay. What the phone's apps and the files of the shared storage take, for
// android.app.usage.StorageStatsManager, and an app's cache or data cleared at once where its package can be started for it.
//
// Why. Android's Storage page, an app's App info and any app that asks StorageStatsManager showed 0 bytes of everything. An
// app's private files are in its own Windows package, which no other package can read, so each app measures itself while it
// runs and leaves the figures in the shared folder (core/src/run/mg_storage_use.c); its APK and its part of /sdcard are in
// the shared folder and measured here. The files of /sdcard are counted by their kind from their names, as Android's
// installd counts them by the media's group.
//
//   An app that never measured itself. Its APK and its shared files are counted, its private files are not: they are not
//   known. Android's own Settings then has its package started out of sight to measure itself (the request
//   "megler.Storage", as megler.PlayLicensing starts the Play Store) -- the asking thread waits for the first few seconds'
//   worth, the rest are measured one after another and seen the next time the page is opened -- and a line on the screen and
//   in the log says that they are being counted.
//
//   The sums. What is not on the shared storage's volume -- a folder of the phone's own on a memory card, the private files
//   of apps Windows keeps on one -- is not part of what is used of it: such folders are left out, and such apps' private
//   files where counting them would come to more than is used. The files of the shared storage never come to more than what
//   the apps leave of it.
package megler;

import android.app.usage.ExternalStorageStats;
import android.app.usage.StorageStats;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;

public final class StorageUse {
    private StorageUse() {}

    private static final String TAG = "Megler";
    static final String REQUEST = "megler.Storage";
    private static final int BG_END = 0, BG_START = 1, BG_STATE = 2, BG_FAILED = -1, BG_NONE = 0;
    /* How long an app's figures stand before they are read again (this app's own, and another's), and the walk of /sdcard. */
    private static final long OWN_FRESH_MS = 1000, FRESH_MS = 4000, SCAN_FRESH_MS = 15000;
    /* How long the queries of one minute wait for apps that measure themselves, how long one is given, and how many are asked
       in a minute: each is a process of its own started on a phone. */
    private static final long WAIT_MS = 8000, MEASURE_MS = 20000, MINUTE_MS = 60000;
    private static final int MOST_MEASURED = 8;
    /* What a cache may hold before Android would take of it (StorageManager.getCacheQuotaBytes' 64 MB), at least. */
    private static final long CACHE_QUOTA = 64L << 20;

    /** What a package takes, in bytes: `data` without the cache, `measured` when its private files were (0: never). */
    static final class Use {
        long apk, code, data, cache, measured, shared, privateCode, privateData, privateCache;
        boolean elsewhere;
        long readAt;
    }
    private static final HashMap<String, Use> sUses = new HashMap<>();

    static Use of(String pkg) {
        long now = SystemClock.uptimeMillis();
        synchronized (sUses) {
            Use u = sUses.get(pkg);
            if (u != null && now - u.readAt < (pkg.equals(Native.packageName()) ? OWN_FRESH_MS : FRESH_MS)) return u;
        }
        Use u = read(pkg);
        synchronized (sUses) { sUses.put(pkg, u); }
        return u;
    }
    private static Use read(String pkg) {
        Use u = new Use();
        long[] v = Native.storageUse(pkg);
        u.readAt = SystemClock.uptimeMillis();
        if (v == null) return u;
        u.apk = v[0]; u.code = v[1]; u.data = v[2]; u.cache = v[3]; u.measured = v[4]; u.shared = v[5];
        u.privateCode = v[6]; u.privateData = v[7]; u.privateCache = v[8]; u.elsewhere = v[9] != 0;
        return u;
    }
    private static void forget(String pkg) { synchronized (sUses) { sUses.remove(pkg); } }

    /** The packages of the phone: this app, the others, and the Google packages it hosts. */
    private static ArrayList<String> packages() {
        ArrayList<String> l = new ArrayList<>();
        l.add(Native.packageName());
        for (PhoneApps.App a : PhoneApps.all()) if (!l.contains(a.packageName)) l.add(a.packageName);
        return l;
    }

    // ------------------------------------------------------------------------------------------------------- the answers

    /** queryStatsForPackage's answer. */
    public static StorageStats stats(String pkg) {
        Use u = of(pkg);
        if (u.measured == 0) u = measured(pkg, u);
        StorageStats s = new StorageStats();
        s.packageName = pkg;
        add(s, u, u.elsewhere && overfull());
        return s;
    }
    /** queryStatsForUid's: the uid's packages together. */
    public static StorageStats statsOf(String[] pkgs, int uid) {
        StorageStats s = new StorageStats();
        s.uid = uid;
        if (pkgs != null) for (String p : pkgs) {
            Use u = of(p);
            add(s, u, u.elsewhere && overfull());
        }
        return s;
    }
    /** queryStatsForUser's: every app's together. */
    public static StorageStats all() { return statsOf(packages().toArray(new String[0]), 0); }

    /* As Android counts: the data with the cache in it, and the cache beside it once more. */
    private static void add(StorageStats s, Use u, boolean sharedAlone) {
        long code = u.code - (sharedAlone ? u.privateCode : 0), cache = u.cache - (sharedAlone ? u.privateCache : 0);
        long data = u.data - (sharedAlone ? u.privateData : 0);
        s.apkBytes += u.apk;
        s.codeBytes += code;
        s.dataBytes += data + cache;
        s.cacheBytes += cache;
        s.externalCacheBytes += u.cache - u.privateCache;
    }

    public static long cacheBytes() { return all().cacheBytes; }

    /** A cache's quota: what an app's cache may hold as cache; Android's Settings counts what is over it as the app's data. */
    public static long cacheQuota(String[] pkgs) {
        long cache = 0;
        if (pkgs != null) for (String p : pkgs) cache += of(p).cache;
        return Math.max(CACHE_QUOTA, cache);
    }

    /** What is used of the volume the apps' data is on. */
    private static long used() {
        java.io.File d = android.os.Environment.getDataDirectory();
        return Math.max(0, d.getTotalSpace() - d.getFreeSpace());
    }
    private static long sOverfullAt = -1;
    private static boolean sOverfull;
    /* Whether the apps' files, those on another volume among them, come to more than is used here. */
    private static synchronized boolean overfull() {
        long now = SystemClock.uptimeMillis();
        if (sOverfullAt >= 0 && now - sOverfullAt < MINUTE_MS) return sOverfull;
        long sum = 0;
        for (String p : packages()) {
            Use u = of(p);
            sum += u.code + u.data + u.cache;
        }
        sOverfull = sum > used();
        sOverfullAt = now;
        if (sOverfull) Log.i(TAG, "storage: the apps take " + sum + " bytes, more than the " + used() + " used here: the private files of those on another volume are left out");
        return sOverfull;
    }

    // ------------------------------------------------------------------------------------------------- the shared storage

    private static ExternalStorageStats sExternal;
    private static long sExternalAt;

    /** queryExternalStatsForUser's: the files of /sdcard by their kind; the apps' own parts of it are its app bytes. */
    public static synchronized ExternalStorageStats external() {
        long now = SystemClock.uptimeMillis();
        if (sExternal != null && now - sExternalAt < SCAN_FRESH_MS) return sExternal;
        long[] bytes = new long[7];
        HashSet<Long> seen = new HashSet<>();
        ArrayList<String> left = new ArrayList<>();
        ArrayList<MediaProvider.Entry> top = MediaProvider.list(MediaProvider.ROOT);
        if (top != null) for (MediaProvider.Entry e : top) {
            if (e.name.equals(".") || e.name.equals("..")) continue;
            String path = MediaProvider.ROOT + "/" + e.name;
            if (!e.dir) count(e, bytes);
            // (The apps' own parts are theirs: measured with each app, below.)
            else if (e.name.equalsIgnoreCase("Android")) continue;
            else if (Native.onOtherVolume(path)) left.add(e.name);
            else walk(path, bytes, seen, 0);
        }
        long files = 0, apps = 0, all = 0;
        for (long b : bytes) files += b;
        for (String p : packages()) {
            Use u = of(p);
            apps += u.shared;
            all += u.code + u.data + u.cache - (u.elsewhere ? u.privateCode + u.privateData + u.privateCache : 0);
        }
        long room = Math.max(0, used() - all);
        if (files > room) {
            // (A file is as long as it says, and may take less: a sparse or a compressed one; or a figure is a run old.)
            Log.i(TAG, "storage: the shared files come to " + files + " bytes, more than the " + room + " the apps leave of what is used: shown as that");
            double part = files == 0 ? 0 : (double) room / files;
            files = 0;
            for (int i = 0; i < bytes.length; i++) files += bytes[i] = (long) (bytes[i] * part);
        }
        ExternalStorageStats s = new ExternalStorageStats();
        s.audioBytes = bytes[MediaFiles.AUDIO];
        s.videoBytes = bytes[MediaFiles.VIDEO];
        s.imageBytes = bytes[MediaFiles.IMAGE];
        s.appBytes = apps;
        s.totalBytes = files + apps;
        Log.i(TAG, "storage: /sdcard has audio " + s.audioBytes + ", video " + s.videoBytes + ", images " + s.imageBytes + ", other files "
                + (files - s.audioBytes - s.videoBytes - s.imageBytes) + ", the apps' own " + apps + " bytes; counted in " + (SystemClock.uptimeMillis() - now) + " ms"
                + (left.isEmpty() ? "" : "; on another volume, not counted: " + left));
        sExternal = s;
        sExternalAt = SystemClock.uptimeMillis();
        return s;
    }

    private static void count(MediaProvider.Entry e, long[] bytes) { bytes[MediaFiles.mediaTypeOf(MediaFiles.mimeOf(e.name))] += e.size; }

    /* A folder reached by two paths (the Camera Roll, /sdcard/DCIM and in /sdcard/Pictures) is counted once, by its id. */
    private static void walk(String dir, long[] bytes, HashSet<Long> seen, int depth) {
        if (depth > 40) return;
        ArrayList<MediaProvider.Entry> l = MediaProvider.list(dir);
        if (l == null) return;
        for (MediaProvider.Entry e : l) if (e.name.equals(".") && e.id != 0 && !seen.add(e.id)) return;
        for (MediaProvider.Entry e : l) {
            if (e.name.equals(".") || e.name.equals("..")) continue;
            if (e.dir) walk(dir + "/" + e.name, bytes, seen, depth + 1);
            else count(e, bytes);
        }
    }

    // ------------------------------------------------------------------------------------------------- not yet measured

    private static final ArrayList<String> sToMeasure = new ArrayList<>();
    private static final HashSet<String> sAsked = new HashSet<>();
    private static boolean sWorking, sSaid;
    private static long sMinuteAt = -MINUTE_MS, sWaited;
    private static int sMeasured;

    /* An app that never measured itself, asked by Android's own Settings: its package started to do it, and waited for a while. */
    private static Use measured(String pkg, Use u) {
        if (!Native.platformApp() || pkg.equals(Native.packageName()) || PhoneApps.find(pkg) == null) return u;
        long until;
        synchronized (sToMeasure) {
            long now = SystemClock.uptimeMillis();
            if (now - sMinuteAt >= MINUTE_MS) { sMinuteAt = now; sWaited = 0; sMeasured = 0; sSaid = false; }
            if (!sAsked.contains(pkg)) {
                if (sMeasured >= MOST_MEASURED) return u;
                sMeasured++;
                sAsked.add(pkg);
                sToMeasure.add(pkg);
                if (!sWorking) {
                    sWorking = true;
                    new Thread(StorageUse::measureAsked, "megler-storage-use").start();
                }
            }
            until = now + (android.os.Looper.myLooper() == android.os.Looper.getMainLooper() ? 0 : Math.max(0, WAIT_MS - sWaited));
        }
        long from = SystemClock.uptimeMillis();
        while (SystemClock.uptimeMillis() < until) {
            synchronized (sToMeasure) { if (!sToMeasure.contains(pkg)) break; }
            SystemClock.sleep(200);
        }
        u = of(pkg);
        synchronized (sToMeasure) {
            sWaited += SystemClock.uptimeMillis() - from;
            if (u.measured != 0 || sSaid) return u;
            sSaid = true;
        }
        say("Some apps have not been measured yet: their data is being counted. Open this page again to see it.");
        return u;
    }
    private static void measureAsked() {
        for (;;) {
            String pkg;
            synchronized (sToMeasure) {
                if (sToMeasure.isEmpty()) { sWorking = false; return; }
                pkg = sToMeasure.get(0);
            }
            boolean done = started(pkg, () -> read(pkg).measured != 0);
            Log.i(TAG, "storage: " + pkg + (done ? " measured itself" : " was not measured: its data is not in the figures until it has run once"));
            forget(pkg);
            synchronized (sToMeasure) { sToMeasure.remove(pkg); }
        }
    }

    private interface Done { boolean yet(); }
    /* The app's package started out of sight for REQUEST until `done`, or it could not be. */
    private static boolean started(String pkg, Done done) {
        if (Native.backgroundApp(pkg, REQUEST, BG_START) == 0) return done.yet();
        long until = SystemClock.uptimeMillis() + MEASURE_MS;
        boolean ok = false;
        while (!(ok = done.yet()) && SystemClock.uptimeMillis() < until) {
            int state = Native.backgroundApp(pkg, REQUEST, BG_STATE);
            if (state == BG_FAILED || state == BG_NONE) {
                ok = done.yet();
                break;
            }
            SystemClock.sleep(200);
        }
        Native.backgroundApp(pkg, REQUEST, BG_END);
        return ok;
    }

    // ---------------------------------------------------------------------------------------------------------- clearing

    /**
     * Another app's cache, or its data, cleared, as Android's own Settings asks (PackageManager.deleteApplicationCacheFiles,
     * ActivityManager.clearApplicationUserData): asked of the app's next start, and its package started at once to do it; the
     * observer hears true once it is gone, and false when it waits for the next start still, which a line on the screen says.
     * False when it could not even be asked.
     */
    public static boolean clear(String pkg, boolean data, Object observer) {
        final boolean self = pkg != null && pkg.equals(Native.packageName());
        boolean asked = self ? data ? Native.askClearData() : Native.askClearCache()
                             : data ? Native.askClearDataOf(pkg) : Native.askClearCacheOf(pkg);
        final String what = data ? "data" : "cache";
        if (!asked) {
            Log.w(TAG, "platform: " + pkg + "'s " + what + " could not be asked to be cleared");
            PlatformInterfaces.tellRemoved(observer, pkg, false);
            return false;
        }
        new Thread(() -> {
            final int bit = data ? 2 : 1;
            Done gone = () -> (Native.storageAsked(pkg) & bit) == 0;
            boolean done;
            if (self) {
                if (!data) Native.settleStorage();
                done = gone.yet();
            } else {
                done = started(pkg, gone);
                // (An app that runs ends first, as Android stops one whose data goes, and its package is started again for it.)
                if (!done && data) {
                    SystemClock.sleep(3000);
                    done = started(pkg, gone);
                }
            }
            forget(pkg);
            Log.i(TAG, "platform: " + pkg + "'s " + what + (done ? " is cleared" : " is cleared when it next starts"));
            if (!done) say(data ? "The app's data is cleared the next time it starts." : "The app's cache is cleared the next time it starts.");
            PlatformInterfaces.tellRemoved(observer, pkg, done);
        }, "megler-storage-clear").start();
        return true;
    }

    private static void say(String text) {
        Log.i(TAG, "storage: said: " + text);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            android.content.Context c = android.app.ActivityThread.currentApplication();
            if (c != null) android.widget.Toast.makeText(c, text, android.widget.Toast.LENGTH_LONG).show();
        });
    }
}

// Megler: an APK an app wants installed, handed to Megler's installer (Native.installApk, megler.h's
// megler_system_host.install_apk), which asks the user and installs it as an app of the phone's own -- as Android hands
// it to its package installer.
//
// Two ways in, as on Android. An intent: ACTION_INSTALL_PACKAGE, or ACTION_VIEW of an APK (its type
// application/vnd.android.package-archive, or a name ending .apk, .apks, .xapk or .apkm) with no activity of its own named --
// what a file manager, a browser's download or an app store opens; a file:// URI is the file itself, a content:// one (an
// androidx FileProvider's) is copied out of its provider first, into a folder beside the sessions'. And a PackageInstaller
// session (android.content.pm.PackageInstaller): the files written into it, committed; one file is that APK, several are one
// app's base and splits -- what Google Play installs of an app built as a bundle. The session's folder is Megler's then, as it is
// (Native.installFolder, megler_system_host.install_folder): it is in the shared storage, and nothing of it is written again
// until the app's package reads it. Up to 0.1.0.971 several were made one .apks file here, that file was copied into the
// shared folder, unpacked by Megler and copied once more, some 15 s for 100 MB on a phone; a shell that takes no folder still
// has them so (Native.installApk), and unpacks the .apks as it does a bundle from the file manager (the splits for this
// phone's screen, languages and processor). The files go by the app's package name (<package>.apk, <package>.apks), not by the
// names the app wrote them under: Google Play's are "stream..<package>", which Megler's link refuses for its "..". The dex
// metadata Google Play writes beside an app's APKs (a .dm file: ART's profile) is nothing Megler's installer takes: it goes
// with the session.
//
// A committed session is told its outcome through its IntentSender as Android tells it, once there is one: STATUS_SUCCESS
// when the phone's apps (PhoneApps) have the app at the APK's version -- Google Play looks for that version as soon as it
// is told, and took a success told at once, while the user still had Megler's question before them, for a failed install
// ("installed version -1 is not equal to desired version") -- or what Megler wrote of it in the apps folder's installs/
// (Native.appInstall): the user's no (STATUS_FAILURE_ABORTED), an app that cannot run here (STATUS_FAILURE_INCOMPATIBLE),
// an install that failed (STATUS_FAILURE). Then the session is gone, its files too. ACTION_PACKAGE_ADDED (and
// ACTION_PACKAGE_REPLACED for an update) comes before, as on Android, from megler.PhoneApps, which has just seen the app.
//
// And an app uninstalled, as Android's package installer uninstalls one: PackageInstaller.uninstall (Google Play's
// Uninstall), or an intent, ACTION_DELETE or ACTION_UNINSTALL_PACKAGE of package:<name>. Megler is asked
// (Native.uninstallApp), and asks the user; the app is gone when the phone's apps no longer have it (ACTION_PACKAGE_REMOVED
// from megler.PhoneApps, then STATUS_SUCCESS), and the user's no is installs/<package>.uninstall.txt
// (STATUS_FAILURE_ABORTED). Google Play showed "Uninstalling..." for ever: the call did nothing. Google Play itself asks
// through PackageManager.deletePackage, with an IPackageDeleteObserver of its own (deleteObserved), which is told
// packageDeleted as Android tells it: DELETE_SUCCEEDED, DELETE_FAILED_ABORTED for the user's no.
//
// A session not yet committed outlives the process that made it, as Android's do (they are the system's, not the app's): its
// folder keeps what it is (RECORD), and the next run of the app has it again (restore) -- getMySessions lists it,
// getSessionInfo and openSession find it, its files written are there -- until it is committed or abandoned, or three days
// pass, as Android keeps one. The folders are in the app's part of the shared storage (Android/data/<package>/.megler-sessions;
// up to 0.1.0.971 in its data folder, where one left open is still found), not in its cache, which "Clear cache" empties:
// Android keeps an app's sessions apart from it. Google Play makes a session at the start of a download and goes on with it
// when it starts anew; Windows ended it while it was out of sight, and it found its session "closed", failed the install
// (status 5426, "No open Session ... was found") and with it TikTok Lite's feature module (issue #6).
//
// What a run leaves when its process ends before a session's outcome -- a committed session's files, a handed APK's copy, and
// the sessions earlier versions kept in the cache -- the next run removes at its start (sweep).
package megler;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public final class Installs {
    static final String APK_TYPE = "application/vnd.android.package-archive";
    private Installs() {}

    /** Whether `i` asks to uninstall an app (package:<name>), and no activity of the app's own is named for it. */
    public static boolean isUninstall(Intent i) {
        if (i == null || i.getComponent() != null || i.getData() == null || !"package".equals(i.getData().getScheme())) return false;
        return Intent.ACTION_DELETE.equals(i.getAction()) || "android.intent.action.UNINSTALL_PACKAGE".equals(i.getAction());
    }

    /** Whether `i` asks to install an APK, and no activity of the app's own is named for it. */
    public static boolean isInstall(Intent i) {
        if (i == null || i.getComponent() != null) return false;
        Uri u = i.getData();
        if (u == null || !("file".equals(u.getScheme()) || "content".equals(u.getScheme()))) return false;
        if ("android.intent.action.INSTALL_PACKAGE".equals(i.getAction())) return true;
        if (!Intent.ACTION_VIEW.equals(i.getAction())) return false;
        String type = i.getType();
        if (APK_TYPE.equals(type)) return true;
        return named(u.getPath());
    }

    /** Whether a file is an APK by its name, or a bundle of them: SAI's and bundletool's .apks, APKPure's .xapk, APKMirror's .apkm (which Android's types of files know nothing of). */
    static boolean named(String path) {
        String p = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
        return p.endsWith(".apk") || p.endsWith(".apks") || p.endsWith(".xapk") || p.endsWith(".apkm");
    }

    /*
     * The APKs an app has handed over that are still being copied for Megler's installer. On Android the system's installer has the
     * request from startActivity on, and reads the APK itself, whatever becomes of the app; here the app's own process copies it,
     * and one that ends its process at once took the copy along: Bilibili's updater asks and calls killProcess two milliseconds
     * later, and nothing was installed (issue #166). So such an end waits for them: Process.killProcess asks settle, and exit
     * runs it as a shutdown hook.
     */
    private static final Object sHandingLock = new Object();
    private static int sHanding;
    private static boolean sHooked;

    private static void handing(boolean begins) {
        synchronized (sHandingLock) {
            sHanding += begins ? 1 : -1;
            sHandingLock.notifyAll();
            if (!begins || sHooked) return;
            sHooked = true;
        }
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(Installs::settle, "Megler install settle"));
        } catch (IllegalStateException e) { /* (the process is ending already) */ }
    }

    /** The app's process is about to end: every APK it has handed over is with Megler's installer when this returns, or two minutes have passed. */
    public static void settle() {
        long until = android.os.SystemClock.uptimeMillis() + 120000;
        boolean interrupted = false;
        synchronized (sHandingLock) {
            if (sHanding == 0) return;
            android.util.Log.i("Megler", "install: the app ends its process: the APK it handed over is copied for Megler's installer first");
            for (long left; sHanding > 0 && (left = until - android.os.SystemClock.uptimeMillis()) > 0; ) {
                try { sHandingLock.wait(left); } catch (InterruptedException e) { interrupted = true; }
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    /** Hands the APK of an install intent to Megler, off the main thread when it is to be copied out of a provider. */
    public static void install(final Context from, Intent i) {
        final Uri u = i.getData();
        if ("file".equals(u.getScheme())) {
            String path = u.getPath();
            Native.installApk(path, new File(path).getName());
            return;
        }
        handing(true);
        new Thread(() -> {
            try { copyAndHand(from, u); } finally { handing(false); }
        }, "Megler install").start();
    }

    private static void copyAndHand(Context from, Uri u) {
        String name = nameOf(u);
        File dir = new File(sessions(from), HANDED + System.nanoTime());
        dir.mkdirs();
        File out = new File(dir, name);
        try (InputStream in = from.getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(out)) {
            if (in == null) throw new java.io.FileNotFoundException(u.toString());
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0;) o.write(buf, 0, n);
        } catch (Exception e) {
            android.util.Log.w("Megler", "install: " + u + " could not be read: " + e);
            deleteTree(dir);
            return;
        }
        // (Given by its path, the copy is still to be read when this returns: the next run's sweep takes it.)
        if (Native.installFolder(dir.getPath(), name)) deleteTree(dir);
        else Native.installApk(out.getPath(), name);
    }

    /** A file's name for a content:// URI: its last part, made an .apk's when it has no such ending. */
    private static String nameOf(Uri u) {
        String last = u.getLastPathSegment();
        if (last == null || last.isEmpty()) last = "app";
        last = last.replace('/', '_').replace('\\', '_');
        return named(last) ? last : last + ".apk";
    }

    // ---- PackageInstaller's sessions

    /*
     * Parts of Google's own Android that the Play Store brings to a phone by itself, while it is charged and on Wi-Fi, with nobody asking for them: the
     * verifier of developers, the one of contacts' keys, SafetyCore, and what augmented reality stands on. No app here has a use for them: the first three
     * are asked by Android's own package manager and Google's Messages, the last wants a phone its cameras were measured for. Each was downloaded, some ten
     * megabytes, and then Megler's installer came over the store the user was looking at, three times in a row (HP Elite x3, 2026-12-27). So the store
     * is told as it makes a session that this phone takes none of them, in the words Android has where installing is forbidden, and downloads nothing.
     * Another store, where somebody has picked one, gets its session.
     */
    private static final java.util.List<String> UNASKED = java.util.Arrays.asList("com.google.android.verifier", "com.google.android.contactkeys", "com.google.android.safetycore", "com.google.ar.core");
    /** Whether `store` would install `packageName` with nobody asking for it, and nobody here having a use for it. */
    public static boolean unasked(String store, String packageName) { return "com.android.vending".equals(store) && UNASKED.contains(packageName); }

    /** A session: its folder (sessions), the files written into it, what it was made for. */
    public static final class Session {
        final int id;
        final File dir;
        final String packageName;
        /** SessionParams.MODE_INHERIT_EXISTING: what the session holds is added to the APKs the app is installed with. */
        final boolean inherit;
        boolean committed;
        /** Whether the app asked for its preapproval (preapprove): Android takes one request a session. */
        boolean preapproval;
        /*
         * The names the app wrote its files under (openWrite), and the file each is in the folder: getNames gives the names
         * back as they were written, as Android's does. Play Store checks them against the artifacts it wrote
         * ("config.armeabi_v7a"), and its every install ended "Session doesn't contain resources of required artifacts"
         * (status 6573) while the folder's names, an .apk added, were given (package 554).
         */
        final java.util.LinkedHashMap<String, String> written = new java.util.LinkedHashMap<>();
        /** When it was made (System.currentTimeMillis), which a later run keeps it by. */
        long made;
        /*
         * How many of the app's Session objects have it open (openSession, not yet closed). A session is active, as Android's
         * SessionInfo.isActive says it, while one has it open or once it is committed, until its outcome: not when it is just
         * made. It said active for every session not committed, and the Lenovo App Store, which asks right after
         * createSession and goes on only with a session nobody has open yet, went no further (issue #59).
         */
        private int open;
        Session(int id, File dir, String packageName, boolean inherit) { this.id = id; this.dir = dir; this.packageName = packageName; this.inherit = inherit; }
        public int id() { return id; }
        public boolean inherit() { return inherit; }
        public String packageName() { return packageName; }
        public boolean committed() { return committed; }
        public synchronized boolean active() { return open > 0 || committed; }
        public synchronized void opened() { open++; }
        public synchronized void closed() { if (open > 0) open--; }
    }

    private static final java.util.HashMap<Integer, Session> sSessions = new java.util.HashMap<>();
    private static int sNext = 1;
    /** What a session is, kept in its folder while it is open: { package, inherit, made, written: [[name, file], ...] }. */
    private static final String RECORD = ".megler-session";
    /** How long an open session is kept with nobody committing or abandoning it: Android's three days (MAX_AGE_MILLIS). */
    private static final long MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000;
    private static boolean sRestored;

    public static int create(String packageName) { return create(packageName, false); }
    public static synchronized int create(String packageName, boolean inherit) {
        restore();
        Context app = AppRunner.application();
        if (app != null && unasked(app.getPackageName(), packageName)) {
            android.util.Log.i("Megler", "install: no session for " + packageName + ", which the Play Store brings by itself and no app here has a use for");
            throw new SecurityException("User restriction prevents installing");
        }
        int id = sNext++;
        File dir = new File(app != null ? sessions(app) : new File("/data/local/tmp"), "megler-session-" + id);
        deleteTree(dir);
        dir.mkdirs();
        Session s = new Session(id, dir, packageName, inherit);
        s.made = System.currentTimeMillis();
        sSessions.put(id, s);
        keep(s);
        android.util.Log.i("Megler", "install: session " + id + " made" + (packageName != null ? " for " + packageName : "") + (inherit ? ", to add to the APKs it is installed with" : ""));
        return id;
    }

    public static synchronized Session session(int id) { restore(); return sSessions.get(id); }

    public static synchronized java.util.List<Integer> ids() { restore(); return new java.util.ArrayList<>(sSessions.keySet()); }

    /** The session's record written whole, as it is now (RECORD); a committed one has none. */
    private static void keep(Session s) {
        try {
            org.json.JSONObject o = new org.json.JSONObject().put("inherit", s.inherit).put("made", s.made);
            if (s.packageName != null) o.put("package", s.packageName);
            org.json.JSONArray w = new org.json.JSONArray();
            synchronized (s.written) {
                for (java.util.Map.Entry<String, String> e : s.written.entrySet()) w.put(new org.json.JSONArray().put(e.getKey()).put(e.getValue()));
            }
            o.put("written", w);
            File tmp = new File(s.dir, RECORD + ".new"), record = new File(s.dir, RECORD);
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
            if (!tmp.renameTo(record)) {
                record.delete();
                if (!tmp.renameTo(record)) tmp.delete();
            }
        } catch (org.json.JSONException | java.io.IOException e) {
            android.util.Log.w("Megler", "install: session " + s.id + " could not be kept for a later run: " + e);
        }
    }

    /** A folder with the copy of one APK an install intent handed over from a provider: its name, and a number. */
    private static final String HANDED = "megler-install-";

    /**
     * The folder of the app's sessions (megler-session-<id>, and <id>.apks, a bundle made of one's files) and of the copies install
     * intents hand over: in its own part of the shared storage, where Megler can take a folder as it is. What is moved keeps the
     * rights it was made with, and Megler cannot read what an app's package made in its data folder.
     */
    private static File sessions(Context app) {
        File dir = new File(Native.externalDir(), "Android/data/" + app.getPackageName() + "/.megler-sessions");
        if (dir.isDirectory() || dir.mkdirs()) return dir;
        dir = sessionsBefore(app);
        dir.mkdirs();
        return dir;
    }

    /** Where versions up to 0.1.0.971 kept them: the app's data folder. */
    private static File sessionsBefore(Context app) { return new File(app.getDataDir(), ".megler-sessions"); }

    /** What is in the folders of the app's sessions, and in `more`, by the start of its name. */
    private static java.util.Set<File> kept(Context app, String prefix, File... more) {
        java.util.LinkedHashSet<File> found = new java.util.LinkedHashSet<>();
        java.util.ArrayList<File> places = new java.util.ArrayList<>(java.util.Arrays.asList(sessions(app), sessionsBefore(app)));
        places.addAll(java.util.Arrays.asList(more));
        for (File place : places) {
            File[] here = place.listFiles((d, n) -> n.startsWith(prefix));
            if (here != null) found.addAll(java.util.Arrays.asList(here));
        }
        return found;
    }

    /**
     * The open sessions earlier runs of the app made, found again once (RECORD), as Android has an app's sessions after its
     * process ended; the next session's id after every folder there. Called with the class's lock held.
     */
    private static void restore() {
        if (sRestored) return;
        Context app = AppRunner.application();
        if (app == null) return;
        sRestored = true;
        StringBuilder found = new StringBuilder();
        for (File dir : kept(app, "megler-session-")) {
            int id;
            try { id = Integer.parseInt(dir.getName().substring("megler-session-".length())); } catch (NumberFormatException e) { continue; }
            sNext = Math.max(sNext, id + 1);
            File record = new File(dir, RECORD);
            if (sSessions.containsKey(id) || !record.isFile()) continue;
            try {
                byte[] bytes = java.nio.file.Files.readAllBytes(record.toPath());
                org.json.JSONObject o = new org.json.JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                long made = o.optLong("made");
                if (System.currentTimeMillis() - made > MAX_AGE_MS) continue;
                if (unasked(app.getPackageName(), o.optString("package", null))) { deleteTree(dir); continue; }
                Session s = new Session(id, dir, o.has("package") ? o.getString("package") : null, o.optBoolean("inherit"));
                s.made = made;
                org.json.JSONArray w = o.optJSONArray("written");
                if (w != null) for (int i = 0; i < w.length(); i++) {
                    String file = w.getJSONArray(i).getString(1);
                    if (safeSessionFile(file)) s.written.put(w.getJSONArray(i).getString(0), file);
                }
                sSessions.put(id, s);
                found.append(found.length() > 0 ? ", " : "").append(id).append(s.packageName != null ? " for " + s.packageName : "");
            } catch (org.json.JSONException | java.io.IOException e) {
                android.util.Log.w("Megler", "install: session " + id + " of an earlier run could not be read: " + e);
            }
        }
        if (found.length() > 0) android.util.Log.i("Megler", "install: open sessions of an earlier run found again, as Android keeps them: " + found);
    }

    public static OutputStream openWrite(int id, String name) throws java.io.IOException {
        Session s = session(id);
        if (s == null) throw new SecurityException("no session " + id);
        String file = name.replace('/', '_').replace('\\', '_');
        String lower = file.toLowerCase(java.util.Locale.ROOT);
        if (!lower.endsWith(".apk") && !lower.endsWith(".dm")) file += ".apk";
        FileOutputStream out;
        String was;
        synchronized (s) {
            if (s.committed) throw new IllegalStateException("session " + id + " is already committed");
            out = new FileOutputStream(new File(s.dir, file));
            synchronized (s.written) { was = s.written.put(name, file); }
        }
        if (!file.equals(was)) keep(s);
        return out;
    }

    public static String[] names(int id) {
        Session s = session(id);
        if (s == null) return new String[0];
        synchronized (s.written) {
            if (!s.written.isEmpty()) return s.written.keySet().toArray(new String[0]);
        }
        String[] list = s.dir.list();
        if (list == null) return new String[0];
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        for (String n : list) if (!RECORD.equals(n) && !(RECORD + ".new").equals(n)) out.add(n);
        return out.toArray(new String[0]);
    }

    /* A file of a session is a plain name in its folder: never the internal record, nor a path out of the folder. */
    private static boolean safeSessionFile(String file) {
        return file != null && !file.isEmpty() && !file.equals(".") && !file.equals("..")
            && file.indexOf('/') < 0 && file.indexOf('\\') < 0 && file.indexOf(':') < 0
            && !RECORD.equals(file) && !(RECORD + ".new").equals(file);
    }

    /** A file the app wrote into the session, by the name it wrote it under (Session.openRead); null when there is none. */
    public static java.io.InputStream openRead(int id, String name) throws java.io.IOException {
        Session s = session(id);
        if (s == null || name == null) return null;
        String file;
        synchronized (s.written) { file = s.written.get(name); }
        if (file == null) {
            if (RECORD.equals(name) || (RECORD + ".new").equals(name)) return null;
            file = name.replace('/', '_').replace('\\', '_');
        }
        if (!safeSessionFile(file)) return null;
        File f = new File(s.dir, file);
        return f.isFile() ? new java.io.FileInputStream(f) : null;
    }

    /** The session's files to Megler: one APK, or the folder of one app's; then, once it has an outcome, that to `status`. */
    public static void commit(int id, android.content.IntentSender status) {
        Session s = session(id);
        if (s == null) return;
        synchronized (s) {
            if (s.committed) return;
            s.committed = true;
        }
        try { commitSession(s, status); }
        catch (RuntimeException | Error t) {
            android.util.Log.e("Megler", "install: session " + id + " could not be committed", t);
            try { finish(s, status, s.packageName, 1 /* STATUS_FAILURE */, "Megler could not take it: " + t.getMessage()); } catch (Throwable ignored) { }
            if (t instanceof Error) throw (Error) t;
        }
    }
    private static void commitSession(Session s, android.content.IntentSender status) {
        int id = s.id;
        // (no longer one to find again: what comes of it is this run's, and what it leaves the sweep's)
        new File(s.dir, RECORD).delete();
        File[] files = s.dir.listFiles((d, n) -> n.toLowerCase(java.util.Locale.ROOT).endsWith(".apk"));
        if (files == null) files = new File[0];
        /* (Any of them where none is named so: a split has its app's package and version too.) */
        File base = files.length > 0 ? files[0] : null;
        for (File f : files) if (f.getName().equalsIgnoreCase("base.apk")) base = f;
        android.content.pm.PackageInfo apk = base != null ? ArchiveInfo.read(base.getPath()) : null;
        String pkg = s.packageName != null ? s.packageName : apk != null ? apk.packageName : null;
        if (s.packageName != null && apk != null && !s.packageName.equals(apk.packageName)) {
            android.util.Log.w("Megler", "install: session " + id + " is for " + s.packageName + ", but its APK is " + apk.packageName + ": refused");
            finish(s, status, s.packageName, 4 /* STATUS_FAILURE_INVALID */, "the APK is " + apk.packageName + ", not " + s.packageName);
            return;
        }
        // A phone maker's list of apps to install at setup (Play Store's restore of "android.autoinstalls.config.google.nexus"):
        // nothing an app on this phone needs, and the user is not asked about it; Play Store goes on without it.
        if (pkg != null && pkg.startsWith("android.autoinstalls.config.")) {
            android.util.Log.i("Megler", "install: session " + id + " for " + pkg + ", a phone maker's list of apps for setup, not installed");
            finish(s, status, pkg, 3 /* STATUS_FAILURE_ABORTED */, "not for this phone");
            return;
        }
        // A session that inherits the installed APKs and holds splits alone: they are added to the app's splits where it is
        // installed, as Android's installer does (Play Store adds an app's on-demand feature modules so). One that holds a
        // base too replaces the app, and goes Megler's way as a whole.
        if (s.inherit && pkg != null && files.length > 0 && addSplits(s, status, pkg, files)) return;
        long want = apk != null ? apk.versionCode & 0xffffffffL : -1;
        String name = (pkg != null ? pkg : "app") + (files.length > 1 ? ".apks" : ".apk");
        // what there is before Megler has it: the app at its version, if the phone has it, and what Megler last told of the name
        PhoneApps.App had = PhoneApps.find(pkg);
        long hadVersion = had != null ? had.versionCode : -1;
        String told = outcome(name);
        // The folder as it is, which is Megler's from here on; else its one APK, or a bundle made of several.
        boolean whole = files.length > 0 && Native.installFolder(s.dir.getPath(), name);
        boolean handed = whole || files.length == 1 && Native.installApk(files[0].getPath(), name);
        if (!handed && files.length > 1) {
            File bundle = new File(s.dir.getParentFile(), s.dir.getName() + ".apks");
            try {
                bundle(files, bundle);
                handed = Native.installApk(bundle.getPath(), name);
            } catch (java.io.IOException e) {
                android.util.Log.w("Megler", "install: session " + id + "'s files could not be put in one bundle: " + e);
                bundle.delete();
            }
        }
        android.util.Log.i("Megler", "install: session " + id + " committed, " + files.length + " file(s) as " + name + ": "
            + (handed ? "Megler has it" + (whole ? " as it was written" : "") + (want >= 0 ? ", version " + want + " awaited" : "") : "Megler could not take it"));
        if (!handed) {
            finish(s, status, pkg, 1 /* STATUS_FAILURE */, "Megler could not take it");
            return;
        }
        new Thread(() -> await(s, status, pkg, name, want, hadVersion, told), "Megler install " + id).start();
    }

    /*
     * Android 14's preapproval of a session (Session.requestUserPreapproval): the app asks, before it downloads, whether the
     * user lets it install the app it names, and is told through `status` -- STATUS_SUCCESS with EXTRA_PRE_APPROVAL, as Android
     * tells it once the user has said yes. Here the user is asked when the session's files are committed, by Megler's
     * installer, as for every session, so the preapproval is given at once; asked twice, it is refused, as Android refuses
     * it (IllegalStateException). Uptodown asks before each download, and went no further while nothing answered.
     */
    public static void preapprove(int id, String pkg, android.content.IntentSender status) {
        Session s = session(id);
        if (s == null) throw new SecurityException("Session " + id + " is not there");
        synchronized (s) {
            if (s.committed || s.preapproval) throw new IllegalStateException("Session " + id + " has already been preapproved or committed");
            s.preapproval = true;
        }
        String name = s.packageName != null ? s.packageName : pkg;
        android.util.Log.i("Megler", "install: session " + id + " preapproved" + (name != null ? " for " + name : "") + ": the user is asked when it is committed");
        if (status == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            Intent result = new Intent();
            result.putExtra("android.content.pm.extra.SESSION_ID", id);
            result.putExtra("android.content.pm.extra.STATUS", 0 /* STATUS_SUCCESS */);
            result.putExtra("android.content.pm.extra.PRE_APPROVAL", true);
            if (name != null) result.putExtra("android.content.pm.extra.PACKAGE_NAME", name);
            try {
                status.sendIntent(AppRunner.application(), 0, result, null, null);
            } catch (Exception e) {
                android.util.Log.w("Megler", "install: a status could not be sent: " + e);
            }
        });
    }

    /* How long a session waits for its outcome: the user's yes in Megler, then the install of an app of the phone's own. */
    private static final long AWAIT_MS = 30 * 60 * 1000L;

    /* Waits for the session's outcome (as the header tells), and tells it. */
    private static void await(Session s, android.content.IntentSender status, String pkg, String name, long want, long hadVersion, String told) {
        long until = android.os.SystemClock.uptimeMillis() + AWAIT_MS;
        while (android.os.SystemClock.uptimeMillis() < until) {
            PhoneApps.App a = PhoneApps.find(pkg);
            if (a != null && (want >= 0 ? (a.versionCode & 0xffffffffL) == want : a.versionCode != hadVersion)) {
                finish(s, status, pkg, 0 /* STATUS_SUCCESS */, "Megler installed it");
                return;
            }
            String now = outcome(name);
            if (now != null && !now.equals(told)) {
                // "<when>\t<what>\t<why>"
                String[] f = now.trim().split("\t", 3);
                String what = f.length > 1 ? f[1] : "failed", why = f.length > 2 ? f[2] : what;
                int code = "declined".equals(what) ? 3 /* STATUS_FAILURE_ABORTED */ : "incompatible".equals(what) ? 7 /* STATUS_FAILURE_INCOMPATIBLE */ : 1;
                finish(s, status, pkg, code, why);
                return;
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
        }
        finish(s, status, pkg, 1 /* STATUS_FAILURE */, "Megler did not install it in " + AWAIT_MS / 60000 + " minutes");
    }

    /** The app `pkg` uninstalled by Megler, once the user says yes; then its outcome to `status` (null: to no one). */
    public static void uninstall(String pkg, android.content.IntentSender status) {
        uninstall(pkg, (code, message) -> tell(status, -1, pkg, code, message));
    }

    /** What an uninstall ended with: a PackageInstaller status (STATUS_SUCCESS, STATUS_FAILURE_ABORTED, STATUS_FAILURE). */
    public interface Uninstalled { void done(int status, String message); }

    /**
     * The app `pkg` uninstalled for PackageManager.deletePackage: `observer`, an IPackageDeleteObserver (the app's own
     * Stub; the platform's interface here has no methods), is told packageDeleted(pkg, returnCode) on the main thread.
     */
    public static void deleteObserved(String pkg, Object observer) {
        uninstall(pkg, (code, message) -> new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (observer == null) return;
            int returnCode = code == 0 ? 1 /* DELETE_SUCCEEDED */ : code == 3 ? -5 /* DELETE_FAILED_ABORTED */ : -1 /* DELETE_FAILED_INTERNAL_ERROR */;
            try {
                observer.getClass().getMethod("packageDeleted", String.class, int.class).invoke(observer, pkg, returnCode);
            } catch (ReflectiveOperationException e) {
                android.util.Log.w("Megler", "uninstall: " + pkg + "'s observer could not be told: " + e);
            }
        }));
    }

    /** The app `pkg` uninstalled by Megler, once the user says yes; then its outcome to `done`. */
    public static void uninstall(String pkg, Uninstalled done) {
        if (pkg == null || PhoneApps.find(pkg) == null) {
            android.util.Log.i("Megler", "uninstall: " + pkg + " is not one of the phone's apps");
            done.done(1 /* STATUS_FAILURE */, "Not installed");
            return;
        }
        String name = pkg + ".uninstall";
        String told = outcome(name);
        if (!Native.uninstallApp(pkg)) {
            done.done(1 /* STATUS_FAILURE */, "Megler could not be asked");
            return;
        }
        android.util.Log.i("Megler", "uninstall: " + pkg + " asked of Megler");
        new Thread(() -> {
            long until = android.os.SystemClock.uptimeMillis() + AWAIT_MS;
            while (android.os.SystemClock.uptimeMillis() < until) {
                if (PhoneApps.find(pkg) == null) {
                    android.util.Log.i("Megler", "uninstall: " + pkg + " is gone");
                    done.done(0 /* STATUS_SUCCESS */, "Megler uninstalled it");
                    return;
                }
                String now = outcome(name);
                if (now != null && !now.equals(told)) {
                    String[] f = now.trim().split("\t", 3);
                    String what = f.length > 1 ? f[1] : "failed", why = f.length > 2 ? f[2] : what;
                    android.util.Log.i("Megler", "uninstall: " + pkg + " not uninstalled: " + why);
                    done.done("declined".equals(what) ? 3 /* STATUS_FAILURE_ABORTED */ : 1, why);
                    return;
                }
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    break;
                }
            }
            done.done(1 /* STATUS_FAILURE */, "Megler did not uninstall it in " + AWAIT_MS / 60000 + " minutes");
        }, "Megler uninstall " + pkg).start();
    }

    /* What Megler last wrote of the APK by that name, or null. */
    private static String outcome(String name) {
        byte[] b = Native.appInstall(name);
        return b != null ? new String(b, java.nio.charset.StandardCharsets.UTF_8) : null;
    }

    /**
     * The splits of a session that inherits the installed APKs, added to the app (Native.addSplit: this app or another the
     * phone has). False, and nothing added, when a file is no split of the app -- a base, a session to be installed as a
     * whole; else the session ends here, well or with the installer's STATUS_FAILURE_INVALID for a split that could not be
     * added (one of another version than the app's, as Android refuses it).
     */
    private static boolean addSplits(Session s, android.content.IntentSender status, String pkg, File[] files) {
        StringBuilder names = new StringBuilder();
        // looked at first, all of them; then added
        for (int pass = 0; pass < 2; pass++) for (File f : files) {
            String name = Native.addSplit(pkg, f.getPath(), pass == 1);
            if (name == null && pass == 0) return false;
            if (name == null || name.isEmpty()) {
                finish(s, status, pkg, 4 /* STATUS_FAILURE_INVALID */, f.getName() + " is a split that could not be added to the " + pkg + " the phone has"
                                                                        + (names.length() > 0 ? " (added before it: " + names + ")" : ""));
                return true;
            }
            if (pass == 1) names.append(names.length() > 0 ? ", " : "").append(name);
        }
        finish(s, status, pkg, 0, (files.length == 1 ? "the split " : "the splits ") + names + " added to " + pkg + ", which has " + (files.length == 1 ? "it" : "them") + " from its next start");
        return true;
    }

    /* The session's outcome to its IntentSender, on the main thread; the session and its files gone. */
    private static void finish(Session s, android.content.IntentSender status, String pkg, int code, String message) {
        synchronized (Installs.class) { sSessions.remove(s.id); }
        deleteTree(s.dir);
        new File(s.dir.getParentFile(), s.dir.getName() + ".apks").delete();
        android.util.Log.i("Megler", "install: session " + s.id + (code == 0 ? " installed: " : " not installed (status " + code + "): ") + message);
        tell(status, s.id, pkg, code, message);
    }

    /* A status to its IntentSender, on the main thread, as Android's package installer sends one (a session's id when it is one). */
    private static void tell(android.content.IntentSender status, int session, String pkg, int code, String message) {
        if (status == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            Intent result = new Intent();
            if (session >= 0) result.putExtra("android.content.pm.extra.SESSION_ID", session);
            result.putExtra("android.content.pm.extra.STATUS", code);
            result.putExtra("android.content.pm.extra.STATUS_MESSAGE", message);
            if (pkg != null) result.putExtra("android.content.pm.extra.PACKAGE_NAME", pkg);
            try {
                status.sendIntent(AppRunner.application(), 0, result, null, null);
            } catch (Exception e) {
                android.util.Log.w("Megler", "install: a status could not be sent: " + e);
            }
        });
    }

    /* The APKs into one .apks file: a ZIP of them, each stored as it is (an APK is compressed inside already). */
    private static void bundle(File[] files, File into) throws java.io.IOException {
        byte[] chunk = new byte[1 << 16];
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(into), 1 << 16))) {
            for (File f : files) {
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                try (InputStream in = new java.io.FileInputStream(f)) {
                    for (int n; (n = in.read(chunk)) > 0; ) crc.update(chunk, 0, n);
                }
                java.util.zip.ZipEntry e = new java.util.zip.ZipEntry(f.getName());
                e.setMethod(java.util.zip.ZipEntry.STORED);
                e.setSize(f.length());
                e.setCompressedSize(f.length());
                e.setCrc(crc.getValue());
                zip.putNextEntry(e);
                try (InputStream in = new java.io.FileInputStream(f)) {
                    for (int n; (n = in.read(chunk)) > 0; ) zip.write(chunk, 0, n);
                }
                zip.closeEntry();
            }
        }
    }

    public static synchronized void abandon(int id) {
        Session s = sSessions.remove(id);
        if (s != null && !s.committed) deleteTree(s.dir);
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static long sizeOf(File f) {
        File[] kids = f.listFiles();
        if (kids == null) return f.length();
        long n = 0;
        for (File k : kids) n += sizeOf(k);
        return n;
    }

    /*
     * What earlier runs of the app left, removed once at its start, off the main thread: a committed session's folder and its
     * bundle (megler-session-<id>, .apks), which stay when the process ends before the session has its outcome -- Update All
     * closes the app, the user leaves it --, a session kept longer than Android keeps one, the sessions earlier versions kept
     * in the cache, and the copies of APKs install intents handed over (HANDED; in the cache's megler-install before). Play
     * Store kept a Gmail update's session so, 228 MB of a Lumia 650's last 600 (package 663). An open session is not left over
     * (restore), and what this run has made since its start is newer than that, and stays.
     */
    public static void sweep(final Context app) {
        final long started = System.currentTimeMillis();
        Thread t = new Thread(() -> {
            File cache = app.getCacheDir();
            if (cache == null) return;
            // (the open sessions found again first: they are not left over)
            synchronized (Installs.class) { restore(); }
            long freed = 0;
            int count = 0;
            for (File f : kept(app, "megler-session-", cache)) {
                if (f.lastModified() >= started) continue;
                String id = f.getName().substring("megler-session-".length());
                if (id.endsWith(".apks")) id = id.substring(0, id.length() - 5);
                try {
                    synchronized (Installs.class) {
                        Session s = sSessions.get(Integer.parseInt(id));
                        if (s != null && s.dir.equals(f)) continue;
                    }
                } catch (NumberFormatException e) {
                    continue;
                }
                freed += sizeOf(f);
                deleteTree(f);
                count++;
            }
            java.util.Set<File> handed = kept(app, HANDED);
            File[] before = new File(cache, "megler-install").listFiles();
            if (before != null) handed.addAll(java.util.Arrays.asList(before));
            for (File f : handed) {
                if (f.lastModified() >= started) continue;
                freed += sizeOf(f);
                deleteTree(f);
                count++;
            }
            if (count > 0)
                android.util.Log.i("Megler", "install: what " + count + " installs of earlier runs left removed, " + (freed >> 20) + " MB");
        }, "Megler install sweep");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }
}

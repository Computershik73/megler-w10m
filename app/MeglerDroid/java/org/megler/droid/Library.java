package org.megler.droid;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;

/**
 * The apps Megler has on this phone, in the shell's own folder (files/):
 *
 *   apps/<package>/base.apk     the app; splits/ its split APKs where it came as a bundle (.apks, .xapk, .apkm)
 *   apps/<package>/report.json  what the core read of it (megler_apk_report); icon.png its icon
 *   apps/<package>/data/        the core's data folder for it: the app's own files, flags/, props.txt
 *   apps/<package>/profile.json its own settings (Profile); profiles/default.json everyone's
 *   apps/<package>/megler.log   the last run's log
 *   root/                       the Android root Java apps run on (libcore, the framework, fonts, ICU), installed from a
 *                               root pack (tools/build-android-root.sh)
 *   launcher/                   apps.txt and the icons, for an app that lists the others (megler_run_config.apps_dir)
 *
 * Each app runs in a process of its own, one of {@link #SLOTS} (PlayerActivity's :app0 ...), chosen when it starts.
 */
final class Library {
    static final int SLOTS = 4;

    final Context context;
    final File files;

    Library(Context context) {
        this.context = context.getApplicationContext();
        this.files = context.getFilesDir();
    }

    File appDir(String pkg) { return new File(files, "apps/" + pkg); }
    File rootDir() { return new File(files, "root"); }
    File launcherDir() { return new File(files, "launcher"); }

    /** Whether Java apps can run: the root has the framework. */
    boolean hasRoot() { return new File(rootDir(), "framework").isDirectory(); }

    /** The core in this process, for reading APKs (the library's own process runs no app). */
    boolean core() {
        if (!Native.load(context)) return false;
        File data = new File(files, "library");
        data.mkdirs();
        Native.init(data.getPath(), context.getApplicationInfo().nativeLibraryDir, storageDir().getPath(),
                    new File(data, "megler.log").getPath(), Build.VERSION.SDK_INT);
        return true; // (The APK functions work even where Android code cannot run.)
    }

    /** The apps' shared storage, their /sdcard: on the phone's own shared storage where it has one. */
    File storageDir() {
        File ext = context.getExternalFilesDir(null);
        File f = ext != null ? new File(ext, "storage") : new File(files, "storage");
        f.mkdirs();
        return f;
    }

    // ------------------------------------------------------------- apps

    static final class App {
        final String pkg, label, versionName, activity, reason, engine;
        final long versionCode;
        final int minSdk, targetSdk;
        final boolean runnable;
        final File dir;

        App(File dir, JSONObject r) {
            this.dir = dir;
            pkg = r.optString("package", dir.getName());
            label = r.optString("label", pkg);
            versionName = r.optString("versionName", "");
            versionCode = r.optLong("versionCode", 0);
            activity = r.optString("activity", "");
            minSdk = r.optInt("minSdk", 0);
            targetSdk = r.optInt("targetSdk", 0);
            runnable = r.optBoolean("runnable", true);
            reason = r.optString("reason", "");
            engine = r.optString("engine", "");
        }

        File apk() { return new File(dir, "base.apk"); }
        File splits() { return new File(dir, "splits"); }
        boolean hasSplits() {
            String[] s = splits().list();
            return s != null && s.length > 0;
        }
        File icon() { return new File(dir, "icon.png"); }
        File data() { return new File(dir, "data"); }
        File log() { return new File(dir, "megler.log"); }
    }

    List<App> apps() {
        List<App> out = new ArrayList<App>();
        File[] dirs = new File(files, "apps").listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                File r = new File(d, "report.json");
                if (r.isFile() && new File(d, "base.apk").isFile()) out.add(new App(d, Files.readJson(r)));
            }
        }
        Collections.sort(out, new Comparator<App>() {
            @Override public int compare(App a, App b) { return a.label.compareToIgnoreCase(b.label); }
        });
        return out;
    }

    App app(String pkg) {
        File d = appDir(pkg);
        File r = new File(d, "report.json");
        return r.isFile() ? new App(d, Files.readJson(r)) : null;
    }

    Bitmap icon(App a) {
        return a.icon().isFile() ? BitmapFactory.decodeFile(a.icon().getPath()) : null;
    }

    /**
     * Installs what `uri` is -- an APK, or a bundle of split APKs (.apks, .xapk, .apkm) -- and returns its package, or
     * throws with why not. Long: not on the UI thread.
     */
    String install(Uri uri, String name) throws IOException {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("the file cannot be opened");
        File incoming = new File(context.getCacheDir(), "incoming");
        try {
            Files.copyTo(in, incoming);
        } finally {
            in.close();
        }
        try {
            return installFile(incoming, name);
        } finally {
            incoming.delete();
        }
    }

    String installFile(File file, String name) throws IOException {
        if (!core()) throw new IOException("Megler's core did not load: " + Native.loadError());
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean bundle = lower.endsWith(".apks") || lower.endsWith(".xapk") || lower.endsWith(".apkm") || isBundle(file);
        File staging = new File(files, "apps/.staging");
        Files.deleteTree(staging);
        staging.mkdirs();
        File apk = new File(staging, "base.apk");
        File splits = new File(staging, "splits");
        if (bundle) {
            int dpi = context.getResources().getDisplayMetrics().densityDpi;
            String lang = Locale.getDefault().getLanguage();
            JSONObject r = json(Native.bundleUnpack(file.getPath(), apk.getPath(), splits.getPath(), dpi, "en".equals(lang) ? "en" : "en," + lang));
            if (!r.optBoolean("ok")) throw new IOException(r.optString("error", "the bundle cannot be unpacked"));
        } else {
            InputStream in = new FileInputStream(file);
            try {
                Files.copyTo(in, apk);
            } finally {
                in.close();
            }
        }
        JSONObject report = json(Native.apkReport(apk.getPath(), splits.isDirectory() ? splits.getPath() : null));
        if (!report.optBoolean("ok")) throw new IOException(report.optString("error", "this is not an APK Megler can read"));
        String pkg = report.optString("package");
        if (pkg.length() == 0 || pkg.indexOf('/') >= 0 || pkg.startsWith(".")) throw new IOException("the APK names no package");
        byte[] icon = Native.apkIcon(apk.getPath(), splits.isDirectory() ? splits.getPath() : null);
        if (icon != null) Files.writeBytes(new File(staging, "icon.png"), icon);
        Files.writeText(new File(staging, "report.json"), report.toString());
        // The new version in place of the old: the app's code and splits replaced, its data and profile kept.
        File dir = appDir(pkg);
        dir.mkdirs();
        new File(dir, "base.apk").delete();
        Files.deleteTree(new File(dir, "splits"));
        for (String n : new String[] { "base.apk", "splits", "icon.png", "report.json" }) {
            File from = new File(staging, n);
            if (from.exists() && !from.renameTo(new File(dir, n))) throw new IOException("cannot move " + n + " into place");
        }
        Files.deleteTree(staging);
        writeLauncher();
        return pkg;
    }

    /** A ZIP of APKs rather than an APK: it has no AndroidManifest.xml of its own, and .apk files. */
    private static boolean isBundle(File f) {
        try {
            ZipFile z = new ZipFile(f);
            try {
                if (z.getEntry("AndroidManifest.xml") != null) return false;
                return z.getEntry("base.apk") != null || z.getEntry("manifest.json") != null || z.getEntry("info.json") != null;
            } finally {
                z.close();
            }
        } catch (IOException e) {
            return false;
        }
    }

    void remove(String pkg) {
        Files.deleteTree(appDir(pkg));
        writeLauncher();
    }

    /** Clears an app's own files, keeping the app and its profile. */
    void clearData(String pkg) { Files.deleteTree(new File(appDir(pkg), "data")); }

    /** apps.txt and the icons, for an app that lists the others (megler_run_config.apps_dir). */
    void writeLauncher() {
        File dir = launcherDir();
        dir.mkdirs();
        StringBuilder b = new StringBuilder();
        for (App a : apps()) {
            b.append(a.pkg).append('\t').append(a.activity).append('\t').append(a.label.replace('\t', ' ')).append('\t')
             .append(a.versionName.replace('\t', ' ')).append('\t').append(a.versionCode).append('\n');
            File icon = a.icon();
            if (icon.isFile()) {
                try {
                    InputStream in = new FileInputStream(icon);
                    try { Files.copyTo(in, new File(dir, a.pkg + ".png")); } finally { in.close(); }
                } catch (IOException ignored) {
                }
            }
        }
        try {
            Files.writeText(new File(dir, "apps.txt"), b.toString());
        } catch (IOException ignored) {
        }
    }

    /** Installs the Android root out of a root pack (a ZIP of root/: tools/build-android-root.sh). Long. */
    int installRoot(Uri uri) throws IOException {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("the file cannot be opened");
        File staging = new File(files, "root.new");
        Files.deleteTree(staging);
        int n;
        try {
            n = Files.unzip(in, staging);
        } finally {
            in.close();
        }
        // A pack may hold the root itself or a folder with it.
        File top = staging;
        if (!new File(top, "framework").isDirectory()) {
            File[] kids = staging.listFiles();
            if (kids != null && kids.length == 1 && new File(kids[0], "framework").isDirectory()) top = kids[0];
        }
        if (!new File(top, "framework").isDirectory()) {
            Files.deleteTree(staging);
            throw new IOException("this is not a root pack: it has no framework/");
        }
        Files.deleteTree(rootDir());
        if (!top.renameTo(rootDir())) throw new IOException("cannot move the root into place");
        Files.deleteTree(staging);
        return n;
    }

    // ------------------------------------------------------------ slots

    /**
     * The process slot an app runs in: the one it runs in already; else a slot with nothing running, the one used longest
     * ago; else the slot started longest ago, whose app is ended for this one (a process of this app's own may be killed).
     */
    int slotFor(String pkg) {
        int[] pids = new int[SLOTS];
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        String base = context.getPackageName() + ":app";
        if (procs != null) {
            for (ActivityManager.RunningAppProcessInfo p : procs) {
                if (!p.processName.startsWith(base)) continue;
                try {
                    int slot = Integer.parseInt(p.processName.substring(base.length()));
                    if (slot >= 0 && slot < SLOTS) pids[slot] = p.pid;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        File slots = new File(files, "slots");
        slots.mkdirs();
        for (int i = 0; i < SLOTS; i++) {
            if (pids[i] != 0 && pkg.equals(Files.readText(new File(slots, String.valueOf(i))).trim())) return i;
        }
        int free = -1, oldest = 0;
        for (int i = 0; i < SLOTS; i++) {
            long when = new File(slots, String.valueOf(i)).lastModified();
            if (pids[i] == 0 && (free < 0 || when < new File(slots, String.valueOf(free)).lastModified())) free = i;
            if (when < new File(slots, String.valueOf(oldest)).lastModified()) oldest = i;
        }
        int slot = free;
        if (slot < 0) {
            slot = oldest;
            android.os.Process.killProcess(pids[slot]);
        }
        try {
            Files.writeText(new File(slots, String.valueOf(slot)), pkg);
        } catch (IOException ignored) {
        }
        return slot;
    }

    static Class<?> slotActivity(int slot) {
        switch (slot) {
            case 1: return PlayerActivity.Slot1.class;
            case 2: return PlayerActivity.Slot2.class;
            case 3: return PlayerActivity.Slot3.class;
            default: return PlayerActivity.Slot0.class;
        }
    }

    /** Starts an app in its slot's process, as a task of its own. */
    void launch(Context from, String pkg, String activity) {
        int slot = slotFor(pkg);
        Intent i = new Intent(from, slotActivity(slot));
        i.putExtra(PlayerActivity.EXTRA_PACKAGE, pkg);
        if (activity != null) i.putExtra(PlayerActivity.EXTRA_ACTIVITY, activity);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        from.startActivity(i);
    }

    static JSONObject json(String s) {
        try {
            return s == null ? new JSONObject() : new JSONObject(s);
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}

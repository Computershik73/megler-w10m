package megler;

import android.content.ContentProvider;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.content.res.XmlBlock;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import org.xmlpull.v1.XmlPullParser;

/** The separately shared, headless Google Services Framework APK and its content providers. */
public final class Gsf {
    public static final String APK = "/system/priv-app/GoogleServicesFramework/GoogleServicesFramework.apk";
    private static final String NS = "http://schemas.android.com/apk/res/android";
    private static Gsf instance;
    private static boolean checked;
    private final PackageInfo info;
    private final AssetManager assets;
    private Resources resources;   // (made when one of them is asked for: resources())
    private final ArrayList<ProviderInfo> providers = new ArrayList<>();
    private final HashMap<String, ContentProvider> running = new HashMap<>();
    private final Context context = new PackageContext();
    private ClassLoader loader;

    private Gsf() throws Exception {
        info = ArchiveInfo.read(APK);
        if (info == null || !GooglePackages.GSF.equals(info.packageName)) throw new IllegalArgumentException("Not GSF");
        assets = AssetManager.meglerForPackage(APK, GooglePackages.GSF);
        ApplicationInfo a = info.applicationInfo;
        File shared = new File(MicroG.SHARED);
        a.dataDir = new File(shared.isDirectory() ? shared : new File(Native.dataDir(), "megler-services"), GooglePackages.GSF).getPath();
        a.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_HAS_CODE;
        a.uid = GooglePackages.sharedUid();
        a.enabled = true;
        info.signatures = new Signature[] {GooglePackages.signature()};
        info.signingInfo = new SigningInfo(info.signatures);
        byte[] manifest;
        try (InputStream in = assets.openNonAsset("AndroidManifest.xml"); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192]; int n;
            while ((n = in.read(chunk)) != -1) out.write(chunk, 0, n);
            manifest = out.toByteArray();
        }
        XmlBlock.Parser p = new XmlBlock(manifest, APK).newParser();
        boolean inApp = false;
        int event;
        while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.END_TAG && "application".equals(p.getName())) inApp = false;
            if (event != XmlPullParser.START_TAG) continue;
            if ("application".equals(p.getName())) inApp = true;
            if (!inApp || !"provider".equals(p.getName())) continue;
            ProviderInfo provider = new ProviderInfo();
            String name = p.getAttributeValue(NS, "name");
            provider.name = name == null ? null : name.startsWith(".") ? GooglePackages.GSF + name : name.indexOf('.') < 0 ? GooglePackages.GSF + "." + name : name;
            provider.packageName = GooglePackages.GSF;
            provider.applicationInfo = a;
            provider.authority = p.getAttributeValue(NS, "authorities");
            provider.enabled = p.getAttributeBooleanValue(NS, "enabled", true);
            provider.exported = p.getAttributeBooleanValue(NS, "exported", a.targetSdkVersion < 17);
            if (provider.enabled) providers.add(provider);
        }
        info.providers = providers.toArray(new ProviderInfo[0]);
        android.util.Log.i("Gsf", "Google Services Framework " + info.versionName + ": " + providers.size() + " providers");
    }

    private synchronized Resources resources() {
        if (resources == null) resources = new Resources(assets);
        return resources;
    }
    private static synchronized Gsf get() {
        if (GooglePackages.GSF.equals(Native.packageName())) return null;
        if (!checked) {
            checked = true;
            if (new File(APK).isFile()) try { instance = new Gsf(); }
            catch (Exception e) { android.util.Log.e("Gsf", "Cannot load " + APK, e); }
        }
        return instance;
    }
    /* (The package asked for first, as MicroG's: get() reads the framework's manifest the first time.) */
    public static PackageInfo packageInfo(String packageName) {
        if (!GooglePackages.GSF.equals(packageName)) return null;
        Gsf g = get();
        return g != null ? g.info : null;
    }
    public static Context context(String packageName) {
        if (!GooglePackages.GSF.equals(packageName)) return null;
        Gsf g = get();
        return g != null ? g.context : null;
    }
    public static ContentProvider provider(String authority) {
        Gsf g = get();
        if (g == null || authority == null) return null;
        synchronized (g.running) {
            for (ProviderInfo p : g.providers) {
                if (!p.exported || p.authority == null || !java.util.Arrays.asList(p.authority.split(";")).contains(authority)) continue;
                ContentProvider found = g.running.get(p.name);
                if (found != null) return found;
                try {
                    found = GSERVICES.equals(p.name) ? new Gservices(g, p) : g.make(p);
                    g.running.put(p.name, found);
                    return found;
                } catch (Throwable t) {
                    android.util.Log.e("Gsf", "Starting provider " + p.name + " failed", t);
                    return null;
                }
            }
        }
        return null;
    }
    private static final String GSERVICES = GooglePackages.GSF + ".gservices.GservicesProvider";
    /* A provider of the package's, as its process makes it when it starts. */
    private ContentProvider make(ProviderInfo p) throws ReflectiveOperationException {
        ContentProvider made = (ContentProvider) loader().loadClass(p.name).newInstance();
        made.attachInfo(context, p);
        return made;
    }
    /**
     * This app is in front again, or has a channel to Google Play services' own process: what was written to GServices while
     * this process could not be told of it, those who watch them here are told now, as Android's system would have.
     */
    static void check() {
        Gsf g;
        synchronized (Gsf.class) { g = instance; }   // (not made for this)
        if (g == null) return;
        ContentProvider p;
        synchronized (g.running) { p = g.running.get(GSERVICES); }
        if (p != null && ((Gservices) p).changedMeanwhile())
            Ipc.tellHere(java.util.Collections.singletonList(android.net.Uri.parse("content://com.google.android.gsf.gservices")), 0);
    }
    /*
     * GServices as the apps here read them from GSF's provider: as Google's checkin server sent them, but for two things.
     *  - The offer of a system update is not there (update_url, and the keys that describe its package). The server offers
     *    the model the phone reports, a Pixel, its Android 10 update; GmsCore's SystemUpdate cannot apply it (a streaming A/B
     *    update, for a phone with ro.build.ab_update) and began it again ten times a second, for as long as the app ran. A
     *    phone with no update pending is sent none of these keys.
     *  - enable_droidguard is true, until GmsCore has fetched its server flags (Phenotype), whose value comes first: GmsCore
     *    17.4's sign-in sends Google's server a DroidGuard result only with that flag on (Phenotype's auth_enable_droidguard of
     *    com.google.android.gms.auth_account, which reads GServices without a prefix), and without one the server refused the
     *    account ("MissingDroidguard"). A stand-in for the server's value, not the server's.
     * What is written goes to GSF's provider as it is.
     *
     * That provider is one for all on Android, in a process of its own (com.google.process.gservices). Here every process has one
     * over the same database, and it asks the database only as it is made and after a write of its own, and answers from its
     * memory. What another process wrote since it did not have: Google Play services in a process of their own check the
     * device in there, and Play Store, which had asked before, had no Android ID for as long as it ran ("Unexpected
     * android-id = 0"), and Google's server refused what it asked. So before each query the database is asked whether it was
     * changed (PRAGMA data_version, over a connection of this class's own), and if so its values are read anew, as by a provider
     * whose process starts then.
     *
     * What is asked is answered here, out of the values as one text (databaseRead), and GSF's own provider is made only for
     * what is written, and where that text cannot be had. As it is made it reads some 1600 names and values one by one into a
     * tree and digests them: 160 ms of a processor on the BlackBerry Leap at every start of every app that uses Google Play
     * services, and Play Store's main thread waited for it.
     */
    private static final java.util.Set<String> HIDDEN = new java.util.HashSet<>(java.util.Arrays.asList(
        "update_url", "update_token", "update_title", "update_description", "update_size", "update_size_value",
        "update_streaming_property_files", "update_urgency"));
    private static final java.util.Map<String, String> GIVEN = java.util.Collections.singletonMap("enable_droidguard", "true");
    /* A connection that asks a database which version it is, and waits for nobody (core/src/drivers/mg_java_sqlite.c): 0 where it cannot be opened; -1 while somebody writes. */
    private static native long databaseAsked(String path);
    private static native long databaseVersion(long asked);
    /* Its names and values, each with a 0 after it, in the names' order; null where GSF's own provider has to look. */
    private static native char[] databaseRead(long asked);
    /** The database's names and values as they were at one moment. */
    private static final class Values {
        private final char[] text;
        private final int[] at;   // (where each name begins, and each name's value; and the end)
        private final int count;
        Values(char[] text) {
            this.text = text;
            int n = 0;
            for (char c : text) if (c == 0) n++;
            at = new int[n + 1];
            n = 0;
            for (int i = 0; i < text.length; i++) if (text[i] == 0) at[++n] = i + 1;
            count = n / 2;
        }
        private String string(int i) { return new String(text, at[i], at[i + 1] - 1 - at[i]); }
        String name(int row) { return string(2 * row); }
        String value(int row) { return string(2 * row + 1); }
        boolean begins(int row, String prefix) {
            int from = at[2 * row], n = prefix.length();
            if (at[2 * row + 1] - 1 - from < n) return false;
            for (int i = 0; i < n; i++) if (text[from + i] != prefix.charAt(i)) return false;
            return true;
        }
        /* The first row whose name is not before that one. */
        int first(String name) {
            int low = 0, high = count, n = name.length();
            while (low < high) {
                int mid = (low + high) >>> 1, from = at[2 * mid], len = at[2 * mid + 1] - 1 - from, i = 0;
                while (i < n && i < len && text[from + i] == name.charAt(i)) i++;
                if (i < n && (i == len || text[from + i] < name.charAt(i))) low = mid + 1; else high = mid;
            }
            return low;
        }
        String get(String name) {
            int row = first(name);
            return row < count && at[2 * row + 1] - 1 - at[2 * row] == name.length() && begins(row, name) ? value(row) : null;
        }
    }
    private static final class Gservices extends ContentProvider {
        private final Gsf gsf;
        private final ProviderInfo info;
        private ContentProvider real;   // (GSF's own, where it was needed)
        private Values values;   // (null: GSF's own provider answers)
        private long ask;   // (that connection: databaseAsked)
        /* The database's version the values were read at, and the last one told of (changedMeanwhile); -1: not known. */
        private long madeAt, toldOf = -1;
        private long notBefore;
        Gservices(Gsf gsf, ProviderInfo info) throws ReflectiveOperationException {
            this.gsf = gsf;
            this.info = info;
            // (Asked before it is read. There is none before the first start of all, and it is read anew once then.)
            madeAt = version();
            values = read();
            if (values == null) real = gsf.make(info);
        }
        private Values read() {
            long t0 = android.os.SystemClock.uptimeMillis();
            char[] text = ask == 0 || Native.flag("no-gservices-read") ? null : databaseRead(ask);
            if (text == null) return null;
            Values read = new Values(text);
            if (values == null) android.util.Log.i("MeglerGservices", read.count + " values read in " + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
            return read;
        }
        private synchronized ContentProvider real() {
            try {
                if (real == null) real = gsf.make(info);
                return real;
            } catch (ReflectiveOperationException e) { throw new IllegalStateException("GServices' own provider", e); }
        }
        /* Another number each time somebody else has changed the database, this process's provider among them; -1 where it cannot
           be said now: somebody writes. That is not waited for: Windows may have suspended a process that does. */
        private synchronized long version() {
            if (ask == 0) {
                String path = gsf.context.getDatabasePath("gservices.db").getPath();
                if (new File(path).isFile()) ask = databaseAsked(path);
            }
            return ask == 0 ? -1 : databaseVersion(ask);
        }
        /* The values, read anew where the database was changed since; null: GSF's own provider has them. */
        private synchronized Values current() {
            long now = version(), t0 = android.os.SystemClock.uptimeMillis();
            if (now == -1 || now == madeAt || t0 < notBefore) return values;
            try {
                Values read = read();
                if (read == null && values != null && version() == -1) return values;   // (somebody writes just now: read at the next query)
                if (read == null) real = gsf.make(info);
                values = read;
                madeAt = now;
                android.util.Log.i("MeglerGservices", "changed: read again in " + (android.os.SystemClock.uptimeMillis() - t0) + " ms" + (read == null ? ", by its own provider" : ""));
            } catch (Throwable t) {
                notBefore = android.os.SystemClock.uptimeMillis() + 5000;
                android.util.Log.w("MeglerGservices", "changed, and could not be read again: as they were, for five seconds", t);
            }
            return values;
        }
        synchronized boolean changedMeanwhile() {
            long now = version();
            if (now == -1 || now == madeAt || now == toldOf) return false;
            toldOf = now;
            return true;
        }
        @Override public boolean onCreate() { return true; }
        /* A query by names (no path: a row for each name, its value or null) or by prefixes (the path "prefix"). */
        /*
         * How long the queries take (the first 20 that take 200 ms or more said with what they asked, and every 10 s their
         * count and time, 12 times): Play Store's first frame waited on its flags, read from here on a thread that held
         * the monitors its main thread's futures waited for (the BlackBerry Leap, 0.1.0.29).
         */
        private int slowSaid, sumsSaid, calls;
        private long callsMs, sumFrom, slowest;
        private String slowestWhat;
        @Override public android.database.Cursor query(android.net.Uri u, String[] proj, String sel, String[] args, String sort) {
            long t0 = android.os.SystemClock.uptimeMillis();
            android.database.Cursor c = timedQuery(u, proj, sel, args, sort);
            long ms = android.os.SystemClock.uptimeMillis() - t0;
            String what = null;
            synchronized (this) {
                if (sumFrom == 0) sumFrom = t0;
                calls++;
                callsMs += ms;
                if (ms > slowest) { slowest = ms; slowestWhat = what = u.getLastPathSegment() + " " + java.util.Arrays.toString(args); }
                if (ms >= 200 && slowSaid < 20) {
                    slowSaid++;
                    if (what == null) what = u.getLastPathSegment() + " " + java.util.Arrays.toString(args);
                    android.util.Log.i("MeglerGservices", "a query took " + ms + " ms on " + Thread.currentThread().getName() + ": " + what);
                }
                if (t0 + ms - sumFrom >= 10000 && sumsSaid < 12) {
                    sumsSaid++;
                    android.util.Log.i("MeglerGservices", calls + " queries in " + (t0 + ms - sumFrom) + " ms, " + callsMs
                        + " ms in all; the slowest " + slowest + " ms: " + slowestWhat);
                    calls = 0; callsMs = 0; slowest = 0; slowestWhat = null; sumFrom = t0 + ms;
                }
            }
            return c;
        }
        private android.database.Cursor timedQuery(android.net.Uri u, String[] proj, String sel, String[] args, String sort) {
            Values v = current();
            String path = u.getLastPathSegment();
            boolean prefix = "prefix".equals(path);
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            android.database.MatrixCursor out;
            if (v != null) {
                out = new android.database.MatrixCursor(new String[] { "key", "value" });
                if (args == null || (path != null && !prefix)) return out;
                for (String asked : args) {
                    if (!prefix) row(out, seen, false, asked, v.get(asked));
                    else for (int i = v.first(asked); i < v.count && v.begins(i, asked); i++) row(out, seen, true, v.name(i), v.value(i));
                }
            } else {
                android.database.Cursor c = real().query(u, proj, sel, args, sort);
                if (c == null || args == null || (path != null && !prefix)) return c;
                out = new android.database.MatrixCursor(c.getColumnNames());
                try { while (c.moveToNext()) row(out, seen, prefix, c.getString(0), c.getString(1)); } finally { c.close(); }
            }
            if (prefix) for (java.util.Map.Entry<String, String> e : GIVEN.entrySet()) {
                if (seen.contains(e.getKey())) continue;
                for (String a : args) if (a != null && e.getKey().startsWith(a)) { out.addRow(new Object[] { e.getKey(), e.getValue() }); break; }
            }
            return out;
        }
        private static void row(android.database.MatrixCursor out, java.util.HashSet<String> seen, boolean prefix, String key, String value) {
            if (HIDDEN.contains(key)) { if (prefix) return; value = null; }
            if (GIVEN.containsKey(key)) value = GIVEN.get(key);
            seen.add(key);
            out.addRow(new Object[] { key, value });
        }
        @Override public String getType(android.net.Uri u) { return real().getType(u); }
        @Override public android.net.Uri insert(android.net.Uri u, android.content.ContentValues v) { return real().insert(u, v); }
        @Override public int bulkInsert(android.net.Uri u, android.content.ContentValues[] v) { return real().bulkInsert(u, v); }
        @Override public int delete(android.net.Uri u, String sel, String[] args) { return real().delete(u, sel, args); }
        @Override public int update(android.net.Uri u, android.content.ContentValues v, String sel, String[] args) { return real().update(u, v, sel, args); }
        @Override public android.os.Bundle call(String method, String arg, android.os.Bundle extras) { return real().call(method, arg, extras); }
    }
    /* One loader whichever thread asks first (megler.MicroG.loader). */
    private synchronized ClassLoader loader() {
        if (loader == null) try { loader = new ServiceClassLoader(APK); }
        catch (Exception e) { throw new IllegalStateException("Loading GSF", e); }
        return loader;
    }
    private final class PackageContext extends ContextWrapper {
        PackageContext() { super(ContextImpl.app()); }
        @Override public String getPackageName() { return GooglePackages.GSF; }
        @Override public String getOpPackageName() { return getPackageName(); }
        @Override public String getBasePackageName() { return getPackageName(); }
        @Override public android.content.AttributionSource getAttributionSource() { return ContextImpl.attributionOf(this); }
        @Override public ApplicationInfo getApplicationInfo() { return info.applicationInfo; }
        @Override public String getPackageCodePath() { return APK; }
        @Override public String getPackageResourcePath() { return APK; }
        @Override public ClassLoader getClassLoader() { return loader(); }
        @Override public Context getApplicationContext() { return this; }
        @Override public Resources getResources() { return resources(); }
        @Override public AssetManager getAssets() { return assets; }
        @Override public File getDataDir() { return new File(info.applicationInfo.dataDir); }
        private File dir(String name) { File f = new File(getDataDir(), name); f.mkdirs(); return f; }
        @Override public File getDatabasePath(String name) { return name.startsWith("/") ? Context.meglerDatabaseAt(name) : new File(dir("databases"), name); }
        @Override public File getFilesDir() { return dir("files"); }
        @Override public File getCacheDir() { return dir("cache"); }
        @Override public File getDir(String name, int mode) { return dir("app_" + name); }
        @Override public Context createPackageContext(String pkg, int flags) throws android.content.pm.PackageManager.NameNotFoundException {
            return getPackageName().equals(pkg) ? this : super.createPackageContext(pkg, flags);
        }
        // Its permissions as a phone's system app holds them, not the app's it is in (megler.Permissions; as MicroG's context).
        @Override public int checkPermission(String permission, int pid, int uid) { return android.content.pm.PackageManager.PERMISSION_GRANTED; }
    }
}

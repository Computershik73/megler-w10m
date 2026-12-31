// Overlay of core/framework/src/android/content/res/AssetManager.java (tools/build-framework.sh).
// It differs in shared libraries: addAssetPathAsSharedLibrary, addAssetPath, getAssignedPackageIdentifiers, getApkPaths
// and findCookieForPath answer, where the original's were signatures answering 0 or null; and open, openFd, openNonAsset,
// openNonAssetFd and list look in such a library's APK too, after the app's own. openXmlResourceParser reads a compiled
// XML file of the cookie's APK, where the original's answered null.
//
// Why. Android's WebView is an APK of its own whose code runs in the app (android.webkit.WebViewFactory loads it), and its
// resources and assets are added to the app's AssetManager as a shared library: WebViewFactory and
// WebViewDelegate.addWebViewAssetPath call addAssetPathAsSharedLibrary with the WebView APK's path, the WebView's code asks
// getAssignedPackageIdentifiers for the package id its resources were given (WebViewDelegate.getPackageId) and renumbers
// its R class to it, and Chromium maps icudtl.dat, its .pak files and V8's snapshot out of the WebView APK with
// openNonAssetFd on the app's AssetManager (org.chromium.base.ApkAssets). With the original's every one of those failed.
//
// How. A library's APK is opened by the core beside the app's (megler.Native.addApk: its number among the APKs the core
// reads, as the framework-res's is 1), its resources.arsc is read by Resources.meglerOpenTable, which gives its package the
// next free package id from 0x02 up, as Android's AssetManager2 does, and its files are read through the same calls as the
// app's own. The app's own AssetManager is one for the process, as there is one app: its list is static.
//
// And in the APKs an app adds itself (addAssetPath) and the AssetManagers it makes itself, with the hidden constructor: how
// plugins, skins and mended resources come into an app that is there. One it made has the platform's resources and what is
// added to it, and nothing of the app's (mOwn, mAdded): a skin's Resources, made over one with the skin's APK alone, look
// their numbers and names up in the skin's table, whose package has the app's id 0x7f and a name of its own, and Google Play
// services 26 reads its modules' manifests so. One added to the app's own or to another package's has its table looked up
// after those before it, by the package id it has in its file (ResTable.meglerJoined): a plugin's own id, or the app's, whose
// resources it completes. Up to 0.1.0.1046 every AssetManager was the app's, and an added APK's package a shared library's
// under an id of ours: what was asked for by its own number was looked for in the app's table. Kuaishou keeps the most of
// its table in an APK it fetches and adds so, and showed its page for "the resources are not there" at every start (report
// 191); Tinker and the plugin loaders of Chinese apps do as much.
//
// A cookie is 1 for the platform's framework-res, as on Android, 2 for the app's APK and 3 on for the libraries, in the order
// they were added; and what a resource's value says (TypedValue.assetCookie) opens the file it names. Bilibili's theme library
// reads a colour that is a file so (openXmlResourceParser(value.assetCookie, value.string)). The platform's values said 1 too,
// but 1 was the app's: the check box of its watch history has the platform's text colour, res/color/primary_text_disable_only_
// material_dark.xml, no such file was in the app, and the page ended the app each time it was opened (issue #164).
//
// And one of the platform's own resources alone (meglerForPlatform), for Resources.meglerPlatform: its Resources have no app
// package, and it names the platform's package alone.
//
// And another package's with its splits (meglerForPackage with splits: Google Play services as Play Store installs them, a
// base and splits of the phone's density and languages), as Android's AssetManager has an installed app's base and splits:
// their tables are one package's (Resources.meglerPackageTable), and a file the base has not is looked for in each split in
// turn. With the base alone, a resource whose every value is a density's (the Google logo of Google Play services' account
// screens) was not there, and "Manage your Google Account" ended Play Store (0.1.0.685). Everything else is the original's.
package android.content.res;

import java.io.*;

/** The APK's assets/ folder, read through Megler (the APK is a zip Megler already has open); and shared libraries' APKs beside it. */
public final class AssetManager implements AutoCloseable {
    public static final int ACCESS_UNKNOWN = 0, ACCESS_RANDOM = 1, ACCESS_STREAMING = 2, ACCESS_BUFFER = 3;
    private Library mPackage;
    /** Made by an app, with the constructor: the platform's resources and what is added to it, nothing of the app's (see the top of the file). */
    private final boolean mOwn;
    /** The APKs added to an AssetManager that is not the app's own (made by an app, or another package's), in the order they were. */
    private final java.util.ArrayList<Library> mAdded = new java.util.ArrayList<>();
    /** Android's, of its APKs in their order, by which it is known what an AssetManager has (Kuaishou's hot fixes read and set it). */
    private ApkAssets[] mApkAssets;
    /** Android's (hidden): with the platform's resources alone, to which its maker adds APKs. */
    public AssetManager() { this(true); }
    private AssetManager(boolean own) { mOwn = own; mApkAssets = apks(); }
    /** The app's own (megler.ContextImpl). */
    public static AssetManager meglerForApp() { return new AssetManager(false); }
    /** A package with its own 0x7f resources, not a shared resource library. */
    public static AssetManager meglerForPackage(String path, String name) { return meglerForPackage(path, name, null); }
    /**
     * A package with its own 0x7f resources and its splits, as Android has an installed app in several APKs (see the top of
     * the file); a split that cannot be read is said in the log and left out.
     */
    public static AssetManager meglerForPackage(String path, String name, String[] splits) {
        int apk = megler.Native.addApk(path);
        if (apk < 0) throw new IllegalArgumentException("Cannot open package " + path);
        AssetManager a = new AssetManager(false);
        a.mPackage = new Library(path, apk);
        a.mPackage.packageName = name;
        if (splits != null && splits.length > 0) {
            java.util.ArrayList<String> paths = new java.util.ArrayList<>();
            int[] apks = new int[splits.length];
            for (String s : splits) {
                int k = s == null ? -1 : megler.Native.addApk(s);
                if (k < 0) {
                    android.util.Log.w("AssetManager", "the split " + s + " of " + name + " cannot be read, and is left out (the log says why)");
                    continue;
                }
                apks[paths.size()] = k;
                paths.add(s);
            }
            a.mPackage.splitApks = java.util.Arrays.copyOf(apks, paths.size());
            a.mPackage.splitPaths = paths.toArray(new String[0]);
        }
        a.mApkAssets = a.apks();
        return a;
    }
    int meglerPackageApk() { return mPackage == null ? 0 : mPackage.apk; }
    /**
     * The core's numbers of its APKs in the order a file is looked for in them, for native code (AAssetManager_fromJava, drivers/mg_java_ndk.c); null for the app's own to which none was added
     * that comes before its files: that one's native manager is the app's.
     */
    int[] meglerNativeApks() {
        final java.util.ArrayList<Integer> all = new java.util.ArrayList<>();
        final java.util.List<Library> more = apart() ? added() : libraries();
        for (int i = more.size() - 1; i >= 0; i--) if (apart() || more.get(i).over) more.get(i).numbers(all);
        if (mPackage != null) mPackage.numbers(all);
        if (!apart()) {
            if (all.isEmpty()) return null;
            all.add(0);
            for (int k = 2; k < Resources.meglerSplitsEnd(); k++) all.add(k);
            for (Library lib : more) if (!lib.over) lib.numbers(all);
        }
        final int[] numbers = new int[all.size()];
        for (int i = 0; i < numbers.length; i++) numbers[i] = all.get(i);
        return numbers;
    }
    /** The core's numbers of the package's splits (meglerForPackage), none for the app's own resources or a package in one APK. */
    int[] meglerPackageSplits() { return mPackage == null ? Library.NO_SPLITS : mPackage.splitApks; }
    /** The platform's own resources alone, no app package (Resources.meglerPlatform: getResourcesForApplication("android")). */
    private boolean mPlatformOnly;
    public static AssetManager meglerForPlatform() {
        AssetManager a = new AssetManager(false);
        a.mPlatformOnly = true;
        return a;
    }
    /** Whether it has no app package of the process's: a lookup that finds nothing in it ends there. */
    boolean meglerPlatformOnly() { return mPlatformOnly || mOwn; }
    /** Whether an app made it, with APKs of its own choice. */
    boolean meglerOwn() { return mOwn; }
    String meglerPackageName() {
        if (mPackage != null) return mPackage.packageName;
        if (!mOwn) return megler.Native.packageName();
        for (Library lib : added()) if (lib.packageName != null) return lib.packageName;
        return "android";
    }
    /** Whether its APKs are not the app's: an app made it, or it is another package's. */
    private boolean apart() {
        if (mClosed) throw new RuntimeException("AssetManager has been closed");
        return mOwn || mPackage != null;
    }
    /** One an app made was closed; the app's own, which others have too, stays. */
    private volatile boolean mClosed;
    private java.util.List<Library> added() { synchronized (mAdded) { return new java.util.ArrayList<>(mAdded); } }
    /**
     * The table its Resources look things up in, besides the platform's and the shared libraries' (ResourcesImpl): another package's and what was added to it, or what was added to one an app
     * made; null for the app's own, and for one with no table.
     */
    ResTable meglerTable() {
        if (!apart()) return null;
        java.util.ArrayList<ResTable> all = new java.util.ArrayList<>();
        if (mPackage != null) all.add(Resources.meglerPackageTable(mPackage.apk, mPackage.splitApks));
        for (Library lib : added()) if (lib.table != null) all.add(lib.table);
        return all.isEmpty() ? null : ResTable.meglerJoined(all);
    }
    /** The APK that has the file, where they are not the app's: the last added first, as Android looks for a file asked for by its name alone; null where none has it. */
    private Library having(String inApk) {
        java.util.List<Library> all = added();
        for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).has(inApk)) return all.get(i);
        return mPackage;
    }
    private byte[] apartFile(String inApk) { Library lib = having(inApk); return lib != null ? lib.read(inApk) : null; }
    private InputStream packageFile(String name) throws IOException {
        byte[] b = apartFile(name);
        if (b == null) throw new FileNotFoundException(name);
        return new BytesAssetStream(b);
    }
    private static String norm(String p) { while (p.startsWith("/")) p = p.substring(1); while (p.startsWith("./")) p = p.substring(2); return p; }
    /** Megler: a font file of these assets -- the app's, or the package's whose they are --, one however often it is asked for (megler.FontFace); its bytes are null where it is not there. */
    public megler.FontFace meglerFont(String name) { return fontIn("assets/" + norm(name)); }
    /** Likewise one from the APK's root ("res/font/x.ttf"), of the package with that cookie. */
    public megler.FontFace meglerFont(int cookie, String name) {
        final Library lib = libraryOf(cookie);
        final String n = norm(name);
        if (cookie != PLATFORM && (lib == null || lib == mPackage || lib.apk == 0)) return fontIn(n);
        final int apk = lib == null ? PLATFORM_APK : lib.apk;
        return megler.FontFace.ofApk(apk, n, () -> megler.Native.readApkFile(apk, n));
    }
    private megler.FontFace fontIn(String inApk) {
        if (apart()) {
            final Library lib = having(inApk);
            return megler.FontFace.ofApk(lib != null ? lib.apk : -1, inApk, () -> lib != null ? lib.read(inApk) : null);
        }
        final Library over = over(inApk);
        if (over != null) return megler.FontFace.ofApk(over.apk, inApk, () -> over.read(inApk));
        return megler.FontFace.ofApk(0, inApk, () -> {
            final byte[] b = megler.Native.readAsset(inApk.startsWith("assets/") ? inApk.substring(7) : "/" + inApk);
            return b != null ? b : libraryFile(inApk);
        });
    }
    public InputStream open(String name) throws IOException { return open(name, ACCESS_STREAMING); }
    public InputStream open(String name, int mode) throws IOException {
        String n = norm(name);
        if (apart()) return packageFile("assets/" + n);
        Library over = over("assets/" + n);
        if (over != null) return new BytesAssetStream(over.read("assets/" + n));
        long len = megler.Native.assetLength(n);
        // a large asset stored uncompressed is read from the APK as it is consumed, not copied whole into memory (a game's
        // repacked data, hundreds of MB, unpacked through this stream on first launch)
        if (len > (8 << 20)) {
            long fdoff = megler.Native.assetFd(n);
            if (fdoff != -1) return new StoredAssetStream((int) (fdoff >>> 40), fdoff & 0xFFFFFFFFFFL, len);
        }
        // a large asset the APK deflates is inflated as it is consumed, not into one byte[] whole: WhatsApp opened five of
        // 20 MB as it started, and the arrays stayed, held through stale words of stacks
        if (len > (2 << 20)) {
            long[] d = megler.Native.assetDeflated(n);
            if (d != null) return new InflatedAssetStream((int) d[0], d[1], d[2], len);
        }
        byte[] b = megler.Native.readAsset(n);
        if (b == null) b = libraryFile("assets/" + n);
        if (b == null) throw new FileNotFoundException(name);
        return new BytesAssetStream(b);
    }
    public String[] list(String path) throws IOException {
        if (apart()) {
            String prefix = "assets/" + norm(path);
            if (!prefix.endsWith("/")) prefix += "/";
            java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
            if (mPackage != null) all.addAll(mPackage.list(prefix));
            for (Library lib : added()) all.addAll(lib.list(prefix));
            return all.toArray(new String[0]);
        }
        String[] l = megler.Native.listAssets(norm(path));
        if (l == null) l = new String[0];
        synchronized (sLibs) {
            if (sLibs.isEmpty()) return l;
        }
        // a library's assets are listed too, each name once
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(java.util.Arrays.asList(l));
        String prefix = "assets/" + norm(path);
        if (!prefix.endsWith("/")) prefix += "/";
        for (Library lib : libraries()) all.addAll(lib.list(prefix));
        return all.toArray(new String[0]);
    }
    public AssetFileDescriptor openFd(String name) throws IOException { return fd(norm(name), name); }
    /** A file from the APK's root rather than assets/ (SoLoader reads lib/<abi>/*.so this way) */
    public AssetFileDescriptor openNonAssetFd(String name) throws IOException { return fd("/" + norm(name), name); }
    public AssetFileDescriptor openNonAssetFd(int cookie, String name) throws IOException {
        Library lib = libraryOf(cookie);
        if (cookie == PLATFORM || lib != null) {
            AssetFileDescriptor afd = cookie == PLATFORM ? Library.fdIn(PLATFORM_APK, norm(name)) : lib.fd(norm(name));
            if (afd == null) throw new FileNotFoundException("This file can not be opened as a file descriptor; it is probably compressed: " + name);
            return afd;
        }
        return openNonAssetFd(name);
    }
    public InputStream openNonAsset(String name) throws IOException {
        if (apart()) {
            byte[] of = apartFile(norm(name));
            if (of == null && mOwn) of = platformFile(norm(name));
            if (of == null) throw new FileNotFoundException(name);
            return new BytesAssetStream(of);
        }
        Library over = over(norm(name));
        byte[] b = over != null ? over.read(norm(name)) : megler.Native.readAsset("/" + norm(name));
        if (b == null) b = libraryFile(norm(name));
        if (b == null) b = platformFile(norm(name));
        if (b == null) throw new FileNotFoundException(name);
        return new BytesAssetStream(b);
    }
    public InputStream openNonAsset(int cookie, String name) throws IOException {
        Library lib = libraryOf(cookie);
        if (cookie == PLATFORM || lib != null) {
            byte[] b = cookie == PLATFORM ? platformFile(norm(name)) : lib.read(norm(name));
            if (b == null) throw new FileNotFoundException(name);
            return new BytesAssetStream(b);
        }
        return openNonAsset(name);
    }
    public InputStream openNonAsset(String name, int mode) throws IOException { return openNonAsset(name); }
    public InputStream openNonAsset(int cookie, String name, int mode) throws IOException { return openNonAsset(cookie, name); }
    private AssetFileDescriptor fd(String n, String name) throws IOException {
        final String file = n.startsWith("/") ? n.substring(1) : "assets/" + n;
        if (apart()) {
            Library lib = having(file);
            AssetFileDescriptor afd = lib != null ? lib.fd(file) : null;
            if (afd == null) throw new FileNotFoundException(name);
            return afd;
        }
        Library over = over(file);
        if (over != null) {
            AssetFileDescriptor afd = over.fd(file);
            if (afd != null) return afd;
        }
        long fdoff = megler.Native.assetFd(n);
        if (fdoff == -1) {
            // not the app's: a library's (n is "x" for assets/x, "/x" for x from the APK's root)
            for (Library lib : libraries()) {
                AssetFileDescriptor afd = lib.fd(file);
                if (afd != null) return afd;
            }
            throw new FileNotFoundException("This file can not be opened as a file descriptor; it is probably compressed: " + name);
        }
        long len = megler.Native.assetLength(n);
        return new AssetFileDescriptor(n, descriptor((int) (fdoff >>> 40)), fdoff & 0xFFFFFFFFFFL, len);
    }
    private static FileDescriptor descriptor(int number) {
        return megler.Fd.made(number);
    }
    /**
     * The languages its APKs have resources in, as language tags ("pt-BR"), the platform's own among them: what an app fills its list of languages with, and by which of several languages of the
     * user's an app is shown in is chosen (ResourcesImpl). Up to 0.1.0.1046 it was "en-US" for every app. (Where a big table was cut to the phone's languages, Resources.tableOf, those.)
     */
    public String[] getLocales() { return locales(true); }
    /** Of them the app's own alone. */
    public String[] getNonSystemLocales() { return locales(false); }
    private String[] locales(boolean platform) {
        final java.util.TreeSet<String> all = new java.util.TreeSet<>();
        Resources.meglerLocales(this, platform, all);
        return all.toArray(new String[0]);
    }

    /**
     * A compiled XML file of an APK, the cookie's (see the top), another package's any but the platform's; with cookie 0 the
     * first APK that has it, the platform's last. Google Play services 26 adds each of its modules' APKs to an AssetManager of its own and reads
     * the module's AndroidManifest.xml so (whether the module's native libraries are to be extracted); this answered null,
     * and its Application ended with a NullPointerException as it was made.
     */
    public XmlResourceParser openXmlResourceParser(int cookie, String fileName) throws IOException {
        String n = norm(fileName);
        byte[] b = null;
        boolean platform = cookie == PLATFORM;
        Library lib = cookie == 0 && apart() ? having(n) : libraryOf(cookie);
        if (platform) b = platformFile(n);
        else if (lib != null) b = lib.read(n);
        else if (!apart() && (cookie == 0 || cookie == APP)) b = megler.Native.readAsset("/" + n);
        if (b == null && cookie == 0) {
            if (!apart()) b = libraryFile(n);
            platform = b == null && (b = platformFile(n)) != null;
        }
        if (b == null) throw new FileNotFoundException("Asset XML file " + fileName + " does not exist");
        try {
            XmlBlock.Parser p = new XmlBlock(b, fileName).newParser();
            p.meglerPlatform = platform;
            return p;
        } catch (org.xmlpull.v1.XmlPullParserException e) {
            throw new IOException("Asset XML file " + fileName + " is not compiled XML: " + e.getMessage());
        }
    }
    public XmlResourceParser openXmlResourceParser(int cookie, String fileName, boolean ignored) throws IOException { return openXmlResourceParser(cookie, fileName); }
    public XmlResourceParser openXmlResourceParser(String fileName) throws IOException { return openXmlResourceParser(0, fileName); }

    // ---- Megler: shared libraries (see the top of the file)

    /**
     * A shared library's APK, another package's, or one an app added: where it is, the core's number for it, its table (one that was added), the package id its
     * resources have (0: none), and a package's splits (meglerForPackage), whose files are looked for after the base's.
     */
    private static final class Library {
        static final int[] NO_SPLITS = new int[0];
        final String path;
        final int apk;
        ResTable table;
        int packageId;
        String packageName;
        /** Its package has an id of its own in the file, and is no shared library's: its files come before those there were, as Android looks for one by its name in the last added first. */
        boolean over;
        int[] splitApks = NO_SPLITS;
        String[] splitPaths = new String[0];
        Library(String path, int apk) { this.path = path; this.apk = apk; }
        void numbers(java.util.List<Integer> all) {
            all.add(apk);
            for (int s : splitApks) all.add(s);
        }
        boolean has(String inApk) {
            if (megler.Native.apkFileLength(apk, inApk) >= 0) return true;
            for (int s : splitApks) if (megler.Native.apkFileLength(s, inApk) >= 0) return true;
            return false;
        }
        /** A file of the APK, else of the first of its splits that has it; null when none has. */
        byte[] read(String inApk) {
            byte[] b = megler.Native.readApkFile(apk, inApk);
            for (int i = 0; b == null && i < splitApks.length; i++) b = megler.Native.readApkFile(splitApks[i], inApk);
            return b;
        }
        /** A file of the APK (else of a split) as a descriptor and where it starts, or null when it is not there or is compressed. */
        AssetFileDescriptor fd(String inApk) {
            AssetFileDescriptor afd = fdIn(apk, inApk);
            for (int i = 0; afd == null && i < splitApks.length; i++) afd = fdIn(splitApks[i], inApk);
            return afd;
        }
        private static AssetFileDescriptor fdIn(int apk, String inApk) {
            long fdoff = megler.Native.apkFileFd(apk, inApk);
            if (fdoff == -1) return null;
            return new AssetFileDescriptor(inApk, descriptor((int) (fdoff >>> 40)), fdoff & 0xFFFFFFFFFFL, megler.Native.apkFileLength(apk, inApk));
        }
        java.util.List<String> list(String prefix) {
            String[] all = megler.Native.listApkFiles(apk, prefix);
            if (splitApks.length == 0) return all == null ? java.util.Collections.<String>emptyList() : java.util.Arrays.asList(all);
            // the base's, then what the splits have besides, each name once (as the app's own: Native.listAssets)
            java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
            if (all != null) names.addAll(java.util.Arrays.asList(all));
            for (int s : splitApks) {
                String[] more = megler.Native.listApkFiles(s, prefix);
                if (more != null) names.addAll(java.util.Arrays.asList(more));
            }
            return new java.util.ArrayList<>(names);
        }
    }
    private static final java.util.ArrayList<Library> sLibs = new java.util.ArrayList<>();

    private static java.util.List<Library> libraries() { synchronized (sLibs) { return new java.util.ArrayList<>(sLibs); } }
    /** The cookies: the platform's, the app's own, the first library's. */
    private static final int PLATFORM = 1, APP = 2, LIBRARIES = 3;
    /** The core's number of the platform's framework-res among the APKs it reads. */
    private static final int PLATFORM_APK = 1;
    /** The library of a cookie of the app's own AssetManager, null for the platform's and the app's own. */
    private static Library library(int cookie) {
        synchronized (sLibs) { return cookie >= LIBRARIES && cookie - LIBRARIES < sLibs.size() ? sLibs.get(cookie - LIBRARIES) : null; }
    }
    /** The cookie of the first APK added, where they are not the app's: after the platform's, and another package's base and splits. */
    private int firstAdded() { return mPackage == null ? APP : APP + 1 + mPackage.splitPaths.length; }
    /** The APK of a cookie of this AssetManager: another package's own for any not of an APK added to it; null for the platform's, the app's own, and one that is nothing's. */
    private Library libraryOf(int cookie) {
        if (!apart()) return library(cookie);
        if (cookie == PLATFORM) return null;
        synchronized (mAdded) {
            int i = cookie - firstAdded();
            if (i >= 0 && i < mAdded.size()) return mAdded.get(i);
        }
        return mPackage;
    }
    /** The cookie of the APK an entry of package `p` is from: what a value read of it says (Resources.meglerValue). */
    int meglerCookie(int p, ResTable.Entry e) {
        if (p == 0x01) return PLATFORM;
        if (apart()) {
            synchronized (mAdded) { for (int i = 0; i < mAdded.size(); i++) if (mAdded.get(i).table == e.src) return i + firstAdded(); }
            return APP;
        }
        if (p == 0x7f && e.src.meglerApk < 0) return APP;
        synchronized (sLibs) {
            if (e.src.meglerApk >= 0) for (int i = 0; i < sLibs.size(); i++) if (sLibs.get(i).table == e.src) return i + LIBRARIES;
            for (int i = 0; i < sLibs.size(); i++) if (sLibs.get(i).packageId == p) return i + LIBRARIES;
        }
        return 0;
    }
    /** An APK added to the app's own AssetManager whose files come before the app's (Library.over) and that has this one, the last added first; null: none. */
    private static Library over(String inApk) {
        if (!sOver) return null;
        java.util.List<Library> all = libraries();
        for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).over && all.get(i).has(inApk)) return all.get(i);
        return null;
    }
    private static volatile boolean sOver;
    private static byte[] platformFile(String inApk) { return megler.Native.readApkFile(PLATFORM_APK, inApk); }
    private static byte[] libraryFile(String inApk) {
        for (Library lib : libraries()) {
            byte[] b = megler.Native.readApkFile(lib.apk, inApk);
            if (b != null) return b;
        }
        return null;
    }

    /* The APKs opened for an AssetManager by how they are added and where they are: one however many have it, its table read once. */
    private static final java.util.HashMap<String, Library> sOpened = new java.util.HashMap<>();
    private static Library opened(String path, boolean library) {
        synchronized (sOpened) {
            final String key = (library ? "library " : "") + path;
            Library lib = sOpened.get(key);
            if (lib != null) return lib;
            final boolean app = path.equals(megler.Native.apkPath());
            final int apk = app ? 0 : megler.Native.addApk(path);
            if (apk < 0) {
                android.util.Log.w("AssetManager", "cannot add " + path + ": it cannot be read, or there is no room for it (the log says which)");
                return null;
            }
            lib = new Library(path, apk);
            int[] id = new int[1];
            String[] name = new String[1];
            lib.table = Resources.meglerOpenTable(apk, library, id, name);
            lib.packageId = id[0];
            lib.packageName = name[0];
            // (The app's own, in an AssetManager of its making: with its splits, which its table here has too.)
            if (app) {
                lib.splitApks = new int[Resources.meglerSplitsEnd() - 2];
                for (int k = 0; k < lib.splitApks.length; k++) lib.splitApks[k] = k + 2;
            }
            lib.over = !library && !app && lib.table != null && lib.table.dynamicId == 0;
            android.util.Log.i("AssetManager", "added " + path + (lib.packageId != 0 ? ": package " + lib.packageName + " as 0x" + Integer.toHexString(lib.packageId) : ": no resources"));
            sOpened.put(key, lib);
            return lib;
        }
    }
    /** Added to the app's own AssetManager: its cookie, 0 when it cannot be read. The same path again has the same cookie. */
    private static int addToApp(String path, boolean library) {
        int cookie;
        synchronized (sLibs) {
            for (int i = 0; i < sLibs.size(); i++) if (sLibs.get(i).path.equals(path)) return i + LIBRARIES;
            Library lib = opened(path, library);
            if (lib == null) return 0;
            sLibs.add(lib);
            cookie = sLibs.size() - 1 + LIBRARIES;
            if (!lib.over) return cookie;
            sOver = true;
            Resources.meglerAppHas(lib.table, lib.packageId);
        }
        ResourcesImpl.meglerAssetsChanged(null);
        return cookie;
    }
    /** Added to one an app made, or another package's. */
    private int addHere(String path, boolean library) {
        int cookie;
        synchronized (mAdded) {
            int there = findCookieForPath(path);
            if (there != 0) return there;
            Library lib = opened(path, library);
            if (lib == null) return 0;
            mAdded.add(lib);
            cookie = mAdded.size() - 1 + firstAdded();
        }
        mApkAssets = apks();
        ResourcesImpl.meglerAssetsChanged(this);
        return cookie;
    }

    /**
     * Adds an APK whose resources are a shared library (package id 0 in its table, given an id here) and whose files join the
     * app's: Android's WebView APK. Its cookie, or 0 when it cannot be read. Adding the same path again gives the same cookie.
     * (The app's own has it whichever AssetManager it is added to: Chromium's code finds its files by the app's.)
     */
    public int addAssetPathAsSharedLibrary(String path) {
        if (path == null) return 0;
        final int apps = addToApp(path, true);
        if (apart()) return addHere(path, true);
        mApkAssets = apks();
        return apps;
    }
    /**
     * Adds an APK, whose resources are found by the ids they have in it, after those of the APKs before it (see the top of the file); a shared library's too, whose package is given an id. Its
     * cookie, 0 when it cannot be read; the app's own and the platform's are there.
     */
    public int addAssetPath(String path) {
        if (path == null) return 0;
        if (path.equals(PLATFORM_PATH)) return PLATFORM;
        if (apart()) return addHere(path, false);
        if (path.equals(megler.Native.apkPath())) return APP;
        final String[] splits = megler.Native.splitPaths();
        if (splits != null) for (String s : splits) if (path.equals(s)) return APP;
        final int cookie = addToApp(path, false);
        mApkAssets = apks();
        return cookie;
    }
    public int addOverlayPath(String path) { return 0; }
    /** Package id to package name of every package the resources have: the platform's, the app's, and each library's. */
    public android.util.SparseArray<String> getAssignedPackageIdentifiers() { return getAssignedPackageIdentifiers(true, true); }
    public android.util.SparseArray<String> getAssignedPackageIdentifiers(boolean includeOverlays, boolean includeLoaders) {
        android.util.SparseArray<String> ids = new android.util.SparseArray<>();
        ids.put(0x01, "android");
        if (mPlatformOnly) return ids;
        if (!mOwn) ids.put(0x7f, meglerPackageName());
        for (Library lib : apart() ? added() : libraries()) if (lib.packageId != 0 && ids.get(lib.packageId) == null) ids.put(lib.packageId, lib.packageName);
        return ids;
    }
    /** Where its APKs are, besides the platform's: the app's or another package's with its splits, then those added. */
    public String[] getApkPaths() {
        java.util.ArrayList<String> paths = new java.util.ArrayList<>();
        if (mPackage != null) {
            paths.add(mPackage.path);
            paths.addAll(java.util.Arrays.asList(mPackage.splitPaths));
        } else if (!mOwn && !mPlatformOnly) {
            paths.add(megler.Native.apkPath());
        }
        for (Library lib : mPlatformOnly ? java.util.Collections.<Library>emptyList() : apart() ? added() : libraries()) paths.add(lib.path);
        return paths.toArray(new String[0]);
    }
    /** The same as Android has them (getApkAssets), the platform's first and the app's splits after its base. */
    private ApkAssets[] apks() {
        java.util.ArrayList<ApkAssets> all = new java.util.ArrayList<>();
        all.add(ApkAssets.meglerOf(PLATFORM_PATH));
        String[] paths = getApkPaths();
        for (int i = 0; i < paths.length; i++) {
            if (paths[i] == null) continue;
            all.add(ApkAssets.meglerOf(paths[i]));
            final String[] splits = i == 0 && !apart() && !mPlatformOnly ? megler.Native.splitPaths() : null;
            if (splits != null) for (String s : splits) all.add(ApkAssets.meglerOf(s));
        }
        return all.toArray(new ApkAssets[0]);
    }
    /** The APKs it has, in their order, the platform's first (Android's hidden getApkAssets). */
    public ApkAssets[] getApkAssets() { return mApkAssets = apks(); }
    /** These APKs in place of those there were (Android's hidden setApkAssets); to the app's own what it has not is added, as its APK never goes. */
    public void setApkAssets(ApkAssets[] apks, boolean invalidateCaches) {
        if (mOwn) synchronized (mAdded) { mAdded.clear(); }
        for (ApkAssets a : apks) if (a != null && a.getAssetPath() != null) addAssetPath(a.getAssetPath());
        if (mOwn) ResourcesImpl.meglerAssetsChanged(this);
        mApkAssets = apks();
    }
    /** Where the platform's framework-res is on Android. */
    private static final String PLATFORM_PATH = "/system/framework/framework-res.apk";
    public int findCookieForPath(String path) {
        if (PLATFORM_PATH.equals(path)) return PLATFORM;
        if (path == null) return 0;
        if (apart()) {
            if (mPackage != null) {
                if (mPackage.path.equals(path)) return APP;
                for (int i = 0; i < mPackage.splitPaths.length; i++) if (mPackage.splitPaths[i].equals(path)) return i + 1 + APP;
            }
            synchronized (mAdded) { for (int i = 0; i < mAdded.size(); i++) if (mAdded.get(i).path.equals(path)) return i + firstAdded(); }
            return 0;
        }
        if (path.equals(megler.Native.apkPath())) return APP;
        synchronized (sLibs) { for (int i = 0; i < sLibs.size(); i++) if (sLibs.get(i).path.equals(path)) return i + LIBRARIES; }
        return 0;
    }

    /** An uncompressed asset read in place from the APK through its own descriptor. */
    private static final class StoredAssetStream extends AssetInputStream {
        private final FileInputStream file;
        private final java.nio.channels.FileChannel ch;
        private final long start, len;
        private long pos, mark;
        StoredAssetStream(int fdNum, long start, long len) {
            file = new FileInputStream(descriptor(fdNum)); ch = file.getChannel();
            this.start = start; this.len = len;
        }
        @Override public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) == 1 ? one[0] & 0xff : -1; }
        @Override public int read(byte[] b, int off, int n) throws IOException {
            if (n == 0) return 0;
            if (pos >= len) return -1;
            if (n > len - pos) n = (int) (len - pos);
            int r = ch.read(java.nio.ByteBuffer.wrap(b, off, n), start + pos);
            if (r <= 0) return -1;
            pos += r;
            return r;
        }
        @Override public long skip(long n) { if (n <= 0) return 0; if (n > len - pos) n = len - pos; pos += n; return n; }
        @Override public int available() { long a = len - pos; return a > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) a; }
        @Override public boolean markSupported() { return true; }
        @Override public void mark(int limit) { mark = pos; }
        @Override public void reset() { pos = mark; }
        @Override public void close() throws IOException { file.close(); }
        void rewind() { pos = 0; mark = 0; }
    }
    /** An asset the APK deflates, inflated from the APK as it is read (the deflated bytes a StoredAssetStream of them). */
    private static final class InflatedAssetStream extends AssetInputStream {
        private final StoredAssetStream raw;
        private final long size;
        private Inflating in;
        private long pos, mark;
        InflatedAssetStream(int fdNum, long start, long deflated, long size) {
            raw = new StoredAssetStream(fdNum, start, deflated);
            this.size = size;
            restart();
        }
        private void restart() {
            if (in != null) in.end();
            raw.rewind();
            in = new Inflating(raw);
            pos = 0;
        }
        @Override public int read() throws IOException { int b = in.read(); if (b >= 0) pos++; return b; }
        @Override public int read(byte[] b, int off, int n) throws IOException { int r = in.read(b, off, n); if (r > 0) pos += r; return r; }
        @Override public long skip(long n) throws IOException { long s = in.skip(n); if (s > 0) pos += s; return s; }
        @Override public int available() { long a = size - pos; return a <= 0 ? 0 : a > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) a; }
        @Override public boolean markSupported() { return true; }
        @Override public void mark(int limit) { mark = pos; }
        /* Back to the mark: inflated again from the start, as a deflated stream can only be read forwards. */
        @Override public void reset() throws IOException {
            long to = mark;
            restart();
            while (pos < to) { long s = skip(to - pos); if (s <= 0) break; }
        }
        @Override public void close() throws IOException { in.end(); raw.close(); }
        /* Raw deflate (no zlib header), with the one byte past the end that java.util.zip.Inflater wants then, as ZipFile gives it. */
        private static final class Inflating extends java.util.zip.InflaterInputStream {
            private boolean eof;
            Inflating(java.io.InputStream src) { super(src, new java.util.zip.Inflater(true), 65536); }
            @Override protected void fill() throws IOException {
                if (eof) throw new java.io.EOFException("an asset's deflated bytes ended early");
                len = in.read(buf, 0, buf.length);
                if (len == -1) { buf[0] = 0; len = 1; eof = true; }
                inf.setInput(buf, 0, len);
            }
            void end() { inf.end(); }
        }
    }
    public void close() { mClosed = mOwn; }
    /** A small file, read: what open and Resources.openRawResource give, which apps cast to AssetInputStream. Its bytes are let go of as it is closed, and it says so, as Android's does. */
    static final class BytesAssetStream extends AssetInputStream {
        private byte[] mBytes;
        private int mAt, mMark;
        BytesAssetStream(byte[] bytes) { mBytes = bytes; }
        private byte[] bytes() {
            final byte[] b = mBytes;
            if (b == null) throw new IllegalStateException("AssetInputStream is closed");
            return b;
        }
        @Override public void close() { mBytes = null; }
        @Override public int available() { return bytes().length - mAt; }
        @Override public int read() { final byte[] all = bytes(); return mAt < all.length ? all[mAt++] & 0xff : -1; }
        @Override public int read(byte[] b) { return read(b, 0, b.length); }
        @Override public int read(byte[] b, int off, int n) {
            java.util.Objects.requireNonNull(b, "b");
            if ((off | n) < 0 || n > b.length - off) throw new IndexOutOfBoundsException("length=" + b.length + "; regionStart=" + off + "; regionLength=" + n);
            final byte[] all = bytes();
            if (n == 0) return 0;
            if (mAt >= all.length) return -1;
            n = Math.min(n, all.length - mAt);
            System.arraycopy(all, mAt, b, off, n);
            mAt += n;
            return n;
        }
        @Override public long skip(long n) { n = Math.max(0, Math.min(n, bytes().length - mAt)); mAt += (int) n; return n; }
        @Override public boolean markSupported() { return true; }
        @Override public void mark(int limit) { mMark = mAt; }
        @Override public void reset() { bytes(); mAt = mMark; }
    }
    // ---- generated by tools/compat/genstubs.py: signatures only
    public static abstract class AssetInputStream extends java.io.InputStream {
        protected AssetInputStream() { super(); }
        // ---- generated by tools/compat/fillmembers.py (AssetInputStream): the platform's members this class does not write (signatures only)
        public int getAssetInt() { throw new UnsupportedOperationException(); }
        public long getNativeAsset() { return 0L; }
        // ---- end of generated members (AssetInputStream)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final int COOKIE_UNKNOWN = -1;
    public static java.lang.String FRAMEWORK_APK_PATH;
    public static void createSystemAssetsInZygoteLocked(boolean p0, java.lang.String p1) {}
    public static java.lang.String getAssetAllocations() { return null; }
    public static int getGlobalAssetCount() { return 0; }
    public static int getGlobalAssetManagerCount() { return 0; }
    public static android.content.res.AssetManager getSystem() { return null; }
    public void addApkKeys(java.util.List p0, boolean p1) {}
    public boolean containsAllocatedTable() { return false; }
    public java.lang.String getLastResourceResolution() { return null; }
    public java.util.List getLoaders() { return new java.util.ArrayList(); }
    public java.util.Map getOverlayableMap(java.lang.String p0) { return new java.util.HashMap(); }
    public java.lang.String getOverlayablesToString(java.lang.String p0) { return null; }
    public boolean isUpToDate() { return true; }
    public void setConfiguration(int p0, int p1, java.lang.String p2, java.lang.String[] p3, int p4, int p5, int p6, int p7, int p8, int p9, int p10, int p11, int p12, int p13, int p14, int p15, int p16, int p17, int p18, int p19) {}
    public void setOverlayConstraints(int p0, int p1) {}
    public void setResourceResolutionLoggingEnabled(boolean p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class Builder {
        private final java.util.ArrayList<ApkAssets> mApks = new java.util.ArrayList<>();
        public Builder() {}
        public android.content.res.AssetManager.Builder addApkAssets(android.content.res.ApkAssets a) { mApks.add(a); return this; }
        public android.content.res.AssetManager.Builder addLoader(android.content.res.loader.ResourcesLoader p0) { return this; }
        public android.content.res.AssetManager build() {
            final AssetManager a = new AssetManager();
            a.setApkAssets(mApks.toArray(new ApkAssets[0]), false);
            return a;
        }
        public android.content.res.AssetManager.Builder setNoInit() { return this; }
    }
    // ---- end of generated nested classes
}

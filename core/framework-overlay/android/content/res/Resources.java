// Overlay of core/framework/src/android/content/res/Resources.java (tools/build-framework.sh).
// It differs in these things. The class Bag (a style's items): put and indexOf find a key by hashing. And the configuration
// resources are chosen for (ResourcesImpl.updateCfg, the original's updateCfg): the API level of the platform's own resources
// (PLATFORM_RESOURCES_SDK), not Build.VERSION.SDK_INT.
// And a theme attribute whose value names an attribute that names another, with no end -- a style's item that names
// itself, as Android's TextAppearance does with textColorHighlight -- is not there: resolveAttribute says false, as
// AssetManager2's Theme::GetAttribute gives up after twenty steps, and obtainStyledAttributes leaves out such a value of the
// theme's own. One that the XML or a style gives and the theme does not resolve stays the attribute it names
// (TYPE_ATTRIBUTE), as AttributeResolution leaves it -- BiP reads its colours so from a style in its activity's theme and
// resolves them in the style's own -- and TypedArray's getters give their default for it where Android's throw: GeckoView's
// getSystemColors (Firefox 152) applies android.R.style.TextAppearance to a theme and asks its colours, and Gecko ended on the
// Java exception when getColor threw (MOZ_CRASH(JNI exception)). Everything else is the original's, unchanged, and so are a
// bag's contents and their order.
//
// Why the second. The framework says it is Android 14 (SDK_INT 34); the platform's resources here are Android 9's
// framework-res.apk, because libcore is Android 9's (tools/dvm-android-root.sh). An app's resources qualified -v29 to -v34 are
// written against the platform resources of those versions: Material 3 keeps its dynamic colours in color-v31 and values-v31,
// where they refer to @android:color/system_neutral2_700 and its like by number. Android 9 has no such resources, and has
// private ones of its own under the same numbers: 0x01060064, a system colour in Android 12, is the selector
// control_checkable_material in Android 9, which asks the theme for a colour, which a -v31 theme answers with a colour that
// refers to 0x01060064. Device Info's first layout with a MaterialCardView recursed 6095 frames deep through that circle
// and ended the app. On a phone that really has Android 9, -v31 resources are never chosen; choosing as that phone does is
// the only choice that fits the resources that are here. (The app's Java still sees SDK_INT 34.) An app's resource that has
// no choice of that level at all (font-v29, values-v31 alone) is taken from the newest up to 34 instead (ResTable.find), the
// app having asked for it because SDK_INT said so; and what an app's resource names of Android 12's system colours is those
// colours (meglerValue, meglerBag), which Android 9 has private resources of its own under. But an app's layouts, menus and
// XML documents are chosen for 34, as Android 14 chooses them (ResTable.find): the app's code, told 34, looks in them for
// the views, items and keys that level's choice has, and the Settings library's main switch bar ended Google Play
// services' Location accuracy screen when a frame of its -v31 layout was not there.
//
// Why. The original's Bag.put walks the whole bag for the key before adding it, and a style's bag is built by putting the
// parent's items in one by one and then its own; indexOf walks it again for every attribute a view asks of its style. A
// theme has some nine hundred items and half a dozen ancestors, so a theme cost millions of comparisons: Bag.put alone
// was 2.4 of the 6.3 million bytecode instructions of an app's start, and 2.1 of the 5.5 million of its first dialog
// (docs/JAVA.md, "What an AlertDialog cost").
//
// And shared libraries: the resources of an APK added with AssetManager.addAssetPathAsSharedLibrary -- Android's WebView --
// are a table of their own (meglerAddLibrary), whose package is given the next package id from 0x02, as Android's
// AssetManager2 gives a dynamic package; an id of that package is looked up there (table), its files are read out of that
// APK (apkOf), and getIdentifier finds its names when asked for that package. The original knew two tables, the app's and
// the platform's, and every id that was not the platform's went to the app's.
//
// And Android 12's system colours (android.R.color.system_*, 0x0106001d to 0x010600d1: megler.SystemColors), which Android 9's
// resources do not have: Material 3 asks for them by number once SDK_INT is 31 or more, and Android 9 has colours of its own
// under most of those numbers and nothing under some. getColor, getColorStateList, getValue and so getDrawable give Material
// You's colours when the app's code asks (by Context.getColor, ContextCompat and AndroidX's ResourcesCompat, Compose's
// colorResource and dynamic colour schemes), getResourceEntryName their names, and getIdentifier finds them by name; an
// app's styles, values and XML that name one (a layout's attribute, a colour state list's item: XmlBlock.Parser's
// meglerPlatform) mean that colour; when a reference of the platform's own resources is being resolved (a theme's
// attribute, an XML of the platform's: TypedArray, megler.ResInflate), the number means what Android 9's resources mean by
// it, as before. And a lookup of the platform's gets one where Android 9 has nothing under such a number at all: Aurora
// Store's first screen ended on "Resource ID #0x1060091", which is a watch's colour in Android 9.
//
// And the platform's preloaded drawables, sPreloadedDrawables (one LongSparseArray per layout direction) and
// sPreloadedColorDrawables, which Android 7 to 9 keep in ResourcesImpl and look in before a drawable's file is read, by the
// key Android makes of the value: its asset cookie in the high word and its data (a string's index in the pool) in the low.
// Nothing is preloaded here, so they start empty; but apps put arrays of their own in by reflection, taking ResourcesImpl's
// field (Resources's where there is no ResourcesImpl). Instagram swaps each for a LongSparseArray that answers its vector
// icons, whose values ("I1801B8") are no file: without the field it said "Could not enable custom drawable support" and
// ended in its main activity's layout with "File I1801B8 not found". They are ResourcesImpl's now, as on Android 7 to 9.
//
// And what Resources are made of -- the AssetManager, the configuration and metrics and the configuration chosen for, the app
// package's table, the loaders, the caches -- is a ResourcesImpl of its own (mResourcesImpl), as on Android 7 and later, which
// getImpl gives and setImpl replaces; Resources(ClassLoader) makes Resources with none until setImpl. Every lookup goes
// through it, and Resources given the same implementation answer alike; the themes made of them are rebased onto the one
// setImpl gives (Theme.rebase applies their styles again). Apps make Resources of their own over the platform's so, by
// reflection: Tuya Smart's dynamic strings ended the app at its first activity on "NoSuchMethodException: getImpl []".
// (ResourcesImpl.java says more.)
//
// And the accent colour: the platform's accent_device_default_light and _dark and accent_material_light and _dark, which
// Android 9's DeviceDefault and Material themes give as colorAccent (and so colorControlActivated: switches, check boxes,
// progress bars, a dialog's buttons, a field's line), are the phone's accent colour (megler_set_theme, Native.accentColor),
// as an Android phone's maker puts its own accent in those resources; so are AppCompat's defaults of the same names in the
// app's own table, which its themes give as colorAccent when the app names no colour of its own. An app's own colours are
// left as they are. The colour is given wherever one of those resources is met while a reference is followed
// (meglerValue): a theme's attribute, getColor, a colour state list's item.
//
// And the platform's Theme.DeviceDefault.Settings by night (nightSettings): dark, as Android 10 and later define it in their
// values-night -- Theme.DeviceDefault with the Settings' dark colours (primary_dark_device_default_settings, Android 9 has it
// too) -- where Android 9's resources have it light alone. Android's own Settings (AOSP 9), which Megler carries, is of that
// theme (its Theme.SettingsBase): the night mode chosen in it (Developer options > Night mode, Display > Device theme) turned
// every app of Megler's dark but Settings itself. Megler tells apps it is Android 14, whose Settings theme follows the night.
// Its dialogs' themes are dark with it (nightDialog), and its icons that are black and have no tint of their own, drawn for a
// light screen alone, take the theme's colour of icons, as its one black line takes the theme's lines' (nightIcon).
//
// And the tables (tableOf): a resources.arsc that its APK stores rather than deflates -- as an app built for Android 11 or
// later must -- is read where it lies in the APK, through a buffer over the file (megler.Native.mapApkFile), not copied into
// the heap. Spotify's is 49.8 MB: read, it was a fifth of the heap on a Lumia 650, and the collector, keeping within what the
// phone had free, ran every second or two (package 664).
//
// And another package's splits (megler.MicroG: Google Play services as Play Store installs them, a base and splits of the
// phone's density and languages): their tables are merged into the package's (meglerPackageTable), as an app's own splits'
// are into the app's, and a file the base has not is read from the split that has it (meglerFile). Google Play services'
// account screens' Google logo has values of densities alone (four densities' PNGs, a vector of anydpi), in the density's
// split, and an app that hosted them looked it up in the base's table: "Manage your Google Account" ended Play Store on
// "Resource ID #0x7f0804bc" (0.1.0.685, a Lumia 650).
//
// And the screen's changes (megler.Screen: the shell resized or turned the app's surface): every Resources the app has --
// its own, the system's, those of configuration contexts and of the packages it hosts -- is known (sAll) and takes the
// screen's new orientation, sizes, layout and density, and DisplayMetrics of the new size, as Android's ResourcesManager
// applies a new configuration to all of an app's resources (meglerScreenChanged). And the sizes the app's resources are made
// for (w600dp, h480dp, sw720dp, the screen layout's size and length), which Android's SizeConfigurationBuckets keeps for
// deciding whether a change of size relaunches an activity (meglerSizeBuckets); getSizeConfigurations says them too.
//
// And resources loaders (Android 11's addLoaders, removeLoaders, clearLoaders, getLoaders; android.content.res.loader): the
// resources of a loader's providers -- APKs, each a package of its own (meglerLoaderTable) -- come before these Resources'
// own, the last loader added first and in it the last provider: an id one of them has is its value and its file, and its
// names are found by getIdentifier. Only the Resources a loader is added to have it. And the platform's own resources
// (meglerPlatform: PackageManager.getResourcesForApplication("android")) are a Resources of their own, with no app package:
// an id of 0x7f is not found there unless a loader has it. Google Play services' DynamiteLoader makes a module's resources
// so on Android 11 and later -- the platform's, and a loader of the module's APK -- and the stubs kept nothing, while
// getResourcesForApplication("android") gave the app's own Resources: the Google Maps module's 0x7f ids were looked up in
// the app's table, its textures were not there, and the map's GL thread ended on a null Bitmap (Transit, 0.1.0.671).
package android.content.res;

import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;

/**
 * The app's resources: its resources.arsc and the platform's (framework-res, package 0x01), looked up for the device's configuration.
 * Files (layouts, drawables, raw) are read out of the APK they belong to. Drawable and colour inflation is in megler.ResInflate.
 */
public class Resources {
    public static final int ID_NULL = 0;
    public static class NotFoundException extends RuntimeException {
        public NotFoundException() {} public NotFoundException(String s) { super(s); } public NotFoundException(String s, Exception e) { super(s, e); }
    }

    // ---- the tables, shared by every Resources of the app
    static ResTable sApp, sFramework;
    static final Object sLock = new Object();
    /*
     * (Read without sLock once made: getSystem. A thread reading another package's table or a library's held sLock for
     * seconds on a Lumia 650, and TikTok Lite's main thread waited there for the system's Resources, made long before: 27
     * percent of its first ten seconds, 0.1.0.677.)
     */
    private static volatile Resources sSystem;

    /**
     * What these Resources are made of: the AssetManager, the configuration and metrics, the tables, the loaders and the caches
     * (see the top of the file). Android's field, which apps also reach by reflection; null until setImpl for Resources made with
     * Resources(ClassLoader), as on Android.
     */
    private ResourcesImpl mResourcesImpl;
    /** The themes made of these Resources (newTheme), which setImpl rebases onto the implementation it gives, as Android's mThemeRefs. */
    private final java.util.ArrayList<java.lang.ref.WeakReference<Theme>> mThemeRefs = new java.util.ArrayList<>();
    /** The class loader for the app's classes, as Android's Resources keeps it (apps' own Resources subclasses set it by reflection). */
    private ClassLoader mClassLoader = Resources.class.getClassLoader();
    public ClassLoader getClassLoader() { return mClassLoader; }

    public Resources(AssetManager a) { this(a, null, null); }
    public Resources(AssetManager a, DisplayMetrics m, Configuration c) {
        setImpl(new ResourcesImpl(a, m, c, new android.view.DisplayAdjustments()));
    }
    /**
     * Android's hidden constructor (7 and later): Resources with no implementation until setImpl gives them one -- an app's own
     * Resources over the implementation of others, answering some lookups itself. The class loader is the one given, else the
     * system's, as on Android.
     */
    public Resources(ClassLoader classLoader) {
        mClassLoader = classLoader != null ? classLoader : ClassLoader.getSystemClassLoader();
    }
    /** The implementation these Resources are made of (Android's hidden getImpl). */
    public ResourcesImpl getImpl() { return mResourcesImpl; }
    /**
     * These Resources made of another implementation (Android's hidden setImpl): its assets, configuration, metrics, tables,
     * loaders and caches. The themes made of them are rebased onto it, as Android rebases them.
     */
    public void setImpl(ResourcesImpl impl) {
        if (impl == mResourcesImpl) return;
        mResourcesImpl = impl;
        java.util.ArrayList<Theme> themes = new java.util.ArrayList<>();
        synchronized (mThemeRefs) {
            for (java.util.Iterator<java.lang.ref.WeakReference<Theme>> i = mThemeRefs.iterator(); i.hasNext();) {
                Theme t = i.next().get();
                if (t == null) i.remove();
                else themes.add(t);
            }
        }
        for (Theme t : themes) t.rebase();
    }
    /** The adjustments of the display these Resources are for (Android's hidden getDisplayAdjustments). */
    public android.view.DisplayAdjustments getDisplayAdjustments() { return mResourcesImpl.getDisplayAdjustments(); }

    // ---- Megler: the screen's changes (see the top of the file)
    /**
     * The screen was resized or turned: every implementation of resources there is takes `screen` (a configuration of the
     * screen's fields alone, the others undefined) and the metrics of the new size (ResourcesImpl.meglerScreenChanged).
     */
    public static void meglerScreenChanged(Configuration screen, DisplayMetrics m) { ResourcesImpl.meglerScreenChanged(screen, m); }
    private static int[][] sBuckets;
    /**
     * The sizes the app's resources are made for, as Android's SizeConfigurationBuckets keeps them: the widths (w<N>dp), the
     * heights (h<N>dp) and the smallest widths (sw<N>dp) its configurations name, each sorted, and whether any names a screen
     * layout size (small, large...) or length (long, notlong) -- { widths, heights, smallest, { size, long } }.
     */
    public static int[][] meglerSizeBuckets() {
        synchronized (sLock) {
            loadTables();
            if (sBuckets == null) sBuckets = sApp.meglerSizeBuckets();
            return sBuckets;
        }
    }
    /*
     * Another package's table (Google Play services', its framework's: megler.MicroG, megler.Gsf), read once for each of
     * the APKs, and only with the resources of no language, English and the phone's languages. It was read whole for every
     * Resources made of it, and Google Play services 26's is 84 MB, 58 MB of it the strings of 75 languages: in the Java
     * heap of every app it runs in, and of its 2 GB of addresses, which Yandex Maps ran out of (package 489).
     */
    private static final java.util.HashMap<Integer, ResTable> sPackageTables = new java.util.HashMap<>();
    /**
     * That package's table (ResourcesImpl: the table of an AssetManager of another package's), with its splits' merged into
     * it, read once for the base (Google Play services as Play Store installs them, a base and splits of the phone's density
     * and languages; AssetManager.meglerForPackage). A split's table has the base's package with its own configurations of
     * its entries, as an app's own split's has (loadTables): a density's pictures, a language's strings -- and of a resource
     * whose every value is a density's, the only values there are. Each split's table is cut to the languages as the base's
     * is.
     */
    static ResTable meglerPackageTable(int apk, int[] splits) { return packageTable(apk, splits); }
    /*
     * Each read under a lock of that APK's own, not sLock: Google Play services' takes seconds on a phone, and sLock is the
     * one every Resources of the app takes for its tables (getSystem, the libraries, the size buckets).
     */
    private static final java.util.HashMap<Integer, Object> sPackageTableLocks = new java.util.HashMap<>();
    private static ResTable packageTable(int apk, int[] splits) {
        Object own;
        synchronized (sLock) {
            ResTable t = sPackageTables.get(apk);
            if (t != null) return t;
            own = sPackageTableLocks.get(apk);
            if (own == null) sPackageTableLocks.put(apk, own = new Object());
        }
        synchronized (own) {
            synchronized (sLock) {
                ResTable t = sPackageTables.get(apk);
                if (t != null) return t;
            }
            String[] languages = tableLanguages();
            final ResTable whole = cutTable(apk, languages, 0);
            ResTable t = whole != null ? whole : new ResTable(emptyTable());
            if (splits != null) for (int s : splits) {
                try {
                    final ResTable st = cutTable(s, languages, 0);
                    if (st != null) t.merge(st);
                }
                catch (RuntimeException e) { android.util.Log.w("Resources", "the resources.arsc of a split of " + meglerDescribeTable(t) + " (APK " + s + "): " + e); }
            }
            synchronized (sLock) {
                sPackageTables.put(apk, t);
            }
            return t;
        }
    }
    /* An APK's table with the resources of these languages: where it is kept since an earlier start, read there and not copied; else read, and kept. Null where the APK has none. */
    private static ResTable cutTable(int apk, String[] languages, int dynamicId) {
        final java.nio.ByteBuffer v = megler.Native.viewApkResourceTable(apk, languages);
        if (v != null) return new ResTable(v.asReadOnlyBuffer(), dynamicId);
        final byte[] data = megler.Native.readApkResourceTable(apk, languages);
        return data != null ? new ResTable(data, dynamicId) : null;
    }
    /** English and the phone's languages, by the codes resource tables use. */
    private static String[] tableLanguages() {
        java.util.LinkedHashSet<String> l = new java.util.LinkedHashSet<>();
        try {
            android.os.LocaleList list = android.os.LocaleList.getDefault();
            for (int i = 0; i < list.size(); i++) l.add(list.get(i).getLanguage());
        } catch (Throwable t) {}
        l.add(java.util.Locale.getDefault().getLanguage());
        l.add("en");
        l.remove("");
        return l.toArray(new String[0]);
    }
    /** The API level of the framework-res.apk in the Android root: Android 9's. It must follow that file (see the head of this file). */
    static final int PLATFORM_RESOURCES_SDK = 28;
    /** After the core's number of the app's last split: its splits are APKs 2 on, as many as it is run with (Native.splitPaths). */
    private static int sSplitsEnd = -1;
    /** The number after the last split's of the app (megler.FontFace). */
    public static int meglerSplitsEnd() { return splitsEnd(); }
    private static int splitsEnd() {
        if (sSplitsEnd < 0) {
            String[] splits = megler.Native.splitPaths();
            sSplitsEnd = 2 + (splits != null ? splits.length : 0);
        }
        return sSplitsEnd;
    }
    /** The app's table, with its splits' merged into it: a Play install's split APKs (config.xxhdpi, config.en, feature splits) carry their own for the same package. */
    private static ResTable readApp() {
        ResTable t = tableOf(0, 0), app = t != null ? t : new ResTable(emptyTable());
        for (int k = 2; k < splitsEnd(); k++) {
            try {
                ResTable st = tableOf(k, 0);
                if (st != null) app.merge(st);
            } catch (RuntimeException e) { android.util.Log.w("Resources", "split " + k + "'s resources.arsc: " + e); }
        }
        return app;
    }
    /** The app's tables and the platform's, read once (ResourcesImpl). */
    static void meglerLoadTables() { loadTables(); }
    /** The tables of APKs added to the app's own AssetManager whose package has the app's id, in the order they were (meglerAppHas): looked up after the app's. */
    private static final java.util.ArrayList<ResTable> sAdded = new java.util.ArrayList<>();
    /** The app's own table with its splits' in it, and nothing added. */
    private static ResTable sAppAlone;
    /* (sLock held) The app's table and those added to it, as one. */
    private static ResTable withAdded(ResTable app) {
        sAppAlone = app;
        if (sAdded.isEmpty()) return app;
        java.util.ArrayList<ResTable> all = new java.util.ArrayList<>();
        all.add(app);
        all.addAll(sAdded);
        return ResTable.meglerJoined(all);
    }
    private static void loadTables() {
        synchronized (sLock) {
            if (sApp == null) sApp = withAdded(readApp());
            if (sFramework == null) {
                ResTable t = tableOf(1, 0);
                sFramework = t != null ? t : new ResTable(emptyTable());
            }
        }
    }
    /*
     * Megler: the resources.arsc of the core's APK number `apk` (0 the app's, 1 the platform's, 2-11 the app's splits, then
     * shared libraries), or null when it has none: read where it lies in the APK when the APK stores it (megler.Native.mapApkFile),
     * as an app built for Android 11 or later must, else into the heap. Spotify's is 49.8 MB, a fifth of its heap on a Lumia
     * 650 when it was read: memory the phone did not have, and a collection every second or two (package 664).
     */
    private static ResTable tableOf(int apk, int dynamicId) {
        /*
         * A big table is cut down to English and the phone's languages, as another package's is (packageTable), where a view of
         * the whole costs more than it is worth (megler.Native.cutsTables): with 1 GB of addresses or less (iOS: a quarter of
         * them the system's shared cache) it is that many addresses for the process's life -- Android Settings' resources.arsc
         * is 33 MB, mostly its strings in some ninety languages, and was 32 of the iPad 2's 750 MB in Google's sign-in, where
         * they ran out (2026-12-19) --, and on BlackBerry 10 a view is read whole, into memory of the process's own: Play
         * Store's 41 MB took a second of its main thread at each start, and stayed in its memory (a Passport, 2026-12-28).
         * The cut table is kept beside the APK and read from there the next time (megler.Native.readApkResourceTable). An app
         * that asks for a language that is not among those has the whole table from then on (meglerLanguage).
         */
        if (cutsTables() && megler.Native.apkFileLength(apk, "resources.arsc") >= (megler.Native.flag("cut-tables") ? 1 : 4 << 20)) {
            String[] languages = tableLanguages();
            ResTable cut = cutTable(apk, languages, dynamicId);
            if (cut != null) {
                if (apk == 0 || apk >= 2 && apk < splitsEnd()) sCut = languages;
                return cut;
            }
        }
        java.nio.ByteBuffer v = megler.Native.mapApkFile(apk, "resources.arsc");
        if (v != null) return new ResTable(v.asReadOnlyBuffer(), dynamicId);
        byte[] d = megler.Native.readApkFile(apk, "resources.arsc");
        return d != null ? new ResTable(d, dynamicId) : null;
    }
    private static int sCutsTables = -1;
    private static boolean cutsTables() {
        if (sCutsTables < 0) sCutsTables = megler.Native.cutsTables() ? 1 : 0;
        return sCutsTables == 1;
    }
    /** The languages the app's tables were cut to, null where they are whole. */
    private static volatile String[] sCut;
    /**
     * Resources of the app's are asked for in a language (ResourcesImpl): where its tables were cut and it is not among those they
     * were cut to -- an app's own choice of its language -- they are read whole now, and are so from then on.
     */
    static void meglerLanguage(String language) {
        String[] cut = sCut;
        if (cut == null || language == null || language.isEmpty()) return;
        for (String l : cut) if (l.equals(language)) return;
        synchronized (sLock) {
            if (sCut == null) return;
            sCut = null;
            sCutsTables = 0;
            /* (Others look things up meanwhile, in the table there is.) */
            sApp = withAdded(readApp());
            sBuckets = null;
        }
        android.util.Log.i("Resources", "the app's resources are asked for in " + language + ", which its table was cut without: read whole");
    }
    private static byte[] emptyTable() { return new byte[] { 2, 0, 12, 0, 12, 0, 0, 0, 0, 0, 0, 0 }; }
    /** A table with nothing in it: the app package of the platform's own resources (meglerPlatform). */
    private static ResTable sNone;
    private static ResTable none() { synchronized (sLock) { if (sNone == null) sNone = new ResTable(emptyTable()); return sNone; } }
    private ResTable appTable() { ResourcesImpl i = mResourcesImpl; return i.mPackageTable != null ? i.mPackageTable : i.mPlatformOnly ? none() : sApp; }
    ResTable table(int id) {
        ResourcesImpl i = mResourcesImpl;
        if (i.mLoaders.length != 0) {
            android.content.res.loader.ResourcesProvider p = loaderOf(id);
            if (p != null) return p.meglerTable();
        }
        return tableBeneath(id);
    }
    /* The table of an id where no loader comes before it. */
    private ResTable tableBeneath(int id) {
        ResourcesImpl i = mResourcesImpl;
        int p = id >>> 24;
        if (p == 1) return sFramework;
        final ResTable own = i.mPackageTable;
        if (own != null && (p == 0x7f || own.byId[p] != null)) return own;
        ResTable lib = sLibs[p];
        return lib != null ? lib : i.mPlatformOnly ? none() : sApp;
    }

    // ---- Megler: resources loaders (see the top of the file); they are the implementation's (ResourcesImpl.mLoaders)
    /**
     * The provider of a loader whose resource of this id is taken, null for the one beneath the loaders: as Android's AssetManager2
     * chooses, the one whose configuration suits the device best, and of two as good the later one's -- a colour of an app's that it
     * has for the night, or for the newer levels alone, stays over a loader's plain one.
     */
    private android.content.res.loader.ResourcesProvider loaderOf(int id) {
        ResourcesImpl impl = mResourcesImpl;
        android.content.res.loader.ResourcesProvider taken = null;
        ResTable.Entry best = null;
        boolean looked = false;
        for (android.content.res.loader.ResourcesLoader l : impl.mLoaders) {
            for (android.content.res.loader.ResourcesProvider p : l.meglerProviders()) {
                ResTable t = p.meglerTable();
                ResTable.Entry there = t != null ? t.find(id, impl.mCfg) : null;
                if (there == null) continue;
                if (!looked) {
                    ResTable own = tableBeneath(id);
                    best = own != null ? own.find(id, impl.mCfg) : null;
                    looked = true;
                }
                if (best != null && impl.mCfg.isBetter(best.cfg, there.cfg)) continue;
                best = there;
                taken = p;
            }
        }
        return taken;
    }
    /** The id of a resource of a loader's by its name, in the package named (null: any), the last added first; 0 for none. */
    private int loaderIdentifier(String pkg, String type, String name) {
        android.content.res.loader.ResourcesLoader[] loaders = mResourcesImpl.mLoaders;
        for (int i = loaders.length - 1; i >= 0; i--) {
            android.content.res.loader.ResourcesProvider[] ps = loaders[i].meglerProviders();
            for (int k = ps.length - 1; k >= 0; k--) {
                ResTable t = ps[k].meglerTable();
                if (t == null || t.packages.isEmpty()) continue;
                if (pkg != null && !pkg.equals(t.packages.get(0).name)) continue;
                int id = t.identifier(null, type, name);
                if (id != 0) return id;
            }
        }
        return 0;
    }
    /**
     * Adds loaders whose resources come before these Resources' own, the last added first; one already there stays where it
     * is. As Android's, only the Resources of this implementation have them (Android's AssetManagerUpdateHandler puts them in
     * the implementation's AssetManager).
     */
    public void addLoaders(android.content.res.loader.ResourcesLoader... loaders) {
        ResourcesImpl impl = mResourcesImpl;
        synchronized (impl) {
            java.util.ArrayList<android.content.res.loader.ResourcesLoader> now = new java.util.ArrayList<>(java.util.Arrays.asList(impl.mLoaders));
            for (android.content.res.loader.ResourcesLoader l : loaders) {
                if (l == null || now.contains(l)) continue;
                now.add(l);
                l.registerOnProvidersChangedCallback(impl, impl.mLoaderChanged);
            }
            impl.mLoaders = now.toArray(ResourcesImpl.NO_LOADERS);
        }
        impl.meglerFlush();
    }
    public void removeLoaders(android.content.res.loader.ResourcesLoader... loaders) {
        ResourcesImpl impl = mResourcesImpl;
        synchronized (impl) {
            java.util.ArrayList<android.content.res.loader.ResourcesLoader> now = new java.util.ArrayList<>(java.util.Arrays.asList(impl.mLoaders));
            for (android.content.res.loader.ResourcesLoader l : loaders) {
                if (l != null && now.remove(l)) l.unregisterOnProvidersChangedCallback(impl);
            }
            impl.mLoaders = now.toArray(ResourcesImpl.NO_LOADERS);
        }
        impl.meglerFlush();
    }
    public void clearLoaders() {
        ResourcesImpl impl = mResourcesImpl;
        synchronized (impl) {
            for (android.content.res.loader.ResourcesLoader l : impl.mLoaders) l.unregisterOnProvidersChangedCallback(impl);
            impl.mLoaders = ResourcesImpl.NO_LOADERS;
        }
        impl.meglerFlush();
    }
    public java.util.List getLoaders() { return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(java.util.Arrays.asList(mResourcesImpl.mLoaders))); }
    /** The table of an APK a ResourcesProvider has opened (megler.Native.addApk): its package as it is, 0x7f, read once. */
    public static ResTable meglerLoaderTable(int apk) { return packageTable(apk, null); }
    /** For the log: a table's package and how many types it has. */
    public static String meglerDescribeTable(ResTable t) {
        if (t == null || t.packages.isEmpty()) return "no resources";
        ResTable.Package p = t.packages.get(0);
        return "package " + p.name + " (0x" + Integer.toHexString(p.id) + ")";
    }
    /**
     * The platform's own resources, a Resources of their own of the app's display and configuration, with no app package:
     * PackageManager.getResourcesForApplication("android"), as Android's gives a Resources of framework-res.apk alone. A
     * loader added to them puts its package where the app's would be (Google Play services' modules: see the top).
     */
    public static Resources meglerPlatform() {
        Resources app = megler.ContextImpl.app() != null ? megler.ContextImpl.app().getResources() : getSystem();
        return new Resources(AssetManager.meglerForPlatform(), app.getDisplayMetrics(), app.getConfiguration());
    }

    // ---- Megler: shared libraries (see the top of the file)
    /** The tables of shared libraries by the package id each was given, and the core's number of each one's APK. */
    private static final ResTable[] sLibs = new ResTable[256];
    private static final int[] sLibApks = new int[256];
    private static int sNextLibraryId = 0x02;
    /**
     * The table of the APK the core has as number `apk` (megler.Native.addApk; 0: the app's own), read for an AssetManager it is added to (AssetManager.opened); null where it has none. A
     * shared library's -- its package has id 0 in it, a dynamic one, or it is added as a library (`library`) -- is given the next free package id from 0x02 on, under which every
     * Resources of the process finds it; any other keeps the id it has. The id is put in id[0] and the package's name in name[0].
     */
    static ResTable meglerOpenTable(int apk, boolean library, int[] id, String[] name) {
        loadTables();
        if (apk == 0) {
            id[0] = 0x7f;
            name[0] = megler.Native.packageName();
            synchronized (sLock) { return sAppAlone; }
        }
        // (Read outside sLock as another package's table is.)
        ResTable t = tableOf(apk, 0);
        if (t == null || t.packages.isEmpty()) return null;
        int own = t.packages.get(0).id;
        // (One with an id of its own names files of its own by it, a library or not.)
        if (own != 0) sAnyAdded = true;
        if (own == 0 || library) {
            synchronized (sLock) {
                while (sNextLibraryId < 0x7f && sLibs[sNextLibraryId] != null) sNextLibraryId++;
                if (sNextLibraryId >= 0x7f) return null;
                own = sNextLibraryId++;
                t = new ResTable(t.b, own);
                sLibs[own] = t;
                sLibApks[own] = apk;
            }
        }
        t.meglerApk = apk;
        id[0] = own;
        name[0] = t.packages.get(0).name;
        return t;
    }
    /** Whether an APK was opened for an AssetManager under the ids it has: the files of its resources are its own (apkOf). */
    private static volatile boolean sAnyAdded;
    /** An APK whose package has the id `id` in it was added to the app's own AssetManager: its table is looked up after what there was for that id. */
    static void meglerAppHas(ResTable t, int id) {
        synchronized (sLock) {
            if (id == 0x7f) {
                sAdded.add(t);
                sApp = withAdded(sAppAlone);
                sBuckets = null;
                return;
            }
            final ResTable was = sLibs[id];
            if (was == null) {
                sLibs[id] = t;
                sLibApks[id] = t.meglerApk;
            } else if (was != t) {
                java.util.ArrayList<ResTable> both = new java.util.ArrayList<>();
                both.add(was);
                both.add(t);
                sLibs[id] = ResTable.meglerJoined(both);
            }
        }
    }
    /** The core's number of the APK that holds the files of a resource id: the platform's (1), a library's, or the app's (0). */
    private int apkOf(int id) {
        ResourcesImpl impl = mResourcesImpl;
        if (impl.mLoaders.length != 0) {
            android.content.res.loader.ResourcesProvider lp = loaderOf(id);
            if (lp != null) return lp.meglerApk();
        }
        int p = id >>> 24;
        if (p == 1) return 1;
        // (Of an APK added to an AssetManager: that one's, whose entry was taken.)
        if (sAnyAdded) {
            final ResTable.Entry e = tableBeneath(id).find(id, impl.mCfg);
            if (e != null && e.src.meglerApk >= 0) return e.src.meglerApk;
        }
        if (p == 0x7f && impl.mPackageTable != null) return impl.mAssets.meglerPackageApk();
        return sLibs[p] != null ? sLibApks[p] : 0;
    }
    /** The table of the shared library of that package name, or null. */
    private static ResTable library(String packageName) {
        if (packageName == null) return null;
        synchronized (sLock) {
            for (ResTable t : sLibs) if (t != null && !t.packages.isEmpty() && packageName.equals(t.packages.get(0).name)) return t;
        }
        return null;
    }

    /** The languages an AssetManager's APKs have resources in, as language tags, the platform's among them (AssetManager.getLocales). */
    static void meglerLocales(AssetManager a, boolean platform, java.util.Set<String> out) {
        loadTables();
        if (platform) out.addAll(sFramework.meglerLocales());
        final ResTable own = a.meglerTable(), t = own != null ? own : a.meglerPlatformOnly() ? null : sApp;
        if (t != null) out.addAll(t.meglerLocales());
    }

    public static Resources getSystem() {
        Resources r = sSystem;
        if (r != null) return r;
        synchronized (sLock) { if (sSystem == null) sSystem = new Resources(AssetManager.meglerForApp()); return sSystem; }
    }
    public final AssetManager getAssets() { return mResourcesImpl.mAssets; }
    public DisplayMetrics getDisplayMetrics() { return mResourcesImpl.mMetrics; }
    public Configuration getConfiguration() { return mResourcesImpl.mConfiguration; }
    public void updateConfiguration(Configuration c, DisplayMetrics m) { mResourcesImpl.updateConfiguration(c, m); }
    public final void flushLayoutCache() {}
    public ResTable.Config meglerConfig() { return mResourcesImpl.mCfg; }

    // ---- raw lookups
    /** The entry's value, references followed (when resolveRefs), into out; false when there is none. */
    public boolean meglerValue(int id, TypedValue out, boolean resolveRefs) {
        final ResourcesImpl i = mResourcesImpl;
        final ResTable.Config cfg = i.mCfg;
        if (!resolveRefs || i.mLoaders.length != 0) return meglerValue(id, out, resolveRefs, cfg);
        Values kept = i.mValues;
        if (kept == null || kept.cfg != cfg) i.mValues = kept = new Values(cfg);
        final ResTable t = table(id);
        if (kept.get(id, t, out)) return true;
        if (!meglerValue(id, out, true, cfg)) return false;
        kept.put(id, t, out);
        return true;
    }
    /*
     * The values found last, each resource's as it is in one configuration with its references followed, as Android's
     * AssetManager2 keeps those it resolved: a page's views name the same few colours and sizes over and over. Each has the
     * table it was found from: another in its place (APKs added, a language's) finds it anew.
     */
    static final class Values {
        final ResTable.Config cfg;
        private final int[] ids = new int[PLACES];
        private final TypedValue[] values = new TypedValue[PLACES];
        private final ResTable[] of = new ResTable[PLACES];
        private static final int PLACES = 512;
        Values(ResTable.Config cfg) { this.cfg = cfg; }
        private static int at(int id) { return ((id * 0x9E3779B1) >>> 12) & (PLACES - 1); }
        synchronized boolean get(int id, ResTable t, TypedValue out) {
            final int h = at(id);
            if (ids[h] != id || of[h] != t || values[h] == null) return false;
            copy(values[h], out);
            return true;
        }
        synchronized void put(int id, ResTable t, TypedValue v) {
            final int h = at(id);
            if (values[h] == null) values[h] = new TypedValue();
            ids[h] = id;
            of[h] = t;
            copy(v, values[h]);
        }
        private static void copy(TypedValue from, TypedValue to) {
            to.setTo(from);
            to.changingConfigurations = from.changingConfigurations;
            to.sourceResourceId = from.sourceResourceId;
        }
    }
    private boolean meglerValue(int id, TypedValue out, boolean resolveRefs, ResTable.Config cfg) {
        int flags = 0;
        for (int depth = 0; depth < 20; depth++) {
            ResTable t = table(id);
            ResTable.Entry e = t.find(id, cfg);
            if (e == null) return false;
            out.resourceId = id;
            flags |= e.specFlags;
            out.changingConfigurations = android.content.pm.ActivityInfo.activityInfoConfigNativeToJava(flags);
            out.assetCookie = mResourcesImpl.mAssets.meglerCookie(id >>> 24, e);
            out.sourceResourceId = id;
            if (e.complex()) { out.type = TypedValue.TYPE_NULL; out.data = 0; out.string = null; out.density = e.density; return true; }
            t.value(e, out);
            out.resourceId = id;
            if (isAccent(id)) { out.type = TypedValue.TYPE_INT_COLOR_ARGB8; out.data = sAccent; out.string = null; return true; }
            if (!resolveRefs || out.type != TypedValue.TYPE_REFERENCE || out.data == 0) return true;
            // (An app's resource that names one of Android 12's system colours means that colour: Android 9 has private
            // resources of its own under those numbers, which no app can name. ResTable.find.)
            if (t != sFramework && megler.SystemColors.has(out.data)) { systemColor(out.data, out); return true; }
            id = out.data;
        }
        return false;
    }
    /** The accent resources' numbers (see the top), found by name once; none when the phone told no accent colour. */
    private static int[] sAccentIds;
    private static int sAccent;
    private static boolean isAccent(int id) {
        int[] ids = sAccentIds;
        if (ids == null) {
            int accent = megler.Native.accentColor();
            sAccent = accent | 0xFF000000;
            java.util.ArrayList<Integer> found = new java.util.ArrayList<>();
            if (accent != 0) {
                for (String n : new String[] { "accent_device_default_light", "accent_device_default_dark", "accent_material_light", "accent_material_dark" }) {
                    int f = sFramework == null ? 0 : sFramework.identifier("android", "color", n);
                    if (f != 0) found.add(f);
                    int a = sApp == null ? 0 : sApp.identifier(null, "color", n);
                    if (a != 0) found.add(a);
                }
            }
            ids = new int[found.size()];
            for (int i = 0; i < ids.length; i++) ids[i] = found.get(i);
            sAccentIds = ids;
        }
        for (int x : ids) if (x == id) return true;
        return false;
    }
    public void getValue(int id, TypedValue out, boolean resolveRefs) throws NotFoundException {
        /*
         * One of Android 12's system colours asked for by the app's code is that colour, as getColor gives it. AndroidX's
         * ResourcesCompat.getColorStateList (ContextCompat's, AppCompatResources') reads the value first, to know whether
         * it is a colour or a file: it was Android 9's private resource under the number -- background_holo_dark for
         * system_accent1_500, the selector control_checkable_material for system_secondary_light, which AndroidX then
         * inflated itself -- and a getDrawable of the number was Android 9's too.
         */
        if (megler.SystemColors.has(id) && !fromResources()) { systemColor(id, out); return; }
        resolvedValue(id, out, resolveRefs);
    }
    /** getValue where the caller has decided what a system colour's number means (getColor, getColorStateList). */
    private void resolvedValue(int id, TypedValue out, boolean resolveRefs) {
        if (meglerValue(id, out, resolveRefs)) return;
        if (megler.SystemColors.has(id)) { systemColor(id, out); return; }
        throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id));
    }
    /** One of Android 12's system colours (megler.SystemColors), as a value. */
    private static void systemColor(int id, TypedValue out) {
        out.type = TypedValue.TYPE_INT_COLOR_ARGB8;
        out.data = megler.SystemColors.color(id);
        out.string = null;
        out.resourceId = id;
        out.assetCookie = 1;
        out.changingConfigurations = 0;
        out.density = 0;
    }
    /** Whether the colour is asked for by the resolution of a resource -- a theme's attribute, a reference in an XML (TypedArray,
     *  megler.ResInflate, a colour state list) -- rather than by the app's code: then a platform number means Android 9's. */
    private static boolean fromResources() {
        StackTraceElement[] stack = new Throwable().getStackTrace();
        for (int i = 1; i < stack.length && i < 8; i++) {
            String c = stack[i].getClassName();
            if (c.equals("android.content.res.Resources")) continue;
            return c.equals("android.content.res.TypedArray") || c.startsWith("megler.Res") || c.equals("android.content.res.ColorStateList");
        }
        return false;
    }
    /** getValue of the resource as a screen of that density has it (0: this one's): a launcher's larger icon. */
    public void getValueForDensity(int id, int density, TypedValue out, boolean resolveRefs) {
        final ResTable.Config cfg = mResourcesImpl.mCfg, other = cfg.withDensity(density);
        if (cfg == other || megler.SystemColors.has(id)) getValue(id, out, resolveRefs);
        else if (!meglerValue(id, out, resolveRefs, other)) throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id));
    }
    public void getValue(String name, TypedValue out, boolean resolveRefs) { int id = getIdentifier(name, "string", null); getValue(id, out, resolveRefs); }

    /** The styles whose parents are being looked up, the last one first (meglerBag). */
    private static final class Under {
        final int id;
        final Under up;
        Under(int id, Under up) { this.id = id; this.up = up; }
        static boolean has(Under u, int id) {
            for (; u != null; u = u.up) if (u.id == id) return true;
            return false;
        }
    }
    /** A bag (style, array, plurals, attr): its items with parents' first; null when the id is not a bag. */
    public Bag meglerBag(int id) { return meglerBag(id, null); }
    /*
     * An app's styles may be each other's parents in a ring: aapt2 makes them without a word. Android's AssetManager2 takes a
     * parent it is already under for none, so each has the items of all, and so here. Deezer's artist page has such styles;
     * it was not opened, after some thousand calls of this one ("stack size 3MB", a Lumia 950 XL, 0.1.0.989).
     */
    private Bag meglerBag(int id, Under under) {
        if (id == 0) return null;
        HashMap<Integer, Bag> cache = bagCache();
        Bag cached = cache.get(id);
        if (cached != null) return cached;
        ResTable t = table(id);
        ResTable.Entry e = t.find(id, mResourcesImpl.mCfg);
        if (e == null || !e.complex()) return null;
        Bag b = new Bag();
        b.flags = e.specFlags;
        // (The platform's Theme.DeviceDefault.Settings by night, as Android 10 and later have it: see the top.)
        final int dark = t == sFramework ? nightDialog(id) : 0;
        final boolean settings = t == sFramework && id == megler.IR.style.Theme_DeviceDefault_Settings;
        if (dark != 0 || settings) b.flags |= Configuration.NATIVE_CONFIG_UI_MODE;
        if (t == sFramework && mResourcesImpl.mCfg.night()) {
            if (dark != 0) {
                b = meglerBag(dark, under);
                b.flags |= Configuration.NATIVE_CONFIG_UI_MODE;
                cache.put(id, b);
                return b;
            }
            if (settings) {
                nightSettings(b);
                cache.put(id, b);
                return b;
            }
        }
        int parent = t.bagParent(e);
        if (parent != 0 && parent != id && !Under.has(under, parent)) {
            Bag pb = meglerBag(parent, new Under(id, under));
            if (pb != null) { b.flags |= pb.flags; for (int i = 0; i < pb.n; i++) b.put(pb.keys[i], pb.types[i], pb.data[i], pb.strings[i], pb.dens[i], pb.of[i]); }
        }
        int n = t.bagCount(e);
        TypedValue v = new TypedValue();
        for (int i = 0; i < n; i++) {
            int name = t.bagItem(e, i, v);
            // (An array's item is keyed by its place, 0x02000000 + its index, as aapt writes it; aapt2 as the platform's own
            // build runs it writes 0 for every item, and the items, keyed alike, were one: Android's own Settings (AOSP 9) read
            // its arrays a single item long -- the battery's bolt, a list preference's entries -- and ended on them. Android
            // reads an array's items in their order, whatever their keys.)
            if (name == 0) name = 0x02000000 | i;
            // (An app's style item that names one of Android 12's system colours is that colour, as in meglerValue.)
            if (t != sFramework && v.type == TypedValue.TYPE_REFERENCE && megler.SystemColors.has(v.data)) {
                v.data = megler.SystemColors.color(v.data);
                v.type = TypedValue.TYPE_INT_COLOR_ARGB8;
                v.string = null;
            }
            // (Words are not broken at hyphens unless an app asks: Android's own since Android 10, where Android 9's styles of text views say NORMAL.)
            if (t == sFramework && name == android.R.attr.hyphenationFrequency) v.data = android.text.Layout.HYPHENATION_FREQUENCY_NONE;
            b.put(name, v.type, v.data, v.string, v.density, id);
        }
        cache.put(id, b);
        return b;
    }
    /*
     * Theme.DeviceDefault.Settings by night, as Android 10 and later define it (core/res/res/values-night/
     * themes_device_defaults.xml): Theme.DeviceDefault's items -- the dark theme -- with the Settings' dark colours over them,
     * the bars not light. Android 9's resources have it light alone; the colours are Android 9's own resources of the same names.
     */
    private void nightSettings(Bag b) {
        Bag pb = meglerBag(megler.IR.style.Theme_DeviceDefault);
        if (pb != null) { b.flags |= pb.flags; for (int i = 0; i < pb.n; i++) b.put(pb.keys[i], pb.types[i], pb.data[i], pb.strings[i], pb.dens[i], pb.of[i]); }
        int ref = TypedValue.TYPE_REFERENCE, bool = TypedValue.TYPE_INT_BOOLEAN, dark = megler.IR.color.primary_dark_device_default_settings;
        b.put(android.R.attr.windowLightStatusBar, bool, 0, null, 0);
        b.put(android.R.attr.navigationBarColor, ref, android.R.color.black, null, 0);
        b.put(android.R.attr.windowLightNavigationBar, bool, 0, null, 0);
        b.put(android.R.attr.colorPrimary, ref, dark, null, 0);
        b.put(android.R.attr.colorPrimaryDark, ref, dark, null, 0);
        b.put(android.R.attr.colorBackground, ref, dark, null, 0);
        // (edge_effect_device_default_dark, Android 10's, is white)
        b.put(android.R.attr.colorEdgeEffect, ref, android.R.color.white, null, 0);
    }
    /*
     * The dark theme that a dialog theme of the platform's Settings is by night, 0 for any other style. (In Android 14 the Settings'
     * plain dialog is dark by night, and its alert is an AppCompat one that follows it; Android 9's Settings asks the platform for both, and
     * the platform has them light alone. A list in such a dialog, whose rows Settings makes in the screen's own theme, was white on white:
     * Display > Sleep.)
     */
    private static int nightDialog(int id) {
        switch (id) {
        case megler.IR.style.Theme_DeviceDefault_Settings_BaseDialog:
        case megler.IR.style.Theme_DeviceDefault_Settings_Dialog: return megler.IR.style.Theme_DeviceDefault_Dialog;
        case megler.IR.style.Theme_DeviceDefault_Settings_Dialog_Alert: return megler.IR.style.Theme_DeviceDefault_Dialog_Alert;
        case megler.IR.style.Theme_DeviceDefault_Settings_Dialog_NoActionBar: return megler.IR.style.Theme_DeviceDefault_Dialog_NoActionBar;
        case megler.IR.style.Theme_DeviceDefault_Settings_Dialog_Presentation: return megler.IR.style.Theme_DeviceDefault_Dialog_Presentation;
        case megler.IR.style.Theme_DeviceDefault_Settings_DialogWhenLarge: return megler.IR.style.Theme_DeviceDefault_DialogWhenLarge;
        case megler.IR.style.Theme_DeviceDefault_Settings_DialogWhenLarge_NoActionBar: return megler.IR.style.Theme_DeviceDefault_DialogWhenLarge_NoActionBar;
        default: return 0;
        }
    }
    /** The implementation's bags by id (ResourcesImpl.mBags: Resources that share it share them, as an AssetManager's). */
    private HashMap<Integer, Bag> bagCache() { ResourcesImpl i = mResourcesImpl; HashMap<Integer, Bag> b = i.mBags; if (b == null) i.mBags = b = new HashMap<>(); return b; }
    /** A bag's items, keyed by attribute (or array index). */
    public static final class Bag {
        /** What it and the styles it is made of differ by, of a configuration (Configuration.NATIVE_CONFIG_*). */
        int flags;
        public int n; public int[] keys = new int[8], types = new int[8], data = new int[8], dens = new int[8]; public CharSequence[] strings = new CharSequence[8];
        /** The style each item is written in (TypedArray.getSourceResourceId). */
        int[] of = new int[8];
        // Megler: where each key is in the arrays (its index + 1; 0 for an empty place), found by hashing, so that put and
        // indexOf do not walk the arrays. See the top of the file.
        private int[] slots = new int[16];
        /** The index of a key, or -(place + 1) of the empty place it would take. */
        private int find(int k) {
            int mask = slots.length - 1, h = ((k * 0x9E3779B1) >>> 12) & mask;
            for (;;) {
                int s = slots[h];
                if (s == 0) return -(h + 1);
                if (keys[s - 1] == k) return s - 1;
                h = (h + 1) & mask;
            }
        }
        void put(int k, int t, int d, CharSequence s, int density) { put(k, t, d, s, density, 0); }
        void put(int k, int t, int d, CharSequence s, int density, int source) {
            int i = find(k);
            if (i >= 0) { types[i] = t; data[i] = d; strings[i] = s; dens[i] = density; of[i] = source; return; }
            if (n == keys.length) { of = java.util.Arrays.copyOf(of, n * 2); keys = java.util.Arrays.copyOf(keys, n * 2); types = java.util.Arrays.copyOf(types, n * 2); data = java.util.Arrays.copyOf(data, n * 2); strings = java.util.Arrays.copyOf(strings, n * 2); dens = java.util.Arrays.copyOf(dens, n * 2); }
            keys[n] = k; types[n] = t; data[n] = d; strings[n] = s; dens[n] = density; of[n] = source; n++;
            if (n * 2 <= slots.length) { slots[-i - 1] = n; return; }
            // more than half full: twice the places, every key put in again
            slots = new int[slots.length * 2];
            for (int j = 0; j < n; j++) slots[-find(keys[j]) - 1] = j + 1;
        }
        public int indexOf(int k) { int i = find(k); return i < 0 ? -1 : i; }
    }

    // ---- names
    public int getIdentifier(String name, String defType, String defPackage) {
        if (name == null) return 0;
        String pkg = defPackage, type = defType, n = name;
        if (n.startsWith("@")) n = n.substring(1);
        int colon = n.indexOf(':');
        if (colon >= 0) { pkg = n.substring(0, colon); n = n.substring(colon + 1); }
        int slash = n.indexOf('/');
        if (slash >= 0) { type = n.substring(0, slash); n = n.substring(slash + 1); }
        if (type == null) return 0;
        try { return Integer.parseInt(n); } catch (NumberFormatException e) {}
        if ("android".equals(pkg)) {
            int id = sFramework.identifier("android", type, n);
            // (Android 12's system colours by name, which Android 9's table has not: React Native's
            // PlatformColor("@android:color/system_accent1_500") and its like find them so.)
            if (id == 0 && "color".equals(type)) id = megler.SystemColors.id(n);
            return id;
        }
        // Megler: a loader's package first (see the top of the file)
        if (mResourcesImpl.mLoaders.length != 0) {
            int fromLoader = loaderIdentifier(pkg, type, n);
            if (fromLoader != 0) return fromLoader;
        }
        // One an app made: what its APKs have, the platform's by its name alone (above) or where none is given.
        if (mResourcesImpl.mAssets.meglerOwn()) {
            int id = appTable().identifier(pkg, type, n);
            return id == 0 && pkg == null ? sFramework.identifier("android", type, n) : id;
        }
        // addAssetPath can also add a same-package resource archive (GMS's locale-filtered resources).
        // Its partial table must not hide styles and attributes still present in the base APK.
        if (pkg == null || pkg.equals(mResourcesImpl.mAssets.meglerPackageName())) {
            int own = appTable().identifier(null, type, n);
            if (own != 0) return own;
        }
        ResTable lib = library(pkg);
        if (lib != null) return lib.identifier(pkg, type, n);
        // (A skin's, or a plugin's of the app's id, added to the app's own: by the name it has.)
        synchronized (sLock) { for (ResTable t : sAdded) if (t.packages.get(0).name.equals(pkg)) { int of = t.identifier(pkg, type, n); if (of != 0) return of; } }
        int id = appTable().identifier(null, type, n);
        if (id == 0 && (pkg == null || "android".equals(pkg))) id = sFramework.identifier("android", type, n);
        return id;
    }
    public String getResourceName(int id) { String t = getResourceTypeName(id), e = getResourceEntryName(id); return getResourcePackageName(id) + ":" + t + "/" + e; }
    public String getResourcePackageName(int id) {
        ResTable t = table(id);
        ResTable.Package p = t.pkg(id);
        if (p == null) throw new NotFoundException("Unable to find resource ID #0x" + Integer.toHexString(id));
        // (A loader's resource is its own package's, as Android names it.)
        ResourcesImpl i = mResourcesImpl;
        return (id >>> 24) == 0x7f && (t == sApp || t == i.mPackageTable) ? i.mAssets.meglerPackageName() : p.name;
    }
    public String getResourceTypeName(int id) { String s = table(id).typeName(id); if (s == null) throw new NotFoundException("Unable to find resource ID #0x" + Integer.toHexString(id)); return s; }
    public String getResourceEntryName(int id) {
        // (A system colour's number asked by the app's code is that colour's name, as its value is that colour: getValue.)
        if (megler.SystemColors.has(id) && !fromResources()) { String n = megler.SystemColors.name(id); if (n != null) return n; }
        String s = table(id).keyName(id, mResourcesImpl.mCfg);
        if (s == null) throw new NotFoundException("Unable to find resource ID #0x" + Integer.toHexString(id));
        return s;
    }

    // ---- values
    private TypedValue value(int id) { TypedValue v = new TypedValue(); getValue(id, v, true); return v; }
    /*
     * Each public entry point of a text, a plural and an array goes to these private ones, as Android's to its ResourcesImpl, and
     * never through another public method an app may override: WeChat 8.0.42's Resources (hy3.e) overrides getTextArray to
     * call getStringArray, which called getTextArray back, and its main thread ended on a StackOverflowError (issue #79).
     */
    public CharSequence getText(int id) { return textOf(id); }
    private CharSequence textOf(int id) {
        TypedValue v = value(id);
        if (v.type == TypedValue.TYPE_STRING) return v.string;
        CharSequence s = v.coerceToString();
        if (s != null) return s;
        throw new NotFoundException("String resource ID #0x" + Integer.toHexString(id));
    }
    public CharSequence getText(int id, CharSequence def) { try { return id != 0 ? getText(id) : def; } catch (NotFoundException e) { return def; } }
    public String getString(int id) { return getText(id).toString(); }
    public String getString(int id, Object... args) { return String.format(mResourcesImpl.mConfiguration.locale, getString(id), args); }
    public CharSequence getQuantityText(int id, int quantity) {
        Bag b = meglerBag(id);
        if (b == null) return textOf(id);
        /*
         * The form the language has for this number: "1 минута, 2 минуты, 5 минут" are Russian's one, few and many, and Arabic has six. Up to 0.1.0.1046 every language had English's two, and a
         * Russian app's "5 минут" was its form for fractions, "минуты".
         */
        final int key;
        switch (mResourcesImpl.meglerPlural(quantity)) {
        case android.icu.text.PluralRules.KEYWORD_ZERO: key = 0x01000005; break;
        case android.icu.text.PluralRules.KEYWORD_ONE: key = 0x01000006; break;
        case android.icu.text.PluralRules.KEYWORD_TWO: key = 0x01000007; break;
        case android.icu.text.PluralRules.KEYWORD_FEW: key = 0x01000008; break;
        case android.icu.text.PluralRules.KEYWORD_MANY: key = 0x01000009; break;
        default: key = 0x01000004; break;
        }
        int i = b.indexOf(key);
        if (i < 0) i = b.indexOf(0x01000004);
        if (i < 0 && b.n > 0) i = 0;
        if (i < 0) throw new NotFoundException("Plural resource ID #0x" + Integer.toHexString(id));
        return itemText(b, i);
    }
    private CharSequence itemText(Bag b, int i) {
        if (b.types[i] == TypedValue.TYPE_STRING) return b.strings[i];
        if (b.types[i] == TypedValue.TYPE_REFERENCE) return textOf(b.data[i]);
        return TypedValue.coerceToString(b.types[i], b.data[i]);
    }
    public String getQuantityString(int id, int quantity) { return getQuantityText(id, quantity).toString(); }
    public String getQuantityString(int id, int quantity, Object... args) { return String.format(mResourcesImpl.mConfiguration.locale, getQuantityString(id, quantity), args); }
    public CharSequence[] getTextArray(int id) { return textArrayOf(id); }
    private CharSequence[] textArrayOf(int id) {
        Bag b = meglerBag(id);
        if (b == null) throw new NotFoundException("Text array resource ID #0x" + Integer.toHexString(id));
        CharSequence[] r = new CharSequence[b.n];
        for (int i = 0; i < b.n; i++) r[i] = itemString(b, i);
        return r;
    }
    /** An array's item where it is a text; null for a number, a colour or @null, as Android's (its getResourceTextArray). */
    private CharSequence itemString(Bag b, int i) {
        if (b.types[i] == TypedValue.TYPE_STRING) return b.strings[i];
        if (b.types[i] != TypedValue.TYPE_REFERENCE || b.data[i] == 0) return null;
        final TypedValue v = new TypedValue();
        return meglerValue(b.data[i], v, true) && v.type == TypedValue.TYPE_STRING ? v.string : null;
    }
    public String[] getStringArray(int id) { CharSequence[] t = textArrayOf(id); String[] r = new String[t.length]; for (int i = 0; i < t.length; i++) r[i] = t[i] == null ? null : t[i].toString(); return r; }
    public int[] getIntArray(int id) {
        Bag b = meglerBag(id);
        if (b == null) throw new NotFoundException("Int array resource ID #0x" + Integer.toHexString(id));
        int[] r = new int[b.n];
        // (What is no number is 0.)
        final TypedValue v = new TypedValue();
        for (int i = 0; i < b.n; i++) {
            int type = b.types[i], data = b.data[i];
            if (type == TypedValue.TYPE_REFERENCE) { if (data == 0 || !meglerValue(data, v, true)) continue; type = v.type; data = v.data; }
            if (type >= TypedValue.TYPE_FIRST_INT && type <= TypedValue.TYPE_LAST_INT) r[i] = data;
        }
        return r;
    }
    public TypedArray obtainTypedArray(int id) {
        Bag b = meglerBag(id);
        if (b == null) throw new NotFoundException("Array resource ID #0x" + Integer.toHexString(id));
        TypedArray a = new TypedArray(this, null, b.n);
        for (int i = 0; i < b.n; i++) {
            TypedValue v = new TypedValue();
            v.type = b.types[i]; v.data = b.data[i]; v.string = b.strings[i]; v.density = b.dens[i];
            if (v.type == TypedValue.TYPE_REFERENCE && v.data != 0) { int ref = v.data; if (meglerValue(ref, v, true)) { if (v.type == TypedValue.TYPE_NULL) { v.type = TypedValue.TYPE_REFERENCE; v.data = ref; } } }
            a.set(i, v);
        }
        return a;
    }
    public int getInteger(int id) { TypedValue v = value(id); if (v.type >= TypedValue.TYPE_FIRST_INT && v.type <= TypedValue.TYPE_LAST_INT) return v.data; throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " type #0x" + Integer.toHexString(v.type) + " is not valid"); }
    public boolean getBoolean(int id) { TypedValue v = value(id); if (v.type >= TypedValue.TYPE_FIRST_INT && v.type <= TypedValue.TYPE_LAST_INT) return v.data != 0; throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " is not a boolean"); }
    public float getFloat(int id) { TypedValue v = value(id); if (v.type == TypedValue.TYPE_FLOAT) return v.getFloat(); throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " is not a float"); }
    public float getDimension(int id) { TypedValue v = value(id); if (v.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimension(v.data, mResourcesImpl.mMetrics); throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " type #0x" + Integer.toHexString(v.type) + " is not valid"); }
    public int getDimensionPixelOffset(int id) { TypedValue v = value(id); if (v.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimensionPixelOffset(v.data, mResourcesImpl.mMetrics); throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " is not a dimension"); }
    public int getDimensionPixelSize(int id) { TypedValue v = value(id); if (v.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimensionPixelSize(v.data, mResourcesImpl.mMetrics); throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " is not a dimension"); }
    public float getFraction(int id, int base, int pbase) { TypedValue v = value(id); if (v.type == TypedValue.TYPE_FRACTION) return TypedValue.complexToFraction(v.data, base, pbase); throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " is not a fraction"); }
    @Deprecated public int getColor(int id) { return getColor(id, null); }
    public int getColor(int id, Theme theme) {
        if (megler.SystemColors.has(id) && !fromResources()) return megler.SystemColors.color(id);
        TypedValue v = new TypedValue();
        resolvedValue(id, v, true);
        if (v.type >= TypedValue.TYPE_FIRST_INT && v.type <= TypedValue.TYPE_LAST_INT) return v.data;
        if (v.type == TypedValue.TYPE_ATTRIBUTE && theme != null) {
            TypedValue r = new TypedValue();
            if (theme.resolveAttribute(v.data, r, true)) {
                if (r.type >= TypedValue.TYPE_FIRST_INT && r.type <= TypedValue.TYPE_LAST_INT) return r.data;
                if (r.type == TypedValue.TYPE_STRING) return loadColorStateList(r, r.resourceId != 0 ? r.resourceId : id, theme).getDefaultColor();
                if (r.type == TypedValue.TYPE_REFERENCE && r.data != 0) return getColor(r.data, theme);
                throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " type #0x" + Integer.toHexString(r.type) + " is not valid");
            }
        }
        if (v.type == TypedValue.TYPE_STRING) return loadColorStateList(v, id, theme).getDefaultColor();
        throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " type #0x" + Integer.toHexString(v.type) + " is not valid");
    }
    @Deprecated public ColorStateList getColorStateList(int id) { return getColorStateList(id, null); }
    public ColorStateList getColorStateList(int id, Theme theme) {
        if (megler.SystemColors.has(id) && !fromResources()) return ColorStateList.valueOf(megler.SystemColors.color(id));
        TypedValue v = new TypedValue();
        resolvedValue(id, v, true);
        if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) return ColorStateList.valueOf(v.data);
        if (v.type == TypedValue.TYPE_ATTRIBUTE && theme != null) {
            TypedValue r = new TypedValue();
            if (theme.resolveAttribute(v.data, r, true)) {
                if (r.type >= TypedValue.TYPE_FIRST_INT && r.type <= TypedValue.TYPE_LAST_INT) return ColorStateList.valueOf(r.data);
                if (r.type == TypedValue.TYPE_STRING) return loadColorStateList(r, r.resourceId != 0 ? r.resourceId : id, theme);
                if (r.type == TypedValue.TYPE_REFERENCE && r.data != 0) return getColorStateList(r.data, theme);
                throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " type #0x" + Integer.toHexString(r.type) + " is not a color");
            }
        }
        return loadColorStateList(v, id, theme);
    }
    /** A colour value: an int, or a colour XML file (a selector). */
    public ColorStateList loadColorStateList(TypedValue v, int id, Theme theme) {
        if (v.type >= TypedValue.TYPE_FIRST_INT && v.type <= TypedValue.TYPE_LAST_INT) return ColorStateList.valueOf(v.data);
        if (v.type != TypedValue.TYPE_STRING || v.string == null) throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " is not a color");
        HashMap<Integer, ColorStateList> cache = mResourcesImpl.mColorCache;
        ColorStateList c = theme == null ? cache.get(id) : null;
        if (c != null) return c;
        String file = v.string.toString();
        try {
            XmlResourceParser p = meglerXml(file, (v.resourceId != 0 ? v.resourceId : id));
            c = megler.ResInflate.colorStateList(this, p, theme);
            c.meglerChanges(v.changingConfigurations);
        } catch (Exception e) {
            throw new NotFoundException("File " + file + " from color state list resource ID #0x" + Integer.toHexString(id), e);
        }
        if (theme == null && id != 0) cache.put(id, c);
        return c;
    }

    // ---- drawables
    @Deprecated public Drawable getDrawable(int id) { return getDrawable(id, null); }
    public Drawable getDrawable(int id, Theme theme) { return getDrawableForDensity(id, 0, theme); }
    @Deprecated public Drawable getDrawableForDensity(int id, int density) { return getDrawableForDensity(id, density, null); }
    /** The picture a screen of that density has (0: this one's), as large as it would be there: a launcher's icon for a larger place. */
    public Drawable getDrawableForDensity(int id, int density, Theme theme) {
        TypedValue v = new TypedValue();
        getValueForDensity(id, density, v, true);
        return loadDrawable(v, id, density, theme);
    }
    /** A drawable value: a colour, an image file, or a drawable XML file; all that come from one resource have one constant state (Drawable.Same). */
    public Drawable loadDrawable(TypedValue v, int id, Theme theme) { return loadDrawable(v, id, 0, theme); }
    /** As that, of the value a screen of `density` has (getValueForDensity), as Android's ResourcesImpl: that density is taken for this screen's, and the picture not scaled to this one's. */
    public Drawable loadDrawable(TypedValue v, int id, int density, Theme theme) {
        final int own = mResourcesImpl.mMetrics.densityDpi;
        final boolean kept = density == 0 || v.density == own;
        if (density > 0 && v.density > 0 && v.density != TypedValue.DENSITY_NONE) v.density = v.density == density ? own : v.density * own / density;
        final Drawable d = meglerLoadDrawable(v, id, density, kept, theme);
        final int from = v.resourceId != 0 ? v.resourceId : id;
        if (d == null || from == 0 || !kept) return d;
        final android.util.SparseArray<java.lang.ref.WeakReference<Drawable.Same>> all = mResourcesImpl.mMeglerSame;
        synchronized (all) {
            final java.lang.ref.WeakReference<Drawable.Same> was = all.get(from);
            Drawable.Same same = was == null ? null : was.get();
            if (same == null) all.put(from, new java.lang.ref.WeakReference<>(same = new Drawable.Same()));
            d.meglerSame(same);
        }
        return d;
    }
    private Drawable meglerLoadDrawable(TypedValue v, int id, int density, boolean kept, Theme theme) {
        if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            Drawable p = meglerPreloaded(ResourcesImpl.sPreloadedColorDrawables, v.data, theme);
            if (p == null) p = new android.graphics.drawable.ColorDrawable(v.data);
            if (v.changingConfigurations != -1) p.setChangingConfigurations(v.changingConfigurations);
            return p;
        }
        if (v.type == TypedValue.TYPE_ATTRIBUTE && theme != null) { TypedValue r = new TypedValue(); if (theme.resolveAttribute(v.data, r, true)) return loadDrawable(r, r.resourceId, theme); }
        if (v.type != TypedValue.TYPE_STRING || v.string == null) {
            if (v.type == TypedValue.TYPE_NULL) return null;
            throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " type #0x" + Integer.toHexString(v.type) + " is not valid");
        }
        int rid = v.resourceId != 0 ? v.resourceId : id;
        HashMap<Integer, Drawable.ConstantState> cache = mResourcesImpl.mDrawableCache;
        Drawable.ConstantState cs = kept ? cache.get(rid) : null;
        if (cs != null) return cs.newDrawable(this, theme);
        android.util.LongSparseArray<Drawable.ConstantState>[] preloaded = ResourcesImpl.sPreloadedDrawables;
        int dir = mResourcesImpl.mConfiguration.getLayoutDirection();
        if (kept && preloaded != null && dir >= 0 && dir < preloaded.length) {
            Drawable p = meglerPreloaded(preloaded[dir], (((long) v.assetCookie) << 32) | v.data, theme);
            if (p != null) return p;
        }
        String file = v.string.toString();
        Drawable d;
        try {
            if (file.endsWith(".xml") && "color".equals(table(rid).typeName(rid))) d = ofColours(v, rid, file, theme);
            else if (file.endsWith(".xml")) {
                final XmlResourceParser p = meglerXml(file, rid);
                // (What it names is of that density too: the layers of an icon.)
                ((XmlBlock.Parser) p).meglerDensity = density;
                d = megler.ResInflate.drawable(this, p, theme);
                if (theme != null && rid >>> 24 == 0x7f && mResourcesImpl.mCfg.night() && "com.android.settings".equals(mResourcesImpl.mAssets.meglerPackageName())) nightIcon(d, theme);
            }
            else d = megler.ResInflate.image(this, meglerFile(file, rid), file, v.density);
        } catch (NotFoundException e) { throw e; }
        // (One that names itself, too.)
        catch (Exception | StackOverflowError e) {
            NotFoundException n = new NotFoundException("File " + file + " from drawable resource ID #0x" + Integer.toHexString(id));
            n.initCause(e);
            throw n;
        }
        if (d != null && v.changingConfigurations != -1) d.setChangingConfigurations(d.getChangingConfigurations() | v.changingConfigurations);
        if (d != null && kept && !file.endsWith(".xml")) { Drawable.ConstantState s = d.getConstantState(); if (s != null) cache.put(rid, s); }
        return d;
    }
    /** A colour's file as a drawable -- android:background="@color/..." of a list of colours --: one that shows its colour for the state (since Android 10); one of another kind of file as that is. */
    private Drawable ofColours(TypedValue v, int id, String file, Theme theme) {
        try { return new android.graphics.drawable.ColorStateListDrawable(loadColorStateList(v, id, theme)); }
        catch (NotFoundException e) {
            try { return megler.ResInflate.drawable(this, meglerXml(file, id), theme); } catch (Exception other) { throw e; }
        }
    }
    /* Android's own Settings by night: see the top. (The arrow of a screen's "Advanced" is one, of black at 54 %, a light theme's icons: a tint only
       weakens a path, so its is stronger by what the path is weaker. An icon the app gives a tint of its own keeps that.
       The line is the upright one before a row's switch, a shape of black at 39 %: the text's colour at 12 % by night, as the theme's own dividers.) */
    private static void nightIcon(Drawable d, Theme theme) {
        if (d instanceof android.graphics.drawable.GradientDrawable) {
            ColorStateList solid = ((android.graphics.drawable.GradientDrawable) d).getColor();
            int line = solid == null || solid.isStateful() ? 0 : solid.getDefaultColor();
            if (line >>> 24 == 0 || (line & 0xffffff) != 0) return;
            TypedArray a = theme.obtainStyledAttributes(new int[] { android.R.attr.colorForeground });
            int text = a.getColor(0, 0);
            a.recycle();
            if (text != 0) ((android.graphics.drawable.GradientDrawable) d).setColor(text & 0xffffff | 0x1f000000);
            return;
        }
        int black = d instanceof android.graphics.drawable.VectorDrawable ? ((android.graphics.drawable.VectorDrawable) d).meglerBlack() : 0;
        if (black == 0) return;
        TypedArray a = theme.obtainStyledAttributes(new int[] { android.R.attr.colorControlNormal });
        ColorStateList icons = a.getColorStateList(0);
        a.recycle();
        if (icons != null) d.setTintList(black == 255 ? icons : icons.withAlpha(Math.min(255, (icons.getDefaultColor() >>> 24) * 255 / black)));
    }
    /** A preloaded drawable of that key, made for these resources and given the theme, as ResourcesImpl.loadDrawable does; null when there is none. */
    private Drawable meglerPreloaded(android.util.LongSparseArray<Drawable.ConstantState> preloaded, long key, Theme theme) {
        Object o = preloaded != null ? preloaded.get(key) : null;
        if (!(o instanceof Drawable.ConstantState)) return null;
        Drawable d = ((Drawable.ConstantState) o).newDrawable(this);
        if (d != null && theme != null && d.canApplyTheme()) {
            d = d.mutate();
            d.applyTheme(theme);
        }
        return d;
    }
    public Drawable meglerInflateDrawable(org.xmlpull.v1.XmlPullParser p, Theme t) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        return megler.ResInflate.drawable(this, p, t);
    }
    public android.graphics.Movie getMovie(int id) {
        try (java.io.InputStream in = openRawResource(id)) { return android.graphics.Movie.decodeStream(in); } catch (java.io.IOException e) { return null; }
    }

    // ---- files
    /** The bytes of a file in the APK that holds resource id (res/...). */
    public byte[] meglerFile(String path, int id) {
        int apk = apkOf(id);
        byte[] d = megler.Native.readApkFile(apk, path);
        if (d == null && apk == 0) {
            // a split APK may hold it
            for (int k = 2; k < splitsEnd() && d == null; k++) d = megler.Native.readApkFile(k, path);
        }
        // and another package's split (Google Play services': a density's pictures are in its split alone), as the app's own
        if (d == null && apk != 0 && apk == mResourcesImpl.mAssets.meglerPackageApk())
            for (int s : mResourcesImpl.mAssets.meglerPackageSplits()) if ((d = megler.Native.readApkFile(s, path)) != null) break;
        if (d == null) throw new NotFoundException("File " + path + " not found (resource ID #0x" + Integer.toHexString(id) + ")");
        return d;
    }
    /** The core's number of the APK that has the file of resource id: apkOf(id), else the package's split that has it (meglerFile). */
    private int fileApk(String path, int id) {
        int apk = apkOf(id);
        if (apk == 0 || apk != mResourcesImpl.mAssets.meglerPackageApk() || megler.Native.apkFileLength(apk, path) >= 0) return apk;
        for (int s : mResourcesImpl.mAssets.meglerPackageSplits()) if (megler.Native.apkFileLength(s, path) >= 0) return s;
        return apk;
    }
    /*
     * The last few XML files, read and taken apart once, as Android's ResourcesImpl keeps four: the rows of a list are one layout,
     * inflated for each of them, which was read out of the APK each time.
     */
    private XmlBlock xmlBlock(String path, int id) throws org.xmlpull.v1.XmlPullParserException {
        final ResourcesImpl i = mResourcesImpl;
        if (i.mLoaders.length != 0) return new XmlBlock(meglerFile(path, id), path);
        final XmlBlock[] kept = i.mXml;
        final int apk = apkOf(id);
        synchronized (kept) {
            for (int k = 0; k < kept.length; k++) if (kept[k] != null && i.mXmlApk[k] == apk && kept[k].path.equals(path)) return kept[k];
        }
        final byte[] file = meglerFile(path, id);
        final XmlBlock x = new XmlBlock(file, path);
        if (file.length <= 65536) synchronized (kept) {
            final int at = i.mXmlAt++ & (kept.length - 1);
            kept[at] = x;
            i.mXmlApk[at] = apk;
        }
        return x;
    }
    public XmlResourceParser meglerXml(String path, int id) {
        try {
            XmlBlock.Parser p = xmlBlock(path, id).newParser();
            p.mRes = this;
            p.meglerSource = id;
            p.meglerPlatform = (id >>> 24) == 1;
            // (A shared library's XML names its own resources with package 0: the id its resources were given here.)
            if ((id >>> 24) > 1) p.meglerPackageId = id >>> 24;
            return p;
        } catch (org.xmlpull.v1.XmlPullParserException e) { throw new NotFoundException(e.getMessage()); }
    }
    public XmlResourceParser getXml(int id) { return getLayoutOrXml(id, "xml"); }
    public XmlResourceParser getLayout(int id) { return getLayoutOrXml(id, "layout"); }
    public XmlResourceParser getAnimation(int id) { return getLayoutOrXml(id, "anim"); }
    private XmlResourceParser getLayoutOrXml(int id, String type) {
        TypedValue v = new TypedValue();
        getValue(id, v, true);
        if (v.type != TypedValue.TYPE_STRING) throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " type #0x" + Integer.toHexString(v.type) + " is not valid");
        return meglerXml(v.string.toString(), v.resourceId != 0 ? v.resourceId : id);
    }
    public InputStream openRawResource(int id) { TypedValue v = new TypedValue(); return openRawResource(id, v); }
    public InputStream openRawResource(int id, TypedValue v) {
        getValue(id, v, true);
        if (v.type != TypedValue.TYPE_STRING) throw new NotFoundException("Resource ID #0x" + Integer.toHexString(id) + " is not a file");
        return new AssetManager.BytesAssetStream(meglerFile(v.string.toString(), v.resourceId != 0 ? v.resourceId : id));
    }
    public AssetFileDescriptor openRawResourceFd(int id) {
        TypedValue v = new TypedValue();
        getValue(id, v, true);
        String path = v.string.toString();
        int apk = fileApk(path, v.resourceId != 0 ? v.resourceId : id);
        long fdoff = megler.Native.apkFileFd(apk, path);
        if (fdoff == -1) throw new NotFoundException("File " + path + " is compressed and cannot be opened as a file descriptor");
        java.io.FileDescriptor fd = megler.Fd.made((int) (fdoff >>> 40));
        return new AssetFileDescriptor(path, fd, fdoff & 0xFFFFFFFFFFL, megler.Native.apkFileLength(apk, path));
    }
    /** A font file of the APK that holds resource id: one however often it is asked for, read when it is needed (megler.FontFace). */
    public megler.FontFace meglerFont(String file, int id) { return megler.FontFace.ofApk(fileApk(file, id), file, () -> meglerFile(file, id)); }
    public Typeface getFont(int id) {
        HashMap<Integer, Typeface> cache = mResourcesImpl.mFontCache;
        Typeface t = cache.get(id);
        if (t != null) return t;
        TypedValue v = new TypedValue();
        getValue(id, v, true);
        String file = v.string == null ? "" : v.string.toString();
        if (file.endsWith(".xml")) {
            t = megler.ResInflate.fontFamily(this, meglerXml(file, id));
            if (t == null) throw new NotFoundException("Font resource ID #0x" + Integer.toHexString(id) + " could not be retrieved.");
        } else {
            final megler.FontFace f = meglerFont(file, id);
            /* (A family's name in a string: no font of the app's, each time it is asked for.) */
            if (!f.isFont()) throw new NotFoundException("Font resource ID #0x" + Integer.toHexString(id) + " could not be retrieved.");
            t = Typeface.meglerFrom(f);
        }
        cache.put(id, t);
        return t;
    }

    // ---- animations (megler.ResInflate)
    public android.view.animation.Animation meglerLoadAnimation(int id) { return megler.ResInflate.animation(this, getAnimation(id)); }

    // ---- themes and attributes
    public final Theme newTheme() {
        Theme t = new Theme();
        synchronized (mThemeRefs) {
            // (Those gone are dropped as the list grows, as in ResourcesImpl's list.)
            if (mThemeRefs.size() >= 32 && (mThemeRefs.size() & 31) == 0) mThemeRefs.removeIf(r -> r.get() == null);
            mThemeRefs.add(new java.lang.ref.WeakReference<>(t));
        }
        return t;
    }
    public TypedArray obtainAttributes(android.util.AttributeSet set, int[] attrs) { return new Theme().obtainStyledAttributes(set, attrs, 0, 0, false); }
    public int getConfigurationChangesMegler() { return 0; }

    /**
     * A theme: attribute values from the styles applied to it, each later style overriding (or not, without force). Its values
     * are read without a lock and changed under the theme's own, as Android's ThemeImpl changes them under its key: apps make
     * themes on several threads, and one copied (setTo) while another thread applied a style to it threw
     * ConcurrentModificationException from HashMap.putAll -- Instagram's main thread ended so at its tab buttons.
     */
    /*
     * A theme's values by their attributes' numbers. One that others may see is never changed: a style is put on a copy, which
     * then takes its place, so that it is read without a lock, and a theme made of another (setTo: a ContextThemeWrapper's,
     * one for each view with android:theme) has the same one until a style is put on it. It was a ConcurrentHashMap by
     * Integer, copied item by item, twice: a page of AIDA64's with some thirty texts took an iPhone 4 ten seconds, a quarter
     * of all it allocated being Integers to look attributes up by.
     */
    static final class Attrs {
        static final Attrs NONE = new Attrs(null, 0);
        private final int[] keys;
        final TypedValue[] values;
        int n;
        /** What `was` has, with room for `more`. */
        Attrs(Attrs was, int more) {
            final int have = was != null ? was.n : 0;
            int places = 16;
            while (places < (have + more) * 2) places <<= 1;
            if (was != null && was.keys.length >= places) { keys = was.keys.clone(); values = was.values.clone(); n = have; return; }
            keys = new int[places];
            values = new TypedValue[places];
            if (have != 0) for (int i = 0; i < was.keys.length; i++) if (was.values[i] != null) put(at(was.keys[i]), was.keys[i], was.values[i]);
        }
        /** Where a key is, or the empty place it would take: at most half of them are taken. */
        int at(int key) {
            final int mask = keys.length - 1;
            int h = ((key * 0x9E3779B1) >>> 12) & mask;
            while (values[h] != null && keys[h] != key) h = (h + 1) & mask;
            return h;
        }
        TypedValue get(int key) { return values[at(key)]; }
        void put(int at, int key, TypedValue v) {
            if (values[at] == null) { keys[at] = key; n++; }
            values[at] = v;
        }
    }

    public final class Theme {
        private volatile Attrs mAttrs = Attrs.NONE;
        private int mKey;
        private final java.util.ArrayList<int[]> mApplied = new java.util.ArrayList<>();
        Theme() {}
        public Resources getResources() { return Resources.this; }
        /* (The same styles put on the same resources in the same order.) */
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Theme) || ((Theme) o).getResources() != getResources() || ((Theme) o).mKey != mKey) return false;
            final java.util.ArrayList<int[]> a, b;
            synchronized (this) { a = new java.util.ArrayList<>(mApplied); }
            synchronized (o) { b = new java.util.ArrayList<>(((Theme) o).mApplied); }
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) if (!java.util.Arrays.equals(a.get(i), b.get(i))) return false;
            return true;
        }
        @Override public int hashCode() { return mKey; }
        public void applyStyle(int resId, boolean force) {
            if (resId == 0) return;
            Bag b = meglerBag(resId);
            if (b == null) return;
            synchronized (this) { applyBag(resId, b, force); }
        }
        private void applyBag(int resId, Bag b, boolean force) {
            mApplied.add(new int[] { resId, force ? 1 : 0 });
            mFlags |= b.flags;
            final Attrs next = new Attrs(mAttrs, b.n);
            for (int i = 0; i < b.n; i++) {
                final int at = next.at(b.keys[i]);
                if (!force && next.values[at] != null) continue;
                TypedValue v = new TypedValue();
                v.type = b.types[i]; v.data = b.data[i]; v.string = b.strings[i]; v.density = b.dens[i];
                v.changingConfigurations = b.flags;   /* (as the table has them) */
                next.put(at, b.keys[i], v);
            }
            mAttrs = next;
            mKey = mKey * 31 + resId;
        }
        public void setTo(Theme o) {
            if (o == this) return;
            Attrs attrs;
            java.util.ArrayList<int[]> applied;
            int key, flags;
            synchronized (o) {
                flags = o.mFlags;
                attrs = o.mAttrs;
                applied = new java.util.ArrayList<>(o.mApplied);
                key = o.mKey;
            }
            synchronized (this) {
                mAttrs = attrs;
                mApplied.clear();
                mApplied.addAll(applied);
                mKey = key;
                mFlags = flags;
            }
        }
        /**
         * As Android's: the styles applied to the theme, in their order and with their force, applied again to its Resources as
         * they are now -- their configuration, and the implementation setImpl gave them. It did nothing.
         */
        public synchronized void rebase() {
            java.util.ArrayList<int[]> applied = new java.util.ArrayList<>(mApplied);
            mAttrs = Attrs.NONE;
            mApplied.clear();
            mKey = 0;
            mFlags = 0;
            for (int[] a : applied) applyStyle(a[0], a[1] != 0);
        }
        @Override public String toString() {
            String probe = System.getenv("TL_RES_PROBE");
            if (probe != null) for (String x : probe.split(",")) { int id = (int) Long.parseLong(x.replace("0x", ""), 16); ResTable t = table(id); ResTable.Entry e = t.find(id, mResourcesImpl.mCfg); android.util.Log.d("ResProbe", x + ": " + t.meglerDescribe(id) + " table " + (t == sFramework ? "framework" : "app") + " entry " + (e == null ? "null" : "complex=" + e.complex() + " parent=0x" + Integer.toHexString(e.complex() ? t.bagParent(e) : 0) + " count=" + (e.complex() ? t.bagCount(e) : 0)) + " bag " + (meglerBag(id) == null ? "null" : meglerBag(id).n)); } StringBuilder b = new StringBuilder("Theme{"); for (int[] a : mApplied) { Bag g = meglerBag(a[0]); b.append("0x").append(Integer.toHexString(a[0])).append('(').append(g == null ? "missing" : g.n + " attrs").append(") "); } return b.append(mAttrs.n).append(" attrs}").toString(); }
        /** What the styles in it differ by (Configuration.NATIVE_CONFIG_*). */
        private int mFlags;
        public int getChangingConfigurations() { return android.content.pm.ActivityInfo.activityInfoConfigNativeToJava(mFlags); }
        public int[] getAttributeResolutionStack(int defStyleAttr, int defStyleRes, int explicitStyleRes) { return new int[0]; }
        public int getExplicitStyle(android.util.AttributeSet set) { return set == null ? 0 : set.getStyleAttribute(); }
        public void dump(int priority, String tag, String prefix) {}
        public Drawable getDrawable(int id) { return Resources.this.getDrawable(id, this); }
        public int meglerKey() { return mKey; }
        /** The attribute's value in this theme, attributes followed, and references when resolveRefs. */
        public boolean resolveAttribute(int attr, TypedValue out, boolean resolveRefs) {
            final Attrs own = mAttrs;
            TypedValue v = own.get(attr);
            int flags = v != null ? v.changingConfigurations : 0;
            for (int depth = 0; v != null && v.type == TypedValue.TYPE_ATTRIBUTE && depth < 20; depth++) { v = own.get(v.data); if (v != null) flags |= v.changingConfigurations; }
            if (v == null || v.type == TypedValue.TYPE_ATTRIBUTE) return false;    /* (a chain with no end: unresolved, as Android has it) */
            out.setTo(v);
            out.resourceId = 0;
            flags = android.content.pm.ActivityInfo.activityInfoConfigNativeToJava(flags);
            out.changingConfigurations = flags;
            if (resolveRefs && out.type == TypedValue.TYPE_REFERENCE && out.data != 0) {
                int ref = out.data;
                if (meglerValue(ref, out, true)) {
                    out.changingConfigurations |= flags;
                    if (out.type == TypedValue.TYPE_NULL) { out.type = TypedValue.TYPE_REFERENCE; out.data = ref; out.resourceId = ref; }
                } else { out.type = TypedValue.TYPE_REFERENCE; out.data = ref; out.resourceId = ref; }
            } else if (out.type == TypedValue.TYPE_REFERENCE) out.resourceId = out.data;
            return true;
        }
        public TypedArray obtainStyledAttributes(int[] attrs) { return obtainStyledAttributes(null, attrs, 0, 0); }
        public TypedArray obtainStyledAttributes(int resId, int[] attrs) throws NotFoundException {
            TypedArray a = obtainStyledAttributes(null, attrs, 0, resId);
            return a;
        }
        public TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs, int defStyleAttr, int defStyleRes) { return obtainStyledAttributes(set, attrs, defStyleAttr, defStyleRes, true); }
        /**
         * As AttributeResolution::ApplyStyle: for each attribute, the XML's value, else the style named in the XML, else the default
         * style the theme gives for defStyleAttr, else defStyleRes, else the theme's own value; then attribute references are resolved in
         * this theme and plain references to simple values followed.
         */
        TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs, int defStyleAttr, int defStyleRes, boolean useTheme) {
            TypedArray a = new TypedArray(Resources.this, useTheme ? this : null, attrs.length);
            XmlBlock.Parser xp = set instanceof XmlBlock.Parser ? (XmlBlock.Parser) set : null;
            Bag xmlStyle = null, defStyle = null;
            if (set != null) {
                int st = set.getStyleAttribute();
                if (st != 0 && xp != null && xp.meglerStyleIsAttr()) { TypedValue r = new TypedValue(); st = useTheme && resolveAttribute(st, r, false) && r.type == TypedValue.TYPE_REFERENCE ? r.data : 0; }
                if (st != 0) xmlStyle = meglerBag(st);
            }
            if (useTheme && defStyleAttr != 0) {
                TypedValue v = new TypedValue();
                if (resolveAttribute(defStyleAttr, v, false) && (v.type == TypedValue.TYPE_REFERENCE)) defStyle = meglerBag(v.data);
            }
            if (defStyle == null && defStyleRes != 0) defStyle = meglerBag(defStyleRes);
            // the XML's attributes by resource id
            int[] xmlIdx = null;
            final int n = set != null ? set.getAttributeCount() : 0;
            if (n > 0) {
                // (The parser's own array, one for all that is asked of it; attributes asked for in rising order, as aapt writes
                // a styleable, are looked for by halving: a view asks for a hundred, of which its tag has five.)
                xmlIdx = xp != null ? xp.meglerPlaces(attrs.length) : new int[attrs.length];
                java.util.Arrays.fill(xmlIdx, 0, attrs.length, -1);
                final boolean rising = n > 2 && rising(attrs);
                for (int i = 0; i < n; i++) {
                    int rid = set.getAttributeNameResource(i);
                    if (rid == 0) {
                        // a text parser (no compiled ids): match android attributes by name
                        if (xp == null) { String nm = set.getAttributeName(i); int id = nm == null ? 0 : sFramework.identifier("android", "attr", nm); if (id != 0) rid = id; }
                        if (rid == 0) continue;
                    }
                    if (rising) { final int k = java.util.Arrays.binarySearch(attrs, rid); if (k >= 0) xmlIdx[k] = i; continue; }
                    for (int k = 0; k < attrs.length; k++) if (attrs[k] == rid) { xmlIdx[k] = i; break; }
                }
            }
            TypedValue v = new TypedValue(), r = null;
            final Attrs own = mAttrs;
            for (int k = 0; k < attrs.length; k++) {
                int attr = attrs[k];
                boolean found = false;
                v.type = TypedValue.TYPE_NULL; v.data = 0; v.string = null; v.resourceId = 0; v.density = 0; v.sourceResourceId = 0;
                int flags = 0;
                if (xmlIdx != null && xmlIdx[k] >= 0) {
                    int i = xmlIdx[k];
                    if (xp != null) xp.getAttributeTypedValue(i, v);
                    else { v.type = TypedValue.TYPE_STRING; v.string = set.getAttributeValue(i); }
                    // (An app's XML that names one of Android 12's system colours -- a layout's
                    // android:background="@android:color/system_accent1_100", a colour state list's item -- means that
                    // colour, as its styles' and values' references do (meglerBag, meglerValue); the platform's own XML
                    // means Android 9's resource under the number.)
                    if (xp != null && !xp.meglerPlatform && v.type == TypedValue.TYPE_REFERENCE && megler.SystemColors.has(v.data)) systemColor(v.data, v);
                    if (xp != null) v.sourceResourceId = xp.meglerSource;
                    found = true;
                }
                if (!found && xmlStyle != null) { int i = xmlStyle.indexOf(attr); if (i >= 0) { fromBag(xmlStyle, i, v); flags = xmlStyle.flags; found = true; } }
                if (!found && defStyle != null) { int i = defStyle.indexOf(attr); if (i >= 0) { fromBag(defStyle, i, v); flags = defStyle.flags; found = true; } }
                boolean fromTheme = false;
                if (!found && useTheme) { TypedValue tv = own.get(attr); if (tv != null) { v.setTo(tv); flags = tv.changingConfigurations; found = true; fromTheme = true; } }
                if (!found) continue;
                // ?attr: from this theme, through attributes that name others up to twenty deep, as Theme::GetAttribute.
                if (v.type == TypedValue.TYPE_ATTRIBUTE) {
                    int named = v.data, at = named;
                    TypedValue tv = null;
                    for (int depth = 0; useTheme && depth <= 20; depth++) {
                        tv = own.get(at);
                        if (tv == null || tv.type != TypedValue.TYPE_ATTRIBUTE) break;
                        at = tv.data;
                        tv = null;
                    }
                    if (tv != null && (tv.type != TypedValue.TYPE_NULL || tv.data == TypedValue.DATA_NULL_EMPTY)) {
                        v.setTo(tv);
                        flags |= tv.changingConfigurations;
                    } else if (fromTheme) {
                        continue;
                    } else {
                        // One the theme does not give stays the attribute it names, as Android's AttributeResolution leaves it:
                        // there (an index, hasValue), of TYPE_ATTRIBUTE, for the app to resolve in a theme of its own choosing.
                        // BiP reads its theme colours so from a style in its activity's theme, resolves them in the style's,
                        // and stopped at its first activity when they were not there.
                        v.type = TypedValue.TYPE_ATTRIBUTE;
                        v.data = named;
                        v.string = null;
                        v.resourceId = 0;
                        a.set(k, v);
                        a.meglerFlags |= flags;
                        continue;
                    }
                }
                // @null: a reference to nothing, set explicitly (it hides whatever a style or the theme says)
                if (v.type == TypedValue.TYPE_REFERENCE && v.data == 0) { v.type = TypedValue.TYPE_NULL; v.data = TypedValue.DATA_NULL_UNDEFINED; }
                if (v.type == TypedValue.TYPE_NULL && v.data != TypedValue.DATA_NULL_EMPTY) continue;
                // @ref: to a simple value; references to files or bags stay references (with their file path when it is a file)
                if (v.type == TypedValue.TYPE_REFERENCE && v.data != 0) {
                    int ref = v.data;
                    if (r == null) r = new TypedValue();
                    if (meglerValue(ref, r, true)) {
                        flags |= android.content.pm.ActivityInfo.activityInfoConfigJavaToNative(r.changingConfigurations);
                        if (r.type == TypedValue.TYPE_NULL) { v.resourceId = ref; }
                        else if (r.type == TypedValue.TYPE_ATTRIBUTE && useTheme) { TypedValue t2 = new TypedValue(); if (resolveAttribute(r.data, t2, true)) { v.setTo(t2); v.resourceId = t2.resourceId != 0 ? t2.resourceId : ref; } }
                        else { v.setTo(r); v.resourceId = r.resourceId != 0 ? r.resourceId : ref; }
                    } else v.resourceId = ref;
                }
                // A reference that came to @null -- a colour that is @null by day, as the one WhatsApp tints an image of its
                // settings with -- is no value: Android's ApplyStyle turns it back to TYPE_NULL once resolved, so hasValue says
                // no and no resource id is told. Left a reference with the colour's id, it sent AppCompat to getXml of the colour.
                if (v.type == TypedValue.TYPE_REFERENCE && v.data == 0) continue;
                a.set(k, v);
                a.meglerFlags |= flags;
            }
            if (xp != null) a.mXml = xp;
            return a;
        }
        /** Each greater than the one before it. */
        private boolean rising(int[] a) { for (int i = 1; i < a.length; i++) if (a[i] <= a[i - 1]) return false; return true; }
        private void fromBag(Bag b, int i, TypedValue v) { v.type = b.types[i]; v.data = b.data[i]; v.string = b.strings[i]; v.density = b.dens[i]; v.resourceId = 0; v.sourceResourceId = b.of[i]; }
        // ---- generated by tools/compat/fillmembers.py (Theme): the platform's members this class does not write (signatures only)
        public void encode(android.view.ViewHierarchyEncoder p0) {}
        public int[] getAllAttributes() { return null; }
        public java.lang.String[] getTheme() { return null; }
        public android.content.res.TypedArray resolveAttributes(int[] p0, int[] p1) { return null; }
        // ---- end of generated members (Theme)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static void dumpHistory(java.io.PrintWriter p0, java.lang.String p1) {}
    /** The layout, or another XML resource, an AttributeSet is read of; 0 where it is of none. */
    public static int getAttributeSetSourceResId(android.util.AttributeSet set) { return set instanceof XmlBlock.Parser ? ((XmlBlock.Parser) set).meglerSource : 0; }
    public static android.content.res.TypedArray obtainAttributes(android.content.res.Resources r, android.content.res.Resources.Theme theme, android.util.AttributeSet set, int[] attrs) {
        return theme == null ? r.obtainAttributes(set, attrs) : theme.obtainStyledAttributes(set, attrs, 0, 0);
    }
    public static void preloadResources() {}
    public static void registerResourcePaths(java.lang.String p0, android.content.pm.ApplicationInfo p1) {}
    public static void resetPreloadDrawableStateCache() {}
    public static boolean resourceHasPackage(int id) { return (id >>> 24) != 0; }
    /** The theme of one who names none, by the API level it is made for. */
    public static int selectDefaultTheme(int theme, int targetSdk) {
        return selectSystemTheme(theme, targetSdk, android.R.style.Theme, android.R.style.Theme_Holo, android.R.style.Theme_DeviceDefault, android.R.style.Theme_DeviceDefault_Light_DarkActionBar);
    }
    public static int selectSystemTheme(int theme, int targetSdk, int orig, int holo, int dark, int deviceDefault) {
        return theme != 0 ? theme : targetSdk < 11 ? orig : targetSdk < 14 ? holo : targetSdk < 10000 /* CUR_DEVELOPMENT */ ? dark : deviceDefault;
    }
    public int applyConfigChanges(android.content.res.Configuration p0) { return 0; }
    public void dump(java.io.PrintWriter p0, java.lang.String p1) {}
    public void finishPreloading() {}
    public java.lang.String getLastResourceResolution() { return null; }
    public android.util.LongSparseArray getPreloadedDrawables() { return mResourcesImpl.getPreloadedDrawables(); }
    public android.content.res.Configuration[] getSizeAndUiModeConfigurations() { return getSizeConfigurations(); }
    /* The sizes the app's resources are made for, one configuration for each (meglerSizeBuckets), as Android's AssetManager lists them. */
    public android.content.res.Configuration[] getSizeConfigurations() {
        int[][] b = meglerSizeBuckets();
        java.util.ArrayList<Configuration> list = new java.util.ArrayList<>();
        for (int w : b[0]) { Configuration c = new Configuration(); c.screenWidthDp = w; list.add(c); }
        for (int h : b[1]) { Configuration c = new Configuration(); c.screenHeightDp = h; list.add(c); }
        for (int sw : b[2]) { Configuration c = new Configuration(); c.smallestScreenWidthDp = sw; list.add(c); }
        return list.toArray(new Configuration[0]);
    }
    public boolean hasOverrideDisplayAdjustments() { return false; }
    public android.content.res.XmlResourceParser loadXmlResourceParser(java.lang.String p0, int p1, int p2, java.lang.String p3, boolean p4) { return null; }
    /** An <extra android:name android:value> into the bundle: a preference's arguments for its fragment, which androidx reads so too. */
    public void parseBundleExtra(String tagName, android.util.AttributeSet attrs, android.os.Bundle out) throws org.xmlpull.v1.XmlPullParserException {
        final TypedArray a = obtainAttributes(attrs, new int[] { android.R.attr.name, android.R.attr.value });
        try {
            final String name = a.getString(0);
            if (name == null) throw new org.xmlpull.v1.XmlPullParserException("<" + tagName + "> requires an android:name attribute at " + attrs.getPositionDescription());
            final TypedValue v = a.peekValue(1);
            if (v == null) throw new org.xmlpull.v1.XmlPullParserException("<" + tagName + "> requires an android:value or android:resource attribute at " + attrs.getPositionDescription());
            if (v.type == TypedValue.TYPE_STRING) out.putCharSequence(name, v.coerceToString());
            else if (v.type == TypedValue.TYPE_INT_BOOLEAN) out.putBoolean(name, v.data != 0);
            else if (v.type >= TypedValue.TYPE_FIRST_INT && v.type <= TypedValue.TYPE_LAST_INT) out.putInt(name, v.data);
            else if (v.type == TypedValue.TYPE_FLOAT) out.putFloat(name, v.getFloat());
            else throw new org.xmlpull.v1.XmlPullParserException("<" + tagName + "> only supports string, integer, float, color, and boolean at " + attrs.getPositionDescription());
        } finally { a.recycle(); }
    }
    public void parseBundleExtras(XmlResourceParser parser, android.os.Bundle out) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        final int outer = parser.getDepth();
        for (int type; (type = parser.next()) != XmlResourceParser.END_DOCUMENT && (type != XmlResourceParser.END_TAG || parser.getDepth() > outer); ) {
            if (type != XmlResourceParser.START_TAG) continue;
            if ("extra".equals(parser.getName())) parseBundleExtra("extra", parser, out);
            for (final int in = parser.getDepth(); (type = parser.next()) != XmlResourceParser.END_DOCUMENT && (type != XmlResourceParser.END_TAG || parser.getDepth() > in); ) { }
        }
    }
    public void preloadFonts(int p0) {}
    public void setCallbacks(android.content.res.Resources.UpdateCallbacks p0) {}
    public void setLocaleConfig(android.app.LocaleConfig p0) {}
    public void startPreloading() {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class AssetManagerUpdateHandler implements android.content.res.Resources.UpdateCallbacks {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public AssetManagerUpdateHandler(android.content.res.Resources p0) {}
        public void onLoaderUpdated(android.content.res.loader.ResourcesLoader p0) {}
        public void onLoadersChanged(android.content.res.Resources p0, java.util.List p1) {}
        AssetManagerUpdateHandler() { this((android.content.res.Resources) null); }
    }
    public interface UpdateCallbacks extends android.content.res.loader.ResourcesLoader.UpdateCallbacks {
        void onLoadersChanged(android.content.res.Resources p0, java.util.List p1);
    }
    // ---- end of generated nested classes
}

// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden
// ResourcesImpl, as Android 7 and later have it: what a Resources object is made of -- its AssetManager, its configuration and
// display metrics and the configuration its resources are chosen for, the app package's table, its resources loaders, and what
// was made of them (drawables, colour state lists, fonts, styles' bags) -- kept apart from the Resources object, which holds one
// (Resources.getImpl) and can be given another (Resources.setImpl). The framework's own Resources kept all of it in itself.
//
// Why. Apps and their libraries make Resources of their own over the implementation of the ones the platform gave them, by
// reflection (the methods are hidden API): getImpl of the activity's Resources, a Resources of their own -- a subclass that
// answers some lookups itself and leaves the rest to the original -- made with the hidden constructor Resources(ClassLoader)
// or the public one, and setImpl with that implementation; the new Resources then work exactly as the original (the same
// assets, configuration, metrics, tables, caches and loaders). Tuya Smart's dynamic strings do it for every activity
// (DynamicResourceContextThemeWrapper.getResources): without getImpl the app ended at its first activity on
// "java.lang.NoSuchMethodException: getImpl []" (0.1.0.673).
//
// And the platform's preloaded drawables, which Android 7 to 9 keep here (sPreloadedDrawables, sPreloadedColorDrawables): apps
// that fill them by reflection take this class's field where the class is there, and Resources's only where it is not
// (android/content/res/Resources.java says what Instagram puts in them).
//
// And the screen's changes (megler.Screen): every implementation there is takes the screen's new configuration and metrics
// (meglerScreenChanged), as Android's ResourcesManager applies a new configuration to every ResourcesImpl -- once for an
// implementation that several Resources share. They had been every Resources object, each told by its updateConfiguration.
package android.content.res;

import android.content.res.loader.ResourcesLoader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.util.LongSparseArray;
import android.util.TypedValue;
import java.util.HashMap;

/**
 * What Resources are made of (Android's hidden class): the AssetManager, the configuration and metrics, the tables, the loaders
 * and the caches. Resources that share one answer alike. The lookups themselves are Resources' (android.content.res.Resources).
 */
public class ResourcesImpl {
    /**
     * The platform's preloaded drawables, by layout direction (LTR, RTL), and its colour drawables, as Android 7 to 9 keep them:
     * empty, for apps to fill (Resources.loadDrawable looks in them before a drawable's file is read). Not final: apps set them.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static LongSparseArray<Drawable.ConstantState>[] sPreloadedDrawables = new LongSparseArray[] { new LongSparseArray<>(), new LongSparseArray<>() };
    static LongSparseArray<Drawable.ConstantState> sPreloadedColorDrawables = new LongSparseArray<>();

    /** (Not final: Tinker and its like put another in its place, and have the configuration given anew.) */
    AssetManager mAssets;
    /** The platform's resources alone, with no app package of the process's (Resources.meglerPlatform; an AssetManager an app made). */
    boolean mPlatformOnly;
    final DisplayMetrics mMetrics = new DisplayMetrics();
    final Configuration mConfiguration;
    private final android.view.DisplayAdjustments mDisplayAdjustments;
    /** The configuration the resources are chosen for, made of mConfiguration and mMetrics (updateCfg). */
    ResTable.Config mCfg;
    /** Another package's table, where the AssetManager is that package's (megler.MicroG, megler.Gsf), its splits' merged into it, or that of the APKs an app put into one it made; null for the app's own. */
    ResTable mPackageTable;
    /** The AssetManager the two above were taken of (meglerAssets). */
    private AssetManager mTablesOf;
    final HashMap<Integer, Drawable.ConstantState> mDrawableCache = new HashMap<>();
    final android.util.SparseArray<java.lang.ref.WeakReference<Drawable.Same>> mMeglerSame = new android.util.SparseArray<>();
    final HashMap<Integer, ColorStateList> mColorCache = new HashMap<>();
    final HashMap<Integer, Typeface> mFontCache = new HashMap<>();
    /** Styles' bags by id, made once (Resources.meglerBag). */
    HashMap<Integer, Resources.Bag> mBags;
    /** Values found, of mCfg (Resources.meglerValue). */
    volatile Resources.Values mValues;
    /** The XML files read last, of which APK each, and the place of the next (Resources.xmlBlock), under mXml. */
    final XmlBlock[] mXml = new XmlBlock[8];
    final int[] mXmlApk = new int[mXml.length];
    int mXmlAt;
    static final ResourcesLoader[] NO_LOADERS = new ResourcesLoader[0];
    /**
     * The resources loaders added (Resources.addLoaders), in order; copied on change, read without a lock at every lookup. They
     * are the AssetManager's on Android, and so this implementation's: every Resources that has it has them.
     */
    volatile ResourcesLoader[] mLoaders = NO_LOADERS;
    /** What a loader's providers changing does: what was made of them is let go. */
    final ResourcesLoader.UpdateCallbacks mLoaderChanged = l -> meglerFlush();

    /** As Android's: the implementation of an AssetManager's resources for a configuration and metrics (the device's where null). */
    public ResourcesImpl(AssetManager assets, DisplayMetrics metrics, Configuration config, android.view.DisplayAdjustments displayAdjustments) {
        mAssets = assets;
        // (What a configuration given here does not say is not said, as on Android; none given: the device's.)
        mConfiguration = config != null ? new Configuration() : Configuration.meglerDevice();
        mMetrics.meglerScreen();
        mDisplayAdjustments = displayAdjustments != null ? displayAdjustments : new android.view.DisplayAdjustments();
        Resources.meglerLoadTables();
        meglerAssets();
        update(config, metrics);
        synchronized (sAll) {
            // (Those gone are dropped as the list grows: an app that makes a configuration context's Resources at every
            // getResources, as some apps' locale wrappers do, would have it grow without end.)
            if (sAll.size() >= 32 && (sAll.size() & 31) == 0) sAll.removeIf(r -> r.get() == null);
            sAll.add(new java.lang.ref.WeakReference<>(this));
        }
    }

    /** What these resources are looked up in, of the AssetManager they have. */
    private void meglerAssets() {
        mTablesOf = mAssets;
        mPlatformOnly = mAssets.meglerPlatformOnly();
        mPackageTable = mAssets.meglerTable();
    }
    /** An APK was added to this AssetManager (null: to the app's own): what is made of it looks its resources up anew. */
    static void meglerAssetsChanged(AssetManager a) {
        for (ResourcesImpl r : live()) {
            if (a != null && r.mAssets != a) continue;
            if (a != null) r.meglerAssets();
            r.meglerFlush();
        }
    }

    public AssetManager getAssets() { return mAssets; }
    public DisplayMetrics getDisplayMetrics() { return mMetrics; }
    public Configuration getConfiguration() { return mConfiguration; }
    public android.view.DisplayAdjustments getDisplayAdjustments() { return mDisplayAdjustments; }
    /** The platform's preloaded drawables of the left-to-right direction (Android's getPreloadedDrawables). */
    public LongSparseArray<Drawable.ConstantState> getPreloadedDrawables() { return sPreloadedDrawables != null && sPreloadedDrawables.length > 0 ? sPreloadedDrawables[0] : null; }

    /** A new configuration and metrics (null: unchanged); what was made for the old ones is let go. One that names no language means the process's languages, as Android takes it. */
    public void updateConfiguration(Configuration config, DisplayMetrics metrics) {
        if (config != null && config.getLocales().isEmpty()) {
            config = new Configuration(config);
            config.setLocales(android.os.LocaleList.getDefault());
        }
        update(config, metrics);
    }
    /** As that, of a configuration whose undefined fields, the languages among them, are left as they are (meglerScreenChanged). */
    private void update(Configuration config, DisplayMetrics metrics) {
        final ResTable.Config was = mCfg;
        // (An app put another AssetManager in the place of the one there was.)
        if (mTablesOf != mAssets) {
            meglerAssets();
            meglerFlush();
        }
        if (metrics != null) mMetrics.setTo(metrics);
        final Configuration c = mConfiguration;
        final boolean languages = config == null || (c.updateFrom(config) & android.content.pm.ActivityInfo.CONFIG_LOCALE) != 0;
        if (languages || was == null) languages();
        /* The metrics follow the configuration's density (one made for another: Context.createConfigurationContext), and sp its font scale (megler.Look's font size), as Android's updateConfiguration has them. */
        if (c.densityDpi != Configuration.DENSITY_DPI_UNDEFINED) {
            mMetrics.densityDpi = c.densityDpi;
            mMetrics.density = c.densityDpi * DisplayMetrics.DENSITY_DEFAULT_SCALE;
        }
        mMetrics.scaledDensity = mMetrics.density * (c.fontScale > 0 ? c.fontScale : 1f);
        mCfg = new ResTable.Config(c, mMetrics, Resources.PLATFORM_RESOURCES_SDK);
        if (c.locale != null) Resources.meglerLanguage(c.locale.getLanguage());
        if (was == null) return;
        mDrawableCache.clear();
        mColorCache.clear();
        mPlurals = null;
        /* And of the bags -- styles, arrays, plurals -- those that differ by what changed: each was chosen for the configuration it was first looked up in (a -night theme, a style of a
           language), and an activity made again for the night mode got the theme it had by day -- an app's DayNight theme, or the platform's Theme.DeviceDefault.Settings, stayed light until
           the app was started again. The table says for each entry what it differs by (Bag.flags), as Android's AssetManager2 lets its bags go (InvalidateCaches). */
        final int changed = mCfg.diff(was);
        if (changed != 0) synchronized (this) {
            final HashMap<Integer, Resources.Bag> bags = mBags;
            if (bags == null) return;
            // (Others may be reading the one there is.)
            final HashMap<Integer, Resources.Bag> left = new HashMap<>();
            for (java.util.Map.Entry<Integer, Resources.Bag> e : bags.entrySet()) if ((e.getValue().flags & changed) == 0) left.put(e.getKey(), e.getValue());
            mBags = left;
        }
    }
    /**
     * Of several languages (a user's list: Ukrainian, then Russian), the first of those the resources are in, English being one an app always has, is put before the others: an app with no
     * Ukrainian is Russian for this user, and its code sees the language it is shown in (Android's ResourcesImpl).
     */
    private void languages() {
        android.os.LocaleList l = mConfiguration.getLocales();
        if (l.isEmpty()) mConfiguration.setLocales(l = android.os.LocaleList.getDefault());
        if (l.size() < 2) return;
        String[] has = mAssets.getNonSystemLocales();
        if (android.os.LocaleList.isPseudoLocalesOnly(has)) has = mAssets.getLocales();
        if (android.os.LocaleList.isPseudoLocalesOnly(has)) return;
        final java.util.Locale best = l.getFirstMatchWithEnglishSupported(has);
        if (best != null && best != l.get(0)) mConfiguration.setLocales(new android.os.LocaleList(best, l));
    }
    private android.icu.text.PluralRules mPlurals;
    /** The form of a number's word in the resources' language (Resources.getQuantityText). */
    String meglerPlural(int quantity) {
        android.icu.text.PluralRules r = mPlurals;
        if (r == null) mPlurals = r = android.icu.text.PluralRules.forLocale(mConfiguration.getLocales().get(0));
        return r.select(quantity);
    }
    /** What was made of these resources is let go (their loaders changed). */
    void meglerFlush() {
        synchronized (this) {
            mDrawableCache.clear();
            mColorCache.clear();
            mFontCache.clear();
            mBags = null;
            mValues = null;
            synchronized (mXml) { java.util.Arrays.fill(mXml, null); }
        }
    }
    public void flushLayoutCache() {}
    public void startPreloading() {}
    public void finishPreloading() {}

    // ---- Android's lookups of the implementation, answered by Resources over it (the lookups are Resources')
    private Resources mOwn;
    private Resources own() {
        Resources r = mOwn;
        if (r == null) {
            r = new Resources((ClassLoader) null);
            r.setImpl(this);
            mOwn = r;
        }
        return r;
    }
    public void getValue(int id, TypedValue outValue, boolean resolveRefs) throws Resources.NotFoundException { own().getValue(id, outValue, resolveRefs); }
    public void getValueForDensity(int id, int density, TypedValue outValue, boolean resolveRefs) throws Resources.NotFoundException { own().getValueForDensity(id, density, outValue, resolveRefs); }
    public int getIdentifier(String name, String defType, String defPackage) { return own().getIdentifier(name, defType, defPackage); }
    public String getResourceName(int id) throws Resources.NotFoundException { return own().getResourceName(id); }
    public String getResourcePackageName(int id) throws Resources.NotFoundException { return own().getResourcePackageName(id); }
    public String getResourceTypeName(int id) throws Resources.NotFoundException { return own().getResourceTypeName(id); }
    public String getResourceEntryName(int id) throws Resources.NotFoundException { return own().getResourceEntryName(id); }
    public CharSequence getQuantityText(int id, int quantity) throws Resources.NotFoundException { return own().getQuantityText(id, quantity); }
    public Configuration[] getSizeConfigurations() { return own().getSizeConfigurations(); }

    // ---- Megler: the screen's changes (see the top of the file)
    /** Every implementation made, while it lives. */
    private static final java.util.ArrayList<java.lang.ref.WeakReference<ResourcesImpl>> sAll = new java.util.ArrayList<>();
    /**
     * The screen was resized or turned: every implementation there is takes `screen` (a configuration of the screen's fields
     * alone, the others undefined) and the metrics of the new size. Their other fields -- an app's own locale, put in with
     * updateConfiguration -- stay as they are.
     */
    static void meglerScreenChanged(Configuration screen, DisplayMetrics m) {
        for (ResourcesImpl r : live()) r.update(screen, m);
    }
    /** Every implementation there is (android.app.ResourcesManager has them by their keys). */
    public static java.util.ArrayList<ResourcesImpl> meglerLive() { return live(); }
    private static java.util.ArrayList<ResourcesImpl> live() {
        java.util.ArrayList<ResourcesImpl> live = new java.util.ArrayList<>();
        synchronized (sAll) {
            for (java.util.Iterator<java.lang.ref.WeakReference<ResourcesImpl>> i = sAll.iterator(); i.hasNext();) {
                ResourcesImpl r = i.next().get();
                if (r == null) i.remove();
                else live.add(r);
            }
        }
        return live;
    }
}

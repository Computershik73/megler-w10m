package megler;

/**
 * A service package namespace, sharing only platform classes with its client.
 *
 * It is a PathClassLoader over its APK, as Android's loader of a package's process is: its path list holds the APK's DexFile
 * and its native library folders, and apps read them by reflection. Facebook Lite's shell does in every one of its processes
 * (its ClassLoaderWithDexPromotion takes BaseDexClassLoader.pathList's dexElements, and puts itself in the loader's parent
 * field); in its push process ":fbns", a scope of megler.Processes, that ended in "Expected receiver of type
 * dalvik/system/BaseDexClassLoader, but got megler/ServiceClassLoader" (packages 696, 699). The classes are the scope's as
 * before, all of them there at once (findClassNative): the path list's DexFile opening the APK is what makes the scope
 * (dvm/mg_dvm_art.c, DexFile_openDexFileNative), and openApk makes it where that did not.
 *
 * Under ART it is a PathClassLoader to the runtime too (tools/android9-art/patch-art.py, "svcloader"): ART finds the classes
 * its code names itself, its parent's first, then its path list's, as it finds those of Android's loader of a package's
 * process, with no call of loadClass. Its parent is then always the framework's loader, the system class loader (Megler's
 * framework is not on ART's boot class path), so that what ART finds is what loadClass below finds.
 */
public final class ServiceClassLoader extends dalvik.system.PathClassLoader {
    private final int scope;
    private final String apk;
    private final String libraries;
    /* The parent it was made with; another one there is the app's doing (loadClass). */
    private final ClassLoader madeUnder;
    /* The loaders by their scopes (1 to 191), for the log to say whose a thread is (megler.Processes.threadsOf). */
    private static final ServiceClassLoader[] sByScope = new ServiceClassLoader[192];
    /* Under ART (the flag art) the classes are this loader's own as any PathClassLoader's are: the platform's first (its
       parent's), then the APK's on its path list. */
    private static final boolean ART = Native.art();
    /**
     * A service hosted here (Google Play services, the WebView). On Megler's runtime no parent, the platform's classes being the
     * scope's own. Under ART the framework's loader, as an app's loader has the platform above it: ART's own lookups of a
     * PathClassLoader go up its parents, and Google Play services' classes reached Megler's framework through Java alone, a
     * call of loadClass for every class their code named (the Play Store on 0.1.0.957, its verifier waiting seconds on them).
     */
    public ServiceClassLoader(String apk) throws java.io.IOException {
        this(apk, null, ART ? ServiceClassLoader.class.getClassLoader() : null);
    }
    /**
     * A scope over an app's own APK for another of its processes (megler.Processes), whose native libraries are the app's, in its
     * library folder (ApplicationInfo.nativeLibraryDir): the Java driver puts there those of every one of the app's APKs, and a
     * library of a split is not in the base this scope is over. Play Store from a bundle has its libraries in its split for
     * 32-bit ARM, and its background process, which installs apps, could not load libmappedcountercacheversionjni.so: every
     * install ended in error 1000 (package 574). Its parent is the platform's loader (the boot class path's on Megler's runtime,
     * the framework's under ART), as the app's own loader's is (megler.AppRunner): Facebook Lite's loader, once it is the
     * parent, asks the parent this one had for the platform's classes.
     */
    public ServiceClassLoader(String apk, String libraries) throws java.io.IOException {
        this(apk, libraries, ServiceClassLoader.class.getClassLoader());
    }
    private ServiceClassLoader(String apk, String libraries, ClassLoader parent) throws java.io.IOException {
        super(apk, libraryPath(apk, libraries), parent);
        this.apk = apk;
        this.libraries = libraries;
        this.madeUnder = parent;
        scope = openApk(apk);
        synchronized (sByScope) { if (scope > 0 && scope < sByScope.length) sByScope[scope] = this; }
        // (A scope of another of the app's processes, made with the app's libraries, has the shared libraries its own class path
        // has, android.test.base: WeChat's ":push" ended on NoClassDefFoundError: junit/framework/Assert, issue #80.)
        if (libraries != null && scope > 0) addAppLibraries();
    }
    /** The loader of a class scope, or null when it is none's. */
    static ServiceClassLoader ofScope(int scope) {
        synchronized (sByScope) { return scope > 0 && scope < sByScope.length ? sByScope[scope] : null; }
    }
    /** The APK it is over, by the name it was given. */
    String apk() { return apk; }
    /** The number the runtime gave its class scope (1 to 191), 0 for none. */
    int scope() { return scope; }
    /* Where findLibrary looks, for the path list to say the same. */
    private static String libraryPath(String apk, String libraries) {
        String stored = apk + "!/lib/" + Abis.PRIMARY;
        return libraries != null ? libraries + java.io.File.pathSeparator + stored : stored;
    }
    private native int openApk(String apk) throws java.io.IOException;
    private native int addAppLibraries();
    private native Class<?> findClassNative(String name) throws ClassNotFoundException;
    /*
     * Under ART: ART asks here only what its own lookup did not find (a name in none of the platform and the APK, to throw), and
     * what code asks of loadClass itself -- findLoadedClass then finds what is there the way ART does, up the parents -- or
     * where the app put a parent of its own above this loader, which ART does not know (Facebook Lite): then the platform's
     * classes first, the APK's next, and that parent's last (loadClass).
     */
    private Class<?> artClass(String name) throws ClassNotFoundException {
        Class<?> c = findLoadedClass(name);
        if (c != null) return c;
        ClassLoader platform = madeUnder != null ? madeUnder : ServiceClassLoader.class.getClassLoader();
        try { return platform.loadClass(name); } catch (ClassNotFoundException e) { }
        return super.findClass(name);
    }
    @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        ClassNotFoundException none;
        // (Google Play services' installer of their security provider, which an app's client library loads from here and calls.)
        if (name.endsWith(".ProviderInstallerImpl")) {
            final Class<?> ours = GmsSecurity.installer(this, name);
            if (ours != null) return ours;
        }
        if (ART) {
            // (No monitor, as Android's ClassLoader.loadClass takes none: two threads defining one class get the one the class
            // linker took first. Under the loader's monitor Google Play services' threads waited on each other's lookups.)
            try { return artClass(name); } catch (ClassNotFoundException e) { none = e; }
        } else {
            synchronized (this) {
                // Native lookup delegates to the shared platform, then this package's DEX files.
                try { return findClassNative(name); } catch (ClassNotFoundException e) { none = e; }
            }
        }
        // A parent the app has put there itself (Facebook Lite's, which opens another of its DEX files when a class is not
        // found and defines the class through that DexFile, for this loader) is asked for what the scope has not: Android
        // asks it first, and it finds the same classes, a scope having one of each name. Not under the monitor: it has locks
        // of its own.
        ClassLoader above = getParent();
        if (above == null || above == madeUnder) throw none;
        try { return above.loadClass(name); } catch (ClassNotFoundException e) { throw none; }
    }
    // (No getPackage of its own: DEX references also resolve classes without going through loadClass, and Class.getPackage
    // must still find metadata for these definitions, as microG's Conscrypt provider asks; BaseDexClassLoader.getPackage
    // makes a package asked for, as on Android.)
    @Override public String findLibrary(String name) {
        String file = System.mapLibraryName(name);
        if (libraries != null) {
            if (new java.io.File(libraries, file).isFile()) return libraries + "/" + file;
            if (new java.io.File("/system/lib/" + file).isFile()) return "/system/lib/" + file;
            // (Null where there is none, as on Android: a path to nothing was the answer, and Mobile Legends, which asks for
            // libMonoPosixHelper.so to tell its two kinds of build, took itself for the other and never loaded its code.)
            if (!packed(file)) return null;
        }
        return apk + "!/lib/" + Abis.PRIMARY + "/" + file;
    }
    /** Whether the APK itself has the library: one that could not be written to the app's library folder is run from there. */
    private boolean packed(String file) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) { return z.getEntry("lib/" + Abis.PRIMARY + "/" + file) != null; }
        catch (java.io.IOException e) { return true; }
    }
    @Override protected Class<?> findClass(String name) throws ClassNotFoundException { return ART ? super.findClass(name) : findClassNative(name); }
}

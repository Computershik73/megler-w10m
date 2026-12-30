// Megler: a class the framework had by its name alone (core/framework-overlay; tools/build-framework.sh). Android's hidden ApkAssets, an APK
// an AssetManager has: here where it is, by which AssetManager reads it (AssetManager.opened). Apps that add resources to a package that is there make
// one of an APK's path and put it among an AssetManager's (AssetManager.mApkAssets, setApkAssets), or ask each for its path to learn what is
// loaded (Kuaishou's hot fixes).
package android.content.res;

import java.io.IOException;

/** An APK of an AssetManager's, by where it is. */
public final class ApkAssets {
    public static final int PROPERTY_SYSTEM = 1 << 0, PROPERTY_DYNAMIC = 1 << 1, PROPERTY_LOADER = 1 << 2, PROPERTY_DISABLE_INCREMENTAL_HARDENING = 1 << 4;
    private final String mPath;
    private ApkAssets(String path) { mPath = path; }
    static ApkAssets meglerOf(String path) { return new ApkAssets(path); }
    public static ApkAssets loadFromPath(String path) throws IOException { return loadFromPath(path, 0); }
    public static ApkAssets loadFromPath(String path, int flags) throws IOException {
        if (path == null) throw new NullPointerException("path");
        if (!new java.io.File(path).isFile() && !path.startsWith("/system/")) throw new IOException("Failed to load asset path " + path);
        return new ApkAssets(path);
    }
    public String getAssetPath() { return mPath; }
    public String getDebugName() { return mPath; }
    public boolean isUpToDate() { return true; }
    public void close() {}
    @Override public String toString() { return "ApkAssets{path=" + mPath + "}"; }
}

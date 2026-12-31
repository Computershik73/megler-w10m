// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden ResourcesKey, as Android 14
// has it: the paths and the configuration an implementation of resources is made of, by which android.app.ResourcesManager has each. Apps that add
// APKs to their resources read these by reflection and put their own path among mSplitResDirs (Kuaishou's hot fixes, Google's SplitCompat's kin).
package android.content.res;

import android.content.res.loader.ResourcesLoader;
import java.util.Arrays;
import java.util.Objects;

/** What an implementation of resources is made of. */
public final class ResourcesKey {
    public final String mResDir;
    public final String[] mSplitResDirs;
    public final String[] mOverlayPaths;
    public final String[] mLibDirs;
    public int mDisplayId;
    public final Configuration mOverrideConfiguration;
    public final CompatibilityInfo mCompatInfo;
    public final ResourcesLoader[] mLoaders;
    private final int mHash;

    public ResourcesKey(String resDir, String[] splitResDirs, String[] overlayPaths, String[] libDirs, int overrideDisplayId, Configuration overrideConfig, CompatibilityInfo compatInfo, ResourcesLoader[] loaders) {
        mResDir = resDir;
        mSplitResDirs = splitResDirs;
        mOverlayPaths = overlayPaths;
        mLibDirs = libDirs;
        mLoaders = loaders != null && loaders.length == 0 ? null : loaders;
        mDisplayId = overrideDisplayId;
        mOverrideConfiguration = new Configuration();
        if (overrideConfig != null) mOverrideConfiguration.setTo(overrideConfig);
        mCompatInfo = compatInfo;
        int h = 17;
        h = 31 * h + Objects.hashCode(mResDir);
        h = 31 * h + Arrays.hashCode(mSplitResDirs);
        h = 31 * h + Arrays.hashCode(mOverlayPaths);
        h = 31 * h + Arrays.hashCode(mLibDirs);
        h = 31 * h + mDisplayId;
        h = 31 * h + mOverrideConfiguration.hashCode();
        h = 31 * h + Objects.hashCode(mCompatInfo);
        h = 31 * h + Arrays.hashCode(mLoaders);
        mHash = h;
    }
    public boolean hasOverrideConfiguration() { return !new Configuration().equals(mOverrideConfiguration); }
    public boolean isPathReferenced(String path) {
        if (mResDir != null && mResDir.startsWith(path)) return true;
        return any(mSplitResDirs, path) || any(mOverlayPaths, path) || any(mLibDirs, path);
    }
    private static boolean any(String[] of, String path) {
        if (of != null) for (String s : of) if (s != null && s.startsWith(path)) return true;
        return false;
    }
    @Override public int hashCode() { return mHash; }
    @Override public boolean equals(Object o) {
        if (!(o instanceof ResourcesKey)) return false;
        final ResourcesKey k = (ResourcesKey) o;
        return mHash == k.mHash && Objects.equals(mResDir, k.mResDir) && Arrays.equals(mSplitResDirs, k.mSplitResDirs) && Arrays.equals(mOverlayPaths, k.mOverlayPaths)
            && Arrays.equals(mLibDirs, k.mLibDirs) && mDisplayId == k.mDisplayId && Objects.equals(mOverrideConfiguration, k.mOverrideConfiguration)
            && Objects.equals(mCompatInfo, k.mCompatInfo) && Arrays.equals(mLoaders, k.mLoaders);
    }
    @Override public String toString() {
        final StringBuilder b = new StringBuilder("ResourcesKey{ mHash=").append(Integer.toHexString(mHash)).append(" mResDir=").append(mResDir).append(" mSplitDirs=[");
        if (mSplitResDirs != null) b.append(String.join(",", mSplitResDirs));
        b.append("] mOverlayDirs=[");
        if (mOverlayPaths != null) b.append(String.join(",", mOverlayPaths));
        b.append("] mLibDirs=[");
        if (mLibDirs != null) b.append(String.join(",", mLibDirs));
        return b.append("] mDisplayId=").append(mDisplayId).append(" mOverrideConfig=").append(mOverrideConfiguration).append(" mCompatInfo=").append(mCompatInfo).append(" mLoaders=[").append("]}").toString();
    }
}

// Overlay of core/framework/gen-src/android/content/pm/PackageStats.java (tools/build-framework.sh).
// It differs in its constructors, equals, hashCode and toString, which were generated signatures: a PackageStats made of a
// package's name had no name. Android's Settings (AOSP 9, which Megler's package carries) computes the size of one app of its
// list after another, each once the one before has come back by its name (settingslib's ApplicationsState): the first never
// did, and the list of the apps showed no size. The parcel is the overlay's of the other kept classes (megler.Parcels).
package android.content.pm;

import android.os.Parcel;
import android.os.UserHandle;
import java.util.Objects;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class PackageStats implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.content.pm.PackageStats.class);
    public long apkSize;
    public long cacheSize;
    public long codeSize;
    public long curProfSize;
    public long dataSize;
    public long dexoptSize;
    public long dmSize;
    public long externalCacheSize;
    public long externalCodeSize;
    public long externalDataSize;
    public long externalMediaSize;
    public long externalObbSize;
    public long libSize;
    public java.lang.String packageName;
    public long refProfSize;
    public int userHandle;

    public PackageStats(String pkgName) { this(pkgName, UserHandle.myUserId()); }

    public PackageStats(String pkgName, int user) {
        packageName = pkgName;
        userHandle = user;
    }

    public PackageStats(Parcel source) {
        Object o = source.readValue(PackageStats.class.getClassLoader());
        if (o instanceof PackageStats) set((PackageStats) o);
    }

    public PackageStats(PackageStats s) { set(s); }

    private void set(PackageStats s) {
        packageName = s.packageName;
        userHandle = s.userHandle;
        long[] f = s.sizes();
        codeSize = f[0]; dataSize = f[1]; cacheSize = f[2]; apkSize = f[3]; libSize = f[4]; dmSize = f[5]; dexoptSize = f[6];
        curProfSize = f[7]; refProfSize = f[8]; externalCodeSize = f[9]; externalDataSize = f[10]; externalCacheSize = f[11];
        externalMediaSize = f[12]; externalObbSize = f[13];
    }

    private long[] sizes() {
        return new long[] { codeSize, dataSize, cacheSize, apkSize, libSize, dmSize, dexoptSize, curProfSize, refProfSize, externalCodeSize,
            externalDataSize, externalCacheSize, externalMediaSize, externalObbSize };
    }

    private static final String[] NAMES = { "code", "data", "cache", "apk", "lib", "dm", "dexopt", "curProf", "refProf", "extCode", "extData", "extCache",
        "media", "obb" };

    public int describeContents() { return 0; }
    public void writeToParcel(Parcel p0, int p1) { megler.Parcels.write(p0, this); }

    @Override public int hashCode() { return 31 * Objects.hash(packageName, userHandle) + java.util.Arrays.hashCode(sizes()); }

    @Override public boolean equals(Object obj) {
        if (!(obj instanceof PackageStats)) return false;
        PackageStats o = (PackageStats) obj;
        return Objects.equals(packageName, o.packageName) && userHandle == o.userHandle && java.util.Arrays.equals(sizes(), o.sizes());
    }

    @Override public String toString() {
        StringBuilder sb = new StringBuilder("PackageStats{").append(Integer.toHexString(System.identityHashCode(this))).append(' ').append(packageName);
        long[] f = sizes();
        for (int i = 0; i < f.length; i++) if (f[i] != 0) sb.append(' ').append(NAMES[i]).append('=').append(f[i]);
        return sb.append('}').toString();
    }
}

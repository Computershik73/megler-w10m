// Overlay of core/framework/gen-src/android/telephony/TelephonyDisplayInfo.java, a stub that kept nothing it was made with: Android's own.
package android.telephony;

import android.os.Parcel;
import android.os.Parcelable;

public final class TelephonyDisplayInfo implements Parcelable {
    public static final int OVERRIDE_NETWORK_TYPE_NONE = 0, OVERRIDE_NETWORK_TYPE_LTE_CA = 1, OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO = 2, OVERRIDE_NETWORK_TYPE_NR_NSA = 3,
        OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE = 4, OVERRIDE_NETWORK_TYPE_NR_ADVANCED = 5;
    private final int mNetworkType, mOverride;
    private final boolean mRoaming, mNtn, mConstrained;

    public TelephonyDisplayInfo(int networkType, int override) { this(networkType, override, false); }
    public TelephonyDisplayInfo(int networkType, int override, boolean roaming) { this(networkType, override, roaming, false, false); }
    public TelephonyDisplayInfo(int networkType, int override, boolean roaming, boolean ntn, boolean constrained) {
        mNetworkType = networkType; mOverride = override; mRoaming = roaming; mNtn = ntn; mConstrained = constrained;
    }
    public TelephonyDisplayInfo(Parcel p) { this(p.readInt(), p.readInt(), p.readInt() != 0, p.readInt() != 0, p.readInt() != 0); }
    public int getNetworkType() { return mNetworkType; }
    public int getOverrideNetworkType() { return mOverride; }
    public boolean isRoaming() { return mRoaming; }
    public boolean isNtn() { return mNtn; }
    public boolean isSatelliteConstrainedData() { return mConstrained; }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel p, int flags) {
        p.writeInt(mNetworkType); p.writeInt(mOverride); p.writeInt(mRoaming ? 1 : 0); p.writeInt(mNtn ? 1 : 0); p.writeInt(mConstrained ? 1 : 0);
    }
    public static final Parcelable.Creator<TelephonyDisplayInfo> CREATOR = new Parcelable.Creator<TelephonyDisplayInfo>() {
        @Override public TelephonyDisplayInfo createFromParcel(Parcel p) { return new TelephonyDisplayInfo(p); }
        @Override public TelephonyDisplayInfo[] newArray(int n) { return new TelephonyDisplayInfo[n]; }
    };
    @Override public boolean equals(Object o) {
        if (!(o instanceof TelephonyDisplayInfo)) return false;
        final TelephonyDisplayInfo t = (TelephonyDisplayInfo) o;
        return mNetworkType == t.mNetworkType && mOverride == t.mOverride && mRoaming == t.mRoaming && mNtn == t.mNtn && mConstrained == t.mConstrained;
    }
    @Override public int hashCode() { return java.util.Objects.hash(mNetworkType, mOverride, mRoaming, mNtn, mConstrained); }
    public static String overrideNetworkTypeToString(int t) {
        switch (t) {
            case OVERRIDE_NETWORK_TYPE_NONE: return "NONE";
            case OVERRIDE_NETWORK_TYPE_LTE_CA: return "LTE_CA";
            case OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO: return "LTE_ADV_PRO";
            case OVERRIDE_NETWORK_TYPE_NR_NSA: return "NR_NSA";
            case OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE: return "NR_NSA_MMWAVE";
            case OVERRIDE_NETWORK_TYPE_NR_ADVANCED: return "NR_ADVANCED";
            default: return "UNKNOWN";
        }
    }
    @Override public String toString() {
        return "TelephonyDisplayInfo {network=" + mNetworkType + ", overrideNetwork=" + overrideNetworkTypeToString(mOverride) + ", isRoaming=" + mRoaming + "}";
    }
}

package android.app.backup;

import android.os.Parcel;
import android.os.Parcelable;

/** The next package a transport restores and how its data comes, as Android's system API has it (BackupTransport.nextRestorePackage). */
public class RestoreDescription implements Parcelable {
    private static final String NO_MORE_PACKAGES_SENTINEL = "NO_MORE_PACKAGES";

    public static final RestoreDescription NO_MORE_PACKAGES = new RestoreDescription(NO_MORE_PACKAGES_SENTINEL, 0);
    public static final int TYPE_KEY_VALUE = 1;
    public static final int TYPE_FULL_STREAM = 2;

    private final String mPackageName;
    private final int mDataType;

    public RestoreDescription(String packageName, int dataType) {
        mPackageName = packageName;
        mDataType = dataType;
    }

    public String getPackageName() { return mPackageName; }
    public int getDataType() { return mDataType; }

    @Override
    public String toString() {
        return "RestoreDescription{" + mPackageName + " : " + (mDataType == TYPE_KEY_VALUE ? "KEY_VALUE" : "STREAM") + '}';
    }

    @Override
    public int describeContents() { return 0; }
    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeString(mPackageName);
        out.writeInt(mDataType);
    }

    public static final Parcelable.Creator<RestoreDescription> CREATOR = new Parcelable.Creator<RestoreDescription>() {
        public RestoreDescription createFromParcel(Parcel in) {
            RestoreDescription d = new RestoreDescription(in.readString(), in.readInt());
            return NO_MORE_PACKAGES_SENTINEL.equals(d.mPackageName) ? NO_MORE_PACKAGES : d;
        }
        public RestoreDescription[] newArray(int size) { return new RestoreDescription[size]; }
    };
}

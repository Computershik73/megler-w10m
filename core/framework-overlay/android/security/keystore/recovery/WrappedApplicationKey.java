package android.security.keystore.recovery;

import android.os.Parcel;
import android.os.Parcelable;

/** One key of a snapshot, wrapped in the snapshot's own, as Android's class has it. */
public final class WrappedApplicationKey implements Parcelable {
    private String alias;
    private byte[] material, metadata;

    private WrappedApplicationKey() {}
    private WrappedApplicationKey(Parcel in) {
        alias = in.readString();
        material = in.createByteArray();
        metadata = in.createByteArray();
    }
    public String getAlias() { return alias; }
    public byte[] getEncryptedKeyMaterial() { return material; }
    public byte[] getMetadata() { return metadata; }

    public static class Builder {
        private WrappedApplicationKey made = new WrappedApplicationKey();
        public Builder setAlias(String alias) { made.alias = alias; return this; }
        public Builder setEncryptedKeyMaterial(byte[] material) { made.material = material; return this; }
        public Builder setMetadata(byte[] metadata) { made.metadata = metadata; return this; }
        public WrappedApplicationKey build() {
            if (made.alias == null || made.material == null) throw new NullPointerException();
            return made;
        }
    }

    public static final Parcelable.Creator<WrappedApplicationKey> CREATOR = new Parcelable.Creator<WrappedApplicationKey>() {
        public WrappedApplicationKey createFromParcel(Parcel in) { return new WrappedApplicationKey(in); }
        public WrappedApplicationKey[] newArray(int length) { return new WrappedApplicationKey[length]; }
    };
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeString(alias);
        out.writeByteArray(material);
        out.writeByteArray(metadata);
    }
}

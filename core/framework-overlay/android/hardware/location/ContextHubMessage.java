package android.hardware.location;

/** A message to or from a context hub's app, as Android's system API has it (ContextHubManager.Callback): a type, a version, bytes. */
@Deprecated
public class ContextHubMessage implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<ContextHubMessage> CREATOR = megler.Parcels.kept(ContextHubMessage.class);
    private int mType, mVersion;
    private byte[] mData;

    public ContextHubMessage(int msgType, int version, byte[] data) {
        mType = msgType;
        mVersion = version;
        mData = java.util.Arrays.copyOf(data, data.length);
    }

    public int getMsgType() { return mType; }
    public int getVersion() { return mVersion; }
    public byte[] getData() { return java.util.Arrays.copyOf(mData, mData.length); }
    public void setMsgType(int msgType) { mType = msgType; }
    public void setVersion(int version) { mVersion = version; }
    public void setMsgData(byte[] data) { mData = java.util.Arrays.copyOf(data, data.length); }
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel out, int flags) { megler.Parcels.write(out, this); }
}

package android.security.keystore.recovery;

import android.os.Parcel;
import android.os.Parcelable;
import java.io.ByteArrayInputStream;
import java.security.cert.CertPath;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.util.List;

/** What a phone gives its owner's vault of the keys it keeps (RecoveryController.getKeyChainSnapshot): Android's class, of which nothing is made here. */
public final class KeyChainSnapshot implements Parcelable {
    private int version, attempts = 10;
    private long counter = 1;
    private byte[] serverParams, blob, path;
    private List<KeyChainProtectionParams> secrets;
    private List<WrappedApplicationKey> keys;

    private KeyChainSnapshot() {}
    private KeyChainSnapshot(Parcel in) {
        version = in.readInt();
        secrets = in.createTypedArrayList(KeyChainProtectionParams.CREATOR);
        blob = in.createByteArray();
        keys = in.createTypedArrayList(WrappedApplicationKey.CREATOR);
        attempts = in.readInt();
        counter = in.readLong();
        serverParams = in.createByteArray();
        path = in.createByteArray();
    }
    public int getSnapshotVersion() { return version; }
    public int getMaxAttempts() { return attempts; }
    public long getCounterId() { return counter; }
    public byte[] getServerParams() { return serverParams; }
    public CertPath getTrustedHardwareCertPath() {
        try { return path == null ? null : CertificateFactory.getInstance("X.509").generateCertPath(new ByteArrayInputStream(path)); }
        catch (CertificateException e) { throw new RuntimeException(e); }
    }
    public List<KeyChainProtectionParams> getKeyChainProtectionParams() { return secrets; }
    public List<WrappedApplicationKey> getWrappedApplicationKeys() { return keys; }
    public byte[] getEncryptedRecoveryKeyBlob() { return blob; }

    public static final Parcelable.Creator<KeyChainSnapshot> CREATOR = new Parcelable.Creator<KeyChainSnapshot>() {
        public KeyChainSnapshot createFromParcel(Parcel in) { return new KeyChainSnapshot(in); }
        public KeyChainSnapshot[] newArray(int length) { return new KeyChainSnapshot[length]; }
    };
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeInt(version);
        out.writeTypedList(secrets);
        out.writeByteArray(blob);
        out.writeTypedList(keys);
        out.writeInt(attempts);
        out.writeLong(counter);
        out.writeByteArray(serverParams);
        out.writeByteArray(path);
    }
}

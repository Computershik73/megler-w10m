package android.security.keystore.recovery;

import android.os.Parcel;
import android.os.Parcelable;
import java.util.Arrays;

/** A secret of the phone's owner that keys are kept by (their lock screen's), as Android's class has it. */
public final class KeyChainProtectionParams implements Parcelable {
    public static final int TYPE_LOCKSCREEN = 100;
    public static final int UI_FORMAT_PIN = 1;
    public static final int UI_FORMAT_PASSWORD = 2;
    public static final int UI_FORMAT_PATTERN = 3;
    private Integer type, format;
    private KeyDerivationParams derivation;
    private byte[] secret;

    private KeyChainProtectionParams() {}
    private KeyChainProtectionParams(Parcel in) {
        type = in.readInt();
        format = in.readInt();
        derivation = in.readTypedObject(KeyDerivationParams.CREATOR);
        secret = in.createByteArray();
    }
    public int getUserSecretType() { return type; }
    public int getLockScreenUiFormat() { return format; }
    public KeyDerivationParams getKeyDerivationParams() { return derivation; }
    public byte[] getSecret() { return secret; }
    public void clearSecret() { if (secret != null) Arrays.fill(secret, (byte) 0); }

    public static class Builder {
        private KeyChainProtectionParams made = new KeyChainProtectionParams();
        public Builder setUserSecretType(int type) { made.type = type; return this; }
        public Builder setLockScreenUiFormat(int format) { made.format = format; return this; }
        public Builder setKeyDerivationParams(KeyDerivationParams params) { made.derivation = params; return this; }
        public Builder setSecret(byte[] secret) { made.secret = secret; return this; }
        public KeyChainProtectionParams build() {
            if (made.type == null) made.type = TYPE_LOCKSCREEN;
            if (made.format == null || made.derivation == null) throw new NullPointerException();
            if (made.secret == null) made.secret = new byte[0];
            return made;
        }
    }

    public static final Parcelable.Creator<KeyChainProtectionParams> CREATOR = new Parcelable.Creator<KeyChainProtectionParams>() {
        public KeyChainProtectionParams createFromParcel(Parcel in) { return new KeyChainProtectionParams(in); }
        public KeyChainProtectionParams[] newArray(int length) { return new KeyChainProtectionParams[length]; }
    };
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeInt(type);
        out.writeInt(format);
        out.writeTypedObject(derivation, flags);
        out.writeByteArray(secret);
    }
}

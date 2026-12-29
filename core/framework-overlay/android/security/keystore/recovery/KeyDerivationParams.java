package android.security.keystore.recovery;

import android.os.Parcel;
import android.os.Parcelable;

/** How a key is made of an owner's secret, as Android's class has it. */
public final class KeyDerivationParams implements Parcelable {
    public static final int ALGORITHM_SHA256 = 1;
    public static final int ALGORITHM_SCRYPT = 2;
    private final int algorithm, memoryDifficulty;
    private final byte[] salt;

    private KeyDerivationParams(int algorithm, byte[] salt, int memoryDifficulty) {
        if (salt == null) throw new NullPointerException();
        this.algorithm = algorithm;
        this.salt = salt;
        this.memoryDifficulty = memoryDifficulty;
    }
    public static KeyDerivationParams createSha256Params(byte[] salt) { return new KeyDerivationParams(ALGORITHM_SHA256, salt, -1); }
    public static KeyDerivationParams createScryptParams(byte[] salt, int memoryDifficulty) { return new KeyDerivationParams(ALGORITHM_SCRYPT, salt, memoryDifficulty); }
    public int getAlgorithm() { return algorithm; }
    public byte[] getSalt() { return salt; }
    public int getMemoryDifficulty() { return memoryDifficulty; }

    public static final Parcelable.Creator<KeyDerivationParams> CREATOR = new Parcelable.Creator<KeyDerivationParams>() {
        public KeyDerivationParams createFromParcel(Parcel in) { return new KeyDerivationParams(in.readInt(), in.createByteArray(), in.readInt()); }
        public KeyDerivationParams[] newArray(int length) { return new KeyDerivationParams[length]; }
    };
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeInt(algorithm);
        out.writeByteArray(salt);
        out.writeInt(memoryDifficulty);
    }
}

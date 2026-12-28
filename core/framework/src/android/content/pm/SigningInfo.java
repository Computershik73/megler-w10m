package android.content.pm;

/** Whom a package is signed by (megler.ApkSigner), answered as Android 14 answers it: a package of several signers has no history to give. */
public final class SigningInfo implements android.os.Parcelable {
    private final Signature[] mSigs, mPast;     // each signer's certificate; those the app has had, the oldest first, or null
    private final int mScheme;
    /** The running app's own. (Taken at once and not when first asked for: a PackageInfo goes to other processes, whose own app is another.) */
    public SigningInfo() { this(megler.ApkSigner.own()); }
    /** Another package's signers (Google Play services). */
    public SigningInfo(Signature[] sigs) { mSigs = sigs; mPast = null; mScheme = 0; }
    public SigningInfo(megler.ApkSigner.Signers s) { mSigs = s.now; mPast = s.past; mScheme = s.scheme; }
    public SigningInfo(SigningInfo other) { mSigs = other.mSigs; mPast = other.mPast; mScheme = other.mScheme; }
    public SigningInfo(int scheme, java.util.Collection<Signature> signers, java.util.Collection<java.security.PublicKey> keys, java.util.Collection<Signature> history) {
        mSigs = signers == null ? null : signers.toArray(new Signature[0]);
        mPast = history == null || history.isEmpty() ? null : history.toArray(new Signature[0]);
        mScheme = scheme;
    }
    public boolean hasMultipleSigners() { return mSigs != null && mSigs.length > 1; }
    public boolean hasPastSigningCertificates() { return mPast != null && mPast.length > 0; }
    public Signature[] getSigningCertificateHistory() { return hasMultipleSigners() ? null : hasPastSigningCertificates() ? mPast.clone() : getApkContentsSigners(); }
    public Signature[] getApkContentsSigners() { return mSigs == null ? null : mSigs.clone(); }
    /** PackageInfo.signatures of the same package: the oldest certificate where the key was replaced, else each signer's (Android's getDeprecatedSignatures). */
    public Signature[] meglerSignatures() { return hasPastSigningCertificates() ? new Signature[] { mPast[0] } : getApkContentsSigners(); }
    /** Android 15's: the scheme (VERSION_...), the signers' keys, and whether another package has the very same signers and history. */
    public int getSchemeVersion() { return mScheme; }
    public java.util.Collection<java.security.PublicKey> getPublicKeys() {
        java.util.ArrayList<java.security.PublicKey> keys = new java.util.ArrayList<>();
        if (mSigs != null) for (Signature s : mSigs) try { keys.add(s.getPublicKey()); } catch (java.security.cert.CertificateException e) { /* not one to read */ }
        return keys;
    }
    public boolean signersMatchExactly(SigningInfo o) { return same(mSigs, o.mSigs) && same(mPast, o.mPast); }
    private static boolean same(Signature[] a, Signature[] b) {
        return a == null || b == null ? a == b : a.length == b.length && new java.util.HashSet<>(java.util.Arrays.asList(a)).equals(new java.util.HashSet<>(java.util.Arrays.asList(b)));
    }
    /**
     * PackageManager.hasSigningCertificate: whether the package is, or was before its key was replaced, signed with that certificate --
     * its bytes, or their SHA-256 digest. One of several signers is not enough.
     */
    public boolean meglerHas(byte[] certificate, boolean digest) {
        if (certificate == null) return false;
        if (mPast != null) for (Signature s : mPast) if (is(s, certificate, digest)) return true;
        return mSigs != null && mSigs.length == 1 && is(mSigs[0], certificate, digest);
    }
    private static boolean is(Signature s, byte[] certificate, boolean digest) {
        byte[] own = s.toByteArray();
        if (digest) try { own = java.security.MessageDigest.getInstance("SHA-256").digest(own); } catch (java.security.NoSuchAlgorithmException e) { return false; }
        return own.length > 0 && java.util.Arrays.equals(own, certificate);
    }
    public int describeContents() { return 0; }
    public static final int VERSION_JAR = 1;
    public static final int VERSION_SIGNING_BLOCK_V2 = 2;
    public static final int VERSION_SIGNING_BLOCK_V3 = 3;
    public static final int VERSION_SIGNING_BLOCK_V4 = 4;
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.content.pm.SigningInfo.class);
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
}

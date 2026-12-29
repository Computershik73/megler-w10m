package android.security.keystore.recovery;

/** Thrown where keys given back cannot be read, as Android's (RecoveryController, RecoverySession). */
public class DecryptionFailedException extends java.security.GeneralSecurityException {
    public DecryptionFailedException(String msg) { super(msg); }
}

package android.security.keystore.recovery;

/** Thrown where a key is to be made and the phone has no lock screen that keeps it, as Android's (RecoveryController, RecoverySession). */
public class LockScreenRequiredException extends java.security.GeneralSecurityException {
    public LockScreenRequiredException(String msg) { super(msg); }
}

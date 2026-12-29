package android.security.keystore.recovery;

/** Thrown where a session is used that has ended, as Android's (RecoveryController, RecoverySession). */
public class SessionExpiredException extends java.security.GeneralSecurityException {
    public SessionExpiredException(String msg) { super(msg); }
}

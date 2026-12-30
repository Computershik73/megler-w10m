package android.security.keystore.recovery;

import android.app.PendingIntent;
import android.content.Context;
import java.security.Key;
import java.security.UnrecoverableKeyException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The recoverable key store (Android 9's backup of keys protected by the lock screen), as a phone answers that does not
 * have it for the caller: a Megler phone has no lock settings service. GmsCore asks for it when its key recovery module
 * starts (getRecoverySecretTypes) and leaves the module off on a SecurityException; without this class that start failed.
 *
 * Its daily sync of those keys (auth_folsom's FolsomGcmTaskChimeraService) asks the same, says so in the log and goes on: with a
 * device key and the certificates had from Google it calls initRecoveryService next, which was not here. That is an Error, and
 * GmsCore hands an Error of a background task to its main thread for its process to end of it: every app of a phone signed in to
 * Google ended half a minute after its start, at each start (Facebook Lite, Instagram Lite, WhatsApp, Play Store itself; a
 * BlackBerry Passport, Megler 0.1.0.78). So every method of Android 9's to 14's is here, and answers what each of them is declared
 * to answer where that service fails, which its callers catch: InternalRecoveryServiceException. No key is ever kept, so none
 * is given for safe that is not.
 */
public class RecoveryController {
    public static final int RECOVERY_STATUS_SYNCED = 0;
    public static final int RECOVERY_STATUS_SYNC_IN_PROGRESS = 1;
    public static final int RECOVERY_STATUS_PERMANENT_FAILURE = 3;
    public static final int ERROR_NO_SNAPSHOT_PENDING = 21;
    public static final int ERROR_SERVICE_INTERNAL_ERROR = 22;
    public static final int ERROR_INSECURE_USER = 23;
    public static final int ERROR_SESSION_EXPIRED = 24;
    public static final int ERROR_BAD_CERTIFICATE_FORMAT = 25;
    public static final int ERROR_DECRYPTION_FAILED = 26;
    public static final int ERROR_INVALID_KEY_FORMAT = 27;
    public static final int ERROR_INVALID_CERTIFICATE = 28;
    public static final int ERROR_DOWNGRADE_CERTIFICATE = 29;

    private RecoveryController() {}

    static InternalRecoveryServiceException none() { return new InternalRecoveryServiceException("this phone has no recoverable key store"); }

    public static RecoveryController getInstance(Context context) { return new RecoveryController(); }
    public static boolean isRecoverableKeyStoreEnabled(Context context) { return false; }

    public int[] getRecoverySecretTypes() throws InternalRecoveryServiceException {
        throw new SecurityException("this phone has no recoverable key store");
    }

    public void initRecoveryService(String rootCertificateAlias, byte[] certificateFile, byte[] signatureFile)
            throws CertificateException, InternalRecoveryServiceException { throw none(); }
    @Deprecated
    public void initRecoveryService(String rootCertificateAlias, byte[] signedPublicKeyList)
            throws CertificateException, InternalRecoveryServiceException { throw none(); }
    public KeyChainSnapshot getKeyChainSnapshot() throws InternalRecoveryServiceException { throw none(); }
    public void setSnapshotCreatedPendingIntent(PendingIntent intent) throws InternalRecoveryServiceException { throw none(); }
    public void setServerParams(byte[] serverParams) throws InternalRecoveryServiceException { throw none(); }
    public List<String> getAliases() throws InternalRecoveryServiceException { throw none(); }
    public void setRecoveryStatus(String alias, int status) throws InternalRecoveryServiceException { throw none(); }
    public int getRecoveryStatus(String alias) throws InternalRecoveryServiceException { throw none(); }
    public void setRecoverySecretTypes(int[] secretTypes) throws InternalRecoveryServiceException { throw none(); }
    @Deprecated
    public Key generateKey(String alias) throws InternalRecoveryServiceException, LockScreenRequiredException { throw none(); }
    public Key generateKey(String alias, byte[] metadata) throws InternalRecoveryServiceException, LockScreenRequiredException { throw none(); }
    @Deprecated
    public Key importKey(String alias, byte[] keyBytes) throws InternalRecoveryServiceException, LockScreenRequiredException { throw none(); }
    public Key importKey(String alias, byte[] keyBytes, byte[] metadata) throws InternalRecoveryServiceException, LockScreenRequiredException { throw none(); }
    public Key getKey(String alias) throws InternalRecoveryServiceException, UnrecoverableKeyException { throw none(); }
    public void removeKey(String alias) throws InternalRecoveryServiceException { throw none(); }
    public RecoverySession createRecoverySession() { return new RecoverySession(); }
    /** The certificates such a service would trust: none, as there is no such service. */
    public Map<String, X509Certificate> getRootCertificates() { return Collections.emptyMap(); }
}

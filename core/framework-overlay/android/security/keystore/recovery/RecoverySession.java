package android.security.keystore.recovery;

import java.security.Key;
import java.security.cert.CertPath;
import java.security.cert.CertificateException;
import java.util.List;
import java.util.Map;

/** A session to have another phone's keys back (RecoveryController.createRecoverySession): it cannot be begun here, where there is no recoverable key store. */
public class RecoverySession implements AutoCloseable {
    RecoverySession() {}

    @Deprecated
    public byte[] start(CertPath verifierCertPath, byte[] vaultParams, byte[] vaultChallenge, List<KeyChainProtectionParams> secrets)
            throws CertificateException, InternalRecoveryServiceException { throw RecoveryController.none(); }
    public byte[] start(String rootCertificateAlias, CertPath verifierCertPath, byte[] vaultParams, byte[] vaultChallenge, List<KeyChainProtectionParams> secrets)
            throws CertificateException, InternalRecoveryServiceException { throw RecoveryController.none(); }
    public Map<String, Key> recoverKeyChainSnapshot(byte[] recoveryKeyBlob, List<WrappedApplicationKey> applicationKeys)
            throws SessionExpiredException, DecryptionFailedException, InternalRecoveryServiceException { throw RecoveryController.none(); }
    @Override public void close() {}
}

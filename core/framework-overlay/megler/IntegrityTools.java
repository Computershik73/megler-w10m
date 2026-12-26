// What the framework asks of the integrity tools, in every build: the Play Integrity device profile (IntegrityProfile) and
// the external-keybox attestation (KeyboxAttestation). Their two files are compiled only into a build made with
// MEGLER_INTEGRITY_TOOLS=1 (tools/build-framework.sh): one's own; the releases and every other build are without them. This
// class is always there, finds each by its Hook where the build has it, and where it has not answers as a device without
// it: no profile applied, no certificate chain withheld, no keybox -- a key pair asked for with an attestation challenge is
// then refused, as by a phone whose keymaster cannot attest (KeyStoreProvider.PairGen.generateKeyPair).
package megler;

import android.security.keystore.KeyGenParameterSpec;
import java.security.GeneralSecurityException;
import java.security.PublicKey;

final class IntegrityTools {
    /** The device profile, as IntegrityProfile.Hook gives it. */
    interface Profile {
        void install();
        boolean blocksCertificateChain();
    }

    /** The keybox attestation, as KeyboxAttestation.Hook gives it; an issuer is its KeyboxAttestation.Issuer. */
    interface Keybox {
        boolean enabled();
        Object issuer(KeyGenParameterSpec spec, String algorithm) throws GeneralSecurityException;
        byte[][] chain(PublicKey key, KeyGenParameterSpec spec, Object issuer) throws GeneralSecurityException;
    }

    private static final Profile PROFILE = find("megler.IntegrityProfile$Hook", Profile.class);
    private static final Keybox KEYBOX = find("megler.KeyboxAttestation$Hook", Keybox.class);

    private IntegrityTools() {}

    private static <T> T find(String name, Class<T> kind) {
        try {
            return kind.cast(Class.forName(name).getDeclaredConstructor().newInstance());
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            android.util.Log.w("Megler", "integrity tools: " + name + " could not be made; taken as not there: " + e);
            return null;
        }
    }

    /** Whether this build has the device profile and the keybox attestation (MEGLER_INTEGRITY_TOOLS=1). */
    static boolean inBuild() { return PROFILE != null && KEYBOX != null; }

    /** IntegrityProfile.install, before Application.onCreate (AppRunner.run). */
    static void installProfile() { if (PROFILE != null) PROFILE.install(); }

    /** Whether the profile withholds this caller's certificate chain (KeyStoreProvider.Store.engineGetCertificateChain). */
    static boolean blocksCertificateChain() { return PROFILE != null && PROFILE.blocksCertificateChain(); }

    /** Whether the app's data turns the keybox attestation on. */
    static boolean keyboxEnabled() { return KEYBOX != null && KEYBOX.enabled(); }

    /** The keybox's signer for a pair asked for with a challenge; null where the build has no keybox attestation. */
    static Object keyboxIssuer(KeyGenParameterSpec spec, String algorithm) throws GeneralSecurityException {
        return KEYBOX == null ? null : KEYBOX.issuer(spec, algorithm);
    }

    /** The pair's attested chain, signed by `issuer` (keyboxIssuer's). */
    static byte[][] keyboxChain(PublicKey key, KeyGenParameterSpec spec, Object issuer) throws GeneralSecurityException {
        if (KEYBOX == null) throw new GeneralSecurityException("no keybox attestation in this build");
        return KEYBOX.chain(key, spec, issuer);
    }
}

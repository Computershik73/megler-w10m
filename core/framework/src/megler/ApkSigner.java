package megler;

import android.content.pm.Signature;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Whom an APK says it is signed by, as Android 14 reads it (its ApkSignatureVerifier and SigningDetails): the certificate of each signer,
 * and, where the developer has replaced the key (the APK Signature Scheme v3's proof of rotation), every certificate the app has had, the
 * oldest first and the one in use last. Out of the APK Signing Block -- scheme v3.1's signer for this version of Android, else v3's, else
 * v2's signers -- else out of the v1 signature files under META-INF. Apps check their own signature by these bytes (anti-tamper checks,
 * Breezy Weather's self-check), and sign-in services make an app's address of them (Microsoft's msauth://package/hash).
 *
 * Only read, never verified: Megler installs an APK over one of another signature, and an older version over a newer one, which is the
 * user's choice here; nothing in this file refuses an install.
 *
 * Until 0.1.0.1014 only the first signer of v3 was read, with every certificate of its chain as if each were a signer, and nothing of a
 * replaced key: Google Play Store, whose key was replaced for Android 9 and later, was told its new certificate where Android gives the
 * oldest one in PackageInfo.signatures, and Facebook, Messenger and WhatsApp, whose keys were replaced for Android 13 and later (v3.1),
 * nothing of the new one.
 */
public final class ApkSigner {
    private static final int V2 = 0x7109871a, V3 = 0xf05368c0, V31 = 0x1b93ad61, PROOF_OF_ROTATION = 0x3ba06f8c;
    private static final byte[][] NONE = new byte[0][];

    private ApkSigner() {}

    /** What an APK's signature says. */
    public static final class Signers {
        /** Each signer's certificate (SigningInfo.getApkContentsSigners). */
        public final Signature[] now;
        /** All certificates of an app whose key was replaced, the oldest first, the one in use last, each with what it may still do
         *  (Signature.getFlags); null for one whose key never was. */
        public final Signature[] past;
        /** The scheme read: 1 (META-INF), 2 or 3; 0 where the APK has no signature. */
        public final int scheme;

        Signers(Signature[] now, Signature[] past, int scheme) { this.now = now; this.past = past; this.scheme = scheme; }

        /** PackageInfo.signatures: the oldest certificate of an app whose key was replaced, so that what knows nothing of that goes on
         *  finding the one it knows (Android's getDeprecatedSignatures); else each signer's. */
        public Signature[] signatures() { return past != null ? new Signature[] { past[0] } : now.clone(); }
    }

    private static Signers sOwn;

    /** The running app's own; a certificate of no bytes where its APK has none. */
    public static synchronized Signers own() {
        if (sOwn == null) {
            Signers s = of(Native.apkPath());
            sOwn = s != null ? s : new Signers(new Signature[] { new Signature("") }, null, 0);
        }
        return sOwn;
    }

    /** The running app's own, as PackageInfo.signatures has them. */
    public static Signature[] signatures() { return own().signatures(); }

    /** Another APK's (one this app can read); null when it cannot be read or has no signature. */
    public static Signers of(String apk) {
        if (apk == null) return null;
        Signers s = null;
        try { s = ofSigningBlock(apk); } catch (Exception e) { android.util.Log.w("Megler", "the signing block of " + apk + ": " + e); }
        if (s == null) try { s = ofJar(apk); } catch (Exception e) { android.util.Log.w("Megler", "the v1 signature of " + apk + ": " + e); }
        return s;
    }

    private static Signers ofSigningBlock(String apk) throws IOException {
        byte[] block;
        try (RandomAccessFile f = new RandomAccessFile(apk, "r")) {
            long len = f.length();
            byte[] t = new byte[(int) Math.min(len, 65557)];
            f.seek(len - t.length);
            f.readFully(t);
            ByteBuffer tail = ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN);
            int eocd = t.length - 22;
            while (eocd >= 0 && tail.getInt(eocd) != 0x06054b50) eocd--;
            if (eocd < 0) return null;
            long cd = tail.getInt(eocd + 16) & 0xffffffffL;
            if (cd < 32 || cd > len) return null;
            byte[] foot = new byte[24];
            f.seek(cd - 24);
            f.readFully(foot);
            ByteBuffer fb = ByteBuffer.wrap(foot).order(ByteOrder.LITTLE_ENDIAN);
            if (fb.getLong(8) != 0x20676953204b5041L || fb.getLong(16) != 0x3234206b636f6c42L) return null;   // "APK Sig Block 42"
            long size = fb.getLong(0);
            if (size < 24 || size > cd || size > Integer.MAX_VALUE) return null;
            block = new byte[(int) (size - 24)];
            f.seek(cd - size);
            f.readFully(block);
        }
        ByteBuffer b = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN), v2 = null, v3 = null, v31 = null;
        while (b.remaining() >= 12) {
            long n = b.getLong() - 4;
            int id = b.getInt();
            if (n < 0 || n > b.remaining()) break;
            ByteBuffer v = slice(b, (int) n);
            if (id == V2) v2 = v; else if (id == V3) v3 = v; else if (id == V31) v31 = v;
        }
        // (v3.1 holds the signers of the newer Androids alone: for one it has none for, v3's is Android's answer.)
        Signers s = v31 != null ? three(v31) : null;
        if (s == null && v3 != null) s = three(v3);
        return s != null || v2 == null ? s : two(v2);
    }

    /* A signer's certificate out of its signed data, which stands after the digests then: the first of its chain, as Android takes it. */
    private static byte[] certificate(ByteBuffer signed) {
        lp(signed);                                             // (the digests)
        ByteBuffer chain = lp(signed);
        return chain.hasRemaining() ? bytes(lp(chain)) : null;
    }

    private static Signers two(ByteBuffer block) {
        ArrayList<byte[]> now = new ArrayList<>();
        for (ByteBuffer signers = lp(block); signers.hasRemaining(); ) {
            byte[] c = certificate(lp(lp(signers)));
            if (c != null) now.add(c);
        }
        return now.isEmpty() ? null : new Signers(signatures(now), null, 2);
    }

    /* The signer of scheme v3 (or v3.1) for this version of Android, with the certificates it had before; null where it has none for it. */
    private static Signers three(ByteBuffer block) {
        int sdk = android.os.Build.VERSION.SDK_INT;
        for (ByteBuffer signers = lp(block); signers.hasRemaining(); ) {
            ByteBuffer signed = lp(lp(signers));
            byte[] c = certificate(signed);
            int min = signed.getInt(), max = signed.getInt();
            if (c == null || sdk < min || sdk > max) continue;
            ArrayList<byte[]> past = new ArrayList<>();
            ArrayList<Integer> flags = new ArrayList<>();
            for (ByteBuffer attributes = signed.hasRemaining() ? lp(signed) : signed; attributes.hasRemaining(); ) {
                ByteBuffer a = lp(attributes);
                if (a.getInt() != PROOF_OF_ROTATION) continue;
                a.getInt();                                     // (its form's version)
                while (a.hasRemaining()) {
                    ByteBuffer level = lp(a);
                    past.add(bytes(lp(lp(level))));
                    flags.add(level.getInt());
                }
            }
            // (The last is the one in use, or Android refuses the APK: then nothing is said of the others.)
            boolean whole = !past.isEmpty() && Arrays.equals(past.get(past.size() - 1), c);
            Signature[] all = whole ? signatures(past) : null;
            for (int i = 0; whole && i < all.length; i++) all[i].setFlags(flags.get(i));
            return new Signers(new Signature[] { new Signature(c) }, all, 3);
        }
        return null;
    }

    private static Signature[] signatures(List<byte[]> certs) {
        Signature[] s = new Signature[certs.size()];
        for (int i = 0; i < s.length; i++) s[i] = new Signature(certs.get(i));
        return s;
    }

    private static byte[] bytes(ByteBuffer b) { byte[] x = new byte[b.remaining()]; b.get(x); return x; }

    private static ByteBuffer slice(ByteBuffer b, int n) {
        ByteBuffer v = b.slice().order(ByteOrder.LITTLE_ENDIAN);
        v.limit(n);
        b.position(b.position() + n);
        return v;
    }

    private static ByteBuffer lp(ByteBuffer b) {
        int n = b.getInt();
        if (n < 0 || n > b.remaining()) throw new IllegalStateException("bad length " + n);
        return slice(b, n);
    }

    /* Each v1 signature file's signer. */
    private static Signers ofJar(String apk) throws IOException, java.security.cert.CertificateException {
        ArrayList<byte[]> now = new ArrayList<>();
        try (ZipFile z = new ZipFile(apk)) {
            for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                ZipEntry ze = e.nextElement();
                String n = ze.getName().toUpperCase(java.util.Locale.ROOT);
                if (!n.startsWith("META-INF/") || n.indexOf('/', 9) >= 0 || !(n.endsWith(".RSA") || n.endsWith(".DSA") || n.endsWith(".EC"))) continue;
                ByteArrayOutputStream file = new ByteArrayOutputStream();
                try (InputStream in = z.getInputStream(ze)) {
                    byte[] chunk = new byte[4096];
                    for (int k; (k = in.read(chunk)) > 0 && file.size() < 1 << 20; ) file.write(chunk, 0, k);
                }
                byte[] c = signerOf(file.toByteArray());
                if (c != null) now.add(c);
            }
        }
        return now.isEmpty() ? null : new Signers(signatures(now), null, 1);
    }

    /**
     * The certificate a PKCS #7 signature file (SignedData) was signed with: of those it carries, in whatever order, the one its first
     * SignerInfo names by issuer and serial number, as Android's JAR verifier finds it. Null where it carries none.
     */
    static byte[] signerOf(byte[] file) throws java.security.cert.CertificateException {
        int[] content = der(file, 0, file.length), oid = in(file, content), wrapped = after(file, oid, content), data = in(file, wrapped);
        // SignedData: version, digest algorithms, the content's description, [0] certificates, [1] revocation lists, signers
        int[] version = in(file, data), digests = after(file, version, data), about = after(file, digests, data), certs = after(file, about, data);
        int[] signers = certs;
        while (signers != null && signers[0] != 0x31) signers = after(file, signers, data);
        int[] signer = in(file, signers), named = after(file, in(file, signer), signer);      // SignerInfo: version, issuer and serial number
        int[] issuer = in(file, named), serial = after(file, issuer, named);
        byte[] first = null;
        if (certs != null && certs[0] == 0xa0)
            for (int[] c = in(file, certs); c != null; c = after(file, c, certs)) {
                if (c[0] != 0x30) continue;
                if (first == null) first = Arrays.copyOfRange(file, c[3], c[2]);
                int[] tbs = in(file, c), number = in(file, tbs);
                if (number != null && number[0] == 0xa0) number = after(file, number, tbs);   // (its version stands before it)
                int[] by = after(file, after(file, number, tbs), tbs);
                if (same(file, number, serial) && same(file, by, issuer)) return Arrays.copyOfRange(file, c[3], c[2]);
            }
        if (first != null) return first;
        // (Not DER as jarsigner and apksigner write it: what the platform's own reader makes of it.)
        for (java.security.cert.Certificate c : java.security.cert.CertificateFactory.getInstance("X.509").generateCertificates(new ByteArrayInputStream(file)))
            return c.getEncoded();
        return null;
    }

    /* The DER element of `b` that begins at `at` and ends by `end`: { its tag, where its contents begin, where they end, where it begins };
       null where none stands whole. */
    private static int[] der(byte[] b, int at, int end) {
        if (at + 2 > end) return null;
        int n = b[at + 1] & 255, p = at + 2;
        if (n > 127) {
            int m = n & 127;
            if (m == 0 || m > 3 || p + m > end) return null;
            for (n = 0; m > 0; m--) n = n << 8 | b[p++] & 255;
        }
        return n > end - p ? null : new int[] { b[at] & 255, p, p + n, at };
    }
    /* The first element within `x`, and the one after `x` within `whole`. */
    private static int[] in(byte[] b, int[] x) { return x == null ? null : der(b, x[1], x[2]); }
    private static int[] after(byte[] b, int[] x, int[] whole) { return x == null || whole == null ? null : der(b, x[2], whole[2]); }
    private static boolean same(byte[] b, int[] x, int[] y) {
        if (x == null || y == null || x[2] - x[3] != y[2] - y[3]) return false;
        for (int i = 0; i < x[2] - x[3]; i++) if (b[x[3] + i] != b[y[3] + i]) return false;
        return true;
    }
}

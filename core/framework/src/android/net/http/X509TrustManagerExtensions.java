package android.net.http;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import javax.net.ssl.X509TrustManager;

/** A trust manager's host-aware check (Cronet and OkHttp's certificate pinning use it): conscrypt's TrustManagerImpl and the
 *  network security configuration's RootTrustManager answer with the verified chain; any other trust manager checks the chain
 *  and it is returned as given. Whether two hosts are trusted alike is the trust manager's answer where it has one (the
 *  RootTrustManager: the same configuration for both). */
public class X509TrustManagerExtensions {
    private final X509TrustManager mTm;
    private final java.lang.reflect.Method mHostCheck, mSameTrust;
    public X509TrustManagerExtensions(X509TrustManager tm) throws IllegalArgumentException {
        if (tm == null) throw new IllegalArgumentException("tm == null");
        mTm = tm;
        java.lang.reflect.Method m = null, same = null;
        try { m = tm.getClass().getMethod("checkServerTrusted", X509Certificate[].class, String.class, String.class); } catch (NoSuchMethodException e) {}
        try { same = tm.getClass().getMethod("isSameTrustConfiguration", String.class, String.class); } catch (NoSuchMethodException e) {}
        mHostCheck = m;
        mSameTrust = same;
    }
    @SuppressWarnings("unchecked")
    public List<X509Certificate> checkServerTrusted(X509Certificate[] chain, String authType, String host) throws CertificateException {
        if (mHostCheck != null) {
            try {
                Object r = mHostCheck.invoke(mTm, chain, authType, host);
                if (r instanceof List) return (List<X509Certificate>) r;
            } catch (java.lang.reflect.InvocationTargetException e) {
                Throwable c = e.getCause();
                if (c instanceof CertificateException) throw (CertificateException) c;
                if (c instanceof RuntimeException) throw (RuntimeException) c;
                throw new CertificateException(c);
            } catch (IllegalAccessException e) { /* the plain check below */ }
        }
        mTm.checkServerTrusted(chain, authType);
        return Arrays.asList(chain);
    }
    public boolean isUserAddedCertificate(X509Certificate cert) { return false; }
    public boolean isSameTrustConfiguration(String hostname1, String hostname2) {
        if (mSameTrust == null) return true;
        try {
            return (Boolean) mSameTrust.invoke(mTm, hostname1, hostname2);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
            throw new RuntimeException("isSameTrustConfiguration failed", e.getCause());
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Failed to call isSameTrustConfiguration", e);
        }
    }
    /** Later Android's, which is also given the server's OCSP answer and its certificate transparency records: the chain is checked just the same, those two are
     *  not looked at. (It was generated empty and called every chain verified.) */
    public List<X509Certificate> checkServerTrusted(X509Certificate[] chain, byte[] ocspData, byte[] tlsSctData, String authType, String host) throws CertificateException {
        return checkServerTrusted(chain, authType, host);
    }
}

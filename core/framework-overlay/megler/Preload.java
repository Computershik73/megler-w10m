/*
 * Megler: what Android's zygote has warm before an app's first line, warmed here beside the app's start.
 *
 * On Android every app process is forked from the zygote, which has made the locale's data (libcore's LocaleData: the
 * number symbols, the calendar's names, the date and time patterns, out of ICU's resource bundles) and java.util.Formatter's
 * and java.text's classes before any app starts (ZygoteInit.preload). Megler starts each app's runtime fresh, and the first
 * String.format of an app paid for all of it on its main thread: 265 ms on the BlackBerry Leap with nothing else running,
 * most of a second while the app was starting (the sound test's own timing, 2026-12-17).
 *
 * So a thread of Megler's does it as the app starts, once the languages are set (megler.Look): the app's first
 * String.format, NumberFormat and DateFormat find the locale's data made, or wait for the rest of it (LocaleData.get is
 * synchronized), never longer than they would have taken alone. A process whose code changes the locale before its first
 * format pays only for the new locale's data, as it would have anyway. The flag no-preload leaves it out.
 */
package megler;

import java.util.Locale;

public final class Preload {
    private Preload() {}

    /** The locale's formats made on a thread of their own; returns at once. */
    public static void started() {
        if (Native.flag("no-preload")) return;
        Thread t = new Thread(Preload::formats, "Megler preload");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    private static boolean sFrame;
    /** The app's first frame is past (ViewRoot). */
    static synchronized void framePassed() {
        if (sFrame) return;
        sFrame = true;
        Preload.class.notifyAll();
    }

    private static void formats() {
        long t0 = android.os.SystemClock.uptimeMillis();
        try {
            Locale l = Locale.getDefault();
            String.format(l, "%d %.2f %s", 1234, 1.5, "x");
            java.text.NumberFormat.getInstance(l).format(1234.5);
            java.text.NumberFormat.getPercentInstance(l).format(0.5);
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, l).format(new java.util.Date());
        } catch (Throwable e) {
            // (a locale's data that cannot be made: the app's own first use says so as it would have)
        }
        android.util.Log.i("Megler", "preload: the locale's formats made in " + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
        trust();
    }

    /*
     * The system's trusted certificates, read and parsed once, as Android's zygote has them read (its preloaded classes and
     * Conscrypt's store): a TrustManagerFactory made over the system's KeyStore and the AndroidCAStore loaded, which the first
     * certificate check of every HTTPS stack in the process does on the spot otherwise -- Chromium's WebView (X509Util) among
     * them, whose first check of accounts.google.com's certificate took 10-16 s on the BlackBerry Leap, the TLS handshake
     * stood that long, and Google's server closed it: Google's sign-in page never loaded. The flag no-preload-trust leaves
     * this out.
     *
     * On ART one certificate is read, not all of them: Conscrypt's trust manager over the AndroidCAStore finds an anchor by its
     * file's name as a chain asks for it, and its getAcceptedIssuers makes the list anew each time and keeps none of it (the
     * store's aliases read every file as well). Reading the 118, twice, took 0.5 to 2.5 s of every app's start on users'
     * phones, 0.8 in the middle of fifty of them, on one of the two fast cores while the app itself was starting. What is
     * worth having early there is the code: the classes, the providers, one certificate parsed.
     */
    private static void trust() {
        if (Native.flag("no-preload-trust")) return;
        /*
         * On a device of one processor whatever is done beside the app's start is taken from it: there this waits for the first
         * frame. The 118 took 6 to 12 s beside an iPhone 4's apps, whose first frames came in 6 to 10.
         */
        if (Runtime.getRuntime().availableProcessors() < 2) synchronized (Preload.class) {
            final long until = android.os.SystemClock.uptimeMillis() + 30000;
            try {
                for (long left; !sFrame && (left = until - android.os.SystemClock.uptimeMillis()) > 0; ) Preload.class.wait(left);
            } catch (InterruptedException e) {
                return;
            }
        }
        long t0 = android.os.SystemClock.uptimeMillis();
        final boolean all = !Native.art();
        int n = 0;
        try {
            javax.net.ssl.TrustManagerFactory f = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
            f.init((java.security.KeyStore) null);
            for (javax.net.ssl.TrustManager m : f.getTrustManagers())
                if (all && m instanceof javax.net.ssl.X509TrustManager) n += ((javax.net.ssl.X509TrustManager) m).getAcceptedIssuers().length;
            java.security.KeyStore ca = java.security.KeyStore.getInstance("AndroidCAStore");
            ca.load(null);
            if (!all) {
                String[] names = new java.io.File(System.getenv("ANDROID_ROOT") + "/etc/security/cacerts").list();
                if (names != null && names.length > 0 && ca.getCertificate("system:" + names[0]) != null) n = 1;
            }
            java.security.cert.CertificateFactory.getInstance("X.509");
        } catch (Throwable e) {
            android.util.Log.w("Megler", "preload: the system's trusted certificates could not be read: " + e);
            return;
        }
        android.util.Log.i("Megler", "preload: the system's " + (all ? "trusted certificates read (" + n + ")" : "trust manager made and " + n + " certificate read") + " in "
            + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
    }
}

// Megler: whose Google Play services' Conscrypt is, in an app's process.
//
// Google's own Play services install the Conscrypt they carry in the process they start in: first in java.security.Security's list
// of providers ("GmsCore_OpenSSL"), and as the default of SSLContext, of HttpsURLConnection and of the socket factories. On a phone
// that process is theirs. Here their code runs in the app's (megler.MicroG), some seconds after the app has begun, and from that
// moment the app's own secure connections were made by their Conscrypt, with their defaults in the place of any the app had set
// itself, a pinned certificate's among them. And that Conscrypt does not read what an app asks for by
// SSLParameters.setApplicationProtocols, which is how OkHttp asks for HTTP/2 since Android 10: each such connection was HTTP/1.1.
// Facebook Lite's encrypted chats need HTTP/2 -- the request stays open while the answer comes --, and it ended at its third try
// to open one, half a minute after it was opened ("IllegalStateException: state: 2", on a BlackBerry Z10 with 0.1.0.78; where
// Facebook's own TLS library is switched on for the account, as on other phones, it does not come to this).
//
// So their code has a list of its own (own: java.security.Security's of their class scope, as each of an app's other processes has,
// core/libcore-overlay/sun/security/jca/Providers.java.members), with their Conscrypt first in it from the start. Their installer
// looks for a provider of the name before anything else, finds it, and leaves the defaults alone. The app has what it had: the default
// SSLContext too, and with it HttpsURLConnection's, which are the process's and made once, by whoever asks first. Theirs is not asked for that.
//
// An app may ask for the same itself (ProviderInstaller of their client library: an update of the phone's TLS). The library loads
// their installer by its name from their package; the app gets ours for it (Installer), which changes the app's list and no other.
// On a phone of these years "GmsCore_OpenSSL" is then the phone's own Conscrypt under another name (their CompatProvider, "Installed
// default security provider AndroidOpenSSL (via CompatProvider)"), and it is so here; what the phone's has not -- TLS 1.3, by the
// name SSLContext.getInstance is asked for it -- is theirs.
//
// microG's is as it was: it installs its own for an app that asks, and for nobody else.
package megler;

import android.content.Context;
import java.security.Provider;
import java.security.Security;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

final class GmsSecurity {
    private GmsSecurity() {}

    private static final String NAME = "GmsCore_OpenSSL", PHONES = "AndroidOpenSSL";
    /* Their class loader once it has a list of its own. */
    private static volatile ClassLoader sTheirs;

    /** The list of security providers of `theirs` (Google Play services' class loader) its own from now on, before any of their code runs. */
    @SuppressWarnings("unchecked")
    static void own(ServiceClassLoader theirs) {
        final int scope = theirs.scope();
        if (scope <= 0) return;
        try {
            final Class<?> providers = Class.forName("sun.security.jca.Providers"), list = Class.forName("sun.security.jca.ProviderList");
            providers.getMethod("meglerProcess", int.class).invoke(null, scope);
            final java.lang.reflect.Field f = providers.getDeclaredField("meglerLists");
            f.setAccessible(true);
            final AtomicReferenceArray<Object> lists = (AtomicReferenceArray<Object>) f.get(null);
            lists.set(scope, list.getMethod("insertAt", list, Provider.class, int.class).invoke(null, lists.get(scope), new Theirs(theirs, null, Security.getProvider(PHONES)), 0));
            sTheirs = theirs;
        } catch (ReflectiveOperationException | RuntimeException e) {
            android.util.Log.w("MicroG", "Google Play services have no list of security providers of their own: they change the app's (" + e + ")");
        }
    }

    /** What an app's code is given that loads their installer from their package by its name; null for another class, and for their own code. */
    static Class<?> installer(ClassLoader from, String name) {
        if (from != sTheirs || !name.equals("com.google.android.gms.common.security.ProviderInstallerImpl")
                && !name.equals("com.google.android.gms.providerinstaller.ProviderInstallerImpl")) return null;
        return MicroG.calledByHosted() ? null : Installer.class;
    }

    /** Their installer as an app's client library calls it, by reflection. */
    public static final class Installer {
        private Installer() {}
        public static synchronized void insertProvider(Context theirs) {
            // (The app's own list: no code of theirs is on the stack.)
            final Provider phones = Security.getProvider(PHONES);
            if (Security.getProvider(NAME) != null || phones == null) return;
            Security.insertProviderAt(new Theirs(sTheirs, phones, phones), 1);
            android.util.Log.i("MicroG", "the app asks for Google Play services' security provider: the phone's own under its name, and theirs for what the phone's has not");
        }
        public static void reportRequestStats(Context theirs, long from, long to) {}
    }

    /**
     * Their Conscrypt under its name, made when the first thing of it is wanted: loading it takes some 50 ms on a phone. With `phones`, the phone's own first, and theirs for what
     * that has not. `meanwhile`, the phone's own as well, answers until theirs is made, and where it cannot be: their code asks it by its name, and is told of no other provider's then.
     */
    private static final class Theirs extends Provider {
        private final transient ClassLoader loader;
        private final transient Provider phones, meanwhile;
        private transient volatile Provider made;
        /* 0: not made yet; 1: being made, or it could not be. */
        private final transient AtomicInteger making = new AtomicInteger();

        Theirs(ClassLoader loader, Provider phones, Provider meanwhile) {
            super(NAME, 1.0, "Google Play services' Conscrypt");
            this.loader = loader;
            this.phones = phones;
            this.meanwhile = meanwhile;
            // (Its entries as well as its services, as theirs has them.)
            if (phones != null) synchronized (phones) { putAll(phones); }
        }

        /* Null while another thread makes it, or this one: its classes ask for digests as they start, and have the phone's then. */
        private Provider theirs() {
            final Provider p = made;
            if (p != null || !making.compareAndSet(0, 1)) return p;
            final long began = android.os.SystemClock.uptimeMillis();
            try {
                final Object builder = loader.loadClass("com.google.android.gms.org.conscrypt.Conscrypt").getMethod("newProviderBuilder").invoke(null);
                builder.getClass().getMethod("setName", String.class).invoke(builder, NAME);
                made = (Provider) builder.getClass().getMethod("build").invoke(builder);
                android.util.Log.i("MicroG", "Google Play services' Conscrypt made in " + (android.os.SystemClock.uptimeMillis() - began) + " ms, " + (phones == null ? "for their own code" : "for the app"));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                android.util.Log.w("MicroG", "Google Play services' Conscrypt could not be made: the phone's own does all", e);
            }
            return made;
        }

        @Override public Service getService(String type, String algorithm) {
            final Service s = phones != null ? phones.getService(type, algorithm) : null;
            if (s != null) return s;
            /* (The process's, and the app's: of the next in the list. And beside the phone's own theirs has TLS 1.3 alone: each app that had asked for it loaded all of theirs for the first
               TrustManagerFactory, which the phone's Conscrypt leaves to the provider behind it.) */
            if ("SSLContext".equals(type) ? "Default".equals(algorithm) : phones != null) return null;
            final Provider p = theirs();
            return p != null ? p.getService(type, algorithm) : meanwhile != null && meanwhile != phones ? meanwhile.getService(type, algorithm) : null;
        }
        @Override public Set<Service> getServices() {
            /* (Each new SecureRandom looks through them.) */
            if (phones != null) return phones.getServices();
            final Provider p = theirs();
            return p != null ? p.getServices() : meanwhile != null ? meanwhile.getServices() : super.getServices();
        }
        @Override public String getProperty(String key) {
            final String v = super.getProperty(key);
            final Provider p = v != null || phones != null || key.startsWith("Provider.") ? null : theirs();
            return p != null ? p.getProperty(key) : v;
        }
    }
}

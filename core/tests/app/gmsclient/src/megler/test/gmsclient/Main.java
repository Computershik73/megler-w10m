package megler.test.gmsclient;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;
import android.widget.TextView;
import java.security.Provider;
import java.security.Security;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/**
 * Binds Google Play services' advertising ID service as an app's AdvertisingIdClient does, and asks it for the ID (its
 * transaction 1, getId) and whether tracking is limited (2, isLimitAdTrackingEnabled); then stays, so that what their
 * services cost in this process can be read off the memory census.
 *
 * And whose the app's secure connections are (security): Google's own Play services install the Conscrypt they carry in the
 * process they start in, some seconds after they began. The app's list of providers, its default TLS and what it asks a
 * socket for are to be as they were; an app that asks for theirs, as their client library does, is to have it, and its
 * sockets are to take the protocols it asks for then too.
 */
public class Main extends Activity {
    private static final String TAG = "GmsClientTest";
    private static final String DESCRIPTOR = "com.google.android.gms.ads.identifier.internal.IAdvertisingIdService";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setText("GMS client");
        setContentView(text);
        final long began = SystemClock.uptimeMillis();
        Intent i = new Intent("com.google.android.gms.ads.identifier.service.START").setPackage("com.google.android.gms");
        boolean bound = bindService(i, new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, final IBinder binder) {
                Log.i(TAG, "bound " + name.flattenToShortString() + " in " + (SystemClock.uptimeMillis() - began) + " ms");
                new Thread(() -> ask(binder), "gmsclient-ask").start();
                new Thread(Main.this::security, "gmsclient-security").start();
            }
            @Override public void onServiceDisconnected(ComponentName name) { Log.i(TAG, "disconnected " + name.flattenToShortString()); }
        }, BIND_AUTO_CREATE);
        Log.i(TAG, "bindService: " + bound);
    }

    private static String providers() {
        StringBuilder b = new StringBuilder();
        for (Provider p : Security.getProviders()) b.append(b.length() > 0 ? " " : "").append(p.getName());
        return b.toString();
    }
    /* Whose TLS the app has, and what a socket of it keeps of the protocols asked for. */
    private static String tls() throws Exception {
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, null, null);
        try (SSLSocket s = (SSLSocket) tls.getSocketFactory().createSocket()) {
            SSLParameters p = s.getSSLParameters();
            // (By reflection, as Android's SDK of the tests has not got them.)
            SSLParameters.class.getMethod("setApplicationProtocols", String[].class).invoke(p, (Object) new String[] { "h2", "http/1.1" });
            s.setSSLParameters(p);
            Object kept = SSLParameters.class.getMethod("getApplicationProtocols").invoke(s.getSSLParameters());
            return "TLS by " + tls.getProvider().getName() + ", its sockets " + s.getClass().getName() + " asked for " + Arrays.toString((Object[]) kept) + "; by default "
                + SSLContext.getDefault().getProvider().getName() + "; HttpsURLConnection's " + HttpsURLConnection.getDefaultSSLSocketFactory().getClass().getName();
        }
    }
    private void security() {
        try {
            Log.i(TAG, "security: at first " + providers() + "; " + tls());
            // (On a phone theirs was there 14 s after the app began.)
            long began = SystemClock.uptimeMillis();
            while (Security.getProvider("GmsCore_OpenSSL") == null && SystemClock.uptimeMillis() - began < 40000) SystemClock.sleep(250);
            Log.i(TAG, "security: " + (SystemClock.uptimeMillis() - began) + " ms later " + providers() + "; " + tls());
            Context theirs = createPackageContext("com.google.android.gms", CONTEXT_INCLUDE_CODE | CONTEXT_IGNORE_SECURITY);
            theirs.getClassLoader().loadClass("com.google.android.gms.common.security.ProviderInstallerImpl").getMethod("insertProvider", Context.class).invoke(null, theirs);
            Log.i(TAG, "security: the app asked for theirs: " + providers() + "; " + tls());
            SSLContext newer = SSLContext.getInstance("TLSv1.3");
            newer.init(null, null, null);
            Log.i(TAG, "security: TLSv1.3 by " + newer.getProvider().getName() + ", " + newer.getSocketFactory().getClass().getName());
        } catch (Throwable t) {
            Log.e(TAG, "security: failed", t);
        }
    }

    private static void ask(IBinder binder) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            long t0 = SystemClock.uptimeMillis();
            data.writeInterfaceToken(DESCRIPTOR);
            binder.transact(1, data, reply, 0);
            reply.readException();
            String id = reply.readString();
            Log.i(TAG, "getId: " + (id == null ? "null" : id.length() + " characters") + " in " + (SystemClock.uptimeMillis() - t0) + " ms");
            data.recycle(); reply.recycle();
            data = Parcel.obtain(); reply = Parcel.obtain();
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(1);
            binder.transact(2, data, reply, 0);
            reply.readException();
            Log.i(TAG, "isLimitAdTrackingEnabled: " + (reply.readInt() != 0));
        } catch (Throwable t) {
            Log.e(TAG, "asking the service", t);
        } finally {
            data.recycle(); reply.recycle();
        }
    }
}

package megler.test.gmsstand;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;
import java.util.Arrays;

/**
 * A screen of the stand-in's, as Google Play services' sign-in is: it runs in the app that starts it, and what it asks of
 * their process it asks as them. Its result says how that went ("ok", or what did not). A receiver it registers hears what is
 * broadcast to their package, by itself and by their services, and to all (SAID).
 */
public class Screen extends Activity {
    private static final String TAG = "GmsScreen";
    private ServiceConnection connection;
    static final String SAID = "com.google.android.gms.standin.SAID";
    private final java.util.List<String> heard = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private final android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) { heard.add(i.getStringExtra("what")); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        registerReceiver(receiver, new android.content.IntentFilter(SAID));
        connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder b) {
                new Thread(() -> {
                    String said;
                    try { said = ask(b); } catch (Throwable t) { Log.e(TAG, "asked their own process", t); said = t.toString(); }
                    final String why = said;
                    runOnUiThread(() -> { setResult(RESULT_OK, new Intent().putExtra("said", why)); finish(); });
                }, "gmsscreen").start();
            }
            @Override public void onServiceDisconnected(ComponentName name) {}
        };
        if (!bindService(new Intent("megler.test.gmsstand.API").setPackage(getPackageName()), connection, BIND_AUTO_CREATE)) {
            setResult(RESULT_OK, new Intent().putExtra("said", "their API is not bound"));
            finish();
        }
    }
    @Override public void onDestroy() { super.onDestroy(); unbindService(connection); unregisterReceiver(receiver); }

    /* A broadcast to their package from here, from their service, and one of its to all: each heard once. */
    private String broadcasts(IBinder b) throws Exception {
        sendBroadcast(new Intent(SAID).setPackage(getPackageName()).putExtra("what", "mine"));
        for (int k = 0; k < 100 && heard.isEmpty(); k++) Thread.sleep(50);
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        b.transact(9, d, r, 0);
        d.recycle(); r.recycle();
        for (int k = 0; k < 200 && heard.size() < 3; k++) Thread.sleep(50);
        Thread.sleep(300);
        return heard.equals(Arrays.asList("mine", "theirs", "all")) ? null : "broadcasts heard: " + heard;
    }

    private String ask(IBinder b) throws Exception {
        String wrong = broadcasts(b);
        if (wrong == null) wrong = Sources.ask(this, b, getPackageName(), Process.myUid());
        if (wrong != null) return wrong;
        if (b instanceof Binder) {
            Log.i(TAG, "their API runs in this process, as this screen does");
            return "ok";
        }
        final int[] called = new int[] { -1 };
        Binder back = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                called[0] = Binder.getCallingUid();
                reply.writeBundle(new Bundle());
                return true;
            }
        };
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        d.writeStrongBinder(back);
        b.transact(3, d, r, 0);
        Bundle who = r.readBundle(getClassLoader());
        d.recycle(); r.recycle();
        String[] packages = who.getStringArray("packages");
        if (who.getInt("uid") != who.getInt("myUid") || packages == null || !Arrays.asList(packages).contains(getPackageName()))
            return "their process takes this screen for uid " + who.getInt("uid") + ", " + Arrays.toString(packages);
        if (called[0] != Process.myUid()) return "called back by uid " + called[0];
        Cursor c = getContentResolver().query(Uri.parse("content://com.google.android.gms.standin.rows/x"), null, null, null, null);
        if (c == null || !c.moveToFirst()) return "no rows";
        String caller = c.getString(5);
        c.close();
        if (!getPackageName().equals(caller)) return "their provider takes this screen for " + caller;
        Log.i(TAG, "this screen is their own to their process: uid " + who.getInt("uid") + ", " + Arrays.toString(packages));
        return "ok";
    }
}

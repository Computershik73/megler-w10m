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
 * their process it asks as them. Its result says how that went ("ok", or what did not).
 */
public class Screen extends Activity {
    private static final String TAG = "GmsScreen";
    private ServiceConnection connection;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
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
    @Override public void onDestroy() { super.onDestroy(); unbindService(connection); }

    private String ask(IBinder b) throws Exception {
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

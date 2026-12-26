package megler.test.gmsstand;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

/** A service bound for a moment, whose onBind takes one: its client is told as it is destroyed ("megler.test.gmsstand.GONE"). */
public class Short extends Service {
    private String client;
    @Override public IBinder onBind(Intent intent) {
        client = intent.getStringExtra("client");
        SystemClock.sleep(1000);
        return new Binder();
    }
    @Override public void onDestroy() {
        Log.i(Api.TAG, "let go of by " + client);
        if (client != null) sendBroadcast(new Intent("megler.test.gmsstand.GONE").setPackage(client));
    }
}

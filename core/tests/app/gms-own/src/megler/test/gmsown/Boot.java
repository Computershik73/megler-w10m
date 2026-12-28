package megler.test.gmsown;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Hears Android's boot, as the receiver does by which Google Play services' modules begin their work after it. */
public class Boot extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) { Log.i("GmsOwnTest", "told of the boot: " + intent.getAction()); }
}

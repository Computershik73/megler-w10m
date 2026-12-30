package megler.test.push;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.TreeSet;

/** As FirebaseInstanceIdReceiver: asynchronous, its result said before it is finished. */
public class Messages extends BroadcastReceiver {
    @Override public void onReceive(final Context c, Intent i) {
        final Bundle x = i.getExtras();
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        StringBuilder b = new StringBuilder();
        for (String k : new TreeSet<>(x.keySet())) {
            Object v = x.get(k);
            b.append(' ').append(k).append('=');
            if (v instanceof byte[]) for (byte one : (byte[]) v) b.append(String.format("%02x", one));
            else b.append(v.toString().replace("\n", "<n>").replace("\t", "<t>"));
            b.append(':').append(v.getClass().getSimpleName());
        }
        Log.i("PushTest", "message to " + i.getPackage() + " ordered=" + isOrderedBroadcast() + " importance=" + me.importance + b);
        final PendingResult r = goAsync();
        if ("work".equals(x.getString("does"))) c.startService(new Intent(c, Work.class));
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Log.i("PushTest", "done with " + x.getString("n"));
            r.setResultCode(-1);
            r.finish();
        }, 200);
    }
}

package megler.test.push;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;

/** What a message has the app do for a while: longer than a process with nothing to do is left. */
public class Work extends Service {
    @Override public int onStartCommand(Intent i, int flags, final int id) {
        Log.i("PushTest", "work begins");
        new Handler().postDelayed(() -> { Log.i("PushTest", "work is done"); stopSelf(id); }, 9000);
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent i) { return null; }
}

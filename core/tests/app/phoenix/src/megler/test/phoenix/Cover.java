package megler.test.phoenix;

import android.app.Activity;
import android.app.Application;
import android.util.Log;

/** A page over Main, of the same process, which ends that process once Main has stopped under it, as Kuaishou's page that fetches the rest of its resources does. */
public class Cover extends Activity {
    @Override
    protected void onResume() {
        super.onResume();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            Log.i("PhoenixTest", "cover ends its process, main stopped: " + Main.sStopped + " in " + Application.getProcessName());
            android.os.Process.killProcess(android.os.Process.myPid());
        }, 1500);
    }
}

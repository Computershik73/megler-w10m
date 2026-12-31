package megler.test.keepon;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import android.widget.TextView;

/** See the manifest. */
public class Main extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final TextView t = new TextView(this);
        t.setText("on");
        setContentView(t);
        startForegroundService(new Intent(this, On.class));
        Log.i("KeepOnTest", "opened");
    }

    public static class On extends Service {
        private static PowerManager.WakeLock held;
        @Override public IBinder onBind(Intent i) { return null; }
        @Override public int onStartCommand(Intent i, int flags, int id) {
            final NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            m.createNotificationChannel(new NotificationChannel("on", "On", NotificationManager.IMPORTANCE_LOW));
            startForeground(1, new Notification.Builder(this, "on").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("on").setOngoing(true).build());
            if (held == null) {
                held = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "megler:keepon");
                held.acquire();
                new Thread(() -> { for (long n = 0;; n++) { try { Thread.sleep(200); } catch (InterruptedException e) { } } }, "never rests").start();
            }
            Log.i("KeepOnTest", "the service is in the foreground, the wake lock held " + held.isHeld());
            return START_STICKY;
        }
    }
}

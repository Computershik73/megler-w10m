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
        /* A messenger's: a notification of the conversation, as WhatsApp and others post it, in the place of the one before of the same chat; "" says that it was read. */
        final String chat = x.getString("chat"), says = x.getString("says", "");
        if (chat != null) {
            android.app.NotificationManager m = (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            m.createNotificationChannel(new android.app.NotificationChannel("chats", "Chats", android.app.NotificationManager.IMPORTANCE_HIGH));
            if (says.isEmpty()) m.cancel(chat, 1);
            else m.notify(chat, 1, new android.app.Notification.Builder(c, "chats").setSmallIcon(android.R.drawable.ic_dialog_email).setAutoCancel(true)
                .setContentIntent(android.app.PendingIntent.getActivity(c, chat.hashCode(), new Intent(c, Main.class).putExtra("chat", chat), android.app.PendingIntent.FLAG_IMMUTABLE))
                .setStyle(new android.app.Notification.MessagingStyle("Me").addMessage(says, System.currentTimeMillis(), chat)).setContentTitle(chat).setContentText(says).build());
        }
        if ("work".equals(x.getString("does"))) c.startService(new Intent(c, Work.class));
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Log.i("PushTest", "done with " + x.getString("n"));
            r.setResultCode(-1);
            r.finish();
        }, 200);
    }
}

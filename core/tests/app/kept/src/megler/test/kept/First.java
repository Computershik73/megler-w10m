package megler.test.kept;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.TaskStackBuilder;
import android.content.Intent;
import android.os.Bundle;

/** Opens the next page for a result the first time it is in front: Second, or Over where the run is about a page that leaves this one to be seen. */
public class First extends Page {
    private boolean mOpened;
    @Override String typed() { return "typed into the first"; }
    @Override String name() { return "first"; }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        mOpened = state != null || App.told(this, "noted");
        if (state == null && App.told(this, "notes")) note();
    }
    /** (The run "notes".) A notification whose page is Second, with this one above it, as an app gives the pages that lead to it. */
    private void note() {
        final NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        m.createNotificationChannel(new NotificationChannel("notes", "Notes", NotificationManager.IMPORTANCE_DEFAULT));
        final PendingIntent page = TaskStackBuilder.create(this).addNextIntent(new Intent(this, First.class).putExtra("mark", new Mark(8, "above")))
            .addNextIntent(new Intent(this, Second.class).putExtra("mark", new Mark(9, "noted"))).getPendingIntent(0, PendingIntent.FLAG_UPDATE_CURRENT);
        m.notify(1, new Notification.Builder(this, "notes").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Second").setContentText("with First above it").setContentIntent(page).build());
    }
    @Override protected void onResume() {
        super.onResume();
        if (mOpened) return;
        mOpened = true;
        startActivityForResult(new Intent(this, App.told(this, "over") ? Over.class : Second.class).putExtra("mark", new Mark(4, "asked too")), 11);
    }
}

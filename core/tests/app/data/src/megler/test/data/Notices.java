package megler.test.data;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * The app's notifications, kept as Android keeps them and shown by the phone (megler.Notifications). What the phone is given the
 * test sees at its end (mg_java_tests.c, notices_show: a line "phone: shows ..." for each), and it does there what the line under
 * the title asks of a user: "press", "away", "button 0", "reply 2 Hello there". What the app hears of that comes to a receiver.
 */
final class Notices {
    private Notices() {}
    private static final String ACTION = "megler.test.NOTICE";
    private static final List<String> sHeard = new ArrayList<>();

    /** The page of the notification the first run leaves behind, which the test presses in the second: it says what it was opened with. */
    public static final class Page extends Activity {
        @Override protected void onCreate(Bundle b) {
            super.onCreate(b);
            Intent i = getIntent();
            Log.i("DataTest", "page-of-notice word=" + i.getStringExtra("word") + " words=" + i.getStringArrayListExtra("words") + " at=" + i.getParcelableExtra("at") + " data=" + i.getData());
            finish();
        }
    }

    private static PendingIntent told(Context c, String what) {
        return PendingIntent.getBroadcast(c, what.hashCode(), new Intent(ACTION).setPackage(c.getPackageName()).putExtra("what", what), PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private static Notification.Builder one(Context c, String channel, String title, String text) {
        return new Notification.Builder(c, channel).setSmallIcon(android.R.drawable.ic_dialog_email).setShowWhen(false).setContentTitle(title).setContentText(text);
    }
    private static String kept(NotificationManager m) {
        TreeSet<Integer> ids = new TreeSet<>();
        for (StatusBarNotification s : m.getActiveNotifications()) ids.add(s.getId());
        return ids.toString();
    }

    static void start(Activity a) {
        final NotificationManager m = (NotificationManager) a.getSystemService(Context.NOTIFICATION_SERVICE);
        final StringBuilder bad = new StringBuilder();
        String[] left = new java.io.File(a.getDataDir(), ".megler_notifications").list();
        final boolean first = left == null || left.length == 0;
        BroadcastReceiver heard = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                Bundle said = RemoteInput.getResultsFromIntent(i);
                sHeard.add(i.getStringExtra("what") + (said != null ? " " + said.getCharSequence("words") + " " + RemoteInput.getResultsSource(i) : ""));
            }
        };
        a.registerReceiver(heard, new IntentFilter(ACTION));
        NotificationChannel off = new NotificationChannel("notices-off", "Off", NotificationManager.IMPORTANCE_NONE);
        m.createNotificationChannel(new NotificationChannel("notices-talk", "Talk", NotificationManager.IMPORTANCE_HIGH));
        m.createNotificationChannel(new NotificationChannel("notices-usual", "Usual", NotificationManager.IMPORTANCE_DEFAULT));
        m.createNotificationChannel(new NotificationChannel("notices-news", "News", NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(off);
        NotificationChannel mute = new NotificationChannel("notices-mute", "Mute", NotificationManager.IMPORTANCE_HIGH);
        mute.setSound(null, null);
        m.createNotificationChannel(mute);

        Bitmap face = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        face.eraseColor(0xffff0000);
        RemoteInput words = new RemoteInput.Builder("words").setLabel("Your words").build();
        Notification.Action reply = new Notification.Action.Builder(null, "Reply", told(a, "replied")).addRemoteInput(words).build();
        PendingIntent page = PendingIntent.getActivity(a, 77, new Intent(a, a.getClass()), 0);
        Notification talk = one(a, "notices-talk", "Anna", "Hi").setSubText("reply 2 Hello there").setLargeIcon(face).setContentIntent(told(a, "content"))
            .addAction(new Notification.Action.Builder(null, "Read", told(a, "read")).build()).addAction(new Notification.Action.Builder(null, "Open", page).build()).addAction(reply).build();
        m.notify(1, talk);
        // The app's own copy is its own: what it does to it changes nothing that was posted.
        talk.extras.putCharSequence(Notification.EXTRA_TITLE, "changed");
        m.notify("tag", 2, one(a, "notices-talk", "Pressed", "goes").setSubText("press").setAutoCancel(true).setContentIntent(told(a, "content")).build());
        m.notify(3, one(a, "notices-talk", "Away", "goes").setSubText("away").setDeleteIntent(told(a, "away")).build());
        m.notify(4, one(a, "notices-talk", "Button", "stays").setSubText("button 0").addAction(new Notification.Action.Builder(null, "Do", told(a, "done")).build()).build());
        m.notify(5, one(a, "notices-news", "News", "low").build());
        m.notify(6, one(a, "notices-usual", "Usual", "in front").build());
        m.notify(7, one(a, "notices-mute", "Mute", "no sound").build());
        m.notify(8, one(a, "notices-talk", "Running", "on and on").setOngoing(true).build());
        m.notify(9, one(a, "notices-talk", "Load", "half").setProgress(10, 5, false).build());
        m.notify(10, one(a, "notices-none", "Nowhere", "no channel").build());
        m.notify(11, one(a, "notices-off", "Off", "blocked").build());
        // One of a package that runs in this app's process, as Google Play services' code does: it is not the app's.
        Context guest = new android.content.ContextWrapper(a) {
            @Override public android.content.pm.ApplicationInfo getApplicationInfo() {
                android.content.pm.ApplicationInfo i = new android.content.pm.ApplicationInfo(super.getApplicationInfo());
                i.packageName = "com.example.guest";
                return i;
            }
        };
        m.notify(20, one(guest, "notices-talk", "Guest", "of another app").build());
        // A group: the summary comes first and has nothing of its own to say once its messages are there.
        m.notify(12, one(a, "notices-talk", "Two messages", "in a group").setGroup("g").setGroupSummary(true).build());
        m.notify(13, one(a, "notices-talk", "First", "of two").setGroup("g").build());
        m.notify(14, one(a, "notices-talk", "Second", "of two").setGroup("g").build());
        m.notify(15, one(a, "notices-talk", "Alone", "a summary of nothing").setGroup("h").setGroupSummary(true).build());
        Person anna = new Person.Builder().setName("Anna").build(), boris = new Person.Builder().setName("Boris").build(), me = new Person.Builder().setName("Me").build();
        m.notify(16, one(a, "notices-talk", "", "").setStyle(new Notification.MessagingStyle(me).setConversationTitle("Trip").setGroupConversation(true)
            .addMessage("Hi", 1000, anna).addMessage("Where\nto?", 2000, boris)).build());
        m.notify(17, one(a, "notices-talk", "Short", "lived").setTimeoutAfter(300).setDeleteIntent(told(a, "timeout")).build());
        Notification.Builder once = one(a, "notices-talk", "Once", "one").setOnlyAlertOnce(true);
        m.notify(18, once.build());
        m.notify(18, once.setContentText("two").build());
        m.notify(18, once.build());
        Animations.is(bad, "kept at once", "[1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 13, 14, 15, 16, 17, 18]", kept(m));
        for (StatusBarNotification s : m.getActiveNotifications()) if (s.getId() == 1) Animations.is(bad, "the posted one's title", "Anna", s.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE));
        Animations.is(bad, "allowed", true, m.areNotificationsEnabled());

        final Handler h = new Handler(Looper.getMainLooper());
        final long give = System.nanoTime() + 60000000000L;
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (sHeard.size() < 5 && System.nanoTime() < give) { h.postDelayed(this, 50); return; }
                Animations.is(bad, "what the user did", "[away, content, done, replied Hello there 0, timeout]", new TreeSet<>(sHeard));
                Animations.is(bad, "kept after that", "[1, 4, 5, 6, 7, 8, 9, 12, 13, 14, 15, 16, 18]", kept(m));
                // The summary takes its messages along; another's tag is another notification.
                m.cancel(12);
                m.cancel("tag", 5);
                Animations.is(bad, "kept without the group", "[1, 4, 5, 6, 7, 8, 9, 15, 16, 18]", kept(m));
                m.cancelAll();
                Animations.is(bad, "kept at the end", "[]", kept(m));
                a.unregisterReceiver(heard);
                if (first) {
                    Intent there = new Intent(a, Page.class).setData(Uri.parse("talk:7")).putExtra("word", "kept").putExtra("at", new android.graphics.Point(3, 4))
                        .putStringArrayListExtra("words", new ArrayList<>(java.util.Arrays.asList("a", "b")));
                    m.notify("left", 19, one(a, "notices-talk", "Left", "for the next run").setContentIntent(PendingIntent.getActivity(a, 78, there, 0)).build());
                }
                for (String id : new String[] { "talk", "usual", "news", "off", "mute" }) m.deleteNotificationChannel("notices-" + id);
                Log.i("DataTest", bad.length() == 0 ? "notices ok" : "notices FAILED: " + bad);
            }
        }, 700);
    }
}

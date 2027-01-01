// Megler: the app's notifications, kept as Android's system keeps them for an app (NotificationManagerService) and given to the
// phone to show as its own (core/include/megler.h: megler_notification_host; the shell's player/NotificationHost.cpp makes
// Windows' toasts of them).
//
// Why. NotificationManager.notify wrote a line in the log, and that was all: a messenger that ran on minimized (Settings, In the
// Background) got its messages, and its user heard of none of them.
//
// What is kept is what Android keeps: the notification as it was at notify() (a copy, which the app changes no more), under its
// tag and id, until it is canceled, put away or its time is over; getActiveNotifications gives them back. One in a channel the app
// has not made is not taken from an app made for Android 8 or later, nor one in a channel that is blocked; cancel and cancelAll leave
// a foreground service's; a group's summary takes its messages along; fifty at once, as Android has it.
//
// What the user is shown is less than on Android, since Windows' toasts are no status bar. Not shown:
//   - what only says that something runs: a foreground service's, an ongoing one (FLAG_ONGOING_EVENT), one with a progress bar -- except
//     a call that comes in or an alarm that rings (a full screen intent and its category);
//   - a player's (MediaStyle with its session, the category transport): the phone's own media controls show it (MediaSession);
//   - a group's summary while messages of the group are there, whose words it repeats;
//   - one with no words of its own (a view of the app's own making and no ticker).
// Shown without a banner and a sound (MEGLER_NOTIFICATION_QUIET, it waits in the action centre): one of a channel of low
// importance; one that asks to alert only once and is there already; one whose group alerts for it; and, while the app is in front, any
// below high importance -- Android gives those no heads-up either, and the app shows the message itself. The last kind's sound is heard on
// Android all the same, and the host is told so (MEGLER_NOTIFICATION_HEARD): Windows sounds none that has no banner, BlackBerry 10 does.
//
// The words never go in the log: a user's log is sent to others.
package megler;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import java.util.ArrayList;
import java.util.LinkedHashMap;

public final class Notifications {
    private Notifications() {}

    private static final String TAG = "Megler";
    /* How one is shown (megler.h, MEGLER_NOTIFICATION_*). */
    private static final int QUIET = 1, SILENT = 2, CALL = 4, ALARM = 8, ROUND = 16, HEARD = 32, NOT = -1;
    /* What the user did with it (megler_notification_answer): pressed it, put it away, or else a button by its number. */
    private static final int PRESSED = -1, PUT_AWAY = -2;
    /* Android's MAX_PACKAGE_NOTIFICATIONS; the buttons a toast has; the most pixels a side of the two pictures; the words' most characters. */
    private static final int MOST = 50, BUTTONS = 5, ICON = 144, PICTURE = 720, TITLE = 200, TEXT = 1000;
    /* How long a group's summary waits for the group's messages, which an app posts beside it. */
    private static final long SUMMARY_MS = 400;

    private static final class Posted {
        final String tag, key;
        final int id;
        final Notification n;
        final int importance;
        final boolean sound;       // whether its channel, or itself, has a sound
        final long time = System.currentTimeMillis();
        boolean shown;             // the phone has it
        String told;               // with these words and buttons
        Runnable over;             // its time is over (setTimeoutAfter)
        boolean quiet;             // left by a service, not news: a phone had it all along
        Posted(String tag, int id, Notification n, int importance, boolean sound) {
            this.tag = tag; this.id = id; this.n = n; this.importance = importance; this.sound = sound;
            key = key(tag, id);
        }
        boolean service() { return n.isForegroundService(); }
    }
    /** By key, in the order they came; its lock is held for everything here, the host's calls too, which return at once. */
    private static final LinkedHashMap<String, Posted> sPosted = new LinkedHashMap<>();
    /** What the user did while the app's window was hidden and that opens one of its pages: done as it is back (resumed). */
    private static final ArrayList<String> sWaiting = new ArrayList<>();

    /** A name of sixteen digits for a tag and an id: Windows takes no more before 10.0.15063 (FNV-1a, 64 bits). */
    private static String key(String tag, int id) {
        String s = (tag != null ? "t" + tag : "") + "\n" + id;
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) { h ^= s.charAt(i); h *= 0x100000001b3L; }
        String hex = Long.toHexString(h);
        return "0000000000000000".substring(hex.length()) + hex;
    }

    private static Handler main() { return new Handler(Looper.getMainLooper()); }

    // ---- what the app does

    /** notify(): posted, or in the place of the one with this tag and id. */
    public static void post(NotificationManager m, String tag, int id, Notification given) { post(m, tag, id, given, false); }

    private static void post(NotificationManager m, String tag, int id, Notification given, boolean service) {
        if (given == null) { Log.w(TAG, "notification " + id + ": none given"); return; }
        Notification n = given.clone();
        // (Google Play services' code in this process has notifications of its own, which on Android are another app's.)
        android.content.pm.ApplicationInfo by = n.extras.getParcelable(Notification.EXTRA_BUILDER_APPLICATION_INFO);
        if (by != null && by.packageName != null && !by.packageName.equals(Native.packageName())) {
            Log.i(TAG, "notification " + id + ": of " + by.packageName + ", which runs in this app's process: not the app's");
            return;
        }
        boolean newer = Manifest.targetSdk >= 26;
        NotificationChannel c = newer ? m.getNotificationChannel(n.getChannelId(), n.getShortcutId()) : null;
        if (newer && c == null) {
            Log.e("NotificationService", "No Channel found for pkg=" + Native.packageName() + ", channelId=" + n.getChannelId() + ", id=" + id + ", tag=" + tag);
            return;
        }
        int importance = c != null ? c.getImportance() : byPriority(n);
        if (c != null && c.getGroup() != null) {
            NotificationChannelGroup g = m.getNotificationChannelGroup(c.getGroup());
            if (g != null && g.isBlocked()) importance = NotificationManager.IMPORTANCE_NONE;
        }
        if (importance == NotificationManager.IMPORTANCE_NONE) { Log.i(TAG, "notification " + id + ": its channel is blocked"); return; }
        boolean sound = c != null ? c.getSound() != null : (n.defaults & Notification.DEFAULT_SOUND) != 0 || n.sound != null;
        synchronized (sPosted) {
            Posted p = new Posted(tag, id, n, importance, sound), old = sPosted.get(p.key);
            if (old == null && sPosted.size() >= MOST) {
                Log.e("NotificationService", "Package has already posted or enqueued " + MOST + " notifications.  Not showing more.  package=" + Native.packageName());
                return;
            }
            // (Only the system says that one is a service's: an app's own word for it is not taken, and the service's stays one.)
            if (service || old != null && old.service()) n.flags |= Notification.FLAG_FOREGROUND_SERVICE;
            else n.flags &= ~Notification.FLAG_FOREGROUND_SERVICE;
            if (old != null) { p.shown = old.shown; p.told = old.told; if (old.over != null) main().removeCallbacks(old.over); }
            sPosted.remove(p.key);
            sPosted.put(p.key, p);
            if (n.getTimeoutAfter() > 0) {
                p.over = () -> { synchronized (sPosted) { if (sPosted.get(p.key) != p) return; remove(p); } send(p.n.deleteIntent, null); };
                main().postDelayed(p.over, n.getTimeoutAfter());
            }
            show(p);
        }
    }

    /** The importance Android gives one of an app from before the channels, by its priority. */
    private static int byPriority(Notification n) {
        if (n.fullScreenIntent != null || n.priority >= Notification.PRIORITY_HIGH) return NotificationManager.IMPORTANCE_HIGH;
        return n.priority <= Notification.PRIORITY_MIN ? NotificationManager.IMPORTANCE_MIN
            : n.priority == Notification.PRIORITY_LOW ? NotificationManager.IMPORTANCE_LOW : NotificationManager.IMPORTANCE_DEFAULT;
    }

    /** cancel(): gone, with its group's messages where it is their summary; a foreground service's stays, as on Android. */
    public static void cancel(String tag, int id) {
        synchronized (sPosted) {
            Posted p = sPosted.get(key(tag, id));
            if (p != null && !p.service()) remove(p);
        }
    }
    public static void cancelAll() {
        synchronized (sPosted) { for (Posted p : new ArrayList<>(sPosted.values())) if (!p.service()) remove(p); }
    }

    /** getActiveNotifications(): copies, as Android's binder hands them over. */
    public static StatusBarNotification[] active() {
        ArrayList<StatusBarNotification> all = new ArrayList<>();
        String pkg = Native.packageName();
        synchronized (sPosted) {
            for (Posted p : sPosted.values())
                all.add(new StatusBarNotification(pkg, pkg, p.id, p.tag, android.os.Process.myUid(), android.os.Process.myPid(), p.n.clone(), android.os.Process.myUserHandle(), null, p.time));
        }
        return all.toArray(new StatusBarNotification[0]);
    }

    /** startForeground(): the service's notification, in the place of the one it had under another id. */
    public static void foreground(android.app.Service s, int before, int id, Notification n) {
        if (before != 0 && before != id) foregroundOver(before, true);
        if (n != null) post((NotificationManager) s.getSystemService(android.content.Context.NOTIFICATION_SERVICE), null, id, n, true);
    }
    /** The service is in the foreground no more: its notification goes, or stays as one of the app's own. */
    public static void foregroundOver(int id, boolean remove) {
        synchronized (sPosted) {
            Posted p = sPosted.get(key(null, id));
            if (p == null) return;
            p.n.flags &= ~Notification.FLAG_FOREGROUND_SERVICE;
            if (remove) remove(p);
            else { p.quiet = true; show(p); }
        }
    }

    // ---- what the phone shows (under sPosted's lock)

    private static boolean inGroupOf(Posted p, Posted summary) { return p != summary && p.n.isGroupChild() && p.n.getGroup().equals(summary.n.getGroup()); }

    private static void remove(Posted p) {
        sPosted.remove(p.key);
        if (p.over != null) main().removeCallbacks(p.over);
        hide(p);
        if (p.n.isGroupSummary()) for (Posted q : new ArrayList<>(sPosted.values())) if (inGroupOf(q, p) && !q.service()) remove(q);
    }
    private static void hide(Posted p) {
        if (p.shown) { Native.notificationHide(p.key); page(p.key).delete(); }
        p.shown = false;
    }

    private static void show(Posted p) {
        if (p.n.isGroupSummary()) {
            // (Its messages come beside it, before or after: which it has is seen a moment later.)
            main().postDelayed(() -> { synchronized (sPosted) { if (sPosted.get(p.key) == p) showNow(p); } }, SUMMARY_MS);
            return;
        }
        if (p.n.isGroupChild()) for (Posted q : sPosted.values()) if (q.n.isGroupSummary() && inGroupOf(p, q)) hide(q);
        showNow(p);
    }

    private static void showNow(Posted p) {
        Notification n = p.n;
        String title = words(n.extras.getCharSequence(Notification.EXTRA_TITLE), TITLE), text = text(n);
        int how = title.isEmpty() && text.isEmpty() ? NOT : how(p);
        if (how == NOT) {
            hide(p);
            Log.i(TAG, "notification " + p.id + ": kept, not shown (" + why(p, title.isEmpty() && text.isEmpty()) + ")");
            return;
        }
        StringBuilder buttons = new StringBuilder();
        for (int i = 0, some = 0; n.actions != null && i < n.actions.length && some < BUTTONS; i++) {
            Notification.Action a = n.actions[i];
            String name = a == null || a.actionIntent == null || a.isContextual() ? "" : line(a.title);
            if (name.isEmpty()) continue;
            RemoteInput asks = asks(a);
            buttons.append(i).append('\t').append(asks != null ? 2 : a.actionIntent.isActivity() ? 0 : 1).append('\t').append(name).append('\t').append(asks != null ? line(asks.getLabel()) : "").append('\n');
            some++;
        }
        String sub = words(n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT), TITLE), told = title + "\u0000" + text + "\u0000" + sub + "\u0000" + buttons;
        // (One that is there and says the same again with no sound: nothing for the user to see. Apps post theirs anew at each step of theirs.)
        if (p.shown && (how & (QUIET | HEARD)) == QUIET && told.equals(p.told) && n.getTimeoutAfter() == 0) { keepPage(p); return; }
        int[] sizes = new int[4];
        int[] icon = pixels(icon(n), ICON, sizes, 0), picture = pixels(picture(n), PICTURE, sizes, 2);
        boolean time = n.showsTime() && !n.showsChronometer();
        Native.notificationShow(p.key, title, text, sub, buttons.toString(), how, time ? n.when : 0, n.getTimeoutAfter() > 0 ? p.time + n.getTimeoutAfter() : 0,
            icon, sizes[0], sizes[1], picture, sizes[2], sizes[3]);
        p.shown = true;
        p.told = told;
        keepPage(p);
        Log.i(TAG, "notification " + p.id + ": shown" + ((how & HEARD) != 0 ? ", with no banner, to be heard" : (how & QUIET) != 0 ? ", with no banner" : (how & SILENT) != 0 ? ", with no sound" : "") + ((how & CALL) != 0 ? ", a call" : (how & ALARM) != 0 ? ", an alarm" : ""));
    }

    private static boolean progress(Notification n) { return n.extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 || n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE); }
    private static boolean media(Notification n) { return n.isMediaNotification() || Notification.CATEGORY_TRANSPORT.equals(n.category); }
    private static boolean covered(Posted summary) {
        if (summary.n.isGroupSummary()) for (Posted q : sPosted.values()) if (inGroupOf(q, summary)) return true;
        return false;
    }
    private static String why(Posted p, boolean wordless) {
        return wordless ? "it has no words" : media(p.n) ? "a player's" : p.service() ? "a foreground service's" : p.n.isOngoingEvent() ? "ongoing" : progress(p.n) ? "a progress" : "its group's messages are";
    }

    private static int how(Posted p) {
        Notification n = p.n;
        boolean rings = !p.quiet && n.fullScreenIntent != null && p.importance >= NotificationManager.IMPORTANCE_HIGH;
        int look = n.isStyle(Notification.MessagingStyle.class) || n.isStyle(Notification.CallStyle.class) ? ROUND : 0;
        if (rings && Notification.CATEGORY_CALL.equals(n.category)) return look | CALL;
        if (rings && Notification.CATEGORY_ALARM.equals(n.category)) return look | ALARM;
        if (p.service() || n.isOngoingEvent() || media(n) || progress(n) || covered(p)) return NOT;
        if (p.quiet || p.importance <= NotificationManager.IMPORTANCE_LOW || p.shown && (n.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0 || n.suppressAlertingDueToGrouping()) return look | QUIET;
        if (p.importance < NotificationManager.IMPORTANCE_HIGH && !AppRunner.pausedByHost()) return look | QUIET | (p.sound ? HEARD : 0);
        return p.sound ? look : look | SILENT;
    }

    // ---- its words and pictures

    private static String words(CharSequence s, int most) {
        String t = s == null ? "" : s.toString().trim();
        return t.length() <= most ? t : t.substring(0, Character.isHighSurrogate(t.charAt(most - 1)) ? most - 1 : most) + "\u2026";
    }
    private static String line(CharSequence s) { return words(s, TITLE).replaceAll("[\\t\\r\\n]+", " "); }

    /** The text of the notification opened: the big text, an inbox's lines, a conversation's last messages; else its one line; else its ticker. */
    private static String text(Notification n) {
        Bundle e = n.extras;
        CharSequence text = null;
        if (n.isStyle(Notification.BigTextStyle.class)) text = e.getCharSequence(Notification.EXTRA_BIG_TEXT);
        else if (n.isStyle(Notification.InboxStyle.class)) text = lines(e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES));
        else if (n.isStyle(Notification.MessagingStyle.class)) {
            java.util.List all = Notification.MessagingStyle.Message.getMessagesFromBundleArray(e.getParcelableArray(Notification.EXTRA_MESSAGES));
            boolean group = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION);
            ArrayList<CharSequence> last = new ArrayList<>();
            for (Object o : all.subList(Math.max(0, all.size() - 3), all.size())) {
                Notification.MessagingStyle.Message m = (Notification.MessagingStyle.Message) o;
                if (words(m.getText(), 1).isEmpty()) continue;
                last.add(group && m.getSender() != null ? m.getSender() + ": " + m.getText() : m.getText());
            }
            text = lines(last.toArray(new CharSequence[0]));
        }
        String t = words(text, TEXT);
        if (t.isEmpty()) t = words(e.getCharSequence(Notification.EXTRA_TEXT), TEXT);
        return t.isEmpty() && words(e.getCharSequence(Notification.EXTRA_TITLE), 1).isEmpty() ? words(n.tickerText, TEXT) : t;
    }
    private static CharSequence lines(CharSequence[] some) {
        StringBuilder b = new StringBuilder();
        if (some != null) for (CharSequence s : some) if (s != null && s.length() > 0) b.append(b.length() > 0 ? "\n" : "").append(line(s));
        return b;
    }

    /** The input that takes words of the user's own, null for a button that asks for none. */
    private static RemoteInput asks(Notification.Action a) {
        if (a.getRemoteInputs() != null) for (RemoteInput r : a.getRemoteInputs()) if (r.getAllowFreeFormInput()) return r;
        return null;
    }

    /** Its large icon; in a conversation without one, whoever wrote last. */
    private static Object icon(Notification n) {
        if (n.getLargeIcon() != null) return n.getLargeIcon();
        if (n.largeIcon != null) return n.largeIcon;
        if (n.isStyle(Notification.MessagingStyle.class)) {
            java.util.List all = Notification.MessagingStyle.Message.getMessagesFromBundleArray(n.extras.getParcelableArray(Notification.EXTRA_MESSAGES));
            Notification.MessagingStyle.Message m = Notification.MessagingStyle.findLatestIncomingMessage(all);
            if (m != null && m.getSenderPerson() != null) return m.getSenderPerson().getIcon();
        }
        return null;
    }
    private static Object picture(Notification n) {
        if (!n.isStyle(Notification.BigPictureStyle.class)) return null;
        Object b = n.extras.get(Notification.EXTRA_PICTURE);
        return b != null ? b : n.extras.get(Notification.EXTRA_PICTURE_ICON);
    }

    /** An Icon's or a Bitmap's pixels (ARGB), at most `most` a side, its size into sizes[at] and the one after; null for none and for one that cannot be read. */
    private static int[] pixels(Object of, int most, int[] sizes, int at) {
        try {
            Bitmap b = of instanceof Bitmap ? (Bitmap) of : null, made = null;
            if (of instanceof Icon) {
                Icon i = (Icon) of;
                if (i.getType() == Icon.TYPE_BITMAP) b = i.getBitmap();
                else {
                    Drawable d = i.loadDrawable(android.app.Application.meglerGet());
                    if (d == null) return null;
                    int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : most, h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : most;
                    float s = Math.min(1f, (float) most / Math.max(w, h));
                    w = Math.max(1, Math.round(w * s));
                    h = Math.max(1, Math.round(h * s));
                    b = made = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    d = d.mutate();
                    d.setBounds(0, 0, w, h);
                    d.draw(new android.graphics.Canvas(b));
                }
            }
            if (b == null || b.isRecycled() || b.getWidth() <= 0 || b.getHeight() <= 0) return null;
            float s = Math.min(1f, (float) most / Math.max(b.getWidth(), b.getHeight()));
            int w = Math.max(1, Math.round(b.getWidth() * s)), h = Math.max(1, Math.round(b.getHeight() * s));
            Bitmap small = s < 1f ? Bitmap.createScaledBitmap(b, w, h, true) : b;
            int[] px = new int[w * h];
            small.meglerPixels(px, 0, w, 0, 0, w, h);
            // (What is this method's own goes now, not when the collector comes to it.)
            if (small != b) small.recycle();
            if (made != null) made.recycle();
            sizes[at] = w;
            sizes[at + 1] = h;
            return px;
        } catch (RuntimeException e) {
            Log.w(TAG, "a notification's picture could not be read: " + e);
            return null;
        }
    }

    // ---- what the user does (main thread)

    /** The user pressed a notification or one of its buttons, or put it away (an EV_NOTIFIED event, core/src/drivers/mg_java.c). */
    public static void deliver() {
        String[] items = Native.pollNotified();
        if (items == null || items.length == 0 || items[0] == null) return;
        // (What opens a page of the app's waits for its window, which the shell is bringing back.)
        if (AppRunner.pausedByHost() && opens(items[0])) sWaiting.add(items[0]);
        else answer(items[0]);
    }
    /** The app's window is back and its page resumed. */
    static void resumed() {
        ArrayList<String> now = new ArrayList<>(sWaiting);
        sWaiting.clear();
        for (String it : now) answer(it);
    }

    /* "<key>\n<what>\n<reply>" */
    private static Posted of(String it) { synchronized (sPosted) { return sPosted.get(it.substring(0, it.indexOf('\n'))); } }
    private static int what(String it) { int a = it.indexOf('\n'); return Integer.parseInt(it.substring(a + 1, it.indexOf('\n', a + 1))); }
    private static PendingIntent intentOf(Posted p, int what) {
        if (what == PRESSED) return p.n.contentIntent != null ? p.n.contentIntent : p.n.fullScreenIntent;
        if (what == PUT_AWAY) return p.n.deleteIntent;
        return p.n.actions != null && what >= 0 && what < p.n.actions.length && p.n.actions[what] != null ? p.n.actions[what].actionIntent : null;
    }
    private static boolean opens(String it) {
        Posted p = of(it);
        PendingIntent i = p == null ? null : intentOf(p, what(it));
        return i != null && i.isActivity();
    }

    private static void answer(String it) {
        int what = what(it);
        Posted p = of(it);
        if (p == null) {
            // (Pressed in the action centre, where it was from an earlier run of the app: its page is opened all the same.)
            if (what != PRESSED || !requested(MARKER + it.substring(0, it.indexOf('\n')))) Log.i(TAG, "notification: " + said(what) + ", and the app has it no more");
            return;
        }
        Log.i(TAG, "notification " + p.id + ": " + said(what));
        // (The phone lets go of one that was pressed or put away: another post shows it again.)
        page(p.key).delete();
        synchronized (sPosted) {
            p.shown = false;
            if (what == PUT_AWAY || what == PRESSED && (p.n.flags & Notification.FLAG_AUTO_CANCEL) != 0 && !p.service()) remove(p);
        }
        Intent fill = null;
        final Notification.Action action = what >= 0 && p.n.actions != null && what < p.n.actions.length ? p.n.actions[what] : null;
        if (action != null) {
            RemoteInput asks = asks(action);
            if (asks != null) {
                Bundle said = new Bundle();
                said.putCharSequence(asks.getResultKey(), it.substring(it.indexOf('\n', it.indexOf('\n') + 1) + 1));
                fill = new Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
                RemoteInput.addResultsToIntent(action.getRemoteInputs(), fill, said);
                RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT);
            }
        }
        send(intentOf(p, what), fill);
    }
    private static String said(int what) { return what == PRESSED ? "pressed" : what == PUT_AWAY ? "put away" : "its button " + what + " pressed"; }

    // ---- the page of one whose app has ended meanwhile

    /** The shell's word for a notification that was pressed while the app did not run (megler_start_activity): its key follows. */
    static final String MARKER = "megler.notification:";
    /* The intents of what is shown, a file each, for that: on Android the system has them. Kept a week at most. */
    private static final long KEPT_MS = 7L * 24 * 60 * 60 * 1000;
    private static boolean sSwept;
    private static java.io.File page(String key) { return new java.io.File(new java.io.File(android.app.Application.meglerGet().getDataDir(), ".megler_notifications"), key); }

    /** Written beside the notification where pressing it opens a page: the intent, as Megler writes one for another process (megler.Flat). */
    private static void keepPage(Posted p) {
        java.io.File f = page(p.key);
        java.io.File[] all = sSwept ? null : f.getParentFile().listFiles();
        sSwept = true;
        if (all != null) for (java.io.File old : all) if (System.currentTimeMillis() - old.lastModified() > KEPT_MS) old.delete();
        PendingIntent i = intentOf(p, PRESSED);
        if (i == null || !i.isActivity()) { f.delete(); return; }
        f.getParentFile().mkdirs();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            // (With the pages that lead to it, where the app gave them: PendingIntent.getActivities.)
            final Intent[] started = i.meglerAll(i.meglerFilled(null));
            out.write(Flat.intent(started.length == 1 ? started[0] : new Intent(SEVERAL).putExtra(SEVERAL, started)));
        } catch (java.io.IOException | RuntimeException e) {
            Log.w(TAG, "a notification's page is not kept for after the app's end: " + e);
            f.delete();
        }
    }
    /** startRequested's: true for a notification's. The app has just been started for it, as from its launcher; its page comes over that. */
    static boolean requested(String request) {
        if (request == null || !request.startsWith(MARKER)) return false;
        String key = request.substring(MARKER.length());
        java.io.File f = page(key);
        Intent i = null;
        if (key.matches("[0-9a-f]{16}") && f.isFile()) {
            try {
                i = Flat.intent(java.nio.file.Files.readAllBytes(f.toPath()), AppRunner.classLoader());
            } catch (java.io.IOException | RuntimeException e) {
                Log.w(TAG, "a notification's page could not be read: " + e);
            }
            f.delete();
        }
        Log.i(TAG, "a notification of an earlier run was pressed: " + (i != null ? "its page is opened" : "it has no page that was kept"));
        if (i == null) return true;
        final android.os.Parcelable[] all = SEVERAL.equals(i.getAction()) ? i.getParcelableArrayExtra(SEVERAL) : null;
        if (all != null && all.length > 0) {
            final Intent[] each = new Intent[all.length];
            for (int k = 0; k < each.length; k++) each[k] = (Intent) all[k];
            each[0].addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            AppRunner.startActivities(android.app.Application.meglerGet(), each, null);
            return true;
        }
        AppRunner.startActivity(android.app.Application.meglerGet(), i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), -1, null);
        return true;
    }
    /* The action of an intent that carries several, and its extra's name. */
    private static final String SEVERAL = "megler.several";

    private static void send(PendingIntent i, Intent fill) {
        if (i == null) return;
        try {
            i.send(android.app.Application.meglerGet(), 0, fill);
        } catch (PendingIntent.CanceledException e) {
            Log.w(TAG, "a notification's intent was canceled");
        }
    }
}

package megler.test.data;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.service.notification.StatusBarNotification;

/**
 * The step "notification-fields": a notification as its own app reads it back -- what its builder was given, its style, its
 * buttons with what they take, a builder recovered of it, a copy and one through a parcel, what a watch and a car are told,
 * and it in the status bar's own. Instagram's notification manager asks each one its channel as it posts it, and had null
 * (report 332). Returns what did not hold, "" when all did.
 */
final class Notifications {
    private Notifications() {}

    private static void same(StringBuilder bad, String what, Object want, Object is) {
        if (is instanceof CharSequence) is = is.toString();
        if (want == null ? is != null : !want.equals(is)) bad.append(bad.length() > 0 ? "; " : "").append(what).append(' ').append(is).append(" and not ").append(want);
    }

    private static Object extra(Notification n, String key) { return n.extras.get(key); }

    static String all(Context c) throws Exception {
        StringBuilder bad = new StringBuilder();
        PendingIntent open = PendingIntent.getActivity(c, 901, new Intent(c, Main.class), 0), gone = PendingIntent.getBroadcast(c, 902, new Intent("megler.test.GONE"), 0);
        Bitmap face = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        RemoteInput input = new RemoteInput.Builder("words").setLabel("Reply").build();
        Notification.Action reply = new Notification.Action.Builder(Icon.createWithResource(c, android.R.drawable.ic_menu_send), "Reply", open).addRemoteInput(input)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).build();
        Person me = new Person.Builder().setName("Me").setKey("me").build();
        Person anna = new Person.Builder().setName("Anna").setKey("anna").setUri("tel:1").setImportant(true).build();
        Notification.Builder b = new Notification.Builder(c, "direct").setContentTitle("Anna").setContentText("Hi").setSubText("sub").setContentInfo("info")
            .setSmallIcon(android.R.drawable.ic_dialog_email).setLargeIcon(face).setGroup("g1").setSortKey("a").setWhen(5000).setShowWhen(true).setTicker("ticker")
            .setContentIntent(open).setDeleteIntent(gone).setAutoCancel(true).setOnlyAlertOnce(true).setCategory("msg").setColor(0x112233).setNumber(4)
            .setProgress(10, 3, false).setTimeoutAfter(60000).setShortcutId("s1").setBadgeIconType(Notification.BADGE_ICON_SMALL)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY).addPerson(anna).addAction(reply).addAction(null)
            .setStyle(new Notification.MessagingStyle(me).setConversationTitle("Trip").setGroupConversation(true).addMessage("Hi", 1000, anna).addMessage("Hello", 2000, (Person) null));
        b.getExtras().putString("megler.own", "own");
        Notification n = b.build();
        same(bad, "channel", "direct", n.getChannelId());
        same(bad, "group", "g1", n.getGroup());
        same(bad, "sort key", "a", n.getSortKey());
        same(bad, "small icon", android.R.drawable.ic_dialog_email, n.getSmallIcon() == null ? null : (Object) n.getSmallIcon().getResId());
        same(bad, "icon", android.R.drawable.ic_dialog_email, n.icon);
        same(bad, "large icon", true, n.getLargeIcon() != null && extra(n, Notification.EXTRA_LARGE_ICON) == n.getLargeIcon());
        same(bad, "flags", Notification.FLAG_AUTO_CANCEL | Notification.FLAG_ONLY_ALERT_ONCE, n.flags);
        same(bad, "category", "msg", n.category);
        same(bad, "colour", 0xff112233, n.color);
        same(bad, "timeout", 60000L, n.getTimeoutAfter());
        same(bad, "shortcut", "s1", n.getShortcutId());
        same(bad, "badge", Notification.BADGE_ICON_SMALL, n.getBadgeIconType());
        same(bad, "alerts", Notification.GROUP_ALERT_SUMMARY, n.getGroupAlertBehavior());
        same(bad, "intents", true, n.contentIntent == open && n.deleteIntent == gone);
        same(bad, "ticker", "ticker", n.tickerText);
        same(bad, "when", 5000L, n.when);
        same(bad, "number", 4, n.number);
        same(bad, "sub text", "sub", extra(n, Notification.EXTRA_SUB_TEXT));
        same(bad, "info", "info", extra(n, Notification.EXTRA_INFO_TEXT));
        same(bad, "progress", "3 of 10", extra(n, Notification.EXTRA_PROGRESS) + " of " + extra(n, Notification.EXTRA_PROGRESS_MAX));
        same(bad, "own extra", "own", extra(n, "megler.own"));
        same(bad, "views", null, n.contentView);
        same(bad, "buttons", 1, n.actions == null ? 0 : n.actions.length);
        if (n.actions == null) return bad.toString();
        same(bad, "button", "Reply words " + Notification.Action.SEMANTIC_ACTION_REPLY, n.actions[0].title + " " + n.actions[0].getRemoteInputs()[0].getResultKey() + " " + n.actions[0].getSemanticAction());
        // The style, in the extras, as another app's or a service's reads it.
        same(bad, "template", "android.app.Notification$MessagingStyle", extra(n, Notification.EXTRA_TEMPLATE));
        same(bad, "conversation", "Trip", extra(n, Notification.EXTRA_CONVERSATION_TITLE));
        same(bad, "of a group", true, extra(n, Notification.EXTRA_IS_GROUP_CONVERSATION));
        Parcelable[] messages = (Parcelable[]) extra(n, Notification.EXTRA_MESSAGES);
        same(bad, "messages", 2, messages == null ? 0 : messages.length);
        if (messages != null && messages.length == 2) same(bad, "message", "Hi 1000 Anna", ((Bundle) messages[0]).get("text") + " " + ((Bundle) messages[0]).get("time") + " " + ((Bundle) messages[0]).get("sender"));
        java.util.ArrayList<Person> people = n.extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST);
        same(bad, "people", "Anna tel:1 true", people == null || people.size() != 1 ? null : people.get(0).getName() + " " + people.get(0).getUri() + " " + people.get(0).isImportant());
        // (Its title is the conversation's and the last sender's, its text that message's: the style writes both.)
        same(bad, "title", "Trip: Anna", extra(n, Notification.EXTRA_TITLE));
        // A copy and one through a parcel: with the same, and with buttons and extras of their own.
        Notification copy = n.clone();
        copy.extras.putString(Notification.EXTRA_TITLE, "Boris");
        same(bad, "copy", "direct Reply", copy.getChannelId() + " " + copy.actions[0].title);
        same(bad, "copy's own", true, copy.actions[0] != n.actions[0] && "Trip: Anna".equals(String.valueOf(extra(n, Notification.EXTRA_TITLE))));
        Parcel p = Parcel.obtain();
        n.writeToParcel(p, 0);
        p.setDataPosition(0);
        Notification read = Notification.CREATOR.createFromParcel(p);
        p.recycle();
        same(bad, "through a parcel", "direct g1 Reply Trip: Anna", read.getChannelId() + " " + read.getGroup() + " " + read.actions[0].title + " " + extra(read, Notification.EXTRA_TITLE));
        // A builder recovered of it: what it has stays, its style too, and what is set goes into the notification itself.
        Notification.Builder again = Notification.Builder.recoverBuilder(c, n);
        Notification.Style style = again.getStyle();
        same(bad, "recovered style", "Trip 2", !(style instanceof Notification.MessagingStyle) ? style
            : ((Notification.MessagingStyle) style).getConversationTitle() + " " + ((Notification.MessagingStyle) style).getMessages().size());
        Notification later = again.setContentText("Later").setSubText("later").setOngoing(true).build();
        same(bad, "recovered", "direct 1 later Hi", later.getChannelId() + " " + later.actions.length + " " + extra(n, Notification.EXTRA_SUB_TEXT) + " " + extra(n, Notification.EXTRA_TEXT));
        same(bad, "ongoing", true, later == n && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0);
        // Text styles, each with its own words.
        Notification big = new Notification.Builder(c, "x").setStyle(new Notification.BigTextStyle().bigText("long").setSummaryText("sum").setBigContentTitle("head")).build();
        same(bad, "big text", "long sum head", extra(big, Notification.EXTRA_BIG_TEXT) + " " + extra(big, Notification.EXTRA_SUMMARY_TEXT) + " " + extra(big, Notification.EXTRA_TITLE_BIG));
        Notification inbox = new Notification.Builder(c, "x").setStyle(new Notification.InboxStyle().addLine("one").addLine("two")).build();
        CharSequence[] lines = inbox.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        same(bad, "lines", "one two", lines == null || lines.length != 2 ? null : lines[0] + " " + lines[1]);
        Notification picture = new Notification.Builder(c, "x").setStyle(new Notification.BigPictureStyle().bigPicture(face)).build();
        same(bad, "picture", true, extra(picture, Notification.EXTRA_PICTURE) == face);
        // What a watch and a car are told; an extender that gives back nothing leaves the builder as it is (the platform's own did).
        Notification worn = new Notification.Builder(c, "x").extend(new Notification.WearableExtender().addAction(reply).setHintContentIntentLaunchesActivity(true).setDismissalId("d"))
            .extend(new Notification.CarExtender().setColor(5).setUnreadConversation(new Notification.CarExtender.Builder("Anna").addMessage("Hi").setLatestTimestamp(7)
                .setReplyAction(open, input).setReadPendingIntent(gone).build()))
            .extend(x -> null).setContentTitle("worn").build();
        Notification.WearableExtender w = new Notification.WearableExtender(worn);
        same(bad, "watch", "1 Reply true d true", w.getActions().size() + " " + (w.getActions().isEmpty() ? null : w.getActions().get(0).title) + " " + w.getHintContentIntentLaunchesActivity() + " "
            + w.getDismissalId() + " " + w.getContentIntentAvailableOffline());
        Notification.CarExtender car = new Notification.CarExtender(worn);
        Notification.CarExtender.UnreadConversation talk = car.getUnreadConversation();
        same(bad, "car", "5 Anna Hi 7 words", car.getColor() + (talk == null ? "" : " " + talk.getParticipant() + " " + talk.getMessages()[0] + " " + talk.getLatestTimestamp() + " " + talk.getRemoteInput().getResultKey()));
        same(bad, "after the extenders", "worn", extra(worn, Notification.EXTRA_TITLE));
        // An app of before Android 7 finds views in what it built, and sets them; and may give a notification its words late.
        final ApplicationInfo old = new ApplicationInfo(c.getApplicationInfo());
        old.targetSdkVersion = 23;
        Context before = new android.content.ContextWrapper(c) { @Override public ApplicationInfo getApplicationInfo() { return old; } };
        Notification viewed = new Notification.Builder(before).setContentTitle("old").addAction(reply).build();
        same(bad, "old app's views", true, viewed.contentView != null && viewed.bigContentView != null);
        // In the status bar's own, with the keys Android works out.
        int user = android.os.Process.myUserHandle().hashCode();
        StatusBarNotification s = new StatusBarNotification(c.getPackageName(), c.getPackageName(), 5, "t", android.os.Process.myUid(), 0, 0, n, android.os.Process.myUserHandle(), 77L);
        same(bad, "key", user + "|" + c.getPackageName() + "|5|t|" + android.os.Process.myUid(), s.getKey());
        same(bad, "group key", user + "|" + c.getPackageName() + "|g:g1", s.getGroupKey());
        same(bad, "in the bar", "5 t 77 true false true", s.getId() + " " + s.getTag() + " " + s.getPostTime() + " " + s.isGroup() + " " + s.isClearable() + " " + (s.getNotification() == n));
        same(bad, "in the bar, copied", "direct", s.clone().getNotification().getChannelId());
        return bad.toString();
    }
}

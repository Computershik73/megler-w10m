package megler.test.data;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.Settings;
import java.util.ArrayList;

/**
 * What an app asks of the apps every phone has -- its mail, dialer, messages, calendar, contacts, clock, browser, settings --, which Windows' answer for here
 * (megler.WindowsApps): who takes it, as PackageManager says it, and that it starts. What is opened, the test's shell hears (mg_java_tests.c, asks_phone).
 */
final class AsksPhone {
    private AsksPhone() {}

    static final String TAKEN = "letter com.android.email; its link's own com.android.email; two of a kind com.android.email; call com.android.dialer; a number of an app's com.android.dialer; dialer com.android.dialer; "
        + "message com.android.messaging; as of old com.android.messaging; event com.android.calendar; whole days com.android.calendar; contact com.android.contacts; its rows com.android.contacts; "
        + "search com.android.browser; an address com.android.browser; wi-fi com.android.settings; internet com.android.settings; alarms com.android.deskclock; mail app com.android.email; "
        + "calculator android; sound com.android.soundpicker, not started; nobody's nobody, not started; listeners nobody";

    static String all(Activity a) {
        final StringBuilder s = new StringBuilder();
        ask(a, s, "letter", new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, new String[] { "help@megler.example", "b c@megler.example" })
            .putExtra(Intent.EXTRA_CC, "one@megler.example").putExtra(Intent.EXTRA_SUBJECT, "\u00dcber & under").putExtra(Intent.EXTRA_TEXT, "line\n\u0442\u0435\u043a\u0441\u0442?"));
        ask(a, s, "its link's own", new Intent(Intent.ACTION_VIEW, Uri.parse("mailto:a@megler.example?subject=Own&body=x%20y")).putExtra(Intent.EXTRA_SUBJECT, "Other")
            .putExtra(Intent.EXTRA_EMAIL, new String[] { "other@megler.example" }));
        ask(a, s, "two of a kind", new Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", "a@megler.example", null)).putExtra(Intent.EXTRA_BCC, new String[] { "b@megler.example" }));
        ask(a, s, "call", new Intent(Intent.ACTION_CALL, Uri.parse("tel:+123456")));
        ask(a, s, "a number of an app's", new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", "+12 (34) 5#", null)));
        ask(a, s, "dialer", new Intent(Intent.ACTION_DIAL));
        ask(a, s, "message", new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:+123;+456")).putExtra("sms_body", "hi & by"));
        ask(a, s, "as of old", new Intent(Intent.ACTION_VIEW).setType("vnd.android-dir/mms-sms").putExtra("address", "+789").putExtra("sms_body", "old"));
        ask(a, s, "event", new Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, "Tea").putExtra(CalendarContract.Events.EVENT_LOCATION, "Home")
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 1800000000000L).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, 1800003600000L).putExtra(CalendarContract.Events.RRULE, "FREQ=WEEKLY;COUNT=3"));
        ask(a, s, "whole days", new Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.item/event").putExtra(CalendarContract.Events.TITLE, "Trip").putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 1799971200000L));
        ask(a, s, "contact", new Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE).putExtra(ContactsContract.Intents.Insert.NAME, "Ann B").putExtra(ContactsContract.Intents.Insert.PHONE, "+123"));
        final ArrayList<ContentValues> rows = new ArrayList<>();
        final ContentValues phone = new ContentValues(), mail = new ContentValues();
        phone.put(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE);
        phone.put(Phone.NUMBER, "+77");
        mail.put(ContactsContract.Data.MIMETYPE, Email.CONTENT_ITEM_TYPE);
        mail.put(Email.ADDRESS, "c@megler.example");
        rows.add(phone);
        rows.add(mail);
        ask(a, s, "its rows", new Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE).putExtra(ContactsContract.Intents.Insert.NAME, "C")
            .putParcelableArrayListExtra(ContactsContract.Intents.Insert.DATA, rows));
        ask(a, s, "search", new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, "a b"));
        ask(a, s, "an address", new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, "https://megler.example/x"));
        ask(a, s, "wi-fi", new Intent(Settings.ACTION_WIFI_SETTINGS));
        ask(a, s, "internet", new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY));
        ask(a, s, "alarms", new Intent(AlarmClock.ACTION_SHOW_ALARMS));
        /* (Its selector names whom it is for: Android's resolver goes by that alone, and MAIN with LAUNCHER, what it says itself, is this app's own first screen.) */
        ask(a, s, "mail app", Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL));
        ask(a, s, "calculator", Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR));
        taken(a, s, "sound", new Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER));
        s.append(", not started");
        ask(a, s, "nobody's", new Intent(Intent.ACTION_VIEW, Uri.parse("nobodys:thing")));
        ask(a, s, "listeners", new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        return s.toString();
    }

    private static void taken(Activity a, StringBuilder s, String what, Intent i) {
        final ResolveInfo r = a.getPackageManager().resolveActivity(i, 0);
        s.append(s.length() > 0 ? "; " : "").append(what).append(' ').append(r == null ? "nobody" : r.activityInfo.packageName);
        if ((r == null) != (i.resolveActivity(a.getPackageManager()) == null)) s.append(" (or not)");
        if (r != null && (r.loadLabel(a.getPackageManager()).length() == 0 || r.activityInfo.loadIcon(a.getPackageManager()) == null)) s.append(" without a name or a picture");
    }
    private static void ask(Activity a, StringBuilder s, String what, Intent i) {
        taken(a, s, what, i);
        try { a.startActivity(i); } catch (ActivityNotFoundException e) { s.append(", not started"); }
    }
}

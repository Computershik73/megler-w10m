// Megler: what Windows' own apps and settings do for an intent of an Android app's that no Android app here takes. A phone has an app
// of its own for each of these -- a dialer, a mail app, Android's Settings, a clock, a calendar, contacts --, and an app counts on it:
//
//  - a letter (mailto:, with whom it is to, what about and the text in the intent's extras, as an app's "Contact us" writes it), a call
//    (tel:, DIAL and CALL), a text message (sms:, smsto:, with its text), a place on the map (geo:), an event for the calendar, a
//    contact to keep, a search in the web, the clock's alarms and timers, the phone's apps by their category (APP_CALENDAR);
//  - the pages of Android's Settings: Windows' settings have most of them, by address (ms-settings:, "Launch Windows Settings" in
//    Microsoft's documentation). Those they have not are said not to be here (AppRunner.notHere).
//
// Until 0.1.0.1034 a letter opened empty but for the address in its link, CALL ended the app with ActivityNotFoundException, a message
// lost its text, and a button "Open the settings" did nothing. And PackageManager answered for none of them that anything takes it, so
// that an app that asks first, as Android's documentation has it, said that the phone has no such app.
package megler;

import android.app.Activity;
import android.app.SearchManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

final class WindowsApps {
    private WindowsApps() {}

    /* Android's settings pages and the phone's apps by the intent's action alone: the address of Windows' own. */
    private static final HashMap<String, String> PAGES = new HashMap<>();
    /* The phone's apps by the category MAIN names one by. */
    private static final HashMap<String, String> APPS = new HashMap<>();
    private static void page(String address, String... actions) { for (String a : actions) PAGES.put(a, address); }
    private static void settings(String page, String... actions) { for (String a : actions) PAGES.put("android.settings." + a, "ms-settings:" + page); }
    static {
        settings("", "SETTINGS");
        settings("network-wifi", "WIFI_SETTINGS", "WIFI_IP_SETTINGS", "WIFI_ADD_NETWORKS", "WIFI_SAVED_NETWORK_SETTINGS", "panel.action.WIFI");
        settings("network-status", "WIRELESS_SETTINGS", "NETWORK_PROVIDER_SETTINGS", "panel.action.INTERNET_CONNECTIVITY");
        settings("network-airplanemode", "AIRPLANE_MODE_SETTINGS");
        settings("network-cellular", "DATA_ROAMING_SETTINGS", "NETWORK_OPERATOR_SETTINGS", "APN_SETTINGS", "MANAGE_ALL_SIM_PROFILES_SETTINGS", "SIM_CARD_SUBSCRIPTION_SETTINGS", "ENABLE_MMS_DATA_REQUEST");
        settings("network-mobilehotspot", "TETHER_SETTINGS");
        settings("network-vpn", "VPN_SETTINGS");
        settings("datausage", "DATA_USAGE_SETTINGS", "MOBILE_DATA_USAGE", "IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS");
        settings("bluetooth", "BLUETOOTH_SETTINGS");
        settings("display", "DISPLAY_SETTINGS", "AUTO_ROTATE_SETTINGS");
        settings("nightlight", "NIGHT_DISPLAY_SETTINGS");
        settings("sound", "SOUND_SETTINGS", "panel.action.VOLUME");
        settings("notifications", "NOTIFICATION_SETTINGS", "ALL_APPS_NOTIFICATION_SETTINGS", "APP_NOTIFICATION_SETTINGS", "CHANNEL_NOTIFICATION_SETTINGS", "APP_NOTIFICATION_BUBBLE_SETTINGS", "NOTIFICATION_HISTORY", "CONVERSATION_SETTINGS");
        settings("quiethours", "ZEN_MODE_SETTINGS", "ZEN_MODE_PRIORITY_SETTINGS", "ZEN_MODE_AUTOMATION_SETTINGS", "NOTIFICATION_POLICY_ACCESS_SETTINGS");
        settings("privacy-location", "LOCATION_SOURCE_SETTINGS", "LOCATION_SCANNING_SETTINGS");
        settings("privacy", "PRIVACY_SETTINGS", "PRIVACY_CONTROLS");
        settings("dateandtime", "DATE_SETTINGS");
        settings("regionlanguage", "LOCALE_SETTINGS", "APP_LOCALE_SETTINGS", "REGIONAL_PREFERENCES_SETTINGS");
        settings("typing", "INPUT_METHOD_SETTINGS", "INPUT_METHOD_SUBTYPE_SETTINGS", "HARD_KEYBOARD_SETTINGS", "USER_DICTIONARY_SETTINGS");
        settings("easeofaccess-closedcaptioning", "CAPTIONING_SETTINGS");
        settings("batterysaver", "BATTERY_SAVER_SETTINGS", "BATTERY_SAVER_SCHEDULE_SETTINGS");
        settings("batterysaver-usagedetails", "IGNORE_BATTERY_OPTIMIZATION_SETTINGS");
        settings("about", "DEVICE_INFO_SETTINGS", "DEVICE_NAME", "SHOW_REGULATORY_INFO");
        settings("windowsupdate", "SYSTEM_UPDATE_SETTINGS");
        settings("appsfeatures", "MANAGE_APPLICATIONS_SETTINGS", "MANAGE_ALL_APPLICATIONS_SETTINGS", "APPLICATION_SETTINGS");
        settings("printers", "ACTION_PRINT_SETTINGS");
        settings("developers", "APPLICATION_DEVELOPMENT_SETTINGS");
        page("ms-settings:network-wifi", "android.net.wifi.PICK_WIFI_NETWORK");
        page("ms-settings:network-vpn", "android.net.vpn.SETTINGS");
        page("ms-settings:speech", "com.android.settings.TTS_SETTINGS", "android.settings.VOICE_INPUT_SETTINGS");
        page("ms-settings:batterysaver", Intent.ACTION_POWER_USAGE_SUMMARY);
        page("ms-settings:personalization", Intent.ACTION_SET_WALLPAPER);
        page("ms-settings-connectabledevices:devicediscovery", "android.settings.CAST_SETTINGS", "android.settings.WIFI_DISPLAY_SETTINGS");
        page("megler:storage", "android.settings.INTERNAL_STORAGE_SETTINGS", "android.settings.MEMORY_CARD_SETTINGS", "android.os.storage.action.MANAGE_STORAGE", Intent.ACTION_MANAGE_PACKAGE_STORAGE);
        page("ms-clock:", "android.intent.action.SET_ALARM", "android.intent.action.SHOW_ALARMS", "android.intent.action.DISMISS_ALARM", "android.intent.action.SNOOZE_ALARM",
            "android.intent.action.SET_TIMER", "android.intent.action.SHOW_TIMERS", "android.intent.action.DISMISS_TIMER");
        page("mswindowsmusic:", "android.intent.action.MUSIC_PLAYER");
        APPS.put(Intent.CATEGORY_APP_EMAIL, "mailto:");
        APPS.put(Intent.CATEGORY_APP_MESSAGING, "sms:");
        APPS.put(Intent.CATEGORY_APP_CALENDAR, "outlookcal:");
        APPS.put(Intent.CATEGORY_APP_CONTACTS, "ms-people:");
        APPS.put(Intent.CATEGORY_APP_CALCULATOR, "calculator:");
        APPS.put(Intent.CATEGORY_APP_GALLERY, "ms-photos:");
        APPS.put(Intent.CATEGORY_APP_MAPS, "bingmaps:");
        APPS.put(Intent.CATEGORY_APP_MUSIC, "mswindowsmusic:");
        APPS.put("android.intent.category.APP_WEATHER", "msnweather:");
    }

    /** An event for the phone's calendar: INSERT, or EDIT of none there, of CalendarContract's events. */
    static boolean isEvent(Intent i) {
        final String a = i.getAction();
        if (!Intent.ACTION_INSERT.equals(a) && !Intent.ACTION_EDIT.equals(a)) return false;
        final Uri u = i.getData();
        final String type = i.getType();
        return "vnd.android.cursor.item/event".equals(type) || "vnd.android.cursor.dir/event".equals(type)
            || u != null && "com.android.calendar".equals(u.getAuthority()) && u.getPathSegments().size() == 1 && "events".equals(u.getLastPathSegment());
    }
    private static boolean isContact(Intent i) {
        final String a = i.getAction(), type = i.getType();
        if (ContactsContract.Intents.SHOW_OR_CREATE_CONTACT.equals(a)) return true;
        if (!Intent.ACTION_INSERT.equals(a) && !Intent.ACTION_INSERT_OR_EDIT.equals(a)) return false;
        final Uri u = i.getData();
        return type != null && type.startsWith("vnd.android.cursor.") && (type.endsWith("/contact") || type.endsWith("/raw_contact") || type.endsWith("/person"))
            || u != null && ContactsContract.AUTHORITY.equals(u.getAuthority());
    }

    /**
     * The address of what Windows has for the intent, null where it has nothing: a page of its settings, one of its apps, or the address of the
     * intent's own (a link of a scheme that only an app of Windows' may know; canOpen says whether one does). Not for a file (megler.OpenFile),
     * an event (event) or a search in the web (search).
     */
    static String address(Intent i) {
        final String action = i.getAction();
        final Uri u = i.getData();
        if (action != null) {
            final String page = PAGES.get(action);
            if (page != null) return page;
        }
        if (isContact(i)) return contact(i);
        if (Intent.ACTION_MAIN.equals(action)) {
            if (u == null && i.getCategories() != null) for (String c : i.getCategories()) if (APPS.containsKey(c)) return APPS.get(c);
            return null;
        }
        final boolean calls = calls(action);
        if (u == null) {
            if (calls || Intent.ACTION_CALL_BUTTON.equals(action)) return "tel:";
            /* (The older way to a message's page.) */
            return Intent.ACTION_VIEW.equals(action) && "vnd.android-dir/mms-sms".equals(i.getType()) ? message(i) : null;
        }
        if (action != null && !calls && !Intent.ACTION_VIEW.equals(action) && !Intent.ACTION_SENDTO.equals(action)) return null;
        final String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
        switch (scheme) {
            case "mailto": return mail(i);
            /* (A number an app hands to Uri.fromParts has its plus and its spaces written as %2B and %20, which Windows' phone would dial as they stand.) */
            case "tel": return "tel:" + (u.getSchemeSpecificPart() == null ? "" : Uri.encode(u.getSchemeSpecificPart().replaceAll("\\s+", ""), "+*(),;-./"));
            case "sms": case "smsto": case "mms": case "mmsto": return message(i);
            case "voicemail": return "tel:";
            case "market": return "https://play.google.com/store/apps/" + u.toString().substring(u.toString().startsWith("market://") ? 9 : 7);
            case "content": return shown(u, i.getType());
            case "file": case "": return null;
            default: return u.toString();
        }
    }
    private static boolean calls(String action) {
        return Intent.ACTION_DIAL.equals(action) || Intent.ACTION_CALL.equals(action) || "android.intent.action.CALL_PRIVILEGED".equals(action) || "android.intent.action.CALL_EMERGENCY".equals(action);
    }
    /* What of the phone's own providers an app of the phone's shows: the calendar at a time, the calls that were, the contacts, the pictures and the music as a whole. */
    private static String shown(Uri u, String type) {
        final String of = String.valueOf(u.getAuthority());
        if ("media".equals(of)) return String.valueOf(u.getPath()).contains("/audio") ? "mswindowsmusic:" : "ms-photos:";
        if ("com.android.calendar".equals(of)) return "outlookcal:";
        if (ContactsContract.AUTHORITY.equals(of)) return "ms-people:";
        return "call_log".equals(of) || "vnd.android.cursor.dir/calls".equals(type) ? "tel:" : null;
    }

    private static String text(Bundle b, String key) {
        final Object o = b == null ? null : b.get(key);
        return o instanceof CharSequence && ((CharSequence) o).length() > 0 ? o.toString() : null;
    }
    /* The addresses of an extra: an array, as Android has it, or a list or one text, as some apps write it. */
    private static ArrayList<String> several(Bundle b, String key) {
        final ArrayList<String> l = new ArrayList<>();
        final Object o = b == null ? null : b.get(key);
        if (o instanceof Object[]) { for (Object x : (Object[]) o) if (x instanceof CharSequence) l.add(x.toString()); }
        else if (o instanceof Iterable) { for (Object x : (Iterable<?>) o) if (x instanceof CharSequence) l.add(x.toString()); }
        else if (o instanceof CharSequence) l.add(o.toString());
        for (int k = l.size() - 1; k >= 0; k--) if (l.get(k).trim().isEmpty()) l.remove(k);
        return l;
    }
    private static void join(StringBuilder to, Iterable<String> addresses) {
        for (String a : addresses) to.append(to.length() > 0 ? "," : "").append(Uri.encode(a.trim(), "@"));
    }

    /**
     * A letter as RFC 6068 writes one: what the intent's link says and, where it does not say it, what its extras do (EXTRA_EMAIL, EXTRA_CC,
     * EXTRA_BCC, EXTRA_SUBJECT, EXTRA_TEXT): "mailto:a@b.c?subject=...&body=...".
     */
    static String mail(Intent i) {
        final Uri u = i.getData();
        final Bundle b = i.getExtras();
        String link = u == null ? "" : u.getEncodedSchemeSpecificPart();
        String query = "";
        final int at = link.indexOf('?');
        if (at >= 0) { query = link.substring(at + 1); link = link.substring(0, at); }
        while (link.startsWith("/")) link = link.substring(1);   // (mailto://a@b.c, which some apps write)
        // (Uri.fromParts, by which an app makes such a link of an address, writes its @ as %40.)
        final StringBuilder to = new StringBuilder(link.replace("%40", "@")), cc = new StringBuilder(), bcc = new StringBuilder(), rest = new StringBuilder();
        String subject = null, body = null;
        for (String p : query.split("&")) {
            final int is = p.indexOf('=');
            if (is <= 0) continue;
            final String name = p.substring(0, is).toLowerCase(Locale.ROOT), value = p.substring(is + 1);
            if (value.isEmpty()) continue;
            switch (name) {
                case "to": to.append(to.length() > 0 ? "," : "").append(value); break;
                case "cc": cc.append(cc.length() > 0 ? "," : "").append(value); break;
                case "bcc": bcc.append(bcc.length() > 0 ? "," : "").append(value); break;
                case "subject": subject = value; break;
                case "body": body = value; break;
                default: rest.append('&').append(p);
            }
        }
        if (to.length() == 0) join(to, several(b, Intent.EXTRA_EMAIL));
        if (cc.length() == 0) join(cc, several(b, Intent.EXTRA_CC));
        if (bcc.length() == 0) join(bcc, several(b, Intent.EXTRA_BCC));
        if (subject == null && text(b, Intent.EXTRA_SUBJECT) != null) subject = Uri.encode(text(b, Intent.EXTRA_SUBJECT));
        /* (Lines end with CR LF in a letter's link.) */
        if (body == null && text(b, Intent.EXTRA_TEXT) != null) body = Uri.encode(text(b, Intent.EXTRA_TEXT).replace("\r\n", "\n").replace("\n", "\r\n"));
        if (cc.length() > 0) rest.append("&cc=").append(cc);
        if (bcc.length() > 0) rest.append("&bcc=").append(bcc);
        if (subject != null) rest.append("&subject=").append(subject);
        if (body != null) rest.append("&body=").append(body);
        return "mailto:" + to + (rest.length() > 0 ? "?" + rest.substring(1) : "");
    }

    /** A text message as RFC 5724 writes one, whom it is to and its text: "sms:+123,+456?body=...". The shell has Windows' own address for it. */
    static String message(Intent i) {
        final Uri u = i.getData();
        final Bundle b = i.getExtras();
        String link = u == null ? "" : u.getEncodedSchemeSpecificPart();
        String body = null;
        final int at = link.indexOf('?');
        if (at >= 0) {
            for (String p : link.substring(at + 1).split("&")) if (p.toLowerCase(Locale.ROOT).startsWith("body=") && p.length() > 5) body = p.substring(5);
            link = link.substring(0, at);
        }
        while (link.startsWith("/")) link = link.substring(1);
        final StringBuilder to = new StringBuilder();
        String numbers = Uri.decode(link);
        if (numbers.isEmpty() && text(b, "address") != null) numbers = text(b, "address");
        for (String n : numbers.split("[,;]")) if (!n.trim().isEmpty()) to.append(to.length() > 0 ? "," : "").append(Uri.encode(n.trim(), "+"));
        if (body == null) {
            final String said = text(b, "sms_body") != null ? text(b, "sms_body") : text(b, Intent.EXTRA_TEXT);
            if (said != null) body = Uri.encode(said);
        }
        return "sms:" + to + (body != null ? "?body=" + body : "");
    }

    /* A contact to keep, by its name, number and address (ContactsContract.Intents.Insert): Windows' page where it goes to a contact there or to a new one. */
    private static String contact(Intent i) {
        final Bundle b = i.getExtras();
        final Uri u = i.getData();
        String name = text(b, ContactsContract.Intents.Insert.NAME), phone = text(b, ContactsContract.Intents.Insert.PHONE), mail = text(b, ContactsContract.Intents.Insert.EMAIL);
        final Object rows = b == null ? null : b.get(ContactsContract.Intents.Insert.DATA);
        if (rows instanceof Iterable) for (Object o : (Iterable<?>) rows) if (o instanceof ContentValues) {
            final ContentValues v = (ContentValues) o;
            final String kind = v.getAsString(ContactsContract.Data.MIMETYPE), what = v.getAsString(ContactsContract.Data.DATA1);
            if (what == null || what.isEmpty() || kind == null) continue;
            if (phone == null && ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE.equals(kind)) phone = what;
            else if (mail == null && ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE.equals(kind)) mail = what;
            else if (name == null && ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE.equals(kind)) name = what;
        }
        if (u != null && "tel".equals(u.getScheme()) && phone == null) phone = u.getSchemeSpecificPart();
        if (u != null && "mailto".equals(u.getScheme()) && mail == null) mail = u.getSchemeSpecificPart();
        final StringBuilder s = new StringBuilder();
        if (phone != null) s.append("&PhoneNumber=").append(Uri.encode(phone));
        if (mail != null) s.append("&Email=").append(Uri.encode(mail));
        if (name != null) s.append("&ContactName=").append(Uri.encode(name));
        return "ms-people:savetocontact" + (s.length() > 0 ? "?" + s.substring(1) : "");
    }

    /* The contact as a card (RFC 6350's older form, vCard 3.0), a file for the phone's app of contacts: Windows 11 has no People any more. */
    private static void card(String address) {
        final Uri u = Uri.parse(address.replace("ms-people:savetocontact", "x://x/"));
        final String name = u.getQueryParameter("ContactName"), phone = u.getQueryParameter("PhoneNumber"), mail = u.getQueryParameter("Email");
        final StringBuilder s = new StringBuilder("BEGIN:VCARD\r\nVERSION:3.0\r\n");
        line(s, "FN", name != null ? name : phone != null ? phone : mail != null ? mail : "");
        line(s, "N", name != null ? name : "");
        line(s, "TEL", phone);
        line(s, "EMAIL", mail);
        hand("contact.vcf", s.append("END:VCARD\r\n").toString(), "a contact");
    }
    /* A file of a few lines for the phone's app of its kind. */
    private static void hand(String name, String text, String what) {
        try {
            final java.io.File f = new java.io.File(ContextImpl.app().getCacheDir(), name);
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) { out.write(text.getBytes("UTF-8")); }
            android.util.Log.i("Megler", what + " goes to Windows as a file");
            if (!Native.openFile(f.getPath())) android.util.Log.w("Megler", "nothing here takes " + what);
        } catch (java.io.IOException e) { android.util.Log.w("Megler", what + " could not be written", e); }
    }

    /* A search in the web: the address itself where that is what is asked for, else a search page's, for the browser. */
    private static Intent search(Intent i) {
        if (!Intent.ACTION_WEB_SEARCH.equals(i.getAction())) return null;
        final String q = i.getStringExtra(SearchManager.QUERY);
        if (q == null || q.trim().isEmpty()) return new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/"));
        return new Intent(Intent.ACTION_VIEW, Uri.parse(q.matches("(?i)https?://\\S+") ? q : "https://www.google.com/search?q=" + Uri.encode(q)));
    }

    /* What every Windows has, or says itself that it needs an app for. */
    private static final String[] ALWAYS = { "ms-settings:", "megler:", "https:", "http:", "mailto:", "tel:", "sms:", "geo:", "google.navigation:" };
    /* Whether Windows has something for the address. A link's scheme that no app of the phone's knows is nobody's, as on Android, where an app goes on to its
       own way then: from "tg:" to the page in the web, from "fb:" likewise. */
    private static boolean there(String address) {
        if (address == null) return false;
        for (String s : ALWAYS) if (address.regionMatches(true, 0, s, 0, s.length())) return true;
        return Native.canOpen(address);
    }

    /** Whether something of Windows' takes the intent. */
    static boolean takes(Intent i) {
        return isEvent(i) || isContact(i) || Intent.ACTION_WEB_SEARCH.equals(i.getAction()) || there(address(i));
    }

    /** Whether it is for one of a phone's own apps -- its dialer, mail, messages, maps, calendar, contacts, clock --, which stands beside an Android app that takes the
     *  intent too, as Android offers both. (No web link and no link of another app's own scheme.) */
    static boolean ownKind(Intent i) {
        if (isEvent(i) || isContact(i)) return true;
        if (Intent.ACTION_WEB_SEARCH.equals(i.getAction())) return false;
        final String address = address(i);
        if (address == null) return false;
        for (String s : new String[] { "mailto:", "tel:", "sms:", "geo:", "outlookcal:", "ms-people:", "ms-clock:", "calculator:", "ms-photos:", "bingmaps:", "mswindowsmusic:", "msnweather:" })
            if (address.regionMatches(true, 0, s, 0, s.length())) return there(address);
        return false;
    }
    /** The name of that app, in the phone's language. */
    static String label(Intent i) { return resolveInfo(i).nonLocalizedLabel.toString(); }

    /** Whether the action, or MAIN's category, is one a phone's own apps are asked by, with nothing it is about. */
    static boolean standard(Intent i) {
        final String a = i.getAction();
        if (Intent.ACTION_WEB_SEARCH.equals(a) || a != null && !a.startsWith("android.settings.") && PAGES.containsKey(a)) return true;
        if (Intent.ACTION_MAIN.equals(a) && i.getCategories() != null) for (String c : i.getCategories()) if (APPS.containsKey(c)) return true;
        return false;
    }

    /** Context.startActivity's way to it, once no Android app takes the intent: opened, true. */
    static boolean start(Context from, Intent i, int request, Bundle options) {
        final Activity caller = from instanceof Activity ? (Activity) from : AppRunner.top();
        final Intent web = search(i);
        if (web != null) { AppRunner.startActivity(from, web, request, options); return true; }
        if (isEvent(i)) { new Thread(() -> event(i), "Megler event").start(); AppRunner.awaitWindowsPage(caller, request); return true; }
        final String address = address(i);
        if (isContact(i) && !there(address)) { new Thread(() -> card(address), "Megler contact").start(); AppRunner.awaitWindowsPage(caller, request); return true; }
        if (!there(address)) return false;
        /* (Not what it says: a letter's text and whom it is to are the user's.) */
        android.util.Log.d("Megler", "startActivity " + i.getAction() + " -> Windows, " + address.substring(0, address.startsWith("ms-settings") || address.startsWith("megler:") ? address.length() : address.indexOf(':') + 1));
        Native.openUrl(address);
        AppRunner.awaitWindowsPage(caller, request);
        return true;
    }

    /**
     * An event for the calendar (CalendarContract.EXTRA_EVENT_BEGIN_TIME, Events.TITLE and the others): Windows' own page for a new one with all of it
     * filled in, or, where it has none, a file of the kind calendars take (RFC 5545), opened with the phone's app for it.
     */
    private static void event(Intent i) {
        final Bundle b = i.getExtras();
        final long now = System.currentTimeMillis();
        long begin = number(b, "beginTime", now - now % 3600000L + 3600000L);
        final boolean day = b != null && Boolean.TRUE.equals(b.get("allDay")) || number(b, "allDay", 0) == 1;
        long end = number(b, "endTime", begin + (day ? 86400000L : 3600000L));
        if (end < begin) end = begin;
        final String title = text(b, "title"), place = text(b, "eventLocation"), notes = text(b, "description"), rule = text(b, "rrule");
        if (!Native.addEvent(title, place, notes, rule, begin, end, day)) hand("event.ics", calendar(title, place, notes, rule, begin, end, day, now), "an event for the calendar");
    }
    private static long number(Bundle b, String key, long otherwise) {
        final Object o = b == null ? null : b.get(key);
        return o instanceof Number ? ((Number) o).longValue() : otherwise;
    }
    /** The event as a calendar's file has it. Times in UTC; a day's event by its dates, the last one not in it, as Android gives them too. */
    static String calendar(String title, String place, String notes, String rule, long begin, long end, boolean day, long now) {
        final java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(day ? "yyyyMMdd" : "yyyyMMdd'T'HHmmss'Z'", Locale.US), stamp = new java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        stamp.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        final String as = day ? ";VALUE=DATE:" : ":";
        final StringBuilder s = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Megler//Android app//EN\r\nBEGIN:VEVENT\r\n");
        s.append("UID:").append(java.util.UUID.randomUUID()).append("\r\nDTSTAMP:").append(stamp.format(now)).append("\r\n");
        s.append("DTSTART").append(as).append(f.format(begin)).append("\r\nDTEND").append(as).append(f.format(day && end - begin < 86400000L ? begin + 86400000L : end)).append("\r\n");
        line(s, "SUMMARY", title);
        line(s, "LOCATION", place);
        line(s, "DESCRIPTION", notes);
        if (rule != null) s.append("RRULE:").append(rule.replaceAll("[\r\n]", "")).append("\r\n");
        return s.append("END:VEVENT\r\nEND:VCALENDAR\r\n").toString();
    }
    /* A line of it: its text's own commas and line ends written out, and folded where it is long (75 bytes at the most, a character never cut). */
    private static void line(StringBuilder s, String name, String text) {
        if (text == null) return;
        final String l = name + ":" + text.replace("\\", "\\\\").replace("\r\n", "\n").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;");
        int bytes = 0;
        for (int k = 0; k < l.length(); ) {
            final int c = l.codePointAt(k), n = c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (bytes + n > 74) { s.append("\r\n "); bytes = 1; }
            s.appendCodePoint(c);
            bytes += n;
            k += Character.charCount(c);
        }
        s.append("\r\n");
    }

    /** What PackageManager answers for it: the activity a phone has there, a system app's. */
    static ResolveInfo resolveInfo(Intent i) {
        final String action = String.valueOf(i.getAction()), address = isEvent(i) ? "outlookcal:" : isContact(i) ? "ms-people:" : Intent.ACTION_WEB_SEARCH.equals(action) ? "https:" : String.valueOf(address(i));
        final String scheme = address.substring(0, Math.max(0, address.indexOf(':')));
        switch (scheme) {
            case "https": case "http": return activity("com.android.browser", "com.android.browser.BrowserActivity", "Browser");
            case "mailto": return activity("com.android.email", "com.android.email.activity.ComposeActivityEmailExternal", Words.of("Mail"));
            case "tel": return activity("com.android.dialer", "com.android.dialer.main.impl.MainActivity", Words.of("Phone"));
            case "sms": return activity("com.android.messaging", "com.android.messaging.ui.conversation.LaunchConversationActivity", Words.of("Messages"));
            case "geo": case "google.navigation": case "bingmaps": return activity("com.android.maps", "com.android.maps.MapsActivity", Words.of("Maps"));
            case "outlookcal": return activity("com.android.calendar", "com.android.calendar.event.EditEventActivity", Words.of("Calendar"));
            case "ms-people": return activity("com.android.contacts", "com.android.contacts.activities.ContactEditorActivity", Words.of("Contacts"));
            case "ms-clock": return activity("com.android.deskclock", "com.android.deskclock.HandleApiCalls", Words.of("Clock"));
            case "mswindowsmusic": return activity("com.android.music", "com.android.music.MusicBrowserActivity", Words.of("Music"));
            case "ms-settings": case "ms-settings-connectabledevices": case "megler": return activity("com.android.settings", "com.android.settings.Settings", Words.of("Settings"));
            default: return activity("android", "com.android.internal.app.ResolverActivity", "Windows");
        }
    }
    /** A system app's activity, as PackageManager tells of one: one that Megler has in Windows, or itself. */
    static ResolveInfo activity(String pkg, String cls, String label) {
        final ActivityInfo a = new ActivityInfo();
        a.packageName = a.processName = pkg;
        a.name = cls;
        a.exported = a.enabled = true;
        a.nonLocalizedLabel = label;
        a.applicationInfo = new ApplicationInfo();
        a.applicationInfo.packageName = a.applicationInfo.processName = pkg;
        a.applicationInfo.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_HAS_CODE;
        a.applicationInfo.enabled = true;
        a.applicationInfo.nonLocalizedLabel = label;
        final ResolveInfo r = new ResolveInfo();
        r.activityInfo = a;
        r.nonLocalizedLabel = label;
        r.system = r.isDefault = true;
        r.match = 0x00108000;   /* IntentFilter.MATCH_CATEGORY_EMPTY | MATCH_ADJUSTMENT_NORMAL */
        return r;
    }
}

package megler.test.data;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.MacAddress;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.Parcel;
import java.util.Arrays;

/** What a provider hears of a resolver's calls, intents and their filters as Android's own are, and the platform's constants that are no constants of the compiler's. */
final class Contents {
    private Contents() {}

    /** Says what reaches it. */
    private static final class Heard extends ContentProvider {
        final StringBuilder said = new StringBuilder();
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri u) { return "vnd.megler/heard"; }
        @Override public Cursor query(Uri u, String[] columns, String where, String[] args, String order) {
            said.append("query ").append(where).append(Arrays.toString(args)).append(' ').append(order).append("; ");
            return new MatrixCursor(new String[] { "a" });
        }
        @Override public Uri insert(Uri u, ContentValues v) { said.append("insert ").append(v.get("a")).append("; "); return u; }
        @Override public int bulkInsert(Uri u, ContentValues[] v) { said.append("bulk ").append(v.length).append("; "); return v.length; }
        @Override public int delete(Uri u, String where, String[] args) { said.append("delete ").append(where).append(Arrays.toString(args)).append("; "); return 1; }
        @Override public int update(Uri u, ContentValues v, String where, String[] args) { said.append("update ").append(where).append(Arrays.toString(args)).append("; "); return 1; }
        @Override public boolean refresh(Uri u, Bundle extras, CancellationSignal c) { said.append("refresh; "); return true; }
    }
    private static Bundle rows(String where, String... args) {
        final Bundle b = new Bundle();
        b.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where);
        b.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args);
        return b;
    }
    /** Which rows go and change is what the extras say, by the provider, its client and the resolver; a query's order out of its columns; many rows at once; a cancelled query. */
    static String provider(Activity a) throws Exception {
        final Heard p = new Heard();
        p.attachInfo(a, null);
        final Uri u = Uri.parse("content://megler.heard/rows");
        final ContentValues v = new ContentValues();
        v.put("a", 5);
        final ContentResolver r = ContentResolver.wrap(p);
        final java.lang.reflect.Method delete = ContentResolver.class.getMethod("delete", Uri.class, Bundle.class), update = ContentResolver.class.getMethod("update", Uri.class, ContentValues.class, Bundle.class);
        delete.invoke(r, u, rows("_id=?", "7"));
        update.invoke(r, u, v, rows("_id=?", "8"));
        ContentProvider.class.getMethod("delete", Uri.class, Bundle.class).invoke(p, u, rows("_id=?", "9"));
        final java.lang.reflect.Constructor<ContentProviderClient> made = ContentProviderClient.class.getDeclaredConstructor(ContentProvider.class);
        made.setAccessible(true);
        ContentProviderClient.class.getMethod("delete", Uri.class, Bundle.class).invoke(made.newInstance(p), u, rows("_id=?", "10"));
        r.delete(u, "b=1", null);
        r.insert(u, v);
        p.said.append(r.bulkInsert(u, new ContentValues[] { v, v, v })).append(' ');
        final Bundle sorted = new Bundle();
        sorted.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[] { "date", "name" });
        sorted.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
        r.query(u, null, sorted, null).close();
        r.query(u, null, "c=?", new String[] { "1" }, "c ASC").close();
        final CancellationSignal gone = new CancellationSignal();
        gone.cancel();
        try { r.query(u, null, null, null, null, gone); p.said.append("a query; "); } catch (OperationCanceledException e) { p.said.append("cancelled; "); }
        try { r.query(null, null, null, null, null); p.said.append("of nothing"); } catch (NullPointerException e) { p.said.append("no address"); }
        return p.said.append(r.refresh(u, null, null)).toString();
    }
    static final String PROVIDER = "delete _id=?[7]; update _id=?[8]; delete _id=?[9]; delete _id=?[10]; delete b=1null; insert 5; bulk 3; 3 query nullnull date, name DESC; query c=?[1] c ASC; "
        + "cancelled; no addressrefresh; true";

    private static Intent through(Intent i) {
        final Parcel p = Parcel.obtain();
        i.writeToParcel(p, 0);
        p.setDataPosition(0);
        final Intent o = Intent.CREATOR.createFromParcel(p);
        p.recycle();
        return o;
    }
    /** An intent by its parcel and by its address, with and without data; what a filter says of one; what a context keeps of a sticky broadcast. */
    static String intents(Activity a) throws Exception {
        final StringBuilder b = new StringBuilder();
        final Intent i = new Intent("do").setDataAndType(Uri.parse("content://x/1"), "image/png").addCategory("c").setIdentifier("me").setPackage("p").setComponent(new ComponentName("p", "p.C")).putExtra("n", 3);
        i.setClipData(ClipData.newRawUri("label", Uri.parse("content://x/2")));
        final Intent o = through(i);
        b.append(o.filterEquals(i)).append(o.getIntExtra("n", 0)).append(o.getClipData().getItemAt(0).getUri()).append(' ').append(through(new Intent()).getData()).append("; ");
        final Intent parsed = Intent.parseUri(i.toUri(Intent.URI_INTENT_SCHEME), Intent.URI_INTENT_SCHEME);
        b.append(parsed.filterEquals(i)).append(parsed.getIdentifier()).append(parsed.getIntExtra("n", 0)).append("; ");
        final Intent other = new Intent(i).setIdentifier("you");
        b.append(other.filterEquals(i)).append(new Intent().fillIn(i, 0)).append("; ");
        final IntentFilter f = new IntentFilter("do", "image/*");
        f.addCategory("c");
        f.addDataScheme("http");
        f.addDataAuthority("*.site.org", null);
        f.addDataPath("/a", android.os.PatternMatcher.PATTERN_PREFIX);
        b.append(f.getDataType(0)).append(' ').append(f.hasDataType("image/gif")).append(' ');
        for (String s : new String[] { "http://www.site.org/a/b", "http://www.site.org/b", "http://site.com/a", "ftp://www.site.org/a" }) b.append(Integer.toHexString(f.match("do", "image/png", Uri.parse(s).getScheme(), Uri.parse(s), java.util.Collections.singleton("c"), "test"))).append(' ');
        b.append(f.match("do", "text/plain", "http", Uri.parse("http://www.site.org/a"), null, "test")).append(' ').append(f.match("else", null, null, null, null, "test")).append("; ");
        try { f.addDataType("image"); b.append('?'); } catch (IntentFilter.MalformedMimeTypeException e) { b.append("malformed; "); }
        a.sendStickyBroadcast(new Intent("megler.sticky").putExtra("n", 1));
        a.sendStickyBroadcast(new Intent("megler.sticky").putExtra("n", 2));
        final Intent kept = a.registerReceiver((BroadcastReceiver) null, new IntentFilter("megler.sticky"));
        b.append(kept == null ? "none" : kept.getIntExtra("n", 0) + "").append(' ');
        a.removeStickyBroadcast(new Intent("megler.sticky"));
        return b.append(a.registerReceiver((BroadcastReceiver) null, new IntentFilter("megler.sticky"))).toString();
    }
    static final String INTENTS = "true3content://x/2 null; trueme3; false407; image true 608000 fffffffe fffffffe fffffffe -1 -3; malformed; 2 null";

    /** Fields of the platform's that are given as it starts: none is null, and some as they are. */
    private static final String[] GIVEN = { "android.app.UiModeManager.ACTION_ENTER_CAR_MODE", "android.app.UiModeManager.ACTION_EXIT_DESK_MODE", "android.media.AudioMetadata$Format.KEY_SAMPLE_RATE",
        "android.media.VolumeShaper$Configuration.LINEAR_RAMP", "android.media.VolumeShaper$Operation.PLAY", "android.media.tv.TvContract$Channels.CONTENT_URI", "android.net.MacAddress.BROADCAST_ADDRESS",
        "android.net.wifi.WifiConfiguration$KeyMgmt.strings", "android.net.wifi.WifiConfiguration$Protocol.strings", "android.nfc.tech.MifareClassic.KEY_DEFAULT", "android.nfc.tech.MifareClassic.KEY_NFC_FORUM",
        "android.opengl.EGL15.EGL_NO_CONTEXT", "android.opengl.EGL15.EGL_NO_DISPLAY", "android.os.Build$VERSION.RELEASE_OR_CODENAME", "android.os.Environment.STANDARD_DIRECTORIES",
        "android.provider.BlockedNumberContract$BlockedNumbers.CONTENT_URI", "android.provider.Contacts$People.CONTENT_URI", "android.provider.Contacts$Phones.CONTENT_FILTER_URL",
        "android.provider.SearchRecentSuggestions.QUERIES_PROJECTION_2LINE", "android.provider.SimPhonebookContract$ElementaryFiles.CONTENT_URI", "android.provider.Telephony$MmsSms.CONTENT_CONVERSATIONS_URI",
        "android.provider.Telephony$Threads.OBSOLETE_THREADS_URI", "android.provider.VoicemailContract$Voicemails.CONTENT_URI", "android.telephony.SubscriptionManager.CONTENT_URI",
        "android.telephony.SubscriptionManager.WFC_MODE_CONTENT_URI", "android.view.textclassifier.ConversationActions$Message.PERSON_USER_SELF", "android.bluetooth.BluetoothGattService.CREATOR" };
    static String given() throws Exception {
        final StringBuilder b = new StringBuilder();
        for (String s : GIVEN) {
            final int at = s.lastIndexOf('.');
            final Object o = Class.forName(s.substring(0, at)).getField(s.substring(at + 1)).get(null);
            if (o == null) b.append(s).append(" is null; ");
            else if (o instanceof String || o instanceof Uri || o instanceof MacAddress) b.append(o).append(' ');
        }
        final MacAddress m = MacAddress.fromString("0a:1b:2c:3d:4e:5f");
        return b.append("; ").append(m).append(' ').append(m.isLocallyAssigned()).append(' ').append(m.equals(MacAddress.fromBytes(new byte[] { 10, 27, 44, 61, 78, 95 }))).append(' ').append(m.toOuiString()).toString();
    }
    static final String GIVEN_IS = "android.app.action.ENTER_CAR_MODE android.app.action.EXIT_DESK_MODE content://android.media.tv/channel ff:ff:ff:ff:ff:ff 14 content://com.android.blockednumber/blocked "
        + "content://contacts/people content://contacts/phones/filter content://com.android.simphonebook/elementary_files content://mms-sms/conversations content://mms-sms/conversations/obsolete "
        + "content://com.android.voicemail/voicemail content://telephony/siminfo content://telephony/siminfo/wfc_mode ; 0a:1b:2c:3d:4e:5f true true 0a:1b:2c";
}

// Overlay of core/framework/gen-src/android/media/RingtoneManager.java (tools/build-framework.sh): Android's own ways in place of the generated stub's,
// over the phone's default sounds (megler.Sounds) and those of the shared storage that MediaStore marks as ringtones, notifications and alarms.
//
// Why. The stub's getDefaultUri gave null for every type, and an app that writes the default sound's address into its settings (4PDA in its Application's
// attachBaseContext, Uri.toString) stopped at its start with a NullPointerException, as Gmail's account set-up did (com.android.emailcommon Account makes a
// string of the notification's). The default addresses are Settings.System's, as on Android. And its getRingtone gave null for every sound,
// which ended an app that plays the default one itself, and it listed none for an app that has the user choose.
//
// A sound an app makes the default (setActualDefaultRingtoneUri, for which Android wants WRITE_SETTINGS) is that app's here: no app has the phone's. It is
// offered to the phone's own page that keeps a sound among its tones, and the user told what became of it (megler.Tones).
package android.media;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.Settings;

@SuppressWarnings({"deprecation"})
public class RingtoneManager {
    private static final String TAG = "RingtoneManager";
    public static final java.lang.String ACTION_RINGTONE_PICKER = "android.intent.action.RINGTONE_PICKER";
    public static final java.lang.String EXTRA_RINGTONE_AUDIO_ATTRIBUTES_FLAGS = "android.intent.extra.ringtone.AUDIO_ATTRIBUTES_FLAGS";
    public static final java.lang.String EXTRA_RINGTONE_DEFAULT_URI = "android.intent.extra.ringtone.DEFAULT_URI";
    public static final java.lang.String EXTRA_RINGTONE_EXISTING_URI = "android.intent.extra.ringtone.EXISTING_URI";
    public static final java.lang.String EXTRA_RINGTONE_INCLUDE_DRM = "android.intent.extra.ringtone.INCLUDE_DRM";
    public static final java.lang.String EXTRA_RINGTONE_PICKED_URI = "android.intent.extra.ringtone.PICKED_URI";
    public static final java.lang.String EXTRA_RINGTONE_SHOW_DEFAULT = "android.intent.extra.ringtone.SHOW_DEFAULT";
    public static final java.lang.String EXTRA_RINGTONE_SHOW_SILENT = "android.intent.extra.ringtone.SHOW_SILENT";
    public static final java.lang.String EXTRA_RINGTONE_TITLE = "android.intent.extra.ringtone.TITLE";
    public static final java.lang.String EXTRA_RINGTONE_TYPE = "android.intent.extra.ringtone.TYPE";
    public static final int ID_COLUMN_INDEX = 0;
    public static final int TITLE_COLUMN_INDEX = 1;
    public static final int TYPE_ALARM = 4;
    public static final int TYPE_ALL = 7;
    public static final int TYPE_NOTIFICATION = 2;
    public static final int TYPE_RINGTONE = 1;
    public static final int URI_COLUMN_INDEX = 2;

    private final Context mContext;
    private Cursor mCursor;
    private int mType = TYPE_RINGTONE;
    private boolean mStopPrevious = true, mIncludeDrm;
    private Ringtone mPrevious;

    public RingtoneManager(android.app.Activity activity) { this(activity, false); }
    public RingtoneManager(android.app.Activity activity, boolean includeParentRingtones) { mContext = activity; }
    public RingtoneManager(Context context) { this(context, false); }
    public RingtoneManager(Context context, boolean includeParentRingtones) { mContext = context; }
    RingtoneManager() { this((android.app.Activity) null); }

    // ------------------------------------------------------------------------------------------------------------ the list

    public void setType(int type) {
        if (mCursor != null) throw new IllegalStateException("Setting filter columns should be done before querying for ringtones.");
        mType = type;
    }
    public int inferStreamType() { return mType == TYPE_ALARM ? AudioManager.STREAM_ALARM : mType == TYPE_NOTIFICATION ? AudioManager.STREAM_NOTIFICATION : AudioManager.STREAM_RING; }
    public void setStopPreviousRingtone(boolean stopPreviousRingtone) { mStopPrevious = stopPreviousRingtone; }
    public boolean getStopPreviousRingtone() { return mStopPrevious; }
    public void stopPreviousRingtone() { if (mPrevious != null) mPrevious.stop(); }
    @Deprecated public boolean getIncludeDrm() { return mIncludeDrm; }
    @Deprecated public void setIncludeDrm(boolean includeDrm) { mIncludeDrm = includeDrm; }

    /** The sounds of the type, the phone's own and the storage's, by title: _id, title, the collection's address, title_key. */
    public Cursor getCursor() {
        if (mCursor != null && !mCursor.isClosed()) return mCursor;
        android.database.MatrixCursor all = new android.database.MatrixCursor(new String[] { "_id", "title", "uri", "title_key" });
        StringBuilder where = new StringBuilder();
        if ((mType & TYPE_RINGTONE) != 0) where.append("is_ringtone=1");
        if ((mType & TYPE_NOTIFICATION) != 0) where.append(where.length() > 0 ? " OR " : "").append("is_notification=1");
        if ((mType & TYPE_ALARM) != 0) where.append(where.length() > 0 ? " OR " : "").append("is_alarm=1");
        java.util.ArrayList<Object[]> rows = new java.util.ArrayList<>();
        for (Uri from : new Uri[] { MediaStore.Audio.Media.INTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI }) {
            if (where.length() == 0 || mContext == null) break;
            try (Cursor c = mContext.getContentResolver().query(from, new String[] { "_id", "title" }, where.toString(), null, null)) {
                while (c != null && c.moveToNext()) rows.add(new Object[] { c.getLong(0), String.valueOf(c.getString(1)), from.toString(), String.valueOf(c.getString(1)) });
            } catch (RuntimeException e) {
                android.util.Log.i(TAG, "the sounds of " + from + " cannot be listed: " + e);
            }
        }
        java.util.Collections.sort(rows, (a, b) -> ((String) a[1]).compareToIgnoreCase((String) b[1]));
        for (Object[] r : rows) all.addRow(r);
        return mCursor = all;
    }
    public Uri getRingtoneUri(int position) {
        if (mCursor == null || mCursor.isClosed()) getCursor();
        if (!mCursor.moveToPosition(position)) return null;
        return android.content.ContentUris.withAppendedId(Uri.parse(mCursor.getString(URI_COLUMN_INDEX)), mCursor.getLong(ID_COLUMN_INDEX));
    }
    public int getRingtonePosition(Uri ringtoneUri) {
        if (ringtoneUri == null) return -1;
        for (int k = 0, n = getCursor().getCount(); k < n; k++) if (ringtoneUri.equals(getRingtoneUri(k))) return k;
        return -1;
    }
    public Ringtone getRingtone(int position) {
        if (mStopPrevious && mPrevious != null) mPrevious.stop();
        return mPrevious = getRingtone(mContext, getRingtoneUri(position), inferStreamType());
    }
    public boolean hasHapticChannels(int position) { return false; }

    // ----------------------------------------------------------------------------------------------------------- one sound

    public static Ringtone getRingtone(Context context, Uri ringtoneUri) { return getRingtone(context, ringtoneUri, -1); }
    public static Ringtone getRingtone(Context context, Uri ringtoneUri, android.media.VolumeShaper.Configuration volumeShaperConfig) { return getRingtone(context, ringtoneUri, -1); }
    public static Ringtone getRingtone(Context context, Uri ringtoneUri, android.media.VolumeShaper.Configuration volumeShaperConfig, android.media.AudioAttributes audioAttributes) {
        Ringtone r = new Ringtone(context, true);
        r.setAudioAttributesField(audioAttributes);
        r.setUri(ringtoneUri);
        r.createLocalMediaPlayer();
        return r;
    }
    public static Ringtone getRingtone(Context context, Uri ringtoneUri, android.media.VolumeShaper.Configuration volumeShaperConfig, boolean createLocalMediaPlayer) {
        if (createLocalMediaPlayer) return getRingtone(context, ringtoneUri, -1);
        Ringtone r = new Ringtone(context, true);
        r.setUri(ringtoneUri);
        return r;
    }
    /* (Never null, as an app finds it on Android: what cannot be opened here the system's process is asked to play there, and is silence here.) */
    private static Ringtone getRingtone(Context context, Uri uri, int stream) {
        Ringtone r = new Ringtone(context, true);
        if (stream >= 0) r.setStreamType(stream);
        r.setUri(uri);
        r.createLocalMediaPlayer();
        return r;
    }

    // --------------------------------------------------------------------------------------------------- the default sounds

    private static String settingOf(int type) {
        return (type & TYPE_RINGTONE) != 0 ? "ringtone" : (type & TYPE_NOTIFICATION) != 0 ? "notification_sound" : (type & TYPE_ALARM) != 0 ? "alarm_alert" : null;
    }
    public static Uri getActualDefaultRingtoneUri(Context context, int type) {
        String setting = settingOf(type);
        if (setting == null) return null;
        String own = Settings.System.getString(context == null ? null : context.getContentResolver(), setting);
        return own == null ? megler.Sounds.uri(megler.Sounds.ofType(type)) : own.isEmpty() ? null : Uri.parse(own);
    }
    /* (No sound, null, is kept as a word of its own: without one the phone's own would be the default again.) */
    public static void setActualDefaultRingtoneUri(Context context, int type, Uri ringtoneUri) {
        String setting = settingOf(type);
        if (setting == null) return;
        final boolean another = ringtoneUri != null && !ringtoneUri.equals(getActualDefaultRingtoneUri(context, type));
        Settings.System.putString(context == null ? null : context.getContentResolver(), setting, ringtoneUri == null ? "" : ringtoneUri.toString());
        if (another) megler.Tones.given(context, ringtoneUri);
    }
    public static boolean isDefault(Uri ringtoneUri) { return getDefaultType(ringtoneUri) != -1; }
    public static int getDefaultType(Uri defaultRingtoneUri) {
        if (defaultRingtoneUri == null) return -1;
        if (defaultRingtoneUri.equals(Settings.System.DEFAULT_RINGTONE_URI)) return TYPE_RINGTONE;
        if (defaultRingtoneUri.equals(Settings.System.DEFAULT_NOTIFICATION_URI)) return TYPE_NOTIFICATION;
        if (defaultRingtoneUri.equals(Settings.System.DEFAULT_ALARM_ALERT_URI)) return TYPE_ALARM;
        return -1;
    }
    public static Uri getDefaultUri(int type) {
        if ((type & TYPE_RINGTONE) != 0) return Settings.System.DEFAULT_RINGTONE_URI;
        if ((type & TYPE_NOTIFICATION) != 0) return Settings.System.DEFAULT_NOTIFICATION_URI;
        if ((type & TYPE_ALARM) != 0) return Settings.System.DEFAULT_ALARM_ALERT_URI;
        return null;
    }
    public static Uri getCacheForType(int type) { return settingOf(type) == null ? null : Uri.parse("content://settings/system/" + settingOf(type) + "_cache"); }
    public static Uri getCacheForType(int type, int userId) { return getCacheForType(type); }
    public static Uri getValidRingtoneUri(Context context) { return megler.Sounds.uri(megler.Sounds.RINGTONE); }
    public static android.content.res.AssetFileDescriptor openDefaultRingtoneUri(Context context, Uri uri) throws java.io.FileNotFoundException {
        Uri actual = getActualDefaultRingtoneUri(context, getDefaultType(uri));
        return actual == null ? null : context.getContentResolver().openAssetFileDescriptor(actual, "r");
    }
    public static void ensureDefaultRingtones(Context context) {}

    public static Uri getRingtoneUriForRestore(android.content.ContentResolver contentResolver, java.lang.String value, int ringtoneType) { return null; }
    public static boolean hasHapticChannels(Context context, Uri ringtoneUri) { return false; }
    public static boolean hasHapticChannels(Uri ringtoneUri) { return false; }
    public Uri addCustomExternalRingtone(Uri fileUri, int type) { return null; }
}

// Overlay: android.media.Ringtone, Android's own ways in place of the generated stub's (core/framework/gen-src), which played nothing.
//
// Why. RingtoneManager.getRingtone answered null for every sound, and an app that plays its notification's sound itself (getRingtone(...).play(), as every
// example of it does) ended there. It plays now: by a MediaPlayer of its own, as Android's does first; Android's second way, asking the system's
// process to play what the app may not open, there is none of. The phone's default sounds are megler.Sounds'. Nothing is played while the volume of the
// sound's stream is 0, as on Android.
//
// The names (getTitle), which Android's own Settings shows under each sound in Sound: "None" for no sound, "Default (<the sound's name>)" for a default
// sound's settings address when asked to follow it, the media provider's title for a sound of its, the address's last part for one of another provider,
// else "Unknown" -- the words framework-res's, as Android's.
package android.media;

@SuppressWarnings({"deprecation"})
public class Ringtone {
    private static final String TAG = "Ringtone";
    private static final java.lang.String[] MEDIA_COLUMNS = { "_id", "_data", "title" };
    private static final java.lang.String MEDIA_SELECTION = "mime_type LIKE 'audio/%' OR mime_type IN ('application/ogg', 'application/x-flac')";
    /* Those that play: kept from the collector until they end, as Android keeps them -- an app often keeps none. */
    private static final java.util.HashSet<Ringtone> sPlaying = new java.util.HashSet<>();

    private final android.content.Context mContext;
    private final boolean mAllowRemote;
    private final Object mLock = new Object();
    private android.net.Uri mUri;
    private java.lang.String mTitle;
    private AudioAttributes mAttributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    private boolean mLooping, mHaptic;
    private float mVolume = 1;
    private MediaPlayer mPlayer;

    /** Android's own, hidden: apps have theirs of RingtoneManager. */
    public Ringtone(android.content.Context context, boolean allowRemote) { mContext = context; mAllowRemote = allowRemote; }
    Ringtone() { this(null, false); }

    // ------------------------------------------------------------------------------------------------------------- the name

    public static java.lang.String getTitle(android.content.Context p0, android.net.Uri p1, boolean p2, boolean p3) {
        java.lang.String title = null;
        if (p1 == null) {
            title = frameworkString(p0, "ringtone_silent");
        } else {
            java.lang.String authority = p1.getAuthority();
            /* (A user's address, "10@media": its authority after the user, as ContentProvider.getAuthorityWithoutUserId.) */
            if (authority != null && authority.lastIndexOf('@') >= 0) authority = authority.substring(authority.lastIndexOf('@') + 1);
            if (android.provider.Settings.AUTHORITY.equals(authority)) {
                if (p2) {
                    android.net.Uri actual = RingtoneManager.getActualDefaultRingtoneUri(p0, RingtoneManager.getDefaultType(p1));
                    title = frameworkString(p0, "ringtone_default_with_actual", getTitle(p0, actual, false, p3));
                }
            } else {
                android.database.Cursor cursor = null;
                try {
                    if (android.provider.MediaStore.AUTHORITY.equals(authority)) {
                        cursor = p0.getContentResolver().query(p1, MEDIA_COLUMNS, p3 ? null : MEDIA_SELECTION, null, null);
                        if (cursor != null && cursor.getCount() == 1 && cursor.moveToFirst()) return cursor.getString(2);
                    }
                } catch (java.lang.RuntimeException e) {
                    /* (Android takes a SecurityException so: no title from the provider.) */
                } finally {
                    if (cursor != null) cursor.close();
                }
                if (cursor == null) title = p1.getLastPathSegment();
            }
        }
        if (title == null) title = frameworkString(p0, "ringtone_unknown");
        return title != null ? title : "";
    }
    /* A string of framework-res's by its name (com.android.internal.R.string's), formatted with `args`; null without one. */
    private static java.lang.String frameworkString(android.content.Context context, java.lang.String name, java.lang.Object... args) {
        int id = android.content.res.Resources.getSystem().getIdentifier(name, "string", "android");
        if (id == 0 || context == null) return null;
        try {
            return args.length == 0 ? context.getString(id) : context.getString(id, args);
        } catch (android.content.res.Resources.NotFoundException e) {
            return null;
        }
    }
    public java.lang.String getTitle(android.content.Context context) {
        if (mTitle == null) mTitle = getTitle(context, mUri, true, mAllowRemote);
        return mTitle;
    }

    // ------------------------------------------------------------------------------------------------------------ the sound

    public android.net.Uri getUri() { return mUri; }
    public void setUri(android.net.Uri uri) { setUri(uri, null); }
    public void setUri(android.net.Uri uri, android.media.VolumeShaper.Configuration volumeShaperConfig) {
        mUri = uri;
        mTitle = null;
        if (uri == null) closePlayer();
    }

    /** Android's own, hidden: a player of the sound made ready; false where it cannot be opened. */
    public boolean createLocalMediaPlayer() {
        synchronized (mLock) {
            closePlayer();
            if (mUri == null || mContext == null) {
                android.util.Log.e(TAG, "Could not create media player as no URI was provided.");
                return false;
            }
            MediaPlayer p = new MediaPlayer();
            try {
                p.setDataSource(mContext, mUri);
                p.setAudioAttributes(mAttributes);
                p.setLooping(mLooping);
                p.setVolume(mVolume, mVolume);
                p.prepare();
                mPlayer = p;
                return true;
            } catch (java.io.IOException | RuntimeException e) {
                p.release();
                android.util.Log.w(TAG, "the sound " + mUri + " cannot be opened: " + e);
                return false;
            }
        }
    }
    public boolean hasLocalPlayer() { return mPlayer != null; }

    private void closePlayer() {
        synchronized (mLock) {
            if (mPlayer != null) {
                mPlayer.setOnCompletionListener(null);
                mPlayer.release();
                mPlayer = null;
            }
        }
        synchronized (sPlaying) { sPlaying.remove(this); }
    }

    public void play() {
        synchronized (mLock) {
            if (mPlayer == null && !createLocalMediaPlayer()) return;
            AudioManager audio = (AudioManager) mContext.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (audio != null && audio.getStreamVolume(getStreamType()) == 0) return;
            synchronized (sPlaying) { sPlaying.add(this); }
            mPlayer.setOnCompletionListener(p -> { synchronized (sPlaying) { sPlaying.remove(Ringtone.this); } });
            mPlayer.start();
        }
    }
    public void stop() { closePlayer(); }
    public boolean isPlaying() {
        synchronized (mLock) { return mPlayer != null && mPlayer.isPlaying(); }
    }

    public void setLooping(boolean looping) {
        synchronized (mLock) {
            mLooping = looping;
            if (mPlayer != null) mPlayer.setLooping(looping);
        }
    }
    public boolean isLooping() { return mLooping; }
    public void setVolume(float volume) {
        synchronized (mLock) {
            mVolume = Math.max(0, Math.min(1, volume));
            if (mPlayer != null) mPlayer.setVolume(mVolume, mVolume);
        }
    }
    public float getVolume() { return mVolume; }

    /* (Before the player is made ready: one that is there is made anew, as Android makes it.) */
    public void setAudioAttributes(android.media.AudioAttributes attributes) throws java.lang.IllegalArgumentException {
        if (attributes == null) throw new java.lang.IllegalArgumentException("Invalid null AudioAttributes for Ringtone");
        mAttributes = attributes;
        if (mPlayer != null) createLocalMediaPlayer();
    }
    public void setAudioAttributesField(android.media.AudioAttributes attributes) { if (attributes != null) mAttributes = attributes; }
    public android.media.AudioAttributes getAudioAttributes() { return mAttributes; }
    @Deprecated public void setStreamType(int streamType) { setAudioAttributes(new AudioAttributes.Builder().setLegacyStreamType(streamType).build()); }
    @Deprecated public int getStreamType() {
        switch (mAttributes.getUsage()) {
        case AudioAttributes.USAGE_NOTIFICATION_RINGTONE: return AudioManager.STREAM_RING;
        case AudioAttributes.USAGE_ALARM: return AudioManager.STREAM_ALARM;
        case AudioAttributes.USAGE_NOTIFICATION: case AudioAttributes.USAGE_NOTIFICATION_EVENT: return AudioManager.STREAM_NOTIFICATION;
        default: return mAttributes.getVolumeControlStream() < 0 ? AudioManager.STREAM_MUSIC : mAttributes.getVolumeControlStream();
        }
    }

    /* (No sound here shakes the phone.) */
    public boolean hasHapticChannels() { return false; }
    public android.os.VibrationEffect getVibrationEffect() { return null; }
    public boolean isHapticGeneratorEnabled() { return mHaptic; }
    public boolean setHapticGeneratorEnabled(boolean enabled) { return false; }
    public boolean preferBuiltinDevice(boolean enable) { return false; }
    public void setVolumeShaperConfig(android.media.VolumeShaper.Configuration config) {}

    protected void finalize() { if (mPlayer != null) mPlayer.release(); }
}

package megler.test.data;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * A player of before Android 5, as Google's sample has it (RemoteControlClientCompat, which many took as it is; Pandora 5.0 ended with its first song): a
 * receiver for a headset's buttons and a RemoteControlClient, both found by reflection. What it says of the song is its media session's, which the phone's own
 * controls show, and what is pressed there comes to the receiver as keys.
 */
final class Players {
    private static final String NAME = "old-player", KEYS = "megler.test.data.PLAYER_KEYS";
    private static final StringBuilder sHeard = new StringBuilder();
    private Players() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static String key(Intent i) {
        final KeyEvent k = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        return k == null ? "no key " : k.getKeyCode() + (k.getAction() == KeyEvent.ACTION_DOWN ? "v " : "^ ");
    }
    /** The receiver of another player, named by its class. */
    public static final class Buttons extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) { sHeard.append(key(i)); }
    }
    private interface Checks { void run() throws Exception; }
    private static void later(StringBuilder bad, Checks then) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> tried(bad, then), 400);
    }
    private static void tried(StringBuilder bad, Checks then) {
        try { then.run(); } catch (Exception e) { Log.i("DataTest", NAME + " FAILED " + bad + e + (e.getCause() != null ? " from " + e.getCause() : ""), e); }
    }
    private static String song(MediaController p) {
        final MediaMetadata m = p.getMetadata();
        if (m == null) return "nothing";
        final Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        return m.getString(MediaMetadata.METADATA_KEY_TITLE) + ", " + m.getString(MediaMetadata.METADATA_KEY_ARTIST) + ", " + m.getString(MediaMetadata.METADATA_KEY_ALBUM) + ", "
            + m.getLong(MediaMetadata.METADATA_KEY_DURATION) + " ms, " + (b == null ? "no picture" : b.getWidth() + "x" + b.getHeight() + (b.isRecycled() ? " gone" : ""));
    }

    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder(), keys = new StringBuilder(), went = new StringBuilder();
        tried(bad, () -> {
            final AudioManager audio = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
            final BroadcastReceiver receiver = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { keys.append(key(i)); } };
            a.registerReceiver(receiver, new IntentFilter(KEYS));
            final PendingIntent buttons = PendingIntent.getBroadcast(a, 0, new Intent(KEYS), 0);
            audio.registerMediaButtonEventReceiver(buttons);

            final Class<?> c = Class.forName("android.media.RemoteControlClient");
            final Object client = c.getConstructor(PendingIntent.class).newInstance(buttons);
            final Method register = AudioManager.class.getMethod("registerRemoteControlClient", c), playing = c.getMethod("setPlaybackState", int.class),
                playingAt = c.getMethod("setPlaybackState", int.class, long.class, float.class), edit = c.getMethod("editMetadata", boolean.class);
            register.invoke(audio, client);
            playing.invoke(client, c.getField("PLAYSTATE_PLAYING").get(null));
            int can = 0;
            for (String s : new String[] { "PLAY", "PAUSE", "STOP", "NEXT", "POSITION_UPDATE" }) can |= (Integer) c.getField("FLAG_KEY_MEDIA_" + s).get(null);
            c.getMethod("setTransportControlFlags", int.class).invoke(client, can);
            final Class<?> goes = Class.forName("android.media.RemoteControlClient$OnPlaybackPositionUpdateListener");
            c.getMethod("setPlaybackPositionUpdateListener", goes).invoke(client, Proxy.newProxyInstance(goes.getClassLoader(), new Class<?>[] { goes },
                (InvocationHandler) (proxy, m, args) -> { went.append(m.getName()).append(' ').append(args[0]); return null; }));

            Object song = edit.invoke(client, true);
            if (song == null) throw new IllegalStateException("no editor of what plays");
            final Class<?> e = song.getClass();
            final Method text = e.getMethod("putString", int.class, String.class), number = e.getMethod("putLong", int.class, long.class), picture = e.getMethod("putBitmap", int.class, Bitmap.class),
                apply = e.getMethod("apply");
            text.invoke(song, android.media.MediaMetadataRetriever.METADATA_KEY_TITLE, "a song");
            text.invoke(song, android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST, "a singer");
            text.invoke(song, android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM, "an album");
            number.invoke(song, android.media.MediaMetadataRetriever.METADATA_KEY_DURATION, 180000L);
            picture.invoke(song, (Integer) e.getField("BITMAP_KEY_ARTWORK").get(null), Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888));
            apply.invoke(song);
            final MediaController phone = new MediaController(a, ((MediaSession) c.getMethod("getMediaSession").invoke(client)).getSessionToken());
            is(bad, "the song", "a song, a singer, an album, 180000 ms, 8x8", song(phone));
            is(bad, "how it plays", PlaybackState.STATE_PLAYING, phone.getPlaybackState().getState());
            is(bad, "what it can do", PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SEEK_TO,
                phone.getPlaybackState().getActions());
            // The next song: what is not said anew stays, and the picture before is still whole.
            song = edit.invoke(client, false);
            text.invoke(song, android.media.MediaMetadataRetriever.METADATA_KEY_TITLE, "another");
            apply.invoke(song);
            is(bad, "the next song", "another, a singer, an album, 180000 ms, 8x8", song(phone));
            try {
                text.invoke(edit.invoke(client, true), android.media.MediaMetadataRetriever.METADATA_KEY_DURATION, "long");
                bad.append("a duration may be a text; ");
            } catch (java.lang.reflect.InvocationTargetException x) { is(bad, "a duration that is a text", "java.lang.IllegalArgumentException", x.getCause().getClass().getName()); }
            playingAt.invoke(client, c.getField("PLAYSTATE_PAUSED").get(null), 61000L, 1f);
            is(bad, "where it stands", "2 at 61000", phone.getPlaybackState().getState() + " at " + phone.getPlaybackState().getPosition());

            phone.getTransportControls().pause();
            phone.getTransportControls().skipToNext();
            phone.getTransportControls().seekTo(42000);
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
            later(bad, () -> {
                is(bad, "the keys", "127v 127^ 87v 87^ 85v ", keys);
                is(bad, "where it is to go", "onPlaybackPositionUpdate 42000", went);
                AudioManager.class.getMethod("unregisterRemoteControlClient", c).invoke(audio, client);
                audio.unregisterMediaButtonEventReceiver(buttons);
                is(bad, "its session, once it is gone", null, c.getMethod("getMediaSession").invoke(client));
                keys.setLength(0);
                phone.getTransportControls().play();
                final ComponentName named = new ComponentName(a, Buttons.class);
                audio.registerMediaButtonEventReceiver(named);
                audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
                later(bad, () -> {
                    is(bad, "the keys of one that is gone", "", keys);
                    is(bad, "the keys of a receiver named by its class", "86v ", sHeard);
                    audio.unregisterMediaButtonEventReceiver(named);
                    a.unregisterReceiver(receiver);
                    Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                });
            });
        });
    }
}

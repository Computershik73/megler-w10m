package megler;

import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioRecordingConfiguration;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;

/**
 * What this app plays and records now, as Android's audio service knows it of every app: AudioManager's lists of players and recordings, its callbacks for them, and the
 * microphone's mute. (Android's lists have other apps' in them too; Windows says nothing of those.)
 */
public final class Sounding {
    private Sounding() {}

    // ---- what plays

    private static final ArrayList<AudioPlaybackConfiguration> sPlayers = new ArrayList<>();   // those not released
    private static final ArrayList<Object[]> sPlaybackCallbacks = new ArrayList<>();           // { callback, handler }
    private static int sIds;

    /** A player there is from now on (AudioPlaybackConfiguration.PLAYER_TYPE_*), idle. */
    public static AudioPlaybackConfiguration player(int type, int session, AudioAttributes attributes) {
        synchronized (sPlayers) {
            final AudioPlaybackConfiguration c = new AudioPlaybackConfiguration(++sIds, type, session, attributes);
            sPlayers.add(c);
            return c;
        }
    }
    /** What it does now (AudioPlaybackConfiguration.PLAYER_STATE_*); released, it is none any more. */
    public static void state(AudioPlaybackConfiguration c, int state) {
        if (c == null) return;
        synchronized (sPlayers) {
            final boolean was = c.isActive();
            c.handleStateEvent(state, state == AudioPlaybackConfiguration.PLAYER_STATE_STARTED ? 1 : 0);
            if (state == AudioPlaybackConfiguration.PLAYER_STATE_RELEASED) sPlayers.remove(c);
            if (was == c.isActive() || sPlaybackCallbacks.isEmpty()) return;
        }
        tellPlayers();
    }
    /** It plays for something else from now on (MediaPlayer.setAudioAttributes). */
    public static void attributes(AudioPlaybackConfiguration c, AudioAttributes attributes) {
        if (c == null || attributes == null) return;
        synchronized (sPlayers) { if (!c.handleAudioAttributesEvent(attributes) || !c.isActive() || sPlaybackCallbacks.isEmpty()) return; }
        tellPlayers();
    }
    /** AudioManager.getActivePlaybackConfigurations: those that play now, without what says whose they are. */
    public static List<AudioPlaybackConfiguration> players() {
        final ArrayList<AudioPlaybackConfiguration> now = new ArrayList<>();
        synchronized (sPlayers) { for (AudioPlaybackConfiguration c : sPlayers) if (c.isActive()) now.add(AudioPlaybackConfiguration.anonymizedCopy(c)); }
        return now;
    }
    public static void listen(AudioManager.AudioPlaybackCallback callback, Handler handler) {
        if (callback == null) throw new IllegalArgumentException("Illegal null AudioPlaybackCallback argument");
        synchronized (sPlayers) {
            for (Object[] l : sPlaybackCallbacks) if (l[0] == callback) { android.util.Log.w("AudioManager", "attempt to call registerAudioPlaybackCallback() on a previouslyregistered callback"); return; }
            sPlaybackCallbacks.add(new Object[] { callback, on(handler) });
        }
    }
    public static void leave(AudioManager.AudioPlaybackCallback callback) {
        if (callback == null) throw new IllegalArgumentException("Illegal null AudioPlaybackCallback argument");
        synchronized (sPlayers) { sPlaybackCallbacks.removeIf(l -> l[0] == callback); }
    }
    private static void tellPlayers() {
        final List<AudioPlaybackConfiguration> now = players();
        synchronized (sPlayers) {
            for (Object[] l : sPlaybackCallbacks) ((Handler) l[1]).post(() -> ((AudioManager.AudioPlaybackCallback) l[0]).onPlaybackConfigChanged(new ArrayList<>(now)));
        }
    }
    private static Handler on(Handler handler) { return new Handler(handler != null ? handler.getLooper() : Looper.myLooper() != null ? Looper.myLooper() : Looper.getMainLooper()); }

    // ---- what records

    private static final ArrayList<AudioRecordingConfiguration> sRecordings = new ArrayList<>();
    private static final ArrayList<Object[]> sRecordingCallbacks = new ArrayList<>();          // { callback, handler or executor, the recording it is for or null for all }

    /** A recording begins (`begins`), or is over. */
    public static void recording(AudioRecordingConfiguration c, boolean begins) {
        if (c == null) return;
        synchronized (sRecordings) { if (begins ? sRecordings.contains(c) || !sRecordings.add(c) : !sRecordings.remove(c)) return; }
        tellRecordings();
    }
    /** AudioManager.getActiveRecordingConfigurations. */
    public static List<AudioRecordingConfiguration> recordings() {
        final ArrayList<AudioRecordingConfiguration> now = new ArrayList<>();
        synchronized (sRecordings) { for (AudioRecordingConfiguration c : sRecordings) now.add(AudioRecordingConfiguration.anonymizedCopy(c)); }
        return now;
    }
    public static void listen(AudioManager.AudioRecordingCallback callback, Handler handler) {
        if (callback == null) throw new IllegalArgumentException("Illegal null AudioRecordingCallback argument");
        final Handler h = on(handler);
        listen(callback, h::post, 0);
    }
    /** For one recorder's session alone (AudioRecord, MediaRecorder), or for all: 0. */
    public static void listen(AudioManager.AudioRecordingCallback callback, java.util.concurrent.Executor executor, int session) {
        synchronized (sRecordings) {
            for (Object[] l : sRecordingCallbacks) if (l[0] == callback) return;
            sRecordingCallbacks.add(new Object[] { callback, executor, session });
        }
    }
    public static void leave(AudioManager.AudioRecordingCallback callback) {
        if (callback == null) throw new IllegalArgumentException("Illegal null AudioRecordingCallback argument");
        synchronized (sRecordings) { sRecordingCallbacks.removeIf(l -> l[0] == callback); }
    }
    private static void tellRecordings() {
        final List<AudioRecordingConfiguration> now = recordings();
        final ArrayList<Object[]> all;
        synchronized (sRecordings) { all = new ArrayList<>(sRecordingCallbacks); }
        for (Object[] l : all) {
            final ArrayList<AudioRecordingConfiguration> its = new ArrayList<>();
            for (AudioRecordingConfiguration c : now) if ((Integer) l[2] == 0 || c.getClientAudioSessionId() == (Integer) l[2]) its.add(c);
            ((java.util.concurrent.Executor) l[1]).execute(() -> ((AudioManager.AudioRecordingCallback) l[0]).onRecordingConfigChanged(its));
        }
    }

    // ---- the microphone's mute

    private static boolean sMuted;
    /**
     * AudioManager.setMicrophoneMute, with which some apps mute a call: what the app records from then on is silence, whichever way it records (ndk/mg_mic.c). It did nothing
     * until 2026-12-29, and isMicrophoneMute said no: the other side went on hearing. For an app that holds MODIFY_AUDIO_SETTINGS, as on Android.
     */
    public static void muteMicrophone(boolean muted) {
        final android.content.Context c = ContextImpl.app();
        if (c != null && c.checkSelfPermission("android.permission.MODIFY_AUDIO_SETTINGS") != 0) {
            android.util.Log.w("AudioManager", "setMicrophoneMute() without MODIFY_AUDIO_SETTINGS: nothing is changed");
            return;
        }
        synchronized (Sounding.class) {
            if (sMuted == muted) return;
            sMuted = muted;
            Native.micMute(muted);
        }
        if (c != null) Broadcasts.send(c, new Intent(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED).setFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY));
    }
    public static synchronized boolean microphoneMuted() { return sMuted; }
}

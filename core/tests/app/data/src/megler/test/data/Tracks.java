package megler.test.data;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.VolumeShaper;
import android.media.audiofx.Visualizer;

/** What an app's sound does beyond being written: a microphone muted, a sound kept in a track and played again, a volume along a curve, who plays and records now. */
final class Tracks {
    private Tracks() {}

    private static final int RATE = 16000;

    /** The least buffer in milliseconds, as a game is told it, and as ExoPlayer, which makes its track of four times that: half a second. */
    static String least() throws InterruptedException {
        final int[] of = new int[2];
        for (int i = 0; i < 2; i++) {
            final int at = i;
            final Thread t = new Thread(() -> of[at] = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT) / 4 / 48, i == 0 ? "A game's sound" : "ExoPlayer:Playback");
            t.start();
            t.join();
        }
        return of[0] + " " + of[1];
    }

    private static String refused(Runnable r) { try { r.run(); return "nothing"; } catch (RuntimeException e) { return e.getClass().getSimpleName(); } }

    /** The test's microphone hears a ramp; muted by AudioManager it hears nothing, as the other side of a call then does, and goes on where it is once it is let hear again. */
    static String muted(Context c) {
        final AudioManager m = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        final StringBuilder b = new StringBuilder();
        final AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 6400);
        r.startRecording();
        b.append(m.isMicrophoneMute()).append(heard(r)).append(' ');
        m.setMicrophoneMute(true);
        b.append(m.isMicrophoneMute()).append(heard(r)).append(heard(r)).append(' ');
        m.setMicrophoneMute(false);
        // (What was heard while it was muted is silence still, so the first of these may be.)
        String again = heard(r);
        for (int i = 0; i < 5 && !again.equals("-sound"); i++) again = heard(r);
        b.append(m.isMicrophoneMute()).append(again);
        r.stop();
        r.release();
        return b.toString();
    }
    private static String heard(AudioRecord r) {
        final short[] s = new short[800];
        final int got = r.read(s, 0, s.length);
        int loud = 0;
        for (int i = 0; i < got; i++) if (s[i] != 0) loud++;
        return got != s.length ? "(" + got + " read)" : loud == 0 ? "-silence" : loud > got / 2 ? "-sound" : "-some";
    }

    /**
     * Two channels by their numbers, the first and the third, of a microphone that has one: the first hears, the other is silent. Read again and again without waiting, for three
     * tenths of a second at 192000 Hz, with a little garbage each time, as an app does, and played on a track of the same channels: it gets there in about that time.
     */
    static String numbered() {
        final int rate = 192000, all = rate * 3 / 10;
        final AudioTrack t = new AudioTrack.Builder().setAudioFormat(new AudioFormat.Builder().setChannelIndexMask(5).setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(rate * 2).build();
        t.setVolume(0);
        final AudioRecord r = new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setAudioFormat(new AudioFormat.Builder().setChannelIndexMask(5).setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(4).build();
        r.startRecording();
        t.play();
        final short[] s = new short[1024];
        int got = 0, first = 0, other = 0, asked = 0;
        final long t0 = System.nanoTime();
        while (got < all && System.nanoTime() - t0 < 5000000000L) {
            asked++;
            final int n = r.read(s, 0, s.length, AudioRecord.READ_NON_BLOCKING);
            if (n < 0 || n > s.length || String.valueOf(n).isEmpty()) return "read " + n;
            if (t.write(s, 0, n, AudioTrack.WRITE_BLOCKING) != n) return "not written";
            for (int i = 0; i < n; i += 2) { if (s[i] != 0) first++; if (s[i + 1] != 0) other++; }
            got += n / 2;
        }
        final long ms = (System.nanoTime() - t0) / 1000000;
        r.stop();
        r.release();
        t.release();
        return r.getChannelCount() + " " + r.getFormat().getChannelIndexMask() + (first > got / 2 ? " heard" : " not heard") + (other == 0 ? " silent" : " not silent")
            + (ms < 1500 ? " in time" : " in " + ms + " ms: " + got + " frames, asked " + asked + " times");
    }

    /** What a session sounds like for so long: how many of its looks, one every five milliseconds, found it loud, in milliseconds. */
    private static int loud(int session, int ms) throws InterruptedException {
        final Visualizer v = new Visualizer(session);
        try {
            v.setCaptureSize(Visualizer.getCaptureSizeRange()[0]);
            v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            v.setEnabled(true);
            final byte[] wave = new byte[v.getCaptureSize()];
            int loud = 0;
            long last = System.nanoTime();
            for (final long end = last + ms * 1000000L; last < end;) {
                Thread.sleep(5);
                v.getWaveForm(wave);
                int most = 0;
                for (byte x : wave) most = Math.max(most, Math.abs((x & 255) - 128));
                final long now = System.nanoTime();
                if (most > 30) loud += (int) ((now - last) / 1000);
                last = now;
            }
            return loud / 1000;
        } finally { v.release(); }
    }
    /* So many tenths of a second, those of `loud` a tone and the others silence. */
    private static short[] tenths(int all, int loud) {
        final short[] s = new short[all * RATE / 10];
        for (int i = 0; i < s.length; i++) if (i / (RATE / 10) == loud) s[i] = (short) (16000 * Math.sin(i * 2 * Math.PI * 500 / RATE));
        return s;
    }

    /**
     * A sound kept in a track (MODE_STATIC) of four tenths of a second, the second of them loud: written, and written anew in its place; gone round its loud part three times
     * more; begun behind it; and its loop forgotten at the stop. What Android refuses is refused.
     */
    static String kept() throws Exception {
        final StringBuilder b = new StringBuilder();
        final AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, 4 * RATE / 10 * 2, AudioTrack.MODE_STATIC);
        final int part = RATE / 10;
        b.append(t.getState()).append(refused(t::play)).append(' ');
        b.append(t.write(tenths(4, 0), 0, 4 * part)).append(t.write(tenths(4, 1), 0, 4 * part)).append(' ').append(t.getState()).append(' ');
        b.append(t.setLoopPoints(part, 2 * part, 3)).append(t.setLoopPoints(part, part + 8, 3)).append(t.setLoopPoints(0, 5 * part, 1)).append(t.setPlaybackHeadPosition(4 * part + 1)).append(' ');
        t.play();
        b.append(t.setLoopPoints(0, part, 1)).append(t.reloadStaticData()).append(' ');
        final int four = loud(t.getAudioSessionId(), 900);
        b.append(four > 300 && four < 520 ? "four times" : "loud for " + four + " ms").append(' ').append(t.getPlayState()).append(' ');
        final int head = t.getPlaybackHeadPosition();
        b.append(head == 7 * part ? "all of it" : "at " + head).append(' ');
        t.stop();
        t.play();
        final int once = loud(t.getAudioSessionId(), 500);
        b.append(once > 50 && once < 190 ? "once" : "loud for " + once + " ms").append(' ');
        t.stop();
        b.append(t.setPlaybackHeadPosition(2 * part)).append(' ');
        t.play();
        b.append(loud(t.getAudioSessionId(), 300)).append(' ');
        t.pause();
        b.append(t.reloadStaticData()).append(' ').append(t.getPlaybackHeadPosition());
        t.release();
        return b.toString();
    }

    /**
     * Two seconds written in a hundred pieces before the track plays, which was made to hold as much: all of it is in, and no more goes in. And 5.1, the centre alone with a sound,
     * for two tenths of a second: it lasts no longer, and is heard.
     */
    static String ahead() throws Exception {
        final StringBuilder b = new StringBuilder();
        final AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, 4 * RATE, AudioTrack.MODE_STREAM);
        final short[] piece = new short[RATE / 50];
        int in = 0;
        for (int i = 0; i < 100; i++) in += t.write(piece, 0, piece.length);
        b.append(t.getBufferSizeInFrames() / RATE).append(' ').append(in / RATE).append(' ').append(t.write(piece, 0, piece.length)).append(' ');
        t.play();
        Thread.sleep(200);
        b.append(t.write(piece, 0, piece.length, AudioTrack.WRITE_NON_BLOCKING) > 0 ? "room again " : "no room ");
        t.release();
        final int frames = RATE / 5;
        final AudioTrack many = new AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_5POINT1, AudioFormat.ENCODING_PCM_16BIT, 12 * frames, AudioTrack.MODE_STREAM);
        final short[] s = new short[6 * frames];
        for (int i = 0; i < frames; i++) s[6 * i + 2] = (short) (16000 * Math.sin(i * 2 * Math.PI * 500 / RATE));
        b.append(many.getChannelCount()).append(' ').append(many.write(s, 0, s.length) == s.length ? "all in " : "not all in ");
        many.play();
        final int loud = loud(many.getAudioSessionId(), 700);
        b.append(loud > 130 && loud < 300 ? "two tenths " : "loud for " + loud + " ms ").append(many.getPlaybackHeadPosition() == frames);
        many.release();
        return b.toString();
    }

    /** A second's tone whose volume goes down along a curve in three tenths: its shaper tells where it is, it is heard so, and back again when it is turned round. */
    static String shaped() throws Exception {
        final StringBuilder b = new StringBuilder();
        final short[] tone = new short[2 * RATE];
        for (int i = 0; i < tone.length; i++) tone[i] = (short) (16000 * Math.sin(i * 2 * Math.PI * 500 / RATE));
        final AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, tone.length * 2, AudioTrack.MODE_STATIC);
        t.write(tone, 0, tone.length);
        final VolumeShaper s = t.createVolumeShaper(new VolumeShaper.Configuration.Builder().setInterpolatorType(VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR)
            .setCurve(new float[] { 0, 1 }, new float[] { 1, 0 }).setDuration(300).build());
        b.append(s.getVolume()).append(' ');
        t.play();
        b.append(s.getVolume()).append(loud(t.getAudioSessionId(), 200) > 120 ? " heard " : " not heard ");
        s.apply(VolumeShaper.Operation.PLAY);
        Thread.sleep(150);
        final float half = s.getVolume();
        b.append(half > 0.1f && half < 0.8f ? "going down " : "at " + half + " ");
        Thread.sleep(400);
        b.append(s.getVolume()).append(loud(t.getAudioSessionId(), 150) < 40 ? " silent " : " heard ");
        s.apply(VolumeShaper.Operation.REVERSE);
        Thread.sleep(500);
        b.append(s.getVolume()).append(loud(t.getAudioSessionId(), 150) > 80 ? " heard" : " not heard");
        s.close();
        t.release();
        return b.toString();
    }

    /** Who plays and who records now, as AudioManager tells it: a track while it plays, a record while it records, with what they are for. */
    static String now(Context c) throws Exception {
        final AudioManager m = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        final StringBuilder b = new StringBuilder();
        final int before = m.getActivePlaybackConfigurations().size();
        final AudioTrack t = new AudioTrack.Builder().setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()).build();
        b.append(t.getChannelCount()).append(' ').append(t.getAudioAttributes().getUsage()).append(' ').append(m.getActivePlaybackConfigurations().size() - before).append(' ');
        t.play();
        t.write(new short[RATE], 0, RATE, AudioTrack.WRITE_NON_BLOCKING);
        final java.util.List<android.media.AudioPlaybackConfiguration> now = m.getActivePlaybackConfigurations();
        b.append(now.size() - before).append(' ').append(now.isEmpty() ? "none" : String.valueOf(now.get(now.size() - 1).getAudioAttributes().getUsage())).append(' ').append(m.isMusicActive()).append(' ');
        t.pause();
        b.append(m.getActivePlaybackConfigurations().size() - before).append(' ');
        t.release();
        final AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 6400);
        b.append(m.getActiveRecordingConfigurations().size()).append(' ');
        r.startRecording();
        final java.util.List<android.media.AudioRecordingConfiguration> records = m.getActiveRecordingConfigurations();
        b.append(records.size()).append(' ').append(records.isEmpty() ? "none" : records.get(0).getClientAudioSource() + " " + (records.get(0).getClientAudioSessionId() == r.getAudioSessionId())
            + " " + records.get(0).getClientFormat().getSampleRate()).append(' ');
        r.stop();
        r.release();
        return b.append(m.getActiveRecordingConfigurations().size()).toString();
    }

    /** Two sounds of a pool that plays two at once: a third that matters less is not played, one that matters more takes the place of the least; autoResume leaves what the app paused. */
    static String pool(Context c) throws Exception {
        final StringBuilder b = new StringBuilder();
        final android.media.SoundPool pool = new android.media.SoundPool.Builder().setMaxStreams(2).build();
        final int id = pool.load(c.getAssets().openFd("tone.ogg"), 1);
        int first = 0;
        for (int i = 0; i < 200 && first == 0; i++) { first = pool.play(id, 1, 1, 5, -1, 1); if (first == 0) Thread.sleep(10); }
        final int second = pool.play(id, 1, 1, 3, -1, 1), less = pool.play(id, 1, 1, 1, -1, 1), more = pool.play(id, 1, 1, 9, -1, 1);
        b.append(first > 0).append(second > 0).append(less > 0).append(more > 0).append(' ');
        pool.release();
        return b.append(pool.play(id, 1, 1, 1, 0, 1)).toString();
    }
}

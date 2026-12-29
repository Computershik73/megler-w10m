package megler;

/**
 * Megler's mixer (core/src/drivers/mg_java_audio.c): streams the app writes PCM into (AudioTrack, MediaPlayer), decoded samples played by id
 * (SoundPool), and decoders for compressed files (Ogg Vorbis, MP3, AAC, WAV...).
 */
public final class Audio {
    private Audio() {}
    public static int trackOpen(int rate, int channels) { return trackOpen(rate, channels, mask(channels)); }
    /** What so many channels are where nothing says it: AudioFormat.CHANNEL_OUT_* of stereo with a centre, quad, 5.0, 5.1, 6.1 and 7.1. */
    private static int mask(int channels) {
        switch (channels) {
            case 3: return 0x1C;
            case 4: return 0xCC;
            case 5: return 0xDC;
            case 6: return 0xFC;
            case 7: return 0x4FC;
            case 8: return 0x18FC;
            default: return 0;
        }
    }
    /** With what its channels are (AudioFormat.CHANNEL_OUT_*), where it has more than two: they are heard in two. */
    public static native int trackOpen(int rate, int channels, int mask);
    /** The frames the track holds written ahead at most (AudioTrack's buffer size); how many it holds. */
    public static native int trackBuffer(int id, int frames);
    /** How many frames the track is to have before it is heard, played from its beginning (AudioTrack's start threshold); at the latest a fifth of a second after the first of them. */
    public static native void trackFirst(int id, int frames);
    public static native int trackWrite(int id, short[] data, int off, int n, boolean blocking);
    public static native int trackWriteBytes(int id, byte[] data, int off, int n, int encoding, boolean blocking);
    public static native int trackWriteFloat(int id, float[] data, int off, int n, boolean blocking);
    public static native void trackPlay(int id, boolean play);
    public static native void trackFlush(int id);
    /** One that plays is heard to the end of what was written, and then rests; one paused drops it (AudioTrack.stop). Its position at that end. */
    public static native long trackStop(int id);
    /** Its frames `rate` to the second, `speed` times as fast and `pitch` times as high (AudioTrack's playback rate and PlaybackParams). */
    public static native boolean trackSpeed(int id, int rate, float speed, float pitch);
    public static native void trackVolume(int id, float l, float r);
    /** Android's stream (AudioManager.STREAM_*) a track or a sound plays in, and a stream's volume as a gain for every voice of it. */
    public static native void trackStream(int id, int stream);
    public static native void voiceStream(int v, int stream);
    public static native void streamGain(int stream, float gain);
    /** The audio session a track is of (AudioTrack's, MediaPlayer's). */
    public static native void trackSession(int id, int session);
    /**
     * What a session's effects make of its sound (megler.SoundEffects), 0: of all that is heard. Thirteen numbers: how much louder each of an equalizer's five
     * bands is, in dB; the bass, 0 to 1; the width, 0 to 1; the whole, in dB; a room's sound, how much of it, how long it takes to fade, in seconds, its high notes of
     * that, how much later it begins, in seconds, and how loud its high notes are, 0 to 1. False: too many sessions have effects.
     */
    public static native boolean sessionEffects(int session, float[] all);
    /** A session listened to from now on, or no more (android.media.audiofx.Visualizer); and the last samples of it, left and right together, -1 to 1: false, silence. */
    public static native boolean capture(int session, boolean on);
    public static native boolean captured(int session, float[] mono);
    public static native long trackPosition(int id);
    /** How many of them have been heard by now: the mixer's go through the shell's output and the device first. */
    public static native long trackHeard(int id);
    /** How often it had nothing to give while it played. */
    public static native int trackDry(int id);
    /** Whether something of the app's plays in that stream (AudioManager.STREAM_*) now, its native players' sound too. */
    public static native boolean streamSounds(int stream);
    /** How long after it is mixed the app's sound is heard, in ms; 0 while that is not known. */
    public static native int outputDelay();
    public static native int trackPending(int id);
    public static native void trackClose(int id);
    public static native int soundLoad(byte[] data);
    public static native int soundLoadFd(int fd, long offset, long length);
    public static native void soundUnload(int id);
    public static native int soundDuration(int id);
    public static native int soundPlay(int id, float l, float r, int loops, float rate);
    public static native void voiceStop(int v);
    /** Whether it has something to be heard still, paused or not. */
    public static native boolean voicePlaying(int v);
    public static native void voicePause(int v, boolean pause);
    public static native void voiceVolume(int v, float l, float r);
    public static native void voiceRate(int v, float rate);
    public static native void voiceLoop(int v, int loops);
    public static native void pauseAll(boolean pause);
    public static native long decOpen(byte[] data);
    public static native long decOpenFd(int fd, long offset, long length);
    public static native void decInfo(long dec, int[] out);               // rate, channels, duration ms
    public static native int decRead(long dec, short[] buf);
    public static native void decSeek(long dec, int ms);
    public static native void decClose(long dec);
    /** Next RGBA video frame converted to the bitmap; 1 frame, 0 EOS, -1 error. */
    public static native int decVideo(long dec, android.graphics.Bitmap bitmap, long[] ptsUs);

    private static java.lang.reflect.Field sDescriptor;
    /** A FileDescriptor's number. */
    public static int fdOf(java.io.FileDescriptor fd) {
        try { if (sDescriptor == null) { sDescriptor = java.io.FileDescriptor.class.getDeclaredField("descriptor"); sDescriptor.setAccessible(true); } return sDescriptor.getInt(fd); }
        catch (Exception e) { return -1; }
    }
    public static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(Math.max(4096, in.available()));
        byte[] b = new byte[65536]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        return o.toByteArray();
    }
    /** The bytes of a resource, a file, an asset fd or a content Uri. */
    public static byte[] bytesOf(android.content.Context c, android.net.Uri u) throws java.io.IOException {
        try (java.io.InputStream in = c.getContentResolver().openInputStream(u)) { return readAll(in); }
    }
}

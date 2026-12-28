package android.media;

import java.nio.ByteBuffer;

/**
 * PCM playback through Megler's mixer. Streaming tracks block on write while the mixer's ring is full (as Android's do); static tracks
 * keep what was written and play it from a thread of their own, looping when asked.
 */
public class AudioTrack implements AudioRouting, VolumeAutomation {
    public static final int PLAYSTATE_STOPPED = 1, PLAYSTATE_PAUSED = 2, PLAYSTATE_PLAYING = 3;
    public static final int MODE_STATIC = 0, MODE_STREAM = 1;
    public static final int STATE_UNINITIALIZED = 0, STATE_INITIALIZED = 1, STATE_NO_STATIC_DATA = 2;
    public static final int SUCCESS = 0, ERROR = -1, ERROR_BAD_VALUE = -2, ERROR_INVALID_OPERATION = -3, ERROR_DEAD_OBJECT = -6;
    public static final int WRITE_BLOCKING = 0, WRITE_NON_BLOCKING = 1;
    public static final int PERFORMANCE_MODE_NONE = 0, PERFORMANCE_MODE_LOW_LATENCY = 1, PERFORMANCE_MODE_POWER_SAVING = 2;
    public static final int ENCAPSULATION_MODE_NONE = 0;
    public interface OnPlaybackPositionUpdateListener { void onMarkerReached(AudioTrack t); void onPeriodicNotification(AudioTrack t); }
    public interface OnRoutingChangedListener extends AudioRouting.OnRoutingChangedListener {
        void onRoutingChanged(AudioTrack track);
        @Override default void onRoutingChanged(AudioRouting router) { if (router instanceof AudioTrack) onRoutingChanged((AudioTrack) router); }
    }
    public static abstract class StreamEventCallback { public void onTearDown(AudioTrack t) {} public void onPresentationEnded(AudioTrack t) {} public void onDataRequest(AudioTrack t, int sizeInFrames) {} }
    private final int mRate, mChannels, mEncoding, mMode, mBufferBytes, mSession;
    private int mHeldFrames; /* the most that is written ahead */
    private int mId = -1, mState, mPlayState = PLAYSTATE_STOPPED, mLoopCount, mMarker, mPeriod;
    private float mVolume = 1, mL = 1, mR = 1;
    /* Android's stream it plays in, whose volume the mixer applies to it (AudioManager: the phone's volumes). */
    private int mStream = AudioManager.STREAM_MUSIC;
    private void meglerStream() {
        if (mId < 0) return;
        megler.Audio.trackStream(mId, mStream);
        megler.Audio.trackSession(mId, mSession);
        AudioManager.meglerSounding();
    }
    private byte[] mStatic; private int mStaticLen;
    private Thread mStaticThread;
    private long mBase;
    private OnPlaybackPositionUpdateListener mPosListener;
    private android.os.Handler mPosHandler;
    @Deprecated public AudioTrack(int streamType, int sampleRate, int channelConfig, int audioFormat, int bufferSizeInBytes, int mode) { this(streamType, sampleRate, channelConfig, audioFormat, bufferSizeInBytes, mode, 0); }
    @Deprecated public AudioTrack(int streamType, int sampleRate, int channelConfig, int audioFormat, int bufferSizeInBytes, int mode, int sessionId) {
        mRate = sampleRate > 0 ? sampleRate : 44100;
        mChannels = AudioFormat.channelCount(channelConfig);
        mEncoding = audioFormat == AudioFormat.ENCODING_DEFAULT ? AudioFormat.ENCODING_PCM_16BIT : audioFormat;
        mMode = mode; mBufferBytes = bufferSizeInBytes; mSession = sessionId > 0 ? sessionId : AudioManager.meglerNewSession(); mStream = streamType;
        if (mode == MODE_STREAM) {
            mId = megler.Audio.trackOpen(mRate, mChannels);
            meglerStream();
            mState = mId >= 0 ? STATE_INITIALIZED : STATE_UNINITIALIZED;
            // As much written ahead as the app asked for, a tenth of a second at least (the track's own until now).
            if (mId >= 0) mHeldFrames = megler.Audio.trackBuffer(mId, Math.max(mRate / 10, bufferSizeInBytes / Math.max(1, frameBytes())));
        }
        else { mStatic = new byte[Math.max(0, bufferSizeInBytes)]; mState = STATE_NO_STATIC_DATA; }
    }
    public AudioTrack(AudioAttributes attributes, AudioFormat format, int bufferSizeInBytes, int mode, int sessionId) {
        this(AudioManager.meglerStreamOf(attributes), format.getSampleRate() > 0 ? format.getSampleRate() : 44100, format.getChannelMask(), format.getEncoding(), bufferSizeInBytes, mode, sessionId);
    }
    public static class Builder {
        private AudioAttributes a; private AudioFormat f = new AudioFormat.Builder().build(); private int size = 8192, mode = MODE_STREAM, session;
        public Builder() {}
        public Builder setAudioAttributes(AudioAttributes x) { a = x; return this; }
        public Builder setAudioFormat(AudioFormat x) { f = x; return this; }
        public Builder setBufferSizeInBytes(int x) { size = x; return this; }
        public Builder setTransferMode(int x) { mode = x; return this; }
        public Builder setSessionId(int x) { session = x; return this; }
        public Builder setPerformanceMode(int x) { return this; }
        public Builder setOffloadedPlayback(boolean b) { return this; }
        public Builder setEncapsulationMode(int m) { return this; }
        public Builder setContext(android.content.Context c) { return this; }
        public AudioTrack build() { return new AudioTrack(a, f, size, mode, session); }
        // ---- generated by tools/compat/fillmembers.py (Builder): the platform's members this class does not write (signatures only)
        public android.media.AudioTrack.Builder setCallRedirectionMode(int p0) { return this; }
        public android.media.AudioTrack.Builder setTunerConfiguration(android.media.AudioTrack.TunerConfiguration p0) { return this; }
        // ---- end of generated members (Builder)
    }
    public static int getMinBufferSize(int sampleRate, int channelConfig, int audioFormat) {
        if (sampleRate < 4000 || sampleRate > 192000) return ERROR_BAD_VALUE;
        return Math.max(1024, sampleRate / 20) * AudioFormat.channelCount(channelConfig) * AudioFormat.bytesPerSample(audioFormat == AudioFormat.ENCODING_DEFAULT ? AudioFormat.ENCODING_PCM_16BIT : audioFormat);
    }
    public static float getMinVolume() { return 0f; }
    public static float getMaxVolume() { return 1f; }
    public static int getNativeOutputSampleRate(int streamType) { return 44100; }
    public int getSampleRate() { return mRate; }
    /*
     * How fast it is played: the rate its frames go by at (setPlaybackRate: faster is higher too), and PlaybackParams' speed and pitch,
     * each apart from the other (the mixer's: ndk/mg_audio_stretch.c). The head counts the track's own frames at any of them. (All of it did
     * nothing until 2026-12-26: a message played at one and a half went on at its own speed.)
     */
    private int mPlaybackRate;
    private float mSpeed = 1, mPitch = 1;
    private boolean applySpeed() { return mId < 0 || megler.Audio.trackSpeed(mId, getPlaybackRate(), mSpeed, mPitch); }
    public int getPlaybackRate() { return mPlaybackRate > 0 ? mPlaybackRate : mRate; }
    public int setPlaybackRate(int r) {
        if (mState != STATE_INITIALIZED) return ERROR_INVALID_OPERATION;
        if (r <= 0) return ERROR_BAD_VALUE;
        mPlaybackRate = r;
        applySpeed();
        return SUCCESS;
    }
    public PlaybackParams getPlaybackParams() { return new PlaybackParams().setSpeed(mSpeed).setPitch(mPitch); }
    public void setPlaybackParams(PlaybackParams p) {
        if (p == null) throw new IllegalArgumentException("params is null");
        final float speed = p.getSpeed(), pitch = p.getPitch();
        // (What Android's mixer can: AUDIO_TIMESTRETCH_SPEED_MIN to _MAX, and its pitches.)
        if (!(speed >= 0.01f && speed <= 20f) || !(pitch >= 0.25f && pitch <= 4f)) throw new IllegalArgumentException("speed " + speed + ", pitch " + pitch);
        if (mState == STATE_UNINITIALIZED) throw new IllegalStateException("AudioTrack is uninitialized");
        mSpeed = speed; mPitch = pitch;
        applySpeed();
    }
    public int getAudioFormat() { return mEncoding; }
    public AudioFormat getFormat() { return new AudioFormat.Builder().setEncoding(mEncoding).setSampleRate(mRate).setChannelMask(mChannels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO).build(); }
    public int getStreamType() { return AudioManager.STREAM_MUSIC; }
    public int getChannelConfiguration() { return mChannels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO; }
    public int getChannelCount() { return mChannels; }
    public int getState() { return mState; }
    public int getPlayState() { return mPlayState; }
    public int getBufferSizeInFrames() { return Math.max(1, mBufferBytes / frameBytes()); }
    public int setBufferSizeInFrames(int f) { return getBufferSizeInFrames(); }
    public int getBufferCapacityInFrames() { return getBufferSizeInFrames(); }
    public int getUnderrunCount() { return 0; }
    public int getPerformanceMode() { return PERFORMANCE_MODE_NONE; }
    public int getAudioSessionId() { return mSession; }
    public boolean isOffloadedPlayback() { return false; }
    public int getNotificationMarkerPosition() { return mMarker; }
    public int getPositionNotificationPeriod() { return mPeriod; }
    public int setNotificationMarkerPosition(int m) {
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        mMarker = m; mMarkerReached = false; positionWatch(); return SUCCESS;
    }
    public int setPositionNotificationPeriod(int p) {
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        mPeriod = p; mNextPeriod = getPlaybackHeadPosition() + (long) p; positionWatch(); return SUCCESS;
    }
    public void setPlaybackPositionUpdateListener(OnPlaybackPositionUpdateListener l) { setPlaybackPositionUpdateListener(l, null); }
    public void setPlaybackPositionUpdateListener(OnPlaybackPositionUpdateListener l, android.os.Handler h) { mPosListener = l; mPosHandler = h; mPosWatch = null; positionWatch(); }
    /*
     * The marker and the periodic notifications, as Android's track tells them: onMarkerReached once when the head passes the
     * marker (again after a new marker is set), onPeriodicNotification each time it moves on by the period -- on the
     * listener's handler, or on the looper of the thread that made the track (the main thread's when it had none). They were
     * kept and never told: Marmalade's games, whose sound effects are written as the notifications come, were silent (Shadow
     * Fight 2, Vector; reports #23 #32). The head is looked at while the track plays, a few times in each period.
     */
    private final android.os.Looper mInitLooper = android.os.Looper.myLooper() != null ? android.os.Looper.myLooper() : android.os.Looper.getMainLooper();
    private volatile boolean mMarkerReached;
    private volatile long mNextPeriod;
    private android.os.Handler mPosWatch;
    private boolean mWatching;
    private final Runnable mPosCheck = new Runnable() { public void run() { positionCheck(); } };
    private synchronized void positionWatch() {
        if (mPosListener == null || mPlayState != PLAYSTATE_PLAYING || mWatching) return;
        if (mPosWatch == null) mPosWatch = new android.os.Handler(mPosHandler != null ? mPosHandler.getLooper() : mInitLooper);
        mWatching = true;
        mPosWatch.post(mPosCheck);
    }
    private void positionCheck() {
        OnPlaybackPositionUpdateListener l = mPosListener;
        android.os.Handler h;
        synchronized (this) {
            h = mPosWatch;
            if (l == null || mPlayState != PLAYSTATE_PLAYING || mState == STATE_UNINITIALIZED || h == null) { mWatching = false; return; }
        }
        long pos = getPlaybackHeadPosition() & 0xFFFFFFFFL;
        if (mMarker > 0 && !mMarkerReached && pos >= mMarker) { mMarkerReached = true; l.onMarkerReached(this); }
        int period = mPeriod;
        if (period > 0) {
            for (int n = 0; n < 16 && pos >= mNextPeriod; n++) { mNextPeriod += period; l.onPeriodicNotification(this); }
            if (pos >= mNextPeriod) mNextPeriod = pos + period;
        }
        long ms = period > 0 ? Math.max(5, Math.min(20, period * 1000L / Math.max(1, mRate) / 2)) : 10;
        h.postDelayed(mPosCheck, ms);
    }
    private int frameBytes() { return mChannels * AudioFormat.bytesPerSample(mEncoding); }
    private static final boolean TRACE = System.getenv("TL_MEDIA_TRACE") != null;
    private long mTraceAt; private long mWritten;
    public int getPlaybackHeadPosition() {
        // (0 once stopped, though the last of it is still heard; and while it is, of what was started after it.)
        int p = mId >= 0 && mPlayState != PLAYSTATE_STOPPED ? (int) Math.max(0, megler.Audio.trackPosition(mId) - mBase) : 0;
        if (TRACE && System.currentTimeMillis() - mTraceAt > 1000) { mTraceAt = System.currentTimeMillis(); android.util.Log.d("AudioTrack", "track " + mId + " (" + mRate + " Hz, encoding " + mEncoding + ", " + (mPlayState == PLAYSTATE_PLAYING ? "playing" : "paused") + ") at frame " + p + ", " + mWritten + " bytes written, pending " + (mId >= 0 ? megler.Audio.trackPending(mId) : -1)); }
        return p;
    }
    /**
     * The frame that is heard now, behind the head by what waits after the mixer; none while nothing has been heard yet, nor once
     * stopped, as on Android. (It was the head's, and a film's pictures were ahead of their sound by the output's delay: ExoPlayer keeps
     * them to this.)
     */
    public boolean getTimestamp(AudioTimestamp ts) {
        if (mId < 0 || mPlayState == PLAYSTATE_STOPPED) return false;
        final long heard = megler.Audio.trackHeard(mId) - mBase;
        if (heard <= 0) return false;
        ts.framePosition = heard;
        ts.nanoTime = System.nanoTime();
        return true;
    }
    public int setLoopPoints(int start, int end, int loopCount) { mLoopCount = loopCount; return SUCCESS; }
    public int reloadStaticData() { return SUCCESS; }
    public int setStereoVolume(float l, float r) { mL = l; mR = r; applyVolume(); return SUCCESS; }
    public int setVolume(float v) { mVolume = v; applyVolume(); return SUCCESS; }
    private void applyVolume() { if (mId >= 0) megler.Audio.trackVolume(mId, Math.max(0, Math.min(1, mVolume * mL)), Math.max(0, Math.min(1, mVolume * mR))); }
    /** The reverb of that number (AudioEffect.getId) is heard of this track, as much as it is sent; 0: none. */
    public int attachAuxEffect(int id) { megler.SoundEffects.attach(mSession, id); return SUCCESS; }
    public int setAuxEffectSendLevel(float l) { megler.SoundEffects.send(mSession, l); return SUCCESS; }
    public int setPresentation(AudioPresentation p) { return SUCCESS; }
    /*
     * A streaming track's changes of state said in the log (MeglerMedia): played, paused, stopped -- with the frames written and
     * played so far. Its making and its release the core says ("audio: a Java track"). A player that stops at a swipe (TikTok
     * Lite, 0.1.0.916) shows there which track was paused and whether the next one ever played. At most 2000 lines a run.
     */
    private static final java.util.concurrent.atomic.AtomicInteger sMeglerSaid = new java.util.concurrent.atomic.AtomicInteger();
    private void meglerSay(String what) {
        if (mMode != MODE_STREAM || sMeglerSaid.incrementAndGet() > 2000) return;
        android.util.Log.i("MeglerMedia", "audio track " + mId + " (" + mRate + " Hz, " + mChannels + " channels): " + what + ", at frame "
            + (mId >= 0 ? getPlaybackHeadPosition() : 0) + "; on " + Thread.currentThread().getName());
    }
    public void play() {
        if (mState == STATE_UNINITIALIZED) throw new IllegalStateException("play() called on uninitialized AudioTrack.");
        if (mPlayState != PLAYSTATE_PLAYING) meglerSay(mPlayState == PLAYSTATE_PAUSED ? "played again" : "played");
        // (Counted from here where it had been stopped: from the end of what is heard still of the time before.)
        if (mPlayState == PLAYSTATE_STOPPED && mStopped && mId >= 0) { mBase = Math.max(mBase, mStoppedAt); mStopped = false; }
        mPlayState = PLAYSTATE_PLAYING;
        if (mMode == MODE_STATIC) startStatic();
        else megler.Audio.trackPlay(mId, true);
        positionWatch();
    }
    public void pause() { if (mPlayState == PLAYSTATE_PLAYING) { mPlayState = PLAYSTATE_PAUSED; if (mId >= 0) megler.Audio.trackPlay(mId, false); meglerSay("paused"); } }
    /*
     * A streaming track is heard to the end of what was written, as Android's is ("audio will stop playing after the last buffer that was
     * written has been played"); one that is paused drops it, and a static one stops at once. An app writes the last of a sound and
     * stops the track straight away -- ExoPlayer at the end of a song or a message --, and what the track still held, up to three
     * quarters of a second, was dropped until 2026-12-26: every one of them ended early.
     */
    private boolean mStopped;
    private long mStoppedAt;
    public void stop() {
        if (mState == STATE_UNINITIALIZED) throw new IllegalStateException("stop() called on uninitialized AudioTrack.");
        final int was = mPlayState;
        if (was != PLAYSTATE_STOPPED) meglerSay("stopped");
        mPlayState = PLAYSTATE_STOPPED;
        if (mStaticThread != null) { mStaticThread.interrupt(); mStaticThread = null; }
        if (mId >= 0 && (mMode == MODE_STATIC || was != PLAYSTATE_STOPPED)) {
            if (mMode == MODE_STATIC) { megler.Audio.trackFlush(mId); megler.Audio.trackPlay(mId, false); mStoppedAt = megler.Audio.trackPosition(mId); }
            else mStoppedAt = megler.Audio.trackStop(mId);
            mStopped = true;
        }
        mMarkerReached = false;
        mNextPeriod = mPeriod;
    }
    /* (Nothing while it plays, as Android's; and the head is at 0 after it.) */
    public void flush() {
        if (mId < 0 || mMode != MODE_STREAM || mPlayState == PLAYSTATE_PLAYING) return;
        megler.Audio.trackFlush(mId);
        mBase = mStoppedAt = megler.Audio.trackPosition(mId);
    }
    public void release() { stop0(); if (mId >= 0) { megler.Audio.trackClose(mId); mId = -1; } mState = STATE_UNINITIALIZED; }
    private void stop0() { try { if (mState != STATE_UNINITIALIZED) stop(); } catch (IllegalStateException e) {} }
    @Override protected void finalize() throws Throwable { try { release(); } finally { super.finalize(); } }
    private void startStatic() {
        if (mStaticThread != null) return;
        if (mId < 0) { mId = megler.Audio.trackOpen(mRate, mChannels); meglerStream(); applyVolume(); if (mPlaybackRate > 0 || mSpeed != 1 || mPitch != 1) applySpeed(); }
        megler.Audio.trackPlay(mId, true);
        final byte[] data = mStatic; final int len = mStaticLen; final int loops = mLoopCount;
        mStaticThread = new Thread(() -> {
            int left = loops;
            do {
                int off = 0;
                while (off < len && !Thread.currentThread().isInterrupted()) {
                    int w = megler.Audio.trackWriteBytes(mId, data, off, len - off, mEncoding, true);
                    if (w > 0) { off += w; continue; }
                    // (A blocking write returns at once while the track is paused, as Android's does: a static track's own
                    // thread waits here for the play instead, its sound going on from where it was.)
                    if (w < 0 || mPlayState != PLAYSTATE_PAUSED) break;
                    try { Thread.sleep(10); } catch (InterruptedException e) { return; }
                }
                if (left > 0) left--;
            } while ((left != 0) && !Thread.currentThread().isInterrupted());
        }, "AudioTrack static");
        mStaticThread.setDaemon(true);
        mStaticThread.start();
    }
    private int writeStatic(byte[] b, int off, int n) {
        if (mStatic.length < mStaticLen + n) mStatic = java.util.Arrays.copyOf(mStatic, mStaticLen + n);
        System.arraycopy(b, off, mStatic, mStaticLen, n);
        mStaticLen += n;
        mState = STATE_INITIALIZED;
        return n;
    }
    public int write(byte[] data, int off, int size) { return write(data, off, size, WRITE_BLOCKING); }
    public int write(byte[] data, int off, int size, int mode) {
        if (mState == STATE_UNINITIALIZED || mEncoding == AudioFormat.ENCODING_PCM_FLOAT) return ERROR_INVALID_OPERATION;
        if (data == null || off < 0 || size < 0 || off + size > data.length) return ERROR_BAD_VALUE;
        if (mMode == MODE_STATIC) return writeStatic(data, off, size);
        return megler.Audio.trackWriteBytes(mId, data, off, size, mEncoding, mode == WRITE_BLOCKING);
    }
    public int write(short[] data, int off, int size) { return write(data, off, size, WRITE_BLOCKING); }
    public int write(short[] data, int off, int size, int mode) {
        if (mState == STATE_UNINITIALIZED || mEncoding != AudioFormat.ENCODING_PCM_16BIT) return ERROR_INVALID_OPERATION;
        if (data == null || off < 0 || size < 0 || off + size > data.length) return ERROR_BAD_VALUE;
        if (mMode == MODE_STATIC) { byte[] b = new byte[size * 2]; for (int i = 0; i < size; i++) { b[2 * i] = (byte) data[off + i]; b[2 * i + 1] = (byte) (data[off + i] >> 8); } return writeStatic(b, 0, b.length) / 2; }
        return megler.Audio.trackWrite(mId, data, off, size, mode == WRITE_BLOCKING);
    }
    public int write(float[] data, int off, int size, int mode) {
        if (mState == STATE_UNINITIALIZED || mEncoding != AudioFormat.ENCODING_PCM_FLOAT) return ERROR_INVALID_OPERATION;
        if (data == null || off < 0 || size < 0 || off + size > data.length) return ERROR_BAD_VALUE;
        return megler.Audio.trackWriteFloat(mId, data, off, size, mode == WRITE_BLOCKING);
    }
    /*
     * A ByteBuffer's bytes go through an array of the writing thread's own, kept for its next write: one made at every write
     * was most of what ExoPlayer's playback thread made (VK's music, a third of the app's garbage while it played), and a
     * thread that makes something waits while the collector sweeps with the heap locked.
     */
    private static final int SCRATCH_MAX = 1 << 20;
    private static final ThreadLocal<byte[]> sBytes = new ThreadLocal<>();
    private static final ThreadLocal<float[]> sFloats = new ThreadLocal<>();
    private static byte[] bytesOf(int n) {
        byte[] b = sBytes.get();
        if (b != null && b.length >= n) return b;
        b = new byte[Math.max(n, 16384)];
        if (b.length <= SCRATCH_MAX) sBytes.set(b);
        return b;
    }
    private static float[] floatsOf(int n) {
        float[] f = sFloats.get();
        if (f != null && f.length >= n) return f;
        f = new float[Math.max(n, 4096)];
        if (f.length * 4 <= SCRATCH_MAX) sFloats.set(f);
        return f;
    }
    public int write(ByteBuffer data, int size, int mode) {
        if (data == null || size < 0 || size > data.remaining()) return ERROR_BAD_VALUE;
        int pos = data.position();
        if (TRACE) mWritten += size;
        if (mEncoding == AudioFormat.ENCODING_PCM_FLOAT) {          /* float PCM comes as bytes in a ByteBuffer too (ExoPlayer's float output) */
            int n = size / 4;
            float[] f = floatsOf(n);
            data.duplicate().order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer().get(f, 0, n);
            int w = write(f, 0, n, mode);
            data.position(pos + Math.max(0, w) * 4);
            return w < 0 ? w : w * 4;
        }
        byte[] b;
        int off;
        if (data.hasArray()) { b = data.array(); off = data.arrayOffset() + pos; }
        else { b = bytesOf(size); off = 0; data.duplicate().get(b, 0, size); }
        int w = write(b, off, size, mode);
        data.position(pos + Math.max(0, w));
        return w;
    }
    public int write(ByteBuffer data, int size, int mode, long ts) { return write(data, size, mode); }
    public AudioDeviceInfo getRoutedDevice() { return megler.AudioOutput.current(); }
    public boolean setPreferredDevice(AudioDeviceInfo d) { return true; }
    public AudioDeviceInfo getPreferredDevice() { return null; }
    public void addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener l, android.os.Handler h) {}
    public void removeOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener l) {}
    // Android 6's own, which Android 7's took the place of.
    public void addOnRoutingChangedListener(OnRoutingChangedListener l, android.os.Handler h) { addOnRoutingChangedListener((AudioRouting.OnRoutingChangedListener) l, h); }
    public void removeOnRoutingChangedListener(OnRoutingChangedListener l) { removeOnRoutingChangedListener((AudioRouting.OnRoutingChangedListener) l); }
    public void registerStreamEventCallback(java.util.concurrent.Executor e, StreamEventCallback cb) {}
    public void unregisterStreamEventCallback(StreamEventCallback cb) {}
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final int DUAL_MONO_MODE_LL = 2;
    public static final int DUAL_MONO_MODE_LR = 1;
    public static final int DUAL_MONO_MODE_OFF = 0;
    public static final int DUAL_MONO_MODE_RR = 3;
    public static final int ENCAPSULATION_METADATA_TYPE_DVB_AD_DESCRIPTOR = 2;
    public static final int ENCAPSULATION_METADATA_TYPE_FRAMEWORK_TUNER = 1;
    public static final int ENCAPSULATION_METADATA_TYPE_NONE = 0;
    public static final int ENCAPSULATION_METADATA_TYPE_SUPPLEMENTARY_AUDIO_PLACEMENT = 3;
    public static final int ENCAPSULATION_MODE_ELEMENTARY_STREAM = 1;
    public static final int ENCAPSULATION_MODE_HANDLE = 2;
    public static final int ERROR_WOULD_BLOCK = -7;
    public static final int SUPPLEMENTARY_AUDIO_PLACEMENT_LEFT = 1;
    public static final int SUPPLEMENTARY_AUDIO_PLACEMENT_NORMAL = 0;
    public static final int SUPPLEMENTARY_AUDIO_PLACEMENT_RIGHT = 2;
    protected long mNativeTrackInJavaObj;
    public static boolean isDirectPlaybackSupported(android.media.AudioFormat p0, android.media.AudioAttributes p1) { return false; }
    public void addOnCodecFormatChangedListener(java.util.concurrent.Executor p0, android.media.AudioTrack.OnCodecFormatChangedListener p1) {}
    public android.media.VolumeShaper createVolumeShaper(android.media.VolumeShaper.Configuration p0) { return null; }
    public android.media.AudioAttributes getAudioAttributes() { return null; }
    public float getAudioDescriptionMixLeveldB() { return (megler.Fill.get(meglerFill, "AudioDescriptionMixLeveldB") instanceof Float ? (Float) megler.Fill.get(meglerFill, "AudioDescriptionMixLeveldB") : 0f); }
    public int getDualMonoMode() { return (megler.Fill.get(meglerFill, "DualMonoMode") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "DualMonoMode") : 0); }
    /** How long what is written now is heard after, in ms, where the track is full: its buffer, and the output's delay after the mixer. */
    public int getLatency() {
        final int frames = mHeldFrames > 0 ? mHeldFrames : mMode == MODE_STREAM ? getBufferSizeInFrames() : 0;
        return (int) (frames * 1000L / Math.max(1, getPlaybackRate())) + megler.Audio.outputDelay();
    }
    public android.media.metrics.LogSessionId getLogSessionId() { Object v = megler.Fill.get(meglerFill, "LogSessionId"); return v != null ? (android.media.metrics.LogSessionId) v : android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE; }
    public android.os.PersistableBundle getMetrics() { return null; }
    protected int getNativeFrameCount() { return 0; }
    public int getOffloadDelay() { return 0; }
    public int getOffloadPadding() { return 0; }
    public java.util.List getRoutedDevices() { return new java.util.ArrayList(); }
    public int getStartThresholdInFrames() { return (megler.Fill.get(meglerFill, "StartThresholdInFrames") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "StartThresholdInFrames") : 0); }
    public int getTimestampWithStatus(android.media.AudioTimestamp p0) { return 0; }
    public void native_release() {}
    public void removeOnCodecFormatChangedListener(android.media.AudioTrack.OnCodecFormatChangedListener p0) {}
    public boolean setAudioDescriptionMixLeveldB(float p0) { return false; }
    public boolean setDualMonoMode(int p0) { return false; }
    public void setLogSessionId(android.media.metrics.LogSessionId p0) { meglerFill = megler.Fill.put(meglerFill, "LogSessionId", p0); }
    public void setOffloadDelayPadding(int p0, int p1) {}
    public void setOffloadEndOfStream() {}
    public int setPlaybackHeadPosition(int p0) { return 0; }
    public int setStartThresholdInFrames(int p0) { return 0; }
    protected void setState(int p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class MetricsConstants {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final java.lang.String ATTRIBUTES = "android.media.audiotrack.attributes";
        public static final java.lang.String CHANNELMASK = "android.media.audiorecord.channelmask";
        public static final java.lang.String CHANNEL_MASK = "android.media.audiotrack.channelMask";
        public static final java.lang.String CONTENTTYPE = "android.media.audiotrack.type";
        public static final java.lang.String ENCODING = "android.media.audiotrack.encoding";
        public static final java.lang.String FRAME_COUNT = "android.media.audiotrack.frameCount";
        public static final java.lang.String PORT_ID = "android.media.audiotrack.portId";
        public static final java.lang.String SAMPLERATE = "android.media.audiorecord.samplerate";
        public static final java.lang.String SAMPLE_RATE = "android.media.audiotrack.sampleRate";
        public static final java.lang.String STREAMTYPE = "android.media.audiotrack.streamtype";
        public static final java.lang.String USAGE = "android.media.audiotrack.usage";
        protected MetricsConstants() {}
    }
    public interface OnCodecFormatChangedListener {
        void onCodecFormatChanged(android.media.AudioTrack p0, android.media.AudioMetadataReadMap p1);
    }
    public static class TunerConfiguration {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static int CONTENT_ID_NONE;
        public TunerConfiguration(int p0, int p1) {}
        public int getContentId() { return (meglerProps.get("ContentId") instanceof Integer ? (Integer) meglerProps.get("ContentId") : 0); }
        public int getSyncId() { return (meglerProps.get("SyncId") instanceof Integer ? (Integer) meglerProps.get("SyncId") : 0); }
        TunerConfiguration() { this((int) 0, (int) 0); }
    }
    // ---- end of generated nested classes
}

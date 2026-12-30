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
    private final int mRate, mChannels, mEncoding, mMode, mBufferBytes, mSession, mMask;
    private final AudioAttributes mAttributes;
    private int mHeldFrames; /* the most that is written ahead */
    private int mId = -1, mState, mPlayState = PLAYSTATE_STOPPED, mMarker, mPeriod;
    private float mVolume = 1, mL = 1, mR = 1, mShaped = 1;
    /* What Android's audio service knows of it (megler.Sounding), and the shapes of its volume, once it has one. */
    private AudioPlaybackConfiguration mPlayer;
    private MeglerShapes mShapes;
    /* Android's stream it plays in, whose volume the mixer applies to it (AudioManager: the phone's volumes). */
    private int mStream = AudioManager.STREAM_MUSIC;
    private void meglerStream() {
        if (mId < 0) return;
        megler.Audio.trackStream(mId, mStream);
        megler.Audio.trackSession(mId, mSession);
        AudioManager.meglerSounding();
    }
    private long mBase;
    private OnPlaybackPositionUpdateListener mPosListener;
    private android.os.Handler mPosHandler;
    @Deprecated public AudioTrack(int streamType, int sampleRate, int channelConfig, int audioFormat, int bufferSizeInBytes, int mode) { this(streamType, sampleRate, channelConfig, audioFormat, bufferSizeInBytes, mode, AudioManager.AUDIO_SESSION_ID_GENERATE); }
    @Deprecated public AudioTrack(int streamType, int sampleRate, int channelConfig, int audioFormat, int bufferSizeInBytes, int mode, int sessionId) {
        this(new AudioAttributes.Builder().setLegacyStreamType(streamType).build(),
            new AudioFormat.Builder().setChannelMask(channelConfig).setEncoding(audioFormat).setSampleRate(sampleRate).build(), bufferSizeInBytes, mode, sessionId, streamType);
    }
    public AudioTrack(AudioAttributes attributes, AudioFormat format, int bufferSizeInBytes, int mode, int sessionId) {
        this(attributes, format, bufferSizeInBytes, mode, sessionId, AudioManager.USE_DEFAULT_STREAM_TYPE);
    }
    /* What is refused is what Android refuses (audioParamCheck, audioBuffSizeCheck). */
    private AudioTrack(AudioAttributes attributes, AudioFormat format, int bufferSizeInBytes, int mode, int sessionId, int stream) {
        if (attributes == null) throw new IllegalArgumentException("Illegal null AudioAttributes");
        if (format == null) throw new IllegalArgumentException("Illegal null AudioFormat");
        final int set = format.getPropertySetMask();
        final int index = (set & AudioFormat.AUDIO_FORMAT_HAS_PROPERTY_CHANNEL_INDEX_MASK) != 0 ? format.getChannelIndexMask() : 0;
        final int mask = (set & AudioFormat.AUDIO_FORMAT_HAS_PROPERTY_CHANNEL_MASK) != 0 ? format.getChannelMask() : index == 0 ? AudioFormat.CHANNEL_OUT_STEREO : 0;
        final int rate = format.getSampleRate();
        if ((rate < AudioFormat.SAMPLE_RATE_HZ_MIN || rate > AudioFormat.SAMPLE_RATE_HZ_MAX) && rate != AudioFormat.SAMPLE_RATE_UNSPECIFIED) throw new IllegalArgumentException(rate + "Hz is not a supported sample rate.");
        final int encoding = (set & AudioFormat.AUDIO_FORMAT_HAS_PROPERTY_ENCODING) == 0 || format.getEncoding() == AudioFormat.ENCODING_DEFAULT ? AudioFormat.ENCODING_PCM_16BIT : format.getEncoding();
        final int channels = channels(mask, encoding);
        if (channels < 0 && !(mask == 0 && index != 0)) throw new IllegalArgumentException("Unsupported channel mask configuration " + mask + " for encoding " + encoding);
        if (index != 0 && channels > 0 && channels != Integer.bitCount(index)) throw new IllegalArgumentException("Channel count must match");
        if (!AudioFormat.isPublicEncoding(encoding)) throw new IllegalArgumentException("Unsupported audio encoding.");
        if (mode != MODE_STREAM && mode != MODE_STATIC || mode != MODE_STREAM && !AudioFormat.isEncodingLinearPcm(encoding)) throw new IllegalArgumentException("Invalid mode.");
        mRate = rate > 0 ? rate : getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        mMask = mask;
        mChannels = channels > 0 ? channels : Integer.bitCount(index);
        mEncoding = encoding;
        mMode = mode;
        if (bufferSizeInBytes < 1 || bufferSizeInBytes % (AudioFormat.isEncodingLinearFrames(encoding) ? frameBytes() : 1) != 0) throw new IllegalArgumentException("Invalid audio buffer size.");
        if (sessionId < 0) throw new IllegalArgumentException("Invalid audio session ID: " + sessionId);
        mBufferBytes = bufferSizeInBytes;
        mAttributes = attributes;
        mSession = sessionId > 0 ? sessionId : AudioManager.meglerNewSession();
        mStream = stream == AudioManager.USE_DEFAULT_STREAM_TYPE ? AudioManager.meglerStreamOf(attributes) : stream;
        /* (Compressed sound goes to a receiver that decodes it; there is none here, as on a phone without one the track is not made.) */
        if (!AudioFormat.isEncodingLinearPcm(encoding)) return;
        /* (Nor is one of more than the audio service has for an app: a track's buffer is its memory, a static one's the whole of its sound.) */
        if (bufferSizeInBytes > 1 << 25) { android.util.Log.e("AudioTrack", "a buffer of " + bufferSizeInBytes + " bytes: this track is not initialized"); return; }
        if (mode == MODE_STREAM) {
            mId = megler.Audio.trackOpen(mRate, mChannels, mMask);
            meglerStream();
            mState = mId >= 0 ? STATE_INITIALIZED : STATE_UNINITIALIZED;
            // As much written ahead as the app asked for, a tenth of a second at least (the track's own until now).
            if (mId >= 0) mHeldFrames = megler.Audio.trackBuffer(mId, Math.max(mRate / 10, bufferSizeInBytes / frameBytes()));
            begins();
        } else {
            mStatic = new byte[bufferSizeInBytes];
            if (mEncoding == AudioFormat.ENCODING_PCM_8BIT) java.util.Arrays.fill(mStatic, (byte) 0x80);
            mState = STATE_NO_STATIC_DATA;
        }
        if (mState != STATE_UNINITIALIZED) mPlayer = megler.Sounding.player(AudioPlaybackConfiguration.PLAYER_TYPE_JAM_AUDIOTRACK, mSession, attributes);
    }
    /* How many channels a mask has; below 0: one that no output takes. */
    private static int channels(int mask, int encoding) {
        if (mask == AudioFormat.CHANNEL_OUT_DEFAULT || mask == AudioFormat.CHANNEL_OUT_MONO || mask == AudioFormat.CHANNEL_CONFIGURATION_MONO) return 1;
        if (mask == AudioFormat.CHANNEL_OUT_STEREO || mask == AudioFormat.CHANNEL_CONFIGURATION_STEREO) return 2;
        final int n = AudioFormat.channelCountFromOutChannelMask(mask);
        return mask == 0 || (mask & AudioFormat.CHANNEL_OUT_STEREO) != AudioFormat.CHANNEL_OUT_STEREO || n > (AudioFormat.isEncodingLinearFrames(encoding) ? 28 : 8) ? -1 : n;
    }
    public static class Builder {
        private AudioAttributes a; private AudioFormat f; private int size, mode = MODE_STREAM, session = AudioManager.AUDIO_SESSION_ID_GENERATE, performance = PERFORMANCE_MODE_NONE;
        public Builder() {}
        public Builder setAudioAttributes(AudioAttributes x) { if (x == null) throw new IllegalArgumentException("Illegal null AudioAttributes argument"); a = x; return this; }
        public Builder setAudioFormat(AudioFormat x) { if (x == null) throw new IllegalArgumentException("Illegal null AudioFormat argument"); f = x; return this; }
        public Builder setBufferSizeInBytes(int x) { if (x <= 0) throw new IllegalArgumentException("Invalid buffer size " + x); size = x; return this; }
        public Builder setTransferMode(int x) { if (x != MODE_STREAM && x != MODE_STATIC) throw new IllegalArgumentException("Invalid transfer mode " + x); mode = x; return this; }
        public Builder setSessionId(int x) { if (x != AudioManager.AUDIO_SESSION_ID_GENERATE && x < 1) throw new IllegalArgumentException("Invalid audio session ID " + x); session = x; return this; }
        public Builder setPerformanceMode(int x) {
            if (x != PERFORMANCE_MODE_NONE && x != PERFORMANCE_MODE_LOW_LATENCY && x != PERFORMANCE_MODE_POWER_SAVING) throw new IllegalArgumentException("Invalid performance mode " + x);
            performance = x;
            return this;
        }
        private boolean offload;
        public Builder setOffloadedPlayback(boolean b) { offload = b; return this; }
        public Builder setEncapsulationMode(int m) { return this; }
        public Builder setContext(android.content.Context c) { return this; }
        public AudioTrack build() {
            if (offload) throw new UnsupportedOperationException("Cannot create AudioTrack, offload format / attributes not supported");
            final AudioAttributes attributes = a != null ? a : new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
            final AudioFormat format = f != null ? f : new AudioFormat.Builder().setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_DEFAULT).build();
            final AudioTrack t;
            try {
                /* (No size asked for: the least there is.) */
                int bytes = size;
                if (bytes == 0 && mode == MODE_STREAM) bytes = AudioFormat.isEncodingLinearFrames(format.getEncoding()) ? Math.max(1, format.getFrameSizeInBytes()) : 1;
                t = new AudioTrack(attributes, format, bytes, mode, session);
            } catch (IllegalArgumentException e) { throw new UnsupportedOperationException(e.getMessage()); }
            if (t.mState == STATE_UNINITIALIZED) throw new UnsupportedOperationException("Cannot create AudioTrack");
            t.mPerformance = performance;
            return t;
        }
        // ---- generated by tools/compat/fillmembers.py (Builder): the platform's members this class does not write (signatures only)
        public android.media.AudioTrack.Builder setCallRedirectionMode(int p0) { return this; }
        public android.media.AudioTrack.Builder setTunerConfiguration(android.media.AudioTrack.TunerConfiguration p0) { return this; }
        // ---- end of generated members (Builder)
    }
    public static int getMinBufferSize(int sampleRate, int channelConfig, int audioFormat) {
        final int encoding = audioFormat == AudioFormat.ENCODING_DEFAULT ? AudioFormat.ENCODING_PCM_16BIT : audioFormat, channels = channelConfig == AudioFormat.CHANNEL_OUT_DEFAULT ? -1 : channels(channelConfig, encoding);
        if (channels < 0 || !AudioFormat.isPublicEncoding(encoding) || sampleRate < AudioFormat.SAMPLE_RATE_HZ_MIN || sampleRate > AudioFormat.SAMPLE_RATE_HZ_MAX) return ERROR_BAD_VALUE;
        if (!AudioFormat.isEncodingLinearPcm(encoding)) return Math.max(1024, sampleRate / 20) * 2;
        return Math.max(1024, forPlayer() ? sampleRate / 8 : sampleRate / 20) * channels * AudioFormat.getBytesPerSample(encoding);
    }
    /*
     * ExoPlayer and Media3 give their track four times the least, a quarter of a second at the least and three quarters at the most. Told 50 ms they took a quarter, and a thread
     * of theirs that came later than that on a busy phone was heard (issue #175: up to 155 ms late in runs that were well otherwise); told an eighth of a second they take half a
     * one. Android's own answer grows with its output's delay, which is 80 ms and more here (Audio.outputDelay). A game asks the same question and takes the least for its own:
     * it is told 50 ms as before.
     */
    private static boolean forPlayer() { return Thread.currentThread().getName().startsWith("ExoPlayer"); }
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
    private boolean applySpeed() { return mId < 0 || megler.Audio.trackSpeed(mId, getPlaybackRate(), Math.max(0.01f, Math.min(20f, mSpeed)), Math.max(0.25f, Math.min(4f, mPitch))); }
    public int getPlaybackRate() { return mPlaybackRate > 0 ? mPlaybackRate : mRate; }
    public int setPlaybackRate(int r) {
        if (mState != STATE_INITIALIZED) return ERROR_INVALID_OPERATION;
        if (r <= 0) return ERROR_BAD_VALUE;
        mPlaybackRate = r;
        applySpeed();
        return SUCCESS;
    }
    public PlaybackParams getPlaybackParams() { return new PlaybackParams().allowDefaults().setSpeed(mSpeed).setPitch(mPitch).setAudioFallbackMode(mFallback); }
    private int mFallback = PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT;
    public void setPlaybackParams(PlaybackParams p) {
        if (p == null) throw new IllegalArgumentException("params is null");
        final float speed = p.meglerSpeed(mSpeed), pitch = p.meglerPitch(mPitch);
        final int fallback = p.meglerFallback(mFallback);
        /* (What Android's mixer can: AUDIO_TIMESTRETCH_SPEED_MIN to _MAX, and its pitches. Beyond it is refused where the app has asked for that; else it goes as far as it can.) */
        if (!(speed > 0) || !(pitch > 0) || fallback == PlaybackParams.AUDIO_FALLBACK_MODE_FAIL && (speed < 0.01f || speed > 20f || pitch < 0.25f || pitch > 4f))
            throw new IllegalArgumentException("arguments out of range: speed " + speed + ", pitch " + pitch);
        if (mState == STATE_UNINITIALIZED) throw new IllegalStateException("AudioTrack is uninitialized");
        mSpeed = speed; mPitch = pitch; mFallback = fallback;
        applySpeed();
    }
    public int getAudioFormat() { return mEncoding; }
    public AudioFormat getFormat() { return new AudioFormat.Builder().setEncoding(mEncoding).setSampleRate(mRate).setChannelMask(mMask != 0 ? mMask : mChannels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO).build(); }
    public AudioAttributes getAudioAttributes() {
        if (mState == STATE_UNINITIALIZED) throw new IllegalStateException("track not initialized");
        return mAttributes;
    }
    public int getStreamType() { return mStream; }
    public int getChannelConfiguration() { return mMask; }
    public int getChannelCount() { return mChannels; }
    public int getState() { return mState; }
    public int getPlayState() { return mPlayState; }
    /* As many frames as it holds of what is written ahead: a streaming one at least a tenth of a second, whatever was asked for. */
    public int getBufferSizeInFrames() { return mMode == MODE_STREAM && mHeldFrames > 0 ? mHeldFrames : Math.max(1, mBufferBytes / frameBytes()); }
    private int mCapacity;
    public int setBufferSizeInFrames(int f) {
        if (mMode == MODE_STATIC || mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        if (f < 0) return ERROR_BAD_VALUE;
        if (mCapacity == 0) mCapacity = getBufferSizeInFrames();
        mHeldFrames = megler.Audio.trackBuffer(mId, Math.max(mRate / 50, Math.min(f, mCapacity)));
        begins();
        return mHeldFrames;
    }
    public int getBufferCapacityInFrames() { return mCapacity > 0 ? mCapacity : getBufferSizeInFrames(); }
    /** How often it had nothing to play while it played. */
    public int getUnderrunCount() { return mId >= 0 && mMode == MODE_STREAM ? megler.Audio.trackDry(mId) : 0; }
    private int mPerformance = PERFORMANCE_MODE_NONE;
    public int getPerformanceMode() { return mPerformance; }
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
        if (p < 0) return ERROR_BAD_VALUE;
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
    private int frameBytes() { return AudioFormat.isEncodingLinearFrames(mEncoding) ? Math.max(1, mChannels * AudioFormat.getBytesPerSample(mEncoding)) : 1; }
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
        if (ts == null) throw new IllegalArgumentException();
        if (mId < 0 || mPlayState == PLAYSTATE_STOPPED) return false;
        final long heard = megler.Audio.trackHeard(mId) - mBase;
        if (heard <= 0) return false;
        ts.framePosition = heard;
        ts.nanoTime = System.nanoTime();
        return true;
    }
    public int setStereoVolume(float l, float r) {
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        mL = l; mR = r;
        applyVolume();
        return SUCCESS;
    }
    public int setVolume(float v) {
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        mVolume = v;
        applyVolume();
        return SUCCESS;
    }
    private void applyVolume() {
        if (mId < 0) return;
        final float v = mVolume * mShaped;
        megler.Audio.trackVolume(mId, Math.max(0, Math.min(1, v * mL)), Math.max(0, Math.min(1, v * mR)));
    }
    /** A curve its volume goes along while it plays (VolumeShaper), beside the volume the app sets. */
    public VolumeShaper createVolumeShaper(VolumeShaper.Configuration configuration) {
        synchronized (this) {
            if (mShapes == null) mShapes = new MeglerShapes(new MeglerShapes.Sound() {
                @Override public boolean playing() { return mPlayState == PLAYSTATE_PLAYING; }
                @Override public long played() { return mId >= 0 ? megler.Audio.trackPosition(mId) : 0; }
                @Override public double rate() { return mRate; }
                @Override public void shaped(float volume) { mShaped = volume; applyVolume(); }
            });
        }
        return new VolumeShaper(configuration, mShapes);
    }
    /** The reverb of that number (AudioEffect.getId) is heard of this track, as much as it is sent; 0: none. */
    public int attachAuxEffect(int id) { megler.SoundEffects.attach(mSession, id); return SUCCESS; }
    public int setAuxEffectSendLevel(float l) { megler.SoundEffects.send(mSession, l); return SUCCESS; }
    public int setPresentation(AudioPresentation presentation) {
        if (presentation == null) throw new IllegalArgumentException("audio presentation is null");
        return ERROR;   // (of a stream that is decoded where it is heard: there is none)
    }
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
        if (mState != STATE_INITIALIZED) throw new IllegalStateException("play() called on uninitialized AudioTrack.");
        if (mPlayState != PLAYSTATE_PLAYING) meglerSay(mPlayState == PLAYSTATE_PAUSED ? "played again" : "played");
        // (Counted from here where it had been stopped: from the end of what is heard still of the time before.)
        if (mPlayState == PLAYSTATE_STOPPED && mStopped && mId >= 0) { mBase = Math.max(mBase, mStoppedAt); mStopped = false; }
        mPlayState = PLAYSTATE_PLAYING;
        if (mMode == MODE_STATIC) startStatic();
        else megler.Audio.trackPlay(mId, true);
        positionWatch();
        megler.Sounding.state(mPlayer, AudioPlaybackConfiguration.PLAYER_STATE_STARTED);
        if (mShapes != null) mShapes.go();
    }
    public void pause() {
        if (mState != STATE_INITIALIZED) throw new IllegalStateException("pause() called on uninitialized AudioTrack.");
        if (mPlayState != PLAYSTATE_PLAYING) return;
        mPlayState = PLAYSTATE_PAUSED;
        if (mId >= 0) megler.Audio.trackPlay(mId, false);
        meglerSay("paused");
        megler.Sounding.state(mPlayer, AudioPlaybackConfiguration.PLAYER_STATE_PAUSED);
    }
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
        if (mMode == MODE_STATIC) synchronized (mStaticLock) {
            /* (It stands at its start again, and goes round no more: AudioTrack::stop's setBufferPositionAndLoop.) */
            mStaticAt = mLoopStart = mLoopEnd = mLoopCount = 0;
            mStaticRun++;
            mStaticFed = false;
        }
        if (mId >= 0 && (mMode == MODE_STATIC || was != PLAYSTATE_STOPPED)) {
            if (mMode == MODE_STATIC) { megler.Audio.trackFlush(mId); megler.Audio.trackPlay(mId, false); mStoppedAt = megler.Audio.trackPosition(mId); }
            else mStoppedAt = megler.Audio.trackStop(mId);
            mStopped = true;
        }
        mMarkerReached = false;
        mNextPeriod = mPeriod;
        megler.Sounding.state(mPlayer, AudioPlaybackConfiguration.PLAYER_STATE_STOPPED);
    }
    /* (Nothing while it plays, as Android's; and the head is at 0 after it.) */
    public void flush() {
        if (mId < 0 || mMode != MODE_STREAM || mPlayState == PLAYSTATE_PLAYING) return;
        megler.Audio.trackFlush(mId);
        mBase = mStoppedAt = megler.Audio.trackPosition(mId);
    }
    public void release() {
        stop0();
        if (mId >= 0) { megler.Audio.trackClose(mId); mId = -1; }
        mState = STATE_UNINITIALIZED;
        if (mShapes != null) mShapes.close();
        megler.Sounding.state(mPlayer, AudioPlaybackConfiguration.PLAYER_STATE_RELEASED);
        mPlayer = null;
    }
    private void stop0() { try { if (mState != STATE_UNINITIALIZED) stop(); } catch (IllegalStateException e) {} }
    @Override protected void finalize() throws Throwable { try { release(); } finally { super.finalize(); } }
    /*
     * A static track: the app's sound in memory of the size it was made with, which each write fills anew from its start, as Android's shared memory is; played from where it
     * stands to its end, and round between two places of it as often as was asked (setLoopPoints: StaticAudioTrackServerProxy). It goes to the mixer a fiftieth of a second at a
     * time on a thread of its own. (Until 2026-12-29 a second write went behind the first, so that a sound made anew was heard after the old one; a loop went round the whole of
     * it whatever its places were, and again after a stop; and it could not be put anywhere but at its start.)
     */
    private byte[] mStatic;
    private final Object mStaticLock = new Object();
    private int mStaticAt, mLoopStart, mLoopEnd, mLoopCount, mStaticRun;   /* frames; and which run of the thread is the one that counts */
    private boolean mStaticFed;                                            /* its thread is there */
    private int staticFrames() { return mStatic.length / frameBytes(); }
    private void startStatic() {
        if (mId < 0) { mId = megler.Audio.trackOpen(mRate, mChannels, mMask); meglerStream(); applyVolume(); if (mPlaybackRate > 0 || mSpeed != 1 || mPitch != 1) applySpeed(); }
        megler.Audio.trackPlay(mId, true);
        synchronized (mStaticLock) {
            if (mStaticFed) return;
            mStaticFed = true;
            final int run = ++mStaticRun;
            final Thread t = new Thread(() -> feedStatic(run), "AudioTrack static");
            t.setDaemon(true);
            t.start();
        }
    }
    private void feedStatic(int run) {
        final int frame = frameBytes(), step = Math.max(64, mRate / 50);
        while (true) {
            final int took;
            /* (Written with the lock held and without waiting: once another place is asked for, or a stop, nothing of the old one comes after it. While the track is paused nothing is
               taken, and it waits here for the play, its sound going on from where it was.) */
            synchronized (mStaticLock) {
                if (run != mStaticRun) return;
                if (mLoopCount != 0 && mStaticAt >= mLoopEnd) { mStaticAt = mLoopStart; if (mLoopCount > 0) mLoopCount--; }
                final int n = Math.min(step, (mLoopCount != 0 ? mLoopEnd : staticFrames()) - mStaticAt);
                took = n > 0 && mId >= 0 ? megler.Audio.trackWriteBytes(mId, mStatic, mStaticAt * frame, n * frame, mEncoding, false) : -1;
                if (took < 0) { mStaticFed = false; return; }
                mStaticAt += took / frame;
            }
            if (took == 0) try { Thread.sleep(5); } catch (InterruptedException e) {}
        }
    }
    /* Another place of it: what waits to be heard is dropped, and its thread begins there. With the track not playing. */
    private void placeStatic(int frames) {
        synchronized (mStaticLock) { mStaticAt = frames; mStaticRun++; mStaticFed = false; }
        if (mId >= 0) megler.Audio.trackFlush(mId);
    }
    public int setPlaybackHeadPosition(int position) {
        if (mMode == MODE_STREAM || mState == STATE_UNINITIALIZED || mPlayState == PLAYSTATE_PLAYING) return ERROR_INVALID_OPERATION;
        if (position < 0 || position > staticFrames()) return ERROR_BAD_VALUE;
        placeStatic(position);
        return SUCCESS;
    }
    public int setLoopPoints(int start, int end, int count) {
        if (mMode == MODE_STREAM || mState == STATE_UNINITIALIZED || mPlayState == PLAYSTATE_PLAYING) return ERROR_INVALID_OPERATION;
        /* (Sixteen frames at least: AudioTrack.cpp's MIN_LOOP.) */
        if (count != 0 && !(count >= -1 && start >= 0 && start < staticFrames() && start < end && end <= staticFrames() && end - start >= 16)) return ERROR_BAD_VALUE;
        synchronized (mStaticLock) { mLoopStart = start; mLoopEnd = end; mLoopCount = count; }
        return SUCCESS;
    }
    public int reloadStaticData() {
        if (mMode == MODE_STREAM || mState != STATE_INITIALIZED || mPlayState == PLAYSTATE_PLAYING) return ERROR_INVALID_OPERATION;
        placeStatic(0);
        if (mId >= 0) mBase = mStoppedAt = megler.Audio.trackPosition(mId);
        return SUCCESS;
    }
    private int writeStatic(byte[] b, int off, int n) {
        n = Math.min(n, mStatic.length);
        synchronized (mStaticLock) { System.arraycopy(b, off, mStatic, 0, n); }
        if (n > 0 && mState == STATE_NO_STATIC_DATA) mState = STATE_INITIALIZED;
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
        /* (Any but floats and the formats that came after compressed Opus: ENCODING_LEGACY_SHORT_ARRAY_THRESHOLD. Of one that is not of 16 bits they are the bytes they are.) */
        if (mState == STATE_UNINITIALIZED || mEncoding == AudioFormat.ENCODING_PCM_FLOAT || mEncoding > AudioFormat.ENCODING_OPUS) return ERROR_INVALID_OPERATION;
        if (mode != WRITE_BLOCKING && mode != WRITE_NON_BLOCKING || data == null || off < 0 || size < 0 || off + size < 0 || off + size > data.length) return ERROR_BAD_VALUE;
        if (mMode == MODE_STREAM && mEncoding == AudioFormat.ENCODING_PCM_16BIT) return megler.Audio.trackWrite(mId, data, off, size, mode == WRITE_BLOCKING);
        final byte[] b = new byte[size * 2];
        for (int i = 0; i < size; i++) { b[2 * i] = (byte) data[off + i]; b[2 * i + 1] = (byte) (data[off + i] >> 8); }
        final int took = mMode == MODE_STATIC ? writeStatic(b, 0, b.length) : megler.Audio.trackWriteBytes(mId, b, 0, b.length, mEncoding, mode == WRITE_BLOCKING);
        return took < 0 ? took : took / 2;
    }
    public int write(float[] data, int off, int size, int mode) {
        if (mState == STATE_UNINITIALIZED || mEncoding != AudioFormat.ENCODING_PCM_FLOAT) return ERROR_INVALID_OPERATION;
        if (data == null || off < 0 || size < 0 || off + size > data.length) return ERROR_BAD_VALUE;
        if (mMode == MODE_STATIC) {
            final ByteBuffer b = ByteBuffer.allocate(size * 4).order(java.nio.ByteOrder.nativeOrder());
            b.asFloatBuffer().put(data, off, size);
            return writeStatic(b.array(), 0, size * 4) / 4;
        }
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
    public float getAudioDescriptionMixLeveldB() { return (megler.Fill.get(meglerFill, "AudioDescriptionMixLeveldB") instanceof Float ? (Float) megler.Fill.get(meglerFill, "AudioDescriptionMixLeveldB") : 0f); }
    public int getDualMonoMode() { return (megler.Fill.get(meglerFill, "DualMonoMode") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "DualMonoMode") : 0); }
    /** How long what is written now is heard after, in ms, where the track is full: its buffer, and the output's delay after the mixer. */
    public int getLatency() {
        final int frames = mHeldFrames > 0 ? mHeldFrames : mMode == MODE_STREAM ? getBufferSizeInFrames() : 0;
        return (int) (frames * 1000L / Math.max(1, getPlaybackRate())) + megler.Audio.outputDelay();
    }
    public android.media.metrics.LogSessionId getLogSessionId() { Object v = megler.Fill.get(meglerFill, "LogSessionId"); return v != null ? (android.media.metrics.LogSessionId) v : android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE; }
    /** What Android's media server counts of a track, as far as it is known here. */
    public android.os.PersistableBundle getMetrics() {
        final android.os.PersistableBundle b = new android.os.PersistableBundle();
        final String stream = AudioAttributes.toLegacyStreamType(mAttributes) >= 0 && mStream < AudioSystem.STREAM_NAMES.length && mStream >= 0 ? AudioSystem.STREAM_NAMES[mStream].substring("STREAM_".length()) : "DEFAULT";
        b.putString(MetricsConstants.STREAMTYPE, "AUDIO_STREAM_" + stream);
        b.putString(MetricsConstants.CONTENTTYPE, "AUDIO_" + mAttributes.contentTypeToString());
        b.putString(MetricsConstants.USAGE, "AUDIO_" + mAttributes.usageToString());
        b.putInt(MetricsConstants.SAMPLE_RATE, mRate);
        b.putLong(MetricsConstants.CHANNEL_MASK, mMask >> 2);
        b.putString(MetricsConstants.ENCODING, metric(mEncoding));
        b.putInt(MetricsConstants.FRAME_COUNT, getBufferSizeInFrames());
        b.putInt(MetricsConstants.PORT_ID, 0);
        b.putString(MetricsConstants.ATTRIBUTES, "");
        return b;
    }
    /** An encoding as the media server names it. */
    static String metric(int encoding) {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT: return "AUDIO_FORMAT_PCM_8_BIT";
            case AudioFormat.ENCODING_PCM_16BIT: return "AUDIO_FORMAT_PCM_16_BIT";
            case AudioFormat.ENCODING_PCM_FLOAT: return "AUDIO_FORMAT_PCM_FLOAT";
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: return "AUDIO_FORMAT_PCM_24_BIT_PACKED";
            case AudioFormat.ENCODING_PCM_32BIT: return "AUDIO_FORMAT_PCM_32_BIT";
            default: return "AUDIO_FORMAT_DEFAULT";
        }
    }
    protected int getNativeFrameCount() { return getBufferCapacityInFrames(); }
    public int getOffloadDelay() { return 0; }
    public int getOffloadPadding() { return 0; }
    public java.util.List getRoutedDevices() { return new java.util.ArrayList(); }
    /*
     * Android's streamed track is heard, played from its beginning, once its buffer has been filled, or as much of it as is said here: it begins with all it can have ahead. Until
     * 2026-12-29 it was heard from the first frame written on. ExoPlayer plays its track as soon as there is one piece of 23 ms in it, and on a busy phone the next ones came too late:
     * a song began with a gap (issue #175). (A fifth of a second after its first frame it is heard whatever it has, which Android's is not: a short sound of an app that does not stop its
     * track is silent there.)
     */
    private int mThreshold;
    private void begins() {
        if (mId >= 0 && mMode == MODE_STREAM) megler.Audio.trackFirst(mId, Math.min(mThreshold > 0 ? mThreshold : mBufferBytes / frameBytes(), mHeldFrames));
    }
    public int getStartThresholdInFrames() {
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        return mThreshold > 0 ? Math.min(mThreshold, getBufferSizeInFrames()) : getBufferSizeInFrames();
    }
    public int getTimestampWithStatus(AudioTimestamp ts) { return getTimestamp(ts) ? SUCCESS : mId < 0 ? ERROR_INVALID_OPERATION : ERROR_WOULD_BLOCK; }
    public void native_release() {}
    public void removeOnCodecFormatChangedListener(android.media.AudioTrack.OnCodecFormatChangedListener p0) {}
    public boolean setAudioDescriptionMixLeveldB(float p0) { return false; }
    public boolean setDualMonoMode(int p0) { return false; }
    public void setLogSessionId(android.media.metrics.LogSessionId p0) { meglerFill = megler.Fill.put(meglerFill, "LogSessionId", p0); }
    public void setOffloadDelayPadding(int p0, int p1) {}
    public void setOffloadEndOfStream() {}
    public int setStartThresholdInFrames(int frames) {
        if (frames < 1) throw new IllegalArgumentException("startThresholdInFrames=" + frames + " not positive");
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        mThreshold = frames;
        begins();
        return getStartThresholdInFrames();
    }
    @Deprecated protected void setState(int state) { mState = state; }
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

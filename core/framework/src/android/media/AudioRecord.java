package android.media;

/**
 * Recording, from the phone's microphone as the shell hears it (megler_microphone_host: megler.Native.micStart, micRead,
 * micStop), as 16-bit samples made 8-bit or float where the app asked for those. Where there is no microphone, or Windows'
 * user said no, a record is silence at the pace a microphone would give it, as it always was. An app without RECORD_AUDIO has a
 * record that is not initialized, as on Android (megler.Permissions.use).
 */
public class AudioRecord implements AudioRouting, AudioRecordingMonitor, MicrophoneDirection {
    public static final int STATE_UNINITIALIZED = 0, STATE_INITIALIZED = 1, RECORDSTATE_STOPPED = 1, RECORDSTATE_RECORDING = 3;
    public static final int SUCCESS = 0, ERROR = -1, ERROR_BAD_VALUE = -2, ERROR_INVALID_OPERATION = -3, ERROR_DEAD_OBJECT = -6, READ_BLOCKING = 0, READ_NON_BLOCKING = 1;
    public interface OnRecordPositionUpdateListener { void onMarkerReached(AudioRecord r); void onPeriodicNotification(AudioRecord r); }
    private final int mRate, mChannels, mEncoding, mMask, mFrames, mSource;
    private int mState = STATE_INITIALIZED, mRecording = RECORDSTATE_STOPPED;
    private long mStart;
    private boolean mLive;   /* the microphone hears for this record */
    private boolean mSilent; /* an app of before Android 6 whose user has taken the microphone away: silence, and no word of it */
    private final int mIndex;          // its channels by number (a channel index mask), or 0
    private final int mMic;            // how many the microphone is asked for
    private int[] mFrom;               // which of those each of the app's is, -1 for one there is none of; null: as they come
    private final int mSession;
    private final AudioAttributes mAttributes;
    public AudioRecord(int source, int sampleRate, int channelConfig, int audioFormat, int bufferSizeInBytes) {
        this(attributesOf(source), new AudioFormat.Builder().setChannelMask(maskOf(channelConfig)).setEncoding(audioFormat).setSampleRate(sampleRate).build(), bufferSizeInBytes, AudioManager.AUDIO_SESSION_ID_GENERATE);
    }
    private static AudioAttributes attributesOf(int source) {
        if (source < MediaRecorder.AudioSource.DEFAULT || source > MediaRecorder.getAudioSourceMax() && source != 1998 && source != 1999) throw new IllegalArgumentException("Invalid audio source " + source);
        return new AudioAttributes.Builder().setInternalCapturePreset(source).build();
    }
    /* (Android 1's numbers for them, too: getChannelMaskFromLegacyConfig.) */
    private static int maskOf(int config) {
        switch (config) {
            case AudioFormat.CHANNEL_IN_DEFAULT: case AudioFormat.CHANNEL_IN_MONO: case AudioFormat.CHANNEL_CONFIGURATION_MONO: return AudioFormat.CHANNEL_IN_MONO;
            case AudioFormat.CHANNEL_IN_STEREO: case AudioFormat.CHANNEL_CONFIGURATION_STEREO: return AudioFormat.CHANNEL_IN_STEREO;
            case AudioFormat.CHANNEL_IN_FRONT | AudioFormat.CHANNEL_IN_BACK: return config;
            default: throw new IllegalArgumentException("Unsupported channel configuration.");
        }
    }
    /** What is refused is what Android refuses (audioParamCheck, audioBuffSizeCheck). */
    public AudioRecord(AudioAttributes attributes, AudioFormat format, int bufferSizeInBytes, int sessionId) {
        if (attributes == null) throw new IllegalArgumentException("Illegal null AudioAttributes");
        if (format == null) throw new IllegalArgumentException("Illegal null AudioFormat");
        mAttributes = attributes;
        mSource = Math.max(0, attributes.getCapturePreset());
        final int set = format.getPropertySetMask(), rate = format.getSampleRate();
        if ((rate < AudioFormat.SAMPLE_RATE_HZ_MIN || rate > AudioFormat.SAMPLE_RATE_HZ_MAX) && rate != AudioFormat.SAMPLE_RATE_UNSPECIFIED) throw new IllegalArgumentException(rate + "Hz is not a supported sample rate.");
        mRate = rate > 0 ? rate : 44100;
        mEncoding = (set & AudioFormat.AUDIO_FORMAT_HAS_PROPERTY_ENCODING) == 0 || format.getEncoding() == AudioFormat.ENCODING_DEFAULT ? AudioFormat.ENCODING_PCM_16BIT : format.getEncoding();
        if (mEncoding != AudioFormat.ENCODING_PCM_16BIT && mEncoding != AudioFormat.ENCODING_PCM_8BIT && mEncoding != AudioFormat.ENCODING_PCM_FLOAT) throw new IllegalArgumentException("Unsupported sample encoding " + mEncoding);
        mIndex = (set & AudioFormat.AUDIO_FORMAT_HAS_PROPERTY_CHANNEL_INDEX_MASK) != 0 ? format.getChannelIndexMask() : 0;
        mMask = (set & AudioFormat.AUDIO_FORMAT_HAS_PROPERTY_CHANNEL_MASK) != 0 ? maskOf(format.getChannelMask()) : mIndex == 0 ? AudioFormat.CHANNEL_IN_MONO : 0;
        mChannels = mMask != 0 ? Integer.bitCount(mMask) == 2 ? 2 : 1 : Integer.bitCount(mIndex);
        /* (By their numbers, as an interface of many has them: a phone's microphone has two at the most, and the others are silent.) */
        mMic = mMask != 0 ? mChannels : (mIndex & 2) != 0 ? 2 : 1;
        if (mMask == 0) {
            mFrom = new int[mChannels];
            for (int bits = mIndex, k = 0; bits != 0; bits &= bits - 1, k++) { final int at = Integer.numberOfTrailingZeros(bits); mFrom[k] = at < mMic ? at : -1; }
        }
        final int frame = mChannels * AudioFormat.getBytesPerSample(mEncoding);
        if (bufferSizeInBytes < 1 || bufferSizeInBytes % frame != 0) throw new IllegalArgumentException("Invalid audio buffer size " + bufferSizeInBytes + " (frame size " + frame + ")");
        mFrames = bufferSizeInBytes / frame;
        mSession = sessionId > 0 ? sessionId : AudioManager.meglerNewSession();
        final int use = megler.Permissions.use("android.permission.RECORD_AUDIO");
        mSilent = use == megler.Permissions.IGNORED;
        if (use == megler.Permissions.DENIED) {
            android.util.Log.e("AudioRecord", "the app has no permission to record (RECORD_AUDIO): this record is not initialized");
            mState = STATE_UNINITIALIZED;
        } else if (!heard(mSource) || bufferSizeInBytes > 1 << 26) {
            android.util.Log.e("AudioRecord", !heard(mSource) ? "no app may record from source " + mSource + " without the system's leave: this record is not initialized" : "a buffer of " + bufferSizeInBytes + " bytes: this record is not initialized");
            mState = STATE_UNINITIALIZED;
        }
    }
    /* Whether an app may record from it: a call's other side, what is played and the like are for apps of the system's (CAPTURE_AUDIO_OUTPUT and its kin). */
    private static boolean heard(int source) {
        final boolean kept = source == MediaRecorder.AudioSource.VOICE_UPLINK || source == MediaRecorder.AudioSource.VOICE_DOWNLINK || source == MediaRecorder.AudioSource.VOICE_CALL
            || source == MediaRecorder.AudioSource.REMOTE_SUBMIX || source >= 1997 && source <= 1999;
        final android.content.Context c = kept ? megler.ContextImpl.app() : null;
        return !kept || c != null && c.checkSelfPermission(source == 1999 ? "android.permission.CAPTURE_AUDIO_HOTWORD" : "android.permission.CAPTURE_AUDIO_OUTPUT") == 0;
    }
    public int getBufferSizeInFrames() { return mFrames; }
    public int getChannelConfiguration() { return mMask; }
    public AudioFormat getFormat() {
        final AudioFormat.Builder b = new AudioFormat.Builder().setEncoding(mEncoding).setSampleRate(mRate);
        if (mMask != 0) b.setChannelMask(mMask);
        if (mIndex != 0) b.setChannelIndexMask(mIndex);
        return b.build();
    }
    public AudioAttributes getAudioAttributes() { return mAttributes; }
    /* (Of one that has been stopped it is the last there was.) */
    private long mEnded;
    public int getTimestamp(AudioTimestamp t, int base) {
        if (t == null || base != AudioTimestamp.TIMEBASE_BOOTTIME && base != AudioTimestamp.TIMEBASE_MONOTONIC) throw new IllegalArgumentException();
        if (mState != STATE_INITIALIZED || mStart == 0) return ERROR_INVALID_OPERATION;
        final long at = mRecording == RECORDSTATE_RECORDING ? System.nanoTime() : mEnded;
        t.framePosition = (at - mStart) * mRate / 1000000000L;
        t.nanoTime = base == AudioTimestamp.TIMEBASE_BOOTTIME ? at + android.os.SystemClock.elapsedRealtimeNanos() - System.nanoTime() : at;
        return SUCCESS;
    }
    public static class Builder {
        private AudioAttributes a; private AudioFormat f; private int size, session = AudioManager.AUDIO_SESSION_ID_GENERATE;
        public Builder() {}
        public Builder setAudioSource(int s) {
            if (s < MediaRecorder.AudioSource.DEFAULT || s > MediaRecorder.getAudioSourceMax()) throw new IllegalArgumentException("Invalid audio source " + s);
            a = new AudioAttributes.Builder().setInternalCapturePreset(s).build();
            return this;
        }
        public Builder setAudioAttributes(AudioAttributes x) {
            if (x == null) throw new IllegalArgumentException("Illegal null AudioAttributes argument");
            if (x.getCapturePreset() == MediaRecorder.AudioSource.AUDIO_SOURCE_INVALID) throw new IllegalArgumentException("No valid capture preset in AudioAttributes argument");
            a = x;
            return this;
        }
        public Builder setAudioFormat(AudioFormat x) { if (x == null) throw new IllegalArgumentException("Illegal null AudioFormat argument"); f = x; return this; }
        public Builder setBufferSizeInBytes(int x) { if (x <= 0) throw new IllegalArgumentException("Invalid buffer size " + x); size = x; return this; }
        public Builder setSessionId(int x) { if (x < 0) throw new IllegalArgumentException("Invalid session ID " + x); session = x; return this; }
        public Builder setContext(android.content.Context c) { return this; }
        public AudioRecord build() {
            /* What is not said is Android's: one channel, 16 bits, the output's rate, and the least buffer there is. */
            AudioFormat.Builder b = f == null ? new AudioFormat.Builder() : new AudioFormat.Builder(f);
            if (f == null || f.getEncoding() == AudioFormat.ENCODING_INVALID) b.setEncoding(AudioFormat.ENCODING_PCM_16BIT);
            if (f == null || f.getChannelMask() == AudioFormat.CHANNEL_INVALID && f.getChannelIndexMask() == AudioFormat.CHANNEL_INVALID) b.setChannelMask(AudioFormat.CHANNEL_IN_MONO);
            final AudioFormat format = b.build();
            final int frame = format.getChannelCount() * Math.max(1, AudioFormat.isEncodingLinearPcm(format.getEncoding()) ? AudioFormat.getBytesPerSample(format.getEncoding()) : 1);
            final AudioRecord r;
            try {
                r = new AudioRecord(a != null ? a : new AudioAttributes.Builder().setInternalCapturePreset(MediaRecorder.AudioSource.DEFAULT).build(), format, size > 0 ? size : frame * Math.max(1024, Math.max(8000, format.getSampleRate()) / 10), session);
            } catch (IllegalArgumentException e) { throw new UnsupportedOperationException(e.getMessage()); }
            if (r.mState == STATE_UNINITIALIZED) throw new UnsupportedOperationException("Cannot create AudioRecord");
            return r;
        }
        // ---- generated by tools/compat/fillmembers.py (Builder): the platform's members this class does not write (signatures only)
        public android.media.AudioRecord.Builder setAudioPlaybackCaptureConfig(android.media.AudioPlaybackCaptureConfiguration p0) { return this; }
        public android.media.AudioRecord.Builder setCallRedirectionMode(int p0) { return this; }
        public android.media.AudioRecord.Builder setMaxSharedAudioHistoryMillis(long p0) { return this; }
        public android.media.AudioRecord.Builder setPrivacySensitive(boolean p0) { return this; }
        public android.media.AudioRecord.Builder setRequestHotwordLookbackStream(boolean p0) { return this; }
        public android.media.AudioRecord.Builder setRequestHotwordStream(boolean p0) { return this; }
        public android.media.AudioRecord.Builder setSharedAudioEvent(android.media.MediaSyncEvent p0) { return this; }
        // ---- end of generated members (Builder)
    }
    public static int getMinBufferSize(int sampleRate, int channelConfig, int audioFormat) {
        final int channels;
        switch (channelConfig) {
            case AudioFormat.CHANNEL_IN_DEFAULT: case AudioFormat.CHANNEL_IN_MONO: case AudioFormat.CHANNEL_CONFIGURATION_MONO: channels = 1; break;
            case AudioFormat.CHANNEL_IN_STEREO: case AudioFormat.CHANNEL_CONFIGURATION_STEREO: case AudioFormat.CHANNEL_IN_FRONT | AudioFormat.CHANNEL_IN_BACK: channels = 2; break;
            default: return ERROR_BAD_VALUE;
        }
        final int encoding = audioFormat == AudioFormat.ENCODING_DEFAULT ? AudioFormat.ENCODING_PCM_16BIT : audioFormat;
        if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_8BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT) return ERROR_BAD_VALUE;
        if (sampleRate < AudioFormat.SAMPLE_RATE_HZ_MIN || sampleRate > AudioFormat.SAMPLE_RATE_HZ_MAX) return ERROR_BAD_VALUE;
        return Math.max(1024, sampleRate / 10) * channels * (encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2);
    }
    public int getSampleRate() { return mRate; }
    public int getAudioFormat() { return mEncoding; }
    public int getChannelCount() { return mChannels; }
    public int getState() { return mState; }
    public int getRecordingState() { return mRecording; }
    public int getAudioSessionId() { return mSession; }
    public int getAudioSource() { return mSource; }
    public void startRecording() {
        if (mState != STATE_INITIALIZED) throw new IllegalStateException("startRecording() called on an uninitialized AudioRecord.");
        if (mRecording == RECORDSTATE_RECORDING) return;
        mRecording = RECORDSTATE_RECORDING; mStart = System.nanoTime(); mQuiet = 0; mStarts++;
        try { mLive = !mSilent && megler.Native.micStart(mRate, mMic); } catch (Throwable t) { mLive = false; }
        synchronized (mPlaces) { mRun++; mPeriodsTold = 0; mMarkerTold = false; tellNext(); }
        final AudioFormat its = getFormat();
        final String who = megler.ContextImpl.app() != null ? megler.ContextImpl.app().getPackageName() : "";
        megler.Sounding.recording(mConfiguration = new AudioRecordingConfiguration(android.os.Process.myUid(), mSession, mSource, its, its, 0, who, 0, mSilent,
            mSource == MediaRecorder.AudioSource.DEFAULT ? MediaRecorder.AudioSource.MIC : mSource,
            new android.media.audiofx.AudioEffect.Descriptor[0], new android.media.audiofx.AudioEffect.Descriptor[0]), true);
    }
    private AudioRecordingConfiguration mConfiguration;
    public AudioRecordingConfiguration getActiveRecordingConfiguration() { return mConfiguration == null ? null : AudioRecordingConfiguration.anonymizedCopy(mConfiguration); }
    public void registerAudioRecordingCallback(java.util.concurrent.Executor executor, AudioManager.AudioRecordingCallback callback) {
        if (callback == null) throw new IllegalArgumentException("Illegal null AudioRecordingCallback");
        if (executor == null) throw new IllegalArgumentException("Illegal null Executor");
        megler.Sounding.listen(callback, executor, mSession);
    }
    public void unregisterAudioRecordingCallback(AudioManager.AudioRecordingCallback callback) { megler.Sounding.leave(callback); }
    /** (The event it is to begin at, a tone's end on Android, has always been.) */
    public void startRecording(MediaSyncEvent event) { startRecording(); }
    private void halt() {
        if (mLive) { mLive = false; try { megler.Native.micStop(); } catch (Throwable t) {} }
        if (mRecording == RECORDSTATE_RECORDING) { mEnded = System.nanoTime(); mRecordedNs += mEnded - mStart; }
        mRecording = RECORDSTATE_STOPPED;
        synchronized (mPlaces) { mRun++; }
        megler.Sounding.recording(mConfiguration, false);
        mConfiguration = null;
    }
    public void stop() {
        if (mState != STATE_INITIALIZED) throw new IllegalStateException("stop() called on an uninitialized AudioRecord.");
        halt();
    }
    public void release() { halt(); mState = STATE_UNINITIALIZED; }
    /*
     * The places in the recording an app wants to hear of: every so many frames, and one frame of its choice. Android tells of them as the microphone
     * comes to them, whether the app has read so far or not -- many read what there is when they are told, and only then --, so they are told by the
     * clock from the recording's start. Each is a message on the listener's handler (its own, else the creating thread's looper, else the main one's).
     */
    private final Object mPlaces = new Object();
    private OnRecordPositionUpdateListener mPlaceListener;
    private android.os.Handler mPlaceHandler;
    private final android.os.Looper mLooper = android.os.Looper.myLooper() != null ? android.os.Looper.myLooper() : android.os.Looper.getMainLooper();
    private int mMarker, mPeriod, mRun;
    private long mPeriodsTold;
    private boolean mMarkerTold;
    /* The next of them put on the handler, with mPlaces held; one put there for a recording that has ended, or for other places, finds mRun another. */
    private void tellNext() {
        if (mPlaceListener == null || mRecording != RECORDSTATE_RECORDING || mPeriod <= 0 && (mMarker <= 0 || mMarkerTold)) return;
        final long period = mPeriod > 0 ? (mPeriodsTold + 1) * mPeriod : Long.MAX_VALUE, marker = mMarker > 0 && !mMarkerTold ? mMarker : Long.MAX_VALUE;
        final boolean isMarker = marker <= period;
        final int run = mRun;
        final long at = android.os.SystemClock.uptimeMillis() - (System.nanoTime() - mStart) / 1000000 + (isMarker ? marker : period) * 1000 / mRate + 1;
        mPlaceHandler.postAtTime(() -> {
            final OnRecordPositionUpdateListener l;
            synchronized (mPlaces) {
                if (run != mRun) return;
                if (isMarker) mMarkerTold = true; else mPeriodsTold++;
                l = mPlaceListener;
                tellNext();
            }
            if (isMarker) l.onMarkerReached(this); else l.onPeriodicNotification(this);
        }, at);
    }
    /* Told from now on by other places, or somebody else: the periods that are over are not told of again. */
    private void placesChanged() {
        mRun++;
        if (mRecording == RECORDSTATE_RECORDING && mPeriod > 0) mPeriodsTold = (System.nanoTime() - mStart) * mRate / 1000000000L / mPeriod;
        tellNext();
    }
    /*
     * Frames of silence, where there is no microphone to hear or the app has not the leave to: as many as there would be by the clock, waited for or not, and no more than its
     * buffer holds of what it has not read. (A read that did not wait had as many as it asked for, at once and for ever, until 2026-12-29.)
     */
    private long mQuiet;
    private int quiet(int frames, boolean wait) {
        long there = (System.nanoTime() - mStart) * mRate / 1000000000L - mQuiet;
        if (there > Math.max(mFrames, mRate / 10)) { mQuiet += there - Math.max(mFrames, mRate / 10); there = Math.max(mFrames, mRate / 10); }
        if (wait && there < frames) {
            try { Thread.sleep(Math.max(1, (frames - there) * 1000 / mRate)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            there = frames;
        }
        final int n = (int) Math.max(0, Math.min(frames, there));
        mQuiet += n;
        return n;
    }
    /* So many frames, 16 bits a sample and each with the app's channels; how many there were. */
    private int hear(short[] to, int off, int frames, boolean wait) {
        if (!mLive) {
            final int n = quiet(frames, wait);
            java.util.Arrays.fill(to, off, off + n * mChannels, (short) 0);
            return n;
        }
        if (mFrom == null) return megler.Native.micRead(to, off, frames * mChannels, wait) / mChannels;
        synchronized (mReading) {
            if (mOfMic.length < frames * mMic) mOfMic = new short[frames * mMic];
            final int n = megler.Native.micRead(mOfMic, 0, frames * mMic, wait) / mMic;
            for (int i = 0; i < n; i++) for (int k = 0; k < mChannels; k++) to[off + i * mChannels + k] = mFrom[k] < 0 ? 0 : mOfMic[i * mMic + mFrom[k]];
            return n;
        }
    }
    private short[] mOfMic = new short[0];
    /* The same as bytes of the app's encoding: how many of the `n` there is room for. */
    private short[] mHeard = new short[0];
    private byte[] mAll = new byte[0];
    private final Object mReading = new Object();
    private int bytes(byte[] b, int off, int n, boolean wait) {
        final int each = AudioFormat.getBytesPerSample(mEncoding), frames = n / (each * mChannels);
        synchronized (mReading) {
            if (mHeard.length < frames * mChannels) mHeard = new short[frames * mChannels];
            final short[] s = mHeard;
            final int got = hear(s, 0, frames, wait) * mChannels;
            if (each == 1) for (int i = 0; i < got; i++) b[off + i] = (byte) ((s[i] >> 8) + 128);
            else if (each == 2) for (int i = 0; i < got; i++) { b[off + 2 * i] = (byte) s[i]; b[off + 2 * i + 1] = (byte) (s[i] >> 8); }
            else for (int i = 0; i < got; i++) {
                final int v = Float.floatToRawIntBits(s[i] / 32768f);
                b[off + 4 * i] = (byte) v; b[off + 4 * i + 1] = (byte) (v >> 8); b[off + 4 * i + 2] = (byte) (v >> 16); b[off + 4 * i + 3] = (byte) (v >> 24);
            }
            return got * each;
        }
    }
    /* What Android refuses, with its answers: 0 where it may be read. */
    private int refused(boolean kind, int off, int n, int length, int mode) {
        if (mState != STATE_INITIALIZED || !kind) return ERROR_INVALID_OPERATION;
        if (mode != READ_BLOCKING && mode != READ_NON_BLOCKING || off < 0 || n < 0 || off + n < 0 || off + n > length) return ERROR_BAD_VALUE;
        return mRecording != RECORDSTATE_RECORDING ? ERROR_INVALID_OPERATION : 0;
    }
    public int read(byte[] b, int off, int n) { return read(b, off, n, READ_BLOCKING); }
    public int read(byte[] b, int off, int n, int mode) {
        final int no = refused(mEncoding != AudioFormat.ENCODING_PCM_FLOAT, off, n, b == null ? -1 : b.length, mode);
        return no != 0 ? no : bytes(b, off, n, mode == READ_BLOCKING);
    }
    public int read(short[] b, int off, int n) { return read(b, off, n, READ_BLOCKING); }
    public int read(short[] b, int off, int n, int mode) {
        final int no = refused(mEncoding != AudioFormat.ENCODING_PCM_FLOAT, off, n, b == null ? -1 : b.length, mode);
        if (no != 0) return no;
        if (mEncoding == AudioFormat.ENCODING_PCM_16BIT) return hear(b, off, n / mChannels, mode == READ_BLOCKING) * mChannels;
        /* (Of 8 bits: two samples in each, as they lie in memory.) */
        final byte[] two = new byte[2 * n];
        final int got = bytes(two, 0, two.length, mode == READ_BLOCKING) / 2;
        for (int i = 0; i < got; i++) b[off + i] = (short) (two[2 * i] & 255 | two[2 * i + 1] << 8);
        return got;
    }
    public int read(float[] b, int off, int n, int mode) {
        final int no = refused(mEncoding == AudioFormat.ENCODING_PCM_FLOAT, off, n, b == null ? -1 : b.length, mode);
        if (no != 0) return no;
        synchronized (mReading) {
            if (mHeard.length < n) mHeard = new short[n];
            final int got = hear(mHeard, 0, n / mChannels, mode == READ_BLOCKING) * mChannels;
            for (int i = 0; i < got; i++) b[off + i] = mHeard[i] / 32768f;
            return got;
        }
    }
    public int read(java.nio.ByteBuffer b, int n) { return read(b, n, READ_BLOCKING); }
    /* (Into the buffer's memory from its start, whatever its position and its limit are, as Android's native code writes there; neither is moved.) */
    public int read(java.nio.ByteBuffer b, int n, int mode) {
        if (b == null) return ERROR_BAD_VALUE;
        n = Math.min(n, b.capacity());
        final int no = refused(true, 0, n, n, mode);
        if (no != 0) return no;
        synchronized (mReading) {
            if (mAll.length < n) mAll = new byte[n];
            final int got = bytes(mAll, 0, n, mode == READ_BLOCKING);
            if (got > 0) {
                final java.nio.ByteBuffer whole = b.duplicate();
                whole.clear();
                whole.put(mAll, 0, got);
            }
            return got;
        }
    }
    public void setRecordPositionUpdateListener(OnRecordPositionUpdateListener l) { setRecordPositionUpdateListener(l, null); }
    public void setRecordPositionUpdateListener(OnRecordPositionUpdateListener l, android.os.Handler h) {
        synchronized (mPlaces) {
            mPlaceListener = l;
            mPlaceHandler = l == null ? null : new android.os.Handler(h != null ? h.getLooper() : mLooper);
            placesChanged();
        }
    }
    public int setNotificationMarkerPosition(int m) {
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        synchronized (mPlaces) { mMarker = m; mMarkerTold = false; placesChanged(); }
        return SUCCESS;
    }
    public int setPositionNotificationPeriod(int p) {
        if (mState == STATE_UNINITIALIZED) return ERROR_INVALID_OPERATION;
        synchronized (mPlaces) { mPeriod = p; placesChanged(); }
        return SUCCESS;
    }
    /** The microphone Windows records with, while it records. */
    public AudioDeviceInfo getRoutedDevice() {
        final AudioDeviceInfo[] inputs = mRecording == RECORDSTATE_RECORDING ? megler.AudioOutput.devices(AudioManager.GET_DEVICES_INPUTS) : null;
        return inputs != null && inputs.length > 0 ? inputs[0] : null;
    }
    public boolean setPreferredDevice(AudioDeviceInfo d) { return true; }
    public AudioDeviceInfo getPreferredDevice() { return null; }
    public void addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener l, android.os.Handler h) {}
    public void removeOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener l) {}
    // Android 6's own, which Android 7's took the place of.
    public void addOnRoutingChangedListener(OnRoutingChangedListener l, android.os.Handler h) { addOnRoutingChangedListener((AudioRouting.OnRoutingChangedListener) l, h); }
    public void removeOnRoutingChangedListener(OnRoutingChangedListener l) { removeOnRoutingChangedListener((AudioRouting.OnRoutingChangedListener) l); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final java.lang.String SUBMIX_FIXED_VOLUME = "fixedVolume";
    public static long getMaxSharedAudioHistoryMillis() { return 0L; }
    public java.util.List<MicrophoneInfo> getActiveMicrophones() { return mRecording == RECORDSTATE_RECORDING ? AudioManager.meglerMicrophones(true) : new java.util.ArrayList<>(); }
    public android.media.metrics.LogSessionId getLogSessionId() { Object v = megler.Fill.get(meglerFill, "LogSessionId"); return v != null ? (android.media.metrics.LogSessionId) v : android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE; }
    /** What Android's media server counts of a recorder, as far as it is known here. */
    private int mStarts;
    private long mRecordedNs;
    public android.os.PersistableBundle getMetrics() {
        final android.os.PersistableBundle b = new android.os.PersistableBundle();
        b.putString(MetricsConstants.ENCODING, AudioTrack.metric(mEncoding));
        b.putString(MetricsConstants.SOURCE, "AUDIO_SOURCE_" + MediaRecorder.toLogFriendlyAudioSource(mSource));
        b.putInt(MetricsConstants.SAMPLERATE, mRate);
        b.putInt(MetricsConstants.CHANNELS, mChannels);
        b.putInt(MetricsConstants.LATENCY, mFrames * 1000 / mRate);
        b.putLong(MetricsConstants.CHANNEL_MASK, mMask);
        b.putInt(MetricsConstants.FRAME_COUNT, mFrames);
        b.putDouble(MetricsConstants.DURATION_MS, (mRecordedNs + (mRecording == RECORDSTATE_RECORDING ? System.nanoTime() - mStart : 0)) / 1e6);
        b.putLong(MetricsConstants.START_COUNT, mStarts);
        b.putInt(MetricsConstants.PORT_ID, 0);
        b.putString(MetricsConstants.ATTRIBUTES, "");
        return b;
    }
    public int getNotificationMarkerPosition() { return mMarker; }
    public int getPortId() { return 0; }
    public int getPositionNotificationPeriod() { return mPeriod; }
    public java.util.List<AudioDeviceInfo> getRoutedDevices() {
        final java.util.ArrayList<AudioDeviceInfo> all = new java.util.ArrayList<>();
        if (getRoutedDevice() != null) all.add(getRoutedDevice());
        return all;
    }
    public boolean isHotwordLookbackStream() { return false; }
    public boolean isHotwordStream() { return false; }
    public boolean isPrivacySensitive() { return false; }
    public void native_release() {}
    public void setLogSessionId(android.media.metrics.LogSessionId p0) { meglerFill = megler.Fill.put(meglerFill, "LogSessionId", p0); }
    public boolean setPreferredMicrophoneDirection(int p0) { return false; }
    public boolean setPreferredMicrophoneFieldDimension(float p0) { return false; }
    public android.media.MediaSyncEvent shareAudioHistory(java.lang.String p0, long p1) { return null; }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class MetricsConstants {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final java.lang.String ATTRIBUTES = "android.media.audiorecord.attributes";
        public static final java.lang.String CHANNELS = "android.media.audiorecord.channels";
        public static final java.lang.String CHANNEL_MASK = "android.media.audiorecord.channelMask";
        public static final java.lang.String DURATION_MS = "android.media.audiorecord.durationMs";
        public static final java.lang.String ENCODING = "android.media.audiorecord.encoding";
        public static final java.lang.String FRAME_COUNT = "android.media.audiorecord.frameCount";
        public static final java.lang.String LATENCY = "android.media.audiorecord.latency";
        public static final java.lang.String PORT_ID = "android.media.audiorecord.portId";
        public static final java.lang.String SAMPLERATE = "android.media.audiorecord.samplerate";
        public static final java.lang.String SOURCE = "android.media.audiorecord.source";
        public static final java.lang.String START_COUNT = "android.media.audiorecord.startCount";
        protected MetricsConstants() {}
    }
    public interface OnRoutingChangedListener extends android.media.AudioRouting.OnRoutingChangedListener {
        void onRoutingChanged(android.media.AudioRecord p0);
        default void onRoutingChanged(android.media.AudioRouting p0) { if (p0 instanceof AudioRecord) onRoutingChanged((AudioRecord) p0); }
    }
    // ---- end of generated nested classes
}

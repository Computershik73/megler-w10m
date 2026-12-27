package megler.media;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * What a MediaRecorder does behind its class: on Android StagefrightRecorder's, in the media server. Sound from the microphone (AudioRecord), made into
 * AAC LC (AacEncoder), into an MP4 or a 3GP file (Mp4Writer) or as ADTS, on a thread of its own from start() to stop().
 *
 * Its states and what is said in a wrong one are Android's (mediarecorder.cpp): the sources first, then the format, then the encoders. What an app does
 * not set is as there: 8000 Hz, one channel. AMR, which most apps that set little ask for, is not made here: the sound is AAC in the same 3GP
 * file, which every player plays; a file of AMR alone, Ogg, WebM, a transport stream and films are refused by prepare().
 */
public final class Recorder {
    private static final String TAG = "MediaRecorder";
    /** MediaRecorder's messages: an error (1) or a word (2) of its recorder. */
    public interface Told { void event(int what, int arg1, int arg2); }
    private static final int EVENT_ERROR = 1, EVENT_INFO = 2;
    private static final int IDLE = 0, INITIALIZED = 1, CONFIGURED = 2, PREPARED = 3, RECORDING = 4, RELEASED = 5;
    private static final String[] STATES = { "idle", "initialized", "configured", "prepared", "recording", "released" };

    private final Told mTold;
    private int mState = IDLE;
    private int mSource, mVideoSource, mFormat, mEncoder, mVideoEncoder;
    private int mRate, mChannels, mBits, mTurned;
    private long mLatitude = NOWHERE, mLongitude = NOWHERE;
    private static final long NOWHERE = Long.MIN_VALUE;
    private long mMostUs, mMostBytes;
    private ParcelFileDescriptor mFile, mNext;
    private AudioRecord mFrom;
    private Thread mThread;
    /* What the recording's thread and the app's share, under this object's lock. */
    private boolean mStop, mPaused, mLoudestAsked;
    private int mLoudest;
    private boolean mFailed;
    private long mWritten;

    public Recorder(Told told) { mTold = told; }

    private IllegalStateException wrong(String call) { return new IllegalStateException(call + " called in an invalid state: " + STATES[mState]); }

    public synchronized void setAudioSource(int source) {
        if (mState > INITIALIZED || mSource != 0 && mState != IDLE) throw wrong("setAudioSource");
        if (source < 0 || source > MediaRecorder.getAudioSourceMax() && !MediaRecorder.isSystemOnlyAudioSource(source)) throw new RuntimeException("setAudioSource failed.");
        mSource = source == 0 ? MediaRecorder.AudioSource.MIC : source;
        mState = INITIALIZED;
    }
    public synchronized void setVideoSource(int source) {
        if (mState > INITIALIZED) throw wrong("setVideoSource");
        mVideoSource = source == 0 ? MediaRecorder.VideoSource.CAMERA : source;
        mState = INITIALIZED;
    }
    public synchronized void setOutputFormat(int format) {
        if (mState != INITIALIZED) throw wrong("setOutputFormat");
        mFormat = format == 0 ? MediaRecorder.OutputFormat.THREE_GPP : format;
        mState = CONFIGURED;
    }
    public synchronized void setAudioEncoder(int encoder) {
        if (mState != CONFIGURED || mSource == 0 || mEncoder != 0) throw wrong("setAudioEncoder");
        mEncoder = encoder == 0 ? MediaRecorder.AudioEncoder.AMR_NB : encoder;
    }
    public synchronized void setVideoEncoder(int encoder) {
        if (mState != CONFIGURED || mVideoSource == 0) throw wrong("setVideoEncoder");
        mVideoEncoder = encoder;
    }
    /** A word about a film's picture: taken where Android takes it. */
    public synchronized void ofAFilm(String call) { if (mState != CONFIGURED || mVideoSource == 0) throw wrong(call); }
    public synchronized void setMaxDuration(int ms) {
        if (mState < CONFIGURED || mState > CONFIGURED) throw new RuntimeException("setMaxDuration failed.");
        mMostUs = ms <= 0 ? 0 : ms * 1000L;
    }
    public synchronized void setMaxFileSize(long bytes) {
        if (mState != CONFIGURED) throw new RuntimeException("setMaxFileSize failed.");
        mMostBytes = Math.max(0, bytes);
    }
    /** MediaRecorder's own words to the media server: "key=value". */
    public synchronized void setParameter(String pair) {
        if (mState >= PREPARED) throw wrong("setParameters");
        final int at = pair.indexOf('=');
        final String key = pair.substring(0, at), value = pair.substring(at + 1);
        switch (key) {
        case "audio-param-sampling-rate": mRate = Integer.parseInt(value); break;
        case "audio-param-number-of-channels": mChannels = Integer.parseInt(value); break;
        case "audio-param-encoding-bitrate": mBits = Integer.parseInt(value); break;
        case "video-param-rotation-angle-degrees": mTurned = Integer.parseInt(value); break;
        case "param-geotag-latitude": mLatitude = Long.parseLong(value); break;
        case "param-geotag-longitude": mLongitude = Long.parseLong(value); break;
        default: break;
        }
    }
    public synchronized void setOutputFile(FileDescriptor fd) throws IOException {
        if (mState != CONFIGURED) throw wrong("setOutputFile");
        /* (The app may close its own.) */
        close(mFile);
        mFile = ParcelFileDescriptor.dup(fd);
    }
    /** The file the recording goes on in once this one is as large as it may be. */
    public synchronized void setNextOutputFile(FileDescriptor fd) throws IOException {
        if (mState < PREPARED || mState == RELEASED) throw wrong("setNextOutputFile");
        close(mNext);
        mNext = ParcelFileDescriptor.dup(fd);
    }

    private static boolean mp4(int format) { return format == MediaRecorder.OutputFormat.MPEG_4 || format == MediaRecorder.OutputFormat.THREE_GPP; }

    public synchronized void prepare() throws IOException {
        if (mState != CONFIGURED) throw wrong("prepare");
        String no = null;
        if (mVideoSource != 0) no = "films are not recorded by Megler";
        else if (mSource == 0 || mEncoder == 0) no = "no sound's encoder was set";
        else if (!mp4(mFormat) && mFormat != MediaRecorder.OutputFormat.AAC_ADTS) no = "Megler writes MP4, 3GP and ADTS, not the format " + mFormat;
        else if (mEncoder == MediaRecorder.AudioEncoder.OPUS || mEncoder == MediaRecorder.AudioEncoder.VORBIS) no = "Megler makes AAC, not the encoder " + mEncoder;
        else if (mFile == null) no = "no file";
        if (no != null) {
            Log.w(TAG, "prepare: " + no);
            throw new IOException("prepare failed.");
        }
        final boolean amr = mEncoder == MediaRecorder.AudioEncoder.AMR_NB || mEncoder == MediaRecorder.AudioEncoder.AMR_WB;
        if (amr) Log.i(TAG, "AMR is not made by Megler: the sound is AAC in the file");
        mRate = rate(mRate > 0 ? mRate : mEncoder == MediaRecorder.AudioEncoder.AMR_WB ? 16000 : 8000);
        mChannels = Math.max(1, Math.min(2, mChannels));
        /* (AMR's few bits a second are too few for AAC.) */
        if (mBits <= 0) mBits = (int) Math.min(64000L, mRate * 3L / 2) * mChannels;
        mBits = Math.max(mBits, Math.min(24000, mRate * 3) * mChannels);
        mState = PREPARED;
    }
    /** The rate AAC has that is nearest. */
    private static int rate(int asked) {
        int best = AacEncoder.RATES[0];
        for (int r : AacEncoder.RATES) if (Math.abs(r - asked) < Math.abs(best - asked)) best = r;
        return best;
    }

    public synchronized void start() {
        if (mState != PREPARED) throw wrong("start");
        final AacEncoder encoder;
        final AudioRecord from;
        try {
            encoder = new AacEncoder(mRate, mChannels, mBits);
            final int mask = mChannels == 2 ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO;
            from = new AudioRecord(mSource, mRate, mask, AudioFormat.ENCODING_PCM_16BIT, 2 * AudioRecord.getMinBufferSize(mRate, mask, AudioFormat.ENCODING_PCM_16BIT));
            from.startRecording();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "start failed", e);
            throw new RuntimeException("start failed.", e);
        }
        mFrom = from;
        mStop = mPaused = mFailed = false;
        mWritten = 0;
        mState = RECORDING;
        mThread = new Thread(() -> record(from, encoder), "MediaRecorder");
        mThread.start();
        Log.i(TAG, "records " + mRate + " Hz, " + mChannels + " channel(s), " + mBits + " bits a second, as AAC into " + (mp4(mFormat) ? mFormat == MediaRecorder.OutputFormat.THREE_GPP ? "a 3GP file" : "an MP4 file" : "ADTS"));
    }

    /** The file, whichever it is. */
    private final class Out implements AacEncoder.Taker {
        private ParcelFileDescriptor file;
        private final AacEncoder of;
        private FileOutputStream stream;
        private Mp4Writer mp4;
        private long begins = -1, bytes;
        long last;              /* the end of what is in it, from its beginning */
        int largest;            /* of its units, in bytes */
        private final MediaFormat format;
        Out(ParcelFileDescriptor f, AacEncoder encoder) throws IOException {
            of = encoder;
            format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, encoder.rate, encoder.channels);
            format.setInteger(MediaFormat.KEY_BIT_RATE, encoder.bits);
            format.setByteBuffer("csd-0", ByteBuffer.wrap(encoder.config()));
            into(f);
        }
        void into(ParcelFileDescriptor f) throws IOException {
            file = f;
            stream = new FileOutputStream(f.getFileDescriptor());
            mp4 = null;
            if (mp4(mFormat)) { mp4 = new Mp4Writer(stream.getChannel(), mFormat == MediaRecorder.OutputFormat.THREE_GPP); mp4.add(format); }
            begins = -1;
            bytes = last = 0;
        }
        @Override public void unit(byte[] data, int size, long timeUs) throws IOException {
            if (begins < 0) begins = timeUs;
            if (mp4 != null) mp4.write(0, ByteBuffer.wrap(data), 0, size, timeUs - begins, MediaCodec.BUFFER_FLAG_KEY_FRAME);
            else {
                stream.write(adts(size));
                stream.write(data, 0, size);
                bytes += 7;
            }
            bytes += size;
            largest = Math.max(largest, size + 7);
            last = timeUs - begins + AacEncoder.FRAMES * 1000000L / of.rate;
            synchronized (Recorder.this) { mWritten += size; }
        }
        private byte[] adts(int size) {
            int rate = 0;
            for (int i = 0; i < AacEncoder.RATES.length; i++) if (AacEncoder.RATES[i] == of.rate) rate = AacEncoder.RATES.length - 1 - i;
            final int all = size + 7;
            return new byte[] { (byte) 0xff, (byte) 0xf1, (byte) (1 << 6 | rate << 2 | of.channels >> 2), (byte) ((of.channels & 3) << 6 | all >> 11), (byte) (all >> 3), (byte) ((all & 7) << 5 | 0x1f), (byte) 0xfc };
        }
        void end() throws IOException {
            try {
                if (mp4 != null) mp4.finish(mTurned, mLatitude == NOWHERE || mLongitude == NOWHERE ? null
                        : String.format(java.util.Locale.ROOT, "%+08.4f%+09.4f/", mLatitude / 10000.0, mLongitude / 10000.0));
                stream.flush();
            } finally { close(file); file = null; }
        }
    }

    private void record(AudioRecord from, AacEncoder encoder) {
        final int each = 2 * encoder.channels;
        final byte[] heard = new byte[Math.max(256, encoder.rate / 25) * each];
        Out out = null;
        long frames = 0;
        boolean approached = false;
        try {
            final ParcelFileDescriptor first;
            synchronized (this) { first = mFile; mFile = null; }
            out = new Out(first, encoder);
            for (;;) {
                synchronized (this) { if (mStop) break; }
                final int n = from.read(heard, 0, heard.length);
                if (n < 0) throw new IOException("the microphone gave " + n);
                synchronized (this) {
                    if (mStop) break;
                    if (mPaused) continue;
                    if (mLoudestAsked) for (int i = 0; i + 1 < n; i += 2) mLoudest = Math.max(mLoudest, Math.abs((short) (heard[i] & 0xff | heard[i + 1] << 8)));
                }
                encoder.put(heard, 0, n, frames * 1000000L / encoder.rate, out);
                frames += n / each;
                if (mMostUs > 0 && out.last >= mMostUs) { mTold.event(EVENT_INFO, MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED, 0); break; }
                if (mMostBytes > 0) {
                    /* (With what says where the sound is, which comes behind it in an MP4: a thousand bytes and some eight a unit. And with what the next turn may bring,
                       and what the encoder still holds as it ends: five units at most.) */
                    final long has = out.bytes + (mp4(mFormat) ? 1024 + out.bytes / 24 : 0);
                    final boolean full = has + 2 * out.largest + 3L * encoder.bits / 8 * AacEncoder.FRAMES / encoder.rate > mMostBytes;
                    if (!approached && (full || has >= mMostBytes * 9 / 10)) { approached = true; mTold.event(EVENT_INFO, MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING, 0); }
                    if (full) {
                        final ParcelFileDescriptor next;
                        synchronized (this) { next = mNext; mNext = null; }
                        if (next == null) { mTold.event(EVENT_INFO, MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED, 0); break; }
                        out.end();
                        out.into(next);
                        approached = false;
                        mTold.event(EVENT_INFO, MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED, 0);
                    }
                }
            }
            encoder.end(out);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "the recording ended", e);
            synchronized (this) { mFailed = true; }
            mTold.event(EVENT_ERROR, MediaRecorder.MEDIA_RECORDER_ERROR_UNKNOWN, 0);
        } finally {
            from.release();
            encoder.close();
            try { if (out != null) out.end(); }
            catch (IOException | RuntimeException e) { Log.w(TAG, "the file could not be finished", e); synchronized (this) { mFailed = true; } }
            Log.i(TAG, "recorded " + frames * 1000 / encoder.rate + " ms");
        }
    }

    public synchronized void pause(boolean pause) {
        if (mState != RECORDING) throw wrong(pause ? "pause" : "resume");
        mPaused = pause;
    }
    /** The loudest sample since this was last asked; 0 the first time, from when on it is watched. */
    public synchronized int maxAmplitude() {
        if (mState == RELEASED || mState == IDLE) throw wrong("getMaxAmplitude");
        final int n = mLoudest;
        mLoudest = 0;
        mLoudestAsked = true;
        return n;
    }
    public synchronized boolean recording() { return mState == RECORDING; }

    /** The recording ended and its file whole; Android's error where nothing was heard. */
    public void stop() {
        synchronized (this) { if (mState != RECORDING) throw wrong("stop"); }
        final boolean nothing = !ended();
        reset();
        if (nothing) throw new RuntimeException("stop failed: -1007");
    }
    /* The recording's thread at its end; whether there is something in the file. */
    private boolean ended() {
        final Thread t;
        synchronized (this) { mStop = true; t = mThread; mThread = null; }
        if (t != null && t != Thread.currentThread()) {
            boolean interrupted = false;
            for (;;) {
                try { t.join(10000); break; } catch (InterruptedException e) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        synchronized (this) { return mWritten > 0 && !mFailed; }
    }
    public void reset() {
        ended();
        synchronized (this) {
            if (mState == RELEASED) return;
            clear();
            mState = IDLE;
        }
    }
    public void release() {
        ended();
        synchronized (this) { clear(); mState = RELEASED; }
    }
    private void clear() {
        close(mFile);
        close(mNext);
        mFile = mNext = null;
        mFrom = null;
        mSource = mVideoSource = mFormat = mEncoder = mVideoEncoder = mRate = mChannels = mBits = mTurned = mLoudest = 0;
        mLatitude = mLongitude = NOWHERE;
        mMostUs = mMostBytes = 0;
        mLoudestAsked = false;
    }
    private static void close(ParcelFileDescriptor f) { if (f != null) try { f.close(); } catch (IOException e) { /* it is gone either way */ } }

    public synchronized android.os.PersistableBundle metrics() {
        final android.os.PersistableBundle b = new android.os.PersistableBundle();
        b.putInt(MediaRecorder.MetricsConstants.AUDIO_BITRATE, mBits);
        b.putInt(MediaRecorder.MetricsConstants.AUDIO_CHANNELS, mChannels);
        b.putInt(MediaRecorder.MetricsConstants.AUDIO_SAMPLERATE, mRate);
        return b;
    }
}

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
 * AAC LC (AacEncoder), into an MP4 or a 3GP file (Mp4Writer) or as ADTS, on a thread of its own from start() to stop(). And films: the pictures drawn on
 * the recorder's surface (surface(), which a camera session or an app's OpenGL ES draws on) or shown by the app's camera (setCamera), made into H.264, or
 * H.265 where it is asked for and Windows has an encoder of it (PictureEncoder), on a second thread, into the same file.
 *
 * Its states and what is said in a wrong one are Android's (mediarecorder.cpp): the sources first, then the format, then the encoders. What an app does
 * not set is as there: 8000 Hz, one channel; pictures of 176 x 144, 20 a second. AMR, which most apps that set little ask for, is not made here: the sound is AAC in the
 * same 3GP file, which every player plays; and H.263 and MPEG-4's older pictures are H.264. A file of AMR alone, Ogg, WebM and a transport stream are refused by prepare().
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
    private int mWidth, mHeight, mPictureRate, mPictureBits, mKeySeconds = 1;
    /* The surface the pictures are drawn on, the recorder's own or one that outlives it (persistent), and the app's camera. */
    private android.view.Surface mSurface;
    private ReaderTexture mReader;
    private boolean mPersistent;
    private android.hardware.Camera mCamera;
    private Thread mFilmThread;
    private long mLatitude = NOWHERE, mLongitude = NOWHERE;
    private static final long NOWHERE = Long.MIN_VALUE;
    private long mMostUs, mMostBytes;
    private ParcelFileDescriptor mFile, mNext;
    private AudioRecord mFrom;
    /** Its microphone's session, the same for all it records: what AudioManager's callbacks know its recordings by. */
    public final int session = android.media.AudioManager.meglerNewSession();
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
        // (Android's audio service refuses the recorder of an app without the permission as it is told where the sound is to come from.)
        if (megler.Permissions.use("android.permission.RECORD_AUDIO") == megler.Permissions.DENIED) throw new RuntimeException("setAudioSource failed.");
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
    public synchronized void setVideoSize(int width, int height) {
        if (mState != CONFIGURED || mVideoSource == 0) throw wrong("setVideoSize");
        if (width <= 0 || height <= 0) throw new RuntimeException("setVideoSize failed.");
        mWidth = width;
        mHeight = height;
    }
    public synchronized void setVideoFrameRate(int rate) {
        if (mState != CONFIGURED || mVideoSource == 0) throw wrong("setVideoFrameRate");
        if (rate <= 0) throw new RuntimeException("setVideoFrameRate failed.");
        mPictureRate = rate;
    }
    public synchronized void setCamera(android.hardware.Camera camera) { mCamera = camera; }
    /** A surface of MediaCodec.createPersistentInputSurface's, to be drawn on instead of the recorder's own. */
    public synchronized void setInputSurface(android.view.Surface s) {
        if (mState >= PREPARED) throw wrong("setInputSurface");
        if (!(s.meglerTexture instanceof ReaderTexture)) throw new IllegalArgumentException("not a PersistentSurface");
        mSurface = s;
        mReader = (ReaderTexture) s.meglerTexture;
        mPersistent = true;
    }
    /** What the pictures are drawn on: from prepare() to stop(). */
    public synchronized android.view.Surface surface() {
        if (mVideoSource != MediaRecorder.VideoSource.SURFACE || mState != PREPARED && mState != RECORDING || mPersistent) throw new IllegalStateException("getSurface called in an invalid state: " + STATES[mState]);
        return mSurface;
    }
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
        case "video-param-encoding-bitrate": mPictureBits = Integer.parseInt(value); break;
        case "video-param-i-frames-interval": mKeySeconds = Integer.parseInt(value); break;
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
        final boolean film = mVideoSource != 0;
        if (film && !mp4(mFormat)) no = "a film is written as MP4 or 3GP, not in the format " + mFormat;
        else if (film && !PictureEncoder.limits(mime(), new int[4])) no = "there is no encoder of pictures here";
        else if (film && mVideoSource == MediaRecorder.VideoSource.CAMERA && mCamera == null) no = "no camera was set";
        else if (film && mSource == 0) { if (mFile == null) no = "no file"; }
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
        if (film) {
            if (mWidth <= 0) { mWidth = 176; mHeight = 144; }
            if (mPictureRate <= 0) mPictureRate = mVideoSource == MediaRecorder.VideoSource.CAMERA ? 30 : 20;
            if (mPictureBits <= 0) mPictureBits = Math.max(192000, mWidth * mHeight * 3);
            if (mReader == null) {
                mReader = ReaderTexture.of(mWidth, mHeight, 0x23 /* YUV_420_888 */, 3 /* read often */, PICTURES, null);
                mSurface = new android.view.Surface(mReader);
            } else mReader.setDefaultBufferSize(mWidth, mHeight);
        }
        mState = PREPARED;
    }
    private static final int PICTURES = 5;
    /** What the pictures are made into. */
    private String mime() {
        return mVideoEncoder == MediaRecorder.VideoEncoder.HEVC && PictureEncoder.limits(MediaFormat.MIMETYPE_VIDEO_HEVC, new int[4]) ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC;
    }
    /** The rate AAC has that is nearest. */
    private static int rate(int asked) {
        int best = AacEncoder.RATES[0];
        for (int r : AacEncoder.RATES) if (Math.abs(r - asked) < Math.abs(best - asked)) best = r;
        return best;
    }

    /** What it records from the microphone now, or null. */
    public synchronized android.media.AudioRecordingConfiguration activeRecording() { return mFrom == null ? null : mFrom.getActiveRecordingConfiguration(); }

    public synchronized void start() {
        if (mState != PREPARED) throw wrong("start");
        AacEncoder encoder = null;
        AudioRecord from = null;
        PictureEncoder pictures = null;
        final Out out;
        try {
            if (mVideoSource != 0) pictures = new PictureEncoder(mime(), mWidth & ~1, mHeight & ~1, mPictureRate, mPictureBits, mKeySeconds < 0 ? 0 : Math.max(1, mKeySeconds * mPictureRate), false);
            if (mSource != 0) {
                encoder = new AacEncoder(mRate, mChannels, mBits);
                final int mask = mChannels == 2 ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO;
                from = new AudioRecord(new android.media.AudioAttributes.Builder().setInternalCapturePreset(mSource).build(),
                    new AudioFormat.Builder().setSampleRate(mRate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                    2 * AudioRecord.getMinBufferSize(mRate, mask, AudioFormat.ENCODING_PCM_16BIT), session);
                from.startRecording();
            }
            out = new Out(mFile, encoder, pictures);
            mFile = null;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "start failed", e);
            if (pictures != null) pictures.close();
            if (encoder != null) encoder.close();
            if (from != null) from.release();
            throw new RuntimeException("start failed.", e);
        }
        mFrom = from;
        mStop = mPaused = mFailed = false;
        mWritten = 0;
        mBegan = System.nanoTime();
        mPausedNs = 0;
        mState = RECORDING;
        final AacEncoder sound = encoder;
        final AudioRecord microphone = from;
        if (sound != null) {
            mThread = new Thread(() -> record(microphone, sound, out), "MediaRecorder");
            mThread.start();
        }
        if (pictures != null) {
            final PictureEncoder film = pictures;
            mReader.told(this::drawn);
            mFilmThread = new Thread(() -> film(film, out), "MediaRecorder film");
            mFilmThread.start();
            if (mVideoSource == MediaRecorder.VideoSource.CAMERA) {
                /* (An app may stop the preview before unlocking the camera for the recorder, as OpenCamera does: the recorder takes over the preview as Android's does.) */
                if (!mCamera.previewEnabled()) mCamera.startPreview();
                mCamera.meglerRecords(mReader);
            }
            Log.i(TAG, "records a film of " + mWidth + "x" + mHeight + ", " + mPictureRate + " pictures and " + mPictureBits + " bits a second, as " + pictures.mime + (sound == null ? ", without sound" : ""));
            if (sound == null) return;
        }
        Log.i(TAG, "records " + mRate + " Hz, " + mChannels + " channel(s), " + mBits + " bits a second, as AAC into " + (mp4(mFormat) ? mFormat == MediaRecorder.OutputFormat.THREE_GPP ? "a 3GP file" : "an MP4 file" : "ADTS"));
    }

    /* When the recording began, and how long it has been paused since; when the pause it is in now began. */
    private long mBegan, mPausedNs, mPausedAt;
    private final Object mDrawn = new Object();
    private boolean mCame;
    private void drawn() { synchronized (mDrawn) { mCame = true; mDrawn.notifyAll(); } }

    /** The file, whichever it is: the sound's thread and the film's write into it, and the last of them to end finishes it. */
    private final class Out implements AacEncoder.Taker {
        private ParcelFileDescriptor file;
        private final AacEncoder of;
        private FileOutputStream stream;
        private Mp4Writer mp4;
        private long begins = -1, bytes;
        long last;              /* the end of what is in it, from its beginning */
        int largest;            /* of its units, in bytes */
        private final MediaFormat format;
        private final PictureEncoder film;
        private int filmed = -1;        /* the film's track, once its first unit has come */
        private int writers;            /* the threads that still write */
        Out(ParcelFileDescriptor f, AacEncoder encoder, PictureEncoder pictures) throws IOException {
            of = encoder;
            film = pictures;
            writers = (encoder != null ? 1 : 0) + (pictures != null ? 1 : 0);
            format = encoder != null ? MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, encoder.rate, encoder.channels) : null;
            if (encoder != null) {
                format.setInteger(MediaFormat.KEY_BIT_RATE, encoder.bits);
                format.setByteBuffer("csd-0", ByteBuffer.wrap(encoder.config()));
            }
            into(f);
        }
        /** One of the film's units, with the time since the recording began. */
        synchronized void picture(byte[] data, long timeUs, boolean key) throws IOException {
            if (filmed < 0) {
                final MediaFormat f = MediaFormat.createVideoFormat(film.mime, film.width, film.height);
                final ByteBuffer[] csd = film.csd();
                for (int i = 0; i < csd.length; i++) f.setByteBuffer("csd-" + i, csd[i]);
                filmed = mp4.add(f);
            }
            mp4.write(filmed, ByteBuffer.wrap(data), 0, data.length, timeUs, key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            bytes += data.length;
            largest = Math.max(largest, data.length);
            if (of == null) last = timeUs;
            synchronized (Recorder.this) { mWritten += data.length; }
        }
        synchronized boolean ends() { return --writers == 0; }
        void into(ParcelFileDescriptor f) throws IOException {
            file = f;
            stream = new FileOutputStream(f.getFileDescriptor());
            mp4 = null;
            if (mp4(mFormat)) { mp4 = new Mp4Writer(stream.getChannel(), mFormat == MediaRecorder.OutputFormat.THREE_GPP); if (format != null) mp4.add(format); }
            begins = -1;
            bytes = last = 0;
        }
        @Override public synchronized void unit(byte[] data, int size, long timeUs) throws IOException {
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
            } finally {
                try { stream.close(); } catch (IOException ignored) { }
                close(file); file = null;
            }
        }
    }

    /*
     * The film's thread: the pictures in the order they were drawn, each at its time since the recording began, without what it was paused for. An app's own times
     * (eglPresentationTimeANDROID) may count from anywhere: they are taken from the first on, which is where the clock stood as it came.
     */
    private void film(PictureEncoder pictures, Out out) {
        final PictureEncoder.Taker to = out::picture;
        final long[] about = new long[3];
        long first = Long.MIN_VALUE, moved = 0, last = -1, from = 0;
        int n = 0;
        try {
            for (;;) {
                final long image = mReader.take(false, about);
                if (image > 0) {
                    try {
                        final long now = System.nanoTime(), paused;
                        final boolean skip;
                        synchronized (this) { skip = mPaused || mStop; paused = mPausedNs; }
                        if (skip) continue;
                        if (first == Long.MIN_VALUE) { first = about[2]; moved = now - mBegan; }
                        final long time = Math.max(last + 1, (about[2] - first + moved - paused) / 1000);
                        last = time;
                        if (n++ == 0) from = time;
                        pictures.put(image, time, to);
                    } finally { ReaderTexture.giveBack(image); }
                    if (out.of == null && full(out, last - from)) break;
                    continue;
                }
                synchronized (this) { if (mStop) break; }
                synchronized (mDrawn) {
                    if (!mCame) try { mDrawn.wait(100); } catch (InterruptedException e) { /* (nobody interrupts it) */ }
                    mCame = false;
                }
            }
            pictures.end(to);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "the film ended", e);
            synchronized (this) { mFailed = true; }
            mTold.event(EVENT_ERROR, MediaRecorder.MEDIA_RECORDER_ERROR_UNKNOWN, 0);
        } finally {
            pictures.close();
            over(out);
            Log.i(TAG, "filmed " + n + " pictures, to " + last / 1000 + " ms");
        }
    }
    /** A film without sound at the length or the size it may have: `at` from its first picture on, where the file begins, as Android counts it, however long after the start that came. */
    private boolean full(Out out, long at) {
        if (mMostUs > 0 && at >= mMostUs) { mTold.event(EVENT_INFO, MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED, 0); return true; }
        if (mMostBytes > 0 && out.bytes + 4096 + 2L * out.largest > mMostBytes) { mTold.event(EVENT_INFO, MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED, 0); return true; }
        return false;
    }
    /** One of the threads that write has ended: the last of them finishes the file. */
    private void over(Out out) {
        if (!out.ends()) return;
        try { out.end(); }
        catch (IOException | RuntimeException e) { Log.w(TAG, "the file could not be finished", e); synchronized (this) { mFailed = true; } }
    }

    private void record(AudioRecord from, AacEncoder encoder, Out out) {
        final int each = 2 * encoder.channels;
        final byte[] heard = new byte[Math.max(256, encoder.rate / 25) * each];
        long frames = 0;
        boolean approached = false;
        try {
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
                        /* (A film goes on in no other file: that would have to begin with a picture that stands alone.) */
                        synchronized (this) { next = out.film == null ? mNext : null; if (next != null) mNext = null; }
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
            over(out);
            Log.i(TAG, "recorded " + frames * 1000 / encoder.rate + " ms");
        }
    }

    public synchronized void pause(boolean pause) {
        if (mState != RECORDING) throw wrong(pause ? "pause" : "resume");
        if (pause && !mPaused) mPausedAt = System.nanoTime();
        else if (!pause && mPaused) mPausedNs += System.nanoTime() - mPausedAt;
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
        final Thread[] all;
        synchronized (this) {
            mStop = true;
            all = new Thread[] { mThread, mFilmThread };
            mThread = mFilmThread = null;
            if (all[1] != null && mCamera != null) mCamera.meglerRecords(null);
        }
        drawn();
        for (Thread t : all) {
            if (t == null || t == Thread.currentThread()) continue;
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
        if (mReader != null) mReader.told(null);
        if (mReader != null && !mPersistent) mReader.close();
        mReader = null;
        mSurface = null;
        mPersistent = false;
        mCamera = null;
        mWidth = mHeight = mPictureRate = mPictureBits = 0;
        mKeySeconds = 1;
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

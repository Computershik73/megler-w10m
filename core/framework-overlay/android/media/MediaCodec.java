// Overlay of core/framework/src/android/media/MediaCodec.java (tools/build-framework.sh).
// It differs in when an input buffer is handed back: not while as many outputs as a decoder has buffers for wait to be
// released (PENDING_VIDEO pictures, PENDING_AUDIO blocks of sound); it is held, and handed back (to dequeueInputBuffer,
// or to Callback.onInputBufferAvailable) when releaseOutputBuffer brings the outputs waiting below that again.
//
// Why. The original hands an input buffer back as soon as queueInputBuffer has decoded it, whatever has come out, so the
// decoder never fills. Android's decoders do fill: an input buffer stays the decoder's until the decoder has room for what
// it makes, and players pace themselves by it. ExoPlayer feeds a renderer for as long as dequeueInputBuffer gives it a
// buffer and its source has samples, and its source holds up to fifty seconds: given buffers without end, it decodes
// everything loaded in one turn of its loop -- seconds of decoding in a call that is meant to take milliseconds, and every
// picture kept until its time to be shown (at 720p, 1.4 MB each). The NDK's decoder in this layer (core/src/ndk/mg_media.c)
// learned the same from Unity, which played a film's whole sound in its first seconds. It differs too in where a video
// frame goes for a SurfaceTexture's Surface (drawSurfaceTexture: the texture's front buffer at the picture's own size, or,
// for a picture decoded on the graphics processor, the texture's frame there, MediaCodecNative.showFrame), and in saying
// INFO_OUTPUT_BUFFERS_CHANGED when its output slots grow (mBuffersChanged), and in handing AAC's DRC keys to the decoder
// (MediaCodecNative.setDrc, for libxaac's: core/src/xaac/mg_xaac.h), and in saying of Opus' sound, before any is there, that it
// is 48000 Hz, as it comes out (core/src/opus/mg_opus.h), and in saying each decoder's hand-overs in the log
// (meglerSay: configured, started, flushed, its output surface changed, stopped, released), and in keeping which buffers
// are the app's, as Android's MediaCodec does (BufferInfo.mOwnedByClient there): an input buffer is the app's from
// dequeueInputBuffer or onInputBufferAvailable until it queues it, an output from dequeueOutputBuffer or
// onOutputBufferAvailable until it releases it, and a flush or a stop makes every buffer the codec's again -- one the app
// queues or releases that is not its own is refused (CodecException, -EACCES), and a flush waits for a sample being
// decoded and lets nothing queued before it reach the decoder or the app after it. Plain sound, the telephone's and FLAC,
// which every phone decodes, are decoded in Java (megler.media.Sounds), and what a format says an encoder put before the
// sound and behind it (encoder-delay, encoder-padding, as MediaExtractor tells them) is left out of what is given to the
// app, as Android's MediaCodec leaves it out. And sound is encoded, as AAC LC alone (megler.media.AacEncoder): c2.android.aac.encoder;
// and pictures, as H.264 and, where Windows has an encoder of it, H.265 (megler.media.PictureEncoder), from the app's own bytes or
// from what is drawn on the encoder's surface (createInputSurface), on the thread a decoder's pictures are decoded on.
// Everything else is the original's, unchanged.
package android.media;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;

/**
 * A decoder (megler.MediaCodecNative). Input is decoded as it is queued, on the queuing thread; outputs wait in order for
 * dequeueOutputBuffer, or go to the Callback on its handler (the async mode ExoPlayer uses). A video frame released with render
 * is drawn into the output Surface (a SurfaceView's software buffer), scaled to it; to a SurfaceTexture's Surface it goes at its
 * own size, as a decoder's buffers do on Android, for the consumer to scale (drawSurfaceTexture). Encoders of AAC, H.264 and HEVC; no DRM.
 */
@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public final class MediaCodec {
    public static final int BUFFER_FLAG_CODEC_CONFIG = 2;
    public static final int BUFFER_FLAG_DECODE_ONLY = 32;
    public static final int BUFFER_FLAG_END_OF_STREAM = 4;
    public static final int BUFFER_FLAG_KEY_FRAME = 1;
    public static final int BUFFER_FLAG_MUXER_DATA = 16;
    public static final int BUFFER_FLAG_PARTIAL_FRAME = 8;
    public static final int BUFFER_FLAG_SYNC_FRAME = 1;
    public static final int CONFIGURE_FLAG_DETACHED_SURFACE = 8;
    public static final int CONFIGURE_FLAG_ENCODE = 1;
    public static final int CONFIGURE_FLAG_USE_BLOCK_MODEL = 2;
    public static final int CONFIGURE_FLAG_USE_CRYPTO_ASYNC = 4;
    public static final int CRYPTO_MODE_AES_CBC = 2;
    public static final int CRYPTO_MODE_AES_CTR = 1;
    public static final int CRYPTO_MODE_UNENCRYPTED = 0;
    public static final int INFO_OUTPUT_BUFFERS_CHANGED = -3;
    public static final int INFO_OUTPUT_FORMAT_CHANGED = -2;
    public static final int INFO_TRY_AGAIN_LATER = -1;
    public static final java.lang.String PARAMETER_KEY_HDR10_PLUS_INFO = "hdr10-plus-info";
    public static final java.lang.String PARAMETER_KEY_LOW_LATENCY = "low-latency";
    public static final java.lang.String PARAMETER_KEY_OFFSET_TIME = "time-offset-us";
    public static final java.lang.String PARAMETER_KEY_QP_OFFSET_MAP = "qp-offset-map";
    public static final java.lang.String PARAMETER_KEY_QP_OFFSET_RECTS = "qp-offset-rects";
    public static final java.lang.String PARAMETER_KEY_REQUEST_SYNC_FRAME = "request-sync";
    public static final java.lang.String PARAMETER_KEY_SUSPEND = "drop-input-frames";
    public static final java.lang.String PARAMETER_KEY_SUSPEND_TIME = "drop-start-time-us";
    public static final java.lang.String PARAMETER_KEY_TUNNEL_PEEK = "tunnel-peek";
    public static final java.lang.String PARAMETER_KEY_VIDEO_BITRATE = "video-bitrate";
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT = 1;
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING = 2;
    /* ST_FLUSHED: flushed in the asynchronous mode, until start() (Android's FLUSHED): no callbacks, no buffer the app's. */
    private static final int INPUTS = 8, ST_UNINITIALIZED = 0, ST_CONFIGURED = 1, ST_RUNNING = 2, ST_RELEASED = 3, ST_FLUSHED = 4;
    /** Android's status for a buffer that is not the app's (MediaCodec::onQueueInputBuffer, onReleaseOutputBuffer): -EACCES. */
    private static final int ERROR_NOT_OWNED = -13;
    /** Outputs that may wait to be released before input buffers are held back: what a phone's decoders have buffers for. */
    private static final int PENDING_VIDEO = 8, PENDING_AUDIO = 16;
    /** Input buffers decoded while too many outputs waited: handed back as outputs are released. */
    private final ArrayDeque<Integer> mHeldInputs = new ArrayDeque<>();
    /**
     * (w, h: a picture's own size, which may be another one than the newest's. format: what the output is of; null at the stream's
     * end. when: the time the app gave it, or its own; due: when it is shown.)
     */
    private static final class Out { int index = -1; long pts; int flags, size, w, h; long frame, when, due; ByteBuffer data; boolean owned; MediaFormat format; }
    /*
     * Pictures are decoded on a thread of the codec's own, as Android's are in its codec's process: queueInputBuffer returns at once.
     * Decoded where they were queued, a picture of 1080p held the app's player up for some 14 ms on an HP Elite x3 (a software
     * decoder's twice that), several of them one after another when a player fills its input buffers, and pictures already decoded
     * waited past their time meanwhile: YouTube dropped 11 of 60 a second. The thread waits while as many outputs as a decoder has
     * buffers for are not released. It comes with a sample (meglerDecoderOn) and goes when it had nothing to do for a while, none to
     * decode or no room, so that a codec its app has forgotten is still collected; an output released brings it back.
     */
    /* (index: -1 for a picture from an encoder's surface, and for that one's end; image: that picture, the reader's.) */
    private static final class In { int index, gen, flags; long pts, image; byte[] data; }
    private final ArrayDeque<In> mWork = new ArrayDeque<>();
    private Thread mDecoder;
    private static final long DECODER_RESTS_MS = 5000;
    /*
     * And a picture released with the time it is to be seen at (releaseOutputBuffer(int, long)) is shown then, on a thread of its
     * own, as Android's surface does it. Players hand their pictures over up to 50 ms ahead of their time, and as their own loop
     * comes round: shown as they came, two of a film's pictures met in one turn of the screen and the next turn had none. It is
     * for what is on the screen, a SurfaceView's surface and a TextureView's; whoever else reads a surface gets each at once.
     * Until it is shown it is one of the outputs the decoder has no room for.
     */
    private final ArrayDeque<Out> mTimed = new ArrayDeque<>();
    private final Object mTimes = new Object();
    private Thread mShower;
    private int mShowing;
    private boolean mGone;
    /** Held while a picture is put on the surface: a surface taken away (setOutputSurface, a flush, a release) is let go of by then. */
    private final Object mShowLock = new Object();
    private static final long SHOWN_AT_ONCE_NS = 2000000, NO_TIME_NS = 1000000000;
    /* Which input buffers are the app's now (dequeued, or handed to onInputBufferAvailable, and not queued since). */
    private final boolean[] mInOwned = new boolean[INPUTS];
    /*
     * Held while a sample is decoded (queueInputBuffer) and while the decoder is flushed, stopped, reset or let go: a flush
     * waits for a sample being decoded, and a sample queued before a flush (from another thread, with a buffer that was the
     * app's then) is not given to the decoder after it. TikTok Lite's player flushes its H.265 decoder on one thread to play
     * the next clip on it while its other threads still queue and release; here the flush made the shell's decoder anew
     * (some 100 ms to 1 s), and a sample of the clip before, or one of its outputs released late, could land on the next
     * clip's decoder -- the next clip then never showed a picture (0.1.0.916, at a swipe).
     */
    private final Object mDecodeLock = new Object();
    private final String mName, mMime;
    private final boolean mVideo;
    private long mNative;
    /* Decoded here, not by the phone's decoders. */
    private megler.media.Sounds mSounds;
    /* An encoder, of sound or of pictures (mFilms), with what makes its units from configure on, and whether the stream's configuration has gone out. */
    private boolean mEncodes, mFilms, mConfigOut;
    private megler.media.AacEncoder mEncoder;
    private megler.media.PictureEncoder mPictures;
    /* How an app's bytes lie in an input buffer of an encoder of pictures (PictureEncoder.UV, APART), or -1: its pictures come from its surface alone. */
    private int mOrder;
    /* The encoder's surface: its pictures wait there until the codec runs and has room, and go into the encoder in their order. */
    private Surface mFrom;
    private megler.media.ReaderTexture mReader;
    private boolean mFromEnds, mDropped;
    private static final int READER_PICTURES = 5, READER_WAITS = 3;
    private int mState = ST_UNINITIALIZED, mGeneration, mScaling = VIDEO_SCALING_MODE_SCALE_TO_FIT;
    private final Object mLock = new Object();
    private Surface mSurface;
    private MediaFormat mInputFormat, mOutputFormat;
    private ByteBuffer[] mInputs;
    private final ArrayDeque<Integer> mFreeInputs = new ArrayDeque<>();
    private final ArrayDeque<Out> mQueue = new ArrayDeque<>();
    private Out[] mSlots = new Out[16];
    /* The slots grew since an output was last dequeued: INFO_OUTPUT_BUFFERS_CHANGED comes first, for an app that keeps
       getOutputBuffers()'s array (TikTok Lite's player, which held more than sixteen outputs and indexed its array of
       sixteen with 16 and 17: ArrayIndexOutOfBoundsException, and its next video never played). */
    private boolean mBuffersChanged;
    /* The output format the app was told last (INFO_OUTPUT_FORMAT_CHANGED): told anew before the first output that is of another one. */
    private MediaFormat mToldFormat;
    private int mOutW, mOutH, mRate, mChannels;
    private Callback mCallback; private Handler mCallbackHandler;
    private OnFrameRenderedListener mRendered; private Handler mRenderedHandler;
    private Bitmap mFrame;
    /* The frames handed to a SurfaceTexture, three in turn (drawSurfaceTexture). */
    private final Bitmap[] mTextureFrames = new Bitmap[3];
    private int mTextureNext;
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final long[] mInfo = new long[3];
    /*
     * Each decoder's hand-overs said in the log (MeglerMedia): configured (where its output goes, sync or async), started,
     * flushed, its output surface changed, stopped, released -- with what it holds then: outputs the app has not released,
     * input buffers held back for them, the samples and outputs so far. A player that stops for good at a swipe (TikTok Lite,
     * 0.1.0.916: the next clip never started, nothing said why) shows there which decoder was handed what, and what it was
     * still waiting for. A few lines a clip; at most 3000 a run.
     */
    private static final java.util.concurrent.atomic.AtomicInteger sMeglerNo = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger sMeglerSaid = new java.util.concurrent.atomic.AtomicInteger();
    private final int mMeglerNo = sMeglerNo.incrementAndGet();
    private long mMeglerQueued, mMeglerOut, mMeglerRendered;
    private void meglerSay(String what) {
        if (sMeglerSaid.incrementAndGet() > 3000) return;
        int pending, held;
        long queued, out, rendered;
        synchronized (mLock) { pending = pendingOutputs(); held = mHeldInputs.size(); queued = mMeglerQueued; out = mMeglerOut; rendered = mMeglerRendered; }
        android.util.Log.i("MeglerMedia", "codec #" + mMeglerNo + " (" + mMime + "): " + what + "; " + queued + " samples in, " + out + " outputs out ("
            + rendered + " rendered), " + pending + " not released by the app, " + held + " input buffers held back for them; on "
            + Thread.currentThread().getName());
    }
    /** What a surface is, for the log: a TextureView's texture, a SurfaceView's, another texture of the app's (and its class), or none. */
    static String meglerSurface(Surface s) {
        if (s == null) return "no surface";
        String own = s.getClass() == Surface.class ? "" : " (a " + s.getClass().getName() + ")";
        String valid = s.isValid() ? "" : ", not valid";
        android.graphics.SurfaceTexture t = s.meglerTexture;
        if (t instanceof megler.media.ReaderTexture) return "the surface of an image reader @" + Integer.toHexString(System.identityHashCode(t)) + own + valid;
        if (t != null) {
            android.view.View v = t.meglerView;
            return "the surface of texture @" + Integer.toHexString(System.identityHashCode(t)) + own + (v != null ? ", shown by a " + v.getClass().getName() : ", shown by no view")
                + valid;
        }
        if (s.meglerView != null) return "the surface of a " + s.meglerView.getClass().getName() + own + valid;
        return "a surface of no view" + own + valid;
    }

    private MediaCodec(String name, String mime) throws IOException {
        mName = name; mMime = mime; mVideo = mime.startsWith("video/");
        if (megler.media.Sounds.are(mime)) { mSounds = new megler.media.Sounds(mime); return; }
        mNative = megler.MediaCodecNative.create(mime);
        if (mNative == 0) throw new IOException("Failed to initialize " + name + ", error 0xfffffff4");
    }
    private MediaCodec(String name, String mime, boolean encoder) { mName = name; mMime = mime; mVideo = false; mEncodes = encoder; mFilms = mime.startsWith("video/"); }
    protected MediaCodec() { mName = ""; mMime = ""; mVideo = false; }
    public static MediaCodec createByCodecName(String name) throws IOException {
        MediaCodecInfo i = MediaCodecList.getInfoFor(name);
        if (i == null) throw new IllegalArgumentException("Failed to initialize " + name + ", error 0xfffffffe");
        return i.isEncoder() ? new MediaCodec(name, i.getSupportedTypes()[0], true) : new MediaCodec(name, i.getSupportedTypes()[0]);
    }
    public static MediaCodec createByCodecNameForClient(String name, int pid, int uid) throws IOException { return createByCodecName(name); }
    public static MediaCodec createDecoderByType(String type) throws IOException {
        if (type == null) throw new NullPointerException();
        for (MediaCodecInfo i : MediaCodecList.infos()) if (!i.isEncoder()) for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(type)) return new MediaCodec(i.getName(), t);
        throw new IOException("Failed to create a decoder for " + type + " (Megler decodes H.264, HEVC, VP9, VP8, AAC, MP3, Opus, FLAC, G.711 and plain sound)");
    }
    public static MediaCodec createEncoderByType(String type) throws IOException {
        if (type == null) throw new NullPointerException();
        for (MediaCodecInfo i : MediaCodecList.infos()) if (i.isEncoder()) for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(type)) return new MediaCodec(i.getName(), t, true);
        throw new IOException("Failed to create an encoder for " + type + " (Megler encodes AAC, and H.264 and HEVC where Windows does)");
    }
    /** A surface of no codec yet, for setInputSurface, for one encoder after another. */
    public static Surface createPersistentInputSurface() { return new Surface(meglerReader(16, 16)); }
    private static megler.media.ReaderTexture meglerReader(int width, int height) {
        return megler.media.ReaderTexture.of(width, height, 0x23 /* YUV_420_888: luma and colours, as an encoder takes them */, 3 /* read often */, READER_PICTURES, null);
    }
    public static java.util.List getGloballyAvailableResources() { return new java.util.ArrayList(); }
    public static android.media.Image mapHardwareBuffer(android.hardware.HardwareBuffer b) { return null; }

    private static byte[] bytes(ByteBuffer b) {
        if (b == null) return null;
        ByteBuffer d = b.duplicate(); d.position(0); d.limit(b.limit());
        byte[] r = new byte[d.remaining()]; d.get(r); return r;
    }
    public void configure(MediaFormat format, Surface surface, MediaCrypto crypto, int flags) {
        synchronized (mLock) {
            if (mState != ST_UNINITIALIZED) throw new IllegalStateException("configure in state " + mState);
            if (((flags & CONFIGURE_FLAG_ENCODE) != 0) != mEncodes)
                throw new CodecException(0xffffffea, mName + (mEncodes ? " is an encoder, and is configured without CONFIGURE_FLAG_ENCODE" : " is no encoder"));
            MediaFormat f = format != null ? new MediaFormat(format) : new MediaFormat();
            if (mFilms && mEncodes) { meglerFilms(f); return; }
            if (mEncodes) { meglerEncodes(f); return; }
            mInputFormat = f; mSurface = surface;
            mOutputArray = null;
            mTurn = mVideo ? megler.media.Turn.of(f) : 0;
            mNoSurface = mVideo && surface == null && (flags & CONFIGURE_FLAG_DETACHED_SURFACE) == 0;
            int w = f.getInteger(MediaFormat.KEY_WIDTH, 0), h = f.getInteger(MediaFormat.KEY_HEIGHT, 0);
            int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0);
            if (MediaFormat.MIMETYPE_AUDIO_AAC.equalsIgnoreCase(mMime)) {
                // AAC's DRC keys, as Android's AAC decoders take them (libxaac's applies them: core/src/xaac/mg_xaac.h).
                int none = Integer.MIN_VALUE;
                megler.MediaCodecNative.setDrc(mNative, f.getInteger("aac-target-ref-level", none), f.getInteger("aac-encoded-target-level", none),
                    f.getInteger("aac-drc-cut-level", none), f.getInteger("aac-drc-boost-level", none), f.getInteger("aac-drc-heavy-compression", none),
                    f.getInteger("aac-drc-effect-type", none));
            }
            if (mSounds != null) {
                try { mSounds.configure(f); } catch (IOException | RuntimeException e) { throw new CodecException(0x80001000, "the codec refused the format " + format + ": " + e); }
                rate = mSounds.rate; ch = mSounds.channels;
            } else if (!megler.MediaCodecNative.configure(mNative, w, h, rate, ch, bytes(f.getByteBuffer("csd-0")), bytes(f.getByteBuffer("csd-1")), bytes(f.getByteBuffer("csd-2"))))
                throw new CodecException(0x80001000, "the codec refused the format " + format);
            mFront = Math.max(0, f.getInteger("encoder-delay", 0)); mBack = Math.max(0, f.getInteger("encoder-padding", 0)); mSaidRate = rate; mWaits = null;
            int max = f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0);
            if (max <= 0) max = mVideo ? Math.max(1 << 20, w * h * 3 / 2) : 1 << 16;
            mInputs = new ByteBuffer[INPUTS];
            for (int i = 0; i < INPUTS; i++) mInputs[i] = ByteBuffer.allocateDirect(max).order(ByteOrder.nativeOrder());
            if (mVideo) {
                int s = megler.MediaCodecNative.size(mNative);
                mOutW = s > 0 ? s >>> 16 : w; mOutH = s > 0 ? s & 0xffff : h;
                mOutputFormat = videoFormat(mOutW, mOutH);
            } else {
                mRate = rate > 0 ? rate : 44100; mChannels = ch > 0 ? ch : 2;
                if (MediaFormat.MIMETYPE_AUDIO_OPUS.equalsIgnoreCase(mMime)) {
                    // (Opus comes out at 48000 Hz whatever rate the format says the stream was made from, in as many channels as its head says.)
                    mRate = 48000;
                    final byte[] head = bytes(f.getByteBuffer("csd-0"));
                    // (And the decoder leaves out what the head says is before the sound: an MP4's edit list says the same again, as an encoder's delay.)
                    if (head != null) mFront = 0;
                    if (head != null && head.length >= 19 && head[0] == 'O' && head[9] > 0) mChannels = head[9];
                }
                mOutputFormat = audioFormat(mRate, mChannels);
            }
            mState = ST_CONFIGURED;
        }
        meglerSay("configured, " + (mVideo ? mOutW + "x" + mOutH + ", its pictures to " + meglerSurface(surface) : mRate + " Hz, " + mChannels + " channels")
            + (mCallback != null ? ", its buffers through a callback on " + meglerLooperName(mCallbackHandler) : ""));
    }
    /*
     * An encoder's configure, with mLock held: the rate, the channels and the bits a second, which Android wants of each. HE-AAC asked for
     * (aac-profile) is made as AAC LC, and the stream says so of itself. An input buffer has room for 2048 samples of two channels, or
     * for what the app says it will put into one.
     */
    private void meglerEncodes(MediaFormat f) {
        final int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0), channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0), bits = f.getInteger(MediaFormat.KEY_BIT_RATE, 0);
        if (bits <= 0) throw new CodecException(0xffffffea, "an encoder wants the bit rate: " + f);
        try { mEncoder = new megler.media.AacEncoder(rate, channels, bits); }
        catch (IOException e) { throw new CodecException(0xffffffea, "the codec refused the format " + f + ": " + e.getMessage()); }
        mRate = rate; mChannels = channels; mConfigOut = false; mOutputArray = null; mSurface = null;
        mInputFormat = MediaFormat.createAudioFormat("audio/raw", rate, channels);
        mInputFormat.setInteger("pcm-encoding", AudioFormat.ENCODING_PCM_16BIT);
        mInputFormat.setInteger(MediaFormat.KEY_BIT_RATE, bits);
        final MediaFormat o = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels);
        o.setInteger(MediaFormat.KEY_BIT_RATE, bits);
        o.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        o.setByteBuffer("csd-0", ByteBuffer.wrap(mEncoder.config()));
        mOutputFormat = o;
        final int max = Math.max(8192, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0));
        mInputs = new ByteBuffer[INPUTS];
        for (int i = 0; i < INPUTS; i++) mInputs[i] = ByteBuffer.allocateDirect(max).order(ByteOrder.nativeOrder());
        mState = ST_CONFIGURED;
        meglerSay("configured to encode, " + rate + " Hz, " + channels + " channels, " + bits + " bits a second");
    }
    /*
     * An encoder of pictures' configure, with mLock held. Android wants the size, the colours' form, the bits and the pictures a second and how often one stands alone, and refuses what lacks
     * one of them. An app's bytes lie in an input buffer row behind row, with nothing between them (stride, slice-height of getInputFormat).
     */
    private void meglerFilms(MediaFormat f) {
        final int w = f.getInteger(MediaFormat.KEY_WIDTH, 0), h = f.getInteger(MediaFormat.KEY_HEIGHT, 0), bits = f.getInteger(MediaFormat.KEY_BIT_RATE, 0), colours = f.getInteger(MediaFormat.KEY_COLOR_FORMAT, 0);
        final float rate = meglerFloat(f, MediaFormat.KEY_FRAME_RATE, 0), key = meglerFloat(f, MediaFormat.KEY_I_FRAME_INTERVAL, -2);
        if (w <= 0 || h <= 0 || bits <= 0 || rate <= 0 || key == -2) throw new CodecException(0xffffffea, "an encoder of pictures wants their size, the bit rate, the frame rate and the interval of key frames: " + f);
        switch (colours) {
        case MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface: mOrder = -1; break;
        case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible: case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar: mOrder = megler.media.PictureEncoder.UV; break;
        case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar: mOrder = megler.media.PictureEncoder.APART; break;
        default: throw new CodecException(0xffffffea, "an encoder of pictures is not given the colour format " + colours + ": " + f);
        }
        /* (Seconds between two that stand alone; none after the first for less than nothing, each one for nothing.) */
        final int every = key < 0 ? 0 : key == 0 ? 1 : (int) Math.min(100000, Math.max(1, Math.round(key * rate)));
        try { mPictures = new megler.media.PictureEncoder(mMime, w & ~1, h & ~1, Math.round(rate), bits, every, f.getInteger("prepend-sps-pps-to-idr-frames", 0) != 0); }
        catch (IOException e) { throw new CodecException(0xffffffea, "the codec refused the format " + f + ": " + e.getMessage()); }
        mOutW = w; mOutH = h; mConfigOut = false; mOutputArray = null; mSurface = null; mFromEnds = mDropped = false;
        mInputFormat = MediaFormat.createVideoFormat("video/raw", w, h);
        mInputFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, mOrder == -1 ? colours : mOrder == megler.media.PictureEncoder.APART ? colours : MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar);
        mInputFormat.setInteger("stride", even(w));
        mInputFormat.setInteger("slice-height", even(h));
        mInputFormat.setInteger(MediaFormat.KEY_FRAME_RATE, Math.round(rate));
        mOutputFormat = meglerFilm(null);
        mInputs = new ByteBuffer[INPUTS];
        for (int i = 0; i < INPUTS; i++) mInputs[i] = mOrder == -1 ? NOTHING : ByteBuffer.allocateDirect(even(w) * even(h) * 3 / 2).order(ByteOrder.nativeOrder());
        mState = ST_CONFIGURED;
        meglerSay("configured to encode, " + w + "x" + h + ", " + Math.round(rate) + " pictures and " + bits + " bits a second, one in " + every + " standing alone, " + (mOrder == -1 ? "from its surface" : "from the app's bytes"));
    }
    private static float meglerFloat(MediaFormat f, String key, float or) {
        if (!f.containsKey(key)) return or;
        final Number n = f.getNumber(key);
        return n != null ? n.floatValue() : or;
    }
    /** The format of what an encoder of pictures gives, with the parameter sets once they are known. */
    private MediaFormat meglerFilm(ByteBuffer[] csd) {
        final MediaFormat o = MediaFormat.createVideoFormat(mMime, mPictures.width, mPictures.height);
        o.setInteger(MediaFormat.KEY_FRAME_RATE, mPictures.rate);
        for (int i = 0; csd != null && i < csd.length; i++) o.setByteBuffer("csd-" + i, csd[i]);
        return o;
    }
    /* A picture to the encoder, or the end, and the units it gives to the app; the parameter sets go before the first. With mDecodeLock held. */
    private void film(In in) {
        final int gen = in.gen;
        final megler.media.PictureEncoder.Taker to = (unit, time, key) -> {
            if (!mConfigOut) {
                mConfigOut = true;
                final byte[] sets = mPictures.sets();
                if (sets != null) {
                    synchronized (mLock) { mOutputFormat = meglerFilm(mPictures.csd()); }
                    mFormatPendingFirst = false;
                    emit(coded(sets, sets.length, 0, BUFFER_FLAG_CODEC_CONFIG), true, gen);
                }
            }
            emit(coded(unit, unit.length, time, key ? BUFFER_FLAG_KEY_FRAME : 0), false, gen);
        };
        final boolean end = (in.flags & BUFFER_FLAG_END_OF_STREAM) != 0;
        try {
            if (mPictures == null) return;
            if (in.image != 0) mPictures.put(in.image, in.pts, to);
            else if (in.data != null && in.data.length > 0) mPictures.put(in.data, mOrder, even(mOutW), even(mOutH), in.pts, to);
            if (end) mPictures.end(to);
        } catch (IOException e) {
            android.util.Log.w("MediaCodec", mName + ": the picture at " + in.pts + " could not be encoded", e);
        }
        if (end) { final Out e = new Out(); e.pts = in.pts; e.flags = BUFFER_FLAG_END_OF_STREAM; emit(e, false, gen); }
    }
    /*
     * A picture was drawn on the encoder's surface (on the thread that drew it), or there is room for one: those that wait there go to the encoder's thread while the codec runs. More than
     * a few are not kept: one that the encoder has no time for is dropped by the surface, where Android's holds up who draws.
     */
    private void meglerDrawn() { meglerDrawn(false); }
    private void meglerDrawn(boolean all) {
        synchronized (mLock) {
            if (mReader == null) return;
            final long[] about = new long[3];
            while (mState == ST_RUNNING) {
                int waiting = 0;
                for (In i : mWork) if (i.image != 0) waiting++;
                if (waiting >= READER_WAITS && !all) return;
                final long image = mReader.take(false, about);
                if (image <= 0) return;
                if (mDropped || mFromEnds) { megler.media.ReaderTexture.giveBack(image); continue; }
                final In in = new In();
                in.index = -1; in.gen = mGeneration; in.image = image; in.pts = about[2] / 1000;
                mWork.add(in);
                meglerDecoderOn();
            }
        }
    }
    /** With mLock held: the pictures of the surface that wait for the encoder, let go of. */
    private void meglerForgetDrawn() { for (In i : mWork) if (i.image != 0) megler.media.ReaderTexture.giveBack(i.image); }
    /* Sound to the encoder, and the units it gives to the app; the stream's configuration goes before the first. With mDecodeLock held. */
    private void encode(byte[] data, int size, long pts, int flags, int gen) {
        final boolean end = (flags & BUFFER_FLAG_END_OF_STREAM) != 0;
        if (!mConfigOut) {
            mConfigOut = true;
            final Out c = coded(mEncoder.config(), 2, 0, BUFFER_FLAG_CODEC_CONFIG);
            mFormatPendingFirst = false;
            emit(c, true, gen);
        }
        final megler.media.AacEncoder.Taker to = (unit, n, time) -> emit(coded(unit, n, time, BUFFER_FLAG_KEY_FRAME), false, gen);
        try {
            if (size > 0) mEncoder.put(data, 0, size, pts, to);
            if (end) mEncoder.end(to);
        } catch (IOException e) { android.util.Log.w("MediaCodec", mName + ": sound at " + pts + " could not be encoded", e); }
        if (end) { final Out e = new Out(); e.pts = pts; e.flags = BUFFER_FLAG_END_OF_STREAM; emit(e, false, gen); }
    }
    private static Out coded(byte[] d, int n, long pts, int flags) {
        final Out o = new Out();
        o.data = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder());
        o.data.put(d, 0, n);
        o.data.flip();
        o.size = n; o.pts = pts; o.flags = flags;
        return o;
    }
    private static String meglerLooperName(Handler h) {
        Looper l = h != null ? h.getLooper() : null;
        Thread t = l != null ? l.getThread() : null;
        return t != null ? "\"" + t.getName() + "\"" : "no thread";
    }
    public void configure(MediaFormat format, Surface surface, int flags, MediaDescrambler d) { configure(format, surface, (MediaCrypto) null, flags); }
    private MediaFormat videoFormat(int w, int h) {
        MediaFormat f = MediaFormat.createVideoFormat("video/raw", w, h);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, mNoSurface ? MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar : MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger("crop-left", 0); f.setInteger("crop-top", 0); f.setInteger("crop-right", w - 1); f.setInteger("crop-bottom", h - 1);
        f.setInteger("stride", mNoSurface ? even(w) : w); f.setInteger("slice-height", mNoSurface ? even(h) : h);
        return f;
    }
    private static int even(int n) { return n + 1 & ~1; }
    /*
     * An app that gave the codec no surface reads its pictures itself (getOutputBuffer, getOutputImage), as luma and then U and V in
     * turn, the way most phones' decoders give them: a player that draws them with a shader of its own, one that makes a preview of a
     * film, an app that looks at each picture. The bytes are made of the picture as they are first asked for, into a buffer
     * that goes back to those here once the output is released. To 0.1.0.989 there were none: getOutputBuffer gave null.
     */
    private boolean mNoSurface;
    private final ArrayDeque<ByteBuffer> mPictureBytes = new ArrayDeque<>();
    /** By how much its pictures are turned as a surface shows them (the format's rotation-degrees); an app that reads them itself turns them itself. */
    private int mTurn;
    /** What the output holds for the app to read: its sound, or the bytes of its picture; null for none. */
    private ByteBuffer bytesOf(Out o) {
        if (o.data != null || o.frame == 0 || !mNoSurface) return o.data;
        ByteBuffer b;
        synchronized (mPictureBytes) { b = mPictureBytes.poll(); }
        if (b == null || b.capacity() != o.size) b = ByteBuffer.allocateDirect(o.size).order(ByteOrder.nativeOrder());
        if (!megler.MediaCodecNative.yuvFrame(o.frame, b, even(o.w), even(o.h))) return null;
        return o.data = b;
    }
    private MediaFormat audioFormat(int rate, int ch) {
        MediaFormat f = MediaFormat.createAudioFormat("audio/raw", rate, ch);
        f.setInteger("pcm-encoding", mSounds != null ? mSounds.encoding() : AudioFormat.ENCODING_PCM_16BIT);
        return f;
    }
    /*
     * What the encoder put before the sound and behind it, in samples: the first is left out of the first outputs, the second waits
     * here behind each output until more has come -- the end never lets it out (Android's SkipCutBuffer).
     */
    private int mFront, mBack, mSaidRate;
    private byte[] mWaits;
    private byte[] meglerCut(byte[] p, int rate, int channels) {
        if (mFront == 0 && mBack == 0) return p;
        /* (A decoder that gives out the sound at twice the rate the format said has twice as many of them.) */
        final int each = channels * (mSounds == null || mSounds.encoding() == 2 ? 2 : mSounds.encoding() == 3 ? 1 : mSounds.encoding() == 21 ? 3 : 4);
        if (mSaidRate > 0 && rate > 0 && rate != mSaidRate) { mFront = (int) ((long) mFront * rate / mSaidRate); mBack = (int) ((long) mBack * rate / mSaidRate); mSaidRate = rate; }
        final int front = Math.min(mFront * each, p.length), back = mBack * each, held = mWaits != null ? mWaits.length : 0, all = held + p.length - front, out = Math.max(0, all - back);
        mFront -= front / each;
        if (back == 0) return front == 0 ? p : java.util.Arrays.copyOfRange(p, front, p.length);
        final byte[] both = new byte[all];
        if (held > 0) System.arraycopy(mWaits, 0, both, 0, held);
        System.arraycopy(p, front, both, held, p.length - front);
        mWaits = java.util.Arrays.copyOfRange(both, out, all);
        return java.util.Arrays.copyOf(both, out);
    }
    public void start() {
        int gen; Integer[] inputs;
        boolean fresh;
        synchronized (mLock) {
            if (mState == ST_UNINITIALIZED || mState == ST_RELEASED) throw new IllegalStateException("start in state " + mState);
            fresh = mState == ST_CONFIGURED;
            if (!fresh && mState != ST_FLUSHED) { meglerSay("started while it ran (nothing done)"); return; }
            mState = ST_RUNNING;
            if (fresh) giveAllBack();
            if (mFrom != null) { meglerSay("started, its pictures from " + meglerSurface(mFrom)); meglerDrawn(); return; }
            if (mCallback == null) { meglerSay(fresh ? "started" : "started again after a flush"); return; }
            gen = mGeneration; inputs = mFreeInputs.toArray(new Integer[0]);
        }
        meglerSay((fresh ? "started" : "started again after a flush") + ", " + inputs.length + " input buffers handed to the callback");
        for (Integer i : inputs) postInput(gen, i);
    }
    private void requireRunning() { if (mState != ST_RUNNING) throw new IllegalStateException("not executing (state " + mState + ")"); }
    /** Every buffer the codec's again, none waiting (a start, a flush, a stop), with mLock held. */
    private void giveAllBack() {
        meglerForgetDrawn();
        mFreeInputs.clear(); mHeldInputs.clear(); mWork.clear();
        for (int i = 0; i < INPUTS; i++) { mFreeInputs.add(i); mInOwned[i] = false; }
    }
    public int dequeueInputBuffer(long timeoutUs) {
        synchronized (mLock) {
            requireRunning();
            if (mCallback != null) throw new IllegalStateException("dequeueInputBuffer in async mode");
            if (mFrom != null) throw new IllegalStateException("dequeueInputBuffer of an encoder with an input surface");
            long end = System.nanoTime() + timeoutUs * 1000;
            while (mFreeInputs.isEmpty()) {
                if (timeoutUs == 0) return INFO_TRY_AGAIN_LATER;
                long left = timeoutUs < 0 ? 100 : (end - System.nanoTime()) / 1000000;
                if (left <= 0) return INFO_TRY_AGAIN_LATER;
                try { mLock.wait(left); } catch (InterruptedException e) { return INFO_TRY_AGAIN_LATER; }
                requireRunning();
            }
            int i = mFreeInputs.poll();
            mInOwned[i] = true;
            // (Empty, as Android hands it out: an app that took the array once and just puts its samples had the first again and again, eight on.)
            if (mInputs != null && i < mInputs.length) mInputs[i].clear();
            return i;
        }
    }
    public ByteBuffer getInputBuffer(int i) { if (mInputs == null || i < 0 || i >= mInputs.length) return null; ByteBuffer b = mInputs[i]; b.clear(); return b; }
    public ByteBuffer[] getInputBuffers() { if (mInputs != null) for (ByteBuffer b : mInputs) b.clear(); return mInputs; }
    /** An encoder's input buffer as a picture's planes, to be written into. */
    public android.media.Image getInputImage(int i) {
        if (mPictures == null || mOrder != megler.media.PictureEncoder.UV || i < 0 || i >= mInputs.length) return null;
        return new megler.media.CodecImage(getInputBuffer(i), mOutW, mOutH, even(mOutW), even(mOutH), 0);
    }
    public void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags) {
        if (index < 0 || index >= INPUTS) throw new IllegalArgumentException("bad input index " + index);
        int gen;
        synchronized (mLock) {
            if (mState != ST_RUNNING && mState != ST_FLUSHED) throw new IllegalStateException("not executing (state " + mState + ")");
            if (!mInOwned[index]) {
                meglerSay("input buffer " + index + " queued that is not the app's (refused, as Android does)");
                throw new CodecException(ERROR_NOT_OWNED, "input buffer " + index + " is not the app's: queued already, or handed out before a flush or a stop");
            }
            mInOwned[index] = false;
            gen = mGeneration;
        }
        byte[] data = new byte[Math.max(0, size)];
        if (size > 0) { ByteBuffer d = mInputs[index].duplicate(); d.clear(); d.position(offset); d.get(data, 0, size); }
        if (mVideo && mSounds == null || mPictures != null) {
            In in = new In();
            in.index = index; in.gen = gen; in.flags = flags; in.pts = ptsUs; in.data = data;
            synchronized (mLock) {
                // (A flush or a stop came between: the sample is of what came before it, and goes nowhere, as Android's would.)
                if (gen != mGeneration) return;
                mWork.add(in);
                meglerDecoderOn();
            }
            return;
        }
        synchronized (mDecodeLock) {
            boolean now;
            synchronized (mLock) { now = gen == mGeneration; }
            // (A flush or a stop came between: the sample is of what came before it, and goes nowhere, as Android's would.)
            if (now) decode(data, size, ptsUs, flags, gen);
        }
        boolean back;
        synchronized (mLock) {
            // (A flush or a stop since gave every buffer back to the codec, this one too.)
            if (gen != mGeneration) return;
            mMeglerQueued++;
            back = pendingOutputs() < (mVideo ? PENDING_VIDEO : PENDING_AUDIO);
            if (back) { mFreeInputs.add(index); mLock.notifyAll(); } else mHeldInputs.add(index);
        }
        if (back && mCallback != null) postInput(gen, index);
    }
    /** With mLock held: the decoder's thread told that there is a sample, or room; made where there is none. */
    private void meglerDecoderOn() {
        if (mWork.isEmpty()) return;
        if (mDecoder == null) {
            mDecoder = new Thread(this::meglerDecodes, "MediaCodec_loop");
            mDecoder.setDaemon(true);
            mDecoder.start();
        }
        mLock.notifyAll();
    }
    /** The decoder's own thread: the samples in their order, each one's input buffer the app's again once it is decoded. */
    private void meglerDecodes() {
        for (;;) {
            In in;
            synchronized (mLock) {
                long until = System.nanoTime() + DECODER_RESTS_MS * 1000000;
                while (mWork.isEmpty() || pendingOutputs() + timedOutputs() >= PENDING_VIDEO) {
                    long left = (until - System.nanoTime()) / 1000000;
                    if (mState == ST_RELEASED || left <= 0) { mDecoder = null; return; }
                    try { mLock.wait(left); } catch (InterruptedException e) { /* (nobody interrupts it: it goes on) */ }
                }
                in = mWork.poll();
            }
            synchronized (mDecodeLock) {
                boolean now;
                synchronized (mLock) { now = in.gen == mGeneration; }
                try {
                    if (now && mFilms && mEncodes) film(in);
                    else if (now) decode(in.data, in.data.length, in.pts, in.flags, in.gen);
                } catch (RuntimeException | OutOfMemoryError e) { // (the codec's trouble, not the end of the app, whose thread this is not)
                    android.util.Log.w("MediaCodec", mName + ": a sample at " + in.pts + " could not be " + (mEncodes ? "encoded" : "decoded"), e);
                }
                if (in.image != 0) megler.media.ReaderTexture.giveBack(in.image);
            }
            synchronized (mLock) {
                // (A flush or a stop since gave every buffer back to the codec, this one too.)
                if (in.gen != mGeneration) continue;
                mMeglerQueued++;
                if (in.index < 0) { meglerDrawn(); continue; }
                mFreeInputs.add(in.index);
                mLock.notifyAll();
            }
            if (mCallback != null) postInput(in.gen, in.index);
        }
    }
    /** Outputs made and not yet released, with mLock held. */
    private int pendingOutputs() { int n = 0; for (Out o : mSlots) if (o != null) n++; return n; }
    /** Those released with their time, not shown yet. */
    private int timedOutputs() { synchronized (mTimes) { return mTimed.size() + mShowing; } }
    /** After an output is released: an input buffer held back is handed back when the outputs waiting are fewer than a decoder has. */
    private void handBack() {
        Integer index; int gen;
        synchronized (mLock) {
            meglerDecoderOn(); // (it waits for room, or has gone)
            if (mHeldInputs.isEmpty() || mState != ST_RUNNING || pendingOutputs() >= (mVideo ? PENDING_VIDEO : PENDING_AUDIO)) return;
            index = mHeldInputs.poll(); gen = mGeneration;
            mFreeInputs.add(index); mLock.notifyAll();
        }
        if (mCallback != null) postInput(gen, index);
    }
    public void queueSecureInputBuffer(int index, int offset, CryptoInfo info, long ptsUs, int flags) {
        if (info != null && info.mode != CRYPTO_MODE_UNENCRYPTED) throw new CryptoException(CryptoException.ERROR_UNSUPPORTED_OPERATION, "Megler cannot decrypt protected media");
        int size = 0;
        if (info != null && info.numBytesOfClearData != null) for (int i = 0; i < info.numSubSamples; i++) size += info.numBytesOfClearData[i] + (info.numBytesOfEncryptedData != null ? info.numBytesOfEncryptedData[i] : 0);
        queueInputBuffer(index, offset, size, ptsUs, flags);
    }
    public void queueInputBuffers(int index, ArrayDeque infos) {
        for (Object o : infos) { BufferInfo b = (BufferInfo) o; queueInputBuffer(index, b.offset, b.size, b.presentationTimeUs, b.flags); }
    }
    public void queueSecureInputBuffers(int index, ArrayDeque infos, ArrayDeque cryptos) { throw new CryptoException(CryptoException.ERROR_UNSUPPORTED_OPERATION, "Megler cannot decrypt protected media"); }
    /** With mDecodeLock held: the sample to the decoder, and what it gives out to the app (of generation `gen`). */
    private void decode(byte[] data, int size, long pts, int flags, int gen) {
        if (mEncodes) { encode(data, size, pts, flags, gen); return; }
        if (mSounds != null) {
            byte[] p = null;
            try { p = mSounds.decode(data, size, (flags & BUFFER_FLAG_CODEC_CONFIG) != 0); } catch (IOException | RuntimeException e) { android.util.Log.w("MediaCodec", mName + ": a sample at " + pts + " could not be decoded", e); }
            if (p != null) sound(p, pts, mSounds.rate, mSounds.channels, gen);
        } else {
            megler.MediaCodecNative.decode(mNative, data, size, pts, flags);
            collect(gen);
        }
        if ((flags & BUFFER_FLAG_END_OF_STREAM) != 0) { Out e = new Out(); e.pts = pts; e.flags = BUFFER_FLAG_END_OF_STREAM; emit(e, false, gen); }
    }
    /* Decoded sound to the app, without what the encoder put round it. */
    private void sound(byte[] p, long pts, int rate, int channels, int gen) {
        p = meglerCut(p, rate, channels);
        if (p.length == 0) return;
        Out o = new Out();
        o.data = ByteBuffer.allocateDirect(p.length).order(ByteOrder.nativeOrder()); o.data.put(p); o.data.flip();
        o.size = p.length; o.pts = pts;
        boolean changed = false;
        if (rate != mRate || channels != mChannels || mFormatPendingFirst) { mRate = rate; mChannels = channels; mOutputFormat = audioFormat(mRate, mChannels); changed = true; }
        mFormatPendingFirst = false;
        emit(o, changed, gen);
    }
    private void collect(int gen) {
        for (;;) {
            Out o = new Out();
            boolean changed = false;
            if (mVideo) {
                long f = megler.MediaCodecNative.nextFrame(mNative, mInfo);
                if (f == 0) return;
                o.frame = f; o.pts = mInfo[0];
                int w = (int) mInfo[1], h = (int) mInfo[2];
                o.w = w; o.h = h;
                o.size = mNoSurface ? even(w) * even(h) * 3 / 2 : Math.max(1, w * h * 3 / 2);
                if (w != mOutW || h != mOutH || mFormatPendingFirst) {
                    // (Said: the size the app learns from the format, its crop the whole picture -- how a player sizes its view.)
                    if (w != mOutW || h != mOutH) meglerSay("its output format now " + w + "x" + h + " (crop 0,0 to " + (w - 1) + "," + (h - 1) + "), from " + mOutW + "x" + mOutH);
                    mOutW = w; mOutH = h; mOutputFormat = videoFormat(w, h); changed = true;
                }
            } else {
                byte[] p = megler.MediaCodecNative.nextPcm(mNative, mInfo);
                if (p == null) return;
                sound(p, mInfo[0], (int) mInfo[1], (int) mInfo[2], gen);
                continue;
            }
            mFormatPendingFirst = false;
            emit(o, changed, gen);
        }
    }
    /* Android reports the output format once before the first output */
    private boolean mFormatPendingFirst = true;
    private void emit(Out o, boolean formatChanged, int gen) {
        MediaFormat fmt;
        synchronized (mLock) {
            if (gen != mGeneration) {
                // (Made from a sample queued before a flush or a stop: not the app's to see.)
                if (o.frame != 0) megler.MediaCodecNative.freeFrame(o.frame);
                return;
            }
            int i = 0; while (i < mSlots.length && mSlots[i] != null) i++;
            if (i == mSlots.length) { mSlots = java.util.Arrays.copyOf(mSlots, mSlots.length * 2); if (mCallback == null) mBuffersChanged = true; }
            o.index = i; mSlots[i] = o;
            mMeglerOut++;
            fmt = mOutputFormat;
            if (o.frame != 0 || o.data != null) o.format = fmt;
            if (mCallback == null) { mQueue.add(o); mLock.notifyAll(); return; }
        }
        final MediaFormat f = fmt; final Out out = o; final int g = gen;
        Handler h = mCallbackHandler;
        if (h == null) return;
        // (Each looks for its callback with the lock held, and tells that one: a stop on another thread takes it away.)
        if (formatChanged) h.post(() -> {
            Callback cb;
            synchronized (mLock) { cb = mCallback; if (g != mGeneration || mState != ST_RUNNING || cb == null) return; }
            cb.onOutputFormatChanged(this, f);
        });
        // The output is the app's once the callback has it, as on Android; one flushed meanwhile is never told.
        h.post(() -> {
            Callback cb;
            synchronized (mLock) {
                cb = mCallback;
                if (g != mGeneration || mState != ST_RUNNING || cb == null || out.index >= mSlots.length || mSlots[out.index] != out) return;
                out.owned = true;
            }
            BufferInfo bi = new BufferInfo(); bi.set(0, out.size, out.pts, out.flags); cb.onOutputBufferAvailable(this, out.index, bi);
        });
    }
    /** An input buffer to the callback: the app's once it is told, if it is still the codec's to give then. */
    private void postInput(int gen, int index) {
        Handler h = mCallbackHandler;
        if (h == null) return;
        h.post(() -> {
            Callback cb;
            synchronized (mLock) {
                cb = mCallback;
                if (gen != mGeneration || mState != ST_RUNNING || cb == null || mInOwned[index] || !mFreeInputs.remove((Integer) index)) return;
                mInOwned[index] = true;
            }
            cb.onInputBufferAvailable(this, index);
        });
    }
    public int dequeueOutputBuffer(BufferInfo info, long timeoutUs) {
        synchronized (mLock) {
            requireRunning();
            if (mCallback != null) throw new IllegalStateException("dequeueOutputBuffer in async mode");
            long end = System.nanoTime() + timeoutUs * 1000;
            for (;;) {
                Out o = mQueue.peek();
                // (In its place among the outputs, as Android tells it: those before it are of the format before.)
                if (o != null && o.format != null && o.format != mToldFormat) { mToldFormat = o.format; return INFO_OUTPUT_FORMAT_CHANGED; }
                if (mBuffersChanged) { mBuffersChanged = false; return INFO_OUTPUT_BUFFERS_CHANGED; }
                o = mQueue.poll();
                if (o != null) {
                    o.owned = true; info.set(0, o.size, o.pts, o.flags);
                    if (mOutputArray != null && o.index < mOutputArray.length) {
                        ByteBuffer b = view(o);
                        mOutputArray[o.index] = b != null ? b : NOTHING;
                    }
                    return o.index;
                }
                if (timeoutUs == 0) return INFO_TRY_AGAIN_LATER;
                long left = timeoutUs < 0 ? 100 : (end - System.nanoTime()) / 1000000;
                if (left <= 0) return INFO_TRY_AGAIN_LATER;
                try { mLock.wait(left); } catch (InterruptedException e) { return INFO_TRY_AGAIN_LATER; }
                requireRunning();
            }
        }
    }
    private Out slot(int i) { synchronized (mLock) { return i >= 0 && i < mSlots.length ? mSlots[i] : null; } }
    /** (The stream's end has a buffer too, with nothing in it; an output for the surface has none, as on Android.) */
    public ByteBuffer getOutputBuffer(int i) { return view(slot(i)); }
    private ByteBuffer view(Out o) {
        if (o == null) return null;
        ByteBuffer d = bytesOf(o);
        if (d == null) return o.frame == 0 && (!mVideo || mNoSurface) ? NOTHING : null;
        ByteBuffer b = d.duplicate().order(ByteOrder.nativeOrder()); b.position(0); b.limit(o.size); return b;
    }
    /*
     * The outputs' buffers as apps older than Android 5 take them: asked for once, as the codec has started, and kept, an output's
     * place in the array being its number (asked for again after INFO_OUTPUT_BUFFERS_CHANGED alone). So it is one array, and each
     * place in it is given its output's bytes as that output is handed out. It was a new array each time, with the outputs of
     * that moment: whoever kept it found nothing in it, and an app's sound or pictures ended with a BufferUnderflowException.
     */
    private ByteBuffer[] mOutputArray;
    private static final ByteBuffer NOTHING = ByteBuffer.allocateDirect(0);
    public ByteBuffer[] getOutputBuffers() {
        synchronized (mLock) {
            if (mState == ST_UNINITIALIZED || mState == ST_RELEASED || mCallback != null) throw new IllegalStateException("getOutputBuffers in state " + mState + (mCallback != null ? ", in async mode" : ""));
            if (mOutputArray == null || mOutputArray.length != mSlots.length) mOutputArray = new ByteBuffer[mSlots.length];
            for (int i = 0; i < mOutputArray.length; i++) {
                ByteBuffer b = mSlots[i] != null && mSlots[i].owned ? view(mSlots[i]) : null;
                mOutputArray[i] = b != null ? b : NOTHING;
            }
            return mOutputArray;
        }
    }
    /** A picture's planes, for a codec with no surface (YUV_420_888: Y, and U and V a byte apart in one another's rows); null for anything else. */
    public android.media.Image getOutputImage(int i) {
        Out o = slot(i);
        ByteBuffer b = o != null && o.frame != 0 ? bytesOf(o) : null;
        return b != null ? new megler.media.CodecImage(b, o.w, o.h, even(o.w), even(o.h), o.pts) : null;
    }
    public MediaFormat getOutputFormat() {
        synchronized (mLock) {
            if (mState == ST_UNINITIALIZED) throw new IllegalStateException();
            return new MediaFormat(mCallback == null && mToldFormat != null ? mToldFormat : mOutputFormat);
        }
    }
    public MediaFormat getOutputFormat(int i) { Out o = slot(i); return o != null && o.format != null ? new MediaFormat(o.format) : getOutputFormat(); }
    public MediaFormat getInputFormat() { synchronized (mLock) { if (mState == ST_UNINITIALIZED) throw new IllegalStateException(); return new MediaFormat(mInputFormat); } }
    public void releaseOutputBuffer(int index, boolean render) { release(index, render, 0); }
    public void releaseOutputBuffer(int index, long renderTimestampNs) { release(index, true, renderTimestampNs); }
    private void release(int index, boolean render, long whenNs) {
        Out o;
        boolean waits = false;
        synchronized (mLock) {
            if (mState != ST_RUNNING && mState != ST_FLUSHED) throw new IllegalStateException("releaseOutputBuffer when not executing");
            if (index < 0 || index >= mSlots.length || mSlots[index] == null || !mSlots[index].owned) {
                // (One from before a flush or a stop, or released already: Android refuses it, and the output now in that place,
                // which the app has not been given yet, is not let go in its stead.)
                meglerSay("output buffer " + index + " released that is not the app's (refused, as Android does)");
                throw new CodecException(ERROR_NOT_OWNED, "output buffer " + index + " is not the app's: released already, or dequeued before a flush or a stop");
            }
            o = mSlots[index]; mSlots[index] = null;
            o.when = whenNs != 0 ? whenNs : o.pts * 1000;
            if (mNoSurface && o.data != null) synchronized (mPictureBytes) { if (mPictureBytes.size() < 4) mPictureBytes.add(o.data); }
            if (o.frame != 0 && render && onScreen(mSurface)) waits = keepForItsTime(o, whenNs);
        }
        if (waits) return;
        if (o.frame != 0) {
            if (TRACE && !render) mSkipped++;
            show(o, render);
        }
        handBack();
    }
    private void show(Out o, boolean render) {
        long t0 = TRACE ? System.nanoTime() : 0;
        boolean seen = false;
        try { if (render) synchronized (mShowLock) { seen = draw(o); } } finally { megler.MediaCodecNative.freeFrame(o.frame); }
        if (TRACE && render) mDrawNs += System.nanoTime() - t0;
        if (seen) rendered(o);
    }
    /** Whether a surface is one the screen shows, where a picture's time counts. */
    private static boolean onScreen(Surface s) {
        return s != null && (s.meglerTexture != null ? s.meglerTexture.meglerView != null : s.meglerView instanceof android.view.SurfaceView);
    }
    /** With mLock held: the picture is left to the thread that shows it at `when` (0: at once, as is a time more than a second away); false: to be shown now. */
    private boolean keepForItsTime(Out o, long when) {
        long now = System.nanoTime(), ahead = when != 0 ? when - now : 0;
        if (ahead > NO_TIME_NS) ahead = 0;
        synchronized (mTimes) {
            // (After those that wait already, in the order they were released in.)
            if (ahead < SHOWN_AT_ONCE_NS && mTimed.isEmpty() && mShowing == 0) return false;
            o.due = now + Math.max(0, ahead);
            mTimed.add(o);
            if (mShower == null) {
                mShower = new Thread(this::meglerShows, "MediaCodec_show");
                mShower.setDaemon(true);
                mShower.setPriority(Thread.MAX_PRIORITY);
                mShower.start();
            }
            mTimes.notifyAll();
        }
        return true;
    }
    /** The thread that shows pictures at their time. It goes when none came for a while, and with the codec. */
    private void meglerShows() {
        for (;;) {
            Out o;
            java.util.ArrayList<Out> passed = null;
            synchronized (mTimes) {
                long until = System.nanoTime() + DECODER_RESTS_MS * 1000000;
                for (;;) {
                    o = mTimed.peek();
                    long left = (o != null ? o.due : until) - System.nanoTime();
                    if (left < 500000 || mGone) break;
                    try { mTimes.wait(Math.max(1, left / 1000000)); } catch (InterruptedException e) { /* (nobody interrupts it: it goes on) */ }
                }
                if (o == null) { mShower = null; return; }
                mTimed.poll();
                // (One whose successor is due as well is not seen: the surface has the newest due, as Android's.)
                for (Out next; (next = mTimed.peek()) != null && next.due - System.nanoTime() < 500000; o = mTimed.poll()) {
                    if (passed == null) passed = new java.util.ArrayList<>();
                    passed.add(o);
                }
                mShowing = 1;
            }
            if (passed != null) for (Out p : passed) megler.MediaCodecNative.freeFrame(p.frame);
            try {
                show(o, true);
            } catch (RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("MediaCodec", mName + ": a picture at " + o.pts + " could not be shown", e);
            }
            synchronized (mTimes) { mShowing = 0; }
            handBack();
        }
    }
    private static final boolean TRACE = System.getenv("TL_MEDIA_TRACE") != null;
    /** The flag texture-pictures: a decoder's pictures in the memory go through a SurfaceTexture's reader as well, for the tests. */
    private static final boolean PICTURES = megler.Native.flag("texture-pictures");
    private int mDrawn, mSkipped;
    private long mDrawNs;
    /** Whether the surface has it. */
    private boolean draw(Out o) {
        Surface s = mSurface;
        if (TRACE && mDrawn++ % 30 == 0) android.util.Log.d("MediaCodec", mName + ": frame " + mDrawn + " at " + o.pts + " (" + mSkipped + " skipped, " + (mDrawn > 1 ? mDrawNs / 1000000 / (mDrawn - 1) : 0) + " ms a draw) " + mOutW + "x" + mOutH + " to " + (s != null ? s.meglerView : null));
        final int width = o.w, height = o.h;
        if (s == null || !s.isValid() || width <= 0 || height <= 0) return false;
        if (s.meglerTexture != null) return drawSurfaceTexture(o, s.meglerTexture);
        // A SurfaceView's surface: a picture decoded on the graphics processor stays there, as a TextureView's does, the view
        // drawing it from the shell's copy (or the shell laying it under the views); nothing read back and drawn again.
        if (s.meglerView instanceof android.view.SurfaceView) {
            android.view.SurfaceView sv = (android.view.SurfaceView) s.meglerView;
            int id = sv.meglerGpuId(), shown = id != 0 ? megler.MediaCodecNative.showFrame(o.frame, id) : 0;
            if (shown != 0) { sv.meglerGpuFrame(width, height, mScaling, shown == 2, mTurn); return true; }
        }
        if (mFrame == null || mFrame.getWidth() != width || mFrame.getHeight() != height) mFrame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        if (!megler.MediaCodecNative.renderFrame(o.frame, mFrame)) return false;
        Canvas c;
        try { c = s.lockCanvas(null); } catch (RuntimeException e) { return false; }
        if (c == null) return false;
        try {
            int cw = c.getWidth(), ch = c.getHeight(), save = c.save();
            c.drawColor(0xFF000000);
            if (mTurn != 0) {
                megler.media.Turn.canvas(c, mTurn, cw, ch);
                if (megler.media.Turn.aside(mTurn)) { int side = cw; cw = ch; ch = side; }
            }
            Rect dst = new Rect(0, 0, cw, ch);
            if (mScaling == VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING) {
                float sc = Math.max((float) cw / width, (float) ch / height);
                int w = Math.round(width * sc), h = Math.round(height * sc);
                dst.set((cw - w) / 2, (ch - h) / 2, (cw + w) / 2, (ch + h) / 2);
            }
            c.drawBitmap(mFrame, null, dst, mPaint);
            c.restoreToCount(save);
        } finally { s.unlockCanvasAndPost(c); }
        return true;
    }
    /*
     * A frame for a SurfaceTexture's Surface (a TextureView's, as TikTok Lite's player has it): the texture's front buffer at the
     * picture's own size, as a decoder's buffers are on Android, where the consumer scales them -- the TextureView to the view,
     * under the app's transform. One of three bitmaps in turn, posted whole (SurfaceTexture.meglerPostBitmap, as the camera's
     * preview is), so the producer never writes into the one shown nor the one before it. Drawn into a canvas of the texture's
     * size first, it was scaled to the view on the graphics processor, read back whole, posted, and sent up again: at 1440x2560
     * 15 MB each way a frame, which left TikTok Lite's videos at four pictures a second.
     */
    private boolean drawSurfaceTexture(Out o, android.graphics.SurfaceTexture t) {
        // An image reader's surface: the picture goes into one of its images.
        if (t instanceof megler.media.ReaderTexture) return ((megler.media.ReaderTexture) t).meglerFrame(o.frame, o.w, o.h, o.when);
        // A picture decoded on the graphics processor stays there: the texture's newest frame, which its TextureView draws
        // from there (as an OpenGL ES frame), nothing read back into a bitmap and sent up again.
        // Where the shell lays the video under the views, it has shown the window already: the view is not drawn again.
        int id = t.meglerGpuId(), shown = id != 0 ? megler.MediaCodecNative.showFrame(o.frame, id) : 0;
        if (shown != 0) { t.meglerGpuFrame(id, o.w, o.h, shown == 2, o.when, mTurn); return true; }
        // And for an app that draws the texture with OpenGL ES itself it stays there too, once it has drawn a first one.
        if ((PICTURES || megler.media.ReaderTexture.onGraphicsProcessor(o.frame)) && t.meglerPicture(o.frame, o.w, o.h, o.when, mTurn)) {
            for (int k = 0; k < mTextureFrames.length; k++) mTextureFrames[k] = null;
            return true;
        }
        int i = mTextureNext;
        Bitmap b = mTextureFrames[i];
        if (b == null || b.getWidth() != o.w || b.getHeight() != o.h) mTextureFrames[i] = b = Bitmap.createBitmap(o.w, o.h, Bitmap.Config.ARGB_8888);
        if (!megler.MediaCodecNative.renderFrame(o.frame, b)) return false;
        mTextureNext = (i + 1) % mTextureFrames.length;
        return t.meglerPostBitmap(b, o.when, mTurn);
    }
    private void rendered(Out o) {
        synchronized (mLock) { mMeglerRendered++; }
        final OnFrameRenderedListener l = mRendered;
        final Handler h = mRenderedHandler;
        if (l == null || h == null) return;
        final long pts = o.pts, now = System.nanoTime();
        h.post(() -> l.onFrameRendered(this, pts, now));
    }
    private void dropOutputs() {
        java.util.ArrayList<Out> drop = new java.util.ArrayList<>();
        synchronized (mLock) {
            for (int i = 0; i < mSlots.length; i++) if (mSlots[i] != null) { drop.add(mSlots[i]); mSlots[i] = null; }
            mQueue.clear();
            synchronized (mTimes) { drop.addAll(mTimed); mTimed.clear(); mGone = mState == ST_RELEASED; mTimes.notifyAll(); }
            meglerDecoderOn(); // (there is room again, and a sample may have been queued since)
        }
        for (Out o : drop) if (o.frame != 0) megler.MediaCodecNative.freeFrame(o.frame);
        synchronized (mShowLock) { /* (the one being shown is by then) */ }
    }
    /*
     * A flush as Android's: at once every buffer is the codec's again and every output not yet released is gone, nothing
     * told before it reaches the app after it; in the asynchronous mode the codec then waits for start() (ST_FLUSHED), and
     * hands every input buffer to the callback again. It waits for a sample being decoded on another thread
     * (mDecodeLock), and the decoder is flushed before anything is queued after it.
     */
    public void flush() {
        synchronized (mDecodeLock) {
            synchronized (mLock) {
                if (mState != ST_RUNNING && mState != ST_FLUSHED) throw new IllegalStateException("flush when not executing");
                mGeneration++;
                giveAllBack();
                if (mCallback != null) mState = ST_FLUSHED;
                mLock.notifyAll();
            }
            meglerSay("flushed (what it held let go)");
            dropOutputs();
            mWaits = null;
            if (mNative != 0) megler.MediaCodecNative.flush(mNative);
            try { if (mEncoder != null) mEncoder.flush(); if (mPictures != null) mPictures.flush(); } catch (IOException e) { throw new CodecException(0xfffffff4, e.getMessage()); }
        }
    }
    /**
     * As Android's, whatever state it is in: the codec is as one just made, to be configured for another stream (an app that keeps
     * its decoder for the next film does so), and one that called back has to be given its callback again.
     */
    public void stop() {
        synchronized (mDecodeLock) {
            synchronized (mLock) {
                if (mState == ST_RELEASED) throw new IllegalStateException();
                mGeneration++;
                giveAllBack();
                mLock.notifyAll();
            }
            meglerSay("stopped (what it held let go)");
            dropOutputs();
            mWaits = null;
            synchronized (mLock) {
                if (mNative != 0) megler.MediaCodecNative.destroy(mNative);
                if (mEncodes) { meglerNoEncoder(); meglerNoSurface(); }
                else if (mSounds != null) mSounds = new megler.media.Sounds(mMime); else mNative = megler.MediaCodecNative.create(mMime);
                mState = ST_UNINITIALIZED; mCallback = null; mCallbackHandler = null; mToldFormat = null; mFormatPendingFirst = true;
                mOutputArray = null;
            }
        }
    }
    public void reset() { stop(); }
    public void release() {
        synchronized (mLock) { if (mState == ST_RELEASED) return; mGeneration++; mState = ST_RELEASED; meglerForgetDrawn(); mWork.clear(); mLock.notifyAll(); }
        meglerSay("released");
        dropOutputs();
        // (Not under a sample being decoded on another thread: the decoder goes once it has given it back.)
        long n;
        synchronized (mDecodeLock) { synchronized (mLock) { n = mNative; mNative = 0; } meglerNoEncoder(); }
        synchronized (mLock) { meglerNoSurface(); }
        if (n != 0) megler.MediaCodecNative.destroy(n);
        mFrame = null;
    }
    protected void finalize() { release(); }
    public void setCallback(Callback cb, Handler h) {
        synchronized (mLock) {
            if (mState != ST_UNINITIALIZED && mState != ST_CONFIGURED) throw new IllegalStateException("setCallback after start");
            mCallback = cb;
            mCallbackHandler = cb == null ? null : h != null ? h : new Handler(Looper.myLooper() != null ? Looper.myLooper() : Looper.getMainLooper());
        }
    }
    public void setCallback(Callback cb) { setCallback(cb, null); }
    /** (Without a handler on the caller's looper, or the main one where it has none, as Android's.) */
    public void setOnFrameRenderedListener(OnFrameRenderedListener l, Handler h) {
        mRenderedHandler = l == null || h != null ? h : new Handler(Looper.myLooper() != null ? Looper.myLooper() : Looper.getMainLooper());
        mRendered = l;
    }
    public void setOnFirstTunnelFrameReadyListener(Handler h, OnFirstTunnelFrameReadyListener l) {}
    public void setOutputSurface(Surface s) {
        if (!mVideo) throw new IllegalStateException("not a video codec");
        meglerSurfaceIs(s);
        meglerSay("its pictures to " + meglerSurface(s) + " now");
    }
    /** The pictures that wait for their time are the surface's they were released to, as on Android: with another one they go. */
    private void meglerSurfaceIs(Surface s) {
        java.util.ArrayList<Out> drop;
        synchronized (mTimes) { drop = new java.util.ArrayList<>(mTimed); mTimed.clear(); }
        synchronized (mShowLock) { mSurface = s; }
        for (Out o : drop) megler.MediaCodecNative.freeFrame(o.frame);
        handBack();
    }
    public void detachOutputSurface() { meglerSurfaceIs(null); meglerSay("its output surface let go"); }
    public void setVideoScalingMode(int mode) { mScaling = mode; }
    /** What an app may change while its encoder of pictures runs: the bits a second, that the next picture stands alone, and that what is drawn on its surface is left out for a while. */
    public void setParameters(android.os.Bundle b) {
        if (b == null || !mFilms || !mEncodes) return;
        synchronized (mDecodeLock) {
            if (mPictures == null) return;
            if (b.containsKey(PARAMETER_KEY_VIDEO_BITRATE)) mPictures.bits(b.getInt(PARAMETER_KEY_VIDEO_BITRATE));
            if (b.containsKey(PARAMETER_KEY_REQUEST_SYNC_FRAME)) mPictures.key();
        }
        if (b.containsKey(PARAMETER_KEY_SUSPEND)) synchronized (mLock) { mDropped = b.getInt(PARAMETER_KEY_SUSPEND) != 0; }
    }
    private void meglerNoEncoder() {
        if (mEncoder != null) mEncoder.close();
        if (mPictures != null) mPictures.close();
        mEncoder = null;
        mPictures = null;
    }
    /** With mLock held: the encoder's surface is let go of; one that createInputSurface made is of no use to anybody from then on, as on Android. */
    private void meglerNoSurface() {
        final megler.media.ReaderTexture r = mReader;
        if (r == null) return;
        r.told(null);
        mReader = null;
        if (mOwnFrom) r.close();
        mFrom = null;
    }
    private boolean mOwnFrom;
    public void setAudioPresentation(AudioPresentation p) {}
    /** The pictures come from a surface that createPersistentInputSurface made, from now on: between configure and start. */
    public void setInputSurface(Surface s) {
        if (s == null) throw new NullPointerException();
        if (!(s.meglerTexture instanceof megler.media.ReaderTexture)) throw new IllegalArgumentException("not a surface of createPersistentInputSurface's");
        meglerFrom(s, (megler.media.ReaderTexture) s.meglerTexture, false);
    }
    /** A surface whose pictures are encoded, each at the time it was given (eglPresentationTimeANDROID) or drawn: between configure and start. */
    public Surface createInputSurface() {
        synchronized (mLock) { if (mState != ST_CONFIGURED || mPictures == null || mOrder != -1) throw new IllegalStateException("createInputSurface: an encoder of pictures, configured for COLOR_FormatSurface and not started, has one"); }
        final megler.media.ReaderTexture r = meglerReader(mOutW, mOutH);
        final Surface s = new Surface(r);
        meglerFrom(s, r, true);
        return s;
    }
    private void meglerFrom(Surface s, megler.media.ReaderTexture r, boolean own) {
        synchronized (mLock) {
            if (mState != ST_CONFIGURED || mPictures == null || mOrder != -1) throw new IllegalStateException("an input surface for a codec that is not configured to have one");
            if (mFrom != null) throw new IllegalStateException("the codec has an input surface");
            r.setDefaultBufferSize(mOutW, mOutH);
            mFrom = s;
            mReader = r;
            mOwnFrom = own;
        }
        r.told(this::meglerDrawn);
    }
    /** No more pictures come from the surface: those that were drawn are encoded, and the end follows them. */
    public void signalEndOfInputStream() {
        synchronized (mLock) {
            requireRunning();
            if (mFrom == null) throw new IllegalStateException("signalEndOfInputStream of a codec without an input surface");
            if (mFromEnds) return;
            meglerDrawn(true);
            mFromEnds = true;
            final In in = new In();
            in.index = -1; in.gen = mGeneration; in.flags = BUFFER_FLAG_END_OF_STREAM;
            mWork.add(in);
            meglerDecoderOn();
        }
    }
    public String getName() { return mName; }
    /** (getName() is the name it was made by: Android's own names are taken too.) */
    public String getCanonicalName() { final MediaCodecInfo i = MediaCodecList.getInfoFor(mName); return i != null ? i.getCanonicalName() : mName; }
    public MediaCodecInfo getCodecInfo() { return MediaCodecList.getInfoFor(mName); }
    public android.os.PersistableBundle getMetrics() {
        android.os.PersistableBundle b = new android.os.PersistableBundle();
        b.putString(MetricsConstants.CODEC, mName); b.putString(MetricsConstants.MIME_TYPE, mMime); b.putString(MetricsConstants.MODE, mVideo ? MetricsConstants.MODE_VIDEO : MetricsConstants.MODE_AUDIO);
        b.putInt(MetricsConstants.ENCODER, mEncodes ? 1 : 0); b.putInt(MetricsConstants.WIDTH, mOutW); b.putInt(MetricsConstants.HEIGHT, mOutH);
        return b;
    }
    public OutputFrame getOutputFrame(int i) { return null; }
    public ParameterDescriptor getParameterDescriptor(String n) { return null; }
    public QueueRequest getQueueRequest(int i) { throw new IllegalStateException("block model is not supported"); }
    public java.util.List getRequiredResources() { return new java.util.ArrayList(); }
    public java.util.List getSupportedVendorParameters() { return new java.util.ArrayList(); }
    public void subscribeToVendorParameters(java.util.List l) {}
    public void unsubscribeFromVendorParameters(java.util.List l) {}

    public static final class BufferInfo {
        public int offset, size, flags;
        public long presentationTimeUs;
        public BufferInfo() {}
        public void set(int newOffset, int newSize, long newTimeUs, int newFlags) { offset = newOffset; size = newSize; presentationTimeUs = newTimeUs; flags = newFlags; }
        public BufferInfo dup() { BufferInfo b = new BufferInfo(); b.set(offset, size, presentationTimeUs, flags); return b; }
    }
    public static abstract class Callback {
        public Callback() {}
        public abstract void onInputBufferAvailable(MediaCodec codec, int index);
        public abstract void onOutputBufferAvailable(MediaCodec codec, int index, BufferInfo info);
        public abstract void onError(MediaCodec codec, CodecException e);
        public abstract void onOutputFormatChanged(MediaCodec codec, MediaFormat format);
        public void onCryptoError(MediaCodec codec, CryptoException e) {}
        public void onMetricsFlushed(MediaCodec codec, android.os.PersistableBundle metrics) {}
        public void onOutputBuffersAvailable(MediaCodec codec, int index, ArrayDeque infos) {}
        public void onRequiredResourcesChanged(MediaCodec codec) {}
    }
    public static final class CodecException extends IllegalStateException {
        public static final int ERROR_INSUFFICIENT_RESOURCE = 1100, ERROR_RECLAIMED = 1101;
        private final int mCode;
        CodecException(int code, String msg) { super(msg); mCode = code; }
        protected CodecException() { this(0, null); }
        public boolean isTransient() { return false; }
        public boolean isRecoverable() { return false; }
        public int getErrorCode() { return mCode; }
        public String getDiagnosticInfo() { return "android.media.MediaCodec.error_" + (mCode < 0 ? "neg_" : "") + Math.abs(mCode); }
    }
    public static final class CryptoException extends RuntimeException implements MediaDrmThrowable {
        public static final int ERROR_NO_KEY = 1, ERROR_KEY_EXPIRED = 2, ERROR_RESOURCE_BUSY = 3, ERROR_INSUFFICIENT_OUTPUT_PROTECTION = 4, ERROR_SESSION_NOT_OPENED = 5,
            ERROR_UNSUPPORTED_OPERATION = 6, ERROR_INSUFFICIENT_SECURITY = 7, ERROR_FRAME_TOO_LARGE = 8, ERROR_LOST_STATE = 9;
        private final int mCode;
        private CryptoInfo mInfo;
        public CryptoException(int code, String msg) { super(msg); mCode = code; }
        public CryptoException(String msg, int code, int vendor, int oem, int context, CryptoInfo info) { super(msg); mCode = code; mInfo = info; }
        public int getErrorCode() { return mCode; }
        public CryptoInfo getCryptoInfo() { return mInfo; }
        public int getVendorError() { return 0; }
        public int getOemError() { return 0; }
        public int getErrorContext() { return 0; }
    }
    public static final class CryptoInfo {
        public int numSubSamples;
        public int[] numBytesOfClearData, numBytesOfEncryptedData;
        public byte[] key, iv;
        public int mode;
        private Pattern mPattern = new Pattern(0, 0);
        public CryptoInfo() {}
        public void set(int subSamples, int[] clear, int[] encrypted, byte[] key, byte[] iv, int mode) {
            numSubSamples = subSamples; numBytesOfClearData = clear; numBytesOfEncryptedData = encrypted; this.key = key; this.iv = iv; this.mode = mode;
        }
        public void setPattern(Pattern p) { mPattern = p != null ? p : new Pattern(0, 0); }
        public Pattern getPattern() { return mPattern; }
        @Override public String toString() { return numSubSamples + " subsamples, mode " + mode; }
        public static final class Pattern {
            private int mEncrypt, mSkip;
            public Pattern(int encryptBlocks, int skipBlocks) { set(encryptBlocks, skipBlocks); }
            public void set(int encryptBlocks, int skipBlocks) { mEncrypt = encryptBlocks; mSkip = skipBlocks; }
            public int getEncryptBlocks() { return mEncrypt; }
            public int getSkipBlocks() { return mSkip; }
        }
    }
    public static final class GlobalResourceInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public GlobalResourceInfo() {}
        public long getAvailable() { return (meglerProps.get("Available") instanceof Long ? (Long) meglerProps.get("Available") : 0L); }
        public long getCapacity() { return (meglerProps.get("Capacity") instanceof Long ? (Long) meglerProps.get("Capacity") : 0L); }
        public java.lang.String getName() { return (java.lang.String) meglerProps.get("Name"); }
    }
    public static class IncompatibleWithBlockModelException extends java.lang.RuntimeException {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        protected IncompatibleWithBlockModelException() { super(); }
    }
    public static final class InstanceResourceInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InstanceResourceInfo() {}
        public java.lang.String getName() { return (java.lang.String) meglerProps.get("Name"); }
        public long getPerFrameCount() { return (meglerProps.get("PerFrameCount") instanceof Long ? (Long) meglerProps.get("PerFrameCount") : 0L); }
        public long getStaticCount() { return (meglerProps.get("StaticCount") instanceof Long ? (Long) meglerProps.get("StaticCount") : 0L); }
    }
    public static class InvalidBufferFlagsException extends java.lang.RuntimeException {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        protected InvalidBufferFlagsException() { super(); }
    }
    public static final class LinearBlock {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static boolean isCodecCopyFreeCompatible(java.lang.String[] p0) { return false; }
        public static android.media.MediaCodec.LinearBlock obtain(int p0, java.lang.String[] p1) { return new LinearBlock(); }
        protected void finalize() {}
        public boolean isMappable() { return (meglerProps.get("Mappable") instanceof Boolean ? (Boolean) meglerProps.get("Mappable") : false); }
        public java.nio.ByteBuffer map() { return null; }
        public void recycle() {}
        protected LinearBlock() {}
    }
    public static class MediaImage extends android.media.Image {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public MediaImage(java.nio.ByteBuffer p0, java.nio.ByteBuffer p1, boolean p2, long p3, int p4, int p5, android.graphics.Rect p6) { super(); }
        public MediaImage(java.nio.ByteBuffer[] p0, int[] p1, int[] p2, int p3, int p4, int p5, boolean p6, long p7, int p8, int p9, android.graphics.Rect p10, long p11) { super(); }
        public void close() {}
        public int getFormat() { return (meglerProps.get("Format") instanceof Integer ? (Integer) meglerProps.get("Format") : 0); }
        public int getHeight() { return (meglerProps.get("Height") instanceof Integer ? (Integer) meglerProps.get("Height") : 0); }
        public android.media.Image.Plane[] getPlanes() { return (android.media.Image.Plane[]) meglerProps.get("Planes"); }
        public int getScalingMode() { return (meglerProps.get("ScalingMode") instanceof Integer ? (Integer) meglerProps.get("ScalingMode") : 0); }
        public long getTimestamp() { return (meglerProps.get("Timestamp") instanceof Long ? (Long) meglerProps.get("Timestamp") : 0L); }
        public int getTransform() { return (meglerProps.get("Transform") instanceof Integer ? (Integer) meglerProps.get("Transform") : 0); }
        public int getWidth() { return (meglerProps.get("Width") instanceof Integer ? (Integer) meglerProps.get("Width") : 0); }
        public void setCropRect(android.graphics.Rect p0) { meglerProps.put("CropRect", p0); }
        MediaImage() { this((java.nio.ByteBuffer) null, (java.nio.ByteBuffer) null, (boolean) false, (long) 0L, (int) 0, (int) 0, (android.graphics.Rect) null); }
    }
    public static final class MetricsConstants {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final java.lang.String CODEC = "android.media.mediacodec.codec";
        public static final java.lang.String ENCODER = "android.media.mediacodec.encoder";
        public static final java.lang.String HEIGHT = "android.media.mediacodec.height";
        public static final java.lang.String MIME_TYPE = "android.media.mediacodec.mime";
        public static final java.lang.String MODE = "android.media.mediacodec.mode";
        public static final java.lang.String MODE_AUDIO = "audio";
        public static final java.lang.String MODE_VIDEO = "video";
        public static final java.lang.String ROTATION = "android.media.mediacodec.rotation";
        public static final java.lang.String SECURE = "android.media.mediacodec.secure";
        public static final java.lang.String WIDTH = "android.media.mediacodec.width";
        protected MetricsConstants() {}
    }
    public interface OnFirstTunnelFrameReadyListener {
        void onFirstTunnelFrameReady(android.media.MediaCodec p0);
    }
    public interface OnFrameRenderedListener {
        void onFrameRendered(android.media.MediaCodec p0, long p1, long p2);
    }
    public static final class OutputFrame {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public java.util.ArrayDeque getBufferInfos() { return (java.util.ArrayDeque) meglerProps.get("BufferInfos"); }
        public java.util.Set getChangedKeys() { return (meglerProps.get("ChangedKeys") != null ? (java.util.Set) meglerProps.get("ChangedKeys") : new java.util.HashSet()); }
        public int getFlags() { return (meglerProps.get("Flags") instanceof Integer ? (Integer) meglerProps.get("Flags") : 0); }
        public android.media.MediaFormat getFormat() { return (android.media.MediaFormat) meglerProps.get("Format"); }
        public android.hardware.HardwareBuffer getHardwareBuffer() { return (android.hardware.HardwareBuffer) meglerProps.get("HardwareBuffer"); }
        public android.media.MediaCodec.LinearBlock getLinearBlock() { return (android.media.MediaCodec.LinearBlock) meglerProps.get("LinearBlock"); }
        public long getPresentationTimeUs() { return (meglerProps.get("PresentationTimeUs") instanceof Long ? (Long) meglerProps.get("PresentationTimeUs") : 0L); }
        protected OutputFrame() {}
    }
    public static class ParameterDescriptor {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public java.lang.String getName() { return (java.lang.String) meglerProps.get("Name"); }
        public int getType() { return (meglerProps.get("Type") instanceof Integer ? (Integer) meglerProps.get("Type") : 0); }
        protected ParameterDescriptor() {}
    }
    public static final class QueueRequest {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public void queue() {}
        public android.media.MediaCodec.QueueRequest setByteBufferParameter(java.lang.String p0, java.nio.ByteBuffer p1) { return this; }
        public android.media.MediaCodec.QueueRequest setEncryptedLinearBlock(android.media.MediaCodec.LinearBlock p0, int p1, int p2, android.media.MediaCodec.CryptoInfo p3) { return this; }
        public android.media.MediaCodec.QueueRequest setFlags(int p0) { meglerProps.put("Flags", Integer.valueOf(p0)); return this; }
        public android.media.MediaCodec.QueueRequest setFloatParameter(java.lang.String p0, float p1) { return this; }
        public android.media.MediaCodec.QueueRequest setHardwareBuffer(android.hardware.HardwareBuffer p0) { meglerProps.put("HardwareBuffer", p0); return this; }
        public android.media.MediaCodec.QueueRequest setIntegerParameter(java.lang.String p0, int p1) { return this; }
        public android.media.MediaCodec.QueueRequest setLinearBlock(android.media.MediaCodec.LinearBlock p0, int p1, int p2) { return this; }
        public android.media.MediaCodec.QueueRequest setLongParameter(java.lang.String p0, long p1) { return this; }
        public android.media.MediaCodec.QueueRequest setMultiFrameEncryptedLinearBlock(android.media.MediaCodec.LinearBlock p0, java.util.ArrayDeque p1, java.util.ArrayDeque p2) { return this; }
        public android.media.MediaCodec.QueueRequest setMultiFrameLinearBlock(android.media.MediaCodec.LinearBlock p0, java.util.ArrayDeque p1) { return this; }
        public android.media.MediaCodec.QueueRequest setPresentationTimeUs(long p0) { meglerProps.put("PresentationTimeUs", Long.valueOf(p0)); return this; }
        public android.media.MediaCodec.QueueRequest setStringParameter(java.lang.String p0, java.lang.String p1) { return this; }
        protected QueueRequest() {}
    }
}

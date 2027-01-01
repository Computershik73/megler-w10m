// Overlay: video via the existing media host and serialized player lifecycle.
package android.media;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.FileDescriptor;
import java.util.Map;

/**
 * Films, whatever comes from the network, and long recordings are megler.media.Player's (mFilm): read a part at a time, decoded by MediaCodec. A sound
 * that is no more than a few megabytes, a game's music, is decoded as it plays by the mixer's own decoders (megler.Audio: Ogg Vorbis, MP3, AAC,
 * WAV...) -- but for Opus, which MediaCodec decodes whatever the phone has decoders of -- and so is whatever megler.media's readers do not know, a film too: from its file whole, through Media Foundation, paced by its times.
 */
public class MediaPlayer implements AudioRouting, VolumeAutomation {
    public interface OnCompletionListener { void onCompletion(MediaPlayer mp); }
    public interface OnPreparedListener { void onPrepared(MediaPlayer mp); }
    public interface OnErrorListener { boolean onError(MediaPlayer mp, int what, int extra); }
    public interface OnSeekCompleteListener { void onSeekComplete(MediaPlayer mp); }
    public interface OnInfoListener { boolean onInfo(MediaPlayer mp, int what, int extra); }
    public interface OnBufferingUpdateListener { void onBufferingUpdate(MediaPlayer mp, int percent); }
    public interface OnVideoSizeChangedListener { void onVideoSizeChanged(MediaPlayer mp, int w, int h); }
    public interface OnTimedTextListener { void onTimedText(MediaPlayer mp, TimedText text); }
    public static final int MEDIA_ERROR_UNKNOWN = 1, MEDIA_ERROR_SERVER_DIED = 100, MEDIA_ERROR_NOT_VALID_FOR_PROGRESSIVE_PLAYBACK = 200, MEDIA_ERROR_IO = -1004, MEDIA_ERROR_MALFORMED = -1007, MEDIA_ERROR_UNSUPPORTED = -1010, MEDIA_ERROR_TIMED_OUT = -110;
    public static final int MEDIA_INFO_UNKNOWN = 1, MEDIA_INFO_VIDEO_RENDERING_START = 3, MEDIA_INFO_BUFFERING_START = 701, MEDIA_INFO_BUFFERING_END = 702, MEDIA_INFO_NOT_SEEKABLE = 801;
    public static final int SEEK_PREVIOUS_SYNC = 0, SEEK_NEXT_SYNC = 1, SEEK_CLOSEST_SYNC = 2, SEEK_CLOSEST = 3;
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT = 1, VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING = 2;
    private static final int IDLE = 0, INITIALIZED = 1, PREPARING = 2, PREPARED = 3, STARTED = 4, PAUSED = 5, COMPLETED = 6, STOPPED = 7, ERROR = 8, END = 9;
    private final Object mLock = new Object();
    private final Handler mMain;
    private volatile int mState = IDLE;
    private volatile int mGeneration;
    private String mUrl; private Map<String, String> mHeaders;
    private int mWidth, mHeight;
    private android.view.Surface mSurface;
    private int mScaling = VIDEO_SCALING_MODE_SCALE_TO_FIT;
    private OnVideoSizeChangedListener mOnVideoSize;
    private long mClockNs;
    private boolean mClockAudio;
    private byte[] mBytes; private int mFd = -1; private long mFdOff, mFdLen;
    private MediaDataSource mSource;
    private megler.media.Player mFilm;
    /** Up to so many bytes a sound is the mixer's own decoders'. */
    private static final long LONG = 8 << 20;
    private FileDescriptor mOwnFd;   /* our dup of the app's descriptor, as Android's own setDataSource keeps one: closed at reset */
    private long mDec; private int mRate, mChannels, mDuration;
    private int mTrack = -1;
    private Thread mThread;
    private volatile boolean mLooping, mStopThread;
    private volatile int mSeekTo = -1;
    private long mPosBase; private int mPosBaseMs;
    private float mL = 1, mR = 1;
    private int mSession = AudioManager.meglerNewSession();
    private OnCompletionListener mOnCompletion; private OnPreparedListener mOnPrepared; private OnErrorListener mOnError; private OnSeekCompleteListener mOnSeek; private OnInfoListener mOnInfo; private MediaPlayer mNext;
    public MediaPlayer() { Looper l = Looper.myLooper(); mMain = new Handler(l != null ? l : Looper.getMainLooper()); }
    public MediaPlayer(Context c) { this(); }
    public static MediaPlayer create(Context c, int resId) { return create(c, resId, null, 0); }
    public static MediaPlayer create(Context c, int resId, AudioAttributes a, int session) {
        try { MediaPlayer mp = made(a, session); try (java.io.InputStream in = c.getResources().openRawResource(resId)) { mp.mBytes = megler.Audio.readAll(in); } mp.mState = INITIALIZED; mp.prepare(); return mp; }
        catch (Exception e) { android.util.Log.w("MediaPlayer", "create failed for resource " + resId + ": " + e); return null; }
    }
    public static MediaPlayer create(Context c, Uri u) { return create(c, u, null); }
    public static MediaPlayer create(Context c, Uri u, android.view.SurfaceHolder h) { return create(c, u, h, null, 0); }
    public static MediaPlayer create(Context c, Uri u, android.view.SurfaceHolder h, AudioAttributes a, int session) {
        try { MediaPlayer mp = made(a, session); mp.setDataSource(c, u); mp.setDisplay(h); mp.prepare(); return mp; }
        catch (Exception e) { android.util.Log.w("MediaPlayer", "create failed for " + u + ": " + e); return null; }
    }
    /* (For what it plays, and in which session, as the app has said: neither was looked at until 2026-12-29.) */
    private static MediaPlayer made(AudioAttributes a, int session) {
        final MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(a != null ? a : new AudioAttributes.Builder().build());
        if (session > 0) mp.setAudioSessionId(session);
        return mp;
    }
    /* (Or in error, as Android has it: a player that has failed may be given another source.) */
    private void checkIdle() { if (mState != IDLE && mState != ERROR) throw new IllegalStateException("setDataSource called in state " + mState); }
    public void setDataSource(String path) throws java.io.IOException { setDataSource(path, null); }
    public void setDataSource(String path, Map<String, String> headers) throws java.io.IOException {
        checkIdle();
        if (path == null) throw new IllegalArgumentException("null source");
        if (path.startsWith("http://") || path.startsWith("https://")) {
            mUrl = path;
            mHeaders = headers == null ? null : new java.util.HashMap<>(headers);
        } else {
            String file = path.startsWith("file://") ? Uri.parse(path).getPath() : path;
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) { setDataSource(in.getFD()); }
        }
        mState = INITIALIZED;
    }
    private static byte[] readSource(java.io.InputStream in) throws java.io.IOException { return readSource(in, 256); }
    private static byte[] readSource(java.io.InputStream in, int megabytes) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() > (megabytes << 20) - n) throw new java.io.IOException("media source exceeds " + megabytes + " MiB");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
    public void setDataSource(Context c, Uri u) throws java.io.IOException { setDataSource(c, u, null); }
    public void setDataSource(Context c, Uri u, Map<String, String> headers) throws java.io.IOException {
        checkIdle();
        String scheme = u.getScheme();
        if (scheme == null || "file".equals(scheme)) { setDataSource(u.getPath(), headers); return; }
        if ("http".equals(scheme) || "https".equals(scheme)) { setDataSource(u.toString(), headers); return; }
        // By its descriptor, as Android does; a provider that only hands over a pipe's end is read to its end first.
        try (AssetFileDescriptor a = c.getContentResolver().openAssetFileDescriptor(u, "r")) {
            if (a != null && a.getParcelFileDescriptor() != null && a.getParcelFileDescriptor().getStatSize() >= 0) { setDataSource(a); return; }
        } catch (java.io.IOException | RuntimeException e) { /* (the stream says what is wrong, if something is) */ }
        try (java.io.InputStream in = c.getContentResolver().openInputStream(u)) { mBytes = readSource(in); }
        mState = INITIALIZED;
    }
    public void setDataSource(Context c, Uri u, Map<String, String> headers, java.util.List<?> cookies) throws java.io.IOException { setDataSource(c, u, headers); }
    public void setDataSource(FileDescriptor fd) throws java.io.IOException { setDataSource(fd, 0, -1); }
    public void setDataSource(FileDescriptor fd, long offset, long length) throws java.io.IOException {
        checkIdle();
        /* Android's setDataSource dups the descriptor: cocos2d-x's Cocos2dxMusic closes its FileInputStream right after
           (Metal Slug 3's background music), and prepare() read from a closed one -- "unsupported or damaged media source". */
        FileDescriptor own = null;
        try { own = (FileDescriptor) Class.forName("android.system.Os").getMethod("dup", FileDescriptor.class).invoke(null, fd); } catch (Throwable t) { own = null; }
        int n = megler.Audio.fdOf(own != null ? own : fd);
        if (n < 0) { closeOwnFd(own); throw new java.io.IOException("not a file descriptor Megler can read"); }
        closeOwnFd(mOwnFd);
        mOwnFd = own;
        mFd = n; mFdOff = offset; mFdLen = length; mState = INITIALIZED;
    }
    public void setDataSource(AssetFileDescriptor afd) throws java.io.IOException {
        if (afd.getFileDescriptor() != null && megler.Audio.fdOf(afd.getFileDescriptor()) >= 0) setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getDeclaredLength());   /* the declared length, as Android's: none (-1) is the whole file */
        else if (afd.meglerAssetName() != null) { checkIdle(); mBytes = megler.Native.readAsset(afd.meglerAssetName()); if (mBytes == null) throw new java.io.IOException("no asset " + afd.meglerAssetName()); mState = INITIALIZED; }
        else throw new java.io.IOException("unreadable AssetFileDescriptor");
    }
    public void setDataSource(MediaDataSource ds) throws java.io.IOException {
        checkIdle();
        if (ds == null) throw new IllegalArgumentException("null source");
        mSource = ds;
        mState = INITIALIZED;
    }
    private static byte[] readSource(MediaDataSource ds) throws java.io.IOException {
        long size = ds.getSize();
        if (size <= 0 || size > (256 << 20)) throw new java.io.IOException("media data source of unknown size");
        byte[] all = new byte[(int) size];
        int off = 0;
        while (off < size) { int r = ds.readAt(off, all, off, (int) size - off); if (r <= 0) throw new java.io.EOFException("media source ended early"); off += r; }
        return all;
    }
    public void prepare() throws java.io.IOException {
        int gen;
        synchronized (mLock) {
            if (mState != INITIALIZED && mState != STOPPED) throw new IllegalStateException("prepare called in state " + mState);
            mState = PREPARING; gen = mGeneration;
        }
        try { open(gen); }
        catch (java.io.IOException | RuntimeException e) {
            synchronized (mLock) { if (gen == mGeneration && mState == PREPARING) mState = ERROR; }
            throw e;
        }
        ready(gen);
    }
    /**
     * It is ready: told by the app's queue, after a prepare() that waited for it as after a prepareAsync(), and whatever the player has been told to do since, as Android's tells it. An app
     * makes its player by create() and says only then what is to be done once it is ready: to start it. (Until 2026-12-30 it was told after prepareAsync() alone, and such an app was silent.)
     */
    private void ready(final int gen) { mMain.post(() -> { if (gen == mGeneration && mOnPrepared != null) mOnPrepared.onPrepared(this); }); }
    /*
     * What the film's player says, on its threads: told to the app on its own, for as long as it is this source's. The player does not hold this object: one
     * its app has forgotten is released as it is collected, as Android's is -- but not while it plays (sPlay).
     */
    private interface Say { void to(MediaPlayer mp); }
    private static megler.media.Player.Told told(MediaPlayer self, final int gen) {
        final java.lang.ref.WeakReference<MediaPlayer> who = new java.lang.ref.WeakReference<>(self);
        return new megler.media.Player.Told() {
            private void say(final Say what) {
                final MediaPlayer mp = who.get();
                if (mp != null) mp.mMain.post(() -> { if (gen == mp.mGeneration) what.to(mp); });
            }
            private void info(final int what) { say(mp -> { if (mp.mOnInfo != null) mp.mOnInfo.onInfo(mp, what, 0); }); }
            @Override public void seeked() { say(mp -> { if (mp.mOnSeek != null) mp.mOnSeek.onSeekComplete(mp); }); }
            @Override public void ended() {
                final MediaPlayer it = who.get();
                if (it == null) return;
                synchronized (it.mLock) { if (gen != it.mGeneration || it.mState != STARTED) return; it.mState = COMPLETED; it.told(); }
                it.over(gen);
            }
            @Override public void failed(Exception e) { final int extra = e instanceof java.io.IOException ? MEDIA_ERROR_IO : MEDIA_ERROR_UNKNOWN; say(mp -> mp.fail(MEDIA_ERROR_UNKNOWN, extra)); }
            @Override public void shown() { info(MEDIA_INFO_VIDEO_RENDERING_START); }
            @Override public void waits(boolean waits) { info(waits ? MEDIA_INFO_BUFFERING_START : MEDIA_INFO_BUFFERING_END); }
            @Override public void read(final int percent) { say(mp -> { if (mp.mOnBuffering != null) mp.mOnBuffering.onBufferingUpdate(mp, percent); }); }
        };
    }
    /**
     * It has come to its end, on the thread that has seen it: the player set to go on after it does so at once, whatever the app's main thread is at, as Android's media server has
     * it (an album without gaps); then the app is told. (Until 2026-12-29 the next was started by the main thread, when it came to it, and was not told that it was.)
     */
    private void over(final int gen) {
        final MediaPlayer next = mNext;
        if (next != null) try {
            next.start();
            if (next.mState == STARTED) next.mMain.post(() -> { if (next.mState != END && next.mOnInfo != null) next.mOnInfo.onInfo(next, MEDIA_INFO_STARTED_AS_NEXT, 0); });
        } catch (IllegalStateException e) { android.util.Log.w("MediaPlayer", "the next player did not start: " + e.getMessage()); }
        mMain.post(() -> {
            if (gen != mGeneration) return;
            playing(this, mState == STARTED);
            if (mOnCompletion != null) mOnCompletion.onCompletion(this);
        });
    }
    private static final java.util.HashSet<MediaPlayer> sPlay = new java.util.HashSet<>();
    private static void playing(MediaPlayer mp, boolean plays) { synchronized (sPlay) { if (plays) sPlay.add(mp); else sPlay.remove(mp); } mp.screen(plays); }
    /** The source as megler.media.Player has it; null where it is the mixer's own decoders': a short sound, or something with a part the player has no decoder for (`anyway`: that too). */
    private megler.media.Player film(int gen, boolean anyway) throws java.io.IOException {
        final byte[] bytes; final FileDescriptor fd; final long offset, length; final String url; final Map<String, String> headers; final MediaDataSource source;
        synchronized (mLock) { bytes = mBytes; fd = mOwnFd; offset = mFdOff; length = mFdLen; url = mUrl; headers = mHeaders; source = mSource; }
        if (url == null && bytes == null && source == null && fd == null) return null;
        final megler.media.Bytes in;
        try {
            in = url != null ? megler.media.Bytes.of(new java.net.URL(url), headers) : bytes != null ? megler.media.Bytes.of(bytes)
                : source != null ? megler.media.Bytes.of(source, false) : megler.media.Bytes.of(fd, offset, length);
        } catch (java.io.IOException e) {
            throw url != null ? new NotReached(e) : e;
        }
        megler.media.Player p = null;
        boolean keep = false;
        try {
            p = new megler.media.Player(in, told(this, gen));
            keep = anyway || (p.lacks == null || url != null) && (url != null || p.video() || p.opus() || in.size() < 0 || in.size() > LONG);
            return keep ? p : null;
        } finally {
            if (!keep) { if (p != null) p.close(); else in.close(); }
        }
    }
    /** An address that does not answer: no one else is to ask it. */
    private static final class NotReached extends java.io.IOException { NotReached(java.io.IOException e) { super(e.getMessage(), e); } }
    /** The source is `film`'s from now on. */
    private boolean plays(megler.media.Player film, int gen) {
        synchronized (mLock) {
            if (gen == mGeneration && mState == PREPARING) {
                mFilm = film;
                mDuration = film.durationUs() < 0 ? -1 : (int) Math.min(Integer.MAX_VALUE, film.durationUs() / 1000);
                mWidth = film.width();
                mHeight = film.height();
                film.volume(mL * mShaped, mR * mShaped);
                film.stream(mStream);
                film.session(mSession);
                film.speed(mSpeed, mPitch);
                film.looping(mLooping);
                film.scaling(mScaling);
                if (mSurface != null) film.surface(mSurface);
                mState = PREPARED;
                if (mWidth > 0) mMain.post(() -> { if (gen == mGeneration && mOnVideoSize != null) mOnVideoSize.onVideoSizeChanged(this, mWidth, mHeight); });
                return true;
            }
        }
        film.close();
        return false;
    }
    private void open(int gen) throws java.io.IOException {
        final byte[] initial; final int fd; final long offset, length; final String url; final Map<String,String> headers; final MediaDataSource source;
        synchronized (mLock) { initial = mBytes; fd = mFd; offset = mFdOff; length = mFdLen; url = mUrl; headers = mHeaders; source = mSource; }
        try {
            final megler.media.Player film = film(gen, false);
            if (film != null) { plays(film, gen); return; }
        } catch (NotReached e) {
            synchronized (mLock) { if (gen == mGeneration && mState == PREPARING) mState = ERROR; }
            throw e;
        } catch (java.io.IOException e) {
            // (Of no kind its readers know: Media Foundation may.)
            android.util.Log.i("MediaPlayer", "not megler.media's: " + e.getMessage() + (e.getCause() != null ? ": " + e.getCause().getMessage() : ""));
        }
        byte[] bytes = source != null ? readSource(source) : initial;
        if (url != null) {
            java.net.URLConnection connection = new java.net.URL(url).openConnection();
            connection.setConnectTimeout(15000); connection.setReadTimeout(15000);
            if (headers != null) for (Map.Entry<String,String> e : headers.entrySet()) connection.setRequestProperty(e.getKey(), e.getValue());
            // (One that does not say how long it is may have no end.)
            try (java.io.InputStream in = connection.getInputStream()) { bytes = readSource(in, connection.getContentLength() < 0 ? 32 : 256); }
            finally { if (connection instanceof java.net.HttpURLConnection) ((java.net.HttpURLConnection)connection).disconnect(); }
        }
        long d = bytes != null ? megler.Audio.decOpen(bytes) : fd >= 0 ? megler.Audio.decOpenFd(fd, offset, length) : 0;
        synchronized (mLock) {
            if (gen != mGeneration || mState != PREPARING) { if (d != 0) megler.Audio.decClose(d); return; }
        }
        if (d == 0) {
            // (What of it can be played is, then: a film whose sound has no decoder here is seen.)
            megler.media.Player film = null;
            try { film = film(gen, true); } catch (java.io.IOException e) { /* (said below) */ }
            if (film != null) { plays(film, gen); return; }
        }
        synchronized (mLock) {
            if (gen != mGeneration || mState != PREPARING) { if (d != 0) megler.Audio.decClose(d); return; }
            if (d == 0) { mState = ERROR; throw new java.io.IOException("unsupported or damaged media source"); }
            int[] info = new int[5]; megler.Audio.decInfo(d, info);
            mDec = d; mRate = info[0]; mChannels = info[1]; mDuration = info[2]; mWidth = info[3]; mHeight = info[4];
            mState = PREPARED; resetPosition(0);
            mMain.post(() -> { if (gen == mGeneration && mOnVideoSize != null) mOnVideoSize.onVideoSizeChanged(this, mWidth, mHeight); });
        }
    }
    public void prepareAsync() {
        final int gen;
        synchronized (mLock) {
            if (mState != INITIALIZED && mState != STOPPED) throw new IllegalStateException("prepareAsync called in state " + mState);
            mState = PREPARING; gen = mGeneration;
        }
        new Thread(() -> {
            try { open(gen); ready(gen); }
            catch (java.io.IOException e) { mMain.post(() -> { if (gen == mGeneration && mState != END) fail(MEDIA_ERROR_UNKNOWN, MEDIA_ERROR_IO); }); }
        }, "MediaPlayer prepare").start();
    }
    /*
     * What Android's audio service hears of a player (megler.Sounding: AudioManager.getActivePlaybackConfigurations), said wherever its state may have changed; and the shapes of its
     * volume, once it has one (createVolumeShaper), which go by the time it has played.
     */
    private AudioPlaybackConfiguration mPlayer;
    private AudioAttributes mAttributes;
    private void told() {
        final int state = mState;
        if (mPlayer == null) {
            if (state != STARTED) return;
            mPlayer = megler.Sounding.player(AudioPlaybackConfiguration.PLAYER_TYPE_JAM_MEDIAPLAYER, mSession, mAttributes != null ? mAttributes : new AudioAttributes.Builder().setLegacyStreamType(mStream).build());
        }
        final MeglerShapes shapes = mShapes;
        synchronized (mPlayed) {
            final boolean plays = state == STARTED;
            if (plays != mPlayedFrom >= 0) { if (plays) mPlayedFrom = System.nanoTime(); else { mPlayedNs += System.nanoTime() - mPlayedFrom; mPlayedFrom = -1; } }
        }
        megler.Sounding.state(mPlayer, state == STARTED ? AudioPlaybackConfiguration.PLAYER_STATE_STARTED : state == PAUSED ? AudioPlaybackConfiguration.PLAYER_STATE_PAUSED
            : state == END ? AudioPlaybackConfiguration.PLAYER_STATE_RELEASED : AudioPlaybackConfiguration.PLAYER_STATE_STOPPED);
        if (shapes != null) { if (state == STARTED) shapes.go(); else if (state == END) shapes.close(); }
    }
    private final Object mPlayed = new Object();
    private long mPlayedNs, mPlayedFrom = -1;
    private MeglerShapes mShapes;
    private volatile float mShaped = 1;
    /** A curve its volume goes along while it plays (VolumeShaper), beside the volume the app sets. */
    public VolumeShaper createVolumeShaper(VolumeShaper.Configuration configuration) {
        synchronized (mPlayed) {
            if (mShapes == null) mShapes = new MeglerShapes(new MeglerShapes.Sound() {
                @Override public boolean playing() { return mState == STARTED; }
                @Override public long played() { synchronized (mPlayed) { return (mPlayedNs + (mPlayedFrom >= 0 ? System.nanoTime() - mPlayedFrom : 0)) / 1000000; } }
                @Override public double rate() { return 1000; }
                @Override public void shaped(float volume) { mShaped = volume; synchronized (mLock) { applyVolume(); } }
            });
        }
        return new VolumeShaper(configuration, mShapes);
    }
    private void fail(int what, int extra) {
        mState = ERROR;
        playing(this, false);
        told();
        boolean handled = mOnError != null && mOnError.onError(this, what, extra);
        if (!handled && mOnCompletion != null) mOnCompletion.onCompletion(this);
    }
    /**
     * What Android answers to a call that its state does not allow: no exception, for that is a released player's alone, but an error told a little later (-38, INVALID_OPERATION),
     * and the player is in error until it is reset. (start() and seekTo() threw here until 2026-12-29, and an app ended that goes on on a phone.) With mLock held.
     */
    private void notNow(String what) {
        if (mState == END) throw new IllegalStateException(what + " called on a released player");
        android.util.Log.e("MediaPlayerNative", what + " called in state " + mState);
        final int gen = mGeneration;
        mState = ERROR;
        told();
        mMain.post(() -> { if (gen == mGeneration && mState == ERROR) fail(-38, 0); });
    }
    public void start() {
        synchronized (mLock) {
            if (mState != PREPARED && mState != PAUSED && mState != COMPLETED && mState != STARTED) { notNow("start"); return; }
            if (mFilm != null) {
                if (mState == COMPLETED) mFilm.seek(0, SEEK_PREVIOUS_SYNC);
                mState = STARTED;
                playing(this, true);
                mFilm.start();
                told();
                return;
            }
            if (mState == COMPLETED) { megler.Audio.decSeek(mDec, 0); resetPosition(0); }
            if (mTrack < 0 && mRate > 0 && mChannels > 0) {
                mTrack = megler.Audio.trackOpen(mRate, mChannels);
                applyVolume();
                // (in its stream, at that stream's volume, the phone's: AudioManager)
                if (mTrack >= 0) { megler.Audio.trackStream(mTrack, mStream); megler.Audio.trackSession(mTrack, mSession); AudioManager.meglerSounding(); }
                if (mTrack >= 0 && (mSpeed != 1 || mPitch != 1)) megler.Audio.trackSpeed(mTrack, mRate, mSpeed, mPitch);
                resetPosition(mPosBaseMs);
            }
            if (mRate > 0 && mChannels > 0 && mTrack < 0) { fail(MEDIA_ERROR_UNKNOWN, MEDIA_ERROR_IO); return; }
            if (mState != STARTED) mClockNs = System.nanoTime();
            if (mTrack >= 0) megler.Audio.trackPlay(mTrack, true);
            mState = STARTED;
            told();
            if (mThread == null) {
                mStopThread = false;
                final int gen = mGeneration;
                mThread = new Thread(() -> pump(gen), "MediaPlayer");
                mThread.setDaemon(true);
                mThread.start();
            }
            mLock.notifyAll();
        }
    }
    /** One worker owns decode and writes without blocking while holding mLock.
     * stop/reset serialize with it, so no native decoder or mixer track is freed in use. */
    private void pump(final int gen) {
        short[] samples = new short[2048 * Math.max(1, mChannels)];
        android.graphics.Bitmap picture = null;
        long[] pts = new long[1];
        int pending = 0, off = 0;
        boolean audioEnd = mChannels <= 0, videoEnd = mWidth <= 0 || mHeight <= 0, frame = false, shown = false, over = false;
        try {
            if (!videoEnd) picture = android.graphics.Bitmap.createBitmap(mWidth, mHeight, android.graphics.Bitmap.Config.ARGB_8888);
            while (!over) {
                synchronized (mLock) {
                    if (gen != mGeneration || mStopThread) return;
                    if (mSeekTo >= 0) {
                        if (mTrack >= 0) megler.Audio.trackFlush(mTrack);
                        megler.Audio.decSeek(mDec, mSeekTo); resetPosition(mSeekTo);
                        mSeekTo = -1; pending = off = 0; frame = false;
                        audioEnd = mChannels <= 0; videoEnd = picture == null;
                        mMain.post(() -> { if (gen == mGeneration && mOnSeek != null) mOnSeek.onSeekComplete(this); });
                    }
                    if (mState != STARTED) { mLock.wait(); continue; }
                    if (!audioEnd && off == pending) {
                        pending = megler.Audio.decRead(mDec, samples); off = 0;
                        if (pending <= 0) audioEnd = true;
                    }
                    if (off < pending) {
                        int n = megler.Audio.trackWrite(mTrack, samples, off, pending - off, false);
                        if (n < 0) throw new IllegalStateException("audio output failed");
                        off += n;
                    }
                    if (!videoEnd && !frame) {
                        int n = megler.Audio.decVideo(mDec, picture, pts);
                        if (n < 0) throw new IllegalStateException("video decode failed");
                        videoEnd = n == 0; frame = n > 0;
                    }
                    int now = position();
                    if (frame && pts[0] <= (long)now * 1000) {
                        if (drawFrame(picture) && !shown) {
                            shown = true;
                            mMain.post(() -> { if (gen == mGeneration && mOnInfo != null) mOnInfo.onInfo(this, MEDIA_INFO_VIDEO_RENDERING_START, 0); });
                        }
                        frame = false;
                    }
                    boolean drained = mTrack < 0 || megler.Audio.trackPending(mTrack) == 0;
                    // Once audio ends, keep a monotonic clock for any remaining video.
                    if (audioEnd && drained && mClockAudio) { mPosBaseMs = now; mClockNs = System.nanoTime(); mClockAudio = false; }
                    if (audioEnd && videoEnd && !frame && off >= pending && drained && (picture == null || mDuration <= 0 || now >= mDuration)) {
                        if (mLooping) { mSeekTo = 0; continue; }
                        mState = COMPLETED; mThread = null;
                        told();
                        if (mTrack >= 0) megler.Audio.trackPlay(mTrack, false);
                        over = true;
                    } else mLock.wait(5);
                }
            }
            over(gen);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (RuntimeException e) {
            mMain.post(() -> { if (gen == mGeneration) fail(MEDIA_ERROR_UNKNOWN, MEDIA_ERROR_IO); });
        } finally {
            if (picture != null) picture.recycle();
            synchronized (mLock) { if (mThread == Thread.currentThread()) mThread = null; }
        }
    }
    private boolean drawFrame(android.graphics.Bitmap picture) {
        android.view.Surface surface = mSurface;
        if (surface == null || !surface.isValid()) return false;
        android.graphics.Canvas canvas = null;
        try {
            canvas = surface.lockCanvas(null);
            if (canvas == null) return false;
            float sx = (float)canvas.getWidth() / mWidth, sy = (float)canvas.getHeight() / mHeight;
            float scale = mScaling == VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING ? Math.max(sx, sy) : Math.min(sx, sy);
            float w = mWidth * scale, h = mHeight * scale;
            canvas.drawColor(android.graphics.Color.BLACK);
            canvas.drawBitmap(picture, null, new android.graphics.RectF((canvas.getWidth()-w)/2, (canvas.getHeight()-h)/2, (canvas.getWidth()+w)/2, (canvas.getHeight()+h)/2), null);
            return true;
        } catch (IllegalStateException | IllegalArgumentException e) { return false; }
        finally { if (canvas != null) surface.unlockCanvasAndPost(canvas); }
    }
    private void resetPosition(int ms) {
        mPosBase = mTrack >= 0 ? megler.Audio.trackPosition(mTrack) : 0;
        mPosBaseMs = ms; mClockNs = System.nanoTime(); mClockAudio = mTrack >= 0;
    }
    private int position() {
        long elapsed = mClockAudio && mRate > 0 ? Math.max(0, megler.Audio.trackHeard(mTrack)-mPosBase)*1000/mRate : mState == STARTED ? (long)((System.nanoTime()-mClockNs)/1000000*(double)mSpeed) : 0;
        return (int)Math.min(Integer.MAX_VALUE, mPosBaseMs + elapsed);
    }
    public void pause() {
        synchronized (mLock) {
            if (mFilm != null) { if (mState == STARTED) { mState = PAUSED; playing(this, false); mFilm.pause(); told(); } return; }
            if (mState == STARTED) {
                int now = position();
                if (mTrack >= 0) megler.Audio.trackPlay(mTrack, false);
                mState = PAUSED; resetPosition(now);
                told();
            }
        }
    }
    public void stop() {
        final megler.media.Player film;
        synchronized (mLock) {
            if (mState == END) return;
            /* (Of one that was never prepared there is nothing to stop: Android tells of that as of the others.) */
            if (mState == IDLE || mState == INITIALIZED || mState == ERROR) { notNow("stop"); return; }
            film = stopped();
        }
        if (film != null) film.close();
    }
    /** With mLock held: nothing plays any more. The film's player, to be closed once the lock is let go of: its thread may be waiting for it. */
    private megler.media.Player stopped() {
        final megler.media.Player film = mFilm;
        mFilm = null;
        playing(this, false);
        ++mGeneration; mStopThread = true; mLock.notifyAll(); mThread = null;
        if (mTrack >= 0) { megler.Audio.trackPlay(mTrack, false); megler.Audio.trackClose(mTrack); mTrack = -1; }
        if (mDec != 0) { megler.Audio.decClose(mDec); mDec = 0; }
        mState = STOPPED;
        told();
        return film;
    }
    public void reset() {
        final megler.media.Player film;
        final MediaDataSource source;
        synchronized (mLock) { if (mState == END) return; source = mSource; film = emptied(); }
        if (film != null) film.close();
        closed(source);
    }
    /* (The app's own source, once nothing reads from it any more: Android's player closes it so.) */
    private static void closed(MediaDataSource source) {
        if (source != null) try { source.close(); } catch (java.io.IOException | RuntimeException e) { android.util.Log.w("MediaPlayer", "the app's source did not close: " + e); }
    }
    private megler.media.Player emptied() {
        final megler.media.Player film = stopped();
        mSpeed = mPitch = 1; mNext = null; mBytes = null; mSource = null; mUrl = null; mHeaders = null; mFd = -1; closeOwnFd(mOwnFd); mOwnFd = null; mWidth = mHeight = 0; mState = IDLE; mSeekTo = -1;
        return film;
    }
    private static void closeOwnFd(FileDescriptor fd) {
        if (fd != null) try { Class.forName("android.system.Os").getMethod("close", FileDescriptor.class).invoke(null, fd); } catch (Throwable ignored) {}
    }
    public void release() {
        final megler.media.Player film;
        final MediaDataSource source;
        synchronized (mLock) { if (mState == END) return; source = mSource; film = emptied(); mState = END; told(); mSurface = null; mOnCompletion = null; mOnPrepared = null; mOnError = null; mOnSeek = null; mOnInfo = null; mOnVideoSize = null; mOnBuffering = null; }
        if (film != null) film.close();
        closed(source);
    }
    public boolean isPlaying() { return mState == STARTED; }
    public boolean isLooping() { return mLooping; }
    public void setLooping(boolean l) { synchronized (mLock) { mLooping = l; if (mFilm != null) mFilm.looping(l); } }
    /** The one that goes on when this has come to its end, prepared already; null: none. What Android refuses is refused. */
    public void setNextMediaPlayer(MediaPlayer next) {
        if (mState == END) throw new IllegalStateException("This player not initialized");
        if (next != null && next.mState == END) throw new IllegalStateException("That player not initialized");
        if (next == this) throw new IllegalArgumentException("Next player can't be self");
        if (mState == IDLE) throw new IllegalArgumentException("setNextMediaPlayer failed.: status=0xFFFFFFED");
        if (next != null && next.mState != PREPARED && next.mState != PAUSED && next.mState != COMPLETED) throw new IllegalStateException("next player is not prepared");
        mNext = next;
    }
    public void setVolume(float l, float r) {
        synchronized (mLock) {
            mL = Math.max(0, Math.min(1, l)); mR = Math.max(0, Math.min(1, r));
            applyVolume();
        }
    }
    /* With mLock held. */
    private void applyVolume() {
        final float l = mL * mShaped, r = mR * mShaped;
        if (mFilm != null) mFilm.volume(l, r); else if (mTrack >= 0) megler.Audio.trackVolume(mTrack, l, r);
    }
    public void setVolume(float v) { setVolume(v, v); }
    public void seekTo(int ms) { seekTo((long) ms, SEEK_PREVIOUS_SYNC); }
    private void seekSound(int ms) {
        synchronized (mLock) {
            if (mDec == 0) return;
            ms = Math.max(0, mDuration > 0 ? Math.min(ms, mDuration) : ms);
            if (mThread != null) { mSeekTo = ms; mLock.notifyAll(); }
            else {
                megler.Audio.decSeek(mDec, ms); if (mTrack >= 0) megler.Audio.trackFlush(mTrack); resetPosition(ms);
                final int gen = mGeneration;
                mMain.post(() -> { if (gen == mGeneration && mOnSeek != null) mOnSeek.onSeekComplete(this); });
            }
            if (mState == COMPLETED) mState = PAUSED;
        }
    }
    public void seekTo(long ms, int mode) {
        if (mode < SEEK_PREVIOUS_SYNC || mode > SEEK_CLOSEST) throw new IllegalArgumentException("Illegal seek mode: " + mode);
        synchronized (mLock) {
            if (mFilm != null) {
                if (mState != PREPARED && mState != STARTED && mState != PAUSED && mState != COMPLETED) { notNow("seekTo"); return; }
                mFilm.seek(Math.max(0, mDuration > 0 ? Math.min(ms, mDuration) : ms) * 1000, mode);
                if (mState == COMPLETED) mState = PAUSED;
                return;
            }
        }
        seekSound((int) Math.max(0, Math.min(Integer.MAX_VALUE, ms)));
    }
    public int getCurrentPosition() {
        synchronized (mLock) {
            if (mFilm != null) return mState == COMPLETED && mDuration > 0 ? mDuration : (int) Math.min(Integer.MAX_VALUE, mFilm.positionUs() / 1000);
            if (mSeekTo >= 0) return mSeekTo;
            if (mState == COMPLETED) return mDuration;
            return Math.min(mDuration > 0 ? mDuration : Integer.MAX_VALUE, position());
        }
    }
    public int getDuration() { return mState == IDLE || mState == INITIALIZED || mState == ERROR ? -1 : mDuration; }
    public int getVideoWidth() { return mWidth; }
    public int getVideoHeight() { return mHeight; }
    public void setDisplay(android.view.SurfaceHolder h) {
        setSurface(h == null ? null : h.getSurface());
        mHolder = h;
        screen(mState == STARTED);
    }
    /* The screen stays on while it plays on a view's surface, for an app that asks for that. */
    private volatile android.view.SurfaceHolder mHolder;
    private volatile boolean mScreenOn;
    private void screen(boolean plays) { final android.view.SurfaceHolder h = mHolder; if (h != null) h.setKeepScreenOn(mScreenOn && plays); }
    public void setSurface(android.view.Surface s) { screen(false); mHolder = null; synchronized (mLock) { mSurface = s; if (mFilm != null) mFilm.surface(s); } }
    public void setVideoScalingMode(int m) { if (m != 1 && m != 2) throw new IllegalArgumentException("scaling mode"); synchronized (mLock) { mScaling = m; if (mFilm != null) mFilm.scaling(m); } }
    public void setScreenOnWhilePlaying(boolean b) { if (mScreenOn != b) { mScreenOn = b; screen(mState == STARTED); } }
    public void setWakeMode(Context c, int mode) {}
    /* Android's stream it plays in (setAudioStreamType, setAudioAttributes' usage), music unless said: the volume it plays at. */
    private volatile int mStream = AudioManager.STREAM_MUSIC;
    @Deprecated public void setAudioStreamType(int t) { synchronized (mLock) { mStream = t; if (mFilm != null) mFilm.stream(t); else if (mTrack >= 0) megler.Audio.trackStream(mTrack, t); } }
    public void setAudioAttributes(AudioAttributes a) {
        if (a == null) throw new IllegalArgumentException("Cannot set AudioAttributes to null");
        setAudioStreamType(AudioManager.meglerStreamOf(a));
        mAttributes = a;
        megler.Sounding.attributes(mPlayer, a);
    }
    public void setAudioSessionId(int id) {
        if (mState != IDLE) throw new IllegalStateException();
        if (id > 0) mSession = id;
    }
    public int getAudioSessionId() { return mSession; }
    /** The reverb of that number (AudioEffect.getId) is heard of this player, as much as it is sent; 0: none. */
    public void attachAuxEffect(int id) { megler.SoundEffects.attach(mSession, id); }
    public void setAuxEffectSendLevel(float l) { megler.SoundEffects.send(mSession, l); }
    /*
     * PlaybackParams' speed and pitch (AudioTrack's words on them). Once it is prepared, as Android has it: a speed of 0 pauses, and any other
     * starts it; before that it is kept for the start. (Nothing was done with them until 2026-12-26.)
     */
    private float mSpeed = 1, mPitch = 1;
    public void setPlaybackParams(PlaybackParams p) {
        if (p == null) throw new IllegalArgumentException("params is null");
        final float speed = p.meglerSpeed(1), pitch = p.meglerPitch(1);
        if (speed != 0 && !(speed >= 0.01f && speed <= 20f) || !(pitch >= 0.25f && pitch <= 4f)) throw new IllegalArgumentException("speed " + speed + ", pitch " + pitch);
        synchronized (mLock) {
            if (mState == IDLE || mState == ERROR || mState == END) throw new IllegalStateException("setPlaybackParams called in state " + mState);
            final boolean prepared = mState == PREPARED || mState == STARTED || mState == PAUSED || mState == COMPLETED;
            if (speed == 0) { if (prepared) pause(); return; }
            if (mFilm != null) {
                mSpeed = speed; mPitch = pitch;
                mFilm.speed(speed, pitch);
                if (prepared && mState != STARTED) start();
                return;
            }
            if (mTrack < 0 || !mClockAudio) { final int now = position(); mSpeed = speed; mPitch = pitch; resetPosition(now); }
            mSpeed = speed; mPitch = pitch;
            if (mTrack >= 0) megler.Audio.trackSpeed(mTrack, mRate, speed, pitch);
            if (prepared && mState != STARTED) start();
        }
    }
    public PlaybackParams getPlaybackParams() { return new PlaybackParams().allowDefaults().setSpeed(mSpeed).setPitch(mPitch); }
    public MediaTimestamp getTimestamp() { return new MediaTimestamp(getCurrentPosition() * 1000L, System.nanoTime(), isPlaying() ? mSpeed : 0f); }
    public TrackInfo[] getTrackInfo() {
        final java.util.ArrayList<TrackInfo> all = new java.util.ArrayList<>();
        synchronized (mLock) {
            if (mFilm != null) {
                if (mFilm.video()) all.add(new TrackInfo(TrackInfo.MEDIA_TRACK_TYPE_VIDEO, mFilm.videoFormat()));
                if (mFilm.sound()) all.add(new TrackInfo(TrackInfo.MEDIA_TRACK_TYPE_AUDIO, mFilm.soundFormat()));
            }
        }
        return all.isEmpty() ? new TrackInfo[] { new TrackInfo() } : all.toArray(new TrackInfo[0]);
    }
    public void selectTrack(int i) {} public void deselectTrack(int i) {}
    public void addTimedTextSource(String path, String mime) {}
    public void setOnCompletionListener(OnCompletionListener l) { mOnCompletion = l; }
    public void setOnPreparedListener(OnPreparedListener l) { mOnPrepared = l; }
    public void setOnErrorListener(OnErrorListener l) { mOnError = l; }
    public void setOnSeekCompleteListener(OnSeekCompleteListener l) { mOnSeek = l; }
    public void setOnInfoListener(OnInfoListener l) { mOnInfo = l; }
    private OnBufferingUpdateListener mOnBuffering;
    public void setOnBufferingUpdateListener(OnBufferingUpdateListener l) { mOnBuffering = l; }
    public void setOnVideoSizeChangedListener(OnVideoSizeChangedListener l) { mOnVideoSize = l; }
    public void setOnTimedTextListener(OnTimedTextListener l) {}
    public AudioDeviceInfo getRoutedDevice() { return megler.AudioOutput.current(); }
    public boolean setPreferredDevice(AudioDeviceInfo d) { return true; }
    public AudioDeviceInfo getPreferredDevice() { return null; }
    public void addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener l, android.os.Handler h) {}
    public void removeOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener l) {}
    @Override protected void finalize() throws Throwable { try { if (mState != END) release(); } finally { super.finalize(); } }
    public static class TrackInfo implements android.os.Parcelable { public static final int MEDIA_TRACK_TYPE_UNKNOWN = 0, MEDIA_TRACK_TYPE_VIDEO = 1, MEDIA_TRACK_TYPE_AUDIO = 2, MEDIA_TRACK_TYPE_TIMEDTEXT = 3, MEDIA_TRACK_TYPE_SUBTITLE = 4; 
        private final int mType; private final MediaFormat mFormat;
        TrackInfo() { this(MEDIA_TRACK_TYPE_AUDIO, null); }
        TrackInfo(int type, MediaFormat format) { mType = type; mFormat = format; }
        public int getTrackType() { return mType; }
        public String getLanguage() { return mFormat != null ? mFormat.getString(MediaFormat.KEY_LANGUAGE, "und") : "und"; }
        /** (Android tells the formats of subtitles alone.) */
        public MediaFormat getFormat() { return null; }
        // ---- generated by tools/compat/fillmembers.py (TrackInfo): the platform's members this class does not write (signatures only)
        public static final int MEDIA_TRACK_TYPE_METADATA = 5;
        public int describeContents() { return 0; }
        public boolean hasHapticChannels() { return false; }
        public void writeToParcel(android.os.Parcel p0, int p1) {}
        // ---- end of generated members (TrackInfo)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final boolean APPLY_METADATA_FILTER = true;
    public static final boolean BYPASS_METADATA_FILTER = false;
    public static final int MEDIA_ERROR_SYSTEM = -2147483648;
    public static final int MEDIA_INFO_AUDIO_NOT_PLAYING = 804;
    public static final int MEDIA_INFO_BAD_INTERLEAVING = 800;
    public static final int MEDIA_INFO_EXTERNAL_METADATA_UPDATE = 803;
    public static final int MEDIA_INFO_METADATA_UPDATE = 802;
    public static final int MEDIA_INFO_NETWORK_BANDWIDTH = 703;
    public static final int MEDIA_INFO_STARTED_AS_NEXT = 2;
    public static final int MEDIA_INFO_SUBTITLE_TIMED_OUT = 902;
    public static final int MEDIA_INFO_TIMED_TEXT_ERROR = 900;
    public static final int MEDIA_INFO_UNSUPPORTED_SUBTITLE = 901;
    public static final int MEDIA_INFO_VIDEO_NOT_PLAYING = 805;
    public static final int MEDIA_INFO_VIDEO_TRACK_LAGGING = 700;
    public static final java.lang.String MEDIA_MIMETYPE_TEXT_CEA_608 = "text/cea-608";
    public static final java.lang.String MEDIA_MIMETYPE_TEXT_CEA_708 = "text/cea-708";
    public static final java.lang.String MEDIA_MIMETYPE_TEXT_SUBRIP = "application/x-subrip";
    public static final java.lang.String MEDIA_MIMETYPE_TEXT_VTT = "text/vtt";
    public static final boolean METADATA_ALL = false;
    public static final boolean METADATA_UPDATE_ONLY = true;
    public static final int PLAYBACK_RATE_AUDIO_MODE_DEFAULT = 0;
    public static final int PLAYBACK_RATE_AUDIO_MODE_RESAMPLE = 2;
    public static final int PLAYBACK_RATE_AUDIO_MODE_STRETCH = 1;
    public static final int PREPARE_DRM_STATUS_PREPARATION_ERROR = 3;
    public static final int PREPARE_DRM_STATUS_PROVISIONING_NETWORK_ERROR = 1;
    public static final int PREPARE_DRM_STATUS_PROVISIONING_SERVER_ERROR = 2;
    public static final int PREPARE_DRM_STATUS_SUCCESS = 0;
    public static int native_pullBatteryData(android.os.Parcel p0) { return 0; }
    public void addSubtitleSource(java.io.InputStream p0, android.media.MediaFormat p1) {}
    public void addTimedTextSource(android.content.Context p0, android.net.Uri p1, java.lang.String p2) {}
    public void addTimedTextSource(java.io.FileDescriptor p0, long p1, long p2, java.lang.String p3) {}
    public void addTimedTextSource(java.io.FileDescriptor p0, java.lang.String p1) {}
    public void clearOnMediaTimeDiscontinuityListener() {}
    public void clearOnSubtitleDataListener() {}
    public android.media.PlaybackParams easyPlaybackParams(float p0, int p1) { return null; }
    public android.media.MediaPlayer.DrmInfo getDrmInfo() { return null; }
    public java.lang.String getDrmPropertyString(java.lang.String p0) { return null; }
    public android.media.MediaDrm.KeyRequest getKeyRequest(byte[] p0, byte[] p1, java.lang.String p2, int p3, java.util.Map p4) { return null; }
    public android.os.PersistableBundle getMetrics() { return null; }
    public java.util.List getRoutedDevices() { return new java.util.ArrayList(); }
    public int getSelectedTrack(int p0) { return 0; }
    public android.media.SyncParams getSyncParams() { return (android.media.SyncParams) megler.Fill.get(meglerFill, "SyncParams"); }
    public void invoke(android.os.Parcel p0, android.os.Parcel p1) {}
    public android.os.Parcel newRequest() { return null; }
    public void notifyAt(long p0) {}
    public void prepareDrm(java.util.UUID p0) {}
    public byte[] provideKeyResponse(byte[] p0, byte[] p1) { return null; }
    public void releaseDrm() {}
    public void restoreKeys(byte[] p0) {}
    public void setDrmPropertyString(java.lang.String p0, java.lang.String p1) {}
    public int setMetadataFilter(java.util.Set p0, java.util.Set p1) { return 0; }
    public void setOnDrmConfigHelper(android.media.MediaPlayer.OnDrmConfigHelper p0) {}
    public void setOnDrmInfoListener(android.media.MediaPlayer.OnDrmInfoListener p0) {}
    public void setOnDrmInfoListener(android.media.MediaPlayer.OnDrmInfoListener p0, android.os.Handler p1) {}
    public void setOnDrmPreparedListener(android.media.MediaPlayer.OnDrmPreparedListener p0) {}
    public void setOnDrmPreparedListener(android.media.MediaPlayer.OnDrmPreparedListener p0, android.os.Handler p1) {}
    public void setOnMediaTimeDiscontinuityListener(android.media.MediaPlayer.OnMediaTimeDiscontinuityListener p0) {}
    public void setOnMediaTimeDiscontinuityListener(android.media.MediaPlayer.OnMediaTimeDiscontinuityListener p0, android.os.Handler p1) {}
    public void setOnRtpRxNoticeListener(android.content.Context p0, java.util.concurrent.Executor p1, android.media.MediaPlayer.OnRtpRxNoticeListener p2) {}
    public void setOnSubtitleDataListener(android.media.MediaPlayer.OnSubtitleDataListener p0) {}
    public void setOnSubtitleDataListener(android.media.MediaPlayer.OnSubtitleDataListener p0, android.os.Handler p1) {}
    public void setOnTimedMetaDataAvailableListener(android.media.MediaPlayer.OnTimedMetaDataAvailableListener p0) {}
    public void setRetransmitEndpoint(java.net.InetSocketAddress p0) {}
    public void setSyncParams(android.media.SyncParams p0) { meglerFill = megler.Fill.put(meglerFill, "SyncParams", p0); }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class DrmInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public java.util.Map getPssh() { return (meglerProps.get("Pssh") != null ? (java.util.Map) meglerProps.get("Pssh") : new java.util.HashMap()); }
        public java.util.UUID[] getSupportedSchemes() { return (java.util.UUID[]) meglerProps.get("SupportedSchemes"); }
        protected DrmInfo() {}
    }
    public static final class MetricsConstants {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final java.lang.String CODEC_AUDIO = "android.media.mediaplayer.audio.codec";
        public static final java.lang.String CODEC_VIDEO = "android.media.mediaplayer.video.codec";
        public static final java.lang.String DURATION = "android.media.mediaplayer.durationMs";
        public static final java.lang.String ERRORS = "android.media.mediaplayer.err";
        public static final java.lang.String ERROR_CODE = "android.media.mediaplayer.errcode";
        public static final java.lang.String FRAMES = "android.media.mediaplayer.frames";
        public static final java.lang.String FRAMES_DROPPED = "android.media.mediaplayer.dropped";
        public static final java.lang.String HEIGHT = "android.media.mediaplayer.height";
        public static final java.lang.String MIME_TYPE_AUDIO = "android.media.mediaplayer.audio.mime";
        public static final java.lang.String MIME_TYPE_VIDEO = "android.media.mediaplayer.video.mime";
        public static final java.lang.String PLAYING = "android.media.mediaplayer.playingMs";
        public static final java.lang.String WIDTH = "android.media.mediaplayer.width";
        protected MetricsConstants() {}
    }
    public static final class NoDrmSchemeException extends android.media.MediaDrmException {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public NoDrmSchemeException(java.lang.String p0) { super(p0); }
        NoDrmSchemeException() { this((java.lang.String) null); }
    }
    public interface OnDrmConfigHelper {
        void onDrmConfig(android.media.MediaPlayer p0);
    }
    public interface OnDrmInfoListener {
        void onDrmInfo(android.media.MediaPlayer p0, android.media.MediaPlayer.DrmInfo p1);
    }
    public interface OnDrmPreparedListener {
        void onDrmPrepared(android.media.MediaPlayer p0, int p1);
    }
    public interface OnMediaTimeDiscontinuityListener {
        void onMediaTimeDiscontinuity(android.media.MediaPlayer p0, android.media.MediaTimestamp p1);
    }
    public interface OnRtpRxNoticeListener {
        void onRtpRxNotice(android.media.MediaPlayer p0, int p1, int[] p2);
    }
    public interface OnSubtitleDataListener {
        void onSubtitleData(android.media.MediaPlayer p0, android.media.SubtitleData p1);
    }
    public interface OnTimedMetaDataAvailableListener {
        void onTimedMetaDataAvailable(android.media.MediaPlayer p0, android.media.TimedMetaData p1);
    }
    public static final class ProvisioningNetworkErrorException extends android.media.MediaDrmException {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public ProvisioningNetworkErrorException(java.lang.String p0) { super(p0); }
        ProvisioningNetworkErrorException() { this((java.lang.String) null); }
    }
    public static final class ProvisioningServerErrorException extends android.media.MediaDrmException {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public ProvisioningServerErrorException(java.lang.String p0) { super(p0); }
        ProvisioningServerErrorException() { this((java.lang.String) null); }
    }
    // ---- end of generated nested classes
}

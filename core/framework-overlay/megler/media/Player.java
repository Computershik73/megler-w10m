// Added by the overlay: what android.media.MediaPlayer plays a film, a stream or a long recording with -- the file read a part at a time
// (megler.media's readers), its pictures and its sound decoded by the framework's own MediaCodec, the pictures shown on the app's
// surface at their time, on the graphics processor where the decoder is there, the sound written into Megler's mixer.
//
// Up to 0.1.0.989 MediaPlayer read the whole of its file into the memory first, up to 256 MB, whatever it was: a film of a hundred
// megabytes ended an app on a phone, a stream from the network began when its last byte had come, and a radio station, whose
// stream has no last byte, never. A film's pictures were decoded by the processor, each copied three times on its way.
//
// Two threads of its own: one reads ("MediaPlayer_read"), so that a network that stands still holds up no one else, and one plays
// ("MediaPlayer_play"): it alone touches the decoders and the mixer's track. What the app asks is written down under the lock and
// taken by that thread; the lock is held for a moment at a time, never through a read or a decode.
package megler.media;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;

public final class Player {
    /** What the player says, on one of its threads. */
    public interface Told {
        void seeked();
        void ended();
        void failed(Exception e);
        /** The first picture is on the surface. */
        void shown();
        /** It waits for the network, or goes on. */
        void waits(boolean waits);
        /** How much of it has been read, in hundredths. */
        void read(int percent);
    }

    private static final class Piece {
        ByteBuffer data = ByteBuffer.allocate(4096);
        int size;
        long timeUs;
        boolean sync, end;
    }
    /** A track, what has been read of it and waits for its decoder, and that decoder. */
    private static final class Line {
        final Container.Track track;
        final ArrayDeque<Piece> read = new ArrayDeque<>();
        boolean on = true, ended;       // read at all; read to its end
        long bytes, toUs;
        Container.Sample ahead;         // the reader's
        MediaCodec codec;               // and the player's
        boolean fed, done;              // its end has gone in; it has come out
        Line(Container.Track t) { track = t; }
    }

    private static final int NEAR_BYTES = 3 << 20, FAR_BYTES = 8 << 20;
    private static final long NEAR_US = 1500000, FAR_US = 30000000, ENOUGH_US = 2000000;
    /** A picture is handed over so long before its time, and left out when it is so late and another follows. */
    private static final long AHEAD_US = 45000, LATE_US = 90000;

    private final Container mFile;
    private final Told mTold;
    private final boolean mFar, mEndless;
    private final Line mVideo, mSound;
    /** The kind of a track no decoder is there for; null for none. */
    public final String lacks;
    private final Object mLock = new Object();
    private final ArrayDeque<Piece> mSpare = new ArrayDeque<>();
    private Thread mReads, mPlays;
    private int mNews;                  // one more with each thing the player's thread is to look at
    private boolean mGone, mStarted;
    // What the app wants.
    private boolean mPlaying, mLooping;
    private Surface mSurface;
    private boolean mSurfaceNew;
    private int mScaling = MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT, mStream = android.media.AudioManager.STREAM_MUSIC, mSession;
    private float mLeft = 1, mRight = 1, mSpeed = 1, mPitch = 1;
    private boolean mSoundNew;
    private long mSeekUs = -1;
    private int mSeekMode, mSeekNo, mSeekTaken;
    private boolean mEnded;
    // The reader's orders: from where to read on, and what it found there.
    private long mFromUs, mFoundUs;
    private int mFromMode, mFromNo, mFoundNo;
    private int mSaidRead = -1;
    private Exception mFailed;
    // The clock (positionLocked): Windows', from a place and a time on. And the sound's, by which it is kept: at which frame of the mixer's track which place was heard.
    private long mBaseUs, mBaseNs, mSoundUs, mSoundFrames;
    private boolean mStands = true;     // the place is mBaseUs: paused, or waiting for the reader, the network, the first sound
    private boolean mWaits;             // for the network
    // The player's thread's own.
    private int mTrack = -1, mRate, mChannels, mEncoding = AudioFormat.ENCODING_PCM_16BIT;
    private boolean mBySound, mTrackPlays, mSeekTold = true, mShowOne, mShownSaid;
    private long mSkipUs = Long.MIN_VALUE;  // nothing before this is heard or seen
    private byte[] mPcm = new byte[0];
    private int mPcmAt, mPcmSize;
    private long mPcmUs, mHeardUs;      // when the block is to be heard; and up to when there is sound in the mixer
    private static final byte[] NOTHING = new byte[4096];
    private long mGap;                  // the bytes of silence before the block: a film whose sound begins later than its pictures, or has a hole
    private int mHeld = -1;
    private long mHeldUs, mLastUs = -1;
    private final MediaCodec.BufferInfo mInfo = new MediaCodec.BufferInfo();

    /** The file opened, its tracks found and a decoder for each looked for; nothing runs before start or seek. */
    public Player(Bytes in, Told told) throws IOException {
        mFile = Container.open(in);
        if (!mFile.playable()) throw new IOException("a file of a kind that is not played here: " + mFile.mime);
        mTold = told;
        mFar = in.far();
        mEndless = mFile instanceof Hls ? ((Hls) mFile).live : mFar && in.size() < 0;
        Line v = null, s = null;
        String lack = null;
        final MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (Container.Track t : mFile.tracks) {
            if (!(t.video() && v == null || t.audio() && s == null)) continue;
            /* (More than two channels come out of the decoders of what is plain as they are, and the mixer takes two.) */
            final boolean many = Sounds.are(t.mime()) && t.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 2) > 2;
            if (many || list.findDecoderForFormat(plain(t.format)) == null) { if (lack == null) lack = t.mime(); continue; }
            if (t.video()) v = new Line(t); else s = new Line(t);
        }
        mVideo = v;
        mSound = s;
        lacks = lack;
        if (v == null && s == null) {
            mFile.close();
            throw new IOException(lack != null ? "no decoder for " + lack : "neither pictures nor sound");
        }
        if (v != null) v.on = false;    // (until there is a surface)
    }
    /** (What the readers keep for themselves in a format is no one's else.) */
    private static MediaFormat plain(MediaFormat f) {
        final MediaFormat g = new MediaFormat(f);
        for (String k : f.getKeys()) if (k.startsWith("megler-")) g.removeKey(k);
        return g;
    }

    public boolean video() { return mVideo != null; }
    public boolean sound() { return mSound != null; }
    /** Whether its sound is Opus: decoded in the core, a short one too, which the mixer's own decoders (the shell's) may not know. */
    public boolean opus() { return mSound != null && OPUS.equals(mSound.track.mime()); }
    private static final String OPUS = MediaFormat.MIMETYPE_AUDIO_OPUS;
    public MediaFormat videoFormat() { return mVideo != null ? plain(mVideo.track.format) : null; }
    public MediaFormat soundFormat() { return mSound != null ? plain(mSound.track.format) : null; }
    /** As it is seen: a film recorded upright is higher than wide. */
    public int width() { return side(MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT); }
    public int height() { return side(MediaFormat.KEY_HEIGHT, MediaFormat.KEY_WIDTH); }
    private int side(String upright, String aside) { return mVideo == null ? 0 : mVideo.track.format.getInteger(Turn.aside(Turn.of(mVideo.track.format)) ? aside : upright, 0); }
    /** In microseconds; -1 where nobody knows: a radio station. */
    public long durationUs() { return mFile.durationUs; }

    // ---- what the app asks

    public void start() {
        synchronized (mLock) {
            if (mGone) return;
            mPlaying = true;
            mEnded = false;
            runs();
            news();
        }
    }
    public void pause() { synchronized (mLock) { mPlaying = false; stand(); news(); } }
    public void seek(long us, int mode) {
        synchronized (mLock) {
            if (mGone) return;
            mSeekUs = Math.max(0, us);
            mSeekMode = mode;
            mSeekNo++;
            mEnded = false;
            runs();
            news();
        }
    }
    public void looping(boolean l) { synchronized (mLock) { mLooping = l; news(); } }
    public void surface(Surface s) { synchronized (mLock) { mSurface = s; mSurfaceNew = true; news(); } }
    public void scaling(int mode) { synchronized (mLock) { mScaling = mode; mSurfaceNew = true; news(); } }
    public void volume(float l, float r) { synchronized (mLock) { mLeft = l; mRight = r; mSoundNew = true; news(); } }
    public void stream(int stream) { synchronized (mLock) { mStream = stream; mSoundNew = true; news(); } }
    /** The audio session its sound is of, whose effects it has (android.media.audiofx). */
    public void session(int session) { synchronized (mLock) { mSession = session; mSoundNew = true; news(); } }
    public void speed(float speed, float pitch) {
        synchronized (mLock) {
            if (!mStands) rebase(positionLocked());
            mSpeed = speed;
            mPitch = pitch;
            mSoundNew = true;
            news();
        }
    }
    public long positionUs() { synchronized (mLock) { return positionLocked(); } }
    /** Whether a seek is still to be done or under way. */
    public boolean seeking() { synchronized (mLock) { return mSeekNo != mSeekTaken || mFromNo != mFoundNo; } }
    /** No more of it: the surface is let go of once this returns (a decoder that does not answer is waited for half a second). */
    public void close() {
        final Thread plays;
        synchronized (mLock) {
            if (mGone) return;
            mGone = true;
            plays = mPlays;
            news();
        }
        if (plays == null) {
            try { mFile.close(); } catch (IOException e) { /* (it is of no more use) */ }
        } else if (plays != Thread.currentThread()) {
            try { plays.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
    private void news() { mNews++; mLock.notifyAll(); }
    /** With mLock held: the threads there, now that there is something to play. */
    private void runs() {
        if (mStarted) return;
        mStarted = true;
        mReads = new Thread(this::reads, "MediaPlayer_read");
        mPlays = new Thread(this::plays, "MediaPlayer_play");
        mReads.setDaemon(true);
        mPlays.setDaemon(true);
        mReads.start();
        mPlays.start();
    }

    // ---- the clock, with mLock held

    private long positionLocked() {
        if (mSeekNo != mSeekTaken) return mSeekUs;
        final long us = mStands ? mBaseUs : mBaseUs + (long) ((System.nanoTime() - mBaseNs) / 1000 * (double) mSpeed);
        return Math.max(0, mFile.durationUs > 0 ? Math.min(us, mFile.durationUs) : us);
    }
    private void rebase(long us) {
        mBaseUs = us;
        mBaseNs = System.nanoTime();
    }
    private void stand() { if (!mStands) { final long at = positionLocked(); rebase(at); mStands = true; } }
    /**
     * The clock is Windows' and kept to the sound: the mixer says how far it is in steps of some ten milliseconds, and pictures shown by that would come
     * unevenly. It is a little ahead or behind by turns then, and goes a sixteenth of the way each time; what is out by more is put right at once.
     */
    private void keepToSound() {
        if (!mBySound || mTrack < 0 || mStands || mRate <= 0) return;
        // (What is heard, not what is mixed: the pictures are seen with their sound. Until the first of it is heard the clock is at its beginning.)
        final long bySound = mSoundUs + Math.max(0, megler.Audio.trackHeard(mTrack) - mSoundFrames) * 1000000 / mRate, now = positionLocked(), out = bySound - now;
        rebase(Math.abs(out) > 70000 ? bySound : now + out / 16);
    }

    // ---- the reader

    private void reads() {
        try {
            for (;;) {
                long from = 0;
                int mode = 0, no;
                boolean seek;
                synchronized (mLock) {
                    if (mGone) return;
                    no = mFromNo;
                    seek = no != mFoundNo;
                    if (seek) { from = mFromUs; mode = mFromMode; }
                }
                if (seek) { place(from, mode, no); continue; }
                final Line l = next();
                if (l == null) {
                    synchronized (mLock) { if (!mGone && mFromNo == mFoundNo && !lacking()) mLock.wait(); }
                    continue;
                }
                final Container.Sample s = l.ahead;
                Piece p;
                synchronized (mLock) { p = mSpare.poll(); }
                if (p == null) p = new Piece();
                p.end = false;
                p.timeUs = s.timeUs;
                p.sync = s.sync;
                if (p.data.capacity() < s.size + 64) p.data = ByteBuffer.allocate(s.size + s.size / 4 + 64);
                for (;;) {
                    try { p.size = mFile.read(s, p.data, 0); break; }
                    catch (IllegalArgumentException e) { p.data = ByteBuffer.allocate(2 * p.data.capacity()); }  // (its units' lengths take less than the codes that take their place)
                    catch (java.io.EOFException e) { p.end = true; p.size = 0; break; }                           // (a file cut short is played as far as it goes)
                }
                l.ahead = null;
                add(l, p, no);
            }
        } catch (InterruptedException e) { /* (nobody interrupts it) */ }
        catch (IOException | RuntimeException | OutOfMemoryError e) {
            synchronized (mLock) {
                if (mGone) return;
                mFailed = e instanceof Exception ? (Exception) e : new IOException(e.toString());
                news();
            }
        }
    }
    private void add(Line l, Piece p, int no) {
        int percent = -1;
        synchronized (mLock) {
            if (mGone || mFromNo != no) return;    // (of the place it has left since)
            l.read.add(p);
            l.bytes += p.size;
            if (!p.end) l.toUs = p.timeUs; else l.ended = true;
            // (The player looks when it had nothing to go on with.)
            final boolean lacked = l.read.size() == 1 || p.end || mWaits;
            if (mFar && mFile.durationUs > 0) {
                long to = Long.MAX_VALUE;
                for (Line k : new Line[] { mVideo, mSound }) if (k != null && k.on) to = Math.min(to, k.ended ? mFile.durationUs : k.toUs);
                percent = (int) Math.max(0, Math.min(100, to * 100 / mFile.durationUs));
                if (percent == mSaidRead) percent = -1; else mSaidRead = percent;
            }
            if (lacked) news();
        }
        if (percent >= 0) mTold.read(percent);
    }
    private boolean full(Line l) {
        if (l.read.isEmpty()) return false;
        return l.bytes > (mFar ? FAR_BYTES : NEAR_BYTES) || l.read.size() > 4 && l.toUs - l.read.peek().timeUs > (mFar ? FAR_US : NEAR_US);
    }
    /** With mLock held: whether any line is to be read on. */
    private boolean lacking() {
        for (Line l : new Line[] { mVideo, mSound }) if (l != null && l.on && !l.ended && !full(l)) return true;
        return false;
    }
    /**
     * The line to read on, its next sample found: of two about as far the one that comes first in the file, so that an address on the network is read on
     * and not asked anew for each; else the one that is behind.
     */
    private Line next() throws IOException {
        Line best = null;
        for (Line l : new Line[] { mVideo, mSound }) {
            if (l == null) continue;
            final int no;
            synchronized (mLock) { if (!l.on || l.ended || full(l)) continue; no = mFromNo; }
            if (l.ahead == null && (l.ahead = l.track.next()) == null) {
                final Piece end = new Piece();
                end.end = true;
                add(l, end, no);
                continue;
            }
            if (best == null) { best = l; continue; }
            final long apart = l.ahead.timeUs - best.ahead.timeUs;
            if (Math.abs(apart) > 1000000 ? apart < 0 : l.ahead.at < best.ahead.at) best = l;
        }
        return best;
    }
    /** Everything from another place on: the picture to begin with by `mode` (MediaExtractor's three; 3: the very place, from the one before it), the sound from there. */
    private void place(long us, int mode, int no) throws IOException {
        long found = us;
        final boolean video;
        synchronized (mLock) { video = mVideo != null && mVideo.on; }
        if (video) {
            mVideo.track.seek(us, mode == 3 ? 0 : mode);
            mVideo.ahead = mVideo.track.next();
            if (mode != 3 && mVideo.ahead != null) found = Math.max(0, mVideo.ahead.timeUs);
        } else if (mVideo != null) mVideo.ahead = null;
        if (mSound != null) {
            /* (From a little before: what a decoder makes of its first packets, with nothing before them, is not the sound yet, and is left out with the rest up to the place.) */
            mSound.track.seek(Math.max(0, found - 100000), 0);
            mSound.ahead = mSound.track.next();
        }
        synchronized (mLock) {
            if (mFromNo != no) return;
            mFoundUs = found;
            mFoundNo = no;
            news();
        }
    }

    // ---- the player

    private void plays() {
        try {
            while (turn()) { /* (each turn waits for what is next) */ }
        } catch (Exception | OutOfMemoryError e) {
            final boolean gone;
            synchronized (mLock) { gone = mGone; mPlaying = false; stand(); }
            if (!gone) {
                android.util.Log.w("MediaPlayer", "a film or a sound cannot go on", e);
                mTold.failed(e instanceof Exception ? (Exception) e : new IOException(e.toString()));
            }
        } finally {
            synchronized (mLock) { mGone = true; mLock.notifyAll(); }
            if (mVideo != null) letGo(mVideo);
            if (mSound != null) letGo(mSound);
            if (mTrack >= 0) { megler.Audio.trackPlay(mTrack, false); megler.Audio.trackClose(mTrack); mTrack = -1; }
            try { mFile.close(); } catch (IOException | RuntimeException e) { /* (it is of no more use) */ }
        }
    }
    private void letGo(Line l) {
        if (l.codec == null) return;
        mHeld = l == mVideo ? -1 : mHeld;
        try { l.codec.release(); } catch (RuntimeException e) { /* (it goes) */ }
        l.codec = null;
        l.fed = l.done = false;
    }

    private boolean turn() throws Exception {
        final int news;
        final boolean seek, still, surfaceNew, soundNew, playing;
        long from = 0;
        int mode = 0;
        final Surface surface;
        final Exception failed;
        synchronized (mLock) {
            if (mGone) return false;
            news = mNews;
            // (A stream without an end has no other place than the one it is at.)
            still = mSeekNo != mSeekTaken && mEndless;
            seek = mSeekNo != mSeekTaken && !still;
            if (seek) { from = mSeekUs; mode = mSeekMode; mBaseUs = from; mStands = true; mSeekTold = false; }
            mSeekTaken = mSeekNo;
            surfaceNew = mSurfaceNew;
            mSurfaceNew = false;
            surface = mSurface;
            soundNew = mSoundNew;
            mSoundNew = false;
            playing = mPlaying;
            failed = mFailed;
        }
        if (failed != null && !anythingLeft()) throw failed;
        if (still) mTold.seeked();
        if (soundNew && mTrack >= 0) mixer();
        boolean again = seek;
        long wait = 1000;
        if (mVideo != null && (surfaceNew || mVideo.codec == null)) {
            final boolean shows = surface != null && surface.isValid();
            if (!shows && surface != null) wait = 100;      // (it may still become one)
            if (mVideo.codec != null && shows) {
                mVideo.codec.setOutputSurface(surface);
                mVideo.codec.setVideoScalingMode(mScaling);
                if (!playing) mShowOne = true;
            } else if (mVideo.codec != null) {
                letGo(mVideo);
                synchronized (mLock) { mVideo.on = false; empty(mVideo); }
            } else if (shows) {
                mVideo.codec = MediaCodec.createDecoderByType(mVideo.track.mime());
                mVideo.codec.configure(plain(mVideo.track.format), surface, null, 0);
                mVideo.codec.setVideoScalingMode(mScaling);
                mVideo.codec.start();
                synchronized (mLock) {
                    mVideo.on = true;
                    // (From where it is now: the pictures begin with one before it, and are shown from there on.)
                    if (!again) { from = positionLocked(); mode = 3; mBaseUs = from; mStands = true; }
                }
                again = true;
            }
        }
        if (mSound != null && mSound.codec == null) {
            mSound.codec = MediaCodec.createDecoderByType(mSound.track.mime());
            mSound.codec.configure(plain(mSound.track.format), null, null, 0);
            mSound.codec.start();
        }
        if (again) begin(from, mode);
        if (placed()) {
            if (mSound != null) wait = Math.min(wait, sound(playing));
            if (mVideo != null && mVideo.codec != null) wait = Math.min(wait, pictures(playing));
            if (mFar) network(playing);
            clock(playing);
            if (playing) {
                if (over()) return true;
                // (All is decoded: its end is looked for.)
                if ((mSound == null || mSound.done) && (mVideo == null || mVideo.codec == null || mVideo.done)) wait = Math.min(wait, 20);
            }
        }
        synchronized (mLock) { if (news == mNews && !mGone) mLock.wait(wait); }
        return true;
    }
    /** With mLock held: its memory for another, save a large one's. */
    private void spare(Piece p) { if (!p.end && mSpare.size() < 24 && p.data.capacity() <= 128 << 10) mSpare.add(p); }
    private void empty(Line l) {
        for (Piece p : l.read) spare(p);
        l.read.clear();
        l.bytes = 0;
        l.ended = false;
    }
    /** What is decoded and waits is forgotten, and the reader told where to go on. */
    private void begin(long us, int mode) {
        for (Line l : new Line[] { mVideo, mSound }) {
            if (l == null || l.codec == null) continue;
            l.codec.flush();
            l.fed = l.done = false;
        }
        mHeld = -1;
        mLastUs = -1;
        mPcmSize = mPcmAt = 0;
        mGap = 0;
        if (mTrack >= 0) { megler.Audio.trackPlay(mTrack, false); megler.Audio.trackFlush(mTrack); mTrackPlays = false; }
        synchronized (mLock) {
            mBySound = false;
            if (mVideo != null) empty(mVideo);
            if (mSound != null) empty(mSound);
            mFromUs = us;
            mFromMode = mode;
            mFromNo++;
            mSkipUs = mode == 3 ? us : Long.MIN_VALUE;
            mShowOne = !mPlaying;
            news();
        }
    }
    /** Whether the reader has gone where it was sent. The first time it has: the place is that, and a seek of the app's is over. */
    private int mPlacedNo;
    private boolean placed() {
        final boolean tell;
        synchronized (mLock) {
            if (mFromNo != mFoundNo) return false;
            if (mPlacedNo == mFromNo) return true;
            mPlacedNo = mFromNo;
            rebase(mFoundUs);
            if (mSkipUs == Long.MIN_VALUE) mSkipUs = mFoundUs;
            tell = !mSeekTold && mSeekNo == mSeekTaken;
            if (tell) mSeekTold = true;
        }
        if (tell) mTold.seeked();
        return true;
    }

    /** What was read goes to the decoder, as far as it takes it. Whether the line wants more than has been read. */
    private boolean feed(Line l) {
        while (!l.fed) {
            final Piece p;
            synchronized (mLock) { p = l.read.peek(); }
            if (p == null) return true;
            final int i = l.codec.dequeueInputBuffer(0);
            if (i < 0) return false;
            if (p.end) {
                l.codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                l.fed = true;
            } else {
                final ByteBuffer b = l.codec.getInputBuffer(i);
                p.data.clear();
                p.data.limit(p.size);
                b.clear();
                b.put(p.data);
                l.codec.queueInputBuffer(i, 0, p.size, p.timeUs, p.sync ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            }
            synchronized (mLock) {
                l.read.poll();
                l.bytes -= p.size;
                spare(p);
                mLock.notifyAll();      // (the reader has room)
            }
        }
        return false;
    }

    /** The mixer's track as the app wants it. */
    private void mixer() {
        final float l, r, speed, pitch;
        final int stream, session;
        synchronized (mLock) { l = mLeft; r = mRight; speed = mSpeed; pitch = mPitch; stream = mStream; session = mSession; }
        megler.Audio.trackVolume(mTrack, l, r);
        megler.Audio.trackStream(mTrack, stream);
        megler.Audio.trackSession(mTrack, session);
        megler.Audio.trackSpeed(mTrack, mRate, speed, pitch);
    }
    /** The sound: into its decoder, and what that has made into the mixer. In how many milliseconds there is something to do again. */
    private long sound(boolean playing) throws IOException {
        for (;;) {
            final boolean wants = feed(mSound);
            if (mPcmAt == mPcmSize) {
                final int i = mSound.done ? MediaCodec.INFO_TRY_AGAIN_LATER : mSound.codec.dequeueOutputBuffer(mInfo, 0);
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { format(mSound.codec.getOutputFormat()); continue; }
                if (i == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) continue;
                if (i < 0) return wants || mSound.done ? 1000 : 10;
                if ((mInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) mSound.done = true;
                mPcmAt = mPcmSize = 0;
                if (mInfo.size > 0) {
                    if (mTrack < 0) format(mSound.codec.getOutputFormat());
                    final ByteBuffer b = mSound.codec.getOutputBuffer(i);
                    b.position(mInfo.offset);
                    if (mPcm.length < mInfo.size) mPcm = new byte[mInfo.size];
                    b.get(mPcm, 0, mInfo.size);
                    mPcmSize = narrow(mInfo.size);
                    if (mOrder != null) order();
                    mPcmUs = mInfo.presentationTimeUs;
                    /* (An MP4's Opus begins before 0 by what its decoder has left out already: this block's sound begins at 0.) */
                    if (mPcmUs < 0 && opus()) mPcmUs = 0;
                }
                mSound.codec.releaseOutputBuffer(i, false);
                if (mPcmSize == 0) continue;
                /* (What is before the place it begins at is not heard.) */
                if (mPcmUs < mSkipUs) {
                    final int each = each();
                    mPcmAt = (int) Math.min(mPcmSize / each, (mSkipUs - mPcmUs) * mRate / 1000000) * each;
                    if (mPcmAt == mPcmSize) continue;
                    mPcmUs = mSkipUs;
                }
                if (!mBySound) {
                    // The first sound there is: the clock goes by it from here on.
                    synchronized (mLock) {
                        final long at = positionLocked();
                        mSoundUs = mHeardUs = Math.abs(mPcmUs - at) < 100000 || mEndless ? mPcmUs : at;
                        if (mStands) rebase(mSoundUs);
                        mSoundFrames = megler.Audio.trackPosition(mTrack);
                        mBySound = true;
                    }
                }
                final long hole = mPcmUs - mHeardUs;
                mGap = hole > 100000 && hole < 600000000 ? hole * mRate / 1000000 * each() : 0;
                mHeardUs = Math.max(mPcmUs, mHeardUs) + (long) (mPcmSize - mPcmAt) / each() * 1000000 / mRate;
            }
            while (mGap > 0) {
                final int none = mEncoding == AudioFormat.ENCODING_PCM_8BIT ? -1 : megler.Audio.trackWriteBytes(mTrack, NOTHING, 0, (int) Math.min(mGap, NOTHING.length / each() * each()), mEncoding, false);
                if (none < 0) { mGap = 0; break; }
                mGap -= none;
                if (none == 0) return playing ? 80 : 1000;
            }
            final int n = megler.Audio.trackWriteBytes(mTrack, mPcm, mPcmAt, mPcmSize - mPcmAt, mEncoding, false);
            if (n < 0) throw new IOException("the mixer takes no sound");
            mPcmAt += n;
            /* (It has enough for now, three tenths of a second.) */
            if (mPcmAt < mPcmSize) return playing ? 80 : 1000;
        }
    }
    private int each() { return mChannels * (mEncoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : mEncoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2); }
    /** Samples of 24 or 32 bits as 16, which the mixer takes: how many bytes they are then. */
    private int narrow(int size) {
        if (mTrack < 0) return size;
        final int wide = mWide;
        if (wide == 0) return size;
        int to = 0;
        for (int from = 0; from + wide <= size; from += wide) { mPcm[to++] = mPcm[from + wide - 2]; mPcm[to++] = mPcm[from + wide - 1]; }
        return to;
    }
    /**
     * Opus' channels come out of its decoder in the order Vorbis has them (left, centre, right, ...), as out of Android's; the mixer takes them in the order of
     * AudioFormat's masks (left, right, centre, low, ...): for each of these, which of those it is. Null where the two are the same.
     */
    private int[] mOrder;
    private static int[] order(int channels) {
        switch (channels) {
        case 3: return new int[] { 0, 2, 1 };
        case 5: return new int[] { 0, 2, 1, 3, 4 };
        case 6: return new int[] { 0, 2, 1, 5, 3, 4 };
        case 7: return new int[] { 0, 2, 1, 6, 3, 4, 5 };
        case 8: return new int[] { 0, 2, 1, 7, 5, 6, 3, 4 };
        default: return null;
        }
    }
    private void order() {
        final int n = 2 * mOrder.length;
        final byte[] was = new byte[n];
        for (int at = 0; at + n <= mPcmSize; at += n) {
            System.arraycopy(mPcm, at, was, 0, n);
            for (int k = 0; k < mOrder.length; k++) { mPcm[at + 2 * k] = was[2 * mOrder[k]]; mPcm[at + 2 * k + 1] = was[2 * mOrder[k] + 1]; }
        }
    }
    private int mWide;                  // the bytes of a sample of more than 16 bits; 0: it has not
    private void format(MediaFormat f) throws IOException {
        final int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE, 44100), channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 2);
        mEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        mWide = mEncoding == 21 ? 3 : mEncoding == 22 ? 4 : 0;
        if (mWide != 0) mEncoding = AudioFormat.ENCODING_PCM_16BIT;
        mOrder = opus() ? order(channels) : null;
        if (mTrack >= 0 && rate == mRate && channels == mChannels) return;
        if (mTrack >= 0) { megler.Audio.trackPlay(mTrack, false); megler.Audio.trackClose(mTrack); mTrackPlays = false; }
        mRate = rate;
        mChannels = channels;
        mTrack = megler.Audio.trackOpen(rate, channels);
        if (mTrack < 0) throw new IOException("the mixer has no track of " + rate + " Hz, " + channels + " channels");
        synchronized (mLock) { mBySound = false; }
        /* (Some more than it would hold by itself, a tenth of a second: a turn of this thread's may be held up.) */
        megler.Audio.trackBuffer(mTrack, rate * 3 / 10);
        mixer();
        android.media.AudioManager.meglerSounding();
    }

    /** The pictures: into their decoder, and the one that is due out of it. In how many milliseconds there is something to do again. */
    private long pictures(boolean playing) {
        for (;;) {
            final boolean wants = feed(mVideo);
            if (mHeld < 0) {
                final int i = mVideo.done ? MediaCodec.INFO_TRY_AGAIN_LATER : mVideo.codec.dequeueOutputBuffer(mInfo, 0);
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED || i == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) continue;
                /* (Decoded on a thread of the codec's: soon there.) */
                if (i < 0) return wants || mVideo.done ? 1000 : 5;
                if ((mInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) mVideo.done = true;
                if (mInfo.size == 0 || mInfo.presentationTimeUs < mSkipUs) { mVideo.codec.releaseOutputBuffer(i, false); continue; }
                mHeld = i;
                mHeldUs = mInfo.presentationTimeUs;
            }
            final long ahead;
            synchronized (mLock) {
                if (!mStands) keepToSound();
                ahead = (long) ((mHeldUs - positionLocked()) / (double) mSpeed);
                if (!mShowOne && mStands) return playing ? 5 : 1000;
            }
            final int i = mHeld;
            if (mShowOne) {
                mShowOne = false;
                mVideo.codec.releaseOutputBuffer(i, true);
            } else if (ahead > AHEAD_US) {
                return Math.max(1, (ahead - AHEAD_US) / 1000);
            } else if (ahead < -LATE_US && mLastUs >= 0 && mHeldUs - mLastUs < 500000) {
                /* (Too late, and one was seen half a second of the film ago at most: the next may be in time.) */
                mHeld = -1;
                mVideo.codec.releaseOutputBuffer(i, false);
                continue;
            } else {
                mVideo.codec.releaseOutputBuffer(i, System.nanoTime() + Math.max(0, ahead) * 1000);
            }
            mHeld = -1;
            mLastUs = mHeldUs;
            if (!mShownSaid) { mShownSaid = true; mTold.shown(); }
            if (!playing) return 1000;
        }
    }

    /** An address's reader is behind: the player stands until it has two seconds again. */
    private void network(boolean playing) {
        final boolean waits;
        synchronized (mLock) {
            if (!playing && !mWaits) return;
            boolean dry = false, enough = true;
            for (Line l : new Line[] { mVideo, mSound }) {
                if (l == null || !l.on || l.ended) continue;
                if (l.read.isEmpty()) dry = true;
                if (!full(l) && (l.read.isEmpty() || l.toUs - l.read.peek().timeUs < ENOUGH_US)) enough = false;
            }
            /* (What is in the mixer or held is still to be heard and seen.) */
            if (dry && mTrack >= 0 && mBySound && megler.Audio.trackPending(mTrack) > mRate / 10) dry = false;
            if (dry && mSound == null && mHeld >= 0) dry = false;
            if (mWaits ? !enough : !dry) return;
            waits = mWaits = !mWaits;
            if (waits) stand();
        }
        mTold.waits(waits);
    }

    /** The clock and the mixer run where they are to run. */
    private void clock(boolean playing) {
        final boolean plays;
        synchronized (mLock) {
            // (With a sound still to come -- its line not at its end -- the clock waits for the first of it.)
            // (Nor does it go for an app that paused since this turn began: it went on until the next one, and the place told after the pause was another a moment later.)
            final boolean runs = playing && mPlaying && !mWaits && (mSound == null || mBySound || mSound.done);
            if (runs && mStands) { rebase(mBaseUs); mStands = false; }
            else if (!runs && !mStands) stand();
            plays = runs && mBySound;
        }
        if (mTrack >= 0 && plays != mTrackPlays) { megler.Audio.trackPlay(mTrack, plays); mTrackPlays = plays; }
        synchronized (mLock) { keepToSound(); }
    }

    /** Whether something that was read before the reader failed is still to be played. */
    private boolean anythingLeft() {
        synchronized (mLock) {
            for (Line l : new Line[] { mVideo, mSound }) if (l != null && l.on && !l.read.isEmpty()) return mFromNo == mFoundNo;
        }
        return mTrack >= 0 && mTrackPlays && megler.Audio.trackPending(mTrack) > 0;
    }
    /** The end of all that is played: from the beginning again, or told. */
    private boolean over() {
        final boolean soundOver = mSound == null || mSound.done && mPcmAt == mPcmSize && (mTrack < 0 || megler.Audio.trackPending(mTrack) == 0);
        if (!soundOver) return false;
        final boolean loop;
        synchronized (mLock) {
            if (mBySound) { rebase(positionLocked()); mBySound = false; }
            if (mVideo != null && mVideo.codec != null && !(mVideo.done && mHeld < 0)) return false;
            /* (Pictures without a sound: the last is seen for its time; nothing at all, for want of a surface: as long as the film is.) */
            if (mVideo != null && mFile.durationUs > 0 && positionLocked() < (mVideo.codec != null && mLastUs >= 0 ? Math.min(mFile.durationUs, mLastUs + 100000) : mFile.durationUs)) return false;
            if (mSeekNo != mSeekTaken) return false;
            loop = mLooping;
            if (!loop) {
                mPlaying = false;
                mEnded = true;
                mBaseUs = mFile.durationUs > 0 ? mFile.durationUs : positionLocked();
                mStands = true;
            } else { mBaseUs = 0; mStands = true; }
        }
        if (mTrack >= 0) { megler.Audio.trackPlay(mTrack, false); mTrackPlays = false; }
        if (loop) begin(0, 0); else mTold.ended();
        return true;
    }
}

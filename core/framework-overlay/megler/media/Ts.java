// Added by the overlay: MPEG-2 transport streams: what a television, a camera or a recorder writes (.ts, .m2ts, .mts), and the parts of an
// HTTP live stream (Hls): packets of 188 bytes, a few of each track in turn, taken apart into the samples the codecs take.
package megler.media;

import android.media.MediaFormat;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;

final class Ts extends Container {
    private static final int PACKET = 188;
    /** The first packet's place and how far the next is from it: 188 bytes, 192 with a time before each, 204 with some to mend it by. Null: no such file. */
    private static int[] packets(Bytes in, long from) throws IOException {
        for (int size : new int[] { 188, 192, 204 })
            for (int at = size == 192 ? 4 : 0; at < size; at++) {
                int n = 0;
                while (n < 4) {
                    final long p = from + at + (long) n * size;
                    if (in.size() >= 0 && p >= in.size() && n > 1) { n = 4; break; }
                    try { if (in.u8(p) != 0x47) break; } catch (EOFException e) { if (n > 1) n = 4; break; }
                    n++;
                }
                if (n == 4) return new int[] { at, size };
            }
        return null;
    }
    static boolean is(Bytes in) throws IOException { return packets(in, 0) != null; }

    // ---- the packets taken apart

    /** One track as it is in the stream: what has come of it and is no sample yet. */
    static final class Stream {
        final int kind, pid;
        /** Its samples; null until it is known what the track is. A lane for a kind nobody decodes gets none. */
        Flow.Lane lane;
        MediaFormat format;
        private byte[] mIn = new byte[4096];
        private int mHas, mSeen;            // the bytes of it that wait, and how many of them were looked at for where a picture begins
        /* (The times that came with them, each for the first sample that begins after its place: several where a sample waits for the next one's beginning.) */
        private final int[] mTimeAt = new int[8];
        private final long[] mTimeUs = new long[8];
        private int mTimes;
        private long mLastUs = -1, mStepUs = 40000;
        private boolean mPes;               // in a packet of its own (PES) whose beginning has been seen
        private int mCount = -1;
        private boolean mSlice;             // pictures: the unit that waits has a slice
        private final int[] mHow = new int[4];
        Stream(int kind, int pid) { this.kind = kind; this.pid = pid; }
        private boolean h264() { return kind == 0x1B; }
        private boolean h265() { return kind == 0x24; }
        private void put(byte[] b, int at, int n) {
            if (mHas + n > mIn.length) mIn = Arrays.copyOf(mIn, Math.max(2 * mIn.length, mHas + n));
            System.arraycopy(b, at, mIn, mHas, n);
            mHas += n;
        }
        private void drop(int n) {
            System.arraycopy(mIn, n, mIn, 0, mHas - n);
            mHas -= n;
            mSeen = Math.max(0, mSeen - n);
            for (int i = 0; i < mTimes; i++) mTimeAt[i] = Math.max(0, mTimeAt[i] - n);
        }
        private void empty() { mHas = mSeen = mTimes = 0; mSlice = false; }
        private void forget() { empty(); mLastUs = -1; mPes = false; mCount = -1; }
        private void timed(long us) {
            if (mTimes == mTimeAt.length) gone();
            mTimeAt[mTimes] = mHas;
            mTimeUs[mTimes++] = us;
        }
        private void gone() { mTimes--; System.arraycopy(mTimeAt, 1, mTimeAt, 0, mTimes); System.arraycopy(mTimeUs, 1, mTimeUs, 0, mTimes); }
        /** When the sample that begins so many bytes on is shown: the time that came for it, else as long after the last as that was after its; -1: nobody knows. */
        private long time(int at) {
            long us = mLastUs < 0 ? -1 : mLastUs + mStepUs;
            while (mTimes > 0 && mTimeAt[0] <= at) { us = mTimeUs[0]; gone(); }
            return us;
        }
    }

    static final class Parts {
        final Flow flow;
        final ArrayList<Stream> streams = new ArrayList<>();
        private final android.util.SparseArray<Stream> mByPid = new android.util.SparseArray<>();
        private int mMap = -1, mSectionPid = -1, mSectionHas;
        private byte[] mSection = new byte[4096];
        private long mTurns;                // a clock of 33 bits begins again after a day
        private long mClock = -1;
        /** What a sample's time in the stream is in the film. */
        interface Times { long filmUs(long streamUs); }
        private final Times mTimes;
        Parts(Flow flow, Times times) { this.flow = flow; mTimes = times; }

        /** Whether all is known of each track there is. */
        boolean known() {
            for (Stream s : streams) if (s.format == null) return false;
            return !streams.isEmpty();
        }
        /** What was begun is no more: the next packets are from elsewhere. */
        void forget() {
            for (Stream s : streams) s.forget();
            mSectionPid = -1;
            mClock = -1;
            mTurns = 0;
        }
        /** The end: what waits is whole. */
        void end() { for (Stream s : streams) if (s.h264() || s.h265()) { unit(s, s.mHas); s.empty(); s.mPes = false; } }
        /** AAC or MP3 that is not in packets; `us`: the stream's time for what comes from here on, or -1. */
        void sound(byte[] b, int at, int n, long us) {
            if (streams.isEmpty()) {
                if (n < 2) { mWaitUs = us; return; }
                streams.add(new Stream((b[at + 1] & 6) == 0 ? 0x0F : 3, -1));
                us = mWaitUs;
            }
            final Stream s = streams.get(0);
            if (us >= 0) s.timed(us);
            s.put(b, at, n);
            sounds(s);
        }
        private long mWaitUs = -1;

        void packet(byte[] b, int at) {
            if (b[at] != 0x47) return;
            final int pid = (b[at + 1] & 31) << 8 | b[at + 2] & 0xFF, fields = b[at + 3] >> 4 & 3, count = b[at + 3] & 15;
            final boolean begins = (b[at + 1] & 0x40) != 0;
            int from = at + 4;
            final int end = at + PACKET;
            if ((fields & 2) != 0) from += 1 + (b[from] & 0xFF);
            if ((fields & 1) == 0 || from >= end || (b[at + 1] & 0x80) != 0 || (b[at + 3] & 0xC0) != 0) return;
            if (pid == 0 || pid == mMap) { section(b, from, end, pid, begins); return; }
            final Stream s = mByPid.get(pid);
            if (s == null) return;
            /* (A packet sent twice has the number of the one before; after one that was lost the rest of what it was in is of no use.) */
            if (s.mCount >= 0 && !begins) {
                if (count == s.mCount) return;
                if (count != (s.mCount + 1 & 15)) { if (!s.h264() && !s.h265()) s.empty(); s.mPes = false; }
            }
            s.mCount = count;
            if (begins) {
                if (from + 9 > end || b[from] != 0 || b[from + 1] != 0 || b[from + 2] != 1) { s.mPes = false; return; }
                final int head = from + 9 + (b[from + 8] & 0xFF);
                final long pts = (b[from + 7] & 0x80) != 0 && from + 14 <= end ? time(b, from + 9) : -1;
                if (pts >= 0) s.timed(us(pts));
                s.mPes = true;
                from = head;
            }
            if (!s.mPes || from >= end) return;
            s.put(b, from, end - from);
            if (s.h264() || s.h265()) pictures(s); else if (s.kind == 0x0F || s.kind == 3 || s.kind == 4) sounds(s); else s.empty();
        }
        private static long time(byte[] b, int i) { return (long) (b[i] >> 1 & 7) << 30 | (b[i + 1] & 0xFF) << 22 | (b[i + 2] >> 1 & 127) << 15 | (b[i + 3] & 0xFF) << 7 | b[i + 4] >> 1 & 127; }
        private long us(long pts) {
            pts += mTurns;
            if (mClock >= 0 && pts < mClock - (1L << 32)) { mTurns += 1L << 33; pts += 1L << 33; }
            else if (mClock >= 0 && pts > mClock + (1L << 32) && mTurns > 0) pts -= 1L << 33;
            else mClock = pts;
            return pts * 100 / 9;
        }

        // ---- the tables: which packets are which track's
        private void section(byte[] b, int from, int end, int pid, boolean begins) {
            if (begins) { from += 1 + (b[from] & 0xFF); mSectionPid = pid; mSectionHas = 0; } else if (mSectionPid != pid) return;
            final int n = Math.min(end - from, mSection.length - mSectionHas);
            if (n <= 0) return;
            System.arraycopy(b, from, mSection, mSectionHas, n);
            mSectionHas += n;
            final byte[] s = mSection;
            if (mSectionHas < 3) return;
            final int size = 3 + ((s[1] & 15) << 8 | s[2] & 0xFF);
            if (size > mSectionHas) return;
            mSectionPid = -1;
            if (pid == 0 && s[0] == 0) {
                for (int i = 8; i + 4 <= size - 4; i += 4)
                    if ((s[i] | s[i + 1]) != 0) { mMap = (s[i + 2] & 31) << 8 | s[i + 3] & 0xFF; break; }
            } else if (pid == mMap && s[0] == 2) {
                for (int i = 12 + ((s[10] & 15) << 8 | s[11] & 0xFF); i + 5 <= size - 4;) {
                    final int kind = s[i] & 0xFF, its = (s[i + 1] & 31) << 8 | s[i + 2] & 0xFF, more = (s[i + 3] & 15) << 8 | s[i + 4] & 0xFF;
                    if (mByPid.get(its) == null) track(kind, its, s, i + 5, Math.min(more, size - 4 - i - 5));
                    i += 5 + more;
                }
            }
        }
        private void track(int kind, int pid, byte[] b, int at, int n) {
            /* (Another file of the same stream may number its tracks anew: the track of the kind goes on under the new number.) */
            for (Stream s : streams) if (s.kind == kind && s.lane != null) { mByPid.remove(s.pid); mByPid.put(pid, s); s.forget(); return; }
            final Stream s = new Stream(kind, pid);
            String none = null;
            switch (kind) {
            case 0x1B: case 0x24: case 0x0F: case 3: case 4: break;
            case 0x81: none = "audio/ac3"; break;
            case 0x87: none = "audio/eac3"; break;
            case 0x11: none = "audio/mp4a-loas"; break;
            case 1: case 2: none = "video/mpeg2"; break;
            case 6:
                for (int i = at; i + 2 <= at + n; i += 2 + (b[i + 1] & 0xFF)) if (b[i] == 0x6A) none = "audio/ac3"; else if (b[i] == 0x7A) none = "audio/eac3";
                if (none == null) return;
                break;
            default: return;
            }
            if (none != null) { s.format = new MediaFormat(); s.format.setString(MediaFormat.KEY_MIME, none); s.lane = flow.lane(s.format); }
            streams.add(s);
            mByPid.put(pid, s);
        }

        // ---- the sound: frames one after the other, those of one packet with the time of the first that begins in it
        private void sounds(Stream s) {
            int at = 0;
            final boolean aac = s.kind == 0x0F;
            while (at + 9 <= s.mHas) {
                final byte[] b = s.mIn;
                final int size = aac ? Frames.adts(b, at) : Frames.mpeg((b[at] & 0xFF) << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF, s.mHow);
                if (size <= 0) { at++; continue; }
                if (at + size > s.mHas) break;
                if (s.format == null) {
                    final MediaFormat f = new MediaFormat();
                    if (aac) Frames.adts(b, at, f); else Frames.mpeg(s.mHow, f);
                    s.format = f;
                    s.lane = flow.lane(f);
                }
                final int head = !aac ? 0 : (b[at + 1] & 1) != 0 ? 7 : 9, rate = s.format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 48000);
                final long us = s.time(at);
                s.mStepUs = (aac ? 1024 : s.mHow[2]) * 1000000L / rate;
                if (us >= 0) { s.mLastUs = us; give(s, Arrays.copyOfRange(b, at + head, at + size), us, true); }
                at += size;
            }
            if (at > 0) s.drop(at);
        }

        // ---- the pictures: units led by start codes; a picture begins with a delimiter, with its parameters or with its first slice
        private void pictures(Stream s) {
            final byte[] b = s.mIn;
            int i = s.mSeen;
            for (; i + 6 <= s.mHas; i++) {
                if (b[i + 2] > 1) { i += 2; continue; }
                if (b[i] != 0 || b[i + 1] != 0 || b[i + 2] != 1) continue;
                final int kind = s.h264() ? b[i + 3] & 31 : b[i + 3] >> 1 & 63;
                final boolean slice = s.h264() ? kind >= 1 && kind <= 5 : kind < 32;
                final boolean leads = slice ? (b[i + (s.h264() ? 4 : 5)] & 0x80) != 0 : s.h264() ? kind >= 6 && kind <= 9 || kind >= 14 && kind <= 18 : kind >= 32 && kind <= 35 || kind == 39;
                if (leads && s.mSlice) {
                    final int start = i > 0 && b[i - 1] == 0 ? i - 1 : i;
                    unit(s, start);
                    i -= start;
                    s.mSlice = false;
                }
                if (slice) s.mSlice = true;
                i += 3;
            }
            s.mSeen = i;
        }
        /** The first n bytes that wait are a picture. */
        private void unit(Stream s, int n) {
            if (n <= 0) return;
            final byte[] b = Arrays.copyOf(s.mIn, n);
            boolean sync = false, sets = false, slice = false, whole = false;
            for (int i = 0; i + 4 <= n; i++) {
                if (b[i] != 0 || b[i + 1] != 0 || b[i + 2] != 1) continue;
                final int kind = s.h264() ? b[i + 3] & 31 : b[i + 3] >> 1 & 63;
                if (s.h264() ? kind == 5 : kind >= 16 && kind <= 23) sync = true;
                if (kind == (s.h264() ? 7 : 33)) sets = true;
                if (s.h264() ? kind >= 1 && kind <= 5 : kind < 32) {
                    if (!slice && s.h264() && i + 6 < n) whole = Units.whole(b, i + 4);
                    slice = true;
                }
                i += 3;
            }
            if (s.format == null && sets) {
                final MediaFormat f = new MediaFormat();
                if (s.h264() ? Units.avc(b, f) : Units.hevc(b, f)) { s.format = f; s.lane = flow.lane(f); }
            }
            /* (Its time is that of the packet it begins in, a zero byte before its first code or two; one that came with a later part of it is the next one's.) */
            final long us = slice ? s.time(3) : -1;
            s.drop(n);
            if (us < 0) return;
            if (s.mLastUs >= 0 && us > s.mLastUs && us - s.mLastUs < 200000) s.mStepUs = us - s.mLastUs;
            s.mLastUs = us;
            /* (A stream may be begun with at a picture that is no IDR one: one that is whole in itself, with the parameters before it.) */
            if (s.format != null) give(s, b, us, sync || sets && whole);
        }
        private void give(Stream s, byte[] b, long us, boolean sync) {
            final Sample o = new Sample();
            o.data = b;
            o.size = b.length;
            o.timeUs = mTimes.filmUs(us);
            o.sync = sync;
            s.lane.add(o);
        }
    }

    // ---- a file of them

    private final class File extends Flow {
        final Parts parts = new Parts(this, us -> us - mFirstUs);
        private final byte[] mBlock = new byte[mStep * 64];
        private long mNext, mBegunAt, mBegunUs;
        @Override boolean more() throws IOException {
            final int n = in.read(mNext, mBlock, 0, mBlock.length);
            int i = 0;
            for (; i + PACKET <= n; i += mStep) parts.packet(mBlock, i);
            /* (The last packet's place ends before the next one's would begin.) */
            mNext += i;
            if (i > 0) return true;
            /* (What waited for its end is given at the end.) */
            if (mEnded) return false;
            mEnded = true;
            parts.end();
            return true;
        }
        private boolean mEnded;
        @Override void place(long timeUs) throws IOException {
            /* The last place from which all that is read is for the time or after: halved again and again, by the times that are found there. */
            long low = 0, high = Math.max(0, in.size() - mFrom) / mStep, us = 0;
            if (timeUs > 0) while (high - low > 256) {
                final long middle = low + high >>> 1, there = timeAt(mFrom + middle * mStep, 4096);
                if (there >= 0 && there <= timeUs) { low = middle; us = there; } else high = middle;
            }
            mNext = mBegunAt = mFrom + low * mStep;
            mBegunUs = low == 0 ? 0 : us;
            mEnded = false;
            parts.forget();
            clear();
        }
        @Override long placedUs() { return mBegunUs; }
        @Override boolean first() { return mBegunAt <= mFrom; }
    }
    /** The time of the first of the first track's packets with one from a place on, in the film; -1 for none in so many. */
    private long timeAt(long at, int most) throws IOException {
        final byte[] p = mOne;
        for (int i = 0; i < most && at + PACKET <= in.size(); i++, at += mStep) {
            if (in.read(at, p, 0, PACKET) < PACKET) return -1;
            final int pid = (p[1] & 31) << 8 | p[2] & 0xFF;
            if (p[0] != 0x47 || (p[1] & 0x40) == 0 || pid != mFlow.parts.streams.get(0).pid || (p[3] & 0x10) == 0) continue;
            final int from = 4 + ((p[3] & 0x20) != 0 ? 1 + (p[4] & 0xFF) : 0);
            if (from + 14 > PACKET || p[from] != 0 || p[from + 1] != 0 || p[from + 2] != 1 || (p[from + 7] & 0x80) == 0) continue;
            long us = Parts.time(p, from + 9) * 100 / 9 - mFirstUs;
            if (us < -(1L << 32) * 100 / 9) us += (1L << 33) * 100 / 9;
            return Math.max(0, us);
        }
        return -1;
    }

    private final byte[] mOne = new byte[PACKET];
    private final long mFrom;
    private final int mStep;
    private long mFirstUs;
    private final File mFlow;
    Ts(Bytes in) throws IOException {
        super(in);
        mime = "video/mp2ts";
        final int[] how = packets(in, 0);
        if (how == null) throw new IOException("no packets of a transport stream");
        mFrom = how[0];
        mStep = how[1];
        mFlow = new File();
        mFlow.mNext = mFlow.mBegunAt = mFrom;
        while (!mFlow.parts.known() && mFlow.mNext < mFrom + (8 << 20)) if (!mFlow.more()) break;
        /* (Its first times are the film's beginning: they were given as the stream has them.) */
        long first = Long.MAX_VALUE;
        for (Flow.Lane l : mFlow.lanes) first = Math.min(first, l.firstUs());
        if (first == Long.MAX_VALUE) throw new IOException("a transport stream with nothing in it that is known");
        mFirstUs = first;
        for (Flow.Lane l : mFlow.lanes) { l.sooner(first); tracks.add(l); }
        if (in.size() < 0) return;
        /* The last time there is says how long it is. */
        final long all = (in.size() - mFrom) / mStep;
        long last = 0;
        for (long back = 1024; last == 0 && back <= (in.far() ? 1024 : 65536); back *= 4)
            for (long i = Math.max(0, all - back); i < all; i++) last = Math.max(last, timeAt(mFrom + i * mStep, 1));
        if (last > 0) { durationUs = last + 40000; for (Flow.Lane l : mFlow.lanes) l.format.setLong(MediaFormat.KEY_DURATION, durationUs); }
    }
}

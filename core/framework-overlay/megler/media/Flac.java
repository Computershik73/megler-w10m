// Added by the overlay: FLAC: what it says of itself, and its sound.
package megler.media;

import android.media.MediaFormat;
import java.io.IOException;

final class Flac extends Container {
    Flac(Bytes in, long at) throws IOException {
        super(in);
        mime = "audio/flac";
        final Frames f = new Frames();
        at += 4;
        for (boolean last = false; !last;) {
            final int head = in.u8(at), size = in.u24(at + 1);
            last = (head & 0x80) != 0;
            at += 4;
            if ((head & 127) == 0) f.stream(in.take(at, size));
            else if ((head & 127) == 4) tags.comments(in, at, at + size);
            else if ((head & 127) == 6 && !in.words) picture(in, at, tags);
            at += size;
        }
        if (f.mRate == 0) throw new IOException("no stream's head");
        f.mNext = at;
        tracks.add(f);
    }
    /** What it says of itself alone, its sound's form left. */
    static void words(Bytes in, long at, Tags to) throws IOException {
        at += 4;
        for (boolean last = false; !last;) {
            final int head = in.u8(at), size = in.u24(at + 1);
            last = (head & 0x80) != 0;
            at += 4;
            if ((head & 127) == 4) to.comments(in, at, at + size);
            at += size;
        }
    }
    /** A picture's block: its kind, its type and what it is of, its measures, its bytes. */
    static void picture(Bytes in, long at, Tags to) throws IOException {
        final int type = in.s32(at);
        at += 8 + in.u32(at + 4);
        at += 4 + in.u32(at) + 16;
        to.picture(in.take(at + 4, in.u32(at)), type);
    }
    /** Its frames, one after the other, made sound here, as Android's extractor makes it: an app is given audio/raw. */
    private final class Frames extends Track {
        long mNext;
        int mRate;
        private long mFirst;
        private int mBlock, mMost, mKind = -1;
        private boolean mPoint;
        private FlacFrames mSound;
        void stream(byte[] b) throws IOException {
            final Bytes h = Bytes.of(b);
            mSound = new FlacFrames(b);
            mBlock = h.u16(2);
            mRate = mSound.rate();
            mPoint = mSound.depth() > 16;
            final int channels = mSound.channels();
            final long samples = h.s64(10) & 0xFFFFFFFFFL;
            mMost = h.u24(7) > 0 ? h.u24(7) : mBlock * channels * (mSound.depth() + 7) / 8 + 64;
            format.setString(MediaFormat.KEY_MIME, "audio/raw");
            format.setInteger("pcm-encoding", mPoint ? 4 : 2);
            format.setInteger(MediaFormat.KEY_SAMPLE_RATE, mRate);
            format.setInteger(MediaFormat.KEY_CHANNEL_COUNT, channels);
            format.setInteger("bits-per-sample", mSound.depth());
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, mBlock * channels * (mPoint ? 4 : 2));
            if (samples > 0 && mRate > 0) format.setLong(MediaFormat.KEY_DURATION, Mp4.us(samples, mRate));
        }
        private long end() { return in.size() >= 0 ? in.size() : Long.MAX_VALUE / 2; }
        /* A frame begins with 14 set bits, says its number or its first sample, and ends its head with a sum over it: the sample it begins with; -1 for what is none. */
        private long begins(long at) throws IOException {
            if (in.u8(at) != 0xFF || (in.u8(at + 1) & 0xFE) != 0xF8) return -1;
            final int c = in.u8(at + 2), d = in.u8(at + 3), kind = in.u8(at + 1) << 8 | d & 15;
            if (c >> 4 == 0 || (c & 15) == 15 || (d & 1) != 0 || d >> 4 > 10 || mKind >= 0 && kind != mKind) return -1;
            int n = 4, b = in.u8(at + n++), more = b < 0x80 ? 0 : Integer.numberOfLeadingZeros(~(b << 24)) - 1;
            long v = more == 0 ? b : b & 0x3F >> more;
            for (; more > 0; more--) v = v << 6 | in.u8(at + n++) & 0x3F;
            if (c >> 4 == 6) n++; else if (c >> 4 == 7) n += 2;
            if ((c & 15) == 12) n++; else if ((c & 15) > 12) n += 2;
            int sum = 0;
            for (int i = 0; i < n; i++) { sum ^= in.u8(at + i); for (int k = 0; k < 8; k++) sum = (sum & 0x80) != 0 ? sum << 1 ^ 0x107 : sum << 1; }
            if ((sum & 0xFF) != in.u8(at + n)) return -1;
            if (mKind < 0) { mKind = kind; mFirst = at; }
            return (in.u8(at + 1) & 1) != 0 ? v : v * mBlock;
        }
        /* The first frame from a place on, and the sample it begins with. */
        private long mBegins;
        private long find(long at, long end) {
            try { for (; at + 6 < end; at++) if (in.u8(at) == 0xFF && (mBegins = begins(at)) >= 0) return at; } catch (IOException e) {}
            return -1;
        }
        @Override public Sample next() throws IOException {
            for (;;) {
                final long at = find(mNext, end());
                if (at < 0) return null;
                byte[] b = null;
                try { b = mSound.frame(in.take(at, Math.min(mMost, end() - at)), 0, (int) Math.min(mMost, end() - at), mPoint); } catch (IOException | RuntimeException e) {}
                mNext = b != null ? at + mSound.lasted() : at + 1;
                if (b == null) continue;
                final Sample s = new Sample();
                s.at = at;
                s.data = b;
                s.size = b.length;
                s.timeUs = Mp4.us(mBegins, mRate);
                return s;
            }
        }
        @Override public void seek(long timeUs, int mode) throws IOException {
            if (mKind < 0 && find(mNext, end()) < 0) return;
            final long to = Math.max(0, timeUs / 1000000 * mRate + (timeUs % 1000000 * mRate + 999999) / 1000000);
            long from = mFirst, beyond = end();
            while (beyond - from > 4L * mMost) { final long mid = from + beyond >>> 1, p = find(mid, beyond); if (p < 0 || mBegins > to) beyond = mid; else from = p; }
            /* The last that does not begin behind it, and the first behind. */
            long was = from, wasBegins = begins(from), p;
            while ((p = find(was + 6, end())) >= 0 && mBegins <= to) { was = p; wasBegins = mBegins; }
            mNext = mode == 0 || wasBegins == to || mode == 2 && (p < 0 || to - wasBegins <= mBegins - to) ? was : p < 0 ? end() : p;
        }
    }
}

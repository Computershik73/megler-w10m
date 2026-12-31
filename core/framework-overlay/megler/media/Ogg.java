// Added by the overlay: Ogg with Vorbis or Opus in it: its packets put together out of its pages, each with its time.
package megler.media;

import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

final class Ogg extends Container {
    Ogg(Bytes in) throws IOException {
        super(in);
        /* The streams that begin on the first pages. */
        long at = 0;
        for (int i = 0; i < 16 && in.is(at, "OggS"); i++) {
            final int parts = in.u8(at + 26);
            long body = at + 27 + parts;
            int size = 0;
            for (int k = 0; k < parts; k++) size += in.u8(at + 27 + k);
            if ((in.u8(at + 5) & 2) == 0) break;
            final boolean opus = in.is(body, "OpusHead");
            if (opus || in.is(body, "\u0001vorbis")) { final Stream s = new Stream(in.s32(at + 14), opus, at); if (s.heads()) tracks.add(s); }
            at = body + size;
        }
        if (tracks.isEmpty()) throw new IOException("no stream that is known");
        mime = "audio/ogg";
    }

    private static int bit(byte[] b, int at) { return b[at >> 3] >> (at & 7) & 1; }
    private static int bits(byte[] b, int at, int n) { int v = 0; for (int i = 0; i < n; i++) v |= bit(b, at + i) << i; return v; }
    private final class Stream extends Growing {
        private final int mSerial;
        private final boolean mOpus;
        private long mPage, mBody, mGranule;
        private int mPart, mParts;
        private boolean mKnown;
        private int mRate = 48000, mSkip;
        /* Vorbis: how long its two kinds of blocks are, which mode has which, how many bits a mode has, the block before. */
        private final int[] mBlocks = new int[2];
        private boolean[] mLong;
        private int mModeBits, mLast;

        Stream(int serial, boolean opus, long first) { mSerial = serial; mOpus = opus; mPage = first; mPart = -1; }
        /* On to the next page of this stream; false at the end. */
        private boolean page() throws IOException {
            while (true) {
                if (mPart >= 0) { long size = 0; final int parts = in.u8(mPage + 26); for (int k = 0; k < parts; k++) size += in.u8(mPage + 27 + k); mPage += 27 + parts + size; }
                try { if (!in.is(mPage, "OggS")) return false; } catch (java.io.EOFException e) { return false; }
                mPart = 0;
                if (in.s32(mPage + 14) != mSerial) continue;
                mParts = in.u8(mPage + 26);
                mBody = mPage + 27 + mParts;
                return true;
            }
        }
        /* The next packet: its bytes where it is over more than one page, else its place. */
        private Sample packet() throws IOException {
            if (mPart < 0 && !page()) return null;
            ByteArrayOutputStream whole = null;
            while (true) {
                while (mPart >= mParts) if (!page()) return null;
                final long at = mBody;
                int size = 0, k = 255;
                while (mPart < mParts && k == 255) { k = in.u8(mPage + 27 + mPart++); size += k; }
                mBody += size;
                if (k == 255) { if (whole == null) whole = new ByteArrayOutputStream(); whole.write(in.take(at, size)); continue; }
                final Sample s = new Sample();
                s.at = at;
                s.size = size;
                if (whole != null) { whole.write(in.take(at, size)); s.data = whole.toByteArray(); s.size = s.data.length; }
                return s;
            }
        }
        private byte[] bytes(Sample s) throws IOException { return s.data != null ? s.data : in.take(s.at, s.size); }
        boolean heads() throws IOException {
            final Sample first = packet(), said = packet();
            if (first == null || said == null) return false;
            final byte[] head = bytes(first), words = bytes(said);
            if (mOpus && (head.length < 19 || head[9] == 0)) return false;
            final int from = mOpus ? 8 : 7;
            if (words.length > from + 8) try { final Bytes w = Bytes.of(words); w.words = in.words; tags.comments(w, from, words.length); } catch (IOException e) {}
            if (mOpus) {
                format.setString(MediaFormat.KEY_MIME, "audio/opus");
                Units.opus(head, this);
                mSkip = head[10] & 0xFF | (head[11] & 0xFF) << 8;
            } else {
                final Sample books = packet();
                if (books == null || head.length < 30) return false;
                final byte[] b = bytes(books);
                format.setString(MediaFormat.KEY_MIME, "audio/vorbis");
                csd(0, head);
                csd(1, b);
                final Bytes h = Bytes.of(head);
                mRate = (int) h.le32(12);
                format.setInteger(MediaFormat.KEY_CHANNEL_COUNT, head[11] & 0xFF);
                format.setInteger(MediaFormat.KEY_SAMPLE_RATE, mRate);
                final int mean = (int) h.le32(20);
                if (mean > 0) format.setInteger(MediaFormat.KEY_BIT_RATE, mean);
                mBlocks[0] = 1 << (head[28] & 15);
                mBlocks[1] = 1 << (head[28] >> 4 & 15);
                modes(b);
            }
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536);
            /* How long it lasts, by its last page. */
            final long size = in.size();
            if (size > 0) {
                final int n = (int) Math.min(size, 131072);
                final byte[] b = in.take(size - n, n);
                for (int i = n - 27; i >= 0; i--) if (b[i] == 'O' && b[i + 1] == 'g' && b[i + 2] == 'g' && b[i + 3] == 'S' && in.s32(size - n + i + 14) == mSerial) {
                    final long g = in.le64(size - n + i + 6);
                    if (g > 0) { format.setLong(MediaFormat.KEY_DURATION, Mp4.us(Math.max(0, g - mSkip), mRate)); break; }
                }
            }
            return true;
        }
        /*
         * Which of the modes have long blocks: the setup's last bits, read from its end, since what is before them has no length of its own (as FFmpeg's
         * parser finds them): a bit set ends it, and each mode before it is a number, 32 bits of nothing, and the bit that says so.
         */
        private void modes(byte[] b) {
            int at = b.length * 8 - 1;
            while (at > 97 && bit(b, at) == 0) at--;
            final int end = at; // the last mode's end
            int count = 0, right = 0;
            for (int p = end; p >= 41 && count < 64; ) {
                p -= 41;
                if (bits(b, p + 33, 8) > 63 || bits(b, p + 17, 16) != 0 || bits(b, p + 1, 16) != 0) break;
                count++;
                if (p >= 6 && bits(b, p - 6, 6) + 1 == count) right = count;
            }
            if (right == 0) return;
            mLong = new boolean[right];
            for (int i = 0; i < right; i++) mLong[i] = bit(b, end - 41 * (right - i)) != 0;
            mModeBits = 32 - Integer.numberOfLeadingZeros(right - 1);
        }

        @Override protected boolean more() throws IOException {
            final Sample s = packet();
            if (s == null) return false;
            if (s.size == 0) return true;
            final int first = s.data != null ? s.data[0] & 0xFF : in.u8(s.at);
            final long time;
            if (mOpus) {
                time = Mp4.us(Math.max(0, mGranule - mSkip), 48000);
                mGranule += Units.opusLasts(first, s.size > 1 ? s.data != null ? s.data[1] : in.u8(s.at + 1) : 0);
            } else {
                time = Mp4.us(mGranule, mRate);
                if ((first & 1) == 0 && mLong != null) {
                    final int mode = first >> 1 & (1 << mModeBits) - 1, now = mBlocks[mode < mLong.length && mLong[mode] ? 1 : 0];
                    if (mLast != 0) mGranule += (mLast + now) / 4;
                    mLast = now;
                }
            }
            if (s.data != null) { if (mWhole == null) mWhole = new java.util.HashMap<>(); mWhole.put(count, s.data); }
            add(s.at, s.size, time, true);
            return true;
        }
        private java.util.HashMap<Integer, byte[]> mWhole;
        @Override public Sample next() throws IOException {
            final int i = now;
            final Sample s = super.next();
            if (s != null && mWhole != null) s.data = mWhole.get(i);
            return s;
        }
    }
}

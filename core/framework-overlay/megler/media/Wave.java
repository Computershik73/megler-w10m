// Added by the overlay: WAV: its sound in pieces of a fixed size.
package megler.media;

import android.media.MediaFormat;
import java.io.IOException;

final class Wave extends Container {
    Wave(Bytes in) throws IOException {
        super(in);
        mime = "audio/x-wav";
        long at = 12;
        final long all = in.size() >= 0 ? in.size() : Long.MAX_VALUE / 2;
        int kind = 0, channels = 0, rate = 0, each = 0, bits = 0;
        while (at + 8 <= all) {
            final long size = in.le32(at + 4);
            if (in.is(at, "fmt ")) {
                kind = in.le16(at + 8);
                channels = in.le16(at + 10);
                rate = (int) in.le32(at + 12);
                each = in.le16(at + 20);
                bits = in.le16(at + 22);
                if (kind == 0xFFFE && size >= 26) kind = in.le16(at + 32);
            } else if (in.is(at, "LIST") && in.is(at + 8, "INFO")) {
                for (long a = at + 12; a + 8 <= at + 8 + size;) {
                    final int n = (int) in.le32(a + 4);
                    if (n < 0 || n > 65536) break;
                    final int key = in.is(a, "INAM") ? Tags.TITLE : in.is(a, "IART") ? Tags.ARTIST : in.is(a, "IPRD") ? Tags.ALBUM : in.is(a, "IGNR") ? Tags.GENRE : in.is(a, "ICRD") ? Tags.YEAR : in.is(a, "ITRK") ? Tags.CD_TRACK : -1;
                    if (key >= 0) tags.put(key, new String(in.take(a + 8, n), java.nio.charset.StandardCharsets.UTF_8));
                    a += 8 + n + (n & 1);
                }
            } else if (in.is(at, "id3 ") || in.is(at, "ID3 ")) Id3.read(in, at + 8, tags);
            else if (in.is(at, "data")) {
                if (rate <= 0 || each <= 0 || channels <= 0) throw new IOException("sound before its form");
                final String m = kind == 1 || kind == 3 ? "audio/raw" : kind == 6 ? "audio/g711-alaw" : kind == 7 ? "audio/g711-mlaw" : kind == 0x55 ? "audio/mpeg" : null;
                if (m == null) throw new IOException("sound of kind " + kind);
                /* (A size of nothing or beyond the end: to the end, as those say that were written on the way.) */
                final long end = size == 0 || size >= 0xFFFFFFFFL - 512 || at + 8 + size > all ? all : at + 8 + size;
                final Pcm pcm = kind == 1 || kind == 3 ? new Pcm(bits, kind == 3, false) : null;
                if (pcm != null && (!pcm.known() || pcm.bytes * channels != each)) throw new IOException("sound of " + bits + " bits, " + each + " bytes each");
                tracks.add(new Sound(m, pcm, channels, rate, each, bits, at + 8, end));
                if (end >= all) break;
            }
            at += 8 + size + (size & 1);
        }
        if (tracks.isEmpty()) throw new IOException("no sound in it");
    }
    private final class Sound extends Track {
        private final Pcm mPcm;
        private final long mFrom, mEnd;
        private final int mPiece, mEach, mRate;
        private long mAt;
        Sound(String m, Pcm pcm, int channels, int rate, int each, int bits, long from, long end) {
            mPcm = pcm;
            mFrom = mAt = from;
            mEnd = end;
            mEach = each;
            mRate = rate;
            mPiece = Math.max(1, 32768 / each) * each;
            format.setString(MediaFormat.KEY_MIME, m);
            format.setInteger(MediaFormat.KEY_CHANNEL_COUNT, channels);
            format.setInteger(MediaFormat.KEY_SAMPLE_RATE, rate);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, pcm != null ? pcm.size(mPiece) : mPiece);
            format.setInteger("bits-per-sample", bits);
            format.setLong(MediaFormat.KEY_DURATION, Mp4.us((end - from) / each, rate));
            if (pcm != null) pcm.said(format);
        }
        @Override public Sample next() throws IOException {
            if (mAt >= mEnd) return null;
            final Sample s = new Sample();
            s.at = mAt;
            s.size = (int) Math.min(mPiece, mEnd - mAt);
            s.timeUs = Mp4.us((mAt - mFrom) / mEach, mRate);
            mAt += s.size;
            if (mPcm != null) { s.data = mPcm.made(in.take(s.at, s.size)); s.size = s.data.length; }
            return s;
        }
        @Override public void seek(long timeUs, int mode) { mAt = Math.min(mEnd, mFrom + Math.max(0, timeUs) / 1000000 * mRate * mEach + timeUs % 1000000 * mRate / 1000000 * mEach); }
    }
}

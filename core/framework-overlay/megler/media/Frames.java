// Added by the overlay: sound that is nothing but its frames one after the other: MP3, AAC with ADTS heads, AMR.
package megler.media;

import android.media.MediaFormat;
import java.io.IOException;

final class Frames extends Container {
    private Frames(Bytes in) { super(in); }
    static Container open(Bytes in, long from) throws IOException {
        final long all = in.size() >= 0 ? in.size() : Long.MAX_VALUE / 2;
        /* (Three frames that follow each other, within the first 128 KB.) */
        for (long at = from; at < Math.min(all - 8, from + 131072); at++) {
            if (in.u8(at) != 0xFF || (in.u8(at + 1) & 0xE0) != 0xE0) continue;
            for (int kind = 0; kind < 2; kind++) {
                long p = at;
                int n = 0;
                while (n < 4) { final int size = kind == 0 ? mpeg(in, p, all, null) : adts(in, p, all); if (size <= 0) break; p += size; n++; if (p >= all - 8) { n = 4; break; } }
                if (n < 4) continue;
                final Frames f = new Frames(in);
                f.mime = kind == 0 ? "audio/mpeg" : "audio/aac-adts";
                f.tracks.add(kind == 0 ? new Mpeg(in, at, all) : new Adts(in, at, all));
                Id3.last(in, f.tags);
                return f;
            }
        }
        throw new IOException("a file of no kind that is known");
    }

    /**
     * Where a file over the network is read on for a time that is far from what is known of it: as far into it as the time is into its length, at the
     * next place from which four frames follow each other. Read on to there, a recording of an hour would be fetched whole for its last minutes.
     */
    private static long near(Bytes in, long start, long all, long timeUs, long durationUs, boolean aac) throws IOException {
        final long from = start + (long) ((double) (all - start) * timeUs / durationUs);
        for (long at = from; at < Math.min(all - 8, from + 65536); at++) {
            long p = at;
            int n = 0;
            while (n < 4) { final int size = aac ? adts(in, p, all) : mpeg(in, p, all, null); if (size <= 0) break; p += size; n++; if (p >= all - 8) { n = 4; break; } }
            if (n == 4) return at;
        }
        return -1;
    }

    // ---- MP3
    private static final int[] RATES1 = { 0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320 }, RATES2 = { 0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160 },
        RATES1_2 = { 0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384 }, RATES1_1 = { 0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448 }, RATES2_1 = { 0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256 };
    /* A frame's size, 0 where there is none; out: samples a second, channels, samples in it, thousands of bits a second. */
    private static int mpeg(Bytes in, long at, long all, int[] out) throws IOException { return at + 4 > all ? 0 : mpeg(in.s32(at), out); }
    static int mpeg(int h, int[] out) {
        final int version = h >> 19 & 3, layer = h >> 17 & 3, rate = h >> 12 & 15, freq = h >> 10 & 3;
        if (h >>> 21 != 0x7FF || version == 1 || layer == 0 || rate == 0 || rate == 15 || freq == 3) return 0;
        final boolean one = version == 3;
        final int hz = (freq == 0 ? 44100 : freq == 1 ? 48000 : 32000) >> (one ? 0 : version == 2 ? 1 : 2);
        final int kbit = layer == 3 ? (one ? RATES1_1 : RATES2_1)[rate] : one ? (layer == 2 ? RATES1_2 : RATES1)[rate] : RATES2[rate], samples = layer == 3 ? 384 : layer == 2 || one ? 1152 : 576;
        if (out != null) { out[0] = hz; out[1] = (h >> 6 & 3) == 3 ? 1 : 2; out[2] = samples; out[3] = kbit; }
        final int pad = h >> 9 & 1;
        return layer == 3 ? (12000 * kbit / hz + pad) * 4 : samples / 8 * 1000 * kbit / hz + pad;
    }
    static void mpeg(int[] how, MediaFormat f) {
        f.setString(MediaFormat.KEY_MIME, "audio/mpeg");
        f.setInteger(MediaFormat.KEY_SAMPLE_RATE, how[0]);
        f.setInteger(MediaFormat.KEY_CHANNEL_COUNT, how[1]);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096);
    }
    private static final class Mpeg extends Growing {
        private final Bytes mIn;
        private final long mAll;
        private final int[] mHow = new int[4];
        private long mNext, mStart;
        @Override public void seek(long timeUs, int mode) throws IOException {
            final long length = format.getLong(MediaFormat.KEY_DURATION, -1);
            if (mIn.far() && !endless && length > 0 && (timeUs > lastUs() + 5000000 || timeUs < firstUs())) {
                final long at = timeUs <= 0 ? mStart : near(mIn, mStart, mAll, Math.min(timeUs, length), length, false);
                if (at >= 0) { mNext = at; from(at == mStart ? 0 : timeUs * mHow[0] / 1000000 / mHow[2]); }
            }
            super.seek(timeUs, mode);
        }
        Mpeg(Bytes in, long at, long all) throws IOException {
            mIn = in;
            endless = in.size() < 0;
            mAll = all;
            final int first = mpeg(in, at, all, mHow);
            mpeg(mHow, format);
            /* The first may say how many there are (Xing, Info, VBRI) and has no sound; else as many as the first's size says. */
            final boolean one = (in.u8(at + 1) & 8) != 0;
            final long said = at + 4 + (one ? mHow[1] == 1 ? 17 : 32 : mHow[1] == 1 ? 9 : 17);
            long frames = 0, bytes = 0;
            boolean silent = false;
            if (in.is(said, "Xing") || in.is(said, "Info")) {
                silent = true;
                final int has = in.s32(said + 4);
                long p = said + 8;
                if ((has & 1) != 0) { frames = in.u32(p); p += 4; }
                if ((has & 2) != 0) { bytes = in.u32(p); p += 4; }
                if ((has & 4) != 0) p += 100;
                if ((has & 8) != 0) p += 4;
                if (p + 24 < all && in.is(p, "L")) { final int v = in.u24(p + 21); if (v >> 12 > 0) { format.setInteger("encoder-delay", v >> 12); format.setInteger("encoder-padding", v & 0xFFF); } }
            } else if (in.is(at + 36, "VBRI")) { silent = true; bytes = in.u32(at + 46); frames = in.u32(at + 50); }
            mNext = mStart = silent ? at + first : at;
            if (frames > 0) {
                final long us = Mp4.us(frames * mHow[2], mHow[0]);
                format.setLong(MediaFormat.KEY_DURATION, us);
                format.setInteger(MediaFormat.KEY_BIT_RATE, bytes > 0 && us > 0 ? (int) (bytes * 8000000 / us) : mHow[3] * 1000);
            } else {
                format.setInteger(MediaFormat.KEY_BIT_RATE, mHow[3] * 1000);
                if (in.size() > 0) format.setLong(MediaFormat.KEY_DURATION, (all - at) * 8000 / mHow[3]);
            }
        }
        @Override protected boolean more() throws IOException {
            for (int lost = 0; mNext + 4 <= mAll && lost < 65536; lost++, mNext++) {
                final int size = mpeg(mIn, mNext, mAll, null);
                if (size <= 0) continue;
                if (mNext + size > mAll) return false;
                add(mNext, size, Mp4.us(number() * mHow[2], mHow[0]), true);
                mNext += size;
                return true;
            }
            return false;
        }
    }

    // ---- AAC
    private static int adts(Bytes in, long at, long all) throws IOException {
        if (at + 7 > all || in.u8(at) != 0xFF || (in.u8(at + 1) & 0xF6) != 0xF0 || (in.u8(at + 2) >> 2 & 15) > 12) return 0;
        final int size = (in.u8(at + 3) & 3) << 11 | in.u8(at + 4) << 3 | in.u8(at + 5) >> 5;
        return size < 7 ? 0 : size;
    }
    /** The same of what is in memory: seven bytes at least. */
    static int adts(byte[] b, int at) {
        if ((b[at] & 0xFF) != 0xFF || (b[at + 1] & 0xF6) != 0xF0 || (b[at + 2] >> 2 & 15) > 12) return 0;
        final int size = (b[at + 3] & 3) << 11 | (b[at + 4] & 0xFF) << 3 | (b[at + 5] & 0xFF) >> 5;
        return size < 7 ? 0 : size;
    }
    static void adts(byte[] b, int at, MediaFormat f) {
        final int c = b[at + 2] & 0xFF, channels = (c & 1) << 2 | (b[at + 3] & 0xFF) >> 6;
        f.setString(MediaFormat.KEY_MIME, "audio/mp4a-latm");
        f.setInteger(MediaFormat.KEY_SAMPLE_RATE, Units.rate(c >> 2 & 15));
        f.setInteger(MediaFormat.KEY_CHANNEL_COUNT, channels == 0 ? 2 : channels == 7 ? 8 : channels);
        f.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(Units.aac((c >> 6) + 1, c >> 2 & 15, channels)));
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, (c >> 6) + 1);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192);
    }
    private static final class Adts extends Growing {
        private final Bytes mIn;
        private final long mAll;
        private final int mRate;
        private long mNext, mStart;
        @Override public void seek(long timeUs, int mode) throws IOException {
            final long length = format.getLong(MediaFormat.KEY_DURATION, -1);
            if (mIn.far() && !endless && length > 0 && (timeUs > lastUs() + 5000000 || timeUs < firstUs())) {
                final long at = timeUs <= 0 ? mStart : near(mIn, mStart, mAll, Math.min(timeUs, length), length, true);
                if (at >= 0) { mNext = at; from(at == mStart ? 0 : timeUs * mRate / 1000000 / 1024); }
            }
            super.seek(timeUs, mode);
        }
        Adts(Bytes in, long at, long all) throws IOException {
            mIn = in;
            endless = in.size() < 0;
            mAll = all;
            mNext = mStart = at;
            adts(in.take(at, 7), 0, format);
            mRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            /* (Its length: every frame is counted, as Android does, in a file that is not large; else by the first thousands, or, over the network, some.) */
            final int most = in.size() < 0 ? 0 : in.far() ? 128 : 4096;
            long p = at;
            int n = 0;
            while (p < all && n < most) { final int size = adts(in, p, all); if (size <= 0) break; p += size; n++; }
            final long us = Mp4.us(n * 1024L, mRate);
            if (n > 0 && in.size() > 0) format.setLong(MediaFormat.KEY_DURATION, n < most ? us : (long) ((double) us * (all - at) / (p - at)));
        }
        @Override protected boolean more() throws IOException {
            final int size = adts(mIn, mNext, mAll);
            if (size <= 0 || mNext + size > mAll) return false;
            final int head = (mIn.u8(mNext + 1) & 1) != 0 ? 7 : 9;
            add(mNext + head, size - head, Mp4.us(number() * 1024L, mRate), true);
            mNext += size;
            return true;
        }
    }

    // ---- AMR
    static final class Amr extends Container {
        private static final int[] NARROW = { 12, 13, 15, 17, 19, 20, 26, 31, 5 }, WIDE = { 17, 23, 32, 36, 40, 46, 50, 58, 60, 5 };
        Amr(Bytes in) throws IOException {
            super(in);
            final boolean wide = in.is(5, "-WB\n");
            mime = wide ? "audio/amr-wb" : "audio/amr";
            final int[] sizes = wide ? WIDE : NARROW;
            final Growing t = new Growing() {
                private long mNext = wide ? 9 : 6;
                @Override protected boolean more() throws IOException {
                    if (in.size() >= 0 && mNext >= in.size()) return false;
                    final int kind;
                    try { kind = in.u8(mNext) >> 3 & 15; } catch (java.io.EOFException e) { return false; }
                    final int size = kind < sizes.length ? 1 + sizes[kind] : 1;
                    add(mNext, size, count * 20000L, true);
                    mNext += size;
                    return true;
                }
            };
            t.format.setString(MediaFormat.KEY_MIME, wide ? "audio/amr-wb" : "audio/3gpp");
            t.format.setInteger(MediaFormat.KEY_SAMPLE_RATE, wide ? 16000 : 8000);
            t.format.setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1);
            t.format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64);
            if (in.size() > 0 && in.size() < 32 << 20) { while (t.more()); t.format.setLong(MediaFormat.KEY_DURATION, t.count * 20000L); }
            tracks.add(t);
        }
    }
}

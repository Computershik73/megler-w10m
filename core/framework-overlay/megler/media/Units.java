// Added by the overlay: what the codecs' own headers say, as MediaFormat has it: H.264's and H.265's parameter sets, AAC's configuration, Opus' head, the colours.
package megler.media;

import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class Units {
    private Units() {}
    private static void unit(ByteArrayOutputStream to, byte[] b, int at, int n) { to.write(0); to.write(0); to.write(0); to.write(1); to.write(b, at, n); }
    /** avcC: the sequence's sets as csd-0, the picture's as csd-1, each led by a start code; how many bytes a unit's length has. */
    static int avc(byte[] b, Container.Track t) {
        int at = 5;
        for (int which = 0; which < 2; which++) {
            final ByteArrayOutputStream o = new ByteArrayOutputStream();
            int n = b[at++] & (which == 0 ? 31 : 255);
            while (n-- > 0) { final int size = (b[at] & 0xFF) << 8 | b[at + 1] & 0xFF; unit(o, b, at + 2, size); at += 2 + size; }
            if (o.size() > 0) t.csd(which, o.toByteArray());
        }
        final int profile = b[1] & 0xFF, level = b[3] & 0xFF;
        t.format.setInteger("profile", profile == 66 ? 1 : profile == 77 ? 2 : profile == 88 ? 4 : profile == 100 ? 8 : profile == 110 ? 16 : profile == 122 ? 32 : profile == 244 ? 64 : profile);
        final int[] levels = { 10, 11, 12, 13, 20, 21, 22, 30, 31, 32, 40, 41, 42, 50, 51, 52 };
        for (int i = 0; i < levels.length; i++) if (levels[i] == level) t.format.setInteger("level", i == 0 ? 1 : 2 << i);
        return (b[4] & 3) + 1;
    }
    /** hvcC: all its sets as csd-0. */
    static int hevc(byte[] b, Container.Track t) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        int at = 23;
        for (int kinds = b[22] & 0xFF; kinds > 0; kinds--) {
            int n = (b[at + 1] & 0xFF) << 8 | b[at + 2] & 0xFF;
            at += 3;
            while (n-- > 0) { final int size = (b[at] & 0xFF) << 8 | b[at + 1] & 0xFF; unit(o, b, at + 2, size); at += 2 + size; }
        }
        t.csd(0, o.toByteArray());
        final int profile = b[1] & 31;
        t.format.setInteger("profile", profile == 1 ? 1 : profile == 2 ? 2 : profile == 3 ? 4 : profile);
        return (b[21] & 3) + 1;
    }
    /** What a stream of units led by start codes says of itself, as its first picture has it: the parameter sets as csd, the pictures' size. False: not all is there. */
    static boolean avc(byte[] b, MediaFormat f) {
        final ByteArrayOutputStream sps = new ByteArrayOutputStream(), pps = new ByteArrayOutputStream();
        byte[] first = null;
        for (int at = next(b, 0); at >= 0;) {
            final int then = next(b, at), n = (then < 0 ? b.length : then - 3) - at, kind = n > 0 ? b[at] & 31 : 0;
            if (kind == 7) { if (first == null) first = plain(b, at, n); unit(sps, b, at, bare(b, at, n)); } else if (kind == 8) unit(pps, b, at, bare(b, at, n));
            at = then;
        }
        if (first == null || pps.size() == 0) return false;
        f.setString(MediaFormat.KEY_MIME, "video/avc");
        f.setByteBuffer("csd-0", ByteBuffer.wrap(sps.toByteArray()));
        f.setByteBuffer("csd-1", ByteBuffer.wrap(pps.toByteArray()));
        final Bits s = new Bits(first, 8);
        final int profile = s.u(8);
        s.u(16);
        s.ue();
        int chroma = 1;
        if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44 || profile == 83 || profile == 86 || profile == 118 || profile == 128) {
            chroma = s.ue();
            if (chroma == 3) s.u(1);
            s.ue();
            s.ue();
            s.u(1);
            if (s.u(1) == 1) for (int i = 0; i < (chroma != 3 ? 8 : 12); i++) if (s.u(1) == 1) for (int k = 0, last = 8, then = 8; k < (i < 6 ? 16 : 64); k++) { if (then != 0) then = last + s.se() + 256 & 255; if (then != 0) last = then; }
        }
        s.ue();
        final int order = s.ue();
        if (order == 0) s.ue();
        else if (order == 1) { s.u(1); s.se(); s.se(); for (int n = s.ue(); n > 0 && n < 256; n--) s.se(); }
        s.ue();
        s.u(1);
        final int across = s.ue() + 1, down = s.ue() + 1, frames = s.u(1);
        if (frames == 0) s.u(1);
        s.u(1);
        int w = across * 16, h = (2 - frames) * down * 16;
        if (s.u(1) == 1) {
            final int l = s.ue(), r = s.ue(), t = s.ue(), o = s.ue(), x = chroma == 1 || chroma == 2 ? 2 : 1, y = (chroma == 1 ? 2 : 1) * (2 - frames);
            w -= (l + r) * x;
            h -= (t + o) * y;
        }
        return size(f, w, h);
    }
    static boolean hevc(byte[] b, MediaFormat f) {
        final ByteArrayOutputStream sets = new ByteArrayOutputStream();
        byte[] first = null;
        boolean pps = false;
        for (int at = next(b, 0); at >= 0;) {
            final int then = next(b, at), n = (then < 0 ? b.length : then - 3) - at, kind = n > 0 ? b[at] >> 1 & 63 : 0;
            if (kind >= 32 && kind <= 34) unit(sets, b, at, bare(b, at, n));
            if (kind == 33 && first == null) first = plain(b, at, n);
            if (kind == 34) pps = true;
            at = then;
        }
        if (first == null || !pps) return false;
        f.setString(MediaFormat.KEY_MIME, "video/hevc");
        f.setByteBuffer("csd-0", ByteBuffer.wrap(sets.toByteArray()));
        final Bits s = new Bits(first, 16);
        s.u(4);
        final int layers = s.u(3);
        s.u(1);
        s.skip(96);
        int more = 0;
        for (int i = 0; i < layers; i++) more = more << 2 | s.u(2);
        if (layers > 0) s.skip(2 * (8 - layers));
        for (int i = layers - 1; i >= 0; i--) { if ((more >> 2 * i & 2) != 0) s.skip(88); if ((more >> 2 * i & 1) != 0) s.skip(8); }
        s.ue();
        final int chroma = s.ue();
        if (chroma == 3) s.u(1);
        int w = s.ue(), h = s.ue();
        if (s.u(1) == 1) {
            final int l = s.ue(), r = s.ue(), t = s.ue(), o = s.ue();
            w -= (l + r) * (chroma == 1 || chroma == 2 ? 2 : 1);
            h -= (t + o) * (chroma == 1 ? 2 : 1);
        }
        return size(f, w, h);
    }
    private static boolean size(MediaFormat f, int w, int h) {
        if (w < 16 || h < 16 || w > 16384 || h > 16384) return false;
        f.setInteger(MediaFormat.KEY_WIDTH, w);
        f.setInteger(MediaFormat.KEY_HEIGHT, h);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(65536, w * h * 3 / 4));
        return true;
    }
    /** Where the unit after the next start code begins; -1 for none. */
    private static int next(byte[] b, int from) {
        for (int i = from; i + 3 < b.length; i++) if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) return i + 3;
        return -1;
    }
    /** (The zeros after a unit are the next one's.) */
    private static int bare(byte[] b, int at, int n) { while (n > 0 && b[at + n - 1] == 0) n--; return n; }
    /** A unit without the bytes put in so that no start code is in it. */
    private static byte[] plain(byte[] b, int at, int n) {
        final byte[] o = new byte[n];
        int k = 0;
        for (int i = 0; i < n; i++) if (!(i >= 2 && b[at + i] == 3 && b[at + i - 1] == 0 && b[at + i - 2] == 0)) o[k++] = b[at + i];
        return java.util.Arrays.copyOf(o, k);
    }
    /** Whether an H.264 slice, whose head begins there, is one of a picture whole in itself (I). */
    static boolean whole(byte[] b, int at) { final Bits s = new Bits(java.util.Arrays.copyOfRange(b, at, Math.min(b.length, at + 16)), 0); s.ue(); final int kind = s.ue(); return kind % 5 == 2 || kind % 5 == 4; }
    private static final class Bits {
        private final byte[] mB;
        private int mAt;
        Bits(byte[] b, int at) { mB = b; mAt = at; }
        int u(int n) { int v = 0; while (n-- > 0) { v = v << 1 | (mAt >> 3 < mB.length ? mB[mAt >> 3] >> 7 - (mAt & 7) & 1 : 0); mAt++; } return v; }
        void skip(int n) { mAt += n; }
        int ue() { int n = 0; while (n < 32 && mAt >> 3 < mB.length && u(1) == 0) n++; return n == 0 || n >= 32 ? 0 : (1 << n) - 1 + u(n); }
        int se() { final int v = ue(); return (v & 1) != 0 ? v + 1 >> 1 : -(v >> 1); }
    }
    private static final int[] RATES = { 96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350 };
    static int rate(int i) { return i < RATES.length ? RATES[i] : 0; }
    /** AAC's configuration: what it is, how many samples a second, how many channels. */
    static void aac(byte[] b, MediaFormat f) {
        final int[] at = { 0 };
        int kind = kind(b, at), rate = rate(b, at), channels = bits(b, at, 4);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, kind);
        /* (SBR said outright: the sound that comes out has the second rate; and PS makes two channels of one.) */
        if (kind == 5 || kind == 29) { rate = rate(b, at); if (kind == 29 && channels == 1) channels = 2; }
        if (rate > 0) f.setInteger(MediaFormat.KEY_SAMPLE_RATE, rate);
        if (channels > 0) f.setInteger(MediaFormat.KEY_CHANNEL_COUNT, channels == 7 ? 8 : channels);
    }
    private static int bits(byte[] b, int[] at, int n) { int v = 0; while (n-- > 0) { v = v << 1 | (at[0] >> 3 < b.length ? b[at[0] >> 3] >> 7 - (at[0] & 7) & 1 : 0); at[0]++; } return v; }
    private static int kind(byte[] b, int[] at) { final int k = bits(b, at, 5); return k == 31 ? 32 + bits(b, at, 6) : k; }
    private static int rate(byte[] b, int[] at) { final int i = bits(b, at, 4); return i == 15 ? bits(b, at, 24) : rate(i); }
    /** An AAC configuration made for a stream that has none: its kind, rate and channels. */
    static byte[] aac(int kind, int rateIndex, int channels) { final int v = kind << 11 | rateIndex << 7 | channels << 3; return new byte[] { (byte) (v >> 8), (byte) v }; }
    /** Opus' head as csd-0, and as csd-1 and csd-2 how much is left out at the beginning and is to be heard before a place that is gone to, in nanoseconds. */
    static void opus(byte[] head, Container.Track t) {
        t.csd(0, head);
        final int skip = head[10] & 0xFF | (head[11] & 0xFF) << 8;
        t.csd(1, ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(skip * 1000000000L / 48000).array());
        t.csd(2, ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(80000000L).array());
        t.format.setInteger(MediaFormat.KEY_SAMPLE_RATE, 48000);
        t.format.setInteger(MediaFormat.KEY_CHANNEL_COUNT, head[9] & 0xFF);
    }
    /** How long an Opus packet lasts, in 48000ths of a second. */
    static int opusLasts(int toc, int second) {
        final int c = toc >> 3, frame = c < 12 ? 480 << (c & 3) : c < 16 ? 480 << (c & 1) : 120 << (c & 3), n = (toc & 3) == 0 ? 1 : (toc & 3) < 3 ? 2 : second & 63;
        return (c < 12 && (c & 3) == 3 ? 2880 : frame) * n;
    }
    /** ISO's numbers for the colours as MediaFormat's. */
    static void colours(MediaFormat f, int primaries, int transfer, int full) {
        final int standard = primaries == 1 ? 1 : primaries == 5 ? 2 : primaries == 6 || primaries == 7 ? 4 : primaries == 9 ? 6 : 0;
        final int how = transfer == 1 || transfer == 6 || transfer == 14 || transfer == 15 ? 3 : transfer == 16 ? 6 : transfer == 18 ? 7 : transfer == 8 ? 1 : 0;
        if (standard != 0) f.setInteger("color-standard", standard);
        if (how != 0) f.setInteger("color-transfer", how);
        if (standard != 0 || how != 0) f.setInteger("color-range", full != 0 ? 1 : 2);
    }
}

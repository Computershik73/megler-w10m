// Added by the overlay: FLAC's frames made sound: the channels' predictions and what is left of them, put together again.
package megler.media;

import java.io.IOException;

public final class FlacFrames {
    private final int mRate, mChannels, mBits, mMost;
    private byte[] mIn;
    private int mFrom, mAt, mEnd;
    private final int[][] mOut;
    /** The stream's head, with or without "fLaC" and its block's own head before it. */
    public FlacFrames(byte[] head) throws IOException {
        int at = head.length >= 42 && head[0] == 'f' && head[1] == 'L' ? 8 : 0;
        if (head.length < at + 34) throw new IOException("a FLAC stream without its head");
        mMost = u8(head, at + 2) << 8 | u8(head, at + 3);
        mRate = u8(head, at + 10) << 12 | u8(head, at + 11) << 4 | u8(head, at + 12) >> 4;
        mChannels = (u8(head, at + 12) >> 1 & 7) + 1;
        mBits = ((u8(head, at + 12) & 1) << 4 | u8(head, at + 13) >> 4) + 1;
        mOut = new int[mChannels][Math.max(16, mMost)];
    }
    private static int u8(byte[] b, int i) { return b[i] & 0xFF; }
    public int rate() { return mRate; }
    public int channels() { return mChannels; }
    public int depth() { return mBits; }
    /** How many bytes the frame last read has, its sum behind it too. */
    public int lasted() { return ((mAt - mFrom) * 8 - mHas + 7) / 8 + 2; }

    // ---- its bits
    private long mHeld;
    private int mHas;
    private void fill() { while (mHas <= 56) { mHeld |= (long) (mAt < mEnd ? mIn[mAt] & 0xFF : 0) << 56 - mHas; mAt++; mHas += 8; } }
    private int bits(int n) {
        if (n == 0) return 0;
        if (mHas < n) fill();
        final int v = (int) (mHeld >>> 64 - n);
        mHeld <<= n;
        mHas -= n;
        return v;
    }
    private int signed(int n) { return n == 0 ? 0 : bits(n) << 32 - n >> 32 - n; }
    private int zeros() throws IOException {
        int n = 0;
        for (;;) {
            if (mHas < 32) fill();
            final int z = Long.numberOfLeadingZeros(mHeld);
            if (z < mHas) { n += z; mHeld <<= z; mHeld <<= 1; mHas -= z + 1; return n; }
            n += mHas;
            mHeld = 0;
            mHas = 0;
            if (mAt > mEnd + 8) throw new IOException("a frame that breaks off");
        }
    }

    /** A frame's sound, its channels side by side, as 16-bit numbers or numbers with a point; null for what is no frame. */
    public byte[] frame(byte[] b, int off, int size, boolean point) throws IOException {
        mIn = b;
        mFrom = mAt = off;
        mEnd = off + size;
        mHeld = 0;
        mHas = 0;
        if (size < 6 || bits(15) != 0x7FFC) return null;
        bits(1);
        final int block = bits(4), rate = bits(4), how = bits(4), depth = bits(3);
        bits(1);
        /* (Its number, written as UTF-8 is.) */
        int first = bits(8);
        for (int m = 0x40; (first & 0x80) != 0 && (first & m) != 0; m >>= 1) bits(8);
        final int n = block == 1 ? 192 : block < 6 ? 576 << block - 2 : block == 6 ? bits(8) + 1 : block == 7 ? bits(16) + 1 : 256 << block - 8;
        if (rate == 12) bits(8); else if (rate > 12) bits(16);
        bits(8);
        final int[] depths = { mBits, 8, 12, mBits, 16, 20, 24, 32 };
        final int of = depths[depth], channels = how < 8 ? how + 1 : 2;
        if (channels > mChannels || of == 32 && how >= 8) return null;
        for (int c = 0; c < channels; c++) {
            if (mOut[c].length < n) mOut[c] = new int[n];
            channel(mOut[c], n, of + (how == 8 && c == 1 || how == 9 && c == 0 || how == 10 && c == 1 ? 1 : 0));
        }
        final int[] x = mOut[0];
        if (how >= 8) {
            final int[] y = mOut[1];
            if (how == 8) for (int i = 0; i < n; i++) y[i] = x[i] - y[i];
            else if (how == 9) for (int i = 0; i < n; i++) x[i] += y[i];
            else for (int i = 0; i < n; i++) { final int side = y[i], mid = x[i] << 1 | side & 1; x[i] = mid + side >> 1; y[i] = mid - side >> 1; }
        }
        final byte[] o = new byte[n * channels * (point ? 4 : 2)];
        for (int c = 0; c < channels; c++) {
            final int[] s = mOut[c];
            if (!point) {
                final int up = 16 - of, step = 2 * channels;
                for (int i = 0, w = 2 * c; i < n; i++, w += step) { final int v = up >= 0 ? s[i] << up : s[i] >> -up; o[w] = (byte) v; o[w + 1] = (byte) (v >> 8); }
            } else {
                final float by = 1f / (1L << of - 1);
                for (int i = 0, w = 4 * c; i < n; i++, w += 4 * channels) { final int v = Float.floatToRawIntBits(s[i] * by); o[w] = (byte) v; o[w + 1] = (byte) (v >> 8); o[w + 2] = (byte) (v >> 16); o[w + 3] = (byte) (v >> 24); }
            }
        }
        return o;
    }
    private void channel(int[] s, int n, int bits) throws IOException {
        bits(1);
        final int kind = bits(6);
        int wasted = 0;
        if (bits(1) != 0) { wasted = zeros() + 1; bits -= wasted; }
        if (bits <= 0) throw new IOException("a channel of no bits");
        if (kind == 0) { final int v = signed(bits); for (int i = 0; i < n; i++) s[i] = v; }
        else if (kind == 1) for (int i = 0; i < n; i++) s[i] = signed(bits);
        else if (kind >= 8 && kind <= 12) {
            final int order = kind - 8;
            for (int i = 0; i < order; i++) s[i] = signed(bits);
            rest(s, n, order);
            switch (order) {
            case 1: for (int i = 1; i < n; i++) s[i] += s[i - 1]; break;
            case 2: for (int i = 2; i < n; i++) s[i] += 2 * s[i - 1] - s[i - 2]; break;
            case 3: for (int i = 3; i < n; i++) s[i] += 3 * (s[i - 1] - s[i - 2]) + s[i - 3]; break;
            case 4: for (int i = 4; i < n; i++) s[i] += 4 * (s[i - 1] + s[i - 3]) - 6 * s[i - 2] - s[i - 4]; break;
            }
        } else if (kind >= 32) {
            final int order = kind - 31;
            for (int i = 0; i < order; i++) s[i] = signed(bits);
            final int fine = bits(4) + 1, shift = signed(5);
            if (fine == 16 || shift < 0) throw new IOException("a prediction that is not allowed");
            final int[] by = new int[order];
            for (int i = 0; i < order; i++) by[i] = signed(fine);
            rest(s, n, order);
            /* (In 32 bits where the sum cannot be more.) */
            if (bits + fine + 32 - Integer.numberOfLeadingZeros(order) <= 32) for (int i = order; i < n; i++) { int sum = 0; for (int k = 0; k < order; k++) sum += by[k] * s[i - 1 - k]; s[i] += sum >> shift; }
            else for (int i = order; i < n; i++) { long sum = 0; for (int k = 0; k < order; k++) sum += (long) by[k] * s[i - 1 - k]; s[i] += (int) (sum >> shift); }
        } else throw new IOException("a channel of kind " + kind);
        if (wasted > 0) for (int i = 0; i < n; i++) s[i] <<= wasted;
    }
    /* What the prediction leaves, in Rice's code, part after part. */
    private void rest(int[] s, int n, int order) throws IOException {
        final int wide = bits(2) == 0 ? 4 : 5, parts = bits(4), each = n >> parts, whole = (1 << wide) - 1;
        for (int p = 0, i = order; p < 1 << parts; p++) {
            final int end = (p + 1) * each, k = bits(wide);
            if (k == whole) { final int plain = bits(5); for (; i < end; i++) s[i] = signed(plain); continue; }
            for (; i < end; i++) { final int v = zeros() << k | bits(k); s[i] = v >>> 1 ^ -(v & 1); }
        }
    }
}

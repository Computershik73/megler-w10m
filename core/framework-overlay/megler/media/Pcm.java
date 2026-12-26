// Added by the overlay: sound that is not packed, made what Android's extractors give out: whole numbers of 16 bits up to 16, numbers with a point
// above, the lowest byte first.
package megler.media;

import android.media.MediaFormat;

final class Pcm {
    /** How many bytes a value has as it lies in the file. */
    final int bytes;
    private final int mBits;
    private final boolean mPoint, mHighFirst;
    Pcm(int bits, boolean point, boolean highFirst) { mBits = bits; bytes = (bits + 7) / 8; mPoint = point; mHighFirst = highFirst; }
    boolean known() { return mPoint ? mBits == 32 || mBits == 64 : mBits >= 8 && mBits <= 32; }
    boolean wide() { return mPoint || mBits > 16; }
    /** How large n bytes of the file become. */
    int size(int n) { return n / bytes * (wide() ? 4 : 2); }
    void said(MediaFormat f) { f.setInteger("pcm-encoding", wide() ? 4 : 2); f.setInteger("bits-per-sample", mBits); }
    byte[] made(byte[] b) {
        if (!wide() && bytes == 2 && !mHighFirst || mPoint && mBits == 32 && !mHighFirst) return b;
        final byte[] o = new byte[size(b.length)];
        for (int i = 0, w = 0; i + bytes <= b.length; i += bytes) {
            long v = 0;
            for (int k = 0; k < bytes; k++) v |= (b[mHighFirst ? i + bytes - 1 - k : i + k] & 0xFFL) << 8 * k;
            if (!wide()) {
                /* (Eight bits are from 0 up, their middle at 128.) */
                final int s = bytes == 1 ? (int) v - 128 << 8 : (int) v;
                o[w++] = (byte) s;
                o[w++] = (byte) (s >> 8);
                continue;
            }
            final float f = !mPoint ? (float) ((int) (v << 32 - 8 * bytes) / 2147483648.0) : mBits == 32 ? Float.intBitsToFloat((int) v) : (float) Double.longBitsToDouble(v);
            final int s = Float.floatToRawIntBits(f);
            o[w++] = (byte) s;
            o[w++] = (byte) (s >> 8);
            o[w++] = (byte) (s >> 16);
            o[w++] = (byte) (s >> 24);
        }
        return o;
    }
    /** The telephone's sound, A-law and µ-law, as whole numbers of 16 bits. */
    static byte[] telephone(byte[] b, int n, boolean a) {
        final byte[] o = new byte[2 * n];
        for (int i = 0; i < n; i++) {
            final int c = b[i] ^ (a ? 0x55 : 0xFF), high = c >> 4 & 7, low = c & 15;
            int v = a ? high == 0 ? low << 4 | 8 : (low << 4 | 0x108) << high - 1 : ((low << 3) + 0x84 << high) - 0x84;
            if (a ? (c & 0x80) == 0 : (c & 0x80) != 0) v = -v;
            o[2 * i] = (byte) v;
            o[2 * i + 1] = (byte) (v >> 8);
        }
        return o;
    }
}

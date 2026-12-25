// Added by the overlay: the sounds MediaCodec decodes in Java, as every phone does whatever its chips are: what is plain already, the telephone's
// A-law and µ-law, FLAC.
package megler.media;

import android.media.MediaFormat;
import java.io.IOException;
import java.nio.ByteBuffer;

public final class Sounds {
    public static final String[] KINDS = { "audio/raw", "audio/g711-alaw", "audio/g711-mlaw", "audio/flac" };
    private final int mKind;
    private FlacFrames mFlac;
    private int mPlain = 2;
    public int rate, channels;
    public Sounds(String mime) { mKind = kind(mime); }
    private static int kind(String mime) { for (int i = 0; i < KINDS.length; i++) if (KINDS[i].equalsIgnoreCase(mime)) return i; return -1; }
    public static boolean are(String mime) { return kind(mime) >= 0; }
    /** AudioFormat's number for what comes out: 16 bits, or numbers with a point where they are asked for. */
    public int encoding() { return mPlain; }
    public void configure(MediaFormat f) throws IOException {
        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE, 44100);
        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 2);
        final int asked = f.getInteger("pcm-encoding", 2);
        mPlain = mKind == 0 || mKind == 3 && asked == 4 ? asked : 2;
        final ByteBuffer b = f.getByteBuffer("csd-0");
        if (mKind == 3 && b != null) { final ByteBuffer d = b.duplicate(); d.position(0); final byte[] h = new byte[d.remaining()]; d.get(h); head(h, h.length); }
    }
    private void head(byte[] b, int n) throws IOException { mFlac = new FlacFrames(b.length == n ? b : java.util.Arrays.copyOf(b, n)); rate = mFlac.rate(); channels = mFlac.channels(); }
    /** A sample's sound; null for what has none. */
    public byte[] decode(byte[] b, int n, boolean config) throws IOException {
        if (n <= 0) return null;
        if (config) { if (mKind == 3) head(b, n); return null; }
        switch (mKind) {
        case 0: return b.length == n ? b : java.util.Arrays.copyOf(b, n);
        case 1: case 2: return Pcm.telephone(b, n, mKind == 1);
        default:
            /* (A stream may say its head in the first sample.) */
            if (n >= 42 && b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') { head(b, n); return null; }
            return mFlac != null ? mFlac.frame(b, 0, n, mPlain == 4) : null;
        }
    }
}

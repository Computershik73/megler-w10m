package megler.media;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;

/**
 * Pictures made into H.264 or H.265 (megler.MediaCodecNative.pictureEncoderOpen, the shell's: Media Foundation's encoders on a phone), a unit for each picture and in their order,
 * for MediaCodec's encoders and MediaRecorder. One thread at a time.
 */
public final class PictureEncoder {
    /** How an app's buffer has a picture's colours behind its luma. */
    public static final int UV = 0, VU = 1, APART = 2;

    /** Is given each unit, with its picture's time; `key`: it stands alone. */
    public interface Taker { void unit(byte[] data, long timeUs, boolean key) throws IOException; }

    public final String mime;
    public final int width, height, rate;
    /** One picture in so many stands alone at least; 0: the first alone, and those asked for. */
    public final int keyEvery;
    private final boolean mSetsInFront;
    private int mBits;
    private long mNative;
    private final long[] mAbout = new long[2];
    private boolean mKey;

    /** out = { the largest picture's longer side, the shorter, pictures a second, 1 for the graphics chip's }; false where there is no encoder of `mime`. */
    public static boolean limits(String mime, int[] out) { return megler.MediaCodecNative.pictureEncoderLimits(mime, out); }

    /** `setsInFront`: each unit that stands alone has the stream's parameter sets in front, for a stream that is joined midway. */
    public PictureEncoder(String mime, int width, int height, int rate, int bits, int keyEvery, boolean setsInFront) throws IOException {
        this.mime = mime;
        this.width = width;
        this.height = height;
        this.rate = Math.max(1, rate);
        this.keyEvery = Math.max(0, keyEvery);
        mBits = bits;
        mSetsInFront = setsInFront;
        open();
    }

    private void open() throws IOException {
        mNative = megler.MediaCodecNative.pictureEncoderOpen(mime, width, height, rate, mBits, keyEvery);
        if (mNative == 0) throw new IOException("no encoder of " + mime + " for " + width + "x" + height);
    }

    /** The next picture is to stand alone. */
    public void key() { mKey = true; }

    /** So many bits a second from the next picture on. */
    public void bits(int bits) {
        if (bits <= 0) return;
        mBits = bits;
        if (mNative != 0) megler.MediaCodecNative.pictureEncoderBits(mNative, bits);
    }

    /** A picture from an app's buffer: luma in `rows` rows of `stride` bytes, then the colours as `order` says. */
    public void put(byte[] data, int order, int stride, int rows, long timeUs, Taker to) throws IOException {
        if (mNative == 0) throw new IOException("the encoder has been closed");
        final boolean ok = megler.MediaCodecNative.pictureEncoderPlanes(mNative, data, order, stride, rows, timeUs, mKey);
        mKey = false;
        if (!ok) throw new IOException("the picture at " + timeUs + " us was not taken (" + data.length + " bytes)");
        units(to);
    }

    /** A picture that was drawn on the encoder's surface: ReaderTexture.take's. */
    public void put(long image, long timeUs, Taker to) throws IOException {
        if (mNative == 0) throw new IOException("the encoder has been closed");
        final boolean ok = megler.MediaCodecNative.pictureEncoderImage(mNative, image, timeUs, mKey);
        mKey = false;
        if (!ok) throw new IOException("the picture at " + timeUs + " us was not taken");
        units(to);
    }

    /** The end: what the encoder holds back. */
    public void end(Taker to) throws IOException {
        if (mNative == 0) return;
        megler.MediaCodecNative.pictureEncoderEnd(mNative);
        units(to);
    }

    private void units(Taker to) throws IOException {
        for (byte[] unit; (unit = megler.MediaCodecNative.pictureEncoderUnit(mNative, mAbout, mSetsInFront)) != null;) to.unit(unit, mAbout[0], mAbout[1] != 0);
    }

    /** The stream's parameter sets as they stand, each behind its mark, once the first unit has come out. */
    public byte[] sets() { return mNative != 0 ? megler.MediaCodecNative.pictureEncoderSets(mNative) : null; }

    /** And as an output format has them: H.264's sequence parameter set (csd-0) and picture parameter set (csd-1), H.265's all three in one. */
    public ByteBuffer[] csd() {
        final byte[] all = sets();
        if (all == null) return new ByteBuffer[0];
        if (!"video/avc".equalsIgnoreCase(mime)) return new ByteBuffer[] { ByteBuffer.wrap(all) };
        final ArrayList<ByteBuffer> parts = new ArrayList<>();
        int from = 0;
        for (int i = 4; i <= all.length; i++) {
            if (i < all.length && !(i + 4 <= all.length && all[i] == 0 && all[i + 1] == 0 && all[i + 2] == 0 && all[i + 3] == 1)) continue;
            parts.add(ByteBuffer.wrap(java.util.Arrays.copyOfRange(all, from, i)));
            from = i;
            i += 3;
        }
        return parts.toArray(new ByteBuffer[0]);
    }

    /** Begun anew: what was put in and is not out yet is dropped (MediaCodec.flush). */
    public void flush() throws IOException {
        close();
        mKey = false;
        open();
    }

    public void close() {
        final long n = mNative;
        mNative = 0;
        if (n != 0) megler.MediaCodecNative.pictureEncoderClose(n);
    }
}

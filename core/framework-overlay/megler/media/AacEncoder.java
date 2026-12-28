package megler.media;

import java.io.IOException;

/**
 * Sound made into AAC LC (megler.MediaCodecNative.encoderOpen, the core's), an access unit for each 1024 samples a channel, with the time of its first
 * sample: what MediaCodec's encoder and MediaRecorder stand on. One thread at a time.
 */
public final class AacEncoder {
    /** The samples a channel in a unit, and how many of them late the sound comes out of a decoder. */
    public static final int FRAMES = 1024, DELAY = 1600;
    /** The rates AAC has. */
    public static final int[] RATES = { 8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000, 64000, 88200, 96000 };

    /** Is given each unit, `size` bytes of `data`, which are its own until it returns. */
    public interface Taker { void unit(byte[] data, int size, long timeUs) throws IOException; }

    public final int rate, channels, bits;
    private long mNative;
    private final byte[] mConfig = new byte[2], mPart, mOut = new byte[1536];
    private int mHas;                   /* of the unit that is being filled: bytes */
    private long mStart;                /* and the time of its first sample */
    private long mIn, mUnits;           /* samples a channel given in all, and units made of them */

    /** `bits` a second, about; 0 for what suits the rate (some 64000 a channel at 44100 Hz). */
    public AacEncoder(int rate, int channels, int bits) throws IOException {
        this.rate = rate;
        this.channels = channels;
        this.bits = bits > 0 ? bits : (int) Math.min(64000L, rate * 3L / 2) * channels;
        mPart = new byte[FRAMES * 2 * Math.max(1, channels)];
        mNative = megler.MediaCodecNative.encoderOpen(rate, channels, this.bits, mConfig);
        if (mNative == 0) throw new IOException("AAC is not made here of " + channels + " channels at " + rate + " Hz");
    }

    /** The stream's AudioSpecificConfig: csd-0. */
    public byte[] config() { return mConfig.clone(); }

    /** 16-bit samples, a sample of each channel in turn, in the processor's order, the first of them at `timeUs`. */
    public void put(byte[] pcm, int offset, int size, long timeUs, Taker to) throws IOException {
        final int each = 2 * channels;
        size -= size % each;
        for (int at = 0; at < size;) {
            if (mHas == 0) mStart = timeUs + at / each * 1000000L / rate;
            final int n = Math.min(size - at, mPart.length - mHas);
            System.arraycopy(pcm, offset + at, mPart, mHas, n);
            mHas += n;
            at += n;
            if (mHas == mPart.length) unit(to);
        }
        mIn += size / each;
    }

    /** The end: what is left of the sound, and silence after it, until a decoder has given out all that was put in. */
    public void end(Taker to) throws IOException {
        if (mIn == 0) return;
        final long all = (mIn + DELAY + FRAMES - 1) / FRAMES;
        while (mUnits < all) {
            java.util.Arrays.fill(mPart, mHas, mPart.length, (byte) 0);
            unit(to);
        }
    }

    private void unit(Taker to) throws IOException {
        if (mNative == 0) throw new IOException("the encoder has been closed");
        final int n = megler.MediaCodecNative.encoderUnit(mNative, mPart, 0, mOut);
        if (n <= 0) throw new IOException("the encoder failed at " + mStart + " us");
        final long time = mStart;
        mHas = 0;
        mUnits++;
        mStart += FRAMES * 1000000L / rate;
        to.unit(mOut, n, time);
    }

    /** Begun anew: what was put in and is not out yet is dropped (MediaCodec.flush). */
    public void flush() throws IOException {
        close();
        mHas = 0;
        mIn = mUnits = 0;
        mNative = megler.MediaCodecNative.encoderOpen(rate, channels, bits, mConfig);
        if (mNative == 0) throw new IOException("the encoder found no memory");
    }

    public void close() {
        final long n = mNative;
        mNative = 0;
        if (n != 0) megler.MediaCodecNative.encoderClose(n);
    }
}

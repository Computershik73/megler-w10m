package megler;

/** Decoders behind android.media.MediaCodec (core/src/drivers/mg_java_media.c): the phone's decoders, for H.264/HEVC and AAC/MP3. */
public final class MediaCodecNative {
    private MediaCodecNative() {}
    public static native boolean supported(String mime);
    /** How large and how fast a picture decoder's pictures may be on this device: out = { longer side, shorter side, frames a second at that size, 1 on the graphics processor }. */
    public static native void limits(String mime, int[] out);
    public static native long create(String mime);
    public static native boolean configure(long h, int width, int height, int rate, int channels, byte[] csd0, byte[] csd1, byte[] csd2);
    /** AAC's DRC keys from the format, before configure (Integer.MIN_VALUE for one it has not): aac-target-ref-level, aac-encoded-target-level, aac-drc-cut-level, aac-drc-boost-level, aac-drc-heavy-compression, aac-drc-effect-type. */
    public static native void setDrc(long h, int targetRefLevel, int encodedTargetLevel, int cut, int boost, int heavy, int effect);
    public static native int decode(long h, byte[] data, int len, long ptsUs, int flags);
    /** The next decoded frame in display order, 0 when none; info = { ptsUs, width, height }. */
    public static native long nextFrame(long h, long[] info);
    /** The next decoded 16-bit PCM, null when none; info = { ptsUs, sampleRate, channels }. */
    public static native byte[] nextPcm(long h, long[] info);
    public static native boolean renderFrame(long frame, android.graphics.Bitmap dst);
    /** A frame decoded on the graphics processor made the newest of a TextureView's texture there (SurfaceTexture.meglerGpuId): 1, for the view to draw; 2, shown already under the views; 0: renderFrame instead. */
    public static native int showFrame(long frame, int texture);
    /** A frame as luma, `rows` rows of `stride` bytes, then U and V in turn, half as many: into a direct buffer. False when it cannot be read. */
    public static native boolean yuvFrame(long frame, java.nio.ByteBuffer dst, int stride, int rows);
    public static native void freeFrame(long frame);
    public static native void flush(long h);
    public static native void destroy(long h);
    public static native int size(long h);
    /** An encoder of AAC LC for 16-bit sound (core/src/aacenc/mg_aacenc.h): 0 where there is none for that rate and those channels; `asc` gets its AudioSpecificConfig, two bytes. */
    public static native long encoderOpen(int rate, int channels, int bits, byte[] asc);
    /** The access unit of the next 1024 samples a channel, in the processor's order, into `out` (1536 bytes at least): how many bytes, 0 when it failed. */
    public static native int encoderUnit(long h, byte[] pcm, int offset, byte[] out);
    public static native void encoderClose(long h);
    // Encoders of pictures (core/src/drivers/mg_java_encode.c, over the shell's), H.264 and H.265 by their MIME types; megler.media.PictureEncoder is what uses them.
    /** Whether there is one, and out = { its largest picture's longer side, the shorter, pictures a second, 1 for the graphics chip's }. */
    public static native boolean pictureEncoderLimits(String mime, int[] out);
    /** One for pictures of width x height (both even), `rate` and `bits` a second, one in `keyEvery` at least standing alone (0: the first, and those asked for); 0 where there is none for that. */
    public static native long pictureEncoderOpen(String mime, int width, int height, int rate, int bits, int keyEvery);
    /** A picture of its size: luma in `rows` rows of `stride` bytes, then the colours by `order`: 0 U and V in turn, 1 V and U in turn, 2 U's rows and then V's. False when it failed. */
    public static native boolean pictureEncoderPlanes(long h, byte[] data, int order, int stride, int rows, long timeUs, boolean key);
    /** A picture drawn on its surface (megler.media.ReaderTexture.take's), of any size. */
    public static native boolean pictureEncoderImage(long h, long image, long timeUs, boolean key);
    /** No more pictures: what it holds back comes out. */
    public static native void pictureEncoderEnd(long h);
    /** The next unit, null when none is ready; about = { its time, 1 where it stands alone }. `sets`: one that stands alone has the stream's parameter sets in front. */
    public static native byte[] pictureEncoderUnit(long h, long[] about, boolean sets);
    /** The stream's parameter sets, each behind its mark (00 00 00 01), once its first unit has come out; null before. */
    public static native byte[] pictureEncoderSets(long h);
    public static native void pictureEncoderBits(long h, int bits);
    public static native void pictureEncoderClose(long h);
}

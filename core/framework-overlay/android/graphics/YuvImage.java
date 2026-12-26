// Overlay of core/framework/gen-src/android/graphics/YuvImage.java (tools/build-framework.sh): the generated class, whose
// getters answered nothing and whose compressToJpeg wrote nothing and said false. It differs in being Android's: an NV21 or
// YUY2 picture kept as it was given, its getters, and compressToJpeg -- the part of it the rectangle names, its left and top
// made even as Android's YuvToJpegEncoder makes them, turned into colours (JFIF's full-range BT.601, the YCbCr that
// Android's encoder hands libjpeg as it is) and written by Bitmap.compress as a JPEG of that quality.
//
// Why. Rostelecom's sign-in by face (ru.rostel) makes a JPEG of each camera frame (a YuvImage of the frame's NV21) and
// decodes it: nothing came, the bitmap was null, and its main thread ended on Bitmap.getWidth() (report #234). Camera
// apps, barcode and document scanners do the same with the frames of the old Camera API.
//
// Android 14's compressToJpegR (Ultra HDR, a second picture of gain) stays false, as on a phone without it.
package android.graphics;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class YuvImage {
    private final byte[] mData;
    private final int mFormat, mWidth, mHeight;
    private final int[] mStrides;
    private final ColorSpace mColorSpace;

    public YuvImage(byte[] yuv, int format, int width, int height, int[] strides) {
        this(yuv, format, width, height, strides, ColorSpace.get(ColorSpace.Named.SRGB));
    }
    public YuvImage(byte[] yuv, int format, int width, int height, int[] strides, ColorSpace colorSpace) {
        // (As Android's: NV21 and YUY2 only; Android 14 adds P010 and YUV_420_888 for compressToJpegR alone.)
        if (format != ImageFormat.NV21 && format != ImageFormat.YUY2)
            throw new IllegalArgumentException("only supports the following ImageFormat:NV21 and YUY2");
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("width and height must large than 0");
        if (yuv == null) throw new IllegalArgumentException("yuv cannot be null");
        if (colorSpace == null) throw new IllegalArgumentException("ColorSpace cannot be null");
        mStrides = strides == null ? (format == ImageFormat.NV21 ? new int[] { width, width } : new int[] { width * 2 }) : strides;
        mData = yuv;
        mFormat = format;
        mWidth = width;
        mHeight = height;
        mColorSpace = colorSpace;
    }

    public boolean compressToJpeg(Rect rectangle, int quality, java.io.OutputStream stream) {
        Rect whole = new Rect(0, 0, mWidth, mHeight);
        if (rectangle == null || !whole.contains(rectangle)) throw new IllegalArgumentException("rectangle is not inside the image");
        if (quality < 0 || quality > 100) throw new IllegalArgumentException("quality must be 0..100");
        if (stream == null) throw new IllegalArgumentException("stream cannot be null");
        // (YuvImage.adjustRectangle, on the caller's rectangle as Android's: the left and width even -- what the chroma's 2x1
        // or 2x2 blocks need -- and for NV21 the top and height too.)
        int w = rectangle.width() & ~1, h = mFormat == ImageFormat.NV21 ? rectangle.height() & ~1 : rectangle.height();
        rectangle.left &= ~1;
        if (mFormat == ImageFormat.NV21) rectangle.top &= ~1;
        rectangle.right = rectangle.left + w;
        rectangle.bottom = rectangle.top + h;
        int left = rectangle.left, top = rectangle.top;
        if (w <= 0 || h <= 0) return false;
        int[] px = new int[w * h];
        try {
            if (mFormat == ImageFormat.NV21) nv21(px, left, top, w, h);
            else yuy2(px, left, top, w, h);
        } catch (ArrayIndexOutOfBoundsException e) {
            return false;               /* (fewer bytes than the strides and size say: Android's encoder fails too) */
        }
        Bitmap b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        try {
            return b.compress(Bitmap.CompressFormat.JPEG, quality, stream);
        } finally {
            b.recycle();
        }
    }

    /* NV21: the luma plane, then the chroma's rows at half height, V and U by turns at half width. */
    private void nv21(int[] px, int left, int top, int w, int h) {
        int ys = mStrides[0], cs = mStrides.length > 1 ? mStrides[1] : mStrides[0], cbase = ys * mHeight;
        for (int y = 0; y < h; y++) {
            int row = (top + y) * ys, crow = cbase + ((top + y) >> 1) * cs;
            for (int x = 0; x < w; x++) {
                int c = crow + ((left + x) & ~1);
                px[y * w + x] = rgb(mData[row + left + x] & 0xff, mData[c + 1] & 0xff, mData[c] & 0xff);
            }
        }
    }

    /* YUY2: Y0 U Y1 V for each two pixels of a row. */
    private void yuy2(int[] px, int left, int top, int w, int h) {
        int s = mStrides[0];
        for (int y = 0; y < h; y++) {
            int row = (top + y) * s;
            for (int x = 0; x < w; x++) {
                int pair = row + ((left + x) >> 1) * 4;
                px[y * w + x] = rgb(mData[pair + ((left + x) & 1) * 2] & 0xff, mData[pair + 1] & 0xff, mData[pair + 3] & 0xff);
            }
        }
    }

    /* JFIF's YCbCr to RGB (full range, BT.601), rounded and held to 0..255. */
    private static int rgb(int luma, int cb, int cr) {
        float u = cb - 128, v = cr - 128;
        int r = clamp(luma + 1.402f * v), g = clamp(luma - 0.344136f * u - 0.714136f * v), b = clamp(luma + 1.772f * u);
        return 0xff000000 | r << 16 | g << 8 | b;
    }
    private static int clamp(float f) { int i = Math.round(f); return i < 0 ? 0 : i > 255 ? 255 : i; }

    public boolean compressToJpegR(YuvImage sdr, int quality, java.io.OutputStream stream) { return false; }
    public boolean compressToJpegR(YuvImage sdr, int quality, java.io.OutputStream stream, byte[] exif) { return false; }
    public ColorSpace getColorSpace() { return mColorSpace; }
    public int getHeight() { return mHeight; }
    public int[] getStrides() { return mStrides; }
    public int getWidth() { return mWidth; }
    public byte[] getYuvData() { return mData; }
    public int getYuvFormat() { return mFormat; }
}

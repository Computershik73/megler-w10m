// Overlay of core/framework/gen-src/android/graphics/BitmapRegionDecoder.java (tools/build-framework.sh), which is generated from
// Android's signatures: every picture was 0 by 0, and every part of it null.
// What it is for: a picture too large to be held whole -- a map, a comic's long page, a photograph looked at closely -- is shown
// in pieces, each decoded by itself at the size it is seen in (SubsamplingScaleImageView, androidx's and Glide's zooming views,
// the gallery's). megler.Gfx.bmDecodePart has the piece made: only that is ever in memory, where the picture's decoder reads
// parts (WebP's and Windows'); otherwise the picture is decoded for it, smaller by as much as the piece is to be.
package android.graphics;

import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

public final class BitmapRegionDecoder {
    private byte[] mFile;                   // null once recycled
    private final int mWidth, mHeight;
    private final String mMime;
    private final boolean mAlpha;
    private final Object mLock = new Object();

    /* (The bytes are this decoder's own from now on.) */
    private BitmapRegionDecoder(byte[] file) throws IOException {
        int[] wh = { 0, 0, 1 };             // width, height, whether it has alpha
        if (readsPartsOf(file)) megler.Gfx.bmDecode(file, 0, file.length, 1, wh, true);
        if (wh[0] <= 0 || wh[1] <= 0) throw new IOException("Image format not supported");
        mFile = file;
        mWidth = wh[0];
        mHeight = wh[1];
        mAlpha = wh[2] != 0;
        mMime = isHeif(file) ? "image/heif" : BitmapFactory.mime(file, 0);
    }
    private static boolean isHeif(byte[] d) { return d.length > 12 && d[4] == 'f' && d[5] == 't' && d[6] == 'y' && d[7] == 'p'; }
    /* PNG, JPEG, WebP and HEIF: of a GIF or a BMP Android reads no parts either. */
    private static boolean readsPartsOf(byte[] d) {
        if (d.length <= 12) return false;
        String mime = BitmapFactory.mime(d, 0);
        return isHeif(d) || "image/png".equals(mime) || "image/jpeg".equals(mime) || "image/webp".equals(mime);
    }

    public static BitmapRegionDecoder newInstance(byte[] data, int offset, int length) throws IOException { return newInstance(data, offset, length, false); }
    public static BitmapRegionDecoder newInstance(byte[] data, int offset, int length, boolean isShareable) throws IOException {
        if ((offset | length) < 0 || data.length < offset + length) throw new ArrayIndexOutOfBoundsException();
        return new BitmapRegionDecoder(java.util.Arrays.copyOfRange(data, offset, offset + length));
    }
    public static BitmapRegionDecoder newInstance(InputStream is) throws IOException { return newInstance(is, false); }
    public static BitmapRegionDecoder newInstance(InputStream is, boolean isShareable) throws IOException {
        int n = 0, left = is.available();
        byte[] d = new byte[left > 0 && left < Integer.MAX_VALUE - 1 ? left + 1 : 16384];
        for (int r; ; n += r) {
            if (n == d.length) d = java.util.Arrays.copyOf(d, d.length > (Integer.MAX_VALUE >> 1) ? Integer.MAX_VALUE - 8 : d.length * 2);
            if ((r = is.read(d, n, d.length - n)) <= 0) break;
        }
        return new BitmapRegionDecoder(java.util.Arrays.copyOf(d, n));
    }
    public static BitmapRegionDecoder newInstance(String pathName) throws IOException { return newInstance(pathName, false); }
    public static BitmapRegionDecoder newInstance(String pathName, boolean isShareable) throws IOException {
        try (InputStream in = new java.io.FileInputStream(pathName)) { return newInstance(in, isShareable); }
    }
    public static BitmapRegionDecoder newInstance(android.os.ParcelFileDescriptor pfd) throws IOException { return newInstance(pfd.getFileDescriptor(), false); }
    /* The whole file, wherever the descriptor stands in it, which stays there. */
    public static BitmapRegionDecoder newInstance(FileDescriptor fd, boolean isShareable) throws IOException {
        @SuppressWarnings("resource") FileChannel file = new java.io.FileInputStream(fd).getChannel();
        long size = file.size();
        if (size > Integer.MAX_VALUE - 8) throw new IOException("Image format not supported");
        ByteBuffer all = ByteBuffer.allocate((int) size);
        while (all.hasRemaining() && file.read(all, all.position()) > 0) { }
        return new BitmapRegionDecoder(all.hasRemaining() ? java.util.Arrays.copyOf(all.array(), all.position()) : all.array());
    }

    /**
     * The part of the picture inside `rect`, made smaller by options.inSampleSize: null when it cannot be decoded. Where the
     * rectangle reaches out of the picture, the bitmap, which is as large as the rectangle all the same, is empty.
     */
    public Bitmap decodeRegion(Rect rect, BitmapFactory.Options o) {
        synchronized (mLock) {
            checkRecycled("decodeRegion called on recycled region decoder");
            if (rect.right <= 0 || rect.bottom <= 0 || rect.left >= mWidth || rect.top >= mHeight) throw new IllegalArgumentException("rectangle is outside the image");
            if (o != null) { o.outWidth = -1; o.outHeight = -1; o.outMimeType = null; o.outConfig = null; }
            Bitmap reuse = BitmapFactory.reusable(o);
            int sample = o != null && o.inSampleSize > 1 ? o.inSampleSize : 1;
            int left = Math.max(rect.left, 0), top = Math.max(rect.top, 0), right = Math.min(rect.right, mWidth), bottom = Math.min(rect.bottom, mHeight);
            if (left >= right || top >= bottom) return null;
            int w = Math.max((right - left) / sample, 1), h = Math.max((bottom - top) / sample, 1);
            int x = (left - rect.left) / sample, y = (top - rect.top) / sample;
            int wide = w + x + (rect.right - right) / sample, high = h + y + (rect.bottom - bottom) / sample;
            long n = megler.Gfx.bmDecodePart(mFile, 0, mFile.length, new int[] { left, top, right, bottom, w, h, x, y, wide, high });
            if (n == 0) return null;
            Bitmap.Config config = BitmapFactory.configOf(o, mAlpha);
            Bitmap b = new Bitmap(n, wide, high, config, reuse != null || (o != null && o.inMutable));
            b.setHasAlpha(mAlpha);
            // (What lies outside a picture without alpha is black.)
            if (!mAlpha && (wide != w || high != h)) megler.Gfx.bmOpaque(n);
            if (reuse != null) {
                if (b.getByteCount() <= reuse.getAllocationByteCount()) reuse.meglerTakeOver(b);
                else {
                    // (A bitmap too small for the part takes what fits in it, as Android has it for the galleries that give one.)
                    int fitsX = Math.min(b.getWidth(), reuse.getWidth()), fitsY = Math.min(b.getHeight(), reuse.getHeight());
                    int[] row = new int[fitsX];
                    for (int i = 0; i < fitsY; i++) {
                        b.getPixels(row, 0, fitsX, 0, i, fitsX, 1);
                        reuse.setPixels(row, 0, fitsX, 0, i, fitsX, 1);
                    }
                    b.recycle();
                }
                b = reuse;
            }
            if (o != null) { o.outWidth = b.getWidth(); o.outHeight = b.getHeight(); o.outMimeType = mMime; o.outConfig = config; }
            return b;
        }
    }

    public int getWidth() { synchronized (mLock) { checkRecycled("getWidth called on recycled region decoder"); return mWidth; } }
    public int getHeight() { synchronized (mLock) { checkRecycled("getHeight called on recycled region decoder"); return mHeight; } }
    public void recycle() { synchronized (mLock) { mFile = null; } }
    public boolean isRecycled() { synchronized (mLock) { return mFile == null; } }
    private void checkRecycled(String what) { if (mFile == null) throw new IllegalStateException(what); }
}

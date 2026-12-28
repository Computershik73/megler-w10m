// A part of Megler's framework (tools/build-framework.sh): what is drawn on an image reader's surface, for the reader.
//
// An image reader -- native code's AImageReader, or Java's ImageReader -- is a surface to draw on and the pictures drawn there,
// which its app takes one by one (core/src/ndk/mg_image_reader.c). Its surface is one of this texture, so that whatever can
// draw on a SurfaceTexture's can draw on a reader's: MediaCodec, lockCanvas, native code's window (ANativeWindow_lock, an EGL
// surface), the camera's preview. Each picture goes to the reader as it is posted, and nothing of it is kept here.
package megler.media;

import android.graphics.Bitmap;
import android.graphics.Canvas;

public final class ReaderTexture extends android.graphics.SurfaceTexture {
    /** Told of each picture that came, on the thread that drew it: Java's reader. (Native code's has a listener of its own.) */
    public interface Told { void pictureCame(); }

    /* The core's reader, of which this has a reference until it goes. */
    private final long mReader;
    private volatile Told mTold;

    private ReaderTexture(long reader, int width, int height) {
        super(false);
        mReader = reader;
        setDefaultBufferSize(width, height);
    }

    /** For native code's reader (core/src/drivers/mg_java_ndk.c, mg_java_image_window), which hands its reference over. */
    static ReaderTexture meglerOf(long reader, int width, int height) { return new ReaderTexture(reader, width, height); }

    /** For Java's: a reader of the core's made for it. */
    public static ReaderTexture of(int width, int height, int format, long usage, int maxImages, Told told) {
        ReaderTexture t = new ReaderTexture(nNew(width, height, format, usage, maxImages), width, height);
        t.mTold = told;
        return t;
    }

    /** Who is told of its pictures from now on (an encoder that takes a surface over); null: nobody. */
    public void told(Told told) { mTold = told; }

    /** A SurfaceTexture's own, for a decoder's pictures that stay on the graphics processor: its app draws them with OpenGL ES on `display`. */
    public static ReaderTexture forTexture(int display) {
        ReaderTexture t = new ReaderTexture(nNew(1, 1, 0x22 /* PRIVATE */, 0x100 /* the graphics processor samples them */, 2), 1, 1);
        nDisplay(t.mReader, display);
        return t;
    }

    // ---- who draws

    @Override public int meglerGpuId() { return 0; }
    @Override public boolean meglerValid() { return super.meglerValid() && nOpen(mReader); }
    @Override public boolean meglerPostBitmap(Bitmap b) { return bitmap(b, System.nanoTime()); }
    @Override public boolean meglerPostBitmap(Bitmap b, long when) { return bitmap(b, when); }
    @Override public void meglerPostRgba(long addr, int w, int h, boolean flip) { came(nRgba(mReader, addr, w, h, flip, System.nanoTime())); }
    @Override public void meglerPostRgba(long addr, int w, int h, boolean flip, long when) { came(nRgba(mReader, addr, w, h, flip, when)); }
    @Override public void meglerPost(Canvas c) {
        super.meglerPost(c);
        Bitmap b = meglerFront();
        if (b != null) bitmap(b, System.nanoTime());
    }
    /** MediaCodec's picture (a frame of megler.MediaCodecNative's), with the time it was released for: false when there was no room for it, or no one reads it any more. */
    public boolean meglerFrame(long frame, int w, int h, long when) { return came(nFrame(mReader, frame, w, h, when)); }

    private boolean bitmap(Bitmap b, long when) { return b != null && came(nBitmap(mReader, b, when)); }
    private boolean came(boolean it) {
        Told t = mTold;
        if (it && t != null) t.pictureCame();
        return it;
    }

    // ---- who reads (android.media.ImageReader)

    /** The oldest picture that waits, or the newest, as a number of the core's; about = { width, height, time }. 0: none waits; -1: the app has as many as it may. */
    public long take(boolean latest, long[] about) { return nTake(mReader, latest, about); }
    public static void giveBack(long image) { nGiveBack(image); }
    /*
     * The picture an app's external texture shows (SurfaceTexture.updateTexImage): it is kept until the texture shows the next one, or
     * the reader is closed or goes.
     */
    private long mShown;
    /** The newest picture, or the one shown now when none has come since; 0 for none. To be told of by shown, or not to be had. */
    public synchronized long newest(long[] about) {
        long i = nTake(mReader, true, about);
        return i > 0 ? i : mShown;
    }
    public synchronized void shown(long image, boolean there) {
        if (image == mShown) return;
        long gone = there ? mShown : image;
        if (there) mShown = image;
        if (gone != 0) nGiveBack(gone);
    }
    /** Whether a decoder's picture is on the graphics processor. */
    public static boolean onGraphicsProcessor(long frame) { return nOnGraphicsProcessor(frame); }

    /** A HardwareBuffer of the picture's, which holds a reference of its own; null where there is no memory. */
    public static android.hardware.HardwareBuffer buffer(long image) { return nBuffer(image); }
    /** The plane `index` of the picture by its reader's format, strides = { row, pixel }; null where there is none. */
    public static java.nio.ByteBuffer plane(long image, int index, int[] strides) { return nPlane(image, index, strides); }
    /** No more pictures: those that wait are gone, and who draws finds no surface. */
    public synchronized void close() {
        mTold = null;
        nClose(mReader);
        shown(0, true);
        release();
    }

    @Override protected void finalize() throws Throwable {
        try {
            shown(0, true);
            nLetGo(mReader);
        } finally { super.finalize(); }
    }

    private static native long nNew(int width, int height, int format, long usage, int maxImages);
    private static native boolean nOpen(long reader);
    private static native void nClose(long reader);
    private static native void nLetGo(long reader);
    private static native void nDisplay(long reader, int which);
    private static native boolean nOnGraphicsProcessor(long frame);
    private static native boolean nBitmap(long reader, Bitmap b, long when);
    private static native boolean nRgba(long reader, long addr, int w, int h, boolean flip, long when);
    private static native boolean nFrame(long reader, long frame, int w, int h, long when);
    private static native long nTake(long reader, boolean latest, long[] about);
    private static native void nGiveBack(long image);
    private static native android.hardware.HardwareBuffer nBuffer(long image);
    private static native java.nio.ByteBuffer nPlane(long image, int index, int[] strides);
}

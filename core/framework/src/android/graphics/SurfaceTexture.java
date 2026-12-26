package android.graphics;

/**
 * A stream of frames from a producer (a Surface made on it: MediaCodec's video, lockCanvas drawing, an EGL window surface) to a
 * consumer. Megler keeps the frames in software: a back buffer the producer draws, and the front one the consumer (a TextureView)
 * shows. A consumer with OpenGL ES (a texture name given, or attachToGLContext) has the newest frame put on its external texture
 * by updateTexImage, on its thread with its context current (meglerTexImage: core/src/drivers/mg_java_ndk.c), and the transform
 * Android gives for a buffer whose rows are top first.
 */
public class SurfaceTexture {
    public interface OnFrameAvailableListener { void onFrameAvailable(SurfaceTexture t); }
    public interface OnSetFrameRateListener { void onSetFrameRate(SurfaceTexture t, float rate, int compat, int strategy); }
    public static class OutOfResourcesException extends Exception { public OutOfResourcesException() {} public OutOfResourcesException(String s) { super(s); } }
    private int mTex;
    private final Object mLock = new Object();
    private int mW, mH;
    private Bitmap mFront, mBack;
    /*
     * A native producer's frames (meglerPostRgba) take turns in three bitmaps, the oldest written: the one in front until the
     * last post may still be drawn. A view's list draws the front bitmap by reference, and the render thread draws the list
     * while the next frame comes: with two, the producer wrote its next frame into the bitmap a frame recorded a moment
     * before was still to draw (Facebook's feed video, its own decoder's YV12 pictures at 30 a second on an HP Elite x3,
     * 0.1.0.934: 18 frames in three minutes drawn so, said by the render thread's line). mThird is the oldest; null until it
     * is needed, and for good where a bitmap for it could not be had (mThirdRefused): two then, as before.
     */
    private Bitmap mThird;
    private boolean mThirdRefused;
    private Canvas mFrontCanvas, mBackCanvas;
    private boolean mLocked, mReleased;
    private long mTimestamp;
    private OnFrameAvailableListener mListener;
    private android.os.Handler mHandler;
    /** The TextureView showing this texture, told when a frame arrives. */
    public android.view.View meglerView;
    public SurfaceTexture(int texName) { this(texName, false); }
    public SurfaceTexture(int texName, boolean singleBufferMode) { mTex = texName; }
    public SurfaceTexture(boolean singleBufferMode) { mTex = 0; }
    public void setOnFrameAvailableListener(OnFrameAvailableListener l) { setOnFrameAvailableListener(l, null); }
    public void setOnFrameAvailableListener(OnFrameAvailableListener l, android.os.Handler h) {
        mListener = l;
        mHandler = l == null ? null : h != null ? h : new android.os.Handler(android.os.Looper.myLooper() != null ? android.os.Looper.myLooper() : android.os.Looper.getMainLooper());
    }
    public void setOnSetFrameRateListener(OnSetFrameRateListener l, android.os.Handler h) {}
    public void setDefaultBufferSize(int w, int h) { synchronized (mLock) { mW = w; mH = h; } }
    /** The buffer size producers draw at (the consumer's size when it never set one). */
    public int[] meglerSize() { synchronized (mLock) { return new int[] { mW, mH }; } }
    public Canvas meglerLock(Rect dirty) {
        synchronized (mLock) {
            if (!lockBack(mW > 0 ? mW : 1, mH > 0 ? mH : 1, false)) return null;
            mBackCanvas.save();
            if (dirty != null) mBackCanvas.clipRect(dirty);
            return mBackCanvas;
        }
    }
    /*
     * The back buffer, w x h, locked for a producer (under mLock): with a canvas on it, or, for a frame written into it whole
     * (meglerPostRgba), with none. False when the texture is released. An OutOfMemoryError for the bitmap leaves it unlocked.
     */
    private boolean lockBack(int w, int h, boolean bare) {
        if (mReleased) return false;
        while (mLocked) { try { mLock.wait(); } catch (InterruptedException e) { return false; } if (mReleased) return false; }
        if (mBack == null || mBack.getWidth() != w || mBack.getHeight() != h) {
            if (mBackCanvas != null) mBackCanvas.meglerRelease();
            mBackCanvas = null;
            mBack = null;
            mBack = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        if (bare) {
            // (What a canvas drew into it is in its pixels once the canvas lets go; the frame then replaces all of them.)
            if (mBackCanvas != null) mBackCanvas.meglerRelease();
            mBackCanvas = null;
        } else if (mBackCanvas == null) {
            // A bitmap supplied directly by a producer has no owned canvas yet.
            mBackCanvas = new Canvas(mBack);
        }
        mLocked = true;
        return true;
    }
    public void meglerPost(Canvas c) {
        synchronized (mLock) {
            if (!mLocked) return;
            if (mReleased) {
                mLocked = false;
                releaseCanvases();
                mLock.notifyAll();
                return;
            }
            if (mBackCanvas != null) mBackCanvas.restore();
            Bitmap f = mFront; mFront = mBack; mBack = f;
            // The canvas belongs to its buffer. Creating another on every post
            // leaves competing GPU copies until GC and forces their pixels back
            // to CPU memory before the next drawing.
            Canvas fc = mFrontCanvas; mFrontCanvas = mBackCanvas; mBackCanvas = fc;
            if (mBack != null && (mBack.getWidth() != mFront.getWidth() || mBack.getHeight() != mFront.getHeight())) {
                if (mBackCanvas != null) mBackCanvas.meglerRelease();
                mBackCanvas = null;
                mBack = null;
            }
            mLocked = false; mTimestamp = meglerStamp(); mMeglerWhen = mTimestamp; mPictureNewest = false; mMeglerTurn = 0;
            mLock.notifyAll();
        }
        android.view.View v = meglerView;
        if (v != null) v.postInvalidate();
        OnFrameAvailableListener l = mListener; android.os.Handler h = mHandler;
        if (l != null && h != null) h.post(() -> l.onFrameAvailable(this));
    }
    public boolean meglerValid() { return !mReleased; }
    /** A new frame's stamp (under mLock): the time, and never one of a frame before, which a consumer tells frames apart by. */
    private long meglerStamp() { long now = System.nanoTime(); return now > mTimestamp ? now : mTimestamp + 1; }
    private Bitmap mStage;
    /**
     * A native producer's frame (core/src/drivers/mg_java_ndk.c's TextureView windows, ANativeWindow_lock): w x h RGBA at addr,
     * bottom row first when flip. The buffer it becomes is the frame's size, as on Android, where a producer's buffers are
     * the size it asked for (ANativeWindow_setBuffersGeometry) and the consumer scales them: the view draws it scaled to
     * itself. It was the texture's default buffer size, the view's: Facebook's own decoder's 536x670 pictures (YV12) for a
     * 1440x1800 TextureView took two 10 MB bitmaps besides the picture, and in its 32-bit process, two gigabytes of addresses
     * cut into stretches of 7 MB at most, the first of them could not be made (OutOfMemoryError: Bitmap 1440x1800, 0.1.0.872):
     * no picture was ever shown.
     */
    public void meglerPostRgba(long addr, int w, int h, boolean flip) {
        // A TextureView is opaque unless set otherwise, and Android then shows the producer's colours whatever their alpha: a
        // decoder's RGBA with alpha 0 would be a transparent picture here.
        android.view.View v = meglerView;
        boolean opaque = v instanceof android.view.TextureView && ((android.view.TextureView) v).isOpaque();
        if (!flip) {
            // Written into the oldest of the three buffers as it is: nothing staged, nothing drawn.
            mStage = null;
            Bitmap b;
            synchronized (mLock) {
                if (!lockBack(w, h, true)) return;
                if (mThird != null && (mThird.getWidth() != w || mThird.getHeight() != h)) mThird = null;
                if (mThird == null && mFront != null && !mThirdRefused) {
                    try { mThird = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); } catch (OutOfMemoryError e) { mThirdRefused = true; }
                }
                // (The back buffer was in front until the last post: it waits a post more, and the oldest is written.)
                if (mThird != null) { Bitmap t = mThird; mThird = mBack; mBack = t; }
                b = mBack;
            }
            try { b.meglerSetRgba(addr, opaque); } finally { meglerPost(null); }
            return;
        }
        if (mStage == null || mStage.getWidth() != w || mStage.getHeight() != h) mStage = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        mStage.meglerSetRgba(addr, opaque);
        Canvas c;
        synchronized (mLock) {
            if (!lockBack(w, h, false)) return;
            c = mBackCanvas;
            c.save();
        }
        try {
            c.save();
            c.scale(1, -1, w / 2f, h / 2f);
            c.drawColor(0, PorterDuff.Mode.CLEAR);
            c.drawBitmap(mStage, 0, 0, null);
            c.restore();
        } finally { meglerPost(c); }
    }
    /** The latest frame (null before the first). */
    public Bitmap meglerFront() { synchronized (mLock) { return mFront; } }
    /**
     * The same, and when it came (its stamp, as getTimestamp) in stamp[0], read together: a TextureView tells its listener of
     * each new frame it draws by the stamp -- the bitmap alone does not say it, the buffers taking turns.
     */
    public Bitmap meglerFront(long[] stamp) { synchronized (mLock) { stamp[0] = mTimestamp; return mFront; } }
    /*
     * The GL side (core/src/drivers/mg_java_ndk.c): the texture of the layer's that the app's external texture is an EGL image
     * of, and when the frame last put there was posted. A frame from a canvas (Surface.lockCanvas), a decoder (MediaCodec), a
     * native producer (ANativeWindow_lock, an EGL window surface on the texture's Surface) or the camera is the front bitmap;
     * updateTexImage puts the newest on the texture. It was a call that did nothing: WebRTC's decoded pictures (its
     * SurfaceTextureHelper) were drawn from an empty texture, black (XStreaming, issue #88), and Flutter's Texture widgets
     * showed black where a frame was cleared to nothing -- KMPlayer's subtitles' texture over the whole video (issue #77).
     */
    private long mMeglerGl;
    private long mLatched = -1, mLatchedWhen;
    /* By how much the newest frame is to be turned as it is shown (megler.media.Turn: a film recorded upright), and that of the one updateTexImage took. */
    private volatile int mMeglerTurn, mLatchedTurn;
    public int meglerTurn() { return mMeglerTurn; }
    private static native long meglerTexImage(long state, int tex, Bitmap frame);
    private static native void meglerTexGone(long state, boolean gl);
    /*
     * A decoder's pictures that are on the graphics processor stay there for a consumer with OpenGL ES (mg_java_ndk.c): in the
     * hardware buffers of a reader of this texture's own, made once a first frame has shown on which display the app draws, and
     * updateTexImage makes the app's texture an image of the newest one's. mPictures: that reader; mPictureNewest (under
     * mLock): the newest frame is in it, not in mFront.
     */
    private megler.media.ReaderTexture mPictures;
    private boolean mPictureNewest, mPicturesOff;
    private static native int meglerTexDisplay(long state);
    private static native boolean meglerTexPicture(long state, int tex, long image);
    /** MediaCodec's picture, w x h, with the time it was released for: false where it is to come as a bitmap (meglerPostBitmap). */
    public boolean meglerPicture(long frame, int w, int h, long when, int turn) {
        megler.media.ReaderTexture r;
        synchronized (mLock) {
            if (mReleased || mLocked || mPicturesOff || meglerView != null) return false;
            r = mPictures;
            if (r == null) {
                if (mTex == 0 || mMeglerGl == 0) return false;
                int display = meglerTexDisplay(mMeglerGl);
                if (display < 0) return false;
                mPictures = r = megler.media.ReaderTexture.forTexture(display);
            }
        }
        if (!r.meglerFrame(frame, w, h, when)) return false;
        synchronized (mLock) {
            if (mReleased) return true;
            mPictureNewest = true;
            mTimestamp = meglerStamp();
            mMeglerWhen = when;
            mMeglerTurn = turn;
            // (The bitmaps of the frames before: no one shows them any more.)
            if (!mLocked) {
                releaseCanvases();
                mFront = mBack = mThird = null;
            }
        }
        OnFrameAvailableListener l = mListener;
        android.os.Handler h2 = mHandler;
        if (l != null && h2 != null) h2.post(() -> l.onFrameAvailable(this));
        return true;
    }
    public void updateTexImage() {
        if (mReleased) throw new IllegalStateException("updateTexImage on a released SurfaceTexture");
        Bitmap f;
        long t, when;
        megler.media.ReaderTexture r;
        int turn;
        synchronized (mLock) { f = mFront; t = mTimestamp; when = mMeglerWhen; r = mPictureNewest ? mPictures : null; turn = mMeglerTurn; }
        if (mTex == 0 || t == mLatched) return;
        if (r != null || f != null) mLatchedTurn = turn;
        if (r != null) {
            boolean there;
            // (With the reader held: release, on another thread, waits before it lets go of the picture shown.)
            synchronized (r) {
                long[] about = new long[3];
                long image = r.newest(about);
                if (image == 0) return;
                there = meglerTexPicture(mMeglerGl, mTex, image);
                r.shown(image, there);
                mLatched = t;
                // (The picture's own time, for one may have come since the time was looked at.)
                mLatchedWhen = about[2] != 0 ? about[2] : when;
            }
            if (!there) {
                // No image of its buffer is to be had here: the pictures come as bitmaps from now on.
                synchronized (mLock) { mPicturesOff = true; mPictures = null; mPictureNewest = false; }
                r.close();
            }
            return;
        }
        if (f == null) return;
        mLatched = t;
        mLatchedWhen = when;
        mMeglerGl = meglerTexImage(mMeglerGl, mTex, f);
        // (The texture is no picture's any more.)
        r = mPictures;
        if (r != null) r.shown(0, true);
    }
    public void releaseTexImage() {}
    /** Its context current, as Android asks: the layer's texture and image of this context go with it. */
    public void detachFromGLContext() {
        if (mMeglerGl != 0) meglerTexGone(mMeglerGl, true);
        mMeglerGl = 0;
        mLatched = -1;
        mTex = 0;
    }
    public void attachToGLContext(int tex) { mTex = tex; mLatched = -1; }
    /** As Android's for a whole buffer: texture coordinates turned upside down, the buffer's rows being top first, and by as much as the film says. */
    private boolean mMeglerTransformSaid;
    public void getTransformMatrix(float[] m) {
        // (Said once a texture: an app that asks draws the texture's frames with OpenGL ES itself, with this matrix, which
        // is the whole frame turned upside down -- no crop, the frame being its picture's size.)
        int turn = mTex != 0 ? mLatchedTurn : mMeglerTurn;
        if (!mMeglerTransformSaid) {
            mMeglerTransformSaid = true;
            int w, h;
            synchronized (mLock) { w = mFront != null ? mFront.getWidth() : 0; h = mFront != null ? mFront.getHeight() : 0; }
            android.util.Log.i("MeglerMedia", "SurfaceTexture@" + Integer.toHexString(System.identityHashCode(this)) + " (" + (meglerView != null ? "shown by a "
                + meglerView.getClass().getName() : "shown by no view") + ", its frame " + w + "x" + h + "): the app asks for its transform matrix (the "
                + "whole frame, upside down" + (turn != 0 ? ", turned by " + turn : "") + "), and draws its frames itself");
        }
        megler.media.Turn.matrix(m, turn);
    }
    /**
     * The producer's time for the frame updateTexImage last took (a decoder's pictures have the time they were released for, or their own:
     * players tell them apart by it), or when it came; without OpenGL ES, for a TextureView's, the newest frame's.
     */
    public long getTimestamp() { return mTex != 0 ? mLatchedWhen : mMeglerWhen; }
    public int getDataSpace() { return 0; }
    public boolean isSingleBuffered() { return false; }
    public void release() {
        // (No context may be current: the layer's memory for the texture goes, its OpenGL objects stay with their context.)
        if (mMeglerGl != 0) { meglerTexGone(mMeglerGl, false); mMeglerGl = 0; }
        megler.media.ReaderTexture pictures;
        synchronized (mLock) { pictures = mPictures; mPictures = null; mPictureNewest = false; }
        if (pictures != null) pictures.close();
        synchronized (mLock) {
            if (mReleased) return;
            mReleased = true;
            // A producer may still be drawing into the locked canvas. Retire
            // it when posted, rather than freeing its native state underneath it.
            if (!mLocked) releaseCanvases();
            mLock.notifyAll();
        }
        // The shell's copy of its frames on the graphics processor let go too (a video's picture is a few MB): an app that
        // releases its texture itself, its TextureView still there, made a new one for each video, and kept them all.
        int gpu = meglerGpuIdGiven();
        if (gpu != 0) megler.Gfx.textureGone(gpu);
    }
    private void releaseCanvases() {
        if (mFrontCanvas != null) mFrontCanvas.meglerRelease();
        if (mBackCanvas != null) mBackCanvas.meglerRelease();
        mFrontCanvas = mBackCanvas = null;
    }
    public boolean isReleased() { return mReleased; }
}

package android.graphics;

/**
 * A stream of frames from a producer (a Surface made on it: MediaCodec's video, lockCanvas drawing, an EGL window surface) to a
 * consumer. Megler keeps the frames in software: a back buffer the producer draws, and the front one the consumer (a TextureView)
 * shows. GL consumers (updateTexImage into an external texture) get no pixels yet.
 */
public class SurfaceTexture {
    public interface OnFrameAvailableListener { void onFrameAvailable(SurfaceTexture t); }
    public interface OnSetFrameRateListener { void onSetFrameRate(SurfaceTexture t, float rate, int compat, int strategy); }
    public static class OutOfResourcesException extends Exception { public OutOfResourcesException() {} public OutOfResourcesException(String s) { super(s); } }
    private int mTex;
    private final Object mLock = new Object();
    private int mW, mH;
    private Bitmap mFront, mBack;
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
            mLocked = false; mTimestamp = System.nanoTime();
            mLock.notifyAll();
        }
        android.view.View v = meglerView;
        if (v != null) v.postInvalidate();
        OnFrameAvailableListener l = mListener; android.os.Handler h = mHandler;
        if (l != null && h != null) h.post(() -> l.onFrameAvailable(this));
    }
    public boolean meglerValid() { return !mReleased; }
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
            // Written into the back buffer as it is: nothing staged, nothing drawn.
            mStage = null;
            Bitmap b;
            synchronized (mLock) {
                if (!lockBack(w, h, true)) return;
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
    public void updateTexImage() { if (mReleased) throw new IllegalStateException("updateTexImage on a released SurfaceTexture"); }
    public void releaseTexImage() {}
    public void detachFromGLContext() { mTex = 0; }
    public void attachToGLContext(int tex) { mTex = tex; }
    public void getTransformMatrix(float[] m) { android.opengl.Matrix.setIdentityM(m, 0); }
    public long getTimestamp() { return mTimestamp; }
    public int getDataSpace() { return 0; }
    public boolean isSingleBuffered() { return false; }
    public void release() {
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

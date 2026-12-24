package android.view;

import android.graphics.Canvas;
import android.graphics.Rect;

/** A drawing surface. Software surfaces belong to a SurfaceView (lockCanvas draws into its buffer); GL ones to the render thread. */
public class Surface implements android.os.Parcelable {
    public static final int ROTATION_0 = 0, ROTATION_90 = 1, ROTATION_180 = 2, ROTATION_270 = 3;
    public static class OutOfResourcesException extends RuntimeException { public OutOfResourcesException() {} public OutOfResourcesException(String s) { super(s); } }
    interface Producer { Canvas lock(Rect dirty); void post(Canvas c); boolean valid(); }
    Producer mProducer;
    /** The SurfaceView this surface belongs to (EGL draws where it is). */
    public SurfaceView meglerView;
    private boolean mReleased;
    public Surface() {}
    /** The SurfaceTexture this surface feeds, when made on one. */
    public android.graphics.SurfaceTexture meglerTexture;
    public Surface(android.graphics.SurfaceTexture t) {
        meglerTexture = t;
        if (t != null) mProducer = new Producer() {
            public Canvas lock(Rect d) { return t.meglerLock(d); }
            public void post(Canvas c) { t.meglerPost(c); }
            public boolean valid() { return t.meglerValid(); }
        };
    }
    /** A surface of a SurfaceView's control or of a child of it: that view's surface (SurfaceControl.meglerView). */
    public Surface(SurfaceControl c) { copyFrom(c); }
    /* The control this surface is on (copyFrom), which tells it when the view it shows in changes (SurfaceControl.meglerFollow). */
    private SurfaceControl mMeglerControl;
    /** The SurfaceView's surface, when the control is of one or a child of one: native code's window of this is the view's, and
     *  so are its canvas and its validity (SurfaceView's producer). A control given a parent later (Transaction.reparent, applied)
     *  makes it that parent's view's from then on, as Facebook's full-screen video's control is put under its SurfaceView's. */
    public void copyFrom(SurfaceControl c) {
        if (mMeglerControl != null && mMeglerControl != c) mMeglerControl.meglerForget(this);
        mMeglerControl = c;
        if (c != null) c.meglerUse(this);
        meglerFollow(c);
    }
    void meglerFollow(SurfaceControl c) {
        SurfaceView v = c != null ? c.meglerView : null;
        meglerView = v;
        mProducer = v != null ? v.getHolder().getSurface().mProducer : null;
    }
    public boolean isValid() { return !mReleased && (mProducer == null || mProducer.valid()); }
    public void release() { mReleased = true; }
    /** A SurfaceView's own surface made again (its surfaceCreated): valid again after an app's release(), as Android's
     *  SurfaceView gives its Surface the new surface (copyFrom) -- Facebook releases its full-screen SurfaceView's own. */
    void meglerRevive() { mReleased = false; }
    public Canvas lockCanvas(Rect dirty) throws OutOfResourcesException, IllegalArgumentException { if (mProducer == null) throw new IllegalStateException("Surface has no buffer to draw into"); return mProducer.lock(dirty); }
    public Canvas lockHardwareCanvas() { return lockCanvas(null); }
    public void unlockCanvasAndPost(Canvas c) { if (mProducer != null) mProducer.post(c); }
    @Deprecated public void unlockCanvas(Canvas c) { unlockCanvasAndPost(c); }
    public void setFrameRate(float r, int c) {} public void setFrameRate(float r, int c, int s) {} public void clearFrameRate() {}
    public int describeContents() { return 0; }
    /*
     * Through a parcel -- an AIDL call's `in Surface` to another of the app's processes -- as Android's: the reading side has a
     * Surface of its own on the same thing, here the same view, texture or control (readFromParcel), its window the same for
     * native code. The parcel keeps this one in its table (megler.Parcels). Both were empty, so the Surface Firefox 162 hands
     * its GPU process (GeckoView's ICompositorSurfaceManager) was of nothing there: ANativeWindow_fromSurface gave NULL, Gecko
     * made no EGL surface and ended with MOZ_CRASH(Fallback configurations exhausted) (reports #196 #233 #258 #267).
     */
    public void writeToParcel(android.os.Parcel p, int f) { megler.Parcels.write(p, this); }
    public void readFromParcel(android.os.Parcel p) {
        Object o = p.readValue(null);
        if (o instanceof Surface && o != this) meglerShare((Surface) o);
    }
    /* This surface on what `s` is on: its control's view, followed from now on (copyFrom), else its view or texture. */
    private void meglerShare(Surface s) {
        meglerTexture = s.meglerTexture;
        meglerImageReader = s.meglerImageReader;
        if (s.mMeglerControl != null) copyFrom(s.mMeglerControl);
        else {
            meglerView = s.meglerView;
            mProducer = s.mProducer;
        }
        mReleased = false;
    }
    public static final Creator<Surface> CREATOR = new Creator<Surface>() {
        public Surface createFromParcel(android.os.Parcel p) { Surface s = new Surface(); s.readFromParcel(p); return s; }
        public Surface[] newArray(int n) { return new Surface[n]; }
    };
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final int CHANGE_FRAME_RATE_ALWAYS = 1;
    public static final int CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS = 0;
    public static final int FRAME_RATE_CATEGORY_DEFAULT = 0;
    public static final int FRAME_RATE_CATEGORY_HIGH = 5;
    public static final int FRAME_RATE_CATEGORY_HIGH_HINT = 4;
    public static final int FRAME_RATE_CATEGORY_LOW = 2;
    public static final int FRAME_RATE_CATEGORY_NORMAL = 3;
    public static final int FRAME_RATE_CATEGORY_NO_PREFERENCE = 1;
    public static final int FRAME_RATE_COMPATIBILITY_AT_LEAST = 2;
    public static final int FRAME_RATE_COMPATIBILITY_DEFAULT = 0;
    public static final int FRAME_RATE_COMPATIBILITY_EXACT = 100;
    public static final int FRAME_RATE_COMPATIBILITY_FIXED_SOURCE = 1;
    public static final int FRAME_RATE_COMPATIBILITY_MIN = 102;
    public static final int FRAME_RATE_COMPATIBILITY_NO_VOTE = 101;
    public static final int SCALING_MODE_FREEZE = 0;
    public static final int SCALING_MODE_NO_SCALE_CROP = 3;
    public static final int SCALING_MODE_SCALE_CROP = 2;
    public static final int SCALING_MODE_SCALE_TO_WINDOW = 1;
    public static java.lang.String rotationToString(int p0) { return null; }
    public void allocateBuffers() {}
    public void attachAndQueueBufferWithColorSpace(android.hardware.HardwareBuffer p0, android.graphics.ColorSpace p1) {}
    public void copyFrom(android.graphics.BLASTBufferQueue p0) {}
    public void createFrom(android.view.SurfaceControl p0) {}
    public void destroy() {}
    public android.graphics.Point getDefaultSize() { return null; }
    public int getGenerationId() { return 0; }
    public long getNextFrameNumber() { return 0L; }
    public void hwuiDestroy() {}
    public boolean isAutoRefreshEnabled() { return (megler.Fill.get(meglerFill, "AutoRefreshEnabled") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "AutoRefreshEnabled") : false); }
    public boolean isConsumerRunningBehind() { return false; }
    public boolean isSharedBufferModeEnabled() { return (megler.Fill.get(meglerFill, "SharedBufferModeEnabled") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "SharedBufferModeEnabled") : false); }
    public boolean isSingleBuffered() { return false; }
    public android.graphics.Canvas lockHardwareWideColorGamutCanvas() { return null; }
    public void setAutoRefreshEnabled(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "AutoRefreshEnabled", Boolean.valueOf(p0)); }
    public void setFrameRate(android.view.Surface.FrameRateParams p0) {}
    public void setScalingMode(int p0) {}
    public void setSharedBufferModeEnabled(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "SharedBufferModeEnabled", Boolean.valueOf(p0)); }
    public void transferFrom(android.view.Surface p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class FrameRateParams {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static android.view.Surface.FrameRateParams IGNORE;
        public int getChangeFrameRateStrategy() { return (meglerProps.get("ChangeFrameRateStrategy") instanceof Integer ? (Integer) meglerProps.get("ChangeFrameRateStrategy") : 0); }
        public float getDesiredMaxRate() { return (meglerProps.get("DesiredMaxRate") instanceof Float ? (Float) meglerProps.get("DesiredMaxRate") : 0f); }
        public float getDesiredMinRate() { return (meglerProps.get("DesiredMinRate") instanceof Float ? (Float) meglerProps.get("DesiredMinRate") : 0f); }
        public float getFixedSourceRate() { return (meglerProps.get("FixedSourceRate") instanceof Float ? (Float) meglerProps.get("FixedSourceRate") : 0f); }
        protected FrameRateParams() {}
        public static final class Builder {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public Builder() {}
            public android.view.Surface.FrameRateParams build() { android.view.Surface.FrameRateParams x = new android.view.Surface.FrameRateParams(); x.meglerProps.putAll(meglerProps); return x; }
            public android.view.Surface.FrameRateParams.Builder setChangeFrameRateStrategy(int p0) { meglerProps.put("ChangeFrameRateStrategy", Integer.valueOf(p0)); return this; }
            public android.view.Surface.FrameRateParams.Builder setDesiredRateRange(float p0, float p1) { return this; }
            public android.view.Surface.FrameRateParams.Builder setFixedSourceRate(float p0) { meglerProps.put("FixedSourceRate", Float.valueOf(p0)); return this; }
        }
    }
    // ---- end of generated nested classes
}

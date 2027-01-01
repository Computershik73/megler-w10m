// Megler: a class of this framework's own, new (the original has no camera2). An open camera as android.hardware.camera2
// gives it to an app -- a CameraDevice, its capture sessions and their requests -- over megler.CameraNative (core/src/drivers/
// mg_java_camera.c): what CameraX, and so most apps that scan a code today, ask of a camera.
package android.hardware.camera2.impl;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.InputConfiguration;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.ImageReader;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * One stream at a time, as a LEGACY camera has it: the camera streams at one size, and each picture goes to every surface of
 * the request it answers -- an ImageReader's as an image (NV21's bytes, given as YUV_420_888's three planes), a SurfaceView's
 * or a SurfaceTexture's as a picture turned upright, mirrored for a front camera, as the phone's compositor turns a camera's
 * buffers on Android. The size is an ImageReader's of the session when there is one (what an app analyses is what it asked
 * for, with no scaling), else the camera's nearest to 1280 x 720.
 *
 * A thread of the camera's own ("Camera2 N") waits for its pictures; each answers the next request queued by capture, or else
 * the repeating one. An ImageReader's image is copied there at once; the picture for a view or a SurfaceTexture is turned and
 * drawn on a thread of its own ("Camera2 N preview") from a copy, so that drawing it -- the slowest part on a phone -- holds
 * up neither the reader's images nor the next picture: a picture that comes while the preview is still drawing the one before
 * is not drawn, as a display shows only the latest. The callbacks go to the request's executor in order: onCaptureStarted, then onCaptureCompleted with a
 * TotalCaptureResult whose SENSOR_TIMESTAMP is the image's timestamp (CameraX pairs an image with its result by it), and for
 * the last of a capture's requests onCaptureSequenceCompleted. Focus follows CONTROL_AF_MODE and CONTROL_AF_TRIGGER and is
 * said in CONTROL_AF_STATE; exposure and white balance are the camera's, always CONVERGED; FLASH_MODE TORCH lights the torch.
 *
 * A photo (a request with the surface of an ImageReader of JPEG) is taken on the camera's thread when its turn comes, by the shell at
 * the reader's size, or made of the picture there is (megler.Photo): turned by JPEG_ORIENTATION, of JPEG_QUALITY, at JPEG_GPS_LOCATION.
 *
 * Not here: reprocessing, constrained high-speed and custom sessions (refused, onConfigureFailed), manual
 * sensor control, regions, zoom (the crop region is said back, the picture is the whole).
 */
public final class MeglerCameraDevice extends CameraDevice {
    static final String TAG = "MeglerCamera2";

    private final String mId;
    private final int mIndex;
    private final int[] mInfo, mCaps;
    private final Size[] mSizes;
    private final StateCallback mCallback;
    private final Executor mExecutor;
    private final Object mLock = new Object();
    private long mHandle;
    private boolean mClosed;
    private Session mSession;
    private Thread mThread;
    private Size mStreaming;            // the size the camera streams at, null while it does not
    private long mFrameNumber;
    private int mNextSequence;
    private boolean mTorch;
    // Focus, as CONTROL_AF_STATE says it.
    private int mAfState = CameraMetadata.CONTROL_AF_STATE_INACTIVE;
    private int mAfMode = -1;
    private boolean mAfScanning;
    // The preview's thread, and its two bitmaps, taking turns, as the old Camera's.
    private Preview mPreview;
    private final Bitmap[] mShown = new Bitmap[2];
    private int mNext;
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private boolean mSaidSize;
    // What the camera's thread did, said in the log every ten seconds while it streams (Stats).
    private final Stats mStats = new Stats();

    private MeglerCameraDevice(int index, String id, StateCallback callback, Executor executor) {
        mIndex = index;
        mId = id;
        mCallback = callback;
        mExecutor = executor;
        mInfo = MeglerCameras.info(index);
        mCaps = MeglerCameras.caps(index);
        mSizes = MeglerCameras.sizes(mCaps);
    }

    /** An executor for a handler, or the calling thread's looper, or the main one, as Android takes a null handler. */
    public static Executor executorOf(Handler handler) {
        Handler h = handler != null ? handler : new Handler(Looper.myLooper() != null ? Looper.myLooper() : Looper.getMainLooper());
        return h::post;
    }

    /** Opens a camera on a thread of its own (it takes a while), then says onOpened, or onError with the device all the same. */
    public static void open(int index, String id, StateCallback callback, Executor executor) {
        if (callback == null) throw new IllegalArgumentException("callback was null");
        // (As Android's camera service has it: an error for the caller without the permission; disabled where the user took it from an old app.)
        final int use = megler.Permissions.use("android.permission.CAMERA");
        if (use == megler.Permissions.DENIED)
            throw new SecurityException("validateClientPermissionsLocked: Caller \"" + megler.Manifest.packageName + "\" (PID " + android.os.Process.myPid() + ", UID "
                                        + android.os.Process.myUid() + ") cannot open camera \"" + id + "\" without camera permission");
        MeglerCameraDevice d = new MeglerCameraDevice(index, id, callback, executor);
        Thread t = new Thread(() -> {
            if (use == megler.Permissions.GRANTED) MeglerCameras.cameraOpens(index);
            long h = use == megler.Permissions.GRANTED ? megler.CameraNative.open(index) : 0;
            synchronized (d.mLock) {
                d.mHandle = h;
                if (h == 0) d.mClosed = true;
            }
            if (h == 0) {
                if (use == megler.Permissions.GRANTED) MeglerCameras.cameraCloses(index);
                Log.e(TAG, "camera " + id + " could not be opened");
                executor.execute(() -> callback.onError(d, StateCallback.ERROR_CAMERA_DISABLED));
            } else {
                Log.i(TAG, "camera " + id + " open");
                executor.execute(() -> callback.onOpened(d));
            }
        }, "Camera2 open " + id);
        t.setDaemon(true);
        t.start();
    }

    @Override public String getId() { return mId; }

    @Override public CaptureRequest.Builder createCaptureRequest(int template) {
        synchronized (mLock) {
            if (mClosed) throw new IllegalStateException("CameraDevice was already closed");
        }
        CaptureRequest.Builder b = new CaptureRequest.Builder(null, false, 0, null, null);
        boolean focus = MeglerCameras.focuses(mInfo, mCaps);
        Range<Integer>[] fps = MeglerCameras.fpsRanges(mCaps);
        Size largest = mSizes[0];
        b.set(CaptureRequest.CONTROL_CAPTURE_INTENT, template == TEMPLATE_STILL_CAPTURE ? CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE
                                                     : template == TEMPLATE_RECORD ? CameraMetadata.CONTROL_CAPTURE_INTENT_VIDEO_RECORD
                                                     : CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW);
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        b.set(CaptureRequest.CONTROL_AF_MODE, !focus ? CameraMetadata.CONTROL_AF_MODE_OFF
                                              : template == TEMPLATE_RECORD ? CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                                              : CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
        b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
        b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps[0]);
        b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO);
        b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
        b.set(CaptureRequest.SCALER_CROP_REGION, new Rect(0, 0, largest.getWidth(), largest.getHeight()));
        b.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
        return b;
    }

    @Override public CaptureRequest.Builder createCaptureRequest(int template, Set physicalCameraIds) { return createCaptureRequest(template); }

    @Override public CaptureRequest.Builder createReprocessCaptureRequest(TotalCaptureResult result) {
        throw new IllegalArgumentException("this camera does not reprocess");
    }

    @Override public void createCaptureSession(SessionConfiguration config) {
        if (config == null) throw new IllegalArgumentException("Invalid session configuration");
        List<Surface> surfaces = new ArrayList<>();
        List<Size> deferred = new ArrayList<>();
        for (Object o : config.getOutputConfigurations()) {
            OutputConfiguration oc = (OutputConfiguration) o;
            for (Object s : oc.getSurfaces()) if (s != null) surfaces.add((Surface) s);
            if (oc.getSurfaces().isEmpty() && oc.getConfiguredSize() != null) deferred.add(oc.getConfiguredSize());
        }
        Executor e = config.getExecutor() != null ? config.getExecutor() : executorOf(null);
        session(surfaces, deferred, config.getStateCallback(), e, config.getSessionType() == SessionConfiguration.SESSION_REGULAR);
    }

    @Override public void createCaptureSession(List outputs, CameraCaptureSession.StateCallback callback, Handler handler) {
        List<Surface> surfaces = new ArrayList<>();
        if (outputs != null) for (Object s : outputs) if (s != null) surfaces.add((Surface) s);
        session(surfaces, new ArrayList<>(), callback, executorOf(handler), true);
    }

    @Override public void createCaptureSessionByOutputConfigurations(List outputs, CameraCaptureSession.StateCallback callback, Handler handler) {
        createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executorOf(handler), callback));
    }

    @Override public void createConstrainedHighSpeedCaptureSession(List outputs, CameraCaptureSession.StateCallback callback, Handler handler) {
        session(new ArrayList<>(), new ArrayList<>(), callback, executorOf(handler), false);
    }

    @Override public void createCustomCaptureSession(InputConfiguration input, List outputs, int mode, CameraCaptureSession.StateCallback callback, Handler handler) {
        session(new ArrayList<>(), new ArrayList<>(), callback, executorOf(handler), false);
    }

    @Override public void createReprocessableCaptureSession(InputConfiguration input, List outputs, CameraCaptureSession.StateCallback callback, Handler handler) {
        session(new ArrayList<>(), new ArrayList<>(), callback, executorOf(handler), false);
    }

    @Override public void createReprocessableCaptureSessionByConfigurations(InputConfiguration input, List outputs, CameraCaptureSession.StateCallback callback, Handler handler) {
        session(new ArrayList<>(), new ArrayList<>(), callback, executorOf(handler), false);
    }

    @Override public boolean isSessionConfigurationSupported(SessionConfiguration config) {
        return config != null && config.getSessionType() == SessionConfiguration.SESSION_REGULAR && config.getInputConfiguration() == null;
    }

    /** A new session, the last one closed (onClosed), and onConfigured then onReady; or onConfigureFailed when `ok` is not. */
    private void session(List<Surface> surfaces, List<Size> deferred, CameraCaptureSession.StateCallback callback, Executor executor, boolean ok) {
        Session last, s;
        synchronized (mLock) {
            if (mClosed) throw new IllegalStateException("CameraDevice was already closed");
            last = mSession;
            s = new Session(surfaces, deferred, callback, executor);
            if (ok) mSession = s;
            else mSession = null;
        }
        if (last != null) last.closeQuietly();
        if (callback == null) return;
        if (!ok) {
            Log.w(TAG, "camera " + mId + ": a session of a kind this camera does not make (reprocessing, high speed, custom)");
            executor.execute(() -> callback.onConfigureFailed(s));
            return;
        }
        Log.i(TAG, "camera " + mId + ": a session of " + surfaces.size() + " surfaces" + (deferred.isEmpty() ? "" : " and " + deferred.size() + " deferred"));
        executor.execute(() -> {
            callback.onConfigured(s);
            callback.onReady(s);
        });
    }

    @Override public void close() {
        Session s;
        Thread t;
        long h;
        synchronized (mLock) {
            if (mClosed && mHandle == 0) return;
            mClosed = true;
            s = mSession;
            mSession = null;
            t = mThread;
            mThread = null;
            h = mHandle;
            mHandle = 0;
            mLock.notifyAll();
        }
        if (s != null) s.closeQuietly();
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Preview p;
        synchronized (mLock) {
            p = mPreview;
            mPreview = null;
        }
        if (p != null) p.finish();
        if (h != 0) {
            if (mTorch) megler.CameraNative.torch(h, false);
            megler.CameraNative.stop(h);
            megler.CameraNative.close(h);
            Log.i(TAG, "camera " + mId + " closed");
            mExecutor.execute(() -> mCallback.onClosed(this));
            MeglerCameras.cameraCloses(mIndex);
        }
    }

    // ---------------------------------------------------------------- the stream

    /**
     * The size to stream at: a session's ImageReader's that takes YUV pictures (the largest, if more than one), else the camera's
     * nearest to 1280 x 720. A reader of JPEG takes photos, whose size is their own (CameraX's ImageCapture is beside its
     * ImageAnalysis, 1024 x 768 against 640 x 480: the analysis had none, where the stream took the photo's size).
     */
    private Size wantedSize(Session s) {
        Size want = null;
        for (Surface o : s.outputs) {
            ImageReader r = o.meglerImageReader;
            if (r == null || !takesYuv(r)) continue;
            if (want == null || (long) r.getWidth() * r.getHeight() > (long) want.getWidth() * want.getHeight()) want = new Size(r.getWidth(), r.getHeight());
        }
        // (Then a reader's for the graphics processor, which is drawn on as a view is -- Flutter's -- where the camera has that size.)
        for (Surface o : s.outputs) {
            ImageReader r = o.meglerImageReader;
            if (want == null && r != null && r.meglerInColour())
                for (Size z : mSizes) if (z.getWidth() == r.getWidth() && z.getHeight() == r.getHeight()) want = z;
        }
        if (want != null) return want;
        Size best = mSizes[0];
        for (Size z : mSizes) if (Math.abs(z.getWidth() * z.getHeight() - 1280 * 720) < Math.abs(best.getWidth() * best.getHeight() - 1280 * 720)) best = z;
        return coarser(s, best);
    }

    /**
     * On a phone of two cores, for textures alone that the app draws itself (by numbers from 0 to 1 whatever the picture's size): the smallest size of the same form that is 540 pixels or more the short
     * way. Each picture is turned by the processor and given to OpenGL ES whole: 720 x 1280 for a round message of 480 x 480 took a BlackBerry Leap 36 to 46 ms each, and the preview had 3 to 8 a second.
     */
    private Size coarser(Session s, Size best) {
        if (Runtime.getRuntime().availableProcessors() > 2) return best;
        for (Surface o : s.outputs) if (o.meglerTexture == null || o.meglerTexture.meglerView != null || o.meglerImageReader != null || o.meglerView != null) return best;
        Size small = best;
        for (Size z : mSizes) {
            final int w = z.getWidth(), h = z.getHeight();
            if (Math.min(w, h) < 540 || w * h >= small.getWidth() * small.getHeight() || Math.abs(w * best.getHeight() - h * best.getWidth()) * 50 > h * best.getWidth()) continue;
            small = z;
        }
        return small;
    }

    /** Streams at the session's size from now on, the thread started when it is not running; false when the camera refuses. */
    private boolean stream(Session s, CaptureRequest request) {
        Size want = wantedSize(s);
        int fps = 30;
        Object range = request.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
        if (range instanceof Range && ((Range) range).getUpper() instanceof Integer) fps = (Integer) ((Range) range).getUpper();
        long h;
        synchronized (mLock) {
            if (mClosed || mHandle == 0) return false;
            if (want.equals(mStreaming)) return true;
            h = mHandle;
        }
        if (mStreaming != null) megler.CameraNative.stop(h);
        boolean ok = megler.CameraNative.start(h, want.getWidth(), want.getHeight(), fps);
        if (!ok) {
            // A size the camera has not, asked of an ImageReader: the nearest it has (the reader then gets nothing; said once).
            Size near = mSizes[0];
            for (Size z : mSizes)
                if (Math.abs(z.getWidth() - want.getWidth()) + Math.abs(z.getHeight() - want.getHeight()) < Math.abs(near.getWidth() - want.getWidth()) + Math.abs(near.getHeight() - want.getHeight()))
                    near = z;
            Log.w(TAG, "camera " + mId + " does not stream at " + want + "; it streams at " + near + ", and a surface of " + want + " gets no pictures");
            ok = megler.CameraNative.start(h, near.getWidth(), near.getHeight(), fps);
            want = near;
        }
        synchronized (mLock) {
            mStreaming = ok ? want : null;
            if (ok && mThread == null) {
                mThread = new Thread(this::run, "Camera2 " + mId);
                mThread.setDaemon(true);
                mThread.start();
            }
        }
        if (ok) Log.i(TAG, "camera " + mId + " streams at " + want + ", " + fps + " frames a second at most");
        return ok;
    }

    private void run() {
        while (true) {
            long h;
            synchronized (mLock) {
                if (mClosed || mThread != Thread.currentThread()) break;
                h = mHandle;
            }
            int news = megler.CameraNative.waitNews(h, 100);
            mStats.maybeSay(h);
            if ((news & megler.CameraNative.NEWS_FOCUSED) != 0) focused(true);
            else if ((news & megler.CameraNative.NEWS_NOT_FOCUSED) != 0) focused(false);
            if ((news & megler.CameraNative.NEWS_FRAME) != 0) {
                try {
                    picture(h);
                } catch (RuntimeException e) {
                    Log.e(TAG, "camera " + mId + ": a picture could not be given out", e);
                }
            }
            if ((news & megler.CameraNative.NEWS_GONE) != 0) {
                Log.e(TAG, "camera " + mId + " stopped: it was taken away or is gone");
                mExecutor.execute(() -> mCallback.onDisconnected(this));
                break;
            }
        }
    }

    private void focused(boolean inFocus) {
        synchronized (mLock) {
            if (mAfScanning) {
                mAfScanning = false;
                mAfState = inFocus ? CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED : CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED;
            } else if (mAfMode == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE || mAfMode == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO) {
                mAfState = inFocus ? CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED : CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED;
            }
        }
    }

    /** A request's focus, torch and triggers given to the camera before its picture. */
    private void controls(long h, CaptureRequest r) {
        boolean focus = MeglerCameras.focuses(mInfo, mCaps), torchHere = MeglerCameras.hasTorch(mInfo, mCaps);
        Object mode = r.get(CaptureRequest.CONTROL_AF_MODE), trigger = r.get(CaptureRequest.CONTROL_AF_TRIGGER), flash = r.get(CaptureRequest.FLASH_MODE);
        int afMode = mode instanceof Integer ? (Integer) mode : CameraMetadata.CONTROL_AF_MODE_OFF;
        if (focus && afMode != mAfMode) {
            mAfMode = afMode;
            boolean continuous = afMode == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE || afMode == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO;
            megler.CameraNative.focus(h, continuous ? megler.CameraNative.FOCUS_CONTINUOUS : megler.CameraNative.FOCUS_NONE);
            synchronized (mLock) {
                mAfState = continuous ? CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN : CameraMetadata.CONTROL_AF_STATE_INACTIVE;
            }
        }
        if (focus && trigger instanceof Integer) {
            if ((Integer) trigger == CameraMetadata.CONTROL_AF_TRIGGER_START) {
                synchronized (mLock) {
                    mAfScanning = true;
                    mAfState = CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN;
                }
                megler.CameraNative.focus(h, megler.CameraNative.FOCUS_ONCE);
            } else if ((Integer) trigger == CameraMetadata.CONTROL_AF_TRIGGER_CANCEL) {
                synchronized (mLock) {
                    mAfScanning = false;
                    mAfState = CameraMetadata.CONTROL_AF_STATE_INACTIVE;
                }
            }
        }
        boolean torch = torchHere && flash instanceof Integer && (Integer) flash == CameraMetadata.FLASH_MODE_TORCH;
        if (torch != mTorch) {
            mTorch = torch;
            megler.CameraNative.torch(h, torch);
        }
    }

    /** A picture: the next queued request's, else the repeating one's, given to its surfaces, then its callbacks. */
    private void picture(long h) {
        Session s;
        Pending p;
        synchronized (mLock) {
            s = mSession;
            if (s == null || s.closed) return;
            p = s.queued.poll();
            if (p == null) p = s.repeating;
            if (p == null) return;
        }
        final long frame = ++mFrameNumber, timestamp = System.nanoTime();
        final Pending q = p;
        final Session ss = s;
        controls(h, p.request);
        if (p.callback != null) p.executor.execute(() -> q.callback.onCaptureStarted(ss, q.request, timestamp, frame));
        int size = megler.CameraNative.frameSize(h), fw = size >>> 16, fh = size & 0xffff;
        mStats.pictures++;
        List<Surface> views = null;
        for (Surface target : p.request.meglerTargets()) {
            if (target.meglerImageReader == null || target.meglerImageReader.meglerInColour()) {
                if (views == null) views = new ArrayList<>(2);
                views.add(target);
                continue;
            }
            try {
                if (target.meglerImageReader.getImageFormat() == ImageFormat.JPEG) photo(h, target.meglerImageReader, p.request, timestamp);
                else give(h, target, fw, fh, timestamp);
            } catch (RuntimeException e) {
                Log.e(TAG, "camera " + mId + ": a picture could not be given to a surface", e);
            }
        }
        if (views != null) preview(h, views);
        final TotalCaptureResult result = result(p, frame, timestamp);
        if (p.callback != null) {
            p.executor.execute(() -> q.callback.onCaptureCompleted(ss, q.request, result));
            if (p.last) p.executor.execute(() -> q.callback.onCaptureSequenceCompleted(ss, q.sequence, frame));
        }
        if (p.last && p != s.repeating) {
            boolean empty;
            synchronized (mLock) {
                empty = s.queued.isEmpty() && s.repeating == null;
            }
            if (empty && s.callback != null) s.executor.execute(() -> ss.callback.onReady(ss));
        }
    }

    /** Whether the light flashes for a photo: as the exposure's mode says, or, where that leaves it to the flash's own, a single flash. */
    private static int flash(CaptureRequest r) {
        final Object ae = r.get(CaptureRequest.CONTROL_AE_MODE), mode = r.get(CaptureRequest.FLASH_MODE);
        final int m = ae instanceof Integer ? (Integer) ae : CameraMetadata.CONTROL_AE_MODE_ON;
        if (m == CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH) return megler.CameraNative.FLASH_ON;
        if (m == CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH || m == CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE) return megler.CameraNative.FLASH_AUTO;
        return mode instanceof Integer && (Integer) mode == CameraMetadata.FLASH_MODE_SINGLE ? megler.CameraNative.FLASH_ON : megler.CameraNative.FLASH_OFF;
    }

    /** A photo, of the reader's size, as the request has it. */
    private void photo(long h, ImageReader reader, CaptureRequest r, long timestamp) {
        final Object quality = r.get(CaptureRequest.JPEG_QUALITY), turned = r.get(CaptureRequest.JPEG_ORIENTATION), where = r.get(CaptureRequest.JPEG_GPS_LOCATION);
        megler.Photo.Place place = null;
        if (where instanceof android.location.Location) {
            final android.location.Location l = (android.location.Location) where;
            place = new megler.Photo.Place(l.getLatitude(), l.getLongitude(), l.getAltitude(), l.getTime());
        }
        final byte[] jpeg = megler.Photo.take(h, reader.getWidth(), reader.getHeight(), quality instanceof Number ? ((Number) quality).intValue() & 0xff : 95,
                turned instanceof Integer ? ((Integer) turned % 360 + 360) % 360 : 0, place, flash(r));
        if (jpeg == null) {
            Log.e(TAG, "camera " + mId + ": a photo of " + reader.getWidth() + "x" + reader.getHeight() + " was not taken");
            return;
        }
        Log.i(TAG, "camera " + mId + ": a photo of " + reader.getWidth() + "x" + reader.getHeight() + ", " + (jpeg.length >> 10) + " KB");
        reader.meglerPhoto(jpeg, timestamp);
    }

    private static boolean takesYuv(ImageReader r) { return r.getImageFormat() == ImageFormat.YUV_420_888 || r.getImageFormat() == ImageFormat.NV21; }

    /** One picture to an ImageReader, as NV21's bytes in a direct buffer of the reader's. */
    private void give(long h, Surface target, int fw, int fh, long timestamp) {
        ImageReader reader = target.meglerImageReader;
        if (reader.getWidth() != fw || reader.getHeight() != fh) {
            if (!mSaidSize && takesYuv(reader))
                Log.w(TAG, "camera " + mId + " streams at " + fw + "x" + fh + "; an ImageReader of " + reader.getWidth() + "x" + reader.getHeight() + " gets no pictures");
            mSaidSize |= takesYuv(reader);
            return;
        }
        long t0 = System.nanoTime();
        java.nio.ByteBuffer data = reader.meglerDequeue();
        if (data == null) return;
        if (megler.CameraNative.copyFrameTo(h, data, ImageFormat.NV21) < 0) {
            reader.meglerCancel(data);
            return;
        }
        reader.meglerQueue(data, timestamp);
        mStats.images++;
        mStats.imageNs += System.nanoTime() - t0;
    }

    /**
     * The picture to the views and textures of a request, drawn on the preview's thread from a copy of it; none while that
     * thread still draws the picture before.
     */
    private void preview(long h, List<Surface> targets) {
        Preview p;
        synchronized (mLock) {
            if (mClosed) return;
            if (mPreview == null) {
                mPreview = new Preview(h);
                mPreview.start();
            }
            p = mPreview;
        }
        if (!p.idle()) {
            mStats.previewsSkipped++;
            return;
        }
        if (!megler.CameraNative.holdView(h)) return;
        p.hand(targets);
    }

    /** The preview's thread: each picture handed to it turned upright and posted to its surfaces. */
    private final class Preview extends Thread {
        private final long h;
        private List<Surface> mWork;
        private boolean mBusy, mEnd;

        Preview(long h) {
            super("Camera2 " + mId + " preview");
            this.h = h;
            setDaemon(true);
        }

        synchronized boolean idle() { return !mBusy && !mEnd; }

        synchronized void hand(List<Surface> targets) {
            mWork = targets;
            mBusy = true;
            notifyAll();
        }

        void finish() {
            synchronized (this) {
                mEnd = true;
                notifyAll();
            }
            if (Thread.currentThread() == this) return;
            try {
                join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override public void run() {
            while (true) {
                List<Surface> work;
                synchronized (this) {
                    while (mWork == null && !mEnd) {
                        try {
                            wait();
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                    if (mEnd) return;
                    work = mWork;
                    mWork = null;
                }
                int size = megler.CameraNative.viewSize(h);
                for (Surface target : work) {
                    try {
                        show(h, target, size >>> 16, size & 0xffff);
                    } catch (RuntimeException e) {
                        Log.e(TAG, "camera " + mId + ": a picture could not be shown", e);
                    }
                }
                synchronized (this) {
                    mBusy = false;
                }
            }
        }
    }

    /** One picture, held for the view, to a SurfaceView's or a SurfaceTexture's surface (or any other) turned upright. */
    private void show(long h, Surface target, int fw, int fh) {
        android.view.SurfaceView view = target.meglerView;
        SurfaceTexture texture = target.meglerTexture;
        // A SurfaceView whose window has not yet shown the last picture is not given another: the window would draw only the latest.
        if (view != null && !view.meglerFrameDrawn()) return;
        boolean front = mInfo[0] == 1;
        int orientation = ((mInfo[1] % 360) + 360) % 360, rot = front ? (360 - orientation) % 360 : orientation;
        // An image reader's picture is as the sensor has it, neither turned nor mirrored: who takes it turns it (Android tells the view's way apart from the picture).
        if (texture instanceof megler.media.ReaderTexture) {
            rot = 0;
            front = false;
        }
        // (A texture the app draws itself: the picture as the sensor has it, its turn in the texture's matrix, as android.hardware.Camera's.)
        final int turn = view == null && texture != null && texture.meglerView == null ? rot : 0;
        if (turn != 0) rot = 0;
        if (fw <= 0 || fh <= 0) return;
        int bw = rot % 180 == 0 ? fw : fh, bh = rot % 180 == 0 ? fh : fw;
        Bitmap b = mShown[mNext];
        if (b == null || b.getWidth() != bw || b.getHeight() != bh) b = mShown[mNext] = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        long t0 = System.nanoTime();
        if (!megler.CameraNative.renderView(h, b, rot, front)) return;
        long t1 = System.nanoTime();
        boolean posted = false;
        if (view != null) {
            posted = view.meglerPostBitmap(b);
        } else if (texture != null) {
            posted = turn != 0 ? texture.meglerPostBitmap(b, System.nanoTime(), turn) : texture.meglerPostBitmap(b);
        } else if (target.isValid()) {
            Canvas c = target.lockCanvas(null);
            if (c != null) {
                try {
                    c.drawBitmap(b, null, new Rect(0, 0, c.getWidth(), c.getHeight()), mPaint);
                } finally {
                    target.unlockCanvasAndPost(c);
                }
            }
        }
        if (posted) mNext ^= 1;
        mStats.drawn(t1 - t0, System.nanoTime() - t1);
    }

    /**
     * What the camera's threads did, said every ten seconds while it streams: the pictures, the images given to readers and
     * how long each copy took, the previews drawn and how long drawing and posting took, and those not drawn because the one
     * before was still being drawn; with the core's count of pictures kept and of those dropped for coming too soon.
     */
    private final class Stats {
        long since, pictures, images, imageNs, previewsSkipped, lastKept, lastDropped;
        long previews, drawNs, postNs;              // the preview's thread's
        final long[] counts = new long[2];

        synchronized void drawn(long draw, long post) {
            previews++;
            drawNs += draw;
            postNs += post;
        }

        void maybeSay(long h) {
            long now = System.nanoTime();
            if (since == 0) since = now;
            if (now - since < 10_000_000_000L) return;
            megler.CameraNative.counts(h, counts);
            long kept = counts[0] - lastKept, dropped = counts[1] - lastDropped, shown, draw, post;
            synchronized (this) {
                shown = previews;
                draw = drawNs;
                post = postNs;
                previews = drawNs = postNs = 0;
            }
            if (pictures > 0 || kept > 0)
                Log.i(TAG, String.format(java.util.Locale.ROOT,
                        "camera %s, %.1f s: %d pictures from the core (it kept %d, dropped %d that came sooner than asked for); %d images to readers (%.1f ms each to copy); %d previews drawn (%.1f ms each to turn, %.1f to post), %d pictures not drawn while the one before was",
                        mId, (now - since) / 1e9, pictures, kept, dropped, images, images > 0 ? imageNs / 1e6 / images : 0.0, shown,
                        shown > 0 ? draw / 1e6 / shown : 0.0, shown > 0 ? post / 1e6 / shown : 0.0, previewsSkipped));
            lastKept = counts[0];
            lastDropped = counts[1];
            since = now;
            pictures = images = imageNs = previewsSkipped = 0;
        }
    }

    /** The result of a picture: the request's values said back, and the picture's own. */
    private TotalCaptureResult result(Pending p, long frame, long timestamp) {
        TotalCaptureResult r = new TotalCaptureResult((CameraMetadataNative) null, 0);
        for (Object k : p.request.getKeys()) {
            CaptureRequest.Key key = (CaptureRequest.Key) k;
            r.meglerSet(new CaptureResult.Key(key.getName(), Object.class), p.request.get(key));
        }
        int afState;
        synchronized (mLock) {
            afState = MeglerCameras.focuses(mInfo, mCaps) ? mAfState : CameraMetadata.CONTROL_AF_STATE_INACTIVE;
        }
        r.meglerSet(CaptureResult.SENSOR_TIMESTAMP, timestamp);
        r.meglerSet(CaptureResult.CONTROL_AF_STATE, afState);
        r.meglerSet(CaptureResult.CONTROL_AE_STATE, CameraMetadata.CONTROL_AE_STATE_CONVERGED);
        r.meglerSet(CaptureResult.CONTROL_AWB_STATE, CameraMetadata.CONTROL_AWB_STATE_CONVERGED);
        r.meglerSet(CaptureResult.FLASH_STATE, MeglerCameras.hasTorch(mInfo, mCaps) ? (mTorch ? CameraMetadata.FLASH_STATE_FIRED : CameraMetadata.FLASH_STATE_READY)
                                                                               : CameraMetadata.FLASH_STATE_UNAVAILABLE);
        r.meglerSet(CaptureResult.LENS_STATE, CameraMetadata.LENS_STATE_STATIONARY);
        r.meglerSet(CaptureResult.SENSOR_FRAME_DURATION, 33333333L);
        r.meglerSet(CaptureResult.SENSOR_EXPOSURE_TIME, 16666666L);
        r.meglerSet(CaptureResult.SENSOR_SENSITIVITY, 100);
        r.meglerSet(CaptureResult.REQUEST_PIPELINE_DEPTH, (byte) 3);
        r.meglerSet(CaptureResult.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF);
        r.meglerFrom(mId, p.request, frame, p.sequence);
        return r;
    }

    // ---------------------------------------------------------------- the session

    /** A request waiting for its picture: its callback and executor, its sequence, and whether it ends the sequence. */
    private static final class Pending {
        final CaptureRequest request;
        final CameraCaptureSession.CaptureCallback callback;
        final Executor executor;
        final int sequence;
        final boolean last;

        Pending(CaptureRequest request, CameraCaptureSession.CaptureCallback callback, Executor executor, int sequence, boolean last) {
            this.request = request;
            this.callback = callback;
            this.executor = executor;
            this.sequence = sequence;
            this.last = last;
        }
    }

    final class Session extends CameraCaptureSession {
        final List<Surface> outputs;
        final List<Size> deferred;
        final CameraCaptureSession.StateCallback callback;
        final Executor executor;
        final ArrayDeque<Pending> queued = new ArrayDeque<>();
        Pending repeating;
        boolean closed;

        Session(List<Surface> outputs, List<Size> deferred, CameraCaptureSession.StateCallback callback, Executor executor) {
            this.outputs = outputs;
            this.deferred = deferred;
            this.callback = callback;
            this.executor = executor;
        }

        private void check(CaptureRequest request) {
            if (request == null) throw new IllegalArgumentException("request must not be null");
            synchronized (mLock) {
                if (closed || mClosed) throw new IllegalStateException("Session has been closed; further changes are illegal.");
            }
        }

        private void active(CaptureRequest request) {
            if (stream(this, request) && callback != null) executor.execute(() -> callback.onActive(this));
        }

        private int queue(List requests, CaptureCallback cb, Executor e) {
            if (requests == null || requests.isEmpty()) throw new IllegalArgumentException("Requests must have at least one element");
            for (Object r : requests) check((CaptureRequest) r);
            int sequence;
            synchronized (mLock) {
                sequence = mNextSequence++;
                for (int i = 0; i < requests.size(); i++) queued.add(new Pending((CaptureRequest) requests.get(i), cb, e, sequence, i == requests.size() - 1));
            }
            active((CaptureRequest) requests.get(0));
            return sequence;
        }

        private int repeat(List requests, CaptureCallback cb, Executor e) {
            if (requests == null || requests.isEmpty()) throw new IllegalArgumentException("Requests must have at least one element");
            CaptureRequest r = (CaptureRequest) requests.get(0);
            check(r);
            Pending last;
            int sequence;
            synchronized (mLock) {
                sequence = mNextSequence++;
                last = repeating;
                repeating = new Pending(r, cb, e, sequence, false);
            }
            ended(last);
            active(r);
            return sequence;
        }

        /** A repeating request replaced or stopped: its sequence ends at the last picture it had. */
        private void ended(Pending last) {
            if (last == null || last.callback == null) return;
            final long frame = mFrameNumber;
            last.executor.execute(() -> {
                if (frame > 0) last.callback.onCaptureSequenceCompleted(this, last.sequence, frame);
                else last.callback.onCaptureSequenceAborted(this, last.sequence);
            });
        }

        @Override public int capture(CaptureRequest request, CaptureCallback cb, Handler handler) {
            List<CaptureRequest> l = new ArrayList<>();
            l.add(request);
            return queue(l, cb, executorOf(handler));
        }
        @Override public int captureBurst(List requests, CaptureCallback cb, Handler handler) { return queue(requests, cb, executorOf(handler)); }
        @Override public int captureSingleRequest(CaptureRequest request, Executor e, CaptureCallback cb) {
            List<CaptureRequest> l = new ArrayList<>();
            l.add(request);
            return queue(l, cb, e);
        }
        @Override public int captureBurstRequests(List requests, Executor e, CaptureCallback cb) { return queue(requests, cb, e); }
        @Override public int setRepeatingRequest(CaptureRequest request, CaptureCallback cb, Handler handler) {
            List<CaptureRequest> l = new ArrayList<>();
            l.add(request);
            return repeat(l, cb, executorOf(handler));
        }
        @Override public int setSingleRepeatingRequest(CaptureRequest request, Executor e, CaptureCallback cb) {
            List<CaptureRequest> l = new ArrayList<>();
            l.add(request);
            return repeat(l, cb, e);
        }
        @Override public int setRepeatingBurst(List requests, CaptureCallback cb, Handler handler) { return repeat(requests, cb, executorOf(handler)); }
        @Override public int setRepeatingBurstRequests(List requests, Executor e, CaptureCallback cb) { return repeat(requests, cb, e); }

        @Override public void stopRepeating() {
            Pending last;
            synchronized (mLock) {
                if (closed) throw new IllegalStateException("Session has been closed; further changes are illegal.");
                last = repeating;
                repeating = null;
            }
            ended(last);
            if (callback != null) executor.execute(() -> callback.onReady(this));
        }

        @Override public void abortCaptures() {
            List<Pending> dropped;
            synchronized (mLock) {
                if (closed) throw new IllegalStateException("Session has been closed; further changes are illegal.");
                dropped = new ArrayList<>(queued);
                queued.clear();
            }
            for (Pending p : dropped)
                if (p.last && p.callback != null) p.executor.execute(() -> p.callback.onCaptureSequenceAborted(this, p.sequence));
            if (callback != null) executor.execute(() -> callback.onReady(this));
        }

        @Override public void close() {
            synchronized (mLock) {
                if (mSession == this) mSession = null;
            }
            closeQuietly();
        }

        void closeQuietly() {
            Pending last;
            synchronized (mLock) {
                if (closed) return;
                closed = true;
                last = repeating;
                repeating = null;
                queued.clear();
            }
            ended(last);
            if (callback != null) executor.execute(() -> callback.onClosed(this));
        }

        @Override public CameraDevice getDevice() { return MeglerCameraDevice.this; }
        @Override public Surface getInputSurface() { return null; }
        @Override public boolean isReprocessable() { return false; }
        @Override public void prepare(Surface surface) { if (callback != null) executor.execute(() -> callback.onSurfacePrepared(this, surface)); }
        @Override public void prepare(int maxCount, Surface surface) { prepare(surface); }
        @Override public void finalizeOutputConfigurations(List outputs) {
            if (outputs == null) return;
            synchronized (mLock) {
                for (Object o : outputs)
                    for (Object s : ((OutputConfiguration) o).getSurfaces()) if (s != null && !this.outputs.contains(s)) this.outputs.add((Surface) s);
            }
        }
        @Override public void tearDown(Surface surface) {}
    }
}

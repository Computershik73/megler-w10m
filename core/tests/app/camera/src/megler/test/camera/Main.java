package megler.test.camera;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The old camera API as a code scanner uses it (core/src/drivers/mg_java_camera.c and the overlay's android.hardware.Camera),
 * on the test's stand-in for the shell's cameras (core/tests/mg_camera_standin.c): a camera at the back turned 90 degrees,
 * with focus and a torch, and one at the front turned 270, whose pictures are four quarters of known colours with their
 * number in the first four bytes. The top half of the screen is a SurfaceView for the back camera's preview, the bottom
 * half a TextureView for the front camera's. A thread of the app's goes through the steps and says how each went; the back
 * camera is opened on a HandlerThread, whose looper its callbacks must come on, the front one on that plain thread, whose
 * callbacks must come on the main looper. While a preview runs for the test to look at, the app waits for a tap.
 *
 * The TextureView is framed as VK mp3 mod frames its scanner's (BarcodeViewfinderLayout, below): its corners painted over
 * with a path toggled to inverse, and a marker at each corner drawn in a layer.
 *
 * When the test has the stand-in refuse every camera (as Windows does when the user has said no), the first open fails as
 * Android's does, and that is the whole run.
 */
public class Main extends Activity {
    private static final String T = "CameraTest";
    /* The stand-in's quarters, luma, U, V: top left red, top right green, bottom left blue, bottom right white. */
    private static final int[][] QUARTERS = { { 81, 90, 240 }, { 145, 54, 34 }, { 41, 240, 110 }, { 235, 128, 128 } };
    private SurfaceView surfaceView;
    private TextureView textureView;
    private final CountDownLatch surfaceReady = new CountDownLatch(1), textureReady = new CountDownLatch(1);
    private volatile CountDownLatch tapped = new CountDownLatch(1);
    private volatile boolean permissionGranted;
    private Handler cameraHandler;
    private int ok, failed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i(T, "onCreate");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        surfaceView = new SurfaceView(this);
        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder h) { surfaceReady.countDown(); }
            public void surfaceChanged(SurfaceHolder h, int format, int w, int ht) {}
            public void surfaceDestroyed(SurfaceHolder h) {}
        });
        root.addView(surfaceView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        textureView = new TextureView(this);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { textureReady.countDown(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture t) {}
        });
        Viewfinder frame = new Viewfinder(this);
        frame.addView(textureView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        HandlerThread looper = new HandlerThread("CameraLooper");
        looper.start();
        cameraHandler = new Handler(looper.getLooper());
        new Thread(this::steps, "steps").start();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) tapped.countDown();
        return super.dispatchTouchEvent(e);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) return;
        int[] s = new int[2], t = new int[2];
        surfaceView.getLocationOnScreen(s);
        textureView.getLocationOnScreen(t);
        Log.i(T, "layout surface=" + s[0] + "," + s[1] + "," + surfaceView.getWidth() + "x" + surfaceView.getHeight() + " texture=" + t[0] + "," + t[1] + ","
                + textureView.getWidth() + "x" + textureView.getHeight());
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        permissionGranted = request == 5 && results.length == 1 && results[0] == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.i(T, "onDestroy");
    }

    /**
     * What VK mp3 mod's BarcodeViewfinderLayout does round its QR scanner's TextureView: once its children have drawn, it rounds
     * the corners by filling a rounded rectangle the size of its canvas, toggled to inverse in its constructor, in white -- the
     * four corners outside it -- and draws a marker at each corner in a layer of the canvas's size, turned about its middle,
     * with a paint that clears under a translucent one. On Android the canvas is the view's own (a hardware-accelerated
     * view draws into a display list of its size).
     */
    private static final class Viewfinder extends FrameLayout {
        private final Path invRoundRect = new Path(), marker = new Path();
        private final Paint white = new Paint(), fill = new Paint(), clear = new Paint(), stroke = new Paint();

        Viewfinder(Context c) {
            super(c);
            setWillNotDraw(false);
            white.setColor(0xFFFFFFFF);
            fill.setColor(0x99FFFFFF);
            clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            clear.setColor(0xFF000000);
            stroke.setColor(0x26000000);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2);
            marker.moveTo(0, 0);
            marker.rLineTo(30, 0);
            marker.rLineTo(0, 8);
            marker.rLineTo(-22, 0);
            marker.rLineTo(0, 22);
            marker.rLineTo(-8, 0);
            marker.close();
            invRoundRect.toggleInverseFillType();
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (invRoundRect.isEmpty()) {
                Log.i(T, "viewfinder canvas=" + canvas.getWidth() + "x" + canvas.getHeight() + " view=" + getWidth() + "x" + getHeight());
                invRoundRect.addRoundRect(new RectF(0, 0, canvas.getWidth(), canvas.getHeight()), 24, 24, Path.Direction.CW);
            }
            canvas.drawPath(invRoundRect, white);
            canvas.saveLayer(0, 0, canvas.getWidth(), canvas.getHeight(), null, Canvas.ALL_SAVE_FLAG);
            for (int i = 0; i < 4; i++) {
                canvas.save();
                canvas.rotate(90 * i, canvas.getWidth() / 2f, canvas.getHeight() / 2f);
                canvas.translate(16, 16);
                canvas.drawPath(marker, stroke);
                canvas.drawPath(marker, clear);
                canvas.drawPath(marker, fill);
                canvas.restore();
            }
            canvas.restore();
        }
    }

    /* ------------------------------------------------------------ the steps */

    private interface Step { boolean run() throws Exception; }

    private void step(String name, Step s) {
        boolean good;
        try {
            good = s.run();
        } catch (Throwable e) {
            Log.e(T, name + " threw", e);
            good = false;
        }
        if (good) ok++;
        else failed++;
        Log.i(T, name + (good ? " ok" : " FAILED"));
    }

    /** Runs `r` on the camera's looper thread and waits for it. */
    /**
     * Camera2's torch, whose camera nobody has open: on and off as asked, a callback told of the camera with a light alone, and
     * of its torch at once. A camera the app opens has the torch go out, and closed again it may be lit; asked for meanwhile it
     * is not to be had, and is tried that once.
     */
    private boolean flashlight() throws Exception {
        final android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) getSystemService(Context.CAMERA_SERVICE);
        final StringBuffer heard = new StringBuffer();
        final android.hardware.camera2.CameraManager.TorchCallback told = new android.hardware.camera2.CameraManager.TorchCallback() {
            @Override public void onTorchModeChanged(String id, boolean on) { heard.append(id).append(on ? "+ " : "- "); }
            @Override public void onTorchModeUnavailable(String id) { heard.append(id).append("x "); }
        };
        cm.registerTorchCallback(told, new android.os.Handler(android.os.Looper.getMainLooper()));
        boolean right = heardSoon(heard, "0- ");
        cm.setTorchMode("0", true);
        right &= heardSoon(heard, "0- 0+ ");
        cm.setTorchMode("0", false);
        right &= heardSoon(heard, "0- 0+ 0- ");
        cm.setTorchMode("0", true);
        right &= heardSoon(heard, "0- 0+ 0- 0+ ");
        final Camera own = onLooper(() -> Camera.open(0));
        right &= heardSoon(heard, "0- 0+ 0- 0+ 0x ");
        cm.setTorchMode("0", true);
        right &= heardSoon(heard, "0- 0+ 0- 0+ 0x 0x ");
        Thread.sleep(400);
        own.release();
        right &= heardSoon(heard, "0- 0+ 0- 0+ 0x 0x 0- ");
        cm.unregisterTorchCallback(told);
        cm.setTorchMode("0", true);
        Thread.sleep(700);
        cm.setTorchMode("0", false);
        Thread.sleep(700);
        Log.i(T, "flashlight heard " + heard);
        return right && heard.toString().equals("0- 0+ 0- 0+ 0x 0x 0- ");
    }

    /** Whether the torch's callback has been told just that within some seconds. */
    private static boolean heardSoon(StringBuffer heard, String what) throws InterruptedException {
        for (int i = 0; i < 400 && !heard.toString().equals(what); i++) Thread.sleep(20);
        return heard.toString().equals(what);
    }

    private <V> V onLooper(java.util.concurrent.Callable<V> r) throws Exception {
        final Object[] out = new Object[2];
        final CountDownLatch done = new CountDownLatch(1);
        cameraHandler.post(() -> {
            try {
                out[0] = r.call();
            } catch (Throwable e) {
                out[1] = e;
            }
            done.countDown();
        });
        if (!done.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("the camera's looper did not answer");
        if (out[1] instanceof Exception) throw (Exception) out[1];
        if (out[1] != null) throw new RuntimeException((Throwable) out[1]);
        return (V) out[0];
    }

    private static String message(Throwable e) { return e.getClass().getName() + ": " + e.getMessage(); }

    /** The frame's number (the stand-in's first four bytes), and whether every other byte of its NV21 is its quarter's. */
    private static int number(byte[] d) { return (d[0] & 255) | (d[1] & 255) << 8 | (d[2] & 255) << 16 | (d[3] & 255) << 24; }

    private static boolean right(byte[] d, int w, int h) {
        if (d == null || d.length < w * h * 3 / 2) return false;
        for (int y = 0; y < h; y++)
            for (int x = y == 0 ? 4 : 0; x < w; x++)
                if ((d[y * w + x] & 255) != QUARTERS[(y < h / 2 ? 0 : 2) + (x < w / 2 ? 0 : 1)][0]) return false;
        for (int y = 0; y < h / 2; y++)
            for (int x = 0; x < w / 2; x++) {
                int[] q = QUARTERS[(y < h / 4 ? 0 : 2) + (x < w / 4 ? 0 : 1)];
                int at = w * h + (y * (w / 2) + x) * 2;
                if ((d[at] & 255) != q[2] || (d[at + 1] & 255) != q[1]) return false;
            }
        return true;
    }

    /** What a preview callback was given: the arrays (null kept), their numbers and threads, and whether each was right. */
    private static final class Frames implements Camera.PreviewCallback {
        final int w, h;
        final ArrayList<byte[]> arrays = new ArrayList<>();
        final ArrayList<Integer> numbers = new ArrayList<>();
        final ArrayList<String> threads = new ArrayList<>();
        volatile boolean allRight = true;
        final long sleepMs;
        Frames(int w, int h, long sleepMs) { this.w = w; this.h = h; this.sleepMs = sleepMs; }
        public void onPreviewFrame(byte[] data, Camera camera) {
            synchronized (this) {
                arrays.add(data);
                numbers.add(data != null ? number(data) : -1);
                threads.add(Thread.currentThread().getName());
                if (data != null && !right(data, w, h)) allRight = false;
                notifyAll();
            }
            if (sleepMs > 0) {
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        synchronized int count() { return arrays.size(); }
        synchronized boolean await(int n, long ms) throws InterruptedException {
            long until = System.currentTimeMillis() + ms;
            while (arrays.size() < n && System.currentTimeMillis() < until) wait(Math.max(1, until - System.currentTimeMillis()));
            return arrays.size() >= n;
        }
        /** Each number above the one before. */
        synchronized boolean rising() {
            int last = 0;
            for (int n : numbers) {
                if (n == -1) continue;
                if (n <= last) return false;
                last = n;
            }
            return true;
        }
        synchronized boolean allOn(String thread) {
            for (String t : threads) if (!t.equals(thread)) return false;
            return true;
        }
    }

    private static final class Focus implements Camera.AutoFocusCallback {
        volatile int calls;
        volatile boolean success;
        volatile String thread;
        final CountDownLatch done = new CountDownLatch(1);
        public void onAutoFocus(boolean s, Camera camera) {
            calls++;
            success = s;
            thread = Thread.currentThread().getName();
            done.countDown();
        }
    }

    private static boolean has(List<String> l, String... want) { return l != null && l.containsAll(Arrays.asList(want)); }

    private static boolean hasSize(List<Camera.Size> l, int w, int h) {
        if (l == null) return false;
        for (Camera.Size s : l) if (s.width == w && s.height == h) return true;
        return false;
    }

    private Camera back;

    private void steps() {
        /* Refused (the test's second run): the first open fails as Android's does, and nothing else is tried. */
        try {
            Camera c = onLooper(() -> Camera.open(0));
            c.release();
        } catch (RuntimeException e) {
            Log.i(T, "open refused " + message(e) + " cameras=" + Camera.getNumberOfCameras());
            step("denied", () -> "Fail to connect to camera service".equals(e.getMessage()) && Camera.getNumberOfCameras() == 2);
            /*
             * Enumerated again and again, as a web page's navigator.mediaDevices is through Chromium's VideoCapture (a
             * Camera.open of each camera, or its characteristics): each open refused at once, the characteristics there all the
             * same, as Android answers an app without the camera permission; Windows asked once a camera (the test counts it).
             */
            step("denied-again", () -> {
                android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) getSystemService(Context.CAMERA_SERVICE);
                int refusals = 0, described = 0;
                long began = android.os.SystemClock.uptimeMillis();
                for (int round = 0; round < 5; round++) {
                    for (int id = 0; id < 2; id++) {
                        final int which = id;
                        try {
                            onLooper(() -> Camera.open(which)).release();
                        } catch (RuntimeException r) {
                            if ("Fail to connect to camera service".equals(r.getMessage())) refusals++;
                        }
                        android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics(String.valueOf(id));
                        Integer facing = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                        if (facing != null && facing == (id == 0 ? android.hardware.camera2.CameraMetadata.LENS_FACING_BACK
                                                                 : android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT)) described++;
                    }
                }
                Log.i(T, "denied again refusals=" + refusals + " described=" + described + " took=" + (android.os.SystemClock.uptimeMillis() - began));
                return refusals == 10 && described == 10;
            });
            Log.i(T, "done ok=" + ok + " failed=" + failed);
            return;
        } catch (Exception e) {
            Log.e(T, "the first open did not come back", e);
        }

        step("permission", () -> {
            requestPermissions(new String[] { Manifest.permission.CAMERA }, 5);
            for (int i = 0; i < 100 && !permissionGranted; i++) Thread.sleep(50);
            return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED && permissionGranted;
        });
        step("features", () -> {
            PackageManager pm = getPackageManager();
            return pm.hasSystemFeature(PackageManager.FEATURE_CAMERA) && pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
                    && pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) && pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_AUTOFOCUS)
                    && pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH) && !pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_EXTERNAL);
        });
        step("info", () -> {
            Camera.CameraInfo b = new Camera.CameraInfo(), f = new Camera.CameraInfo();
            Camera.getCameraInfo(0, b);
            Camera.getCameraInfo(1, f);
            Log.i(T, "info cameras=" + Camera.getNumberOfCameras() + " back=" + b.facing + "/" + b.orientation + " front=" + f.facing + "/" + f.orientation);
            boolean refused = false;
            try {
                Camera.getCameraInfo(5, b);
            } catch (RuntimeException e) {
                refused = "Unknown camera ID".equals(e.getMessage());
            }
            return Camera.getNumberOfCameras() == 2 && b.facing == Camera.CameraInfo.CAMERA_FACING_BACK && b.orientation == 90
                    && f.facing == Camera.CameraInfo.CAMERA_FACING_FRONT && f.orientation == 270 && refused;
        });
        step("open", () -> {
            back = onLooper(Camera::open);
            String bad = "";
            try {
                onLooper(() -> Camera.open(9));
            } catch (RuntimeException e) {
                bad = e.getMessage();
            }
            return back != null && "Fail to connect to camera service".equals(bad);
        });
        if (back == null) {
            Log.i(T, "done ok=" + ok + " failed=" + failed);
            return;
        }
        step("busy", () -> {
            try {
                onLooper(() -> Camera.open(0)).release();
                return false;
            } catch (RuntimeException e) {
                return "Fail to connect to camera service".equals(e.getMessage());
            }
        });
        step("parameters", this::parameters);
        step("orientation", () -> {
            back.setDisplayOrientation(90);
            try {
                back.setDisplayOrientation(45);
                return false;
            } catch (RuntimeException e) {
                return true;
            }
        });

        /*
         * Buffers added before the callback: A, then one too small, then B and C. Frames go into A, then the small one is
         * taken off and the frame given as null (buffers remain), then B, then C, and none after: Android's JNI does that.
         */
        final int size = 320 * 240 * 3 / 2;
        final byte[] a = new byte[size], small = new byte[100], b = new byte[size], c = new byte[size + 64];
        final Frames withBuffer = new Frames(320, 240, 0);
        step("buffers", () -> {
            back.addCallbackBuffer(a);
            back.addCallbackBuffer(small);
            back.addCallbackBuffer(b);
            back.addCallbackBuffer(c);
            back.setPreviewCallbackWithBuffer(withBuffer);
            if (!surfaceReady.await(30, TimeUnit.SECONDS)) return false;
            back.setPreviewDisplay(surfaceView.getHolder());
            back.startPreview();
            boolean four = withBuffer.await(4, 20000);
            Thread.sleep(500);
            Log.i(T, "buffers got=" + withBuffer.count() + " numbers=" + withBuffer.numbers + " threads=" + withBuffer.threads);
            synchronized (withBuffer) {
                return four && withBuffer.count() == 4 && withBuffer.arrays.get(0) == a && withBuffer.arrays.get(1) == null && withBuffer.arrays.get(2) == b
                        && withBuffer.arrays.get(3) == c && withBuffer.allRight && withBuffer.rising() && withBuffer.allOn("CameraLooper");
            }
        });
        /* The preview on the SurfaceView, for the test to look at; a tap goes on. */
        step("preview", () -> {
            Log.i(T, "preview running");
            boolean seen = tapped.await(120, TimeUnit.SECONDS);
            tapped = new CountDownLatch(1);
            return seen;
        });
        step("autofocus", () -> {
            Focus f = new Focus(), cancelled = new Focus();
            back.autoFocus(f);
            boolean answered = f.done.await(10, TimeUnit.SECONDS);
            back.autoFocus(cancelled);
            back.cancelAutoFocus();
            Thread.sleep(500);
            Log.i(T, "autofocus success=" + f.success + " calls=" + f.calls + " thread=" + f.thread + " cancelled=" + cancelled.calls);
            return answered && f.success && f.calls == 1 && "CameraLooper".equals(f.thread) && cancelled.calls == 0;
        });
        step("torch", () -> {
            Camera.Parameters p = back.getParameters();
            p.setFlashMode(Camera.Parameters.FLASH_MODE_TORCH);
            back.setParameters(p);
            Log.i(T, "torch on: " + back.getParameters().getFlashMode());
            Thread.sleep(200);
            p.setFlashMode(Camera.Parameters.FLASH_MODE_OFF);
            back.setParameters(p);
            return Camera.Parameters.FLASH_MODE_OFF.equals(back.getParameters().getFlashMode());
        });
        /* setPreviewCallback: a new array for each frame; one at a time, so that a slow callback misses frames rather than queueing them. */
        step("callback", () -> {
            Frames each = new Frames(320, 240, 150);
            back.setPreviewCallback(each);
            boolean five = each.await(5, 20000);
            back.setPreviewCallback(null);
            Thread.sleep(400);
            int n = each.count();
            Thread.sleep(400);
            boolean distinct, gaps = false;
            synchronized (each) {
                distinct = each.arrays.size() == new java.util.IdentityHashMap<byte[], Boolean>() {{ for (byte[] x : each.arrays) put(x, Boolean.TRUE); }}.size();
                for (int i = 1; i < each.numbers.size(); i++) if (each.numbers.get(i) - each.numbers.get(i - 1) > 1) gaps = true;
            }
            Log.i(T, "callback got=" + n + " numbers=" + each.numbers);
            return five && each.count() == n && distinct && gaps && each.allRight && each.rising() && each.allOn("CameraLooper") && !each.arrays.contains(null);
        });
        step("one-shot", () -> {
            Frames once = new Frames(320, 240, 0);
            back.setOneShotPreviewCallback(once);
            boolean one = once.await(1, 10000);
            Thread.sleep(600);
            return one && once.count() == 1 && once.allRight;
        });
        step("stop", () -> {
            back.stopPreview();
            Frames after = new Frames(320, 240, 0);
            back.setPreviewCallbackWithBuffer(after);
            back.addCallbackBuffer(new byte[size]);
            Thread.sleep(600);
            boolean none = after.count() == 0;
            back.startPreview();
            boolean again = after.await(1, 10000);
            back.stopPreview();
            return none && again && after.allRight;
        });
        step("picture", () -> {
            /* A photo the shell takes, of the smallest size it has for one; then one it says it has and does not take, made of the stream's. */
            Camera.Parameters p = back.getParameters();
            boolean offered = "[2592x1944, 64x48]".equals(sizes(p.getSupportedPictureSizes())) && p.getPictureSize().width == 2592;
            p.setPictureSize(64, 48);
            p.setRotation(90);
            p.setJpegQuality(77);
            p.setGpsLatitude(-54.5);
            p.setGpsLongitude(48.25);
            p.setGpsAltitude(120);
            p.setGpsTimestamp(1700000000);
            back.setParameters(p);
            String early = "";
            try { back.takePicture(null, null, null); } catch (RuntimeException e) { early = e.getMessage(); }
            back.startPreview();
            Shot little = new Shot();
            back.takePicture(little, little.raw, little);
            boolean one = little.done.await(20, TimeUnit.SECONDS);
            /* The stand-in's file as it is, with the description before it (the tests' graphics read no JPEG: it is not decoded here). */
            final byte[] file = little.jpeg;
            android.media.ExifInterface x = new android.media.ExifInterface(new java.io.ByteArrayInputStream(little.jpeg));
            float[] at = new float[2];
            boolean right = file.length > 500 && file[0] == (byte) 0xFF && file[1] == (byte) 0xD8 && file[3] == (byte) 0xE1 && file[file.length - 242 + 2] == (byte) 0xFF && file[file.length - 242 + 3] == (byte) 0xE0
                    && file[file.length - 2] == (byte) 0xFF && file[file.length - 1] == (byte) 0xD9 && x.getAttributeInt("Orientation", -1) == 6
                    && x.getLatLong(at) && Math.abs(at[0] + 54.5) < 0.0001 && Math.abs(at[1] - 48.25) < 0.0001 && x.getAttribute("Model") != null && x.getAttribute("DateTime") != null;
            Log.i(T, "picture small=" + one + " " + little.order + " on " + little.thread + " right=" + right + " exif=" + x.getAttribute("Orientation") + " " + at[0] + "," + at[1] + " " + x.getAttribute("GPSDateStamp"));
            p.setPictureSize(2592, 1944);
            p.setRotation(0);
            p.removeGpsData();
            p.setPreviewSize(640, 480);
            back.setParameters(p);
            back.startPreview();                                    // the preview goes on again once the app asks
            Shot large = new Shot();
            back.takePicture(large, null, large);
            boolean two = large.done.await(20, TimeUnit.SECONDS);
            final android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(large.jpeg, 0, large.jpeg.length);
            boolean made = bitmap.getWidth() == 2592 && bitmap.getHeight() == 1944 && alike(bitmap.getPixel(700, 500), 0xFFFE0000) && alike(bitmap.getPixel(1900, 500), 0xFF00FE00)
                    && alike(bitmap.getPixel(700, 1500), 0xFF0000FE) && alike(bitmap.getPixel(1900, 1500), 0xFFFFFFFF)
                    && turned(large.jpeg, 1);
            Log.i(T, "picture large=" + two + " " + large.order + " made=" + made + " offered=" + offered + " early=" + early);
            p.setPreviewSize(320, 240);
            back.setParameters(p);
            // Stopped while a picture is taken, it is not given; and the preview runs again.
            Shot none = new Shot();
            back.startPreview();
            back.takePicture(none, none.raw, none);
            back.stopPreview();
            Frames again = new Frames(320, 240, 0);
            back.setPreviewCallbackWithBuffer(again);
            back.addCallbackBuffer(new byte[size]);
            back.startPreview();
            boolean on = again.await(1, 10000);
            back.stopPreview();
            Thread.sleep(200);
            return offered && one && right && two && made && on && again.allRight && none.jpeg == null && early.contains("takePicture failed")
                    && "shutter raw jpeg".equals(little.order.toString().trim()) && "shutter jpeg".equals(large.order.toString().trim()) && "CameraLooper".equals(little.thread);
        });
        step("own-drawing", () -> {
            final SurfaceTexture own = new SurfaceTexture(false);
            final CountDownLatch came = new CountDownLatch(2);
            own.setOnFrameAvailableListener(t -> came.countDown(), new android.os.Handler(android.os.Looper.getMainLooper()));
            back.stopPreview();
            back.setDisplayOrientation(90);
            back.setPreviewTexture(own);
            back.startPreview();
            Camera.Size z = back.getParameters().getPreviewSize();
            boolean good = came.await(20, TimeUnit.SECONDS) && upright(own, z.width, z.height);
            back.stopPreview();
            own.release();
            return good;
        });
        step("release", () -> {
            back.release();
            back.release();
            String used = "";
            try {
                back.getParameters();
            } catch (RuntimeException e) {
                used = e.getMessage();
            }
            Camera again = onLooper(() -> Camera.open(0));
            again.release();
            return used.contains("release()");
        });
        /*
         * camera2, as CameraX asks it: the cameras and their characteristics (the output classes Android's map says, the
         * camcorder profiles of the sizes the camera has), the back one opened, a session of an ImageReader of YUV_420_888, a
         * larger one of JPEG beside it (CameraX's ImageCapture, which must not take the stream's size from the analysis) and a
         * SurfaceTexture, a repeating request to the first and the third, and three images whose planes are direct buffers
         * holding the stand-in's picture (its number, its red top left and white bottom right) and whose timestamps are their
         * results' SENSOR_TIMESTAMP (CameraX pairs them by it); the SurfaceTexture's picture drawn upright on the preview's
         * own thread.
         */
        step("camera2", this::camera2);
        step("flashlight", this::flashlight);
        /* The front camera, opened on this thread, which has no looper: its callbacks come on the main one. Fixed focus, no light. */
        step("front", () -> {
            Camera front = Camera.open(1);
            Camera.Parameters p = front.getParameters();
            Log.i(T, "front focus=" + p.getSupportedFocusModes() + " flash=" + p.getSupportedFlashModes() + " sizes=" + p.get("preview-size-values"));
            boolean params = has(p.getSupportedFocusModes(), "fixed") && p.getSupportedFocusModes().size() == 1 && p.getSupportedFlashModes() == null
                    && p.getFlashMode() == null && hasSize(p.getSupportedPreviewSizes(), 320, 240);
            p.setPreviewSize(320, 240);
            front.setParameters(p);
            front.setDisplayOrientation(90);
            if (!textureReady.await(30, TimeUnit.SECONDS)) return false;
            front.setPreviewTexture(textureView.getSurfaceTexture());
            Frames frames = new Frames(320, 240, 0);
            front.setPreviewCallbackWithBuffer(frames);
            front.addCallbackBuffer(new byte[size]);
            front.startPreview();
            boolean got = frames.await(1, 20000);
            Focus f = new Focus();
            front.autoFocus(f);
            boolean focused = f.done.await(5, TimeUnit.SECONDS);
            Log.i(T, "front running frame=" + got + " thread=" + frames.threads + " focus=" + f.success + " on " + f.thread);
            boolean seen = tapped.await(120, TimeUnit.SECONDS);
            front.stopPreview();
            front.release();
            return params && got && frames.allRight && frames.allOn("main") && focused && f.success && "main".equals(f.thread) && seen;
        });
        Log.i(T, "done ok=" + ok + " failed=" + failed);
    }

    private static boolean near(int got, int want) { return Math.abs(got - want) <= 2; }
    /** Two colours as near as a JPEG file leaves them. */
    private static boolean alike(int a, int b) {
        for (int s = 0; s < 24; s += 8) if (Math.abs((a >> s & 255) - (b >> s & 255)) > 12) return false;
        return true;
    }
    private static String sizes(List<Camera.Size> l) {
        final List<String> s = new ArrayList<>();
        for (Camera.Size z : l) s.add(z.width + "x" + z.height);
        return s.toString();
    }
    /** Whether the file says it is to be turned so, where it is a JPEG file: the tests' graphics write a PNG for one, which is given as it is. */
    private static boolean turned(byte[] file, int orientation) throws java.io.IOException {
        return file[0] != (byte) 0xFF || new android.media.ExifInterface(new java.io.ByteArrayInputStream(file)).getAttributeInt("Orientation", -1) == orientation;
    }
    /** What comes of a picture taken: the callbacks in their order, their thread, the file. */
    private static final class Shot implements Camera.ShutterCallback, Camera.PictureCallback {
        final StringBuffer order = new StringBuffer();
        final CountDownLatch done = new CountDownLatch(1);
        volatile byte[] jpeg;
        volatile String thread;
        final Camera.PictureCallback raw = (data, camera) -> order.append(data == null ? "raw " : "raw-with-data ");
        @Override public void onShutter() { order.append("shutter "); }
        @Override public void onPictureTaken(byte[] data, Camera camera) {
            order.append("jpeg ");
            jpeg = data;
            thread = Thread.currentThread().getName();
            done.countDown();
        }
    }

    private boolean camera2() throws Exception {
        android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) getSystemService(Context.CAMERA_SERVICE);
        String[] ids = cm.getCameraIdList();
        android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics("0");
        Integer facing = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
        Integer orientation = ch.get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION);
        android.hardware.camera2.params.StreamConfigurationMap map = ch.get(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        android.util.Size[] yuv = map == null ? null : map.getOutputSizes(ImageFormat.YUV_420_888);
        Integer frontFacing = cm.getCameraCharacteristics("1").get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
        boolean chars = ids.length == 2 && facing != null && facing == android.hardware.camera2.CameraMetadata.LENS_FACING_BACK && orientation != null
                && orientation == 90 && yuv != null && Arrays.asList(yuv).contains(new android.util.Size(640, 480)) && frontFacing != null
                && frontFacing == android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT;
        Log.i(T, "camera2 ids=" + Arrays.toString(ids) + " facing=" + facing + " orientation=" + orientation + " yuv=" + Arrays.toString(yuv));
        // Android's output classes: MediaRecorder's and MediaCodec's sizes are the stream's too (Instagram reads MediaRecorder's).
        android.util.Size[] recorder = map == null ? null : map.getOutputSizes(android.media.MediaRecorder.class);
        boolean classes = recorder != null && Arrays.asList(recorder).contains(new android.util.Size(640, 480))
                && android.hardware.camera2.params.StreamConfigurationMap.isOutputSupportedFor(android.media.MediaCodec.class)
                && !android.hardware.camera2.params.StreamConfigurationMap.isOutputSupportedFor(String.class);
        // Camcorder profiles of the sizes the stand-in's back camera has (1280 x 720, 640 x 480, 320 x 240): HIGH the largest,
        // LOW the smallest; none of 1080P, which get() refuses with RuntimeException, and a quality of no kind with IllegalArgumentException.
        boolean profiles = android.media.CamcorderProfile.hasProfile(0, android.media.CamcorderProfile.QUALITY_HIGH)
                && android.media.CamcorderProfile.get(0, android.media.CamcorderProfile.QUALITY_HIGH).videoFrameWidth == 1280
                && android.media.CamcorderProfile.get(0, android.media.CamcorderProfile.QUALITY_LOW).videoFrameHeight == 240
                && android.media.CamcorderProfile.hasProfile(0, 9)                                   // QUALITY_VGA (API 30)
                && android.media.CamcorderProfile.hasProfile(0, android.media.CamcorderProfile.QUALITY_TIME_LAPSE_720P)
                && !android.media.CamcorderProfile.hasProfile(0, android.media.CamcorderProfile.QUALITY_1080P)
                && !android.media.CamcorderProfile.hasProfile(0, android.media.CamcorderProfile.QUALITY_HIGH_SPEED_HIGH)
                && !android.media.CamcorderProfile.hasProfile(5, android.media.CamcorderProfile.QUALITY_HIGH);
        try {
            android.media.CamcorderProfile.get(0, android.media.CamcorderProfile.QUALITY_1080P);
            profiles = false;
        } catch (IllegalArgumentException e) {
            profiles = false;
        } catch (RuntimeException e) {
            // as Android: no such profile
        }
        try {
            android.media.CamcorderProfile.get(0, 9999);
            profiles = false;
        } catch (IllegalArgumentException e) {
            // as Android: no such quality
        }
        // Android 12's EncoderProfiles (by reflection: the app compiles against API 29): HIGH's video profile, none for 1080P.
        try {
            java.lang.reflect.Method getAll = android.media.CamcorderProfile.class.getMethod("getAll", String.class, int.class);
            Object all = getAll.invoke(null, "0", android.media.CamcorderProfile.QUALITY_HIGH);
            Object video = ((List<?>) all.getClass().getMethod("getVideoProfiles").invoke(all)).get(0);
            int vw = (Integer) video.getClass().getMethod("getWidth").invoke(video), fps = (Integer) video.getClass().getMethod("getFrameRate").invoke(video);
            String mime = (String) video.getClass().getMethod("getMediaType").invoke(video);
            profiles &= vw == 1280 && fps == 30 && "video/avc".equals(mime) && getAll.invoke(null, "0", android.media.CamcorderProfile.QUALITY_1080P) == null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.i(T, "camera2 encoder profiles: " + e);
            profiles = false;
        }
        Log.i(T, "camera2 recorder sizes=" + Arrays.toString(recorder) + " classes=" + classes + " profiles=" + profiles);
        final android.media.ImageReader reader = android.media.ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2);
        final android.media.ImageReader jpeg = android.media.ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 2);
        final SurfaceTexture preview = new SurfaceTexture(false);
        final CountDownLatch previewed = new CountDownLatch(1);
        preview.setOnFrameAvailableListener(t -> previewed.countDown(), cameraHandler);
        final android.view.Surface previewSurface = new android.view.Surface(preview);
        final Set<Long> results = Collections.synchronizedSet(new HashSet<Long>()), stamps = Collections.synchronizedSet(new HashSet<Long>());
        final List<String> problems = Collections.synchronizedList(new ArrayList<String>());
        final CountDownLatch images = new CountDownLatch(3), opened = new CountDownLatch(1), configured = new CountDownLatch(1), closed = new CountDownLatch(1);
        reader.setOnImageAvailableListener(r -> {
            android.media.Image im = r.acquireLatestImage();
            if (im == null) return;
            try {
                android.media.Image.Plane[] p = im.getPlanes();
                ByteBuffer y = p[0].getBuffer(), u = p[1].getBuffer(), v = p[2].getBuffer();
                int number = (y.get(0) & 0xff) | (y.get(1) & 0xff) << 8;
                int last = (480 / 2 - 1) * p[1].getRowStride() + (640 / 2 - 1) * p[1].getPixelStride();
                int yTL = y.get(8) & 0xff, uTL = u.get(0) & 0xff, vTL = v.get(0) & 0xff;
                int yBR = y.get(479 * p[0].getRowStride() + 639) & 0xff, uBR = u.get(last) & 0xff, vBR = v.get(last) & 0xff;
                boolean right = im.getFormat() == ImageFormat.YUV_420_888 && im.getWidth() == 640 && im.getHeight() == 480 && p.length == 3
                        && y.isDirect() && u.isDirect() && v.isDirect() && y.capacity() == 640 * 480 && u.capacity() == 640 * 240 - 1
                        && p[0].getPixelStride() == 1 && p[0].getRowStride() == 640 && p[1].getPixelStride() == 2 && p[2].getPixelStride() == 2
                        && near(yTL, 81) && near(uTL, 90) && near(vTL, 240) && near(yBR, 235) && near(uBR, 128) && near(vBR, 128) && number > 0;
                if (!right) problems.add("image " + number + ": Y " + yTL + "/" + yBR + " U " + uTL + "/" + uBR + " V " + vTL + "/" + vBR);
                stamps.add(im.getTimestamp());
            } finally {
                im.close();
            }
            images.countDown();
        }, cameraHandler);
        final android.hardware.camera2.CameraDevice[] device = new android.hardware.camera2.CameraDevice[1];
        cm.openCamera("0", new android.hardware.camera2.CameraDevice.StateCallback() {
            @Override public void onOpened(android.hardware.camera2.CameraDevice d) { device[0] = d; opened.countDown(); }
            @Override public void onDisconnected(android.hardware.camera2.CameraDevice d) { problems.add("disconnected"); }
            @Override public void onError(android.hardware.camera2.CameraDevice d, int e) { problems.add("error " + e); opened.countDown(); }
            @Override public void onClosed(android.hardware.camera2.CameraDevice d) { closed.countDown(); }
        }, cameraHandler);
        if (!opened.await(20, TimeUnit.SECONDS) || device[0] == null) return false;
        final android.hardware.camera2.CameraCaptureSession[] session = new android.hardware.camera2.CameraCaptureSession[1];
        device[0].createCaptureSession(Arrays.asList(reader.getSurface(), jpeg.getSurface(), previewSurface), new android.hardware.camera2.CameraCaptureSession.StateCallback() {
            @Override public void onConfigured(android.hardware.camera2.CameraCaptureSession s) { session[0] = s; configured.countDown(); }
            @Override public void onConfigureFailed(android.hardware.camera2.CameraCaptureSession s) { problems.add("configure failed"); configured.countDown(); }
        }, cameraHandler);
        if (!configured.await(20, TimeUnit.SECONDS) || session[0] == null) return false;
        android.hardware.camera2.CaptureRequest.Builder b = device[0].createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(reader.getSurface());
        b.addTarget(previewSurface);
        b.setTag("megler");
        session[0].setRepeatingRequest(b.build(), new android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(android.hardware.camera2.CameraCaptureSession s, android.hardware.camera2.CaptureRequest r,
                                                     android.hardware.camera2.TotalCaptureResult result) {
                Long ts = result.get(android.hardware.camera2.CaptureResult.SENSOR_TIMESTAMP);
                if (ts != null) results.add(ts);
                if (!"megler".equals(r.getTag()) || result.get(android.hardware.camera2.CaptureResult.CONTROL_AE_STATE) == null
                    || result.get(android.hardware.camera2.CaptureResult.CONTROL_AF_MODE) == null)
                    problems.add("result " + ts + " of " + r.getTag());
            }
        }, cameraHandler);
        boolean got = images.await(20, TimeUnit.SECONDS);
        boolean shown = previewed.await(20, TimeUnit.SECONDS) && upright(preview, 640, 480);
        /* A photo beside them: the reader's own size, which the camera has not for one, so the stream's picture, its middle; and its result by its time. */
        final boolean[] photo = new boolean[1];
        final CountDownLatch taken = new CountDownLatch(2);
        final long[] times = new long[2];
        jpeg.setOnImageAvailableListener(r -> {
            try (android.media.Image im = r.acquireNextImage()) {
                final ByteBuffer d = im.getPlanes()[0].getBuffer();
                final byte[] file = new byte[d.remaining()];
                d.get(file);
                final android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(file, 0, file.length);
                times[0] = im.getTimestamp();
                photo[0] = im.getFormat() == ImageFormat.JPEG && im.getPlanes().length == 1 && im.getWidth() == 1280 && im.getHeight() == 720 && bitmap.getWidth() == 1280 && bitmap.getHeight() == 720
                        && alike(bitmap.getPixel(300, 200), 0xFFFE0000) && alike(bitmap.getPixel(1000, 500), 0xFFFFFFFF)
                        && turned(file, 8);
                if (!photo[0]) problems.add("photo " + bitmap.getWidth() + "x" + bitmap.getHeight() + " " + Integer.toHexString(bitmap.getPixel(300, 200)) + " " + Integer.toHexString(bitmap.getPixel(1000, 500)));
            } catch (Exception e) {
                problems.add("photo: " + e);
            }
            taken.countDown();
        }, cameraHandler);
        android.hardware.camera2.CaptureRequest.Builder still = device[0].createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_STILL_CAPTURE);
        still.addTarget(jpeg.getSurface());
        still.set(android.hardware.camera2.CaptureRequest.JPEG_ORIENTATION, 270);
        still.set(android.hardware.camera2.CaptureRequest.JPEG_QUALITY, (byte) 90);
        session[0].capture(still.build(), new android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(android.hardware.camera2.CameraCaptureSession s, android.hardware.camera2.CaptureRequest r, android.hardware.camera2.TotalCaptureResult result) {
                times[1] = result.get(android.hardware.camera2.CaptureResult.SENSOR_TIMESTAMP);
                taken.countDown();
            }
        }, cameraHandler);
        android.util.Size[] photos = map == null ? null : map.getOutputSizes(ImageFormat.JPEG);
        boolean stills = taken.await(20, TimeUnit.SECONDS) && photo[0] && times[0] == times[1] && "[2592x1944, 64x48]".equals(Arrays.toString(photos));
        Log.i(T, "camera2 photo=" + photo[0] + " paired=" + (times[0] == times[1]) + " sizes=" + Arrays.toString(photos));
        session[0].stopRepeating();
        session[0].close();
        device[0].close();
        boolean wasClosed = closed.await(10, TimeUnit.SECONDS);
        reader.close();
        jpeg.close();
        preview.release();
        boolean paired;
        synchronized (stamps) {
            paired = !stamps.isEmpty() && results.containsAll(stamps);
        }
        Log.i(T, "camera2 images=" + got + " shown=" + shown + " closed=" + wasClosed + " paired=" + paired + " results=" + results.size() + " problems=" + problems);
        return chars && classes && profiles && got && shown && stills && wasClosed && paired && problems.isEmpty();
    }

    /**
     * Whether a SurfaceTexture that the app draws itself has the stand-in's back camera's picture as Android gives it: the buffer as the
     * sensor has it, wider than high (this layer's SurfaceTexture.meglerFront, by reflection: the app compiles against an older SDK), and
     * its quarters blue, red, white, green where the texture's matrix turns them upright. WhatsApp tells by that matrix how the width and
     * the height it knows of the camera lie.
     */
    private static boolean upright(SurfaceTexture t, int w, int h) {
        try {
            android.graphics.Bitmap b = (android.graphics.Bitmap) SurfaceTexture.class.getMethod("meglerFront").invoke(t);
            float[] m = new float[16];
            t.getTransformMatrix(m);
            if (b == null || b.getWidth() != w || b.getHeight() != h || m[0] != 0 || m[5] != 0) {
                Log.i(T, "own drawing: bitmap " + (b == null ? "none" : b.getWidth() + "x" + b.getHeight()) + " matrix " + Arrays.toString(m));
                return false;
            }
            int[] want = { 0xff0000ff, 0xffff0000, 0xffffffff, 0xff00ff00 };
            for (int i = 0; i < 4; i++) {
                // (The quarter's middle in the upright picture, its lowest row first, as OpenGL has it; and by the matrix in the buffer.)
                float u = i % 2 == 0 ? 0.25f : 0.75f, v = i / 2 == 0 ? 0.75f : 0.25f;
                int c = b.getPixel((int) ((m[0] * u + m[4] * v + m[12]) * w), (int) ((m[1] * u + m[5] * v + m[13]) * h));
                for (int k = 0; k < 24; k += 8)
                    if (Math.abs((c >> k & 0xff) - (want[i] >> k & 0xff)) > 3) {
                        Log.i(T, "own drawing: quarter " + i + " is " + Integer.toHexString(c));
                        return false;
                    }
            }
            return true;
        } catch (ReflectiveOperationException e) {
            Log.i(T, "own drawing: " + e);
            return false;
        }
    }

    /** The back camera's parameters as an app reads and sets them. */
    private boolean parameters() {
        Camera.Parameters p = back.getParameters();
        Log.i(T, "parameters sizes=" + p.get("preview-size-values") + " fps=" + p.get("preview-fps-range-values") + " focus=" + p.get("focus-mode-values")
                + " flash=" + p.get("flash-mode-values"));
        boolean offered = hasSize(p.getSupportedPreviewSizes(), 1280, 720) && hasSize(p.getSupportedPreviewSizes(), 640, 480) && hasSize(p.getSupportedPreviewSizes(), 320, 240)
                && p.getPreviewFormat() == ImageFormat.NV21 && p.getSupportedPreviewFormats().contains(ImageFormat.NV21) && p.getSupportedPreviewFormats().contains(ImageFormat.YV12)
                && has(p.getSupportedFocusModes(), "auto", "continuous-picture", "continuous-video", "macro") && has(p.getSupportedFlashModes(), "off", "torch")
                && "off".equals(p.getFlashMode()) && !p.isZoomSupported() && p.getMaxZoom() == 0 && p.getZoomRatios() == null && p.getMaxExposureCompensation() == 0
                && p.getMinExposureCompensation() == 0 && p.getExposureCompensation() == 0 && p.getMaxNumFocusAreas() == 0 && p.getMaxNumMeteringAreas() == 0
                && !p.isVideoStabilizationSupported() && has(p.getSupportedSceneModes(), "auto") && has(p.getSupportedWhiteBalance(), "auto")
                && has(p.getSupportedColorEffects(), "none") && p.get("preview-size-values").contains("320x240");
        boolean fps = false;
        for (int[] r : p.getSupportedPreviewFpsRange()) fps |= r[0] == 15000 && r[1] == 30000;
        /* flatten and unflatten give the same map back; an area is written as Android writes it. */
        Camera.Parameters q = back.getParameters();
        q.unflatten(p.flatten());
        List<Camera.Area> areas = new ArrayList<>();
        areas.add(new Camera.Area(new Rect(-100, -100, 100, 100), 1000));
        q.setFocusAreas(areas);
        boolean flat = q.get("focus-areas").equals("(-100,-100,100,100,1000)") && q.getFocusAreas().equals(areas) && q.flatten().startsWith(p.flatten());
        /* Set as a scanner sets them, then read back. */
        p.setPreviewSize(320, 240);
        p.setPreviewFormat(ImageFormat.NV21);
        p.setPreviewFpsRange(15000, 30000);
        p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
        p.setSceneMode(Camera.Parameters.SCENE_MODE_AUTO);
        p.setWhiteBalance(Camera.Parameters.WHITE_BALANCE_AUTO);
        p.setColorEffect(Camera.Parameters.EFFECT_NONE);
        p.setExposureCompensation(0);
        p.setVideoStabilization(false);
        p.setRecordingHint(true);
        back.setParameters(p);
        Camera.Size s = back.getParameters().getPreviewSize();
        boolean set = s.width == 320 && s.height == 240 && "true".equals(back.getParameters().get("recording-hint"));
        /* What the camera does not offer is refused, as a camera's driver refuses it; a format Android has no name for, by Java. */
        int refusals = 0;
        Camera.Parameters r = back.getParameters();
        r.setPreviewSize(123, 45);
        try {
            back.setParameters(r);
        } catch (RuntimeException e) {
            if ("setParameters failed".equals(e.getMessage())) refusals++;
        }
        r = back.getParameters();
        r.setZoom(2);
        try {
            back.setParameters(r);
        } catch (RuntimeException e) {
            if ("setParameters failed".equals(e.getMessage())) refusals++;
        }
        try {
            r.setPreviewFormat(12345);
        } catch (IllegalArgumentException e) {
            refusals++;
        }
        s = back.getParameters().getPreviewSize();
        Log.i(T, "parameters offered=" + offered + " fps=" + fps + " flat=" + flat + " set=" + set + " refusals=" + refusals);
        return offered && fps && flat && set && refusals == 3 && s.width == 320;
    }
}

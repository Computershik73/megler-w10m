// Megler: a class of this framework's own, new (the original has no camera2). The phone's cameras as android.hardware.camera2
// says them -- their ids and their characteristics -- over megler.CameraNative (core/src/drivers/mg_java_camera.c, the shell's
// megler_camera_host: Windows.Media.Capture on a phone). CameraManager, the overlay's, asks this; MeglerCameraDevice opens them.
package android.hardware.camera2.impl;

import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.util.Log;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.util.SizeF;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A camera's id is its index, as text ("0" the first). Its characteristics are what the camera says of itself: which way it
 * faces and how it is turned (megler.CameraNative.info), and, from opening it once, its sizes, frame rates, focus and torch
 * (caps). They are those of a LEGACY camera, which is what this is to an app: one stream at a time, given to every surface
 * of a request, automatic exposure and white balance, the focus the camera has, no manual control. Each camera is opened
 * once for that, the first time it is asked of, and closed again.
 *
 * A camera Windows refuses this app is not opened again for its characteristics while the refusal stands
 * (megler.CameraNative.refused): they are guessed, once, and kept, as Android gives an app its cameras' characteristics
 * whether it may open them or not. A Google sign-in page in the Play Store's WebView enumerated the cameras at every page
 * (Chromium's VideoCapture: four or five characteristics a camera), and each asked Windows again, 0.3 to 1.7 s, 32 times in
 * seven minutes (0.1.0.957, the HP Elite x3).
 */
public final class MeglerCameras {
    private MeglerCameras() {}

    static final String TAG = "MeglerCamera2";
    private static final Map<Integer, CameraCharacteristics> sCharacteristics = new HashMap<>();
    /* Characteristics guessed for a camera Windows refused: kept while the refusal stands, made from what it says once opened. */
    private static final Map<Integer, CameraCharacteristics> sGuessed = new HashMap<>();
    private static final Map<Integer, int[]> sCaps = new HashMap<>();

    public static String[] ids() {
        int n = Math.max(0, megler.CameraNative.count());
        String[] ids = new String[n];
        for (int i = 0; i < n; i++) ids[i] = String.valueOf(i);
        return ids;
    }

    /** The index of a camera's id; IllegalArgumentException for an id that is no camera's, as Android says. */
    public static int index(String id) {
        if (id == null) throw new IllegalArgumentException("cameraId was null");
        int i;
        try {
            i = Integer.parseInt(id);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Camera id " + id + " is not a valid camera id");
        }
        if (i < 0 || i >= megler.CameraNative.count()) throw new IllegalArgumentException("Camera id " + id + " is not a valid camera id");
        return i;
    }

    /** { facing (0 back, 1 front), orientation, focus, light }. */
    static int[] info(int index) {
        int[] out = new int[4];
        if (!megler.CameraNative.info(index, out)) out[1] = 90;
        return out;
    }

    /**
     * { focus, macro, torch, n, then width, height, min fps, max fps of each size, the largest first }, from opening the camera
     * once; null when it cannot be opened (the log says why), and asked again next time.
     */
    static synchronized int[] caps(int index) {
        int[] caps = sCaps.get(index);
        if (caps != null) return caps;
        // (Refused by Windows a short while ago: not asked again for this.)
        if (megler.CameraNative.refused(index)) return null;
        long h = megler.CameraNative.open(index);
        if (h == 0) return null;
        try {
            caps = megler.CameraNative.caps(h);
            sPhotos.put(index, megler.CameraNative.photoSizes(h));
        } finally {
            megler.CameraNative.close(h);
        }
        if (caps != null && caps.length >= 4 && caps[3] > 0) sCaps.put(index, caps);
        return caps;
    }

    /** The sizes the shell takes a photo at, by camera, from the same opening (caps). */
    private static final Map<Integer, int[]> sPhotos = new HashMap<>();
    /** A camera's sizes for a photo, the largest first: its own for one, or the stream's. */
    static synchronized Size[] photoSizes(int index, Size[] stream) {
        final int[] p = sPhotos.get(index);
        if (p == null || p.length < 2) return stream;
        final Size[] s = new Size[p.length / 2];
        for (int i = 0; i < s.length; i++) s[i] = new Size(p[2 * i], p[2 * i + 1]);
        return s;
    }

    /** A camera's sizes, the largest first; 640 x 480 when it says none. */
    static Size[] sizes(int[] caps) {
        if (caps == null || caps.length < 4 || caps[3] <= 0) return new Size[] { new Size(640, 480) };
        List<Size> sizes = new ArrayList<>();
        for (int i = 0; i < caps[3] && 7 + 4 * i < caps.length; i++) {
            Size s = new Size(caps[4 + 4 * i], caps[5 + 4 * i]);
            if (s.getWidth() > 0 && s.getHeight() > 0 && !sizes.contains(s)) sizes.add(s);
        }
        return sizes.isEmpty() ? new Size[] { new Size(640, 480) } : sizes.toArray(new Size[0]);
    }

    /** A camera's sizes, the largest first, from opening it once (android.media.CamcorderProfile's); null when it cannot be opened. */
    public static Size[] streamSizes(int index) {
        int[] caps = caps(index);
        return caps == null || caps.length < 4 || caps[3] <= 0 ? null : sizes(caps);
    }

    /** The frame rates a camera says it streams at: its sizes' lowest and highest, and the highest alone. */
    static Range<Integer>[] fpsRanges(int[] caps) {
        int min = 30, max = 30;
        if (caps != null && caps.length >= 8 && caps[3] > 0) {
            min = Integer.MAX_VALUE;
            max = 0;
            for (int i = 0; i < caps[3] && 7 + 4 * i < caps.length; i++) {
                min = Math.min(min, caps[6 + 4 * i]);
                max = Math.max(max, caps[7 + 4 * i]);
            }
            if (max <= 0) max = 30;
            if (min <= 0 || min > max) min = max;
        }
        @SuppressWarnings("unchecked")
        Range<Integer>[] ranges = min == max ? new Range[] { Range.create(max, max) } : new Range[] { Range.create(min, max), Range.create(max, max) };
        return ranges;
    }

    /** Whether the camera focuses (from its caps once opened, else from what it said before). */
    static boolean focuses(int[] info, int[] caps) { return caps != null && caps.length > 0 ? caps[0] != 0 : info[2] != 0; }
    static boolean hasTorch(int[] info, int[] caps) { return caps != null && caps.length > 2 ? (caps[2] & 1) != 0 : info[3] > 0; }

    public static synchronized CameraCharacteristics characteristics(int index) {
        CameraCharacteristics c = sCharacteristics.get(index);
        if (c != null) return c;
        c = sGuessed.get(index);
        if (c != null && megler.CameraNative.refused(index)) return c;
        int[] info = info(index), caps = caps(index);
        Size[] sizes = sizes(caps);
        Size largest = sizes[0];
        for (Size s : sizes) if ((long) s.getWidth() * s.getHeight() > (long) largest.getWidth() * largest.getHeight()) largest = s;
        final Size[] photos = photoSizes(index, sizes);
        for (Size s : photos) if ((long) s.getWidth() * s.getHeight() > (long) largest.getWidth() * largest.getHeight()) largest = s;
        Range<Integer>[] fps = fpsRanges(caps);
        boolean front = info[0] == 1, focus = focuses(info, caps), torch = hasTorch(info, caps);
        c = new CameraCharacteristics((CameraMetadataNative) null);
        c.meglerSet(CameraCharacteristics.LENS_FACING, front ? CameraMetadata.LENS_FACING_FRONT : CameraMetadata.LENS_FACING_BACK);
        c.meglerSet(CameraCharacteristics.SENSOR_ORIENTATION, ((info[1] % 360) + 360) % 360);
        c.meglerSet(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL, CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY);
        c.meglerSet(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, new int[] { CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE });
        c.meglerSet(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP, StreamConfigurationMap.meglerOf(sizes, photos, fps[fps.length - 1].getUpper()));
        c.meglerSet(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES, fps);
        c.meglerSet(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES, focus
                ? new int[] { CameraMetadata.CONTROL_AF_MODE_OFF, CameraMetadata.CONTROL_AF_MODE_AUTO, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                              CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE }
                : new int[] { CameraMetadata.CONTROL_AF_MODE_OFF });
        c.meglerSet(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES, torch
                ? new int[] { CameraMetadata.CONTROL_AE_MODE_ON, CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH, CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH }
                : new int[] { CameraMetadata.CONTROL_AE_MODE_ON });
        c.meglerSet(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES, new int[] { CameraMetadata.CONTROL_AWB_MODE_AUTO });
        c.meglerSet(CameraCharacteristics.CONTROL_AVAILABLE_MODES, new int[] { CameraMetadata.CONTROL_MODE_AUTO });
        c.meglerSet(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES, new int[] { CameraMetadata.CONTROL_SCENE_MODE_DISABLED });
        c.meglerSet(CameraCharacteristics.CONTROL_AVAILABLE_EFFECTS, new int[] { CameraMetadata.CONTROL_EFFECT_MODE_OFF });
        c.meglerSet(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES, new int[] { CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF });
        c.meglerSet(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE, Range.create(0, 0));
        c.meglerSet(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP, new Rational(1, 2));
        c.meglerSet(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE, Boolean.FALSE);
        c.meglerSet(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE, Boolean.FALSE);
        c.meglerSet(CameraCharacteristics.CONTROL_MAX_REGIONS_AE, 0);
        c.meglerSet(CameraCharacteristics.CONTROL_MAX_REGIONS_AF, 0);
        c.meglerSet(CameraCharacteristics.CONTROL_MAX_REGIONS_AWB, 0);
        c.meglerSet(CameraCharacteristics.FLASH_INFO_AVAILABLE, torch);
        c.meglerSet(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE, focus ? 10.0f : 0.0f);
        c.meglerSet(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE, 0.0f);
        c.meglerSet(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION, CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED);
        c.meglerSet(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS, new float[] { 4.0f });
        c.meglerSet(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES, new float[] { 2.0f });
        c.meglerSet(CameraCharacteristics.LENS_INFO_AVAILABLE_FILTER_DENSITIES, new float[] { 0.0f });
        c.meglerSet(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION, new int[] { CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF });
        c.meglerSet(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE, new Rect(0, 0, largest.getWidth(), largest.getHeight()));
        c.meglerSet(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE, new Rect(0, 0, largest.getWidth(), largest.getHeight()));
        c.meglerSet(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE, new Size(largest.getWidth(), largest.getHeight()));
        c.meglerSet(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE, new SizeF(4.8f, 3.6f));
        c.meglerSet(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE, CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_UNKNOWN);
        c.meglerSet(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM, 1.0f);
        c.meglerSet(CameraCharacteristics.SCALER_CROPPING_TYPE, CameraMetadata.SCALER_CROPPING_TYPE_CENTER_ONLY);
        c.meglerSet(CameraCharacteristics.REQUEST_PARTIAL_RESULT_COUNT, 1);
        c.meglerSet(CameraCharacteristics.REQUEST_PIPELINE_MAX_DEPTH, (byte) 3);
        c.meglerSet(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_STREAMS, new int[] { 0, 3, 1 });
        c.meglerSet(CameraCharacteristics.REQUEST_MAX_NUM_INPUT_STREAMS, 0);
        c.meglerSet(CameraCharacteristics.SYNC_MAX_LATENCY, CameraMetadata.SYNC_MAX_LATENCY_UNKNOWN);
        c.meglerSet(CameraCharacteristics.JPEG_AVAILABLE_THUMBNAIL_SIZES, new Size[] { new Size(0, 0) });
        c.meglerSet(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, new int[] { CameraMetadata.EDGE_MODE_OFF });
        c.meglerSet(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, new int[] { CameraMetadata.NOISE_REDUCTION_MODE_OFF });
        c.meglerSet(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES, new int[] { CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF });
        c.meglerSet(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES, new int[] { CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF });
        c.meglerSet(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT, 0);
        c.meglerSet(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES, new int[] { CameraMetadata.HOT_PIXEL_MODE_OFF });
        c.meglerSet(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES, new int[] { CameraMetadata.TONEMAP_MODE_FAST });
        c.meglerSet(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES, new int[] { CameraMetadata.DISTORTION_CORRECTION_MODE_OFF });
        c.meglerSetAvailableKeys(
                Arrays.asList(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AE_MODE,
                              CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, CaptureRequest.CONTROL_AWB_MODE,
                              CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.FLASH_MODE, CaptureRequest.SCALER_CROP_REGION, CaptureRequest.JPEG_QUALITY,
                              CaptureRequest.JPEG_ORIENTATION, CaptureRequest.JPEG_GPS_LOCATION),
                Arrays.asList(CaptureResult.CONTROL_MODE, CaptureResult.CONTROL_AF_MODE, CaptureResult.CONTROL_AF_STATE, CaptureResult.CONTROL_AE_MODE,
                              CaptureResult.CONTROL_AE_STATE, CaptureResult.CONTROL_AWB_MODE, CaptureResult.CONTROL_AWB_STATE, CaptureResult.FLASH_MODE,
                              CaptureResult.FLASH_STATE, CaptureResult.LENS_STATE, CaptureResult.SENSOR_TIMESTAMP, CaptureResult.SCALER_CROP_REGION));
        Log.i(TAG, "camera " + index + ": " + (front ? "front" : "back") + ", turned " + info[1] + ", " + sizes.length + " sizes, the largest "
                   + largest + ", " + fps[0] + " fps" + (focus ? ", focuses" : ", fixed focus") + (torch ? ", a torch" : "")
                   + (caps == null ? " (it could not be opened: these are guesses)" : ""));
        if (caps != null) {
            sCharacteristics.put(index, c);
            sGuessed.remove(index);
        } else {
            sGuessed.put(index, c);
        }
        return c;
    }

    /*
     * The torch: setTorchMode turns the camera's video light on, which the shell does only while its viewfinder runs
     * (app/bb10/camera.c: camera_config_videolight, and the light goes off whenever the viewfinder stops). So the camera
     * is opened and started at its smallest size, the torch turned on, and the handle kept until the torch is turned off
     * (or the app ends, when the core closes its cameras). Opening and starting the camera takes about a second, so the
     * work is done on a thread of its own: setTorchMode returns at once, as Android's does, and the app's main thread
     * does not freeze. The callbacks hear of every change, as Android's do -- and, as on Android (CameraService keeps
     * only cameras with a flash unit in its torch status), only cameras with a torch are reported: a camera without one
     * is not called onTorchModeUnavailable, which apps take to mean the torch they turned on has gone.
     *
     * A torch that could not be turned on is not tried again until it is asked for again. An app that opens a camera has the
     * torch go out first (cameraOpens), as on Android, where a camera in use has none to turn on, and hears of it when the
     * camera is closed (cameraCloses): the phone has one of its cameras open at a time.
     */
    private static final Object sTorchLock = new Object();
    private static final Map<Integer, Long> sTorch = new HashMap<>();
    private static final Map<Integer, Boolean> sTorchWanted = new HashMap<>();
    private static boolean sTorchWorker;
    private static final List<android.hardware.camera2.CameraManager.TorchCallback> sTorchCallbacks = new ArrayList<>();
    private static final List<java.util.concurrent.Executor> sTorchExecutors = new ArrayList<>();

    public static boolean isTorchOn(int index) {
        synchronized (sTorchLock) { return sTorch.containsKey(index); }
    }

    public static void setTorch(int index, boolean on) {
        synchronized (sTorchLock) {
            Boolean want = sTorchWanted.get(index);
            if (want != null && want.booleanValue() == on) return;
            sTorchWanted.put(index, on);
            if (sTorchWorker) {
                sTorchLock.notifyAll();
                return;
            }
            sTorchWorker = true;
        }
        Thread t = new Thread(MeglerCameras::torchWorker, "megler-torch");
        t.setDaemon(true);
        t.start();
    }

    private static void torchWorker() {
        for (;;) {
            int index = -1;
            boolean on = false;
            synchronized (sTorchLock) {
                for (;;) {
                    for (Map.Entry<Integer, Boolean> e : sTorchWanted.entrySet()) {
                        int i = e.getKey();
                        boolean w = e.getValue();
                        if (w != sTorch.containsKey(i)) {
                            index = i;
                            on = w;
                            break;
                        }
                    }
                    if (index >= 0) break;
                    try {
                        sTorchLock.wait();
                    } catch (InterruptedException ex) {
                        sTorchWorker = false;
                        return;
                    }
                }
            }
            if (on) torchOn(index);
            else torchOff(index);
        }
    }

    private static void torchOn(int index) {
        final int lit = torchStart(index);
        if (lit > 0) {
            notifyTorchChanged(index, true);
        } else if (lit < 0) {
            synchronized (sTorchLock) { sTorchWanted.put(index, false); }
            notifyTorchUnavailable(index);
        }
    }

    /** The camera started with its light on and kept so: 1; 0 where the torch was turned off meanwhile, -1 where there is none to be had. */
    private static synchronized int torchStart(int index) {
        int[] info = info(index);
        long h = megler.CameraNative.open(index);
        if (h == 0) return -1;
        int[] caps = megler.CameraNative.caps(h);
        if (caps != null && caps.length >= 4 && caps[3] > 0) sCaps.put(index, caps);
        if (!hasTorch(info, caps)) {
            megler.CameraNative.close(h);
            return -1;
        }
        int w = 640, ht = 480, fps = 15, best = -1;
        if (caps != null && caps.length >= 8 && caps[3] > 0) {
            for (int i = 0; i < caps[3] && 7 + 4 * i < caps.length; i++) {
                int cw = caps[4 + 4 * i], ch = caps[5 + 4 * i];
                if (cw <= 0 || ch <= 0) continue;
                if (best < 0 || (long) cw * ch < (long) caps[4 + 4 * best] * caps[5 + 4 * best]) best = i;
            }
        }
        if (best >= 0) {
            w = caps[4 + 4 * best];
            ht = caps[5 + 4 * best];
            if (caps[6 + 4 * best] > 0) fps = caps[6 + 4 * best];
        }
        if (!megler.CameraNative.start(h, w, ht, fps)) {
            megler.CameraNative.close(h);
            return -1;
        }
        megler.CameraNative.torch(h, true);
        synchronized (sTorchLock) {
            if (!Boolean.TRUE.equals(sTorchWanted.get(index))) {
                megler.CameraNative.torch(h, false);
                megler.CameraNative.stop(h);
                megler.CameraNative.close(h);
                return 0;
            }
            sTorch.put(index, h);
        }
        Log.i(TAG, "torch " + index + ": on (" + w + "x" + ht + " at " + fps + " fps)");
        return 1;
    }

    private static void torchOff(int index) {
        if (torchEnd(index)) notifyTorchChanged(index, false);
    }

    private static synchronized boolean torchEnd(int index) {
        Long h;
        synchronized (sTorchLock) { h = sTorch.remove(index); }
        if (h == null) return false;
        megler.CameraNative.torch(h, false);
        megler.CameraNative.stop(h);
        megler.CameraNative.close(h);
        Log.i(TAG, "torch " + index + ": off");
        return true;
    }

    /** The app is about to open a camera: a torch that is on goes out for it. */
    public static void cameraOpens(int index) {
        final List<Integer> lit = new ArrayList<>();
        synchronized (sTorchLock) {
            for (Map.Entry<Integer, Boolean> e : sTorchWanted.entrySet()) {
                if (e.getValue()) lit.add(e.getKey());
                e.setValue(false);
            }
        }
        for (int one : lit) {
            torchEnd(one);
            if (one != index) notifyTorchUnavailable(one);
        }
        if (torchHeard(index)) notifyTorchUnavailable(index);
    }

    /** The app has closed a camera: its torch may be turned on again. */
    public static void cameraCloses(int index) {
        if (torchHeard(index)) notifyTorchChanged(index, false);
    }

    /** Whether someone listens for the torch of a camera that has one. */
    private static synchronized boolean torchHeard(int index) {
        return !sTorchCallbacks.isEmpty() && hasTorch(info(index), sCaps.get(index));
    }

    public static synchronized void registerTorchCallback(java.util.concurrent.Executor executor, android.hardware.camera2.CameraManager.TorchCallback callback) {
        if (executor == null || callback == null) return;
        sTorchCallbacks.add(callback);
        sTorchExecutors.add(executor);
        int n = Math.max(0, megler.CameraNative.count());
        for (int i = 0; i < n; i++) {
            if (!hasTorch(info(i), sCaps.get(i))) continue;
            final String id = String.valueOf(i);
            final boolean on = isTorchOn(i);
            executor.execute(() -> callback.onTorchModeChanged(id, on));
        }
    }

    public static synchronized void unregisterTorchCallback(android.hardware.camera2.CameraManager.TorchCallback callback) {
        for (int i = sTorchCallbacks.size() - 1; i >= 0; i--) {
            if (sTorchCallbacks.get(i) == callback) {
                sTorchCallbacks.remove(i);
                sTorchExecutors.remove(i);
            }
        }
    }

    private static void notifyTorchChanged(int index, boolean on) {
        String id = String.valueOf(index);
        List<android.hardware.camera2.CameraManager.TorchCallback> cbs;
        List<java.util.concurrent.Executor> exs;
        synchronized (MeglerCameras.class) {
            cbs = new ArrayList<>(sTorchCallbacks);
            exs = new ArrayList<>(sTorchExecutors);
        }
        for (int i = 0; i < cbs.size(); i++) {
            final android.hardware.camera2.CameraManager.TorchCallback cb = cbs.get(i);
            exs.get(i).execute(() -> cb.onTorchModeChanged(id, on));
        }
    }

    private static void notifyTorchUnavailable(int index) {
        String id = String.valueOf(index);
        List<android.hardware.camera2.CameraManager.TorchCallback> cbs;
        List<java.util.concurrent.Executor> exs;
        synchronized (MeglerCameras.class) {
            cbs = new ArrayList<>(sTorchCallbacks);
            exs = new ArrayList<>(sTorchExecutors);
        }
        for (int i = 0; i < cbs.size(); i++) {
            final android.hardware.camera2.CameraManager.TorchCallback cb = cbs.get(i);
            exs.get(i).execute(() -> cb.onTorchModeUnavailable(id));
        }
    }
}

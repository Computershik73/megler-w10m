// Overlay: a class of this framework's own, new (the original has no camera). The natives behind
// android.hardware.Camera (the overlay's), which core/src/drivers/mg_java_camera.c answers over the shell's cameras
// (megler_camera_host in core/include/megler.h: Windows.Media.Capture on a phone).
package megler;

/**
 * The phone's cameras. A camera is a handle from open(); start() has its pictures come, and waitNews() waits for the next
 * news of it on the thread that takes the pictures: a picture held (copyFrame and render read it until the next), a focus
 * that ended, the camera gone.
 */
public final class CameraNative {
    private CameraNative() {}
    public static final int NEWS_FRAME = 1, NEWS_FOCUSED = 2, NEWS_NOT_FOCUSED = 4, NEWS_GONE = 8;
    public static final int FOCUS_NONE = 0, FOCUS_ONCE = 1, FOCUS_MACRO = 2, FOCUS_CONTINUOUS = 3;
    public static final int FEATURE_ANY = 1, FEATURE_BACK = 2, FEATURE_FRONT = 4, FEATURE_AUTOFOCUS = 8, FEATURE_FLASH = 16;
    public static native int count();
    /** out = { facing, orientation, focus, light }, the last two 1, 0, or -1 for not known before the camera was opened once. */
    public static native boolean info(int index, int[] out);
    public static native int features();
    /**
     * Whether Windows refused the camera a short while ago: an open is then refused at once, without asking Windows again, as
     * Android refuses an app without the camera permission (core/src/drivers/mg_java_camera.c, mg_jcamera_refused).
     */
    public static native boolean refused(int index);
    /** 0 when it cannot be opened; the log says why. */
    public static native long open(int index);
    /** { focus, macro, torch (1) and flash (2), n, then width, height, min fps, max fps of each of the n sizes, the largest first }. */
    public static native int[] caps(long h);
    public static native boolean start(long h, int width, int height, int fps);
    public static native void stop(long h);
    public static native int waitNews(long h, int ms);
    /** The picture held: width << 16 | height. */
    public static native int frameSize(long h);
    /** Bytes of a picture of this size in an ImageFormat (NV21, YV12). */
    public static native int frameBytes(int width, int height, int format);
    /** The picture held into dst in an ImageFormat (NV21, YV12): the bytes written, -1 when dst is too small. */
    public static native int copyFrame(long h, byte[] dst, int format);
    /** The picture held into a direct buffer, from its start, in an ImageFormat (NV21, YV12): the bytes written, -1 when it cannot be. */
    public static native int copyFrameTo(long h, java.nio.ByteBuffer dst, int format);
    /** The picture held into dst, mirrored first if asked and turned `rotation` degrees clockwise: dst is of the turned size. */
    public static native boolean render(long h, android.graphics.Bitmap dst, int rotation, boolean mirror);
    /**
     * The picture held copied for a view, which a preview's own thread then draws (renderView, as render draws the one held)
     * while the camera's thread goes on with the next; viewSize is that copy's width << 16 | height. Not two at once.
     */
    public static native boolean holdView(long h);
    public static native int viewSize(long h);
    public static native boolean renderView(long h, android.graphics.Bitmap dst, int rotation, boolean mirror);
    /** out = { the pictures kept since start, those dropped for coming sooner than the rate it was started at }. */
    public static native void counts(long h, long[] out);
    public static native boolean focus(long h, int mode);
    public static native void torch(long h, boolean on);
    public static native void close(long h);
    /** { width, height of each size a photo is taken at, the largest first }; empty where the shell takes none (megler.Photo makes one of the stream's then). */
    public static native int[] photoSizes(long h);
    public static final int FLASH_OFF = 0, FLASH_ON = 1, FLASH_AUTO = 2;
    /** A photo of one of those sizes: a JPEG file as the sensor sees it; null where none was taken. It may take seconds; while streaming. */
    public static native byte[] photo(long h, int width, int height, int quality, int flash);
}

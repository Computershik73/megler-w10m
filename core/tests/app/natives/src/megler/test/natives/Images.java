package megler.test.natives;

import android.graphics.Canvas;
import android.view.Surface;

/** Native code's image readers (jni/images.c). */
final class Images {
    static { System.loadLibrary("images"); }
    private Images() {}

    /** A reader made, asked about, drawn on and read, and what was seen of it. */
    static native String reader();

    /** A SurfaceTexture in native code's hands (<android/surface_texture.h>), on this thread's context: `second`, another external texture for it. */
    static native String texture(android.graphics.SurfaceTexture t, Object no, int second);

    /** From native code: `count` pictures drawn on its reader's Surface -- blue, white, and 0xFF204060. False where one could not be. */
    static boolean draw(Surface s, int count) {
        final int[] colours = { 0xFF0000FF, 0xFFFFFFFF, 0xFF204060 };
        for (int k = 0; k < count; k++) {
            Canvas c = s.lockCanvas(null);
            if (c == null) return false;
            c.drawColor(colours[k % 3]);
            s.unlockCanvasAndPost(c);
        }
        return s.isValid();
    }

    /** Whether its Surface can still be drawn on. */
    static boolean valid(Surface s) { return s.isValid(); }
}

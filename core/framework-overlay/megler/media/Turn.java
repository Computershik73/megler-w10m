// Added by the overlay: films that are to be turned as they are shown.
//
// A phone's camera chip lies across the phone, so a film recorded with the phone upright has its pictures lying on their side, and the
// file says by how much they are to be turned (MediaFormat's "rotation-degrees", clockwise). On Android the decoder's surface
// does it: MediaCodec hands the angle on with each picture (a buffer's transform), and whoever shows the buffer turns it -- the
// screen for a SurfaceView, a TextureView, and an app that draws a SurfaceTexture with OpenGL ES by the matrix it is given.
// A player only makes its view upright (ExoPlayer: the width and the height the other way round). To 0.1.0.989 nothing here
// did, and every such film lay on its side, drawn out to an upright view.
package megler.media;

import android.graphics.Canvas;
import android.media.MediaFormat;

public final class Turn {
    private Turn() {}

    /** By how much a decoder's pictures are to be turned: 0, 90, 180 or 270, clockwise. */
    public static int of(MediaFormat f) {
        final int d = f.getInteger(MediaFormat.KEY_ROTATION, 0) % 360, up = d < 0 ? d + 360 : d;
        return up == 90 || up == 180 || up == 270 ? up : 0;
    }
    /** Whether the picture's width is seen as a height. */
    public static boolean aside(int degrees) { return degrees == 90 || degrees == 270; }

    /** What is drawn next at (0, 0) to (width, height) -- to (height, width) where it is `aside` -- is seen turned in (0, 0) to (width, height). */
    public static void canvas(Canvas c, int degrees, float width, float height) {
        if (degrees == 90) c.translate(width, 0);
        else if (degrees == 180) c.translate(width, height);
        else if (degrees == 270) c.translate(0, height);
        else return;
        c.rotate(degrees);
    }

    /**
     * The matrix an app draws a SurfaceTexture's picture with (Android's GLConsumer::computeTransformMatrix): from the place in the upright picture,
     * its lowest row first as OpenGL has it, to the place in the texture, whose rows are the highest first and lie as they were recorded.
     */
    public static void matrix(float[] m, int degrees) {
        for (int i = 0; i < 16; i++) m[i] = i % 5 == 0 ? 1 : 0;
        switch (degrees) {
        case 90: m[0] = 0; m[1] = -1; m[4] = -1; m[5] = 0; m[12] = 1; m[13] = 1; break;
        case 180: m[0] = -1; m[12] = 1; break;
        case 270: m[0] = 0; m[1] = 1; m[4] = 1; m[5] = 0; break;
        default: m[5] = -1; m[13] = 1; break;
        }
    }
}

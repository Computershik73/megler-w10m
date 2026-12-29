package android.graphics;

/**
 * Megler: a class of Android's up to 6.0, gone from it since, which apps made before use still: the version of NetEase Cloud Music that a 32-bit phone runs has one in its
 * player's bar and ended with NoClassDefFoundError (site report 389). It drew with the destination's colour that is, or is not, near `opColor`; where the graphics
 * processor draws, as in every window since Android 4, it was drawn as if there were none ("Hardware acceleration, unsupported operations"), and so it is here.
 */
@Deprecated
public class AvoidXfermode extends Xfermode {
    public enum Mode {
        AVOID(0),
        TARGET(1);
        Mode(int nativeInt) { this.nativeInt = nativeInt; }
        final int nativeInt;
    }
    public AvoidXfermode(int opColor, int tolerance, Mode mode) {
        if (tolerance < 0 || tolerance > 255) throw new IllegalArgumentException("tolerance must be 0..255");
    }
}

package android.graphics;
public class PorterDuffXfermode extends Xfermode {
    public PorterDuffXfermode(PorterDuff.Mode m) { mode = m.nativeInt; }
    /* A BlendMode's own (BlendMode.getXfermode). */
    PorterDuffXfermode(int n) { mode = n; }
}

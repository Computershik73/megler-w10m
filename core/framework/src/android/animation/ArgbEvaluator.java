package android.animation;
/* Colours mixed as light, by a gamma of 2.2, as Android's (sRGB's own curve gives a shade or two of 255 otherwise). */
public class ArgbEvaluator implements TypeEvaluator {
    private static final ArgbEvaluator sInstance = new ArgbEvaluator();
    public static ArgbEvaluator getInstance() { return sInstance; }
    public Object evaluate(float f, Object a, Object b) {
        int s = (Integer) a, e = (Integer) b;
        float sa = ((s >> 24) & 255) / 255f, sr = lin(((s >> 16) & 255) / 255f), sg = lin(((s >> 8) & 255) / 255f), sb = lin((s & 255) / 255f);
        float ea = ((e >> 24) & 255) / 255f, er = lin(((e >> 16) & 255) / 255f), eg = lin(((e >> 8) & 255) / 255f), eb = lin((e & 255) / 255f);
        float al = sa + f * (ea - sa), r = srgb(sr + f * (er - sr)), g = srgb(sg + f * (eg - sg)), bl = srgb(sb + f * (eb - sb));
        return Math.round(al * 255) << 24 | Math.round(r * 255) << 16 | Math.round(g * 255) << 8 | Math.round(bl * 255);
    }
    private static float lin(float c) { return (float) Math.pow(c, 2.2); }
    private static float srgb(float c) { return (float) Math.pow(c, 1 / 2.2); }
}

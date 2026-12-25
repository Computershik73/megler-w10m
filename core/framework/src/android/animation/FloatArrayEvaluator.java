package android.animation;

/* The numbers of two arrays each between the two, in an array of its own or, given one, in that. (Written by hand: a
 * generated one answered null.) */
public class FloatArrayEvaluator implements TypeEvaluator<float[]> {
    private float[] mArray;
    public FloatArrayEvaluator() {}
    public FloatArrayEvaluator(float[] reuse) { mArray = reuse; }
    @Override public float[] evaluate(float f, float[] a, float[] b) {
        float[] r = mArray != null ? mArray : new float[a.length];
        for (int i = 0; i < r.length; i++) r[i] = a[i] + f * (b[i] - a[i]);
        return r;
    }
}

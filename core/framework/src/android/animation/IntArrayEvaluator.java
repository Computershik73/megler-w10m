package android.animation;

/* The numbers of two arrays each between the two, in an array of its own or, given one, in that. (Written by hand: a
 * generated one answered null.) */
public class IntArrayEvaluator implements TypeEvaluator<int[]> {
    private int[] mArray;
    public IntArrayEvaluator() {}
    public IntArrayEvaluator(int[] reuse) { mArray = reuse; }
    @Override public int[] evaluate(float f, int[] a, int[] b) {
        int[] r = mArray != null ? mArray : new int[a.length];
        for (int i = 0; i < r.length; i++) r[i] = (int) (a[i] + f * (b[i] - a[i]));
        return r;
    }
}

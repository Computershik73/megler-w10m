package android.renderscript;

/** Two by two, by columns: get(x, y) is the value of column x and row y. */
public class Matrix2f {
    final float[] mMat;
    public Matrix2f() {
        mMat = new float[4];
        loadIdentity();
    }
    public Matrix2f(float[] dataArray) {
        mMat = new float[4];
        System.arraycopy(dataArray, 0, mMat, 0, mMat.length);
    }
    public float[] getArray() { return mMat; }
    public float get(int x, int y) { return mMat[x * 2 + y]; }
    public void set(int x, int y, float v) { mMat[x * 2 + y] = v; }
    public void loadIdentity() { load(1, 0, 0, 1); }
    private void load(float a, float b, float c, float d) {
        mMat[0] = a;
        mMat[1] = b;
        mMat[2] = c;
        mMat[3] = d;
    }
    public void load(Matrix2f src) { System.arraycopy(src.getArray(), 0, mMat, 0, mMat.length); }
    public void loadRotate(float rot) {
        final float r = rot * (float) (Math.PI / 180.0), c = (float) Math.cos(r), s = (float) Math.sin(r);
        load(c, -s, s, c);
    }
    public void loadScale(float x, float y) { load(x, 0, 0, y); }
    public void loadMultiply(Matrix2f lhs, Matrix2f rhs) {
        final float[] out = new float[4];
        for (int i = 0; i < 2; i++)
            for (int k = 0; k < 2; k++) out[i * 2 + k] = lhs.get(0, k) * rhs.get(i, 0) + lhs.get(1, k) * rhs.get(i, 1);
        System.arraycopy(out, 0, mMat, 0, 4);
    }
    public void multiply(Matrix2f rhs) { loadMultiply(this, rhs); }
    public void rotate(float rot) {
        final Matrix2f m = new Matrix2f();
        m.loadRotate(rot);
        multiply(m);
    }
    public void scale(float x, float y) {
        final Matrix2f m = new Matrix2f();
        m.loadScale(x, y);
        multiply(m);
    }
    public void transpose() {
        final float t = mMat[1];
        mMat[1] = mMat[2];
        mMat[2] = t;
    }
}

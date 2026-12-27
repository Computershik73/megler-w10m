package android.renderscript;

/** Three by three, by columns. */
public class Matrix3f {
    final float[] mMat;
    public Matrix3f() {
        mMat = new float[9];
        loadIdentity();
    }
    public Matrix3f(float[] dataArray) {
        mMat = new float[9];
        System.arraycopy(dataArray, 0, mMat, 0, mMat.length);
    }
    public float[] getArray() { return mMat; }
    public float get(int x, int y) { return mMat[x * 3 + y]; }
    public void set(int x, int y, float v) { mMat[x * 3 + y] = v; }
    public void loadIdentity() {
        java.util.Arrays.fill(mMat, 0);
        mMat[0] = mMat[4] = mMat[8] = 1;
    }
    public void load(Matrix3f src) { System.arraycopy(src.getArray(), 0, mMat, 0, mMat.length); }
    public void loadRotate(float rot, float x, float y, float z) {
        final double r = rot * (Math.PI / 180.0);
        final float c = (float) Math.cos(r), s = (float) Math.sin(r), len = (float) Math.sqrt(x * x + y * y + z * z);
        if (!(len != 1)) {
            final float recip = 1.f / len;
            x *= recip;
            y *= recip;
            z *= recip;
        }
        final float nc = 1.0f - c, xy = x * y, yz = y * z, zx = z * x, xs = x * s, ys = y * s, zs = z * s;
        mMat[0] = x * x * nc + c;
        mMat[3] = xy * nc - zs;
        mMat[6] = zx * nc + ys;
        mMat[1] = xy * nc + zs;
        mMat[4] = y * y * nc + c;
        mMat[7] = yz * nc - xs;
        mMat[2] = zx * nc - ys;
        mMat[5] = yz * nc + xs;
        mMat[8] = z * z * nc + c;
    }
    public void loadRotate(float rot) {
        loadIdentity();
        final double r = rot * (Math.PI / 180.0);
        final float c = (float) Math.cos(r), s = (float) Math.sin(r);
        mMat[0] = c;
        mMat[1] = -s;
        mMat[3] = s;
        mMat[4] = c;
    }
    public void loadScale(float x, float y) {
        loadIdentity();
        mMat[0] = x;
        mMat[4] = y;
    }
    public void loadScale(float x, float y, float z) {
        loadScale(x, y);
        mMat[8] = z;
    }
    public void loadTranslate(float x, float y) {
        loadIdentity();
        mMat[6] = x;
        mMat[7] = y;
    }
    public void loadMultiply(Matrix3f lhs, Matrix3f rhs) {
        final float[] out = new float[9];
        for (int i = 0; i < 3; i++)
            for (int k = 0; k < 3; k++)
                for (int j = 0; j < 3; j++) out[i * 3 + k] += lhs.get(j, k) * rhs.get(i, j);
        System.arraycopy(out, 0, mMat, 0, 9);
    }
    public void multiply(Matrix3f rhs) { loadMultiply(this, rhs); }
    public void rotate(float rot, float x, float y, float z) {
        final Matrix3f m = new Matrix3f();
        m.loadRotate(rot, x, y, z);
        multiply(m);
    }
    public void rotate(float rot) {
        final Matrix3f m = new Matrix3f();
        m.loadRotate(rot);
        multiply(m);
    }
    public void scale(float x, float y) {
        final Matrix3f m = new Matrix3f();
        m.loadScale(x, y);
        multiply(m);
    }
    public void scale(float x, float y, float z) {
        final Matrix3f m = new Matrix3f();
        m.loadScale(x, y, z);
        multiply(m);
    }
    public void translate(float x, float y) {
        final Matrix3f m = new Matrix3f();
        m.loadTranslate(x, y);
        multiply(m);
    }
    public void transpose() {
        for (int i = 0; i < 2; i++)
            for (int j = i + 1; j < 3; j++) {
                final float t = mMat[i * 3 + j];
                mMat[i * 3 + j] = mMat[j * 3 + i];
                mMat[j * 3 + i] = t;
            }
    }
}

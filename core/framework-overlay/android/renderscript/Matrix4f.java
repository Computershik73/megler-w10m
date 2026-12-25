package android.renderscript;

/** Four by four, by columns, as OpenGL has its own (whose sums android.opengl.Matrix makes here too). */
public class Matrix4f {
    final float[] mMat;
    public Matrix4f() {
        mMat = new float[16];
        loadIdentity();
    }
    public Matrix4f(float[] dataArray) {
        mMat = new float[16];
        System.arraycopy(dataArray, 0, mMat, 0, mMat.length);
    }
    public float[] getArray() { return mMat; }
    public float get(int x, int y) { return mMat[x * 4 + y]; }
    public void set(int x, int y, float v) { mMat[x * 4 + y] = v; }
    public void loadIdentity() {
        java.util.Arrays.fill(mMat, 0);
        mMat[0] = mMat[5] = mMat[10] = mMat[15] = 1;
    }
    public void load(Matrix4f src) { System.arraycopy(src.getArray(), 0, mMat, 0, mMat.length); }
    public void load(Matrix3f src) {
        loadIdentity();
        for (int x = 0; x < 3; x++) for (int y = 0; y < 3; y++) set(x, y, src.get(x, y));
    }
    public void loadRotate(float rot, float x, float y, float z) {
        final double r = rot * (Math.PI / 180.0);
        final float c = (float) Math.cos(r), s = (float) Math.sin(r), len = (float) Math.sqrt(x * x + y * y + z * z);
        loadIdentity();
        if (!(len != 1)) {
            final float recip = 1.f / len;
            x *= recip;
            y *= recip;
            z *= recip;
        }
        final float nc = 1.0f - c, xy = x * y, yz = y * z, zx = z * x, xs = x * s, ys = y * s, zs = z * s;
        mMat[0] = x * x * nc + c;
        mMat[4] = xy * nc - zs;
        mMat[8] = zx * nc + ys;
        mMat[1] = xy * nc + zs;
        mMat[5] = y * y * nc + c;
        mMat[9] = yz * nc - xs;
        mMat[2] = zx * nc - ys;
        mMat[6] = yz * nc + xs;
        mMat[10] = z * z * nc + c;
    }
    public void loadScale(float x, float y, float z) {
        loadIdentity();
        mMat[0] = x;
        mMat[5] = y;
        mMat[10] = z;
    }
    public void loadTranslate(float x, float y, float z) {
        loadIdentity();
        mMat[12] = x;
        mMat[13] = y;
        mMat[14] = z;
    }
    public void loadMultiply(Matrix4f lhs, Matrix4f rhs) {
        final float[] out = new float[16];
        for (int i = 0; i < 4; i++)
            for (int k = 0; k < 4; k++)
                for (int j = 0; j < 4; j++) out[i * 4 + k] += lhs.get(j, k) * rhs.get(i, j);
        System.arraycopy(out, 0, mMat, 0, 16);
    }
    public void loadOrtho(float l, float r, float b, float t, float n, float f) {
        loadIdentity();
        mMat[0] = 2 / (r - l);
        mMat[5] = 2 / (t - b);
        mMat[10] = -2 / (f - n);
        mMat[12] = -(r + l) / (r - l);
        mMat[13] = -(t + b) / (t - b);
        mMat[14] = -(f + n) / (f - n);
    }
    public void loadOrthoWindow(int w, int h) { loadOrtho(0, w, h, 0, -1, 1); }
    public void loadFrustum(float l, float r, float b, float t, float n, float f) {
        loadIdentity();
        mMat[0] = 2 * n / (r - l);
        mMat[5] = 2 * n / (t - b);
        mMat[8] = (r + l) / (r - l);
        mMat[9] = (t + b) / (t - b);
        mMat[10] = -(f + n) / (f - n);
        mMat[11] = -1;
        mMat[14] = -2 * f * n / (f - n);
        mMat[15] = 0;
    }
    public void loadPerspective(float fovy, float aspect, float near, float far) {
        final float top = near * (float) Math.tan((float) (fovy * Math.PI / 360.0f)), bottom = -top;
        loadFrustum(bottom * aspect, top * aspect, bottom, top, near, far);
    }
    public void loadProjectionNormalized(int w, int h) {
        final Matrix4f m1 = new Matrix4f(), m2 = new Matrix4f();
        if (w > h) {
            final float aspect = ((float) w) / h;
            m1.loadFrustum(-aspect, aspect, -1, 1, 1, 100);
        } else {
            final float aspect = ((float) h) / w;
            m1.loadFrustum(-1, 1, -aspect, aspect, 1, 100);
        }
        m2.loadRotate(180, 0, 1, 0);
        m1.loadMultiply(m1, m2);
        m2.loadScale(-2, 2, 1);
        m1.loadMultiply(m1, m2);
        m2.loadTranslate(0, 0, 2);
        m1.loadMultiply(m1, m2);
        load(m1);
    }
    public void multiply(Matrix4f rhs) { loadMultiply(this, rhs); }
    public void rotate(float rot, float x, float y, float z) {
        final Matrix4f m = new Matrix4f();
        m.loadRotate(rot, x, y, z);
        multiply(m);
    }
    public void scale(float x, float y, float z) {
        final Matrix4f m = new Matrix4f();
        m.loadScale(x, y, z);
        multiply(m);
    }
    public void translate(float x, float y, float z) {
        final Matrix4f m = new Matrix4f();
        m.loadTranslate(x, y, z);
        multiply(m);
    }
    private float cofactor(int i, int j) {
        final int c0 = (i + 1) % 4, c1 = (i + 2) % 4, c2 = (i + 3) % 4, r0 = (j + 1) % 4, r1 = (j + 2) % 4, r2 = (j + 3) % 4;
        final float minor = mMat[c0 + 4 * r0] * (mMat[c1 + 4 * r1] * mMat[c2 + 4 * r2] - mMat[c1 + 4 * r2] * mMat[c2 + 4 * r1])
                - mMat[c0 + 4 * r1] * (mMat[c1 + 4 * r0] * mMat[c2 + 4 * r2] - mMat[c1 + 4 * r2] * mMat[c2 + 4 * r0])
                + mMat[c0 + 4 * r2] * (mMat[c1 + 4 * r0] * mMat[c2 + 4 * r1] - mMat[c1 + 4 * r1] * mMat[c2 + 4 * r0]);
        return ((i + j) & 1) != 0 ? -minor : minor;
    }
    private boolean inverse(boolean transposed) {
        final float[] out = new float[16];
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) out[transposed ? 4 * j + i : 4 * i + j] = cofactor(i, j);
        final float det = transposed ? mMat[0] * out[0] + mMat[4] * out[4] + mMat[8] * out[8] + mMat[12] * out[12]
                : mMat[0] * out[0] + mMat[4] * out[1] + mMat[8] * out[2] + mMat[12] * out[3];
        if (Math.abs(det) < 1e-6) return false;
        for (int i = 0; i < 16; i++) mMat[i] = out[i] / det;
        return true;
    }
    public boolean inverse() { return inverse(false); }
    public boolean inverseTranspose() { return inverse(true); }
    public void transpose() {
        for (int i = 0; i < 3; i++)
            for (int j = i + 1; j < 4; j++) {
                final float t = mMat[i * 4 + j];
                mMat[i * 4 + j] = mMat[j * 4 + i];
                mMat[j * 4 + i] = t;
            }
    }
}

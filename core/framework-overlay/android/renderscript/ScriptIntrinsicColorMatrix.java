package android.renderscript;

/** Each cell by a matrix, and something added: of bytes as 0 to 255, what is added as 0 to 1 of that. */
public final class ScriptIntrinsicColorMatrix extends ScriptIntrinsic {
    private final Matrix4f mMatrix = new Matrix4f();
    private final Float4 mAdd = new Float4();
    protected ScriptIntrinsicColorMatrix() { super(); }
    private ScriptIntrinsicColorMatrix(RenderScript rs) { super(rs); }
    @Deprecated public static ScriptIntrinsicColorMatrix create(RenderScript rs, Element e) { return create(rs); }
    public static ScriptIntrinsicColorMatrix create(RenderScript rs) { return new ScriptIntrinsicColorMatrix(rs); }
    public void setColorMatrix(Matrix4f m) { mMatrix.load(m); }
    public void setColorMatrix(Matrix3f m) { mMatrix.load(m); }
    public void setAdd(Float4 f) { mAdd.set(f); }
    public void setAdd(float r, float g, float b, float a) { mAdd.setValues(r, g, b, a); }
    private void rows(float... m) {
        mMatrix.loadIdentity();
        for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) mMatrix.set(x, y, m[y * 3 + x]);
    }
    public void setGreyscale() { rows(0.299f, 0.587f, 0.114f, 0.299f, 0.587f, 0.114f, 0.299f, 0.587f, 0.114f); }
    public void setYUVtoRGB() { rows(1, 0, 1.13983f, 1, -0.39465f, -0.5806f, 1, 2.03211f, 0); }
    public void setRGBtoYUV() { rows(0.299f, 0.587f, 0.114f, -0.14713f, -0.28886f, 0.436f, 0.615f, -0.51499f, -0.10001f); }
    public void forEach(Allocation ain, Allocation aout) { forEach(ain, aout, null); }
    public void forEach(Allocation ain, Allocation aout, LaunchOptions opt) { run(0, ain, aout, opt); }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        for (Allocation a : new Allocation[] { in, out }) {
            final Element e = a.getElement();
            if (e.mType != Element.DataType.UNSIGNED_8 && e.mType != Element.DataType.FLOAT_32 || e.mVectorSize < 1)
                throw new RSIllegalArgumentException("Unsupported element type.");
        }
        same(in, out);
        in.toRead();
        out.valid();
        final Element a = in.getElement(), b = out.getElement();
        final boolean fa = floats(a), fb = floats(b);
        final float by = fa == fb ? 1 : fb ? 1 / 255.f : 255, add = fb ? 1 : 255;
        final float[] m = new float[16];
        for (int i = 0; i < 16; i++) m[i] = mMatrix.mMat[i] * by;
        final int[] r = range(out, opt);
        megler.Rs.matrix(in.mAt, in.mStride, out.mAt, out.mStride, a.mVectorSize, fa, b.mVectorSize, fb, m,
                new float[] { mAdd.x * add, mAdd.y * add, mAdd.z * add, mAdd.w * add }, r[0], r[1], r[2], r[3]);
        out.wrote();
    }
    public KernelID getKernelID() { return kernel(0); }
}

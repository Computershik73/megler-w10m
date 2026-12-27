package android.renderscript;

/** How many cells have each value. */
public final class ScriptIntrinsicHistogram extends ScriptIntrinsic {
    private Allocation mOut;
    private float[] mDot = { 0.299f, 0.587f, 0.114f, 0 };
    protected ScriptIntrinsicHistogram() { super(); }
    private ScriptIntrinsicHistogram(RenderScript rs) { super(rs); }
    public static ScriptIntrinsicHistogram create(RenderScript rs, Element e) {
        of(e, "Unsupported element type.", Element.U8_4(rs), Element.U8_3(rs), Element.U8_2(rs), Element.U8(rs));
        return new ScriptIntrinsicHistogram(rs);
    }
    public void setDotCoefficients(float r, float g, float b, float a) {
        if (r < 0 || g < 0 || b < 0 || a < 0) throw new RSIllegalArgumentException("Coefficient may not be negative.");
        if (r + g + b + a > 1.0f) throw new RSIllegalArgumentException("Sum of coefficients must be 1.0 or less.");
        mDot = new float[] { r, g, b, a };
    }
    public void setOutput(Allocation aout) {
        mOut = aout;
        final Element e = aout.getElement();
        if (e.mType != Element.DataType.UNSIGNED_32 && e.mType != Element.DataType.SIGNED_32 || e.mVectorSize < 1) throw new RSIllegalArgumentException("Output type must be U32 or I32.");
        if (aout.getType().getX() != 256 || aout.getType().getY() != 0 || aout.getType().hasMipmaps() || aout.getType().getYuv() != 0)
            throw new RSIllegalArgumentException("Output must be 1D, 256 elements.");
    }
    public void forEach(Allocation ain) { forEach(ain, null); }
    public void forEach(Allocation ain, LaunchOptions opt) {
        if (mOut != null && ain.getElement().getVectorSize() < mOut.getElement().getVectorSize())
            throw new RSIllegalArgumentException("Input vector size must be >= output vector size.");
        run(0, ain, null, opt);
    }
    public void forEach_Dot(Allocation ain) { forEach_Dot(ain, null); }
    public void forEach_Dot(Allocation ain, LaunchOptions opt) {
        if (mOut != null && mOut.getElement().getVectorSize() != 1) throw new RSIllegalArgumentException("Output vector size must be one.");
        run(1, ain, null, opt);
    }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        of(in.getElement(), "Input is not of expected format.", Element.U8_4(mRS), Element.U8_3(mRS), Element.U8_2(mRS), Element.U8(mRS));
        if (mOut == null) return;
        in.toRead();
        mOut.valid();
        final int cells = mOut.getElement().mVectorSize;
        final int[] r = range(in, opt), n = new int[256 * (cells == 3 ? 4 : cells)];
        megler.Rs.count(in.mAt, in.mStride, in.getElement().mVectorSize, n, cells, slot == 1 ? mDot : null, r[0], r[1], r[2], r[3]);
        mOut.copyFromUnchecked(n);
    }
    @Override void field(int slot, Allocation a) { setOutput(a); }
    public KernelID getKernelID_Separate() { return kernel(0); }
    public FieldID getFieldID_Input() { return fieldID(1); }
}

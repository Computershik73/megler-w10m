package android.renderscript;

/** Each cell of the 3 by 3 round it, by weights: what is outside is the edge's cell. */
public final class ScriptIntrinsicConvolve3x3 extends ScriptIntrinsic {
    private final float[] mValues = new float[9];
    private Allocation mInput;
    protected ScriptIntrinsicConvolve3x3() { super(); }
    private ScriptIntrinsicConvolve3x3(RenderScript rs) {
        super(rs);
        mValues[4] = 1;
    }
    public static ScriptIntrinsicConvolve3x3 create(RenderScript rs, Element e) {
        of(e, "Unsupported element type.", Element.U8(rs), Element.U8_2(rs), Element.U8_3(rs), Element.U8_4(rs), Element.F32(rs), Element.F32_2(rs), Element.F32_3(rs), Element.F32_4(rs));
        return new ScriptIntrinsicConvolve3x3(rs);
    }
    public void setInput(Allocation ain) { mInput = ain; }
    public void setCoefficients(float[] v) {
        for (int i = 0; i < mValues.length; i++) {
            if (Float.isNaN(v[i]) || Float.isInfinite(v[i])) throw new RSIllegalArgumentException("Weights must be finite numbers.");
            mValues[i] = v[i];
        }
    }
    public void forEach(Allocation aout) { run(0, null, aout, null); }
    public void forEach(Allocation aout, LaunchOptions opt) { run(0, null, aout, opt); }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        if (mInput == null) {
            android.util.Log.e("RenderScript", "Convolve3x3 executed without input, skipping");
            return;
        }
        mInput.toRead();
        out.valid();
        final Element e = mInput.getElement();
        if (!e.isCompatible(out.getElement())) throw new RSIllegalArgumentException("Output is not of the input's format.");
        final int[] r = range(out, opt);
        final int w = mInput.mType.mDimX, h = Math.max(mInput.mType.mDimY, 1);
        Allocation from = mInput;
        if (from.mAt == out.mAt) {
            from = Allocation.createTyped(mRS, mInput.getType());
            from.copyFrom(mInput);
        }
        megler.Rs.fold(from.mAt, from.mStride, out.mAt, out.mStride, w, h, e.mVectorSize, floats(e), 3, mValues, r[0], Math.min(r[1], w), r[2], Math.min(r[3], h));
        from.valid();   // (see ScriptIntrinsicBlur)
        out.wrote();
    }
    @Override void field(int slot, Allocation a) { setInput(a); }
    public KernelID getKernelID() { return kernel(0); }
    public FieldID getFieldID_Input() { return fieldID(1); }
}

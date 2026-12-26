package android.renderscript;

/** Each cell of the 5 by 5 round it, by weights: what is outside is the edge's cell. */
public final class ScriptIntrinsicConvolve5x5 extends ScriptIntrinsic {
    private final float[] mValues = new float[25];
    private Allocation mInput;
    protected ScriptIntrinsicConvolve5x5() { super(); }
    private ScriptIntrinsicConvolve5x5(RenderScript rs) {
        super(rs);
        mValues[12] = 1;
    }
    public static ScriptIntrinsicConvolve5x5 create(RenderScript rs, Element e) {
        of(e, "Unsupported element type.", Element.U8(rs), Element.U8_2(rs), Element.U8_3(rs), Element.U8_4(rs), Element.F32(rs), Element.F32_2(rs), Element.F32_3(rs), Element.F32_4(rs));
        return new ScriptIntrinsicConvolve5x5(rs);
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
            android.util.Log.e("RenderScript", "Convolve5x5 executed without input, skipping");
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
        megler.Rs.fold(from.mAt, from.mStride, out.mAt, out.mStride, w, h, e.mVectorSize, floats(e), 5, mValues, r[0], Math.min(r[1], w), r[2], Math.min(r[3], h));
        from.valid();   // (see ScriptIntrinsicBlur)
        out.wrote();
    }
    @Override void field(int slot, Allocation a) { setInput(a); }
    public KernelID getKernelID() { return kernel(0); }
    public FieldID getFieldID_Input() { return fieldID(1); }
}

package android.renderscript;

/** A picture of another size. */
public final class ScriptIntrinsicResize extends ScriptIntrinsic {
    private Allocation mInput;
    protected ScriptIntrinsicResize() { super(); }
    private ScriptIntrinsicResize(RenderScript rs) { super(rs); }
    public static ScriptIntrinsicResize create(RenderScript rs) { return new ScriptIntrinsicResize(rs); }
    public void setInput(Allocation ain) {
        final Element e = ain.getElement();
        of(e, "Unsupported element type.", Element.U8(mRS), Element.U8_2(mRS), Element.U8_3(mRS), Element.U8_4(mRS), Element.F32(mRS), Element.F32_2(mRS), Element.F32_3(mRS), Element.F32_4(mRS));
        mInput = ain;
    }
    public void forEach_bicubic(Allocation aout) { run(0, null, aout, null); }
    public void forEach_bicubic(Allocation aout, LaunchOptions opt) { run(0, null, aout, opt); }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        final Allocation a = mInput;
        if (a == null) {
            android.util.Log.e("RenderScript", "Resize executed without input, skipping");
            return;
        }
        if (a == out) throw new RSIllegalArgumentException("Output cannot be same as Input.");
        final Element e = a.getElement();
        if (!e.isCompatible(out.getElement())) throw new RSIllegalArgumentException("Output is not of the input's format.");
        a.toRead();
        out.valid();
        final int[] r = range(out, opt);
        megler.Rs.size(a.mAt, a.mStride, a.mType.mDimX, Math.max(a.mType.mDimY, 1), out.mAt, out.mStride, out.mType.mDimX, Math.max(out.mType.mDimY, 1),
                e.mVectorSize, floats(e), r[0], r[1], r[2], r[3]);
        out.wrote();
    }
    @Override void field(int slot, Allocation a) { setInput(a); }
    public KernelID getKernelID_bicubic() { return kernel(0); }
    public FieldID getFieldID_Input() { return fieldID(0); }
}

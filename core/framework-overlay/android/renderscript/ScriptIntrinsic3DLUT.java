package android.renderscript;

/** Each cell's red, green and blue as a place in a cube of colours; its alpha as it is. */
public final class ScriptIntrinsic3DLUT extends ScriptIntrinsic {
    private Allocation mLUT;
    private Element mElement;
    protected ScriptIntrinsic3DLUT() { super(); }
    private ScriptIntrinsic3DLUT(RenderScript rs, Element e) {
        super(rs);
        mElement = e;
    }
    public static ScriptIntrinsic3DLUT create(RenderScript rs, Element e) {
        of(e, "Element must be compatible with uchar4.", Element.U8_4(rs));
        return new ScriptIntrinsic3DLUT(rs, e);
    }
    public void setLUT(Allocation lut) {
        final Type t = lut.getType();
        if (t.getZ() == 0) throw new RSIllegalArgumentException("LUT must be 3d.");
        if (!t.getElement().isCompatible(mElement)) throw new RSIllegalArgumentException("LUT element type must match.");
        mLUT = lut;
    }
    public void forEach(Allocation ain, Allocation aout) { run(0, ain, aout, null); }
    public void forEach(Allocation ain, Allocation aout, LaunchOptions opt) { run(0, ain, aout, opt); }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        of(in.getElement(), "Input is not of expected format.", Element.U8_4(mRS));
        of(out.getElement(), "Output is not of expected format.", Element.U8_4(mRS));
        same(in, out);
        if (mLUT == null) return;
        in.toRead();
        out.valid();
        mLUT.toRead();
        final int[] r = range(out, opt);
        final Type t = mLUT.getType();
        megler.Rs.cube(in.mAt, in.mStride, out.mAt, out.mStride, mLUT.mAt, mLUT.mStride, mLUT.mSlice, t.mDimX, t.mDimY, t.mDimZ, r[0], r[1], r[2], r[3]);
        out.wrote();
    }
    public KernelID getKernelID() { return kernel(0); }
}

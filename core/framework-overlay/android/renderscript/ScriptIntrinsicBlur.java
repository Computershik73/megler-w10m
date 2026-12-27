package android.renderscript;

/** A Gaussian blur of up to 25 cells round: what is outside is the edge's cell. */
public final class ScriptIntrinsicBlur extends ScriptIntrinsic {
    private Allocation mInput;
    private float mRadius = 5.0f;
    protected ScriptIntrinsicBlur() { super(); }
    private ScriptIntrinsicBlur(RenderScript rs) { super(rs); }
    public static ScriptIntrinsicBlur create(RenderScript rs, Element e) {
        of(e, "Unsupported element type.", Element.U8_4(rs), Element.U8(rs));
        return new ScriptIntrinsicBlur(rs);
    }
    public void setInput(Allocation ain) {
        if (ain.getType().getY() == 0) throw new RSIllegalArgumentException("Input set to a 1D Allocation");
        mInput = ain;
    }
    public void setRadius(float radius) {
        if (radius <= 0 || radius > 25) throw new RSIllegalArgumentException("Radius out of range (0 < r <= 25).");
        mRadius = radius;
    }
    public void forEach(Allocation aout) { forEach(aout, null); }
    public void forEach(Allocation aout, LaunchOptions opt) {
        if (aout.getType().getY() == 0) throw new RSIllegalArgumentException("Output is a 1D Allocation");
        run(0, null, aout, opt);
    }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        final Allocation a = mInput;
        // (Without an input Android's says so in the log and does nothing.)
        if (a == null) {
            android.util.Log.e("RenderScript", "Blur executed without input, skipping");
            return;
        }
        a.toRead();
        out.valid();
        if (a.mType.mDimX != out.mType.mDimX || a.mType.mDimY != out.mType.mDimY || !a.getElement().isCompatible(out.getElement())) {
            // (Of another size: the cells there are both of.)
            if (!a.getElement().isCompatible(out.getElement())) throw new RSIllegalArgumentException("Output is not of the input's format.");
        }
        final int[] r = range(out, opt);
        r[1] = Math.min(r[1], a.mType.mDimX);
        r[3] = Math.min(r[3], a.mType.mDimY);
        Allocation from = a;
        if (a.mAt == out.mAt) {
            // (Into itself: from a copy of what was there.)
            from = Allocation.createTyped(mRS, a.getType());
            from.copyFrom(a);
        }
        if (r[1] > r[0] && r[3] > r[2])
            megler.Rs.blur(from.mAt, from.mStride, out.mAt, out.mStride, a.mType.mDimX, a.mType.mDimY, a.getElement().mSize, mRadius, r[0], r[1], r[2], r[3]);
        // (Asked once more: its address alone went down, and with nobody looking at the copy any more ART may collect it, and what it holds, in the middle of the work.)
        from.valid();
        out.wrote();
    }
    @Override void field(int slot, Allocation a) { setInput(a); }
    public KernelID getKernelID() { return kernel(0); }
    public FieldID getFieldID_Input() { return fieldID(1); }
}

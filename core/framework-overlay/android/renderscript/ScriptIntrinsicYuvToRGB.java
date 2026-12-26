package android.renderscript;

/** A YUV picture as RGBA: an allocation of a YUV type, or, as before Android 4.3, bytes of NV21 whose size is the output's. */
public final class ScriptIntrinsicYuvToRGB extends ScriptIntrinsic {
    private Allocation mInput;
    protected ScriptIntrinsicYuvToRGB() { super(); }
    private ScriptIntrinsicYuvToRGB(RenderScript rs) { super(rs); }
    public static ScriptIntrinsicYuvToRGB create(RenderScript rs, Element e) { return new ScriptIntrinsicYuvToRGB(rs); }
    public void setInput(Allocation ain) { mInput = ain; }
    public void forEach(Allocation aout) { run(0, null, aout, null); }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        final Allocation a = mInput;
        if (a == null) {
            android.util.Log.e("RenderScript", "YuvToRGB executed without input, skipping");
            return;
        }
        if (!out.getElement().isCompatible(Element.U8_4(mRS))) throw new RSIllegalArgumentException("Output is not of expected format.");
        a.toRead();
        out.valid();
        final int[] r = range(out, opt);
        final int w = out.mType.mDimX, h = out.mType.mDimY;
        if (a.mType.mDimYuv != 0) {
            r[1] = Math.min(r[1], a.mType.mDimX);
            r[3] = Math.min(r[3], a.mType.mDimY);
            megler.Rs.yuv(a.mAt, a.mStride, a.uAt(), a.vAt(), a.uvStride(), a.mType.mDimYuv == android.graphics.ImageFormat.YV12 ? 1 : 2,
                    out.mAt, out.mStride, r[0], r[1], r[2], r[3]);
        } else {
            // (NV21 one row after another, of the output's width: one of fewer bytes is not read past its end.)
            final int stride = a.mType.mDimY > 0 ? a.mStride : w;
            final long size = a.mType.mDimY > 0 ? (long) a.mStride * a.mType.mDimY : (long) a.mType.mDimX * a.mType.mElement.mSize;
            if ((long) stride * h + (long) stride * ((h + 1) / 2) > size + stride) {
                android.util.Log.e("RenderScript", "YuvToRGB: the input is of another size than the output, skipping");
                return;
            }
            megler.Rs.yuv(a.mAt, stride, a.mAt + (long) stride * h + 1, a.mAt + (long) stride * h, stride, 2, out.mAt, out.mStride, r[0], r[1], r[2],
                    Math.min(r[3], (int) Math.min(h, 2 * ((size - (long) stride * h) / stride))));
        }
        out.wrote();
    }
    @Override void field(int slot, Allocation a) { setInput(a); }
    public KernelID getKernelID() { return kernel(0); }
    public FieldID getFieldID_Input() { return fieldID(0); }
}

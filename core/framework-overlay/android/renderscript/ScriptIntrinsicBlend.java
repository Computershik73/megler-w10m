package android.renderscript;

/** Two pictures put together, cell by cell: the second is also what comes of it. */
public class ScriptIntrinsicBlend extends ScriptIntrinsic {
    protected ScriptIntrinsicBlend() { super(); }
    private ScriptIntrinsicBlend(RenderScript rs) { super(rs); }
    public static ScriptIntrinsicBlend create(RenderScript rs, Element e) { return new ScriptIntrinsicBlend(rs); }
    @Override void run(int mode, Allocation in, Allocation out, LaunchOptions opt) {
        if (!in.getElement().isCompatible(Element.U8_4(mRS))) throw new RSIllegalArgumentException("Input is not of expected format.");
        if (!out.getElement().isCompatible(Element.U8_4(mRS))) throw new RSIllegalArgumentException("Output is not of expected format.");
        same(in, out);
        in.toRead();
        out.toRead();
        final int[] r = range(out, opt);
        megler.Rs.blend(in.mAt, in.mStride, out.mAt, out.mStride, mode, r[0], r[1], r[2], r[3]);
        out.wrote();
    }
    public void forEachClear(Allocation ain, Allocation aout) { forEachClear(ain, aout, null); }
    public void forEachClear(Allocation ain, Allocation aout, LaunchOptions opt) { run(0, ain, aout, opt); }
    public KernelID getKernelIDClear() { return kernel(0); }
    public void forEachSrc(Allocation ain, Allocation aout) { forEachSrc(ain, aout, null); }
    public void forEachSrc(Allocation ain, Allocation aout, LaunchOptions opt) { run(1, ain, aout, opt); }
    public KernelID getKernelIDSrc() { return kernel(1); }
    public void forEachDst(Allocation ain, Allocation aout) { forEachDst(ain, aout, null); }
    public void forEachDst(Allocation ain, Allocation aout, LaunchOptions opt) { /* (what is there stays) */ }
    public KernelID getKernelIDDst() { return kernel(2); }
    public void forEachSrcOver(Allocation ain, Allocation aout) { forEachSrcOver(ain, aout, null); }
    public void forEachSrcOver(Allocation ain, Allocation aout, LaunchOptions opt) { run(3, ain, aout, opt); }
    public KernelID getKernelIDSrcOver() { return kernel(3); }
    public void forEachDstOver(Allocation ain, Allocation aout) { forEachDstOver(ain, aout, null); }
    public void forEachDstOver(Allocation ain, Allocation aout, LaunchOptions opt) { run(4, ain, aout, opt); }
    public KernelID getKernelIDDstOver() { return kernel(4); }
    public void forEachSrcIn(Allocation ain, Allocation aout) { forEachSrcIn(ain, aout, null); }
    public void forEachSrcIn(Allocation ain, Allocation aout, LaunchOptions opt) { run(5, ain, aout, opt); }
    public KernelID getKernelIDSrcIn() { return kernel(5); }
    public void forEachDstIn(Allocation ain, Allocation aout) { forEachDstIn(ain, aout, null); }
    public void forEachDstIn(Allocation ain, Allocation aout, LaunchOptions opt) { run(6, ain, aout, opt); }
    public KernelID getKernelIDDstIn() { return kernel(6); }
    public void forEachSrcOut(Allocation ain, Allocation aout) { forEachSrcOut(ain, aout, null); }
    public void forEachSrcOut(Allocation ain, Allocation aout, LaunchOptions opt) { run(7, ain, aout, opt); }
    public KernelID getKernelIDSrcOut() { return kernel(7); }
    public void forEachDstOut(Allocation ain, Allocation aout) { forEachDstOut(ain, aout, null); }
    public void forEachDstOut(Allocation ain, Allocation aout, LaunchOptions opt) { run(8, ain, aout, opt); }
    public KernelID getKernelIDDstOut() { return kernel(8); }
    public void forEachSrcAtop(Allocation ain, Allocation aout) { forEachSrcAtop(ain, aout, null); }
    public void forEachSrcAtop(Allocation ain, Allocation aout, LaunchOptions opt) { run(9, ain, aout, opt); }
    public KernelID getKernelIDSrcAtop() { return kernel(9); }
    public void forEachDstAtop(Allocation ain, Allocation aout) { forEachDstAtop(ain, aout, null); }
    public void forEachDstAtop(Allocation ain, Allocation aout, LaunchOptions opt) { run(10, ain, aout, opt); }
    public KernelID getKernelIDDstAtop() { return kernel(10); }
    public void forEachXor(Allocation ain, Allocation aout) { forEachXor(ain, aout, null); }
    public void forEachXor(Allocation ain, Allocation aout, LaunchOptions opt) { run(11, ain, aout, opt); }
    public KernelID getKernelIDXor() { return kernel(11); }
    public void forEachMultiply(Allocation ain, Allocation aout) { forEachMultiply(ain, aout, null); }
    public void forEachMultiply(Allocation ain, Allocation aout, LaunchOptions opt) { run(14, ain, aout, opt); }
    public KernelID getKernelIDMultiply() { return kernel(14); }
    public void forEachAdd(Allocation ain, Allocation aout) { forEachAdd(ain, aout, null); }
    public void forEachAdd(Allocation ain, Allocation aout, LaunchOptions opt) { run(34, ain, aout, opt); }
    public KernelID getKernelIDAdd() { return kernel(34); }
    public void forEachSubtract(Allocation ain, Allocation aout) { forEachSubtract(ain, aout, null); }
    public void forEachSubtract(Allocation ain, Allocation aout, LaunchOptions opt) { run(35, ain, aout, opt); }
    public KernelID getKernelIDSubtract() { return kernel(35); }
}

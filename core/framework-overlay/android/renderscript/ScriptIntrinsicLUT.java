package android.renderscript;

/** A table for each of a cell's four bytes. */
public final class ScriptIntrinsicLUT extends ScriptIntrinsic {
    private final byte[] mCache = new byte[1024];
    protected ScriptIntrinsicLUT() { super(); }
    private ScriptIntrinsicLUT(RenderScript rs) {
        super(rs);
        for (int i = 0; i < 1024; i++) mCache[i] = (byte) i;
    }
    public static ScriptIntrinsicLUT create(RenderScript rs, Element e) { return new ScriptIntrinsicLUT(rs); }
    public void destroy() { super.destroy(); }
    private void put(int table, int index, int value) {
        if (index < 0 || index > 255) throw new RSIllegalArgumentException("Index out of range (0-255).");
        if (value < 0 || value > 255) throw new RSIllegalArgumentException("Value out of range (0-255).");
        mCache[table + index] = (byte) value;
    }
    public void setRed(int index, int value) { put(0, index, value); }
    public void setGreen(int index, int value) { put(256, index, value); }
    public void setBlue(int index, int value) { put(512, index, value); }
    public void setAlpha(int index, int value) { put(768, index, value); }
    public void forEach(Allocation ain, Allocation aout) { run(0, ain, aout, null); }
    public void forEach(Allocation ain, Allocation aout, LaunchOptions opt) { run(0, ain, aout, opt); }
    @Override void run(int slot, Allocation in, Allocation out, LaunchOptions opt) {
        of(in.getElement(), "Input is not of expected format.", Element.U8_4(mRS));
        of(out.getElement(), "Output is not of expected format.", Element.U8_4(mRS));
        same(in, out);
        in.toRead();
        out.valid();
        final int[] r = range(out, opt);
        megler.Rs.table(in.mAt, in.mStride, out.mAt, out.mStride, mCache, r[0], r[1], r[2], r[3]);
        out.wrote();
    }
    public KernelID getKernelID() { return kernel(0); }
}

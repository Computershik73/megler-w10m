package android.renderscript;

import android.util.Log;

/**
 * A script. Android's own intrinsics are run (each its own `run`); an app's (ScriptC) is code for a compiler that is in no phone
 * of Megler's, and does nothing: the log says so once.
 */
public class Script extends BaseObj {
    private static boolean sSaid;
    protected Script() { super(); }
    Script(RenderScript rs) { super(rs); }

    static void notRun() {
        if (sSaid) return;
        sSaid = true;
        Log.w("Megler", "renderscript: the app has a script of its own, which is not run here (Android's compiler makes it; the intrinsics are run)");
    }

    // ---- one of ours

    /** Kernel `slot` over the cells of `out` (or of `in`, for one that has no other), within `opt`. */
    void run(int slot, Allocation in, Allocation out, LaunchOptions opt) { notRun(); }
    /** A field of the script's set to an allocation: a script group's connection to it. */
    void field(int slot, Allocation a) {}
    KernelID kernel(int slot) { return new Kernel(mRS, this, slot); }
    FieldID fieldID(int slot) { return new FieldID(mRS, this, slot); }

    /** x from, x to, y from, y to: the cells to be written, all of them without `opt`. */
    static int[] range(Allocation a, LaunchOptions opt) {
        final int w = Math.max(a.mType.mDimX, 1), h = Math.max(a.mType.mDimY, 1);
        final int[] r = { 0, w, 0, h };
        if (opt == null) return r;
        if (opt.xend > 0) {
            r[0] = Math.min(opt.xstart, w);
            r[1] = Math.min(opt.xend, w);
        }
        if (opt.yend > 0) {
            r[2] = Math.min(opt.ystart, h);
            r[3] = Math.min(opt.yend, h);
        }
        return r;
    }
    static void same(Allocation in, Allocation out) {
        final Type a = in.getType(), b = out.getType();
        if (a.mDimX != b.mDimX || a.mDimY != b.mDimY || a.mDimZ != b.mDimZ || a.mDimFaces != b.mDimFaces || a.mDimMipmaps != b.mDimMipmaps)
            throw new RSRuntimeException("Dimension mismatch between parameters ain and aout!");
    }

    // ---- an app's own

    protected KernelID createKernelID(int slot, int sig, Element ein, Element eout) { return kernel(slot); }
    protected InvokeID createInvokeID(int slot) { return new InvokeID(); }
    protected FieldID createFieldID(int slot, Element e) { return fieldID(slot); }
    protected void invoke(int slot) { notRun(); }
    protected void invoke(int slot, FieldPacker v) { notRun(); }
    protected void forEach(int slot, Allocation ain, Allocation aout, FieldPacker v) { notRun(); }
    protected void forEach(int slot, Allocation ain, Allocation aout, FieldPacker v, LaunchOptions sc) { notRun(); }
    protected void forEach(int slot, Allocation[] ains, Allocation aout, FieldPacker v) { notRun(); }
    protected void forEach(int slot, Allocation[] ains, Allocation aout, FieldPacker v, LaunchOptions sc) { notRun(); }
    protected void reduce(int slot, Allocation[] ains, Allocation aout, LaunchOptions sc) { notRun(); }
    public void bindAllocation(Allocation va, int slot) {}
    public void setVar(int index, float v) {}
    public void setVar(int index, double v) {}
    public void setVar(int index, int v) {}
    public void setVar(int index, long v) {}
    public void setVar(int index, boolean v) {}
    public void setVar(int index, BaseObj o) {}
    public void setVar(int index, FieldPacker v) {}
    public void setVar(int index, FieldPacker v, Element e, int[] dims) {}
    public float getVarF(int index) { return 0; }
    public double getVarD(int index) { return 0; }
    public int getVarI(int index) { return 0; }
    public long getVarJ(int index) { return 0; }
    public boolean getVarB(int index) { return false; }
    public void getVarV(int index, FieldPacker v) {}
    public void setTimeZone(String timeZone) {}

    public static class Builder {
        RenderScript mRS;
        protected Builder() {}
    }
    public static class FieldBase {
        protected Element mElement;
        protected Allocation mAllocation;
        protected FieldBase() {}
        protected void init(RenderScript rs, int dimx) { mAllocation = Allocation.createSized(rs, mElement, dimx, Allocation.USAGE_SCRIPT); }
        protected void init(RenderScript rs, int dimx, int usages) { mAllocation = Allocation.createSized(rs, mElement, dimx, Allocation.USAGE_SCRIPT | usages); }
        public Element getElement() { return mElement; }
        public Type getType() { return mAllocation.getType(); }
        public Allocation getAllocation() { return mAllocation; }
        public void updateAllocation() {}
    }
    public static abstract class KernelID extends BaseObj {
        Script mScript;
        int mSlot;
        protected KernelID() { super(); }
        KernelID(RenderScript rs, Script s, int slot) {
            super(rs);
            mScript = s;
            mSlot = slot;
        }
        // (One kernel's id is asked for again and again, and a script group knows its kernels by it.)
        @Override public boolean equals(Object o) { return o instanceof KernelID && mScript != null && ((KernelID) o).mScript == mScript && ((KernelID) o).mSlot == mSlot; }
        @Override public int hashCode() { return System.identityHashCode(mScript) * 31 + mSlot; }
    }
    private static final class Kernel extends KernelID {
        Kernel(RenderScript rs, Script s, int slot) { super(rs, s, slot); }
    }
    public static final class InvokeID extends BaseObj {
        protected InvokeID() { super(); }
    }
    public static final class FieldID extends BaseObj {
        Script mScript;
        int mSlot;
        protected FieldID() { super(); }
        FieldID(RenderScript rs, Script s, int slot) {
            super(rs);
            mScript = s;
            mSlot = slot;
        }
        @Override public boolean equals(Object o) { return o instanceof FieldID && mScript != null && ((FieldID) o).mScript == mScript && ((FieldID) o).mSlot == mSlot; }
        @Override public int hashCode() { return System.identityHashCode(mScript) * 31 + mSlot; }
    }
    public static final class LaunchOptions {
        int xstart, ystart, xend, yend, zstart, zend;
        public LaunchOptions setX(int from, int to) {
            check(from, to);
            xstart = from;
            xend = to;
            return this;
        }
        public LaunchOptions setY(int from, int to) {
            check(from, to);
            ystart = from;
            yend = to;
            return this;
        }
        public LaunchOptions setZ(int from, int to) {
            check(from, to);
            zstart = from;
            zend = to;
            return this;
        }
        private static void check(int from, int to) { if (from < 0 || to <= from) throw new RSIllegalArgumentException("Invalid dimensions"); }
        public int getXStart() { return xstart; }
        public int getXEnd() { return xend; }
        public int getYStart() { return ystart; }
        public int getYEnd() { return yend; }
        public int getZStart() { return zstart; }
        public int getZEnd() { return zend; }
    }
}

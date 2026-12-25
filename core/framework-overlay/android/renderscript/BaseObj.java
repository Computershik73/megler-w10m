package android.renderscript;

/**
 * What every object of a RenderScript context is. RenderScript itself is plain Java here, over cells in native memory (Allocation)
 * and the loops of its intrinsics in C (megler.Rs): there is no driver, and a script of an app's own, which a phone's compiler
 * makes machine code of (ScriptC), is not run.
 */
public class BaseObj {
    RenderScript mRS;
    private String mName;
    private boolean mDestroyed;
    BaseObj(RenderScript rs) { rs.validate(); mRS = rs; }
    protected BaseObj() {}
    void checkValid() {
        if (mDestroyed) throw new RSInvalidStateException("using a destroyed object.");
    }
    public void setName(String name) {
        if (name == null) throw new RSIllegalArgumentException("setName requires a string of non-zero length.");
        if (name.length() < 1) throw new RSIllegalArgumentException("setName does not accept a zero length string.");
        if (mName != null) throw new RSIllegalArgumentException("setName object already has a name.");
        mName = name;
    }
    public String getName() { return mName; }
    protected void finalize() throws Throwable { super.finalize(); }
    public void destroy() {
        if (mDestroyed) throw new RSInvalidStateException("Object already destroyed.");
        mDestroyed = true;
    }
}

package android.renderscript;

/** One of Android's own scripts (its loops: megler.Rs). */
public abstract class ScriptIntrinsic extends Script {
    protected ScriptIntrinsic() { super(); }
    ScriptIntrinsic(RenderScript rs) { super(rs); }

    static boolean floats(Element e) { return e.mType == Element.DataType.FLOAT_32; }
    static void of(Element e, String wrong, Element... ones) {
        for (Element one : ones) if (e.isCompatible(one)) return;
        throw new RSIllegalArgumentException(wrong);
    }
}

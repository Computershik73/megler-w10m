package android.graphics;

/** The outer effect of what the inner one made. */
public class ComposePathEffect extends PathEffect {
    private final PathEffect mOuter, mInner;
    public ComposePathEffect(PathEffect outerpe, PathEffect innerpe) { mOuter = outerpe; mInner = innerpe; }

    @Override boolean meglerMake(Path src, Path dst, How how) {
        Path inner = new Path();
        inner.setFillType(src.getFillType());
        boolean made = mInner != null && mInner.meglerMake(src, inner, how);
        if (mOuter != null && mOuter.meglerMake(made ? inner : src, dst, how)) return true;
        if (made) dst.addPath(inner);
        return made;
    }
}

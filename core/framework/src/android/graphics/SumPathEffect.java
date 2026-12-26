package android.graphics;

/** What the first effect makes of a path and what the second one makes of it, both. */
public class SumPathEffect extends PathEffect {
    private final PathEffect mFirst, mSecond;
    public SumPathEffect(PathEffect first, PathEffect second) { mFirst = first; mSecond = second; }

    @Override boolean meglerMake(Path src, Path dst, How how) {
        boolean one = mFirst != null && mFirst.meglerMake(src, dst, how), two = mSecond != null && mSecond.meglerMake(src, dst, how);
        return one || two;
    }
}

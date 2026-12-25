package android.graphics;

/**
 * What a paint makes of a path before it is filled or stroked: dashes of a line, a polygon with round corners. Canvas draws what the
 * effect made (Canvas.meglerEffect), and Paint.getFillPath gives it; the subclasses make theirs as Skia's effects of the same names do.
 * They kept nothing of what they were made with and did nothing: every dashed line, a chart's grid and a coupon's edge among them, was a
 * whole one.
 */
public class PathEffect {
    /** How the path is to be drawn, which an effect goes by and may change (a path of stamps is filled). */
    static final class How {
        Paint.Style style;
        final Paint.Cap cap;
        /** Where drawing can be seen at all, in the path's coordinates (left, top, right, bottom), or null: dashes of a line without end. */
        float[] seen;
        How(Paint p) { style = p.getStyle(); cap = p.getStrokeCap(); }
    }

    /** The path this effect makes of src, added to dst; false where it leaves src as it is. */
    boolean meglerMake(Path src, Path dst, How how) { return false; }
}

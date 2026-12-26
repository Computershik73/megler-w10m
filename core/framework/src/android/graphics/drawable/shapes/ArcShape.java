package android.graphics.drawable.shapes;
import android.graphics.*;
public class ArcShape extends RectShape {
    private final float a, s;
    public ArcShape(float start, float sweep) { a = start; s = sweep; }
    @Override public void draw(Canvas c, Paint p) { c.drawArc(rect(), a, s, true, p); }
    /* Megler: as Android's, none: an arc is not convex (RectShape's rectangle would be wrong). */
    @Override public void getOutline(Outline outline) {}
    @Override public ArcShape clone() throws CloneNotSupportedException { return (ArcShape) super.clone(); }
    public final float getStartAngle() { return a; }
    public final float getSweepAngle() { return s; }
}

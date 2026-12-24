package android.graphics;
/** One colour, put over what is drawn by a Porter-Duff mode: what a tint is. Two of the same colour and mode are equal, as Android's. */
public class PorterDuffColorFilter extends ColorFilter {
    public PorterDuffColorFilter(int c, PorterDuff.Mode m) { color = c; mode = m.nativeInt; }
    public int getColor() { return color; }
    public PorterDuff.Mode getMode() { return PorterDuff.intToMode(mode); }
    /* Android 9's hidden two, for the platform's own apps: a paint has the filter as it was when it was given it (ColorFilter). */
    public void setColor(int c) { color = c; }
    public void setMode(PorterDuff.Mode m) {
        if (m == null) throw new IllegalArgumentException("mode must be non-null");
        mode = m.nativeInt;
    }
    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PorterDuffColorFilter f = (PorterDuffColorFilter) o;
        return color == f.color && mode == f.mode;
    }
    @Override public int hashCode() { return 31 * getMode().hashCode() + color; }
}

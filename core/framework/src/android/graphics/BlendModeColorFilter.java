package android.graphics;
public class BlendModeColorFilter extends ColorFilter {
    /* The mode it was made with, given back as Android's (it answered null: Compose's asComposeColorFilter reads it). */
    private final BlendMode mBlendMode;
    public BlendModeColorFilter(int c, BlendMode m) { color = c; mode = m.n; mBlendMode = m; }
    public int getColor() { return color; }
    public BlendMode getMode() { return mBlendMode; }
    /* Two of one mode are equal whatever their colours are, as Android 14's (its equals forgets the colour, its hash does not). */
    @Override public boolean equals(Object o) {
        return this == o || (o != null && getClass() == o.getClass() && ((BlendModeColorFilter) o).mBlendMode == mBlendMode);
    }
    @Override public int hashCode() { return 31 * mBlendMode.hashCode() + color; }
}

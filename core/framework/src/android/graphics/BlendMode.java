package android.graphics;
public enum BlendMode {
    CLEAR(0), SRC(1), DST(2), SRC_OVER(3), DST_OVER(4), SRC_IN(5), DST_IN(6), SRC_OUT(7), DST_OUT(8), SRC_ATOP(9), DST_ATOP(10), XOR(11), PLUS(12),
    MODULATE(13), SCREEN(14), OVERLAY(15), DARKEN(16), LIGHTEN(17), COLOR_DODGE(19), COLOR_BURN(20), HARD_LIGHT(21), SOFT_LIGHT(22),
    DIFFERENCE(23), EXCLUSION(24), MULTIPLY(18), HUE(25), SATURATION(26), COLOR(27), LUMINOSITY(28);
    // (The numbers are megler.h's MEGLER_GFX_BLEND_*: a shell that does not draw those past 18 is given SRC_OVER for them by
    // the core, megler_gfx_host.blend_max. They were all 3 here: VK's frosted text field, white under two of them, was a
    // dark grey slab.)
    final int n;
    /* What a paint keeps of the mode: Paint.getXfermode after setBlendMode, as Android's. */
    private final PorterDuffXfermode mXfermode;
    BlendMode(int n) { this.n = n; mXfermode = new PorterDuffXfermode(n); }

    public PorterDuffXfermode getXfermode() { return mXfermode; }
    private static final BlendMode[] BLEND_MODES = values();
    /** The mode of a number (an Xfermode's), null where there is none. PorterDuff's MULTIPLY is MODULATE, its ADD is PLUS. */
    public static BlendMode fromValue(int value) {
        for (BlendMode m : BLEND_MODES) if (m.n == value) return m;
        return null;
    }
    public static int toValue(BlendMode mode) { return mode.n; }
    /** The Porter-Duff mode that draws as this one does, null where PorterDuff has none (COLOR_DODGE and all after it, MULTIPLY too). */
    public static PorterDuff.Mode blendModeToPorterDuffMode(BlendMode mode) {
        if (mode == null) return null;
        for (PorterDuff.Mode m : PorterDuff.MODES) if (m.nativeInt == mode.n) return m;
        return null;
    }
}

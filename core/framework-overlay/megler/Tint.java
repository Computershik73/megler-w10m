package megler;

import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.BlendMode;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;

/**
 * The tint a view was given for one of its drawables -- its background, its picture, its check mark: its colours, its mode, and which of the two
 * it was given at all, as Android's views keep them. A null given is given: it takes the colours away again, or puts the mode back to
 * SRC_IN. (Every view here took a null for "no tint was asked for" and left the drawable as it was: a list's row used again, whose icon has a
 * colour in one item and none in the next -- ImageViewCompat.setImageTintList(icon, null) -- kept the colour.)
 */
public final class Tint {
    private ColorStateList mColours;
    private BlendMode mMode;
    private boolean mHasColours, mHasMode;

    public Tint colours(ColorStateList colours) { mColours = colours; mHasColours = true; return this; }
    public Tint mode(BlendMode mode) { mMode = mode; mHasMode = true; return this; }
    public Tint mode(PorterDuff.Mode mode) { return mode(blend(mode)); }

    /** The tint a view's XML gives: null where it names neither colours nor a mode (each at its attribute's place in a). */
    public static Tint of(TypedArray a, int colours, int mode) {
        Tint t = null;
        if (a.hasValue(mode)) t = new Tint().mode(Drawable.parseBlendMode(a.getInt(mode, -1), null));
        if (a.hasValue(colours)) t = (t != null ? t : new Tint()).colours(a.getColorStateList(colours));
        return t;
    }

    public static ColorStateList colours(Tint t) { return t == null ? null : t.mColours; }
    public static BlendMode mode(Tint t) { return t == null ? null : t.mMode; }
    public static PorterDuff.Mode porterDuff(Tint t) { return BlendMode.blendModeToPorterDuffMode(mode(t)); }
    public static BlendMode blend(PorterDuff.Mode mode) { return mode == null ? null : BlendMode.fromValue(mode.nativeInt); }

    /**
     * The drawable tinted, and in the state given where it has states (the tint's colours may be what gives it some). The view keeps what is
     * returned in place of d: Android's drawables may be another after mutate().
     */
    public static Drawable apply(Tint t, Drawable d, int[] state) {
        if (t == null || d == null) return d;
        d = d.mutate();
        if (t.mHasColours) d.setTintList(t.mColours);
        if (t.mHasMode) d.setTintBlendMode(t.mMode);
        if (d.isStateful()) d.setState(state);
        return d;
    }
}

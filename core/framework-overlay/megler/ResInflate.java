// Overlay of core/framework/src/megler/ResInflate.java (tools/build-framework.sh).
// It differs in these places. The mask of a <ripple> is one of its layers, by its id, as the RippleDrawable of this overlay
// takes it, and its radius is read. And an <adaptive-icon> is an AdaptiveIconDrawable (its background, foreground and monochrome
// layers), where it was a LayerDrawable of its layers: launchers ask an icon whether it is adaptive, and draw it masked.
// And an <inset>'s insets may be fractions of the drawable's bounds ("10%"), as Android 8 and later read them
// (InsetDrawable.getInset: the value's type first, then a fraction or a dimension); the original read every one with
// getDimensionPixelOffset, which throws for a fraction, and WhatsApp's adaptive icon, whose foreground is inset by 0.01%,
// ended the app where its Appearance screen showed it (android/graphics/drawable/InsetDrawable.java says more).
// And animators are read by android.animation.AnimatorInflater, and an easing curve by its own class.
// And a view animation's XML gives the animation what its attributes say and nothing else, as Android's Animation and
// AnimationSet read it: a <set> hands its animations only what it was given itself (AnimationSet), so its startOffset,
// fillBefore, fillAfter and repeatMode are set only where the XML has them -- and its duration: the original gave every
// animation of a <set> the longest one's duration, start offset included, whether the set had a duration or not.
// And an <animated-rotate> is Android's AnimatedRotateDrawable (android/graphics/drawable/AnimatedRotateDrawable.java says
// what it does), where the original knew no such element and made it a transparent ColorDrawable: an app that casts it to
// Animatable to start it, as Apple Music does its download icon's, ended with a ClassCastException.
// And a <drawable class="..."> is inflated by the class's own inflate, with the element's attributes, as Android's
// DrawableInflater makes it; the original made the class's object and skipped the element, so a custom drawable named so
// never saw its attributes (one named by its tag was inflated already), and one without the attribute was null.
// And the class such an element names is found as DrawableInflater finds it, with the Resources' class loader, and in
// the loaders of the app's isolated splits (drawableClass): the original looked with its own loader alone.
// And the tint of a <bitmap>, a <nine-patch> and a <shape> has the mode the XML names (tintMode).
// Everything else is the original's, unchanged.
//
// Why. Android's commonest ripple is one with nothing in it but a mask -- item_background_material, which is
// ?attr/selectableItemBackground and the selector of every ListView: <ripple><item android:id="@android:id/mask">...</item>
// </ripple>. The mask is not drawn; it says where the ripple may show, which for these is the view's own rectangle. The
// original's inflater left the mask layer out and never told the RippleDrawable it had one. With no mask and
// no layers the drawable took itself for an unbounded ripple (a borderless icon button's) and drew its highlight as a
// disc of half its longer side round its middle: for a pressed row of a list, a grey disc as wide as the screen over the
// rows above and below it.
package megler;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.animation.*;
import java.util.ArrayList;
import org.xmlpull.v1.XmlPullParser;

/** Resources' XML files made into objects: drawables, colour selectors, view animations, interpolators, font families. */
public final class ResInflate {
    private ResInflate() {}

    private static void toStart(XmlPullParser p) throws Exception {
        int t;
        while ((t = p.next()) != XmlPullParser.START_TAG && t != XmlPullParser.END_DOCUMENT) {}
        if (t != XmlPullParser.START_TAG) throw new org.xmlpull.v1.XmlPullParserException("No start tag found");
    }
    private static TypedArray attrs(Resources r, Resources.Theme t, AttributeSet set, int[] a) {
        return t != null ? t.obtainStyledAttributes(set, a, 0, 0) : r.obtainAttributes(set, a);
    }
    private static AttributeSet as(XmlPullParser p) { return android.util.Xml.asAttributeSet(p); }

    // =============================================================== colours
    /*
     * A colour's item: the colour, its alpha and, since Android 12, the lightness it is given (android:lStar, which Android 9's own resources have not). Material 3's surfaces under dynamic
     * colours are such: a tone of the system's neutral colour, "system_neutral2_600 of lStar 94"; each was that middle grey itself up to 0.1.0.1046.
     */
    private static final int[] COLOR_ITEM = { android.R.attr.color, android.R.attr.alpha, 0x01010647 };
    public static ColorStateList colorStateList(Resources r, XmlPullParser p, Resources.Theme theme) {
        try {
            toStart(p);
            String root = p.getName();
            if ("gradient".equals(root)) {
                TypedArray a = attrs(r, theme, as(p), S.GradientDrawableGradient);
                int c = a.getColor(S.GradientDrawableGradient_startColor, 0);
                a.recycle();
                return ColorStateList.valueOf(c);
            }
            if (!"selector".equals(root)) throw new org.xmlpull.v1.XmlPullParserException(p.getPositionDescription() + ": invalid color state list tag " + root);
            ArrayList<int[]> states = new ArrayList<>();
            ArrayList<Integer> colors = new ArrayList<>();
            int depth = p.getDepth() + 1, t;
            while ((t = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || t != XmlPullParser.END_TAG)) {
                if (t != XmlPullParser.START_TAG || p.getDepth() > depth || !"item".equals(p.getName())) continue;
                AttributeSet set = as(p);
                TypedArray a = attrs(r, theme, set, COLOR_ITEM);
                int color = a.getColor(0, Color.MAGENTA);
                float alpha = a.getFloat(1, 1f);
                color = ColorStateList.meglerOfLStar(color, a.getFloat(2, -1f));
                a.recycle();
                if (alpha != 1f) color = (color & 0xFFFFFF) | (Math.round(Math.min(255, Math.max(0, (color >>> 24) * alpha))) << 24);
                states.add(stateSpec(set));
                colors.add(color);
            }
            int[][] s = states.toArray(new int[0][]);
            int[] c = new int[colors.size()];
            for (int i = 0; i < c.length; i++) c[i] = colors.get(i);
            return new ColorStateList(s, c);
        } catch (RuntimeException e) { throw e; } catch (Exception e) { throw new Resources.NotFoundException("color state list: " + e); }
    }
    /**
     * The states of an item, positive when true and negative when false: Android's state_* attributes, and any of the app's own, which may be
     * called something else ("cbr_stateApproved": left out, its item was that of no state, and always the one shown). One of the app's that
     * is no state, such as an alpha, is no true, and nothing has it.
     */
    public static int[] stateSpec(AttributeSet set) {
        int n = set.getAttributeCount(), k = 0;
        int[] s = new int[n];
        for (int i = 0; i < n; i++) {
            int id = set.getAttributeNameResource(i);
            if (id == 0) continue;
            String name = null;
            if (id == android.R.attr.drawable || id == android.R.attr.color || id == android.R.attr.alpha || id == android.R.attr.id || id == android.R.attr.duration
                || id == android.R.attr.left || id == android.R.attr.top || id == android.R.attr.right || id == android.R.attr.bottom || id == android.R.attr.gravity
                || id == android.R.attr.width || id == android.R.attr.height || id == android.R.attr.minLevel || id == android.R.attr.maxLevel) continue;
            try { name = set.getAttributeName(i); } catch (Exception e) {}
            if (id >>> 24 == 1 && name != null && !name.startsWith("state_")) continue;
            s[k++] = set.getAttributeBooleanValue(i, false) ? id : -id;
        }
        return java.util.Arrays.copyOf(s, k);
    }

    // =============================================================== images
    /**
     * A PNG, JPEG or WebP resource: a BitmapDrawable, or a NinePatchDrawable when the PNG has a compiled nine-patch chunk, whatever the file is called (an app's
     * packer may have given it another name than .9.png). It is scaled to the screen's density as it is read, a nine-patch's parts with it.
     * A GIF or WebP that moves: an AnimatedImageDrawable, which stands at its first frame till it is started, as since Android 9.
     */
    public static Drawable image(Resources r, byte[] data, String path, int density) {
        final AnimatedPicture moving = AnimatedPicture.of(data, false);
        if (moving != null)
            return new android.graphics.drawable.AnimatedImageDrawable(moving, moving.width, moving.height, density == 0 ? 160 : density == 0xffff ? 0 : density,
                r.getDisplayMetrics().densityDpi, null, null);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inTargetDensity = r.getDisplayMetrics().densityDpi;
        o.inDensity = density == 0 ? 160 : density == 0xffff ? o.inTargetDensity : density;
        Rect pad = new Rect();
        Bitmap b = BitmapFactory.meglerDecode(data, pad, o);
        // (No picture, as on Android, whose getDrawable gives null for one: some apps count on it.)
        if (b == null) { android.util.Log.w("Resources", "the picture " + path + " cannot be decoded: none"); return null; }
        return Drawable.meglerOf(r, b, pad, path);
    }

    // =============================================================== drawables
    public static Drawable drawable(Resources r, XmlPullParser p, Resources.Theme t) {
        try {
            toStart(p);
            return element(r, p, t);
        } catch (RuntimeException e) { throw e; } catch (Exception e) { Resources.NotFoundException n = new Resources.NotFoundException(p.getPositionDescription() + ": " + e); n.initCause(e); throw n; }
    }
    /** The drawable of the element the parser is already on, as Drawable.createFromXmlInner gives it (the inflater of a
     *  drawable that holds others, AndroidX's AnimatedStateListDrawableCompat and Material's, call it for each child). */
    public static Drawable inner(Resources r, XmlPullParser p, Resources.Theme t) {
        try {
            return element(r, p, t);
        } catch (RuntimeException e) { throw e; } catch (Exception e) { Resources.NotFoundException n = new Resources.NotFoundException(p.getPositionDescription() + ": " + e); n.initCause(e); throw n; }
    }
    /** The drawable of the element the parser is on (consumes it). */
    static Drawable element(Resources r, XmlPullParser p, Resources.Theme t) throws Exception {
        String name = p.getName();
        AttributeSet set = as(p);
        switch (name) {
        case "selector": return read(new StateListDrawable(), r, p, t, set);
        case "animated-selector": return read(new AnimatedStateListDrawable(), r, p, t, set);
        case "shape": return shape(r, p, t, set);
        case "layer-list": return layers(r, p, t, set, null);
        case "ripple": {
            TypedArray a = attrs(r, t, set, S.RippleDrawable);
            ColorStateList c = a.getColorStateList(S.RippleDrawable_color);
            int radius = a.getDimensionPixelSize(S.RippleDrawable_radius, RippleDrawable.RADIUS_AUTO);
            a.recycle();
            RippleDrawable rd = new RippleDrawable(c != null ? c : ColorStateList.valueOf(0x1F000000), null, null);
            rd.setRadius(radius);
            layers(r, p, t, set, rd);
            return rd;
        }
        case "bitmap": {
            TypedArray a = attrs(r, t, set, S.BitmapDrawable);
            Drawable src = a.getDrawable(S.BitmapDrawable_src);
            Tint tint = Tint.of(a, S.BitmapDrawable_tint, S.BitmapDrawable_tintMode);
            Drawable made = src;
            if (src instanceof BitmapDrawable) {
                BitmapDrawable d = new BitmapDrawable(r, ((BitmapDrawable) src).getBitmap());
                made = d;
                if (a.hasValue(S.BitmapDrawable_mipMap)) d.setMipMap(a.getBoolean(S.BitmapDrawable_mipMap, false));
                d.setAutoMirrored(a.getBoolean(S.BitmapDrawable_autoMirrored, false));
                d.meglerBaseAlpha(a.getFloat(S.BitmapDrawable_alpha, 1));
                d.setAntiAlias(a.getBoolean(S.BitmapDrawable_antialias, d.hasAntiAlias()));
                d.setFilterBitmap(a.getBoolean(S.BitmapDrawable_filter, d.isFilterBitmap()));
                d.setDither(a.getBoolean(S.BitmapDrawable_dither, d.getPaint().isDither()));
                d.setGravity(a.getInt(S.BitmapDrawable_gravity, android.view.Gravity.FILL));
                /* (tileMode for both ways, then one for each; "disabled" is -1.) */
                int both = a.getInt(S.BitmapDrawable_tileMode, -2), x = a.getInt(S.BitmapDrawable_tileModeX, both), y = a.getInt(S.BitmapDrawable_tileModeY, both);
                d.setTileModeXY(tile(x), tile(y));
            }
            a.recycle();
            skip(p);
            return made == null ? null : Tint.apply(tint, made, made.getState());
        }
        case "nine-patch": {
            TypedArray a = attrs(r, t, set, S.NinePatchDrawable);
            Drawable src = a.getDrawable(S.NinePatchDrawable_src);
            Tint tint = Tint.of(a, S.NinePatchDrawable_tint, S.NinePatchDrawable_tintMode);
            if (src instanceof NinePatchDrawable) {
                NinePatchDrawable d = (NinePatchDrawable) src.mutate();
                src = d;
                d.setDither(a.getBoolean(S.NinePatchDrawable_dither, false));
                d.setAutoMirrored(a.getBoolean(S.NinePatchDrawable_autoMirrored, false));
                d.meglerBaseAlpha(a.getFloat(S.NinePatchDrawable_alpha, 1));
            }
            a.recycle();
            skip(p);
            return src == null ? null : Tint.apply(tint, src, src.getState());
        }
        case "inset": {
            TypedArray a = attrs(r, t, set, S.InsetDrawable);
            Drawable d = a.getDrawable(S.InsetDrawable_drawable);
            // Megler: each inset a fraction of the bounds or pixels, as Android's InsetDrawable reads them (see the top of the file)
            float[] fractions = new float[4];
            int[] pixels = new int[4];
            inset(a, S.InsetDrawable_inset, fractions, pixels, -1);
            inset(a, S.InsetDrawable_insetLeft, fractions, pixels, 0);
            inset(a, S.InsetDrawable_insetTop, fractions, pixels, 1);
            inset(a, S.InsetDrawable_insetRight, fractions, pixels, 2);
            inset(a, S.InsetDrawable_insetBottom, fractions, pixels, 3);
            a.recycle();
            if (d == null) d = child(r, p, t); else skip(p);
            return InsetDrawable.meglerInsets(d, fractions, pixels);
        }
        case "clip": {
            TypedArray a = attrs(r, t, set, S.ClipDrawable);
            Drawable d = a.getDrawable(S.ClipDrawable_drawable);
            int g = a.getInt(S.ClipDrawable_gravity, android.view.Gravity.LEFT), o = a.getInt(S.ClipDrawable_clipOrientation, ClipDrawable.HORIZONTAL);
            a.recycle();
            if (d == null) d = child(r, p, t); else skip(p);
            return new ClipDrawable(d, g, o);
        }
        case "scale": {
            TypedArray a = attrs(r, t, set, S.ScaleDrawable);
            Drawable d = a.getDrawable(S.ScaleDrawable_drawable);
            float sw = pct(a.getString(S.ScaleDrawable_scaleWidth)), sh = pct(a.getString(S.ScaleDrawable_scaleHeight));
            int g = a.getInt(S.ScaleDrawable_scaleGravity, android.view.Gravity.LEFT);
            a.recycle();
            if (d == null) d = child(r, p, t); else skip(p);
            return new ScaleDrawable(d, g, sw, sh);
        }
        case "rotate": {
            TypedArray a = attrs(r, t, set, S.RotateDrawable);
            Drawable d = a.getDrawable(S.RotateDrawable_drawable);
            RotateDrawable rd = new RotateDrawable();
            rd.setFromDegrees(a.getFloat(S.RotateDrawable_fromDegrees, 0)); rd.setToDegrees(a.getFloat(S.RotateDrawable_toDegrees, 360));
            /* (A part of it as "50%", or pixels.) */
            TypedValue x = a.peekValue(S.RotateDrawable_pivotX), y = a.peekValue(S.RotateDrawable_pivotY);
            if (x != null) { rd.setPivotXRelative(x.type == TypedValue.TYPE_FRACTION); rd.setPivotX(x.type == TypedValue.TYPE_FRACTION ? x.getFraction(1, 1) : x.getFloat()); }
            if (y != null) { rd.setPivotYRelative(y.type == TypedValue.TYPE_FRACTION); rd.setPivotY(y.type == TypedValue.TYPE_FRACTION ? y.getFraction(1, 1) : y.getFloat()); }
            a.recycle();
            if (d == null) d = child(r, p, t); else skip(p);
            rd.setDrawable(d);
            return rd;
        }
        case "animated-rotate": {
            // Megler: Android's AnimatedRotateDrawable (see the top of the file); frameDuration and framesCount are the
            // platform's private attributes, the array's last two.
            TypedArray a = attrs(r, t, set, android.R.styleable.AnimatedRotateDrawable);
            Drawable d = a.getDrawable(android.R.styleable.AnimatedRotateDrawable_drawable);
            AnimatedRotateDrawable ard = new AnimatedRotateDrawable();
            TypedValue px = a.peekValue(android.R.styleable.AnimatedRotateDrawable_pivotX), py = a.peekValue(android.R.styleable.AnimatedRotateDrawable_pivotY);
            boolean xRel = px != null && px.type == TypedValue.TYPE_FRACTION, yRel = py != null && py.type == TypedValue.TYPE_FRACTION;
            ard.meglerSetPivot(xRel, px == null ? 0 : xRel ? px.getFraction(1f, 1f) : px.getFloat(), yRel, py == null ? 0 : yRel ? py.getFraction(1f, 1f) : py.getFloat());
            ard.setFramesCount(a.getInt(ANIMATED_ROTATE_FRAMES_COUNT, 12));
            ard.setFramesDuration(a.getInt(ANIMATED_ROTATE_FRAME_DURATION, 150));
            boolean visible = a.getBoolean(android.R.styleable.AnimatedRotateDrawable_visible, true);
            a.recycle();
            if (d == null) d = child(r, p, t); else skip(p);
            ard.setDrawable(d);
            if (!visible) ard.setVisible(false, false);
            return ard;
        }
        case "com.android.internal.graphics.drawable.AnimationScaleListDrawable": {
            /* The framework's own (progress_medium_material, the Material ProgressBar's spinner): a static item and an animated one,
               Android drawing the animated one unless animations are off. There is no such class here: the animated item itself,
               else the last. Without it every Material ProgressBar's drawable threw (ClassNotFoundException) and none spun. */
            Drawable chosen = null;
            int depth = p.getDepth() + 1, tt;
            while ((tt = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || tt != XmlPullParser.END_TAG)) {
                if (tt != XmlPullParser.START_TAG || p.getDepth() > depth || !"item".equals(p.getName())) continue;
                TypedArray a = attrs(r, t, as(p), S.LevelListDrawableItem);
                Drawable d = a.getDrawable(S.LevelListDrawableItem_drawable);
                a.recycle();
                if (d == null) d = child(r, p, t);
                if (d != null && (chosen == null || !(chosen instanceof android.graphics.drawable.Animatable))) chosen = d;
            }
            return chosen != null ? chosen : new ColorDrawable(0);
        }
        case "level-list": return read(new LevelListDrawable(), r, p, t, set);
        case "transition": {
            LayerDrawable tmp = layers(r, p, t, set, null);
            Drawable[] ds = new Drawable[tmp.getNumberOfLayers()];
            for (int i = 0; i < ds.length; i++) ds[i] = tmp.getDrawable(i);
            return new TransitionDrawable(ds);
        }
        case "animation-list": return read(new AnimationDrawable(), r, p, t, set);
        case "color": {
            TypedArray a = attrs(r, t, set, S.ColorDrawable);
            int c = a.getColor(S.ColorDrawable_color, 0);
            a.recycle();
            skip(p);
            return new ColorDrawable(c);
        }
        case "vector": return VectorDrawable.meglerInflate(r, p, t, set);
        case "animated-vector": return read(new AnimatedVectorDrawable(), r, p, t, set);
        case "animated-image": return read(new android.graphics.drawable.AnimatedImageDrawable(), r, p, t, set);
        case "adaptive-icon": case "maskable-icon": {
            Drawable background = null, foreground = null, monochrome = null;
            int depth = p.getDepth() + 1, tt;
            while ((tt = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || tt != XmlPullParser.END_TAG)) {
                if (tt != XmlPullParser.START_TAG || p.getDepth() > depth) continue;
                String layer = p.getName();
                TypedArray a = attrs(r, t, as(p), S.AdaptiveIconDrawableLayer);
                Drawable d = a.getDrawable(S.AdaptiveIconDrawableLayer_drawable);
                a.recycle();
                if (d == null) d = child(r, p, t);
                if ("background".equals(layer)) background = d;
                else if ("foreground".equals(layer)) foreground = d;
                else if ("monochrome".equals(layer)) monochrome = d;
            }
            return new AdaptiveIconDrawable(background, foreground, monochrome);
        }
        case "drawable": {
            // Megler: <drawable class="...">, the class's drawable inflated by its own inflate, as Android's DrawableInflater
            // makes it (see the top of the file)
            String cls = set.getAttributeValue(null, "class");
            if (cls == null) throw new android.view.InflateException("<drawable> tag must specify class attribute");
            return read((Drawable) drawableClass(r, cls).newInstance(), r, p, t, set);
        }
        default:
            if (name.indexOf('.') > 0) return read((Drawable) drawableClass(r, name).newInstance(), r, p, t, set);
            android.util.Log.w("Megler", "unknown drawable tag " + name + " " + p.getPositionDescription());
            skip(p);
            return new ColorDrawable(0);
        }
    }
    /*
     * The class a drawable's element names (<drawable class="..."> or its tag), as Android's DrawableInflater finds it with the
     * class loader of the Resources: the app's, then the Resources' own loader (an app's Resources subclass may give one),
     * then the loaders of the app's isolated splits, one of whose resources it may be (megler.Splits.findClass; Chrome's
     * split "chrome", report #252).
     */
    private static Class<?> drawableClass(Resources r, String name) throws ClassNotFoundException {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            ClassLoader own = r != null ? r.getClassLoader() : null;
            if (own != null && own != ResInflate.class.getClassLoader()) {
                try {
                    return Class.forName(name, true, own);
                } catch (ClassNotFoundException ignored) {
                    // (and on to the splits)
                }
            }
            Class<?> c = Splits.findClass(name);
            if (c == null) throw e;
            return c;
        }
    }
    /** The private attributes frameDuration and framesCount in android.R.styleable.AnimatedRotateDrawable (android.R, by tools/compat/styleables.py). */
    private static final int ANIMATED_ROTATE_FRAME_DURATION = 4, ANIMATED_ROTATE_FRAMES_COUNT = 5;
    private static float pct(String s) { if (s == null) return -1; s = s.trim(); try { return s.endsWith("%") ? Float.parseFloat(s.substring(0, s.length() - 1)) / 100f : Float.parseFloat(s); } catch (NumberFormatException e) { return -1; } }
    /**
     * Megler: an <inset>'s inset at index i into side (0 left, 1 top, 2 right, 3 bottom; -1 all four), as Android's
     * InsetDrawable.getInset reads it: a fraction of the bounds ("10%"), or pixels -- where none of 0 pixels keeps what the
     * side had, as there.
     */
    private static void inset(TypedArray a, int i, float[] fractions, int[] pixels, int side) {
        if (!a.hasValue(i)) return;
        TypedValue v = a.peekValue(i);
        float f = 0;
        int px = 0;
        if (v != null && v.type == TypedValue.TYPE_FRACTION) {
            f = v.getFraction(1f, 1f);
            if (f >= 1f) throw new IllegalStateException("Fraction cannot be larger than 1");
        } else {
            px = a.getDimensionPixelOffset(i, 0);
            if (px == 0) return;
        }
        for (int s = side < 0 ? 0 : side; s <= (side < 0 ? 3 : side); s++) {
            fractions[s] = f;
            pixels[s] = px;
        }
    }
    private static float fraction(TypedArray a, int i, float def) {
        TypedValue v = a.peekValue(i);
        if (v == null) return def;
        if (v.type == TypedValue.TYPE_FRACTION) return v.getFraction(1, 1);
        if (v.type == TypedValue.TYPE_FLOAT) return v.getFloat();
        return def;
    }
    private static Shader.TileMode tile(int mode) { return mode == 0 ? Shader.TileMode.CLAMP : mode == 1 ? Shader.TileMode.REPEAT : mode == 2 ? Shader.TileMode.MIRROR : null; }
    /** Skip to the end of the current element. */
    static void skip(XmlPullParser p) throws Exception {
        int depth = p.getDepth(), t;
        while ((t = p.next()) != XmlPullParser.END_DOCUMENT && !(t == XmlPullParser.END_TAG && p.getDepth() == depth)) {}
    }
    /* A drawable that reads its element itself. */
    private static Drawable read(Drawable d, Resources r, XmlPullParser p, Resources.Theme t, AttributeSet set) throws Exception {
        d.inflate(r, p, set, t);
        return d;
    }
    /** What an <item> of a list of drawables shows: the drawable its attribute gave, else its element's; nothing where it has neither (Android throws). */
    public static Drawable item(Resources r, XmlPullParser p, Resources.Theme t, Drawable given) {
        if (given != null) return given;
        try {
            Drawable d = child(r, p, t);
            return d != null ? d : new ColorDrawable(0);
        } catch (RuntimeException e) { throw e; } catch (Exception e) { Resources.NotFoundException n = new Resources.NotFoundException(p.getPositionDescription() + ": " + e); n.initCause(e); throw n; }
    }
    /** The first child element's drawable, then the rest of this element skipped. */
    static Drawable child(Resources r, XmlPullParser p, Resources.Theme t) throws Exception {
        int depth = p.getDepth(), tt;
        Drawable d = null;
        while ((tt = p.next()) != XmlPullParser.END_DOCUMENT && !(tt == XmlPullParser.END_TAG && p.getDepth() == depth)) {
            if (tt == XmlPullParser.START_TAG && d == null) { d = element(r, p, t); }
        }
        return d;
    }

    private static LayerDrawable layers(Resources r, XmlPullParser p, Resources.Theme t, AttributeSet set, LayerDrawable into) throws Exception {
        LayerDrawable ld = into != null ? into : new LayerDrawable(new Drawable[0]);
        /* (A ripple's layers are stacked unless it says otherwise.) */
        if (ld instanceof android.graphics.drawable.RippleDrawable) ld.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
        TypedArray own = attrs(r, t, set, LAYERS);
        int padS = own.getDimensionPixelOffset(5, -1), padE = own.getDimensionPixelOffset(6, -1), padT = own.getDimensionPixelOffset(1, -1), padB = own.getDimensionPixelOffset(3, -1);
        if (padS >= 0 || padE >= 0) ld.setPaddingRelative(padS, padT, padE, padB);
        else ld.setPadding(own.getDimensionPixelOffset(0, -1), padT, own.getDimensionPixelOffset(2, -1), padB);
        ld.setOpacity(own.getInt(4, android.graphics.PixelFormat.UNKNOWN));
        ld.setPaddingMode(own.getInt(8, ld.getPaddingMode()));
        boolean mirrored = own.getBoolean(7, false);
        own.recycle();
        int depth = p.getDepth() + 1, tt;
        while ((tt = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || tt != XmlPullParser.END_TAG)) {
            if (tt != XmlPullParser.START_TAG || p.getDepth() > depth || !"item".equals(p.getName())) continue;
            TypedArray a = attrs(r, t, as(p), S.LayerDrawableItem);
            int id = a.getResourceId(S.LayerDrawableItem_id, -1);
            int l = a.getDimensionPixelOffset(S.LayerDrawableItem_left, 0), tp = a.getDimensionPixelOffset(S.LayerDrawableItem_top, 0);
            int rt = a.getDimensionPixelOffset(S.LayerDrawableItem_right, 0), b = a.getDimensionPixelOffset(S.LayerDrawableItem_bottom, 0);
            int s = a.getDimensionPixelOffset(S.LayerDrawableItem_start, Integer.MIN_VALUE), e = a.getDimensionPixelOffset(S.LayerDrawableItem_end, Integer.MIN_VALUE);
            int w = a.getDimensionPixelSize(S.LayerDrawableItem_width, -1), h = a.getDimensionPixelSize(S.LayerDrawableItem_height, -1);
            int g = a.getInt(S.LayerDrawableItem_gravity, 0);
            Drawable d = a.getDrawable(S.LayerDrawableItem_drawable);
            a.recycle();
            if (d == null) d = child(r, p, t);
            if (d == null) continue;
            int i = ld.addLayer(d);
            ld.setLayerInset(i, l, tp, rt, b);
            if (s != Integer.MIN_VALUE) ld.setLayerInsetStart(i, s);
            if (e != Integer.MIN_VALUE) ld.setLayerInsetEnd(i, e);
            if (w >= 0 || h >= 0) ld.setLayerSize(i, w, h);
            if (g != 0) ld.setLayerGravity(i, g);
            ld.setId(i, id);
        }
        if (mirrored) ld.setAutoMirrored(true);
        return ld;
    }
    private static final int[] LAYERS = { android.R.attr.paddingLeft, android.R.attr.paddingTop, android.R.attr.paddingRight, android.R.attr.paddingBottom, android.R.attr.opacity,
        android.R.attr.paddingStart, android.R.attr.paddingEnd, android.R.attr.autoMirrored, android.R.attr.paddingMode };

    private static Drawable shape(Resources r, XmlPullParser p, Resources.Theme t, AttributeSet set) throws Exception {
        GradientDrawable g = new GradientDrawable();
        TypedArray a = attrs(r, t, set, S.GradientDrawable);
        g.setShape(a.getInt(S.GradientDrawable_shape, GradientDrawable.RECTANGLE));
        if (a.hasValue(S.GradientDrawable_innerRadius)) g.setInnerRadius(a.getDimensionPixelSize(S.GradientDrawable_innerRadius, -1));
        g.setInnerRadiusRatio(a.getFloat(S.GradientDrawable_innerRadiusRatio, 3));
        if (a.hasValue(S.GradientDrawable_thickness)) g.setThickness(a.getDimensionPixelSize(S.GradientDrawable_thickness, -1));
        g.setThicknessRatio(a.getFloat(S.GradientDrawable_thicknessRatio, 9));
        Tint tint = Tint.of(a, S.GradientDrawable_tint, S.GradientDrawable_tintMode);
        a.recycle();
        int depth = p.getDepth() + 1, tt;
        while ((tt = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || tt != XmlPullParser.END_TAG)) {
            if (tt != XmlPullParser.START_TAG || p.getDepth() > depth) continue;
            AttributeSet cs = as(p);
            switch (p.getName()) {
            case "solid": { TypedArray b = attrs(r, t, cs, S.GradientDrawableSolid); ColorStateList c = b.getColorStateList(S.GradientDrawableSolid_color); b.recycle(); if (c != null) g.setColor(c); break; }
            case "stroke": {
                TypedArray b = attrs(r, t, cs, S.GradientDrawableStroke);
                int w = b.getDimensionPixelSize(S.GradientDrawableStroke_width, 0);
                ColorStateList c = b.getColorStateList(S.GradientDrawableStroke_color);
                float dw = b.getDimension(S.GradientDrawableStroke_dashWidth, 0), dg = b.getDimension(S.GradientDrawableStroke_dashGap, 0);
                b.recycle();
                g.setStroke(w, c != null ? c : ColorStateList.valueOf(0), dw, dg);
                break;
            }
            case "corners": {
                TypedArray b = attrs(r, t, cs, S.GradientDrawableCorners);
                int rad = b.getDimensionPixelSize(S.GradientDrawableCorners_radius, 0);
                g.setCornerRadius(rad);
                int tl = b.getDimensionPixelSize(S.GradientDrawableCorners_topLeftRadius, rad), tr = b.getDimensionPixelSize(S.GradientDrawableCorners_topRightRadius, rad);
                int bl = b.getDimensionPixelSize(S.GradientDrawableCorners_bottomLeftRadius, rad), br = b.getDimensionPixelSize(S.GradientDrawableCorners_bottomRightRadius, rad);
                b.recycle();
                if (tl != rad || tr != rad || bl != rad || br != rad) g.setCornerRadii(new float[] { tl, tl, tr, tr, br, br, bl, bl });
                break;
            }
            case "gradient": {
                TypedArray b = attrs(r, t, cs, S.GradientDrawableGradient);
                int sc = b.getColor(S.GradientDrawableGradient_startColor, 0), ec = b.getColor(S.GradientDrawableGradient_endColor, 0);
                boolean hasCenter = b.hasValue(S.GradientDrawableGradient_centerColor);
                int cc = b.getColor(S.GradientDrawableGradient_centerColor, 0);
                int type = b.getInt(S.GradientDrawableGradient_type, GradientDrawable.LINEAR_GRADIENT);
                float angle = b.getFloat(S.GradientDrawableGradient_angle, 0);
                g.setGradientCenter(fraction(b, S.GradientDrawableGradient_centerX, 0.5f), fraction(b, S.GradientDrawableGradient_centerY, 0.5f));
                TypedValue rv = b.peekValue(S.GradientDrawableGradient_gradientRadius);
                if (rv != null) g.setGradientRadius(rv.type == TypedValue.TYPE_FRACTION ? rv.getFraction(1, 1) : rv.type == TypedValue.TYPE_DIMENSION ? rv.getDimension(r.getDisplayMetrics()) : rv.getFloat());
                g.setUseLevel(b.getBoolean(S.GradientDrawableGradient_useLevel, false));
                b.recycle();
                int ang = ((int) angle % 360 + 360) % 360;
                GradientDrawable.Orientation o;
                switch (ang) { case 0: o = GradientDrawable.Orientation.LEFT_RIGHT; break; case 45: o = GradientDrawable.Orientation.BL_TR; break; case 90: o = GradientDrawable.Orientation.BOTTOM_TOP; break;
                case 135: o = GradientDrawable.Orientation.BR_TL; break; case 180: o = GradientDrawable.Orientation.RIGHT_LEFT; break; case 225: o = GradientDrawable.Orientation.TR_BL; break;
                case 270: o = GradientDrawable.Orientation.TOP_BOTTOM; break; default: o = GradientDrawable.Orientation.TL_BR; }
                g.setOrientation(o);
                g.setGradientType(type);
                g.setColors(hasCenter ? new int[] { sc, cc, ec } : new int[] { sc, ec });
                break;
            }
            case "size": {
                TypedArray b = attrs(r, t, cs, S.GradientDrawableSize);
                g.setSize(b.getDimensionPixelSize(S.GradientDrawableSize_width, -1), b.getDimensionPixelSize(S.GradientDrawableSize_height, -1));
                b.recycle();
                break;
            }
            case "padding": {
                TypedArray b = attrs(r, t, cs, S.GradientDrawablePadding);
                g.setPadding(b.getDimensionPixelOffset(S.GradientDrawablePadding_left, 0), b.getDimensionPixelOffset(S.GradientDrawablePadding_top, 0),
                             b.getDimensionPixelOffset(S.GradientDrawablePadding_right, 0), b.getDimensionPixelOffset(S.GradientDrawablePadding_bottom, 0));
                b.recycle();
                break;
            }
            }
        }
        return Tint.apply(tint, g, g.getState());
    }

    // =============================================================== view animations and interpolators
    public static Animation animation(Resources r, XmlPullParser p) {
        try { toStart(p); return anim(r, p, null); }
        catch (RuntimeException e) { throw e; } catch (Exception e) { throw new Resources.NotFoundException("animation: " + e); }
    }
    private static Animation anim(Resources r, XmlPullParser p, AnimationSet parent) throws Exception {
        String name = p.getName();
        AttributeSet set = as(p);
        Animation a;
        switch (name) {
        case "set": {
            TypedArray ta = r.obtainAttributes(set, S.AnimationSet);
            AnimationSet s = new AnimationSet(ta.getBoolean(S.AnimationSet_shareInterpolator, true));
            ta.recycle();
            a = s;
            common(r, set, a);
            int depth = p.getDepth() + 1, tt;
            while ((tt = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || tt != XmlPullParser.END_TAG)) {
                if (tt == XmlPullParser.START_TAG && p.getDepth() == depth) s.addAnimation(anim(r, p, s));
            }
            return s;
        }
        case "alpha": { TypedArray ta = r.obtainAttributes(set, S.AlphaAnimation); a = new AlphaAnimation(ta.getFloat(S.AlphaAnimation_fromAlpha, 1), ta.getFloat(S.AlphaAnimation_toAlpha, 1)); ta.recycle(); break; }
        case "scale": {
            TypedArray ta = r.obtainAttributes(set, S.ScaleAnimation);
            float[] px = pivot(ta.peekValue(S.ScaleAnimation_pivotX)), py = pivot(ta.peekValue(S.ScaleAnimation_pivotY));
            a = new ScaleAnimation(ta.getFloat(S.ScaleAnimation_fromXScale, 1), ta.getFloat(S.ScaleAnimation_toXScale, 1), ta.getFloat(S.ScaleAnimation_fromYScale, 1), ta.getFloat(S.ScaleAnimation_toYScale, 1),
                                   (int) px[0], px[1], (int) py[0], py[1]);
            ta.recycle(); break;
        }
        case "translate": {
            TypedArray ta = r.obtainAttributes(set, S.TranslateAnimation);
            float[] fx = pivot(ta.peekValue(S.TranslateAnimation_fromXDelta)), tx = pivot(ta.peekValue(S.TranslateAnimation_toXDelta));
            float[] fy = pivot(ta.peekValue(S.TranslateAnimation_fromYDelta)), ty = pivot(ta.peekValue(S.TranslateAnimation_toYDelta));
            a = new TranslateAnimation((int) fx[0], fx[1], (int) tx[0], tx[1], (int) fy[0], fy[1], (int) ty[0], ty[1]);
            ta.recycle(); break;
        }
        case "rotate": {
            TypedArray ta = r.obtainAttributes(set, S.RotateAnimation);
            float[] px = pivot(ta.peekValue(S.RotateAnimation_pivotX)), py = pivot(ta.peekValue(S.RotateAnimation_pivotY));
            a = new RotateAnimation(ta.getFloat(S.RotateAnimation_fromDegrees, 0), ta.getFloat(S.RotateAnimation_toDegrees, 0), (int) px[0], px[1], (int) py[0], py[1]);
            ta.recycle(); break;
        }
        default: skip(p); return new AlphaAnimation(1, 1);
        }
        common(r, set, a);
        skip(p);
        return a;
    }
    /** A pivot or delta: {type, value}, as Animation.Description: px absolute, % of self, %p of parent. */
    private static float[] pivot(TypedValue v) {
        if (v == null) return new float[] { Animation.ABSOLUTE, 0 };
        if (v.type == TypedValue.TYPE_FRACTION) return new float[] { (v.data & TypedValue.COMPLEX_UNIT_MASK) == TypedValue.COMPLEX_UNIT_FRACTION_PARENT ? Animation.RELATIVE_TO_PARENT : Animation.RELATIVE_TO_SELF, TypedValue.complexToFloat(v.data) };
        if (v.type == TypedValue.TYPE_FLOAT) return new float[] { Animation.ABSOLUTE, v.getFloat() };
        if (v.type == TypedValue.TYPE_DIMENSION) return new float[] { Animation.ABSOLUTE, TypedValue.complexToDimension(v.data, android.content.res.Resources.getSystem().getDisplayMetrics()) };
        return new float[] { Animation.ABSOLUTE, v.data };
    }
    private static void common(Resources r, AttributeSet set, Animation a) {
        TypedArray ta = r.obtainAttributes(set, S.Animation);
        if (ta.hasValue(S.Animation_duration)) a.setDuration(ta.getInt(S.Animation_duration, 0));
        if (ta.hasValue(S.Animation_startOffset)) a.setStartOffset(ta.getInt(S.Animation_startOffset, 0));
        if (ta.hasValue(S.Animation_fillEnabled)) a.setFillEnabled(ta.getBoolean(S.Animation_fillEnabled, false));
        if (ta.hasValue(S.Animation_fillBefore)) a.setFillBefore(ta.getBoolean(S.Animation_fillBefore, true));
        if (ta.hasValue(S.Animation_fillAfter)) a.setFillAfter(ta.getBoolean(S.Animation_fillAfter, false));
        a.setRepeatCount(ta.getInt(S.Animation_repeatCount, 0));
        if (ta.hasValue(S.Animation_repeatMode)) a.setRepeatMode(ta.getInt(S.Animation_repeatMode, Animation.RESTART));
        int interp = ta.getResourceId(S.Animation_interpolator, 0);
        ta.recycle();
        if (interp != 0) { try { a.setInterpolator(interpolator(r, null, r.getAnimation(interp))); } catch (Exception e) {} }
    }
    /*
     * An easing curve's XML: each class reads its own attributes, by the theme where there is one. (A <pathInterpolator> with a
     * path was a curve of control points it does not have: wrong in 31 of 32 apps.)
     */
    public static android.view.animation.Interpolator interpolator(Resources r, Resources.Theme t, XmlPullParser p) {
        try {
            toStart(p);
            AttributeSet set = as(p);
            switch (p.getName()) {
            case "linearInterpolator": return new LinearInterpolator();
            case "accelerateInterpolator": return new AccelerateInterpolator(r, t, set);
            case "decelerateInterpolator": return new DecelerateInterpolator(r, t, set);
            case "accelerateDecelerateInterpolator": return new AccelerateDecelerateInterpolator();
            case "overshootInterpolator": return new OvershootInterpolator(r, t, set);
            case "anticipateInterpolator": return new AnticipateInterpolator(r, t, set);
            case "anticipateOvershootInterpolator": return new AnticipateOvershootInterpolator(r, t, set);
            case "bounceInterpolator": return new BounceInterpolator();
            case "cycleInterpolator": return new CycleInterpolator(r, t, set);
            case "pathInterpolator": return new PathInterpolator(r, t, set);
            default: throw new RuntimeException("Unknown interpolator name: " + p.getName());
            }
        } catch (Exception e) {
            android.util.Log.w("Megler", "an interpolator's XML cannot be read, the usual curve stands in for it: " + e);
            return new AccelerateDecelerateInterpolator();
        }
    }

    // =============================================================== fonts
    /* A family that is no file of the app's but another app's to give (android:fontProviderAuthority and the rest: Google's fonts, by Google Play services),
       asked for as FontResourcesParser and Typeface.createFromResources do: one of the system's by its name where the family names one, else the provider's,
       waited for half a second and there the next time, the usual font until then. Null for a family that names no provider. */
    private static Typeface ofProvider(Resources r, AttributeSet set) {
        final TypedArray a = r.obtainAttributes(set, android.R.styleable.FontFamily);
        final String authority = a.getString(android.R.styleable.FontFamily_fontProviderAuthority), owner = a.getString(android.R.styleable.FontFamily_fontProviderPackage),
            query = a.getString(android.R.styleable.FontFamily_fontProviderQuery), system = a.getString(android.R.styleable.FontFamily_fontProviderSystemFontFamily);
        final int certificates = a.getResourceId(android.R.styleable.FontFamily_fontProviderCerts, 0);
        a.recycle();
        if (authority == null || owner == null || query == null) return null;
        if (system != null) {
            final Typeface t = Typeface.create(system, Typeface.NORMAL);
            if (t != null && t != Typeface.DEFAULT) return t;
        }
        final java.util.List<java.util.List<byte[]>> trusted = new java.util.ArrayList<>();
        if (certificates != 0) {
            final TypedArray of = r.obtainTypedArray(certificates);
            final boolean sets = of.length() > 0 && of.getResourceId(0, 0) != 0;   // (an array of arrays, or one set alone)
            for (int i = 0; i < (sets ? of.length() : 1); i++) {
                final java.util.List<byte[]> one = new java.util.ArrayList<>();
                for (String c : r.getStringArray(sets ? of.getResourceId(i, 0) : certificates)) one.add(android.util.Base64.decode(c, android.util.Base64.DEFAULT));
                trusted.add(one);
            }
            of.recycle();
        }
        final android.content.Context app = AppRunner.application();
        if (app == null) return Typeface.DEFAULT;
        android.provider.FontsContract.setApplicationContextForResources(app);
        final Typeface t = android.provider.FontsContract.getFontSync(new android.provider.FontRequest(authority, owner, query, trusted));
        return t == null ? Typeface.DEFAULT : t;
    }
    public static Typeface fontFamily(Resources r, XmlPullParser p) {
        try {
            toStart(p);
            if (!"font-family".equals(p.getName())) return null;
            final Typeface asked = ofProvider(r, as(p));
            if (asked != null) return asked;
            /* Every file of the family with its style; it is the one nearest to a regular one until a bold or an italic is asked for (Typeface.Part). */
            final java.util.ArrayList<Typeface.Part> all = new java.util.ArrayList<>();
            int depth = p.getDepth() + 1, tt;
            while ((tt = p.next()) != XmlPullParser.END_DOCUMENT && (p.getDepth() >= depth || tt != XmlPullParser.END_TAG)) {
                if (tt != XmlPullParser.START_TAG || !"font".equals(p.getName())) continue;
                AttributeSet set = as(p);
                TypedArray a = r.obtainAttributes(set, S.FontFamilyFont);
                int id = a.getResourceId(S.FontFamilyFont_font, 0), w = a.getInt(S.FontFamilyFont_fontWeight, -1), st = a.getInt(S.FontFamilyFont_fontStyle, -1);
                int ttc = a.getInt(S.FontFamilyFont_ttcIndex, 0);
                String axes = a.getString(S.FontFamilyFont_fontVariationSettings);
                a.recycle();
                if (id == 0) {
                    /* (A family written for AndroidX alone, its attributes the app's own.) */
                    final String app = "http://schemas.android.com/apk/res-auto", v = set.getAttributeValue(app, "font");
                    if (v != null && v.startsWith("@")) id = Integer.parseInt(v.substring(1));
                    w = set.getAttributeIntValue(app, "fontWeight", w);
                    st = set.getAttributeIntValue(app, "fontStyle", st);
                    ttc = set.getAttributeIntValue(app, "ttcIndex", ttc);
                    if (axes == null) axes = set.getAttributeValue(app, "fontVariationSettings");
                }
                if (id == 0) continue;
                final TypedValue v = new TypedValue();
                try { r.getValue(id, v, true); } catch (Resources.NotFoundException e) { continue; }
                if (v.string == null || v.string.toString().endsWith(".xml")) continue;
                final FontFace f = r.meglerFont(v.string.toString(), id);
                if (!f.isFont()) throw new Resources.NotFoundException("Font resource ID #0x" + Integer.toHexString(id) + " could not be retrieved.");
                all.add(Typeface.Part.of(f, ttc, axes == null ? null : android.graphics.fonts.FontVariationAxis.fromFontVariationSettings(axes), w, st));
            }
            // (A family with no font in it is none, as Android's Resources.getFont says.)
            return all.isEmpty() ? null : Typeface.meglerOfFamily(all.toArray(new Typeface.Part[0]));
        } catch (Resources.NotFoundException e) { throw e; } catch (Exception e) { return Typeface.DEFAULT; }
    }
}

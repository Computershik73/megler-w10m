package android.graphics;

import java.util.HashMap;

public class Typeface {
    public static final int NORMAL = 0, BOLD = 1, ITALIC = 2, BOLD_ITALIC = 3;
    public static final Typeface DEFAULT, DEFAULT_BOLD, SANS_SERIF, SERIF, MONOSPACE;
    private static final HashMap<String, Typeface> sCache = new HashMap<>();
    static {
        DEFAULT = new Typeface(megler.Gfx.tfDefault(), NORMAL);
        DEFAULT.mFamily = "sans-serif";
        DEFAULT_BOLD = made(DEFAULT, BOLD, BOLD, 0);
        SANS_SERIF = DEFAULT;
        SERIF = new Typeface(megler.Gfx.tfCreate("serif", NORMAL), NORMAL);
        SERIF.mFamily = "serif";
        MONOSPACE = new Typeface(megler.Gfx.tfCreate("monospace", NORMAL), NORMAL);
        MONOSPACE.mFamily = "monospace";
    }
    /** The native face (megler.Gfx). */
    public final long native_instance;
    private final int mStyle;
    private String mFamily;
    /**
     * Megler: a font file of the app's family and the style it is for: what the family's XML says, or the file. A typeface of such a family draws with the file nearest to the style it is asked
     * for, as Android's does; only where none is near is a bold made of a regular one or a slant of an upright (minikin's FontFamily::getClosestMatch, computeFakery). Every bold text in an
     * app's own font was made of its regular file, whatever files the app has.
     */
    public static final class Part {
        final megler.FontFace face;
        final int weight;
        final boolean italic;
        public Part(megler.FontFace face, int weight, boolean italic) { this.face = face; this.weight = weight; this.italic = italic; }
        /**
         * The index'th font of the file at that place of its axes; `weight` and `italic` below 0: as those settings say, else as the file does. (One whose axes cannot be followed here, its
         * outlines being PostScript's, is drawn as it is: of its own weight then, whatever is said of it.)
         */
        public static Part of(megler.FontFace f, int index, android.graphics.fonts.FontVariationAxis[] axes, int weight, int italic) {
            if (index != 0 || axes != null && axes.length != 0) {
                f = f.at(index, axes);
                if (f.stuck()) weight = f.weight();
                if (weight < 0) weight = Math.max(1, Math.min(1000, (int) megler.FontFace.said(axes, "wght", f.weight())));
                if (italic < 0) italic = megler.FontFace.said(axes, "ital", f.italic() ? 1 : 0) == 1 ? 1 : 0;
            }
            return new Part(f, weight >= 0 ? weight : f.weight(), italic >= 0 ? italic != 0 : f.italic());
        }
    }
    /* The app's files it is of (null: one of the phone's own fonts), the weight that is "regular" for it, and the weight it is itself (-1: as its face says). */
    private Part[] mParts;
    private int mBase = 400, mWeight = -1;
    private static int api(int weight, boolean italic) { return (weight >= 600 ? BOLD : 0) | (italic ? ITALIC : 0); }
    /** Megler: a typeface of those files in that style, which is its "regular"; null where none of them can be drawn with. */
    public static Typeface meglerOf(Part[] parts, int weight, boolean italic) { return drawn(parts, weight, weight, italic, api(weight, italic)); }
    /** Megler: an app's family in the style of its file nearest to a regular one (Typeface.createFromResources). */
    public static Typeface meglerOfFamily(Part[] parts) {
        Part best = null;
        for (Part p : parts) if (best == null || Math.abs(p.weight - 400) / 100 + (p.italic ? 2 : 0) < Math.abs(best.weight - 400) / 100 + (best.italic ? 2 : 0)) best = p;
        final Typeface t = best == null ? null : meglerOf(parts, best.weight, best.italic);
        return t != null ? t : DEFAULT;
    }
    /**
     * Megler: this one with its files moved along their axes (Paint.setFontVariationSettings; from where it is, as Android's Skia does); null where they have none of them. The phone's own fonts
     * have the weight alone, by their files of each.
     */
    public Typeface meglerVaried(android.graphics.fonts.FontVariationAxis[] axes) {
        boolean any = false;
        for (android.graphics.fonts.FontVariationAxis a : axes) any |= isSupportedAxes(a.getOpenTypeTagValue());
        if (!any) return null;
        if (mParts == null) return create(this, Math.max(100, Math.min(900, Math.round(megler.FontFace.said(axes, "wght", 400) / 100) * 100)), isItalic());
        final Part[] parts = new Part[mParts.length];
        for (int i = 0; i < parts.length; i++) parts[i] = new Part(mParts[i].face.at(mParts[i].face.index(), axes), mParts[i].weight, mParts[i].italic);
        final Typeface t = drawn(parts, mBase, mWeight, isItalic(), mStyle);
        return t != null ? t : this;
    }
    public boolean isSupportedAxes(int axis) {
        if (mParts == null) return axis == 0x77676874;                                         /* "wght" */
        for (Part p : mParts) if (p.face.hasAxis(axis)) return true;
        return false;
    }
    private static Typeface drawn(Part[] parts, int base, int weight, boolean italic, int style) {
        Part best = null;
        long face = 0;
        final java.util.ArrayList<Part> left = new java.util.ArrayList<>(java.util.Arrays.asList(parts));
        while (face == 0 && !left.isEmpty()) {
            int score = Integer.MAX_VALUE;
            for (Part p : left) {
                final int k = p.weight == weight && p.italic == italic ? 0 : 1 + 2 * Math.abs(p.weight / 100 - weight / 100) + (p.italic == italic ? 0 : 4);
                if (k < score) { score = k; best = p; }
            }
            face = best.face.face();
            left.remove(best);
        }
        if (face == 0) return null;
        final boolean bold = weight >= 600 && weight - best.weight >= 200, slanted = italic && !best.italic;
        if (bold || slanted) face = megler.Gfx.tfDerive(face, (bold ? BOLD : 0) | (slanted || best.face.italic() ? ITALIC : 0), bold ? Math.max(700, weight) : best.face.weight());
        final Typeface t = new Typeface(face, style);
        t.mParts = parts;
        t.mBase = base;
        t.mWeight = weight;
        return t;
    }

    Typeface(long ni, int style) { native_instance = ni; mStyle = style; }
    public int getStyle() { return mStyle; }
    public final boolean isBold() { return (mStyle & BOLD) != 0 || getWeight() >= 600; }
    public final boolean isItalic() { return (mStyle & ITALIC) != 0; }
    public int getWeight() { return mWeight >= 0 ? mWeight : megler.Gfx.tfWeight(native_instance); }
    public String getSystemFontFamilyName() { return mFamily; }

    public static Typeface create(String family, int style) { return create(named(family), style); }
    /*
     * A family of the phone's by its name, one object for each as on Android, where apps and TextView compare them: the default for the names of its
     * sans serif, for none, and for one that Android's fonts.xml has not.
     */
    private static Typeface named(String family) {
        if (family == null) return DEFAULT;
        switch (family) {
        case "serif": case "times": case "times new roman": case "palatino": case "georgia": case "baskerville": case "goudy": case "fantasy": case "ITC Stone Serif": return SERIF;
        case "monospace": case "sans-serif-monospace": return MONOSPACE;
        case "sans-serif-thin": case "sans-serif-light": case "sans-serif-medium": case "sans-serif-black": case "sans-serif-condensed": case "sans-serif-condensed-light":
        case "sans-serif-condensed-medium": case "sans-serif-smallcaps": case "serif-bold": case "serif-monospace": case "courier": case "courier new": case "monaco": case "casual":
        case "cursive": case "source-sans-pro": case "source-sans-pro-semi-bold": break;
        default: return DEFAULT;
        }
        synchronized (sCache) {
            Typeface t = sCache.get(family);
            if (t == null) { t = new Typeface(megler.Gfx.tfCreate(family, NORMAL), NORMAL); t.mFamily = family; sCache.put(family, t); }
            return t;
        }
    }
    public static Typeface create(Typeface family, int style) {
        if (family == null) family = DEFAULT;
        if (family.mStyle == style) return family;
        return made(family, style, style, 0);
    }
    public static Typeface create(Typeface family, int weight, boolean italic) {
        if (weight < 0 || weight > 1000) throw new IllegalArgumentException("weight is out of range of [0, 1000]");
        if (family == null) family = DEFAULT;
        int style = (weight >= 600 ? BOLD : 0) | (italic ? ITALIC : 0);
        return made(family, 16 + 2 * weight + (italic ? 1 : 0), style, weight);
    }
    /* What was made of this one, by its style or its weight: one of each, as Android keeps them. (There was a new face of the shell's each time -- for every row
       of a list that sets a bold text --, which had its texts shaped anew, and stayed.) */
    private android.util.SparseArray<Typeface> mMade;
    private static Typeface made(Typeface of, int key, int style, int weight) {
        synchronized (of) {
            if (of.mMade == null) of.mMade = new android.util.SparseArray<>(4);
            Typeface t = of.mMade.get(key);
            if (t == null) {
                if (of.mParts != null) t = drawn(of.mParts, of.mBase, weight > 0 ? weight : Math.min(1000, of.mBase + ((style & BOLD) != 0 ? 300 : 0)), (style & ITALIC) != 0, style);
                if (t == null) t = new Typeface(megler.Gfx.tfDerive(of.native_instance, style, weight), style);
                t.mFamily = of.mFamily;
                of.mMade.put(key, t);
            }
            return t;
        }
    }
    public static Typeface defaultFromStyle(int style) { return style == NORMAL ? DEFAULT : create(DEFAULT, style); }
    /*
     * An asset's typeface, one for each file however often it is asked for, as Android keeps the last sixteen: apps make one for each view of a list. One that is there and is no font is the
     * default, as Android has it; one that is not there throws.
     */
    private static final java.util.LinkedHashMap<String, Typeface> sAssets = new java.util.LinkedHashMap<String, Typeface>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Typeface> e) { return size() > 16; }
    };
    public static Typeface createFromAsset(android.content.res.AssetManager mgr, String path) {
        java.util.Objects.requireNonNull(path);
        java.util.Objects.requireNonNull(mgr);
        final Typeface t = new Builder(mgr, path).build();
        if (t != null) return t;
        if (mgr.meglerFont(path).bytes() == null) throw new RuntimeException("Font asset not found " + path);
        return DEFAULT;
    }
    public static Typeface createFromFile(java.io.File f) { return createFromFile(f.getPath()); }
    /*
     * A font file is the shell's through a view of it (megler.Gfx.tfFromFile), one face for a file asked for again: read into
     * arrays (Files.readAllBytes, whose channel keeps a direct buffer of the file's size for the thread's next read), with a
     * copy of the shell's each time, Facebook's 20 MB font held 120 MB of a 32-bit process's addresses. A file the core
     * cannot reach by its path is read here, through a stream.
     */
    public static Typeface createFromFile(String path) {
        java.util.Objects.requireNonNull(path);
        final Typeface t = new Builder(path).build();
        if (t != null) return t;
        if (!new java.io.File(path).exists()) throw new RuntimeException("Font asset not found " + path);
        return DEFAULT;
    }
    /** Megler: a file's bytes through a stream (no direct buffer kept for the thread, as a channel's read keeps); null where it cannot be read. */
    public static byte[] meglerRead(java.io.File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            long length = f.length();
            if (length > 0 && length < Integer.MAX_VALUE - 8) {
                byte[] d = new byte[(int) length];
                int got = 0;
                for (int n; got < d.length && (n = in.read(d, got, d.length - got)) > 0; ) got += n;
                if (got == d.length && in.read() < 0) return d;
                if (got < d.length) return java.util.Arrays.copyOf(d, got);
            }
            // (A file whose length is not known, or that grew: as it comes.)
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (java.io.FileInputStream again = new java.io.FileInputStream(f)) {
                byte[] chunk = new byte[1 << 16];
                for (int n; (n = again.read(chunk)) > 0; ) out.write(chunk, 0, n);
            }
            return out.toByteArray();
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }
    /** Megler: a face from font bytes (resources' fonts). */
    public static Typeface meglerFromData(byte[] d) { return d == null ? DEFAULT : meglerFrom(megler.FontFace.ofBytes(java.nio.ByteBuffer.wrap(d))); }
    /** Megler: a face from a font file, in the style that file says it is of; the default where it is none. */
    public static Typeface meglerFrom(megler.FontFace f) {
        final Typeface t = f.isFont() ? meglerOf(new Part[] { Part.of(f, 0, null, -1, -1) }, f.weight(), f.italic()) : null;
        return t != null ? t : DEFAULT;
    }
    @Override public boolean equals(Object o) { return o instanceof Typeface && ((Typeface) o).native_instance == native_instance && ((Typeface) o).mStyle == mStyle && ((Typeface) o).mWeight == mWeight; }
    @Override public int hashCode() { return (int) native_instance; }

    /** A face from font families (AndroidX's way to load an app's fonts on Android 10 and later): the first family's font closest
     *  to the style asked for draws. */
    public static final class CustomFallbackBuilder {
        private final java.util.ArrayList<android.graphics.fonts.FontFamily> mFamilies = new java.util.ArrayList<>();
        private android.graphics.fonts.FontStyle mStyle;
        private String mFallback;
        public CustomFallbackBuilder(android.graphics.fonts.FontFamily family) { if (family != null) mFamilies.add(family); }
        public static int getMaxCustomFallbackCount() { return 64; }
        public CustomFallbackBuilder addCustomFallback(android.graphics.fonts.FontFamily family) { if (family != null) mFamilies.add(family); return this; }
        public CustomFallbackBuilder setStyle(android.graphics.fonts.FontStyle s) { mStyle = s; return this; }
        public CustomFallbackBuilder setSystemFallback(String family) { mFallback = family; return this; }
        public Typeface build() {
            android.graphics.fonts.FontStyle want = mStyle != null ? mStyle : new android.graphics.fonts.FontStyle();
            for (android.graphics.fonts.FontFamily f : mFamilies) {
                final Typeface t = f.getSize() == 0 ? null : meglerOf(f.meglerParts(), want.getWeight(), want.getSlant() == android.graphics.fonts.FontStyle.FONT_SLANT_ITALIC);
                if (t != null) return t;
            }
            return mFallback != null ? create(mFallback, NORMAL) : DEFAULT;
        }
    }

    public static final class Builder {
        private megler.FontFace face;
        private String asset;
        private int weight = RESOLVE_BY_FONT_TABLE, italic = RESOLVE_BY_FONT_TABLE, ttc;
        private android.graphics.fonts.FontVariationAxis[] axes;
        private String fallback;
        /** (The file is the shell's through a view of it at build(), as createFromFile's.) */
        public Builder(java.io.File f) { this(f.getPath()); }
        public Builder(String path) { try { face = megler.FontFace.ofFile(path); } catch (java.io.IOException e) { /* (build() has none) */ } }
        public Builder(android.content.res.AssetManager m, String path) { face = m.meglerFont(path); asset = face.name; }
        /** A font file open on a descriptor (Google Play services' downloaded fonts): read from it, the descriptor left open, as
         *  it stays the caller's. */
        public Builder(java.io.FileDescriptor fd) {
            try { face = megler.FontFace.ofDescriptor(fd, 0, -1); } catch (java.io.IOException e) { /* (build() has none) */ }
        }
        /** What the file is, where it does not say so itself or says it wrongly: nothing is made bolder by it. */
        public Builder setWeight(int w) { weight = w; return this; }
        public Builder setItalic(boolean i) { italic = i ? 1 : 0; return this; }
        public Builder setFallback(String f) { fallback = f; return this; }
        public Builder setFontVariationSettings(String s) { return setFontVariationSettings(android.graphics.fonts.FontVariationAxis.fromFontVariationSettings(s)); }
        public Builder setFontVariationSettings(android.graphics.fonts.FontVariationAxis[] a) { axes = a; return this; }
        public Builder setTtcIndex(int i) { ttc = i; return this; }
        public Typeface build() {
            final String key = asset == null ? null : asset + "|" + weight + "|" + italic + "|" + fallback + "|" + ttc + "|" + android.graphics.fonts.FontVariationAxis.toFontVariationSettings(axes);
            if (key != null) synchronized (sAssets) {
                final Typeface known = sAssets.get(key);
                if (known != null) return known;
            }
            Typeface t = null;
            if (face != null && face.isFont()) {
                final Part p = Part.of(face, ttc, axes, weight, italic);
                if (p.face.isFont()) t = meglerOf(new Part[] { p }, p.weight, p.italic);
            }
            if (t != null) {
                if (key != null) synchronized (sAssets) { sAssets.put(key, t); }
                return t;
            }
            if (fallback == null) return null;
            final Typeface base = create(fallback, NORMAL);
            return weight < 0 && italic < 0 ? base : create(base, weight >= 0 ? weight : 400, italic > 0);
        }
        // ---- generated by tools/compat/fillmembers.py (Builder): the platform's members this class does not write (signatures only)
        public static final int BOLD_WEIGHT = 700;
        public static final int NORMAL_WEIGHT = 400;
        // ---- end of generated members (Builder)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final java.lang.String DEFAULT_FAMILY = "sans-serif";
    public static final boolean ENABLE_LAZY_TYPEFACE_INITIALIZATION = true;
    public static final int RESOLVE_BY_FONT_TABLE = -1;
    public static final int STYLE_MASK = 3;
    public static android.util.Pair changeDefaultFontForTest(java.util.List p0, java.util.List p1) { return null; }
    public static void clearTypefaceCachesForTestingPurpose() {}
    public static android.graphics.Typeface createFromTypefaceWithVariation(android.graphics.Typeface p0, java.util.List p1) {
        final Typeface of = p0 == null ? DEFAULT : p0;
        final Typeface t = p1.isEmpty() ? null : of.meglerVaried((android.graphics.fonts.FontVariationAxis[]) p1.toArray(new android.graphics.fonts.FontVariationAxis[0]));
        return t != null ? t : of;
    }
    public static long[] deserializeFontMap(java.nio.ByteBuffer p0, java.util.Map p1) { return null; }
    public static void destroySystemFontMap() {}
    public static android.graphics.Typeface findFromCache(android.content.res.AssetManager p0, java.lang.String p1) { return null; }
    public static java.util.Map getSystemFontMap() { return new java.util.HashMap(); }
    public static android.os.SharedMemory getSystemFontMapSharedMemory() { return null; }
    public static void init() {}
    public static void initSystemDefaultTypefaces(java.util.Map p0, java.util.List p1, java.util.Map p2) {}
    public static void initializePendingTypefaceLocked(android.graphics.Typeface p0, java.lang.String p1, java.util.Map p2) {}
    public static void loadNativeSystemFonts() {}
    public static void loadPreinstalledSystemFontMap() {}
    public static android.os.SharedMemory serializeFontMap(java.util.Map p0) { return null; }
    public static void setSystemFontMap(android.os.SharedMemory p0) {}
    public static void setSystemFontMap(java.util.Map p0) {}
    public android.graphics.Typeface getDerivedFrom() { return this; }
    public long getNativeInstance() { return 0L; }
    public void releaseNativeObjectForTest() {}
    // ---- end of generated members
}

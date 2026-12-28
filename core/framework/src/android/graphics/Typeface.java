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

    Typeface(long ni, int style) { native_instance = ni; mStyle = style; }
    public int getStyle() { return mStyle; }
    public final boolean isBold() { return (mStyle & BOLD) != 0 || getWeight() >= 600; }
    public final boolean isItalic() { return (mStyle & ITALIC) != 0; }
    public int getWeight() { return megler.Gfx.tfWeight(native_instance); }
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
                t = new Typeface(megler.Gfx.tfDerive(of.native_instance, style, weight), style);
                t.mFamily = of.mFamily;
                of.mMade.put(key, t);
            }
            return t;
        }
    }
    public static Typeface defaultFromStyle(int style) { return style == NORMAL ? DEFAULT : create(DEFAULT, style); }
    public static Typeface createFromAsset(android.content.res.AssetManager mgr, String path) {
        byte[] d = megler.Native.readAsset(path);
        if (d == null) throw new RuntimeException("Font asset not found " + path);
        long h = megler.Gfx.tfFromData(d);
        if (h == 0) throw new RuntimeException("Font asset not readable " + path);
        return new Typeface(h, NORMAL);
    }
    public static Typeface createFromFile(java.io.File f) { return createFromFile(f.getPath()); }
    /*
     * A font file is the shell's through a view of it (megler.Gfx.tfFromFile), one face for a file asked for again: read into
     * arrays (Files.readAllBytes, whose channel keeps a direct buffer of the file's size for the thread's next read), with a
     * copy of the shell's each time, Facebook's 20 MB font held 120 MB of a 32-bit process's addresses. A file the core
     * cannot reach by its path is read here, through a stream.
     */
    public static Typeface createFromFile(String path) {
        long h = path == null ? 0 : megler.Gfx.tfFromFile(path);
        if (h == 0 && path != null) {
            byte[] d = meglerRead(new java.io.File(path));
            if (d != null) h = megler.Gfx.tfFromData(d);
        }
        if (h != 0) return new Typeface(h, NORMAL);
        throw new RuntimeException("Font not found " + path);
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
    /** Megler: a face of the core's (megler.Gfx.tfFromApk). */
    public static Typeface meglerFromFace(long h) { return new Typeface(h, NORMAL); }
    /** Megler: a face from font bytes (resources' fonts). */
    public static Typeface meglerFromData(byte[] d) { long h = d == null ? 0 : megler.Gfx.tfFromData(d); return h == 0 ? DEFAULT : new Typeface(h, NORMAL); }
    @Override public boolean equals(Object o) { return o instanceof Typeface && ((Typeface) o).native_instance == native_instance; }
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
                android.graphics.fonts.Font best = f.meglerClosest(want);
                if (best == null) continue;
                Typeface t = best.meglerFace();
                boolean italic = want.getSlant() == android.graphics.fonts.FontStyle.FONT_SLANT_ITALIC;
                return want.getWeight() != 400 || italic ? create(t, want.getWeight(), italic) : t;
            }
            return mFallback != null ? create(mFallback, NORMAL) : DEFAULT;
        }
    }

    public static final class Builder {
        private byte[] data; private java.io.File file; private int weight = -1; private boolean italic; private String fallback;
        /** (The file is the shell's through a view of it at build(), as createFromFile's.) */
        public Builder(java.io.File f) { file = f; }
        public Builder(String path) { file = new java.io.File(path); }
        public Builder(android.content.res.AssetManager m, String path) { data = megler.Native.readAsset(path); }
        /** A font file open on a descriptor (Google Play services' downloaded fonts): read from it, the descriptor left open, as
         *  it stays the caller's. */
        public Builder(java.io.FileDescriptor fd) {
            try {
                java.io.FileInputStream in = new java.io.FileInputStream(fd);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[1 << 15];
                for (int n; (n = in.read(chunk)) > 0; ) out.write(chunk, 0, n);
                data = out.toByteArray();
            } catch (java.io.IOException e) {}
        }
        public Builder setWeight(int w) { weight = w; return this; }
        public Builder setItalic(boolean i) { italic = i; return this; }
        public Builder setFallback(String f) { fallback = f; return this; }
        public Builder setFontVariationSettings(String s) { return this; }
        public Typeface build() {
            if (file != null) {
                long h = megler.Gfx.tfFromFile(file.getPath());
                if (h == 0) data = meglerRead(file);
                else data = null;
                if (h != 0) {
                    Typeface t = new Typeface(h, NORMAL);
                    return weight > 0 || italic ? create(t, weight > 0 ? weight : 400, italic) : t;
                }
            }
            Typeface t = data != null ? meglerFromData(data) : create(fallback, NORMAL);
            return weight > 0 || italic ? create(t, weight > 0 ? weight : 400, italic) : t;
        }
        // ---- generated by tools/compat/fillmembers.py (Builder): the platform's members this class does not write (signatures only)
        public static final int BOLD_WEIGHT = 700;
        public static final int NORMAL_WEIGHT = 400;
        public android.graphics.Typeface.Builder setFontVariationSettings(android.graphics.fonts.FontVariationAxis[] p0) { return this; }
        public android.graphics.Typeface.Builder setTtcIndex(int p0) { return this; }
        // ---- end of generated members (Builder)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final java.lang.String DEFAULT_FAMILY = "sans-serif";
    public static final boolean ENABLE_LAZY_TYPEFACE_INITIALIZATION = true;
    public static final int RESOLVE_BY_FONT_TABLE = -1;
    public static final int STYLE_MASK = 3;
    public static android.util.Pair changeDefaultFontForTest(java.util.List p0, java.util.List p1) { return null; }
    public static void clearTypefaceCachesForTestingPurpose() {}
    public static android.graphics.Typeface createFromTypefaceWithVariation(android.graphics.Typeface p0, java.util.List p1) { return null; }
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
    public boolean isSupportedAxes(int p0) { return false; }
    public void releaseNativeObjectForTest() {}
    // ---- end of generated members
}

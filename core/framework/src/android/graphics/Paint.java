package android.graphics;

/**
 * Paint keeps its state in mP, the packet megler.Gfx reads in one go (the P_* slots in core/src/drivers/mg_java_gfx.c); the objects it is handed
 * (typeface, shader, filters) are kept here and their native parts passed along with it.
 */
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1, FILTER_BITMAP_FLAG = 2, DITHER_FLAG = 4, UNDERLINE_TEXT_FLAG = 8, STRIKE_THRU_TEXT_FLAG = 16,
        FAKE_BOLD_TEXT_FLAG = 32, LINEAR_TEXT_FLAG = 64, SUBPIXEL_TEXT_FLAG = 128, EMBEDDED_BITMAP_TEXT_FLAG = 1024;
    public static final int HINTING_OFF = 0, HINTING_ON = 1;
    public static final int START_HYPHEN_EDIT_NO_EDIT = 0, END_HYPHEN_EDIT_NO_EDIT = 0;
    public enum Style { FILL, STROKE, FILL_AND_STROKE }
    public enum Cap { BUTT, ROUND, SQUARE }
    public enum Join { MITER, ROUND, BEVEL }
    public enum Align { LEFT, CENTER, RIGHT }

    static final int P_COLOR = 0, P_STYLE = 1, P_STROKE = 2, P_FLAGS = 3, P_CAP = 4, P_JOIN = 5, P_TEXTSIZE = 6, P_ALIGN = 7, P_MITER = 8, P_SHRAD = 9,
        P_SHDX = 10, P_SHDY = 11, P_SHCOL = 12, P_SCALEX = 13, P_SKEWX = 14, P_LSPACE = 15, P_XFER = 16, P_CFCOLOR = 17, P_CFMODE = 18, P_ALPHA = 19,
        P_BLUR = 20, P_BLURSTYLE = 21, P_COUNT = 22;
    /* PF_UNDRAWABLE: the shader is one nothing here can draw (Shader.meglerUndrawable): what the paint fills is left out.
       PF_ALPHA_MASK: never a paint's own; Canvas sets it in a copy of the packet for an ALPHA_8 bitmap, which is drawn as a mask in
       the paint's colour (Canvas.meglerMaskPaint).
       PF_RTL: never a paint's own either; the text that is measured or drawn goes from right to left (meglerPacket). */
    static final int PF_AA = 1, PF_FILTER = 2, PF_FAKEBOLD = 4, PF_UNDERLINE = 8, PF_STRIKE = 16, PF_UNDRAWABLE = 32, PF_ALPHA_MASK = 64, PF_RTL = 128;

    /** The packet; behind it, once the paint has had a colour filter that is a matrix, room for its numbers (setColorFilter). */
    public int[] mP = new int[P_COUNT];
    private int mFlags;
    private Typeface mTypeface;
    private Shader mShader;
    private ColorFilter mColorFilter;
    private Xfermode mXfermode;
    private PathEffect mPathEffect;
    private MaskFilter mMaskFilter;
    private Style mStyle = Style.FILL;
    private Cap mCap = Cap.BUTT;
    private Join mJoin = Join.MITER;
    private Align mAlign = Align.LEFT;
    private android.os.LocaleList mLocales = android.os.LocaleList.getAdjustedDefault();
    private String mFontFeatures, mFontVariation;
    private int mHinting = HINTING_ON, mStartHyphen, mEndHyphen;
    private float mWordSpacing;
    private boolean mElegant;
    private final float[] mMetrics = new float[5];

    public static class FontMetrics { public float top, ascent, descent, bottom, leading; }
    public static class FontMetricsInt {
        public int top, ascent, descent, bottom, leading;
        public void set(FontMetricsInt m) { top = m.top; ascent = m.ascent; descent = m.descent; bottom = m.bottom; leading = m.leading; }
        public void set(FontMetrics m) {
            top = (int) Math.floor(m.top); ascent = Math.round(m.ascent); descent = Math.round(m.descent);
            bottom = (int) Math.ceil(m.bottom); leading = Math.round(m.leading);
        }
        @Override public boolean equals(Object o) {
            if (!(o instanceof FontMetricsInt)) return false;
            FontMetricsInt m = (FontMetricsInt) o;
            return top == m.top && ascent == m.ascent && descent == m.descent && bottom == m.bottom && leading == m.leading;
        }
        @Override public int hashCode() { return java.util.Objects.hash(top, ascent, descent, bottom, leading); }
        @Override public String toString() { return "FontMetricsInt: top=" + top + " ascent=" + ascent + " descent=" + descent + " bottom=" + bottom + " leading=" + leading; }
    }

    /*
     * A new paint draws smooth edges (since Android 12) and smooth pictures (since 10, whatever flags it is made with): an app written for
     * those makes one and draws. It had neither here, and its circles were jagged and its stretched pictures squares.
     */
    private static final int ALWAYS = FILTER_BITMAP_FLAG | EMBEDDED_BITMAP_TEXT_FLAG | 0x100 /* DEV_KERN_TEXT_FLAG, hidden */;
    public Paint() { this(ANTI_ALIAS_FLAG); }
    public Paint(int flags) {
        mP[P_COLOR] = 0xFF000000;
        mP[P_TEXTSIZE] = Float.floatToRawIntBits(12f);
        mP[P_MITER] = Float.floatToRawIntBits(4f);
        mP[P_SCALEX] = Float.floatToRawIntBits(1f);
        mP[P_XFER] = 3;
        mP[P_CFMODE] = -1;
        mP[P_ALPHA] = 255;
        setFlags(flags | ALWAYS);
    }
    // The copy and reset call no method a subclass can override, as Android's (setClassVariablesFrom is private).
    public Paint(Paint p) { this(0); copyFrom(p); }

    public void set(Paint p) { copyFrom(p); }
    private void copyFrom(Paint p) {
        if (p == this) return;
        int n = p.mP[P_CFMODE] == ColorFilter.CF_MATRIX ? P_COUNT + ColorFilter.CF_NUMBERS : P_COUNT;
        if (mP.length < n) mP = new int[n];
        System.arraycopy(p.mP, 0, mP, 0, n);
        mFlags = p.mFlags; mTypeface = p.mTypeface; mShader = p.mShader; mColorFilter = p.mColorFilter; mXfermode = p.mXfermode;
        mPathEffect = p.mPathEffect; mMaskFilter = p.mMaskFilter; mStyle = p.mStyle; mCap = p.mCap; mJoin = p.mJoin; mAlign = p.mAlign;
        mLocales = p.mLocales; mFontFeatures = p.mFontFeatures; mFontVariation = p.mFontVariation; mHinting = p.mHinting; mElegant = p.mElegant;
        mWordSpacing = p.mWordSpacing; mStartHyphen = p.mStartHyphen; mEndHyphen = p.mEndHyphen; mBidiFlags = p.mBidiFlags;
    }
    public void reset() { Paint d = new Paint(); copyFrom(d); }

    private static float f(int bits) { return Float.intBitsToFloat(bits); }
    private void pf(int slot, float v) { mP[slot] = Float.floatToRawIntBits(v); }

    public int getFlags() { return mFlags; }
    public void setFlags(int flags) {
        mFlags = flags;
        int pfl = 0;
        if ((flags & ANTI_ALIAS_FLAG) != 0) pfl |= PF_AA;
        if ((flags & FILTER_BITMAP_FLAG) != 0) pfl |= PF_FILTER;
        if ((flags & FAKE_BOLD_TEXT_FLAG) != 0) pfl |= PF_FAKEBOLD;
        if ((flags & UNDERLINE_TEXT_FLAG) != 0) pfl |= PF_UNDERLINE;
        if ((flags & STRIKE_THRU_TEXT_FLAG) != 0) pfl |= PF_STRIKE;
        if (mShader != null && mShader.meglerUndrawable()) pfl |= PF_UNDRAWABLE;
        mP[P_FLAGS] = pfl;
    }
    private void flag(int f, boolean on) { setFlags(on ? mFlags | f : mFlags & ~f); }
    public final boolean isAntiAlias() { return (mFlags & ANTI_ALIAS_FLAG) != 0; }
    public void setAntiAlias(boolean aa) { flag(ANTI_ALIAS_FLAG, aa); }
    public final boolean isDither() { return (mFlags & DITHER_FLAG) != 0; }
    public void setDither(boolean d) { flag(DITHER_FLAG, d); }
    public final boolean isFilterBitmap() { return (mFlags & FILTER_BITMAP_FLAG) != 0; }
    public void setFilterBitmap(boolean f) { flag(FILTER_BITMAP_FLAG, f); }
    public final boolean isUnderlineText() { return (mFlags & UNDERLINE_TEXT_FLAG) != 0; }
    public void setUnderlineText(boolean u) { flag(UNDERLINE_TEXT_FLAG, u); }
    public final boolean isStrikeThruText() { return (mFlags & STRIKE_THRU_TEXT_FLAG) != 0; }
    public void setStrikeThruText(boolean s) { flag(STRIKE_THRU_TEXT_FLAG, s); }
    public final boolean isFakeBoldText() { return (mFlags & FAKE_BOLD_TEXT_FLAG) != 0; }
    public void setFakeBoldText(boolean b) { flag(FAKE_BOLD_TEXT_FLAG, b); }
    public final boolean isLinearText() { return (mFlags & LINEAR_TEXT_FLAG) != 0; }
    public void setLinearText(boolean b) { flag(LINEAR_TEXT_FLAG, b); }
    public final boolean isSubpixelText() { return (mFlags & SUBPIXEL_TEXT_FLAG) != 0; }
    public void setSubpixelText(boolean b) { flag(SUBPIXEL_TEXT_FLAG, b); }
    public int getHinting() { return mHinting; }
    public void setHinting(int h) { mHinting = h; }
    /** Kept only: the fonts here have one height. */
    public boolean isElegantTextHeight() { return mElegant; }
    public void setElegantTextHeight(boolean b) { mElegant = b; }

    public Style getStyle() { return mStyle; }
    public void setStyle(Style s) { mStyle = s == null ? Style.FILL : s; mP[P_STYLE] = mStyle.ordinal(); }
    public int getColor() { return mP[P_COLOR]; }
    public long getColorLong() { return Color.pack(mP[P_COLOR]); }
    public void setColor(int c) { mP[P_COLOR] = c; }
    public void setColor(long c) { setColor(Color.toArgb(c)); }
    public int getAlpha() { return mP[P_COLOR] >>> 24; }
    public void setAlpha(int a) { mP[P_COLOR] = (mP[P_COLOR] & 0x00FFFFFF) | ((a & 0xFF) << 24); }
    public void setARGB(int a, int r, int g, int b) { setColor(Color.argb(a, r, g, b)); }
    public float getStrokeWidth() { return f(mP[P_STROKE]); }
    public void setStrokeWidth(float w) { pf(P_STROKE, w); }
    public float getStrokeMiter() { return f(mP[P_MITER]); }
    public void setStrokeMiter(float m) { pf(P_MITER, m); }
    public Cap getStrokeCap() { return mCap; }
    public void setStrokeCap(Cap c) { mCap = c == null ? Cap.BUTT : c; mP[P_CAP] = mCap.ordinal(); }
    public Join getStrokeJoin() { return mJoin; }
    public void setStrokeJoin(Join j) { mJoin = j == null ? Join.MITER : j; mP[P_JOIN] = mJoin.ordinal(); }
    /** What drawing src with this paint fills: its effect's path, and round it what a stroke covers; false where it is a hairline. */
    public boolean getFillPath(Path src, Path dst) {
        PathEffect.How how = new PathEffect.How(this);
        Path made = meglerEffect(src, how), of = made != null ? made : src;
        float width = f(mP[P_STROKE]);
        if (how.style == Style.FILL || !(width > 0)) { dst.set(of); return how.style != Style.STROKE; }
        Path stroke = new Path();
        new PathStroker(width, mCap, mJoin, f(mP[P_MITER]), stroke).stroke(of);
        if (how.style == Style.FILL_AND_STROKE) stroke.addPath(of);
        dst.set(stroke);
        return true;
    }

    public Shader getShader() { return mShader; }
    public Shader setShader(Shader s) {
        mShader = s;
        setFlags(mFlags);
        if ((mP[P_FLAGS] & PF_UNDRAWABLE) != 0 && !sUndrawableSaid) {
            sUndrawableSaid = true;
            android.util.Log.i("Paint", "a paint with a " + s.getClass().getName() + ": its AGSL program is run by the core over what is drawn "
                + "(the log's gfx says which programs it does not understand: those fill with their colour uniform or input shader, "
                + "else nothing) (said once)");
        }
        return s;
    }
    private static volatile boolean sUndrawableSaid;
    public ColorFilter getColorFilter() { return mColorFilter; }
    public ColorFilter setColorFilter(ColorFilter f) {
        mColorFilter = f;
        mP[P_CFMODE] = f == null ? -1 : f.mode; mP[P_CFCOLOR] = f == null ? 0 : f.color;
        if (f != null && f.matrix != null) {
            if (mP.length == P_COUNT) mP = java.util.Arrays.copyOf(mP, P_COUNT + ColorFilter.CF_NUMBERS);
            for (int i = 0; i < ColorFilter.CF_NUMBERS; i++) mP[P_COUNT + i] = Float.floatToRawIntBits(f.matrix[i]);
        }
        return f;
    }
    public Xfermode getXfermode() { return mXfermode; }
    /** Megler: the blend mode number (PorterDuff.Mode's; 3 = SRC_OVER). */
    public int meglerXfer() { return mP[P_XFER]; }
    public Xfermode setXfermode(Xfermode x) { return install(x); }
    private Xfermode install(Xfermode x) { mXfermode = x; mP[P_XFER] = x == null ? 3 : x.mode; return x; }
    /* One thing with two names, as on Android: a paint given either is asked for the other. */
    public void setBlendMode(BlendMode m) { install(m == null ? null : m.getXfermode()); }
    public BlendMode getBlendMode() { return mXfermode == null ? null : BlendMode.fromValue(mXfermode.mode); }
    public PathEffect getPathEffect() { return mPathEffect; }
    public PathEffect setPathEffect(PathEffect e) { mPathEffect = e; return e; }
    /* What the effect makes of src, null where it leaves it as it is (or there is none); how.style is then what to draw it with. */
    Path meglerEffect(Path src, PathEffect.How how) {
        PathEffect e = mPathEffect;
        if (e == null || src.n == 0) return null;
        Path made = new Path();
        made.setFillType(src.getFillType());
        return e.meglerMake(src, made, how) ? made : null;
    }
    public MaskFilter getMaskFilter() { return mMaskFilter; }
    /** A BlurMaskFilter's radius and style go into the packet: the core draws what such a paint fills blurred. Other filters are not drawn. */
    public MaskFilter setMaskFilter(MaskFilter m) {
        mMaskFilter = m;
        BlurMaskFilter b = m instanceof BlurMaskFilter ? (BlurMaskFilter) m : null;
        pf(P_BLUR, b != null && b.mRadius > 0 ? b.mRadius : 0);
        mP[P_BLURSTYLE] = b != null ? b.mStyle.ordinal() : 0;
        return m;
    }
    public void setShadowLayer(float radius, float dx, float dy, int color) { pf(P_SHRAD, radius); pf(P_SHDX, dx); pf(P_SHDY, dy); mP[P_SHCOL] = color; }
    public void setShadowLayer(float radius, float dx, float dy, long color) { setShadowLayer(radius, dx, dy, Color.toArgb(color)); }
    public void clearShadowLayer() { pf(P_SHRAD, 0); }
    public float getShadowLayerRadius() { return f(mP[P_SHRAD]); }
    public float getShadowLayerDx() { return f(mP[P_SHDX]); }
    public float getShadowLayerDy() { return f(mP[P_SHDY]); }
    public int getShadowLayerColor() { return mP[P_SHCOL]; }
    public long getShadowLayerColorLong() { return Color.pack(mP[P_SHCOL]); }
    public boolean hasShadowLayer() { return getShadowLayerRadius() > 0; }

    public Align getTextAlign() { return mAlign; }
    public void setTextAlign(Align a) { mAlign = a == null ? Align.LEFT : a; mP[P_ALIGN] = mAlign.ordinal(); }
    public java.util.Locale getTextLocale() { return mLocales.get(0); }
    public void setTextLocale(java.util.Locale l) {
        if (l == null) throw new IllegalArgumentException("locale cannot be null");
        if (mLocales.size() != 1 || !l.equals(mLocales.get(0))) mLocales = new android.os.LocaleList(l);
    }
    public android.os.LocaleList getTextLocales() { return mLocales; }
    public void setTextLocales(android.os.LocaleList l) {
        if (l == null || l.isEmpty()) throw new IllegalArgumentException("locales cannot be null or empty");
        mLocales = l;
    }
    public float getTextSize() { return f(mP[P_TEXTSIZE]); }
    public void setTextSize(float s) { if (s >= 0) pf(P_TEXTSIZE, s); }
    public float getTextScaleX() { return f(mP[P_SCALEX]); }
    public void setTextScaleX(float s) { pf(P_SCALEX, s); }
    public float getTextSkewX() { return f(mP[P_SKEWX]); }
    public void setTextSkewX(float s) { pf(P_SKEWX, s); }
    public float getLetterSpacing() { return f(mP[P_LSPACE]); }
    public void setLetterSpacing(float s) { pf(P_LSPACE, s); }
    /** What is added to the width of each space: a justified line's. (The features below are kept only: nothing here draws by them.) */
    public float getWordSpacing() { return mWordSpacing; }
    public void setWordSpacing(float s) { mWordSpacing = s; }
    public String getFontFeatureSettings() { return mFontFeatures; }
    public void setFontFeatureSettings(String s) { mFontFeatures = s == null || s.isEmpty() ? null : s; }
    public String getFontVariationSettings() { return mFontVariation; }
    /** The typeface moved along its files' axes, those it has of them (Typeface.meglerVaried); false where it has none, the paint as it was. */
    public boolean setFontVariationSettings(String s) {
        if (s != null && s.isEmpty()) s = null;
        if (java.util.Objects.equals(s, mFontVariation)) return true;
        if (s != null) {
            final Typeface t = (mTypeface == null ? Typeface.DEFAULT : mTypeface).meglerVaried(android.graphics.fonts.FontVariationAxis.fromFontVariationSettings(s));
            if (t == null) return false;
            setTypeface(t);
        }
        mFontVariation = s;
        return true;
    }
    public int getStartHyphenEdit() { return mStartHyphen; }
    public int getEndHyphenEdit() { return mEndHyphen; }
    public void setStartHyphenEdit(int e) { mStartHyphen = e; }
    public void setEndHyphenEdit(int e) { mEndHyphen = e; }
    public Typeface getTypeface() { return mTypeface; }
    public Typeface setTypeface(Typeface t) { mTypeface = t; return t; }
    /** The native face and shader megler.Gfx draws with. */
    public long meglerFace() { return mTypeface == null ? 0 : mTypeface.native_instance; }
    /*
     * The native shader the packet is drawn with. For a shader nothing here can draw (a RuntimeShader), what it holds that can be
     * drawn instead (Shader.meglerFallbackNative), asked now because an app sets its uniforms after giving it to the paint; with
     * nothing, PF_UNDRAWABLE leaves the fill out. Canvas passes the packet and this together, and the packet is read after this.
     */
    public long meglerShader() {
        if (mShader == null) return 0;
        if (!mShader.meglerUndrawable()) return mShader.meglerNative();
        long fallback = mShader.meglerFallbackNative();
        if (fallback != 0) mP[P_FLAGS] &= ~PF_UNDRAWABLE; else mP[P_FLAGS] |= PF_UNDRAWABLE;
        return fallback;
    }
    /* Whether the shader wants the bounds of what is drawn (meglerShader below): a RuntimeShader, whose program is run over them. */
    public boolean meglerShaderWantsBounds() { return mShader != null && mShader.meglerUndrawable(); }
    /*
     * The same for a drawing that covers l, t, r, b of the canvas c, in its coordinates (a stroke's reach is added here),
     * NaN where that is not known (text: the canvas's clip then): a RuntimeShader runs its program over them (mg_agsl.c) and
     * the packet is filled with the picture that makes.
     */
    public long meglerShader(Canvas c, float l, float t, float r, float b) {
        if (!meglerShaderWantsBounds()) return meglerShader();
        float pad = mStyle != Style.FILL ? Math.max(f(mP[P_STROKE]), 1f) * 2 + 1 : 1;   /* a miter can reach past half the width */
        long made = mShader.meglerFallbackNative(c, l - pad, t - pad, r + pad, b + pad);
        if (made != 0) mP[P_FLAGS] &= ~PF_UNDRAWABLE; else mP[P_FLAGS] |= PF_UNDRAWABLE;
        return made;
    }

    public float ascent() { megler.Gfx.txMetrics(mP, meglerFace(), mMetrics); return mMetrics[1]; }
    public float descent() { megler.Gfx.txMetrics(mP, meglerFace(), mMetrics); return mMetrics[2]; }
    public float getFontMetrics(FontMetrics m) {
        float sp = megler.Gfx.txMetrics(mP, meglerFace(), mMetrics);
        if (m != null) { m.top = mMetrics[0]; m.ascent = mMetrics[1]; m.descent = mMetrics[2]; m.bottom = mMetrics[3]; m.leading = mMetrics[4]; }
        return sp;
    }
    public FontMetrics getFontMetrics() { FontMetrics m = new FontMetrics(); getFontMetrics(m); return m; }
    public int getFontMetricsInt(FontMetricsInt m) {
        float sp = megler.Gfx.txMetrics(mP, meglerFace(), mMetrics);
        if (m != null) {
            m.top = (int) Math.floor(mMetrics[0]); m.ascent = Math.round(mMetrics[1]); m.descent = Math.round(mMetrics[2]);
            m.bottom = (int) Math.ceil(mMetrics[3]); m.leading = Math.round(mMetrics[4]);
        }
        return Math.round(sp);
    }
    public FontMetricsInt getFontMetricsInt() { FontMetricsInt m = new FontMetricsInt(); getFontMetricsInt(m); return m; }
    /* The font's own, whatever the text is: what the fonts that stand in for it would add is not known here. */
    public void getFontMetricsInt(CharSequence t, int start, int count, int contextStart, int contextCount, boolean rtl, FontMetricsInt out) {
        if (t == null) throw new IllegalArgumentException("text must not be null");
        metricsOf(t.length(), start, count, contextStart, contextCount, out);
    }
    public void getFontMetricsInt(char[] t, int start, int count, int contextStart, int contextCount, boolean rtl, FontMetricsInt out) {
        if (t == null) throw new IllegalArgumentException("text must not be null");
        metricsOf(t.length, start, count, contextStart, contextCount, out);
    }
    private void metricsOf(int length, int start, int count, int contextStart, int contextCount, FontMetricsInt out) {
        if (start < 0 || start >= length) throw new IllegalArgumentException("start argument is out of bounds.");
        if (count < 0 || start + count > length) throw new IllegalArgumentException("count argument is out of bounds.");
        if (contextStart < 0 || contextStart >= length) throw new IllegalArgumentException("ctxStart argument is out of bounds.");
        if (contextCount < 0 || contextStart + contextCount > length) throw new IllegalArgumentException("ctxCount argument is out of bounds.");
        if (out == null) throw new IllegalArgumentException("outMetrics must not be null.");
        getFontMetricsInt(out);
    }
    public void getFontMetricsForLocale(FontMetrics m) { getFontMetrics(m); }
    public void getFontMetricsIntForLocale(FontMetricsInt m) { getFontMetricsInt(m); }
    public float getFontSpacing() { return getFontMetrics(null); }

    /** How wide the text is, in whole pixels, as Android's says it (it was the exact width here); Layout.getDesiredWidth has the parts of one. */
    public float measureText(String s) { return s == null ? 0 : measureText(s, 0, s.length()); }
    public float measureText(String s, int start, int end) { return (float) Math.ceil(meglerWidth(s, start, end)); }
    public float measureText(CharSequence s, int start, int end) { return measureText(s.toString(), start, end); }
    public float measureText(char[] t, int index, int count) { return measureText(new String(t, index, count)); }
    /** Exactly how wide it is. */
    public float meglerWidth(String s, int start, int end) {
        if (end <= start) return 0;
        if (!meglerEdited()) return megler.Gfx.txMeasure(s, start, end, mP, meglerFace());
        float all = 0;
        for (float x : widths(s.substring(start, end))) all += x;
        return all;
    }

    /** The packet for a text that goes that way. */
    public int[] meglerPacket(boolean rtl) {
        if (!rtl) return mP;
        final int[] p = mP.clone();
        p[P_FLAGS] |= PF_RTL;
        return p;
    }
    /**
     * Whether a text that is drawn or measured as a whole goes from right to left -- not where its letters go, but what stands at its ends and between words of
     * both directions: by its first letter that has a direction, unless the paint says (its BIDI_* flags).
     */
    public boolean meglerRtl(String s, int start, int end) {
        if (mBidiFlags != 2 && mBidiFlags != 3) return (mBidiFlags & 1) != 0;       /* BIDI_LTR, BIDI_RTL, BIDI_FORCE_LTR, BIDI_FORCE_RTL */
        for (int i = start; i < end; ) {
            final int c = s.charAt(i);
            if (c < 0x590) {
                if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= 0xC0 && c != 0xD7 && c != 0xF7) return false;
                i++;
                continue;
            }
            final int whole = s.codePointAt(i), way = Character.getDirectionality(whole);
            if (way == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false;
            if (way == Character.DIRECTIONALITY_RIGHT_TO_LEFT || way == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true;
            i += Character.charCount(whole);
        }
        return mBidiFlags == 3;
    }

    /* What a line broken within a word has before its text and after it (setStartHyphenEdit, setEndHyphenEdit), as minikin has it; a hyphen is the one every font has. */
    private String startHyphen() { return mStartHyphen == START_HYPHEN_EDIT_INSERT_HYPHEN ? "-" : mStartHyphen == START_HYPHEN_EDIT_INSERT_ZWJ ? "\u200D" : ""; }
    private String endHyphen() {
        switch (mEndHyphen) {
            case END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN: case END_HYPHEN_EDIT_INSERT_HYPHEN: return "-";
            case END_HYPHEN_EDIT_INSERT_ARMENIAN_HYPHEN: return "\u058A";
            case END_HYPHEN_EDIT_INSERT_MAQAF: return "\u05BE";
            case END_HYPHEN_EDIT_INSERT_UCAS_HYPHEN: return "\u1400";
            case END_HYPHEN_EDIT_INSERT_ZWJ_AND_HYPHEN: return "\u200D-";
            default: return "";
        }
    }
    /** Whether a text is measured or drawn with more than it has: a line's hyphens, wider spaces. */
    public boolean meglerEdited() { return mStartHyphen != 0 || mEndHyphen != 0 || mWordSpacing != 0; }
    /** A piece of a text with its line's hyphens. */
    public String meglerHyphenated(String s, int start, int end) {
        return mStartHyphen == 0 && mEndHyphen == 0 ? s.substring(start, end)
            : startHyphen() + s.substring(start, mEndHyphen == END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN && end > start ? end - 1 : end) + endHyphen();
    }

    /*
     * The text by its chars. Each has a width, 0 where it belongs to the glyph before it, and megler.Graphemes knows where among them a cursor may
     * stand. The context an app names (contextStart, contextEnd: what of the text round the run its letters' shapes may depend on) is checked, and
     * not used: a run is measured by itself, as Canvas.drawTextRun draws it. How far a character goes on does not depend on the run's direction.
     */
    private float[] widths(String run) {
        final int n = run.length();
        final float[] w = new float[n];
        if (n == 0) return w;
        megler.Gfx.txWidths(run, 0, n, mP, meglerFace(), w);
        /* (A shell may give each half of a pair its half.) */
        for (int i = 1; i < n; i++)
            if (w[i] != 0 && Character.isLowSurrogate(run.charAt(i)) && Character.isHighSurrogate(run.charAt(i - 1))) { w[i - 1] += w[i]; w[i] = 0; }
        if (meglerEdited()) {
            if (mWordSpacing != 0) for (int i = 0; i < n; i++) if (run.charAt(i) == ' ' || run.charAt(i) == 0xA0) w[i] += mWordSpacing;
            final String before = startHyphen(), after = endHyphen();
            if (!before.isEmpty()) w[0] += megler.Gfx.txMeasure(before, 0, before.length(), mP, meglerFace());
            if (!after.isEmpty()) {
                int last = n - 1;
                while (last > 0 && w[last] == 0) last--;
                if (mEndHyphen == END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN) w[last] = 0;
                w[last] += megler.Gfx.txMeasure(after, 0, after.length(), mP, meglerFace());
            }
        }
        return w;
    }
    private megler.Graphemes graphemes(String run) { return new megler.Graphemes(run, widths(run)); }
    private static void asked(Object text) { if (text == null) throw new IllegalArgumentException("text cannot be null"); }

    public float getRunAdvance(CharSequence t, int start, int end, int cs, int ce, boolean rtl, int offset) {
        asked(t);
        if ((cs | start | offset | end | ce | start - cs | offset - start | end - offset | ce - end | t.length() - ce) < 0) throw new IndexOutOfBoundsException();
        return end == start ? 0 : graphemes(android.text.TextUtils.substring(t, start, end)).advance(offset - start);
    }
    public float getRunAdvance(char[] t, int start, int end, int cs, int ce, boolean rtl, int offset) {
        asked(t);
        if ((cs | start | offset | end | ce | start - cs | offset - start | end - offset | ce - end | t.length - ce) < 0) throw new IndexOutOfBoundsException();
        return end == start ? 0 : graphemes(new String(t, start, end - start)).advance(offset - start);
    }
    public int getOffsetForAdvance(CharSequence t, int start, int end, int cs, int ce, boolean rtl, float advance) {
        asked(t);
        if ((cs | start | end | ce | start - cs | end - start | ce - end | t.length() - ce) < 0) throw new IndexOutOfBoundsException();
        return start + graphemes(android.text.TextUtils.substring(t, start, end)).offsetAt(advance);
    }
    public int getOffsetForAdvance(char[] t, int start, int end, int cs, int ce, boolean rtl, float advance) {
        asked(t);
        if ((cs | start | end | ce | start - cs | end - start | ce - end | t.length - ce) < 0) throw new IndexOutOfBoundsException();
        return start + graphemes(new String(t, start, end - start)).offsetAt(advance);
    }
    public float getTextRunAdvances(char[] t, int index, int count, int contextIndex, int contextCount, boolean rtl, float[] advances, int advancesIndex) {
        asked(t);
        if ((index | count | contextIndex | contextCount | advancesIndex | index - contextIndex | contextCount - count
                | contextIndex + contextCount - (index + count) | t.length - (contextIndex + contextCount)
                | (advances == null ? 0 : advances.length - (advancesIndex + count))) < 0) throw new IndexOutOfBoundsException();
        return count == 0 ? 0 : advances(widths(new String(t, index, count)), advances, advancesIndex);
    }
    private static float advances(float[] w, float[] out, int at) {
        float all = 0;
        for (float x : w) all += x;
        if (out != null) System.arraycopy(w, 0, out, at, w.length);
        return all;
    }
    public float getRunCharacterAdvance(CharSequence t, int start, int end, int cs, int ce, boolean rtl, int offset, float[] advances, int advancesIndex) {
        asked(t);
        checkRun(t.length(), start, end, cs, ce, offset, advances, advancesIndex);
        return end == start ? 0 : characterAdvance(android.text.TextUtils.substring(t, start, end), offset - start, advances, advancesIndex, null, null);
    }
    public float getRunCharacterAdvance(CharSequence t, int start, int end, int cs, int ce, boolean rtl, int offset, float[] advances, int advancesIndex,
            RectF bounds, RunInfo info) {
        asked(t);
        checkRun(t.length(), start, end, cs, ce, offset, advances, advancesIndex);
        return end == start ? 0 : characterAdvance(android.text.TextUtils.substring(t, start, end), offset - start, advances, advancesIndex, bounds, info);
    }
    public float getRunCharacterAdvance(CharSequence t, int start, int end, int cs, int ce, boolean rtl, int offset, float[] advances, int advancesIndex,
            RectF bounds) {
        return getRunCharacterAdvance(t, start, end, cs, ce, rtl, offset, advances, advancesIndex, bounds, null);
    }
    public float getRunCharacterAdvance(char[] t, int start, int end, int cs, int ce, boolean rtl, int offset, float[] advances, int advancesIndex,
            RectF bounds) {
        return getRunCharacterAdvance(t, start, end, cs, ce, rtl, offset, advances, advancesIndex, bounds, null);
    }
    public float getRunCharacterAdvance(char[] t, int start, int end, int cs, int ce, boolean rtl, int offset, float[] advances, int advancesIndex) {
        return getRunCharacterAdvance(t, start, end, cs, ce, rtl, offset, advances, advancesIndex, null, null);
    }
    public float getRunCharacterAdvance(char[] t, int start, int end, int cs, int ce, boolean rtl, int offset, float[] advances, int advancesIndex,
            RectF bounds, RunInfo info) {
        asked(t);
        checkRun(t.length, start, end, cs, ce, offset, advances, advancesIndex);
        return end == start ? 0 : characterAdvance(new String(t, start, end - start), offset - start, advances, advancesIndex, bounds, info);
    }
    private static void checkRun(int length, int start, int end, int cs, int ce, int offset, float[] advances, int advancesIndex) {
        if (cs < 0 || ce > length) throw new IndexOutOfBoundsException("Invalid Context Range: " + cs + ", " + ce + " must be in 0, " + length);
        if (start < cs || ce < end) throw new IndexOutOfBoundsException("Invalid start/end range: " + start + ", " + end + " must be in " + cs + ", " + ce);
        if (offset < start || end < offset) throw new IndexOutOfBoundsException("Invalid offset position: " + offset + " must be in " + start + ", " + end);
        if (advances != null && advances.length < advancesIndex - start + end)
            throw new IndexOutOfBoundsException("Given array doesn't have enough space to receive the result, advances.length: " + advances.length
                + " advanceIndex: " + advancesIndex + " needed space: " + (offset - start));
    }
    private float characterAdvance(String run, int offset, float[] advances, int advancesIndex, RectF bounds, RunInfo info) {
        float[] w = widths(run);
        advances(w, advances, advancesIndex);
        megler.Graphemes g = new megler.Graphemes(run, w);
        if (bounds != null) { Rect ink = new Rect(); getTextBounds(run, 0, run.length(), ink); bounds.set(ink); }
        if (info != null) info.setClusterCount(g.count());
        return g.advance(offset);
    }

    /** Where a cursor goes from offset: CURSOR_AFTER and CURSOR_BEFORE by one character as a reader sees them, the others to where one may stand. */
    public int getTextRunCursor(char[] t, int contextStart, int contextLength, boolean rtl, int offset, int option) {
        cursorAsked(t.length, contextStart, contextStart + contextLength, offset, option);
        int at = graphemes(new String(t, contextStart, contextLength)).cursor(offset - contextStart, option);
        return at < 0 ? at : contextStart + at;
    }
    public int getTextRunCursor(CharSequence t, int contextStart, int contextEnd, boolean rtl, int offset, int option) {
        cursorAsked(t.length(), contextStart, contextEnd, offset, option);
        int at = graphemes(android.text.TextUtils.substring(t, contextStart, contextEnd)).cursor(offset - contextStart, option);
        return at < 0 ? at : contextStart + at;
    }
    public int getTextRunCursor(String t, int contextStart, int contextEnd, boolean rtl, int offset, int option) {
        return getTextRunCursor((CharSequence) t, contextStart, contextEnd, rtl, offset, option);
    }
    private static void cursorAsked(int length, int contextStart, int contextEnd, int offset, int option) {
        if ((contextStart | contextEnd | offset | contextEnd - contextStart | offset - contextStart | contextEnd - offset | length - contextEnd | option) < 0
                || option > CURSOR_AT) throw new IndexOutOfBoundsException();
    }

    public int breakText(String s, boolean forwards, float maxWidth, float[] measured) {
        asked(s);
        return breakText(s, 0, s.length(), forwards, maxWidth, measured);
    }
    /** How many chars from the text's start, or from its end (not forwards: a line that loses its beginning), have room in the width. */
    public int breakText(CharSequence s, int start, int end, boolean forwards, float maxWidth, float[] measured) {
        asked(s);
        if ((start | end | end - start | s.length() - end) < 0) throw new IndexOutOfBoundsException();
        if (start == end) return 0;
        String str = s.toString();
        if (!forwards) return breakFromEnd(widths(str.substring(start, end)), maxWidth, measured);
        /* (No further than shows that it does not fit: the text may be long, and is asked again for each of its lines.) */
        float all = 0;
        int n = 0;
        for (int from = start, to; from < end && n == from - start; from = to) {
            to = Math.min(end, from + 256);
            while (to < end && (Character.isLowSurrogate(str.charAt(to)) || str.charAt(to) >= 0x300 && Character.getType(str.charAt(to)) == Character.NON_SPACING_MARK)) to++;
            final float[] w = widths(str.substring(from, to));
            int i = 0;
            while (i < w.length && !(all + w[i] > maxWidth)) all += w[i++];
            n += i;
        }
        if (measured != null && measured.length > 0) measured[0] = all;
        return n;
    }
    private static int breakFromEnd(float[] w, float maxWidth, float[] measured) {
        float all = 0;
        int n = 0;
        for (int i = w.length - 1; i >= 0 && !(all + w[i] > maxWidth); i--) {
            if (w[i] != 0) n = w.length - i;   /* a glyph goes in whole: its first char has the width */
            all += w[i];
        }
        if (measured != null && measured.length > 0) measured[0] = all;
        return n;
    }
    /** A count below 0: as many chars from index on, measured from their end. */
    public int breakText(char[] t, int index, int count, float maxWidth, float[] measured) {
        asked(t);
        int n = Math.abs(count);
        if (index < 0 || t.length - index < n) throw new ArrayIndexOutOfBoundsException();
        return breakText(new String(t, index, n), 0, n, count > 0, maxWidth, measured);
    }
    public int getTextWidths(String s, int start, int end, float[] widths) { megler.Gfx.txWidths(s, start, end, mP, meglerFace(), widths); return end - start; }
    public int getTextWidths(String s, float[] widths) { return getTextWidths(s, 0, s.length(), widths); }
    public int getTextWidths(CharSequence s, int start, int end, float[] widths) { return getTextWidths(s.toString(), start, end, widths); }
    public int getTextWidths(char[] t, int index, int count, float[] widths) { return getTextWidths(new String(t, index, count), widths); }
    public void getTextBounds(String s, int start, int end, Rect bounds) {
        int[] o = new int[4];
        megler.Gfx.txBounds(s, start, end, meglerPacket(meglerRtl(s, start, end)), meglerFace(), o);
        bounds.set(o[0], o[1], o[2], o[3]);
    }
    public void getTextBounds(CharSequence s, int start, int end, Rect bounds) { getTextBounds(s.toString(), start, end, bounds); }
    public void getTextBounds(char[] t, int index, int count, Rect bounds) { getTextBounds(new String(t, index, count), 0, count, bounds); }
    /**
     * The outlines of the glyphs, where drawText(s, start, end, x, y, this) would draw them, the alignment too; the path holds them
     * alone afterwards, filled by WINDING, as the original's does. An app may hand the same path over again and again (Google Maps'
     * legacy renderer, for every label of its map, which it fills and strokes for a halo). Without outlines from the shell: the
     * run's box, ascent to descent.
     */
    public void getTextPath(String s, int start, int end, float x, float y, Path path) {
        if ((start | end | (end - start) | (s.length() - end)) < 0) throw new IndexOutOfBoundsException();
        float[] outlines = megler.Gfx.txPath(s, start, end, x, y, meglerPacket(meglerRtl(s, start, end)), meglerFace());
        if (outlines != null) { path.meglerSetOutlines(outlines); return; }
        float w = measureText(s, start, end), l = mAlign == Align.CENTER ? x - w / 2 : mAlign == Align.RIGHT ? x - w : x;
        path.meglerSetOutlines(new float[0]);
        if (end > start) path.addRect(l, y + ascent(), l + w, y + descent(), Path.Direction.CW);
    }
    public void getTextPath(char[] t, int index, int count, float x, float y, Path path) {
        if ((index | count) < 0 || index + count > t.length) throw new ArrayIndexOutOfBoundsException();
        getTextPath(new String(t, index, count), 0, count, x, y, path);
    }
    /**
     * Whether the text is one character -- an emoji with all that is joined to it too -- that some font has. (Always so until now: an app with emoji of
     * its own, for those newer than the phone, had none of them drawn, and there was an empty box.) Android looks at how many glyphs the text makes; here
     * several that are drawn as one are known by being no wider: Windows makes a family out of its members, each a glyph.
     */
    public boolean hasGlyph(String s) {
        final int n = s.length();
        int all = 0, first = 0;
        for (int i = 0, c; i < n; i += Character.charCount(c)) {
            c = s.codePointAt(i);
            /* (Half of a pair, and a look without what it is of.) */
            if (Character.isBmpCodePoint(c) && Character.isSurrogate((char) c) || i == 0 && (c >= 0xFE00 && c <= 0xFE0F || c >= 0xE0100 && c <= 0xE01EF)) return false;
            if (i == 0) first = c;
            all++;
        }
        if (n == 0 || megler.Gfx.txMissing(s, 0, n, mP, meglerFace()) > 0) return false;
        if (all == 1) return true;
        float one = measureText(s, 0, Character.charCount(first));
        if (megler.Backspace.emoji(first)) one = Math.max(one, measureText("\uD83D\uDE00"));
        return measureText(s) <= one * 1.25f;
    }
    public float getUnderlinePosition() { return getTextSize() / 9; }
    public float getUnderlineThickness() { return getTextSize() / 18; }
    public float getStrikeThruPosition() { return -getTextSize() * 0.3f; }
    public float getStrikeThruThickness() { return getTextSize() / 18; }
    /**
     * Whether a text measures the same with both: the font, its size and shape, and what is between the letters. Not the colour, as here once: a
     * PrecomputedText made with a view's paint was refused by the view when it had got another colour since.
     */
    public boolean equalsForTextMeasurement(Paint o) {
        if (o == this) return true;
        int shape = FAKE_BOLD_TEXT_FLAG | LINEAR_TEXT_FLAG | SUBPIXEL_TEXT_FLAG;
        return mP[P_TEXTSIZE] == o.mP[P_TEXTSIZE] && mP[P_SCALEX] == o.mP[P_SCALEX] && mP[P_SKEWX] == o.mP[P_SKEWX] && mP[P_LSPACE] == o.mP[P_LSPACE]
            && face(mTypeface) == face(o.mTypeface) && (mFlags & shape) == (o.mFlags & shape) && mWordSpacing == o.mWordSpacing && mElegant == o.mElegant
            && mStartHyphen == o.mStartHyphen && mEndHyphen == o.mEndHyphen && java.util.Objects.equals(mFontFeatures, o.mFontFeatures)
            && java.util.Objects.equals(mFontVariation, o.mFontVariation) && mLocales.equals(o.mLocales);
    }
    private static long face(Typeface t) { return (t == null ? Typeface.DEFAULT : t).native_instance; }
    public int mBidiFlags = BIDI_DEFAULT_LTR;
    public int getBidiFlags() { return mBidiFlags; }
    public void setBidiFlags(int flags) {
        if ((flags & ~7) != 0) throw new IllegalArgumentException("unknown bidi flag: " + flags);
        mBidiFlags = flags;
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final int AUTO_HINTING_TEXT_FLAG = 2048;
    public static final int BIDI_DEFAULT_LTR = 2;
    public static final int BIDI_DEFAULT_RTL = 3;
    public static final int BIDI_FORCE_LTR = 4;
    public static final int BIDI_FORCE_RTL = 5;
    public static final int BIDI_LTR = 0;
    public static final int BIDI_RTL = 1;
    public static final int CURSOR_AFTER = 0;
    public static final int CURSOR_AT = 4;
    public static final int CURSOR_AT_OR_AFTER = 1;
    public static final int CURSOR_AT_OR_BEFORE = 3;
    public static final int CURSOR_BEFORE = 2;
    public static final long DEPRECATE_UI_FONT = 279646685L;
    public static final long DEPRECATE_UI_FONT_ENFORCE = 349519475L;
    public static final int DEV_KERN_TEXT_FLAG = 256;
    public static final int DIRECTION_LTR = 0;
    public static final int DIRECTION_RTL = 1;
    public static final int END_HYPHEN_EDIT_INSERT_ARMENIAN_HYPHEN = 3;
    public static final int END_HYPHEN_EDIT_INSERT_HYPHEN = 2;
    public static final int END_HYPHEN_EDIT_INSERT_MAQAF = 4;
    public static final int END_HYPHEN_EDIT_INSERT_UCAS_HYPHEN = 5;
    public static final int END_HYPHEN_EDIT_INSERT_ZWJ_AND_HYPHEN = 6;
    public static final int END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN = 1;
    public static final int LCD_RENDER_TEXT_FLAG = 512;
    public static final int START_HYPHEN_EDIT_INSERT_HYPHEN = 1;
    public static final int START_HYPHEN_EDIT_INSERT_ZWJ = 2;
    public static final int TEXT_RUN_FLAG_LEFT_EDGE = 8192;
    public static final int TEXT_RUN_FLAG_RIGHT_EDGE = 16384;
    public static final int VERTICAL_TEXT_FLAG = 4096;
    public java.lang.String getFontVariationOverride() { return (java.lang.String) megler.Fill.get(meglerFill, "FontVariationOverride"); }
    public long getNativeInstance() { return 0L; }
    public void setCompatibilityScaling(float p0) {}
    public void setFontVariationOverride(java.lang.String p0) { meglerFill = megler.Fill.put(meglerFill, "FontVariationOverride", p0); }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class RunInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public RunInfo() {}
        public int getClusterCount() { return (meglerProps.get("ClusterCount") instanceof Integer ? (Integer) meglerProps.get("ClusterCount") : 0); }
        public void setClusterCount(int p0) { meglerProps.put("ClusterCount", Integer.valueOf(p0)); }
    }
    // ---- end of generated nested classes
}

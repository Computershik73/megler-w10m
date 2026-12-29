package android.graphics.fonts;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * A font file and the style it is used as (AndroidX loads an app's res/font files through this on Android 10 and later). The file is a megler.FontFace: its bytes are read when its style is asked
 * for or something is drawn with it, and the same file is one face.
 */
public final class Font {
    private final megler.FontFace mSource;
    private final ByteBuffer mBuffer;                       /* the bytes it was made of, where the app gave them */
    private final File mFile;
    private final FontStyle mStyle;
    private final int mTtc;
    private final String mVariation;
    private android.graphics.Typeface mFace;

    Font(megler.FontFace source, ByteBuffer buffer, File file, FontStyle style, int ttc, String variation) {
        mSource = source;
        mBuffer = buffer;
        mFile = file;
        mStyle = style;
        mTtc = ttc;
        mVariation = variation;
    }
    public Font(long p0) { this(null, null, null, new FontStyle(), 0, null); }

    /** Megler: the font file's bytes. */
    public byte[] meglerData() { return mSource != null ? mSource.bytes() : null; }
    android.graphics.Typeface.Part meglerPart() { return android.graphics.Typeface.Part.of(mSource, mTtc, getAxes(), mStyle.getWeight(), mStyle.getSlant()); }
    public ByteBuffer getBuffer() {
        if (mBuffer != null) return (ByteBuffer) mBuffer.asReadOnlyBuffer().rewind();
        final byte[] d = meglerData();
        if (d == null) return null;
        final ByteBuffer b = ByteBuffer.allocateDirect(d.length);
        b.put(d).rewind();
        return b.asReadOnlyBuffer();
    }
    public File getFile() { return mFile; }
    public FontStyle getStyle() { return mStyle; }
    public int getTtcIndex() { return mTtc; }
    public FontVariationAxis[] getAxes() { return mVariation == null || mVariation.isEmpty() ? null : FontVariationAxis.fromFontVariationSettings(mVariation); }
    public android.os.LocaleList getLocaleList() { return android.os.LocaleList.getEmptyLocaleList(); }
    public int getSourceIdentifier() { return System.identityHashCode(mSource); }
    public long getNativePtr() { return face().native_instance; }
    public boolean paramEquals(Font f) { return f != null && f.mStyle.equals(mStyle) && f.mTtc == mTtc && java.util.Objects.equals(f.mVariation, mVariation) && f.mSource == mSource; }
    public float getGlyphBounds(int glyph, android.graphics.Paint p, android.graphics.RectF out) { if (out != null) out.setEmpty(); return 0f; }
    public void getMetrics(android.graphics.Paint p, android.graphics.Paint.FontMetrics m) {
        android.graphics.Paint q = new android.graphics.Paint(p); q.setTypeface(face()); q.getFontMetrics(m);
    }
    public static java.util.Set getAvailableFonts() { return new java.util.HashSet(); }

    /** The face this font draws with, in its style. */
    synchronized android.graphics.Typeface face() {
        if (mFace == null) {
            mFace = mSource == null ? null : android.graphics.Typeface.meglerOf(new android.graphics.Typeface.Part[] { meglerPart() }, mStyle.getWeight(), mStyle.getSlant() == FontStyle.FONT_SLANT_ITALIC);
            if (mFace == null) mFace = android.graphics.Typeface.DEFAULT;
        }
        return mFace;
    }
    @Override public boolean equals(Object o) { return o instanceof Font && paramEquals((Font) o); }
    @Override public int hashCode() { return getSourceIdentifier() * 31 + mStyle.hashCode(); }

    public static final class Builder {
        private megler.FontFace mSource;
        private ByteBuffer mBuffer;
        private File mFile;
        private IOException mError;
        private int mWeight = -1, mSlant = -1, mTtc;
        private String mVariation;

        public Builder(ByteBuffer b) {
            if (b == null) throw new NullPointerException("buffer can not be null");
            if (!b.isDirect()) throw new IllegalArgumentException("Only direct buffer can be used as the source of font data.");
            mBuffer = b.duplicate();
            mBuffer.rewind();
            mSource = megler.FontFace.ofBytes(mBuffer.slice());
        }
        public Builder(ByteBuffer b, File f, String localeList) { this(b); mFile = f; }
        public Builder(File f) {
            if (f == null) throw new NullPointerException("path can not be null");
            mFile = f;
            try { mSource = megler.FontFace.ofFile(f.getPath()); } catch (IOException e) { mError = e; }
        }
        public Builder(File f, String localeList) { this(f); }
        public Builder(android.os.ParcelFileDescriptor fd) { this(fd, 0, -1); }
        public Builder(android.os.ParcelFileDescriptor fd, long offset, long size) {
            try {
                mSource = megler.FontFace.ofDescriptor(fd.getFileDescriptor(), offset, size);
            } catch (IOException e) { mError = e; }
        }
        public Builder(android.content.res.AssetManager am, String path) { this(am, path, true, 0); }
        public Builder(android.content.res.AssetManager am, String path, boolean isAsset, int cookie) {
            java.util.Objects.requireNonNull(am);
            java.util.Objects.requireNonNull(path);
            mSource = isAsset ? am.meglerFont(path) : am.meglerFont(cookie, path);
        }
        public Builder(android.content.res.Resources res, int id) {
            java.util.Objects.requireNonNull(res);
            android.util.TypedValue v = new android.util.TypedValue();
            res.getValue(id, v, true);
            String file = v.string == null ? null : v.string.toString();
            if (file == null || file.endsWith(".xml")) { mError = new IOException("Font resource " + Integer.toHexString(id) + " is not a font file"); return; }
            mSource = res.meglerFont(file, id);
            mLater = true;
        }
        public Builder(Font f) { mSource = f.mSource; mBuffer = f.mBuffer; mFile = f.mFile; mWeight = f.mStyle.getWeight(); mSlant = f.mStyle.getSlant(); mTtc = f.mTtc; mVariation = f.mVariation; }

        public static ByteBuffer createBuffer(android.content.res.AssetManager am, String path, boolean isAsset, int cookie) throws IOException {
            final byte[] d = (isAsset ? am.meglerFont(path) : am.meglerFont(cookie, path)).bytes();
            if (d == null) throw new java.io.FileNotFoundException(path);
            final ByteBuffer b = ByteBuffer.allocateDirect(d.length);
            b.put(d).rewind();
            return b;
        }
        public Builder setWeight(int w) {
            if (w < FontStyle.FONT_WEIGHT_MIN || w > FontStyle.FONT_WEIGHT_MAX) throw new IllegalArgumentException("weight value must be [" + FontStyle.FONT_WEIGHT_MIN + ", " + FontStyle.FONT_WEIGHT_MAX + "]");
            mWeight = w;
            return this;
        }
        public Builder setSlant(int s) { mSlant = s; return this; }
        public Builder setTtcIndex(int i) { mTtc = i; return this; }
        public Builder setFontVariationSettings(String s) { mVariation = s; return this; }
        public Builder setFontVariationSettings(FontVariationAxis[] axes) { mVariation = axes == null ? null : FontVariationAxis.toFontVariationSettings(axes); return this; }
        /* (A resource whose style the app says is not read until something is drawn with it: a family has a dozen files, of which an app draws with two.) */
        private boolean mLater;
        /** (The weight and the slant are the file's own where they are not given; a file that is no font has none.) */
        public Font build() throws IOException {
            if (mError != null) throw mError;
            final FontVariationAxis[] axes = mVariation == null || mVariation.isEmpty() ? null : FontVariationAxis.fromFontVariationSettings(mVariation);
            if (mSource == null || !(mLater && mWeight >= 0 && mSlant >= 0 && mTtc == 0) && !(mTtc == 0 ? mSource : mSource.at(mTtc, null)).isFont()) throw new IOException("Failed to read font contents");
            if (mWeight < 0) mWeight = Math.max(FontStyle.FONT_WEIGHT_MIN, Math.min(FontStyle.FONT_WEIGHT_MAX, (int) megler.FontFace.said(axes, "wght", mSource.at(mTtc, null).weight())));
            if (mSlant < 0) mSlant = megler.FontFace.said(axes, "ital", mSource.at(mTtc, null).italic() ? 1 : 0) == 1 ? FontStyle.FONT_SLANT_ITALIC : FontStyle.FONT_SLANT_UPRIGHT;
            return new Font(mSource, mBuffer, mFile, new FontStyle(mWeight, mSlant), mTtc, mVariation);
        }
    }
}

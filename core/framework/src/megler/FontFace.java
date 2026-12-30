package megler;

import android.graphics.fonts.FontVariationAxis;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.function.Supplier;

/**
 * A font file of an app's: an asset, a resource, a file, bytes. What style it says it is of is read when it is asked for, and its face is made when something is first drawn with it: the shell
 * copies the bytes for a face and never frees it, so the same file is one face however often an app opens it (one that makes a typeface for each view of a list did so for every row).
 *
 * A file with axes (a variable font) at a place of them is a FontFace of its own (at), whose file the core makes (core/src/drivers/mg_font_vary.h). At its usual place too: where the shell's text
 * layer knows axes itself (DirectWrite since Windows 10 1709), such a file is a family of its named places to it, the thinnest first.
 */
public final class FontFace {
    private static final HashMap<String, FontFace> sAll = new HashMap<>();
    /** What it is known by. */
    public final String name;
    private final Supplier<byte[]> mBytes;                              /* where its bytes are had from, of an asset or a resource */
    private ByteBuffer mHeld;                                           /* else its bytes, the app's or a view of the file, until the shell has them */
    private java.lang.ref.SoftReference<byte[]> mLast;                  /* (those last asked for: its face is most often made next) */
    private final String mFile;
    /* An APK's file: the APK's number and its name there (ofApk), as long as its bytes are not known to be had only one by one. The core keeps those of a big one, inflated once for all starts. */
    private int mApk;
    private String mInApk;
    private boolean mKept;
    private long mFace;
    private boolean mRead, mFont, mItalic, mStuck;
    private int mWeight = 400, mFonts = 1;
    /* Its axes: the tags, and each one's least, usual and most. */
    private int[] mAxes = {};
    private float[] mEnds = {};
    /* The file this one was made of, and where on the axes it is of that; null for a file as it is. */
    private FontFace mOf;
    private float[] mPlace;
    private int mIndex;
    /* What was made of this one (at). A face is never freed, and an app may move along an axis picture by picture: past so many of them the nearest one there is stands for the next. */
    private static final int PLACES = 32;
    private ArrayList<FontFace> mPlaces;

    private FontFace(String name, Supplier<byte[]> bytes, ByteBuffer held, String file) { this.name = name; mBytes = bytes; mHeld = held; mFile = file; }
    /** The one of that name, whose bytes are had from there each time (null: they cannot be had). */
    public static FontFace of(String key, Supplier<byte[]> bytes) { return of(key, bytes, null, null); }
    private static FontFace of(String key, Supplier<byte[]> bytes, ByteBuffer held, String file) {
        synchronized (sAll) {
            FontFace f = sAll.get(key);
            if (f == null) sAll.put(key, f = new FontFace(key, bytes, held, file));
            return f;
        }
    }
    /**
     * A font file of an APK's, an asset or a resource. A big one is inflated once and kept in the app's code_cache for its next starts (Gfx.fontOfApk), and read where it is kept; `bytes` where
     * there is none such.
     */
    public static FontFace ofApk(int apk, String inApk, Supplier<byte[]> bytes) {
        final FontFace f = of(apk + ":" + inApk, bytes);
        synchronized (f) { if (!f.mRead && f.mInApk == null) { f.mApk = apk; f.mInApk = inApk; } }
        return f;
    }
    private synchronized void keep() {
        if (mInApk == null || mKept) return;
        int apk = Native.apkFileLength(mApk, mInApk) >= 0 ? mApk : -1;
        /* (Of the app's own base: a split of its may hold it.) */
        if (apk < 0 && mApk == 0) for (int k = 2, end = android.content.res.Resources.meglerSplitsEnd(); k < end && apk < 0; k++) if (Native.apkFileLength(k, mInApk) >= 0) apk = k;
        mHeld = apk < 0 ? null : Gfx.fontOfApk(apk, mInApk);
        mKept = mHeld != null;
        if (mKept) mApk = apk; else mInApk = null;
    }
    /** Bytes the app has, and leaves as they are. */
    public static FontFace ofBytes(ByteBuffer all) { return of(sums(all), null, all, null); }
    /** A file of the app's storage. */
    public static FontFace ofFile(String path) throws java.io.IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(path)) { return ofDescriptor(in.getFD(), 0, -1); }
    }
    /**
     * A font file open on a descriptor, which stays its owner's: `size` bytes from `offset` on (-1: to its end), through a view of it, so that it may go meanwhile (AndroidX deletes the file
     * it wrote a font to before the font is drawn with). Google Play services hand Gmail its Google Sans Flex so, 4 MB, once for each of some sixty styles.
     */
    public static FontFace ofDescriptor(java.io.FileDescriptor fd, long offset, long size) throws java.io.IOException {
        final java.nio.channels.FileChannel ch = new java.io.FileInputStream(fd).getChannel();
        final long all = ch.size(), n = size >= 0 ? size : all - offset;
        if (offset < 0 || n < 0 || offset + n > all) throw new java.io.IOException("Font data is not in the file: " + n + " bytes from " + offset + " on, of " + all);
        final ByteBuffer view = ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, offset, n);
        String path = null;
        if (offset == 0 && n == all) {
            try { path = android.system.Os.readlink("/proc/self/fd/" + Fd.of(fd)); } catch (android.system.ErrnoException e) { /* (none to be had: its bytes) */ }
        }
        return of(sums(view), null, view, path);
    }
    /*
     * Bytes known again by what they are: all of a small font's, of a big one's its first, middle and last ones -- a font's head has the sums of all its tables. So one file under many names is one
     * face, and the next one written under a name (a time to the second, the same length) another.
     */
    private static String sums(ByteBuffer d) {
        final java.util.zip.CRC32 a = new java.util.zip.CRC32();
        final java.util.zip.Adler32 b = new java.util.zip.Adler32();
        final int n = d.capacity(), piece = 1 << 16;
        for (int from : n <= 16 * piece ? new int[] { 0 } : new int[] { 0, n / 2, n - piece }) {
            final ByteBuffer some = d.duplicate();
            some.limit(n <= 16 * piece ? n : from + piece).position(from);
            a.update(some.duplicate());
            b.update(some);
        }
        return "bytes:" + n + ":" + a.getValue() + ":" + b.getValue();
    }

    /** The file's bytes; null where they cannot be had (any more: the shell has them, and the file is gone). */
    public synchronized byte[] bytes() {
        byte[] d = mLast != null ? mLast.get() : null;
        if (d != null) return d;
        keep();
        if (mHeld != null) {
            d = new byte[mHeld.capacity()];
            final ByteBuffer all = mHeld.duplicate();
            all.clear();
            all.get(d);
        } else if (mBytes != null) {
            try { d = mBytes.get(); } catch (RuntimeException e) { d = null; /* (there is no such file) */ }
        } else if (mFile != null) {
            d = android.graphics.Typeface.meglerRead(new java.io.File(mFile));
            if (d != null && !name.equals(sums(ByteBuffer.wrap(d)))) d = null;
        }
        if (d != null) mLast = new java.lang.ref.SoftReference<>(d);
        return d;
    }
    /** Whether it is a font at all, by its head. */
    public boolean isFont() { look(); return mFont; }
    /** The weight and the slant the file says it has (its table OS/2). */
    public int weight() { look(); return mWeight; }
    public boolean italic() { look(); return mItalic; }
    /** Its face; 0 where the shell cannot draw with it. */
    public synchronized long face() {
        if (mFace != 0) return mFace;
        look();
        if (!mFont) return 0;
        if ((mAxes.length != 0 || mFonts > 1) && mOf == null) return mFace = placed(0, usual()).face();
        /* (Of a file still at its place the shell reads no more than it draws with, and nothing of it is brought here: Gfx.tfFromFile.) */
        if (mFile != null && same()) mFace = Gfx.tfFromFile(mFile);
        if (mKept) mFace = Gfx.tfFromApk(mApk, mInApk);
        if (mFace == 0) {
            final byte[] d = bytes();
            if (d != null) mFace = Gfx.tfFromData(d);
        }
        if (mFace != 0) { if (!mKept) mHeld = null; mLast = null; }
        return mFace;
    }
    private boolean same() {
        try (java.io.FileInputStream in = new java.io.FileInputStream(mFile)) {
            final java.nio.channels.FileChannel ch = in.getChannel();
            return name.equals(sums(ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, ch.size())));
        } catch (java.io.IOException | RuntimeException e) { return false; }
    }

    private FontFace base() { return mOf != null ? mOf : this; }
    /** Which font of a collection it is. */
    public int index() { return mIndex; }
    /** Whether it has axes that cannot be followed: its outlines are PostScript's (CFF2). */
    public boolean stuck() { final FontFace f = base(); f.look(); return f.mStuck; }
    /** Whether it has that axis. */
    public boolean hasAxis(int tag) {
        final FontFace f = base();
        f.look();
        for (int t : f.mAxes) if (t == tag) return true;
        return false;
    }
    /**
     * The index'th font of the file, moved along its axes: where `axes` says for those the font has, elsewhere where this one is. This one itself where that is the file as it is; one that is no
     * font (isFont) where the file has not so many.
     */
    public FontFace at(int index, FontVariationAxis[] axes) {
        final FontFace of = base();
        of.look();
        if (!of.mFont) return of;
        if (index < 0 || index >= of.mFonts) return of(of.name + "#" + index, null, null, null);
        final float[] place = mPlace != null ? mPlace.clone() : of.usual();
        boolean usual = true;
        for (int i = 0; i < place.length; i++) {
            if (axes != null) for (FontVariationAxis a : axes)
                if (a.getOpenTypeTagValue() == of.mAxes[i]) place[i] = Math.max(of.mEnds[3 * i], Math.min(of.mEnds[3 * i + 2], a.getStyleValue()));
            usual &= place[i] == of.mEnds[3 * i + 1];
        }
        return usual && of.mFonts == 1 ? of : of.placed(index, place);
    }
    private float[] usual() {
        final float[] place = new float[mAxes.length];
        for (int i = 0; i < place.length; i++) place[i] = mEnds[3 * i + 1];
        return place;
    }
    private synchronized FontFace placed(int index, float[] place) {
        FontFace near = null;
        double least = Double.MAX_VALUE;
        if (mPlaces == null) mPlaces = new ArrayList<>();
        for (FontFace f : mPlaces) {
            if (f.mIndex != index) continue;
            double d = 0;
            for (int i = 0; i < place.length; i++) d += Math.abs(f.mPlace[i] - place[i]) / Math.max(1e-6, mEnds[3 * i + 2] - mEnds[3 * i]);
            if (d < least) { least = d; near = f; }
        }
        if (near != null && (least == 0 || mPlaces.size() >= PLACES)) return near;
        final FontFace f = of(name + "#" + index + java.util.Arrays.toString(place), () -> {
            final byte[] d = bytes(), made = d == null ? null : Gfx.tfAt(d, index, mAxes, place);
            return made != null ? made : index == 0 ? d : null;
        }, null, null);
        f.mOf = this;
        f.mPlace = place;
        f.mIndex = index;
        mPlaces.add(f);
        return f;
    }
    /** What style settings say a font is of, as Android takes them (FontFileUtil.analyzeStyle): the value of that axis, `otherwise` where they do not name it. */
    public static float said(FontVariationAxis[] axes, String tag, float otherwise) {
        if (axes != null) for (FontVariationAxis a : axes) if (tag.equals(a.getTag())) otherwise = a.getStyleValue();
        return otherwise;
    }

    /* Some bytes of the file from a place on. */
    private interface At { byte[] get(long from, int n) throws java.io.IOException; }
    private synchronized void look() {
        if (mRead) return;
        mRead = true;
        keep();
        final byte[] d = mHeld == null ? bytes() : null;
        final ByteBuffer all = d != null ? ByteBuffer.wrap(d) : mHeld;
        if (all == null) return;
        try {
            read((from, n) -> {
                final byte[] b = new byte[n];
                final ByteBuffer some = all.duplicate();
                some.clear().position((int) from);
                some.get(b);
                return b;
            });
        } catch (java.io.IOException | RuntimeException e) { /* what it had said by then */ }
    }
    private void read(At f) throws java.io.IOException {
        long at = 0;
        byte[] b = f.get(0, 16);
        if (i32(b, 0) == 0x74746366) {                                                        /* "ttcf", a collection: the first of its fonts */
            mFonts = Math.max(1, i32(b, 8));
            b = f.get(at = i32(b, 12) & 0xffffffffL, 12);
        }
        final int kind = i32(b, 0), n = u16(b, 4);
        if (kind != 0x00010000 && kind != 0x4f54544f && kind != 0x74727565) return;           /* TrueType, "OTTO", "true" */
        final byte[] tables = f.get(at + 12, 16 * n);
        mFont = n > 0;
        boolean outlines = false, letters = false;
        for (int i = 0; i < n; i++) {
            final int tag = i32(tables, 16 * i);
            outlines |= tag == 0x676c7966;                                                      /* "glyf" */
            if (tag != 0x636d6170) continue;                                                    /* "cmap" */
            final long from = i32(tables, 16 * i + 8) & 0xffffffffL;
            final int count = u16(f.get(from, 4), 2);
            b = f.get(from + 4, 8 * count);
            for (int k = 0; k < count; k++) {
                final int platform = u16(b, 8 * k), encoding = u16(b, 8 * k + 2);
                letters |= platform < 2 || platform == 3 && (encoding < 2 || encoding == 10);   /* Unicode's, a Mac's, Windows' (its symbols too) */
            }
        }
        /* (One that has no letter by any code it is asked for is no font, and an app that is told so shows its text in another.) */
        if (!letters) { mFont = false; return; }
        for (int i = 0; i < n; i++) {
            final long table = i32(tables, 16 * i + 8) & 0xffffffffL;
            switch (i32(tables, 16 * i)) {
            case 0x4f532f32:                                                                    /* "OS/2" */
                b = f.get(table, 64);
                if (u16(b, 4) > 0) mWeight = Math.min(1000, u16(b, 4));
                mItalic = (u16(b, 62) & 1) != 0;
                break;
            case 0x66766172: {                                                                  /* "fvar" */
                b = f.get(table, 16);
                final int count = u16(b, 8), size = u16(b, 10);
                b = f.get(table + u16(b, 4), count * size);
                final int[] tags = new int[count];
                final float[] ends = new float[3 * count];
                for (int k = 0; k < count; k++) {
                    tags[k] = i32(b, size * k);
                    for (int e = 0; e < 3; e++) ends[3 * k + e] = i32(b, size * k + 4 + 4 * e) / 65536f;
                }
                mStuck = count > 0 && !outlines;
                if (mStuck) break;
                mAxes = tags;
                mEnds = ends;
                break;
            }
            }
        }
    }
    private static int u16(byte[] d, int at) { return (d[at] & 0xff) << 8 | d[at + 1] & 0xff; }
    private static int i32(byte[] d, int at) { return u16(d, at) << 16 | u16(d, at + 2); }
}

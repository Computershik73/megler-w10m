// Overlay of core/framework/src/android/graphics/BitmapFactory.java (tools/build-framework.sh).
// It differs in decodeFile, which caught IOException alone: a null path (Drawable.createFromPath(null), as Sberbank calls it
// from a coroutine) threw a NullPointerException out of it: a fatal exception on the phone (FATAL EXCEPTION, DefaultDispatcher). Android's
// catches any exception there, says it in the log and answers null.
// And in Options.inBitmap, which the original never looked at: a decode now goes into the bitmap given there and hands that
// same bitmap back, as Android's does. Fresco -- the pictures of Facebook's apps, of React Native's Image and of Aliucord's
// Discord -- decodes every still picture into a bitmap of its pool and throws an IllegalStateException when the bitmap that
// comes back is another one: no avatar, photo or preview of theirs was ever shown (Facebook's log: "onProducerFinishWithFailure
// ... stage: DecodeProducer ... java.lang.IllegalStateException"). And a JPEG asked for as RGB_565 is RGB_565, as on Android.
// (mime, configOf and reusable are BitmapRegionDecoder's too.)
// And in what a picture says beside its pixels: a compiled nine-patch's parts, padding and insets go with the bitmap (NinePatch.Parts), scaled as
// the picture is; the padding asked for is given; a bitmap has the density its options say; decodeResourceStream scales by the value's density.
// And in the picture's alpha, which is its header's: a photograph has none, and an app that keeps it again makes a JPEG of it, not a PNG.
// And in a gray picture asked for as ALPHA_8, which is the mask its light parts are (gray, masked).
package android.graphics;

import java.io.InputStream;

/** Decoding through ImageIO (PNG, JPEG, WebP, GIF, BMP, HEIF). */
public class BitmapFactory {
    public static class Options {
        public boolean inJustDecodeBounds, inMutable = false, inScaled = true, inDither, inPurgeable, inInputShareable, inPreferQualityOverSpeed, inPremultiplied = true;
        public int inSampleSize = 1, inDensity, inTargetDensity, inScreenDensity;
        public Bitmap.Config inPreferredConfig = Bitmap.Config.ARGB_8888;
        public Bitmap inBitmap;
        public byte[] inTempStorage;
        public ColorSpace inPreferredColorSpace;
        public int outWidth, outHeight;
        public String outMimeType;
        public Bitmap.Config outConfig;
        public ColorSpace outColorSpace;
        public boolean mCancel;
        public void requestCancelDecode() { mCancel = true; }
    }
    static String mime(byte[] d, int o) {
        if (d.length - o > 4 && (d[o] & 255) == 0x89 && d[o + 1] == 'P') return "image/png";
        if (d.length - o > 3 && (d[o] & 255) == 0xFF && (d[o + 1] & 255) == 0xD8) return "image/jpeg";
        if (d.length - o > 12 && d[o] == 'R' && d[o + 8] == 'W') return "image/webp";
        if (d.length - o > 3 && d[o] == 'G' && d[o + 1] == 'I') return "image/gif";
        return "image/png";
    }
    /* The config a decoded picture has: ARGB_8888 (the pixels are kept so whatever the config), but RGB_565 for one without
       alpha when the app asks for that, as Android's decoder gives it (its bytes then count two a pixel). */
    static Bitmap.Config configOf(Options o, boolean alpha) {
        return o != null && o.inPreferredConfig == Bitmap.Config.RGB_565 && !alpha ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
    }
    /*
     * Whether a picture is gray alone, by its header: a PNG of nothing but gray with no colour named transparent, a JPEG of one component.
     * Where an app asks for ALPHA_8 Android decodes such a one into just that, its brightness the bitmap's alpha (BitmapFactory.cpp takes kGray_8 for
     * kAlpha_8), and any other picture as if nothing had been asked. WhatsApp keeps the icons of its bars and buttons so (ic_home_tab_chats_filled_alpha8
     * and 41 more, PNGs of 4 and 8 bits of gray) and colours them with a SRC_IN filter: given as the opaque gray pictures they are, each was a square
     * of that colour (a BlackBerry Passport, 0.1.0.78).
     */
    static boolean gray(byte[] d, int o, int length) {
        final int end = Math.min(d.length, o + length);
        if (end - o > 33 && (d[o] & 255) == 0x89 && d[o + 1] == 'P') {
            if (d[o + 25] != 0) return false;
            for (int p = o + 8; p + 8 <= end; ) {
                final int n = (d[p] & 255) << 24 | (d[p + 1] & 255) << 16 | (d[p + 2] & 255) << 8 | d[p + 3] & 255;
                if (d[p + 4] == 't' && d[p + 5] == 'R') return false;
                if (d[p + 4] == 'I' && d[p + 5] == 'D' || n < 0 || n > end - p - 12) break;
                p += 12 + n;
            }
            return true;
        }
        if (end - o > 4 && (d[o] & 255) == 0xFF && (d[o + 1] & 255) == 0xD8)
            for (int p = o + 2; p + 10 <= end && (d[p] & 255) == 0xFF; ) {
                final int m = d[p + 1] & 255;
                if (m == 0xFF) { p++; continue; }
                if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return d[p + 9] == 1;
                p += 2 + ((d[p + 2] & 255) << 8 | d[p + 3] & 255);
            }
        return false;
    }
    /* A decoded gray picture made that mask: its brightness its alpha, and no colour. */
    private static void masked(long n, int w, int h) {
        final int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            megler.Gfx.bmPixels(n, row, 0, w, 0, y, w, 1, false);
            for (int x = 0; x < w; x++) row[x] <<= 24;
            megler.Gfx.bmPixels(n, row, 0, w, 0, y, w, 1, true);
        }
    }
    /* The bitmap a decode goes into (Options.inBitmap), as Android takes it: a recycled one refused, an immutable one passed
       over (said once) for a new bitmap. */
    private static boolean sImmutableSaid;
    static Bitmap reusable(Options o) {
        Bitmap b = o != null ? o.inBitmap : null;
        if (b != null && b.getConfig() == Bitmap.Config.HARDWARE) throw new IllegalArgumentException("Bitmaps with Config.HARDWARE are always immutable");
        if (b != null && b.isRecycled()) throw new IllegalArgumentException("Cannot reuse a recycled Bitmap");
        if (o != null && o.inMutable && o.inPreferredConfig == Bitmap.Config.HARDWARE)
            throw new IllegalArgumentException("Bitmaps with Config.HARDWARE cannot be decoded into - they are immutable");
        if (b == null) return null;
        if (!b.isMutable()) {
            if (!sImmutableSaid) { sImmutableSaid = true; android.util.Log.w("BitmapFactory", "Unable to reuse an immutable bitmap as an image decoder target."); }
            return null;
        }
        return b;
    }
    public static Bitmap decodeByteArray(byte[] data, int offset, int length, Options o) { return decode(data, offset, length, null, o); }
    /** Megler: decodeStream of a file's bytes, which its reader has (megler.ResInflate's pictures). */
    public static Bitmap meglerDecode(byte[] data, Rect outPadding, Options o) { return decode(data, 0, data.length, outPadding, o); }
    /*
     * A picture's bytes into a native bitmap (megler.Gfx.bmDecode). A GIF's, and an animated WebP's, is its first frame on the whole of the picture, as Android
     * has it (megler.AnimatedPicture): Windows' decoder gives the frame alone, which may be a part of the picture, and the core's WebP decoder none.
     */
    private static long read(byte[] data, int offset, int length, int sample, int[] wh, boolean bounds) {
        final boolean may = offset >= 0 && length > 14 && offset + 14 < data.length && (data[offset] == 'G' && data[offset + 1] == 'I' || data[offset] == 'R' && data[offset + 1] == 'I');
        final megler.AnimatedPicture p = !may ? null
            : megler.AnimatedPicture.of(offset == 0 && length == data.length ? data : java.util.Arrays.copyOfRange(data, offset, Math.min(data.length, offset + length)), true);
        if (p == null) return megler.Gfx.bmDecode(data, offset, length, sample, wh, bounds);
        final int w = Math.max(1, p.width / sample), h = Math.max(1, p.height / sample);
        wh[0] = w;
        wh[1] = h;
        if (bounds) return 0;
        final int[] all = p.at(0);
        int[] seen = all;
        if (sample > 1) {
            seen = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
                seen[y * w + x] = megler.AnimatedPicture.mean(all, p.width, x * sample, y * sample, Math.min(sample, p.width), Math.min(sample, p.height));
        }
        boolean clear = false;
        for (int i = 0; i < w * h && !clear; i++) clear = seen[i] >>> 24 != 255;
        if (wh.length > 2) wh[2] = clear ? 1 : 0;
        final long n = megler.Gfx.bmNew(w, h);
        if (n != 0) megler.Gfx.bmPixels(n, seen, 0, w, 0, 0, w, h, true);
        return n;
    }
    /* outPadding: a nine-patch's padding, four times -1 for any other picture; left as it is where there is no bitmap (Android's). */
    private static Bitmap decode(byte[] data, int offset, int length, Rect outPadding, Options o) {
        if (data == null) return null;
        int[] wh = { 0, 0, 1 };   // width, height, whether it has alpha
        int sample = o != null && o.inSampleSize > 1 ? Integer.highestOneBit(o.inSampleSize) : 1;
        String mime = mime(data, offset);
        Bitmap reuse = reusable(o);
        final boolean mask = o != null && o.inPreferredConfig == Bitmap.Config.ALPHA_8 && gray(data, offset, length);
        if (o != null && o.inJustDecodeBounds) {
            read(data, offset, length, sample, wh, true);
            o.outWidth = wh[0]; o.outHeight = wh[1]; o.outMimeType = mime; o.outConfig = mask ? Bitmap.Config.ALPHA_8 : configOf(o, wh[2] != 0);
            return null;
        }
        long n = read(data, offset, length, sample, wh, false);
        if (n == 0) {
            if (o != null) { o.outWidth = -1; o.outHeight = -1; }
            // (Android's decode methods say so when there was a bitmap to decode into: Fresco catches it and decodes plainly.)
            if (o != null && o.inBitmap != null) throw new IllegalArgumentException("Problem decoding into existing bitmap");
            return null;
        }
        if (mask) { masked(n, wh[0], wh[1]); wh[2] = 1; }
        Bitmap.Config config = mask ? Bitmap.Config.ALPHA_8 : configOf(o, wh[2] != 0);
        Bitmap b = new Bitmap(n, wh[0], wh[1], config, reuse != null || (o != null && o.inMutable));
        b.setHasAlpha(wh[2] != 0);
        NinePatch.Parts nine = NinePatch.Parts.of(data, offset, length);
        float scale = 1;
        if (o != null) {
            o.outWidth = wh[0]; o.outHeight = wh[1]; o.outMimeType = mime; o.outConfig = config;
            // density scaling, as resources ask for it (a picture made for the screen's own density stays as it is)
            if (o.inScaled && o.inDensity > 0 && o.inTargetDensity > 0 && o.inDensity != o.inTargetDensity && o.inDensity != o.inScreenDensity) {
                scale = o.inTargetDensity / (float) o.inDensity;
                Bitmap sc = Bitmap.createScaledBitmap(b, Math.max(1, (int) (wh[0] * scale + 0.5f)), Math.max(1, (int) (wh[1] * scale + 0.5f)), true);
                if (sc != b) { if (!b.isMutable()) sc.meglerFixed(); b.recycle(); b = sc; }
                o.outWidth = b.getWidth(); o.outHeight = b.getHeight();
                if (nine != null) nine.scale(b.getWidth() / (float) wh[0], b.getHeight() / (float) wh[1], b.getWidth(), b.getHeight());
            }
            if (o.inDensity != 0) {   /* (a nine-patch not scaled for it is said to be of the target's density all the same: Android's word) */
                boolean other = o.inTargetDensity != 0 && o.inTargetDensity != o.inDensity && o.inDensity != o.inScreenDensity;
                b.setDensity(other && (o.inScaled || (nine != null && nine.isPatch())) ? o.inTargetDensity : o.inDensity);
            }
        }
        NinePatch.Parts.give(nine, b, scale, outPadding);
        if (reuse != null) {
            // Into the bitmap given, which has to hold the picture in what it was made with, as on Android.
            if ((long) b.getByteCount() > reuse.getAllocationByteCount()) {
                b.recycle();
                throw new IllegalArgumentException("Problem decoding into existing bitmap");
            }
            reuse.meglerTakeOver(b);
            return reuse;
        }
        return b;
    }
    public static Bitmap decodeByteArray(byte[] data, int offset, int length) { return decodeByteArray(data, offset, length, null); }
    // The stream's bytes into one array of what it says it has left (available(): a file's rest, Fresco's pooled buffer's), a
    // byte more to see its end, grown only where it had more; decoded where they lie. A ByteArrayOutputStream grew by
    // doubling and toByteArray copied it again: some three arrays of a picture's size each, "Arrays.copyOf [B for
    // BitmapFactory.decodeStream" a tenth of all Facebook's feed made in Java (0.1.0.877), its large objects among the heap's.
    public static Bitmap decodeStream(InputStream in, Rect pad, Options o) {
        if (in == null) return null;
        try {
            int n = 0, left = in.available();
            byte[] d = new byte[left > 0 && left < Integer.MAX_VALUE - 1 ? left + 1 : 16384];
            for (int r; ; n += r) {
                if (n == d.length) d = java.util.Arrays.copyOf(d, d.length > (Integer.MAX_VALUE >> 1) ? Integer.MAX_VALUE - 8 : d.length * 2);
                if ((r = in.read(d, n, d.length - n)) <= 0) break;
            }
            return decode(d, 0, n, pad, o);
        } catch (java.io.IOException e) { return null; }
    }
    public static Bitmap decodeStream(InputStream in) { return decodeStream(in, null, null); }
    public static Bitmap decodeFile(String path, Options o) {
        // As Android's: any failure to open or read the file, a null path included, is a null bitmap and a line in the log.
        try (java.io.FileInputStream in = new java.io.FileInputStream(path)) { return decodeStream(in, null, o); }
        catch (Exception e) { android.util.Log.e("BitmapFactory", "Unable to decode stream: " + e); return null; }
    }
    public static Bitmap decodeFile(String path) { return decodeFile(path, null); }
    public static Bitmap decodeFileDescriptor(java.io.FileDescriptor fd, Rect pad, Options o) {
        try { return decodeStream(new java.io.FileInputStream(fd), pad, o); } catch (Exception e) { return null; }
    }
    public static Bitmap decodeFileDescriptor(java.io.FileDescriptor fd) { return decodeFileDescriptor(fd, null, null); }
    public static Bitmap decodeResource(android.content.res.Resources res, int id, Options o) {
        android.util.TypedValue v = new android.util.TypedValue();
        Bitmap b = null;
        try (InputStream in = res.openRawResource(id, v)) { b = decodeResourceStream(res, v, in, null, o); } catch (Exception e) { /* no bitmap */ }
        if (b == null && o != null && o.inBitmap != null) throw new IllegalArgumentException("Problem decoding into existing bitmap");
        return b;
    }
    public static Bitmap decodeResource(android.content.res.Resources res, int id) { return decodeResource(res, id, null); }
    /* A picture out of resources read by the app itself: made for the density the value says (none said: the default's), shown at the resources'. */
    public static Bitmap decodeResourceStream(android.content.res.Resources res, android.util.TypedValue v, InputStream in, Rect pad, Options o) {
        if (o == null) o = new Options();
        if (o.inDensity == 0 && v != null) {
            if (v.density == android.util.TypedValue.DENSITY_DEFAULT) o.inDensity = android.util.DisplayMetrics.DENSITY_DEFAULT;
            else if (v.density != android.util.TypedValue.DENSITY_NONE) o.inDensity = v.density;
        }
        if (o.inTargetDensity == 0 && res != null) o.inTargetDensity = res.getDisplayMetrics().densityDpi;
        return decodeStream(in, pad, o);
    }
}

package megler.test.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.util.DisplayMetrics;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Bitmaps made of others -- parts, other sizes, turned, copies in another config, the alpha alone and blurred -- and the alpha of pictures that are
 * decoded, as Android's classes have them: what goes with the pixels (density, alpha, config), what can be drawn into, and what is refused.
 */
final class Bitmaps {
    private static final int RED = 0xFFFF0000, GREEN = 0xFF00FF00, BLUE = 0xFF0000FF, BLACK = 0xFF000000;
    private static final Bitmap.Config ARGB = Bitmap.Config.ARGB_8888, RGB = Bitmap.Config.RGB_565, ALPHA = Bitmap.Config.ALPHA_8, HARD = Bitmap.Config.HARDWARE;

    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        try {
            made(bad);
            parts(bad, context);
            turned(bad);
            copied(bad);
            alpha(bad);
            same(bad);
            refused(bad);
            decoded(bad);
        } catch (Exception e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }

    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static String hex(int c) { return Integer.toHexString(c); }
    /* A bitmap in words: its size, config, density, and what it says of its alpha and of drawing into it. */
    private static String say(Bitmap b) {
        return b == null ? "null" : b.getWidth() + "x" + b.getHeight() + " " + b.getConfig() + " " + b.getDensity() + (b.hasAlpha() ? " alpha" : " opaque") + (b.isMutable() ? " mutable" : " fixed");
    }
    private interface Call { Object call() throws Exception; }
    private static String refusal(Call c) {
        try { return "went through: " + c.call(); }
        catch (Exception e) { return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + e.getMessage()); }
    }

    // ------------------------------------------------------------------------------------------------------------------- new ones

    private static void made(StringBuilder bad) {
        DisplayMetrics m = new DisplayMetrics();
        m.densityDpi = 480;
        is(bad, "a new one of the metrics' density", "3x2 ARGB_8888 480 alpha mutable", say(Bitmap.createBitmap(m, 3, 2, ARGB)));
        Bitmap none = Bitmap.createBitmap(m, 3, 2, ARGB, false);
        is(bad, "a new one without alpha", "3x2 ARGB_8888 480 opaque mutable " + hex(BLACK), say(none) + " " + hex(none.getPixel(2, 1)));
        Bitmap rgb = Bitmap.createBitmap(m, 3, 2, RGB);
        is(bad, "a new RGB_565", "3x2 RGB_565 480 opaque mutable " + hex(BLACK), say(rgb) + " " + hex(rgb.getPixel(2, 1)));
        rgb.setPixel(1, 1, 0x80FF0000);
        rgb.setPixels(new int[] { 0x4000FF00, BLUE }, 0, 2, 0, 0, 2, 1);
        is(bad, "colours put into an RGB_565", hex(RED) + " " + hex(GREEN) + " " + hex(BLUE), hex(rgb.getPixel(1, 1)) + " " + hex(rgb.getPixel(0, 0)) + " " + hex(rgb.getPixel(1, 0)));
        rgb.eraseColor(0x80FF0000);
        is(bad, "an RGB_565 erased with half a colour", hex(0xFF800000), hex(rgb.getPixel(0, 0) & 0xFFF8FCF8));
        is(bad, "ARGB_4444", "3x2 ARGB_8888 480 alpha mutable 24", say(Bitmap.createBitmap(m, 3, 2, Bitmap.Config.ARGB_4444)) + " " + Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_4444).getByteCount());
        Bitmap colours = Bitmap.createBitmap(m, new int[] { 9, RED, GREEN, 9, BLUE, 0x80FFFFFF, 9 }, 1, 3, 2, 2, ARGB);
        is(bad, "one of colours", "2x2 ARGB_8888 480 alpha fixed " + hex(RED) + " " + hex(GREEN) + " " + hex(BLUE) + " " + hex(0x80FFFFFF),
            say(colours) + " " + hex(colours.getPixel(0, 0)) + " " + hex(colours.getPixel(1, 0)) + " " + hex(colours.getPixel(0, 1)) + " " + hex(colours.getPixel(1, 1)));
        Picture p = new Picture();
        p.beginRecording(4, 4).drawColor(GREEN);
        Bitmap of = Bitmap.createBitmap(p, 8, 2, ARGB);
        is(bad, "one of a picture", "8x2 fixed " + hex(GREEN), of.getWidth() + "x" + of.getHeight() + (of.isMutable() ? " mutable " : " fixed ") + hex(of.getPixel(7, 1)));
        is(bad, "one of a picture as the graphics processor's", HARD + " fixed", Bitmap.createBitmap(p).getConfig() + (Bitmap.createBitmap(p).isMutable() ? " mutable" : " fixed"));
    }

    // ------------------------------------------------------------------------------------------------------------------- parts and sizes

    /* 4 x 2: red, green, blue, clear; the second row half white. */
    private static Bitmap four(Bitmap.Config c, boolean mutable) {
        Bitmap b = Bitmap.createBitmap(4, 2, ARGB);
        b.setPixels(new int[] { RED, GREEN, BLUE, 0, 0x80FFFFFF, 0x80FFFFFF, 0x80FFFFFF, 0x80FFFFFF }, 0, 4, 0, 0, 4, 2);
        b.setDensity(320);
        return b.copy(c, mutable);
    }

    private static void parts(StringBuilder bad, Context context) {
        Bitmap drawn = four(ARGB, true), fixed = four(ARGB, false);
        Bitmap part = Bitmap.createBitmap(drawn, 1, 0, 2, 2);
        is(bad, "a part", "2x2 ARGB_8888 320 alpha mutable " + hex(GREEN) + " " + hex(BLUE), say(part) + " " + hex(part.getPixel(0, 0)) + " " + hex(part.getPixel(1, 0)));
        part.setPixel(0, 0, RED);
        is(bad, "the source of a part drawn into", hex(GREEN), hex(drawn.getPixel(1, 0)));
        is(bad, "a part of a fixed one", "2x2 ARGB_8888 320 alpha mutable", say(Bitmap.createBitmap(fixed, 1, 0, 2, 2)));
        is(bad, "a fixed one whole", true, Bitmap.createBitmap(fixed) == fixed && Bitmap.createBitmap(fixed, 0, 0, 4, 2) == fixed
            && Bitmap.createBitmap(fixed, 0, 0, 4, 2, new Matrix(), true) == fixed && Bitmap.createScaledBitmap(fixed, 4, 2, true) == fixed);
        Bitmap again = Bitmap.createScaledBitmap(drawn, 4, 2, true), whole = Bitmap.createBitmap(drawn);
        again.eraseColor(BLACK);
        whole.eraseColor(BLACK);
        is(bad, "one that can be drawn into, whole", "true true " + hex(RED), (again != drawn) + " " + (whole != drawn) + " " + hex(drawn.getPixel(0, 0)));
        Bitmap large = Bitmap.createScaledBitmap(drawn, 8, 6, false);
        is(bad, "a larger one", "8x6 ARGB_8888 320 alpha mutable " + hex(RED) + " " + hex(GREEN), say(large) + " " + hex(large.getPixel(1, 2)) + " " + hex(large.getPixel(2, 0)));
        is(bad, "a part of an RGB_565", "2x1 RGB_565 320 opaque mutable", say(Bitmap.createBitmap(four(RGB, true), 0, 0, 2, 1)));
        is(bad, "another size of an ALPHA_8", "2x1 ALPHA_8 320 alpha mutable", say(Bitmap.createScaledBitmap(four(ALPHA, false), 2, 1, true)));
        is(bad, "a part of the graphics processor's", "2x2 HARDWARE 320 alpha fixed", say(Bitmap.createBitmap(four(HARD, false), 0, 0, 2, 2)));
        // What a drawable of a copy takes: as much as of its source.
        BitmapDrawable d = new BitmapDrawable(context.getResources(), drawn), e = new BitmapDrawable(context.getResources(), Bitmap.createBitmap(drawn, 0, 0, 4, 2));
        d.setTargetDensity(160);
        e.setTargetDensity(160);
        is(bad, "a drawable of a copy", "2x1", e.getIntrinsicWidth() + "x" + e.getIntrinsicHeight());
        is(bad, "a drawable of its source", "2x1", d.getIntrinsicWidth() + "x" + d.getIntrinsicHeight());
    }

    private static void turned(StringBuilder bad) {
        Matrix half = new Matrix(), quarter = new Matrix();
        half.setRotate(45);
        quarter.setRotate(90);
        Bitmap square = Bitmap.createBitmap(20, 20, RGB);
        square.eraseColor(RED);
        square.setDensity(240);
        Bitmap b = Bitmap.createBitmap(square, 0, 0, 20, 20, half, true);
        is(bad, "one without alpha turned by half a right angle", "28x28 ARGB_8888 240 opaque mutable " + hex(BLACK) + " " + hex(RED), say(b) + " " + hex(b.getPixel(0, 0)) + " " + hex(b.getPixel(14, 14)));
        square = Bitmap.createBitmap(20, 20, ARGB);
        square.eraseColor(RED);
        b = Bitmap.createBitmap(square, 0, 0, 20, 20, half, false);
        is(bad, "one with alpha turned so", "28x28 0 " + hex(RED), b.getWidth() + "x" + b.getHeight() + " " + hex(b.getPixel(0, 0)) + " " + hex(b.getPixel(14, 14)));
        Bitmap rgb = four(RGB, true);
        b = Bitmap.createBitmap(rgb, 0, 0, 4, 2, quarter, false);
        is(bad, "an RGB_565 turned by a right angle", "2x4 RGB_565 320 opaque mutable " + hex(RED) + " " + hex(GREEN), say(b) + " " + hex(b.getPixel(1, 0)) + " " + hex(b.getPixel(1, 1)));
    }

    private static void copied(StringBuilder bad) {
        Bitmap b = four(ARGB, true);
        is(bad, "a copy", "4x2 ARGB_8888 320 alpha fixed true", say(b.copy(ARGB, false)) + " " + b.copy(ARGB, false).sameAs(b));
        Bitmap rgb = b.copy(RGB, true);
        is(bad, "a copy without alpha, over black", "4x2 RGB_565 320 opaque mutable " + hex(RED) + " " + hex(BLACK) + " " + hex(0xFF808080),
            say(rgb) + " " + hex(rgb.getPixel(0, 0)) + " " + hex(rgb.getPixel(3, 0)) + " " + hex(rgb.getPixel(0, 1)));
        is(bad, "that one copied back", "4x2 ARGB_8888 320 opaque mutable " + hex(BLACK), say(rgb.copy(ARGB, true)) + " " + hex(rgb.copy(ARGB, true).getPixel(3, 0)));
        Bitmap none = Bitmap.createBitmap(1, 1, ARGB);
        none.setHasAlpha(false);
        is(bad, "a copy of one said to have no alpha", "1x1 ARGB_8888 opaque", say(none.copy(ARGB, false)).replace(" " + none.getDensity(), "").replace(" fixed", ""));
        is(bad, "premultiplied, with alpha and without", "true false false", b.isPremultiplied() + " " + none.isPremultiplied() + " " + rgb.isPremultiplied());
        Bitmap hard = b.copy(HARD, false);
        is(bad, "the graphics processor's", "4x2 HARDWARE 320 alpha fixed", say(hard));
        is(bad, "a pixel of it", "IllegalStateException unable to getPixel(), pixel access is not supported on Config#HARDWARE bitmaps", refusal(() -> hard.getPixel(0, 0)));
        is(bad, "pixels of it", "IllegalStateException unable to getPixels(), pixel access is not supported on Config#HARDWARE bitmaps", refusal(() -> { hard.getPixels(new int[8], 0, 4, 0, 0, 4, 2); return null; }));
        is(bad, "a copy of it", hex(GREEN), hex(hard.copy(ARGB, false).getPixel(1, 0)));
        is(bad, "one of it to be drawn into", "IllegalArgumentException Hardware bitmaps are always immutable", refusal(() -> b.copy(HARD, true)));
    }

    // ------------------------------------------------------------------------------------------------------------------- the alpha alone

    private static void alpha(StringBuilder bad) {
        Bitmap b = four(ARGB, false), a = b.extractAlpha();
        ByteBuffer bytes = ByteBuffer.allocate(8);
        a.copyPixelsToBuffer(bytes);
        is(bad, "the alpha alone", "4x2 ALPHA_8 320 alpha mutable ff 0 80 " + hex(BLACK), say(a) + " " + hex(bytes.get(0) & 255) + " " + hex(bytes.get(3) & 255) + " " + hex(bytes.get(4) & 255) + " " + hex(a.getPixel(1, 0)));
        // (A colour put into one of alpha alone is read back as black of that alpha, by both ways of reading.)
        final Bitmap mask = Bitmap.createBitmap(3, 2, ALPHA);
        mask.setPixel(1, 1, 0x80ff8000);
        final int[] masked = new int[6];
        mask.getPixels(masked, 0, 3, 0, 0, 3, 2);
        is(bad, "a colour in one of alpha", "80000000 80000000 0", hex(mask.getPixel(1, 1)) + " " + hex(masked[4]) + " " + hex(masked[0]));
        is(bad, "the alpha of one without any", "ff", hex(four(RGB, true).extractAlpha().getPixel(3, 0) >>> 24));
        Bitmap square = Bitmap.createBitmap(20, 10, ARGB);
        square.eraseColor(RED);
        // A radius of 4 has a deviation of 2.81: three boxes of five, six pixels to each side.
        a = blurred(bad, square, BlurMaskFilter.Blur.NORMAL, "32x22 -6,-6");
        int sum = 0;
        boolean mirrored = true;
        for (int y = 0; y < 22; y++)
            for (int x = 0; x < 32; x++) {
                int v = a.getPixel(x, y) >>> 24;
                sum += v;
                mirrored &= v == a.getPixel(31 - x, y) >>> 24 && v == a.getPixel(x, 21 - y) >>> 24;
            }
        is(bad, "what a blur keeps of the alpha", true, Math.abs(sum - 200 * 255) < 32 * 22 && mirrored);
        // (At an edge half of it, in the middle nearly all.)
        int edge = a.getPixel(6, 11) >>> 24, middle = a.getPixel(16, 11) >>> 24;
        is(bad, "a blur at an edge and in the middle", true, edge > 128 && edge < 165 && middle > 235 && a.getPixel(0, 0) == 0);
        a = blurred(bad, square, BlurMaskFilter.Blur.SOLID, "32x22 -6,-6");
        is(bad, "a solid blur", true, a.getPixel(6, 6) >>> 24 == 255 && a.getPixel(5, 11) >>> 24 > 80 && a.getPixel(5, 11) >>> 24 < 128);
        a = blurred(bad, square, BlurMaskFilter.Blur.OUTER, "32x22 -6,-6");
        is(bad, "an outer blur", true, a.getPixel(6, 6) >>> 24 == 0 && a.getPixel(5, 11) >>> 24 > 80 && a.getPixel(5, 11) >>> 24 < 128);
        a = blurred(bad, square, BlurMaskFilter.Blur.INNER, "20x10 0,0");
        is(bad, "an inner blur", true, a.getPixel(0, 5) >>> 24 == edge && a.getPixel(10, 5) >>> 24 == middle);
        // One whose boxes are even: a radius of 5, a deviation of 3.39, six wide, eight pixels to each side.
        int[] at = new int[2];
        Paint p = new Paint();
        p.setMaskFilter(new BlurMaskFilter(5, BlurMaskFilter.Blur.NORMAL));
        a = square.extractAlpha(p, at);
        is(bad, "a blur by even boxes", "36x26 -8,-8 true", a.getWidth() + "x" + a.getHeight() + " " + at[0] + "," + at[1] + " " + (a.getPixel(8, 13) == a.getPixel(27, 13)));
        a = square.extractAlpha(new Paint(), at);
        is(bad, "a paint without a filter", "20x10 0,0", a.getWidth() + "x" + a.getHeight() + " " + at[0] + "," + at[1]);
    }
    private static Bitmap blurred(StringBuilder bad, Bitmap b, BlurMaskFilter.Blur style, String want) {
        int[] at = { 99, 99 };
        Paint p = new Paint();
        p.setMaskFilter(new BlurMaskFilter(4, style));
        Bitmap a = b.extractAlpha(p, at);
        is(bad, "the size of a blur " + style, want, a.getWidth() + "x" + a.getHeight() + " " + at[0] + "," + at[1]);
        return a;
    }

    private static void same(StringBuilder bad) {
        Bitmap b = Bitmap.createBitmap(700, 90, ARGB), c = Bitmap.createBitmap(700, 90, ARGB), narrow = Bitmap.createBitmap(90, 700, ARGB);
        String s = b.sameAs(b) + " " + b.sameAs(c) + " " + b.sameAs(null) + " " + b.sameAs(narrow);
        c.setPixel(699, 89, 0x01000000);
        s += " " + b.sameAs(c) + " " + b.sameAs(b.copy(RGB, false));
        // (Alike as far as the config holds them.)
        Bitmap one = Bitmap.createBitmap(new int[] { 0xFF808080 }, 1, 1, RGB), other = Bitmap.createBitmap(new int[] { 0xFF818181 }, 1, 1, RGB);
        is(bad, "the same as others", "true true false false false false true", s + " " + one.sameAs(other));
    }

    // ------------------------------------------------------------------------------------------------------------------- what is refused

    private static void refused(StringBuilder bad) {
        Bitmap b = four(ARGB, true), fixed = four(ARGB, false), gone = four(ARGB, true);
        gone.recycle();
        String a = "IllegalArgumentException ", s = "IllegalStateException";
        is(bad, "x", a + "x must be >= 0", refusal(() -> Bitmap.createBitmap(b, -1, -1, 1, 1)));
        is(bad, "y", a + "y must be >= 0", refusal(() -> Bitmap.createBitmap(b, 0, -1, 1, 1)));
        is(bad, "width", a + "width must be > 0", refusal(() -> Bitmap.createBitmap(b, 0, 0, 0, 0)));
        is(bad, "height", a + "height must be > 0", refusal(() -> Bitmap.createBitmap(b, 0, 0, 1, 0)));
        is(bad, "too wide", a + "x + width must be <= bitmap.width()", refusal(() -> Bitmap.createBitmap(b, 3, 1, 2, 2)));
        is(bad, "too high", a + "y + height must be <= bitmap.height()", refusal(() -> Bitmap.createBitmap(b, 3, 1, 1, 2)));
        is(bad, "a recycled source", a + "cannot use a recycled source in createBitmap", refusal(() -> Bitmap.createBitmap(gone)));
        is(bad, "a copy of a recycled one", s + " Can't copy a recycled bitmap", refusal(() -> gone.copy(ARGB, true)));
        is(bad, "a pixel of a recycled one", s + " Can't call getPixel() on a recycled bitmap", refusal(() -> gone.getPixel(0, 0)));
        is(bad, "a new one of no size", a + "width and height must be > 0", refusal(() -> Bitmap.createBitmap(0, 1, ARGB)));
        is(bad, "a new one of the graphics processor's", a + "can't create mutable bitmap with Config.HARDWARE", refusal(() -> Bitmap.createBitmap(1, 1, HARD)));
        is(bad, "colours of too short a stride", a + "abs(stride) must be >= width", refusal(() -> Bitmap.createBitmap(new int[9], 0, 2, 3, 3, ARGB)));
        is(bad, "too few colours", "ArrayIndexOutOfBoundsException", refusal(() -> Bitmap.createBitmap(new int[8], 0, 3, 3, 3, ARGB)));
        is(bad, "a pixel beside it", a + "x must be < bitmap.width()", refusal(() -> b.getPixel(4, 0)));
        is(bad, "a pixel below it", a + "y must be < bitmap.height()", refusal(() -> { b.setPixel(0, 2, 0); return null; }));
        is(bad, "a pixel into a fixed one", s, refusal(() -> { fixed.setPixel(0, 0, 0); return null; }));
        is(bad, "pixels into a fixed one", s, refusal(() -> { fixed.setPixels(new int[8], 0, 4, 0, 0, 4, 2); return null; }));
        is(bad, "a fixed one erased", s + " cannot erase immutable bitmaps", refusal(() -> { fixed.eraseColor(0); return null; }));
        is(bad, "no pixels at all", "went through: null", refusal(() -> { b.getPixels(new int[0], 5, 9, 7, 7, 0, 3); return null; }));
        is(bad, "a decode into the graphics processor's", a + "Bitmaps with Config.HARDWARE are always immutable", refusal(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inBitmap = b.copy(HARD, false);
            return BitmapFactory.decodeByteArray(new byte[8], 0, 8, o);
        }));
    }

    // ------------------------------------------------------------------------------------------------------------------- decoded

    /* A PNG of w x h in one colour, with alpha or in a form that has none (its header says so; megler's own encoder always writes alpha). */
    static byte[] png(int w, int h, boolean alpha, int colour) throws java.io.IOException {
        int k = alpha ? 4 : 3;
        byte[] rows = new byte[(w * k + 1) * h];
        for (int y = 0, i = 0; y < h; y++) {
            i++;
            for (int x = 0; x < w; x++) {
                rows[i++] = (byte) (colour >> 16);
                rows[i++] = (byte) (colour >> 8);
                rows[i++] = (byte) colour;
                if (alpha) rows[i++] = (byte) (colour >>> 24);
            }
        }
        return png(w, h, 8, alpha ? 6 : 2, null, rows);
    }
    /* One of `depth` bits and the PNG's own number of a kind (0: gray), its rows as they are, each with its filter's byte first; `clear` its tRNS chunk, or null. */
    private static byte[] png(int w, int h, int depth, int kind, byte[] clear, byte[] rows) throws java.io.IOException {
        Deflater z = new Deflater();
        z.setInput(rows);
        z.finish();
        byte[] packed = new byte[rows.length + 64];
        int n = z.deflate(packed);
        z.end();
        ByteArrayOutputStream out = new ByteArrayOutputStream(), head = new ByteArrayOutputStream();
        out.write(new byte[] { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 });
        DataOutputStream d = new DataOutputStream(head);
        d.writeInt(w);
        d.writeInt(h);
        d.write(new byte[] { (byte) depth, (byte) kind, 0, 0, 0 });
        chunk(out, "IHDR", head.toByteArray(), 13);
        if (clear != null) chunk(out, "tRNS", clear, clear.length);
        chunk(out, "IDAT", packed, n);
        chunk(out, "IEND", packed, 0);
        return out.toByteArray();
    }
    private static void chunk(ByteArrayOutputStream out, String type, byte[] data, int n) throws java.io.IOException {
        CRC32 crc = new CRC32();
        byte[] t = type.getBytes("US-ASCII");
        crc.update(t);
        crc.update(data, 0, n);
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(n);
        d.write(t);
        d.write(data, 0, n);
        d.writeInt((int) crc.getValue());
    }

    private static void decoded(StringBuilder bad) throws Exception {
        byte[] none = png(8, 4, false, BLUE), clear = png(8, 4, true, 0x800000FF);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inDensity = 160;
        is(bad, "a picture without alpha", "8x4 ARGB_8888 160 opaque fixed", say(BitmapFactory.decodeByteArray(none, 0, none.length, o)));
        is(bad, "a picture with alpha", "8x4 ARGB_8888 160 alpha fixed", say(BitmapFactory.decodeByteArray(clear, 0, clear.length, o)));
        o.inPreferredConfig = RGB;
        Bitmap b = BitmapFactory.decodeByteArray(none, 0, none.length, o);
        is(bad, "one without alpha asked for in two bytes a pixel", "8x4 RGB_565 160 opaque fixed RGB_565 64", say(b) + " " + o.outConfig + " " + b.getByteCount());
        is(bad, "one with alpha asked for so", "8x4 ARGB_8888 160 alpha fixed ARGB_8888", say(BitmapFactory.decodeByteArray(clear, 0, clear.length, o)) + " " + o.outConfig);
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(none, 0, none.length, o);
        String bounds = o.outWidth + "x" + o.outHeight + " " + o.outConfig;
        BitmapFactory.decodeByteArray(clear, 0, clear.length, o);
        is(bad, "their bounds", "8x4 RGB_565 ARGB_8888", bounds + " " + o.outConfig);
        o = new BitmapFactory.Options();
        o.inDensity = 160;
        o.inTargetDensity = 320;
        is(bad, "one made larger for the screen", "16x8 ARGB_8888 320 opaque fixed", say(BitmapFactory.decodeByteArray(none, 0, none.length, o)));
        o.inMutable = true;
        is(bad, "one made larger, to be drawn into", "16x8 ARGB_8888 320 alpha mutable", say(BitmapFactory.decodeByteArray(clear, 0, clear.length, o)));
        b = BitmapRegionDecoder.newInstance(none, 0, none.length, false).decodeRegion(new Rect(4, 2, 12, 6), null);
        is(bad, "a part that reaches out of one without alpha", "8x4 opaque " + hex(BLUE) + " " + hex(BLACK),
            b.getWidth() + "x" + b.getHeight() + (b.hasAlpha() ? " alpha " : " opaque ") + hex(b.getPixel(3, 1)) + " " + hex(b.getPixel(4, 1)));
        ImageDecoder.Source s = ImageDecoder.createSource(ByteBuffer.wrap(none));
        b = ImageDecoder.decodeBitmap(s, (d, i, from) -> d.setTargetSize(16, 8));
        is(bad, "one of an ImageDecoder", "16x8 opaque fixed", b.getWidth() + "x" + b.getHeight() + (b.hasAlpha() ? " alpha" : " opaque") + (b.isMutable() ? " mutable" : " fixed"));
        b = ImageDecoder.decodeBitmap(s, (d, i, from) -> { d.setTargetSize(16, 8); d.setMutableRequired(true); d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE); });
        is(bad, "one of an ImageDecoder to be drawn into", true, b.isMutable());
        new Canvas(b).drawColor(GREEN);
        is(bad, "that one drawn into", hex(GREEN), hex(b.getPixel(0, 0)));
        masks(bad);
    }

    /* A JPEG of one component, 16x8: white on its left, black on its right. */
    private static final String GRAY_JPEG = "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAIBAQEBAQIBAQECAgICAgQDAgICAgUEBAMEBgUGBgYFBgYGBwkIBgcJBwYGCAsICQoKCgoKBggLDAsKDAkKCgr/"
        + "wAALCAAIABABAREA/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0"
        + "NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/9oACAEB"
        + "AAA/AP38r+AOv//Z";

    /*
     * A gray picture asked for as ALPHA_8 is a mask on Android, its brightness the alpha: WhatsApp's icons are PNGs of 4 bits of gray asked for so and coloured by a
     * filter, and were squares of the colour. Of another picture nothing changes, and of a gray one that is not asked for so.
     */
    private static void masks(StringBuilder bad) throws Exception {
        byte[] rows = new byte[5 * 4];                                /* 8 x 4 of 4 bits: four white, two of 0x88, two black */
        for (int y = 0; y < 4; y++) { rows[y * 5 + 1] = rows[y * 5 + 2] = (byte) 0xFF; rows[y * 5 + 3] = (byte) 0x88; }
        byte[] gray = png(8, 4, 4, 0, null, rows), clear = png(8, 4, 4, 0, new byte[] { 0, 0 }, rows), colour = png(8, 4, false, BLUE), jpeg = android.util.Base64.decode(GRAY_JPEG, 0);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inDensity = 160;
        Bitmap b = BitmapFactory.decodeByteArray(gray, 0, gray.length, o);
        is(bad, "a gray picture", "8x4 ARGB_8888 160 opaque fixed ffffffff ff888888 ff000000", say(b) + " " + hex(b.getPixel(0, 0)) + " " + hex(b.getPixel(4, 1)) + " " + hex(b.getPixel(7, 3)));
        o.inPreferredConfig = ALPHA;
        b = BitmapFactory.decodeByteArray(gray, 0, gray.length, o);
        is(bad, "a gray picture asked for as a mask", "8x4 ALPHA_8 160 alpha fixed ALPHA_8 ff000000 88000000 " + hex(0),
            say(b) + " " + o.outConfig + " " + hex(b.getPixel(0, 0)) + " " + hex(b.getPixel(4, 1)) + " " + hex(b.getPixel(7, 3)));
        Bitmap seen = Bitmap.createBitmap(8, 4, ARGB);
        android.graphics.Paint tint = new android.graphics.Paint();
        tint.setColorFilter(new android.graphics.PorterDuffColorFilter(GREEN, android.graphics.PorterDuff.Mode.SRC_IN));
        new Canvas(seen).drawBitmap(b, 0, 0, tint);
        is(bad, "that mask coloured", hex(GREEN) + " " + hex(0), hex(seen.getPixel(1, 1)) + " " + hex(seen.getPixel(7, 1)));
        is(bad, "a gray picture with a clear colour", "8x4 ARGB_8888 160 alpha fixed", say(BitmapFactory.decodeByteArray(clear, 0, clear.length, o)));
        is(bad, "a coloured one", "8x4 ARGB_8888 160 opaque fixed", say(BitmapFactory.decodeByteArray(colour, 0, colour.length, o)));
        b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        /* (A shell that decodes no JPEG, as the tests' own, has neither the picture nor its bounds.) */
        final boolean jpegs = b != null;
        if (jpegs) is(bad, "a gray JPEG", "16x8 ALPHA_8 160 alpha fixed true true", say(b) + " " + (b.getPixel(1, 4) >>> 24 > 200) + " " + (b.getPixel(14, 4) >>> 24 < 50));
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        is(bad, "a gray JPEG's bounds", jpegs ? "ALPHA_8" : "null", "" + o.outConfig);
        BitmapFactory.decodeByteArray(gray, 0, gray.length, o);
        is(bad, "a mask's bounds", "8x4 ALPHA_8", o.outWidth + "x" + o.outHeight + " " + o.outConfig);
        o = new BitmapFactory.Options();
        o.inPreferredConfig = ALPHA;
        o.inDensity = 160;
        o.inTargetDensity = 320;
        b = BitmapFactory.decodeByteArray(gray, 0, gray.length, o);
        is(bad, "a mask made larger for the screen", "16x8 ALPHA_8 320 alpha fixed ff000000 " + hex(0), say(b) + " " + hex(b.getPixel(2, 2)) + " " + hex(b.getPixel(15, 7)));
        b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(gray)), (d, i, from) -> { d.setDecodeAsAlphaMaskEnabled(true); d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE); });
        is(bad, "a mask of an ImageDecoder", "8x4 ALPHA_8 ff000000 " + hex(0), b.getWidth() + "x" + b.getHeight() + " " + b.getConfig() + " " + hex(b.getPixel(0, 0)) + " " + hex(b.getPixel(7, 0)));
    }
}

package megler.test.data;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Color;
import android.graphics.Rect;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * The step "picture-regions": a picture decoded piece by piece (BitmapRegionDecoder), as maps, comics and galleries show
 * those too large to be held whole. Returns what did not hold, "" when all did.
 */
final class Regions {
    private Regions() {}
    private static final int WIDTH = 64, HEIGHT = 48;

    /* Squares of eight pixels, each of a colour of its own, some half seen, so that a piece made smaller has them as they are. */
    private static int colour(int x, int y) {
        int i = y / 8 * 8 + x / 8;
        return Color.argb(i % 5 == 3 ? 0 : 255, i * 5, 255 - i * 5, i * 37 & 255);
    }
    private static void same(StringBuilder bad, String what, Object want, Object is) {
        if (want == null ? is != null : !want.equals(is)) bad.append(bad.length() > 0 ? "; " : "").append(what).append(' ').append(is).append(" and not ").append(want);
    }
    /* The piece of `rect` at a scale: every pixel the picture's, and nothing where there is no picture. */
    private static void piece(StringBuilder bad, String what, Bitmap b, Rect rect, int sample) {
        if (b == null) { same(bad, what, "a bitmap", null); return; }
        same(bad, what + " size", rect.width() / sample + "x" + rect.height() / sample, b.getWidth() + "x" + b.getHeight());
        for (int y = 0; y < b.getHeight(); y++)
            for (int x = 0; x < b.getWidth(); x++) {
                int px = rect.left + x * sample, py = rect.top + y * sample;
                int want = px >= 0 && py >= 0 && px < WIDTH && py < HEIGHT ? colour(px, py) : 0;
                if (Color.alpha(want) == 0) want = 0;
                if (b.getPixel(x, y) != want) {
                    same(bad, what + " at " + x + "," + y, Integer.toHexString(want), Integer.toHexString(b.getPixel(x, y)));
                    return;
                }
            }
    }
    private interface Try { void run() throws Exception; }
    private static void refused(StringBuilder bad, String what, Class<?> with, Try t) {
        try { t.run(); same(bad, what, with.getSimpleName(), "allowed"); } catch (Exception e) { same(bad, what, with, e.getClass()); }
    }

    static String all(File files) throws Exception {
        StringBuilder bad = new StringBuilder();
        Bitmap whole = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) whole.setPixel(x, y, colour(x, y));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        whole.compress(Bitmap.CompressFormat.PNG, 100, out);
        byte[] png = out.toByteArray(), among = new byte[png.length + 20];
        System.arraycopy(png, 0, among, 7, png.length);

        BitmapRegionDecoder d = BitmapRegionDecoder.newInstance(among, 7, png.length, false);
        java.util.Arrays.fill(among, (byte) 0);
        same(bad, "its size", WIDTH + "x" + HEIGHT + " false", d.getWidth() + "x" + d.getHeight() + " " + d.isRecycled());
        Rect some = new Rect(11, 5, 38, 44), eights = new Rect(8, 16, 56, 48), before = new Rect(-5, -3, 15, 17), after = new Rect(50, 40, 70, 60), around = new Rect(-8, -8, 72, 56);
        piece(bad, "a piece", d.decodeRegion(some, null), some, 1);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 4;
        piece(bad, "a piece at a quarter", d.decodeRegion(eights, o), eights, 4);
        same(bad, "what is said of it", "12x8 image/png ARGB_8888", o.outWidth + "x" + o.outHeight + " " + o.outMimeType + " " + o.outConfig);
        piece(bad, "out at the top", d.decodeRegion(before, null), before, 1);
        piece(bad, "out at the bottom", d.decodeRegion(after, null), after, 1);
        o.inSampleSize = 2;
        piece(bad, "all round it at a half", d.decodeRegion(around, o), around, 2);
        o.inSampleSize = 1000;
        Bitmap one = d.decodeRegion(new Rect(0, 0, 8, 8), o);
        same(bad, "at a thousandth", "1x1", one.getWidth() + "x" + one.getHeight());
        refused(bad, "outside it", IllegalArgumentException.class, () -> d.decodeRegion(new Rect(WIDTH, 0, WIDTH + 9, 9), null));

        // Into a bitmap of the app's: one that holds the piece takes its size, one too small keeps its own and takes what fits.
        o.inSampleSize = 1;
        o.inBitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
        o.inBitmap.eraseColor(Color.RED);
        Bitmap in = d.decodeRegion(some, o);
        same(bad, "the bitmap given", true, in == o.inBitmap);
        piece(bad, "a piece in a bitmap given", in, some, 1);
        o.inBitmap = Bitmap.createBitmap(10, 6, Bitmap.Config.ARGB_8888);
        in = d.decodeRegion(some, o);
        same(bad, "the small bitmap given", true, in == o.inBitmap);
        piece(bad, "a piece in too small a bitmap", in, new Rect(some.left, some.top, some.left + 10, some.top + 6), 1);

        // From a file, a descriptor that stands elsewhere in it and stays there, and a stream.
        File f = new File(files, "regions.png");
        try (FileOutputStream w = new FileOutputStream(f)) { w.write(png); }
        piece(bad, "of a file", BitmapRegionDecoder.newInstance(f.getPath(), false).decodeRegion(some, null), some, 1);
        try (FileInputStream r = new FileInputStream(f)) {
            r.skip(9);
            piece(bad, "of a descriptor", BitmapRegionDecoder.newInstance(r.getFD(), false).decodeRegion(some, null), some, 1);
            same(bad, "the descriptor's place", 9L, r.getChannel().position());
        }
        f.delete();
        piece(bad, "of a stream", BitmapRegionDecoder.newInstance(new ByteArrayInputStream(png), false).decodeRegion(some, null), some, 1);
        refused(bad, "no picture", IOException.class, () -> BitmapRegionDecoder.newInstance(new byte[100], 0, 100, false));
        refused(bad, "half a header", IOException.class, () -> BitmapRegionDecoder.newInstance(png, 0, 20, false));
        refused(bad, "past the array", ArrayIndexOutOfBoundsException.class, () -> BitmapRegionDecoder.newInstance(png, 1, png.length, false));

        d.recycle();
        same(bad, "recycled", true, d.isRecycled());
        refused(bad, "its width when recycled", IllegalStateException.class, d::getWidth);
        refused(bad, "a piece when recycled", IllegalStateException.class, () -> d.decodeRegion(some, null));
        return bad.toString();
    }
}

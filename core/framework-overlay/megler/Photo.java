// Megler: a photo of a camera's, as Android's cameras give one: a JPEG file of the size asked for, with what they write into it
// (Exif: how it is to be turned, who took it, when, and where). The shell's camera takes it (CameraNative.photo, over
// megler_camera_host's photo: Windows' own photo, at the sizes the camera has for one); where the shell takes none, the
// stream's picture is made one, of the size asked for.
package megler;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.YuvImage;
import java.io.ByteArrayOutputStream;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

public final class Photo {
    private Photo() {}

    /** Where a photo was taken: degrees, metres, and the milliseconds of the fix. */
    public static final class Place {
        final double latitude, longitude, altitude;
        final long time;
        public Place(double latitude, double longitude, double altitude, long time) { this.latitude = latitude; this.longitude = longitude; this.altitude = altitude; this.time = time; }
    }

    /**
     * A photo by the camera `h`, which streams and holds a picture (CameraNative.waitNews): width x height as the sensor sees it, `quality` 1 to 100, to be turned
     * `rotation` degrees clockwise by whoever shows it (said in the file, the picture itself as it is, as many phones have it); `flash`: CameraNative's FLASH_*. Null where there is
     * none. It may take seconds.
     */
    public static byte[] take(long h, int width, int height, int quality, int rotation, Place place, int flash) {
        quality = quality < 1 || quality > 100 ? 95 : quality;
        byte[] jpeg = CameraNative.photo(h, width, height, quality, flash);
        if (jpeg == null) jpeg = ofStream(h, width, height, quality);
        if (jpeg == null) return null;
        try {
            return described(jpeg, width, height, rotation, place, System.currentTimeMillis());
        } catch (RuntimeException e) {
            android.util.Log.w("Megler", "camera: a photo is given without its description", e);
            return jpeg;
        }
    }

    /** The picture the stream gave last, of the size asked for: what of it has that shape, from its middle, scaled. */
    private static byte[] ofStream(long h, int width, int height, int quality) {
        final int size = CameraNative.frameSize(h), fw = size >>> 16, fh = size & 0xffff;
        if (fw <= 0 || fh <= 0) return null;
        final ByteArrayOutputStream out = new ByteArrayOutputStream(width * height / 6 + 4096);
        if (fw == width && fh == height) {
            final byte[] nv21 = new byte[CameraNative.frameBytes(fw, fh, ImageFormat.NV21)];
            if (CameraNative.copyFrame(h, nv21, ImageFormat.NV21) < 0) return null;
            return new YuvImage(nv21, ImageFormat.NV21, fw, fh, null).compressToJpeg(new Rect(0, 0, fw, fh), quality, out) ? out.toByteArray() : null;
        }
        final Bitmap whole = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888);
        if (!CameraNative.render(h, whole, 0, false)) return null;
        final Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        final boolean wider = (long) fw * height > (long) width * fh;
        final int w = wider ? (int) ((long) fh * width / height) : fw, ht = wider ? fh : (int) ((long) fw * height / width);
        final int x = (fw - w) / 2, y = (fh - ht) / 2;
        new Canvas(b).drawBitmap(whole, new Rect(x, y, x + w, y + ht), new Rect(0, 0, width, height), new Paint(Paint.FILTER_BITMAP_FLAG));
        whole.recycle();
        final boolean made = b.compress(Bitmap.CompressFormat.JPEG, quality, out);
        b.recycle();
        return made ? out.toByteArray() : null;
    }

    // ---------------------------------------------------------------- Exif

    /** The number Exif has for a picture to be turned so many degrees clockwise. */
    private static int orientation(int rotation) { return rotation == 90 ? 6 : rotation == 180 ? 3 : rotation == 270 ? 8 : 1; }

    /**
     * The file with its description: one the camera wrote itself is kept, with how it is to be turned set in it; else Megler's own, in its place at the file's start.
     */
    static byte[] described(byte[] jpeg, int width, int height, int rotation, Place place, long now) {
        if (jpeg.length < 4 || (jpeg[0] & 0xff) != 0xFF || (jpeg[1] & 0xff) != 0xD8) return jpeg;
        int from = -1, to = -1;
        for (int i = 2; i + 4 <= jpeg.length && (jpeg[i] & 0xff) == 0xFF; ) {
            final int mark = jpeg[i + 1] & 0xff, length = (jpeg[i + 2] & 0xff) << 8 | jpeg[i + 3] & 0xff;
            if (mark == 0xDA || length < 2 || i + 2 + length > jpeg.length) break;
            if (mark == 0xE1 && length > 16 && jpeg[i + 4] == 'E' && jpeg[i + 5] == 'x' && jpeg[i + 6] == 'i' && jpeg[i + 7] == 'f') {
                if (turned(jpeg, i + 10, i + 2 + length, orientation(rotation))) return jpeg;
                from = i;
                to = i + 2 + length;
                break;
            }
            i += 2 + length;
        }
        final byte[] exif = exif(width, height, orientation(rotation), place, now);
        final int rest = from < 0 ? 2 : to, before = from < 0 ? 0 : from - 2;
        final byte[] out = new byte[2 + 4 + exif.length + before + jpeg.length - rest];
        out[0] = (byte) 0xFF; out[1] = (byte) 0xD8; out[2] = (byte) 0xFF; out[3] = (byte) 0xE1;
        out[4] = (byte) (exif.length + 2 >> 8); out[5] = (byte) (exif.length + 2);
        System.arraycopy(exif, 0, out, 6, exif.length);
        System.arraycopy(jpeg, 2, out, 6 + exif.length, before);
        System.arraycopy(jpeg, rest, out, 6 + exif.length + before, jpeg.length - rest);
        return out;
    }

    /** How it is to be turned, set in the description from `at` on (a TIFF file of its own); false where it does not say it. */
    private static boolean turned(byte[] b, int at, int end, int orientation) {
        if (at + 8 > end) return false;
        final boolean big = b[at] == 'M';
        final int list = at + (int) number(b, at + 4, 4, big);
        if (list < at || list + 2 > end) return false;
        final int n = (int) number(b, list, 2, big);
        for (int i = 0, e = list + 2; i < n && e + 12 <= end; i++, e += 12) {
            if (number(b, e, 2, big) != 0x0112 || number(b, e + 2, 2, big) != 3) continue;
            b[e + 8] = big ? 0 : (byte) orientation;
            b[e + 9] = big ? (byte) orientation : 0;
            return true;
        }
        return false;
    }
    private static long number(byte[] b, int at, int bytes, boolean big) {
        long v = 0;
        for (int i = 0; i < bytes; i++) v |= (b[at + i] & 0xffL) << 8 * (big ? bytes - 1 - i : i);
        return v;
    }

    /** One list of a TIFF file, little endian: its entries by their numbers, and what does not fit into them behind. */
    private static final class Entries {
        final ByteArrayOutputStream list = new ByteArrayOutputStream(), more = new ByteArrayOutputStream();
        final int start, behind;
        int n;
        /** `start`: where the list lies in the file; `count`: how many entries it will have. */
        Entries(int start, int count) { this.start = start; behind = start + 2 + 12 * count + 4; }
        private void put(ByteArrayOutputStream o, long v, int bytes) { for (int i = 0; i < bytes; i++) o.write((int) (v >> 8 * i)); }
        void entry(int tag, int type, int count, byte[] value) {
            put(list, tag, 2); put(list, type, 2); put(list, count, 4);
            if (value.length <= 4) { for (int i = 0; i < 4; i++) list.write(i < value.length ? value[i] : 0); }
            else {
                put(list, behind + more.size(), 4);
                more.write(value, 0, value.length);
                if ((more.size() & 1) != 0) more.write(0);
            }
            n++;
        }
        void text(int tag, String s) { final byte[] b = (s + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_8); entry(tag, 2, b.length, b); }
        void number(int tag, int type, long v) { final ByteArrayOutputStream o = new ByteArrayOutputStream(); put(o, v, type == 3 ? 2 : type == 1 ? 1 : 4); entry(tag, type, 1, o.toByteArray()); }
        /** Fractions, each a pair. */
        void fractions(int tag, long... pairs) { final ByteArrayOutputStream o = new ByteArrayOutputStream(); for (long p : pairs) put(o, p, 4); entry(tag, 5, pairs.length / 2, o.toByteArray()); }
        int size() { return 2 + 12 * n + 4 + more.size(); }
        void to(ByteArrayOutputStream o) { put(o, n, 2); o.write(list.toByteArray(), 0, list.size()); put(o, 0, 4); o.write(more.toByteArray(), 0, more.size()); }
    }

    private static byte[] exif(int width, int height, int orientation, Place place, long now) {
        final Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        final String when = String.format(Locale.ROOT, "%04d:%02d:%02d %02d:%02d:%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY),
                c.get(Calendar.MINUTE), c.get(Calendar.SECOND));
        // The first list is made twice: where the two others lie follows from its length, which follows from its texts alone.
        final Entries about = new Entries(8 + first(when, orientation, 0, 0, place).size(), 8);
        about.entry(0x9000, 7, 4, new byte[] { '0', '2', '2', '0' });
        about.text(0x9003, when);
        about.text(0x9004, when);
        about.entry(0x9101, 7, 4, new byte[] { 1, 2, 3, 0 });
        about.entry(0xA000, 7, 4, new byte[] { '0', '1', '0', '0' });
        about.number(0xA001, 3, 1);
        about.number(0xA002, 4, width);
        about.number(0xA003, 4, height);
        Entries where = null;
        if (place != null) {
            final Calendar u = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            u.setTimeInMillis(place.time > 0 ? place.time : now);
            where = new Entries(about.start + about.size(), 9);
            where.entry(0, 1, 4, new byte[] { 2, 2, 0, 0 });
            where.text(1, place.latitude < 0 ? "S" : "N");
            where.fractions(2, degrees(place.latitude));
            where.text(3, place.longitude < 0 ? "W" : "E");
            where.fractions(4, degrees(place.longitude));
            where.number(5, 1, place.altitude < 0 ? 1 : 0);
            where.fractions(6, Math.round(Math.abs(place.altitude) * 100), 100);
            where.fractions(7, u.get(Calendar.HOUR_OF_DAY), 1, u.get(Calendar.MINUTE), 1, u.get(Calendar.SECOND), 1);
            where.text(0x1D, String.format(Locale.ROOT, "%04d:%02d:%02d", u.get(Calendar.YEAR), u.get(Calendar.MONTH) + 1, u.get(Calendar.DAY_OF_MONTH)));
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] head = { 'E', 'x', 'i', 'f', 0, 0, 'I', 'I', 42, 0, 8, 0, 0, 0 };
        out.write(head, 0, head.length);
        first(when, orientation, about.start, where != null ? where.start : 0, place).to(out);
        about.to(out);
        if (where != null) where.to(out);
        return out.toByteArray();
    }
    private static Entries first(String when, int orientation, int about, int where, Place place) {
        final Entries e = new Entries(8, place != null ? 6 : 5);
        e.text(0x010F, String.valueOf(android.os.Build.MANUFACTURER));
        e.text(0x0110, String.valueOf(android.os.Build.MODEL));
        e.number(0x0112, 3, orientation);
        e.text(0x0132, when);
        e.number(0x8769, 4, about);
        if (place != null) e.number(0x8825, 4, where);
        return e;
    }
    private static long[] degrees(double v) {
        final long ms = Math.round(Math.abs(v) * 3600000);
        return new long[] { ms / 3600000, 1, ms / 60000 % 60, 1, ms % 60000, 1000 };
    }
}

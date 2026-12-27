package megler.test.data;

import android.content.Context;
import android.media.ExifInterface;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** What a camera writes into its pictures, as apps read and write it: files that have their heads and no pixels. */
final class Photos {
    private Photos() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static byte[] hex(String s) { s = s.replace(" ", ""); final byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }
    private static byte[] all(byte[]... parts) { final ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] p : parts) o.write(p, 0, p.length); return o.toByteArray(); }
    /* 60 wide, 40 high. */
    private static final byte[] SIZE = hex("FFC0 0011 08 0028 003C 03 01 22 00 02 11 01 03 11 01"), END = hex("FFDA 000C 03 01 00 02 11 03 11 00 3F 00 1122334455 FFD9");
    private static byte[] jpeg(byte[]... more) { return all(hex("FFD8 FFE0 0010 4A46494600 0101 00 0048 0048 00 00"), all(more), SIZE, END); }

    /* A camera's part, the highest byte first: a maker, a turn, a time; an exposure and a comment; a second group with a thumbnail. */
    private static final byte[] THUMB = hex("FFD8 AABBCCDD FFD9");
    private static byte[] camera() {
        final ByteBuffer b = ByteBuffer.allocate(300);
        b.put("MM".getBytes()).putShort((short) 42).putInt(8);
        b.putShort((short) 4);
        entry(b, 0x010F, 2, 5, 62);
        b.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 8).putShort((short) 0);
        entry(b, 0x0132, 2, 20, 68);
        entry(b, 0x8769, 4, 1, 88);
        b.putInt(150);
        b.position(62);
        b.put("Lens\0".getBytes()).put((byte) 0).put("2026:07:01 10:20:30\0".getBytes());
        b.putShort((short) 3);
        entry(b, 0x829A, 5, 1, 130);
        entry(b, 0x9204, 10, 1, 138);
        entry(b, 0xA002, 4, 1, 4000);
        b.putInt(0);
        b.position(130);
        b.putInt(1).putInt(250).putInt(-1).putInt(3);
        b.position(150);
        b.putShort((short) 3);
        b.putShort((short) 0x0103).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0);
        entry(b, 0x0201, 4, 1, 200);
        entry(b, 0x0202, 4, 1, THUMB.length);
        b.putInt(0);
        b.position(200);
        b.put(THUMB);
        final byte[] t = Arrays.copyOf(b.array(), b.position()), led = "Exif\0\0".getBytes();
        return all(new byte[] { (byte) 0xFF, (byte) 0xE1, 0, (byte) (2 + led.length + t.length) }, led, t);
    }
    private static void entry(ByteBuffer b, int tag, int form, int count, int value) { b.putShort((short) tag).putShort((short) form).putInt(count).putInt(value); }
    private static File file(Context c, String name, byte[] b) throws IOException { final File f = new File(c.getCacheDir(), name); try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); } return f; }
    private static String tags(ExifInterface e, String... names) { final StringBuilder s = new StringBuilder(); for (String n : names) s.append(e.getAttribute(n)).append("; "); return s.toString(); }

    static String all(Context c) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final String[] asked = { "Make", "Orientation", "DateTime", "ExposureTime", "ExposureBiasValue", "PixelXDimension", "ImageWidth", "ImageLength", "Model", "LightSource" };
        final byte[] taken = jpeg(camera());
        final File photo = file(c, "photo.jpg", taken);
        final String told = "Lens; 8; 2026:07:01 10:20:30; 0.004; -1/3; 4000; 60; 40; null; 0; ";
        ExifInterface e = new ExifInterface(photo.getPath());
        is(bad, "a photo", told, tags(e, asked));
        is(bad, "its numbers", "8 -7 0.004 -7.0 -7 60", e.getAttributeInt("Orientation", -7) + " " + e.getAttributeInt("ExposureTime", -7) + " " + e.getAttributeDouble("ExposureTime", -7) + " " + e.getAttributeDouble("Make", -7) + " " + e.getAttributeInt("Model", -7) + " " + e.getAttributeInt("ImageWidth", 0));
        is(bad, "its thumbnail", "true true " + Arrays.toString(THUMB), e.hasThumbnail() + " " + e.isThumbnailCompressed() + " " + Arrays.toString(e.getThumbnail()));
        final long[] at = e.getThumbnailRange();
        is(bad, "where the thumbnail is", Arrays.toString(THUMB), at == null ? "nowhere" : Arrays.toString(Arrays.copyOfRange(taken, (int) at[0], (int) (at[0] + at[1]))));
        final long[] make = e.getAttributeRange("Make");
        is(bad, "where the maker is", "Lens\0", make == null ? "nowhere" : new String(taken, (int) make[0], (int) make[1]));
        is(bad, "read as a stream", told, tags(new ExifInterface(new ByteArrayInputStream(taken)), asked));
        is(bad, "its thumbnail by a stream", Arrays.toString(THUMB), Arrays.toString(new ExifInterface(new ByteArrayInputStream(taken)).getThumbnail()));
        try (FileInputStream in = new FileInputStream(photo)) { is(bad, "read by its descriptor", told, tags(new ExifInterface(in.getFD()), asked)); }

        /* Written: what was there stays, what is set is found again, what is taken away is gone; the picture itself is as it was. */
        e.setAttribute("Orientation", "1");
        e.setAttribute("Artist", "Somebody");
        e.setAttribute("Make", null);
        e.setAttribute("FNumber", "1.8");
        e.setAttribute("ISOSpeedRatings", "100");
        e.setAttribute("GPSLatitude", "54/1,19/1,1/1");
        e.setAttribute("GPSLatitudeRef", "N");
        e.setAttribute("GPSLongitude", "48/1,24/1,3050/100");
        e.setAttribute("GPSLongitudeRef", "W");
        e.setAttribute("GPSAltitude", "303/2");
        e.setAttribute("GPSAltitudeRef", "1");
        e.setAttribute("GPSTimeStamp", "10:20:30");
        e.setAttribute("PixelXDimension", "a word");
        e.saveAttributes();
        final String[] set = { "Orientation", "Artist", "Make", "FNumber", "ISOSpeedRatings", "GPSLatitude", "GPSLongitudeRef", "GPSTimeStamp", "DateTime", "ExposureBiasValue", "PixelXDimension", "ImageWidth" };
        final String now = "1; Somebody; null; 1.8; 100; 54/1,19/1,1/1; W; 10:20:30; 2026:07:01 10:20:30; -1/3; 4000; 60; ";
        final ExifInterface again = new ExifInterface(photo.getPath());
        is(bad, "written", now, tags(again, set));
        is(bad, "the thumbnail stays", Arrays.toString(THUMB), Arrays.toString(again.getThumbnail()));
        final float[] place = new float[2];
        is(bad, "where it was taken", "true 54.316944 -48.408474 -151.5", again.getLatLong(place) + " " + place[0] + " " + place[1] + " " + again.getAltitude(0));
        final byte[] after = new byte[(int) photo.length()];
        try (RandomAccessFile r = new RandomAccessFile(photo, "r")) { r.readFully(after); }
        final byte[] rest = all(SIZE, END);
        is(bad, "the picture as it was", true, after.length > rest.length && Arrays.equals(rest, Arrays.copyOfRange(after, after.length - rest.length, after.length)));
        try { e.getThumbnailRange(); is(bad, "a place asked for after that", "refused", "given"); } catch (IllegalStateException x) {}
        try (RandomAccessFile r = new RandomAccessFile(photo, "rw")) {
            final ExifInterface d = new ExifInterface(r.getFD());
            d.setAttribute("Artist", "Me");
            d.setAttribute("GPSLatitude", null);
            d.saveAttributes();
        }
        is(bad, "written by its descriptor", "Me; null; W; 1; ", tags(new ExifInterface(photo), "Artist", "GPSLatitude", "GPSLongitudeRef", "Orientation"));

        /* A photo that says nothing, a PNG, a WebP; what is no picture; what is not there. */
        final ExifInterface bare = new ExifInterface(new ByteArrayInputStream(jpeg()));
        is(bad, "one that says nothing", "0 0 false null 60 false", bare.getAttribute("Orientation") + " " + bare.getAttributeInt("Orientation", 1) + " " + bare.hasThumbnail() + " " + bare.getThumbnail() + " " + bare.getAttribute("ImageWidth") + " " + bare.getLatLong(place));
        final byte[][] heads = { hex("89504E470D0A1A0A 0000000D 49484452 0000003C 00000028 08 02 00 00 00 00000000 00000000 49454E44 AE426082"),
            hex("52494646 16000000 57454250 5650384C 0A000000 2F 3B C0 09 00 00 00 00 00 00") };
        for (int i = 0; i < heads.length; i++) {
            final File f = file(c, i == 0 ? "photo.png" : "photo.webp", heads[i]);
            for (int k = 0; k < 2; k++) {
                final ExifInterface p = new ExifInterface(f.getPath());
                p.setAttribute(k == 0 ? "Orientation" : "Artist", k == 0 ? "3" : "Two");
                p.saveAttributes();
            }
            final byte[] b = new byte[(int) f.length()];
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) { r.readFully(b); }
            is(bad, f.getName(), "3; Two; " + (i == 0 ? "" : "VP8X 8 59 39"), tags(new ExifInterface(f.getPath()), "Orientation", "Artist") + (i == 0 ? "" : new String(b, 12, 4) + " " + b[20] + " " + b[24] + " " + b[27]));
            f.delete();
        }
        final File none = file(c, "none.jpg", new byte[100]);
        final ExifInterface n = new ExifInterface(none.getPath());
        final StringBuilder no = new StringBuilder().append(n.getAttribute("Make")).append(' ').append(n.getAttributeInt("Orientation", 1));
        try { n.saveAttributes(); no.append(" saved"); } catch (IOException x) { no.append(" refused"); }
        try { new ExifInterface(new ByteArrayInputStream(jpeg())).saveAttributes(); no.append(" saved"); } catch (IOException x) { no.append(" refused"); }
        try { new ExifInterface(none.getPath() + "x"); no.append(" read"); } catch (FileNotFoundException x) { no.append(" not there"); }
        is(bad, "no picture", "null 0 refused refused not there", no);
        photo.delete();
        none.delete();
        return bad.toString();
    }
}

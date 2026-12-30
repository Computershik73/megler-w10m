// Added by the overlay: Windows Media's files (.wma, .wmv), of which a Lumia's own music is often made: what one says of itself, its length and its
// picture. Its sound is not taken apart here, as Android's extractors do not: it is for a player of Windows'.
package megler.media;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class Asf extends Container {
    /* The objects' names, as they stand in a file. */
    private static final String HEAD = "\u0030\u0026\u00B2\u0075\u008E\u0066\u00CF\u0011\u00A6\u00D9\u0000\u00AA\u0000\u0062\u00CE\u006C",
        SAID = "\u0033\u0026\u00B2\u0075\u008E\u0066\u00CF\u0011\u00A6\u00D9\u0000\u00AA\u0000\u0062\u00CE\u006C",
        MORE = "\u0040\u00A4\u00D0\u00D2\u0007\u00E3\u00D2\u0011\u0097\u00F0\u0000\u00A0\u00C9\u005E\u00A8\u0050",
        FILE = "\u00A1\u00DC\u00AB\u008C\u0047\u00A9\u00CF\u0011\u008E\u00E4\u0000\u00C0\u000C\u0020\u0053\u0065",
        EXTENSION = "\u00B5\u0003\u00BF\u005F\u002E\u00A9\u00CF\u0011\u008E\u00E3\u0000\u00C0\u000C\u0020\u0053\u0065",
        LIBRARY = "\u0094\u001C\u0023\u0044\u0098\u0094\u00D1\u0049\u00A1\u0041\u001D\u0013\u004E\u0045\u0070\u0054",
        VIDEO = "\u00C0\u00EF\u0019\u00BC\u004D\u005B\u00CF\u0011\u00A8\u00FD\u0000\u0080\u005F\\" + "\u0044\u002B",
        STREAM = "\u0091\u0007\u00DC\u00B7\u00B7\u00A9\u00CF\u0011\u008E\u00E6\u0000\u00C0\u000C\u0020\u0053\u0065";

    static boolean is(Bytes in) throws IOException { return in.is(0, HEAD); }
    @Override public boolean playable() { return false; }

    Asf(Bytes in) throws IOException {
        super(in);
        mime = "audio/x-ms-wma";
        objects(30, Math.min(in.le64(16), in.size() >= 0 ? in.size() : Long.MAX_VALUE));
    }
    private void objects(long at, long end) throws IOException {
        while (at + 24 <= end) {
            final long size = in.le64(at + 16), a = at + 24, e = at + size;
            if (size < 24 || e > end) return;
            if (in.is(at, FILE) && size >= 104) {
                /* (Hundreds of nanoseconds, with the milliseconds in it that are read ahead.) */
                final long us = in.le64(a + 40) / 10 - in.le64(a + 56) * 1000;
                if (us > 0) durationUs = us;
            } else if (in.is(at, SAID)) {
                final int title = in.le16(a), author = in.le16(a + 2);
                put(Tags.TITLE, a + 10, title);
                put(Tags.ARTIST, a + 10 + title, author);
            } else if (in.is(at, MORE)) {
                int n = in.le16(a);
                for (long p = a + 2; n-- > 0 && p + 2 <= e;) {
                    final int name = in.le16(p), kind = in.le16(p + 2 + name), length = in.le16(p + 4 + name);
                    said(words(p + 2, name), kind, p + 6 + name, length);
                    p += 6 + name + length;
                }
            } else if (in.is(at, EXTENSION)) objects(a + 22, e);
            else if (in.is(at, LIBRARY)) {
                /* (What is too long for the list above: a picture.) */
                int n = in.le16(a);
                for (long p = a + 2; n-- > 0 && p + 12 <= e;) {
                    final int name = in.le16(p + 4), kind = in.le16(p + 6);
                    final long length = in.le32(p + 8);
                    if (length > e - p) return;
                    said(words(p + 12, name), kind, p + 12 + name, length);
                    p += 12 + name + length;
                }
            } else if (in.is(at, STREAM) && in.is(a, VIDEO)) mime = "video/x-ms-wmv";
            at = e;
        }
    }
    private String words(long at, int bytes) throws IOException {
        final String s = new String(in.take(at, bytes & ~1), StandardCharsets.UTF_16LE);
        final int end = s.indexOf(0);
        return end >= 0 ? s.substring(0, end) : s;
    }
    private void put(int key, long at, int bytes) throws IOException { if (bytes > 1) tags.put(key, words(at, bytes)); }
    private void said(String name, int kind, long at, long length) throws IOException {
        if (name.equals("WM/Picture")) {
            /* (Its type, its length, what it is and what it is of, itself.) */
            if (in.words || length < 9 || length > 16 << 20) return;
            long p = at + 5;
            for (int k = 0; k < 2; k++) { while (p + 1 < at + length && in.le16(p) != 0) p += 2; p += 2; }
            if (p < at + length) tags.picture(in.take(p, at + length - p), in.u8(at));
            return;
        }
        if (length > 16384) return;
        final int key;
        switch (name) {
        case "WM/AlbumTitle": key = Tags.ALBUM; break;
        case "WM/AlbumArtist": key = Tags.ALBUM_ARTIST; break;
        case "WM/Genre": key = Tags.GENRE; break;
        case "WM/Year": key = Tags.YEAR; break;
        case "WM/TrackNumber": key = Tags.CD_TRACK; break;
        case "WM/PartOfSet": key = Tags.DISC; break;
        case "WM/Composer": key = Tags.COMPOSER; break;
        case "WM/Writer": key = Tags.WRITER; break;
        case "WM/IsCompilation": key = Tags.COMPILATION; break;
        default: return;
        }
        if (kind == 0) put(key, at, (int) length);
        else if ((kind == 2 || kind == 3) && length >= 4) tags.put(key, String.valueOf(in.le32(at)));
        else if (kind == 5 && length >= 2) tags.put(key, String.valueOf(in.le16(at)));
    }
}

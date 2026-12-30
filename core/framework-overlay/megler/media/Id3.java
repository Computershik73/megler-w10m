// Added by the overlay: ID3 tags, of the second kind before the sound (2.2, 2.3 and 2.4) and of the first behind it.
package megler.media;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

final class Id3 {
    private Id3() {}
    /** The tag at a place read; where what follows it is, or the place itself where there is none. */
    static long read(Bytes in, long at, Tags to) throws IOException {
        if (!in.is(at, "ID3")) return at;
        final int version = in.u8(at + 3), flags = in.u8(at + 5);
        final int size = in.u8(at + 6) << 21 | in.u8(at + 7) << 14 | in.u8(at + 8) << 7 | in.u8(at + 9);
        final long end = at + 10 + size + ((flags & 0x10) != 0 ? 10 : 0);
        if (version < 2 || version > 4 || size > 48 << 20) return end;
        if (in.words && (flags & 0x80) == 0) { words(in, at + 10, at + 10 + size, version, flags, to); return end; }
        byte[] b = new byte[size];
        final int got = in.read(at + 10, b, 0, size);
        if (got < size) b = java.util.Arrays.copyOf(b, got);
        if ((flags & 0x80) != 0 && version < 4) b = whole(b, 0, b.length);
        int i = 0;
        if ((flags & 0x40) != 0 && version > 2 && b.length >= 4) i = version == 4 ? safe(b, 0) : num(b, 0, 4) + 4;
        final int head = version == 2 ? 6 : 10, name = version == 2 ? 3 : 4;
        while (i + head <= b.length && b[i] != 0) {
            final String id = new String(b, i, name, StandardCharsets.ISO_8859_1);
            final int n = version == 2 ? num(b, i + 3, 3) : version == 3 ? num(b, i + 4, 4) : safe(b, i + 4), how = version == 2 ? 0 : num(b, i + 8, 2);
            i += head;
            if (n <= 0 || n > b.length - i) break;
            opened(id, b, i, i + n, version, how, to);
            i += n;
        }
        return end;
    }
    /* The words alone: each frame's head read where it stands, and what is no text passed over. */
    private static void words(Bytes in, long at, long end, int version, int flags, Tags to) throws IOException {
        if ((flags & 0x40) != 0 && version > 2 && at + 4 <= end) at += version == 4 ? safe(in.take(at, 4), 0) : in.u32(at) + 4;
        final int head = version == 2 ? 6 : 10, name = version == 2 ? 3 : 4;
        while (at + head <= end && in.u8(at) != 0) {
            final byte[] b = in.take(at, head);
            final int n = version == 2 ? num(b, 3, 3) : version == 3 ? num(b, 4, 4) : safe(b, 4), how = version == 2 ? 0 : num(b, 8, 2);
            at += head;
            if (n <= 0 || n > end - at) return;
            if (b[0] == 'T' && n <= 16384) opened(new String(b, 0, name, StandardCharsets.ISO_8859_1), in.take(at, n), 0, n, version, how, to);
            at += n;
        }
    }
    /* A frame, its own wrappings taken off; packed or ciphered ones are passed over. */
    private static void opened(String id, byte[] b, int from, int to, int version, int how, Tags t) {
        if (version == 3 ? (how & 0xC0) != 0 : version == 4 && (how & 0x0C) != 0) return;
        if (version == 3 && (how & 0x20) != 0) from++;
        if (version == 4) {
            if ((how & 0x40) != 0) from++;
            if ((how & 0x01) != 0) from += 4;
            if ((how & 0x02) != 0) { b = whole(b, from, to); from = 0; to = b.length; }
        }
        if (from < to) frame(id, b, from, to, t);
    }
    /** The one of the first kind, the file's last 128 bytes. */
    static void last(Bytes in, Tags to) throws IOException {
        final long at = in.size() - 128;
        if (at < 0 || in.far() || !in.is(at, "TAG")) return;
        final byte[] b = in.take(at, 128);
        to.put(Tags.TITLE, plain(b, 3, 33));
        to.put(Tags.ARTIST, plain(b, 33, 63));
        to.put(Tags.ALBUM, plain(b, 63, 93));
        to.put(Tags.YEAR, plain(b, 93, 97));
        if (b[125] == 0 && b[126] != 0) to.put(Tags.CD_TRACK, String.valueOf(b[126] & 0xFF));
        to.put(Tags.GENRE, Tags.genre(b[127] & 0xFF));
    }
    private static int num(byte[] b, int at, int n) { int v = 0; for (int i = 0; i < n; i++) v = v << 8 | b[at + i] & 0xFF; return v; }
    private static int safe(byte[] b, int at) { return (b[at] & 0x7F) << 21 | (b[at + 1] & 0x7F) << 14 | (b[at + 2] & 0x7F) << 7 | b[at + 3] & 0x7F; }
    /* "Unsynchronised": a zero put behind each FF. */
    private static byte[] whole(byte[] b, int from, int to) {
        final byte[] r = new byte[to - from];
        int n = 0;
        for (int i = from; i < to; i++) { r[n++] = b[i]; if (b[i] == (byte) 0xFF && i + 1 < to && b[i + 1] == 0) i++; }
        return java.util.Arrays.copyOf(r, n);
    }
    private static void frame(String id, byte[] b, int from, int to, Tags t) {
        switch (id) {
        case "TIT2": case "TT2": t.put(Tags.TITLE, text(b, from, to)); break;
        case "TPE1": case "TP1": t.put(Tags.ARTIST, text(b, from, to)); break;
        case "TPE2": case "TP2": t.put(Tags.ALBUM_ARTIST, text(b, from, to)); break;
        case "TALB": case "TAL": t.put(Tags.ALBUM, text(b, from, to)); break;
        case "TCOM": case "TCM": t.put(Tags.COMPOSER, text(b, from, to)); break;
        case "TEXT": case "TXT": t.put(Tags.WRITER, text(b, from, to)); break;
        case "TRCK": case "TRK": t.put(Tags.CD_TRACK, text(b, from, to)); break;
        case "TPOS": case "TPA": t.put(Tags.DISC, text(b, from, to)); break;
        case "TCMP": case "TCP": t.put(Tags.COMPILATION, text(b, from, to)); break;
        case "TYER": case "TYE": case "TDRC": { final String y = text(b, from, to); t.put(Tags.YEAR, y.length() > 4 ? y.substring(0, 4) : y); break; }
        case "TCON": case "TCO": {
            String g = text(b, from, to);
            /* ("(17)", "17", or "(4)Eurodisco".) */
            final int close = g.startsWith("(") ? g.indexOf(')') : -1;
            final String n = close > 0 ? g.substring(1, close) : g;
            String named = null;
            try { named = Tags.genre(Integer.parseInt(n)); } catch (NumberFormatException e) {}
            if (close > 0 && close + 1 < g.length()) g = g.substring(close + 1);
            else if (named != null) g = named;
            t.put(Tags.GENRE, g);
            break;
        }
        case "APIC": case "PIC": {
            final int how = b[from++];
            if (id.equals("PIC")) from += 3; else { while (from < to && b[from] != 0) from++; from++; }
            if (from >= to) break;
            final int type = b[from++];
            if (how == 1 || how == 2) { while (from + 1 < to && (b[from] != 0 || b[from + 1] != 0)) from += 2; from += 2; } else { while (from < to && b[from] != 0) from++; from++; }
            if (from < to) t.picture(java.util.Arrays.copyOfRange(b, from, to), type);
            break;
        }
        }
    }
    private static String text(byte[] b, int from, int to) {
        final int how = b[from++];
        if (from >= to) return "";
        if (how == 0) return plain(b, from, to);
        Charset c = StandardCharsets.UTF_8;
        if (how == 1 || how == 2) {
            c = StandardCharsets.UTF_16BE;
            if (to - from >= 2 && b[from] == (byte) 0xFF && b[from + 1] == (byte) 0xFE) { c = StandardCharsets.UTF_16LE; from += 2; }
            else if (to - from >= 2 && b[from] == (byte) 0xFE && b[from + 1] == (byte) 0xFF) from += 2;
        }
        final String s = new String(b, from, to - from, c);
        final int end = s.indexOf(0);
        return end >= 0 ? s.substring(0, end) : s;
    }
    /* A text that says it is Latin-1 and is more often than not in the phone's own letters: UTF-8 where it is that; Windows' Cyrillic where the letters are so many that nothing else would be, as Android guesses by its languages. */
    private static String plain(byte[] b, int from, int to) {
        int end = from, high = 0, cyrillic = 0;
        while (end < to && b[end] != 0) { final int c = b[end++] & 0xFF; if (c >= 0x80) { high++; if (c >= 0xC0 || c == 0xA8 || c == 0xB8) cyrillic++; } }
        if (high == 0) return new String(b, from, end - from, StandardCharsets.ISO_8859_1);
        try { return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b, from, end - from)).toString(); } catch (java.nio.charset.CharacterCodingException e) {}
        if (cyrillic * 10 >= high * 9 && high * 2 >= end - from) try { return new String(b, from, end - from, "windows-1251"); } catch (java.io.UnsupportedEncodingException e) {}
        return new String(b, from, end - from, StandardCharsets.ISO_8859_1);
    }
}

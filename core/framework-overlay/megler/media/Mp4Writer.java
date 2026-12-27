// Added by the overlay: an MP4 written, for android.media.MediaMuxer: the samples into the file as they come, one track's after another's, and behind them
// what says where they are and when, with an edit list where the sound or the picture begins later or before the film does.
package megler.media;

import android.media.MediaCodec;
import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

public final class Mp4Writer {
    private static final int MOVIE_SCALE = 10000;
    private final FileChannel mTo;
    private final boolean mMobile;
    private final ArrayList<Line> mLines = new ArrayList<>();
    private final long mDataAt;
    private long mAt;
    private Line mLast;

    private static final class Line {
        final MediaFormat format;
        final String mime;
        final boolean video, units;
        final int scale;
        int count, chunks;
        int[] size = new int[256], in = new int[64];
        long[] time = new long[256], chunk = new long[64];
        boolean[] sync = new boolean[256];
        byte[][] csd = new byte[3][];
        Line(MediaFormat f) {
            format = f;
            mime = f.getString(MediaFormat.KEY_MIME);
            video = mime.startsWith("video/");
            units = mime.equals("video/avc") || mime.equals("video/hevc");
            scale = video ? 90000 : f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            for (int i = 0; i < 3; i++) { final ByteBuffer b = f.getByteBuffer("csd-" + i); if (b != null) { final ByteBuffer d = b.duplicate(); d.position(0); csd[i] = new byte[d.remaining()]; d.get(csd[i]); } }
        }
    }

    /** mobile: a 3GP file. */
    public Mp4Writer(FileChannel to, boolean mobile) throws IOException {
        mTo = to;
        mMobile = mobile;
        to.position(0);
        to.truncate(0);
        put(box("ftyp", mobile ? "3gp4" : "mp42", 0, mobile ? "3gp4isom" : "isommp42"));
        /* (Its size is not known yet, and may take eight bytes.) */
        mDataAt = mAt;
        put(all(1, "mdat", 0, 16));
    }
    private void put(byte[] b) throws IOException { put(ByteBuffer.wrap(b)); }
    private void put(ByteBuffer b) throws IOException { mAt += b.remaining(); while (b.hasRemaining()) mTo.write(b); }

    /** Whether such a track can be written. */
    public static boolean takes(String mime) {
        switch (mime) {
        case "video/avc": case "video/hevc": case "video/mp4v-es": case "video/3gpp": case "video/av01": case "audio/mp4a-latm": case "audio/3gpp": case "audio/amr-wb": case "audio/opus": case "audio/mpeg": return true;
        default: return false;
        }
    }
    public int add(MediaFormat f) { mLines.add(new Line(f)); return mLines.size() - 1; }
    public int tracks() { return mLines.size(); }

    public void write(int track, ByteBuffer from, int off, int size, long timeUs, int flags) throws IOException {
        final Line t = mLines.get(track);
        final ByteBuffer b = from.duplicate();
        b.clear();
        b.position(off);
        b.limit(off + size);
        if ((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            if (t.count == 0 && t.csd[0] == null && size > 0) { t.csd[0] = new byte[size]; b.get(t.csd[0]); }
            return;
        }
        if (size == 0) return;
        if (mLast != t) { if (t.chunks == t.chunk.length) { t.chunk = Arrays.copyOf(t.chunk, 2 * t.chunks); t.in = Arrays.copyOf(t.in, 2 * t.chunks); } t.chunk[t.chunks++] = mAt; mLast = t; }
        final long at = mAt;
        if (t.units) { final byte[] s = new byte[size]; b.get(s); put(units(s)); } else put(b);
        if (t.count == t.size.length) { final int n = 2 * t.count; t.size = Arrays.copyOf(t.size, n); t.time = Arrays.copyOf(t.time, n); t.sync = Arrays.copyOf(t.sync, n); }
        t.size[t.count] = (int) (mAt - at);
        t.time[t.count] = timeUs;
        t.sync[t.count++] = !t.video || (flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
        t.in[t.chunks - 1]++;
    }
    /** Its units, each led by a start code, led by their lengths; one that has none is a unit whole. */
    private static byte[] units(byte[] s) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream(s.length + 16);
        for (byte[] u : split(s)) { o.write(u.length >> 24); o.write(u.length >> 16); o.write(u.length >> 8); o.write(u.length); o.write(u, 0, u.length); }
        return o.toByteArray();
    }
    private static ArrayList<byte[]> split(byte[] s) {
        final ArrayList<byte[]> all = new ArrayList<>();
        int from = s.length > 3 && s[0] == 0 && s[1] == 0 && (s[2] == 1 || s[2] == 0 && s[3] == 1) ? -1 : 0;
        if (from == 0) { if (s.length > 0) all.add(s); return all; }
        for (int i = 0; i <= s.length; i++) {
            final boolean code = i + 2 < s.length && s[i] == 0 && s[i + 1] == 0 && s[i + 2] == 1;
            if (!code && i < s.length) continue;
            if (from >= 0) { int end = i; while (end > from && s[end - 1] == 0 && code) end--; if (end > from) all.add(Arrays.copyOfRange(s, from, end)); }
            from = i + 3;
            i += 2;
        }
        return all;
    }

    // ---- what says where they are
    private static byte[] all(Object... parts) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Object p : parts) {
            final byte[] b = p instanceof byte[] ? (byte[]) p : p instanceof String ? ((String) p).getBytes(StandardCharsets.ISO_8859_1) : p instanceof Short ? new byte[] { (byte) ((Short) p >> 8), (byte) (short) (Short) p }
                : p instanceof Byte ? new byte[] { (Byte) p } : p instanceof Long ? ByteBuffer.allocate(8).putLong((Long) p).array() : ByteBuffer.allocate(4).putInt((Integer) p).array();
            o.write(b, 0, b.length);
        }
        return o.toByteArray();
    }
    private static byte[] box(String type, Object... parts) { final byte[] in = all(parts); return all(in.length + 8, type, in); }
    /** The film's end: the times are counted from where the first of its tracks begins. */
    public void finish(int turned, String place) throws IOException {
        final long end = mAt;
        mTo.position(mDataAt + 8);
        final ByteBuffer size = ByteBuffer.allocate(8);
        size.putLong(end - mDataAt).flip();
        while (size.hasRemaining()) mTo.write(size);
        mTo.position(end);
        long begins = Long.MAX_VALUE;
        for (Line t : mLines) if (t.count > 0) begins = Math.min(begins, Math.max(0, first(t)));
        final ByteArrayOutputStream traks = new ByteArrayOutputStream();
        long lasts = 0;
        int number = 0;
        for (Line t : mLines) {
            if (t.count == 0) continue;
            final long[] told = new long[1];
            final byte[] b = trak(t, ++number, begins, turned, told);
            traks.write(b, 0, b.length);
            lasts = Math.max(lasts, told[0]);
        }
        if (number == 0) throw new IOException("a film of nothing");
        final int now = (int) (System.currentTimeMillis() / 1000 + 2082844800L);
        put(box("moov", box("mvhd", 0, now, now, MOVIE_SCALE, (int) lasts, 0x10000, (short) 0x100, new byte[10], 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000, new byte[24], number + 1),
            place != null ? box("udta", box("\u00A9xyz", (short) place.length(), (short) 0x15C7, place)) : new byte[0], traks.toByteArray()));
    }
    private static long first(Line t) { long f = Long.MAX_VALUE; for (int i = 0; i < t.count; i++) f = Math.min(f, t.time[i]); return f; }
    private static long ticks(long us, int scale) { return Math.floorDiv(us * scale + 500000, 1000000L); }

    private byte[] trak(Line t, int number, long begins, int turned, long[] told) throws IOException {
        final int n = t.count;
        /* The samples lie in the order they are decoded in: the times they are shown at, sorted, are when they are decoded; what that leaves is each one's own delay. */
        final long[] shown = new long[n];
        long due = Long.MIN_VALUE;
        final int each = t.mime.equals("audio/mp4a-latm") ? 1024 : t.mime.equals("audio/mpeg") ? t.scale >= 32000 ? 1152 : 576 : 0;
        for (int i = 0; i < n; i++) { shown[i] = ticks(t.time[i], t.scale); if (each > 0) { if (i > 0 && Math.abs(shown[i] - due) <= 2) shown[i] = due; due = shown[i] + each; } }
        final long[] decoded = shown.clone();
        Arrays.sort(decoded);
        final long zero = decoded[0];
        long late = 0;
        for (int i = 0; i < n; i++) late = Math.max(late, decoded[i] - shown[i]);
        final ByteArrayOutputStream stts = new ByteArrayOutputStream(), ctts = new ByteArrayOutputStream(), stss = new ByteArrayOutputStream(), stsc = new ByteArrayOutputStream(), stsz = new ByteArrayOutputStream(), stco = new ByteArrayOutputStream();
        int nStts = 0, nCtts = 0, nStss = 0, nStsc = 0;
        long length = 0;
        for (int i = 0, run = 0; i < n; i++) {
            final long d = i + 1 < n ? decoded[i + 1] - decoded[i] : each > 0 ? each : n > 1 ? decoded[n - 1] - decoded[n - 2] : t.video ? t.scale / 30 : 160;
            length += d;
            run++;
            final long next = i + 2 < n ? decoded[i + 2] - decoded[i + 1] : i + 1 < n ? each > 0 ? each : decoded[n - 1] - decoded[n - 2] : -1;
            if (next != d) { put(stts, run, (int) d); nStts++; run = 0; }
        }
        for (int i = 0, run = 0; i < n; i++) { run++; final long d = shown[i] - decoded[i]; if (i + 1 == n || shown[i + 1] - decoded[i + 1] != d) { put(ctts, run, (int) (d + late)); nCtts++; run = 0; } }
        boolean every = true;
        for (int i = 0; i < n; i++) { if (t.sync[i]) { put(stss, i + 1); nStss++; } else every = false; put(stsz, t.size[i]); }
        for (int i = 0; i < t.chunks; i++) if (i == 0 || t.in[i] != t.in[i - 1]) { put(stsc, i + 1, t.in[i], 1); nStsc++; }
        final long from = ticks(begins, t.scale), before = Math.max(0, from - zero), after = Math.max(0, zero - from);
        final boolean far = mAt > 0xFFFFFFFFL;
        for (int i = 0; i < t.chunks; i++) if (far) put(stco, (int) (t.chunk[i] >> 32), (int) t.chunk[i]); else put(stco, (int) t.chunk[i]);
        final byte[] none = new byte[0], stbl = box("stbl", box("stsd", 0, 1, entry(t)), box("stts", 0, nStts, stts.toByteArray()), late > 0 ? box("ctts", 0, nCtts, ctts.toByteArray()) : none, !every ? box("stss", 0, nStss, stss.toByteArray()) : none,
            box("stsc", 0, nStsc, stsc.toByteArray()), box("stsz", 0, 0, n, stsz.toByteArray()), box(far ? "co64" : "stco", 0, t.chunks, stco.toByteArray()),
            /* (A decoder of AAC needs the packet before the one it begins with.) */
            before > 0 && each == 1024 ? all(box("sgpd", 0x01000000, "roll", 2, 1, (short) -1), box("sbgp", 0, "roll", 1, n, 1)) : none);

        /* (What was put before the sound is left out; what begins later waits.) */
        final int wait = (int) (after * MOVIE_SCALE / t.scale), plays = (int) ((length - before) * MOVIE_SCALE / t.scale);
        told[0] = wait + plays;
        final byte[] edits = wait == 0 && before + late == 0 ? none : box("edts", wait > 0 ? box("elst", 0, 2, wait, -1, 0x10000, plays, (int) (before + late), 0x10000) : box("elst", 0, 1, plays, (int) (before + late), 0x10000));
        final int now = (int) (System.currentTimeMillis() / 1000 + 2082844800L), w = t.video ? t.format.getInteger(MediaFormat.KEY_WIDTH) : 0, h = t.video ? t.format.getInteger(MediaFormat.KEY_HEIGHT) : 0, one = 0x10000;
        final int[] m = !t.video || turned == 0 ? new int[] { one, 0, 0, one } : turned == 90 ? new int[] { 0, one, -one, 0 } : turned == 180 ? new int[] { -one, 0, 0, -one } : new int[] { 0, -one, one, 0 };
        String said = t.format.getString(MediaFormat.KEY_LANGUAGE);
        if (said == null || !said.matches("[a-z]{3}")) said = "und";
        return box("trak", box("tkhd", 7, now, now, number, 0, wait + plays, new byte[8], (short) 0, (short) 0, (short) (t.video ? 0 : 0x100), (short) 0, m[0], m[1], 0, m[2], m[3], 0, 0, 0, 0x40000000, w << 16, h << 16), edits,
            box("mdia", box("mdhd", 0, now, now, t.scale, (int) length, (short) (said.charAt(0) - 96 << 10 | said.charAt(1) - 96 << 5 | said.charAt(2) - 96), (short) 0), box("hdlr", 0, 0, t.video ? "vide" : "soun", new byte[12], t.video ? "VideoHandle\0" : "SoundHandle\0"),
                box("minf", t.video ? box("vmhd", 1, new byte[8]) : box("smhd", 0, 0), box("dinf", box("dref", 0, 1, box("url ", 1))), stbl)));
    }
    private static void put(ByteArrayOutputStream to, int... v) { for (int i : v) { to.write(i >> 24); to.write(i >> 16); to.write(i >> 8); to.write(i); } }
    private static byte[] descriptor(int tag, byte[] b) { return all((byte) tag, (byte) 0x80, (byte) 0x80, (byte) (0x80 | b.length >> 7), (byte) (b.length & 127), b); }
    private static byte[] esds(int kind, int stream, int rate, byte[] config) {
        return box("esds", 0, descriptor(3, all((short) 0, (byte) 0, descriptor(4, all((byte) kind, (byte) (stream << 2 | 1), (byte) 0, (short) 6144, rate, rate, config != null ? descriptor(5, config) : new byte[0])), descriptor(6, new byte[] { 2 }))));
    }
    private byte[] entry(Line t) throws IOException {
        if (t.video) {
            final Object[] head = { 0, 1, new byte[16], (short) t.format.getInteger(MediaFormat.KEY_WIDTH), (short) t.format.getInteger(MediaFormat.KEY_HEIGHT), 0x480000, 0x480000, 0, (short) 1, new byte[32], (short) 24, (short) -1 };
            final byte[] h = all(head);
            switch (t.mime) {
            case "video/avc": return box("avc1", h, box("avcC", avc(t)));
            case "video/hevc": return box("hvc1", h, box("hvcC", hevc(t)));
            case "video/av01": return box("av01", h, box("av1C", t.csd[0] != null ? t.csd[0] : new byte[] { (byte) 0x81, 0, 0, 0 }));
            case "video/3gpp": return box("s263", h, box("d263", "mglr", (byte) 0, (byte) 10, (byte) 0));
            default: return box("mp4v", h, esds(0x20, 4, t.format.getInteger(MediaFormat.KEY_BIT_RATE, 0), t.csd[0]));
            }
        }
        final byte[] h = all(0, 1, 0, 0, (short) t.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), (short) 16, 0, (short) (t.scale < 65536 ? t.scale : 0), (short) 0);
        switch (t.mime) {
        case "audio/3gpp": return box("samr", h, box("damr", "mglr", (byte) 0, (short) 0x81FF, (byte) 0, (byte) 1));
        case "audio/amr-wb": return box("sawb", h, box("damr", "mglr", (byte) 0, (short) 0x83FF, (byte) 0, (byte) 1));
        case "audio/opus": {
            final byte[] o = t.csd[0];
            if (o == null || o.length < 19) throw new IOException("Opus without its head");
            return box("Opus", h, box("dOps", (byte) 0, o[9], o[11], o[10], o[15], o[14], o[13], o[12], o[17], o[16], Arrays.copyOfRange(o, 18, o.length)));
        }
        case "audio/mpeg": return box("mp4a", h, esds(t.scale >= 32000 ? 0x6B : 0x69, 5, t.format.getInteger(MediaFormat.KEY_BIT_RATE, 0), null));
        default:
            byte[] config = t.csd[0];
            if (config == null) { int i = 0; while (i < 12 && Units.rate(i) != t.scale) i++; config = Units.aac(2, i, t.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)); }
            return box("mp4a", h, esds(0x40, 5, t.format.getInteger(MediaFormat.KEY_BIT_RATE, 0), config));
        }
    }
    private static ArrayList<byte[]> sets(Line t) { final ArrayList<byte[]> all = new ArrayList<>(); for (byte[] c : t.csd) if (c != null) all.addAll(split(c)); return all; }
    private static byte[] avc(Line t) throws IOException {
        final ByteArrayOutputStream s = new ByteArrayOutputStream(), p = new ByteArrayOutputStream();
        byte[] one = null;
        int ns = 0, np = 0;
        for (byte[] u : sets(t)) { final int kind = u[0] & 31; final byte[] led = all((short) u.length, u); if (kind == 7) { if (one == null) one = u; s.write(led); ns++; } else if (kind == 8) { p.write(led); np++; } }
        if (one == null || one.length < 4 || np == 0) throw new IOException("H.264 without its parameter sets");
        return all((byte) 1, one[1], one[2], one[3], (byte) 0xFF, (byte) (0xE0 | ns), s.toByteArray(), (byte) np, p.toByteArray());
    }
    private static byte[] hevc(Line t) throws IOException {
        final ByteArrayOutputStream arrays = new ByteArrayOutputStream();
        byte[] seq = null;
        int kinds = 0;
        final ArrayList<byte[]> all = sets(t);
        for (int kind : new int[] { 32, 33, 34, 39, 40 }) {
            final ByteArrayOutputStream o = new ByteArrayOutputStream();
            int n = 0;
            for (byte[] u : all) if ((u[0] >> 1 & 63) == kind) { if (kind == 33 && seq == null) seq = u; o.write(all((short) u.length, u)); n++; }
            if (n > 0) { arrays.write(all((byte) (kind | (kind < 39 ? 0x80 : 0)), (short) n, o.toByteArray())); kinds++; }
        }
        if (seq == null || seq.length < 15) throw new IOException("H.265 without its parameter sets");
        /* (Its profile, tier and level as the sequence has them, without the bytes that keep start codes out of it.) */
        final ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (int i = 0, zeros = 0; i < seq.length; i++) { if (zeros >= 2 && seq[i] == 3) { zeros = 0; continue; } raw.write(seq[i]); zeros = seq[i] == 0 ? zeros + 1 : 0; }
        final byte[] r = raw.toByteArray();
        final int layers = (r[2] >> 1 & 7) + 1, depth = (r[3] & 31) == 2 ? 2 : 0;
        return all((byte) 1, Arrays.copyOfRange(r, 3, 15), (short) 0xF000, (byte) 0xFC, (byte) 0xFD, (byte) (0xF8 | depth), (byte) (0xF8 | depth), (short) 0, (byte) (layers << 3 | (r[2] & 1) << 2 | 3), (byte) kinds, arrays.toByteArray());
    }
}

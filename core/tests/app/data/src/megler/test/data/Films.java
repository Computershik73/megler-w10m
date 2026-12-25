package megler.test.data;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Media files as an app reads them itself: an MP4 made here out of the stream the decoders are tested with (its pictures out of order, turned, with a title and a cover), whole and in fragments; the sounds among the assets
 (tone.flac and tone-flac.mka are the same half second made by ffmpeg, in two channels at 22050 Hz); and the sounds that every phone decodes. */
final class Films {
    private Films() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    // ---- an MP4 written
    private static byte[] all(Object... parts) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Object p : parts) {
            final byte[] b = p instanceof byte[] ? (byte[]) p : p instanceof String ? ((String) p).getBytes(StandardCharsets.ISO_8859_1) : p instanceof Short ? new byte[] { (byte) ((Short) p >> 8), (byte) (short) (Short) p }
                : p instanceof Byte ? new byte[] { (Byte) p } : ByteBuffer.allocate(4).putInt((Integer) p).array();
            o.write(b, 0, b.length);
        }
        return o.toByteArray();
    }
    private static byte[] box(String type, Object... parts) { final byte[] in = all(parts); return all(in.length + 8, type, in); }
    private static byte[] ints(int... v) { final ByteBuffer b = ByteBuffer.allocate(4 * v.length); for (int i : v) b.putInt(i); return b.array(); }
    /* The units of a sample led by start codes, led by their lengths. */
    private static byte[] units(byte[] b) {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        int from = -1;
        for (int i = 0; i <= b.length; i++) {
            final boolean code = i + 3 <= b.length && b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1;
            if (!code && i < b.length) continue;
            if (from >= 0) { int end = i; if (code && end > from && b[end - 1] == 0) end--; final byte[] n = Arrays.copyOfRange(b, from, end); o.write(ints(n.length), 0, 4); o.write(n, 0, n.length); }
            from = i + 3;
            i += 2;
        }
        return o.toByteArray();
    }
    private static final int SCALE = 30000, STEP = 1000, SHIFT = 2000;
    private static byte[] film(int width, int height, List<byte[]> csd, List<byte[]> samples, List<Long> times, byte[] cover, boolean fragments) {
        final int n = samples.size();
        final byte[][] in = new byte[n][];
        final int[] sizes = new int[n], shifts = new int[n];
        for (int i = 0; i < n; i++) { in[i] = units(samples.get(i)); sizes[i] = in[i].length; shifts[i] = Math.round(times.get(i) * SCALE / 1e6f) + SHIFT - i * STEP; }
        final byte[] sps = Arrays.copyOfRange(csd.get(0), 4, csd.get(0).length), pps = Arrays.copyOfRange(csd.get(1), 4, csd.get(1).length);
        final byte[] avcC = box("avcC", (byte) 1, sps[1], sps[2], sps[3], (byte) 0xFF, (byte) 0xE1, (short) sps.length, sps, (byte) 1, (short) pps.length, pps);
        final byte[] entry = box("avc1", 0, 1, new byte[16], (short) width, (short) height, 0x480000, 0x480000, 0, (short) 1, new byte[32], (short) 24, (short) -1, avcC);
        final byte[] ftyp = box("ftyp", "isom", 0, "isomavc1");
        final byte[] data = all((Object[]) in);
        final byte[] mdat = box("mdat", data);
        final ByteArrayOutputStream ctts = new ByteArrayOutputStream();
        for (int s : shifts) { final byte[] b = ints(1, s); ctts.write(b, 0, 8); }
        final int count = fragments ? 0 : n, length = fragments ? 0 : n * STEP;
        final byte[] stbl = box("stbl", box("stsd", 0, 1, entry), box("stts", 0, fragments ? 0 : 1, fragments ? new byte[0] : ints(n, STEP)), box("ctts", 0, count, fragments ? new byte[0] : ctts.toByteArray()),
            box("stss", 0, fragments ? 0 : 2, fragments ? new byte[0] : ints(1, 13)), box("stsc", 0, fragments ? 0 : 1, fragments ? new byte[0] : ints(1, n, 1)), box("stsz", 0, 0, count, fragments ? new byte[0] : ints(sizes)),
            box("stco", 0, fragments ? 0 : 1, fragments ? new byte[0] : ints(ftyp.length + 8)));
        /* (A quarter turn to the right.) */
        final byte[] trak = box("trak", box("tkhd", 7, 0, 0, 1, 0, length / 30, new byte[16], ints(0, 0x10000, 0, -0x10000, 0, 0, 0, 0, 0x40000000), width << 16, height << 16),
            box("edts", box("elst", 0, 1, length / 30, SHIFT, 0x10000)),
            box("mdia", box("mdhd", 0, 0, 0, SCALE, length, (short) (('r' - 96) << 10 | ('u' - 96) << 5 | 's' - 96), (short) 0), box("hdlr", 0, 0, "vide", new byte[13]),
                box("minf", box("vmhd", 1, new byte[8]), box("dinf", box("dref", 0, 1, box("url ", 1))), stbl)));
        final byte[] said = box("udta", box("meta", 0, box("hdlr", 0, 0, "mdir", "appl", new byte[9]), box("ilst", box("\u00A9nam", box("data", 1, 0, "A film".getBytes(StandardCharsets.UTF_8))),
            box("\u00A9ART", box("data", 1, 0, "Кто-то".getBytes(StandardCharsets.UTF_8))), box("trkn", box("data", 0, 0, (short) 0, (short) 3, (short) 12, (short) 0)), box("covr", box("data", 14, 0, cover)))));
        final byte[] mvhd = box("mvhd", 0, 0x9B0B5180, 0, 1000, length / 30, 0x10000, (short) 0x100, new byte[10], ints(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000), new byte[24], 2);
        if (!fragments) return all(ftyp, mdat, box("moov", mvhd, trak, said));
        /* Two fragments of twelve. */
        final byte[] moov = box("moov", mvhd, trak, box("mvex", box("trex", 0, 1, 1, STEP, 0, 0x10000)), said);
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(ftyp, 0, ftyp.length);
        o.write(moov, 0, moov.length);
        for (int f = 0; f < 2; f++) {
            final ByteArrayOutputStream run = new ByteArrayOutputStream(), bytes = new ByteArrayOutputStream();
            for (int i = 12 * f; i < 12 * f + 12; i++) { final byte[] b = ints(sizes[i], shifts[i]); run.write(b, 0, 8); bytes.write(in[i], 0, in[i].length); }
            byte[] moof = null;
            for (int pass = 0, at = 0; pass < 2; pass++) { moof = box("moof", box("mfhd", 0, f + 1), box("traf", box("tfhd", 0x20000, 1), box("tfdt", 0, 12 * f * STEP), box("trun", 0x01000A05, 12, at, 0x2000000, run.toByteArray()))); at = moof.length + 8; }
            o.write(moof, 0, moof.length);
            final byte[] d = box("mdat", bytes.toByteArray());
            o.write(d, 0, d.length);
        }
        return o.toByteArray();
    }
    private static MediaDataSource source(byte[] b) {
        return new MediaDataSource() {
            @Override public int readAt(long at, byte[] to, int off, int n) { if (at >= b.length) return -1; n = (int) Math.min(n, b.length - at); System.arraycopy(b, (int) at, to, off, n); return n; }
            @Override public long getSize() { return b.length; }
            @Override public void close() {}
        };
    }
    /* Each picture of the stream is one grey: which it is. */
    private static String which(Bitmap b) { return b == null ? "none" : b.getWidth() + "x" + b.getHeight() + " " + Math.round(Color.green(b.getPixel(b.getWidth() / 2, b.getHeight() / 2)) * 219 / 255f / 8); }

    static String film(Context c, int width, int height, List<byte[]> csd, List<byte[]> samples, List<Long> times) throws IOException {
        final StringBuilder bad = new StringBuilder();
        final byte[] cover = { 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        for (int kind = 0; kind < 2; kind++) {
            final String of = kind == 0 ? "" : "in fragments: ";
            final byte[] film = film(width, height, csd, samples, times, cover, kind == 1);
            final MediaExtractor x = new MediaExtractor();
            x.setDataSource(source(film));
            final MediaFormat f = x.getTrackFormat(0);
            is(bad, of + "what the track is", "1 video/avc " + width + " " + height + " 90 rus true true", x.getTrackCount() + " " + f.getString(MediaFormat.KEY_MIME) + " " + f.getInteger(MediaFormat.KEY_WIDTH) + " " + f.getInteger(MediaFormat.KEY_HEIGHT) + " "
                + f.getInteger("rotation-degrees") + " " + f.getString(MediaFormat.KEY_LANGUAGE) + " " + ByteBuffer.wrap(csd.get(0)).equals(f.getByteBuffer("csd-0")) + " " + ByteBuffer.wrap(csd.get(1)).equals(f.getByteBuffer("csd-1")));
            is(bad, of + "nothing before a track is chosen", "-1 -1 -1", x.getSampleTime() + " " + x.getSampleTrackIndex() + " " + x.readSampleData(ByteBuffer.allocate(10), 0));
            x.selectTrack(0);
            final ByteBuffer room = ByteBuffer.allocateDirect(4096);
            final StringBuilder begins = new StringBuilder();
            int n = 0, right = 0;
            do {
                final int size = x.readSampleData(room, 5);
                final byte[] got = new byte[size];
                room.get(got);
                if (Arrays.equals(units(got), units(samples.get(n))) && Math.abs(x.getSampleTime() - times.get(n)) <= 50 && x.getSampleTrackIndex() == 0) right++;
                if ((x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) begins.append(n).append(' ');
                n++;
            } while (x.advance() && n < 100);
            is(bad, of + "its samples", "24 24 0 12  -1 false", n + " " + right + " " + begins + " " + x.getSampleTime() + " " + x.advance());
            final StringBuilder to = new StringBuilder();
            for (int[] s : new int[][] { { 500000, 0 }, { 100000, 0 }, { 100000, 1 }, { 500000, 1 }, { 150000, 2 }, { 250000, 2 } }) { x.seekTo(s[0], s[1]); to.append(x.getSampleTime() < 0 ? -1 : (x.getSampleTime() + 500) / 1000).append(' '); }
            is(bad, of + "gone to", "400 0 400 -1 0 400 ", to);
            x.release();

            final MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(source(film));
            final StringBuilder said = new StringBuilder();
            for (int k : new int[] { MediaMetadataRetriever.METADATA_KEY_MIMETYPE, MediaMetadataRetriever.METADATA_KEY_DURATION, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,
                MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO, MediaMetadataRetriever.METADATA_KEY_TITLE, MediaMetadataRetriever.METADATA_KEY_ARTIST, MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER, MediaMetadataRetriever.METADATA_KEY_ALBUM })
                said.append(r.extractMetadata(k)).append("; ");
            is(bad, of + "what it says of itself", "video/mp4; 800; " + width + "; " + height + "; 90; yes; null; A film; Кто-то; 3/12; null; ", said);
            is(bad, of + "its cover", true, Arrays.equals(cover, r.getEmbeddedPicture()));
            final String turned = height + "x" + width + " ";
            is(bad, of + "its first picture, and those one can begin with", turned + "0, " + turned + "12, " + turned + "0, " + turned + "12", which(r.getFrameAtTime(0)) + ", " + which(r.getFrameAtTime(500000, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC)) + ", "
                + which(r.getFrameAtTime(100000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)) + ", " + which(r.getFrameAtTime(100000, MediaMetadataRetriever.OPTION_NEXT_SYNC)));
            is(bad, of + "one at a time of its own", turned + "7, " + turned + "20, " + turned + "23", which(r.getFrameAtTime(233333, MediaMetadataRetriever.OPTION_CLOSEST)) + ", " + which(r.getFrameAtTime(666666, MediaMetadataRetriever.OPTION_CLOSEST)) + ", " + which(r.getFrameAtTime(9000000, MediaMetadataRetriever.OPTION_CLOSEST)));
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                final Bitmap small = r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 47, 47);
                is(bad, of + "a small one", true, small != null && small.getHeight() == 47 && Math.abs(small.getWidth() - 47 * height / width) <= 1);
                is(bad, of + "by its number", turned + "5", which(r.getFrameAtIndex(5)));
            }
            r.release();
        }
        /* From a file, by its path; one that is none. */
        final File file = new File(c.getCacheDir(), "film.mp4"), none = new File(c.getCacheDir(), "none.mp4");
        try (FileOutputStream o = new FileOutputStream(file)) { o.write(film(width, height, csd, samples, times, cover, false)); }
        try (FileOutputStream o = new FileOutputStream(none)) { o.write(new byte[500]); }
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        r.setDataSource(file.getPath());
        final StringBuilder said = new StringBuilder(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        try { r.setDataSource(none.getPath()); said.append(" taken"); } catch (RuntimeException e) { said.append(" refused"); }
        try { r.setDataSource(none.getPath() + "x"); said.append(" taken"); } catch (IllegalArgumentException e) { said.append(" not there"); }
        final MediaExtractor x = new MediaExtractor();
        try { x.setDataSource(none.getPath()); said.append(" taken"); } catch (IOException e) { said.append(" refused"); }
        is(bad, "by its path", "800 refused not there refused", said);
        final Bitmap t = android.media.ThumbnailUtils.createVideoThumbnail(file.getPath(), 1);
        is(bad, "its thumbnail", true, t != null && t.getHeight() > t.getWidth());
        file.delete();
        none.delete();
        return bad.toString();
    }

    /** A film cut together without coding it anew: the pictures and a sound that begins before them, put into a file and read out of it again. */
    static String muxed(Context c, int width, int height, List<byte[]> csd, List<byte[]> samples, List<Long> times) throws IOException {
        final StringBuilder bad = new StringBuilder(), no = new StringBuilder();
        final File file = new File(c.getCacheDir(), "muxed.mp4");
        final MediaExtractor film = new MediaExtractor(), sound = asset(c, "tone.m4a");
        film.setDataSource(source(film(width, height, csd, samples, times, new byte[1], false)));
        final android.media.MediaMuxer m = new android.media.MediaMuxer(file.getPath(), android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        final ByteBuffer room = ByteBuffer.allocate(65536);
        final android.media.MediaCodec.BufferInfo b = new android.media.MediaCodec.BufferInfo();
        try { m.writeSampleData(0, room, b); no.append("written "); } catch (IllegalArgumentException e) { no.append("no track, "); }
        try { m.addTrack(MediaFormat.createAudioFormat("audio/raw", 8000, 1)); no.append("taken "); } catch (IllegalStateException e) { no.append("not taken, "); }
        try { m.setOrientationHint(45); no.append("turned "); } catch (IllegalArgumentException e) { no.append("not turned, "); }
        final int v = m.addTrack(film.getTrackFormat(0)), a = m.addTrack(sound.getTrackFormat(0));
        try { m.stop(); no.append("stopped "); } catch (IllegalStateException e) { no.append("not started, "); }
        m.setOrientationHint(270);
        m.setLocation(54.3169f, 48.4084f);
        m.start();
        try { m.addTrack(film.getTrackFormat(0)); no.append("taken"); } catch (IllegalStateException e) { no.append("too late"); }
        is(bad, "refused", "no track, not taken, not turned, not started, too late", no);
        film.selectTrack(0);
        sound.selectTrack(0);
        /* (Each time the one that is due.) */
        for (int[] at = { 0, 0 }; at[0] >= 0 || at[1] >= 0;) {
            final boolean picture = film.getSampleTime() != -1 && (sound.getSampleTime() == -1 || film.getSampleTime() <= sound.getSampleTime());
            final MediaExtractor x = picture ? film : sound;
            final int size = x.readSampleData(room, 7);
            if (size < 0) break;
            b.set(7, size, x.getSampleTime(), x.getSampleFlags());
            m.writeSampleData(picture ? v : a, room, b);
            x.advance();
        }
        m.stop();
        m.release();
        final MediaExtractor x = new MediaExtractor();
        x.setDataSource(file.getPath());
        is(bad, "its tracks", "2 270 video/avc audio/mp4a-latm 1024", x.getTrackCount() + " " + x.getTrackFormat(0).getInteger("rotation-degrees") + " " + x.getTrackFormat(0).getString(MediaFormat.KEY_MIME) + " " + x.getTrackFormat(1).getString(MediaFormat.KEY_MIME) + " " + x.getTrackFormat(1).getInteger("encoder-delay"));
        for (int t = 0; t < 2; t++) {
            final MediaExtractor was = t == 0 ? film : sound;
            was.seekTo(-1000000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            x.selectTrack(t);
            int n = 0, right = 0;
            final ByteBuffer other = ByteBuffer.allocate(65536);
            do {
                room.clear();
                final int p = was.readSampleData(room, 0), q = x.readSampleData(other, 0);
                if (p == q && room.equals(other) && Math.abs(was.getSampleTime() - x.getSampleTime()) <= 30 && was.getSampleFlags() == x.getSampleFlags()) right++;
                n++;
            } while (was.advance() & x.advance() && n < 100);
            is(bad, "the samples of " + t, t == 0 ? "24 24 -1" : "23 23 -1", n + " " + right + " " + x.getSampleTime());
            x.unselectTrack(t);
        }
        x.selectTrack(0);
        x.advance();
        x.selectTrack(1);
        is(bad, "a track chosen later, from its beginning", "1 -23220", x.getSampleTrackIndex() + " " + Math.round(x.getSampleTime() / 10.0) * 10);
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        r.setDataSource(file.getPath());
        is(bad, "what it says", "800 +54.3169+048.4084/ " + height + "x" + width + " 12", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) + " " + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) + " " + which(r.getFrameAtTime(400000)));
        for (MediaExtractor e : new MediaExtractor[] { film, sound, x }) e.release();
        r.release();
        file.delete();
        return bad.toString();
    }

    static String sounds(Context c) throws IOException {
        final StringBuilder bad = new StringBuilder(), all = new StringBuilder();
        for (String name : new String[] { "tone.m4a", "tone.mp3", "tone.ogg" }) {
            final MediaExtractor x = new MediaExtractor();
            final MediaMetadataRetriever r = new MediaMetadataRetriever();
            try (AssetFileDescriptor a = c.getAssets().openFd(name)) { x.setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getLength()); r.setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getLength()); }
            final MediaFormat f = x.getTrackFormat(0);
            x.selectTrack(0);
            int n = 0;
            long bytes = 0;
            final ByteBuffer room = ByteBuffer.allocate(65536);
            for (int size; (size = x.readSampleData(room, 0)) >= 0; x.advance()) { n++; bytes += size; }
            all.append(f.getString(MediaFormat.KEY_MIME)).append(' ').append(f.getInteger(MediaFormat.KEY_SAMPLE_RATE)).append(' ').append(f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).append(' ').append(n).append(' ').append(bytes).append(' ')
                .append(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).append(' ').append(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)).append(' ').append(r.getFrameAtTime()).append("; ");
            x.release();
            r.release();
        }
        is(bad, "the sounds", "audio/mp4a-latm 44100 1 23 4460 523 audio/mp4 null; audio/mpeg 44100 1 21 4388 549 audio/mpeg null; audio/vorbis 22050 1 23 559 500 audio/ogg null; ", all);
        /* A WAV and a Latin-1 tag that is Russian in truth. */
        final byte[] wav = ByteBuffer.allocate(44 + 2000).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("RIFF".getBytes("US-ASCII")).putInt(2036).put("WAVEfmt ".getBytes("US-ASCII")).putInt(16).putShort((short) 1).putShort((short) 1).putInt(8000).putInt(16000).putShort((short) 2)
            .putShort((short) 16).put("data".getBytes("US-ASCII")).putInt(2000).array();
        final MediaExtractor w = new MediaExtractor();
        w.setDataSource(source(wav));
        is(bad, "a WAV", "audio/raw 8000 125000", w.getTrackFormat(0).getString(MediaFormat.KEY_MIME) + " " + w.getTrackFormat(0).getInteger(MediaFormat.KEY_SAMPLE_RATE) + " " + w.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION));
        w.release();
        final byte[] title = "Песня".getBytes("windows-1251"), artist = "Кто-то".getBytes("UTF-16");
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        final byte[] frames = all("TIT2", title.length + 1, (short) 0, (byte) 0, title, "TPE1", artist.length + 1, (short) 0, (byte) 1, artist, "TCON", 5, (short) 0, (byte) 0, "(17)", "APIC", 15, (short) 0, (byte) 0, "image/png", (byte) 0, (byte) 3, (byte) 0, new byte[] { 7, 8 });
        o.write(all("ID3", (byte) 3, (byte) 0, (byte) 0, (byte) 0, (byte) 0, (byte) (frames.length >> 7), (byte) (frames.length & 127), frames));
        try (java.io.InputStream in = c.getAssets().open("tone.mp3")) { final byte[] b = new byte[8192]; for (int n; (n = in.read(b)) > 0;) o.write(b, 0, n); }
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        r.setDataSource(source(o.toByteArray()));
        is(bad, "a song's tags", "Песня Кто-то Rock 549 2", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) + " " + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) + " " + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE) + " "
            + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) + " " + (r.getEmbeddedPicture() != null ? r.getEmbeddedPicture().length : -1));
        r.release();
        return bad.toString();
    }

    // ---- decoded
    private static byte[] through(android.media.MediaCodec d, MediaFormat f, byte[][] in, StringBuilder says) {
        d.configure(f, null, null, 0);
        d.start();
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        final android.media.MediaCodec.BufferInfo b = new android.media.MediaCodec.BufferInfo();
        final long give = System.nanoTime() + 20000000000L;
        for (int next = 0; System.nanoTime() < give;) {
            if (next <= in.length) {
                final int i = d.dequeueInputBuffer(2000);
                if (i >= 0) { if (next < in.length) d.getInputBuffer(i).put(in[next]); d.queueInputBuffer(i, 0, next < in.length ? in[next].length : 0, next * 1000L, next == in.length ? android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0); next++; }
            }
            final int i = d.dequeueOutputBuffer(b, 2000);
            if (i == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && says != null) { final MediaFormat g = d.getOutputFormat(); says.append(g.getString(MediaFormat.KEY_MIME)).append(' ').append(g.getInteger(MediaFormat.KEY_SAMPLE_RATE)).append(' ').append(g.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).append(' ').append(g.getInteger("pcm-encoding")).append("; "); }
            if (i < 0) continue;
            final byte[] p = new byte[b.size];
            if (b.size > 0) { d.getOutputBuffer(i).get(p); o.write(p, 0, p.length); }
            d.releaseOutputBuffer(i, false);
            if ((b.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
        }
        d.release();
        return o.toByteArray();
    }
    private static byte[][] samples(MediaExtractor x) {
        final ArrayList<byte[]> all = new ArrayList<>();
        final ByteBuffer room = ByteBuffer.allocate(1 << 17);
        x.selectTrack(0);
        for (int n; (n = x.readSampleData(room, 0)) >= 0; x.advance()) { final byte[] b = new byte[n]; room.get(b); all.add(b); }
        return all.toArray(new byte[0][]);
    }
    private static MediaExtractor asset(Context c, String name) throws IOException { final MediaExtractor x = new MediaExtractor(); try (AssetFileDescriptor a = c.getAssets().openFd(name)) { x.setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getLength()); } return x; }
    private static String sum(byte[]... b) throws Exception { final java.security.MessageDigest m = java.security.MessageDigest.getInstance("MD5"); int n = 0; for (byte[] p : b) { m.update(p); n += p.length; } final StringBuilder s = new StringBuilder().append(n).append(' '); for (byte v : m.digest()) s.append(String.format("%02x", v)); return s.toString(); }
    private static byte[] plain(int from, int n) { final ByteBuffer b = ByteBuffer.allocate(2 * n).order(java.nio.ByteOrder.LITTLE_ENDIAN); for (int i = 0; i < n; i++) b.putShort((short) (from + i)); return b.array(); }

    static String decoded(Context c) throws Exception {
        final StringBuilder bad = new StringBuilder(), says = new StringBuilder();
        /* FLAC: a file of its own comes out of the extractor as sound, one in Matroska goes through the decoder: the same as ffmpeg makes of both. */
        final String right = "44100 cf4cd8963b800d6b8c0579fafc8b9bf2";
        MediaExtractor x = asset(c, "tone.flac");
        is(bad, "a FLAC file", "audio/raw 22050 2 2 500000", x.getTrackFormat(0).getString(MediaFormat.KEY_MIME) + " " + x.getTrackFormat(0).getInteger(MediaFormat.KEY_SAMPLE_RATE) + " " + x.getTrackFormat(0).getInteger(MediaFormat.KEY_CHANNEL_COUNT) + " "
            + x.getTrackFormat(0).getInteger("pcm-encoding") + " " + x.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION));
        is(bad, "its sound", right, sum(samples(x)));
        x.seekTo(300000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        is(bad, "a place in it", 208979L, x.getSampleTime());
        x.release();
        x = asset(c, "tone-flac.mka");
        final MediaFormat f = x.getTrackFormat(0);
        final byte[][] frames = samples(x);
        x.release();
        is(bad, "in Matroska", "audio/flac 5", f.getString(MediaFormat.KEY_MIME) + " " + frames.length);
        is(bad, "decoded", right, sum(through(android.media.MediaCodec.createDecoderByType("audio/flac"), f, frames, says)));
        f.setInteger("pcm-encoding", 4);
        final byte[] fine = through(android.media.MediaCodec.createByCodecName("OMX.google.flac.decoder"), f, frames, says);
        final ByteBuffer q = ByteBuffer.wrap(fine).order(java.nio.ByteOrder.LITTLE_ENDIAN), w = ByteBuffer.wrap(through(android.media.MediaCodec.createDecoderByType("audio/raw"), MediaFormat.createAudioFormat("audio/raw", 22050, 2), samples(asset(c, "tone.flac")), says)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int off = fine.length == 88200 && w.remaining() == 44100 ? 0 : -1;
        while (off >= 0 && w.hasRemaining()) if (Math.abs(q.getFloat() * 32768 - w.getShort()) > 0.01f) off++;
        is(bad, "with a point", 0, off);
        is(bad, "what the decoders say", "audio/raw 22050 2 2; audio/raw 22050 2 4; audio/raw 22050 2 2; ", says);
        /* The telephone's. */
        final StringBuilder t = new StringBuilder();
        for (String kind : new String[] { "audio/g711-alaw", "audio/g711-mlaw" }) {
            final ByteBuffer b = ByteBuffer.wrap(through(android.media.MediaCodec.createDecoderByType(kind), MediaFormat.createAudioFormat(kind, 8000, 1), new byte[][] { { (byte) 0xD5, 0x55, (byte) 0xAA, 0x2A, (byte) 0xFF, 0x7F, (byte) 0x80, 0x00 } }, null)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            while (b.hasRemaining()) t.append(b.getShort()).append(' ');
        }
        is(bad, "the telephone's", "8 -8 32256 -32256 848 -848 5504 -5504 716 -716 5372 -5372 0 0 32124 -32124 ", t);
        /* What an encoder put before the sound and behind it is left out. */
        final MediaFormat p = MediaFormat.createAudioFormat("audio/raw", 8000, 1);
        p.setInteger("encoder-delay", 30);
        p.setInteger("encoder-padding", 20);
        final byte[][] parts = { plain(0, 25), plain(25, 25), plain(50, 25), plain(75, 25) };
        is(bad, "what is round the sound", true, Arrays.equals(plain(30, 50), through(android.media.MediaCodec.createDecoderByType("audio/raw"), p, parts, null)));
        p.setInteger("encoder-delay", 0);
        is(bad, "what is behind it", true, Arrays.equals(plain(0, 80), through(android.media.MediaCodec.createDecoderByType("audio/raw"), p, parts, null)));
        /* An M4A from the file to the sound: its time begins before 0 by what the decoder leaves out. */
        x = asset(c, "tone.m4a");
        final MediaFormat a = x.getTrackFormat(0);
        final byte[][] packets = samples(x);
        x.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        is(bad, "an M4A", "1024 0 0 -23219", a.getInteger("encoder-delay") + " " + a.getInteger("encoder-padding") + " " + x.getSampleTime() + " " + first(c));
        x.release();
        final int each = through(android.media.MediaCodec.createDecoderByType("audio/mp4a-latm"), plainOf(a), packets, null).length, cut = through(android.media.MediaCodec.createDecoderByType("audio/mp4a-latm"), a, packets, null).length;
        is(bad, "an M4A decoded", 2048, each - cut);
        /* Names of Android's own, and one that nobody has. */
        final StringBuilder n = new StringBuilder();
        for (String name : new String[] { "c2.android.aac.decoder", "OMX.google.h264.decoder", "c2.android.raw.decoder", "OMX.google.g711.alaw.decoder", "OMX.qcom.video.decoder.avc" })
            try { final android.media.MediaCodec d = android.media.MediaCodec.createByCodecName(name); n.append(d.getName().equals(name)).append(' ').append(d.getClass().getMethod("getCanonicalName").invoke(d)).append(' '); d.release(); } catch (IllegalArgumentException e) { n.append("none "); }
        is(bad, "by name", "true c2.megler.aac.decoder true c2.megler.avc.decoder true c2.megler.raw.decoder true c2.megler.g711.alaw.decoder none ", n);
        return bad.toString();
    }
    private static long first(Context c) throws IOException { final MediaExtractor x = asset(c, "tone.m4a"); x.selectTrack(0); final long t = x.getSampleTime(); x.release(); return t; }
    private static MediaFormat plainOf(MediaFormat f) { final MediaFormat g = MediaFormat.createAudioFormat(f.getString(MediaFormat.KEY_MIME), f.getInteger(MediaFormat.KEY_SAMPLE_RATE), f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)); g.setByteBuffer("csd-0", f.getByteBuffer("csd-0")); return g; }
}

package megler.test.data;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.audiofx.Visualizer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Opus, which every Android phone decodes. The assets are ffmpeg's with libopus: tone-voice.ogg as WhatsApp's voice notes are (0.9 s of 440 Hz, one
 * channel, made from 16000 Hz for speech, 16 packets of 60 ms), tone-opus.webm and tone-opus.mp4 the same half second in two channels (440 Hz left,
 * 660 right, 25 or 26 packets of 20 ms, for music), and tone-51.ogg a fifth of a second of six tones in 5.1. Each has 312 frames before the sound that are to be left out.
 */
final class OpusSteps {
    private OpusSteps() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    private static MediaExtractor open(Context c, String name) throws IOException {
        final MediaExtractor x = new MediaExtractor();
        try (AssetFileDescriptor a = c.getAssets().openFd(name)) { x.setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getLength()); }
        x.selectTrack(0);
        return x;
    }
    /** What came out of a codec. */
    private static final class Out {
        final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        long first = -1, last = -1;
        int blocks;
        boolean ended;
        String said = "";
        ShortBuffers all() { return new ShortBuffers(pcm.toByteArray()); }
    }
    /** 16-bit samples, and how loud a tone is in 100 ms of them. */
    private static final class ShortBuffers {
        final java.nio.ShortBuffer s;
        ShortBuffers(byte[] b) { s = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); }
        int tone(int channel, int channels, int from, double hz) {
            double re = 0, im = 0;
            if ((from + 4800) * channels > s.limit()) return -1;
            for (int i = 0; i < 4800; i++) { final double at = 2 * Math.PI * hz * i / 48000, v = s.get((from + i) * channels + channel); re += v * Math.cos(at); im += v * Math.sin(at); }
            return (int) (Math.hypot(re, im) / 2400);
        }
    }
    /** What the extractor has from where it is, through the codec, each packet at its time and `later`; up to `packets` of them, and then the end where there are no more. */
    private static void through(MediaExtractor x, MediaCodec d, long later, int packets, Out o) {
        final MediaCodec.BufferInfo b = new MediaCodec.BufferInfo();
        final long give = System.nanoTime() + 20000000000L;
        boolean in = true;
        for (int n = 0; System.nanoTime() < give && (in || !o.ended); ) {
            if (in) {
                final int i = d.dequeueInputBuffer(2000);
                if (i >= 0) {
                    final int size = x.readSampleData(d.getInputBuffer(i), 0);
                    if (size < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); in = false; }
                    else { d.queueInputBuffer(i, 0, size, x.getSampleTime() + later, MediaCodec.BUFFER_FLAG_KEY_FRAME); x.advance(); if (++n == packets) in = false; }
                }
            }
            for (int i; (i = d.dequeueOutputBuffer(b, in ? 0 : 2000)) != MediaCodec.INFO_TRY_AGAIN_LATER; ) {
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    final MediaFormat g = d.getOutputFormat();
                    o.said += g.getString(MediaFormat.KEY_MIME) + " " + g.getInteger(MediaFormat.KEY_SAMPLE_RATE) + " " + g.getInteger(MediaFormat.KEY_CHANNEL_COUNT) + " " + g.getInteger("pcm-encoding") + "; ";
                }
                if (i < 0) continue;
                if (b.size > 0) {
                    final byte[] p = new byte[b.size];
                    d.getOutputBuffer(i).get(p);
                    o.pcm.write(p, 0, p.length);
                    if (o.first < 0) o.first = b.presentationTimeUs;
                    o.last = b.presentationTimeUs;
                    o.blocks++;
                }
                d.releaseOutputBuffer(i, false);
                if ((b.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) o.ended = true;
            }
            if (!in && packets > 0) return;
        }
    }
    private static String nanos(MediaFormat f, String key) { final ByteBuffer b = f.getByteBuffer(key); return b == null ? "none" : b.remaining() + ":" + b.duplicate().order(ByteOrder.LITTLE_ENDIAN).getLong(); }
    private static String says(MediaFormat f) {
        return f.getString(MediaFormat.KEY_MIME) + " " + f.getInteger(MediaFormat.KEY_SAMPLE_RATE) + " " + f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) + " " + f.getLong(MediaFormat.KEY_DURATION) / 1000 + " ms "
            + f.getByteBuffer("csd-0").remaining() + " " + nanos(f, "csd-1") + " " + nanos(f, "csd-2");
    }
    private static boolean loud(int v) { return v > 12000 && v < 18000; }

    /** The files read and decoded: rate, channels, length and tones; what is left out after a seek; two containers the same sound; six channels; what is no Opus. */
    static String decoded(Context c) throws Exception {
        final StringBuilder bad = new StringBuilder();
        MediaExtractor x = open(c, "tone-voice.ogg");
        MediaFormat f = x.getTrackFormat(0);
        is(bad, "a voice note", "audio/opus 48000 1 900 ms 19 8:6500000 8:80000000", says(f));
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        try (AssetFileDescriptor a = c.getAssets().openFd("tone-voice.ogg")) { r.setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getLength()); }
        is(bad, "what it says of itself", "900 audio/ogg", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) + " " + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE));
        r.release();
        /* (The rate its maker had is not the rate it comes out at.) */
        f.setInteger(MediaFormat.KEY_SAMPLE_RATE, 16000);
        MediaCodec d = MediaCodec.createDecoderByType("audio/opus");
        d.configure(f, null, null, 0);
        d.start();
        Out o = new Out();
        through(x, d, 0, 0, o);
        ShortBuffers s = o.all();
        is(bad, "its format", "audio/raw 48000 1 2; ", o.said);
        is(bad, "its length", "45768 16 true", s.s.limit() + " " + o.blocks + " " + o.ended);
        is(bad, "its tone", true, loud(s.tone(0, 1, 4800, 440)) && loud(s.tone(0, 1, 33600, 440)) && s.tone(0, 1, 4800, 880) < 300);
        /* Back to the beginning, and to the middle: what is left out there. */
        x.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        d.flush();
        through(x, d, 0, 0, o = new Out());
        is(bad, "again from its beginning", "45768 0 ", o.pcm.size() / 2 + " " + o.first + " " + o.said);
        x.seekTo(400000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        final long at = x.getSampleTime();
        d.flush();
        through(x, d, 0, 0, o = new Out());
        final int whole = 45768 + 312 - (int) Math.round((at + 6500) * 48 / 1000.0);
        is(bad, "from " + at + " on", (whole - 3840) + " " + (at + 60000), o.pcm.size() / 2 + " " + o.first);
        is(bad, "its tone there", true, loud(o.all().tone(0, 1, 9600, 440)));
        d.release();
        x.release();
        /* The same packets in WebM and in MP4. */
        byte[] before = null;
        for (String name : new String[] { "tone-opus.webm", "tone-opus.mp4" }) {
            x = open(c, name);
            f = x.getTrackFormat(0);
            is(bad, name, "audio/opus 48000 2 19 8:6500000 8:80000000", says(f).replaceFirst(" [0-9]+ ms", ""));
            is(bad, name + " lasts", true, f.getLong(MediaFormat.KEY_DURATION) >= 499000 && f.getLong(MediaFormat.KEY_DURATION) <= 520000);
            d = MediaCodec.createDecoderByType("audio/opus");
            d.configure(f, null, null, 0);
            d.start();
            through(x, d, 0, 0, o = new Out());
            d.release();
            x.release();
            s = o.all();
            is(bad, name + " decoded", "audio/raw 48000 2 2; 24648 true", o.said + s.s.limit() / 2 + " " + o.ended);
            is(bad, name + "'s tones", "true true true", loud(s.tone(0, 2, 4800, 440)) + " " + loud(s.tone(1, 2, 4800, 660)) + " " + (s.tone(0, 2, 4800, 660) < 300 && s.tone(1, 2, 4800, 440) < 300));
            if (before != null) is(bad, "the same sound in both", true, java.util.Arrays.equals(before, o.pcm.toByteArray()));
            before = o.pcm.toByteArray();
        }
        /* Six channels, in Vorbis' order as out of Android's decoder: left, centre, right, the two behind, the low one. */
        x = open(c, "tone-51.ogg");
        f = x.getTrackFormat(0);
        d = MediaCodec.createDecoderByType("audio/opus");
        d.configure(f, null, null, 0);
        d.start();
        through(x, d, 0, 0, o = new Out());
        d.release();
        x.release();
        s = o.all();
        final int[] tones = { 440, 880, 660, 330, 550, 100 };
        final StringBuilder heard = new StringBuilder();
        for (int k = 0; k < 6; k++) heard.append(loud(s.tone(k, 6, 3000, tones[k])) ? "loud " : s.tone(k, 6, 3000, tones[k]) + " ");
        is(bad, "5.1", "audio/raw 48000 6 2; 9288 loud loud loud loud loud loud ", o.said + s.s.limit() / 6 + " " + heard);
        /* A packet that is broken: as long as the one before it, and the codec goes on; an empty one: nothing. And a head that is none is refused. */
        x = open(c, "tone-voice.ogg");
        f = x.getTrackFormat(0);
        d = MediaCodec.createByCodecName("OMX.google.opus.decoder");
        d.configure(f, null, null, 0);
        d.start();
        through(x, d, 0, 5, o = new Out());
        for (byte[] p : new byte[][] { { 0x5B, 0 }, {} }) { final int i = d.dequeueInputBuffer(1000000); d.getInputBuffer(i).put(p); d.queueInputBuffer(i, 0, p.length, 300000, 0); }
        through(x, d, 0, 0, o);
        d.release();
        x.release();
        is(bad, "with a broken packet", (45768 + 2880) + " true", o.pcm.size() / 2 + " " + o.ended);
        f.setByteBuffer("csd-0", ByteBuffer.wrap(new byte[19]));
        d = MediaCodec.createDecoderByType("audio/opus");
        try { d.configure(f, null, null, 0); bad.append("a head that is none was taken; "); } catch (MediaCodec.CodecException e) { /* (as it should be) */ }
        d.release();
        return bad.toString();
    }

    /**
     * As ExoPlayer looks for a decoder and uses it: the list's codecs for the type, aliases passed by, each asked whether it takes the rate and the channels; made
     * by its name; and times from 10^12 on, so that a packet's is never 0.
     */
    static String found(Context c) throws Exception {
        final StringBuilder bad = new StringBuilder(), names = new StringBuilder();
        String name = null;
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (i.isEncoder()) continue;
            for (String t : i.getSupportedTypes()) {
                if (!t.equalsIgnoreCase("audio/opus")) continue;
                final boolean alias = (Boolean) MediaCodecInfo.class.getMethod("isAlias").invoke(i);
                names.append(i.getName()).append(alias ? " alias " : " ").append(MediaCodecInfo.class.getMethod("isSoftwareOnly").invoke(i)).append("; ");
                if (alias) continue;
                name = i.getName();
                final MediaCodecInfo.CodecCapabilities k = i.getCapabilitiesForType(t);
                final MediaCodecInfo.AudioCapabilities a = k.getAudioCapabilities();
                final StringBuilder takes = new StringBuilder();
                for (int rate : new int[] { 48000, 24000, 16000, 12000, 8000, 44100 }) takes.append(a.isSampleRateSupported(rate) ? "y" : "n");
                is(bad, "what it takes", "yyyyyn 8 [6000, 510000] true true false", takes + " " + a.getMaxInputChannelCount() + " " + a.getBitrateRange() + " " + k.isFormatSupported(MediaFormat.createAudioFormat("audio/opus", 48000, 1)) + " "
                    + k.isFormatSupported(MediaFormat.createAudioFormat("audio/opus", 16000, 1)) + " " + k.isFormatSupported(MediaFormat.createAudioFormat("audio/opus", 48000, 9)));
            }
        }
        is(bad, "the decoders", "c2.android.opus.decoder true; OMX.google.opus.decoder alias true; ", names);
        is(bad, "found for a format", "c2.android.opus.decoder", new MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(MediaFormat.createAudioFormat("audio/opus", 48000, 1)));
        if (name == null) return bad.toString();
        final MediaExtractor x = open(c, "tone-voice.ogg");
        final MediaCodec d = MediaCodec.createByCodecName(name);
        d.configure(x.getTrackFormat(0), null, null, 0);
        d.start();
        final long later = 1000000000000L;
        Out o = new Out();
        through(x, d, later, 0, o);
        is(bad, "its sound", "audio/raw 48000 1 2; 45768 16 0 true " + true, o.said + o.pcm.size() / 2 + " " + o.blocks + " " + (o.first - later) + " " + o.ended + " " + loud(o.all().tone(0, 1, 4800, 440)));
        /* (A seek in ExoPlayer: a flush, then packets from 80 ms and more before the place.) */
        x.seekTo(500000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        d.flush();
        through(x, d, later, 0, o = new Out());
        is(bad, "after a seek", true, o.ended && o.pcm.size() / 2 > 14400 && loud(o.all().tone(0, 1, 9600, 440)));
        d.release();
        x.release();
        return bad.toString();
    }

    /** MediaPlayer with each of the files: how long it says it is, that it ends when it should, and that its tone is heard. */
    static String played(Context c) throws Exception {
        final StringBuilder bad = new StringBuilder();
        for (String name : new String[] { "tone-voice.ogg", "tone-opus.webm", "tone-opus.mp4", "tone-51.ogg" }) {
            final PlayerSteps.Heard h = new PlayerSteps.Heard();
            try (AssetFileDescriptor a = c.getAssets().openFd(name)) { h.mp.setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getLength()); }
            h.mp.prepare();
            final int length = h.mp.getDuration(), whole = name.startsWith("tone-voice") ? 900 : name.startsWith("tone-51") ? 192 : 504;
            is(bad, name + " lasts " + length, true, Math.abs(length - whole) <= 14);
            final Visualizer v = new Visualizer(h.mp.getAudioSessionId());
            v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            v.setEnabled(true);
            final long from = System.nanoTime();
            h.mp.start();
            /* (The loudest of what is seen until it ends: when its sound comes out is the mixer's and the machine's.) */
            final byte[] fft = new byte[v.getCaptureSize()];
            double most = 0;
            int at = 0;
            while (h.count("ended") == 0 && System.nanoTime() - from < 8000000000L) {
                v.getFft(fft);
                for (int i = 1; i < fft.length / 2; i++) { final double much = Math.hypot(fft[2 * i], fft[2 * i + 1]); if (much > most) { most = much; at = i; } }
                Thread.sleep(20);
            }
            final long ms = (System.nanoTime() - from) / 1000000;
            final int hz = at * (v.getSamplingRate() / 1000) / fft.length;
            v.release();
            h.mp.release();
            h.thread.quit();
            is(bad, name + " ended", true, h.count("ended") == 1 && h.count("error 1,0") == 0 && ms > whole - 60 && ms < whole + 2000);
            is(bad, name + " heard at " + hz + " Hz, " + (int) most, true, most > 20 && (name.startsWith("tone-51") || hz > 390 && hz < 480 || !name.startsWith("tone-voice") && hz > 610 && hz < 710));
            android.util.Log.i("DataTest", "opus-played: " + name + " " + length + " ms, ended after " + ms + " ms, heard " + hz + " Hz, " + (int) most);
        }
        return bad.toString();
    }
}

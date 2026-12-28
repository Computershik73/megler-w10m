package megler.test.data;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Pictures made into H.264 by MediaCodec's encoder and decoded again: each picture is four quarters of light and one colour, which the test's stand-in encoder says in its units and its decoder
 * draws (core/tests/mg_codec_standin.h), and which a real pair of them gives back near enough (run on a PC or a phone).
 */
final class Filming {
    private Filming() {}
    private static final int W = 320, H = 240, SURFACE = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface, FLEXIBLE = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                             PLANAR = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar;
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static String thrown(java.util.concurrent.Callable<?> what) { try { return "nothing, but " + what.call(); } catch (Throwable t) { return t.getClass().getSimpleName(); } }

    static MediaFormat asked(int colours) {
        final MediaFormat f = MediaFormat.createVideoFormat("video/avc", W, H);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 600000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, colours);
        return f;
    }
    /** Picture `n`: its quarters (above left, above right, below left, below right) and its colours. */
    private static int[] picture(int n) { return new int[] { 40 + 20 * n, 200 - 10 * n, 90, 140, 100 + 5 * n, 150 }; }
    private static int light(int[] p, int x, int y) { return p[(y >= H / 2 ? 2 : 0) + (x >= W / 2 ? 1 : 0)]; }

    /** What an encoder gave. */
    static final class Film {
        final List<byte[]> units = new ArrayList<>();
        final List<Long> times = new ArrayList<>();
        final StringBuilder flags = new StringBuilder(), said = new StringBuilder();
        MediaFormat format;
        boolean ended;
        void took(MediaCodec c, int index, MediaCodec.BufferInfo info) {
            final byte[] b = new byte[info.size];
            final ByteBuffer d = c.getOutputBuffer(index);
            if (info.size > 0) { d.position(info.offset); d.get(b); }
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) said.append("config ").append(nals(b)).append("; ");
            else if (info.size > 0) { units.add(b); times.add(info.presentationTimeUs); flags.append((info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 ? 'K' : '.'); }
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) ended = true;
        }
        void is(MediaFormat f) {
            format = f;
            said.append(f.getString(MediaFormat.KEY_MIME)).append(' ').append(f.getInteger(MediaFormat.KEY_WIDTH)).append('x').append(f.getInteger(MediaFormat.KEY_HEIGHT)).append(" csd ")
                .append(nals(bytes(f.getByteBuffer("csd-0")))).append(' ').append(nals(bytes(f.getByteBuffer("csd-1")))).append("; ");
        }
    }
    private static byte[] bytes(ByteBuffer b) { if (b == null) return new byte[0]; final ByteBuffer d = b.duplicate(); d.position(0); final byte[] r = new byte[d.remaining()]; d.get(r); return r; }
    /** The kinds of the NAL units in it: 7 and 8 the parameter sets, 5 and 1 slices, 9 the mark between pictures. */
    private static String nals(byte[] b) {
        final StringBuilder s = new StringBuilder();
        for (int i = 0; i + 3 < b.length; i++) if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) s.append(b[i + 3] & 31).append(i == 0 || b[i - 1] != 0 ? "!" : "").append(i + 4 < b.length ? " " : "");
        return s.toString().trim();
    }
    /** The outputs that are there, or come within a while, till the end where that is waited for. */
    private static void outputs(MediaCodec c, Film f, boolean end) {
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final long until = System.nanoTime() + (end ? 20000000000L : 0);
        do {
            final int out = c.dequeueOutputBuffer(info, end ? 10000 : 0);
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) f.is(c.getOutputFormat());
            else if (out >= 0) { f.took(c, out, info); c.releaseOutputBuffer(out, false); }
            else if (!end) return;
        } while (!f.ended && (!end || System.nanoTime() < until));
    }

    /* A film by MediaRecorder: what is drawn on its surface, with the microphone's sound, paused in between; and one without sound, as long as it may be. */
    static String recorder(Context a) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final File mp4 = new File(a.getCacheDir(), "filmed-recorder.mp4");
        final android.media.MediaRecorder r = new android.media.MediaRecorder();
        r.setAudioSource(android.media.MediaRecorder.AudioSource.CAMCORDER);
        r.setVideoSource(android.media.MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4);
        r.setVideoEncoder(android.media.MediaRecorder.VideoEncoder.H264);
        r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC);
        r.setVideoSize(W, H);
        r.setVideoFrameRate(30);
        r.setVideoEncodingBitRate(600000);
        r.setOrientationHint(90);
        r.setOutputFile(mp4.getPath());
        is(bad, "its surface before it is prepared", "IllegalStateException", thrown(r::getSurface));
        r.prepare();
        final Surface s = r.getSurface();
        r.start();
        final int[][] pictures = new int[8][];
        for (int n = 0; n < 4; n++) { pictures[n] = drawn(s, n); Thread.sleep(50); }
        r.pause();
        for (int n = 0; n < 3; n++) { drawn(s, 1); Thread.sleep(200); }
        r.resume();
        for (int n = 4; n < 8; n++) { pictures[n] = drawn(s, n + 1); Thread.sleep(50); }
        r.stop();
        r.release();
        is(bad, "its surface afterwards", false, s.isValid());
        final StringBuilder others = new StringBuilder();
        final Film f = read(mp4, others);
        is(bad, "what is in it", "audio/mp4a-latm video/avc " + W + "x" + H + " csd 7 8; turned 90 8 K.......", others + "" + f.said + " " + f.units.size() + " " + f.flags);
        boolean later = true;
        for (int i = 1; i < f.times.size(); i++) later &= f.times.get(i) - f.times.get(i - 1) >= 30000 && f.times.get(i) - f.times.get(i - 1) < 450000;
        is(bad, "their times, without the pause: " + f.times, true, later);
        decoded(bad, "recorded", f, pictures, 4);
        /* Without sound, ended by its length: told on the looper it was made on. */
        final HandlerThread t = new HandlerThread("filming");
        t.start();
        final CountDownLatch made = new CountDownLatch(1), over = new CountDownLatch(1);
        final int[] told = new int[1];
        final android.media.MediaRecorder[] second = new android.media.MediaRecorder[1];
        new Handler(t.getLooper()).post(() -> {
            second[0] = new android.media.MediaRecorder();
            second[0].setOnInfoListener((m, what, extra) -> { told[0] = what; over.countDown(); });
            made.countDown();
        });
        made.await();
        final android.media.MediaRecorder l = second[0];
        l.setVideoSource(android.media.MediaRecorder.VideoSource.SURFACE);
        l.setOutputFormat(android.media.MediaRecorder.OutputFormat.THREE_GPP);
        l.setVideoEncoder(android.media.MediaRecorder.VideoEncoder.DEFAULT);
        l.setVideoSize(W, H);
        l.setMaxDuration(300);
        l.setOutputFile(mp4.getPath());
        l.prepare();
        final Surface again = l.getSurface();
        l.start();
        Thread.sleep(120);      // (Its length is counted from the first picture, not from here.)
        for (int n = 0; n < 40 && over.getCount() > 0; n++) { drawn(again, n); Thread.sleep(50); }
        is(bad, "told of its length", android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED, over.await(5, TimeUnit.SECONDS) ? told[0] : -1);
        l.stop();
        l.release();
        t.quit();
        others.setLength(0);
        final Film silent = read(mp4, others);
        is(bad, "a film without sound", "video/avc " + W + "x" + H + " csd 7 8;  true", others + "" + silent.said + " " + (silent.units.size() >= 2 && silent.times.get(silent.times.size() - 1) >= 300000));
        mp4.delete();
        return bad.toString();
    }

    /** The film decoded, and what is not as it went in: of each picture its four quarters' light and, of the six `parts`, its colours. */
    private static void decoded(StringBuilder bad, String what, Film f, int[][] pictures, int parts) throws IOException {
        final MediaCodec d = MediaCodec.createDecoderByType("video/avc");
        d.configure(f.format, null, null, 0);
        d.start();
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final long until = System.nanoTime() + 20000000000L;
        int in = 0, seen = 0;
        boolean ended = false;
        while (!ended && System.nanoTime() < until) {
            if (in <= f.units.size()) {
                final int i = d.dequeueInputBuffer(0);
                if (i >= 0) {
                    final boolean end = in == f.units.size();
                    if (!end) d.getInputBuffer(i).put(f.units.get(in));
                    d.queueInputBuffer(i, 0, end ? 0 : f.units.get(in).length, end ? 0 : f.times.get(in), end ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    in++;
                }
            }
            final int out = d.dequeueOutputBuffer(info, 10000);
            if (out < 0) continue;
            ended = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            final Image p = info.size > 0 ? d.getOutputImage(out) : null;
            if (p != null) {
                if (seen < pictures.length) {
                    final int[] want = pictures[seen], got = { mean(p, 0, 0, 0), mean(p, 0, 1, 0), mean(p, 0, 0, 1), mean(p, 0, 1, 1), mean(p, 1, 0, 0), mean(p, 2, 0, 0) };
                    for (int k = 0; k < parts; k++) if (Math.abs(want[k] - got[k]) > 8) { is(bad, what + ": picture " + seen, java.util.Arrays.toString(want), java.util.Arrays.toString(got)); break; }
                    if (info.presentationTimeUs != f.times.get(seen)) is(bad, what + ": the time of picture " + seen, f.times.get(seen), info.presentationTimeUs);
                }
                seen++;
            }
            d.releaseOutputBuffer(out, false);
        }
        is(bad, what + ": pictures decoded", pictures.length, seen);
        d.release();
    }
    /** The mean of a quarter of a plane, its edges left out; of the whole plane where it is a colour's. */
    private static int mean(Image p, int plane, int right, int below) {
        final Image.Plane a = p.getPlanes()[plane];
        final ByteBuffer b = a.getBuffer();
        final int w = W / 2, h = H / 2, x0 = right * w, y0 = below * h;
        long sum = 0;
        int n = 0;
        for (int y = 6; y < h - 6; y++) for (int x = 6; x < w - 6; x++, n++) sum += b.get((y0 + y) * a.getRowStride() + (x0 + x) * a.getPixelStride()) & 0xff;
        return (int) ((sum + n / 2) / n);
    }

    /* The app's own bytes: U and V in turn, or apart, or through the input buffer's planes; the format, the configuration, a unit for each picture at its time, one that was asked to stand alone. */
    static String bytes() throws Exception {
        final StringBuilder bad = new StringBuilder();
        final MediaFormat lacks = asked(FLEXIBLE);
        lacks.removeKey(MediaFormat.KEY_BIT_RATE);
        is(bad, "asked for without a bit rate", "CodecException", thrown(() -> { MediaCodec c = MediaCodec.createEncoderByType("video/avc"); try { c.configure(lacks, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); } finally { c.release(); } return c; }));
        is(bad, "no colours said", "CodecException", thrown(() -> { MediaCodec c = MediaCodec.createEncoderByType("video/avc"); try { c.configure(asked(0), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); } finally { c.release(); } return c; }));
        final MediaFormat find = MediaFormat.createVideoFormat("video/avc", W, H);
        final MediaCodecInfo of = MediaCodecList.getCodecInfoAt(indexOf(new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(find)));
        final MediaCodecInfo.CodecCapabilities can = of.getCapabilitiesForType("video/avc");
        final java.util.TreeSet<Integer> forms = new java.util.TreeSet<>();
        for (int k : can.colorFormats) forms.add(k);
        is(bad, "listed", "true true true true true false", of.isEncoder() + " " + forms.contains(SURFACE) + " " + forms.contains(FLEXIBLE) + " " + forms.contains(PLANAR) + " "
            + can.getEncoderCapabilities().isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) + " " + can.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_AdaptivePlayback));
        for (int how = 0; how < 3; how++) {
            final String what = how == 0 ? "in turn" : how == 1 ? "apart" : "by its planes";
            final MediaCodec c = MediaCodec.createEncoderByType("video/avc");
            c.configure(asked(how == 1 ? PLANAR : FLEXIBLE), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            is(bad, what + ": the input format", W + " " + H, c.getInputFormat().getInteger("stride") + " " + c.getInputFormat().getInteger("slice-height"));
            is(bad, what + ": a surface", "IllegalStateException", thrown(c::createInputSurface));
            c.start();
            final Film f = new Film();
            final int[][] pictures = new int[5][];
            for (int n = 0; n < 5; n++) {
                pictures[n] = picture(n);
                final int in = c.dequeueInputBuffer(5000000);
                if (n == 3) { final Bundle b = new Bundle(); b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0); outputsOf(c, f, 2); c.setParameters(b); }
                if (how == 2) {
                    final Image p = c.getInputImage(in);
                    for (int k = 0; k < 3; k++) {
                        final Image.Plane a = p.getPlanes()[k];
                        for (int y = 0; y < (k == 0 ? H : H / 2); y++)
                            for (int x = 0; x < (k == 0 ? W : W / 2); x++) a.getBuffer().put(y * a.getRowStride() + x * a.getPixelStride(), (byte) (k == 0 ? light(pictures[n], x, y) : pictures[n][3 + k]));
                    }
                } else {
                    final ByteBuffer to = c.getInputBuffer(in);
                    is(bad, what + ": room", W * H * 3 / 2, to.capacity());
                    for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) to.put((byte) light(pictures[n], x, y));
                    for (int i = 0; i < W * H / 2; i++) to.put((byte) pictures[n][how == 0 ? 4 + i % 2 : 4 + i / (W * H / 4)]);
                }
                c.queueInputBuffer(in, 0, W * H * 3 / 2, 7 + n * 33333L, 0);
                outputs(c, f, false);
            }
            c.queueInputBuffer(c.dequeueInputBuffer(5000000), 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            outputs(c, f, true);
            is(bad, what + ": said", "video/avc " + W + "x" + H + " csd 7 8; config 7 8; ", f.said.toString());
            is(bad, what + ": the units", "K..K. [7, 33340, 66673, 100006, 133339] true", f.flags + " " + f.times + " " + f.ended);
            for (byte[] u : f.units) if (!nals(u).equals("5") && !nals(u).equals("1")) { is(bad, what + ": a unit's parts", "a slice", nals(u)); break; }
            decoded(bad, what, f, pictures, 6);
            c.stop();
            c.release();
        }
        return bad.toString();
    }
    /** (Until so many pictures are in the encoder: what is asked for next is then for the picture after them.) */
    private static void outputsOf(MediaCodec c, Film f, int units) { for (int i = 0; i < 400 && f.units.size() < units; i++) { outputs(c, f, false); try { Thread.sleep(5); } catch (InterruptedException e) { return; } } }
    private static int indexOf(String name) { for (int i = 0; i < MediaCodecList.getCodecCount(); i++) if (MediaCodecList.getCodecInfoAt(i).getName().equals(name)) return i; return -1; }

    /* (White, red, green, blue as they are in video of standard sizes: BT.601.) */
    private static final int[] COLOURS = { 0xffffffff, 0xffff0000, 0xff00ff00, 0xff0000ff }, LIGHTS = { 235, 81, 145, 41 };
    /** Picture `n` drawn on a surface, a colour in each quarter: what light they are. */
    private static int[] drawn(Surface s, int n) {
        final Canvas k = s.lockHardwareCanvas();
        final Paint p = new Paint();
        final int[] light = new int[6];
        for (int q = 0; q < 4; q++) {
            p.setColor(COLOURS[(q + n) % 4]);
            k.drawRect(q % 2 * W / 2, q / 2 * H / 2, (q % 2 + 1) * W / 2, (q / 2 + 1) * H / 2, p);
            light[q] = LIGHTS[(q + n) % 4];
        }
        s.unlockCanvasAndPost(k);
        return light;
    }
    /** The film in a file: its picture's track, and what else there is in it. */
    private static Film read(File from, StringBuilder others) throws IOException {
        final MediaExtractor x = new MediaExtractor();
        x.setDataSource(from.getPath());
        final Film f = new Film();
        for (int i = 0; i < x.getTrackCount(); i++) {
            final MediaFormat t = x.getTrackFormat(i);
            if (!t.getString(MediaFormat.KEY_MIME).startsWith("video/")) { others.append(t.getString(MediaFormat.KEY_MIME)).append(' '); continue; }
            x.selectTrack(i);
            f.is(t);
            if (t.containsKey("rotation-degrees")) f.said.append("turned ").append(t.getInteger("rotation-degrees"));
        }
        final ByteBuffer b = ByteBuffer.allocate(1 << 20);
        for (int n; (n = x.readSampleData(b, 0)) >= 0; x.advance()) {
            final byte[] u = new byte[n];
            b.position(0);
            b.get(u);
            b.clear();
            f.units.add(u);
            f.times.add(x.getSampleTime());
            f.flags.append((x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? 'K' : '.');
        }
        x.release();
        return f;
    }

    /* What is drawn on the encoder's surface, with the encoder's answers through a callback; then put into an MP4 with MediaMuxer, and read and decoded from there. */
    static String surface(Context a) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final MediaCodec c = MediaCodec.createEncoderByType("video/avc");
        final HandlerThread t = new HandlerThread("filming");
        t.start();
        final Film f = new Film();
        final CountDownLatch over = new CountDownLatch(1);
        final StringBuilder wrong = new StringBuilder();
        c.setCallback(new MediaCodec.Callback() {
            @Override public void onInputBufferAvailable(MediaCodec codec, int index) { wrong.append(" an input buffer"); }
            @Override public void onOutputBufferAvailable(MediaCodec codec, int index, MediaCodec.BufferInfo info) { f.took(codec, index, info); codec.releaseOutputBuffer(index, false); if (f.ended) over.countDown(); }
            @Override public void onError(MediaCodec codec, MediaCodec.CodecException e) { wrong.append(' ').append(e); over.countDown(); }
            @Override public void onOutputFormatChanged(MediaCodec codec, MediaFormat format) { f.is(format); }
        }, new Handler(t.getLooper()));
        c.configure(asked(SURFACE), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        final Surface s = c.createInputSurface();
        is(bad, "a second surface", "IllegalStateException", thrown(c::createInputSurface));
        c.start();
        is(bad, "a surface once it runs", "IllegalStateException", thrown(c::createInputSurface));
        final int[][] pictures = new int[4][];
        for (int n = 0; n < 4; n++) {
            pictures[n] = drawn(s, n);
            Thread.sleep(40);
        }
        c.signalEndOfInputStream();
        is(bad, "it ended", true, over.await(20, TimeUnit.SECONDS));
        is(bad, "said", "video/avc " + W + "x" + H + " csd 7 8; config 7 8; ", f.said + wrong.toString());
        is(bad, "units", "4 K...", f.units.size() + " " + f.flags);
        boolean later = true;
        for (int i = 1; i < f.times.size(); i++) later &= f.times.get(i) - f.times.get(i - 1) >= 30000;
        is(bad, "their times", true, later);
        c.release();
        is(bad, "the surface after the encoder", false, s.isValid());
        t.quit();
        decoded(bad, "drawn", f, pictures, 4);
        final File mp4 = new File(a.getCacheDir(), "filmed.mp4");
        final MediaMuxer m = new MediaMuxer(mp4.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        final int track = m.addTrack(f.format);
        m.start();
        for (int i = 0; i < f.units.size(); i++) {
            final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            info.set(0, f.units.get(i).length, f.times.get(i) - f.times.get(0), f.flags.charAt(i) == 'K' ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            m.writeSampleData(track, ByteBuffer.wrap(f.units.get(i)), info);
        }
        m.stop();
        m.release();
        final Film read = read(mp4, new StringBuilder());
        is(bad, "read from the file", "video/avc " + W + "x" + H + " csd 7 8; 4 K...", read.said + "" + read.units.size() + " " + read.flags);
        decoded(bad, "read from the file", read, pictures, 4);
        mp4.delete();
        return bad.toString();
    }
}

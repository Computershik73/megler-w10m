package megler.test.data;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.HandlerThread;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Sound recorded: MediaCodec's encoder of AAC, and MediaRecorder with the test's microphone (which hears a ramp). What the units decode to is the core's test (aac_encoder). */
final class Recordings {
    private Recordings() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static String thrown(java.util.concurrent.Callable<?> what) { try { return "nothing, but " + what.call(); } catch (Throwable t) { return t.getClass().getSimpleName(); } }

    /* A second of a tone in two channels, in pieces of odd sizes, and what comes out: the format, the stream's configuration, a unit for each 1024 samples, the end. */
    static String encoder() throws Exception {
        final StringBuilder bad = new StringBuilder();
        final MediaFormat asked = MediaFormat.createAudioFormat("audio/mp4a-latm", 44100, 2);
        is(bad, "asked for without a bit rate", "CodecException", thrown(() -> { MediaCodec c = MediaCodec.createEncoderByType("audio/mp4a-latm"); try { c.configure(asked, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); } finally { c.release(); } return c; }));
        asked.setInteger(MediaFormat.KEY_BIT_RATE, 96000);
        asked.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        is(bad, "found", "c2.android.aac.encoder null", new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(asked) + " " + new MediaCodecList(0).findEncoderForFormat(MediaFormat.createVideoFormat("video/x-vnd.on2.vp9", 640, 480)));
        is(bad, "a film's", "IOException", thrown(() -> MediaCodec.createEncoderByType("video/x-vnd.on2.vp9")));
        final MediaCodec c = MediaCodec.createByCodecName("OMX.google.aac.encoder");
        is(bad, "one", "OMX.google.aac.encoder c2.android.aac.encoder true true", c.getName() + " " + c.getCanonicalName() + " " + c.getCodecInfo().isEncoder() + " " + c.getCodecInfo().getCapabilitiesForType("audio/mp4a-latm").getEncoderCapabilities().isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR));
        is(bad, "configured as a decoder", "CodecException", thrown(() -> { c.configure(asked, null, null, 0); return c; }));
        c.configure(asked, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        c.start();
        final int all = 44100;
        final byte[] pcm = new byte[all * 4];
        final ByteBuffer to = ByteBuffer.wrap(pcm).order(ByteOrder.nativeOrder());
        for (int i = 0; i < all; i++) { final short s = (short) (12000 * Math.sin(2 * Math.PI * 440 * i / 44100)); to.putShort(s).putShort((short) (s / 2)); }
        final StringBuilder said = new StringBuilder();
        final ArrayList<Long> times = new ArrayList<>();
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int at = 0, bytes = 0, largest = 0, turn = 0;
        boolean ended = false;
        final long until = System.nanoTime() + 20000000000L;
        while (!ended && System.nanoTime() < until) {
            if (at <= pcm.length) {
                final int in = c.dequeueInputBuffer(0);
                if (in >= 0) {
                    final int n = Math.min(pcm.length - at, 4 * (700 + 331 * (turn++ % 5)));
                    c.getInputBuffer(in).put(pcm, at, n);
                    c.queueInputBuffer(in, 0, n, at / 4 * 1000000L / 44100, n == 0 ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    at = n == 0 ? pcm.length + 1 : at + n;
                }
            }
            final int out = c.dequeueOutputBuffer(info, 10000);
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                final MediaFormat f = c.getOutputFormat();
                final ByteBuffer csd = f.getByteBuffer("csd-0");
                said.append(f.getString(MediaFormat.KEY_MIME)).append(' ').append(f.getInteger(MediaFormat.KEY_SAMPLE_RATE)).append(' ').append(f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).append(' ')
                    .append(Integer.toHexString(csd.getShort(0) & 0xffff)).append("; ");
            } else if (out >= 0) {
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) said.append("config ").append(info.size).append(' ').append(Integer.toHexString(c.getOutputBuffer(out).order(ByteOrder.BIG_ENDIAN).getShort(0) & 0xffff)).append("; ");
                else if (info.size > 0) { times.add(info.presentationTimeUs); bytes += info.size; largest = Math.max(largest, info.size); }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) ended = true;
                c.releaseOutputBuffer(out, false);
            }
        }
        is(bad, "said", "audio/mp4a-latm 44100 2 1210; config 2 1210; ", said.toString());
        is(bad, "ended with so many units", "true 45", ended + " " + times.size());
        for (int i = 0; i < times.size(); i++) if (Math.abs(times.get(i) - i * 1024 * 1000000L / 44100) > 2) { bad.append("; unit ").append(i).append(" at ").append(times.get(i)); break; }
        is(bad, "its bytes", true, bytes > 10000 && bytes < 13500 && largest <= 1536);
        /* Begun anew after a flush, and once more after a stop. */
        c.flush();
        is(bad, "after a flush", "1 of 2", units(c, 2048) + " of 2");
        c.stop();
        c.configure(asked, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        c.start();
        is(bad, "after a stop", "1 of 2", units(c, 2048) + " of 2");
        c.release();
        return bad.toString();
    }
    /* A piece put in twice, one unit wanted for each 1024 samples: how many whole ones there are of the first. */
    private static int units(MediaCodec c, int samples) {
        final int in = c.dequeueInputBuffer(1000000);
        c.queueInputBuffer(in, 0, samples * 4 / 2, 0, 0);
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int n = 0;
        for (int out; (out = c.dequeueOutputBuffer(info, 50000)) != MediaCodec.INFO_TRY_AGAIN_LATER;) {
            if (out < 0) continue;
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) n++;
            c.releaseOutputBuffer(out, false);
        }
        return n;
    }

    private static String track(File f) throws IOException {
        final MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(f.getPath());
            final MediaFormat t = x.getTrackFormat(0);
            x.selectTrack(0);
            int n = 0;
            long last = 0;
            for (; x.getSampleTime() >= 0; x.advance()) { n++; last = x.getSampleTime(); }
            final int rate = t.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            return x.getTrackCount() + " " + t.getString(MediaFormat.KEY_MIME) + " " + rate + " " + t.getInteger(MediaFormat.KEY_CHANNEL_COUNT) + " " + Integer.toHexString(t.getByteBuffer("csd-0").getShort(0) & 0xffff)
                + (Math.abs(last - (n - 1) * 1024 * 1000000L / rate) < 500 ? " even" : " uneven, " + n + " units to " + last) + " " + n;
        } finally { x.release(); }
    }
    private static String without(String s, int[] count) { final int i = s.lastIndexOf(' '); count[0] = Integer.parseInt(s.substring(i + 1)); return s.substring(0, i); }

    static String recorder(final Context a) throws Exception {
        final StringBuilder bad = new StringBuilder();
        final File mp4 = new File(a.getCacheDir(), "recorded.m4a"), mobile = new File(a.getCacheDir(), "recorded.3gp"), adts = new File(a.getCacheDir(), "recorded.aac"), next = new File(a.getCacheDir(), "recorded-2.aac");
        final int[] n = new int[1];
        final MediaRecorder r = new MediaRecorder();
        is(bad, "a format before a source", "IllegalStateException", thrown(() -> { r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); return r; }));
        r.reset();
        r.setAudioSource(MediaRecorder.AudioSource.MIC);
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
        r.setAudioSamplingRate(44100);
        r.setAudioChannels(1);
        r.setAudioEncodingBitRate(64000);
        r.setOutputFile(mp4.getPath());
        is(bad, "started before it is prepared", "IllegalStateException", thrown(() -> { r.start(); return r; }));
        r.prepare();
        r.start();
        final int first = r.getMaxAmplitude();
        Thread.sleep(500);
        final int loud = r.getMaxAmplitude();
        r.pause();
        Thread.sleep(300);
        r.resume();
        Thread.sleep(200);
        r.stop();
        is(bad, "an MP4", "1 audio/mp4a-latm 44100 1 1208 even", without(track(mp4), n));
        /* (The test's microphone gives 160 samples a turn, every ten milliseconds at best: not a clock.) */
        is(bad, "as long as it was heard", true, n[0] >= 4);
        is(bad, "how loud: first asked, and later", "0 true", first + " " + (loud > 1000));
        /* An app that sets nothing: AMR in a 3GP on Android; and nothing heard. */
        r.setAudioSource(MediaRecorder.AudioSource.MIC);
        r.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP);
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB);
        r.setOutputFile(mobile);
        r.prepare();
        r.start();
        Thread.sleep(400);
        r.stop();
        is(bad, "a 3GP", "1 audio/mp4a-latm 8000 1 1588 even", without(track(mobile), n));
        /* (A film into a file of sound alone: Filming has those that are made.) */
        r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS);
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        r.setOutputFile(mobile);
        is(bad, "a film", "IOException", thrown(() -> { r.prepare(); return r; }));
        r.release();
        /* ADTS, as large as it may be, then on into the next file until that is too; and one as long as it may be: told on the looper it was made on. */
        final HandlerThread t = new HandlerThread("recordings");
        t.start();
        is(bad, "told", "802 803 802 801 ", told(t, m -> {
            m.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION);
            m.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS);
            m.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            m.setAudioSamplingRate(16000);
            m.setAudioEncodingBitRate(64000);
            m.setMaxFileSize(8192);
            m.setOutputFile(adts);
            m.prepare();
            m.setNextOutputFile(next);
        }, MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED));
        is(bad, "ADTS", "fff160 true fff160 true", head(adts) + " " + (adts.length() > 3000 && adts.length() <= 8192) + " " + head(next) + " " + (next.length() > 3000 && next.length() <= 8192));
        is(bad, "told of its time", "800 ", told(t, m -> {
            m.setAudioSource(MediaRecorder.AudioSource.MIC);
            m.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            m.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            m.setAudioSamplingRate(16000);
            m.setMaxDuration(300);
            m.setOutputFile(mp4);
            m.prepare();
        }, MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED));
        is(bad, "as long as it may be", "1 audio/mp4a-latm 16000 1 1408 even", without(track(mp4), n));
        is(bad, "its units", true, n[0] >= 5 && n[0] <= 10);
        t.quit();
        for (File f : new File[] { mp4, mobile, adts, next }) f.delete();
        places(bad);
        return bad.toString();
    }
    /* An AudioRecord's places, told by the clock to an app that reads nothing until it is told: every 1600 of 16000 frames a second, and the 2400th once. */
    private static void places(StringBuilder bad) throws Exception {
        final HandlerThread t = new HandlerThread("places");
        t.start();
        final android.media.AudioRecord r = new android.media.AudioRecord(MediaRecorder.AudioSource.MIC, 16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, 6400);
        final StringBuffer told = new StringBuffer();
        final CountDownLatch four = new CountDownLatch(4);
        r.setRecordPositionUpdateListener(new android.media.AudioRecord.OnRecordPositionUpdateListener() {
            @Override public void onMarkerReached(android.media.AudioRecord a) { told.append("marker "); }
            @Override public void onPeriodicNotification(android.media.AudioRecord a) { if (four.getCount() > 0) told.append(Thread.currentThread().getName()).append(' '); four.countDown(); }
        }, new Handler(t.getLooper()));
        r.setPositionNotificationPeriod(1600);
        r.setNotificationMarkerPosition(2400);
        final long began = System.nanoTime();
        r.startRecording();
        is(bad, "its places in time", true, four.await(20, TimeUnit.SECONDS));
        final long took = (System.nanoTime() - began) / 1000000;
        r.stop();
        is(bad, "its places", "places marker places places places ", told.toString());
        is(bad, "not sooner than they are", true, took >= 395);
        Thread.sleep(250);
        is(bad, "nothing after the end", "places marker places places places ", told.toString());
        r.release();
        t.quit();
    }
    private interface Made { void as(MediaRecorder m) throws Exception; }
    /* What a recorder says until it says `last`, which is waited for; then stopped and let go. */
    private static String told(HandlerThread t, Made how, int last) throws Exception {
        final StringBuffer told = new StringBuffer();
        final CountDownLatch over = new CountDownLatch(1);
        final MediaRecorder[] made = new MediaRecorder[1];
        final Throwable[] failed = new Throwable[1];
        final CountDownLatch begun = new CountDownLatch(1);
        new Handler(t.getLooper()).post(() -> {
            try {
                final MediaRecorder m = made[0] = new MediaRecorder();
                m.setOnInfoListener((of, what, extra) -> { told.append(what).append(' '); if (what == last) over.countDown(); });
                m.setOnErrorListener((of, what, extra) -> { told.append("error ").append(what).append(' '); over.countDown(); });
                how.as(m);
                m.start();
            } catch (Throwable e) { failed[0] = e; over.countDown(); }
            begun.countDown();
        });
        begun.await(10, TimeUnit.SECONDS);
        if (!over.await(20, TimeUnit.SECONDS)) told.append("and nothing more");
        if (failed[0] != null) throw new Exception(failed[0]);
        made[0].stop();
        made[0].release();
        return told.toString();
    }
    private static String head(File f) throws IOException { try (RandomAccessFile r = new RandomAccessFile(f, "r")) { final byte[] b = new byte[3]; r.readFully(b); return String.format("%02x%02x%02x", b[0], b[1], b[2] & 0xfc); } }
}

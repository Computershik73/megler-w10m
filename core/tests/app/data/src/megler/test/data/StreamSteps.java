package megler.test.data;

import android.content.res.AssetFileDescriptor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Transport streams and HTTP live streams (megler.media.Ts and Hls): assets/film.mp4 (60 pictures and 88 packets of AAC, 2 s) as ffmpeg has put it into
 * a transport stream (stream.ts) and into fragments of MP4 (stream.m4s), four parts of half a second each, with the lists it wrote for them (stream.m3u8,
 * fragments.m3u8). The same parts in a cipher, as one of two sizes, with one missing, and round and round as a live stream.
 */
final class StreamSteps {
    private StreamSteps() {}

    // ---- the file

    /** Each track's samples: how many, those one can begin with, from when to when; and the sound's bytes, summed. `skip`: so many of the sound's first are not counted. */
    private static String samples(MediaExtractor x, int skip) {
        StringBuilder s = new StringBuilder();
        ByteBuffer b = ByteBuffer.allocate(65536);
        for (int t = 0; t < x.getTrackCount(); t++) {
            x.selectTrack(t);
            x.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            int n = 0, sync = 0, sum = 0;
            long first = -1, last = -1;
            boolean sound = x.getTrackFormat(t).getString(MediaFormat.KEY_MIME).startsWith("audio/");
            for (int i = 0; sound && i < skip; i++) x.advance();
            for (int size; (size = x.readSampleData(b, 0)) >= 0; x.advance()) {
                if (first < 0) first = x.getSampleTime();
                last = Math.max(last, x.getSampleTime());
                n++;
                if ((x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) sync++;
                if (sound) for (int i = 0; i < size; i++) sum = sum * 31 + b.get(i);
            }
            x.unselectTrack(t);
            s.append(t == 0 ? "" : "; ").append(x.getTrackFormat(t).getString(MediaFormat.KEY_MIME)).append(' ').append(n).append(',').append(sync).append(' ').append((last - first + 500) / 1000)
                .append(" ms").append(sound ? " " + Integer.toHexString(sum) : "");
        }
        return s.toString();
    }

    static String file(Main a) throws Exception {
        StringBuilder said = new StringBuilder();
        MediaExtractor film = new MediaExtractor(), x = new MediaExtractor();
        java.io.File ts = new java.io.File(a.getCacheDir(), "stream.ts");
        try (AssetFileDescriptor f = a.getAssets().openFd("film.mp4"); java.io.FileOutputStream o = new java.io.FileOutputStream(ts)) {
            film.setDataSource(f.getFileDescriptor(), f.getStartOffset(), f.getLength());
            o.write(PlayerSteps.whole(a, "stream.ts"));
            x.setDataSource(ts.getPath());
            // (The film leaves out its sound's first packet, which an encoder makes of nothing; a transport stream has no way to say so.)
            String is = samples(film, 0), as = samples(x, 1);
            said.append(is.equals(as) ? "as the film: " + is.substring(0, is.lastIndexOf(' ')) : is + " NOT " + as);
            MediaFormat v = x.getTrackFormat(0), s = x.getTrackFormat(1);
            said.append("; ").append(v.getInteger(MediaFormat.KEY_WIDTH)).append('x').append(v.getInteger(MediaFormat.KEY_HEIGHT)).append(' ').append(s.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                .append(',').append(s.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).append(" length=").append(Math.abs(v.getLong(MediaFormat.KEY_DURATION) - 2030000) < 40000 ? "2 s" : "" + v.getLong(MediaFormat.KEY_DURATION));
            // (Every 15th picture is one to begin with: those at 1.0 s and 1.5 s, and what comes before them of the sound, 23 ms.)
            x.selectTrack(0);
            for (int mode : new int[] { MediaExtractor.SEEK_TO_PREVIOUS_SYNC, MediaExtractor.SEEK_TO_NEXT_SYNC, MediaExtractor.SEEK_TO_CLOSEST_SYNC }) {
                x.seekTo(1300000, mode);
                said.append(mode == MediaExtractor.SEEK_TO_PREVIOUS_SYNC ? "; before 1.3 s: " : mode == MediaExtractor.SEEK_TO_NEXT_SYNC ? ", after it: " : ", nearest: ").append((x.getSampleTime() + 5000) / 10000);
            }
            x.seekTo(1200000, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            said.append(", to 1.2 s: ").append((x.getSampleTime() + 5000) / 10000);
            x.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            said.append(", again from ").append((x.getSampleTime() + 5000) / 10000);
        } finally {
            film.release();
            x.release();
            ts.delete();
        }
        return said.toString();
    }

    // ---- the streams

    private static final class Server extends Thread {
        final ServerSocket socket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        final byte[] ts, mp4, key = "sixteen bytes it".getBytes(StandardCharsets.US_ASCII);
        final String parts, fragments;
        final int[][] at = new int[4][2];
        final StringBuilder asked = new StringBuilder();
        volatile boolean gone;
        long first;

        Server(Main a) throws IOException {
            super("stream-server");
            ts = PlayerSteps.whole(a, "stream.ts");
            mp4 = PlayerSteps.whole(a, "stream.m4s");
            parts = new String(PlayerSteps.whole(a, "stream.m3u8"), StandardCharsets.US_ASCII);
            fragments = new String(PlayerSteps.whole(a, "fragments.m3u8"), StandardCharsets.US_ASCII);
            int i = 0;
            for (String l : parts.split("\n")) if (l.startsWith("#EXT-X-BYTERANGE:")) { String[] r = l.trim().substring(17).split("@"); at[i][0] = Integer.parseInt(r[1]); at[i++][1] = Integer.parseInt(r[0]); }
            setDaemon(true);
        }
        String url(String path) { return "http://127.0.0.1:" + socket.getLocalPort() + "/a/" + path; }
        @Override public void run() {
            while (!gone) try { final Socket s = socket.accept(); Thread t = new Thread(() -> serve(s), "stream-server-one"); t.setDaemon(true); t.start(); } catch (IOException e) { return; }
        }
        private byte[] part(int i) { return Arrays.copyOfRange(ts, at[i][0], at[i][0] + at[i][1]); }
        private static String list(String more, String each) {
            StringBuilder s = new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:1\n" + more);
            for (int i = 0; i < 4; i++) s.append("#EXTINF:0.5,\n").append(each).append(i).append(".ts\n");
            return s.append("#EXT-X-ENDLIST\n").toString();
        }
        private byte[] answer(String path) throws Exception {
            switch (path) {
            case "stream.m3u8": return parts.getBytes(StandardCharsets.US_ASCII);
            case "fragments.m3u8": return fragments.getBytes(StandardCharsets.US_ASCII);
            case "stream.ts": return ts;
            case "stream.m4s": return mp4;
            case "secret.m3u8": return list("#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-KEY:METHOD=AES-128,URI=\"../key?of=it,all\"\n", "/c/").getBytes(StandardCharsets.US_ASCII);
            case "key?of=it,all": return key;
            case "missing.m3u8": return list("", "/m/").getBytes(StandardCharsets.US_ASCII);
            case "protected.m3u8": return list("#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://1\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n", "/p/").getBytes(StandardCharsets.US_ASCII);
            case "sizes.m3u8":
                return ("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=7680x4320,CODECS=\"avc1.640033,mp4a.40.2\"\nnone.m3u8\n"
                    + "#EXT-X-STREAM-INF:BANDWIDTH=100000,CODECS=\"av01.0.04M.08,mp4a.40.2\",RESOLUTION=64x48\nnone.m3u8\n"
                    + "#EXT-X-STREAM-INF:BANDWIDTH=200000,CODECS=\"avc1.42c00a,mp4a.40.2\",RESOLUTION=64x48\nstream.m3u8\n").getBytes(StandardCharsets.US_ASCII);
            case "live.m3u8": {
                final int now;
                synchronized (this) { if (first == 0) first = System.nanoTime(); now = 6 + (int) ((System.nanoTime() - first) / 500000000L); }
                StringBuilder s = new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:" + (now - 6) + "\n#EXT-X-DISCONTINUITY-SEQUENCE:" + (now - 6 + 3) / 4 + "\n");
                for (int i = now - 6; i < now; i++) s.append(i % 4 == 0 && i > now - 6 ? "#EXT-X-DISCONTINUITY\n" : "").append("#EXTINF:0.5,\n/p/").append(i % 4).append(".ts\n");
                return s.toString().getBytes(StandardCharsets.US_ASCII);
            }
            default: break;
            }
            if (path.length() == 6 && path.endsWith(".ts")) {
                final int i = path.charAt(2) - '0';
                if (path.startsWith("p/")) return part(i);
                if (path.startsWith("m/")) return i == 2 ? null : part(i);
                if (path.startsWith("c/")) {
                    Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
                    c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(ByteBuffer.allocate(16).putLong(0).putLong(7 + i).array()));
                    return c.doFinal(part(i));
                }
            }
            return null;
        }
        private void serve(Socket s) {
            try {
                StringBuilder head = new StringBuilder();
                InputStream in = s.getInputStream();
                for (int c; head.indexOf("\r\n\r\n") < 0 && (c = in.read()) >= 0;) head.append((char) c);
                String path = head.substring(head.indexOf(" ") + 1, head.indexOf(" HTTP"));
                path = path.startsWith("/a/") ? path.substring(3) : path.substring(1);
                synchronized (this) { asked.append(path).append(' '); }
                byte[] b = answer(path);
                int r = head.indexOf("Range: bytes="), from = r < 0 || b == null ? 0 : Math.min(b.length, Integer.parseInt(head.substring(r + 13, head.indexOf("-", r + 13))));
                OutputStream out = s.getOutputStream();
                if (b == null) out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                else if (path.endsWith(".m3u8")) {
                    // (A list of no length said, as those made for each question are.)
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.write(b);
                } else {
                    out.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + from + "-" + (b.length - 1) + "/" + b.length + "\r\nContent-Length: " + (b.length - from) + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(b, from, b.length - from);
                }
                out.flush();
            } catch (Exception e) { /* (who listened has gone) */ }
            finally { try { s.close(); } catch (IOException e) { } }
        }
        void end() throws IOException { gone = true; socket.close(); }
    }

    static String played(Main a) throws Exception {
        StringBuilder said = new StringBuilder();
        Server server = new Server(a);
        server.start();
        try {
            for (String what : new String[] { "stream", "fragments", "secret", "sizes", "missing" }) {
                PlayerSteps.Heard h = new PlayerSteps.Heard();
                try {
                    h.mp.setDataSource(server.url(what + ".m3u8"));
                    h.mp.setSurface(h.surface);
                    h.mp.prepareAsync();
                    said.append(what).append(": ").append(h.until("prepared", 0, 15000) >= 0 ? "prepared " : "NOT PREPARED ").append(h.mp.getVideoWidth()).append('x').append(h.mp.getVideoHeight()).append(' ').append(h.mp.getDuration());
                    // From the third part on, and to the end.
                    h.mp.seekTo(1100, android.media.MediaPlayer.SEEK_CLOSEST);
                    said.append(h.until("sought", 0, 15000) >= 0 ? " sought " : " NOT SOUGHT ").append(h.mp.getCurrentPosition());
                    h.mp.start();
                    said.append(h.until("ended", 0, 15000) >= 0 ? " ended" : " NOT ENDED").append(h.picture() >= 2 && h.picture() <= 4 ? ", the last picture seen" : ", picture " + h.picture());
                    synchronized (h) { for (String s : h.all) if (s.startsWith("error")) said.append(' ').append(s); }
                } finally { h.close(); }
                said.append("; ");
            }
            synchronized (server) { if (server.asked.indexOf("none") >= 0) said.append("asked for a size that is too large; "); }
            PlayerSteps.Heard h = new PlayerSteps.Heard();
            try {
                h.mp.setDataSource(server.url("protected.m3u8"));
                h.mp.prepareAsync();
                for (int i = 0; i < 500 && h.count("prepared") == 0; i++) { synchronized (h) { boolean e = false; for (String s : h.all) e |= s.startsWith("error"); if (e) break; } Thread.sleep(20); }
                said.append("protected: ").append(h.count("prepared") > 0 ? "PLAYED" : "refused");
            } finally { h.close(); }
        } finally { server.end(); }
        return said.toString();
    }

    /** A live stream: it has no length, plays on past the end of what its list named at first and past where its clock is set anew, and is let go of while it waits. */
    static String live(Main a) throws Exception {
        StringBuilder said = new StringBuilder();
        Server server = new Server(a);
        server.start();
        try {
            PlayerSteps.Heard h = new PlayerSteps.Heard();
            long took;
            try {
                h.mp.setDataSource(server.url("live.m3u8"));
                h.mp.setSurface(h.surface);
                h.mp.prepareAsync();
                said.append(h.until("prepared", 0, 15000) >= 0 ? "prepared " : "NOT PREPARED ").append(h.mp.getVideoWidth()).append('x').append(h.mp.getVideoHeight()).append(' ').append(h.mp.getDuration());
                h.mp.start();
                int at = 0;
                for (int i = 0; i < 1000 && (at = h.mp.getCurrentPosition()) < 5000; i++) Thread.sleep(20);
                said.append(at >= 5000 ? ", plays on" : ", AT " + at).append(h.mp.isPlaying() ? "" : ", STANDS").append(h.pictures > 60 ? ", pictures" : ", " + h.pictures + " PICTURES");
                synchronized (h) { for (String s : h.all) if (s.startsWith("error")) said.append(' ').append(s); }
            } finally {
                took = System.nanoTime();
                h.close();
                took = (System.nanoTime() - took) / 1000000;
            }
            said.append(took < 2000 ? ", let go of" : ", LET GO OF IN " + took + " ms");
        } finally { server.end(); }
        return said.toString();
    }
}

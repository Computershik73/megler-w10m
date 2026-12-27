package megler.test.data;

import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * MediaPlayer with films and streams, which megler.media.Player plays: assets/film.mp4 (64x48, 60 pictures at 30 a second with one to begin with every
 * 15, a tone beside them, 2 s), from its file and from an address that answers by ranges, sends elsewhere and breaks off; and a radio station, a
 * stream of MP3 (assets/radio.mp3 over and over) with no end. The tests' decoder makes the Nth picture of the luma 16 + 8 (N % 28).
 */
final class PlayerSteps {
    private PlayerSteps() {}

    /** A player that tells of itself on a thread of its own, and what it told. */
    private static final class Heard {
        final android.os.HandlerThread thread = new android.os.HandlerThread("player-told");
        final SurfaceTexture texture = new SurfaceTexture(false);
        final Surface surface = new Surface(texture);
        final List<String> all = new ArrayList<>();
        MediaPlayer mp;
        int pictures, percent = -1;

        Heard() throws Exception {
            thread.start();
            android.os.Handler h = new android.os.Handler(thread.getLooper());
            texture.setDefaultBufferSize(8, 8);
            texture.setOnFrameAvailableListener(t -> { synchronized (this) { pictures++; } }, h);
            h.post(() -> { synchronized (this) { mp = new MediaPlayer(); notifyAll(); } });
            synchronized (this) { while (mp == null) wait(); }
            mp.setOnPreparedListener(m -> told("prepared"));
            mp.setOnCompletionListener(m -> told("ended"));
            mp.setOnSeekCompleteListener(m -> told("sought"));
            mp.setOnErrorListener((m, what, extra) -> { told("error " + what + "," + extra); return true; });
            mp.setOnInfoListener((m, what, extra) -> { told(what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START ? "shown" : what == MediaPlayer.MEDIA_INFO_BUFFERING_START ? "waits"
                    : what == MediaPlayer.MEDIA_INFO_BUFFERING_END ? "goes on" : "info " + what); return true; });
            mp.setOnVideoSizeChangedListener((m, w, x) -> told(w + "x" + x));
            mp.setOnBufferingUpdateListener((m, p) -> { synchronized (this) { percent = p; } });
        }
        synchronized void told(String what) { all.add(what); notifyAll(); }
        /** Whether it was told (once more than `before`) within the time; in how many milliseconds: -1 where it was not. */
        synchronized long until(String what, int before, int ms) throws InterruptedException {
            long from = System.nanoTime(), left;
            while (count(what) <= before) {
                if ((left = ms - (System.nanoTime() - from) / 1000000) <= 0) return -1;
                wait(left);
            }
            return (System.nanoTime() - from) / 1000000;
        }
        synchronized int count(String what) { int n = 0; for (String s : all) if (s.equals(what)) n++; return n; }
        /** The number of the picture on the surface, by its grey; -1 for none that is one. */
        int picture() throws Exception {
            Bitmap b = (Bitmap) texture.getClass().getMethod("meglerFront").invoke(texture);
            if (b == null) return -1;
            int v = b.getPixel(b.getWidth() / 2, b.getHeight() / 2) & 255;
            for (int n = 0; n < 28; n++) if (Math.abs(Math.min(255, (298 * 8 * n + 128) >> 8) - v) <= 1) return n;
            return -1;
        }
        void close() {
            mp.release();
            surface.release();
            texture.release();
            thread.quit();
        }
    }

    private static boolean between(long v, long from, long to) { return v >= from && v <= to; }

    static String film(Main a) throws Exception {
        StringBuilder said = new StringBuilder();
        Heard h = new Heard();
        try {
            try (AssetFileDescriptor f = a.getAssets().openFd("film.mp4")) { h.mp.setDataSource(f.getFileDescriptor(), f.getStartOffset(), f.getLength()); }
            h.mp.setSurface(h.surface);
            h.mp.prepare();
            said.append(h.mp.getVideoWidth()).append('x').append(h.mp.getVideoHeight()).append(' ').append(h.mp.getDuration()).append(" tracks=");
            for (MediaPlayer.TrackInfo t : h.mp.getTrackInfo()) said.append(t.getTrackType());

            // Sought before it plays: that very picture is seen, and the place told is the one asked for.
            h.mp.seekTo(1000, MediaPlayer.SEEK_CLOSEST);
            boolean sought = h.until("sought", 0, 10000) >= 0;
            for (int i = 0; i < 100 && h.picture() != 30 % 28; i++) Thread.sleep(20);
            said.append("; sought=").append(sought).append(" picture=").append(h.picture()).append(" at=").append(h.mp.getCurrentPosition());
            // And as seekTo(int) does it: from the picture before it that one can begin with (every 15th).
            h.mp.seekTo(1400);
            sought = h.until("sought", 1, 10000) >= 0;
            for (int i = 0; i < 100 && h.picture() != 30 % 28; i++) Thread.sleep(20);
            said.append(" before: ").append(sought).append(',').append(h.picture()).append(" at=").append(h.mp.getCurrentPosition());

            // The second half played, in its time.
            int before;
            synchronized (h) { before = h.pictures; }
            h.mp.start();
            long took = h.until("ended", 0, 15000);
            Thread.sleep(100);
            int came;
            synchronized (h) { came = h.pictures - before; }
            said.append("; played=").append(between(took, 700, 2500) ? "in time" : took + " ms").append(" pictures=").append(came >= 15 ? "seen" : String.valueOf(came)).append(" last=").append(h.picture())
                    .append(" at=").append(h.mp.getCurrentPosition()).append(" plays=").append(h.mp.isPlaying());

            // Once more from the beginning; stopped on the way it stands.
            h.mp.start();
            Thread.sleep(700);
            h.mp.pause();
            int at = h.mp.getCurrentPosition();
            Thread.sleep(250);
            said.append("; again=").append(between(at, 150, 900) ? "on its way" : String.valueOf(at)).append(" stands=").append(h.mp.getCurrentPosition() == at);

            // Twice as fast, and round and round.
            h.mp.setPlaybackParams(h.mp.getPlaybackParams().setSpeed(2f));
            h.mp.seekTo(0);
            h.until("sought", 2, 10000);
            took = h.until("ended", 1, 15000);
            said.append("; twice as fast=").append(between(took, 700, 1900) ? "in time" : took + " ms");
            h.mp.setPlaybackParams(h.mp.getPlaybackParams().setSpeed(1f));
            h.mp.setLooping(true);
            h.mp.seekTo(1700, MediaPlayer.SEEK_CLOSEST);
            boolean round = false;
            for (int i = 0; i < 150 && !round; i++) {
                Thread.sleep(20);
                round = between(h.mp.getCurrentPosition(), 100, 1500) && i > 10;
            }
            said.append("; round=").append(round).append(',').append(h.mp.isPlaying()).append(",ended ").append(h.count("ended"));
            h.mp.setSurface(null);
            Thread.sleep(200);
            said.append("; without a surface plays=").append(h.mp.isPlaying());
            said.append("; told=").append(h.count("64x48")).append(',').append(h.count("shown"));
            synchronized (h) { for (String s : h.all) if (s.startsWith("error")) said.append(' ').append(s); }
        } finally {
            h.close();
        }
        return said.toString();
    }

    /** A film with three hundred megabytes behind it: only what is played of it is read. */
    static String large(Main a) throws Exception {
        File f = new File(a.getCacheDir(), "large.mp4");
        byte[] film = whole(a, "film.mp4");
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            r.setLength(film.length + 300L * 1024 * 1024);
            r.write(film);
            r.writeInt(300 * 1024 * 1024);
            r.write("free".getBytes(StandardCharsets.US_ASCII));
        }
        Heard h = new Heard();
        try {
            h.mp.setDataSource(f.getPath());
            h.mp.setSurface(h.surface);
            long from = System.nanoTime();
            h.mp.prepareAsync();
            long took = h.until("prepared", 0, 10000);
            h.mp.start();
            return "prepared=" + (took >= 0 && took < 3000 ? "at once" : took + " ms") + " shown=" + (h.until("shown", 0, 10000) >= 0) + " length=" + h.mp.getDuration();
        } finally {
            h.close();
            f.delete();
        }
    }

    private static byte[] whole(Main a, String asset) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        try (InputStream in = a.getAssets().open(asset)) { byte[] b = new byte[8192]; for (int n; (n = in.read(b)) > 0;) all.write(b, 0, n); }
        return all.toByteArray();
    }

    /** /moved sends to /film; /film answers by ranges and breaks off after 5000 bytes each time; /radio is MP3 without an end, three seconds at once and then as it is heard. */
    private static final class Server extends Thread {
        final ServerSocket socket = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        final byte[] film, second;
        int asked, ranges;
        volatile boolean gone;

        Server(Main a) throws IOException {
            super("player-server");
            film = whole(a, "film.mp4");
            second = whole(a, "radio.mp3");
            setDaemon(true);
        }
        String url(String path) { return "http://127.0.0.1:" + socket.getLocalPort() + path; }
        @Override public void run() {
            while (!gone) try { final Socket s = socket.accept(); Thread t = new Thread(() -> serve(s), "player-server-one"); t.setDaemon(true); t.start(); } catch (IOException e) { return; }
        }
        private void serve(Socket s) {
            try {
                StringBuilder head = new StringBuilder();
                InputStream in = s.getInputStream();
                for (int c; head.indexOf("\r\n\r\n") < 0 && (c = in.read()) >= 0;) head.append((char) c);
                String path = head.substring(head.indexOf(" ") + 1, head.indexOf(" HTTP"));
                int r = head.indexOf("Range: bytes="), from = r < 0 ? 0 : Integer.parseInt(head.substring(r + 13, head.indexOf("-", r + 13)));
                OutputStream out = s.getOutputStream();
                if (path.equals("/moved")) {
                    out.write(("HTTP/1.1 302 Found\r\nLocation: /film\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                } else if (path.equals("/film")) {
                    synchronized (this) { asked++; if (r >= 0) ranges++; }
                    out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Range: bytes " + from + "-" + (film.length - 1) + "/" + film.length + "\r\nContent-Length: "
                            + (film.length - from) + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(film, from, Math.min(5000, film.length - from));
                } else {
                    out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name: tests\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    for (int i = 0; !gone; i++) {
                        out.write(second);
                        out.flush();
                        if (i >= 3) Thread.sleep(950);
                    }
                }
                out.flush();
            } catch (IOException | InterruptedException | RuntimeException e) { /* (who listened has gone) */ }
            finally { try { s.close(); } catch (IOException e) { } }
        }
        void end() throws IOException { gone = true; socket.close(); }
    }

    static String stream(Main a) throws Exception {
        StringBuilder said = new StringBuilder();
        Server server = new Server(a);
        server.start();
        try {
            Heard h = new Heard();
            try {
                h.mp.setDataSource(server.url("/moved"));
                h.mp.setSurface(h.surface);
                h.mp.prepareAsync();
                said.append("film: prepared=").append(h.until("prepared", 0, 15000) >= 0).append(' ').append(h.mp.getVideoWidth()).append('x').append(h.mp.getVideoHeight()).append(' ').append(h.mp.getDuration());
                h.mp.start();
                said.append(" ended=").append(h.until("ended", 0, 20000) >= 0).append(" last=").append(h.picture());
                synchronized (h) { said.append(" read=").append(h.percent); for (String s : h.all) if (s.startsWith("error")) said.append(' ').append(s); }
                synchronized (server) { said.append(" asked=").append(server.asked >= 3 && server.ranges == server.asked ? "anew where it broke off" : server.asked + "," + server.ranges); }
            } finally {
                h.close();
            }
            h = new Heard();
            try {
                h.mp.setDataSource(server.url("/radio"));
                h.mp.prepareAsync();
                said.append("; radio: prepared=").append(h.until("prepared", 0, 15000) >= 0).append(" length=").append(h.mp.getDuration()).append(' ').append(h.mp.getVideoWidth()).append('x').append(h.mp.getVideoHeight());
                h.mp.start();
                int at = 0;
                for (int i = 0; i < 400 && (at = h.mp.getCurrentPosition()) < 1500; i++) Thread.sleep(20);
                said.append(" plays=").append(at >= 1500).append(',').append(h.mp.isPlaying());
                h.mp.seekTo(500);
                said.append(" sought=").append(h.until("sought", 0, 5000) >= 0);
                Thread.sleep(200);
                said.append(" goes on=").append(h.mp.getCurrentPosition() > at);
                synchronized (h) { for (String s : h.all) if (s.startsWith("error")) said.append(' ').append(s); }
            } finally {
                h.close();
            }
        } finally {
            server.end();
        }
        return said.toString();
    }
}

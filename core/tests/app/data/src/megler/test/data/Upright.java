package megler.test.data;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.view.PixelCopy;
import android.view.Surface;

/**
 * "film-upright": a film recorded with the phone upright (assets/upright.mp4). Its pictures, 64x32, lie on their side in the file, which says that they are to
 * be turned by 90 degrees; the decoder's surface shows them so on Android. The tests' decoder gives pictures of this size a white first quarter, so
 * each way of showing one says where that quarter is: a letter for each quarter of the upright picture, above from left to right, then below, W the white one.
 */
final class Upright {
    private Upright() {}

    private static String quarters(Bitmap b) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            int p = b.getPixel(b.getWidth() * (1 + 2 * (i & 1)) / 4, b.getHeight() * (1 + 2 * (i >> 1)) / 4), v = p & 255;
            s.append((p >>> 24) != 255 || v != (p >> 8 & 255) || v < 20 ? '?' : v > 200 ? 'W' : 'g');
        }
        return s.toString();
    }
    /** What an app that draws with the matrix sees: the place in the texture (its highest row first) of each quarter of the upright picture. */
    private static String quarters(SurfaceTexture t) {
        float[] m = new float[16];
        t.getTransformMatrix(m);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            float u = (1 + 2 * (i & 1)) / 4f, v = 1 - (1 + 2 * (i >> 1)) / 4f, x = m[0] * u + m[4] * v + m[12], y = m[1] * u + m[5] * v + m[13];
            s.append(x < 0 || x > 1 || y < 0 || y > 1 ? '?' : x < 0.5f && y < 0.5f ? 'W' : 'g');
        }
        return s.toString();
    }

    static String run(Main a) throws Exception {
        StringBuilder said = new StringBuilder();
        for (int turn : new int[] { -1, 0, 180, 270 }) {
            MediaExtractor x = new MediaExtractor();
            x.setDataSource(a.getAssets().openFd("upright.mp4"));
            MediaFormat f = x.getTrackFormat(0);
            x.selectTrack(0);
            if (turn < 0) said.append(f.getInteger(MediaFormat.KEY_WIDTH)).append('x').append(f.getInteger(MediaFormat.KEY_HEIGHT)).append(" turned ").append(f.getInteger("rotation-degrees"));
            else f.setInteger("rotation-degrees", turn);
            SurfaceTexture texture = new SurfaceTexture(false);
            Surface surface = new Surface(texture);
            MediaCodec codec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            codec.configure(f, surface, null, 0);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int pictures = 0;
            boolean more = true, ended = false;
            for (long give = System.nanoTime() + 20000000000L; !ended && System.nanoTime() < give;) {
                int i = more ? codec.dequeueInputBuffer(0) : -1;
                if (i >= 0) {
                    int n = x.readSampleData(codec.getInputBuffer(i), 0);
                    more = n >= 0;
                    codec.queueInputBuffer(i, 0, Math.max(0, n), more ? x.getSampleTime() : 0, more ? 0 : MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    x.advance();
                }
                i = codec.dequeueOutputBuffer(info, 10000);
                if (i < 0) continue;
                ended = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (info.size > 0) pictures++;
                codec.releaseOutputBuffer(i, info.size > 0);
            }
            codec.release();
            x.release();
            android.view.TextureView view = new android.view.TextureView(a);
            view.setSurfaceTexture(texture);
            boolean aside = turn < 0 || turn == 270;
            int w = aside ? 32 : 64, h = aside ? 64 : 32;
            Bitmap shown = view.getBitmap(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)), copied = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            final int[] result = { -1 };
            android.os.HandlerThread thread = new android.os.HandlerThread("copied");
            thread.start();
            PixelCopy.request(surface, copied, r -> { synchronized (result) { result[0] = r; result.notifyAll(); } }, new android.os.Handler(thread.getLooper()));
            synchronized (result) { for (long give = System.nanoTime() + 10000000000L; result[0] < 0 && System.nanoTime() < give;) result.wait(100); }
            thread.quit();
            said.append("; ").append(turn < 0 ? "as it says" : String.valueOf(turn)).append(": ").append(pictures).append(" view=").append(quarters(shown)).append(" matrix=").append(quarters(texture))
                    .append(" copied=").append(result[0]).append(',').append(quarters(copied));
            surface.release();
            texture.release();
        }
        return said.toString();
    }
}

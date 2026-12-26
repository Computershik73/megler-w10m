package megler.test.natives;

import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.view.Surface;

/** Native code's own decoders and media files (jni/nmedia.c). */
final class Media {
    static { System.loadLibrary("nmedia"); }
    private Media() {}

    /** `again`: a file the film's samples are written to. */
    private static native String film(Surface s, int fd, long from, long length, int sound, long soundFrom, long soundLength, int again);

    /** The assets' film and sound, demuxed and decoded by native code: into buffers, onto a surface, from callbacks; and what the surface has of it. */
    static String run(AssetManager assets, java.io.File folder) throws Exception {
        final int[] came = new int[1];
        android.os.HandlerThread thread = new android.os.HandlerThread("film");
        thread.start();
        android.graphics.SurfaceTexture texture = new android.graphics.SurfaceTexture(false);
        texture.setDefaultBufferSize(8, 8);
        texture.setOnFrameAvailableListener(t -> { synchronized (came) { came[0]++; } }, new android.os.Handler(thread.getLooper()));
        Surface surface = new Surface(texture);
        String said;
        java.io.File again = new java.io.File(folder, "again.mp4");
        try (AssetFileDescriptor film = assets.openFd("film.mp4"); AssetFileDescriptor sound = assets.openFd("tone.m4a");
                android.os.ParcelFileDescriptor to = android.os.ParcelFileDescriptor.open(again, android.os.ParcelFileDescriptor.MODE_READ_WRITE | android.os.ParcelFileDescriptor.MODE_CREATE
                        | android.os.ParcelFileDescriptor.MODE_TRUNCATE)) {
            said = film(surface, film.getParcelFileDescriptor().getFd(), film.getStartOffset(), film.getLength(), sound.getParcelFileDescriptor().getFd(),
                    sound.getStartOffset(), sound.getLength(), to.getFd());
        }
        // What native code wrote, as Java reads it.
        android.media.MediaExtractor x = new android.media.MediaExtractor();
        x.setDataSource(again.getPath());
        android.media.MediaFormat f = x.getTrackFormat(0);
        x.selectTrack(0);
        int samples = 1;
        while (x.advance()) samples++;
        said += ", read " + samples + " of " + f.getInteger(android.media.MediaFormat.KEY_WIDTH) + "x" + f.getInteger(android.media.MediaFormat.KEY_HEIGHT) + " turned "
                + f.getInteger(android.media.MediaFormat.KEY_ROTATION);
        x.release();
        Thread.sleep(300);
        android.graphics.Bitmap last = (android.graphics.Bitmap) texture.getClass().getMethod("meglerFront").invoke(texture);
        int pixel = last == null ? 0 : last.getPixel(last.getWidth() / 2, last.getHeight() / 2);
        surface.release();
        texture.release();
        thread.quit();
        synchronized (came) {
            return said + "; shown " + came[0] + ", the last " + (last == null ? "none" : last.getWidth() + "x" + last.getHeight()) + ((pixel >>> 24) == 255 && (pixel & 255) > 8
                    && (pixel & 255) == (pixel >> 8 & 255) ? " grey" : " " + Integer.toHexString(pixel));
        }
    }
}

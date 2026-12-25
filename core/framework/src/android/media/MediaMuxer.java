package android.media;

import android.media.MediaCodec.BufferInfo;
import android.util.Log;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.Locale;
import megler.media.Mp4Writer;

/** Coded pictures and sound put into a file: MP4 and 3GP. (WebM, HEIF and Ogg are not written: what would be put into them is not made here.) */
public final class MediaMuxer {
    public static final class OutputFormat {
        private OutputFormat() {}
        public static final int MUXER_OUTPUT_FIRST = 0, MUXER_OUTPUT_MPEG_4 = MUXER_OUTPUT_FIRST, MUXER_OUTPUT_WEBM = 1, MUXER_OUTPUT_3GPP = 2, MUXER_OUTPUT_HEIF = 3, MUXER_OUTPUT_OGG = 4, MUXER_OUTPUT_LAST = MUXER_OUTPUT_OGG;
    }
    private static final int INITIALIZED = 0, STARTED = 1, STOPPED = 2;
    private static final String[] STATES = { "INITIALIZED", "STARTED", "STOPPED" };
    private int mState = INITIALIZED, mTurned, mLast = -1;
    private String mPlace;
    private Mp4Writer mTo;
    private java.io.Closeable mFile;

    public MediaMuxer(String path, int format) throws IOException {
        if (path == null) throw new IllegalArgumentException("path must not be null");
        kind(format);
        final RandomAccessFile f = new RandomAccessFile(path, "rw");
        mFile = f;
        mTo = new Mp4Writer(f.getChannel(), format == OutputFormat.MUXER_OUTPUT_3GPP);
    }
    public MediaMuxer(FileDescriptor fd, int format) throws IOException {
        kind(format);
        /* (The app may close its own.) */
        final android.os.ParcelFileDescriptor own = android.os.ParcelFileDescriptor.dup(fd);
        mFile = own;
        mTo = new Mp4Writer(new FileOutputStream(own.getFileDescriptor()).getChannel(), format == OutputFormat.MUXER_OUTPUT_3GPP);
    }
    private static void kind(int format) {
        if (format == OutputFormat.MUXER_OUTPUT_MPEG_4 || format == OutputFormat.MUXER_OUTPUT_3GPP) return;
        if (format >= OutputFormat.MUXER_OUTPUT_FIRST && format <= OutputFormat.MUXER_OUTPUT_LAST) Log.w("MediaMuxer", "Megler writes MP4 and 3GP, not the format " + format);
        throw new IllegalArgumentException("format: " + format + " is invalid");
    }
    private String state() { return STATES[mState]; }

    public synchronized void setOrientationHint(int degrees) {
        if (degrees != 0 && degrees != 90 && degrees != 180 && degrees != 270) throw new IllegalArgumentException("Unsupported angle: " + degrees);
        if (mState != INITIALIZED) throw new IllegalStateException("Can't set rotation degrees due to wrong state(" + state() + ")");
        mTurned = degrees;
    }
    public synchronized void setLocation(float latitude, float longitude) {
        final int lat = (int) ((double) latitude * 10000 + 0.5), lng = (int) ((double) longitude * 10000 + 0.5);
        if (lat > 900000 || lat < -900000) throw new IllegalArgumentException("Latitude: " + latitude + " out of range.");
        if (lng > 1800000 || lng < -1800000) throw new IllegalArgumentException("Longitude: " + longitude + " out of range");
        if (mState != INITIALIZED || mTo == null) throw new IllegalStateException("Can't set location due to wrong state(" + state() + ")");
        mPlace = String.format(Locale.ROOT, "%+08.4f%+09.4f/", lat / 10000.0, lng / 10000.0);
    }
    public synchronized int addTrack(MediaFormat format) {
        if (format == null) throw new IllegalArgumentException("format must not be null.");
        if (mState != INITIALIZED) throw new IllegalStateException("Muxer is not initialized.");
        if (mTo == null) throw new IllegalStateException("Muxer has been released!");
        if (format.getKeys().isEmpty()) throw new IllegalArgumentException("format must not be empty.");
        final String mime = format.getString(MediaFormat.KEY_MIME);
        if (mime == null || !Mp4Writer.takes(mime)) throw new IllegalStateException("Failed to add the track to the muxer: " + mime);
        try { return mLast = mTo.add(new MediaFormat(format)); } catch (RuntimeException e) { throw new IllegalArgumentException("Invalid format.", e); }
    }
    public synchronized void start() {
        if (mTo == null) throw new IllegalStateException("Muxer has been released!");
        if (mState != INITIALIZED) throw new IllegalStateException("Can't start due to wrong state(" + state() + ")");
        if (mTo.tracks() == 0) throw new IllegalStateException("Failed to start the muxer");
        mState = STARTED;
    }
    public synchronized void stop() {
        if (mState != STARTED) throw new IllegalStateException("Can't stop due to wrong state(" + state() + ")");
        mState = STOPPED;
        try { mTo.finish(mTurned, mPlace); } catch (IOException | RuntimeException e) { throw new IllegalStateException("Failed to stop the muxer", e); }
    }
    public synchronized void writeSampleData(int trackIndex, ByteBuffer byteBuf, BufferInfo bufferInfo) {
        if (trackIndex < 0 || trackIndex > mLast) throw new IllegalArgumentException("trackIndex is invalid");
        if (byteBuf == null) throw new IllegalArgumentException("byteBuffer must not be null");
        if (bufferInfo == null) throw new IllegalArgumentException("bufferInfo must not be null");
        if (bufferInfo.size < 0 || bufferInfo.offset < 0 || bufferInfo.offset + bufferInfo.size > byteBuf.capacity()) throw new IllegalArgumentException("bufferInfo must specify a valid buffer offset and size");
        if (mTo == null) throw new IllegalStateException("Muxer has been released!");
        if (mState != STARTED) throw new IllegalStateException("Can't write, muxer is not started");
        try { mTo.write(trackIndex, byteBuf, bufferInfo.offset, bufferInfo.size, bufferInfo.presentationTimeUs, bufferInfo.flags); } catch (IOException e) { throw new IllegalStateException("writeSampleData returned an error", e); }
    }
    public synchronized void release() {
        try { if (mState == STARTED) stop(); } finally {
            if (mFile != null) try { mFile.close(); } catch (IOException e) {}
            mFile = null;
            mTo = null;
            if (mState != STOPPED) mState = STOPPED;
        }
    }
    @Override protected void finalize() { if (mFile != null) try { mFile.close(); } catch (IOException e) {} }
}

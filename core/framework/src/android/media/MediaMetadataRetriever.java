package android.media;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.net.Uri;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import megler.MediaCodecNative;
import megler.media.Bytes;
import megler.media.Container;
import megler.media.Tags;

/** What a media file says of itself -- how long it is, how large its picture, who sings -- the picture it carries, and its film's pictures by their times, decoded by the phone's decoder (megler.media reads the file). */
public class MediaMetadataRetriever implements AutoCloseable {
    public static final int METADATA_KEY_ALBUM = 1;
    public static final int METADATA_KEY_ALBUMARTIST = 13;
    public static final int METADATA_KEY_ARTIST = 2;
    public static final int METADATA_KEY_AUTHOR = 3;
    public static final int METADATA_KEY_BITRATE = 20;
    public static final int METADATA_KEY_BITS_PER_SAMPLE = 39;
    public static final int METADATA_KEY_CAPTURE_FRAMERATE = 25;
    public static final int METADATA_KEY_CD_TRACK_NUMBER = 0;
    public static final int METADATA_KEY_COLOR_RANGE = 37;
    public static final int METADATA_KEY_COLOR_STANDARD = 35;
    public static final int METADATA_KEY_COLOR_TRANSFER = 36;
    public static final int METADATA_KEY_COMPILATION = 15;
    public static final int METADATA_KEY_COMPOSER = 4;
    public static final int METADATA_KEY_DATE = 5;
    public static final int METADATA_KEY_DISC_NUMBER = 14;
    public static final int METADATA_KEY_DURATION = 9;
    public static final int METADATA_KEY_EXIF_LENGTH = 34;
    public static final int METADATA_KEY_EXIF_OFFSET = 33;
    public static final int METADATA_KEY_GENRE = 6;
    public static final int METADATA_KEY_HAS_AUDIO = 16;
    public static final int METADATA_KEY_HAS_IMAGE = 26;
    public static final int METADATA_KEY_HAS_VIDEO = 17;
    public static final int METADATA_KEY_IMAGE_COUNT = 27;
    public static final int METADATA_KEY_IMAGE_HEIGHT = 30;
    public static final int METADATA_KEY_IMAGE_PRIMARY = 28;
    public static final int METADATA_KEY_IMAGE_ROTATION = 31;
    public static final int METADATA_KEY_IMAGE_WIDTH = 29;
    public static final int METADATA_KEY_IS_DRM = 22;
    public static final int METADATA_KEY_LOCATION = 23;
    public static final int METADATA_KEY_MIMETYPE = 12;
    public static final int METADATA_KEY_NUM_TRACKS = 10;
    public static final int METADATA_KEY_SAMPLERATE = 38;
    public static final int METADATA_KEY_TIMED_TEXT_LANGUAGES = 21;
    public static final int METADATA_KEY_TITLE = 7;
    public static final int METADATA_KEY_VIDEO_CODEC_MIME_TYPE = 40;
    public static final int METADATA_KEY_VIDEO_FRAME_COUNT = 32;
    public static final int METADATA_KEY_VIDEO_HEIGHT = 19;
    public static final int METADATA_KEY_VIDEO_ROTATION = 24;
    public static final int METADATA_KEY_VIDEO_WIDTH = 18;
    public static final int METADATA_KEY_WRITER = 11;
    public static final int METADATA_KEY_XMP_LENGTH = 42;
    public static final int METADATA_KEY_XMP_OFFSET = 41;
    public static final int METADATA_KEY_YEAR = 8;
    public static final int OPTION_CLOSEST = 3;
    public static final int OPTION_CLOSEST_SYNC = 2;
    public static final int OPTION_NEXT_SYNC = 1;
    public static final int OPTION_PREVIOUS_SYNC = 0;
    private Container mFile;
    private String mPath;
    private long mSize = -1;

    public MediaMetadataRetriever() {}
    private synchronized void open(Bytes b, String path) {
        release();
        try {
            mFile = Container.open(b);
            mPath = path;
            mSize = b.size();
        } catch (IOException e) {
            try { b.close(); } catch (IOException x) {}
            throw new RuntimeException("setDataSource failed: status = 0x80000000", e);
        }
    }
    public void setDataSource(String path) throws IllegalArgumentException {
        if (path == null) throw new IllegalArgumentException("null path");
        final String scheme = Uri.parse(path).getScheme();
        if ("file".equals(scheme)) path = Uri.parse(path).getPath();
        else if ("http".equals(scheme) || "https".equals(scheme)) { setDataSource(path, new HashMap<>()); return; }
        try { open(Bytes.of(path), path); }
        catch (FileNotFoundException e) { throw new IllegalArgumentException(path + " does not exist"); }
        catch (IOException e) { throw new IllegalArgumentException("couldn't open " + path); }
    }
    public void setDataSource(String uri, Map<String, String> headers) throws IllegalArgumentException {
        try { open(Bytes.of(new URL(uri), headers), null); } catch (IOException e) { throw new RuntimeException("setDataSource failed: status = 0x80000000", e); }
    }
    public void setDataSource(FileDescriptor fd, long offset, long length) throws IllegalArgumentException {
        final Bytes b;
        try { b = Bytes.of(fd, offset, length); } catch (IOException e) { throw new IllegalArgumentException(e); }
        open(b, null);
    }
    public void setDataSource(FileDescriptor fd) throws IllegalArgumentException { setDataSource(fd, 0, 0x7ffffffffffffffL); }
    public void setDataSource(Context context, Uri uri) throws IllegalArgumentException, SecurityException {
        if (uri == null) throw new IllegalArgumentException("null uri");
        final String scheme = uri.getScheme();
        if (scheme == null || scheme.equals("file")) { setDataSource(uri.getPath()); return; }
        if (!scheme.equals(ContentResolver.SCHEME_CONTENT) && !scheme.equals(ContentResolver.SCHEME_ANDROID_RESOURCE)) { setDataSource(uri.toString(), new HashMap<>()); return; }
        try (AssetFileDescriptor a = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (a == null) throw new IllegalArgumentException("got null FileDescriptor for " + uri);
            if (a.getDeclaredLength() < 0) setDataSource(a.getFileDescriptor()); else setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getDeclaredLength());
        } catch (IOException e) {
            throw new IllegalArgumentException("could not access " + uri);
        }
    }
    public void setDataSource(MediaDataSource source) throws IllegalArgumentException {
        if (source == null) throw new IllegalArgumentException("null source");
        open(Bytes.of(source), null);
    }

    // ---- what it says
    private Container.Track first(boolean video) { for (Container.Track t : mFile.tracks) if (video ? t.video() : t.audio()) return t; return null; }
    private static String number(MediaFormat f, String key) { return f != null && f.containsKey(key) ? String.valueOf(f.getNumber(key)) : null; }
    public synchronized String extractMetadata(int key) {
        if (mFile == null) return null;
        final Container.Track v = first(true), a = first(false);
        final MediaFormat p = v != null ? v.format : null, s = a != null ? a.format : null;
        switch (key) {
        case METADATA_KEY_MIMETYPE: return mFile.mime;
        case METADATA_KEY_NUM_TRACKS: return String.valueOf(mFile.tracks.size());
        case METADATA_KEY_HAS_AUDIO: return a != null ? "yes" : null;
        case METADATA_KEY_HAS_VIDEO: return v != null ? "yes" : null;
        case METADATA_KEY_DURATION: { long us = -1; for (Container.Track t : mFile.tracks) us = Math.max(us, t.format.getLong(MediaFormat.KEY_DURATION, -1)); if (us < 0) us = mFile.durationUs; return us >= 0 ? String.valueOf((us + 500) / 1000) : null; }
        case METADATA_KEY_BITRATE: {
            if (mFile.tracks.size() == 1 && number(mFile.tracks.get(0).format, MediaFormat.KEY_BIT_RATE) != null) return number(mFile.tracks.get(0).format, MediaFormat.KEY_BIT_RATE);
            return mSize > 0 && mFile.durationUs > 0 ? String.valueOf((long) (mSize * 8e6 / mFile.durationUs)) : null;
        }
        case METADATA_KEY_VIDEO_WIDTH: return number(p, MediaFormat.KEY_WIDTH);
        case METADATA_KEY_VIDEO_HEIGHT: return number(p, MediaFormat.KEY_HEIGHT);
        case METADATA_KEY_VIDEO_ROTATION: return p != null ? String.valueOf(p.getInteger(MediaFormat.KEY_ROTATION, 0)) : null;
        case METADATA_KEY_VIDEO_FRAME_COUNT: return number(p, "megler-frames");
        case METADATA_KEY_VIDEO_CODEC_MIME_TYPE: return v != null ? v.mime() : null;
        case METADATA_KEY_COLOR_STANDARD: return number(p, "color-standard");
        case METADATA_KEY_COLOR_TRANSFER: return number(p, "color-transfer");
        case METADATA_KEY_COLOR_RANGE: return number(p, "color-range");
        case METADATA_KEY_SAMPLERATE: return number(s, MediaFormat.KEY_SAMPLE_RATE);
        case METADATA_KEY_BITS_PER_SAMPLE: return number(s, "bits-per-sample");
        case METADATA_KEY_HAS_IMAGE: case METADATA_KEY_IMAGE_COUNT: return null;
        default: return mFile.tags.get(key);
        }
    }
    public synchronized byte[] getEmbeddedPicture() { return mFile != null && mFile.tags.picture != null ? mFile.tags.picture.clone() : null; }

    // ---- its film's pictures
    public Bitmap getFrameAtTime() { return getFrameAtTime(-1, OPTION_CLOSEST_SYNC); }
    public Bitmap getFrameAtTime(long timeUs) { return getFrameAtTime(timeUs, OPTION_CLOSEST_SYNC); }
    public Bitmap getFrameAtTime(long timeUs, int option) { return getFrameAtTime(timeUs, option, null); }
    public Bitmap getFrameAtTime(long timeUs, int option, BitmapParams params) {
        if (option < OPTION_PREVIOUS_SYNC || option > OPTION_CLOSEST) throw new IllegalArgumentException("Unsupported option: " + option);
        return frame(timeUs, option, 0, 0, params);
    }
    /** (No larger than that, its shape kept.) */
    public Bitmap getScaledFrameAtTime(long timeUs, int option, int dstWidth, int dstHeight) { return getScaledFrameAtTime(timeUs, option, dstWidth, dstHeight, null); }
    public Bitmap getScaledFrameAtTime(long timeUs, int option, int dstWidth, int dstHeight, BitmapParams params) {
        if (option < OPTION_PREVIOUS_SYNC || option > OPTION_CLOSEST) throw new IllegalArgumentException("Unsupported option: " + option);
        if (dstWidth <= 0) throw new IllegalArgumentException("Invalid width: " + dstWidth);
        if (dstHeight <= 0) throw new IllegalArgumentException("Invalid height: " + dstHeight);
        return frame(timeUs, option, dstWidth, dstHeight, params);
    }
    public Bitmap getFrameAtIndex(int frameIndex) { return getFrameAtIndex(frameIndex, null); }
    public Bitmap getFrameAtIndex(int frameIndex, BitmapParams params) { final List<Bitmap> l = getFramesAtIndex(frameIndex, 1, params); return l.get(0); }
    public List<Bitmap> getFramesAtIndex(int frameIndex, int numFrames) { return getFramesAtIndex(frameIndex, numFrames, null); }
    public synchronized List<Bitmap> getFramesAtIndex(int frameIndex, int numFrames, BitmapParams params) {
        final Container.Track v = mFile != null ? first(true) : null;
        if (v == null) throw new IllegalStateException("Does not contain video or image sequences");
        final ArrayList<Long> times = new ArrayList<>();
        try { v.seek(0, 0); for (Container.Sample s; (s = v.next()) != null;) times.add(s.timeUs); } catch (IOException e) { throw new IllegalStateException(e); }
        if (frameIndex < 0 || numFrames < 1 || frameIndex >= times.size() || frameIndex > times.size() - numFrames) throw new IllegalArgumentException("Invalid frameIndex or numFrames: " + frameIndex + ", " + numFrames);
        java.util.Collections.sort(times);
        final ArrayList<Bitmap> all = new ArrayList<>();
        for (int i = 0; i < numFrames; i++) all.add(frame(times.get(frameIndex + i), OPTION_CLOSEST, 0, 0, params));
        return all;
    }
    public Bitmap getImageAtIndex(int imageIndex) { return getImageAtIndex(imageIndex, null); }
    public Bitmap getImageAtIndex(int imageIndex, BitmapParams params) { throw new IllegalStateException("Does not contain still images"); }
    public Bitmap getPrimaryImage() { return getImageAtIndex(-1, null); }
    public Bitmap getPrimaryImage(BitmapParams params) { return getImageAtIndex(-1, params); }
    public Bitmap getThumbnailImageAtIndex(int imageIndex, BitmapParams params, int targetSize, int maxPixels) { return null; }

    private synchronized Bitmap frame(long timeUs, int option, int width, int height, BitmapParams params) {
        final Container.Track v = mFile != null ? first(true) : null;
        if (v == null) return null;
        Bitmap b = null;
        try {
            /* (No time: a picture that has something on it -- of the first that one can begin with, the largest.) */
            if (timeUs < 0) {
                v.seek(0, OPTION_PREVIOUS_SYNC);
                int most = -1;
                Container.Sample s;
                for (int i = 0, n = 0; i < 20 && n < 2000 && (s = v.next()) != null; n++) if (s.sync) { i++; if (s.size > most) { most = s.size; timeUs = s.timeUs; } }
                timeUs = Math.max(0, timeUs);
            }
            b = decoded(v, timeUs, option);
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("MediaMetadataRetriever", "a picture at " + timeUs + " could not be decoded", e);
        }
        final int turn = v.format.getInteger(MediaFormat.KEY_ROTATION, 0);
        if (b != null) {
            float by = 1;
            if (width > 0) by = Math.min(1, turn % 180 == 0 ? Math.min((float) width / b.getWidth(), (float) height / b.getHeight()) : Math.min((float) width / b.getHeight(), (float) height / b.getWidth()));
            if (turn != 0 || by < 1) {
                final Matrix m = new Matrix();
                m.postScale(by, by);
                m.postRotate(turn);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            }
        } else if (mPath != null) b = megler.MediaFiles.windowsThumbnail(new File(mPath), width > 0 ? Math.max(width, height) : 1024, turn, v.format.getInteger(MediaFormat.KEY_WIDTH, 0), v.format.getInteger(MediaFormat.KEY_HEIGHT, 0));
        if (b != null && params != null) {
            if (params.mWanted != b.getConfig() && params.mWanted == Bitmap.Config.RGB_565) b = b.copy(params.mWanted, true);
            params.mGiven = b.getConfig();
        }
        return b;
    }
    private static byte[] bytes(ByteBuffer b) { if (b == null) return null; b = b.duplicate(); b.clear(); final byte[] a = new byte[b.remaining()]; b.get(a); return a; }
    /* The film decoded from the last picture one can begin with: that one alone, or on to the time that is asked for. */
    private Bitmap decoded(Container.Track v, long timeUs, int option) throws IOException {
        final MediaFormat f = v.format;
        if (!MediaCodecNative.supported(v.mime())) return null;
        final long codec = MediaCodecNative.create(v.mime());
        if (codec == 0) return null;
        long kept = 0;
        try {
            if (!MediaCodecNative.configure(codec, f.getInteger(MediaFormat.KEY_WIDTH, 0), f.getInteger(MediaFormat.KEY_HEIGHT, 0), 0, 0, bytes(f.getByteBuffer("csd-0")), bytes(f.getByteBuffer("csd-1")), bytes(f.getByteBuffer("csd-2")))) return null;
            final boolean closest = option == OPTION_CLOSEST;
            v.seek(timeUs, closest ? OPTION_PREVIOUS_SYNC : option);
            final long[] info = new long[3], size = new long[2];
            long keptAt = Long.MIN_VALUE, last = 0;
            ByteBuffer room = ByteBuffer.allocate(1 << 16);
            for (boolean end = false, done = false; !done;) {
                final Container.Sample s = end ? null : v.next();
                if (s != null) {
                    final int most = s.size * 2 + 64;
                    if (room.capacity() < most) room = ByteBuffer.allocate(most);
                    final int n = mFile.read(s, room, 0);
                    MediaCodecNative.decode(codec, room.array(), n, s.timeUs, s.sync ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                    last = s.timeUs;
                }
                if (s == null || !closest) { MediaCodecNative.decode(codec, new byte[0], 0, last, MediaCodec.BUFFER_FLAG_END_OF_STREAM); end = done = true; }
                for (long p; (p = MediaCodecNative.nextFrame(codec, info)) != 0;) {
                    /* (The nearer of the last before it and the first that is not.) */
                    final boolean better = kept == 0 || closest && Math.abs(info[0] - timeUs) <= Math.abs(keptAt - timeUs);
                    if (better) { if (kept != 0) MediaCodecNative.freeFrame(kept); kept = p; keptAt = info[0]; size[0] = info[1]; size[1] = info[2]; } else MediaCodecNative.freeFrame(p);
                    if (!closest || info[0] >= timeUs) done = true;
                }
            }
            if (kept == 0) return null;
            final Bitmap b = Bitmap.createBitmap((int) size[0], (int) size[1], Bitmap.Config.ARGB_8888);
            return MediaCodecNative.renderFrame(kept, b) ? b : null;
        } finally {
            if (kept != 0) MediaCodecNative.freeFrame(kept);
            MediaCodecNative.destroy(codec);
        }
    }

    @Override public void close() { release(); }
    public synchronized void release() {
        if (mFile != null) try { mFile.close(); } catch (IOException e) {}
        mFile = null;
        mPath = null;
    }
    @Override protected void finalize() { release(); }

    public static final class BitmapParams {
        private Bitmap.Config mWanted = Bitmap.Config.ARGB_8888, mGiven = Bitmap.Config.ARGB_8888;
        public BitmapParams() {}
        public void setPreferredConfig(Bitmap.Config config) { if (config == null) throw new IllegalArgumentException("preferred config can't be null"); mWanted = config; }
        public Bitmap.Config getPreferredConfig() { return mWanted; }
        public Bitmap.Config getActualConfig() { return mGiven; }
    }
}

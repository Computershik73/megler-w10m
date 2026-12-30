package android.media;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.PersistableBundle;
import java.io.FileDescriptor;
import java.io.IOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import megler.media.Bytes;
import megler.media.Container;

/** The tracks of a media file and their samples, those of the tracks chosen in the order of their times: megler.media reads MP4 and its kin, Matroska, Ogg, MP3, AAC, WAV, FLAC and AMR. */
public final class MediaExtractor {
    public static final int SEEK_TO_PREVIOUS_SYNC = 0, SEEK_TO_NEXT_SYNC = 1, SEEK_TO_CLOSEST_SYNC = 2;
    public static final int SAMPLE_FLAG_SYNC = 1, SAMPLE_FLAG_ENCRYPTED = 2, SAMPLE_FLAG_PARTIAL_FRAME = 4;
    private Container mFile;
    private boolean[] mChosen;
    private Container.Sample[] mAhead;
    private android.media.metrics.LogSessionId mSession = android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE;

    public MediaExtractor() {}
    private synchronized void open(Bytes b) throws IOException {
        release();
        try {
            final Container c = Container.open(b);
            if (!c.playable()) throw new IOException(c.mime + " is not taken apart here");
            mFile = c;
            mChosen = new boolean[mFile.tracks.size()];
            mAhead = new Container.Sample[mChosen.length];
        } catch (IOException e) {
            try { b.close(); } catch (IOException x) {}
            throw new IOException("Failed to instantiate extractor.", e);
        }
    }
    public void setDataSource(MediaDataSource source) throws IOException { open(Bytes.of(source)); }
    public void setDataSource(Context context, Uri uri, Map<String, String> headers) throws IOException {
        final String scheme = uri.getScheme();
        if (scheme == null || scheme.equals("file")) { setDataSource(uri.getPath()); return; }
        if (scheme.equals(ContentResolver.SCHEME_CONTENT) || scheme.equals(ContentResolver.SCHEME_ANDROID_RESOURCE)) {
            try (AssetFileDescriptor a = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
                if (a == null) return;
                setDataSource(a);
                return;
            } catch (SecurityException e) {
                throw new IOException(e);
            }
        }
        setDataSource(uri.toString(), headers);
    }
    public void setDataSource(String path, Map<String, String> headers) throws IOException {
        if (path.startsWith("http://") || path.startsWith("https://")) open(Bytes.of(new URL(path), headers));
        else open(Bytes.of(path.startsWith("file://") ? Uri.parse(path).getPath() : path));
    }
    public void setDataSource(String path) throws IOException { setDataSource(path, null); }
    public void setDataSource(AssetFileDescriptor a) throws IOException {
        if (a.getDeclaredLength() < 0) setDataSource(a.getFileDescriptor()); else setDataSource(a.getFileDescriptor(), a.getStartOffset(), a.getDeclaredLength());
    }
    public void setDataSource(FileDescriptor fd) throws IOException { setDataSource(fd, 0, 0x7ffffffffffffffL); }
    public void setDataSource(FileDescriptor fd, long offset, long length) throws IOException { open(Bytes.of(fd, offset, length)); }

    public synchronized int getTrackCount() { return mFile == null ? 0 : mFile.tracks.size(); }
    private Container.Track track(int i) { if (mFile == null || i < 0 || i >= mFile.tracks.size()) throw new IllegalArgumentException("there is no track " + i); return mFile.tracks.get(i); }
    public synchronized MediaFormat getTrackFormat(int index) { final MediaFormat f = track(index).format; final MediaFormat g = new MediaFormat(); for (String k : f.getKeys()) if (!k.startsWith("megler-")) copy(f, g, k); return g; }
    private static void copy(MediaFormat from, MediaFormat to, String k) {
        switch (from.getValueTypeForKey(k)) {
        case MediaFormat.TYPE_INTEGER: to.setInteger(k, from.getInteger(k)); break;
        case MediaFormat.TYPE_LONG: to.setLong(k, from.getLong(k)); break;
        case MediaFormat.TYPE_FLOAT: to.setFloat(k, from.getFloat(k)); break;
        case MediaFormat.TYPE_STRING: to.setString(k, from.getString(k)); break;
        case MediaFormat.TYPE_BYTE_BUFFER: to.setByteBuffer(k, from.getByteBuffer(k).duplicate()); break;
        }
    }
    public synchronized void selectTrack(int index) {
        final Container.Track t = track(index);
        if (mChosen[index]) return;
        mChosen[index] = true;
        /* (From its beginning, wherever the others are.) */
        try { t.seek(Long.MIN_VALUE / 4, SEEK_TO_PREVIOUS_SYNC); mAhead[index] = t.next(); } catch (IOException e) { mAhead[index] = null; }
    }
    public synchronized void unselectTrack(int index) { track(index); mChosen[index] = false; mAhead[index] = null; }
    public synchronized void seekTo(long timeUs, int mode) {
        if (mFile == null) return;
        for (int i = 0; i < mChosen.length; i++) if (mChosen[i]) try { final Container.Track t = mFile.tracks.get(i); t.seek(timeUs, mode); mAhead[i] = t.next(); } catch (IOException e) { mAhead[i] = null; }
    }
    /* The track whose sample is the next: the earliest. */
    private int now() {
        int at = -1;
        if (mAhead != null) for (int i = 0; i < mAhead.length; i++) if (mAhead[i] != null && (at < 0 || mAhead[i].timeUs < mAhead[at].timeUs)) at = i;
        return at;
    }
    public synchronized boolean advance() {
        final int i = now();
        if (i < 0) return false;
        try { mAhead[i] = mFile.tracks.get(i).next(); } catch (IOException e) { mAhead[i] = null; }
        return now() >= 0;
    }
    public synchronized int readSampleData(ByteBuffer buffer, int offset) {
        final int i = now();
        if (i < 0) return -1;
        try {
            final int size = mFile.read(mAhead[i], buffer, offset);
            buffer.limit(offset + size);
            buffer.position(offset);
            return size;
        } catch (IOException e) {
            return -1;
        }
    }
    public synchronized int getSampleTrackIndex() { return now(); }
    /** (Before 0 for what an encoder put before the sound, as Android 11 and later tell it; the decoder leaves it out.) */
    public synchronized long getSampleTime() { final int i = now(); return i < 0 ? -1 : mAhead[i].timeUs; }
    public synchronized long getSampleSize() { final int i = now(); return i < 0 ? -1 : mAhead[i].size; }
    public synchronized int getSampleFlags() { final int i = now(); return i < 0 ? -1 : mAhead[i].sync ? SAMPLE_FLAG_SYNC : 0; }
    public boolean getSampleCryptoInfo(MediaCodec.CryptoInfo info) { return false; }
    public long getCachedDuration() { return -1; }
    public boolean hasCacheReachedEndOfStream() { return true; }
    public Map<UUID, byte[]> getPsshInfo() { return null; }
    public DrmInitData getDrmInitData() { return null; }
    public CasInfo getCasInfo(int index) { return null; }
    public void setMediaCas(MediaCas cas) {}
    public List<AudioPresentation> getAudioPresentations(int trackIndex) { return new ArrayList<>(); }
    public void setLogSessionId(android.media.metrics.LogSessionId id) { mSession = id; }
    public android.media.metrics.LogSessionId getLogSessionId() { return mSession; }
    public synchronized PersistableBundle getMetrics() {
        final PersistableBundle b = new PersistableBundle();
        if (mFile == null) return b;
        b.putString(MetricsConstants.FORMAT, mFile.getClass().getSimpleName());
        b.putString(MetricsConstants.MIME_TYPE, mFile.mime);
        b.putInt(MetricsConstants.TRACKS, mFile.tracks.size());
        return b;
    }
    public synchronized void release() {
        if (mFile != null) try { mFile.close(); } catch (IOException e) {}
        mFile = null;
        mAhead = null;
        mChosen = null;
    }
    @Override protected void finalize() { release(); }

    public static final class CasInfo {
        private final int mSystemId;
        private final MediaCas.Session mSession;
        private final byte[] mPrivateData;
        CasInfo(int systemId, MediaCas.Session session, byte[] privateData) { mSystemId = systemId; mSession = session; mPrivateData = privateData; }
        public int getSystemId() { return mSystemId; }
        public byte[] getPrivateData() { return mPrivateData; }
        public MediaCas.Session getSession() { return mSession; }
    }
    public static final class MetricsConstants {
        private MetricsConstants() {}
        public static final String FORMAT = "android.media.mediaextractor.fmt", MIME_TYPE = "android.media.mediaextractor.mime", TRACKS = "android.media.mediaextractor.ntrk";
    }
}

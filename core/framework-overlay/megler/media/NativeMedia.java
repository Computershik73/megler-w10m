// A part of Megler's framework (tools/build-framework.sh): native code's decoders and media files in a Java app.
//
// libmediandk's AMediaCodec and AMediaExtractor (core/src/drivers/mg_java_nmedia.c) are the framework's own MediaCodec and
// MediaExtractor there, as on Android both are one thing under two names: native code decodes what Java decodes, on the
// graphics processor where Java's does, and onto the same surfaces. Each is kept here by a number, which is what native code's
// handle holds; a format passes as bytes, and what Java would throw is an error's number (media_status_t's).
//
// Before, they were for a Unity game's films alone, and those of a game that runs without Java: a codec took nothing but the
// extractor's own tickets, and in a Java app its pictures went nowhere. VLC, which decodes through AMediaCodec, had no hardware
// decoder, and a Unity game's VideoPlayer showed black.
package megler.media;

import android.media.MediaCodec;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.util.SparseArray;
import android.view.Surface;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public final class NativeMedia {
    private NativeMedia() {}

    /* media_status_t */
    private static final int UNKNOWN = -10000, UNSUPPORTED = -10002, OBJECT = -10003, PARAMETER = -10004, OPERATION = -10005, IO = -10007;

    private static final SparseArray<Object> sHeld = new SparseArray<>();
    private static int sLast, sSaid;

    private static int hold(Object o) {
        synchronized (sHeld) {
            sHeld.put(++sLast, o);
            return sLast;
        }
    }
    private static Object held(int id) { synchronized (sHeld) { return sHeld.get(id); } }
    private static Object letGo(int id) {
        synchronized (sHeld) {
            Object o = sHeld.get(id);
            sHeld.remove(id);
            return o;
        }
    }

    /** The number of what Java threw, which is said (the first forty). */
    private static int error(String what, Throwable t) {
        boolean say;
        synchronized (sHeld) { say = sSaid++ < 40; }
        if (say) Log.w("MeglerMedia", "native code's " + what + ": " + t);
        if (t instanceof MediaCodec.CodecException) return UNKNOWN;
        return t instanceof IllegalStateException ? OPERATION : t instanceof IllegalArgumentException ? PARAMETER : t instanceof IOException ? IO : UNKNOWN;
    }

    // ---- formats: for each key { its kind, the length of its name (2 bytes), its name, its value }, the lowest byte first

    private static final int INT = 1, LONG = 2, FLOAT = 3, STRING = 4, BYTES = 5;

    static byte[] pack(MediaFormat f) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String k : f.getKeys()) {
            if (k.startsWith("megler")) continue;
            byte[] name = k.getBytes(StandardCharsets.UTF_8), value;
            int kind;
            switch (f.getValueTypeForKey(k)) {
            case MediaFormat.TYPE_INTEGER: kind = INT; value = number(4).putInt(f.getInteger(k)).array(); break;
            case MediaFormat.TYPE_LONG: kind = LONG; value = number(8).putLong(f.getLong(k)).array(); break;
            case MediaFormat.TYPE_FLOAT: kind = FLOAT; value = number(4).putFloat(f.getFloat(k)).array(); break;
            case MediaFormat.TYPE_STRING: {
                kind = STRING;
                String s = f.getString(k);
                value = s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
                break;
            }
            case MediaFormat.TYPE_BYTE_BUFFER: {
                kind = BYTES;
                ByteBuffer b = f.getByteBuffer(k).duplicate();
                b.position(0);
                value = new byte[b.remaining()];
                b.get(value);
                break;
            }
            default: continue;
            }
            out.write(kind);
            out.write(name.length);
            out.write(name.length >> 8);
            out.write(name, 0, name.length);
            if (kind == STRING || kind == BYTES) out.write(number(4).putInt(value.length).array(), 0, 4);
            out.write(value, 0, value.length);
        }
        return out.toByteArray();
    }
    private static ByteBuffer number(int size) { return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN); }

    static MediaFormat unpack(byte[] all) {
        MediaFormat f = new MediaFormat();
        ByteBuffer b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        while (b.remaining() >= 3) {
            int kind = b.get();
            byte[] name = new byte[b.getShort() & 0xFFFF];
            b.get(name);
            String k = new String(name, StandardCharsets.UTF_8);
            if (kind == INT) f.setInteger(k, b.getInt());
            else if (kind == LONG) f.setLong(k, b.getLong());
            else if (kind == FLOAT) f.setFloat(k, b.getFloat());
            else {
                byte[] value = new byte[b.getInt()];
                b.get(value);
                if (kind == STRING) f.setString(k, new String(value, StandardCharsets.UTF_8));
                else f.setByteBuffer(k, ByteBuffer.wrap(value));
            }
        }
        return f;
    }

    // ---- decoders

    private static final class Codec {
        final MediaCodec codec;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long told;                     // native code's, for its callbacks; 0 without them
        HandlerThread thread;

        Codec(MediaCodec c) { codec = c; }

        void callsBack() {
            if (told == 0) {
                codec.setCallback(null);
                return;
            }
            if (thread == null) {
                thread = new HandlerThread("NDK MediaCodec_");
                thread.start();
            }
            final long self = told;
            codec.setCallback(new MediaCodec.Callback() {
                @Override public void onInputBufferAvailable(MediaCodec c, int index) { nInput(self, index); }
                @Override public void onOutputBufferAvailable(MediaCodec c, int index, MediaCodec.BufferInfo i) {
                    nOutput(self, index, i.offset, i.size, i.presentationTimeUs, i.flags);
                }
                @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat f) { nFormat(self, pack(f)); }
                @Override public void onError(MediaCodec c, MediaCodec.CodecException e) {
                    nError(self, UNKNOWN, e.isRecoverable() ? 2 : e.isTransient() ? 1 : 0, e.getDiagnosticInfo());
                }
            }, new Handler(thread.getLooper()));
        }
    }
    private static MediaCodec codecOf(int id) {
        Object o = held(id);
        if (!(o instanceof Codec)) throw new IllegalArgumentException("no such codec");
        return ((Codec) o).codec;
    }

    /** `how`: 0 a decoder for the type, 1 the codec of the name, 2 an encoder for the type. 0 where there is none. */
    static int codec(String what, int how) {
        try {
            return hold(new Codec(how == 0 ? MediaCodec.createDecoderByType(what) : how == 1 ? MediaCodec.createByCodecName(what) : MediaCodec.createEncoderByType(what)));
        } catch (IOException | RuntimeException e) {
            error("AMediaCodec for " + what, e);
            return 0;
        }
    }
    static int configure(int id, byte[] format, Surface surface, int flags) {
        try {
            Codec c = (Codec) held(id);
            if (c == null) return OBJECT;
            // (The codec has forgotten who it called back, if it was stopped since.)
            if (c.told != 0) c.callsBack();
            c.codec.configure(unpack(format), surface, null, flags);
            return 0;
        } catch (RuntimeException e) {
            return error("AMediaCodec_configure", e);
        }
    }
    static int callback(int id, long told) {
        try {
            Codec c = (Codec) held(id);
            if (c == null) return OBJECT;
            c.told = told;
            c.callsBack();
            return 0;
        } catch (RuntimeException e) {
            return error("AMediaCodec_setAsyncNotifyCallback", e);
        }
    }
    static int start(int id) { try { codecOf(id).start(); return 0; } catch (RuntimeException e) { return error("AMediaCodec_start", e); } }
    static int stop(int id) { try { codecOf(id).stop(); return 0; } catch (RuntimeException e) { return error("AMediaCodec_stop", e); } }
    static int flush(int id) { try { codecOf(id).flush(); return 0; } catch (RuntimeException e) { return error("AMediaCodec_flush", e); } }
    /** Gone: no callback is running, nor will be, once this returns (but from within one). */
    static void release(int id) {
        Object o = letGo(id);
        if (!(o instanceof Codec)) return;
        Codec c = (Codec) o;
        try { c.codec.release(); } catch (RuntimeException e) { error("AMediaCodec_delete", e); }
        if (c.thread == null) return;
        c.thread.quit();
        if (Thread.currentThread() != c.thread) try { c.thread.join(5000); } catch (InterruptedException e) { /* (it ends without being waited for) */ }
    }
    static int dequeueInput(int id, long timeoutUs) {
        try { return codecOf(id).dequeueInputBuffer(timeoutUs); } catch (RuntimeException e) { return error("AMediaCodec_dequeueInputBuffer", e); }
    }
    static ByteBuffer input(int id, int index) { try { return codecOf(id).getInputBuffer(index); } catch (RuntimeException e) { return null; } }
    static int queueInput(int id, int index, int offset, int size, long timeUs, int flags) {
        try {
            codecOf(id).queueInputBuffer(index, offset, size, timeUs, flags);
            return 0;
        } catch (RuntimeException e) {
            return error("AMediaCodec_queueInputBuffer", e);
        }
    }
    /** { an output's number or INFO_*, its offset, its size, its time, its flags } */
    static long[] dequeueOutput(int id, long timeoutUs) {
        try {
            Codec c = (Codec) held(id);
            if (c == null) return new long[] { OBJECT, 0, 0, 0, 0 };
            synchronized (c.info) {
                int i = c.codec.dequeueOutputBuffer(c.info, timeoutUs);
                return new long[] { i, i < 0 ? 0 : c.info.offset, i < 0 ? 0 : c.info.size, i < 0 ? 0 : c.info.presentationTimeUs, i < 0 ? 0 : c.info.flags };
            }
        } catch (RuntimeException e) {
            return new long[] { error("AMediaCodec_dequeueOutputBuffer", e), 0, 0, 0, 0 };
        }
    }
    static ByteBuffer output(int id, int index) { try { return codecOf(id).getOutputBuffer(index); } catch (RuntimeException e) { return null; } }
    /** `timed`: to be shown at `atNs`. */
    static int releaseOutput(int id, int index, boolean render, boolean timed, long atNs) {
        try {
            if (timed) codecOf(id).releaseOutputBuffer(index, atNs); else codecOf(id).releaseOutputBuffer(index, render);
            return 0;
        } catch (RuntimeException e) {
            return error("AMediaCodec_releaseOutputBuffer", e);
        }
    }
    /** `which`: 0 of the outputs, 1 of the input, 2 of the output `index`. */
    static byte[] format(int id, int which, int index) {
        try {
            MediaCodec c = codecOf(id);
            return pack(which == 0 ? c.getOutputFormat() : which == 1 ? c.getInputFormat() : c.getOutputFormat(index));
        } catch (RuntimeException e) {
            error("AMediaCodec's format", e);
            return null;
        }
    }
    static int surface(int id, Surface s) { try { codecOf(id).setOutputSurface(s); return 0; } catch (RuntimeException e) { return error("AMediaCodec_setOutputSurface", e); } }
    static String name(int id) { try { return codecOf(id).getName(); } catch (RuntimeException e) { return null; } }

    private static native void nInput(long self, int index);
    private static native void nOutput(long self, int index, int offset, int size, long timeUs, int flags);
    private static native void nFormat(long self, byte[] format);
    private static native void nError(long self, int error, int action, String detail);

    // ---- media files

    private static MediaExtractor fileOf(int id) {
        Object o = held(id);
        if (!(o instanceof MediaExtractor)) throw new IllegalArgumentException("no such extractor");
        return (MediaExtractor) o;
    }
    static int extractor() { return hold(new MediaExtractor()); }
    static void closeExtractor(int id) {
        Object o = letGo(id);
        if (o instanceof MediaExtractor) ((MediaExtractor) o).release();
    }
    static int open(int id, int fd, long offset, long length) {
        // (The descriptor stays the app's: what reads the file has a duplicate of its own.)
        try (ParcelFileDescriptor p = ParcelFileDescriptor.fromFd(fd)) {
            fileOf(id).setDataSource(p.getFileDescriptor(), offset, length);
            return 0;
        } catch (IOException | RuntimeException e) {
            return error("AMediaExtractor_setDataSourceFd", e);
        }
    }
    static int open(int id, String location) {
        try {
            fileOf(id).setDataSource(location);
            return 0;
        } catch (IOException | RuntimeException e) {
            return error("AMediaExtractor_setDataSource of " + location, e);
        }
    }
    /** The app's own reader (AMediaDataSource), a number of the core's. */
    static int open(int id, final long source) {
        try {
            fileOf(id).setDataSource(new MediaDataSource() {
                @Override public int readAt(long at, byte[] b, int offset, int size) { return nRead(source, at, b, offset, size); }
                @Override public long getSize() { return nSize(source); }
                @Override public void close() {}
            });
            return 0;
        } catch (IOException | RuntimeException e) {
            return error("AMediaExtractor_setDataSourceCustom", e);
        }
    }
    static int tracks(int id) { try { return fileOf(id).getTrackCount(); } catch (RuntimeException e) { return 0; } }
    static byte[] trackFormat(int id, int index) { try { return pack(fileOf(id).getTrackFormat(index)); } catch (RuntimeException e) { return null; } }
    static byte[] fileFormat(int id) {
        try {
            MediaFormat f = new MediaFormat();
            String mime = fileOf(id).getMetrics().getString(MediaExtractor.MetricsConstants.MIME_TYPE);
            if (mime != null) f.setString(MediaFormat.KEY_MIME, mime);
            return pack(f);
        } catch (RuntimeException e) {
            return null;
        }
    }
    static int select(int id, int index, boolean on) {
        try {
            if (on) fileOf(id).selectTrack(index); else fileOf(id).unselectTrack(index);
            return 0;
        } catch (RuntimeException e) {
            return error("AMediaExtractor_selectTrack", e);
        }
    }
    static int read(int id, ByteBuffer into) { try { return fileOf(id).readSampleData(into, 0); } catch (RuntimeException e) { return error("AMediaExtractor_readSampleData", e); } }
    static boolean advance(int id) { try { return fileOf(id).advance(); } catch (RuntimeException e) { return false; } }
    static int seek(int id, long timeUs, int mode) { try { fileOf(id).seekTo(timeUs, mode); return 0; } catch (RuntimeException e) { return error("AMediaExtractor_seekTo", e); } }
    /** `what` of the sample that is next: 0 its track, 1 its time, 2 its flags, 3 its size; -1 with none. */
    static long sample(int id, int what) {
        try {
            MediaExtractor x = fileOf(id);
            return what == 0 ? x.getSampleTrackIndex() : what == 1 ? x.getSampleTime() : what == 2 ? x.getSampleFlags() : x.getSampleSize();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // ---- files written (AMediaMuxer)

    private static final class Muxer { android.media.MediaMuxer to; final java.util.ArrayList<byte[]> formats = new java.util.ArrayList<>(); }
    private static Muxer muxerOf(int id) {
        Object o = held(id);
        if (!(o instanceof Muxer)) throw new IllegalArgumentException("no such muxer");
        return (Muxer) o;
    }
    static int muxer(int fd, int format) {
        try (ParcelFileDescriptor p = ParcelFileDescriptor.fromFd(fd)) {
            Muxer m = new Muxer();
            m.to = new android.media.MediaMuxer(p.getFileDescriptor(), format);
            return hold(m);
        } catch (IOException | RuntimeException e) {
            error("AMediaMuxer_new", e);
            return 0;
        }
    }
    static void closeMuxer(int id) {
        Object o = letGo(id);
        if (o instanceof Muxer) try { ((Muxer) o).to.release(); } catch (RuntimeException e) { error("AMediaMuxer_delete", e); }
    }
    static int muxerTurned(int id, int degrees) { try { muxerOf(id).to.setOrientationHint(degrees); return 0; } catch (RuntimeException e) { return error("AMediaMuxer_setOrientationHint", e); } }
    static int muxerPlace(int id, float latitude, float longitude) { try { muxerOf(id).to.setLocation(latitude, longitude); return 0; } catch (RuntimeException e) { return error("AMediaMuxer_setLocation", e); } }
    static int muxerTrack(int id, byte[] format) {
        try {
            Muxer m = muxerOf(id);
            int n = m.to.addTrack(unpack(format));
            m.formats.add(format);
            return n;
        } catch (RuntimeException e) {
            return error("AMediaMuxer_addTrack", e);
        }
    }
    static int muxerTracks(int id) { try { return muxerOf(id).formats.size(); } catch (RuntimeException e) { return -1; } }
    static byte[] muxerFormat(int id, int index) { try { return muxerOf(id).formats.get(index); } catch (RuntimeException e) { return null; } }
    static int muxerStart(int id) { try { muxerOf(id).to.start(); return 0; } catch (RuntimeException e) { return error("AMediaMuxer_start", e); } }
    static int muxerStop(int id) { try { muxerOf(id).to.stop(); return 0; } catch (RuntimeException e) { return error("AMediaMuxer_stop", e); } }
    static int muxerWrite(int id, int track, ByteBuffer data, int offset, int size, long timeUs, int flags) {
        try {
            MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
            i.set(offset, size, timeUs, flags);
            muxerOf(id).to.writeSampleData(track, data, i);
            return 0;
        } catch (RuntimeException e) {
            return error("AMediaMuxer_writeSampleData", e);
        }
    }

    private static native int nRead(long source, long at, byte[] b, int offset, int size);
    private static native long nSize(long source);
}

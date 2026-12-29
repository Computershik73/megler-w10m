// Added by the overlay: a media file of any kind that is read here -- its tracks, what it says of itself, the picture it carries -- found by its
// first bytes, as Android's extractors sniff.
package megler.media;

import android.media.MediaFormat;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;

public abstract class Container implements Closeable {
    /** One piece of a track: where it is in the file, or its bytes; when it is shown; whether one can begin with it. */
    public static final class Sample {
        public long at, timeUs;
        public int size;
        public boolean sync = true;
        public byte[] data;
        /** H.264's and H.265's units are led by their lengths in the file, of so many bytes, and by start codes as they are given out. */
        public int lengths;
    }
    public abstract static class Track {
        public final MediaFormat format = new MediaFormat();
        /** The next sample as the file has them, null at the end. */
        public abstract Sample next() throws IOException;
        /** The next one is that from which to begin for a time: MediaExtractor's SEEK_TO_PREVIOUS_SYNC, NEXT_SYNC or CLOSEST_SYNC. */
        public abstract void seek(long timeUs, int mode) throws IOException;
        public final String mime() { return format.getString(MediaFormat.KEY_MIME, ""); }
        public final boolean video() { return mime().startsWith("video/"); }
        public final boolean audio() { return mime().startsWith("audio/"); }
        protected final void csd(int n, byte[] b) { format.setByteBuffer("csd-" + n, ByteBuffer.wrap(b)); }
    }

    public final Bytes in;
    public final Tags tags = new Tags();
    public final ArrayList<Track> tracks = new ArrayList<>();
    public String mime = "application/octet-stream";
    public long durationUs = -1;
    protected Container(Bytes in) { this.in = in; }
    /** Whether its tracks are taken apart here; false for one that is only read for what it says of itself. */
    public boolean playable() { return true; }
    @Override public void close() throws IOException { in.close(); }

    /** The file read as what its first bytes say it is; an IOException for one that is none of these. */
    public static Container open(Bytes in) throws IOException {
        try {
            long from = 0;
            final Tags tags = new Tags();
            /* (An ID3 tag stands before any of them.) */
            for (int i = 0; i < 4; i++) { final long end = Id3.read(in, from, tags); if (end <= from) break; from = end; }
            Container c = null;
            if (from == 0) {
                if (Mp4.is(in)) c = new Mp4(in);
                else if (in.is(0, "\u001A\u0045\u00DF\u00A3")) c = new Matroska(in);
                else if (in.is(0, "OggS")) c = new Ogg(in);
                else if (in.is(0, "RIFF") && in.is(8, "WAVE")) c = new Wave(in);
                else if (in.is(0, "#!AMR")) c = new Frames.Amr(in);
                else if (Asf.is(in)) c = new Asf(in);
                else if (Hls.is(in)) c = new Hls(in);
                else if (Ts.is(in)) c = new Ts(in);
            }
            if (c == null && in.is(from, "fLaC")) c = new Flac(in, from);
            if (c == null) c = Frames.open(in, from);
            c.tags.lack(tags);
            if (c.durationUs < 0) for (Track t : c.tracks) c.durationUs = Math.max(c.durationUs, t.format.getLong(MediaFormat.KEY_DURATION, -1));
            return c;
        } catch (RuntimeException e) {
            throw new IOException("the file is not as its kind has it", e);
        }
    }
    /** A sample's bytes, its units led by start codes: what is written into b from a place on; how many. b null: how many they are. */
    public final int read(Sample s, ByteBuffer b, int off) throws IOException {
        if (b == null) return s.size;
        final byte[] all = s.data != null ? s.data : in.take(s.at, s.size);
        final ByteBuffer to = b.duplicate();
        if (s.lengths == 0) {
            if (off + s.size > to.capacity()) throw new IllegalArgumentException("a sample of " + s.size + " bytes and room for " + (to.capacity() - off));
            to.limit(to.capacity());
            to.position(off);
            to.put(all, 0, s.size);
            return s.size;
        }
        int size = 0;
        for (int i = 0; i + s.lengths <= s.size;) {
            int n = 0;
            for (int k = 0; k < s.lengths; k++) n = n << 8 | all[i++] & 0xFF;
            if (n < 0 || n > s.size - i) break;
            if (n > 0) {
                if (off + size + 4 + n > to.capacity()) throw new IllegalArgumentException("a sample of " + s.size + " bytes and room for " + (to.capacity() - off));
                to.limit(to.capacity());
                to.position(off + size);
                to.putInt(1);
                to.put(all, i, n);
                size += 4 + n;
            }
            i += n;
        }
        return size;
    }

    // ---- samples that are all known, or become known as the file is read on
    /** A track whose samples are found one after the other and kept: a list that grows. */
    public abstract static class Growing extends Track {
        protected long[] at = new long[64], time = new long[64];
        protected int[] size = new int[64];
        private boolean[] sync; // null: all
        protected int count, now, lengths;
        /** A stream without an end: no one goes back in it, and what has been given out is forgotten, a few thousand at a time. */
        protected boolean endless;
        private long mForgotten;
        /** How many there have been so far, those forgotten too. */
        protected final long number() { return mForgotten + count; }
        /** What was found is forgotten, and the next found is this one: the file is read on from elsewhere. */
        protected final void from(long number) {
            mForgotten = number;
            count = now = 0;
        }
        /** The times of the first and the last that are known; -1 where none is. */
        protected final long firstUs() { return count > 0 ? time[0] : -1; }
        protected final long lastUs() { return count > 0 ? time[count - 1] : -1; }
        private void forget() {
            for (long[] a : new long[][] { at, time }) System.arraycopy(a, now, a, 0, count - now);
            System.arraycopy(size, now, size, 0, count - now);
            if (sync != null) System.arraycopy(sync, now, sync, 0, count - now);
            mForgotten += now;
            count -= now;
            now = 0;
        }
        protected final void add(long at, int size, long timeUs, boolean sync) {
            if (count == this.at.length) {
                final int n = count + (count >> 1);
                this.at = java.util.Arrays.copyOf(this.at, n);
                this.size = java.util.Arrays.copyOf(this.size, n);
                time = java.util.Arrays.copyOf(time, n);
                if (this.sync != null) this.sync = java.util.Arrays.copyOf(this.sync, n);
            }
            if (!sync && this.sync == null) { this.sync = new boolean[this.at.length]; java.util.Arrays.fill(this.sync, 0, count, true); }
            this.at[count] = at;
            this.size[count] = size;
            time[count] = timeUs;
            if (this.sync != null) this.sync[count] = sync;
            count++;
        }
        /** One more sample or some found and added; false at the end of the file. */
        protected abstract boolean more() throws IOException;
        protected final boolean has(int i) throws IOException { while (i >= count) if (!more()) return false; return true; }
        protected final boolean begins(int i) { return sync == null || sync[i]; }
        @Override public Sample next() throws IOException {
            if (endless && now >= 4096) forget();
            if (!has(now)) return null;
            final Sample s = new Sample();
            s.at = at[now];
            s.size = size[now];
            s.timeUs = time[now];
            s.sync = begins(now);
            s.lengths = lengths;
            now++;
            return s;
        }
        @Override public void seek(long timeUs, int mode) throws IOException {
            /* The last to begin with that is not after it, and the first that is not before it. */
            int before = -1, after = -1;
            for (int i = 0; has(i); i++) {
                if (!begins(i)) continue;
                if (time[i] <= timeUs) before = i;
                if (time[i] >= timeUs) { after = i; break; }
            }
            if (mode == 0) now = before >= 0 ? before : after >= 0 ? after : count;
            else if (mode == 1) now = after >= 0 ? after : count;
            else now = before < 0 ? (after >= 0 ? after : count) : after < 0 ? before : timeUs - time[before] <= time[after] - timeUs ? before : after;
        }
    }
}

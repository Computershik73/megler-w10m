// Added by the overlay: Matroska and WebM, read on cluster after cluster; a time gone to by the file's cues.
package megler.media;

import android.media.MediaFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.TreeMap;

final class Matroska extends Container {
    private long mScale = 1000000, mSegment, mEnd, mFirstCluster = -1;
    private double mLasts = -1;
    /* Where the cluster is in which a key picture of a track is, by its time. */
    private final ArrayList<long[]> mCues = new ArrayList<>(); // time in µs, track, place
    private long mAt;
    private boolean mKnown;

    /* An element's number and size: what follows is at the place given back; the size -1 where it is not known. */
    private int mId;
    private long mSize;
    private long head(long at) throws IOException {
        int b = in.u8(at), n = 1;
        for (int m = 0x80; n <= 4 && (b & m) == 0; m >>= 1) n++;
        if (n > 4) throw new IOException("not an element at " + at);
        int id = b;
        for (int i = 1; i < n; i++) id = id << 8 | in.u8(at + i);
        mId = id;
        at += n;
        final long[] v = number(at);
        mSize = v[0];
        return at + v[1];
    }
    /* A number of one to eight bytes, all its bits set: not known, -1. */
    private long[] number(long at) throws IOException {
        final int b = in.u8(at);
        int n = 1;
        for (int m = 0x80; n <= 8 && (b & m) == 0; m >>= 1) n++;
        if (n > 8) throw new IOException("not a size at " + at);
        long v = b & (0xFF >> n);
        boolean all = v == 0xFF >> n;
        for (int i = 1; i < n; i++) { final int c = in.u8(at + i); all &= c == 0xFF; v = v << 8 | c; }
        return new long[] { all ? -1 : v, n };
    }
    private interface Each { void element(int id, long at, long end) throws IOException; }
    private void elements(long at, long end, Each to) throws IOException {
        while (at < end) {
            final long a = head(at), e = mSize < 0 ? end : Math.min(end, a + mSize);
            /* (Sums and room left free are nobody's.) */
            if (mId != 0xBF && mId != 0xEC) to.element(mId, a, e);
            at = e;
        }
    }
    private long whole(long at, long end) throws IOException { long v = 0; for (; at < end; at++) v = v << 8 | in.u8(at); return v; }
    private double real(long at, long end) throws IOException { return end - at == 4 ? Float.intBitsToFloat(in.s32(at)) : end - at == 8 ? Double.longBitsToDouble(in.s64(at)) : 0; }
    private String words(long at, long end) throws IOException { final String s = new String(in.take(at, end - at), StandardCharsets.UTF_8); final int z = s.indexOf(0); return z >= 0 ? s.substring(0, z) : s; }

    Matroska(Bytes in) throws IOException {
        super(in);
        final String[] kind = { "matroska" };
        long at = head(0);
        elements(at, at + mSize, (id, a, e) -> { if (id == 0x4282) kind[0] = words(a, e); });
        at = at + mSizeOfHead(at);
        at = head(at);
        if (mId != 0x18538067) throw new IOException("no segment");
        mSegment = at;
        mEnd = mSize < 0 ? in.size() >= 0 ? in.size() : Long.MAX_VALUE / 2 : at + mSize;
        final long[] cues = { -1 }, said = { -1 };
        while (at < mEnd) {
            final long from = at, a;
            try { a = head(at); } catch (java.io.EOFException e) { break; }
            final int id = mId;
            final long end = mSize < 0 ? mEnd : a + mSize;
            if (id == 0x1F43B675) { mFirstCluster = from; break; }
            top(id, a, end, cues, said);
            at = end;
        }
        /* (The cues and the tags are more often than not behind the clusters.) */
        if (cues[0] >= 0 && mCues.isEmpty()) try { final long a = head(cues[0]); if (mId == 0x1C53BB6B) elements(a, a + mSize, this::cue); } catch (IOException e) {}
        if (said[0] >= 0 && said[0] > at) try { final long a = head(said[0]); if (mId == 0x1254C367) elements(a, a + mSize, this::tag); } catch (IOException e) {}
        if (mLasts > 0) durationUs = (long) (mLasts * mScale / 1000);
        boolean picture = false, sound = false;
        for (Track t : tracks) { picture |= t.video(); sound |= t.audio(); if (durationUs > 0) t.format.setLong(MediaFormat.KEY_DURATION, durationUs); }
        mime = (picture || !sound ? "video/" : "audio/") + (kind[0].equals("webm") ? "webm" : "x-matroska");
    }
    private long mSizeOfHead(long at) throws IOException { return head(0) == at ? mSize : 0; }
    private void top(int id, long at, long end, long[] cues, long[] said) throws IOException {
        if (id == 0x114D9B74) elements(at, end, (s, a, e) -> {
            if (s != 0x4DBB) return;
            final long[] v = { 0, -1 };
            elements(a, e, (x, b, f) -> { if (x == 0x53AB) v[0] = whole(b, f); else if (x == 0x53AC) v[1] = mSegment + whole(b, f); });
            if (v[0] == 0x1C53BB6B) cues[0] = v[1]; else if (v[0] == 0x1254C367) said[0] = v[1];
        });
        else if (id == 0x1549A966) elements(at, end, (x, a, e) -> {
            if (x == 0x2AD7B1) mScale = Math.max(1, whole(a, e));
            else if (x == 0x4489) mLasts = real(a, e);
            else if (x == 0x7BA9) tags.put(Tags.TITLE, words(a, e));
        });
        else if (id == 0x1654AE6B) elements(at, end, (x, a, e) -> { if (x == 0xAE) { final Line t = new Line(); elements(a, e, t); if (t.ready()) tracks.add(t); } });
        else if (id == 0x1C53BB6B) elements(at, end, this::cue);
        else if (id == 0x1254C367) elements(at, end, this::tag);
        else if (id == 0x1941A469) elements(at, end, (x, a, e) -> {
            if (x != 0x61A7) return;
            final String[] type = { "" };
            final long[] data = { 0, 0 };
            elements(a, e, (y, b, f) -> { if (y == 0x4660) type[0] = words(b, f); else if (y == 0x465C) { data[0] = b; data[1] = f; } });
            if (!in.words && type[0].startsWith("image/") && data[1] - data[0] < 16 << 20) tags.picture(in.take(data[0], data[1] - data[0]), 3);
        });
    }
    private void cue(int id, long at, long end) throws IOException {
        if (id != 0xBB) return;
        final long[] time = { 0 };
        elements(at, end, (x, a, e) -> {
            if (x == 0xB3) time[0] = whole(a, e) * mScale / 1000;
            else if (x == 0xB7) { final long[] v = { 0, -1 }; elements(a, e, (y, b, f) -> { if (y == 0xF7) v[0] = whole(b, f); else if (y == 0xF1) v[1] = whole(b, f); }); if (v[1] >= 0) mCues.add(new long[] { time[0], v[0], mSegment + v[1] }); }
        });
    }
    private void tag(int id, long at, long end) throws IOException {
        if (id != 0x7373) return;
        final int[] level = { 50 };
        elements(at, end, (x, a, e) -> {
            if (x == 0x63C0) elements(a, e, (y, b, f) -> { if (y == 0x68CA) level[0] = (int) whole(b, f); });
            else if (x == 0x67C8) {
                final String[] s = { "", null };
                elements(a, e, (y, b, f) -> { if (y == 0x45A3) s[0] = words(b, f); else if (y == 0x4487) s[1] = words(b, f); });
                if (s[1] == null) return;
                switch (s[0].toUpperCase(java.util.Locale.ROOT)) {
                case "TITLE": tags.put(level[0] >= 50 && level[0] < 60 && !tracks.isEmpty() && tracks.get(0).audio() ? Tags.ALBUM : Tags.TITLE, s[1]); break;
                case "PART_NUMBER": tags.put(Tags.CD_TRACK, s[1]); break;
                case "DATE_RELEASED": case "DATE_RECORDED": tags.comment("DATE=" + s[1]); break;
                default: tags.comment(s[0] + "=" + s[1]);
                }
            }
        });
    }

    private final class Line extends Track implements Each {
        private int mNumber, mLengths, mWidth, mHeight, mChannels = 1, mBits;
        private Pcm mPcm;
        private long mEach;
        private double mRate = 8000;
        private String mCodec = "";
        private byte[] mPrivate, mStripped;
        private long mCluster = -1, mClusterEnd, mBlock, mClusterTime;
        private final java.util.ArrayDeque<Sample> mReady = new java.util.ArrayDeque<>();

        @Override public void element(int id, long at, long end) throws IOException {
            switch (id) {
            case 0xD7: mNumber = (int) whole(at, end); break;
            case 0x86: mCodec = words(at, end); break;
            case 0x63A2: mPrivate = in.take(at, end - at); break;
            case 0x23E383: mEach = whole(at, end); break;
            case 0x22B59C: format.setString(MediaFormat.KEY_LANGUAGE, words(at, end)); break;
            case 0xE0: case 0xE1: case 0x55B0: case 0x6D80: case 0x6240: case 0x5034: elements(at, end, this); break;
            case 0xB0: mWidth = (int) whole(at, end); break;
            case 0xBA: mHeight = (int) whole(at, end); break;
            case 0xB5: mRate = real(at, end); break;
            case 0x78B5: mRate = real(at, end); break;
            case 0x9F: mChannels = (int) whole(at, end); break;
            case 0x6264: mBits = (int) whole(at, end); break;
            case 0x55BB: mColours[0] = (int) whole(at, end); break;
            case 0x55BA: mColours[1] = (int) whole(at, end); break;
            case 0x55B9: mColours[2] = (int) whole(at, end); break;
            case 0x4254: mPacked = (int) whole(at, end); break;
            case 0x4255: mStripped = in.take(at, end - at); break;
            }
        }
        private final int[] mColours = new int[3];
        private int mPacked;
        boolean ready() throws IOException {
            if (mPacked != 3) { if (mStripped != null) mPacked = 0; mStripped = null; }
            final String m;
            switch (mCodec) {
            case "V_MPEG4/ISO/AVC": m = "video/avc"; break;
            case "V_MPEGH/ISO/HEVC": m = "video/hevc"; break;
            case "V_VP8": m = "video/x-vnd.on2.vp8"; break;
            case "V_VP9": m = "video/x-vnd.on2.vp9"; break;
            case "V_AV1": m = "video/av01"; break;
            case "V_MPEG4/ISO/ASP": case "V_MPEG4/ISO/SP": case "V_MPEG4/ISO/AP": m = "video/mp4v-es"; break;
            case "V_MPEG2": m = "video/mpeg2"; break;
            case "A_MPEG/L3": m = "audio/mpeg"; break;
            case "A_VORBIS": m = "audio/vorbis"; break;
            case "A_OPUS": m = "audio/opus"; break;
            case "A_FLAC": m = "audio/flac"; break;
            case "A_AC3": m = "audio/ac3"; break;
            case "A_EAC3": m = "audio/eac3"; break;
            case "A_DTS": m = "audio/vnd.dts"; break;
            case "A_PCM/INT/LIT": case "A_PCM/INT/BIG": case "A_PCM/FLOAT/IEEE": m = "audio/raw"; break;
            case "S_TEXT/UTF8": m = "application/x-subrip"; break;
            default: m = mCodec.startsWith("A_AAC") ? "audio/mp4a-latm" : null;
            }
            if (m == null) return false;
            format.setString(MediaFormat.KEY_MIME, m);
            format.setInteger("track-id", mNumber);
            if (m.startsWith("video/")) {
                format.setInteger(MediaFormat.KEY_WIDTH, mWidth);
                format.setInteger(MediaFormat.KEY_HEIGHT, mHeight);
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(65536, mWidth * mHeight * 3 / 4));
                if (mEach > 0) format.setInteger(MediaFormat.KEY_FRAME_RATE, (int) ((1000000000L + mEach / 2) / mEach));
                Units.colours(format, mColours[0], mColours[1], mColours[2] == 2 ? 1 : 0);
                if (mPrivate != null && mPrivate.length > 6) { if (m.equals("video/avc")) mLengths = Units.avc(mPrivate, this); else if (m.equals("video/hevc")) mLengths = Units.hevc(mPrivate, this); else csd(0, mPrivate); }
            } else if (m.startsWith("audio/")) {
                format.setInteger(MediaFormat.KEY_SAMPLE_RATE, (int) mRate);
                format.setInteger(MediaFormat.KEY_CHANNEL_COUNT, mChannels);
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536);
                if (m.equals("audio/raw")) { mPcm = new Pcm(mBits, mCodec.endsWith("IEEE"), mCodec.endsWith("BIG")); if (!mPcm.known()) return false; mPcm.said(format); }
                if (m.equals("audio/mp4a-latm")) {
                    if (mPrivate == null) { int i = 0; while (i < 12 && Units.rate(i) != (int) mRate) i++; mPrivate = Units.aac(2, i, mChannels); }
                    csd(0, mPrivate);
                    Units.aac(mPrivate, format);
                } else if (m.equals("audio/opus") && mPrivate != null && mPrivate.length >= 19) Units.opus(mPrivate, this);
                else if (m.equals("audio/vorbis") && mPrivate != null && mPrivate.length > 3 && mPrivate[0] == 2) {
                    /* (Three packets, the first two's lengths before them.) */
                    int at = 1, a = 0, b = 0;
                    while (mPrivate[at] == (byte) 0xFF) { a += 255; at++; }
                    a += mPrivate[at++] & 0xFF;
                    while (mPrivate[at] == (byte) 0xFF) { b += 255; at++; }
                    b += mPrivate[at++] & 0xFF;
                    csd(0, java.util.Arrays.copyOfRange(mPrivate, at, at + a));
                    csd(1, java.util.Arrays.copyOfRange(mPrivate, at + a + b, mPrivate.length));
                } else if (mPrivate != null) csd(0, mPrivate);
            }
            return true;
        }

        /* The next block of this track. */
        @Override public Sample next() throws IOException {
            while (mReady.isEmpty()) {
                if (mCluster < 0 || mBlock >= mClusterEnd) { if (!cluster()) return null; continue; }
                final long a;
                try { a = head(mBlock); } catch (java.io.EOFException e) { mCluster = mBlock = mClusterEnd = mEnd; return null; }
                final int id = mId;
                /* (A cluster of no known size ends where the next one, or anything of the segment's, begins.) */
                if (id == 0x1F43B675 || id == 0x1C53BB6B || id == 0x1254C367 || id == 0x1654AE6B || id == 0x1549A966 || id == 0x114D9B74) { mClusterEnd = mBlock; continue; }
                final long end = mSize < 0 ? mClusterEnd : a + mSize;
                mBlock = end;
                if (id == 0xE7) mClusterTime = whole(a, end);
                else if (id == 0xA3) block(a, end, (in.u8(a + (int) number(a)[1] + 2) & 0x80) != 0);
                else if (id == 0xA0) {
                    final long[] b = { -1, -1 };
                    final boolean[] refers = { false };
                    elements(a, end, (x, c, f) -> { if (x == 0xA1) { b[0] = c; b[1] = f; } else if (x == 0xFB) refers[0] = true; });
                    if (b[0] >= 0) block(b[0], b[1], !refers[0]);
                }
            }
            return mReady.poll();
        }
        private boolean cluster() throws IOException {
            long at = mCluster < 0 ? mFirstCluster : mClusterEnd;
            while (at >= 0 && at < mEnd) {
                final long a;
                try { a = head(at); } catch (java.io.EOFException e) { break; }
                final long end = mSize < 0 ? mEnd : a + mSize;
                if (mId == 0x1F43B675) { mCluster = at; mBlock = a; mClusterEnd = end; return true; }
                at = end;
            }
            mCluster = mBlock = mClusterEnd = mEnd;
            return false;
        }
        private void block(long at, long end, boolean key) throws IOException {
            final long[] n = number(at);
            if (n[0] != mNumber) return;
            at += n[1];
            final int off = (short) in.u16(at), how = in.u8(at + 2) >> 1 & 3;
            at += 3;
            final long time = (mClusterTime + off) * mScale / 1000;
            if (how == 0) { sample(at, end - at, time, key); return; }
            final int count = in.u8(at++) + 1;
            final long[] sizes = new long[count];
            long rest = 0;
            if (how == 1) for (int i = 0; i < count - 1; i++) { int b; do { b = in.u8(at++); sizes[i] += b; } while (b == 255); rest += sizes[i]; }
            else if (how == 3) for (int i = 0; i < count - 1; i++) {
                final long[] v = number(at);
                at += v[1];
                sizes[i] = i == 0 ? v[0] : sizes[i - 1] + v[0] - ((1L << 7 * v[1] - 1) - 1);
                rest += sizes[i];
            }
            if (how == 2) java.util.Arrays.fill(sizes, (end - at) / count); else sizes[count - 1] = end - at - rest;
            for (int i = 0; i < count; i++) { sample(at, sizes[i], time + i * mEach / 1000, key); at += sizes[i]; }
        }
        private void sample(long at, long size, long time, boolean key) throws IOException {
            final Sample s = new Sample();
            s.at = at;
            s.size = (int) size;
            s.timeUs = time;
            s.sync = key || audio();
            s.lengths = mLengths;
            /* (What all of its samples begin with is written once.) */
            if (mStripped != null) { s.data = java.util.Arrays.copyOf(mStripped, mStripped.length + s.size); System.arraycopy(in.take(at, size), 0, s.data, mStripped.length, s.size); s.size = s.data.length; }
            if (mPcm != null) { s.data = mPcm.made(in.take(at, size)); s.size = s.data.length; }
            mReady.add(s);
        }
        @Override public void seek(long timeUs, int mode) throws IOException {
            /* From the last cue of this track before it -- or of any -- on, and then block by block. */
            long from = -1, best = Long.MIN_VALUE;
            for (int pass = 0; pass < 2 && from < 0; pass++) for (long[] c : mCues) if ((pass == 1 || c[1] == mNumber) && c[0] <= timeUs && c[0] > best) { best = c[0]; from = c[2]; }
            final long start = from >= 0 ? from : mFirstCluster;
            place(start);
            Sample before = null, after = null;
            for (Sample s; (s = next()) != null;) {
                if (!s.sync) continue;
                if (s.timeUs <= timeUs) before = s;
                if (s.timeUs >= timeUs) { after = s; break; }
                if (s.timeUs > timeUs) break;
            }
            Sample to = mode == 0 ? before != null ? before : after : mode == 1 ? after : before == null ? after : after == null ? before : timeUs - before.timeUs <= after.timeUs - timeUs ? before : after;
            place(start);
            if (to == null) { mCluster = mBlock = mClusterEnd = mEnd; mReady.clear(); return; }
            for (Sample s; (s = next()) != null;) if (s.at == to.at) { mReady.addFirst(s); return; }
        }
        private void place(long cluster) { mReady.clear(); mCluster = 0; mClusterEnd = cluster; mBlock = cluster; }
    }
}

// Added by the overlay: MP4 and its kin (QuickTime's, 3GP, M4A; whole or in fragments), as Android's MPEG4Extractor gives them: H.264's and H.265's units led by start
// codes with the parameter sets as csd-0 and csd-1, AAC with its configuration, the turn of the picture, the edit list's shift, iTunes' and 3GPP's tags.
package megler.media;

import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

final class Mp4 extends Container {
    private long mMovieScale = 1000;
    private boolean mFragments, mTold;
    private long mFirstFragment = -1;
    private final ArrayList<Moov> mAll = new ArrayList<>();

    static boolean is(Bytes in) throws IOException {
        if (in.size() >= 0 && in.size() < 16) return false;
        final String t = in.text(4, 4);
        return t.equals("ftyp") || t.equals("moov") || t.equals("mdat") && in.u32(0) != 0 || t.equals("free") || t.equals("skip") || t.equals("wide") || t.equals("pnot") || t.equals("styp") || t.equals("moof");
    }
    private static int id(String s) { return s.charAt(0) << 24 | s.charAt(1) << 16 | s.charAt(2) << 8 | s.charAt(3); }
    /** What is in a box, one after the other. */
    private interface Each { void box(int type, long at, long end) throws IOException; }
    private void boxes(long at, long end, Each to) throws IOException {
        while (at + 8 <= end) {
            long size = in.u32(at), head = 8;
            final int type = in.s32(at + 4);
            if (size == 1) { size = in.s64(at + 8); head = 16; } else if (size == 0) size = end - at;
            if (size < head) return;
            to.box(type, at + head, Math.min(end, at + size));
            at += size;
        }
    }

    Mp4(Bytes in) throws IOException {
        super(in);
        final long all = in.size() >= 0 ? in.size() : Long.MAX_VALUE / 2;
        String brand = "";
        long at = 0;
        boolean moov = false;
        while (at + 8 <= all) {
            long size, head = 8;
            final int type;
            try {
                size = in.u32(at);
                type = in.s32(at + 4);
                if (size == 1) { size = in.s64(at + 8); head = 16; }
            } catch (java.io.EOFException e) { break; }
            if (size == 0) size = all - at;
            if (size < head) break;
            if (type == id("ftyp")) brand = in.text(at + head, 4);
            else if (type == id("moov") && !moov) { moov = true; moov(at + head, Math.min(all, at + size)); if (!mFragments) break; }
            else if (type == id("moof")) { if (mFirstFragment < 0) mFirstFragment = at; if (moov) break; }
            at += size;
        }
        if (!moov) throw new IOException("no moov box");
        for (Moov t : mAll) if (t.ready()) tracks.add(t);
        boolean picture = false, sound = false;
        for (Track t : tracks) { picture |= t.video(); sound |= t.audio(); }
        mime = picture ? brand.startsWith("qt") ? "video/quicktime" : brand.startsWith("3g") ? "video/3gpp" : "video/mp4" : sound ? brand.startsWith("3g") ? "audio/3gpp" : "audio/mp4" : "application/mp4";
        if (durationUs <= 0) durationUs = -1;
        /* (A film in fragments whose whole length is not said: as long as they are.) */
        if (mFragments && (durationUs < 0 || !mTold && !in.far())) {
            for (Track t : tracks) { final Moov m = (Moov) t; m.has(Integer.MAX_VALUE); if (m.count > 0) { final long end = m.end(); m.format.setLong(MediaFormat.KEY_DURATION, end); durationUs = Math.max(durationUs, end); } }
        }
    }
    private void moov(long from, long end) throws IOException {
        boxes(from, end, (type, at, to) -> {
            if (type == id("mvhd")) {
                final int v = in.u8(at);
                mMovieScale = Math.max(1, in.u32(at + (v == 1 ? 20 : 12)));
                final long length = v == 1 ? in.s64(at + 24) : in.u32(at + 16), made = v == 1 ? in.s64(at + 4) : in.u32(at + 4);
                if (length > 0 && length != 0xFFFFFFFFL) durationUs = us(length, mMovieScale);
                if (made > 0) tags.put(Tags.DATE, date(made));
            } else if (type == id("trak")) { final Moov t = new Moov(); boxes(at, to, t); mAll.add(t); }
            else if (type == id("mvex")) {
                mFragments = true;
                boxes(at, to, (t, a, e) -> {
                    if (t == id("mehd")) { final long length = in.u8(a) == 1 ? in.s64(a + 4) : in.u32(a + 4); if (length > 0) { durationUs = Math.max(durationUs, us(length, mMovieScale)); mTold = true; } }
                    else if (t == id("trex")) for (Moov m : mAll) if (m.id == in.s32(a + 4)) { m.given[0] = in.s32(a + 8); m.given[1] = in.s32(a + 12); m.given[2] = in.s32(a + 16); m.given[3] = in.s32(a + 20); }
                });
            } else if (type == id("udta")) boxes(at, to, this::said);
            else if (type == id("meta")) meta(at, to);
        });
    }
    static long us(long n, long scale) { return scale == 1000000 ? n : n / scale * 1000000 + n % scale * 1000000 / scale; }
    /* Seconds since 1904, as Android writes the time a film was made. */
    private static String date(long since1904) {
        final java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss.SSS'Z'", java.util.Locale.ROOT);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date((since1904 - 2082844800L) * 1000));
    }

    // ---- what it says of itself
    private void said(int type, long at, long end) throws IOException {
        if (type == id("meta")) { meta(at, end); return; }
        if (type == id("\u00A9xyz")) { final int n = in.u16(at); final String s = in.text(at + 4, (int) Math.min(n, end - at - 4)); tags.put(Tags.LOCATION, s.endsWith("/") ? s : s + "/"); return; }
        if (type >>> 24 == 0xA9) { tags.put(named(type), new String(in.take(at + 4, Math.min(in.u16(at), end - at - 4)), StandardCharsets.UTF_8)); return; }
        /* (3GPP's: a version, a language, the text; and the year.) */
        final int key = type == id("titl") ? Tags.TITLE : type == id("perf") ? Tags.ARTIST : type == id("auth") ? Tags.AUTHOR : type == id("albm") ? Tags.ALBUM : type == id("gnre") ? Tags.GENRE : -1;
        if (key >= 0 && end - at > 6) {
            final boolean wide = in.u16(at + 6) == 0xFEFF;
            tags.put(key, new String(in.take(at + 6, end - at - 6), wide ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8));
        } else if (type == id("yrrc") && end - at >= 6) tags.put(Tags.YEAR, String.valueOf(in.u16(at + 4)));
    }
    private void meta(long at, long end) throws IOException {
        /* (A full box in MP4, a plain one in QuickTime's.) */
        final long from = in.is(at + 4, "hdlr") ? at : at + 4;
        boxes(from, end, (type, a, e) -> { if (type == id("ilst")) boxes(a, e, (name, b, f) -> boxes(b, f, (t, c, g) -> { if (t == id("data") && g - c > 8) item(name, in.s32(c) & 0xFFFFFF, c + 8, g); })); });
    }
    private static int named(int type) {
        switch (type & 0xFFFFFF) {
        case 'n' << 16 | 'a' << 8 | 'm': return Tags.TITLE;
        case 'A' << 16 | 'R' << 8 | 'T': return Tags.ARTIST;
        case 'a' << 16 | 'l' << 8 | 'b': return Tags.ALBUM;
        case 'd' << 16 | 'a' << 8 | 'y': return Tags.YEAR;
        case 'g' << 16 | 'e' << 8 | 'n': return Tags.GENRE;
        case 'w' << 16 | 'r' << 8 | 't': return Tags.COMPOSER;
        default: return 1000;
        }
    }
    private void item(int name, int kind, long at, long end) throws IOException {
        if (name == id("covr")) { if (!in.words) tags.picture(in.take(at, end - at), 3); return; }
        if (name >>> 24 == 0xA9) { if (named(name) < 1000) tags.put(named(name), new String(in.take(at, end - at), StandardCharsets.UTF_8)); return; }
        if (name == id("aART")) tags.put(Tags.ALBUM_ARTIST, new String(in.take(at, end - at), StandardCharsets.UTF_8));
        else if (name == id("gnre") && end - at >= 2) tags.put(Tags.GENRE, Tags.genre(in.u16(at) - 1));
        else if ((name == id("trkn") || name == id("disk")) && end - at >= 6) tags.put(name == id("trkn") ? Tags.CD_TRACK : Tags.DISC, in.u16(at + 4) > 0 ? in.u16(at + 2) + "/" + in.u16(at + 4) : String.valueOf(in.u16(at + 2)));
        else if (name == id("cpil")) tags.put(Tags.COMPILATION, String.valueOf(in.u8(at)));
    }

    // ---- a track
    private final class Moov extends Growing implements Each {
        int id;
        final int[] given = new int[4]; // a fragment's defaults: the description, the time, the size, the flags
        private long mScale = 1, mShift, mEmpty, mCuts, mLength, mNextTime, mNextFragment = -1;
        private long mStts, mCtts, mStss, mStsc, mStsz, mStz2, mStco, mCo64;
        private int mKind, mRotation, mFrame;
        private boolean mTabled, mEdited;
        private Pcm mPcm;

        @Override public void box(int type, long at, long end) throws IOException {
            switch (type) {
            case 't' << 24 | 'k' << 16 | 'h' << 8 | 'd': {
                final int v = in.u8(at);
                id = in.s32(at + (v == 1 ? 20 : 12));
                final long m = at + (v == 1 ? 52 : 40);
                final int a = in.s32(m), b = in.s32(m + 4), c = in.s32(m + 12), d = in.s32(m + 16), one = 0x10000;
                mRotation = a == 0 && b == one && c == -one && d == 0 ? 90 : a == -one && b == 0 && c == 0 && d == -one ? 180 : a == 0 && b == -one && c == one && d == 0 ? 270 : 0;
                break;
            }
            case 'e' << 24 | 'd' << 16 | 't' << 8 | 's': case 'm' << 24 | 'd' << 16 | 'i' << 8 | 'a': case 'm' << 24 | 'i' << 16 | 'n' << 8 | 'f': case 's' << 24 | 't' << 16 | 'b' << 8 | 'l': boxes(at, end, this); break;
            case 'e' << 24 | 'l' << 16 | 's' << 8 | 't': {
                final int v = in.u8(at), n = in.s32(at + 4), size = v == 1 ? 20 : 12;
                long e = at + 8;
                for (int i = 0; i < Math.min(n, 2) && e + size <= end; i++, e += size) {
                    final long lasts = v == 1 ? in.s64(e) : in.u32(e), from = v == 1 ? in.s64(e + 8) : in.s32(e + 4);
                    if (from == -1) mEmpty = us(lasts, mMovieScale);
                    else { mShift = from; mCuts = mEmpty == 0 ? us(lasts, mMovieScale) : 0; mEdited = true; break; }
                }
                break;
            }
            case 'm' << 24 | 'd' << 16 | 'h' << 8 | 'd': {
                final int v = in.u8(at);
                mScale = Math.max(1, in.u32(at + (v == 1 ? 20 : 12)));
                final long n = v == 1 ? in.s64(at + 24) : in.u32(at + 16);
                mLength = n > 0 && n != 0xFFFFFFFFL ? us(n, mScale) : 0;
                final int l = in.u16(at + (v == 1 ? 32 : 20));
                if (l != 0 && l < 0x7FFF) format.setString(MediaFormat.KEY_LANGUAGE, "" + (char) (0x60 + (l >> 10 & 31)) + (char) (0x60 + (l >> 5 & 31)) + (char) (0x60 + (l & 31)));
                break;
            }
            case 'h' << 24 | 'd' << 16 | 'l' << 8 | 'r': if (mKind == 0) mKind = in.s32(at + 8); break;
            case 's' << 24 | 't' << 16 | 's' << 8 | 'd': if (in.s32(at + 4) > 0) boxes(at + 8, end, this::entry); break;
            case 's' << 24 | 't' << 16 | 't' << 8 | 's': mStts = at; break;
            case 'c' << 24 | 't' << 16 | 't' << 8 | 's': mCtts = at; break;
            case 's' << 24 | 't' << 16 | 's' << 8 | 's': mStss = at; break;
            case 's' << 24 | 't' << 16 | 's' << 8 | 'c': mStsc = at; break;
            case 's' << 24 | 't' << 16 | 's' << 8 | 'z': mStsz = at; break;
            case 's' << 24 | 't' << 16 | 'z' << 8 | '2': mStz2 = at; break;
            case 's' << 24 | 't' << 16 | 'c' << 8 | 'o': mStco = at; break;
            case 'c' << 24 | 'o' << 16 | '6' << 8 | '4': mCo64 = at; break;
            }
        }
        /** Whether it is one an app can use: said in full then. */
        boolean ready() throws IOException {
            if (!format.containsKey(MediaFormat.KEY_MIME)) return false;
            format.setInteger("track-id", id);
            if (mLength > 0) format.setLong(MediaFormat.KEY_DURATION, mLength);
            else if (durationUs > 0) format.setLong(MediaFormat.KEY_DURATION, durationUs);
            if (video() && mRotation != 0) format.setInteger(MediaFormat.KEY_ROTATION, mRotation);
            /* (What the encoder put before the sound and behind it: the decoder leaves it out.) */
            final int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0);
            if (audio() && mEdited && mEmpty == 0 && rate > 0 && mFrame == 0) {
                final long front = mShift * rate / mScale, behind = mCuts > 0 && mLength > 0 ? (mLength - us(mShift, mScale) - mCuts) * rate / 1000000 : 0;
                if (front >= 0 && front < 1 << 20) { format.setInteger("encoder-delay", (int) front); format.setInteger("encoder-padding", behind > 0 && behind < 1 << 20 ? (int) behind : 0); }
            }
            final long sizes = mStsz != 0 ? mStsz : mStz2;
            final long n = sizes != 0 ? in.u32(sizes + 8) : 0;
            if (mFrame > 0) format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, mPcm != null ? mPcm.size(mFrame * PIECE) : mFrame * PIECE);
            else if (n > 0 && n < 4 << 20) {
                int most = mStsz != 0 ? in.s32(mStsz + 4) : 0;
                if (most == 0) for (int i = 0; i < n; i++) most = Math.max(most, size(i));
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, most + 20);
                if (video() && mLength > 0) { final int each = (int) ((n * 1000000 + mLength / 2) / mLength); if (each > 0) format.setInteger(MediaFormat.KEY_FRAME_RATE, each); }
                format.setLong("megler-frames", n);
            } else if (video()) format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(65536, format.getInteger(MediaFormat.KEY_WIDTH, 0) * format.getInteger(MediaFormat.KEY_HEIGHT, 0) * 3 / 4));
            return true;
        }
        private int size(int i) throws IOException {
            if (mStsz != 0) { final int all = in.s32(mStsz + 4); return all != 0 ? all : in.s32(mStsz + 12 + 4L * i); }
            final int bits = in.u8(mStz2 + 7);
            return bits == 16 ? in.u16(mStz2 + 12 + 2L * i) : bits == 8 ? in.u8(mStz2 + 12 + i) : in.u8(mStz2 + 12 + i / 2) >> (i % 2 == 0 ? 4 : 0) & 15;
        }
        long end() { long last = 0; for (int i = Math.max(0, count - 32); i < count; i++) last = Math.max(last, time[i]); return Math.max(last, us(mNextTime, mScale)); }

        /* The tables of the whole film made into its samples; then a fragment's at a time. */
        @Override protected boolean more() throws IOException {
            if (!mTabled) { mTabled = true; table(); if (count > 0) return true; }
            if (!mFragments) return false;
            if (mNextFragment < 0) mNextFragment = mFirstFragment;
            if (mNextFragment < 0) return false;
            final int was = count;
            final long all = in.size() >= 0 ? in.size() : Long.MAX_VALUE / 2;
            while (count == was && mNextFragment + 8 <= all) {
                final long at = mNextFragment;
                long size, head = 8;
                final int type;
                try {
                    size = in.u32(at);
                    type = in.s32(at + 4);
                    if (size == 1) { size = in.s64(at + 8); head = 16; }
                } catch (java.io.EOFException e) { return false; }
                if (size == 0) size = all - at;
                if (size < head) return false;
                mNextFragment = at + size;
                if (type == Mp4.id("moof")) boxes(at + head, at + size, (t, a, e) -> { if (t == Mp4.id("traf")) traf(at, a, e); });
            }
            return count > was;
        }
        private void table() throws IOException {
            final long sizes = mStsz != 0 ? mStsz : mStz2, chunks = mStco != 0 ? mStco : mCo64;
            if (sizes == 0 || chunks == 0 || mStsc == 0 || mStts == 0) return;
            final int n = in.s32(sizes + 8), nChunks = in.s32(chunks + 4), nRuns = in.s32(mStsc + 4), nTimes = in.s32(mStts + 4), nShifts = mCtts != 0 ? in.s32(mCtts + 4) : 0, nSyncs = mStss != 0 ? in.s32(mStss + 4) : 0;
            if (n <= 0) return;
            if (mFrame > 0) { chunks(n, nChunks, nRuns, nTimes > 0 ? in.s32(mStts + 12) : 1); return; }
            if (video()) mShift = Math.min(mShift, nShifts > 0 ? in.s32(mCtts + 12) : 0);
            at = new long[n];
            size = new int[n];
            time = new long[n];
            int i = 0, timeRun = 0, timeLeft = nTimes > 0 ? in.s32(mStts + 8) : 0, step = nTimes > 0 ? in.s32(mStts + 12) : 0, shiftRun = 0, shiftLeft = nShifts > 0 ? in.s32(mCtts + 8) : 0, shift = nShifts > 0 ? in.s32(mCtts + 12) : 0, sync = 0;
            int nextSync = nSyncs > 0 ? in.s32(mStss + 8) - 1 : -1;
            long t = 0;
            for (int run = 0; run < nRuns && i < n; run++) {
                final int first = in.s32(mStsc + 8 + 12L * run), each = in.s32(mStsc + 12 + 12L * run), last = run + 1 < nRuns ? in.s32(mStsc + 8 + 12L * (run + 1)) - 1 : nChunks;
                for (int c = first; c <= last && i < n; c++) {
                    long place = mStco != 0 ? in.u32(mStco + 8 + 4L * (c - 1)) : in.s64(mCo64 + 8 + 8L * (c - 1));
                    for (int k = 0; k < each && i < n; k++, i++) {
                        while (timeLeft == 0 && ++timeRun < nTimes) { timeLeft = in.s32(mStts + 8 + 8L * timeRun); step = in.s32(mStts + 12 + 8L * timeRun); }
                        while (nShifts > 0 && shiftLeft == 0 && ++shiftRun < nShifts) { shiftLeft = in.s32(mCtts + 8 + 8L * shiftRun); shift = in.s32(mCtts + 12 + 8L * shiftRun); }
                        final int s = size(i);
                        final boolean begins = mStss == 0 || i == nextSync;
                        if (begins && mStss != 0) nextSync = ++sync < nSyncs ? in.s32(mStss + 8 + 4L * sync) - 1 : -1;
                        add(place, s, shown(t + shift), begins);
                        place += s;
                        t += step;
                        if (timeLeft > 0) timeLeft--;
                        if (shiftLeft > 0) shiftLeft--;
                    }
                }
            }
            mNextTime = t;
        }
        /* Plain sound lies in the chunks value after value: given out by many at a time. */
        private static final int PIECE = 8192;
        private void chunks(int n, int nChunks, int nRuns, int step) throws IOException {
            long i = 0;
            for (int run = 0; run < nRuns && i < n; run++) {
                final int first = in.s32(mStsc + 8 + 12L * run), each = in.s32(mStsc + 12 + 12L * run), last = run + 1 < nRuns ? in.s32(mStsc + 8 + 12L * (run + 1)) - 1 : nChunks;
                for (int c = first; c <= last && i < n; c++) {
                    long place = mStco != 0 ? in.u32(mStco + 8 + 4L * (c - 1)) : in.s64(mCo64 + 8 + 8L * (c - 1));
                    for (long left = Math.min(each, n - i); left > 0;) { final int k = (int) Math.min(left, PIECE); add(place, k * mFrame, shown(i * step), true); place += (long) k * mFrame; i += k; left -= k; }
                }
            }
            mNextTime = i * step;
        }
        @Override public Sample next() throws IOException {
            final Sample s = super.next();
            if (s != null && mPcm != null) { s.data = mPcm.made(in.take(s.at, s.size)); s.size = s.data.length; }
            return s;
        }
        private long shown(long t) { t -= mShift; return mEmpty + (t >= 0 ? us(t, mScale) : -us(-t, mScale)); }
        private void traf(long moof, long from, long end) throws IOException {
            final int[] now = given.clone();
            final long[] base = { moof, -1 };
            final boolean[] mine = { false };
            boxes(from, end, (type, a, e) -> {
                if (type == Mp4.id("tfhd")) {
                    mine[0] = in.s32(a + 4) == id;
                    final int flags = in.u24(a + 1);
                    long p = a + 8;
                    if ((flags & 1) != 0) { base[0] = in.s64(p); p += 8; }
                    if ((flags & 2) != 0) p += 4;
                    if ((flags & 8) != 0) { now[1] = in.s32(p); p += 4; }
                    if ((flags & 16) != 0) { now[2] = in.s32(p); p += 4; }
                    if ((flags & 32) != 0) now[3] = in.s32(p);
                } else if (!mine[0]) return;
                else if (type == Mp4.id("tfdt")) mNextTime = in.u8(a) == 1 ? in.s64(a + 4) : in.u32(a + 4);
                else if (type == Mp4.id("trun")) {
                    final int flags = in.u24(a + 1), n = in.s32(a + 4);
                    long p = a + 8, place = base[1] >= 0 ? base[1] : base[0];
                    if ((flags & 1) != 0) { place = base[0] + in.s32(p); p += 4; }
                    int first = now[3];
                    if ((flags & 4) != 0) { first = in.s32(p); p += 4; }
                    for (int i = 0; i < n; i++) {
                        int lasts = now[1], s = now[2], f = i == 0 && (flags & 4) != 0 ? first : now[3], shift = 0;
                        if ((flags & 0x100) != 0) { lasts = in.s32(p); p += 4; }
                        if ((flags & 0x200) != 0) { s = in.s32(p); p += 4; }
                        if ((flags & 0x400) != 0) { f = in.s32(p); p += 4; }
                        if ((flags & 0x800) != 0) { shift = in.s32(p); p += 4; }
                        if (count == 0 && video()) mShift = Math.min(mShift, shift);
                        add(place, s, shown(mNextTime + shift), (f & 0x10000) == 0);
                        place += s;
                        mNextTime += lasts & 0xFFFFFFFFL;
                    }
                    base[1] = place;
                }
            });
        }

        // ---- what it is made of
        private void entry(int type, long at, long end) throws IOException {
            if (format.containsKey(MediaFormat.KEY_MIME)) return;
            if (type == Mp4.id("encv") || type == Mp4.id("enca")) {
                final int[] real = { type };
                boxes(at + (type == Mp4.id("encv") ? 78 : 28), end, (t, a, e) -> { if (t == Mp4.id("sinf")) boxes(a, e, (u, b, f) -> { if (u == Mp4.id("frma")) real[0] = in.s32(b); }); });
                type = real[0];
            }
            final String v = picture(type);
            if (mKind == Mp4.id("vide") || v != null) {
                if (v == null) return;
                format.setString(MediaFormat.KEY_MIME, v);
                format.setInteger(MediaFormat.KEY_WIDTH, in.u16(at + 24));
                format.setInteger(MediaFormat.KEY_HEIGHT, in.u16(at + 26));
                boxes(at + 78, end, this::part);
                return;
            }
            final String s = sound(type);
            if (mKind == Mp4.id("soun") && s != null) {
                final int version = in.u16(at + 8);
                int channels = in.u16(at + 16), rate = in.u16(at + 24);
                final int bits = in.u16(at + 18);
                long inside = at + 28 + (version == 1 ? 16 : version == 2 ? 36 : 0);
                if (version == 2) { rate = (int) Double.longBitsToDouble(in.s64(at + 32)); channels = in.s32(at + 40); }
                format.setString(MediaFormat.KEY_MIME, s);
                if (type == Mp4.id("samr")) { rate = 8000; channels = 1; } else if (type == Mp4.id("sawb")) { rate = 16000; channels = 1; }
                format.setInteger(MediaFormat.KEY_CHANNEL_COUNT, channels);
                format.setInteger(MediaFormat.KEY_SAMPLE_RATE, rate);
                if (s.equals("audio/raw")) {
                    /* (Its values the highest byte first unless said otherwise.) */
                    boolean high = type != Mp4.id("sowt"), point = type == Mp4.id("fl32") || type == Mp4.id("fl64") || type == Mp4.id("fpcm");
                    int of = type == Mp4.id("in24") ? 24 : type == Mp4.id("in32") || type == Mp4.id("fl32") ? 32 : type == Mp4.id("fl64") ? 64 : bits;
                    if (version == 2) { of = in.s32(at + 48); final int flags = in.s32(at + 52); point = (flags & 1) != 0; high = (flags & 2) != 0; }
                    final boolean[] low = { false };
                    final int[] told = { of };
                    boxes(inside, end, (t, a, e) -> {
                        if (t == Mp4.id("wave")) boxes(a, e, (u, b, f) -> { if (u == Mp4.id("enda") && in.u16(b) != 0) low[0] = true; });
                        else if (t == Mp4.id("enda") && in.u16(a) != 0) low[0] = true;
                        else if (t == Mp4.id("pcmC")) { low[0] = (in.u8(a + 4) & 1) != 0; told[0] = in.u8(a + 5); }
                    });
                    mPcm = new Pcm(told[0], point, high && !low[0]);
                    if (!mPcm.known()) { format.setString(MediaFormat.KEY_MIME, "audio/unknown"); mPcm = null; return; }
                    mFrame = channels * mPcm.bytes;
                    mPcm.said(format);
                    return;
                }
                if (s.startsWith("audio/g711")) mFrame = channels;
                boxes(inside, end, this::part);
                return;
            }
            if (type == Mp4.id("tx3g") || type == Mp4.id("text")) format.setString(MediaFormat.KEY_MIME, "text/3gpp-tt");
            else if (type == Mp4.id("wvtt")) format.setString(MediaFormat.KEY_MIME, "application/x-mp4-vtt");
            else if (type == Mp4.id("stpp")) format.setString(MediaFormat.KEY_MIME, "application/ttml+xml");
        }
        private void part(int type, long at, long end) throws IOException {
            switch (type) {
            case 'a' << 24 | 'v' << 16 | 'c' << 8 | 'C': lengths = Units.avc(in.take(at, end - at), this); break;
            case 'h' << 24 | 'v' << 16 | 'c' << 8 | 'C': lengths = Units.hevc(in.take(at, end - at), this); break;
            case 'a' << 24 | 'v' << 16 | '1' << 8 | 'C': csd(0, in.take(at, end - at)); break;
            case 'w' << 24 | 'a' << 16 | 'v' << 8 | 'e': boxes(at, end, this::part); break;
            case 'e' << 24 | 's' << 16 | 'd' << 8 | 's': esds(at + 4, end); break;
            case 'd' << 24 | 'O' << 16 | 'p' << 8 | 's': {
                final byte[] b = in.take(at, end - at), head = new byte[8 + b.length];
                System.arraycopy("OpusHead".getBytes(StandardCharsets.ISO_8859_1), 0, head, 0, 8);
                System.arraycopy(b, 0, head, 8, b.length);
                /* (Its numbers are the highest byte first here.) */
                head[8] = 1;
                head[10] = b[3]; head[11] = b[2];
                head[12] = b[7]; head[13] = b[6]; head[14] = b[5]; head[15] = b[4];
                head[16] = b[9]; head[17] = b[8];
                Units.opus(head, this);
                break;
            }
            case 'd' << 24 | 'f' << 16 | 'L' << 8 | 'a': { final byte[] b = in.take(at + 4, end - at - 4), all = new byte[4 + b.length]; System.arraycopy("fLaC".getBytes(StandardCharsets.ISO_8859_1), 0, all, 0, 4); System.arraycopy(b, 0, all, 4, b.length); csd(0, all); break; }
            case 'a' << 24 | 'l' << 16 | 'a' << 8 | 'c': csd(0, in.take(at + 4, end - at - 4)); break;
            case 'c' << 24 | 'o' << 16 | 'l' << 8 | 'r': if (in.is(at, "nclx") || in.is(at, "nclc")) Units.colours(format, in.u16(at + 4), in.u16(at + 6), end - at >= 11 ? in.u8(at + 10) >> 7 : 0); break;
            case 'p' << 24 | 'a' << 16 | 's' << 8 | 'p': if (in.s32(at) != in.s32(at + 4)) { format.setInteger("sar-width", in.s32(at)); format.setInteger("sar-height", in.s32(at + 4)); } break;
            case 'b' << 24 | 't' << 16 | 'r' << 8 | 't': if (in.s32(at + 8) > 0) format.setInteger(MediaFormat.KEY_BIT_RATE, in.s32(at + 8)); break;
            }
        }
        private int mLong;
        private long tag(long at) throws IOException { int n = 0, b; do { b = in.u8(at++); n = n << 7 | b & 0x7F; } while ((b & 0x80) != 0); mLong = n; return at; }
        private void esds(long at, long end) throws IOException {
            if (in.u8(at) != 3) return;
            at = tag(at + 1);
            final int flags = in.u8(at + 2);
            at += 3;
            if ((flags & 0x80) != 0) at += 2;
            if ((flags & 0x40) != 0) at += 1 + in.u8(at);
            if ((flags & 0x20) != 0) at += 2;
            if (at >= end || in.u8(at) != 4) return;
            at = tag(at + 1);
            final int kind = in.u8(at), most = in.s32(at + 5), mean = in.s32(at + 9);
            if (mean > 0) format.setInteger(MediaFormat.KEY_BIT_RATE, mean);
            if (most > 0) format.setInteger("max-bitrate", most);
            at += 13;
            if (kind == 0x69 || kind == 0x6B) { format.setString(MediaFormat.KEY_MIME, "audio/mpeg"); return; }
            if (kind == 0xA5) { format.setString(MediaFormat.KEY_MIME, "audio/ac3"); return; }
            if (kind == 0xA6) { format.setString(MediaFormat.KEY_MIME, "audio/eac3"); return; }
            if (kind == 0xDD) { format.setString(MediaFormat.KEY_MIME, "audio/vorbis"); return; }
            if (at >= end || in.u8(at) != 5) return;
            at = tag(at + 1);
            final byte[] b = in.take(at, Math.min(mLong, end - at));
            csd(0, b);
            if (format.getString(MediaFormat.KEY_MIME).equals("audio/mp4a-latm")) Units.aac(b, format);
        }
    }
    private static String picture(int type) {
        switch (type) {
        case 'a' << 24 | 'v' << 16 | 'c' << 8 | '1': case 'a' << 24 | 'v' << 16 | 'c' << 8 | '3': return "video/avc";
        case 'h' << 24 | 'v' << 16 | 'c' << 8 | '1': case 'h' << 24 | 'e' << 16 | 'v' << 8 | '1': return "video/hevc";
        case 'd' << 24 | 'v' << 16 | 'h' << 8 | '1': case 'd' << 24 | 'v' << 16 | 'h' << 8 | 'e': return "video/dolby-vision";
        case 'm' << 24 | 'p' << 16 | '4' << 8 | 'v': return "video/mp4v-es";
        case 's' << 24 | '2' << 16 | '6' << 8 | '3': case 'h' << 24 | '2' << 16 | '6' << 8 | '3': case 'H' << 24 | '2' << 16 | '6' << 8 | '3': return "video/3gpp";
        case 'v' << 24 | 'p' << 16 | '0' << 8 | '8': return "video/x-vnd.on2.vp8";
        case 'v' << 24 | 'p' << 16 | '0' << 8 | '9': return "video/x-vnd.on2.vp9";
        case 'a' << 24 | 'v' << 16 | '0' << 8 | '1': return "video/av01";
        default: return null;
        }
    }
    private static String sound(int type) {
        switch (type) {
        case 'm' << 24 | 'p' << 16 | '4' << 8 | 'a': return "audio/mp4a-latm";
        case '.' << 24 | 'm' << 16 | 'p' << 8 | '3': case 'm' << 24 | 'p' << 16 | '3' << 8 | ' ': return "audio/mpeg";
        case 's' << 24 | 'a' << 16 | 'm' << 8 | 'r': return "audio/3gpp";
        case 's' << 24 | 'a' << 16 | 'w' << 8 | 'b': return "audio/amr-wb";
        case 'a' << 24 | 'c' << 16 | '-' << 8 | '3': return "audio/ac3";
        case 'e' << 24 | 'c' << 16 | '-' << 8 | '3': return "audio/eac3";
        case 'O' << 24 | 'p' << 16 | 'u' << 8 | 's': return "audio/opus";
        case 'f' << 24 | 'L' << 16 | 'a' << 8 | 'C': return "audio/flac";
        case 'a' << 24 | 'l' << 16 | 'a' << 8 | 'c': return "audio/alac";
        case 't' << 24 | 'w' << 16 | 'o' << 8 | 's': case 's' << 24 | 'o' << 16 | 'w' << 8 | 't': case 'l' << 24 | 'p' << 16 | 'c' << 8 | 'm': case 'r' << 24 | 'a' << 16 | 'w' << 8 | ' ': case 'i' << 24 | 'p' << 16 | 'c' << 8 | 'm': case 'f' << 24 | 'p' << 16 | 'c' << 8 | 'm':
        case 'i' << 24 | 'n' << 16 | '2' << 8 | '4': case 'i' << 24 | 'n' << 16 | '3' << 8 | '2': case 'f' << 24 | 'l' << 16 | '3' << 8 | '2': case 'f' << 24 | 'l' << 16 | '6' << 8 | '4': return "audio/raw";
        case 'a' << 24 | 'l' << 16 | 'a' << 8 | 'w': return "audio/g711-alaw";
        case 'u' << 24 | 'l' << 16 | 'a' << 8 | 'w': return "audio/g711-mlaw";
        default: return null;
        }
    }
}

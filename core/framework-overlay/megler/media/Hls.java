// Added by the overlay: HTTP live streams (.m3u8), which Android's MediaPlayer plays (radio and television apps give it one): a list of a film's parts,
// each some seconds long and with an address of its own, or of the lists of the same film at several sizes. The parts are read one after the
// other as one film: transport streams (Ts), fragments of MP4 with a head of their own, or AAC and MP3 by themselves.
//
// Of several sizes one is taken that fits the screen, and another where the network is slower or faster than that one needs. A live stream begins
// some parts before its last, its list looked at again as time goes on. Parts in a cipher (AES-128) are taken out of it with the key the list
// names; a stream for a protected player (SAMPLE-AES, Widevine) is not played.
package megler.media;

import android.media.MediaCodecList;
import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class Hls extends Container {
    private static final class Part {
        URL url, key;
        long from, size = -1, number, startUs, lastsUs;
        /** How often the stream's clock was set anew before it. */
        int cut;
        byte[] iv;
        Part head;                      // a fragment's: where the file's beginning is
        boolean gone;                   // it is said not to be there
    }
    private static final class List {
        final URL url;
        final ArrayList<Part> parts = new ArrayList<>();
        long targetUs = 6000000, readNs = System.nanoTime();
        boolean ended, cuts, changed = true;
        List(URL url) { this.url = url; }
    }
    /** One of the sizes. */
    private static final class Size {
        URL url;
        int bits, width, height;
        String codecs, sound;
    }

    private final Map<String, String> mHeaders;
    private final HashMap<String, byte[]> mKeys = new HashMap<>();
    /** By how much the stream's clock is ahead of the film's, for each time it was set. */
    private final HashMap<Integer, Long> mAhead = new HashMap<>();
    private final ArrayList<Size> mSizes = new ArrayList<>();
    private final Side mFilm, mSound;
    private volatile boolean mClosed;
    final boolean live;

    static boolean is(Bytes in) throws IOException { return in.is(0, "#EXTM3U") || in.is(0, "\u00EF\u00BB\u00BF#EXTM3U"); }

    Hls(Bytes in) throws IOException {
        super(in);
        mime = "application/vnd.apple.mpegurl";
        final URL at = in.address();
        if (at == null) throw new IOException("a list of parts without an address of its own");
        mHeaders = in.headers();
        String text = all(in);
        List film;
        URL sound = null;
        Size size = null;
        if (text.contains("#EXT-X-STREAM-INF")) {
            final HashMap<String, URL> sounds = new HashMap<>();
            sizes(text, at, sounds);
            size = begin();
            sound = sounds.get(size.sound);
            film = list(size.url);
        } else {
            film = list(text, at);
        }
        live = !film.ended;
        final List beside = sound != null && !sound.equals(size.url) ? list(sound) : null;
        mFilm = new Side(film, size);
        mSound = beside != null ? new Side(beside, null) : null;
        boolean opened = false;
        try { find(size); opened = true; } finally { if (!opened) close(); }
    }
    private void find(Size size) throws IOException {
        final List film = mFilm.mList;
        mFilm.begin();
        if (mSound != null) mSound.begin();
        for (Side s : new Side[] { mFilm, mSound }) {
            if (s == null) continue;
            while (!s.known() && s.mNext - s.mBegun < 3) if (!s.more()) break;
        }
        if (!live) {
            final Part last = film.parts.get(film.parts.size() - 1);
            durationUs = last.startUs + last.lastsUs;
        }
        for (Side s : new Side[] { mFilm, mSound }) {
            if (s == null) continue;
            for (Flow.Lane l : s.lanes) {
                if (s == mFilm && mSound != null && l.audio()) continue;
                if (durationUs > 0) l.format.setLong(MediaFormat.KEY_DURATION, durationUs);
                tracks.add(l);
            }
        }
        if (tracks.isEmpty()) throw new IOException("a stream with nothing in it that is known");
        android.util.Log.i("MediaPlayer", "an HTTP live stream: " + (live ? "live" : durationUs / 1000 + " ms") + ", " + film.parts.size() + " parts"
            + (size == null ? "" : ", " + size.width + "x" + size.height + " at " + size.bits / 1000 + " kbit/s of " + mSizes.size() + " sizes") + (mSound != null ? ", its sound by itself" : ""));
    }
    @Override public void close() throws IOException {
        mClosed = true;
        synchronized (this) { notifyAll(); }
        for (Side s : new Side[] { mFilm, mSound }) if (s != null) { final Bytes b = s.mNow; if (b != null) b.close(); }
        super.close();
    }

    // ---- the lists

    private static String all(Bytes in) throws IOException {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        final byte[] b = new byte[16384];
        for (long at = 0;;) {
            final int n = in.read(at, b, 0, b.length);
            if (n > 0) o.write(b, 0, n);
            at += n;
            if (n < b.length) break;
            if (at > 32 << 20) throw new IOException("a list of more than " + at + " bytes");
        }
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }
    /** NAME=value,NAME="a value, with a comma": the value; null for none. */
    private static String value(String line, String name) {
        for (int i = line.indexOf(':') + 1; i < line.length();) {
            final int is = line.indexOf('=', i);
            if (is < 0) return null;
            final String its = line.substring(i, is).trim();
            int end;
            final String v;
            if (is + 1 < line.length() && line.charAt(is + 1) == '"') {
                end = line.indexOf('"', is + 2);
                if (end < 0) end = line.length();
                v = line.substring(is + 2, end);
                end = line.indexOf(',', end);
            } else {
                end = line.indexOf(',', is);
                v = line.substring(is + 1, end < 0 ? line.length() : end).trim();
            }
            if (its.equals(name)) return v;
            if (end < 0) return null;
            i = end + 1;
        }
        return null;
    }
    private static long number(String s, long none) { try { return s == null ? none : Long.parseLong(s.trim()); } catch (NumberFormatException e) { return none; } }
    private static long us(String s) {
        final int end = s.indexOf(',');
        try { return Math.max(0, (long) (Double.parseDouble((end < 0 ? s : s.substring(0, end)).trim()) * 1000000)); } catch (NumberFormatException e) { return 0; }
    }

    private void sizes(String text, URL at, HashMap<String, URL> sounds) throws IOException {
        Size next = null;
        for (String l : text.split("\r?\n")) {
            l = l.trim();
            if (l.startsWith("#EXT-X-STREAM-INF:")) {
                next = new Size();
                next.bits = (int) Math.min(Integer.MAX_VALUE, number(value(l, "BANDWIDTH"), 0));
                next.codecs = value(l, "CODECS");
                next.sound = value(l, "AUDIO");
                final String s = value(l, "RESOLUTION");
                final int x = s == null ? -1 : s.toLowerCase(java.util.Locale.ROOT).indexOf('x');
                if (x > 0) { next.width = (int) number(s.substring(0, x), 0); next.height = (int) number(s.substring(x + 1), 0); }
            } else if (l.startsWith("#EXT-X-MEDIA:") && "AUDIO".equals(value(l, "TYPE")) && value(l, "URI") != null) {
                final String group = value(l, "GROUP-ID");
                if (!sounds.containsKey(group) || "YES".equals(value(l, "DEFAULT"))) sounds.put(group, new URL(at, value(l, "URI")));
            } else if (!l.isEmpty() && !l.startsWith("#") && next != null) {
                next.url = new URL(at, l);
                mSizes.add(next);
                next = null;
            }
        }
        if (mSizes.isEmpty()) throw new IOException("a list of no streams");
    }
    /** What of the sizes can be played and is no larger than the screen, the least first; and the one to begin with. */
    private Size begin() {
        final android.util.DisplayMetrics screen = android.content.res.Resources.getSystem().getDisplayMetrics();
        final int most = Math.max(480, Math.min(screen.widthPixels, screen.heightPixels)) * 11 / 10;
        final ArrayList<Size> all = new ArrayList<>(mSizes), fit = new ArrayList<>();
        boolean pictures = false;
        for (Size s : all) pictures |= s.height > 0;
        final MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (Size s : all) {
            if (pictures && s.height == 0) continue;
            final String c = s.codecs == null ? "" : s.codecs;
            if (c.contains("av01") || c.contains("vp09") || c.contains("vp9") || c.contains("dvh") || c.contains("dva")) continue;
            if ((c.contains("hvc1") || c.contains("hev1")) && list.findDecoderForFormat(MediaFormat.createVideoFormat("video/hevc", s.width, s.height)) == null) continue;
            fit.add(s);
        }
        if (fit.isEmpty()) fit.addAll(all);
        java.util.Collections.sort(fit, (a, b) -> Integer.compare(a.bits, b.bits));
        final ArrayList<Size> small = new ArrayList<>();
        for (Size s : fit) if (Math.min(s.width, s.height) <= most) small.add(s);
        if (small.isEmpty()) small.add(fit.get(0));
        /* (Of two for the same number of bits the first named: the others are where it is to be had besides.) */
        mSizes.clear();
        for (Size s : small) if (mSizes.isEmpty() || mSizes.get(mSizes.size() - 1).bits != s.bits) mSizes.add(s);
        Size first = mSizes.get(0);
        for (Size s : mSizes) if (s.bits <= 2500000) first = s;
        return first;
    }

    private List list(URL url) throws IOException {
        final Bytes b = Bytes.of(url, mHeaders);
        try { return list(all(b), b.address()); } finally { b.close(); }
    }
    private List list(String text, URL at) throws IOException {
        final List o = new List(at);
        long number = 0, us = -1, startUs = 0, from = -1, size = -1;
        int cut = 0;
        URL key = null, before = null;
        long beforeEnds = 0;
        byte[] iv = null;
        Part head = null;
        boolean gone = false;
        for (String l : text.split("\r?\n")) {
            l = l.trim();
            if (l.isEmpty()) continue;
            if (!l.startsWith("#")) {
                if (us < 0) continue;
                final Part p = new Part();
                p.url = new URL(at, l);
                p.size = size;
                p.from = size < 0 ? 0 : from >= 0 ? from : p.url.equals(before) ? beforeEnds : 0;
                before = p.url;
                beforeEnds = p.from + Math.max(0, size);
                p.number = number++;
                p.startUs = startUs;
                p.lastsUs = us;
                p.cut = cut;
                p.key = key;
                p.iv = iv;
                p.head = head;
                p.gone = gone;
                startUs += us;
                o.parts.add(p);
                us = size = from = -1;
                gone = false;
            } else if (l.startsWith("#EXTINF:")) us = us(l.substring(8));
            else if (l.startsWith("#EXT-X-TARGETDURATION:")) o.targetUs = Math.max(1000000, us(l.substring(22)));
            else if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) number = number(l.substring(22), 0);
            else if (l.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE:")) { cut = (int) number(l.substring(30), 0); o.cuts = true; }
            else if (l.equals("#EXT-X-DISCONTINUITY")) cut++;
            else if (l.equals("#EXT-X-ENDLIST")) o.ended = true;
            else if (l.equals("#EXT-X-GAP")) gone = true;
            else if (l.startsWith("#EXT-X-BYTERANGE:")) {
                final String r = l.substring(17);
                final int a = r.indexOf('@');
                size = number(a < 0 ? r : r.substring(0, a), -1);
                from = a < 0 ? -1 : number(r.substring(a + 1), -1);
            } else if (l.startsWith("#EXT-X-MAP:")) {
                head = new Part();
                head.url = new URL(at, value(l, "URI"));
                final String r = value(l, "BYTERANGE");
                final int a = r == null ? -1 : r.indexOf('@');
                if (r != null) { head.size = number(a < 0 ? r : r.substring(0, a), -1); head.from = a < 0 ? 0 : number(r.substring(a + 1), 0); }
                head.key = iv != null ? key : null;
                head.iv = iv;
            } else if (l.startsWith("#EXT-X-KEY:")) {
                final String how = value(l, "METHOD"), format = value(l, "KEYFORMAT");
                iv = null;
                key = null;
                if (how == null || how.equals("NONE")) continue;
                if (!how.equals("AES-128") || format != null && !format.equals("identity")) throw new IOException("a protected stream (" + how + (format != null ? ", " + format : "") + ")");
                key = new URL(at, value(l, "URI"));
                final String v = value(l, "IV");
                if (v != null && v.length() > 2) { iv = new byte[16]; for (int i = v.length(), k = 15; i > 2 && k >= 0; i -= 2, k--) iv[k] = (byte) Integer.parseInt(v.substring(Math.max(2, i - 2), i), 16); }
            }
        }
        if (o.parts.isEmpty() && (o.ended || us < 0 && number == 0)) throw new IOException("a list of no parts");
        return o;
    }

    private Cipher cipher(Part p) throws IOException {
        if (p.key == null) return null;
        try {
            byte[] k = mKeys.get(p.key.toString());
            if (k == null) {
                final Bytes b = Bytes.of(p.key, mHeaders);
                try { k = b.take(0, 16); } finally { b.close(); }
                mKeys.put(p.key.toString(), k);
            }
            byte[] iv = p.iv;
            if (iv == null) iv = ByteBuffer.allocate(16).putLong(0).putLong(p.number).array();
            final Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new IvParameterSpec(iv));
            return c;
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("a part in a cipher that is not to be had", e);
        }
    }

    // ---- the parts, one after the other

    private final class Side extends Flow {
        private List mList;
        private Size mSize;
        private int mNext, mBegun, mCut, mLost, mUps;
        private Part mPart;
        volatile Bytes mNow;
        private long mAt, mEnd, mPlacedUs;
        private Cipher mCipher;
        private byte[] mRaw = new byte[16384], mIn = new byte[32768];
        private int mHas, mForm;            // the bytes of the part that wait; what the part is: 0 not known yet, 1 a transport stream, 2 sound by itself, 3 MP4
        private long mBytes, mNs;           // what came, and how long it was waited for
        private final Ts.Parts mParts = new Ts.Parts(this, this::filmUs);
        private Part mHead;
        private byte[] mHeadBytes;
        private boolean mSetsNext;
        Side(List l, Size s) { mList = l; mSize = s; }

        boolean known() { return mForm == 3 || mForm == 2 ? !lanes.isEmpty() : mParts.known(); }
        /** A film from its beginning, a live stream from three of its parts' longest before its end. */
        void begin() throws IOException {
            if (mList.ended) return;
            while (mList.parts.isEmpty()) again();
            long us = 0;
            int i = mList.parts.size();
            while (i > 0 && us < 3 * mList.targetUs) us += mList.parts.get(--i).lastsUs;
            mNext = mBegun = i;
            shift(mList, i, 0);
        }
        private void shift(List l, int i, long startUs) { final long by = startUs - l.parts.get(i).startUs; for (Part p : l.parts) p.startUs += by; }

        private long filmUs(long us) {
            Long ahead = mAhead.get(mPart.cut);
            if (ahead == null) mAhead.put(mPart.cut, ahead = us - mPart.startUs);
            return us - ahead;
        }

        @Override boolean more() throws IOException {
            if (mClosed) throw new IOException("closed");
            if (mNow == null && !open()) return false;
            final int n = read();
            if (n >= 0) { mHas += n; take(false); return true; }
            take(true);
            shut();
            size();
            return true;
        }
        private void shut() throws IOException { final Bytes b = mNow; mNow = null; if (b != null) b.close(); }

        private boolean open() throws IOException {
            for (;;) {
                if (mClosed) throw new IOException("closed");
                if (mNext >= mList.parts.size()) { if (mList.ended) return false; again(); continue; }
                final Part p = mList.parts.get(mNext++);
                if (p.gone) continue;
                try {
                    mCipher = cipher(p);
                    final long t = System.nanoTime();
                    mNow = Bytes.of(p.url, mHeaders, p.from);
                    mNs = System.nanoTime() - t;
                } catch (IOException e) {
                    /* (One part that is not there is left out, not three.) */
                    if (mClosed || ++mLost > 2) throw e;
                    android.util.Log.w("MediaPlayer", "a part of a live stream is left out: " + e.getMessage());
                    continue;
                }
                mLost = 0;
                mPart = p;
                mAt = p.from;
                mEnd = p.size < 0 ? Long.MAX_VALUE : p.from + p.size;
                mBytes = 0;
                mHas = mForm = 0;
                if (p.cut != mCut) { mParts.forget(); mCut = p.cut; }
                return true;
            }
        }
        /** Some more of the part behind what waits: how many bytes, -1 at its end. */
        private int read() throws IOException {
            final long t = System.nanoTime();
            final int n = mAt >= mEnd ? -1 : mNow.readAt(mAt, mRaw, 0, (int) Math.min(mRaw.length, mEnd - mAt));
            mNs += System.nanoTime() - t;
            if (n > 0) { mAt += n; mBytes += n; }
            if (mIn.length - mHas < mRaw.length + 32) mIn = Arrays.copyOf(mIn, 2 * mIn.length);
            if (mCipher == null) { if (n > 0) System.arraycopy(mRaw, 0, mIn, mHas, n); return n; }
            try {
                if (n > 0) return mCipher.update(mRaw, 0, n, mIn, mHas);
                final Cipher c = mCipher;
                mCipher = null;
                return n == 0 ? 0 : c.doFinal(mIn, mHas);
            } catch (java.security.GeneralSecurityException e) { return -1; }
        }

        private void take(boolean last) throws IOException {
            int at = 0;
            if (mForm == 0) {
                if (mHas < 3 * 188 && !last || mHas < 8) return;
                if (packets(0)) mForm = 1;
                else if ("ftyp styp sidx moof mdat emsg prft free skip".contains(new String(mIn, 4, 4, StandardCharsets.ISO_8859_1))) mForm = 3;
                else if (mIn[0] == 'I' && mIn[1] == 'D' && mIn[2] == '3' || (mIn[0] & 0xFF) == 0xFF && (mIn[1] & 0xE0) == 0xE0) mForm = 2;
                /* (Some put something before the first packet, a picture's head: it is looked for.) */
                for (int i = 1; mForm == 0 && i < 4096 && i < mHas; i++) if (packets(i)) { mForm = 1; at = i; }
                if (mForm == 0) throw new IOException("a part of no kind that is known");
                if (mForm == 2 && mIn[0] == 'I') at = tag(); else if (mForm == 2) mParts.sound(mIn, 0, 0, mPart.startUs + Math.max(0, ahead()));
            }
            if (mForm == 1) {
                for (; at + 188 <= mHas; at += 188) mParts.packet(mIn, at);
                if (last) mParts.end();
            } else if (mForm == 2) {
                mParts.sound(mIn, at, mHas - at, -1);
                at = mHas;
            } else {
                if (last) fragments();
                else return;
                at = mHas;
            }
            System.arraycopy(mIn, at, mIn, 0, mHas - at);
            mHas -= at;
        }
        private boolean packets(int i) { return mIn[i] == 0x47 && (i + 188 >= mHas || mIn[i + 188] == 0x47) && (i + 376 >= mHas || mIn[i + 376] == 0x47); }
        private long ahead() { final Long a = mAhead.get(mPart.cut); return a == null ? 0 : a; }
        /** Sound by itself has a tag before it that says when in the stream it is: how long the tag is. */
        private int tag() {
            final int size = 10 + ((mIn[6] & 127) << 21 | (mIn[7] & 127) << 14 | (mIn[8] & 127) << 7 | mIn[9] & 127), most = Math.min(size, mHas);
            final byte[] who = "com.apple.streaming.transportStreamTimestamp".getBytes(StandardCharsets.ISO_8859_1);
            long us = mPart.startUs + Math.max(0, ahead());
            for (int i = 10; i + who.length + 9 <= most; i++) {
                int k = 0;
                while (k < who.length && mIn[i + k] == who[k]) k++;
                if (k == who.length) { us = (ByteBuffer.wrap(mIn, i + k + 1, 8).getLong() & (1L << 33) - 1) * 100 / 9; break; }
            }
            mParts.sound(mIn, 0, 0, us);
            return most;
        }

        /** A part that is a piece of an MP4 file, read as one with the head the list names. */
        private void fragments() throws IOException {
            if (mPart.head != mHead) {
                /* (A list read again names the same head anew.) */
                if (mHead == null || !mPart.head.url.equals(mHead.url) || mPart.head.from != mHead.from) { mHeadBytes = whole(mPart.head); mSetsNext = mHead != null; }
                mHead = mPart.head;
            }
            final int n = mHeadBytes == null ? 0 : mHeadBytes.length;
            final byte[] b = new byte[n + mHas];
            if (n > 0) System.arraycopy(mHeadBytes, 0, b, 0, n);
            System.arraycopy(mIn, 0, b, n, mHas);
            final Container c = new Mp4(Bytes.of(b));
            boolean pictures = false, sound = false;
            for (Container.Track t : c.tracks) {
                if (t.video() ? pictures : !t.audio() || sound) continue;
                if (t.video()) pictures = true; else sound = true;
                Lane l = null;
                for (Lane k : lanes) if (k.video() == t.video()) l = k;
                if (l == null) l = lane(t.format);
                boolean sets = mSetsNext && t.video();
                for (Container.Sample s; (s = t.next()) != null;) {
                    final Container.Sample o = new Container.Sample();
                    ByteBuffer to = ByteBuffer.allocate(2 * s.size + 16);
                    final int size = c.read(s, to, 0);
                    o.data = Arrays.copyOf(to.array(), size);
                    if (sets && s.sync) { o.data = with(t.format, o.data); sets = false; }
                    o.size = o.data.length;
                    o.sync = s.sync;
                    o.timeUs = filmUs(s.timeUs);
                    l.add(o);
                }
            }
            mSetsNext = false;
        }
        /** (Another size's pictures: its parameters go before the first of them.) */
        private byte[] with(MediaFormat f, byte[] unit) {
            final ByteArrayOutputStream o = new ByteArrayOutputStream();
            for (int i = 0; i < 2; i++) {
                final ByteBuffer b = f.getByteBuffer("csd-" + i);
                if (b != null) o.write(b.array(), 0, b.array().length);
            }
            o.write(unit, 0, unit.length);
            return o.toByteArray();
        }
        private byte[] whole(Part p) throws IOException {
            if (p == null) return null;
            final Bytes b = Bytes.of(p.url, mHeaders, p.from);
            try {
                byte[] a;
                if (p.size >= 0) a = b.take(p.from, p.size);
                else {
                    a = new byte[65536];
                    int n = 0;
                    for (int k; (k = b.read(n, a, n, a.length - n)) > 0; ) { n += k; if (n == a.length) a = Arrays.copyOf(a, 2 * n); }
                    a = Arrays.copyOf(a, n);
                }
                final Cipher c = cipher(p);
                return c == null ? a : c.doFinal(a);
            } catch (java.security.GeneralSecurityException e) { throw new IOException(e); }
            finally { b.close(); }
        }

        // ---- another size, as the network is

        private void size() {
            if (mSize == null || mSizes.size() < 2 || mBytes < 65536 || mNs <= 0 || mNext >= mList.parts.size() && mList.ended) return;
            final double can = mBytes * 8e9 / mNs;
            final int now = mSizes.indexOf(mSize);
            int want = 0;
            for (int i = 0; i < mSizes.size(); i++) if (mSizes.get(i).bits <= can * 0.7) want = i;
            if (want > now) { if (++mUps < 2) return; want = now + 1; } else { mUps = 0; if (want == now || can > mSize.bits * 0.95) return; }
            mUps = 0;
            final Size s = mSizes.get(want);
            try {
                final List l = list(s.url);
                final Part last = mList.parts.get(mNext - 1);
                int at = -1;
                for (int i = 0; at < 0 && i < l.parts.size(); i++)
                    if (l.ended ? l.parts.get(i).startUs + l.parts.get(i).lastsUs / 2 > last.startUs + last.lastsUs : l.parts.get(i).number == last.number + 1) at = i;
                if (at < 0 || l.ended != mList.ended) return;
                if (!l.ended) {
                    shift(l, at, last.startUs + last.lastsUs);
                    /* (Where it does not count how often its clock was set, that is as in the other's.) */
                    if (!l.cuts && at > 0) { final int by = last.cut - l.parts.get(at - 1).cut; for (Part p : l.parts) p.cut += by; }
                }
                android.util.Log.i("MediaPlayer", "the live stream goes on at " + s.width + "x" + s.height + ", " + s.bits / 1000 + " kbit/s: " + (long) can / 1000 + " kbit/s came");
                mSize = s;
                mList = l;
                mNext = at;
            } catch (IOException e) { /* (It goes on as it is.) */ }
        }

        // ---- a live stream's list, looked at again

        private void again() throws IOException {
            final long due = mList.readNs + (mList.changed ? mList.targetUs : mList.targetUs / 2) * 1000;
            synchronized (Hls.this) {
                for (long left; !mClosed && (left = (due - System.nanoTime()) / 1000000) > 0;)
                    try { Hls.this.wait(left); } catch (InterruptedException e) { throw new IOException("interrupted"); }
            }
            List l = null;
            for (int tries = 0; l == null; tries++) {
                if (mClosed) throw new IOException("closed");
                try { l = list(mList.url); }
                catch (IOException e) {
                    if (tries == 5) throw e;
                    synchronized (Hls.this) { try { Hls.this.wait(500L << tries); } catch (InterruptedException x) { throw e; } }
                }
            }
            final ArrayList<Part> was = mList.parts;
            if (was.isEmpty()) { mList = l; return; }
            final Part last = was.get(was.size() - 1);
            int from = -1, by = 0;
            for (int i = 0; i < l.parts.size(); i++) {
                final Part p = l.parts.get(i);
                if (p.number == last.number && !l.cuts) by = last.cut - p.cut;
                if (p.number > last.number && from < 0) from = i;
            }
            final boolean begunAnew = from < 0 && !l.parts.isEmpty() && l.parts.get(l.parts.size() - 1).number < last.number - 3;
            if (begunAnew) from = 0;
            mList.readNs = l.readNs;
            mList.targetUs = l.targetUs;
            mList.ended = l.ended;
            mList.changed = from >= 0;
            if (from < 0) return;
            /* (Parts that were gone before they were asked for: what comes now has another place on the clock.) */
            if (begunAnew || l.parts.get(from).number != last.number + 1) by = last.cut + 1000 - l.parts.get(from).cut;
            shift(l, from, last.startUs + last.lastsUs);
            for (Part p : l.parts.subList(from, l.parts.size())) { p.cut += by; was.add(p); }
            if (mNext > 64) { was.subList(0, mNext - 8).clear(); mNext = 8; }
        }

        // ---- another place

        @Override void place(long timeUs) throws IOException {
            if (live) return;
            int i = 0;
            while (i + 1 < mList.parts.size() && mList.parts.get(i + 1).startUs <= timeUs) i++;
            shut();
            mNext = mBegun = i;
            mPlacedUs = mList.parts.get(i).startUs;
            mParts.forget();
            clear();
        }
        @Override long placedUs() { return live ? 0 : mPlacedUs; }
        @Override boolean first() { return live || mBegun == 0; }
        @Override boolean near(long timeUs) {
            if (live) return true;
            final Part p = mList.parts.get(mBegun);
            return timeUs >= p.startUs && timeUs < p.startUs + p.lastsUs;
        }
    }
}

// Added by the overlay: the bytes of a media file, read at any place, for megler.media's readers (android.media.MediaExtractor and
// MediaMetadataRetriever, which were signatures alone). A file, a part of one, an app's MediaDataSource, or an address on the network
// read by ranges. What is read in small pieces comes out of blocks kept here.
package megler.media;

import android.media.MediaDataSource;
import android.os.ParcelFileDescriptor;
import java.io.Closeable;
import java.io.EOFException;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

public abstract class Bytes implements Closeable {
    private static final int BLOCK = 16384, BLOCKS = 8;
    private final byte[][] mBlocks = new byte[BLOCKS][];
    private final long[] mAt = new long[BLOCKS], mUsed = new long[BLOCKS];
    private final int[] mHas = new int[BLOCKS];
    private long mClock;

    /** The words a file says of itself are all that is wanted of it: the pictures it carries, which are most of what it carries, are not read. */
    boolean words;

    protected Bytes() { Arrays.fill(mAt, -1); }
    /** How many there are; -1 where nobody knows. */
    public abstract long size();
    /** Whether each look into it goes over the network: nothing is read then that can do without. */
    public boolean far() { return false; }
    /** Where on the network they are, after all that sent it on, and what is said with each question; null for what is not there. */
    public URL address() { return null; }
    public Map<String, String> headers() { return null; }
    /** Up to n of them from a place into b; how many there were, or -1 at the end. */
    protected abstract int readAt(long at, byte[] b, int off, int n) throws IOException;
    @Override public void close() throws IOException {}

    /** As many of n as there are. */
    public final int read(long at, byte[] b, int off, int n) throws IOException {
        int got = 0;
        while (got < n) {
            if (n - got >= BLOCK) {
                final int k = readAt(at + got, b, off + got, n - got);
                if (k <= 0) break;
                got += k;
                continue;
            }
            final long block = (at + got) / BLOCK * BLOCK;
            final int i = block(block), from = (int) (at + got - block), k = Math.min(n - got, mHas[i] - from);
            if (k <= 0) break;
            System.arraycopy(mBlocks[i], from, b, off + got, k);
            got += k;
        }
        return got;
    }
    private int block(long at) throws IOException {
        int oldest = 0;
        for (int i = 0; i < BLOCKS; i++) {
            if (mAt[i] == at) { mUsed[i] = ++mClock; return i; }
            if (mUsed[i] < mUsed[oldest]) oldest = i;
        }
        if (mBlocks[oldest] == null) mBlocks[oldest] = new byte[BLOCK];
        mAt[oldest] = -1;
        int got = 0;
        while (got < BLOCK) { final int k = readAt(at + got, mBlocks[oldest], got, BLOCK - got); if (k <= 0) break; got += k; }
        mAt[oldest] = at;
        mHas[oldest] = got;
        mUsed[oldest] = ++mClock;
        return oldest;
    }
    public final byte[] take(long at, long n) throws IOException {
        if (n < 0 || n > 64 << 20) throw new IOException("a part of " + n + " bytes");
        final byte[] b = new byte[(int) n];
        if (read(at, b, 0, b.length) < b.length) throw new EOFException("the file ends before " + (at + n));
        return b;
    }
    /** So many from a place on, or all there are (-1), read on as a network gives them: never from the beginning of a block, for which it would be asked again. */
    final byte[] on(long at, long n) throws IOException {
        if (n > 64 << 20) throw new IOException("a part of " + n + " bytes");
        byte[] b = new byte[n >= 0 ? (int) n : BLOCK];
        int got = 0;
        for (int k; (got < b.length || n < 0) && (k = readAt(at + got, b, got, b.length - got)) > 0;) {
            got += k;
            if (n >= 0 || got < b.length) continue;
            if (got > 64 << 20) throw new IOException("more than " + got + " bytes");
            b = Arrays.copyOf(b, 2 * got);
        }
        if (got < n) throw new EOFException("they end before " + (at + n));
        return got == b.length ? b : Arrays.copyOf(b, got);
    }
    public final int u8(long at) throws IOException {
        final long block = at / BLOCK * BLOCK;
        final int i = block(block), from = (int) (at - block);
        if (from >= mHas[i]) throw new EOFException("the file ends at " + at);
        return mBlocks[i][from] & 0xFF;
    }
    public final int u16(long at) throws IOException { return u8(at) << 8 | u8(at + 1); }
    public final int u24(long at) throws IOException { return u16(at) << 8 | u8(at + 2); }
    public final int s32(long at) throws IOException { return u16(at) << 16 | u16(at + 2); }
    public final long u32(long at) throws IOException { return s32(at) & 0xFFFFFFFFL; }
    public final long s64(long at) throws IOException { return (long) s32(at) << 32 | u32(at + 4); }
    /** (Of the files that write the lowest byte first.) */
    public final int le16(long at) throws IOException { return u8(at) | u8(at + 1) << 8; }
    public final long le32(long at) throws IOException { return le16(at) | (long) le16(at + 2) << 16; }
    public final long le64(long at) throws IOException { return le32(at) | le32(at + 4) << 32; }
    public final boolean is(long at, String what) throws IOException {
        for (int i = 0; i < what.length(); i++) {
            final long block = (at + i) / BLOCK * BLOCK;
            final int j = block(block), from = (int) (at + i - block);
            if (from >= mHas[j] || (mBlocks[j][from] & 0xFF) != what.charAt(i)) return false;
        }
        return true;
    }
    public final String text(long at, int n) throws IOException { return new String(take(at, n), StandardCharsets.ISO_8859_1); }

    // ---- where they are
    /** A file by its descriptor, which the app may close: a duplicate of it is read. The length -1 or beyond the end: to the end. */
    public static Bytes of(FileDescriptor fd, long from, long length) throws IOException {
        final ParcelFileDescriptor own = ParcelFileDescriptor.dup(fd);
        return new File(new FileInputStream(own.getFileDescriptor()), own, from, length);
    }
    public static Bytes of(String path) throws IOException { return new File(new FileInputStream(path), null, 0, -1); }
    private static final class File extends Bytes {
        private final FileInputStream mIn;
        private final ParcelFileDescriptor mOwn;
        private final FileChannel mFile;
        private final long mFrom, mSize;
        File(FileInputStream in, ParcelFileDescriptor own, long from, long length) throws IOException {
            mIn = in;
            mOwn = own;
            mFile = in.getChannel();
            mFrom = from;
            final long left = mFile.size() - from;
            mSize = length < 0 || length > left ? Math.max(0, left) : length;
        }
        @Override public long size() { return mSize; }
        @Override protected int readAt(long at, byte[] b, int off, int n) throws IOException {
            if (at < 0 || at >= mSize) return -1;
            return mFile.read(ByteBuffer.wrap(b, off, (int) Math.min(n, mSize - at)), mFrom + at);
        }
        @Override public void close() throws IOException { mIn.close(); if (mOwn != null) mOwn.close(); }
    }
    public static Bytes of(final MediaDataSource s) { return of(s, true); }
    /** `closes`: it is closed with these. */
    public static Bytes of(final MediaDataSource s, final boolean closes) {
        return new Bytes() {
            @Override public long size() { try { return s.getSize(); } catch (IOException e) { return -1; } }
            @Override protected int readAt(long at, byte[] b, int off, int n) throws IOException { return s.readAt(at, b, off, n); }
            @Override public void close() throws IOException { if (closes) s.close(); }
        };
    }
    public static Bytes of(byte[] all) {
        return new Bytes() {
            @Override public long size() { return all.length; }
            @Override protected int readAt(long at, byte[] b, int off, int n) {
                if (at < 0 || at >= all.length) return -1;
                final int k = (int) Math.min(n, all.length - at);
                System.arraycopy(all, (int) at, b, off, k);
                return k;
            }
        };
    }
    /** A stream, read on as far as it is asked for and kept; its owner closes it. */
    public static Bytes of(InputStream in) {
        return new Bytes() {
            private byte[] mAll = new byte[BLOCK];
            private int mHave;
            private boolean mEnd;
            @Override public long size() { return mEnd ? mHave : -1; }
            @Override protected int readAt(long at, byte[] b, int off, int n) throws IOException {
                while (!mEnd && mHave < at + n) {
                    if (mHave == mAll.length) { if (mHave > 256 << 20) throw new IOException("a stream of more than " + mHave + " bytes"); mAll = Arrays.copyOf(mAll, 2 * mHave); }
                    final int k = in.read(mAll, mHave, mAll.length - mHave);
                    if (k < 0) mEnd = true; else mHave += k;
                }
                if (at >= mHave) return -1;
                final int k = (int) Math.min(n, mHave - at);
                System.arraycopy(mAll, (int) at, b, off, k);
                return k;
            }
        };
    }
    /** An address, asked for a part at a time; one that gives only the whole is read on from where the last part ended. */
    public static Bytes of(URL url, Map<String, String> headers) throws IOException { return new Web(url, headers, 0); }
    /** The same, asked from a place on the first time. */
    static Bytes of(URL url, Map<String, String> headers, long from) throws IOException { return new Web(url, headers, from); }
    private static final class Web extends Bytes {
        @Override public boolean far() { return true; }
        @Override public URL address() { return mThere; }
        @Override public Map<String, String> headers() { return mHeaders; }
        private final URL mUrl;
        private URL mThere;
        private final Map<String, String> mHeaders;
        private HttpURLConnection mOpen;
        private InputStream mIn;
        private long mNext, mSize = -1;
        Web(URL url, Map<String, String> headers, long from) throws IOException { mUrl = mThere = url; mHeaders = headers; open(from); }
        private void open(long at) throws IOException {
            shut();
            URL url = mUrl;
            HttpURLConnection c;
            int code;
            /* (Sent elsewhere, from http to https too, which HttpURLConnection leaves to its app: a radio station's or a podcast's address often is.) */
            for (int hops = 0;; hops++) {
                c = (HttpURLConnection) url.openConnection();
                if (mHeaders != null) for (Map.Entry<String, String> h : mHeaders.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
                c.setRequestProperty("Range", "bytes=" + at + "-");
                c.setRequestProperty("Accept-Encoding", "identity");
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                code = c.getResponseCode();
                final String to = code == 301 || code == 302 || code == 303 || code == 307 || code == 308 ? c.getHeaderField("Location") : null;
                if (to == null || hops == 10) break;
                c.disconnect();
                url = new URL(url, to);
                if (!url.getProtocol().equals("http") && !url.getProtocol().equals("https")) throw new IOException("the address sends to " + url.getProtocol());
            }
            if (code != 200 && code != 206) { c.disconnect(); throw new IOException("the address answers " + code); }
            synchronized (this) {
                if (mClosed) { c.disconnect(); throw new IOException("closed"); }
                mOpen = c;
            }
            mThere = url;
            mIn = c.getInputStream();
            final long left = c.getContentLengthLong();
            /* (A stream without an end goes on from now, wherever it was: it has no places to go back to.) */
            mNext = code == 206 ? at : left < 0 && mSize < 0 ? at : 0;
            if (left >= 0) mSize = mNext + left;
        }
        @Override public long size() { return mSize; }
        @Override protected int readAt(long at, byte[] b, int off, int n) throws IOException {
            if (mSize >= 0 && at >= mSize) return -1;
            for (int tries = 0;; tries++) {
                try {
                    /* (What is a little further on is read past.) */
                    if (mIn == null || at < mNext || at - mNext > 256 << 10) open(at);
                    while (mNext < at) { final long k = mIn.skip(at - mNext); if (k > 0) mNext += k; else if (mIn.read() < 0) return -1; else mNext++; }
                    final int k = mIn.read(b, off, n);
                    if (k > 0) { mNext += k; return k; }
                    /* (An end before the one it said, as when the network was changed, is none.) */
                    if (k == 0 || mSize < 0 || mNext >= mSize) return k;
                    throw new EOFException("the address broke off at " + mNext + " of " + mSize);
                } catch (IOException e) {
                    /* Asked again from there on, a while later each time: a phone loses its network for a moment often enough. */
                    if (mClosed || tries == 5 || mNext == 0 && mSize < 0) throw e;
                    shut();
                    try { Thread.sleep(200L << tries); } catch (InterruptedException x) { throw e; }
                }
            }
        }
        private volatile boolean mClosed;
        private void shut() {
            final HttpURLConnection c;
            synchronized (this) { c = mOpen; mOpen = null; mIn = null; }
            if (c != null) c.disconnect();
        }
        /** (On any thread: a read under way on another ends with an error.) */
        @Override public void close() { mClosed = true; shut(); }
    }
}

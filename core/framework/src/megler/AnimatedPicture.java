package megler;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * The frames of a GIF or of an animated WebP picture, one after another on one canvas, for android.graphics.drawable.AnimatedImageDrawable
 * and android.graphics.Movie. Windows' decoder gives a GIF's frames as they lie in the file, a part of the picture each, and has no WebP;
 * the core's WebP decoder has no animation: here a GIF is decoded whole, and a WebP's frame handed to the core as a picture of its own.
 *
 * The bytes are somebody else's: what is damaged or cut off ends where it does, and the frame is what was read of it, as in browsers.
 */
public final class AnimatedPicture {
    /** A frame: its place, what is left of it when the next one comes, and where its data are. */
    private static final class Frame {
        int left, top, width, height, duration;
        int disposal;                   /* as GIF numbers it: 2 its place emptied, 3 as it was before the frame; else it stays */
        boolean over = true;            /* laid over what is there; else in its place (WebP) */
        int transparent = -1;
        int[] colors;
        boolean interlaced;
        int at, end;
    }
    private static final int MOST = 1 << 26;            /* pixels of a canvas: 256 MB of them */

    public final boolean gif;
    public final int width, height;
    /** How often it plays again after the first time; -1: for ever. */
    public final int repeats;
    /** Whether nothing of its first frame is empty to the eye; Android's Movie never says so. */
    private final byte[] mData;
    private final ArrayList<Frame> mFrames;
    private int[] mCanvas, mBefore;
    private int mShown = -1;
    private byte[] mIndices;
    private short[] mPrefix;
    private byte[] mSuffix, mStack;

    private AnimatedPicture(byte[] data, boolean gif, int w, int h, int repeats, ArrayList<Frame> frames) {
        mData = data; this.gif = gif; width = w; height = h; this.repeats = repeats; mFrames = frames;
    }

    /** The picture in `data`, where it is one that moves (or, for `still`, a GIF of one frame too); else null. */
    public static AnimatedPicture of(byte[] data, boolean still) {
        AnimatedPicture p;
        try {
            p = data == null || data.length < 14 ? null : data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8' ? gif(data) : webp(data);
        } catch (IndexOutOfBoundsException damaged) {
            return null;
        }
        return p == null || p.mFrames.size() < (still ? 1 : 2) || p.width <= 0 || p.height <= 0 || (long) p.width * p.height > MOST ? null : p;
    }
    public int frames() { return mFrames.size(); }
    /** How long a frame is to be seen, in milliseconds, as the file has it. */
    public int duration(int frame) { return mFrames.get(frame).duration; }
    public String mimeType() { return gif ? "image/gif" : "image/webp"; }

    // ---- the files

    private static int two(byte[] d, int at) { return d[at] & 255 | (d[at + 1] & 255) << 8; }
    private static int three(byte[] d, int at) { return two(d, at) | (d[at + 2] & 255) << 16; }
    private static int four(byte[] d, int at) { return three(d, at) | (d[at + 3] & 255) << 24; }
    private static int[] colors(byte[] d, int at, int count) {
        final int[] c = new int[count];
        for (int i = 0; i < count; i++, at += 3) c[i] = 0xFF000000 | (d[at] & 255) << 16 | (d[at + 1] & 255) << 8 | d[at + 2] & 255;
        return c;
    }
    /* Past the sub-blocks that begin at `at`; the file's end where they are cut off. */
    private static int past(byte[] d, int at) {
        while (at < d.length && d[at] != 0) at += 1 + (d[at] & 255);
        return Math.min(d.length, at + 1);
    }

    private static AnimatedPicture gif(byte[] d) {
        int w = two(d, 6), h = two(d, 8), at = 13, repeats = 0;
        int[] all = null;
        if ((d[10] & 0x80) != 0) {
            final int n = 2 << (d[10] & 7);
            all = colors(d, at, n);
            at += 3 * n;
        }
        final ArrayList<Frame> frames = new ArrayList<>();
        Frame f = new Frame();
        while (at < d.length) {
            final int what = d[at++] & 255;
            if (what == 0x3B) break;
            if (what == 0x21 && at + 1 < d.length) {
                final int label = d[at++] & 255, size = d[at] & 255;
                if (label == 0xF9 && size >= 4 && at + 5 <= d.length) {
                    final int bits = d[at + 1];
                    f.disposal = bits >> 2 & 7;
                    f.duration = 10 * two(d, at + 2);
                    f.transparent = (bits & 1) != 0 ? d[at + 4] & 255 : -1;
                } else if (label == 0xFF && size == 11 && at + 16 <= d.length && d[at + 12] >= 3 && d[at + 13] == 1) {
                    final String who = new String(d, at + 1, 11, java.nio.charset.StandardCharsets.ISO_8859_1);
                    if (who.equals("NETSCAPE2.0") || who.equals("ANIMEXTS1.0")) repeats = two(d, at + 14) == 0 ? -1 : two(d, at + 14);
                }
                at = past(d, at);
            } else if (what == 0x2C && at + 9 < d.length) {
                f.left = two(d, at);
                f.top = two(d, at + 2);
                f.width = two(d, at + 4);
                f.height = two(d, at + 6);
                final int bits = d[at + 8];
                at += 9;
                f.interlaced = (bits & 0x40) != 0;
                f.colors = all;
                if ((bits & 0x80) != 0) {
                    final int n = 2 << (bits & 7);
                    if (at + 3 * n > d.length) break;
                    f.colors = colors(d, at, n);
                    at += 3 * n;
                }
                // (A first frame larger than the picture says it is makes the picture larger.)
                if (frames.isEmpty()) { w = Math.max(w, f.left + f.width); h = Math.max(h, f.top + f.height); }
                f.at = at;
                if (at >= d.length) break;
                at = f.end = past(d, at + 1);
                frames.add(f);
                f = new Frame();
            } else {
                break;                          /* no GIF from here on */
            }
        }
        return new AnimatedPicture(d, true, w, h, repeats, frames);
    }

    private static boolean is(byte[] d, int at, String four) {
        return at + 4 <= d.length && d[at] == four.charAt(0) && d[at + 1] == four.charAt(1) && d[at + 2] == four.charAt(2) && d[at + 3] == four.charAt(3);
    }
    private static AnimatedPicture webp(byte[] d) {
        if (!is(d, 0, "RIFF") || !is(d, 8, "WEBP") || !is(d, 12, "VP8X") || d.length < 30 || (d[20] & 2) == 0) return null;
        final int w = three(d, 24) + 1, h = three(d, 27) + 1;
        int repeats = 0;
        final ArrayList<Frame> frames = new ArrayList<>();
        for (int at = 12; at + 8 <= d.length; ) {
            final int size = four(d, at + 4), from = at + 8, end = size < 0 || size > d.length - from ? d.length : from + size;
            if (is(d, at, "ANIM") && end - from >= 6) {
                final int times = two(d, from + 4);
                repeats = times == 0 ? -1 : times - 1;
            } else if (is(d, at, "ANMF") && end - from > 24) {
                final Frame f = new Frame();
                f.left = 2 * three(d, from);
                f.top = 2 * three(d, from + 3);
                f.width = three(d, from + 6) + 1;
                f.height = three(d, from + 9) + 1;
                f.duration = three(d, from + 12);
                f.disposal = (d[from + 15] & 1) != 0 ? 2 : 0;
                f.over = (d[from + 15] & 2) == 0;
                f.at = from + 16;
                f.end = end;
                frames.add(f);
            }
            if (end == d.length) break;
            at = end + (size & 1);
        }
        return new AnimatedPicture(d, false, w, h, repeats, frames);
    }

    // ---- the frames

    /**
     * The whole picture as it is with that frame, as colours, not multiplied by their alpha: one array, the same each time. The frames before it are drawn first
     * where they have not been.
     */
    public synchronized int[] at(int frame) {
        if (mCanvas == null) mCanvas = new int[width * height];
        if (frame == mShown) return mCanvas;
        if (frame < mShown) mShown = -1;
        while (mShown < frame) {
            if (mShown < 0) Arrays.fill(mCanvas, 0);
            else leave(mFrames.get(mShown));
            final Frame f = mFrames.get(mShown + 1);
            if (f.disposal == 3) {
                if (mBefore == null) mBefore = new int[mCanvas.length];
                System.arraycopy(mCanvas, 0, mBefore, 0, mCanvas.length);
            }
            mShown++;
            try {
                if (gif) drawGif(f);
                else drawWebp(f);
            } catch (IndexOutOfBoundsException damaged) {
                Log.once("a frame of an animated picture is damaged: frame " + mShown + " of " + mFrames.size());
            }
        }
        return mCanvas;
    }
    /**
     * The whole picture with that frame, w x h of it, each colour the mean of what it stands for: for one that is shown much smaller than it is, whose frames
     * are kept as they are shown.
     */
    public synchronized int[] at(int frame, int w, int h) {
        final int[] all = at(frame);
        if (w == width && h == height) return all;
        final int[] to = new int[w * h];
        for (int y = 0; y < h; y++) {
            final int top = (int) ((long) y * height / h), bottom = Math.max(top + 1, (int) ((long) (y + 1) * height / h));
            for (int x = 0; x < w; x++) {
                final int left = (int) ((long) x * width / w);
                to[y * w + x] = mean(all, width, left, top, Math.max(left + 1, (int) ((long) (x + 1) * width / w)) - left, bottom - top);
            }
        }
        return to;
    }
    /** The mean of the colours of w x h pixels from x, y on, each as much as it is there. */
    public static int mean(int[] px, int line, int x, int y, int w, int h) {
        long a = 0, r = 0, g = 0, b = 0;
        for (int j = y; j < y + h; j++) for (int i = j * line + x, end = i + w; i < end; i++) {
            final int c = px[i], k = c >>> 24;
            a += k;
            r += k * (c >> 16 & 255);
            g += k * (c >> 8 & 255);
            b += k * (c & 255);
        }
        return a == 0 ? 0 : (int) ((a + w * h / 2) / (w * h)) << 24 | (int) ((r + a / 2) / a) << 16 | (int) ((g + a / 2) / a) << 8 | (int) ((b + a / 2) / a);
    }
    /** Nothing is asked of it for a while: what it made is let go, and made again from the first frame on when it is. */
    public synchronized void rest() {
        mCanvas = mBefore = null;
        mIndices = null;
        mPrefix = null;
        mSuffix = mStack = null;
        mShown = -1;
    }
    private void leave(Frame f) {
        if (f.disposal == 3) { System.arraycopy(mBefore, 0, mCanvas, 0, mCanvas.length); return; }
        if (f.disposal != 2) return;
        final int right = Math.min(width, f.left + f.width), bottom = Math.min(height, f.top + f.height);
        if (f.left < right) for (int y = f.top; y < bottom; y++) Arrays.fill(mCanvas, y * width + f.left, y * width + right, 0);
    }

    private static final int[] FIRST = { 0, 4, 2, 1 }, STEP = { 8, 8, 4, 2 };
    private void drawGif(Frame f) {
        if ((long) f.width * f.height > MOST || f.width == 0 || f.height == 0) return;
        final int count = f.width * f.height;
        if (mIndices == null || mIndices.length < count) mIndices = new byte[count];
        final int read = lzw(f, mIndices, count);
        final int[] colors = f.colors, to = mCanvas;
        if (colors == null) return;
        final byte[] from = mIndices;
        final int seen = Math.min(f.width, width - f.left);
        int pass = 0, y = 0;
        for (int row = 0, i = 0; row < f.height && i < read; row++, i += f.width) {
            final int line = f.top + (f.interlaced ? y : row);
            if (line < height) {
                int o = line * width + f.left;
                for (int k = i, last = Math.min(read, i + seen); k < last; k++, o++) {
                    final int c = from[k] & 255;
                    if (c != f.transparent && c < colors.length) to[o] = colors[c];
                }
            }
            if (f.interlaced) for (y += STEP[pass]; y >= f.height && pass < 3; ) y = FIRST[++pass];
        }
    }

    /* A frame's colours by their numbers, `count` of them; how many there were. (GIF's LZW: codes of root + 1 to twelve bits, in blocks of up to 255 bytes.) */
    private int lzw(Frame f, byte[] out, int count) {
        final byte[] d = mData;
        int at = f.at;
        final int root = d[at++] & 255;
        if (root < 1 || root > 11) return 0;
        if (mPrefix == null) { mPrefix = new short[4096]; mSuffix = new byte[4096]; mStack = new byte[4098]; }
        final short[] prefix = mPrefix;
        final byte[] suffix = mSuffix, stack = mStack;
        final int clear = 1 << root, stop = clear + 1;
        for (int i = 0; i < clear; i++) suffix[i] = (byte) i;
        int size = root + 1, mask = (1 << size) - 1, next = clear + 2, old = -1, first = 0, bits = 0, have = 0, left = 0, n = 0;
        while (n < count) {
            while (have < size) {
                if (left == 0) {
                    if (at >= f.end || (left = d[at++] & 255) == 0) return n;
                }
                if (at >= f.end) return n;
                bits |= (d[at++] & 255) << have;
                have += 8;
                left--;
            }
            int code = bits & mask;
            bits >>>= size;
            have -= size;
            if (code == clear) {
                size = root + 1;
                mask = (1 << size) - 1;
                next = clear + 2;
                old = -1;
                continue;
            }
            if (code == stop) return n;
            if (old < 0) {
                if (code > clear) return n;
                out[n++] = suffix[code];
                old = first = code;
                continue;
            }
            final int read = code;
            int top = 0;
            if (code >= next) {                 /* the one being made: the last one and its own first colour */
                if (code > next) return n;
                stack[top++] = (byte) first;
                code = old;
            }
            while (code > clear) { stack[top++] = suffix[code]; code = prefix[code]; }
            first = code;
            stack[top++] = (byte) code;
            if (next < 4096) {
                prefix[next] = (short) old;
                suffix[next++] = (byte) first;
                if (next > mask && next < 4096) { size++; mask = (1 << size) - 1; }
            }
            old = read;
            while (top > 0 && n < count) out[n++] = stack[--top];
        }
        return n;
    }

    /* A frame of a WebP as a picture of its own: its chunks with a file's beginning before them. */
    private void drawWebp(Frame f) {
        final int size = f.end - f.at;
        final boolean alpha = is(mData, f.at, "ALPH");
        final int head = alpha ? 30 : 12;
        final byte[] one = new byte[head + size];
        put(one, 0, "RIFF");
        put(one, 4, head - 8 + size);
        put(one, 8, "WEBP");
        if (alpha) {
            put(one, 12, "VP8X");
            put(one, 16, 10);
            put(one, 20, 0x10);
            put(one, 24, f.width - 1 | (f.height - 1 & 255) << 24);
            one[28] = (byte) (f.height - 1 >> 8);
            one[29] = (byte) (f.height - 1 >> 16);
        }
        System.arraycopy(mData, f.at, one, head, size);
        final Bitmap b = BitmapFactory.decodeByteArray(one, 0, one.length);
        if (b == null) { Log.once("a frame of an animated WebP picture could not be read: " + f.width + "x" + f.height + ", " + size + " bytes"); return; }
        final int w = Math.min(b.getWidth(), f.width), h = Math.min(b.getHeight(), Math.min(f.height, height - f.top)), seen = Math.min(w, width - f.left);
        final int[] row = new int[w];
        for (int y = 0; y < h && seen > 0; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            final int to = (f.top + y) * width + f.left;
            if (!f.over) System.arraycopy(row, 0, mCanvas, to, seen);
            else for (int x = 0; x < seen; x++) mCanvas[to + x] = over(row[x], mCanvas[to + x]);
        }
        b.recycle();
    }
    private static void put(byte[] to, int at, String four) { for (int i = 0; i < 4; i++) to[at + i] = (byte) four.charAt(i); }
    private static void put(byte[] to, int at, int v) { for (int i = 0; i < 4; i++) to[at + i] = (byte) (v >> 8 * i); }
    /* A colour over another, neither multiplied by its alpha. */
    static int over(int s, int d) {
        final int a = s >>> 24;
        if (a == 255 || d >>> 24 == 0) return a == 0 ? d : s;
        if (a == 0) return d;
        final int b = ((d >>> 24) * (255 - a) + 127) / 255, all = a + b, half = all / 2;
        return all << 24 | ((s >> 16 & 255) * a + (d >> 16 & 255) * b + half) / all << 16 | ((s >> 8 & 255) * a + (d >> 8 & 255) * b + half) / all << 8
            | ((s & 255) * a + (d & 255) * b + half) / all;
    }

    private static final class Log {
        private static boolean said;
        static void once(String s) { if (!said) { said = true; android.util.Log.w("Megler", s); } }
    }
}

package android.graphics;

/** A GIF as Android's first versions show one: put to a time, and drawn as it is then (megler.AnimatedPicture has its frames). */
public class Movie {
    private final megler.AnimatedPicture mPicture;
    private Bitmap mBitmap;
    private int mTime = -1, mFrame, mDrawn = -1;
    private Movie(megler.AnimatedPicture p) { mPicture = p; }

    /** A GIF's, of one frame too; null for any other picture. */
    public static Movie decodeByteArray(byte[] data, int offset, int length) {
        if ((offset | length) < 0 || offset > data.length - length) throw new ArrayIndexOutOfBoundsException();
        final megler.AnimatedPicture p = megler.AnimatedPicture.of(offset == 0 && length == data.length ? data : java.util.Arrays.copyOfRange(data, offset, offset + length), true);
        return p == null || !p.gif ? null : new Movie(p);
    }
    public static Movie decodeStream(java.io.InputStream in) {
        if (in == null) return null;
        try {
            final byte[] data = ImageDecoder.readAll(in);
            return decodeByteArray(data, 0, data.length);
        } catch (java.io.IOException e) {
            return null;
        }
    }
    public static Movie decodeFile(String path) {
        try (java.io.InputStream in = new java.io.FileInputStream(path)) { return decodeStream(in); } catch (java.io.IOException e) { return null; }
    }
    public int width() { return mPicture.width; }
    public int height() { return mPicture.height; }
    public boolean isOpaque() { return false; }
    /** All its frames' times, in milliseconds, as the file has them: an app that divides by it looks whether it is 0. */
    public int duration() {
        int all = 0;
        for (int i = 0; i < mPicture.frames(); i++) all += mPicture.duration(i);
        return all;
    }
    /** Whether another frame is to be drawn from here on. */
    public boolean setTime(int ms) {
        final int time = Math.min(ms, duration());
        if (time == mTime) return false;
        mTime = time;
        int until = 0;
        for (int i = 0; i < mPicture.frames(); i++) if ((until += mPicture.duration(i)) >= time) { mFrame = i; return mDrawn != i; }
        mFrame = mPicture.frames() - 1;
        return true;
    }
    public void draw(Canvas c, float x, float y) { draw(c, x, y, null); }
    public void draw(Canvas c, float x, float y, Paint p) {
        if (mDrawn != mFrame) {
            // (Another bitmap for each: a frame still being drawn may have the one before.)
            mBitmap = Bitmap.createBitmap(mPicture.width, mPicture.height, Bitmap.Config.ARGB_8888);
            mBitmap.setPixels(mPicture.at(mFrame), 0, mPicture.width, 0, 0, mPicture.width, mPicture.height);
            mDrawn = mFrame;
        }
        c.drawBitmap(mBitmap, x, y, p);
    }
}

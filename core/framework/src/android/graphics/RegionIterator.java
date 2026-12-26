package android.graphics;

/** The rectangles of a region as it was when the iterator was made, from its top to its bottom, each row from the left to the right. */
public class RegionIterator {
    private final int[] mBands;
    private int mBand, mRun;
    public RegionIterator(Region region) { mBands = region.meglerBands(); }

    public final boolean next(Rect r) {
        if (r == null) throw new NullPointerException("The Rect must be provided");
        if (mBand >= mBands.length) return false;
        int at = mBand + 3 + 2 * mRun;
        r.set(mBands[at], mBands[mBand], mBands[at + 1], mBands[mBand + 1]);
        if (++mRun == mBands[mBand + 2]) { mBand += 3 + 2 * mRun; mRun = 0; }
        return true;
    }
}

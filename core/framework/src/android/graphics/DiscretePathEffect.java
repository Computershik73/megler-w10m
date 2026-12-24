package android.graphics;

/** A path cut into straight pieces of about `segmentLength`, whose ends are moved off it by up to `deviation`: a hand-drawn line. */
public class DiscretePathEffect extends PathEffect {
    private static final int MOST = 100000;
    private final float mPiece, mDeviation;
    private int mSeed;

    public DiscretePathEffect(float segmentLength, float deviation) { mPiece = segmentLength; mDeviation = deviation; }

    @Override boolean meglerMake(Path src, Path dst, How how) {
        if (!(mPiece > 0) || Float.isInfinite(mPiece) || Float.isNaN(mDeviation) || Float.isInfinite(mDeviation)) return false;
        boolean fill = how.style == Paint.Style.FILL;
        PathMeasure m = new PathMeasure(src, fill);
        float[] pos = new float[2], tan = new float[2];
        int seed = Math.round(m.getLength());
        mSeed = seed ^ (seed << 16 | seed >>> 16);      /* (The same path is always moved the same way: it does not tremble.) */
        do {
            float length = m.getLength();
            if (!(length > 0)) continue;
            if (mPiece * (fill ? 3 : 2) > length) {
                m.getSegment(0, length, dst, true);     /* too short to be cut */
                continue;
            }
            int n = Math.min(Math.round(length / mPiece), MOST);
            float step = length / n, d = 0;
            if (m.isClosed()) { n--; d = step / 2; }
            for (int i = 0; i <= n; i++) {
                if (!m.getPosTan(d + i * step, pos, tan)) continue;
                mSeed = 1664525 * mSeed + 1013904223;
                float off = (mSeed >> 15) / 65536f * mDeviation, x = pos[0] + tan[1] * off, y = pos[1] - tan[0] * off;
                if (i == 0) dst.moveTo(x, y); else dst.lineTo(x, y);
            }
            if (m.isClosed()) dst.close();
        } while (m.nextContour());
        return true;
    }
}

package android.graphics;

/**
 * A stroked path cut into dashes: `intervals` are the lengths of what is drawn and what is left out, by turns, `phase` how far into them the
 * path begins. A path that is filled is left as it is, as on Android.
 */
public class DashPathEffect extends PathEffect {
    /* More dashes than this of one path are not made (Skia gives up at a million): it is drawn whole. */
    private static final int MOST = 50000;
    private final float[] mIntervals;
    private final float mLength;        /* of all the intervals; 0 where they are not such that dashes can be made */
    private int mFirst;                 /* the interval the path begins in, and how much of it is left there */
    private float mFirstLeft;

    public DashPathEffect(float[] intervals, float phase) {
        if (intervals.length < 2) throw new ArrayIndexOutOfBoundsException();
        mIntervals = intervals.clone();
        float all = 0;
        boolean good = (intervals.length & 1) == 0 && !Float.isNaN(phase) && !Float.isInfinite(phase);
        for (float f : intervals) { good &= f >= 0; all += f; }
        mLength = good && all > 0 && !Float.isInfinite(all) ? all : 0;
        if (mLength > 0) begin(phase);
    }

    /* Where in the intervals a distance is: mFirst and mFirstLeft. */
    private void begin(float phase) {
        phase %= mLength;
        if (phase < 0) phase += mLength;
        mFirstLeft = mIntervals[0];
        for (int i = 0; i < mIntervals.length; i++) {
            if (phase > mIntervals[i] || phase == mIntervals[i] && phase != 0) {
                phase -= mIntervals[i];
            } else {
                mFirst = i;
                mFirstLeft = mIntervals[i] - phase;
                return;
            }
        }
    }

    @Override boolean meglerMake(Path src, Path dst, How how) {
        if (!(mLength > 0) || how.style != Paint.Style.STROKE) return false;
        PathMeasure m = new PathMeasure(src, false);
        float many = 0;
        Path made = new Path();
        float[] range = new float[2];
        do {
            float length = m.getLength(), from = 0, to = length;
            if (!(length > 0)) continue;
            if (how.seen != null && length / mLength > 500 && m.meglerSeen(how.seen, range)) {
                /* (Whole turns of the intervals left out before what is seen of a straight line.) */
                from = (float) Math.floor(range[0] / mLength) * mLength;
                to = range[1];
            }
            many += (to - from) * (mIntervals.length / 2) / mLength;
            if (many > MOST) return false;
            dashes(m, from, to, length, made, how.cap != Paint.Cap.BUTT);
        } while (m.nextContour());
        dst.addPath(made);
        return true;
    }

    private void dashes(PathMeasure m, float from, float to, float length, Path dst, boolean capped) {
        /* A closed contour that begins within a dash begins with that dash's end: it is drawn last, on from the one that comes round to it. */
        boolean closed = m.isClosed(), skip = closed && from == 0, drawn = false;
        int i = mFirst;
        double at = from, d = mFirstLeft;
        while (at < to) {
            drawn = false;
            if ((i & 1) == 0 && !skip) {
                if (d > 0) drawn = m.getSegment((float) at, (float) (at + d), dst, true);
                else if (capped) dot(m, (float) at, dst);
            }
            skip = false;
            at += d;
            if (++i == mIntervals.length) i = 0;
            d = mIntervals[i];
        }
        if (closed && (mFirst & 1) == 0 && to == length && from == 0) m.getSegment(0, mFirstLeft, dst, !drawn);
    }

    /* A dash of no length is its caps alone, a dot: a line too short to see, along the path, for the stroke to put them on. */
    private static void dot(PathMeasure m, float at, Path dst) {
        float[] pos = new float[2], tan = new float[2];
        if (!m.getPosTan(at, pos, tan)) return;
        dst.moveTo(pos[0] - tan[0] * 0.005f, pos[1] - tan[1] * 0.005f);
        dst.lineTo(pos[0] + tan[0] * 0.005f, pos[1] + tan[1] * 0.005f);
    }
}

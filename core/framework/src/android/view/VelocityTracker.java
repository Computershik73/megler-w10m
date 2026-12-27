package android.view;

/**
 * A pointer's speed as Android reckons it (libs/input/VelocityTracker.cpp): of its places in the last 100 ms, twenty at the most, the parabola that fits them
 * best, and its slope at the last one, so that a finger that goes faster and faster is as fast as it was when it let go. It has stopped when nothing was
 * heard of it for 40 ms: a list held still and let go stays where it is. By the coordinates of the event, which who moves the view under the finger offsets.
 *
 * It was the mean over those 100 ms by the places on the screen, a quarter to a half less than Android's for a finger that speeds up -- a fling did not go
 * as far -- and a finger that had rested up to a tenth of a second still threw the list.
 */
public final class VelocityTracker {
    public static final int VELOCITY_TRACKER_STRATEGY_DEFAULT = -1, VELOCITY_TRACKER_STRATEGY_IMPULSE = 0, VELOCITY_TRACKER_STRATEGY_LSQ1 = 1, VELOCITY_TRACKER_STRATEGY_LSQ2 = 2,
        VELOCITY_TRACKER_STRATEGY_LSQ3 = 3, VELOCITY_TRACKER_STRATEGY_WLSQ2_DELTA = 4, VELOCITY_TRACKER_STRATEGY_WLSQ2_CENTRAL = 5, VELOCITY_TRACKER_STRATEGY_WLSQ2_RECENT = 6,
        VELOCITY_TRACKER_STRATEGY_INT1 = 7, VELOCITY_TRACKER_STRATEGY_INT2 = 8, VELOCITY_TRACKER_STRATEGY_LEGACY = 9;
    private static final int HISTORY = 20, HORIZON = 100, STOPPED = 40;      /* places, ms, ms */

    /** A pointer's last places, the oldest first from `first` on, around the end of the arrays. */
    private static final class Trace {
        final long[] t = new long[HISTORY];
        final float[] x = new float[HISTORY], y = new float[HISTORY];
        int first, n;
        void add(long at, float px, float py) {
            /* (Two events of one time are one place: a pointer more brings the others' places again.) */
            if (n > 0 && t[(first + n - 1) % HISTORY] == at) n--;
            if (n == HISTORY) { first = (first + 1) % HISTORY; n--; }
            final int k = (first + n++) % HISTORY;
            t[k] = at;
            x[k] = px;
            y[k] = py;
            while (at - t[first] > HORIZON) { first = (first + 1) % HISTORY; n--; }
        }
        /** In units a second along one axis; 0 of fewer than two places. Of two, the line through them. */
        float speed(float[] of) {
            if (n < 2) return 0;
            final int last = (first + n - 1) % HISTORY;
            if (n == 2) return (of[last] - of[first]) * 1000f / (t[last] - t[first]);
            double sx = 0, sy = 0, sxy = 0, sx2 = 0, sx3 = 0, sx4 = 0, sx2y = 0;
            for (int i = 0; i < n; i++) {
                final int k = (first + i) % HISTORY;
                final double a = (t[k] - t[last]) / 1000.0, a2 = a * a, p = of[k] - of[last];
                sx += a; sy += p; sxy += a * p; sx2 += a2; sx3 += a2 * a; sx4 += a2 * a2; sx2y += a2 * p;
            }
            final double xx = sx2 - sx * sx / n, xy = sxy - sx * sy / n, xx2 = sx3 - sx * sx2 / n, x2y = sx2y - sx2 * sy / n, x2x2 = sx4 - sx2 * sx2 / n, d = xx * x2x2 - xx2 * xx2;
            return d == 0 ? 0 : (float) ((xy * x2x2 - x2y * xx2) / d);
        }
        /** A wheel's (AXIS_SCROLL, whose values are steps and no places), by the work its steps have done. */
        float impulse(float[] steps) {
            double work = 0;
            for (int i = 1; i < n; i++) {
                final int k = (first + i) % HISTORY, before = (first + i - 1) % HISTORY;
                final double was = Math.signum(work) * Math.sqrt(Math.abs(work)) * Math.sqrt(2), v = steps[k] * 1000.0 / (t[k] - t[before]);
                work += (v - was) * Math.abs(v);
                if (i == 1) work *= 0.5;
            }
            return (float) (Math.signum(work) * Math.sqrt(Math.abs(work)) * Math.sqrt(2));
        }
    }

    private final android.util.SparseArray<Trace> mTraces = new android.util.SparseArray<>();
    private Trace mWheel;
    private final android.util.SparseArray<float[]> mSpeeds = new android.util.SparseArray<>();
    private int mPointers, mActive = -1;       /* the pointers seen since the last down, a bit each; the one that is asked about when none is named */
    private long mLast;

    private VelocityTracker() {}
    public static VelocityTracker obtain() { return new VelocityTracker(); }
    public static VelocityTracker obtain(int strategy) { return new VelocityTracker(); }
    public static VelocityTracker obtain(String strategy) { return new VelocityTracker(); }
    public int getStrategyId() { return VELOCITY_TRACKER_STRATEGY_DEFAULT; }
    public void recycle() { clear(); }
    public void clear() { mTraces.clear(); mWheel = null; mSpeeds.clear(); mPointers = 0; mActive = -1; }

    public void addMovement(MotionEvent e) {
        if (e == null) throw new IllegalArgumentException("event must not be null");
        switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN: case MotionEvent.ACTION_HOVER_ENTER: clear(); break;
        case MotionEvent.ACTION_POINTER_DOWN: forget(e.getPointerId(e.getActionIndex())); break;
        case MotionEvent.ACTION_MOVE: case MotionEvent.ACTION_HOVER_MOVE: break;
        case MotionEvent.ACTION_POINTER_UP:
            if ((e.getFlags() & MotionEvent.FLAG_CANCELED) != 0) { forget(e.getPointerId(e.getActionIndex())); return; }
            // (as an up)
        case MotionEvent.ACTION_UP:
            /* (No news of where it was; only of its having rested.) */
            if (e.getEventTime() - mLast > STOPPED) mTraces.clear();
            return;
        case MotionEvent.ACTION_SCROLL: add(e.getEventTime(), e.getPointerId(0), 0, e.getAxisValue(MotionEvent.AXIS_SCROLL), true); return;
        case MotionEvent.ACTION_CANCEL: clear(); return;
        default: return;
        }
        final int n = e.getPointerCount();
        for (int h = 0; h < e.getHistorySize(); h++) for (int i = 0; i < n; i++) add(e.getHistoricalEventTime(h), e.getPointerId(i), e.getHistoricalX(i, h), e.getHistoricalY(i, h), false);
        for (int i = 0; i < n; i++) add(e.getEventTime(), e.getPointerId(i), e.getX(i), e.getY(i), false);
    }
    private void forget(int id) {
        mPointers &= ~(1 << id);
        if (mActive == id) mActive = mPointers != 0 ? Integer.numberOfTrailingZeros(mPointers) : -1;
        mTraces.remove(id);
    }
    private void add(long at, int id, float x, float y, boolean wheel) {
        if ((mPointers & 1 << id) != 0 && at - mLast > STOPPED) { mTraces.clear(); mWheel = null; }
        mLast = at;
        mPointers |= 1 << id;
        if (mActive < 0) mActive = id;
        Trace t = wheel ? mWheel : mTraces.get(id);
        if (t == null) { t = new Trace(); if (wheel) mWheel = t; else mTraces.put(id, t); }
        t.add(at, x, y);
    }

    public void computeCurrentVelocity(int units) { computeCurrentVelocity(units, Float.MAX_VALUE); }
    public void computeCurrentVelocity(int units, float max) {
        mSpeeds.clear();
        for (int i = 0; i < mTraces.size(); i++) {
            final Trace t = mTraces.valueAt(i);
            mSpeeds.put(mTraces.keyAt(i), new float[] { within(t.speed(t.x), units, max), within(t.speed(t.y), units, max) });
        }
        mWheelSpeed = mWheel != null ? within(mWheel.impulse(mWheel.y), units, max) : 0;
    }
    private float mWheelSpeed;
    private static float within(float v, int units, float max) { return Math.max(-max, Math.min(max, v * units / 1000)); }
    public float getXVelocity() { return getXVelocity(mActive); }
    public float getYVelocity() { return getYVelocity(mActive); }
    public float getXVelocity(int id) { return speed(id, 0); }
    public float getYVelocity(int id) { return speed(id, 1); }
    private float speed(int id, int axis) { final float[] v = mSpeeds.get(id == -1 ? mActive : id); return v == null ? 0 : v[axis]; }
    public boolean isAxisSupported(int axis) { return axis == MotionEvent.AXIS_X || axis == MotionEvent.AXIS_Y || axis == MotionEvent.AXIS_SCROLL; }
    public float getAxisVelocity(int axis) { return getAxisVelocity(axis, mActive); }
    public float getAxisVelocity(int axis, int id) { return axis == MotionEvent.AXIS_X ? getXVelocity(id) : axis == MotionEvent.AXIS_Y ? getYVelocity(id) : axis == MotionEvent.AXIS_SCROLL ? mWheelSpeed : 0; }
}

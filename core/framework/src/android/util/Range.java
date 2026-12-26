package android.util;

/** From one value to another, both within it. (What it has in common with another, and what covers both, was itself.) */
public final class Range<T extends Comparable<? super T>> {
    private final T mLower, mUpper;
    public Range(T lower, T upper) {
        if (lower == null) throw new NullPointerException("lower must not be null");
        if (upper == null) throw new NullPointerException("upper must not be null");
        if (lower.compareTo(upper) > 0) throw new IllegalArgumentException("lower must be less than or equal to upper");
        mLower = lower;
        mUpper = upper;
    }
    public static <T extends Comparable<? super T>> Range<T> create(T lower, T upper) { return new Range<>(lower, upper); }
    public T getLower() { return mLower; }
    public T getUpper() { return mUpper; }
    public boolean contains(T v) { return v.compareTo(mLower) >= 0 && v.compareTo(mUpper) <= 0; }
    public boolean contains(Range<T> r) { return r.mLower.compareTo(mLower) >= 0 && r.mUpper.compareTo(mUpper) <= 0; }
    public T clamp(T v) { return v.compareTo(mLower) < 0 ? mLower : v.compareTo(mUpper) > 0 ? mUpper : v; }
    public Range<T> intersect(Range<T> r) { return intersect(r.mLower, r.mUpper); }
    /** What both have; an IllegalArgumentException where that is nothing. */
    public Range<T> intersect(T lower, T upper) {
        final int a = lower.compareTo(mLower), b = upper.compareTo(mUpper);
        return a <= 0 && b >= 0 ? this : create(a <= 0 ? mLower : lower, b >= 0 ? mUpper : upper);
    }
    public Range<T> extend(Range<T> r) { return extend(r.mLower, r.mUpper); }
    public Range<T> extend(T lower, T upper) {
        final int a = lower.compareTo(mLower), b = upper.compareTo(mUpper);
        return a >= 0 && b <= 0 ? this : create(a >= 0 ? mLower : lower, b <= 0 ? mUpper : upper);
    }
    public Range<T> extend(T v) { return extend(v, v); }
    @Override public boolean equals(Object o) { return this == o || o instanceof Range && mLower.equals(((Range<?>) o).mLower) && mUpper.equals(((Range<?>) o).mUpper); }
    @Override public int hashCode() { return 31 * (31 + mLower.hashCode()) + mUpper.hashCode(); }
    @Override public String toString() { return "[" + mLower + ", " + mUpper + "]"; }
}

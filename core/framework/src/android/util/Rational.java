package android.util;

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;

/** A fraction in its lowest terms, below zero by its numerator; 0/0 is not a number, 1/0 and -1/0 are without end; as Android's. */
public final class Rational extends Number implements Comparable<Rational> {
    public static final Rational NaN = new Rational(0, 0), POSITIVE_INFINITY = new Rational(1, 0), NEGATIVE_INFINITY = new Rational(-1, 0), ZERO = new Rational(0, 1);
    private static final long serialVersionUID = 1L;
    private final int mNumerator, mDenominator;
    public Rational(int numerator, int denominator) {
        if (denominator < 0) { numerator = -numerator; denominator = -denominator; }
        if (denominator == 0) { mNumerator = Integer.signum(numerator); mDenominator = 0; }
        else if (numerator == 0) { mNumerator = 0; mDenominator = 1; }
        else { final int by = gcd(numerator, denominator); mNumerator = numerator / by; mDenominator = denominator / by; }
    }
    public int getNumerator() { return mNumerator; }
    public int getDenominator() { return mDenominator; }
    public boolean isNaN() { return mDenominator == 0 && mNumerator == 0; }
    public boolean isInfinite() { return mNumerator != 0 && mDenominator == 0; }
    public boolean isFinite() { return mDenominator != 0; }
    public boolean isZero() { return isFinite() && mNumerator == 0; }
    public static int gcd(int a, int b) { while (b != 0) { final int r = a % b; a = b; b = r; } return Math.abs(a); }
    @Override public double doubleValue() { return (double) mNumerator / mDenominator; }
    @Override public float floatValue() { return (float) mNumerator / mDenominator; }
    public float toFloat() { return floatValue(); }
    /* (Without end, the largest there is; not a number, none.) */
    @Override public int intValue() { return mDenominator != 0 ? mNumerator / mDenominator : mNumerator > 0 ? Integer.MAX_VALUE : mNumerator < 0 ? Integer.MIN_VALUE : 0; }
    @Override public long longValue() { return mDenominator != 0 ? mNumerator / mDenominator : mNumerator > 0 ? Long.MAX_VALUE : mNumerator < 0 ? Long.MIN_VALUE : 0; }
    @Override public short shortValue() { return (short) intValue(); }
    @Override public int compareTo(Rational o) {
        if (equals(o)) return 0;
        if (isNaN()) return 1;
        if (o.isNaN()) return -1;
        if (mDenominator == 0) return mNumerator;
        if (o.mDenominator == 0) return -o.mNumerator;
        return Long.compare((long) mNumerator * o.mDenominator, (long) o.mNumerator * mDenominator);
    }
    @Override public boolean equals(Object o) { return o instanceof Rational && mNumerator == ((Rational) o).mNumerator && mDenominator == ((Rational) o).mDenominator; }
    @Override public int hashCode() { return mDenominator ^ (mNumerator << 16 | mNumerator >>> 16); }
    @Override public String toString() { return isNaN() ? "NaN" : mDenominator != 0 ? mNumerator + "/" + mDenominator : mNumerator > 0 ? "Infinity" : "-Infinity"; }
    /** From "1/2" or "1:2", or what toString gives. */
    public static Rational parseRational(String s) {
        if (s == null) throw new NullPointerException("string must not be null");
        if (s.equals("NaN")) return NaN;
        if (s.equals("Infinity")) return POSITIVE_INFINITY;
        if (s.equals("-Infinity")) return NEGATIVE_INFINITY;
        int at = s.indexOf(':');
        if (at < 0) at = s.indexOf('/');
        if (at < 0) throw new NumberFormatException("Invalid Rational: \"" + s + "\"");
        try { return new Rational(Integer.parseInt(s.substring(0, at)), Integer.parseInt(s.substring(at + 1))); }
        catch (NumberFormatException e) { throw new NumberFormatException("Invalid Rational: \"" + s + "\""); }
    }
    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        in.defaultReadObject();
        if (mDenominator < 0 || mDenominator == 0 && Math.abs(mNumerator) > 1 || mNumerator == 0 && mDenominator > 1 || mDenominator != 0 && mNumerator != 0 && gcd(mNumerator, mDenominator) > 1)
            throw new InvalidObjectException("Rational must be deserialized from a reduced form");
    }
}

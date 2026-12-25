package android.renderscript;

/** Two values of type long. */
public class Long2 {
    public long x;
    public long y;
    public Long2() {}
    public Long2(long a) { x = a; y = a; }
    public Long2(long a, long b) { x = a; y = b; }
    public Long2(Long2 a) { x = a.x; y = a.y; }
    public static Long2 add(Long2 a, long b) { return new Long2(a.x + b, a.y + b); }
    public static Long2 add(Long2 a, Long2 b) { return new Long2(a.x + b.x, a.y + b.y); }
    public static Long2 div(Long2 a, long b) { return new Long2(a.x / b, a.y / b); }
    public static Long2 div(Long2 a, Long2 b) { return new Long2(a.x / b.x, a.y / b.y); }
    public static long dotProduct(Long2 a, Long2 b) { return a.x * b.x + a.y * b.y; }
    public static Long2 mod(Long2 a, long b) { return new Long2(a.x % b, a.y % b); }
    public static Long2 mod(Long2 a, Long2 b) { return new Long2(a.x % b.x, a.y % b.y); }
    public static Long2 mul(Long2 a, long b) { return new Long2(a.x * b, a.y * b); }
    public static Long2 mul(Long2 a, Long2 b) { return new Long2(a.x * b.x, a.y * b.y); }
    public static Long2 sub(Long2 a, long b) { return new Long2(a.x - b, a.y - b); }
    public static Long2 sub(Long2 a, Long2 b) { return new Long2(a.x - b.x, a.y - b.y); }
    public void add(long a) { x = x + a; y = y + a; }
    public void add(Long2 a) { x = x + a.x; y = y + a.y; }
    public void addAt(int a, long b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Long2 a, long b) { x = x + a.x * b; y = y + a.y * b; }
    public void copyTo(long[] a, int b) { a[b + 0] = x; a[b + 1] = y; }
    public void div(long a) { x = x / a; y = y / a; }
    public void div(Long2 a) { x = x / a.x; y = y / a.y; }
    public long dotProduct(Long2 a) { return x * a.x + y * a.y; }
    public long elementSum() { return x + y; }
    public long get(int a) { switch (a) { case 0: return x; case 1: return y; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public long length() { return 2; }
    public void mod(long a) { x = x % a; y = y % a; }
    public void mod(Long2 a) { x = x % a.x; y = y % a.y; }
    public void mul(long a) { x = x * a; y = y * a; }
    public void mul(Long2 a) { x = x * a.x; y = y * a.y; }
    public void negate() { x = -x; y = -y; }
    public void set(Long2 a) { x = a.x; y = a.y; }
    public void setAt(int a, long b) { switch (a) { case 0: x = b; return; case 1: y = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(long a, long b) { x = a; y = b; }
    public void sub(long a) { x = x - a; y = y - a; }
    public void sub(Long2 a) { x = x - a.x; y = y - a.y; }
}

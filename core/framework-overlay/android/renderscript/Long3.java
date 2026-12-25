package android.renderscript;

/** Three values of type long. */
public class Long3 {
    public long x;
    public long y;
    public long z;
    public Long3() {}
    public Long3(long a) { x = a; y = a; z = a; }
    public Long3(long a, long b, long c) { x = a; y = b; z = c; }
    public Long3(Long3 a) { x = a.x; y = a.y; z = a.z; }
    public static Long3 add(Long3 a, long b) { return new Long3(a.x + b, a.y + b, a.z + b); }
    public static Long3 add(Long3 a, Long3 b) { return new Long3(a.x + b.x, a.y + b.y, a.z + b.z); }
    public static Long3 div(Long3 a, long b) { return new Long3(a.x / b, a.y / b, a.z / b); }
    public static Long3 div(Long3 a, Long3 b) { return new Long3(a.x / b.x, a.y / b.y, a.z / b.z); }
    public static long dotProduct(Long3 a, Long3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
    public static Long3 mod(Long3 a, long b) { return new Long3(a.x % b, a.y % b, a.z % b); }
    public static Long3 mod(Long3 a, Long3 b) { return new Long3(a.x % b.x, a.y % b.y, a.z % b.z); }
    public static Long3 mul(Long3 a, long b) { return new Long3(a.x * b, a.y * b, a.z * b); }
    public static Long3 mul(Long3 a, Long3 b) { return new Long3(a.x * b.x, a.y * b.y, a.z * b.z); }
    public static Long3 sub(Long3 a, long b) { return new Long3(a.x - b, a.y - b, a.z - b); }
    public static Long3 sub(Long3 a, Long3 b) { return new Long3(a.x - b.x, a.y - b.y, a.z - b.z); }
    public void add(long a) { x = x + a; y = y + a; z = z + a; }
    public void add(Long3 a) { x = x + a.x; y = y + a.y; z = z + a.z; }
    public void addAt(int a, long b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Long3 a, long b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; }
    public void copyTo(long[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; }
    public void div(long a) { x = x / a; y = y / a; z = z / a; }
    public void div(Long3 a) { x = x / a.x; y = y / a.y; z = z / a.z; }
    public long dotProduct(Long3 a) { return x * a.x + y * a.y + z * a.z; }
    public long elementSum() { return x + y + z; }
    public long get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public long length() { return 3; }
    public void mod(long a) { x = x % a; y = y % a; z = z % a; }
    public void mod(Long3 a) { x = x % a.x; y = y % a.y; z = z % a.z; }
    public void mul(long a) { x = x * a; y = y * a; z = z * a; }
    public void mul(Long3 a) { x = x * a.x; y = y * a.y; z = z * a.z; }
    public void negate() { x = -x; y = -y; z = -z; }
    public void set(Long3 a) { x = a.x; y = a.y; z = a.z; }
    public void setAt(int a, long b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(long a, long b, long c) { x = a; y = b; z = c; }
    public void sub(long a) { x = x - a; y = y - a; z = z - a; }
    public void sub(Long3 a) { x = x - a.x; y = y - a.y; z = z - a.z; }
}

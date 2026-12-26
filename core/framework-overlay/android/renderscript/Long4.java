package android.renderscript;

/** Four values of type long. */
public class Long4 {
    public long x;
    public long y;
    public long z;
    public long w;
    public Long4() {}
    public Long4(long a) { x = a; y = a; z = a; w = a; }
    public Long4(long a, long b, long c, long d) { x = a; y = b; z = c; w = d; }
    public Long4(Long4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public static Long4 add(Long4 a, long b) { return new Long4(a.x + b, a.y + b, a.z + b, a.w + b); }
    public static Long4 add(Long4 a, Long4 b) { return new Long4(a.x + b.x, a.y + b.y, a.z + b.z, a.w + b.w); }
    public static Long4 div(Long4 a, long b) { return new Long4(a.x / b, a.y / b, a.z / b, a.w / b); }
    public static Long4 div(Long4 a, Long4 b) { return new Long4(a.x / b.x, a.y / b.y, a.z / b.z, a.w / b.w); }
    public static long dotProduct(Long4 a, Long4 b) { return a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w; }
    public static Long4 mod(Long4 a, long b) { return new Long4(a.x % b, a.y % b, a.z % b, a.w % b); }
    public static Long4 mod(Long4 a, Long4 b) { return new Long4(a.x % b.x, a.y % b.y, a.z % b.z, a.w % b.w); }
    public static Long4 mul(Long4 a, long b) { return new Long4(a.x * b, a.y * b, a.z * b, a.w * b); }
    public static Long4 mul(Long4 a, Long4 b) { return new Long4(a.x * b.x, a.y * b.y, a.z * b.z, a.w * b.w); }
    public static Long4 sub(Long4 a, long b) { return new Long4(a.x - b, a.y - b, a.z - b, a.w - b); }
    public static Long4 sub(Long4 a, Long4 b) { return new Long4(a.x - b.x, a.y - b.y, a.z - b.z, a.w - b.w); }
    public void add(long a) { x = x + a; y = y + a; z = z + a; w = w + a; }
    public void add(Long4 a) { x = x + a.x; y = y + a.y; z = z + a.z; w = w + a.w; }
    public void addAt(int a, long b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; case 3: w = w + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Long4 a, long b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; w = w + a.w * b; }
    public void copyTo(long[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; a[b + 3] = w; }
    public void div(long a) { x = x / a; y = y / a; z = z / a; w = w / a; }
    public void div(Long4 a) { x = x / a.x; y = y / a.y; z = z / a.z; w = w / a.w; }
    public long dotProduct(Long4 a) { return x * a.x + y * a.y + z * a.z + w * a.w; }
    public long elementSum() { return x + y + z + w; }
    public long get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; case 3: return w; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public long length() { return 4; }
    public void mod(long a) { x = x % a; y = y % a; z = z % a; w = w % a; }
    public void mod(Long4 a) { x = x % a.x; y = y % a.y; z = z % a.z; w = w % a.w; }
    public void mul(long a) { x = x * a; y = y * a; z = z * a; w = w * a; }
    public void mul(Long4 a) { x = x * a.x; y = y * a.y; z = z * a.z; w = w * a.w; }
    public void negate() { x = -x; y = -y; z = -z; w = -w; }
    public void set(Long4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public void setAt(int a, long b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; case 3: w = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(long a, long b, long c, long d) { x = a; y = b; z = c; w = d; }
    public void sub(long a) { x = x - a; y = y - a; z = z - a; w = w - a; }
    public void sub(Long4 a) { x = x - a.x; y = y - a.y; z = z - a.z; w = w - a.w; }
}

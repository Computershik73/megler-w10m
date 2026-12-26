package android.renderscript;

/** Three values of type int. */
public class Int3 {
    public int x;
    public int y;
    public int z;
    public Int3() {}
    public Int3(int a) { x = a; y = a; z = a; }
    public Int3(int a, int b, int c) { x = a; y = b; z = c; }
    public Int3(Int3 a) { x = a.x; y = a.y; z = a.z; }
    public static Int3 add(Int3 a, int b) { return new Int3(a.x + b, a.y + b, a.z + b); }
    public static Int3 add(Int3 a, Int3 b) { return new Int3(a.x + b.x, a.y + b.y, a.z + b.z); }
    public static Int3 div(Int3 a, int b) { return new Int3(a.x / b, a.y / b, a.z / b); }
    public static Int3 div(Int3 a, Int3 b) { return new Int3(a.x / b.x, a.y / b.y, a.z / b.z); }
    public static int dotProduct(Int3 a, Int3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
    public static Int3 mod(Int3 a, int b) { return new Int3(a.x % b, a.y % b, a.z % b); }
    public static Int3 mod(Int3 a, Int3 b) { return new Int3(a.x % b.x, a.y % b.y, a.z % b.z); }
    public static Int3 mul(Int3 a, int b) { return new Int3(a.x * b, a.y * b, a.z * b); }
    public static Int3 mul(Int3 a, Int3 b) { return new Int3(a.x * b.x, a.y * b.y, a.z * b.z); }
    public static Int3 sub(Int3 a, int b) { return new Int3(a.x - b, a.y - b, a.z - b); }
    public static Int3 sub(Int3 a, Int3 b) { return new Int3(a.x - b.x, a.y - b.y, a.z - b.z); }
    public void add(int a) { x = x + a; y = y + a; z = z + a; }
    public void add(Int3 a) { x = x + a.x; y = y + a.y; z = z + a.z; }
    public void addAt(int a, int b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Int3 a, int b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; }
    public void copyTo(int[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; }
    public void div(int a) { x = x / a; y = y / a; z = z / a; }
    public void div(Int3 a) { x = x / a.x; y = y / a.y; z = z / a.z; }
    public int dotProduct(Int3 a) { return x * a.x + y * a.y + z * a.z; }
    public int elementSum() { return x + y + z; }
    public int get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 3; }
    public void mod(int a) { x = x % a; y = y % a; z = z % a; }
    public void mod(Int3 a) { x = x % a.x; y = y % a.y; z = z % a.z; }
    public void mul(int a) { x = x * a; y = y * a; z = z * a; }
    public void mul(Int3 a) { x = x * a.x; y = y * a.y; z = z * a.z; }
    public void negate() { x = -x; y = -y; z = -z; }
    public void set(Int3 a) { x = a.x; y = a.y; z = a.z; }
    public void setAt(int a, int b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(int a, int b, int c) { x = a; y = b; z = c; }
    public void sub(int a) { x = x - a; y = y - a; z = z - a; }
    public void sub(Int3 a) { x = x - a.x; y = y - a.y; z = z - a.z; }
}

package android.renderscript;

/** Four values of type int. */
public class Int4 {
    public int x;
    public int y;
    public int z;
    public int w;
    public Int4() {}
    public Int4(int a) { x = a; y = a; z = a; w = a; }
    public Int4(int a, int b, int c, int d) { x = a; y = b; z = c; w = d; }
    public Int4(Int4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public static Int4 add(Int4 a, int b) { return new Int4(a.x + b, a.y + b, a.z + b, a.w + b); }
    public static Int4 add(Int4 a, Int4 b) { return new Int4(a.x + b.x, a.y + b.y, a.z + b.z, a.w + b.w); }
    public static Int4 div(Int4 a, int b) { return new Int4(a.x / b, a.y / b, a.z / b, a.w / b); }
    public static Int4 div(Int4 a, Int4 b) { return new Int4(a.x / b.x, a.y / b.y, a.z / b.z, a.w / b.w); }
    public static int dotProduct(Int4 a, Int4 b) { return a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w; }
    public static Int4 mod(Int4 a, int b) { return new Int4(a.x % b, a.y % b, a.z % b, a.w % b); }
    public static Int4 mod(Int4 a, Int4 b) { return new Int4(a.x % b.x, a.y % b.y, a.z % b.z, a.w % b.w); }
    public static Int4 mul(Int4 a, int b) { return new Int4(a.x * b, a.y * b, a.z * b, a.w * b); }
    public static Int4 mul(Int4 a, Int4 b) { return new Int4(a.x * b.x, a.y * b.y, a.z * b.z, a.w * b.w); }
    public static Int4 sub(Int4 a, int b) { return new Int4(a.x - b, a.y - b, a.z - b, a.w - b); }
    public static Int4 sub(Int4 a, Int4 b) { return new Int4(a.x - b.x, a.y - b.y, a.z - b.z, a.w - b.w); }
    public void add(int a) { x = x + a; y = y + a; z = z + a; w = w + a; }
    public void add(Int4 a) { x = x + a.x; y = y + a.y; z = z + a.z; w = w + a.w; }
    public void addAt(int a, int b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; case 3: w = w + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Int4 a, int b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; w = w + a.w * b; }
    public void copyTo(int[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; a[b + 3] = w; }
    public void div(int a) { x = x / a; y = y / a; z = z / a; w = w / a; }
    public void div(Int4 a) { x = x / a.x; y = y / a.y; z = z / a.z; w = w / a.w; }
    public int dotProduct(Int4 a) { return x * a.x + y * a.y + z * a.z + w * a.w; }
    public int elementSum() { return x + y + z + w; }
    public int get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; case 3: return w; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 4; }
    public void mod(int a) { x = x % a; y = y % a; z = z % a; w = w % a; }
    public void mod(Int4 a) { x = x % a.x; y = y % a.y; z = z % a.z; w = w % a.w; }
    public void mul(int a) { x = x * a; y = y * a; z = z * a; w = w * a; }
    public void mul(Int4 a) { x = x * a.x; y = y * a.y; z = z * a.z; w = w * a.w; }
    public void negate() { x = -x; y = -y; z = -z; w = -w; }
    public void set(Int4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public void setAt(int a, int b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; case 3: w = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(int a, int b, int c, int d) { x = a; y = b; z = c; w = d; }
    public void sub(int a) { x = x - a; y = y - a; z = z - a; w = w - a; }
    public void sub(Int4 a) { x = x - a.x; y = y - a.y; z = z - a.z; w = w - a.w; }
}

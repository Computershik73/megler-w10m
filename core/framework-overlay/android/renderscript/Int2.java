package android.renderscript;

/** Two values of type int. */
public class Int2 {
    public int x;
    public int y;
    public Int2() {}
    public Int2(int a) { x = a; y = a; }
    public Int2(int a, int b) { x = a; y = b; }
    public Int2(Int2 a) { x = a.x; y = a.y; }
    public static Int2 add(Int2 a, int b) { return new Int2(a.x + b, a.y + b); }
    public static Int2 add(Int2 a, Int2 b) { return new Int2(a.x + b.x, a.y + b.y); }
    public static Int2 div(Int2 a, int b) { return new Int2(a.x / b, a.y / b); }
    public static Int2 div(Int2 a, Int2 b) { return new Int2(a.x / b.x, a.y / b.y); }
    public static int dotProduct(Int2 a, Int2 b) { return a.x * b.x + a.y * b.y; }
    public static Int2 mod(Int2 a, int b) { return new Int2(a.x % b, a.y % b); }
    public static Int2 mod(Int2 a, Int2 b) { return new Int2(a.x % b.x, a.y % b.y); }
    public static Int2 mul(Int2 a, int b) { return new Int2(a.x * b, a.y * b); }
    public static Int2 mul(Int2 a, Int2 b) { return new Int2(a.x * b.x, a.y * b.y); }
    public static Int2 sub(Int2 a, int b) { return new Int2(a.x - b, a.y - b); }
    public static Int2 sub(Int2 a, Int2 b) { return new Int2(a.x - b.x, a.y - b.y); }
    public void add(int a) { x = x + a; y = y + a; }
    public void add(Int2 a) { x = x + a.x; y = y + a.y; }
    public void addAt(int a, int b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Int2 a, int b) { x = x + a.x * b; y = y + a.y * b; }
    public void copyTo(int[] a, int b) { a[b + 0] = x; a[b + 1] = y; }
    public void div(int a) { x = x / a; y = y / a; }
    public void div(Int2 a) { x = x / a.x; y = y / a.y; }
    public int dotProduct(Int2 a) { return x * a.x + y * a.y; }
    public int elementSum() { return x + y; }
    public int get(int a) { switch (a) { case 0: return x; case 1: return y; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 2; }
    public void mod(int a) { x = x % a; y = y % a; }
    public void mod(Int2 a) { x = x % a.x; y = y % a.y; }
    public void mul(int a) { x = x * a; y = y * a; }
    public void mul(Int2 a) { x = x * a.x; y = y * a.y; }
    public void negate() { x = -x; y = -y; }
    public void set(Int2 a) { x = a.x; y = a.y; }
    public void setAt(int a, int b) { switch (a) { case 0: x = b; return; case 1: y = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(int a, int b) { x = a; y = b; }
    public void sub(int a) { x = x - a; y = y - a; }
    public void sub(Int2 a) { x = x - a.x; y = y - a.y; }
}

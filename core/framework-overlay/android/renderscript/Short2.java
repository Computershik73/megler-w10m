package android.renderscript;

/** Two values of type short. */
public class Short2 {
    public short x;
    public short y;
    public Short2() {}
    public Short2(Short2 a) { x = a.x; y = a.y; }
    public Short2(short a) { x = a; y = a; }
    public Short2(short a, short b) { x = a; y = b; }
    public static Short2 add(Short2 a, Short2 b) { return new Short2((short) (a.x + b.x), (short) (a.y + b.y)); }
    public static Short2 add(Short2 a, short b) { return new Short2((short) (a.x + b), (short) (a.y + b)); }
    public static Short2 div(Short2 a, Short2 b) { return new Short2((short) (a.x / b.x), (short) (a.y / b.y)); }
    public static Short2 div(Short2 a, short b) { return new Short2((short) (a.x / b), (short) (a.y / b)); }
    public static short dotProduct(Short2 a, Short2 b) { return (short) (a.x * b.x + a.y * b.y); }
    public static Short2 mod(Short2 a, Short2 b) { return new Short2((short) (a.x % b.x), (short) (a.y % b.y)); }
    public static Short2 mod(Short2 a, short b) { return new Short2((short) (a.x % b), (short) (a.y % b)); }
    public static Short2 mul(Short2 a, Short2 b) { return new Short2((short) (a.x * b.x), (short) (a.y * b.y)); }
    public static Short2 mul(Short2 a, short b) { return new Short2((short) (a.x * b), (short) (a.y * b)); }
    public static Short2 sub(Short2 a, Short2 b) { return new Short2((short) (a.x - b.x), (short) (a.y - b.y)); }
    public static Short2 sub(Short2 a, short b) { return new Short2((short) (a.x - b), (short) (a.y - b)); }
    public void add(Short2 a) { x = (short) (x + a.x); y = (short) (y + a.y); }
    public void add(short a) { x = (short) (x + a); y = (short) (y + a); }
    public void addAt(int a, short b) { switch (a) { case 0: x = (short) (x + b); return; case 1: y = (short) (y + b); return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Short2 a, short b) { x = (short) (x + a.x * b); y = (short) (y + a.y * b); }
    public void copyTo(short[] a, int b) { a[b + 0] = x; a[b + 1] = y; }
    public void div(Short2 a) { x = (short) (x / a.x); y = (short) (y / a.y); }
    public void div(short a) { x = (short) (x / a); y = (short) (y / a); }
    public short dotProduct(Short2 a) { return (short) (x * a.x + y * a.y); }
    public short elementSum() { return (short) (x + y); }
    public short get(int a) { switch (a) { case 0: return x; case 1: return y; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public short length() { return 2; }
    public void mod(Short2 a) { x = (short) (x % a.x); y = (short) (y % a.y); }
    public void mod(short a) { x = (short) (x % a); y = (short) (y % a); }
    public void mul(Short2 a) { x = (short) (x * a.x); y = (short) (y * a.y); }
    public void mul(short a) { x = (short) (x * a); y = (short) (y * a); }
    public void negate() { x = (short) (-x); y = (short) (-y); }
    public void set(Short2 a) { x = a.x; y = a.y; }
    public void setAt(int a, short b) { switch (a) { case 0: x = b; return; case 1: y = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(short a, short b) { x = a; y = b; }
    public void sub(Short2 a) { x = (short) (x - a.x); y = (short) (y - a.y); }
    public void sub(short a) { x = (short) (x - a); y = (short) (y - a); }
}

package android.renderscript;

/** Three values of type short. */
public class Short3 {
    public short x;
    public short y;
    public short z;
    public Short3() {}
    public Short3(Short3 a) { x = a.x; y = a.y; z = a.z; }
    public Short3(short a) { x = a; y = a; z = a; }
    public Short3(short a, short b, short c) { x = a; y = b; z = c; }
    public static Short3 add(Short3 a, Short3 b) { return new Short3((short) (a.x + b.x), (short) (a.y + b.y), (short) (a.z + b.z)); }
    public static Short3 add(Short3 a, short b) { return new Short3((short) (a.x + b), (short) (a.y + b), (short) (a.z + b)); }
    public static Short3 div(Short3 a, Short3 b) { return new Short3((short) (a.x / b.x), (short) (a.y / b.y), (short) (a.z / b.z)); }
    public static Short3 div(Short3 a, short b) { return new Short3((short) (a.x / b), (short) (a.y / b), (short) (a.z / b)); }
    public static short dotProduct(Short3 a, Short3 b) { return (short) (a.x * b.x + a.y * b.y + a.z * b.z); }
    public static Short3 mod(Short3 a, Short3 b) { return new Short3((short) (a.x % b.x), (short) (a.y % b.y), (short) (a.z % b.z)); }
    public static Short3 mod(Short3 a, short b) { return new Short3((short) (a.x % b), (short) (a.y % b), (short) (a.z % b)); }
    public static Short3 mul(Short3 a, Short3 b) { return new Short3((short) (a.x * b.x), (short) (a.y * b.y), (short) (a.z * b.z)); }
    public static Short3 mul(Short3 a, short b) { return new Short3((short) (a.x * b), (short) (a.y * b), (short) (a.z * b)); }
    public static Short3 sub(Short3 a, Short3 b) { return new Short3((short) (a.x - b.x), (short) (a.y - b.y), (short) (a.z - b.z)); }
    public static Short3 sub(Short3 a, short b) { return new Short3((short) (a.x - b), (short) (a.y - b), (short) (a.z - b)); }
    public void add(Short3 a) { x = (short) (x + a.x); y = (short) (y + a.y); z = (short) (z + a.z); }
    public void add(short a) { x = (short) (x + a); y = (short) (y + a); z = (short) (z + a); }
    public void addAt(int a, short b) { switch (a) { case 0: x = (short) (x + b); return; case 1: y = (short) (y + b); return; case 2: z = (short) (z + b); return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Short3 a, short b) { x = (short) (x + a.x * b); y = (short) (y + a.y * b); z = (short) (z + a.z * b); }
    public void copyTo(short[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; }
    public void div(Short3 a) { x = (short) (x / a.x); y = (short) (y / a.y); z = (short) (z / a.z); }
    public void div(short a) { x = (short) (x / a); y = (short) (y / a); z = (short) (z / a); }
    public short dotProduct(Short3 a) { return (short) (x * a.x + y * a.y + z * a.z); }
    public short elementSum() { return (short) (x + y + z); }
    public short get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public short length() { return 3; }
    public void mod(Short3 a) { x = (short) (x % a.x); y = (short) (y % a.y); z = (short) (z % a.z); }
    public void mod(short a) { x = (short) (x % a); y = (short) (y % a); z = (short) (z % a); }
    public void mul(Short3 a) { x = (short) (x * a.x); y = (short) (y * a.y); z = (short) (z * a.z); }
    public void mul(short a) { x = (short) (x * a); y = (short) (y * a); z = (short) (z * a); }
    public void negate() { x = (short) (-x); y = (short) (-y); z = (short) (-z); }
    public void set(Short3 a) { x = a.x; y = a.y; z = a.z; }
    public void setAt(int a, short b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(short a, short b, short c) { x = a; y = b; z = c; }
    public void sub(Short3 a) { x = (short) (x - a.x); y = (short) (y - a.y); z = (short) (z - a.z); }
    public void sub(short a) { x = (short) (x - a); y = (short) (y - a); z = (short) (z - a); }
}

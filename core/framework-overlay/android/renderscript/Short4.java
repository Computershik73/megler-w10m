package android.renderscript;

/** Four values of type short. */
public class Short4 {
    public short x;
    public short y;
    public short z;
    public short w;
    public Short4() {}
    public Short4(Short4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public Short4(short a) { x = a; y = a; z = a; w = a; }
    public Short4(short a, short b, short c, short d) { x = a; y = b; z = c; w = d; }
    public static Short4 add(Short4 a, Short4 b) { return new Short4((short) (a.x + b.x), (short) (a.y + b.y), (short) (a.z + b.z), (short) (a.w + b.w)); }
    public static Short4 add(Short4 a, short b) { return new Short4((short) (a.x + b), (short) (a.y + b), (short) (a.z + b), (short) (a.w + b)); }
    public static Short4 div(Short4 a, Short4 b) { return new Short4((short) (a.x / b.x), (short) (a.y / b.y), (short) (a.z / b.z), (short) (a.w / b.w)); }
    public static Short4 div(Short4 a, short b) { return new Short4((short) (a.x / b), (short) (a.y / b), (short) (a.z / b), (short) (a.w / b)); }
    public static short dotProduct(Short4 a, Short4 b) { return (short) (a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w); }
    public static Short4 mod(Short4 a, Short4 b) { return new Short4((short) (a.x % b.x), (short) (a.y % b.y), (short) (a.z % b.z), (short) (a.w % b.w)); }
    public static Short4 mod(Short4 a, short b) { return new Short4((short) (a.x % b), (short) (a.y % b), (short) (a.z % b), (short) (a.w % b)); }
    public static Short4 mul(Short4 a, Short4 b) { return new Short4((short) (a.x * b.x), (short) (a.y * b.y), (short) (a.z * b.z), (short) (a.w * b.w)); }
    public static Short4 mul(Short4 a, short b) { return new Short4((short) (a.x * b), (short) (a.y * b), (short) (a.z * b), (short) (a.w * b)); }
    public static Short4 sub(Short4 a, Short4 b) { return new Short4((short) (a.x - b.x), (short) (a.y - b.y), (short) (a.z - b.z), (short) (a.w - b.w)); }
    public static Short4 sub(Short4 a, short b) { return new Short4((short) (a.x - b), (short) (a.y - b), (short) (a.z - b), (short) (a.w - b)); }
    public void add(Short4 a) { x = (short) (x + a.x); y = (short) (y + a.y); z = (short) (z + a.z); w = (short) (w + a.w); }
    public void add(short a) { x = (short) (x + a); y = (short) (y + a); z = (short) (z + a); w = (short) (w + a); }
    public void addAt(int a, short b) { switch (a) { case 0: x = (short) (x + b); return; case 1: y = (short) (y + b); return; case 2: z = (short) (z + b); return; case 3: w = (short) (w + b); return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Short4 a, short b) { x = (short) (x + a.x * b); y = (short) (y + a.y * b); z = (short) (z + a.z * b); w = (short) (w + a.w * b); }
    public void copyTo(short[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; a[b + 3] = w; }
    public void div(Short4 a) { x = (short) (x / a.x); y = (short) (y / a.y); z = (short) (z / a.z); w = (short) (w / a.w); }
    public void div(short a) { x = (short) (x / a); y = (short) (y / a); z = (short) (z / a); w = (short) (w / a); }
    public short dotProduct(Short4 a) { return (short) (x * a.x + y * a.y + z * a.z + w * a.w); }
    public short elementSum() { return (short) (x + y + z + w); }
    public short get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; case 3: return w; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public short length() { return 4; }
    public void mod(Short4 a) { x = (short) (x % a.x); y = (short) (y % a.y); z = (short) (z % a.z); w = (short) (w % a.w); }
    public void mod(short a) { x = (short) (x % a); y = (short) (y % a); z = (short) (z % a); w = (short) (w % a); }
    public void mul(Short4 a) { x = (short) (x * a.x); y = (short) (y * a.y); z = (short) (z * a.z); w = (short) (w * a.w); }
    public void mul(short a) { x = (short) (x * a); y = (short) (y * a); z = (short) (z * a); w = (short) (w * a); }
    public void negate() { x = (short) (-x); y = (short) (-y); z = (short) (-z); w = (short) (-w); }
    public void set(Short4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public void setAt(int a, short b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; case 3: w = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(short a, short b, short c, short d) { x = a; y = b; z = c; w = d; }
    public void sub(Short4 a) { x = (short) (x - a.x); y = (short) (y - a.y); z = (short) (z - a.z); w = (short) (w - a.w); }
    public void sub(short a) { x = (short) (x - a); y = (short) (y - a); z = (short) (z - a); w = (short) (w - a); }
}

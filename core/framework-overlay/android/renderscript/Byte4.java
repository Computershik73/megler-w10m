package android.renderscript;

/** Four values of type byte. */
public class Byte4 {
    public byte x;
    public byte y;
    public byte z;
    public byte w;
    public Byte4() {}
    public Byte4(byte a, byte b, byte c, byte d) { x = a; y = b; z = c; w = d; }
    public Byte4(Byte4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public static Byte4 add(Byte4 a, byte b) { return new Byte4((byte) (a.x + b), (byte) (a.y + b), (byte) (a.z + b), (byte) (a.w + b)); }
    public static Byte4 add(Byte4 a, Byte4 b) { return new Byte4((byte) (a.x + b.x), (byte) (a.y + b.y), (byte) (a.z + b.z), (byte) (a.w + b.w)); }
    public static Byte4 div(Byte4 a, byte b) { return new Byte4((byte) (a.x / b), (byte) (a.y / b), (byte) (a.z / b), (byte) (a.w / b)); }
    public static Byte4 div(Byte4 a, Byte4 b) { return new Byte4((byte) (a.x / b.x), (byte) (a.y / b.y), (byte) (a.z / b.z), (byte) (a.w / b.w)); }
    public static byte dotProduct(Byte4 a, Byte4 b) { return (byte) (a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w); }
    public static Byte4 mul(Byte4 a, byte b) { return new Byte4((byte) (a.x * b), (byte) (a.y * b), (byte) (a.z * b), (byte) (a.w * b)); }
    public static Byte4 mul(Byte4 a, Byte4 b) { return new Byte4((byte) (a.x * b.x), (byte) (a.y * b.y), (byte) (a.z * b.z), (byte) (a.w * b.w)); }
    public static Byte4 sub(Byte4 a, byte b) { return new Byte4((byte) (a.x - b), (byte) (a.y - b), (byte) (a.z - b), (byte) (a.w - b)); }
    public static Byte4 sub(Byte4 a, Byte4 b) { return new Byte4((byte) (a.x - b.x), (byte) (a.y - b.y), (byte) (a.z - b.z), (byte) (a.w - b.w)); }
    public void add(byte a) { x = (byte) (x + a); y = (byte) (y + a); z = (byte) (z + a); w = (byte) (w + a); }
    public void add(Byte4 a) { x = (byte) (x + a.x); y = (byte) (y + a.y); z = (byte) (z + a.z); w = (byte) (w + a.w); }
    public void addAt(int a, byte b) { switch (a) { case 0: x = (byte) (x + b); return; case 1: y = (byte) (y + b); return; case 2: z = (byte) (z + b); return; case 3: w = (byte) (w + b); return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Byte4 a, byte b) { x = (byte) (x + a.x * b); y = (byte) (y + a.y * b); z = (byte) (z + a.z * b); w = (byte) (w + a.w * b); }
    public void copyTo(byte[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; a[b + 3] = w; }
    public void div(byte a) { x = (byte) (x / a); y = (byte) (y / a); z = (byte) (z / a); w = (byte) (w / a); }
    public void div(Byte4 a) { x = (byte) (x / a.x); y = (byte) (y / a.y); z = (byte) (z / a.z); w = (byte) (w / a.w); }
    public byte dotProduct(Byte4 a) { return (byte) (x * a.x + y * a.y + z * a.z + w * a.w); }
    public byte elementSum() { return (byte) (x + y + z + w); }
    public byte get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; case 3: return w; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public byte length() { return 4; }
    public void mul(byte a) { x = (byte) (x * a); y = (byte) (y * a); z = (byte) (z * a); w = (byte) (w * a); }
    public void mul(Byte4 a) { x = (byte) (x * a.x); y = (byte) (y * a.y); z = (byte) (z * a.z); w = (byte) (w * a.w); }
    public void negate() { x = (byte) (-x); y = (byte) (-y); z = (byte) (-z); w = (byte) (-w); }
    public void set(Byte4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public void setAt(int a, byte b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; case 3: w = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(byte a, byte b, byte c, byte d) { x = a; y = b; z = c; w = d; }
    public void sub(byte a) { x = (byte) (x - a); y = (byte) (y - a); z = (byte) (z - a); w = (byte) (w - a); }
    public void sub(Byte4 a) { x = (byte) (x - a.x); y = (byte) (y - a.y); z = (byte) (z - a.z); w = (byte) (w - a.w); }
}

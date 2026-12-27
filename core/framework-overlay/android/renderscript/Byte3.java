package android.renderscript;

/** Three values of type byte. */
public class Byte3 {
    public byte x;
    public byte y;
    public byte z;
    public Byte3() {}
    public Byte3(byte a, byte b, byte c) { x = a; y = b; z = c; }
    public Byte3(Byte3 a) { x = a.x; y = a.y; z = a.z; }
    public static Byte3 add(Byte3 a, byte b) { return new Byte3((byte) (a.x + b), (byte) (a.y + b), (byte) (a.z + b)); }
    public static Byte3 add(Byte3 a, Byte3 b) { return new Byte3((byte) (a.x + b.x), (byte) (a.y + b.y), (byte) (a.z + b.z)); }
    public static Byte3 div(Byte3 a, byte b) { return new Byte3((byte) (a.x / b), (byte) (a.y / b), (byte) (a.z / b)); }
    public static Byte3 div(Byte3 a, Byte3 b) { return new Byte3((byte) (a.x / b.x), (byte) (a.y / b.y), (byte) (a.z / b.z)); }
    public static byte dotProduct(Byte3 a, Byte3 b) { return (byte) (a.x * b.x + a.y * b.y + a.z * b.z); }
    public static Byte3 mul(Byte3 a, byte b) { return new Byte3((byte) (a.x * b), (byte) (a.y * b), (byte) (a.z * b)); }
    public static Byte3 mul(Byte3 a, Byte3 b) { return new Byte3((byte) (a.x * b.x), (byte) (a.y * b.y), (byte) (a.z * b.z)); }
    public static Byte3 sub(Byte3 a, byte b) { return new Byte3((byte) (a.x - b), (byte) (a.y - b), (byte) (a.z - b)); }
    public static Byte3 sub(Byte3 a, Byte3 b) { return new Byte3((byte) (a.x - b.x), (byte) (a.y - b.y), (byte) (a.z - b.z)); }
    public void add(byte a) { x = (byte) (x + a); y = (byte) (y + a); z = (byte) (z + a); }
    public void add(Byte3 a) { x = (byte) (x + a.x); y = (byte) (y + a.y); z = (byte) (z + a.z); }
    public void addAt(int a, byte b) { switch (a) { case 0: x = (byte) (x + b); return; case 1: y = (byte) (y + b); return; case 2: z = (byte) (z + b); return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Byte3 a, byte b) { x = (byte) (x + a.x * b); y = (byte) (y + a.y * b); z = (byte) (z + a.z * b); }
    public void copyTo(byte[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; }
    public void div(byte a) { x = (byte) (x / a); y = (byte) (y / a); z = (byte) (z / a); }
    public void div(Byte3 a) { x = (byte) (x / a.x); y = (byte) (y / a.y); z = (byte) (z / a.z); }
    public byte dotProduct(Byte3 a) { return (byte) (x * a.x + y * a.y + z * a.z); }
    public byte elementSum() { return (byte) (x + y + z); }
    public byte get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public byte length() { return 3; }
    public void mul(byte a) { x = (byte) (x * a); y = (byte) (y * a); z = (byte) (z * a); }
    public void mul(Byte3 a) { x = (byte) (x * a.x); y = (byte) (y * a.y); z = (byte) (z * a.z); }
    public void negate() { x = (byte) (-x); y = (byte) (-y); z = (byte) (-z); }
    public void set(Byte3 a) { x = a.x; y = a.y; z = a.z; }
    public void setAt(int a, byte b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(byte a, byte b, byte c) { x = a; y = b; z = c; }
    public void sub(byte a) { x = (byte) (x - a); y = (byte) (y - a); z = (byte) (z - a); }
    public void sub(Byte3 a) { x = (byte) (x - a.x); y = (byte) (y - a.y); z = (byte) (z - a.z); }
}

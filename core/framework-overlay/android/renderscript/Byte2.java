package android.renderscript;

/** Two values of type byte. */
public class Byte2 {
    public byte x;
    public byte y;
    public Byte2() {}
    public Byte2(byte a, byte b) { x = a; y = b; }
    public Byte2(Byte2 a) { x = a.x; y = a.y; }
    public static Byte2 add(Byte2 a, byte b) { return new Byte2((byte) (a.x + b), (byte) (a.y + b)); }
    public static Byte2 add(Byte2 a, Byte2 b) { return new Byte2((byte) (a.x + b.x), (byte) (a.y + b.y)); }
    public static Byte2 div(Byte2 a, byte b) { return new Byte2((byte) (a.x / b), (byte) (a.y / b)); }
    public static Byte2 div(Byte2 a, Byte2 b) { return new Byte2((byte) (a.x / b.x), (byte) (a.y / b.y)); }
    public static byte dotProduct(Byte2 a, Byte2 b) { return (byte) (a.x * b.x + a.y * b.y); }
    public static Byte2 mul(Byte2 a, byte b) { return new Byte2((byte) (a.x * b), (byte) (a.y * b)); }
    public static Byte2 mul(Byte2 a, Byte2 b) { return new Byte2((byte) (a.x * b.x), (byte) (a.y * b.y)); }
    public static Byte2 sub(Byte2 a, byte b) { return new Byte2((byte) (a.x - b), (byte) (a.y - b)); }
    public static Byte2 sub(Byte2 a, Byte2 b) { return new Byte2((byte) (a.x - b.x), (byte) (a.y - b.y)); }
    public void add(byte a) { x = (byte) (x + a); y = (byte) (y + a); }
    public void add(Byte2 a) { x = (byte) (x + a.x); y = (byte) (y + a.y); }
    public void addAt(int a, byte b) { switch (a) { case 0: x = (byte) (x + b); return; case 1: y = (byte) (y + b); return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Byte2 a, byte b) { x = (byte) (x + a.x * b); y = (byte) (y + a.y * b); }
    public void copyTo(byte[] a, int b) { a[b + 0] = x; a[b + 1] = y; }
    public void div(byte a) { x = (byte) (x / a); y = (byte) (y / a); }
    public void div(Byte2 a) { x = (byte) (x / a.x); y = (byte) (y / a.y); }
    public byte dotProduct(Byte2 a) { return (byte) (x * a.x + y * a.y); }
    public byte elementSum() { return (byte) (x + y); }
    public byte get(int a) { switch (a) { case 0: return x; case 1: return y; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public byte length() { return 2; }
    public void mul(byte a) { x = (byte) (x * a); y = (byte) (y * a); }
    public void mul(Byte2 a) { x = (byte) (x * a.x); y = (byte) (y * a.y); }
    public void negate() { x = (byte) (-x); y = (byte) (-y); }
    public void set(Byte2 a) { x = a.x; y = a.y; }
    public void setAt(int a, byte b) { switch (a) { case 0: x = b; return; case 1: y = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(byte a, byte b) { x = a; y = b; }
    public void sub(byte a) { x = (byte) (x - a); y = (byte) (y - a); }
    public void sub(Byte2 a) { x = (byte) (x - a.x); y = (byte) (y - a.y); }
}

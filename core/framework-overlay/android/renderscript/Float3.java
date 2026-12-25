package android.renderscript;

/** Three values of type float. */
public class Float3 {
    public float x;
    public float y;
    public float z;
    public Float3() {}
    public Float3(float a, float b, float c) { x = a; y = b; z = c; }
    public Float3(Float3 a) { x = a.x; y = a.y; z = a.z; }
    public static Float3 add(Float3 a, float b) { return new Float3(a.x + b, a.y + b, a.z + b); }
    public static Float3 add(Float3 a, Float3 b) { return new Float3(a.x + b.x, a.y + b.y, a.z + b.z); }
    public static Float3 div(Float3 a, float b) { return new Float3(a.x / b, a.y / b, a.z / b); }
    public static Float3 div(Float3 a, Float3 b) { return new Float3(a.x / b.x, a.y / b.y, a.z / b.z); }
    public static java.lang.Float dotProduct(Float3 a, Float3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
    public static Float3 mul(Float3 a, float b) { return new Float3(a.x * b, a.y * b, a.z * b); }
    public static Float3 mul(Float3 a, Float3 b) { return new Float3(a.x * b.x, a.y * b.y, a.z * b.z); }
    public static Float3 sub(Float3 a, float b) { return new Float3(a.x - b, a.y - b, a.z - b); }
    public static Float3 sub(Float3 a, Float3 b) { return new Float3(a.x - b.x, a.y - b.y, a.z - b.z); }
    public void add(float a) { x = x + a; y = y + a; z = z + a; }
    public void add(Float3 a) { x = x + a.x; y = y + a.y; z = z + a.z; }
    public void addAt(int a, float b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Float3 a, float b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; }
    public void copyTo(float[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; }
    public void div(float a) { x = x / a; y = y / a; z = z / a; }
    public void div(Float3 a) { x = x / a.x; y = y / a.y; z = z / a.z; }
    public java.lang.Float dotProduct(Float3 a) { return x * a.x + y * a.y + z * a.z; }
    public java.lang.Float elementSum() { return x + y + z; }
    public float get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 3; }
    public void mul(float a) { x = x * a; y = y * a; z = z * a; }
    public void mul(Float3 a) { x = x * a.x; y = y * a.y; z = z * a.z; }
    public void negate() { x = -x; y = -y; z = -z; }
    public void set(Float3 a) { x = a.x; y = a.y; z = a.z; }
    public void setAt(int a, float b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(float a, float b, float c) { x = a; y = b; z = c; }
    public void sub(float a) { x = x - a; y = y - a; z = z - a; }
    public void sub(Float3 a) { x = x - a.x; y = y - a.y; z = z - a.z; }
}

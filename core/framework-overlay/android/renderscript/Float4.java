package android.renderscript;

/** Four values of type float. */
public class Float4 {
    public float x;
    public float y;
    public float z;
    public float w;
    public Float4() {}
    public Float4(float a, float b, float c, float d) { x = a; y = b; z = c; w = d; }
    public Float4(Float4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public static Float4 add(Float4 a, float b) { return new Float4(a.x + b, a.y + b, a.z + b, a.w + b); }
    public static Float4 add(Float4 a, Float4 b) { return new Float4(a.x + b.x, a.y + b.y, a.z + b.z, a.w + b.w); }
    public static Float4 div(Float4 a, float b) { return new Float4(a.x / b, a.y / b, a.z / b, a.w / b); }
    public static Float4 div(Float4 a, Float4 b) { return new Float4(a.x / b.x, a.y / b.y, a.z / b.z, a.w / b.w); }
    public static float dotProduct(Float4 a, Float4 b) { return a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w; }
    public static Float4 mul(Float4 a, float b) { return new Float4(a.x * b, a.y * b, a.z * b, a.w * b); }
    public static Float4 mul(Float4 a, Float4 b) { return new Float4(a.x * b.x, a.y * b.y, a.z * b.z, a.w * b.w); }
    public static Float4 sub(Float4 a, float b) { return new Float4(a.x - b, a.y - b, a.z - b, a.w - b); }
    public static Float4 sub(Float4 a, Float4 b) { return new Float4(a.x - b.x, a.y - b.y, a.z - b.z, a.w - b.w); }
    public void add(float a) { x = x + a; y = y + a; z = z + a; w = w + a; }
    public void add(Float4 a) { x = x + a.x; y = y + a.y; z = z + a.z; w = w + a.w; }
    public void addAt(int a, float b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; case 3: w = w + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Float4 a, float b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; w = w + a.w * b; }
    public void copyTo(float[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; a[b + 3] = w; }
    public void div(float a) { x = x / a; y = y / a; z = z / a; w = w / a; }
    public void div(Float4 a) { x = x / a.x; y = y / a.y; z = z / a.z; w = w / a.w; }
    public float dotProduct(Float4 a) { return x * a.x + y * a.y + z * a.z + w * a.w; }
    public float elementSum() { return x + y + z + w; }
    public float get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; case 3: return w; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 4; }
    public void mul(float a) { x = x * a; y = y * a; z = z * a; w = w * a; }
    public void mul(Float4 a) { x = x * a.x; y = y * a.y; z = z * a.z; w = w * a.w; }
    public void negate() { x = -x; y = -y; z = -z; w = -w; }
    public void set(Float4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public void setAt(int a, float b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; case 3: w = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(float a, float b, float c, float d) { x = a; y = b; z = c; w = d; }
    public void sub(float a) { x = x - a; y = y - a; z = z - a; w = w - a; }
    public void sub(Float4 a) { x = x - a.x; y = y - a.y; z = z - a.z; w = w - a.w; }
}

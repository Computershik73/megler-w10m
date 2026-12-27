package android.renderscript;

/** Two values of type float. */
public class Float2 {
    public float x;
    public float y;
    public Float2() {}
    public Float2(float a, float b) { x = a; y = b; }
    public Float2(Float2 a) { x = a.x; y = a.y; }
    public static Float2 add(Float2 a, float b) { return new Float2(a.x + b, a.y + b); }
    public static Float2 add(Float2 a, Float2 b) { return new Float2(a.x + b.x, a.y + b.y); }
    public static Float2 div(Float2 a, float b) { return new Float2(a.x / b, a.y / b); }
    public static Float2 div(Float2 a, Float2 b) { return new Float2(a.x / b.x, a.y / b.y); }
    public static float dotProduct(Float2 a, Float2 b) { return a.x * b.x + a.y * b.y; }
    public static Float2 mul(Float2 a, float b) { return new Float2(a.x * b, a.y * b); }
    public static Float2 mul(Float2 a, Float2 b) { return new Float2(a.x * b.x, a.y * b.y); }
    public static Float2 sub(Float2 a, float b) { return new Float2(a.x - b, a.y - b); }
    public static Float2 sub(Float2 a, Float2 b) { return new Float2(a.x - b.x, a.y - b.y); }
    public void add(float a) { x = x + a; y = y + a; }
    public void add(Float2 a) { x = x + a.x; y = y + a.y; }
    public void addAt(int a, float b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Float2 a, float b) { x = x + a.x * b; y = y + a.y * b; }
    public void copyTo(float[] a, int b) { a[b + 0] = x; a[b + 1] = y; }
    public void div(float a) { x = x / a; y = y / a; }
    public void div(Float2 a) { x = x / a.x; y = y / a.y; }
    public float dotProduct(Float2 a) { return x * a.x + y * a.y; }
    public float elementSum() { return x + y; }
    public float get(int a) { switch (a) { case 0: return x; case 1: return y; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 2; }
    public void mul(float a) { x = x * a; y = y * a; }
    public void mul(Float2 a) { x = x * a.x; y = y * a.y; }
    public void negate() { x = -x; y = -y; }
    public void set(Float2 a) { x = a.x; y = a.y; }
    public void setAt(int a, float b) { switch (a) { case 0: x = b; return; case 1: y = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(float a, float b) { x = a; y = b; }
    public void sub(float a) { x = x - a; y = y - a; }
    public void sub(Float2 a) { x = x - a.x; y = y - a.y; }
}

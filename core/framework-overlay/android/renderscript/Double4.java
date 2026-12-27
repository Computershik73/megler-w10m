package android.renderscript;

/** Four values of type double. */
public class Double4 {
    public double x;
    public double y;
    public double z;
    public double w;
    public Double4() {}
    public Double4(double a, double b, double c, double d) { x = a; y = b; z = c; w = d; }
    public Double4(Double4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public static Double4 add(Double4 a, double b) { return new Double4(a.x + b, a.y + b, a.z + b, a.w + b); }
    public static Double4 add(Double4 a, Double4 b) { return new Double4(a.x + b.x, a.y + b.y, a.z + b.z, a.w + b.w); }
    public static Double4 div(Double4 a, double b) { return new Double4(a.x / b, a.y / b, a.z / b, a.w / b); }
    public static Double4 div(Double4 a, Double4 b) { return new Double4(a.x / b.x, a.y / b.y, a.z / b.z, a.w / b.w); }
    public static double dotProduct(Double4 a, Double4 b) { return a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w; }
    public static Double4 mul(Double4 a, double b) { return new Double4(a.x * b, a.y * b, a.z * b, a.w * b); }
    public static Double4 mul(Double4 a, Double4 b) { return new Double4(a.x * b.x, a.y * b.y, a.z * b.z, a.w * b.w); }
    public static Double4 sub(Double4 a, double b) { return new Double4(a.x - b, a.y - b, a.z - b, a.w - b); }
    public static Double4 sub(Double4 a, Double4 b) { return new Double4(a.x - b.x, a.y - b.y, a.z - b.z, a.w - b.w); }
    public void add(double a) { x = x + a; y = y + a; z = z + a; w = w + a; }
    public void add(Double4 a) { x = x + a.x; y = y + a.y; z = z + a.z; w = w + a.w; }
    public void addAt(int a, double b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; case 3: w = w + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Double4 a, double b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; w = w + a.w * b; }
    public void copyTo(double[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; a[b + 3] = w; }
    public void div(double a) { x = x / a; y = y / a; z = z / a; w = w / a; }
    public void div(Double4 a) { x = x / a.x; y = y / a.y; z = z / a.z; w = w / a.w; }
    public double dotProduct(Double4 a) { return x * a.x + y * a.y + z * a.z + w * a.w; }
    public double elementSum() { return x + y + z + w; }
    public double get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; case 3: return w; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 4; }
    public void mul(double a) { x = x * a; y = y * a; z = z * a; w = w * a; }
    public void mul(Double4 a) { x = x * a.x; y = y * a.y; z = z * a.z; w = w * a.w; }
    public void negate() { x = -x; y = -y; z = -z; w = -w; }
    public void set(Double4 a) { x = a.x; y = a.y; z = a.z; w = a.w; }
    public void setAt(int a, double b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; case 3: w = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(double a, double b, double c, double d) { x = a; y = b; z = c; w = d; }
    public void sub(double a) { x = x - a; y = y - a; z = z - a; w = w - a; }
    public void sub(Double4 a) { x = x - a.x; y = y - a.y; z = z - a.z; w = w - a.w; }
}

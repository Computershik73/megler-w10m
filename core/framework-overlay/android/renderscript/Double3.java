package android.renderscript;

/** Three values of type double. */
public class Double3 {
    public double x;
    public double y;
    public double z;
    public Double3() {}
    public Double3(double a, double b, double c) { x = a; y = b; z = c; }
    public Double3(Double3 a) { x = a.x; y = a.y; z = a.z; }
    public static Double3 add(Double3 a, double b) { return new Double3(a.x + b, a.y + b, a.z + b); }
    public static Double3 add(Double3 a, Double3 b) { return new Double3(a.x + b.x, a.y + b.y, a.z + b.z); }
    public static Double3 div(Double3 a, double b) { return new Double3(a.x / b, a.y / b, a.z / b); }
    public static Double3 div(Double3 a, Double3 b) { return new Double3(a.x / b.x, a.y / b.y, a.z / b.z); }
    public static double dotProduct(Double3 a, Double3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
    public static Double3 mul(Double3 a, double b) { return new Double3(a.x * b, a.y * b, a.z * b); }
    public static Double3 mul(Double3 a, Double3 b) { return new Double3(a.x * b.x, a.y * b.y, a.z * b.z); }
    public static Double3 sub(Double3 a, double b) { return new Double3(a.x - b, a.y - b, a.z - b); }
    public static Double3 sub(Double3 a, Double3 b) { return new Double3(a.x - b.x, a.y - b.y, a.z - b.z); }
    public void add(double a) { x = x + a; y = y + a; z = z + a; }
    public void add(Double3 a) { x = x + a.x; y = y + a.y; z = z + a.z; }
    public void addAt(int a, double b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; case 2: z = z + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Double3 a, double b) { x = x + a.x * b; y = y + a.y * b; z = z + a.z * b; }
    public void copyTo(double[] a, int b) { a[b + 0] = x; a[b + 1] = y; a[b + 2] = z; }
    public void div(double a) { x = x / a; y = y / a; z = z / a; }
    public void div(Double3 a) { x = x / a.x; y = y / a.y; z = z / a.z; }
    public double dotProduct(Double3 a) { return x * a.x + y * a.y + z * a.z; }
    public double elementSum() { return x + y + z; }
    public double get(int a) { switch (a) { case 0: return x; case 1: return y; case 2: return z; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 3; }
    public void mul(double a) { x = x * a; y = y * a; z = z * a; }
    public void mul(Double3 a) { x = x * a.x; y = y * a.y; z = z * a.z; }
    public void negate() { x = -x; y = -y; z = -z; }
    public void set(Double3 a) { x = a.x; y = a.y; z = a.z; }
    public void setAt(int a, double b) { switch (a) { case 0: x = b; return; case 1: y = b; return; case 2: z = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(double a, double b, double c) { x = a; y = b; z = c; }
    public void sub(double a) { x = x - a; y = y - a; z = z - a; }
    public void sub(Double3 a) { x = x - a.x; y = y - a.y; z = z - a.z; }
}

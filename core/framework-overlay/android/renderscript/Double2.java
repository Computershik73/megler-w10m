package android.renderscript;

/** Two values of type double. */
public class Double2 {
    public double x;
    public double y;
    public Double2() {}
    public Double2(double a, double b) { x = a; y = b; }
    public Double2(Double2 a) { x = a.x; y = a.y; }
    public static Double2 add(Double2 a, double b) { return new Double2(a.x + b, a.y + b); }
    public static Double2 add(Double2 a, Double2 b) { return new Double2(a.x + b.x, a.y + b.y); }
    public static Double2 div(Double2 a, double b) { return new Double2(a.x / b, a.y / b); }
    public static Double2 div(Double2 a, Double2 b) { return new Double2(a.x / b.x, a.y / b.y); }
    public static java.lang.Double dotProduct(Double2 a, Double2 b) { return a.x * b.x + a.y * b.y; }
    public static Double2 mul(Double2 a, double b) { return new Double2(a.x * b, a.y * b); }
    public static Double2 mul(Double2 a, Double2 b) { return new Double2(a.x * b.x, a.y * b.y); }
    public static Double2 sub(Double2 a, double b) { return new Double2(a.x - b, a.y - b); }
    public static Double2 sub(Double2 a, Double2 b) { return new Double2(a.x - b.x, a.y - b.y); }
    public void add(double a) { x = x + a; y = y + a; }
    public void add(Double2 a) { x = x + a.x; y = y + a.y; }
    public void addAt(int a, double b) { switch (a) { case 0: x = x + b; return; case 1: y = y + b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void addMultiple(Double2 a, double b) { x = x + a.x * b; y = y + a.y * b; }
    public void copyTo(double[] a, int b) { a[b + 0] = x; a[b + 1] = y; }
    public void div(double a) { x = x / a; y = y / a; }
    public void div(Double2 a) { x = x / a.x; y = y / a.y; }
    public double dotProduct(Double2 a) { return x * a.x + y * a.y; }
    public double elementSum() { return x + y; }
    public double get(int a) { switch (a) { case 0: return x; case 1: return y; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public int length() { return 2; }
    public void mul(double a) { x = x * a; y = y * a; }
    public void mul(Double2 a) { x = x * a.x; y = y * a.y; }
    public void negate() { x = -x; y = -y; }
    public void set(Double2 a) { x = a.x; y = a.y; }
    public void setAt(int a, double b) { switch (a) { case 0: x = b; return; case 1: y = b; return; default: throw new IndexOutOfBoundsException("Index: i"); } }
    public void setValues(double a, double b) { x = a; y = b; }
    public void sub(double a) { x = x - a; y = y - a; }
    public void sub(Double2 a) { x = x - a.x; y = y - a.y; }
}

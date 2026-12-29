package megler.test.isoproc;

/**
 * Code the app's process and a sandboxed one both run, each with classes of its own. A sandboxed process's loader has the app's DEX files as the app's own loader has
 * them open, and not the code compiled from them (tools/android9-art/patch-art.py, "scopeshares"): what the one resolves of classes and strings, interpreted or compiled
 * as it runs, must not reach the other's.
 */
final class Work {
    static int count;
    static String last = "";

    interface Shape { int area(); }
    static final class Square implements Shape {
        final int a;
        Square(int a) { this.a = a; }
        @Override public int area() { return a * a; }
    }
    static final class Wide implements Shape {
        final int a;
        Wide(int a) { this.a = a; }
        @Override public int area() { return a * (a + 3); }
    }
    /** Named nowhere but in late(true), and so by compiled code that runs before it is known. */
    static final class Late implements Shape {
        static int made;
        Late() { made++; }
        @Override public int area() { return made; }
    }

    private Work() {}

    /** Hot enough to be compiled as it runs. */
    static int run(int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) {
            Shape s = i % 3 == 0 ? new Square(i & 7) : new Wide(i & 7);
            if (s instanceof Square) sum += s.area();
            else sum ^= s.area();
            last = (i & 1) == 0 ? "even" : "odd";
            count++;
            late(false);
        }
        return sum;
    }

    /** Called often with nothing to do, and then once: what it names is first resolved by the code made of it. */
    static Object late(boolean now) {
        if (!now) return null;
        last = "late, at last";
        return new Late();
    }

    /** Runs it all, and says what of it is this process's own: "<sum> <count> <made> <the classes are its own>". */
    static String all() {
        final ClassLoader own = Work.class.getClassLoader();
        int sum = 0;
        for (int k = 0; k < 6; k++) {
            sum += run(10000);
            // (Time for the compiler's thread.)
            android.os.SystemClock.sleep(50);
        }
        Object late = late(true);
        String said = last;
        Shape square = new Square(3), wide = new Wide(2);
        boolean mine = late instanceof Late && late.getClass() == Late.class && late.getClass().getClassLoader() == own && square.getClass().getClassLoader() == own
            && wide.getClass() == Wide.class && square instanceof Square && "late, at last".equals(said);
        return sum + " " + count + " " + Late.made + " " + mine;
    }
}

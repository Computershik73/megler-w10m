package megler.test.jit;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ART's JIT as an app meets it (docs/ART-PLAN.md, milestone 6). Each step runs its work in rounds: the first round runs
 * interpreted, later rounds after the JIT's thread has had time to compile what got hot. What a later round answers must
 * be what the first answered; what compiled code must throw (null, an index out of bounds, a stack too deep) must be
 * thrown and caught as the interpreter would. "speed" asks that the compiled rounds be faster than the first.
 */
public class Main extends Activity {
    private static final String T = "JitTest";
    private int ok, failed;
    private String detail;

    private interface Step {
        boolean run() throws Throwable;
    }

    private void step(String name, Step s) {
        boolean held;
        detail = null;
        try {
            held = s.run();
        } catch (Throwable t) {
            held = false;
            detail = t.toString();
        }
        if (held) ok++;
        else failed++;
        Log.i(T, name + (held ? " ok" : " FAILED") + (detail == null ? "" : ": " + detail));
    }

    private static void pause() {
        try {
            Thread.sleep(40);
        } catch (InterruptedException e) {
            // (none)
        }
    }

    // ---------------------------------------------------------------- the work

    static int mix(int x) {
        x ^= x << 13;
        x ^= x >>> 17;
        x ^= x << 5;
        return x * 31 + (x >> 3);
    }

    static int mixRound(int n, int seed) {
        int h = seed;
        for (int i = 0; i < n; i++) h += mix(h + i);
        return h;
    }

    static long longMath(int n) {
        long a = 0x123456789ABCDEFL, s = 0;
        for (int i = 1; i <= n; i++) {
            a = a * 6364136223846793005L + 1442695040888963407L;
            s += (a >>> 7) / i + (a % 97) - Long.rotateLeft(a, i & 63);
        }
        return s;
    }

    static double doubleMath(int n) {
        double s = 0;
        for (int i = 1; i <= n; i++) s += Math.sqrt(i) / (i + 0.5) - Math.sin(i * 0.001) * 1.5 + (float) i / 7f;
        return s;
    }

    interface Shape {
        int area();
    }

    static final class Sq implements Shape {
        final int a;
        Sq(int a) { this.a = a; }
        public int area() { return a * a; }
    }

    static final class Rect implements Shape {
        final int w, h;
        Rect(int w, int h) { this.w = w; this.h = h; }
        public int area() { return w * h; }
    }

    static final class Tri implements Shape {
        final int b, h;
        Tri(int b, int h) { this.b = b; this.h = h; }
        public int area() { return b * h / 2; }
    }

    static int areas(Shape[] shapes, int rounds) {
        int s = 0;
        for (int r = 0; r < rounds; r++)
            for (Shape sh : shapes) s += sh.area();
        return s;
    }

    static class Base {
        int get() { return 1; }
    }

    static class Only extends Base {
        @Override
        int get() { return 2; }
    }

    static int callGet(Base b) {
        return b.get() + 1;
    }

    static class Box {
        int v;
        Box(int v) { this.v = v; }
    }

    static int unbox(Box b) {
        return b.v + 1;
    }

    static int at(int[] a, int i) {
        return a[i];
    }

    static int depth(int n) {
        return n <= 0 ? 0 : 1 + depth(n - 1);
    }

    static int throwing(int i) {
        try {
            if ((i & 7) == 3) throw new IllegalStateException("x" + i);
            return i;
        } catch (IllegalStateException e) {
            return -e.getMessage().length();
        }
    }

    static String strings(int n) {
        StringBuilder sb = new StringBuilder();
        int found = 0;
        for (int i = 0; i < n; i++) {
            String s = Integer.toHexString(i * 7919);
            if (s.indexOf('a') >= 0) found++;
            if (s.equals("1ef")) found += 100;
            if ((i & 255) == 0) sb.append(s.charAt(0));
        }
        int[] a = new int[64], b = new int[64];
        for (int i = 0; i < 64; i++) a[i] = i;
        System.arraycopy(a, 3, b, 5, 50);
        return sb.toString() + ":" + found + ":" + b[40] + ":" + Math.abs(-found) + ":" + Integer.bitCount(found);
    }

    static long osr(int n) {
        long s = 0;
        for (int i = 0; i < n; i++) s += (i % 13) * (long) (i & 0xFFFF) ^ i;
        return s;
    }

    // String constants that Megler's flags string-swap-megler-swap-before=megler-swap-after and
    // string-swap-megler-swap-late=megler-swap-later may give as others (mg_java_tests.c, run_jit, says which it expects).
    static String swapConst() {
        return "megler-swap-before";
    }

    // (Not the constant's length: d8 folds "...".length() into a number as it builds the DEX file, and a string given as
    // another of another length would not have it. The characters are read from the object the code is given.)
    static int swapLoop(int n) {
        int s = 0;
        for (int i = 0; i < n; i++) s += "megler-swap-before".charAt(i % 17) * (i & 7);
        return s;
    }

    // Hot before its constant is first taken: the JIT compiles it with the string not resolved yet.
    static String swapLate(int n, boolean give) {
        int s = 0;
        for (int i = 0; i < n; i++) s += mix(s + i);
        return give ? "megler-swap-late" : (s == 42 ? "x" : null);
    }

    // ---------------------------------------------------------------- the steps

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i(T, "onCreate");
        new Thread(this::runAll, "jit-test").start();
    }

    private void runAll() {
        step("ints", () -> {
            int first = mixRound(20000, 7);
            for (int r = 0; r < 30; r++) {
                if (mixRound(20000, 7) != first) { detail = "round " + r + " differs"; return false; }
                pause();
            }
            return true;
        });
        step("longs", () -> {
            long first = longMath(20000);
            for (int r = 0; r < 30; r++) {
                if (longMath(20000) != first) { detail = "round " + r + " differs"; return false; }
                pause();
            }
            return true;
        });
        step("doubles", () -> {
            double first = doubleMath(20000);
            for (int r = 0; r < 30; r++) {
                if (doubleMath(20000) != first) { detail = "round " + r + " differs: " + first; return false; }
                pause();
            }
            return true;
        });
        step("calls", () -> {
            Shape[] shapes = { new Sq(3), new Rect(2, 5), new Tri(4, 7), new Sq(11), new Rect(6, 1) };
            int first = areas(shapes, 3000);
            for (int r = 0; r < 30; r++) {
                if (areas(shapes, 3000) != first) { detail = "round " + r + " differs"; return false; }
                pause();
            }
            return first == 3000 * (9 + 10 + 14 + 121 + 6);
        });
        step("strings", () -> {
            String first = strings(5000);
            for (int r = 0; r < 30; r++) {
                if (!strings(5000).equals(first)) { detail = "round " + r + " differs: " + first; return false; }
                pause();
            }
            return true;
        });
        step("osr", () -> {
            long a = osr(3000000);
            long b = 0;
            for (int i = 0; i < 3000000; i++) b += (i % 13) * (long) (i & 0xFFFF) ^ i;
            detail = a == b ? null : a + " against " + b;
            return a == b;
        });
        step("null", () -> {
            Box b = new Box(4);
            int s = 0;
            for (int r = 0; r < 20; r++) {
                for (int i = 0; i < 20000; i++) s += unbox(b);
                pause();
            }
            try {
                unbox(null);
                detail = "no NullPointerException";
                return false;
            } catch (NullPointerException e) {
                return s == 20 * 20000 * 5;
            }
        });
        step("bounds", () -> {
            int[] a = { 5, 6, 7 };
            int s = 0;
            for (int r = 0; r < 20; r++) {
                for (int i = 0; i < 20000; i++) s += at(a, i % 3);
                pause();
            }
            try {
                at(a, 3);
                detail = "no ArrayIndexOutOfBoundsException";
                return false;
            } catch (ArrayIndexOutOfBoundsException e) {
                return s == 20 * (6666 * 18 + 5 + 6);
            }
        });
        step("stack", () -> {
            int s = 0;
            for (int r = 0; r < 20; r++) {
                for (int i = 0; i < 200; i++) s += depth(100);
                pause();
            }
            try {
                depth(10000000);
                detail = "no StackOverflowError";
                return false;
            } catch (StackOverflowError e) {
                // The thread goes on as before after it.
                return s == 20 * 200 * 100 && depth(500) == 500;
            }
        });
        step("throw", () -> {
            int first = 0;
            for (int i = 0; i < 20000; i++) first += throwing(i);
            for (int r = 0; r < 20; r++) {
                int s = 0;
                for (int i = 0; i < 20000; i++) s += throwing(i);
                if (s != first) { detail = "round " + r + " differs"; return false; }
                pause();
            }
            return true;
        });
        step("deopt", () -> {
            // callGet compiled while Only is Base's one subclass loaded; then another, and the compiled code must see it.
            Base only = new Only();
            int s = 0;
            for (int r = 0; r < 20; r++) {
                for (int i = 0; i < 20000; i++) s += callGet(only);
                pause();
            }
            Base later = (Base) Class.forName("megler.test.jit.Later").newInstance();
            return s == 20 * 20000 * 3 && callGet(later) == 8 && callGet(only) == 3 && callGet(new Base()) == 2;
        });
        step("threads", () -> {
            final int expected = mixRound(20000, 99);
            final AtomicLong bad = new AtomicLong();
            ArrayList<Thread> ts = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                Thread th = new Thread(() -> {
                    HashMap<Integer, Integer> m = new HashMap<>();
                    for (int r = 0; r < 20; r++) {
                        if (mixRound(20000, 99) != expected) bad.incrementAndGet();
                        for (int i = 0; i < 2000; i++) m.put(i, i * r);
                        if (m.get(1999) != 1999 * r) bad.incrementAndGet();
                    }
                }, "jit-worker-" + t);
                ts.add(th);
                th.start();
            }
            for (Thread th : ts) th.join();
            detail = bad.get() == 0 ? null : bad.get() + " wrong answers";
            return bad.get() == 0;
        });
        step("speed", () -> {
            // A method never run before: its first rounds interpreted and its last compiled, or all of them compiled ahead of time.
            long first = Long.MAX_VALUE, best = Long.MAX_VALUE;
            int h = 0;
            for (int r = 0; r < 40; r++) {
                long t0 = System.nanoTime();
                h += speedWork(30000);
                long t = System.nanoTime() - t0;
                if (r == 0) first = t;
                else best = Math.min(best, t);
                pause();
            }
            Log.i(T, "speed: the first round " + first / 1000 + " us, the best later one " + best / 1000 + " us (" + (first / Math.max(1, best)) + "x) " + h);
            // Compiled by the JIT along the way (the first round interpreted, later ones much faster), or ahead of time
            // (Megler's dex2oat at the app's first start: the first round as fast as the rest already).
            return best * 2 < first || first < best * 3;
        });
        step("swap", () -> {
            // The same answer from the first call (interpreted, or compiled ahead of time) as from the JIT's code later; the
            // same text built at run time never given as another; Build as the app's profile says (logged for run_jit).
            Log.i(T, "build: " + android.os.Build.MODEL + " " + android.os.Build.VERSION.SDK_INT + " " + android.os.Build.MANUFACTURER);
            String first = swapConst();
            int loop = swapLoop(20000);
            int expected = 0;
            for (int i = 0; i < 20000; i++) expected += first.charAt(i % 17) * (i & 7);
            for (int r = 0; r < 30; r++) {
                int again = swapLoop(20000);
                if (swapConst() != first || again != expected) {
                    detail = "round " + r + " differs: " + swapConst() + " " + first + " " + again + " " + expected;
                    return false;
                }
                swapLate(20000, false);
                pause();
            }
            String late = swapLate(10, true);
            String built = new StringBuilder("megler-swap-").append("before").toString();
            Log.i(T, "swap: " + first + " " + late + " " + loop + " " + expected);
            // (Compared by parts: a whole constant of this code may be one given as another.)
            if (built.length() != 18 || !built.startsWith("megler-swap") || !built.endsWith("-before")) { detail = "built " + built; return false; }
            return loop == expected && first == first.intern() && late == late.intern();
        });
        Log.i(T, "done ok=" + ok + " failed=" + failed);
        runOnUiThread(this::finish);
    }

    static int speedWork(int n) {
        int h = 1;
        for (int i = 0; i < n; i++) h = h * 1103515245 + 12345 + (h >>> 16) * i;
        return h;
    }
}

/** Base's second subclass, loaded only after callGet was compiled (the step deopt). */
class Later extends Main.Base {
    @Override
    int get() { return 7; }
}

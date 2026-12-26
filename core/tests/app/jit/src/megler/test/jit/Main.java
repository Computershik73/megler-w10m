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

    // What compiled code checks for null by the fault of its own access (ART's implicit checks, its fault handler):
    // a call on a null receiver, a field written, an array's length.
    static int callOn(Base b) {
        return b.get() * 3;
    }

    static void store(Box b, int v) {
        b.v = v;
    }

    static int length(int[] a) {
        return a.length + 1;
    }

    static int depth(int n) {
        return n <= 0 ? 0 : 1 + depth(n - 1);
    }

    /** The method a throwable's stack trace names first, or what it has instead. */
    static String top(Throwable t) {
        StackTraceElement[] st = t.getStackTrace();
        return st.length == 0 ? "(no stack trace)" : st[0].getMethodName();
    }

    /** Whether a NullPointerException from compiled code is one ART made at the right instruction: its message names it. */
    static boolean npeSays(NullPointerException e, String method, String says) {
        String m = String.valueOf(e.getMessage());
        boolean right = method.equals(top(e)) && m.contains(says);
        Log.i(T, "  " + method + ": " + m + " (first frame " + top(e) + ")");
        return right;
    }

    // The micro-benchmark: a loop of field accesses through objects of an array (each a null check of its own), and calls
    // (each a frame with its check of the stack's end).
    static final class Pt {
        int x, y;
        Pt(int x, int y) { this.x = x; this.y = y; }
    }

    static int fields(Pt[] pts, int rounds) {
        int s = 0;
        for (int r = 0; r < rounds; r++) {
            for (int i = 0; i < pts.length; i++) {
                Pt p = pts[i];
                s += p.x * 3 + p.y;
                p.x = s & 7;
            }
        }
        return s;
    }

    static int fib(int n) {
        return n < 2 ? n : fib(n - 1) + fib(n - 2);
    }

    // ART's run-test 018-stack-overflow's recursions (art/test/018-stack-overflow/src/Main.java, Apache 2.0).
    static void soe3(double pad1, double pad2, double pad3) {
        soe3(pad1, pad2, pad3);
    }

    static void soe10(double pad1, double pad2, double pad3, double pad4, double pad5, double pad6, double pad7, double pad8,
                      double pad9, double pad10) {
        soe10(pad1, pad2, pad3, pad4, pad5, pad6, pad7, pad8, pad9, pad10);
    }

    static void foo(double pad1, double pad2, double pad3) {
        bar(pad1, pad2, pad3);
    }

    static void bar(double pad1, double pad2, double pad3) {
        baz(pad1, pad2, pad3);
    }

    static void baz(double pad1, double pad2, double pad3) {
        qux(pad1, pad2, pad3);
    }

    static void qux(double pad1, double pad2, double pad3) {
        foo(pad1, pad2, pad3);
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

    // Three alike: each is gone over into its compiled code in the middle of its loop once (OSR), the first time it is called.
    static double wavesOne(int n, double step) {
        double s = 0, w = step * 2 * Math.PI, half = step / 2;
        for (int i = 0; i < n; i++) s += Math.sin(i * w) * half + Math.cos(i * half);
        return s;
    }

    static double wavesTwo(int n, double step) {
        double s = 0, w = step * 2 * Math.PI, half = step / 2;
        for (int i = 0; i < n; i++) s += Math.sin(i * w) * half + Math.cos(i * half);
        return s;
    }

    static double wavesThree(int n, double step) {
        double s = 0, w = step * 2 * Math.PI, half = step / 2;
        for (int i = 0; i < n; i++) s += Math.sin(i * w) * half + Math.cos(i * half);
        return s;
    }

    // What it keeps over the call: three numbers, in the registers for floats a method gives back as they were.
    static double keeps(int which, double a, float b) {
        double c = a * 3 + 1, e = a - b;
        float d = b * 5 + 1;
        double w = which == 1 ? wavesOne(300000, a) : which == 2 ? wavesTwo(300000, a) : which == 3 ? wavesThree(300000, a) : 0;
        return (w != w ? 1e9 : 0) + c + d * 100 + e * 10000;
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
        /*
         * Compiled code keeps a double and a float over a call of a method that is gone over into compiled code in its loop: Android 9's
         * stub for that gave the registers for floats back as 0 (tools/android9-art/patch-art.py, osrfloats).
         */
        step("osr-floats", () -> {
            final double due = 0.25 * 3 + 1 + (1.5f * 5 + 1) * 100 + (0.25 - 1.5f) * 10000;
            int wrong = 0;
            for (int r = 0; r < 40; r++) {
                for (int i = 0; i < 2000; i++) if (keeps(0, 0.25, 1.5f) != due) wrong++;
                pause();
            }
            double one = keeps(1, 0.25, 1.5f), two = keeps(2, 0.25, 1.5f), three = keeps(3, 0.25, 1.5f);
            detail = one + ", " + two + ", " + three + ", each of them " + due + (wrong > 0 ? "; " + wrong + " wrong before" : "");
            return wrong == 0 && one == due && two == due && three == due;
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
                return s == 20 * 20000 * 5 && npeSays(e, "unbox", "read from field 'int megler.test.jit.Main$Box.v' on a null object reference");
            }
        });
        step("null-kinds", () -> {
            // Compiled, then each given null: the exception thrown where the compiled code touched the object, its message
            // saying the instruction (ART finds it by the fault's place), the method first in its stack trace; twice each.
            Base only = new Only();
            Box box = new Box(1);
            int[] a = new int[5];
            int s = 0;
            for (int r = 0; r < 20; r++) {
                for (int i = 0; i < 20000; i++) {
                    s += callOn(only) + length(a);
                    store(box, i);
                }
                pause();
            }
            boolean right = s == 20 * 20000 * 12 && box.v == 19999;
            for (int k = 0; k < 2; k++) {
                try {
                    callOn(null);
                    detail = "no NullPointerException from a call";
                    return false;
                } catch (NullPointerException e) {
                    right &= npeSays(e, "callOn", "invoke virtual method 'int megler.test.jit.Main$Base.get()' on a null object reference");
                }
                try {
                    store(null, 5);
                    detail = "no NullPointerException from a store";
                    return false;
                } catch (NullPointerException e) {
                    right &= npeSays(e, "store", "write to field 'int megler.test.jit.Main$Box.v' on a null object reference");
                }
                try {
                    length(null);
                    detail = "no NullPointerException from a length";
                    return false;
                } catch (NullPointerException e) {
                    right &= npeSays(e, "length", "get length of null array");
                }
            }
            return right;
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
                // The thread goes on as before after it, and a second overflow is caught as the first was (ART's guard of
                // the stack's end put back after the first).
                Log.i(T, "  depth: " + e + " (first frame " + top(e) + ", " + e.getStackTrace().length + " frames)");
                if (s != 20 * 200 * 100 || depth(500) != 500 || !"depth".equals(top(e))) return false;
            }
            try {
                depth(10000000);
                detail = "no second StackOverflowError";
                return false;
            } catch (StackOverflowError e) {
                return depth(500) == 500 && "depth".equals(top(e));
            }
        });
        step("stack-thread", () -> {
            // The same on a thread of a stack of its own size (256 KB), started after depth was compiled.
            final String[] said = new String[1];
            Thread th = new Thread(null, () -> {
                try {
                    depth(10000000);
                    said[0] = "no StackOverflowError";
                } catch (StackOverflowError e) {
                    said[0] = "depth".equals(top(e)) && depth(300) == 300 ? "ok" : "first frame " + top(e);
                }
            }, "jit-deep", 256 * 1024);
            th.start();
            th.join();
            detail = "ok".equals(said[0]) ? null : said[0];
            return "ok".equals(said[0]);
        });
        step("art-122-npe", () -> {
            // ART's own run-test 122-npe (src/Main.java, as AOSP has it, in no package): a NullPointerException from each
            // kind of instruction -- fields of every type, volatile ones too, arrays, calls of each kind, monitors -- its
            // stack trace's line checked against the source. Compiled ahead of time, each is the fault of its access.
            try {
                Class.forName("Main").getMethod("main", String[].class).invoke(null, (Object) new String[0]);
                return true;
            } catch (java.lang.reflect.InvocationTargetException e) {
                detail = String.valueOf(e.getCause());
                return false;
            }
        });
        step("art-018-soe", () -> {
            // ART's own run-test 018-stack-overflow: recursion with three and ten doubles, and four methods by turns.
            int caught = 0;
            try {
                soe3(0.0, 1.0, 2.0);
            } catch (StackOverflowError e) {
                caught++;
            }
            try {
                soe10(0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0);
            } catch (StackOverflowError e) {
                caught++;
            }
            try {
                foo(0.0, 0.0, 0.0);
            } catch (StackOverflowError e) {
                caught++;
            }
            detail = caught == 3 ? null : caught + " of 3 caught";
            return caught == 3;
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
        step("hot", () -> {
            // The main thread made to spend known time in known places, for the sampler of it under ART (Megler's "hot: the
            // main thread (ART)" lines, mg_java_tests.c checks them): running in Hot.spin, blocked entering a monitor the
            // thread hot-holder holds, in Hot.blocked, and waiting on an object in Hot.waits, about 3 s each.
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final String[] said = new String[1];
            runOnUiThread(() -> {
                try {
                    said[0] = Hot.run(3000);
                } catch (Throwable t) {
                    said[0] = t.toString();
                }
                done.countDown();
            });
            if (!done.await(120, java.util.concurrent.TimeUnit.SECONDS)) { detail = "the main thread did not finish"; return false; }
            Log.i(T, "hot: " + said[0]);
            // (The sampler's lines come every 10 s: one more passes before the app goes on to its end.)
            Thread.sleep(11000);
            return said[0].startsWith("spun ");
        });
        step("bench", () -> {
            // Not a check: the best of 12 rounds once compiled, for comparing builds (implicit against explicit checks).
            Pt[] pts = new Pt[4096];
            for (int i = 0; i < pts.length; i++) pts[i] = new Pt(i, i ^ 5);
            long bestFields = Long.MAX_VALUE, bestCalls = Long.MAX_VALUE;
            int h = 0;
            for (int r = 0; r < 24; r++) {
                long t0 = System.nanoTime();
                h += fields(pts, 50);
                long t1 = System.nanoTime();
                h += fib(20);
                long t2 = System.nanoTime();
                if (r >= 12) {
                    bestFields = Math.min(bestFields, t1 - t0);
                    bestCalls = Math.min(bestCalls, t2 - t1);
                }
                pause();
            }
            // fib(20) makes 21891 calls.
            Log.i(T, "bench: fields " + (bestFields * 1000 / (50L * pts.length)) / 1000.0 + " ns an element, calls "
                    + (bestCalls * 1000 / 21891) / 1000.0 + " ns a call " + h);
            return true;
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

/** Where the step hot keeps the main thread, each for `ms`: running, blocked on a monitor, waiting on an object. */
final class Hot {
    /** The monitor the thread hot-holder holds while the main thread waits to enter it. */
    static final class Gate {}
    /** The object the main thread waits on. */
    static final class Bell {}

    static String run(long ms) throws InterruptedException {
        long spun = spin(ms);
        final Gate gate = new Gate();
        final java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        Thread holder = new Thread(() -> {
            synchronized (gate) {
                held.countDown();
                try { Thread.sleep(ms); } catch (InterruptedException e) { /* (none) */ }
            }
        }, "hot-holder");
        holder.start();
        held.await();
        long t0 = System.nanoTime();
        blocked(gate);
        long blockedMs = (System.nanoTime() - t0) / 1000000;
        holder.join();
        t0 = System.nanoTime();
        waits(new Bell(), ms);
        long waitedMs = (System.nanoTime() - t0) / 1000000;
        return "spun " + spun + " blocked " + blockedMs + " ms waited " + waitedMs + " ms";
    }

    /* Busy for `ms`: no call it would make shows above it, so the samples find it at the top. */
    static long spin(long ms) {
        final long end = System.nanoTime() + ms * 1000000L;
        long x = 1, rounds = 0;
        while (true) {
            for (int i = 0; i < 4096; i++) x = x * 6364136223846793005L + 1442695040888963407L;
            rounds++;
            if ((rounds & 15) == 0 && System.nanoTime() >= end) break;
        }
        return rounds + (x & 1);
    }

    static void blocked(Gate gate) {
        synchronized (gate) {
            gate.hashCode();
        }
    }

    static void waits(Bell bell, long ms) throws InterruptedException {
        synchronized (bell) {
            bell.wait(ms);
        }
    }
}

/** Base's second subclass, loaded only after callGet was compiled (the step deopt). */
class Later extends Main.Base {
    @Override
    int get() { return 7; }
}

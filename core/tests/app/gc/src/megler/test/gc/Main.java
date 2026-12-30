package megler.test.gc;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.Log;

import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The collector as an app meets it (core/src/dvm/mg_dvm_gc.c). Each step is a line of the log, "name ok" or "name FAILED" and
 * why. The objects a step drops are made in a method of their own, so that no register of the step's own frame still holds
 * one: the collector reads the interpreter's registers conservatively, and a stale copy would keep an object. For the same
 * reason a step asks for most, not all, of a hundred objects to be gone.
 */
public class Main extends Activity {
    private static final String T = "GcTest";
    private int ok, failed;

    private interface Step {
        boolean run() throws Throwable;
    }

    private String detail;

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

    /** Collected, and what is to be finalized finalized: what a test asks twice, to let the reference thread catch up. */
    private static void collect() {
        for (int i = 0; i < 2; i++) {
            System.gc();
            System.runFinalization();
        }
    }

    static class Finalized {
        static final AtomicInteger count = new AtomicInteger();
        final byte[] payload = new byte[64];

        @Override
        protected void finalize() {
            count.incrementAndGet();
        }
    }

    static class Revenant {
        static volatile Revenant back;
        static final AtomicInteger finalized = new AtomicInteger();
        final String name;

        Revenant(String name) {
            this.name = name;
        }

        @Override
        protected void finalize() {
            finalized.incrementAndGet();
            back = this;
        }
    }

    private static ArrayList<WeakReference<Object>> weakOnes(ReferenceQueue<Object> queue) {
        ArrayList<WeakReference<Object>> refs = new ArrayList<>();
        for (int i = 0; i < 100; i++) refs.add(new WeakReference<Object>(new int[16], queue));
        return refs;
    }

    private static ArrayList<PhantomReference<Object>> phantomOnes(ReferenceQueue<Object> queue) {
        ArrayList<PhantomReference<Object>> refs = new ArrayList<>();
        for (int i = 0; i < 100; i++) refs.add(new PhantomReference<Object>(new int[16], queue));
        return refs;
    }

    private static void finalizedOnes() {
        for (int i = 0; i < 100; i++) new Finalized();
    }

    private static void revenant() {
        new Revenant("came back");
    }

    private static int countQueued(ReferenceQueue<Object> queue, long waitMs) throws InterruptedException {
        int n = 0;
        long until = System.currentTimeMillis() + waitMs;
        while (System.currentTimeMillis() < until) {
            Reference<?> r = queue.remove(100);
            if (r != null) n++;
            else if (n >= 100) break;
        }
        return n;
    }

    /** A tree of `depth` levels whose leaves carry their own number: the sum checks that nothing in it was freed or changed. */
    static final class Node {
        Node left, right;
        int value;
    }

    private static Node tree(int depth, int[] next) {
        Node n = new Node();
        if (depth == 0) n.value = next[0]++;
        else {
            n.left = tree(depth - 1, next);
            n.right = tree(depth - 1, next);
        }
        return n;
    }

    private static long sum(Node n) {
        return n == null ? 0 : n.left == null ? n.value : sum(n.left) + sum(n.right);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i(T, "onCreate");
        new Thread(this::steps, "gc-steps").start();
    }

    private void steps() {
        final ReferenceQueue<Object> weakQueue = new ReferenceQueue<>();
        step("weak", () -> {
            ArrayList<WeakReference<Object>> refs = weakOnes(weakQueue);
            collect();
            int cleared = 0;
            for (WeakReference<Object> r : refs) if (r.get() == null) cleared++;
            int queued = countQueued(weakQueue, 5000);
            detail = "cleared " + cleared + " enqueued " + queued;
            return cleared >= 90 && queued >= 90;
        });
        step("soft", () -> {
            SoftReference<Object> soft = new SoftReference<Object>(new int[16]);
            collect();
            detail = soft.get() == null ? "cleared" : "kept";
            /* Kept while there is room: soft references are cleared only before an OutOfMemoryError. */
            return soft.get() != null;
        });
        step("phantom", () -> {
            ReferenceQueue<Object> queue = new ReferenceQueue<>();
            ArrayList<PhantomReference<Object>> refs = phantomOnes(queue);
            collect();
            int queued = countQueued(queue, 5000);
            detail = "enqueued " + queued + " of " + refs.size();
            return queued >= 90;
        });
        step("finalize", () -> {
            Finalized.count.set(0);
            finalizedOnes();
            collect();
            detail = "finalized " + Finalized.count.get();
            return Finalized.count.get() >= 90;
        });
        step("resurrect", () -> {
            Revenant.back = null;
            revenant();
            collect();
            Revenant r = Revenant.back;
            detail = "finalized " + Revenant.finalized.get() + " back " + (r == null ? "null" : r.name);
            boolean back = r != null && "came back".equals(r.name);
            /* Gone again: finalize() is not called a second time. */
            Revenant.back = null;
            r = null;
            collect();
            return back && Revenant.finalized.get() == 1;
        });
        step("churn", () -> {
            /* Far more made than the heap holds: a window of a thousand arrays kept, each checked when it leaves. */
            byte[][] window = new byte[1000][];
            long made = 0;
            for (int i = 0; i < 60000; i++) {
                int at = i % window.length;
                if (window[at] != null && (window[at][0] != (byte) (i - window.length) || window[at][window[at].length - 1] != (byte) (i - window.length))) {
                    detail = "array " + (i - window.length) + " changed";
                    return false;
                }
                byte[] b = new byte[200 + (i % 7) * 300];
                b[0] = (byte) i;
                b[b.length - 1] = (byte) i;
                window[at] = b;
                made += b.length;
            }
            detail = "made " + (made >> 20) + " MB";
            return true;
        });
        step("threads", () -> {
            /* Four threads build and check trees at once while each other's allocations bring collections. */
            final AtomicInteger good = new AtomicInteger(), bad = new AtomicInteger();
            Thread[] threads = new Thread[4];
            for (int t = 0; t < threads.length; t++) {
                threads[t] = new Thread(() -> {
                    for (int round = 0; round < 12; round++) {
                        int[] next = { 0 };
                        Node root = tree(9, next);
                        ArrayList<String> words = new ArrayList<>();
                        for (int k = 0; k < 300; k++) words.add("word " + k + " of round " + round);
                        long want = (long) next[0] * (next[0] - 1) / 2;
                        boolean same = sum(root) == want;
                        for (int k = 0; k < words.size() && same; k++) same = words.get(k).equals("word " + k + " of round " + round);
                        if (same) good.incrementAndGet();
                        else bad.incrementAndGet();
                    }
                }, "gc-thread-" + t);
                threads[t].start();
            }
            for (Thread t : threads) t.join();
            detail = good.get() + " rounds right, " + bad.get() + " wrong";
            return bad.get() == 0 && good.get() == 48;
        });
        step("many-threads", () -> {
            /* More threads than there was room for in what a collection goes by (1024 up to 0.1.0.1046, and then nothing was collected any more): it collects all the same. */
            if (!android.os.Process.is64Bit()) { detail = "a 32-bit process has no addresses for them"; return true; }
            final int n = 1200;
            final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(n), go = new java.util.concurrent.CountDownLatch(1);
            final ArrayList<Thread> all = new ArrayList<>();
            int cleared = 0;
            try {
                for (int i = 0; i < n; i++) {
                    Thread t = new Thread(null, () -> {
                        ready.countDown();
                        try { go.await(); } catch (InterruptedException e) {}
                    }, "gc-many-" + i, 64 << 10);
                    t.start();
                    all.add(t);
                }
                final boolean there = ready.await(60, java.util.concurrent.TimeUnit.SECONDS);
                ArrayList<WeakReference<Object>> refs = weakOnes(new ReferenceQueue<>());
                collect();
                for (WeakReference<Object> r : refs) if (r.get() == null) cleared++;
                detail = all.size() + " threads there " + there + ", cleared " + cleared;
                return there && cleared >= 90;
            } finally {
                go.countDown();
                for (Thread t : all) t.join();
            }
        });
        step("kept", () -> {
            /* Natives given a string that answer with one, on four threads, while the core is given thousands of slots more to keep objects in: by the test, at this line. */
            Log.i(T, "kept begins");
            final java.lang.reflect.Method get = Class.forName("megler.Native").getMethod("systemProperty", String.class);
            final String id = (String) get.invoke(null, "ro.build.version.release");
            final AtomicInteger bad = new AtomicInteger();
            Thread[] threads = new Thread[4];
            for (int t = 0; t < threads.length; t++) {
                threads[t] = new Thread(() -> {
                    try {
                        for (int k = 0; k < 4000; k++) if (!id.equals(get.invoke(null, "ro.build.version.release"))) bad.incrementAndGet();
                    } catch (ReflectiveOperationException e) {
                        bad.incrementAndGet();
                    }
                }, "gc-kept-" + t);
                threads[t].start();
            }
            for (Thread t : threads) t.join();
            detail = id + ", " + bad.get() + " wrong";
            return bad.get() == 0 && !id.isEmpty();
        });
        step("pressure", () -> {
            /*
             * Bitmaps nobody keeps and nobody collects by hand: 512 of 8 MB, 4 GB of pixels, more addresses than a 32-bit
             * process has. The runtime collects as their pixels grow (VMRuntime.registerNativeAllocation) and when one finds
             * no room (core/src/drivers/mg_java_gfx.c) -- under ART too: Facebook on 0.1.0.937 ended out of memory, its 113
             * bitmaps never collected, Megler's own collector asked and not ART's.
             */
            for (int i = 0; i < 512; i++) Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888);
            return true;
        });
        step("handles", () -> {
            /*
             * 60000 strings, each measured once by Megler's text (a native handed the string) and all kept alive. Under ART
             * each one a native is handed gets a handle holding a weak global reference, of which ART allows 51200: Spotify
             * on 0.1.0.937 ended so. The handles of those not used again are let go of (core/src/artvm/mg_artvm.c, sweep).
             */
            Paint p = new Paint();
            ArrayList<String> kept = new ArrayList<>();
            float sum = 0;
            for (int i = 0; i < 60000; i++) {
                String s = "megler-handle-" + i;
                kept.add(s);
                sum += p.measureText(s);
            }
            detail = kept.size() + " strings kept, measured " + (int) sum;
            return sum > 0;
        });
        step("bitmaps", () -> {
            /* Bitmaps nobody keeps: their pixels go when they are finalized (Bitmap.finalize recycles). */
            for (int i = 0; i < 40; i++) Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).eraseColor(0xFF00FF00);
            collect();
            return true;
        });
        step("lowered", () -> {
            /*
             * The addresses are few, says the test at this line (mg_artvm_heap_low), and then out (mg_artvm_heap_out): under ART
             * the heap's growth limit goes down to twice what the heap holds, 128 MB at the least and then 96, and at last to
             * 24 MB more than it holds, 64 at the least, and what was kept past it is the system's (core/src/artvm/mg_artvm.c,
             * heap_lower).
             * The heap is the same under it: what was there is as it was, it fills up to the new limit and no further, and once
             * that is let go of there is room again. Four threads allocate while the limit goes down.
             */
            Runtime r = Runtime.getRuntime();
            long before = r.maxMemory();
            byte[][] kept = new byte[2000][];
            for (int i = 0; i < kept.length; i++) {
                kept[i] = new byte[4000];
                java.util.Arrays.fill(kept[i], (byte) i);
            }
            final boolean[] over = new boolean[1];
            Thread[] busy = new Thread[4];
            final AtomicInteger wrong = new AtomicInteger();
            for (int t = 0; t < busy.length; t++) {
                busy[t] = new Thread(() -> {
                    while (!over[0]) {
                        int[] next = { 0 };
                        Node root = tree(9, next);
                        if (sum(root) != (long) next[0] * (next[0] - 1) / 2) wrong.incrementAndGet();
                    }
                }, "gc-busy-" + t);
                busy[t].start();
            }
            collect();        // (what the steps before left would have it hold more than it does)
            Log.i(T, "lowered ready");
            // (It is looked at every five seconds, and left for the next look where the heap has just grown to half its limit: two looks in a row met it so, once, with the computer busy.)
            for (int i = 0; i < 600 && r.maxMemory() > 64L << 20; i++) Thread.sleep(50);
            long now = r.maxMemory();
            over[0] = true;
            for (Thread t : busy) t.join();
            if (now == before) {
                detail = "it stays " + (now >> 20) + " MB";
                return wrong.get() == 0;
            }
            int filled = 0;
            boolean out = false;
            byte[][] blocks = new byte[(int) (now / 8000) + 1000][];
            try {
                for (; filled < blocks.length; filled++) {
                    blocks[filled] = new byte[8000];
                    blocks[filled][7999] = (byte) filled;
                }
            } catch (OutOfMemoryError e) {
                out = true;
            }
            for (int i = 0; i < filled; i++) if (blocks[i][7999] != (byte) i) wrong.incrementAndGet();
            blocks = null;
            collect();
            byte[][] again = new byte[2000][];
            for (int i = 0; i < again.length; i++) again[i] = new byte[8000];
            for (int i = 0; i < kept.length; i++) if (kept[i][0] != (byte) i || kept[i][3999] != (byte) i) wrong.incrementAndGet();
            detail = "from " + (before >> 20) + " MB to " + (now >> 20) + ", filled " + (filled * 8000L >> 20) + " MB, " + (out ? "then out of memory" : "no end")
                    + ", and " + (again.length * 8000L >> 20) + " MB more after it; " + wrong.get() + " wrong";
            return out && wrong.get() == 0 && filled * 8000L > now / 2 && filled * 8000L < now;
        });
        Log.i(T, "done ok=" + ok + " failed=" + failed);
        runOnUiThread(this::finish);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.i(T, "onDestroy");
    }
}

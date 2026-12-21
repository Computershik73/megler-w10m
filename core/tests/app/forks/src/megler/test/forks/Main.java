package megler.test.forks;

import android.app.Activity;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;

public class Main extends Activity {
    interface Step { int run() throws Exception; }

    private TextView text;
    private int failed;
    private volatile boolean loading;
    private volatile long made;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        text = new TextView(this);
        text.setTextSize(13);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);
        setContentView(scroll);
        new Thread(this::steps, "steps").start();
    }

    private void say(String line) {
        Log.i("forks", line);
        runOnUiThread(() -> text.append(line + "\n"));
    }

    private void step(String name, int times, Step s) {
        long t0 = System.nanoTime(), worst = 0;
        int bad = 0, first = 0;
        for (int i = 0; i < times; i++) {
            long t = System.nanoTime();
            int r;
            try {
                r = s.run();
            } catch (Throwable e) {
                Log.w("forks", name, e);
                r = -1;
            }
            worst = Math.max(worst, System.nanoTime() - t);
            if (r != 0 && bad++ == 0) first = r;
            // (A copy that hung took 10 s: two say enough.)
            if (bad >= 2) { times = i + 1; break; }
        }
        failed += bad;
        say(name + ": " + (bad == 0 ? "ok" : bad + " failed, the first with " + first) + " (" + times + " made, "
                + (System.nanoTime() - t0) / 1000000 / times + " ms each, " + worst / 1000000 + " ms at most)");
    }

    private void steps() {
        final String file = new File(getFilesDir(), "by-a-child").getPath();
        say("the app's process " + Process.myPid());
        step("a child that ends", 5, Lib::plain);
        step("a child that works", 5, Lib::works);
        step("a pipe from the child", 5, Lib::pipe);
        step("a file by the child", 5, () -> Lib.file(file));
        step("a child that traces its parent", 3, Lib::trace);
        // The same while the app runs: threads that allocate, the collector at work, one that starts threads.
        loading = true;
        ArrayList<Thread> load = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final int k = i;
            Thread t = new Thread(() -> {
                byte[][] kept = new byte[64][];
                for (int n = 0; loading; n++) {
                    kept[n & 63] = new byte[1024 + (n * 37 & 32767)];
                    made++;
                    if (k == 0 && n % 2000 == 0) System.gc();
                    if (k == 1 && n % 500 == 0) new Thread(() -> made++).start();
                }
            }, "load-" + i);
            load.add(t);
            t.start();
        }
        step("under load: a child that ends", 60, Lib::plain);
        step("under load: a child that works", 40, Lib::works);
        step("under load: a pipe", 20, Lib::pipe);
        step("under load: a trace", 20, Lib::trace);
        loading = false;
        for (Thread t : load) {
            try { t.join(); } catch (InterruptedException e) { return; }
        }
        // What a copy costs while it lives, with 100 MB of the app's memory written.
        byte[][] big = new byte[50][];
        for (int i = 0; i < big.length; i++) {
            big[i] = new byte[2 << 20];
            java.util.Arrays.fill(big[i], (byte) i);
        }
        step("a child that lives 5 s, the app 100 MB more", 1, () -> Lib.lives(5000));
        say("(" + big.length + " arrays kept)");
        long before = made;
        System.gc();
        say("done: " + failed + " failed" + (made == before ? "" : ", a thread went on"));
    }
}

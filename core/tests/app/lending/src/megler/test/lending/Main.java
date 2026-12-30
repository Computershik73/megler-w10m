package megler.test.lending;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Each step is one wait of the UI thread, and says how long it was. The data that ends it takes a thread at normal some tens of milliseconds of the processor to bring; a watchdog above
 * all brings it after 15 s, and the step has failed.
 */
public class Main extends Activity {
    static final String TAG = "LendingTest";
    static final long LIMIT_MS = 15000;

    static final class Data {
        volatile boolean there;
        volatile boolean forced;
        volatile long turns;

        /** A thread of no rank: what the others wait for is there once it has had its share of the processor. */
        void bring(final String name) {
            Thread t = new Thread(name) {
                @Override public void run() {
                    int sum = 0;
                    for (int i = 0; i < 400000; i++) sum = sum * 31 + i;
                    if (sum != 7) there = true;
                }
            };
            t.setDaemon(true);
            t.start();
        }

        /** Waits for it as TikTok Lite's player does for a video's: again and again, with no pause. */
        void await() {
            long n = 0;
            while (!there) n++;
            turns += n;
        }
    }

    /** Above the UI thread, asleep but for once: ends a wait that has no end. */
    static Thread watchdog(final Data d) {
        Thread t = new Thread("watchdog") {
            @Override public void run() {
                Process.setThreadPriority(-19);
                try {
                    Thread.sleep(LIMIT_MS);
                } catch (InterruptedException e) {
                    return;
                }
                d.forced = true;
                d.there = true;
            }
        };
        t.setDaemon(true);
        t.start();
        return t;
    }

    interface Wait { void on(Data d) throws Exception; }

    private final List<String> said = new ArrayList<String>();
    private int failed;
    private TextView text;

    private void step(String name, Wait w) {
        Data d = new Data();
        Thread dog = watchdog(d);
        SystemClock.sleep(50);
        long t = SystemClock.elapsedRealtime();
        String how;
        try {
            w.on(d);
            how = d.forced ? "FAIL: stood still, ended by the watchdog" : "ok";
        } catch (Throwable e) {
            how = "FAIL: " + e;
        }
        dog.interrupt();
        if (!how.equals("ok")) failed++;
        String line = "step " + name + ": " + how + ", " + (SystemClock.elapsedRealtime() - t) + " ms, " + d.turns + " turns";
        said.add(line);
        Log.i(TAG, line);
    }

    /** A task in the queue of a pool whose threads are all busy, each waiting for the data. */
    private static void pool(final Data d, int threads) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        final CountDownLatch busy = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            pool.execute(new Runnable() {
                @Override public void run() {
                    busy.countDown();
                    d.await();
                }
            });
        }
        busy.await();
        Future<Integer> mine = pool.submit(new Callable<Integer>() {
            @Override public Integer call() { return 1; }
        });
        d.bring("data");
        mine.get();
        pool.shutdown();
    }

    /** A monitor whose holder waits for the data, while another thread, put above normal by the app, does the same. */
    private static void monitor(final Data d) throws Exception {
        final Object lock = new Object();
        final CountDownLatch held = new CountDownLatch(2);
        Thread holder = new Thread("holder") {
            @Override public void run() {
                synchronized (lock) {
                    held.countDown();
                    d.await();
                }
            }
        };
        Thread above = new Thread("above") {
            @Override public void run() {
                Process.setThreadPriority(-10);
                held.countDown();
                d.await();
            }
        };
        holder.start();
        above.start();
        held.await();
        d.bring("data");
        synchronized (lock) {
            d.turns++;
        }
    }

    /** Two threads that hand each other something each turn (a player and its looper), both of a pool the UI thread waits for. */
    private static void pair(final Data d) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        final LinkedBlockingQueue<Integer> there = new LinkedBlockingQueue<Integer>(), back = new LinkedBlockingQueue<Integer>();
        final CountDownLatch busy = new CountDownLatch(2);
        pool.execute(new Runnable() {
            @Override public void run() {
                busy.countDown();
                try {
                    while (!d.there) {
                        there.put(1);
                        back.take();
                        d.turns++;
                    }
                    there.put(0);
                } catch (InterruptedException e) {
                    Log.w(TAG, e);
                }
            }
        });
        pool.execute(new Runnable() {
            @Override public void run() {
                busy.countDown();
                try {
                    while (there.take() != 0) back.put(1);
                } catch (InterruptedException e) {
                    Log.w(TAG, e);
                }
            }
        });
        busy.await();
        Future<Integer> mine = pool.submit(new Callable<Integer>() {
            @Override public Integer call() { return 1; }
        });
        d.bring("data");
        mine.get();
        pool.shutdown();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        text = new TextView(this);
        text.setTextSize(18);
        text.setText("waiting");
        setContentView(text);
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { all(); }
        }, 1500);
    }

    private void all() {
        for (int round = 0; round < 3; round++) {
            step("pool-2", new Wait() { @Override public void on(Data d) throws Exception { pool(d, 2); } });
            step("pool-4", new Wait() { @Override public void on(Data d) throws Exception { pool(d, 4); } });
            step("pair", new Wait() { @Override public void on(Data d) throws Exception { pair(d); } });
            step("monitor", new Wait() { @Override public void on(Data d) throws Exception { monitor(d); } });
        }
        StringBuilder all = new StringBuilder();
        for (String s : said) all.append(s).append('\n');
        text.setText(all);
        Log.i(TAG, "done: " + said.size() + " steps, " + failed + " failed");
    }
}

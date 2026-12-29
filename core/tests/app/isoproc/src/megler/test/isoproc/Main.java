package megler.test.isoproc;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

/**
 * Counts in its own copy of the library, binds the isolated service as instances "0" and "1", asks each what its process is,
 * has "1" _exit, lets "0" go and binds "0" again: each step said in the log (run_isoproc reads it).
 */
public class Main extends Activity {
    static final String T = "IsoprocTest";
    private final java.util.HashMap<String, Integer> pids = new java.util.HashMap<>();
    private ServiceConnection zero, one;
    private boolean gone1, again;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Log.i(T, "main bump=" + Lib.bump() + "," + Lib.bump() + "," + Lib.bump() + " pid=" + Process.myPid() + " native-pid=" + Lib.pid()
            + " isolated=" + Process.isIsolated() + " thread-own=" + Lib.threadOwn());
        zero = connection("0");
        one = connection("1");
        boolean a = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "0", getMainExecutor(), zero);
        boolean c = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "1", getMainExecutor(), one);
        Log.i(T, "bound " + a + " " + c);
    }

    private static int call(IBinder b, int code, int arg) {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInt(arg);
            if (!b.transact(code, d, r, 0)) return -100;
            return r.readInt();
        } catch (Exception e) {
            Log.e(T, "call " + code, e);
            return -200;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private static String text(IBinder b, int code) {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInt(0);
            if (!b.transact(code, d, r, 0)) return "no answer";
            r.readInt();
            return r.readString();
        } catch (Exception e) {
            Log.e(T, "call " + code, e);
            return e.toString();
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private ServiceConnection connection(final String name) {
        return new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName cn, IBinder b) {
                int bump1 = call(b, Renderer.BUMP, 0), bump2 = call(b, Renderer.BUMP, 0), pid = call(b, Renderer.PID, 0);
                int nativePid = call(b, Renderer.NATIVE_PID, 0), isolated = call(b, Renderer.ISOLATED, 0), thread = call(b, Renderer.THREAD, 0);
                String key = again ? name + "-again" : name;
                pids.put(key, pid);
                Log.i(T, "instance " + key + " bump=" + bump1 + "," + bump2 + " pid-own=" + (pid != Process.myPid() && pid > 0)
                    + " native-pid-same=" + (nativePid == pid) + " isolated=" + isolated + " thread-own=" + thread);
                if (again) {
                    Log.i(T, "new process for 0: pid-new=" + (pid != pids.get("0")) + "; main bump=" + Lib.bump());
                    unbindService(this);
                    chain(0);
                    return;
                }
                if ("1".equals(name)) lastOne = b;
                if ("0".equals(name)) firstZero = b;
                if (pids.containsKey("0") && pids.containsKey("1")) {
                    Log.i(T, "pids-differ=" + (!pids.get("0").equals(pids.get("1"))));
                    // Each holds memory, an exit function, a thread key and four threads, which its end gives back.
                    Log.i(T, "held " + (call(firstZero, Renderer.HOLD, 0) != 0) + " " + (call(lastOne, Renderer.HOLD, 0) != 0));
                    // And "1" has threads in the middle of Java's own code all the time, which stop as it ends, and where they hold nothing up.
                    Log.i(T, "busy " + (call(lastOne, Renderer.BUSY, 0) >= 100));
                    // Its /proc/self/statm is its own: the 4 MB it holds, not the whole app's memory, which is one process's here.
                    int statm = call(firstZero, Renderer.STATM, 0);
                    Log.i(T, "statm own=" + (statm >= 4096) + " apart=" + (statm < 65536) + " (" + statm + " KB, the app's process "
                        + Lib.statmKb() + " KB)");
                    // And its cmdline says its own name to its native code, as the app's process's says the app's.
                    Log.i(T, "named own=" + call(firstZero, Renderer.NAMED, 0) + " app=" + Lib.named(getPackageName()));
                    // A library loaded by its path into the APK is each process's own as well: each of the three counts from 1.
                    Log.i(T, "by path 0=" + call(firstZero, Renderer.BY_PATH, 0) + " 1=" + call(lastOne, Renderer.BY_PATH, 0) + " app=" + ByPath.next(Main.this)
                        + " and again 0=" + call(firstZero, Renderer.BY_PATH, 0) + " app=" + ByPath.next(Main.this));
                    // The same code run by a sandboxed process and then by the app's: each has its own classes, strings and counts of it.
                    Log.i(T, "worked 0=" + text(firstZero, Renderer.WORK) + " app=" + Work.all() + " 1=" + text(lastOne, Renderer.WORK) + " app again=" + Work.all());
                    // Instance "1" _exits from a thread of its native code, another in the JNI_OnLoad of a library just loaded.
                    call(lastOne, Renderer.SLOW, 0);
                    call(lastOne, Renderer.EXIT, 7);
                }
            }
            @Override public void onServiceDisconnected(ComponentName cn) {
                Log.i(T, "instance " + name + " disconnected");
                if ("1".equals(name) && !gone1) {
                    gone1 = true;
                    unbindService(one);
                    // "0" let go: its last binding, so its process ends; bound again, it is a new one.
                    unbindService(zero);
                    again = true;
                    boolean ok = bindIsolatedService(new Intent(Main.this, Renderer.class), Context.BIND_AUTO_CREATE, "0", getMainExecutor(),
                        connection("0"));
                    Log.i(T, "bound 0 again " + ok);
                }
            }
        };
    }
    private IBinder lastOne, firstZero;

    /*
     * Forty more processes, one after another, each bound, asked and let go, as Chrome starts and ends its spare renderers and
     * utility processes: each a fresh process (its copy counts from 1), more than the 15 class scopes there were for them, and
     * than the 31 of later.
     */
    static final int CHAIN = 40;
    private boolean chainFresh = true;
    private void chain(final int k) {
        if (k == CHAIN) {
            Log.i(T, "chain done " + CHAIN + " all-fresh=" + chainFresh);
            thrower();
            return;
        }
        boolean ok = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "s" + k, getMainExecutor(),
            new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName cn, IBinder b) {
                    if (call(b, Renderer.BUMP, 0) != 1) chainFresh = false;
                    unbindService(this);
                    chain(k + 1);
                }
                @Override public void onServiceDisconnected(ComponentName cn) {}
            });
        if (!ok) {
            Log.e(T, "chain " + k + ": not bound");
            finish();
        }
    }

    /*
     * One more, a thread of whose throws to its end: its process ends with it, as Android's runtime ends a process so, and
     * its client is told (Chrome then shows the tab as crashed). It ran on without the thread, and nobody was told.
     */
    /*
     * And one that posts a message of its code to the main thread, due after it has _exited: the message is not run (its
     * code's native call would be refused, the process ended), and the app goes on.
     */
    private void poster() {
        boolean ok = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "p", getMainExecutor(),
            new ServiceConnection() {
                private boolean told;
                @Override public void onServiceConnected(ComponentName cn, IBinder b) { call(b, Renderer.POST_EXIT, 0); }
                @Override public void onServiceDisconnected(ComponentName cn) {
                    if (told) return;
                    told = true;
                    Log.i(T, "poster disconnected");
                    unbindService(this);
                    // (The app goes on a while: past the message's time, and the ended processes' memory is given back by a thread
                    // of the core's.)
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                        @Override public void run() {
                            // (No thread of an ended process is one a collection waits for.)
                            for (int i = 0; i < 3; i++) Runtime.getRuntime().gc();
                            Log.i(T, "collected");
                            Log.i(T, "threads of ended processes " + threads("ChildMain", "LockedMain", "ReadingMain", "Reporter"));
                            // (Nor has one stopped with what the loading of a library needs.)
                            Slow.load();
                            Log.i(T, "loaded after it: " + Slow.value());
                            Log.i(T, "done");
                            finish();
                        }
                    }, 4000);
                }
            });
        if (!ok) {
            Log.e(T, "poster: not bound");
            finish();
        }
    }

    /*
     * Five more. A thread of the first two's native code ends on a fatal signal -- an undefined instruction (0), as Chromium's
     * IMMEDIATE_CRASH ends a WebView renderer that ran out of memory, then abort() (1): each process ends alone, as the
     * kernel's signal ends it on Android, its client is told, and the app runs on. It ended the whole app. The next two end
     * themselves as they load a library, in its JNI_OnLoad (2) and in a constructor of it (3), and the last (4) is ended while a
     * JNI_OnLoad runs that never comes to an end.
     */
    private void crasher(final int how) {
        boolean ok = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "c" + how, getMainExecutor(),
            new ServiceConnection() {
                private boolean told;
                @Override public void onServiceConnected(ComponentName cn, IBinder b) { call(b, Renderer.CRASH, how); }
                @Override public void onServiceDisconnected(ComponentName cn) {
                    if (told) return;
                    told = true;
                    Log.i(T, "crasher " + how + " disconnected; main bump=" + Lib.bump());
                    unbindService(this);
                    if (how < 4) crasher(how + 1); else mainExit(0);
                }
            });
        if (!ok) {
            Log.e(T, "crasher: not bound");
            finish();
        }
    }

    /*
     * Three whose main threads are as Chromium's -- Java's, with a big stack -- and which _exit in the middle of Java's code and their native code's: the thread goes with its process, but
     * where one of the methods it is in holds a lock (1), and where it is in a read of libcore's (2), which has a thing of its stack's in a list all of the process's reads go through.
     */
    private void mainExit(final int how) {
        boolean ok = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "e" + how, getMainExecutor(),
            new ServiceConnection() {
                private boolean told;
                @Override public void onServiceConnected(ComponentName cn, IBinder b) { call(b, Renderer.MAIN_EXIT, how); }
                @Override public void onServiceDisconnected(ComponentName cn) {
                    if (told) return;
                    told = true;
                    Log.i(T, "main-exit " + how + " disconnected");
                    unbindService(this);
                    if (how < 2) mainExit(how + 1); else handed();
                }
            });
        if (!ok) {
            Log.e(T, "main-exit: not bound");
            finish();
        }
    }
    /** The names of the threads the runtime has that begin so, sorted. */
    private static String threads(String... names) {
        java.util.TreeSet<String> found = new java.util.TreeSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) for (String n : names) if (t.getName().equals(n)) found.add(n);
        return found.toString();
    }

    /*
     * One that is handed the end of a channel and ends before it has done anything with it, by an exception it has written down first: as Android's kernel closes what a dead process had,
     * the other end hears it. Chromium's browser waits for that where a renderer could not start, and its page stayed black (Edge, 0.1.0.1040).
     */
    private void handed() {
        final android.os.ParcelFileDescriptor[] ends;
        try { ends = android.os.ParcelFileDescriptor.createReliableSocketPair(); }
        catch (java.io.IOException e) { Log.e(T, "no socket pair", e); finish(); return; }
        final Thread reader = new Thread(() -> {
            try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(ends[0])) { Log.i(T, "the channel's other end hears " + in.read()); }
            catch (java.io.IOException e) { Log.i(T, "the channel's other end hears " + e); }
        }, "Reader");
        boolean ok = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "h", getMainExecutor(),
            new ServiceConnection() {
                private boolean told;
                @Override public void onServiceConnected(ComponentName cn, IBinder b) {
                    Parcel d = Parcel.obtain(), r = Parcel.obtain();
                    try {
                        Bundle given = new Bundle();
                        given.putParcelable("fd", ends[1]);
                        d.writeBundle(given);
                        b.transact(Renderer.HANDED, d, r, 0);
                        Log.i(T, "handed " + r.readInt());
                        ends[1].close();
                    } catch (Exception e) {
                        Log.e(T, "handed", e);
                    } finally {
                        d.recycle();
                        r.recycle();
                    }
                    reader.start();
                }
                @Override public void onServiceDisconnected(ComponentName cn) {
                    if (told) return;
                    told = true;
                    Log.i(T, "handed disconnected");
                    unbindService(this);
                    poster();
                }
            });
        if (!ok) {
            Log.e(T, "handed: not bound");
            finish();
        }
    }

    /*
     * And one whose message on the main thread throws (exteraGram's ":widgets", report #240): that process ends alone, its
     * client is told, and the app goes on, as Android ends a process whose own main thread throws.
     */
    private void mainThrower() {
        boolean ok = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "m", getMainExecutor(),
            new ServiceConnection() {
                private boolean told;
                @Override public void onServiceConnected(ComponentName cn, IBinder b) { call(b, Renderer.MAIN_THROW, 0); }
                @Override public void onServiceDisconnected(ComponentName cn) {
                    if (told) return;
                    told = true;
                    Log.i(T, "main-thrower disconnected");
                    unbindService(this);
                    crasher(0);
                }
            });
        if (!ok) {
            Log.e(T, "main-thrower: not bound");
            finish();
        }
    }

    private void thrower() {
        boolean ok = bindIsolatedService(new Intent(this, Renderer.class), Context.BIND_AUTO_CREATE, "t", getMainExecutor(),
            new ServiceConnection() {
                private boolean told;
                @Override public void onServiceConnected(ComponentName cn, IBinder b) { call(b, Renderer.THROW, 0); }
                @Override public void onServiceDisconnected(ComponentName cn) {
                    if (told) return;
                    told = true;
                    Log.i(T, "thrower disconnected");
                    unbindService(this);
                    mainThrower();
                }
            });
        if (!ok) {
            Log.e(T, "thrower: not bound");
            finish();
        }
    }
}

package megler.test.isoproc;

import android.app.Application;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.util.Log;

/** The isolated service, a process of its own for each instance it is bound as; its binder answers what Main asks. */
public class Renderer extends Service {
    static final int BUMP = 1, PID = 2, NATIVE_PID = 3, ISOLATED = 4, THREAD = 5, EXIT = 6, HOLD = 7, THROW = 8, POST_EXIT = 9, STATM = 10, CRASH = 11, MAIN_THROW = 12, NAMED = 13, BUSY = 15, SLOW = 16, BY_PATH = 14, WORK = 17, MAIN_EXIT = 18, HANDED = 19;

    /** Four threads of its native code that ask Java of its classes without end, and three of Java's own that wait, sleep and, for three seconds, make things: at it when it ends. */
    private static int busy() {
        final Object never = new Object();
        new Thread(() -> { synchronized (never) { try { never.wait(); } catch (InterruptedException e) {} } }, "Waiter").start();
        new Thread(() -> { try { for (;;) Thread.sleep(1); } catch (InterruptedException e) {} }, "Sleeper").start();
        final long until = android.os.SystemClock.uptimeMillis() + 3000;
        new Thread(() -> { for (int n = 0; android.os.SystemClock.uptimeMillis() < until; n++) if (Integer.toString(n).isEmpty()) return; }, "Maker").start();
        new Thread(Lib::stay, "Stayer").start();
        for (int tries = 0; tries < 400 && Lib.ask() < 100; tries++) android.os.SystemClock.sleep(10);
        return Lib.ask();
    }
    /**
     * A library on its way in as its process ends: its thread stops there, and lets go of what every later loading needs. And a thread of Java's alone, which
     * goes on: what it calls of the process's native code then, or loads for it, is refused; so is what a message on the main thread
     * calls, which is dropped.
     */
    private static void slow() {
        new Thread(Slow::load, "Loader").start();
        new Thread(() -> {
            android.os.SystemClock.sleep(700);
            String told;
            try { told = "called: " + Lib.ask(); }
            catch (UnsatisfiedLinkError | IllegalStateException e) { told = "refused: " + String.valueOf(e.getMessage()).contains(": the process of its code (pid "); }
            Log.i(Main.T, "after its process's end, " + told);
            try {
                System.loadLibrary("dieonload");
                told = "loaded";
            } catch (UnsatisfiedLinkError e) { told = "refused: " + String.valueOf(e.getMessage()).contains(": the process of its code (pid "); }
            Log.i(Main.T, "a library after its process's end, " + told);
        }, "Caller").start();
        new android.os.Handler(android.os.Looper.getMainLooper(), m -> {
            Lib.ask();
            return true;
        }).sendEmptyMessageDelayed(0, 700);
        android.os.SystemClock.sleep(50);
    }

    /**
     * The process's main thread as Chromium's are: a thread of Java's with a stack of some megabytes, whose native code calls Java, whose native code _exits. With
     * `locked` one of those methods holds a lock as it does, the one Main waits for afterwards.
     */
    private static void mainExit(final int status, final boolean locked) {
        final Runnable last = () -> Lib.exitHere(status);
        final Runnable in = locked ? () -> { synchronized (Renderer.class) { last.run(); } } : last;
        new Thread(null, () -> Lib.through(in), locked ? "LockedMain" : "ChildMain", 4 << 20).start();
    }
    /* A descriptor handed over that the process does nothing with. */
    private static android.os.ParcelFileDescriptor sHanded;

    @Override
    public IBinder onBind(Intent i) {
        Log.i(Main.T, "renderer bound in " + Application.getProcessName() + " isolated=" + Process.isIsolated());
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                switch (code) {
                case BUMP: reply.writeInt(Lib.bump()); return true;
                case PID: reply.writeInt(Process.myPid()); return true;
                case NATIVE_PID: reply.writeInt(Lib.pid()); return true;
                case ISOLATED: reply.writeInt(Process.isIsolated() ? 1 : 0); return true;
                case THREAD: reply.writeInt(Lib.threadOwn()); return true;
                case EXIT: Lib.exitSoon(data.readInt()); reply.writeInt(0); return true;
                case HOLD: reply.writeInt(Lib.hold()); return true;
                case BUSY: reply.writeInt(busy()); return true;
                case SLOW: slow(); reply.writeInt(0); return true;
                case STATM: reply.writeInt(Lib.statmKb()); return true;
                case NAMED: reply.writeInt(Lib.named(Application.getProcessName())); return true;
                case BY_PATH: reply.writeInt(ByPath.next(Renderer.this)); return true;
                case WORK: reply.writeInt(0); reply.writeString(Work.all()); return true;
                case CRASH:
                    final int how = data.readInt();
                    if (how < 2) Lib.crashSoon(how);
                    else new Thread(() -> System.loadLibrary(how == 2 ? "dieonload" : how == 3 ? "dieinctor" : "neverload"), "Loader").start();
                    reply.writeInt(0);
                    return true;
                case MAIN_EXIT: mainExit(8, data.readInt() != 0); reply.writeInt(0); return true;
                case HANDED:
                    // The end of a channel in a Bundle, as Chromium's browser hands its renderer one, and a thread that reports what it could not do and throws that.
                    sHanded = data.readBundle(Renderer.class.getClassLoader()).getParcelable("fd");
                    new Thread(() -> {
                        final RuntimeException e = new IllegalStateException("isoproc: not started");
                        if (Log.getStackTraceString(e).isEmpty()) return;
                        throw e;
                    }, "Reporter").start();
                    reply.writeInt(sHanded != null && sHanded.getFileDescriptor().valid() ? 1 : 0);
                    return true;
                case THROW:
                    // A thread of this process that throws to its end: the process ends with it, as on Android.
                    new Thread(new Runnable() {
                        @Override public void run() { throw new IllegalStateException("isoproc: thrown to the thread's end"); }
                    }, "Thrower").start();
                    reply.writeInt(0);
                    return true;
                case MAIN_THROW:
                    // A message of this process's code on the main thread that throws: on Android its own main thread's, which
                    // ends this process alone; here the main thread is every process's, and it ended the whole app.
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() { throw new IllegalStateException("isoproc: thrown on the main thread"); }
                    });
                    reply.writeInt(0);
                    return true;
                case POST_EXIT:
                    // A message of this process's code for the main thread, due after the process has ended: it is not run, as
                    // on Android it was in this process's own queue (Chrome's sandboxed process posted one and exited).
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                        @Override public void run() { Log.e(Main.T, "an ended process's message ran: bump=" + Lib.bump()); }
                    }, 1500);
                    Lib.exitSoon(0);
                    reply.writeInt(0);
                    return true;
                default: return false;
                }
            }
        };
    }
}

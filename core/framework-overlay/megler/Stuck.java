package megler;

import android.os.Looper;
import android.util.Log;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.concurrent.locks.LockSupport;

/**
 * Where the app's threads stand, said once its main thread has stood in one wait for some seconds under ART (artvm/mg_artvm.c, mg_artvm_stuck_say): the main thread's
 * stack with what it waits on, then those of the threads that do something, or wait for something themselves. What a main thread waits for is most often another
 * thread's to do: Facebook Lite's stood for good in its component factory, for the thread that makes its Application ready, and the log had the main thread's wait
 * alone (a BlackBerry Passport, 0.1.0.52). Megler's own runtime says as much of its threads itself (mg_dvm_stuck_say).
 */
final class Stuck {
    private static final int FRAMES = 24;
    private Stuck() {}

    /* A thread as it was found: its stack, what each of its frames holds the monitor of, and what it waits on or to enter. */
    private static final class Found {
        Thread thread;
        Thread.State state;
        StackTraceElement[] frames;
        Object[][] held;
        Object on;
    }

    /** Called by a thread of the core's: the main thread has stood in a wait for so many seconds. */
    static void say(int seconds) {
        final Thread main = Looper.getMainLooper().getThread(), me = Thread.currentThread();
        ThreadGroup group = me.getThreadGroup();
        while (group.getParent() != null) group = group.getParent();
        final Thread[] all = new Thread[group.activeCount() * 2 + 16];
        final int n = group.enumerate(all, true);
        final Found[] found = new Found[n];
        final IdentityHashMap<Object, Thread> holders = new IdentityHashMap<>();
        final Found first = look(main);
        for (int i = 0; i < n; i++) {
            if (all[i] == me) continue;
            found[i] = all[i] == main ? first : look(all[i]);
            for (Object[] locks : found[i].held)
                if (locks != null) for (Object o : locks) if (o != null) holders.put(o, all[i]);
        }
        Log.w("Megler", "stuck: the main thread has stood in a wait for " + seconds + " s: where it and the others are" + "\n" + described(first, holders));
        final StringBuilder idle = new StringBuilder();
        int resting = 0;
        for (Found f : found) {
            if (f == null || f == first || f.frames.length == 0) continue;
            if (rests(f)) {
                idle.append(resting++ == 0 ? "" : ", ").append(f.thread.getName());
                continue;
            }
            Log.w("Megler", "stuck: " + described(f, holders));
        }
        Log.w("Megler", "stuck: " + resting + " more threads have nothing to do: " + idle);
    }

    /** What the main thread stands waiting to enter the monitor of; null: it does not. */
    static Object mainEnters() {
        final Thread main = Looper.getMainLooper().getThread();
        return main.getState() == Thread.State.BLOCKED ? look(main).on : null;
    }

    /** Whether the main thread stands in a wait of its own: on a lock, a latch, a future, asleep; anywhere but in its message queue. */
    static boolean mainStands() {
        final Looper looper = Looper.getMainLooper();
        if (!Native.art()) return Native.mainStands(looper.getQueue()) != 0;
        final Thread main = looper.getThread();
        final Thread.State s = main.getState();
        if (s != Thread.State.WAITING && s != Thread.State.TIMED_WAITING && s != Thread.State.BLOCKED) return false;
        for (StackTraceElement e : main.getStackTrace()) if ("android.os.MessageQueue".equals(e.getClassName())) return false;
        return true;
    }
    /** Whether a thread waits for something: not for work, as one of a pool or with a message queue does. */
    static boolean waits(Thread t) {
        final Thread.State s = t.getState();
        if (s != Thread.State.WAITING && s != Thread.State.TIMED_WAITING) return false;
        final Found f = new Found();
        f.frames = t.getStackTrace();
        return !rests(f);
    }

    private static Found look(Thread t) {
        final Found f = new Found();
        f.thread = t;
        f.state = t.getState();
        /* (What a thread is parked for: a latch, a future, a lock's condition. Its monitor's wait, where it parks, is on an object of its own that says nothing.) */
        final Object parked = LockSupport.getBlocker(t);
        try {
            final Method annotated = Class.forName("dalvik.system.VMStack").getMethod("getAnnotatedThreadStackTrace", Thread.class);
            final Object[] trace = (Object[]) annotated.invoke(null, t);
            f.frames = new StackTraceElement[trace == null ? 0 : trace.length];
            f.held = new Object[f.frames.length][];
            for (int i = 0; i < f.frames.length; i++) {
                final Class<?> c = trace[i].getClass();
                f.frames[i] = (StackTraceElement) c.getMethod("getStackTraceElement").invoke(trace[i]);
                f.held[i] = (Object[]) c.getMethod("getHeldLocks").invoke(trace[i]);
                if (f.on == null) f.on = c.getMethod("getBlockedOn").invoke(trace[i]);
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            f.frames = t.getStackTrace();
            f.held = new Object[0][];
        }
        if (parked != null) f.on = parked;
        return f;
    }

    private static String described(Found f, IdentityHashMap<Object, Thread> holders) {
        final StringBuilder s = new StringBuilder("thread \"").append(f.thread.getName()).append("\" (").append(f.state);
        if (f.on != null) {
            final Thread holder = f.state == Thread.State.BLOCKED ? holders.get(f.on) : null;
            s.append(f.state == Thread.State.BLOCKED ? ", to enter the monitor of a " : ", on a ").append(f.on.getClass().getName())
             .append(" ").append(Integer.toHexString(System.identityHashCode(f.on)));
            if (holder != null) s.append(" that \"").append(holder.getName()).append("\" holds");
        }
        s.append(")");
        final int most = Math.min(f.frames.length, FRAMES);
        for (int i = 0; i < most; i++) {
            s.append("\n\tat ").append(f.frames[i]);
            if (i < f.held.length && f.held[i] != null)
                for (Object o : f.held[i])
                    if (o != null) s.append(" [holds a ").append(o.getClass().getName()).append(" ").append(Integer.toHexString(System.identityHashCode(o))).append("]");
        }
        if (f.frames.length > most) s.append("\n\t... ").append(f.frames.length - most).append(" more");
        return s.toString();
    }

    /* Whether a thread has nothing to do: its looper's queue has no message for it, or a pool has no task; or it is one of the runtime's own. */
    private static boolean rests(Found f) {
        for (int i = 0; i < f.frames.length; i++) {
            final String c = f.frames[i].getClassName(), m = f.frames[i].getMethodName();
            if (c.equals("android.os.MessageQueue") && m.equals("next")) return true;
            if (m.equals("getTask") && c.equals("java.util.concurrent.ThreadPoolExecutor")) return true;
            if (c.startsWith("java.lang.Daemons$") || c.equals("dalvik.system.VMRuntime")) return true;
            /* (Past the wait itself, what waits is the thread's own.) */
            if (!c.startsWith("java.") && !c.startsWith("sun.") && !c.startsWith("android.os.") && !c.startsWith("libcore.")) return false;
        }
        return false;
    }
}

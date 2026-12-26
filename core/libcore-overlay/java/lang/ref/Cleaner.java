package java.lang.ref;

import java.util.Objects;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Java 9's java.lang.ref.Cleaner, as Android 13's libcore has it (API 33): objects registered with a cleaning action, each
 * action run once -- by clean(), or by the cleaner's thread once the object is only phantom reachable. Android 9's libcore
 * has none (sun.misc.Cleaner alone, its own), and android.system.SystemCleaner hands one out: UniFFI's bindings take it on
 * Android 13 and later (its AndroidSystemCleaner), and Proton Mail ended at its start with NoClassDefFoundError
 * (android/system/SystemCleaner), told API 34 (report #276).
 *
 * As OpenJDK's: each registration a PhantomReference kept in a list until it is cleaned, so that it is not collected before
 * its object; the cleaner's daemon thread takes the references the collector enqueues and runs their actions, an action's
 * exception ignored. The thread holds the list and the queue (Impl), not the Cleaner, which is registered there itself:
 * once the Cleaner is unreachable and every registration has been cleaned, the thread ends.
 */
public final class Cleaner {
    /** One registration: clean() runs its action once, the first time, whoever calls it. */
    public interface Cleanable {
        void clean();
    }

    private static final AtomicInteger NUMBER = new AtomicInteger();

    private final Impl impl = new Impl();

    private Cleaner() {}

    /** A cleaner with a daemon thread of its own. */
    public static Cleaner create() {
        return create(r -> {
            Thread t = new Thread(r, "Cleaner-" + NUMBER.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
    }

    /** A cleaner whose thread `factory` makes (a daemon thread, which the cleaner starts). */
    public static Cleaner create(ThreadFactory factory) {
        Objects.requireNonNull(factory, "threadFactory");
        Cleaner c = new Cleaner();
        Impl impl = c.impl;
        Thread t = factory.newThread(impl::loop);
        if (t == null) throw new IllegalStateException("the ThreadFactory made no thread");
        if (t.getState() != Thread.State.NEW) throw new IllegalThreadStateException("the ThreadFactory's thread is already started");
        t.setDaemon(true);
        new Phantom(c, impl, () -> {});
        t.start();
        return c;
    }

    /** `action` to be run once `obj` is phantom reachable, or when the Cleanable answered is cleaned, whichever is first. */
    public Cleanable register(Object obj, Runnable action) {
        Objects.requireNonNull(obj, "obj");
        Objects.requireNonNull(action, "action");
        return new Phantom(obj, impl, action);
    }

    /* The queue and the registrations not yet cleaned (a list with a head of its own), the thread's. */
    private static final class Impl {
        final ReferenceQueue<Object> queue = new ReferenceQueue<>();
        final Phantom head = new Phantom();

        void loop() {
            while (true) {
                synchronized (head) {
                    if (head.next == head) return;        /* nothing left, the Cleaner itself cleaned: the thread ends */
                }
                try {
                    Reference<?> r = queue.remove(60_000);
                    if (r instanceof Phantom) ((Phantom) r).clean();
                } catch (Throwable t) {
                    // An action's exception is ignored, as OpenJDK's; the thread goes on.
                }
            }
        }
    }

    private static final class Phantom extends PhantomReference<Object> implements Cleanable {
        private final Impl impl;
        private final Runnable action;
        private Phantom prev = this, next = this;

        /* The list's head. */
        Phantom() {
            super(null, null);
            impl = null;
            action = null;
        }

        Phantom(Object obj, Impl impl, Runnable action) {
            super(obj, impl.queue);
            this.impl = impl;
            this.action = action;
            Phantom h = impl.head;
            synchronized (h) {
                next = h.next;
                prev = h;
                h.next.prev = this;
                h.next = this;
            }
        }

        /* Out of the list: true the first time, false when it had been taken out already. */
        private boolean unlink() {
            Phantom h = impl.head;
            synchronized (h) {
                if (next == this) return false;
                prev.next = next;
                next.prev = prev;
                next = prev = this;
                return true;
            }
        }

        @Override public void clean() {
            if (impl == null || !unlink()) return;
            super.clear();
            action.run();
        }

        @Override public void clear() {
            if (impl != null && unlink()) super.clear();
        }
    }
}

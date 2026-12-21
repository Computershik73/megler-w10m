package java.lang.ref;

import java.util.Objects;
import java.util.concurrent.ThreadFactory;

/**
 * Java 9's Cleaner, as Android 13's java.lang.ref has it (OpenJDK's API: create, register, Cleanable.clean): an action run
 * once its object has become phantom reachable, or when clean() is called, whichever comes first, and never twice. Android
 * 9's libcore has none (sun.misc.Cleaner alone), and android.system.SystemCleaner, which hands out one, is Android 13's:
 * OpenBubbles' Rust code (uniffi's AndroidSystemCleaner) ended the app at its start with NoClassDefFoundError
 * android/system/SystemCleaner (report #218).
 *
 * As OpenJDK's CleanerImpl: each registered action is a phantom reference on the cleaner's queue, kept in the cleaner's
 * list until it runs (so it lives as long as it waits); a thread of the cleaner's takes them off the queue and runs them,
 * and ends once the cleaner itself has become unreachable and nothing waits any more -- the cleaner registers itself, with
 * nothing to do, as the first of its list. An action's exception is dropped, as OpenJDK drops it.
 */
public final class Cleaner {
    /** An action registered with a cleaner, run at most once. */
    public interface Cleanable {
        /** Runs the action now, unless it has run already, and unregisters it. */
        void clean();
    }

    private final Impl impl;

    private Cleaner() {
        impl = new Impl();
    }

    /** A cleaner with a daemon thread of its own. */
    public static Cleaner create() {
        return create(null);
    }

    /** A cleaner whose thread `threadFactory` makes (a daemon of the cleaner's own when null). */
    public static Cleaner create(ThreadFactory threadFactory) {
        Cleaner cleaner = new Cleaner();
        cleaner.impl.start(cleaner, threadFactory);
        return cleaner;
    }

    /** Runs `action` once `obj` is phantom reachable (or clean() is called first); the action must not refer to `obj`. */
    public Cleanable register(Object obj, Runnable action) {
        Objects.requireNonNull(obj, "obj");
        Objects.requireNonNull(action, "action");
        return new Phantom(obj, impl, action);
    }

    private static final class Impl implements Runnable {
        final ReferenceQueue<Object> queue = new ReferenceQueue<>();
        /** The list's head, never itself an action: the actions that wait are linked after it. */
        final Phantom list = new Phantom();

        void start(Cleaner cleaner, ThreadFactory factory) {
            // (The cleaner itself, with nothing to do: while it waits the thread has something to wait for.)
            new Phantom(cleaner, this, null);
            Thread t = factory != null ? factory.newThread(this) : new Thread(this, "Cleaner-" + Integer.toHexString(System.identityHashCode(this)));
            if (factory == null) t.setDaemon(true);
            t.start();
        }

        @Override public void run() {
            while (!list.empty()) {
                try {
                    Reference<?> r = queue.remove(60_000L);
                    if (r instanceof Phantom) ((Phantom) r).clean();
                } catch (Throwable e) {
                    // (an action's exception, or an interruption: the next one)
                }
            }
        }
    }

    private static final class Phantom extends PhantomReference<Object> implements Cleanable {
        private final Impl impl;
        private final Runnable action;
        private Phantom prev = this, next = this;

        /** The head of a list. */
        Phantom() {
            super(null, null);
            impl = null;
            action = null;
        }

        Phantom(Object referent, Impl impl, Runnable action) {
            super(referent, impl.queue);
            this.impl = impl;
            this.action = action;
            Phantom head = impl.list;
            synchronized (head) {
                prev = head;
                next = head.next;
                next.prev = this;
                head.next = this;
            }
        }

        boolean empty() {
            synchronized (this) {
                return next == this;
            }
        }

        /** Out of its list: true when it was still in it (this call is the one that runs it). */
        private boolean remove() {
            Phantom head = impl.list;
            synchronized (head) {
                if (next == this) return false;
                next.prev = prev;
                prev.next = next;
                prev = next = this;
                return true;
            }
        }

        @Override public void clean() {
            if (!remove()) return;
            super.clear();
            if (action != null) action.run();
        }

        @Override public void clear() {
            if (remove()) super.clear();
        }
    }
}

package android.os;

/**
 * Messages by time; next() waits for the first that is due. The main thread's also takes what the shell has for it (Looper.deliverInput), which wakes it.
 * When nothing is due, the idle handlers run, as Android runs them: once for each message next() returns, and one that
 * answers false is removed. Launcher3 waits for the main thread to be idle that way before each step of loading its apps;
 * with handlers that never ran, Nova Launcher waited ten seconds at each.
 *
 * An interrupt of the thread does not end the wait for a message, as it does not end Android's (which waits in epoll,
 * where Thread.interrupt reaches nothing): the wait goes on, and the thread has its flag again as next() returns, for the
 * message's code to find as it does there. Here it ended the Looper: next() returned null, as for a queue that has quit.
 */
public final class MessageQueue {
    /* (Android's names: programs read the message that is next by reflection and by JNI, Gecko's event loop among them.) */
    private Message mMessages;
    private boolean mQuitting;
    private final java.util.ArrayList<IdleHandler> mIdleHandlers = new java.util.ArrayList<>();
    MessageQueue() {}
    MessageQueue(boolean quitAllowed) {}
    public interface IdleHandler { boolean queueIdle(); }
    public void addIdleHandler(IdleHandler h) {
        if (h == null) throw new NullPointerException("Can't add a null IdleHandler");
        synchronized (this) { mIdleHandlers.add(h); wake(); }
    }
    public void removeIdleHandler(IdleHandler h) { synchronized (this) { mIdleHandlers.remove(h); } }
    /*
     * A barrier (postSyncBarrier): from its time on nothing goes to the thread but what is asynchronous -- the frames, a Handler made so -- until it is taken away.
     * It is a message with no target, as Android's; arg1 is its number. ViewRoot sets one while a layout is asked for, so that what an app posts after it
     * asked is run with its views laid out.
     */
    private int mNextBarrier;
    /* Those that were let go of before their time (next); and the one the thread stands at with nothing on its way that would pass, since when. */
    private java.util.ArrayList<Integer> mGone;
    private Message mStood;
    private long mStoodSince;
    private static int sGoneSaid;
    private static final int BARRIER_HOLDS_MS = 500;
    public synchronized int postSyncBarrier() {
        final Message m = new Message();
        m.when = SystemClock.uptimeMillis();
        m.arg1 = mNextBarrier++;
        Message prev = null, p = mMessages;
        while (p != null && p.when <= m.when) { prev = p; p = p.next; }
        m.next = p;
        if (prev != null) prev.next = m; else mMessages = m;
        return m.arg1;
    }
    public synchronized void removeSyncBarrier(int token) {
        if (mGone != null && mGone.remove((Integer) token)) return;
        Message prev = null, p = mMessages;
        while (p != null && (p.target != null || p.arg1 != token)) { prev = p; p = p.next; }
        if (p == null) throw new IllegalStateException("The specified message queue synchronization barrier token has not been posted or has already been removed.");
        if (prev != null) prev.next = p.next;
        else {
            mMessages = p.next;
            if (!mQuitting) wake();
        }
    }
    /** Whether a message that is due waits for a barrier (megler.ViewRoot, putting off a frame). */
    public synchronized boolean meglerHeldBack() {
        Message p = mMessages;
        while (p != null && p.target != null) p = p.next;
        if (p == null) return false;
        final long now = SystemClock.uptimeMillis();
        for (p = p.next; p != null && p.when <= now; p = p.next) if (p.target != null && !p.isAsynchronous()) return true;
        return false;
    }

    /** Whether nothing is due now. */
    public boolean isIdle() { synchronized (this) { return mMessages == null || SystemClock.uptimeMillis() < mMessages.when; } }

    /*
     * The queue's thread is woken only when the message is the first now, as Android's enqueueMessage wakes it (needWake):
     * one put behind the first changes nothing its wait goes by (next() waits for the first's time). Woken for every message,
     * a pool's looper thread ran, found nothing due and waited again, each time any thread posted it something for later.
     */
    synchronized boolean enqueue(Message m, long when) {
        if (mQuitting) return false;
        m.when = when;
        Message p = mMessages;
        /* (One for the front, whose time is 0, goes before those put there earlier, as on Android.) */
        if (p == null || when == 0 || when < p.when) { m.next = p; mMessages = m; wake(); }
        else {
            /* (Behind a barrier the thread waits for the first that is asynchronous: such a one, before the others of its kind.) */
            boolean wakes = p.target == null && m.isAsynchronous();
            Message prev;
            for (;;) {
                prev = p;
                p = p.next;
                if (p == null || when < p.when) break;
                if (p.isAsynchronous()) wakes = false;
            }
            m.next = p;
            prev.next = m;
            if (wakes) wake();
        }
        return true;
    }
    /* Which messages go: those of `h` with its callback, or its `what`, and the token where there is one -- the same object, or one equal to it. */
    synchronized void removeEqual(Handler h, int what, boolean byWhat, Object token) {
        Message prev = null, p = mMessages;
        while (p != null) {
            if (p.target == h && (!byWhat || p.what == what) && (token == null || token.equals(p.obj))) { if (prev == null) mMessages = p.next; else prev.next = p.next; }
            else prev = p;
            p = p.next;
        }
    }
    synchronized void remove(Handler h, Runnable r, int what, boolean byWhat, Object token) {
        Message prev = null, p = mMessages;
        while (p != null) {
            boolean hit = p.target == h && (byWhat ? p.what == what && (token == null || p.obj == token) : (r == null || p.callback == r) && (token == null || p.obj == token));
            if (byWhat == false && r == null && token == null) hit = p.target == h;
            if (hit) { if (prev == null) mMessages = p.next; else prev.next = p.next; p = p.next; }
            else { prev = p; p = p.next; }
        }
    }
    synchronized boolean has(Handler h, int what) { for (Message p = mMessages; p != null; p = p.next) if (p.target == h && p.what == what) return true; return false; }
    synchronized boolean has(Handler h, int what, Object obj, boolean equal) {
        for (Message p = mMessages; p != null; p = p.next)
            if (p.target == h && p.what == what && (obj == null || (equal ? obj.equals(p.obj) : p.obj == obj))) return true;
        return false;
    }
    synchronized boolean hasCallback(Handler h, Runnable r) { for (Message p = mMessages; p != null; p = p.next) if (p.target == h && p.callback == r && r != null) return true; return false; }
    synchronized boolean hasAny(Handler h) { for (Message p = mMessages; p != null; p = p.next) if (p.target == h) return true; return false; }
    /*
     * Android's quit(safe): the queue takes no more messages, and the Looper ends once it has handled what is left -- after
     * Looper.quit() nothing, after quitSafely() the messages that were due when it was asked (those of a later time go).
     * Both dropped every message here: WebRTC's EglRenderer.release (Viber's registration screen, each time it opened) posts
     * its clean-up at the front of its render thread's queue, quitSafely()s that thread and waits for the clean-up -- which
     * never ran when the thread had not taken it before the quit, and the main thread waited for ever.
     */
    synchronized void quit(boolean safe) {
        if (mQuitting) return;
        mQuitting = true;
        long now = SystemClock.uptimeMillis();
        if (!safe || mMessages == null || mMessages.when > now) mMessages = null;
        else {
            Message p = mMessages;
            while (p.next != null && p.next.when <= now) p = p.next;
            p.next = null;
        }
        wake();
    }

    private boolean mNativeLooper;
    /*
     * Where the queue's thread waits in native code, as every one of Android's does (ndk/mg_ndk.h, mg_java_wait): the main thread, which
     * the shell's touches wake there, and one whose descriptors native code watches (ALooper_addFd), each of which wakes it. 0: in this
     * object's own wait(). Android's names, for what looks at a main thread's stack to see whether it has anything to do.
     */
    private long mPtr;
    /** The thread waits, or is about to: what changes the first message has to wake it. */
    private boolean mBlocked;
    private static native long nativeInit();
    private static native void nativeDestroy(long ptr);
    private native void nativePollOnce(long ptr, int timeoutMillis);
    private static native void nativeWake(long ptr);
    private static native boolean nativeIsPolling(long ptr);

    /** With the lock held. (A thread not waiting looks at the queue again before it does; a wake that comes before its wait ends that at once.) */
    private void wake() {
        if (!mBlocked) return;
        if (mPtr == 0) notifyAll(); else nativeWake(mPtr);
    }

    /** What changes without waking the main thread -- the battery, the network, the volume -- is looked at as often, in ms (mg_java.c, pollInput). */
    private static final int MAIN_LOOKS = 250;

    Message next(boolean main) {
        // The idle handlers still to run before this call returns a message: -1 until it first finds nothing due.
        int pendingIdle = -1;
        boolean interrupted = false;
        for (;;) {
            if (main) Looper.deliverInput();
            mNativeLooper = megler.Native.nativeLooperPoll();
            IdleHandler[] idlers = null;
            int poll = 0;
            synchronized (this) {
                mBlocked = false;
                long now = SystemClock.uptimeMillis();
                Message before = null, m = mMessages;
                long stands = 0;
                if (m != null && m.target == null) {
                    do { before = m; m = m.next; } while (m != null && !m.isAsynchronous());
                    /*
                     * With nothing asynchronous to come soon, no frame that is, who should take the barrier away may never do it, and the thread would stand for good: after
                     * half a second of that it goes. (On Android the screen's turns never stop. Here they do while the app's window is hidden.)
                     */
                    if (!mQuitting && (m == null || m.when - now > BARRIER_HOLDS_MS)) {
                        if (mStood != mMessages) { mStood = mMessages; mStoodSince = now; }
                        stands = mStoodSince + BARRIER_HOLDS_MS - now;
                        if (stands <= 0) {
                            if (mGone == null) mGone = new java.util.ArrayList<>();
                            mGone.add(mMessages.arg1);
                            mMessages = mMessages.next;
                            mStood = null;
                            if (sGoneSaid++ < 5) android.util.Log.i("MessageQueue", "a barrier let go of after half a second: " + (m == null ? "nothing passes it" : "what passes it comes in " + (m.when - now) + " ms"));
                            continue;
                        }
                    } else mStood = null;
                }
                if (m != null && m.when <= now) {
                    if (before != null) before.next = m.next; else mMessages = m.next;
                    m.next = null;
                    if (interrupted) Thread.currentThread().interrupt();
                    return m;
                }
                // (A queue that has quit ends once what quit(safe) left is handled.)
                if (mQuitting) {
                    if (mPtr != 0 && !main) { nativeDestroy(mPtr); mPtr = 0; }
                    if (interrupted) Thread.currentThread().interrupt();
                    return null;
                }
                /* (A thread whose messages a barrier holds back is not idle.) */
                if (pendingIdle < 0 && (mMessages == null || now < mMessages.when)) pendingIdle = mIdleHandlers.size();
                if (pendingIdle > 0) idlers = mIdleHandlers.toArray(new IdleHandler[0]);
                else {
                    long wait = m == null ? -1 : m.when - now;
                    if (stands > 0 && (wait < 0 || wait > stands)) wait = stands;
                    if (main && (wait < 0 || wait > MAIN_LOOKS)) wait = MAIN_LOOKS;
                    if (mPtr == 0 && (main || mNativeLooper)) {
                        mPtr = nativeInit();
                        if (main) megler.Native.mainLoopWaits(mPtr);
                    }
                    mBlocked = true;
                    if (mPtr != 0) poll = (int) Math.min(wait, Integer.MAX_VALUE);
                    else try { if (wait < 0) wait(); else wait(wait); } catch (InterruptedException e) { interrupted = true; }
                }
            }
            if (poll != 0) nativePollOnce(mPtr, poll);
            if (idlers == null) continue;
            // Outside the lock: a handler may post, or add and remove handlers.
            for (IdleHandler h : idlers) {
                boolean keep = false;
                try { keep = h.queueIdle(); } catch (Throwable t) { android.util.Log.e("MessageQueue", "IdleHandler threw exception", t); }
                if (!keep) synchronized (this) { mIdleHandlers.remove(h); }
            }
            pendingIdle = 0;
        }
    }
    /** Whether the queue's thread waits for a message now. */
    public boolean isPolling() { synchronized (this) { return !mQuitting && mBlocked && (mPtr == 0 || nativeIsPolling(mPtr)); } }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public void addOnFileDescriptorEventListener(java.io.FileDescriptor p0, int p1, android.os.MessageQueue.OnFileDescriptorEventListener p2) {}
    public android.os.Message peekLastMessageForTest() { return null; }
    public void removeOnFileDescriptorEventListener(java.io.FileDescriptor p0) {}
    public void resetForTest() {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public interface OnFileDescriptorEventListener {
        int EVENT_ERROR = 4;
        int EVENT_INPUT = 1;
        int EVENT_OUTPUT = 2;
        int onFileDescriptorEvents(java.io.FileDescriptor p0, int p1);
    }
    // ---- end of generated nested classes
}

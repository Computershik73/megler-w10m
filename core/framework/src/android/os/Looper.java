package android.os;

public final class Looper {
    private static final ThreadLocal<Looper> sThreadLocal = new ThreadLocal<>();
    private static Looper sMain;
    final MessageQueue mQueue = new MessageQueue();
    final Thread mThread = Thread.currentThread();
    /* Android's constructors of a Looper and of its queue, which apps call by reflection to make loopers of their own
       (WeChat's serial handlers put one in a Handler's mLooper, issue #81); prepare's is the same. */
    private Looper(boolean quitAllowed) {}
    private Looper() {}
    private static InputSink sInput;

    /** Where touches and keys go: set by the driver's activity. deliver says whether there was more than moves in them. */
    public interface InputSink { boolean deliver(int[] events); }
    public static void setInputSink(InputSink s) { sInput = s; }
    /**
     * What has come, and what comes while that is handled, before anything else that is due: Android's receiver reads the
     * window's channel until it is empty (NativeInputEventReceiver::consumeEvents). Looked at once, a finger's release that
     * came while its press was still being handled waited behind the long press, which fell due meanwhile: a short tap was a
     * long press wherever the press took half a second, as a WebView's first touch may, whose code is only then loaded.
     * Moves alone are no reason to look again (Android keeps them for the frame), and four looks are all: keys held down in
     * an app slow to handle them leave its frames their turn.
     */
    static void deliverInput() {
        InputSink s = sInput;
        if (s == null) return;
        for (int look = 0; look < 4; look++) {
            int[] ev = megler.Native.pollInput();
            if (ev == null || !s.deliver(ev)) return;
        }
    }

    public static void prepare() {
        if (sThreadLocal.get() != null) throw new RuntimeException("Only one Looper may be created per thread");
        sThreadLocal.set(new Looper());
        megler.Native.nativeLooperPrepare();
    }
    public static void prepareMainLooper() {
        if (sMain != null) throw new IllegalStateException("The main Looper has already been prepared.");
        prepare();
        sMain = myLooper();
    }
    public static Looper getMainLooper() { return sMain; }
    public static Looper myLooper() { return sThreadLocal.get(); }
    public static MessageQueue myQueue() { return myLooper().mQueue; }
    public MessageQueue getQueue() { return mQueue; }
    public Thread getThread() { return mThread; }
    public boolean isCurrentThread() { return Thread.currentThread() == mThread; }
    public void quit() { quit(false); }
    /** Megler: the app's end (Native.exit, mg_java.c); what the app may call is refused, as on Android. */
    static void meglerMainOver() { if (sMain != null) sMain.mQueue.quit(false); }
    public void quitSafely() { quit(true); }
    private void quit(boolean safe) {
        if (this == sMain) throw new IllegalStateException("Main thread not allowed to quit.");
        mQueue.quit(safe);
    }
    public static void loop() {
        Looper me = myLooper();
        if (me == null) throw new RuntimeException("No Looper; Looper.prepare() wasn't called on this thread.");
        boolean main = me == sMain;
        if (main) megler.AppRunner.loops();
        for (;;) {
            Message m = me.mQueue.next(main);
            if (m == null) return;
            /* (Whom an app has told of each message and its end: what measures how long the main thread is busy.) */
            final android.util.Printer logging = me.mLogging;
            if (logging != null) logging.println(">>>>> Dispatching to " + m.target + " " + m.callback + ": " + m.what);
            // A message of one of the app's isolated processes that has ended is not run: on Android it was in that process's own
            // queue and went with it (megler.Processes.endedProcessOf).
            if (main && megler.Processes.droppedForEnded(m.callback != null ? m.callback : m.target)) { m.recycleUnchecked(); continue; }
            try {
                m.target.dispatchMessage(m);
            } catch (megler.Processes.Exited e) {
                // One of the app's other processes called exit here and has ended (megler.Processes.exiting): the main thread,
                // every process's here, goes on to its next message; another Looper's thread, that process's, ends with it.
                android.util.Log.i("Looper", Thread.currentThread().getName() + ": " + e.getMessage());
                if (!main) return;
            } catch (Throwable t) {
                // (Code of the app's own that called into an ended process's native code, which the call refused: the work of
                // that process, dropped as above; mg_dvm_interp.c, invoke_native.)
                if (main && megler.Processes.endedCodeRefused(t)) continue;
                // (Code of another of the app's processes, one of services alone: that process ends, the rest go on, as on Android
                // its own main thread's exception ends it alone; megler.Processes.endForMainThread.)
                if (main && megler.Processes.endForMainThread(t)) continue;
                // (A message of Google Play services' own, whose process on Android ends alone too; megler.Processes.serviceThrew.)
                if (main && megler.Processes.serviceThrew(t, m.callback != null ? m.callback : m.target)) continue;
                android.util.Log.e("Looper", "uncaught exception on " + Thread.currentThread().getName(), t);
                if (main) throw t;
            }
            if (logging != null) logging.println("<<<<< Finished to " + m.target + " " + m.callback);
            m.recycleUnchecked();
        }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static void clearMainLooperForTest() {}
    public static void setMainLooperForTest(android.os.Looper p0) {}
    public static void setObserver(android.os.Looper.Observer p0) {}
    @Override public String toString() { return "Looper (" + mThread.getName() + ", tid " + mThread.getId() + ") {" + Integer.toHexString(System.identityHashCode(this)) + "}"; }
    public void dump(android.util.Printer pw, String prefix) { pw.println(prefix + toString()); mQueue.dump(pw, prefix + "  ", null); }
    public void dump(android.util.Printer pw, String prefix, android.os.Handler h) { pw.println(prefix + toString()); mQueue.dump(pw, prefix + "  ", h); }
    public void dumpDebug(android.util.proto.ProtoOutputStream p0, long p1) {}
    /* (Android's name: Tencent's and others' measuring puts itself between by reflection.) */
    private android.util.Printer mLogging;
    public void setMessageLogging(android.util.Printer p) { mLogging = p; }
    public void setSlowLogThresholdMs(long p0, long p1) {}
    public void setTraceTag(long p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public interface Observer {
        void dispatchingThrewException(java.lang.Object p0, android.os.Message p1, java.lang.Exception p2);
        java.lang.Object messageDispatchStarting();
        void messageDispatched(java.lang.Object p0, android.os.Message p1);
    }
    // ---- end of generated nested classes
}

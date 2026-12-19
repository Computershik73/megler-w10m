package android.view;

/**
 * A window's input given to native code (Window.takeInputQueue): its native object is the core's AInputQueue
 * (core/src/ndk/mg_ndk.c), which NativeActivity hands its native code (onInputQueueCreated). The window's touches and keys are
 * put into it instead of being dispatched to its views (meglerSend, from megler.DecorView); a key native code finishes
 * unhandled goes on to the window's callback, the activity, as Android's ViewRootImpl hands it to the next stage
 * (meglerUnhandledKey, from the core).
 */
public final class InputQueue {
    public interface Callback { void onInputQueueCreated(InputQueue q); void onInputQueueDestroyed(InputQueue q); }
    public interface FinishedInputEventCallback { void onFinishedInputEvent(Object token, boolean handled); }

    private long mPtr;
    private final Window mWindow;

    private static native long nativeInit(InputQueue owner);
    private static native void nativeDispose(long ptr);
    private static native void nativeTouch(long ptr, int phase, int pointerId, float x, float y);
    private static native void nativeKey(long ptr, int keyCode, boolean down);
    private static native void nativeEvent(long ptr, int[] v, float[] axes);
    /* The axes of a pointer the core's queue holds (mg_ndk.h, MG_INPUT_AXES), and its pointers. */
    private static final int AXES = 32, POINTERS = 10;

    public InputQueue() { this(null); }
    /** Megler: the queue of a window's input, whose unhandled keys go to that window's callback. */
    public InputQueue(Window w) { mWindow = w; mPtr = nativeInit(this); }
    public void dispose() { dispose(false); }
    public void dispose(boolean finalized) { if (mPtr != 0) { nativeDispose(mPtr); mPtr = 0; } }
    public long getNativePtr() { return mPtr; }
    public void sendInputEvent(InputEvent e, Object token, boolean predispatch, FinishedInputEventCallback callback) {
        meglerSend(e);
        if (callback != null) callback.onFinishedInputEvent(token, true);
    }

    /**
     * Megler: an event of the window's, put into the queue whole -- a key with its device, source, meta state and repeat count;
     * a pointer's event (a touch, a mouse's hovering, wheel and buttons, a game controller's sticks) with its source, device,
     * buttons and each pointer's tool and axes -- in the window's coordinates, as Android's ViewRootImpl hands a NativeActivity
     * every event. True when it was taken. Only touches and keys' codes went before, each a touch screen's or a keyboard's.
     */
    public boolean meglerSend(InputEvent e) {
        long p = mPtr;
        if (p == 0) return false;
        if (e instanceof KeyEvent) {
            KeyEvent k = (KeyEvent) e;
            if (k.getAction() != KeyEvent.ACTION_DOWN && k.getAction() != KeyEvent.ACTION_UP) return true;
            int[] v = { 1, k.getAction(), k.getSource(), k.getDeviceId(), k.getMetaState(), k.getFlags(), k.getKeyCode(), k.getScanCode(), k.getRepeatCount(),
                        0, 0, 0, 0, (int) Math.max(0, Math.min(Integer.MAX_VALUE, k.getEventTime() - k.getDownTime())) };
            nativeEvent(p, v, null);
            return true;
        }
        if (!(e instanceof MotionEvent)) return false;
        MotionEvent m = (MotionEvent) e;
        int n = Math.min(m.getPointerCount(), POINTERS);
        int[] v = new int[14 + 2 * n];
        v[0] = 0; v[1] = m.getAction(); v[2] = m.getSource(); v[3] = m.getDeviceId(); v[4] = m.getMetaState(); v[5] = m.getFlags();
        v[9] = m.getButtonState(); v[10] = m.getActionButton(); v[11] = m.getEdgeFlags(); v[12] = n;
        v[13] = (int) Math.max(0, Math.min(Integer.MAX_VALUE, m.getEventTime() - m.getDownTime()));
        float[] axes = new float[n * AXES];
        for (int i = 0; i < n; i++) {
            v[14 + i] = m.getPointerId(i);
            v[14 + n + i] = m.getToolType(i);
            for (int a = 0; a < AXES; a++) axes[i * AXES + a] = m.getAxisValue(a, i);
        }
        nativeEvent(p, v, axes);
        return true;
    }

    /** Megler: a key native code finished without handling it (AInputQueue_finishEvent), from its thread: to the window's callback on the main thread. */
    private void meglerUnhandledKey(final int keyCode, final boolean down) {
        final Window w = mWindow;
        if (w == null) return;
        megler.ViewRoot.mainHandler().post(() -> {
            Window.Callback cb = w.getCallback();
            if (cb == null || w.isDestroyed()) return;
            long t = android.os.SystemClock.uptimeMillis();
            cb.dispatchKeyEvent(new KeyEvent(t, t, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, keyCode, 0));
        });
    }
}

package megler.test.natives;

import android.app.NativeActivity;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;

/**
 * A NativeActivity of the app's own, as KOReader's MainActivity is: its library (jni/natives_activity.c, android.app.lib_name
 * "natives_activity") is started by the framework's NativeActivity and asks this class's own methods through JNI on clazz.
 * Started by Main at the tap after the stack's; Back, which its native code leaves unhandled, finishes it. Each touch its native
 * code reads going down or up comes back here (forward) and is handed to the window's decor view, as Unity 4 and 5 on
 * NativeActivity do with every touch (forwardMotionEventToDalvik): the decor gives it to the activity and its views -- here
 * to onTouchEvent -- not to the native code's input queue again.
 */
public final class Glue extends NativeActivity {
    private static final String T = "NativesActivity";

    @Override
    protected void onCreate(Bundle state) {
        Log.i(T, "Java onCreate");
        super.onCreate(state);
    }

    /** Asked by the native code, on the main thread and from its own. */
    public int answer(int x) { return 2 * x + 1; }
    public String greeting() { return "hello from " + getClass().getSimpleName(); }

    /** A touch the native code read, handed back from its thread: to the window's decor view on the main thread, as Unity's Java does. */
    public void forward(final int action, final float x, final float y) {
        final long t = SystemClock.uptimeMillis();
        runOnUiThread(new Runnable() {
            @Override public void run() {
                MotionEvent e = MotionEvent.obtain(t, t, action, x, y, 0);
                getWindow().getDecorView().dispatchTouchEvent(e);
                e.recycle();
            }
        });
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_UP)
            Log.i(T, "Java onTouchEvent " + (a == MotionEvent.ACTION_DOWN ? "down" : "up") + " at " + (int) e.getX() + "," + (int) e.getY());
        return true;
    }

    @Override
    public void onBackPressed() {
        Log.i(T, "Java onBackPressed");
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.i(T, "Java onDestroy");
    }
}

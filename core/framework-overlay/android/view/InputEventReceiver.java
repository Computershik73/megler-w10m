// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden receiver of a window's events from the system, by its name, for what others look up
// by it (android.view.ViewRootImpl). Events come to a window by megler.ViewRoot here, and there is none of these.
package android.view;

import android.os.Looper;

public abstract class InputEventReceiver {
    private long mReceiverPtr;
    private InputChannel mInputChannel;

    public InputEventReceiver(InputChannel inputChannel, Looper looper) {
        if (inputChannel == null) throw new IllegalArgumentException("inputChannel must not be null");
        if (looper == null) throw new IllegalArgumentException("looper must not be null");
        mInputChannel = inputChannel;
    }
    public void dispose() { mReceiverPtr = 0; mInputChannel = null; }
    public void onInputEvent(InputEvent event) { finishInputEvent(event, false); }
    public void onBatchedInputEventPending(int source) {}
    public final void finishInputEvent(InputEvent event, boolean handled) { if (event == null) throw new IllegalArgumentException("event must not be null"); }
}

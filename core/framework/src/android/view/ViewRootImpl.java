package android.view;

import android.graphics.Rect;

/**
 * The root of a window's view tree, by the name Android gives it. Here that root is megler.ViewRoot, and this one is its word for those who reach it by reflection: a view's window has one
 * (View.getViewRootImpl), which has the window's root view and the part of it the bars and the keyboard cover (mAttachInfo.mVisibleInsets). AndroidX's WindowInsetsCompat finds the keyboard by
 * that before Android 11, where the window does not make room for it: in Flutter apps on phones whose ANGLE draws at Direct3D 9_x, which are told Android 9 (report 411's log: "Failed to get
 * visible insets").
 *
 * And the name alone matters: TikTok Lite's MainLooperOptService takes Class.forName of it among other framework classes and, when one is missing, leaves its state unmade, which its
 * MainActivity.onResume then met as a NullPointerException.
 *
 * And what it keeps of the events on their way through it. Kuaishou, once its server has told it to, puts a list of its own into WindowManagerGlobal's mRoots and, as a window's root comes into it, fills
 * that root's store of QueuedInputEvents and gives it an InputEventCompatProcessor of its own, to finish an event by hand should the main thread stand still. It asks for each of these by its name, takes
 * the empty ones for empty, and ended for the first that was not there. The events of this layer come another way (megler.ViewRoot): the store is a store, and the rest is empty.
 */
public final class ViewRootImpl {
    private final View mView;
    final View.AttachInfo mAttachInfo;
    private ViewRootImpl(View root) {
        mView = root;
        mAttachInfo = new View.AttachInfo();
        mAttachInfo.mRootView = root;
        mAttachInfo.mViewRootImpl = this;
    }
    public View getView() { return mView; }
    /** megler.ViewRoot: the one of its window, and what covers the window now. */
    public static ViewRootImpl meglerOf(View root) { return new ViewRootImpl(root); }
    public ViewRootImpl meglerInsets(WindowInsets now) {
        if (now == null) mAttachInfo.mVisibleInsets.setEmpty();
        else mAttachInfo.mVisibleInsets.set(now.getSystemWindowInsetLeft(), now.getSystemWindowInsetTop(), now.getSystemWindowInsetRight(), now.getSystemWindowInsetBottom());
        mAttachInfo.mHandler = mView.getHandler();
        return this;
    }

    private static final int MAX_QUEUED_INPUT_EVENT_POOL_SIZE = 10;
    /** Android's: an event that waits to be given to the views, or a used one kept for the next. */
    private static final class QueuedInputEvent {
        public static final int FLAG_DELIVER_POST_IME = 1, FLAG_DEFERRED = 1 << 1, FLAG_FINISHED = 1 << 2, FLAG_FINISHED_HANDLED = 1 << 3, FLAG_RESYNTHESIZED = 1 << 4, FLAG_UNHANDLED = 1 << 5,
            FLAG_MODIFIED_FOR_COMPATIBILITY = 1 << 6;
        public QueuedInputEvent mNext;
        public InputEvent mEvent;
        public InputEventReceiver mReceiver;
        public int mFlags;
    }
    private QueuedInputEvent mQueuedInputEventPool;
    private int mQueuedInputEventPoolSize;
    private QueuedInputEvent mPendingInputEventHead, mPendingInputEventTail;
    private int mPendingInputEventCount;
    private InputEventReceiver mInputEventReceiver;
    private InputEventCompatProcessor mInputCompatProcessor;
    private InputQueue mInputQueue;
    private boolean mWindowFocusChanged;
    /** Android's: one of the steps an event takes on its way. */
    abstract static class InputStage { InputStage mNext; }
    private InputStage mFirstInputStage, mFirstPostImeInputStage, mSyntheticInputStage;
    private QueuedInputEvent obtainQueuedInputEvent(InputEvent event, InputEventReceiver receiver, int flags) {
        QueuedInputEvent q = mQueuedInputEventPool;
        if (q != null) {
            mQueuedInputEventPoolSize -= 1;
            mQueuedInputEventPool = q.mNext;
            q.mNext = null;
        } else q = new QueuedInputEvent();
        q.mEvent = event;
        q.mReceiver = receiver;
        q.mFlags = flags;
        return q;
    }
    private void recycleQueuedInputEvent(QueuedInputEvent q) {
        q.mEvent = null;
        q.mReceiver = null;
        if (mQueuedInputEventPoolSize >= MAX_QUEUED_INPUT_EVENT_POOL_SIZE) return;
        mQueuedInputEventPoolSize += 1;
        q.mNext = mQueuedInputEventPool;
        mQueuedInputEventPool = q;
    }
}

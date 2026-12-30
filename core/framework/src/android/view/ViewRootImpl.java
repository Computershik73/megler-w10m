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
}

package android.view;

import android.content.res.Resources;
import android.graphics.Rect;
import android.widget.PopupWindow;
import android.widget.TextView;

/**
 * A view's tooltip (setTooltipText), as Android's View and TooltipPopup have it: over the finger that presses the view long, where nothing else came
 * of that, and for a moment after it is lifted; under a mouse that has stood still over the view for half a second, until it goes. One at a time, and
 * none once a window is touched or a key is pressed. (There was none: a toolbar's pictures did not say what they are for.)
 */
final class MeglerTooltip {
    private static MeglerTooltip sShown;
    private static final int NOWHERE = Integer.MAX_VALUE;
    private final View mView;
    CharSequence text;
    private PopupWindow mPopup;
    private boolean mByPress;
    /* Where the mouse stands. */
    private int mX = NOWHERE, mY = NOWHERE;
    private final Runnable mShow = () -> show(mX, mY, false, false), mHide = this::hide;

    MeglerTooltip(View v) { mView = v; }

    boolean pressed(int x, int y, boolean finger) {
        mView.removeCallbacks(mShow);
        mView.removeCallbacks(mHide);
        return mView.isEnabled() && show(x, y, true, finger);
    }
    /* The finger, or the key, that brought it is up. */
    void released() {
        if (mPopup == null) return;
        mView.removeCallbacks(mHide);
        mView.postDelayed(mHide, ViewConfiguration.getLongPressTooltipHideTimeout());
    }
    boolean hovered(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
            mX = mY = NOWHERE;
            if (!mByPress) hide();
            return false;
        }
        if (e.getActionMasked() != MotionEvent.ACTION_HOVER_MOVE) return false;
        final int x = (int) e.getX(), y = (int) e.getY(), slop = ViewConfiguration.get(mView.getContext()).getScaledHoverSlop();
        if (mByPress || mX != NOWHERE && Math.abs(x - mX) <= slop && Math.abs(y - mY) <= slop) return true;
        mX = x;
        mY = y;
        if (mPopup == null) {
            mView.removeCallbacks(mShow);
            mView.postDelayed(mShow, ViewConfiguration.getHoverTooltipShowTimeout());
        }
        mView.removeCallbacks(mHide);
        mView.postDelayed(mHide, ViewConfiguration.getHoverTooltipHideTimeout());
        return true;
    }
    static void hideShown() { if (sShown != null) sShown.hide(); }
    static void goes(KeyEvent key) {
        if (sShown == null) return;
        if (key != null && key.getAction() == KeyEvent.ACTION_UP) sShown.released();
        else if (key == null || key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) sShown.hide();
    }
    void hide() {
        mView.removeCallbacks(mShow);
        if (mPopup == null) return;
        mPopup.dismiss();
        mPopup = null;
        mByPress = false;
        mX = mY = NOWHERE;
        if (sShown == this) sShown = null;
    }

    private boolean show(int x, int y, boolean byPress, boolean finger) {
        if (!mView.isAttachedToWindow() || text == null || text.length() == 0) return false;
        hideShown();
        mByPress = byPress;
        final View content = LayoutInflater.from(mView.getContext()).inflate(megler.IR.layout.tooltip, null);
        ((TextView) content.findViewById(megler.IR.id.message)).setText(text);
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        final int w = content.getMeasuredWidth(), h = content.getMeasuredHeight();
        final Resources r = mView.getResources();
        final int precise = r.getDimensionPixelOffset(megler.IR.dimen.tooltip_precise_anchor_threshold), extra = r.getDimensionPixelOffset(megler.IR.dimen.tooltip_precise_anchor_extra_offset);
        final int away = r.getDimensionPixelOffset(finger ? megler.IR.dimen.tooltip_y_offset_touch : megler.IR.dimen.tooltip_y_offset_non_touch);
        /* By the place itself in a view that is large, else by the view: over it under a finger, below it under a mouse, or the other way where there is no room. */
        final boolean wide = mView.getWidth() >= precise, tall = mView.getHeight() >= precise;
        final int[] at = new int[2];
        final Rect frame = new Rect();
        mView.getLocationOnScreen(at);
        mView.getWindowVisibleDisplayFrame(frame);
        final int above = (tall ? y - extra : 0) - away - h, below = (tall ? y + extra : mView.getHeight()) + away;
        final int to = finger ? at[1] + above >= frame.top ? above : below : at[1] + below + h <= frame.bottom ? below : above;
        mPopup = new PopupWindow(content, w, h, false);
        mPopup.setTouchable(false);
        mPopup.setAnimationStyle(megler.IR.style.Animation_Tooltip);
        mPopup.showAsDropDown(mView, (wide ? x : mView.getWidth() / 2) - w / 2, to - mView.getHeight());
        sShown = this;
        return true;
    }
}

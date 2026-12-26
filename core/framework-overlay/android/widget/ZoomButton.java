package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/** Megler: a picture button that clicks again and again while it is held after a long press, as Android's. */
@Deprecated
public class ZoomButton extends ImageButton implements View.OnLongClickListener {
    private long mZoomSpeed = 1000;
    private boolean mInLongPress;
    private final Runnable mAgain = new Runnable() {
        @Override public void run() {
            if (!hasOnClickListeners() || !mInLongPress || !isEnabled()) return;
            callOnClick();
            postDelayed(this, mZoomSpeed);
        }
    };
    public ZoomButton(Context c) { this(c, null); }
    public ZoomButton(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public ZoomButton(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public ZoomButton(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        setOnLongClickListener(this);
    }
    public void setZoomSpeed(long ms) { mZoomSpeed = ms; }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_CANCEL || e.getAction() == MotionEvent.ACTION_UP) mInLongPress = false;
        return super.onTouchEvent(e);
    }
    @Override public boolean onKeyUp(int code, KeyEvent e) {
        mInLongPress = false;
        return super.onKeyUp(code, e);
    }
    @Override public boolean onLongClick(View v) {
        mInLongPress = true;
        post(mAgain);
        return true;
    }
    /* (One that can be pressed no more is let go of, or it would click on as it is enabled again.) */
    @Override public void setEnabled(boolean enabled) {
        if (!enabled) setPressed(false);
        super.setEnabled(enabled);
    }
    @Override public boolean dispatchUnhandledMove(View focused, int direction) {
        clearFocus();
        return super.dispatchUnhandledMove(focused, direction);
    }
    @Override public CharSequence getAccessibilityClassName() { return ZoomButton.class.getName(); }
}

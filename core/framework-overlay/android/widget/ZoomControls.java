package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.AlphaAnimation;

/** Megler: a button to come closer and one to go back, side by side, which fade in and out, as Android's. */
@Deprecated
public class ZoomControls extends LinearLayout {
    private final ZoomButton mZoomIn, mZoomOut;
    public ZoomControls(Context c) { this(c, null); }
    public ZoomControls(Context c, AttributeSet attrs) {
        super(c, attrs);
        setFocusable(false);
        LayoutInflater.from(c).inflate(megler.IR.layout.zoom_controls, this, true);
        mZoomIn = findViewById(megler.IR.id.zoomIn);
        mZoomOut = findViewById(megler.IR.id.zoomOut);
    }
    public void setOnZoomInClickListener(View.OnClickListener l) { mZoomIn.setOnClickListener(l); }
    public void setOnZoomOutClickListener(View.OnClickListener l) { mZoomOut.setOnClickListener(l); }
    public void setZoomSpeed(long ms) {
        mZoomIn.setZoomSpeed(ms);
        mZoomOut.setZoomSpeed(ms);
    }
    /* (What is under it does not get its touches.) */
    @Override public boolean onTouchEvent(MotionEvent e) { return true; }
    public void show() { fade(VISIBLE, 0f, 1f); }
    public void hide() { fade(GONE, 1f, 0f); }
    private void fade(int visibility, float from, float to) {
        final AlphaAnimation a = new AlphaAnimation(from, to);
        a.setDuration(500);
        startAnimation(a);
        setVisibility(visibility);
    }
    public void setIsZoomInEnabled(boolean enabled) { mZoomIn.setEnabled(enabled); }
    public void setIsZoomOutEnabled(boolean enabled) { mZoomOut.setEnabled(enabled); }
    @Override public boolean hasFocus() { return mZoomIn.hasFocus() || mZoomOut.hasFocus(); }
    @Override public CharSequence getAccessibilityClassName() { return ZoomControls.class.getName(); }
}

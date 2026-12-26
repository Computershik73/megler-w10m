package android.widget;

import android.content.Context;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.util.AttributeSet;
import java.util.Calendar;

/** Megler: the time as text, with its seconds, as Android's before TextClock: made anew at each second, by the phone's 12 or 24 hours. */
@Deprecated
public class DigitalClock extends TextView {
    private Calendar mCalendar;
    private boolean mStopped = true;
    private final Runnable mTick = new Runnable() {
        @Override public void run() {
            if (mStopped) return;
            mCalendar.setTimeInMillis(System.currentTimeMillis());
            setText(DateFormat.format(DateFormat.is24HourFormat(getContext()) ? "H:mm:ss" : "h:mm:ss aa", mCalendar));
            invalidate();
            final long now = SystemClock.uptimeMillis();
            getHandler().postAtTime(this, now + (1000 - now % 1000));
        }
    };
    public DigitalClock(Context c) { this(c, null); }
    public DigitalClock(Context c, AttributeSet attrs) {
        super(c, attrs);
        mCalendar = Calendar.getInstance();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mStopped = false;
        mTick.run();
    }
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mStopped = true;
        removeCallbacks(mTick);
    }
    @Override public CharSequence getAccessibilityClassName() { return DigitalClock.class.getName(); }
}

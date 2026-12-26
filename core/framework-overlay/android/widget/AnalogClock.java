package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.util.AttributeSet;
import android.view.View;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * Megler: a dial with its hands, as Android's: each a picture (the platform's own where the app names none), the hands turned round the dial's middle, all of it
 * made smaller where there is less room than the dial is wide. Drawn anew each minute, or each second with a second hand, while it is seen.
 */
@Deprecated
public class AnalogClock extends View {
    /* The dial, then the hands from the lowest to the highest. */
    private static final int DIAL = 0, HOUR = 1, MINUTE = 2, SECOND = 3;
    private final Drawable[] mPictures = new Drawable[4];
    private final ColorStateList[] mTints = new ColorStateList[4];
    private final BlendMode[] mTintModes = new BlendMode[4];
    private ZoneId mZone;
    private boolean mSeen;
    private float mHour, mMinute, mSecond;
    private final Runnable mTick = new Runnable() {
        @Override public void run() {
            removeCallbacks(this);
            if (!mSeen) return;
            onTimeChanged();
            final long every = mPictures[SECOND] != null ? 1000 : 60000;
            postDelayed(this, every - System.currentTimeMillis() % every);
        }
    };
    public AnalogClock(Context c) { this(c, null); }
    public AnalogClock(Context c, AttributeSet attrs) { this(c, attrs, 0); }
    public AnalogClock(Context c, AttributeSet attrs, int defStyleAttr) { this(c, attrs, defStyleAttr, 0); }
    public AnalogClock(Context c, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(c, attrs, defStyleAttr, defStyleRes);
        final TypedArray a = c.obtainStyledAttributes(attrs, android.R.styleable.AnalogClock, defStyleAttr, defStyleRes);
        final int[] pictures = { android.R.styleable.AnalogClock_dial, android.R.styleable.AnalogClock_hand_hour, android.R.styleable.AnalogClock_hand_minute, android.R.styleable.AnalogClock_hand_second };
        final int[] tints = { android.R.styleable.AnalogClock_dialTint, android.R.styleable.AnalogClock_hand_hourTint, android.R.styleable.AnalogClock_hand_minuteTint, android.R.styleable.AnalogClock_hand_secondTint };
        final int[] modes = { android.R.styleable.AnalogClock_dialTintMode, android.R.styleable.AnalogClock_hand_hourTintMode, android.R.styleable.AnalogClock_hand_minuteTintMode, android.R.styleable.AnalogClock_hand_secondTintMode };
        final int[] platform = { megler.IR.drawable.clock_dial, megler.IR.drawable.clock_hand_hour, megler.IR.drawable.clock_hand_minute, 0 };
        /* (The platform's resources here are Android 9's, which have the dial and two hands alone to ask for.) */
        final int known = a.length();
        for (int i = 0; i < 4; i++) {
            Drawable d = pictures[i] < known ? a.getDrawable(pictures[i]) : null;
            if (d == null && platform[i] != 0) d = c.getDrawable(platform[i]);
            if (tints[i] < known) mTints[i] = a.getColorStateList(tints[i]);
            if (modes[i] < known) mTintModes[i] = Drawable.parseBlendMode(a.getInt(modes[i], -1), null);
            put(i, d);
        }
        if (android.R.styleable.AnalogClock_timeZone < known) mZone = zone(a.getString(android.R.styleable.AnalogClock_timeZone));
        a.recycle();
        onTimeChanged();
    }
    private void put(int which, Drawable d) {
        if (d != null && (mTints[which] != null || mTintModes[which] != null)) {
            d = d.mutate();
            if (mTints[which] != null) d.setTintList(mTints[which]);
            if (mTintModes[which] != null) d.setTintBlendMode(mTintModes[which]);
        }
        final boolean ticks = which == SECOND && (d != null) != (mPictures[SECOND] != null);
        mPictures[which] = d;
        if (which == DIAL) requestLayout();
        if (ticks) mTick.run();
        invalidate();
    }
    private void tint(int which, ColorStateList list, BlendMode mode) {
        mTints[which] = list;
        mTintModes[which] = mode;
        put(which, mPictures[which]);
    }
    public void setDial(Icon icon) { put(DIAL, icon.loadDrawable(getContext())); }
    public void setHourHand(Icon icon) { put(HOUR, icon.loadDrawable(getContext())); }
    public void setMinuteHand(Icon icon) { put(MINUTE, icon.loadDrawable(getContext())); }
    public void setSecondHand(Icon icon) { put(SECOND, icon == null ? null : icon.loadDrawable(getContext())); }
    public void setDialTintList(ColorStateList t) { tint(DIAL, t, mTintModes[DIAL]); }
    public ColorStateList getDialTintList() { return mTints[DIAL]; }
    public void setDialTintBlendMode(BlendMode m) { tint(DIAL, mTints[DIAL], m); }
    public BlendMode getDialTintBlendMode() { return mTintModes[DIAL]; }
    public void setHourHandTintList(ColorStateList t) { tint(HOUR, t, mTintModes[HOUR]); }
    public ColorStateList getHourHandTintList() { return mTints[HOUR]; }
    public void setHourHandTintBlendMode(BlendMode m) { tint(HOUR, mTints[HOUR], m); }
    public BlendMode getHourHandTintBlendMode() { return mTintModes[HOUR]; }
    public void setMinuteHandTintList(ColorStateList t) { tint(MINUTE, t, mTintModes[MINUTE]); }
    public ColorStateList getMinuteHandTintList() { return mTints[MINUTE]; }
    public void setMinuteHandTintBlendMode(BlendMode m) { tint(MINUTE, mTints[MINUTE], m); }
    public BlendMode getMinuteHandTintBlendMode() { return mTintModes[MINUTE]; }
    public void setSecondHandTintList(ColorStateList t) { tint(SECOND, t, mTintModes[SECOND]); }
    public ColorStateList getSecondHandTintList() { return mTints[SECOND]; }
    public void setSecondHandTintBlendMode(BlendMode m) { tint(SECOND, mTints[SECOND], m); }
    public BlendMode getSecondHandTintBlendMode() { return mTintModes[SECOND]; }
    /* (Null: the phone's, whatever it is then.) */
    private static ZoneId zone(String id) {
        if (id == null) return null;
        try { return ZoneId.of(id); } catch (java.time.DateTimeException e) { return null; }
    }
    public String getTimeZone() { return mZone == null ? null : mZone.getId(); }
    public void setTimeZone(String id) {
        mZone = zone(id);
        onTimeChanged();
    }
    public void setClockEventDelegate(TextClock.ClockEventDelegate delegate) {}
    protected Instant now() { return Instant.now(); }
    protected void onTimeChanged() {
        final LocalTime t = now().atZone(mZone == null ? ZoneId.of(java.util.TimeZone.getDefault().getID(), ZoneId.SHORT_IDS) : mZone).toLocalTime();
        mSecond = t.getSecond();
        mMinute = t.getMinute() + mSecond / 60f;
        mHour = t.getHour() + mMinute / 60f;
        setContentDescription(android.text.format.DateUtils.formatDateTime(getContext(), now().toEpochMilli(),
            android.text.format.DateUtils.FORMAT_SHOW_TIME | (android.text.format.DateFormat.is24HourFormat(getContext()) ? android.text.format.DateUtils.FORMAT_24HOUR : 0)));
        invalidate();
    }
    @Override public void onVisibilityAggregated(boolean seen) {
        super.onVisibilityAggregated(seen);
        mSeen = seen;
        mTick.run();
    }
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mSeen = false;
        removeCallbacks(mTick);
    }
    @Override protected void onMeasure(int ws, int hs) {
        final int w = mPictures[DIAL].getIntrinsicWidth(), h = mPictures[DIAL].getIntrinsicHeight();
        final int maxW = MeasureSpec.getSize(ws), maxH = MeasureSpec.getSize(hs);
        float scale = 1;
        if (MeasureSpec.getMode(ws) != MeasureSpec.UNSPECIFIED && maxW < w) scale = (float) maxW / w;
        if (MeasureSpec.getMode(hs) != MeasureSpec.UNSPECIFIED && maxH < h) scale = Math.min(scale, (float) maxH / h);
        setMeasuredDimension(resolveSizeAndState((int) (w * scale), ws, 0), resolveSizeAndState((int) (h * scale), hs, 0));
    }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        final int w = mPictures[DIAL].getIntrinsicWidth(), h = mPictures[DIAL].getIntrinsicHeight(), x = getWidth() / 2, y = getHeight() / 2;
        final float scale = Math.min(1, Math.min((float) getWidth() / w, (float) getHeight() / h));
        final float[] turned = { 0, mHour / 12 * 360, mMinute / 60 * 360, mSecond / 60 * 360 };
        final int save = c.save();
        if (scale < 1) c.scale(scale, scale, x, y);
        for (int i = 0; i < 4; i++) {
            final Drawable d = mPictures[i];
            if (d == null) continue;
            final int dw = d.getIntrinsicWidth() / 2, dh = d.getIntrinsicHeight() / 2;
            d.setBounds(x - dw, y - dh, x + dw, y + dh);
            c.save();
            c.rotate(turned[i], x, y);
            d.draw(c);
            c.restore();
        }
        c.restoreToCount(save);
    }
}

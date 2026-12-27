// Overlay of core/framework/src/android/graphics/drawable/RippleDrawable.java (tools/build-framework.sh).
// Written anew, as Android 14's. A press sends a circle with a soft edge out from the finger, towards the middle of the bounds and as far as they
// reach; it stays half grown for as long as the finger is down, and goes on and fades once that is up. The focus and a mouse over it shade all that
// the circle may cover: six tenths of the ripple's colour where a key has brought the focus, two tenths under the mouse or in a window without the
// focus. Both show within the mask's shape alone, or where there is no mask within the content's, and out of the bounds only from a ripple that has
// neither. The mask is a layer that is not drawn, by its id, as apps look for it (Material's buttons give it their new shape).
//
// Why. The original drew a flat highlight over the rectangle of the bounds while pressed: nothing moved, a button with round corners lit up square, and
// the rows of a list flashed under every drag (the press waits for the finger there now: android.view.View's onTouchEvent, in this overlay too).
//
// What is left out is the sparkle that runs along the circle's edge since Android 12: a program for the graphics card, noise in the effect colour.
// And a ripple with neither mask nor content is not drawn over the view's parent (Drawable.isProjected): what of it reaches out of the view is cut
// off, so its shade is no wider than the view here.
package android.graphics.drawable;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.os.Looper;
import android.view.animation.AnimationUtils;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import java.util.ArrayList;

/** The content's layers, with what a press, the focus and a mouse do to them in the ripple's colour. */
public class RippleDrawable extends LayerDrawable {
    public static final int RADIUS_AUTO = -1, STYLE_PATTERNED = 1, STYLE_SOLID = 0;
    /* A circle comes in so many milliseconds and goes in so many, the shade in as many either way; and there are no more circles at once than that. */
    private static final int COMES = 450, GOES = 375, SHADES = 80, MOST = 10;
    private static final TimeInterpolator FAST_THEN_SLOW = new PathInterpolator(0.4f, 0, 0.2f, 1), EVEN = new LinearInterpolator();
    /* How strong a circle is from its middle out to one and a half of its radius, where it ends: 1 - smoothstep(1/2, 3/2). */
    private static final int STEPS = 9;
    private static final float[] SOFT_AT = new float[STEPS + 1];
    private static final int[] SOFT_ALPHA = new int[STEPS + 1];
    static {
        SOFT_ALPHA[0] = 255;
        for (int i = 0; i < STEPS; i++) {
            float x = i / (STEPS - 1f);
            SOFT_AT[i + 1] = (0.5f + x) / 1.5f;
            SOFT_ALPHA[i + 1] = Math.round(255 * (1 - x * x * (3 - 2 * x)));
        }
    }

    private ColorStateList mColor, mEffect = ColorStateList.valueOf(0x8DFFFFFF);
    private int mRadius = RADIUS_AUTO;
    /* Where the finger is, for the next circle; and what the circles go to the middle of: the bounds, or what the view says (a checkbox: its button). */
    private float mX, mY;
    private boolean mTouched;
    private final Rect mHotspot = new Rect();
    private boolean mHotspotSaid;
    /* Pressed; a circle is to begin, and those there are to go on, at the next drawing. */
    private boolean mActive, mBegins, mEnds;
    private ArrayList<Circle> mCircles;
    private float mShade, mShadeTo;
    private ValueAnimator mShading;
    private Paint mPaint, mWithin;
    private Outline mOutline;
    private Path mCorners;
    private int mSoftColor;
    private Matrix mPlace;

    public RippleDrawable(ColorStateList color, Drawable content, Drawable mask) {
        if (color == null) throw new IllegalArgumentException("RippleDrawable requires a non-null color");
        if (content != null) add(content);
        if (mask != null) setId(add(mask), android.R.id.mask);
        mColor = color;
    }
    /** Megler: the ripple a copy of this one begins as (LayerDrawable.meglerCopy, which gives it the layers' copies). */
    @Override LayerDrawable meglerNewEmpty(android.content.res.Resources res) {
        RippleDrawable r = new RippleDrawable(mColor, null, null);
        r.mEffect = mEffect;
        r.mRadius = mRadius;
        return r;
    }
    public void setColor(ColorStateList c) {
        if (c == null) throw new IllegalArgumentException("color cannot be null");
        mColor = c;
        invalidateSelf();
    }
    public void setEffectColor(ColorStateList c) { mEffect = c; invalidateSelf(); }
    public ColorStateList getEffectColor() { return mEffect; }
    public void setRadius(int r) { mRadius = r; invalidateSelf(); }
    public int getRadius() { return mRadius; }
    private Drawable mask() { return findDrawableByLayerId(android.R.id.mask); }
    private boolean bounded() { return getNumberOfLayers() > 0; }
    private float radius() { return mRadius >= 0 ? mRadius : (float) Math.sqrt((mHotspot.width() * mHotspot.width() + mHotspot.height() * mHotspot.height()) / 4f); }

    // ---- what it is told
    @Override public boolean isStateful() { return true; }
    @Override public boolean hasFocusStateSpecified() { return true; }
    @Override protected boolean onStateChange(int[] s) {
        final boolean changed = super.onStateChange(s);
        boolean enabled = false, pressed = false, focused = false, over = false, window = false;
        for (int v : s) {
            if (v == android.R.attr.state_enabled) enabled = true;
            else if (v == android.R.attr.state_pressed) pressed = true;
            else if (v == android.R.attr.state_focused) focused = true;
            else if (v == android.R.attr.state_hovered) over = true;
            else if (v == android.R.attr.state_window_focused) window = true;
        }
        if (mActive != (enabled && pressed)) {
            mActive = !mActive;
            if (mActive) mBegins = true; else mEnds = true;
            invalidateSelf();
        }
        /* (Pressed, it keeps the shade it had.) */
        if (!focused && !over) shadeTo(0); else if (!pressed) shadeTo(focused && window ? 0.6f : 0.2f);
        return changed;
    }
    private void shadeTo(float to) {
        if (to == mShadeTo) return;
        mShadeTo = to;
        if (mShading != null) mShading.cancel();
        mShading = null;
        if (Looper.myLooper() == null) { mShade = to; invalidateSelf(); return; }
        mShading = ValueAnimator.ofFloat(mShade, to);
        mShading.setDuration(SHADES);
        mShading.setInterpolator(EVEN);
        mShading.addUpdateListener(a -> { mShade = (Float) a.getAnimatedValue(); invalidateSelf(); });
        mShading.start();
    }
    @Override public void setHotspot(float x, float y) { mX = x; mY = y; mTouched = true; }
    @Override public void setHotspotBounds(int l, int t, int r, int b) { mHotspotSaid = true; mHotspot.set(l, t, r, b); }
    @Override public void getHotspotBounds(Rect out) { out.set(mHotspot); }
    @Override protected void onBoundsChange(Rect b) {
        super.onBoundsChange(b);
        if (!mHotspotSaid) mHotspot.set(b);
        invalidateSelf();
    }
    @Override public boolean setVisible(boolean visible, boolean restart) {
        final boolean changed = super.setVisible(visible, restart);
        if (!visible) settle();
        else if (changed) jumpToCurrentState();
        return changed;
    }
    @Override public void jumpToCurrentState() { super.jumpToCurrentState(); settle(); }
    /* The shade is what it was on its way to, and the circles are gone. */
    private void settle() {
        if (mShading != null) mShading.end();
        mShading = null;
        if (mCircles != null) for (Circle c : new ArrayList<>(mCircles)) c.over();
    }

    // ---- the circles
    /* How far one has come (`way`): halfway while it is held, all the way when it has gone. */
    private final class Circle extends AnimatorListenerAdapter implements ValueAnimator.AnimatorUpdateListener {
        final float x, y;
        final long since = AnimationUtils.currentAnimationTimeMillis();
        float way;
        private ValueAnimator run;
        private boolean goes;
        Circle(float x, float y) {
            this.x = x;
            this.y = y;
            run(0, 0.5f, COMES, FAST_THEN_SLOW, 0);
        }
        private void run(float from, float to, int time, TimeInterpolator pace, long wait) {
            if (Looper.myLooper() == null) { way = to; return; }
            ValueAnimator a = ValueAnimator.ofFloat(from, to);
            a.setDuration(time);
            a.setInterpolator(pace);
            a.setStartDelay(wait);
            a.addUpdateListener(this);
            if (goes) a.addListener(this);
            run = a;
            a.start();
        }
        /* The finger is up: on, once it has come. */
        void go() {
            if (goes) return;
            goes = true;
            final ValueAnimator coming = run;
            run(0.5f, 1, GOES, EVEN, Math.max(0, COMES - (AnimationUtils.currentAnimationTimeMillis() - since)));
            if (run == coming) over();
        }
        void over() {
            mCircles.remove(this);
            if (run != null) { run.removeAllListeners(); run.removeAllUpdateListeners(); run.cancel(); }
            invalidateSelf();
        }
        @Override public void onAnimationUpdate(ValueAnimator a) {
            /* (The one that comes is still on its way while the other waits.) */
            way = (Float) a.getAnimatedValue();
            invalidateSelf();
        }
        @Override public void onAnimationEnd(Animator a) { over(); }
        void draw(Canvas c, float cx, float cy, float most, int color) {
            final float in = Math.min(1, way / 0.13f), out = way <= 0.4f ? 0 : (way - 0.4f) / 0.6f, to = Math.min(1, 2 * way), radius = most * way;
            final int alpha = (int) ((color >>> 24) * Math.min(in, 1 - out) + 0.5f);
            if (alpha <= 0 || radius <= 0) return;
            final float px = x + (cx - x) * to, py = y + (cy - y) * to, end = 1.5f * radius;
            if (mPlace == null) mPlace = new Matrix();
            mPlace.setScale(end, end);
            mPlace.postTranslate(px, py);
            final Shader soft = soft(color | 0xFF000000);
            soft.setLocalMatrix(mPlace);
            mPaint.setShader(soft);
            mPaint.setColor(alpha << 24);
            /* (All of it, or what of it lies in the circle it goes to.) */
            if (Math.hypot(px - cx, py - cy) + end <= most) c.drawCircle(px, py, end, mPaint); else c.drawCircle(cx, cy, most, mPaint);
            mPaint.setShader(null);
        }
    }
    /* (One for each drawing: what has been recorded is drawn later, on another thread.) */
    private Shader soft(int color) {
        final int[] c = new int[STEPS + 1];
        for (int i = 0; i <= STEPS; i++) c[i] = color & 0xFFFFFF | SOFT_ALPHA[i] << 24;
        return new RadialGradient(0, 0, 1, c, SOFT_AT, Shader.TileMode.CLAMP);
    }

    // ---- drawing
    @Override public void draw(Canvas c) {
        final Rect b = getBounds();
        final boolean bounded = bounded();
        final int save = c.save();
        if (bounded) c.clipRect(b);
        content(c);
        /* (An end is that of the circles there are, whatever came after it: a list that puts its selector round the row that is pressed takes it out of
           the pressed state and back before anything is drawn, and the new circle went as if the finger were up. One that began and ended since goes too.) */
        if (mEnds) {
            mEnds = false;
            if (mCircles != null) for (Circle o : new ArrayList<>(mCircles)) o.go();
        }
        if (mBegins) {
            mBegins = false;
            if (mCircles == null) mCircles = new ArrayList<>();
            if (mCircles.size() < MOST) {
                final Circle o = new Circle(mTouched ? mX : mHotspot.exactCenterX(), mTouched ? mY : mHotspot.exactCenterY());
                mCircles.add(o);
                if (!mActive) o.go();
            }
            mTouched = false;
        }
        if (mShade > 0 || mCircles != null && !mCircles.isEmpty()) {
            final Drawable mask = mask();
            final boolean shaped = bounded && shaped(mask) && !clipped(c, mask);
            if (shaped) c.saveLayer(b.left, b.top, b.right, b.bottom, null);
            effects(c, bounded);
            if (shaped) {
                if (mWithin == null) (mWithin = new Paint()).setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                c.saveLayer(b.left, b.top, b.right, b.bottom, mWithin);
                if (mask != null) mask.draw(c); else content(c);
            }
        }
        c.restoreToCount(save);
    }
    private void content(Canvas c) { for (Layer y : mLayers) if (y.d != null && y.id != android.R.id.mask) y.d.draw(c); }
    private void effects(Canvas c, boolean bounded) {
        final float cx = mHotspot.exactCenterX(), cy = mHotspot.exactCenterY(), r = radius();
        final int color = mColor.getColorForState(getState(), 0xFF000000), shade = (int) ((color >>> 24) * mShade + 0.5f);
        if (mPaint == null) mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (shade > 0) {
            mPaint.setColor(color & 0xFFFFFF | shade << 24);
            c.drawCircle(cx, cy, bounded ? r : Math.min(r, Math.max(mHotspot.width(), mHotspot.height()) / 2f), mPaint);
        }
        if (mCircles != null) for (int i = 0; i < mCircles.size(); i++) mCircles.get(i).draw(c, cx, cy, r, color);
    }
    /* Whether it shows in another shape than its bounds: the mask's, or the content's. */
    private boolean shaped(Drawable mask) {
        if (mask != null) return mask.getOpacity() != PixelFormat.OPAQUE;
        for (Layer y : mLayers) if (y.d != null && y.d.getOpacity() != PixelFormat.OPAQUE) return true;
        return false;
    }
    /* The canvas clipped to that shape, where it is one drawable's with an outline that is filled; else only drawing it says what it is. */
    private boolean clipped(Canvas c, Drawable mask) {
        final Drawable d = mask != null ? mask : mLayers.size() == 1 ? mLayers.get(0).d : null;
        if (d == null) return false;
        if (mOutline == null) mOutline = new Outline();
        mOutline.setEmpty();
        mOutline.setAlpha(0);
        d.getOutline(mOutline);
        if (mOutline.isEmpty() || mOutline.getAlpha() < 1) return false;
        if (mOutline.mMode == Outline.MODE_PATH) { c.clipPath(mOutline.mPath); return true; }
        final Rect r = mOutline.mRect;
        if (mOutline.mRadius <= 0) { c.clipRect(r); return true; }
        if (mCorners == null) mCorners = new Path();
        mCorners.rewind();
        mCorners.addRoundRect(r.left, r.top, r.right, r.bottom, mOutline.mRadius, mOutline.mRadius, Path.Direction.CW);
        c.clipPath(mCorners);
        return true;
    }
    @Override public Rect getDirtyBounds() {
        if (bounded()) return getBounds();
        final int r = (int) Math.ceil(radius()), x = (int) mHotspot.exactCenterX(), y = (int) mHotspot.exactCenterY();
        return new Rect(x - r, y - r, x + r, y + r);
    }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    /** The content's; the mask has no say in it. */
    @Override public void getOutline(Outline o) {
        for (Layer y : mLayers) {
            if (y.d == null || y.id == android.R.id.mask) continue;
            y.d.getOutline(o);
            if (!o.isEmpty()) return;
        }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public float getTargetBackgroundOpacity() { return mShadeTo; }
    public boolean isProjected() { return false; }
    public void setBackgroundActive(boolean p0, boolean p1, boolean p2, boolean p3) {}
    public void setForceSoftware(boolean p0) {}
    // ---- end of generated members
}

package android.view;

import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.animation.AnimationUtils;

/**
 * What shows along the edges of a view that scrolls, as Android's View has it in its ScrollabilityCache: the scroll bars -- there while the view is
 * scrolled and for a moment after, or for longer as it first comes, and then fading, drawn by the theme's drawables or the app's -- and the content
 * itself fading out at the edges beyond which there is more of it (requiresFadingEdge). A view has one only when it asks for either. (Nothing of
 * this was drawn: a list did not show how long it was, nor a page that it went on.)
 */
final class MeglerEdges implements Runnable {
    private static final int OFF = 0, ON = 1, FADING = 2;
    private final View mView;
    /* Of the bars: whether they fade, in how long, after how long; when they begin to. */
    boolean fades = true;
    int fadeTime = ViewConfiguration.getScrollBarFadeDuration(), delay = ViewConfiguration.getScrollDefaultDelay(), size;
    private int mState = OFF;
    private long mFadeStart;
    private boolean mWaits;
    /* Thumbs and tracks, the horizontal bar's and the vertical one's, by their resources until they are drawn. */
    private final Drawable[] mThumb = new Drawable[2], mTrack = new Drawable[2];
    private final int[] mThumbRes = new int[2], mTrackRes = new int[2];
    private final boolean[] mTrackAlways = new boolean[2];
    private final Rect mPlace = new Rect();
    private Bar mBar;
    /* Of the fading: how far in from an edge it goes. */
    int fadeLength;
    private Paint mFade;
    private int mFadeTo;
    private LinearGradient mGradient;
    private final Matrix mPlaced = new Matrix();
    private final float[] mStrength = new float[4];

    MeglerEdges(View v, TypedArray a) {
        mView = v;
        ViewConfiguration c = ViewConfiguration.get(v.getContext());
        size = c.getScaledScrollBarSize();
        fadeLength = c.getScaledFadingEdgeLength();
        if (a == null) return;
        fadeLength = a.getDimensionPixelSize(com.android.internal.R.styleable.View_fadingEdgeLength, fadeLength);
        fades = a.getBoolean(com.android.internal.R.styleable.View_fadeScrollbars, true);
        if (!fades) mState = ON;
        fadeTime = a.getInt(com.android.internal.R.styleable.View_scrollbarFadeDuration, fadeTime);
        delay = a.getInt(com.android.internal.R.styleable.View_scrollbarDefaultDelayBeforeFade, delay);
        size = a.getDimensionPixelSize(com.android.internal.R.styleable.View_scrollbarSize, size);
        take(a, com.android.internal.R.styleable.View_scrollbarThumbHorizontal, mThumb, mThumbRes, 0);
        take(a, com.android.internal.R.styleable.View_scrollbarThumbVertical, mThumb, mThumbRes, 1);
        take(a, com.android.internal.R.styleable.View_scrollbarTrackHorizontal, mTrack, mTrackRes, 0);
        take(a, com.android.internal.R.styleable.View_scrollbarTrackVertical, mTrack, mTrackRes, 1);
        mTrackAlways[0] = a.getBoolean(com.android.internal.R.styleable.View_scrollbarAlwaysDrawHorizontalTrack, false);
        mTrackAlways[1] = a.getBoolean(com.android.internal.R.styleable.View_scrollbarAlwaysDrawVerticalTrack, false);
    }
    private static void take(TypedArray a, int at, Drawable[] d, int[] res, int i) {
        TypedValue v = a.peekValue(at);
        if (v == null) return;
        if (v.resourceId != 0) res[i] = v.resourceId;
        else if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) d[i] = new ColorDrawable(v.data);
    }
    private Drawable of(Drawable[] d, int[] res, boolean vertical) {
        final int i = vertical ? 1 : 0;
        if (d[i] == null && res[i] != 0) {
            d[i] = mView.getContext().getDrawable(res[i]);
            res[i] = 0;
        }
        return d[i];
    }
    Drawable thumb(boolean vertical) { return of(mThumb, mThumbRes, vertical); }
    Drawable track(boolean vertical) { return of(mTrack, mTrackRes, vertical); }
    void setThumb(boolean vertical, Drawable d) { mThumb[vertical ? 1 : 0] = d; mThumbRes[vertical ? 1 : 0] = 0; }
    void setTrack(boolean vertical, Drawable d) { mTrack[vertical ? 1 : 0] = d; mTrackRes[vertical ? 1 : 0] = 0; }
    /** How thick a bar is: its track, or its thumb, or what the view says of one that has no size. */
    int thickness(boolean vertical) {
        final Drawable d = track(vertical) != null ? track(vertical) : thumb(vertical);
        final int own = d == null ? 0 : vertical ? d.getIntrinsicWidth() : d.getIntrinsicHeight();
        return own > 0 ? own : size;
    }
    void setFades(boolean f) {
        fades = f;
        mState = f ? OFF : ON;
        mView.invalidate();
    }

    /** The bars are to be seen from now on, for so long; whether they are, which then is their asking for a drawing too. */
    boolean awaken(int wait, boolean invalidate) {
        if (!fades || !mView.isHorizontalScrollBarEnabled() && !mView.isVerticalScrollBarEnabled()) return false;
        if (invalidate) mView.postInvalidateOnAnimation();
        if (mState == OFF) wait = Math.max(750, wait);      /* (as long as a key that is held takes to repeat) */
        mFadeStart = AnimationUtils.currentAnimationTimeMillis() + wait;
        mState = ON;
        /* (One asking at a time, which sees when it comes whether there has been another scroll meanwhile.) */
        if (!mWaits && mView.isAttachedToWindow()) { mWaits = true; mView.postDelayed(this, wait); }
        return true;
    }
    @Override public void run() {
        final long now = AnimationUtils.currentAnimationTimeMillis();
        mWaits = false;
        if (mState != ON || !fades) return;
        if (now < mFadeStart) { mWaits = true; mView.postDelayed(this, mFadeStart - now); return; }
        mFadeStart = now;
        mState = FADING;
        mView.invalidate();
    }
    void draw(Canvas c) {
        if (mState == OFF) return;
        int alpha = 255;
        if (mState == FADING) {
            final long since = AnimationUtils.currentAnimationTimeMillis() - mFadeStart;
            if (since >= fadeTime) { mState = OFF; return; }
            alpha = Math.round(255 * (1 - since / (float) fadeTime));
        }
        if (mView.isHorizontalScrollBarEnabled()) bar(c, false, alpha);
        if (mView.isVerticalScrollBarEnabled() && !mView.isVerticalScrollBarHidden()) bar(c, true, alpha);
    }
    private void bar(Canvas c, boolean vertical, int alpha) {
        if (thumb(vertical) == null && track(vertical) == null) return;
        if (mBar == null) mBar = new Bar();
        final Rect p = mPlace;
        final int thick = thickness(vertical), x = mView.getScrollX(), y = mView.getScrollY(), w = mView.getWidth(), h = mView.getHeight();
        final boolean inside = (mView.getScrollBarStyle() & View.SCROLLBARS_OUTSIDE_OVERLAY) == 0;
        if (vertical) {
            final int left = mView.getVerticalScrollbarPosition() == View.SCROLLBAR_POSITION_LEFT ? x + (inside ? mView.getPaddingLeft() : 0) : x + w - thick - (inside ? mView.getPaddingRight() : 0);
            p.set(left, y + (inside ? mView.getPaddingTop() : 0), left + thick, y + h - (inside ? mView.getPaddingBottom() : 0));
            mBar.set(true, alpha, mView.computeVerticalScrollRange(), mView.computeVerticalScrollOffset(), mView.computeVerticalScrollExtent());
            mView.onDrawVerticalScrollBar(c, mBar, p.left, p.top, p.right, p.bottom);
        } else {
            /* (Short of the vertical one's corner.) */
            final int corner = mView.isVerticalScrollBarEnabled() && !mView.isVerticalScrollBarHidden() ? thickness(true) : 0;
            final int top = y + h - thick - (inside ? mView.getPaddingBottom() : 0);
            p.set(x + (inside ? mView.getPaddingLeft() : 0), top, x + w - (inside ? mView.getPaddingRight() : 0) - corner, top + thick);
            mBar.set(false, alpha, mView.computeHorizontalScrollRange(), mView.computeHorizontalScrollOffset(), mView.computeHorizontalScrollExtent());
            mView.onDrawHorizontalScrollBar(c, mBar, p.left, p.top, p.right, p.bottom);
        }
        if (mState == FADING) mView.postInvalidateOnAnimation(p.left, p.top, p.right, p.bottom);
    }
    /** One bar, for as long as it is drawn: its track, and its thumb as long and as far on as what is seen is of all there is. */
    private final class Bar extends Drawable {
        private boolean mVertical;
        private int mAlpha, mRange, mOffset, mExtent;
        void set(boolean vertical, int alpha, int range, int offset, int extent) { mVertical = vertical; mAlpha = alpha; mRange = range; mOffset = offset; mExtent = extent; }
        @Override public void draw(Canvas c) {
            final boolean more = mExtent > 0 && mRange > mExtent;
            final Rect b = getBounds();
            if (c.quickReject(b.left, b.top, b.right, b.bottom)) return;
            final Drawable track = track(mVertical), thumb = thumb(mVertical);
            if (track != null && (more || mTrackAlways[mVertical ? 1 : 0])) part(c, track, b.left, b.top, b.right, b.bottom);
            if (!more || thumb == null) return;
            final int all = mVertical ? b.height() : b.width(), thick = mVertical ? b.width() : b.height();
            final int length = Math.max(2 * thick, Math.round((float) all * mExtent / mRange)), at = Math.min(all - length, Math.round((float) (all - length) * mOffset / (mRange - mExtent)));
            if (mVertical) part(c, thumb, b.left, b.top + at, b.right, b.top + at + length); else part(c, thumb, b.left + at, b.top, b.left + at + length, b.bottom);
        }
        private void part(Canvas c, Drawable d, int l, int t, int r, int b) {
            d.setBounds(l, t, r, b);
            d.setAlpha(mAlpha);
            if (d.isStateful()) d.setState(mView.getDrawableState());
            d.draw(c);
        }
        @Override public void setAlpha(int a) { mAlpha = a; }
        @Override public int getAlpha() { return mAlpha; }
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The thin lines at those edges beyond which the content goes on (setScrollIndicators), in the theme's colour. */
    void drawIndicators(Canvas c, int which) {
        if (!mView.isAttachedToWindow()) return;
        if (mIndicator == null) mIndicator = mView.getContext().getDrawable(megler.IR.drawable.scroll_indicator_material);
        final int x = mView.getScrollX(), y = mView.getScrollY(), r = x + mView.getWidth(), b = y + mView.getHeight(), w = mIndicator.getIntrinsicWidth(), h = mIndicator.getIntrinsicHeight();
        if ((which & View.SCROLL_INDICATOR_TOP) != 0 && mView.canScrollVertically(-1)) line(c, x, y, r, y + h);
        if ((which & View.SCROLL_INDICATOR_BOTTOM) != 0 && mView.canScrollVertically(1)) line(c, x, b - h, r, b);
        if ((which & (View.SCROLL_INDICATOR_LEFT | View.SCROLL_INDICATOR_START)) != 0 && mView.canScrollHorizontally(-1)) line(c, x, y, x + w, b);
        if ((which & (View.SCROLL_INDICATOR_RIGHT | View.SCROLL_INDICATOR_END)) != 0 && mView.canScrollHorizontally(1)) line(c, r - w, y, r, b);
    }
    private Drawable mIndicator;
    private void line(Canvas c, int l, int t, int r, int b) { mIndicator.setBounds(l, t, r, b); mIndicator.draw(c); }

    // ---- the content fading out
    /** Before the content of a view with fading edges is drawn: a layer for it, where any of them shows; its save, or -1. */
    int begin(Canvas c, boolean horizontal, boolean vertical) {
        final float[] s = mStrength;
        s[0] = horizontal ? mView.getLeftFadingEdgeStrength() : 0;
        s[1] = vertical ? mView.getTopFadingEdgeStrength() : 0;
        s[2] = horizontal ? mView.getRightFadingEdgeStrength() : 0;
        s[3] = vertical ? mView.getBottomFadingEdgeStrength() : 0;
        boolean any = false;
        for (int i = 0; i < 4; i++) {
            s[i] = Math.max(0, Math.min(1, s[i]));
            if (s[i] * fadeLength <= 1) s[i] = 0;
            any |= s[i] > 0;
        }
        if (!any) return -1;
        if (mView.getSolidColor() != 0) return c.save();
        final int x = mView.getScrollX(), y = mView.getScrollY();
        return c.saveLayer(x, y, x + mView.getWidth(), y + mView.getHeight(), null);
    }
    /** And after it: taken away towards the edges, or covered by the colour the view says is behind it. */
    void end(Canvas c, int save) {
        final boolean beyond = mView.isPaddingOffsetRequired();
        final int left = mView.getScrollX() + mView.getPaddingLeft() + (beyond ? mView.getLeftPaddingOffset() : 0);
        final int right = mView.getScrollX() + mView.getWidth() - mView.getPaddingRight() + (beyond ? mView.getRightPaddingOffset() : 0);
        final int top = mView.getScrollY() + mView.getFadeTop(beyond), bottom = top + mView.getFadeHeight(beyond) + (beyond ? mView.getBottomPaddingOffset() : 0);
        final int solid = mView.getSolidColor();
        if (mFade == null || solid != mFadeTo) {
            /* (One gradient, a pixel long, stretched and turned to each edge by its matrix.) */
            mFade = new Paint();
            mFadeTo = solid;
            mGradient = new LinearGradient(0, 0, 0, 1, solid == 0 ? 0xFF000000 : solid | 0xFF000000, solid & 0xFFFFFF, Shader.TileMode.CLAMP);
            if (solid == 0) mFade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        }
        final float[] s = mStrength;
        /* (Not beyond the middle: one length for all four.) */
        int in = fadeLength;
        if (mView.isVerticalFadingEdgeEnabled()) in = Math.min(in, (bottom - top) / 2);
        if (mView.isHorizontalFadingEdgeEnabled()) in = Math.min(in, (right - left) / 2);
        if (s[1] > 0) fade(c, s[1], 0, left, top, left, top, right, top + in);
        if (s[3] > 0) fade(c, s[3], 180, left, bottom, left, bottom - in, right, bottom);
        if (s[0] > 0) fade(c, s[0], -90, left, top, left, top, left + in, bottom);
        if (s[2] > 0) fade(c, s[2], 90, right, top, right - in, top, right, bottom);
        c.restoreToCount(save);
    }
    /* One edge's rectangle, the gradient going from it inwards as far as it is strong. */
    private void fade(Canvas c, float strength, int turned, int x, int y, int l, int t, int r, int b) {
        mPlaced.setScale(1, fadeLength * strength);
        mPlaced.postRotate(turned);
        mPlaced.postTranslate(x, y);
        mGradient.setLocalMatrix(mPlaced);
        mFade.setShader(mGradient);
        c.drawRect(l, t, r, b, mFade);
    }
}

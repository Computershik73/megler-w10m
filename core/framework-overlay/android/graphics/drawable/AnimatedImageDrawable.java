/*
 * Copyright (C) 2018 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package android.graphics.drawable;

import android.content.res.AssetFileDescriptor;
import android.content.res.Resources;
import android.content.res.Resources.Theme;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;

import com.android.internal.R;



import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

/**
 * {@link Drawable} for drawing animated images (like GIF).
 *
 * <p>The framework handles decoding subsequent frames in another thread and
 * updating when necessary. The drawable will only animate while it is being
 * displayed.</p>
 *
 * <p>Created by {@link ImageDecoder#decodeDrawable}. A user needs to call
 * {@link #start} to start the animation.</p>
 *
 * <p>It can also be defined in XML using the <code>&lt;animated-image></code>
 * element.</p>
 *
 * @attr ref android.R.styleable#AnimatedImageDrawable_src
 * @attr ref android.R.styleable#AnimatedImageDrawable_autoStart
 * @attr ref android.R.styleable#AnimatedImageDrawable_repeatCount
 * @attr ref android.R.styleable#AnimatedImageDrawable_autoMirrored
 */
public class AnimatedImageDrawable extends Drawable implements Animatable2 {
    private int mIntrinsicWidth;
    private int mIntrinsicHeight;

    private boolean mStarting;

    private Handler mHandler;

    /*
     * Megler: the frames are drawn by this class, from a decoder in Java (megler.AnimatedPicture), by the rules of Android's native part
     * (libs/hwui/hwui/AnimatedImageDrawable.cpp): the next frame is decoded ahead on a thread of all such drawables; one that comes late is
     * shown late, and nothing is hurried through after a time out of sight; a GIF's frame of 10 ms or less stays for 100, as in browsers; the
     * animation is over as its last frame is shown.
     */
    private static final class Player {
        final megler.AnimatedPicture picture;
        /* What the picture is drawn at, the part of that which is shown (all: null), and what the app draws over each frame. */
        final int width, height;
        final Rect crop;
        final android.graphics.Picture over;
        /* The size its frames are kept in: the picture's, or the one it is drawn at where that is much smaller. */
        private final int mWide, mHigh;
        /* Three, in turn: the one shown, the one shown before, which a frame still being drawn may have, and the one the next frame is put into. (One that stands has one.) */
        private final Bitmap[] mRing = new Bitmap[3];
        private int mAt;
        private int mFrame;                 /* the one shown */
        private int mPlays;                 /* how often its last frame has come */
        private boolean mRunning, mStarting;
        private long mDue, mAskedAt;
        /* The frame that is being decoded, or has been (mReady), into the next of the ring; -1: none. */
        private int mNext = -1;
        private boolean mReady;
        int repeatCount, alpha = 255;
        boolean mirrored;
        final Rect bounds = new Rect();
        private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

        Player(megler.AnimatedPicture p, int w, int h, Rect crop, android.graphics.Picture over) {
            picture = p; width = w; height = h; this.crop = crop; this.over = over;
            repeatCount = p.repeats;
            bounds.set(0, 0, crop != null ? crop.width() : w, crop != null ? crop.height() : h);
            final boolean small = w <= p.width && h <= p.height && (long) w * h * 4 < (long) p.width * p.height * 3;
            mWide = small ? w : p.width;
            mHigh = small ? h : p.height;
            decode(0, 0);
            p.rest();
        }
        private void decode(int frame, int into) {
            Bitmap b = mRing[into];
            if (b == null) b = mRing[into] = Bitmap.createBitmap(mWide, mHigh, Bitmap.Config.ARGB_8888);
            synchronized (picture) { b.setPixels(picture.at(frame, mWide, mHigh), 0, mWide, 0, 0, mWide, mHigh); }
        }
        private int duration(int frame) {
            final int ms = picture.duration(frame);
            return picture.gif && ms <= 10 ? 100 : ms;
        }
        private void ask(int frame, AnimatedImageDrawable who) {
            if (mNext == frame) return;                     /* it is on its way, or there */
            mNext = frame;
            mReady = false;
            final int into = (mAt + 1) % 3;
            final WeakReference<AnimatedImageDrawable> back = new WeakReference<>(who);
            worker().post(() -> {
                decode(frame, into);
                final AnimatedImageDrawable d;
                synchronized (Player.this) {
                    if (mNext != frame) return;
                    mReady = true;
                    d = mAskedAt != 0 ? back.get() : null;
                }
                if (d != null) d.getHandler().post(d::invalidateSelf);          /* its time has come meanwhile */
            });
        }
        synchronized boolean start() {
            if (mRunning) return false;
            return mRunning = mStarting = true;
        }
        synchronized boolean stop() {
            final boolean was = mRunning;
            mRunning = false;
            if (was) worker().post(this::rest);
            return was;
        }
        private void rest() {
            synchronized (this) { if (mRunning) return; }
            picture.rest();
        }
        synchronized boolean isRunning() { return mRunning; }

        /* The picture as it is now; how long till the next one is due, in milliseconds, 0 where none is, FINISHED as it ends. */
        synchronized long draw(Canvas c, AnimatedImageDrawable who) {
            final long now = SystemClock.uptimeMillis();
            boolean over = false;
            mAskedAt = 0;
            if (mStarting) {
                mStarting = false;
                mPlays = 0;
                final boolean back = mFrame != 0;   /* from its beginning again: what is shown stays till that is there */
                mDue = back ? now : now + duration(0);
                if (back) ask(0, who);
            }
            if (mRunning) {
                if (mNext < 0) ask(mFrame + 1 < picture.frames() ? mFrame + 1 : 0, who);
                if (now >= mDue && mReady) {
                    mAt = (mAt + 1) % 3;
                    mFrame = mNext;
                    mNext = -1;
                    mReady = false;
                    if (mFrame == picture.frames() - 1 && ++mPlays > repeatCount && repeatCount >= 0) {
                        mRunning = false;
                        over = true;
                        worker().post(this::rest);
                    } else {
                        mDue += duration(mFrame);
                        if (now >= mDue) mDue = now + duration(mFrame);
                        ask(mFrame + 1 < picture.frames() ? mFrame + 1 : 0, who);
                    }
                }
            }
            show(c);
            if (over) return FINISHED;
            if (!mRunning) return 0;
            if (now >= mDue) { mAskedAt = now; return 0; }                      /* late: drawn as soon as it is there */
            return Math.max(1, mDue - now);
        }
        private void show(Canvas c) {
            final int saved = c.save();
            final int w = crop != null ? crop.width() : width, h = crop != null ? crop.height() : height;
            c.translate(bounds.left, bounds.top);
            c.scale(bounds.width() / (float) w, bounds.height() / (float) h);
            if (mirrored) { c.translate(w, 0); c.scale(-1, 1); }
            if (over != null) c.saveLayer(0, 0, w, h, mPaint);
            if (crop != null) { c.clipRect(0, 0, w, h); c.translate(-crop.left, -crop.top); }
            c.drawBitmap(mRing[mAt], null, new Rect(0, 0, width, height), over != null ? FILTERED : mPaint);
            if (over != null) {
                if (crop != null) c.translate(crop.left, crop.top);
                over.draw(c);
            }
            c.restoreToCount(saved);
        }
        synchronized void paint(int a, ColorFilter f) { alpha = a; mPaint.setAlpha(a); mPaint.setColorFilter(f); }

        private static final Paint FILTERED = new Paint(Paint.FILTER_BITMAP_FLAG);
        private static Handler sWorker;
        private static synchronized Handler worker() {
            if (sWorker == null) {
                final android.os.HandlerThread t = new android.os.HandlerThread("AnimatedImageThread");
                t.start();
                sWorker = new Handler(t.getLooper());
            }
            return sWorker;
        }
    }

    private static class State {
        State(Player p) { mPlayer = p; }
        final Player mPlayer;

        int[] mThemeAttrs = null;
        boolean mAutoMirrored = false;
        int mRepeatCount = REPEAT_UNDEFINED;
    }

    private State mState;

    private Runnable mRunnable;

    private ColorFilter mColorFilter;

    /**
     *  Pass this to {@link #setRepeatCount} to repeat infinitely.
     *
     *  <p>{@link Animatable2.AnimationCallback#onAnimationEnd} will never be
     *  called unless there is an error.</p>
     */
    public static final int REPEAT_INFINITE = -1;

    /** @removed
     * @deprecated Replaced with REPEAT_INFINITE to match other APIs.
     */
    @java.lang.Deprecated
    public static final int LOOP_INFINITE = REPEAT_INFINITE;

    private static final int REPEAT_UNDEFINED = -2;

    /**
     *  Specify the number of times to repeat the animation.
     *
     *  <p>By default, the repeat count in the encoded data is respected. If set
     *  to {@link #REPEAT_INFINITE}, the animation will repeat as long as it is
     *  displayed. If the value is {@code 0}, the animation will play once.</p>
     *
     *  <p>This call replaces the current repeat count. If the encoded data
     *  specified a repeat count of {@code 2} (meaning that
     *  {@link #getRepeatCount()} returns {@code 2}, the animation will play
     *  three times. Calling {@code setRepeatCount(1)} will result in playing only
     *  twice and {@link #getRepeatCount()} returning {@code 1}.</p>
     *
     *  <p>If the animation is already playing, the iterations that have already
     *  occurred count towards the new count. If the animation has already
     *  repeated the appropriate number of times (or more), it will finish its
     *  current iteration and then stop.</p>
     */
    public void setRepeatCount(int repeatCount) {
        if (repeatCount < REPEAT_INFINITE) {
            throw new IllegalArgumentException("invalid value passed to setRepeatCount"
                    + repeatCount);
        }
        if (mState.mRepeatCount != repeatCount) {
            mState.mRepeatCount = repeatCount;
            if (mState.mPlayer != null) {
                synchronized (mState.mPlayer) { mState.mPlayer.repeatCount = repeatCount; }
            }
        }
    }

    /** @removed
     * @deprecated Replaced with setRepeatCount to match other APIs.
     */
    @java.lang.Deprecated
    public void setLoopCount(int loopCount) {
        setRepeatCount(loopCount);
    }

    /**
     *  Retrieve the number of times the animation will repeat.
     *
     *  <p>By default, the repeat count in the encoded data is respected. If the
     *  value is {@link #REPEAT_INFINITE}, the animation will repeat as long as
     *  it is displayed. If the value is {@code 0}, it will play once.</p>
     *
     *  <p>Calling {@link #setRepeatCount} will make future calls to this method
     *  return the value passed to {@link #setRepeatCount}.</p>
     */
    public int getRepeatCount() {
        if (mState.mPlayer == null) {
            throw new IllegalStateException("called getRepeatCount on empty AnimatedImageDrawable");
        }
        if (mState.mRepeatCount == REPEAT_UNDEFINED) {
            mState.mRepeatCount = mState.mPlayer.repeatCount;

        }
        return mState.mRepeatCount;
    }

    /** @removed
     * @deprecated Replaced with getRepeatCount to match other APIs.
     */
    @java.lang.Deprecated
    public int getLoopCount(int loopCount) {
        return getRepeatCount();
    }

    /**
     * Create an empty AnimatedImageDrawable.
     */
    public AnimatedImageDrawable() {
        mState = new State(null);
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs, Theme theme)
            throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);

        final TypedArray a = obtainAttributes(r, theme, attrs, R.styleable.AnimatedImageDrawable);
        updateStateFromTypedArray(a, mSrcDensityOverride);
    }

    private void updateStateFromTypedArray(TypedArray a, int srcDensityOverride)
            throws XmlPullParserException {
        State oldState = mState;
        final Resources r = a.getResources();
        final int srcResId = a.getResourceId(R.styleable.AnimatedImageDrawable_src, 0);
        if (srcResId != 0) {
            // Follow the density handling in BitmapDrawable.
            final TypedValue value = new TypedValue();
            r.getValueForDensity(srcResId, srcDensityOverride, value, true);
            if (srcDensityOverride > 0 && value.density > 0
                    && value.density != TypedValue.DENSITY_NONE) {
                if (value.density == srcDensityOverride) {
                    value.density = r.getDisplayMetrics().densityDpi;
                } else {
                    value.density =
                            (value.density * r.getDisplayMetrics().densityDpi) / srcDensityOverride;
                }
            }

            int density = Bitmap.DENSITY_NONE;
            if (value.density == TypedValue.DENSITY_DEFAULT) {
                density = DisplayMetrics.DENSITY_DEFAULT;
            } else if (value.density != TypedValue.DENSITY_NONE) {
                density = value.density;
            }

            Drawable drawable = null;
            try {
                InputStream is = r.openRawResource(srcResId, value);
                ImageDecoder.Source source = ImageDecoder.createSource(r, is, density);
                drawable = ImageDecoder.decodeDrawable(source, (decoder, info, src) -> {
                    if (!info.isAnimated()) {
                        throw new IllegalArgumentException("image is not animated");
                    }
                });
            } catch (IOException e) {
                throw new XmlPullParserException(a.getPositionDescription() +
                        ": <animated-image> requires a valid 'src' attribute", null, e);
            }

            if (!(drawable instanceof AnimatedImageDrawable)) {
                throw new XmlPullParserException(a.getPositionDescription() +
                        ": <animated-image> did not decode animated");
            }

            // This may have previously been set without a src if we were waiting for a
            // theme.
            final int repeatCount = mState.mRepeatCount;
            // Transfer the state of other to this one. other will be discarded.
            AnimatedImageDrawable other = (AnimatedImageDrawable) drawable;
            mState = other.mState;
            other.mState = null;
            mIntrinsicWidth =  other.mIntrinsicWidth;
            mIntrinsicHeight = other.mIntrinsicHeight;
            if (repeatCount != REPEAT_UNDEFINED) {
                this.setRepeatCount(repeatCount);
            }
        }

        mState.mThemeAttrs = a.extractThemeAttrs();
        if (mState.mPlayer == null && (mState.mThemeAttrs == null
                || mState.mThemeAttrs[R.styleable.AnimatedImageDrawable_src] == 0)) {
            throw new XmlPullParserException(a.getPositionDescription() +
                    ": <animated-image> requires a valid 'src' attribute");
        }

        mState.mAutoMirrored = a.getBoolean(
                R.styleable.AnimatedImageDrawable_autoMirrored, oldState.mAutoMirrored);

        int repeatCount = a.getInt(
                R.styleable.AnimatedImageDrawable_repeatCount, REPEAT_UNDEFINED);
        if (repeatCount != REPEAT_UNDEFINED) {
            this.setRepeatCount(repeatCount);
        }

        boolean autoStart = a.getBoolean(
                R.styleable.AnimatedImageDrawable_autoStart, false);
        if (autoStart && mState.mPlayer != null) {
            this.start();
        }
    }

    /**
     * What ImageDecoder makes of an animated picture: drawn at width x height of the source's density, the part `cropRect` of that shown; `post`: what
     * the app draws over each frame, recorded once.
     * @hide
     */
    public AnimatedImageDrawable(megler.AnimatedPicture picture, int width, int height, int srcDensity, int dstDensity, Rect cropRect,
            android.graphics.PostProcessor post) {
        width = Bitmap.scaleFromDensity(width, srcDensity, dstDensity);
        height = Bitmap.scaleFromDensity(height, srcDensity, dstDensity);

        if (cropRect == null) {
            mIntrinsicWidth  = width;
            mIntrinsicHeight = height;
        } else {
            cropRect = new Rect(Bitmap.scaleFromDensity(cropRect.left, srcDensity, dstDensity),
                    Bitmap.scaleFromDensity(cropRect.top, srcDensity, dstDensity),
                    Bitmap.scaleFromDensity(cropRect.right, srcDensity, dstDensity),
                    Bitmap.scaleFromDensity(cropRect.bottom, srcDensity, dstDensity));
            mIntrinsicWidth  = cropRect.width();
            mIntrinsicHeight = cropRect.height();
        }
        android.graphics.Picture over = null;
        if (post != null) {
            over = new android.graphics.Picture();
            post.onPostProcess(over.beginRecording(mIntrinsicWidth, mIntrinsicHeight));
            over.endRecording();
        }
        mState = new State(new Player(picture, width, height, cropRect, over));
    }

    @Override
    public int getIntrinsicWidth() {
        return mIntrinsicWidth;
    }

    @Override
    public int getIntrinsicHeight() {
        return mIntrinsicHeight;
    }

    // nDraw returns -1 if the animation has finished.
    private static final int FINISHED = -1;

    @Override
    public void draw(Canvas canvas) {
        if (mState.mPlayer == null) {
            throw new IllegalStateException("called draw on empty AnimatedImageDrawable");
        }

        if (mStarting) {
            mStarting = false;

            postOnAnimationStart();
        }

        long nextUpdate = mState.mPlayer.draw(canvas, this);
        // a value <= 0 indicates that the drawable is stopped or that renderThread
        // will manage the animation
        if (nextUpdate > 0) {
            if (mRunnable == null) {
                mRunnable = this::invalidateSelf;
            }
            scheduleSelf(mRunnable, nextUpdate + SystemClock.uptimeMillis());
        } else if (nextUpdate == FINISHED) {
            // This means the animation was drawn in software mode and ended.
            postOnAnimationEnd();
        }
    }

    @Override
    public void setAlpha(int alpha) {
        if (alpha < 0 || alpha > 255) {
            throw new IllegalArgumentException("Alpha must be between 0 and"
                   + " 255! provided " + alpha);
        }

        if (mState.mPlayer == null) {
            throw new IllegalStateException("called setAlpha on empty AnimatedImageDrawable");
        }

        mState.mPlayer.paint(alpha, mColorFilter);
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        if (mState.mPlayer == null) {
            throw new IllegalStateException("called getAlpha on empty AnimatedImageDrawable");
        }
        return mState.mPlayer.alpha;
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (mState.mPlayer == null) {
            throw new IllegalStateException("called setColorFilter on empty AnimatedImageDrawable");
        }

        if (colorFilter != mColorFilter) {
            mColorFilter = colorFilter;
            mState.mPlayer.paint(mState.mPlayer.alpha, colorFilter);
            invalidateSelf();
        }
    }

    @Override
    public ColorFilter getColorFilter() {
        return mColorFilter;
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public void setAutoMirrored(boolean mirrored) {
        if (mState.mAutoMirrored != mirrored) {
            mState.mAutoMirrored = mirrored;
            if (getLayoutDirection() == View.LAYOUT_DIRECTION_RTL && mState.mPlayer != null) {
                mState.mPlayer.mirrored = mirrored;
                invalidateSelf();
            }
        }
    }

    @Override
    public boolean onLayoutDirectionChanged(int layoutDirection) {
        if (!mState.mAutoMirrored || mState.mPlayer == null) {
            return false;
        }

        final boolean mirror = layoutDirection == View.LAYOUT_DIRECTION_RTL;
        mState.mPlayer.mirrored = mirror;
        return true;
    }

    @Override
    public final boolean isAutoMirrored() {
        return mState.mAutoMirrored;
    }

    // Animatable overrides
    /**
     *  Return whether the animation is currently running.
     *
     *  <p>When this drawable is created, this will return {@code false}. A client
     *  needs to call {@link #start} to start the animation.</p>
     */
    @Override
    public boolean isRunning() {
        if (mState.mPlayer == null) {
            throw new IllegalStateException("called isRunning on empty AnimatedImageDrawable");
        }
        return mState.mPlayer.isRunning();
    }

    /**
     *  Start the animation.
     *
     *  <p>Does nothing if the animation is already running. If the animation is stopped,
     *  this will reset it.</p>
     *
     *  <p>When the drawable is drawn, starting the animation,
     *  {@link Animatable2.AnimationCallback#onAnimationStart} will be called.</p>
     */
    @Override
    public void start() {
        if (mState.mPlayer == null) {
            throw new IllegalStateException("called start on empty AnimatedImageDrawable");
        }

        if (mState.mPlayer.start()) {
            mStarting = true;
            invalidateSelf();
        }
    }

    /**
     *  Stop the animation.
     *
     *  <p>If the animation is stopped, it will continue to display the frame
     *  it was displaying when stopped.</p>
     */
    @Override
    public void stop() {
        if (mState.mPlayer == null) {
            throw new IllegalStateException("called stop on empty AnimatedImageDrawable");
        }
        if (mState.mPlayer.stop()) {
            postOnAnimationEnd();
        }
    }

    // Animatable2 overrides
    private ArrayList<Animatable2.AnimationCallback> mAnimationCallbacks = null;

    @Override
    public void registerAnimationCallback(AnimationCallback callback) {
        if (callback == null) {
            return;
        }

        if (mAnimationCallbacks == null) {
            mAnimationCallbacks = new ArrayList<Animatable2.AnimationCallback>();
        }

        if (!mAnimationCallbacks.contains(callback)) {
            mAnimationCallbacks.add(callback);
        }
    }

    @Override
    public boolean unregisterAnimationCallback(AnimationCallback callback) {
        if (callback == null || mAnimationCallbacks == null
                || !mAnimationCallbacks.remove(callback)) {
            return false;
        }

        if (mAnimationCallbacks.isEmpty()) {
            clearAnimationCallbacks();
        }

        return true;
    }

    @Override
    public void clearAnimationCallbacks() {
        if (mAnimationCallbacks != null) {
            mAnimationCallbacks = null;
        }
    }

    private void postOnAnimationStart() {
        if (mAnimationCallbacks == null) {
            return;
        }

        getHandler().post(() -> {
            if (mAnimationCallbacks == null) return;
            for (Animatable2.AnimationCallback callback : new ArrayList<>(mAnimationCallbacks)) {
                callback.onAnimationStart(this);
            }
        });
    }

    private void postOnAnimationEnd() {
        if (mAnimationCallbacks == null) {
            return;
        }

        getHandler().post(() -> {
            if (mAnimationCallbacks == null) return;
            for (Animatable2.AnimationCallback callback : new ArrayList<>(mAnimationCallbacks)) {
                callback.onAnimationEnd(this);
            }
        });
    }

    private Handler getHandler() {
        if (mHandler == null) {
            mHandler = new Handler(Looper.getMainLooper());
        }
        return mHandler;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        if (mState.mPlayer != null) {
            mState.mPlayer.bounds.set(bounds);
        }
    }
}

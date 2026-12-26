/*
 * Copyright (C) 2017 The Android Open Source Project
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

// Megler: where the magnifier stands, what of the window it shows and how far that may go is Android 14's own (without the fish-eye, which nobody sees
// there). What it shows is not read off the screen: the views there are drawn once more, into a picture of the part that is magnified. And the picture
// stands in a popup of the app's own over its window, not in a surface of the system's.
package android.widget;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;

import com.android.internal.R;

import java.util.Objects;

/** A part of a view shown larger, over the finger that hides it. */
public final class Magnifier {
    private static final String TAG = "Magnifier";
    /** The part shown may be taken from as far as the window goes, or from as far as the view is seen. */
    public static final int SOURCE_BOUND_MAX_IN_SURFACE = 0;
    public static final int SOURCE_BOUND_MAX_VISIBLE = 1;

    /** Hears that a picture has been shown, or could not be made. */
    public interface Callback { void onOperationComplete(); }

    private final View mView;
    private final int[] mAt = new int[2];                       /* the view in its window */
    private final int mWidth, mHeight;
    private float mZoom;
    private int mSourceWidth, mSourceHeight;
    private boolean mDirty;                                     /* the zoom or the view's place is another than when the picture was made */
    private final float mElevation, mCornerRadius;
    private final Drawable mOverlay;
    private final int mOffsetX, mOffsetY;
    private final boolean mClipping;
    private final int mLeftBound, mTopBound, mRightBound, mBottomBound;
    private final Point mWindowCoords = new Point(), mCenter = new Point();
    private final PointF mShownSource = new PointF(-1, -1), mShownWindow = new PointF(-1, -1);
    private final Rect mSource = new Rect();
    private Glass mGlass;
    private Callback mCallback;

    public Magnifier(View view) { this(createBuilderWithOldMagnifierDefaults(view)); }

    static Builder createBuilderWithOldMagnifierDefaults(final View view) {
        final Builder b = new Builder(view);
        final Resources r = view.getContext().getResources();
        b.mWidth = r.getDimensionPixelSize(R.dimen.magnifier_width);
        b.mHeight = r.getDimensionPixelSize(R.dimen.magnifier_height);
        b.mElevation = r.getDimension(R.dimen.magnifier_elevation);
        final TypedArray a = new ContextThemeWrapper(view.getContext(), android.R.style.Theme_DeviceDefault).obtainStyledAttributes(new int[] { android.R.attr.dialogCornerRadius });
        b.mCornerRadius = a.getDimension(0, 0);
        a.recycle();
        b.mTopBound = b.mBottomBound = SOURCE_BOUND_MAX_IN_SURFACE;
        return b;
    }

    private Magnifier(Builder b) {
        mView = b.mView;
        mWidth = b.mWidth;
        mHeight = b.mHeight;
        mZoom = b.mZoom;
        mSourceWidth = Math.round(mWidth / mZoom);
        mSourceHeight = Math.round(mHeight / mZoom);
        mElevation = b.mElevation;
        mCornerRadius = b.mCornerRadius;
        mOverlay = b.mOverlay;
        mOffsetX = b.mOffsetX;
        mOffsetY = b.mOffsetY;
        mClipping = b.mClipping;
        mLeftBound = b.mLeftBound;
        mTopBound = b.mTopBound;
        mRightBound = b.mRightBound;
        mBottomBound = b.mBottomBound;
    }

    /** Shows what is round a place of the view, where the offset it was made with has it stand. */
    public void show(float sourceCenterX, float sourceCenterY) { show(sourceCenterX, sourceCenterY, sourceCenterX + mOffsetX, sourceCenterY + mOffsetY); }

    /** Shows what is round a place of the view, the middle of the magnifier at another one. */
    public void show(float sourceCenterX, float sourceCenterY, float magnifierCenterX, float magnifierCenterY) {
        final View root = mView.getRootView();
        if (!mView.isAttachedToWindow() || root.getWidth() <= 0 || root.getHeight() <= 0) {
            failed();
            return;
        }
        findSource(root, sourceCenterX, sourceCenterY);
        mWindowCoords.x = Math.round(magnifierCenterX + mAt[0]) - mWidth / 2;
        mWindowCoords.y = Math.round(magnifierCenterY + mAt[1]) - mHeight / 2;
        if (sourceCenterX != mShownSource.x || sourceCenterY != mShownSource.y || mDirty) {
            mSource.set(0, 0, mSourceWidth, mSourceHeight);
            mSource.offset(mCenter.x - mSourceWidth / 2, mCenter.y - mSourceHeight / 2);
            look(root, true);
        } else if ((magnifierCenterX != mShownWindow.x || magnifierCenterY != mShownWindow.y) && mGlass != null) {
            mGlass.stand(root, place());
            done();
        }
        mShownSource.set(sourceCenterX, sourceCenterY);
        mShownWindow.set(magnifierCenterX, magnifierCenterY);
    }

    public void dismiss() {
        if (mGlass == null) return;
        mGlass.dismiss();
        mGlass = null;
        mShownSource.set(-1, -1);
        mShownWindow.set(-1, -1);
    }

    /** The picture is made again, of the same place. */
    public void update() {
        if (mGlass == null) return;
        if (mDirty) show(mShownSource.x, mShownSource.y, mShownWindow.x, mShownWindow.y);
        else look(mView.getRootView(), false);
    }

    public int getWidth() { return mWidth; }
    public int getHeight() { return mHeight; }
    public int getSourceWidth() { return mSourceWidth; }
    public int getSourceHeight() { return mSourceHeight; }
    public void setZoom(float zoom) {
        if (!(zoom > 0)) throw new IllegalArgumentException("Zoom should be positive");
        mZoom = zoom;
        mSourceWidth = Math.round(mWidth / zoom);
        mSourceHeight = Math.round(mHeight / zoom);
        mDirty = true;
    }
    public float getZoom() { return mZoom; }
    public float getElevation() { return mElevation; }
    public float getCornerRadius() { return mCornerRadius; }
    public int getDefaultHorizontalSourceToMagnifierOffset() { return mOffsetX; }
    public int getDefaultVerticalSourceToMagnifierOffset() { return mOffsetY; }
    public Drawable getOverlay() { return mOverlay; }
    public boolean isClippingEnabled() { return mClipping; }
    /** Where it stands in the window, and what of the window it shows; null while it is not shown. */
    public Point getPosition() { return mGlass == null ? null : place(); }
    public Point getSourcePosition() { return mGlass == null ? null : new Point(mSource.left, mSource.top); }

    /* The middle of what is shown, no nearer to the bounds than half of it. */
    private void findSource(View root, float x, float y) {
        final int wasX = mAt[0], wasY = mAt[1];
        mView.getLocationInWindow(mAt);
        if (mAt[0] != wasX || mAt[1] != wasY) mDirty = true;
        final int w = root.getWidth(), h = root.getHeight();
        final Rect seen = new Rect();
        mView.getGlobalVisibleRect(seen);
        int left = mLeftBound == SOURCE_BOUND_MAX_VISIBLE ? Math.max(0, seen.left) : 0, top = mTopBound == SOURCE_BOUND_MAX_VISIBLE ? Math.max(0, seen.top) : 0;
        int right = mRightBound == SOURCE_BOUND_MAX_VISIBLE ? Math.min(w, seen.right) : w, bottom = mBottomBound == SOURCE_BOUND_MAX_VISIBLE ? Math.min(h, seen.bottom) : h;
        left = Math.min(left, w - mSourceWidth);
        top = Math.min(top, h - mSourceHeight);
        right = Math.max(right, left + mSourceWidth);
        bottom = Math.max(bottom, top + mSourceHeight);
        mCenter.x = Math.max(left + mSourceWidth / 2, Math.min(Math.round(x + mAt[0]), right - mSourceWidth / 2));
        mCenter.y = Math.max(top + mSourceHeight / 2, Math.min(Math.round(y + mAt[1]), bottom - mSourceHeight / 2));
    }

    /* Its left and top in the window: within it and beside the system's bars, unless it was told to go anywhere. */
    private Point place() {
        if (!mClipping) return new Point(mWindowCoords);
        final View root = mView.getRootView();
        final WindowInsets insets = mView.getRootWindowInsets();
        final Insets bars = insets != null ? insets.getSystemWindowInsets() : Insets.NONE;
        return new Point(Math.max(bars.left, Math.min(root.getWidth() - bars.right - mWidth, mWindowCoords.x)), Math.max(bars.top, Math.min(root.getHeight() - bars.bottom - mHeight, mWindowCoords.y)));
    }

    /* The views under it drawn once more into a picture of what is shown. */
    private void look(View root, boolean moves) {
        mDirty = false;
        if (mSourceWidth <= 0 || mSourceHeight <= 0) {
            failed();
            return;
        }
        final Bitmap b = Bitmap.createBitmap(mSourceWidth, mSourceHeight, Bitmap.Config.ARGB_8888);
        final Canvas c = new Canvas(b);
        c.translate(-mSource.left, -mSource.top);
        c.clipRect(mSource);
        try {
            root.draw(c);
        } catch (RuntimeException e) {
            Log.e(TAG, "What is under the magnifier could not be drawn: " + e);
            failed();
            return;
        }
        if (mGlass == null) mGlass = new Glass(mView.getContext());
        mGlass.shows(b);
        if (moves || !mGlass.isShowing()) mGlass.stand(root, place());
        done();
    }
    private void failed() {
        new Handler(Looper.getMainLooper()).postAtFrontOfQueue(() -> {
            dismiss();
            if (mCallback != null) mCallback.onOperationComplete();
        });
    }
    /* (Told once it is on the screen: after the frame that shows it.) */
    private void done() { if (mCallback != null) new Handler(Looper.getMainLooper()).postDelayed(() -> { if (mCallback != null) mCallback.onOperationComplete(); }, 32); }

    /** The popup it stands in. */
    private final class Glass extends PopupWindow {
        private final View mPane;
        private Bitmap mPicture;
        private final Paint mSmooth = new Paint(Paint.FILTER_BITMAP_FLAG);

        Glass(Context c) {
            super(null, mWidth, mHeight);
            mPane = new View(c) {
                @Override protected void onDraw(Canvas canvas) {
                    final Rect all = new Rect(0, 0, getWidth(), getHeight());
                    if (mPicture != null) canvas.drawBitmap(mPicture, null, all, mSmooth);
                    if (mOverlay != null) {
                        mOverlay.setBounds(all);
                        mOverlay.draw(canvas);
                    }
                }
            };
            mPane.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), mCornerRadius); }
            });
            mPane.setClipToOutline(true);
            mPane.setElevation(mElevation);
            setContentView(mPane);
            setClippingEnabled(false);
            setTouchable(false);
            setFocusable(false);
            setAnimationStyle(0);
            setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_ABOVE_SUB_PANEL);
        }
        void shows(Bitmap b) {
            mPicture = b;
            mPane.invalidate();
        }
        void stand(View root, Point at) {
            if (isShowing()) update(at.x, at.y, -1, -1);
            else showAtLocation(root, Gravity.NO_GRAVITY, at.x, at.y);
        }
        Bitmap original() { return mPicture; }
        Bitmap content() {
            final Bitmap b = Bitmap.createBitmap(mWidth, mHeight, Bitmap.Config.ARGB_8888);
            if (mPicture != null) new Canvas(b).drawBitmap(mPicture, null, new Rect(0, 0, mWidth, mHeight), mSmooth);
            if (mOverlay != null) {
                mOverlay.setBounds(0, 0, mWidth, mHeight);
                mOverlay.draw(new Canvas(b));
            }
            return b;
        }
    }

    public static final class Builder {
        private final View mView;
        private int mWidth, mHeight;
        private float mZoom, mElevation, mCornerRadius;
        private Drawable mOverlay;
        private int mOffsetX, mOffsetY;
        private boolean mClipping = true;
        private int mLeftBound = SOURCE_BOUND_MAX_VISIBLE, mTopBound = SOURCE_BOUND_MAX_VISIBLE, mRightBound = SOURCE_BOUND_MAX_VISIBLE, mBottomBound = SOURCE_BOUND_MAX_VISIBLE;

        public Builder(View view) {
            mView = Objects.requireNonNull(view);
            final float dp = view.getContext().getResources().getDisplayMetrics().density;
            /* (default_magnifier_*, which Android 9's resources have not) */
            mWidth = Math.round(100 * dp);
            mHeight = Math.round(48 * dp);
            mElevation = 4 * dp;
            mCornerRadius = 2 * dp;
            mZoom = 1.25f;
            mOffsetY = Math.round(-42 * dp);
            mOverlay = new ColorDrawable(0x0EFFFFFF);
        }
        public Builder setSize(int width, int height) {
            if (width <= 0) throw new IllegalArgumentException("Width should be positive");
            if (height <= 0) throw new IllegalArgumentException("Height should be positive");
            mWidth = width;
            mHeight = height;
            return this;
        }
        public Builder setInitialZoom(float zoom) {
            if (!(zoom > 0)) throw new IllegalArgumentException("Zoom should be positive");
            mZoom = zoom;
            return this;
        }
        public Builder setElevation(float elevation) {
            if (!(elevation >= 0)) throw new IllegalArgumentException("Elevation should be non-negative");
            mElevation = elevation;
            return this;
        }
        public Builder setCornerRadius(float cornerRadius) {
            if (!(cornerRadius >= 0)) throw new IllegalArgumentException("Corner radius should be non-negative");
            mCornerRadius = cornerRadius;
            return this;
        }
        public Builder setOverlay(Drawable overlay) {
            mOverlay = overlay;
            return this;
        }
        public Builder setDefaultSourceToMagnifierOffset(int horizontal, int vertical) {
            mOffsetX = horizontal;
            mOffsetY = vertical;
            return this;
        }
        public Builder setClippingEnabled(boolean clip) {
            mClipping = clip;
            return this;
        }
        public Builder setSourceBounds(int left, int top, int right, int bottom) {
            mLeftBound = left;
            mTopBound = top;
            mRightBound = right;
            mBottomBound = bottom;
            return this;
        }
        public Magnifier build() { return new Magnifier(this); }
    }

    // ---- for tests
    /** @hide */
    public void setOnOperationCompleteCallback(final Callback callback) { mCallback = callback; }
    /** @hide */
    public Bitmap getContent() { return mGlass == null ? null : mGlass.content(); }
    /** @hide */
    public Bitmap getOriginalContent() { return mGlass == null ? null : mGlass.original().copy(Bitmap.Config.ARGB_8888, true); }
    /** @hide */
    public static PointF getMagnifierDefaultSize() {
        final Resources r = Resources.getSystem();
        final float density = r.getDisplayMetrics().density;
        return new PointF(r.getDimension(R.dimen.magnifier_width) / density, r.getDimension(R.dimen.magnifier_height) / density);
    }
}

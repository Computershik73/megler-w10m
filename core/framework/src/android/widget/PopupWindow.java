package android.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.util.AttributeSet;
import android.view.*;

/**
 * A floating window over the app's: shown at a location or dropped under an anchor, dismissed by an outside touch or back. One that was dropped
 * goes with its anchor as that is scrolled or laid out anew, and its background knows whether it is above it (state_above_anchor), as Android's.
 */
public class PopupWindow {
    public static final int INPUT_METHOD_FROM_FOCUSABLE = 0, INPUT_METHOD_NEEDED = 1, INPUT_METHOD_NOT_NEEDED = 2;
    public interface OnDismissListener { void onDismiss(); }
    private Context mContext;
    private WindowManager mWindowManager;
    private View mContentView, mDecorView, mRaised;
    private boolean mIsShowing, mFocusable, mTouchable = true, mOutsideTouchable, mClippingEnabled = true, mClipToScreen, mOverlapAnchor, mAttachedInDecor = true, mSplitTouchEnabled = true;
    private int mWidth = ViewGroup.LayoutParams.WRAP_CONTENT, mHeight = ViewGroup.LayoutParams.WRAP_CONTENT, mInputMethodMode, mSoftInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED, mAnimationStyle = -1, mWindowLayoutType = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL;
    private Drawable mBackground, mAbove, mBelow; // of a background with states: what it is above its anchor, and below
    private boolean mDropped, mIsAbove, mNotModal, mLaidOutInScreen, mInsetDecor;
    private float mElevation;
    private OnDismissListener mOnDismissListener;
    private View.OnTouchListener mTouchInterceptor;
    private View mAnchor, mAnchorRoot;
    private int mAnchorXoff, mAnchorYoff, mAnchorGravity;
    private final int[] mTmp = new int[2];
    private final ViewTreeObserver.OnScrollChangedListener mScrolled = this::align;
    private final View.OnLayoutChangeListener mLaid = (v, l, t, r, b, ol, ot, or, ob) -> align();
    public PopupWindow(Context c) { this(c, null); }
    public PopupWindow(Context c, AttributeSet a) { this(c, a, android.R.attr.popupWindowStyle); }
    public PopupWindow(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public PopupWindow(Context c, AttributeSet attrs, int s, int r) {
        mContext = c;
        mWindowManager = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.PopupWindow, s, r);
        try { setBackgroundDrawable(a.getDrawable(megler.S.PopupWindow_popupBackground)); } catch (RuntimeException e) {}
        mElevation = a.getDimension(megler.S.PopupWindow_popupElevation, 0);
        /* (How it comes and goes: its style's animation; the platform's, by the side it is on, where that is the old default, and in the place of the
           transitions of Material's styles, which are not run.) */
        final int moves = a.getResourceId(megler.S.PopupWindow_popupAnimationStyle, 0);
        mInPlace = moves == 0 && a.getResourceId(megler.S.PopupWindow_popupEnterTransition, 0) != 0;
        mAnimationStyle = moves == megler.IR.style.Animation_PopupWindow || moves == 0 && (a.getResourceId(megler.S.PopupWindow_popupEnterTransition, 0) != 0 || !a.hasValueOrEmpty(megler.S.PopupWindow_popupAnimationStyle)) ? -1 : moves;
        mOverlapAnchor = a.getBoolean(megler.S.PopupWindow_overlapAnchor, false);
        a.recycle();
    }
    public PopupWindow() { this(null, 0, 0); }
    public PopupWindow(View contentView) { this(contentView, 0, 0); }
    public PopupWindow(int width, int height) { this(null, width, height); }
    public PopupWindow(View contentView, int width, int height) { this(contentView, width, height, false); }
    public PopupWindow(View contentView, int width, int height, boolean focusable) {
        if (contentView != null) { mContext = contentView.getContext(); mWindowManager = (WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE); }
        setContentView(contentView); setWidth(width); setHeight(height); setFocusable(focusable);
    }
    public Drawable getBackground() { return mBackground; }
    public void setBackgroundDrawable(Drawable b) {
        mBackground = b;
        mAbove = mBelow = null;
        if (!(b instanceof StateListDrawable)) return;
        /* (Its two forms by themselves: they may differ in their paddings.) */
        final StateListDrawable all = (StateListDrawable) b;
        final int above = all.findStateDrawableIndex(ABOVE);
        for (int i = 0; above >= 0 && i < all.getStateCount(); i++) if (i != above) { mAbove = all.getStateDrawable(above); mBelow = all.getStateDrawable(i); break; }
    }
    private static final int[] ABOVE = { android.R.attr.state_above_anchor };
    public float getElevation() { return mElevation; }
    public void setElevation(float e) { mElevation = e; }
    /* (0, and the platform's own is run, for a style that has transitions: Material's.) */
    private boolean mInPlace;
    public int getAnimationStyle() { return mInPlace ? 0 : mAnimationStyle; }
    public void setAnimationStyle(int s) { mAnimationStyle = s; mInPlace = false; }
    public void setEnterTransition(android.transition.Transition t) {} public void setExitTransition(android.transition.Transition t) {}
    public View getContentView() { return mContentView; }
    public void setContentView(View v) {
        if (isShowing()) return;
        mContentView = v;
        if (mContext == null && v != null) mContext = v.getContext();
        if (mWindowManager == null && v != null) mWindowManager = (WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE);
    }
    public void setTouchInterceptor(View.OnTouchListener l) { mTouchInterceptor = l; }
    public boolean isFocusable() { return mFocusable; }
    public void setFocusable(boolean f) { mFocusable = f; }
    public int getInputMethodMode() { return mInputMethodMode; }
    public void setInputMethodMode(int m) { mInputMethodMode = m; }
    public void setSoftInputMode(int m) { mSoftInputMode = m; }
    public int getSoftInputMode() { return mSoftInputMode; }
    public boolean isTouchable() { return mTouchable; }
    public void setTouchable(boolean t) { mTouchable = t; }
    public boolean isOutsideTouchable() { return mOutsideTouchable; }
    public void setOutsideTouchable(boolean t) { mOutsideTouchable = t; }
    public boolean isClippingEnabled() { return mClippingEnabled; }
    public void setClippingEnabled(boolean e) { mClippingEnabled = e; }
    /* (Cut to the app's frame where it does not fit in it: Android's mClipToScreen, set by both.) */
    public void setIsClippedToScreen(boolean e) { mClipToScreen = e; }
    public boolean isClippedToScreen() { return mClipToScreen; }
    public void setClipToScreenEnabled(boolean e) { mClipToScreen = e; }
    public boolean isClipToScreenEnabled() { return mClipToScreen; }
    public boolean isSplitTouchEnabled() { return mSplitTouchEnabled; }
    public void setSplitTouchEnabled(boolean e) { mSplitTouchEnabled = e; }
    private boolean mIgnoresCheeks;
    /** Touches as wide as a cheek are not for it (FLAG_IGNORE_CHEEK_PRESSES). */
    public void setIgnoreCheekPress() { mIgnoresCheeks = true; }
    public boolean isAttachedInDecor() { return mAttachedInDecor; }
    public void setAttachedInDecor(boolean e) { mAttachedInDecor = e; }
    public void setOverlapAnchor(boolean o) { mOverlapAnchor = o; }
    public boolean getOverlapAnchor() { return mOverlapAnchor; }
    public void setWindowLayoutType(int t) { mWindowLayoutType = t; }
    public int getWindowLayoutType() { return mWindowLayoutType; }
    public void setTouchModal(boolean m) { mNotModal = !m; }
    public boolean isTouchModal() { return !mNotModal; }
    public boolean isLaidOutInScreen() { return mLaidOutInScreen; }
    public void setIsLaidOutInScreen(boolean l) { mLaidOutInScreen = l; }
    public boolean isLayoutInScreenEnabled() { return mLaidOutInScreen; }
    public void setLayoutInScreenEnabled(boolean l) { mLaidOutInScreen = l; }
    protected boolean isLayoutInsetDecor() { return mInsetDecor; }
    public void setLayoutInsetDecor(boolean l) { mInsetDecor = l; }
    private Rect mEpicenter;
    public void setEpicenterBounds(Rect r) { mEpicenter = r != null ? new Rect(r) : null; }
    public Rect getEpicenterBounds() { return mEpicenter != null ? new Rect(mEpicenter) : null; }
    private boolean mScrollsAnchor = true;
    void setAllowScrollingAnchorParent(boolean s) { mScrollsAnchor = s; }
    protected final boolean getAllowScrollingAnchorParent() { return mScrollsAnchor; }
    public int getHeight() { return mHeight; } public void setHeight(int h) { mHeight = h; }
    public int getWidth() { return mWidth; } public void setWidth(int w) { mWidth = w; }
    public void setWindowLayoutMode(int w, int h) { mWidth = w; mHeight = h; }
    public boolean isShowing() { return mIsShowing; }
    public boolean isAboveAnchor() { return mIsAbove; }
    public void setOnDismissListener(OnDismissListener l) { mOnDismissListener = l; }
    protected OnDismissListener getOnDismissListener() { return mOnDismissListener; }
    /* What has the popup's background: its content in it, and the state of being above the anchor. */
    private final class Ground extends FrameLayout {
        Ground(Context c) { super(c); }
        @Override protected int[] onCreateDrawableState(int extra) {
            if (!mIsAbove) return super.onCreateDrawableState(extra);
            return mergeDrawableStates(super.onCreateDrawableState(extra + 1), ABOVE);
        }
    }
    /** The window's root: the content on the popup background, closing on an outside touch or back. */
    private final class PopupDecor extends FrameLayout {
        PopupDecor(Context c) { super(c); setIsRootNamespace(true); }
        @Override public boolean dispatchKeyEvent(KeyEvent e) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) { KeyEvent.DispatcherState s = getKeyDispatcherState(); if (s != null) s.startTracking(e, this); return true; }
                if (e.getAction() == KeyEvent.ACTION_UP) { dismiss(); return true; }
            }
            return super.dispatchKeyEvent(e);
        }
        @Override public boolean dispatchTouchEvent(MotionEvent e) { if (mTouchInterceptor != null && mTouchInterceptor.onTouch(this, e)) return true; return super.dispatchTouchEvent(e); }
        @Override public boolean onTouchEvent(MotionEvent e) {
            final int x = (int) e.getX(), y = (int) e.getY();
            if (e.getAction() == MotionEvent.ACTION_DOWN && (x < 0 || x >= getWidth() || y < 0 || y >= getHeight())) { dismiss(); return true; }
            if (e.getAction() == MotionEvent.ACTION_OUTSIDE) { dismiss(); return true; }
            return super.onTouchEvent(e);
        }
    }
    private WindowManager.LayoutParams createParams() {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams();
        p.gravity = Gravity.START | Gravity.TOP;
        p.width = mWidth; p.height = mHeight;
        p.type = mWindowLayoutType;
        p.format = android.graphics.PixelFormat.TRANSLUCENT;
        p.flags = flags(0);
        p.windowAnimations = animations();
        p.softInputMode = mSoftInputMode;
        p.setTitle("PopupWindow");
        return p;
    }
    /* The flags its settings are. One that has the focus takes every touch, those outside it too, which put it away and do nothing else; one that has
       not leaves them to what is below, and hears of them where it is told to (setOutsideTouchable). */
    private int flags(int now) {
        final int ours = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM | WindowManager.LayoutParams.FLAG_SPLIT_TOUCH | WindowManager.LayoutParams.FLAG_IGNORE_CHEEK_PRESSES;
        int f = now & ~ours;
        if (mIgnoresCheeks) f |= WindowManager.LayoutParams.FLAG_IGNORE_CHEEK_PRESSES;
        if (!mFocusable) f |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (mInputMethodMode == (mFocusable ? INPUT_METHOD_NOT_NEEDED : INPUT_METHOD_NEEDED)) f |= WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        if (!mTouchable) f |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (mOutsideTouchable) f |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        if (!mClippingEnabled || mClipToScreen) f |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (mSplitTouchEnabled) f |= WindowManager.LayoutParams.FLAG_SPLIT_TOUCH;
        if (mLaidOutInScreen) f |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (mInsetDecor) f |= WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR;
        if (mNotModal) f |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        return f;
    }
    /* The style of its coming and going: the app's, or for a drop-down the platform's by the side it is on. */
    private int animations() { return mAnimationStyle != -1 ? mAnimationStyle : !mDropped ? 0 : mIsAbove ? megler.IR.style.Animation_DropDownUp : megler.IR.style.Animation_DropDownDown; }
    private void preparePopup(WindowManager.LayoutParams p) {
        PopupDecor d = new PopupDecor(mContext);
        if (mContentView.getParent() instanceof ViewGroup) ((ViewGroup) mContentView.getParent()).removeView(mContentView);
        /* (As high as the window; where its layout says it is as high as what is in it, that, and the background with it.) */
        final ViewGroup.LayoutParams own = mContentView.getLayoutParams();
        final int high = own != null && own.height == ViewGroup.LayoutParams.WRAP_CONTENT ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
        mRaised = mContentView;
        if (mBackground != null) {
            mRaised = new Ground(mContext);
            ((Ground) mRaised).addView(mContentView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, high));
            mRaised.setBackground(mBackground);
        }
        d.addView(mRaised, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, high));
        /* (Its shadow is outside the window's bounds.) */
        d.setClipChildren(false);
        d.setClipToPadding(false);
        mRaised.setElevation(mElevation);
        p.setSurfaceInsets(mRaised, true, true);
        mDecorView = d;
    }
    public void showAtLocation(View parent, int gravity, int x, int y) { showAtLocation(parent != null ? parent.getWindowToken() : null, gravity, x, y); }
    public void showAtLocation(android.os.IBinder token, int gravity, int x, int y) {
        if (isShowing() || mContentView == null) return;
        detachFromAnchor();
        mIsShowing = true;
        mDropped = false;
        WindowManager.LayoutParams p = createParams();
        p.token = token;
        preparePopup(p);
        p.gravity = gravity == Gravity.NO_GRAVITY ? Gravity.TOP | Gravity.START : gravity;
        p.x = x; p.y = y;
        mWindowManager.addView(mDecorView, p);
    }
    public void showAsDropDown(View anchor) { showAsDropDown(anchor, 0, 0); }
    public void showAsDropDown(View anchor, int xoff, int yoff) { showAsDropDown(anchor, xoff, yoff, Gravity.TOP | Gravity.START); }
    public void showAsDropDown(View anchor, int xoff, int yoff, int gravity) {
        if (isShowing() || mContentView == null) return;
        attachToAnchor(anchor, xoff, yoff, gravity);
        mIsShowing = true;
        mDropped = true;
        WindowManager.LayoutParams p = createParams();
        p.token = anchor.getWindowToken();
        preparePopup(p);
        /*
         * Placed under the anchor and added first; then, of a size its content decides, measured in its window and placed
         * where that size has it go (above the anchor when it does not fit under it) -- once the main loop's turn that showed
         * it is over. Its content is measured neither before its window has it nor within showAsDropDown, as on Android, where
         * the first measure of a popup is its window's first traversal, after the call: OneDrive's drop-down menu is a
         * ComposeView, which cannot be measured before it is in a window ("Cannot locate windowRecomposer; View ... is not
         * attached to a window"), nor before the app has given the popup's root the ViewTreeLifecycleOwner Compose looks
         * for there, which it does after showAsDropDown returns ("ViewTreeLifecycleOwner not found from
         * android.widget.PopupWindow$PopupDecor"); the app ended as the menu was opened.
         */
        above(place(anchor, p, xoff, yoff, mWidth, mHeight, gravity, false, mScrollsAnchor && mWidth >= 0 && mHeight >= 0));
        p.windowAnimations = animations();
        if (mContentView.getRawLayoutDirection() == View.LAYOUT_DIRECTION_INHERIT) mDecorView.setLayoutDirection(anchor.getLayoutDirection());      /* (the way of what it belongs to) */
        mWindowManager.addView(mDecorView, p);
        if (mWidth < 0 || mHeight < 0) {
            // (Its window attaches and measures it at its first frame, megler.ViewRoot: placed then, by the size it was given,
            // before it is drawn.)
            final View decor = mDecorView;
            decor.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    decor.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (!isShowing() || mDecorView != decor || mAnchor != anchor) return true;
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) decor.getLayoutParams();
                    int x = lp.x, y = lp.y, w = lp.width, h = lp.height;
                    above(place(anchor, lp, mAnchorXoff, mAnchorYoff, mWidth, mHeight, mAnchorGravity, true, mScrollsAnchor));
                    lp.windowAnimations = animations();
                    if (lp.x == x && lp.y == y && lp.width == w && lp.height == h) return true;
                    mWindowManager.updateViewLayout(decor, lp);
                    return false;
                }
            });
        }
    }
    /*
     * Where a drop-down goes, as Android's findDropDownPosition puts it: under the anchor (at its right edge for the gravity
     * RIGHT), above it where it does not fit under it and fits above, and otherwise moved into the app's frame -- whether
     * clipping is enabled or not (setClippingEnabled(false) only lets the window manager leave it where it is put). A popup
     * that fills its parent is the size of the app's frame, and its window gets that size. It is cut to the frame only when
     * it is clipped to the screen (setIsClippedToScreen). Microsoft Edge's menu, a popup that fills its parent with clipping
     * off, dropped from its "..." button at the bottom right (621,1208), had been left there at the screen's size, with only
     * its top left corner on the screen; on Android it covers the frame from 0,0.
     *
     * `measure`: a size the content decides is measured (the popup is in its window); otherwise it is taken as none. The answer: whether its top is
     * above the anchor's.
     */
    private boolean place(View anchor, WindowManager.LayoutParams p, int xoff, int yoff, int w, int h, int gravity, boolean measure) { return place(anchor, p, xoff, yoff, w, h, gravity, measure, false); }
    private boolean place(View anchor, WindowManager.LayoutParams p, int xoff, int yoff, int w, int h, int gravity, boolean measure, boolean scroll) {
        anchor.getLocationOnScreen(mTmp);
        final int ax = mTmp[0], aw = anchor.getWidth(), ah = anchor.getHeight();
        int ay = mTmp[1];
        if (mOverlapAnchor) yoff -= ah;
        Rect frame = new Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        if (w == ViewGroup.LayoutParams.MATCH_PARENT) w = frame.width();
        if (h == ViewGroup.LayoutParams.MATCH_PARENT) h = frame.height();
        p.width = w; p.height = h;
        final boolean fits = h < 0;
        // a size the content decides: measured, to flip it above when it does not fit under the anchor and to keep it on the screen
        if ((w < 0 || h < 0) && measure) {
            int sw = megler.Native.screenWidth(), sh = megler.Native.screenHeight();
            mDecorView.measure(w < 0 ? View.MeasureSpec.makeMeasureSpec(sw, View.MeasureSpec.AT_MOST) : View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                               h < 0 ? View.MeasureSpec.makeMeasureSpec(sh, View.MeasureSpec.AT_MOST) : View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            if (w < 0) w = mDecorView.getMeasuredWidth();
            if (h < 0) h = mDecorView.getMeasuredHeight();
        }
        if (w < 0) w = 0;
        if (h < 0) h = 0;
        int x = ax + xoff, y = ay + ah + yoff;
        if ((Gravity.getAbsoluteGravity(gravity, anchor.getLayoutDirection()) & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT) x -= w - aw;
        // where it does not fit, what the anchor is in is asked to scroll so far as shows it and the popup under it, and then it is seen again
        if (scroll && !(y >= frame.top && h <= Math.max(frame.bottom - y, y - ah - frame.top) && x >= frame.left && w <= frame.right - x)
            && anchor.requestRectangleOnScreen(new Rect(anchor.getScrollX(), anchor.getScrollY(), anchor.getScrollX() + w + xoff, anchor.getScrollY() + h + ah + yoff), true)) {
            anchor.getLocationOnScreen(mTmp);
            x += mTmp[0] - ax;
            y += mTmp[1] - ay;
            ay = mTmp[1];
        }
        // vertically: under the anchor where it fits; above it where it fits there; else moved into the frame (cut where clipped)
        if (!(y >= frame.top && h <= frame.bottom - y)) {
            if (h <= y - ah - frame.top) y = ay - h + yoff + (mOverlapAnchor ? ah : 0);
            /* (One that is as high as what is in it, and higher than there is room on either side, has the greater of the two, and what is in it that. A size it
               was given is kept, over the anchor.) */
            else if (fits) {
                if (frame.bottom - y >= y - ah - frame.top) p.height = Math.max(1, frame.bottom - y);
                else { p.height = Math.max(1, y - ah - frame.top); y = frame.top; }
            } else {
                if (y + h > frame.bottom) y = frame.bottom - h;
                if (y < frame.top) { y = frame.top; if (mClipToScreen && h > frame.height()) p.height = frame.height(); }
            }
        }
        // horizontally: where it fits; else moved into the frame (cut where clipped)
        if (!(x >= frame.left && w <= frame.right - x)) {
            if (x + w > frame.right) x = frame.right - w;
            if (x < frame.left) { x = frame.left; if (mClipToScreen && w > frame.width()) p.width = frame.width(); }
        }
        p.gravity = Gravity.LEFT | Gravity.TOP;
        p.x = x; p.y = y;
        // ViewRoot places panels inside the screen's insets; these are screen coordinates
        p.x -= insetLeft(); p.y -= insetTop();
        return y < ay;
    }
    protected boolean findDropDownPosition(View anchor, WindowManager.LayoutParams p, int xoff, int yoff, int width, int height, int gravity, boolean allowScroll) { return place(anchor, p, xoff, yoff, width, height, gravity, true, allowScroll); }
    private void above(boolean above) {
        if (above == mIsAbove) return;
        mIsAbove = above;
        if (mBackground == null || !(mRaised instanceof Ground)) return;
        if (mAbove != null) mRaised.setBackground(above ? mAbove : mBelow);
        else mRaised.refreshDrawableState();
    }

    // ---- with its anchor
    protected void attachToAnchor(View anchor, int xoff, int yoff, int gravity) {
        detachFromAnchor();
        mAnchor = anchor;
        mAnchorXoff = xoff;
        mAnchorYoff = yoff;
        mAnchorGravity = gravity;
        final ViewTreeObserver o = anchor.getViewTreeObserver();
        if (o != null) o.addOnScrollChangedListener(mScrolled);
        mAnchorRoot = anchor.getRootView();
        mAnchorRoot.addOnLayoutChangeListener(mLaid);
    }
    protected void detachFromAnchor() {
        if (mAnchor != null && mAnchor.getViewTreeObserver() != null) mAnchor.getViewTreeObserver().removeOnScrollChangedListener(mScrolled);
        if (mAnchorRoot != null) mAnchorRoot.removeOnLayoutChangeListener(mLaid);
        mAnchor = mAnchorRoot = null;
    }
    protected View getAnchor() { return mAnchor; }
    private void align() {
        if (mAnchor == null || !mAnchor.isAttachedToWindow() || mDecorView == null || mDecorView.getHeight() == 0) return;
        final WindowManager.LayoutParams p = (WindowManager.LayoutParams) mDecorView.getLayoutParams();
        final int x = p.x, y = p.y, w = p.width, h = p.height;
        above(place(mAnchor, p, mAnchorXoff, mAnchorYoff, w, h, mAnchorGravity, true));
        /* (What its content decides, it goes on deciding.) */
        p.width = w;
        p.height = h;
        if (p.x != x || p.y != y) mWindowManager.updateViewLayout(mDecorView, p);
    }
    private static int insetLeft() { int[] i = megler.ViewRoot.screenInsetsMegler(); return i[0]; }
    private static int insetTop() { int[] i = megler.ViewRoot.screenInsetsMegler(); return i[1]; }
    /** What was set since it is shown takes effect: whether it has the focus and takes touches, its keyboard and its animation; its size and place by the others. */
    public void update() {
        if (!isShowing() || mDecorView == null) return;
        final WindowManager.LayoutParams p = (WindowManager.LayoutParams) mDecorView.getLayoutParams();
        if (settled(p)) mWindowManager.updateViewLayout(mDecorView, p);
    }
    private boolean settled(WindowManager.LayoutParams p) {
        final int flags = flags(p.flags), animations = animations();
        final boolean other = flags != p.flags || animations != p.windowAnimations;
        p.flags = flags;
        p.windowAnimations = animations;
        return other;
    }
    public void update(int width, int height) {
        if (!isShowing() || mDecorView == null) { if (width >= 0) mWidth = width; if (height >= 0) mHeight = height; return; }
        final WindowManager.LayoutParams p = (WindowManager.LayoutParams) mDecorView.getLayoutParams();
        update(p.x, p.y, width, height, false);
    }
    public void update(int x, int y, int width, int height) { update(x, y, width, height, false); }
    public void update(int x, int y, int width, int height, boolean force) {
        if (width >= 0) mWidth = width;
        if (height >= 0) mHeight = height;
        if (!isShowing() || mDecorView == null) return;
        final WindowManager.LayoutParams p = (WindowManager.LayoutParams) mDecorView.getLayoutParams();
        boolean other = force | settled(p);
        if (width != -1 && p.width != width) { p.width = width; other = true; }
        if (height != -1 && p.height != height) { p.height = height; other = true; }
        if (p.x != x || p.y != y) { p.x = x; p.y = y; other = true; }
        if (other) mWindowManager.updateViewLayout(mDecorView, p);
    }
    /** The size, by an anchor; below zero: as it was set last. */
    public void update(View anchor, int width, int height) { update(anchor, false, 0, 0, width, height); }
    public void update(View anchor, int xoff, int yoff, int width, int height) { update(anchor, true, xoff, yoff, width, height); }
    private void update(View anchor, boolean moved, int xoff, int yoff, int width, int height) {
        if (!isShowing() || mDecorView == null) return;
        if (!moved) { xoff = mAnchorXoff; yoff = mAnchorYoff; }
        if (mAnchor != anchor) attachToAnchor(anchor, xoff, yoff, mAnchorGravity);
        mAnchorXoff = xoff;
        mAnchorYoff = yoff;
        if (width >= 0) mWidth = width;
        if (height >= 0) mHeight = height;
        final WindowManager.LayoutParams p = (WindowManager.LayoutParams) mDecorView.getLayoutParams();
        above(place(anchor, p, xoff, yoff, mWidth, mHeight, mAnchorGravity, true, mScrollsAnchor));
        settled(p);
        mWindowManager.updateViewLayout(mDecorView, p);
    }
    public int getMaxAvailableHeight(View anchor) { return getMaxAvailableHeight(anchor, 0); }
    public int getMaxAvailableHeight(View anchor, int yOffset) { return getMaxAvailableHeight(anchor, yOffset, false); }
    public int getMaxAvailableHeight(View anchor, int yOffset, boolean ignoreBottomDecorations) {
        Rect frame = new Rect(); anchor.getWindowVisibleDisplayFrame(frame);
        anchor.getLocationOnScreen(mTmp);
        int distanceToBottom = frame.bottom - (mTmp[1] + (mOverlapAnchor ? 0 : anchor.getHeight())) - yOffset, distanceToTop = mTmp[1] - frame.top + yOffset;
        int returnedHeight = Math.max(distanceToBottom, distanceToTop);
        if (mBackground != null) { Rect pad = new Rect(); mBackground.getPadding(pad); returnedHeight -= pad.top + pad.bottom; }
        return returnedHeight;
    }
    public void dismiss() {
        if (!isShowing()) return;
        mIsShowing = false;
        try { mWindowManager.removeViewImmediate(mDecorView); } catch (RuntimeException e) {}
        if (mContentView != null && mContentView.getParent() instanceof ViewGroup) ((ViewGroup) mContentView.getParent()).removeView(mContentView);
        mDecorView = mRaised = null;
        mIsAbove = false;
        detachFromAnchor();
        if (mOnDismissListener != null) mOnDismissListener.onDismiss();
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    protected android.view.WindowManager.LayoutParams createPopupLayoutParams(android.os.IBinder p0) { return null; }
    protected android.view.WindowManager.LayoutParams getDecorViewLayoutParams() { return null; }
    public android.transition.Transition getEnterTransition() { return null; }
    public android.transition.Transition getExitTransition() { return null; }
    protected android.graphics.Rect getTransitionEpicenter() { return null; }
    protected boolean hasContentView() { return false; }
    protected boolean hasDecorView() { return false; }
    protected boolean isTransitioningToDismiss() { return (megler.Fill.get(meglerFill, "TransitioningToDismiss") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "TransitioningToDismiss") : false); }
    protected void setDropDown(boolean p0) {}
    protected void setShowing(boolean p0) {}
    protected void setTransitioningToDismiss(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "TransitioningToDismiss", Boolean.valueOf(p0)); }
    protected void update(android.view.View p0, android.view.WindowManager.LayoutParams p1) {}
    protected void updateAboveAnchor(boolean p0) {}
    // ---- end of generated members
}

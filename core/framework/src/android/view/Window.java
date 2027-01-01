package android.view;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.os.Bundle;

/** A window, as PhoneWindow is: the decor (megler.DecorView) holding the content, its look from the theme, its events to the callback. */
public class Window {
    public static final int FEATURE_OPTIONS_PANEL = 0, FEATURE_NO_TITLE = 1, FEATURE_PROGRESS = 2, FEATURE_LEFT_ICON = 3, FEATURE_RIGHT_ICON = 4,
        FEATURE_INDETERMINATE_PROGRESS = 5, FEATURE_CONTEXT_MENU = 6, FEATURE_CUSTOM_TITLE = 7, FEATURE_ACTION_BAR = 8, FEATURE_ACTION_BAR_OVERLAY = 9,
        FEATURE_ACTION_MODE_OVERLAY = 10, FEATURE_SWIPE_TO_DISMISS = 11, FEATURE_CONTENT_TRANSITIONS = 12, FEATURE_ACTIVITY_TRANSITIONS = 13;
    public static final int ID_ANDROID_CONTENT = android.R.id.content, PROGRESS_VISIBILITY_ON = -1, PROGRESS_VISIBILITY_OFF = -2,
        DECOR_CAPTION_SHADE_AUTO = 0, DECOR_CAPTION_SHADE_LIGHT = 1, DECOR_CAPTION_SHADE_DARK = 2;
    public static final String NAVIGATION_BAR_BACKGROUND_TRANSITION_NAME = "android:navigation:background", STATUS_BAR_BACKGROUND_TRANSITION_NAME = "android:status:background";
    public interface Callback {
        boolean dispatchKeyEvent(KeyEvent e);
        boolean dispatchKeyShortcutEvent(KeyEvent e);
        boolean dispatchTouchEvent(MotionEvent e);
        boolean dispatchTrackballEvent(MotionEvent e);
        boolean dispatchGenericMotionEvent(MotionEvent e);
        boolean dispatchPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent e);
        View onCreatePanelView(int featureId);
        boolean onCreatePanelMenu(int featureId, Menu menu);
        boolean onPreparePanel(int featureId, View view, Menu menu);
        boolean onMenuOpened(int featureId, Menu menu);
        boolean onMenuItemSelected(int featureId, MenuItem item);
        void onWindowAttributesChanged(WindowManager.LayoutParams attrs);
        void onContentChanged();
        void onWindowFocusChanged(boolean hasFocus);
        void onAttachedToWindow();
        void onDetachedFromWindow();
        void onPanelClosed(int featureId, Menu menu);
        boolean onSearchRequested();
        boolean onSearchRequested(android.view.SearchEvent e);
        ActionMode onWindowStartingActionMode(ActionMode.Callback cb);
        ActionMode onWindowStartingActionMode(ActionMode.Callback cb, int type);
        void onActionModeStarted(ActionMode mode);
        void onActionModeFinished(ActionMode mode);
        default void onProvideKeyboardShortcuts(java.util.List<KeyboardShortcutGroup> data, Menu menu, int deviceId) {}
        default void onPointerCaptureChanged(boolean hasCapture) {}
    }
    public interface OnFrameMetricsAvailableListener { void onFrameMetricsAvailable(Window w, FrameMetrics m, int dropCount); }
    public interface OnRestrictedCaptionAreaChangedListener { void onRestrictedCaptionAreaChanged(android.graphics.Rect r); }

    private final Context mContext;
    private Callback mCallback;
    private final WindowManager.LayoutParams mAttrs = new WindowManager.LayoutParams();
    private megler.DecorView mDecor;
    private ViewGroup mContentParent;
    private int mFeatures, mLocalFeatures;
    private WindowManager mWindowManager;
    private boolean mFloating, mTranslucent, mDecorFits = true, mActive, mDestroyed, mIsActivityWindow;
    private int mStatusBarColor, mNavigationBarColor;
    private CharSequence mTitle;
    private Drawable mBackground;
    private int mDefaultSoftInput;
    private Callback mFallbackCallback;

    public Window(Context c) { mContext = c; }
    private boolean mStyled;
    /* Whether the app has set its content: Android's mContentParentExplicitlySet. */
    private boolean mContentSet;
    /** The theme's window attributes: read when first needed (the decor, isFloating), so a theme the activity sets in onCreate counts. */
    private void ensureStyle() {
        if (mStyled) return;
        mStyled = true;
        Context c = mContext;
        TypedArray a = c.obtainStyledAttributes(megler.S.Window);
        mFloating = a.getBoolean(megler.S.Window_windowIsFloating, false);
        mTranslucent = a.getBoolean(megler.S.Window_windowIsTranslucent, false);
        if (a.getBoolean(megler.S.Window_windowNoTitle, false)) requestFeature(FEATURE_NO_TITLE);
        else if (a.getBoolean(megler.S.Window_windowActionBar, false)) requestFeature(FEATURE_ACTION_BAR);
        if (a.getBoolean(megler.S.Window_windowActionBarOverlay, false)) requestFeature(FEATURE_ACTION_BAR_OVERLAY);
        if (a.getBoolean(megler.S.Window_windowFullscreen, false)) themed(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (a.getBoolean(megler.S.Window_windowTranslucentStatus, false)) themed(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        if (a.getBoolean(megler.S.Window_windowTranslucentNavigation, false)) themed(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        if (a.getBoolean(megler.S.Window_windowDrawsSystemBarBackgrounds, false)) themed(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (!mStatusBarColorSet) mStatusBarColor = a.getColor(megler.S.Window_statusBarColor, 0xFF000000);
        if (!mNavigationBarColorSet) mNavigationBarColor = a.getColor(megler.S.Window_navigationBarColor, 0xFF000000);
        if (!mBackgroundSet) mBackground = a.getDrawable(megler.S.Window_windowBackground);
        if (System.getenv("TL_VIEW_DUMP") != null) {
            android.util.TypedValue tv = a.peekValue(megler.S.Window_windowBackground), r = new android.util.TypedValue();
            boolean ok = c.getTheme().resolveAttribute(android.R.attr.windowBackground, r, false);
            android.util.Log.d("ViewDump", "window background " + (tv == null ? "none" : "type=0x" + Integer.toHexString(tv.type) + " data=0x" + Integer.toHexString(tv.data)) + " theme(" + c.getTheme() + ") says " + (ok ? "type=0x" + Integer.toHexString(r.type) + " data=0x" + Integer.toHexString(r.data) : "nothing") + " -> " + mBackground + "; context " + c.getClass().getName());
        }
        mDefaultSoftInput = a.getInt(megler.S.Window_windowSoftInputMode, 0);
        if (!mSoftInputSet) mAttrs.softInputMode = mDefaultSoftInput;
        mAttrs.layoutInDisplayCutoutMode = a.getInt(megler.S.Window_windowLayoutInDisplayCutoutMode, 0);
        if (!mElevationSet) mElevation = a.getDimension(megler.S.Window_windowElevation, 0);
        if (mAttrs.windowAnimations == 0) mAttrs.windowAnimations = a.getResourceId(megler.S.Window_windowAnimationStyle, 0);
        if (mFloating) {
            if (!mLayoutSet) { mAttrs.width = WindowManager.LayoutParams.WRAP_CONTENT; mAttrs.height = WindowManager.LayoutParams.WRAP_CONTENT; }
            if (!mGravitySet) mAttrs.gravity = Gravity.CENTER;
        } else if ((mAttrs.privateFlags & WindowManager.LayoutParams.MEGLER_FITS_SAID) == 0) {
            /* (It lies under the system's bars, and its decor keeps the content off them: PhoneWindow.generateLayout.) */
            mAttrs.setFitInsetsSides(0);
            mAttrs.setFitInsetsTypes(0);
        }
        /* What is behind is dimmed where the theme says so, and behind a floating window where it says nothing: a sheet from the
           bottom is a dialog that fills the screen (Material's BottomSheetDialog: windowIsFloating false, backgroundDimEnabled true). */
        if (a.getBoolean(megler.S.Window_backgroundDimEnabled, mFloating)) {
            themed(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            if (!mDimSet) mAttrs.dimAmount = a.getFloat(megler.S.Window_backgroundDimAmount, 0.5f);
        }
        a.recycle();
    }
    /* A flag of the theme's, unless the app has set or cleared that one itself: before its content, as a rule (Android's getForcedWindowFlags). */
    private void themed(int flag) { mAttrs.flags |= flag & ~mFlagsSet; }
    private int mFlagsSet;
    private boolean mStatusBarColorSet, mNavigationBarColorSet, mBackgroundSet, mSoftInputSet, mLayoutSet, mGravitySet, mDimSet;
    public final Context getContext() { return mContext; }
    public final TypedArray getWindowStyle() { return mContext.obtainStyledAttributes(megler.S.Window); }
    public void setCallback(Callback cb) { mCallback = cb; }
    public final Callback getCallback() { return mCallback; }
    public void meglerSetActivityWindow(boolean a) { mIsActivityWindow = a; if (a) mAttrs.type = WindowManager.LayoutParams.TYPE_BASE_APPLICATION; }
    public boolean meglerIsActivityWindow() { return mIsActivityWindow; }
    public void setWindowManager(WindowManager wm, android.os.IBinder token, String name) { setWindowManager(wm, token, name, false); }
    public void setWindowManager(WindowManager wm, android.os.IBinder token, String name, boolean hw) { mWindowManager = wm; mAttrs.token = token; }
    public WindowManager getWindowManager() { if (mWindowManager == null) mWindowManager = (WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE); return mWindowManager; }
    public final WindowManager.LayoutParams getAttributes() { ensureStyle(); return mAttrs; }
    public void setAttributes(WindowManager.LayoutParams a) { mAttrs.copyFrom(a); dispatchAttrs(); }
    private void dispatchAttrs() { if (mCallback != null) mCallback.onWindowAttributesChanged(mAttrs); if (mDecor != null) { megler.ViewRoot r = megler.ViewRoot.of(mDecor); if (r != null) r.setLayoutParams(mAttrs); mDecor.requestApplyInsets(); } }
    public void addFlags(int f) { setFlags(f, f); }
    public void clearFlags(int f) { setFlags(0, f); }
    public void setFlags(int f, int mask) { mAttrs.flags = (mAttrs.flags & ~mask) | (f & mask); mFlagsSet |= mask; dispatchAttrs(); }
    public void addPrivateFlags(int f) {}
    public void setLayout(int w, int h) { mLayoutSet = true; mAttrs.width = w; mAttrs.height = h; dispatchAttrs(); }
    public void setGravity(int g) { mGravitySet = true; mAttrs.gravity = g; dispatchAttrs(); }
    public void setType(int t) { mAttrs.type = t; }
    public void setFormat(int f) { mAttrs.format = f; if (mTakenView != null) mTakenView.getHolder().setFormat(f); }
    public void setWindowAnimations(int a) { mAttrs.windowAnimations = a; dispatchAttrs(); }
    public void setSoftInputMode(int m) {
        mSoftInputSet = m != WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        if (mSoftInputSet) mAttrs.softInputMode = m;
        dispatchAttrs();
    }
    public void setDimAmount(float a) { mAttrs.dimAmount = a; mDimSet = true; dispatchAttrs(); }
    public void setBackgroundBlurRadius(int r) {}
    /** How high the window stands over what is behind it (the theme's windowElevation until the app says it): its decor's, which has the shadow. */
    private float mElevation;
    private boolean mElevationSet;
    public void setElevation(float e) {
        mElevation = e;
        mElevationSet = true;
        if (mDecor != null) { mDecor.setElevation(e); mAttrs.setSurfaceInsets(mDecor, true, false); }
        dispatchAttrs();
    }
    public float getElevation() { return mElevation; }
    public void setClipToOutline(boolean c) {}
    public void setColorMode(int m) {}
    public void setSustainedPerformanceMode(boolean e) {}
    public void setPreferMinimalPostProcessing(boolean b) {}
    /**
     * Whether what lies over everything -- floating buttons, bubbles, menus ("Display over other apps") -- goes away while this window is shown
     * (megler.ViewRoot.overlays): for a page where something is granted or paid, which a window over it could cover.
     */
    public final void setHideOverlayWindows(boolean hide) {
        final Context c = getContext();
        if (c.checkSelfPermission("android.permission.HIDE_NON_SYSTEM_OVERLAY_WINDOWS") != android.content.pm.PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission("android.permission.HIDE_OVERLAY_WINDOWS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            throw new SecurityException("Permission denial: setHideOverlayWindows: HIDE_OVERLAY_WINDOWS");
        meglerHideOverlayWindows(hide);
    }
    /** The same for Megler's own pages of permissions. (WindowManager.LayoutParams.SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS.) */
    public final void meglerHideOverlayWindows(boolean hide) {
        final int flags = hide ? mAttrs.privateFlags | 0x80000 : mAttrs.privateFlags & ~0x80000;
        if (flags == mAttrs.privateFlags) return;
        mAttrs.privateFlags = flags;
        dispatchAttrs();
    }
    public void setFrameRateBoostOnTouchEnabled(boolean b) {}
    /*
     * A feature asked for, before the app sets its content; after that it is an exception, as on Android (which throws for
     * FEATURE_NO_TITLE too). The decor may be there: androidx's SplashScreen looks at it (getDecorView) before super.onCreate,
     * and Qt 6's QtActivity asks for the action bar after that, which was the exception here and ended Stellarium at its start
     * (reports #333, #334). A window with no title, asked for or the theme's, has no action bar whichever came first.
     */
    public boolean requestFeature(int f) {
        if (mContentSet && f != FEATURE_NO_TITLE) throw new android.util.AndroidRuntimeException("requestFeature() must be called before adding content");
        if (f == FEATURE_ACTION_BAR && hasFeature(FEATURE_NO_TITLE)) return false;
        if (f == FEATURE_NO_TITLE) mFeatures &= ~(1 << FEATURE_ACTION_BAR);
        mFeatures |= 1 << f;
        return true;
    }
    public boolean hasFeature(int f) { return (mFeatures & (1 << f)) != 0; }
    protected final int getFeatures() { return mFeatures; }
    public final int getLocalFeatures() { return mFeatures; }
    public void setFeatureDrawableResource(int f, int id) {}
    public void setFeatureDrawable(int f, Drawable d) {}
    public void setFeatureInt(int f, int v) {
        // (FEATURE_CUSTOM_TITLE's layout into the title's frame, as Android's; the other features' values are not drawn here.)
        if (f == FEATURE_CUSTOM_TITLE && mDecor != null && hasFeature(FEATURE_CUSTOM_TITLE)) {
            android.widget.FrameLayout frame = mDecor.customTitleFrame();
            if (frame != null) LayoutInflater.from(mContext).inflate(v, frame);
        }
    }
    public boolean isFloating() { ensureStyle(); return mFloating; }
    /** Whether its theme lets what is below show through (windowIsTranslucent): the activity below stays visible, as on Android. */
    public boolean meglerIsTranslucent() { ensureStyle(); return mTranslucent; }
    public boolean isActive() { return mActive; }
    public void makeActive() { mActive = true; }
    public final boolean isDestroyed() { return mDestroyed; }
    public void meglerDestroy() { mDestroyed = true; }
    public boolean isWideColorGamut() { return false; }

    // ---- the decor
    public View getDecorView() { if (mDecor == null) installDecor(); return mDecor; }
    public View peekDecorView() { return mDecor; }
    private void installDecor() {
        ensureStyle();
        mDecor = new megler.DecorView(mContext, this);
        mDecor.setId(View.NO_ID);
        if (mBackground != null) mDecor.setWindowBackground(mBackground);
        mDecor.setElevation(mElevation);
        // (A title bar of the themes before Holo where the window has no action bar and its theme or the app did not take the
        // title away, as Android's screen_title; the app's own with FEATURE_CUSTOM_TITLE. Not on a floating window: a
        // dialog's title is the dialog's.)
        // (An activity run inside another, a tab of a TabActivity, has neither: its group's window has them, as Android's
        // child window has only the features its container has not.)
        boolean child = mContext instanceof android.app.Activity && ((android.app.Activity) mContext).isChild();
        boolean titleBar = !child && !mFloating && !hasFeature(FEATURE_NO_TITLE) && !hasFeature(FEATURE_ACTION_BAR);
        mContentParent = mDecor.makeContent(!child && hasFeature(FEATURE_ACTION_BAR) && !mFloating, titleBar, titleBar && hasFeature(FEATURE_CUSTOM_TITLE),
            mTitle != null ? mTitle : mContext instanceof android.app.Activity ? ((android.app.Activity) mContext).getTitle() : null);
        meglerPlaceTakenSurface();
    }
    public <T extends View> T findViewById(int id) { return getDecorView().findViewById(id); }
    public final <T extends View> T requireViewById(int id) { T v = getDecorView().findViewById(id); if (v == null) throw new IllegalArgumentException("ID does not reference a View inside this Window"); return v; }
    public void setContentView(int layout) {
        if (mContentParent == null) installDecor(); else mContentParent.removeAllViews();
        LayoutInflater.from(mContext).inflate(layout, mContentParent);
        if (mCallback != null && !mDestroyed) mCallback.onContentChanged();
        mContentSet = true;
    }
    public void setContentView(View v) { setContentView(v, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)); }
    public void setContentView(View v, ViewGroup.LayoutParams p) {
        if (mContentParent == null) installDecor(); else mContentParent.removeAllViews();
        mContentParent.addView(v, p);
        if (mCallback != null && !mDestroyed) mCallback.onContentChanged();
        mContentSet = true;
    }
    public void addContentView(View v, ViewGroup.LayoutParams p) {
        if (mContentParent == null) installDecor();
        mContentParent.addView(v, p);
        if (mCallback != null && !mDestroyed) mCallback.onContentChanged();
    }
    public void clearContentView() { if (mContentParent != null) mContentParent.removeAllViews(); }
    public View getCurrentFocus() { return mDecor != null ? mDecor.findFocus() : null; }
    public LayoutInflater getLayoutInflater() { return LayoutInflater.from(mContext); }
    public void setTitle(CharSequence t) { mTitle = t; if (mDecor != null) mDecor.setTitle(t); }
    public void setTitleColor(int c) { if (mDecor != null) mDecor.setTitleColor(c); }
    public void setBackgroundDrawable(Drawable d) { mBackgroundSet = true; mBackground = d; if (mDecor != null) mDecor.setWindowBackground(d); }
    public void setBackgroundDrawableResource(int id) { setBackgroundDrawable(mContext.getDrawable(id)); }
    /*
     * The bars' colours: their strips drawn again (megler.DecorView.meglerBarChanged), nothing when the colour is the same. They
     * were the whole window's every time, and Yandex Maps sets the status bar's colour as its map moves: the whole screen drawn
     * again 54 times in ten seconds (package 531).
     */
    public void setStatusBarColor(int c) {
        boolean same = mStatusBarColorSet && mStatusBarColor == c;
        mStatusBarColorSet = true;
        mStatusBarColor = c;
        if (mDecor != null && !same) mDecor.meglerBarChanged(true);
    }
    public int getStatusBarColor() { ensureStyle(); return mStatusBarColor; }
    public void setNavigationBarColor(int c) {
        boolean same = mNavigationBarColorSet && mNavigationBarColor == c;
        mNavigationBarColorSet = true;
        mNavigationBarColor = c;
        if (mDecor != null && !same) mDecor.meglerBarChanged(false);
    }
    public int getNavigationBarColor() { ensureStyle(); return mNavigationBarColor; }
    public void setNavigationBarDividerColor(int c) {}
    public void setStatusBarContrastEnforced(boolean e) {}
    public void setNavigationBarContrastEnforced(boolean e) {}
    public boolean isStatusBarContrastEnforced() { return false; }
    public boolean isNavigationBarContrastEnforced() { return false; }
    public void setDecorFitsSystemWindows(boolean f) { mDecorFits = f; if (mDecor != null) mDecor.requestApplyInsets(); }
    public boolean meglerDecorFits() {
        if (!mDecorFits) return false;
        int f = mAttrs.flags;
        if ((f & (WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)) != 0) return false;
        int sys = mDecor != null ? mDecor.getSystemUiVisibility() | mAttrs.systemUiVisibility : mAttrs.systemUiVisibility;
        if ((sys & (View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)) != 0) return false;
        return true;
    }
    public boolean meglerFullscreen() { return (mAttrs.flags & WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0; }
    public WindowInsetsController getInsetsController() { View d = getDecorView(); WindowInsetsController c = d.getWindowInsetsController(); return c != null ? c : megler.DecorView.fallbackInsetsController(); }
    public void setLocalFocus(boolean f, boolean inTouch) {}
    public void injectInputEvent(InputEvent e) {}
    public void takeKeyEvents(boolean b) { getDecorView().setFocusable(b); }
    /*
     * The window's surface and its input taken by the app, as NativeActivity takes them for its native code. Android then
     * draws none of the window's views: the window's surface is the callback's, made, changed and destroyed with the window,
     * and every touch and key of the window goes into an InputQueue made for it when the window is added (ViewRootImpl.setView)
     * and disposed of when it goes. Here the surface is a SurfaceView under the content, the whole of the decor (the views
     * above it draw nothing where they have no background, as NativeActivity's content has none), its holder's callbacks the
     * taker's; and the input is taken by the decor (megler.DecorView.dispatchTouchEvent, dispatchKeyEvent) while the queue is
     * there. Taken back (null) before the window is shown, as an app on top of NativeActivity may to draw on a SurfaceView of
     * its own (KOReader on an e-ink reader), the window is an ordinary one again.
     */
    private SurfaceHolder.Callback2 mTakeSurface;
    private SurfaceView mTakenView;
    private InputQueue.Callback mTakeInputQueue;
    private InputQueue mInputQueue;
    public void takeSurface(SurfaceHolder.Callback2 cb) { mTakeSurface = cb; meglerPlaceTakenSurface(); }
    public void takeInputQueue(InputQueue.Callback cb) { mTakeInputQueue = cb; }
    private void meglerPlaceTakenSurface() {
        if (mDecor == null) return;
        if (mTakeSurface == null) {
            if (mTakenView != null && mTakenView.getParent() == mDecor) mDecor.removeView(mTakenView);
            mTakenView = null;
            return;
        }
        if (mTakenView != null) return;
        mTakenView = new SurfaceView(mContext);
        mTakenView.getHolder().setFormat(mAttrs.format);
        mTakenView.getHolder().addCallback(new SurfaceHolder.Callback2() {
            public void surfaceCreated(SurfaceHolder h) { if (mTakeSurface != null) mTakeSurface.surfaceCreated(h); }
            public void surfaceChanged(SurfaceHolder h, int format, int w, int ht) { if (mTakeSurface != null) mTakeSurface.surfaceChanged(h, format, w, ht); }
            public void surfaceDestroyed(SurfaceHolder h) { if (mTakeSurface != null) mTakeSurface.surfaceDestroyed(h); }
            public void surfaceRedrawNeeded(SurfaceHolder h) { if (mTakeSurface != null) mTakeSurface.surfaceRedrawNeeded(h); }
        });
        mDecor.addView(mTakenView, 0, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }
    /** Megler: the window was added (megler.DecorView.onAttachedToWindow): the queue of its input is made for the one who took it. */
    public void meglerAttached() {
        if (mTakeInputQueue != null && mInputQueue == null) {
            mInputQueue = new InputQueue(this);
            mTakeInputQueue.onInputQueueCreated(mInputQueue);
        }
    }
    /** Megler: the window was removed: its input's queue goes. */
    public void meglerDetached() {
        InputQueue q = mInputQueue;
        if (q == null) return;
        mInputQueue = null;
        if (mTakeInputQueue != null) mTakeInputQueue.onInputQueueDestroyed(q);
        q.dispose();
    }
    /** Megler: the view that stands for the window's surface while the app has taken it (megler.DecorView draws nothing else), or null. */
    public View meglerTakenSurfaceView() { return mTakeSurface != null ? mTakenView : null; }
    /** Megler: an event of the window's for the queue of its input, while one takes it: true when it went there. */
    public boolean meglerTakenInput(InputEvent e) { InputQueue q = mInputQueue; return q != null && q.meglerSend(e); }
    /** The options menu of a window without an action bar, at its foot (megler.DecorView); and its context menu. */
    public void openPanel(int f, KeyEvent e) { if (f == FEATURE_OPTIONS_PANEL && mDecor != null) mDecor.openOptions(); }
    public void closePanel(int f) {
        if (mDecor == null) return;
        if (f == FEATURE_CONTEXT_MENU) mDecor.closeContextMenu();
        else if (f == FEATURE_OPTIONS_PANEL) mDecor.closeOptions();
    }
    public void togglePanel(int f, KeyEvent e) { if (f == FEATURE_OPTIONS_PANEL && mDecor != null && !mDecor.closeOptions()) mDecor.openOptions(); }
    public void invalidatePanelMenu(int f) { if (f == FEATURE_OPTIONS_PANEL && mDecor != null) mDecor.invalidateOptions(); }
    public boolean performPanelShortcut(int f, int code, KeyEvent e, int flags) { return false; }
    public boolean performPanelIdentifierAction(int f, int id, int flags) { return false; }
    public void closeAllPanels() { closePanel(FEATURE_OPTIONS_PANEL); closePanel(FEATURE_CONTEXT_MENU); }
    public boolean performContextMenuIdentifierAction(int id, int flags) { return false; }
    public void onConfigurationChanged(android.content.res.Configuration c) {}
    public void setChildDrawable(int f, Drawable d) {}
    public void setChildInt(int f, int v) {}
    public boolean isShortcutKey(int code, KeyEvent e) { return false; }
    /* (Windows' volume keys are Windows': only told what it was given.) */
    private int mVolumeControlStream = android.media.AudioManager.USE_DEFAULT_STREAM_TYPE;
    public void setVolumeControlStream(int s) { mVolumeControlStream = s; }
    public int getVolumeControlStream() { return mVolumeControlStream; }
    public void setMediaController(android.media.session.MediaController c) {}
    public void setUiOptions(int o) {}
    public void setIcon(int r) {}
    public void setDefaultIcon(int r) {}
    public void setLogo(int r) {}
    public void setDefaultLogo(int r) {}
    /*
     * Whether a touch beside it puts the window away: by its theme, or as the app said before or after its views were there; and which touch does, as Android has it, one that is
     * lifted there. (Any touch no view took did in a screen that looks like a dialog, one on an empty place in it too, until 2026-12-29.)
     */
    private boolean mCloseOnTouchOutside, mCloseOnTouchOutsideSet;
    public void setCloseOnTouchOutside(boolean c) { mCloseOnTouchOutside = c; mCloseOnTouchOutsideSet = true; }
    public void setCloseOnTouchOutsideIfNotSet(boolean c) { if (!mCloseOnTouchOutsideSet) setCloseOnTouchOutside(c); }
    public boolean shouldCloseOnTouchOutside() { return mCloseOnTouchOutside; }
    public boolean shouldCloseOnTouch(Context context, MotionEvent e) {
        return (e.getAction() == MotionEvent.ACTION_UP && isOutOfBounds(context, e) || e.getAction() == MotionEvent.ACTION_OUTSIDE) && mCloseOnTouchOutside && peekDecorView() != null;
    }
    private boolean isOutOfBounds(Context context, MotionEvent e) {
        final int x = (int) e.getX(), y = (int) e.getY(), slop = ViewConfiguration.get(context).getScaledWindowTouchSlop();
        final View d = getDecorView();
        return x < -slop || y < -slop || x > d.getWidth() + slop || y > d.getHeight() + slop;
    }
    public void setAllowEnterTransitionOverlap(boolean b) {}
    public void setAllowReturnTransitionOverlap(boolean b) {}
    public void setEnterTransition(android.transition.Transition t) {}
    public void setExitTransition(android.transition.Transition t) {}
    public void setReturnTransition(android.transition.Transition t) {}
    public void setReenterTransition(android.transition.Transition t) {}
    public void setSharedElementEnterTransition(android.transition.Transition t) {}
    public void setSharedElementExitTransition(android.transition.Transition t) {}
    public void setSharedElementsUseOverlay(boolean b) {}
    public void setTransitionBackgroundFadeDuration(long d) {}
    public android.transition.Transition getEnterTransition() { return null; } public android.transition.Transition getExitTransition() { return null; }
    public android.transition.Transition getReturnTransition() { return null; } public android.transition.Transition getReenterTransition() { return null; }
    public android.transition.Transition getSharedElementEnterTransition() { return null; } public android.transition.Transition getSharedElementExitTransition() { return null; }
    public android.transition.Transition getSharedElementReturnTransition() { return null; } public android.transition.Transition getSharedElementReenterTransition() { return null; }
    public void setSharedElementReturnTransition(android.transition.Transition t) {} public void setSharedElementReenterTransition(android.transition.Transition t) {}
    public boolean getAllowEnterTransitionOverlap() { return true; } public boolean getAllowReturnTransitionOverlap() { return true; }
    public boolean getSharedElementsUseOverlay() { return true; } public long getTransitionBackgroundFadeDuration() { return 0; }
    public void setTransitionManager(android.transition.TransitionManager m) {} public android.transition.TransitionManager getTransitionManager() { return null; }
    public android.transition.Scene getContentScene() { return null; }
    public void addOnFrameMetricsAvailableListener(OnFrameMetricsAvailableListener l, android.os.Handler h) {}
    public void removeOnFrameMetricsAvailableListener(OnFrameMetricsAvailableListener l) {}
    private megler.BackDispatcher mBackDispatcher;
    public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher() { if (mBackDispatcher == null) mBackDispatcher = new megler.BackDispatcher(getContext()); return mBackDispatcher; }
    public boolean meglerDispatchBack() { return mBackDispatcher != null && mBackDispatcher.dispatch(); }
    public boolean meglerDispatchBackKey(KeyEvent e) { return mBackDispatcher != null && mBackDispatcher.dispatchKey(e); }
    public void setRestrictedCaptionAreaListener(OnRestrictedCaptionAreaChangedListener l) {}
    public void setSystemGestureExclusionRects(java.util.List<android.graphics.Rect> r) {}
    public android.view.WindowInsets getRootWindowInsetsMegler() { return mDecor == null ? null : mDecor.getRootWindowInsets(); }
    /** What its views keep, each with an id, and which of them has the focus; as PhoneWindow's. */
    public Bundle saveHierarchyState() {
        final Bundle b = new Bundle();
        final View decor = peekDecorView();
        if (decor == null) return b;
        final android.util.SparseArray<android.os.Parcelable> states = new android.util.SparseArray<>();
        decor.saveHierarchyState(states);
        b.putSparseParcelableArray("android:views", states);
        final View focused = decor.findFocus();
        if (focused != null && focused.getId() != View.NO_ID) b.putInt("android:focusedViewId", focused.getId());
        return b;
    }
    public void restoreHierarchyState(Bundle b) {
        final View decor = peekDecorView();
        if (decor == null || b == null) return;
        final android.util.SparseArray<android.os.Parcelable> states = b.getSparseParcelableArray("android:views");
        if (states != null) decor.restoreHierarchyState(states);
        final int id = b.getInt("android:focusedViewId", View.NO_ID);
        final View focused = id != View.NO_ID ? decor.findViewById(id) : null;
        if (focused != null) focused.requestFocus();
    }
    public android.media.session.MediaController getMediaController() { return null; }

    // ---- the decor's events: through the callback (an activity or dialog), which hands back to these
    public boolean superDispatchKeyEvent(KeyEvent e) { return mDecor != null && mDecor.superDispatchKeyEvent(e); }
    public boolean superDispatchKeyShortcutEvent(KeyEvent e) { return mDecor != null && mDecor.superDispatchKeyShortcutEvent(e); }
    public boolean superDispatchTouchEvent(MotionEvent e) { return mDecor != null && mDecor.superDispatchTouchEvent(e); }
    public boolean superDispatchTrackballEvent(MotionEvent e) { return mDecor != null && mDecor.superDispatchTrackballEvent(e); }
    public boolean superDispatchGenericMotionEvent(MotionEvent e) { return mDecor != null && mDecor.superDispatchGenericMotionEvent(e); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    protected static final int DEFAULT_FEATURES = 65;
    public static final int FEATURE_MAX = 13;
    public static final int PROGRESS_END = 10000;
    public static final int PROGRESS_INDETERMINATE_OFF = -4;
    public static final int PROGRESS_INDETERMINATE_ON = -3;
    public static final int PROGRESS_SECONDARY_END = 30000;
    public static final int PROGRESS_SECONDARY_START = 20000;
    public static final int PROGRESS_START = 0;
    protected static boolean sToolkitSetFrameRateReadOnlyFlagValue;
    public static int getDefaultFeatures(android.content.Context p0) { return 0; }
    public void addSystemFlags(int p0) {}
    public void alwaysReadCloseOnTouchAttr() {}
    public boolean decorFitsSystemWindows() { return false; }
    public void destroy() {}
    public void dispatchOnSystemBarAppearanceChanged(int p0) {}
    public void dispatchOnWindowDismissed(boolean p0, boolean p1) { if (mDismissed != null) mDismissed.onWindowDismissed(p0, p1); }
    public void dispatchOnWindowSwipeDismissed() {}
    protected void dispatchWindowAttributesChanged(android.view.WindowManager.LayoutParams p0) {}
    public int getColorMode() { return 0; }
    public android.view.Window getContainer() { return (android.view.Window) megler.Fill.get(meglerFill, "Container"); }
    public float getDesiredHdrHeadroom() { return (megler.Fill.get(meglerFill, "DesiredHdrHeadroom") instanceof Float ? (Float) megler.Fill.get(meglerFill, "DesiredHdrHeadroom") : 0f); }
    protected int getForcedWindowFlags() { return 0; }
    public boolean getFrameRateBoostOnTouchEnabled() { return false; }
    public android.view.View getNavigationBarBackgroundView() { return null; }
    public int getNavigationBarDividerColor() { return 0; }
    public android.view.AttachedSurfaceControl getRootSurfaceControl() { return null; }
    public android.view.View getStatusBarBackgroundView() { return null; }
    public int getSystemBarAppearance() { return (megler.Fill.get(meglerFill, "SystemBarAppearance") instanceof Integer ? (Integer) megler.Fill.get(meglerFill, "SystemBarAppearance") : 0); }
    public java.util.List getSystemGestureExclusionRects() { return new java.util.ArrayList(); }
    public android.view.Window.WindowControllerCallback getWindowControllerCallback() { return (android.view.Window.WindowControllerCallback) megler.Fill.get(meglerFill, "WindowControllerCallback"); }
    public boolean hasChildren() { return false; }
    protected boolean hasSoftInputMode() { return false; }
    protected boolean haveDimAmount() { return false; }
    public boolean isFrameRatePowerSavingsBalanced() { return (megler.Fill.get(meglerFill, "FrameRatePowerSavingsBalanced") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "FrameRatePowerSavingsBalanced") : false); }
    public boolean isOverlayWithDecorCaptionEnabled() { return (megler.Fill.get(meglerFill, "OverlayWithDecorCaptionEnabled") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "OverlayWithDecorCaptionEnabled") : false); }
    public void notifyRestrictedCaptionAreaCallback(int p0, int p1, int p2, int p3) {}
    protected void onActive() {}
    protected void onDestroy() {}
    public void onMultiWindowModeChanged() {}
    public void onPictureInPictureModeChanged(boolean p0) {}
    public void registerScrollCaptureCallback(android.view.ScrollCaptureCallback p0) {}
    protected void removeFeature(int p0) {}
    public void setContainer(android.view.Window p0) { meglerFill = megler.Fill.put(meglerFill, "Container", p0); }
    public void setDecorCallback(android.view.Window.DecorCallback p0) {}
    public void setDecorCaptionShade(int p0) {}
    protected void setDefaultWindowFormat(int p0) {}
    public void setDesiredHdrHeadroom(float p0) { meglerFill = megler.Fill.put(meglerFill, "DesiredHdrHeadroom", Float.valueOf(p0)); }
    public void setFeatureDrawableAlpha(int p0, int p1) {}
    public void setFeatureDrawableUri(int p0, android.net.Uri p1) {}
    public void setFrameRatePowerSavingsBalanced(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "FrameRatePowerSavingsBalanced", Boolean.valueOf(p0)); }
    private OnWindowDismissedCallback mDismissed;
    public void setOnWindowDismissedCallback(android.view.Window.OnWindowDismissedCallback p0) { mDismissed = p0; }
    public void setOnWindowSwipeDismissedCallback(android.view.Window.OnWindowSwipeDismissedCallback p0) {}
    public void setOverlayWithDecorCaptionEnabled(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "OverlayWithDecorCaptionEnabled", Boolean.valueOf(p0)); }
    public void setResizingCaptionDrawable(android.graphics.drawable.Drawable p0) {}
    public void setSystemBarAppearance(int p0) { meglerFill = megler.Fill.put(meglerFill, "SystemBarAppearance", Integer.valueOf(p0)); }
    public void setTheme(int p0) {}
    public void setUiOptions(int p0, int p1) {}
    public void setWindowControllerCallback(android.view.Window.WindowControllerCallback p0) { meglerFill = megler.Fill.put(meglerFill, "WindowControllerCallback", p0); }
    public void setWindowManager(android.view.WindowManager p0, android.os.IBinder p1, java.lang.String p2, boolean p3, boolean p4) {}
    public void unregisterScrollCaptureCallback(android.view.ScrollCaptureCallback p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public interface DecorCallback {
        boolean onDrawLegacyNavigationBarBackgroundChanged(boolean p0);
        void onSystemBarAppearanceChanged(int p0);
    }
    public interface OnContentApplyWindowInsetsListener {
        android.util.Pair onContentApplyWindowInsets(android.view.View p0, android.view.WindowInsets p1);
    }
    public interface OnWindowDismissedCallback {
        void onWindowDismissed(boolean p0, boolean p1);
    }
    public interface OnWindowSwipeDismissedCallback {
        void onWindowSwipeDismissed();
    }
    public interface WindowControllerCallback {
        void enterPictureInPictureModeIfPossible();
        boolean isTaskRoot();
        void toggleFreeformWindowingMode();
        void updateNavigationBarColor(int p0);
        void updateStatusBarColor(int p0);
        void updateSystemBarsAppearance(int p0);
    }
    // ---- end of generated nested classes
}

// Overlay of core/framework/src/megler/ViewRoot.java (tools/build-framework.sh).
// It differs in three calls of megler.Native.frameMark in doFrame, which tell the Java driver where a frame's measure and
// layout begin, where its draw traversal begins, and where it ends with how much of the screen it drew (sRedrawn, a field
// drawAll sets).
//
// And in what a frame draws. Each window keeps the rectangle its views asked to have drawn again (mDirty: View.meglerDirty,
// in the overlay's View, passes each invalidation up as a rectangle, clipped as it goes), and drawAll draws only the union
// of those: the screen's canvas clipped to it and cleared there, every window drawn through that clip (View.drawFromParent
// skips children wholly outside it), and the rectangle told to the shell with the picture (Native.presentRect). A frame in
// which nothing visible changed draws nothing and presents nothing. The whole screen is drawn as before when a window was
// added, removed, moved or resized, when a window asked without a rectangle (ViewRoot.invalidate, invalidateFromAnyThread),
// and at the first frame. The original drew the whole screen in every frame: Android's software rendering draws the dirty
// region only (ViewRootImpl.mDirty), and so a blinking cursor cost a whole screen here. For the tests (Native.checkPartial),
// checkPart draws each partial frame again whole into a second bitmap and says what differs outside the part.
// Since package 663 the rectangles the views asked for are joined by what the frame walk finds the nodes changed
// (megler.Gfx.damage, after the windows are recorded and the nodes have the frame's properties): a view invalidated whole
// leaves that to the walk (View.meglerDefer), as Android's renderer finds its damage node by node, and the render thread
// clips the frame to the part, clears it there, and leaves out the nodes that draw nowhere in it. The flag no-node-damage
// draws the views' rectangles alone, as before.
//
// And in the frame the window's insets give (computeInsets; WindowInsets.getFrame, overlaid): the screen's size for an
// activity's window, a dialog's or popup's own size once laid out.
//
// And in the size the screen's canvas says (ScreenCanvas): the window's while its views draw, and each view's own while it
// draws (View.drawFromParent, overlaid), as Android's canvas of a view is a display list of the view's size; the original's
// canvas said the screen's everywhere.
//
// And in keyFocus(), which the original does not have: the focused view of the window keys go to, which the overlay's
// megler.InputMethods names in the log when typed text arrives.
//
// And it no longer tells android.webkit.WebView that windows came and went (meglerWindowsChanged, which the original's
// WebView over WKWebView used to place its host's view): a WebView is Android's here, Chromium, drawn as a view.
//
// And in what the keyboard does to a window, which is now Android's: the window's softInputMode decides (adjustMode).
//  - adjustResize: an activity's window gets the keyboard in its insets, so the decor keeps the content above it, as before;
//    a dialog is measured to fit the screen above the keyboard and placed in that by its gravity (centred, usually), and
//    its views get no keyboard inset, since none of it is under the keyboard.
//  - adjustPan: the window keeps its size and place and is moved up (mPan) only as far as brings the focused view's bottom
//    edge above the keyboard, and no further than its top edge to the top of the screen.
//  - adjustUnspecified: resize when the window has a scroll container (ScrollView, a list, a view set as one), pan when not.
//  - adjustNothing: nothing.
// The original laid every dialog out against the whole screen and placed it by gravity in the part above the keyboard, so
// a dialog taller than that part went off the top: on the phone Apktool M's search dialog had its field above the screen's
// top edge while the user typed into it. And it gave a dialog the part of it the keyboard covered as an inset, which a view
// that fits system windows turned into padding, making the dialog taller still. An activity was always resized.
// And the keyboard's coming and going runs as an inset animation of Type.ime() through the views' callbacks
// (setImeHeight, ImeAnimation; View.setWindowInsetsAnimationCallback), as Android 11's InsetsController runs it: React
// Native's keyboard controller moves what is above the keyboard only as such an animation tells it.
//
// And in the screen's changes (screenChanged: the shell resized or turned the app's surface, megler.Screen): every window is laid
// out again at the new size with its insets worked out again, its views hear the new configuration
// (View.dispatchConfigurationChanged, as ViewRootImpl.performConfigurationChange does it) when there is one, and the whole
// screen is drawn again, into a bitmap of the new size. And an activity's own window that is added while another activity
// is above it in the stack -- one made again for a configuration change under a translucent one -- goes under that one's
// windows, as Android keeps an activity's windows in their task's order (add).
//
// And in the phone's bars (updateBars, at every frame): which of them the top activity window wants hidden -- its
// FLAG_FULLSCREEN, its views' system UI visibility, what its WindowInsetsController hid -- is told to the shell
// (Native.systemBars), which hides the phone's status and navigation bars accordingly and says the insets that follow; the
// controller's hide and show of the bars are kept by the decor (megler.DecorView, overlaid). The original's controller did
// the keyboard alone, and the shell kept every app in full screen whatever it asked.
//
// And in which window a touch outside a window goes to (dispatchTouch): a window with FLAG_NOT_FOCUSABLE takes only the
// touches inside it, as on Android, where a window is modal only with neither FLAG_NOT_TOUCH_MODAL nor FLAG_NOT_FOCUSABLE.
// The original looked at FLAG_NOT_TOUCH_MODAL alone, and a popup of Compose that takes no focus (PopupProperties(focusable =
// false): the flag FLAG_NOT_FOCUSABLE and no other) took every touch on the screen: Reddit, with a 2x2 popup over its feed,
// answered nothing once the first post had loaded.
//
// And in WindowManager.updateViewLayout called from the window's own layout with the parameters the window has
// (setLayoutParams): it asks for no other layout. See the note there.
//
// And in the shadows: the light they are thrown by is said to the core (light), the frame's canvas has them, and a window that
// stands higher -- a dialog, a popup -- has its own, for which it may draw outside its bounds (surfaceInset, drawWindows).
//
// And in the focus and the touch mode, as Android 14's ViewRootImpl has them (the section "the focus and the touch mode"):
//  - every window is in the touch mode from a finger's or a mouse's touch on, and out of it from a key's that moves the focus or
//    types; only what is focusable in touch mode keeps the focus in it, and the views' listeners hear of the change (Compose
//    goes by it);
//  - a window of an app for Android 8.1 or earlier, or one that opens out of the touch mode, gives its first view that can have
//    it the focus as it is first laid out, and to a view that comes to be able to have it while nothing has;
//  - a key no view took is offered to the listeners for such keys, with Ctrl, Alt or Meta held as a shortcut, and then moves the
//    focus: the arrows, Tab and Shift+Tab, Ctrl+Tab from group to group; the first one, in the touch mode, shows where it is;
//  - and the input method is told of the focus once a change of it has ended, with what became of it.
// The original did none of it: no key moved the focus in an app (Tab and the arrows of a computer's or a Bluetooth keyboard, a
// controller's directions), and what had the focus as a window opened depended on the app's asking for it alone.
//
// Why. Where a frame's time goes -- in Java and in which part of the frame, in the shell's drawing, in handing the picture
// over -- is measured from the core's side (core/src/drivers/mg_java.c, "the frame meter", a line in the log every five
// seconds while the app draws), and only the frame itself knows where its phases begin. Nothing else changes: the calls
// are native and take no time to speak of. Everything else is the original's, unchanged.
package megler;

import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.view.animation.Transformation;
import java.util.ArrayList;

/**
 * A window's root, as ViewRootImpl: it lays out its view tree to the window's size, and with the other windows draws it into the
 * screen's one bitmap, which the render thread puts over the app's GL (megler.Gfx.present). Touches go to the topmost window that takes
 * them, keys to the topmost focusable one. Everything here runs on the main thread.
 */
public final class ViewRoot implements ViewParent {
    private static final ArrayList<ViewRoot> sRoots = new ArrayList<>();
    private static Bitmap sScreen;
    private static Canvas sCanvas;
    private static boolean sScheduled, sPresentedAny;
    private static Handler sMain;
    private static int sNextViewId = 0x00100000;
    private static int[] sInsets = { 0, 0, 0, 0 };     /* left, top, right, bottom: the notch / status bar and home indicator areas */
    private static int sImeBottom;
    private static ViewRoot sTouchTarget;
    private static ViewRoot sHovered;

    final View mView;
    WindowManager.LayoutParams mLp;
    private int mX, mY, mW, mH;
    /* Where the layout put the window, and how far the keyboard pans it up from there (adjustPan): mY is the one less the other. */
    private int mLaidY, mPan;
    /* What the keyboard does to the window (adjustMode), as found when its insets were last worked out. */
    private int mAdjust = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
    private boolean mDumpTimer;
    private boolean mLayoutRequested = true, mFirst = true, mRemoved, mHasFocus = true, mInLayout, mInsetsDirty = true;
    /* Whether its views have been told that it has the focus: that waits for its first layout. */
    private boolean mFocusSaid;
    /* Opened by going on, not by coming back (SOFT_INPUT_IS_FORWARD_NAVIGATION): the keyboard may come with it. And asked for by its insets
       controller before it had the focus. */
    private boolean mForward, mImeAwaited;
    /* Whether the app's windows are in front of the phone's others (hostFocused). */
    private static boolean sHostFocus = true;
    /* A window of an activity that is stopped, its own or a dialog's or a popup's: hidden, as Android's window manager hides
       the windows of a token that is not visible (ownerStopped). */
    private boolean mOwnerStopped;
    /* Hidden the same way, for as long as a window is shown that has what lies over everything go away (overlays). */
    private boolean mOverlayAway;
    /* Whether something in it takes away what is under it rather than lie over it (Canvas.sMeglerReplaced): drawn in a layer of its own then, where another window is under it. */
    private boolean mReplaces;
    private void replaces(boolean over) {
        mReplaces = true;
        if (over) android.util.Log.i("MeglerViews", windowName() + " takes away what is under it: drawn in a layer of its own, as on its own surface");
    }
    /** What of this window is to be drawn again, in its own coordinates; or all of it. */
    private final Rect mDirty = new Rect();
    private boolean mDirtyAll = true;
    /** The whole screen is to be drawn at the next frame: a window came, went, moved or changed its size. */
    private static boolean sFullRedraw = true, sDrawingPart;
    /* Why the next frame draws the whole screen (fullRedraw): what the log's MeglerViews line names. */
    private static String sFullWhy;
    private static void fullRedraw(String why) { sFullRedraw = true; if (sFullWhy == null) sFullWhy = why; }
    private static int sMovesSaid;
    private String windowName() { return mView.getClass().getName() + (mLp.type >= 1000 ? " (window type " + mLp.type + ")" : ""); }
    private static final Rect sPart = new Rect(), sScratch = new Rect();
    private View mFocused;
    private final ViewTreeObserver mObserver = new ViewTreeObserver();
    private final android.os.IBinder mToken = new android.os.Binder();
    private WindowInsets mWindowInsets;
    private int mSystemUi;
    private final KeyEvent.DispatcherState mKeyState = new KeyEvent.DispatcherState();
    private WindowInsetsController mInsetsController;

    private ViewRoot(View v, WindowManager.LayoutParams lp) { mView = v; mLp = new WindowManager.LayoutParams(); mLp.copyFrom(lp); }

    public static Handler mainHandler() { if (sMain == null) sMain = new Handler(Looper.getMainLooper()); return sMain; }
    public static synchronized int nextViewId() { return sNextViewId++; }
    public static ViewRoot of(View v) { for (ViewRoot r : sRoots) if (r.mView == v) return r; return null; }
    /*
     * Windows being removed, their views told they are detached: as ViewRootImpl.doDie, which marks its root removed and only
     * then dispatches the detach, the window still in WindowManagerGlobal's list, a view that removes its own window again
     * from onViewDetachedFromWindow is let be (WindowManagerImpl.removeView). Here the window had left the list, and the second
     * removeView threw "not attached to window manager": Reddit's popup did that, and its main thread ended.
     */
    private static final ArrayList<View> sRemoving = new ArrayList<>();
    public static boolean removing(View v) { return sRemoving.contains(v); }
    public static ArrayList<ViewRoot> roots() { return sRoots; }
    public View getView() { return mView; }
    /** Whether it is hidden with its activity, which another covers (ownerStopped): attached, and not seen. */
    public boolean hidden() { return mOwnerStopped; }

    /** A new window on top of the others. */
    public static ViewRoot add(View v, WindowManager.LayoutParams lp) {
        ViewRoot r = new ViewRoot(v, lp);
        // An activity's own window goes under the windows it already opened (a dialog shown from onCreate is added before the
        // activity's window, which comes after onResume): on Android a dialog stays above the activity it belongs to.
        // So does one under an activity above it in the stack (megler.AppRunner): one made again for a configuration change while
        // a translucent activity was on top of it.
        int at = sRoots.size();
        android.app.Activity owner = lp != null && lp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION ? activityOf(v.getContext()) : null;
        if (owner != null) for (int i = 0; i < sRoots.size(); i++) {
            android.app.Activity o = activityOf(sRoots.get(i).mView.getContext());
            if (o == owner || (o != null && AppRunner.isAbove(o, owner))) { at = i; break; }
        }
        final int layer = r.layer();
        for (int i = 0; i < at; i++) if (sRoots.get(i).layer() > layer) { at = i; break; }
        boolean under = at < sRoots.size();
        // A dialog of an activity that is stopped comes up hidden, and shows when the activity is on the screen again.
        android.app.Activity of = r.ofToken() ? activityOf(v.getContext()) : null;
        if (of != null && of.meglerWindowsHidden()) { r.mOwnerStopped = true; r.mHasFocus = false; }
        if (!sHostFocus || !r.focusable()) r.mHasFocus = false;
        r.mForward = owner != null ? !owner.meglerMadeAgain() : (r.mLp.softInputMode & WindowManager.LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION) != 0;
        sRoots.add(at, r);
        android.view.WindowManagerGlobal.meglerAdded(v, r.impl(), r.mLp);
        if (under) for (int i = at + 1; i < sRoots.size(); i++) if (sRoots.get(i).focusable() && !sRoots.get(i).mOwnerStopped) { r.mHasFocus = false; break; }
        if (v.getLayoutParams() == null) v.setLayoutParams(r.mLp);
        r.mOwnDirection = v.getRawLayoutDirection() != View.LAYOUT_DIRECTION_INHERIT;
        r.direct(v.getResources().getConfiguration());
        fullRedraw("a window added: " + r.windowName());
        /*
         * A sub-window (a PopupWindow's, a drop-down's, a panel's: types 1000 to 1999) hears it is attached at its first
         * frame (performLayout), as ViewRootImpl dispatches it in its first traversal, after addView has returned: the app
         * that showed it gives its root what its views need first -- OneDrive gives its drop-down's root the
         * ViewTreeLifecycleOwner a ComposeView looks for there as it is attached, after showAsDropDown, and ended at every
         * start of its gallery while the popup was attached within the call ("ViewTreeLifecycleOwner not found from
         * android.widget.PopupWindow$PopupDecor"). The other windows are attached here, as before.
         */
        layoutComes();      // (before its views are attached: what waited for that is run once they are laid out)
        if (r.mLp != null && r.mLp.type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW && r.mLp.type <= WindowManager.LayoutParams.LAST_SUB_WINDOW)
            r.mAttachPending = true;
        else
            r.attach();
        /*
         * The window that loses the focus to it is told so -- from a copy of the list: what it does then may add or remove a
         * window (what DAVA's DavaActivity does in onWindowFocusChanged changes the windows), and a walk of the list itself
         * ended in a ConcurrentModificationException out of Dialog.show (World of Tanks Blitz's consent banner, OneTrust's).
         */
        if (r.mHasFocus) for (ViewRoot o : new ArrayList<>(sRoots)) if (o != r && o.mHasFocus && r.focusable()) { o.mHasFocus = false; o.tellFocus(); }
        overlays();
        scheduleFrame();
        return r;
    }
    /*
     * Which windows lie over which whatever came first, by their types, as Android has it (WindowManagerPolicy.getWindowLayerFromTypeLw): an app's pages with their dialogs and what hangs on those, and over them what an app
     * puts over everything -- a call's window, a toast, an alert, a floating menu (megler.SpecialAccess). A page opened under such a window covered it, and so did a dialog. One that hangs on another is in that one's layer.
     */
    private int layer() {
        final int type = mLp.type;
        if (type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW && type <= WindowManager.LayoutParams.LAST_SUB_WINDOW && mLp.token != null)
            for (ViewRoot r : sRoots) if (r != this && r.mLp.type >= WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW && r.mView.getWindowToken() == mLp.token) return r.layer();
        switch (type) {
            case WindowManager.LayoutParams.TYPE_PHONE: return 3;
            case WindowManager.LayoutParams.TYPE_TOAST: return 7;
            case WindowManager.LayoutParams.TYPE_PRIORITY_PHONE: return 8;
            case WindowManager.LayoutParams.TYPE_SYSTEM_ALERT: case WindowManager.LayoutParams.TYPE_SYSTEM_ERROR: return 9;
            case WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY: return 10;
            case WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY: return 11;
            default: return 2;
        }
    }
    /* A window whose views were not told to go one way goes the way of the language: from the right to the left in Arabic, Hebrew, Persian, Urdu (where the app's manifest has supportsRtl). */
    private boolean mOwnDirection;
    private void direct(android.content.res.Configuration c) { if (!mOwnDirection && mView.getRawLayoutDirection() != c.getLayoutDirection()) mView.setLayoutDirection(c.getLayoutDirection()); }
    private WindowInsets computeInsets() {
        mAdjust = adjustMode();
        return insetsWithIme(sImeBottom);
    }
    /* The window's insets with a keyboard of `ime` pixels (the one there, or one on its way: ImeAnimation's progress). */
    private WindowInsets insetsWithIme(int ime) {
        boolean full = mLp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION || mLp.type == WindowManager.LayoutParams.TYPE_APPLICATION;
        boolean resize = mAdjust == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE, apart = false;
        /* A dialog lies above the keyboard when it is resized and is moved, not shrunk, when it is panned: no part of it is an inset. */
        WindowInsets i;
        final Rect at = new Rect();
        if (floatingAppWindow()) i = WindowInsets.meglerOf(0, 0, 0, 0, 0, null);
        else if (full) {
            /* (All of the keyboard whatever is done for it, as since Android 11; but no part of the system's insets where the window is not made smaller: WindowInsets.)
               What the window lies under: one between the bars is told of none (frameOf). */
            final int sw = screenW(), sh = screenH();
            frameOf(at, sw, sh, resize ? ime : 0);
            i = WindowInsets.meglerOf(Math.max(0, sInsets[0] - at.left), Math.max(0, sInsets[1] - at.top), Math.max(0, sInsets[2] - (sw - at.right)), Math.max(0, sInsets[3] - (sh - at.bottom)),
                                      Math.max(0, ime - (sh - at.bottom)), at.top > 0 ? null : cutout());
            apart = !resize;
        }
        else i = WindowInsets.meglerOf(0, 0, 0, 0, Math.max(0, ime - (screenH() - mY - mH)), null);
        /* The keyboard is there for every window alike, and as soon as it is asked for: the phone brings it a moment later, and on one that types by its own keys nothing comes that has a height. An app that
           puts it away where it is not there (Facebook's sign-in) would do so in between. */
        i.meglerIme(ime > 0 || InputMethods.shown(), apart);
        i.meglerBarsVisible(hiddenBars());
        /* The frame they are relative to (WindowInsets.getFrame): the screen for an activity's window, which fills it; another
           window's own size once it has been laid out, the screen's before. */
        return full && !at.isEmpty() ? i.meglerFrame(at.width(), at.height()) : full || mW <= 0 || mH <= 0 ? i.meglerFrame(screenW(), screenH()) : i.meglerFrame(mW, mH);
    }

    private int mFitsWas;
    /** A window of the app's besides an activity's own: a dialog's, or one the app puts there itself. */
    private boolean dialogs() { return mLp.type > WindowManager.LayoutParams.TYPE_BASE_APPLICATION && mLp.type <= WindowManager.LayoutParams.LAST_APPLICATION_WINDOW; }
    /*
     * Which of the system's bars such a window stays clear of: 1 the status bar, 2 the navigation bar -- what it says itself (LayoutParams.setFitInsetsTypes; the window of a theme that does not float
     * says none), or by its flags and its views' system UI flags (ViewRootImpl.adjustLayoutParamsForCompatibility).
     */
    private int fits() {
        if ((mLp.flags & WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS) != 0) return 0;
        int types = mLp.getFitInsetsTypes();
        if ((mLp.privateFlags & WindowManager.LayoutParams.MEGLER_FITS_SAID) == 0) {
            final int ui = mSystemUi | mLp.systemUiVisibility;
            if ((ui & View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN) != 0 || (mLp.flags & (WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)) != 0)
                types &= ~WindowInsets.Type.statusBars();
            if ((ui & View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) != 0 || (mLp.flags & WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION) != 0) types &= ~WindowInsets.Type.systemBars();
        }
        return ((types & WindowInsets.Type.statusBars()) != 0 ? 1 : 0) | ((types & WindowInsets.Type.navigationBars()) != 0 ? 2 : 0);
    }
    /*
     * The space a window is given on a screen of sw x sh, the keyboard taking `ime` of it (WindowLayout.computeFrames' parent frame): an activity's all of it, a dialog that fills it what lies between
     * the bars it stays clear of, every other one what lies between both. (A dialog that filled the screen was as high as the screen and began below the status bar: Telegram's menu of attachments lay
     * with its lower end behind the phone's buttons.)
     */
    private void frameOf(Rect out, int sw, int sh, int ime) { between(out, sw, sh, ime, mLp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION ? 0 : !dialogs() ? 3
        : mLp.width == ViewGroup.LayoutParams.MATCH_PARENT && mLp.height == ViewGroup.LayoutParams.MATCH_PARENT ? fits() : (mLp.flags & WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS) != 0 ? 0 : 3); }
    private static void between(Rect out, int sw, int sh, int ime, int bars) {
        final boolean nav = (bars & 2) != 0;
        out.set(nav ? sInsets[0] : 0, (bars & 1) != 0 ? sInsets[1] : 0, nav ? sw - sInsets[2] : sw, nav ? sh - Math.max(sInsets[3], ime) : sh);
    }

    /** An application's window that does not fill the screen: a dialog (Android lays these out in the space the keyboard leaves). */
    private boolean floatingAppWindow() {
        return mLp.type > WindowManager.LayoutParams.TYPE_BASE_APPLICATION && mLp.type <= WindowManager.LayoutParams.LAST_APPLICATION_WINDOW
               && (mLp.width != ViewGroup.LayoutParams.MATCH_PARENT || mLp.height != ViewGroup.LayoutParams.MATCH_PARENT);
    }

    /**
     * What the keyboard does to this window, as Android's window manager decides it: the adjustment its softInputMode names,
     * and for one that names none, resize when a view of the window is a scroll container and pan when none is.
     */
    private int adjustMode() {
        int m = mLp.softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST;
        if (m == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED)
            m = mFocused instanceof android.webkit.WebView || hasScrollContainer(mView)
                    ? WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    : WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
        return m;
    }

    /* On Android a view with vertical scrollbars (ScrollView's and the lists' styles have them) or set so is a scroll container. */
    private static boolean hasScrollContainer(View v) {
        if (v.isScrollContainer() || v instanceof android.widget.ScrollView || v instanceof android.widget.AbsListView) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (hasScrollContainer(g.getChildAt(i))) return true;
        }
        return false;
    }

    /**
     * adjustPan: how far the window is moved up so that the focused view is above the keyboard -- as far as brings its bottom
     * edge to the keyboard's top, no further than brings its top edge to the screen's top -- or 0; and in a field that is higher
     * than what is left of the screen, as far as its cursor asks (View.getFocusedRect). Asked at every frame, since the focus
     * can move without a layout.
     */
    private void updatePan() {
        int pan = 0;
        if (sImeBottom > 0 && mAdjust == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN && mHasFocus && mFocused != null && mFocused.isShown()) {
            int[] at = new int[2];
            mFocused.getLocationInWindow(at);
            int top = mLaidY + at[1], bottom = top + mFocused.getHeight(), visible = screenH() - sImeBottom;
            if (bottom > visible) {
                pan = Math.max(0, Math.min(bottom - visible, top));
                Rect r = new Rect();
                mFocused.getFocusedRect(r);
                r.offset(-mFocused.getScrollX(), top - mFocused.getScrollY());
                if (r.bottom - pan > visible) pan = r.bottom - visible;
                if (r.top - pan < 0) pan = Math.max(0, r.top);
            }
        }
        if (pan != mPan) {
            mPan = pan;
            mY = mLaidY - mPan;
            fullRedraw("a window panned for the keyboard: " + windowName());
        }
    }
    /* A sub-window added and not attached yet: it is at its first frame (add). */
    private boolean mAttachPending;
    private void attach() {
        mAttachPending = false;
        // as ViewRootImpl: the window's insets are known by the time its views hear they are attached (getRootWindowInsets)
        if (mWindowInsets == null) mWindowInsets = computeInsets();
        mView.meglerAttach(this);
        mObserver.meglerAttached(true);
    }
    public void remove() {
        if (mRemoved) return;
        if (sHovered == this) hoverGone(this);
        cancelTouch(this);
        if (mRemoved) return;                   /* (the app removed it as it heard of the cancel) */
        final Leaving going = mAttachPending ? null : leaving();
        mRemoved = true;
        fullRedraw("a window removed: " + windowName());
        boolean hadFocus = mHasFocus;
        sRoots.remove(this);
        android.view.WindowManagerGlobal.meglerRemoved(mView);
        PhoneSettings.windowsChanged();
        if (sTouchTarget == this) sTouchTarget = null;
        Drag.gone(this);
        // (one removed before its first frame was never attached, and is not detached)
        if (!mAttachPending) {
            sRemoving.add(mView);
            final ArrayList<View> kept = View.sMeglerKept;
            View.sMeglerKept = going != null ? going.views : null;
            try {
                mView.meglerDetach();
                mObserver.meglerAttached(false);
            } finally {
                View.sMeglerKept = kept;
                sRemoving.remove(mView);
            }
            if (going != null) sLeaving.add(going);
        }
        mAttachPending = false;
        InputMethods.windowGone(this);
        if (hadFocus) refocus();
        overlays();
        scheduleFrame();
    }
    /*
     * WindowManager.updateViewLayout. The whole screen is drawn again only for what changes how the window looks apart from
     * where it is and its size, which the next layout compares (performLayout): Yandex Maps updated a window's parameters in
     * nearly every frame, each a whole screen drawn again (package 530).
     */
    private static boolean same(WindowManager.LayoutParams a, WindowManager.LayoutParams b) {
        return a.width == b.width && a.height == b.height && a.x == b.x && a.y == b.y && a.type == b.type && a.flags == b.flags && a.privateFlags == b.privateFlags
            && a.softInputMode == b.softInputMode && a.gravity == b.gravity && a.format == b.format && a.windowAnimations == b.windowAnimations
            && a.alpha == b.alpha && a.dimAmount == b.dimAmount && a.screenBrightness == b.screenBrightness
            && a.layoutInDisplayCutoutMode == b.layoutInDisplayCutoutMode && a.screenOrientation == b.screenOrientation
            && a.systemUiVisibility == b.systemUiVisibility && a.horizontalMargin == b.horizontalMargin && a.verticalMargin == b.verticalMargin
            && a.token == b.token && String.valueOf(a.getTitle()).equals(String.valueOf(b.getTitle()));
    }
    public void setLayoutParams(WindowManager.LayoutParams lp) {
        /* The parameters the window has, given again from its own layout: nothing to do. Android asks the view for a layout
           here too, but a view asked during its own layout is not laid out again for that (the request ends with the layout
           it was made in), while here such a request stays for the next frame (View.requestLayout) -- and a window whose root
           view gives the window manager its parameters in every onLayout, as a popup of Compose does (PopupLayout), was laid
           out again in every frame, which gave them again: frames without end and none of them drawn (Reddit). */
        if ((mInLayout || mMeasures) && same(mLp, lp)) return;
        if (mWatchAsks) asked("its window's parameters given" + (same(mLp, lp) ? " as they were" : ""));
        boolean looks = lp.type != mLp.type || lp.flags != mLp.flags || lp.format != mLp.format || lp.alpha != mLp.alpha || lp.dimAmount != mLp.dimAmount;
        if (((lp.flags ^ mLp.flags) & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0) PhoneSettings.windowsChanged();
        /* (One that is shown not to be focused and made focusable then has the focus, as full-screen games open their dialogs.) */
        boolean could = focusable();
        final int hides = mLp.privateFlags & HIDES_OVERLAYS;
        mLp.copyFrom(lp);
        if (could != focusable()) refocus();
        if (hides != (mLp.privateFlags & HIDES_OVERLAYS)) overlays();
        mView.setLayoutParams(mLp);
        mLayoutRequested = true;
        if (looks) fullRedraw("a window's parameters changed: " + windowName());
        scheduleFrame();
        layoutComes();
    }

    /*
     * An activity's windows -- its own, its dialogs and its popups -- hidden while it is stopped and shown again when it is on
     * the screen (Activity.meglerStop, makeVisible), as Android hides a token's windows: they are not laid out or drawn and
     * take no touches, keys or focus, and stay attached. (Its dialogs were drawn all the while to begin with: WhatsApp's
     * progress dialog of its phone number screen showed through the screens after it. Its own window was taken away.)
     */
    public static void ownerStopped(android.app.Activity a, boolean stopped) {
        final ArrayList<ViewRoot> its = new ArrayList<>();
        for (ViewRoot r : sRoots)
            if (!r.mRemoved && r.mOwnerStopped != stopped && (r.ofToken() || r.ownWindow()) && activityOf(r.mView.getContext()) == a) its.add(r);
        if (its.isEmpty()) return;
        if (!stopped) inPlace(a);
        for (ViewRoot r : its) r.hide(stopped);
        if (sTouchTarget != null && sTouchTarget.mOwnerStopped) sTouchTarget = null;
        if (sHovered != null && sHovered.mOwnerStopped) sHovered = null;
        PhoneSettings.windowsChanged();
        refocus();
        fullRedraw("an activity's windows hidden or shown again");
        scheduleFrame();
        overlays();
        if (!stopped) layoutComes();
    }
    /*
     * An app's windows over everything -- a floating button, a bubble, a menu -- while one is shown that does not want them over it (Window.setHideOverlayWindows, and Megler's own pages where
     * something is granted): not drawn and not touched until it has gone, and nobody is told, as Android has it (WindowState.setForceHideNonSystemOverlayWindowIfNeeded). A window over the switch
     * of a permission could cover what is being allowed. (Its toasts stay: the system's own say things on such a page.)
     */
    private static final int HIDES_OVERLAYS = 0x80000;     /* (WindowManager.LayoutParams.SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS) */
    private static void overlays() {
        boolean away = false, changed = false;
        for (ViewRoot r : sRoots) if (!r.mRemoved && !r.mOwnerStopped && (r.mLp.privateFlags & HIDES_OVERLAYS) != 0) away = true;
        for (ViewRoot r : new ArrayList<>(sRoots)) {
            final int layer = r.layer();
            if (r.mRemoved || r.mOverlayAway == away || layer <= 2 || layer == 7 || (away && r.mOwnerStopped)) continue;
            r.mOverlayAway = away;
            r.hide(away);
            changed = true;
        }
        if (!changed) return;
        if (sTouchTarget != null && sTouchTarget.mOwnerStopped) sTouchTarget = null;
        PhoneSettings.windowsChanged();
        refocus();
        fullRedraw("the windows over everything hidden or shown again");
        scheduleFrame();
        if (!away) layoutComes();
    }
    private void hide(boolean hidden) {
        if (hidden) {
            if (sHovered == this) hoverGone(this);
            cancelTouch(this);
        }
        mOwnerStopped = hidden;
        if (hidden) {
            if (mImeAnimation != null) mImeAnimation.end();
            InputMethods.windowGone(this);
        } else {
            mForward = false;                   /* (come back to, not gone on to: a field of it that has the focus opens no keyboard) */
            if (mConfigured != null) {
                final android.content.res.Configuration c = mConfigured;
                mConfigured = null;
                configured(c);
            }
            mInsetsDirty = true;
            mLayoutRequested = true;
            mDirtyAll = true;
            mPan = 0;
        }
        mView.meglerWindowShown(!hidden);
    }
    /* The windows of an activity that is shown again, over those of the ones below it in the stack and under those of the ones above: it may have been brought to the front. */
    private static void inPlace(android.app.Activity a) {
        final ArrayList<ViewRoot> its = new ArrayList<>();
        for (ViewRoot r : sRoots) if (activityOf(r.mView.getContext()) == a && r.mLp.type < WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW) its.add(r);
        final ArrayList<ViewRoot> others = new ArrayList<>(sRoots);
        others.removeAll(its);
        int at = others.size();
        for (int i = 0; i < others.size(); i++) {
            final android.app.Activity o = activityOf(others.get(i).mView.getContext());
            if (others.get(i).mLp.type >= WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW || o != null && AppRunner.isAbove(o, a)) { at = i; break; }
        }
        others.addAll(at, its);
        sRoots.clear();
        sRoots.addAll(others);
    }
    private boolean ownWindow() { return mLp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION; }

    /*
     * The windows of an activity that finished and has not stopped yet (AppRunner.finishNow), its own among them, hidden as
     * the one below comes back, as Android hides a finishing activity's windows then: not drawn, and given no touches, keys
     * or focus, and still attached until the activity stops.
     */
    public static void finishedHidden(android.app.Activity a) {
        boolean any = false;
        for (ViewRoot r : new ArrayList<>(sRoots)) {
            if (r.mRemoved || r.mOwnerStopped || r.mLp.type >= WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW || activityOf(r.mView.getContext()) != a) continue;
            r.hide(true);
            any = true;
        }
        if (!any) return;
        if (sTouchTarget != null && sTouchTarget.mOwnerStopped) sTouchTarget = null;
        if (sHovered != null && sHovered.mOwnerStopped) sHovered = null;
        refocus();
        fullRedraw("a finished activity's windows hidden");
        overlays();
        scheduleFrame();
    }

    /*
     * The windows an activity that has been destroyed still had besides its own, removed, as Android's
     * WindowManagerGlobal.closeAll removes them ("has leaked window"); how many. A dialog an activity left showing as it
     * finished stayed in the list of windows, drawn with whatever came after it: WhatsApp's progress dialog of its phone
     * number screen.
     */
    public static int closeAll(android.app.Activity a) {
        int n = 0;
        for (ViewRoot r : new ArrayList<>(sRoots)) {
            if (r.mRemoved || !r.ofToken() || activityOf(r.mView.getContext()) != a) continue;
            android.util.Log.w("Megler", "the activity " + a.getClass().getName() + " ended with a window of its still there (Android: it has leaked window "
                               + r.mView.getClass().getName() + "): removed");
            r.remove();
            n++;
        }
        return n;
    }

    /* One of an activity's windows besides its own: a dialog (an application window) or a panel or popup (a sub-window), which
       go with the activity's token on Android -- not a system window such as a toast, which outlives the activity. */
    private boolean ofToken() { return mLp.type > WindowManager.LayoutParams.TYPE_BASE_APPLICATION && mLp.type < WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW; }

    /* The window focus where Android's window manager puts it: the top window that can take it and is not hidden. */
    private static void refocus() {
        ViewRoot top = null;
        for (int i = sRoots.size() - 1; i >= 0 && top == null && sHostFocus; i--) {
            ViewRoot r = sRoots.get(i);
            if (!r.mRemoved && !r.mOwnerStopped && r.focusable()) top = r;
        }
        /* (A copy of the list, as in add: a window told of its focus may add or remove one.) */
        for (ViewRoot r : new ArrayList<>(sRoots)) {
            if (r == top) continue;
            r.mHasFocus = false;
            r.tellFocus();
        }
        if (top == null || top.mRemoved) return;
        top.mHasFocus = true;
        top.tellFocus();
    }
    /**
     * The app's windows in front of the phone's others, or behind them: another app's window has the focus then, and they hear of it, as on Android, once
     * the activity has paused or resumed. (They were not told: a game that rests while its window has no focus went on, and one that waits for it as it
     * comes back had none coming.)
     */
    static void hostFocused(boolean has) {
        if (sHostFocus == has) return;
        sHostFocus = has;
        refocus();
        if (!has) InputMethods.windowGone(null);
    }
    /*
     * What the window's focus is now, told to its views and listeners, once it has been laid out. What is typed goes to the view that has its own focus
     * from then on, or to the window, unless it leaves that to the one below (FLAG_ALT_FOCUSABLE_IM: a dialog that takes no text).
     */
    private void tellFocus() {
        boolean has = mHasFocus && !mRemoved;
        if (mFirst || has == mFocusSaid) return;
        mFocusSaid = has;
        boolean typed = has && (mLp.flags & WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM) == 0, another = false;
        mTypedTo = typed;
        if (typed) {
            View v = mView.findFocus();
            another = InputMethods.window(this, v != null ? v : mView);
        }
        mView.dispatchWindowFocusChanged(has);
        mObserver.meglerWindowFocus(has);
        if (typed && mFocusSaid && !mRemoved) keyboardAs(another);
    }
    private boolean mTypedTo;                   /* it has the focus, and what is typed goes to it */
    /*
     * The flag FLAG_ALT_FOCUSABLE_IM taken from a window that has the focus: from its next layout on what is typed goes to it, as if the focus had come just
     * then (Android's ImeFocusController.onTraversal). Telegram has digits of its own to type a number and a code with, and its window the flag meanwhile;
     * for the password after them it takes the flag away and asks for the keyboard, which did not come, nor at a touch of the field: nobody had been told.
     */
    private void typedTo() {
        boolean typed = mFocusSaid && !mRemoved && (mLp.flags & WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM) == 0;
        if (typed == mTypedTo) return;
        mTypedTo = typed;
        if (!typed) return;
        View v = mView.findFocus();
        keyboardAs(InputMethods.window(this, v != null ? v : mView));
    }
    /* The keyboard as the window wants it that is typed to from now on; `another` was before it. */
    private void keyboardAs(boolean another) {
        View v = mView.findFocus();
        boolean editor = v != null && v.onCheckIsTextEditor(), forward = mForward, asked = mImeAwaited;
        mForward = mImeAwaited = false;
        /* (It comes of its own only where the window makes room for it, or the screen is large.) */
        boolean room = adjustMode() == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                || mView.getResources().getConfiguration().isLayoutSizeAtLeast(android.content.res.Configuration.SCREENLAYOUT_SIZE_LARGE);
        InputMethods.windowWants(asked ? 1 : keyboardFor(mLp.softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE, editor, room, another, forward));
    }
    /*
     * Whether the keyboard comes (1), goes (-1) or stays as it is as a window gets the focus: Android's input method service, by the state its softInputMode
     * names -- whether a field of it has its focus, whether another window had the focus before, whether it was opened by going on.
     */
    private static int keyboardFor(int state, boolean editor, boolean room, boolean another, boolean forward) {
        if (!another && editor) return 0;
        boolean may = editor || Manifest.targetSdk < 28;
        switch (state) {
        case WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED:
            if (another && (!editor || !room)) return -1;
            if (editor && forward) return 1;
            break;
        case WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN: if (forward) return -1; break;
        case WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN: if (another) return -1; break;
        case WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE: if (forward && may) return 1; break;
        case WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE: if (another && may) return 1; break;
        }
        return editor ? 0 : -1;
    }
    public WindowManager.LayoutParams layoutParams() { return mLp; }
    private boolean focusable() { return (mLp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0; }

    // ---- what views ask of their root
    public ViewTreeObserver observer() { return mObserver; }
    public Handler handler() { return mainHandler(); }
    public android.os.IBinder token() { return mToken; }
    /*
     * The window's WindowId (View.getWindowId): one for the window, so that two views of it have equal ones, as Android's
     * equal by the window's token. Null was what every view had, and Spotify's main layout, comparing its now-playing view's
     * with its own (getWindowId().equals), ended the app at its start (package 551).
     */
    private android.view.WindowId mWindowId;
    public android.view.WindowId windowId() {
        if (mWindowId == null) mWindowId = new android.view.WindowId(mToken);
        return mWindowId;
    }
    public View focused() { return mFocused; }

    // ---- the focus and the touch mode
    /*
     * The focus is moving: a change of it begins (true) or has ended, one within another perhaps (a field gone, its focus sent
     * on). Who has it is looked at when the outermost has ended, and the input method is told then: on Android it hears when the
     * app's turn is over (ImeFocusController), of a field that lost the focus and has it back again nothing.
     */
    private int mFocusMoving;
    public void meglerFocusMoves(boolean begins) {
        if (begins) mFocusMoving++;
        else if (--mFocusMoving == 0) checkFocus();
    }
    private void checkFocus() {
        if (mFocusMoving != 0 || mRemoved || !mView.isAttachedToWindow()) return;
        View old = mFocused, now = mView.findFocus();
        if (old == now) return;
        mFocused = now;
        if (mFocusSaid) InputMethods.focusChanged(this, now);
    }
    /** A view detached from the window: it has no focus here any more, whatever it says itself. */
    public void meglerFocusGone(View v) {
        if (v == mFocused) mFocused = null;
        InputMethods.gone(v);
    }
    /* (True as a phone starts: config_defaultInTouchMode.) */
    private static boolean sTouchMode = true;
    public static boolean inTouchMode() { return sTouchMode; }
    /** The touch mode on or off, for every window; whether this window's focus moved for it. */
    public boolean ensureTouchMode(boolean in) {
        if (sTouchMode == in) return false;
        sTouchMode = in;
        boolean moved = false;
        for (ViewRoot r : new ArrayList<>(sRoots)) {
            if (r.mRemoved || r.mAttachPending) continue;
            r.mObserver.meglerTouchMode(in);
            boolean m = in ? r.enterTouchMode() : r.leaveTouchMode();
            if (r == this) moved = m;
        }
        return moved;
    }
    /** The same from outside of any window (android.app.Instrumentation). */
    public static void touchMode(boolean in) {
        for (ViewRoot r : new ArrayList<>(sRoots)) { r.ensureTouchMode(in); return; }
        sTouchMode = in;
    }
    /* What cannot have the focus in the touch mode gives it to the group round it that can and is asked after what is in it (a list), or up. */
    private boolean enterTouchMode() {
        View f = mView.findFocus();
        if (f == null || f.isFocusableInTouchMode()) return false;
        for (ViewParent p = f.getParent(); p instanceof ViewGroup; p = p.getParent()) {
            ViewGroup g = (ViewGroup) p;
            if (g.getDescendantFocusability() == ViewGroup.FOCUS_AFTER_DESCENDANTS && g.isFocusableInTouchMode()) return g.requestFocus();
            if (g.isRootNamespace()) break;
        }
        f.clearFocusInternal(null, true, false);
        return true;
    }
    private boolean leaveTouchMode() {
        View f = mView.findFocus();
        if (f != null && !(f instanceof ViewGroup && ((ViewGroup) f).getDescendantFocusability() == ViewGroup.FOCUS_AFTER_DESCENDANTS)) return false;
        return mView.restoreDefaultFocus();
    }
    /* Something in a window has the focus whenever something can: out of the touch mode, and in an app for Android 8.1 or earlier always. */
    private static boolean assignsFocus() { return !sTouchMode || Manifest.targetSdk < 28; }
    /* The window's first layout is done: the focus where nothing took it before; or on into a group that had it before its children had a size. */
    private void firstFocus() {
        View f = mView.findFocus();
        if (assignsFocus()) { if (!mView.hasFocus()) mView.restoreDefaultFocus(); }
        else if (f instanceof ViewGroup && ((ViewGroup) f).getDescendantFocusability() == ViewGroup.FOCUS_AFTER_DESCENDANTS) f.restoreDefaultFocus();
        checkFocus();
    }
    public boolean hasWindowFocus() { return mHasFocus; }
    /**
     * Whether this window's views are being laid out: that alone, as Android has it, and not while they are measured before it. A view asks so in onMeasure what to do with a wish for another layout: YouTube's watch page (21.51,
     * NextGenWatchLayout) hears there of its new places each time, and asks for its layout on the spot, which the layout that follows settles -- or, told that it is in a layout, by a task for after it: here the page was laid
     * out anew at every frame for as long as it was open, 60 times a second, a sixth to a third of a BlackBerry Passport's main thread while a video played (0.1.0.84).
     */
    public boolean isInLayout() { return mInLayout; }
    private boolean mMeasures;
    public int width() { return mW; }
    public int height() { return mH; }
    public int windowX() { return mX; }
    public int windowY() { return mY; }
    public KeyEvent.DispatcherState keyDispatcherState() { return mKeyState; }
    /* (a view's setKeepScreenOn: the screen's timeout looked at again, megler.PhoneSettings) */
    public void keepScreenOn(boolean on) { PhoneSettings.windowsChanged(); }
    /** Whether a window keeps the screen on: its FLAG_KEEP_SCREEN_ON, or a view of it shown with setKeepScreenOn, as Android's
     *  window manager finds it. */
    static boolean keepsScreenOn() {
        for (ViewRoot r : new java.util.ArrayList<>(sRoots)) {
            if (r.mRemoved || r.mOwnerStopped) continue;
            if ((r.mLp.flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0 || keepsOn(r.mView)) return true;
        }
        return false;
    }
    private static boolean keepsOn(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        if (v.getKeepScreenOn()) return true;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (keepsOn(g.getChildAt(i))) return true;
        }
        return false;
    }
    /** All of the window is to be drawn again. (A hidden one is, whole, once it is shown: no frame is made for it.) */
    public void invalidate() { mDirtyAll = true; if (mOwnerStopped) return; noteDirtier("the window", Float.MAX_VALUE); scheduleFrame(); }
    /** The whole window, for a view of it (one with an animation running: View.meglerDirty). */
    public void invalidate(View cause) { mDirtyAll = true; if (mOwnerStopped) return; noteDirtier(cause.getClass().getName(), Float.MAX_VALUE); scheduleFrame(); }
    /**
     * The window's own view invalidated whole (View.meglerDefer): what it draws itself is in no list but the frame's, and what of
     * that changed is found by the frame walk, against the last frame (Gfx.damage). Apps ask so for a change of any view in it.
     */
    public void meglerOwnAsked() { mOwnAsked = true; if (!mOwnerStopped) scheduleFrame(); }
    private boolean mOwnAsked;
    public void invalidateFromAnyThread() { if (Looper.myLooper() == Looper.getMainLooper()) invalidate(); else mainHandler().post(this::invalidate); }
    /** A rectangle of the window, in its own coordinates (View.meglerDirty), is to be drawn again; nothing, and false, when none of it is in the window. */
    public boolean meglerDirty(RectF box, View cause) {
        if (mOwnerStopped) return false;
        if (!mDirtyAll) {
            int l = Math.max(0, (int) Math.floor(box.left)), t = Math.max(0, (int) Math.floor(box.top));
            int r = Math.min(mW, (int) Math.ceil(box.right)), b = Math.min(mH, (int) Math.ceil(box.bottom));
            if (l >= r || t >= b) return false;
            mDirty.union(l, t, r, b);
            noteDirtier(cause, (float) (r - l) * (b - t));
        }
        scheduleFrame();
        return true;
    }
    /*
     * Which views have most of the screen drawn again: in each frame that draws half the screen or more, the view (by its
     * class) that asked for the largest rectangle, counted, and the three counted most said every ten seconds
     * (I/MeglerViews). Yandex Maps redrew the whole screen in every frame, and nothing said for which view.
     */
    private static String sDirtier;
    private static View sDirtierView;
    private static float sDirtierArea;
    private static final java.util.HashMap<String, int[]> sDirtiers = new java.util.HashMap<>();
    private static long sDirtiersSaid;
    private static void noteDirtier(View cause, float area) {
        if (cause != null && area > sDirtierArea) { sDirtierView = cause; sDirtier = null; sDirtierArea = area; }
    }
    private static void noteDirtier(String cause, float area) {
        if (area > sDirtierArea) { sDirtier = cause; sDirtierView = null; sDirtierArea = area; }
    }
    private static void countDirtier(int redrawn, int screen) {
        String who = sDirtierView != null ? sDirtierView.getClass().getName() : sDirtier;
        sDirtier = null;
        sDirtierView = null;
        sDirtierArea = 0;
        if (who != null && redrawn * 2L >= screen) {
            int[] n = sDirtiers.get(who);
            if (n == null) sDirtiers.put(who, n = new int[1]);
            n[0]++;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (now - sDirtiersSaid < 10000 || sDirtiers.isEmpty()) return;
        sDirtiersSaid = now;
        StringBuilder b = new StringBuilder("frames that drew half the screen or more, in 10 s, by the view that asked for the most:");
        for (int k = 0; k < 3 && !sDirtiers.isEmpty(); k++) {
            String best = null;
            int most = 0;
            for (java.util.Map.Entry<String, int[]> e : sDirtiers.entrySet()) if (e.getValue()[0] > most) { most = e.getValue()[0]; best = e.getKey(); }
            b.append(k == 0 ? " " : ", ").append(best).append(' ').append(most);
            sDirtiers.remove(best);
        }
        sDirtiers.clear();
        android.util.Log.i("MeglerViews", b.toString());
    }
    /** Whether the frame being drawn draws only part of the screen (View.drawFromParent then skips what lies outside it). */
    public static boolean meglerDrawingPart() { return sDrawingPart; }
    /*
     * (Not while the second pass is made, below: its requests, made again to reach this window, are that pass's own, as Android's
     * ViewRootImpl.requestLayout leaves them while it handles layout requested during layout. Taken, they laid the window out
     * once more at the next frame, and its global layout listeners were told again, after every second pass.)
     */
    public void requestLayout() {
        if (mHandlingLayoutInLayoutRequest) return;
        if (mWatchAsks) asked("a view's requestLayout, first asked by " + View.meglerRequestingLayout());
        mLayoutRequested = true;
        if (mOwnerStopped) return;      /* (laid out once it is shown, as Android lays no stopped activity's window out) */
        scheduleFrame();
        layoutComes();
    }
    /*
     * While a layout is asked for, the main thread's messages wait until it is done, as on Android, whose ViewRootImpl sets a barrier in the queue as it asks
     * for its traversal and takes it away as that comes. So what an app posts after it changed a view -- view.post(...), a Handler's post -- finds the
     * view laid out, its new size and its lines; and what it posted to a view before there was a window (View.post keeps that until the view is
     * attached) finds the first layout. To 0.1.0.989 such a task was run at once, before the layout: a width of 0, a list scrolled to a row it did not
     * have yet, an animation from the old height. Only for a layout, not for a drawing alone (Android's is for both): nobody can tell, and the
     * messages do not wait. Frames, touches and what an app has marked asynchronous pass it.
     */
    private static int sBarrier = -1;
    private static Boolean sNoBarrier;
    private static void layoutComes() {
        if (sBarrier >= 0 || sHostHidden || Looper.myLooper() != Looper.getMainLooper()) return;
        if (sNoBarrier == null) sNoBarrier = Native.flag("no-layout-barrier");
        if (!sNoBarrier) sBarrier = Looper.myLooper().getQueue().postSyncBarrier();
    }
    private static void layoutHere() {
        if (sBarrier < 0) return;
        final int was = sBarrier;
        sBarrier = -1;
        Looper.getMainLooper().getQueue().removeSyncBarrier(was);
    }
    /*
     * A window laid out at each of its last LAID_RUN frames, which nothing on the screen may show (ReVanced Extended's watch page
     * was laid out 57 times a second with nothing drawn): what asks for its next layout is said in the log, with the calls that
     * asked, three times a run of the app at most. YouTube's asks from a task that it posted during the layout before: so what is
     * posted by way of a view during one such layout is said as well (posted).
     */
    private static final int LAID_RUN = 300;
    private static int sRunsSaid;
    private int mLaidRun;
    private boolean mWatchAsks;
    public static boolean sWatchPosts;
    /** View.post, while a window that is laid out at each frame is laid out once more. */
    public static void posted(Runnable r) {
        sWatchPosts = false;
        android.util.Log.w("MeglerViews", "posted during the layout of such a window: " + r.getClass().getName(), new Throwable("what posted"));
    }
    private void asked(String what) {
        mWatchAsks = false;
        sRunsSaid++;
        android.util.Log.w("MeglerViews", "a window laid out at each of its last " + mLaidRun + " frames, " + windowName() + ": asked again by " + what,
                           new Throwable("what asked"));
    }
    /*
     * Views that asked for layout while this window was being laid out, as Android's ViewRootImpl keeps them
     * (requestLayoutDuringLayout, mLayoutRequesters): after the pass, those still asking, attached and not under a GONE view
     * have their requests and their parents' taken back and made again, and the window is measured and laid out a second
     * time; what asks during that second pass asks again at the next frame. Without it the request stopped at a parent
     * being laid out and was lost with that parent's own, and the view kept asking for good (View.requestLayout).
     */
    private final ArrayList<View> mLayoutRequesters = new ArrayList<>();
    private boolean mHandlingLayoutInLayoutRequest;
    private static int sSecondPassesSaid;
    /** View.requestLayout, while this window is laid out: the view noted; false where it is to wait for the next frame. */
    public boolean requestLayoutDuringLayout(View v) {
        if (v.getParent() == null) return true;
        if (!mLayoutRequesters.contains(v)) mLayoutRequesters.add(v);
        return !mHandlingLayoutInLayoutRequest;
    }
    private ArrayList<View> validLayoutRequesters(boolean second) {
        ArrayList<View> valid = new ArrayList<>();
        for (View v : mLayoutRequesters) {
            if (v == null || !v.isAttachedToWindow() || v.getParent() == null || (!second && !v.meglerLayoutForced())) continue;
            boolean gone = false;
            for (View p = v; p != null; p = p.getParent() instanceof View ? (View) p.getParent() : null)
                if (p.getVisibility() == View.GONE) { gone = true; break; }
            if (!gone) valid.add(v);
        }
        if (!second) for (View v : mLayoutRequesters) if (v != null) v.meglerUnforceLayoutUp();
        mLayoutRequesters.clear();
        return valid;
    }
    private void layoutRequestedDuringLayout(int ws, int hs, int w, int h) {
        if (mLayoutRequesters.isEmpty()) return;
        ArrayList<View> valid = validLayoutRequesters(false);
        if (valid.isEmpty()) return;
        mHandlingLayoutInLayoutRequest = true;
        mInLayout = false;
        for (View v : valid) {
            if (sSecondPassesSaid < 10) { sSecondPassesSaid++; android.util.Log.i("MeglerViews", "requestLayout() called by " + v + " during layout: running second layout pass"); }
            v.requestLayout();
        }
        mView.measure(ws, hs);
        mInLayout = true;
        mView.layout(0, 0, w, h);
        mHandlingLayoutInLayoutRequest = false;
        final ArrayList<View> again = validLayoutRequesters(true);
        if (!again.isEmpty()) {
            // (Asked again during the second pass: asked once more at the next frame, as Android posts them to its run queue.)
            Choreographer.getMainThreadInstance().postCallback(Choreographer.CALLBACK_ANIMATION, () -> { for (View v : again) v.requestLayout(); }, null);
        }
    }
    public void requestApplyInsets() {
        if (mWatchAsks) asked("its insets asked for (system UI flags " + Integer.toHexString(mSystemUi) + ")");
        mInsetsDirty = true;
        mLayoutRequested = true;
        if (mOwnerStopped) return;
        scheduleFrame();
        layoutComes();
    }
    public WindowInsets insets() { return mWindowInsets; }
    /** By Android's name, for those who ask a view for it (View.getViewRootImpl). */
    private android.view.ViewRootImpl mImpl;
    public android.view.ViewRootImpl impl() {
        if (mImpl == null) mImpl = android.view.ViewRootImpl.meglerOf(mView);
        return mImpl.meglerInsets(mWindowInsets);
    }
    public int systemUi() { return mSystemUi; }
    /*
     * A view's setSystemUiVisibility. The flags the window has already, given again, change nothing, as on Android, where only
     * a change reaches the window: here each call made the insets new and the window laid out again, and YouTube's watch page,
     * whose full-screen controller gives its flags again as the window's insets come (ReVanced Extended, 0.1.0.734), was laid
     * out at every frame for as long as it was open -- 57 layouts a second, none of them drawing anything, on a user's Lumia.
     */
    public void systemUiChanged() {
        final int v = mView.meglerSystemUiOfAll();
        if (v == mSystemUi) return;
        mSystemUi = v;
        requestApplyInsets();
    }
    /* The flags the views were told (View.onWindowSystemUiVisibilityChanged: AppCompat's window with its action bar over the page hides and shows the bar
       by them), before the layout they lead to; and what the listener was told is hidden of the phone's bars, on a message of its own, as on Android. */
    private int mSystemUiTold, mBarsTold;
    private boolean mSystemUiAsked;
    /** They may be others once what is under way is done: asked again before the next layout. */
    public void systemUiLater() { mSystemUiAsked = true; scheduleFrame(); }
    private void tellSystemUi() {
        if (mSystemUi == mSystemUiTold) return;
        mSystemUiTold = mSystemUi;
        mView.dispatchWindowSystemUiVisiblityChanged(mSystemUi);
    }
    private int hiddenBars() {
        final DecorView decor = mView instanceof DecorView ? (DecorView) mView : null;
        final Window w = decor != null ? decor.getWindowMegler() : null;
        final int hidden = decor != null ? decor.meglerHiddenBars() : 0;
        int bars = 0;
        if ((w != null && w.meglerFullscreen()) || (mSystemUi & View.SYSTEM_UI_FLAG_FULLSCREEN) != 0 || (hidden & WindowInsets.Type.statusBars()) != 0) bars |= 1;
        if ((mSystemUi & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0 || (hidden & WindowInsets.Type.navigationBars()) != 0) bars |= 2;
        return bars;
    }
    private void tellBars(int bars) {
        final int v = ((bars & 1) != 0 ? View.SYSTEM_UI_FLAG_FULLSCREEN : 0) | ((bars & 2) != 0 ? View.SYSTEM_UI_FLAG_HIDE_NAVIGATION : 0) | mSystemUi & View.SYSTEM_UI_FLAG_LOW_PROFILE;
        if (v == mBarsTold) return;
        mBarsTold = v;
        handler().post(() -> { if (!mRemoved) mView.dispatchSystemUiVisibilityChanged(v); });
    }
    public void visibleDisplayFrame(Rect r) { r.set(sInsets[0], sInsets[1], screenW() - sInsets[2], screenH() - Math.max(sInsets[3], sImeBottom)); }
    public WindowInsetsController insetsController() {
        if (mInsetsController == null) {
            final int a0 = mView instanceof DecorView ? ((DecorView) mView).meglerAppearance() : 0;
            final int b0 = mView instanceof DecorView ? ((DecorView) mView).meglerBehavior() : 0;
            mInsetsController = new WindowInsetsController() {
                int appearance = a0, behavior = b0;
                public void show(int types) {
                    if ((types & WindowInsets.Type.ime()) != 0) {
                        if (mFocusSaid) InputMethods.show(mFocused != null ? mFocused : mView);
                        else mImeAwaited = true;
                    }
                    if (mView instanceof DecorView) ((DecorView) mView).meglerHideBars(types, false);
                }
                public void hide(int types) {
                    if ((types & WindowInsets.Type.ime()) != 0) { mImeAwaited = false; InputMethods.hide(mToken, 0); }
                    if (mView instanceof DecorView) ((DecorView) mView).meglerHideBars(types, true);
                }
                public void setSystemBarsAppearance(int a, int mask) {
                    appearance = (appearance & ~mask) | (a & mask);
                    if (mView instanceof DecorView) ((DecorView) mView).meglerSetAppearance(a, mask);
                }
                public int getSystemBarsAppearance() { return appearance; }
                public void setSystemBarsBehavior(int b) {
                    behavior = b;
                    if (mView instanceof DecorView) ((DecorView) mView).meglerSetBehavior(b);
                }
                public int getSystemBarsBehavior() { return behavior; }
            };
        }
        return mInsetsController;
    }

    // ---- insets from the host
    /** The screen's insets in pixels (Megler's host tells them), and the keyboard's height. */
    public static void setInsets(int l, int t, int r, int b) {
        if (sInsets[0] == l && sInsets[1] == t && sInsets[2] == r && sInsets[3] == b) return;
        sInsets = new int[] { l, t, r, b };
        for (ViewRoot v : sRoots) v.requestApplyInsets();
    }
    public static void setImeHeight(int h) {
        if (h == sImeBottom) return;
        int from = sImeBottom;
        sImeBottom = h;
        for (ViewRoot v : new ArrayList<>(sRoots)) if (!v.mOwnerStopped) v.imeChanged(from, h);
    }
    /*
     * The keyboard's coming and going as an inset animation of WindowInsets.Type.ime(), through the views' callbacks
     * (View.setWindowInsetsAnimationCallback), as Android 11's InsetsController runs it for a window: onPrepare with the
     * insets as they were; the window's insets changed (onApplyWindowInsets, a layout); onStart, once those are the window's,
     * with the bounds -- none and the keyboard's height; onProgress at each frame of its 250 ms with the insets at that point;
     * onEnd. Nothing ran such an animation here, and React Native's keyboard controller (react-native-keyboard-controller,
     * which Discord's login and registration screens are built on) moves what is above the keyboard only as one tells it: its
     * fields and buttons stayed under the keyboard. A window with no such callback has its insets changed, as before. A new
     * change ends the one still running.
     */
    private static final long IME_ANIMATION_MS = 250;
    private static boolean sImeAnimationSaid;
    private ImeAnimation mImeAnimation;
    private void imeChanged(int from, int to) {
        if (mImeAnimation != null) mImeAnimation.end();
        if (!mRemoved && mView.hasWindowInsetsAnimationCallback()) {
            mImeAnimation = new ImeAnimation(from, to);
            mView.dispatchWindowInsetsAnimationPrepare(mImeAnimation.animation);
        }
        requestApplyInsets();
    }
    private final class ImeAnimation {
        final WindowInsetsAnimation animation = new WindowInsetsAnimation(WindowInsets.Type.ime(), new android.view.animation.DecelerateInterpolator(), IME_ANIMATION_MS);
        final java.util.List<WindowInsetsAnimation> running = java.util.Collections.singletonList(animation);
        final int from, to;
        boolean started, ended;
        long began;
        final Choreographer.FrameCallback step = t -> progress();
        ImeAnimation(int from, int to) { this.from = from; this.to = to; }
        /* (From the frame that gave the window its new insets, after its layout.) */
        void start() {
            if (started || ended) return;
            started = true;
            if (mRemoved) { end(); return; }
            if (!sImeAnimationSaid) {
                sImeAnimationSaid = true;
                android.util.Log.i("MeglerViews", "the keyboard " + (to > from ? "comes" : "goes") + " as an inset animation of " + IME_ANIMATION_MS
                                   + " ms to the views' callbacks (WindowInsetsAnimation), from " + windowName());
            }
            mView.dispatchWindowInsetsAnimationStart(animation, new WindowInsetsAnimation.Bounds(Insets.NONE, Insets.of(0, 0, 0, Math.max(from, to))));
            began = android.os.SystemClock.uptimeMillis();
            Choreographer.getMainThreadInstance().postFrameCallback(step);
        }
        void progress() {
            if (ended) return;
            if (mRemoved) { end(); return; }
            float f = Math.min(1f, (android.os.SystemClock.uptimeMillis() - began) / (float) IME_ANIMATION_MS);
            animation.setFraction(f);
            int ime = Math.round(from + (to - from) * animation.getInterpolatedFraction());
            mView.dispatchWindowInsetsAnimationProgress(insetsWithIme(ime), running);
            if (f < 1f) Choreographer.getMainThreadInstance().postFrameCallback(step);
            else end();
        }
        void end() {
            if (ended) return;
            ended = true;
            Choreographer.getMainThreadInstance().removeFrameCallback(step);
            if (mImeAnimation == this) mImeAnimation = null;
            if (started && !mRemoved) mView.dispatchWindowInsetsAnimationEnd(animation);
        }
    }
    /**
     * The screen was resized or turned (megler.Screen): every window is laid out again at the new size, its insets worked out
     * again and its panning for the keyboard forgotten, and the whole screen drawn again; the views of the windows that were
     * there before it (`before`: those of an activity made again for it are gone, its new ones made for it) are told of the
     * new configuration when there is one (`configChanged`).
     */
    private android.content.res.Configuration mConfigured;      /* a configuration its views have not heard of: it changed while the window was hidden */
    private void configured(android.content.res.Configuration c) {
        direct(c);
        try { mView.dispatchConfigurationChanged(new android.content.res.Configuration(c)); }
        catch (RuntimeException e) { android.util.Log.e("ViewRoot", "a view's onConfigurationChanged threw", e); throw e; }
    }
    public static void screenChanged(android.content.res.Configuration c, boolean configChanged, java.util.List<ViewRoot> before) {
        for (ViewRoot r : new ArrayList<>(sRoots)) {
            if (r.mRemoved) continue;
            if (configChanged && before.contains(r)) {
                /* (The views of a covered screen hear it as it comes back, after its activity, or never: it may be made again for it.) */
                if (r.mOwnerStopped) r.mConfigured = c;
                else r.configured(c);
            }
            r.mInsetsDirty = true;
            r.mLayoutRequested = true;
            r.mDirtyAll = true;
            r.mPan = 0;
        }
        fullRedraw("the screen was resized or turned");
        scheduleFrame();
        layoutComes();
    }
    public static int imeHeight() { return sImeBottom; }
    public static int[] screenInsetsMegler() { return sInsets; }
    public static WindowInsets screenInsets() { return WindowInsets.meglerOf(sInsets[0], sInsets[1], sInsets[2], sInsets[3], sImeBottom, cutout()); }
    /* The phone has no cutout: what covers the top of the screen is its status bar, an inset like any other. (The original's
       shell, iOS's, had a notch there, which reached an app as a cutout and outlived the decor's consuming the insets: an app
       that keeps its views off a cutout itself, as Instagram does, then kept off the status bar twice.) */
    public static DisplayCutout cutout() { return null; }
    static int screenW() { return Native.screenWidth(); }
    static int screenH() { return Native.screenHeight(); }

    // ---- the frame
    /* Frames asked for, counted, also those asked for while one is: AppRunner.back's way of telling that Back changed what the app shows. */
    private static int sFrameRequests;
    public static int frameRequests() { return sFrameRequests; }
    public static void scheduleFrame() {
        sFrameRequests++;
        sLater = false;
        if (sScheduled) return;
        sScheduled = true;
        sScheduledAt = System.nanoTime();
        watchFrames();
        Choreographer.getMainThreadInstance().postCallback(Choreographer.CALLBACK_TRAVERSAL, ViewRoot::doFrame, null);
    }
    /*
     * A frame for what changed where nobody sees it (View.meglerSeen), a quarter of a second on unless there is one before.
     * Android draws a view that its parents let nothing be seen of as any other, sixty times a second if it asks for it, and an
     * app may wait for what comes with that: a list out of sight scrolls itself on in computeScroll, an OnPreDrawListener is
     * called. Four frames a second bring all of it to its end, and cost a slow phone next to nothing.
     */
    private static boolean sLater;
    private static final Runnable sLaterFrame = () -> { if (sLater) scheduleFrame(); };
    public static void scheduleFrameLater() {
        if (sScheduled || sLater) return;
        sLater = true;
        mainHandler().removeCallbacks(sLaterFrame);
        mainHandler().postDelayed(sLaterFrame, 250);
    }
    /*
     * The frame watch: a frame asked for and not drawn 3 s later (the window not hidden) is said in the log, with what the main
     * thread's choreographer waits for and the windows' states, once a stall -- from the main thread itself when its looper
     * still runs (a probe posted to it), from the watch's thread when it does not answer in 2 s. YouTube's window froze for
     * good after a playback error on the HP Elite x3 (0.1.0.707-708), its main thread idle, taps and Back reaching it, and
     * no frame drawn; the log did not say where the frame went.
     */
    private static volatile long sScheduledAt;
    private static volatile boolean sStallSaid;
    private static int sStallsSaid;
    private static Thread sWatch;
    private static void watchFrames() {
        if (sWatch != null) return;
        sWatch = new Thread(() -> {
            for (;;) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                long at = sScheduledAt;
                if (at == 0 || sStallSaid || sHostHidden || System.nanoTime() - at < 3_000_000_000L || sStallsSaid >= 20) continue;
                sStallSaid = true;
                sStallsSaid++;
                final long asked = at;
                final java.util.concurrent.CountDownLatch answered = new java.util.concurrent.CountDownLatch(1);
                Handler h = sMain != null ? sMain : new Handler(Looper.getMainLooper());
                h.postAtFrontOfQueue(() -> { sayStall(asked, "the main thread answers"); answered.countDown(); });
                boolean ok = false;
                try { ok = answered.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { return; }
                // (And what waits for it on its queue -- the probe first: android.os.MessageQueue.meglerPending.)
                if (!ok) sayStall(asked, "the main thread does not answer in 2 s; its queue: " + Looper.getMainLooper().getQueue().meglerPending(8));
            }
        }, "megler-frame-watch");
        sWatch.setDaemon(true);
        sWatch.start();
    }
    private static void sayStall(long asked, String how) {
        StringBuilder b = new StringBuilder();
        b.append("a frame asked for ").append((System.nanoTime() - asked) / 1_000_000L).append(" ms ago is not drawn (").append(how)
         .append("); scheduled ").append(sScheduled).append(", the window hidden ").append(sHostHidden).append("; choreographer: ")
         .append(Choreographer.getMainThreadInstance().meglerState());
        try {
            // (From the watch's thread the list may change meanwhile: what could be read is said.)
            for (ViewRoot r : new ArrayList<>(sRoots)) b.append("; ").append(r.mRemoved ? "(removed) " : "").append(r.windowState());
        } catch (RuntimeException e) {
            b.append("; the windows not read: ").append(e);
        }
        android.util.Log.w("MeglerFrames", b.toString());
    }
    /* The host's window is hidden whole (AppRunner.hostPause: minimized, the screen off): nothing is laid out or drawn until
       it comes back, as Android neither lays out nor draws a stopped app's windows; the whole screen is drawn again then. */
    private static boolean sHostHidden;
    /** Whether the host's window is hidden whole: the app is in the background, or the screen is off. */
    static boolean hostIsHidden() { return sHostHidden; }
    public static void hostHidden(boolean hidden) {
        if (sHostHidden == hidden) return;
        sHostHidden = hidden;
        if (hidden) { layoutHere(); return; }
        Brightness.reload();
        fullRedraw("the app's window is on the screen again");
        scheduleFrame();
    }
    private static void doFrame() {
        sScheduled = false;
        sScheduledAt = 0;
        sStallSaid = false;
        /* (Whether a task waits for the layout: it is laid out for that also where the drawing is put off, below.) */
        final boolean awaited = sBarrier >= 0 && Looper.getMainLooper().getQueue().meglerHeldBack();
        layoutHere();
        if (sHostHidden) return;      /* (what asked for the frame waits: hostHidden asks for one as the window comes back) */
        /*
         * The render thread still drawing the frame before: this one put off to the next vsync, the main thread left to its
         * messages, not waiting in handOver. A spinner animating at the screen's rate, each frame 20 ms of the render thread's
         * in software, kept the main thread waiting there 60% of the time, and Google's sign-in page in Play Store had its
         * WebView's messages (loadUrl among them) handled 50 s after the page was opened, its 60 s run out before it loaded
         * (the BlackBerry Leap). Not two frames running: one put off is drawn at the next vsync the render thread is free at.
         */
        if (sNoDefer == null) sNoDefer = Native.flag("no-frame-defer");
        if (!sNoDefer && sDeferred < 8 && Gfx.frameDrawing()) {
            sDeferred++;
            if (awaited) for (ViewRoot r : new ArrayList<>(sRoots)) if (!r.mRemoved && !r.mOwnerStopped) r.performLayout();
            scheduleFrame();
            sFrameRequests--;
            return;
        }
        sDeferred = 0;
        Native.frameMark(1, 0);
        ArrayList<ViewRoot> roots = new ArrayList<>(sRoots);
        for (int i = roots.size() - 1; i >= 0; i--) if (roots.get(i).mOwnerStopped) roots.remove(i);      /* (hidden: neither laid out nor drawn) */
        for (ViewRoot r : roots) if (!r.mRemoved && !r.mOwnerStopped) r.performLayout();
        updateBars(roots);
        updateBrightness(roots);
        final long now = android.os.SystemClock.uptimeMillis();
        boolean any = roots.isEmpty();
        ArrayList<ViewRoot> shown = roots;
        for (ViewRoot r : roots) {
            if (r.mRemoved || r.mOwnerStopped) continue;
            final boolean waits = r.mObserver.dispatchOnPreDraw();
            if (waits) scheduleFrame(); else { r.mHeldSince = 0; r.startTransitions(); }
            if (!waits || !r.heldBack(now)) { any = true; continue; }
            if (r.mCame) continue;
            if (shown == roots) shown = new ArrayList<>(roots);
            shown.remove(r);
        }
        if (!any) { Native.frameMark(3, 0); firstFramePast(); return; }
        Native.frameMark(2, 0);
        drawAll(shown);
        for (ViewRoot r : shown) if (!r.mRemoved) r.mObserver.dispatchOnDraw();
        Native.frameMark(3, sRedrawn);
        if (!roots.isEmpty()) firstFramePast();
    }
    /* A window of the app's has been laid out, and drawn or held back by the app: what waited for that on the main thread goes on (megler.Later). */
    private static boolean sFramePast;
    private static void firstFramePast() {
        if (sFramePast) return;
        sFramePast = true;
        Later.framePassed();
        Preload.framePassed();
    }
    /** Whether a frame is to come that has something to draw. */
    static boolean awaitsFrame() { return sScheduled && !sHostHidden && !sRoots.isEmpty(); }

    /*
     * The layout transitions whose views were moved by the layout that is to be drawn (LayoutTransition, by way of ViewGroup.requestTransitionStart): they
     * begin after it and before the picture, which has the views where they were.
     */
    private ArrayList<android.animation.LayoutTransition> mTransitions;
    public void requestTransitionStart(android.animation.LayoutTransition t) {
        if (mTransitions == null) mTransitions = new ArrayList<>();
        if (!mTransitions.contains(t)) mTransitions.add(t);
    }
    private void startTransitions() {
        if (mTransitions == null || mTransitions.isEmpty()) return;
        ArrayList<android.animation.LayoutTransition> begun = mTransitions;
        mTransitions = null;
        for (android.animation.LayoutTransition t : begun) t.startChangingAnimations();
    }
    /*
     * An OnPreDrawListener that says false holds its window's frame back, as on Android: what was seen last stays -- as an app starts, its splash, which
     * androidx's SplashScreen.setKeepOnScreenCondition keeps so until the app has something to show; it was seen half made. All windows are one picture
     * here: it is not drawn when every one of them says so, and one that was never seen is left out of it (a menu that is moved to where it fits once
     * its size is known). And for ten seconds at the most: what it waits for may be what this phone has not.
     */
    private long mHeldSince;
    private boolean heldBack(long now) {
        if (mHeldSince == 0) mHeldSince = now;
        if (now - mHeldSince < 10000) return true;
        if (now - mHeldSince < 11000) android.util.Log.w("Megler", "views: the app holds its picture back for 10 s (OnPreDrawListener): drawn all the same");
        return false;
    }
    // ---- a window's coming and going
    /*
     * As Android's window manager has it: by the animations of the window's style (LayoutParams.windowAnimations -- a dialog's theme gives one, a
     * popup's setAnimationStyle, a toast has one), each a view's animation run on the window as a whole; what it dims is dimmed as far as it has come.
     * One that is gone, its views detached and its place in the list given up, is seen as it was drawn last until its animation has run. (Every window
     * was there at once and gone at once, a sheet that slides up from the screen's bottom too.)
     *
     * Not an activity's own window; nor one with a picture that is not in its views' lists (a SurfaceView, a TextureView, a WebView) as it goes; nor
     * anything where the user has turned the animations off (Settings' developer options), or with the flag no-window-animations.
     */
    private Animation mMoves;       // its coming, while it runs
    private Transformation mMoved;  // where it is in it in the frame being drawn; null: in its place
    private float mCome = 1;        // how much of it: of its dimming
    private boolean mCame;          // it has been seen
    private static final class Leaving {
        final ViewRoot window;
        final Animation moves;
        final RenderNode picture;
        final int at, out;
        final ArrayList<View> views = new ArrayList<>();
        Transformation moved;
        float left = 1;
        Leaving(ViewRoot w, Animation m, RenderNode p, int at, int out) { window = w; moves = m; picture = p; this.at = at; this.out = out; }
    }
    private static final ArrayList<Leaving> sLeaving = new ArrayList<>();
    private static int sNoMoves = -1;
    private Animation moves(int which) {
        if (mLp.windowAnimations == 0 || mLp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION) return null;
        if (sNoMoves < 0) sNoMoves = Native.flag("no-window-animations") ? 1 : 0;
        final float scale = sNoMoves > 0 ? 0 : Look.animationScale(0);
        if (scale <= 0) return null;
        try {
            final Context c = mView.getContext();
            final android.content.res.TypedArray a = c.obtainStyledAttributes(mLp.windowAnimations, new int[] { which });
            final int id = a.getResourceId(0, 0);
            a.recycle();
            if (id == 0) return null;
            final Animation m = AnimationUtils.loadAnimation(c, id);
            m.initialize(mW, mH, screenW(), screenH());
            m.restrictDuration(10000);
            m.scaleCurrentDuration(scale);
            m.setStartTime(Animation.START_ON_FIRST_FRAME);
            return m;
        } catch (RuntimeException e) {
            android.util.Log.w("ViewRoot", "a window's animation could not be read", e);
            return null;
        }
    }
    private static float part(Animation m, long now) {
        final long whole = Math.max(1, m.computeDurationHint());
        return Math.max(0, Math.min(1, (now - m.getStartTime()) / (float) whole));
    }
    /* Each window where it is in the frame that is drawn now; whether any goes on. */
    private static boolean moveWindows(ArrayList<ViewRoot> roots) {
        final long now = android.os.SystemClock.uptimeMillis();
        boolean more = false;
        for (ViewRoot r : roots) {
            r.mMoved = null;
            r.mCome = 1;
            if (!r.drawn()) continue;
            if (!r.mCame) { r.mCame = true; r.mMoves = r.moves(android.R.attr.windowEnterAnimation); }
            if (r.mMoves == null) continue;
            final Transformation t = new Transformation();
            if (!r.mMoves.getTransformation(now, t)) { r.mMoves = null; continue; }
            r.mMoved = t;
            r.mCome = part(r.mMoves, now);
            more = true;
        }
        for (int i = sLeaving.size() - 1; i >= 0; i--) {
            final Leaving l = sLeaving.get(i);
            l.moved = new Transformation();
            if (l.moves.getTransformation(now, l.moved)) { l.left = 1 - part(l.moves, now); more = true; continue; }
            sLeaving.remove(i);
            l.picture.discardDisplayList();
            for (View v : l.views) v.meglerLetGo();
        }
        return more;
    }
    /* The window as it is, before its views are detached, if it is to be seen going. */
    private Leaving leaving() {
        if (!mCame || !drawn() || mW <= 0 || mH <= 0 || sHostHidden || sCanvas == null || hasOwnPicture(mView)) return null;
        final android.app.Activity of = activityOf(mView.getContext());
        if (of != null && (of.isFinishing() || of.isDestroyed())) return null;
        final Animation m = moves(android.R.attr.windowExitAnimation);
        if (m == null) return null;
        final int out = surfaceInset();
        final RenderNode n = new RenderNode("a window that goes");
        n.setPosition(-out, -out, mW + out, mH + out);
        final RecordingCanvas c = n.beginRecording(mW + 2 * out, mH + 2 * out);
        try {
            c.translate(out, out);
            mView.meglerWindowShadow(c, 1);
            mView.meglerDrawScrolled(c);
        } catch (RuntimeException e) {
            android.util.Log.w("ViewRoot", "drawing the window that goes threw", e);
            return null;
        } finally {
            n.endRecording();
        }
        return new Leaving(this, m, n, sRoots.indexOf(this), out);
    }
    private static boolean hasOwnPicture(View v) {
        if (v instanceof android.view.SurfaceView || v instanceof android.view.TextureView || v instanceof android.webkit.WebView) return true;
        if (v instanceof ViewGroup) for (int i = ((ViewGroup) v).getChildCount() - 1; i >= 0; i--) if (hasOwnPicture(((ViewGroup) v).getChildAt(i))) return true;
        return false;
    }
    private static boolean dims(ViewRoot r) { return (r.mLp.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0 && r.mLp.dimAmount > 0; }
    /* What is behind it is dimmed by that part of what it asks for. */
    private static void dim(Canvas c, ViewRoot r, float part) {
        if (part > 0) c.drawColor(Color.argb(Math.round(Math.min(1, r.mLp.dimAmount) * part * 255), 0, 0, 0));
    }
    private static void drawLeaving(Canvas c, Leaving l) {
        final ViewRoot r = l.window;
        final int save = c.save(), out = l.out;
        c.translate(r.mX, r.mY);
        if (l.moved != null) c.concat(l.moved.getMatrix());
        final float alpha = r.mLp.alpha * (l.moved != null ? l.moved.getAlpha() : 1);
        if (alpha < 1f || r.mReplaces) c.saveLayerAlpha(-out, -out, r.mW + out, r.mH + out, Math.round(Math.max(0, Math.min(1, alpha)) * 255));
        c.drawRenderNode(l.picture);
        c.restoreToCount(save);
    }
    /**
     * The phone's bars the top activity window wants hidden, and whether its status bar is light, told to the shell when
     * that changes (Native.systemBars: 1 the status bar, 2 the navigation bar, 4 light): the window's FLAG_FULLSCREEN, the
     * system UI visibility its views set (SYSTEM_UI_FLAG_FULLSCREEN, _HIDE_NAVIGATION, _LIGHT_STATUS_BAR), and what its
     * WindowInsetsController hid and its appearance (kept by the decor). Android's status bar goes for the first and the
     * navigation bar for the second, and the window's insets follow; here the shell hides the phone's own bars and says the
     * insets that follow (Native.insets). Asked at every frame after layout: a flag set, a controller asked and a window
     * that comes or goes all bring one.
     */
    /*
     * The screen's brightness, told to the shell when it changes (Native.setBrightness): the screenBrightness of the topmost
     * window that sets one, as Android's window manager takes it, else the level Android's Settings set (megler.Brightness).
     */
    private static float sBrightness = -1f;
    private static void updateBrightness(ArrayList<ViewRoot> roots) {
        float window = -1f;
        for (int i = roots.size() - 1; i >= 0 && window < 0; i--) {
            ViewRoot r = roots.get(i);
            if (!r.mRemoved && r.mLp.screenBrightness >= 0) window = r.mLp.screenBrightness;
        }
        float want = Brightness.forFrame(window);
        if (want == sBrightness) return;
        sBrightness = want;
        Native.setBrightness(want);
    }
    private static int sBars = -1;
    private static void updateBars(ArrayList<ViewRoot> roots) {
        ViewRoot top = null;
        for (int i = roots.size() - 1; i >= 0 && top == null; i--) {
            ViewRoot r = roots.get(i);
            if (!r.mRemoved && r.mLp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION && r.mView instanceof DecorView) top = r;
        }
        for (int i = 0, n = roots.size(); i < n; i++) { final ViewRoot r = roots.get(i); if (!r.mRemoved) r.tellBars(r.hiddenBars()); }
        if (top == null) {
            if (sBars != 0) { sBars = 0; Native.systemBars(0); }
            return;
        }
        DecorView decor = (DecorView) top.mView;
        int sys = top.mSystemUi, bars = top.hiddenBars();
        if ((sys & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) != 0 || (decor.meglerAppearance() & WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS) != 0) bars |= 4;
        if (bars == sBars) return;
        sBars = bars;
        Native.systemBars(bars);
    }
    /*
     * trace-views: what a window is for the drawing -- its place among the windows, type, flags, dim, alpha, whether it is
     * hidden with its stopped owner, removed or not visible, and the background its decor draws (TikTok Lite's screen stayed
     * all black on a Lumia 650 with its feed's window, a translucent activity's window and a dialog laid out, package 621).
     */
    private String windowState() {
        StringBuilder b = new StringBuilder();
        b.append("window ").append(sRoots.indexOf(this)).append(" of ").append(sRoots.size()).append(' ').append(mW).append('x').append(mH)
         .append(" at ").append(mX).append(',').append(mY).append(" type ").append(mLp.type).append(" flags 0x").append(Integer.toHexString(mLp.flags))
         .append(" dim ").append(mLp.dimAmount).append(" alpha ").append(mLp.alpha).append(" format ").append(mLp.format);
        if (mOwnerStopped) b.append(mOverlayAway ? " HIDDEN (a window that wants none over it is shown)" : " HIDDEN (owner stopped)");
        if (mView.getVisibility() != View.VISIBLE) b.append(" NOT VISIBLE");
        if (mView instanceof DecorView) {
            DecorView d = (DecorView) mView;
            android.graphics.drawable.Drawable bg = d.meglerWindowBackground();
            b.append(" background ").append(bg == null ? "none" : bg.getClass().getSimpleName()
                + (bg instanceof android.graphics.drawable.ColorDrawable ? " #" + Integer.toHexString(((android.graphics.drawable.ColorDrawable) bg).getColor()) : "")
                + " alpha " + bg.getAlpha() + (bg.getOpacity() == PixelFormat.OPAQUE ? " opaque" : ""));
            Window w = d.getWindowMegler();
            if (w != null) b.append(w.isFloating() ? " floating" : "").append(w.meglerIsTranslucent() ? " translucent" : "");
            android.app.Activity a = activityOf(mView.getContext());
            if (a != null) b.append(" of ").append(a.getClass().getName()).append(a.isResumedMegler() ? " (resumed)" : "").append(a.meglerWindowsHidden() ? " (windows hidden)" : "");
        }
        return b.toString();
    }
    private int mWindowShots;
    /* trace-views: the window's views drawn straight into a bitmap of its own, not through the screen's frame, as
       window-I-N.png in the app's files (I its place among the windows; its first 8). */
    private void windowShot() {
        if (mW <= 0 || mH <= 0 || mWindowShots >= 8 || AppRunner.application() == null) return;
        java.io.File f = new java.io.File(AppRunner.application().getFilesDir(), "window-" + sRoots.indexOf(this) + "-" + (mWindowShots++) + ".png");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            Bitmap b = Bitmap.createBitmap(mW, mH, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            // (Its first picture with every view said as its parent draws it: View.meglerTraceDraw.)
            View.sMeglerTraceDraw = mWindowShots == 1;
            try { mView.meglerDrawScrolled(c); } finally { View.sMeglerTraceDraw = false; }
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
            b.recycle();
            android.util.Log.d("ViewDump", "window as its views draw it: " + f);
        } catch (Exception e) {
            android.util.Log.w("ViewDump", "window as its views draw it: " + e);
        }
    }
    private static int sShots;
    /* trace-views: the screen as the render thread last drew it, as screen-N.png in the app's files (its first 30, every 4 s). */
    private static void screenShot() {
        if (sScreen == null || sShots >= 30 || AppRunner.application() == null) return;
        Gfx.frameWait();
        java.io.File f = new java.io.File(AppRunner.application().getFilesDir(), "screen-" + (sShots++) + ".png");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            sScreen.compress(Bitmap.CompressFormat.PNG, 100, out);
            android.util.Log.d("ViewDump", "screen as drawn: " + f + " (presented any " + sPresentedAny + ")");
        } catch (Exception e) {
            android.util.Log.w("ViewDump", "screen as drawn: " + e);
        }
    }
    /** Pixels of the screen the last drawAll drew: its dirty rectangle, or all of them when it drew the whole screen. */
    private static int sRedrawn;
    /* Frames put off in a row while the render thread drew the one before (doFrame): eight at most, then waited for. */
    private static int sDeferred;
    /* The flag no-frame-defer: the main thread waits for the render thread as before (megler-bb10 f95021f), to compare. */
    private static Boolean sNoDefer;
    private static Boolean sDump;
    /** Whether trace-views is on (a file of that name in the data folder's flags): megler.DecorView says its content's changes then. */
    static boolean traceViews() {
        if (sDump == null) sDump = System.getenv("TL_VIEW_DUMP") != null || Native.flag("trace-views");
        return sDump;
    }
    private long mLastDump;
    /** TL_VIEW_DUMP: the window's views, with their frames, to the log (every 3 s while it lays out). */
    private static void dump(View v, int depth) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < depth; i++) b.append("  ");
        b.append(v.getClass().getName()).append(' ').append(v.getLeft()).append(',').append(v.getTop()).append(' ').append(v.getWidth()).append('x').append(v.getHeight());
        if (v.getVisibility() != View.VISIBLE) b.append(v.getVisibility() == View.GONE ? " GONE" : " INVISIBLE");
        if (v.getAlpha() != 1f) b.append(" a=").append(v.getAlpha());
        if (v.getLayerType() != View.LAYER_TYPE_NONE) b.append(" layer=").append(v.getLayerType());
        if (v.getId() != View.NO_ID) b.append(" #").append(Integer.toHexString(v.getId()));
        if (v.getPaddingLeft() != 0 || v.getPaddingTop() != 0 || v.getPaddingRight() != 0 || v.getPaddingBottom() != 0)
            b.append(" pad=").append(v.getPaddingLeft()).append(',').append(v.getPaddingTop()).append(',').append(v.getPaddingRight()).append(',').append(v.getPaddingBottom());
        if (v.getTranslationY() != 0f) b.append(" ty=").append(v.getTranslationY());
        if (v.getBackground() != null) b.append(" bg=").append(View.meglerDescribeDrawable(v.getBackground()));
        if (v.getForeground() != null) b.append(" fg=").append(View.meglerDescribeDrawable(v.getForeground()));
        if (v instanceof android.widget.TextView) {
            CharSequence tx = ((android.widget.TextView) v).getText();
            StringBuilder e = new StringBuilder();
            for (int i = 0; tx != null && i < tx.length(); i++) { char ch = tx.charAt(i); if (ch < 32 || ch > 126) e.append(String.format("\\u%04x", (int) ch)); else e.append(ch); }
            b.append(" \"").append(e).append('"');
            if (tx instanceof android.text.Spanned) for (Object sp : ((android.text.Spanned) tx).getSpans(0, tx.length(), Object.class)) {
                b.append(" span=").append(sp.getClass().getName());
                if (sp instanceof android.text.style.DynamicDrawableSpan) { android.graphics.drawable.Drawable dd = ((android.text.style.DynamicDrawableSpan) sp).getDrawable(); b.append('(').append(dd == null ? "null" : dd.getClass().getName() + " " + dd.getBounds() + " cf=" + dd.getColorFilter()).append(')'); }
            }
            android.text.TextPaint tp = ((android.widget.TextView) v).getPaint();
            b.append(" color=").append(Integer.toHexString(tp.getColor())).append(tp.getShader() != null ? " shader=" + tp.getShader().getClass().getSimpleName() : "")
             .append(tp.getXfermode() != null ? " xfer" : "").append(tp.getColorFilter() != null ? " cf" : "").append(tp.getMaskFilter() != null ? " mask" : "");
        }
        if (v instanceof android.widget.ImageView) {
            // its picture: the drawable, where it is drawn, how, and in what colour (Organic Maps' map buttons drew none)
            android.widget.ImageView iv = (android.widget.ImageView) v;
            android.graphics.drawable.Drawable d = iv.getDrawable();
            if (d == null) b.append(" img=none");
            else {
                b.append(" img=").append(d.getClass().getSimpleName()).append(' ').append(d.getIntrinsicWidth()).append('x').append(d.getIntrinsicHeight())
                 .append(" bounds=").append(d.getBounds().toShortString()).append(" scale=").append(iv.getScaleType()).append(" a=").append(d.getAlpha());
                if (!iv.getImageMatrix().isIdentity()) b.append(" m=").append(iv.getImageMatrix().toShortString());
                if (iv.getImageTintList() != null) b.append(" itint=").append(Integer.toHexString(iv.getImageTintList().getDefaultColor()));
                if (d.getColorFilter() != null) b.append(" cf=").append(d.getColorFilter().getClass().getSimpleName());
                if (d instanceof android.graphics.drawable.VectorDrawable) b.append(" [").append(((android.graphics.drawable.VectorDrawable) d).meglerDescribe()).append(']');
            }
        }
        android.graphics.drawable.Drawable bg = v.getBackground();
        if (bg instanceof android.graphics.drawable.InsetDrawable && ((android.graphics.drawable.InsetDrawable) bg).getDrawable() != null) {
            b.append(" bg=Inset(");
            bg = ((android.graphics.drawable.InsetDrawable) bg).getDrawable();
        }
        if (bg != null) {
            b.append(" bg=").append(bg.getClass().getSimpleName());
            if (bg instanceof android.graphics.drawable.ColorDrawable) b.append('#').append(Integer.toHexString(((android.graphics.drawable.ColorDrawable) bg).getColor()));
            if (bg instanceof android.graphics.drawable.GradientDrawable && ((android.graphics.drawable.GradientDrawable) bg).getColor() != null) b.append(((android.graphics.drawable.GradientDrawable) bg).getColor());
            b.append(" alpha=").append(bg.getAlpha());
            if (v.getBackgroundTintList() != null) b.append(" tint=").append(v.getBackgroundTintList());
        }
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null) {
            b.append(" lp=").append(lp.getClass().getSimpleName()).append('(').append(lp.width).append(',').append(lp.height).append(')');
            // a ConstraintLayout's constraints: the fields the class has, looked up once each (a getField that misses
            // throws, and with trace-exceptions on that filled its budget of lines with nothing)
            for (java.lang.reflect.Field fl : lp.getClass().getFields()) {
                String f = fl.getName();
                if (!"topToTop".equals(f) && !"topToBottom".equals(f) && !"bottomToBottom".equals(f) && !"leftToLeft".equals(f) && !"startToStart".equals(f)
                    && !"endToEnd".equals(f) && !"rightToRight".equals(f) && !"horizontalBias".equals(f) && !"dimensionRatio".equals(f)) continue;
                try { Object o = fl.get(lp); if (o != null && !"-1".equals(String.valueOf(o)) && !"0.5".equals(String.valueOf(o))) b.append(' ').append(f).append('=').append(o); } catch (Exception e) {}
            }
        }
        android.util.Log.d("ViewDump", b.toString());
        if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) dump(g.getChildAt(i), depth + 1); }
    }
    private void performLayout() {
        // (a sub-window's first frame: attached now, before its first measure, as ViewRootImpl's first traversal does: add)
        if (mAttachPending) attach();
        typedTo();
        int sw = screenW(), sh = screenH();
        if (mSystemUiAsked) { mSystemUiAsked = false; systemUiChanged(); }
        tellSystemUi();
        /* (What a dialog lies under has changed with its flags, its size or its views' system UI flags.) */
        final int fits = !dialogs() ? 0 : floatingAppWindow() ? 4 : fits();
        if (fits != mFitsWas) { mFitsWas = fits; mInsetsDirty = true; }
        if (mInsetsDirty || mFirst) {
            mInsetsDirty = false;
            mWindowInsets = computeInsets();
            mView.dispatchApplyWindowInsets(mWindowInsets);
            mLayoutRequested = true;
            /* The keyboard's animation starts once the window has its new insets and has been laid out with them: at this frame's end. */
            if (mImeAnimation != null && !mImeAnimation.started) {
                final ImeAnimation a = mImeAnimation;
                Choreographer.getMainThreadInstance().postCallback(Choreographer.CALLBACK_COMMIT, a::start, null);
            }
        }
        if (!mLayoutRequested && !mView.isLayoutRequested()) {
            mLaidRun = 0;
            mWatchAsks = false;
            updatePan();
            return;
        }
        if (++mLaidRun == LAID_RUN && sRunsSaid < 3) mWatchAsks = sWatchPosts = true;
        mLayoutRequested = false;
        mMeasures = true;
        try {
            int ws, hs;
            int lw = mLp.width, lh = mLp.height;
            int maxW = sw, maxH = sh;
            boolean resize = sImeBottom > 0 && mAdjust == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
            /* (A dialog that is panned is placed as if there were no keyboard, and moved up afterwards: updatePan. One resized for it is laid out in the space above it.) */
            final int ime = dialogs() && !resize ? 0 : sImeBottom;
            final Rect area = new Rect();
            frameOf(area, sw, sh, ime);
            if (dialogs()) { maxW = Math.max(0, area.width()); maxH = Math.max(0, area.height()); }
            if (lw == ViewGroup.LayoutParams.MATCH_PARENT) ws = View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.EXACTLY);
            else if (lw == ViewGroup.LayoutParams.WRAP_CONTENT) ws = View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST);
            else ws = View.MeasureSpec.makeMeasureSpec(lw, View.MeasureSpec.EXACTLY);
            if (lh == ViewGroup.LayoutParams.MATCH_PARENT) hs = View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.EXACTLY);
            else if (lh == ViewGroup.LayoutParams.WRAP_CONTENT) hs = View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST);
            else hs = View.MeasureSpec.makeMeasureSpec(lh, View.MeasureSpec.EXACTLY);
            mView.measure(ws, hs);
            int w = mView.getMeasuredWidth(), h = mView.getMeasuredHeight();
            // where the window goes: gravity and offsets for windows that do not fill the screen (dialogs, popups, toasts)
            int g = mLp.gravity;
            Rect out = new Rect();
            if (g == 0 && (lw != ViewGroup.LayoutParams.MATCH_PARENT || lh != ViewGroup.LayoutParams.MATCH_PARENT)) g = Gravity.TOP | Gravity.LEFT;
            if (g == 0) { out.set(0, 0, w, h); if (dialogs()) out.offset(area.left, area.top); }
            else {
                Gravity.apply(g, w, h, area, mLp.x, mLp.y, out);
                /*
                 * And kept on the screen, as Android's window manager keeps a window that may not leave it (WindowState's
                 * computeFrameLw, Gravity.applyDisplay): moved back inside, or cut to the screen where it is larger -- a popup
                 * shown at the screen's bottom right corner, say. PopupWindow's setClippingEnabled(false) is
                 * FLAG_LAYOUT_NO_LIMITS, which leaves it where it was put (a drop-down is put on the screen by PopupWindow).
                 * Dialogs too, by the bars they stay clear of: one given the screen's whole height by its app ends above the
                 * phone's buttons.
                 */
                if ((mLp.flags & WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS) == 0
                    && (dialogs() || mLp.type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW && mLp.type <= WindowManager.LayoutParams.LAST_SUB_WINDOW)) {
                    int ow = out.width(), oh = out.height();
                    if (dialogs()) between(area, sw, sh, ime, fits());
                    Gravity.applyDisplay(g, area, out);
                    /* (Cut: laid out again at the size the screen leaves it, as Android's relayout gives the window its frame.) */
                    if (out.width() != ow || out.height() != oh) {
                        mView.measure(View.MeasureSpec.makeMeasureSpec(out.width(), View.MeasureSpec.EXACTLY),
                                      View.MeasureSpec.makeMeasureSpec(out.height(), View.MeasureSpec.EXACTLY));
                        w = out.width();
                        h = out.height();
                    }
                }
            }
            if (out.left != mX || out.top != mLaidY || w != mW || h != mH) {
                fullRedraw("a window moved or resized: " + windowName());
                if (sMovesSaid++ < 10)
                    android.util.Log.i("MeglerViews", "a window moved or resized: " + windowName() + " " + mW + "x" + mH + " at " + mX + "," + mLaidY + " to " + w
                                       + "x" + h + " at " + out.left + "," + out.top);
            }
            mX = out.left; mLaidY = out.top; mY = mLaidY - mPan; mW = w; mH = h;
            mInLayout = true;
            if (mWindowInsets != null) {
                final android.util.Size frame = mWindowInsets.getFrame();
                final int wt = mLp.type;
                final boolean fullWindow = wt == WindowManager.LayoutParams.TYPE_BASE_APPLICATION || wt == WindowManager.LayoutParams.TYPE_APPLICATION;
                final int fw = fullWindow ? sw : w, fh = fullWindow ? sh : h;
                if (frame.getWidth() != fw || frame.getHeight() != fh) {
                    mWindowInsets = computeInsets();
                    mView.dispatchApplyWindowInsets(mWindowInsets);
                }
            }
            mView.layout(0, 0, w, h);
            layoutRequestedDuringLayout(ws, hs, w, h);
        } finally { mInLayout = mMeasures = false; mHandlingLayoutInLayoutRequest = false; }
        mObserver.dispatchOnGlobalLayout();
        sWatchPosts = false;
        updatePan();
        /* (On the phone, the flag trace-views: a file of that name in the data folder's flags.) */
        if (sDump == null) sDump = System.getenv("TL_VIEW_DUMP") != null || Native.flag("trace-views");
        if (sDump) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - mLastDump > 3000) { mLastDump = now; dump(mView, 0); }
            if (!mDumpTimer) {                  /* and again every 4 s, laid out again or not: a window that never relayouts shows why */
                mDumpTimer = true;
                final Runnable[] again = new Runnable[1];
                again[0] = () -> {
                    if (mRemoved) return;
                    android.util.Log.d("ViewDump", "---- " + mView.getClass().getName() + " (timer; layout requested " + mView.isLayoutRequested() + "): " + windowState());
                    dump(mView, 0);
                    windowShot();
                    if (sRoots.indexOf(this) == 0) {
                        screenShot();
                        // and the whole screen drawn again from the views, then looked at: what a missed invalidation left
                        // stale comes back, what draws wrong stays wrong
                        for (ViewRoot r : sRoots) r.mDirtyAll = true;
                        fullRedraw("trace-views: every window drawn again");
                        scheduleFrame();
                        mainHandler().postDelayed(ViewRoot::screenShot, 300);
                    }
                    mainHandler().postDelayed(again[0], 4000);
                };
                mainHandler().postDelayed(again[0], 4000);
            }
        }
        if (mFirst) {
            mFirst = false;
            firstFocus();
            tellFocus();
        }
    }
    /** The number of the frame being drawn (drawAll), in which each view's list is recorded once (View.meglerRecordNow); 0 outside of one. */
    public static int meglerFrameNumber() { return sFrameNow; }
    private static int sFrameNow, sFrames;
    private static void drawAll(ArrayList<ViewRoot> roots) {
        int outer = sFrameNow;
        if (++sFrames == 0) sFrames = 1;
        sFrameNow = sFrames;
        final boolean more = moveWindows(roots);
        try { drawFrame(roots); } finally { sFrameNow = outer; }
        if (more) { fullRedraw("a window comes or goes"); scheduleFrame(); }
    }
    private static void drawFrame(ArrayList<ViewRoot> roots) {
        int sw = screenW(), sh = screenH();
        boolean whole = sFullRedraw;
        if (sScreen == null || sScreen.getWidth() != sw || sScreen.getHeight() != sh) {
            // (Not while the render thread draws the frame before onto the old one.)
            Gfx.frameWait();
            if (sCanvas != null) sCanvas.meglerRelease();
            sScreen = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            sCanvas = new Canvas(sScreen);
            if (meglerNodeDamage()) Gfx.cvShadows(sCanvas.meglerNative(), true);
            whole = true;
        }
        light(sw, sh);
        if (sFrame == null) sFrame = new ScreenCanvas();
        // What the windows asked for, on the screen
        Rect part = sPart;
        part.setEmpty();
        for (ViewRoot r : roots) {
            if (r.mRemoved || r.mOwnerStopped) continue;
            if (r.mDirtyAll) whole = true;
            else if (!r.mDirty.isEmpty()) { sScratch.set(r.mDirty); sScratch.offset(r.mX, r.mY); part.union(sScratch); }
        }
        boolean own = false;
        for (ViewRoot r : roots) {
            if (r.mOwnAsked && !r.mRemoved && !r.mOwnerStopped) own = true;
            r.mDirty.setEmpty();
            r.mDirtyAll = r.mOwnAsked = false;
        }
        sAlso.setEmpty();
        // The views' display lists that went invalid under valid ones, recorded again before anything is drawn (View, overlaid).
        // A view whose drawing throws is left as far as it got, as when the window is drawn (drawWindows): Telegram's chat
        // list cell throws in its onDraw on every frame here, and the app ended on it once its lists were recorded before
        // the frame (package 544), where it had gone on before.
        // (And a page of which another part has come into the window, in a list that moved the view around it.)
        View.meglerPartsMoved();
        for (ViewRoot r : roots) {
            if (r.mRemoved || r.mOwnerStopped) continue;
            Canvas.sMeglerReplaced = false;
            try {
                r.mView.meglerUpdateLists();
            } catch (RuntimeException e) {
                android.util.Log.e("ViewRoot", "recording the window's display lists threw", e);
            }
            /* (A sheet of Telegram's paints nothing behind itself at first, and more and more as it comes up: recorded here, not in drawWindows.) */
            if (Canvas.sMeglerReplaced && !r.mReplaces) { r.replaces(roots.indexOf(r) > 0); whole = true; }
        }
        if (sFullRedraw) noteDirtier(sFullWhy != null ? sFullWhy : "windows added, removed, moved or resized", Float.MAX_VALUE);
        sFullWhy = null;
        sFullRedraw = false;
        // The frame is recorded (sFrame), and the render thread draws it onto the screen and shows it (Gfx.frame) while this
        // thread goes on: the views' lists are drawn there by reference, as Android's RenderThread draws them.
        if (!whole) {
            sRedrawn = 0;
            boolean nodes = meglerNodeDamage();
            if (!sPresentedAny || (!nodes && !part.intersect(0, 0, sw, sh))) {
                countDirtier(0, sw * sh);
                return;      /* nothing visible changed: the screen is as it was */
            }
            sFrame.meglerFrame(sw, sh);
            if (nodes) {
                // Every window recorded whole, by reference to its views' lists, and walked node by node once the nodes have
                // this frame's properties (Gfx.damage): what changed in them is drawn again with what the views asked for.
                drawWindows(sFrame, roots, sw, sh);
                handOver();
                if (Gfx.damage(sFrame.meglerNative(), sw, sh, sDamage, true, own)) part.union(sDamage[0], sDamage[1], sDamage[2], sDamage[3]);
                part.union(sAlso);
            } else {
                // (As before the walk: drawn through the part, so that View.drawFromParent skips what lies outside it.)
                part.union(sAlso);
                int save = sFrame.save();
                sFrame.clipRect(part);
                sDrawingPart = true;
                try { drawWindows(sFrame, roots, sw, sh); } finally { sDrawingPart = false; sFrame.restoreToCount(save); }
                handOver();
            }
            if (!part.intersect(0, 0, sw, sh)) {
                countDirtier(0, sw * sh);
                Gfx.dlFree(Gfx.cvEndRecord(sFrame.meglerNative()));      /* nothing visible changed after all: the frame is let go */
                if (sCheck == 0) sCheck = Native.checkPartial() ? 1 : -1;
                if (sCheck > 0 && own) { part.setEmpty(); Gfx.frameWait(); checkPart(roots, sw, sh, part); }
                return;
            }
            countDirtier(part.width() * part.height(), sw * sh);
            // (The render thread clips the frame to the part and clears it there before drawing it: Gfx.frame.)
            sRedrawn = part.width() * part.height();
            if (sCheck == 0) sCheck = Native.checkPartial() ? 1 : -1;
            if (sCheck > 0) android.util.Log.d("ViewRoot", "drawn in part " + part.left + "," + part.top + "-" + part.right + "," + part.bottom);
            Gfx.frame(sCanvas.meglerNative(), sScreen.meglerNative(), sFrame.meglerNative(), part.left, part.top, part.right, part.bottom);
            if (sCheck > 0) { Gfx.frameWait(); checkPart(roots, sw, sh, part); }
            return;
        }
        countDirtier(sw * sh, sw * sh);
        sFrame.meglerFrame(sw, sh);
        sFrame.drawColor(0, PorterDuff.Mode.CLEAR);
        // a window drawn counts even when it drew nothing (the screen must lose a closed dialog)
        boolean any = drawWindows(sFrame, roots, sw, sh);
        sRedrawn = any ? sw * sh : 0;
        // With no window drawn the screen is cleared all the same (drawn, not shown): a frame drawn in part later keeps the rest.
        handOver();
        // (Where every node is, noted for the frames drawn in part after this one.)
        if (meglerNodeDamage()) Gfx.damage(sFrame.meglerNative(), sw, sh, sDamage, false, false);
        Gfx.frame(sCanvas.meglerNative(), sScreen.meglerNative(), sFrame.meglerNative(), 0, 0, any ? 0 : -1, 0);
        if (!any && sPresentedAny) Gfx.present(0);
        sPresentedAny = any;
    }
    /*
     * What a view has drawn anew in the frame being recorded without having asked for it: in the part of the screen the frame draws, beside what was asked for and
     * what the walk finds. A WebView draws by calls in its parent's list, and whatever has that list recorded again, the bar of the page's progress growing beside
     * it, has Chromium give the page's newest picture, which it takes for shown from then on. The bar alone was drawn on the screen: a page that had come in just
     * that moment stayed the white one before, until something else moved it.
     */
    private static final Rect sAlso = new Rect(), sAlsoBox = new Rect();
    public static void meglerDrewAlso(View v) {
        if (sFrameNow == 0 || Looper.myLooper() != Looper.getMainLooper()) return;
        final ViewRoot r = of(v.getRootView());
        if (r == null || !v.getGlobalVisibleRect(sAlsoBox)) return;
        sAlsoBox.offset(r.mX, r.mY);
        sAlso.union(sAlsoBox);
    }
    /*
     * The light that raised views throw their shadows by (Gfx.light), as Android has it for a window (ThreadedRenderer.setLightCenter,
     * its light_y, light_z and light_radius): above the middle of the display's top edge, 600 dp in front of it, further from a
     * display larger than a phone's, and 800 dp wide. The windows are all drawn on one picture here, the display's, so one light is
     * all of theirs. Said when the display's size or density is another. (The frame walk, Gfx.damage, finds what changes in a
     * shadow, so there are none where the flags no-view-lists or no-node-damage turn it off.)
     */
    private static int sLightW, sLightH;
    private static float sLightDensity;
    private static void light(int sw, int sh) {
        float d = Native.density();
        if (sw == sLightW && sh == sLightH && d == sLightDensity) return;
        sLightW = sw;
        sLightH = sh;
        sLightDensity = d;
        Gfx.light(sw / 2f, 0, 600 * d * (Math.min(sw, sh) / (450 * d) + 2) / 3, 800 * d);
    }
    /* The canvas each frame is recorded on, for the render thread. */
    private static ScreenCanvas sFrame;
    private static final int[] sDamage = new int[4];
    private static int sNodeDamage = -1;
    /**
     * Whether the frame walk finds what the views' nodes changed (megler.Gfx.damage; View.meglerDefer): with the views' lists
     * (no-view-lists turns them off), unless the flag no-node-damage turns it off.
     */
    public static boolean meglerNodeDamage() {
        if (sNodeDamage < 0) sNodeDamage = View.meglerViewLists() && !Native.flag("no-node-damage") ? 1 : 0;
        return sNodeDamage > 0;
    }
    /*
     * Before a frame is handed over: the frame before drawn by the render thread (its showing may go on: Gfx.frameWaitDrawn),
     * then the nodes' properties that changed handed to the core, which drawing on the screen did before (RenderNode.meglerSync)
     * and recording does not, so that the render thread draws each frame with its own.
     */
    private static void handOver() {
        Gfx.frameWaitDrawn();
        android.graphics.RenderNode.meglerSyncAll();
    }
    /** For the tests (Native.checkPartial): 1 a frame drawn in part is checked against the same frame drawn whole, -1 not, 0 not asked yet. */
    private static int sCheck;
    private static Bitmap sWhole;
    private static Canvas sWholeCanvas;
    private static final int[] sBox = new int[8];
    /**
     * The screen drawn whole into a bitmap of its own and compared, outside the part, with the screen drawn in part: a difference
     * there is what the dirty region missed. (Inside the part both are drawn, and differ only where drawing depends on the time;
     * so does a focused text field's cursor, whose field is left out too.)
     */
    private static void checkPart(ArrayList<ViewRoot> roots, int sw, int sh, Rect part) {
        if (sWhole == null || sWhole.getWidth() != sw || sWhole.getHeight() != sh) {
            if (sWholeCanvas != null) sWholeCanvas.meglerRelease();
            sWhole = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            sWholeCanvas = new ScreenCanvas(sWhole);
            if (meglerNodeDamage()) Gfx.cvShadows(sWholeCanvas.meglerNative(), true);
        }
        sWhole.eraseColor(0);
        drawWindows(sWholeCanvas, roots, sw, sh);
        sBox[0] = part.left; sBox[1] = part.top; sBox[2] = part.right; sBox[3] = part.bottom;
        sBox[4] = sBox[5] = sBox[6] = sBox[7] = 0;
        // A focused text field blinks its cursor by the clock, on a timer of its own: drawn again now it can be in the other phase
        for (ViewRoot r : roots) {
            View f = r.mRemoved ? null : r.mFocused;
            if (!(f instanceof android.widget.TextView) || !f.isShown()) continue;
            int[] at = new int[2];
            f.getLocationOnScreen(at);
            sBox[4] = at[0]; sBox[5] = at[1]; sBox[6] = at[0] + f.getWidth(); sBox[7] = at[1] + f.getHeight();
        }
        int n = Gfx.bmDiffer(sScreen.meglerNative(), sWhole.meglerNative(), sBox);
        if (n != 0) android.util.Log.w("ViewRoot", "a frame drawn in part missed " + n + " pixels, in " + sBox[0] + "," + sBox[1] + "-" + sBox[2] + "," + sBox[3]
                + " (the part drawn was " + part.toShortString() + ")");
    }
    /**
     * The screen's canvas. While a window's views draw on it, its width and height are the window's, and each view's own while
     * that view draws (View.drawFromParent): on Android a view draws into a display list of its own size, and an onDraw that
     * reads canvas.getWidth() means the view's width. Anything else of the canvas is the screen's, as before.
     *
     * The one that records the window's frames is hardware accelerated, as a window's canvas is on Android, while the views
     * draw through lists of their own: a window's root view draws on it, and so does a child of the root that has no list of
     * its own. A WebView whose page is drawn on the graphics processor is such a child where an app puts it straight into a
     * window of its own (King's popups: a WebView in the root of a panel window, PopupDialog$PopupDecorView), and it was
     * drawn in software there, where nothing else on the screen is. Chromium's software draw cannot take a page's view
     * transition (its own frame sink manager has no shared images: ProcessCompositorFrameTransitionDirective called
     * GetSharedImageInterface through a null provider), and Candy Crush Saga ended at its popup's first one. As
     * RecordingCanvas, it says it is not while a view without a list that is not drawn on the graphics processor (a
     * SurfaceView, a TextureView, a WebView drawn in software) draws into it (meglerSoftware). A screen canvas over a bitmap
     * (checkPart's) never is.
     */
    public static final class ScreenCanvas extends Canvas {
        private int mViewW = -1, mViewH = -1, mScreenW = -1, mScreenH = -1;
        private boolean mFrames, mSoftware;

        ScreenCanvas(Bitmap b) { super(b); }
        /* One that records the window's frames (drawAll), of the screen's size. */
        ScreenCanvas() { super(); }

        /** A frame of the screen's size recorded from now on (megler.Gfx.frame hands it over). */
        void meglerFrame(int w, int h) {
            meglerRecordFrame(w, h);
            mScreenW = w;
            mScreenH = h;
            mFrames = true;
        }

        @Override public boolean isHardwareAccelerated() { return mFrames && !mSoftware && View.meglerViewLists(); }
        /** (The one checkPart draws the windows on whole has them too, or it would not be the screen's picture.) */
        @Override public boolean meglerShadows() { return !mSoftware && meglerNodeDamage(); }

        /** Whether the canvas says it is not hardware accelerated from now on; what it said before (RecordingCanvas's). */
        public boolean meglerSoftware(boolean on) {
            boolean was = mSoftware;
            mSoftware = on;
            return was;
        }

        @Override public int getWidth() { return mViewW >= 0 ? mViewW : mScreenW >= 0 ? mScreenW : super.getWidth(); }
        @Override public int getHeight() { return mViewH >= 0 ? mViewH : mScreenH >= 0 ? mScreenH : super.getHeight(); }

        /** The size said from now on; what was said before, for meglerViewSizeBack. */
        public long meglerViewSize(int w, int h) {
            long was = ((long) mViewW << 32) | (mViewH & 0xFFFFFFFFL);
            mViewW = w;
            mViewH = h;
            return was;
        }

        public void meglerViewSizeBack(long was) {
            mViewW = (int) (was >> 32);
            mViewH = (int) was;
        }
    }

    /** How far outside its bounds the window may draw (LayoutParams.setSurfaceInsets): what the shadow of a dialog or a popup needs. */
    private int surfaceInset() {
        Rect s = mLp.surfaceInsets;
        return Math.max((int) Math.ceil(mView.getZ() * 2), Math.max(Math.max(s.left, s.top), Math.max(s.right, s.bottom)));
    }
    private boolean drawn() { return !mRemoved && !mOwnerStopped && mView.getVisibility() == View.VISIBLE; }
    private static int at(Leaving l, int windows) { return Math.min(l.at, windows); }
    /** Every window, bottom first, into a canvas of the screen as it is clipped; whether any was drawn. */
    private static boolean drawWindows(Canvas c, ArrayList<ViewRoot> roots, int sw, int sh) {
        /* What is dimmed is so once, under the highest window that wants it and by as much as that one says, as Android has one
           layer for it (com.android.server.wm.Dimmer): a dialog over a dialog does not darken what is under both a second time. */
        boolean drew = false;
        /* (One that comes or goes has a part of it, and the highest of the others the rest. From the top down: how much is left to each.) */
        float rest = 1;
        final int n = roots.size();
        final float[] dims = new float[n];
        for (int i = n; i >= 0; i--) {
            for (int j = sLeaving.size() - 1; j >= 0; j--) if (at(sLeaving.get(j), n) == i && dims(sLeaving.get(j).window)) rest -= sLeaving.get(j).left * rest;
            if (i == n || !roots.get(i).drawn() || !dims(roots.get(i))) continue;
            dims[i] = roots.get(i).mCome * rest;
            rest -= dims[i];
        }
        for (int i = 0; i <= n; i++) {
            for (Leaving l : sLeaving) if (at(l, n) == i) { if (dims(l.window)) dim(c, l.window, l.left); drawLeaving(c, l); drew = true; }
            if (i == n) break;
            final ViewRoot r = roots.get(i);
            if (!r.drawn()) continue;
            if (dims[i] > 0) dim(c, r, dims[i]);
            int save = c.save(), out = r.surfaceInset();
            c.translate(r.mX, r.mY);
            if (r.mMoved != null) c.concat(r.mMoved.getMatrix());
            c.clipRect(-out, -out, r.mW + out, r.mH + out);
            final float alpha = r.mLp.alpha * (r.mMoved != null ? r.mMoved.getAlpha() : 1);
            /*
             * A window has a surface of its own on Android, and what it clears in that shows the windows under it. All are drawn into one picture here: one over others that clears or replaces has a layer
             * for a surface. That it does is known once it was drawn: then the picture is begun again.
             */
            final boolean over = drew, own = over && r.mReplaces;
            if (alpha < 1f || own) c.saveLayerAlpha(-out, -out, r.mW + out, r.mH + out, Math.round(Math.max(0, Math.min(1, alpha)) * 255));
            Canvas.sMeglerReplaced = false;
            r.mView.meglerWindowShadow(c, 1);
            drew = true;
            ScreenCanvas screen = c instanceof ScreenCanvas ? (ScreenCanvas) c : null;
            long was = screen != null ? screen.meglerViewSize(r.mW, r.mH) : 0;
            try {
                r.mView.meglerDrawScrolled(c);
            } catch (RuntimeException e) {
                android.util.Log.e("ViewRoot", "drawing the window threw", e);
            } finally {
                if (screen != null) screen.meglerViewSizeBack(was);
            }
            if (Canvas.sMeglerReplaced && !r.mReplaces) {
                r.replaces(over);
                if (over) {
                    c.restoreToCount(save);
                    c.drawColor(0, PorterDuff.Mode.CLEAR);
                    if (sDrawingPart) { fullRedraw("a window that takes away what is under it"); scheduleFrame(); }
                    return drawWindows(c, roots, sw, sh);
                }
            }
            c.restoreToCount(save);
        }
        if (drew) Drag.draw(c);
        // Developer options' Show taps (megler.PhoneSettings): the fingers on the screen, over every window, as Android's
        // input manager draws them
        if (drew && PhoneSettings.showTouches()) drawTouches(c);
        // and Pointer location's paths and numbers, as Android's PointerLocationView draws them
        if (drew && PhoneSettings.pointerLocation()) drawPointerLocation(c, sw, sh);
        return drew;
    }
    private static Paint sTouchFill, sTouchRing;
    private static final float[] sTouches = new float[32];
    private static void drawTouches(Canvas c) {
        int n = AppRunner.touchesNow(sTouches);
        if (n == 0) return;
        float r = 18 * Native.density();
        if (sTouchFill == null) {
            sTouchFill = new Paint(Paint.ANTI_ALIAS_FLAG);
            sTouchFill.setColor(0x80FFFFFF);
            sTouchRing = new Paint(Paint.ANTI_ALIAS_FLAG);
            sTouchRing.setStyle(Paint.Style.STROKE);
            sTouchRing.setColor(0xA0606060);
        }
        sTouchRing.setStrokeWidth(Math.max(1f, Native.density()));
        for (int i = 0; i < n; i++) {
            c.drawCircle(sTouches[2 * i], sTouches[2 * i + 1], r, sTouchFill);
            c.drawCircle(sTouches[2 * i], sTouches[2 * i + 1], r, sTouchRing);
        }
    }
    /** The fingers moved, came or went while Show taps is on: the next frame drawn whole (they lie over every window). */
    static void touchesChanged() {
        fullRedraw("Show taps");
        scheduleFrame();
    }

    /*
     * Developer options' Pointer location: each finger's path since the gesture began (a new gesture, the first finger down
     * again, starts them anew), the lines across the screen through each finger that is down, and a bar of numbers at the
     * top -- fingers down of the most, the first finger's X and Y, its velocity in pixels a millisecond, its pressure and
     * size -- as Android's PointerLocationView shows them.
     */
    private static final Object TRACE = new Object();
    private static final int TRACE_FINGERS = 10, TRACE_POINTS = 4096;
    private static final int[] sTraceIds = new int[TRACE_FINGERS], sTraceLen = new int[TRACE_FINGERS];
    private static final float[][] sTrace = new float[TRACE_FINGERS][];
    private static final boolean[] sTraceDown = new boolean[TRACE_FINGERS];
    private static int sTraces, sTraceMost;
    private static float sTraceVx, sTraceVy;
    private static long sTraceTime;
    private static Paint sTracePath, sTraceTarget, sTraceBar, sTraceText;

    /** A finger came down (phase 0), moved (1), went up (2) or was cancelled (3) while Pointer location is on (AppRunner.touch). */
    static void pointerTrace(int phase, int id, float x, float y, long now) {
        synchronized (TRACE) {
            int i = -1, down = 0;
            for (int k = 0; k < sTraces; k++) {
                if (sTraceIds[k] == id) i = k;
                if (sTraceDown[k]) down++;
            }
            if (phase == 0) {
                if (down == 0) { sTraces = 0; sTraceMost = 0; i = -1; sTraceVx = sTraceVy = 0; }
                if (i < 0) {
                    if (sTraces == TRACE_FINGERS) return;
                    i = sTraces++;
                    sTraceIds[i] = id;
                    sTraceLen[i] = 0;
                    if (sTrace[i] == null) sTrace[i] = new float[256];
                }
                sTraceDown[i] = true;
                sTraceMost = Math.max(sTraceMost, down + 1);
            } else if (i < 0) {
                return;
            }
            int n = sTraceLen[i];
            if (i == 0 && n >= 2 && now > sTraceTime) {
                sTraceVx = (x - sTrace[0][n - 2]) / (now - sTraceTime);
                sTraceVy = (y - sTrace[0][n - 1]) / (now - sTraceTime);
            }
            if (i == 0) sTraceTime = now;
            if (n + 2 > sTrace[i].length && sTrace[i].length < 2 * TRACE_POINTS) sTrace[i] = java.util.Arrays.copyOf(sTrace[i], sTrace[i].length * 2);
            if (n + 2 <= sTrace[i].length) {
                sTrace[i][n] = x;
                sTrace[i][n + 1] = y;
                sTraceLen[i] = n + 2;
            }
            if (phase >= 2) sTraceDown[i] = false;
        }
        fullRedraw("Pointer location");
        scheduleFrame();
    }

    private static void drawPointerLocation(Canvas c, int sw, int sh) {
        float d = Native.density();
        if (sTracePath == null) {
            sTracePath = new Paint(Paint.ANTI_ALIAS_FLAG);
            sTracePath.setColor(0xFF0060FF);
            sTraceTarget = new Paint();
            sTraceTarget.setColor(0xFF0000C0);
            sTraceBar = new Paint();
            sTraceBar.setColor(0x80FFFFFF);
            sTraceText = new Paint(Paint.ANTI_ALIAS_FLAG);
            sTraceText.setColor(0xFF000000);
        }
        sTracePath.setStrokeWidth(Math.max(1f, d));
        sTraceText.setTextSize(10 * d);
        String[] cells;
        synchronized (TRACE) {
            int down = 0;
            for (int k = 0; k < sTraces; k++) {
                float[] t = sTrace[k];
                int n = sTraceLen[k];
                for (int j = 2; j + 1 < n; j += 2) c.drawLine(t[j - 2], t[j - 1], t[j], t[j + 1], sTracePath);
                if (sTraceDown[k] && n >= 2) {
                    down++;
                    c.drawLine(0, t[n - 1], sw, t[n - 1], sTraceTarget);
                    c.drawLine(t[n - 2], 0, t[n - 2], sh, sTraceTarget);
                }
            }
            boolean first = sTraces > 0 && sTraceLen[0] >= 2;
            float x = first ? sTrace[0][sTraceLen[0] - 2] : 0, y = first ? sTrace[0][sTraceLen[0] - 1] : 0;
            cells = new String[] { "P: " + down + " / " + sTraceMost, first ? "X: " + String.format(java.util.Locale.ROOT, "%.1f", x) : "X: ",
                first ? "Y: " + String.format(java.util.Locale.ROOT, "%.1f", y) : "Y: ", String.format(java.util.Locale.ROOT, "Xv: %.3f", sTraceVx),
                String.format(java.util.Locale.ROOT, "Yv: %.3f", sTraceVy), first ? "Prs: 1.00" : "Prs: ", first ? "Size: 0.00" : "Size: " };
        }
        Paint.FontMetrics m = sTraceText.getFontMetrics();
        float h = m.descent - m.ascent + 2 * d, w = sw / (float) cells.length;
        for (int k = 0; k < cells.length; k++) {
            c.drawRect(k * w, 0, (k + 1) * w - d, h, sTraceBar);
            c.drawText(cells[k], k * w + d, d - m.ascent, sTraceText);
        }
    }

    /** Every window drawn again whole and every view recorded again (Developer options changed how views are drawn). */
    static void redrawEverything(String why) {
        for (ViewRoot r : new ArrayList<>(sRoots)) if (!r.mRemoved) invalidateTree(r.mView);
        fullRedraw(why);
        scheduleFrame();
    }
    private static void invalidateTree(View v) {
        if (v == null) return;
        v.invalidate();
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) invalidateTree(g.getChildAt(i));
        }
    }

    // ---- input
    /*
     * A window whose input native code took (Window.takeInputQueue, NativeActivity's) has the window's touches, keys and
     * other events put into its queue here, where they arrive, as ViewRootImpl's native input stages put them -- a key
     * before the views' pre-IME pass, the rest before the views. An event the app hands its views itself
     * (getDecorView().dispatchTouchEvent) goes to them, not into the queue: Unity on NativeActivity hands back so every
     * touch its native code read (megler.DecorView says more).
     */
    private boolean queueInput(android.view.InputEvent e) { return mView instanceof DecorView && ((DecorView) mView).meglerQueueInput(e); }
    // ---- for what is dragged from one view to another (Drag)
    private static float sTouchX, sTouchY;
    static float touchX() { return sTouchX; }
    static float touchY() { return sTouchY; }
    /** Whether a finger or a button is down, on some window. */
    static boolean touched() { return sTouchTarget != null && !sTouchTarget.mRemoved; }
    /** The window that had this one's touch hears that it is cancelled. */
    private static void cancelTouch(ViewRoot r) {
        if (r == null || sTouchTarget != r) return;
        sTouchTarget = null;
        final long now = android.os.SystemClock.uptimeMillis();
        final MotionEvent c = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, sTouchX - r.mX, sTouchY - r.mY, 0);
        c.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        r.mView.dispatchTouchEvent(c);
        c.recycle();
    }
    /** The window that had the mouse's hover hears that the pointer left it. */
    private static void hoverExit(ViewRoot r) {
        if (r == null) return;
        final long now = android.os.SystemClock.uptimeMillis();
        final MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_EXIT, 0, 0, 0);
        e.setSource(android.view.InputDevice.SOURCE_MOUSE);
        MotionEvent l = MotionEvent.obtain(e);
        l.offsetLocation(-r.mX, -r.mY);
        if (!r.mRemoved) r.mView.dispatchGenericMotionEvent(l);
        l.recycle();
        e.recycle();
    }
    private static void hoverGone(ViewRoot r) {
        if (sHovered != r) return;
        sHovered = null;
        hoverExit(r);
    }
    /** The finger is another's from now on: the window that had its touch hears that it is cancelled. */
    static void takeTouch() {
        final ViewRoot r = sTouchTarget;
        sTouchTarget = null;
        if (r == null || r.mRemoved) return;
        final long now = android.os.SystemClock.uptimeMillis();
        final MotionEvent c = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, sTouchX - r.mX, sTouchY - r.mY, 0);
        c.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        r.mView.dispatchTouchEvent(c);
        c.recycle();
    }
    static ArrayList<ViewRoot> windows() {
        final ArrayList<ViewRoot> all = new ArrayList<>();
        for (ViewRoot r : sRoots) if (r.drawn() && !r.mAttachPending) all.add(r);
        return all;
    }
    /** The highest window at a place of the screen that takes touches. */
    static ViewRoot windowAt(float x, float y) {
        for (int i = sRoots.size() - 1; i >= 0; i--) {
            final ViewRoot r = sRoots.get(i);
            if (r.drawn() && (r.mLp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0 && x >= r.mX && y >= r.mY && x < r.mX + r.mW && y < r.mY + r.mH) return r;
        }
        return null;
    }
    int leftOnScreen() { return mX; }
    int topOnScreen() { return mY; }
    boolean isAttached() { return !mRemoved && !mAttachPending; }
    /** A rectangle of the screen drawn again, whichever windows are there. */
    static void damage(RectF box) {
        for (ViewRoot r : sRoots) {
            if (!r.drawn()) continue;
            final RectF b = new RectF(box);
            b.offset(-r.mX, -r.mY);
            r.meglerDirty(b, null);
        }
    }
    /** A touch in screen coordinates, to the window it is for. */
    public static boolean dispatchTouch(MotionEvent e) {
        int am = e.getActionMasked();
        sTouchX = e.getRawX();
        sTouchY = e.getRawY();
        if (Drag.touch(e)) return true;
        if (am == MotionEvent.ACTION_DOWN) {
            View.meglerTooltipGoes(null);
            if (sTouchTarget != null) {
                // a new finger down while one is going on: the window that had it is told it is cancelled, as Android's input dispatcher does
                if (!sTouchTarget.mRemoved) {
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    c.offsetLocation(-sTouchTarget.mX, -sTouchTarget.mY);
                    if (!sTouchTarget.queueInput(c)) sTouchTarget.mView.dispatchTouchEvent(c);
                }
                sTouchTarget = null;
            }
        } else if (sTouchTarget == null || sTouchTarget.mRemoved) {
            // (A move or up whose window is gone is nobody's: it is not given to a window that never saw the down.)
            sTouchTarget = null;
            return false;
        }
        if (am == MotionEvent.ACTION_DOWN) {
            sTouchTarget = null;
            float x = e.getRawX(), y = e.getRawY();
            for (int i = sRoots.size() - 1; i >= 0; i--) {
                ViewRoot r = sRoots.get(i);
                if (r.mOwnerStopped || r.mView.getVisibility() != View.VISIBLE || (r.mLp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) continue;
                boolean inside = x >= r.mX && y >= r.mY && x < r.mX + r.mW && y < r.mY + r.mH;
                /* As Android's (WindowManager.LayoutParams.isModal): a window that takes no focus is not modal either, whatever
                   FLAG_NOT_TOUCH_MODAL says -- touches outside it go to the windows under it. */
                boolean modal = (r.mLp.flags & (WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)) == 0;
                if (inside || modal) {
                    if (!inside && (r.mLp.flags & WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) != 0) {
                        MotionEvent o = MotionEvent.obtain(e); o.setAction(MotionEvent.ACTION_OUTSIDE); o.offsetLocation(-r.mX, -r.mY);
                        r.mView.dispatchTouchEvent(o);
                    }
                    sTouchTarget = r;
                    break;
                }
                if ((r.mLp.flags & WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) != 0 && am == MotionEvent.ACTION_DOWN) {
                    MotionEvent o = MotionEvent.obtain(e); o.setAction(MotionEvent.ACTION_OUTSIDE); o.offsetLocation(-r.mX, -r.mY);
                    r.mView.dispatchTouchEvent(o);
                }
            }
            if (sTouchTarget == null) return false;
        }
        ViewRoot r = sTouchTarget;
        if (r == null) return false;
        if (am == MotionEvent.ACTION_DOWN) r.ensureTouchMode(true);
        MotionEvent l = MotionEvent.obtain(e);
        l.offsetLocation(-r.mX, -r.mY);
        boolean h = r.queueInput(l) || r.mView.dispatchTouchEvent(l);
        if (touchLog() && am != MotionEvent.ACTION_MOVE)
            android.util.Log.d("Touch", MotionEvent.actionToString(am) + " " + l.getX() + "," + l.getY() + " -> window " + r.mView.getClass().getName() + " at " + r.mX + "," + r.mY + " " + r.mW + "x" + r.mH + ": " + (h ? "handled" : "not handled") + ", under it " + deepest(r.mView, l.getX(), l.getY()));
        if (am == MotionEvent.ACTION_UP || am == MotionEvent.ACTION_CANCEL) sTouchTarget = null;
        return h;
    }
    public static boolean dispatchKey(KeyEvent e) {
        View.meglerTooltipGoes(e);
        for (int i = sRoots.size() - 1; i >= 0; i--) {
            ViewRoot r = sRoots.get(i);
            if (!r.focusable() || r.mOwnerStopped || r.mView.getVisibility() != View.VISIBLE) continue;
            if (r.queueInput(e)) return true;
            r.unhandledKeyBegins(e);
            if (r.mView.dispatchKeyEventPreIme(e)) return true;
            return r.key(e);
        }
        return false;
    }
    /** A key the keyboard sends (an InputConnection's, an editor action's Enter), after what the app's thread has to do now. */
    public void keyFromIme(final KeyEvent e) {
        sImeKeys.add(() -> {
            if (mRemoved) return;
            unhandledKeyBegins(e);
            key((e.getFlags() & KeyEvent.FLAG_FROM_SYSTEM) != 0 ? KeyEvent.changeFlags(e, e.getFlags() & ~KeyEvent.FLAG_FROM_SYSTEM) : e);
        });
        android.os.Message m = android.os.Message.obtain(mainHandler(), ViewRoot::imeKeysNow);
        m.setAsynchronous(true);
        mainHandler().sendMessage(m);
    }
    private static final java.util.concurrent.ConcurrentLinkedQueue<Runnable> sImeKeys = new java.util.concurrent.ConcurrentLinkedQueue<>();
    /** Those sent so far, in a turn of their own; before what the user does next (AppRunner.deliver), whatever is waiting for the thread. */
    static void imeKeysNow() { for (Runnable r; (r = sImeKeys.poll()) != null; ) r.run(); }
    /*
     * A key after the input method, as ViewRootImpl's stages take it on: out of the touch mode with the first that moves the focus
     * (which is all it does if the focus is shown for it) or types; to the views; to the listeners for keys no view took; as a
     * shortcut; and on to move the focus.
     */
    private boolean key(KeyEvent e) {
        final int code = e.getKeyCode();
        final boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BACK && mView instanceof DecorView) {
            final android.view.Window w = ((DecorView) mView).getWindowMegler();
            if (w != null && w.meglerDispatchBackKey(e)) return true;
        }
        if (sTouchMode && (down || e.getAction() == KeyEvent.ACTION_MULTIPLE) && (e.getFlags() & KeyEvent.FLAG_KEEP_TOUCH_MODE) == 0) {
            if (e.hasNoModifiers() && movesFocus(code)) { if (ensureTouchMode(false)) return true; }
            else if (e.getUnicodeChar() > 0) ensureTouchMode(false);
        }
        if (unhandledKeyHeld(e)) return true;
        if (mView.dispatchKeyEvent(e)) return true;
        if (mRemoved) return false;
        if (dispatchUnhandledKeyEvent(e)) return true;
        if (!down) return false;
        int group = 0;
        if (code == KeyEvent.KEYCODE_TAB) {
            if (e.hasModifiers(KeyEvent.META_CTRL_ON)) group = View.FOCUS_FORWARD;
            else if (e.hasModifiers(KeyEvent.META_CTRL_ON | KeyEvent.META_SHIFT_ON)) group = View.FOCUS_BACKWARD;
        }
        if (group == 0 && !e.hasNoModifiers() && e.getRepeatCount() == 0 && !KeyEvent.isModifierKey(code)) {
            if (mView.dispatchKeyShortcutEvent(e)) return true;
            if (mRemoved) return false;
        }
        return group != 0 ? toGroup(group) : moveFocus(e);
    }
    private static boolean movesFocus(int code) {
        switch (code) {
        case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
        case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_PAGE_UP: case KeyEvent.KEYCODE_PAGE_DOWN: case KeyEvent.KEYCODE_MOVE_HOME:
        case KeyEvent.KEYCODE_MOVE_END: case KeyEvent.KEYCODE_TAB: case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_ENTER: return true;
        default: return false;
        }
    }
    private boolean moveFocus(KeyEvent e) {
        int dir = 0;
        if (e.hasNoModifiers()) switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: dir = View.FOCUS_LEFT; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: dir = View.FOCUS_RIGHT; break;
            case KeyEvent.KEYCODE_DPAD_UP: dir = View.FOCUS_UP; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: dir = View.FOCUS_DOWN; break;
            case KeyEvent.KEYCODE_TAB: dir = View.FOCUS_FORWARD; break;
            default: break;
        } else if (e.getKeyCode() == KeyEvent.KEYCODE_TAB && e.hasModifiers(KeyEvent.META_SHIFT_ON)) dir = View.FOCUS_BACKWARD;
        if (dir == 0) return false;
        final View f = mView.findFocus();
        if (f == null) return mView.restoreDefaultFocus();
        final View next = f.focusSearch(dir);
        if (next != null && next != f) {
            /* (Where it comes from, in the next one's coordinates: a group gives it to its child nearest to there.) */
            Rect from = new Rect();
            f.getFocusedRect(from);
            if (mView instanceof ViewGroup) {
                ((ViewGroup) mView).offsetDescendantRectToMyCoords(f, from);
                ((ViewGroup) mView).offsetRectIntoDescendantCoords(next, from);
            }
            if (next.requestFocus(dir, from)) return true;
        }
        /* (Nowhere to go: the views may do something with it yet -- a pager turns its page.) */
        return mView.dispatchUnhandledMove(f, dir);
    }
    /* Ctrl+Tab: the next group for the keyboard gets the focus, the views that are in none of them as one more. */
    private boolean toGroup(int dir) {
        final View f = mView.findFocus();
        if (f == null && mView.restoreDefaultFocus()) return true;
        View group = f != null ? f.keyboardNavigationClusterSearch(null, dir) : keyboardNavigationClusterSearch(null, dir);
        if (group != null && group.isRootNamespace()) {
            if (group.restoreFocusNotInCluster()) return true;
            group = keyboardNavigationClusterSearch(null, dir);
        }
        return group != null && group.restoreFocusInCluster(View.FOCUS_DOWN);
    }
    /*
     * The listeners for keys no view took (View.addOnUnhandledKeyEventListener), as ViewRootImpl's UnhandledKeyManager keeps them:
     * asked once for each key, before the activity's onKeyDown (DecorView.superDispatchKeyEvent) or, in a window without one, here;
     * the view that took a key down has its repeats and its end before all others.
     */
    private boolean mUnhandledAsked = true;
    private final android.util.SparseArray<java.lang.ref.WeakReference<View>> mUnhandledHeld = new android.util.SparseArray<>();
    private java.lang.ref.WeakReference<View> mUnhandledTo;
    private void unhandledKeyBegins(KeyEvent e) {
        mUnhandledTo = null;
        if (e.getAction() != KeyEvent.ACTION_UP) return;
        int i = mUnhandledHeld.indexOfKey(e.getKeyCode());
        if (i >= 0) { mUnhandledTo = mUnhandledHeld.valueAt(i); mUnhandledHeld.removeAt(i); }
    }
    private boolean unhandledKeyHeld(KeyEvent e) {
        mUnhandledAsked = false;
        if (mUnhandledTo == null) mUnhandledTo = mUnhandledHeld.get(e.getKeyCode());
        if (mUnhandledTo == null) return false;
        View v = mUnhandledTo.get();
        if (e.getAction() == KeyEvent.ACTION_UP) mUnhandledTo = null;
        if (v != null && v.isAttachedToWindow()) v.meglerUnhandledKeyHere(e);
        return true;
    }
    public boolean dispatchUnhandledKeyEvent(KeyEvent e) {
        if (mUnhandledAsked) return false;
        mUnhandledAsked = true;
        View took = mView.meglerUnhandledKey(e);
        if (took != null && e.getAction() == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(e.getKeyCode())) mUnhandledHeld.put(e.getKeyCode(), new java.lang.ref.WeakReference<>(took));
        return took != null;
    }
    /*
     * The mouse pointer's shape over the app's window: what the view under it says, from its window's root down (View.onResolvePointerIcon), as Android's ViewRootImpl
     * asks at each of the mouse's moves; told to the shell as it changes (megler_system_host.pointer). And asked again where the mouse is as a view is given another
     * shape: Chromium's WebView has the shape of what the page shows there -- a hand over a link, a beam over text -- set on itself some time after the move.
     */
    private static int sPointer = android.view.PointerIcon.TYPE_DEFAULT;
    private static boolean sPointing;
    private static native void nativePointer(int shape);
    static void pointerMoved(MotionEvent e) {
        if (sPointing) return;
        sPointing = true;
        try {
            int shape = android.view.PointerIcon.TYPE_DEFAULT;
            final float x = e.getRawX(), y = e.getRawY();
            final ViewRoot r = pointed(x, y);
            if (r != null && r.holds(x, y)) {
                final MotionEvent l = MotionEvent.obtain(e);
                l.offsetLocation(-r.mX, -r.mY);
                final android.view.PointerIcon p = r.mView.onResolvePointerIcon(l, 0);
                l.recycle();
                if (p != null) shape = p.getType();
            }
            /* (A picture of the app's own: Windows is given none, and has an arrow.) */
            if (shape != android.view.PointerIcon.TYPE_NULL && shape < android.view.PointerIcon.TYPE_ARROW) shape = android.view.PointerIcon.TYPE_ARROW;
            if (shape == sPointer) return;
            sPointer = shape;
            nativePointer(shape);
        } finally { sPointing = false; }
    }
    /** A view has been given another shape: asked again once what gives it is done, as Android's window manager has the window's next event ask. */
    public static void pointerAgain() {
        if (sPointerAsked) return;
        sPointerAsked = true;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { sPointerAsked = false; AppRunner.pointerAgain(); });
    }
    private static boolean sPointerAsked;
    /* The window a pointer at (x, y) of the screen is for: the top one there that takes touches, or one that takes all there are (modal). */
    private static ViewRoot pointed(float x, float y) {
        for (int i = sRoots.size() - 1; i >= 0; i--) {
            final ViewRoot r = sRoots.get(i);
            if (r.mOwnerStopped || r.mView.getVisibility() != View.VISIBLE || (r.mLp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) continue;
            if (r.holds(x, y) || (r.mLp.flags & (WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)) == 0) return r;
        }
        return null;
    }
    private boolean holds(float x, float y) { return x >= mX && y >= mY && x < mX + mW && y < mY + mH; }
    /*
     * An event that is not a touch: a pointer's (a mouse hovering, its wheel, its buttons) to the window under it that takes
     * touches -- a toast's does not, and one on top took the mouse's every event before -- as Android's InputDispatcher finds
     * a touched window; any other (a joystick's, a game controller's sticks) to the window keys go to, its focused view's.
     */
    public static boolean dispatchGeneric(MotionEvent e) {
        ViewRoot r = null;
        final boolean pointer = e.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER);
        if (pointer) {
            r = pointed(e.getRawX(), e.getRawY());
            if (r != sHovered) {
                final ViewRoot old = sHovered;
                sHovered = r;
                if (old != null) hoverExit(old);
            }
            if (r != null && e.getActionMasked() == MotionEvent.ACTION_SCROLL) r.ensureTouchMode(true);
        } else for (int i = sRoots.size() - 1; r == null && i >= 0; i--) {
            final ViewRoot w = sRoots.get(i);
            if (!w.mOwnerStopped && w.mView.getVisibility() == View.VISIBLE && w.focusable()) r = w;
        }
        if (r == null) return false;
        MotionEvent l = MotionEvent.obtain(e);
        l.offsetLocation(-r.mX, -r.mY);
        final boolean handled = r.queueInput(l) || r.mView.dispatchGenericMotionEvent(l);
        if (pointer && e.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT && sHovered == r) sHovered = null;
        return handled;
    }
    private static android.app.Activity activityOf(android.content.Context c) {
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof android.app.Activity) return (android.app.Activity) c;
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return null;
    }
    /* Each touch's window and where in it (not the moves): the tests' TL_TOUCH_LOG, or the flag trace-input, whose lines from the core
       say what the shell gave and what an app's native code took from its input queue (ndk/mg_ndk.c). */
    private static int sTouchLog = -1;
    private static boolean touchLog() {
        if (sTouchLog < 0) sTouchLog = System.getenv("TL_TOUCH_LOG") != null || Native.flag("trace-input") ? 1 : 0;
        return sTouchLog > 0;
    }
    private static String deepest(View v, float x, float y) {
        String path = v.getClass().getSimpleName();
        while (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            View hit = null;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View c = g.getChildAt(i);
                if (c.getVisibility() != View.VISIBLE) continue;
                float cx = x + g.getScrollX() - c.getLeft(), cy = y + g.getScrollY() - c.getTop();
                if (cx >= 0 && cy >= 0 && cx < c.getWidth() && cy < c.getHeight()) { hit = c; x = cx; y = cy; break; }
            }
            if (hit == null) break;
            v = hit;
            path += " > " + v.getClass().getSimpleName() + (v.isClickable() ? "*" : "");
        }
        return path;
    }

    /** The window touches go to: the top one that takes them (a toast does not). */
    public static ViewRoot topTouchable() {
        for (int i = sRoots.size() - 1; i >= 0; i--) if ((sRoots.get(i).mLp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0 && !sRoots.get(i).mOwnerStopped) return sRoots.get(i);
        return null;
    }
    public static ViewRoot top() {
        for (int i = sRoots.size() - 1; i >= 0; i--) if (!sRoots.get(i).mOwnerStopped) return sRoots.get(i);
        return null;
    }
    /** The window keys go to (dispatchKey's): not a toast nor a floating button over it, which take none. */
    static ViewRoot keyWindow() {
        for (int i = sRoots.size() - 1; i >= 0; i--) {
            ViewRoot r = sRoots.get(i);
            if (r.focusable() && !r.mOwnerStopped && r.mView.getVisibility() == View.VISIBLE) return r;
        }
        return null;
    }
    /** The focused view of that window, or null: what megler.InputMethods names in the log. */
    public static View keyFocus() {
        final ViewRoot r = keyWindow();
        return r == null ? null : r.mFocused;
    }

    // ---- ViewParent (the root of a window has no parent view)
    public boolean isLayoutRequested() { return mLayoutRequested; }
    public void requestTransparentRegion(View child) {}
    public void invalidateChild(View child, Rect r) { scheduleFrame(); }
    public ViewParent invalidateChildInParent(int[] loc, Rect r) { scheduleFrame(); return null; }
    public ViewParent getParent() { return null; }
    public void requestChildFocus(View child, View focused) { checkFocus(); }
    public void recomputeViewAttributes(View child) {}
    public void clearChildFocus(View child) { checkFocus(); }
    public boolean getChildVisibleRect(View child, Rect r, Point offset) { return r.intersect(0, 0, mW, mH); }
    public View focusSearch(View v, int dir) { return mView instanceof ViewGroup ? android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) mView, v, dir) : null; }
    public View keyboardNavigationClusterSearch(View cluster, int dir) { return android.view.FocusFinder.getInstance().findNextKeyboardNavigationCluster(mView, cluster, dir); }
    public void bringChildToFront(View child) {}
    public void focusableViewAvailable(View v) {
        if (!mView.hasFocus()) { if (assignsFocus()) v.requestFocus(); return; }
        /* (A group that has it until something in it can: that one.) */
        View f = mView.findFocus();
        if (!(f instanceof ViewGroup) || ((ViewGroup) f).getDescendantFocusability() != ViewGroup.FOCUS_AFTER_DESCENDANTS) return;
        boolean in = v == f;
        for (ViewParent p = v.getParent(); p != null && !in; p = p.getParent()) in = p == f;
        if (in) v.requestFocus();
    }
    public boolean showContextMenuForChild(View original) { return false; }
    public void createContextMenu(ContextMenu menu) {}
    public ActionMode startActionModeForChild(View original, ActionMode.Callback cb) { return null; }
    public void childDrawableStateChanged(View child) {}
    public void requestDisallowInterceptTouchEvent(boolean d) {}
    public boolean requestChildRectangleOnScreen(View child, Rect r, boolean immediate) { return false; }
    public boolean requestSendAccessibilityEvent(View child, android.view.accessibility.AccessibilityEvent e) { return false; }
    public void childHasTransientStateChanged(View child, boolean has) {}
    public void requestFitSystemWindows() { requestApplyInsets(); }
    public ViewParent getParentForAccessibility() { return null; }
    public void notifySubtreeAccessibilityStateChanged(View child, View source, int type) {}
    public boolean canResolveLayoutDirection() { return true; }
    public boolean isLayoutDirectionResolved() { return true; }
    public int getLayoutDirection() { return View.LAYOUT_DIRECTION_LTR; }
    public boolean canResolveTextDirection() { return true; }
    public boolean isTextDirectionResolved() { return true; }
    public int getTextDirection() { return View.TEXT_DIRECTION_FIRST_STRONG; }
    public boolean canResolveTextAlignment() { return true; }
    public boolean isTextAlignmentResolved() { return true; }
    public int getTextAlignment() { return View.TEXT_ALIGNMENT_GRAVITY; }
    public boolean onStartNestedScroll(View child, View target, int axes) { return false; }
    public void onNestedScrollAccepted(View child, View target, int axes) {}
    public void onStopNestedScroll(View target) {}
    public void onNestedScroll(View target, int dxc, int dyc, int dxu, int dyu) {}
    public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) {}
    public boolean onNestedFling(View target, float vx, float vy, boolean consumed) { return false; }
    public boolean onNestedPreFling(View target, float vx, float vy) { return false; }
    public boolean onNestedPrePerformAccessibilityAction(View target, int action, android.os.Bundle args) { return false; }
}

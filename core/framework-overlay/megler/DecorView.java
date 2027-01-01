// Overlay of core/framework/src/megler/DecorView.java (tools/build-framework.sh).
// It differs in dispatchApplyWindowInsets: the content stack's margins are set only while the stack is still the decor's
// own child with the decor's (FrameLayout) layout parameters. An app may take the decor's content out and put it in a view
// of its own, and that view in the decor -- the old way to put a navigation drawer over the whole window, the action bar
// included, which VK mp3 mod does with a DrawerLayout. Android's decor then leaves that content alone. The original cast
// the stack's parameters to FrameLayout.LayoutParams whatever they were, and VK ended at its first layout after its sign-in
// with "DrawerLayout$LayoutParams cannot be cast to FrameLayout$LayoutParams" (package 271).
//
// And in the window's WindowInsetsController: the status and navigation bars it hides and shows, and the bars' appearance,
// are kept here (meglerHiddenBars, meglerAppearance), by the controller of the attached window (megler.ViewRoot's) and by one of
// the decor's own before that (Android's PendingInsetsController), so that what an app asks in onCreate counts; megler.ViewRoot
// tells the shell which bars to hide. The original's controller before attach did nothing.
//
// And the insets it gives its content when it keeps the content off both bars still reach every view of it, consumed
// (WindowInsets.meglerToChildren), as they did before consumed insets ended their dispatch (WindowInsets, overlaid): the
// content's own listeners are told of the window's insets with nothing left in them.
//
// And in what the content frame is told of the window's height (makeContent): in a window without a title bar the frame
// fills what the stack has left, with no weight, as the content of Android's screen_simple layout does. The original gave
// it height 0 and weight 1 in every window. That is the same in a window of a set size; in one that wraps its content, a
// dialog, LinearLayout measures a weighted child twice: as tall as it likes within the screen, and then again at exactly
// the height it answered. Android's dialogs without a window title (every AlertDialog, and an app's own with
// windowNoTitle) are never told "exactly": their content hears "at most the screen" and nothing else. Telegram's own
// AlertDialog counts on that. Its container measures the title's frame and the row of buttons with the height it was
// itself given, so told "exactly 337" it made each of the two 337 pixels high, itself 787, and the message and the
// buttons lay below the window's 337: "Log out?" was a title on an empty card that could not be answered.
//
// And in the theme's windowBackgroundFallback (draw, backgroundFallback): a window without a background has it drawn where
// its content does not reach -- the status bar's strip the content is kept off, the navigation bar's -- as Android's
// DecorView does (BackgroundFallback); the framework's themes make it ?attr/colorBackground. YouTube takes its window's
// background away once it has started and makes the status bar's colour transparent, and its status bar was black here
// (with the dark icons of a light status bar on it), where Android shows its page's colour.
//
// And in a window whose input is taken (Window.takeInputQueue, NativeActivity's): its touches and keys go into the queue
// native code reads (Window.meglerTakenInput) instead of to the callback and the views, and the queue is made when the
// window is added and goes when it is removed (Window.meglerAttached, meglerDetached), as ViewRootImpl has it. An app on
// top of NativeActivity, run by the Java driver since issue #23 (KOReader), reads all its input so. The input is put
// there where the window's input arrives (megler.ViewRoot.dispatchTouch, dispatchKey, dispatchGeneric: ViewRootImpl's
// input stages), not in this view's dispatchTouchEvent: an event the app itself hands the decor goes to the callback and
// the views, as Android's DecorView does. Unity 4 and 5 on NativeActivity (ForwardNativeEventsToDalvik) hand every touch
// its native code read back to getWindow().getDecorView().dispatchTouchEvent; put into the queue again, each came round
// for ever, and CLARC (com.GoldenTricycle.ClarcPrem) froze after a few steps, its main thread and the engine's passing
// thousands of touches a second.
//
// And the window's action modes (megler.ActionModes): started by a view of it, asked of its callback first; the contextual bar takes
// the action bar's place, or lies above the content or over it (meglerActionModeBar); the back key ends that one first.
//
// And getBackground is the window's own background, as Android's decor has it: the outline a raised window's shadow is made of.
//
// Everything else is the original's, unchanged.
package megler;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A window's decor: the window background, the status and navigation bar areas (painted in their colours unless the app draws there
 * itself), an action bar when the theme has one, and the content frame (android.R.id.content). Its events go to the window's callback.
 */
public final class DecorView extends FrameLayout {
    private final Window mWindow;
    private Drawable mBackground;
    private LinearLayout mStack;
    private FrameLayout mContent;
    private android.widget.Toolbar mTitle;
    // (The title bar of the themes before Holo: its frame, and its text unless the title is the app's own.)
    private FrameLayout mTitleFrame;
    private TextView mPlainTitle;
    private View mActionBar;
    private int mInsetTop, mInsetBottom, mInsetLeft, mInsetRight;
    private final Paint mBarPaint = new Paint();
    private static WindowInsetsController sFallback;
    private TypedValue mMinWidthMajor, mMinWidthMinor;
    private static TypedValue copy(TypedValue v) { if (v == null) return null; TypedValue c = new TypedValue(); c.type = v.type; c.data = v.data; return c; }

    public DecorView(Context c, Window w) {
        super(c);
        mWindow = w;
        setWillNotDraw(false);
        /* As PhoneWindow sets its decor: the focus is for what is in it, and is looked for within it. */
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        setIsRootNamespace(true);
        TypedArray a = c.obtainStyledAttributes(S.Window);
        if (a.getBoolean(S.Window_windowCloseOnTouchOutside, false)) w.setCloseOnTouchOutsideIfNotSet(true);
        mMinWidthMajor = copy(a.peekValue(S.Window_windowMinWidthMajor));
        mMinWidthMinor = copy(a.peekValue(S.Window_windowMinWidthMinor));
        a.recycle();
    }
    @Override public android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcher() { return mWindow.getOnBackInvokedDispatcher(); }
    @Override public android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcherForChild(View child, View requester) { return mWindow.getOnBackInvokedDispatcher(); }
    public static WindowInsetsController fallbackInsetsController() {
        if (sFallback == null) sFallback = new WindowInsetsController() {
            public void show(int t) {} public void hide(int t) {} public void setSystemBarsAppearance(int a, int m) {} public int getSystemBarsAppearance() { return 0; }
            public void setSystemBarsBehavior(int b) {} public int getSystemBarsBehavior() { return 0; }
        };
        return sFallback;
    }
    /** The window's controller, before the decor is attached too (Android's PendingInsetsController): what it hides is kept here. */
    @Override public WindowInsetsController getWindowInsetsController() {
        WindowInsetsController c = super.getWindowInsetsController();
        if (c != null) return c;
        if (mPending == null) mPending = new WindowInsetsController() {
            public void show(int t) { meglerHideBars(t, false); } public void hide(int t) { meglerHideBars(t, true); }
            public void setSystemBarsAppearance(int a, int m) { meglerSetAppearance(a, m); } public int getSystemBarsAppearance() { return mAppearance; }
            public void setSystemBarsBehavior(int b) { meglerSetBehavior(b); } public int getSystemBarsBehavior() { return meglerBehavior(); }
        };
        return mPending;
    }
    /*
     * The phone's bars as the window's WindowInsetsController asks for them: the status and navigation bars it hid
     * (WindowInsets.Type bits) and its bars' appearance (APPEARANCE_LIGHT_STATUS_BARS). Kept by the decor, which is there
     * before the window is attached; megler.ViewRoot tells the shell (Native.systemBars) at its next frame.
     */
    private int mHiddenBars, mAppearance, mBehavior;
    private WindowInsetsController mPending;
    public int meglerHiddenBars() { return mHiddenBars; }
    public int meglerAppearance() { return mAppearance; }
    public int meglerBehavior() { return mBehavior; }
    public void meglerSetBehavior(int b) { mBehavior = b; }
    /* (Bars hidden or shown as they are already, and the appearance the window has, change nothing, as Android's
       InsetsController leaves them: here each call made the window's insets new and laid it out again, and a controller that
       says them again as the insets come laid the window out at every frame -- see ViewRoot.systemUiChanged.) */
    public void meglerHideBars(int types, boolean hide) {
        int bars = types & (WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
        if (bars == 0) return;
        int hidden = hide ? mHiddenBars | bars : mHiddenBars & ~bars;
        if (hidden == mHiddenBars) return;
        mHiddenBars = hidden;
        requestApplyInsets();
    }
    public void meglerSetAppearance(int a, int mask) {
        int appearance = (mAppearance & ~mask) | (a & mask);
        if (appearance == mAppearance) return;
        mAppearance = appearance;
        requestApplyInsets();
    }
    /** The window background; its padding (a Material dialog's InsetDrawable: the card inset from the window's edges) keeps the
     *  content inside it, as View.setBackground does on Android. */
    public void setWindowBackground(Drawable d) {
        /* (The same drawable again: nothing, as View.setBackground on Android; one that changes says so itself, invalidateDrawable.) */
        if (d == mBackground) return;
        mBackground = d;
        Rect p = new Rect();
        if (d != null) { d.setCallback(this); if (!d.getPadding(p)) p.setEmpty(); }
        setPadding(p.left, p.top, p.right, p.bottom);
        invalidate();
        requestLayout();
    }
    /** The window's, as Android's: a dialog's shadow is of this one's outline. */
    @Override public Drawable getBackground() { return mBackground != null ? mBackground : super.getBackground(); }
    @Override protected boolean verifyDrawable(Drawable who) { return who == mBackground || super.verifyDrawable(who); }
    /*
     * The whole window asked to be drawn again: the 50th time, the 100th, 200th, 400th and 800th said with who asked, in the
     * log (MeglerViews) -- past the window's setting up, which asks a few times -- since a decor that asks so in every frame
     * has the whole screen drawn in every frame.
     */
    private static int sWholeAsked;
    @Override public void invalidate() {
        int n = ++sWholeAsked;
        if (n == 50 || n == 100 || n == 200 || n == 400 || n == 800)
            android.util.Log.i("MeglerViews", "the whole window asked to be drawn again, the " + n + "th time, by", new Throwable());
        super.invalidate();
    }
    /** A bar's colour changed (Window.setStatusBarColor, setNavigationBarColor): the strip draw paints it over, when there is one. */
    public void meglerBarChanged(boolean status) {
        if (status) {
            if (mInsetTop > 0) invalidate(0, 0, getWidth(), mInsetTop);
        } else if (mInsetBottom > 0) {
            invalidate(0, getHeight() - mInsetBottom, getWidth(), getHeight());
        }
    }

    /** The views between the decor and the content: an action bar when asked for, then the content frame. */
    public FrameLayout makeContent(boolean actionBar, CharSequence title) { return makeContent(actionBar, false, false, title); }

    /**
     * The same, or with the title bar of the themes before Holo (titleBar: a window with neither windowNoTitle nor
     * windowActionBar), as Android's screen_title layout: the title (android:id/title) in a frame of the theme's
     * windowTitleSize and windowTitleBackgroundStyle. With FEATURE_CUSTOM_TITLE (customTitle) the frame is empty, as
     * screen_custom_title's (android:id/title_container), for the app's layout (Window.setFeatureInt). App Inventor's apps
     * hide the title by the title's parent, and without one they stopped at their start (NullPointerException in
     * Form.TitleVisible).
     */
    public FrameLayout makeContent(boolean actionBar, boolean titleBar, boolean customTitle, CharSequence title) {
        Context c = getContext();
        mStack = actionBar && mWindow.hasFeature(Window.FEATURE_ACTION_BAR_OVERLAY) ? new Overlaid(c) : new LinearLayout(c);
        mStack.setOrientation(LinearLayout.VERTICAL);
        if (!actionBar && (titleBar || customTitle)) {
            TypedValue v = new TypedValue();
            int h = c.getTheme().resolveAttribute(android.R.attr.windowTitleSize, v, true) && v.type == TypedValue.TYPE_DIMENSION
                ? TypedValue.complexToDimensionPixelSize(v.data, getResources().getDisplayMetrics()) : (int) (25 * Native.density());
            int frameStyle = c.getTheme().resolveAttribute(android.R.attr.windowTitleBackgroundStyle, v, true) ? v.resourceId : 0;
            mTitleFrame = new FrameLayout(c, null, 0, frameStyle);
            if (customTitle) {
                mTitleFrame.setId(megler.IR.id.title_container);
            } else {
                int textStyle = c.getTheme().resolveAttribute(android.R.attr.windowTitleStyle, v, true) ? v.resourceId : 0;
                mPlainTitle = new TextView(c, null, 0, textStyle);
                mPlainTitle.setId(android.R.id.title);
                mPlainTitle.setBackground(null);
                mPlainTitle.setGravity(Gravity.CENTER_VERTICAL);
                mPlainTitle.setSingleLine(true);
                mPlainTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
                mPlainTitle.setText(title != null ? title : "");
                mTitleFrame.addView(mPlainTitle, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            mStack.addView(mTitleFrame, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, h));
        }
        if (actionBar) {
            TypedValue v = new TypedValue();
            int h = c.getTheme().resolveAttribute(android.R.attr.actionBarSize, v, true) ? TypedValue.complexToDimensionPixelSize(v.data, getResources().getDisplayMetrics()) : (int) (56 * Native.density());
            /* In the theme's words, as Android's screen_toolbar has it: a Toolbar in the theme of the bar (actionBarTheme) and on the background of its style (actionBarStyle), which an
               app gives its own as a rule; with the platform's id (apps find it by android:id/action_bar). Megler's bar was of the theme's main colour whatever the style said. */
            final int over = c.getTheme().resolveAttribute(android.R.attr.actionBarTheme, v, true) ? v.resourceId : 0;
            final Context tc = over != 0 ? new android.view.ContextThemeWrapper(c, over) : c;
            mTitle = new android.widget.Toolbar(tc);
            mTitle.setId(com.android.internal.R.id.action_bar);
            android.content.res.TypedArray s = tc.obtainStyledAttributes(null, new int[] { android.R.attr.background, android.R.attr.titleTextStyle, android.R.attr.elevation }, android.R.attr.actionBarStyle, 0);
            Drawable under = null;
            try { under = s.getDrawable(0); } catch (RuntimeException e) { /* one that cannot be made */ }
            final int bg = c.getTheme().resolveAttribute(android.R.attr.colorPrimary, v, true) && v.type >= TypedValue.TYPE_FIRST_INT ? v.data : 0xFF212121;
            mTitle.setBackground(under != null ? under : new android.graphics.drawable.ColorDrawable(bg));
            if (s.getResourceId(1, 0) == 0) mTitle.setTitleTextColor(Color.luminance(bg) > 0.5f ? 0xDE000000 : 0xFFFFFFFF);
            /* As high as the theme's action bar stands, whose shadow lies on the content (Android's WindowDecorActionBar). */
            mTitle.setElevation(s.getDimensionPixelSize(2, 0));
            s.recycle();
            mOldBar = !c.getTheme().resolveAttribute(com.android.internal.R.attr.windowActionBarFullscreenDecorLayout, v, true) || v.resourceId != com.android.internal.R.layout.screen_toolbar;
            mTitle.setMinimumHeight(h);
            mTitle.setTitle(title != null ? title : "");
            mActionBar = mTitle;
            mStack.addView(mTitle, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, mOldBar ? h : LayoutParams.WRAP_CONTENT));
        }
        mContent = new FrameLayout(c) {
            @Override public void onViewAdded(View child) { super.onViewAdded(child); traceContent("added", child); }
            @Override public void onViewRemoved(View child) { super.onViewRemoved(child); traceContent("taken away", child); }
        };
        mContent.setId(android.R.id.content);
        /* Under a title bar the frame takes what is left by its weight, as screen_title's content (height 0, weight 1).
           Without one it is screen_simple's: match_parent and no weight, which as the stack's last child is the same room
           (what the bar and the tabs above it left), but told as the window was told its own -- "exactly" in a window
           of a set size, "at most" in one that wraps its content, and then not measured a second time (see the top). */
        boolean weighted = !actionBar && (titleBar || customTitle);
        mStack.addView(mContent, weighted ? new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
                                          : new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(mStack, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        return mContent;
    }
    /**
     * The bar and its tabs over the content, which has the window from its top on (windowActionBarOverlay, FEATURE_ACTION_BAR_OVERLAY; Android's ActionBarOverlayLayout in its overlay
     * mode): a picture or a film with a bar on it that comes and goes. A content that keeps itself off the system's bars (fitsSystemWindows) hears of this one as a part of theirs.
     */
    private final class Overlaid extends LinearLayout {
        private WindowInsets mInsets;
        private int mAbove, mStood;
        Overlaid(Context c) { super(c); setChildrenDrawingOrderEnabled(true); }
        /* (The content first, then what lies on it; the touches go the other way round.) */
        @Override protected int getChildDrawingOrder(int count, int i) {
            final int content = indexOfChild(mContent);
            return content < 0 ? i : i == 0 ? content : i <= content ? i - 1 : i;
        }
        @Override protected void onMeasure(int ws, int hs) {
            int above = 0, off = mInsets != null ? mInsets.getSystemWindowInsetTop() : 0;
            for (int i = 0; i < getChildCount(); i++) {
                final View v = getChildAt(i);
                if (v == mContent) break;
                if (v.getVisibility() == GONE) continue;
                /* (Where the window goes under the system's bars, the bar itself does not.) */
                final MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams();
                lp.setMargins(mInsets != null ? mInsets.getSystemWindowInsetLeft() : 0, above == 0 ? off : 0, mInsets != null ? mInsets.getSystemWindowInsetRight() : 0, 0);
                measureChildWithMargins(v, ws, 0, hs, 0);
                above += v.getMeasuredHeight() + lp.topMargin;
            }
            ((MarginLayoutParams) mContent.getLayoutParams()).topMargin = -above;
            above = Math.max(0, above - off);
            /* (Where the app wants its layout to stand still, a bar that has gone is counted as if it were there.) */
            if (above > 0) mStood = above;
            else above = (getWindowSystemUiVisibility() & SYSTEM_UI_FLAG_LAYOUT_STABLE) != 0 ? mStood : 0;
            if (above != mAbove) { mAbove = above; tellContent(); }
            super.onMeasure(ws, hs);
        }
        private void tellContent() {
            if (mInsets != null) mContent.dispatchApplyWindowInsets(mInsets.meglerAbove(mAbove));
        }
        @Override public WindowInsets dispatchApplyWindowInsets(WindowInsets in) {
            mInsets = in;
            requestLayout();
            tellContent();
            return in;
        }
    }
    /*
     * trace-views: each view put into the window's content frame or taken from it, with its tags (a fragment's view carries its
     * fragment) and the stack that did it. TikTok Lite's feed played its sound under an empty black frame that something of its
     * own laid over the whole content, and the view dumps could not say what (package 631).
     */
    private static void traceContent(String what, View child) {
        if (!ViewRoot.traceViews()) return;
        StringBuilder b = new StringBuilder("the window's content: ").append(what).append(' ').append(child.getClass().getName());
        if (child.getId() != View.NO_ID) b.append(" #").append(Integer.toHexString(child.getId()));
        Drawable bg = child.getBackground();
        if (bg instanceof android.graphics.drawable.ColorDrawable) b.append(" bg=#").append(Integer.toHexString(((android.graphics.drawable.ColorDrawable) bg).getColor()));
        else if (bg != null) b.append(" bg=").append(bg.getClass().getName());
        b.append(child.meglerTagsText());
        android.util.Log.d("ViewDump", b.toString(), new Throwable("by"));
    }
    public void setTitle(CharSequence t) { if (mTitle != null && !mTitleManaged) mTitle.setTitle(t); if (mPlainTitle != null) mPlainTitle.setText(t); }
    public void setTitleColor(int color) { if (mPlainTitle != null) mPlainTitle.setTextColor(color); }
    /** The custom title's frame (FEATURE_CUSTOM_TITLE), for the app's layout; null without one. */
    public FrameLayout customTitleFrame() { return mTitleFrame != null && mPlainTitle == null ? mTitleFrame : null; }
    public View actionBarView() { return mActionBar; }
    /* The bar of the themes before Material (screen_action_bar, not screen_toolbar): 48 dp high, with the activity's icon. */
    private boolean mOldBar;
    public boolean meglerOldBar() { return mOldBar; }
    /** The activity's action bar has the title from now on (megler.SimpleActionBar): shown as its display options say. */
    private boolean mTitleManaged;
    public void meglerTitleManaged() { mTitleManaged = true; }
    private View mTabStrip;
    /** The action bar's navigation tabs, in a row under it (null takes the row away). */
    public void setTabStrip(View strip) {
        if (mStack == null || strip == mTabStrip) return;
        if (mTabStrip != null) mStack.removeView(mTabStrip);
        mTabStrip = strip;
        if (strip != null) mStack.addView(strip, mActionBar != null ? mStack.indexOfChild(mActionBar) + 1 : 0, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }
    private boolean mActionBarShown = true;
    public void showActionBar(boolean show) { mActionBarShown = show; if (mActionBar != null && !mModeReplaces) mActionBar.setVisibility(show ? VISIBLE : GONE); }

    // ---- action modes (megler.ActionModes)
    private ActionModes mModes;
    private View mModeBar;
    private int mModeBarHeight;
    private boolean mModeReplaces;                              /* (the contextual bar is where the action bar was) */
    private ActionModes modes() { if (mModes == null) mModes = new ActionModes(this, mWindow); return mModes; }
    @Override public ActionMode startActionMode(ActionMode.Callback cb) { return startActionMode(cb, ActionMode.TYPE_PRIMARY); }
    @Override public ActionMode startActionMode(ActionMode.Callback cb, int type) { return modes().start(this, cb, type); }
    @Override public ActionMode startActionModeForChild(View from, ActionMode.Callback cb) { return startActionModeForChild(from, cb, ActionMode.TYPE_PRIMARY); }
    @Override public ActionMode startActionModeForChild(View from, ActionMode.Callback cb, int type) { return modes().start(from, cb, type); }
    /* The window's one context menu (Android's DecorView, PhoneWindow): made by the view it is for and by those it is in, shown where that was
       pressed; the window's callback hears what is picked, and then that the menu has gone. */
    private Runnable mContextMenuAway;
    @Override public boolean showContextMenuForChild(View from) { return !isShowingContextMenuWithCoords() && contextMenu(from, Float.NaN, Float.NaN); }
    @Override public boolean showContextMenuForChild(View from, float x, float y) { return contextMenu(from, x, y); }
    private boolean contextMenu(View from, float x, float y) {
        closeContextMenu();
        final MenuImpl.OfView menu = new MenuImpl.OfView(getContext());
        from.createContextMenu(menu);
        final Runnable[] mine = new Runnable[1];
        mine[0] = android.widget.PopupMenu.showContextMenu(getContext(), from, menu, x, y,
            item -> mWindow.getCallback() != null && mWindow.getCallback().onMenuItemSelected(Window.FEATURE_CONTEXT_MENU, item),
            () -> {
                if (mContextMenuAway == mine[0]) mContextMenuAway = null;
                if (mWindow.getCallback() != null) mWindow.getCallback().onPanelClosed(Window.FEATURE_CONTEXT_MENU, menu);
            });
        mContextMenuAway = mine[0];
        return mine[0] != null;
    }
    /*
     * The options menu of a window that has no action bar to show it on (PhoneWindow's options panel): made by the window's callback the first time, prepared each time, and shown at the
     * window's foot -- by the app (openOptionsMenu, a button of its own) or by the Menu key. Nothing opened it before.
     */
    private MenuImpl mOptions;
    private Runnable mOptionsAway;
    public void openOptions() {
        final Window.Callback cb = mWindow.getCallback();
        if (cb == null || mOptionsAway != null) return;
        if (mOptions == null) {
            final MenuImpl made = new MenuImpl(getContext()).meglerHolder(item -> mWindow.getCallback() != null && mWindow.getCallback().onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item), null);
            if (!cb.onCreatePanelMenu(Window.FEATURE_OPTIONS_PANEL, made)) return;
            mOptions = made;
        }
        final MenuImpl menu = mOptions;
        if (!cb.onPreparePanel(Window.FEATURE_OPTIONS_PANEL, null, menu) || !cb.onMenuOpened(Window.FEATURE_OPTIONS_PANEL, menu)) return;
        final Runnable[] mine = new Runnable[1];
        mine[0] = android.widget.PopupMenu.showPanel(getContext(), menu,
            item -> mWindow.getCallback() != null && mWindow.getCallback().onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item),
            () -> {
                if (mOptionsAway == mine[0]) mOptionsAway = null;
                if (mWindow.getCallback() != null) mWindow.getCallback().onPanelClosed(Window.FEATURE_OPTIONS_PANEL, menu);
            });
        mOptionsAway = mine[0];
    }
    public boolean closeOptions() {
        final Runnable away = mOptionsAway;
        mOptionsAway = null;
        if (away != null) away.run();
        return away != null;
    }
    public void invalidateOptions() { closeOptions(); mOptions = null; }
    public void closeContextMenu() {
        final Runnable away = mContextMenuAway;
        mContextMenuAway = null;
        if (away != null) away.run();
    }
    /**
     * The contextual bar of an action mode, put where Android's window layouts have it: in the action bar's place; else above
     * the content, or over it when the theme says so (windowActionModeOverlay) or the content reaches under the status bar.
     * Null takes it away.
     */
    void meglerActionModeBar(View bar, int height) {
        if (mModeBar != null) {
            if (mModeBar.getParent() instanceof ViewGroup) ((ViewGroup) mModeBar.getParent()).removeView(mModeBar);
            mModeBar = null;
            if (mModeReplaces) { mModeReplaces = false; mActionBar.setVisibility(mActionBarShown ? VISIBLE : GONE); }
        }
        if (bar == null) return;
        mModeBar = bar;
        mModeBarHeight = height;
        boolean stacked = stackParams() != null;
        if (stacked && mActionBar != null && mActionBar.getParent() == mStack && mActionBar.getVisibility() == VISIBLE) {
            mModeReplaces = true;
            mStack.addView(bar, mStack.indexOfChild(mActionBar), new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, height));
            mActionBar.setVisibility(GONE);
            return;
        }
        TypedArray a = getContext().obtainStyledAttributes(new int[] { android.R.attr.windowActionModeOverlay });
        boolean over = a.getBoolean(0, false) || mWindow.hasFeature(Window.FEATURE_ACTION_MODE_OVERLAY) || underStatusBar() > 0;
        a.recycle();
        if (stacked && !over) { mStack.addView(bar, 0, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, height)); return; }
        addView(bar, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, height, Gravity.TOP));
        placeModeBar();
    }
    /* How far the content reaches under the status bar: its height, where the decor does not keep the content off it. */
    private int underStatusBar() { return mInsetTop > 0 || mWindow.meglerFullscreen() || mWindow.isFloating() ? 0 : ViewRoot.screenInsetsMegler()[1]; }
    /* Over the content, below the status bar -- or up to the screen's top with its own background behind that. */
    private void placeModeBar() {
        if (mModeBar == null || mModeBar.getParent() != this) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mModeBar.getLayoutParams();
        int under = underStatusBar(), h = mModeBarHeight + under;
        if (lp.topMargin == mInsetTop && lp.leftMargin == mInsetLeft && lp.rightMargin == mInsetRight && lp.height == h && mModeBar.getPaddingTop() == under) return;
        lp.setMargins(mInsetLeft, mInsetTop, mInsetRight, 0);
        lp.height = h;
        mModeBar.setPadding(mModeBar.getPaddingLeft(), under, mModeBar.getPaddingRight(), mModeBar.getPaddingBottom());
        mModeBar.setLayoutParams(lp);
    }

    /** A floating window (a dialog) is at least the theme's minimum width: a fraction of the screen's, or a size. */
    @Override protected void onMeasure(int ws, int hs) {
        if (mWindow.isFloating() && MeasureSpec.getMode(ws) == MeasureSpec.AT_MOST) {
            int sw = Native.screenWidth(), sh = Native.screenHeight();
            TypedValue tv = sw < sh ? mMinWidthMinor : mMinWidthMajor;
            int min = 0;
            if (tv != null) {
                if (tv.type == TypedValue.TYPE_DIMENSION) min = (int) tv.getDimension(getResources().getDisplayMetrics());
                else if (tv.type == TypedValue.TYPE_FRACTION) min = (int) tv.getFraction(sw, sw);
            }
            super.onMeasure(ws, hs);
            if (min > 0 && getMeasuredWidth() < min) super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(min, MeasureSpec.getSize(ws)), MeasureSpec.EXACTLY), hs);
            return;
        }
        super.onMeasure(ws, hs);
    }

    // ---- insets: the decor keeps its content off the bars unless the app lays out under them
    @Override public WindowInsets dispatchApplyWindowInsets(WindowInsets in) {
        WindowInsets rest = applyInsets(in);
        placeModeBar();
        return rest;
    }
    /*
     * And what is left of them is given back as it is, as Android's decor gives it: it keeps its content off the bars by itself (above), and its onApplyWindowInsets never goes on to a view's own. That one
     * calls fitSystemWindows, which outside a dispatch begins one anew with what it was given. Chrome, which draws under the bars, listens at the decor, takes the bars' room for its page and hands the decor
     * insets with nothing left; and it does all that again by itself later, once the browser's native part is there. The nothing was then dispatched, heard by that same listener, and Chrome took the
     * room away again: its toolbar lay under the status bar, and the page's end under the navigation bar.
     */
    @Override public WindowInsets onApplyWindowInsets(WindowInsets in) { return in; }
    private WindowInsets applyInsets(WindowInsets in) {
        // Each bar by itself (Window.meglerFitsStatusBar, overlaid members): the navigation bar's side goes with it in landscape.
        ViewRoot root = ViewRoot.of(this);
        int sys = root != null ? root.systemUi() : 0;
        boolean floating = mWindow.isFloating();
        boolean top = !floating && mWindow.meglerFitsStatusBar(sys), bottom = !floating && mWindow.meglerFitsNavigationBar(sys);
        sayFits(top, bottom, sys);
        if (top && bottom) {
            mInsetLeft = in.getSystemWindowInsetLeft(); mInsetTop = mWindow.meglerFullscreen() ? 0 : in.getSystemWindowInsetTop();
            mInsetRight = in.getSystemWindowInsetRight(); mInsetBottom = in.getSystemWindowInsetBottom();
            FrameLayout.LayoutParams lp = stackParams();
            if (lp != null) {
                lp.setMargins(mInsetLeft, mInsetTop, mInsetRight, mInsetBottom);
                mStack.setLayoutParams(lp);
            }
            // (They still reach every view of the content, with nothing left in them: WindowInsets.meglerToChildren.)
            WindowInsets rest = in.consumeSystemWindowInsets().meglerToChildren();
            super.dispatchApplyWindowInsets(rest);
            return rest;
        }
        if (top || bottom) {
            // One bar kept off, the other left to the app: the content's margin for the one, the insets of the other passed on.
            int l = in.getSystemWindowInsetLeft(), t = in.getSystemWindowInsetTop(), r = in.getSystemWindowInsetRight(), b = in.getSystemWindowInsetBottom();
            mInsetTop = top && !mWindow.meglerFullscreen() ? t : 0;
            mInsetLeft = bottom ? l : 0; mInsetRight = bottom ? r : 0; mInsetBottom = bottom ? b : 0;
            FrameLayout.LayoutParams lp = stackParams();
            if (lp != null) {
                lp.setMargins(mInsetLeft, mInsetTop, mInsetRight, mInsetBottom);
                mStack.setLayoutParams(lp);
            }
            WindowInsets rest = in.inset(mInsetLeft, top ? t : 0, mInsetRight, mInsetBottom);
            super.dispatchApplyWindowInsets(rest);
            return rest;
        }
        FrameLayout.LayoutParams lp = stackParams();
        if (lp != null) { lp.setMargins(0, 0, 0, 0); mStack.setLayoutParams(lp); }
        mInsetTop = mInsetBottom = mInsetLeft = mInsetRight = 0;
        return super.dispatchApplyWindowInsets(in);
    }
    /* What the decor keeps the content off, said in the log when it changes, with what decided it. */
    private int mSaidFits = -1;
    private void sayFits(boolean top, boolean bottom, int sys) {
        int fits = (top ? 1 : 0) | (bottom ? 2 : 0);
        if (fits == mSaidFits || mWindow.isFloating()) return;
        mSaidFits = fits;
        android.util.Log.d("Megler", "decor of " + getContext().getClass().getName() + ": keeps the content off the status bar " + top
                + ", off the navigation bar " + bottom + " (" + mWindow.meglerFitsWhy(sys) + ")");
    }
    /* The content stack's layout parameters while it is still the decor's own child; null once an app has moved it elsewhere. */
    private FrameLayout.LayoutParams stackParams() {
        if (mStack == null || mStack.getParent() != this || !(mStack.getLayoutParams() instanceof FrameLayout.LayoutParams)) return null;
        return (FrameLayout.LayoutParams) mStack.getLayoutParams();
    }
    /* The theme's windowBackgroundFallback, read once, the first time the window has no background to draw. */
    private Drawable mFallback;
    private boolean mFallbackRead;
    private Drawable backgroundFallback() {
        if (!mFallbackRead) {
            mFallbackRead = true;
            try {
                TypedArray a = getContext().obtainStyledAttributes(new int[] { android.R.attr.windowBackgroundFallback });
                mFallback = a.getDrawable(0);
                a.recycle();
            } catch (RuntimeException e) {
                mFallback = null;
            }
        }
        return mFallback;
    }
    @Override public void draw(Canvas c) {
        // A window whose surface the app has taken (Window.takeSurface, NativeActivity's): Android draws none of its views --
        // "the app owns the surface, we won't draw" (ViewRootImpl.draw) --, its background, title bar and bars' colours
        // included; the surface, the SurfaceView that stands for it here, is all there is to see.
        View taken = mWindow.meglerTakenSurfaceView();
        if (taken != null && taken.getParent() == this) {
            drawChild(c, taken, getDrawingTime());
            return;
        }
        if (mBackground != null) {
            mBackground.setBounds(0, 0, getWidth(), getHeight());
            mBackground.draw(c);
        } else if (!mWindow.isFloating() && stackParams() != null) {
            // No window background: the theme's fallback where the content stack does not reach (Android's BackgroundFallback,
            // which fills the decor's padding around its content root the same way).
            Drawable f = backgroundFallback();
            int l = mStack.getLeft(), t = mStack.getTop(), r = mStack.getRight(), b = mStack.getBottom(), w = getWidth(), h = getHeight();
            if (f != null && r > l && b > t) {
                if (t > 0) { f.setBounds(0, 0, w, t); f.draw(c); }
                if (b < h) { f.setBounds(0, b, w, h); f.draw(c); }
                if (l > 0) { f.setBounds(0, t, l, b); f.draw(c); }
                if (r < w) { f.setBounds(r, t, w, b); f.draw(c); }
            }
        }
        super.draw(c);
        // the bars' own colours over the areas the content was kept out of
        if (mInsetTop > 0 && !mWindow.isFloating()) { mBarPaint.setColor(mWindow.getStatusBarColor()); c.drawRect(0, 0, getWidth(), mInsetTop, mBarPaint); }
        if (mInsetBottom > 0 && !mWindow.isFloating()) { mBarPaint.setColor(mWindow.getNavigationBarColor()); c.drawRect(0, getHeight() - mInsetBottom, getWidth(), getHeight(), mBarPaint); }
    }

    // ---- events
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        Window.Callback cb = mWindow.getCallback();
        if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE || (mWindow.shouldCloseOnTouchOutside() && e.getActionMasked() == MotionEvent.ACTION_DOWN && outside(e))) {
            if (cb != null && !mWindow.isDestroyed()) cb.dispatchTouchEvent(e);
            return true;
        }
        return cb != null && !mWindow.isDestroyed() ? cb.dispatchTouchEvent(e) : super.dispatchTouchEvent(e);
    }
    private boolean outside(MotionEvent e) { return e.getX() < 0 || e.getY() < 0 || e.getX() >= getWidth() || e.getY() >= getHeight(); }
    /** The window's own input (megler.ViewRoot), put into the queue of a window whose input is taken: true when it went there. */
    boolean meglerQueueInput(android.view.InputEvent e) { return mWindow.meglerTakenInput(e); }
    private boolean mMenuDown;
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        Window.Callback cb = mWindow.getCallback();
        boolean handled = cb != null && !mWindow.isDestroyed() ? cb.dispatchKeyEvent(e) : super.dispatchKeyEvent(e);
        if (e.getKeyCode() != KeyEvent.KEYCODE_MENU) return handled;
        final boolean down = mMenuDown;
        if (e.getAction() == KeyEvent.ACTION_UP) mMenuDown = false;
        else if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) mMenuDown = !handled;
        if (handled || mWindow.isDestroyed()) return handled;
        /* (Taken whether or not the panel opens, as Android's window takes it: one nobody took goes to the activity once more, AppRunner.ViewRootDispatch.) */
        if (e.getAction() == KeyEvent.ACTION_UP && down && !e.isCanceled()) mWindow.togglePanel(Window.FEATURE_OPTIONS_PANEL, e);
        return true;
    }
    /* (A key with Ctrl, Alt or Meta that no view took as a key: the focused view is asked for it as a shortcut, then the activity.) */
    @Override public boolean dispatchKeyShortcutEvent(KeyEvent e) {
        Window.Callback cb = mWindow.getCallback();
        return cb != null && !mWindow.isDestroyed() ? cb.dispatchKeyShortcutEvent(e) : super.dispatchKeyShortcutEvent(e);
    }
    public boolean superDispatchKeyShortcutEvent(KeyEvent e) { return super.dispatchKeyShortcutEvent(e); }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        Window.Callback cb = mWindow.getCallback();
        return cb != null && !mWindow.isDestroyed() ? cb.dispatchGenericMotionEvent(e) : super.dispatchGenericMotionEvent(e);
    }
    public boolean superDispatchTouchEvent(MotionEvent e) { return super.dispatchTouchEvent(e); }
    public boolean superDispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && mModes != null && mModes.back(e)) return true;
        if (super.dispatchKeyEvent(e)) return true;
        /* (Before the activity's own onKeyDown: the listeners for keys that no view took, View.addOnUnhandledKeyEventListener.) */
        ViewRoot r = ViewRoot.of(this);
        return r != null && r.dispatchUnhandledKeyEvent(e);
    }
    public boolean superDispatchTrackballEvent(MotionEvent e) { return super.dispatchTrackballEvent(e); }
    public boolean superDispatchGenericMotionEvent(MotionEvent e) { return super.dispatchGenericMotionEvent(e); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); Window.Callback cb = mWindow.getCallback(); if (cb != null && !mWindow.isDestroyed()) cb.onWindowFocusChanged(f); if (mModes != null) mModes.windowFocus(f); }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mWindow.meglerAttached();
        Window.Callback cb = mWindow.getCallback();
        if (cb != null && !mWindow.isDestroyed()) cb.onAttachedToWindow();
    }
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        Window.Callback cb = mWindow.getCallback();
        if (cb != null) cb.onDetachedFromWindow();
        if (mModes != null) mModes.detached();
        mWindow.meglerDetached();
    }
    public Window getWindowMegler() { return mWindow; }
    /** The window's background it draws (the theme's windowBackground, or what the app set), for trace-views. */
    public Drawable meglerWindowBackground() { return mBackground; }
}

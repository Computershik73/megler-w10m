package megler;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;

/**
 * A window's action modes, as Android's DecorView has them: the contextual bar over the top of the window (TYPE_PRIMARY: a list's
 * several choices, an old app's selected text) and the toolbar that floats beside what is selected (TYPE_FLOATING: the copy and
 * paste of a web page, of Compose's text fields, of Firefox, of a TextView). The window's callback -- the activity, AppCompat's --
 * is asked first and may make the mode itself; it is told of each one that starts and ends.
 *
 * View.startActionMode answered null here for every view, which on Android is the answer for a view in no window: Chromium takes
 * a page's selection away then, so that no text of a WebView could be copied, Compose's fields had no way to paste, and a list
 * with CHOICE_MODE_MULTIPLE_MODAL no way to choose.
 */
final class ActionModes {
    private final DecorView mDecor;
    private final Window mWindow;
    private ActionMode mPrimary, mFloating;

    ActionModes(DecorView d, Window w) { mDecor = d; mWindow = w; }

    private Window.Callback window() { return mWindow.isDestroyed() ? null : mWindow.getCallback(); }

    /** Android's DecorView.startActionMode: null when neither the window's callback nor the mode's own takes it. */
    ActionMode start(View from, ActionMode.Callback app, int type) {
        final Told cb = new Told(app);
        final Window.Callback w = window();
        ActionMode mode = null;
        if (w != null) {
            /* (An older app's callback may lack the method with the type, or both.) */
            try { mode = w.onWindowStartingActionMode(cb, type); }
            catch (AbstractMethodError old) {
                if (type == ActionMode.TYPE_PRIMARY) try { mode = w.onWindowStartingActionMode(cb); } catch (AbstractMethodError older) {}
            }
        }
        if (mode != null) {
            if (mode.getType() == ActionMode.TYPE_FLOATING) { finish(mFloating); mFloating = mode; }
            else { finish(mPrimary); mPrimary = mode; }
        } else if (type == ActionMode.TYPE_FLOATING) {
            finish(mFloating);
            Floating f = new Floating(from, cb);
            if (cb.onCreateActionMode(f, f.getMenu())) { mFloating = mode = f; f.begin(); }
        } else {
            finish(mPrimary);
            Primary p = new Primary(cb);
            if (cb.onCreateActionMode(p, p.getMenu())) { finish(mPrimary); mPrimary = mode = p; p.begin(); }
        }
        if (mode != null && w != null) try { w.onActionModeStarted(mode); } catch (AbstractMethodError old) {}
        return mode;
    }
    private static void finish(ActionMode m) { if (m != null) m.finish(); }

    /** The back key ends the contextual bar before anything else hears of it (DecorView.superDispatchKeyEvent). */
    boolean back(KeyEvent e) {
        if (mPrimary == null) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) {
            if (e.isCanceled()) return false;
            mPrimary.finish();
        }
        return true;
    }
    void windowFocus(boolean has) {
        if (mPrimary != null) mPrimary.onWindowFocusChanged(has);
        if (mFloating != null) mFloating.onWindowFocusChanged(has);
    }
    /** The window goes: what floats over it goes with it (the modes themselves are their owners' to finish). */
    void detached() {
        if (mFloating instanceof Floating) ((Floating) mFloating).end();
        if (mPrimary instanceof Primary) ((Primary) mPrimary).end();
    }

    /** The app's callback, with the window told of the mode's end (DecorView.ActionModeCallback2Wrapper). */
    private final class Told extends ActionMode.Callback2 {
        private final ActionMode.Callback mApp;
        Told(ActionMode.Callback app) { mApp = app; }
        @Override public boolean onCreateActionMode(ActionMode m, Menu menu) { return mApp.onCreateActionMode(m, menu); }
        @Override public boolean onPrepareActionMode(ActionMode m, Menu menu) { return mApp.onPrepareActionMode(m, menu); }
        @Override public boolean onActionItemClicked(ActionMode m, MenuItem item) { return mApp.onActionItemClicked(m, item); }
        @Override public void onDestroyActionMode(ActionMode m) {
            mApp.onDestroyActionMode(m);
            if (m == mPrimary) mPrimary = null;
            else if (m == mFloating) mFloating = null;
            if (m instanceof Primary) ((Primary) m).end();
            if (m instanceof Floating) ((Floating) m).end();
            Window.Callback w = window();
            if (w != null) try { w.onActionModeFinished(m); } catch (AbstractMethodError old) {}
        }
        @Override public void onGetContentRect(ActionMode m, View v, Rect out) {
            if (mApp instanceof ActionMode.Callback2) ((ActionMode.Callback2) mApp).onGetContentRect(m, v, out);
            else super.onGetContentRect(m, v, out);
        }
    }

    /** A theme's attribute followed to a style or an overlay theme; 0 when the theme has none. */
    private static int style(Context c, int attr) {
        TypedValue v = new TypedValue();
        return c.getTheme().resolveAttribute(attr, v, true) ? v.resourceId : 0;
    }
    private static Context themed(Context c, int attr) { int s = style(c, attr); return s != 0 ? new ContextThemeWrapper(c, s) : c; }
    private static int px(Context c, float dp) { return Math.round(dp * c.getResources().getDisplayMetrics().density); }

    // ---- the contextual bar (Android's StandaloneActionMode over an ActionBarContextView)
    private final class Primary extends ActionMode {
        private final Told mCallback;
        private final Toolbar mBar;
        private final MenuImpl mMenu;
        private final int mHeight;
        private PopupWindow mPopup;
        private View mCustom;
        private boolean mFinished, mShown;

        Primary(Told cb) {
            mCallback = cb;
            Context c = themed(mDecor.getContext(), android.R.attr.actionBarTheme);
            mBar = new Toolbar(c);
            mBar.setId(IR.id.action_context_bar);
            mMenu = ((MenuImpl) mBar.getMenu()).meglerDefaultShowAs(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            mBar.setOnMenuItemClickListener(item -> mCallback.onActionItemClicked(this, item));
            TypedArray a = c.obtainStyledAttributes(null, new int[] { android.R.attr.background, android.R.attr.height, android.R.attr.titleTextStyle, android.R.attr.subtitleTextStyle },
                                                    android.R.attr.actionModeStyle, 0);
            Drawable bg = null;
            try { bg = a.getDrawable(0); } catch (RuntimeException e) {}
            int h = a.getDimensionPixelSize(1, 0), title = a.getResourceId(2, 0), subtitle = a.getResourceId(3, 0);
            a.recycle();
            if (bg == null) {
                TypedValue v = new TypedValue();
                boolean has = c.getTheme().resolveAttribute(android.R.attr.colorPrimaryDark, v, true) && v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT;
                bg = new android.graphics.drawable.ColorDrawable(has ? v.data : 0xFF212121);
            }
            mBar.setBackground(bg);
            if (title != 0) mBar.setTitleTextAppearance(c, title);
            if (subtitle != 0) mBar.setSubtitleTextAppearance(c, subtitle);
            mHeight = h > 0 ? h : px(c, 56);
            Drawable close = null;
            TypedArray d = c.obtainStyledAttributes(new int[] { android.R.attr.actionModeCloseDrawable });
            try { close = d.getDrawable(0); } catch (RuntimeException e) {}
            d.recycle();
            if (close == null) close = c.getDrawable(IR.drawable.ic_ab_back_material);
            mBar.setNavigationIcon(close);
            mBar.setNavigationContentDescription(c.getText(IR.string.action_mode_done));
            mBar.setNavigationOnClickListener(v -> finish());
            setType(TYPE_PRIMARY);
        }
        @Override public void setTitle(CharSequence t) { if (mCustom == null) mBar.setTitle(t); }
        @Override public void setTitle(int r) { setTitle(r != 0 ? mDecor.getContext().getText(r) : null); }
        @Override public void setSubtitle(CharSequence s) { if (mCustom == null) mBar.setSubtitle(s); }
        @Override public void setSubtitle(int r) { setSubtitle(r != 0 ? mDecor.getContext().getText(r) : null); }
        @Override public CharSequence getTitle() { return mBar.getTitle(); }
        @Override public CharSequence getSubtitle() { return mBar.getSubtitle(); }
        @Override public boolean isTitleOptional() { return getTitleOptionalHint(); }
        /** In the title's place (ActionBarContextView.setCustomView). */
        @Override public void setCustomView(View v) {
            if (mCustom != null) mBar.removeView(mCustom);
            mCustom = v;
            if (v == null) return;
            mBar.setTitle(null);
            mBar.setSubtitle(null);
            if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
            mBar.addView(v);
        }
        @Override public View getCustomView() { return mCustom; }
        @Override public Menu getMenu() { return mMenu; }
        @Override public MenuInflater getMenuInflater() { return new MenuInflater(mBar.getContext()); }
        @Override public void invalidate() {
            if (mFinished) return;
            mCallback.onPrepareActionMode(this, mMenu);
            mBar.meglerMenuChanged();
        }
        @Override public void finish() {
            if (mFinished) return;
            mFinished = true;
            mCallback.onDestroyActionMode(this);
        }
        /** For the tests: the bar. */
        public View meglerBar() { return mBar; }

        void begin() {
            invalidate();
            if (mFinished) return;                        /* (by the app as it was prepared) */
            mShown = true;
            if (mWindow.isFloating()) {                   /* a dialog's: across the top of the screen, in a window of its own */
                mPopup = new PopupWindow(mBar, ViewGroup.LayoutParams.MATCH_PARENT, mHeight);
                mPopup.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_PANEL);
                mPopup.showAtLocation(mDecor, Gravity.TOP | Gravity.FILL_HORIZONTAL, 0, 0);
                return;
            }
            mDecor.meglerActionModeBar(mBar, mHeight);
        }
        void end() {
            mBar.dismissPopupMenus();
            if (!mShown) return;
            mShown = false;
            if (mPopup != null) { mPopup.dismiss(); mPopup = null; }
            else mDecor.meglerActionModeBar(null, 0);
        }
    }

    // ---- the floating toolbar (Android's FloatingActionMode over a FloatingToolbar)
    private final class Floating extends ActionMode implements ViewTreeObserver.OnPreDrawListener {
        private static final int MAX_HIDE = 3000, MOVING = 50;
        private final View mFrom;
        private final Told mCallback;
        private final MenuImpl mMenu;
        private final FloatingBar mBar;
        private final Rect mContent = new Rect(), mOnScreen = new Rect(), mBefore = new Rect(), mSeen = new Rect(), mSeenBefore = new Rect(), mRoom = new Rect();
        private final int[] mAt = new int[2], mAtBefore = { Integer.MIN_VALUE, 0 };
        private final int mBelow;
        private boolean mFinished, mActive, mHidden, mMoving, mOutside, mUnfocused;
        private final Runnable mStill = () -> { mMoving = false; show(); };
        private final Runnable mBack = () -> { mHidden = false; show(); };
        private ViewTreeObserver mObserved;

        Floating(View from, Told cb) {
            mFrom = from;
            mCallback = cb;
            Context c = mDecor.getContext();
            mMenu = new MenuImpl(c).meglerDefaultShowAs(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            mBar = new FloatingBar(c, item -> ((MenuImpl.Item) item).meglerInvoke(i -> mCallback.onActionItemClicked(this, i)));
            mBelow = px(c, 20);          /* (the handles under a selection may overshoot the view by so much) */
            setType(TYPE_FLOATING);
        }
        @Override public void setTitle(CharSequence t) {} @Override public void setTitle(int r) {}
        @Override public void setSubtitle(CharSequence s) {} @Override public void setSubtitle(int r) {}
        @Override public void setCustomView(View v) {}
        @Override public CharSequence getTitle() { return null; } @Override public CharSequence getSubtitle() { return null; }
        @Override public View getCustomView() { return null; }
        @Override public Menu getMenu() { return mMenu; }
        @Override public MenuInflater getMenuInflater() { return new MenuInflater(mDecor.getContext()); }

        void begin() {
            mActive = true;
            mMenu.meglerOnChange(() -> { if (mActive) { mDecor.removeCallbacks(mChanged); mDecor.post(mChanged); } });
            invalidate();
            if (!mActive) return;
            mObserved = mFrom.getViewTreeObserver();
            mObserved.addOnPreDrawListener(this);
        }
        private final Runnable mChanged = () -> show();
        void end() {
            mActive = false;
            if (mObserved != null && mObserved.isAlive()) mObserved.removeOnPreDrawListener(this);
            mObserved = null;
            mFrom.removeCallbacks(mStill);
            mFrom.removeCallbacks(mBack);
            mDecor.removeCallbacks(mChanged);
            mBar.dismiss();
        }
        @Override public void invalidate() {
            if (mFinished) return;
            mCallback.onPrepareActionMode(this, mMenu);
            invalidateContentRect();
        }
        @Override public void invalidateContentRect() {
            if (mFinished) return;
            mCallback.onGetContentRect(this, mFrom, mContent);
            place(true);
        }
        /** Before each of the window's frames: what is selected may have moved with the view it is in. */
        @Override public boolean onPreDraw() { if (mActive) place(false); return true; }

        private void place(boolean always) {
            mFrom.getLocationOnScreen(mAt);
            if (mFrom.getGlobalVisibleRect(mSeen)) {
                int[] root = new int[2];
                mFrom.getRootView().getLocationOnScreen(root);
                mSeen.offset(root[0], root[1]);
            } else mSeen.setEmpty();
            if (!always && mAt[0] == mAtBefore[0] && mAt[1] == mAtBefore[1] && mSeen.equals(mSeenBefore)) return;
            mAtBefore[0] = mAt[0];
            mAtBefore[1] = mAt[1];
            mSeenBefore.set(mSeen);
            mOnScreen.set(mContent);
            mOnScreen.offset(mAt[0], mAt[1]);
            mRoom.set(0, 0, Native.screenWidth(), Native.screenHeight());
            mOutside = mSeen.isEmpty() || !touch(mOnScreen, mRoom) || !touch(mOnScreen, mSeen);
            if (mOutside) mOnScreen.setEmpty();
            else {
                mOnScreen.set(Math.max(mOnScreen.left, mSeen.left), Math.max(mOnScreen.top, mSeen.top), Math.min(mOnScreen.right, mSeen.right), Math.min(mOnScreen.bottom, mSeen.bottom + mBelow));
                if (!mOnScreen.equals(mBefore)) {
                    /* (It moves: out of the way until it has been still for a moment, as the page is scrolled.) */
                    if (!mBefore.isEmpty()) {
                        mFrom.removeCallbacks(mStill);
                        mMoving = true;
                        mFrom.postDelayed(mStill, MOVING);
                    }
                    mBar.beside(mOnScreen);
                }
            }
            mBefore.set(mOnScreen);
            show();
        }
        private boolean touch(Rect a, Rect b) { return a.left <= b.right && b.left <= a.right && a.top <= b.bottom && b.top <= a.bottom; }
        private void show() {
            if (!mActive) return;
            if (mHidden || mMoving || mOutside || mUnfocused) mBar.dismiss(); else mBar.show(mMenu);
        }
        @Override public void hide(long ms) {
            if (mFinished) return;
            if (ms == DEFAULT_HIDE_DURATION) ms = ViewConfiguration.getDefaultActionModeHideDuration();
            ms = Math.min(MAX_HIDE, ms);
            mFrom.removeCallbacks(mBack);
            if (ms <= 0) { mBack.run(); return; }
            mHidden = true;
            show();
            mFrom.postDelayed(mBack, ms);
        }
        @Override public void onWindowFocusChanged(boolean has) { mUnfocused = !has; show(); }
        @Override public void finish() {
            if (mFinished) return;
            mFinished = true;
            end();
            mCallback.onDestroyActionMode(this);
        }
        /** For the tests: what is on the screen of the toolbar, null while nothing is. */
        public View meglerBar() { return mBar.mCard != null && mBar.mPopup != null ? mBar.mCard : null; }
    }

    /**
     * The floating toolbar: a row of the menu's items over or under what is selected, those it has no room for behind its "more"
     * button, in a list that opens where there is room (Android's FloatingToolbar). It is a window that takes no focus: a field
     * keeps its keyboard, and touches beside it are the app's.
     */
    private final class FloatingBar {
        private static final int ROW = 48, MARGIN = 8, SIDE = 16, WIDEST = 400, MORE = 48, LIST_ROWS = 4;
        private final Context mContext;
        private final java.util.function.Consumer<MenuItem> mPicked;
        private final boolean mDark;
        private final int mInk;
        private final Rect mBeside = new Rect();
        private PopupWindow mPopup;
        private LinearLayout mCard;
        private ArrayList<Object> mShows;
        private final ArrayList<MenuItem> mRest = new ArrayList<>();

        FloatingBar(Context c, java.util.function.Consumer<MenuItem> picked) {
            TypedValue v = new TypedValue();
            /* (In the platform's own theme, light or dark as the app's is: FloatingToolbar.applyDefaultTheme.) */
            int ink = 0xFF000000;
            if (c.getTheme().resolveAttribute(android.R.attr.textColorPrimary, v, true)) {
                if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) ink = v.data;
                else if (v.resourceId != 0) try { ink = c.getColorStateList(v.resourceId).getDefaultColor(); } catch (RuntimeException e) {}
            }
            mDark = Color.luminance(ink | 0xFF000000) > 0.5f;
            mInk = mDark ? 0xFFFFFFFF : 0xDE000000;
            mContext = new ContextThemeWrapper(c, mDark ? android.R.style.Theme_Material : android.R.style.Theme_Material_Light);
            mPicked = picked;
        }
        /** What is selected, on the screen. */
        void beside(Rect content) {
            if (mBeside.equals(content)) return;
            mBeside.set(content);
            mShows = null;
        }
        /** On the screen with these items; nothing when it is there with them already. */
        void show(MenuImpl menu) {
            ArrayList<MenuItem> items = new ArrayList<>(), last = new ArrayList<>();
            ArrayList<Object> shows = new ArrayList<>();
            for (int i = 0; i < menu.size(); i++) {
                MenuItem it = menu.getItem(i);
                if (!it.isVisible()) continue;
                boolean over = (((MenuImpl.Item) it).meglerShowAs() & (MenuItem.SHOW_AS_ACTION_ALWAYS | MenuItem.SHOW_AS_ACTION_IF_ROOM)) == 0;
                (over ? last : items).add(it);
                shows.add(it); shows.add(String.valueOf(it.getTitle())); shows.add(it.getIcon()); shows.add(it.isEnabled()); shows.add(over);
            }
            if (items.isEmpty() && last.isEmpty()) { dismiss(); return; }
            if (mPopup != null && shows.equals(mShows)) return;
            mShows = shows;
            fill(items, last);
        }
        void dismiss() {
            mShows = null;
            if (mPopup == null) return;
            PopupWindow p = mPopup;
            mPopup = null;
            p.dismiss();
        }
        private int px(float dp) { return ActionModes.px(mContext, dp); }

        /* The row: those with room by the order they are in, the ones for the overflow after them, and the rest behind "more". */
        private void fill(ArrayList<MenuItem> items, ArrayList<MenuItem> last) {
            Rect frame = frame();
            int wide = Math.min(px(WIDEST), frame.width() - 2 * px(SIDE)), left = wide, n = items.size();
            LinearLayout row = new LinearLayout(mContext);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            mRest.clear();
            items.addAll(last);
            int i = 0;
            for (; i < items.size(); i++) {
                if (i > 0 && i >= n) break;               /* (the first one is on the row whatever it asks for) */
                View b = button(items.get(i), false);
                b.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
                int w = Math.min(b.getMeasuredWidth(), wide);
                boolean only = i == items.size() - 1;
                if (w > left - (only ? 0 : px(MORE)) && i > 0) break;
                row.addView(b, new LinearLayout.LayoutParams(w, px(ROW)));
                left -= w;
            }
            for (; i < items.size(); i++) mRest.add(items.get(i));
            if (!mRest.isEmpty()) {
                ImageButton more = icon(new Dots(mInk, px(1)), IR.string.floating_toolbar_open_overflow_description);
                more.setOnClickListener(v -> open());
                row.addView(more, new LinearLayout.LayoutParams(px(MORE), px(ROW)));
            }
            card();
            mCard.addView(row);
            put(false, px(ROW));
        }
        /* The list behind "more", with the way back: upwards from the row's place where it opens up, downwards else. */
        private void open() {
            Rect frame = frame();
            int row = px(ROW), margin = 2 * px(MARGIN), above = mBeside.top - frame.top, below = frame.bottom - mBeside.bottom;
            boolean over = above >= row + margin;                 /* the row is over the content (placeY) */
            int down = frame.bottom - (over ? mBeside.top - row - margin : mBeside.bottom), up = over ? above : mBeside.bottom + row + margin - frame.top;
            int least = 3 * row;
            boolean upwards = over ? above - margin >= least || above >= down : below - margin < least && up > below;
            int most = Math.max(row, Math.min((upwards ? up : down) - margin - row, LIST_ROWS * row + row / 2));
            LinearLayout list = new LinearLayout(mContext);
            list.setOrientation(LinearLayout.VERTICAL);
            int w = px(112);
            for (MenuItem it : mRest) {
                View b = button(it, true);
                b.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
                w = Math.max(w, b.getMeasuredWidth());
                list.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, row));
            }
            w = Math.min(w, Math.min(px(WIDEST), frame.width() - 2 * px(SIDE)));
            ScrollView scroll = new ScrollView(mContext);
            scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            int h = Math.min(most, mRest.size() * row);
            ImageButton back = icon(mContext.getDrawable(IR.drawable.ic_ab_back_material), IR.string.floating_toolbar_close_overflow_description);
            back.setColorFilter(mInk, android.graphics.PorterDuff.Mode.SRC_IN);
            back.setOnClickListener(v -> close());
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(px(MORE), row);
            at.gravity = Gravity.END;
            card();
            if (upwards) { mCard.addView(scroll, new LinearLayout.LayoutParams(w, h)); mCard.addView(back, at); }
            else { mCard.addView(back, at); mCard.addView(scroll, new LinearLayout.LayoutParams(w, h)); }
            put(upwards, row + h);
        }
        /* (The row again: made of the items as they are now.) */
        private void close() {
            ArrayList<MenuItem> items = new ArrayList<>(), last = new ArrayList<>();
            for (int i = 0; mShows != null && i < mShows.size(); i += 5) (Boolean.TRUE.equals(mShows.get(i + 4)) ? last : items).add((MenuItem) mShows.get(i));
            if (mShows != null) fill(items, last);
        }
        private void card() {
            mCard = new LinearLayout(mContext);
            mCard.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(mDark ? 0xFF424242 : 0xFFFFFFFF);
            bg.setCornerRadius(px(2));
            mCard.setBackground(bg);
            mCard.setElevation(px(4));
            mCard.setClipToOutline(true);
        }
        private View button(MenuItem it, boolean listed) {
            TextView b = new TextView(mContext);
            CharSequence t = it.getTitle();
            Drawable icon = it.getIcon();
            if (t != null && t.length() > 0 || icon == null) b.setText(t);
            else icon.setBounds(0, 0, px(24), px(24));
            if (icon != null && b.length() == 0) b.setCompoundDrawables(icon, null, null, null);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            b.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            b.setTextColor(it.isEnabled() ? mInk : mInk & 0xFFFFFF | 0x61000000);
            b.setSingleLine();
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setGravity(listed ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.CENTER);
            b.setMinWidth(px(48));
            b.setMinHeight(px(ROW));
            b.setPadding(px(listed ? 18 : 16), 0, px(listed ? 18 : 16), 0);
            b.setContentDescription(it.getContentDescription() != null ? it.getContentDescription() : t);
            touchable(b);
            b.setEnabled(it.isEnabled());
            b.setOnClickListener(v -> mPicked.accept(it));
            return b;
        }
        private ImageButton icon(Drawable d, int says) {
            ImageButton b = new ImageButton(mContext, null, 0);
            b.setScaleType(ImageView.ScaleType.CENTER);
            b.setImageDrawable(d);
            b.setContentDescription(mContext.getText(says));
            touchable(b);
            return b;
        }
        private void touchable(View v) {
            int bg = style(mContext, android.R.attr.selectableItemBackground);
            v.setBackground(bg != 0 ? mContext.getDrawable(bg) : null);
        }

        /* The room there is: the window's, less the phone's bars and the keyboard. */
        private Rect frame() { Rect r = new Rect(); mDecor.getWindowVisibleDisplayFrame(r); return r; }
        /* Over the content, else under it, else as high as there is (FloatingToolbarPopup.refreshCoordinatesAndOverflowDirection). */
        private int placeY(Rect frame) {
            int row = px(ROW), margin = px(MARGIN), above = mBeside.top - frame.top, below = frame.bottom - mBeside.bottom;
            if (above >= row + 2 * margin) return mBeside.top - row - margin;
            if (below >= row + 2 * margin) return mBeside.bottom + margin;
            if (below >= row) return mBeside.bottom;
            return Math.max(frame.top, mBeside.top - row - 2 * margin);
        }
        private void put(boolean upwards, int h) {
            Rect frame = frame();
            mCard.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int w = mCard.getMeasuredWidth(), y = placeY(frame);
            int x = Math.max(frame.left + px(MARGIN), Math.min(mBeside.centerX() - w / 2, frame.right - px(MARGIN) - w));
            if (upwards) y = Math.max(frame.top, y + px(ROW) - h);
            /* (A frame of its own around the card, for the card's shadow; panels are placed within the screen's insets.) */
            final int shade = px(4);
            FrameLayout around = new FrameLayout(mContext);
            around.setPadding(shade, shade, shade, shade);
            around.setClipToPadding(false);
            around.setClipChildren(false);
            around.addView(mCard, new FrameLayout.LayoutParams(w, h));
            int[] in = ViewRoot.screenInsetsMegler();
            PopupWindow old = mPopup;
            mPopup = new PopupWindow(around, w + 2 * shade, h + 2 * shade);
            mPopup.setClippingEnabled(false);
            mPopup.showAtLocation(mDecor, Gravity.NO_GRAVITY, x - shade - in[0], y - shade - in[1]);
            if (old != null) old.dismiss();
        }
    }

    /** "More": three dots, one over another. */
    private static final class Dots extends Drawable {
        private final android.graphics.Paint mPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int mUnit;
        Dots(int color, int unit) { mPaint.setColor(color); mUnit = unit; }
        @Override public void draw(android.graphics.Canvas c) { for (int i = -1; i <= 1; i++) c.drawCircle(getBounds().exactCenterX(), getBounds().exactCenterY() + 6 * i * mUnit, 2 * mUnit, mPaint); }
        @Override public int getIntrinsicWidth() { return 24 * mUnit; }
        @Override public int getIntrinsicHeight() { return 24 * mUnit; }
        @Override public void setAlpha(int a) { mPaint.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { mPaint.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}

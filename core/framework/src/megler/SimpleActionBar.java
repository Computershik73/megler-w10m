package megler;

import android.app.ActionBar;
import android.app.Activity;
import android.app.FragmentTransaction;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.Toolbar;
import com.android.internal.widget.ScrollingTabContainerView;
import java.util.ArrayList;

/**
 * The action bar of a plain Activity (android.app.ActionBar): the bar its theme gives its window, which is a Toolbar at the top of megler.DecorView, or a Toolbar of the app's own that
 * Activity.setActionBar makes it. What shows on the toolbar is what Android's WindowDecorActionBar, ToolbarActionBar and ToolbarWidgetWrapper put there: the title and the subtitle, the
 * icon or the logo, the arrow of "up", a view of the app's own, a list to choose from, each as the display options say; and under the window's bar its tabs.
 */
public final class SimpleActionBar extends ActionBar {
    private static final int LOGO = DISPLAY_SHOW_HOME | DISPLAY_USE_LOGO;
    /* (Of R.styleable.ActionBar: icon, title, logo, displayOptions, subtitle, customNavigationLayout, titleTextStyle, subtitleTextStyle, homeAsUpIndicator, contentInsetStart,
       contentInsetEnd, popupTheme.) */
    private static final int[] STYLE = { 0x01010002, 0x010101e1, 0x010102be, 0x010102d0, 0x010102d1, 0x010102d2, 0x010102f8, 0x010102f9, 0x0101030b, 0x01010453, 0x01010454, 0x010104a9 };

    private final Activity mActivity;
    /* the window's own bar is in it; null for a toolbar of the app's */
    private final DecorView mDecor;
    private final Toolbar mBar;
    private CharSequence mTitle, mSubtitle;
    private int mOptions;
    /* The arrow an app gave ("home as up indicator"), and the style's, or the icon a toolbar of the app's had; whether the app set the title itself, which the activity's
       title does not replace then; whether it said itself if there is an arrow. */
    private Drawable mIcon, mLogo, mNavIcon, mDefaultNavIcon;
    private boolean mTitleSet, mUpSet, mShowing = true;
    private View mCustom;
    private final ArrayList<OnMenuVisibilityListener> mMenuListeners = new ArrayList<>();

    /** The window's own bar. */
    public SimpleActionBar(Activity a, DecorView d) {
        mActivity = a;
        mDecor = d;
        mBar = d.actionBarView() instanceof Toolbar ? (Toolbar) d.actionBarView() : new Toolbar(a);
        mTitle = a.getTitle();
        d.meglerTitleManaged();
        final TypedArray s = mBar.getContext().obtainStyledAttributes(null, STYLE, android.R.attr.actionBarStyle, 0);
        try {
            final CharSequence title = s.getText(1), subtitle = s.getText(4);
            if (title != null && title.length() > 0) { mTitle = title; mTitleSet = true; }
            if (subtitle != null && subtitle.length() > 0) mSubtitle = subtitle;
            mLogo = picture(s, 2);
            mIcon = picture(s, 0);
            mDefaultNavIcon = picture(s, 8);
            if (s.getDimensionPixelOffset(9, -1) >= 0 || s.getDimensionPixelOffset(10, -1) >= 0) mBar.setContentInsetsRelative(Math.max(0, s.getDimensionPixelOffset(9, 0)), Math.max(0, s.getDimensionPixelOffset(10, 0)));
            if (s.getResourceId(6, 0) != 0) mBar.setTitleTextAppearance(mBar.getContext(), s.getResourceId(6, 0));
            if (s.getResourceId(7, 0) != 0) mBar.setSubtitleTextAppearance(mBar.getContext(), s.getResourceId(7, 0));
            if (s.getResourceId(11, 0) != 0) mBar.setPopupTheme(s.getResourceId(11, 0));
            /* (Before Material the bar had the activity's own icon where the app gave none.) */
            if (d.meglerOldBar()) {
                if (mIcon == null) mIcon = ofActivity(false);
                if (mLogo == null) mLogo = ofActivity(true);
            }
            setNavigationClicks();
            mOptions = DISPLAY_SHOW_TITLE;                  /* (the window has put the title there) */
            if (mTitleSet) mBar.setTitle(mTitle);
            if (mSubtitle != null) mBar.setSubtitle(mSubtitle);
            setDisplayOptions(s.getInt(3, DISPLAY_SHOW_TITLE), -1);
            if (s.getResourceId(5, 0) != 0) { setCustomView(s.getResourceId(5, 0)); setDisplayShowCustomEnabled(true); }
        } finally {
            s.recycle();
        }
        if (parentNamed()) setDefaultDisplayHomeAsUpEnabled(true);
        // the options menu, made once the activity's onCreate is done (as the platform makes its panel menu)
        d.post(this::invalidateOptionsMenu);
    }
    /*
     * As Android's ToolbarActionBar and ToolbarWidgetWrapper: the toolbar's title, or else the activity's, shown while
     * DISPLAY_SHOW_TITLE is on; DISPLAY_HOME_AS_UP on where the toolbar has a navigation icon, which stays its icon, and
     * otherwise the up indicator of the action bar style as the toolbar's own theme has it; the navigation button sends
     * android.R.id.home to the activity. Android's own Settings (AOSP 9) makes the toolbar of its layout the action bar of
     * each screen: every screen was titled "Settings" with no way back on its bar, and the search bar of its main screen
     * showed "Settings" before its hint, a title it hides.
     */
    public SimpleActionBar(Activity a, Toolbar t) {
        mActivity = a;
        mDecor = null;
        mBar = t;
        mTitle = t.getTitle();
        mSubtitle = t.getSubtitle();
        mTitleSet = mTitle != null;
        mLogo = t.getLogo();
        mNavIcon = t.getNavigationIcon();
        final TypedArray s = t.getContext().obtainStyledAttributes(null, STYLE, android.R.attr.actionBarStyle, 0);
        mDefaultNavIcon = picture(s, 8);
        s.recycle();
        mOptions = DISPLAY_SHOW_TITLE | DISPLAY_SHOW_HOME | DISPLAY_USE_LOGO | (mNavIcon != null ? DISPLAY_HOME_AS_UP : 0);
        setNavigationClicks();
        if (!mTitleSet) setWindowTitle(a.getTitle());
        t.post(this::invalidateOptionsMenu);
    }
    private static Drawable picture(TypedArray a, int i) { try { return a.getDrawable(i); } catch (RuntimeException e) { return null; } }
    private Drawable ofActivity(boolean logo) {
        final android.content.pm.PackageManager pm = mActivity.getPackageManager();
        try { return logo ? pm.getActivityLogo(mActivity.getComponentName()) : pm.getActivityIcon(mActivity.getComponentName()); }
        catch (Exception e) { return null; }
    }
    /* An activity whose manifest names the one it is under has the arrow, unless it says otherwise. */
    private boolean parentNamed() {
        final Manifest.Component c = mActivity.getComponentName() == null ? null : Manifest.activity(mActivity.getComponentName().getClassName());
        return c != null && c.parentActivity != null;
    }
    private void setNavigationClicks() {
        mBar.setNavigationOnClickListener(v -> mActivity.onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, new MenuImpl(mActivity).add(0, android.R.id.home, 0, mTitle != null ? mTitle : "")));
        mBar.meglerOnOverflow(this::dispatchMenuVisibilityChanged);
    }
    @Override public android.content.Context getThemedContext() { return mBar.getContext(); }

    // ---- the title, the icon, the arrow

    /** The activity's title (Activity.onTitleChanged): the bar's, unless the app gave it one of its own. */
    @Override public void setWindowTitle(CharSequence t) { if (!mTitleSet) titled(t); }
    private void titled(CharSequence t) { mTitle = t; if ((mOptions & DISPLAY_SHOW_TITLE) != 0) mBar.setTitle(t); }
    @Override public void setTitle(CharSequence t) { mTitleSet = true; titled(t); }
    @Override public void setTitle(int r) { setTitle(mActivity.getText(r)); }
    @Override public CharSequence getTitle() { return mTitle; }
    @Override public void setSubtitle(CharSequence s) { mSubtitle = s; if ((mOptions & DISPLAY_SHOW_TITLE) != 0) mBar.setSubtitle(s); }
    @Override public void setSubtitle(int r) { setSubtitle(r != 0 ? mActivity.getText(r) : null); }
    @Override public CharSequence getSubtitle() { return mSubtitle; }
    @Override public boolean isTitleTruncated() { return mBar.isTitleTruncated(); }
    @Override public void setIcon(int r) { setIcon(r != 0 ? mActivity.getDrawable(r) : null); }
    @Override public void setIcon(Drawable d) { mIcon = d; updateLogo(); }
    @Override public void setLogo(int r) { setLogo(r != 0 ? mActivity.getDrawable(r) : null); }
    @Override public void setLogo(Drawable d) { mLogo = d; updateLogo(); }
    private void updateLogo() { mBar.setLogo((mOptions & DISPLAY_SHOW_HOME) == 0 ? null : (mOptions & DISPLAY_USE_LOGO) != 0 && mLogo != null ? mLogo : mIcon); }
    @Override public void setHomeAsUpIndicator(Drawable d) { mNavIcon = d; updateUp(); }
    @Override public void setHomeAsUpIndicator(int r) { setHomeAsUpIndicator(r != 0 ? mActivity.getDrawable(r) : null); }
    private void updateUp() {
        mBar.setNavigationIcon((mOptions & DISPLAY_HOME_AS_UP) == 0 ? null : mNavIcon != null ? mNavIcon : mDefaultNavIcon != null ? mDefaultNavIcon : mActivity.getDrawable(IR.drawable.ic_ab_back_material));
        if ((mOptions & DISPLAY_HOME_AS_UP) != 0 && android.text.TextUtils.isEmpty(mBar.getNavigationContentDescription())) setHomeActionContentDescription(com.android.internal.R.string.action_bar_up_description);
    }
    @Override public void setHomeActionContentDescription(CharSequence c) { mBar.setNavigationContentDescription(c); }
    @Override public void setHomeActionContentDescription(int r) { mBar.setNavigationContentDescription(r); }

    // ---- what of it is shown

    @Override public int getDisplayOptions() { return mOptions; }
    @Override public void setDisplayOptions(int o) { if ((o & DISPLAY_HOME_AS_UP) != 0) mUpSet = true; setDisplayOptions(o, -1); }
    @Override public void setDisplayOptions(int o, int mask) {
        final int was = mOptions;
        mOptions = (mOptions & ~mask) | (o & mask);
        final int changed = was ^ mOptions;
        if ((mask & DISPLAY_HOME_AS_UP) != 0 && mask != -1) mUpSet = true;
        if ((changed & DISPLAY_HOME_AS_UP) != 0) updateUp();
        if ((changed & LOGO) != 0) updateLogo();
        if ((changed & DISPLAY_SHOW_TITLE) != 0) {
            final boolean shown = (mOptions & DISPLAY_SHOW_TITLE) != 0;
            mBar.setTitle(shown ? mTitle : null);
            mBar.setSubtitle(shown ? mSubtitle : null);
        }
        if ((changed & DISPLAY_SHOW_CUSTOM) != 0 && mCustom != null) {
            if ((mOptions & DISPLAY_SHOW_CUSTOM) != 0) put(mCustom); else mBar.removeView(mCustom);
        }
    }
    private void option(int o, boolean on) { setDisplayOptions(on ? o : 0, o); }
    @Override public void setDisplayUseLogoEnabled(boolean e) { option(DISPLAY_USE_LOGO, e); }
    @Override public void setDisplayShowHomeEnabled(boolean e) { option(DISPLAY_SHOW_HOME, e); }
    @Override public void setDisplayHomeAsUpEnabled(boolean e) { option(DISPLAY_HOME_AS_UP, e); }
    @Override public void setDefaultDisplayHomeAsUpEnabled(boolean e) { if (!mUpSet) { option(DISPLAY_HOME_AS_UP, e); mUpSet = false; } }
    @Override public void setDisplayShowTitleEnabled(boolean e) { option(DISPLAY_SHOW_TITLE, e); }
    @Override public void setDisplayShowCustomEnabled(boolean e) { option(DISPLAY_SHOW_CUSTOM, e); }

    // ---- a view of the app's own on it

    @Override public void setCustomView(View v) {
        if (mCustom != null && (mOptions & DISPLAY_SHOW_CUSTOM) != 0) mBar.removeView(mCustom);
        mCustom = v;
        if (v != null && (mOptions & DISPLAY_SHOW_CUSTOM) != 0) put(v);
    }
    @Override public void setCustomView(View v, LayoutParams p) { if (v != null) v.setLayoutParams(p); setCustomView(v); }
    @Override public void setCustomView(int r) { setCustomView(LayoutInflater.from(getThemedContext()).inflate(r, mBar, false)); }
    @Override public View getCustomView() { return mCustom; }
    private void put(View v) {
        if (v.getParent() == mBar) return;
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        mBar.addView(v);
    }

    // ---- the menu

    /** The activity's options menu on the bar: actions where there is room, the rest in the overflow; picks go to onMenuItemSelected. */
    @Override public boolean invalidateOptionsMenu() {
        final android.view.Menu m = mBar.getMenu();
        m.clear();
        final boolean show = mActivity.onCreatePanelMenu(Window.FEATURE_OPTIONS_PANEL, m) && mActivity.onPreparePanel(Window.FEATURE_OPTIONS_PANEL, null, m);
        if (!show) m.clear();
        mBar.setOnMenuItemClickListener(item -> mActivity.onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item));
        mBar.meglerMenuChanged();
        return true;
    }
    @Override public boolean openOptionsMenu() { return mBar.showOverflowMenu(); }
    @Override public boolean closeOptionsMenu() { return mBar.hideOverflowMenu(); }
    @Override public boolean onMenuKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled() && !closeOptionsMenu()) openOptionsMenu();
        return true;
    }
    @Override public boolean collapseActionView() {
        if (!mBar.hasExpandedActionView()) return false;
        mBar.collapseActionView();
        return true;
    }
    @Override public void addOnMenuVisibilityListener(OnMenuVisibilityListener l) { mMenuListeners.add(l); }
    @Override public void removeOnMenuVisibilityListener(OnMenuVisibilityListener l) { mMenuListeners.remove(l); }
    @Override public void dispatchMenuVisibilityChanged(boolean visible) {
        for (OnMenuVisibilityListener l : new ArrayList<>(mMenuListeners)) l.onMenuVisibilityChanged(visible);
        if (visible) mActivity.onMenuOpened(Window.FEATURE_ACTION_BAR, mBar.getMenu()); else mActivity.onPanelClosed(Window.FEATURE_ACTION_BAR, mBar.getMenu());
    }

    // ---- the bar as a whole

    @Override public void setBackgroundDrawable(Drawable d) { mBar.setBackground(d); }
    @Override public void setStackedBackgroundDrawable(Drawable d) { mStackedBackground = d; if (mTabRow != null) mTabRow.setBackground(d); }
    @Override public void setElevation(float e) { mBar.setElevation(e); }
    @Override public float getElevation() { return mBar.getElevation(); }
    @Override public int getHeight() { return mBar.getHeight(); }
    @Override public void show() { mShowing = true; if (mDecor == null) mBar.setVisibility(View.VISIBLE); else mDecor.showActionBar(true); }
    @Override public void hide() { mShowing = false; if (mDecor == null) mBar.setVisibility(View.GONE); else mDecor.showActionBar(false); }
    @Override public boolean isShowing() { return mShowing; }

    // ---- navigation: a list on the bar (NAVIGATION_MODE_LIST), or tabs in a row under it (NAVIGATION_MODE_TABS)

    private int mNavMode = NAVIGATION_MODE_STANDARD;
    private Spinner mList;
    private void ensureList() {
        if (mList != null) return;
        mList = new Spinner(mBar.getContext(), null, android.R.attr.actionDropDownStyle);
        mList.setLayoutParams(new Toolbar.LayoutParams(Toolbar.LayoutParams.WRAP_CONTENT, Toolbar.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));
    }
    @Override public void setListNavigationCallbacks(SpinnerAdapter a, OnNavigationListener l) {
        ensureList();
        mList.setAdapter(a);
        mList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { if (l != null) l.onNavigationItemSelected(position, id); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }
    @Override public void setNavigationMode(int m) {
        if (m == mNavMode) return;
        if (mNavMode == NAVIGATION_MODE_LIST && mList != null) mBar.removeView(mList);
        final Tab chosen = mNavMode == NAVIGATION_MODE_TABS ? mSelected : null;
        if (chosen != null) selectTab(null);
        mNavMode = m;
        if (chosen != null) mSaved = (TabImpl) chosen;
        if (m == NAVIGATION_MODE_LIST) { ensureList(); mBar.addView(mList, 0); }
        updateRow();
        if (m == NAVIGATION_MODE_TABS && mSaved != null && mTabs.contains(mSaved)) { final TabImpl again = mSaved; mSaved = null; selectTab(again); }
    }
    @Override public int getNavigationMode() { return mNavMode; }
    @Override public int getSelectedNavigationIndex() {
        return mNavMode == NAVIGATION_MODE_TABS ? mSelected != null ? mTabs.indexOf(mSelected) : -1 : mNavMode == NAVIGATION_MODE_LIST && mList != null ? mList.getSelectedItemPosition() : -1;
    }
    @Override public int getNavigationItemCount() { return mNavMode == NAVIGATION_MODE_TABS ? mTabs.size() : mNavMode == NAVIGATION_MODE_LIST && mList != null ? mList.getCount() : 0; }
    @Override public void setSelectedNavigationItem(int p) {
        if (mNavMode == NAVIGATION_MODE_TABS) selectTab(mTabs.get(p));
        else if (mNavMode == NAVIGATION_MODE_LIST) mList.setSelection(p);
        else throw new IllegalStateException("setSelectedNavigationIndex not valid for current navigation mode");
    }

    /* The tabs are Android's own row (ScrollingTabContainerView), in the theme's styles; picking one runs the app's TabListener with a transaction on the activity's fragments, committed
       after, as Android's does. A toolbar of the app's own has none. */
    private final ArrayList<TabImpl> mTabs = new ArrayList<>();
    private TabImpl mSelected, mSaved;
    private ScrollingTabContainerView mTabRow;
    private Drawable mStackedBackground;
    @Override public Tab newTab() { return new TabImpl(); }
    @Override public void addTab(Tab t) { addTab(t, mTabs.isEmpty()); }
    @Override public void addTab(Tab t, boolean s) { addTab(t, mTabs.size(), s); }
    @Override public void addTab(Tab t, int p) { addTab(t, p, mTabs.isEmpty()); }
    @Override public void addTab(Tab t, int p, boolean s) {
        final TabImpl tab = (TabImpl) t;
        if (tab.listener == null) throw new IllegalStateException("Action Bar Tab must have a Callback");
        ensureRow();
        mTabs.add(p, tab);
        if (mTabRow != null) mTabRow.addTab(tab, p, s);
        if (s) selectTab(tab);
    }
    @Override public void removeTab(Tab t) { removeTabAt(mTabs.indexOf(t)); }
    @Override public void removeTabAt(int p) {
        if (p < 0 || p >= mTabs.size()) return;
        final int was = mSelected != null ? mTabs.indexOf(mSelected) : -1;
        if (mTabRow != null) mTabRow.removeTabAt(p);
        mTabs.remove(p);
        if (was == p) selectTab(mTabs.isEmpty() ? null : mTabs.get(Math.max(0, p - 1)));
    }
    @Override public void removeAllTabs() {
        if (mSelected != null) selectTab(null);
        mTabs.clear();
        if (mTabRow != null) mTabRow.removeAllTabs();
        mSaved = null;
    }
    @Override public Tab getSelectedTab() { return mSelected; }
    @Override public Tab getTabAt(int i) { return mTabs.get(i); }
    @Override public int getTabCount() { return mTabs.size(); }
    @Override public void selectTab(Tab t) {
        final TabImpl tab = (TabImpl) t;
        if (mNavMode != NAVIGATION_MODE_TABS) { mSaved = tab; return; }                   /* (kept until the tabs are shown) */
        final FragmentTransaction ft = mActivity.isFinishing() || mActivity.isDestroyed() ? null : mActivity.getFragmentManager().beginTransaction().disallowAddToBackStack();
        if (mSelected == tab) {
            if (tab != null) {
                if (tab.listener != null) tab.listener.onTabReselected(tab, ft);
                if (mTabRow != null) mTabRow.animateToTab(mTabs.indexOf(tab));
            }
        } else {
            if (mTabRow != null) mTabRow.setTabSelected(tab != null ? mTabs.indexOf(tab) : -1);
            if (mSelected != null && mSelected.listener != null) mSelected.listener.onTabUnselected(mSelected, ft);
            mSelected = tab;
            if (tab != null && tab.listener != null) tab.listener.onTabSelected(tab, ft);
        }
        if (ft != null && !ft.isEmpty()) ft.commit();
    }
    private void ensureRow() {
        if (mTabRow != null || mDecor == null) return;
        mTabRow = new ScrollingTabContainerView(mBar.getContext());
        if (mStackedBackground == null) {
            final TypedArray a = mBar.getContext().obtainStyledAttributes(null, new int[] { android.R.attr.backgroundStacked }, android.R.attr.actionBarStyle, 0);
            mStackedBackground = picture(a, 0);
            a.recycle();
        }
        /* (Without one of its own it stands on the bar's: Material's tabs are of the bar's colour.) */
        final Drawable bar = mBar.getBackground();
        mTabRow.setBackground(mStackedBackground != null ? mStackedBackground : bar != null && bar.getConstantState() != null ? bar.getConstantState().newDrawable() : null);
        updateRow();
    }
    private void updateRow() { if (mDecor != null) mDecor.setTabStrip(mNavMode == NAVIGATION_MODE_TABS ? mTabRow : null); }
    private final class TabImpl extends Tab {
        CharSequence text, desc; Drawable icon; View custom; Object tag; TabListener listener;
        @Override public int getPosition() { return mTabs.indexOf(this); }
        private Tab changed() { if (mTabRow != null && getPosition() >= 0) mTabRow.updateTab(getPosition()); return this; }
        @Override public Drawable getIcon() { return icon; }
        @Override public CharSequence getText() { return text; }
        @Override public Tab setIcon(Drawable d) { icon = d; return changed(); }
        @Override public Tab setIcon(int r) { return setIcon(mActivity.getDrawable(r)); }
        @Override public Tab setText(CharSequence t) { text = t; return changed(); }
        @Override public Tab setText(int r) { return setText(mActivity.getText(r)); }
        @Override public Tab setCustomView(View v) { custom = v; return changed(); }
        @Override public Tab setCustomView(int r) { return setCustomView(LayoutInflater.from(getThemedContext()).inflate(r, null)); }
        @Override public View getCustomView() { return custom; }
        @Override public Tab setTag(Object t) { tag = t; return this; }
        @Override public Object getTag() { return tag; }
        @Override public Tab setTabListener(TabListener l) { listener = l; return this; }
        @Override public void select() { selectTab(this); }
        @Override public Tab setContentDescription(int r) { return setContentDescription(mActivity.getText(r)); }
        @Override public Tab setContentDescription(CharSequence c) { desc = c; return changed(); }
        @Override public CharSequence getContentDescription() { return desc; }
    }
}

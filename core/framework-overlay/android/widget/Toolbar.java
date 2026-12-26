// Overlay of core/framework/src/android/widget/Toolbar.java (tools/build-framework.sh).
// It differs in getNavigationView, Android's hidden method, which gives the navigation button as Android's does, not null.
//
// Why. Android's own Settings (AOSP 9, which Megler's package carries) makes its search bar's navigation button
// unclickable and without a ripple, so that the whole bar is the one thing to tap (SettingsActivity.onCreate:
// "toolbar.getNavigationView().setClickable(false)"); with null it ended at its start. And in the navigation button, which is
// there only once it has an icon, as Android's (its toolbars name a description for it in XML, and showed an empty button
// before the title). And in the title's colour, the theme's textColorPrimary: a colour file is read from the value the theme
// gives (Resources.loadColorStateList), not asked for by its number -- Android 9's btn_colored_borderless_text_material,
// which Android's Settings' bars name, has the number of one of Android 12's system colours, which Resources gives when an
// app's code asks by number, and their titles were white on light bars. And in onTouchEvent, as Android's: a toolbar eats every
// touch, but one made clickable gets its click -- the original ate them all, and Android's Settings' search bar, whose
// toolbar's click starts the search (SearchFeatureProvider.initSearchToolbar), did nothing when tapped. And in its menu: a
// change of the items is on the bar by itself (MenuImpl.meglerOnChange), and the buttons stay where only what they say has
// changed; an item's own listener is asked before the toolbar's, and an item with a menu of its own opens it. An app that hid
// an item, or gave it another icon, once the bar was there saw no difference. An item's icon comes tinted (MenuImpl).
// Everything else is the original's.
package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.*;
import java.util.ArrayList;

/**
 * An app bar: navigation button, logo, title and subtitle, the app's own children, then the menu's action items and an overflow
 * button whose popup lists the rest.
 */
public class Toolbar extends ViewGroup {
    public interface OnMenuItemClickListener { boolean onMenuItemClick(MenuItem item); }
    public static class LayoutParams extends android.app.ActionBar.LayoutParams {
        public LayoutParams(Context c, AttributeSet a) { super(c, a); }
        public LayoutParams(int w, int h) { super(w, h); gravity = Gravity.CENTER_VERTICAL | Gravity.START; }
        public LayoutParams(int w, int h, int g) { super(w, h); gravity = g; }
        public LayoutParams(int g) { this(WRAP_CONTENT, MATCH_PARENT, g); }
        public LayoutParams(LayoutParams s) { super(s); }
        public LayoutParams(android.app.ActionBar.LayoutParams s) { super(s); }
        public LayoutParams(ViewGroup.MarginLayoutParams s) { super(s); }
        public LayoutParams(ViewGroup.LayoutParams s) { super(s); }
    }
    private ImageButton mNavButton;
    private ImageView mLogoView;
    private TextView mTitleTextView, mSubtitleTextView;
    private CharSequence mTitleText, mSubtitleText;
    private int mTitleTextColor = 0, mSubtitleTextColor = 0, mTitleAppearance, mSubtitleAppearance, mContentInsetStart, mContentInsetEnd, mTitleMargin;
    private boolean mTitleColorSet, mSubtitleColorSet;
    private final LinearLayout mMenuView;
    private ImageButton mOverflow;
    private megler.MenuImpl mMenu;
    private OnMenuItemClickListener mOnMenuItemClickListener;
    private Drawable mOverflowIcon;
    private int mPopupTheme;
    private final ArrayList<View> mTemp = new ArrayList<>();
    private final float mD;
    public Toolbar(Context c) { this(c, null); }
    public Toolbar(Context c, AttributeSet a) { this(c, a, android.R.attr.toolbarStyle); }
    public Toolbar(Context c, AttributeSet a, int s) { this(c, a, s, 0); }
    public Toolbar(Context c, AttributeSet attrs, int s, int r) {
        super(c, attrs, s, r);
        mD = c.getResources().getDisplayMetrics().density;
        TypedArray a = c.obtainStyledAttributes(attrs, megler.S.Toolbar, s, r);
        mTitleAppearance = a.getResourceId(megler.S.Toolbar_titleTextAppearance, 0);
        mSubtitleAppearance = a.getResourceId(megler.S.Toolbar_subtitleTextAppearance, 0);
        mContentInsetStart = a.getDimensionPixelOffset(megler.S.Toolbar_contentInsetStart, (int) (16 * mD));
        mContentInsetEnd = a.getDimensionPixelOffset(megler.S.Toolbar_contentInsetEnd, 0);
        mTitleMargin = a.getDimensionPixelOffset(megler.S.Toolbar_titleMargin, 0);
        mPopupTheme = a.getResourceId(megler.S.Toolbar_popupTheme, 0);
        CharSequence title = a.getText(megler.S.Toolbar_title);
        CharSequence subtitle = a.getText(megler.S.Toolbar_subtitle);
        if (a.hasValue(megler.S.Toolbar_titleTextColor)) { mTitleTextColor = a.getColor(megler.S.Toolbar_titleTextColor, 0xFFFFFFFF); mTitleColorSet = true; }
        if (a.hasValue(megler.S.Toolbar_subtitleTextColor)) { mSubtitleTextColor = a.getColor(megler.S.Toolbar_subtitleTextColor, 0xFFFFFFFF); mSubtitleColorSet = true; }
        Drawable nav = null, logo = null;
        try { nav = a.getDrawable(megler.S.Toolbar_navigationIcon); } catch (RuntimeException e) {}
        try { logo = a.getDrawable(megler.S.Toolbar_logo); } catch (RuntimeException e) {}
        CharSequence navDesc = a.getText(megler.S.Toolbar_navigationContentDescription);
        a.recycle();
        mMenuView = new LinearLayout(c);
        mMenuView.setOrientation(LinearLayout.HORIZONTAL);
        mMenuView.setGravity(Gravity.CENTER_VERTICAL);
        addSystemView(mMenuView);
        if (title != null && title.length() > 0) setTitle(title);
        if (subtitle != null && subtitle.length() > 0) setSubtitle(subtitle);
        if (nav != null) setNavigationIcon(nav);
        if (navDesc != null) setNavigationContentDescription(navDesc);
        if (logo != null) setLogo(logo);
        if (getMinimumHeight() == 0) setMinimumHeight(actionBarSize());
    }
    private int actionBarSize() { TypedValue v = new TypedValue(); return getContext().getTheme().resolveAttribute(android.R.attr.actionBarSize, v, true) ? TypedValue.complexToDimensionPixelSize(v.data, getResources().getDisplayMetrics()) : (int) (56 * mD); }
    private void addSystemView(View v) { LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.gravity = Gravity.CENTER_VERTICAL; v.setTag(megler.IR.id.action_bar, "system"); addView(v, lp); }
    private boolean isSystem(View v) { return "system".equals(v.getTag(megler.IR.id.action_bar)); }
    private int foreground() {
        TypedValue v = new TypedValue();
        if (getContext().getTheme().resolveAttribute(android.R.attr.textColorPrimary, v, true)) {
            if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) return v.data;
            // (the colour state list of the theme's value itself: by its number alone a platform colour of Android 12's would be
            // given in its stead, android.content.res.Resources, and Android's Settings' titles were white on their light bars)
            if (v.resourceId != 0) { try { return getResources().loadColorStateList(v, v.resourceId, getContext().getTheme()).getDefaultColor(); } catch (Exception e) {} }
        }
        Drawable bg = getBackground();
        if (bg instanceof android.graphics.drawable.ColorDrawable) return android.graphics.Color.luminance(((android.graphics.drawable.ColorDrawable) bg).getColor()) > 0.5f ? 0xDE000000 : 0xFFFFFFFF;
        return 0xDE000000;
    }
    public void setPopupTheme(int r) { mPopupTheme = r; } public int getPopupTheme() { return mPopupTheme; }
    public void setTitleMargin(int s, int t, int e, int b) { mTitleMargin = s; requestLayout(); }
    public int getTitleMarginStart() { return mTitleMargin; } public void setTitleMarginStart(int m) { mTitleMargin = m; requestLayout(); }
    public int getTitleMarginTop() { return 0; } public void setTitleMarginTop(int m) {} public int getTitleMarginEnd() { return mTitleMargin; } public void setTitleMarginEnd(int m) {} public int getTitleMarginBottom() { return 0; } public void setTitleMarginBottom(int m) {}
    public void setLogo(int r) { setLogo(getContext().getDrawable(r)); }
    public void setLogo(Drawable d) {
        if (d != null) { if (mLogoView == null) { mLogoView = new ImageView(getContext()); mLogoView.setScaleType(ImageView.ScaleType.CENTER_INSIDE); addSystemView(mLogoView); } mLogoView.setImageDrawable(d); mLogoView.setVisibility(VISIBLE); }
        else if (mLogoView != null) mLogoView.setVisibility(GONE);
    }
    public Drawable getLogo() { return mLogoView != null ? mLogoView.getDrawable() : null; }
    public void setLogoDescription(int r) {} public void setLogoDescription(CharSequence d) {} public CharSequence getLogoDescription() { return null; }
    public CharSequence getTitle() { return mTitleText; }
    public void setTitle(int r) { setTitle(getContext().getText(r)); }
    public void setTitle(CharSequence t) {
        if (t != null && t.length() > 0) {
            if (mTitleTextView == null) {
                mTitleTextView = new TextView(getContext());
                mTitleTextView.setSingleLine(); mTitleTextView.setEllipsize(android.text.TextUtils.TruncateAt.END);
                if (mTitleAppearance != 0) mTitleTextView.setTextAppearance(mTitleAppearance);
                else { mTitleTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20); mTitleTextView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)); }
                mTitleTextView.setTextColor(mTitleColorSet ? mTitleTextColor : foreground());
                addSystemView(mTitleTextView);
            }
            mTitleTextView.setVisibility(VISIBLE);
        } else if (mTitleTextView != null) mTitleTextView.setVisibility(GONE);
        if (mTitleTextView != null) mTitleTextView.setText(t);
        mTitleText = t;
    }
    public CharSequence getSubtitle() { return mSubtitleText; }
    public void setSubtitle(int r) { setSubtitle(getContext().getText(r)); }
    public void setSubtitle(CharSequence t) {
        if (t != null && t.length() > 0) {
            if (mSubtitleTextView == null) {
                mSubtitleTextView = new TextView(getContext());
                mSubtitleTextView.setSingleLine(); mSubtitleTextView.setEllipsize(android.text.TextUtils.TruncateAt.END);
                if (mSubtitleAppearance != 0) mSubtitleTextView.setTextAppearance(mSubtitleAppearance); else mSubtitleTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                int fg = foreground();
                mSubtitleTextView.setTextColor(mSubtitleColorSet ? mSubtitleTextColor : (fg & 0x00FFFFFF) | 0xB3000000);
                addSystemView(mSubtitleTextView);
            }
            mSubtitleTextView.setVisibility(VISIBLE);
        } else if (mSubtitleTextView != null) mSubtitleTextView.setVisibility(GONE);
        if (mSubtitleTextView != null) mSubtitleTextView.setText(t);
        mSubtitleText = t;
    }
    public void setTitleTextAppearance(Context c, int r) { mTitleAppearance = r; if (mTitleTextView != null) mTitleTextView.setTextAppearance(r); }
    public void setSubtitleTextAppearance(Context c, int r) { mSubtitleAppearance = r; if (mSubtitleTextView != null) mSubtitleTextView.setTextAppearance(r); }
    public void setTitleTextColor(int c) { mTitleTextColor = c; mTitleColorSet = true; if (mTitleTextView != null) mTitleTextView.setTextColor(c); }
    /** Megler: the title's color, for icons drawn to match it (the decor action bar's up arrow). */
    public int getTitleTextColorMegler() { return mTitleColorSet ? mTitleTextColor : foreground(); }
    public void setTitleTextColor(ColorStateList c) { setTitleTextColor(c.getDefaultColor()); }
    public void setSubtitleTextColor(int c) { mSubtitleTextColor = c; mSubtitleColorSet = true; if (mSubtitleTextView != null) mSubtitleTextView.setTextColor(c); }
    public void setSubtitleTextColor(ColorStateList c) { setSubtitleTextColor(c.getDefaultColor()); }
    public CharSequence getNavigationContentDescription() { return mNavButton != null ? mNavButton.getContentDescription() : null; }
    public void setNavigationContentDescription(int r) { setNavigationContentDescription(r != 0 ? getContext().getText(r) : null); }
    public void setNavigationContentDescription(CharSequence d) { ensureNavButton(); mNavButton.setContentDescription(d); }
    public void setNavigationIcon(int r) { setNavigationIcon(getContext().getDrawable(r)); }
    public void setNavigationIcon(Drawable d) {
        if (d != null) { ensureNavButton(); mNavButton.setVisibility(VISIBLE); }
        else if (mNavButton != null) mNavButton.setVisibility(GONE);
        if (mNavButton != null) mNavButton.setImageDrawable(d);
    }
    public Drawable getNavigationIcon() { return mNavButton != null ? mNavButton.getDrawable() : null; }
    public void setNavigationOnClickListener(OnClickListener l) { ensureNavButton(); mNavButton.setOnClickListener(l); }
    public View getNavigationViewMegler() { return mNavButton; }
    /** Android's hidden one, the same button (Settings' search bar takes its clicks and ripple away). */
    public View getNavigationView() { return mNavButton; }
    private ImageButton iconButton() {
        ImageButton b = new ImageButton(getContext(), null, 0);
        b.setScaleType(ImageView.ScaleType.CENTER);
        TypedValue v = new TypedValue();
        b.setBackground(null);
        try { if (getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, v, true) && v.resourceId != 0) b.setBackground(getContext().getDrawable(v.resourceId)); } catch (RuntimeException e) {}
        b.setMinimumWidth((int) (48 * mD)); b.setMinimumHeight((int) (48 * mD));
        b.setColorFilter(foreground(), android.graphics.PorterDuff.Mode.SRC_IN);
        return b;
    }
    /* (Shown once it has an icon, as Android's Toolbar puts its navigation button in only then: a content description or a click
       listener alone left an empty button before the title -- Android's Settings' toolbars name their description in XML.) */
    private void ensureNavButton() { if (mNavButton == null) { mNavButton = iconButton(); mNavButton.clearColorFilter(); mNavButton.setVisibility(GONE); addSystemView(mNavButton); } }
    public Menu getMenu() { if (mMenu == null) { mMenu = new megler.MenuImpl(getContext()).meglerHolder(this::onItem, this::picked); mMenu.meglerOnChange(this::menuChanged); } return mMenu; }
    /* A change of the menu's items is on the bar with the main thread's next turn, however many there were. */
    private boolean mMenuPosted;
    private void menuChanged() { if (!mMenuPosted) { mMenuPosted = true; post(() -> { mMenuPosted = false; meglerMenuChanged(); }); } }
    public void setOverflowIcon(Drawable d) { mOverflowIcon = d; if (mOverflow != null) mOverflow.setImageDrawable(d); }
    public Drawable getOverflowIcon() { return mOverflowIcon; }
    public void inflateMenu(int r) { new MenuInflater(getContext()).inflate(r, getMenu()); meglerMenuChanged(); }
    public void setOnMenuItemClickListener(OnMenuItemClickListener l) { mOnMenuItemClickListener = l; }
    public boolean showOverflowMenu() { if (mMenu == null) return false; showOverflow(); return true; }
    public boolean isOverflowMenuShowing() { return mOverflowPopup != null && mOverflowPopup.isShowing(); }
    public boolean hideOverflowMenu() { if (mOverflowPopup != null) mOverflowPopup.dismiss(); return true; }
    public void dismissPopupMenus() { hideOverflowMenu(); }
    public boolean hasExpandedActionView() { return false; }
    public void collapseActionView() {}
    public void setContentInsetsRelative(int s, int e) { mContentInsetStart = s; mContentInsetEnd = e; requestLayout(); }
    public int getContentInsetStart() { return mContentInsetStart; } public int getContentInsetEnd() { return mContentInsetEnd; }
    public void setContentInsetsAbsolute(int l, int r) { setContentInsetsRelative(l, r); }
    public int getContentInsetLeft() { return mContentInsetStart; } public int getContentInsetRight() { return mContentInsetEnd; }
    public int getContentInsetStartWithNavigation() { return mContentInsetStart; } public void setContentInsetStartWithNavigation(int i) {}
    public int getContentInsetEndWithActions() { return mContentInsetEnd; } public void setContentInsetEndWithActions(int i) {}
    public int getCurrentContentInsetStart() { return mContentInsetStart; } public int getCurrentContentInsetEnd() { return mContentInsetEnd; }
    public int getCurrentContentInsetLeft() { return mContentInsetStart; } public int getCurrentContentInsetRight() { return mContentInsetEnd; }
    private PopupMenu.Shown mOverflowPopup;
    /* An item was picked, by a finger or by the app: the open list goes, or the item's own menu comes in its place, else by its button. */
    private void picked(MenuItem it) {
        if (isOverflowMenuShowing()) { mOverflowPopup.picked(it); return; }
        if (it == null || !it.hasSubMenu()) return;
        final int at = mShown.indexOf(it);
        mOverflowPopup = PopupMenu.showMenu(popupContext(), at >= 0 ? mMenuView.getChildAt(at) : mOverflow != null ? mOverflow : this, (megler.MenuImpl) it.getSubMenu(), Gravity.END, this::onItem, null);
    }
    private boolean onItem(MenuItem it) {
        if (mOnMenuItemClickListener != null && mOnMenuItemClickListener.onMenuItemClick(it)) return true;
        return false;
    }
    /* Which of the menu's items are on the bar, and which behind its overflow button. */
    private void share(ArrayList<MenuItem> bar, ArrayList<MenuItem> rest) {
        int maxActions = Math.max(2, (int) (megler.Native.screenWidth() / mD / 120));
        for (int i = 0; i < mMenu.size(); i++) {
            MenuItem it = mMenu.getItem(i);
            if (!it.isVisible()) continue;
            int show = ((megler.MenuImpl.Item) it).meglerShowAs();
            boolean always = (show & MenuItem.SHOW_AS_ACTION_ALWAYS) != 0, ifRoom = (show & MenuItem.SHOW_AS_ACTION_IF_ROOM) != 0;
            if ((always || (ifRoom && bar.size() < maxActions)) && (it.getActionView() != null || it.getIcon() != null || it.getTitle() != null)) bar.add(it);
            else rest.add(it);
        }
    }
    /* What an item is on the bar: the view the app gave it, a picture or its words. */
    private static Object shownAs(MenuItem it) {
        if (it.getActionView() != null) return it.getActionView();
        return it.getIcon() != null && (((megler.MenuImpl.Item) it).meglerShowAs() & MenuItem.SHOW_AS_ACTION_WITH_TEXT) == 0 ? ImageButton.class : Button.class;
    }
    private final ArrayList<MenuItem> mShown = new ArrayList<>();
    private final ArrayList<Object> mShownAs = new ArrayList<>();
    /**
     * Megler: the menu's items changed. The buttons are made anew only when others are to be on the bar; else each is told what
     * its item has now (a search view on the bar keeps the focus while the item beside it is greyed out).
     */
    public void meglerMenuChanged() {
        ArrayList<MenuItem> bar = new ArrayList<>(), rest = new ArrayList<>();
        ArrayList<Object> as = new ArrayList<>();
        if (mMenu != null) share(bar, rest);
        for (MenuItem it : bar) as.add(shownAs(it));
        boolean same = bar.equals(mShown) && as.equals(mShownAs) && (mOverflow != null) == !rest.isEmpty();
        for (int i = 0; same && i < as.size(); i++) if (as.get(i) instanceof View && ((View) as.get(i)).getParent() != mMenuView) same = false;
        if (!same) {
            mMenuView.removeAllViews();
            mOverflow = null;
            mShown.clear(); mShown.addAll(bar);
            mShownAs.clear(); mShownAs.addAll(as);
            for (int i = 0; i < bar.size(); i++) {
                final MenuItem it = bar.get(i);
                View v;
                if (as.get(i) instanceof View) { v = (View) as.get(i); if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v); }
                else {
                    if (as.get(i) == ImageButton.class) v = iconButton();
                    else { Button b = new Button(getContext(), null, 0); b.setBackground(null); b.setTextColor(foreground()); b.setAllCaps(true); b.setPadding((int) (12 * mD), 0, (int) (12 * mD), 0); b.setMinHeight((int) (48 * mD)); b.setMinimumHeight((int) (48 * mD)); b.setGravity(Gravity.CENTER); v = b; }
                    v.setOnClickListener(x -> { if (it.isEnabled()) { ((megler.MenuImpl.Item) it).meglerInvoke(this::onItem); picked(it); } });
                }
                mMenuView.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (!rest.isEmpty()) {
                mOverflow = iconButton();
                mOverflow.setImageDrawable(mOverflowIcon != null ? mOverflowIcon : new OverflowDrawable(foreground(), mD));
                mOverflow.clearColorFilter();
                mOverflow.setContentDescription(getContext().getString(megler.IR.string.action_menu_overflow_description));
                mOverflow.setTooltipText(mOverflow.getContentDescription());
                mOverflow.setOnClickListener(v -> showOverflow());
                mMenuView.addView(mOverflow);
            }
            requestLayout();
        }
        for (int i = 0; i < bar.size(); i++) {
            MenuItem it = bar.get(i);
            View v = mMenuView.getChildAt(i);
            CharSequence says = it.getContentDescription() != null ? it.getContentDescription() : it.getTitle();
            if (as.get(i) == ImageButton.class) {
                ImageButton b = (ImageButton) v;
                if (b.getDrawable() != it.getIcon()) b.setImageDrawable(it.getIcon());
                b.clearColorFilter();
                b.setContentDescription(says);
                /* (A picture says what it is for under a finger that stays.) */
                b.setTooltipText(it.getTooltipText() != null ? it.getTooltipText() : it.getTitle());
            } else if (as.get(i) == Button.class) {
                if (!android.text.TextUtils.equals(((Button) v).getText(), it.getTitleCondensed())) ((Button) v).setText(it.getTitleCondensed());
                if (it.getContentDescription() != null) v.setContentDescription(says);
                v.setTooltipText(it.getTooltipText());
            }
            v.setEnabled(it.isEnabled());
        }
    }
    private Context popupContext() { return mPopupTheme != 0 ? new ContextThemeWrapper(getContext(), mPopupTheme) : getContext(); }
    private void showOverflow() {
        ArrayList<MenuItem> bar = new ArrayList<>(), rest = new ArrayList<>();
        share(bar, rest);
        mOverflowPopup = PopupMenu.showMenu(popupContext(), mOverflow != null ? mOverflow : this, megler.MenuImpl.viewOf(getContext(), rest), Gravity.END, this::onItem, null);
    }
    /** Three dots. */
    static final class OverflowDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private final float d;
        OverflowDrawable(int color, float d) { p.setColor(color); this.d = d; }
        @Override public void draw(Canvas c) { android.graphics.Rect b = getBounds(); float cx = b.exactCenterX(), cy = b.exactCenterY(); for (int i = -1; i <= 1; i++) c.drawCircle(cx, cy + i * 6 * d, 2 * d, p); }
        @Override public int getIntrinsicWidth() { return (int) (24 * d); } @Override public int getIntrinsicHeight() { return (int) (24 * d); }
        @Override public void setAlpha(int a) { p.setAlpha(a); } @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); } @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
    // ---- layout: [nav][logo][title/subtitle][app children...] ... [menu]
    @Override protected void onMeasure(int ws, int hs) {
        int width = 0, height = 0, state = 0;
        int avail = MeasureSpec.getSize(ws);
        int childHs = getChildMeasureSpec(hs, getPaddingTop() + getPaddingBottom(), ViewGroup.LayoutParams.WRAP_CONTENT);
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            if (isSystem(c)) c.measure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST), childHs);
            else measureChildWithMargins(c, ws, 0, hs, 0);
            height = Math.max(height, c.getMeasuredHeight() + (c.getLayoutParams() instanceof MarginLayoutParams ? ((MarginLayoutParams) c.getLayoutParams()).topMargin + ((MarginLayoutParams) c.getLayoutParams()).bottomMargin : 0));
            state = combineMeasuredStates(state, c.getMeasuredState());
        }
        int titleH = (mTitleTextView != null && mTitleTextView.getVisibility() != GONE ? mTitleTextView.getMeasuredHeight() : 0) + (mSubtitleTextView != null && mSubtitleTextView.getVisibility() != GONE ? mSubtitleTextView.getMeasuredHeight() : 0);
        height = Math.max(Math.max(height, titleH) + getPaddingTop() + getPaddingBottom(), getSuggestedMinimumHeight());
        width = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? avail : avail;
        setMeasuredDimension(resolveSizeAndState(width, ws, state), resolveSizeAndState(height, hs, state << MEASURED_HEIGHT_STATE_SHIFT));
    }
    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t, pt = getPaddingTop(), pb = getPaddingBottom();
        int left = getPaddingLeft(), right = w - getPaddingRight();
        if (mNavButton != null && mNavButton.getVisibility() != GONE) { left = placeV(mNavButton, left + (int) (4 * mD), h, pt, pb) ; }
        int menuW = mMenuView.getMeasuredWidth();
        if (mMenuView.getChildCount() > 0) { int x = right - menuW - (int) (4 * mD); placeAt(mMenuView, x, h, pt, pb); right = x; }
        else mMenuView.layout(right, 0, right, 0);
        left = Math.max(left, getPaddingLeft() + mContentInsetStart);
        if (mNavButton != null && mNavButton.getVisibility() != GONE) left = Math.max(left, mNavButton.getRight() + (int) (16 * mD));
        if (mLogoView != null && mLogoView.getVisibility() != GONE) left = placeV(mLogoView, left, h, pt, pb) + (int) (8 * mD);
        left += mTitleMargin;
        boolean hasTitle = mTitleTextView != null && mTitleTextView.getVisibility() != GONE, hasSub = mSubtitleTextView != null && mSubtitleTextView.getVisibility() != GONE;
        if (hasTitle || hasSub) {
            int th = (hasTitle ? mTitleTextView.getMeasuredHeight() : 0) + (hasSub ? mSubtitleTextView.getMeasuredHeight() : 0);
            int y = pt + (h - pt - pb - th) / 2, tw = 0;
            if (hasTitle) { int mw = Math.min(mTitleTextView.getMeasuredWidth(), Math.max(0, right - left)); if (mw != mTitleTextView.getMeasuredWidth()) mTitleTextView.measure(MeasureSpec.makeMeasureSpec(mw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(mTitleTextView.getMeasuredHeight(), MeasureSpec.EXACTLY)); mTitleTextView.layout(left, y, left + mw, y + mTitleTextView.getMeasuredHeight()); y += mTitleTextView.getMeasuredHeight(); tw = mw; }
            if (hasSub) { int mw = Math.min(mSubtitleTextView.getMeasuredWidth(), Math.max(0, right - left)); if (mw != mSubtitleTextView.getMeasuredWidth()) mSubtitleTextView.measure(MeasureSpec.makeMeasureSpec(mw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(mSubtitleTextView.getMeasuredHeight(), MeasureSpec.EXACTLY)); mSubtitleTextView.layout(left, y, left + mw, y + mSubtitleTextView.getMeasuredHeight()); tw = Math.max(tw, mw); }
            left += tw + (int) (16 * mD);
        }
        // the app's own children: by their gravity in the space that is left
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE || isSystem(c)) continue;
            LayoutParams lp = c.getLayoutParams() instanceof LayoutParams ? (LayoutParams) c.getLayoutParams() : null;
            int cw = c.getMeasuredWidth(), ch = c.getMeasuredHeight();
            int g = lp != null ? lp.gravity : Gravity.NO_GRAVITY;
            int hg = Gravity.getAbsoluteGravity(g, getLayoutDirection()) & Gravity.HORIZONTAL_GRAVITY_MASK, vg = g & Gravity.VERTICAL_GRAVITY_MASK;
            int ml = lp != null ? lp.leftMargin : 0, mr = lp != null ? lp.rightMargin : 0, mt = lp != null ? lp.topMargin : 0, mb = lp != null ? lp.bottomMargin : 0;
            int x;
            if (hg == Gravity.CENTER_HORIZONTAL) x = Math.max(left, (w - cw) / 2);
            else if (hg == Gravity.RIGHT) { x = right - mr - cw; right = x - ml; }
            else { x = left + ml; left = x + cw + mr; }
            int y = vg == Gravity.TOP ? pt + mt : vg == Gravity.BOTTOM ? h - pb - mb - ch : pt + (h - pt - pb - ch) / 2;
            c.layout(x, y, x + Math.min(cw, Math.max(0, w - x)), y + ch);
        }
    }
    private int placeV(View v, int x, int h, int pt, int pb) { int cw = v.getMeasuredWidth(), ch = v.getMeasuredHeight(), y = pt + (h - pt - pb - ch) / 2; v.layout(x, y, x + cw, y + ch); return x + cw; }
    private void placeAt(View v, int x, int h, int pt, int pb) { placeV(v, x, h, pt, pb); }
    @Override protected boolean checkLayoutParams(ViewGroup.LayoutParams p) { return p instanceof LayoutParams; }
    @Override public LayoutParams generateLayoutParams(AttributeSet a) { return new LayoutParams(getContext(), a); }
    @Override protected LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) { if (p instanceof LayoutParams) return new LayoutParams((LayoutParams) p); if (p instanceof MarginLayoutParams) return new LayoutParams((MarginLayoutParams) p); return new LayoutParams(p); }
    @Override protected LayoutParams generateDefaultLayoutParams() { return new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    /* Toolbars eat touches, as Android's, but a toolbar made clickable hears its click: the gesture goes to View's handling
       until that refuses its first event (Android's mEatingTouch). */
    private boolean mEatingTouch;
    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) mEatingTouch = false;
        if (!mEatingTouch) {
            boolean handled = super.onTouchEvent(e);
            if (action == MotionEvent.ACTION_DOWN && !handled) mEatingTouch = true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) mEatingTouch = false;
        return true;
    }
    @Override public CharSequence getAccessibilityClassName() { return Toolbar.class.getName(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public boolean canShowOverflowMenu() { return false; }
    public java.lang.CharSequence getCollapseContentDescription() { return (java.lang.CharSequence) megler.Fill.get(meglerFill, "CollapseContentDescription"); }
    public android.graphics.drawable.Drawable getCollapseIcon() { return (android.graphics.drawable.Drawable) megler.Fill.get(meglerFill, "CollapseIcon"); }
    public boolean isOverflowMenuShowPending() { return false; }
    public boolean isTitleTruncated() { return false; }
    public void setCollapseContentDescription(int p0) { meglerFill = megler.Fill.put(meglerFill, "CollapseContentDescription", Integer.valueOf(p0)); }
    public void setCollapseContentDescription(java.lang.CharSequence p0) { meglerFill = megler.Fill.put(meglerFill, "CollapseContentDescription", p0); }
    public void setCollapseIcon(int p0) { meglerFill = megler.Fill.put(meglerFill, "CollapseIcon", Integer.valueOf(p0)); }
    public void setCollapseIcon(android.graphics.drawable.Drawable p0) { meglerFill = megler.Fill.put(meglerFill, "CollapseIcon", p0); }
    public void setCollapsible(boolean p0) {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class InspectionCompanion implements android.view.inspector.InspectionCompanion {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public InspectionCompanion() {}
        public void mapProperties(android.view.inspector.PropertyMapper p0) {}
        public void readProperties(android.widget.Toolbar p0, android.view.inspector.PropertyReader p1) {}
        public void readProperties(java.lang.Object p0, android.view.inspector.PropertyReader p1) {}
    }
    // ---- end of generated nested classes
}

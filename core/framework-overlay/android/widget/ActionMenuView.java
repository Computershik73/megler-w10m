package android.widget;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;

/**
 * A menu's items as a row of actions, those there is no room for behind a button with three dots: what a Toolbar has at its end, and what an app may put anywhere. Megler's own: the items
 * that get a place are chosen as Android's ActionMenuPresenter chooses them (flagActionItems), their buttons have the theme's styles, and the rest are shown by PopupMenu.
 */
public class ActionMenuView extends LinearLayout {
    public interface OnMenuItemClickListener { boolean onMenuItemClick(MenuItem item); }
    /** @hide */
    public interface ActionMenuChildView { boolean needsDividerBefore(); boolean needsDividerAfter(); }
    public static class LayoutParams extends LinearLayout.LayoutParams {
        /** @hide */ public boolean isOverflowButton, expandable, preventEdgeOffset, expanded;
        /** @hide */ public int cellsUsed, extraPixels;
        public LayoutParams(Context c, AttributeSet attrs) { super(c, attrs); }
        public LayoutParams(ViewGroup.LayoutParams other) { super(other); }
        public LayoutParams(LayoutParams other) { super((LinearLayout.LayoutParams) other); isOverflowButton = other.isOverflowButton; }
        public LayoutParams(int width, int height) { super(width, height); }
        /** @hide */
        public LayoutParams(int width, int height, boolean isOverflowButton) { super(width, height); this.isOverflowButton = isOverflowButton; }
    }

    private Context mPopupContext;
    private int mPopupTheme;
    private megler.MenuImpl mMenu;
    private OnMenuItemClickListener mListener;
    private Drawable mOverflowIcon;
    private ImageButton mOverflow;
    private PopupMenu.Shown mPopup;
    /* The items that have a place, what each is shown as there, and those behind the button. */
    private final ArrayList<MenuItem> mShown = new ArrayList<>(), mRest = new ArrayList<>();
    private final ArrayList<Object> mShownAs = new ArrayList<>();

    public ActionMenuView(Context context) { this(context, null); }
    public ActionMenuView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setBaselineAligned(false);
        setGravity(Gravity.CENTER_VERTICAL);
        mPopupContext = context;
    }
    public void setPopupTheme(int resId) {
        if (mPopupTheme == resId) return;
        mPopupTheme = resId;
        mPopupContext = resId == 0 ? getContext() : new ContextThemeWrapper(getContext(), resId);
    }
    public int getPopupTheme() { return mPopupTheme; }
    public void setOnMenuItemClickListener(OnMenuItemClickListener listener) { mListener = listener; }
    public Menu getMenu() {
        if (mMenu == null) {
            mMenu = new megler.MenuImpl(getContext()).meglerHolder(this::onItem, this::picked);
            mMenu.meglerOnChange(this::changed);
        }
        return mMenu;
    }
    /** @hide */
    public megler.MenuImpl peekMenu() { return mMenu; }
    private boolean onItem(MenuItem it) { return mListener != null && mListener.onMenuItemClick(it); }
    /* A change of the menu's items is seen with the main thread's next turn, however many there were. */
    private boolean mPosted;
    private void changed() { if (!mPosted) { mPosted = true; post(() -> { mPosted = false; meglerMenuChanged(); }); } }
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (mMenu == null) return;
        final boolean open = isOverflowMenuShowing();
        meglerMenuChanged();
        if (open) { hideOverflowMenu(); showOverflowMenu(); }
    }

    // ---- the overflow menu

    public void setOverflowIcon(Drawable icon) { mOverflowIcon = icon; if (mOverflow != null) mOverflow.setImageDrawable(icon); }
    public Drawable getOverflowIcon() { return mOverflow != null ? mOverflow.getDrawable() : mOverflowIcon; }
    public boolean showOverflowMenu() {
        if (mMenu == null || isOverflowMenuShowing()) return false;
        share(new ArrayList<>(), mRest);
        mPopup = PopupMenu.showMenu(mPopupContext, mOverflow != null ? mOverflow : this, megler.MenuImpl.viewOf(getContext(), mRest), Gravity.END, this::onItem, () -> told(false));
        if (mPopup != null) told(true);
        return mPopup != null;
    }
    public boolean hideOverflowMenu() {
        final boolean was = isOverflowMenuShowing();
        if (was) mPopup.dismiss();
        return was;
    }
    public boolean isOverflowMenuShowing() { return mPopup != null && mPopup.isShowing(); }
    public void dismissPopupMenus() { hideOverflowMenu(); }
    /** (Off the screen: so is its menu.) */
    @Override public void onDetachedFromWindow() { super.onDetachedFromWindow(); dismissPopupMenus(); }
    /** @hide */
    public boolean isOverflowMenuShowPending() { return false; }
    /** @hide */
    public boolean isOverflowReserved() { return true; }
    /** @hide */
    public void setOverflowReserved(boolean reserved) {}
    /** Megler: who hears that the overflow menu opens and closes (an action bar's OnMenuVisibilityListener). */
    private java.util.function.Consumer<Boolean> mTold;
    public void meglerOnOverflow(java.util.function.Consumer<Boolean> told) { mTold = told; }
    private void told(boolean open) { if (mTold != null) mTold.accept(open); }
    /* An item was picked, by a finger or by the app: the open list goes, or the item's own menu comes in its place, else by its button. */
    private void picked(MenuItem it) {
        if (isOverflowMenuShowing()) { mPopup.picked(it); return; }
        if (it == null || !it.hasSubMenu()) return;
        final int at = mShown.indexOf(it);
        mPopup = PopupMenu.showMenu(mPopupContext, at >= 0 ? getChildAt(at) : mOverflow != null ? mOverflow : this, (megler.MenuImpl) it.getSubMenu(), Gravity.END, this::onItem, null);
    }

    // ---- which items have a place, and what they are there

    /* As ActionMenuPresenter.flagActionItems, with ActionBarPolicy's numbers: those that ask for one always have it; those that ask "if there is room" as long as
       there are places left and half the screen's width; a group is on the bar whole or not at all. */
    private void share(ArrayList<MenuItem> bar, ArrayList<MenuItem> rest) {
        final Configuration c = getResources().getConfiguration();
        final int w = c.screenWidthDp, h = c.screenHeightDp;
        int places = c.smallestScreenWidthDp > 600 || w > 960 && h > 720 || w > 720 && h > 960 ? 5 : w >= 500 || w > 640 && h > 480 || w > 480 && h > 640 ? 4 : w >= 360 ? 3 : 2;
        int room = getResources().getDisplayMetrics().widthPixels / 2 - px(48), first = 0, asked = 0;
        boolean over = false;
        final ArrayList<MenuItem> seen = new ArrayList<>();
        for (int i = 0; i < mMenu.size(); i++) {
            final MenuItem it = mMenu.getItem(i);
            if (!it.isVisible()) continue;
            seen.add(it);
            if ((showAs(it) & (MenuItem.SHOW_AS_ACTION_ALWAYS | MenuItem.SHOW_AS_ACTION_IF_ROOM)) != 0) asked++; else over = true;
            if (it.isActionViewExpanded()) places = 0;          /* (its view has the bar: the others wait behind the button) */
        }
        if (over || asked > places) places--;
        final android.util.SparseBooleanArray groups = new android.util.SparseBooleanArray();
        bar.clear();
        rest.clear();
        for (MenuItem it : seen) {
            final boolean always = (showAs(it) & MenuItem.SHOW_AS_ACTION_ALWAYS) != 0, wish = (showAs(it) & MenuItem.SHOW_AS_ACTION_IF_ROOM) != 0;
            if (always) {
                final int wide = width(it);
                room -= wide;
                if (first == 0) first = wide;
                if (it.getGroupId() != 0) groups.put(it.getGroupId(), true);
                bar.add(it);
                continue;
            }
            final boolean in = groups.get(it.getGroupId());
            boolean has = wish && (places > 0 || in) && room > 0;
            if (has) {
                final int wide = width(it);
                room -= wide;
                if (first == 0) first = wide;
                has = room + first > 0;
            }
            if (has && it.getGroupId() != 0) groups.put(it.getGroupId(), true);
            else if (wish && in) {                          /* (no room for the last of a group: none of it is here) */
                groups.put(it.getGroupId(), false);
                for (int k = bar.size() - 1; k >= 0; k--) if (bar.get(k).getGroupId() == it.getGroupId()) { bar.remove(k); places++; }
            }
            if (has) { places--; bar.add(it); }
        }
        for (MenuItem it : seen) if (!bar.contains(it)) rest.add(it);
    }
    private static int showAs(MenuItem it) { return ((megler.MenuImpl.Item) it).meglerShowAs(); }
    private int px(float dp) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()); }
    /* How wide it would be. */
    private int width(MenuItem it) {
        final Object as = shownAs(it);
        if (as instanceof View) {
            final View v = (View) as;
            if (v.getParent() != this || v.getMeasuredWidth() == 0) v.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
            return v.getMeasuredWidth();
        }
        if (as == ImageButton.class) return Math.max(px(48), it.getIcon().getIntrinsicWidth());
        final View v = button(it, as);
        v.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
        return v.getMeasuredWidth();
    }
    /* What an item is here: the view the app gave it, a picture or its words. */
    private static Object shownAs(MenuItem it) {
        if (!((megler.MenuImpl.Item) it).meglerCollapsible() && it.getActionView() != null) return it.getActionView();
        return it.getIcon() != null && (showAs(it) & MenuItem.SHOW_AS_ACTION_WITH_TEXT) == 0 ? ImageButton.class : Button.class;
    }
    private View button(MenuItem it, Object as) {
        final View v;
        if (as == ImageButton.class) {
            final ImageButton b = new ImageButton(getContext(), null, android.R.attr.actionButtonStyle);
            b.setScaleType(ImageView.ScaleType.CENTER);
            b.setMinimumWidth(px(48));
            v = b;
        } else {
            final Button b = new Button(getContext(), null, android.R.attr.actionButtonStyle);
            final TypedArray a = getContext().obtainStyledAttributes(new int[] { android.R.attr.actionMenuTextAppearance, android.R.attr.actionMenuTextColor });
            if (a.getResourceId(0, 0) != 0) b.setTextAppearance(a.getResourceId(0, 0));
            final android.content.res.ColorStateList color = a.getColorStateList(1);
            if (color != null) b.setTextColor(color);
            a.recycle();
            b.setSingleLine(true);
            b.setGravity(Gravity.CENTER);
            b.setText(it.getTitleCondensed());
            v = b;
        }
        v.setMinimumHeight(px(48));
        return v;
    }
    /**
     * Megler: the menu's items changed. The buttons are made anew only when others are to be here; else each is told what its item has now (a search view on the bar
     * keeps the focus while the item beside it is greyed out).
     */
    public void meglerMenuChanged() {
        final ArrayList<MenuItem> bar = new ArrayList<>(), rest = new ArrayList<>();
        final ArrayList<Object> as = new ArrayList<>();
        if (mMenu != null) share(bar, rest);
        for (MenuItem it : bar) as.add(shownAs(it));
        boolean same = bar.equals(mShown) && as.equals(mShownAs) && (mOverflow != null) == !rest.isEmpty();
        for (int i = 0; same && i < as.size(); i++) if (as.get(i) instanceof View && ((View) as.get(i)).getParent() != this) same = false;
        mRest.clear();
        mRest.addAll(rest);
        if (!same) {
            removeAllViews();
            mOverflow = null;
            mShown.clear(); mShown.addAll(bar);
            mShownAs.clear(); mShownAs.addAll(as);
            for (int i = 0; i < bar.size(); i++) {
                final MenuItem it = bar.get(i);
                final View v;
                if (as.get(i) instanceof View) {
                    v = (View) as.get(i);
                    if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
                } else {
                    v = button(it, as.get(i));
                    v.setOnClickListener(x -> { if (it.isEnabled()) { ((megler.MenuImpl.Item) it).meglerInvoke(this::onItem); picked(it); } });
                }
                final ViewGroup.LayoutParams was = as.get(i) instanceof View ? v.getLayoutParams() : null;
                addView(v, was == null ? generateDefaultLayoutParams() : generateLayoutParams(was));
            }
            if (!rest.isEmpty()) {
                mOverflow = new ImageButton(getContext(), null, android.R.attr.actionOverflowButtonStyle);
                if (mOverflowIcon != null || mOverflow.getDrawable() == null) mOverflow.setImageDrawable(mOverflowIcon != null ? mOverflowIcon : getContext().getDrawable(megler.IR.drawable.ic_menu_moreoverflow_material));
                mOverflow.setContentDescription(getContext().getString(megler.IR.string.action_menu_overflow_description));
                mOverflow.setTooltipText(mOverflow.getContentDescription());
                mOverflow.setOnClickListener(v -> showOverflowMenu());
                final LayoutParams lp = generateOverflowButtonLayoutParams();
                addView(mOverflow, lp);
            }
            requestLayout();
        }
        for (int i = 0; i < bar.size(); i++) {
            final MenuItem it = bar.get(i);
            final View v = getChildAt(i);
            final CharSequence says = it.getContentDescription() != null ? it.getContentDescription() : it.getTitle();
            if (as.get(i) == ImageButton.class) {
                final ImageButton b = (ImageButton) v;
                if (b.getDrawable() != it.getIcon()) b.setImageDrawable(it.getIcon());
                b.setContentDescription(says);
                /* (A picture says what it is for under a finger that stays.) */
                b.setTooltipText(it.getTooltipText() != null ? it.getTooltipText() : it.getTitle());
            } else if (as.get(i) == Button.class) {
                if (!android.text.TextUtils.equals(((Button) v).getText(), it.getTitleCondensed())) ((Button) v).setText(it.getTitleCondensed());
                if (it.getContentDescription() != null) v.setContentDescription(says);
                v.setTooltipText(it.getTooltipText());
            }
            if (!(as.get(i) instanceof View)) {
                v.setEnabled(it.isEnabled());
                /* (Its own view is in the bar's place: nothing of it here.) */
                v.setVisibility(it.isActionViewExpanded() ? GONE : VISIBLE);
            }
        }
    }

    @Override protected LayoutParams generateDefaultLayoutParams() {
        final LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_VERTICAL;
        return lp;
    }
    @Override public LayoutParams generateLayoutParams(AttributeSet attrs) { return new LayoutParams(getContext(), attrs); }
    @Override protected LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) {
        if (p == null) return generateDefaultLayoutParams();
        final LayoutParams lp = p instanceof LayoutParams ? new LayoutParams((LayoutParams) p) : new LayoutParams(p);
        if (lp.gravity <= Gravity.NO_GRAVITY) lp.gravity = Gravity.CENTER_VERTICAL;
        return lp;
    }
    @Override protected boolean checkLayoutParams(ViewGroup.LayoutParams p) { return p instanceof LayoutParams; }
    /** @hide */
    public LayoutParams generateOverflowButtonLayoutParams() { final LayoutParams lp = generateDefaultLayoutParams(); lp.isOverflowButton = true; return lp; }
}

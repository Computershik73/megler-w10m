package megler;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.view.*;
import java.util.ArrayList;

/**
 * A menu's items, kept in order; nothing is drawn from it except what an action bar chooses to show. The bar that shows them hears
 * of each change (meglerOnChange), as Android's MenuBuilder tells its presenters: an app that finds an item and hides it, or gives
 * it another icon, sees that on the bar without saying so.
 */
public class MenuImpl implements Menu, SubMenu, ContextMenu {
    private final Context mContext;
    final ArrayList<Item> mItems = new ArrayList<>();
    private Item mParent;
    private CharSequence mHeader;
    private Drawable mHeaderIcon;
    private View mHeaderView;
    private ContextMenu.ContextMenuInfo mInfo;
    private Runnable mOnChange;
    private int mDefaultShowAs;
    public MenuImpl(Context c) { mContext = c; }
    /** What is told of each change of the items or of one of them (it may come many times over before the bar is drawn again). */
    public void meglerOnChange(Runnable r) { mOnChange = r; }
    /** How items added without a word of it are shown (an action mode's: as actions where there is room). */
    public MenuImpl meglerDefaultShowAs(int a) { mDefaultShowAs = a; return this; }
    private void changed() { if (mOnChange != null) mOnChange.run(); }
    /** What the items added from now on are of, for a context menu's listeners (MenuItem.getMenuInfo): the row of a list. */
    public void meglerInfo(ContextMenu.ContextMenuInfo i) { mInfo = i; }
    public CharSequence meglerHeaderTitle() { return mHeader; }
    public Drawable meglerHeaderIcon() { return mHeaderIcon; }
    public View meglerHeaderView() { return mHeaderView; }
    /** A menu showing the given items (they stay the originals: clicks reach their listeners). */
    public static MenuImpl viewOf(Context c, java.util.List<MenuItem> items) { MenuImpl m = new MenuImpl(c); for (MenuItem i : items) m.mItems.add((Item) i); return m; }
    public class Item implements MenuItem {
        int id, group, order; CharSequence title, condensed; Drawable icon; Intent intent; boolean checkable, checked, visible = true, enabled = true;
        char numeric, alpha; OnMenuItemClickListener click; View actionView; ActionProvider provider; MenuImpl sub; int showAs; OnActionExpandListener expand;
        Tint tint; CharSequence description, tooltip;
        ContextMenu.ContextMenuInfo info; boolean exclusive;
        private Tint tint() { if (tint == null) tint = new Tint(); return tint; }
        @Override public MenuItem setIconTintList(android.content.res.ColorStateList t) { tint().colours(t); return iconTinted(); } @Override public android.content.res.ColorStateList getIconTintList() { return Tint.colours(tint); }
        @Override public MenuItem setIconTintMode(android.graphics.PorterDuff.Mode m) { return setIconTintBlendMode(Tint.blend(m)); } @Override public android.graphics.PorterDuff.Mode getIconTintMode() { return Tint.porterDuff(tint); }
        @Override public MenuItem setIconTintBlendMode(android.graphics.BlendMode m) { tint().mode(m); return iconTinted(); } @Override public android.graphics.BlendMode getIconTintBlendMode() { return Tint.mode(tint); }
        /* The item's icon is tinted itself, as Android's MenuItemImpl gives it, for whoever shows it: a bar, a list of the rest, the app. */
        private MenuItem iconTinted() { if (icon != null) icon = Tint.apply(tint, icon, icon.getState()); changed(); return this; }
        @Override public MenuItem setContentDescription(CharSequence d) { description = d; changed(); return this; } @Override public CharSequence getContentDescription() { return description; }
        @Override public MenuItem setTooltipText(CharSequence t) { tooltip = t; return this; } @Override public CharSequence getTooltipText() { return tooltip; }
        public SubMenu meglerSubMenu() { if (sub == null) { sub = new MenuImpl(mContext); sub.mParent = this; sub.mHeader = title; } return sub; }
        public int getItemId() { return id; } public int getGroupId() { return group; } public int getOrder() { return order; }
        public MenuItem setTitle(CharSequence t) { title = t; changed(); return this; } public MenuItem setTitle(int r) { return setTitle(mContext.getText(r)); } public CharSequence getTitle() { return title; }
        public MenuItem setTitleCondensed(CharSequence t) { condensed = t; return this; } public CharSequence getTitleCondensed() { return condensed != null ? condensed : title; }
        public MenuItem setIcon(Drawable d) { icon = d; return iconTinted(); } public MenuItem setIcon(int r) { return setIcon(r == 0 ? null : mContext.getDrawable(r)); } public Drawable getIcon() { return icon; }
        public MenuItem setIntent(Intent i) { intent = i; return this; } public Intent getIntent() { return intent; }
        public MenuItem setShortcut(char n, char a) { numeric = n; alpha = a; return this; } public MenuItem setNumericShortcut(char c) { numeric = c; return this; } public char getNumericShortcut() { return numeric; }
        public MenuItem setAlphabeticShortcut(char c) { alpha = c; return this; } public char getAlphabeticShortcut() { return alpha; }
        public MenuItem setCheckable(boolean c) { checkable = c; return this; } public boolean isCheckable() { return checkable; }
        /** (Of a group of which one is checked at a time, this one: the others are not.) */
        public MenuItem setChecked(boolean c) {
            if (!exclusive) checked = c;
            else for (Item i : mItems) if (i.group == group && i.exclusive && i.checkable) i.checked = i == this;
            changed();
            return this;
        }
        public boolean isChecked() { return checked; }
        public void meglerExclusive(boolean e) { exclusive = e; }
        public boolean meglerIsExclusive() { return exclusive; }
        public MenuItem setVisible(boolean v) { if (visible != v) { visible = v; changed(); } return this; } public boolean isVisible() { return visible; }
        public MenuItem setEnabled(boolean e) { if (enabled != e) { enabled = e; changed(); } return this; } public boolean isEnabled() { return enabled; }
        public boolean hasSubMenu() { return sub != null; } public SubMenu getSubMenu() { return sub; }
        public MenuItem setOnMenuItemClickListener(OnMenuItemClickListener l) { click = l; return this; }
        public ContextMenu.ContextMenuInfo getMenuInfo() { return info; }
        public void setShowAsAction(int a) { if (showAs != a) { showAs = a; changed(); } } public MenuItem setShowAsActionFlags(int a) { setShowAsAction(a); return this; } public int meglerShowAs() { return showAs; }
        public MenuItem setActionView(View v) { actionView = v; changed(); return this; } public MenuItem setActionView(int r) { return setActionView(LayoutInflater.from(mContext).inflate(r, null)); } public View getActionView() { return actionView; }
        public MenuItem setActionProvider(ActionProvider p) { provider = p; return this; } public ActionProvider getActionProvider() { return provider; }
        public boolean expandActionView() { return expand == null || expand.onMenuItemActionExpand(this); } public boolean collapseActionView() { return expand == null || expand.onMenuItemActionCollapse(this); }
        public boolean isActionViewExpanded() { return false; } public MenuItem setOnActionExpandListener(OnActionExpandListener l) { expand = l; return this; }
        /**
         * Clicked, as Android's MenuItemImpl.invoke: its own listener is asked first, then whoever has the menu (the activity's
         * onOptionsItemSelected, a toolbar's listener, an action mode's callback), and last its intent is started.
         */
        public boolean meglerInvoke(java.util.function.Predicate<MenuItem> menu) {
            if (click != null && click.onMenuItemClick(this)) return true;
            if (menu != null && menu.test(this)) return true;
            if (intent != null) {
                try { mContext.startActivity(intent); return true; }
                catch (android.content.ActivityNotFoundException e) { android.util.Log.e("MenuItemImpl", "Can't find activity to handle intent; ignoring", e); }
            }
            return provider != null && provider.onPerformDefaultAction();
        }
        public boolean meglerInvoke() { return meglerInvoke(null); }
    }
    /* Where Android has the items of a category among the others: selected ones' alternatives, none, alternatives, secondary, containers, the system's. */
    private static final int[] CATEGORIES = { 1, 4, 5, 3, 2, 0 };
    private static int place(int order) {
        final int category = (order & 0xffff0000) >> 16;
        if (category < 0 || category >= CATEGORIES.length) throw new IllegalArgumentException("order does not contain a valid category.");
        return CATEGORIES[category] << 16 | order & 0xffff;
    }
    private Item addInternal(int group, int id, int order, CharSequence title) {
        Item it = new Item();
        it.group = group; it.id = id; it.order = order; it.title = title; it.showAs = mDefaultShowAs; it.info = mInfo;
        final int place = place(order);
        int i = 0;
        while (i < mItems.size() && place(mItems.get(i).order) <= place) i++;
        mItems.add(i, it);
        changed();
        return it;
    }
    public MenuItem add(CharSequence t) { return addInternal(0, 0, 0, t); }
    public MenuItem add(int r) { return addInternal(0, 0, 0, mContext.getText(r)); }
    public MenuItem add(int g, int id, int o, CharSequence t) { return addInternal(g, id, o, t); }
    public MenuItem add(int g, int id, int o, int r) { return addInternal(g, id, o, mContext.getText(r)); }
    public SubMenu addSubMenu(CharSequence t) { return addInternal(0, 0, 0, t).meglerSubMenu(); }
    public SubMenu addSubMenu(int r) { return addInternal(0, 0, 0, mContext.getText(r)).meglerSubMenu(); }
    public SubMenu addSubMenu(int g, int id, int o, CharSequence t) { return addInternal(g, id, o, t).meglerSubMenu(); }
    public SubMenu addSubMenu(int g, int id, int o, int r) { return addInternal(g, id, o, mContext.getText(r)).meglerSubMenu(); }
    public int addIntentOptions(int g, int id, int o, android.content.ComponentName c, Intent[] s, Intent i, int f, MenuItem[] out) { return 0; }
    /** (The first of that number alone, as Android's: many an item has none, which is 0.) */
    public void removeItem(int id) { for (int i = 0; i < mItems.size(); i++) if (mItems.get(i).id == id) { mItems.remove(i); changed(); return; } }
    public void removeGroup(int g) { for (int i = mItems.size() - 1; i >= 0; i--) if (mItems.get(i).group == g) mItems.remove(i); changed(); }
    public void clear() { mItems.clear(); changed(); }
    public void setGroupCheckable(int g, boolean c, boolean e) { for (Item i : mItems) if (i.group == g) { i.exclusive = e; i.checkable = c; } }
    public void setGroupVisible(int g, boolean v) { for (Item i : mItems) if (i.group == g) i.setVisible(v); }
    public void setGroupEnabled(int g, boolean e) { for (Item i : mItems) if (i.group == g) i.setEnabled(e); }
    public boolean hasVisibleItems() { for (Item i : mItems) if (i.visible) return true; return false; }
    public MenuItem findItem(int id) { for (Item i : mItems) { if (i.id == id) return i; if (i.sub != null) { MenuItem f = i.sub.findItem(id); if (f != null) return f; } } return null; }
    public int size() { return mItems.size(); }
    public MenuItem getItem(int i) { return mItems.get(i); }
    public void close() {}
    public boolean performShortcut(int k, KeyEvent e, int f) { return false; }
    public boolean isShortcutKey(int k, KeyEvent e) { return false; }
    public boolean performIdentifierAction(int id, int f) { MenuItem i = findItem(id); return i != null && ((Item) i).meglerInvoke(); }
    public void setQwertyMode(boolean q) {}
    public MenuImpl setHeaderTitle(int r) { return setHeaderTitle(mContext.getText(r)); }
    public MenuImpl setHeaderTitle(CharSequence t) { mHeader = t; mHeaderView = null; return this; }
    public MenuImpl setHeaderIcon(int r) { return setHeaderIcon(mContext.getDrawable(r)); }
    public MenuImpl setHeaderIcon(Drawable d) { mHeaderIcon = d; mHeaderView = null; return this; }
    public MenuImpl setHeaderView(View v) { mHeader = null; mHeaderIcon = null; mHeaderView = v; return this; }
    public void clearHeader() { mHeader = null; mHeaderIcon = null; mHeaderView = null; }
    public MenuImpl setIcon(int r) { if (mParent != null) mParent.setIcon(r); return this; }
    public MenuImpl setIcon(Drawable d) { if (mParent != null) mParent.setIcon(d); return this; }
    public MenuItem getItem() { return mParent; }
}

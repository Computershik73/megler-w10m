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
public class MenuImpl implements Menu {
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
    /*
     * A menu within one, and one of a view's that was pressed. An app asks a menu it is given which it is (`menu instanceof SubMenu`, and then its item), as Android's are three
     * classes: each menu here was all of them until 2026-12-29, and ZArchiver, told that its own menu opens, ended at the item this one is not of.
     */
    static final class Within extends MenuImpl implements SubMenu {
        Within(Context c) { super(c); }
        @Override public SubMenu setHeaderTitle(int r) { header(((MenuImpl) this).mContext.getText(r)); return this; }
        @Override public SubMenu setHeaderTitle(CharSequence t) { header(t); return this; }
        @Override public SubMenu setHeaderIcon(int r) { header(((MenuImpl) this).mContext.getDrawable(r)); return this; }
        @Override public SubMenu setHeaderIcon(Drawable d) { header(d); return this; }
        @Override public SubMenu setHeaderView(View v) { header(v); return this; }
        @Override public SubMenu setIcon(int r) { getItem().setIcon(r); return this; }
        @Override public SubMenu setIcon(Drawable d) { getItem().setIcon(d); return this; }
        @Override public MenuItem getItem() { return ((MenuImpl) this).mParent; }
    }
    public static final class OfView extends MenuImpl implements ContextMenu {
        public OfView(Context c) { super(c); }
        @Override public ContextMenu setHeaderTitle(int r) { header(((MenuImpl) this).mContext.getText(r)); return this; }
        @Override public ContextMenu setHeaderTitle(CharSequence t) { header(t); return this; }
        @Override public ContextMenu setHeaderIcon(int r) { header(((MenuImpl) this).mContext.getDrawable(r)); return this; }
        @Override public ContextMenu setHeaderIcon(Drawable d) { header(d); return this; }
        @Override public ContextMenu setHeaderView(View v) { header(v); return this; }
    }
    /** What is told of each change of the items or of one of them (it may come many times over before the bar is drawn again). */
    public void meglerOnChange(Runnable r) { mOnChange = r; }
    /** How items added without a word of it are shown (an action mode's: as actions where there is room). */
    public MenuImpl meglerDefaultShowAs(int a) { mDefaultShowAs = a; return this; }
    private void changed() { if (mOnChange != null) mOnChange.run(); }
    /*
     * Who has the menu and hears of a pick, whoever picks -- a finger, or the app (performIdentifierAction, a shortcut) --: an activity, a toolbar, a popup. And what
     * becomes of the list it is shown in then: closed, or an item's own menu in its place. A menu within one is its holder's too.
     */
    private java.util.function.Predicate<MenuItem> mHolder;
    private java.util.function.Consumer<MenuItem> mPicked;
    public MenuImpl meglerHolder(java.util.function.Predicate<MenuItem> holder, java.util.function.Consumer<MenuItem> picked) { mHolder = holder; mPicked = picked; return this; }
    private MenuImpl outer() { MenuImpl m = this; while (m.mParent != null) m = m.mParent.meglerMenu(); return m; }
    /** Who shows an item's own view where the bar was, for an item that is a button until it is picked (SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW): a toolbar. */
    public interface Expander {
        boolean expand(Item item);
        boolean collapse(Item item);
    }
    private Expander mExpander;
    public void meglerExpander(Expander e) { mExpander = e; }
    /** What the items added from now on are of, for a context menu's listeners (MenuItem.getMenuInfo): the row of a list. */
    public void meglerInfo(ContextMenu.ContextMenuInfo i) { mInfo = i; }
    public CharSequence meglerHeaderTitle() { return mHeader; }
    public Drawable meglerHeaderIcon() { return mHeaderIcon; }
    public View meglerHeaderView() { return mHeaderView; }
    /** A menu showing the given items (they stay the originals: clicks reach their listeners). */
    public static MenuImpl viewOf(Context c, java.util.List<MenuItem> items) { MenuImpl m = new MenuImpl(c); for (MenuItem i : items) m.mItems.add((Item) i); return m; }
    public class Item implements MenuItem {
        int id, group, order; CharSequence title, condensed; Drawable icon; Intent intent; boolean checkable, checked, visible = true, enabled = true;
        char numeric, alpha; int numericModifiers = KeyEvent.META_CTRL_ON, alphaModifiers = KeyEvent.META_CTRL_ON; OnMenuItemClickListener click; View actionView; ActionProvider provider; Within sub; int showAs; OnActionExpandListener expand;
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
        MenuImpl meglerMenu() { return MenuImpl.this; }
        public SubMenu meglerSubMenu() { if (sub == null) { sub = new Within(mContext); ((MenuImpl) sub).mParent = this; ((MenuImpl) sub).mHeader = title; } return sub; }
        public int getItemId() { return id; } public int getGroupId() { return group; } public int getOrder() { return order; }
        public MenuItem setTitle(CharSequence t) { title = t; changed(); return this; } public MenuItem setTitle(int r) { return setTitle(mContext.getText(r)); } public CharSequence getTitle() { return title; }
        public MenuItem setTitleCondensed(CharSequence t) { condensed = t; return this; } public CharSequence getTitleCondensed() { return condensed != null ? condensed : title; }
        public MenuItem setIcon(Drawable d) { icon = d; return iconTinted(); } public MenuItem setIcon(int r) { return setIcon(r == 0 ? null : mContext.getDrawable(r)); } public Drawable getIcon() { return icon; }
        public MenuItem setIntent(Intent i) { intent = i; return this; } public Intent getIntent() { return intent; }
        public MenuItem setShortcut(char n, char a) { numeric = n; alpha = Character.toLowerCase(a); return this; }
        public MenuItem setShortcut(char n, char a, int nm, int am) { setNumericShortcut(n, nm); return setAlphabeticShortcut(a, am); }
        public MenuItem setNumericShortcut(char c) { numeric = c; return this; } public char getNumericShortcut() { return numeric; }
        public MenuItem setNumericShortcut(char c, int m) { numeric = c; numericModifiers = KeyEvent.normalizeMetaState(m); return this; } public int getNumericModifiers() { return numericModifiers; }
        public MenuItem setAlphabeticShortcut(char c) { alpha = Character.toLowerCase(c); return this; } public char getAlphabeticShortcut() { return alpha; }
        public MenuItem setAlphabeticShortcut(char c, int m) { alpha = Character.toLowerCase(c); alphaModifiers = KeyEvent.normalizeMetaState(m); return this; } public int getAlphabeticModifiers() { return alphaModifiers; }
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
        public MenuItem setVisible(boolean v) { if (visible != v) { visible = v; changed(); } return this; } public boolean isVisible() { return visible && (provider == null || !provider.overridesItemVisibility() || provider.isVisible()); }
        public MenuItem setEnabled(boolean e) { if (enabled != e) { enabled = e; changed(); } return this; } public boolean isEnabled() { return enabled; }
        public boolean hasSubMenu() { return sub != null; } public SubMenu getSubMenu() { return sub; }
        public MenuItem setOnMenuItemClickListener(OnMenuItemClickListener l) { click = l; return this; }
        public ContextMenu.ContextMenuInfo getMenuInfo() { return info; }
        public void setShowAsAction(int a) { if (showAs != a) { showAs = a; changed(); } } public MenuItem setShowAsActionFlags(int a) { setShowAsAction(a); return this; } public int meglerShowAs() { return showAs; }
        public MenuItem setActionView(View v) {
            actionView = v;
            provider = null;
            if (v != null && v.getId() == View.NO_ID && id > 0) v.setId(id);
            changed();
            return this;
        }
        /* (With a parent, so that the layout's own measures are its: match_parent is one of them.) */
        public MenuItem setActionView(int r) { return setActionView(LayoutInflater.from(mContext).inflate(r, new android.widget.LinearLayout(mContext), false)); }
        public View getActionView() { if (actionView == null && provider != null) actionView = provider.onCreateActionView(this); return actionView; }
        public MenuItem setActionProvider(ActionProvider p) {
            if (provider != null) provider.reset();
            actionView = null;
            provider = p;
            changed();
            if (p != null) p.setVisibilityListener(there -> changed());
            return this;
        }
        public ActionProvider getActionProvider() { return provider; }
        private boolean expanded;
        /** Whether it is a button until it is picked, and then has its own view shown where the bar was. */
        public boolean meglerCollapsible() { return (showAs & SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW) != 0 && getActionView() != null; }
        public void meglerExpanded(boolean e) { expanded = e; changed(); }
        public boolean expandActionView() {
            if (!meglerCollapsible() || expand != null && !expand.onMenuItemActionExpand(this)) return false;
            final MenuImpl o = outer();
            return o.mExpander != null && o.mExpander.expand(this);
        }
        public boolean collapseActionView() {
            if ((showAs & SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW) == 0) return false;
            if (actionView == null) return true;                /* (there is nothing to put away) */
            if (expand != null && !expand.onMenuItemActionCollapse(this)) return false;
            final MenuImpl o = outer();
            return o.mExpander != null && o.mExpander.collapse(this);
        }
        public boolean isActionViewExpanded() { return expanded; } public MenuItem setOnActionExpandListener(OnActionExpandListener l) { expand = l; return this; }
        /**
         * Clicked, as Android's MenuItemImpl.invoke: its own listener is asked first, then whoever has the menu (the activity's
         * onOptionsItemSelected, a toolbar's listener, an action mode's callback), and last its intent is started.
         */
        public boolean meglerInvoke(java.util.function.Predicate<MenuItem> menu) {
            final boolean done = invoked(menu);
            /* (Then what is behind it: its view in the bar's place, or the menu its provider makes now.) */
            if (meglerCollapsible()) return expandActionView() | done;
            if (provider != null && provider.hasSubMenu()) provider.onPrepareSubMenu(meglerSubMenu());
            return done;
        }
        private boolean invoked(java.util.function.Predicate<MenuItem> menu) {
            if (click != null && click.onMenuItemClick(this)) return true;
            if (menu != null && menu.test(this)) return true;
            if (intent != null) {
                try { mContext.startActivity(intent); return true; }
                catch (android.content.ActivityNotFoundException e) { android.util.Log.e("MenuItemImpl", "Can't find activity to handle intent; ignoring", e); }
            }
            return provider != null && provider.onPerformDefaultAction();
        }
        public boolean meglerInvoke() { return meglerInvoke(outer().mHolder); }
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
    /** An item for each activity that can do it, as AOSP's MenuBuilder has it: each starts the intent there. */
    public int addIntentOptions(int g, int id, int o, android.content.ComponentName c, Intent[] specifics, Intent i, int f, MenuItem[] out) {
        final android.content.pm.PackageManager pm = mContext.getPackageManager();
        final java.util.List<android.content.pm.ResolveInfo> l = pm.queryIntentActivityOptions(c, specifics, i, 0);
        if ((f & FLAG_APPEND_TO_GROUP) == 0) removeGroup(g);
        final int n = l == null ? 0 : l.size();
        for (int k = 0; k < n; k++) {
            final android.content.pm.ResolveInfo r = l.get(k);
            final Intent start = new Intent(r.specificIndex < 0 ? i : specifics[r.specificIndex]);
            start.setComponent(new android.content.ComponentName(r.activityInfo.applicationInfo.packageName, r.activityInfo.name));
            final MenuItem item = add(g, id, o, r.loadLabel(pm)).setIcon(r.loadIcon(pm)).setIntent(start);
            if (out != null && r.specificIndex >= 0) out[r.specificIndex] = item;
        }
        return n;
    }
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
    public void close() { final MenuImpl o = outer(); if (o.mPicked != null) o.mPicked.accept(null); }
    public boolean performShortcut(int k, KeyEvent e, int f) {
        final Item i = shortcut(k, e);
        final boolean done = i != null && picked(i, f);
        if ((f & FLAG_ALWAYS_PERFORM_CLOSE) != 0) close();
        return done;
    }
    public boolean isShortcutKey(int k, KeyEvent e) { return shortcut(k, e) != null; }
    public boolean performIdentifierAction(int id, int f) { return picked((Item) findItem(id), f); }
    private boolean picked(Item i, int f) {
        if (i == null || !i.enabled) return false;
        final boolean done = i.meglerInvoke();
        final MenuImpl o = outer();
        if (o.mPicked != null && (i.sub != null || (f & FLAG_PERFORM_NO_CLOSE) == 0)) o.mPicked.accept(i.sub != null ? i : null);
        return done || i.sub != null;
    }
    /* The item a key is the shortcut of: letters, or numbers on a phone's keys, with the modifiers the item asks for (Ctrl where it says none). */
    private boolean mQwerty, mGroupDivider;
    public void setGroupDividerEnabled(boolean d) { mGroupDivider = d; changed(); }
    public boolean meglerGroupDivider() { return outer().mGroupDivider; }
    public void setQwertyMode(boolean q) { mQwerty = q; }
    private Item shortcut(int key, KeyEvent e) {
        final KeyCharacterMap.KeyData d = new KeyCharacterMap.KeyData();
        if (!e.getKeyData(d) && key != KeyEvent.KEYCODE_DEL) return null;
        final int state = KeyEvent.normalizeMetaState(e.getMetaState());
        Item only = null;
        int found = 0;
        for (Item i : mItems) {
            if (i.sub != null) { final Item s = ((MenuImpl) i.sub).shortcut(key, e); if (s != null) return s; }
            final char c = mQwerty ? i.alpha : i.numeric;
            final int wants = mQwerty ? i.alphaModifiers : i.numericModifiers;
            if (c == 0 || !i.enabled || (state & SUPPORTED_MODIFIERS_MASK) != (wants & SUPPORTED_MODIFIERS_MASK)) continue;
            if (c != d.meta[0] && c != d.meta[2] && !(mQwerty && c == '\b' && key == KeyEvent.KEYCODE_DEL)) continue;
            only = i;
            found++;
        }
        return only;
    }
    void header(CharSequence title) { mHeader = title; mHeaderView = null; }
    void header(Drawable icon) { mHeaderIcon = icon; mHeaderView = null; }
    void header(View view) { mHeader = null; mHeaderIcon = null; mHeaderView = view; }
    public void clearHeader() { mHeader = null; mHeaderIcon = null; mHeaderView = null; }
}

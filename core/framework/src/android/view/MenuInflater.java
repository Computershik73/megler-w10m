package android.view;

import android.content.Context;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import org.xmlpull.v1.XmlPullParser;

/**
 * Menus from XML (res/menu) into a Menu: items, groups and submenus with their titles, icons, ids and flags. The menu may be the app's own (AppCompat's is), so an
 * item with a menu in it is asked of it as Android asks: Menu.addSubMenu, once the menu's tag has shown that it is one.
 */
public class MenuInflater {
    private static final int[] ITEM = sorted(android.R.attr.id, android.R.attr.title, android.R.attr.icon, android.R.attr.orderInCategory, android.R.attr.checkable, android.R.attr.checked,
                                             android.R.attr.visible, android.R.attr.enabled, android.R.attr.showAsAction, android.R.attr.titleCondensed, android.R.attr.menuCategory,
                                             android.R.attr.actionLayout, android.R.attr.actionViewClass, android.R.attr.actionProviderClass, android.R.attr.iconTint, android.R.attr.iconTintMode,
                                             android.R.attr.contentDescription, android.R.attr.tooltipText, android.R.attr.onClick, android.R.attr.alphabeticShortcut, android.R.attr.numericShortcut);
    private static final int[] GROUP = sorted(android.R.attr.id, android.R.attr.checkableBehavior, android.R.attr.visible, android.R.attr.enabled, android.R.attr.orderInCategory, android.R.attr.menuCategory);
    private final Context mContext;
    public MenuInflater(Context c) { mContext = c; }
    public void inflate(int res, Menu menu) {
        XmlResourceParser p = mContext.getResources().getLayout(res);
        try {
            int t = p.next();
            while (t != XmlPullParser.START_TAG && t != XmlPullParser.END_DOCUMENT) t = p.next();
            if (t != XmlPullParser.START_TAG || !"menu".equals(p.getName())) throw new RuntimeException("Expecting menu, got " + p.getName());
            parse(p, menu);
        } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) {
            throw new InflateException("Error inflating menu XML", e);
        } finally { p.close(); }
    }
    /* What stands in one <menu>, up to its end; a menu in an item of it is read by itself, its items not of this one's group. */
    private void parse(XmlPullParser p, Menu menu) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        int group = 0, groupCheck = 0, groupOrder = 0, groupCategory = 0, unknown = 0;
        boolean groupVisible = true, groupEnabled = true;
        Read item = null;
        for (;;) {
            final int t = p.next();
            if (t == XmlPullParser.END_DOCUMENT) throw new RuntimeException("Unexpected end of document");
            if (t == XmlPullParser.START_TAG) {
                final String n = p.getName();
                if (unknown > 0 || !("group".equals(n) || "item".equals(n) || "menu".equals(n))) unknown++;
                else if ("group".equals(n)) {
                    TypedArray a = mContext.obtainStyledAttributes(android.util.Xml.asAttributeSet(p), GROUP);
                    group = a.getResourceId(idx(GROUP, android.R.attr.id), 0);
                    groupCheck = a.getInt(idx(GROUP, android.R.attr.checkableBehavior), 0);
                    groupOrder = a.getInt(idx(GROUP, android.R.attr.orderInCategory), 0);
                    groupCategory = a.getInt(idx(GROUP, android.R.attr.menuCategory), 0);
                    groupVisible = a.getBoolean(idx(GROUP, android.R.attr.visible), true);
                    groupEnabled = a.getBoolean(idx(GROUP, android.R.attr.enabled), true);
                    a.recycle();
                } else if ("item".equals(n)) {
                    item = new Read(android.util.Xml.asAttributeSet(p), group, groupCheck, groupOrder, groupCategory, groupVisible, groupEnabled);
                } else {
                    if (item == null) throw new RuntimeException("Menu without an item");
                    final SubMenu sub = menu.addSubMenu(item.group, item.id, item.order, item.title);
                    item.say(sub.getItem());
                    item = null;
                    parse(p, sub);
                }
            } else if (t == XmlPullParser.END_TAG) {
                final String n = p.getName();
                if (unknown > 0) unknown--;
                else if ("group".equals(n)) {
                    group = groupCheck = groupOrder = groupCategory = 0;
                    groupVisible = groupEnabled = true;
                } else if ("item".equals(n)) {
                    /* (One that was a submenu is there already.) */
                    if (item != null) item.say(item.provider != null && item.provider.hasSubMenu() ? menu.addSubMenu(item.group, item.id, item.order, item.title).getItem()
                                                                                                   : menu.add(item.group, item.id, item.order, item.title));
                    item = null;
                } else return;
            }
        }
    }
    /* An item as XML describes it, until it is known what is to be asked of the menu for it; then (say) the item is told. */
    private final class Read {
        final int group, id, order, check, show;
        final CharSequence title;
        final boolean visible, enabled;
        final ActionProvider provider;
        private final TypedArray a;
        Read(android.util.AttributeSet set, int group, int groupCheck, int groupOrder, int groupCategory, boolean groupVisible, boolean groupEnabled) {
            a = mContext.obtainStyledAttributes(set, ITEM);
            this.group = group;
            id = a.getResourceId(idx(ITEM, android.R.attr.id), 0);
            final CharSequence said = a.getText(idx(ITEM, android.R.attr.title));
            title = said != null ? said : "";
            order = a.getInt(idx(ITEM, android.R.attr.menuCategory), groupCategory) & 0xffff0000 | a.getInt(idx(ITEM, android.R.attr.orderInCategory), groupOrder) & 0xffff;
            /* (An item's own word of whether it can be checked stands before its group's, of one or of all of which that is so.) */
            check = a.hasValue(idx(ITEM, android.R.attr.checkable)) ? a.getBoolean(idx(ITEM, android.R.attr.checkable), false) ? 1 : 0 : groupCheck;
            visible = a.getBoolean(idx(ITEM, android.R.attr.visible), groupVisible);
            enabled = a.getBoolean(idx(ITEM, android.R.attr.enabled), groupEnabled);
            int s = a.getInt(idx(ITEM, android.R.attr.showAsAction), -1);
            if (s < 0) { String v = set.getAttributeValue("http://schemas.android.com/apk/res-auto", "showAsAction"); if (v != null) try { s = Integer.decode(v); } catch (NumberFormatException e) {} }
            show = s;
            final String of = a.getString(idx(ITEM, android.R.attr.actionProviderClass));
            ActionProvider made = null;
            if (of != null && a.getString(idx(ITEM, android.R.attr.actionViewClass)) == null && a.getResourceId(idx(ITEM, android.R.attr.actionLayout), 0) == 0) {
                try {
                    made = (ActionProvider) mContext.getClassLoader().loadClass(of).getConstructor(Context.class).newInstance(mContext);
                } catch (ReflectiveOperationException | ClassCastException e) {
                    android.util.Log.w("MenuInflater", "Cannot instantiate class: " + of, e);
                }
            }
            provider = made;
        }
        void say(MenuItem item) {
            item.setIcon(a.getDrawable(idx(ITEM, android.R.attr.icon)));
            int tint = idx(ITEM, android.R.attr.iconTint), tintMode = idx(ITEM, android.R.attr.iconTintMode);
            if (a.hasValue(tintMode)) item.setIconTintBlendMode(android.graphics.drawable.Drawable.parseBlendMode(a.getInt(tintMode, -1), null));
            if (a.hasValue(tint)) item.setIconTintList(a.getColorStateList(tint));
            item.setChecked(a.getBoolean(idx(ITEM, android.R.attr.checked), false));
            item.setCheckable(check != 0);
            if (check == 2 && item instanceof megler.MenuImpl.Item) ((megler.MenuImpl.Item) item).meglerExclusive(true);
            if (a.hasValue(idx(ITEM, android.R.attr.titleCondensed))) item.setTitleCondensed(a.getText(idx(ITEM, android.R.attr.titleCondensed)));
            if (a.hasValue(idx(ITEM, android.R.attr.contentDescription))) item.setContentDescription(a.getText(idx(ITEM, android.R.attr.contentDescription)));
            if (a.hasValue(idx(ITEM, android.R.attr.tooltipText))) item.setTooltipText(a.getText(idx(ITEM, android.R.attr.tooltipText)));
            String letter = a.getString(idx(ITEM, android.R.attr.alphabeticShortcut)), digit = a.getString(idx(ITEM, android.R.attr.numericShortcut));
            if (letter != null && !letter.isEmpty()) item.setAlphabeticShortcut(letter.charAt(0));
            if (digit != null && !digit.isEmpty()) item.setNumericShortcut(digit.charAt(0));
            String method = a.getString(idx(ITEM, android.R.attr.onClick));
            if (method != null) item.setOnMenuItemClickListener(named(method));
            item.setVisible(visible);
            item.setEnabled(enabled);
            if (show >= 0) item.setShowAsAction(show);
            // (An item's own view, as Android's: its class made with the context, else its layout inflated. An app that
            // asks getActionView() for it finds it, where it found null before: Accuweather's city list, at its menu.)
            String viewClass = a.getString(idx(ITEM, android.R.attr.actionViewClass));
            int viewLayout = a.getResourceId(idx(ITEM, android.R.attr.actionLayout), 0);
            boolean viewMade = false;
            if (viewClass != null) {
                try {
                    item.setActionView((View) mContext.getClassLoader().loadClass(viewClass).getConstructor(Context.class).newInstance(mContext));
                    viewMade = true;
                } catch (ReflectiveOperationException | ClassCastException e) {
                    android.util.Log.w("MenuInflater", "Cannot instantiate class: " + viewClass, e);
                }
            }
            if (!viewMade && viewLayout != 0) item.setActionView(viewLayout);
            if (provider != null) item.setActionProvider(provider);
            a.recycle();
        }
    }
    /* An item that says which method of the activity its click is (android:onClick): one that is given the item. */
    private MenuItem.OnMenuItemClickListener named(String name) {
        Context owner = mContext;
        while (!(owner instanceof android.app.Activity) && owner instanceof android.content.ContextWrapper && ((android.content.ContextWrapper) owner).getBaseContext() != null) owner = ((android.content.ContextWrapper) owner).getBaseContext();
        final Object of = owner instanceof android.app.Activity ? owner : mContext;
        final java.lang.reflect.Method m;
        try { m = of.getClass().getMethod(name, MenuItem.class); }
        catch (NoSuchMethodException e) { throw new InflateException("Couldn't resolve menu item onClick handler " + name + " in class " + of.getClass().getName(), e); }
        return item -> {
            try {
                final Object said = m.invoke(of, item);
                return m.getReturnType() != Boolean.TYPE || (Boolean) said;
            } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
        };
    }
    private static int[] sorted(int... a) { int[] s = a.clone(); java.util.Arrays.sort(s); return s; }
    private static int idx(int[] a, int v) { return java.util.Arrays.binarySearch(a, v); }
}

package android.view;

import android.content.Context;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import org.xmlpull.v1.XmlPullParser;

/** Menus from XML (res/menu) into a Menu: items, groups and submenus with their titles, icons, ids and flags. */
public class MenuInflater {
    private final Context mContext;
    public MenuInflater(Context c) { mContext = c; }
    public void inflate(int res, Menu menu) {
        XmlResourceParser p = mContext.getResources().getLayout(res);
        try { parse(p, menu); } catch (Exception e) { throw new InflateException("Error inflating menu XML", e); } finally { p.close(); }
    }
    private void parse(XmlPullParser p, Menu menu) throws Exception {
        int[] itemAttrs = sorted(android.R.attr.id, android.R.attr.title, android.R.attr.icon, android.R.attr.orderInCategory, android.R.attr.checkable, android.R.attr.checked,
                                 android.R.attr.visible, android.R.attr.enabled, android.R.attr.showAsAction, android.R.attr.titleCondensed, android.R.attr.menuCategory,
                                 android.R.attr.actionLayout, android.R.attr.actionViewClass, android.R.attr.actionProviderClass, android.R.attr.iconTint, android.R.attr.iconTintMode,
                                 android.R.attr.contentDescription, android.R.attr.tooltipText, android.R.attr.onClick, android.R.attr.alphabeticShortcut, android.R.attr.numericShortcut);
        int[] groupAttrs = sorted(android.R.attr.id, android.R.attr.checkableBehavior, android.R.attr.visible, android.R.attr.enabled, android.R.attr.orderInCategory, android.R.attr.menuCategory);
        java.util.ArrayDeque<Menu> menus = new java.util.ArrayDeque<>();
        menus.push(menu);
        int group = 0, groupCheck = 0, groupOrder = 0, groupCategory = 0;
        boolean groupVisible = true, groupEnabled = true;
        MenuItem last = null;
        int t;
        while ((t = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (t == XmlPullParser.START_TAG) {
                String n = p.getName();
                if ("group".equals(n)) {
                    TypedArray a = mContext.obtainStyledAttributes(android.util.Xml.asAttributeSet(p), groupAttrs);
                    group = a.getResourceId(idx(groupAttrs, android.R.attr.id), 0);
                    groupCheck = a.getInt(idx(groupAttrs, android.R.attr.checkableBehavior), 0);
                    groupOrder = a.getInt(idx(groupAttrs, android.R.attr.orderInCategory), 0);
                    groupCategory = a.getInt(idx(groupAttrs, android.R.attr.menuCategory), 0);
                    groupVisible = a.getBoolean(idx(groupAttrs, android.R.attr.visible), true);
                    groupEnabled = a.getBoolean(idx(groupAttrs, android.R.attr.enabled), true);
                    a.recycle();
                } else if ("item".equals(n)) {
                    android.util.AttributeSet set = android.util.Xml.asAttributeSet(p);
                    TypedArray a = mContext.obtainStyledAttributes(set, itemAttrs);
                    int id = a.getResourceId(idx(itemAttrs, android.R.attr.id), 0);
                    CharSequence title = a.getText(idx(itemAttrs, android.R.attr.title));
                    int order = a.getInt(idx(itemAttrs, android.R.attr.menuCategory), groupCategory) & 0xffff0000 | a.getInt(idx(itemAttrs, android.R.attr.orderInCategory), groupOrder) & 0xffff;
                    MenuItem item = menus.peek().add(group, id, order, title != null ? title : "");
                    item.setIcon(a.getDrawable(idx(itemAttrs, android.R.attr.icon)));
                    int tint = idx(itemAttrs, android.R.attr.iconTint), tintMode = idx(itemAttrs, android.R.attr.iconTintMode);
                    if (a.hasValue(tintMode)) item.setIconTintBlendMode(android.graphics.drawable.Drawable.parseBlendMode(a.getInt(tintMode, -1), null));
                    if (a.hasValue(tint)) item.setIconTintList(a.getColorStateList(tint));
                    /* (An item's own word of whether it can be checked stands before its group's, of one or of all of which that is so.) */
                    int check = a.hasValue(idx(itemAttrs, android.R.attr.checkable)) ? a.getBoolean(idx(itemAttrs, android.R.attr.checkable), false) ? 1 : 0 : groupCheck;
                    item.setChecked(a.getBoolean(idx(itemAttrs, android.R.attr.checked), false));
                    item.setCheckable(check != 0);
                    if (check == 2 && item instanceof megler.MenuImpl.Item) ((megler.MenuImpl.Item) item).meglerExclusive(true);
                    if (a.hasValue(idx(itemAttrs, android.R.attr.titleCondensed))) item.setTitleCondensed(a.getText(idx(itemAttrs, android.R.attr.titleCondensed)));
                    if (a.hasValue(idx(itemAttrs, android.R.attr.contentDescription))) item.setContentDescription(a.getText(idx(itemAttrs, android.R.attr.contentDescription)));
                    if (a.hasValue(idx(itemAttrs, android.R.attr.tooltipText))) item.setTooltipText(a.getText(idx(itemAttrs, android.R.attr.tooltipText)));
                    String letter = a.getString(idx(itemAttrs, android.R.attr.alphabeticShortcut)), digit = a.getString(idx(itemAttrs, android.R.attr.numericShortcut));
                    if (letter != null && !letter.isEmpty()) item.setAlphabeticShortcut(letter.charAt(0));
                    if (digit != null && !digit.isEmpty()) item.setNumericShortcut(digit.charAt(0));
                    String method = a.getString(idx(itemAttrs, android.R.attr.onClick));
                    if (method != null) item.setOnMenuItemClickListener(named(method));
                    item.setVisible(a.getBoolean(idx(itemAttrs, android.R.attr.visible), groupVisible));
                    item.setEnabled(a.getBoolean(idx(itemAttrs, android.R.attr.enabled), groupEnabled));
                    int show = a.getInt(idx(itemAttrs, android.R.attr.showAsAction), -1);
                    if (show < 0) { String v = set.getAttributeValue("http://schemas.android.com/apk/res-auto", "showAsAction"); if (v != null) try { show = Integer.decode(v); } catch (NumberFormatException e) {} }
                    if (show >= 0) item.setShowAsAction(show);
                    // (An item's own view, as Android's: its class made with the context, else its layout inflated. An app that
                    // asks getActionView() for it finds it, where it found null before: Accuweather's city list, at its menu.)
                    String viewClass = a.getString(idx(itemAttrs, android.R.attr.actionViewClass));
                    int viewLayout = a.getResourceId(idx(itemAttrs, android.R.attr.actionLayout), 0);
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
                    String provider = a.getString(idx(itemAttrs, android.R.attr.actionProviderClass));
                    if (provider != null && viewClass == null && viewLayout == 0) {
                        try {
                            item.setActionProvider((ActionProvider) mContext.getClassLoader().loadClass(provider).getConstructor(Context.class).newInstance(mContext));
                        } catch (ReflectiveOperationException | ClassCastException e) {
                            android.util.Log.w("MenuInflater", "Cannot instantiate class: " + provider, e);
                        }
                    }
                    a.recycle();
                    last = item;
                } else if ("menu".equals(n) && last != null) {
                    SubMenu sm = ((megler.MenuImpl.Item) last).meglerSubMenu();
                    menus.push(sm);
                }
            } else if (t == XmlPullParser.END_TAG) {
                String n = p.getName();
                if ("group".equals(n)) { group = groupCheck = groupOrder = groupCategory = 0; groupVisible = true; groupEnabled = true; }
                else if ("menu".equals(n) && menus.size() > 1) menus.pop();
            }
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

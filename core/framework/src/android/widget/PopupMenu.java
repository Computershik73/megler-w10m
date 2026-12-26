package android.widget;

import android.content.Context;
import android.view.*;
import java.util.ArrayList;

/** A menu dropped under an anchor: the app's menu items in a list popup (submenus open as a second popup). */
public class PopupMenu {
    public interface OnMenuItemClickListener { boolean onMenuItemClick(MenuItem item); }
    public interface OnDismissListener { void onDismiss(PopupMenu menu); }
    private final Context mContext;
    private final megler.MenuImpl mMenu;
    private final View mAnchor;
    private int mGravity;
    private final int mStyleAttr, mStyleRes;
    private boolean mIcons;
    private ListPopupWindow mPopup;
    private OnMenuItemClickListener mMenuItemClickListener;
    private OnDismissListener mOnDismissListener;
    public PopupMenu(Context c, View anchor) { this(c, anchor, Gravity.NO_GRAVITY); }
    public PopupMenu(Context c, View anchor, int gravity) { this(c, anchor, gravity, android.R.attr.popupMenuStyle, 0); }
    public PopupMenu(Context c, View anchor, int gravity, int popupStyleAttr, int popupStyleRes) { mContext = c; mAnchor = anchor; mGravity = gravity; mStyleAttr = popupStyleAttr; mStyleRes = popupStyleRes; mMenu = new megler.MenuImpl(c); }
    public void setGravity(int g) { mGravity = g; }
    public int getGravity() { return mGravity; }
    public View.OnTouchListener getDragToOpenListener() { return null; }
    public Menu getMenu() { return mMenu; }
    public MenuInflater getMenuInflater() { return new MenuInflater(mContext); }
    public void inflate(int menuRes) { getMenuInflater().inflate(menuRes, mMenu); }
    public void setForceShowIcon(boolean f) { mIcons = f; }
    public void show() { mPopup = show(mContext, mAnchor, mMenu, mGravity, mStyleAttr, mStyleRes, null, null, mIcons, item -> mMenuItemClickListener != null && mMenuItemClickListener.onMenuItemClick(item), () -> { if (mOnDismissListener != null) mOnDismissListener.onDismiss(this); }); }
    public void dismiss() { if (mPopup != null) mPopup.dismiss(); }
    public void setOnMenuItemClickListener(OnMenuItemClickListener l) { mMenuItemClickListener = l; }
    public void setOnDismissListener(OnDismissListener l) { mOnDismissListener = l; }
    /* A menu's rows, its title over them where it is shown with one. */
    private static final class Rows extends BaseAdapter {
        private final Context c;
        private final CharSequence title;
        private final boolean icons;
        private final ArrayList<MenuItem> items = new ArrayList<>();
        Rows(Context c, megler.MenuImpl menu, CharSequence title, boolean icons) {
            this.c = c; this.title = title; this.icons = icons;
            for (int i = 0; i < menu.size(); i++) if (menu.getItem(i).isVisible()) items.add(menu.getItem(i));
        }
        MenuItem at(int i) { return title == null ? items.get(i) : i == 0 ? null : items.get(i - 1); }
        @Override public int getCount() { return items.size() + (title == null ? 0 : 1); }
        @Override public Object getItem(int i) { return at(i); }
        @Override public long getItemId(int i) { return at(i) == null ? 0 : at(i).getItemId(); }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return at(i) != null && at(i).isEnabled(); }
        @Override public View getView(int i, View old, ViewGroup parent) {
            final float d = c.getResources().getDisplayMetrics().density;
            final MenuItem it = at(i);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumWidth((int) (196 * d));
            row.setMinimumHeight((int) (48 * d));
            row.setPadding((int) (16 * d), 0, (int) (16 * d), 0);
            if (icons && it != null && it.getIcon() != null) {
                ImageView v = new ImageView(c);
                v.setImageDrawable(it.getIcon());
                LinearLayout.LayoutParams at = new LinearLayout.LayoutParams((int) (24 * d), (int) (24 * d));
                at.rightMargin = (int) (16 * d);
                row.addView(v, at);
            }
            TextView t = new TextView(c);
            t.setText(it == null ? title : it.getTitle());
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, it == null ? 14 : 16);
            t.setTextAppearance(looks(it == null ? android.R.attr.textAppearancePopupMenuHeader : android.R.attr.textAppearanceLargePopupMenu));
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (it != null) {
                t.setEnabled(it.isEnabled());
                /* (Pale by its colours, where they have a paler one.) */
                if (!it.isEnabled() && t.getTextColors().getColorForState(t.getDrawableState(), 0) == t.getTextColors().getDefaultColor()) t.setAlpha(0.38f);
            }
            row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (it != null && it.hasSubMenu()) {
                final android.content.res.TypedArray a = c.obtainStyledAttributes(null, new int[] { android.R.attr.subMenuArrow }, android.R.attr.listMenuViewStyle, 0);
                final android.graphics.drawable.Drawable arrow = a.getDrawable(0);
                a.recycle();
                if (arrow != null) {
                    ImageView v = new ImageView(c);
                    v.setImageDrawable(arrow);
                    LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    at.leftMargin = (int) (8 * d);
                    row.addView(v, at);
                }
            }
            if (it != null && it.isCheckable()) {
                CompoundButton box = ((megler.MenuImpl.Item) it).meglerIsExclusive() ? new RadioButton(c) : new CheckBox(c);
                box.setChecked(it.isChecked());
                box.setClickable(false);
                box.setFocusable(false);
                row.addView(box);
            }
            return row;
        }
        private int looks(int attr) { final android.util.TypedValue v = new android.util.TypedValue(); return c.getTheme().resolveAttribute(attr, v, true) ? v.resourceId : 0; }
        /* As wide as the widest row, but no wider than half the screen or 320 dp. */
        int width() {
            final android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
            int w = 0;
            for (int i = 0; i < getCount(); i++) {
                View v = getView(i, null, null);
                v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
                w = Math.max(w, v.getMeasuredWidth());
            }
            return Math.min(w, Math.max(m.widthPixels / 2, (int) (320 * m.density)));
        }
    }
    /** Megler: a menu's visible items in a list popup by the anchor, as a bar's overflow menu (over its button in Material's style, under it in the older ones); a pick goes to onClick (then the item's own listener / intent). */
    public static ListPopupWindow showMenu(Context c, View anchor, megler.MenuImpl menu, int gravity, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        return show(c, anchor, menu, gravity, android.R.attr.actionOverflowMenuStyle, 0, null, null, false, onClick, onDismiss);
    }
    /* `at`: from the anchor's corner, for a menu that comes up where the finger was, with its title; else under the anchor. */
    private static ListPopupWindow show(Context c, View anchor, megler.MenuImpl menu, int gravity, int styleAttr, int styleRes, int[] at, CharSequence title, boolean icons,
                                        java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        final Rows rows = new Rows(c, menu, title, icons);
        if (rows.items.isEmpty()) return null;
        final ListPopupWindow p = new ListPopupWindow(c, null, styleAttr, styleRes);
        p.setAdapter(rows);
        p.setAnchorView(anchor);
        p.setDropDownGravity(gravity);
        p.setModal(true);
        p.setContentWidth(rows.width());
        if (at != null) { p.setOverlapAnchor(true); p.setHorizontalOffset(at[0]); p.setVerticalOffset(at[1]); }
        /* (The one who has the menu hears of the pick before the menu goes, as Android's performItemAction has it, and of its going once: not as
           an item's own menu comes in its place.) */
        final boolean[] on = { false };
        p.setOnItemClickListener((parent, view, pos, id) -> {
            final MenuItem it = rows.at(pos);
            if (it == null || !it.isEnabled()) return;
            on[0] = it.hasSubMenu();
            ((megler.MenuImpl.Item) it).meglerInvoke(onClick);
            p.dismiss();
            if (on[0] && show(c, anchor, (megler.MenuImpl) it.getSubMenu(), gravity, styleAttr, styleRes, at, null, icons, onClick, onDismiss) == null && onDismiss != null) onDismiss.run();
        });
        p.setOnDismissListener(() -> { if (onDismiss != null && !on[0]) onDismiss.run(); });
        p.show();
        return p;
    }
    /**
     * Megler: a view's context menu where it was pressed, with its title, or in a dialog where that is not known, as Android's ContextMenuBuilder
     * (megler.DecorView). What puts it away; null where there is nothing in it.
     */
    public static Runnable showContextMenu(Context c, View of, megler.MenuImpl menu, float x, float y, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        if (!Float.isNaN(x) && !Float.isNaN(y)) {
            final ListPopupWindow p = show(c, of, menu, Gravity.NO_GRAVITY, android.R.attr.contextPopupMenuStyle, 0, new int[] { Math.round(x), Math.round(y) }, menu.meglerHeaderTitle(), false, onClick, onDismiss);
            return p == null ? null : p::dismiss;
        }
        final Rows rows = new Rows(c, menu, null, false);
        if (rows.items.isEmpty()) return null;
        /* (Closed, it is said within the call that closes it, or as an item is picked; put away by the user, as the dialog says so: a message later.) */
        final boolean[] on = { false }, told = { false };
        final Runnable gone = () -> { if (onDismiss != null && !on[0] && !told[0]) { told[0] = true; onDismiss.run(); } };
        final android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(c);
        if (menu.meglerHeaderView() != null) b.setCustomTitle(menu.meglerHeaderView());
        else b.setIcon(menu.meglerHeaderIcon()).setTitle(menu.meglerHeaderTitle());
        final android.app.AlertDialog d = b.setAdapter(rows, (dialog, pos) -> {
            final MenuItem it = rows.at(pos);
            if (!it.isEnabled()) return;
            on[0] = it.hasSubMenu();
            ((megler.MenuImpl.Item) it).meglerInvoke(onClick);
            if (!on[0]) gone.run();
            else if (showContextMenu(c, of, (megler.MenuImpl) it.getSubMenu(), x, y, onClick, onDismiss) == null && onDismiss != null) onDismiss.run();
        }).create();
        d.setOnDismissListener(dialog -> gone.run());
        d.show();
        return () -> { d.dismiss(); gone.run(); };
    }
    /**
     * Megler: an item picked, as Android's MenuBuilder.performItemAction: those who listen for it are asked in turn, and an item
     * with a menu of its own then opens it.
     */
    static void pick(Context c, View anchor, MenuItem it, int gravity, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        if (!it.isEnabled()) return;
        ((megler.MenuImpl.Item) it).meglerInvoke(onClick);
        if (it.hasSubMenu()) showMenu(c, anchor, (megler.MenuImpl) it.getSubMenu(), gravity, onClick, onDismiss);
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public android.widget.ListView getMenuListView() { return mPopup != null && mPopup.isShowing() ? mPopup.getListView() : null; }
    // ---- end of generated members
}

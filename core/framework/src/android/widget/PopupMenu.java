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
    private Shown mPopup;
    private OnMenuItemClickListener mMenuItemClickListener;
    private OnDismissListener mOnDismissListener;
    public PopupMenu(Context c, View anchor) { this(c, anchor, Gravity.NO_GRAVITY); }
    public PopupMenu(Context c, View anchor, int gravity) { this(c, anchor, gravity, android.R.attr.popupMenuStyle, 0); }
    public PopupMenu(Context c, View anchor, int gravity, int popupStyleAttr, int popupStyleRes) { mContext = c; mAnchor = anchor; mGravity = gravity; mStyleAttr = popupStyleAttr; mStyleRes = popupStyleRes; mMenu = new megler.MenuImpl(c).meglerHolder(this::picked, it -> { if (mPopup != null) mPopup.picked(it); }); }
    public void setGravity(int g) { mGravity = g; }
    public int getGravity() { return mGravity; }
    public View.OnTouchListener getDragToOpenListener() { return null; }
    public Menu getMenu() { return mMenu; }
    public MenuInflater getMenuInflater() { return new MenuInflater(mContext); }
    public void inflate(int menuRes) { getMenuInflater().inflate(menuRes, mMenu); }
    public void setForceShowIcon(boolean f) { mIcons = f; }
    public void show() {
        if (mPopup != null && mPopup.isShowing()) return;
        final Shown p = new Shown(mContext, mAnchor, mGravity, mStyleAttr, mStyleRes, null, mIcons, this::picked, () -> { if (mOnDismissListener != null) mOnDismissListener.onDismiss(this); });
        mPopup = p.show(mMenu, null) ? p : null;
    }
    private boolean picked(MenuItem item) { return mMenuItemClickListener != null && mMenuItemClickListener.onMenuItemClick(item); }
    public void dismiss() { if (mPopup != null) mPopup.dismiss(); }
    public void setOnMenuItemClickListener(OnMenuItemClickListener l) { mMenuItemClickListener = l; }
    public void setOnDismissListener(OnDismissListener l) { mOnDismissListener = l; }
    /* A menu's rows, its title over them where it is shown with one. */
    private static final class Rows extends BaseAdapter {
        private final Context c;
        private final CharSequence title;
        private final boolean icons, groups;
        private final ArrayList<MenuItem> items = new ArrayList<>();
        Rows(Context c, megler.MenuImpl menu, CharSequence title, boolean icons) {
            this.c = c; this.title = title; this.icons = icons; groups = menu.meglerGroupDivider();
            for (int i = 0; i < menu.size(); i++) if (menu.getItem(i).isVisible()) items.add(menu.getItem(i));
        }
        MenuItem at(int i) { return title == null ? items.get(i) : i == 0 ? null : items.get(i - 1); }
        @Override public int getCount() { return items.size() + (title == null ? 0 : 1); }
        @Override public Object getItem(int i) { return at(i); }
        @Override public long getItemId(int i) { return at(i) == null ? 0 : at(i).getItemId(); }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return at(i) != null && at(i).isEnabled(); }
        /* (With a line over the first item of a group, where the menu is to have them.) */
        @Override public View getView(int i, View old, ViewGroup parent) {
            final LinearLayout all = new LinearLayout(c);
            all.setOrientation(LinearLayout.VERTICAL);
            final ImageView line = new ImageView(c);
            line.setId(megler.IR.id.group_divider);
            final MenuItem it = at(i), before = i > 0 ? at(i - 1) : null;
            line.setVisibility(groups && it != null && before != null && it.getGroupId() != before.getGroupId() ? View.VISIBLE : View.GONE);
            if (line.getVisibility() == View.VISIBLE) {
                final android.content.res.TypedArray a = c.obtainStyledAttributes(new int[] { android.R.attr.listDivider });
                line.setImageDrawable(a.getDrawable(0));
                a.recycle();
                line.setScaleType(ImageView.ScaleType.FIT_XY);
            }
            all.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, (int) c.getResources().getDisplayMetrics().density)));
            all.addView(row(it), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (it != null) all.setContentDescription(it.getContentDescription());
            return all;
        }
        private View row(MenuItem it) {
            final float d = c.getResources().getDisplayMetrics().density;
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
    /**
     * Megler: a menu's list on the screen, by its anchor: a bar's overflow menu (over its button in Material's style, under it in the older ones), a popup, a context menu. A
     * pick goes to `onClick` (then to the item's intent), and an item's own menu comes in the place of the list; `onDismiss` hears once that nothing is shown any more.
     */
    public static final class Shown {
        private final Context c;
        private final View anchor;
        private final int gravity, styleAttr, styleRes;
        private final int[] at;                 /* from the anchor's corner, for a menu that comes up where the finger was, with its title; else under the anchor */
        private final boolean icons;
        private final java.util.function.Predicate<MenuItem> onClick;
        private final Runnable onDismiss;
        private ListPopupWindow popup;
        private boolean switching;
        Shown(Context c, View anchor, int gravity, int styleAttr, int styleRes, int[] at, boolean icons, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
            this.c = c; this.anchor = anchor; this.gravity = gravity; this.styleAttr = styleAttr; this.styleRes = styleRes; this.at = at; this.icons = icons; this.onClick = onClick; this.onDismiss = onDismiss;
        }
        /** False where there is nothing in the menu that is to be seen. */
        boolean show(megler.MenuImpl menu, CharSequence title) {
            final Rows rows = new Rows(c, menu, title, icons);
            if (rows.items.isEmpty()) return false;
            final ListPopupWindow p = new ListPopupWindow(c, null, styleAttr, styleRes);
            p.setAdapter(rows);
            p.setAnchorView(anchor);
            p.setDropDownGravity(gravity);
            p.setModal(true);
            p.setContentWidth(rows.width());
            if (at != null) { p.setOverlapAnchor(true); p.setHorizontalOffset(at[0]); p.setVerticalOffset(at[1]); }
            /* (The one who has the menu hears of the pick before the menu goes, as Android's performItemAction has it, and of its going once: not as
               an item's own menu comes in its place.) */
            p.setOnItemClickListener((parent, view, pos, id) -> {
                final MenuItem it = rows.at(pos);
                if (it == null || !it.isEnabled()) return;
                ((megler.MenuImpl.Item) it).meglerInvoke(onClick);
                picked(it);
            });
            p.setOnDismissListener(() -> {
                if (popup == p) popup = null;
                if (!switching && onDismiss != null) onDismiss.run();
            });
            popup = p;
            p.show();
            return true;
        }
        /** An item was picked (none: the menu is to go): its own menu in the place of the list, or nothing any more. */
        void picked(MenuItem it) {
            final ListPopupWindow p = popup;
            if (p == null) return;
            if (it == null || !it.hasSubMenu()) { p.dismiss(); return; }
            switching = true;
            try { p.dismiss(); } finally { switching = false; }
            if (!show((megler.MenuImpl) it.getSubMenu(), null) && onDismiss != null) onDismiss.run();
        }
        public void dismiss() { if (popup != null) popup.dismiss(); }
        public boolean isShowing() { return popup != null && popup.isShowing(); }
        public ListView getListView() { return isShowing() ? popup.getListView() : null; }
    }
    /** Megler: a menu's list, as a bar's overflow menu; null where nothing in it is to be seen. */
    public static Shown showMenu(Context c, View anchor, megler.MenuImpl menu, int gravity, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        final Shown s = new Shown(c, anchor, gravity, android.R.attr.actionOverflowMenuStyle, 0, null, false, onClick, onDismiss);
        return s.show(menu, null) ? s : null;
    }
    /**
     * Megler: a view's context menu where it was pressed, with its title, or in a dialog where that is not known, as Android's ContextMenuBuilder
     * (megler.DecorView). What puts it away; null where there is nothing in it.
     */
    public static Runnable showContextMenu(Context c, View of, megler.MenuImpl menu, float x, float y, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        return shown(c, of, menu, x, y, 0, onClick, onDismiss);
    }
    /** Megler: a window's options menu at its foot, where it has no action bar (megler.DecorView). What puts it away; null where there is nothing in it. */
    public static Runnable showPanel(Context c, megler.MenuImpl menu, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        return shown(c, null, menu, Float.NaN, Float.NaN, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, onClick, onDismiss);
    }
    private static Runnable shown(Context c, View of, megler.MenuImpl menu, float x, float y, int foot, java.util.function.Predicate<MenuItem> onClick, Runnable onDismiss) {
        if (!Float.isNaN(x) && !Float.isNaN(y)) {
            final Shown s = new Shown(c, of, Gravity.NO_GRAVITY, android.R.attr.contextPopupMenuStyle, 0, new int[] { Math.round(x), Math.round(y) }, false, onClick, onDismiss);
            return s.show(menu, menu.meglerHeaderTitle()) ? s::dismiss : null;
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
            else if (shown(c, of, (megler.MenuImpl) it.getSubMenu(), x, y, foot, onClick, onDismiss) == null && onDismiss != null) onDismiss.run();
        }).create();
        if (foot != 0) d.getWindow().setGravity(foot);
        d.setOnDismissListener(dialog -> gone.run());
        d.show();
        return () -> { d.dismiss(); gone.run(); };
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public android.widget.ListView getMenuListView() { return mPopup != null ? mPopup.getListView() : null; }
    // ---- end of generated members
}

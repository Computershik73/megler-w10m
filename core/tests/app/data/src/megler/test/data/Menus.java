package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.ContextMenu;
import android.view.InputDevice;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Menus as Android has them: what XML says of their items; and (start) the menu that a long press brings, of a view, of a list's row and of a text under a mouse, or the tooltip. */
final class Menus {
    private static final String NAME = "context-menus";

    private Menus() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }

    static String inflated(Main a) {
        final StringBuilder bad = new StringBuilder();
        final Menu m = new PopupMenu(a, new View(a)).getMenu();
        new MenuInflater(a).inflate(R.menu.things, m);
        final StringBuilder all = new StringBuilder();
        for (int i = 0; i < m.size(); i++) {
            MenuItem it = m.getItem(i);
            all.append(it.getTitle()).append(it.isCheckable() ? it.isChecked() ? "+" : "-" : "").append(' ');
        }
        is(bad, "the items, by their categories", "red+ green- plain named more- after- secondary system ", all.toString());
        m.findItem(R.id.menu_green).setChecked(true);
        is(bad, "one of a group checked", "false true", m.findItem(R.id.menu_red).isChecked() + " " + m.findItem(R.id.menu_green).isChecked());
        final MenuItem named = m.findItem(R.id.menu_named);
        is(bad, "what else is said of one", "n 6 described told", named.getAlphabeticShortcut() + " " + named.getNumericShortcut() + " " + named.getContentDescription() + " " + named.getTooltipText());
        is(bad, "its short title", "2nd", m.findItem(R.id.menu_second).getTitleCondensed());
        a.menuPicked = "";
        is(bad, "and the method its click is", "true named", m.performIdentifierAction(R.id.menu_named, 0) + " " + a.menuPicked);
        is(bad, "a menu in an item", "more: hidden, a picture, [deep: shown, deeper: shown, [deepest: shown]]; after: hidden", told(m, 4) + "; " + told(m, 5));
        /* An app's own menu (AppCompat's is one): it is asked for a submenu as such, and not for an item that is made one of afterwards. */
        final List<String> asked = new ArrayList<>();
        new MenuInflater(a).inflate(R.menu.things, own(Menu.class, asked, ""));
        is(bad, "asked of an app's own menu", "add system, add red, add green, add plain, add secondary, add named, addSubMenu more, more: add deep, more: addSubMenu deeper, deeper: add deepest, add after",
           String.join(", ", asked));
        return bad.toString();
    }
    private static String told(Menu m, int at) {
        final MenuItem it = m.getItem(at);
        final StringBuilder s = new StringBuilder().append(it.getTitle()).append(it.isVisible() ? ": shown" : ": hidden");
        if (it.getIcon() != null) s.append(", a picture");
        if (it.hasSubMenu()) for (int i = 0; i < it.getSubMenu().size(); i++) s.append(i == 0 ? ", [" : ", ").append(told(it.getSubMenu(), i)).append(i + 1 == it.getSubMenu().size() ? "]" : "");
        return s.toString();
    }
    /* A menu, or an item, no class of Android's: it says what is asked of it for a new item. */
    private static <T> T own(Class<T> kind, List<String> asked, String in) {
        return kind.cast(java.lang.reflect.Proxy.newProxyInstance(Menus.class.getClassLoader(), new Class<?>[] { kind }, (self, m, args) -> {
            final boolean sub = m.getName().equals("addSubMenu");
            if (sub || m.getName().equals("add")) {
                final String title = String.valueOf(args[args.length - 1]);
                asked.add(in + m.getName() + " " + title);
                return sub ? own(android.view.SubMenu.class, asked, title + ": ") : own(MenuItem.class, asked, "");
            }
            if (m.getName().equals("getItem")) return own(MenuItem.class, asked, "");
            return m.getReturnType() == MenuItem.class ? self : m.getReturnType() == boolean.class ? (Object) false : null;
        }));
    }

    /* A page whose window hears of its menus, and what a view's own parents are given of one. */
    private static final class Page extends Dialog {
        final List<String> heard = new ArrayList<>();
        final TextView v;
        final ListView list;
        final EditText field;
        String made = "";
        final Activity host;
        Page(Activity c) {
            super(c, android.R.style.Theme_Material_Light_Dialog);
            host = c;
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            v = new TextView(c);
            v.setText("press");
            v.setOnCreateContextMenuListener((menu, view, info) -> {
                menu.setHeaderTitle("title");
                menu.add(0, 1, 0, "one");
                menu.add(0, 2, 0, "two").setEnabled(false);
                menu.addSubMenu(0, 3, 0, "more").add(0, 4, 0, "deep");
                heard.add("made " + (view == v) + " " + info);
            });
            list = new ListView(c);
            list.setDividerHeight(0);
            list.setAdapter(new ArrayAdapter<String>(c, 0, new String[] { "a", "b", "c" }) {
                @Override public View getView(int at, View old, ViewGroup p) {
                    TextView t = new TextView(c);
                    t.setText(getItem(at));
                    t.setLayoutParams(new android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 30));
                    t.setLongClickable(at == 2);
                    return t;
                }
                @Override public long getItemId(int at) { return 10 + at; }
            });
            list.setOnCreateContextMenuListener((menu, view, info) -> {
                AdapterView.AdapterContextMenuInfo i = (AdapterView.AdapterContextMenuInfo) info;
                MenuItem it = menu.add("row");
                AdapterView.AdapterContextMenuInfo same = (AdapterView.AdapterContextMenuInfo) it.getMenuInfo();
                heard.add("row " + i.position + " " + i.id + " " + ((TextView) i.targetView).getText() + " " + (same == i));
            });
            field = new EditText(c);
            field.setBackground(null);
            field.setPadding(0, 0, 0, 0);
            field.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 20);
            field.setText("some text");
            final LinearLayout room = new LinearLayout(c) {
                @Override public void createContextMenu(ContextMenu menu) {
                    super.createContextMenu(menu);
                    made = "";
                    for (int i = 0; i < menu.size(); i++) made += menu.getItem(i).getTitle() + (menu.getItem(i).isEnabled() ? "; " : " (not now); ");
                }
            };
            room.setOrientation(LinearLayout.VERTICAL);
            room.setBackgroundColor(Color.WHITE);
            room.addView(v, new LinearLayout.LayoutParams(300, 40));
            room.addView(list, new LinearLayout.LayoutParams(300, 90));
            room.addView(field, new LinearLayout.LayoutParams(300, 40));
            setContentView(room, new ViewGroup.LayoutParams(300, 170));
        }
        @Override public boolean onMenuItemSelected(int feature, MenuItem item) { heard.add("picked " + feature + " " + item.getTitle()); return true; }
        @Override public void onPanelClosed(int feature, Menu menu) { heard.add("closed " + feature); }
        String heard() { String s = String.join(", ", heard); heard.clear(); return s; }
    }
    /* A finger down and up at a place of a view's, on whatever window is there. */
    private static void tap(View of, float x, float y) throws ReflectiveOperationException {
        final int[] at = new int[2];
        of.getLocationOnScreen(at);
        final long now = SystemClock.uptimeMillis();
        final java.lang.reflect.Method m = Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class);
        m.invoke(null, MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, at[0] + x, at[1] + y, 0));
        m.invoke(null, MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, at[0] + x, at[1] + y, 0));
    }
    private interface Checks { void run() throws ReflectiveOperationException; }
    private static void later(StringBuilder bad, Checks then) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try { then.run(); }
            catch (ReflectiveOperationException | RuntimeException e) { Log.i("DataTest", NAME + " FAILED " + bad + e, e); }
        }, 700);
    }
    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        final Page p = new Page(a);
        p.show();
        Focus.laid(NAME, p, bad, () -> {
            is(bad, "a view with a menu, long pressed", "true made true null", p.v.performLongClick(20, 10) + " " + p.heard());
            later(bad, () -> {
                /* (From where it was pressed: the title, and the rows of 48 each.) */
                tap(p.v, 20 + 40, 10 + 48 * 2 + 24);
                later(bad, () -> {
                    is(bad, "an item that cannot be picked", "", p.heard());
                    tap(p.v, 20 + 40, 10 + 48 + 24);
                    later(bad, () -> {
                        is(bad, "one picked", "picked 6 one, closed 6", p.heard());
                        p.v.performLongClick(20, 10);
                        p.heard();
                        later(bad, () -> within(a, bad, p));
                    });
                });
            });
        });
    }
    private static void within(Activity a, StringBuilder bad, Page p) throws ReflectiveOperationException {
        tap(p.v, 20 + 40, 10 + 48 * 3 + 24);
        later(bad, () -> {
            is(bad, "one with a menu of its own", "picked 6 more", p.heard());
            tap(p.v, 20 + 40, 10 + 24);
            later(bad, () -> {
                is(bad, "one of that", "picked 6 deep, closed 6", p.heard());
                is(bad, "without a place", "true made true null", p.v.showContextMenu() + " " + p.heard());
                p.getWindow().closePanel(Window.FEATURE_CONTEXT_MENU);
                is(bad, "put away", "closed 6", p.heard());
                rows(a, bad, p);
            });
        });
    }
    private static void rows(Activity a, StringBuilder bad, Page p) throws ReflectiveOperationException {
        is(bad, "a list's row", "true row 1 11 b true", p.list.showContextMenu(5, 40) + " " + p.heard());
        p.getWindow().closePanel(Window.FEATURE_CONTEXT_MENU);
        p.heard();
        is(bad, "a row pressed itself", "true row 2 12 c true", p.list.getChildAt(2).performLongClick(3, 3) + " " + p.heard());
        p.getWindow().closePanel(Window.FEATURE_CONTEXT_MENU);
        p.heard();
        p.list.setOnItemLongClickListener((l, row, at, id) -> { p.heard.add("long " + at + " " + id); return true; });
        is(bad, "a list that listens for them", "true long 2 12", p.list.getChildAt(2).performLongClick(3, 3) + " " + p.heard());
        is(bad, "a place without a row", "-1 1 11", p.list.pointToPosition(5, 95) + " " + p.list.pointToPosition(5, 31) + " " + p.list.pointToRowId(5, 59));

        // A text: nothing by a long press of a finger but what that takes, a menu by a mouse's right button.
        p.made = "";
        final long now = SystemClock.uptimeMillis();
        final MotionEvent.PointerProperties id = new MotionEvent.PointerProperties();
        id.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        final MotionEvent.PointerCoords at = new MotionEvent.PointerCoords();
        at.x = p.field.getLayout().getPrimaryHorizontal(6) - 1;
        at.y = 10;
        p.field.onTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 1, new MotionEvent.PointerProperties[] { id }, new MotionEvent.PointerCoords[] { at }, 0,
            MotionEvent.BUTTON_SECONDARY, 1, 1, 1, 0, InputDevice.SOURCE_MOUSE, 0));
        final StringBuilder all = new StringBuilder();
        for (String name : new String[] { "undo", "redo", "cut", "copy", "paste", "paste_as_plain_text", "selectAll", "share", "autofill" })
            all.append(a.getResources().getString(a.getResources().getIdentifier(name, "string", "android"))).append(name.equals("selectAll") || name.equals("paste") ? "; " : " (not now); ");
        final String paste = a.getResources().getString(android.R.string.paste);
        is(bad, "a text's, under a mouse", all.toString(), p.made.replace(paste + " (not now)", paste));      /* (there may be nothing to paste) */
        is(bad, "its cursor put there, and the focus left where it was", "6 6 false", p.field.getSelectionStart() + " " + p.field.getSelectionEnd() + " " + p.field.isFocused());
        p.getWindow().closePanel(Window.FEATURE_CONTEXT_MENU);

        // A tooltip: where the press comes to nothing else, until the next touch, or for a moment once the finger is up.
        final int before = windows();
        p.v.setOnCreateContextMenuListener(null);
        is(bad, "nothing to say", "false 0", p.v.performLongClick(5, 5) + " " + (windows() - before));
        p.v.setTooltipText("what it is for");
        is(bad, "a tooltip", "true 1", p.v.performLongClick(5, 5) + " " + (windows() - before));
        p.v.performLongClick(5, 5);
        is(bad, "one at a time", 1, windows() - before);
        tap(p.list, 5, 85);
        is(bad, "gone with a touch", 0, windows() - before);
        p.v.setEnabled(false);
        is(bad, "none of a view that is disabled", "false 0", p.v.performLongClick(5, 5) + " " + (windows() - before));
        p.v.setEnabled(true);
        p.v.setClickable(false);
        p.v.setLongClickable(false);
        final long down = SystemClock.uptimeMillis();
        final MotionEvent finger = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 5, 5, 0);
        finger.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        is(bad, "a view that is only that takes the finger", "true false", p.v.onTouchEvent(finger) + " " + p.v.isPressed());
        later(bad, () -> {
            is(bad, "for as long as it stays", 1, windows() - before);
            p.v.onTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 5, 5, 0));
            is(bad, "and a moment after", 1, windows() - before);
            new Handler(Looper.getMainLooper()).postDelayed(() -> later(bad, () -> {
                is(bad, "then gone", 0, windows() - before);
                p.dismiss();
                Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                Turns.start(p.host);
            }), 1500);
        });
    }
    private static int windows() throws ReflectiveOperationException {
        final java.lang.reflect.Field f = Class.forName("megler.ViewRoot").getDeclaredField("sRoots");
        f.setAccessible(true);
        return ((java.util.Collection<?>) f.get(null)).size();
    }
}

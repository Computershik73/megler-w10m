package megler.test.actions;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toolbar;
import java.lang.reflect.Method;
import java.util.ArrayList;

/**
 * Action modes and menus, a step at a time: each does something, as a rule with a touch given as the shell gives one, and then
 * looks until what must come of it is there, ten seconds at most. "I/ActionsTest: <step> ok", or what is still missing. A step
 * "wants ..." is the host's: a picture to be taken, after which it presses F12, or the back key.
 */
public class Main extends Activity {
    private static final String TAG = "ActionsTest";
    private static final int PATIENCE = 10000, MENU_ID = 100;

    private interface Act { void run() throws Exception; }
    private interface Check { String missing() throws Exception; }
    private static final class Step {
        final String name; final Act act; final Check check;
        Step(String n, Act a, Check c) { name = n; act = a; check = c; }
    }
    private final ArrayList<Step> steps = new ArrayList<>();
    private final Handler main = new Handler();
    private int ok, failed, next, backs;
    private boolean hostDone;

    private Toolbar toolbar;
    private View box;
    private Group group;
    private EditText field, empty;
    private ListView list;
    private ScrollView scroll;
    private View low;

    /** What the window was told: "+" and "-" with the mode's type, F or P. */
    private final StringBuilder window = new StringBuilder();
    private ActionMode mode, started;
    private Said said;
    private ActionMode windowOwn;

    // ---- the steps

    private void step(String name, Act act, Check check) { steps.add(new Step(name, act, check)); }
    private void picture(String name) {
        step("picture " + name, () -> { hostDone = false; Log.i(TAG, "wants picture " + name); }, () -> hostDone ? null : "the picture");
    }
    private void run() {
        if (next == steps.size()) { Log.i(TAG, "done ok=" + ok + " failed=" + failed); return; }
        final Step s = steps.get(next);
        final long from = SystemClock.uptimeMillis();
        try { s.act.run(); } catch (Throwable e) { Log.w(TAG, s.name, e); over(s, "its beginning: " + e); return; }
        main.postDelayed(new Runnable() {
            @Override public void run() {
                String missing;
                try { missing = s.check.missing(); } catch (Throwable e) { missing = String.valueOf(e); if (SystemClock.uptimeMillis() - from > PATIENCE) Log.w(TAG, s.name, e); }
                if (missing != null && SystemClock.uptimeMillis() - from <= (s.name.startsWith("picture") ? 6 * PATIENCE : PATIENCE)) main.postDelayed(this, 50);
                else over(s, missing);
            }
        }, 50);
    }
    private void over(Step s, String missing) {
        if (missing == null) { ok++; Log.i(TAG, s.name + " ok"); }
        else { failed++; Log.i(TAG, s.name + " FAILED: " + missing); }
        next++;
        main.post(this::run);
    }
    private static String same(String what, Object want, Object got) { return String.valueOf(want).equals(String.valueOf(got)) ? null : what + " " + got + ", not " + want; }
    private static String first(String... missing) { for (String m : missing) if (m != null) return m; return null; }

    // ---- touches, as the shell gives them

    private Method dispatch;
    private long downAt;
    private float downX, downY;
    private void touch(int action, float x, float y) throws Exception {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) { downAt = now; downX = x; downY = y; }
        if (dispatch == null) dispatch = Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class);
        MotionEvent e = MotionEvent.obtain(downAt, now, action, x, y, 0);
        e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        dispatch.invoke(null, e);
    }
    private void release() throws Exception { touch(MotionEvent.ACTION_UP, downX, downY); }
    private void tap(float x, float y) throws Exception {
        touch(MotionEvent.ACTION_DOWN, x, y);
        main.postDelayed(() -> { try { release(); } catch (Exception e) { Log.w(TAG, "release", e); } }, 60);
    }
    private static Rect on(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }
    private void tap(View v) throws Exception {
        if (v == null) throw new IllegalStateException("nothing to tap");
        Rect r = on(v);
        tap(r.exactCenterX(), r.exactCenterY());
    }
    /** Pressed where the character `at` of the field's first line is; let go of by release(). */
    private void press(TextView t, int at) throws Exception {
        Rect r = on(t);
        touch(MotionEvent.ACTION_DOWN, r.left + t.getTotalPaddingLeft() + t.getLayout().getPrimaryHorizontal(at) + 2,
              r.top + t.getTotalPaddingTop() + t.getLayout().getLineBottom(0) / 2f);
    }
    private View row(int i) { return list.getChildAt(i - list.getFirstVisiblePosition()); }

    // ---- what is on the screen of a mode

    /** The contextual bar or the floating toolbar, null while there is none on the screen. */
    private static View bar(ActionMode m) throws Exception {
        if (m == null) return null;
        Method bar = m.getClass().getMethod("meglerBar");
        bar.setAccessible(true);
        View v = (View) bar.invoke(m);
        return v != null && v.isAttachedToWindow() && v.getWidth() > 0 ? v : null;
    }
    private static void texts(View v, ArrayList<String> out) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView && ((TextView) v).getText().length() > 0) out.add(((TextView) v).getText().toString());
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) texts(((ViewGroup) v).getChildAt(i), out);
    }
    private static ArrayList<String> texts(View v) { ArrayList<String> out = new ArrayList<>(); texts(v, out); return out; }
    private static View find(View v, String text) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
        if (text.contentEquals(String.valueOf(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View f = find(((ViewGroup) v).getChildAt(i), text);
            if (f != null) return f;
        }
        return null;
    }
    private String inside(View bar) {
        Rect r = on(bar), screen = new Rect(0, 0, getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
        return screen.contains(r) ? null : "the bar at " + r.toShortString() + " is not within " + screen.toShortString();
    }
    private static String of(int name) { return android.content.res.Resources.getSystem().getString(name); }
    private String text(int name) { return getString(name); }

    /** A mode's callback that writes down what it hears and shows the items it has been given. */
    private static class Said extends ActionMode.Callback2 {
        final StringBuilder log = new StringBuilder();
        String[] items;
        final Rect content;
        boolean takes = true, eats = true;
        Said(Rect c, String... i) { content = c; items = i; }
        private void fill(Menu m) {
            m.clear();
            for (int i = 0; i < items.length; i++) {
                boolean late = items[i].startsWith("Later");
                m.add(Menu.NONE, MENU_ID + i, i, items[i]).setShowAsAction(late ? MenuItem.SHOW_AS_ACTION_NEVER : MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }
        }
        @Override public boolean onCreateActionMode(ActionMode m, Menu menu) { log.append(" create"); if (takes) fill(menu); return takes; }
        @Override public boolean onPrepareActionMode(ActionMode m, Menu menu) { log.append(" prepare"); fill(menu); return true; }
        @Override public boolean onActionItemClicked(ActionMode m, MenuItem i) { log.append(" click:").append(i.getTitle()); return eats; }
        @Override public void onDestroyActionMode(ActionMode m) { log.append(" destroy"); }
        @Override public void onGetContentRect(ActionMode m, View v, Rect out) { if (content != null) out.set(content); else super.onGetContentRect(m, v, out); }
        int count(String what) { int n = 0; for (int at = log.indexOf(what); at >= 0; at = log.indexOf(what, at + 1)) n++; return n; }
    }

    /** A mode of the app's own, as AppCompat makes one for a list. */
    private static final class Own extends ActionMode {
        final String of;
        Own(String o) { of = o; }
        @Override public void setTitle(CharSequence t) {} @Override public void setTitle(int r) {}
        @Override public void setSubtitle(CharSequence s) {} @Override public void setSubtitle(int r) {}
        @Override public void setCustomView(View v) {} @Override public View getCustomView() { return null; }
        @Override public CharSequence getTitle() { return of; } @Override public CharSequence getSubtitle() { return null; }
        @Override public void invalidate() {} @Override public void finish() {}
        @Override public Menu getMenu() { return null; } @Override public android.view.MenuInflater getMenuInflater() { return null; }
    }
    /** A group that makes its children's modes itself, written before modes had types. */
    private static final class Group extends FrameLayout {
        boolean own;
        Group(Context c) { super(c); }
        @Override public ActionMode startActionModeForChild(View v, ActionMode.Callback cb) { return own ? new Own("group") : super.startActionModeForChild(v, cb); }
    }

    @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback cb, int type) { return windowOwn != null ? windowOwn : super.onWindowStartingActionMode(cb, type); }
    @Override public void onActionModeStarted(ActionMode m) { super.onActionModeStarted(m); started = m; window.append(m.getType() == ActionMode.TYPE_FLOATING ? "+F" : "+P"); }
    @Override public void onActionModeFinished(ActionMode m) { super.onActionModeFinished(m); window.append(m.getType() == ActionMode.TYPE_FLOATING ? "-F" : "-P"); }
    @Override public void onBackPressed() { backs++; }
    private boolean slowPress;
    private final StringBuilder order = new StringBuilder();
    /** A press the window is slow to handle, the first after slowPress is set: longer than a long press takes, and a message due after it. */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        boolean taken = super.dispatchTouchEvent(e);
        if (slowPress && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            slowPress = false;
            main.postAtFrontOfQueue(() -> order.append(" message"));
            SystemClock.sleep(900);
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) order.append(" up");
        return taken;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_F12) { if (e.getAction() == KeyEvent.ACTION_UP) hostDone = true; return true; }
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        toolbar = new Toolbar(this);
        toolbar.setTitle("Bar");
        toolbar.setBackgroundColor(0xFFCFD8DC);
        column.addView(toolbar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 56));
        group = new Group(this);
        box = new View(this);
        box.setBackgroundColor(0xFF80CBC4);
        group.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 100));
        column.addView(group, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 130));
        field = new EditText(this);
        field.setText("alpha beta gamma");
        column.addView(field, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 56));
        empty = new EditText(this);
        column.addView(empty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 56));
        list = new ListView(this);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_activated_1, new String[] { "zero", "one", "two", "three", "four", "five", "six", "seven" }));
        column.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 220));
        scroll = new ScrollView(this);
        LinearLayout tall = new LinearLayout(this);
        tall.setOrientation(LinearLayout.VERTICAL);
        View high = new View(this);
        high.setBackgroundColor(Color.LTGRAY);
        tall.addView(high, new LinearLayout.LayoutParams(200, 60));
        low = new View(this);
        low.setBackgroundColor(Color.DKGRAY);
        tall.addView(low, new LinearLayout.LayoutParams(200, 60));
        tall.addView(new View(this), new LinearLayout.LayoutParams(200, 300));
        scroll.addView(tall);
        column.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 80));
        setContentView(column);
        floating();
        contextual();
        lists();
        texts();
        drags();
        menus();
        searches();
        kept();
        taps();
        main.postDelayed(this::run, 500);
    }

    private void floating() {
        step("floating", () -> {
            said = new Said(new Rect(150, 30, 330, 60), "First item", "Second item", "Third item", "Fourth item", "Fifth item", "Later on");
            mode = box.startActionMode(said, ActionMode.TYPE_FLOATING);
        }, () -> {
            if (mode == null) return "no mode";
            View bar = bar(mode);
            if (bar == null) return "the toolbar";
            Rect r = on(bar), content = new Rect(said.content);
            content.offset(on(box).left, on(box).top);
            ArrayList<String> shown = texts(bar);
            return first(same("type", ActionMode.TYPE_FLOATING, mode.getType()), same("heard", " create prepare", said.log), same("the window heard", "+F", window), inside(bar),
                         r.bottom <= content.top || r.top >= content.bottom ? null : "the bar at " + r.toShortString() + " covers " + content.toShortString(),
                         shown.size() >= 2 && shown.size() < 6 && "First item".equals(shown.get(0)) && "Second item".equals(shown.get(1)) ? null : "the row " + shown,
                         find(bar, more()) != null ? null : "the button for the rest");
        });
        picture("floating");
        step("floating-click", () -> tap(find(bar(mode), "Second item")),
             () -> first(same("clicks", 1, said.count("click:")), same("clicks of it", 1, said.count("click:Second item")), same("ends", 0, said.count("destroy")), bar(mode) != null ? null : "the toolbar"));
        step("floating-more", () -> tap(find(bar(mode), more())), () -> {
            View bar = bar(mode);
            if (find(bar, "Later on") == null) return "the rest: " + texts(bar);
            return first(find(bar, "First item") == null ? null : "the row is still there", find(bar, less()) != null ? null : "the way back", inside(bar));
        });
        picture("floating-more");
        step("floating-more-click", () -> tap(find(bar(mode), "Later on")), () -> same("clicks of it", 1, said.count("click:Later on")));
        step("floating-less", () -> tap(find(bar(mode), less())), () -> find(bar(mode), "First item") != null ? null : "the row");
        step("floating-invalidate", () -> { said.items = new String[] { "Only" }; mode.invalidate(); }, () -> same("shown", "[Only]", texts(bar(mode))));
        step("floating-menu-changed", () -> mode.getMenu().add(Menu.NONE, 7, 7, "Added").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM), () -> same("shown", "[Only, Added]", texts(bar(mode))));
        final int[] top = new int[1];
        step("floating-moves", () -> { top[0] = on(bar(mode)).top; said.content.offset(0, 25); mode.invalidateContentRect(); },
             () -> bar(mode) == null ? "the toolbar" : same("its top", top[0] + 25, on(bar(mode)).top));
        step("floating-hides", () -> mode.hide(1500), () -> bar(mode) == null ? null : "still there");
        step("floating-returns", () -> {}, () -> bar(mode) != null ? null : "the toolbar");
        step("floating-finish", () -> { window.setLength(0); mode.finish(); mode.finish(); },
             () -> first(same("ends", 1, said.count("destroy")), same("the window heard", "-F", window), bar(mode) == null ? null : "the toolbar is still there"));
        step("floating-replaced", () -> {
            window.setLength(0);
            said = new Said(null, "Old");
            box.startActionMode(said, ActionMode.TYPE_FLOATING);
            mode = box.startActionMode(new Said(null, "New"), ActionMode.TYPE_FLOATING);
        }, () -> first(same("ends of the first", 1, said.count("destroy")), same("the window heard", "+F-F+F", window), same("shown", "[New]", texts(bar(mode)))));
        step("floating-view-gone", () -> group.removeView(box), () -> bar(mode) == null ? null : "still there");
        step("floating-view-back", () -> { mode.finish(); group.addView(box); }, () -> box.getWidth() > 0 && !box.isLayoutRequested() ? null : "the view");
        step("refused", () -> { window.setLength(0); said = new Said(null, "No"); said.takes = false; mode = box.startActionMode(said, ActionMode.TYPE_FLOATING); },
             () -> first(mode == null ? null : "a mode", same("heard", " create", said.log), same("the window heard", "", window)));
        step("window-own", () -> { windowOwn = new Own("window"); said = new Said(null, "No"); mode = box.startActionMode(said, ActionMode.TYPE_FLOATING); },
             () -> { ActionMode own = windowOwn; windowOwn = null; return first(mode == own || own == null ? null : "not the window's own mode", same("heard", "", said.log), same("the window heard", "+P", window)); });
        step("group-own", () -> { group.own = true; mode = box.startActionMode(new Said(null, "No")); },
             () -> first(mode instanceof Own && "group".contentEquals(mode.getTitle()) ? null : "not the group's own mode"));
        step("group-floating", () -> { mode = box.startActionMode(new Said(null, "Yes"), ActionMode.TYPE_FLOATING); }, () -> same("shown", "[Yes]", texts(bar(mode))));
        step("group-done", () -> { group.own = false; mode.finish(); }, () -> bar(mode) == null ? null : "still there");
    }
    private String more() { return of(android.content.res.Resources.getSystem().getIdentifier("floating_toolbar_open_overflow_description", "string", "android")); }
    private String less() { return of(android.content.res.Resources.getSystem().getIdentifier("floating_toolbar_close_overflow_description", "string", "android")); }

    private void contextual() {
        final int[] top = new int[1];
        step("contextual", () -> {
            window.setLength(0);
            top[0] = on(toolbar).top;
            said = new Said(null, "Delete", "Later on");
            mode = startActionMode(said);
            mode.setTitle("Chosen");
            mode.setSubtitle("two");
        }, () -> {
            View bar = bar(mode);
            if (bar == null) return "the bar";
            Rect r = on(bar);
            ArrayList<String> shown = texts(bar);
            return first(same("type", ActionMode.TYPE_PRIMARY, mode.getType()), same("the window heard", "+P", window), same("the content's top", top[0], on(toolbar).top),
                         r.left == 0 && r.width() == getResources().getDisplayMetrics().widthPixels && r.bottom == top[0] && r.height() >= 40 ? null : "the bar at " + r.toShortString() + " over content from " + top[0],
                         shown.contains("Chosen") && shown.contains("two") && find(bar, "Delete") != null && !shown.contains("Later on") ? null : "shown " + shown);
        });
        picture("contextual");
        step("contextual-click", () -> tap(find(bar(mode), "Delete")), () -> first(same("clicks", 1, said.count("click:Delete")), same("ends", 0, said.count("destroy"))));
        step("contextual-back", () -> Log.i(TAG, "wants back"),
             () -> first(same("ends", 1, said.count("destroy")), same("the window heard", "+P-P", window), bar(mode) == null ? null : "the bar is still there", same("the activity's backs", 0, backs)));
        step("contextual-done", () -> { said = new Said(null, "Delete"); mode = startActionMode(said); }, () -> bar(mode) != null ? null : "the bar");
        step("contextual-close", () -> tap(find(bar(mode), of(android.content.res.Resources.getSystem().getIdentifier("action_mode_done", "string", "android")))),
             () -> first(same("ends", 1, said.count("destroy")), bar(mode) == null ? null : "the bar is still there"));
    }

    private void lists() {
        final StringBuilder heard = new StringBuilder();
        final int[] clicks = { 0, -1 };
        list.setOnItemClickListener((p, v, position, id) -> { clicks[0]++; clicks[1] = position; });
        step("list-long-press", () -> {
            list.setChoiceMode(AbsListView.CHOICE_MODE_MULTIPLE_MODAL);
            list.setMultiChoiceModeListener(new AbsListView.MultiChoiceModeListener() {
                @Override public boolean onCreateActionMode(ActionMode m, Menu menu) { heard.append(" create"); menu.add("Archive").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS); return true; }
                @Override public boolean onPrepareActionMode(ActionMode m, Menu menu) { return false; }
                @Override public boolean onActionItemClicked(ActionMode m, MenuItem i) { heard.append(" click:").append(i.getTitle()); return true; }
                @Override public void onDestroyActionMode(ActionMode m) { heard.append(" destroy"); }
                @Override public void onItemCheckedStateChanged(ActionMode m, int position, long id, boolean checked) { heard.append(' ').append(position).append(checked ? '+' : '-'); m.setTitle(String.valueOf(list.getCheckedItemCount())); }
            });
            started = null;
            touch(MotionEvent.ACTION_DOWN, on(row(1)).exactCenterX(), on(row(1)).exactCenterY());
        }, () -> {
            View bar = bar(started);
            return first(same("heard", " create 1+", heard), bar != null ? null : "the bar", same("chosen", 1, list.getCheckedItemCount()), find(bar, "Archive") != null ? null : "its item", find(bar, "1") != null ? null : "its title: " + texts(bar));
        });
        step("list-release", () -> release(), () -> first(same("heard", " create 1+", heard), same("clicks", 0, clicks[0]), row(1).isActivated() ? null : "the row does not look chosen"));
        step("list-tap-chooses", () -> tap(row(3)), () -> first(same("heard", " create 1+ 3+", heard), same("chosen", 2, list.getCheckedItemCount()), same("clicks", 0, clicks[0]), find(bar(started), "2") != null ? null : "its title: " + texts(bar(started))));
        picture("list");
        step("list-item", () -> tap(find(bar(started), "Archive")), () -> same("heard", " create 1+ 3+ click:Archive", heard));
        step("list-tap-leaves", () -> { heard.setLength(0); tap(row(1)); }, () -> first(same("heard", " 1-", heard), same("chosen", 1, list.getCheckedItemCount())));
        step("list-tap-ends", () -> tap(row(3)), () -> first(same("heard", " 1- 3- destroy", heard), bar(started) == null ? null : "the bar is still there", same("chosen", 0, list.getCheckedItemCount()), same("clicks", 0, clicks[0]), list.isLayoutRequested() ? "the list's layout" : null));
        step("list-tap-opens", () -> tap(row(2)), () -> first(same("clicks", 1, clicks[0]), same("the row", 2, clicks[1]), same("chosen", 0, list.getCheckedItemCount())));
    }

    /** (As Android's editor has it: a long press takes the word under the finger at once, and the toolbar comes when the finger is lifted.) */
    private void texts() {
        step("text-long-press", () -> {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(null, "before"));
            started = null;
            window.setLength(0);
            press(field, 7);
        }, () -> first(same("selected", "6..10", field.getSelectionStart() + ".." + field.getSelectionEnd()), bar(started) == null ? null : "a toolbar under the finger", same("the window heard", "", window)));
        step("text-release", () -> release(), () -> {
            View bar = bar(started);
            ArrayList<String> shown = texts(bar);
            Rect at = on(field);
            return first(same("the window heard", "+F", window), bar != null ? null : "the toolbar", same("selected", "6..10", field.getSelectionStart() + ".." + field.getSelectionEnd()), inside(bar),
                         shown.size() >= 3 && shown.get(0).equalsIgnoreCase(text(android.R.string.cut)) && shown.get(1).equalsIgnoreCase(text(android.R.string.copy)) && shown.get(2).equalsIgnoreCase(text(android.R.string.paste)) ? null : "shown " + shown,
                         on(bar).bottom <= at.top + at.height() / 2 || on(bar).top >= at.top + at.height() / 2 ? null : "the bar at " + on(bar).toShortString() + " covers the text at " + at.toShortString());
        });
        picture("text");
        step("text-copy", () -> tap(find(bar(started), text(android.R.string.copy))),
             () -> first(same("the clipboard", "beta", clip()), same("the window heard", "+F-F", window), same("selected", "10..10", field.getSelectionStart() + ".." + field.getSelectionEnd()), bar(started) == null ? null : "the toolbar is still there"));
        step("text-insert", () -> { started = null; Rect r = on(empty); touch(MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY()); }, () -> same("shown", "[" + text(android.R.string.paste) + "]", texts(bar(started))));
        step("text-insert-release", () -> release(), () -> bar(started) != null ? null : "the toolbar");
        step("text-paste", () -> tap(find(bar(started), text(android.R.string.paste))), () -> first(same("the text", "beta", empty.getText()), bar(started) == null ? null : "the toolbar is still there"));
        step("text-all-press", () -> { started = null; press(field, 12); }, () -> same("selected", "11..16", field.getSelectionStart() + ".." + field.getSelectionEnd()));
        step("text-all-release", () -> release(), () -> first(same("selected", "11..16", field.getSelectionStart() + ".." + field.getSelectionEnd()), bar(started) != null ? null : "the toolbar"));
        step("text-all", () -> {
            View all = find(bar(started), text(android.R.string.selectAll));
            if (all != null) tap(all); else { tap(find(bar(started), more())); main.postDelayed(() -> { try { tap(find(bar(started), text(android.R.string.selectAll))); } catch (Exception e) { Log.w(TAG, "all", e); } }, 700); }
        }, () -> first(same("selected", "0..16", field.getSelectionStart() + ".." + field.getSelectionEnd()), bar(started) != null ? null : "the toolbar", find(bar(started), text(android.R.string.selectAll)) == null ? null : "all of it can be selected still"));
        step("text-tap-ends", () -> { Rect r = on(field); tap(r.left + field.getTotalPaddingLeft() + field.getLayout().getPrimaryHorizontal(3) + 1, r.exactCenterY()); },
             () -> first(same("selected", "3..3", field.getSelectionStart() + ".." + field.getSelectionEnd()), bar(started) == null ? null : "the toolbar is still there"));
        step("text-custom", () -> {
            said = new Said(null) {
                @Override public boolean onCreateActionMode(ActionMode m, Menu menu) { log.append(" create"); menu.removeItem(android.R.id.copy); menu.add(Menu.NONE, 9, 5, "Look up").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS); return takes; }
                @Override public boolean onPrepareActionMode(ActionMode m, Menu menu) { return false; }
            };
            field.setCustomSelectionActionModeCallback(said);
            started = null;
            // (Long enough after the tap before: a second one right after it takes a word at once, and no long press comes of it.)
            main.postDelayed(() -> { try { press(field, 7); } catch (Exception e) { Log.w(TAG, "custom", e); } }, 500);
        }, () -> same("selected", "6..10", field.getSelectionStart() + ".." + field.getSelectionEnd()));
        step("text-custom-release", () -> release(), () -> { ArrayList<String> shown = texts(bar(started)); return shown.contains("Look up") && !shown.contains(text(android.R.string.copy)) ? null : "shown " + shown; });
        step("text-custom-click", () -> tap(find(bar(started), "Look up")), () -> first(same("clicks", 1, said.count("click:Look up")), same("selected", "6..10", field.getSelectionStart() + ".." + field.getSelectionEnd())));
        step("text-back", () -> Log.i(TAG, "wants back"),
             () -> first(same("ends", 1, said.count("destroy")), bar(started) == null ? null : "the toolbar is still there", same("selected", "10..10", field.getSelectionStart() + ".." + field.getSelectionEnd()), same("the activity's backs", 0, backs)));
        step("text-refused", () -> { said.takes = false; said.log.setLength(0); started = null; press(field, 7); }, () -> same("selected", "6..10", field.getSelectionStart() + ".." + field.getSelectionEnd()));
        step("text-refused-release", () -> release(), () -> {
            String bad = first(same("heard", " create", said.log), same("selected", "10..10", field.getSelectionStart() + ".." + field.getSelectionEnd()), started == null ? null : "a mode");
            if (bad == null) field.setCustomSelectionActionModeCallback(null);
            return bad;
        });
    }
    private void move(float x, float y) throws Exception { downX = x; downY = y; touch(MotionEvent.ACTION_MOVE, x, y); }
    private void move(View v) throws Exception { Rect r = on(v); move(r.exactCenterX(), r.exactCenterY()); }

    /**
     * What is dragged from one view to another (View.startDragAndDrop, which said no to everything): the views that say at the beginning that they take
     * it hear where it is, and the one it is let go of over has it; it goes back where nobody has. And a selected text, dragged by a long press on it.
     */
    private void drags() {
        final StringBuilder heard = new StringBuilder();
        final android.widget.FrameLayout stage = new android.widget.FrameLayout(this), group = new android.widget.FrameLayout(this);
        final View source = new View(this), refuses = new View(this), inner = new View(this);
        final Rect at = new Rect();
        step("drag-stage", () -> {
            source.setBackgroundColor(0xFF2060C0);
            refuses.setBackgroundColor(0xFFC04020);
            inner.setBackgroundColor(0xFF208040);
            stage.addView(source, new android.widget.FrameLayout.LayoutParams(50, 50));
            android.widget.FrameLayout.LayoutParams p = new android.widget.FrameLayout.LayoutParams(40, 40);
            p.leftMargin = 60;
            stage.addView(refuses, p);
            p = new android.widget.FrameLayout.LayoutParams(100, 100);
            p.leftMargin = 110;
            stage.addView(group, p);
            p = new android.widget.FrameLayout.LayoutParams(50, 50);
            p.leftMargin = p.topMargin = 40;
            group.addView(inner, p);
            for (View v : new View[] { refuses, inner }) {
                final String name = v == inner ? "inner" : "refuses";
                v.setOnDragListener((w, e) -> {
                    final String[] what = { "?", "started", "at", "drop", "ended", "entered", "exited" };
                    heard.append(' ').append(name).append(':').append(what[e.getAction()]);
                    if (e.getAction() == android.view.DragEvent.ACTION_DRAG_STARTED)
                        heard.append('(').append(e.getClipDescription().getMimeType(0)).append(',').append(e.getClipData()).append(',').append(e.getLocalState()).append(')');
                    if (e.getAction() == android.view.DragEvent.ACTION_DRAG_LOCATION) heard.append(Math.round(e.getX())).append(',').append(Math.round(e.getY()));
                    if (e.getAction() == android.view.DragEvent.ACTION_DROP) heard.append('(').append(e.getClipData().getItemAt(0).getText()).append(')');
                    if (e.getAction() == android.view.DragEvent.ACTION_DRAG_ENDED) heard.append(e.getResult());
                    return w == inner;
                });
            }
            source.setOnTouchListener((v, e) -> { if (e.getAction() == MotionEvent.ACTION_CANCEL) heard.append(" cancelled"); return true; });
            android.widget.FrameLayout.LayoutParams where = new android.widget.FrameLayout.LayoutParams(220, 100, android.view.Gravity.BOTTOM);
            where.bottomMargin = 60;
            ((ViewGroup) getWindow().getDecorView()).addView(stage, where);
        }, () -> inner.getWidth() != 50 ? "no stage" : same("with no finger down", "false", source.startDragAndDrop(ClipData.newPlainText("label", "dragged"), new View.DragShadowBuilder(source), null, 0)));
        final Act lift = () -> {
            heard.setLength(0);
            Rect r = on(source);
            touch(MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY());
            heard.append(source.startDragAndDrop(ClipData.newPlainText("label", "dragged"), new View.DragShadowBuilder(source), "mine", 0));
            heard.append(source.startDragAndDrop(ClipData.newPlainText("label", "another"), new View.DragShadowBuilder(source), "mine", 0));
        };
        final String begun = "truefalse cancelled refuses:started(text/plain,null,mine) inner:started(text/plain,null,mine)";
        step("drag-begins", lift, () -> same("heard", begun, heard));
        step("drag-over", () -> { heard.setLength(0); move(refuses); move(inner); }, () -> same("heard", " inner:entered inner:at25,25", heard));
        step("drag-out", () -> { heard.setLength(0); Rect r = on(stage); move(r.right - 4, r.top + 4); }, () -> same("heard", " inner:exited", heard));
        picture("drag");
        step("drag-drop", () -> { heard.setLength(0); move(inner); release(); }, () -> same("heard", " inner:entered inner:at25,25 inner:drop(dragged) inner:ended" + true, heard));
        step("drag-again", lift, () -> same("heard", begun, heard));
        step("drag-back", () -> { heard.setLength(0); move(refuses); release(); }, () -> same("heard", " inner:ended" + false, heard));
        step("drag-to-text", () -> { lift.run(); empty.setText("beta"); }, () -> same("heard", begun, heard));
        step("drag-text-drop", () -> { heard.setLength(0); Rect r = on(empty); move(r.left + empty.getTotalPaddingLeft() + 1, r.exactCenterY()); release(); },
             () -> first(same("the text", "draggedbeta", empty.getText()), same("heard", " inner:ended" + true, heard)));
        // A word selected, and taken up by a second long press on it: its toolbar goes, and it is put down before the first word.
        step("drag-word", () -> { ((ViewGroup) stage.getParent()).removeView(stage); started = null; press(field, 7); }, () -> same("selected", "6..10", field.getSelectionStart() + ".." + field.getSelectionEnd()));
        step("drag-word-released", () -> release(), () -> bar(started) != null ? null : "the toolbar");
        step("drag-word-up", () -> main.postDelayed(() -> { try { press(field, 8); } catch (Exception e) { Log.w(TAG, "word", e); } }, 500), () -> bar(started) == null ? null : "the toolbar is still there");
        step("drag-word-down", () -> main.postDelayed(() -> {
            try {
                Rect r = on(field);
                move(r.left + field.getTotalPaddingLeft() + field.getLayout().getPrimaryHorizontal(0), r.exactCenterY());
                release();
            } catch (Exception e) { Log.w(TAG, "word", e); }
        }, 300), () -> same("the text", "betaalpha gamma", field.getText()));
    }
    private String clip() { ClipData d = getSystemService(ClipboardManager.class).getPrimaryClip(); return d == null || d.getItemCount() == 0 ? null : String.valueOf(d.getItemAt(0).getText()); }

    /** Two taps, the second begun 20 ms after the first is over and held for 120 ms. */
    private void taps() {
        final int[] clicks = new int[1];
        step("quick-taps", () -> {
            box.setOnClickListener(v -> clicks[0]++);
            final float x = on(box).exactCenterX(), y = on(box).exactCenterY();
            tap(x, y);
            main.postDelayed(() -> { try { touch(MotionEvent.ACTION_DOWN, x, y); } catch (Exception e) { Log.w(TAG, "quick", e); } }, 80);
            main.postDelayed(() -> { try { release(); } catch (Exception e) { Log.w(TAG, "quick", e); } }, 200);
        }, () -> same("clicks", 2, clicks[0]));
        // A tap of the host's, 60 ms long, whose press takes the main thread 900 ms: its release is there by then, and goes before
        // any message that is due, the long press among them.
        final StringBuilder heard = new StringBuilder();
        step("slow-press", () -> {
            box.setOnClickListener(v -> heard.append(" click"));
            box.setOnLongClickListener(v -> { heard.append(" long"); return true; });
            order.setLength(0);
            slowPress = true;
            Rect r = on(box);
            Log.i(TAG, "wants tap " + r.centerX() + "," + r.centerY());
        }, () -> first(slowPress ? "the tap" : null, same("the order", " up message", order), same("heard", " click", heard)));
        // To see the screen, as an app that records or shares it asks: no, as from a user who declines.
        final android.media.projection.MediaProjectionManager screens = getSystemService(android.media.projection.MediaProjectionManager.class);
        step("screen-asked-for", () -> { answered = null; startActivityForResult(screens.createScreenCaptureIntent(), 77); },
            () -> first(same("answered", "77 0 null", answered), same("a projection", null, screens.getMediaProjection(0, null))));
        // An app that stands still: Back pressed twice meanwhile has Megler say where each of its threads is, and is heard after it.
        final int[] before = new int[1];
        step("stands-still", () -> { before[0] = backs; Log.i(TAG, "wants backs"); standsStill(); }, () -> same("heard after it", before[0] + 2, backs));
    }
    private void standsStill() throws InterruptedException { Thread.sleep(3000); }
    private String answered;
    @Override protected void onActivityResult(int request, int result, android.content.Intent data) { answered = request + " " + result + " " + data; }

    /**
     * The app's own search (SearchManager, SearchView, the search dialog): its description found for this activity by the app's default, a query sent from a SearchView and one
     * from the dialog there where it says, what was searched for before suggested as one types and sent when it is chosen.
     */
    private void searches() {
        final android.app.SearchManager manager = getSystemService(android.app.SearchManager.class);
        final android.widget.SearchView[] view = new android.widget.SearchView[1];
        step("search-described", () -> {}, () -> {
            final android.app.SearchableInfo s = manager.getSearchableInfo(getComponentName());
            if (s == null) return "a description";
            return first(same("where", "megler.test.actions/.Found", s.getSearchActivity().flattenToShortString()), same("hint", R("string", "search_hint"), s.getHintId()),
                same("suggestions", "megler.test.actions.recent  ? 0", s.getSuggestAuthority() + " " + s.getSuggestSelection() + " " + s.getSuggestThreshold()),
                same("by voice", false, s.getVoiceSearchEnabled()), same("for the whole phone", 0, manager.getSearchablesInGlobalSearch().size()));
        });
        step("search-remembered", () -> {
            final android.provider.SearchRecentSuggestions recent = new android.provider.SearchRecentSuggestions(this, Recent.AUTHORITY, Recent.DATABASE_MODE_QUERIES);
            recent.clearHistory();
            recent.saveRecentQuery("seven seas", null);
            SystemClock.sleep(20);
            recent.saveRecentQuery("eight", null);
            SystemClock.sleep(20);
            recent.saveRecentQuery("Seventh son", null);
        }, () -> {
            final StringBuilder b = new StringBuilder();
            try (android.database.Cursor c = getContentResolver().query(android.net.Uri.parse("content://" + Recent.AUTHORITY + "/search_suggest_query"), null, " ?", new String[] { "sev" }, null)) {
                while (c.moveToNext()) b.append(c.getString(c.getColumnIndexOrThrow(android.app.SearchManager.SUGGEST_COLUMN_TEXT_1))).append(',');
            }
            return same("what begins so", "Seventh son,seven seas,", b);
        });
        step("search-view", () -> {
            Found.heard.setLength(0);
            view[0] = new android.widget.SearchView(this);
            view[0].setIconifiedByDefault(false);
            view[0].setSearchableInfo(manager.getSearchableInfo(getComponentName()));
            toolbar.addView(view[0], new Toolbar.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            final Bundle data = new Bundle();
            data.putString("from", "the bar");
            view[0].getClass().getMethod("setAppSearchData", Bundle.class).invoke(view[0], data);
            view[0].setQuery("two words", true);
        }, () -> first(same("hint", "Find an action", view[0].getQueryHint()), same("sent", "android.intent.action.SEARCH two words of two words with the bar;", Found.heard)));
        final android.widget.AutoCompleteTextView[] field = new android.widget.AutoCompleteTextView[1];
        step("search-suggests", () -> {
            Found.heard.setLength(0);
            field[0] = view[0].findViewById(getResources().getIdentifier("search_src_text", "id", "android"));
            field[0].requestFocus();
            view[0].setQuery("sev", false);
        }, () -> first(same("suggested", 2, view[0].getSuggestionsAdapter() == null ? -1 : view[0].getSuggestionsAdapter().getCount()), field[0].isPopupShowing() ? null : "their list"));
        picture("suggestions");
        step("search-chosen", () -> field[0].getOnItemClickListener().onItemClick(null, null, 0, 0), () -> first(field[0].isPopupShowing() ? "the list gone" : null,
            same("sent", "android.intent.action.SEARCH Seventh son of sev with the bar;", Found.heard)));
        final java.lang.reflect.Method shown = java.util.Arrays.stream(android.app.SearchManager.class.getMethods()).filter(m -> m.getName().equals("isVisible")).findFirst().orElse(null);
        final int[] gone = new int[1];
        step("search-dialog", () -> {
            Found.heard.setLength(0);
            toolbar.removeView(view[0]);
            manager.setOnDismissListener(() -> gone[0]++);
            same("opened", true, onSearchRequested());
        }, () -> (Boolean) shown.invoke(manager) ? null : "the dialog");
        picture("search");
        step("search-dialog-sent", () -> { final Bundle data = new Bundle(); data.putString("from", "the dialog"); manager.stopSearch(); triggerSearch("one more", data); },
            () -> first(same("sent", "android.intent.action.SEARCH one more of one more with the dialog;", Found.heard), (Boolean) shown.invoke(manager) ? "the dialog gone" : null, same("told of", 2, gone[0])));
    }
    /** An activity made again with its dialog and its fragments, the keys and the touches an app sends itself, and what a touch does to a screen that looks like a dialog (Kept). */
    private void kept() {
        step("dialog-shown", () -> { Kept.heard.setLength(0); Kept.made = 0; startActivity(new android.content.Intent(this, Kept.class)); },
            () -> Kept.now == null || !Kept.now.dialogShown() ? "the dialog" : same("heard", " made Ann ready Ann", Kept.heard));
        step("dialog-kept", () -> { Kept.now.field().setText("half"); Kept.now.field().setSelection(4); Kept.now.recreate(); },
            () -> first(same("made", 2, Kept.made), Kept.now.dialogShown() ? null : "the dialog", same("written", "half", Kept.now.field().getText()), same("heard", " made Ann ready Ann again made Ann ready Ann", Kept.heard)));
        step("fragments-kept", () -> {}, () -> same("the fragments", "the same, made 1, here true; within saved in true", Kept.now.fragments()));
        step("keys-sent", () -> { Kept.heard.setLength(0); Kept.now.field().requestFocus(); Kept.now.keys(); },
            () -> first(same("sent", "refused, written half Hi5, then the dialog gone, then finishing true", Kept.sent), same("heard", " cancelled over", Kept.heard)));
        step("dialog-screen-touched", () -> { Kept.Small.said = null; startActivity(new android.content.Intent(this, Kept.Small.class)); }, () -> same("touched", "within it there/there, beside it there/gone", Kept.Small.said));
    }
    private int R(String kind, String name) { return getResources().getIdentifier(name, kind, getPackageName()); }

    private void menus() {
        final View[] button = new View[1];
        final StringBuilder heard = new StringBuilder();
        toolbar.setOnMenuItemClickListener(i -> { heard.append(" bar:").append(i.getTitle()); return true; });
        step("menu-added", () -> toolbar.getMenu().add(Menu.NONE, 1, 1, "Edit").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS), () -> { button[0] = find(toolbar, "Edit"); return button[0] != null && button[0].getWidth() > 0 ? null : "shown " + texts(toolbar); });
        step("menu-click", () -> tap(button[0]), () -> same("heard", " bar:Edit", heard));
        step("menu-own-listener", () -> { heard.setLength(0); toolbar.getMenu().findItem(1).setOnMenuItemClickListener(i -> { heard.append(" own:").append(i.getTitle()); return true; }); tap(button[0]); }, () -> same("heard", " own:Edit", heard));
        step("menu-retitled", () -> toolbar.getMenu().findItem(1).setTitle("Save"), () -> { View b = find(toolbar, "Save"); return b == null ? "shown " + texts(toolbar) : b == button[0] ? null : "another button"; });
        step("menu-hidden", () -> toolbar.getMenu().findItem(1).setVisible(false), () -> find(toolbar, "Save") == null ? null : "still there");
        step("visible-part", () -> scroll.scrollTo(0, 80), () -> {
            /* (Asked of the parent, as RecyclerView's and a coordinator's helpers ask it, and of the view.) */
            Rect seen = new Rect(0, 0, low.getWidth(), low.getHeight()), own = new Rect(), box = on(scroll);
            android.graphics.Point at = new android.graphics.Point();
            boolean any = low.getParent().getChildVisibleRect(low, seen, at);
            return first(same("any of it", true, any), same("the part", new Rect(box.left, box.top, box.left + 200, box.top + 40).toShortString(), seen.toShortString()),
                         same("where it begins", new android.graphics.Point(box.left, box.top - 20), at), same("the view's own answer", low.getGlobalVisibleRect(own) + seen.toShortString(), true + own.toShortString()));
        });
        step("visible-none", () -> scroll.scrollTo(0, 150),
             () -> first(same("any of it", false, low.getParent().getChildVisibleRect(low, new Rect(0, 0, low.getWidth(), low.getHeight()), null)), same("the view's own answer", false, low.getGlobalVisibleRect(new Rect()))));
    }
}

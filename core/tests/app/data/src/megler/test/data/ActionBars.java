package megler.test.data;

import android.app.ActionBar;
import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentTransaction;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SearchView;
import android.widget.TextView;
import android.widget.Toolbar;
import java.util.ArrayList;

/** The action bar of a plain Activity: a view of the app's own on it, its style, an item that opens into a view, tabs, a list; and the options menu of a window without one. */
final class ActionBars {
    private ActionBars() {}
    static StringBuilder said;
    static java.util.function.Consumer<String> then;

    static void start(Activity a, java.util.function.Consumer<String> then) {
        said = new StringBuilder();
        ActionBars.then = then;
        a.startActivity(new android.content.Intent(a, Full.class));
    }

    /** With a bar: Theme.Material.Light.DarkActionBar. */
    public static final class Full extends Activity implements ActionBar.TabListener {
        private MenuItem mFind;
        private ActionBar mBar;
        private Toolbar mToolbar;
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        @Override protected void onCreate(Bundle b) {
            super.onCreate(b);
            setTitle("Archive");
            mBar = getActionBar();
            mBar.setDisplayShowCustomEnabled(true);
            final TextView path = new TextView(this);
            path.setText("/sdcard");
            path.setId(1001);
            mBar.setCustomView(path, new ActionBar.LayoutParams(100, 30, Gravity.END | Gravity.CENTER_VERTICAL));
            mBar.addOnMenuVisibilityListener(v -> said.append(v ? "opened " : "closed "));
            final View content = new View(this);
            content.setId(1002);
            setContentView(content);
            mToolbar = findViewById(android.content.res.Resources.getSystem().getIdentifier("action_bar", "id", "android"));
            mHandler.postDelayed(this::look, 700);
        }
        @Override public boolean onCreateOptionsMenu(Menu m) {
            mFind = m.add(0, 11, 0, "Find").setIcon(android.R.drawable.ic_menu_search).setActionView(new SearchView(this));
            mFind.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS | MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
            mFind.setOnActionExpandListener(new MenuItem.OnActionExpandListener() {
                @Override public boolean onMenuItemActionExpand(MenuItem i) { said.append("expands "); return true; }
                @Override public boolean onMenuItemActionCollapse(MenuItem i) { said.append("collapses "); return true; }
            });
            m.add(0, 12, 0, "New").setIcon(android.R.drawable.ic_menu_add).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            m.add(0, 13, 0, "Sort").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
            m.add(0, 14, 0, "Settings");
            return true;
        }
        @Override public boolean onOptionsItemSelected(MenuItem i) { said.append("picked ").append(i.getTitle()).append(' '); return true; }

        private int place(View v) { final Rect r = new Rect(0, 0, v.getWidth(), v.getHeight()); mToolbar.offsetDescendantRectToMyCoords(v, r); return r.left; }
        private static void seen(View v, ArrayList<View> out) {
            if (v.getVisibility() != VISIBLE) return;
            if (v instanceof ImageView || v instanceof TextView) out.add(v);
            if (v instanceof ViewGroup) for (int k = 0; k < ((ViewGroup) v).getChildCount(); k++) seen(((ViewGroup) v).getChildAt(k), out);
        }
        private static final int VISIBLE = View.VISIBLE;
        /* What is on the bar from its start to its end. */
        private String bar() {
            final ArrayList<View> all = new ArrayList<>();
            seen(mToolbar, all);
            java.util.Collections.sort(all, (x, y) -> Integer.compare(place(x), place(y)));
            final StringBuilder b = new StringBuilder();
            for (View v : all) if (v.getWidth() > 0)
                b.append(b.length() > 0 ? "," : "").append(v instanceof EditText ? "field" : v instanceof TextView && ((TextView) v).length() > 0 ? ((TextView) v).getText() : String.valueOf(v.getContentDescription()));
            return b.append(' ').toString();
        }
        private void look() {
            try {
                final View content = findViewById(1002);
                final int[] at = new int[2], under = new int[2];
                mToolbar.getLocationInWindow(at);
                content.getLocationInWindow(under);
                said.append(bar()).append(under[1] - at[1] == mToolbar.getHeight()).append(mToolbar.getBackground() instanceof ColorDrawable).append(' ');
                final View path = findViewById(1001);
                said.append(path.getWidth()).append('x').append(path.getHeight()).append(' ');
                // The title away, the arrow and the app's icon there.
                mBar.setDisplayOptions(ActionBar.DISPLAY_SHOW_CUSTOM | ActionBar.DISPLAY_HOME_AS_UP | ActionBar.DISPLAY_SHOW_HOME);
                mBar.setIcon(android.R.drawable.ic_menu_camera);
                setTitle("Other");
                said.append(mFind.expandActionView()).append(mFind.isActionViewExpanded()).append(' ');
                mHandler.postDelayed(this::expanded, 300);
            } catch (Exception e) { gone(e); }
        }
        private void expanded() {
            try {
                said.append(bar());
                onBackPressed();
                said.append(mFind.isActionViewExpanded()).append(' ');
                mBar.setDisplayShowTitleEnabled(true);
                mBar.setDisplayShowHomeEnabled(false);
                mBar.setCustomView(null);
                mHandler.postDelayed(this::collapsed, 300);
            } catch (Exception e) { gone(e); }
        }
        private void collapsed() {
            try {
                said.append(bar());
                openOptionsMenu();
                closeOptionsMenu();
                // A list on the bar, then tabs under it.
                mBar.setListNavigationCallbacks(new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new String[] { "one", "two" }), (at, id) -> { said.append("chose ").append(at).append(' '); return true; });
                mBar.setNavigationMode(ActionBar.NAVIGATION_MODE_LIST);
                mBar.setSelectedNavigationItem(1);
                mHandler.postDelayed(this::listed, 300);
            } catch (Exception e) { gone(e); }
        }
        private void listed() {
            try {
                said.append(mBar.getSelectedNavigationIndex()).append(" of ").append(mBar.getNavigationItemCount()).append(' ').append(bar());
                for (String s : new String[] { "A", "B", "C" }) mBar.addTab(mBar.newTab().setText(s).setTabListener(this));
                mBar.setNavigationMode(ActionBar.NAVIGATION_MODE_TABS);
                mBar.selectTab(mBar.getTabAt(2));
                mHandler.postDelayed(this::tabbed, 300);
            } catch (Exception e) { gone(e); }
        }
        private void tabbed() {
            try {
                final int[] at = new int[2], under = new int[2];
                mToolbar.getLocationInWindow(at);
                findViewById(1002).getLocationInWindow(under);
                said.append(mBar.getSelectedNavigationIndex()).append(" of ").append(mBar.getTabCount()).append(' ').append(under[1] - at[1] - mToolbar.getHeight()).append(' ').append(bar());
                mBar.removeAllTabs();
                mBar.setNavigationMode(ActionBar.NAVIGATION_MODE_STANDARD);
                ((View) Toolbar.class.getMethod("getNavigationView").invoke(mToolbar)).performClick();
                startActivity(new android.content.Intent(this, Bare.class));
                finish();
            } catch (Exception e) { gone(e); }
        }
        @Override public void onTabSelected(ActionBar.Tab t, FragmentTransaction ft) { said.append('+').append(t.getText()).append(ft != null && ft.isEmpty() ? " " : "? "); }
        @Override public void onTabUnselected(ActionBar.Tab t, FragmentTransaction ft) { said.append('-').append(t.getText()).append(' '); }
        @Override public void onTabReselected(ActionBar.Tab t, FragmentTransaction ft) { said.append('=').append(t.getText()).append(' '); }
        private void gone(Exception e) { said.append(e); finish(); then.accept(said.toString()); }
    }

    /** Without one: Theme.Material.Light.NoActionBar. Its menu comes at the window's foot, by the app's word and by the Menu key. */
    public static final class Bare extends Activity {
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        @Override protected void onCreate(Bundle b) {
            super.onCreate(b);
            setContentView(new View(this));
            said.append("| ").append(getActionBar() == null).append(' ');
            mHandler.postDelayed(() -> { openOptionsMenu(); mHandler.postDelayed(this::open, 300); }, 500);
        }
        @Override public boolean onCreateOptionsMenu(Menu m) { said.append("made "); m.add(0, 21, 0, "New game"); m.add(0, 22, 0, "Sound").setCheckable(true).setChecked(true); return true; }
        @Override public boolean onPrepareOptionsMenu(Menu m) { said.append("prepared "); return true; }
        @Override public boolean onMenuOpened(int f, Menu m) { said.append("opened ").append(f).append(' '); return super.onMenuOpened(f, m); }
        @Override public void onOptionsMenuClosed(Menu m) { said.append("closed "); }
        @Override public boolean onOptionsItemSelected(MenuItem i) { said.append("picked ").append(i.getTitle()).append(' '); return true; }
        private void open() {
            closeOptionsMenu();
            // (As the key of a keyboard has it: the window's callback, then the window.)
            final long now = android.os.SystemClock.uptimeMillis();
            for (int action : new int[] { KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP }) getWindow().getDecorView().dispatchKeyEvent(new KeyEvent(now, now, action, KeyEvent.KEYCODE_MENU, 0));
            mHandler.postDelayed(() -> {
                for (int action : new int[] { KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP }) getWindow().getDecorView().dispatchKeyEvent(new KeyEvent(now, now, action, KeyEvent.KEYCODE_MENU, 0));
                startActivity(new android.content.Intent(this, Over.class));
                finish();
            }, 300);
        }
    }

    /** With one that lies over the content (FEATURE_ACTION_BAR_OVERLAY): a picture under it, and a text that keeps itself off the bars. */
    public static final class Over extends Activity {
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final int[] mHeard = { -1 };
        @Override protected void onCreate(Bundle b) {
            super.onCreate(b);
            requestWindowFeature(android.view.Window.FEATURE_ACTION_BAR_OVERLAY);
            final TextView text = new TextView(this);
            text.setText("under");
            text.setOnApplyWindowInsetsListener((v, in) -> { mHeard[0] = in.getSystemWindowInsetTop(); return v.onApplyWindowInsets(in); });
            setContentView(text);
            text.setOnClickListener(v -> said.append("content "));
            mHandler.postDelayed(() -> look(text, () -> {
                getActionBar().hide();
                mHandler.postDelayed(() -> look(text, () -> { finish(); then.accept(said.toString().trim()); }), 300);
            }), 500);
        }
        private void look(View content, Runnable next) {
            final View decor = getWindow().getDecorView(), bar = decor.findViewById(android.content.res.Resources.getSystem().getIdentifier("action_bar", "id", "android"));
            final int[] at = new int[2], under = new int[2];
            bar.getLocationInWindow(at);
            content.getLocationInWindow(under);
            said.append(said.toString().endsWith("closed ") ? "| " : "").append(under[1]).append(' ').append(content.getHeight() == ((View) content.getParent()).getHeight()).append(' ').append(mHeard[0]).append(' ');
            // (A finger on the bar is the bar's while it is there.)
            final long now = android.os.SystemClock.uptimeMillis();
            for (int action : new int[] { android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP }) decor.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now + 20, action, 200, under[1] + 20, 0));
            content.post(next);
        }
    }
    /** What is wanted, the platform's own words in the language the phone is set to (the suites' second run of the app is in Russian). */
    static String wanted(android.content.Context c) {
        final android.content.res.Resources r = c.getResources();
        String s = WANTED;
        for (String[] w : new String[][] { { "More options", "action_menu_overflow_description" }, { "Collapse", "toolbar_collapse_description" }, { "Navigate up", "action_bar_up_description" } })
            s = s.replace(w[0], r.getString(r.getIdentifier(w[1], "string", "android")));
        return s;
    }
    private static final String WANTED = "Archive,/sdcard,Find,New,More options truetrue 100x30 expands truetrue Collapse,field,More options collapses false Navigate up,Other,Find,New,More options "
        + "opened closed chose 1 1 of 2 Navigate up,Other,two,Find,New,More options +A -A +C 2 of 3 48 Navigate up,Other,Find,New,More options -C picked Other "
        + "| true made prepared opened 0 closed prepared opened 0 closed | 0 true 56 0 true 0 content";
}

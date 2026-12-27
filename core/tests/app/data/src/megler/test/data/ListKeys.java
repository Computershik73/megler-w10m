package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * The keys in a list and a grid, as Android's ListView and GridView take them: an arrow goes to the next row that can be chosen and scrolls so far as
 * shows it, with a little of the one after it; Page and Home and End go further; past the last row the focus goes on to what is below; Enter is a tap
 * of the row; a touch puts the selection away, and the focus brings it back. And a list whose rows have the focus themselves. The places are worked
 * out by Android's rules, by hand: a list 100 high of rows of 30, of which it goes on by 33 at the most, and a grid of three columns, 70 high.
 */
final class ListKeys {
    private static final String NAME = "list-keys";
    private static final int UP = KeyEvent.KEYCODE_DPAD_UP, DOWN = KeyEvent.KEYCODE_DPAD_DOWN, LEFT = KeyEvent.KEYCODE_DPAD_LEFT, RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT,
            PAGE_UP = KeyEvent.KEYCODE_PAGE_UP, PAGE_DOWN = KeyEvent.KEYCODE_PAGE_DOWN, HOME = KeyEvent.KEYCODE_MOVE_HOME, END = KeyEvent.KEYCODE_MOVE_END,
            ENTER = KeyEvent.KEYCODE_ENTER, TOUCH = -1;
    private static final Object[][] KEYS = {
        // key, what has the focus then, the row selected, the first that is seen and its top
        { DOWN, "a; list -1 0/0" }, { DOWN, "list; list 0 0/0" }, { DOWN, "list; list 1 0/0" }, { DOWN, "list; list 3 0/-22" }, { DOWN, "list; list 4 1/-22" },
        { PAGE_DOWN, "list; list 8 8/0" }, { END, "list; list 19 16/-20" }, { DOWN, "z; list 19 16/-20" }, { UP, "list; list 19 16/-20" },
        { PAGE_UP, "list; list 14 14/0" }, { HOME, "list; list 0 0/0" }, { ENTER, "list; list 0 0/0" }, { UP, "a; list 0 0/0" }, { TOUCH, "none; list -1 0/0" },
        { DOWN, "a; list -1 0/0" }, { DOWN, "list; list 0 0/0" }, { END, "list; list 19 16/-20" }, { DOWN, "z; list 19 16/-20" },
        { DOWN, "grid; grid 1 0/0" }, { RIGHT, "grid; grid 2 0/0" }, { RIGHT, "grid; grid 2 0/0" }, { DOWN, "grid; grid 5 0/0" }, { DOWN, "grid; grid 8 0/-20" },
        { DOWN, "grid; grid 9 3/-20" }, { UP, "grid; grid 6 3/-20" }, { UP, "grid; grid 3 3/0" }, { HOME, "grid; grid 0 0/0" }, { ENTER, "grid; grid 0 0/0" },
        { END, "grid; grid 9 3/-20" }, { DOWN, "row 0; rows 0 0/0" }, { DOWN, "row 1; rows 1 0/0" }, { UP, "row 0; rows 0 0/0" }, { UP, "grid; grid 9 3/-20" },
    };
    /* (What a layout selects is told after it: of the grid's first item, taken as the focus comes, and the nearest to it, taken at once after, the second alone.) */
    private static final String HEARD = "[list selected 0, list selected 1, list selected 3, list selected 4, list selected 8, list selected 19, list selected 14, list selected 0,"
            + " list click 0, list nothing, list selected 0, list selected 19, grid selected 1, grid selected 2, grid selected 5, grid selected 8, grid selected 9, grid selected 6,"
            + " grid selected 3, grid selected 0, grid click 0, grid selected 9]";

    private ListKeys() {}
    private static final class Rows extends BaseAdapter {
        final int count, not;
        final boolean buttons;
        Rows(int count, int not, boolean buttons) { this.count = count; this.not = not; this.buttons = buttons; }
        @Override public int getCount() { return count; }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean areAllItemsEnabled() { return not < 0; }
        @Override public boolean isEnabled(int i) { return i != not; }
        @Override public View getView(int i, View old, ViewGroup in) {
            TextView v = old != null ? (TextView) old : buttons ? new Button(in.getContext()) : new TextView(in.getContext());
            v.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 30));
            v.setTag("row " + i);
            return v;
        }
    }
    private static <T extends AbsListView> T list(LinearLayout in, String name, int height, T v, Rows rows, List<String> heard) {
        v.setTag(name);
        in.addView(v, 300, height);
        ((AdapterView<android.widget.ListAdapter>) v).setAdapter(rows);
        if (rows.buttons) return v;
        v.setOnItemClickListener((p, row, i, id) -> heard.add(name + " click " + i));
        v.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View row, int i, long id) {
                /* (Told twice of one row where the second choice came once the layout was over and before the first was told: so on a quick PC, and on Android.) */
                String what = name + " selected " + i;
                if (heard.isEmpty() || !heard.get(heard.size() - 1).equals(what)) heard.add(what);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { heard.add(name + " nothing"); }
        });
        return v;
    }

    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        try {
            Focus.touch(1, 1);
            final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
            final LinearLayout page = new LinearLayout(a);
            page.setOrientation(LinearLayout.VERTICAL);
            final List<String> heard = new ArrayList<>();
            View first = new Button(a), z = new Button(a);
            first.setTag("a");
            z.setTag("z");
            page.addView(first, 300, 40);
            ListView list = list(page, "list", 100, new ListView(a), new Rows(20, 2, false), heard);
            list.setDivider(null);
            page.addView(z, 300, 40);
            GridView grid = list(page, "grid", 70, new GridView(a), new Rows(10, -1, false), heard);
            grid.setNumColumns(3);
            ListView rows = list(page, "rows", 100, new ListView(a), new Rows(6, -1, true), heard);
            rows.setDivider(null);
            rows.setItemsCanFocus(true);
            d.setContentView(page);
            Shadows.place(d.getWindow(), 0, 0);
            d.getWindow().setLayout(340, 400);
            d.show();
            Focus.laid(NAME, d, bad, () -> {
                Focus.touch(150, 20);
                next(bad, d, page, heard, 0);
            });
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.i("DataTest", NAME + " FAILED " + e, e);
        }
    }
    private static String now(Dialog d, LinearLayout page, String about) {
        View f = d.getCurrentFocus();
        AbsListView v = page.findViewWithTag(about);
        View top = v.getChildAt(0), row = v.getSelectedView();
        /* (The row says it is selected only while the list has the focus and it has not.) */
        boolean right = row == null || row.isSelected() == v.isFocused();
        return (f == null ? "none" : f.getTag()) + "; " + about + " " + v.getSelectedItemPosition() + " " + v.getFirstVisiblePosition() + "/" + top.getTop() + (right ? "" : " its row is not told");
    }
    private static void next(StringBuilder bad, Dialog d, LinearLayout page, List<String> heard, int i) throws ReflectiveOperationException {
        if (i == KEYS.length) {
            Animations.is(bad, "heard", HEARD, heard);
            d.dismiss();
            Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
            Nested.start((android.app.Activity) page.getContext());
            return;
        }
        final int code = (Integer) KEYS[i][0];
        final String want = (String) KEYS[i][1], about = want.substring(want.indexOf(' ', want.indexOf(';')) + 1).split(" ")[0];
        if (code == TOUCH) Focus.touch(150, 20);
        else {
            Focus.send(KeyEvent.ACTION_DOWN, code, 0);
            Focus.send(KeyEvent.ACTION_UP, code, 0);
        }
        Focus.laid(NAME, d, bad, () -> {
            Animations.is(bad, i + ": " + (code == TOUCH ? "touched" : KeyEvent.keyCodeToString(code).substring(8)), want, now(d, page, about));
            next(bad, d, page, heard, i + 1);
        });
    }
}

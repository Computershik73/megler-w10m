package megler.test.data;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ListView;
import android.widget.TextView;

/** Where a list goes when it is told to (setSelection, setSelectionFromTop), and that it then shows the rows of that place. */
final class Lists {
    private Lists() {}

    /* Rows of 20 pixels that say their number. */
    private static final class Numbers extends BaseAdapter {
        int count = 40, asked;
        @Override public int getCount() { return count; }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View old, ViewGroup parent) {
            asked++;
            TextView v = old != null ? (TextView) old : new TextView(parent.getContext());
            v.setHeight(20);
            v.setText("" + i);
            return v;
        }
    }

    /* Laid out in 100 x 100, as a window would. */
    private static void layout(View list) {
        int hundred = View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY);
        list.measure(hundred, hundred);
        list.layout(0, 0, 100, 100);
    }
    /* The first row's position, its top, and what the rows say. */
    private static String shown(AbsListView list) {
        layout(list);
        StringBuilder b = new StringBuilder().append(list.getFirstVisiblePosition()).append(" at ").append(list.getChildCount() == 0 ? "-" : list.getChildAt(0).getTop()).append(':');
        for (int i = 0; i < list.getChildCount(); i++) b.append(' ').append(((TextView) list.getChildAt(i)).getText());
        return b.toString();
    }

    static String all(Context c) {
        StringBuilder bad = new StringBuilder();
        Numbers rows = new Numbers();
        ListView list = new ListView(c);
        list.setDividerHeight(0);
        list.setAdapter(rows);
        Animations.is(bad, "a list", "0 at 0: 0 1 2 3 4", shown(list));
        list.setSelection(20);
        Animations.is(bad, "told to go, not laid out yet", 0, list.getFirstVisiblePosition());
        Animations.is(bad, "moved to a row", "20 at 0: 20 21 22 23 24", shown(list));
        int asked = rows.asked;
        list.requestLayout();
        Animations.is(bad, "laid out again, the adapter is not asked", "20 at 0: 20 21 22 23 24 0", shown(list) + " " + (rows.asked - asked));
        list.setSelection(22);
        Animations.is(bad, "two rows on", "22 at 0: 22 23 24 25 26", shown(list));
        list.setSelectionFromTop(30, 50);
        Animations.is(bad, "a row in the middle, those above it over it", "27 at -10: 27 28 29 30 31 32", shown(list));
        list.setSelectionFromTop(10, -5);
        Animations.is(bad, "a row cut off", "10 at -5: 10 11 12 13 14 15", shown(list));
        list.setSelection(39);
        Animations.is(bad, "the last row", "35 at 0: 35 36 37 38 39", shown(list));
        list.setSelection(-1);
        Animations.is(bad, "no row", "35 at 0: 35 36 37 38 39", shown(list));
        list.setSelectionFromTop(0, 30);
        Animations.is(bad, "the first row is at the top", "0 at 0: 0 1 2 3 4", shown(list));
        list.setSelection(1000);
        Animations.is(bad, "past the end", "35 at 0: 35 36 37 38 39", shown(list));
        list.setSelection(20);
        rows.count = 10;
        rows.notifyDataSetChanged();
        Animations.is(bad, "fewer rows by then", "5 at 0: 5 6 7 8 9", shown(list));

        ListView end = new ListView(c);
        end.setDividerHeight(0);
        end.setStackFromBottom(true);
        rows.count = 40;
        end.setAdapter(rows);
        Animations.is(bad, "a list from its end", "35 at 0: 35 36 37 38 39", shown(end));
        end.setSelection(12);
        Animations.is(bad, "and moved", "12 at 0: 12 13 14 15 16", shown(end));

        GridView grid = new GridView(c);
        grid.setNumColumns(3);
        grid.setAdapter(rows);
        Animations.is(bad, "a grid", "0 at 0: 0 1 2 3 4 5 6 7 8 9 10 11 12 13 14", shown(grid));
        grid.setSelection(22);
        Animations.is(bad, "a grid moved", "21 at 0: 21 22 23 24 25 26 27 28 29 30 31 32 33 34 35", shown(grid));
        grid.setSelection(39);
        Animations.is(bad, "to its last row", "27 at 0: 27 28 29 30 31 32 33 34 35 36 37 38 39", shown(grid));
        return bad.toString();
    }
}

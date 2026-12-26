package megler.test.data;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.CheckedTextView;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.ExpandableListView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SimpleExpandableListAdapter;
import android.widget.TimePicker;
import java.util.ArrayList;
import java.util.Collections;

/** What a page's views keep as it is made again, and as a fragment is come back to: a check mark, how far it is scrolled, a list's row at the top and its choices, open groups, a date and a time; through a parcel, as a process that ended has it back. */
final class Kept {
    private Kept() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static final class Numbers extends ArrayAdapter<Integer> {
        Numbers(Context c, int n) { super(c, 0, new ArrayList<>()); for (int i = 0; i < n; i++) add(i); }
        @Override public View getView(int at, View old, ViewGroup in) {
            final CheckedTextView t = old != null ? (CheckedTextView) old : new CheckedTextView(getContext());
            t.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20));
            return t;
        }
    }
    private static final class Page extends LinearLayout {
        final CheckBox box;
        final CheckedTextView line;
        final ScrollView down;
        final HorizontalScrollView across;
        final ListView list;
        final ExpandableListView groups;
        final DatePicker day;
        final TimePicker time;
        final EditText field;
        final Numbers rows;
        Page(Context c, int count, boolean laid) {
            super(c);
            setOrientation(VERTICAL);
            box = new CheckBox(c);
            line = new CheckedTextView(c);
            down = new ScrollView(c);
            down.addView(tall(c, 100, 900));
            across = new HorizontalScrollView(c);
            across.addView(tall(c, 900, 40));
            list = new ListView(c);
            list.setDividerHeight(0);
            list.setChoiceMode(AbsListView.CHOICE_MODE_MULTIPLE);
            rows = new Numbers(c, count);
            list.setAdapter(rows);
            groups = new ExpandableListView(c);
            groups.setAdapter(new SimpleExpandableListAdapter(c, Collections.nCopies(3, Collections.singletonMap("a", "b")), android.R.layout.simple_expandable_list_item_1, new String[] { "a" }, new int[] { android.R.id.text1 },
                Collections.nCopies(3, Collections.nCopies(2, Collections.singletonMap("a", "c"))), android.R.layout.simple_expandable_list_item_1, new String[] { "a" }, new int[] { android.R.id.text1 }));
            /* (Those with wheels: the others' pages are there in a window alone.) */
            day = new DatePicker(new android.view.ContextThemeWrapper(c, android.R.style.Theme_Holo));
            time = new TimePicker(new android.view.ContextThemeWrapper(c, android.R.style.Theme_Holo));
            field = new EditText(c);
            final View[] all = { box, line, down, across, list, groups, day, time, field };
            for (int i = 0; i < all.length; i++) { all[i].setId(1000 + i); addView(all[i], new LayoutParams(200, i == 2 || i == 4 ? 100 : i == 5 ? 400 : 60)); }
            if (laid) lay();
        }
        private static View tall(Context c, int w, int h) { final View v = new View(c); v.setMinimumWidth(w); v.setMinimumHeight(h); return v; }
        void lay() {
            measure(MeasureSpec.makeMeasureSpec(300, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(1200, MeasureSpec.EXACTLY));
            layout(0, 0, 300, 1200);
        }
        String said() {
            lay();
            return box.isChecked() + " " + line.isChecked() + " " + down.getScrollY() + " " + across.getScrollX() + " " + list.getFirstVisiblePosition() + ":" + (list.getChildCount() > 0 ? list.getChildAt(0).getTop() : -1) + " "
                + list.getCheckedItemPositions() + " " + list.getCheckedItemCount() + " " + groups.isGroupExpanded(0) + groups.isGroupExpanded(1) + groups.isGroupExpanded(2) + " " + day.getYear() + "-" + day.getMonth() + "-" + day.getDayOfMonth() + " "
                + time.getHour() + ":" + time.getMinute() + " " + field.getText();
        }
    }
    private static SparseArray<Parcelable> through(Context c, SparseArray<Parcelable> s) {
        final Bundle b = new Bundle();
        b.putSparseParcelableArray("s", s);
        final Parcel p = Parcel.obtain();
        p.writeBundle(b);
        final byte[] bytes = p.marshall();
        p.recycle();
        final Parcel q = Parcel.obtain();
        q.unmarshall(bytes, 0, bytes.length);
        q.setDataPosition(0);
        final Bundle again = q.readBundle(c.getClassLoader());
        q.recycle();
        return again.getSparseParcelableArray("s");
    }
    static String all(Context c) {
        final StringBuilder bad = new StringBuilder();
        final Page a = new Page(c, 100, true);
        a.box.setChecked(true);
        a.line.setChecked(true);
        a.down.scrollTo(0, 333);
        a.across.scrollTo(222, 0);
        a.list.setItemChecked(3, true);
        a.list.setItemChecked(41, true);
        a.list.setSelectionFromTop(40, -7);
        a.groups.expandGroup(1);
        a.day.updateDate(2031, 4, 6);
        a.time.setHour(7);
        a.time.setMinute(8);
        a.field.setText("words");
        final String want = "true true 333 222 40:-7 {3=true, 41=true} 2 falsetruefalse 2031-4-6 7:8 words";
        is(bad, "as it was", want, a.said());
        final SparseArray<Parcelable> s = new SparseArray<>();
        a.saveHierarchyState(s);
        final SparseArray<Parcelable> kept = through(c, s);
        /* (Before it is laid out, as a page made again has it.) */
        final Page b = new Page(c, 100, false);
        b.restoreHierarchyState(kept);
        is(bad, "and in the page made again", want, b.said());

        /* A list whose rows come later. */
        final Page d = new Page(c, 0, false);
        d.restoreHierarchyState(kept);
        final SparseArray<Parcelable> still = new SparseArray<>();
        d.saveHierarchyState(still);
        for (int i = 0; i < 100; i++) d.rows.add(i);
        d.lay();
        is(bad, "a list whose rows come later", "40 -7", d.list.getFirstVisiblePosition() + " " + d.list.getChildAt(0).getTop());
        final Page e = new Page(c, 100, false);
        e.restoreHierarchyState(still);
        e.lay();
        is(bad, "and saved before they have come", "40 -7", e.list.getFirstVisiblePosition() + " " + e.list.getChildAt(0).getTop());

        /* A dialog's. */
        final Dialog x = new Dialog(c), y = new Dialog(c);
        for (Dialog one : new Dialog[] { x, y }) { final EditText t = new EditText(c); t.setId(77); one.setContentView(t); }
        x.create();
        ((EditText) x.findViewById(77)).setText("in a dialog");
        y.onRestoreInstanceState(x.onSaveInstanceState());
        is(bad, "what is written in a dialog", "in a dialog false", ((EditText) y.findViewById(77)).getText() + " " + y.isShowing());
        return bad.toString();
    }
}

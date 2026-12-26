package megler.test.data;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.database.MatrixCursor;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Checkable;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.NumberFormat;

/** Alerts in a window: a list out of a database, buttons too long for one line, a button that sends a message, the room round an app's view; and how far a progress dialog has come. */
final class Alerts {
    private static final String NAME = "alerts-asked";
    private Alerts() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static MatrixCursor rows() {
        final MatrixCursor c = new MatrixCursor(new String[] { "_id", "name", "chosen" });
        c.addRow(new Object[] { 7, "one", 0 });
        c.addRow(new Object[] { 8, "two", 1 });
        c.addRow(new Object[] { 9, "three", 1 });
        return c;
    }
    private static String text(View v) {
        if (v instanceof TextView && ((TextView) v).getText().length() > 0) return ((TextView) v).getText().toString();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { final String s = text(((ViewGroup) v).getChildAt(i)); if (!s.isEmpty()) return s; }
        return "";
    }
    private static String row(ListView l, int i) { final View v = l.getChildAt(i); return text(v) + (v instanceof Checkable && ((Checkable) v).isChecked() ? "*" : ""); }
    private static int x(View v) { final int[] at = new int[2]; v.getLocationInWindow(at); return at[0]; }
    private static int y(View v) { final int[] at = new int[2]; v.getLocationInWindow(at); return at[1]; }

    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder(), heard = new StringBuilder();
        final AlertDialog many = new AlertDialog.Builder(a).setTitle("Rows").setMultiChoiceItems(rows(), "chosen", "name", (d, at, on) -> heard.append(at).append(on).append(' ')).setPositiveButton("Yes", null).setNegativeButton("No", null).setNeutralButton("Why", null).create();
        many.show();
        Focus.laid(NAME, many, bad, () -> {
            final ListView l = many.getListView();
            is(bad, "a database's rows", "3 one two* three*", l.getCount() + " " + row(l, 0) + " " + row(l, 1) + " " + row(l, 2));
            l.performItemClick(l.getChildAt(0), 0, l.getItemIdAtPosition(0));
            is(bad, "a row taken", "0true true", heard + String.valueOf(l.isItemChecked(0)));
            final Button yes = many.getButton(DialogInterface.BUTTON_POSITIVE), no = many.getButton(DialogInterface.BUTTON_NEGATIVE), why = many.getButton(DialogInterface.BUTTON_NEUTRAL);
            is(bad, "short buttons beside each other", "true true true", (y(yes) == y(no) && y(no) == y(why)) + " " + (x(why) < x(no) && x(no) < x(yes)) + " " + (x(no) - x(why) - why.getWidth() > x(yes) - x(no) - no.getWidth()));
            many.dismiss();
            plain(a, bad, heard);
        });
    }
    private static void plain(Activity a, StringBuilder bad, StringBuilder heard) {
        heard.setLength(0);
        final AlertDialog one = new AlertDialog.Builder(a).setSingleChoiceItems(rows(), 1, "name", (d, at) -> heard.append(at).append(' '))
                .setPositiveButton("Always allow it, whatever it is", null).setNegativeButton("Do not allow it, and never ask again", null).setNeutralButton("Only while the application is in use", null).create();
        one.show();
        Focus.laid(NAME, one, bad, () -> {
            final ListView l = one.getListView();
            is(bad, "one of a database's rows", "one two* three 1", row(l, 0) + " " + row(l, 1) + " " + row(l, 2) + " " + l.getCheckedItemPosition());
            final Button yes = one.getButton(DialogInterface.BUTTON_POSITIVE), no = one.getButton(DialogInterface.BUTTON_NEGATIVE), why = one.getButton(DialogInterface.BUTTON_NEUTRAL);
            is(bad, "long buttons under each other, the first one first", "true true true", (y(yes) < y(no)) + " " + (y(no) < y(why)) + " " + (x(yes) + yes.getWidth() == x(no) + no.getWidth()));
            one.dismiss();
            asked(a, bad, heard);
        });
    }
    private static void asked(Activity a, StringBuilder bad, StringBuilder heard) {
        heard.setLength(0);
        final Handler to = new Handler(Looper.getMainLooper()) { @Override public void handleMessage(Message m) { heard.append(m.what).append(' ').append(m.arg1); } };
        final TextView own = new TextView(a);
        own.setPadding(3, 3, 3, 3);
        own.setText("own");
        final AlertDialog d = new AlertDialog.Builder(a).create();
        d.setView(own, 11, 12, 13, 14);
        d.setButton(DialogInterface.BUTTON_POSITIVE, "Send", Message.obtain(to, 5, 6, 0));
        d.show();
        Focus.laid(NAME, d, bad, () -> {
            final FrameLayout round = d.findViewById(android.R.id.custom);
            is(bad, "the room round an app's view", "3 11 12 13 14", own.getPaddingLeft() + " " + round.getPaddingLeft() + " " + round.getPaddingTop() + " " + round.getPaddingRight() + " " + round.getPaddingBottom());
            d.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            to.postDelayed(() -> {
                is(bad, "a button's message, and it is gone", "5 6 false", heard + " " + d.isShowing());
                far(a, bad);
            }, 100);
        });
    }
    private static boolean shows(View v, String text) {
        if (v instanceof TextView && v.isShown() && ((TextView) v).getText().toString().equals(text)) return true;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (shows(((ViewGroup) v).getChildAt(i), text)) return true;
        return false;
    }
    private static void far(Activity a, StringBuilder bad) {
        final ProgressDialog p = new ProgressDialog(a);
        p.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        p.setMessage("Loading");
        p.setMax(200);
        p.show();
        p.setProgress(50);          /* (Set before it is shown it is lost, as on Android.) */
        Focus.laid(NAME, p, bad, () -> {
            final View all = p.getWindow().getDecorView();
            is(bad, "how far it is", "true true true", shows(all, "Loading") + " " + shows(all, "50/200") + " " + shows(all, NumberFormat.getPercentInstance().format(0.25)));
            new Thread(() -> p.incrementProgressBy(30)).start();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                is(bad, "and further, by another thread", "80 true true", p.getProgress() + " " + shows(all, "80/200") + " " + shows(all, NumberFormat.getPercentInstance().format(0.4)));
                p.dismiss();
                final ProgressDialog wait = ProgressDialog.show(a, null, "Wait");
                Focus.laid(NAME, wait, bad, () -> {
                    is(bad, "a wait", "true true", shows(wait.getWindow().getDecorView(), "Wait") + " " + wait.isIndeterminate());
                    wait.dismiss();
                    Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                    Drops.start(a);
                });
            }, 400);
        });
    }
}

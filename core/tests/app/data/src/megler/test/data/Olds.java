package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.AdapterViewFlipper;
import android.widget.AlphabetIndexer;
import android.widget.AnalogClock;
import android.widget.BaseAdapter;
import android.widget.CursorAdapter;
import android.widget.FrameLayout;
import android.widget.Gallery;
import android.widget.SimpleCursorAdapter;
import android.widget.SimpleCursorTreeAdapter;
import android.widget.SlidingDrawer;
import android.widget.TextView;
import android.widget.ZoomButton;
import android.widget.ZoomControls;

/**
 * The widgets Android has given up and its first years' apps are made of: a drawer pulled by its handle, a row of pictures with one in the middle, buttons that zoom, a
 * clock with hands, a view that goes from one item to the next; and the lists whose rows are a database's, their sections and what is typed to look
 * for in them. Where things are to be is worked out by Android's rules, by hand; a screen of 160 dpi.
 */
final class Olds {
    private static final String NAME = "old-widgets";
    private Olds() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private interface Checks { void run() throws ReflectiveOperationException; }
    private static void later(StringBuilder bad, int ms, Checks then) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try { then.run(); } catch (ReflectiveOperationException | RuntimeException e) { Log.i("DataTest", NAME + " FAILED " + bad + e, e); }
        }, ms);
    }
    /* One finger on a view, by its own pixels: down, moved in `steps`, a frame apart, and up after `rest` ms. */
    private static void drag(StringBuilder bad, View of, float x, float y, float dx, float dy, int steps, int rest, Checks between, Checks then) throws ReflectiveOperationException {
        final int[] at = new int[2];
        of.getLocationOnScreen(at);
        final long down = SystemClock.uptimeMillis();
        touch(MotionEvent.ACTION_DOWN, down, down, at[0] + x, at[1] + y);
        move(bad, down, down, at[0] + x, at[1] + y, dx / Math.max(1, steps), dy / Math.max(1, steps), steps, rest, between, then);
    }
    /* (Its times are the finger's own, 16 ms from one move to the next, however late the machine comes to them: how fast it went is read from them.) */
    private static void move(StringBuilder bad, long down, long when, float x, float y, float dx, float dy, int left, int rest, Checks between, Checks then) throws ReflectiveOperationException {
        if (left > 0) {
            later(bad, 16, () -> {
                touch(MotionEvent.ACTION_MOVE, down, when + 16, x + dx, y + dy);
                move(bad, down, when + 16, x + dx, y + dy, dx, dy, left - 1, rest, between, then);
            });
            return;
        }
        if (between != null) between.run();
        later(bad, rest, () -> {
            touch(MotionEvent.ACTION_UP, down, when + rest, x, y);
            then.run();
        });
    }
    private static void touch(int action, long down, long when, float x, float y) throws ReflectiveOperationException {
        Class.forName("megler.ViewRoot").getMethod("dispatchTouch", MotionEvent.class).invoke(null, MotionEvent.obtain(down, when, action, x, y, 0));
    }
    private static Bitmap picture(View v) {
        final Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        v.draw(new Canvas(b));
        return b;
    }
    private static String hex(int color) { return Integer.toHexString(color); }

    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder();
        try {
            final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_NoActionBar);
            final FrameLayout page = new FrameLayout(a);
            page.setBackgroundColor(Color.WHITE);
            d.setContentView(page);
            d.show();
            later(bad, 200, () -> drawer(a, bad, d, page));
        } catch (RuntimeException e) {
            Log.i("DataTest", NAME + " FAILED " + e, e);
        }
    }
    private static void put(FrameLayout page, View v, int x, int y, int w, int h) {
        final FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h);
        p.leftMargin = x;
        p.topMargin = y;
        page.addView(v, p);
    }

    // ---- the drawer: 300 high, its handle 40, 20 from the top when open and 10 below the bottom when closed
    private static String where(SlidingDrawer s) {
        return s.getHandle().getLeft() + "," + s.getHandle().getTop() + " " + s.getContent().getTop() + "+" + s.getContent().getHeight() + " " + s.getContent().getVisibility()
            + " " + s.isOpened() + " " + s.isMoving();
    }
    private static void drawer(Activity a, StringBuilder bad, Dialog d, FrameLayout page) {
        final StringBuilder heard = new StringBuilder();
        final SlidingDrawer s = (SlidingDrawer) a.getLayoutInflater().inflate(R.layout.old_drawer, page, false);
        s.setOnDrawerOpenListener(() -> heard.append("open "));
        s.setOnDrawerCloseListener(() -> heard.append("close "));
        s.setOnDrawerScrollListener(new SlidingDrawer.OnDrawerScrollListener() {
            @Override public void onScrollStarted() { heard.append("start "); }
            @Override public void onScrollEnded() { heard.append("end "); }
        });
        put(page, s, 40, 40, 200, 300);
        later(bad, 200, () -> {
            is(bad, "a drawer closed", "70,270 60+240 8 false false", where(s));
            drag(bad, s, 100, 280, 0, 0, 0, 30, null, () -> later(bad, 700, () -> {
                is(bad, "a tap of its handle opens it", "70,20 60+240 0 true false", where(s));
                is(bad, "heard as it opened", "start end open ", heard);
                is(bad, "open, its content is drawn", hex(Color.GREEN), hex(picture(s).getPixel(10, 100)));
                heard.setLength(0);
                drag(bad, s, 100, 40, 0, 150, 15, 40, () -> {
                    final Bitmap b = picture(s);
                    is(bad, "pulled down, its content goes with it, hidden", "70,170 8 true", s.getHandle().getLeft() + "," + s.getHandle().getTop() + " " + s.getContent().getVisibility() + " " + s.isMoving());
                    is(bad, "drawn below the handle alone", "ffffffff ff0000ff ff00ff00", hex(b.getPixel(10, 160)) + " " + hex(b.getPixel(100, 180)) + " " + hex(b.getPixel(10, 220)));
                }, () -> later(bad, 700, () -> {
                    is(bad, "let go of, it closes", "70,270 60+240 8 false false", where(s));
                    is(bad, "heard as it closed", "start end close ", heard);
                    heard.setLength(0);
                    s.lock();
                    drag(bad, s, 100, 280, 0, 0, 0, 30, null, () -> later(bad, 300, () -> {
                        is(bad, "locked, it stays", "false ", s.isOpened() + " " + heard);
                        s.unlock();
                        s.toggle();
                        is(bad, "toggled at once", "true 20 open ", s.isOpened() + " " + s.getHandle().getTop() + " " + heard);
                        s.animateClose();
                        is(bad, "on its way", "true true", s.isOpened() + " " + s.isMoving());
                        later(bad, 700, () -> {
                            is(bad, "closed by itself", "false false", s.isOpened() + " " + s.isMoving());
                            page.removeView(s);
                            gallery(a, bad, d, page);
                        });
                    }));
                }));
            }));
        });
    }

    // ---- the row: 300 wide, items of 80 with 10 between them, the selected one from 110 on
    private static String row(Gallery g) {
        final StringBuilder s = new StringBuilder().append(g.getSelectedItemPosition()).append(':');
        for (int i = 0; i < g.getChildCount(); i++) s.append(' ').append(g.getFirstVisiblePosition() + i).append('@').append(g.getChildAt(i).getLeft());
        return s.toString();
    }
    private static void gallery(Activity a, StringBuilder bad, Dialog d, FrameLayout page) {
        final StringBuilder heard = new StringBuilder();
        final int[] made = { 0 };
        final Gallery g = new Gallery(a);
        g.setSpacing(10);
        g.setGravity(Gravity.CENTER_VERTICAL);
        g.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return 12; }
            @Override public Object getItem(int i) { return i; }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup in) {
                made[0]++;
                final View v = new View(a);
                v.setBackgroundColor(Color.BLUE);
                v.setLayoutParams(new Gallery.LayoutParams(80, 50));
                return v;
            }
        });
        g.setOnItemClickListener((l, v, at, id) -> heard.append("click").append(at).append(' '));
        g.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> l, View row, int at, long id) { heard.append(at).append(' '); }
            @Override public void onNothingSelected(AdapterView<?> l) { heard.append("none "); }
        });
        put(page, g, 40, 40, 300, 100);
        later(bad, 200, () -> {
            is(bad, "a gallery", "0: 0@110 1@200 2@290", row(g));
            is(bad, "its first item told, each made once", "0 3 25", heard + "" + made[0] + " " + g.getChildAt(0).getTop());
            final Bitmap b = picture(g);
            /* (Android's own style of a gallery: 0.85 of the others.) */
            is(bad, "the others drawn weaker, as its style says", "ff0000ff 2626", hex(b.getPixel(150, 50)) + " " + hex(b.getPixel(240, 50)).substring(2, 6));
            g.setUnselectedAlpha(0.5f);
            final Bitmap half = picture(g);
            is(bad, "and half, as the app says", "ff0000ff true", hex(half.getPixel(150, 50)) + " " + (Math.abs(Color.red(half.getPixel(240, 50)) - 127) <= 1));
            heard.setLength(0);
            g.setSelection(4);
            later(bad, 200, () -> {
                is(bad, "another selected", "4: 2@-70 3@20 4@110 5@200 6@290", row(g));
                is(bad, "told", "4 ", heard);
                heard.setLength(0);
                drag(bad, g, 240, 50, 0, 0, 0, 20, null, () -> later(bad, 900, () -> {
                    is(bad, "a tap brings its item to the middle", "5: 3@-70 4@20 5@110 6@200 7@290", row(g));
                    is(bad, "a click and a choice", "click5 5 ", heard);
                    heard.setLength(0);
                    drag(bad, g, 200, 50, -100, 0, 20, 400, null, () -> later(bad, 900, () -> {
                        is(bad, "dragged by one and let go of", "6: 4@-70 5@20 6@110 7@200 8@290", row(g));
                        is(bad, "told of the drag", "6 ", heard);
                        heard.setLength(0);
                        drag(bad, g, 250, 50, -200, 0, 4, 0, null, () -> later(bad, 2500, () -> {
                            is(bad, "thrown, it comes to rest at the end", "11: 9@-70 10@20 11@110", row(g));
                            g.requestFocus();
                            is(bad, "the keys, which go by their press", "true false", g.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)) + " "
                                + g.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT)));
                            later(bad, 900, () -> {
                                is(bad, "one back", "10: 8@-70 9@20 10@110 11@200", row(g));
                                page.removeView(g);
                                buttons(a, bad, d, page);
                            });
                        }));
                    }));
                }));
            });
        });
    }

    // ---- the zoom's buttons, the clock, the flipper
    private static void buttons(Activity a, StringBuilder bad, Dialog d, FrameLayout page) {
        final int[] zoomed = { 0, 0 };
        final ZoomControls z = new ZoomControls(a);
        z.setOnZoomInClickListener(v -> zoomed[0]++);
        z.setOnZoomOutClickListener(v -> zoomed[1]++);
        z.setZoomSpeed(50);
        z.setIsZoomOutEnabled(false);
        put(page, z, 40, 40, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        final AnalogClock c = new AnalogClock(a);
        put(page, c, 40, 200, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        final AdapterViewFlipper f = new AdapterViewFlipper(a, null);        /* (One made of a context alone stops at its last, on Android too.) */
        f.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return 3; }
            @Override public Object getItem(int i) { return i; }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup in) {
                final TextView t = new TextView(a);
                t.setText("item " + i);
                return t;
            }
        });
        f.setFlipInterval(300);
        put(page, f, 40, 560, 200, 40);
        later(bad, 300, () -> {
            final android.widget.LinearLayout both = z;
            is(bad, "two buttons", "2 true false", both.getChildCount() + " " + both.getChildAt(1).isEnabled() + " " + both.getChildAt(0).isEnabled());
            final ZoomButton in = (ZoomButton) both.getChildAt(1);
            drag(bad, in, in.getWidth() / 2, in.getHeight() / 2, 0, 0, 0, 900, null, () -> {
                final int held = zoomed[0];
                is(bad, "held, it zooms on", true, held >= 4);
                later(bad, 300, () -> {
                    is(bad, "let go of, it stops", true, zoomed[0] <= held + 1 && zoomed[1] == 0);
                    z.hide();
                    is(bad, "hidden, and shown", View.GONE, z.getVisibility());
                    z.show();
                    is(bad, "a clock as large as its dial", "true true", (c.getWidth() == c.getHeight()) + " " + (c.getWidth() > 50));
                    is(bad, "a flipper's first", "0 item 0 1", f.getDisplayedChild() + " " + ((TextView) ((ViewGroup) f.getCurrentView()).getChildAt(0)).getText() + " " + f.getChildCount());
                    f.showNext();
                    later(bad, 500, () -> {
                        is(bad, "its next, the first to go with the one after", "1 item 1 2", f.getDisplayedChild() + " " + ((TextView) ((ViewGroup) f.getCurrentView()).getChildAt(0)).getText() + " " + f.getChildCount());
                        f.startFlipping();
                        later(bad, 850, () -> {
                            f.stopFlipping();
                            is(bad, "flipped twice by itself, round to the first", "0", "" + f.getDisplayedChild());
                            rows(a, bad, d);
                        });
                    });
                });
            });
        });
    }

    // ---- the lists by cursors
    private static Cursor names(String like, String... all) {
        final MatrixCursor c = new MatrixCursor(new String[] { "_id", "name" });
        for (int i = 0; i < all.length; i++) if (all[i].startsWith(like)) c.addRow(new Object[] { 100 + i, all[i] });
        return c;
    }
    private static void rows(Activity a, StringBuilder bad, Dialog d) {
        final String[] all = { "Abba", "Air", "Blur", "Moby", "Muse", "Zaz" };
        final AlphabetIndexer x = new AlphabetIndexer(names("", all), 1, " ABCDEFGHIJKLMNOPQRSTUVWXYZ");
        is(bad, "where the letters begin", "0 0 2 3 3 5 5", x.getPositionForSection(0) + " " + x.getPositionForSection(1) + " " + x.getPositionForSection(2) + " " + x.getPositionForSection(3) + " "
            + x.getPositionForSection(13) + " " + x.getPositionForSection(14) + " " + x.getPositionForSection(26));
        is(bad, "whose letters the rows are", "1 1 2 13 13 26", x.getSectionForPosition(0) + " " + x.getSectionForPosition(1) + " " + x.getSectionForPosition(2) + " " + x.getSectionForPosition(3) + " "
            + x.getSectionForPosition(4) + " " + x.getSectionForPosition(5));
        final SimpleCursorTreeAdapter tree = new SimpleCursorTreeAdapter(a, names("", "one", "two"), R.layout.old_row, new String[] { "name" }, new int[] { android.R.id.text1 }, R.layout.old_row,
                new String[] { "name" }, new int[] { android.R.id.text1 }) {
            @Override protected Cursor getChildrenCursor(Cursor group) { return group.getString(1).equals("one") ? names("", "x", "y", "z") : names("", "w"); }
        };
        final FrameLayout in = new FrameLayout(a);
        is(bad, "groups and their children", "2 3 1 101 102", tree.getGroupCount() + " " + tree.getChildrenCount(0) + " " + tree.getChildrenCount(1) + " " + tree.getGroupId(1) + " " + tree.getChildId(0, 2));
        is(bad, "their rows", "two y w", ((TextView) tree.getGroupView(1, false, null, in)).getText() + " " + ((TextView) tree.getChildView(0, 1, false, null, in)).getText() + " "
            + ((TextView) tree.getChildView(1, 0, true, null, in)).getText());
        final SimpleCursorAdapter list = new SimpleCursorAdapter(a, R.layout.old_row, names("", all), new String[] { "name" }, new int[] { android.R.id.text1 }, CursorAdapter.FLAG_REGISTER_CONTENT_OBSERVER);
        final Thread[] asked = { null };
        list.setFilterQueryProvider(typed -> {
            asked[0] = Thread.currentThread();
            return names(typed.toString(), all);
        });
        list.setStringConversionColumn(1);
        list.getFilter().filter("M", count -> {
            try {
                is(bad, "what is typed asks the rows again, off the main thread", "2 2 Moby true", count + " " + list.getCount() + " " + list.convertToString((Cursor) list.getItem(0)) + " "
                    + (asked[0] != null && asked[0] != Looper.getMainLooper().getThread()));
                d.dismiss();
                Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                Comings.start(a);
            } catch (RuntimeException e) {
                Log.i("DataTest", NAME + " FAILED " + bad + e, e);
            }
        });
    }
}

package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.view.animation.GridLayoutAnimationController;
import android.view.animation.LayoutAnimationController;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ListView;
import java.util.TreeSet;

/** The animation of a group's children, each in its turn, by Android's LayoutAnimationController; and (start) it run in a window, and a list that travels to a row far off. */
final class Turns {
    private static final String NAME = "turns-taken";
    private Turns() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static Animation fade(int time) { Animation a = new AlphaAnimation(0, 1); a.setDuration(time); return a; }
    private static void draw(View v) { v.draw(new Canvas(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888))); }
    private static void lay(View v) {
        v.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, 100, 100);
    }
    private static String turns(ViewGroup g) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < g.getChildCount(); i++) { Animation a = g.getChildAt(i).getAnimation(); b.append(a == null ? "none" : String.valueOf(a.getStartOffset())).append(' '); }
        return b.toString().trim();
    }
    private static FrameLayout four(Context c) {
        final FrameLayout g = new FrameLayout(c);
        for (int i = 0; i < 4; i++) g.addView(new View(c));
        lay(g);
        return g;
    }
    static String all(Context c) {
        final StringBuilder bad = new StringBuilder();
        FrameLayout g = four(c);
        final LayoutAnimationController a = new LayoutAnimationController(fade(100));
        g.setLayoutAnimation(a);
        is(bad, "before it is drawn", "none none none none", turns(g));
        draw(g);
        is(bad, "each half of its time after the last", "0 50 100 150", turns(g));
        is(bad, "a copy each", "true", String.valueOf(g.getChildAt(0).getAnimation() != g.getChildAt(1).getAnimation() && g.getChildAt(0).getAnimation() != a.getAnimation()));
        for (int i = 0; i < 4; i++) g.getChildAt(i).clearAnimation();
        draw(g);
        is(bad, "once", "none none none none", turns(g));
        g.scheduleLayoutAnimation();
        a.setOrder(LayoutAnimationController.ORDER_REVERSE);
        g.getChildAt(1).setVisibility(View.INVISIBLE);
        draw(g);
        is(bad, "again, from the last, those that are seen", "150 none 50 0", turns(g));
        a.setOrder(LayoutAnimationController.ORDER_NORMAL);
        a.setInterpolator(new AccelerateInterpolator());
        g.getChildAt(1).setVisibility(View.VISIBLE);
        g.startLayoutAnimation();
        draw(g);
        is(bad, "by its interpolator", "0 12 50 112", turns(g));

        final GridView grid = new GridView(c);
        grid.setNumColumns(2);
        grid.setAdapter(new ArrayAdapter<String>(c, 0, new String[4]) {
            @Override public View getView(int at, View old, ViewGroup p) { View v = new View(c); v.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20)); return v; }
        });
        final GridLayoutAnimationController by = new GridLayoutAnimationController(fade(100), 0.5f, 1);
        grid.setLayoutAnimation(by);
        lay(grid);
        draw(grid);
        is(bad, "a grid's, by column and row", "0 50 100 150", turns(grid));
        by.setDirection(GridLayoutAnimationController.DIRECTION_RIGHT_TO_LEFT | GridLayoutAnimationController.DIRECTION_BOTTOM_TO_TOP);
        grid.scheduleLayoutAnimation();
        draw(grid);
        is(bad, "from the corner across", "150 100 50 0", turns(grid));
        by.setDirection(0);
        by.setDirectionPriority(GridLayoutAnimationController.PRIORITY_COLUMN);
        grid.scheduleLayoutAnimation();
        draw(grid);
        is(bad, "a column at a time", "0 200 100 300", turns(grid));

        final LayoutAnimationController x = AnimationUtils.loadLayoutAnimation(c, R.anim.by_turns);
        is(bad, "one from XML", "0.25 1 true true", x.getDelay() + " " + x.getOrder() + " " + (x.getAnimation() != null) + " " + (x.getInterpolator() instanceof AccelerateInterpolator));
        final GridLayoutAnimationController y = (GridLayoutAnimationController) AnimationUtils.loadLayoutAnimation(c, R.anim.by_places);
        is(bad, "a grid's", "0.25 0.75 2 3 true", y.getColumnDelay() + " " + y.getRowDelay() + " " + y.getDirectionPriority() + " " + y.getDirection() + " " + (y.getAnimation() != null));
        g = (FrameLayout) LayoutInflater.from(c).inflate(R.layout.turns, null);
        is(bad, "a layout's own", "true", String.valueOf(g.getLayoutAnimation() != null && g.getLayoutAnimation().getOrder() == LayoutAnimationController.ORDER_REVERSE));
        return bad.toString();
    }

    static void start(Activity a) {
        final StringBuilder bad = new StringBuilder(), heard = new StringBuilder();
        final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        final FrameLayout g = new FrameLayout(a);
        for (int i = 0; i < 3; i++) g.addView(new View(a));
        g.setLayoutAnimation(new LayoutAnimationController(fade(200)));
        final long[] at = new long[2];
        g.setLayoutAnimationListener(new Animation.AnimationListener() {
            @Override public void onAnimationStart(Animation x) { heard.append("start "); at[0] = SystemClock.uptimeMillis(); }
            @Override public void onAnimationEnd(Animation x) { heard.append("end "); at[1] = SystemClock.uptimeMillis(); }
            @Override public void onAnimationRepeat(Animation x) {}
        });
        final ListView list = new ListView(a);
        list.setDividerHeight(0);
        list.setAdapter(new ArrayAdapter<String>(a, 0, new String[200]) {
            @Override public View getView(int p, View old, ViewGroup in) {
                View v = old != null ? old : new View(a);
                v.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20));
                return v;
            }
        });
        page.addView(g, new LinearLayout.LayoutParams(100, 50));
        page.addView(list, new LinearLayout.LayoutParams(100, 100));
        d.setContentView(page);
        d.show();
        Focus.laid(NAME, d, bad, () -> {
            final TreeSet<Integer> been = new TreeSet<>();
            list.setOnScrollListener(new AbsListView.OnScrollListener() {
                @Override public void onScrollStateChanged(AbsListView v, int s) {}
                @Override public void onScroll(AbsListView v, int first, int count, int all) { been.add(first); }
            });
            list.smoothScrollToPosition(12);
            still(list, () -> {
                /* (A row just gone above may still be there, its bottom at the list's top, as on Android.) */
                /* (And a little of the next one, a fading edge's length.) */
                is(bad, "a row two screens on: seen whole, at the bottom", "88", String.valueOf(list.getChildAt(12 - list.getFirstVisiblePosition()).getBottom()));
                final Integer between = been.higher(0);
                is(bad, "by way of others", "true", between != null && between < 7 ? "true" : String.valueOf(been));
                been.clear();
                list.smoothScrollToPositionFromTop(150, 10);
                still(list, () -> {
                    is(bad, "one far off, its top so far down", "149 -10 10", list.getFirstVisiblePosition() + " " + list.getChildAt(0).getTop() + " " + list.getChildAt(150 - list.getFirstVisiblePosition()).getTop());
                    is(bad, "not by way of all", "true", String.valueOf(been.size() > 3 && been.size() < 60));
                    list.smoothScrollToPosition(170, 152);
                    still(list, () -> {
                        is(bad, "no further than another stays in sight", "12", String.valueOf(list.getChildAt(152 - list.getFirstVisiblePosition()).getTop()));
                        is(bad, "the children's turns heard", "start end ", heard);
                        is(bad, "to the end of the last", "true", String.valueOf(at[1] - at[0] >= 390));
                        d.dismiss();
                        Log.i("DataTest", NAME + " " + (bad.length() == 0 ? "ok" : "FAILED " + bad));
                        Bars.start(a);
                    });
                });
            });
        });
    }

    /* Once the list has stood still for a second, and 30 at the most: how long a smooth scroll takes is the machine's to say. (After fixed times, on a PC that was busy, the row
       asked about was not there yet, and the whole app ended.) */
    private static void still(final ListView list, final Runnable then) {
        final Handler h = new Handler(Looper.getMainLooper());
        final int[] was = { -1, 0, 0, 0 };
        h.postDelayed(new Runnable() {
            @Override public void run() {
                final int first = list.getFirstVisiblePosition(), top = list.getChildCount() > 0 ? list.getChildAt(0).getTop() : 0;
                was[2] = first == was[0] && top == was[1] ? was[2] + 1 : 0;
                was[0] = first;
                was[1] = top;
                if (was[2] >= 10 || ++was[3] >= 300) then.run();
                else h.postDelayed(this, 100);
            }
        }, 1000);
    }
}

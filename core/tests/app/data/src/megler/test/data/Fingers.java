package megler.test.data;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.List;

/** How fast a finger is, and the event it makes on its way down the tree of views and back. */
final class Fingers {
    private Fingers() {}

    /** Where a finger is after so many ms. */
    private interface Way { float at(long ms); }
    /** The speed Android gives for a finger that goes a way for so long and is let go then, or a while after its last move, in pixels a second. */
    private static int speed(Way way, long ms, long rests) {
        final VelocityTracker v = VelocityTracker.obtain();
        for (long t = 0; t <= ms; t += 10) v.addMovement(MotionEvent.obtain(1000, 1000 + t, t == 0 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_MOVE, way.at(t), -way.at(t), 0));
        v.addMovement(MotionEvent.obtain(1000, 1000 + ms + rests, MotionEvent.ACTION_UP, way.at(ms), -way.at(ms), 0));
        v.computeCurrentVelocity(1000);
        final float x = v.getXVelocity(), y = v.getYVelocity();
        v.recycle();
        return x == -y ? Math.round(x) : -1;
    }
    static String speeds() {
        final StringBuilder said = new StringBuilder();
        // Even; faster and faster (to 600 px/s after 200 ms); slower and slower; a rest before it is let go, short and long; hardly any news.
        said.append(speed(t -> t * 0.5f, 200, 5)).append(' ').append(speed(t -> 1.5f * t * t / 1000f, 200, 5)).append(' ').append(speed(t -> 0.8f * t - 1.5f * t * t / 1000f, 200, 5))
            .append(' ').append(speed(t -> t * 0.5f, 200, 40)).append(' ').append(speed(t -> t * 0.5f, 200, 41)).append(' ').append(speed(t -> t * 0.5f, 10, 5)).append(' ').append(speed(t -> t * 0.5f, 0, 5));
        // By the event's own coordinates, moved by who moves the view under the finger; at the most what is asked for; the places of a batch.
        final VelocityTracker v = VelocityTracker.obtain();
        final MotionEvent batch = MotionEvent.obtain(1000, 1010, MotionEvent.ACTION_MOVE, 5, 0, 0);
        v.addMovement(MotionEvent.obtain(1000, 1000, MotionEvent.ACTION_DOWN, 0, 0, 0));
        for (int t = 20; t <= 60; t += 10) batch.addBatch(1000 + t, t * 0.5f, 0, 1, 1, 0);
        batch.offsetLocation(100, 0);
        batch.offsetLocation(-100, 0);
        v.addMovement(batch);
        v.computeCurrentVelocity(1000);
        said.append("; ").append(Math.round(v.getXVelocity())).append(' ').append(batch.getHistorySize());
        v.computeCurrentVelocity(1000, 300);
        said.append(' ').append(Math.round(v.getXVelocity()));
        v.clear();
        v.addMovement(MotionEvent.obtain(1000, 1000, MotionEvent.ACTION_DOWN, 0, 0, 0));
        for (int t = 10; t <= 60; t += 10) {
            final MotionEvent e = MotionEvent.obtain(1000, 1000 + t, MotionEvent.ACTION_MOVE, 7, 0, 0);
            e.offsetLocation(t - 7, 0);
            v.addMovement(e);
        }
        v.computeCurrentVelocity(1);
        said.append(' ').append(Math.round(v.getXVelocity() * 1000));
        v.recycle();
        return said.toString();
    }

    /** A view that notes the event it was given, and where that was in it. */
    private static final class Notes extends View {
        final List<MotionEvent> events = new ArrayList<>();
        final StringBuilder said = new StringBuilder();
        Notes(Activity a) { super(a); }
        @Override public boolean onTouchEvent(MotionEvent e) {
            events.add(e);
            said.append(said.length() > 0 ? ", " : "").append(e.getActionMasked()).append(':').append(e.getX()).append('/').append(e.getY()).append(' ').append(e.getRawX());
            if (e.getHistorySize() > 0) said.append(" after ").append(e.getHistoricalX(0));
            return true;
        }
    }
    static String down(Activity a) {
        final StringBuilder said = new StringBuilder();
        final FrameLayout top = new FrameLayout(a), mid = new FrameLayout(a);
        final Notes v = new Notes(a), turned = new Notes(a);
        final FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(50, 50);
        p.leftMargin = 10;
        p.topMargin = 20;
        mid.addView(v, p);
        final FrameLayout.LayoutParams q = new FrameLayout.LayoutParams(40, 40);
        q.leftMargin = 100;
        mid.addView(turned, q);
        turned.setRotation(180);
        final FrameLayout.LayoutParams m = new FrameLayout.LayoutParams(200, 200);
        m.leftMargin = 5;
        top.addView(mid, m);
        final int s = View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY);
        top.measure(s, s);
        top.layout(0, 0, 300, 300);
        // The event itself reaches the view, two groups down, in the view's coordinates, and is what it was afterwards.
        final float x = 240.1f / 7, y = 100.3f / 3;
        final MotionEvent e = MotionEvent.obtain(1000, 1000, MotionEvent.ACTION_DOWN, x, y, 0), move = MotionEvent.obtain(1000, 1010, MotionEvent.ACTION_MOVE, 40, 41, 0);
        top.dispatchTouchEvent(e);
        move.addBatch(1020, 42, 43, 1, 1, 0);
        top.dispatchTouchEvent(move);
        said.append(v.events.size() == 2 && v.events.get(0) == e && v.events.get(1) == move).append(' ').append(e.getX() == x && e.getY() == y).append(' ').append(move.getX()).append(move.getHistoricalX(0));
        said.append("; ").append(v.said.toString().replaceAll("\\.[0-9]*", ""));
        // Taken away from it: it is told so by the event, which is a move again for who took it.
        v.said.setLength(0);
        final FrameLayout takes = new FrameLayout(a) { @Override public boolean onInterceptTouchEvent(MotionEvent t) { return t.getActionMasked() == MotionEvent.ACTION_MOVE; } @Override public boolean onTouchEvent(MotionEvent t) { v.said.append(" | ").append(t.getActionMasked()); return true; } };
        mid.removeView(v);      // (touched as it goes: a cancel at 0,0, as ViewGroup.removeViewInternal sends on Android)
        takes.addView(v, new FrameLayout.LayoutParams(50, 50));
        takes.measure(s, s);
        takes.layout(0, 0, 300, 300);
        takes.dispatchTouchEvent(MotionEvent.obtain(1000, 1000, MotionEvent.ACTION_DOWN, 5, 5, 0));
        final MotionEvent taken = MotionEvent.obtain(1000, 1010, MotionEvent.ACTION_MOVE, 6, 6, 0);
        takes.dispatchTouchEvent(taken);
        said.append("; ").append(v.said).append(' ').append(taken.getActionMasked());
        // One that is turned has a copy, in its own coordinates.
        final MotionEvent to = MotionEvent.obtain(1000, 1000, MotionEvent.ACTION_DOWN, 5 + 100 + 1, 2, 0);
        top.dispatchTouchEvent(to);
        said.append("; ").append(turned.events.size()).append(turned.events.get(0) != to).append(' ').append(Math.round(turned.events.get(0).getX())).append(' ').append(Math.round(turned.events.get(0).getY())).append(' ').append(to.getX());
        return said.toString();
    }
}

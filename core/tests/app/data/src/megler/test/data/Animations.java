package megler.test.data;

import android.animation.Animator;
import android.animation.AnimatorInflater;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ArgbEvaluator;
import android.animation.BidirectionalTypeConverter;
import android.animation.FloatArrayEvaluator;
import android.animation.IntArrayEvaluator;
import android.animation.IntEvaluator;
import android.animation.Keyframe;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.TimeAnimator;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Property;
import android.view.Choreographer;
import android.view.animation.AnimationUtils;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * What animators do, by frames given by hand at times of our own (all, on a thread whose looper never runs: the frames of its
 * animators are called here), so that every value is known; and by the main thread's real frames (start).
 */
final class Animations {
    private Animations() {}

    private static Choreographer.FrameCallback frames;
    private static Method lock;

    static String all(final Context c) throws Exception {
        final StringBuilder bad = new StringBuilder();
        Thread t = new Thread(() -> {
            try {
                Looper.prepare();
                Class<?> handler = Class.forName("android.animation.AnimationHandler");
                Method get = handler.getDeclaredMethod("get");
                get.setAccessible(true);
                frames = (Choreographer.FrameCallback) get.invoke(null);
                lock = AnimationUtils.class.getMethod("lockAnimationClock", long.class);
                values(bad);
                longFrame(bad);
                keyframes(bad);
                properties(bad);
                sets(bad);
                setsMoved(bad);
                setsOdd(bad);
                times(bad);
                xml(bad, c);
                curves(bad, c);
                Vectors.moved(bad, c);
                States.played(bad, c);
                States.raised(bad, c);
                small(bad);         /* the last: it lets the animations' clock go, which does not come back to our times */
            } catch (Throwable e) {
                bad.append(e);
                for (StackTraceElement s : e.getStackTrace()) bad.append(" < ").append(s);
            }
        }, "animations");
        t.start();
        t.join(60000);
        if (t.isAlive()) bad.append("not done in a minute; ").append(Arrays.toString(t.getStackTrace()));
        return bad.toString();
    }

    static void is(StringBuilder bad, String what, Object want, Object got) {
        if (!String.valueOf(want).equals(String.valueOf(got))) bad.append(what).append(": ").append(got).append(", not ").append(want).append("; ");
    }
    private static void near(StringBuilder bad, String what, double want, Object got) {
        if (!(got instanceof Number) || !(Math.abs(want - ((Number) got).doubleValue()) < 0.01)) bad.append(what).append(": ").append(got).append(", not ").append(want).append("; ");
    }
    /* Our times count from here: the system's have long been going when an app starts. */
    private static final long BEGAN = 100000;
    static void clock(long ms) { try { lock.invoke(null, BEGAN + ms); } catch (Exception e) { throw new IllegalStateException(e); } }
    static void frame(long ms) { clock(ms); frames.doFrame((BEGAN + ms) * 1000000L); }

    /* What a listener hears: + a start, - an end, x a cancelling, r a new round; < where it is told that it plays backwards. */
    private static final class Told implements Animator.AnimatorListener {
        private final StringBuilder heard;
        private final String name;
        Told(StringBuilder h, String n) { heard = h; name = n; }
        private void say(String what) { heard.append(name).append(what).append(' '); }
        @Override public void onAnimationStart(Animator a, boolean back) { say(back ? "+<" : "+"); }
        @Override public void onAnimationEnd(Animator a, boolean back) { say(back ? "-<" : "-"); }
        @Override public void onAnimationStart(Animator a) { say("+"); }
        @Override public void onAnimationEnd(Animator a) { say("-"); }
        @Override public void onAnimationCancel(Animator a) { say("x"); }
        @Override public void onAnimationRepeat(Animator a) { say("r"); }
    }
    /* From 0 to 100, evenly, in so many ms. */
    private static ValueAnimator hundred(long ms, StringBuilder heard, String name) {
        ValueAnimator a = ValueAnimator.ofFloat(0, 100);
        a.setInterpolator(null);
        a.setDuration(ms);
        a.addListener(new Told(heard, name));
        return a;
    }

    private static void values(StringBuilder bad) {
        StringBuilder heard = new StringBuilder();
        ValueAnimator a = hundred(300, heard, "a");
        clock(1000);
        a.start();
        is(bad, "started", "a+  true true 0.0", heard + " " + a.isStarted() + " " + a.isRunning() + " " + a.getAnimatedValue());
        a.start();
        is(bad, "started twice", "a+ ", heard);
        frame(1500);
        near(bad, "the first frame, half a second later", 0, a.getAnimatedValue());
        frame(1650);
        near(bad, "half of it", 50, a.getAnimatedValue());
        is(bad, "its play time", 150, a.getCurrentPlayTime());
        frame(1800);
        near(bad, "its end", 100, a.getAnimatedValue());
        is(bad, "ended", "a+ a-  false false", heard + " " + a.isStarted() + " " + a.isRunning());

        heard.setLength(0);
        a = hundred(200, heard, "a");
        a.setStartDelay(100);
        clock(0);
        a.start();
        frame(0);
        frame(50);
        is(bad, "in its start delay", " true false", heard + " " + a.isStarted() + " " + a.isRunning());
        frame(100);
        is(bad, "after it", "a+  0.0", heard + " " + a.getAnimatedValue());
        frame(200);
        near(bad, "after it, half", 50, a.getAnimatedValue());
        a.cancel();
        is(bad, "cancelled", "a+ ax a-  50.0", heard + " " + a.getAnimatedValue());
        a.cancel();
        heard.setLength(0);
        a.start();
        a.cancel();
        is(bad, "cancelled in its start delay", "a+ ax a- ", heard);

        heard.setLength(0);
        a = hundred(100, heard, "a");
        a.setRepeatCount(1);
        a.setRepeatMode(ValueAnimator.REVERSE);
        clock(0);
        a.start();
        StringBuilder seen = new StringBuilder();
        for (int t = 0; t <= 200; t += 50) { frame(t); seen.append(a.getAnimatedValue()).append(' '); }
        is(bad, "there and back", "0.0 50.0 100.0 50.0 0.0  a+ ar a- ", seen + " " + heard);

        heard.setLength(0);
        a = hundred(200, heard, "a");
        a.setCurrentFraction(0.5f);
        is(bad, "moved to its middle", " 50.0", heard + " " + a.getAnimatedValue());
        clock(0);
        a.start();
        frame(700);
        near(bad, "started from its middle", 50, a.getAnimatedValue());
        frame(750);
        near(bad, "going on from its middle", 75, a.getAnimatedValue());
        a.reverse();
        frame(750);
        near(bad, "turned round", 75, a.getAnimatedValue());
        frame(850);
        near(bad, "on its way back", 25, a.getAnimatedValue());
        frame(900);
        is(bad, "back", "a+ a-<  0.0", heard + " " + a.getAnimatedValue());

        heard.setLength(0);
        a.reverse();
        near(bad, "backwards from its end", 100, a.getAnimatedValue());
        frame(1000);
        frame(1100);
        near(bad, "backwards, half", 50, a.getAnimatedValue());
        frame(1200);
        is(bad, "backwards to its beginning", "a+< a-<  0.0", heard + " " + a.getAnimatedValue());

        heard.setLength(0);
        a.start();
        frame(2000);
        frame(2050);
        a.pause();
        frame(2060);
        frame(2500);
        near(bad, "paused", 25, a.getAnimatedValue());
        clock(3000);
        a.resume();
        frame(3000);
        near(bad, "resumed", 30, a.getAnimatedValue());
        a.end();
        is(bad, "ended before its time", "a+ a-  100.0", heard + " " + a.getAnimatedValue());
        heard.setLength(0);
        a.end();
        is(bad, "ended without a start", "a+ a-  100.0", heard + " " + a.getAnimatedValue());

        // One begun anew by its end listener goes on, and an update listener hears each value once.
        final ValueAnimator loop = hundred(100, heard, "l");
        final int[] rounds = new int[1], updates = new int[1];
        loop.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator x) { if (++rounds[0] < 3) x.start(); } });
        clock(0);
        loop.start();
        loop.addUpdateListener(x -> updates[0]++);
        for (int t = 0; t <= 400; t += 50) frame(t);
        is(bad, "begun anew at its end", "3 false 11", rounds[0] + " " + loop.isStarted() + " " + updates[0]);

        ValueAnimator copy = a.clone();
        heard.setLength(0);
        clock(0);
        copy.start();
        frame(0);
        frame(50);
        near(bad, "a copy", 25, copy.getAnimatedValue());
        is(bad, "what it is a copy of", "100.0 false a+ ", a.getAnimatedValue() + " " + a.isStarted() + " " + heard);
        copy.cancel();
    }

    /* What began in a long frame goes on from that frame's end: the time as the frame is done (its commit callbacks) is by the choreographer. */
    private static void longFrame(StringBuilder bad) throws Exception {
        StringBuilder heard = new StringBuilder();
        ValueAnimator a = hundred(300, heard, "a");
        AnimatorSet s = new AnimatorSet();
        ValueAnimator b = hundred(300, heard, "b");
        s.play(b);
        clock(0);
        a.start();
        s.start();
        frame(0);
        Field last = Choreographer.class.getDeclaredField("mLastFrameTimeNanos");
        last.setAccessible(true);
        last.setLong(Choreographer.getInstance(), (BEGAN + 700) * 1000000L);
        ((Runnable) frames).run();
        frame(730);
        near(bad, "after a first frame of 0.7 s", 10, a.getAnimatedValue());
        near(bad, "after a first frame of 0.7 s, in a set", 10, b.getAnimatedValue());
        ((Runnable) frames).run();
        frame(760);
        near(bad, "the next one", 20, a.getAnimatedValue());
        a.cancel();
        s.cancel();
    }

    private static Object at(ValueAnimator a, float fraction) { a.setCurrentFraction(fraction); return a.getAnimatedValue(); }
    private static void keyframes(StringBuilder bad) {
        Keyframe middle = Keyframe.ofFloat(0.2f, 10);
        ValueAnimator a = ValueAnimator.ofPropertyValuesHolder(PropertyValuesHolder.ofKeyframe("x", Keyframe.ofFloat(0, 0), middle, Keyframe.ofFloat(1, 20)));
        a.setInterpolator(null);
        near(bad, "a keyframe's half", 5, at(a, 0.1f));
        near(bad, "a keyframe", 10, at(a, 0.2f));
        near(bad, "after it", 15, at(a, 0.6f));
        near(bad, "the last keyframe", 20, at(a, 1));
        middle.setInterpolator(t -> t * t);
        near(bad, "a keyframe's own curve", 2.5, at(a, 0.1f));
        near(bad, "which is not the next one's", 15, at(a, 0.6f));
        a.setInterpolator(t -> 1.5f);
        near(bad, "beyond the last keyframe", 26.25, at(a, 0.5f));
        a.setInterpolator(t -> -0.1f);
        middle.setInterpolator(null);
        near(bad, "before the first", -5, at(a, 0.5f));
        a = ValueAnimator.ofPropertyValuesHolder(PropertyValuesHolder.ofKeyframe("x", Keyframe.ofInt(0, 0), Keyframe.ofInt(0.5f, 10)));
        a.setInterpolator(null);
        is(bad, "keyframes that end before the end", "5 10", at(a, 0.25f) + " " + at(a, 0.75f));
        a = ValueAnimator.ofInt(0, 10, 40);
        a.setInterpolator(null);
        is(bad, "three ints", "5 25", at(a, 0.25f) + " " + at(a, 0.75f));
        a = ValueAnimator.ofObject((f, x, y) -> x + "" + y + f, "a", "b", "c");
        a.setInterpolator(null);
        is(bad, "three objects", "ab0.5 bc0.5", at(a, 0.25f) + " " + at(a, 0.75f));
        a = ValueAnimator.ofArgb(0xff000000, 0xffffffff);
        a.setInterpolator(null);
        is(bad, "between black and white", "ffbababa", Integer.toHexString((Integer) at(a, 0.5f)));
        a = ValueAnimator.ofPropertyValuesHolder(PropertyValuesHolder.ofFloat("x", 0, 10), PropertyValuesHolder.ofInt("y", 100, 0));
        a.setInterpolator(null);
        a.setCurrentFraction(0.5f);
        is(bad, "two at once", "5.0 5.0 50 null", a.getAnimatedValue() + " " + a.getAnimatedValue("x") + " " + a.getAnimatedValue("y") + " " + a.getAnimatedValue("z"));
    }

    /** Something with properties: public setters, one that is not, one of two numbers, and one named by itself. */
    public static class Thing {
        float alpha = 3, x, y, hidden;
        int left, top, count, tint = 0xff000000;
        String label = "10";
        Object shape;
        public void setAlpha(float v) { alpha = v; }
        public float getAlpha() { return alpha; }
        public void setX(float v) { x = v; }
        public float getX() { return x; }
        public void setY(float v) { y = v; }
        private void setHidden(float v) { hidden = v; }
        public void setXY(float nx, float ny) { x = nx; y = ny; }
        public void move(int l, int t) { left = l; top = t; }
        public void setSpot(float[] p) { x = p[0]; y = p[1]; }
        public void setCount(int c) { count = c; }
        public int getCount() { return count; }
        public void setTint(int c) { tint = c; }
        public int getTint() { return tint; }
        public void setShape(Object s) { shape = s; }
    }
    private static final Property<Thing, String> LABEL = new Property<Thing, String>(String.class, "label") {
        @Override public String get(Thing t) { return t.label; }
        @Override public void set(Thing t, String v) { t.label = v; }
    };
    private static final class Digits extends BidirectionalTypeConverter<Integer, String> {
        Digits() { super(Integer.class, String.class); }
        @Override public String convert(Integer i) { return i.toString(); }
        @Override public Integer convertBack(String s) { return Integer.valueOf(s); }
    }
    private static void to(ObjectAnimator a, float fraction) { a.setInterpolator(null); a.setCurrentFraction(fraction); }

    private static void properties(StringBuilder bad) {
        Thing t = new Thing();
        ObjectAnimator a = ObjectAnimator.ofFloat(t, "alpha", 5);
        to(a, 0.5f);
        near(bad, "from where the property is", 4, t.alpha);
        to(ObjectAnimator.ofFloat(t, "hidden", 0, 8), 0.25f);
        near(bad, "a setter that is not public", 2, t.hidden);
        to(ObjectAnimator.ofFloat(t, "missing", 0, 8), 0.25f);
        Path path = new Path();
        path.moveTo(0, 0);
        path.lineTo(100, 0);
        path.lineTo(100, 100);
        a = ObjectAnimator.ofFloat(t, "x", "y", path);
        to(a, 0.75f);
        is(bad, "x and y along a path", "100.0 50.0 x,y", t.x + " " + t.y + " " + a.getPropertyName());
        a.setInterpolator(f -> 1.1f);
        a.setCurrentFraction(0.5f);
        near(bad, "beyond a path's end", 120, t.y);
        to(ObjectAnimator.ofMultiFloat(t, "xY", new float[][] { { 0, 0 }, { 10, 20 } }), 0.5f);
        is(bad, "two numbers at once", "5.0 10.0", t.x + " " + t.y);
        to(ObjectAnimator.ofMultiInt(t, "move", path), 0.75f);
        is(bad, "a path's points to a method of its own name", "100 50", t.left + " " + t.top);
        to(ObjectAnimator.ofObject(t, "spot", new FloatArrayEvaluator(), new float[] { 0, 0 }, new float[] { 4, 8 }), 0.5f);
        is(bad, "an array to a setter of an array", "2.0 4.0", t.x + " " + t.y);
        to(ObjectAnimator.ofObject(t, LABEL, new Digits(), new IntEvaluator(), 20), 0.5f);
        is(bad, "a converted property from where it is", "15", t.label);
        // Two holders and a repeated read: its start is read anew for a new target, not at every start.
        a = ObjectAnimator.ofFloat(t, "alpha", 6);
        t.alpha = 4;
        clock(0);
        a.start();
        a.end();
        a.start();
        near(bad, "started again", 4, t.alpha);
        a.cancel();
        Thing other = new Thing();
        other.alpha = 1;
        a.setTarget(other);
        a.start();
        near(bad, "of another target", 1, other.alpha);
        a.cancel();

        StringBuilder heard = new StringBuilder();
        ObjectAnimator first = ObjectAnimator.ofFloat(t, "x", 0, 100), second = ObjectAnimator.ofFloat(t, "x", 50, 0), beside = ObjectAnimator.ofFloat(t, "y", 0, 1);
        first.setAutoCancel(true);
        first.addListener(new Told(heard, "a"));
        first.start();
        frame(0);
        beside.start();
        is(bad, "another property's start", "a+ ", heard);
        second.start();
        is(bad, "the same property's start", "a+ ax a- ", heard);
        beside.cancel();
        second.cancel();
    }

    /* Two after one another, 100 ms each; what is heard of them and of the set in heard. */
    private static AnimatorSet two(ValueAnimator[] ab, StringBuilder heard) {
        AnimatorSet s = new AnimatorSet();
        ab[0] = hundred(100, heard, "a");
        ab[1] = hundred(100, heard, "b");
        s.playSequentially(ab[0], ab[1]);
        s.addListener(new Told(heard, "s"));
        return s;
    }
    private static String now(ValueAnimator[] ab) { return tenth(ab[0]) + " " + tenth(ab[1]); }
    private static float tenth(ValueAnimator a) { return Math.round((Float) a.getAnimatedValue() * 10) / 10f; }

    /** What an animator puts its places to, one after another (the same again is not noted). */
    public static final class Placed {
        final StringBuilder at = new StringBuilder();
        private void note(String s) { if (!at.toString().endsWith(s)) at.append(s); }
        public void setOne(int v) { note("a" + v + " "); }
        public void setTwo(int v) { note("b" + v + " "); }
    }

    private static void sets(StringBuilder bad) {
        StringBuilder heard = new StringBuilder();
        // The first start puts nothing at its end, and leaves alone what comes later; the next finds all at their beginnings.
        final Placed placed = new Placed();
        AnimatorSet twice = new AnimatorSet();
        twice.playSequentially(android.animation.ObjectAnimator.ofInt(placed, "one", 0, 100).setDuration(100), android.animation.ObjectAnimator.ofInt(placed, "two", 0, 100).setDuration(100));
        clock(0);
        twice.start();
        is(bad, "a set's first start", "a0 ", placed.at);
        frame(0);
        frame(200);
        placed.at.setLength(0);
        clock(0);
        twice.start();
        is(bad, "a set's second start", "b0 a0 ", placed.at);
        twice.cancel();
        ValueAnimator[] ab = new ValueAnimator[2];
        AnimatorSet s = two(ab, heard);
        is(bad, "a set's length", 200, s.getTotalDuration());
        clock(0);
        s.start();
        is(bad, "a set started", "a+ s+  true true", heard + " " + s.isStarted() + " " + s.isRunning());
        frame(1000);
        frame(1050);
        is(bad, "in its first", "50.0 0.0", now(ab));
        frame(1120);
        is(bad, "in its second, no time lost", "100.0 20.0 120", now(ab) + " " + s.getCurrentPlayTime());
        frame(1200);
        is(bad, "a set's end", "a+ s+ a- b+ b- s-  100.0 100.0 false", heard + " " + now(ab) + " " + s.isStarted());

        heard.setLength(0);
        clock(0);
        s.start();
        frame(0);
        frame(9000);
        is(bad, "all of it in one frame", "a+ s+ a- b+ b- s-  100.0 100.0", heard + " " + now(ab));

        heard.setLength(0);
        s.start();
        frame(0);
        frame(50);
        s.cancel();
        is(bad, "a set cancelled", "a+ s+ sx ax a- s-  50.0 0.0", heard + " " + now(ab));
        heard.setLength(0);
        s.start();
        frame(0);
        frame(50);
        s.end();
        is(bad, "a set ended", "a+ s+ a- b+ b- s-  100.0 100.0", heard + " " + now(ab));

        heard.setLength(0);
        s.start();
        frame(0);
        frame(50);
        s.pause();
        is(bad, "a paused set's child", "true false", ab[0].isPaused() + " " + ab[1].isPaused());
        frame(60);
        frame(400);
        is(bad, "a paused set", "50.0 0.0", now(ab));
        s.resume();
        frame(1000);
        is(bad, "resumed", "60.0 0.0 false", now(ab) + " " + ab[0].isPaused());
        s.cancel();

        // Backwards: from the end; and turned round on its way.
        heard.setLength(0);
        clock(0);
        s.reverse();
        frame(0);
        is(bad, "a set backwards", "b+< s+<  100.0 100.0", heard + " " + now(ab));
        frame(50);
        is(bad, "a set backwards, in its second", "100.0 50.0", now(ab));
        frame(150);
        is(bad, "a set backwards, in its first", "50.0 0.0", now(ab));
        frame(200);
        is(bad, "a set backwards, its beginning", "b+< s+< b-< a+< a-< s-<  0.0 0.0", heard + " " + now(ab));
        s.start();
        frame(0);
        frame(130);
        s.reverse();
        frame(130);
        is(bad, "a set turned round", "100.0 30.0", now(ab));
        frame(180);
        is(bad, "a set on its way back", "80.0 0.0", now(ab));
        frame(260);
        is(bad, "a set that is back", "0.0 0.0 false", now(ab) + " " + s.isStarted());

        // With a start delay of its own and of a child's; with and after; a set in a set.
        ValueAnimator a = hundred(100, heard, "a"), b = hundred(200, heard, "b"), c = hundred(50, heard, "c"), d = hundred(10, heard, "d");
        b.setStartDelay(50);
        s = new AnimatorSet();
        s.play(a).with(d).before(b);
        s.play(c).after(b).after(400);
        is(bad, "a set's length by its longest way", 450, s.getTotalDuration());
        s.setStartDelay(30);
        is(bad, "and its start delay", "480 0", s.getTotalDuration() + " " + s.getCurrentPlayTime());
        heard.setLength(0);
        clock(0);
        s.start();
        frame(0);
        is(bad, "a set in its start delay", " true false", heard + " " + s.isStarted() + " " + s.isRunning());
        frame(30);
        is(bad, "a set after it", "a+ d+ ", heard);
        frame(130);
        is(bad, "a child in its start delay", "a+ d+ d- a- ", heard);
        frame(280);
        is(bad, "and after it", "50.0 0.0", b.getAnimatedValue() + " " + c.getAnimatedValue());
        frame(455);
        is(bad, "the last of them", "100.0 50.0", b.getAnimatedValue() + " " + c.getAnimatedValue());
        s.end();
        s = two(ab, heard);
        AnimatorSet outer = new AnimatorSet();
        c = hundred(100, heard, "c");
        outer.playSequentially(c, s);
        is(bad, "a set in a set", 300, outer.getTotalDuration());
        heard.setLength(0);
        clock(0);
        outer.start();
        frame(0);
        frame(250);
        is(bad, "a set in a set, in its second", "c+ c- a+ s+ a- b+  100.0 50.0", heard + " " + now(ab));
        outer.end();
        is(bad, "a set in a set ended", "c+ c- a+ s+ a- b+ b- s- ", heard);

        // One given only where to go starts from where the one before leaves their property, and is there from the start.
        Thing t = new Thing();
        t.x = 0;
        s = new AnimatorSet();
        s.playSequentially(ObjectAnimator.ofFloat(t, "x", 10), ObjectAnimator.ofFloat(t, "x", 5));
        s.setDuration(100);
        s.setInterpolator(new android.view.animation.LinearInterpolator());
        clock(0);
        s.start();
        StringBuilder seen = new StringBuilder().append(t.x);
        for (int at = 0; at <= 200; at += 50) { frame(at); seen.append(' ').append(t.x); }
        is(bad, "one after another on one property", "0.0 0.0 5.0 10.0 7.5 5.0", seen);
    }

    /* setCurrentPlayTime of a set that was not started, there and back; started from there; and of one that runs. */
    private static void setsMoved(StringBuilder bad) {
        StringBuilder heard = new StringBuilder();
        ValueAnimator[] ab = new ValueAnimator[2];
        AnimatorSet s = two(ab, heard);
        s.setCurrentPlayTime(150);
        is(bad, "a set moved", "s+ a+ a- b+  100.0 50.0 150", heard + " " + now(ab) + " " + s.getCurrentPlayTime());
        heard.setLength(0);
        s.setCurrentPlayTime(50);
        is(bad, "a set moved back", "b-< a+<  50.0 0.0", heard + " " + now(ab));
        heard.setLength(0);
        clock(0);
        s.start();
        frame(1000);
        is(bad, "a set started where it was moved", "50.0 0.0", now(ab));
        frame(1100);
        is(bad, "a set going on from there", "100.0 50.0", now(ab));
        frame(1150);
        is(bad, "to its end", "a- b+ b- s- ", heard);
        s.setCurrentPlayTime(120);
        s.reverse();
        frame(0);
        is(bad, "a set backwards from where it was moved", "100.0 20.0", now(ab));
        frame(70);
        is(bad, "going back", "50.0 0.0", now(ab));
        frame(120);
        is(bad, "a set back at its beginning", "0.0 0.0 false", now(ab) + " " + s.isStarted());
        s.start();
        frame(0);
        frame(150);
        s.setCurrentPlayTime(30);
        is(bad, "one that runs moved back", "30.0 0.0", now(ab));
        frame(500);
        frame(550);
        is(bad, "going on from there", "80.0 0.0", now(ab));
        s.setCurrentPlayTime(190);
        frame(560);
        is(bad, "one that runs moved on", "100.0 90.0", now(ab));
        frame(570);
        is(bad, "to its end from there", "100.0 100.0 false", now(ab) + " " + s.isStarted());
        String refused = "";
        for (long at : new long[] { -1, 201 }) try { s.setCurrentPlayTime(at); refused += "no "; } catch (UnsupportedOperationException e) { refused += "yes "; }
        is(bad, "a set moved out of itself", "yes yes ", refused);
    }

    /** An animator of one's own that hands all to another: its listeners are told of that one, and no set can drive it. */
    private static final class Own extends Animator {
        final ValueAnimator inner;
        Own(ValueAnimator a) { inner = a; }
        @Override public void start() { inner.start(); }
        @Override public void end() { inner.end(); }
        @Override public void cancel() { inner.cancel(); }
        @Override public long getStartDelay() { return inner.getStartDelay(); }
        @Override public void setStartDelay(long d) { inner.setStartDelay(d); }
        @Override public Animator setDuration(long d) { inner.setDuration(d); return this; }
        @Override public long getDuration() { return inner.getDuration(); }
        @Override public void setInterpolator(TimeInterpolator i) { inner.setInterpolator(i); }
        @Override public boolean isRunning() { return inner.isRunning(); }
        @Override public boolean isStarted() { return inner.isStarted(); }
        @Override public void addListener(AnimatorListener l) { inner.addListener(l); }
        @Override public void removeListener(AnimatorListener l) { inner.removeListener(l); }
    }

    private static void setsOdd(StringBuilder bad) {
        StringBuilder heard = new StringBuilder();
        ValueAnimator b = hundred(100, heard, "b");
        AnimatorSet s = new AnimatorSet();
        s.playSequentially(new Own(hundred(100, heard, "o")), b);
        s.addListener(new Told(heard, "s"));
        clock(0);
        s.start();
        for (int at = 0; at <= 250; at += 50) frame(at);
        is(bad, "a set with an app's own animator", "o+ s+ b+ o- b- s-  false", heard + " " + s.isStarted());

        heard.setLength(0);
        s = new AnimatorSet();
        s.addListener(new Told(heard, "s"));
        s.start();
        is(bad, "a set of nothing", "s+ s-  false 0", heard + " " + s.isStarted() + " " + s.getTotalDuration());

        heard.setLength(0);
        ValueAnimator a = hundred(100, heard, "a");
        s = new AnimatorSet();
        s.play(a).before(b);
        s.play(b).before(a);
        s.addListener(new Told(heard, "s"));
        s.start();
        frame(0);
        frame(500);
        s.cancel();
        is(bad, "a set that waits for itself", "s+ sx s-  -1", heard + " " + s.getTotalDuration());

        ValueAnimator endless = hundred(100, heard, "e");
        endless.setRepeatCount(ValueAnimator.INFINITE);
        s = new AnimatorSet();
        s.playSequentially(endless, b);
        heard.setLength(0);
        clock(0);
        s.start();
        frame(0);
        frame(1050);
        String refused = "no";
        try { s.reverse(); } catch (UnsupportedOperationException e) { refused = "yes"; }
        is(bad, "an endless set", "-1 50.0 true yes", s.getTotalDuration() + " " + endless.getAnimatedValue() + " " + s.isStarted() + " " + refused);
        s.end();
        is(bad, "an endless set ended", "e+ er e- b+ b- ", heard);

        // Copied with its order, and apart from what it is a copy of.
        ValueAnimator[] ab = new ValueAnimator[2];
        s = two(ab, heard);
        AnimatorSet copy = s.clone();
        heard.setLength(0);
        clock(0);
        copy.start();
        frame(0);
        frame(150);
        ValueAnimator second = (ValueAnimator) copy.getChildAnimations().get(1);
        is(bad, "a set's copy", "a+ s+ a- b+  50.0 false " + s.getTotalDuration(), heard + " " + second.getAnimatedValue() + " " + (second == ab[1] || ab[1].isStarted() || s.isStarted()) + " " + copy.getTotalDuration());
        copy.cancel();

        // A set that its child's listener ends, and one begun anew by its own.
        final AnimatorSet[] me = { two(ab, heard) };
        ab[0].addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator x) { me[0].cancel(); } });
        heard.setLength(0);
        clock(0);
        me[0].start();
        frame(0);
        frame(100);
        frame(150);
        is(bad, "a set cancelled by its child's end", "a+ s+ a- sx s-  false false", heard + " " + me[0].isStarted() + " " + ab[1].isStarted());
        final int[] rounds = new int[1];
        s = two(ab, heard);
        s.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator x) { if (++rounds[0] < 3) x.start(); } });
        clock(0);
        s.start();
        for (int at = 0; at <= 700; at += 50) frame(at);
        is(bad, "a set begun anew at its end", "3 false", rounds[0] + " " + s.isStarted());
    }

    private static void times(StringBuilder bad) {
        final StringBuilder seen = new StringBuilder();
        TimeAnimator t = new TimeAnimator();
        t.setTimeListener((a, total, delta) -> seen.append(total).append('+').append(delta).append(' '));
        clock(100);
        t.start();
        frame(116);
        frame(140);
        t.end();
        frame(160);
        is(bad, "a TimeAnimator's times", "0+0 16+16 40+24 ", seen);
    }

    private static void small(StringBuilder bad) {
        float[] into = new float[2];
        is(bad, "arrays of floats", "[1.0, 3.0] true", Arrays.toString(new FloatArrayEvaluator().evaluate(0.5f, new float[] { 0, 2 }, new float[] { 2, 4 }))
            + " " + (new FloatArrayEvaluator(into).evaluate(0.5f, new float[] { 0, 2 }, new float[] { 2, 4 }) == into && into[1] == 3));
        is(bad, "arrays of ints", "[1, 3]", Arrays.toString(new IntArrayEvaluator().evaluate(0.5f, new int[] { 0, 2 }, new int[] { 2, 4 })));
        is(bad, "a converter turned round", "7 7", new Digits().invert().convert("7") + " " + new Digits().invert().convertBack(7));
        is(bad, "a colour half way", "ff500050", Integer.toHexString((Integer) new ArgbEvaluator().evaluate(0.5f, 0xff500050, 0xff500050)));
        long before = AnimationUtils.currentAnimationTimeMillis();
        try { AnimationUtils.class.getMethod("unlockAnimationClock").invoke(null); } catch (Exception e) { bad.append(e); }
        long after = AnimationUtils.currentAnimationTimeMillis();
        is(bad, "the animations' clock let go", true, after != before && Math.abs(after - android.os.SystemClock.uptimeMillis()) < 5000);
    }

    private static ObjectAnimator load(Context c, int id, Thing t) {
        ObjectAnimator a = (ObjectAnimator) AnimatorInflater.loadAnimator(c, id);
        a.setTarget(t);
        return a;
    }
    /* What the test app's res/animator has, read and moved to a place. */
    private static void xml(StringBuilder bad, Context c) throws Exception {
        Thing t = new Thing();
        ObjectAnimator a = load(c, R.animator.keyframes, t);
        t.tint = 0xff204060;
        StringBuilder seen = new StringBuilder();
        for (float f : new float[] { 0, 0.125f, 0.25f, 0.375f, 0.625f, 0.75f, 0.875f, 1 }) { a.setCurrentFraction(f); seen.append(Math.round(t.x * 10) / 10f).append('/').append(t.count).append(' '); }
        is(bad, "keyframes from XML", "0.0/0 8.0/12 10.0/25 15.0/37 30.0/62 40.0/75 20.0/87 0.0/100  1000 ff204060", seen + " " + a.getDuration() + " " + Integer.toHexString(t.tint));
        load(c, R.animator.along, t).setCurrentFraction(0.75f);
        is(bad, "along a path from XML", "100.0 50.0", t.x + " " + t.y);
        load(c, R.animator.morph, t).setCurrentFraction(0.5f);
        Path half = (Path) t.shape.getClass().getMethod("path").invoke(t.shape);
        near(bad, "half way between two shapes", 20, new android.graphics.PathMeasure(half, false).getLength());
        String refused = "read";
        try { AnimatorInflater.loadAnimator(c, R.animator.wrong_morph); } catch (android.view.InflateException e) { refused = e.getMessage(); }
        is(bad, "shapes that do not match", " Can't morph from M0,0 L10,0 to M0,0 H10", refused);

        Context themed = new android.view.ContextThemeWrapper(c, R.style.AccentTheme);
        AnimatorSet s = (AnimatorSet) AnimatorInflater.loadAnimator(themed, R.animator.parts);
        AnimatorSet inner = (AnimatorSet) s.getChildAnimations().get(1);
        is(bad, "a set from XML", "2 3 550 200", s.getChildAnimations().size() + " " + inner.getChildAnimations().size() + " " + s.getTotalDuration() + " " + inner.getTotalDuration());
        t.y = t.count = 0;
        inner.setTarget(t);
        inner.start();
        inner.end();
        float size = 30 * c.getResources().getDisplayMetrics().density;
        is(bad, "its values", "ff123456 " + size + " " + (int) size, Integer.toHexString(t.tint) + " " + t.y + " " + t.count);
    }
    private static void curves(StringBuilder bad, Context c) {
        near(bad, "a curve by a path", 0.8, AnimationUtils.loadInterpolator(c, R.interpolator.by_path).getInterpolation(0.5f));
        near(bad, "a curve by its points", 0.5, AnimationUtils.loadInterpolator(c, R.interpolator.by_points).getInterpolation(0.5f));
        near(bad, "a curve by its points, early", 0.03, AnimationUtils.loadInterpolator(c, R.interpolator.by_points).getInterpolation(0.2f));
        near(bad, "a curve with a factor", 0.0625, AnimationUtils.loadInterpolator(c, R.interpolator.fourth_power).getInterpolation(0.5f));
        android.view.animation.Animation in = AnimationUtils.makeInAnimation(c, true), out = AnimationUtils.makeOutAnimation(c, false), child = AnimationUtils.makeInChildBottomAnimation(c);
        is(bad, "Android's own ways in and out", "AnimationSet AnimationSet AnimationSet DecelerateInterpolator AccelerateInterpolator", in.getClass().getSimpleName() + " " + out.getClass().getSimpleName()
            + " " + child.getClass().getSimpleName() + " " + in.getInterpolator().getClass().getSimpleName() + " " + out.getInterpolator().getClass().getSimpleName());
    }

    /*
     * By real frames, on the main thread: a set of two, 150 ms each, started before the thread is busy for 400 ms. It is all
     * seen all the same: its first frame is its beginning, and its second child begins after its first.
     */
    static void start() {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            final ValueAnimator a = ValueAnimator.ofFloat(0, 1), b = ValueAnimator.ofFloat(0, 1);
            final float[] first = { -1 };
            final int[] seen = new int[2];
            final long[] began = new long[2];
            a.addUpdateListener(x -> { if (began[1] != 0) { if (first[0] < 0) first[0] = x.getAnimatedFraction(); seen[0]++; } });
            b.addUpdateListener(x -> seen[1]++);
            AnimatorSet s = new AnimatorSet();
            s.playSequentially(a, b);
            s.setDuration(150);
            s.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator x) {
                    long took = android.os.SystemClock.uptimeMillis() - began[1];
                    String how = "first " + first[0] + ", frames " + seen[0] + " and " + seen[1] + ", " + took + " ms after the thread was free";
                    boolean ok = first[0] >= 0 && first[0] < 0.2f && seen[0] > 0 && seen[1] > 0 && took >= 250 && a.getAnimatedFraction() == 1 && b.getAnimatedFraction() == 1;
                    Log.i("DataTest", "animations-run " + (ok ? "ok" : "FAILED") + " " + how);
                }
            });
            s.start();
            android.os.SystemClock.sleep(400);
            began[1] = android.os.SystemClock.uptimeMillis();
        }, 1500);
    }
}

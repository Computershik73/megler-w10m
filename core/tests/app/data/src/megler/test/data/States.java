package megler.test.data;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.AnimatedStateListDrawable;
import android.graphics.drawable.AnimationDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.LevelListDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/** Drawables that show one of several: what they tell the one they show, how they fade and play from one to another. */
final class States {
    private States() {}
    private static final int[] ON = { android.R.attr.state_checked }, OFF = {}, PRESSED = { android.R.attr.state_pressed };

    /* A drawable that keeps what it is told. */
    private static final class Told extends Drawable {
        int alpha = 255, jumps, restarts, padding, size = -1;
        ColorStateList tint;
        ColorFilter filter;
        Told() {}
        Told(int alpha, int padding, int size) { this.alpha = alpha; this.padding = padding; this.size = size; }
        @Override public void draw(Canvas c) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int a) { alpha = a; }
        @Override public void setColorFilter(ColorFilter f) { filter = f; }
        @Override public void setTintList(ColorStateList t) { tint = t; }
        @Override public void jumpToCurrentState() { jumps++; }
        @Override public boolean setVisible(boolean v, boolean restart) { if (v && restart) restarts++; return super.setVisible(v, restart); }
        @Override public boolean getPadding(Rect p) { p.set(padding, padding, padding, padding); return padding != 0; }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
    }
    /* The part of a view for drawables, by hand: what they ask to be called for later is kept. */
    private static final class Asked implements Drawable.Callback {
        final List<Runnable> what = new ArrayList<>();
        final List<Long> when = new ArrayList<>();
        int redraws;
        @Override public void invalidateDrawable(Drawable who) { redraws++; }
        @Override public void scheduleDrawable(Drawable who, Runnable r, long at) { what.add(r); when.add(at); }
        @Override public void unscheduleDrawable(Drawable who, Runnable r) { for (int i = what.size() - 1; i >= 0; i--) if (what.get(i) == r) { what.remove(i); when.remove(i); } }
        void run() { Runnable r = what.remove(0); when.remove(0); r.run(); }
    }

    static String all(Context c) {
        StringBuilder bad = new StringBuilder();
        told(bad);
        sizes(bad, c);
        fades(bad);
        films(bad);
        LevelListDrawable levels = new LevelListDrawable();
        Told low = new Told(), high = new Told();
        levels.addLevel(0, 10, low);
        levels.addLevel(11, 20, high);
        levels.setLevel(7);
        Animations.is(bad, "a level goes on to the picture", "true 7", (levels.getCurrent() == low) + " " + low.getLevel());
        levels.setLevel(12);
        Animations.is(bad, "another level", "true 12", (levels.getCurrent() == high) + " " + high.getLevel());
        levels.setLevel(30);
        Animations.is(bad, "a level that has none", null, levels.getCurrent());
        ColorStateList own = c.getColorStateList(R.color.states_own);
        Drawable ownPicture = c.getDrawable(R.drawable.states_own);
        int[] ready = { R.attr.ready, android.R.attr.state_enabled };
        String colours = Integer.toHexString(own.getDefaultColor()) + " " + Integer.toHexString(own.getColorForState(ready, 0)) + " " + shown(ownPicture);
        ownPicture.setState(ready);
        Animations.is(bad, "states of an app's own", "ff0000ff ff00ff00 off on", colours + " " + shown(ownPicture));
        return bad.toString();
    }

    private static void told(StringBuilder bad) {
        StateListDrawable s = new StateListDrawable();
        Told on = new Told(100, 10, 30), off = new Told(200, 4, 20);
        s.addState(ON, on);
        s.addState(PRESSED, null);
        s.addState(OFF, off);
        Animations.is(bad, "states", "2 true false true", s.getStateCount() + " " + (s.getCurrent() == off) + " " + on.isVisible() + " " + off.isVisible());
        s.setState(ON);
        Animations.is(bad, "the pictures' own alphas", "100 200", on.alpha + " " + off.alpha);
        Animations.is(bad, "the one shown is told to begin, the other is not seen", "1 true false", on.restarts + " " + on.isVisible() + " " + off.isVisible());
        s.setAlpha(50);
        Animations.is(bad, "an alpha for the one shown", "50 200", on.alpha + " " + off.alpha);
        s.setTintList(ColorStateList.valueOf(Color.RED));
        s.setState(OFF);
        Animations.is(bad, "and for the next as it comes", "50 true", off.alpha + " " + (off.tint != null && off.tint.getDefaultColor() == Color.RED));
        Rect p = new Rect();
        Animations.is(bad, "the largest padding, the size of the one shown", "true 10 20", s.getPadding(p) + " " + p.left + " " + s.getIntrinsicWidth());
        PorterDuffColorFilter f = new PorterDuffColorFilter(Color.BLUE, PorterDuff.Mode.SRC_IN);
        s.setColorFilter(f);
        s.setState(ON);
        Animations.is(bad, "a colour filter", "true true", (on.filter == f) + " " + (off.filter == f));
        s.setVisible(false, false);
        Animations.is(bad, "not seen", false, on.isVisible());
        StateListDrawable nothing = new StateListDrawable();
        nothing.addState(ON, new Told());
        Animations.is(bad, "nothing for a state that has none", null, nothing.getCurrent());
    }

    private static void sizes(StringBuilder bad, Context c) {
        StateListDrawable s = (StateListDrawable) c.getDrawable(R.drawable.states_fading);
        DrawableContainer.DrawableContainerState of = (DrawableContainer.DrawableContainerState) s.getConstantState();
        Rect p = new Rect();
        Animations.is(bad, "what a selector says", "200 100 true true", of.getEnterFadeDuration() + " " + of.getExitFadeDuration() + " " + of.isConstantSize() + " " + s.isAutoMirrored());
        Animations.is(bad, "the largest size, the padding of the one shown", "48x48 true 5", s.getIntrinsicWidth() + "x" + s.getIntrinsicHeight() + " " + s.getPadding(p) + " " + p.top);
        Drawable copy = of.newDrawable();
        copy.setState(ON);
        Animations.is(bad, "its copy", "48 false", copy.getIntrinsicWidth() + " " + copy.getPadding(p));
    }

    private static int now(int fade, long since) { return (int) Math.max(0, Math.min(255, (SystemClock.uptimeMillis() - since) * 255 / fade)); }
    private static void fades(StringBuilder bad) {
        StateListDrawable s = new StateListDrawable();
        s.setEnterFadeDuration(200);
        s.setExitFadeDuration(100);
        Told on = new Told(), off = new Told();
        s.addState(ON, on);
        s.addState(OFF, off);
        Animations.is(bad, "nobody to fade for", "255 true", off.alpha + " " + (s.getCurrent() == off));
        Asked view = new Asked();
        s.setCallback(view);
        long before = SystemClock.uptimeMillis();
        s.setState(ON);
        long after = SystemClock.uptimeMillis();
        if (on.alpha > now(200, before) + 3 || off.alpha < 255 - now(100, before) - 3 || view.what.size() != 1) bad.append("a fade begins at ").append(on.alpha).append(" and ").append(off.alpha).append(", ").append(view.what.size()).append(" to come; ");
        SystemClock.sleep(60);
        int least = now(200, after), gone = 255 - now(100, after);
        view.redraws = 0;
        view.run();
        int most = now(200, before);
        if (on.alpha < least - 3 || on.alpha > most + 3 || off.alpha > gone + 3 && off.isVisible() || view.redraws != 1) bad.append("in the middle ").append(on.alpha).append(" of ").append(least).append(" to ").append(most).append(", the other ").append(off.alpha).append(", ").append(view.redraws).append(" redrawn; ");
        for (int i = 0; i < 1000 && !view.what.isEmpty(); i++) { SystemClock.sleep(5); view.run(); }
        Animations.is(bad, "a fade is over", "255 true false", on.alpha + " " + on.isVisible() + " " + off.isVisible());
        s.setState(OFF);
        s.jumpToCurrentState();
        Animations.is(bad, "a fade cut short", "255 1", off.alpha + " " + off.jumps);
        s.setCallback(null);
    }

    private static void films(StringBuilder bad) {
        Told[] frames = { new Told(), new Told(), new Told() };
        AnimationDrawable film = new AnimationDrawable();
        for (Told f : frames) film.addFrame(f, 50);
        Asked view = new Asked();
        film.setCallback(view);
        StringBuilder seen = new StringBuilder();
        film.start();
        for (int i = 0; i < 4 && !view.what.isEmpty(); i++) { seen.append(java.util.Arrays.asList(frames).indexOf(film.getCurrent())); view.run(); }
        Animations.is(bad, "a film goes round", "0120 true 1", seen + " " + film.isRunning() + " " + view.what.size());
        film.setVisible(false, false);
        Animations.is(bad, "it stops while it is not seen", "false 0", film.isRunning() + " " + view.what.size());
        film.setVisible(true, false);
        Animations.is(bad, "and goes on", "true 1", film.isRunning() + " " + view.what.size());
        film.stop();
        film.setVisible(false, false);
        film.setVisible(true, false);
        Animations.is(bad, "but not one that was stopped", "false 0", film.isRunning() + " " + view.what.size());
        film.setOneShot(true);
        film.start();
        while (!view.what.isEmpty()) view.run();
        film.start();
        Animations.is(bad, "one that plays once stays at its end until it is stopped", "true true 0", (film.getCurrent() == frames[2]) + " " + film.isRunning() + " " + view.what.size());
        film.stop();
        film.start();
        Animations.is(bad, "and plays again", "true 1", (film.getCurrent() == frames[0]) + " " + view.what.size());
        film.stop();
    }

    /* What a switch of res/drawable/states_switch.xml shows: its picture, or where the square of the transition is. */
    private static String shown(Drawable d) {
        Bitmap b = Vectors.picture(d);
        int c = b.getPixel(50, 35);
        return c == 0xff00ff00 ? "on" : c == 0xff0000ff ? "off" : c == 0xffff0000 ? "pressed" : c == 0 ? Vectors.row(b, 5) : Integer.toHexString(c);
    }
    /* By Animations' frames. */
    static void played(StringBuilder bad, Context c) {
        Drawable d = c.getDrawable(R.drawable.states_switch), other = d.getConstantState().newDrawable();
        Animations.is(bad, "a switch as it comes", "true off", (d instanceof AnimatedStateListDrawable) + " " + shown(d));
        Animations.clock(0);
        d.setState(ON);
        Animations.frame(0);
        Animations.is(bad, "switched on", "#.........", shown(d));
        Animations.frame(500);
        Animations.is(bad, "on its way", "....#..... off", shown(d) + " " + shown(other));
        d.setState(OFF);
        Animations.frame(500);
        Animations.frame(750);
        Animations.is(bad, "switched off on its way", "..#.......", shown(d));
        d.setState(ON);
        Animations.frame(750);
        Animations.frame(1000);
        Animations.is(bad, "and on, all the same", "....#.....", shown(d));
        d.setState(OFF);
        Animations.frame(1000);
        Animations.frame(1600);
        Animations.is(bad, "back", "#.........", shown(d));
        d.setState(ON);
        Animations.frame(2000);
        Animations.frame(2500);
        Animations.is(bad, "switched on again", "....#.....", shown(d));
        Animations.frame(3000);
        Animations.is(bad, "there, the transition stays", "........#.", shown(d));
        d.setState(PRESSED);
        Animations.is(bad, "no transition", "pressed", shown(d));
        d.setState(ON);
        Animations.is(bad, "nor from there", "on", shown(d));
        d.setState(OFF);
        Animations.frame(4000);
        Animations.frame(4500);
        Animations.is(bad, "backwards from its end", "....#.....", shown(d));
        d.jumpToCurrentState();
        Animations.is(bad, "cut short", "off", shown(d));
        d.setState(ON);
        Animations.frame(5000);
        Animations.frame(5500);
        d.setVisible(false, false);
        Animations.is(bad, "not seen", "on", shown(d));
        other.setState(ON);
        Animations.frame(6000);
        Animations.frame(6500);
        Animations.is(bad, "a copy", "....#.....", shown(other));
        other.jumpToCurrentState();

        AnimatedStateListDrawable f = new AnimatedStateListDrawable();
        AnimationDrawable film = new AnimationDrawable();
        film.addFrame(new ColorDrawable(0xff000001), 100);
        film.addFrame(new ColorDrawable(0xff000002), 200);
        film.addFrame(new ColorDrawable(0xff000003), 100);
        f.addState(ON, new ColorDrawable(Color.GREEN), 1);
        f.addState(OFF, new ColorDrawable(Color.BLUE), 2);
        f.addTransition(2, 1, film, true);
        StringBuilder seen = new StringBuilder(shown(f));
        long at = 7000;
        for (int[] state : new int[][] { ON, OFF }) {
            f.setState(state);
            for (int ms : new int[] { 0, 150, 350, 450 }) { Animations.frame(at + ms); seen.append(' ').append(shown(f).substring(7)); }
            at += 1000;
        }
        Animations.is(bad, "a film between two states", "off 1 2 3 3 3 2 1 1", seen);
        seen = new StringBuilder();
        for (int ms : new int[] { 150, 100, 60 }) {
            f.setState(ms == 100 ? OFF : ON);
            Animations.frame(at);
            seen.append(shown(f).substring(7)).append(' ');
            Animations.frame(at += ms);
            seen.append(shown(f).substring(7)).append(' ');
        }
        f.setVisible(true, true);
        Animations.frame(at);
        Animations.is(bad, "turned twice on its way, and begun again", "1 2 2 1 1 2 1", seen.append(shown(f).substring(7)));
        f.jumpToCurrentState();
        Animations.is(bad, "at last", "on", shown(f));
    }
}

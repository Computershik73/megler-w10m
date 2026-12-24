package megler.test.data;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.AnimatedVectorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.VectorDrawable;
import android.view.View;

/** Vector drawables: what is drawn of their parts (still), and their parts moved by animators (moved, in Animations' frames). */
final class Vectors {
    private Vectors() {}

    private static Bitmap picture(Drawable d) {
        Bitmap b = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, 100, 60);
        d.draw(new Canvas(b));
        return b;
    }
    /* A row of it, looked at in the middle of each ten pixels: # where something is drawn. */
    private static String row(Bitmap b, int y) {
        StringBuilder s = new StringBuilder();
        for (int x = 5; x < 100; x += 10) s.append(Color.alpha(b.getPixel(x, y)) != 0 ? '#' : '.');
        return s.toString();
    }

    static String still(Context c) throws Exception {
        StringBuilder bad = new StringBuilder();
        VectorDrawable v = (VectorDrawable) c.getDrawable(R.drawable.vector_parts);
        Bitmap b = picture(v);
        Animations.is(bad, "parts of lines", "..###..... ##......## ..........", row(b, 5) + " " + row(b, 15) + " " + row(b, 25));
        Animations.is(bad, "the first outline only", "###.......", row(b, 45));
        Animations.is(bad, "a hairline", "#####.....", row(b, 35));
        Animations.is(bad, "nothing of a group without a width", "..........", row(b, 55));
        v.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        Animations.is(bad, "mirrored", ".....###..", row(picture(v), 5));
        v.setAutoMirrored(false);
        Animations.is(bad, "not mirrored any more", "..###.....", row(picture(v), 5));
        VectorDrawable made = (VectorDrawable) VectorDrawable.class.getMethod("create", android.content.res.Resources.class, int.class).invoke(null, c.getResources(), R.drawable.vector_parts);
        Animations.is(bad, "made by its number", "100x60 ..###.....", made.getIntrinsicWidth() + "x" + made.getIntrinsicHeight() + " " + row(picture(made), 5));
        PorterDuffColorFilter f = new PorterDuffColorFilter(Color.RED, PorterDuff.Mode.SRC_IN);
        made.setColorFilter(f);
        Animations.is(bad, "its colour filter", "true ffff0000", (made.getColorFilter() == f) + " " + Integer.toHexString(picture(made).getPixel(35, 5)));
        return bad.toString();
    }

    /* What res/drawable/moving.xml shows, line by line, and how much of it is left. */
    private static String seen(AnimatedVectorDrawable d) {
        Bitmap b = picture(d);
        return row(b, 5) + " " + row(b, 15) + " " + row(b, 45) + " " + row(b, 55) + " " + d.getAlpha();
    }
    /* (Hidden; Android's animated selectors call it.) */
    private static void reverse(AnimatedVectorDrawable d) throws Exception { AnimatedVectorDrawable.class.getMethod("reverse").invoke(d); }
    private static Drawable.Callback view;          /* (a drawable holds it weakly) */
    static void moved(StringBuilder bad, Context c) throws Exception {
        String still = "#......... ########## #......... ########## 255", begun = "#......... .......... #......... ########## 255", half = "....#..... .......... #####..... ######.... 191",
            more = "......#... #####..... #######... ####...... 159", over = "........#. ########## #########. ##........ 128";
        AnimatedVectorDrawable d = (AnimatedVectorDrawable) c.getDrawable(R.drawable.moving), other = (AnimatedVectorDrawable) d.getConstantState().newDrawable();
        StringBuilder heard = new StringBuilder();
        Animatable2.AnimationCallback told = new Animatable2.AnimationCallback() {
            @Override public void onAnimationStart(Drawable of) { heard.append(of == d ? '+' : '?'); }
            @Override public void onAnimationEnd(Drawable of) { heard.append(of == d ? '-' : '?'); }
        };
        d.registerAnimationCallback(told);
        int[] redrawn = new int[1];
        view = new Drawable.Callback() {
            @Override public void invalidateDrawable(Drawable who) { redrawn[0]++; }
            @Override public void scheduleDrawable(Drawable who, Runnable what, long when) {}
            @Override public void unscheduleDrawable(Drawable who, Runnable what) {}
        };
        d.setCallback(view);
        Animations.is(bad, "a vector before it moves", still + " false", seen(d) + " " + d.isRunning());
        Animations.clock(0);
        d.start();
        Animations.frame(0);
        Animations.is(bad, "begun", begun + " true +", seen(d) + " " + d.isRunning() + " " + heard);
        redrawn[0] = 0;
        Animations.frame(500);
        int[] tone = { picture(d).getPixel(50, 25), (Integer) new ArgbEvaluator().evaluate(0.5f, Color.BLUE, Color.RED) };
        Animations.is(bad, "at the half", half + " true", seen(d) + " " + (redrawn[0] > 0));
        for (int shift = 0; shift < 24; shift += 8) if (Math.abs((tone[0] >> shift & 255) - (tone[1] >> shift & 255)) > 3) { Animations.is(bad, "its colour", Integer.toHexString(tone[1]), Integer.toHexString(tone[0])); break; }
        Animations.is(bad, "another copy", still, seen(other));
        Animations.is(bad, "a copy of it as it is", half, seen((AnimatedVectorDrawable) d.getConstantState().newDrawable()));
        d.start();
        Animations.frame(750);
        Animations.is(bad, "started again, it goes on", more, seen(d));
        reverse(d);
        Animations.frame(750);
        Animations.frame(1000);
        Animations.is(bad, "turned round", half, seen(d));
        Animations.frame(1500);
        Animations.is(bad, "back at its beginning", begun + " false", seen(d) + " " + d.isRunning());
        heard.setLength(0);
        d.start();
        Animations.frame(2000);
        d.stop();
        Animations.is(bad, "stopped, it is at its end", over + " false +-", seen(d) + " " + d.isRunning() + " " + heard);
        d.start();
        Animations.frame(3000);
        Animations.is(bad, "begun once more", begun, seen(d));
        Animations.frame(4000);
        Animations.is(bad, "over", over + " +-+-", seen(d) + " " + heard);
        d.reset();
        Animations.is(bad, "reset", begun + " false", seen(d) + " " + d.isRunning());
        Animations.is(bad, "the callback taken away", "true false", d.unregisterAnimationCallback(told) + " " + d.unregisterAnimationCallback(told));

        AnimatedVectorDrawable turning = (AnimatedVectorDrawable) c.getDrawable(R.drawable.turning);
        turning.start();
        Animations.frame(5000);
        Animations.frame(6400);
        Animations.is(bad, "one without an end", "....#..... true", row(picture(turning), 5) + " " + turning.isRunning());
        turning.setVisible(false, false);
        Animations.frame(6500);
        Animations.frame(6700);
        turning.setVisible(true, false);
        Animations.frame(6900);
        Animations.frame(7000);
        String seen = row(picture(turning), 5);
        Animations.is(bad, "it waited while it was not seen", true, seen.equals("....#.....") || seen.equals(".....#....") || seen.equals("......#...") ? "true" : seen);
        reverse(turning);
        Animations.is(bad, "and cannot turn round", true, turning.isRunning());
        turning.stop();
        Animations.is(bad, "but be stopped", false, turning.isRunning());
    }
}

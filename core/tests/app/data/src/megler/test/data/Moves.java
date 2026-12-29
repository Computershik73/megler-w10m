package megler.test.data;

import android.animation.Animator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.transition.ChangeBounds;
import android.transition.ChangeTransform;
import android.transition.Fade;
import android.transition.Scene;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.transition.TransitionValues;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * Changes of a screen that are played (android.transition), an app's own kind of them among those: what is seen half way, what is left at the end, and who is told. They
 * were made at once, their listeners told of a beginning and an end nobody saw.
 */
final class Moves {
    private Moves() {}

    private static final class Own extends Transition {
        final StringBuilder told;
        Own(StringBuilder b) { told = b; }
        private static void read(TransitionValues v) { v.values.put("own:left", v.view.getLeft()); }
        @Override public String[] getTransitionProperties() { return new String[] { "own:left" }; }
        @Override public void captureStartValues(TransitionValues v) { read(v); }
        @Override public void captureEndValues(TransitionValues v) { read(v); }
        @Override public Animator createAnimator(ViewGroup root, TransitionValues from, TransitionValues to) {
            if (from == null || to == null || from.values.equals(to.values)) return null;
            told.append("own ").append(from.values.get("own:left")).append(">").append(to.values.get("own:left")).append(' ');
            return ValueAnimator.ofFloat(0, 1);
        }
    }

    private static View view(Activity a, FrameLayout in, int left, int top, int color) {
        final View v = new View(a);
        v.setBackgroundColor(color);
        in.addView(v, at(40, 40, left, top));
        return v;
    }
    private static FrameLayout.LayoutParams at(int w, int h, int left, int top) {
        final FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, Gravity.LEFT | Gravity.TOP);
        p.leftMargin = left;
        p.topMargin = top;
        return p;
    }
    /** How many red points the group's drawing has left of `x`. */
    private static int redLeftOf(View root, int x) {
        final android.graphics.Bitmap seen = android.graphics.Bitmap.createBitmap(root.getWidth(), root.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        root.draw(new android.graphics.Canvas(seen));
        int n = 0;
        for (int j = 0; j < seen.getHeight(); j += 2) for (int i = 0; i < x; i += 2) if (seen.getPixel(i, j) == Color.RED) n += 4;
        return n;
    }
    private static boolean between(float v, float a, float b) { return v > a && v < b; }

    /** Then `then`, with what came of it. */
    static void start(Activity a, java.util.function.Consumer<String> then) {
        final StringBuilder b = new StringBuilder();
        final Dialog d = new Dialog(a);
        final FrameLayout root = new FrameLayout(a), other = new FrameLayout(a);
        final View box = view(a, root, 0, 0, Color.RED), gone = view(a, root, 0, 60, Color.GREEN), away = view(a, root, 60, 60, Color.BLUE), comes = view(a, root, 120, 60, Color.CYAN);
        comes.setVisibility(View.INVISIBLE);
        root.addView(other, at(120, 120, 260, 120));
        d.setContentView(root, new ViewGroup.LayoutParams(400, 300));
        d.show();
        final Handler h = new Handler(Looper.getMainLooper());
        final Transition.TransitionListener told = new Transition.TransitionListener() {
            @Override public void onTransitionStart(Transition t) { b.append("start "); }
            @Override public void onTransitionEnd(Transition t) { b.append("end "); }
            @Override public void onTransitionCancel(Transition t) { b.append("cancel "); }
            @Override public void onTransitionPause(Transition t) {}
            @Override public void onTransitionResume(Transition t) {}
        };
        h.postDelayed(() -> {
            final TransitionSet all = new TransitionSet().addTransition(new Fade()).addTransition(new ChangeBounds()).addTransition(new Own(b));
            all.setDuration(1000);
            all.addListener(told);
            TransitionManager.beginDelayedTransition(root, all);
            box.setLayoutParams(at(100, 60, 200, 100));
            gone.setVisibility(View.GONE);
            root.removeView(away);
            comes.setVisibility(View.VISIBLE);
        }, 200);
        // (Each is looked at when it is half way, and when its listener has been told of its end, however slow the machine.)
        final java.util.function.BooleanSupplier over = () -> b.lastIndexOf("end ") == b.length() - 4;
        final Runnable first = () -> {
            b.append(between(box.getLeft(), 0, 200)).append(between(box.getWidth(), 40, 100)).append(between(gone.getTransitionAlpha(), 0, 1)).append(gone.getVisibility() == View.VISIBLE)
                .append(between(away.getTransitionAlpha(), 0, 1)).append(away.getParent() != null).append(between(comes.getTransitionAlpha(), 0, 1)).append(' ');
        };
        final Runnable second = () -> {
            b.append(box.getLeft()).append(',').append(box.getTop()).append(' ').append(box.getWidth()).append('x').append(box.getHeight()).append(' ')
                .append(gone.getTransitionAlpha()).append(' ').append(comes.getTransitionAlpha()).append(' ').append(away.getParent()).append("; ");
            // A view that changes the group it is in: seen on its way over the whole of the screen, by a ghost of it.
            final ChangeTransform moved = new ChangeTransform();
            moved.setDuration(1000);
            moved.addListener(told);
            TransitionManager.beginDelayedTransition(root, moved);
            root.removeView(box);
            other.addView(box, at(40, 40, 10, 10));
            box.setRotation(90);
        };
        final Runnable third = () -> b.append(box.getVisibility() == View.INVISIBLE).append(box.getAnimationMatrix() != null).append(redLeftOf(root, 260) > 100).append(' ');
        final Runnable last = () -> {
            b.append(box.getRotation()).append(' ').append(box.getParent() == other).append(' ').append(box.getVisibility()).append(' ').append(redLeftOf(root, 260)).append("; ");
            // Scenes: each with what is to be done as it is entered and left.
            final Scene one = new Scene(root), two = new Scene(root);
            one.setEnterAction(() -> b.append("in1 "));
            one.setExitAction(() -> b.append("out1 "));
            two.setEnterAction(() -> b.append("in2 "));
            TransitionManager.go(one, null);
            TransitionManager.go(two, null);
            d.dismiss();
            then.accept(b.toString().trim());
        };
        h.postDelayed(() ->
            Main.whenever(h, () -> between(box.getLeft(), 40, 160), () -> { first.run();
            Main.whenever(h, over, () -> { second.run();
            Main.whenever(h, () -> box.getVisibility() == View.INVISIBLE && box.getAnimationMatrix() != null, () -> { third.run();
            Main.whenever(h, over, last); }); }); }), 210);
    }
    static final String WANTED = "own 0>200 start truetruetruetruetruetruetrue end 200,100 100x60 1.0 1.0 null; start truetruetrue end 90.0 true 0 0; in1 out1 in2";
}

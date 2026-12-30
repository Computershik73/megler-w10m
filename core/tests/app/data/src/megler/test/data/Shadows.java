package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.Animation;
import android.view.animation.Transformation;
import android.widget.FrameLayout;
import android.widget.PopupWindow;
import java.lang.reflect.Method;

/**
 * What is raised (elevation, translationZ) is drawn in the order of its height and has a shadow, as Android's renderer gives it:
 * views in their groups, RenderNodes between enableZ and disableZ, a dialog's window. Drawn into a node as a window's views are,
 * and that node on a bitmap told to be the screen (megler.Gfx.cvShadows), under the light of a display 200 pixels wide.
 */
final class Shadows {
    private static final int BLUE = 0xFF2040C0, GREEN = 0xFF20A040, WIDTH = 200, HEIGHT = 140;

    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        try {
            light(100);
            view(bad, context);
            order(bad, context);
            cut(bad, context);
            moving(bad, context);
            nodes(bad);
            windows(bad, context);
        } catch (Exception e) {
            Throwable t = e.getCause() != null ? e.getCause() : e;
            bad.append(t).append(" at ").append(t.getStackTrace().length > 0 ? t.getStackTrace()[0] : "?").append("; ");
        } finally {
            // The screen's own again (megler.ViewRoot tells it only where it is another).
            try {
                android.util.DisplayMetrics m = context.getResources().getDisplayMetrics();
                gfx("light", new Class<?>[] { float.class, float.class, float.class, float.class },
                    m.widthPixels / 2f, 0f, 600 * m.density * (Math.min(m.widthPixels, m.heightPixels) / (450 * m.density) + 2) / 3, 800 * m.density);
            } catch (Exception e) {
                bad.append(e);
            }
        }
        return bad.toString();
    }

    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static void gfx(String name, Class<?>[] types, Object... args) throws Exception {
        Method m = Class.forName("megler.Gfx").getDeclaredMethod(name, types);
        m.setAccessible(true);
        m.invoke(null, args);
    }
    private static void light(float x) throws Exception {
        gfx("light", new Class<?>[] { float.class, float.class, float.class, float.class }, x, 0f, 600f, 800f);
    }

    private interface Drawing { void on(RecordingCanvas c); }
    /* What is drawn on a node, on white; with the screen's shadows or, `screen` false, as on any bitmap. */
    private static Bitmap drawn(boolean screen, Drawing d) throws Exception {
        RenderNode n = new RenderNode("shadows");
        n.setPosition(0, 0, WIDTH, HEIGHT);
        n.setClipToBounds(false);
        RecordingCanvas rc = n.beginRecording(WIDTH, HEIGHT);
        try {
            d.on(rc);
        } finally {
            n.endRecording();
        }
        Bitmap b = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        Canvas c = new Canvas(b);
        Method m = Canvas.class.getDeclaredMethod("meglerNative");
        m.setAccessible(true);
        if (screen) gfx("cvShadows", new Class<?>[] { long.class, boolean.class }, m.invoke(c), true);
        m = RenderNode.class.getDeclaredMethod("meglerDraw", Canvas.class);
        m.setAccessible(true);
        m.invoke(n, c);
        return b;
    }
    private static Bitmap drawn(View v) throws Exception { return drawn(true, v::draw); }

    /* How much darker than white. */
    private static int dark(Bitmap b, int x, int y) { return Screen.dark(b, x, y); }
    private static String hex(Bitmap b, int x, int y) { return Screen.hex(b, x, y); }

    private static FrameLayout group(Context context, View... children) {
        FrameLayout g = new FrameLayout(context);
        g.setBackgroundColor(Color.WHITE);
        for (View v : children) g.addView(v);
        g.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        g.layout(0, 0, WIDTH, HEIGHT);
        return g;
    }
    private static View card(Context context, int color, int x, int y, int w, int h, float z) {
        View v = new View(context);
        v.setBackground(new ColorDrawable(color));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h);
        p.leftMargin = x;
        p.topMargin = y;
        v.setLayoutParams(p);
        v.setElevation(z);
        return v;
    }

    private static void view(StringBuilder bad, Context context) throws Exception {
        View card = card(context, BLUE, 60, 40, 80, 50, 16);
        FrameLayout group = group(context, card);
        Bitmap b = drawn(group);
        int below = dark(b, 100, 94), above = dark(b, 100, 35), left = dark(b, 55, 65), right = dark(b, 144, 65);
        is(bad, "a card 16 high: darker below than above it, alike on both sides, itself as it is, nothing far off",
            "true true true ff2040c0 ffffffff", (below > above + 2) + " " + (above > 0) + " " + (Math.abs(left - right) <= 1 && left > 4) + " " + hex(b, 61, 41) + " " + hex(b, 100, 139));
        is(bad, "drawn on a bitmap, as an app draws a view on one", "ffffffff ffffffff", at(drawn(false, group::draw), 100, 94) + " " + at(software(group), 100, 94));
        card.setAlpha(0.5f);
        int half = dark(drawn(group), 100, 94);
        is(bad, "half as opaque, half as dark", true, Math.abs(2 * half - below) <= 3 && half > 0);
        card.setAlpha(1);
        card.setVisibility(View.INVISIBLE);
        is(bad, "not to be seen, no shadow", "ffffffff", at(drawn(group), 100, 94));
        card.setVisibility(View.VISIBLE);
        card.setElevation(0);
        is(bad, "on the ground, none", "ffffffff", at(drawn(group), 100, 94));
        // Raised with nothing else changed: its list, recorded without an outline, stays good.
        card.setElevation(16);
        is(bad, "raised again", below, dark(drawn(group), 100, 94));
        card.setElevation(6);
        card.setTranslationZ(10);
        is(bad, "raised by its translationZ", "16.0 " + below, card.getZ() + " " + dark(drawn(group), 100, 94));
        card.setTranslationZ(-6);
        is(bad, "and lowered by it", "0.0 ffffffff", card.getZ() + " " + at(drawn(group), 100, 94));
        card.setTranslationZ(10);
        card.setOutlineProvider(null);
        is(bad, "without an outline, none", "ffffffff", at(drawn(group), 100, 94));
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), 20); }
        });
        // (It says nothing of how opaque it is: a view's outline is, until its provider says otherwise.)
        b = drawn(group);
        // (Drawn from a picture of another size, whose nearest pixel the tests' drawing takes.)
        int round = dark(b, 100, 94);
        is(bad, "with round corners, as dark under its middle: " + round + " and " + below, true, Math.abs(round - below) <= 4);
        is(bad, "its colours at first", "ff000000 ff000000", Integer.toHexString(card.getOutlineAmbientShadowColor()) + " " + Integer.toHexString(card.getOutlineSpotShadowColor()));
        card.setOutlineSpotShadowColor(Color.RED);
        b = drawn(group);
        is(bad, "a red one", "ffff0000 true", Integer.toHexString(card.getOutlineSpotShadowColor()) + " " + (Color.red(b.getPixel(100, 94)) > Color.green(b.getPixel(100, 94)) + 8));
        // A view that is no View's list but a group with children: its children are over its shadow, and it over what is before it.
        FrameLayout inner = new FrameLayout(context);
        inner.setLayoutParams(card.getLayoutParams());
        inner.setBackgroundColor(GREEN);
        inner.setElevation(16);
        inner.addView(card(context, BLUE, 10, 10, 20, 20, 0));
        b = drawn(group(context, card(context, BLUE, 0, 0, WIDTH, 60, 0), inner));
        is(bad, "a group raised", "ff2040c0 ff20a040 true", hex(b, 75, 55) + " " + hex(b, 65, 45) + " " + (Color.blue(b.getPixel(57, 50)) < 0xC0 - 4));
    }
    private static String at(Bitmap b, int x, int y) { return hex(b, x, y); }
    private static Bitmap software(View v) {
        Bitmap b = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        v.draw(new Canvas(b));
        return b;
    }

    /* Who lies over whom, and whose shadow on whom. */
    private static void order(StringBuilder bad, Context context) throws Exception {
        Bitmap b = drawn(group(context, card(context, BLUE, 40, 40, 60, 50, 8), card(context, GREEN, 80, 40, 60, 50, 0), card(context, Color.RED, 60, 60, 60, 50, 4)));
        is(bad, "the higher over the lower, whichever came first", "ff2040c0 ff2040c0 ffff0000", hex(b, 90, 50) + " " + hex(b, 90, 70) + " " + hex(b, 110, 80));
        b = drawn(group(context, card(context, BLUE, 40, 40, 60, 50, 8), card(context, GREEN, 80, 40, 60, 50, 8)));
        is(bad, "two of one height in their order, and no shadow of the second on the first", "ff20a040 ff2040c0", hex(b, 90, 50) + " " + hex(b, 78, 60));
        b = drawn(group(context, card(context, BLUE, 40, 40, 60, 50, 8), card(context, GREEN, 80, 40, 60, 50, 9)));
        is(bad, "one higher throws its own on it", true, Color.blue(b.getPixel(78, 60)) < 0xC0 - 3);
        View under = card(context, GREEN, 60, 40, 60, 50, 0);
        under.setTranslationZ(-3);
        b = drawn(group(context, card(context, BLUE, 40, 40, 60, 50, 0), under));
        is(bad, "one below the ground is drawn first, without a shadow", "ff2040c0 ff20a040 ffffffff", hex(b, 90, 50) + " " + hex(b, 110, 50) + " " + hex(b, 110, 94));
        // A group that ends the section around each raised child itself, as React Native's do (ReactViewGroup.drawChild): what comes after such a child lies on it, and
        // each has its shadow. (A bar's background with an elevation came over the bar's own texts, issue #172.)
        final FrameLayout ends = new FrameLayout(context) {
            @Override protected boolean drawChild(Canvas c, View child, long time) {
                final boolean high = child.getElevation() > 0;
                if (high) c.enableZ();
                final boolean more = super.drawChild(c, child, time);
                if (high) c.disableZ();
                return more;
            }
        };
        ends.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        ends.addView(card(context, BLUE, 40, 40, 60, 50, 8));
        ends.addView(card(context, GREEN, 80, 40, 60, 50, 0));
        ends.addView(card(context, Color.RED, 60, 60, 60, 50, 4));
        ends.addView(card(context, BLUE, 110, 100, 20, 20, 0));
        b = drawn(group(context, ends));
        is(bad, "a group that ends the section after each: in their order, each with its shadow", "ff20a040 ffff0000 ff2040c0 true true",
            hex(b, 90, 50) + " " + hex(b, 90, 70) + " " + hex(b, 115, 105) + " " + (dark(b, 50, 94) > 4) + " " + (dark(b, 70, 111) > 1));
        // One drawn straight into its parent's canvas, whose section is open, begins and ends one of its own: the parent's raised child still waits for the parent's.
        final View own = new View(context) {
            @Override protected void onDraw(Canvas c) {
                c.enableZ();
                c.disableZ();
            }
        };
        own.setLayoutParams(new FrameLayout.LayoutParams(20, 20));
        own.setWillNotDraw(false);
        b = drawn(group(context, card(context, BLUE, 40, 40, 60, 50, 8), own, card(context, GREEN, 80, 40, 60, 50, 0)));
        is(bad, "a child's own section is none of its group's", "ff2040c0", hex(b, 90, 50));
        // (And a list whose app forgot to end one.)
        b = drawn(true, c -> { c.enableZ(); c.drawRenderNode(node(BLUE, 40, 40, 60, 50, 16)); });
        is(bad, "a section nobody ends ends with the list", "ff2040c0 true", hex(b, 70, 60) + " " + (dark(b, 70, 94) > 4));
    }

    /* What a shadow is cut to: the group's padding, what clips the group, the view's own clip bounds. */
    private static void cut(StringBuilder bad, Context context) throws Exception {
        View card = card(context, BLUE, 60, 20, 80, 30, 16);
        FrameLayout inner = new FrameLayout(context);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(WIDTH, 50);
        inner.setLayoutParams(p);
        inner.addView(card);
        FrameLayout outer = group(context, inner);
        is(bad, "cut at a group whose parent clips its children", "ffffffff true", at(drawn(outer), 100, 54) + " " + (dark(drawn(outer), 56, 40) > 0));
        outer.setClipChildren(false);
        is(bad, "beyond a group whose parent does not", true, dark(drawn(outer), 100, 54) > 4);
        inner.setPadding(0, 0, 0, 4);
        is(bad, "cut at a group's padding", "ffffffff", at(drawn(group(context, detach(inner))), 100, 54));
        inner.setClipToPadding(false);
        FrameLayout again = group(context, detach(inner));
        again.setClipChildren(false);
        is(bad, "not where the group does not clip to it", true, dark(drawn(again), 100, 54) > 4);
        card = card(context, BLUE, 60, 40, 80, 50, 16);
        FrameLayout group = group(context, card);
        card.setClipBounds(new Rect(0, 0, 40, 50));
        Bitmap b = drawn(group);
        is(bad, "of what its clip bounds leave of it", "true ffffffff ffffffff", (dark(b, 80, 94) > 4) + " " + hex(b, 128, 65) + " " + hex(b, 135, 94));
    }
    private static View detach(View v) {
        ((ViewGroup) v.getParent()).removeView(v);
        return v;
    }

    /* An animation that moves the view takes its shadow along. */
    private static void moving(StringBuilder bad, Context context) throws Exception {
        View card = card(context, BLUE, 20, 40, 60, 50, 16);
        FrameLayout group = group(context, card);
        Animation away = new Animation() {
            @Override protected void applyTransformation(float t, Transformation tx) {
                tx.getMatrix().setTranslate(90, 0);
                tx.setAlpha(1);
            }
        };
        away.setDuration(100000);
        away.setFillEnabled(true);
        away.setFillBefore(true);
        away.setStartTime(Animation.START_ON_FIRST_FRAME);
        card.setAnimation(away);
        Bitmap b = drawn(group);
        is(bad, "a card moved by its animation, and its shadow with it", "ffffffff ff2040c0 ffffffff true", hex(b, 50, 60) + " " + hex(b, 140, 60) + " " + hex(b, 40, 94) + " " + (dark(b, 140, 94) > 4));
        card.clearAnimation();
        card.setTranslationX(90);
        b = drawn(group);
        is(bad, "and one moved by its translation", "ffffffff ff2040c0 ffffffff true", hex(b, 50, 60) + " " + hex(b, 140, 60) + " " + hex(b, 40, 94) + " " + (dark(b, 140, 94) > 4));
    }

    private static RenderNode node(int color, int x, int y, int w, int h, float z) {
        RenderNode n = new RenderNode("card");
        n.setPosition(x, y, x + w, y + h);
        RecordingCanvas c = n.beginRecording(w, h);
        c.drawColor(color);
        n.endRecording();
        Outline o = new Outline();
        o.setRect(0, 0, w, h);
        o.setAlpha(1);
        n.setOutline(o);
        n.setElevation(z);
        return n;
    }
    private static void nodes(StringBuilder bad) throws Exception {
        RenderNode high = node(BLUE, 40, 40, 60, 50, 16), low = node(GREEN, 80, 40, 60, 50, 0);
        is(bad, "a node's height, set again and as it is", "true false 16.0 true", node(BLUE, 0, 0, 9, 9, 0).setElevation(3) + " " + high.setElevation(16) + " " + high.getElevation() + " " + high.hasShadow());
        is(bad, "a flat one has no shadow", false, low.hasShadow());
        RenderNode bare = node(BLUE, 40, 40, 60, 50, 16);
        bare.setOutline(null);
        is(bad, "nor one without an outline", false, bare.hasShadow());
        Bitmap b = drawn(true, c -> { c.drawRenderNode(high); c.drawRenderNode(low); });
        is(bad, "outside a section in their order, without a shadow", "ff20a040 ffffffff", hex(b, 90, 60) + " " + hex(b, 70, 94));
        b = drawn(true, c -> { c.enableZ(); c.drawRenderNode(high); c.drawRenderNode(low); c.disableZ(); });
        is(bad, "in one by their height, with it", "ff2040c0 true", hex(b, 90, 60) + " " + (dark(b, 70, 94) > 4));
        b = drawn(true, c -> { c.enableZ(); c.save(); c.translate(60, 0); c.drawRenderNode(high); c.restore(); c.drawRenderNode(low); c.disableZ(); });
        is(bad, "where the canvas was as it was given", "ff2040c0 ffffffff true", hex(b, 150, 60) + " " + hex(b, 50, 60) + " " + (dark(b, 150, 94) > 4));
    }

    /* A window stands as high as its theme or its app says, and has the room for its shadow. */
    private static void windows(StringBuilder bad, Context context) {
        Dialog d = new Dialog(context, android.R.style.Theme_Material_Dialog);
        float dp = context.getResources().getDisplayMetrics().density;
        is(bad, "a dialog's window by its theme", 16 * dp, d.getWindow().getDecorView().getElevation());
        d.getWindow().setElevation(5);
        WindowManager.LayoutParams p = d.getWindow().getAttributes();
        Object insets;
        try {
            insets = WindowManager.LayoutParams.class.getField("surfaceInsets").get(p);
        } catch (ReflectiveOperationException e) {
            insets = e;
        }
        is(bad, "by its app", "5.0 " + new Rect(10, 10, 10, 10), d.getWindow().getDecorView().getElevation() + " " + insets);
        is(bad, "an activity's", "0.0", String.valueOf(((Activity) context).getWindow().getDecorView().getElevation()));
    }

    /*
     * And on the screen itself, over a white page: a dialog's and a popup's shadows are there as long as they are, and go with them. Then
     * the check of the dimming (Dims), which looks at the same places.
     */
    static void start(Activity a) {
        final FrameLayout content = a.findViewById(android.R.id.content);
        final View page = new View(a);
        page.setBackgroundColor(Color.WHITE);
        content.addView(page, new FrameLayout.LayoutParams(-1, -1));
        final Dialog d = new Dialog(a, android.R.style.Theme_Material_Light_Dialog);
        final Window w = d.getWindow();
        final int[] was = new int[1];
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(new View(a));
        final PopupWindow p = new PopupWindow(new View(a), 200, 100);
        p.setBackgroundDrawable(new ColorDrawable(GREEN));
        p.setElevation(8);
        final Screen screen = new Screen("window-shadow", new int[] { 200, 195 }, new int[] { 200, 250 }, new int[] { 200, 301 }, new int[] { 200, 304 }, new int[] { 200, 360 }, new int[] { 95, 250 });
        final Screen.Seen bare = s -> hex(s, 200, 304).equals("ffffffff") && hex(s, 200, 250).equals("ffffffff") && hex(s, 95, 250).equals("ffffffff") && hex(s, 200, 195).equals("ffffffff");
        screen.until("a white page", bare, () -> {
            w.setBackgroundDrawable(new ColorDrawable(BLUE));
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            place(w, 100, 200);
            d.show();
            screen.until("a dialog with its shadow round it", s -> hex(s, 200, 250).equals("ff2040c0") && dark(s, 200, 304) > dark(s, 200, 195) && dark(s, 200, 195) > 0 && dark(s, 95, 250) > 4
                    && hex(s, 200, 360).equals("ffffffff"), () -> {
                was[0] = dark(Screen.now(), 200, 304);
                w.setElevation(3);
                screen.until("a dialog brought nearer to the page", s -> hex(s, 200, 250).equals("ff2040c0") && dark(s, 200, 304) < was[0] / 2 && dark(s, 200, 301) > 0, () -> {
                    d.dismiss();
                    screen.until("the page once it is gone", bare, () -> {
                        p.showAtLocation(content, Gravity.TOP | Gravity.LEFT, 100, 200);
                        screen.until("a popup with its shadow", s -> hex(s, 200, 250).equals("ff20a040") && dark(s, 200, 304) > 4, () -> {
                            p.dismiss();
                            screen.until("the page once that is gone", bare, () -> {
                                screen.done();
                                Dims.start(a, page);
                            });
                        });
                    });
                });
            });
        });
    }
    /** A dialog's window of 200 by 100 at a place of the screen. */
    static void place(Window w, int x, int y) {
        w.setLayout(200, 100);
        w.setGravity(Gravity.TOP | Gravity.LEFT);
        WindowManager.LayoutParams at = w.getAttributes();
        at.x = x;
        at.y = y;
        w.setAttributes(at);
    }
}

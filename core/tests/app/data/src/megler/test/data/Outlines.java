package megler.test.data;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ScaleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;

/** Outlines, as Android's classes give them: what a view casts its shadow by, and what is cut to it. */
final class Outlines {
    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        shapes(bad);
        drawables(bad, context);
        views(bad, context);
        nodes(bad);
        return bad.toString();
    }

    /* The outline in words: none, a rectangle and its corners, or a path's box; then its alpha of 255. */
    static String say(Outline o) {
        String alpha = " " + Math.round(o.getAlpha() * 255);
        Rect r = new Rect();
        if (o.isEmpty()) return "none" + alpha;
        if (o.getRect(r)) return r.left + "," + r.top + "-" + r.right + "," + r.bottom + (o.getRadius() == 0 ? "" : " r" + o.getRadius()) + alpha;
        RectF b = new RectF();
        try {
            ((Path) Outline.class.getField("mPath").get(o)).computeBounds(b, true);
        } catch (ReflectiveOperationException e) {
            return e.toString();
        }
        return "path " + Math.round(b.left) + "," + Math.round(b.top) + "-" + Math.round(b.right) + "," + Math.round(b.bottom) + alpha;
    }
    private static String of(Drawable d) { return of(d, 100, 40); }
    private static String of(Drawable d, int w, int h) {
        d.setBounds(0, 0, w, h);
        Outline o = new Outline();
        d.getOutline(o);
        return say(o);
    }

    private static void shapes(StringBuilder bad) {
        Outline o = new Outline();
        Animations.is(bad, "a new outline", "none 0 false true true", say(o) + " " + o.getRect(new Rect()) + " " + (o.getRadius() < 0) + " " + o.canClip());
        o.setAlpha(1);
        o.setRoundRect(1, 2, 30, 40, 7);
        Animations.is(bad, "a rectangle with corners", "1,2-30,40 r7.0 255", say(o));
        Outline copy = new Outline(o);
        o.offset(10, 20);
        Animations.is(bad, "moved, and its copy not", "11,22-40,60 r7.0 255, 1,2-30,40 r7.0 255", say(o) + ", " + say(copy));
        o.setRect(5, 5, 5, 9);
        Animations.is(bad, "a rectangle of no width", "none 255", say(o));
        o.setOval(0, 0, 40, 40);
        Animations.is(bad, "a circle", "0,0-40,40 r20.0 255", say(o));
        o.setOval(0, 0, 60, 40);
        Animations.is(bad, "an oval", "path 0,0-60,40 255 false true", say(o) + " " + o.getRect(new Rect()) + " " + (o.getRadius() < 0));
        o.setOval(0, 0, 60, 0);
        Animations.is(bad, "an oval of no height", "none 255", say(o));
        Path p = new Path();
        p.moveTo(0, 0);
        p.lineTo(50, 0);
        p.lineTo(0, 30);
        p.close();
        o.setConvexPath(p);
        copy.set(o);
        p.lineTo(500, 500);
        Animations.is(bad, "a path is copied", "path 0,0-50,30 255, path 0,0-50,30 255", say(o) + ", " + say(copy));
        o.offset(3, 4);
        Animations.is(bad, "a path moved, and its copy not", "path 3,4-53,34 255, path 0,0-50,30 255", say(o) + ", " + say(copy));
        o.setConvexPath(new Path());
        Animations.is(bad, "a path with nothing in it", "none 255", say(o));
        copy.setRect(new Rect(0, 0, 8, 9));
        Animations.is(bad, "a rectangle after a path", "0,0-8,9 255", say(copy));
        copy.setEmpty();
        Animations.is(bad, "emptied", "none 255", say(copy));
    }

    private static GradientDrawable shape(int kind, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(kind);
        if (color != 0) g.setColor(color);
        return g;
    }
    private static void drawables(StringBuilder bad, Context c) {
        ColorDrawable half = new ColorDrawable(0x80FF0000);
        Animations.is(bad, "a colour's", "0,0-100,40 128", of(half));

        Bitmap b = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888);
        b.setDensity(c.getResources().getDisplayMetrics().densityDpi);
        BitmapDrawable picture = new BitmapDrawable(c.getResources(), b);
        picture.setGravity(Gravity.CENTER);
        Animations.is(bad, "a picture's, seen through", "40,15-60,25 0", of(picture));
        b.setHasAlpha(false);
        picture.setAlpha(200);
        Animations.is(bad, "a picture's", "40,15-60,25 200", of(picture));
        picture.setTileModeX(Shader.TileMode.REPEAT);
        Animations.is(bad, "a tiled picture's", "0,0-100,40 200", of(picture));

        GradientDrawable g = shape(GradientDrawable.RECTANGLE, 0);
        Animations.is(bad, "a shape without a colour", "0,0-100,40 0", of(g));
        g.setCornerRadius(100);
        g.setColor(0xFF112233);
        Animations.is(bad, "a shape with large corners", "0,0-100,40 r20.0 255", of(g));
        g.setAlpha(128);
        Animations.is(bad, "a shape made translucent", "0,0-100,40 r20.0 128", of(g));
        g.setAlpha(255);
        g.setColor(0x80112233);
        Animations.is(bad, "a translucent colour", "0,0-100,40 r20.0 128", of(g));
        g.setStroke(4, 0xFF000000);
        Animations.is(bad, "with a line of another alpha", "0,0-100,40 r20.0 0", of(g));
        g.setStroke(4, 0x80000000);
        Animations.is(bad, "with a line of the same", "0,0-100,40 r20.0 128", of(g));
        g.setCornerRadii(new float[] { 10, 10, 10, 10, 0, 0, 0, 0 });
        Animations.is(bad, "corners each its own", "path 2,2-98,38 128", of(g));
        GradientDrawable shaded = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xFF000000, 0xFFFFFFFF });
        Animations.is(bad, "a gradient", "0,0-100,40 255", of(shaded));
        shaded.setColors(new int[] { 0xFF000000, 0x00FFFFFF });
        Animations.is(bad, "a gradient into nothing", "0,0-100,40 0", of(shaded));
        Animations.is(bad, "an oval shape", "path 0,0-100,40 255", of(shape(GradientDrawable.OVAL, 0xFF000000)));
        Animations.is(bad, "a round shape", "0,0-40,40 r20.0 255", of(shape(GradientDrawable.OVAL, 0xFF000000), 40, 40));
        Animations.is(bad, "a line without a width", "0,19-100,21 255", of(shape(GradientDrawable.LINE, 0xFF000000)));
        GradientDrawable line = shape(GradientDrawable.LINE, 0xFF000000);
        line.setStroke(4, 0xFF000000);
        Animations.is(bad, "a line", "0,18-100,22 255", of(line));
        Drawable ring = shape(GradientDrawable.RING, 0xFF000000);
        Animations.is(bad, "a ring", "none 255", of(ring));

        Animations.is(bad, "layers", "0,0-100,40 128", of(new LayerDrawable(new Drawable[] { ring, half, picture })));
        GradientDrawable round = shape(GradientDrawable.RECTANGLE, 0xFF000000);
        round.setCornerRadius(6);
        ColorStateList white = ColorStateList.valueOf(0xFFFFFFFF);
        Animations.is(bad, "a ripple's content", "0,0-100,40 r6.0 255", of(new RippleDrawable(white, round, new ColorDrawable(0xFFFFFFFF))));
        Animations.is(bad, "a ripple of a mask alone", "none 0", of(new RippleDrawable(white, null, new ColorDrawable(0xFFFFFFFF))));
        Animations.is(bad, "an inset", "5,5-95,35 r6.0 255", of(new InsetDrawable(round, 5)));
        Animations.is(bad, "cut", "0,0-100,40 r6.0 255", of(new ClipDrawable(round, Gravity.LEFT, ClipDrawable.HORIZONTAL)));
        ScaleDrawable scaled = new ScaleDrawable(round, Gravity.CENTER, 0.5f, 0.5f);
        scaled.setLevel(10000);
        Animations.is(bad, "scaled", "0,0-100,40 r6.0 255", of(scaled));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, half);
        states.addState(new int[0], round);
        Animations.is(bad, "a selector", "0,0-100,40 r6.0 255", of(states));
        states.setState(new int[] { android.R.attr.state_pressed });
        Animations.is(bad, "a selector, pressed", "0,0-100,40 128", of(states));
        Animations.is(bad, "an icon", "path 0,0-60,60", of(new AdaptiveIconDrawable(new ColorDrawable(0xFF00FF00), null), 60, 60).substring(0, 14));
    }

    private static void views(StringBuilder bad, Context c) {
        View v = new View(c);
        v.layout(10, 20, 110, 60);
        v.setPadding(1, 2, 3, 4);
        Outline o = new Outline();
        o.setAlpha(1);
        ViewOutlineProvider.BACKGROUND.getOutline(v, o);
        Animations.is(bad, "a view without a background", "0,0-100,40 0", say(o));
        o.setAlpha(1);
        ViewOutlineProvider.BOUNDS.getOutline(v, o);
        Animations.is(bad, "a view's bounds", "0,0-100,40 255", say(o));
        ViewOutlineProvider.PADDED_BOUNDS.getOutline(v, o);
        Animations.is(bad, "less its padding", "1,2-97,36 255", say(o));
    }

    /* What of a node 20 pixels wide, wholly red, is drawn: the middle, and the corner. */
    private static String drawn(Outline o, boolean clip) {
        RenderNode n = new RenderNode("outlines");
        n.setPosition(0, 0, 20, 20);
        n.beginRecording(20, 20).drawColor(0xFFFF0000);
        n.endRecording();
        n.setOutline(o);
        n.setClipToOutline(clip);
        Bitmap b = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawRenderNode(n);
        return Integer.toHexString(b.getPixel(10, 10)) + " " + Integer.toHexString(b.getPixel(0, 0));
    }
    private static void nodes(StringBuilder bad) {
        Outline o = new Outline();
        Animations.is(bad, "a node cut to no outline", "ffff0000 ffff0000", drawn(null, true));
        Animations.is(bad, "a node cut to an outline of nothing", "0 0", drawn(o, true));
        Animations.is(bad, "a node with an outline of nothing", "ffff0000 ffff0000", drawn(o, false));
        o.setRect(5, 5, 15, 15);
        Animations.is(bad, "a node cut to a rectangle", "ffff0000 0", drawn(o, true));
        o.setOval(2, 5, 18, 15);
        Animations.is(bad, "a node cut to an oval", "ffff0000 0", drawn(o, true));
    }
}

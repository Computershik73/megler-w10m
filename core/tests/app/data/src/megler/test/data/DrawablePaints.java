package megler.test.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Xfermode;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.NinePatchDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RectShape;
import android.view.Gravity;
import android.view.View;

/**
 * Drawables that draw with a paint an app can have (getPaint): what the app puts on that paint stays there and is drawn with, whatever tint the
 * drawable has; and what changes a drawable has it drawn again.
 */
final class DrawablePaints {
    private static final int RED = 0xFFFF0000, GREEN = 0xFF00FF00, BLUE = 0xFF0000FF;

    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        try {
            filters(bad, "a bitmap's", bitmap(context), p -> ((BitmapDrawable) p).getPaint());
            filters(bad, "a nine-patch's", context.getDrawable(R.drawable.nine).mutate(), p -> ((NinePatchDrawable) p).getPaint());
            filters(bad, "a shape's", shape(), p -> ((ShapeDrawable) p).getPaint());
            redrawn(bad, context);
            modes(bad, context);
            tiles(bad, context);
            shapes(bad, context);
        } catch (Exception e) {
            bad.append(e).append(" at ").append(e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "?").append("; ");
        }
        return bad.toString();
    }

    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static String hex(int c) { return Integer.toHexString(c); }

    /* 24 x 20, its left half red and the right one blue, without alpha. */
    private static BitmapDrawable bitmap(Context context) {
        Bitmap b = Bitmap.createBitmap(24, 20, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawColor(BLUE);
        for (int y = 0; y < 20; y++) for (int x = 0; x < 12; x++) b.setPixel(x, y, RED);
        b.setHasAlpha(false);
        b.setDensity(context.getResources().getDisplayMetrics().densityDpi);
        return new BitmapDrawable(context.getResources(), b);
    }
    private static ShapeDrawable shape() {
        ShapeDrawable s = new ShapeDrawable(new RectShape());
        s.getPaint().setColor(RED);
        return s;
    }
    private static Bitmap drawn(Drawable d, int under) {
        Bitmap on = Bitmap.createBitmap(24, 20, Bitmap.Config.ARGB_8888);
        on.eraseColor(under);
        d.setBounds(0, 0, 24, 20);
        d.draw(new Canvas(on));
        return on;
    }
    private static String seen(Drawable d) { return hex(drawn(d, 0).getPixel(7, 10)); }

    private interface PaintOf { Paint of(Drawable d); }
    private static void filters(StringBuilder bad, String whose, Drawable d, PaintOf paint) {
        Paint p = paint.of(d);
        ColorFilter f = new PorterDuffColorFilter(GREEN, PorterDuff.Mode.SRC_IN);
        p.setColorFilter(f);
        is(bad, whose + " filter put on its paint", hex(GREEN) + " " + hex(GREEN) + " true true", seen(d) + " " + seen(d) + " " + (p.getColorFilter() == f) + " " + (d.getColorFilter() == f));
        d.setTint(BLUE);
        is(bad, whose + " filter and a tint", hex(GREEN), seen(d));
        p.setColorFilter(null);
        is(bad, whose + " tint alone", hex(BLUE) + " null", seen(d) + " " + p.getColorFilter());
        d.setColorFilter(f);
        is(bad, whose + " own filter", hex(GREEN) + " true", seen(d) + " " + (p.getColorFilter() == f));
        d.clearColorFilter();
        is(bad, whose + " tint again", hex(BLUE) + " null", seen(d) + " " + d.getColorFilter());
        d.setTintList(null);
    }

    /* What asks for a new drawing, each once. */
    private static void redrawn(StringBuilder bad, Context context) throws Exception {
        final int[] redrawn = { 0 };
        final Drawable.Callback callback = new Drawable.Callback() {
            @Override public void invalidateDrawable(Drawable who) { redrawn[0]++; }
            @Override public void scheduleDrawable(Drawable who, Runnable what, long when) {}
            @Override public void unscheduleDrawable(Drawable who, Runnable what) {}
        };
        BitmapDrawable b = bitmap(context);
        ShapeDrawable s = shape();
        GradientDrawable g = new GradientDrawable();
        NinePatchDrawable n = (NinePatchDrawable) context.getDrawable(R.drawable.nine).mutate();
        for (Drawable d : new Drawable[] { b, s, g, n }) d.setCallback(callback);
        ColorFilter f = new PorterDuffColorFilter(GREEN, PorterDuff.Mode.SRC_IN);
        StringBuilder count = new StringBuilder();
        Runnable[] all = {
            () -> b.setColorFilter(f), () -> b.setAntiAlias(true), () -> b.setFilterBitmap(false), () -> b.setDither(false), () -> b.setMipMap(true), () -> b.setAutoMirrored(true),
            () -> b.setTileModeX(Shader.TileMode.REPEAT), () -> s.setColorFilter(f), () -> s.setPadding(1, 2, 3, 4), () -> s.setIntrinsicWidth(9), () -> s.setIntrinsicHeight(8),
            () -> s.setDither(true), () -> g.setColorFilter(f), () -> n.setColorFilter(f),
        };
        for (Runnable r : all) {
            redrawn[0] = 0;
            r.run();
            count.append(redrawn[0]).append(' ');
        }
        is(bad, "what is drawn again", "1 1 1 1 1 1 1 1 1 1 1 1 1 1 ", count);
        is(bad, "what a bitmap's drawable keeps", "true false true true", b.hasAntiAlias() + " " + b.isFilterBitmap() + " " + b.hasMipMap() + " " + b.isAutoMirrored());
    }

    private static void modes(StringBuilder bad, Context context) throws Exception {
        BitmapDrawable b = bitmap(context);
        BitmapDrawable.class.getMethod("setXfermode", Xfermode.class).invoke(b, new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        is(bad, "a bitmap that takes away", "0", hex(drawn(b, GREEN).getPixel(7, 10)));
        is(bad, "a copy of it", "0", hex(drawn(b.getConstantState().newDrawable(), GREEN).getPixel(7, 10)));
        BitmapDrawable m = bitmap(context);
        is(bad, "how opaque a bitmap is", PixelFormat.OPAQUE, m.getOpacity());
        m.setGravity(Gravity.CENTER);
        is(bad, "how opaque one is that does not fill its place", PixelFormat.TRANSLUCENT, m.getOpacity());
        m.setGravity(Gravity.FILL);
        m.setAutoMirrored(true);
        is(bad, "a bitmap from left to right", hex(RED), seen(m));
        m.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        is(bad, "a bitmap from right to left", hex(BLUE), seen(m));
        is(bad, "a copy of one that is mirrored", true, m.getConstantState().newDrawable().isAutoMirrored());
    }

    private static void tiles(StringBuilder bad, Context context) {
        BitmapDrawable b = bitmap(context);
        int density = context.getResources().getDisplayMetrics().densityDpi;
        b.getBitmap().setDensity(2 * density);
        b.setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.MIRROR);
        BitmapDrawable copy = (BitmapDrawable) b.getConstantState().newDrawable(context.getResources());
        Matrix m = new Matrix();
        float[] v = new float[9];
        for (BitmapDrawable d : new BitmapDrawable[] { b, copy }) {
            drawn(d, 0);
            Shader s = d.getPaint().getShader();
            boolean local = s != null && s.getLocalMatrix(m);
            m.getValues(v);
            is(bad, d == b ? "tiles of another density" : "a copy's tiles", "true true 0.5 0.5", (s instanceof BitmapShader) + " " + local + " " + v[0] + " " + v[4]);
        }
        b.setTileModeXY(null, null);
        is(bad, "a bitmap no longer in tiles", hex(RED) + " null", seen(b) + " " + b.getPaint().getShader());
        b.getPaint().setShader(new LinearGradient(0, 0, 24, 0, GREEN, GREEN, Shader.TileMode.CLAMP));
        is(bad, "a shader put on a bitmap's paint", hex(GREEN), seen(b));
    }

    private static void shapes(StringBuilder bad, Context context) {
        ShapeDrawable s = shape();
        Rect p = new Rect(4, 3, 2, 1), got = new Rect();
        s.setPadding(p);
        p.set(9, 9, 9, 9);
        is(bad, "a shape's padding", "true 4,3,2,1", s.getPadding(got) + " " + got.left + "," + got.top + "," + got.right + "," + got.bottom);
        s.setPadding(0, 0, 0, 0);
        is(bad, "a shape without padding", false, s.getPadding(got));
        View v = new View(context);
        v.setPadding(5, 6, 7, 8);
        v.setBackground(s);
        is(bad, "a view's padding with it behind", "5,6,7,8", v.getPaddingLeft() + "," + v.getPaddingTop() + "," + v.getPaddingRight() + "," + v.getPaddingBottom());
        final int[] times = { 0 };
        ShapeDrawable clear = new ShapeDrawable(new RectShape()) {
            @Override protected void onDraw(android.graphics.drawable.shapes.Shape shape, Canvas canvas, Paint paint) { times[0]++; }
        };
        clear.setAlpha(0);
        drawn(clear, 0);
        clear.setAlpha(1); // (of 256: still nothing of the paint's 255)
        drawn(clear, 0);
        clear.setAlpha(2);
        drawn(clear, 0);
        is(bad, "a shape one sees through is not drawn", 1, times[0]);
    }
}

package megler.test.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.lang.reflect.Method;

/** Colour filters that are a matrix: pictures in grey, inverted, dimmed or washed out, by a paint, a drawable, a layer and a view's layer. */
final class ColorFilters {
    private static final int RED = 0xFFE06020, GREEN = 0xFF20C060, HALF = 0x804080C0;
    private static final float[] INVERT = { -1, 0, 0, 0, 255, 0, -1, 0, 0, 255, 0, 0, -1, 0, 255, 0, 0, 0, 1, 0 };

    static String all(Context context) throws Exception {
        StringBuilder bad = new StringBuilder();
        modes(bad);
        arithmetic(bad);
        pictures(bad);
        paints(bad);
        layers(bad, context);
        return bad.toString();
    }

    private static ColorMatrixColorFilter grey() {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        return new ColorMatrixColorFilter(m);
    }

    /* A colour through a matrix as ColorMatrix's own description has it. */
    private static int through(float[] m, int c) {
        float[] in = { Color.red(c), Color.green(c), Color.blue(c), Color.alpha(c) };
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            float v = m[5 * i] * in[0] + m[5 * i + 1] * in[1] + m[5 * i + 2] * in[2] + m[5 * i + 3] * in[3] + m[5 * i + 4];
            out[i] = Math.round(Math.max(0, Math.min(255, v)));
        }
        return Color.argb(out[3], out[0], out[1], out[2]);
    }

    private static int greyOf(int c) {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        return through(m.getArray(), c);
    }

    /* A pixel that was asked to be `want`, to a step or two of rounding. */
    static void is(StringBuilder bad, String what, int want, int got) {
        int slack = want >>> 24 == 255 || want == 0 ? 1 : 3;
        for (int shift = 0; shift < 32; shift += 8)
            if (Math.abs((want >> shift & 255) - (got >> shift & 255)) > slack) {
                bad.append(what).append(": ").append(Integer.toHexString(got)).append(", not ").append(Integer.toHexString(want)).append("; ");
                return;
            }
    }

    private static void numbers(StringBuilder bad, String what, ColorMatrix m, float... want) {
        float[] a = m.getArray();
        for (int i = 0; i < 20; i++)
            if (Math.abs(a[i] - want[i]) > 0.001f) {
                bad.append(what).append(": number ").append(i).append(" is ").append(a[i]).append(", not ").append(want[i]).append("; ");
                return;
            }
    }

    private static void arithmetic(StringBuilder bad) {
        ColorMatrix m = new ColorMatrix(), n = new ColorMatrix(INVERT), scale = new ColorMatrix();
        m.setRotate(0, 90);
        numbers(bad, "turned about red", m, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, -1, 0, 0, 0, 0, 0, 0, 1, 0);
        m.setRotate(1, 90);
        numbers(bad, "turned about green", m, 0, 0, -1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0);
        m.setRotate(2, 90);
        numbers(bad, "turned about blue", m, 0, 1, 0, 0, 0, -1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0);
        scale.setScale(0.5f, 0.25f, 2, 1);
        m.setConcat(scale, n);
        numbers(bad, "inverted, then scaled", m, -0.5f, 0, 0, 0, 127.5f, 0, -0.25f, 0, 0, 63.75f, 0, 0, -2, 0, 510, 0, 0, 0, 1, 0);
        m.set(n);
        m.postConcat(scale);
        numbers(bad, "postConcat", m, -0.5f, 0, 0, 0, 127.5f, 0, -0.25f, 0, 0, 63.75f, 0, 0, -2, 0, 510, 0, 0, 0, 1, 0);
        m.set(n);
        m.preConcat(scale);
        numbers(bad, "preConcat", m, -0.5f, 0, 0, 0, 255, 0, -0.25f, 0, 0, 255, 0, 0, -2, 0, 255, 0, 0, 0, 1, 0);
        m.set(n);
        if (!m.equals(n) || m.equals(scale)) bad.append("equals; ");
        m.setRGB2YUV();
        n.setYUV2RGB();
        n.preConcat(m);
        for (int i = 0; i < 20; i++) if (Math.abs(n.getArray()[i] - (i % 6 == 0 ? 1 : 0)) > 0.01f) bad.append("to YUV and back, number ").append(i).append("; ");
        try {
            m.setRotate(3, 1);
            bad.append("an axis there is not; ");
        } catch (RuntimeException expected) {
        }
        try {
            new ColorMatrixColorFilter(new float[19]);
            bad.append("a matrix of 19 numbers; ");
        } catch (ArrayIndexOutOfBoundsException expected) {
        }
    }

    /* A transfer mode by its two names, and the filters that are one colour laid over what is drawn by a mode. */
    private static void modes(StringBuilder bad) throws Exception {
        Method back = BlendMode.class.getMethod("blendModeToPorterDuffMode", BlendMode.class), of = BlendMode.class.getMethod("fromValue", int.class);
        Paint p = new Paint();
        if (p.getBlendMode() != null || p.getXfermode() != null) bad.append("a new paint has a mode; ");
        for (BlendMode m : BlendMode.values()) {
            p.setBlendMode(m);
            if (p.getBlendMode() != m || !(p.getXfermode() instanceof PorterDuffXfermode) || new Paint(p).getBlendMode() != m) bad.append("setBlendMode ").append(m).append("; ");
        }
        for (PorterDuff.Mode m : PorterDuff.Mode.values()) {
            p.setXfermode(new PorterDuffXfermode(m));
            if (p.getBlendMode() == null || back.invoke(null, p.getBlendMode()) != m) bad.append(m).append(" is ").append(p.getBlendMode()).append("; ");
        }
        /* The one named MULTIPLY by PorterDuff is MODULATE; that of BlendMode has no Porter-Duff mode, nor has COLOR_DODGE. */
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.MULTIPLY));
        if (p.getBlendMode() != BlendMode.MODULATE) bad.append("MULTIPLY; ");
        if (back.invoke(null, BlendMode.MULTIPLY) != null || back.invoke(null, BlendMode.COLOR_DODGE) != null || back.invoke(null, (Object) null) != null || of.invoke(null, 99) != null) bad.append("modes there are not; ");
        p.setBlendMode(null);
        if (p.getBlendMode() != null || p.getXfermode() != null) bad.append("a mode taken away; ");
        /* Drawn by it: what is under a hole of DST_OUT goes. */
        Bitmap on = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(on);
        on.eraseColor(RED);
        p.setBlendMode(BlendMode.DST_OUT);
        c.drawRect(0, 0, 1, 1, p);
        is(bad, "by DST_OUT", 0, on.getPixel(0, 0));
        PorterDuffColorFilter f = new PorterDuffColorFilter(RED, PorterDuff.Mode.SRC_ATOP);
        if (!f.equals(new PorterDuffColorFilter(RED, PorterDuff.Mode.SRC_ATOP)) || f.hashCode() != new PorterDuffColorFilter(RED, PorterDuff.Mode.SRC_ATOP).hashCode()
                || f.equals(new PorterDuffColorFilter(GREEN, PorterDuff.Mode.SRC_ATOP)) || f.equals(new PorterDuffColorFilter(RED, PorterDuff.Mode.SRC_IN))) bad.append("PorterDuffColorFilter.equals; ");
        if (!Integer.valueOf(RED).equals(f.getClass().getMethod("getColor").invoke(f)) || f.getClass().getMethod("getMode").invoke(f) != PorterDuff.Mode.SRC_ATOP) bad.append("PorterDuffColorFilter's colour and mode; ");
        BlendModeColorFilter b = new BlendModeColorFilter(RED, BlendMode.COLOR_BURN);
        if (b.getColor() != RED || b.getMode() != BlendMode.COLOR_BURN || !b.equals(new BlendModeColorFilter(RED, BlendMode.COLOR_BURN)) || b.equals(new BlendModeColorFilter(RED, BlendMode.SRC_IN)))
            bad.append("BlendModeColorFilter; ");
        /* A shadow is asked for, too. */
        p.reset();
        boolean none = p.getShadowLayerRadius() == 0;
        p.setShadowLayer(3, 1, 2, GREEN);
        if (!none || p.getShadowLayerColor() != GREEN || p.getShadowLayerColorLong() != Color.pack(GREEN) || p.getShadowLayerRadius() != 3) bad.append("a shadow's colour; ");
    }

    /* Four colours, a pixel each: red, green, a half transparent blue, nothing. */
    private static Bitmap four() {
        return Bitmap.createBitmap(new int[] { RED, GREEN, HALF, 0 }, 4, 1, Bitmap.Config.ARGB_8888);
    }

    private static void row(StringBuilder bad, String what, Bitmap b, int y, float[] m) {
        int[] of = { RED, GREEN, HALF, 0 };
        for (int x = 0; x < 4; x++) {
            int want = through(m, of[x]);
            is(bad, what + ", colour " + x, want >>> 24 == 0 ? 0 : want, b.getPixel(x, y)); // (a bitmap keeps no colour where it is transparent)
        }
    }

    private static void pictures(StringBuilder bad) {
        Bitmap of = four(), on = Bitmap.createBitmap(4, 8, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(on);
        Paint p = new Paint();
        ColorFilter grey = grey();
        float[] saturated = new ColorMatrix().getArray().clone(), greyed;
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        greyed = m.getArray().clone();
        p.setColorFilter(grey);
        if (p.getColorFilter() != grey) bad.append("getColorFilter; ");
        c.drawBitmap(of, 0, 0, p);
        row(bad, "a picture in grey", on, 0, greyed);
        p.setColorFilter(new ColorMatrixColorFilter(INVERT));
        c.drawBitmap(of, 0, 1, p);
        row(bad, "a picture inverted", on, 1, INVERT);
        /* A matrix that gives what is transparent a colour. */
        float[] ground = { 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 255 };
        p.setColorFilter(new ColorMatrixColorFilter(ground));
        c.drawBitmap(of, 0, 2, p);
        is(bad, "nothing made black", 0xFF000000, on.getPixel(3, 2));
        BitmapDrawable d = new BitmapDrawable(null, of);
        d.setBounds(0, 3, 4, 4);
        d.setColorFilter(grey());
        d.draw(c);
        row(bad, "a drawable in grey", on, 3, greyed);
        d.setColorFilter(null);
        d.setBounds(0, 4, 4, 5);
        d.draw(c);
        row(bad, "a drawable as it is again", on, 4, saturated);
        /* mul and add: white becomes mul and add, held to 255. */
        Bitmap white = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        white.eraseColor(0xFFFFFFFF);
        LightingColorFilter light = new LightingColorFilter(0x00FF8040, 0x00102030);
        p.setColorFilter(light);
        c.drawBitmap(white, 0, 5, p);
        is(bad, "LightingColorFilter", 0xFFFFA070, on.getPixel(0, 5));
        p.setColorFilter(new LightingColorFilter(0x00FF8040, 0));
        c.drawBitmap(white, 1, 5, p);
        is(bad, "LightingColorFilter that adds nothing", 0xFFFF8040, on.getPixel(1, 5));
        /* Recorded in a Picture and played. */
        Picture picture = new Picture();
        p.setColorFilter(grey());
        picture.beginRecording(4, 1).drawBitmap(of, 0, 0, p);
        picture.endRecording();
        p.setColorFilter(null);
        c.save();
        c.translate(0, 6);
        c.drawPicture(picture);
        c.restore();
        row(bad, "in a Picture", on, 6, greyed);
    }

    private static void paints(StringBuilder bad) {
        Bitmap on = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(on);
        Paint p = new Paint();
        p.setColor(RED);
        p.setColorFilter(grey());
        c.drawRect(0, 0, 1, 1, p);
        is(bad, "a colour in grey", greyOf(RED), on.getPixel(0, 0));
        Paint copy = new Paint(p), set = new Paint();
        copy.setColor(GREEN);
        c.drawRect(1, 0, 2, 1, copy);
        is(bad, "by a copy of the paint", greyOf(GREEN), on.getPixel(1, 0));
        set.set(p);
        set.setColorFilter(null);
        c.drawRect(2, 0, 3, 1, set);
        is(bad, "by a paint set to it, the filter taken away", RED, on.getPixel(2, 0));
        set.setColorFilter(new PorterDuffColorFilter(GREEN, PorterDuff.Mode.SRC_IN));
        c.drawRect(3, 0, 4, 1, set);
        is(bad, "and a mode's filter instead", GREEN, on.getPixel(3, 0));
        c.drawRect(0, 1, 1, 2, p);
        is(bad, "by the paint itself afterwards", greyOf(RED), on.getPixel(0, 1));
        p.setShader(new LinearGradient(0, 0, 4, 0, GREEN, GREEN, Shader.TileMode.CLAMP));
        p.setColor(0xFF000000);
        c.drawRect(1, 1, 2, 2, p);
        is(bad, "a gradient in grey", greyOf(GREEN), on.getPixel(1, 1));
        p.reset();
        p.setColor(RED);
        c.drawRect(2, 1, 3, 2, p);
        is(bad, "by the paint reset", RED, on.getPixel(2, 1));
    }

    private static void layers(StringBuilder bad, Context context) {
        Bitmap on = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(on);
        Paint p = new Paint(), red = new Paint(), green = new Paint();
        red.setColor(RED);
        green.setColor(GREEN);
        p.setColorFilter(grey());
        int count = c.saveLayer(null, p);
        c.drawRect(0, 0, 2, 8, red);
        c.drawRect(2, 0, 4, 8, green);
        c.restoreToCount(count);
        c.drawRect(6, 0, 8, 8, red);
        is(bad, "a layer in grey, its red", greyOf(RED), on.getPixel(1, 4));
        is(bad, "a layer in grey, its green", greyOf(GREEN), on.getPixel(3, 4));
        is(bad, "where the layer had nothing", 0, on.getPixel(5, 4));
        is(bad, "beside the layer", RED, on.getPixel(7, 4));
        on.eraseColor(0);
        /* A mode's filter on a layer: its shape in one colour, at the paint's alpha. */
        p.setColorFilter(new PorterDuffColorFilter(GREEN, PorterDuff.Mode.SRC_IN));
        p.setAlpha(128);
        count = c.saveLayer(0, 0, 4, 8, p);
        c.drawRect(0, 0, 2, 8, red);
        c.restoreToCount(count);
        is(bad, "a layer in one colour, at half", GREEN & 0xFFFFFF | 0x80000000, on.getPixel(1, 4));
        is(bad, "and where it had nothing", 0, on.getPixel(3, 4));

        /* A view with such a layer, as an app shows what is switched off in grey; and a picture's view. */
        FrameLayout parent = new FrameLayout(context);
        View child = new View(context);
        child.setBackgroundColor(RED);
        parent.addView(child, new FrameLayout.LayoutParams(4, 8));
        ImageView image = new ImageView(context);
        image.setImageBitmap(Bitmap.createBitmap(new int[] { GREEN }, 1, 1, Bitmap.Config.ARGB_8888));
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        image.setColorFilter(new ColorMatrixColorFilter(INVERT));
        FrameLayout.LayoutParams right = new FrameLayout.LayoutParams(4, 8);
        right.leftMargin = 4;
        parent.addView(image, right);
        parent.measure(View.MeasureSpec.makeMeasureSpec(8, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(8, View.MeasureSpec.EXACTLY));
        parent.layout(0, 0, 8, 8);
        Paint off = new Paint();
        off.setColorFilter(grey());
        for (int type : new int[] { View.LAYER_TYPE_HARDWARE, View.LAYER_TYPE_SOFTWARE }) {
            child.setLayerType(type, off);
            on.eraseColor(0);
            parent.draw(c);
            is(bad, "a view whose layer is in grey, type " + type, greyOf(RED), on.getPixel(1, 4));
            is(bad, "an ImageView's filter", through(INVERT, GREEN), on.getPixel(6, 4));
        }
        /* The layer's paint at half, the view at half as well. */
        off.setAlpha(128);
        child.setLayerType(View.LAYER_TYPE_HARDWARE, off);
        child.setAlpha(0.5f);
        on.eraseColor(0);
        parent.draw(c);
        is(bad, "a view whose layer is in grey, at a quarter", greyOf(RED) & 0xFFFFFF | 0x40000000, on.getPixel(1, 4));
        if (off.getAlpha() != 128) bad.append("the layer's paint has the view's alpha; ");
        child.setAlpha(1);
        /* A layer put on by a mode: what is under it is taken away in its shape. */
        off = new Paint();
        off.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        child.setLayerType(View.LAYER_TYPE_HARDWARE, off);
        on.eraseColor(GREEN);
        parent.draw(c);
        is(bad, "a view whose layer takes away", 0, on.getPixel(1, 4));
        /* No layer: its paint is none's. */
        child.setLayerType(View.LAYER_TYPE_NONE, off);
        on.eraseColor(0);
        parent.draw(c);
        is(bad, "the view without its layer", RED, on.getPixel(1, 4));
        try {
            child.setLayerType(3, null);
            bad.append("a layer type there is not; ");
        } catch (IllegalArgumentException expected) {
        }
    }
}

package megler.test.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.view.View;
import android.widget.FrameLayout;
import java.lang.reflect.InvocationTargetException;

/**
 * RenderEffects, as a node's (RenderNode.setRenderEffect: Compose's Modifier.blur and graphicsLayer) and as a view's: each kind, alone
 * and made of others, over a picture whose left half is red and whose right half is green, 40 by 40 at (20, 20) of a bitmap of 100.
 */
final class Effects {
    private static final int RED = 0xFFE02020, GREEN = 0xFF20C040, BLUE = 0xFF2040E0;
    private static final Class<?> FX = named("android.graphics.RenderEffect"), RS = named("android.graphics.RuntimeShader");
    /** (Newer than the platform this is compiled for.) */
    private static final Shader.TileMode DECAL = Shader.TileMode.valueOf("DECAL");
    private static final StringBuilder sBad = new StringBuilder();

    private static Class<?> named(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object fx(String name, Class<?>[] types, Object... args) throws Exception { return FX.getMethod(name, types).invoke(null, args); }
    private static Object blur(float r, Shader.TileMode edge) throws Exception {
        return fx("createBlurEffect", new Class<?>[] { float.class, float.class, Shader.TileMode.class }, r, r, edge);
    }
    private static Object filter(int color) throws Exception {
        return fx("createColorFilterEffect", new Class<?>[] { ColorFilter.class }, new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
    }
    private static Object offset(float dx, float dy, Object in) throws Exception {
        return in == null ? fx("createOffsetEffect", new Class<?>[] { float.class, float.class }, dx, dy)
                          : fx("createOffsetEffect", new Class<?>[] { float.class, float.class, FX }, dx, dy, in);
    }
    private static Object chain(Object outer, Object inner) throws Exception { return fx("createChainEffect", new Class<?>[] { FX, FX }, outer, inner); }
    private static Object blend(Object dst, Object src, BlendMode mode) throws Exception {
        return fx("createBlendModeEffect", new Class<?>[] { FX, FX, BlendMode.class }, dst, src, mode);
    }
    private static Object program(Object shader, String input) throws Exception {
        return fx("createRuntimeShaderEffect", new Class<?>[] { RS, String.class }, shader, input);
    }
    private static Object agsl(String source) throws Exception { return RS.getConstructor(String.class).newInstance(source); }

    /* The picture, in a node at (20, 20). */
    private static RenderNode picture() {
        RenderNode n = new RenderNode("effects");
        n.setPosition(20, 20, 60, 60);
        RecordingCanvas c = n.beginRecording();
        Paint p = new Paint();
        p.setColor(RED);
        c.drawRect(0, 0, 20, 40, p);
        p.setColor(GREEN);
        c.drawRect(20, 0, 40, 40, p);
        n.endRecording();
        return n;
    }

    private static Bitmap drawn(RenderNode n, Rect part) {
        Bitmap b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        if (part != null) c.clipRect(part);
        c.drawRenderNode(n);
        return b;
    }

    private static RenderNode with(Object effect, boolean clip, float alpha) throws Exception {
        RenderNode n = picture();
        n.setClipToBounds(clip);
        n.setAlpha(alpha);
        RenderNode.class.getMethod("setRenderEffect", FX).invoke(n, effect);
        return n;
    }

    private static int off(int a, int b) {
        int d = 0;
        for (int s = 0; s < 32; s += 8) d = Math.max(d, Math.abs((a >>> s & 255) - (b >>> s & 255)));
        return d;
    }

    private static void px(String what, Bitmap b, int x, int y, int want, int near) {
        int got = b.getPixel(x, y);
        if (off(got, want) > near) sBad.append(what).append(" at ").append(x).append(',').append(y).append(": ").append(Integer.toHexString(got))
            .append(", not ").append(Integer.toHexString(want)).append("; ");
    }

    /* A part of the picture drawn by itself is what the whole has there. */
    private static void parts(String what, RenderNode n) {
        Bitmap all = drawn(n, null);
        Rect[] each = { new Rect(45, 0, 100, 100), new Rect(0, 0, 100, 41), new Rect(30, 30, 50, 50), new Rect(12, 12, 22, 70) };
        for (Rect r : each) {
            Bitmap part = drawn(n, r);
            int worst = 0, wx = 0, wy = 0;
            for (int y = 0; y < 100; y++)
                for (int x = 0; x < 100; x++) {
                    int d = off(part.getPixel(x, y), r.contains(x, y) ? all.getPixel(x, y) : 0);
                    // (A pixel all but transparent has hardly a colour of its own.)
                    if (d > worst && (all.getPixel(x, y) >>> 24 > 24 || !r.contains(x, y))) { worst = d; wx = x; wy = y; }
                }
            if (worst > 3) sBad.append(what).append(", the part ").append(r.toShortString()).append(" drawn alone: ").append(worst).append(" off at ")
                .append(wx).append(',').append(wy).append("; ");
        }
    }

    static String all(Context context) throws Exception {
        sBad.setLength(0);
        kinds();
        programs();
        blurs();
        nested();
        views(context);
        return sBad.toString();
    }

    private static void kinds() throws Exception {
        Bitmap b = drawn(with(null, false, 1), null);
        px("no effect", b, 30, 30, RED, 2);
        px("no effect", b, 50, 30, GREEN, 2);
        b = drawn(with(filter(BLUE), false, 1), null);
        px("a colour filter", b, 30, 30, BLUE, 2);
        px("a colour filter", b, 50, 30, BLUE, 2);
        px("a colour filter", b, 10, 30, 0, 0);
        b = drawn(with(filter(BLUE), true, 0.5f), null);
        px("a colour filter, translucent", b, 30, 30, 0x80000000 | BLUE & 0xFFFFFF, 3);
        b = drawn(with(offset(10, 5, null), false, 1), null);
        px("an offset", b, 25, 40, 0, 0);
        px("an offset", b, 35, 23, 0, 0);
        px("an offset", b, 35, 40, RED, 2);
        px("an offset", b, 65, 62, GREEN, 2);
        b = drawn(with(offset(10, 5, filter(BLUE)), true, 1), null);
        px("an offset, clipped", b, 65, 40, 0, 0);
        px("an offset, clipped", b, 55, 40, BLUE, 2);
        Bitmap small = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        small.eraseColor(BLUE);
        b = drawn(with(fx("createBitmapEffect", new Class<?>[] { Bitmap.class, Rect.class, Rect.class }, small, null, new Rect(10, 10, 30, 30)), false, 1), null);
        px("a bitmap", b, 40, 40, BLUE, 2);
        px("a bitmap", b, 25, 25, 0, 0);
        b = drawn(with(fx("createShaderEffect", new Class<?>[] { Shader.class }, new LinearGradient(0, 0, 40, 0, BLUE, BLUE, Shader.TileMode.CLAMP)), true, 1), null);
        px("a shader", b, 25, 40, BLUE, 2);
        px("a shader", b, 55, 40, BLUE, 2);
        px("a shader, clipped", b, 65, 40, 0, 0);
        b = drawn(with(blend(offset(0, 0, null), filter(BLUE), BlendMode.MULTIPLY), false, 1), null);
        px("two blended", b, 30, 30, 0xFF1C081C, 4);
        px("two blended", b, 50, 30, 0xFF043038, 4);
        b = drawn(with(chain(offset(10, 0, null), filter(BLUE)), false, 1), null);
        px("two chained", b, 25, 40, 0, 0);
        px("two chained", b, 65, 40, BLUE, 2);
        parts("a colour filter", with(filter(BLUE), false, 0.5f));
        parts("an offset", with(offset(-7, 3, null), false, 1));
    }

    private static void programs() throws Exception {
        final String mirror = "uniform shader content;\nhalf4 main(float2 p) { return content.eval(float2(40 - p.x, p.y)); }\n";
        Bitmap b = drawn(with(program(agsl(mirror), "content"), true, 1), null);
        px("a program over the picture", b, 30, 30, GREEN, 2);
        px("a program over the picture", b, 50, 30, RED, 2);
        px("a program over the picture, clipped", b, 65, 30, 0, 0);
        parts("a program over the picture", with(program(agsl(mirror), "content"), false, 1));
        // Its uniforms are the effect's as they were when it was made.
        Object s = agsl("uniform shader content;\nuniform float k;\nhalf4 main(float2 p) { return half4(k, 0, 0, 1) + 0 * content.eval(p); }\n");
        java.lang.reflect.Method set = RS.getMethod("setFloatUniform", String.class, float.class);
        set.invoke(s, "k", 1f);
        Object red = program(s, "content");
        set.invoke(s, "k", 0f);
        Object black = program(s, "content");
        px("a program with its uniform at 1", drawn(with(red, true, 1), null), 40, 40, 0xFFFF0000, 2);
        px("the same with it at 0", drawn(with(black, true, 1), null), 40, 40, 0xFF000000, 2);
        // Under another effect, and over one.
        b = drawn(with(chain(program(agsl(mirror), "content"), offset(10, 0, null)), false, 1), null);
        px("a program over an offset", b, 45, 30, RED, 2);
        px("a program over an offset", b, 25, 30, GREEN, 2);
        px("a program over an offset", b, 15, 30, GREEN, 2);
        b = drawn(with(chain(offset(10, 0, null), program(agsl(mirror), "content")), false, 1), null);
        px("an offset over a program", b, 35, 30, GREEN, 2);
        px("an offset over a program", b, 65, 30, RED, 2);
        // A program by itself, whatever is behind it.
        b = drawn(with(fx("createShaderEffect", new Class<?>[] { Shader.class }, agsl("half4 main(float2 p) { return half4(0, 0, p.x < 10 ? 1 : 0.5, 1); }\n")), true, 1), null);
        px("a program alone", b, 25, 40, 0xFF0000FF, 2);
        px("a program alone", b, 45, 40, 0xFF000080, 2);
        try {
            program(agsl(mirror), "nothing");
            sBad.append("a program with no input of the name: taken; ");
        } catch (InvocationTargetException e) {
            if (!(e.getCause() instanceof IllegalArgumentException)) sBad.append("a program with no input of the name: ").append(e.getCause()).append("; ");
        }
    }

    private static void blurs() throws Exception {
        // A deviation of 0.57735 * 10 + 0.5 = 6.27: half is left at the edge, a twentieth ten pixels out, nothing at 24.
        Bitmap b = drawn(with(blur(10, DECAL), false, 1), null);
        int edge = b.getPixel(20, 40) >>> 24, out = b.getPixel(10, 40) >>> 24, far = b.getPixel(0, 40) >>> 24;
        if (edge < 100 || edge > 165 || out < 4 || out > 40 || far > 3) sBad.append("a blur's edge: ").append(edge).append(", ").append(out).append(", ").append(far).append("; ");
        px("a blur where the colours meet", b, 40, 40, 0xFF807030, 24);
        b = drawn(with(blur(10, DECAL), true, 1), null);
        px("a blur, clipped", b, 17, 40, 0, 0);
        b = drawn(with(blur(10, Shader.TileMode.CLAMP), true, 1), null);
        if (b.getPixel(21, 40) >>> 24 < 250) sBad.append("a blur with its edge carried on: ").append(b.getPixel(21, 40) >>> 24).append(" at the edge; ");
        b = drawn(with(chain(filter(BLUE), blur(10, DECAL)), false, 1), null);
        int c = b.getPixel(12, 40);
        if (c >>> 24 < 8 || off(c | 0xFF000000, BLUE) > 40) sBad.append("a blur coloured: ").append(Integer.toHexString(c)).append("; ");
        parts("a blur", with(blur(10, DECAL), false, 1));
        parts("a blur with its edge carried on", with(blur(6, Shader.TileMode.CLAMP), true, 0.7f));
        parts("a blur coloured and moved", with(offset(6, -4, chain(filter(BLUE), blur(8, DECAL))), false, 1));
    }

    /* A node drawn by another's list: its effect set later is what it is drawn with. */
    private static void nested() throws Exception {
        RenderNode in = picture(), out = new RenderNode("around");
        out.setPosition(0, 0, 100, 100);
        Canvas c = out.beginRecording();
        c.drawRenderNode(in);
        out.endRecording();
        px("a node in another", drawn(out, null), 30, 30, RED, 2);
        RenderNode.class.getMethod("setRenderEffect", FX).invoke(in, filter(BLUE));
        px("a node in another, given an effect", drawn(out, null), 30, 30, BLUE, 2);
        RenderNode.class.getMethod("setRenderEffect", FX).invoke(out, offset(5, 0, null));
        Bitmap b = drawn(out, null);
        px("an effect round an effect", b, 22, 30, 0, 0);
        px("an effect round an effect", b, 62, 30, BLUE, 2);
        RenderNode.class.getMethod("setRenderEffect", FX).invoke(in, (Object) null);
        px("the inner one taken away", drawn(out, null), 30, 30, RED, 2);
    }

    private static void views(Context context) throws Exception {
        FrameLayout parent = new FrameLayout(context);
        FrameLayout v = new FrameLayout(context);
        View in = new View(context);
        v.setBackgroundColor(RED);
        in.setBackgroundColor(GREEN);
        v.addView(in, new FrameLayout.LayoutParams(20, 40, android.view.Gravity.END));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(40, 40);
        at.leftMargin = at.topMargin = 20;
        parent.addView(v, at);
        int size = View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY);
        parent.measure(size, size);
        parent.layout(0, 0, 100, 100);
        java.lang.reflect.Method set = View.class.getMethod("setRenderEffect", FX);
        px("a view", drawn(parent), 30, 30, RED, 2);
        set.invoke(v, filter(BLUE));
        px("a view with an effect", drawn(parent), 30, 30, BLUE, 2);
        px("what is in a view with an effect", drawn(parent), 50, 30, BLUE, 2);
        px("beside a view with an effect", drawn(parent), 65, 30, 0, 0);
        parent.setClipChildren(false);
        set.invoke(v, blur(10, DECAL));
        int out = drawn(parent).getPixel(14, 40) >>> 24;
        if (out < 12 || out > 80) sBad.append("a view blurred, seen beyond its bounds: ").append(out).append("; ");
        parent.setClipChildren(true);
        px("a view blurred, cut to its bounds", drawn(parent), 14, 40, 0, 0);
        set.invoke(v, (Object) null);
        px("a view with its effect taken away", drawn(parent), 30, 30, RED, 2);
    }

    private static Bitmap drawn(View v) {
        Bitmap b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        return b;
    }
}

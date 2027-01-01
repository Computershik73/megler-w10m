package megler.test.data;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Android 14's MeshSpecification, Mesh and Canvas.drawMesh (and BaseRecordingCanvas.drawMesh into a RenderNode's display list,
 * as COUI draws its Material shadow nodes in issue #129). Accessed by reflection so the test app still compiles against API 29.
 */
final class Meshes {
    private static final Class<?> MS = named("android.graphics.MeshSpecification");
    private static final Class<?> ATTR = named("android.graphics.MeshSpecification$Attribute");
    private static final Class<?> VARY = named("android.graphics.MeshSpecification$Varying");
    private static final Class<?> MESH = named("android.graphics.Mesh");
    private static final Class<?> RS = named("android.graphics.RuntimeShader");
    private static final StringBuilder sBad = new StringBuilder();

    private static final int TYPE_FLOAT = 0, TYPE_FLOAT2 = 1, TYPE_FLOAT4 = 3, TYPE_UBYTE4 = 4;
    private static final int ALPHA_UNKNOWN = 0, ALPHA_OPAQUE = 1, ALPHA_PREMUL = 2, ALPHA_UNPREMUL = 3;
    private static final int TRIANGLES = 0, TRIANGLE_STRIP = 1;

    private static Class<?> named(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object attr(int type, int offset, String name) throws Exception {
        return ATTR.getConstructor(int.class, int.class, String.class).newInstance(type, offset, name);
    }

    private static Object vary(int type, String name) throws Exception {
        return VARY.getConstructor(int.class, String.class).newInstance(type, name);
    }

    private static Object arrayOf(Class<?> cls, Object... items) {
        Object a = Array.newInstance(cls, items.length);
        for (int i = 0; i < items.length; i++) Array.set(a, i, items[i]);
        return a;
    }

    private static Object makeSpec(Object attrs, int stride, Object varys, String vs, String fs) throws Exception {
        return MS.getMethod("make", attrs.getClass(), int.class, varys.getClass(), String.class, String.class)
            .invoke(null, attrs, stride, varys, vs, fs);
    }

    private static Object makeSpecAlpha(Object attrs, int stride, Object varys, String vs, String fs, int alphaType) throws Exception {
        return MS.getMethod("make", attrs.getClass(), int.class, varys.getClass(), String.class, String.class, ColorSpace.class, int.class)
            .invoke(null, attrs, stride, varys, vs, fs, ColorSpace.get(ColorSpace.Named.SRGB), alphaType);
    }

    private static Object newMesh(Object spec, int mode, Buffer vb, int vcount, RectF bounds) throws Exception {
        Constructor<?> c = MESH.getConstructor(MS, int.class, Buffer.class, int.class, RectF.class);
        return c.newInstance(spec, mode, vb, vcount, bounds);
    }

    private static Object newIndexedMesh(Object spec, int mode, Buffer vb, int vcount, ShortBuffer ib, RectF bounds) throws Exception {
        Constructor<?> c = MESH.getConstructor(MS, int.class, Buffer.class, int.class, ShortBuffer.class, RectF.class);
        return c.newInstance(spec, mode, vb, vcount, ib, bounds);
    }

    private static void drawMesh(Canvas c, Object mesh, BlendMode mode, Paint p) throws Exception {
        c.getClass().getMethod("drawMesh", MESH, BlendMode.class, Paint.class).invoke(c, mesh, mode, p);
    }

    private static int off(int a, int b) {
        int d = 0;
        for (int s = 0; s < 32; s += 8) d = Math.max(d, Math.abs((a >>> s & 255) - (b >>> s & 255)));
        return d;
    }

    private static void px(String what, Bitmap b, int x, int y, int want, int near) {
        int got = b.getPixel(x, y);
        if (off(got, want) > near)
            sBad.append(what).append(" at ").append(x).append(',').append(y).append(": ")
                .append(Integer.toHexString(got)).append(", not ").append(Integer.toHexString(want)).append("; ");
    }

    static String all() throws Exception {
        sBad.setLength(0);
        directAndBlendModes();
        shadersAndTransforms();
        recordedShadowNode();
        errors();
        return sBad.toString();
    }

    /* Direct ByteBuffer with TYPE_FLOAT2 + TYPE_UBYTE4, TRIANGLE_STRIP, uniforms, BlendMode (null -> MODULATE, DST, PLUS). */
    private static void directAndBlendModes() throws Exception {
        Object a0 = attr(TYPE_FLOAT2, 0, "pos"), a1 = attr(TYPE_UBYTE4, 8, "col");
        if (!((Integer) ATTR.getMethod("getOffset").invoke(a1) == 8 && "col".equals(ATTR.getMethod("getName").invoke(a1))))
            sBad.append("Attribute getters; ");
        Object v0 = vary(TYPE_FLOAT4, "vCol");
        if (!((Integer) VARY.getMethod("getType").invoke(v0) == TYPE_FLOAT4 && "vCol".equals(VARY.getMethod("getName").invoke(v0))))
            sBad.append("Varying getters; ");
        Object spec = makeSpecAlpha(
            arrayOf(ATTR, a0, a1), 12, arrayOf(VARY, v0),
            "uniform float2 uOffset;\n" +
            "Varyings main(const Attributes a) { Varyings v; v.position = a.pos + uOffset; v.vCol = a.col; return v; }",
            "layout(color) uniform half4 uTint;\n" +
            "float2 main(const Varyings v, out half4 color) { color = half4(v.vCol.rgb * uTint.rgb, v.vCol.a * uTint.a); return v.position; }",
            ALPHA_UNPREMUL);

        ByteBuffer bb = ByteBuffer.allocateDirect(4 * 12).order(ByteOrder.LITTLE_ENDIAN);
        float[][] pts = { { 10, 10 }, { 30, 10 }, { 10, 30 }, { 30, 30 } };
        for (float[] pt : pts) {
            bb.putFloat(pt[0]);
            bb.putFloat(pt[1]);
            bb.put((byte) 255).put((byte) 64).put((byte) 32).put((byte) 255);
        }
        bb.position(0);
        Object mesh = newMesh(spec, TRIANGLE_STRIP, bb, 4, new RectF(0, 0, 60, 60));
        if (bb.position() != 0) sBad.append("vertexBuffer position mutated; ");
        MESH.getMethod("setFloatUniform", String.class, float.class, float.class).invoke(mesh, "uOffset", 4f, 6f);
        MESH.getMethod("setColorUniform", String.class, int.class).invoke(mesh, "uTint", 0xFFFFFFFF);

        Bitmap bm = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        Paint p = new Paint();
        p.setColor(0xFFFFFFFF);
        // null BlendMode defaults to MODULATE: white paint * (255, 64, 32) = 0xFFFF4020 in (14..33, 16..35).
        drawMesh(c, mesh, null, p);
        px("strip quad inside", bm, 20, 25, 0xFFFF4020, 2);
        px("strip quad diagonal", bm, 24, 26, 0xFFFF4020, 2);
        px("strip quad outside", bm, 12, 25, 0, 0);

        // MODULATE with red- suppressed green paint (0xFF00FF00): (255*0, 64*1, 32*0) = 0xFF004000.
        bm.eraseColor(0);
        p.setColor(0xFF00FF00);
        drawMesh(c, mesh, null, p);
        px("default MODULATE", bm, 20, 25, 0xFF004000, 2);

        // BlendMode.DST ignores paint colour and keeps the mesh's own fragment colour (multiplied by paint alpha = 1).
        bm.eraseColor(0);
        p.setColor(0xFF0000FF);
        drawMesh(c, mesh, BlendMode.DST, p);
        px("BlendMode.DST", bm, 20, 25, 0xFFFF4020, 2);

        // ColorFilter on Paint applies after blending paint with mesh.
        bm.eraseColor(0);
        p.setColor(0xFFFFFFFF);
        p.setColorFilter(new PorterDuffColorFilter(0xFF1080E0, PorterDuff.Mode.SRC_IN));
        drawMesh(c, mesh, BlendMode.DST, p);
        px("paint ColorFilter", bm, 20, 25, 0xFF1080E0, 2);
    }

    /* Indexed TRIANGLES warping a BitmapShader, a LinearGradient, and a RuntimeShader under a translated/scaled Canvas. */
    private static void shadersAndTransforms() throws Exception {
        Object spec = makeSpec(
            arrayOf(ATTR, attr(TYPE_FLOAT2, 0, "p"), attr(TYPE_FLOAT2, 8, "uv")), 16,
            arrayOf(VARY, vary(TYPE_FLOAT2, "vUv")),
            "Varyings main(const Attributes a) { Varyings v; v.position = a.p; v.vUv = a.uv; return v; }",
            "float2 main(const Varyings v) { return v.vUv; }");

        // Quad (0,0)-(20,20) whose UVs flip X from 20 down to 0.
        FloatBuffer vb = FloatBuffer.wrap(new float[] {
            0, 0,   20, 0,
            20, 0,  0, 0,
            20, 20, 0, 20,
            0, 20,  20, 20
        });
        ShortBuffer ib = ShortBuffer.wrap(new short[] { 0, 1, 2, 0, 2, 3 });
        Object mesh = newIndexedMesh(spec, TRIANGLES, vb, 4, ib, new RectF(0, 0, 20, 20));
        if (vb.position() != 0 || ib.position() != 0) sBad.append("FloatBuffer/ShortBuffer position mutated; ");

        Bitmap tex = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        Canvas tc = new Canvas(tex);
        Paint tp = new Paint();
        tp.setColor(0xFFE02030);
        tc.drawRect(0, 0, 10, 20, tp);
        tp.setColor(0xFF20B050);
        tc.drawRect(10, 0, 20, 20, tp);

        Bitmap bm = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        c.save();
        c.translate(10, 10);
        c.scale(2f, 2f);
        Paint p = new Paint();
        BitmapShader bs = new BitmapShader(tex, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        p.setShader(bs);
        drawMesh(c, mesh, BlendMode.SRC_OVER, p);
        c.restore();
        // UV X is flipped: left half on screen (x=15..25) samples tex right half (GREEN), right half (x=35..45) samples RED!
        px("warped BitmapShader left", bm, 18, 25, 0xFF20B050, 3);
        px("warped BitmapShader right", bm, 42, 25, 0xFFE02030, 3);
        px("outside scaled mesh", bm, 5, 25, 0, 0);

        // LinearGradient on Paint sampled at warped vUv.
        bm.eraseColor(0);
        p.setShader(new LinearGradient(0, 0, 20, 0, 0xFFFF0000, 0xFF0000FF, Shader.TileMode.CLAMP));
        drawMesh(c, mesh, null, p);
        // (The pixels' middles: x 2.5 is at uv 17.5 of 20, 0.875 of the way to blue, and x 18.5 at 1.5, 0.075 of it.)
        px("warped LinearGradient left (uv=17.5)", bm, 2, 10, 0xFF2000DF, 3);
        px("warped LinearGradient right (uv=1.5)", bm, 18, 10, 0xFFEC0013, 3);

        // RuntimeShader on Paint sampled at warped vUv.
        bm.eraseColor(0);
        Shader rs = (Shader) RS.getConstructor(String.class)
            .newInstance("half4 main(float2 p) { return p.x < 10.0 ? half4(1, 0, 0, 1) : half4(0, 1, 0, 1); }");
        p.setShader(rs);
        drawMesh(c, mesh, null, p);
        px("warped RuntimeShader left (uv>10 -> green)", bm, 3, 10, 0xFF00FF00, 2);
        px("warped RuntimeShader right (uv<10 -> red)", bm, 17, 10, 0xFFFF0000, 2);
    }

    /*
     * BaseRecordingCanvas.drawMesh into a RenderNode("COUI shadow") with setClipToBounds(false), beginning recording before
     * setPosition and drawing a shadow mesh extending beyond the node's own bounds (issue #129), plus uniform updates and
     * partial-clip redraw equivalence.
     */
    private static void recordedShadowNode() throws Exception {
        Object spec = makeSpec(
            arrayOf(ATTR, attr(TYPE_FLOAT2, 0, "p"), attr(TYPE_FLOAT, 8, "a")), 12,
            arrayOf(VARY, vary(TYPE_FLOAT, "vA")),
            "Varyings main(const Attributes a) { Varyings v; v.position = a.p; v.vA = a.a; return v; }",
            "uniform float uStrength;\n" +
            "float2 main(const Varyings v, out half4 color) { float a = v.vA * uStrength; color = half4(0, 0, 0, a); return v.position; }");

        // Mesh spans (-10, -10) to (50, 50), extending 10 px outside a 40x40 card node placed at (20, 20)..(60, 60).
        FloatBuffer vb = FloatBuffer.wrap(new float[] {
            -10, -10, 0.5f,
             50, -10, 0.5f,
            -10,  50, 0.5f,
             50,  50, 0.5f
        });
        Object mesh = newMesh(spec, TRIANGLE_STRIP, vb, 4, new RectF(-10, -10, 50, 50));
        MESH.getMethod("setFloatUniform", String.class, float.class).invoke(mesh, "uStrength", 1.0f);

        RenderNode shadow = new RenderNode("COUI shadow");
        shadow.setClipToBounds(false);
        RecordingCanvas rc = shadow.beginRecording(); // 0x0 before setPosition!
        Paint p = new Paint();
        p.setColor(0xFFFFFFFF);
        drawMesh(rc, mesh, BlendMode.MODULATE, p);
        shadow.endRecording();
        shadow.setPosition(20, 20, 60, 60);

        // Mutating uniform AFTER endRecording does NOT mutate the already-recorded display list snapshot.
        MESH.getMethod("setFloatUniform", String.class, float.class).invoke(mesh, "uStrength", 0.0f);

        Bitmap all = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(all);
        c.drawRenderNode(shadow);
        // At (15, 15) -- outside the 20..60 node box, inside the -10..50 unclipped shadow mesh! -- alpha is ~0.5 (128).
        px("unclipped RenderNode shadow outside node box", all, 15, 15, 0x80000000, 2);
        px("RenderNode shadow centre", all, 40, 40, 0x80000000, 2);
        px("outside shadow mesh", all, 5, 5, 0, 0);

        // Partial screen redraws match the full render everywhere inside the clip.
        Rect[] clips = { new Rect(10, 10, 25, 70), new Rect(30, 30, 75, 75) };
        for (Rect clip : clips) {
            Bitmap part = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888);
            Canvas pc = new Canvas(part);
            pc.clipRect(clip);
            pc.drawRenderNode(shadow);
            for (int y = 0; y < 80; y += 5)
                for (int x = 0; x < 80; x += 5) {
                    int want = clip.contains(x, y) ? all.getPixel(x, y) : 0;
                    if (off(part.getPixel(x, y), want) > 2)
                        sBad.append("partial RenderNode mesh ").append(clip.toShortString()).append(" at ").append(x).append(',').append(y).append("; ");
                }
        }

        // Re-recording picks up the updated uniform (uStrength = 0 -> transparent).
        rc = shadow.beginRecording();
        drawMesh(rc, mesh, BlendMode.MODULATE, p);
        shadow.endRecording();
        all.eraseColor(0);
        c.drawRenderNode(shadow);
        px("re-recorded RenderNode after uniform=0", all, 40, 40, 0, 0);
    }

    private static void expectIllegal(String what, ThrowingRunnable fn) {
        try {
            fn.run();
            sBad.append(what).append(": accepted; ");
        } catch (InvocationTargetException e) {
            if (!(e.getCause() instanceof IllegalArgumentException))
                sBad.append(what).append(": threw ").append(e.getCause()).append("; ");
        } catch (IllegalArgumentException expected) {
        } catch (Exception e) {
            sBad.append(what).append(": threw ").append(e).append("; ");
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    private static void errors() throws Exception {
        expectIllegal("ALPHA_TYPE_UNKNOWN", () -> makeSpecAlpha(
            arrayOf(ATTR, attr(TYPE_FLOAT2, 0, "p")), 8, arrayOf(VARY),
            "Varyings main(const Attributes a){Varyings v;v.position=a.p;return v;}",
            "float2 main(const Varyings v){return v.position;}", ALPHA_UNKNOWN));
        expectIllegal("unaligned stride", () -> makeSpec(
            arrayOf(ATTR, attr(TYPE_FLOAT2, 0, "p")), 10, arrayOf(VARY),
            "Varyings main(const Attributes a){Varyings v;v.position=a.p;return v;}",
            "float2 main(const Varyings v){return v.position;}"));
        expectIllegal("bad vertex shader", () -> makeSpec(
            arrayOf(ATTR, attr(TYPE_FLOAT2, 0, "p")), 8, arrayOf(VARY),
            "half4 main(float2 p){return half4(1);}",
            "float2 main(const Varyings v){return v.position;}"));
        Object spec = makeSpec(
            arrayOf(ATTR, attr(TYPE_FLOAT2, 0, "p")), 8, arrayOf(VARY),
            "uniform float uA; Varyings main(const Attributes a){Varyings v;v.position=a.p+uA;return v;}",
            "float2 main(const Varyings v){return v.position;}");
        expectIllegal("short vertex buffer", () -> newMesh(spec, TRIANGLES, FloatBuffer.wrap(new float[] { 0, 0, 1, 1 }), 3, new RectF(0, 0, 10, 10)));
        expectIllegal("fewer than 3 vertices", () -> newMesh(spec, TRIANGLES, FloatBuffer.wrap(new float[] { 0, 0, 1, 1 }), 2, new RectF(0, 0, 10, 10)));
        Object mesh = newMesh(spec, TRIANGLES, FloatBuffer.wrap(new float[] { 0, 0, 10, 0, 0, 10 }), 3, new RectF(0, 0, 10, 10));
        expectIllegal("missing uniform", () -> MESH.getMethod("setFloatUniform", String.class, float.class).invoke(mesh, "nope", 1f));
        expectIllegal("wrong uniform arity", () -> MESH.getMethod("setFloatUniform", String.class, float.class, float.class).invoke(mesh, "uA", 1f, 2f));
    }
}

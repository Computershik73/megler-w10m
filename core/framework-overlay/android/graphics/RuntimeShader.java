// Overlay of core/framework/gen-src/android/graphics/RuntimeShader.java (tools/build-framework.sh), a generated stub.
// Megler's canvas is Direct2D's, which has no SkSL compiler to hand an AGSL program to: the core runs the program itself, on
// the processor (core/src/drivers/mg_agsl.c, megler.Gfx.rs*). This one compiles it when it is made, passes on every uniform
// and input it is given, and a paint with it is drawn (Paint.meglerShader with the bounds of what is drawn) by running the
// program over those bounds, at the canvas's scale, into a bitmap the paint is then filled with as a bitmap shader. The
// render is kept and drawn again while nothing it depends on changes (its uniforms, its inputs, the bounds, the scale).
//
// Spotify's Wrapped story cards put their text on a plate drawn with one: a rounded rectangle feathered at its edges, a dark
// fill colour (a plain float4) overlaid with a grain bitmap given as an input. Up to 0.1.0.899 nothing ran it: such a paint
// was filled with its first colour uniform or its first input -- here the grain itself, at full strength: a box of grey TV
// noise behind the text.
//
// A program the core does not understand (a struct, a colour filter or blender input: mg_agsl.h) is drawn as before, with
// the nearest thing it holds that can be drawn:
//   a colour uniform, the first one set: a scrim or a card's own colour, at the paint's alpha, as Skia multiplies a
//     shader's colours by it. Only one the program declares "layout(color) uniform", as Android's setColorUniform takes
//     no other (issue #24, YouTube's light over the buttons under a video, has none);
//   else its first input shader (setInputShader) if that can be drawn here (a bitmap, a gradient);
//   else nothing: what the paint fills is left out (issue #107).
// The same where the program cannot be rendered (it ran away: a loop of too many turns).
package android.graphics;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class RuntimeShader extends android.graphics.Shader {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    private final String mSksl;
    private final java.util.LinkedHashMap<String, Integer> mColors = new java.util.LinkedHashMap<>();
    private final java.util.LinkedHashMap<String, Shader> mInputs = new java.util.LinkedHashMap<>();
    private final java.util.HashMap<String, Object> mUniforms = new java.util.HashMap<>();
    private final java.util.HashSet<String> mColorNames = new java.util.HashSet<>();
    private long mSolid;
    private int mSolidColor;
    /* the core's program (0: not understood), and the last render: its bitmap shader and what it was made for */
    private long mRs;
    private boolean mRsBroken;
    private long mRun, mRunSerial;
    private int mRunX, mRunY, mRunW, mRunH;
    private float mRunScale;
    private float[] mRunInverse;
    private boolean mRunSaid;
    private static int sRunsSaid;
    private static final java.util.HashSet<String> sInputsSaid = new java.util.HashSet<>();
    private static final java.util.regex.Pattern COLOR_UNIFORM =
        java.util.regex.Pattern.compile("layout\\s*\\(\\s*color\\s*\\)\\s*uniform\\s+\\w+\\s+(\\w+)");
    public RuntimeShader(java.lang.String sksl) {
        super();
        mSksl = sksl;
        if (sksl != null) {
            // the program's colour uniforms, its comments taken out first
            java.util.regex.Matcher m = COLOR_UNIFORM.matcher(sksl.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " "));
            while (m.find()) mColorNames.add(m.group(1));
            mRs = megler.Gfx.rsNew(sksl);
        }
    }
    RuntimeShader() { this((java.lang.String) null); }
    protected long createNativeInstance(long p0, boolean p1) { return 0L; }
    protected long getNativeShaderBuilder() { return (meglerProps.get("NativeShaderBuilder") instanceof Long ? (Long) meglerProps.get("NativeShaderBuilder") : 0L); }
    private static String named(String name) { if (name == null) throw new NullPointerException("The uniformName parameter must not be null"); return name; }
    public void setColorUniform(java.lang.String name, int color) {
        named(name);
        synchronized (this) { if (mRs != 0) megler.Gfx.rsColor(mRs, name, color); }
        if (!mColorNames.contains(name)) return;   // not a colour uniform of the program: not a fill (see the head)
        synchronized (mColors) { mColors.put(name, color); }
    }
    public void setColorUniform(java.lang.String name, long color) { setColorUniform(name, Color.toArgb(color)); }
    public void setColorUniform(java.lang.String name, android.graphics.Color color) {
        if (color == null) throw new NullPointerException("The color parameter must not be null");
        setColorUniform(name, color.toArgb());
    }
    private void floats(String name, float[] v) {
        mUniforms.put(named(name), v);
        synchronized (this) { if (mRs != 0) megler.Gfx.rsFloats(mRs, name, v); }
    }
    private void ints(String name, int[] v) {
        mUniforms.put(named(name), v);
        synchronized (this) { if (mRs != 0) megler.Gfx.rsInts(mRs, name, v); }
    }
    public void setFloatUniform(java.lang.String name, float v) { floats(name, new float[] { v }); }
    public void setFloatUniform(java.lang.String name, float v1, float v2) { floats(name, new float[] { v1, v2 }); }
    public void setFloatUniform(java.lang.String name, float v1, float v2, float v3) { floats(name, new float[] { v1, v2, v3 }); }
    public void setFloatUniform(java.lang.String name, float v1, float v2, float v3, float v4) { floats(name, new float[] { v1, v2, v3, v4 }); }
    public void setFloatUniform(java.lang.String name, float[] values) {
        if (values == null) throw new NullPointerException("The uniform values parameter must not be null");
        floats(name, values.clone());
    }
    public void setIntUniform(java.lang.String name, int v) { ints(name, new int[] { v }); }
    public void setIntUniform(java.lang.String name, int v1, int v2) { ints(name, new int[] { v1, v2 }); }
    public void setIntUniform(java.lang.String name, int v1, int v2, int v3) { ints(name, new int[] { v1, v2, v3 }); }
    public void setIntUniform(java.lang.String name, int v1, int v2, int v3, int v4) { ints(name, new int[] { v1, v2, v3, v4 }); }
    public void setIntUniform(java.lang.String name, int[] values) {
        if (values == null) throw new NullPointerException("The uniform values parameter must not be null");
        ints(name, values.clone());
    }
    public void setInputShader(java.lang.String name, android.graphics.Shader shader) {
        if (shader == null) throw new NullPointerException("The shader parameter must not be null");
        synchronized (mInputs) { mInputs.put(named(name), shader); }
    }
    public void setInputBuffer(java.lang.String name, android.graphics.BitmapShader shader) { setInputShader(name, shader); }
    public void setInputColorFilter(java.lang.String p0, android.graphics.ColorFilter p1) {}
    public void setInputXfermode(java.lang.String p0, android.graphics.RuntimeXfermode p1) {}
    public void setWorkingColorSpace(android.graphics.ColorSpace p0) { meglerProps.put("WorkingColorSpace", p0); }

    /* Its program is run by the core where it can be (meglerFallbackNative with bounds), else drawn by the nearest thing it
       holds, or not at all (see the head). */
    @Override boolean meglerUndrawable() { return true; }

    @Override long meglerFallbackNative(Canvas c, float l, float t, float r, float b) {
        synchronized (this) {
            if (mRs != 0 && !mRsBroken) return meglerRun(c, l, t, r, b);
        }
        return meglerFallbackNative();
    }

    /* A shader's local matrix inverted, as the core takes it (an affine), or null for none. */
    private static float[] inverseOf(Shader s) { return s.meglerInverse(); }

    /* Its inputs given to the core as they are now: a bitmap's pixels (the core copies them when they changed), another
       program, or none for what it cannot read. False where an input program of it cannot be run. */
    private boolean meglerInputs(int depth) {
        java.util.ArrayList<java.util.Map.Entry<String, Shader>> inputs;
        synchronized (mInputs) { inputs = new java.util.ArrayList<>(mInputs.entrySet()); }
        for (java.util.Map.Entry<String, Shader> e : inputs) {
            String name = e.getKey();
            Shader s = e.getValue();
            if (s instanceof BitmapShader) {
                BitmapShader bs = (BitmapShader) s;
                long bm = bs.meglerBitmap == null ? 0 : bs.meglerBitmap.meglerNative();
                if (bm != 0) {
                    megler.Gfx.rsChildBitmap(mRs, name, bm, bs.meglerTileX, bs.meglerTileY, bs.meglerFilterMode == BitmapShader.FILTER_MODE_LINEAR, inverseOf(bs));
                    continue;
                }
            } else if (s instanceof RuntimeShader && s != this && depth < 8) {
                RuntimeShader rs = (RuntimeShader) s;
                synchronized (rs) {
                    if (rs.mRs == 0 || rs.mRsBroken || !rs.meglerInputs(depth + 1)) return false;
                    megler.Gfx.rsChildShader(mRs, name, rs.mRs, inverseOf(rs));
                }
                continue;
            }
            megler.Gfx.rsChildShader(mRs, name, 0, null);
            synchronized (sInputsSaid) {
                if (sInputsSaid.add(s.getClass().getName()))
                    android.util.Log.w("RuntimeShader", "an input shader of the class " + s.getClass().getName() + " is not read here: the program reads it as transparent (said once a class)");
            }
        }
        return true;
    }

    /**
     * Megler: the shader as an effect, with its uniforms and inputs as they are now, as Android's RenderEffect takes it; `input` the
     * one given the picture (null: none). 0 where the program is not run here.
     */
    long meglerEffect(String input) {
        synchronized (this) {
            // (4: a shader, megler.Gfx.rsKind.)
            if (input != null && mRs != 0 && megler.Gfx.rsKind(mRs, input) != 4)
                throw new IllegalArgumentException("unable to find a uniform with the name '" + input + "' of the correct type defined by the provided RuntimeShader");
            return mRs != 0 && !mRsBroken && meglerInputs(0) ? megler.Gfx.fxProgram(mRs, input) : 0;
        }
    }

    private long mProgram, mProgramSerial;
    private float[] mProgramMatrix;

    /*
     * The program as a shader the graphics processor runs where it is drawn (megler.Gfx.rsProgram), or 0: a program with inputs, one the shell has not made yet or cannot make. A list keeps the shader
     * it drew with, whose uniforms stay as they were then: another for each change of them. The glow round Telegram's voice panel is one, 720 x 155 pixels with another time in each frame: run by
     * the processor it held the main thread for 0.1 to 0.3 s a frame, and the recording's time stood still.
     */
    private long meglerProgram() {
        synchronized (mInputs) { if (!mInputs.isEmpty()) return 0; }
        final Matrix local = new Matrix();
        final float[] matrix = getLocalMatrix(local) && !local.isIdentity() ? local.meglerAffine() : null;
        final long serial = megler.Gfx.rsSerial(mRs);
        if (mProgram != 0 && serial == mProgramSerial && java.util.Arrays.equals(matrix, mProgramMatrix)) return mProgram;
        final long made = megler.Gfx.rsProgram(mRs);
        if (made == 0) return 0;
        if (matrix != null) megler.Gfx.shMatrix(made, matrix);
        if (mProgram != 0) megler.Gfx.shFree(mProgram);
        mProgram = made; mProgramSerial = serial; mProgramMatrix = matrix;
        return made;
    }

    /** Megler: the core's program with its inputs ready, for a paint's RuntimeShader on Canvas.drawMesh; 0 where it falls back. */
    synchronized long meglerMeshProgram() {
        return mRs != 0 && !mRsBroken && meglerInputs(0) ? mRs : 0;
    }

    /*
     * The program run over l, t, r, b of the canvas (NaN: over its clip), clipped, at the canvas's scale; the bitmap shader of
     * that picture, or 0 for nothing to fill (left out).
     */
    private long meglerRun(Canvas c, float l, float t, float r, float b) {
        if (c.isHardwareAccelerated()) {
            long program = meglerProgram();
            if (program != 0) return program;
        }
        final Region at = new Region();
        if (!at.of(c, l, t, r, b)) return 0;
        final int x0 = at.x, y0 = at.y, w = at.w, h = at.h;
        final float scale = at.scale;
        if (!meglerInputs(0)) return 0;
        long serial = megler.Gfx.rsSerial(mRs);
        float[] inverse = inverseOf(this);
        if (mRun != 0 && serial == mRunSerial && x0 == mRunX && y0 == mRunY && w == mRunW && h == mRunH && scale == mRunScale
            && java.util.Arrays.equals(inverse, mRunInverse))
            return mRun;
        // a pixel (x, y) of the picture is (x0 + x, y0 + y) / scale on the canvas; the program is given that through the
        // shader's own local matrix, inverted
        float k = 1 / scale, ox = x0 * k, oy = y0 * k;
        float[] m = new float[] { k, 0, ox, 0, k, oy };
        if (inverse != null)
            m = new float[] { inverse[0] * k, inverse[1] * k, inverse[0] * ox + inverse[1] * oy + inverse[2],
                              inverse[3] * k, inverse[4] * k, inverse[3] * ox + inverse[4] * oy + inverse[5] };
        long bm = megler.Gfx.bmNew(w, h);
        if (bm == 0) return 0;
        long t0 = System.nanoTime();
        boolean ok = megler.Gfx.rsRender(mRs, bm, m);
        long ms = (System.nanoTime() - t0) / 1000000;
        long sh = ok ? megler.Gfx.shBitmap(bm, 0) : 0;
        if (sh != 0) megler.Gfx.shMatrix(sh, new float[] { k, 0, ox, 0, k, oy });
        megler.Gfx.bmFree(bm);
        if (!ok) {
            mRsBroken = true;
            android.util.Log.w("RuntimeShader", "its AGSL program ran away (a loop of too many turns, or inputs nested too deep): "
                + "drawn as before from here on (its colour uniform or its input)");
            return meglerFallbackNative();
        }
        if (!mRunSaid) {
            mRunSaid = true;
            synchronized (RuntimeShader.class) {
                if (sRunsSaid < 24) {
                    sRunsSaid++;
                    android.util.Log.i("RuntimeShader", "its AGSL program run here: " + w + "x" + h + " pixels in " + ms + " ms, at "
                        + (x0 * k) + "," + (y0 * k) + " of the canvas, scale " + scale + "; uniforms " + mUniforms.keySet()
                        + mColors.keySet() + ", inputs " + inputNames() + " (said for the first 24 shaders)");
                }
            }
        }
        if (mRun != 0) megler.Gfx.shFree(mRun);
        mRun = sh;
        mRunSerial = serial; mRunX = x0; mRunY = y0; mRunW = w; mRunH = h; mRunScale = scale; mRunInverse = inverse;
        return sh;
    }

    private String inputNames() {
        StringBuilder s = new StringBuilder("[");
        synchronized (mInputs) {
            for (java.util.Map.Entry<String, Shader> e : mInputs.entrySet())
                s.append(s.length() > 1 ? ", " : "").append(e.getKey()).append(": ").append(e.getValue().getClass().getSimpleName());
        }
        return s.append(']').toString();
    }

    /* Without bounds, or for a program not run here: a colour uniform or an input it holds, or 0 (see the head). */
    @Override long meglerFallbackNative() {
        Integer color = null;
        synchronized (mColors) { for (Integer c : mColors.values()) { color = c; break; } }
        if (color != null) {
            synchronized (this) {
                if (mSolid == 0 || mSolidColor != color) {
                    if (mSolid != 0) megler.Gfx.shFree(mSolid);
                    mSolid = megler.Gfx.shLinear(0, 0, 1, 0, new int[] { color, color }, null, 0);
                    mSolidColor = color;
                }
                return mSolid;
            }
        }
        Shader input = null;
        synchronized (mInputs) { for (Shader s : mInputs.values()) { input = s; break; } }
        if (input == null || input == this) return 0;
        return input.meglerUndrawable() ? input.meglerFallbackNative() : input.meglerNative();
    }
    @Override protected void finalize() throws Throwable {
        synchronized (this) {
            if (mSolid != 0) megler.Gfx.shFree(mSolid);
            mSolid = 0;
            if (mRun != 0) megler.Gfx.shFree(mRun);
            mRun = 0;
            if (mProgram != 0) megler.Gfx.shFree(mProgram);
            mProgram = 0;
            if (mRs != 0) megler.Gfx.rsFree(mRs);
            mRs = 0;
        }
        super.finalize();
    }
}

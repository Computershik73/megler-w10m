// Overlay of core/framework/gen-src/android/graphics/RuntimeShader.java (tools/build-framework.sh), a generated stub.
// Nothing here runs an AGSL program: Megler's canvas is Direct2D's, which has no SkSL compiler to hand it to. The stub
// dropped every uniform and input, and a paint with it drew as a paint without one: its own colour, opaque black unless
// the app set another -- YouTube lights the buttons under a video (like, share, save) with one, drawPaint clipped to each
// button: they were black pills (issue #24). So what such a paint fills was left out (Paint's PF_UNDRAWABLE), which left
// a translucent hole where an app paints a dialog's scrim or a card with one (Cobo's dialogs showed the feed through them:
// issue #107). This one keeps what it is given, and a paint with it draws the nearest thing it holds that can be drawn:
//   a colour uniform, the first one set: a scrim or a card's own colour, at the paint's alpha, as Skia multiplies a
//     shader's colours by it. Only one the program declares "layout(color) uniform", as Android's setColorUniform takes
//     no other (it throws for one that is not): a colour given as a plain float4 (setFloatUniform) is a parameter of the
//     program's own arithmetic, not a fill. YouTube's light over the buttons under a video (21.50.522, the program with
//     uLightColor and uRimLightColor) has no colour uniform and no input, and stays left out (issue #24);
//   else its first input shader (setInputShader) if that can be drawn here (a bitmap, a gradient): what the program would
//     have worked on;
//   else nothing, as before: a program whose colours come from its code alone (YouTube's light) is still left out.
// What the program would have done to them -- a blur, a gradient over the colour, a noise -- is not drawn.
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
    private static final java.util.regex.Pattern COLOR_UNIFORM =
        java.util.regex.Pattern.compile("layout\\s*\\(\\s*color\\s*\\)\\s*uniform\\s+\\w+\\s+(\\w+)");
    public RuntimeShader(java.lang.String sksl) {
        super();
        mSksl = sksl;
        if (sksl != null) {
            // the program's colour uniforms, its comments taken out first
            java.util.regex.Matcher m = COLOR_UNIFORM.matcher(sksl.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " "));
            while (m.find()) mColorNames.add(m.group(1));
        }
    }
    RuntimeShader() { this((java.lang.String) null); }
    protected long createNativeInstance(long p0, boolean p1) { return 0L; }
    protected long getNativeShaderBuilder() { return (meglerProps.get("NativeShaderBuilder") instanceof Long ? (Long) meglerProps.get("NativeShaderBuilder") : 0L); }
    private static String named(String name) { if (name == null) throw new NullPointerException("The uniformName parameter must not be null"); return name; }
    public void setColorUniform(java.lang.String name, int color) {
        named(name);
        if (!mColorNames.contains(name)) return;   // not a colour uniform of the program: not a fill (see the head)
        synchronized (mColors) { mColors.put(name, color); }
    }
    public void setColorUniform(java.lang.String name, long color) { setColorUniform(name, Color.toArgb(color)); }
    public void setColorUniform(java.lang.String name, android.graphics.Color color) {
        if (color == null) throw new NullPointerException("The color parameter must not be null");
        setColorUniform(name, color.toArgb());
    }
    public void setFloatUniform(java.lang.String name, float v) { mUniforms.put(named(name), new float[] { v }); }
    public void setFloatUniform(java.lang.String name, float v1, float v2) { mUniforms.put(named(name), new float[] { v1, v2 }); }
    public void setFloatUniform(java.lang.String name, float v1, float v2, float v3) { mUniforms.put(named(name), new float[] { v1, v2, v3 }); }
    public void setFloatUniform(java.lang.String name, float v1, float v2, float v3, float v4) { mUniforms.put(named(name), new float[] { v1, v2, v3, v4 }); }
    public void setFloatUniform(java.lang.String name, float[] values) {
        if (values == null) throw new NullPointerException("The uniform values parameter must not be null");
        mUniforms.put(named(name), values.clone());
    }
    public void setIntUniform(java.lang.String name, int v) { mUniforms.put(named(name), new int[] { v }); }
    public void setIntUniform(java.lang.String name, int v1, int v2) { mUniforms.put(named(name), new int[] { v1, v2 }); }
    public void setIntUniform(java.lang.String name, int v1, int v2, int v3) { mUniforms.put(named(name), new int[] { v1, v2, v3 }); }
    public void setIntUniform(java.lang.String name, int v1, int v2, int v3, int v4) { mUniforms.put(named(name), new int[] { v1, v2, v3, v4 }); }
    public void setIntUniform(java.lang.String name, int[] values) {
        if (values == null) throw new NullPointerException("The uniform values parameter must not be null");
        mUniforms.put(named(name), values.clone());
    }
    public void setInputShader(java.lang.String name, android.graphics.Shader shader) {
        if (shader == null) throw new NullPointerException("The shader parameter must not be null");
        synchronized (mInputs) { mInputs.put(named(name), shader); }
    }
    public void setInputBuffer(java.lang.String name, android.graphics.BitmapShader shader) { setInputShader(name, shader); }
    public void setInputColorFilter(java.lang.String p0, android.graphics.ColorFilter p1) {}
    public void setInputXfermode(java.lang.String p0, android.graphics.RuntimeXfermode p1) {}
    public void setWorkingColorSpace(android.graphics.ColorSpace p0) { meglerProps.put("WorkingColorSpace", p0); }

    /* Its program is not run here: a paint with it is drawn by meglerFallbackNative, or not at all (see the head). */
    @Override boolean meglerUndrawable() { return true; }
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
    @Override protected void finalize() throws Throwable { synchronized (this) { if (mSolid != 0) megler.Gfx.shFree(mSolid); mSolid = 0; } super.finalize(); }
}

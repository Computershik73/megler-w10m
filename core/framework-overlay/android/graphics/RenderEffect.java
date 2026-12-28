// Overlay of core/framework/gen-src/android/graphics/RenderEffect.java (tools/build-framework.sh), in place
// of the generated stub, whose effects were all empty ones.
//
// What it is: a handle of the core's (megler.Gfx.fxNew, core/src/drivers/mg_java_gfx.c), which draws a node through the effect it
// has (RenderNode.setRenderEffect; a View's is its node's). Every kind is there: a blur, a colour filter, an offset, a bitmap, a
// shader, two effects blended or chained, and a RuntimeShader over the picture. An effect holds what it is made of as it was when
// it was made, as Android's does: a RuntimeShader's uniforms set later change nothing in it.
//
// It knows besides the blur it amounts to, for a view with no list of its own (a TextureView, a WebView): such a one is drawn
// into a layer that is put onto the picture blurred (android.view.View.drawFromParent), its other kinds left out. A blur whose
// input is a blur, or two chained, is one blur of both there, as two Gaussians make one: their standard deviations
// (0.57735 * radius + 0.5, as Skia takes a radius) add as squares.
//
// Why. Instagram's sign-up screen is pastel patches blurred into one another by RenderEffect.createBlurEffect on views
// (the "filter" of its Bloks and React Native views, View.setRenderEffect), and they were drawn sharp: hard-edged bands. Compose
// blurs by its layers' nodes (Modifier.blur, graphicsLayer's renderEffect), which drew nothing of an effect, and Cobo's top bar is
// a RuntimeShader over what is behind it (#129).
package android.graphics;

public final class RenderEffect {
    // The core's kinds (mg_java_gfx.c, FX_*).
    private static final int BLUR = 1, PAINT = 2, OFFSET = 3, LIST = 4, BLEND = 5, CHAIN = 7;
    /** As wide as a shader's colours are drawn, which are everywhere: the clip cuts them. */
    private static final float FAR = 1 << 15;

    private long mNative;
    private final float mBlurX, mBlurY; // Android's radii of the blur this effect amounts to; 0 for none
    private final boolean mClamp;       // what lies beyond the edge is the edge carried on, not transparent (DECAL)

    private RenderEffect(long effect, float blurX, float blurY, boolean clamp) {
        mNative = effect;
        mBlurX = blurX;
        mBlurY = blurY;
        mClamp = clamp;
    }
    private RenderEffect(long effect, RenderEffect input) { this(effect, input == null ? 0 : input.mBlurX, input == null ? 0 : input.mBlurY, input != null && input.mClamp); }

    protected RenderEffect() { this(0, null); }

    @Override protected void finalize() throws Throwable {
        if (mNative != 0) megler.Gfx.fxFree(mNative);
        mNative = 0;
        super.finalize();
    }

    /** Megler: the core's effect; 0 for one that does nothing. */
    long meglerNative() { return mNative; }
    /** Megler: the radii of the blur the effect amounts to (0 for none), and whether its edge is clamped. */
    public float meglerBlurX() { return mBlurX; }
    public float meglerBlurY() { return mBlurY; }
    public boolean meglerClamp() { return mClamp; }
    public boolean meglerBlurs() { return mBlurX > 0 || mBlurY > 0; }

    private static float sigma(float radius) { return radius > 0 ? 0.57735f * radius + 0.5f : 0; }
    private static float radius(float sigma) { return sigma > 0.5f ? (sigma - 0.5f) / 0.57735f : 0; }
    /** A blur of radius r over one of radius s: one Gaussian whose variance is the sum of theirs. */
    private static float both(float r, float s) {
        if (r <= 0) return s;
        if (s <= 0) return r;
        float a = sigma(r), b = sigma(s);
        return radius((float) Math.sqrt(a * a + b * b));
    }
    private static RenderEffect over(long effect, RenderEffect input, float blurX, float blurY, boolean clamp) {
        if (input == null) return new RenderEffect(effect, blurX, blurY, clamp);
        return new RenderEffect(effect, both(blurX, input.mBlurX), both(blurY, input.mBlurY), blurX > 0 || blurY > 0 ? clamp : input.mClamp);
    }
    private static long of(RenderEffect e) { return e == null ? 0 : e.mNative; }

    public static RenderEffect createBlurEffect(float radiusX, float radiusY, Shader.TileMode edge) { return createBlurEffect(radiusX, radiusY, null, edge); }
    public static RenderEffect createBlurEffect(float radiusX, float radiusY, RenderEffect input, Shader.TileMode edge) {
        final float x = Math.max(0, radiusX), y = Math.max(0, radiusY);
        final boolean clamp = edge != null && edge != Shader.TileMode.DECAL;
        return over(megler.Gfx.fxNew(BLUR, new float[] { x, y, clamp ? 1 : 0 }, null, 0, of(input), 0), input, x, y, clamp);
    }
    public static RenderEffect createChainEffect(RenderEffect outer, RenderEffect inner) {
        final long o = of(outer), i = of(inner);
        final long made = o == 0 || i == 0 ? megler.Gfx.fxNew(OFFSET, null, null, 0, o != 0 ? o : i, 0) : megler.Gfx.fxNew(CHAIN, null, null, 0, o, i);
        return outer == null ? new RenderEffect(made, inner) : over(made, inner, outer.mBlurX, outer.mBlurY, outer.mClamp);
    }
    public static RenderEffect createColorFilterEffect(ColorFilter filter) { return createColorFilterEffect(filter, null); }
    public static RenderEffect createColorFilterEffect(ColorFilter filter, RenderEffect input) {
        final Paint p = new Paint();
        p.setColorFilter(filter);
        return new RenderEffect(megler.Gfx.fxNew(PAINT, null, p.mP, 0, of(input), 0), input);
    }
    public static RenderEffect createOffsetEffect(float dx, float dy) { return createOffsetEffect(dx, dy, null); }
    public static RenderEffect createOffsetEffect(float dx, float dy, RenderEffect input) {
        return new RenderEffect(megler.Gfx.fxNew(OFFSET, new float[] { dx, dy, 0 }, null, 0, of(input), 0), input);
    }
    public static RenderEffect createBitmapEffect(Bitmap bitmap) { return createBitmapEffect(bitmap, null, new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight())); }
    public static RenderEffect createBitmapEffect(Bitmap bitmap, Rect src, Rect dst) {
        final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        final Rect to = new Rect(dst);
        return drawn(c -> c.drawBitmap(bitmap, src, to, p));
    }
    public static RenderEffect createBlendModeEffect(RenderEffect dst, RenderEffect src, BlendMode mode) {
        final Paint p = new Paint();
        p.setBlendMode(mode);
        return new RenderEffect(megler.Gfx.fxNew(BLEND, null, p.mP, 0, dst.mNative, src.mNative), src);
    }
    public static RenderEffect createRuntimeShaderEffect(RuntimeShader shader, String input) { return new RenderEffect(shader.meglerEffect(input), null); }
    public static RenderEffect createShaderEffect(Shader shader) {
        if (shader instanceof RuntimeShader) return new RenderEffect(((RuntimeShader) shader).meglerEffect(null), null);
        final Paint p = new Paint();
        p.setShader(shader);
        return drawn(c -> c.drawRect(-FAR, -FAR, FAR, FAR, p));
    }

    /** An effect that is what `draw` draws, whatever it is given. */
    private static RenderEffect drawn(java.util.function.Consumer<Canvas> draw) {
        final Picture p = new Picture();
        draw.accept(p.beginRecording(1, 1));
        p.endRecording();
        final long e = megler.Gfx.fxNew(LIST, null, null, p.meglerList(), 0, 0);
        p.close();
        return new RenderEffect(e, null);
    }
}

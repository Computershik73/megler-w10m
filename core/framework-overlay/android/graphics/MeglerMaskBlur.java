package android.graphics;

/**
 * A BlurMaskFilter's blur of a mask in memory, for Bitmap.extractAlpha: three box blurs one after another each way, which come
 * near a normal distribution, their width by its standard deviation as Skia takes it (0.57735 * radius + 0.5); where that width
 * is even, two of it, each half a pixel to the other side, and one a pixel wider. (What is drawn with such a filter is blurred by
 * the shell: core/src/drivers/mg_java_gfx.c, "A paint's blur".)
 */
final class MeglerMaskBlur {
    /** How much larger the blurred mask is on each side. */
    final int border;
    private final int window, spread;
    private final BlurMaskFilter.Blur style;

    private MeglerMaskBlur(float radius, BlurMaskFilter.Blur style) {
        double sigma = 0.57735 * radius + 0.5;
        window = Math.max(1, (int) Math.floor(sigma * 3 * Math.sqrt(2 * Math.PI) / 4 + 0.5));
        spread = (window & 1) == 1 ? 3 * ((window - 1) / 2) : 3 * (window / 2) - 1;
        this.style = style;
        // (A blur kept inside the shape is no larger than it.)
        border = style == BlurMaskFilter.Blur.INNER ? 0 : spread;
    }

    /** Null for a radius that blurs nothing. */
    static MeglerMaskBlur of(BlurMaskFilter f) { return f.mRadius > 0 ? new MeglerMaskBlur(f.mRadius, f.mStyle) : null; }

    /** The mask of w x h blurred, (w + 2 * border) x (h + 2 * border). */
    byte[] blur(byte[] mask, int w, int h) {
        float[] v = new float[mask.length];
        for (int i = 0; i < v.length; i++) v[i] = mask[i] & 255;
        v = lines(lines(v, h, w), w + 2 * spread, h);
        int tw = w + 2 * spread, ow = w + 2 * border, oh = h + 2 * border, in = spread - border;
        byte[] out = new byte[ow * oh];
        for (int y = 0; y < oh; y++)
            for (int x = 0; x < ow; x++) {
                float b = v[(y + in) * tw + x + in];
                if (style != BlurMaskFilter.Blur.NORMAL) {
                    int sx = x - border, sy = y - border;
                    float s = sx >= 0 && sy >= 0 && sx < w && sy < h ? mask[sy * w + sx] & 255 : 0;
                    b = style == BlurMaskFilter.Blur.SOLID ? s + b - s * b / 255 : style == BlurMaskFilter.Blur.OUTER ? b * (255 - s) / 255 : b * s / 255;
                }
                out[y * ow + x] = (byte) Math.max(0, Math.min(255, (int) (b + 0.5f)));
            }
        return out;
    }

    /* `count` lines of `length` blurred along themselves, each `spread` longer at both ends, and laid across: what were lines are columns. */
    private float[] lines(float[] v, int count, int length) {
        int n = length + 2 * spread, half = window / 2;
        float[] out = new float[n * count], a = new float[n], b = new float[n];
        for (int i = 0; i < count; i++) {
            java.util.Arrays.fill(a, 0);
            System.arraycopy(v, i * length, a, spread, length);
            if ((window & 1) == 1) {
                box(a, b, half, half);
                box(b, a, half, half);
                box(a, b, half, half);
            } else {
                box(a, b, half, half - 1);
                box(b, a, half - 1, half);
                box(a, b, half, half);
            }
            for (int k = 0; k < n; k++) out[k * count + i] = b[k];
        }
        return out;
    }

    /* Each of `to` the mean of what lies from `left` before it to `right` after it, nothing beyond the ends. */
    private static void box(float[] from, float[] to, int left, int right) {
        int n = from.length, wide = left + right + 1;
        double sum = 0;
        for (int k = 0; k < right && k < n; k++) sum += from[k];
        for (int k = 0; k < n; k++) {
            if (k + right < n) sum += from[k + right];
            to[k] = (float) (sum / wide);
            if (k - left >= 0) sum -= from[k - left];
        }
    }
}

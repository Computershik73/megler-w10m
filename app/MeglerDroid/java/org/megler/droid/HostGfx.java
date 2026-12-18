package org.megler.droid;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.text.BreakIterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Megler's drawing contract (megler_gfx_host, core/include/megler.h) done by this device's own android.graphics: the
 * native half (jni/droid_gfx.c) calls these from the app's threads, one canvas at a time, several canvases at once.
 * Each canvas of the core is a {@link Surface}: a Bitmap and a Canvas on it.
 *
 * Where the contract and Android differ, the contract is kept here: restore leaves the matrix as it was set (Android's
 * brings back the saved one), a layer's blend is its paint's, a paint arrives as its fields.
 */
final class HostGfx {
    private HostGfx() {}

    /** A canvas of the core's. */
    static final class Surface {
        final Bitmap bitmap;
        final Canvas canvas;
        final Matrix matrix = new Matrix();
        final float[] values = new float[9];

        Surface(int width, int height) {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            canvas = new Canvas(bitmap);
        }
    }

    // ------------------------------------------------------------ paints

    /** Android's PorterDuff modes by Megler's numbers (MEGLER_GFX_BLEND_*): 13 MODULATE is PorterDuff's MULTIPLY, 18
     *  (BlendMode.MULTIPLY, which keeps more of the alpha) has no mode before Android 10 and is drawn as 13. */
    private static final PorterDuff.Mode[] MODES = {
        PorterDuff.Mode.CLEAR, PorterDuff.Mode.SRC, PorterDuff.Mode.DST, PorterDuff.Mode.SRC_OVER, PorterDuff.Mode.DST_OVER,
        PorterDuff.Mode.SRC_IN, PorterDuff.Mode.DST_IN, PorterDuff.Mode.SRC_OUT, PorterDuff.Mode.DST_OUT, PorterDuff.Mode.SRC_ATOP,
        PorterDuff.Mode.DST_ATOP, PorterDuff.Mode.XOR, PorterDuff.Mode.ADD, PorterDuff.Mode.MULTIPLY, PorterDuff.Mode.SCREEN,
        PorterDuff.Mode.OVERLAY, PorterDuff.Mode.DARKEN, PorterDuff.Mode.LIGHTEN, PorterDuff.Mode.MULTIPLY,
    };
    private static final PorterDuffXfermode[] XFERMODES = new PorterDuffXfermode[MODES.length];
    static {
        for (int i = 0; i < MODES.length; i++) XFERMODES[i] = new PorterDuffXfermode(MODES[i]);
    }

    private static PorterDuff.Mode mode(int blend) {
        return blend >= 0 && blend < MODES.length ? MODES[blend] : PorterDuff.Mode.SRC_OVER;
    }

    /** Colour filters are few (an app tints its icons with a handful of colours): kept, most recent last. */
    private static final Map<Long, PorterDuffColorFilter> FILTERS = new LinkedHashMap<Long, PorterDuffColorFilter>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, PorterDuffColorFilter> e) { return size() > 256; }
    };

    private static PorterDuffColorFilter filter(int color, int blend) {
        Long key = ((long) blend << 32) | (color & 0xffffffffL);
        synchronized (FILTERS) {
            PorterDuffColorFilter f = FILTERS.get(key);
            if (f == null) {
                f = new PorterDuffColorFilter(color, mode(blend));
                FILTERS.put(key, f);
            }
            return f;
        }
    }

    private static final ThreadLocal<Paint> PAINTS = new ThreadLocal<Paint>() {
        @Override protected Paint initialValue() { return new Paint(); }
    };
    private static final ThreadLocal<Paint> PLAIN = new ThreadLocal<Paint>() {
        @Override protected Paint initialValue() { return new Paint(); }
    };

    private static final Paint.Cap[] CAPS = { Paint.Cap.BUTT, Paint.Cap.ROUND, Paint.Cap.SQUARE };
    private static final Paint.Join[] JOINS = { Paint.Join.MITER, Paint.Join.ROUND, Paint.Join.BEVEL };
    private static final Paint.Align[] ALIGNS = { Paint.Align.LEFT, Paint.Align.CENTER, Paint.Align.RIGHT };
    private static final Paint.Style[] STYLES = { Paint.Style.FILL, Paint.Style.STROKE, Paint.Style.FILL_AND_STROKE };

    /** This thread's paint, made what megler_gfx_paint says (its fields in droid_gfx.c's PAINT_ARGS order). */
    private static Paint paint(int color, int style, float strokeWidth, int flags, int cap, int join, float miter, float textSize, int align,
                               float scaleX, float skewX, float spacing, int blend, int filterMode, int filterColor, float shadowRadius,
                               float shadowDx, float shadowDy, int shadowColor, Typeface typeface, Shader shader) {
        Paint p = PAINTS.get();
        p.reset();
        p.setColor(color);
        p.setStyle(STYLES[style < 0 || style > 2 ? 0 : style]);
        p.setStrokeWidth(strokeWidth);
        p.setAntiAlias((flags & 1) != 0);
        p.setFilterBitmap((flags & 2) != 0);
        p.setFakeBoldText((flags & 4) != 0);
        p.setStrokeCap(CAPS[cap < 0 || cap > 2 ? 0 : cap]);
        p.setStrokeJoin(JOINS[join < 0 || join > 2 ? 0 : join]);
        p.setStrokeMiter(miter);
        p.setTextSize(textSize);
        p.setTextAlign(ALIGNS[align < 0 || align > 2 ? 0 : align]);
        p.setTextScaleX(scaleX);
        p.setTextSkewX(skewX);
        // (Letter spacing has a setter from Android 5.0; before it the runs are drawn without it.)
        if (spacing != 0 && Build.VERSION.SDK_INT >= 21) p.setLetterSpacing(spacing);
        if (blend != 3) p.setXfermode(XFERMODES[blend >= 0 && blend < XFERMODES.length ? blend : 3]);
        if (filterMode >= 0) p.setColorFilter(filter(filterColor, filterMode));
        if (shadowRadius > 0) p.setShadowLayer(shadowRadius, shadowDx, shadowDy, shadowColor);
        if (typeface != null) p.setTypeface(typeface);
        if (shader != null) p.setShader(shader);
        // (A shader's colours are multiplied by the paint's alpha alone: its colour's red, green and blue are not used.)
        if (shader != null) p.setColor(color | 0x00ffffff);
        return p;
    }

    // --------------------------------------------------------- canvases

    static Surface canvasNew(int width, int height) {
        try {
            return new Surface(width, height);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    static void save(Surface s) { s.canvas.save(); }

    @SuppressWarnings("deprecation")
    static void saveLayer(Surface s, boolean bounded, float l, float t, float r, float b, int alpha, int blend) {
        Paint p = PLAIN.get();
        p.reset();
        p.setAlpha(alpha);
        if (blend != 3) p.setXfermode(XFERMODES[blend >= 0 && blend < XFERMODES.length ? blend : 3]);
        s.canvas.saveLayer(bounded ? new RectF(l, t, r, b) : null, p, Canvas.ALL_SAVE_FLAG);
    }

    static void restore(Surface s) {
        s.canvas.restore();
        // (The contract's restore brings back the clip alone: the matrix stays the one last set.)
        s.canvas.setMatrix(s.matrix);
    }

    static void setMatrix(Surface s, float a, float b, float c, float d, float e, float f) {
        float[] v = s.values;
        v[0] = a; v[1] = b; v[2] = c;
        v[3] = d; v[4] = e; v[5] = f;
        v[6] = 0; v[7] = 0; v[8] = 1;
        s.matrix.setValues(v);
        s.canvas.setMatrix(s.matrix);
    }

    @SuppressWarnings("deprecation")
    static void clipRect(Surface s, float l, float t, float r, float b, int op) {
        s.canvas.clipRect(l, t, r, b, op == 0 ? Region.Op.DIFFERENCE : Region.Op.INTERSECT);
    }

    @SuppressWarnings("deprecation")
    static void clipPath(Surface s, float[] stream, int count, int fill, int op) {
        s.canvas.clipPath(path(stream, count, fill), op == 0 ? Region.Op.DIFFERENCE : Region.Op.INTERSECT);
    }

    static void drawColor(Surface s, int color, int blend) { s.canvas.drawColor(color, mode(blend)); }

    /** A path out of the contract's stream: verbs and absolute points, as floats. */
    private static Path path(float[] v, int count, int fill) {
        Path p = new Path();
        p.setFillType(fill == 1 ? Path.FillType.EVEN_ODD : Path.FillType.WINDING);
        int i = 0;
        while (i < count) {
            int verb = (int) v[i++];
            switch (verb) {
                case 0: if (i + 2 > count) return p; p.moveTo(v[i], v[i + 1]); i += 2; break;
                case 1: if (i + 2 > count) return p; p.lineTo(v[i], v[i + 1]); i += 2; break;
                case 2: if (i + 4 > count) return p; p.quadTo(v[i], v[i + 1], v[i + 2], v[i + 3]); i += 4; break;
                case 3: if (i + 6 > count) return p; p.cubicTo(v[i], v[i + 1], v[i + 2], v[i + 3], v[i + 4], v[i + 5]); i += 6; break;
                case 4: p.close(); break;
                default: return p;
            }
        }
        return p;
    }

    private static final ThreadLocal<RectF> RECTS = new ThreadLocal<RectF>() {
        @Override protected RectF initialValue() { return new RectF(); }
    };
    private static final ThreadLocal<Rect> IRECTS = new ThreadLocal<Rect>() {
        @Override protected Rect initialValue() { return new Rect(); }
    };

    static void drawShape(Surface s, int kind, float l, float t, float r, float b, float rx, float ry, int color, int style, float strokeWidth,
                          int flags, int cap, int join, float miter, float textSize, int align, float scaleX, float skewX, float spacing,
                          int blend, int filterMode, int filterColor, float shadowRadius, float shadowDx, float shadowDy, int shadowColor,
                          Shader shader) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, align, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        shadowRadius, shadowDx, shadowDy, shadowColor, null, shader);
        RectF rect = RECTS.get();
        rect.set(l, t, r, b);
        if (shader != null) {
            synchronized (shader) { shape(s.canvas, kind, rect, rx, ry, p); }
        } else {
            shape(s.canvas, kind, rect, rx, ry, p);
        }
    }

    private static void shape(Canvas c, int kind, RectF rect, float rx, float ry, Paint p) {
        if (kind == 1) c.drawRoundRect(rect, rx, ry, p);
        else if (kind == 2) c.drawOval(rect, p);
        else c.drawRect(rect, p);
    }

    static void drawPath(Surface s, float[] stream, int count, int fill, int color, int style, float strokeWidth, int flags, int cap, int join,
                         float miter, float textSize, int align, float scaleX, float skewX, float spacing, int blend, int filterMode,
                         int filterColor, float shadowRadius, float shadowDx, float shadowDy, int shadowColor, Shader shader) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, align, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        shadowRadius, shadowDx, shadowDy, shadowColor, null, shader);
        Path path = path(stream, count, fill);
        if (shader != null) {
            synchronized (shader) { s.canvas.drawPath(path, p); }
        } else {
            s.canvas.drawPath(path, p);
        }
    }

    static void drawBitmap(Surface s, Bitmap image, float sl, float st, float sr, float sb, float dl, float dt, float dr, float db, int color,
                           int style, float strokeWidth, int flags, int cap, int join, float miter, float textSize, int align, float scaleX,
                           float skewX, float spacing, int blend, int filterMode, int filterColor, float shadowRadius, float shadowDx,
                           float shadowDy, int shadowColor) {
        Paint p = paint(color, 0, 0, flags, 0, 0, 4, 12, 0, 1, 0, 0, blend, filterMode, filterColor, 0, 0, 0, 0, null, null);
        Rect src = IRECTS.get();
        src.set(Math.round(sl), Math.round(st), Math.round(sr), Math.round(sb));
        RectF dst = RECTS.get();
        dst.set(dl, dt, dr, db);
        s.canvas.drawBitmap(image, src, dst, p);
    }

    static void drawText(Surface s, char[] text, int count, float x, float y, int color, int style, float strokeWidth, int flags, int cap, int join,
                         float miter, float textSize, int align, float scaleX, float skewX, float spacing, int blend, int filterMode,
                         int filterColor, float shadowRadius, float shadowDx, float shadowDy, int shadowColor, Typeface typeface,
                         Shader shader) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, align, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        shadowRadius, shadowDx, shadowDy, shadowColor, typeface, shader);
        if (shader != null) {
            synchronized (shader) { s.canvas.drawText(text, 0, count, x, y, p); }
        } else {
            s.canvas.drawText(text, 0, count, x, y, p);
        }
    }

    // -------------------------------------------------------------- text

    static float textMeasure(char[] text, int count, int color, int style, float strokeWidth, int flags, int cap, int join, float miter,
                             float textSize, int align, float scaleX, float skewX, float spacing, int blend, int filterMode, int filterColor,
                             float shadowRadius, float shadowDx, float shadowDy, int shadowColor, Typeface typeface) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, align, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        0, 0, 0, 0, typeface, null);
        return p.measureText(text, 0, count);
    }

    static float textMetrics(float[] out, int color, int style, float strokeWidth, int flags, int cap, int join, float miter, float textSize,
                             int align, float scaleX, float skewX, float spacing, int blend, int filterMode, int filterColor, float shadowRadius,
                             float shadowDx, float shadowDy, int shadowColor, Typeface typeface) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, align, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        0, 0, 0, 0, typeface, null);
        Paint.FontMetrics m = p.getFontMetrics();
        out[0] = Math.min(m.top, m.ascent);
        out[1] = m.ascent;
        out[2] = m.descent;
        out[3] = Math.max(m.bottom, m.descent);
        out[4] = Math.max(0, m.leading);
        return -m.ascent + m.descent + Math.max(0, m.leading);
    }

    static void textBounds(char[] text, int count, float[] out, int color, int style, float strokeWidth, int flags, int cap, int join, float miter,
                           float textSize, int align, float scaleX, float skewX, float spacing, int blend, int filterMode, int filterColor,
                           float shadowRadius, float shadowDx, float shadowDy, int shadowColor, Typeface typeface) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, 0, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        0, 0, 0, 0, typeface, null);
        Rect r = IRECTS.get();
        p.getTextBounds(text, 0, count, r);
        if (r.isEmpty()) {
            out[0] = out[1] = out[2] = out[3] = 0;
            return;
        }
        // (Wider all round by half the stroke where the style strokes, as the contract asks.)
        float grow = style != 0 ? strokeWidth / 2 : 0;
        out[0] = r.left - grow;
        out[1] = r.top - grow;
        out[2] = r.right + grow;
        out[3] = r.bottom + grow;
    }

    static int textBreak(char[] text, int count, float maxWidth, boolean words, int color, int style, float strokeWidth, int flags, int cap,
                         int join, float miter, float textSize, int align, float scaleX, float skewX, float spacing, int blend, int filterMode,
                         int filterColor, float shadowRadius, float shadowDx, float shadowDy, int shadowColor, Typeface typeface) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, align, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        0, 0, 0, 0, typeface, null);
        // A line feed ends the line and is counted in it.
        int limit = count;
        for (int i = 0; i < count; i++) {
            if (text[i] == '\n') {
                limit = i + 1;
                break;
            }
        }
        int chars = p.breakText(text, 0, limit, maxWidth, null);
        if (chars >= limit || !words) return chars >= limit ? limit : clusterEnd(text, chars);
        // Words: the longest start that ends where a line may break and fits, its spaces at the end not counted.
        BreakIterator lines = BreakIterator.getLineInstance();
        lines.setText(new String(text, 0, limit));
        int best = 0;
        for (int b = lines.next(); b != BreakIterator.DONE && b <= limit; b = lines.next()) {
            int end = b;
            while (end > 0 && (text[end - 1] == ' ' || text[end - 1] == '\n')) end--;
            if (p.measureText(text, 0, end) <= maxWidth) best = b;
            else break;
        }
        return best > 0 ? best : clusterEnd(text, chars);
    }

    /** Not inside a surrogate pair. */
    private static int clusterEnd(char[] text, int n) {
        if (n > 0 && Character.isLowSurrogate(text[n]) && Character.isHighSurrogate(text[n - 1])) return n - 1;
        return n;
    }

    static void textWidths(char[] text, int count, float[] out, int color, int style, float strokeWidth, int flags, int cap, int join, float miter,
                           float textSize, int align, float scaleX, float skewX, float spacing, int blend, int filterMode, int filterColor,
                           float shadowRadius, float shadowDx, float shadowDy, int shadowColor, Typeface typeface) {
        Paint p = paint(color, style, strokeWidth, flags, cap, join, miter, textSize, align, scaleX, skewX, spacing, blend, filterMode, filterColor,
                        0, 0, 0, 0, typeface, null);
        p.getTextWidths(text, 0, count, out);
    }

    // --------------------------------------------------------- typefaces

    static Typeface typefaceCreate(String family, int generic, int weight, boolean italic) {
        Typeface base = Typeface.create(family, Typeface.NORMAL);
        if (base == null || (base == Typeface.DEFAULT && !family.startsWith("sans"))) {
            base = generic == 1 ? Typeface.SERIF : generic == 2 ? Typeface.MONOSPACE : Typeface.SANS_SERIF;
        }
        return typefaceDerive(base, weight, italic);
    }

    static Typeface typefaceDerive(Typeface typeface, int weight, boolean italic) {
        Typeface base = typeface != null ? typeface : Typeface.DEFAULT;
        if (Build.VERSION.SDK_INT >= 28) return Api28.create(base, weight, italic);
        int style = (weight >= 600 ? Typeface.BOLD : 0) | (italic ? Typeface.ITALIC : 0);
        return Typeface.create(base, style);
    }

    /** (A class of its own, so that the older VMs never resolve what Android 9 added.) */
    private static final class Api28 {
        static Typeface create(Typeface base, int weight, boolean italic) {
            return Typeface.create(base, Math.max(1, Math.min(1000, weight)), italic);
        }
    }

    private static int fontFiles;

    static Typeface typefaceFromData(byte[] data) {
        // Android reads a font out of a file before 8.0 (from a ByteBuffer in 8.0 and later): the app's bytes are put in one.
        try {
            File dir = new File(Native.cacheDir(), "fonts");
            dir.mkdirs();
            File f;
            synchronized (HostGfx.class) { f = new File(dir, "font-" + (fontFiles++) + ".ttf"); }
            FileOutputStream out = new FileOutputStream(f);
            try { out.write(data); } finally { out.close(); }
            return Typeface.createFromFile(f);
        } catch (Throwable t) {
            return null;
        }
    }

    // ----------------------------------------------------------- shaders

    private static final Shader.TileMode[] TILES = { Shader.TileMode.CLAMP, Shader.TileMode.REPEAT, Shader.TileMode.MIRROR };

    private static Shader.TileMode tile(int t) { return TILES[t < 0 || t > 2 ? 0 : t]; }

    static Shader shaderLinear(float x0, float y0, float x1, float y1, int[] colors, float[] positions, int tile) {
        return new LinearGradient(x0, y0, x1, y1, colors, positions, tile(tile));
    }

    static Shader shaderRadial(float cx, float cy, float radius, int[] colors, float[] positions, int tile) {
        return new RadialGradient(cx, cy, Math.max(radius, 1e-3f), colors, positions, tile(tile));
    }

    static Shader shaderSweep(float cx, float cy, int[] colors, float[] positions) {
        return new SweepGradient(cx, cy, colors, positions);
    }

    static Shader shaderBitmap(Bitmap bitmap, int tile) {
        return new BitmapShader(bitmap, tile(tile), tile(tile));
    }

    static void shaderMatrix(Shader shader, boolean has, float a, float b, float c, float d, float e, float f) {
        synchronized (shader) {
            if (!has) {
                shader.setLocalMatrix(null);
                return;
            }
            Matrix m = new Matrix();
            m.setValues(new float[] { a, b, c, d, e, f, 0, 0, 1 });
            shader.setLocalMatrix(m);
        }
    }

    // ------------------------------------------------------------ images

    static int[] imageSize(byte[] data) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        return new int[] { o.outWidth, o.outHeight };
    }

    static Bitmap imageDecode(byte[] data, int width, int height) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            // (inSampleSize where the core asks for a power of two smaller: the decoder does the halving itself.)
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2;
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (b == null) return null;
            if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
            if (b.getWidth() != width || b.getHeight() != height) b = Bitmap.createScaledBitmap(b, width, height, true);
            return b;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    static byte[] imageEncode(Bitmap bitmap, int format, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean ok = bitmap.compress(format == 1 ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, Math.max(0, Math.min(100, quality)), out);
        return ok ? out.toByteArray() : null;
    }

    static Bitmap newBitmap(int width, int height) {
        try {
            return Bitmap.createBitmap(Math.max(1, width), Math.max(1, height), Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }
}

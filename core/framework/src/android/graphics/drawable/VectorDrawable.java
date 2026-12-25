package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.*;
import android.util.AttributeSet;
import android.util.FloatProperty;
import android.util.IntProperty;
import android.util.Property;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import megler.PathData;
import megler.S;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A vector drawable: groups of paths in a viewport, drawn scaled to the bounds (straight to the canvas, no cache bitmap).
 *
 * An animated vector's animators change its parts, which they know by name (part, property). The copies of a drawable share
 * their parts, and one that is animated has its own (animated).
 */
public class VectorDrawable extends Drawable {
    /* The numbers of a group and of a path, by the names that animators have for them. */
    private static final List<String> OF_GROUP = Arrays.asList("rotation", "pivotX", "pivotY", "scaleX", "scaleY", "translateX", "translateY");
    private static final int ROTATION = 0, PIVOT_X = 1, PIVOT_Y = 2, SCALE_X = 3, SCALE_Y = 4, TRANSLATE_X = 5, TRANSLATE_Y = 6;
    private static final List<String> OF_PATH = Arrays.asList("strokeWidth", "strokeAlpha", "fillAlpha", "trimPathStart", "trimPathEnd", "trimPathOffset");
    private static final int STROKE_WIDTH = 0, STROKE_ALPHA = 1, FILL_ALPHA = 2, TRIM_START = 3, TRIM_END = 4, TRIM_OFFSET = 5;

    private static class Node {
        String name;
        float[] v;
    }
    private static final class Group extends Node {
        final ArrayList<Node> kids = new ArrayList<>();
        Group() { v = new float[] { 0, 0, 0, 1, 1, 0, 0 }; }
        Group copy() {
            Group g = new Group();
            g.name = name;
            g.v = v.clone();
            for (Node n : kids) g.kids.add(n instanceof Group ? ((Group) n).copy() : ((PathNode) n).copy());
            return g;
        }
    }
    private static final class PathNode extends Node implements Cloneable {
        boolean clip, evenOdd;
        ColorStateList fill, stroke;
        Shader fillShader, strokeShader;
        float miter = 4;
        Paint.Cap cap = Paint.Cap.BUTT;
        Paint.Join join = Paint.Join.MITER;
        String data;                    /* of one with a name, which may be turned into another */
        PathData shape;                 /* what it was turned into */
        private Path mPath, mTrimmed;
        private PathMeasure mMeasure;
        PathNode() { v = new float[] { 0, 1, 1, 0, 1, 0 }; }
        PathNode copy() {
            try {
                PathNode p = (PathNode) clone();
                p.v = v.clone();
                return p;
            } catch (CloneNotSupportedException e) { throw new AssertionError(e); }
        }
        void set(Path p) {
            p.setFillType(evenOdd ? Path.FillType.EVEN_ODD : Path.FillType.WINDING);
            mPath = p;
            mTrimmed = null;
            mMeasure = null;
        }
        /*
         * The path, or a part of its first outline: from one part of its length to another, both moved on by the offset and,
         * past its end, from its beginning on. (It was drawn whole.)
         */
        Path path() {
            float from = v[TRIM_START], to = v[TRIM_END];
            if (from == 0 && to == 1) return mPath;
            if (mTrimmed != null) return mTrimmed;
            mTrimmed = new Path();
            mTrimmed.setFillType(mPath.getFillType());
            if (from == to) return mTrimmed;
            if (mMeasure == null) mMeasure = new PathMeasure(mPath, false);
            float length = mMeasure.getLength();
            from = length * ((from + v[TRIM_OFFSET]) % 1);
            to = length * ((to + v[TRIM_OFFSET]) % 1);
            if (from > to) {
                mMeasure.getSegment(from, length, mTrimmed, true);
                if (to > 0) mMeasure.getSegment(0, to, mTrimmed, true);
            } else mMeasure.getSegment(from, to, mTrimmed, true);
            return mTrimmed;
        }
    }
    private Group mRoot = new Group();
    private boolean mAnimated;          /* its parts are its own, and change */
    private float mVw, mVh;
    private int mW, mH, mAlpha = 255;
    private boolean mMirror;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public VectorDrawable() {}
    @Override public int getIntrinsicWidth() { return mW; }
    @Override public int getIntrinsicHeight() { return mH; }
    @Override public void setAlpha(int a) { if (mAlpha != a) { mAlpha = a; invalidateSelf(); } }
    @Override public int getAlpha() { return mAlpha; }
    @Override public void setColorFilter(ColorFilter f) { super.setColorFilter(f); invalidateSelf(); }
    @Override public boolean isStateful() { return super.isStateful() || any(mRoot, false); }
    @Override public boolean hasFocusStateSpecified() { return super.hasFocusStateSpecified() || any(mRoot, true); }
    private static boolean any(Group g, boolean focus) {
        for (Node n : g.kids) {
            if (n instanceof Group) { if (any((Group) n, focus)) return true; continue; }
            PathNode p = (PathNode) n;
            if (by(p.fill, focus) || by(p.stroke, focus)) return true;
        }
        return false;
    }
    private static boolean by(ColorStateList c, boolean focus) { return c != null && (focus ? c.hasFocusStateSpecified() : c.isStateful()); }
    @Override protected boolean onStateChange(int[] s) { if (!isStateful()) return false; invalidateSelf(); return true; }
    @Override public void setAutoMirrored(boolean m) { if (mMirror != m) { mMirror = m; invalidateSelf(); } }
    @Override public boolean isAutoMirrored() { return mMirror; }
    @Override public boolean onLayoutDirectionChanged(int d) { if (mMirror) invalidateSelf(); return mMirror; }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public ConstantState getConstantState() { final VectorDrawable src = this; return new ConstantState() { public Drawable newDrawable() { VectorDrawable v = new VectorDrawable(); v.copy(src); return v; } }; }
    private void copy(VectorDrawable o) {
        mRoot = o.mAnimated ? o.mRoot.copy() : o.mRoot;
        mVw = o.mVw; mVh = o.mVh; mW = o.mW; mH = o.mH;
        mAlpha = o.mAlpha; mMirror = o.mMirror;
        mTintList = o.mTintList; mTintMode = o.mTintMode;
    }
    @Override public Drawable mutate() { return this; }
    /** (Hidden.) How long a pixel is in the viewport's units: an animation's paths are followed as exactly as this asks for. */
    public float getPixelSize() { return mW <= 0 || mH <= 0 || mVw <= 0 || mVh <= 0 ? 1 : Math.min(mVw / mW, mVh / mH); }

    /* From now on its parts are its own, and may be changed. */
    void animated() { if (!mAnimated) { mRoot = mRoot.copy(); mAnimated = true; } }
    /* What an animation calls by this name: a group, a path, a clip path, or the whole picture; the last one, if several have it. */
    Object part(String name) {
        if (name == null) return null;
        Object found = find(mRoot, name);
        return found == null && name.equals(mRoot.name) ? this : found;
    }
    private static Node find(Group g, String name) {
        for (int i = g.kids.size() - 1; i >= 0; i--) {
            Node n = g.kids.get(i), in = n instanceof Group ? find((Group) n, name) : null;
            if (in != null) return in;
            if (name.equals(n.name)) return n;
        }
        return null;
    }
    /* What of such a part an animator changes, or null where it has no such thing. */
    static Property<?, ?> property(Object part, String name) {
        if (part instanceof VectorDrawable) return "alpha".equals(name) ? new Alpha() : null;
        if ("pathData".equals(name)) return part instanceof PathNode ? new Shape() : null;
        if (part instanceof PathNode && ((PathNode) part).clip) return null;
        if (part instanceof PathNode && ("fillColor".equals(name) || "strokeColor".equals(name))) return new Tone(name);
        int i = (part instanceof Group ? OF_GROUP : OF_PATH).indexOf(name);
        return i < 0 ? null : new Value(name, i);
    }
    private static final class Alpha extends FloatProperty<VectorDrawable> {
        Alpha() { super("alpha"); }
        @Override public void setValue(VectorDrawable d, float f) { d.setAlpha(Math.max(0, Math.min(255, Math.round(255 * f)))); }
        @Override public Float get(VectorDrawable d) { return d.mAlpha / 255f; }
    }
    private static final class Value extends FloatProperty<Node> {
        private final int mIndex;
        Value(String name, int index) { super(name); mIndex = index; }
        @Override public void setValue(Node n, float f) {
            if (n.v[mIndex] == f) return;
            n.v[mIndex] = f;
            if (n instanceof PathNode && mIndex >= TRIM_START) ((PathNode) n).mTrimmed = null;
        }
        @Override public Float get(Node n) { return n.v[mIndex]; }
    }
    private static final class Tone extends IntProperty<PathNode> {
        Tone(String name) { super(name); }
        private boolean fill() { return "fillColor".equals(getName()); }
        @Override public void setValue(PathNode p, int c) { if (fill()) p.fill = ColorStateList.valueOf(c); else p.stroke = ColorStateList.valueOf(c); }
        @Override public Integer get(PathNode p) { ColorStateList c = fill() ? p.fill : p.stroke; return c == null ? 0 : c.getDefaultColor(); }
    }
    private static final class Shape extends Property<PathNode, PathData> {
        Shape() { super(PathData.class, "pathData"); }
        @Override public void set(PathNode p, PathData d) { p.shape = d; p.set(d.path()); }
        /* (Its own: what was set is the animator's, which writes into it again.) */
        @Override public PathData get(PathNode p) { return p.shape != null ? PathData.between(null, p.shape, p.shape, 0) : new PathData(p.data != null ? p.data : ""); }
    }

    /** For the view dump (megler.ViewRoot): its tint, filter and alpha, and the colours of its first paths. */
    public String meglerDescribe() {
        StringBuilder b = new StringBuilder("vector ").append(mW).append('x').append(mH).append(" alpha=").append(mAlpha);
        if (mTintList != null) b.append(" tint=").append(Integer.toHexString(mTintList.getColorForState(getState(), mTintList.getDefaultColor()))).append(' ').append(mTintMode);
        if (mColorFilter != null) b.append(" filter=").append(mColorFilter.getClass().getSimpleName());
        int n = 0;
        for (Node k : mRoot.kids) {
            if (!(k instanceof PathNode) || n >= 3) continue;
            PathNode p = (PathNode) k;
            b.append(" path").append(n++).append(" fill=").append(p.fill != null ? Integer.toHexString(p.fill.getDefaultColor()) : "none")
             .append(" a=").append(p.v[FILL_ALPHA]);
        }
        return b.toString();
    }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0 || mVw <= 0 || mVh <= 0) return;
        int save = c.save();
        c.translate(b.left, b.top);
        c.clipRect(0, 0, b.width(), b.height());
        if (mAlpha < 255) c.saveLayerAlpha(0, 0, b.width(), b.height(), mAlpha);
        if (mMirror && getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL) { c.translate(b.width(), 0); c.scale(-1, 1); }
        c.scale(b.width() / mVw, b.height() / mVh);
        draw(c, mRoot, meglerTintFilter());
        c.restoreToCount(save);
    }
    private void draw(Canvas c, Group g, ColorFilter filter) {
        float[] v = g.v;
        if (v[SCALE_X] == 0 || v[SCALE_Y] == 0) return;
        int save = c.save();
        c.translate(v[TRANSLATE_X] + v[PIVOT_X], v[TRANSLATE_Y] + v[PIVOT_Y]);
        c.rotate(v[ROTATION]);
        c.scale(v[SCALE_X], v[SCALE_Y]);
        c.translate(-v[PIVOT_X], -v[PIVOT_Y]);
        for (Node n : g.kids) {
            if (n instanceof Group) { draw(c, (Group) n, filter); continue; }
            PathNode p = (PathNode) n;
            Path path = p.path();
            if (p.clip) { c.clipPath(path); continue; }
            if (ink(p.fill, p.fillShader, p.v[FILL_ALPHA], filter)) c.drawPath(path, mPaint);
            if (!ink(p.stroke, p.strokeShader, p.v[STROKE_ALPHA], filter)) continue;
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(p.v[STROKE_WIDTH]);           /* (none is a hairline, as on Android) */
            mPaint.setStrokeCap(p.cap);
            mPaint.setStrokeJoin(p.join);
            mPaint.setStrokeMiter(p.miter);
            c.drawPath(path, mPaint);
        }
        c.restoreToCount(save);
    }
    /* The paint for a path's inside or its line: a gradient, or a colour if it is one that can be seen. */
    private boolean ink(ColorStateList colors, Shader shader, float alpha, ColorFilter filter) {
        int color = shader != null ? 0xFF000000 : colors != null ? colors.getColorForState(getState(), colors.getDefaultColor()) : 0;
        if (color >>> 24 == 0) return false;
        mPaint.reset();
        mPaint.setAntiAlias(true);
        mPaint.setColor(color & 0xFFFFFF | Math.round((color >>> 24) * Math.max(0, Math.min(1, alpha))) << 24);
        mPaint.setShader(shader);
        mPaint.setColorFilter(filter);
        return true;
    }

    /** The alpha of its strongest path where it is drawn in black alone and has no tint -- an icon made for a light screen (Resources.nightIcon) --, else 0. */
    public int meglerBlack() { return mTintList == null ? Math.max(0, black(mRoot)) : 0; }
    /* The alpha of a group's strongest path, all of them black; less than none once one is drawn in anything else. */
    private static int black(Group g) {
        int most = 0;
        for (Node k : g.kids) {
            int one = 0;
            if (k instanceof Group) one = black((Group) k);
            else if (!((PathNode) k).clip) {
                PathNode p = (PathNode) k;
                if (p.fillShader != null || p.strokeShader != null) return -1;
                for (ColorStateList c : new ColorStateList[] { p.fill, p.stroke }) {
                    if (c == null || c.getDefaultColor() >>> 24 == 0) continue;
                    if (c.isStateful() || (c.getDefaultColor() & 0xFFFFFF) != 0) return -1;
                    one = Math.max(one, c.getDefaultColor() >>> 24);
                }
            }
            if (one < 0) return -1;
            most = Math.max(most, one);
        }
        return most;
    }

    /** From <vector> (the parser on it): its groups, paths and clip paths. */
    public static VectorDrawable meglerInflate(Resources r, XmlPullParser p, Resources.Theme t, AttributeSet set) throws XmlPullParserException, IOException {
        VectorDrawable v = new VectorDrawable();
        v.inflate(r, p, set, t);
        return v;
    }
    public static VectorDrawable create(Resources r, int id) {
        try (android.content.res.XmlResourceParser p = r.getXml(id)) {
            int type;
            while ((type = p.next()) != XmlPullParser.START_TAG) if (type == XmlPullParser.END_DOCUMENT) throw new XmlPullParserException("No start tag found");
            return meglerInflate(r, p, null, android.util.Xml.asAttributeSet(p));
        } catch (XmlPullParserException | IOException e) {
            android.util.Log.e("VectorDrawable", "parser error", e);
            return null;
        }
    }
    @Override public void inflate(Resources r, XmlPullParser p, AttributeSet set, Resources.Theme t) throws XmlPullParserException, IOException {
        TypedArray a = obtain(r, t, set, S.VectorDrawable);
        mW = a.getDimensionPixelSize(S.VectorDrawable_width, 0);
        mH = a.getDimensionPixelSize(S.VectorDrawable_height, 0);
        mVw = a.getFloat(S.VectorDrawable_viewportWidth, mW);
        mVh = a.getFloat(S.VectorDrawable_viewportHeight, mH);
        mTintList = a.getColorStateList(S.VectorDrawable_tint);
        mTintMode = parseBlendMode(a.getInt(S.VectorDrawable_tintMode, -1), mTintMode);
        mAlpha = Math.round(a.getFloat(S.VectorDrawable_alpha, 1) * 255);
        mMirror = a.getBoolean(S.VectorDrawable_autoMirrored, false);
        mRoot = new Group();
        mRoot.name = a.getString(S.VectorDrawable_name);
        mAnimated = false;
        a.recycle();
        ArrayList<Group> stack = new ArrayList<>();
        stack.add(mRoot);
        int depth = p.getDepth(), type;
        while ((type = p.next()) != XmlPullParser.END_DOCUMENT && !(type == XmlPullParser.END_TAG && p.getDepth() == depth)) {
            if (type == XmlPullParser.END_TAG && "group".equals(p.getName()) && stack.size() > 1) stack.remove(stack.size() - 1);
            if (type != XmlPullParser.START_TAG) continue;
            ArrayList<Node> kids = stack.get(stack.size() - 1).kids;
            AttributeSet own = android.util.Xml.asAttributeSet(p);
            switch (p.getName()) {
            case "group": { Group g = group(obtain(r, t, own, S.VectorDrawableGroup)); kids.add(g); stack.add(g); break; }
            case "path": kids.add(path(r, t, obtain(r, t, own, S.VectorDrawablePath))); break;
            case "clip-path": {
                a = obtain(r, t, own, S.VectorDrawableClipPath);
                PathNode n = new PathNode();
                n.clip = true;
                outline(n, a.getString(S.VectorDrawableClipPath_name), a.getString(S.VectorDrawableClipPath_pathData));
                a.recycle();
                kids.add(n);
                break;
            }
            }
        }
    }
    private static Group group(TypedArray a) {
        Group g = new Group();
        g.name = a.getString(S.VectorDrawableGroup_name);
        g.v[ROTATION] = a.getFloat(S.VectorDrawableGroup_rotation, 0);
        g.v[PIVOT_X] = a.getFloat(S.VectorDrawableGroup_pivotX, 0);
        g.v[PIVOT_Y] = a.getFloat(S.VectorDrawableGroup_pivotY, 0);
        g.v[SCALE_X] = a.getFloat(S.VectorDrawableGroup_scaleX, 1);
        g.v[SCALE_Y] = a.getFloat(S.VectorDrawableGroup_scaleY, 1);
        g.v[TRANSLATE_X] = a.getFloat(S.VectorDrawableGroup_translateX, 0);
        g.v[TRANSLATE_Y] = a.getFloat(S.VectorDrawableGroup_translateY, 0);
        a.recycle();
        return g;
    }
    private static PathNode path(Resources r, Resources.Theme t, TypedArray a) {
        PathNode n = new PathNode();
        n.evenOdd = a.getInt(S.VectorDrawablePath_fillType, 0) == 1;
        outline(n, a.getString(S.VectorDrawablePath_name), a.getString(S.VectorDrawablePath_pathData));
        n.fill = colorOrNull(r, a, S.VectorDrawablePath_fillColor, t);
        n.stroke = colorOrNull(r, a, S.VectorDrawablePath_strokeColor, t);
        n.fillShader = gradientOrNull(r, a, S.VectorDrawablePath_fillColor, t);
        n.strokeShader = gradientOrNull(r, a, S.VectorDrawablePath_strokeColor, t);
        n.v[FILL_ALPHA] = a.getFloat(S.VectorDrawablePath_fillAlpha, 1);
        n.v[STROKE_ALPHA] = a.getFloat(S.VectorDrawablePath_strokeAlpha, 1);
        n.v[STROKE_WIDTH] = a.getFloat(S.VectorDrawablePath_strokeWidth, 0);
        n.v[TRIM_START] = a.getFloat(S.VectorDrawablePath_trimPathStart, 0);
        n.v[TRIM_END] = a.getFloat(S.VectorDrawablePath_trimPathEnd, 1);
        n.v[TRIM_OFFSET] = a.getFloat(S.VectorDrawablePath_trimPathOffset, 0);
        n.miter = a.getFloat(S.VectorDrawablePath_strokeMiterLimit, 4);
        int cap = a.getInt(S.VectorDrawablePath_strokeLineCap, 0), join = a.getInt(S.VectorDrawablePath_strokeLineJoin, 0);
        n.cap = cap == 1 ? Paint.Cap.ROUND : cap == 2 ? Paint.Cap.SQUARE : Paint.Cap.BUTT;
        n.join = join == 1 ? Paint.Join.ROUND : join == 2 ? Paint.Join.BEVEL : Paint.Join.MITER;
        a.recycle();
        return n;
    }
    private static void outline(PathNode n, String name, String data) {
        n.name = name;
        if (name != null) n.data = data;
        n.set(PathData.parse(data));
    }
    private static TypedArray obtain(Resources r, Resources.Theme t, AttributeSet s, int[] attrs) { return t != null ? t.obtainStyledAttributes(s, attrs, 0, 0) : r.obtainAttributes(s, attrs); }
    private static ColorStateList colorOrNull(Resources r, TypedArray a, int i, Resources.Theme t) {
        android.util.TypedValue v = a.peekValue(i);
        if (v == null) return null;
        if (v.type >= android.util.TypedValue.TYPE_FIRST_INT && v.type <= android.util.TypedValue.TYPE_LAST_INT) return ColorStateList.valueOf(v.data);
        if (v.type == android.util.TypedValue.TYPE_STRING && v.string != null && v.string.toString().endsWith(".xml")) {
            try {
                android.content.res.XmlResourceParser x = r.meglerXml(v.string.toString(), v.resourceId);
                int e; while ((e = x.next()) != XmlPullParser.START_TAG && e != XmlPullParser.END_DOCUMENT) {}
                if ("gradient".equals(x.getName())) return null;
            } catch (Exception e) { return null; }
            return a.getColorStateList(i);
        }
        return null;
    }
    /** A <gradient> colour resource (aapt:attr inline gradients compile to one): a shader in viewport units. */
    private static Shader gradientOrNull(Resources r, TypedArray a, int i, Resources.Theme t) {
        android.util.TypedValue v = a.peekValue(i);
        if (v == null || v.type != android.util.TypedValue.TYPE_STRING || v.string == null || !v.string.toString().endsWith(".xml")) return null;
        try {
            android.content.res.XmlResourceParser x = r.meglerXml(v.string.toString(), v.resourceId);
            int e; while ((e = x.next()) != XmlPullParser.START_TAG && e != XmlPullParser.END_DOCUMENT) {}
            if (!"gradient".equals(x.getName())) return null;
            int[] attrs = { android.R.attr.startColor, android.R.attr.endColor, android.R.attr.type, android.R.attr.centerColor, android.R.attr.gradientRadius,
                            android.R.attr.centerX, android.R.attr.centerY, android.R.attr.startX, android.R.attr.startY, android.R.attr.endX, android.R.attr.endY, android.R.attr.tileMode };
            int[] sorted = attrs.clone(); java.util.Arrays.sort(sorted);
            TypedArray g = obtain(r, t, android.util.Xml.asAttributeSet(x), sorted);
            java.util.function.IntUnaryOperator ix = id -> java.util.Arrays.binarySearch(sorted, id);
            int type = g.getInt(ix.applyAsInt(android.R.attr.type), 0);
            ArrayList<Integer> cols = new ArrayList<>(); ArrayList<Float> offs = new ArrayList<>();
            int depth = x.getDepth(), tt;
            while ((tt = x.next()) != XmlPullParser.END_DOCUMENT && !(tt == XmlPullParser.END_TAG && x.getDepth() == depth)) {
                if (tt == XmlPullParser.START_TAG && "item".equals(x.getName())) {
                    int[] ia = { android.R.attr.color, android.R.attr.offset };
                    int[] is = ia.clone(); java.util.Arrays.sort(is);
                    TypedArray it = obtain(r, t, android.util.Xml.asAttributeSet(x), is);
                    cols.add(it.getColor(java.util.Arrays.binarySearch(is, android.R.attr.color), 0));
                    offs.add(it.getFloat(java.util.Arrays.binarySearch(is, android.R.attr.offset), 0));
                    it.recycle();
                }
            }
            int[] c; float[] o = null;
            if (!cols.isEmpty()) { c = new int[cols.size()]; o = new float[cols.size()]; for (int k = 0; k < c.length; k++) { c[k] = cols.get(k); o[k] = offs.get(k); } }
            else if (g.hasValue(ix.applyAsInt(android.R.attr.centerColor))) c = new int[] { g.getColor(ix.applyAsInt(android.R.attr.startColor), 0), g.getColor(ix.applyAsInt(android.R.attr.centerColor), 0), g.getColor(ix.applyAsInt(android.R.attr.endColor), 0) };
            else c = new int[] { g.getColor(ix.applyAsInt(android.R.attr.startColor), 0), g.getColor(ix.applyAsInt(android.R.attr.endColor), 0) };
            float sx = g.getFloat(ix.applyAsInt(android.R.attr.startX), 0), sy = g.getFloat(ix.applyAsInt(android.R.attr.startY), 0);
            float ex = g.getFloat(ix.applyAsInt(android.R.attr.endX), 0), ey = g.getFloat(ix.applyAsInt(android.R.attr.endY), 0);
            float cx = g.getFloat(ix.applyAsInt(android.R.attr.centerX), 0), cy = g.getFloat(ix.applyAsInt(android.R.attr.centerY), 0);
            float gr = g.getFloat(ix.applyAsInt(android.R.attr.gradientRadius), 0);
            int tile = g.getInt(ix.applyAsInt(android.R.attr.tileMode), 0);
            g.recycle();
            Shader.TileMode tm = tile == 1 ? Shader.TileMode.REPEAT : tile == 2 ? Shader.TileMode.MIRROR : Shader.TileMode.CLAMP;
            if (type == 1) return new RadialGradient(cx, cy, Math.max(gr, 0.001f), c, o, tm);
            if (type == 2) return new SweepGradient(cx, cy, c, o);
            return new LinearGradient(sx, sy, ex, ey, c, o, tm);
        } catch (Exception e) { return null; }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public void clearMutated() {}
    public long getNativeTree() { return 0L; }
    public void setAntiAlias(boolean p0) {}
    // ---- end of generated members
}

// Overlay of core/framework/src/android/graphics/drawable/LayerDrawable.java (tools/build-framework.sh).
// It differs in having a constant state (getConstantState, meglerNewEmpty, meglerCopy, LayerState, before the generated
// members): the original had none, as the base Drawable, and Android's has one. Why and what a copy is: the comment
// there. And its layers are given the tint's mode, as its colours, and its outline
// is its first layer's that has one. And each layer lies within the paddings of those under it (layout), a drawable of
// layers has the paddings of all of them, or its own, and what is set of a layer is answered. Everything else is the original's.
package android.graphics.drawable;

import android.graphics.*;

public class LayerDrawable extends Drawable implements Drawable.Callback {
    public static final int PADDING_MODE_NEST = 0, PADDING_MODE_STACK = 1, INSET_UNDEFINED = Integer.MIN_VALUE;
    static final class Layer {
        Drawable d;
        int id = -1, l, t, r, b, s = INSET_UNDEFINED, e = INSET_UNDEFINED, w = -1, h = -1, gravity;
        int left() { return s == INSET_UNDEFINED ? l : s; }
        int right() { return e == INSET_UNDEFINED ? r : e; }
    }
    final java.util.ArrayList<Layer> mLayers = new java.util.ArrayList<>();
    private int mPaddingMode = PADDING_MODE_NEST, mAlpha = 255;
    private final Rect mTmp = new Rect();
    /* Its own paddings, below 0 where it has none and takes its layers'; and what it says of being seen through. */
    private int mPadL = -1, mPadT = -1, mPadR = -1, mPadB = -1, mPadS = -1, mPadE = -1, mOpacity = PixelFormat.UNKNOWN;
    private boolean mAutoMirrored;

    public LayerDrawable(Drawable[] layers) { for (Drawable d : layers) add(d); } // no addLayer(): a subclass's is not called, as on Android
    LayerDrawable() {}
    public int addLayer(Drawable d) { return add(d); }
    final int add(Drawable d) { Layer l = new Layer(); l.d = d; if (d != null) d.setCallback(this); mLayers.add(l); layout(getBounds()); return mLayers.size() - 1; }
    public int getNumberOfLayers() { return mLayers.size(); }
    public Drawable getDrawable(int i) { return i >= 0 && i < mLayers.size() ? mLayers.get(i).d : null; }
    public void setDrawable(int i, Drawable d) { Layer l = mLayers.get(i); l.d = d; if (d != null) d.setCallback(this); layout(getBounds()); invalidateSelf(); }
    public int getId(int i) { return mLayers.get(i).id; }
    public void setId(int i, int id) { mLayers.get(i).id = id; }
    public int findIndexByLayerId(int id) { for (int i = 0; i < mLayers.size(); i++) if (mLayers.get(i).id == id) return i; return -1; }
    public Drawable findDrawableByLayerId(int id) { int i = findIndexByLayerId(id); return i < 0 ? null : mLayers.get(i).d; }
    public boolean setDrawableByLayerId(int id, Drawable d) { int i = findIndexByLayerId(id); if (i < 0) return false; setDrawable(i, d); return true; }
    public void setLayerInset(int i, int l, int t, int r, int b) { Layer y = mLayers.get(i); y.l = l; y.t = t; y.r = r; y.b = b; y.s = y.e = INSET_UNDEFINED; layout(getBounds()); }
    public void setLayerInsetLeft(int i, int v) { mLayers.get(i).l = v; layout(getBounds()); }
    public void setLayerInsetTop(int i, int v) { mLayers.get(i).t = v; layout(getBounds()); }
    public void setLayerInsetRight(int i, int v) { mLayers.get(i).r = v; layout(getBounds()); }
    public void setLayerInsetBottom(int i, int v) { mLayers.get(i).b = v; layout(getBounds()); }
    public void setLayerInsetStart(int i, int v) { mLayers.get(i).s = v; layout(getBounds()); }
    public void setLayerInsetEnd(int i, int v) { mLayers.get(i).e = v; layout(getBounds()); }
    public void setLayerInsetRelative(int i, int s, int t, int e, int b) { Layer y = mLayers.get(i); y.l = y.r = 0; y.s = s; y.t = t; y.e = e; y.b = b; layout(getBounds()); }
    public int getLayerInsetLeft(int i) { return mLayers.get(i).l; }
    public int getLayerInsetTop(int i) { return mLayers.get(i).t; }
    public int getLayerInsetRight(int i) { return mLayers.get(i).r; }
    public int getLayerInsetBottom(int i) { return mLayers.get(i).b; }
    public int getLayerInsetStart(int i) { return mLayers.get(i).s; }
    public int getLayerInsetEnd(int i) { return mLayers.get(i).e; }
    public int getLayerWidth(int i) { return mLayers.get(i).w; }
    public int getLayerHeight(int i) { return mLayers.get(i).h; }
    public void setLayerSize(int i, int w, int h) { Layer y = mLayers.get(i); y.w = w; y.h = h; layout(getBounds()); }
    public void setLayerWidth(int i, int w) { mLayers.get(i).w = w; layout(getBounds()); }
    public void setLayerHeight(int i, int h) { mLayers.get(i).h = h; layout(getBounds()); }
    public void setLayerGravity(int i, int g) { mLayers.get(i).gravity = g; layout(getBounds()); }
    public int getLayerGravity(int i) { return mLayers.get(i).gravity; }
    public void setPaddingMode(int m) { if (mPaddingMode != m) { mPaddingMode = m; layout(getBounds()); } }
    public int getPaddingMode() { return mPaddingMode; }
    public void setPadding(int l, int t, int r, int b) { mPadL = l; mPadT = t; mPadR = r; mPadB = b; mPadS = mPadE = -1; }
    public void setPaddingRelative(int s, int t, int e, int b) { mPadS = s; mPadT = t; mPadE = e; mPadB = b; mPadL = mPadR = -1; }
    public int getLeftPadding() { return mPadL; }
    public int getTopPadding() { return mPadT; }
    public int getRightPadding() { return mPadR; }
    public int getBottomPadding() { return mPadB; }
    public int getStartPadding() { return mPadS; }
    public int getEndPadding() { return mPadE; }
    public void setOpacity(int o) { mOpacity = o; }
    @Override public int getOpacity() {
        if (mOpacity != PixelFormat.UNKNOWN) return mOpacity;
        int all = PixelFormat.TRANSPARENT;
        boolean first = true;
        for (Layer y : mLayers) {
            if (y.d == null) continue;
            all = first ? y.d.getOpacity() : resolveOpacity(all, y.d.getOpacity());
            first = false;
        }
        return all;
    }
    @Override public void setAutoMirrored(boolean m) { mAutoMirrored = m; for (Layer y : mLayers) if (y.d != null) y.d.setAutoMirrored(m); }
    @Override public boolean isAutoMirrored() { return mAutoMirrored; }

    /* Android only lays the layers out from onBoundsChange; the setters must not call it, because apps override it
       and read layers the constructor has not added yet (Shazam's home background) */
    @Override protected void onBoundsChange(Rect b) { layout(b); }
    /*
     * Each layer in what its insets leave, by its gravity as Android's resolveGravity makes it: a layer of a size of its own
     * and no gravity of that axis at the start and top, one with no size there filling it (and one with no size at all, a
     * colour, filling it whatever its gravity). A layer of a size of its own was put in the middle: Android's Settings' tiles
     * are a circle of 36 dp with their 24 dp glyph inset by 6 dp at the start and top, and every glyph sat 3 dp right of and
     * below the circle's middle.
     *
     * And, unless they are stacked (setPaddingMode), each within the paddings of all under it: a shape that is a shadow has as its padding what
     * of it is to be seen round the card that is the next layer. (Every layer had all of the drawable: the card hid its shadow.)
     */
    private void layout(Rect b) {
        int pl = 0, pt = 0, pr = 0, pb = 0;
        for (Layer y : mLayers) {
            if (y.d == null) continue;
            mTmp.set(b.left + y.left() + pl, b.top + y.t + pt, b.right - y.right() - pr, b.bottom - y.b - pb);
            int iw = y.d.getIntrinsicWidth(), ih = y.d.getIntrinsicHeight();
            int g = resolveGravity(y.gravity, y.w, y.h, iw, ih);
            Rect out = new Rect();
            android.view.Gravity.apply(g, y.w < 0 ? iw : y.w, y.h < 0 ? ih : y.h, mTmp, out);
            y.d.setBounds(out);
            if (mPaddingMode == PADDING_MODE_NEST && y.d.getPadding(mTmp)) { pl += mTmp.left; pt += mTmp.top; pr += mTmp.right; pb += mTmp.bottom; }
        }
    }
    private static int resolveGravity(int g, int w, int h, int iw, int ih) {
        if ((g & android.view.Gravity.HORIZONTAL_GRAVITY_MASK) == 0) g |= w < 0 ? android.view.Gravity.FILL_HORIZONTAL : android.view.Gravity.START;
        if ((g & android.view.Gravity.VERTICAL_GRAVITY_MASK) == 0) g |= h < 0 ? android.view.Gravity.FILL_VERTICAL : android.view.Gravity.TOP;
        if (w < 0 && iw < 0) g |= android.view.Gravity.FILL_HORIZONTAL;
        if (h < 0 && ih < 0) g |= android.view.Gravity.FILL_VERTICAL;
        return g;
    }
    /* Every layer, as Android's: a layer's visibility (setVisible, which this drawable passes on to its layers) is a hint to
       it, and only a layer that hides itself while not visible (Fresco's RootDrawable) draws nothing then. Layers that were
       not visible were left out here, so a LayerDrawable told it was not visible drew nothing at all: Messenger's avatars
       are one (MigProfileImage's user tile: the picture's round shape, a badge and the initials, in Litho's MatrixDrawable),
       and so are ripples with their content (RippleDrawable), a view's background told it is not shown. */
    @Override public void draw(Canvas c) { for (Layer y : mLayers) if (y.d != null) y.d.draw(c); }
    /* The first layer's that has one. */
    @Override public void getOutline(Outline o) {
        for (Layer y : mLayers) {
            if (y.d == null) continue;
            y.d.getOutline(o);
            if (!o.isEmpty()) return;
        }
    }
    /* The largest of the layers' sizes with their insets; a layer of no size of its own (a shape without <size>, a colour)
       counts for nothing, its insets neither, as Android's: they made a shape layer inset by 30 pixels each side 59 wide. */
    @Override public int getIntrinsicWidth() {
        int w = -1, pads = 0;
        for (Layer y : mLayers) {
            if (y.d == null) continue;
            int own = y.w >= 0 ? y.w : y.d.getIntrinsicWidth();
            if (own >= 0) w = Math.max(w, own + y.left() + y.right() + pads);
            if (mPaddingMode == PADDING_MODE_NEST && y.d.getPadding(mTmp)) pads += mTmp.left + mTmp.right;
        }
        return w;
    }
    @Override public int getIntrinsicHeight() {
        int h = -1, pads = 0;
        for (Layer y : mLayers) {
            if (y.d == null) continue;
            int own = y.h >= 0 ? y.h : y.d.getIntrinsicHeight();
            if (own >= 0) h = Math.max(h, own + y.t + y.b + pads);
            if (mPaddingMode == PADDING_MODE_NEST && y.d.getPadding(mTmp)) pads += mTmp.top + mTmp.bottom;
        }
        return h;
    }
    /* The layers' paddings one within the other, or the largest where they are stacked; but the drawable's own, where it was given one. */
    @Override public boolean getPadding(Rect p) {
        p.set(0, 0, 0, 0);
        final Rect q = new Rect();
        for (Layer y : mLayers) {
            if (y.d == null || !y.d.getPadding(q)) continue;
            if (mPaddingMode == PADDING_MODE_NEST) p.set(p.left + q.left, p.top + q.top, p.right + q.right, p.bottom + q.bottom);
            else p.set(Math.max(p.left, q.left), Math.max(p.top, q.top), Math.max(p.right, q.right), Math.max(p.bottom, q.bottom));
        }
        final int l = mPadS >= 0 ? mPadS : mPadL, r = mPadE >= 0 ? mPadE : mPadR;
        if (l >= 0) p.left = l;
        if (mPadT >= 0) p.top = mPadT;
        if (r >= 0) p.right = r;
        if (mPadB >= 0) p.bottom = mPadB;
        return (p.left | p.top | p.right | p.bottom) != 0;
    }
    @Override public boolean isStateful() { for (Layer y : mLayers) if (y.d != null && y.d.isStateful()) return true; return false; }
    @Override public boolean hasFocusStateSpecified() { for (Layer y : mLayers) if (y.d != null && y.d.hasFocusStateSpecified()) return true; return false; }
    @Override protected boolean onStateChange(int[] s) { boolean ch = false; for (Layer y : mLayers) if (y.d != null) ch |= y.d.setState(s); if (ch) layout(getBounds()); return ch; }
    @Override protected boolean onLevelChange(int lv) { boolean ch = false; for (Layer y : mLayers) if (y.d != null) ch |= y.d.setLevel(lv); if (ch) layout(getBounds()); return ch; }
    @Override public boolean setVisible(boolean v, boolean restart) { for (Layer y : mLayers) if (y.d != null) y.d.setVisible(v, restart); return super.setVisible(v, restart); }
    @Override public void setAlpha(int a) { mAlpha = a; for (Layer y : mLayers) if (y.d != null) y.d.setAlpha(a); }
    @Override public int getAlpha() { return mAlpha; }
    @Override public void setColorFilter(ColorFilter f) { for (Layer y : mLayers) if (y.d != null) y.d.setColorFilter(f); }
    @Override public void setTintList(android.content.res.ColorStateList t) { for (Layer y : mLayers) if (y.d != null) y.d.setTintList(t); }
    @Override public void setTintBlendMode(BlendMode m) { for (Layer y : mLayers) if (y.d != null) y.d.setTintBlendMode(m); }
    @Override public void setHotspot(float x, float y) { for (Layer l : mLayers) if (l.d != null) l.d.setHotspot(x, y); }
    @Override public void setHotspotBounds(int l, int t, int r, int b) { for (Layer y : mLayers) if (y.d != null) y.d.setHotspotBounds(l, t, r, b); }
    @Override public void jumpToCurrentState() { for (Layer y : mLayers) if (y.d != null) y.d.jumpToCurrentState(); }
    @Override public Drawable mutate() { for (Layer y : mLayers) if (y.d != null) y.d.mutate(); return super.mutate(); }
    public void invalidateDrawable(Drawable who) { invalidateSelf(); }
    public void scheduleDrawable(Drawable who, Runnable what, long when) { scheduleSelf(what, when); }
    public void unscheduleDrawable(Drawable who, Runnable what) { unscheduleSelf(what); }
    /*
     * The constant state. Android's LayerDrawable has one, and apps copy a drawable through it without asking whether there
     * is one: YouTube's watch page gives each of its buttons `ripple.getConstantState().newDrawable().mutate()` of a
     * RippleDrawable it made in code as an animation starts, and stopped on the null the base Drawable's getConstantState()
     * gave. A copy (newDrawable) is a drawable of the same kind (meglerNewEmpty) with each layer's own copy at the layer's
     * id, insets, size and gravity -- or the layer itself where it has no constant state, as DrawableContainer's copy does.
     * Android's has a state only where each layer has one (canConstantState); this one has one whatever its layers are,
     * as the container's, since several of Megler's drawables have no constant state where Android's have. The state is
     * the drawable as it is when the copy is asked for, not as it was when the state was.
     */
    private LayerState mMeglerState;
    @Override protected ConstantState meglerState() {
        if (mMeglerState == null) mMeglerState = new LayerState(this);
        return mMeglerState;
    }
    /** A new drawable of this one's kind with no layers yet, for a copy: meglerCopy gives it the layers' copies. */
    LayerDrawable meglerNewEmpty(android.content.res.Resources res) { return new LayerDrawable(); }
    final LayerDrawable meglerCopy(android.content.res.Resources res) {
        LayerDrawable c = meglerNewEmpty(res);
        for (Layer y : mLayers) {
            ConstantState s = y.d != null ? y.d.getConstantState() : null;
            Layer n = new Layer();
            n.d = s != null ? s.newDrawable(res) : y.d;
            n.id = y.id; n.l = y.l; n.t = y.t; n.r = y.r; n.b = y.b; n.s = y.s; n.e = y.e; n.w = y.w; n.h = y.h; n.gravity = y.gravity;
            if (n.d != null) n.d.setCallback(c);
            c.mLayers.add(n);
        }
        c.mPaddingMode = mPaddingMode;
        c.mPadL = mPadL; c.mPadT = mPadT; c.mPadR = mPadR; c.mPadB = mPadB; c.mPadS = mPadS; c.mPadE = mPadE;
        c.mOpacity = mOpacity;
        c.mAutoMirrored = mAutoMirrored;
        if (mAlpha != 255) c.setAlpha(mAlpha);
        return c;
    }
    static final class LayerState extends ConstantState {
        private final LayerDrawable mOwner;
        LayerState(LayerDrawable owner) { mOwner = owner; }
        @Override public Drawable newDrawable() { return mOwner.meglerCopy(null); }
        @Override public Drawable newDrawable(android.content.res.Resources res) { return mOwner.meglerCopy(res); }
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public void clearMutated() {}
    public boolean isProjected() { return false; }
    // ---- end of generated members
}

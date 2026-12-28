// Added by the overlay: something dragged from a view (View.startDragAndDrop) to another of the app's, as Android's window manager has it (its
// DragDropController and DragState, and what ViewRootImpl does with the events): a text's selection, a card of a board, what Compose's
// dragAndDropSource gives. startDragAndDrop said no to everything, so a long press on a selected text only took its toolbar away.
//
// The finger that is down is the drag's from its beginning to where it is lifted: who had it is told that its touch is cancelled. Each window that
// may take what is dragged is told of the beginning and the end, and the one under the finger where it is; the views in it find out between them
// which of them has it (ViewGroup.dispatchDragEvent). What is dragged is seen under the finger, over every window, and goes back to where it was
// taken from where nobody takes it. Windows' other programs, and Megler's other apps, are not dragged to.
package megler;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipDescription;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.view.DragEvent;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;

public final class Drag {
    private static final float SEEN = 0.7071f;
    private static Drag sNow;

    private final ViewRoot mFrom;
    private final ClipData mData;
    private final ClipDescription mWhat;
    private final Object mLocal;
    private final int mFlags;
    private final ArrayList<ViewRoot> mTold = new ArrayList<>();
    private final RenderNode mShadow = new RenderNode("what is dragged");
    private final int mHoldX, mHoldY;
    private final float mBeganX, mBeganY;
    private float mX, mY, mScale = 1, mAlpha;
    private boolean mBegun;
    private ViewRoot mOver;             // the window it is over
    private View mHas;                  // the view that has it there
    private ValueAnimator mGoes;        // its shadow on its way back, or away

    private Drag(ViewRoot from, ClipData data, View.DragShadowBuilder shadow, Point size, Point hold, Object local, int flags) {
        mFrom = from;
        mData = data;
        mWhat = data != null ? data.getDescription() : null;
        mLocal = local;
        mFlags = flags;
        mHoldX = hold.x;
        mHoldY = hold.y;
        mX = mBeganX = ViewRoot.touchX();
        mY = mBeganY = ViewRoot.touchY();
        mAlpha = (flags & View.DRAG_FLAG_OPAQUE) != 0 ? 1 : SEEN;
        mShadow.setPosition(0, 0, size.x, size.y);
        draw(shadow);
    }
    private void draw(View.DragShadowBuilder shadow) {
        try { shadow.onDrawShadow(mShadow.beginRecording()); } finally { mShadow.endRecording(); }
    }

    /** View.startDragAndDrop. False where no finger is down, or something is dragged already. */
    public static boolean start(ViewRoot root, ClipData data, View.DragShadowBuilder shadow, Object local, int flags) {
        final Point size = new Point(), hold = new Point();
        shadow.onProvideShadowMetrics(size, hold);
        if (size.x < 0 || size.y < 0 || hold.x < 0 || hold.y < 0) throw new IllegalStateException("Drag shadow dimensions must not be negative");
        if (size.x == 0 || size.y == 0) {
            if (root.getView().getContext().getApplicationInfo().targetSdkVersion >= 28) throw new IllegalStateException("Drag shadow dimensions must be positive");
            size.set(1, 1);
        }
        if (sNow != null || !ViewRoot.touched()) return false;
        final Drag d = sNow = new Drag(root, data, shadow, size, hold, local, flags);
        /* (As on Android, where the window manager tells of it, after the call has returned.) */
        ViewRoot.mainHandler().post(() -> { if (sNow == d) d.begin(); });
        return true;
    }
    /** View.updateDragShadow: another picture of the same size. */
    public static void update(ViewRoot root, View.DragShadowBuilder shadow) {
        final Drag d = sNow;
        if (d == null || d.mFrom != root) return;
        d.draw(shadow);
        d.damage();
    }
    /** View.cancelDragAndDrop: nobody has it, and it goes where it is. */
    public static void cancel(ViewRoot root) {
        final Drag d = sNow;
        if (d == null || d.mFrom != root || d.mGoes != null) return;
        d.begin();
        d.goes(d.mX, d.mY, 0, 0, 195);
    }

    private void begin() {
        if (mBegun) return;
        mBegun = true;
        ViewRoot.takeTouch();
        for (ViewRoot r : ViewRoot.windows()) if (r == mFrom || (mFlags & View.DRAG_FLAG_GLOBAL) != 0) told(r);
        damage();
    }
    private void told(ViewRoot r) {
        mTold.add(r);
        tell(r, DragEvent.ACTION_DRAG_STARTED, mX, mY, false);
    }
    /** Something of it told to a window's views; whether one of them said yes. */
    private boolean tell(ViewRoot r, int action, float x, float y, boolean result) {
        final boolean placed = action != DragEvent.ACTION_DRAG_ENDED || !result;
        final DragEvent e = DragEvent.meglerObtain(action, placed ? x - r.leftOnScreen() : 0, placed ? y - r.topOnScreen() : 0, r == mFrom ? mLocal : null, mWhat,
            action == DragEvent.ACTION_DROP ? mData : null, mFlags, result);
        try {
            final boolean yes = r.getView().dispatchDragEvent(e);
            if (action == DragEvent.ACTION_DRAG_LOCATION && !e.meglerAsked()) has(null, e);
            return yes;
        } catch (RuntimeException x2) {
            android.util.Log.e("ViewRoot", "a view threw where something is dragged", x2);
            return false;
        } finally { e.recycle(); }
    }
    /** From a view that is being told where it is (View.dispatchDragEvent): that one has it now. The one that had it, and this one, hear of it. */
    public static void has(View v, DragEvent e) { final Drag d = sNow; if (d != null) d.focus(v, e); }
    private void focus(View v, DragEvent e) {
        final View was = mHas;
        if (was == v) return;
        mHas = v;
        final DragEvent o = DragEvent.obtain(e);
        if (was != null) was.meglerDragged(o, DragEvent.ACTION_DRAG_EXITED);
        if (v != null) v.meglerDragged(o, DragEvent.ACTION_DRAG_ENTERED);
        o.recycle();
    }

    /** A touch, before any window has it: the drag's while there is one. */
    static boolean touch(MotionEvent e) {
        final Drag d = sNow;
        if (d == null || d.mGoes != null) return false;
        d.begin();
        switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
            /* (The end of the touch before was never seen.) */
            d.back();
            return false;
        case MotionEvent.ACTION_MOVE: d.move(e.getRawX(), e.getRawY()); break;
        case MotionEvent.ACTION_POINTER_UP: if (e.getActionIndex() != 0) break;
        case MotionEvent.ACTION_UP: d.drop(e.getRawX(), e.getRawY()); break;
        case MotionEvent.ACTION_CANCEL: d.back(); break;
        default: break;
        }
        return true;
    }
    private void move(float x, float y) {
        damage();
        mX = x;
        mY = y;
        damage();
        final ViewRoot r = under();
        left(r);
        if (r != null) tell(r, DragEvent.ACTION_DRAG_LOCATION, x, y, false);
    }
    private ViewRoot under() {
        final ViewRoot r = ViewRoot.windowAt(mX, mY);
        return r != null && mTold.contains(r) ? r : null;
    }
    /** It is over this window now, or over none: the view that had it in another has it no more. */
    private void left(ViewRoot r) {
        if (mOver == r) return;
        if (mOver != null && mHas != null) {
            final DragEvent e = DragEvent.meglerObtain(DragEvent.ACTION_DRAG_EXITED, 0, 0, null, mWhat, null, mFlags, false);
            focus(null, e);
            e.recycle();
        }
        mOver = r;
    }
    private void drop(float x, float y) {
        damage();
        mX = x;
        mY = y;
        final ViewRoot r = under();
        left(r);
        if (r != null && tell(r, DragEvent.ACTION_DROP, x, y, false)) over(true); else back();
    }

    /** Nobody took it: it goes back to where it was taken from. */
    private void back() {
        final double far = Math.hypot(mBeganX - mX, mBeganY - mY) / Math.max(1, Math.hypot(ViewRoot.screenW(), ViewRoot.screenH()));
        goes(mBeganX, mBeganY, 1, mAlpha / 2, 195 + (long) (far * 180));
    }
    private void goes(final float x, final float y, final float scale, final float alpha, long ms) {
        final float x0 = mX, y0 = mY, scale0 = mScale, alpha0 = mAlpha;
        final float dropX = mX, dropY = mY;
        mGoes = ValueAnimator.ofFloat(0, 1);
        mGoes.setDuration(ms);
        mGoes.setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f));
        mGoes.addUpdateListener(a -> {
            final float f = (Float) a.getAnimatedValue();
            damage();
            mX = x0 + (x - x0) * f;
            mY = y0 + (y - y0) * f;
            mScale = scale0 + (scale - scale0) * f;
            mAlpha = alpha0 + (alpha - alpha0) * f;
            damage();
        });
        mGoes.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) { damage(); mX = dropX; mY = dropY; over(false); }
        });
        mGoes.start();
    }
    private void over(boolean taken) {
        damage();
        sNow = null;
        for (ViewRoot r : mTold) if (r.isAttached()) tell(r, DragEvent.ACTION_DRAG_ENDED, mX, mY, taken);
        mHas = null;
        mShadow.discardDisplayList();
    }

    // ---- what is seen of it
    private RectF box() {
        final float w = mShadow.getWidth() * mScale, h = mShadow.getHeight() * mScale;
        final RectF b = new RectF(mX - mHoldX * mScale, mY - mHoldY * mScale, 0, 0);
        b.right = b.left + w;
        b.bottom = b.top + h;
        b.inset(-1, -1);
        return b;
    }
    private void damage() { if (mBegun) ViewRoot.damage(box()); }
    static void draw(Canvas c) {
        final Drag d = sNow;
        if (d == null || !d.mBegun || !(d.mScale > 0)) return;
        final int save = c.save();
        c.translate(d.mX - d.mHoldX * d.mScale, d.mY - d.mHoldY * d.mScale);
        if (d.mScale != 1) c.scale(d.mScale, d.mScale);
        d.mShadow.setAlpha(d.mAlpha);
        c.drawRenderNode(d.mShadow);
        c.restoreToCount(save);
    }
    /** A window that goes is told of nothing more. */
    static void gone(ViewRoot r) {
        final Drag d = sNow;
        if (d == null) return;
        d.mTold.remove(r);
        if (d.mOver == r) { d.mOver = null; d.mHas = null; }
    }
}

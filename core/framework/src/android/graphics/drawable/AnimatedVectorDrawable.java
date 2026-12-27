package android.graphics.drawable;

import android.animation.Animator;
import android.animation.AnimatorInflater;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.*;
import android.util.AttributeSet;
import android.util.Log;
import android.util.Property;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import megler.S;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A vector drawable whose parts are moved: an <animated-vector>'s drawable, and an animator for each part a <target> names. The
 * animators are read when one of the drawable's copies is first started; a copy that is has its own and parts of its own.
 *
 * It behaves as with Android's render thread, which plays them there: every start finds all of them at their first values, also
 * those that begin later; one that plays goes on when it is started, and turns round where it is when it is reversed. What
 * cannot be animated is left out with a line in the log, where Android ends an app made for its 7.0 or later.
 */
public class AnimatedVectorDrawable extends Drawable implements Animatable2, Drawable.Callback {
    private static final String TAG = "AnimatedVectorDrawable";
    /* What moves which part, for all copies of a drawable. */
    private static final class Motion {
        Resources resources;
        Resources.Theme theme;
        float pixel = 1;
        final ArrayList<String> parts = new ArrayList<>();
        final ArrayList<Integer> ids = new ArrayList<>();
        private Animator[] mAnimators;

        /* The animators of one picture. */
        List<Animator> of(VectorDrawable d, ValueAnimator.AnimatorUpdateListener redraw) {
            if (mAnimators == null) {
                mAnimators = new Animator[ids.size()];
                for (int i = 0; i < mAnimators.length; i++) {
                    try {
                        mAnimators[i] = AnimatorInflater.loadAnimator(resources, theme, ids.get(i), pixel);
                    } catch (RuntimeException e) {
                        Log.e(TAG, "the animator of \"" + parts.get(i) + "\" cannot be read", e);
                    }
                }
                resources = null;
                theme = null;
            }
            d.animated();
            List<Animator> all = new ArrayList<>();
            for (int i = 0; i < mAnimators.length; i++) {
                Object part = d.part(parts.get(i));
                if (part == null) Log.w(TAG, "Target with the name \"" + parts.get(i) + "\" cannot be found in the VectorDrawable to be animated.");
                if (part == null || mAnimators[i] == null) continue;
                Animator a = mAnimators[i].clone();
                aim(a, part, redraw);
                all.add(a);
            }
            return all;
        }
        private static void aim(Animator a, Object part, ValueAnimator.AnimatorUpdateListener redraw) {
            if (a instanceof AnimatorSet) for (Animator child : ((AnimatorSet) a).getChildAnimations()) aim(child, part, redraw);
            if (a instanceof ObjectAnimator) {
                for (PropertyValuesHolder h : ((ObjectAnimator) a).getValues()) {
                    Property<?, ?> p = VectorDrawable.property(part, h.getPropertyName());
                    if (p != null && sameType(h.getValueType(), p.getType())) h.setProperty(p);
                    else Log.w(TAG, "\"" + h.getPropertyName() + "\" of a " + part.getClass().getSimpleName() + " is not animated by " + h.getValueType());
                }
                a.setTarget(part);
            }
            if (a instanceof ValueAnimator) ((ValueAnimator) a).addUpdateListener(redraw);
        }
        private static boolean sameType(Class<?> values, Class<?> property) {
            return values == property || values == float.class && property == Float.class || values == int.class && property == Integer.class;
        }
    }

    private Drawable mVector;
    private Motion mMotion = new Motion();
    private AnimatorSet mSet;                   /* made at its first start */
    private final ArrayList<Animatable2.AnimationCallback> mCallbacks = new ArrayList<>();

    public AnimatedVectorDrawable() {}
    private AnimatedVectorDrawable(Drawable vector, Motion m) { mMotion = m; setVector(vector); }
    private void setVector(Drawable d) {
        if (mVector != null) mVector.setCallback(null);
        mVector = d;
        if (d != null) { d.setCallback(this); d.setBounds(getBounds()); }
    }
    @Override public void inflate(Resources r, XmlPullParser p, AttributeSet set, Resources.Theme t) throws XmlPullParserException, IOException {
        Motion m = new Motion();
        m.resources = r;
        m.theme = t;
        TypedArray a = obtainAttributes(r, t, set, S.AnimatedVectorDrawable);
        Drawable d = a.getDrawable(S.AnimatedVectorDrawable_drawable);
        a.recycle();
        if (d instanceof VectorDrawable) m.pixel = ((VectorDrawable) d).getPixelSize();
        int depth = p.getDepth(), type;
        while ((type = p.next()) != XmlPullParser.END_DOCUMENT && !(type == XmlPullParser.END_TAG && p.getDepth() == depth)) {
            if (type != XmlPullParser.START_TAG || !"target".equals(p.getName())) continue;
            a = obtainAttributes(r, t, android.util.Xml.asAttributeSet(p), S.AnimatedVectorDrawableTarget);
            int id = a.getResourceId(S.AnimatedVectorDrawableTarget_animation, 0);
            if (id != 0) { m.parts.add(a.getString(S.AnimatedVectorDrawableTarget_name)); m.ids.add(id); }
            a.recycle();
        }
        if (mSet != null) mSet.cancel();
        mSet = null;
        mMotion = m;
        setVector(d);
    }

    @Override public void draw(Canvas c) { if (mVector != null) mVector.draw(c); }
    @Override protected void onBoundsChange(Rect b) { if (mVector != null) mVector.setBounds(b); }
    @Override public int getIntrinsicWidth() { return mVector == null ? -1 : mVector.getIntrinsicWidth(); }
    @Override public int getIntrinsicHeight() { return mVector == null ? -1 : mVector.getIntrinsicHeight(); }
    @Override public void setAlpha(int a) { if (mVector != null) mVector.setAlpha(a); }
    @Override public int getAlpha() { return mVector == null ? 255 : mVector.getAlpha(); }
    @Override public void setColorFilter(ColorFilter f) { if (mVector != null) mVector.setColorFilter(f); }
    @Override public ColorFilter getColorFilter() { return mVector == null ? null : mVector.getColorFilter(); }
    @Override public void setTintList(android.content.res.ColorStateList t) { if (mVector != null) mVector.setTintList(t); }
    @Override public void setTintBlendMode(BlendMode m) { if (mVector != null) mVector.setTintBlendMode(m); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public boolean isStateful() { return mVector != null && mVector.isStateful(); }
    @Override protected boolean onStateChange(int[] s) { return mVector != null && mVector.setState(s); }
    @Override protected boolean onLevelChange(int level) { return mVector != null && mVector.setLevel(level); }
    @Override public boolean onLayoutDirectionChanged(int d) { return mVector != null && mVector.setLayoutDirection(d); }
    @Override public void setAutoMirrored(boolean m) { if (mVector != null) mVector.setAutoMirrored(m); }
    @Override public boolean isAutoMirrored() { return mVector != null && mVector.isAutoMirrored(); }
    @Override public Drawable mutate() { if (mVector != null) mVector.mutate(); return super.mutate(); }
    @Override public void applyTheme(Resources.Theme t) { if (mVector != null) mVector.applyTheme(t); }
    @Override public boolean canApplyTheme() { return mVector != null && mVector.canApplyTheme(); }
    @Override public void getOutline(Outline o) { if (mVector != null) mVector.getOutline(o); }
    @Override protected ConstantState meglerState() {
        final Drawable v = mVector;
        final Motion m = mMotion;
        return new ConstantState() {
            @Override public Drawable newDrawable() { return new AnimatedVectorDrawable(v != null && v.getConstantState() != null ? v.getConstantState().newDrawable() : v, m); }
            @Override public int getChangingConfigurations() { return 0; }
        };
    }
    /** An endless animation waits while nobody sees it. */
    @Override public boolean setVisible(boolean visible, boolean restart) {
        if (mSet != null && mSet.isStarted() && !mSet.canReverse()) { if (visible) mSet.resume(); else mSet.pause(); }
        if (mVector != null) mVector.setVisible(visible, restart);
        return super.setVisible(visible, restart);
    }

    private AnimatorSet set() {
        if (mSet != null) return mSet;
        mSet = AnimatorSet.meglerOfParts(mVector instanceof VectorDrawable ? mMotion.of((VectorDrawable) mVector, a -> invalidateSelf()) : new ArrayList<>());
        mSet.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationStart(Animator a) { for (AnimationCallback c : mCallbacks.toArray(new AnimationCallback[0])) c.onAnimationStart(AnimatedVectorDrawable.this); }
            @Override public void onAnimationEnd(Animator a) { for (AnimationCallback c : mCallbacks.toArray(new AnimationCallback[0])) c.onAnimationEnd(AnimatedVectorDrawable.this); }
        });
        return mSet;
    }
    /* On a thread without frames, where a view may be made, it is at its end at once: as it is when that view is attached. */
    private static boolean frames() { return android.os.Looper.myLooper() != null; }
    @Override public void start() { if (frames()) set().start(); else set().meglerPlace(true); invalidateSelf(); }
    @Override public void stop() { if (mSet != null && mSet.isStarted()) mSet.end(); }
    @Override public boolean isRunning() { return mSet != null && mSet.isStarted(); }
    public void reset() { set().meglerPlace(false); invalidateSelf(); }
    public void reverse() {
        if (!canReverse()) { Log.w(TAG, "AnimatedVectorDrawable can't reverse()"); return; }
        if (frames()) set().reverse(); else set().meglerPlace(false);
        invalidateSelf();
    }
    public boolean canReverse() { return set().canReverse(); }
    public long getTotalDuration() { return set().getTotalDuration(); }
    @Override public void registerAnimationCallback(Animatable2.AnimationCallback cb) { if (cb != null) mCallbacks.add(cb); }
    @Override public boolean unregisterAnimationCallback(Animatable2.AnimationCallback cb) { return mCallbacks.remove(cb); }
    @Override public void clearAnimationCallbacks() { mCallbacks.clear(); }

    public void invalidateDrawable(Drawable who) { invalidateSelf(); }
    public void scheduleDrawable(Drawable who, Runnable what, long when) { scheduleSelf(what, when); }
    public void unscheduleDrawable(Drawable who, Runnable what) { unscheduleSelf(what); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public void clearMutated() {}
    public void forceAnimationOnUI() {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public interface VectorDrawableAnimator {
    }
    public static class VectorDrawableAnimatorRT implements android.graphics.drawable.AnimatedVectorDrawable.VectorDrawableAnimator, android.view.NativeVectorDrawableAnimator {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public boolean canReverse() { return false; }
        public void end() {}
        public long getAnimatorNativePtr() { return (meglerProps.get("AnimatorNativePtr") instanceof Long ? (Long) meglerProps.get("AnimatorNativePtr") : 0L); }
        public long getTotalDuration() { return (meglerProps.get("TotalDuration") instanceof Long ? (Long) meglerProps.get("TotalDuration") : 0L); }
        public void init(android.animation.AnimatorSet p0) {}
        public boolean isInfinite() { return (meglerProps.get("Infinite") instanceof Boolean ? (Boolean) meglerProps.get("Infinite") : false); }
        public boolean isRunning() { return (meglerProps.get("Running") instanceof Boolean ? (Boolean) meglerProps.get("Running") : false); }
        public boolean isStarted() { return (meglerProps.get("Started") instanceof Boolean ? (Boolean) meglerProps.get("Started") : false); }
        public void onDraw(android.graphics.Canvas p0) {}
        public void pause() {}
        protected void recordLastSeenTarget(android.graphics.RecordingCanvas p0) {}
        public void removeListener(android.animation.Animator.AnimatorListener p0) {}
        public void reset() {}
        public void resume() {}
        public void reverse() {}
        public void setListener(android.animation.Animator.AnimatorListener p0) { meglerProps.put("Listener", p0); }
        public void setThreadedRendererAnimatorListener(android.animation.Animator.AnimatorListener p0) { meglerProps.put("ThreadedRendererAnimatorListener", p0); }
        public void start() {}
        protected VectorDrawableAnimatorRT() {}
    }
    // ---- end of generated nested classes
}

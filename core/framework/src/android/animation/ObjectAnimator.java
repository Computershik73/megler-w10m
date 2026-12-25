package android.animation;

import android.graphics.Path;
import android.graphics.PointF;
import android.util.Property;
import java.lang.ref.WeakReference;

/*
 * A ValueAnimator that sets its values as properties of an object, which it does not keep alive: once the app has let go
 * of the object the animation is cancelled at its next frame, as on Android.
 */
public final class ObjectAnimator extends ValueAnimator {
    private WeakReference<Object> mTarget;
    private String mPropertyName;
    private Property mProperty;
    private boolean mAutoCancel;
    public ObjectAnimator() {}
    private ObjectAnimator(Object target, String name) { setTarget(target); mPropertyName = name; }
    private <T> ObjectAnimator(T target, Property<T, ?> p) { setTarget(target); mProperty = p; }
    public static ObjectAnimator ofInt(Object t, String n, int... v) { ObjectAnimator a = new ObjectAnimator(t, n); a.setIntValues(v); return a; }
    public static <T> ObjectAnimator ofInt(T t, Property<T, Integer> p, int... v) { ObjectAnimator a = new ObjectAnimator(t, p); a.setIntValues(v); return a; }
    public static ObjectAnimator ofArgb(Object t, String n, int... v) { ObjectAnimator a = ofInt(t, n, v); a.setEvaluator(ArgbEvaluator.getInstance()); return a; }
    public static <T> ObjectAnimator ofArgb(T t, Property<T, Integer> p, int... v) { ObjectAnimator a = ofInt(t, p, v); a.setEvaluator(ArgbEvaluator.getInstance()); return a; }
    public static ObjectAnimator ofFloat(Object t, String n, float... v) { ObjectAnimator a = new ObjectAnimator(t, n); a.setFloatValues(v); return a; }
    public static <T> ObjectAnimator ofFloat(T t, Property<T, Float> p, float... v) { ObjectAnimator a = new ObjectAnimator(t, p); a.setFloatValues(v); return a; }
    /*
     * Two properties along a path, x and y of its points, as Android's (it was the first property at 0); and an object's
     * property along a path or through a converter (ofObject with a TypeConverter). AndroidX's transitions animate a view's
     * position along a path so (ObjectAnimatorUtils, ArcMotion), and these answered null: 99 of 205 apps (stubaudit,
     * 2026-11-23).
     */
    public static ObjectAnimator ofFloat(Object t, String x, String y, Path path) { return along(t, x, null, y, null, path, false); }
    public static <T> ObjectAnimator ofFloat(T t, Property<T, Float> x, Property<T, Float> y, Path path) { return along(t, null, x, null, y, path, false); }
    public static ObjectAnimator ofInt(Object t, String x, String y, Path path) { return along(t, x, null, y, null, path, true); }
    public static <T> ObjectAnimator ofInt(T t, Property<T, Integer> x, Property<T, Integer> y, Path path) { return along(t, null, x, null, y, path, true); }
    private static ObjectAnimator along(Object t, String xName, Property x, String yName, Property y, Path path, boolean asInt) {
        return ofPropertyValuesHolder(t, PropertyValuesHolder.ofCoordinate(xName, x, path, false, asInt, 0.5f), PropertyValuesHolder.ofCoordinate(yName, y, path, true, asInt, 0.5f));
    }
    public static ObjectAnimator ofObject(Object t, String n, TypeConverter<PointF, ?> c, Path path) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofObject(n, c, path)); }
    public static <T, V> ObjectAnimator ofObject(T t, Property<T, V> p, TypeConverter<PointF, V> c, Path path) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofObject(p, c, path)); }
    public static <T, V, P> ObjectAnimator ofObject(T t, Property<T, P> p, TypeConverter<V, P> c, TypeEvaluator<V> e, V... v) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofObject(p, c, e, v)); }
    public static ObjectAnimator ofObject(Object t, String n, TypeEvaluator e, Object... v) { ObjectAnimator a = new ObjectAnimator(t, n); a.setObjectValues(v); a.setEvaluator(e); return a; }
    public static <T, V> ObjectAnimator ofObject(T t, Property<T, V> p, TypeEvaluator<V> e, V... v) { ObjectAnimator a = new ObjectAnimator(t, p); a.setObjectValues(v); a.setEvaluator(e); return a; }
    public static ObjectAnimator ofMultiFloat(Object t, String n, float[][] v) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofMultiFloat(n, v)); }
    public static ObjectAnimator ofMultiFloat(Object t, String n, Path path) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofMultiFloat(n, path)); }
    public static <T> ObjectAnimator ofMultiFloat(Object t, String n, TypeConverter<T, float[]> c, TypeEvaluator<T> e, T... v) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofMultiFloat(n, c, e, v)); }
    public static ObjectAnimator ofMultiInt(Object t, String n, int[][] v) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofMultiInt(n, v)); }
    public static ObjectAnimator ofMultiInt(Object t, String n, Path path) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofMultiInt(n, path)); }
    public static <T> ObjectAnimator ofMultiInt(Object t, String n, TypeConverter<T, int[]> c, TypeEvaluator<T> e, T... v) { return ofPropertyValuesHolder(t, PropertyValuesHolder.ofMultiInt(n, c, e, v)); }
    public static ObjectAnimator ofPropertyValuesHolder(Object t, PropertyValuesHolder... v) { ObjectAnimator a = new ObjectAnimator(); a.setTarget(t); a.setValues(v); return a; }

    private boolean empty() { return mValues == null || mValues.length == 0; }
    @Override public void setIntValues(int... v) {
        if (empty()) setValues(mProperty != null ? PropertyValuesHolder.ofInt(mProperty, v) : PropertyValuesHolder.ofInt(mPropertyName, v));
        else super.setIntValues(v);
    }
    @Override public void setFloatValues(float... v) {
        if (empty()) setValues(mProperty != null ? PropertyValuesHolder.ofFloat(mProperty, v) : PropertyValuesHolder.ofFloat(mPropertyName, v));
        else super.setFloatValues(v);
    }
    @Override public void setObjectValues(Object... v) {
        if (empty()) setValues(mProperty != null ? PropertyValuesHolder.ofObject(mProperty, (TypeEvaluator) null, v) : PropertyValuesHolder.ofObject(mPropertyName, (TypeEvaluator) null, v));
        else super.setObjectValues(v);
    }
    public void setPropertyName(String n) {
        if (!empty()) { mValuesMap.remove(mValues[0].getPropertyName()); mValues[0].setPropertyName(n); mValuesMap.put(n, mValues[0]); }
        mPropertyName = n;
        mInitialized = false;
    }
    public void setProperty(Property p) {
        if (!empty()) { mValuesMap.remove(mValues[0].getPropertyName()); mValues[0].setProperty(p); mValuesMap.put(mPropertyName, mValues[0]); }
        if (mProperty != null) mPropertyName = p.getName();
        mProperty = p;
        mInitialized = false;
    }
    public String getPropertyName() {
        if (mPropertyName != null) return mPropertyName;
        if (mProperty != null) return mProperty.getName();
        if (empty()) return null;
        StringBuilder b = new StringBuilder();
        for (PropertyValuesHolder h : mValues) b.append(b.length() > 0 ? "," : "").append(h.getPropertyName());
        return b.toString();
    }
    @Override public void setTarget(Object t) {
        if (getTarget() == t) return;
        if (isStarted()) cancel();
        mTarget = t == null ? null : new WeakReference<>(t);
        mInitialized = false;
    }
    public Object getTarget() { return mTarget == null ? null : mTarget.get(); }
    @Override public ObjectAnimator setDuration(long d) { super.setDuration(d); return this; }

    /** One that is running gives way (is cancelled) when another of the same properties of the same object starts. */
    public void setAutoCancel(boolean c) { mAutoCancel = c; }
    boolean takesOver(ObjectAnimator running) {
        if (!running.mAutoCancel || running.getTarget() != getTarget() || empty() || running.empty() || running.mValues.length != mValues.length) return false;
        for (int i = 0; i < mValues.length; i++) {
            String name = mValues[i].getPropertyName();
            if (name == null || !name.equals(running.mValues[i].getPropertyName())) return false;
        }
        return true;
    }
    @Override public void start() {
        needLooper();
        AnimationHandler.get().autoCancel(this);
        super.start();
    }

    @Override void initAnimation() {
        if (mInitialized) return;
        Object target = getTarget();
        if (target != null && mValues != null) for (PropertyValuesHolder h : mValues) h.setupTarget(target);
        super.initAnimation();
    }
    @Override void animateValue(float f) {
        Object target = getTarget();
        if (target == null && mTarget != null) { cancel(); return; }
        super.animateValue(f);
        if (mValues != null) for (PropertyValuesHolder h : mValues) h.apply(target);
    }
    @Override public void setupStartValues() {
        initAnimation();
        Object target = getTarget();
        if (target != null && mValues != null) for (PropertyValuesHolder h : mValues) h.setupStartValue(target);
    }
    @Override public void setupEndValues() {
        initAnimation();
        Object target = getTarget();
        if (target != null && mValues != null) for (PropertyValuesHolder h : mValues) h.setupEndValue(target);
    }
    @Override public ObjectAnimator clone() { return (ObjectAnimator) super.clone(); }
    @Override public String toString() {
        StringBuilder b = new StringBuilder("ObjectAnimator@").append(Integer.toHexString(hashCode())).append(", target ").append(getTarget());
        if (mValues != null) for (PropertyValuesHolder h : mValues) b.append("\n    ").append(h);
        return b.toString();
    }
}

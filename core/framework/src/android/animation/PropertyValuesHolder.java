package android.animation;

import android.graphics.Path;
import android.graphics.PointF;
import android.util.FloatProperty;
import android.util.IntProperty;
import android.util.Log;
import android.util.Property;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;

/*
 * What one property goes through in an animation: keyframes, each a value at a fraction of the whole with a curve of its own
 * to it, or the points of a path. The values are floats, ints or objects; an evaluator finds those between two, and a
 * converter may turn them into what the property takes. They are set by a Property, or by the target's setter of the
 * property's name (setX for "x"), and a keyframe without a value has the property's own, read at the start.
 *
 * As Android's: the curve of a stretch between two keyframes is that of the later one; before the first and behind the last
 * (an overshooting interpolator) the first and the last stretch go on, a path likewise along its first and last piece; of
 * two keyframes of objects the fraction goes to the evaluator as it is. (Of keyframes only the values were kept, at equal
 * distances, and a path ended where it ended.)
 */
public class PropertyValuesHolder implements Cloneable {
    private static final String TAG = "PropertyValuesHolder";
    private static final int OBJECT = 0, FLOAT = 1, INT = 2;
    private static final TypeEvaluator sFloats = new FloatEvaluator(), sInts = new IntEvaluator();
    private static final Keyframe[] NONE = {};

    private String mName;
    private Property mProperty;
    private int mKind;
    private Class<?> mType = Object.class;      /* of the values before they are converted */
    private Keyframe[] mKeyframes = NONE;
    /* In their place a path's points (Path.approximate: a fraction of its length, x and y for each), and which of them are
       the values: the points themselves (0), their x (1) or their y (2). */
    private float[] mPath;
    private int mAxis;
    private PointF mPoint;                      /* given as each value of a path, as Android's */
    private TypeEvaluator mEvaluator;
    private TypeConverter mConverter;
    private boolean mMulti;                     /* arrays: a setter of as many parameters as they have numbers */
    private float mFloat;
    private int mInt;
    private Object mObject;
    /* The target's class the setter and the getter were looked for in. */
    private Class<?> mBound;
    private Method mSetter;

    private PropertyValuesHolder(String name) { mName = name; }
    private PropertyValuesHolder(Property p) { mProperty = p; if (p != null) mName = p.getName(); }
    public static PropertyValuesHolder ofFloat(String name, float... v) { PropertyValuesHolder h = new PropertyValuesHolder(name); h.setFloatValues(v); return h; }
    public static PropertyValuesHolder ofFloat(Property<?, Float> p, float... v) { PropertyValuesHolder h = new PropertyValuesHolder(p); h.setFloatValues(v); return h; }
    public static PropertyValuesHolder ofInt(String name, int... v) { PropertyValuesHolder h = new PropertyValuesHolder(name); h.setIntValues(v); return h; }
    public static PropertyValuesHolder ofInt(Property<?, Integer> p, int... v) { PropertyValuesHolder h = new PropertyValuesHolder(p); h.setIntValues(v); return h; }
    public static PropertyValuesHolder ofObject(String name, TypeEvaluator e, Object... v) { return new PropertyValuesHolder(name).objects(null, e, v); }
    public static <V> PropertyValuesHolder ofObject(Property p, TypeEvaluator<V> e, V... v) { return new PropertyValuesHolder(p).objects(null, e, v); }
    public static PropertyValuesHolder ofKeyframe(String name, Keyframe... k) { return new PropertyValuesHolder(name).keyframes(k); }
    public static PropertyValuesHolder ofKeyframe(Property p, Keyframe... k) { return new PropertyValuesHolder(p).keyframes(k); }
    /*
     * A holder whose values are converted before they are set, and one that follows a path, as Android's: its points
     * (PointF) converted to the property's type. AndroidX's transitions (ChangeBounds, ChangeTransform, ArcMotion) animate a
     * view's position along a path so, and these answered null: 99 of 205 apps (stubaudit, 2026-11-23).
     */
    public static <T, V> PropertyValuesHolder ofObject(Property<?, V> p, TypeConverter<T, V> c, TypeEvaluator<T> e, T... v) { return new PropertyValuesHolder(p).objects(c, e, v); }
    public static <V> PropertyValuesHolder ofObject(Property<?, V> p, TypeConverter<PointF, V> c, Path path) { return new PropertyValuesHolder(p).along(path, c); }
    public static PropertyValuesHolder ofObject(String name, TypeConverter<PointF, ?> c, Path path) { return new PropertyValuesHolder(name).along(path, c); }
    /* Several numbers at once, set by a method that takes them all (setXY(float, float), or xy itself). */
    public static PropertyValuesHolder ofMultiFloat(String name, float[][] v) { return new PropertyValuesHolder(name).multi(null, new FloatArrayEvaluator(new float[numbers(v)]), v); }
    public static PropertyValuesHolder ofMultiInt(String name, int[][] v) { return new PropertyValuesHolder(name).multi(null, new IntArrayEvaluator(new int[numbers(v)]), v); }
    public static PropertyValuesHolder ofMultiFloat(String name, Path path) { return new PropertyValuesHolder(name).along(path, new PointToFloats()).multi(); }
    public static PropertyValuesHolder ofMultiInt(String name, Path path) { return new PropertyValuesHolder(name).along(path, new PointToInts()).multi(); }
    public static <V> PropertyValuesHolder ofMultiFloat(String name, TypeConverter<V, float[]> c, TypeEvaluator<V> e, V... v) { return new PropertyValuesHolder(name).multi(c, e, v); }
    public static <V> PropertyValuesHolder ofMultiInt(String name, TypeConverter<V, int[]> c, TypeEvaluator<V> e, V... v) { return new PropertyValuesHolder(name).multi(c, e, v); }
    public static <T> PropertyValuesHolder ofMultiFloat(String name, TypeConverter<T, float[]> c, TypeEvaluator<T> e, Keyframe... k) { return new PropertyValuesHolder(name).multi(c, e, k); }
    public static <T> PropertyValuesHolder ofMultiInt(String name, TypeConverter<T, int[]> c, TypeEvaluator<T> e, Keyframe... k) { return new PropertyValuesHolder(name).multi(c, e, k); }
    /* One coordinate of a path's points (ObjectAnimator.ofFloat and ofInt of two properties and a path), `error` at most from it. */
    static PropertyValuesHolder ofCoordinate(String name, Property p, Path path, boolean y, boolean asInt, float error) {
        PropertyValuesHolder h = (p != null ? new PropertyValuesHolder(p) : new PropertyValuesHolder(name)).along(path, null);
        if (error != 0.5f) h.mPath = path.approximate(error);
        h.mAxis = y ? 2 : 1;
        h.mKind = asInt ? INT : FLOAT;
        h.mType = asInt ? int.class : float.class;
        return h;
    }

    private PropertyValuesHolder objects(TypeConverter c, TypeEvaluator e, Object... v) { mConverter = c; setObjectValues(v); mEvaluator = e; return this; }
    private PropertyValuesHolder keyframes(Keyframe... k) { setKeyframes(k); return this; }
    private PropertyValuesHolder along(Path path, TypeConverter c) {
        if (path == null || path.isEmpty()) throw new IllegalArgumentException("The path must not be null or empty");
        mPath = path.approximate(0.5f);
        mKeyframes = NONE;
        mType = PointF.class;
        mConverter = c;
        return this;
    }
    private PropertyValuesHolder multi() { mMulti = true; return this; }
    private PropertyValuesHolder multi(TypeConverter c, TypeEvaluator e, Object[] v) {
        if (v instanceof Keyframe[]) { setKeyframes((Keyframe[]) v); mKind = OBJECT; mConverter = c; mEvaluator = e; }
        else objects(c, e, v);
        return multi();
    }
    private static int numbers(Object[] v) {
        if (v.length < 2) throw new IllegalArgumentException("At least 2 values must be supplied");
        int n = 0;
        for (int i = 0; i < v.length; i++) {
            if (v[i] == null) throw new IllegalArgumentException("values must not be null");
            int length = java.lang.reflect.Array.getLength(v[i]);
            if (i > 0 && length != n) throw new IllegalArgumentException("Values must all have the same length");
            n = length;
        }
        return n;
    }

    /* Values at equal distances; one alone is where it goes, from where the property is. */
    private void spread(Keyframe[] k, int kind, Class<?> type) {
        for (int i = 0; i < k.length; i++) k[i].mFraction = k.length > 1 ? (float) i / (k.length - 1) : 1;
        mPath = null;
        mKeyframes = k;
        mKind = kind;
        mType = type;
    }
    public void setFloatValues(float... v) {
        Keyframe[] k = new Keyframe[v.length == 1 ? 2 : v.length];
        if (v.length == 1) { k[0] = Keyframe.ofFloat(0); k[1] = Keyframe.ofFloat(1, v[0]); }
        else for (int i = 0; i < v.length; i++) k[i] = Keyframe.ofFloat(0, v[i]);
        for (float f : v) if (Float.isNaN(f)) { Log.w("Animator", "Bad value (NaN) in float animator"); break; }
        spread(k, FLOAT, float.class);
    }
    public void setIntValues(int... v) {
        Keyframe[] k = new Keyframe[v.length == 1 ? 2 : v.length];
        if (v.length == 1) { k[0] = Keyframe.ofInt(0); k[1] = Keyframe.ofInt(1, v[0]); }
        else for (int i = 0; i < v.length; i++) k[i] = Keyframe.ofInt(0, v[i]);
        spread(k, INT, int.class);
    }
    public void setObjectValues(Object... v) {
        Keyframe[] k = new Keyframe[v.length == 1 ? 2 : v.length];
        if (v.length == 1) { k[0] = Keyframe.ofObject(0); k[1] = Keyframe.ofObject(1, v[0]); }
        else for (int i = 0; i < v.length; i++) k[i] = Keyframe.ofObject(0, v[i]);
        spread(k, OBJECT, v.length > 0 && v[0] != null ? v[0].getClass() : Object.class);
    }
    public void setKeyframes(Keyframe... k) {
        boolean floats = k.length > 0, ints = floats;
        for (Keyframe f : k) { floats &= f instanceof Keyframe.FloatKeyframe; ints &= f instanceof Keyframe.IntKeyframe; }
        mPath = null;
        mKeyframes = k.clone();
        mKind = floats ? FLOAT : ints ? INT : OBJECT;
        mType = k.length > 0 ? k[0].getType() : Object.class;
    }
    public void setEvaluator(TypeEvaluator e) { mEvaluator = e; }
    public void setPropertyName(String n) { mName = n; mBound = null; }
    public String getPropertyName() { return mName; }
    public void setProperty(Property p) { mProperty = p; mBound = null; }
    public void setConverter(TypeConverter c) { mConverter = c; mBound = null; }
    /* The type of the values before they are converted. */
    public Class getValueType() { return mType; }
    /* A float's or an int's holder gives 0 until it is first worked out, as Android's Float- and IntPropertyValuesHolder: never null. */
    public Object getAnimatedValue() { return mKind == FLOAT ? (Object) mFloat : mKind == INT ? (Object) mInt : mObject; }

    /** Before the first value is worked out. */
    void init() {
        if (mKind != OBJECT) return;
        if (mType == Object.class && mKeyframes.length > 0) mType = mKeyframes[0].getType();        /* known once it was read */
        if (mEvaluator == null) mEvaluator = mType == Float.class ? sFloats : mType == Integer.class ? sInts : null;
    }
    /** Whether every value is known: those read from the property are not without a target. */
    boolean hasValues() {
        for (Keyframe k : mKeyframes) if (!k.hasValue()) return false;
        return mPath != null || mKeyframes.length > 0;
    }
    void calculateValue(float f) {
        if (mKind == OBJECT) {
            Object v = valueAt(f);
            mObject = mConverter != null && v != null ? mConverter.convert(v) : v;
        } else if (mPath != null) {
            PointF p = pointAt(f);
            float v = mAxis == 1 ? p.x : p.y;
            if (mKind == FLOAT) mFloat = v; else mInt = Math.round(v);
        } else if (mKeyframes.length > 0) {
            int i = behind(f);
            if (mKeyframes.length == 1 || i == mKeyframes.length) {
                Keyframe k = mKeyframes[mKeyframes.length - 1];
                if (mKind == FLOAT) mFloat = ((Keyframe.FloatKeyframe) k).v; else mInt = ((Keyframe.IntKeyframe) k).v;
                return;
            }
            float t = within(i, f);
            if (mKind == FLOAT) {
                float a = ((Keyframe.FloatKeyframe) mKeyframes[i - 1]).v, b = ((Keyframe.FloatKeyframe) mKeyframes[i]).v;
                mFloat = mEvaluator != null ? ((Number) mEvaluator.evaluate(t, a, b)).floatValue() : a + t * (b - a);
            } else {
                int a = ((Keyframe.IntKeyframe) mKeyframes[i - 1]).v, b = ((Keyframe.IntKeyframe) mKeyframes[i]).v;
                mInt = mEvaluator != null ? ((Number) mEvaluator.evaluate(t, a, b)).intValue() : a + (int) (t * (b - a));
            }
        }
    }
    private Object valueAt(float f) {
        if (mPath != null) return pointAt(f);
        int n = mKeyframes.length;
        if (n == 0) return null;
        if (n == 1) return mKeyframes[0].getValue();
        if (n == 2) {
            TimeInterpolator curve = mKeyframes[1].getInterpolator();
            return between(curve != null ? curve.getInterpolation(f) : f, mKeyframes[0], mKeyframes[1]);
        }
        int i = behind(f);
        return i == n ? mKeyframes[n - 1].getValue() : between(within(i, f), mKeyframes[i - 1], mKeyframes[i]);
    }
    private Object between(float t, Keyframe a, Keyframe b) {
        return mEvaluator != null ? mEvaluator.evaluate(t, a.getValue(), b.getValue()) : t < 1 ? a.getValue() : b.getValue();
    }
    /* The keyframe at the end of the stretch a fraction is in; their number behind a last one that comes before 1. */
    private int behind(float f) {
        int n = mKeyframes.length;
        if (f <= 0) return 1;
        if (f >= 1) return n - 1;
        for (int i = 1; i < n; i++) if (f < mKeyframes[i].getFraction()) return i;
        return n;
    }
    /* How far through that stretch it is, by its curve. */
    private float within(int i, float f) {
        float from = mKeyframes[i - 1].getFraction(), length = mKeyframes[i].getFraction() - from;
        TimeInterpolator curve = mKeyframes[i].getInterpolator();
        if (length == 0) return 1;
        if (f <= 0 || f >= 1) return ((curve != null ? curve.getInterpolation(f) : f) - from) / length;
        f = (f - from) / length;
        return curve != null ? curve.getInterpolation(f) : f;
    }
    private PointF pointAt(float f) {
        if (mPoint == null) mPoint = new PointF();
        int last = mPath.length / 3 - 1, i = 1;
        if (last == 0) { mPoint.set(mPath[1], mPath[2]); return mPoint; }
        if (f >= 1) i = last;
        else if (f > 0) {
            int low = 1, high = last;           /* the first point behind the fraction */
            while (low < high) { int mid = (low + high) >>> 1; if (mPath[3 * mid] < f) low = mid + 1; else high = mid; }
            i = low;
        }
        int a = 3 * (i - 1), b = 3 * i;
        float length = mPath[b] - mPath[a], t = length == 0 ? 1 : (f - mPath[a]) / length;
        mPoint.set(mPath[a + 1] + t * (mPath[b + 1] - mPath[a + 1]), mPath[a + 2] + t * (mPath[b + 2] - mPath[a + 2]));
        return mPoint;
    }

    /* The methods found, by class and name: the rows of a list make the same animators over and over. */
    private static final HashMap<Class<?>, HashMap<String, Method>> sMethods = new HashMap<>();
    /* The class's own method or one it has from a class above, public or not (Android's goes by JNI for floats and ints). */
    private static Method method(Class<?> c, String name, Class<?>... parameters) {
        String key = parameters.length == 0 ? name : name + ' ' + parameters.length + ' ' + parameters[0].getName();
        synchronized (sMethods) {
            HashMap<String, Method> of = sMethods.get(c);
            if (of == null) sMethods.put(c, of = new HashMap<>());
            if (of.containsKey(key)) return of.get(key);
            Method found = null;
            for (Class<?> k = c; k != null && found == null; k = k.getSuperclass()) {
                try { found = k.getDeclaredMethod(name, parameters); found.setAccessible(true); } catch (NoSuchMethodException e) {}
            }
            if (found == null) try { found = c.getMethod(name, parameters); } catch (NoSuchMethodException e) {}
            of.put(key, found);
            return found;
        }
    }
    private String method(String prefix) { return mName == null || mName.isEmpty() ? prefix : prefix + Character.toUpperCase(mName.charAt(0)) + mName.substring(1); }
    private static final Class<?>[] FLOATS = { float.class, Float.class, Object.class }, INTS = { int.class, Integer.class, Object.class },
        BOXED_FLOATS = { float.class, Float.class, double.class, int.class, Double.class, Integer.class, Object.class },
        BOXED_INTS = { int.class, Integer.class, float.class, double.class, Float.class, Double.class, Object.class },
        BOXED_DOUBLES = { double.class, Double.class, float.class, int.class, Float.class, Integer.class, Object.class };
    private Method setter(Class<?> c, Class<?> type) {
        String set = method("set");
        if (mMulti) {
            Object v = getAnimatedValue();
            if (v == null) return null;
            Class<?>[] parameters = new Class<?>[java.lang.reflect.Array.getLength(v)];
            java.util.Arrays.fill(parameters, v.getClass().getComponentType());
            Method m = method(c, set, parameters);
            if (m == null && mName != null) m = method(c, mName, parameters);
            return m != null ? m : method(c, set, v.getClass());
        }
        Class<?>[] kinds = type == float.class ? FLOATS : type == int.class ? INTS : type == Float.class ? BOXED_FLOATS : type == Integer.class ? BOXED_INTS
            : type == Double.class ? BOXED_DOUBLES : new Class<?>[] { type, Object.class };
        for (Class<?> k : kinds) { Method m = method(c, set, k); if (m != null) return m; }
        return null;
    }
    private void bind(Object target) {
        if (mBound == target.getClass()) return;
        Class<?> type = mConverter != null && mConverter.getTargetType() != null ? mConverter.getTargetType() : mType;
        mSetter = setter(target.getClass(), type);
        if (mMulti && getAnimatedValue() == null) return;               /* not known yet of how many numbers */
        mBound = target.getClass();
        if (mSetter == null) Log.w(TAG, "Method " + method("set") + "() with type " + type + " not found on target class " + mBound);
    }

    /** The keyframes without a value given theirs, the property's, at an animation's start (and again at the next one's). */
    void setupTarget(Object target) {
        Object now = null;
        boolean read = false;
        for (Keyframe k : mKeyframes) {
            if (k.hasValue() && !k.mSetOnStart) continue;
            if (!read) { now = read(target); read = true; }
            k.setValue(now);
            k.mSetOnStart = true;
        }
    }
    void setupStartValue(Object target) { if (mKeyframes.length > 0) mKeyframes[0].setValue(read(target)); }
    void setupEndValue(Object target) { if (mKeyframes.length > 0) mKeyframes[mKeyframes.length - 1].setValue(read(target)); }
    /* Whether it ends elsewhere than it begins (LayoutTransition: a view that did not move is not animated); true where that is not known. */
    boolean meglerMoves() {
        if (mKeyframes.length == 0) return true;
        Object first = mKeyframes[0].getValue();
        return first == null || !first.equals(mKeyframes[mKeyframes.length - 1].getValue());
    }
    private Object read(Object target) {
        Object v = null;
        try {
            if (mProperty != null) {
                try { v = mProperty.get(target); }
                catch (ClassCastException e) {
                    Log.w(TAG, "No such property (" + mProperty.getName() + ") on target object " + target + ". Trying reflection instead");
                    mProperty = null;
                }
            }
            if (mProperty == null) {
                Method getter = method(target.getClass(), method("get"));
                if (getter == null) Log.w(TAG, "Method " + method("get") + "() with type null not found on target class " + target.getClass());
                else v = getter.invoke(target);
            }
        } catch (Exception e) { failed("read", target, e); }
        if (mConverter == null || v == null) return v;
        if (!(mConverter instanceof BidirectionalTypeConverter))
            throw new IllegalArgumentException("Converter " + mConverter.getClass().getName() + " must be a BidirectionalTypeConverter");
        return ((BidirectionalTypeConverter) mConverter).convertBack(v);
    }
    /** The value set. A Property is asked without a target too, as on Android: it may know its own. */
    void apply(Object target) {
        try {
            if (mProperty != null) {
                if (mKind == FLOAT && mProperty instanceof FloatProperty) ((FloatProperty) mProperty).setValue(target, mFloat);
                else if (mKind == INT && mProperty instanceof IntProperty) ((IntProperty) mProperty).setValue(target, mInt);
                else mProperty.set(target, getAnimatedValue());
                return;
            }
            if (target == null) return;
            bind(target);
            Object v = getAnimatedValue();
            if (mSetter == null || v == null) return;
            if (mMulti && mSetter.getParameterTypes()[0] != v.getClass()) {
                Object[] numbers = new Object[java.lang.reflect.Array.getLength(v)];
                for (int i = 0; i < numbers.length; i++) numbers[i] = java.lang.reflect.Array.get(v, i);
                mSetter.invoke(target, numbers);
            } else mSetter.invoke(target, v);
        } catch (Exception e) { failed("set", target, e); }
    }
    private void failed(String what, Object target, Exception e) {
        Throwable t = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        if (t instanceof Error) throw (Error) t;
        Log.w(TAG, "cannot " + what + " " + mName + (target == null ? " without a target" : " of " + target.getClass().getName()) + ": " + t);
    }

    public void getPropertyValues(PropertyValues to) {
        init();
        to.propertyName = mName;
        to.type = mType;
        to.startValue = plainAt(0);
        to.endValue = plainAt(1);
        to.dataSource = mKind != OBJECT && mPath != null || mKeyframes.length > 2 ? this::plainAt : null;
    }
    /* A value as it is before it is converted. */
    private Object plainAt(float f) {
        if (mKind == OBJECT) return valueAt(f);
        float wasFloat = mFloat;
        int wasInt = mInt;
        calculateValue(f);
        Object v = getAnimatedValue();
        mFloat = wasFloat;
        mInt = wasInt;
        return v;
    }
    @Override public PropertyValuesHolder clone() {
        try {
            PropertyValuesHolder h = (PropertyValuesHolder) super.clone();
            h.mKeyframes = new Keyframe[mKeyframes.length];
            for (int i = 0; i < mKeyframes.length; i++) h.mKeyframes[i] = mKeyframes[i].clone();
            h.mPoint = null;
            return h;
        } catch (CloneNotSupportedException e) { throw new AssertionError(); }
    }
    @Override public String toString() {
        StringBuilder b = new StringBuilder().append(mName).append(": ");
        for (Keyframe k : mKeyframes) b.append(' ').append(k.getValue()).append("  ");
        return b.toString();
    }

    private static final class PointToFloats extends TypeConverter<PointF, float[]> {
        private final float[] mXY = new float[2];
        PointToFloats() { super(PointF.class, float[].class); }
        @Override public float[] convert(PointF p) { mXY[0] = p.x; mXY[1] = p.y; return mXY; }
    }
    private static final class PointToInts extends TypeConverter<PointF, int[]> {
        private final int[] mXY = new int[2];
        PointToInts() { super(PointF.class, int[].class); }
        @Override public int[] convert(PointF p) { mXY[0] = Math.round(p.x); mXY[1] = Math.round(p.y); return mXY; }
    }
    /** What a holder is made of (hidden: Android's own animated vector drawables take their animations apart by it). */
    public static class PropertyValues {
        public String propertyName;
        public Class type;
        public Object startValue;
        public Object endValue;
        public DataSource dataSource = null;
        public interface DataSource { Object getValueAtFraction(float fraction); }
        public PropertyValues() {}
        public String toString() { return "property name: " + propertyName + ", type: " + type + ", startValue: " + startValue + ", endValue: " + endValue; }
    }
}

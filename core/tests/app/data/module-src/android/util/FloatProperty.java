package android.util;

/**
 * The step delegate-last-scope: what R8 puts into a DEX file for a class of Android's newer than its minSdkVersion that one of its own classes extends: one of that name whose initializer
 * throws. Android's own comes before it, for that one lies on the boot class path. (R8's has no members; these are what javac asks of it.)
 */
public abstract class FloatProperty<T> extends Property<T, Float> {
    static { stands(); }
    private static void stands() { throw new NoClassDefFoundError("a module's own android.util.FloatProperty in place of the framework's"); }
    public FloatProperty(String name) { super(Float.class, name); }
    public abstract void setValue(T object, float value);
}

package megler.test.data;

/** The step delegate-last-scope: a class of the module alone, whose Twin is the one its loader finds first; and boot-loader-framework: one that names a class of the framework. */
public final class ModuleProbe {
    private ModuleProbe() {}
    public static String twin() { return Twin.who(); }
    public static String of(android.content.Context c) { return c.getPackageName(); }
    /** The name a property of the module's own gives, whose class extends one of the framework's that the module has a stand-in of as well. */
    public static String ring() { return new Ring().getName(); }
    private static final class Ring extends android.util.FloatProperty<Object> {
        Ring() { super("ring"); }
        @Override public void setValue(Object o, float v) {}
        @Override public Float get(Object o) { return 0f; }
    }
}

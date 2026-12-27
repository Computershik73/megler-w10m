package megler.test.data;

/** The step delegate-last-scope: a class of the module alone, whose Twin is the one its loader finds first; and boot-loader-framework: one that names a class of the framework. */
public final class ModuleProbe {
    private ModuleProbe() {}
    public static String twin() { return Twin.who(); }
    public static String of(android.content.Context c) { return c.getPackageName(); }
}

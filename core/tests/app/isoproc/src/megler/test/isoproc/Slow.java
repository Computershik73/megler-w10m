package megler.test.isoproc;

/** A library whose JNI_OnLoad takes a second (jni/slowload.c), and a native method of it. */
final class Slow {
    private Slow() {}
    static void load() { System.loadLibrary("slowload"); }
    static native int value();
}

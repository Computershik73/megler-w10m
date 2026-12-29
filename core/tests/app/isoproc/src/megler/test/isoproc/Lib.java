package megler.test.isoproc;

/** The app's native library (jni/isoproc.c), a copy of its own in each process. */
final class Lib {
    static { System.loadLibrary("isoproc"); }
    private Lib() {}
    static native int bump();
    static native int pid();
    static native int threadOwn();
    static native void exitSoon(int status);
    static native int hold();
    static native int ask();
    static native void stay();
    static native int statmKb();
    static native int named(String name);
    static native void crashSoon(int how);
    /** Calls `r`, a method of Java's, out of its native code. */
    static native void through(Runnable r);
    /** _exits where it is called. */
    static native void exitHere(int status);
}

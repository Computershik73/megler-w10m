package megler.test.forks;

/** The steps, in native code (jni/forks.c): 0, or a number that says where it went wrong. */
final class Lib {
    static { System.loadLibrary("forks"); }

    static native int plain();
    static native int works();
    static native int pipe();
    static native int file(String path);
    static native int trace();
    static native int lives(int ms);
}

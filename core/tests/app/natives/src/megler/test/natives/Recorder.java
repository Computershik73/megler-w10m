package megler.test.natives;

/** Native code's recorder (jni/recorder.c), of an app whose user lets it record, and does not. */
final class Recorder {
    static { System.loadLibrary("recorder"); }
    private Recorder() {}

    /** What its Realize answers: 0, or OpenSL ES's error. */
    private static native int realized();

    /** What it answers with the microphone as the user has decided on it, refused, and as before again. */
    @SuppressWarnings("unchecked") static String asked() throws Exception {
        final Class<?> permissions = Class.forName("megler.Permissions");
        final java.lang.reflect.Field states = permissions.getDeclaredField("sStates");
        states.setAccessible(true);
        final int before = realized();
        ((java.util.HashMap<String, Integer>) states.get(null)).put("microphone", 3);
        final int refused = realized();
        permissions.getMethod("forget").invoke(null);
        return before + " " + refused + " " + realized();
    }
}

package megler.test.data;

/**
 * java.lang.Object's methods called through an interface that does not declare them: `future.toString()` as Java's compilers since 18 write it (invokeinterface, where one before
 * wrote a call of Object's). ART 9 kept the method it had found for the first class in a record that every class with nothing in that place of its table shares, and gave it to the
 * next: Play Store ended in the toString() of another future's class on a BlackBerry Leap. And where a method of an interface's is in that place it ran that one: a map's toString()
 * was its containsValue() (tools/android9-art/patch-art.py, objectcall).
 */
final class LaterObjects {
    private LaterObjects() {}

    static String text(Named n) {
        return n.toString();
    }

    static String text(java.util.Map<?, ?> m) {
        return m.toString();
    }

    static int hash(Named n) {
        return n.hashCode();
    }

    static boolean same(Named n, Object other) {
        return n.equals(other);
    }
}

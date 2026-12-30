package java.util;

/** As Java's compilers since 18 take it, see megler.test.data.Named here: Android's own does not declare toString(). */
public interface Map<K, V> {
    String toString();
}

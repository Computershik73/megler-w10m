package megler.test.data;

/** As Java's compilers since 18 take any interface: java.lang.Object's methods called on it are called as its own (invokeinterface). This one writes such a call only where the interface says it has them. */
interface Named {
    String toString();
    int hashCode();
    boolean equals(Object other);
}

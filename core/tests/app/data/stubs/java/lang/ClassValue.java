package java.lang;

/** Compile-only (tools/build-test-app.sh, "stubs"): Android 14's class, which the step class-value subclasses (android.jar 29 has none). */
public abstract class ClassValue<T> {
    protected ClassValue() {}

    protected abstract T computeValue(Class<?> type);

    public T get(Class<?> type) {
        throw new UnsupportedOperationException();
    }

    public void remove(Class<?> type) {
        throw new UnsupportedOperationException();
    }
}

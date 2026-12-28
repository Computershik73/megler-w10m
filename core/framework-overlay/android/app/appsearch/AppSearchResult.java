// Overlay of core/framework/gen-src/android/app/appsearch/AppSearchResult.java, whose results were neither failures nor
// successes: what a call of the phone's search index answers, its value or what went wrong, as Android 14's.
package android.app.appsearch;

import java.util.Objects;

public final class AppSearchResult<ValueType> {
    public static final int RESULT_OK = 0;
    public static final int RESULT_UNKNOWN_ERROR = 1;
    public static final int RESULT_INTERNAL_ERROR = 2;
    public static final int RESULT_INVALID_ARGUMENT = 3;
    public static final int RESULT_IO_ERROR = 4;
    public static final int RESULT_OUT_OF_SPACE = 5;
    public static final int RESULT_NOT_FOUND = 6;
    public static final int RESULT_INVALID_SCHEMA = 7;
    public static final int RESULT_SECURITY_ERROR = 8;
    public static final int RESULT_DENIED = 9;
    public static final int RESULT_RATE_LIMITED = 10;
    public static final int RESULT_TIMED_OUT = 11;
    public static final int RESULT_ALREADY_EXISTS = 12;
    public static final int RESULT_ABORTED = 13;
    public static final int RESULT_UNAVAILABLE = 14;

    private final int mCode;
    private final ValueType mValue;
    private final String mError;

    private AppSearchResult(int code, ValueType value, String error) { mCode = code; mValue = value; mError = error; }
    public static <ValueType> AppSearchResult<ValueType> newSuccessfulResult(ValueType value) { return new AppSearchResult<>(RESULT_OK, value, null); }
    public static <ValueType> AppSearchResult<ValueType> newFailedResult(int code, String error) { return new AppSearchResult<>(code, null, error); }
    public static <ValueType> AppSearchResult<ValueType> newFailedResult(AppSearchResult<?> other) {
        if (other.isSuccess()) throw new IllegalStateException("Cannot convert a success result to a failed result");
        return new AppSearchResult<>(other.mCode, null, other.mError);
    }
    public static <ValueType> AppSearchResult<ValueType> throwableToFailedResult(Throwable t) {
        final int code = t instanceof IllegalStateException || t instanceof NullPointerException ? RESULT_INTERNAL_ERROR
            : t instanceof IllegalArgumentException ? RESULT_INVALID_ARGUMENT : t instanceof java.io.IOException ? RESULT_IO_ERROR
            : t instanceof SecurityException ? RESULT_SECURITY_ERROR : RESULT_UNKNOWN_ERROR;
        return new AppSearchResult<>(code, null, t.getMessage());
    }
    public boolean isSuccess() { return mCode == RESULT_OK; }
    public int getResultCode() { return mCode; }
    public ValueType getResultValue() {
        if (!isSuccess()) throw new IllegalStateException("AppSearchResult is a failure: " + this);
        return mValue;
    }
    public String getErrorMessage() { return mError; }
    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AppSearchResult)) return false;
        final AppSearchResult<?> r = (AppSearchResult<?>) o;
        return mCode == r.mCode && Objects.equals(mValue, r.mValue) && Objects.equals(mError, r.mError);
    }
    @Override public int hashCode() { return Objects.hash(mCode, mValue, mError); }
    @Override public String toString() { return isSuccess() ? "[SUCCESS]: " + mValue : "[FAILURE(" + mCode + ")]: " + mError; }
}

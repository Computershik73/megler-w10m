// Overlay of core/framework/gen-src/android/app/appsearch/AppSearchManager.java. The phone's search index (AppSearch, Android
// 12's): Megler has none, and says so to who asks for a session of it, as an index that is not to be had answers
// (RESULT_UNAVAILABLE). The service itself is there, as on every phone of Android 12 and later: its manager was null, and
// Google Play services' settings ended a dozen of their tasks on that at each start of an app.
package android.app.appsearch;

import android.content.Context;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

public class AppSearchManager {
    public static final class SearchContext {
        private final String mDatabaseName;
        private SearchContext(String name) { mDatabaseName = name; }
        public String getDatabaseName() { return mDatabaseName; }
        public static final class Builder {
            private final String mDatabaseName;
            public Builder(String databaseName) {
                Objects.requireNonNull(databaseName);
                if (databaseName.contains("/")) throw new IllegalArgumentException("Database name cannot contain '/'");
                mDatabaseName = databaseName;
            }
            public SearchContext build() { return new SearchContext(mDatabaseName); }
        }
    }
    public AppSearchManager(Context context, android.app.appsearch.aidl.IAppSearchManager service) {}
    AppSearchManager() {}
    private static <T> void none(Executor executor, Consumer<AppSearchResult<T>> callback) {
        Objects.requireNonNull(executor);
        Objects.requireNonNull(callback);
        executor.execute(() -> callback.accept(AppSearchResult.newFailedResult(AppSearchResult.RESULT_UNAVAILABLE, "Megler has no search index")));
    }
    public void createSearchSession(SearchContext searchContext, Executor executor, Consumer<AppSearchResult<AppSearchSession>> callback) {
        Objects.requireNonNull(searchContext);
        none(executor, callback);
    }
    public void createGlobalSearchSession(Executor executor, Consumer<AppSearchResult<GlobalSearchSession>> callback) { none(executor, callback); }
    public void createEnterpriseGlobalSearchSession(Executor executor, Consumer<AppSearchResult<EnterpriseGlobalSearchSession>> callback) { none(executor, callback); }
}

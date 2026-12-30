package megler;

import android.app.SearchableInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * What of the app can be searched, as Android's search service finds it (com.android.server.search.Searchables): its activities for ACTION_SEARCH that have an
 * android.app.searchable description, and those that name one of them, or the whole app's, as where their search goes (android.app.default_searchable). SearchView and the search
 * dialog go by it. Until 2026-12-29 SearchManager knew of none: a query sent from an app's search field went nowhere, and there were no suggestions.
 */
public final class Searchables {
    private Searchables() {}
    private static final String DEFAULT = "android.app.default_searchable";
    private static HashMap<ComponentName, SearchableInfo> sAll;

    private static HashMap<ComponentName, SearchableInfo> all() {
        if (sAll != null) return sAll;
        final Context app = ContextImpl.app();
        final HashMap<ComponentName, SearchableInfo> all = new HashMap<>();
        for (String action : new String[] { Intent.ACTION_SEARCH, Intent.ACTION_WEB_SEARCH })
            for (ResolveInfo r : app.getPackageManager().queryIntentActivities(new Intent(action).setPackage(app.getPackageName()), PackageManager.GET_META_DATA)) {
                final ActivityInfo a = r.activityInfo;
                if (a == null || !app.getPackageName().equals(a.packageName) || all.containsKey(new ComponentName(a.packageName, a.name))) continue;
                final SearchableInfo s = SearchableInfo.getActivityMetaData(app, a, 0);
                if (s != null) all.put(s.getSearchActivity(), s);
            }
        return sAll = all;
    }

    /** SearchManager.getSearchableInfo: of an activity of the app's; null where its search goes nowhere. */
    public static synchronized SearchableInfo of(ComponentName activity) {
        if (activity == null) throw new NullPointerException("null activity");
        final SearchableInfo own = all().get(activity);
        if (own != null) return own;
        try {
            final ActivityInfo a = ContextImpl.app().getPackageManager().getActivityInfo(activity, PackageManager.GET_META_DATA);
            String to = named(a.metaData);
            if (to == null && a.applicationInfo != null) to = named(a.applicationInfo.metaData);
            if (to == null || to.isEmpty() || to.equals("*")) return null;
            final String pkg = activity.getPackageName();
            return all().get(new ComponentName(pkg, to.charAt(0) == '.' ? pkg + to : to));
        } catch (PackageManager.NameNotFoundException e) { return null; }
    }
    private static String named(Bundle data) { return data == null ? null : data.getString(DEFAULT); }

    /** Those that say the phone's own search may ask them (includeInGlobalSearch). */
    public static synchronized ArrayList<SearchableInfo> global() {
        final ArrayList<SearchableInfo> some = new ArrayList<>();
        for (SearchableInfo s : all().values()) if (s.shouldIncludeInGlobalSearch()) some.add(s);
        return some;
    }
}

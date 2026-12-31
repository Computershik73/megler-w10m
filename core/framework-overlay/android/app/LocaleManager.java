// Megler: in the place of core/framework/src/android/app/LocaleManager.java, which kept an app's languages for the run alone and made nothing of them: they are megler.Look's (see there).
package android.app;

import android.content.Context;
import android.os.LocaleList;

/** An app's own languages (Android 13): set by its code, before the phone's from then on, at every start. */
public class LocaleManager {
    private final Context mContext;
    private static LocaleConfig sOverride;
    public LocaleManager() { this(null); }
    public LocaleManager(Context context) { mContext = context; }
    private String own() { return mContext == null ? megler.Native.packageName() : mContext.getPackageName(); }
    public void setApplicationLocales(LocaleList locales) { setApplicationLocales(own(), locales); }
    public void setApplicationLocales(String appPackageName, LocaleList locales) {
        java.util.Objects.requireNonNull(appPackageName);
        java.util.Objects.requireNonNull(locales);
        // (Another package's in this process -- Google Play services -- is shown in the app's languages.)
        if (!appPackageName.equals(megler.Native.packageName())) { android.util.Log.w("LocaleManager", "the languages of " + appPackageName + " are not this app's to set"); return; }
        megler.Look.setAppLocales(locales);
    }
    public LocaleList getApplicationLocales() { return getApplicationLocales(own()); }
    public LocaleList getApplicationLocales(String appPackageName) {
        return megler.Native.packageName().equals(appPackageName) ? megler.Look.appLocales() : LocaleList.getEmptyLocaleList();
    }
    public LocaleList getSystemLocales() { return megler.Look.systemLocales(); }
    public void setSystemLocales(LocaleList locales) { megler.Look.setLocales(locales); }
    public void setOverrideLocaleConfig(LocaleConfig localeConfig) { sOverride = localeConfig; }
    public LocaleConfig getOverrideLocaleConfig() { return sOverride; }
}

// Megler: a class the framework did not have but as a compile-only declaration (core/framework-overlay; tools/build-framework.sh
// adds it). Android's hidden package manager interface, as Android 9's framework declares it -- every method, with its
// signature (the declarations below are made from Android 9's framework.dex, build/android9/boot) -- and the forms with
// long flags that Android 13 and later have, since Megler says it is Android 14 (Build.VERSION.SDK_INT). Its Stub's
// asInterface gives, as on Android, the caller's side of the interface (Stub.Proxy: a method for each, made from the declarations)
// on the binder the service manager gives for "package" (android.os.ServiceManager): megler.PlatformInterfaces' answers, the
// package manager's own -- the phone's apps, the app's real certificates.
//
// Why. Apps reach the package service this way, past the PackageManager an app could hook, to read their own signature:
// MT Manager's protection library (libmtprotect.so) looks up android.content.pm.IPackageManager$Stub in its JNI_OnLoad and,
// with no such class, registered none of its native methods; the first class whose static initialiser is one of them ended
// the app with UnsatisfiedLinkError (issue #36). An app of the platform's own (Android's Settings) had Android 9's interface
// from Android 9's framework; it has this one now, which declares the same methods with the same signatures.
package android.content.pm;

/** The package manager's hidden binder interface (Android's IPackageManager.aidl). */
public interface IPackageManager extends android.os.IInterface {
    // Android 9's, as its framework.dex declares them.
    boolean activitySupportsIntent(android.content.ComponentName p0, android.content.Intent p1, java.lang.String p2) throws android.os.RemoteException;
    void addCrossProfileIntentFilter(android.content.IntentFilter p0, java.lang.String p1, int p2, int p3, int p4) throws android.os.RemoteException;
    void addOnPermissionsChangeListener(android.content.pm.IOnPermissionsChangeListener p0) throws android.os.RemoteException;
    boolean addPermission(android.content.pm.PermissionInfo p0) throws android.os.RemoteException;
    boolean addPermissionAsync(android.content.pm.PermissionInfo p0) throws android.os.RemoteException;
    void addPersistentPreferredActivity(android.content.IntentFilter p0, android.content.ComponentName p1, int p2) throws android.os.RemoteException;
    void addPreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3, int p4) throws android.os.RemoteException;
    boolean canForwardTo(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException;
    boolean canRequestPackageInstalls(java.lang.String p0, int p1) throws android.os.RemoteException;
    java.lang.String[] canonicalToCurrentPackageNames(java.lang.String[] p0) throws android.os.RemoteException;
    void checkPackageStartable(java.lang.String p0, int p1) throws android.os.RemoteException;
    int checkPermission(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    int checkSignatures(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException;
    int checkUidPermission(java.lang.String p0, int p1) throws android.os.RemoteException;
    int checkUidSignatures(int p0, int p1) throws android.os.RemoteException;
    void clearApplicationProfileData(java.lang.String p0) throws android.os.RemoteException;
    void clearApplicationUserData(java.lang.String p0, android.content.pm.IPackageDataObserver p1, int p2) throws android.os.RemoteException;
    void clearCrossProfileIntentFilters(int p0, java.lang.String p1) throws android.os.RemoteException;
    void clearPackagePersistentPreferredActivities(java.lang.String p0, int p1) throws android.os.RemoteException;
    void clearPackagePreferredActivities(java.lang.String p0) throws android.os.RemoteException;
    java.lang.String[] currentToCanonicalPackageNames(java.lang.String[] p0) throws android.os.RemoteException;
    void deleteApplicationCacheFiles(java.lang.String p0, android.content.pm.IPackageDataObserver p1) throws android.os.RemoteException;
    void deleteApplicationCacheFilesAsUser(java.lang.String p0, int p1, android.content.pm.IPackageDataObserver p2) throws android.os.RemoteException;
    void deletePackageAsUser(java.lang.String p0, int p1, android.content.pm.IPackageDeleteObserver p2, int p3, int p4) throws android.os.RemoteException;
    void deletePackageVersioned(android.content.pm.VersionedPackage p0, android.content.pm.IPackageDeleteObserver2 p1, int p2, int p3) throws android.os.RemoteException;
    void deletePreloadsFileCache() throws android.os.RemoteException;
    void dumpProfiles(java.lang.String p0) throws android.os.RemoteException;
    void enterSafeMode() throws android.os.RemoteException;
    void extendVerificationTimeout(int p0, int p1, long p2) throws android.os.RemoteException;
    android.content.pm.ResolveInfo findPersistentPreferredActivity(android.content.Intent p0, int p1) throws android.os.RemoteException;
    void finishPackageInstall(int p0, boolean p1) throws android.os.RemoteException;
    void flushPackageRestrictionsAsUser(int p0) throws android.os.RemoteException;
    void forceDexOpt(java.lang.String p0) throws android.os.RemoteException;
    void freeStorage(java.lang.String p0, long p1, int p2, android.content.IntentSender p3) throws android.os.RemoteException;
    void freeStorageAndNotify(java.lang.String p0, long p1, int p2, android.content.pm.IPackageDataObserver p3) throws android.os.RemoteException;
    android.content.pm.ActivityInfo getActivityInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getAllIntentFilters(java.lang.String p0) throws android.os.RemoteException;
    java.util.List getAllPackages() throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getAllPermissionGroups(int p0) throws android.os.RemoteException;
    java.lang.String[] getAppOpPermissionPackages(java.lang.String p0) throws android.os.RemoteException;
    int getApplicationEnabledSetting(java.lang.String p0, int p1) throws android.os.RemoteException;
    boolean getApplicationHiddenSettingAsUser(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.pm.ApplicationInfo getApplicationInfo(java.lang.String p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.dex.IArtManager getArtManager() throws android.os.RemoteException;
    boolean getBlockUninstallForUser(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.pm.ChangedPackages getChangedPackages(int p0, int p1) throws android.os.RemoteException;
    int getComponentEnabledSetting(android.content.ComponentName p0, int p1) throws android.os.RemoteException;
    byte[] getDefaultAppsBackup(int p0) throws android.os.RemoteException;
    java.lang.String getDefaultBrowserPackageName(int p0) throws android.os.RemoteException;
    int getFlagsForUid(int p0) throws android.os.RemoteException;
    java.lang.CharSequence getHarmfulAppWarning(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.ComponentName getHomeActivities(java.util.List p0) throws android.os.RemoteException;
    int getInstallLocation() throws android.os.RemoteException;
    int getInstallReason(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getInstalledApplications(int p0, int p1) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getInstalledPackages(int p0, int p1) throws android.os.RemoteException;
    java.lang.String getInstallerPackageName(java.lang.String p0) throws android.os.RemoteException;
    java.lang.String getInstantAppAndroidId(java.lang.String p0, int p1) throws android.os.RemoteException;
    byte[] getInstantAppCookie(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.graphics.Bitmap getInstantAppIcon(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.ComponentName getInstantAppInstallerComponent() throws android.os.RemoteException;
    android.content.ComponentName getInstantAppResolverComponent() throws android.os.RemoteException;
    android.content.ComponentName getInstantAppResolverSettingsComponent() throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getInstantApps(int p0) throws android.os.RemoteException;
    android.content.pm.InstrumentationInfo getInstrumentationInfo(android.content.ComponentName p0, int p1) throws android.os.RemoteException;
    byte[] getIntentFilterVerificationBackup(int p0) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getIntentFilterVerifications(java.lang.String p0) throws android.os.RemoteException;
    int getIntentVerificationStatus(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.pm.KeySet getKeySetByAlias(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException;
    android.content.pm.ResolveInfo getLastChosenActivity(android.content.Intent p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    int getMoveStatus(int p0) throws android.os.RemoteException;
    java.lang.String getNameForUid(int p0) throws android.os.RemoteException;
    java.lang.String[] getNamesForUids(int[] p0) throws android.os.RemoteException;
    int[] getPackageGids(java.lang.String p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.PackageInfo getPackageInfo(java.lang.String p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.PackageInfo getPackageInfoVersioned(android.content.pm.VersionedPackage p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.IPackageInstaller getPackageInstaller() throws android.os.RemoteException;
    void getPackageSizeInfo(java.lang.String p0, int p1, android.content.pm.IPackageStatsObserver p2) throws android.os.RemoteException;
    int getPackageUid(java.lang.String p0, int p1, int p2) throws android.os.RemoteException;
    java.lang.String[] getPackagesForUid(int p0) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getPackagesHoldingPermissions(java.lang.String[] p0, int p1, int p2) throws android.os.RemoteException;
    java.lang.String getPermissionControllerPackageName() throws android.os.RemoteException;
    int getPermissionFlags(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    byte[] getPermissionGrantBackup(int p0) throws android.os.RemoteException;
    android.content.pm.PermissionGroupInfo getPermissionGroupInfo(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.pm.PermissionInfo getPermissionInfo(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getPersistentApplications(int p0) throws android.os.RemoteException;
    int getPreferredActivities(java.util.List p0, java.util.List p1, java.lang.String p2) throws android.os.RemoteException;
    byte[] getPreferredActivityBackup(int p0) throws android.os.RemoteException;
    int getPrivateFlagsForUid(int p0) throws android.os.RemoteException;
    android.content.pm.ProviderInfo getProviderInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException;
    java.lang.String getServicesSystemSharedLibraryPackageName() throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getSharedLibraries(java.lang.String p0, int p1, int p2) throws android.os.RemoteException;
    java.lang.String getSharedSystemSharedLibraryPackageName() throws android.os.RemoteException;
    android.content.pm.KeySet getSigningKeySet(java.lang.String p0) throws android.os.RemoteException;
    android.os.PersistableBundle getSuspendedPackageAppExtras(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getSystemAvailableFeatures() throws android.os.RemoteException;
    java.lang.String[] getSystemSharedLibraryNames() throws android.os.RemoteException;
    java.lang.String getSystemTextClassifierPackageName() throws android.os.RemoteException;
    int getUidForSharedUser(java.lang.String p0) throws android.os.RemoteException;
    android.content.pm.VerifierDeviceIdentity getVerifierDeviceIdentity() throws android.os.RemoteException;
    void grantDefaultPermissionsToActiveLuiApp(java.lang.String p0, int p1) throws android.os.RemoteException;
    void grantDefaultPermissionsToEnabledCarrierApps(java.lang.String[] p0, int p1) throws android.os.RemoteException;
    void grantDefaultPermissionsToEnabledImsServices(java.lang.String[] p0, int p1) throws android.os.RemoteException;
    void grantDefaultPermissionsToEnabledTelephonyDataServices(java.lang.String[] p0, int p1) throws android.os.RemoteException;
    void grantRuntimePermission(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    boolean hasSigningCertificate(java.lang.String p0, byte[] p1, int p2) throws android.os.RemoteException;
    boolean hasSystemFeature(java.lang.String p0, int p1) throws android.os.RemoteException;
    boolean hasSystemUidErrors() throws android.os.RemoteException;
    boolean hasUidSigningCertificate(int p0, byte[] p1, int p2) throws android.os.RemoteException;
    int installExistingPackageAsUser(java.lang.String p0, int p1, int p2, int p3) throws android.os.RemoteException;
    boolean isFirstBoot() throws android.os.RemoteException;
    boolean isInstantApp(java.lang.String p0, int p1) throws android.os.RemoteException;
    boolean isOnlyCoreApps() throws android.os.RemoteException;
    boolean isPackageAvailable(java.lang.String p0, int p1) throws android.os.RemoteException;
    boolean isPackageDeviceAdminOnAnyUser(java.lang.String p0) throws android.os.RemoteException;
    boolean isPackageSignedByKeySet(java.lang.String p0, android.content.pm.KeySet p1) throws android.os.RemoteException;
    boolean isPackageSignedByKeySetExactly(java.lang.String p0, android.content.pm.KeySet p1) throws android.os.RemoteException;
    boolean isPackageStateProtected(java.lang.String p0, int p1) throws android.os.RemoteException;
    boolean isPackageSuspendedForUser(java.lang.String p0, int p1) throws android.os.RemoteException;
    boolean isPermissionEnforced(java.lang.String p0) throws android.os.RemoteException;
    boolean isPermissionRevokedByPolicy(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    boolean isProtectedBroadcast(java.lang.String p0) throws android.os.RemoteException;
    boolean isSafeMode() throws android.os.RemoteException;
    boolean isStorageLow() throws android.os.RemoteException;
    boolean isUidPrivileged(int p0) throws android.os.RemoteException;
    boolean isUpgrade() throws android.os.RemoteException;
    void logAppProcessStartIfNeeded(java.lang.String p0, int p1, java.lang.String p2, java.lang.String p3, int p4) throws android.os.RemoteException;
    int movePackage(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException;
    int movePrimaryStorage(java.lang.String p0) throws android.os.RemoteException;
    android.content.pm.PackageCleanItem nextPackageToClean(android.content.pm.PackageCleanItem p0) throws android.os.RemoteException;
    void notifyDexLoad(java.lang.String p0, java.util.List p1, java.util.List p2, java.lang.String p3) throws android.os.RemoteException;
    void notifyPackageUse(java.lang.String p0, int p1) throws android.os.RemoteException;
    boolean performDexOptMode(java.lang.String p0, boolean p1, java.lang.String p2, boolean p3, boolean p4, java.lang.String p5) throws android.os.RemoteException;
    boolean performDexOptSecondary(java.lang.String p0, java.lang.String p1, boolean p2) throws android.os.RemoteException;
    void performFstrimIfNeeded() throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryContentProviders(java.lang.String p0, int p1, int p2, java.lang.String p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryInstrumentation(java.lang.String p0, int p1) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentActivities(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentActivityOptions(android.content.ComponentName p0, android.content.Intent[] p1, java.lang.String[] p2, android.content.Intent p3, java.lang.String p4, int p5, int p6) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentContentProviders(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentReceivers(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentServices(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryPermissionsByGroup(java.lang.String p0, int p1) throws android.os.RemoteException;
    void querySyncProviders(java.util.List p0, java.util.List p1) throws android.os.RemoteException;
    void reconcileSecondaryDexFiles(java.lang.String p0) throws android.os.RemoteException;
    void registerDexModule(java.lang.String p0, java.lang.String p1, boolean p2, android.content.pm.IDexModuleRegisterCallback p3) throws android.os.RemoteException;
    void registerMoveCallback(android.content.pm.IPackageMoveObserver p0) throws android.os.RemoteException;
    void removeOnPermissionsChangeListener(android.content.pm.IOnPermissionsChangeListener p0) throws android.os.RemoteException;
    void removePermission(java.lang.String p0) throws android.os.RemoteException;
    void replacePreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3, int p4) throws android.os.RemoteException;
    void resetApplicationPreferences(int p0) throws android.os.RemoteException;
    void resetRuntimePermissions() throws android.os.RemoteException;
    android.content.pm.ProviderInfo resolveContentProvider(java.lang.String p0, int p1, int p2) throws android.os.RemoteException;
    android.content.pm.ResolveInfo resolveIntent(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException;
    android.content.pm.ResolveInfo resolveService(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException;
    void restoreDefaultApps(byte[] p0, int p1) throws android.os.RemoteException;
    void restoreIntentFilterVerification(byte[] p0, int p1) throws android.os.RemoteException;
    void restorePermissionGrants(byte[] p0, int p1) throws android.os.RemoteException;
    void restorePreferredActivities(byte[] p0, int p1) throws android.os.RemoteException;
    void revokeDefaultPermissionsFromDisabledTelephonyDataServices(java.lang.String[] p0, int p1) throws android.os.RemoteException;
    void revokeDefaultPermissionsFromLuiApps(java.lang.String[] p0, int p1) throws android.os.RemoteException;
    void revokeRuntimePermission(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    boolean runBackgroundDexoptJob(java.util.List p0) throws android.os.RemoteException;
    void setApplicationCategoryHint(java.lang.String p0, int p1, java.lang.String p2) throws android.os.RemoteException;
    void setApplicationEnabledSetting(java.lang.String p0, int p1, int p2, int p3, java.lang.String p4) throws android.os.RemoteException;
    boolean setApplicationHiddenSettingAsUser(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException;
    boolean setBlockUninstallForUser(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException;
    void setComponentEnabledSetting(android.content.ComponentName p0, int p1, int p2, int p3) throws android.os.RemoteException;
    boolean setDefaultBrowserPackageName(java.lang.String p0, int p1) throws android.os.RemoteException;
    void setHarmfulAppWarning(java.lang.String p0, java.lang.CharSequence p1, int p2) throws android.os.RemoteException;
    void setHomeActivity(android.content.ComponentName p0, int p1) throws android.os.RemoteException;
    boolean setInstallLocation(int p0) throws android.os.RemoteException;
    void setInstallerPackageName(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException;
    boolean setInstantAppCookie(java.lang.String p0, byte[] p1, int p2) throws android.os.RemoteException;
    void setLastChosenActivity(android.content.Intent p0, java.lang.String p1, int p2, android.content.IntentFilter p3, int p4, android.content.ComponentName p5) throws android.os.RemoteException;
    void setPackageStoppedState(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException;
    java.lang.String[] setPackagesSuspendedAsUser(java.lang.String[] p0, boolean p1, android.os.PersistableBundle p2, android.os.PersistableBundle p3, java.lang.String p4, java.lang.String p5, int p6) throws android.os.RemoteException;
    void setPermissionEnforced(java.lang.String p0, boolean p1) throws android.os.RemoteException;
    boolean setRequiredForSystemUser(java.lang.String p0, boolean p1) throws android.os.RemoteException;
    void setSystemAppHiddenUntilInstalled(java.lang.String p0, boolean p1) throws android.os.RemoteException;
    boolean setSystemAppInstallState(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException;
    void setUpdateAvailable(java.lang.String p0, boolean p1) throws android.os.RemoteException;
    boolean shouldShowRequestPermissionRationale(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException;
    void systemReady() throws android.os.RemoteException;
    void unregisterMoveCallback(android.content.pm.IPackageMoveObserver p0) throws android.os.RemoteException;
    boolean updateIntentVerificationStatus(java.lang.String p0, int p1, int p2) throws android.os.RemoteException;
    void updatePackagesIfNeeded() throws android.os.RemoteException;
    void updatePermissionFlags(java.lang.String p0, java.lang.String p1, int p2, int p3, int p4) throws android.os.RemoteException;
    void updatePermissionFlagsForAllApps(int p0, int p1, int p2) throws android.os.RemoteException;
    void verifyIntentFilter(int p0, int p1, java.util.List p2) throws android.os.RemoteException;
    void verifyPendingInstall(int p0, int p1) throws android.os.RemoteException;

    // Android 13 and later: the flags are a long.
    android.content.pm.PackageInfo getPackageInfo(java.lang.String p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.PackageInfo getPackageInfoVersioned(android.content.pm.VersionedPackage p0, long p1, int p2) throws android.os.RemoteException;
    int getPackageUid(java.lang.String p0, long p1, int p2) throws android.os.RemoteException;
    int[] getPackageGids(java.lang.String p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.ApplicationInfo getApplicationInfo(java.lang.String p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.ActivityInfo getActivityInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.ProviderInfo getProviderInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.ResolveInfo resolveIntent(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException;
    android.content.pm.ResolveInfo resolveService(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentActivities(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentReceivers(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentServices(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice queryIntentContentProviders(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getInstalledPackages(long p0, int p1) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getInstalledApplications(long p0, int p1) throws android.os.RemoteException;
    android.content.pm.ProviderInfo resolveContentProvider(java.lang.String p0, long p1, int p2) throws android.os.RemoteException;
    android.content.pm.ParceledListSlice getPackagesHoldingPermissions(java.lang.String[] p0, long p1, int p2) throws android.os.RemoteException;
    // Android 11 and later (14 with the user).
    android.content.pm.InstallSourceInfo getInstallSourceInfo(java.lang.String p0) throws android.os.RemoteException;
    android.content.pm.InstallSourceInfo getInstallSourceInfo(java.lang.String p0, int p1) throws android.os.RemoteException;

    /** The binder side, as AIDL makes it: asInterface gives the local interface of a binder that has one. */
    public static abstract class Stub extends android.os.Binder implements android.content.pm.IPackageManager {
        private static final java.lang.String DESCRIPTOR = "android.content.pm.IPackageManager";

        public Stub() {
            attachInterface(this, DESCRIPTOR);
        }

        /* The service's interface on that binder: the caller's side of it, as on Android, where the package service is in another process; what it answers comes from the
           binder's local interface (every binder of a service is local here: there is one process). One that is an implementation of its own is given as it is. */
        public static android.content.pm.IPackageManager asInterface(android.os.IBinder obj) {
            if (obj == null) return null;
            android.os.IInterface i = megler.PlatformInterfaces.stands(obj) ? null : obj.queryLocalInterface(DESCRIPTOR);
            return i instanceof android.content.pm.IPackageManager ? (android.content.pm.IPackageManager) i : new Proxy(obj);
        }

        @Override public android.os.IBinder asBinder() {
            return this;
        }

        /** The caller's side, as AIDL makes it, a class of this name with each of the interface's methods: code that goes on from asInterface by JNI looks its methods up here
         *  (360's libjiagu.so), and the packages' protections know by its class that no one has put a java.lang.reflect.Proxy in the way. */
        private static class Proxy implements android.content.pm.IPackageManager {
            private android.os.IBinder mRemote;
            private android.content.pm.IPackageManager mHere;

            Proxy(android.os.IBinder remote) {
                mRemote = remote;
            }

            /* (The binder's local interface, made as the first call wants it: every app has one of these in its PackageManager, and few call it.) */
            private android.content.pm.IPackageManager here() throws android.os.RemoteException {
                if (mHere == null) {
                    android.os.IInterface i = mRemote.queryLocalInterface(DESCRIPTOR);
                    if (!(i instanceof android.content.pm.IPackageManager)) throw new android.os.DeadObjectException();       // a binder that is no package service's
                    mHere = (android.content.pm.IPackageManager) i;
                }
                return mHere;
            }

            @Override public android.os.IBinder asBinder() {
                return mRemote;
            }

            public java.lang.String getInterfaceDescriptor() {
                return DESCRIPTOR;
            }

            @Override public boolean activitySupportsIntent(android.content.ComponentName p0, android.content.Intent p1, java.lang.String p2) throws android.os.RemoteException { return here().activitySupportsIntent(p0, p1, p2); }
            @Override public void addCrossProfileIntentFilter(android.content.IntentFilter p0, java.lang.String p1, int p2, int p3, int p4) throws android.os.RemoteException { here().addCrossProfileIntentFilter(p0, p1, p2, p3, p4); }
            @Override public void addOnPermissionsChangeListener(android.content.pm.IOnPermissionsChangeListener p0) throws android.os.RemoteException { here().addOnPermissionsChangeListener(p0); }
            @Override public boolean addPermission(android.content.pm.PermissionInfo p0) throws android.os.RemoteException { return here().addPermission(p0); }
            @Override public boolean addPermissionAsync(android.content.pm.PermissionInfo p0) throws android.os.RemoteException { return here().addPermissionAsync(p0); }
            @Override public void addPersistentPreferredActivity(android.content.IntentFilter p0, android.content.ComponentName p1, int p2) throws android.os.RemoteException { here().addPersistentPreferredActivity(p0, p1, p2); }
            @Override public void addPreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3, int p4) throws android.os.RemoteException { here().addPreferredActivity(p0, p1, p2, p3, p4); }
            @Override public boolean canForwardTo(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException { return here().canForwardTo(p0, p1, p2, p3); }
            @Override public boolean canRequestPackageInstalls(java.lang.String p0, int p1) throws android.os.RemoteException { return here().canRequestPackageInstalls(p0, p1); }
            @Override public java.lang.String[] canonicalToCurrentPackageNames(java.lang.String[] p0) throws android.os.RemoteException { return here().canonicalToCurrentPackageNames(p0); }
            @Override public void checkPackageStartable(java.lang.String p0, int p1) throws android.os.RemoteException { here().checkPackageStartable(p0, p1); }
            @Override public int checkPermission(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException { return here().checkPermission(p0, p1, p2); }
            @Override public int checkSignatures(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException { return here().checkSignatures(p0, p1); }
            @Override public int checkUidPermission(java.lang.String p0, int p1) throws android.os.RemoteException { return here().checkUidPermission(p0, p1); }
            @Override public int checkUidSignatures(int p0, int p1) throws android.os.RemoteException { return here().checkUidSignatures(p0, p1); }
            @Override public void clearApplicationProfileData(java.lang.String p0) throws android.os.RemoteException { here().clearApplicationProfileData(p0); }
            @Override public void clearApplicationUserData(java.lang.String p0, android.content.pm.IPackageDataObserver p1, int p2) throws android.os.RemoteException { here().clearApplicationUserData(p0, p1, p2); }
            @Override public void clearCrossProfileIntentFilters(int p0, java.lang.String p1) throws android.os.RemoteException { here().clearCrossProfileIntentFilters(p0, p1); }
            @Override public void clearPackagePersistentPreferredActivities(java.lang.String p0, int p1) throws android.os.RemoteException { here().clearPackagePersistentPreferredActivities(p0, p1); }
            @Override public void clearPackagePreferredActivities(java.lang.String p0) throws android.os.RemoteException { here().clearPackagePreferredActivities(p0); }
            @Override public java.lang.String[] currentToCanonicalPackageNames(java.lang.String[] p0) throws android.os.RemoteException { return here().currentToCanonicalPackageNames(p0); }
            @Override public void deleteApplicationCacheFiles(java.lang.String p0, android.content.pm.IPackageDataObserver p1) throws android.os.RemoteException { here().deleteApplicationCacheFiles(p0, p1); }
            @Override public void deleteApplicationCacheFilesAsUser(java.lang.String p0, int p1, android.content.pm.IPackageDataObserver p2) throws android.os.RemoteException { here().deleteApplicationCacheFilesAsUser(p0, p1, p2); }
            @Override public void deletePackageAsUser(java.lang.String p0, int p1, android.content.pm.IPackageDeleteObserver p2, int p3, int p4) throws android.os.RemoteException { here().deletePackageAsUser(p0, p1, p2, p3, p4); }
            @Override public void deletePackageVersioned(android.content.pm.VersionedPackage p0, android.content.pm.IPackageDeleteObserver2 p1, int p2, int p3) throws android.os.RemoteException { here().deletePackageVersioned(p0, p1, p2, p3); }
            @Override public void deletePreloadsFileCache() throws android.os.RemoteException { here().deletePreloadsFileCache(); }
            @Override public void dumpProfiles(java.lang.String p0) throws android.os.RemoteException { here().dumpProfiles(p0); }
            @Override public void enterSafeMode() throws android.os.RemoteException { here().enterSafeMode(); }
            @Override public void extendVerificationTimeout(int p0, int p1, long p2) throws android.os.RemoteException { here().extendVerificationTimeout(p0, p1, p2); }
            @Override public android.content.pm.ResolveInfo findPersistentPreferredActivity(android.content.Intent p0, int p1) throws android.os.RemoteException { return here().findPersistentPreferredActivity(p0, p1); }
            @Override public void finishPackageInstall(int p0, boolean p1) throws android.os.RemoteException { here().finishPackageInstall(p0, p1); }
            @Override public void flushPackageRestrictionsAsUser(int p0) throws android.os.RemoteException { here().flushPackageRestrictionsAsUser(p0); }
            @Override public void forceDexOpt(java.lang.String p0) throws android.os.RemoteException { here().forceDexOpt(p0); }
            @Override public void freeStorage(java.lang.String p0, long p1, int p2, android.content.IntentSender p3) throws android.os.RemoteException { here().freeStorage(p0, p1, p2, p3); }
            @Override public void freeStorageAndNotify(java.lang.String p0, long p1, int p2, android.content.pm.IPackageDataObserver p3) throws android.os.RemoteException { here().freeStorageAndNotify(p0, p1, p2, p3); }
            @Override public android.content.pm.ActivityInfo getActivityInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException { return here().getActivityInfo(p0, p1, p2); }
            @Override public android.content.pm.ParceledListSlice getAllIntentFilters(java.lang.String p0) throws android.os.RemoteException { return here().getAllIntentFilters(p0); }
            @Override public java.util.List getAllPackages() throws android.os.RemoteException { return here().getAllPackages(); }
            @Override public android.content.pm.ParceledListSlice getAllPermissionGroups(int p0) throws android.os.RemoteException { return here().getAllPermissionGroups(p0); }
            @Override public java.lang.String[] getAppOpPermissionPackages(java.lang.String p0) throws android.os.RemoteException { return here().getAppOpPermissionPackages(p0); }
            @Override public int getApplicationEnabledSetting(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getApplicationEnabledSetting(p0, p1); }
            @Override public boolean getApplicationHiddenSettingAsUser(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getApplicationHiddenSettingAsUser(p0, p1); }
            @Override public android.content.pm.ApplicationInfo getApplicationInfo(java.lang.String p0, int p1, int p2) throws android.os.RemoteException { return here().getApplicationInfo(p0, p1, p2); }
            @Override public android.content.pm.dex.IArtManager getArtManager() throws android.os.RemoteException { return here().getArtManager(); }
            @Override public boolean getBlockUninstallForUser(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getBlockUninstallForUser(p0, p1); }
            @Override public android.content.pm.ChangedPackages getChangedPackages(int p0, int p1) throws android.os.RemoteException { return here().getChangedPackages(p0, p1); }
            @Override public int getComponentEnabledSetting(android.content.ComponentName p0, int p1) throws android.os.RemoteException { return here().getComponentEnabledSetting(p0, p1); }
            @Override public byte[] getDefaultAppsBackup(int p0) throws android.os.RemoteException { return here().getDefaultAppsBackup(p0); }
            @Override public java.lang.String getDefaultBrowserPackageName(int p0) throws android.os.RemoteException { return here().getDefaultBrowserPackageName(p0); }
            @Override public int getFlagsForUid(int p0) throws android.os.RemoteException { return here().getFlagsForUid(p0); }
            @Override public java.lang.CharSequence getHarmfulAppWarning(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getHarmfulAppWarning(p0, p1); }
            @Override public android.content.ComponentName getHomeActivities(java.util.List p0) throws android.os.RemoteException { return here().getHomeActivities(p0); }
            @Override public int getInstallLocation() throws android.os.RemoteException { return here().getInstallLocation(); }
            @Override public int getInstallReason(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getInstallReason(p0, p1); }
            @Override public android.content.pm.ParceledListSlice getInstalledApplications(int p0, int p1) throws android.os.RemoteException { return here().getInstalledApplications(p0, p1); }
            @Override public android.content.pm.ParceledListSlice getInstalledPackages(int p0, int p1) throws android.os.RemoteException { return here().getInstalledPackages(p0, p1); }
            @Override public java.lang.String getInstallerPackageName(java.lang.String p0) throws android.os.RemoteException { return here().getInstallerPackageName(p0); }
            @Override public java.lang.String getInstantAppAndroidId(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getInstantAppAndroidId(p0, p1); }
            @Override public byte[] getInstantAppCookie(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getInstantAppCookie(p0, p1); }
            @Override public android.graphics.Bitmap getInstantAppIcon(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getInstantAppIcon(p0, p1); }
            @Override public android.content.ComponentName getInstantAppInstallerComponent() throws android.os.RemoteException { return here().getInstantAppInstallerComponent(); }
            @Override public android.content.ComponentName getInstantAppResolverComponent() throws android.os.RemoteException { return here().getInstantAppResolverComponent(); }
            @Override public android.content.ComponentName getInstantAppResolverSettingsComponent() throws android.os.RemoteException { return here().getInstantAppResolverSettingsComponent(); }
            @Override public android.content.pm.ParceledListSlice getInstantApps(int p0) throws android.os.RemoteException { return here().getInstantApps(p0); }
            @Override public android.content.pm.InstrumentationInfo getInstrumentationInfo(android.content.ComponentName p0, int p1) throws android.os.RemoteException { return here().getInstrumentationInfo(p0, p1); }
            @Override public byte[] getIntentFilterVerificationBackup(int p0) throws android.os.RemoteException { return here().getIntentFilterVerificationBackup(p0); }
            @Override public android.content.pm.ParceledListSlice getIntentFilterVerifications(java.lang.String p0) throws android.os.RemoteException { return here().getIntentFilterVerifications(p0); }
            @Override public int getIntentVerificationStatus(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getIntentVerificationStatus(p0, p1); }
            @Override public android.content.pm.KeySet getKeySetByAlias(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException { return here().getKeySetByAlias(p0, p1); }
            @Override public android.content.pm.ResolveInfo getLastChosenActivity(android.content.Intent p0, java.lang.String p1, int p2) throws android.os.RemoteException { return here().getLastChosenActivity(p0, p1, p2); }
            @Override public int getMoveStatus(int p0) throws android.os.RemoteException { return here().getMoveStatus(p0); }
            @Override public java.lang.String getNameForUid(int p0) throws android.os.RemoteException { return here().getNameForUid(p0); }
            @Override public java.lang.String[] getNamesForUids(int[] p0) throws android.os.RemoteException { return here().getNamesForUids(p0); }
            @Override public int[] getPackageGids(java.lang.String p0, int p1, int p2) throws android.os.RemoteException { return here().getPackageGids(p0, p1, p2); }
            @Override public android.content.pm.PackageInfo getPackageInfo(java.lang.String p0, int p1, int p2) throws android.os.RemoteException { return here().getPackageInfo(p0, p1, p2); }
            @Override public android.content.pm.PackageInfo getPackageInfoVersioned(android.content.pm.VersionedPackage p0, int p1, int p2) throws android.os.RemoteException { return here().getPackageInfoVersioned(p0, p1, p2); }
            @Override public android.content.pm.IPackageInstaller getPackageInstaller() throws android.os.RemoteException { return here().getPackageInstaller(); }
            @Override public void getPackageSizeInfo(java.lang.String p0, int p1, android.content.pm.IPackageStatsObserver p2) throws android.os.RemoteException { here().getPackageSizeInfo(p0, p1, p2); }
            @Override public int getPackageUid(java.lang.String p0, int p1, int p2) throws android.os.RemoteException { return here().getPackageUid(p0, p1, p2); }
            @Override public java.lang.String[] getPackagesForUid(int p0) throws android.os.RemoteException { return here().getPackagesForUid(p0); }
            @Override public android.content.pm.ParceledListSlice getPackagesHoldingPermissions(java.lang.String[] p0, int p1, int p2) throws android.os.RemoteException { return here().getPackagesHoldingPermissions(p0, p1, p2); }
            @Override public java.lang.String getPermissionControllerPackageName() throws android.os.RemoteException { return here().getPermissionControllerPackageName(); }
            @Override public int getPermissionFlags(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException { return here().getPermissionFlags(p0, p1, p2); }
            @Override public byte[] getPermissionGrantBackup(int p0) throws android.os.RemoteException { return here().getPermissionGrantBackup(p0); }
            @Override public android.content.pm.PermissionGroupInfo getPermissionGroupInfo(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getPermissionGroupInfo(p0, p1); }
            @Override public android.content.pm.PermissionInfo getPermissionInfo(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException { return here().getPermissionInfo(p0, p1, p2); }
            @Override public android.content.pm.ParceledListSlice getPersistentApplications(int p0) throws android.os.RemoteException { return here().getPersistentApplications(p0); }
            @Override public int getPreferredActivities(java.util.List p0, java.util.List p1, java.lang.String p2) throws android.os.RemoteException { return here().getPreferredActivities(p0, p1, p2); }
            @Override public byte[] getPreferredActivityBackup(int p0) throws android.os.RemoteException { return here().getPreferredActivityBackup(p0); }
            @Override public int getPrivateFlagsForUid(int p0) throws android.os.RemoteException { return here().getPrivateFlagsForUid(p0); }
            @Override public android.content.pm.ProviderInfo getProviderInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException { return here().getProviderInfo(p0, p1, p2); }
            @Override public android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException { return here().getReceiverInfo(p0, p1, p2); }
            @Override public android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, int p1, int p2) throws android.os.RemoteException { return here().getServiceInfo(p0, p1, p2); }
            @Override public java.lang.String getServicesSystemSharedLibraryPackageName() throws android.os.RemoteException { return here().getServicesSystemSharedLibraryPackageName(); }
            @Override public android.content.pm.ParceledListSlice getSharedLibraries(java.lang.String p0, int p1, int p2) throws android.os.RemoteException { return here().getSharedLibraries(p0, p1, p2); }
            @Override public java.lang.String getSharedSystemSharedLibraryPackageName() throws android.os.RemoteException { return here().getSharedSystemSharedLibraryPackageName(); }
            @Override public android.content.pm.KeySet getSigningKeySet(java.lang.String p0) throws android.os.RemoteException { return here().getSigningKeySet(p0); }
            @Override public android.os.PersistableBundle getSuspendedPackageAppExtras(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getSuspendedPackageAppExtras(p0, p1); }
            @Override public android.content.pm.ParceledListSlice getSystemAvailableFeatures() throws android.os.RemoteException { return here().getSystemAvailableFeatures(); }
            @Override public java.lang.String[] getSystemSharedLibraryNames() throws android.os.RemoteException { return here().getSystemSharedLibraryNames(); }
            @Override public java.lang.String getSystemTextClassifierPackageName() throws android.os.RemoteException { return here().getSystemTextClassifierPackageName(); }
            @Override public int getUidForSharedUser(java.lang.String p0) throws android.os.RemoteException { return here().getUidForSharedUser(p0); }
            @Override public android.content.pm.VerifierDeviceIdentity getVerifierDeviceIdentity() throws android.os.RemoteException { return here().getVerifierDeviceIdentity(); }
            @Override public void grantDefaultPermissionsToActiveLuiApp(java.lang.String p0, int p1) throws android.os.RemoteException { here().grantDefaultPermissionsToActiveLuiApp(p0, p1); }
            @Override public void grantDefaultPermissionsToEnabledCarrierApps(java.lang.String[] p0, int p1) throws android.os.RemoteException { here().grantDefaultPermissionsToEnabledCarrierApps(p0, p1); }
            @Override public void grantDefaultPermissionsToEnabledImsServices(java.lang.String[] p0, int p1) throws android.os.RemoteException { here().grantDefaultPermissionsToEnabledImsServices(p0, p1); }
            @Override public void grantDefaultPermissionsToEnabledTelephonyDataServices(java.lang.String[] p0, int p1) throws android.os.RemoteException { here().grantDefaultPermissionsToEnabledTelephonyDataServices(p0, p1); }
            @Override public void grantRuntimePermission(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException { here().grantRuntimePermission(p0, p1, p2); }
            @Override public boolean hasSigningCertificate(java.lang.String p0, byte[] p1, int p2) throws android.os.RemoteException { return here().hasSigningCertificate(p0, p1, p2); }
            @Override public boolean hasSystemFeature(java.lang.String p0, int p1) throws android.os.RemoteException { return here().hasSystemFeature(p0, p1); }
            @Override public boolean hasSystemUidErrors() throws android.os.RemoteException { return here().hasSystemUidErrors(); }
            @Override public boolean hasUidSigningCertificate(int p0, byte[] p1, int p2) throws android.os.RemoteException { return here().hasUidSigningCertificate(p0, p1, p2); }
            @Override public int installExistingPackageAsUser(java.lang.String p0, int p1, int p2, int p3) throws android.os.RemoteException { return here().installExistingPackageAsUser(p0, p1, p2, p3); }
            @Override public boolean isFirstBoot() throws android.os.RemoteException { return here().isFirstBoot(); }
            @Override public boolean isInstantApp(java.lang.String p0, int p1) throws android.os.RemoteException { return here().isInstantApp(p0, p1); }
            @Override public boolean isOnlyCoreApps() throws android.os.RemoteException { return here().isOnlyCoreApps(); }
            @Override public boolean isPackageAvailable(java.lang.String p0, int p1) throws android.os.RemoteException { return here().isPackageAvailable(p0, p1); }
            @Override public boolean isPackageDeviceAdminOnAnyUser(java.lang.String p0) throws android.os.RemoteException { return here().isPackageDeviceAdminOnAnyUser(p0); }
            @Override public boolean isPackageSignedByKeySet(java.lang.String p0, android.content.pm.KeySet p1) throws android.os.RemoteException { return here().isPackageSignedByKeySet(p0, p1); }
            @Override public boolean isPackageSignedByKeySetExactly(java.lang.String p0, android.content.pm.KeySet p1) throws android.os.RemoteException { return here().isPackageSignedByKeySetExactly(p0, p1); }
            @Override public boolean isPackageStateProtected(java.lang.String p0, int p1) throws android.os.RemoteException { return here().isPackageStateProtected(p0, p1); }
            @Override public boolean isPackageSuspendedForUser(java.lang.String p0, int p1) throws android.os.RemoteException { return here().isPackageSuspendedForUser(p0, p1); }
            @Override public boolean isPermissionEnforced(java.lang.String p0) throws android.os.RemoteException { return here().isPermissionEnforced(p0); }
            @Override public boolean isPermissionRevokedByPolicy(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException { return here().isPermissionRevokedByPolicy(p0, p1, p2); }
            @Override public boolean isProtectedBroadcast(java.lang.String p0) throws android.os.RemoteException { return here().isProtectedBroadcast(p0); }
            @Override public boolean isSafeMode() throws android.os.RemoteException { return here().isSafeMode(); }
            @Override public boolean isStorageLow() throws android.os.RemoteException { return here().isStorageLow(); }
            @Override public boolean isUidPrivileged(int p0) throws android.os.RemoteException { return here().isUidPrivileged(p0); }
            @Override public boolean isUpgrade() throws android.os.RemoteException { return here().isUpgrade(); }
            @Override public void logAppProcessStartIfNeeded(java.lang.String p0, int p1, java.lang.String p2, java.lang.String p3, int p4) throws android.os.RemoteException { here().logAppProcessStartIfNeeded(p0, p1, p2, p3, p4); }
            @Override public int movePackage(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException { return here().movePackage(p0, p1); }
            @Override public int movePrimaryStorage(java.lang.String p0) throws android.os.RemoteException { return here().movePrimaryStorage(p0); }
            @Override public android.content.pm.PackageCleanItem nextPackageToClean(android.content.pm.PackageCleanItem p0) throws android.os.RemoteException { return here().nextPackageToClean(p0); }
            @Override public void notifyDexLoad(java.lang.String p0, java.util.List p1, java.util.List p2, java.lang.String p3) throws android.os.RemoteException { here().notifyDexLoad(p0, p1, p2, p3); }
            @Override public void notifyPackageUse(java.lang.String p0, int p1) throws android.os.RemoteException { here().notifyPackageUse(p0, p1); }
            @Override public boolean performDexOptMode(java.lang.String p0, boolean p1, java.lang.String p2, boolean p3, boolean p4, java.lang.String p5) throws android.os.RemoteException { return here().performDexOptMode(p0, p1, p2, p3, p4, p5); }
            @Override public boolean performDexOptSecondary(java.lang.String p0, java.lang.String p1, boolean p2) throws android.os.RemoteException { return here().performDexOptSecondary(p0, p1, p2); }
            @Override public void performFstrimIfNeeded() throws android.os.RemoteException { here().performFstrimIfNeeded(); }
            @Override public android.content.pm.ParceledListSlice queryContentProviders(java.lang.String p0, int p1, int p2, java.lang.String p3) throws android.os.RemoteException { return here().queryContentProviders(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryInstrumentation(java.lang.String p0, int p1) throws android.os.RemoteException { return here().queryInstrumentation(p0, p1); }
            @Override public android.content.pm.ParceledListSlice queryIntentActivities(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException { return here().queryIntentActivities(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryIntentActivityOptions(android.content.ComponentName p0, android.content.Intent[] p1, java.lang.String[] p2, android.content.Intent p3, java.lang.String p4, int p5, int p6) throws android.os.RemoteException { return here().queryIntentActivityOptions(p0, p1, p2, p3, p4, p5, p6); }
            @Override public android.content.pm.ParceledListSlice queryIntentContentProviders(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException { return here().queryIntentContentProviders(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryIntentReceivers(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException { return here().queryIntentReceivers(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryIntentServices(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException { return here().queryIntentServices(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryPermissionsByGroup(java.lang.String p0, int p1) throws android.os.RemoteException { return here().queryPermissionsByGroup(p0, p1); }
            @Override public void querySyncProviders(java.util.List p0, java.util.List p1) throws android.os.RemoteException { here().querySyncProviders(p0, p1); }
            @Override public void reconcileSecondaryDexFiles(java.lang.String p0) throws android.os.RemoteException { here().reconcileSecondaryDexFiles(p0); }
            @Override public void registerDexModule(java.lang.String p0, java.lang.String p1, boolean p2, android.content.pm.IDexModuleRegisterCallback p3) throws android.os.RemoteException { here().registerDexModule(p0, p1, p2, p3); }
            @Override public void registerMoveCallback(android.content.pm.IPackageMoveObserver p0) throws android.os.RemoteException { here().registerMoveCallback(p0); }
            @Override public void removeOnPermissionsChangeListener(android.content.pm.IOnPermissionsChangeListener p0) throws android.os.RemoteException { here().removeOnPermissionsChangeListener(p0); }
            @Override public void removePermission(java.lang.String p0) throws android.os.RemoteException { here().removePermission(p0); }
            @Override public void replacePreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3, int p4) throws android.os.RemoteException { here().replacePreferredActivity(p0, p1, p2, p3, p4); }
            @Override public void resetApplicationPreferences(int p0) throws android.os.RemoteException { here().resetApplicationPreferences(p0); }
            @Override public void resetRuntimePermissions() throws android.os.RemoteException { here().resetRuntimePermissions(); }
            @Override public android.content.pm.ProviderInfo resolveContentProvider(java.lang.String p0, int p1, int p2) throws android.os.RemoteException { return here().resolveContentProvider(p0, p1, p2); }
            @Override public android.content.pm.ResolveInfo resolveIntent(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException { return here().resolveIntent(p0, p1, p2, p3); }
            @Override public android.content.pm.ResolveInfo resolveService(android.content.Intent p0, java.lang.String p1, int p2, int p3) throws android.os.RemoteException { return here().resolveService(p0, p1, p2, p3); }
            @Override public void restoreDefaultApps(byte[] p0, int p1) throws android.os.RemoteException { here().restoreDefaultApps(p0, p1); }
            @Override public void restoreIntentFilterVerification(byte[] p0, int p1) throws android.os.RemoteException { here().restoreIntentFilterVerification(p0, p1); }
            @Override public void restorePermissionGrants(byte[] p0, int p1) throws android.os.RemoteException { here().restorePermissionGrants(p0, p1); }
            @Override public void restorePreferredActivities(byte[] p0, int p1) throws android.os.RemoteException { here().restorePreferredActivities(p0, p1); }
            @Override public void revokeDefaultPermissionsFromDisabledTelephonyDataServices(java.lang.String[] p0, int p1) throws android.os.RemoteException { here().revokeDefaultPermissionsFromDisabledTelephonyDataServices(p0, p1); }
            @Override public void revokeDefaultPermissionsFromLuiApps(java.lang.String[] p0, int p1) throws android.os.RemoteException { here().revokeDefaultPermissionsFromLuiApps(p0, p1); }
            @Override public void revokeRuntimePermission(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException { here().revokeRuntimePermission(p0, p1, p2); }
            @Override public boolean runBackgroundDexoptJob(java.util.List p0) throws android.os.RemoteException { return here().runBackgroundDexoptJob(p0); }
            @Override public void setApplicationCategoryHint(java.lang.String p0, int p1, java.lang.String p2) throws android.os.RemoteException { here().setApplicationCategoryHint(p0, p1, p2); }
            @Override public void setApplicationEnabledSetting(java.lang.String p0, int p1, int p2, int p3, java.lang.String p4) throws android.os.RemoteException { here().setApplicationEnabledSetting(p0, p1, p2, p3, p4); }
            @Override public boolean setApplicationHiddenSettingAsUser(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException { return here().setApplicationHiddenSettingAsUser(p0, p1, p2); }
            @Override public boolean setBlockUninstallForUser(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException { return here().setBlockUninstallForUser(p0, p1, p2); }
            @Override public void setComponentEnabledSetting(android.content.ComponentName p0, int p1, int p2, int p3) throws android.os.RemoteException { here().setComponentEnabledSetting(p0, p1, p2, p3); }
            @Override public boolean setDefaultBrowserPackageName(java.lang.String p0, int p1) throws android.os.RemoteException { return here().setDefaultBrowserPackageName(p0, p1); }
            @Override public void setHarmfulAppWarning(java.lang.String p0, java.lang.CharSequence p1, int p2) throws android.os.RemoteException { here().setHarmfulAppWarning(p0, p1, p2); }
            @Override public void setHomeActivity(android.content.ComponentName p0, int p1) throws android.os.RemoteException { here().setHomeActivity(p0, p1); }
            @Override public boolean setInstallLocation(int p0) throws android.os.RemoteException { return here().setInstallLocation(p0); }
            @Override public void setInstallerPackageName(java.lang.String p0, java.lang.String p1) throws android.os.RemoteException { here().setInstallerPackageName(p0, p1); }
            @Override public boolean setInstantAppCookie(java.lang.String p0, byte[] p1, int p2) throws android.os.RemoteException { return here().setInstantAppCookie(p0, p1, p2); }
            @Override public void setLastChosenActivity(android.content.Intent p0, java.lang.String p1, int p2, android.content.IntentFilter p3, int p4, android.content.ComponentName p5) throws android.os.RemoteException { here().setLastChosenActivity(p0, p1, p2, p3, p4, p5); }
            @Override public void setPackageStoppedState(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException { here().setPackageStoppedState(p0, p1, p2); }
            @Override public java.lang.String[] setPackagesSuspendedAsUser(java.lang.String[] p0, boolean p1, android.os.PersistableBundle p2, android.os.PersistableBundle p3, java.lang.String p4, java.lang.String p5, int p6) throws android.os.RemoteException { return here().setPackagesSuspendedAsUser(p0, p1, p2, p3, p4, p5, p6); }
            @Override public void setPermissionEnforced(java.lang.String p0, boolean p1) throws android.os.RemoteException { here().setPermissionEnforced(p0, p1); }
            @Override public boolean setRequiredForSystemUser(java.lang.String p0, boolean p1) throws android.os.RemoteException { return here().setRequiredForSystemUser(p0, p1); }
            @Override public void setSystemAppHiddenUntilInstalled(java.lang.String p0, boolean p1) throws android.os.RemoteException { here().setSystemAppHiddenUntilInstalled(p0, p1); }
            @Override public boolean setSystemAppInstallState(java.lang.String p0, boolean p1, int p2) throws android.os.RemoteException { return here().setSystemAppInstallState(p0, p1, p2); }
            @Override public void setUpdateAvailable(java.lang.String p0, boolean p1) throws android.os.RemoteException { here().setUpdateAvailable(p0, p1); }
            @Override public boolean shouldShowRequestPermissionRationale(java.lang.String p0, java.lang.String p1, int p2) throws android.os.RemoteException { return here().shouldShowRequestPermissionRationale(p0, p1, p2); }
            @Override public void systemReady() throws android.os.RemoteException { here().systemReady(); }
            @Override public void unregisterMoveCallback(android.content.pm.IPackageMoveObserver p0) throws android.os.RemoteException { here().unregisterMoveCallback(p0); }
            @Override public boolean updateIntentVerificationStatus(java.lang.String p0, int p1, int p2) throws android.os.RemoteException { return here().updateIntentVerificationStatus(p0, p1, p2); }
            @Override public void updatePackagesIfNeeded() throws android.os.RemoteException { here().updatePackagesIfNeeded(); }
            @Override public void updatePermissionFlags(java.lang.String p0, java.lang.String p1, int p2, int p3, int p4) throws android.os.RemoteException { here().updatePermissionFlags(p0, p1, p2, p3, p4); }
            @Override public void updatePermissionFlagsForAllApps(int p0, int p1, int p2) throws android.os.RemoteException { here().updatePermissionFlagsForAllApps(p0, p1, p2); }
            @Override public void verifyIntentFilter(int p0, int p1, java.util.List p2) throws android.os.RemoteException { here().verifyIntentFilter(p0, p1, p2); }
            @Override public void verifyPendingInstall(int p0, int p1) throws android.os.RemoteException { here().verifyPendingInstall(p0, p1); }
            @Override public android.content.pm.PackageInfo getPackageInfo(java.lang.String p0, long p1, int p2) throws android.os.RemoteException { return here().getPackageInfo(p0, p1, p2); }
            @Override public android.content.pm.PackageInfo getPackageInfoVersioned(android.content.pm.VersionedPackage p0, long p1, int p2) throws android.os.RemoteException { return here().getPackageInfoVersioned(p0, p1, p2); }
            @Override public int getPackageUid(java.lang.String p0, long p1, int p2) throws android.os.RemoteException { return here().getPackageUid(p0, p1, p2); }
            @Override public int[] getPackageGids(java.lang.String p0, long p1, int p2) throws android.os.RemoteException { return here().getPackageGids(p0, p1, p2); }
            @Override public android.content.pm.ApplicationInfo getApplicationInfo(java.lang.String p0, long p1, int p2) throws android.os.RemoteException { return here().getApplicationInfo(p0, p1, p2); }
            @Override public android.content.pm.ActivityInfo getActivityInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException { return here().getActivityInfo(p0, p1, p2); }
            @Override public android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException { return here().getReceiverInfo(p0, p1, p2); }
            @Override public android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException { return here().getServiceInfo(p0, p1, p2); }
            @Override public android.content.pm.ProviderInfo getProviderInfo(android.content.ComponentName p0, long p1, int p2) throws android.os.RemoteException { return here().getProviderInfo(p0, p1, p2); }
            @Override public android.content.pm.ResolveInfo resolveIntent(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException { return here().resolveIntent(p0, p1, p2, p3); }
            @Override public android.content.pm.ResolveInfo resolveService(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException { return here().resolveService(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryIntentActivities(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException { return here().queryIntentActivities(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryIntentReceivers(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException { return here().queryIntentReceivers(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryIntentServices(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException { return here().queryIntentServices(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice queryIntentContentProviders(android.content.Intent p0, java.lang.String p1, long p2, int p3) throws android.os.RemoteException { return here().queryIntentContentProviders(p0, p1, p2, p3); }
            @Override public android.content.pm.ParceledListSlice getInstalledPackages(long p0, int p1) throws android.os.RemoteException { return here().getInstalledPackages(p0, p1); }
            @Override public android.content.pm.ParceledListSlice getInstalledApplications(long p0, int p1) throws android.os.RemoteException { return here().getInstalledApplications(p0, p1); }
            @Override public android.content.pm.ProviderInfo resolveContentProvider(java.lang.String p0, long p1, int p2) throws android.os.RemoteException { return here().resolveContentProvider(p0, p1, p2); }
            @Override public android.content.pm.ParceledListSlice getPackagesHoldingPermissions(java.lang.String[] p0, long p1, int p2) throws android.os.RemoteException { return here().getPackagesHoldingPermissions(p0, p1, p2); }
            @Override public android.content.pm.InstallSourceInfo getInstallSourceInfo(java.lang.String p0) throws android.os.RemoteException { return here().getInstallSourceInfo(p0); }
            @Override public android.content.pm.InstallSourceInfo getInstallSourceInfo(java.lang.String p0, int p1) throws android.os.RemoteException { return here().getInstallSourceInfo(p0, p1); }
        }
    }
}

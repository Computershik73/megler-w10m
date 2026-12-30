// Overlay of core/framework/src/android/content/ContextWrapper.java (tools/build-framework.sh). It differs in the
// broadcasts with a result receiver, with options or a user (sendOrderedBroadcast, sendOrderedBroadcastAsUser,
// sendBroadcast with a permission and options, sendBroadcastAsUser): each is passed on to the context it wraps, as
// Android's wrapper passes it, where the original's did nothing -- an Activity or an Application is a wrapper, and Play
// Store's broadcast to its own receivers, with a result receiver, reached none (package 543). Everything else is the
// original's.
// It differs too in the hidden members with a user (bindServiceAsUser, registerReceiverAsUser, startActivityAsUser,
// startServiceAsUser, createPackageContextAsUser...): the phone has one user, so each is the member without one, where the
// original's did nothing and said false or null. Android's own Settings (AOSP 9, which Megler's package carries) binds its
// suggestions' service and opens its screens as the current user.
// And bindIsolatedService is passed on to the context it wraps (megler.ContextImpl: Chrome's renderers), where the original's
// said false.
// And whatever else it has is passed on to that context, as Android's wrapper passes all of it: the original answered null, 0 or nothing itself -- an address' permission taken back, a sticky broadcast,
// the wallpaper, the parameters it was made with.
// And one with no base context yet throws what Android's throws there, a NullPointerException, where the original's threw an
// IllegalStateException.
package android.content;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Looper;
import java.io.File;

public class ContextWrapper extends Context {
    /** @hide */ @Override public int getThemeResId() { return b().getThemeResId(); }
    Context mBase;
    public ContextWrapper(Context base) { mBase = base; }
    protected void attachBaseContext(Context base) {
        if (mBase != null) throw new IllegalStateException("Base context already set");
        mBase = base;
    }
    public Context getBaseContext() { return mBase; }
    /** Whether it has its base context: one without answers nothing (megler.ContextImpl.getApplicationContext). */
    public final boolean meglerAttached() { return mBase != null; }
    private Context b() { if (mBase == null) throw new NullPointerException("ContextWrapper with no base context: " + getClass().getName()); return mBase; }
    @Override public AssetManager getAssets() { return b().getAssets(); }
    @Override public Resources getResources() { return b().getResources(); }
    @Override public PackageManager getPackageManager() { return b().getPackageManager(); }
    @Override public ContentResolver getContentResolver() { return b().getContentResolver(); }
    @Override public Looper getMainLooper() { return b().getMainLooper(); }
    @Override public Context getApplicationContext() { return b().getApplicationContext(); }
    @Override public void setTheme(int resid) { b().setTheme(resid); }
    @Override public Resources.Theme getTheme() { return b().getTheme(); }
    @Override public ClassLoader getClassLoader() { return b().getClassLoader(); }
    @Override public String getPackageName() { return b().getPackageName(); }
    @Override public ApplicationInfo getApplicationInfo() { return b().getApplicationInfo(); }
    @Override public String getPackageResourcePath() { return b().getPackageResourcePath(); }
    @Override public String getPackageCodePath() { return b().getPackageCodePath(); }
    @Override public SharedPreferences getSharedPreferences(String name, int mode) { return b().getSharedPreferences(name, mode); }
    @Override public Object getSystemService(String name) { return b().getSystemService(name); }
    @Override public String getSystemServiceName(Class<?> c) { return b().getSystemServiceName(c); }
    @Override public File getFilesDir() { return b().getFilesDir(); }
    @Override public File getCacheDir() { return b().getCacheDir(); }
    @Override public File getDataDir() { return b().getDataDir(); }
    @Override public boolean isDeviceProtectedStorage() { return b().isDeviceProtectedStorage(); }
    @Override public boolean isCredentialProtectedStorage() { return b().isCredentialProtectedStorage(); }
    @Override public Context createDeviceProtectedStorageContext() { return b().createDeviceProtectedStorageContext(); }
    @Override public Context createCredentialProtectedStorageContext() { return b().createCredentialProtectedStorageContext(); }
    @Override public File getDir(String name, int mode) { return b().getDir(name, mode); }
    @Override public File getExternalFilesDir(String type) { return b().getExternalFilesDir(type); }
    @Override public void startActivity(Intent intent) { b().startActivity(intent); }
    @Override public void startActivity(Intent intent, android.os.Bundle o) { b().startActivity(intent, o); }
    @Override public void startActivities(Intent[] intents) { b().startActivities(intents); }
    @Override public void startActivities(Intent[] intents, android.os.Bundle o) { b().startActivities(intents, o); }
    @Override public void sendBroadcast(Intent intent) { b().sendBroadcast(intent); }
    @Override public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) { return megler.Broadcasts.register(this, r, f); }
    @Override public void unregisterReceiver(BroadcastReceiver r) { b().unregisterReceiver(r); }
    @Override public ComponentName startService(Intent s) { return b().startService(s); }
    @Override public boolean stopService(Intent s) { return b().stopService(s); }
    @Override public boolean bindService(Intent s, ServiceConnection c, int flags) { return b().bindService(s, c, flags); }
    @Override public boolean bindService(Intent s, int flags, java.util.concurrent.Executor e, ServiceConnection c) { return b().bindService(s, flags, e, c); }
    @Override public boolean bindService(Intent s, ServiceConnection c, BindServiceFlags flags) { return b().bindService(s, c, flags); }
    @Override public boolean bindService(Intent s, BindServiceFlags flags, java.util.concurrent.Executor e, ServiceConnection c) { return b().bindService(s, flags, e, c); }
    @Override public void unbindService(ServiceConnection c) { b().unbindService(c); }
    @Override public String getBasePackageName() { return b().getBasePackageName(); }
    @Override public String getOpPackageName() { return b().getOpPackageName(); }
    @Override public int checkPermission(String p, int pid, int uid) { return b().checkPermission(p, pid, uid); }
    @Override public Context createPackageContext(String pkg, int flags) throws PackageManager.NameNotFoundException { return b().createPackageContext(pkg, flags); }
    @Override public Context createConfigurationContext(Configuration c) { return b().createConfigurationContext(c); }
    /* As Android's, the base's: a context of the device (the phone's own, 0, here). The stub answered null, and CameraX (1.4),
       which takes the camera service from a device context, said it could not connect to the camera: Sberbank's QR scanner,
       its permission granted (Megler 782, HP Elite x3). */
    @Override public Context createDeviceContext(int deviceId) { return b().createDeviceContext(deviceId); }
    @Override public int getDeviceId() { return b().getDeviceId(); }
    /* As Android's, the base's: its attribution source (never null: megler.ContextImpl's), and its preferences by file and
       their file. The stubs answered null, to Chrome, Play Store and Google's libraries in 47 other apps (2026-11-23). */
    @Override public AttributionSource getAttributionSource() { return b().getAttributionSource(); }
    @Override public SharedPreferences getSharedPreferences(File file, int mode) { return b().getSharedPreferences(file, mode); }
    @Override public File getSharedPreferencesPath(String name) { return b().getSharedPreferencesPath(name); }
    @Override public void meglerForgetPreferences(String name) { b().meglerForgetPreferences(name); }
    @Override public boolean deleteSharedPreferences(String name) { return b().deleteSharedPreferences(name); }
    @Override public boolean moveSharedPreferencesFrom(Context from, String name) { return b().moveSharedPreferencesFrom(from, name); }
    @Override public boolean moveDatabaseFrom(Context from, String name) { return b().moveDatabaseFrom(from, name); }
    @Override public void registerComponentCallbacks(ComponentCallbacks c) { b().registerComponentCallbacks(c); }
    @Override public void unregisterComponentCallbacks(ComponentCallbacks c) { b().unregisterComponentCallbacks(c); }
    @Override public File getDatabasePath(String name) { return b().getDatabasePath(name); }
    @Override public java.util.concurrent.Executor getMainExecutor() { return b().getMainExecutor(); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public java.util.List mCallbacksRegisteredToSuper;
    public boolean bindIsolatedService(android.content.Intent p0, int p1, java.lang.String p2, java.util.concurrent.Executor p3, android.content.ServiceConnection p4) {
        return b().bindIsolatedService(p0, p1, p2, p3, p4);
    }
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, int p2, android.os.Handler p3, android.os.UserHandle p4) {
        return b().bindServiceAsUser(p0, p1, p2, p3, p4);
    }
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, int p2, android.os.UserHandle p3) {
        return bindService(p0, p1, p2);
    }
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, android.content.Context.BindServiceFlags p2, android.os.Handler p3, android.os.UserHandle p4) {
        return b().bindServiceAsUser(p0, p1, p2, p3, p4);
    }
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, android.content.Context.BindServiceFlags p2, android.os.UserHandle p3) {
        return b().bindServiceAsUser(p0, p1, p2, p3);
    }
    public boolean canLoadUnsafeResources() { return b().canLoadUnsafeResources(); }
    public boolean canStartActivityForResult() { return b().canStartActivityForResult(); }
    @Override public int checkCallingOrSelfUriPermission(android.net.Uri p0, int p1) { return b().checkCallingOrSelfUriPermission(p0, p1); }
    @Override public int[] checkCallingOrSelfUriPermissions(java.util.List p0, int p1) { return b().checkCallingOrSelfUriPermissions(p0, p1); }
    @Override public int[] checkCallingUriPermissions(java.util.List p0, int p1) { return b().checkCallingUriPermissions(p0, p1); }
    @Override public int checkContentUriPermissionFull(android.net.Uri p0, int p1, int p2, int p3) { return b().checkContentUriPermissionFull(p0, p1, p2, p3); }
    @Override public int checkPermission(java.lang.String p0, int p1, int p2, android.os.IBinder p3) { return b().checkPermission(p0, p1, p2, p3); }
    @Override public int checkUriPermission(android.net.Uri p0, int p1, int p2, int p3, android.os.IBinder p4) { return b().checkUriPermission(p0, p1, p2, p3, p4); }
    @Override public int checkUriPermission(android.net.Uri p0, java.lang.String p1, java.lang.String p2, int p3, int p4, int p5) { return b().checkUriPermission(p0, p1, p2, p3, p4, p5); }
    @Override public int[] checkUriPermissions(java.util.List p0, int p1, int p2, int p3) { return b().checkUriPermissions(p0, p1, p2, p3); }
    @Override public void clearWallpaper() throws java.io.IOException { b().clearWallpaper(); }
    @Override public void closeSystemDialogs() { b().closeSystemDialogs(); }
    @Override public android.content.Context createApplicationContext(android.content.pm.ApplicationInfo p0, int p1) { return b().createApplicationContext(p0, p1); }
    public android.content.Context createContextAsUser(android.os.UserHandle p0, int p1) {
        return this;
    }
    @Override public android.content.Context createContextForSdkInSandbox(android.content.pm.ApplicationInfo p0, int p1) { return b().createContextForSdkInSandbox(p0, p1); }
    public android.content.Context createPackageContextAsUser(java.lang.String p0, int p1, android.os.UserHandle p2) {
        try { return createPackageContext(p0, p1); } catch (android.content.pm.PackageManager.NameNotFoundException e) { return null; }
    }
    @Override public android.content.Context createTokenContext(android.os.IBinder p0, android.view.Display p1) { return b().createTokenContext(p0, p1); }
    @Override public void enforceCallingOrSelfUriPermission(android.net.Uri p0, int p1, java.lang.String p2) { b().enforceCallingOrSelfUriPermission(p0, p1, p2); }
    @Override public void enforceCallingPermission(java.lang.String p0, java.lang.String p1) { b().enforceCallingPermission(p0, p1); }
    @Override public void enforceCallingUriPermission(android.net.Uri p0, int p1, java.lang.String p2) { b().enforceCallingUriPermission(p0, p1, p2); }
    @Override public void enforceUriPermission(android.net.Uri p0, int p1, int p2, int p3, java.lang.String p4) { b().enforceUriPermission(p0, p1, p2, p3, p4); }
    @Override public void enforceUriPermission(android.net.Uri p0, java.lang.String p1, java.lang.String p2, int p3, int p4, int p5, java.lang.String p6) { b().enforceUriPermission(p0, p1, p2, p3, p4, p5, p6); }
    @Override public android.os.IBinder getActivityToken() { return b().getActivityToken(); }
    @Override public int getAssociatedDisplayId() { return b().getAssociatedDisplayId(); }
    @Override public android.view.autofill.AutofillManager.AutofillClient getAutofillClient() { return b().getAutofillClient(); }
    @Override public android.content.ContentCaptureOptions getContentCaptureOptions() { return b().getContentCaptureOptions(); }
    @Override public java.io.File getCrateDir(java.lang.String p0) { return b().getCrateDir(p0); }
    public android.view.Display getDisplayNoVerify() { return b().getDisplayNoVerify(); }
    public android.os.Handler getMainThreadHandler() { return b().getMainThreadHandler(); }
    @Override public int getNextAutofillId() { return b().getNextAutofillId(); }
    @Override public android.content.ContextParams getParams() { return b().getParams(); }
    @Override public int getPermissionRequestState(java.lang.String p0) { return b().getPermissionRequestState(p0); }
    @Override public java.io.File getPreloadsFileCache() { return b().getPreloadsFileCache(); }
    @Override public android.os.IBinder getProcessToken() { return b().getProcessToken(); }
    @Override public java.util.List getRegisteredIntentFilters(android.content.BroadcastReceiver p0) { return b().getRegisteredIntentFilters(p0); }
    @Override public android.app.IServiceConnection getServiceDispatcher(android.content.ServiceConnection p0, android.os.Handler p1, long p2) { return b().getServiceDispatcher(p0, p1, p2); }
    public android.os.UserHandle getUser() { return b().getUser(); }
    @Override public android.graphics.drawable.Drawable getWallpaper() { return b().getWallpaper(); }
    @Override public int getWallpaperDesiredMinimumHeight() { return b().getWallpaperDesiredMinimumHeight(); }
    @Override public int getWallpaperDesiredMinimumWidth() { return b().getWallpaperDesiredMinimumWidth(); }
    @Override public android.os.IBinder getWindowContextToken() { return b().getWindowContextToken(); }
    @Override public boolean isConfigurationContext() { return b().isConfigurationContext(); }
    @Override public android.graphics.drawable.Drawable peekWallpaper() { return b().peekWallpaper(); }
    @Override public void rebindService(android.content.ServiceConnection p0, android.content.Context.BindServiceFlags p1) { b().rebindService(p0, p1); }
    @Override public void registerDeviceIdChangeListener(java.util.concurrent.Executor p0, java.util.function.IntConsumer p1) { b().registerDeviceIdChangeListener(p0, p1); }
    public android.content.Intent registerReceiverAsUser(android.content.BroadcastReceiver p0, android.os.UserHandle p1, android.content.IntentFilter p2, java.lang.String p3, android.os.Handler p4) {
        return registerReceiver(p0, p2, p3, p4);
    }
    public android.content.Intent registerReceiverAsUser(android.content.BroadcastReceiver p0, android.os.UserHandle p1, android.content.IntentFilter p2, java.lang.String p3, android.os.Handler p4, int p5) {
        return registerReceiver(p0, p2, p3, p4, p5);
    }
    @Override public android.content.Intent registerReceiverForAllUsers(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, java.lang.String p2, android.os.Handler p3) { return b().registerReceiverForAllUsers(p0, p1, p2, p3); }
    @Override public android.content.Intent registerReceiverForAllUsers(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, java.lang.String p2, android.os.Handler p3, int p4) { return b().registerReceiverForAllUsers(p0, p1, p2, p3, p4); }
    @Override public void reloadSharedPreferences() { b().reloadSharedPreferences(); }
    @Override public void removeStickyBroadcast(android.content.Intent p0) { b().removeStickyBroadcast(p0); }
    @Override public void removeStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) { b().removeStickyBroadcastAsUser(p0, p1); }
    @Override public void revokeSelfPermissionsOnKill(java.util.Collection p0) { b().revokeSelfPermissionsOnKill(p0); }
    @Override public void revokeUriPermission(java.lang.String p0, android.net.Uri p1, int p2) { b().revokeUriPermission(p0, p1, p2); }
    @Override public void sendBroadcast(android.content.Intent p0, java.lang.String p1, int p2) { b().sendBroadcast(p0, p1, p2); }
    @Override public void sendBroadcast(android.content.Intent p0, java.lang.String p1, android.os.Bundle p2) { b().sendBroadcast(p0, p1, p2); }
    @Override public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) { b().sendBroadcastAsUser(p0, p1); }
    @Override public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, java.lang.String p2) { b().sendBroadcastAsUser(p0, p1, p2); }
    @Override public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, java.lang.String p2, int p3) { b().sendBroadcastAsUser(p0, p1, p2, p3); }
    @Override public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, java.lang.String p2, android.os.Bundle p3) { b().sendBroadcastAsUser(p0, p1, p2, p3); }
    @Override public void sendBroadcastAsUserMultiplePermissions(android.content.Intent p0, android.os.UserHandle p1, java.lang.String[] p2) { b().sendBroadcastAsUserMultiplePermissions(p0, p1, p2); }
    @Override public void sendBroadcastMultiplePermissions(android.content.Intent p0, java.lang.String[] p1) { b().sendBroadcastMultiplePermissions(p0, p1); }
    @Override public void sendBroadcastMultiplePermissions(android.content.Intent p0, java.lang.String[] p1, android.os.Bundle p2) { b().sendBroadcastMultiplePermissions(p0, p1, p2); }
    @Override public void sendBroadcastMultiplePermissions(android.content.Intent p0, java.lang.String[] p1, java.lang.String[] p2, java.lang.String[] p3, android.app.BroadcastOptions p4) { b().sendBroadcastMultiplePermissions(p0, p1, p2, p3, p4); }
    @Override public void sendOrderedBroadcast(android.content.Intent p0, int p1, java.lang.String p2, java.lang.String p3, android.content.BroadcastReceiver p4, android.os.Handler p5, java.lang.String p6, android.os.Bundle p7, android.os.Bundle p8) { b().sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6, p7, p8); }
    @Override public void sendOrderedBroadcast(android.content.Intent p0, java.lang.String p1, int p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, java.lang.String p6, android.os.Bundle p7) { b().sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6, p7); }
    @Override public void sendOrderedBroadcast(android.content.Intent p0, java.lang.String p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, java.lang.String p5, android.os.Bundle p6) { b().sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6); }
    @Override public void sendOrderedBroadcast(android.content.Intent p0, java.lang.String p1, android.os.Bundle p2) { b().sendOrderedBroadcast(p0, p1, p2); }
    @Override public void sendOrderedBroadcast(android.content.Intent p0, java.lang.String p1, android.os.Bundle p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, java.lang.String p6, android.os.Bundle p7) { b().sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6, p7); }
    @Override public void sendOrderedBroadcast(android.content.Intent p0, java.lang.String p1, java.lang.String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, java.lang.String p6, android.os.Bundle p7) { b().sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6, p7); }
    @Override public void sendOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, java.lang.String p2, int p3, android.content.BroadcastReceiver p4, android.os.Handler p5, int p6, java.lang.String p7, android.os.Bundle p8) { b().sendOrderedBroadcastAsUser(p0, p1, p2, p3, p4, p5, p6, p7, p8); }
    @Override public void sendOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, java.lang.String p2, int p3, android.os.Bundle p4, android.content.BroadcastReceiver p5, android.os.Handler p6, int p7, java.lang.String p8, android.os.Bundle p9) { b().sendOrderedBroadcastAsUser(p0, p1, p2, p3, p4, p5, p6, p7, p8, p9); }
    @Override public void sendOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, java.lang.String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, java.lang.String p6, android.os.Bundle p7) { b().sendOrderedBroadcastAsUser(p0, p1, p2, p3, p4, p5, p6, p7); }
    @Override public void sendOrderedBroadcastAsUserMultiplePermissions(android.content.Intent p0, android.os.UserHandle p1, java.lang.String[] p2, int p3, android.os.Bundle p4, android.content.BroadcastReceiver p5, android.os.Handler p6, int p7, java.lang.String p8, android.os.Bundle p9) { b().sendOrderedBroadcastAsUserMultiplePermissions(p0, p1, p2, p3, p4, p5, p6, p7, p8, p9); }
    @Override public void sendOrderedBroadcastMultiplePermissions(android.content.Intent p0, java.lang.String[] p1, java.lang.String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, java.lang.String p6, android.os.Bundle p7, android.os.Bundle p8) { b().sendOrderedBroadcastMultiplePermissions(p0, p1, p2, p3, p4, p5, p6, p7, p8); }
    @Override public void sendOrderedBroadcastMultiplePermissions(android.content.Intent p0, java.lang.String[] p1, java.lang.String[] p2, java.lang.String p3, android.content.BroadcastReceiver p4, android.os.Handler p5, int p6, java.lang.String p7, android.os.Bundle p8, android.os.Bundle p9) { b().sendOrderedBroadcastMultiplePermissions(p0, p1, p2, p3, p4, p5, p6, p7, p8, p9); }
    @Override public void sendStickyBroadcast(android.content.Intent p0, android.os.Bundle p1) { b().sendStickyBroadcast(p0, p1); }
    @Override public void sendStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) { b().sendStickyBroadcastAsUser(p0, p1); }
    @Override public void sendStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, android.os.Bundle p2) { b().sendStickyBroadcastAsUser(p0, p1, p2); }
    @Override public void sendStickyOrderedBroadcast(android.content.Intent p0, android.content.BroadcastReceiver p1, android.os.Handler p2, int p3, java.lang.String p4, android.os.Bundle p5) { b().sendStickyOrderedBroadcast(p0, p1, p2, p3, p4, p5); }
    @Override public void sendStickyOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, java.lang.String p5, android.os.Bundle p6) { b().sendStickyOrderedBroadcastAsUser(p0, p1, p2, p3, p4, p5, p6); }
    @Override public void setAutofillClient(android.view.autofill.AutofillManager.AutofillClient p0) { b().setAutofillClient(p0); }
    @Override public void setContentCaptureOptions(android.content.ContentCaptureOptions p0) { b().setContentCaptureOptions(p0); }
    @Override public void setWallpaper(android.graphics.Bitmap p0) throws java.io.IOException { b().setWallpaper(p0); }
    @Override public void setWallpaper(java.io.InputStream p0) throws java.io.IOException { b().setWallpaper(p0); }
    public int startActivitiesAsUser(android.content.Intent[] p0, android.os.Bundle p1, android.os.UserHandle p2) {
        startActivities(p0, p1); return 0;
    }
    public void startActivityAsUser(android.content.Intent p0, android.os.Bundle p1, android.os.UserHandle p2) {
        startActivity(p0, p1);
    }
    public void startActivityAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        startActivity(p0);
    }
    public void startActivityForResult(java.lang.String who, android.content.Intent i, int request, android.os.Bundle o) { b().startActivityForResult(who, i, request, o); }
    public android.content.ComponentName startForegroundServiceAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        return startForegroundService(p0);
    }
    @Override public boolean startInstrumentation(android.content.ComponentName p0, java.lang.String p1, android.os.Bundle p2) { return b().startInstrumentation(p0, p1, p2); }
    public void startIntentSender(android.content.IntentSender s, android.content.Intent fill, int mask, int values, int more) throws IntentSender.SendIntentException {
        b().startIntentSender(s, fill, mask, values, more);
    }
    public void startIntentSender(android.content.IntentSender s, android.content.Intent fill, int mask, int values, int more, android.os.Bundle options) throws IntentSender.SendIntentException {
        b().startIntentSender(s, fill, mask, values, more, options);
    }
    public android.content.ComponentName startServiceAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        return startService(p0);
    }
    public boolean stopServiceAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        return stopService(p0);
    }
    @Override public void unregisterDeviceIdChangeListener(java.util.function.IntConsumer p0) { b().unregisterDeviceIdChangeListener(p0); }
    @Override public void updateDeviceId(int p0) { b().updateDeviceId(p0); }
    @Override public void updateServiceBindings(java.util.List p0) { b().updateServiceBindings(p0); }
    @Override public void updateServiceGroup(android.content.ServiceConnection p0, int p1, int p2) { b().updateServiceGroup(p0, p1, p2); }
    // ---- end of generated members
}

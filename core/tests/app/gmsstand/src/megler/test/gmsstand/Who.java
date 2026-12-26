package megler.test.gmsstand;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import java.util.Arrays;

/** What this process is told of the caller whose call it runs: what Google Play services ask of the app that calls them. */
final class Who {
    private Who() {}

    @SuppressWarnings("deprecation")
    static Bundle of(Context c, IBinder back) throws RemoteException {
        PackageManager pm = c.getPackageManager();
        Bundle b = new Bundle();
        int uid = Binder.getCallingUid();
        b.putInt("uid", uid);
        b.putInt("pid", Binder.getCallingPid());
        b.putInt("myUid", Process.myUid());
        b.putInt("myPid", Process.myPid());
        String[] packages = pm.getPackagesForUid(uid);
        b.putStringArray("packages", packages);
        b.putString("name", pm.getNameForUid(uid));
        b.putBoolean("internet", c.checkCallingPermission("android.permission.INTERNET") == PackageManager.PERMISSION_GRANTED);
        b.putBoolean("location", c.checkCallingPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED);
        b.putBoolean("contacts", c.checkPermission("android.permission.READ_CONTACTS", Binder.getCallingPid(), uid) == PackageManager.PERMISSION_GRANTED);
        try { c.enforceCallingPermission("android.permission.READ_CONTACTS", "the list"); } catch (SecurityException e) { b.putString("refused", e.getMessage()); }
        if (packages != null && packages.length > 0) try {
            b.putBoolean("sameUid", pm.getPackageUid(packages[0], 0) == uid);
            b.putBoolean("byPackage", pm.checkPermission("android.permission.ACCESS_FINE_LOCATION", packages[0]) == PackageManager.PERMISSION_GRANTED);
            PackageInfo p = pm.getPackageInfo(packages[0], PackageManager.GET_SIGNATURES | PackageManager.GET_PERMISSIONS);
            b.putByteArray("signature", p.signatures == null || p.signatures.length == 0 ? null : p.signatures[0].toByteArray());
            b.putInt("version", p.versionCode);
            b.putStringArray("asks", p.requestedPermissions);
            ApplicationInfo a = pm.getApplicationInfo(packages[0], PackageManager.GET_META_DATA);
            b.putInt("target", a.targetSdkVersion);
            b.putInt("infoUid", a.uid);
            b.putString("game", a.metaData == null ? null : a.metaData.getString("megler.test.GAME"));
        } catch (PackageManager.NameNotFoundException e) { b.putString("unknown", e.getMessage()); }
        boolean running = false;
        for (android.app.ActivityManager.RunningAppProcessInfo i : ((android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getRunningAppProcesses())
            running |= i.uid == uid && i.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND && packages != null && i.pkgList != null
                && Arrays.asList(i.pkgList).contains(packages[0]);
        b.putBoolean("running", running);
        android.app.AppOpsManager ops = (android.app.AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
        try { ops.checkPackage(uid, "com.example.another"); } catch (SecurityException e) { b.putString("another", e.getMessage()); }
        if (packages != null) try { ops.checkPackage(uid, packages[0]); } catch (SecurityException e) { b.putString("notItself", e.getMessage()); }
        if (back != null) {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                back.transact(IBinder.FIRST_CALL_TRANSACTION, d, r, 0);
                b.putBundle("back", r.readBundle(Who.class.getClassLoader()));
            } finally { d.recycle(); r.recycle(); }
        }
        // (the caller is the same after a call of this process's own inside his, and this process itself once cleared)
        b.putInt("after", Binder.getCallingUid());
        long token = Binder.clearCallingIdentity();
        b.putInt("cleared", Binder.getCallingUid());
        b.putInt("clearedPid", Binder.getCallingPid());
        Binder.restoreCallingIdentity(token);
        b.putInt("restored", Binder.getCallingUid());
        return b;
    }
}

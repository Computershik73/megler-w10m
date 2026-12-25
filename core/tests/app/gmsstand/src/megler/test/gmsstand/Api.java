package megler.test.gmsstand;

import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

/**
 * The stand-in's bound API, its transactions by hand:
 *   1  the caller as this process sees it: its uid (Binder.getCallingUid), and this process's package and a number it chose
 *   2  a PendingIntent of the client's and an IntentSender of it sent from here (the client hears both broadcasts), and a
 *      PendingIntent of this process's given back
 *   3  all this process is told of its caller (Who), who is called back meanwhile
 *   4  a PendingIntent of a screen of its own (SignIn), with objects of its own classes in the intent
 *   5  how many requests for a passkey were cancelled before it answered (Keys)
 *   6  how many requests the account's authenticator had (Authenticator)
 *   7  what this process was told of the accounts (Told)
 *   8  the account of that name added here, or removed where there is one
 *   9  the broadcast Screen.SAID sent from here, to this package and to all
 *  10  the caller's attribution source held against who calls (Sources)
 *  11  a module of theirs for the caller's process to load, as Dynamite's are: the path of its APK, in the folder they keep them in
 *  12  one of Google's settings (GServices) as this process reads it, set here first where the caller gives a value
 *  13  how important the caller's process is, its package's, and this one; and what this process was told of the caller's since it
 *      was asked first, as it passed the line between an app that is seen, or has a service in the foreground, and any other
 */
public class Api extends Service {
    static final String TAG = "GmsStand";
    static final long TOKEN = new java.util.Random().nextLong();
    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            switch (code) {
            case 1:
                reply.writeInt(Binder.getCallingUid());
                reply.writeString(getPackageName());
                reply.writeLong(TOKEN);
                return true;
            case 5:
                reply.writeInt(Keys.cancelled);
                return true;
            case 6:
                reply.writeInt(Authenticator.asked.get());
                return true;
            case 10:
                Sources.asked(Api.this, data, reply);
                return true;
            case 11:
                try { reply.writeString(module().getPath()); } catch (java.io.IOException e) { throw new IllegalStateException("the module could not be made", e); }
                return true;
            case 12: {
                android.net.Uri settings = android.net.Uri.parse("content://com.google.android.gsf.gservices");
                String name = data.readString(), value = data.readString();
                if (value != null) {
                    android.content.ContentValues v = new android.content.ContentValues();
                    v.put(name, value);
                    getContentResolver().update(android.net.Uri.withAppendedPath(settings, "main_diff"), v, null, null);
                }
                try (android.database.Cursor c = getContentResolver().query(settings, null, null, new String[] { name }, null)) {
                    reply.writeString(c != null && c.moveToFirst() ? c.getString(1) : null);
                }
                return true;
            }
            case 13: {
                final int uid = Binder.getCallingUid();
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                android.app.ActivityManager.RunningAppProcessInfo mine = new android.app.ActivityManager.RunningAppProcessInfo();
                android.app.ActivityManager.getMyMemoryState(mine);
                int listed = -1;
                for (android.app.ActivityManager.RunningAppProcessInfo i : am.getRunningAppProcesses()) if (i.uid == uid) listed = i.importance;
                try {
                    // (the system's API, which Google Play services have)
                    java.lang.reflect.Method ofUid = am.getClass().getMethod("getUidImportance", int.class);
                    reply.writeInt((Integer) ofUid.invoke(am, uid));
                    reply.writeInt((Integer) am.getClass().getMethod("getPackageImportance", String.class).invoke(am, getPackageManager().getNameForUid(uid)));
                    reply.writeInt(listed);
                    reply.writeInt(mine.importance);
                    reply.writeInt((Integer) ofUid.invoke(am, 19999));
                    synchronized (heard) {
                        if (!listens) {
                            Class<?> type = Class.forName("android.app.ActivityManager$OnUidImportanceListener");
                            Object l = java.lang.reflect.Proxy.newProxyInstance(Api.class.getClassLoader(), new Class<?>[] { type }, (p, m, a) -> {
                                if (!"onUidImportance".equals(m.getName())) return "equals".equals(m.getName()) ? (Object) (p == a[0]) : "hashCode".equals(m.getName()) ? (Object) 1 : "a listener";
                                synchronized (heard) { if ((Integer) a[0] == uid) heard.add((Integer) a[1]); }
                                return null;
                            });
                            am.getClass().getMethod("addOnUidImportanceListener", type, int.class).invoke(am, l, 125);
                        }
                        listens = true;
                        reply.writeString(heard.toString());
                    }
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                return true;
            }
            case 9:
                sendBroadcast(new Intent(Screen.SAID).setPackage(getPackageName()).putExtra("what", "theirs"));
                sendBroadcast(new Intent(Screen.SAID).putExtra("what", "all"));
                return true;
            case 7:
                reply.writeStringList(new java.util.ArrayList<>(Told.told));
                return true;
            case 8: {
                android.accounts.AccountManager am = android.accounts.AccountManager.get(Api.this);
                android.accounts.Account a = new android.accounts.Account(data.readString(), SignIn.TYPE);
                if (!am.removeAccountExplicitly(a)) am.addAccountExplicitly(a, "theirs", null);
                return true;
            }
            case 4:
                reply.writeParcelable(PendingIntent.getActivity(Api.this, 4, SignIn.intent(Api.this), 0), 0);
                return true;
            case 3:
                try { reply.writeBundle(Who.of(Api.this, data.readStrongBinder())); } catch (android.os.RemoteException e) { throw new IllegalStateException(e); }
                return true;
            case 2: {
                PendingIntent theirs = data.readParcelable(PendingIntent.class.getClassLoader());
                Log.i(TAG, "the client's PendingIntent, made by " + (theirs == null ? null : theirs.getCreatorPackage()));
                try {
                    if (theirs != null) theirs.send(Api.this, 7, new Intent().putExtra("from", "the stand-in"));
                } catch (PendingIntent.CanceledException e) { Log.e(TAG, "the client's PendingIntent was canceled", e); }
                android.content.IntentSender sender = data.readParcelable(android.content.IntentSender.class.getClassLoader());
                try {
                    if (sender != null) sender.sendIntent(Api.this, 7, new Intent().putExtra("from", sender.getCreatorPackage() + "'s sender"), null, null);
                } catch (android.content.IntentSender.SendIntentException e) { Log.e(TAG, "the client's IntentSender was canceled", e); }
                PendingIntent mine = PendingIntent.getBroadcast(Api.this, 0, new Intent("megler.test.gmsstand.PING").setPackage(getPackageName()), 0);
                reply.writeString(theirs == null ? null : theirs.getCreatorPackage());
                reply.writeParcelable(mine, 0);
                return true;
            }
            }
            return false;
        }
    };
    private final java.util.List<Integer> heard = new java.util.ArrayList<>();
    private boolean listens;
    /* (This package's own APK is the module: it has classes the caller's process does not.) */
    private java.io.File module() throws java.io.IOException {
        java.io.File dir = new java.io.File(createDeviceProtectedStorageContext().getDir("chimera", 0), "m/00000001"), apk = new java.io.File(dir, "Module.uncompressed.apk");
        dir.mkdirs();
        try (java.io.InputStream in = new java.io.FileInputStream(getPackageCodePath()); java.io.OutputStream out = new java.io.FileOutputStream(apk)) {
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        }
        return apk;
    }
    @Override public IBinder onBind(Intent intent) {
        Log.i(TAG, "bound for " + intent + " in " + getPackageName() + "'s own process");
        return binder;
    }
}

package megler.test.data;

/**
 * The step boot-loaded-class loads this class out of the app's own APK with the boot class loader -- new
 * DexFile(path).loadClass(name, null) --, as Facebook's apps load helpers of theirs to be let call hidden members. The
 * framework's classes that a method of it takes, that it extends, makes and catches are found, as on Android, where they lie
 * on the boot class path; the app's own are not.
 */
final class BootLoaded {
    private BootLoaded() {}

    /** What extends a class of the framework's, loaded as this class is. */
    static final class Remote extends android.os.Binder {
        @Override
        protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) {
            reply.writeString("remote " + code);
            return true;
        }
    }

    static String apply(android.content.Context c, android.content.pm.PackageManager p) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
        new Remote().transact(7, data, reply, 0);
        reply.setDataPosition(0);
        android.view.View[] views = { new android.view.View(c) };
        String missing;
        try {
            missing = p.getPackageInfo("megler.test.nowhere", 0).packageName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            missing = "none";
        }
        String app;
        try {
            app = Twin.who();
        } catch (NoClassDefFoundError e) {
            app = "unseen";
        }
        return c.getPackageName() + ", " + reply.readString() + ", " + (views[0].getContext() == c) + ", " + missing + ", the app's " + app;
    }
}

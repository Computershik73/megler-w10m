// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android's hidden observer of a package's sizes, as its
// IPackageStatsObserver.aidl has it, with the Stub that apps extend: PackageManager.getPackageSizeInfo (by reflection) answers through it. The platform's IPackageManager
// (android.content.pm.IPackageManager) names it in its signatures too.
package android.content.pm;

public interface IPackageStatsObserver extends android.os.IInterface {
    void onGetStatsCompleted(PackageStats pStats, boolean succeeded) throws android.os.RemoteException;

    abstract class Stub extends android.os.Binder implements IPackageStatsObserver {
        private static final String DESCRIPTOR = "android.content.pm.IPackageStatsObserver";
        public Stub() { attachInterface(this, DESCRIPTOR); }
        public static IPackageStatsObserver asInterface(android.os.IBinder obj) {
            final android.os.IInterface i = obj == null ? null : obj.queryLocalInterface(DESCRIPTOR);
            return i instanceof IPackageStatsObserver ? (IPackageStatsObserver) i : null;
        }
        @Override public android.os.IBinder asBinder() { return this; }
    }
}

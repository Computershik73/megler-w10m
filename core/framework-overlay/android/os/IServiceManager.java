// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it). Android 14's interface of the service manager, as its
// IServiceManager.aidl has it, but for the calls that take classes only the platform's own code has (IServiceCallback, IClientCallback, ConnectionInfo, ServiceDebugInfo).
// Who asks for it, and why: com.android.internal.os.BinderInternal.
package android.os;

/** Basic interface for finding and publishing system services (Android's). */
public interface IServiceManager extends IInterface {
    String DESCRIPTOR = "android.os.IServiceManager";

    int DUMP_FLAG_PRIORITY_CRITICAL = 1;
    int DUMP_FLAG_PRIORITY_HIGH = 2;
    int DUMP_FLAG_PRIORITY_NORMAL = 4;
    int DUMP_FLAG_PRIORITY_DEFAULT = 8;
    int DUMP_FLAG_PRIORITY_ALL = 15;
    int DUMP_FLAG_PROTO = 16;

    IBinder getService(String name) throws RemoteException;
    IBinder checkService(String name) throws RemoteException;
    void addService(String name, IBinder service, boolean allowIsolated, int dumpPriority) throws RemoteException;
    String[] listServices(int dumpPriority) throws RemoteException;
    boolean isDeclared(String name) throws RemoteException;
    String[] getDeclaredInstances(String iface) throws RemoteException;
    String updatableViaApex(String name) throws RemoteException;
    String[] getUpdatableNames(String apexName) throws RemoteException;

    /** The service's side: the one there is, android.os.ServiceManager's, is in the app's own process. */
    abstract class Stub extends Binder implements IServiceManager {
        public Stub() { attachInterface(this, DESCRIPTOR); }
        public static IServiceManager asInterface(IBinder obj) {
            IInterface i = obj == null ? null : obj.queryLocalInterface(DESCRIPTOR);
            return i instanceof IServiceManager ? (IServiceManager) i : null;
        }
        @Override public IBinder asBinder() { return this; }
    }
}

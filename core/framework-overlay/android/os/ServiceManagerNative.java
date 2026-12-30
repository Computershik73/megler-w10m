// Megler: a class the framework did not have (core/framework-overlay; tools/build-framework.sh adds it): Android 14's, with ServiceManagerProxy, which its asInterface gives
// and which code of apps names itself (android/os/ServiceManagerProxy, by JNI). Who asks for them, and why: com.android.internal.os.BinderInternal.
package android.os;

/** Native implementation of the service manager (Android's): the way from its binder to its interface. */
public final class ServiceManagerNative {
    private ServiceManagerNative() {}

    public static IServiceManager asInterface(IBinder obj) {
        if (obj == null) return null;
        // (Always the proxy, as on Android: the service manager is never local to an app.)
        return new ServiceManagerProxy(obj);
    }
}

class ServiceManagerProxy implements IServiceManager {
    private IBinder mRemote;
    private IServiceManager mServiceManager;

    public ServiceManagerProxy(IBinder remote) {
        mRemote = remote;
        mServiceManager = IServiceManager.Stub.asInterface(remote);
    }

    public IBinder asBinder() { return mRemote; }
    /* (Android's calls checkService too: old versions of the service manager had both.) */
    public IBinder getService(String name) throws RemoteException { return there().checkService(name); }
    public IBinder checkService(String name) throws RemoteException { return there().checkService(name); }
    public void addService(String name, IBinder service, boolean allowIsolated, int dumpPriority) throws RemoteException {
        there().addService(name, service, allowIsolated, dumpPriority);
    }
    public String[] listServices(int dumpPriority) throws RemoteException { return there().listServices(dumpPriority); }
    public boolean isDeclared(String name) throws RemoteException { return there().isDeclared(name); }
    public String[] getDeclaredInstances(String iface) throws RemoteException { return there().getDeclaredInstances(iface); }
    public String updatableViaApex(String name) throws RemoteException { return there().updatableViaApex(name); }
    public String[] getUpdatableNames(String apexName) throws RemoteException { return there().getUpdatableNames(apexName); }

    private IServiceManager there() throws RemoteException {
        if (mServiceManager == null) throw new DeadObjectException();          // a binder that is no service manager's
        return mServiceManager;
    }
}

package android.os;

import android.util.Log;
import java.io.FileDescriptor;
import java.util.ArrayList;

/**
 * A binder of another process, by Android's name for it: its calls go over the channel between the processes of two of Megler's packages (megler.Ipc), as Android's go through the
 * kernel's driver. The system's services are this process's own objects here, and are none of these.
 *
 * Native code looks for the class by its name. Shumei's libsmsdk.so does (TapTap, site report #272): there was none, the exception of a class not found stayed with the thread, and ART
 * ended the app at the thread's next call.
 */
public final class BinderProxy implements IBinder {
    /** The channel its calls go over, and the process at the other end. */
    public interface Far {
        boolean call(int id, boolean own, int code, Parcel data, Parcel reply, int flags) throws RemoteException;
        boolean dead();
        String peerPackage();
    }
    public final Far meglerFar;
    /** Its number on the channel. */
    public final int meglerId;
    /** Its calls are Google Play services' own (megler.Ipc's Speaker). */
    public final boolean meglerOwn;
    private final ArrayList<DeathRecipient> mRecipients = new ArrayList<>();
    private boolean mGone;

    public BinderProxy(Far far, int id, boolean own) { meglerFar = far; meglerId = id; meglerOwn = own; }

    @Override public boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (data != null) data.setDataPosition(0);
        boolean r = transactNative(code, data, reply, flags);
        if (reply != null) reply.setDataPosition(0);
        return r;
    }
    public boolean transactNative(int code, Parcel data, Parcel reply, int flags) throws RemoteException { return meglerFar.call(meglerId, meglerOwn, code, data, reply, flags); }
    @Override public String getInterfaceDescriptor() throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            transact(INTERFACE_TRANSACTION, data, reply, 0);
            return reply.readString();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
    @Override public boolean pingBinder() { return !meglerFar.dead(); }
    @Override public boolean isBinderAlive() { return !meglerFar.dead(); }
    @Override public IInterface queryLocalInterface(String descriptor) { return null; }
    @Override public void dump(FileDescriptor fd, String[] args) {}
    @Override public void dumpAsync(FileDescriptor fd, String[] args) {}
    @Override public void linkToDeath(DeathRecipient r, int flags) throws RemoteException {
        synchronized (mRecipients) {
            if (mGone) throw new DeadObjectException("the process of " + meglerFar.peerPackage() + " has ended");
            mRecipients.add(r);
        }
    }
    @Override public boolean unlinkToDeath(DeathRecipient r, int flags) {
        synchronized (mRecipients) { return mRecipients.remove(r); }
    }
    /** The other side has ended: who asked to be told is, once. */
    public void meglerDied() {
        ArrayList<DeathRecipient> told;
        synchronized (mRecipients) {
            if (mGone) return;
            mGone = true;
            told = new ArrayList<>(mRecipients);
            mRecipients.clear();
        }
        for (DeathRecipient r : told) {
            try { r.binderDied(this); } catch (RuntimeException e) { Log.w("BinderNative", "Uncaught exception from death notification", e); }
        }
    }
    @Override public String toString() { return "android.os.BinderProxy@" + Integer.toHexString(hashCode()) + " (" + meglerFar.peerPackage() + " #" + meglerId + (meglerOwn ? ", as itself" : "") + ")"; }
}

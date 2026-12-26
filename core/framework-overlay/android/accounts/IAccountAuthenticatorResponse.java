// Overlay of core/framework/gen-src/android/accounts/IAccountAuthenticatorResponse.java (tools/build-framework.sh).
// It differs in having Android's methods, and a Stub: the generated stub was an empty interface, and nothing could answer
// an account request (android.accounts.AccountManager, megler.Accounts). An authenticator and the account manager are in
// one process here, so a response is a Binder that is the response itself (queryLocalInterface) -- but for Google Play
// services in a process of their own (megler.Ipc), whose answers come through a proxy, one-way as Android's.
package android.accounts;

import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

public interface IAccountAuthenticatorResponse extends android.os.IInterface {
    void onResult(Bundle value) throws RemoteException;
    void onRequestContinued() throws RemoteException;
    void onError(int errorCode, String errorMessage) throws RemoteException;

    abstract class Stub extends android.os.Binder implements IAccountAuthenticatorResponse {
        public static final String DESCRIPTOR = "android.accounts.IAccountAuthenticatorResponse";
        public Stub() { attachInterface(this, DESCRIPTOR); }
        public static IAccountAuthenticatorResponse asInterface(IBinder b) {
            if (b == null) return null;
            android.os.IInterface local = b.queryLocalInterface(DESCRIPTOR);
            if (local instanceof IAccountAuthenticatorResponse) return (IAccountAuthenticatorResponse) local;
            return b instanceof android.os.Binder ? null : new Proxy(b);
        }
        @Override public IBinder asBinder() { return this; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code < Proxy.RESULT || code > Proxy.ERROR) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            if (code == Proxy.RESULT) onResult(data.readBundle());
            else if (code == Proxy.CONTINUED) onRequestContinued();
            else onError(data.readInt(), data.readString());
            return true;
        }
    }

    /** The response of an account manager in another process. */
    final class Proxy implements IAccountAuthenticatorResponse {
        static final int RESULT = 1, CONTINUED = 2, ERROR = 3;
        private final IBinder there;
        Proxy(IBinder there) { this.there = there; }
        @Override public IBinder asBinder() { return there; }
        private void say(int what, Bundle value, int code, String message) throws RemoteException {
            Parcel d = Parcel.obtain();
            try {
                d.writeInterfaceToken(Stub.DESCRIPTOR);
                if (what == RESULT) d.writeBundle(value);
                else if (what == ERROR) { d.writeInt(code); d.writeString(message); }
                there.transact(what, d, null, IBinder.FLAG_ONEWAY);
            } finally {
                d.recycle();
            }
        }
        @Override public void onResult(Bundle value) throws RemoteException { say(RESULT, value, 0, null); }
        @Override public void onRequestContinued() throws RemoteException { say(CONTINUED, null, 0, null); }
        @Override public void onError(int code, String message) throws RemoteException { say(ERROR, null, code, message); }
    }
}

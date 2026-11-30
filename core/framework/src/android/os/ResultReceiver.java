package android.os;

/**
 * As Android's: a receiver made by its owner is local and hands send() to onReceiveResult, on its handler if it has one. Written
 * into a parcel it is a binder (made once) that carries send() back to it; read from a parcel (CREATOR) it is a receiver that
 * is not local, whose send() goes through that binder. androidx's credentials library copies the receiver it hands Google Play
 * services' hidden activity so (CredentialProviderBaseController.toIpcFriendlyResultReceiver: writeToParcel, then
 * ResultReceiver.CREATOR.createFromParcel), and with the CREATOR left null WhatsApp ended as it offered to make a passkey.
 */
public class ResultReceiver implements Parcelable {
    private static final String DESCRIPTOR = "com.android.internal.os.IResultReceiver";
    private final boolean mLocal;
    private final Handler mHandler;
    private IBinder mReceiver;

    public ResultReceiver(Handler h) { mLocal = true; mHandler = h; }
    ResultReceiver(Parcel in) { mLocal = false; mHandler = null; mReceiver = in.readStrongBinder(); }

    public void send(int code, Bundle data) {
        if (mLocal) {
            if (mHandler != null) mHandler.post(() -> onReceiveResult(code, data)); else onReceiveResult(code, data);
            return;
        }
        if (mReceiver == null) return;
        Parcel p = Parcel.obtain();
        try {
            p.writeInterfaceToken(DESCRIPTOR);
            p.writeInt(code);
            if (data != null) { p.writeInt(1); data.writeToParcel(p, 0); } else p.writeInt(0);
            mReceiver.transact(IBinder.FIRST_CALL_TRANSACTION, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
        } finally { p.recycle(); }
    }
    protected void onReceiveResult(int code, Bundle data) {}
    public int describeContents() { return 0; }
    public void writeToParcel(Parcel out, int flags) {
        synchronized (this) {
            if (mReceiver == null) mReceiver = new Receiver(this);
            out.writeStrongBinder(mReceiver);
        }
    }
    public static final Parcelable.Creator<ResultReceiver> CREATOR = new Parcelable.Creator<ResultReceiver>() {
        public ResultReceiver createFromParcel(Parcel in) { return new ResultReceiver(in); }
        public ResultReceiver[] newArray(int n) { return new ResultReceiver[n]; }
    };

    /** The binder a local receiver is written as (Android's IResultReceiver.Stub): send(code, bundle), one way. */
    private static final class Receiver extends Binder {
        private final ResultReceiver mOwner;
        Receiver(ResultReceiver owner) { mOwner = owner; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            int result = data.readInt();
            Bundle bundle = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
            if (mOwner.mHandler != null) mOwner.mHandler.post(() -> mOwner.onReceiveResult(result, bundle)); else mOwner.onReceiveResult(result, bundle);
            return true;
        }
    }
}

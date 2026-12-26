// Overlay of core/framework/gen-src/android/accounts/AbstractAccountAuthenticator.java (tools/build-framework.sh).
// It differs in giving an authenticator's service something to return from onBind: the generated stub's getIBinder was
// null, and no account request could reach an authenticator (microG's for Google accounts, an app's own). The account manager
// is in the same process here (android.accounts.AccountManager), so the binder is the authenticator's own Transport, through
// which the account manager calls its methods directly; Android's goes through IAccountAuthenticator. The defaults of the
// methods that are not abstract are Android's.
//
// Google Play services in a process of their own (megler.Ipc) are the exception: the account manager of an app has a proxy of
// their Transport, and calls it as Android's does (Remote), each request a one-way transaction with a response the answer
// comes to. There a request runs on a thread of its own: it takes as long as the network does, and the one-way calls of a
// channel run one after another.
package android.accounts;

import android.content.Context;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

public abstract class AbstractAccountAuthenticator {
    public static final String KEY_CUSTOM_TOKEN_EXPIRY = "android.accounts.expiry";

    private static final String DESCRIPTOR = "android.accounts.IAccountAuthenticator", ACCOUNT_MANAGER = "android.permission.ACCOUNT_MANAGER";
    /* The transactions, in the order of IAccountAuthenticator's methods. */
    private static final int ADD_ACCOUNT = 1, CONFIRM_CREDENTIALS = 2, GET_AUTH_TOKEN = 3, GET_AUTH_TOKEN_LABEL = 4, UPDATE_CREDENTIALS = 5, EDIT_PROPERTIES = 6,
        HAS_FEATURES = 7, REMOVAL_ALLOWED = 8, CREDENTIALS_FOR_CLONING = 9, ADD_FROM_CREDENTIALS = 10, START_ADD_SESSION = 11, START_UPDATE_SESSION = 12,
        FINISH_SESSION = 13, UPDATE_SUGGESTED = 14;

    private final Context mContext;
    private final Transport mTransport = new Transport();

    public AbstractAccountAuthenticator(Context context) { mContext = context; }

    /** The binder an authenticator's service hands out: in this process, the way to the authenticator itself. */
    public final class Transport extends Binder {
        public AbstractAccountAuthenticator authenticator() { return AbstractAccountAuthenticator.this; }
        /* A request of another process's (Remote.ask), on a thread of its own from here. */
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code < ADD_ACCOUNT || code > UPDATE_SUGGESTED) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            // (Android's service alone calls an authenticator, and an authenticator asks it for this permission.)
            int uid = Binder.getCallingUid();
            if (uid != android.os.Process.myUid() && mContext.checkCallingPermission(ACCOUNT_MANAGER) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                throw new SecurityException("caller uid " + uid + " lacks " + ACCOUNT_MANAGER);
            final AccountAuthenticatorResponse response = new AccountAuthenticatorResponse(data);
            final Account account = data.readParcelable(null);
            final String type = data.readString(), token = data.readString();
            final String[] features = data.createStringArray();
            final Bundle options = megler.Peers.callerOf(data.readBundle(mContext.getClassLoader()));
            AccountManager.CALLS.execute(() -> answer(response, String.valueOf(type != null ? type : account), () -> request(code, response, account, type, token, features, options)));
            return true;
        }
    }

    private Bundle request(int code, AccountAuthenticatorResponse r, Account account, String type, String token, String[] features, Bundle options) throws NetworkErrorException {
        switch (code) {
        case ADD_ACCOUNT: return addAccount(r, type, token, features, options);
        case CONFIRM_CREDENTIALS: return confirmCredentials(r, account, options);
        case GET_AUTH_TOKEN: return getAuthToken(r, account, token, options);
        case GET_AUTH_TOKEN_LABEL: return authTokenLabel(r, token);
        case UPDATE_CREDENTIALS: return updateCredentials(r, account, token, options);
        case EDIT_PROPERTIES: return editProperties(r, type);
        case HAS_FEATURES: return hasFeatures(r, account, features);
        case REMOVAL_ALLOWED: return getAccountRemovalAllowed(r, account);
        case CREDENTIALS_FOR_CLONING: return getAccountCredentialsForCloning(r, account);
        case ADD_FROM_CREDENTIALS: return addAccountFromCredentials(r, account, options);
        case START_ADD_SESSION: return startAddAccountSession(r, type, token, features, options);
        case START_UPDATE_SESSION: return startUpdateCredentialsSession(r, account, token, options);
        case FINISH_SESSION: return finishSession(r, type, options);
        default: return isCredentialsUpdateSuggested(r, account, token);
        }
    }

    /** A request run, and its answer -- none where the authenticator answers later -- or what it threw given to its response, as Android's Transport gives them. */
    static void answer(AccountAuthenticatorResponse response, String whose, java.util.concurrent.Callable<Bundle> request) {
        try {
            Bundle now = request.call();
            if (now != null) response.onResult(now);
        } catch (NetworkErrorException e) {
            response.onError(AccountManager.ERROR_CODE_NETWORK_ERROR, e.getMessage());
        } catch (UnsupportedOperationException e) {
            response.onError(AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION, "not supported: " + e.getMessage());
        } catch (IllegalArgumentException e) {
            response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "not supported: " + e.getMessage());
        } catch (Throwable t) {
            android.util.Log.w("AccountManager", whose + "'s authenticator failed", t);
            response.onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, t.toString());
        }
    }

    /** getAuthTokenLabel as every other request is: its answer a bundle, now or to the response. */
    Bundle authTokenLabel(AccountAuthenticatorResponse response, String authTokenType) {
        Bundle b = new Bundle();
        b.putString(AccountManager.KEY_AUTH_TOKEN_LABEL, getAuthTokenLabel(authTokenType));
        return b;
    }

    public final IBinder getIBinder() { return mTransport; }

    /** The authenticator behind a binder an authenticator's service returned -- of this process, or another's --, or null when it is not one. */
    public static AbstractAccountAuthenticator of(IBinder binder) {
        if (binder instanceof Transport) return ((Transport) binder).authenticator();
        return binder == null || binder instanceof Binder ? null : new Remote(binder);
    }

    /** An authenticator in another process: each request goes there, and its answer comes to the response. */
    private static final class Remote extends AbstractAccountAuthenticator {
        private final IBinder there;
        Remote(IBinder there) { super(null); this.there = there; }
        private Bundle ask(int code, AccountAuthenticatorResponse response, Account account, String type, String token, String[] features, Bundle options) {
            Parcel d = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESCRIPTOR);
                response.writeToParcel(d, 0);
                d.writeParcelable(account, 0);
                d.writeString(type);
                d.writeString(token);
                d.writeStringArray(features);
                d.writeBundle(options);
                there.transact(code, d, null, IBinder.FLAG_ONEWAY);
            } catch (RemoteException e) {
                throw new IllegalStateException("the authenticator's process has ended", e);
            } finally {
                d.recycle();
            }
            return null;
        }
        @Override public Bundle editProperties(AccountAuthenticatorResponse r, String type) { return ask(EDIT_PROPERTIES, r, null, type, null, null, null); }
        @Override public Bundle addAccount(AccountAuthenticatorResponse r, String type, String token, String[] features, Bundle options) {
            return ask(ADD_ACCOUNT, r, null, type, token, features, options);
        }
        @Override public Bundle confirmCredentials(AccountAuthenticatorResponse r, Account account, Bundle options) { return ask(CONFIRM_CREDENTIALS, r, account, null, null, null, options); }
        @Override public Bundle getAuthToken(AccountAuthenticatorResponse r, Account account, String token, Bundle options) { return ask(GET_AUTH_TOKEN, r, account, null, token, null, options); }
        @Override public String getAuthTokenLabel(String token) { return null; }     // (asked for with its response, authTokenLabel)
        @Override Bundle authTokenLabel(AccountAuthenticatorResponse r, String token) { return ask(GET_AUTH_TOKEN_LABEL, r, null, null, token, null, null); }
        @Override public Bundle updateCredentials(AccountAuthenticatorResponse r, Account account, String token, Bundle options) {
            return ask(UPDATE_CREDENTIALS, r, account, null, token, null, options);
        }
        @Override public Bundle hasFeatures(AccountAuthenticatorResponse r, Account account, String[] features) { return ask(HAS_FEATURES, r, account, null, null, features, null); }
        @Override public Bundle getAccountRemovalAllowed(AccountAuthenticatorResponse r, Account account) { return ask(REMOVAL_ALLOWED, r, account, null, null, null, null); }
        @Override public Bundle getAccountCredentialsForCloning(AccountAuthenticatorResponse r, Account account) { return ask(CREDENTIALS_FOR_CLONING, r, account, null, null, null, null); }
        @Override public Bundle addAccountFromCredentials(AccountAuthenticatorResponse r, Account account, Bundle credentials) {
            return ask(ADD_FROM_CREDENTIALS, r, account, null, null, null, credentials);
        }
        @Override public Bundle startAddAccountSession(AccountAuthenticatorResponse r, String type, String token, String[] features, Bundle options) {
            return ask(START_ADD_SESSION, r, null, type, token, features, options);
        }
        @Override public Bundle startUpdateCredentialsSession(AccountAuthenticatorResponse r, Account account, String token, Bundle options) {
            return ask(START_UPDATE_SESSION, r, account, null, token, null, options);
        }
        @Override public Bundle finishSession(AccountAuthenticatorResponse r, String type, Bundle session) { return ask(FINISH_SESSION, r, null, type, null, null, session); }
        @Override public Bundle isCredentialsUpdateSuggested(AccountAuthenticatorResponse r, Account account, String status) {
            return ask(UPDATE_SUGGESTED, r, account, null, status, null, null);
        }
    }

    public abstract Bundle editProperties(AccountAuthenticatorResponse response, String accountType);
    public abstract Bundle addAccount(AccountAuthenticatorResponse response, String accountType, String authTokenType, String[] requiredFeatures,
            Bundle options) throws NetworkErrorException;
    public abstract Bundle confirmCredentials(AccountAuthenticatorResponse response, Account account, Bundle options) throws NetworkErrorException;
    public abstract Bundle getAuthToken(AccountAuthenticatorResponse response, Account account, String authTokenType, Bundle options)
            throws NetworkErrorException;
    public abstract String getAuthTokenLabel(String authTokenType);
    public abstract Bundle updateCredentials(AccountAuthenticatorResponse response, Account account, String authTokenType, Bundle options)
            throws NetworkErrorException;
    public abstract Bundle hasFeatures(AccountAuthenticatorResponse response, Account account, String[] features) throws NetworkErrorException;

    public Bundle getAccountRemovalAllowed(AccountAuthenticatorResponse response, Account account) throws NetworkErrorException {
        final Bundle result = new Bundle();
        result.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, true);
        return result;
    }
    public Bundle getAccountCredentialsForCloning(final AccountAuthenticatorResponse response, final Account account) throws NetworkErrorException {
        final Bundle result = new Bundle();
        result.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false);
        return result;
    }
    public Bundle addAccountFromCredentials(final AccountAuthenticatorResponse response, Account account, Bundle accountCredentials)
            throws NetworkErrorException {
        final Bundle result = new Bundle();
        result.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false);
        return result;
    }
    public Bundle startAddAccountSession(AccountAuthenticatorResponse response, String accountType, String authTokenType, String[] requiredFeatures,
            Bundle options) throws NetworkErrorException {
        Bundle result = new Bundle();
        result.putInt(AccountManager.KEY_ERROR_CODE, AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION);
        return result;
    }
    public Bundle startUpdateCredentialsSession(AccountAuthenticatorResponse response, Account account, String authTokenType, Bundle options)
            throws NetworkErrorException {
        Bundle result = new Bundle();
        result.putInt(AccountManager.KEY_ERROR_CODE, AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION);
        return result;
    }
    public Bundle finishSession(AccountAuthenticatorResponse response, String accountType, Bundle sessionBundle) throws NetworkErrorException {
        Bundle result = new Bundle();
        result.putInt(AccountManager.KEY_ERROR_CODE, AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION);
        return result;
    }
    public Bundle isCredentialsUpdateSuggested(final AccountAuthenticatorResponse response, Account account, String statusToken)
            throws NetworkErrorException {
        Bundle result = new Bundle();
        result.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false);
        return result;
    }
}

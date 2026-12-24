package megler.test.gmsstand;

import android.accounts.AbstractAccountAuthenticator;
import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.accounts.NetworkErrorException;
import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import java.util.Arrays;

/** The stand-in's authenticator of an account type of its own, as Google Play services have Google's: its answers say who asked. */
public class Authenticator extends Service {
    /** How many requests this process has had of it. */
    static final java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
    private final class Mine extends AbstractAccountAuthenticator {
        Mine() { super(Authenticator.this); }
        private Bundle of(String key, String value) { Bundle b = new Bundle(); b.putString(key, value); return b; }
        @Override public Bundle editProperties(AccountAuthenticatorResponse r, String type) { throw new UnsupportedOperationException(); }
        /* The screen it is done on, for the client to start. */
        @Override public Bundle addAccount(AccountAuthenticatorResponse r, String type, String token, String[] features, Bundle options) {
            asked.incrementAndGet();
            Bundle b = new Bundle();
            b.putParcelable(AccountManager.KEY_INTENT, SignIn.intent(Authenticator.this).putExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE, r));
            return b;
        }
        @Override public Bundle confirmCredentials(AccountAuthenticatorResponse r, Account a, Bundle options) throws NetworkErrorException { asked.incrementAndGet(); throw new NetworkErrorException("no network"); }
        /* A token that names the asker's packages, by the uid the account manager gives; answered later, as Google's is. */
        @Override public Bundle getAuthToken(AccountAuthenticatorResponse r, Account a, String token, Bundle options) {
            asked.incrementAndGet();
            int uid = options.getInt(AccountManager.KEY_CALLER_UID), pid = options.getInt(AccountManager.KEY_CALLER_PID);
            String[] packages = getPackageManager().getPackagesForUid(uid);
            String pkg = options.getString("androidPackageName");
            Log.i(Api.TAG, "a token for " + pkg + ", uid " + uid + " of " + Arrays.toString(packages) + ", pid " + pid);
            boolean known = packages != null && Arrays.asList(packages).contains(pkg) && (uid == android.os.Process.myUid()) == (pid == android.os.Process.myPid());
            new Thread(() -> {
                r.onRequestContinued();
                Bundle b = of(AccountManager.KEY_AUTHTOKEN, token + (known ? " for " + pkg : " for a stranger") + " as " + a.name + ", of " + AccountManager.get(Authenticator.this).getPassword(a));
                b.putString(AccountManager.KEY_ACCOUNT_NAME, a.name);
                b.putString(AccountManager.KEY_ACCOUNT_TYPE, a.type);
                b.putInt("uid", uid);
                r.onResult(b);
            }, "gmsstand-token").start();
            return null;
        }
        @Override public String getAuthTokenLabel(String token) { return "the label of " + token; }
        @Override public Bundle updateCredentials(AccountAuthenticatorResponse r, Account a, String token, Bundle options) { asked.incrementAndGet(); throw new UnsupportedOperationException("no other password"); }
        @Override public Bundle hasFeatures(AccountAuthenticatorResponse r, Account a, String[] features) {
            asked.incrementAndGet();
            Bundle b = new Bundle();
            b.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, Arrays.equals(new String[] { "one" }, features));
            return b;
        }
    }
    private Mine mine;
    @Override public void onCreate() { super.onCreate(); mine = new Mine(); }
    @Override public IBinder onBind(Intent i) { Log.i(Api.TAG, "the authenticator bound in " + getPackageName() + "'s own process"); return mine.getIBinder(); }
}

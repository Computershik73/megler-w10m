package megler.test.gmsstand;

import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import megler.test.same.Ticket;

/**
 * A screen of the stand-in's that its own process makes the intent of, with objects of its classes in it: started by the
 * client, it reads them. With a response among them it is the sign-in: it adds the account and answers the request.
 */
public class SignIn extends Activity {
    static final String TYPE = "megler.test.account";

    static Intent intent(Context c) {
        return new Intent().setClassName(c.getPackageName(), "megler.test.gmsstand.SignIn")
            .putExtra("ticket", Ticket.whole()).putExtra("tickets", new Ticket[] { Ticket.whole() }).putExtra("stub", new Ticket.Stub("kept"));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent i = getIntent();
        Ticket t = i.getParcelableExtra("ticket");
        android.os.Parcelable[] all = i.getParcelableArrayExtra("tickets");
        Object stub = i.getSerializableExtra("stub");
        String why = t == null ? "no ticket" : t.wrong();
        if (why == null && (all == null || all.length != 1 || !(all[0] instanceof Ticket) || ((Ticket) all[0]).wrong() != null)) why = "the tickets " + java.util.Arrays.toString(all);
        if (why == null && !(stub instanceof Ticket.Stub && "kept".equals(((Ticket.Stub) stub).word))) why = "the stub " + stub;
        Log.i("GmsScreen", "a sign-in: " + (why == null ? "its ticket is whole" : why));
        AccountAuthenticatorResponse response = i.getParcelableExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE);
        if (response == null) setResult(RESULT_OK, new Intent().putExtra("said", why == null ? "ok" : why));
        else if (why != null) response.onError(AccountManager.ERROR_CODE_INVALID_RESPONSE, why);
        else {
            AccountManager.get(this).addAccountExplicitly(new Account("someone", TYPE), "a password", null);
            Bundle b = new Bundle();
            b.putString(AccountManager.KEY_ACCOUNT_NAME, "someone");
            b.putString(AccountManager.KEY_ACCOUNT_TYPE, TYPE);
            response.onResult(b);
        }
        finish();
    }
}

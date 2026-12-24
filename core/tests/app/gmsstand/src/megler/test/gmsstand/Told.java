package megler.test.gmsstand;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.util.Collections;
import java.util.List;

/** Told that the phone's accounts changed: the accounts of the stand-in's type there were then, one word for each time. */
public class Told extends BroadcastReceiver {
    static final List<String> told = Collections.synchronizedList(new java.util.ArrayList<>());
    @Override public void onReceive(Context context, Intent intent) {
        StringBuilder b = new StringBuilder();
        for (Account a : AccountManager.get(context).getAccountsByType(SignIn.TYPE)) b.append(b.length() == 0 ? "" : "+").append(a.name);
        told.add(b.length() == 0 ? "none" : b.toString());
        Log.i(Api.TAG, "the accounts changed: " + told);
    }
}

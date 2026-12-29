// Megler: new in the overlay. Android's account chooser (AccountManager.newChooseAccountIntent, which the system answers with
// its ChooseTypeAndAccountActivity) over the app that asks for it: a dialog of the accounts there are of the types it may
// have, the one it named checked, "Add account" below them, OK and Cancel. OK gives the caller RESULT_OK with the account's
// name and type (AccountManager.KEY_ACCOUNT_NAME, KEY_ACCOUNT_TYPE), Cancel or Back RESULT_CANCELED. Where there is no
// account of those, the sign-in of the one type is begun at once, as Android does, or the types are what is chosen from.
//
// Why. It opened nothing and came back cancelled at once: an app that has its user choose the account this way, and not by
// Google Play services' own picker, could not go on.
//
// And AccountManager.getAuthTokenByFeatures' question which account, where there are several (choose).
// Not here: what Android keeps of the choice for the app (account visibility: every app here sees every account).
package megler;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class AccountPicker {
    private AccountPicker() {}

    /** The one shown now, if any (the tests' "account-picker"). */
    static AlertDialog sShown;

    public interface Chosen {
        /** The account the user chose, or null: none. On the main thread. */
        void account(Account a);
    }

    /** Context.startActivity's way for the chooser's intent: shown, true; false for any other intent. */
    static boolean start(Context from, Intent i, int request) {
        if (i.getComponent() == null || !"android.accounts.ChooseTypeAndAccountActivity".equals(i.getComponent().getClassName())) return false;
        final Intent asked = new Intent(i);
        onMain(() -> {
            final Activity over = from instanceof Activity && !((Activity) from).isFinishing() ? (Activity) from : AppRunner.top();
            if (over == null) { say("no screen to show it on, nothing opened"); return; }
            final Chosen answer = a -> {
                say(a == null ? "closed, no account chosen" : "an account of " + a.type + " given to the app");
                if (request < 0) return;
                final Intent result = a == null ? null : new Intent().putExtra(AccountManager.KEY_ACCOUNT_NAME, a.name).putExtra(AccountManager.KEY_ACCOUNT_TYPE, a.type);
                over.meglerActivityResult(request, a == null ? Activity.RESULT_CANCELED : Activity.RESULT_OK, result);
            };
            final String[] types = asked.getStringArrayExtra("allowableAccountTypes");
            final List<Account> among = asked.getParcelableArrayListExtra("allowableAccounts");
            final ArrayList<Account> there = new ArrayList<>();
            for (Account a : AccountManager.get(over).getAccounts())
                if ((types == null || Arrays.asList(types).contains(a.type)) && (among == null || among.contains(a))) there.add(a);
            final Runnable add = () -> add(over, types, asked, answer);
            if (there.isEmpty()) add.run();
            else show(over, asked.getStringExtra("descriptionTextOverride"), there, asked.getParcelableExtra("selectedAccount"), add, answer);
        });
        return true;
    }

    /** One of these for the app, by its user's choice. */
    public static void choose(Activity over, Account[] among, Chosen answer) {
        onMain(() -> show(over, null, new ArrayList<>(Arrays.asList(among)), null, null, answer));
    }

    /** The accounts, and "Add account" where there is a way to (`add`). */
    private static void show(Activity over, String title, List<Account> there, Account checked, Runnable add, Chosen answer) {
        final String[] names = new String[there.size() + (add == null ? 0 : 1)];
        for (int k = 0; k < there.size(); k++) names[k] = there.get(k).name;
        if (add != null) names[there.size()] = Words.of("Add account");
        say(there.size() + " account(s) to choose from" + (checked == null ? "" : ", the app's own checked"));
        ask(over, title != null ? title : Words.of("Choose an account"), names, checked == null ? -1 : there.indexOf(checked), k -> {
            if (k < 0) answer.account(null);
            else if (k < there.size()) answer.account(there.get(k));
            else add.run();
        });
    }

    /** An account made by its type's own sign-in: the one type's at once, else the type's that is chosen. */
    private static void add(Activity over, String[] types, Intent asked, Chosen answer) {
        final ArrayList<Accounts.Authenticator> can = new ArrayList<>();
        for (Accounts.Authenticator a : Accounts.authenticators()) if (types == null || Arrays.asList(types).contains(a.description.type)) can.add(a);
        if (can.isEmpty()) {
            say("nothing here makes an account of " + (types == null ? "any type" : Arrays.toString(types)));
            answer.account(null);
        } else if (can.size() == 1) {
            signIn(over, can.get(0).description.type, asked, answer);
        } else {
            final String[] names = new String[can.size()];
            for (int k = 0; k < names.length; k++) names[k] = Accounts.label(can.get(k));
            ask(over, Words.of("Add account"), names, -1, k -> {
                if (k < 0) answer.account(null);
                else signIn(over, can.get(k).description.type, asked, answer);
            });
        }
    }

    private static void signIn(Activity over, String type, Intent asked, Chosen answer) {
        say("the sign-in of " + type);
        AccountManager.get(over).addAccount(type, asked.getStringExtra("authTokenType"), asked.getStringArrayExtra("addAccountRequiredFeatures"),
            asked.getBundleExtra("addAccountOptions"), over, f -> {
                Account made = null;
                try {
                    final Bundle b = f.getResult();
                    final String name = b.getString(AccountManager.KEY_ACCOUNT_NAME), its = b.getString(AccountManager.KEY_ACCOUNT_TYPE);
                    if (name != null && its != null) made = new Account(name, its);
                } catch (Exception e) {
                    say("the sign-in of " + type + " gave none: " + e);
                }
                answer.account(made);
            }, new Handler(Looper.getMainLooper()));
    }

    private interface Which { void is(int k); }

    /** A dialog of one choice among these: which, once OK is pressed; -1 for Cancel and Back. */
    private static void ask(Activity over, String title, String[] names, int checked, Which answer) {
        final boolean night = (over.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        final int[] picked = { checked };
        final boolean[] done = { false };
        final Which once = k -> {
            if (done[0]) return;
            done[0] = true;
            answer.is(k);
        };
        final AlertDialog dialog = new AlertDialog.Builder(over, night ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(title)
            .setSingleChoiceItems(names, checked, (d, which) -> {
                picked[0] = which;
                ((AlertDialog) d).getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(true);
            })
            .setPositiveButton(android.R.string.ok, (d, which) -> once.is(picked[0]))
            .setNegativeButton(android.R.string.cancel, (d, which) -> once.is(-1))
            .setOnCancelListener(d -> once.is(-1))
            .create();
        dialog.setOnDismissListener(d -> { if (sShown == dialog) sShown = null; });
        sShown = dialog;
        dialog.show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(checked >= 0);
    }

    private static void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else new Handler(Looper.getMainLooper()).post(r);
    }
    private static void say(String what) { android.util.Log.i("Megler", "account chooser: " + what); }
}

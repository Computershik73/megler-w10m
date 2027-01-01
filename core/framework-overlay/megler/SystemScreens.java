// Megler: the screens of Android's Settings that an app opens by an intent, which Megler, having no Settings app, shows
// itself, on top of the app that asks (megler.AppRunner.startActivity):
//  - the accounts (android.settings.SYNC_SETTINGS, ACCOUNT_SYNC_SETTINGS, ADD_ACCOUNT_SETTINGS): the accounts of the types
//    asked for (Settings.EXTRA_ACCOUNT_TYPES, else all), each with Remove account -- AccountManager.removeAccount, where the
//    account's authenticator says whether it may go -- and Add account for each type. microG has no removal of its own:
//    tapping an account in its settings opens Android's accounts screen, which had opened nothing here.
//  - the app's info (android.settings.APPLICATION_DETAILS_SETTINGS for the app's own package): its name, version and
//    package, Clear storage -- the core clears its data when it next starts (megler_ask_clear_data), and the app ends now,
//    as Android stops an app whose data it clears --, Clear cache -- the core clears what is in its cache folders when it
//    next starts (megler_ask_clear_cache), the app going on meanwhile -- Force stop, and Open by default.
//  - the app's links (android.settings.APP_OPEN_BY_DEFAULT_SETTINGS for its own package, Android's "Open by default"): which
//    web links it opens (megler.Defaults, links.<package>): those verified for it, every one its filters name, or none; its
//    sites, each verified or not as last found (megler.AssetLinks); and Clear defaults, its "Always" answers gone. An app
//    whose links are not verified sends the user there to allow them.
//  - whether the app may display over other apps, and modify system settings (android.settings.action.MANAGE_OVERLAY_PERMISSION
//    and MANAGE_WRITE_SETTINGS, for its own package or for none): Android's page of each, a switch (megler.SpecialAccess), with
//    what it comes to on Windows. The result is RESULT_CANCELED whatever is chosen, as Android's Settings has it: the app asks
//    Settings.canDrawOverlays, or System.canWrite, again.
//  - the default apps (android.settings.MANAGE_DEFAULT_APPS_SETTINGS): the browser web links open in -- Windows' own, or a
//    browser app -- and every "Always" answer of "Open with", each to be forgotten (megler.Resolver, megler.Defaults).
//  - Android's own Settings' search (com.android.settings.action.SETTINGS_SEARCH, Settings Intelligence's on Android 9), for
//    Settings itself: megler.SettingsSearch, over Settings' own index.
//  - a browser's request to be the default (android.app.role.action.REQUEST_ROLE for the browser's role, RoleManager's
//    createRequestRoleIntent; Android 10's permission controller asks it): "Set as default" makes the app the browser web
//    links open in (megler.Defaults), RESULT_OK; Cancel or Back, RESULT_CANCELED. Any other role's request is answered
//    RESULT_CANCELED at once (megler.AppRunner: a screen of the system's that Megler has not got).
//  - the certificate installer (android.credentials.INSTALL, KeyChain.createInstallIntent's; Android's Settings' Install from
//    storage): the certificates of KeyChain.EXTRA_CERTIFICATE, or of the intent's data, or of a file the user picks where it
//    has neither; each certificate authority's shown -- subject, issuer, until when, SHA-256 -- with what trusting it means,
//    and Install puts them among the user's authorities (megler.UserCerts), RESULT_OK; Cancel or Back, RESULT_CANCELED. A
//    certificate that is not an authority's, and a key with its certificate (KeyChain.EXTRA_PKCS12: Megler keeps no user
//    credentials), are said not to be installed (issue #103).
//  - the files received over Bluetooth (com.android.bluetooth.action.TransferHistory, the screen of Android's Bluetooth app
//    that Android's Settings opens at Files received via Bluetooth): none, as Windows receives them and tells no app of it.
//  - a browser's Custom Tab, where the phone's browser brings nobody back to an app (megler.BrowserTab): not an intent of the
//    Settings app's either, and opened by megler.Resolver and AppRunner.tab.
//  - the sign-in another app asked Google Play services' own app for (AddAccount; android.accounts.AccountManager): not an
//    intent's, but asked for by its class as megler.AppRunner.startRequested asks for an app's activities.
// They are made from their classes, not by the app's component factory: on Android they are the Settings app's.
package megler;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;

public final class SystemScreens {
    private SystemScreens() {}

    static final String ACCOUNTS = Accounts.class.getName(), APP_INFO = AppInfo.class.getName(), OPEN_BY_DEFAULT = OpenByDefault.class.getName(),
                        DEFAULT_APPS = DefaultApps.class.getName(), SETTINGS_SEARCH = SettingsSearch.class.getName(),
                        REQUEST_ROLE = RequestRole.class.getName(), INSTALL_CERTIFICATE = InstallCertificate.class.getName(),
                        BLUETOOTH_FILES = BluetoothFiles.class.getName(), APP_ACCESS = AppAccess.class.getName();
    public static final String ADD_ACCOUNT = AddAccount.class.getName();

    /** The screen of these that `i` asks for, by class, or null. */
    static String screenFor(Intent i) {
        String action = i.getAction();
        if (action == null) return null;
        switch (action) {
            case "android.settings.SYNC_SETTINGS":
            case "android.settings.ACCOUNT_SYNC_SETTINGS":
            case "android.settings.ADD_ACCOUNT_SETTINGS":
                return ACCOUNTS;
            case "android.settings.APPLICATION_DETAILS_SETTINGS":
                return own(i) ? APP_INFO : null;
            case "android.settings.APP_OPEN_BY_DEFAULT_SETTINGS":
                return own(i) ? OPEN_BY_DEFAULT : null;
            case android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION:
            case android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS:
                return own(i) || unnamed(i) ? APP_ACCESS : null;
            case "android.settings.MANAGE_DEFAULT_APPS_SETTINGS":
                return DEFAULT_APPS;
            case SettingsSearch.ACTION:
                return SettingsSearch.asks(i) ? SETTINGS_SEARCH : null;
            case android.app.role.RoleManager.ACTION_REQUEST_ROLE:
                return RequestRole.asks(i) ? REQUEST_ROLE : null;
            case InstallCertificate.ACTION:
                return INSTALL_CERTIFICATE;
            case BluetoothFiles.ACTION:
                return BLUETOOTH_FILES;
            default:
                return DocumentPicker.shown(i) != null ? DocumentPicker.class.getName() : null;
        }
    }

    /* An intent for the app's own package (package:<it>). */
    private static boolean own(Intent i) {
        android.net.Uri u = i.getData();
        return u != null && "package".equals(u.getScheme()) && Native.packageName().equals(u.getSchemeSpecificPart());
    }

    /* And one for no package: "package:" with nothing after it, or no data at all, for which Android shows the list of the apps. */
    private static boolean unnamed(Intent i) {
        android.net.Uri u = i.getData();
        return u == null || "package".equals(u.getScheme()) && (u.getSchemeSpecificPart() == null || u.getSchemeSpecificPart().isEmpty());
    }

    static boolean isScreen(String cls) {
        if (DocumentPicker.class.getName().equals(cls) || BrowserTab.NAME.equals(cls)) return true;
        return ACCOUNTS.equals(cls) || APP_INFO.equals(cls) || OPEN_BY_DEFAULT.equals(cls) || DEFAULT_APPS.equals(cls) || SETTINGS_SEARCH.equals(cls)
            || REQUEST_ROLE.equals(cls) || INSTALL_CERTIFICATE.equals(cls) || BLUETOOTH_FILES.equals(cls) || ADD_ACCOUNT.equals(cls) || APP_ACCESS.equals(cls);
    }

    /** What the manifest would say of such an activity: the platform's theme (Settings' own for what only Settings opens), no more. */
    static Manifest.Component component(String cls) {
        Manifest.Component c = new Manifest.Component();
        c.name = cls;
        c.kind = "activity";
        c.theme = SETTINGS_SEARCH.equals(cls) || BLUETOOTH_FILES.equals(cls) ? android.R.style.Theme_DeviceDefault_Settings : android.R.style.Theme_DeviceDefault;
        if (BrowserTab.NAME.equals(cls)) {
            c.theme = Look.night() ? android.R.style.Theme_DeviceDefault_NoActionBar : android.R.style.Theme_DeviceDefault_Light_NoActionBar;
            c.configChanges = BrowserTab.TAKES;
        }
        return c;
    }

    /**
     * An account of `account_types`' first type added, in the process of the app that has the authenticator: another app's
     * AccountManager.addAccount asked for it here, where the sign-in has the process's addresses for itself
     * (android.accounts.AccountManager, elsewhere). Its result is whether one was added, and the app that asked is in front
     * again as it finishes (megler.AppResults); that one finds the account among those all apps share.
     */
    public static final class AddAccount extends Activity {
        @Override protected void onCreate(Bundle saved) {
            super.onCreate(saved);
            LinearLayout column = page(this, Words.of("Add account"));
            String[] types = getIntent().getStringArrayExtra("account_types");
            final String type = types != null && types.length > 0 ? types[0] : "com.google";
            add(this, column, text(this, "com.google".equals(type) ? Words.of("Signing in to Google…") : Words.of("Adding an account…"), 17, false, 1f), 0);
            // (Made again, for a turned screen: the request goes on by itself.)
            if (saved != null) return;
            final AddAccount self = this;
            AccountManager.get(this).addAccount(type, null, null, null, this, f -> {
                String name = null;
                try { name = f.getResult().getString(AccountManager.KEY_ACCOUNT_NAME); }
                catch (Exception e) { android.util.Log.i("Megler", "the account was not added: " + e); }
                final Activity now = AppRunner.currentActivity(self);
                if (now instanceof AddAccount) {
                    final AddAccount a = (AddAccount) now;
                    a.setResult(name != null ? RESULT_OK : RESULT_CANCELED);
                    a.mDone = true;
                    if (a.mInFront) a.finish();
                }
            }, null);
        }
        /* The account is there before the authenticator's last screens are (Google's services, a backup's): this one, under them,
           goes once they have gone, and the app that asked comes back then, not over them. */
        private boolean mDone, mInFront;
        @Override protected void onResume() {
            super.onResume();
            mInFront = true;
            if (mDone) finish();
        }
        @Override protected void onPause() {
            mInFront = false;
            super.onPause();
        }
    }

    // ---- what both screens are made of

    private static int dp(Activity a, float n) { return Math.round(n * a.getResources().getDisplayMetrics().density); }

    private static TextView text(Activity a, CharSequence s, float sp, boolean bold, float alpha) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setAlpha(alpha);
        return t;
    }

    private static LinearLayout page(Activity a, String title) {
        a.setTitle(title);
        ScrollView scroll = new ScrollView(a);
        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(a, 16);
        column.setPadding(pad, pad, pad, pad);
        scroll.addView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        a.setContentView(scroll);
        return column;
    }

    private static void add(Activity a, LinearLayout column, View v, float top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(a, top);
        column.addView(v, lp);
    }

    private static Button button(Activity a, String label, View.OnClickListener click) {
        Button b = new Button(a);
        b.setText(label);
        b.setOnClickListener(click);
        return b;
    }

    /* The app a page is about: its icon, name, package and version. */
    private static void addApp(Activity a, LinearLayout column) {
        PackageManager pm = a.getPackageManager();
        String pkg = a.getPackageName(), version = "";
        try {
            PackageInfo p = pm.getPackageInfo(pkg, 0);
            version = p.versionName != null ? p.versionName : String.valueOf(p.versionCode);
        } catch (Exception e) {
            // no version to say
        }
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(a);
        try { icon.setImageDrawable(a.getApplicationInfo().loadIcon(pm)); } catch (Exception e) { /* no icon */ }
        head.addView(icon, new LinearLayout.LayoutParams(dp(a, 56), dp(a, 56)));
        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(a, 16), 0, 0, 0);
        names.addView(text(a, a.getApplicationInfo().loadLabel(pm), 22, true, 1f));
        names.addView(text(a, pkg, 14, false, 0.7f));
        if (!version.isEmpty()) names.addView(text(a, Words.of("Version %s", version), 14, false, 0.7f));
        head.addView(names);
        add(a, column, head, 0);
    }

    // ---- the accounts

    public static final class Accounts extends Activity {
        private LinearLayout column;

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            column = page(this, Words.of("Accounts"));
        }

        @Override
        protected void onResume() {
            super.onResume();
            fill();
        }

        /** The types asked for (Settings.EXTRA_ACCOUNT_TYPES, or the one account's of ACCOUNT_SYNC_SETTINGS), or null for all. */
        private String[] types() {
            Intent i = getIntent();
            String[] t = i.getStringArrayExtra("account_types");
            if (t != null && t.length > 0) return t;
            Account one = i.getParcelableExtra("account");
            return one != null ? new String[] { one.type } : null;
        }

        private void fill() {
            column.removeAllViews();
            AccountManager am = AccountManager.get(this);
            String[] types = types();
            AuthenticatorDescription[] all = am.getAuthenticatorTypes();
            add(this, column, text(this, Words.of("Accounts"), 22, true, 1f), 0);
            ArrayList<Account> shown = new ArrayList<>();
            for (Account a : am.getAccounts()) if (types == null || Arrays.asList(types).contains(a.type)) shown.add(a);
            if (shown.isEmpty()) add(this, column, text(this, Words.of("No accounts."), 15, false, 0.7f), 16);
            for (Account a : shown) {
                add(this, column, text(this, a.name, 17, false, 1f), 20);
                add(this, column, text(this, labelOf(all, a.type), 14, false, 0.7f), 2);
                Button remove = button(this, Words.of("Remove account"), v -> confirmRemove(a));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(this, 8);
                column.addView(remove, lp);
            }
            int addable = 0;
            for (AuthenticatorDescription d : all) {
                if (types != null && !Arrays.asList(types).contains(d.type)) continue;
                addable++;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(this, 28);
                column.addView(button(this, Words.of("Add %s account", labelOf(all, d.type)), v -> am.addAccount(d.type, null, null, null, this, f -> fill(), null)), lp);
            }
            android.util.Log.i("Megler", "accounts screen: " + shown.size() + " account(s)" + (types == null ? "" : " of " + String.join(",", types)) + ", "
                    + addable + " type(s) to add");
        }

        private String labelOf(AuthenticatorDescription[] all, String type) {
            final megler.Accounts.Authenticator a = megler.Accounts.authenticator(type);
            return a != null ? megler.Accounts.label(a) : "com.google".equals(type) ? "Google" : type;
        }

        private void confirmRemove(Account a) {
            new AlertDialog.Builder(this)
                    .setTitle(Words.of("Remove account?"))
                    .setMessage(Words.of("Removing %s deletes it, and what apps keep with it, from every app here.", a.name))
                    .setPositiveButton(Words.of("Remove account"), (d, w) -> remove(a))
                    .setNegativeButton(Words.of("Cancel"), null)
                    .show();
        }

        private void remove(Account a) {
            AccountManager.get(this).removeAccount(a, this, f -> {
                String said;
                try {
                    said = f.getResult().getBoolean(AccountManager.KEY_BOOLEAN_RESULT) ? Words.of("Account removed.") : Words.of("This account cannot be removed.");
                } catch (Exception e) {
                    said = Words.of("The account could not be removed: %s", e.getMessage());
                }
                android.util.Log.i("Megler", "accounts screen: " + said);
                Toast.makeText(this, said, Toast.LENGTH_LONG).show();
                fill();
            }, null);
        }
    }

    // ---- the app's info

    public static final class AppInfo extends Activity {
        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            LinearLayout column = page(this, Words.of("App info"));
            addApp(this, column);

            add(this, column, button(this, Words.of("Force stop"), v -> new AlertDialog.Builder(this)
                    .setTitle(Words.of("Force stop?"))
                    .setMessage(Words.of("If you force stop an app, it may misbehave."))
                    .setPositiveButton("OK", (d, w) -> AppRunner.finishAll())
                    .setNegativeButton(Words.of("Cancel"), null)
                    .show()), 28);
            sizes = text(this, Words.of("Storage used: being counted…"), 14, false, 0.7f);
            add(this, column, sizes, 28);
            showSizes();
            add(this, column, button(this, Words.of("Clear storage"), v -> new AlertDialog.Builder(this)
                    .setTitle(Words.of("Clear app storage?"))
                    .setMessage(Words.of("All this app's data will be deleted permanently: its files, settings, accounts and databases. "
                            + "The app closes now, and its data goes before it next starts.")
                            // (Google's own Play services keep the Google accounts' sign-in in their data: megler.Accounts.)
                            + (GooglePackages.GMS.equals(getPackageName()) && !MicroG.isMicroG()
                                    ? " " + Words.of("Your Google accounts are signed in through this data: they are removed with it, and you sign in again afterwards.") : ""))
                    .setPositiveButton(Words.of("Delete"), (d, w) -> clear())
                    .setNegativeButton(Words.of("Cancel"), null)
                    .show()), 8);
            add(this, column, button(this, Words.of("Clear cache"), v -> clearCache()), 8);
            android.widget.Switch picker = new android.widget.Switch(this);
            picker.setText(Words.of("Android file picker"));
            picker.setChecked(DocumentPicker.enabled());
            picker.setOnCheckedChangeListener((v, checked) -> DocumentPicker.setEnabled(checked));
            add(this, column, picker, 16);
            add(this, column, button(this, Words.of("Open by default"), v -> startActivity(new Intent("android.settings.APP_OPEN_BY_DEFAULT_SETTINGS",
                    android.net.Uri.fromParts("package", getPackageName(), null)))), 8);
            for (String page : new String[] { android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS })
                if (AppAccess.of(page).asked()) add(this, column, button(this, Words.of(AppAccess.TITLES[AppAccess.settings(page) ? 1 : 0]), v -> startActivity(new Intent(page,
                        android.net.Uri.fromParts("package", getPackageName(), null)))), 8);
            add(this, column, text(this, Words.of("Clear storage deletes the app's private files and its Android/data folder; "
                    + "its Android/obb files stay, as on Android. Clear cache deletes what is in its cache folders; "
                    + "its files, settings and accounts stay."), 13, false, 0.7f), 16);
        }

        private TextView sizes;

        /* What the app takes, as Android's Storage & cache page says it (megler.StorageUse), counted off the main thread. */
        private void showSizes() {
            new Thread(() -> {
                android.app.usage.StorageStats s = StorageUse.stats(getPackageName());
                String said = Words.of("App %1$s  ·  data %2$s  ·  cache %3$s\nTotal %4$s", size(s.getAppBytes()), size(s.getDataBytes() - s.getCacheBytes()),
                        size(s.getCacheBytes()), size(s.getAppBytes() + s.getDataBytes()));
                android.util.Log.i("Megler", "app info: " + said.replace('\n', ' '));
                runOnUiThread(() -> sizes.setText(said));
            }, "megler-app-info").start();
        }
        private String size(long bytes) { return android.text.format.Formatter.formatFileSize(this, Math.max(0, bytes)); }

        /* Its cache goes at once, from under it, as Android's does; what could not go, when it next starts. */
        private void clearCache() {
            StorageUse.clear(getPackageName(), false, new Object() {
                @SuppressWarnings("unused") public void onRemoveCompleted(String pkg, boolean cleared) {
                    runOnUiThread(() -> {
                        if (cleared) Toast.makeText(AppInfo.this, Words.of("The app's cache was cleared."), Toast.LENGTH_LONG).show();
                        showSizes();
                    });
                }
            });
        }

        private void clear() {
            if (!Native.askClearData()) {
                Toast.makeText(this, Words.of("The app's data could not be cleared."), Toast.LENGTH_LONG).show();
                return;
            }
            android.util.Log.i("Megler", "app info: clear storage asked; the app ends now");
            AppRunner.finishAll();
        }
    }

    // ---- the app's links

    public static final class OpenByDefault extends Activity {
        private LinearLayout column;

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            column = page(this, Words.of("Open by default"));
            fill();
        }

        private void fill() {
            column.removeAllViews();
            String pkg = getPackageName(), mode = Defaults.get(Defaults.LINKS + pkg);
            add(this, column, text(this, Words.of("Open supported links"), 20, true, 1f), 0);
            android.widget.RadioGroup group = new android.widget.RadioGroup(this);
            String[][] choices = { { null, Words.of("Verified links"), Words.of("Links of the sites that say this app is theirs") },
                                   { "all", Words.of("All supported links"), Words.of("Every link of the sites this app names, verified or not") },
                                   { "off", Words.of("Don't open links"), Words.of("Its links open in the browser") } };
            for (String[] c : choices) {
                android.widget.RadioButton b = new android.widget.RadioButton(this);
                b.setText(c[1] + "\n" + c[2]);
                b.setChecked(c[0] == null ? mode == null : c[0].equals(mode));
                b.setOnClickListener(v -> {
                    Defaults.set(Defaults.LINKS + pkg, c[0]);
                    android.util.Log.i("Megler", "open by default: " + pkg + ": " + (c[0] == null ? "verified links" : c[0]));
                    fill();
                });
                group.addView(b);
            }
            add(this, column, group, 8);
            java.util.LinkedHashMap<String, Boolean> domains = Resolver.domains(Resolver.ownFilters());
            add(this, column, text(this, Words.of("Supported links"), 20, true, 1f), 24);
            if (domains.isEmpty()) add(this, column, text(this, Words.of("This app names no site's links."), 15, false, 0.7f), 8);
            for (java.util.Map.Entry<String, Boolean> d : domains.entrySet()) {
                Boolean verified = d.getValue() ? Resolver.verified(pkg, d.getKey()) : Boolean.FALSE;
                add(this, column, text(this, d.getKey(), 16, false, 1f), 12);
                add(this, column, text(this, !d.getValue() ? Words.of("Not verified: the app does not ask to be")
                                           : verified == null ? Words.of("Not checked yet: it is when one of its links is opened")
                                           : verified ? Words.of("Verified") : Words.of("Not verified: the site does not name this app"), 13, false, 0.7f), 2);
            }
            int always = 0;
            for (java.util.Map.Entry<String, String> e : Defaults.all().entrySet())
                if (e.getKey().startsWith(Defaults.ALWAYS) && e.getValue().startsWith(pkg + "/")) always++;
            add(this, column, text(this, Words.of("Defaults"), 20, true, 1f), 24);
            add(this, column, text(this, always == 0 ? Words.of("No defaults set.") : Words.of("Kinds of link or file it opens by default (\"Always\"): %d", always), 15, false, 0.7f), 8);
            Button clear = button(this, Words.of("Clear defaults"), v -> {
                int n = Defaults.remove(Defaults.ALWAYS, pkg);
                android.util.Log.i("Megler", "open by default: " + n + " \"Always\" answer(s) for " + pkg + " cleared");
                fill();
            });
            clear.setEnabled(always > 0);
            add(this, column, clear, 8);
        }
    }

    // ---- to display over other apps, to modify system settings

    public static final class AppAccess extends Activity {
        static final String[] TITLES = { "Display over other apps", "Modify system settings" };
        static boolean settings(String action) { return android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS.equals(action); }
        static SpecialAccess of(String action) { return settings(action) ? SpecialAccess.SETTINGS : SpecialAccess.OVERLAYS; }

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            final boolean settings = settings(getIntent().getAction());
            final SpecialAccess access = of(getIntent().getAction());
            getWindow().meglerHideOverlayWindows(true);
            LinearLayout column = page(this, Words.of(TITLES[settings ? 1 : 0]));
            addApp(this, column);
            android.widget.Switch allow = new android.widget.Switch(this);
            allow.setText(settings ? Words.of("Allow modifying system settings") : Words.of("Allow display over other apps"));
            allow.setTextSize(17);
            allow.setMinHeight(dp(this, 48));
            allow.setChecked(access.allowed());
            allow.setEnabled(access.asked());
            allow.setOnCheckedChangeListener((v, on) -> access.allow(on));
            add(this, column, allow, 24);
            add(this, column, text(this, !access.asked() ? Words.of("This app does not ask for this permission.")
                : settings ? Words.of("With this, the app may change what all apps in Megler share: the brightness, the rotation, when the screen turns off and the text size. Windows' own settings stay as they are.")
                : Words.of("With this, the app may show a button, a bubble or a menu of its own over whatever is open. Windows lets no app draw over another, so here you see it over this app's own pages, while the app is open."),
                14, false, 0.7f), 12);
        }
    }

    // ---- the default apps

    public static final class RequestRole extends Activity {
        /** The browser's role asked for by an app that is a browser (one of Resolver.browsers). */
        static boolean asks(Intent i) {
            if (!android.app.role.RoleManager.ROLE_BROWSER.equals(i.getStringExtra(Intent.EXTRA_ROLE_NAME))) return false;
            String pkg = Native.packageName();
            for (Resolver.Target t : Resolver.browsers()) if (pkg.equals(t.pkg)) return true;
            return false;
        }

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            final String pkg = getPackageName();
            if (pkg.equals(Resolver.defaultBrowserPackage())) {
                setResult(RESULT_OK);
                finish();
                return;
            }
            CharSequence label = pkg;
            try { label = getPackageManager().getApplicationLabel(getApplicationInfo()); } catch (RuntimeException e) {}
            final CharSequence name = label;
            getWindow().meglerHideOverlayWindows(true);
            LinearLayout column = page(this, Words.of("Default browser app"));
            add(this, column, text(this, Words.of("Set %s as your default browser app?", name), 20, true, 1f), 0);
            add(this, column, text(this, Words.of("Web links open in it. Megler's Settings and Android's Default apps change it again."), 15, false, 0.7f), 8);
            add(this, column, button(this, Words.of("Set as default"), v -> {
                boolean ok = Resolver.setDefaultBrowserPackage(pkg);
                android.util.Log.i("Megler", "default apps: " + pkg + (ok ? " is the browser now, as it asked" : " asked to be the browser and could not be"));
                setResult(ok ? RESULT_OK : RESULT_CANCELED);
                finish();
            }), 24);
            add(this, column, button(this, Words.of("Cancel"), v -> {
                setResult(RESULT_CANCELED);
                finish();
            }), 8);
        }
    }

    public static final class DefaultApps extends Activity {
        private LinearLayout column;

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            column = page(this, Words.of("Default apps"));
            fill();
        }

        private void fill() {
            column.removeAllViews();
            add(this, column, text(this, Words.of("Browser app"), 20, true, 1f), 0);
            String chosen = Defaults.get(Defaults.BROWSER);
            android.widget.RadioGroup group = new android.widget.RadioGroup(this);
            for (Resolver.Target t : Resolver.browsers()) {
                android.widget.RadioButton b = new android.widget.RadioButton(this);
                b.setText(t.windows() ? Words.of("Windows' browser") : String.valueOf(t.label()));
                b.setChecked(t.windows() ? chosen == null || chosen.isEmpty() || Defaults.WINDOWS.equals(chosen) : t.id().equals(chosen));
                b.setOnClickListener(v -> {
                    Defaults.set(Defaults.BROWSER, t.windows() ? null : t.id());
                    android.util.Log.i("Megler", "default apps: the browser is " + t);
                    fill();
                });
                group.addView(b);
            }
            add(this, column, group, 8);
            add(this, column, text(this, Words.of("Opened with \"Always\""), 20, true, 1f), 24);
            int n = 0;
            for (java.util.Map.Entry<String, String> e : Defaults.all().entrySet()) {
                if (!e.getKey().startsWith(Defaults.ALWAYS)) continue;
                n++;
                String key = e.getKey();
                add(this, column, text(this, Resolver.kindInWords(key.substring(Defaults.ALWAYS.length())), 16, false, 1f), 12);
                add(this, column, text(this, Resolver.labelOf(e.getValue()), 13, false, 0.7f), 2);
                add(this, column, button(this, Words.of("Forget"), v -> {
                    Defaults.set(key, null);
                    fill();
                }), 4);
            }
            if (n == 0) add(this, column, text(this, Words.of("None: \"Open with\" asks each time several apps can open something."), 15, false, 0.7f), 8);
        }
    }

    // ---- the certificate installer

    public static final class InstallCertificate extends Activity {
        static final String ACTION = "android.credentials.INSTALL";
        private static final int PICK = 1;

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            getWindow().meglerHideOverlayWindows(true);
            Intent i = getIntent();
            byte[] bytes = i.getByteArrayExtra(android.security.KeyChain.EXTRA_CERTIFICATE);
            if (bytes == null && i.getByteArrayExtra(android.security.KeyChain.EXTRA_PKCS12) != null) {
                say(Words.of("A key with its certificate (PKCS#12) is not installed here: Megler keeps no user credentials, only certificate authorities."));
                return;
            }
            if (bytes == null && i.getData() != null) bytes = read(i.getData());
            if (bytes != null) {
                show(bytes);
                return;
            }
            // (nothing given: the user picks the file, as Android's installer lets them)
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            try {
                startActivityForResult(pick, PICK);
            } catch (RuntimeException e) {
                say(Words.of("No file could be picked: %s", e.getMessage()));
            }
        }

        @Override
        protected void onActivityResult(int request, int result, Intent data) {
            if (request != PICK) return;
            if (result != RESULT_OK || data == null || data.getData() == null) {
                setResult(RESULT_CANCELED);
                finish();
                return;
            }
            byte[] bytes = read(data.getData());
            if (bytes == null) say(Words.of("The file could not be read."));
            else show(bytes);
        }

        private byte[] read(android.net.Uri uri) {
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0;) {
                    out.write(buf, 0, n);
                    if (out.size() > (1 << 20)) return null; /* (no certificate file is a megabyte) */
                }
                return out.toByteArray();
            } catch (Exception e) {
                android.util.Log.w("Megler", "certificates: " + uri + " could not be read: " + e);
                return null;
            }
        }

        /* A page that says why nothing is installed, with OK. */
        private void say(String why) {
            LinearLayout column = page(this, Words.of("Install a certificate"));
            add(this, column, text(this, why, 16, false, 1f), 0);
            add(this, column, button(this, "OK", v -> {
                setResult(RESULT_CANCELED);
                finish();
            }), 24);
        }

        private static String sha256(java.security.cert.X509Certificate c) {
            try {
                byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(c.getEncoded());
                StringBuilder s = new StringBuilder();
                for (int k = 0; k < d.length; k++) s.append(k > 0 ? ":" : "").append(String.format("%02X", d[k] & 0xff));
                return s.toString();
            } catch (Exception e) {
                return "?";
            }
        }

        private void show(byte[] bytes) {
            java.util.List<java.security.cert.X509Certificate> all = UserCerts.parse(bytes);
            final ArrayList<java.security.cert.X509Certificate> authorities = new ArrayList<>();
            for (java.security.cert.X509Certificate c : all) if (UserCerts.isAuthority(c)) authorities.add(c);
            if (authorities.isEmpty()) {
                say(all.isEmpty() ? Words.of("There is no certificate in it that can be read.")
                    : Words.of("It is not a certificate authority's certificate: only those are installed as trusted credentials, as on Android."));
                return;
            }
            LinearLayout column = page(this, Words.of("Install a certificate"));
            add(this, column, text(this, authorities.size() == 1 ? Words.of("Install this certificate authority?") : Words.of("Install these certificate authorities (%d)?", authorities.size()), 20, true, 1f), 0);
            java.text.DateFormat date = java.text.DateFormat.getDateInstance();
            for (java.security.cert.X509Certificate c : authorities) {
                add(this, column, text(this, c.getSubjectX500Principal().getName(), 16, true, 1f), 16);
                add(this, column, text(this, Words.of("Issued by %1$s\nValid until %2$s\nSHA-256 %3$s", c.getIssuerX500Principal().getName(), date.format(c.getNotAfter()),
                    sha256(c)), 13, false, 0.7f), 4);
            }
            add(this, column, text(this, Words.of("Apps that trust the user's certificates will trust connections it vouches for: whoever holds its key "
                + "could see and change those apps' secure traffic. Install it only if you know where it comes from. Apps made for "
                + "Android 7 and later trust it only where they say so themselves."), 14, false, 0.85f), 16);
            add(this, column, button(this, Words.of("Install"), v -> {
                int done = 0;
                for (java.security.cert.X509Certificate c : authorities) if (UserCerts.install(c) != null) done++;
                Toast.makeText(this, done == authorities.size() ? Words.of("Certificate installed") : Words.of("Not every certificate could be installed"), Toast.LENGTH_SHORT).show();
                setResult(done == authorities.size() ? RESULT_OK : RESULT_CANCELED);
                finish();
            }), 24);
            add(this, column, button(this, Words.of("Cancel"), v -> {
                setResult(RESULT_CANCELED);
                finish();
            }), 8);
        }
    }

    // ---- the files received over Bluetooth

    public static final class BluetoothFiles extends Activity {
        static final String ACTION = "com.android.bluetooth.action.TransferHistory";

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            LinearLayout column = page(this, Words.of("Bluetooth received"));
            add(this, column, text(this, Words.of("No transfer history"), 20, false, 1f), 0);
            add(this, column, text(this, Words.of(Words.onWindows() ? "Files sent to this device over Bluetooth are received by Windows, not by Megler: look for them in File Explorer."
                : "Files sent to this device over Bluetooth are received by the phone itself, not by Megler: look for them in its own file manager."), 14, false, 0.85f), 8);
        }
    }
}

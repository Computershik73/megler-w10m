// Megler: the accounts of android.accounts.AccountManager, which on Android are the system's (AccountManagerService and its
// database), and the authenticators that own their types.
//
// The accounts are kept in one file, /data/megler-services/accounts/accounts.json: the services' folder every app shares
// (core/src/run/mg_run.c), so that an account microG's sign-in adds -- in microG's own app, or in an app that hosts microG --
// is every app's, as on Android. Where there is no such folder, the app's own. Each account has its name, type, password,
// user data and auth tokens. The file is written whole, beside it first and then renamed over it, and read again whenever
// another process has written it since (its time and length), so that an app sees what microG's app added while it ran.
//
// The authenticators are the services that say they are one (the action android.accounts.AccountAuthenticator, with the
// meta-data of that name naming their account-authenticator XML): microG's (megler.MicroG: com.google), and the app's own.
package megler;

import android.accounts.Account;
import android.accounts.AuthenticatorDescription;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.XmlResourceParser;
import android.os.Bundle;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public final class Accounts {
    private Accounts() {}
    public static final String AUTHENTICATOR_ACTION = "android.accounts.AccountAuthenticator";
    private static final String NS = "http://schemas.android.com/apk/res/android";

    /** One account as it is kept. */
    private static final class Entry {
        String name, type, password, previousName;
        final LinkedHashMap<String, String> data = new LinkedHashMap<>(), tokens = new LinkedHashMap<>();
        /** To which packages it is said to be visible (AccountManager.setAccountVisibility), and when it was last signed in. */
        final LinkedHashMap<String, Integer> visibility = new LinkedHashMap<>();
        long signedIn = -1;
        boolean is(Account a) { return a != null && name.equals(a.name) && type.equals(a.type); }
    }

    private static final ArrayList<Entry> sEntries = new ArrayList<>();
    private static long sTime = -1, sLength = -1;
    /* When the file was last looked at (uptimeMillis), and for how long that is good. */
    private static volatile long sLooked;
    private static final int LOOK_AGAIN_MS = 300;
    private static boolean sShared;
    private static final ArrayList<Runnable> sListeners = new ArrayList<>();

    /** The file the accounts are kept in. */
    public static File file() {
        File shared = new File(MicroG.SHARED);
        if (!sShared) sShared = shared.isDirectory();   // (once it is there it stays)
        File dir = sShared ? new File(shared, "accounts") : new File(Native.dataDir(), "accounts");
        return new File(dir, "accounts.json");
    }

    /**
     * The accounts as the file has them now: read again when another process wrote it since. True when they changed.
     *
     * An app that starts asks for its accounts dozens of times, from threads of every kind, and each looked at the file, three questions to the phone's flash, with all the others waiting: Play Store's main thread stood for 1.3 s
     * of a start in it on a BlackBerry Leap (0.1.0.84). What was seen a moment ago is good for that moment (LOOK_AGAIN_MS). A change made here is made on what the file has then, whatever was seen (begin).
     */
    private static boolean refresh() { return refresh(false); }
    private static boolean refresh(boolean now) {
        final long looked = sLooked;
        if (!now && sTime != -1 && looked != 0 && android.os.SystemClock.uptimeMillis() - looked < LOOK_AGAIN_MS) return false;
        File f = file();
        final File mark = new File(f.getParentFile(), GOOGLE_SIGNED_OUT);
        boolean marked = mark.exists();
        boolean lockedHere = false;
        if (marked && !sLocked) { acquireLock(); lockedHere = sLocked; }
        try {
            marked = mark.exists();
            long time = f.lastModified(), length = f.length();
            if (!marked && time == sTime && length == sLength) {
                sLooked = android.os.SystemClock.uptimeMillis();
                return false;
            }
            ArrayList<Entry> read = new ArrayList<>();
            if (f.isFile()) {
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] b = new byte[(int) Math.max(0, length)];
                    int n = 0, got;
                    while (n < b.length && (got = in.read(b, n, b.length - n)) > 0) n += got;
                    JSONArray list = new JSONObject(new String(b, 0, n, "UTF-8")).optJSONArray("accounts");
                    for (int i = 0; list != null && i < list.length(); i++) {
                        JSONObject o = list.getJSONObject(i);
                        Entry e = new Entry();
                        e.name = o.getString("name");
                        e.type = o.getString("type");
                        e.password = o.has("password") ? o.getString("password") : null;
                        e.previousName = o.has("previousName") ? o.getString("previousName") : null;
                        map(o.optJSONObject("data"), e.data);
                        map(o.optJSONObject("tokens"), e.tokens);
                        final JSONObject seen = o.optJSONObject("visibility");
                        if (seen != null) for (Iterator<String> k = seen.keys(); k.hasNext(); ) { String of = k.next(); e.visibility.put(of, seen.getInt(of)); }
                        e.signedIn = o.optLong("signedIn", -1);
                        read.add(e);
                    }
                } catch (Exception ex) {
                    android.util.Log.w("Megler", "accounts: " + f + " cannot be read: " + ex);
                    return false;
                }
            }
            if (marked && sLocked) {
                int n = 0;
                for (Iterator<Entry> i = read.iterator(); i.hasNext(); ) {
                    if (!"com.google".equals(i.next().type)) continue;
                    i.remove();
                    n++;
                }
                if (n > 0) {
                    ArrayList<Entry> old = new ArrayList<>(sEntries);
                    sEntries.clear();
                    sEntries.addAll(read);
                    if (!write()) {
                        sEntries.clear();
                        sEntries.addAll(old);
                        sTime = -1;
                        return false;
                    }
                }
                mark.delete();
                android.util.Log.i("Megler", "accounts: Google Play services' data was cleared: " + n + " Google account(s) signed out with it");
            }
            sEntries.clear();
            sEntries.addAll(read);
            sTime = f.lastModified();
            sLength = f.length();
            sLooked = android.os.SystemClock.uptimeMillis();
            if (sTold == null) { sTold = current(); sToldPasswords = passwords(); }
            return true;
        } finally {
            if (lockedHere) releaseLock();
        }
    }
    /*
     * Google's own Play services keep each Google account's sign-in (its long-lived token) in their private files, and the
     * accounts are here. When the user clears those files (Clear Data on Google Play services), the core leaves a mark beside
     * the accounts' file (mg_run_clear_data_if_asked), and the Google accounts go at the next reading of the accounts. An
     * account that stayed was answered "sign in again" for every token asked of it -- on Android a notification that leads to
     * the sign-in, here nothing: the Play Store said "Authentication is required" for good, with nowhere to sign in (a Lumia
     * 950, 0.1.0.699). Without the account it offers the sign-in, as at its first start.
     *
     * At a process's first reading nobody there was told of the accounts yet, and nobody is told of a change: they are read
     * without the Google ones. Read again in a process that knew them, they are told as removed, as any change of the file
     * is. When the accounts cannot be written the mark stays, for the next process. (microG keeps the sign-in in the account
     * itself, its password, and its accounts are in a file of their own: the core leaves no mark for it.)
     */
    private static final String GOOGLE_SIGNED_OUT = "google-signed-out";

    private static void map(JSONObject o, Map<String, String> into) throws org.json.JSONException {
        if (o == null) return;
        for (Iterator<String> k = o.keys(); k.hasNext(); ) {
            String key = k.next();
            into.put(key, o.isNull(key) ? null : o.getString(key));
        }
    }
    /** Writes the accounts out, and says they changed. */
    private static boolean save() {
        boolean ok = write();
        if (ok) changed();
        return ok;
    }
    /** Writes the accounts out: false when their file could not be written. */
    private static boolean write() {
        File f = file(), next = new File(f.getParentFile(), "accounts." + android.os.Process.myPid() + ".new");
        f.getParentFile().mkdirs();
        if (sLocked) sweep(f.getParentFile());
        try {
            JSONArray list = new JSONArray();
            for (Entry e : sEntries) {
                JSONObject o = new JSONObject();
                o.put("name", e.name);
                o.put("type", e.type);
                if (e.password != null) o.put("password", e.password);
                if (e.previousName != null) o.put("previousName", e.previousName);
                o.put("data", new JSONObject(e.data));
                o.put("tokens", new JSONObject(e.tokens));
                if (!e.visibility.isEmpty()) o.put("visibility", new JSONObject(e.visibility));
                if (e.signedIn >= 0) o.put("signedIn", e.signedIn);
                list.put(o);
            }
            try (FileOutputStream out = new FileOutputStream(next)) {
                out.write(new JSONObject().put("accounts", list).toString().getBytes("UTF-8"));
                out.getFD().sync();
            }
            if (!next.renameTo(f)) throw new java.io.IOException("cannot rename " + next + " to " + f);
            sTime = f.lastModified();
            sLength = f.length();
            return true;
        } catch (Exception ex) {
            android.util.Log.e("Megler", "accounts: " + f + " cannot be written", ex);
            next.delete();
            return false;
        }
    }
    /* What processes that ended as they wrote have left: passwords and tokens are in it, and nobody would take it away. */
    private static void sweep(File dir) {
        final File[] left = dir.listFiles((d, name) -> name.startsWith("accounts.") && name.endsWith(".new"));
        if (left != null) for (File x : left) if (Math.abs(System.currentTimeMillis() - x.lastModified()) > 60000) x.delete();
    }
    private static Entry find(Account a) {
        refresh();
        for (Entry e : sEntries) if (e.is(a)) return e;
        return null;
    }

    /*
     * A change of the accounts made under a lock that every process takes (accounts.lock beside the file, made with
     * O_CREAT | O_EXCL: the layer's file locks are granted whatever they ask), with the file read again whatever its time
     * and length say, and only the change itself applied to what it holds. Each process kept the accounts as it had last
     * read them and wrote them out whole; a change another process had made was read again only when the file's time or
     * length differed, and on BlackBerry 10 a file's time is in seconds (and a stat is kept half a second): a process that
     * had not seen it wrote the accounts back without it. A Google account lost its password -- Google Play services'
     * long-lived credential -- that way, "Long live credential not available", BadAuthentication, and Play Store asked to
     * sign in again (the BlackBerry Leap, 0.1.0.29). A lock left by a process that ended while it held it goes after 10 s.
     */
    private static boolean sLocked;
    private static String lockToken;
    private static void acquireLock() {
        if (sLocked) return;
        File l = new File(file().getParentFile(), "accounts.lock");
        l.getParentFile().mkdirs();
        final String token = android.os.Process.myPid() + ":" + System.currentTimeMillis() + ":" + System.nanoTime();
        long until = android.os.SystemClock.uptimeMillis() + 12000;
        lockToken = null;
        for (;;) {
            try {
                if (l.createNewFile()) {
                    sLocked = true;
                    lockToken = token;
                    try (FileOutputStream out = new FileOutputStream(l)) { out.write(token.getBytes("UTF-8")); }
                    catch (java.io.IOException e) { /* the lock is still held by us; release checks the token when it can */ }
                    return;
                }
            } catch (java.io.IOException e) { return; }
            long age = System.currentTimeMillis() - l.lastModified();
            if (age > 10000 || age < -10000) {
                android.util.Log.w("Megler", "accounts: a lock left by a process that ended is taken away (" + age / 1000 + " s old)");
                l.delete();
                continue;
            }
            if (android.os.SystemClock.uptimeMillis() > until) {
                android.util.Log.w("Megler", "accounts: the accounts' lock was not had in 12 s; changed without it");
                return;
            }
            try { Thread.sleep(15); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }
    private static void releaseLock() {
        if (!sLocked) return;
        final String token = lockToken;
        lockToken = null;
        sLocked = false;
        if (token == null) return;
        File l = new File(file().getParentFile(), "accounts.lock");
        try (FileInputStream in = new FileInputStream(l)) {
            byte[] b = new byte[64];
            int n = in.read(b);
            if (n > 0 && token.equals(new String(b, 0, n, "UTF-8"))) l.delete();
        } catch (java.io.IOException e) { /* already gone, or another's */ }
    }
    private static void begin() {
        acquireLock();
        sTime = -1;
        refresh();
    }
    private static void end() {
        releaseLock();
    }

    // ---- the accounts

    public static synchronized Account[] accounts(String type) {
        refresh();
        ArrayList<Account> out = new ArrayList<>();
        // (Each type's together, as Android gives them.)
        final java.util.LinkedHashSet<String> types = new java.util.LinkedHashSet<>();
        for (Entry e : sEntries) if (type == null || type.equals(e.type)) types.add(e.type);
        for (String t : types) for (Entry e : sEntries) if (t.equals(e.type)) out.add(new Account(e.name, e.type));
        return out.toArray(new Account[0]);
    }
    /** The packages an account's visibility was set for, and to what; null where there is no such account. */
    public static synchronized Map<String, Integer> visibility(Account a) { final Entry e = find(a); return e == null ? null : new LinkedHashMap<>(e.visibility); }
    public static synchronized boolean setVisibility(Account a, String pkg, int visibility) {
        begin();
        try {
            final Entry e = find(a);
            if (e == null) return false;
            Integer old = e.visibility.put(pkg, visibility);
            if (!save()) {
                if (old == null) e.visibility.remove(pkg); else e.visibility.put(pkg, old);
                return false;
            }
        } finally { end(); }
        return true;
    }
    /** When the account was last signed in or its credentials confirmed (System.currentTimeMillis), -1 where that is not known; and that it is so now. */
    public static synchronized long signedIn(Account a) { final Entry e = find(a); return e == null ? -1 : e.signedIn; }
    public static synchronized boolean signedInNow(Account a) {
        begin();
        try {
            final Entry e = find(a);
            if (e == null) return false;
            long old = e.signedIn;
            e.signedIn = System.currentTimeMillis();
            if (!save()) { e.signedIn = old; return false; }
        } finally { end(); }
        return true;
    }
    public static synchronized boolean exists(Account a) { return find(a) != null; }
    public static boolean add(Account a, String password, Bundle userData) { return add(a, password, userData, null); }
    public static synchronized boolean add(Account a, String password, Bundle userData, Map<String, Integer> visibility) {
        if (a == null) return false;
        begin();
        try {
            if (find(a) != null) return false;
            Entry e = new Entry();
            e.name = a.name;
            e.type = a.type;
            e.password = password;
            if (userData != null) for (String k : userData.keySet()) e.data.put(k, userData.getString(k));
            if (visibility != null) e.visibility.putAll(visibility);
            sEntries.add(e);
            if (!save()) { sEntries.remove(e); return false; }
        } finally { end(); }
        android.util.Log.i("Megler", "accounts: added " + a.type + " account" + (password == null ? " (no password)" : ""));
        return true;
    }
    public static synchronized boolean remove(Account a) {
        begin();
        try {
            Entry e = find(a);
            if (e == null) return false;
            int at = sEntries.indexOf(e);
            sEntries.remove(at);
            if (!save()) { sEntries.add(at, e); return false; }
        } finally { end(); }
        android.util.Log.i("Megler", "accounts: removed " + a.type + " account", new Throwable("removed by"));
        return true;
    }
    public static synchronized Account rename(Account a, String newName) {
        begin();
        try {
            Entry e = find(a);
            if (e == null || newName == null || find(new Account(newName, a.type)) != null) return null;
            String oldName = e.name, oldPrev = e.previousName;
            LinkedHashMap<String, String> oldTokens = new LinkedHashMap<>(e.tokens);
            e.previousName = e.name;
            e.name = newName;
            e.tokens.clear();
            if (!save()) {
                e.name = oldName; e.previousName = oldPrev;
                e.tokens.clear(); e.tokens.putAll(oldTokens);
                return null;
            }
        } finally { end(); }
        return new Account(newName, a.type);
    }
    public static synchronized String previousName(Account a) { Entry e = find(a); return e == null ? null : e.previousName; }
    public static synchronized String password(Account a) { Entry e = find(a); return e == null ? null : e.password; }
    public static synchronized void setPassword(Account a, String password) {
        begin();
        try {
            Entry e = find(a);
            if (e == null) return;
            /* (A password taken away is said with who took it: what made Play Store ask to sign in again, if it is not a lost write.) */
            if (password == null && e.password != null)
                android.util.Log.w("Megler", "accounts: the password of a " + a.type + " account is cleared", new Throwable("cleared by"));
            String oldPassword = e.password;
            LinkedHashMap<String, String> oldTokens = new LinkedHashMap<>(e.tokens);
            e.password = password;
            e.tokens.clear();
            if (!save()) { e.password = oldPassword; e.tokens.clear(); e.tokens.putAll(oldTokens); }
        } finally { end(); }
    }
    public static synchronized String userData(Account a, String key) { Entry e = find(a); return e == null ? null : e.data.get(key); }
    public static synchronized void setUserData(Account a, String key, String value) {
        if (key == null) return;
        begin();
        try {
            Entry e = find(a);
            if (e == null) return;
            String old = value == null ? e.data.remove(key) : e.data.put(key, value);
            if (!save()) { if (old == null) e.data.remove(key); else e.data.put(key, old); }
        } finally { end(); }
    }
    public static synchronized String token(Account a, String type) { Entry e = find(a); return e == null ? null : e.tokens.get(type); }
    public static synchronized void setToken(Account a, String type, String token) {
        if (type == null) return;
        begin();
        try {
            Entry e = find(a);
            if (e == null) return;
            String old = token == null ? e.tokens.remove(type) : e.tokens.put(type, token);
            if (!save()) { if (old == null) e.tokens.remove(type); else e.tokens.put(type, old); }
        } finally { end(); }
    }
    /** Forgets a token wherever accounts of the type keep it. */
    public static synchronized void invalidateToken(String accountType, String token) {
        if (token == null) return;
        begin();
        try {
            boolean any = false;
            for (Entry e : sEntries) {
                if (accountType != null && !accountType.equals(e.type)) continue;
                any |= e.tokens.values().removeIf(token::equals);
            }
            if (any) save();
        } finally { end(); }
    }

    // ---- who hears that they changed

    /** A listener (AccountManager's), told on the main thread when the accounts changed, here or in another process. */
    public static void listen(Runnable listener, boolean on) {
        synchronized (sListeners) {
            if (on && !sListeners.contains(listener)) sListeners.add(listener);
            if (!on) sListeners.remove(listener);
            if (!sListeners.isEmpty() && !sWatching) { sWatching = true; watch().postDelayed(WATCHER, 2000); }
        }
    }
    private static boolean sWatching;
    /** The main thread, where the listeners are told and the broadcasts sent, as Android's AccountManager tells them. */
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    /*
     * The file is looked at on a thread of its own, not the main thread: the look takes the accounts' lock, which another
     * thread may hold for long -- Google Play services' token calls in the app's process, an authenticator's description read
     * from its package's resources. TikTok Lite's main thread (Lumia 650, 0.1.0.675) spent a quarter of its time waiting for
     * it there, every two seconds, and drew a frame in 130 to 340 ms.
     */
    private static android.os.Handler sWatch;
    private static android.os.Handler watch() {
        synchronized (sListeners) {
            if (sWatch == null) {
                android.os.HandlerThread t = new android.os.HandlerThread("megler-accounts");
                t.setDaemon(true);
                t.start();
                sWatch = new android.os.Handler(t.getLooper());
            }
            return sWatch;
        }
    }
    /** While someone listens, the file is looked at every two seconds: another process (microG's sign-in) may add an account. */
    private static final Runnable WATCHER = new Runnable() {
        public void run() {
            boolean changed;
            synchronized (Accounts.class) { changed = refresh(true); }
            if (changed) changed();
            synchronized (sListeners) {
                sWatching = !sListeners.isEmpty();
                if (sWatching) watch().postDelayed(this, 2000);
            }
        }
    };
    /* The accounts the last change was told of (first: those first read): what is gone since is told as removed. */
    private static ArrayList<Account> sTold;
    /* And their passwords then (as hashes): a password set is told too, as Android tells it (setPassword). */
    private static String sToldPasswords;
    private static String passwords() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : sEntries) sb.append(e.password == null ? "-" : Integer.toHexString(e.password.hashCode())).append(',');
        return sb.toString();
    }
    private static ArrayList<Account> current() {
        ArrayList<Account> now = new ArrayList<>();
        for (Entry e : sEntries) now.add(new Account(e.name, e.type));
        return now;
    }
    private static void changed() { changed(null, true); }
    /* `from`: the process that told this one of the change, over a channel (changedThere); null where it was seen here. `others`:
       told on to the processes at the other ends of this one's channels. */
    private static void changed(final Ipc.Connection from, final boolean others) {
        ArrayList<Runnable> all;
        final ArrayList<Account> gone = new ArrayList<>(), came = new ArrayList<>();
        synchronized (Accounts.class) {
            ArrayList<Account> now = current();
            String passwords = passwords();
            /*
             * Only a change of the accounts themselves or of a password, as on Android (AccountManagerService): user data and
             * auth tokens set are told to no one. Each was told as LOGIN_ACCOUNTS_CHANGED, and Google Play services sets them
             * all the time: Gmail ran its LoginAccountsChangedJob over and over, its account looked at again each time, and
             * its refresh went on for good (package 512).
             */
            if (sTold != null && sTold.equals(now) && passwords.equals(sToldPasswords)) return;
            if (sTold != null) for (Account a : sTold) if (!now.contains(a)) gone.add(a);
            if (sTold != null) for (Account a : now) if (!sTold.contains(a)) came.add(a);
            sTold = now;
            sToldPasswords = passwords;
            keepTold();
        }
        synchronized (sListeners) { all = new ArrayList<>(sListeners); }
        for (Runnable r : all) MAIN.post(r);
        // An account added is synced by the app's adapters of its type, as Android's SyncManager syncs it (megler.Syncs).
        for (Account a : came) Syncs.added(a);
        Context app = AppRunner.application() != null ? AppRunner.application() : ContextImpl.app();
        if (app != null) MAIN.post(() -> {
            Broadcasts.send(app, new Intent(android.accounts.AccountManager.LOGIN_ACCOUNTS_CHANGED_ACTION));
            Broadcasts.send(app, new Intent(android.accounts.AccountManager.ACTION_VISIBLE_ACCOUNTS_CHANGED));
            /*
             * And to Google Play services, as Android's system sends them there. GmsCore's receiver of LOGIN_ACCOUNTS_CHANGED
             * tells apps which Google account came or went (GOOGLE_ACCOUNT_CHANGE): that is how Play Store hears its account
             * was removed. Without it Play Store went back to the removed account and ended (MainActivity.x). In a process of their
             * own (gms-process) they are told there, by that process.
             */
            if (!others || !Ipc.accountsChanged(came, gone, from)) tellServices(gone);
            // Each account removed, as Android 8 and later tell it: to the app, and to Google Play services.
            for (Account a : gone) Broadcasts.send(app, removed(a).setPackage(app.getPackageName()));
        });
    }
    private static Intent removed(Account a) {
        return new Intent(android.accounts.AccountManager.ACTION_ACCOUNT_REMOVED)
            .putExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME, a.name)
            .putExtra(android.accounts.AccountManager.KEY_ACCOUNT_TYPE, a.type);
    }
    /** The accounts' change told to Google Play services where they run in this process. */
    static void tellServices(java.util.List<Account> gone) {
        MicroG.sendAsSystem(new Intent(android.accounts.AccountManager.LOGIN_ACCOUNTS_CHANGED_ACTION));
        for (Account a : gone) MicroG.sendAsSystem(removed(a));
    }

    /*
     * On Android the account manager is one for the phone, and tells every app of a change. Here each process tells its own app:
     * it sees a change as it reads the accounts' file. Google Play services in a process of their own (gms-process) change them
     * for the apps they serve and an app does for them, so the one says so to the other (megler.Ipc.accountsChanged). And
     * Windows suspends an app out of sight: it looks at the file as it is in front again.
     */
    /** The accounts changed in the process at the other end of a channel -- these came, these went, or a password was set --: told
     *  here too, unless they were already. */
    static void changedThere(java.util.List<Account> came, java.util.List<Account> gone, Ipc.Connection from) {
        synchronized (Accounts.class) {
            final boolean first = sTold == null;
            sTime = -1;   // (read again, whatever the file's time says)
            refresh();
            if (first && sTold != null) {
                // (read here for the first time: as they were before that change)
                sTold.removeAll(came);
                for (Account a : gone) if (!sTold.contains(a)) sTold.add(a);
                sToldPasswords = null;
            }
        }
        changed(from, true);
    }
    /** The app is in front again: what changed in other apps' processes meanwhile is told, where this one knows the accounts. */
    static void again() {
        sLooked = 0;   // (and whoever asks first looks at the file: a sign-in page in another process has just gone)
        if (sTold != null) watch().post(() -> {
            synchronized (Accounts.class) { refresh(true); }
            changed();
        });
    }
    /*
     * What Google Play services' own process was told last, kept in a file: Android's system starts an app to tell it of a change,
     * and here the accounts may change while that process does not run. Null in any other process.
     */
    private static File sToldFile;
    /** This process serves others' channels from now on: told of what changed since it was told last. Not on the main thread. */
    static void serving() {
        synchronized (Accounts.class) {
            if (sToldFile != null) return;
            sToldFile = new File(file().getParentFile(), "told-" + Native.packageName() + ".json");
            refresh();
            try (FileInputStream in = new FileInputStream(sToldFile)) {
                byte[] b = new byte[(int) sToldFile.length()];
                int n = 0, got;
                while (n < b.length && (got = in.read(b, n, b.length - n)) > 0) n += got;
                JSONObject o = new JSONObject(new String(b, 0, n, "UTF-8"));
                JSONArray list = o.getJSONArray("accounts");
                ArrayList<Account> told = new ArrayList<>();
                for (int i = 0; i + 1 < list.length(); i += 2) told.add(new Account(list.getString(i), list.getString(i + 1)));
                sTold = told;
                sToldPasswords = o.getString("passwords");
            } catch (Exception e) {
                keepTold();   // (none yet: what there is now is what it knows)
            }
        }
        // (its clients know, or were told by who changed them)
        if (AppRunner.awaitCreated(60000)) changed(null, false);
    }
    private static void keepTold() {
        if (sToldFile == null || sTold == null) return;
        sToldFile.getParentFile().mkdirs();   // (a phone no account was ever added to has none)
        try (FileOutputStream out = new FileOutputStream(sToldFile)) {
            JSONArray list = new JSONArray();
            for (Account a : sTold) list.put(a.name).put(a.type);
            out.write(new JSONObject().put("accounts", list).put("passwords", sToldPasswords).toString().getBytes("UTF-8"));
        } catch (Exception e) {
            android.util.Log.w("Megler", "accounts: what this process was told cannot be kept in " + sToldFile + ": " + e);
        }
    }

    // ---- the authenticators

    /** An authenticator: what it is, the intent its service is bound with, and whether it is microG's. */
    public static final class Authenticator {
        public final AuthenticatorDescription description;
        public final Intent intent;
        public final boolean microG;
        Authenticator(AuthenticatorDescription d, Intent i, boolean m) { description = d; intent = i; microG = m; }
    }

    /** An authenticator's name for its type of account, as its package has it; the type where that cannot be read. */
    public static String label(Authenticator a) {
        final AuthenticatorDescription d = a.description;
        try {
            final Context app = AppRunner.application() != null ? AppRunner.application() : ContextImpl.app();
            final CharSequence label = d.labelId != 0 ? app.createPackageContext(d.packageName, 0).getResources().getText(d.labelId) : null;
            if (label != null && label.length() > 0) return label.toString();
        } catch (Exception e) {
            // (its type says it)
        }
        return "com.google".equals(d.type) ? "Google" : d.type;
    }

    /*
     * The authenticators are read once. Their descriptions come from their packages' account-authenticator XML (Google Play
     * services' resources, for microG's), and they were read again at every getAuthToken and every account type asked about,
     * holding the accounts' lock, which every account call and the file's watch waited for. They have a lock of their own now,
     * and are kept once both Google Play services' context and the app's were there to read them with.
     */
    private static final Object AUTHENTICATORS = new Object();
    private static ArrayList<Authenticator> sAuthenticators;

    public static ArrayList<Authenticator> authenticators() {
        synchronized (AUTHENTICATORS) {
            if (sAuthenticators != null) return new ArrayList<>(sAuthenticators);
            ArrayList<Authenticator> out = new ArrayList<>();
            Context gms = MicroG.context(GooglePackages.GMS);
            for (ServiceInfo s : MicroG.services(AUTHENTICATOR_ACTION)) {
                Authenticator a = describe(gms, s.packageName, s.name, s.metaData, true);
                if (a != null) out.add(a);
            }
            Context app = AppRunner.application() != null ? AppRunner.application() : ContextImpl.app();
            for (Manifest.Component c : Manifest.services) {
                if (!c.enabled) continue;
                boolean listed = false;
                for (Manifest.Filter f : c.filters) listed |= f.actions.contains(AUTHENTICATOR_ACTION);
                if (!listed) continue;
                Authenticator a = describe(app, Native.packageName(), c.name, c.metaData, false);
                if (a != null) out.add(a);
            }
            if (gms != null && app != null) sAuthenticators = new ArrayList<>(out);
            return out;
        }
    }
    public static Authenticator authenticator(String type) {
        if (type == null) return null;
        for (Authenticator a : authenticators()) if (type.equals(a.description.type)) return a;
        return null;
    }
    /** An authenticator's description out of its account-authenticator XML, read with its package's resources. */
    private static Authenticator describe(Context owner, String pkg, String service, Bundle metaData, boolean microG) {
        int xml = metaData == null ? 0 : metaData.getInt(AUTHENTICATOR_ACTION, 0);
        if (owner == null || xml == 0) return null;
        try (XmlResourceParser p = owner.getResources().getXml(xml)) {
            int event;
            while ((event = p.next()) != XmlResourceParser.END_DOCUMENT) {
                if (event != XmlResourceParser.START_TAG || !"account-authenticator".equals(p.getName())) continue;
                String type = p.getAttributeValue(NS, "accountType");
                // A reference to a string resolved, as Android's TypedArray.getString does: MicroG RE's is
                // @string/var_authenticator_account_type, "app.revanced", and its sign-in was found for no account type.
                int typeRef = p.getAttributeResourceValue(NS, "accountType", 0);
                if (typeRef != 0) {
                    try { type = owner.getResources().getString(typeRef); } catch (Exception e) { return null; }
                }
                if (type == null) return null;
                AuthenticatorDescription d = new AuthenticatorDescription(type, pkg, p.getAttributeResourceValue(NS, "label", 0),
                    p.getAttributeResourceValue(NS, "icon", 0), p.getAttributeResourceValue(NS, "smallIcon", 0),
                    p.getAttributeResourceValue(NS, "accountPreferences", 0), p.getAttributeBooleanValue(NS, "customTokens", false));
                return new Authenticator(d, new Intent(AUTHENTICATOR_ACTION).setClassName(pkg, service), microG);
            }
        } catch (Exception e) {
            android.util.Log.w("Megler", "accounts: the authenticator " + service + " cannot be read: " + e);
        }
        return null;
    }
}

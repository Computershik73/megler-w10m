package megler.test.gmsuser;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;
import android.widget.TextView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Reaches the stand-in of Google Play services (gmsstand) in its own process, one step at a time ("GmsUser: <step>: ok"),
 * after a query of their provider on the main thread as the app starts ("GmsUser: main-thread query: ... in N ms"):
 *   bind       their API bound ("megler.test.gmsstand.API" in their package), and called: it runs in their package's process
 *   who        what their process is told of its caller: this app by a uid of its own, its package, certificate, target and
 *              meta-data, the permissions it holds and no others; and this app of theirs, as they call it back. (Where they
 *              run in this app: that they do.) And its attribution source, which they hold against who calls and give back
 *   permission the location, asked of the user here: their process knows it held as soon as the app does
 *   screen     a screen of theirs, which runs in this app: to their process it is theirs, not this app; it hears what is
 *              broadcast to their package, and this app what their services broadcast to all, alone
 *   ticket     a screen of theirs by a PendingIntent their process made: the objects of their classes in its intent are there,
 *              though this app has another class of the name
 *   account    an account of a type of theirs added on their screen, a token for it, told to this app by name, its label, its
 *              features, and what the authenticator throws; their process is told of the accounts this app changes, once, and
 *              this app of the ones they change
 *   passkey    a passkey asked of the credential manager, which asks their provider: given on their screen; none, in their
 *              words; and a request cancelled, which their provider hears
 *   pending    a PendingIntent of this app's handed to them and sent from there (its broadcast heard here), an IntentSender
 *              of it too, and a PendingIntent of theirs given back, made by their package
 *   module     a module of theirs, whose code this app loads itself from the path they say
 *   settings   Google's settings (GServices), of which each process has a provider of its own: one their process sets is told and
 *              read here, though this app had asked for it before (the Android ID of their check-in), and one set here there
 *   letgo      a service of theirs let go of while it is being bound: not told of here, and destroyed there; and ten bound and
 *              let go of in turn, whose connections nothing here keeps
 *   start      a service of theirs started: it answers with a broadcast for this app
 *   broadcast  a broadcast to their receiver: it answers with one for this app; and twenty in a row, answered in their order
 *   provider   their provider: rows of every type, who asks (this app), a call's Bundle, an insert, an update, a delete and a
 *              type
 *   files      a file of the provider's opened (their fonts are), a part of one by its type, the types there are, and what
 *              it throws thrown here: FileNotFoundException with its words, SecurityException
 *   observers  an observer here told of a change their provider tells, and theirs of one told here
 *   again      with the flag gms-ends: their process ends ("again: their process may end now") and is started again. Its end is
 *              told, a query made meanwhile waits for the next one, the binding comes again, a PendingIntent of the ended one is
 *              sent in the next; no request answered before is made again; and the system's bindings there (the account's
 *              authenticator, the passkeys' provider) are made as they are wanted; the next is told of an account added
 *              meanwhile
 *   asleep     with the flag gms-sleeps: Windows suspends their process, its connection to this app ended ("asleep: their
 *              process may be suspended now"); a call made meanwhile is answered, by the same process, started again for this
 *              app. Then the same over another channel, the first one closed
 *   stuck      with the flag gms-stuck: the same, but Windows does not let it run again; the call ends as if it were dead
 * and says "GmsUser: PASS", or "GmsUser: FAIL <why>".
 */
public class Main extends Activity {
    private static final String TAG = "GmsUser", GMS = "com.google.android.gms";
    private static final long TOKEN = new java.util.Random().nextLong();
    private final CountDownLatch pendingHeard = new CountDownLatch(2), started = new CountDownLatch(1);
    private volatile CountDownLatch pong = new CountDownLatch(1);
    private volatile int pendingCode, pongN = -1;
    private final java.util.List<Integer> pongs = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private final CountDownLatch allPongs = new CountDownLatch(20);
    private volatile long startedToken;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setText("Play services user");
        setContentView(text);
        registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                Log.i(TAG, "heard " + i.getAction());
                if ("megler.test.gmsuser.PENDING".equals(i.getAction())) {
                    String from = i.getStringExtra("from");
                    pendingCode += "the stand-in".equals(from) ? 1 : (getPackageName() + "'s sender").equals(from) ? 10 : 100;
                    pendingHeard.countDown();
                }
                else if ("megler.test.gmsstand.STARTED".equals(i.getAction())) { startedToken = i.getLongExtra("token", 0); started.countDown(); }
                else if ("megler.test.gmsstand.GONE".equals(i.getAction())) gone.countDown();
                else if ("megler.test.gmsstand.PONG".equals(i.getAction())) {
                    int n = i.getIntExtra("n", -1);
                    if (n > 100) { pongs.add(n - 101); allPongs.countDown(); }
                    else { pongN = n; pong.countDown(); }
                }
            }
        }, filter("megler.test.gmsuser.PENDING", "megler.test.gmsstand.STARTED", "megler.test.gmsstand.PONG", "megler.test.gmsstand.GONE"));
        registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                StringBuilder s = new StringBuilder();
                for (android.accounts.Account a : android.accounts.AccountManager.get(c).getAccountsByType("megler.test.account")) s.append(s.length() == 0 ? "" : "+").append(a.name);
                accountsTold.add(s.length() == 0 ? "none" : s.toString());
            }
        }, filter("android.accounts.LOGIN_ACCOUNTS_CHANGED"));
        registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { said.add(i.getStringExtra("what")); }
        }, filter("com.google.android.gms.standin.SAID"));
        // Their provider asked on the main thread as the app starts, as apps do: answered where their process is there by
        // then (asked for at the app's start); not waited for longer than Android lets a main thread stand where it is not.
        long q0 = SystemClock.uptimeMillis();
        Cursor early = getContentResolver().query(Uri.parse("content://com.google.android.gms.standin.rows/early"), null, null, null, null);
        Log.i(TAG, "main-thread query: " + (early == null ? "null" : early.getCount() + " rows") + " in " + (SystemClock.uptimeMillis() - q0) + " ms");
        if (early != null) early.close();
        final long began = SystemClock.uptimeMillis();
        boolean asked = bindService(new Intent("megler.test.gmsstand.API").setPackage(GMS), new ServiceConnection() {
            boolean once;
            @Override public void onServiceConnected(ComponentName name, IBinder b) {
                Log.i(TAG, "connected to " + name.flattenToShortString() + " in " + (SystemClock.uptimeMillis() - began) + " ms: " + b);
                if (once) { next = b; boundAgain.countDown(); return; }
                once = true;
                new Thread(() -> steps(b), "gmsuser-steps").start();
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                Log.i(TAG, "disconnected from " + name.flattenToShortString());
                unbound = next == null;
            }
        }, BIND_AUTO_CREATE);
        Log.i(TAG, "bindService: " + asked);
    }

    private final CountDownLatch gone = new CountDownLatch(1);
    private volatile String shortTold;
    private String letGo() throws Exception {
        ServiceConnection c = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder b) { shortTold = "connected"; }
            @Override public void onServiceDisconnected(ComponentName name) { shortTold = "disconnected"; }
        };
        bindService(new Intent("megler.test.gmsstand.SHORT").setPackage(GMS).putExtra("client", getPackageName()), c, BIND_AUTO_CREATE);
        SystemClock.sleep(400);   // (their onBind takes longer)
        unbindService(c);
        if (!gone.await(20, TimeUnit.SECONDS)) return "letgo: their service stays";
        if (shortTold != null) return "letgo: told that it is " + shortTold + ", let go of before";
        final java.util.ArrayList<java.lang.ref.WeakReference<ServiceConnection>> ten = new java.util.ArrayList<>();
        Thread t = new Thread(() -> {   // (on a stack that is gone afterwards)
            for (int k = 0; k < 10; k++) {
                final CountDownLatch bound = new CountDownLatch(1);
                ServiceConnection one = new ServiceConnection() {
                    @Override public void onServiceConnected(ComponentName name, IBinder b) { bound.countDown(); }
                    @Override public void onServiceDisconnected(ComponentName name) { }
                };
                bindService(new Intent("megler.test.gmsstand.API").setPackage(GMS), one, BIND_AUTO_CREATE);
                try { if (bound.await(10, TimeUnit.SECONDS)) ten.add(new java.lang.ref.WeakReference<>(one)); } catch (InterruptedException e) { /* (fewer) */ }
                unbindService(one);
            }
        }, "gmsuser-ten");
        t.start();
        t.join();
        int kept = 10;
        // (Runtime.gc: System.gc alone does nothing on Android. A few may stay for a while: Megler's own VM looks at the threads'
        // stacks as they are, and an old word there keeps what it was the address of.)
        for (int k = 0; k < 30 && kept > 3; k++) {
            Runtime.getRuntime().gc();
            SystemClock.sleep(100);
            kept = 0;
            for (java.lang.ref.WeakReference<ServiceConnection> w : ten) if (w.get() != null) kept++;
        }
        if (ten.size() != 10 || kept > 3) return "letgo: of " + ten.size() + " connections let go of " + kept + " are kept";
        Log.i(TAG, "letgo: ok, not told of here, destroyed there; of ten more " + kept + " kept");
        return null;
    }

    private final java.util.List<String> said = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private final CountDownLatch boundAgain = new CountDownLatch(1);
    private volatile IBinder next;
    private volatile boolean unbound;
    private static boolean flag(String name) throws ReflectiveOperationException {
        return (Boolean) Class.forName("megler.Native").getMethod("flag", String.class).invoke(null, name);
    }
    /* A call every tenth of a second, until one had to wait for the process to go on -- or (stuck) for its channel's end. */
    private String asleep(IBinder b, long token, boolean stuck) throws Exception {
        Log.i(TAG, "asleep: their process may be suspended now");
        final long from = SystemClock.uptimeMillis();
        for (;;) {
            final long began = SystemClock.uptimeMillis();
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                b.transact(1, d, r, 0);
            } catch (android.os.DeadObjectException e) {
                if (!stuck) throw e;
                Log.i(TAG, "stuck: ok, given up after " + (SystemClock.uptimeMillis() - began) + " ms");
                return b.isBinderAlive() ? "stuck: the binder is alive" : null;
            }
            r.readInt(); r.readString();
            final long theirs = r.readLong(), ms = SystemClock.uptimeMillis() - began;
            d.recycle(); r.recycle();
            if (theirs != token) return "asleep: another process answers";
            if (ms >= 900 && !stuck) {
                Log.i(TAG, "asleep: ok, their process went on for a call that waited " + ms + " ms");
                return null;
            }
            if (began - from > 60000) return "asleep: no call waited";
            Thread.sleep(100);
        }
    }
    /* This app's channel closed: its binding is made again by itself, over another. */
    private String anotherChannel() throws Exception {
        Object first = Class.forName("megler.Ipc").getMethod("connect", String.class, int.class).invoke(null, GMS, 1000);
        first.getClass().getMethod("close").invoke(first);
        if (!boundAgain.await(30, TimeUnit.SECONDS) || !unbound) return "asleep: another channel: bound " + (next != null) + ", told of the first one's end " + unbound;
        Log.i(TAG, "asleep: another channel");
        return null;
    }
    private String again(IBinder b, long token, PendingIntent theirs, Uri rows) throws Exception {
        final CountDownLatch died = new CountDownLatch(1);
        b.linkToDeath(died::countDown, 0);
        Log.i(TAG, "again: their process may end now");
        if (!died.await(60, TimeUnit.SECONDS)) return "again: its end is not told";
        android.accounts.AccountManager.get(this).addAccountExplicitly(new android.accounts.Account("meanwhile", "megler.test.account"), null, null);
        // (asked while nobody is there: answered by the next)
        Cursor c = getContentResolver().query(rows, null, "sel", null, null);
        int count = c == null ? -1 : c.getCount();
        if (c != null) c.close();
        if (count != 2) return "again: " + count + " rows";
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        boolean dead = false;
        try { b.transact(1, d, r, 0); } catch (android.os.DeadObjectException e) { dead = true; }
        d.recycle(); r.recycle();
        if (!dead || b.isBinderAlive()) return "again: the ended one's binder answers";
        pongN = -1;
        pong = new CountDownLatch(1);
        theirs.send(this, 0, new Intent().putExtra("client", getPackageName()).putExtra("n", 60));
        if (!pong.await(30, TimeUnit.SECONDS) || pongN != 61) return "again: a PendingIntent of the ended one: " + pongN;
        if (!boundAgain.await(60, TimeUnit.SECONDS) || !unbound) return "again: bound again " + (next != null) + ", told of the end " + unbound;
        d = Parcel.obtain(); r = Parcel.obtain();
        next.transact(1, d, r, 0);
        r.readInt(); r.readString();
        long now = r.readLong();
        d.recycle(); r.recycle();
        if (now == token) return "again: the same process";
        // (what was answered is not asked again of the next: 2 s after this app's binding came back, any other would have too)
        SystemClock.sleep(2000);
        d = Parcel.obtain(); r = Parcel.obtain();
        next.transact(6, d, r, 0);
        int asked = r.readInt();
        d.recycle(); r.recycle();
        if (asked != 0) return "again: the next was asked " + asked + " requests of accounts by itself";
        java.util.List<String> told = told(next, 0);
        if (!told.equals(java.util.Collections.singletonList("meanwhile"))) return "again: the next was told of the accounts " + told;
        android.accounts.AccountManager.get(this).removeAccountExplicitly(new android.accounts.Account("meanwhile", "megler.test.account"));
        told(next, 1);
        String wrong = account(next, true);
        if (wrong == null) wrong = passkeys(next);
        if (wrong != null) return "again: " + wrong;
        Log.i(TAG, "again: ok, their next process answers, bound again; a query, a PendingIntent, an account and a passkey reach it");
        return null;
    }

    private static IntentFilter filter(String... actions) {
        IntentFilter f = new IntentFilter();
        for (String a : actions) f.addAction(a);
        return f;
    }

    private void fail(String why) { Log.e(TAG, "FAIL " + why); }

    private static final Uri ROWS = Uri.parse("content://com.google.android.gms.standin.rows");
    private static String read(java.io.InputStream from) throws java.io.IOException {
        try (java.io.InputStream in = from) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toString("UTF-8");
        }
    }

    private String files() throws java.io.IOException {
        android.content.ContentResolver cr = getContentResolver();
        String mine = " for " + getPackageName() + ", r";
        String a = read(cr.openInputStream(Uri.withAppendedPath(ROWS, "file/one")));
        String b;
        try (android.os.ParcelFileDescriptor fd = cr.openFileDescriptor(Uri.withAppendedPath(ROWS, "file/two"), "r")) { b = read(new java.io.FileInputStream(fd.getFileDescriptor())); }
        if (!("one" + mine).equals(a) || !("two" + mine).equals(b)) return "files: \"" + a + "\", \"" + b + "\"";
        Bundle opts = new Bundle();
        opts.putString("say", "the middle");
        android.content.res.AssetFileDescriptor part = cr.openTypedAssetFileDescriptor(Uri.withAppendedPath(ROWS, "typed"), "text/*", opts);
        long length = part.getLength();
        String c = read(part.createInputStream());
        String[] types = cr.getStreamTypes(Uri.withAppendedPath(ROWS, "typed"), "text/*");
        if (!"the middle".equals(c) || length != 10 || types == null || types.length != 1 || !"text/plain".equals(types[0])) return "files: typed \"" + c + "\" of " + length + ", types " + java.util.Arrays.toString(types);
        String none = null, secret = null;
        try { cr.openInputStream(Uri.withAppendedPath(ROWS, "nothing")); } catch (java.io.FileNotFoundException e) { none = e.getMessage(); }
        try { cr.openInputStream(Uri.withAppendedPath(ROWS, "secret")); } catch (SecurityException e) { secret = e.getMessage(); }
        if (!"no file at /nothing".equals(none) || !("not for " + getPackageName()).equals(secret)) return "files: for none \"" + none + "\", for a secret one \"" + secret + "\"";
        Bundle answer = cr.call(ROWS, "window", null, null);
        android.database.CursorWindow w = answer == null ? null : answer.<android.database.CursorWindow>getParcelable("window");
        if (w == null || w.getNumRows() != 300 || !"name 299".equals(w.getString(299, 0)) || w.getLong(299, 1) != 299000 || w.getBlob(298, 2).length != 298 || w.getBlob(299, 2) != null) return "files: a window of rows " + w;
        w.close();
        Log.i(TAG, "files: ok, a file of theirs, a part of one, its types, and what it throws; a window of rows");
        return null;
    }

    private String observers(Uri rows, ContentValues v) throws InterruptedException {
        final CountDownLatch told = new CountDownLatch(1);
        final Uri[] what = new Uri[1];
        android.database.ContentObserver o = new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())) {
            @Override public void onChange(boolean self, Uri u) { what[0] = u; told.countDown(); }
        };
        getContentResolver().registerContentObserver(rows, true, o);
        getContentResolver().update(rows, v, null, null);
        boolean came = told.await(10, TimeUnit.SECONDS);
        getContentResolver().unregisterContentObserver(o);
        if (!came || !rows.buildUpon().appendPath("changed").build().equals(what[0])) return "observers: here " + what[0];
        getContentResolver().notifyChange(Uri.withAppendedPath(ROWS, "told/here"), null);
        Bundle heard = getContentResolver().call(ROWS, "heard", null, null);
        java.util.ArrayList<String> theirs = heard == null ? null : heard.getStringArrayList("uris");
        if (theirs == null || !theirs.equals(java.util.Collections.singletonList("here"))) return "observers: there " + theirs;
        Log.i(TAG, "observers: ok, a change told there heard here once, and one told here heard there");
        return null;
    }

    private final CountDownLatch screenDone = new CountDownLatch(1), permissionDone = new CountDownLatch(1), ticketDone = new CountDownLatch(1);
    private volatile String screenSaid = "nothing", ticketSaid = "nothing";
    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == 5) { screenSaid = data == null ? "no result" : data.getStringExtra("said"); screenDone.countDown(); }
        if (request == 6) { ticketSaid = data == null ? "no result" : data.getStringExtra("said"); ticketDone.countDown(); }
    }

    private String ticket(IBinder b) throws Exception {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        b.transact(4, d, r, 0);
        PendingIntent p = r.readParcelable(PendingIntent.class.getClassLoader());
        d.recycle(); r.recycle();
        startIntentSenderForResult(p.getIntentSender(), 6, null, 0, 0, 0);
        if (!ticketDone.await(20, TimeUnit.SECONDS) || !"ok".equals(ticketSaid)) return "ticket: " + ticketSaid;
        if (megler.test.same.Ticket.made != 0) return "ticket: " + megler.test.same.Ticket.made + " made by this app's class";
        Log.i(TAG, "ticket: ok, their screen read its intent's objects");
        return null;
    }

    /* A passkey asked for, `how` their provider is to answer: what the app was told, "" for nothing in `wait` ms. */
    private String passkey(String how, android.os.CancellationSignal cancel, long wait) throws Exception {
        Bundle query = new Bundle(), data = new Bundle();
        query.putString("how", how);
        data.putString("say", "a passkey");
        android.credentials.GetCredentialRequest request = new android.credentials.GetCredentialRequest.Builder(new Bundle())
            .addCredentialOption(new android.credentials.CredentialOption.Builder("androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL", data, query).build()).build();
        final String[] told = { "" };
        final CountDownLatch done = new CountDownLatch(1);
        Class<?> cm = Class.forName("android.credentials.CredentialManager"), receiver = Class.forName("android.os.OutcomeReceiver");
        Object callback = java.lang.reflect.Proxy.newProxyInstance(receiver.getClassLoader(), new Class<?>[] { receiver }, (proxy, m, a) -> {
            if ("onResult".equals(m.getName()))
                told[0] = ((android.credentials.GetCredentialResponse) a[0]).getCredential().getData().getString("androidx.credentials.BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON");
            else if ("onError".equals(m.getName())) told[0] = ((android.credentials.GetCredentialException) a[0]).getType();
            else return null;
            done.countDown();
            return null;
        });
        cm.getMethod("getCredential", Context.class, android.credentials.GetCredentialRequest.class, android.os.CancellationSignal.class, java.util.concurrent.Executor.class, receiver)
            .invoke(getSystemService(cm), this, request, cancel, (java.util.concurrent.Executor) Runnable::run, callback);
        done.await(wait, TimeUnit.MILLISECONDS);
        return told[0];
    }
    /* How many requests cancelled their provider's process has heard of, whoever asked. */
    private static int cancelled(IBinder b) throws android.os.RemoteException {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            b.transact(5, d, r, 0);
            return r.readInt();
        } finally { d.recycle(); r.recycle(); }
    }
    private String passkeys(IBinder b) throws Exception {
        int before = cancelled(b);
        String one = passkey("one", null, 20000), want = "a passkey for " + getPackageName() + ", asked by " + getPackageName();
        if (!want.equals(one)) return "passkey: " + one;
        String none = passkey("none", null, 20000);
        if (!"android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL".equals(none)) return "passkey: none is " + none;
        android.os.CancellationSignal cancel = new android.os.CancellationSignal();
        new Thread(() -> { SystemClock.sleep(1000); cancel.cancel(); }, "gmsuser-cancel").start();
        String late = passkey("late", cancel, 2000);
        int cancelled = 0;
        for (int k = 0; k < 40 && (cancelled = cancelled(b) - before) == 0; k++) SystemClock.sleep(100);
        if (!"".equals(late) || cancelled != 1) return "passkey: a cancelled one " + late + ", heard " + cancelled + " times";
        Log.i(TAG, "passkey: ok, given on their screen, none, and one cancelled");
        return null;
    }

    /* What their process was told of the accounts, once it was told more often than `than` times. */
    private static java.util.List<String> told(IBinder b, int than) throws android.os.RemoteException {
        for (int k = 0; ; k++) {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            b.transact(7, d, r, 0);
            java.util.List<String> l = r.createStringArrayList();
            d.recycle(); r.recycle();
            if (l.size() > than || k == 100) return l;
            SystemClock.sleep(100);
        }
    }
    private final java.util.List<String> accountsTold = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    /* Whether this app was told of the accounts once more than `than` times. */
    private boolean toldHere(int than) {
        for (int k = 0; k < 100 && accountsTold.size() <= than; k++) SystemClock.sleep(100);
        return accountsTold.size() == than + 1;
    }
    /* The account of that name added there, or removed there, and heard here. */
    private boolean changedThere(IBinder b, String name) throws android.os.RemoteException {
        int before = accountsTold.size();
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        d.writeString(name);
        b.transact(8, d, r, 0);
        d.recycle(); r.recycle();
        return toldHere(before);
    }

    private String account(IBinder b, boolean apart) throws Exception {
        final String type = "megler.test.account", me = getPackageName();
        int before = told(b, -1).size(), here = accountsTold.size();
        android.accounts.AccountManager am = android.accounts.AccountManager.get(this);
        android.accounts.Account a = new android.accounts.Account("someone", type);
        Bundle added = am.addAccount(type, "a scope", null, null, this, null, null).getResult(30, TimeUnit.SECONDS);
        if (!a.name.equals(added.getString(android.accounts.AccountManager.KEY_ACCOUNT_NAME)) || !java.util.Arrays.asList(am.getAccountsByType(type)).contains(a)) return "account: added " + added;
        Bundle token = am.getAuthToken(a, "a scope", null, this, null, null).getResult(20, TimeUnit.SECONDS);
        if (!("a scope for " + me + " as someone, of a password").equals(token.getString(android.accounts.AccountManager.KEY_AUTHTOKEN))
                || (token.getInt("uid") == android.os.Process.myUid()) == apart) return "account: token " + token;
        // (a hidden one, which the system's chooser of accounts asks)
        Object label = ((android.accounts.AccountManagerFuture<?>) am.getClass().getMethod("getAuthTokenLabel", String.class, String.class, android.accounts.AccountManagerCallback.class,
            android.os.Handler.class).invoke(am, type, "a scope", null, null)).getResult(20, TimeUnit.SECONDS);
        boolean one = am.hasFeatures(a, new String[] { "one" }, null, null).getResult(20, TimeUnit.SECONDS), two = am.hasFeatures(a, new String[] { "two" }, null, null).getResult(20, TimeUnit.SECONDS);
        if (!"the label of a scope".equals(label) || !one || two) return "account: label " + label + ", features " + one + ", " + two;
        String network = null, other = null;
        try { am.confirmCredentials(a, null, this, null, null).getResult(20, TimeUnit.SECONDS); } catch (java.io.IOException e) { network = e.getMessage(); }
        try { am.updateCredentials(a, "a scope", null, this, null, null).getResult(20, TimeUnit.SECONDS); } catch (UnsupportedOperationException e) { other = e.getMessage(); }
        if (!"no network".equals(network) || other == null) return "account: thrown " + network + ", " + other;
        java.util.List<String> there = told(b, before);
        if (there.size() != before + 1 || !"someone".equals(there.get(before)) || !toldHere(here))
            return "account: told there " + there + ", here " + accountsTold;
        if (!changedThere(b, "another") || !"someone+another".equals(accountsTold.get(here + 1)) || !changedThere(b, "another") || !"someone".equals(accountsTold.get(here + 2)))
            return "account: theirs, told here " + accountsTold;
        if (!am.removeAccountExplicitly(a) || am.getAccountsByType(type).length != 0) return "account: not removed";
        there = told(b, before + 3);
        if (!there.subList(before, there.size()).equals(java.util.Arrays.asList("someone", "someone+another", "someone", "none"))) return "account: told there " + there;
        Log.i(TAG, "account: ok, added on their screen, a token told to this app, uid " + token.getInt("uid") + ", its label, features and failures");
        return null;
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) { permissionDone.countDown(); }

    /* What they see of this app, and this app of them as they call it back; null where all of it is as it should be. */
    private Bundle asked(IBinder b, Binder back) throws android.os.RemoteException {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeStrongBinder(back);
            b.transact(3, d, r, 0);
            return r.readBundle(getClassLoader());
        } finally { d.recycle(); r.recycle(); }
    }
    @SuppressWarnings("deprecation")
    private String who(IBinder b) throws Exception {
        final android.content.pm.PackageManager pm = getPackageManager();
        Bundle w = asked(b, new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                Bundle s = new Bundle();
                s.putInt("uid", Binder.getCallingUid());
                s.putInt("pid", Binder.getCallingPid());
                s.putStringArray("packages", pm.getPackagesForUid(Binder.getCallingUid()));
                s.putBoolean("location", checkCallingPermission("android.permission.ACCESS_FINE_LOCATION") == android.content.pm.PackageManager.PERMISSION_GRANTED);
                reply.writeBundle(s);
                return true;
            }
        });
        int uid = w.getInt("uid"), pid = w.getInt("pid");
        String me = getPackageName(), packages = java.util.Arrays.toString(w.getStringArray("packages"));
        if (uid == w.getInt("myUid") || pid == w.getInt("myPid") || !("[" + me + "]").equals(packages) || !me.equals(w.getString("name")) || !w.getBoolean("sameUid")
                || w.getInt("infoUid") != uid) return "uid " + uid + " and pid " + pid + " of " + packages + ", named " + w.getString("name") + ", in " + w;
        byte[] signature = pm.getPackageInfo(me, android.content.pm.PackageManager.GET_SIGNATURES).signatures[0].toByteArray();
        if (!java.util.Arrays.equals(signature, w.getByteArray("signature")) || w.getInt("version") != 1 || w.getInt("target") != 28 || !"a game".equals(w.getString("game"))
                || !w.getBoolean("running")) return "certificate " + java.util.Arrays.equals(signature, w.getByteArray("signature")) + ", of " + w;
        if (!w.getBoolean("internet") || w.getBoolean("location") || w.getBoolean("byPackage") || w.getBoolean("contacts") || w.getStringArray("asks") == null || w.getStringArray("asks").length != 2
                || !("the list: uid " + uid + " does not have android.permission.READ_CONTACTS.").equals(w.getString("refused"))) return "permissions, of " + w;
        if (!("Package com.example.another does not belong to " + uid).equals(w.getString("another")) || w.getString("notItself") != null) return "another package, of " + w;
        if (w.getInt("after") != uid || w.getInt("cleared") != w.getInt("myUid") || w.getInt("clearedPid") != w.getInt("myPid") || w.getInt("restored") != uid) return "after a call back, of " + w;
        Bundle s = w.getBundle("back");
        java.util.List<String> theirs = s == null || s.getStringArray("packages") == null ? new java.util.ArrayList<>() : java.util.Arrays.asList(s.getStringArray("packages"));
        if (!theirs.contains(GMS) || theirs.contains(me) || s.getInt("uid") == android.os.Process.myUid() || s.getInt("pid") == android.os.Process.myPid() || !s.getBoolean("location"))
            return "called back by " + s;
        Log.i(TAG, "who: ok, uid " + uid + " there, its certificate, version, target, meta-data and permissions; they are uid " + s.getInt("uid") + " here");

        runOnUiThread(() -> requestPermissions(new String[] { "android.permission.ACCESS_FINE_LOCATION" }, 9));
        if (!permissionDone.await(20, TimeUnit.SECONDS)) return "the location is not answered";
        w = asked(b, null);
        if (!w.getBoolean("location") || !w.getBoolean("byPackage") || w.getBoolean("contacts")) return "the location granted here, of " + w;
        Log.i(TAG, "permission: ok, the location is held there too as soon as it is granted here");
        return null;
    }

    /*
     * A module of theirs whose code this process loads itself (Dynamite: Maps, Firebase's measurement), from the path they say: it is in
     * their own folder, which has that name in their process.
     */
    private String module(IBinder b) throws Exception {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        b.transact(11, d, r, 0);
        String path = r.readString();
        d.recycle(); r.recycle();
        String name = "megler.test.gmsstand.Keys";
        ClassLoader loader = new dalvik.system.PathClassLoader(path, null, Context.class.getClassLoader());
        Class<?> c;
        try { c = loader.loadClass(name); }
        catch (ClassNotFoundException e) { return "module: " + path + " (there " + new java.io.File(path).isFile() + "): " + e; }
        if (c.getClassLoader() != loader) return "module: " + name + " is of " + c.getClassLoader();
        Log.i(TAG, "module: ok, " + name + " loaded here from " + path);
        return null;
    }

    /** A service of this app's in the foreground, as a player's is while its app is out of sight. */
    public static class Plays extends android.app.Service {
        @Override public int onStartCommand(Intent i, int flags, int id) {
            startForeground(1, new android.app.Notification.Builder(this).setContentTitle("plays").build());
            return START_NOT_STICKY;
        }
        @Override public IBinder onBind(Intent i) { return null; }
    }
    private static int mine() {
        android.app.ActivityManager.RunningAppProcessInfo me = new android.app.ActivityManager.RunningAppProcessInfo();
        android.app.ActivityManager.getMyMemoryState(me);
        return me.importance;
    }
    /* How important this app is there: by its uid, its package and the running processes' list; how important they are; a uid of nobody's; what they heard. */
    private static String importance(IBinder b) throws android.os.RemoteException {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            b.transact(13, d, r, 0);
            return r.readInt() + " " + r.readInt() + " " + r.readInt() + ", they " + r.readInt() + ", nobody " + r.readInt() + ", heard " + r.readString();
        } finally { d.recycle(); r.recycle(); }
    }
    /* As this app is that to itself, it is so there at the very next call; and what they listen for reaches them soon. */
    private static String until(IBinder b, int importance, String they, String heard) throws Exception {
        for (long end = SystemClock.uptimeMillis() + 20000; mine() != importance; SystemClock.sleep(5))
            if (SystemClock.uptimeMillis() > end) return "behind: this app is " + mine() + " to itself, not " + importance;
        String at = importance(b), want = importance + " " + importance + " " + importance + ", they ";
        if (!at.startsWith(want) || !at.matches(".*, they (" + they + "), nobody 1000, .*")) return "behind: " + importance + " here, there " + at;
        for (long end = SystemClock.uptimeMillis() + 10000; !at.endsWith("heard " + heard) && SystemClock.uptimeMillis() < end; at = importance(b)) Thread.sleep(20);
        return at.endsWith("heard " + heard) ? null : "behind: their process is to have heard " + heard + ": " + at;
    }
    /*
     * This app out of sight, with a service in the foreground for a while, and in front again (the test hides its window and shows
     * it): their process has it so at the very next call, and is told as it passes what it listens for.
     */
    private String behind(IBinder b) throws Exception {
        String why = until(b, 100, "125", "[]");
        if (why != null) return why;
        Log.i(TAG, "behind: out of sight now");
        if ((why = until(b, 400, "300|400", "[400]")) != null) return why;
        startService(new Intent(this, Plays.class));
        if ((why = until(b, 125, "300|400", "[400, 125]")) != null) return why;
        stopService(new Intent(this, Plays.class));
        if ((why = until(b, 400, "300|400", "[400, 125, 400]")) != null) return why;
        Log.i(TAG, "behind: in front again now");
        if ((why = until(b, 100, "125", "[400, 125, 400, 100]")) != null) return why;
        Log.i(TAG, "behind: ok, their process knows whether this app is seen: " + importance(b));
        return null;
    }

    private static final Uri SETTINGS = Uri.parse("content://com.google.android.gsf.gservices");
    private String setting(String name) {
        try (Cursor c = getContentResolver().query(SETTINGS, null, null, new String[] { name }, null)) {
            return c == null ? "no provider" : c.moveToFirst() ? c.getString(1) : "no row";
        }
    }
    /* What their process reads for it, which sets it first where there is a value. */
    private static String settingThere(IBinder b, String name, String value) throws android.os.RemoteException {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeString(name);
            d.writeString(value);
            b.transact(12, d, r, 0);
            return r.readString();
        } finally { d.recycle(); r.recycle(); }
    }
    private String settings(IBinder b) throws Exception {
        final String id = Long.toString(android.os.SystemClock.elapsedRealtimeNanos()), before = setting("android_id");
        final CountDownLatch told = new CountDownLatch(1);
        android.database.ContentObserver o = new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())) {
            @Override public void onChange(boolean self, Uri u) { told.countDown(); }
        };
        getContentResolver().registerContentObserver(SETTINGS, true, o);
        String there = settingThere(b, "android_id", id);
        boolean heard = told.await(10, TimeUnit.SECONDS);
        getContentResolver().unregisterContentObserver(o);
        String here = setting("android_id");
        if (!heard || !id.equals(there) || !id.equals(here)) return "settings: " + id + " set there, told " + heard + ", read there " + there + ", here " + here + " (before " + before + ")";
        ContentValues v = new ContentValues();
        v.put("megler_test", id);
        getContentResolver().update(Uri.withAppendedPath(SETTINGS, "main_diff"), v, null, null);
        here = setting("megler_test");
        there = settingThere(b, "megler_test", null);
        if (!id.equals(here) || !id.equals(there)) return "settings: " + id + " set here, read here " + here + ", there " + there;
        Log.i(TAG, "settings: ok, one set there is told and read here (it was " + before + "), one set here is read there");
        return null;
    }

    private void steps(IBinder b) {
        try {
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            b.transact(1, d, r, 0);
            int uid = r.readInt();
            String pkg = r.readString();
            long token = r.readLong();
            d.recycle(); r.recycle();
            if (!GMS.equals(pkg) || token == TOKEN) { fail("bind: " + pkg + ", same token " + (token == TOKEN)); return; }
            Log.i(TAG, "bind: ok, their API answers from their package's process");
            if (uid == android.os.Process.myUid()) Log.i(TAG, "who: they run in this app, uid " + uid);
            else {
                String why = who(b);
                if (why != null) { fail("who: " + why); return; }
            }
            String source = Sources.ask(this, b, GMS, uid == android.os.Process.myUid() ? uid : getPackageManager().getPackageUid(GMS, 0));
            if (source != null) { fail("who: attribution source: " + source); return; }
            Log.i(TAG, "who: ok, this app's attribution source is its own there");
            startActivityForResult(new Intent().setClassName(GMS, "megler.test.gmsstand.Screen"), 5);
            if (!screenDone.await(30, TimeUnit.SECONDS) || !"ok".equals(screenSaid)) { fail("screen: " + screenSaid); return; }
            if (!said.equals(java.util.Collections.singletonList("all"))) { fail("screen: broadcasts heard by this app: " + said); return; }
            Log.i(TAG, "screen: ok, a screen of theirs here is theirs to their process");
            String wrong = ticket(b);
            if (wrong == null) wrong = account(b, uid != android.os.Process.myUid());
            if (wrong == null) wrong = passkeys(b);
            if (wrong != null) { fail(wrong); return; }

            PendingIntent mine = PendingIntent.getBroadcast(this, 0, new Intent("megler.test.gmsuser.PENDING").setPackage(getPackageName()), 0);
            d = Parcel.obtain(); r = Parcel.obtain();
            d.writeParcelable(mine, 0);
            d.writeParcelable(mine.getIntentSender(), 0);
            b.transact(2, d, r, 0);
            String sawCreator = r.readString();
            PendingIntent theirs = r.readParcelable(PendingIntent.class.getClassLoader());
            d.recycle(); r.recycle();
            if (!pendingHeard.await(20, TimeUnit.SECONDS) || pendingCode != 11) { fail("pending: this app's PendingIntent and IntentSender not heard (" + pendingCode + ")"); return; }
            if (!getPackageName().equals(sawCreator) || theirs == null || !GMS.equals(theirs.getCreatorPackage())) {
                fail("pending: they saw " + sawCreator + ", theirs " + (theirs == null ? null : theirs.getCreatorPackage())); return;
            }
            Log.i(TAG, "pending: ok, sent from their process and heard here; theirs made by " + theirs.getCreatorPackage());

            wrong = module(b);
            if (wrong == null) wrong = settings(b);
            if (wrong == null) wrong = letGo();
            if (wrong != null) { fail(wrong); return; }

            startService(new Intent("megler.test.gmsstand.START").setPackage(GMS).putExtra("client", getPackageName()));
            if (!started.await(20, TimeUnit.SECONDS) || startedToken != token) { fail("start: " + started.getCount() + " " + startedToken); return; }
            Log.i(TAG, "start: ok, their service answered from their process");

            sendBroadcast(new Intent("megler.test.gmsstand.PING").setPackage(GMS).putExtra("client", getPackageName()).putExtra("n", 41));
            if (!pong.await(20, TimeUnit.SECONDS) || pongN != 42) { fail("broadcast: " + pongN); return; }
            java.util.List<Integer> order = new java.util.ArrayList<>();
            for (int k = 0; k < 20; k++) {
                order.add(k);
                sendBroadcast(new Intent("megler.test.gmsstand.PING").setPackage(GMS).putExtra("client", getPackageName()).putExtra("n", 100 + k));
            }
            if (!allPongs.await(20, TimeUnit.SECONDS) || !order.equals(pongs)) { fail("broadcast: twenty in the order " + pongs); return; }
            Log.i(TAG, "broadcast: ok, their receiver answered, and twenty in a row in their order");

            Uri rows = Uri.parse("content://com.google.android.gms.standin.rows/x");
            Cursor c = getContentResolver().query(rows, null, "sel", null, null);
            if (c == null || c.getCount() != 2 || !c.moveToFirst()) { fail("provider: " + c); return; }
            String name = c.getString(0), caller = c.getString(5);
            long n = c.getLong(1);
            double f = c.getDouble(2);
            byte[] blob = c.getBlob(3);
            boolean none = c.isNull(4);
            c.moveToNext();
            String second = c.getString(0) + "/" + c.getString(5);
            c.close();
            if (!"one".equals(name) || n != 1 || f != 1.5 || blob == null || blob.length != 3 || !none || !getPackageName().equals(caller) || !"two/sel".equals(second)) {
                fail("provider: " + name + " " + n + " " + f + " " + (blob == null ? null : blob.length) + " " + none + " " + caller + " " + second); return;
            }
            Bundle extras = new Bundle();
            extras.putInt("x", 5);
            Bundle answer = getContentResolver().call(rows, "m", "a", extras);
            ContentValues v = new ContentValues();
            v.put("n", 9);
            Uri made = getContentResolver().insert(rows, v);
            int updated = getContentResolver().update(rows, v, null, null), deleted = getContentResolver().delete(rows, null, null);
            String type = getContentResolver().getType(rows);
            if (answer == null || !"m".equals(answer.getString("method")) || answer.getInt("got") != 5 || !getPackageName().equals(answer.getString("caller"))
                    || made == null || !made.toString().endsWith("/x/9") || updated != 1 || deleted != 3 || !"vnd.android.cursor.dir/megler.rows".equals(type)) {
                fail("provider: call " + answer + ", insert " + made + ", update " + updated + ", delete " + deleted + ", type " + type); return;
            }
            Log.i(TAG, "provider: ok, rows of every type and the caller, a call, an insert, an update, a delete and a type");
            String why = files();
            if (why == null) why = observers(rows, v);
            if (why == null && flag("gms-behind")) why = behind(b);
            if (why == null && flag("gms-ends")) why = again(b, token, theirs, rows);
            if (why == null && (flag("gms-sleeps") || flag("gms-stuck"))) why = asleep(b, token, flag("gms-stuck"));
            if (why == null && flag("gms-sleeps")) why = anotherChannel();
            if (why == null && flag("gms-sleeps")) why = asleep(next, token, false);
            if (why != null) { fail(why); return; }
            Log.i(TAG, "PASS");
        } catch (Throwable t) {
            Log.e(TAG, "FAIL " + t, t);
        }
    }
}

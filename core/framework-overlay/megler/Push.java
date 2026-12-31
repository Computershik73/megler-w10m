// Megler: the messages Google sends an app (Firebase Cloud Messaging) that the shell took in for it.
//
// On Android Google Play services hold one connection for all apps and give a message to the app it is for, whether that runs or
// not. Here they live in each app's process, so an app hears of its messages while it runs and no other holds the
// connection. Where the shell has a program of its own that holds it for all (BlackBerry 10's megler-push,
// docs/PUSH-BB10.md), that program writes each message into the app's folder, <the services' shared folder>/push/<package>/,
// a file each, and the shell says MARKER to the app: as it runs (megler_start_activity), or as what it is started for, out of
// sight (MEGLER_BACKGROUND_PREFIX; megler.AppRunner).
//
// Each is broadcast to the app's receivers as Google Play services broadcast it: com.google.android.c2dm.intent.RECEIVE to its
// package, in order, one after the other, with the message's values as the intent's extras. What the app makes of it -- a
// notification, a look at its server -- is its own.
//
// An app started for its messages alone ends when it has nothing left to do: 45 seconds after the last of them, two minutes
// where a service it started runs, four where one is in the foreground (the flag push-soon, the tests': five
// seconds with nothing to do). The user may open it meanwhile: the shell ends this
// process first.
package megler;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;

public final class Push {
    private Push() {}
    private static final String TAG = "MeglerPush";
    /** What the shell says to an app that has messages. */
    static final String MARKER = "megler.Push:";
    private static final String RECEIVE = "com.google.android.c2dm.intent.RECEIVE";
    private static final long QUIET_MS = 45000, STARTED_MS = 120000, FOREGROUND_MS = 240000, LOOK_MS = 5000;

    private static boolean sReading, sAgain, sWatched;
    private static volatile long sLast;
    private static volatile boolean sAlone;

    /** What the process was started for, before anything of the app's runs. */
    static void begins(String request) { sAlone = request != null && request.startsWith(AppRunner.BACKGROUND + MARKER); }
    /** Whether this process was started for its messages alone. */
    static boolean alone() { return sAlone; }

    static boolean requested(String request) {
        if (request == null || !request.startsWith(MARKER)) return false;
        sLast = SystemClock.elapsedRealtime();
        if (sAlone && !sWatched) {
            sWatched = true;
            new Handler(Looper.getMainLooper()).postDelayed(Push::look, LOOK_MS);
        }
        synchronized (Push.class) {
            if (sReading) { sAgain = true; return true; }
            sReading = true;
        }
        Thread t = new Thread(Push::read, "megler-push");
        t.setDaemon(true);
        t.start();
        return true;
    }

    private static void read() {
        for (;;) {
            try { all(new File(MicroG.SHARED + "/push/" + Native.packageName())); }
            catch (Throwable t) { Log.w(TAG, "the app's messages could not be read: " + t); }
            synchronized (Push.class) {
                if (!sAgain) { sReading = false; return; }
                sAgain = false;
            }
        }
    }

    private static void all(File folder) {
        String[] names = folder.list();
        if (names == null) return;
        Arrays.sort(names);                                     // (a message's name begins with its second)
        int n = 0;
        long oldest = 0;
        for (String name : names) {
            if (name.indexOf('.') >= 0) continue;               // (one that is being written)
            File f = new File(folder, name);
            Intent i;
            try { i = intent(f); }
            catch (Exception e) { Log.w(TAG, "a message that is none: " + e); i = null; }
            if (!f.delete() && f.exists()) { Log.w(TAG, "a message that cannot be taken: it is left"); continue; }
            if (i == null) continue;
            n++;
            long sent = i.getLongExtra("google.sent_time", 0);
            if (sent > 0 && (oldest == 0 || sent < oldest)) oldest = sent;
            broadcast(i);
        }
        if (n > 0) Log.i(TAG, n + " message" + (n == 1 ? "" : "s") + " of Google's for the app" + (oldest > 0 ? ", the oldest sent " + (System.currentTimeMillis() - oldest) / 1000 + " s ago" : ""));
    }

    /** A message's file: a line for each extra, its kind (s a string, i an int, l a long, b bytes in hex), its name, a tab and its value, whose line ends, tabs and backslashes are escaped. */
    static Intent intent(File f) throws java.io.IOException {
        Intent i = new Intent(RECEIVE).setPackage(Native.packageName());
        i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            for (String line; (line = r.readLine()) != null; ) {
                int tab = line.indexOf('\t');
                if (tab < 2) continue;
                String key = line.substring(1, tab), value = line.substring(tab + 1);
                switch (line.charAt(0)) {
                    case 's': i.putExtra(key, plain(value)); break;
                    case 'i': i.putExtra(key, (int) Long.parseLong(value)); break;
                    case 'l': i.putExtra(key, Long.parseLong(value)); break;
                    case 'b': i.putExtra(key, bytes(value)); break;
                    default: break;
                }
            }
        }
        return i.hasExtra("from") ? i : null;
    }

    private static String plain(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder(s.length());
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c != '\\' || k + 1 == s.length()) { b.append(c); continue; }
            c = s.charAt(++k);
            b.append(c == 'n' ? '\n' : c == 'r' ? '\r' : c == 't' ? '\t' : c == '0' ? '\0' : c);
        }
        return b.toString();
    }

    private static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int k = 0; k < b.length; k++) b[k] = (byte) Integer.parseInt(hex.substring(2 * k, 2 * k + 2), 16);
        return b;
    }

    private static void broadcast(final Intent i) {
        final Context app = AppRunner.application();
        if (app == null) return;
        Broadcasts.sendOrdered(app, i, null, new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent done) {
                sLast = SystemClock.elapsedRealtime();
                // (As Google Play services have it: -1, its receiver took the message; 0, the app has none for it.)
                if (getResultCode() != -1) Log.i(TAG, "a message that none of the app's receivers took (result " + getResultCode() + ")");
            }
        }, null, 0, null, null);
    }

    /** On the main thread, every few seconds of a process that runs for its messages alone: whether it is over. */
    private static void look() {
        final long quiet = SystemClock.elapsedRealtime() - sLast;
        final int services = Services.importance();
        final long most = services <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE ? FOREGROUND_MS
            : services <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE ? STARTED_MS : Native.flag("push-soon") ? LOOK_MS : QUIET_MS;
        if (quiet < most || Ipc.served()) {
            new Handler(Looper.getMainLooper()).postDelayed(Push::look, LOOK_MS);
            return;
        }
        Log.i(TAG, "started for its messages, and quiet for " + quiet / 1000 + " s" + (most <= QUIET_MS ? "" : " but for its services") + ": the process ends");
        Processes.finished();
    }
}

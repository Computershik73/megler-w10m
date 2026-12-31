// Megler: the app's task as Android's system keeps it when it ends the app's process out of the user's sight: the pages that
// were on the stack, each with the state it saved as it stopped (Activity.onSaveInstanceState), so that the app comes back on
// the page it was on, with what was typed into it, and Back leads to the ones under it.
//
// Why. Windows ends an app it has suspended when it wants the memory, as Android ends a process of the background's. On Android
// the user does not notice: the activities live on in the system's activity manager (ActivityRecord, its saved state its
// `icicle`), and as the user comes back to the app -- by its icon as well as by the list of recent ones, which both bring the
// task it has to the front -- the process is started again and the activity on top made from its state; one below it is made
// when the user goes back to it, no sooner. Here the task went with the process, and the app began at its first page. Of 330
// starts in the logs users sent, 28 came after Windows had ended the app so.
//
// How. As the app goes out of sight its activities stop and save their states (AppRunner.hostPaused, Activity.meglerStop), and
// the stack is written into a file of the app's own data (keep), anew should the app change its stack while nobody sees it. In
// front again, the file goes (drop): what it had is no longer how the app is. The shell says at the next start whether Windows
// had ended the app while it was suspended (megler_run_config.ended_unseen: ApplicationExecutionState.Terminated); then the
// task is taken up (take). One the user closed, or that the phone was restarted under, begins at its first page, as on Android,
// where the user takes a task off the list and a restart leaves no state.
//
// An app that ended its process itself while nobody saw it (Runtime.exit, Process.killProcess) comes back so too: to Android's system a
// process that is gone is one that is gone. And one that ended there for an exception nothing caught, without the page that was on top,
// which Android finishes as the app crashes (Task.finishTopCrashedActivityLocked). The file has a mark for each (ended); Windows says
// of both what it says after a restart of the phone, so they count until that alone. (A fault of its native code leaves no mark: such an
// app begins at its first page.)
//
// What comes back, as ActivityRecord.handleAppDied decides it: the app's own activities whose state is had, or whose manifest
// says it is not needed (android:stateNotNeeded); not one that is finishing, or that keeps no history, which went as it was left.
// Pages of Google Play services', of Megler's or of Windows' over them do not come back: who waits for a result of one hears
// RESULT_CANCELED, as of an activity whose process died with no state. A result another app's activity is to give is waited for
// again (megler.AppResults).
//
// The pages below the one that is made stand in the stack as Page, an Activity that is no page of the app's: it knows its component,
// its intent, who started it and for what, and nothing of it runs. AppRunner.ensureConfiguration, which every activity that comes
// back to the front goes through, makes the app's activity in its place (AppRunner.comeBack).
//
// A page that fails as it is made from its state would end the app before the user sees it. Then the app is started again, from its
// first page (failed; run/mg_run.c for a fault of its native code): it is never worse off than it was without this.
//
// And so where its pages finish by themselves as they come back, the user not having touched anything (gone): one that had what it shows
// in the process' memory alone finds nothing and goes. Facebook's sign-in does (its FbCdsBottomSheetFragment, 0.1.0.1058): it was the only
// page of the task, and Facebook, opened, was gone again after eight seconds, "status 0".
package megler;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.util.Log;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;

public final class KeptTask {
    private KeptTask() {}
    private static final String TAG = "Megler";
    private static final int MAGIC = 0x4D67546B, VERSION = 2;
    /* What the task waits for (the file's byte after those two): the system's end of the app out of sight; the start that comes at once (keepForRestart); any, the app having ended itself, or for an exception. */
    private static final int BY_SYSTEM = 0, AT_ONCE = 1, BY_ITSELF = 2, BY_EXCEPTION = 3, MARK_AT = 8;
    /* The most a page's state may take. (Android carries all of an app's in calls of a megabyte at most, and ends an app whose state is larger.) */
    private static final int MOST = 4 << 20;

    /** A page of the task that is not made yet, or not made any more: in the stack for it until it comes to the front. */
    static final class Page extends Activity {
        private final Kept mKept;
        private Intent mAsked;
        private Page(Kept k, Activity caller) {
            mKept = k;
            meglerStandsFor(k.component, caller, k.request, k.referrer.isEmpty() ? null : k.referrer);
        }
        /** The result of one it had started, which finished before it was made: given to its activity as that is made. */
        void result(int request, int code, Intent data) { mKept.results.add(new Result(request, code, data == null ? null : Flat.kept(data))); }
        @Override public String getPackageName() { return Native.packageName(); }
        /** Started with others over it, and not come to the front since: made then as any is that was started (AppRunner.startActivities). */
        boolean neverMade() { return mNew; }
        private boolean mNew;
        /** The class of the activity it stands for: an alias's is its target's. */
        String real() {
            final Manifest.Component c = meglerInfo();
            return "activity-alias".equals(c.kind) && c.parentActivity != null ? c.parentActivity : c.name;
        }
        @Override public Intent getIntent() {
            if (mAsked == null) {
                mAsked = Flat.intent(mKept.intent, AppRunner.classLoader());
                if (mAsked == null) mAsked = new Intent();
                if (mAsked.getComponent() == null) mAsked.setComponent(new ComponentName(Native.packageName(), meglerInfo().name));
            }
            return mAsked;
        }
        /** The state its activity saved, its objects made by `l`'s classes; null where it needs none. */
        Bundle state(ClassLoader l) {
            if (mKept.state == null) return null;
            final Bundle b = Flat.state(mKept.state, l);
            if (b != null) b.setClassLoader(l);
            return b;
        }
        /**
         * What the activity made in its place, `a`, is still to be told, before it resumes: the fragments' requests are its own again, the results that wait for it are given, and another app's is
         * waited for (megler.AppResults).
         */
        void handOver(Activity a) {
            a.meglerSetFragmentRequests(mKept.requests, mKept.whos);
            for (Result r : mKept.results) a.meglerActivityResult(r.request, r.code, r.data == null ? null : Flat.intent(r.data, a.getClass().getClassLoader()));
            if (!mKept.awaitedFile.isEmpty()) AppResults.awaitAgain(a, mKept.awaited, mKept.awaitedFile, mKept.awaitedWhat);
            if (mKept.asked) AppResults.requested(real());
        }
        /* (None of it runs: nothing the app or the system tells its activities is for it.) */
        @Override public void onTrimMemory(int level) { }
        @Override public void onLowMemory() { }
        @Override public void onConfigurationChanged(android.content.res.Configuration c) { }
    }

    /* megler.h's MEGLER_ENDED_*: what the shell says of the app's last end. */
    private static final int UNSEEN = 2, BY_USER = 3;
    /** An activity of the app's own started with others over it (AppRunner.startActivities), in the stack until its user comes back to it. */
    static Page page(Manifest.Component c, Intent i) {
        final Kept k = new Kept();
        k.component = c;
        k.caller = k.request = k.awaited = -1;
        k.referrer = k.awaitedFile = k.awaitedWhat = "";
        k.intent = Flat.kept(i);
        k.requests = new int[0];
        k.whos = new String[0];
        final Page p = new Page(k, null);
        p.mAsked = i;
        p.mNew = true;
        return p;
    }
    private static File file() { return new File(android.content.pm.ApplicationInfo.self().dataDir, ".megler-task"); }
    /* What this Megler and this app are: a task another one wrote is not taken up. */
    private static String made() {
        final File apk = new File(android.content.pm.ApplicationInfo.self().sourceDir);
        return Native.meglerIs() + " " + Manifest.versionCode + " " + apk.length() + " " + apk.lastModified();
    }

    /* Whether there may be such a file: one of an earlier run too, which a start in the background leaves for the user's. */
    private static boolean sKept = true;
    /* Set while the file is to be written on the main loop's next turn (again). */
    private static boolean sAgain;

    /** The stack has changed while nobody sees the app: written again. Main thread. */
    static void again() {
        if (sAgain) return;
        sAgain = true;
        AppRunner.handler().post(() -> {
            sAgain = false;
            if (AppRunner.pausedByHost()) keep();
        });
    }

    /** The app is out of sight and its activities have stopped: what of its task comes back is written. Main thread. */
    static void keep() {
        if (!Native.keepsTasks()) return;
        sComes = false;
        sBackAt = 0;
        sCameAt = 0;
        Native.comesBack(false);
        write(BY_SYSTEM);
    }

    /**
     * The app's process ends by its own code, or for an exception nothing caught. Out of sight its task is still the user's to come back to, whatever Windows says of such an end (it says the same after a
     * restart of the phone). The thread that ends it, or that the exception ended.
     */
    static void ended(boolean exception) {
        if (!sKept || !AppRunner.pausedByHost()) return;
        final File f = file();
        if (!f.isFile()) return;
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "rw")) {
            r.seek(MARK_AT);
            r.writeByte(exception ? BY_EXCEPTION : BY_ITSELF);
            Log.i(TAG, exception ? "the app ends for an exception while nobody sees it: it comes back on the page under the one it was on" : "the app ends its process while nobody sees it: it comes back on the page it was on");
        } catch (IOException e) {
            Log.w(TAG, "the task cannot be marked: the app comes back on its first page", e);
        }
    }
    /* When the phone was started, by the clock: a minute more or less is the same start (the clock is set by the network). */
    private static long startedAt() { return System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime(); }

    /**
     * The app's process ends by its own hand while a page of it is in front, and the app is started again at once for those under it (megler.Restarts): what has a state of them is written, the one in
     * front having none. The thread that ends it.
     */
    static void keepForRestart() { if (Native.keepsTasks()) write(AT_ONCE); }

    private static void write(int waitsFor) {
        final long t = System.nanoTime();
        try {
            final ArrayList<Activity> kept = new ArrayList<>();
            final java.util.IdentityHashMap<Activity, ArrayList<Integer>> canceled = new java.util.IdentityHashMap<>();
            for (int k = 0; k < AppRunner.stackSize(); k++) {
                final Activity a = AppRunner.activityAt(k);
                if (a.isFinishing()) continue;
                final Manifest.Component c = a.meglerInfo();
                if (c != null && Manifest.activity(c.name) == c && !a.meglerNoHistory()
                    && (a instanceof Page || a.meglerSavedState() != null || (c.flags & ActivityInfo.FLAG_STATE_NOT_NEEDED) != 0)) kept.add(a);
                else cancel(canceled, a.meglerCaller(), a.meglerRequestCode());
            }
            for (Pickers.Asked p : Pickers.askedBy()) cancel(canceled, p.caller, p.request);
            AppRunner.windowsPageAskedBy((a, request) -> cancel(canceled, a, request));
            if (kept.isEmpty()) {
                drop();
                return;
            }
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream(16384);
            final DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeByte(waitsFor);
            out.writeLong(startedAt());
            out.writeUTF(made());
            out.writeInt(kept.size());
            for (Activity a : kept) write(out, a, kept.indexOf(a.meglerCaller()), canceled.get(a));
            out.flush();
            final File f = file(), tmp = new File(f.getPath() + ".new");
            try (FileOutputStream o = new FileOutputStream(tmp)) { bytes.writeTo(o); }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                throw new IOException("it could not be put in place");
            }
            sKept = true;
            Log.i(TAG, "the task is kept: " + kept.size() + (kept.size() == 1 ? " page, " : " pages, the one on top ") + nameOf(kept.get(kept.size() - 1)) + ", " + bytes.size() / 1024 + " KB in "
                + (System.nanoTime() - t) / 1000000 + " ms");
        } catch (Processes.Exited e) {
            throw e;
        } catch (IOException | RuntimeException | StackOverflowError e) {
            // (an object of the app's that throws as it is written, a disk that is full)
            Log.w(TAG, "the task is not kept: should the system end the app now, it comes back on its first page", e);
            drop();
        }
    }

    private static void cancel(java.util.IdentityHashMap<Activity, ArrayList<Integer>> of, Activity caller, int request) {
        if (caller == null || request < 0 || Activity.meglerOwnRequest(request)) return;
        ArrayList<Integer> l = of.get(caller);
        if (l == null) of.put(caller, l = new ArrayList<>());
        l.add(request);
    }

    private static void write(DataOutputStream out, Activity a, int caller, ArrayList<Integer> canceled) throws IOException {
        final Kept page = a instanceof Page ? ((Page) a).mKept : null;
        final String referrer = page != null ? page.referrer : a.meglerReferrer();
        out.writeUTF(a.meglerInfo().name);
        out.writeInt(caller);
        out.writeInt(caller < 0 ? -1 : a.meglerRequestCode());
        out.writeUTF(referrer != null ? referrer : "");
        put(out, page != null ? page.intent : Flat.kept(a.meglerStartedWith()));
        final byte[] state = page != null ? page.state : a.meglerSavedState() != null ? Flat.state(a.meglerSavedState()) : null;
        if (state != null && state.length > MOST) throw new IOException("the state of " + nameOf(a) + " is " + (state.length >> 10) + " KB");
        put(out, state);
        final ArrayList<Result> results = new ArrayList<>();
        if (page != null) results.addAll(page.results);
        else for (Object[] r : a.meglerAwaitedResults()) results.add(new Result((Integer) r[0], (Integer) r[1], r[2] == null ? null : Flat.kept((Intent) r[2])));
        if (canceled != null) for (int r : canceled) results.add(new Result(r, Activity.RESULT_CANCELED, null));
        out.writeInt(results.size());
        for (Result r : results) {
            out.writeInt(r.request);
            out.writeInt(r.code);
            put(out, r.data);
        }
        final int[] requests = page != null ? page.requests : a.meglerFragmentRequests();
        final String[] whos = page != null ? page.whos : a.meglerFragmentNames(requests);
        out.writeInt(requests.length);
        for (int k = 0; k < requests.length; k++) {
            out.writeInt(requests[k]);
            out.writeUTF(whos[k]);
        }
        final AppResults.Awaiting w = page != null ? null : AppResults.awaitedBy(a);
        out.writeInt(page != null ? page.awaited : w != null ? w.request : -1);
        out.writeUTF(page != null ? page.awaitedFile : w != null ? w.file : "");
        out.writeUTF(page != null ? page.awaitedWhat : w != null ? w.what : "");
        out.writeBoolean(page != null ? page.asked : AppResults.isRequested(a));
    }
    private static void put(DataOutputStream out, byte[] b) throws IOException {
        out.writeInt(b == null ? -1 : b.length);
        if (b != null) out.write(b);
    }
    private static byte[] get(DataInputStream in) throws IOException {
        final int n = in.readInt();
        if (n < 0) return null;
        if (n > in.available()) throw new IOException("it is cut short");
        final byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }

    /** The class an activity of the stack is of: for a page that stands in for one, that one's. */
    static String nameOf(Activity a) { return a instanceof Page ? ((Page) a).real() : a.getClass().getName(); }

    /** The app is in front again, or ends: what was kept of it is no longer how it is. */
    static void drop() {
        if (!sKept) return;
        sKept = false;
        file().delete();
    }

    /* A result that waits for a page: of an activity that does not come back, RESULT_CANCELED, as of one whose process died with no state. */
    private static final class Result {
        final int request, code;
        final byte[] data;
        Result(int request, int code, byte[] data) { this.request = request; this.code = code; this.data = data; }
    }
    /* A page as the file has it. */
    private static final class Kept {
        Manifest.Component component;
        int caller, request, awaited;
        String referrer, awaitedFile, awaitedWhat;
        boolean asked;                  /* another app asked for it and waits for its result (megler.AppResults) */
        byte[] intent, state;
        final ArrayList<Result> results = new ArrayList<>();
        int[] requests;
        String[] whos;
    }
    private static Kept read(DataInputStream in) throws IOException {
        final Kept k = new Kept();
        final String name = in.readUTF();
        k.component = Manifest.activity(name);
        if (k.component == null) throw new IOException("the app has no activity " + name);
        k.caller = in.readInt();
        k.request = in.readInt();
        k.referrer = in.readUTF();
        k.intent = get(in);
        k.state = get(in);
        for (int n = in.readInt(); n > 0; n--) k.results.add(new Result(in.readInt(), in.readInt(), get(in)));
        k.requests = new int[in.readInt()];
        k.whos = new String[k.requests.length];
        for (int i = 0; i < k.requests.length; i++) {
            k.requests[i] = in.readInt();
            k.whos[i] = in.readUTF();
        }
        k.awaited = in.readInt();
        k.awaitedFile = in.readUTF();
        k.awaitedWhat = in.readUTF();
        k.asked = in.readBoolean();
        return k;
    }

    /** What is kept of the app's task: read by AppRunner.run before any of the app's code, its pages made as the stack is put back. */
    static final class Task {
        private final ArrayList<Kept> kept = new ArrayList<>();
        /* The one on top goes, as Android finishes it as the app crashes: who waits for its result hears RESULT_CANCELED (Activity.finish's, no result set). */
        void crashed() {
            final Kept top = kept.remove(kept.size() - 1);
            if (top.caller >= 0 && top.request >= 0 && !Activity.meglerOwnRequest(top.request)) kept.get(top.caller).results.add(new Result(top.request, Activity.RESULT_CANCELED, null));
        }
        /** The activity on top, which names the process the app runs as. */
        Manifest.Component top() { return kept.get(kept.size() - 1).component; }
        /** Its pages, the lowest first. */
        ArrayList<Page> pages() {
            final ArrayList<Page> l = new ArrayList<>();
            for (Kept k : kept) l.add(new Page(k, k.caller >= 0 && k.caller < l.size() ? l.get(k.caller) : null));
            return l;
        }
    }

    /**
     * The task as it was kept, for a start after the system had ended the app out of sight, or it itself there (ended), or one the app is started again for (`atOnce`, keepForRestart); null for any other
     * start, for one another Megler or another build of the app wrote, and for one that cannot be read. It is taken: the file goes either way.
     */
    static Task take(boolean atOnce) {
        final File f = file();
        if (!f.isFile()) return null;
        byte[] all = null;
        final int how = Native.howItEnded();
        if (Native.keepsTasks() && (atOnce || how != BY_USER)) try (FileInputStream in = new FileInputStream(f)) {
            final byte[] b = new byte[(int) f.length()];
            new DataInputStream(in).readFully(b);
            all = b;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "the task that was kept cannot be read: " + e);
        }
        f.delete();
        if (all == null) return null;
        try {
            final DataInputStream in = new DataInputStream(new ByteArrayInputStream(all));
            if (in.readInt() != MAGIC || in.readInt() != VERSION) return null;
            final int waitsFor = in.readByte();
            final boolean sameStart = Math.abs(in.readLong() - startedAt()) < 60_000;
            if (atOnce ? waitsFor != AT_ONCE : waitsFor == BY_ITSELF || waitsFor == BY_EXCEPTION ? !sameStart && how != UNSEEN : waitsFor != BY_SYSTEM || how != UNSEEN) return null;
            if (!in.readUTF().equals(made())) {
                Log.i(TAG, "the task that was kept is another build's of the app or of Megler: the app starts at its first page");
                return null;
            }
            final Task t = new Task();
            for (int n = in.readInt(); n > 0; n--) t.kept.add(read(in));
            if (waitsFor == BY_EXCEPTION && !t.kept.isEmpty()) t.crashed();
            if (t.kept.isEmpty()) return null;
            Log.i(TAG, (atOnce ? "the app is started again: it comes back on " : waitsFor == BY_ITSELF ? "the app had ended itself out of sight: it comes back on "
                : waitsFor == BY_EXCEPTION ? "the app had ended for an exception out of sight: it comes back on " : "the system had ended the app out of sight: it comes back on ") + t.top().name
                + (t.kept.size() > 1 ? ", with " + (t.kept.size() - 1) + " under it" : ""));
            return t;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "the task that was kept cannot be read: " + e);
            return null;
        }
    }

    /* The app is being brought back; and when that was done (SystemClock.uptimeMillis), 0: it was not. */
    private static volatile boolean sComes;
    private static volatile long sBackAt;
    /** The app is brought back from here on, its pages in the stack; and it is done, the page it was on made (a turn of the main loop later, what that one posted having run). */
    static void begins() {
        sComes = true;
        sCameAt = android.os.SystemClock.uptimeMillis();
        Native.comesBack(true);
    }
    static void done() {
        AppRunner.handler().post(() -> {
            if (!sComes) return;
            sBackAt = android.os.SystemClock.uptimeMillis();
            sComes = false;
            AppRunner.handler().postDelayed(() -> { if (sBackAt != 0) { sBackAt = 0; Native.comesBack(false); } }, SURE_MS);
        });
    }
    /* So long after it was brought back the app is taken for one that stands. */
    private static final long SURE_MS = 10_000;
    /* When it was brought back last, not out of sight since; 0: it was not. */
    private static long sCameAt;
    private static final long GONE_MS = 60_000;
    /** The app ends, no page of it being left: whether those that came back went by themselves, no touch and no key since, in front, within a minute. Main thread. */
    static boolean gone() {
        final long at = sCameAt;
        sCameAt = 0;
        if (at == 0 || AppRunner.pausedByHost() || PhoneSettings.lastInput() >= at || android.os.SystemClock.uptimeMillis() - at > GONE_MS) return false;
        Log.w(TAG, "the pages the app came back on have finished by themselves, and nothing is left of it: it is started again, from its first page");
        return true;
    }
    /** Whether an exception that ends the app now is one of a page made from its state: while the app is brought back, or within ten seconds of it, and before it was out of sight again. */
    static boolean failed() {
        if (!sComes && sBackAt == 0) return false;
        sComes = false;
        sBackAt = 0;
        Log.w(TAG, "the app ends as it comes back on the page it was on: it is started again, from its first page");
        return true;
    }
}

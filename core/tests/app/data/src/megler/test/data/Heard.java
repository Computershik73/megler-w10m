package megler.test.data;

import android.app.Activity;
import android.content.AsyncQueryHandler;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.OrientationEventListener;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** What is told later and elsewhere: how the phone is held, what is done to files, what a provider answers to what was asked on a thread of its own. */
final class Heard {
    private Heard() {}
    private static OrientationEventListener sHeld;
    private static FileObserver sFiles;

    static void start(Activity a) {
        final Handler h = new Handler(Looper.getMainLooper());
        final StringBuilder bad = new StringBuilder();
        /* The stand-in's accelerometer reads as a phone held 27 degrees to the right. */
        final List<String> held = new ArrayList<>();
        sHeld = new OrientationEventListener(a) {
            @Override public void onOrientationChanged(int degrees) { held.add(degrees + (Looper.myLooper() == Looper.getMainLooper() ? "" : " elsewhere")); }
        };
        final boolean can = sHeld.canDetectOrientation();
        sHeld.enable();
        sHeld.enable();

        final File dir = new File(a.getCacheDir(), "watched");
        dir.mkdirs();
        final List<String> files = new ArrayList<>();
        sFiles = new FileObserver(dir, FileObserver.CREATE | FileObserver.CLOSE_WRITE | FileObserver.MOVED_FROM | FileObserver.MOVED_TO | FileObserver.DELETE) {
            @Override public void onEvent(int what, String name) { synchronized (files) { files.add((what & FileObserver.ALL_EVENTS) + " " + name + " " + Thread.currentThread().getName()); } }
        };
        sFiles.startWatching();
        final File one = new File(dir, "one.txt"), two = new File(dir, "\u0434\u0432\u0430.txt");
        try (FileOutputStream o = new FileOutputStream(one)) { o.write(1); } catch (java.io.IOException e) { bad.append(e); }
        one.renameTo(two);
        two.delete();

        final List<String> answers = new ArrayList<>();
        final AsyncQueryHandler q = new AsyncQueryHandler(a.getContentResolver()) {
            private void add(String s) { answers.add(s + (Looper.myLooper() == Looper.getMainLooper() ? "" : " elsewhere")); }
            @Override protected void onQueryComplete(int token, Object cookie, Cursor c) { String s = token + " " + cookie; if (c != null) { while (c.moveToNext()) s += " " + c.getString(0); c.close(); } else s += " nothing"; add(s); }
            @Override protected void onInsertComplete(int token, Object cookie, Uri uri) { add(token + " " + cookie + " " + uri); }
            @Override protected void onUpdateComplete(int token, Object cookie, int n) { add(token + " " + cookie + " updated " + n); }
            @Override protected void onDeleteComplete(int token, Object cookie, int n) { add(token + " " + cookie + " deleted " + n); }
        };
        final Uri rows = Uri.parse("content://megler.test.sync/rows");
        final ContentValues v = new ContentValues();
        v.put("name", "new");
        q.startQuery(7, "a", rows, new String[] { "name" }, "name <> ?", new String[] { "x" }, null);
        q.startInsert(8, "b", rows, v);
        q.startUpdate(9, "c", rows, v, null, null);
        q.startDelete(10, "d", rows, null, null);
        q.startQuery(11, "e", Uri.parse("content://megler.test.sync/none"), null, null, null, null);
        q.startQuery(12, "f", Uri.parse("content://megler.test.nobody/none"), null, null, null, null);

        final String wanted = "[256 one.txt FileObserver, 8 one.txt FileObserver, 64 one.txt FileObserver, 128 \u0434\u0432\u0430.txt FileObserver, 512 \u0434\u0432\u0430.txt FileObserver, 0 null FileObserver]";
        final long give = System.nanoTime() + 60000000000L;
        h.post(new Runnable() {
            private int mAfter;
            @Override public void run() {
                final int n;
                synchronized (files) { n = files.size(); }
                if ((held.isEmpty() || n < 5 || answers.size() < 6) && System.nanoTime() < give) { h.postDelayed(this, 50); return; }
                if (mAfter == 0) {
                    /* Nobody listens any more: what is done now is not told. (That the watch has ended is, as on Android: Linux' IN_IGNORED.) */
                    sHeld.disable();
                    sFiles.stopWatching();
                    try (FileOutputStream o = new FileOutputStream(one)) { o.write(1); } catch (java.io.IOException e) { bad.append(e); }
                    one.delete();
                }
                if (mAfter++ < 6) { h.postDelayed(this, 50); return; }
                Animations.is(bad, "how it is held", "true [27]", can + " " + held);
                synchronized (files) { Animations.is(bad, "what was done to files", wanted, files); }
                Animations.is(bad, "what the provider answered", "[7 a one two AsyncQueryWorker, 8 b content://megler.test.sync/rows/new, 9 c updated 3, 10 d deleted 4, 11 e nothing, 12 f nothing]", answers);
                Log.i("DataTest", bad.length() == 0 ? "heard-of ok" : "heard-of FAILED: " + bad);
                sHeld = null;
                sFiles = null;
                dir.delete();
                Covers.start(a, () -> Heed.start(a, () -> { Players.start(a); Notices.start(a); }));
            }
        });
    }
}

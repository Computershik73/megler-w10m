package megler.test.stack;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.TaskStackBuilder;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayList;

/**
 * The scenes: each a few steps, a step done on the page that is in front once the app has come to rest there, and at its end what was called on the pages it names held against what Android 14 calls
 * (ActivityRecord, ActivityStarter, Task and ActivityThread of its source). Every scene begins and ends with Home in front.
 */
final class Scenes {
    private Scenes() {}
    interface Step { void on(Page p) throws Exception; }
    private static final class Scene {
        final String name;
        final ArrayList<Class<?>> on = new ArrayList<>();
        final ArrayList<Step> steps = new ArrayList<>();
        final ArrayList<String[]> wants = new ArrayList<>();
        Scene(String name) { this.name = name; }
        /** Once `page` is in front. */
        Scene on(Class<?> page, Step s) { on.add(page); steps.add(s); return this; }
        /** What is called on `page` from the scene's begin to its end, or from the last "|" on where it begins with one. */
        Scene wants(Class<?> page, String calls) { wants.add(new String[] { page.getSimpleName(), calls }); return this; }
    }

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static final ArrayList<String[]> sSaid = new ArrayList<>();
    private static final ArrayList<Scene> sScenes = new ArrayList<>();
    private static Page sFront;
    private static long sLast, sSince;
    private static int sScene = -1, sStep, sFailed;
    /* What a step found out, asked for at the scene's end. */
    private static String sFound = "";

    static void said(String page, String what) {
        Log.i("StackTest", "  " + page + "." + what);
        sSaid.add(new String[] { page, what });
        sLast = SystemClock.uptimeMillis();
    }
    static void front(Page p) {
        sFront = p;
        if (sScene >= 0) return;
        sScene = 0;
        write();
        begin();
        sHandler.post(LOOK);
    }
    private static void begin() {
        sStep = 0;
        sFound = "";
        sSaid.clear();
        sSince = SystemClock.uptimeMillis();
        if (sScene < sScenes.size()) Log.i("StackTest", "scene " + sScenes.get(sScene).name);
    }

    /* Every 50 ms: the next step once the page it is for is in front and nothing has been called for 400 ms. */
    private static final Runnable LOOK = new Runnable() {
        @Override public void run() {
            final long now = SystemClock.uptimeMillis();
            final Scene s = sScenes.get(sScene);
            final Class<?> on = sStep < s.steps.size() ? s.on.get(sStep) : Home.class;
            if (sFront != null && sFront.resumed && sFront.getClass() == on && now - sLast >= 400) {
                sSince = now;
                if (sStep < s.steps.size()) {
                    try { s.steps.get(sStep++).on(sFront); }
                    catch (Exception e) { fail(s, "step " + sStep + ": " + e); }
                    sLast = now;
                } else {
                    end(s);
                }
            } else if (now - sSince > 30_000) {
                // (The next scene begins on a Home of its own.)
                fail(s, "step " + sStep + " waits for " + on.getSimpleName() + ", in front is " + (sFront == null ? null : sFront.name));
                sScene++;
                begin();
                sFront.startActivity(new Intent(sFront, Home.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                sFront = null;
            }
            if (sScene < sScenes.size()) sHandler.postDelayed(this, 50);
            else Log.i("StackTest", "done failed=" + sFailed);
        }
    };
    private static void fail(Scene s, String why) {
        sFailed++;
        Log.i("StackTest", s.name + " failed: " + why);
    }
    private static void end(Scene s) {
        boolean ok = true;
        for (String[] w : s.wants) {
            final StringBuilder b = new StringBuilder();
            for (String[] c : sSaid) if (c[0].equals(w[0])) b.append(b.length() == 0 ? "" : ", ").append(c[1]);
            final String got = w[0].equals("found") ? sFound : b.toString();
            if (!got.equals(w[1])) {
                fail(s, w[0] + ": " + got + "; Android: " + w[1]);
                ok = false;
            }
        }
        if (ok) Log.i("StackTest", s.name + " ok");
        sScene++;
        begin();
    }
    private static Scene scene(String name) {
        final Scene s = new Scene(name);
        sScenes.add(s);
        return s;
    }
    /* What a step found out: compared at the end as a page's calls are. */
    private static final class found { }

    private static void write() {
        // The page asked answers, and finishes: heard after onRestart and onStart, as since Android 9.
        scene("answers")
            .on(Home.class, p -> p.ask(List.class, 1))
            .on(List.class, p -> { p.answer(3, "from the list"); p.finish(); })
            .wants(Home.class, "onPause, onStop, onRestart, onStart, result 1/3/from the list, onResume")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy");
        // It answers, opens the next page and finishes, as a sign-in does: the answer waits until the one that asked is in front.
        scene("answers-from-under")
            .on(Home.class, p -> p.ask(List.class, 2))
            .on(List.class, p -> { p.answer(Activity.RESULT_OK, "signed in"); p.open(Deep.class); p.finish(); })
            .on(Deep.class, p -> p.finish())
            .wants(Home.class, "onPause, onStop, onRestart, onStart, result 2/-1/signed in, onResume");
        // Those over one brought back are gone, and it hears so before the intent.
        scene("cleared")
            .on(Home.class, p -> p.ask(List.class, 4))
            .on(List.class, p -> p.ask(Deep.class, 5))
            .on(Deep.class, p -> { p.answer(Activity.RESULT_OK, "never heard"); p.startActivity(new Intent(p, Home.class).putExtra("word", "again").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)); })
            .wants(Home.class, "onPause, onStop, onRestart, onStart, result 4/0/null, onNewIntent again, onResume")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy");
        // finishActivity.
        scene("finished-by-its-asker")
            .on(Home.class, p -> p.ask(Clear.class, 6))
            .on(Clear.class, p -> { sHome.finishActivity(7); sHome.finishActivity(6); })
            .wants(Home.class, "onPause, result 6/0/null, onResume")
            .wants(Clear.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy");
        // The arrow of Item, over List: to Home, which takes the intent itself (singleTop).
        scene("up-over-two")
            .on(Home.class, p -> p.open(List.class))
            .on(List.class, p -> p.open(Item.class))
            .on(Item.class, p -> sFound = "goes up: " + p.onNavigateUp())
            .wants(Home.class, "onPause, onStop, onRestart, onStart, onNewIntent null, onResume")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy")
            .wants(found.class, "goes up: true");
        // Of launch mode standard: another of it in its place.
        scene("up-to-a-new-one")
            .on(Home.class, p -> p.open(Plain.class))
            .on(Plain.class, p -> { sPlain = p; p.open(List.class); })
            .on(List.class, p -> p.open(Deep.class))
            .on(Deep.class, p -> p.onNavigateUp())
            .on(Plain.class, p -> { sFound = "another: " + (p != sPlain) + ", the old one gone: " + sPlain.isDestroyed(); p.finish(); })
            .wants(found.class, "another: true, the old one gone: true")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, onResume");
        // Not in the stack: this one alone goes.
        scene("up-to-none")
            .on(Home.class, p -> p.open(List.class))
            .on(List.class, p -> p.open(Deep.class))
            .on(Deep.class, p -> sFound = "found: " + p.navigateUpTo(new Intent(p, Plain.class)))
            .on(List.class, p -> p.finish())
            .wants(found.class, "found: false")
            .wants(Plain.class, "");
        // Several at once: the last alone is made, each under it as its user comes back to it.
        scene("several")
            .on(Home.class, p -> p.startActivities(new Intent[] { new Intent(p, Plain.class), new Intent(p, List.class).putExtra("word", "kept"), new Intent(p, Deep.class) }))
            .on(Deep.class, p -> { sFound = calls("Plain") + calls("List") + "root " + p.isTaskRoot(); p.finish(); })
            .on(List.class, p -> { sFound += ", " + p.getIntent().getStringExtra("word") + ", " + calls("Plain"); p.finish(); })
            .on(Plain.class, p -> p.finish())
            .wants(found.class, "root false, kept, ")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy")
            .wants(Plain.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, onResume");
        // A notification's page with those that lead to it: the task begins again with them, and Back goes to the one above it, made then.
        scene("with-its-parents")
            .on(Home.class, p -> {
                sHome = p;
                TaskStackBuilder.create(p).addNextIntentWithParentStack(new Intent(p, Deep.class)).getPendingIntent(0, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE).send();
            })
            .on(Deep.class, p -> { sFound = calls("Plain") + "the old one gone: " + sHome.isDestroyed(); p.finish(); })
            .on(Plain.class, p -> p.finish())
            .wants(found.class, "the old one gone: true")
            .wants(Home.class, "onPause, onStop, onDestroy, onCreate, onStart, onResume");
        // Only where it is not this very page that is meant.
        scene("if-needed")
            .on(Home.class, p -> sFound = p.startActivityIfNeeded(new Intent(p, Home.class), 8) + " " + p.startActivityIfNeeded(new Intent(p, List.class), 9))
            .on(List.class, p -> p.finish())
            .wants(found.class, "false true")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, result 9/0/null, onResume");
        for (Scene s : sScenes) {
            final Step first = s.steps.get(0);
            s.steps.set(0, p -> { sHome = p; first.on(p); });
        }
    }
    private static Page sHome, sPlain;
    private static String calls(String page) {
        final StringBuilder b = new StringBuilder();
        for (String[] c : sSaid) if (c[0].equals(page)) b.append(page).append('.').append(c[1]).append(' ');
        return b.toString();
    }
}

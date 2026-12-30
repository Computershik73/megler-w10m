package megler.test.stack;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.PendingIntent;
import android.app.TaskStackBuilder;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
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
        // Made again twice while another covers it, as every page is when the theme changes: each time from a state of its own. (Android goes by way of onResume and onPause to its stop; here it stops right after it started.)
        scene("made-again-twice")
            .on(Home.class, p -> p.open(List.class))
            .on(List.class, p -> sHome.recreate())
            .on(List.class, p -> sLast2().recreate())
            .on(List.class, p -> p.finish())
            .wants(Home.class, "onPause, onStop, onDestroy, onCreate with a state, onStart, onStop, onDestroy, onCreate with a state, onStart, onStop, onRestart, onStart, onResume");
        // finishAffinity: all that go are finishing when it returns, for an app may end its process in the next line.
        scene("all-at-once")
            .on(Home.class, p -> p.open(Apart.class))
            .on(Apart.class, p -> { sPlain = p; p.open(Apart.class); })
            .on(Apart.class, p -> { p.finishAffinity(); sFound = "finishing: " + p.isFinishing() + " " + sPlain.isFinishing() + " " + sHome.isFinishing(); })
            .wants(found.class, "finishing: true true false")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, onResume");
        // One that finishes out of sight (run_stack hides the window): the one under it stays as it is until the app is seen again.
        scene("finishes-unseen")
            .on(Home.class, p -> p.open(List.class))
            .on(List.class, p -> p.open(Deep.class))
            .on(Deep.class, p -> { Log.i("StackTest", "to be hidden"); sHandler.postDelayed(p::finish, 3000); })
            .on(List.class, p -> p.finish())
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onRestart, onStart, onResume, onPause, onStop, onDestroy");
        // "Modify system settings": no until its user allows it on the page of Android's Settings for it, and what the apps share refused as Android refuses it; written then.
        scene("may-modify-settings")
            .on(Home.class, p -> {
                sFound = "may " + Settings.System.canWrite(p) + ", " + writes(p);
                p.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + p.getPackageName())));
                sHandler.postDelayed(() -> allowOnThePage(200), 300);
            })
            .on(Home.class, p -> sFound += "; then " + Settings.System.canWrite(p) + ", " + writes(p))
            .wants(found.class, "may false, rotation refused, brightness false; then true, rotation 0, brightness true 77")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, onResume");
        // "Display over other apps": no until its user allows it on the page of Android's Settings for it, of which a listener hears; then a service's window lies over a page that came after it and over that one's dialog, and
        // takes what is touched there, while Back is the page's (run_stack looks, taps and goes back).
        scene("over-everything")
            .on(Home.class, p -> {
                final Intent page = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + p.getPackageName()));
                sFound = "may " + Settings.canDrawOverlays(p) + " " + mode(p) + ", a page for it " + (p.getPackageManager().resolveActivity(page, 0) != null);
                p.getSystemService(AppOpsManager.class).startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, null,
                    (op, pkg) -> sHeard = op + " of " + pkg + (Looper.myLooper() == Looper.getMainLooper() ? " on the main thread" : ""));
                p.startActivityForResult(page, 11);
                sHandler.postDelayed(() -> allowOnThePage(200), 300);
            })
            .on(Home.class, p -> {
                sFound += "; then " + Settings.canDrawOverlays(p) + " " + mode(p) + ", heard " + sHeard;
                p.startService(new Intent(p, Floats.class));
            })
            .on(Home.class, p -> p.open(List.class))
            .on(List.class, p -> {
                sDialog = new AlertDialog.Builder(p).setMessage("A dialog of the page's, under the window over everything as the page is.").show();
                sHandler.postDelayed(() -> Log.i("StackTest", "over a page and its dialog"), 300);
            })
            .on(Home.class, p -> p.stopService(new Intent(p, Floats.class)))
            .wants(found.class, "may false 3, a page for it true; then true 0, heard android:system_alert_window of megler.test.stack; tapped")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, result 11/0/null, onResume, onPause, onStop, onRestart, onStart, onResume")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy");
        // Such a window goes away under a page that wants none over it (Window.setHideOverlayWindows) and is there again when that has gone or changed its mind; and under the page of Android's
        // Settings where something is allowed, whose switch it could cover.
        scene("nothing-over-it")
            .on(Home.class, p -> p.startService(new Intent(p, Floats.class)))
            .on(Home.class, p -> { sFound = "over the first page " + Floats.state(); p.open(List.class); })
            .on(List.class, p -> {
                sFound += "; over the second " + Floats.state();
                nothingOver(p, true);
                sFound += ", asked to go " + Floats.state();
                nothingOver(p, false);
                sFound += ", let be " + Floats.state();
                nothingOver(p, true);
                p.finish();
            })
            .on(Home.class, p -> {
                sFound += "; back " + Floats.state();
                p.startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + p.getPackageName())), 12);
                sHandler.postDelayed(() -> overThePage(200), 300);
            })
            .on(Home.class, p -> { sFound += "; back from it " + Floats.state(); p.stopService(new Intent(p, Floats.class)); })
            .wants(found.class, "over the first page shown; over the second shown, asked to go hidden, let be shown; back shown; over the page of the permission hidden; back from it shown")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, onResume, onPause, onStop, onRestart, onStart, result 12/0/null, onResume")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy");
        // Where a dialog that fills the screen lies, with bars of 60 pixels at the top and 90 at the bottom (run_stack has them there): the whole of it where its theme does not float, and told of both;
        // between them where it does, also at the size the app gives it, unless its flags say otherwise. And a sheet that paints what is behind it with SRC has the page dimmed under it, not taken away.
        scene("fills-the-screen")
            .on(Home.class, p -> {
                p.findViewById(android.R.id.content).setBackgroundColor(0xFFFFFFFF);
                Log.i("StackTest", "to have bars");
                Sheets.begin(p, said -> { sFound = said; p.open(List.class); });
            })
            .on(List.class, p -> p.finish())
            .on(Home.class, p -> {})
            .wants(found.class, "a sheet 0,0 480x800 told 60/90; floating 0,60 480x650 told 0/0; as high as the screen 0,60 480x650 told 0/0; in the screen 0,0 480x710 told 60/0; without limits 0,0 480x800 told 60/90")
            .wants(Home.class, "onPause, onStop, onRestart, onStart, onResume")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy");
        // The Application the manifest names puts another into the package's LoadedApk, as packers do once they have made the app's own: a page started then has that one, and every context
        // answers with it.
        scene("another-application")
            .on(Home.class, p -> {
                sOther = android.app.Instrumentation.newApplication(android.app.Application.class, p.getApplication().getBaseContext());
                sFirst = p.getApplication();
                packageHolds(sOther);
                p.open(List.class);
            })
            .on(List.class, p -> {
                sFound = "the page's " + (p.getApplication() == sOther) + ", the contexts' " + (p.getApplicationContext() == sOther);
                packageHolds(sFirst);
                sFound += "; put back " + (p.getApplicationContext() == sFirst);
                p.finish();
            })
            .on(Home.class, p -> {})
            .wants(found.class, "the page's true, the contexts' true; put back true")
            .wants(List.class, "onCreate, onStart, onResume, onPause, onStop, onDestroy");
        for (Scene s : sScenes) {
            final Step first = s.steps.get(0);
            s.steps.set(0, p -> { sHome = p; first.on(p); });
        }
    }
    private static android.app.Application sOther, sFirst;
    /* As such code changes it: Application.mLoadedApk's field mApplication. */
    private static void packageHolds(android.app.Application a) throws Exception {
        final Object apk = android.app.Application.class.getField("mLoadedApk").get(sFirst);
        final java.lang.reflect.Field f = apk.getClass().getDeclaredField("mApplication");
        f.setAccessible(true);
        f.set(apk, a);
    }
    private static Page sHome, sPlain;
    private static Page sNewest;
    static void made(Page p) { if (p instanceof Home) sNewest = p; }
    private static Page sLast2() { return sNewest; }
    private static volatile String sHeard;
    private static AlertDialog sDialog;
    /** The window over everything was tapped. */
    static void tapped() {
        sFound += "; tapped";
        sDialog.dismiss();
        Log.i("StackTest", "the window over everything was tapped");
    }
    private static String writes(Page p) {
        String rotation;
        try {
            Settings.System.putInt(p.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0);
            rotation = "" + Settings.System.getInt(p.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 1);
        } catch (SecurityException e) {
            rotation = "refused";
        }
        final boolean bright = Settings.System.putInt(p.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 77);
        return "rotation " + rotation + ", brightness " + bright + (bright ? " " + Settings.System.getInt(p.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 0) : "");
    }
    private static int mode(Page p) { return p.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, Process.myUid(), p.getPackageName()); }
    /* The user on the page that comes: its switch, and back. (It is Android's Settings', of which the app hears nothing: found among the windows of the process, which it is in here.) */
    /** (Window.setHideOverlayWindows, of Android 12: the tests are built with an older SDK.) */
    private static void nothingOver(Activity p, boolean hide) throws Exception { android.view.Window.class.getMethod("setHideOverlayWindows", boolean.class).invoke(p.getWindow(), hide); }
    /** What is over that page, and it is left as it is. */
    private static void overThePage(int looks) {
        final Switch s = switchShown();
        if (s == null) {
            if (looks > 0) sHandler.postDelayed(() -> overThePage(looks - 1), 100);
            return;
        }
        sFound += "; over the page of the permission " + Floats.state();
        ((Activity) s.getContext()).finish();
    }
    private static void allowOnThePage(int looks) {
        final Switch s = switchShown();
        if (s == null) {
            if (looks > 0) sHandler.postDelayed(() -> allowOnThePage(looks - 1), 100);
            return;
        }
        final Activity page = (Activity) s.getContext();
        Log.i("StackTest", "the page: " + page.getTitle() + ": " + s.getText() + ", on " + s.isChecked());
        s.performClick();
        page.finish();
    }
    private static Switch switchShown() {
        Switch s = null;
        try {
            final Class<?> c = Class.forName("android.view.WindowManagerGlobal");
            final Object all = c.getMethod("getInstance").invoke(null);
            for (String name : (String[]) c.getMethod("getViewRootNames").invoke(all)) if (s == null) s = switchIn((View) c.getMethod("getRootView", String.class).invoke(all, name));
        } catch (ReflectiveOperationException e) {
            Log.i("StackTest", "the windows: " + e);
        }
        return s == null || !s.isShown() || s.getWidth() == 0 ? null : s;
    }
    private static Switch switchIn(View v) {
        if (v instanceof Switch) return (Switch) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            final Switch s = switchIn(((ViewGroup) v).getChildAt(i));
            if (s != null) return s;
        }
        return null;
    }
    private static String calls(String page) {
        final StringBuilder b = new StringBuilder();
        for (String[] c : sSaid) if (c[0].equals(page)) b.append(page).append('.').append(c[1]).append(' ');
        return b.toString();
    }
}

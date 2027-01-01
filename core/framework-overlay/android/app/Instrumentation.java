// Overlay of core/framework/gen-src/android/app/Instrumentation.java (tools/build-framework.sh): the generated class, whose
// every method was empty. It differs in what Android's ActivityThread asks its Instrumentation, which now does what
// Android's does, by Megler's means: making the Application and an activity (through the app's component factory, as
// Android's), and calling them at each step of their life -- callApplicationOnCreate, callActivityOnCreate, -OnStart,
// -OnRestart, -OnResume, -OnPause, -OnStop, -OnDestroy, -OnNewIntent, -OnPostCreate, -OnSaveInstanceState,
// -OnRestoreInstanceState, -OnUserLeaving -- and onException, which is false as Android's.
//
// Why. The process's Instrumentation is ActivityThread's hidden field mInstrumentation (overlaid), and Megler makes the
// app's Application and activities and calls their lifecycle through the one that is in it at that moment
// (megler.AppRunner, the overlaid Activity's megler* methods), as Android's ActivityThread and Activity do. An app puts its
// own in the field, a subclass that holds the platform's and passes on to it what it does not change: TikTok Lite from
// Google Play (its "mini" app, com.ss.android.ugc.aweme.minilite.ActivityDispatchService) does so while its Application is
// attached, to make another class for an activity's name (newActivity) until its feature module is there. The field was
// not there (NoSuchFieldException: mInstrumentation), and had it been, nothing would have asked what was put in it.
//
// And execStartActivity starts an activity: Megler's Activity and contexts start theirs through it, as Android's do, so that an
// app's own Instrumentation is asked for each (frameworks of plug-ins and of routes in Chinese apps put one there for that).
//
// What Megler has no like of stays as generated: monitors and the test runner's own calls (start, finish...).
package android.app;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class Instrumentation {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public static final boolean DEBUG_START_ACTIVITY = false;
    public static final java.lang.String REPORT_KEY_IDENTIFIER = "id";
    public static final java.lang.String REPORT_KEY_STREAMRESULT = "stream";
    public static final java.lang.String TAG = "Instrumentation";
    public Instrumentation() {}

    // ---- what ActivityThread asks of it
    /**
     * As Android's: the Application made by the app's component factory, and attached to its context. (megler.AppRunner hears
     * of the process's own between the two, where it makes it known to those who ask for the process's Application, as it
     * did before the Application was made here.)
     */
    public Application newApplication(ClassLoader cl, String className, Context context) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        Application app = megler.AppRunner.componentFactory().instantiateApplication(cl, className);
        megler.AppRunner.applicationMade(app);
        app.meglerAttach(context);
        return app;
    }
    public static Application newApplication(Class<?> clazz, Context context) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        Application app = (Application) clazz.newInstance();
        app.meglerAttach(context);
        return app;
    }
    public void callApplicationOnCreate(Application app) { app.onCreate(); }
    /** As Android's: the activity made by the app's component factory; the caller attaches it. */
    public Activity newActivity(ClassLoader cl, String className, Intent intent) throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return megler.AppRunner.componentFactory().instantiateActivity(cl, className, intent);
    }
    /** As Android's (which the platform itself does not call: tests do): an activity of that class, attached; of what Android
     *  attaches it with, Megler's activity takes the context, the Application, the intent, the parent and the title. */
    public Activity newActivity(Class<?> clazz, Context context, android.os.IBinder token, Application application, Intent intent, android.content.pm.ActivityInfo info,
            CharSequence title, Activity parent, String id, Object lastNonConfigurationInstance) throws InstantiationException, IllegalAccessException {
        Activity activity = (Activity) clazz.newInstance();
        if (parent != null) activity.meglerSetParent(parent);
        activity.meglerAttach(context, application, intent, null, null, -1);
        if (title != null) activity.setTitle(title);
        return activity;
    }
    /* The steps of an activity's life, each as Android's: the whole of the creation, the pause and the destruction (Activity's
       performCreate, performPause, performDestroy, with the callbacks around them), and the activity's own method alone for
       the others, which Activity's megler* methods call in the middle of theirs as Android's perform* methods do. Megler
       keeps no persistent state (android:persistableMode): the calls with one are those without. */
    public void callActivityOnCreate(Activity activity, Bundle icicle) { activity.meglerPerformCreate(icicle); }
    public void callActivityOnCreate(Activity activity, Bundle icicle, android.os.PersistableBundle persistentState) { activity.meglerPerformCreate(icicle); }
    public void callActivityOnDestroy(Activity activity) { activity.meglerPerformDestroy(); }
    public void callActivityOnRestoreInstanceState(Activity activity, Bundle savedInstanceState) { activity.meglerPerformRestore(savedInstanceState); }
    public void callActivityOnRestoreInstanceState(Activity activity, Bundle savedInstanceState, android.os.PersistableBundle persistentState) { activity.meglerPerformRestore(savedInstanceState); }
    public void callActivityOnPostCreate(Activity activity, Bundle savedInstanceState) { activity.onPostCreate(savedInstanceState); }
    public void callActivityOnPostCreate(Activity activity, Bundle savedInstanceState, android.os.PersistableBundle persistentState) { activity.onPostCreate(savedInstanceState); }
    public void callActivityOnNewIntent(Activity activity, Intent intent) { activity.onNewIntent(intent); }
    public void callActivityOnNewIntent(Activity activity, Intent intent, android.app.ComponentCaller caller) { activity.onNewIntent(intent, caller); }
    public void callActivityOnStart(Activity activity) { activity.onStart(); }
    public void callActivityOnRestart(Activity activity) { activity.onRestart(); }
    public void callActivityOnResume(Activity activity) { activity.onResume(); }
    public void callActivityOnStop(Activity activity) { activity.onStop(); }
    public void callActivityOnSaveInstanceState(Activity activity, Bundle outState) { activity.meglerPerformSave(outState, null); }
    public void callActivityOnSaveInstanceState(Activity activity, Bundle outState, android.os.PersistableBundle outPersistentState) { activity.meglerPerformSave(outState, outPersistentState); }
    public void callActivityOnPause(Activity activity) { activity.meglerPerformPause(); }
    public void callActivityOnUserLeaving(Activity activity) { activity.onUserInteraction(); activity.onUserLeaveHint(); }
    /** As Android's: false, the exception is not handled here (an app's own may say otherwise of its components'). */
    public boolean onException(Object obj, Throwable e) { return false; }

    // ---- what an app does with one of its own making
    /*
     * Keys and touches of an app's to its own windows, as the system's own come: `new Instrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)` on a thread is how many an app
     * presses Back for the user. Each has been dealt with when the call returns; the main thread, which deals with them, is refused, as on Android. (They did nothing until
     * 2026-12-29.)
     */
    private static void notTheMain() {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) throw new RuntimeException("This method can not be called from the main application thread");
    }
    private static void onTheMain(Runnable r, long seconds) {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { try { r.run(); } finally { done.countDown(); } });
        boolean interrupted = false;
        for (;;) try { done.await(seconds, java.util.concurrent.TimeUnit.SECONDS); break; } catch (InterruptedException e) { interrupted = true; }
        if (interrupted) Thread.currentThread().interrupt();
    }
    public void runOnMainSync(Runnable runner) { notTheMain(); onTheMain(runner, Long.MAX_VALUE); }
    public void sendKeySync(android.view.KeyEvent event) {
        notTheMain();
        final long at = event.getEventTime() != 0 ? event.getEventTime() : android.os.SystemClock.uptimeMillis(), down = event.getDownTime() != 0 ? event.getDownTime() : at;
        final int source = event.getSource() != android.view.InputDevice.SOURCE_UNKNOWN ? event.getSource() : android.view.InputDevice.SOURCE_KEYBOARD;
        final android.view.KeyEvent e = new android.view.KeyEvent(down, at, event.getAction(), event.getKeyCode(), event.getRepeatCount(), event.getMetaState(), event.getDeviceId(),
                event.getScanCode(), event.getFlags() | android.view.KeyEvent.FLAG_FROM_SYSTEM, source);
        onTheMain(() -> megler.AppRunner.sent(e), 30);
    }
    public void sendKeyDownUpSync(int keyCode) {
        sendKeySync(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode));
        sendKeySync(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode));
    }
    public void sendCharacterSync(int keyCode) { sendKeyDownUpSync(keyCode); }
    public void sendStringSync(String text) {
        if (text == null) return;
        final android.view.KeyEvent[] all = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray());
        if (all != null) for (android.view.KeyEvent e : all) sendKeySync(android.view.KeyEvent.changeTimeRepeat(e, android.os.SystemClock.uptimeMillis(), 0));
    }
    public void sendPointerSync(android.view.MotionEvent event) {
        notTheMain();
        if ((event.getSource() & android.view.InputDevice.SOURCE_CLASS_POINTER) == 0) event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        onTheMain(() -> megler.AppRunner.sent(event), 30);
    }
    public void sendTrackballEventSync(android.view.MotionEvent event) {
        notTheMain();
        if ((event.getSource() & android.view.InputDevice.SOURCE_CLASS_TRACKBALL) == 0) event.setSource(android.view.InputDevice.SOURCE_TRACKBALL);
        onTheMain(() -> megler.AppRunner.sent(event), 30);
    }
    /** Run once the main thread has nothing to do. */
    public void waitForIdle(Runnable recipient) {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(() -> android.os.Looper.myQueue().addIdleHandler(() -> { if (recipient != null) recipient.run(); return false; }));
    }
    public void waitForIdleSync() {
        notTheMain();
        final java.util.concurrent.CountDownLatch idle = new java.util.concurrent.CountDownLatch(1);
        waitForIdle(idle::countDown);
        try { idle.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
    public void resetInTouchMode() { setInTouchMode(true); }

    /** What an activity started for a result gave: the code and the data it was made with, as Android's keeps them. */
    public static final class ActivityResult {
        private final int mResultCode;
        private final Intent mResultData;
        public ActivityResult(int resultCode, Intent resultData) { mResultCode = resultCode; mResultData = resultData; }
        public int getResultCode() { return mResultCode; }
        public Intent getResultData() { return mResultData; }
    }

    /**
     * As Android's, whose Activity and contexts start every activity through this: `target` the activity that asks and hears of the result (null for another context), `who` a
     * context. An app that has put its own Instrumentation in ActivityThread's or an activity's mInstrumentation is asked here first, and sends an intent elsewhere or passes it
     * on to the platform's, by reflection; null says that the start is made, a result that it needs none, and that the asker is given at once.
     */
    public ActivityResult execStartActivity(Context who, android.os.IBinder contextThread, android.os.IBinder token, Activity target, Intent intent, int requestCode, Bundle options) {
        // (What it says of itself to the one it opens: Activity.getReferrer there.)
        final android.net.Uri referrer = target != null ? target.onProvideReferrer() : null;
        if (referrer != null) intent.putExtra(Intent.EXTRA_REFERRER, referrer);
        megler.AppRunner.startActivity(target != null ? target : who, intent, target != null ? requestCode : -1, options);
        return null;
    }
    /** The same for several at once (Context.startActivities). */
    public void execStartActivities(Context who, android.os.IBinder contextThread, android.os.IBinder token, Activity target, Intent[] intents, Bundle options) {
        megler.AppRunner.startActivities(target != null ? target : who, intents, options);
    }
    public int execStartActivitiesAsUser(Context who, android.os.IBinder contextThread, android.os.IBinder token, Activity target, Intent[] intents, Bundle options, int user) {
        execStartActivities(who, contextThread, token, target, intents, options);
        return 0;
    }
    /** (Android's, of a fragment or a view that hears of the result, by its "who": Megler's come by way of their activity.) */
    public ActivityResult execStartActivity(Context who, android.os.IBinder contextThread, android.os.IBinder token, String target, Intent intent, int requestCode, Bundle options) {
        megler.AppRunner.startActivity(who, intent, who instanceof Activity ? requestCode : -1, options);
        return null;
    }

    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static void checkStartActivityResult(int p0, java.lang.Object p1) {}
    public android.os.TestLooperManager acquireLooperManager(android.os.Looper p0) { return null; }
    public android.app.Instrumentation.ActivityMonitor addMonitor(android.content.IntentFilter p0, android.app.Instrumentation.ActivityResult p1, boolean p2) { return null; }
    public android.app.Instrumentation.ActivityMonitor addMonitor(java.lang.String p0, android.app.Instrumentation.ActivityResult p1, boolean p2) { return null; }
    public void addMonitor(android.app.Instrumentation.ActivityMonitor p0) {}
    public void addResults(android.os.Bundle p0) {}
    public void basicInit(android.content.Context p0, android.content.Context p1, android.app.UiAutomation p2) {}
    public void callActivityOnPictureInPictureRequested(android.app.Activity p0) {}
    public boolean checkMonitorHit(android.app.Instrumentation.ActivityMonitor p0, int p1) { return false; }
    public void endPerformanceSnapshot() {}
    public android.app.Instrumentation.ActivityResult execStartActivity(android.content.Context p0, android.os.IBinder p1, android.os.IBinder p2, java.lang.String p3, android.content.Intent p4, int p5, android.os.Bundle p6, android.os.UserHandle p7) { return null; }
    public android.app.Instrumentation.ActivityResult execStartActivityAsCaller(android.content.Context p0, android.os.IBinder p1, android.os.IBinder p2, android.app.Activity p3, android.content.Intent p4, int p5, android.os.Bundle p6, boolean p7, int p8) { return null; }
    public void execStartActivityFromAppTask(android.content.Context p0, android.os.IBinder p1, android.app.IAppTask p2, android.content.Intent p3, android.os.Bundle p4) {}
    public void finish(int p0, android.os.Bundle p1) {}
    public android.os.Bundle getAllocCounts() { return (android.os.Bundle) meglerProps.get("AllocCounts"); }
    public android.os.Bundle getBinderCounts() { return (android.os.Bundle) meglerProps.get("BinderCounts"); }
    public android.content.ComponentName getComponentName() { return (android.content.ComponentName) meglerProps.get("ComponentName"); }
    public android.content.Context getContext() { return (android.content.Context) meglerProps.get("Context"); }
    public java.lang.String getProcessName() { return (java.lang.String) meglerProps.get("ProcessName"); }
    public android.content.Context getTargetContext() { return (android.content.Context) meglerProps.get("TargetContext"); }
    public android.app.UiAutomation getUiAutomation() { return (android.app.UiAutomation) meglerProps.get("UiAutomation"); }
    public android.app.UiAutomation getUiAutomation(int p0) { return null; }
    public boolean invokeContextMenuAction(android.app.Activity p0, int p1, int p2) { return false; }
    public boolean invokeMenuActionSync(android.app.Activity p0, int p1, int p2) { return false; }
    public boolean isInstrumenting() { return (meglerProps.get("Instrumenting") instanceof Boolean ? (Boolean) meglerProps.get("Instrumenting") : false); }
    public boolean isProfiling() { return (meglerProps.get("Profiling") instanceof Boolean ? (Boolean) meglerProps.get("Profiling") : false); }
    public void onCreate(android.os.Bundle p0) {}
    public void onDestroy() {}
    public void onStart() {}
    public void removeMonitor(android.app.Instrumentation.ActivityMonitor p0) {}
    public void sendStatus(int p0, android.os.Bundle p1) {}
    public void setAutomaticPerformanceSnapshots() {}
    public void setInTouchMode(boolean in) {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final Runnable set = () -> { megler.ViewRoot.touchMode(in); done.countDown(); };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) { set.run(); return; }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(set);
        try { done.await(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
    public void start() {}
    public android.app.Activity startActivitySync(android.content.Intent p0) { return null; }
    public android.app.Activity startActivitySync(android.content.Intent p0, android.os.Bundle p1) { return null; }
    public void startAllocCounting() {}
    public void startPerformanceSnapshot() {}
    public void startProfiling() {}
    public void stopAllocCounting() {}
    public void stopProfiling() {}
    public android.app.Activity waitForMonitor(android.app.Instrumentation.ActivityMonitor p0) { return null; }
    public android.app.Activity waitForMonitorWithTimeout(android.app.Instrumentation.ActivityMonitor p0, long p1) { return null; }
    public static class ActivityMonitor {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public ActivityMonitor() {}
        public ActivityMonitor(android.content.IntentFilter p0, android.app.Instrumentation.ActivityResult p1, boolean p2) {}
        public ActivityMonitor(java.lang.String p0, android.app.Instrumentation.ActivityResult p1, boolean p2) {}
        public android.content.IntentFilter getFilter() { return (android.content.IntentFilter) meglerProps.get("Filter"); }
        public int getHits() { return (meglerProps.get("Hits") instanceof Integer ? (Integer) meglerProps.get("Hits") : 0); }
        public android.app.Activity getLastActivity() { return (android.app.Activity) meglerProps.get("LastActivity"); }
        public android.app.Instrumentation.ActivityResult getResult() { return (android.app.Instrumentation.ActivityResult) meglerProps.get("Result"); }
        public boolean isBlocking() { return (meglerProps.get("Blocking") instanceof Boolean ? (Boolean) meglerProps.get("Blocking") : false); }
        public android.app.Instrumentation.ActivityResult onStartActivity(android.content.Context p0, android.content.Intent p1, android.os.Bundle p2) { return null; }
        public android.app.Instrumentation.ActivityResult onStartActivity(android.content.Intent p0) { return null; }
        public void onStartActivityResult(int p0, android.os.Bundle p1) {}
        public android.app.Activity waitForActivity() { return null; }
        public android.app.Activity waitForActivityWithTimeout(long p0) { return null; }
    }
    // ---- end of generated members
}

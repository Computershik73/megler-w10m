// Overlay of core/framework/src/android/app/Activity.java (tools/build-framework.sh).
// It differs in two methods. initWindowDecorActionBar makes the window's decor before it asks whether the window has an action bar.
//
// Why. Whether a window has an action bar is the theme's to say (windowActionBar, windowNoTitle), and the window reads its
// theme when its decor is made, not before. Android's Activity.initWindowDecorActionBar therefore begins with
// window.getDecorView() ("Initializing the window decor can change window feature flags. Ensure that we have the correct set
// before performing the test below"). The original asks hasFeature(FEATURE_ACTION_BAR) first, and on a window whose decor
// nothing has asked for yet that is false whatever the theme says. So getActionBar() was null for an activity that asks for
// its bar before setContentView -- which is the usual order with ActionBarSherlock, whose getSupportActionBar() on Android
// 4 and later wraps Activity.getActionBar() and is null when that is: QuickShortcutMaker's About screen ended the app with
// "NullPointerException: ... ActionBar.setHomeButtonEnabled(Z)V on a null object reference", while its Settings screen,
// which happens to call getWindow().getDecorView() first, had its bar.
//
// And in getWindow: the window takes the manifest's android:windowSoftInputMode, as Activity.attach does on Android (when it
// says anything). The original read the attribute and never used it, so an activity was resized for the keyboard whatever
// it asked; ViewRoot (overlaid) now resizes, pans or leaves a window as its softInputMode says.
//
// And an activity that starts one of the app's activities for a result before its own window is on the screen (in onCreate,
// onStart or onResume) does not show its window when it resumes: it shows it when it resumes again, once the other has
// given its result. That is ActivityThread.handleResumeActivity's mStartedActivity ("willBeVisible"). The original showed
// the window after every onResume, so the window had focus and lost it to the activity it had started, which Android never
// gives it: Asphalt 9's MainActivity starts its data installer from onResume, creates its native game only in
// onActivityResult, and its onWindowFocusChanged calls into that game, which was not there yet (a read at 0x34, package
// 262). meglerVisible, which AppRunner asks whether an activity below must be started again, says whether the activity was
// started and not stopped, so that such an activity is not started twice.
//
// And the managed dialogs, showDialog, dismissDialog and removeDialog, which did nothing: WhatsApp asks whether the phone
// number is right through showDialog(21), and nothing came of tapping Next. onDestroy dismisses them, as Android's does.
//
// And the activity's windows, its own, its dialogs and its popups: hidden while it is stopped and shown again when it is on
// the screen (meglerStop, makeVisible; megler.ViewRoot.ownerStopped), their views attached all the while, and removed once
// it is destroyed (ViewRoot.closeAll), as Android's window manager does with a token's windows. A dialog stayed in the list
// of windows after its activity had gone: WhatsApp's progress dialog of its phone number screen showed through the code
// screen. The activity's own was taken away as it stopped, and its views detached.
//
// And getComponentName: the component the activity was started as (the manifest's), not its class, which an app's component
// factory chooses; AppRunner.recreate makes that component again, with the state the activity saved, as Android does.
//
// And requestPermissions, which answered every permission granted on the next message, asks: megler.Permissions settles
// what Android's rules settle and has the user asked for the rest, and the answers come to onRequestPermissionsResult, the
// activity paused and resumed around them where an answer changed (meglerPermissionsResult); a second request while one
// is answered is told it was cancelled, as on Android. shouldShowRequestPermissionRationale is true once the user said no.
//
// And the configuration changes of a screen resized or turned (megler.Screen, megler.AppRunner.ensureConfiguration): the
// activity knows the configuration it last met (meglerCurrentConfig) and the changes its manifest takes (meglerHandledChanges:
// android:configChanges, and the screen's sizes for an app made for Android 3.1 or before, as ActivityInfo.getRealConfigChanged);
// it hears onConfigurationChanged when it takes all that changed, which goes on to its fragments, its window and its action
// bar as Android's does; when it is made again, its retained object (onRetainNonConfigurationInstance: androidx keeps its
// ViewModels in it) reaches the new one's getLastNonConfigurationInstance until that one resumes, isChangingConfigurations
// and getChangingConfigurations say why the old one goes, and the state it saves holds its views' (onSaveInstanceState puts
// the window's hierarchy in, onRestoreInstanceState gives it back: a field's text, a list's place), as Android's does. And
// setRequestedOrientation, and the manifest's android:screenOrientation, are told to the shell by megler.AppRunner as the
// activity is or comes in front (updateOrientation), not when its window is first asked for.
//
// And getCallingActivity and getCallingPackage name who started the activity for a result -- none when it was started
// without one, as on Android, where they named whoever started it -- by the starting activity's own package (Google Play
// services' activities hosted here have theirs); Android 14's getLaunchedFromUid and getLaunchedFromPackage name that one
// where it has the activity's uid, whether for a result or not.
//
// And getReferrer says who started the activity, as Android's: the intent's EXTRA_REFERRER or EXTRA_REFERRER_NAME, else the
// package that started it -- the app's own, or the system's for the activity the shell starts (AppRunner.SHELL_REFERRER) --
// and what onProvideReferrer gives goes into the intents of the activities this one starts. It was null, and Device Info HW
// ended at its start.
// Everything else is the original's, unchanged.
//
// And startActivityAsUser and startActivityForResultAsUser are startActivity and startActivityForResult, as the phone has one
// user; they did nothing. Android's own Settings (AOSP 9, which Megler's package carries) opens each section of its main
// screen so (DashboardFeatureProviderImpl.launchIntentOrSelectProfile).
//
// And its framework fragments are saved with its state and made again in the activity made in its place, as Android's
// onSaveInstanceState and onCreate carry them (FragmentController.saveAllState, restoreAllState): after a
// configuration change such a screen came back empty.
//
// And startActionMode starts one, the window's (megler.ActionModes): it was null.
package android.app;

import android.content.*;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import java.util.ArrayList;

/** An activity, run by megler.AppRunner as ActivityThread runs one: attached to a base context, its lifecycle in order, its window on screen. */
public class Activity extends ContextThemeWrapper implements Window.Callback, KeyEvent.Callback, LayoutInflater.Factory2, View.OnCreateContextMenuListener,
        ComponentCallbacks2 {
    public static final int RESULT_OK = -1, RESULT_CANCELED = 0, RESULT_FIRST_USER = 1, DEFAULT_KEYS_DISABLE = 0, DEFAULT_KEYS_DIALER = 1,
        DEFAULT_KEYS_SHORTCUT = 2, DEFAULT_KEYS_SEARCH_LOCAL = 3, DEFAULT_KEYS_SEARCH_GLOBAL = 4, OVERRIDE_TRANSITION_OPEN = 0, OVERRIDE_TRANSITION_CLOSE = 1;
    protected static final int[] FOCUSED_STATE_SET = { android.R.attr.state_focused };
    private Window mWindow;
    private Intent mIntent = new Intent(Intent.ACTION_MAIN);
    private Application mApplication;
    private ComponentName mComponent;
    private CharSequence mTitle;
    private int mTitleColor;
    private boolean mFinished, mDestroyed, mResumed, mStarted, mCalled, mVisibleFromClient = true, mChangingConfigurations;
    /* started an activity of the app's for a result before its window was shown: the window waits for the next resume */
    private boolean mStartedActivity;
    private int mResultCode = RESULT_CANCELED;
    private Intent mResultData;
    private Activity mParent, mCaller;
    private int mRequestCode = -1;
    /*
     * Android's hidden fields of an activity, which apps read and change by reflection (set as it is attached): the Instrumentation it starts others through -- its own, if the
     * app puts one there -- its manifest's entry (Android 8's fault with translucent activities that ask for an orientation is got round by it), its process's ActivityThread,
     * the number it goes by (Kuaishou asks for mIdent), and whether it is stopped.
     */
    private Instrumentation mInstrumentation;
    /* Megler: its process's record of it (ActivityThread.mActivities, an ActivityClientRecord; null for another process's), told as each step of its life is over. */
    private Object mRecord;
    private void recordState(int s) { if (mRecord != null) ActivityThread.meglerRecordState(mRecord, s, this); }
    android.content.pm.ActivityInfo mActivityInfo;
    ActivityThread mMainThread;
    private int mIdent;
    String mEmbeddedID;
    boolean mStopped;
    int mConfigChangeFlags;
    /* The package that started it, as ActivityThread hands Activity.attach the referrer of its record (getReferrer): the app's
       own, for an activity it started; the system's, for the one the shell started for the user's tap on the app's tile
       (AppRunner.SHELL_REFERRER); one made again in its place keeps it (AppRunner.relaunch). */
    private String mReferrer;
    final Handler mHandler = new Handler(Looper.getMainLooper());
    /* The activity's token, as ActivityThread gives Activity.attach the record's (getActivityToken): its windows' token
       (WindowManager.LayoutParams.token), which WindowManagerImpl.addView puts on a window of it that has none. */
    private final android.os.IBinder mToken = new android.os.Binder();
    private ActionBar mActionBar;
    private final ArrayList<Application.ActivityLifecycleCallbacks> mLifecycleCallbacks = new ArrayList<>();
    /*
     * The platform's fragments and loaders, Android 14's own (Fragment, FragmentManager, BackStackRecord, LoaderManager) since 2026-12-29: the activity takes them through each step
     * of its life where Android's Activity does (its performCreate, performStart...). There were short ones of Megler's before, with no fragments within fragments.
     */
    static final String FRAGMENTS_TAG = "android:fragments";
    final FragmentController mFragments = FragmentController.createController(new HostCallbacks());
    private int mRequestedOrientation = -1;
    private megler.Manifest.Component mInfo;
    /* The configuration this activity last met (megler.Screen: at its creation, and at each change it took), and what changed
       when it is made again for one (getChangingConfigurations). */
    private Configuration mCurrentConfig;
    /* The system's configuration it last met (megler.Screen.system), without what the app put in its own resources: what
       tells whether it is made again (megler.AppRunner.ensureConfiguration). */
    private Configuration mSystemConfig;
    private int mChangingConfigFlags;
    /* What the activity it was made again from retained (onRetainNonConfigurationInstance), until it resumes. */
    private Object mLastNonConfig;

    public Activity() { super(null, 0); }

    // ---- megler.AppRunner's side
    /** As Activity.attach: the base context, the window, the intent. */
    private boolean mAttaching;
    public final void meglerAttach(Context base, Application app, Intent intent, megler.Manifest.Component info, Activity caller, int requestCode) {
        /* as Activity.attach: the window is made after attachBaseContext, so getWindow() is null in it (AppCompat's delegate
           installs itself into a window it finds there, reading the theme before the base context is set -- Todoist) */
        mAttaching = true;
        /* (Another process's activities are that one's on Android, whose ActivityThread knows them.) */
        if (!mOtherProcess) mRecord = ActivityThread.meglerLaunching(mToken, intent);
        try { attachBaseContext(base); } finally { mAttaching = false; }
        mFragments.attachHost(null);
        mUiThread = Thread.currentThread();
        mApplication = app;
        mIntent = mStartedWith = intent != null ? intent : new Intent(Intent.ACTION_MAIN);
        mInfo = info;
        mNoHistory = (info != null && (info.flags & android.content.pm.ActivityInfo.FLAG_NO_HISTORY) != 0) || (mIntent.getFlags() & Intent.FLAG_ACTIVITY_NO_HISTORY) != 0;
        mCaller = caller;
        mRequestCode = requestCode;
        mReferrer = megler.Native.packageName();
        /* the component it was started as, as Android's ActivityRecord has it: the manifest's activity, which an app's
           component factory may have made of another class (Facebook's makes its splash screen's class for its main activity) */
        mComponent = new ComponentName(getPackageName(), info != null && info.name != null ? info.name : getClass().getName());
        mInstrumentation = instrumentation();
        mMainThread = ActivityThread.currentActivityThread();
        mIdent = System.identityHashCode(mToken);
        if (info != null) mActivityInfo = android.content.pm.PackageManager.meglerActivityInfo(info);
        if (mRecord != null) ActivityThread.meglerAttached(mRecord, this, mReferrer, mActivityInfo);
        int theme = info != null && info.theme != 0 ? info.theme : megler.ContextImpl.defaultTheme();
        setTheme(theme);
        if ("com.google.android.gms".equals(megler.Native.packageName())) {
            android.util.TypedValue value = new android.util.TypedValue();
            android.content.res.Resources.Bag bag = getResources().meglerBag(theme);
            android.util.Log.i("ThemeProbe", getClass().getName() + " component=" + (info == null ? "null" : info.name)
                    + " theme=0x" + Integer.toHexString(theme) + " windowActionBar="
                    + getTheme().resolveAttribute(0x7f0102c5, value, true)
                    + " bag=" + (bag == null ? "missing" : bag.n + "/" + bag.indexOf(0x7f0102c5))
                    + " config=" + getResources().getConfiguration()
                    + " applied=" + getTheme());
        }
        if (info != null && info.label != 0) { try { mTitle = getResources().getText(info.label); } catch (Exception e) {} }
        else if (info != null) mTitle = info.labelText;
        if (mTitle == null) mTitle = megler.AppRunner.appLabel(this);
        if (info != null && info.screenOrientation >= 0) mRequestedOrientation = info.screenOrientation;
        mBegan = System.nanoTime();
    }
    /* The intent it was started with, whatever setIntent gave it since: the one the system starts it with again (ActivityRecord.intent; megler.KeptTask). */
    private Intent mStartedWith;
    public final Intent meglerStartedWith() { return mStartedWith; }
    /* Whether it is gone once another covers it (megler.AppRunner.covered), as it was started: its manifest's, or its intent's. */
    private boolean mNoHistory;
    public final boolean meglerNoHistory() { return mNoHistory; }
    /* API 29's pre / post lifecycle callbacks around each step: androidx.lifecycle's ReportFragment moves every ComponentActivity's
     * Lifecycle on them (ON_CREATE after onCreate, ON_PAUSE before onPause...), and Compose sets its content once that is CREATED */
    private interface Step { void on(Application.ActivityLifecycleCallbacks c); }
    private void each(Step s) { for (Application.ActivityLifecycleCallbacks c : callbacks()) s.on(c); }
    /*
     * The Instrumentation each step of its life is called through, as Android's ActivityThread and Activity call theirs:
     * the process's, as it is at that step (ActivityThread.mInstrumentation, where an app may have put its own: TikTok Lite's
     * "mini" app does). The megler* methods below are what ActivityThread's side does around the call; meglerPerformCreate,
     * -Pause and -Destroy are Android's Activity.performCreate, performPause and performDestroy, which the platform's
     * Instrumentation calls for callActivityOnCreate, -OnPause and -OnDestroy, and the other calls come to the activity's own
     * onStart, onResume... An activity that is another process's on Android (meglerOtherProcess: Google Play services'
     * hosted here, Megler's screens of Android's Settings) keeps to the platform's own Instrumentation.
     */
    private boolean mOtherProcess;
    public final void meglerOtherProcess() { mOtherProcess = true; }
    private Instrumentation instrumentation() {
        return mOtherProcess ? ActivityThread.meglerPlatformInstrumentation() : ActivityThread.meglerInstrumentation();
    }
    public final void meglerCreate(Bundle state) {
        /* (What it is made from is not what it saves when it next stops: androidx takes its fragments, its view models and Compose's state out of that very Bundle as it restores them, and a page made again while it was stopped,
           made again once more or kept, gave the emptied one back. Android drops it as the activity is resumed on its way to the stop.) */
        mSavedState = null;
        instrumentation().callActivityOnCreate(this, state);
        recordState(1);
    }
    final void meglerPerformCreate(Bundle state) {
        // as Activity.attach: the activity is its inflater's private factory, after any the app sets (FragmentActivity makes
        // <fragment> and FragmentContainerView there)
        getLayoutInflater().setPrivateFactory(this);
        each(c -> c.onActivityPreCreated(this, state));
        mCurrentConfig = new Configuration(megler.Screen.configuration());
        mSystemConfig = new Configuration(megler.Screen.system());
        mCalled = false;
        onCreate(state);
        if (!mCalled) throw new android.util.SuperNotCalledException("Activity " + getClass().getName() + " did not call through to super.onCreate()");
        mFragments.dispatchActivityCreated();
        /* as Activity.performCreate: visibility comes from the theme after onCreate, so setVisible(false) there does not hide
           the activity (Spotify's login calls it and never shows itself again) */
        try {
            android.content.res.TypedArray ta = getTheme().obtainStyledAttributes(new int[] { android.R.attr.windowNoDisplay });
            mVisibleFromClient = !ta.getBoolean(0, false);
            ta.recycle();
        } catch (RuntimeException e) { mVisibleFromClient = true; }
        each(c -> c.onActivityPostCreated(this, state));
    }
    /*
     * onPostCreate, which is not a part of the creation: as ActivityThread.handleStartActivity, it comes after onStart and
     * onRestoreInstanceState and before onResume, for an activity that did not finish in onCreate (whose start the caller
     * leaves out, and this with it). Called at the end of the creation, before onStart, it found no view in the fragments an
     * activity's onCreate had added, which FragmentActivity creates the views of in onStart: Viber's ConversationActivity
     * asks its ConversationFragment's getViewLifecycleOwner() there, and every conversation opened ended the app with
     * "Can't access the Fragment View's LifecycleOwner for ConversationFragment when getView() is null" (673).
     */
    public final void meglerPostCreate(Bundle state) { instrumentation().callActivityOnPostCreate(this, state); }
    public final void meglerStart() {
        each(c -> c.onActivityPreStarted(this));
        mFragments.noteStateNotSaved();
        mCalled = false;
        mFragments.execPendingActions();
        mStopped = false; instrumentation().callActivityOnStart(this); mStarted = true;
        mFragments.dispatchStart();
        mFragments.reportLoaderStart();
        each(c -> c.onActivityPostStarted(this));
        recordState(2);
        mEnters = true;
    }
    /* It has come onto the screen since it was started, and has not been told that it is there (onEnterAnimationComplete), or that it is the first of all (onTopResumedActivityChanged). */
    private boolean mEnters, mTopResumed;
    /*
     * Android tells an activity once its window has come in (Activity.dispatchEnterAnimationComplete), at every coming, with an animation or without: some
     * begin what they show, or put the focus somewhere, only then. Here once the frame it is first seen in is drawn.
     */
    private void entered() {
        final View decor = mWindow != null ? mWindow.peekDecorView() : null;
        if (decor == null) return;
        android.view.Choreographer.getInstance().postFrameCallback(t -> decor.post(() -> {
            if (!mStarted || mDestroyed) return;
            onEnterAnimationComplete();
            decor.getViewTreeObserver().dispatchOnEnterAnimationComplete();
        }));
    }
    public final void meglerRestart() {
        mFragments.noteStateNotSaved();    /* as Activity.performRestart */
        instrumentation().callActivityOnRestart(this);
    }
    public final void meglerResume() {
        mSavedState = null;
        onStateNotSaved();                 /* as ActivityThread.performResumeActivity: what the fragments saved is not their last word any more */
        mFragments.noteStateNotSaved();
        meglerGiveAwaited();
        each(c -> c.onActivityPreResumed(this));
        mFragments.execPendingActions();
        mLastNonConfig = null;             /* as Activity.performResume: only onCreate and onStart had it */
        mRetainedFragments = null;
        mCalled = false;
        mResumed = true;
        instrumentation().callActivityOnResume(this);
        mFragments.dispatchResume();
        mFragments.execPendingActions();
        onPostResume();
        each(c -> c.onActivityPostResumed(this));
        recordState(3);
        if (mParent == null) { mTopResumed = true; onTopResumedActivityChanged(true); }
        // (A child's decor is no window of its own: its group's TabHost shows it, android.app.LocalActivityManager.)
        if (mParent == null && mVisibleFromClient && !mStartedActivity) {
            makeVisible();
            if (mEnters) { mEnters = false; entered(); }
        } else if (mParent != null && mWindowsHidden) {
            mWindowsHidden = false;
            megler.ViewRoot.ownerStopped(this, false);
        }
        mStartedActivity = false;
    }
    public final void meglerPause() {
        if (mTopResumed) { mTopResumed = false; onTopResumedActivityChanged(false); }
        instrumentation().callActivityOnPause(this);
        recordState(4);
        android.content.MeglerSharedPreferences.flushAll();      /* as QueuedWork after onPause */
    }
    final void meglerPerformPause() {
        each(c -> c.onActivityPrePaused(this));
        mFragments.dispatchPause();                            /* (before the activity, as performPause) */
        onPause();
        mResumed = false;
        each(c -> c.onActivityPostPaused(this));
    }
    public final void meglerStop() { meglerStop(false); }
    /* keepWindows: stopped because the host's window is hidden whole (the app in the background, the screen off), as Android
       stops an activity no one sees; its windows stay attached and laid out, and nothing is drawn while the host's window is
       hidden (megler.ViewRoot.hostHidden). It starts again as the window comes back (AppRunner.hostPause). */
    public final void meglerStop(boolean keepWindows) {
        if (mStarted) {                                  /* one that finished in onCreate never started, and does not stop */
            final boolean saves = mSavedState == null && !mFinished && mParent == null && mInfo != null && megler.Manifest.activity(mInfo.name) == mInfo;
            final boolean after = megler.Manifest.targetSdk >= 28;
            if (saves && !after) saveAsItStops();
            mFragments.doLoaderStop(mChangingConfigurations);
            each(c -> c.onActivityPreStopped(this));
            mFragments.dispatchStop();
            mStarted = false; instrumentation().callActivityOnStop(this); mStopped = true;
            each(c -> c.onActivityPostStopped(this));
            recordState(5);
            if (saves && after) saveAsItStops();
        }
        if (keepWindows) return;
        /*
         * Its window is hidden, and its dialogs and popups with it, as Android hides the windows of a token that is not visible;
         * its views stay attached to it (makeVisible shows them again). To 0.1.0.1005 the window was taken away and put back,
         * and all its views detached and attached with it, which Android never does to a screen another covers: what was posted
         * to them waited for its return, a Compose screen was thrown away and made anew, and Chrome, asking its covered
         * window's decor for the insets, was given none and ended.
         */
        if (!mWindowsHidden) { mWindowsHidden = true; megler.ViewRoot.ownerStopped(this, true); }
    }
    /*
     * The state an activity of the app's own saves each time it stops, as Android's ActivityThread.callActivityOnStop has it: after onStop where the app is made for Android 9 or later, before it
     * where it is older, and not again until it was resumed. The system keeps it for the day it ends the process (megler.KeptTask), and it is what the activity made again in its place is given
     * (AppRunner.relaunch). Until 0.1.0.1046 it was asked for in that last case alone: an app that puts its user's text away there never was told to. An exception of the app's in it would end the
     * app on Android; here the state is not had, and the log says so.
     */
    private Bundle mSavedState;
    private void saveAsItStops() {
        final Bundle b = new Bundle();
        try {
            instrumentation().callActivityOnSaveInstanceState(this, b);
        } catch (megler.Processes.Exited e) {
            throw e;
        } catch (RuntimeException | StackOverflowError e) {
            android.util.Log.w("Megler", getClass().getName() + " could not save its state as it stopped: should the system end the app now, this one is not brought back", e);
            return;
        }
        mSavedState = b;
    }
    /* The state it saved as it stopped; null once it was resumed. */
    public final Bundle meglerSavedState() { return mSavedState; }
    public final void meglerDestroy() {
        instrumentation().callActivityOnDestroy(this);
        if (mRecord != null) ActivityThread.meglerDestroyed(mRecord);
        if (mWindow != null) mWindow.meglerDestroy();
        /* its window goes after its onDestroy, and those it left open with it, as ActivityThread.handleDestroyActivity removes them (WindowManagerGlobal.closeAll) */
        final megler.ViewRoot own = mParent == null && mWindow != null && mWindow.peekDecorView() != null ? megler.ViewRoot.of(mWindow.peekDecorView()) : null;
        if (own != null) own.remove();
        megler.ViewRoot.closeAll(this);
    }
    final void meglerPerformDestroy() {
        each(c -> c.onActivityPreDestroyed(this));
        mDestroyed = true;
        mFragments.dispatchDestroy();
        onDestroy();
        if (mMeglerDestroyed != null) {
            final java.util.ArrayList<Runnable> l = mMeglerDestroyed;
            mMeglerDestroyed = null;
            for (Runnable r : l) try { r.run(); } catch (RuntimeException e) { android.util.Log.w("Megler", "an activity destroy listener failed", e); }
        }
        mFragments.doLoaderDestroy();
        each(c -> c.onActivityPostDestroyed(this));
    }
    private java.util.ArrayList<Runnable> mMeglerDestroyed;
    /** Megler: a callback for what an activity still had open when it is destroyed (a dialog over it, a result still awaited). */
    public final void meglerOnDestroyed(Runnable r) {
        if (r == null) return;
        if (mDestroyed) { r.run(); return; }
        if (mMeglerDestroyed == null) mMeglerDestroyed = new java.util.ArrayList<>();
        mMeglerDestroyed.add(r);
    }
    /* Whether its windows other than its own are hidden: it was stopped and is not on the screen again (ViewRoot.ownerStopped). */
    private boolean mWindowsHidden;
    /* It finished and the one below is back (AppRunner.finishNow): its windows, its own too, hidden until it stops, and
       those it opens from now on with them (ViewRoot.finishedHidden). */
    public final void meglerHideFinished() { mWindowsHidden = true; megler.ViewRoot.finishedHidden(this); }
    public final boolean meglerWindowsHidden() { return mWindowsHidden; }
    public final void meglerBack() { onBackPressedMegler(); }
    /* Whether it was started and not stopped since (AppRunner starts the activity below again when not); its window may be waiting (mStartedActivity). */
    public final boolean meglerVisible() { return mStarted || windowShown(); }
    private boolean windowShown() {
        final megler.ViewRoot r = mWindow != null && mWindow.peekDecorView() != null ? megler.ViewRoot.of(mWindow.peekDecorView()) : null;
        return r != null && !r.hidden();
    }
    public final Activity meglerCaller() { return mCaller; }
    public final int meglerRequestCode() { return mRequestCode; }
    /** The package that started it (getReferrer); set by AppRunner where that is not the app. */
    public final String meglerReferrer() { return mReferrer; }
    public final void meglerSetReferrer(String pkg) { mReferrer = pkg; }
    /** It passed its caller's request on (FLAG_ACTIVITY_FORWARD_RESULT): its own result goes to no one. */
    public final void meglerForwardedResult() { mRequestCode = -1; }
    public final int meglerResultCode() { return mResultCode; }
    public final Intent meglerResultData() { return mResultData; }
    /*
     * The requests this activity's framework fragments made (Fragment.startActivityForResult, startActivityFromFragment), by
     * their codes: the result of one is that fragment's onActivityResult's, not the activity's, as Android's
     * dispatchActivityResult gives it by the fragment's "who". The activity heard them all, and Android's Settings, whose
     * screens are fragments that ask (a ringtone in Sound, a screen lock's confirmation), gives none on to them. (By its "who"
     * too, for an activity made again has the fragment again under that name; one that has gone for good leaves its result to
     * the activity.)
     */
    private android.util.SparseArray<String> mFragmentRequests;
    public final void meglerFragmentRequest(int request, Fragment f) {
        if (request < 0 || f == null) return;
        if (mFragmentRequests == null) mFragmentRequests = new android.util.SparseArray<>();
        mFragmentRequests.put(request, f.mWho);
    }
    /* Which fragments wait for which requests, for the activity made in this one's place once the system has ended the process (megler.KeptTask). */
    public final int[] meglerFragmentRequests() {
        final int[] r = new int[mFragmentRequests == null ? 0 : mFragmentRequests.size()];
        for (int k = 0; k < r.length; k++) r[k] = mFragmentRequests.keyAt(k);
        return r;
    }
    public final String[] meglerFragmentNames(int[] requests) {
        final String[] r = new String[requests.length];
        for (int k = 0; k < r.length; k++) r[k] = String.valueOf(mFragmentRequests.get(requests[k]));
        return r;
    }
    public final void meglerSetFragmentRequests(int[] requests, String[] whos) {
        for (int k = 0; k < requests.length; k++) {
            if (mFragmentRequests == null) mFragmentRequests = new android.util.SparseArray<>();
            mFragmentRequests.put(requests[k], whos[k]);
        }
    }
    /* It stands in the stack for an activity that is not made (megler.KeptTask.Page): what the stack asks of one, and nothing that runs. */
    public final void meglerStandsFor(megler.Manifest.Component info, Activity caller, int request, String referrer) {
        mInfo = info;
        mCaller = caller;
        mRequestCode = request;
        mReferrer = referrer;
        mComponent = new ComponentName(megler.Native.packageName(), info.name);
        mStopped = true;
        mBegan = System.nanoTime();
        if (info.screenOrientation >= 0) mRequestedOrientation = info.screenOrientation;
    }
    private long mBegan;
    /** Megler: when the activity began (System.nanoTime), where the screen is to be held as its manifest says, which is so before its onCreate on Android; 0 where the app itself asked since. */
    public long meglerHeldSince() { return mInfo != null && mInfo.screenOrientation >= 0 && mRequestedOrientation == mInfo.screenOrientation ? mBegan : 0; }
    /*
     * A screen Megler itself starts from this activity for a result, as Android's system starts one from an activity of its
     * own: Android 14's Credential Manager starts a credential provider's screen, the PendingIntent of the entry the user
     * picked, from its selector (megler.Credentials, over the app's activity here). The result goes to the callback, never
     * to the app's onActivityResult, under a request code of Megler's (MEGLER_REQUESTS and on) that the app's own -- 16 bits
     * where AndroidX's FragmentActivity starts them -- are not. The activity started from the PendingIntent's intent with
     * the fill-in's extras, as startIntentSenderForResult does it, but not through the app's overrides of that: the request
     * is not the app's. Not an activity's PendingIntent: SendIntentException, and the callback is not kept. (Kept for the
     * process, by its code, not by this object: the activity made again meanwhile -- the screen turned -- is handed the
     * result, as Android hands a relaunched activity its pending results, and passes it on the same.)
     */
    public interface MeglerResult { void onResult(int resultCode, Intent data); }
    private static final int MEGLER_REQUESTS = 0x6d670000;
    /* Whether a request is one of those, whose callback is this process's alone. */
    public static boolean meglerOwnRequest(int request) { return request >= MEGLER_REQUESTS; }
    private static int sMeglerNextRequest;
    private static final android.util.SparseArray<MeglerResult> sMeglerRequests = new android.util.SparseArray<>();
    public final void meglerStartIntentSenderForResult(IntentSender s, Intent fill, MeglerResult callback) throws IntentSender.SendIntentException {
        PendingIntent p = s == null ? null : s.meglerPending();
        if (p == null || !p.isActivity()) throw new IntentSender.SendIntentException("not an activity's PendingIntent: " + p);
        int request = MEGLER_REQUESTS + (sMeglerNextRequest++ & 0xffff);
        sMeglerRequests.put(request, callback);
        Intent i = p.meglerFilled(fill);
        megler.AppRunner.startActivity(this, i, request, null);
    }
    /*
     * Results it has once it is in front: of an activity it had asked that finished while another was over the two, or that was taken off the task from above one brought back. Android keeps them with
     * the activity that asked (ActivityRecord.finishActivityResults, addResultLocked) and gives them after onRestart and onStart, before onResume. Only the one right under it had its result here until
     * 0.1.0.1046, and had it before onRestart, as before Android 9: a sign-in that said RESULT_OK, started the next page and finished was never heard of again.
     */
    private java.util.ArrayList<Object[]> mAwaited;      /* {request, code, data} */
    public final void meglerAwaited(int request, int code, Intent data) {
        if (mAwaited == null) mAwaited = new java.util.ArrayList<>();
        mAwaited.add(new Object[] { request, code, data });
    }
    /** Those results, given now (it is started, and about to have a new intent or to resume). */
    public final void meglerGiveAwaited() {
        while (mAwaited != null) {
            final java.util.ArrayList<Object[]> l = mAwaited;
            mAwaited = null;
            for (Object[] r : l) meglerActivityResult((Integer) r[0], (Integer) r[1], (Intent) r[2]);
        }
    }
    public final java.util.List<Object[]> meglerAwaitedResults() { return mAwaited != null ? mAwaited : java.util.Collections.<Object[]>emptyList(); }
    /** Made again in `a`'s place (AppRunner.relaunch): the results that wait for that one, and which of its fragments wait for which, are its own. */
    public final void meglerTakesOver(Activity a) {
        mAwaited = a.mAwaited;
        a.mAwaited = null;
        mFragmentRequests = a.mFragmentRequests;
        mHasCurrentPermissionsRequest = a.mHasCurrentPermissionsRequest;
    }
    public final void meglerActivityResult(int request, int result, Intent data) {
        MeglerResult own = sMeglerRequests.get(request);
        if (own != null) {
            sMeglerRequests.remove(request);
            own.onResult(result, data);
            return;
        }
        mFragments.noteStateNotSaved();
        final String who = mFragmentRequests != null ? mFragmentRequests.get(request) : null;
        if (who != null) {
            mFragmentRequests.remove(request);
            final Fragment f = mFragments.findFragmentByWho(who);
            if (f != null) {
                f.onActivityResult(request, result, data);
                return;
            }
        }
        onActivityResult(request, result, data, new android.app.ComponentCaller(mToken, null));
    }
    void makeVisible() {
        View decor = getWindow().getDecorView();
        if (megler.ViewRoot.of(decor) == null) getWindowManager().addView(decor, getWindow().getAttributes());
        decor.setVisibility(View.VISIBLE);
        if (mWindowsHidden) { mWindowsHidden = false; megler.ViewRoot.ownerStopped(this, false); }
    }
    private void onBackPressedMegler() {
        megler.AppRunner.backKey(true);
        try {
            if (getWindow().meglerDispatchBack()) return;
            long t = android.os.SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0), up = new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0);
            View decor = getWindow().peekDecorView();
            KeyEvent.DispatcherState state = decor != null && decor.getKeyDispatcherState() != null ? decor.getKeyDispatcherState() : new KeyEvent.DispatcherState();
            if (!megler.ViewRoot.dispatchKey(down)) down.dispatch(this, state, this);
            if (!megler.ViewRoot.dispatchKey(up)) up.dispatch(this, state, this);
        } finally {
            megler.AppRunner.backKey(false);
        }
    }

    // ---- lifecycle
    protected void onCreate(Bundle state) {
        mCalled = true;
        /* its loaders and its fragments again, as the one in whose place it was made kept and saved them */
        if (mRetainedFragments != null) mFragments.restoreLoaderNonConfig((android.util.ArrayMap<String, LoaderManager>) mRetainedFragments[1]);
        if (state != null) {
            final android.os.Parcelable p = state.getParcelable(FRAGMENTS_TAG);
            mFragments.restoreAllState(p, mRetainedFragments != null ? (FragmentManagerNonConfig) mRetainedFragments[0] : null);
        }
        mFragments.dispatchCreate();
        for (Application.ActivityLifecycleCallbacks c : callbacks()) c.onActivityCreated(this, state);
    }
    public void onCreate(Bundle state, android.os.PersistableBundle p) { onCreate(state); }
    protected void onPostCreate(Bundle state) {}
    protected void onStart() { mCalled = true; mFragments.doLoaderStart(); for (Application.ActivityLifecycleCallbacks c : callbacks()) c.onActivityStarted(this); }
    protected void onRestart() { mCalled = true; }
    protected void onResume() { mCalled = true; for (Application.ActivityLifecycleCallbacks c : callbacks()) c.onActivityResumed(this); }
    protected void onPostResume() { if (mActionBar != null) mActionBar.setShowHideAnimationEnabled(true); }
    protected void onPause() { mCalled = true; for (Application.ActivityLifecycleCallbacks c : callbacks()) c.onActivityPaused(this); }
    protected void onStop() { mCalled = true; for (Application.ActivityLifecycleCallbacks c : callbacks()) c.onActivityStopped(this); }
    protected void onDestroy() {
        mCalled = true;
        /* the managed dialogs dismissed, as Android's onDestroy dismisses them */
        if (mManagedDialogs != null) {
            for (int i = 0; i < mManagedDialogs.size(); i++) { Dialog d = mManagedDialogs.valueAt(i); if (d.isShowing()) d.dismiss(); }
            mManagedDialogs = null;
            mManagedArgs = null;
        }
        if (mSearchManager != null) mSearchManager.stopSearch();
        for (Application.ActivityLifecycleCallbacks c : callbacks()) c.onActivityDestroyed(this);
    }
    protected void onSaveInstanceState(Bundle out) {
        /* as Android's: the window's views first (each with an id saves what it shows), then the callbacks */
        Bundle views = meglerSaveViews();
        if (views != null) out.putBundle(WINDOW_HIERARCHY_TAG, views);
        /* and its fragments', as Android's saveAllState: the activity made in its place has them again (onCreate) */
        final android.os.Parcelable fragments = mFragments.saveAllState();
        if (fragments != null) out.putParcelable(FRAGMENTS_TAG, fragments);
        for (Application.ActivityLifecycleCallbacks c : callbacks()) c.onActivitySaveInstanceState(this, out);
    }
    public void onSaveInstanceState(Bundle out, android.os.PersistableBundle p) { onSaveInstanceState(out); }
    /* Android's performSaveInstanceState, which Instrumentation calls: with what is told before and after. */
    final void meglerPerformSave(Bundle out, android.os.PersistableBundle p) {
        each(c -> c.onActivityPreSaveInstanceState(this, out));
        if (p != null) onSaveInstanceState(out, p); else onSaveInstanceState(out);
        saveManagedDialogs(out);
        each(c -> c.onActivityPostSaveInstanceState(this, out));
    }
    /* And its performRestoreInstanceState: the activity's, then the dialogs it manages. */
    final void meglerPerformRestore(Bundle state) {
        onRestoreInstanceState(state);
        restoreManagedDialogs(state);
    }
    protected void onRestoreInstanceState(Bundle state) {
        Bundle views = state != null ? state.getBundle(WINDOW_HIERARCHY_TAG) : null;
        if (views != null) meglerRestoreViews(views);
    }
    private static final String WINDOW_HIERARCHY_TAG = "android:viewHierarchyState";
    /* The window's views' state, as PhoneWindow.saveHierarchyState: each view with an id that saves something, and the focused one; null with no window. */
    private Bundle meglerSaveViews() {
        View decor = mWindow != null ? mWindow.peekDecorView() : null;
        if (decor == null) return null;
        try {
            return mWindow.saveHierarchyState();
        } catch (RuntimeException e) {
            android.util.Log.w("Megler", "the views of " + getClass().getName() + " could not save their state", e);
            return null;
        }
    }
    private void meglerRestoreViews(Bundle b) {
        View decor = mWindow != null ? mWindow.peekDecorView() : null;
        if (decor == null) return;
        try {
            mWindow.restoreHierarchyState(b);
        } catch (RuntimeException e) {
            android.util.Log.w("Megler", "the views of " + getClass().getName() + " could not have their state back", e);
        }
    }
    protected void onNewIntent(Intent i) {}
    /** A new intent for this activity (singleTop, or brought back by CLEAR_TOP): as Android's ActivityThread.deliverNewIntents, given it where it is (a resumed one is not paused and resumed around it).
     *  Objects among its extras of another process of the app's are made again by this one's classes (megler.Processes.forLoader). */
    public void meglerNewIntent(Intent i) {
        i = megler.Processes.forLoader(i, getClass().getClassLoader());
        mFragments.noteStateNotSaved();    /* as ActivityThread.deliverNewIntents */
        onStateNotSaved();
        // The new intent's referrer while it hears it, as Instrumentation.callActivityOnNewIntent has it: the app's, which sent it.
        String was = mReferrer;
        mReferrer = megler.Native.packageName();
        try {
            instrumentation().callActivityOnNewIntent(this, i, new android.app.ComponentCaller(mToken, null));
        } finally {
            mReferrer = was;
        }
    }
    protected void onActivityResult(int request, int result, Intent data) {}
    public void onActivityReenter(int result, Intent data) {}
    protected void onUserLeaveHint() {}
    public void onUserInteraction() {}
    public void onRequestPermissionsResult(int request, String[] perms, int[] results) {}
    public void onConfigurationChanged(Configuration c) {
        mCalled = true;
        /* as Android's: the fragments, the window and the action bar hear it too */
        mFragments.dispatchConfigurationChanged(c);
        if (mWindow != null) mWindow.onConfigurationChanged(c);
        if (mActionBar != null) mActionBar.onConfigurationChanged(c);
    }
    public void onLowMemory() { mCalled = true; mFragments.dispatchLowMemory(); }
    public void onTrimMemory(int level) { mCalled = true; mFragments.dispatchTrimMemory(level); }
    public void onMultiWindowModeChanged(boolean m) {}
    public void onMultiWindowModeChanged(boolean m, Configuration c) {}
    public void onPictureInPictureModeChanged(boolean m) {}
    public void onPictureInPictureModeChanged(boolean m, Configuration c) {}
    public void onTopResumedActivityChanged(boolean top) {}
    public void onEnterAnimationComplete() {}
    public void onLocalVoiceInteractionStarted() {}
    public CharSequence onCreateDescription() { return null; }
    public Object onRetainNonConfigurationInstance() { return null; }
    public Object getLastNonConfigurationInstance() { return mLastNonConfig; }
    /*
     * Copied under the lists' locks, as Android's collectActivityLifecycleCallbacks copies them: Play Store registers one on a
     * thread of its own while its first activity is created, and a copy taken meanwhile held a null -- a
     * NullPointerException from onActivityPreCreated that ended the app at its start (the BlackBerry Leap, 0.1.0.28).
     */
    private ArrayList<Application.ActivityLifecycleCallbacks> callbacks() {
        ArrayList<Application.ActivityLifecycleCallbacks> r;
        synchronized (mLifecycleCallbacks) { r = new ArrayList<>(mLifecycleCallbacks); }
        // (A page of Megler's own, the picker of files or "App info", is on the app's Application here and another app's in
        // another process on Android. Material Files ends every activity its callbacks hear of that is not of its own class.)
        if (mApplication != null && !(mOtherProcess && mApplication == megler.AppRunner.application())) {
            ArrayList<Application.ActivityLifecycleCallbacks> a = mApplication.meglerLifecycleCallbacks();
            synchronized (a) { r.addAll(a); }
        }
        return r;
    }
    public void registerActivityLifecycleCallbacks(Application.ActivityLifecycleCallbacks c) { synchronized (mLifecycleCallbacks) { mLifecycleCallbacks.add(c); } }
    public void unregisterActivityLifecycleCallbacks(Application.ActivityLifecycleCallbacks c) { synchronized (mLifecycleCallbacks) { mLifecycleCallbacks.remove(c); } }
    public boolean isResumed() { return mResumed; }
    public final boolean isResumedMegler() { return mResumed; }
    public final boolean meglerStarted() { return mStarted; }
    public boolean isFinishing() { return mFinished; }
    public boolean isDestroyed() { return mDestroyed; }
    public boolean isChangingConfigurations() { return mChangingConfigurations; }
    public boolean isTaskRoot() { return megler.AppRunner.isRoot(this); }
    public boolean isChild() { return mParent != null; }
    /** An activity run inside another (android.app.LocalActivityManager): its group, set before it is created. */
    public final void meglerSetParent(Activity parent) { mParent = parent; }
    /** A child its group's manager finishes (destroyActivity, the group's own end): isFinishing from then on. */
    public final void meglerMarkFinished() { mFinished = true; }
    public final Activity getParent() { return mParent; }
    public boolean isInMultiWindowMode() { return false; }
    public boolean isInPictureInPictureMode() { return false; }
    public boolean isVoiceInteraction() { return false; }
    public boolean isVoiceInteractionRoot() { return false; }
    public boolean isLocalVoiceInteractionSupported() { return false; }
    public boolean isImmersive() { return false; }
    public void setImmersive(boolean i) {}
    public boolean isLaunchedFromBubble() { return false; }
    public boolean isActivityTransitionRunning() { return false; }
    public void recreate() { megler.AppRunner.recreate(this); }
    /* For AppRunner.recreate: the state the activity saves, as Android saves it before it is destroyed to be made again; that
       state given back after onStart; and that it is being made again (isChangingConfigurations). */
    public final Bundle meglerSaveState() {
        if (mSavedState != null) return mSavedState;     /* (saved as it stopped) */
        Bundle b = new Bundle();
        instrumentation().callActivityOnSaveInstanceState(this, b);
        return b;
    }
    public final void meglerRestoreState(Bundle b) { if (b != null) instrumentation().callActivityOnRestoreInstanceState(this, b); }
    public final void meglerChanging(boolean changing) { mChangingConfigurations = changing; }
    /* Made again for these configuration changes (0: recreate): isChangingConfigurations and getChangingConfigurations say so. */
    public final void meglerChanging(int changes) { mChangingConfigurations = true; mChangingConfigFlags = changes; }
    /* What it retains for the activity made again in its place (onRetainNonConfigurationInstance), and that one's having it. */
    public final Object meglerRetain() {
        final Object own = onRetainNonConfigurationInstance();
        final FragmentManagerNonConfig fragments = mFragments.retainNestedNonConfig();
        /* (As retainNonConfigurationInstances: the loaders are started again before they are kept, for stopping to have them retained.) */
        mFragments.doLoaderStart();
        mFragments.doLoaderStop(true);
        return new Object[] { own, fragments, mFragments.retainLoaderNonConfig() };
    }
    public final void meglerSetRetained(Object retained) {
        final Object[] all = (Object[]) retained;
        mLastNonConfig = all == null ? null : all[0];
        mRetainedFragments = all == null ? null : new Object[] { all[1], all[2] };
        mMadeAgain = true;
    }
    /* What of its fragments and its loaders was kept for it, until it resumes: the fragments that asked to be (setRetainInstance), and the loaders by their owners. */
    private Object[] mRetainedFragments;
    private boolean mMadeAgain;
    /* Made in the place of one that was there already. */
    public final boolean meglerMadeAgain() { return mMadeAgain; }
    /* The manifest's component it was started as (null for one an app made itself). */
    public final megler.Manifest.Component meglerInfo() { return mInfo; }
    /* The configuration it last met (megler.Screen); null before it is created. */
    public final Configuration meglerCurrentConfig() { return mCurrentConfig; }
    /* The system's configuration it last met (megler.Screen.system); null before it is created. */
    public final Configuration meglerSystemConfig() { return mSystemConfig; }
    /*
     * The configuration changes it takes itself rather than being made again, as ActivityInfo.getRealConfigChanged: its
     * manifest's android:configChanges, and the screen's size and smallest size for an app made for Android 3.1 or before,
     * which Android 3.2 brought in and such an app cannot have named.
     */
    public final int meglerHandledChanges() {
        int handled = mInfo != null ? mInfo.configChanges : 0;
        if (megler.Manifest.targetSdk > 0 && megler.Manifest.targetSdk < 13) handled |= 0x400 | 0x800;
        return handled;
    }
    /*
     * It meets a configuration (megler.AppRunner.ensureConfiguration): kept as the one it last met, and, when `report`, heard
     * through onConfigurationChanged, as ActivityThread.performActivityConfigurationChanged has it.
     */
    public final void meglerConfigurationChanged(Configuration c, boolean report) {
        mCurrentConfig = new Configuration(c);
        mSystemConfig = new Configuration(megler.Screen.system());
        if (!report) return;
        mCalled = false;
        onConfigurationChanged(new Configuration(c));
        if (!mCalled) throw new android.util.SuperNotCalledException("Activity " + getClass().getName() + " did not call through to super.onConfigurationChanged()");
        each(cb -> cb.onActivityConfigurationChanged(this));
    }
    /* The activity whose request for a result started this one: the one made again in its place, after a configuration change. */
    public final void meglerSetCaller(Activity caller) { mCaller = caller; }

    // ---- the window
    public Window getWindow() {
        if (mWindow == null && mAttaching) return null;
        if (mWindow == null) {
            mWindow = new Window(this);
            mWindow.setCallback(this);
            mWindow.meglerSetActivityWindow(true);
            mWindow.setTitle(mTitle);
            if (mInfo != null && mInfo.windowSoftInputMode != 0) mWindow.setSoftInputMode(mInfo.windowSoftInputMode);
        }
        return mWindow;
    }
    public WindowManager getWindowManager() { return (WindowManager) getSystemService(WINDOW_SERVICE); }
    private android.print.PrintManager mPrintManager;
    @Override public Object getSystemService(String name) {
        if (WINDOW_SERVICE.equals(name)) return new WindowManagerImpl(this);
        if (PRINT_SERVICE.equals(name)) {
            // (An activity's own, as on Android: one prints from an activity only.)
            if (mPrintManager == null) mPrintManager = new android.print.PrintManager(this);
            return mPrintManager;
        }
        if (SEARCH_SERVICE.equals(name)) return searchManager();
        return super.getSystemService(name);
    }
    public final boolean requestWindowFeature(int f) { return getWindow().requestFeature(f); }
    public final void setFeatureDrawableResource(int f, int id) {}
    public final void setFeatureDrawable(int f, Drawable d) {}
    public final void setProgressBarVisibility(boolean v) {}
    public final void setProgressBarIndeterminateVisibility(boolean v) {}
    public final void setProgressBarIndeterminate(boolean v) {}
    public final void setProgress(int p) {}
    public void setContentView(int layout) { getWindow().setContentView(layout); initWindowDecorActionBar(); }
    public void setContentView(View v) { getWindow().setContentView(v); initWindowDecorActionBar(); }
    public void setContentView(View v, ViewGroup.LayoutParams p) { getWindow().setContentView(v, p); initWindowDecorActionBar(); }
    public void addContentView(View v, ViewGroup.LayoutParams p) { getWindow().addContentView(v, p); initWindowDecorActionBar(); }
    private void initWindowDecorActionBar() {
        Window w = getWindow();
        w.getDecorView();                  // the theme's features are the window's only once its decor is made: Android does the same
        if (mActionBar == null && w.hasFeature(Window.FEATURE_ACTION_BAR) && !w.isFloating()) mActionBar = new megler.SimpleActionBar(this, (megler.DecorView) w.getDecorView());
    }
    public <T extends View> T findViewById(int id) { return getWindow().findViewById(id); }
    public final <T extends View> T requireViewById(int id) { T v = findViewById(id); if (v == null) throw new IllegalArgumentException("ID does not reference a View inside this Activity"); return v; }
    public View getCurrentFocus() { return mWindow != null ? mWindow.getCurrentFocus() : null; }
    public LayoutInflater getLayoutInflater() { return getWindow().getLayoutInflater(); }
    public MenuInflater getMenuInflater() { return new MenuInflater(this); }
    public ActionBar getActionBar() { initWindowDecorActionBar(); return mActionBar; }
    /* A toolbar of the app's own as the activity's action bar, as Android's ToolbarActionBar (megler.SimpleActionBar): the title,
       the up button, the options menu on it. (It only had the title it had then.) */
    public void setActionBar(android.widget.Toolbar t) {
        mActionBar = t != null ? new megler.SimpleActionBar(this, t) : null;   /* (which makes the options menu on it, posted) */
    }
    public void setTitle(CharSequence t) { mTitle = t; onTitleChanged(t, mTitleColor); if (mParent != null) mParent.onChildTitleChanged(this, t); }
    public void setTitle(int id) { setTitle(getText(id)); }
    public void setTitleColor(int c) { mTitleColor = c; }
    public final CharSequence getTitle() { return mTitle; }
    public final int getTitleColor() { return mTitleColor; }
    protected void onTitleChanged(CharSequence t, int color) { if (mWindow != null) mWindow.setTitle(t); if (mActionBar != null) mActionBar.setWindowTitle(t); }
    protected void onChildTitleChanged(Activity child, CharSequence t) {}
    public void onContentChanged() {}
    public void onWindowFocusChanged(boolean f) {}
    public void onAttachedToWindow() {}
    public void onDetachedFromWindow() {}
    public void onWindowAttributesChanged(WindowManager.LayoutParams p) {}
    public boolean hasWindowFocus() { View d = mWindow != null ? mWindow.peekDecorView() : null; return d != null && d.hasWindowFocus(); }
    /* as Android: once started, showing the activity again adds its window (Spotify's login hides itself until it has loaded) */
    public void setVisible(boolean v) {
        if (mVisibleFromClient == v) return;
        mVisibleFromClient = v;
        if (!mStarted) return;
        if (v) makeVisible();
        else if (mWindow != null && mWindow.peekDecorView() != null) mWindow.peekDecorView().setVisibility(View.INVISIBLE);
    }
    public void setRequestedOrientation(int o) {
        if (o == mRequestedOrientation) return;
        mRequestedOrientation = o;
        megler.AppRunner.updateOrientation();
    }
    public int getRequestedOrientation() { return mRequestedOrientation; }
    public void setShowWhenLocked(boolean b) {}
    public void setTurnScreenOn(boolean b) {}
    public void setInheritShowWhenLocked(boolean b) {}
    public void setTaskDescription(ActivityManager.TaskDescription d) {}
    public void setRecentsScreenshotEnabled(boolean e) {}
    public void reportFullyDrawn() {}
    public final void setVolumeControlStream(int stream) { getWindow().setVolumeControlStream(stream); }
    public final int getVolumeControlStream() { return getWindow().getVolumeControlStream(); }
    public final void setDefaultKeyMode(int m) {}
    public void overridePendingTransition(int a, int b) {}
    public void overridePendingTransition(int a, int b, int c) {}
    public void overrideActivityTransition(int type, int enter, int exit) {}
    public void overrideActivityTransition(int type, int enter, int exit, int bg) {}
    public void clearOverrideActivityTransition(int type) {}
    public void postponeEnterTransition() {}
    public void startPostponedEnterTransition() {}
    public void setEnterSharedElementCallback(SharedElementCallback c) {}
    public void setExitSharedElementCallback(SharedElementCallback c) {}
    public void enterPictureInPictureMode() {}
    public boolean enterPictureInPictureMode(PictureInPictureParams p) { return false; }
    public void setPictureInPictureParams(PictureInPictureParams p) {}
    public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher() { return getWindow().getOnBackInvokedDispatcher(); }
    public android.window.SplashScreen getSplashScreen() { return megler.SplashScreens.of(this); }
    public final boolean isTaskRootMegler() { return isTaskRoot(); }

    // ---- intents and results
    public Intent getIntent() { return mIntent; }
    public void setIntent(Intent i) { mIntent = i; }
    public final Application getApplication() { return mApplication != null ? mApplication : Application.meglerGet(); }
    public ComponentName getComponentName() { return mComponent != null ? mComponent : new ComponentName(this, getClass()); }
    public String getLocalClassName() { String p = getPackageName(), c = getClass().getName(); return c.startsWith(p + ".") ? c.substring(p.length() + 1) : c; }
    /*
     * Who started it for a result, which setResult answers: none when it was started without one, as Android's are. It is
     * the package of the activity that started it: the app's own, but Google Play services' for one of theirs hosted here,
     * and the app's for an activity of theirs the app starts. It was the started activity's own package, and Google Play
     * services' sign-in activity, which Microsoft Outlook starts for a result, was told it had started itself: the
     * caller it named for the token was Google Play services, not Outlook, and Google refused the token ("This android
     * application is not registered", issue #46).
     * Who launched it (Android 14's getLaunchedFromUid and getLaunchedFromPackage), whether for a result or not: that
     * package where it has this activity's uid, as Android tells an activity launched by its own app; none where another
     * uid launched it (Google Play services' activities have theirs, GooglePackages.sharedUid), as Android answers when the
     * launcher has not shared its identity (ActivityOptions.setShareIdentityEnabled).
     */
    private String callerPackage() { return mCaller != null ? mCaller.getPackageName() : null; }
    private static int uidOf(String pkg) { return megler.GooglePackages.is(pkg) ? megler.GooglePackages.sharedUid() : android.os.Process.myUid(); }
    public String getCallingPackage() { return mCaller != null && mRequestCode >= 0 ? callerPackage() : null; }
    public ComponentName getCallingActivity() { return mCaller != null && mRequestCode >= 0 ? mCaller.getComponentName() : null; }
    public String getLaunchedFromPackage() {
        String p = callerPackage();
        return p != null && uidOf(p) == uidOf(getPackageName()) ? p : null;
    }
    public int getLaunchedFromUid() { return getLaunchedFromPackage() != null ? uidOf(getPackageName()) : android.os.Process.INVALID_UID; }
    /*
     * Who started it, as Android's: the intent's Intent.EXTRA_REFERRER where it is a Uri (an activity's onProvideReferrer puts
     * it there as it starts another), else its EXTRA_REFERRER_NAME parsed, else android-app:// and the package that started it
     * (mReferrer). It was a stub's null, and Device Info HW 5.27.1's DeviceInfoActivity, which keeps
     * getReferrer().getAuthority() (b1.J.g), ended at its start on a NullPointerException (a Lumia 950, 0.1.0.681).
     */
    public android.net.Uri getReferrer() {
        Intent intent = getIntent();
        if (intent != null) {
            android.net.Uri given = intent.getParcelableExtra(Intent.EXTRA_REFERRER, android.net.Uri.class);
            if (given != null) return given;
            String name = intent.getStringExtra(Intent.EXTRA_REFERRER_NAME);
            if (name != null) return android.net.Uri.parse(name);
        }
        return mReferrer != null ? new android.net.Uri.Builder().scheme("android-app").authority(mReferrer).build() : null;
    }
    public int getTaskId() { return 1; }
    public final void setResult(int code) { mResultCode = code; mResultData = null; }
    public final void setResult(int code, Intent data) { mResultCode = code; mResultData = data; }
    @Override public void startActivity(Intent i) { startActivityForResult(i, -1); }
    @Override public void startActivity(Intent i, Bundle o) { startActivityForResult(i, -1, o); }
    @Override public void startActivities(Intent[] i) { startActivities(i, null); }
    @Override public void startActivities(Intent[] i, Bundle o) { instrumentation().execStartActivities(this, null, mToken, this, i, o); }
    public void startActivityForResult(Intent i, int request) { startActivityForResult(i, request, null); }
    public void startActivityForResult(Intent i, int request, Bundle o) {
        if (mParent != null) { mParent.startActivityFromChild(this, i, request, o); return; }
        // The referrer this activity gives what it starts, put in the intent as Instrumentation.execStartActivity puts it.
        android.net.Uri referrer = onProvideReferrer();
        if (referrer != null && i != null) i.putExtra(Intent.EXTRA_REFERRER, referrer);
        if (request >= 0 && !windowShown() && megler.Manifest.resolve(i) != null) mStartedActivity = true;
        final Instrumentation.ActivityResult at_once = (mInstrumentation != null ? mInstrumentation : instrumentation()).execStartActivity(this, null, mToken, this, i, request, o);
        if (at_once != null && request >= 0)
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> meglerActivityResult(request, at_once.getResultCode(), at_once.getResultData()));
    }
    public void startActivityFromChild(Activity child, Intent i, int request) { startActivityFromChild(child, i, request, null); }
    public void startActivityFromFragment(Fragment f, Intent i, int request) { meglerFragmentRequest(request, f); startActivityForResult(i, request); }
    public boolean startActivityIfNeeded(Intent i, int request) { return startActivityIfNeeded(i, request, null); }
    /** Not where this very page is what the intent names: it takes it itself then (ActivityStarter, START_FLAG_ONLY_IF_NEEDED). */
    public boolean startActivityIfNeeded(Intent i, int request, Bundle o) {
        final ComponentName to = i.getComponent() != null ? i.getComponent() : i.resolveActivity(getPackageManager());
        if (to != null && to.equals(mComponent)) return false;
        startActivityForResult(i, request, o);
        return true;
    }
    public boolean startNextMatchingActivity(Intent i) { return false; }
    /*
     * An IntentSender of a PendingIntent for an activity (IntentSender.meglerOf) starts that activity from this one, as Android
     * does: the fill-in intent's extras added, its flags as the mask and values say (FLAG_ACTIVITY_FORWARD_RESULT among them:
     * megler.AppRunner). GmsCore's sign-in unpacks its screen's PendingIntent so (UnpackingRedirectActivity), and these did
     * nothing: the sign-in ended at once, as cancelled. An IntentSender of anything else is sent.
     */
    public void startIntentSenderForResult(IntentSender s, int request, Intent fill, int mask, int values, int extra) throws IntentSender.SendIntentException {
        startIntentSenderForResult(s, request, fill, mask, values, extra, null);
    }
    public void startIntentSenderForResult(IntentSender s, int request, Intent fill, int mask, int values, int extra, Bundle o) throws IntentSender.SendIntentException {
        PendingIntent p = s == null ? null : s.meglerPending();
        if (p == null || !p.isActivity()) {
            if (s != null) s.sendIntent(this, 0, fill, null, null);
            return;
        }
        Intent i = p.meglerFilled(fill);
        if (!p.isImmutable()) {
            int safeMask = mask & ~Intent.IMMUTABLE_FLAGS;
            i.setFlags((i.getFlags() & ~safeMask) | (values & safeMask));
        }
        startActivityForResult(i, request, o);
    }
    public void finish() {
        // (A child activity's finish is its group's to do, as Android's: finishFromChild, which finishes the group.)
        if (mParent != null) { mParent.finishFromChild(this); return; }
        if (mFinished) return;
        // (Back never closes the app on the phone: a last activity that finishes while its Back key is handled goes to the back, as Back on a task's root does.)
        if (megler.AppRunner.backJustHandled() && megler.AppRunner.top() == this && megler.AppRunner.stackSize() == 1) { megler.AppRunner.moveTaskToBack(this, true); return; }
        mFinished = true;
        // the app's last activity going ends the app: say where from, which is often all a log has to explain it
        if (megler.AppRunner.top() == this && megler.AppRunner.stackSize() == 1) android.util.Log.i("Megler", "the last activity finishes", new Throwable("finish() called from"));
        megler.AppRunner.finish(this);
    }
    public void finishAffinity() {
        if (megler.AppRunner.backJustHandled() && megler.AppRunner.finishAffinityEnds(this)) { megler.AppRunner.moveTaskToBack(this, true); return; }
        megler.AppRunner.finishAffinity(this);
    }
    public void finishAndRemoveTask() { finishAffinity(); }
    public void finishAfterTransition() { finish(); }
    /** Those it asked with this request finish, wherever they are in the stack; it hears RESULT_CANCELED of them. */
    public void finishActivity(int request) { megler.AppRunner.finishAsked(this, request); }
    public void finishFromChild(Activity child) { finish(); }
    /**
     * Up to the page `up` names, as Android's Task.navigateUpTo: where the app has it in the stack, those over it finish -- this one with its own result --, and it is given the intent, or, of launch mode
     * standard, another of it is made in its place. True then; where it is not there, this one alone finishes. (It finished alone always until 0.1.0.1046: the arrow of a page reached over two others led
     * to the one before it, not where the app's manifest says.)
     */
    public boolean navigateUpTo(Intent up) {
        if (mParent != null) return mParent.navigateUpToFromChild(this, up);
        if (up.getComponent() == null) {
            final ComponentName to = up.resolveActivity(getPackageManager());
            if (to == null) return false;
            up = new Intent(up).setComponent(to);
        }
        return megler.AppRunner.navigateUpTo(this, up);
    }
    /** The arrow of an action bar that shows home as up: the page this one's manifest names (Android's own code). */
    public boolean onNavigateUp() {
        final Intent up = getParentActivityIntent();
        if (up == null) return false;
        if (mInfo.taskAffinity == null) {
            finish();
        } else if (shouldUpRecreateTask(up)) {
            final TaskStackBuilder b = TaskStackBuilder.create(this);
            onCreateNavigateUpTaskStack(b);
            onPrepareNavigateUpTaskStack(b);
            b.startActivities();
            // (A result to give keeps those under it, which finishAffinity would take along.)
            if (mResultCode != RESULT_CANCELED || mResultData != null) finish();
            else finishAffinity();
        } else {
            navigateUpTo(up);
        }
        return true;
    }
    public boolean onNavigateUpFromChild(Activity child) { return onNavigateUp(); }
    public void onCreateNavigateUpTaskStack(TaskStackBuilder b) { b.addParentStack(this); }
    public void onPrepareNavigateUpTaskStack(TaskStackBuilder b) { }
    /** Whether going up there begins a task of the app's own: where this one stands in another app's, which opened it. */
    public boolean shouldUpRecreateTask(Intent target) {
        ComponentName to = target.getComponent();
        if (to == null) to = target.resolveActivity(getPackageManager());
        if (to == null) return false;
        try {
            final String affinity = getPackageManager().getActivityInfo(to, 0).taskAffinity;
            return affinity != null && megler.AppRunner.inAnotherTask(this, affinity);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) { return false; }
    }
    /** What its manifest names above it (android:parentActivityName): a main activity's intent where that one has none above itself. */
    public Intent getParentActivityIntent() {
        final megler.Manifest.Component own = mInfo != null && "activity-alias".equals(mInfo.kind) ? megler.Manifest.activity(mInfo.parentActivity) : mInfo;
        if (own == null || own.parentActivity == null || own.parentActivity.isEmpty()) return null;
        final ComponentName target = new ComponentName(this, own.parentActivity);
        final megler.Manifest.Component above = megler.Manifest.activity(own.parentActivity);
        if (above == null && megler.Manifest.activity(own.name) == own) {
            android.util.Log.e("Activity", "getParentActivityIntent: bad parentActivityName '" + own.parentActivity + "' in manifest");
            return null;
        }
        return above == null || above.parentActivity == null ? Intent.makeMainActivity(target) : new Intent().setComponent(target);
    }
    public boolean moveTaskToBack(boolean nonRoot) { return megler.AppRunner.moveTaskToBack(this, nonRoot); }
    public boolean navigateUpToFromChild(Activity child, Intent up) { return navigateUpTo(up); }
    /* A request of permissions is being answered (megler.Permissions): another meanwhile is told it was cancelled, as on Android. */
    private boolean mHasCurrentPermissionsRequest;
    public final void requestPermissions(String[] perms, int request) { meglerRequestPermissions(perms, request, null); }
    /* Megler: a request, the activity's own or a fragment's (`fragment`, whose onRequestPermissionsResult hears it). */
    public final void meglerRequestPermissions(String[] perms, int request, Object fragment) {
        if (request < 0) throw new IllegalArgumentException("requestCode should be >= 0");
        if (mHasCurrentPermissionsRequest) {
            android.util.Log.w("Activity", "Can request only one set of permissions at a time");
            // Dispatch the callback with empty arrays which means a cancellation.
            if (fragment instanceof Fragment) ((Fragment) fragment).onRequestPermissionsResult(request, new String[0], new int[0]);
            else onRequestPermissionsResult(request, new String[0], new int[0]);
            return;
        }
        if (perms == null || perms.length == 0) throw new IllegalArgumentException("permission cannot be null or empty");
        mHasCurrentPermissionsRequest = true;
        try { megler.Permissions.request(this, perms.clone(), request, fragment); }
        catch (RuntimeException | Error e) { mHasCurrentPermissionsRequest = false; throw e; }
    }
    /*
     * Megler: what megler.Permissions answered, on the main thread. Where the user's answer changed something (`asked`) the
     * activity is paused around it and resumed after it, as Android's permission dialog, an activity of its own over this
     * one, pauses it and gives the result before onResume: an app that opens the camera in onResume once it may finds it
     * may. An activity destroyed meanwhile hears nothing.
     */
    public final void meglerPermissionsResult(int request, String[] perms, int[] results, Object fragment, boolean asked) {
        mHasCurrentPermissionsRequest = false;
        if (mDestroyed) return;
        boolean up = asked && isResumedMegler();
        if (up) meglerPause();
        if (fragment instanceof Fragment) ((Fragment) fragment).onRequestPermissionsResult(request, perms, results);
        else onRequestPermissionsResult(request, perms, results, android.content.Context.DEVICE_ID_DEFAULT);
        if (up) meglerResume();
    }
    public boolean shouldShowRequestPermissionRationale(String p) { return megler.Permissions.shouldShowRationale(p); }
    public SharedPreferences getPreferences(int mode) { return getSharedPreferences(getLocalClassName(), mode); }
    /*
     * As Android's: at once on the activity's UI thread, which attach makes the thread it runs on; before that, and on any
     * other thread, posted to the main thread's queue. react-native-splash-screen's SplashScreen.show() is called from an
     * activity's constructor and builds its dialog in the action: run at once there, the dialog was made with no context
     * and the app ended (issue #53).
     */
    public void runOnUiThread(Runnable r) { if (Thread.currentThread() == mUiThread) r.run(); else mHandler.post(r); }
    private Thread mUiThread; // set by meglerAttach, as Activity.attach sets it
    /*
     * A query through the activity, as Android's managedQuery (deprecated since Android 3.0, still there): the content
     * resolver's query. Android also deactivated and requeried such a cursor with the activity's stops and starts; here it is
     * the app's to close, which code that still uses managedQuery reads as a plain cursor. It was a stub giving null: ColorNote
     * 1.6.6 counts its notes from it as its list opens, and ended there (a NullPointerException on Cursor.getCount).
     */
    public final android.database.Cursor managedQuery(android.net.Uri uri, String[] projection, String selection, String sortOrder) {
        return managedQuery(uri, projection, selection, null, sortOrder);
    }
    public final android.database.Cursor managedQuery(android.net.Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        android.database.Cursor c = getContentResolver().query(uri, projection, selection, selectionArgs, sortOrder);
        if (c != null) startManagingCursor(c);
        return c;
    }
    public void startManagingCursor(android.database.Cursor c) {}
    public void stopManagingCursor(android.database.Cursor c) {}
    public final Cursor_ managedQueryMegler() { return null; }
    interface Cursor_ {}
    public FragmentManager getFragmentManager() { return mFragments.getFragmentManager(); }
    public final Fragment meglerFragmentByWho(String who) { return mFragments.findFragmentByWho(who); }
    public void onAttachFragment(Fragment f) {}
    public LoaderManager getLoaderManager() { return mFragments.getLoaderManager(); }
    /*
     * The activity's managed dialogs (showDialog, dismissDialog, removeDialog), as Android keeps them: made once by
     * onCreateDialog(id, args), kept by id, prepared (onPrepareDialog) and shown at each showDialog. They did nothing here:
     * WhatsApp asks "is this the right number?" through showDialog(21) when one taps Next on its phone number, and nothing
     * came up, so the registration went no further. And saved with the activity, each as it is and with the arguments it was
     * asked for with, and made again in the one that takes its place: a dialog was gone once the screen had been turned, until
     * 2026-12-29.
     */
    private android.util.SparseArray<Dialog> mManagedDialogs;
    private android.util.SparseArray<Bundle> mManagedArgs;
    private static final String SAVED_DIALOGS_TAG = "android:savedDialogs", SAVED_DIALOG_IDS_KEY = "android:savedDialogIds", SAVED_DIALOG_KEY_PREFIX = "android:dialog_",
            SAVED_DIALOG_ARGS_KEY_PREFIX = "android:dialog_args_";
    private Dialog createDialog(int id, Bundle state, Bundle args) {
        final Dialog d = onCreateDialog(id, args);
        if (d != null) d.dispatchOnCreate(state);
        return d;
    }
    private void saveManagedDialogs(Bundle out) {
        if (mManagedDialogs == null || mManagedDialogs.size() == 0) return;
        final Bundle all = new Bundle();
        final int[] ids = new int[mManagedDialogs.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = mManagedDialogs.keyAt(i);
            all.putBundle(SAVED_DIALOG_KEY_PREFIX + ids[i], mManagedDialogs.valueAt(i).onSaveInstanceState());
            final Bundle args = mManagedArgs != null ? mManagedArgs.get(ids[i]) : null;
            if (args != null) all.putBundle(SAVED_DIALOG_ARGS_KEY_PREFIX + ids[i], args);
        }
        all.putIntArray(SAVED_DIALOG_IDS_KEY, ids);
        out.putBundle(SAVED_DIALOGS_TAG, all);
    }
    private void restoreManagedDialogs(Bundle state) {
        final Bundle all = state.getBundle(SAVED_DIALOGS_TAG);
        final int[] ids = all != null ? all.getIntArray(SAVED_DIALOG_IDS_KEY) : null;
        if (ids == null) return;
        mManagedDialogs = new android.util.SparseArray<>();
        for (int id : ids) {
            final Bundle its = all.getBundle(SAVED_DIALOG_KEY_PREFIX + id), args = all.getBundle(SAVED_DIALOG_ARGS_KEY_PREFIX + id);
            final Dialog d = its != null ? createDialog(id, its, args) : null;
            if (d == null) continue;
            kept(id, d, args);
            onPrepareDialog(id, d, args);
            d.onRestoreInstanceState(its);
        }
    }
    private void kept(int id, Dialog d, Bundle args) {
        mManagedDialogs.put(id, d);
        if (args != null && mManagedArgs == null) mManagedArgs = new android.util.SparseArray<>();
        if (mManagedArgs != null) mManagedArgs.put(id, args);
    }
    public final void showDialog(int id) { showDialog(id, null); }
    public final boolean showDialog(int id, Bundle args) {
        if (mManagedDialogs == null) mManagedDialogs = new android.util.SparseArray<>();
        Dialog d = mManagedDialogs.get(id);
        if (d == null) {
            d = createDialog(id, null, args);
            if (d == null) return false;
        }
        kept(id, d, args);
        onPrepareDialog(id, d, args);
        d.show();
        return true;
    }
    public void dismissDialog(int id) {
        Dialog d = mManagedDialogs == null ? null : mManagedDialogs.get(id);
        if (d == null) throw new IllegalArgumentException("no dialog with id " + id + " was ever shown via Activity#showDialog");
        d.dismiss();
    }
    public void removeDialog(int id) {
        Dialog d = mManagedDialogs == null ? null : mManagedDialogs.get(id);
        if (d == null) return;
        d.dismiss();
        mManagedDialogs.remove(id);
        if (mManagedArgs != null) mManagedArgs.remove(id);
    }
    protected Dialog onCreateDialog(int id) { return null; }
    protected Dialog onCreateDialog(int id, Bundle args) { return onCreateDialog(id); }
    protected void onPrepareDialog(int id, Dialog dialog) { dialog.setOwnerActivity(this); }
    protected void onPrepareDialog(int id, Dialog dialog, Bundle args) { onPrepareDialog(id, dialog); }
    public boolean releaseInstance() { return false; }
    public void setLocusContext(android.content.LocusId id, Bundle b) {}
    public boolean showAssist(Bundle args) { return false; }
    public android.view.DragAndDropPermissions requestDragAndDropPermissions(DragEvent e) { return null; }
    public void startLockTask() {}
    public void stopLockTask() {}
    public void setDisablePreviewScreenshots(boolean d) {}
    /*
     * The app's search: Android's search dialog over this activity, whose query goes to the activity its description names (SearchManager, SearchDialog, megler.Searchables). None
     * was opened until 2026-12-29.
     */
    private SearchManager mSearchManager;
    private SearchEvent mSearchEvent;
    private SearchManager searchManager() { if (mSearchManager == null) mSearchManager = new SearchManager(this, null); return mSearchManager; }
    public void triggerSearch(String query, Bundle appSearchData) { searchManager().triggerSearch(query, getComponentName(), appSearchData); }
    public void startSearch(String initialQuery, boolean selectInitialQuery, Bundle appSearchData, boolean globalSearch) {
        searchManager().startSearch(initialQuery, selectInitialQuery, getComponentName(), appSearchData, globalSearch);
    }
    public void takeKeyEvents(boolean b) { getWindow().takeKeyEvents(b); }
    public void registerScreenCaptureCallback(java.util.concurrent.Executor e, ScreenCaptureCallback cb) {}
    public void unregisterScreenCaptureCallback(ScreenCaptureCallback cb) {}

    // ---- events
    public boolean dispatchKeyEvent(KeyEvent e) {
        onUserInteraction();
        if (e.getKeyCode() == KeyEvent.KEYCODE_MENU && mActionBar != null && mActionBar.onMenuKeyEvent(e)) return true;
        Window w = getWindow();
        if (w.superDispatchKeyEvent(e)) return true;
        View decor = w.peekDecorView();
        return e.dispatch(this, decor != null ? decor.getKeyDispatcherState() : null, this);
    }
    public boolean dispatchKeyShortcutEvent(KeyEvent e) {
        onUserInteraction();
        return getWindow().superDispatchKeyShortcutEvent(e) || onKeyShortcut(e.getKeyCode(), e);
    }
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) onUserInteraction();
        if (getWindow().superDispatchTouchEvent(e)) return true;
        return onTouchEvent(e);
    }
    public boolean dispatchTrackballEvent(MotionEvent e) { onUserInteraction(); return getWindow().superDispatchTrackballEvent(e) || onTrackballEvent(e); }
    public boolean dispatchGenericMotionEvent(MotionEvent e) { if (getWindow().superDispatchGenericMotionEvent(e)) return true; return onGenericMotionEvent(e); }
    public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent e) { return false; }
    public boolean onTouchEvent(MotionEvent e) {
        if (getWindow().shouldCloseOnTouch(this, e)) { finish(); return true; }
        return false;
    }
    public boolean onTrackballEvent(MotionEvent e) { return false; }
    public boolean onGenericMotionEvent(MotionEvent e) { return false; }
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK) { e.startTracking(); return true; }
        return false;
    }
    public boolean onKeyLongPress(int code, KeyEvent e) { return false; }
    public boolean onKeyUp(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK && e.isTracking() && !e.isCanceled()) { onBackPressed(); return true; }
        return false;
    }
    public boolean onKeyMultiple(int code, int n, KeyEvent e) { return false; }
    public boolean onKeyShortcut(int code, KeyEvent e) {
        android.app.ActionBar bar = getActionBar();
        return bar != null && bar.onKeyShortcut(code, e);
    }
    public void onBackPressed() {
        if (mActionBar != null && mActionBar.collapseActionView()) return;
        final FragmentManager fragments = mFragments.getFragmentManager();
        if (!fragments.isStateSaved() && fragments.popBackStackImmediate()) return;
        // Android 12 and later: Back on the task's root activity sends the task to the back, as Home does, instead of
        // finishing it (ActivityClientController.onBackPressed); the activity is stopped, not destroyed (megler.AppRunner).
        if (isTaskRoot()) { megler.AppRunner.moveTaskToBack(this, true); return; }
        finishAfterTransition();
    }
    public boolean onSearchRequested() { startSearch(null, false, null, false); return true; }
    public boolean onSearchRequested(SearchEvent e) {
        mSearchEvent = e;
        final boolean opened = onSearchRequested();
        mSearchEvent = null;
        return opened;
    }
    public final SearchEvent getSearchEvent() { return mSearchEvent; }
    public void onPointerCaptureChanged(boolean c) {}
    public void onProvideAssistData(Bundle d) {}
    public void onProvideKeyboardShortcuts(java.util.List<KeyboardShortcutGroup> d, Menu m, int dev) {}
    public void onGetDirectActions(android.os.CancellationSignal s, java.util.function.Consumer<java.util.List<Object>> c) {}

    // ---- menus (no on-screen menu: the options menu is created so apps can find their items, and the menu key can open it later)
    public View onCreatePanelView(int f) { return null; }
    // (The options menu is the activity's and its fragments', as Android's Activity asks its FragmentManager for theirs.)
    public boolean onCreatePanelMenu(int f, Menu m) {
        if (f != Window.FEATURE_OPTIONS_PANEL) return false;
        boolean show = onCreateOptionsMenu(m);
        show |= mFragments.dispatchCreateOptionsMenu(m, getMenuInflater());
        return show;
    }
    public boolean onPreparePanel(int f, View v, Menu m) {
        if (f != Window.FEATURE_OPTIONS_PANEL || m == null) return true;
        boolean show = onPrepareOptionsMenu(m);
        show |= mFragments.dispatchPrepareOptionsMenu(m);
        return show;
    }
    public boolean onMenuOpened(int f, Menu m) { return true; }
    public boolean onMenuItemSelected(int f, MenuItem item) {
        if (f == Window.FEATURE_CONTEXT_MENU) return onContextItemSelected(item) || mFragments.dispatchContextItemSelected(item);
        if (f != Window.FEATURE_OPTIONS_PANEL) return false;
        return onOptionsItemSelected(item) || mFragments.dispatchOptionsItemSelected(item);
    }
    public void onPanelClosed(int f, Menu m) { if (f == Window.FEATURE_CONTEXT_MENU) onContextMenuClosed(m); else if (f == Window.FEATURE_OPTIONS_PANEL) { mFragments.dispatchOptionsMenuClosed(m); onOptionsMenuClosed(m); } }
    public boolean onCreateOptionsMenu(Menu m) { return true; }
    public boolean onPrepareOptionsMenu(Menu m) { return true; }
    public boolean onOptionsItemSelected(MenuItem item) { if (item.getItemId() == android.R.id.home && mInfo != null && mInfo.parentActivity != null) return onNavigateUp(); return false; }
    public void onOptionsMenuClosed(Menu m) {}
    public void openOptionsMenu() { if (mActionBar == null || !mActionBar.openOptionsMenu()) getWindow().openPanel(Window.FEATURE_OPTIONS_PANEL, null); }
    public void closeOptionsMenu() { if (mActionBar == null || !mActionBar.closeOptionsMenu()) getWindow().closePanel(Window.FEATURE_OPTIONS_PANEL); }
    public void invalidateOptionsMenu() { if (mActionBar == null || !mActionBar.invalidateOptionsMenu()) getWindow().invalidatePanelMenu(Window.FEATURE_OPTIONS_PANEL); }
    public void onCreateContextMenu(ContextMenu m, View v, ContextMenu.ContextMenuInfo i) {}
    public void registerForContextMenu(View v) { v.setOnCreateContextMenuListener(this); }
    public void unregisterForContextMenu(View v) { v.setOnCreateContextMenuListener(null); }
    public void openContextMenu(View v) { v.showContextMenu(); }
    public void closeContextMenu() { getWindow().closePanel(Window.FEATURE_CONTEXT_MENU); }
    public boolean onContextItemSelected(MenuItem item) { return false; }
    public void onContextMenuClosed(Menu m) {}
    /* The window's own (megler.ActionModes), which asks onWindowStartingActionMode first and puts the contextual bar where the
       action bar is. */
    public ActionMode startActionMode(ActionMode.Callback cb) { return getWindow().getDecorView().startActionMode(cb); }
    public ActionMode startActionMode(ActionMode.Callback cb, int type) { return getWindow().getDecorView().startActionMode(cb, type); }
    public ActionMode onWindowStartingActionMode(ActionMode.Callback cb) { return null; }
    public ActionMode onWindowStartingActionMode(ActionMode.Callback cb, int type) { return onWindowStartingActionMode(cb); }
    public void onActionModeStarted(ActionMode m) {}
    public void onActionModeFinished(ActionMode m) {}

    // ---- LayoutInflater.Factory2 (fragments in layouts)
    public View onCreateView(String name, Context c, android.util.AttributeSet a) { return null; }
    public View onCreateView(View parent, String name, Context c, android.util.AttributeSet a) {
        if (!"fragment".equals(name)) return onCreateView(name, c, a);
        return mFragments.onCreateView(parent, name, c, a);
    }
    public void dump(String prefix, java.io.FileDescriptor fd, java.io.PrintWriter w, String[] args) {}
    /** What the fragments ask of the activity they are in (Android's Activity.HostCallbacks). */
    class HostCallbacks extends FragmentHostCallback<Activity> {
        HostCallbacks() { super(Activity.this); }
        @Override public void onDump(String prefix, java.io.FileDescriptor fd, java.io.PrintWriter writer, String[] args) { Activity.this.dump(prefix, fd, writer, args); }
        @Override public boolean onShouldSaveFragmentState(Fragment fragment) { return !isFinishing(); }
        @Override public LayoutInflater onGetLayoutInflater() {
            final LayoutInflater result = Activity.this.getLayoutInflater();
            return onUseFragmentManagerInflaterFactory() ? result.cloneInContext(Activity.this) : result;
        }
        /* (The inflater a fragment's view is made with makes the fragments in it as the fragment's own.) */
        @Override public boolean onUseFragmentManagerInflaterFactory() { return getApplicationInfo().targetSdkVersion >= android.os.Build.VERSION_CODES.LOLLIPOP; }
        @Override public Activity onGetHost() { return Activity.this; }
        @Override public void onInvalidateOptionsMenu() { Activity.this.invalidateOptionsMenu(); }
        @Override public void onStartActivityFromFragment(Fragment fragment, Intent intent, int requestCode, Bundle options) { Activity.this.startActivityFromFragment(fragment, intent, requestCode, options); }
        @Override public void onStartActivityAsUserFromFragment(Fragment fragment, Intent intent, int requestCode, Bundle options, android.os.UserHandle user) {
            Activity.this.startActivityFromFragment(fragment, intent, requestCode, options);
        }
        @Override public void onStartIntentSenderFromFragment(Fragment fragment, IntentSender intent, int requestCode, Intent fillInIntent, int flagsMask, int flagsValues, int extraFlags,
                Bundle options) throws IntentSender.SendIntentException {
            meglerFragmentRequest(requestCode, fragment);
            startIntentSenderForResult(intent, requestCode, fillInIntent, flagsMask, flagsValues, extraFlags, options);
        }
        @Override public void onRequestPermissionsFromFragment(Fragment fragment, String[] permissions, int requestCode) { meglerRequestPermissions(permissions, requestCode, fragment); }
        @Override public boolean onHasWindowAnimations() { return getWindow() != null; }
        @Override public int onGetWindowAnimations() { final Window w = getWindow(); return w == null ? 0 : w.getAttributes().windowAnimations; }
        @Override public void onAttachFragment(Fragment fragment) { Activity.this.onAttachFragment(fragment); }
        @Override public <T extends View> T onFindViewById(int id) { return Activity.this.findViewById(id); }
        @Override public boolean onHasView() { final Window w = getWindow(); return w != null && w.peekDecorView() != null; }
    }
    // ---- platform API stubs (tools/compat/genstubs.py)
    public interface ScreenCaptureCallback {
        void onScreenCaptured();
    }
            // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
            private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
            public static final int DONT_FINISH_TASK_WITH_ACTIVITY = 0;
            public static final java.lang.String DUMP_ARG_AUTOFILL = "--autofill";
            public static final java.lang.String DUMP_ARG_CONTENT_CAPTURE = "--contentcapture";
            public static final java.lang.String DUMP_ARG_DUMP_DUMPABLE = "--dump-dumpable";
            public static final java.lang.String DUMP_ARG_LIST_DUMPABLES = "--list-dumpables";
            public static final java.lang.String DUMP_ARG_TRANSLATION = "--translation";
            public static final int FINISH_TASK_WITH_ACTIVITY = 2;
            public static final int FINISH_TASK_WITH_ROOT_ACTIVITY = 1;
            public static final int FULLSCREEN_MODE_REQUEST_ENTER = 1;
            public static final int FULLSCREEN_MODE_REQUEST_EXIT = 0;
            public boolean addDumpable(android.util.Dumpable p0) { return false; }
            public boolean canStartActivityForResult() { return true; }
            public android.content.ComponentName contentCaptureClientGetComponentName() { return null; }
            public void convertFromTranslucent() {}
            public boolean convertToTranslucent(android.app.Activity.TranslucentConversionListener p0, android.app.ActivityOptions p1) { return false; }
            public android.app.PendingIntent createPendingResult(int p0, android.content.Intent p1, int p2) { return null; }
            public void dismissKeyboardShortcutsHelper() {}
            public void dispatchEnterAnimationComplete() {}
            public void dumpInternal(java.lang.String p0, java.io.FileDescriptor p1, java.io.PrintWriter p2, java.lang.String[] p3) {}
            public void enableTaskLocaleOverride() {}
            public void finishActivityFromChild(android.app.Activity p0, int p1) {}
            public android.content.pm.ActivityInfo getActivityInfo() { return null; }
            public android.app.ActivityThread getActivityThread() { return null; }
            public android.os.IBinder getActivityToken() { return mToken; }
            public android.os.IBinder getAssistToken() { return null; }
            public android.view.autofill.AutofillManager.AutofillClient getAutofillClient() { return null; }
            public android.app.ComponentCaller getCaller() { return null; }
            public int getChangingConfigurations() { return mChangingConfigurations ? mChangingConfigFlags : 0; }
            public android.view.contentcapture.ContentCaptureManager.ContentCaptureClient getContentCaptureClient() { return null; }
            public android.transition.Scene getContentScene() { return null; }
            public android.transition.TransitionManager getContentTransitionManager() { return (android.transition.TransitionManager) megler.Fill.get(meglerFill, "ContentTransitionManager"); }
            public android.app.ComponentCaller getCurrentCaller() { return null; }
            public android.app.ComponentCaller getInitialCaller() { return null; }
            public int getMaxNumPictureInPictureActions() { return 0; }
            public android.media.session.MediaController getMediaController() { return (android.media.session.MediaController) megler.Fill.get(meglerFill, "MediaController"); }
            public int getNextAutofillId() { return 0; }
            public android.os.IBinder getShareableActivityToken() { return null; }
            public android.app.VoiceInteractor getVoiceInteractor() { return null; }
            public boolean isBackgroundVisibleBehind() { return false; }
            public boolean isHandoffEnabled() { return (megler.Fill.get(meglerFill, "HandoffEnabled") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "HandoffEnabled") : false); }
            public boolean isHandoffFullTaskRecreationAllowed() { return false; }
            public boolean isOverlayWithDecorCaptionEnabled() { return (megler.Fill.get(meglerFill, "OverlayWithDecorCaptionEnabled") instanceof Boolean ? (Boolean) megler.Fill.get(meglerFill, "OverlayWithDecorCaptionEnabled") : false); }
            public boolean isVisibleForAutofill() { return false; }
            public void onActivityResult(int request, int result, Intent data, android.app.ComponentCaller caller) { onActivityResult(request, result, data); }
            public void onBackgroundVisibleBehindChanged(boolean p0) {}
            public boolean onCreateThumbnail(android.graphics.Bitmap p0, android.graphics.Canvas p1) { return false; }
            public void onLocalVoiceInteractionStopped() {}
            public void onMovedToDisplay(int p0, android.content.res.Configuration p1) {}
            public void onNewIntent(Intent intent, android.app.ComponentCaller caller) { onNewIntent(intent); }
            public void onNewSceneTransitionInfo(android.app.ActivityOptions.SceneTransitionInfo p0) {}
            public void onPerformDirectAction(java.lang.String p0, android.os.Bundle p1, android.os.CancellationSignal p2, java.util.function.Consumer p3) {}
            public boolean onPictureInPictureRequested() { return false; }
            public void onPictureInPictureUiStateChanged(android.app.PictureInPictureUiState p0) {}
            public void onPostCreate(android.os.Bundle p0, android.os.PersistableBundle p1) {}
            public void onProvideAssistContent(android.app.assist.AssistContent p0) {}
            public android.net.Uri onProvideReferrer() { return null; }
            public void onRequestPermissionsResult(int request, String[] perms, int[] results, int deviceId) { onRequestPermissionsResult(request, perms, results); }
            public void onRestoreInstanceState(android.os.Bundle p0, android.os.PersistableBundle p1) {}
            public void onStateNotSaved() {}
            public void onVisibleBehindCanceled() {}
            public void onWindowDismissed(boolean p0, boolean p1) {}
            public void requestFullscreenMode(int p0, android.os.OutcomeReceiver p1) {}
            public void requestOpenInBrowserEducation() {}
            public void requestPermissions(java.lang.String[] p0, int p1, int p2) { requestPermissions(p0, p1); }
            public void requestShowKeyboardShortcuts() {}
            public boolean requestVisibleBehind(boolean p0) { return false; }
            public void setActivityRecordInputSinkEnabled(boolean p0) {}
            public void setAllowCrossUidActivitySwitchFromBelow(boolean p0) {}
            public void setContentTransitionManager(android.transition.TransitionManager p0) { meglerFill = megler.Fill.put(meglerFill, "ContentTransitionManager", p0); }
            public void setFeatureDrawableAlpha(int p0, int p1) {}
            public void setFeatureDrawableUri(int p0, android.net.Uri p1) {}
            public void setFinishOnTouchOutside(boolean finish) { getWindow().setCloseOnTouchOutside(finish); }
            public void setForceSendResultForMediaProjection() {}
            public void setHandoffEnabled(boolean p0, boolean p1) {}
            public void setIntent(android.content.Intent p0, android.app.ComponentCaller p1) {}
            public void setMediaController(android.media.session.MediaController p0) { meglerFill = megler.Fill.put(meglerFill, "MediaController", p0); }
            public void setOverlayWithDecorCaptionEnabled(boolean p0) { meglerFill = megler.Fill.put(meglerFill, "OverlayWithDecorCaptionEnabled", Boolean.valueOf(p0)); }
            public void setPersistent(boolean p0) {}
            public void setSecondaryProgress(int p0) {}
            public void setShouldDockBigOverlays(boolean p0) {}
            public boolean setTranslucent(boolean p0) { return false; }
            public void setVrModeEnabled(boolean p0, android.content.ComponentName p1) {}
            public boolean shouldDockBigOverlays() { return false; }
            public boolean shouldShowRequestPermissionRationale(java.lang.String p0, int p1) { return shouldShowRequestPermissionRationale(p0); }
            public void showLockTaskEscapeMessage() {}
            public void startActivityAsCaller(android.content.Intent p0, android.os.Bundle p1, boolean p2, int p3) {}
            public void startActivityAsCaller(android.content.Intent p0, android.os.Bundle p1, boolean p2, int p3, int p4) {}
            public void startActivityAsUser(android.content.Intent p0, android.os.Bundle p1, android.os.UserHandle p2) {
                // the phone has one user
                startActivity(p0, p1);
            }
            public void startActivityAsUser(android.content.Intent p0, android.os.UserHandle p1) {
                // the phone has one user
                startActivity(p0);
            }
            /**
             * What a view asks for a result of its own (View.startActivityForResult: a text's words given to a translator): the result is that
             * view's onActivityResult's, found by its name in the activity's windows, as Android's dispatchActivityResult gives it. Nothing started.
             */
            @Override public void startActivityForResult(final java.lang.String who, android.content.Intent i, final int request, android.os.Bundle o) {
                android.net.Uri referrer = onProvideReferrer();
                if (referrer != null && i != null) i.putExtra(Intent.EXTRA_REFERRER, referrer);
                int code = -1;
                if (request >= 0 && who != null) {
                    code = MEGLER_REQUESTS + (sMeglerNextRequest++ & 0xffff);
                    sMeglerRequests.put(code, (result, data) -> {
                        for (megler.ViewRoot r : new java.util.ArrayList<>(megler.ViewRoot.roots())) {
                            final View v = r.getView();
                            if (v != null && v.dispatchActivityResult(who, request, result, data)) return;
                        }
                    });
                }
                megler.AppRunner.startActivity(this, i, code, o);
            }
            public void startActivityForResultAsUser(android.content.Intent p0, int p1, android.os.Bundle p2, android.os.UserHandle p3) {
                // the phone has one user
                startActivityForResult(p0, p1, p2);
            }
            public void startActivityForResultAsUser(android.content.Intent p0, int p1, android.os.UserHandle p2) {
                // the phone has one user
                startActivityForResult(p0, p1);
            }
            public void startActivityForResultAsUser(android.content.Intent p0, java.lang.String p1, int p2, android.os.Bundle p3, android.os.UserHandle p4) {
                // the phone has one user
                startActivityForResult(p0, p2, p3);
            }
            public void startActivityFromChild(Activity child, Intent i, int request, Bundle o) {
                if (child == null) { startActivityForResult(i, request, o); return; }
                final Instrumentation.ActivityResult at_once = (mInstrumentation != null ? mInstrumentation : instrumentation()).execStartActivity(this, null, mToken, child, i, request, o);
                if (at_once != null && request >= 0)
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> child.meglerActivityResult(request, at_once.getResultCode(), at_once.getResultData()));
            }
            public void startActivityFromFragment(android.app.Fragment p0, android.content.Intent p1, int p2, android.os.Bundle p3) { meglerFragmentRequest(p2, p0); startActivityForResult(p1, p2, p3); }
            public void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4) { startIntentSender(p0, p1, p2, p3, p4, null); }
            public void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4, android.os.Bundle p5) {
                try { startIntentSenderForResult(p0, -1, p1, p2, p3, p4, p5); } catch (IntentSender.SendIntentException e) { throw new RuntimeException(e); }
            }
            public void startIntentSenderForResult(android.content.IntentSender p0, java.lang.String p1, int p2, android.content.Intent p3, int p4, int p5, android.os.Bundle p6) {}
            public void startIntentSenderForResultInner(android.content.IntentSender p0, java.lang.String p1, int p2, android.content.Intent p3, int p4, int p5, android.os.Bundle p6) {}
            public void startIntentSenderFromChild(android.app.Activity p0, android.content.IntentSender p1, int p2, android.content.Intent p3, int p4, int p5, int p6) {}
            public void startIntentSenderFromChild(android.app.Activity p0, android.content.IntentSender p1, int p2, android.content.Intent p3, int p4, int p5, int p6, android.os.Bundle p7) {}
            public void startLocalVoiceInteraction(android.os.Bundle p0) {}
            public boolean startNextMatchingActivity(android.content.Intent p0, android.os.Bundle p1) { return false; }
            public void stopLocalVoiceInteraction() {}
            public void unregisterRemoteAnimations() {}
            public void updateUiTranslationState(int p0, android.view.translation.TranslationSpec p1, android.view.translation.TranslationSpec p2, java.util.List p3, android.view.translation.UiTranslationSpec p4) {}
            // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public interface TranslucentConversionListener {
        void onTranslucentConversionComplete(boolean p0);
    }
    // ---- end of generated nested classes
}

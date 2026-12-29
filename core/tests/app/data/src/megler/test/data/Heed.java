package megler.test.data;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import java.util.ArrayList;

/** What Android calls of an app's own and nothing here called: found by comparing what apps override with what the framework calls (tools of 2026-12-28). */
final class Heed {
    private Heed() {}
    private static void said(String name, String got, String wanted) { android.util.Log.i("DataTest", name + (wanted.equals(got) ? " ok" : " FAILED: " + got)); }

    /** Those that take their time or the screen, one after another (steps activity-stages, system-ui-flags, audio-focus, told-at-once, transitions, animated-picture-plays, tones, equalizer-panel); then `then`. */
    static void start(Activity a, Runnable then) {
        stages(a, got -> {
            said("activity-stages", got, "create start unsaved resume first there | not-first pause stop before-save save after-save destroy create start unsaved resume first there | "
                + "not-first pause stop destroy");
            said("permission-answered", String.valueOf(Stages.answered), "granted, resumed, laid out");
            systemUi(a, flags -> {
                said("system-ui-flags", flags, "500: window 500 | 504: window 504 bars 4 | 104: window 104 | 100: window 100 bars 0 |");
                focus(a, focus -> {
                    said("audio-focus", focus, "1111111110: a-3 a-2 b-2 b1 a1 a-1");
                    try {
                        first(a, told -> {
                            said("told-at-once", told, "0; 11; null; service true call 0 data true; xy");
                            Moves.start(a, moved -> {
                                said("transitions", moved, Moves.WANTED);
                                Pictures.play(a, played -> {
                                    said("animated-picture-plays", played, Pictures.PLAYED);
                                    tones(heard -> {
                                        said("tones", heard, "true true seen half false released 0");
                                        Sounds.panel(a, panel -> {
                                            said("equalizer-panel", panel, Sounds.PANEL);
                                            ActionBars.start(a, bars -> { said("action-bars", bars, ActionBars.wanted(a)); then.run(); });
                                        });
                                    });
                                });
                            });
                        });
                    } catch (Exception e) {
                        said("told-at-once", e.toString(), "");
                        then.run();
                    }
                });
            });
        });
    }

    /**
     * A generator's tones: a beep of 40 ms, its own length though 150 are asked for; then a dial tone, which has no end of its own, for a quarter of a second. (How much of
     * them was written and how loud, the mixer's lines say: mg_java_tests.c.) A Visualizer on its session sees that one: 425 Hz, the tenth of the 43 Hz its spectrum goes by,
     * at half the volume.
     */
    static void tones(java.util.function.Consumer<String> then) {
        final StringBuilder b = new StringBuilder();
        final android.media.ToneGenerator g = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 50);
        final Handler h = new Handler(Looper.getMainLooper());
        final android.media.audiofx.Visualizer v = new android.media.audiofx.Visualizer(g.getAudioSessionId());
        v.setMeasurementMode(android.media.audiofx.Visualizer.MEASUREMENT_MODE_PEAK_RMS);
        v.setEnabled(true);
        b.append(g.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 150)).append(' ');
        h.postDelayed(() -> {
            final byte[] fft = new byte[v.getCaptureSize()];
            final android.media.audiofx.Visualizer.MeasurementPeakRms m = new android.media.audiofx.Visualizer.MeasurementPeakRms();
            v.setScalingMode(android.media.audiofx.Visualizer.SCALING_MODE_AS_PLAYED);
            v.getFft(fft);
            v.getMeasurementPeakRms(m);
            int at = 0;
            double most = 0;
            for (int i = 1; i < fft.length / 2; i++) { final double much = Math.hypot(fft[2 * i], fft[2 * i + 1]); if (much > most) { most = much; at = i; } }
            b.append(at == 9 || at == 10 || at == 11 ? "seen" : "at " + at).append(' ').append(m.mPeak > -760 && m.mPeak < -620 ? "half" : "peak " + m.mPeak).append(' ');
            v.release();
        }, 580);
        h.postDelayed(() -> b.append(g.startTone(android.media.ToneGenerator.TONE_CDMA_DIAL_TONE_LITE, 250)).append(' '), 400);
        h.postDelayed(() -> {
            b.append(g.startTone(99)).append(' ');
            g.release();
            try { g.startTone(1); } catch (RuntimeException e) { b.append("released "); }
            int left = 0;
            for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("ToneGenerator")) left++;
            then.accept(b.append(left).toString());
        }, 1300);
    }

    /** A group that notes what it is told of the window's system UI. */
    private static final class Page extends FrameLayout {
        final StringBuilder told = new StringBuilder();
        Page(Context c) { super(c); }
        @Override public void onWindowSystemUiVisibilityChanged(int v) { told.append("window ").append(Integer.toHexString(v)).append(' '); super.onWindowSystemUiVisibilityChanged(v); }
    }

    /**
     * The flags of the system UI: of every view that is seen, put together; those given before the window is there as well (an activity's onCreate is before
     * it); told to the views, and the listener told what of the phone's bars is hidden. `then`: what came of it.
     */
    static void systemUi(Activity a, java.util.function.Consumer<String> then) {
        final StringBuilder b = new StringBuilder();
        final Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar);
        final Page page = new Page(a);
        final View one = new View(a), two = new View(a);
        page.addView(one); page.addView(two);
        d.setContentView(page);
        final View decor = d.getWindow().getDecorView();
        page.setOnSystemUiVisibilityChangeListener(v -> page.told.append("bars ").append(Integer.toHexString(v)).append(' '));
        // Before the window: the decor's, and a view's in it.
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        one.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        d.show();
        final ArrayList<Runnable> steps = new ArrayList<>();
        final Runnable says = () -> { b.append(Integer.toHexString(decor.getWindowSystemUiVisibility())).append(": ").append(page.told).append("| "); page.told.setLength(0); };
        steps.add(() -> { says.run(); two.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN); });
        steps.add(() -> { says.run(); one.setVisibility(View.GONE); });
        steps.add(() -> { says.run(); page.removeView(two); });
        steps.add(() -> {
            says.run();
            d.dismiss();
            then.accept(b.toString().trim());
        });
        final Handler h = new Handler(Looper.getMainLooper());
        for (int i = 0; i < steps.size(); i++) h.postDelayed(steps.get(i), 200L * (i + 1));
    }

    /** A page of an app older than Android 5: it takes the insets by its own fitSystemWindows. */
    private static class Older extends FrameLayout {
        final StringBuilder told = new StringBuilder();
        boolean takes;
        Older(Context c) { super(c); }
        @Override protected boolean fitSystemWindows(Rect in) { told.append(in.toShortString()).append(' '); return takes || super.fitSystemWindows(in); }
        boolean ask(Rect in) { return fitSystemWindows(in); }
    }
    static String fits(Activity a) {
        final StringBuilder b = new StringBuilder();
        final Older page = new Older(a), in = new Older(a);
        page.addView(in);
        final WindowInsets w = new WindowInsets.Builder().setSystemWindowInsets(Insets.of(1, 2, 3, 4)).build();
        b.append(page.dispatchApplyWindowInsets(w).isConsumed()).append(' ').append(page.told).append(in.told).append(page.getPaddingTop()).append("; ");
        page.told.setLength(0); in.told.setLength(0);
        // One that takes them: nothing is left for what is in it.
        page.takes = true;
        final WindowInsets left = page.dispatchApplyWindowInsets(w);
        b.append(left.getSystemWindowInsetTop()).append(' ').append(page.told).append(in.told).append("; ");
        page.told.setLength(0); in.told.setLength(0); page.takes = false;
        // As android:fitsSystemWindows has it, the view's own padding is what it takes.
        in.setFitsSystemWindows(true);
        page.dispatchApplyWindowInsets(w);
        b.append(in.getPaddingLeft()).append(in.getPaddingTop()).append(in.getPaddingRight()).append(in.getPaddingBottom()).append("; ");
        // Called by the app itself, it is the insets' own way: the listener is asked.
        in.setFitsSystemWindows(false);
        page.setOnApplyWindowInsetsListener((v, i) -> { b.append("listener ").append(i.getSystemWindowInsetBottom()).append(' '); return i.consumeSystemWindowInsets(); });
        b.append(page.ask(new Rect(0, 0, 0, 9)));
        return b.toString();
    }

    /** A view that draws itself at the strength it is given, and says so. */
    private static final class Own extends View {
        int strength = -1;
        boolean own;
        Own(Context c) { super(c); }
        @Override protected boolean onSetAlpha(int a) { strength = a; return own; }
        @Override protected void onDraw(android.graphics.Canvas c) { c.drawColor(0xFFFFFFFF); }
    }
    static String strength(Activity a) {
        final StringBuilder b = new StringBuilder();
        for (int own = 0; own < 2; own++) {
            final FrameLayout f = new FrameLayout(a);
            final Own v = new Own(a);
            v.own = own != 0;
            f.addView(v, new FrameLayout.LayoutParams(4, 4));
            f.measure(View.MeasureSpec.makeMeasureSpec(4, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(4, View.MeasureSpec.EXACTLY));
            f.layout(0, 0, 4, 4);
            v.setAlpha(0.5f);
            final android.graphics.Bitmap p = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888);
            f.draw(new android.graphics.Canvas(p));
            b.append(v.strength).append(' ').append(v.getAlpha()).append(' ').append(Math.abs((p.getPixel(2, 2) >>> 24) - (own != 0 ? 255 : 128)) <= 1).append("; ");
        }
        return b.toString().trim();
    }

    /** The sound's focus: who asks for it has it, who had it hears what it lost, and has it again as the other lets go. */
    static void focus(Activity a, java.util.function.Consumer<String> then) {
        final android.media.AudioManager m = (android.media.AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
        final int music = android.media.AudioManager.STREAM_MUSIC;
        final StringBuilder b = new StringBuilder();
        final android.media.AudioManager.OnAudioFocusChangeListener one = f -> b.append(" a").append(f), two = f -> b.append(" b").append(f), three = f -> b.append(" c").append(f);
        b.append(m.requestAudioFocus(one, music, android.media.AudioManager.AUDIOFOCUS_GAIN));
        b.append(m.requestAudioFocus(two, music, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK));   // the first goes on quieter
        b.append(m.requestAudioFocus(three, music, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT));          // both wait
        b.append(m.abandonAudioFocus(three));                                                                        // the second has it
        b.append(m.abandonAudioFocus(two));                                                                          // the first has it
        // By a request of Android 8's: for good, which takes the first off the list.
        final android.media.AudioFocusRequest r = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener(two, new Handler(Looper.getMainLooper())).build();
        b.append(m.requestAudioFocus(r)).append(m.requestAudioFocus(r));
        b.append(m.abandonAudioFocusRequest(r)).append(m.abandonAudioFocus(one));
        b.append(m.requestAudioFocus(one, music, 0)).append(':');
        new Handler(Looper.getMainLooper()).postDelayed(() -> then.accept(b.toString()), 100);
    }

    /** What each of these tells as one begins to listen, on Android: the heat, the bars that may be hidden, that there is no key to choose, how the phone is; and places by the list. */
    static void first(Activity a, java.util.function.Consumer<String> then) throws Exception {
        final StringBuffer heat = new StringBuffer(), bars = new StringBuffer(), key = new StringBuffer(), phone = new StringBuffer(), places = new StringBuffer();
        ((android.os.PowerManager) a.getSystemService(Context.POWER_SERVICE)).addThermalStatusListener(heat::append);
        final Object controller = Window.class.getMethod("getInsetsController").invoke(a.getWindow());
        final Class<?> told = Class.forName("android.view.WindowInsetsController$OnControllableInsetsChangedListener");
        Class.forName("android.view.WindowInsetsController").getMethod("addOnControllableInsetsChangedListener", told).invoke(controller,
            java.lang.reflect.Proxy.newProxyInstance(Heed.class.getClassLoader(), new Class<?>[] { told }, (p, m, args) -> { if ("onControllableInsetsChanged".equals(m.getName())) bars.append(args[1]); return null; }));
        android.security.KeyChain.choosePrivateKeyAlias(a, alias -> key.append(alias), null, null, "example.org", 443, null);
        final android.telephony.TelephonyManager t = (android.telephony.TelephonyManager) a.getSystemService(Context.TELEPHONY_SERVICE);
        final android.telephony.PhoneStateListener l = new android.telephony.PhoneStateListener() {
            @Override public void onCallStateChanged(int state, String number) { phone.append("call ").append(state).append(number).append(' '); }
            @Override public void onServiceStateChanged(android.telephony.ServiceState s) { phone.append("service ").append(s.getState() == (t.getSimState() == android.telephony.TelephonyManager.SIM_STATE_READY ? 0 : 1)).append(' '); }
            @Override public void onDataConnectionStateChanged(int state, int type) { phone.append("data ").append(state == t.getDataState() && type == t.getNetworkType()).append(' '); }
        };
        t.listen(l, android.telephony.PhoneStateListener.LISTEN_CALL_STATE | android.telephony.PhoneStateListener.LISTEN_SERVICE_STATE | android.telephony.PhoneStateListener.LISTEN_DATA_CONNECTION_STATE);
        final android.location.LocationListener here = new android.location.LocationListener() {
            @Override public void onLocationChanged(android.location.Location p) { places.append(p.getProvider()); }
            @Override public void onStatusChanged(String p, int s, android.os.Bundle e) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        android.location.LocationListener.class.getMethod("onLocationChanged", java.util.List.class).invoke(here, java.util.Arrays.asList(new android.location.Location("x"), new android.location.Location("y")));
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            t.listen(l, 0);
            then.accept(heat + "; " + bars + "; " + key + "; " + phone.toString().trim() + "; " + places);
        }, 300);
    }

    /** An activity that notes the stages Android tells it of, made again once on the way (its state saved), and closed. */
    public static final class Stages extends Activity implements android.app.Application.ActivityLifecycleCallbacks {
        static StringBuilder told;
        static java.util.function.Consumer<String> then;
        private static boolean again;
        /** What became of the permission it asks for in its onCreate, granted with the install: a phone answers that too once the activity has started, resumed and been laid out. */
        static String answered;
        private boolean resumed;
        @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
            answered = (results.length == 1 && results[0] == 0 ? "granted" : "refused") + (resumed ? ", resumed" : ", not resumed") + (getWindow().getDecorView().isLaidOut() ? ", laid out" : ", not laid out");
        }
        private void say(String s) { told.append(s).append(' '); }
        @Override protected void onCreate(android.os.Bundle b) { super.onCreate(b); setContentView(new View(this)); if (b == null) { again = false; getApplication().registerActivityLifecycleCallbacks(this); requestPermissions(new String[] { android.Manifest.permission.VIBRATE }, 1); } say("create"); }
        @Override protected void onStart() { super.onStart(); say("start"); }
        @Override public void onStateNotSaved() { super.onStateNotSaved(); say("unsaved"); }
        @Override protected void onResume() { super.onResume(); resumed = true; say("resume"); }
        @Override public void onTopResumedActivityChanged(boolean top) { super.onTopResumedActivityChanged(top); say(top ? "first" : "not-first"); }
        @Override public void onEnterAnimationComplete() {
            super.onEnterAnimationComplete();
            say("there" + (getWindow().getDecorView().isLaidOut() ? "" : "-not-laid-out") + " |");
            getWindow().getDecorView().post(() -> { if (!again) { again = true; recreate(); } else finish(); });
        }
        @Override protected void onPause() { super.onPause(); say("pause"); }
        @Override protected void onSaveInstanceState(android.os.Bundle b) { super.onSaveInstanceState(b); say("save"); }
        @Override protected void onStop() { super.onStop(); say("stop"); }
        @Override protected void onDestroy() {
            super.onDestroy();
            say("destroy");
            if (!isChangingConfigurations()) new Handler(Looper.getMainLooper()).post(() -> then.accept(told.toString().trim()));
        }
        @Override public void onActivityPreSaveInstanceState(Activity a, android.os.Bundle b) { if (a instanceof Stages) say("before-save"); }
        @Override public void onActivityPostSaveInstanceState(Activity a, android.os.Bundle b) { if (a instanceof Stages) say("after-save"); }
        @Override public void onActivityCreated(Activity a, android.os.Bundle b) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityResumed(Activity a) {}
        @Override public void onActivityPaused(Activity a) {}
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) {}
        @Override public void onActivityDestroyed(Activity a) { if (a instanceof Stages && !a.isChangingConfigurations()) getApplication().unregisterActivityLifecycleCallbacks(this); }
    }
    static void stages(Activity a, java.util.function.Consumer<String> then) {
        Stages.told = new StringBuilder();
        Stages.then = then;
        a.startActivity(new android.content.Intent(a, Stages.class));
    }
}

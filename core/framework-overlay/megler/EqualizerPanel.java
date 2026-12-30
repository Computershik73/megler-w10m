package megler;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.util.HashMap;

/**
 * The equalizer a music player opens from its settings (AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL, which Android's MusicFX app answers; Spotify's "Equalizer" is that): a dialog over
 * the app with the presets, the five bands, the bass and the width of the sound. What is set there is the app's own, kept among its data, and put on each session the app says it plays in
 * (ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION), as MusicFX does. Nothing answered before, and the players said the phone has no equalizer.
 */
final class EqualizerPanel {
    private EqualizerPanel() {}
    private static final String KEPT = "megler_equalizer";
    private static final String[] PRESETS = { "Custom", "Normal", "Classical", "Dance", "Flat", "Folk", "Heavy metal", "Hip-hop", "Jazz", "Pop", "Rock" };
    private static final String[] BANDS = { "60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz" };

    /** The one shown now, if any (the tests' "equalizer-panel"). */
    static AlertDialog sShown;

    /** What is set: whether it is on, a preset or none (-1), the bands in hundredths of a dB, the bass and the width of 1000. */
    private static final class Set {
        boolean on;
        short preset = 3;
        final short[] levels = new short[BANDS.length];
        short bass, wide;
        static Set kept() {
            final SharedPreferences p = AppRunner.application().getSharedPreferences(KEPT, 0);
            final Set s = new Set();
            s.on = p.getBoolean("on", false);
            s.preset = (short) p.getInt("preset", 3);
            for (int i = 0; i < s.levels.length; i++) s.levels[i] = (short) p.getInt("band" + i, 0);
            s.bass = (short) p.getInt("bass", 0);
            s.wide = (short) p.getInt("wide", 0);
            return s;
        }
        void keep() {
            final SharedPreferences.Editor e = AppRunner.application().getSharedPreferences(KEPT, 0).edit().putBoolean("on", on).putInt("preset", preset).putInt("bass", bass).putInt("wide", wide);
            for (int i = 0; i < levels.length; i++) e.putInt("band" + i, levels[i]);
            e.apply();
        }
    }

    /** The effects on a session the app has named. */
    private static final class Effects {
        final Equalizer equalizer;
        final BassBoost bass;
        final Virtualizer wide;
        Effects(int session) {
            equalizer = new Equalizer(0, session);
            bass = new BassBoost(0, session);
            wide = new Virtualizer(0, session);
        }
        /* (An app that has effects of its own on the session has the control of them: those stay its own.) */
        void put(Set s) {
            try {
                for (short i = 0; i < s.levels.length; i++) equalizer.setBandLevel(i, s.levels[i]);
                if (s.preset >= 0) equalizer.usePreset(s.preset);
            } catch (RuntimeException e) { /* another's */ }
            try { bass.setStrength(s.bass); } catch (RuntimeException e) { /* another's */ }
            try { wide.setStrength(s.wide); } catch (RuntimeException e) { /* another's */ }
            equalizer.setEnabled(s.on);
            bass.setEnabled(s.on && s.bass > 0);
            wide.setEnabled(s.on && s.wide > 0);
        }
        void release() { equalizer.release(); bass.release(); wide.release(); }
    }
    private static final HashMap<Integer, Effects> sOpen = new HashMap<>();
    private static synchronized void open(int session, Set s) {
        Effects e = sOpen.get(session);
        if (e == null) {
            if (sOpen.size() >= 4) sOpen.remove(sOpen.keySet().iterator().next()).release();        /* (one an app never closed) */
            sOpen.put(session, e = new Effects(session));
        }
        e.put(s);
    }
    private static synchronized void changed(Set s) { for (Effects e : sOpen.values()) e.put(s); }

    /** A broadcast of the app's: a session it plays in from now on, or no more. */
    static void broadcast(Intent i) {
        final String action = i.getAction();
        final boolean opens = AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION.equals(action);
        if (!opens && !AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION.equals(action)) return;
        final int session = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR);
        if (session <= 0) return;
        final Set s = Set.kept();
        if (opens && s.on) {
            android.util.Log.i("Megler", "equalizer: put on session " + session + ", as it was set in this app");
            open(session, s);
        } else if (!opens) {
            synchronized (EqualizerPanel.class) {
                final Effects e = sOpen.remove(session);
                if (e != null) e.release();
            }
        }
    }

    /** What the phone answers an app that asks whether there is an equalizer. */
    static ResolveInfo resolveInfo(Intent i) {
        if (!AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL.equals(i.getAction())) return null;
        final ApplicationInfo app = new ApplicationInfo();
        app.packageName = app.processName = "com.android.musicfx";
        app.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_HAS_CODE;
        app.enabled = true;
        app.nonLocalizedLabel = Words.of("Equalizer");
        final ActivityInfo a = new ActivityInfo();
        a.packageName = app.packageName;
        a.name = "com.android.musicfx.ActivityMusic";
        a.exported = a.enabled = true;
        a.nonLocalizedLabel = app.nonLocalizedLabel;
        a.applicationInfo = app;
        final ResolveInfo r = new ResolveInfo();
        r.activityInfo = a;
        r.nonLocalizedLabel = app.nonLocalizedLabel;
        r.system = true;
        return r;
    }

    /** Context.startActivity's way for it: the panel shown, true; false for any other intent. */
    static boolean start(Context from, Intent i, int request) {
        final boolean asked = AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL.equals(i.getAction())
            || i.getComponent() != null && "com.android.musicfx".equals(i.getComponent().getPackageName());
        if (!asked) return false;
        final int session = Math.max(0, i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0));
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) show(from, session, request);
        else new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> show(from, session, request));
        return true;
    }

    private static void show(Context from, int session, int request) {
        final Activity over = from instanceof Activity && !((Activity) from).isFinishing() ? (Activity) from : AppRunner.top();
        if (over == null) {
            android.util.Log.i("Megler", "equalizer: no screen to show it on, nothing opened");
            return;
        }
        final Set s = Set.kept();
        if (s.on) open(session, s);
        final boolean night = (over.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        final AlertDialog.Builder b = new AlertDialog.Builder(over, night ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
        final Context c = b.getContext();
        final float dp = c.getResources().getDisplayMetrics().density;
        final LinearLayout all = new LinearLayout(c);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setPadding((int) (24 * dp), (int) (12 * dp), (int) (24 * dp), 0);

        final Switch on = new Switch(c);
        on.setText(Words.of("Equalizer"));
        on.setTextSize(18);
        on.setChecked(s.on);
        all.addView(on, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (48 * dp)));
        final Spinner presets = new Spinner(c);
        final String[] names = new String[PRESETS.length];
        for (int k = 0; k < names.length; k++) names[k] = Words.of(PRESETS[k]);
        final ArrayAdapter<String> list = new ArrayAdapter<>(c, android.R.layout.simple_spinner_item, names);
        list.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        presets.setAdapter(list);
        presets.setSelection(s.preset + 1);
        all.addView(presets, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (48 * dp)));

        final SeekBar[] bars = new SeekBar[BANDS.length + 2];
        final TextView[] values = new TextView[bars.length];
        final boolean[] own = { false };                            /* the panel moves them itself */
        final Runnable shown = () -> {
            own[0] = true;
            for (int k = 0; k < BANDS.length; k++) bars[k].setProgress(s.levels[k] / 100 + 15);
            bars[BANDS.length].setProgress(s.bass / 10);
            bars[BANDS.length + 1].setProgress(s.wide / 10);
            for (int k = 0; k < bars.length; k++) {
                values[k].setText(k < BANDS.length ? (s.levels[k] > 0 ? "+" : "") + s.levels[k] / 100 + " dB" : bars[k].getProgress() + "%");
                bars[k].setEnabled(s.on);
            }
            presets.setEnabled(s.on);
            if (presets.getSelectedItemPosition() != s.preset + 1) presets.setSelection(s.preset + 1);
            own[0] = false;
        };
        final Runnable set = () -> {
            s.keep();
            if (s.on) open(session, s);
            changed(s);
            shown.run();
        };
        for (int k = 0; k < bars.length; k++) {
            final int which = k;
            final LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            final TextView name = new TextView(c);
            name.setText(k < BANDS.length ? BANDS[k] : Words.of(k == BANDS.length ? "Bass" : "Width"));
            row.addView(name, new LinearLayout.LayoutParams((int) (72 * dp), ViewGroup.LayoutParams.WRAP_CONTENT));
            bars[k] = new SeekBar(c);
            bars[k].setMax(k < BANDS.length ? 30 : 100);
            row.addView(bars[k], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            values[k] = new TextView(c);
            values[k].setGravity(Gravity.END);
            row.addView(values[k], new LinearLayout.LayoutParams((int) (56 * dp), ViewGroup.LayoutParams.WRAP_CONTENT));
            all.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (40 * dp)));
            bars[k].setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int at, boolean user) {
                    if (own[0]) return;
                    if (which < BANDS.length) { s.levels[which] = (short) ((at - 15) * 100); s.preset = -1; }
                    else if (which == BANDS.length) s.bass = (short) (at * 10);
                    else s.wide = (short) (at * 10);
                    set.run();
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
        }
        on.setOnCheckedChangeListener((v, checked) -> { s.on = checked; set.run(); });
        presets.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View v, int at, long id) {
                if (own[0] || at == s.preset + 1 || at == 0) return;
                s.preset = (short) (at - 1);
                final short[] l = SoundEffects.preset(s.preset);
                System.arraycopy(l, 0, s.levels, 0, l.length);
                set.run();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        shown.run();
        final ScrollView page = new ScrollView(c);
        page.addView(all);
        final AlertDialog dialog = b.setView(page).setPositiveButton(Words.of("Close"), null).create();
        dialog.setOnDismissListener(d -> {
            if (sShown == dialog) sShown = null;
            android.util.Log.i("Megler", "equalizer: closed, " + (s.on ? "on" : "off") + ", " + PRESETS[s.preset + 1] + ", " + java.util.Arrays.toString(s.levels) + ", bass " + s.bass + ", width " + s.wide);
            if (request >= 0) over.meglerActivityResult(request, Activity.RESULT_CANCELED, null);
        });
        sShown = dialog;
        android.util.Log.i("Megler", "equalizer: opened for session " + session + ", " + (s.on ? "on" : "off"));
        dialog.show();
    }
}

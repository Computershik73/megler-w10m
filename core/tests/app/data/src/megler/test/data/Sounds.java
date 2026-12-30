package megler.test.data;

import android.media.AudioManager;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.PresetReverb;
import android.media.audiofx.Virtualizer;
import android.media.audiofx.Visualizer;

/** Sound effects as a music player has them (android.media.audiofx): an Equalizer answered null where players ask for its range, and changed nothing. */
final class Sounds {
    private Sounds() {}

    private static String levels(Equalizer e) {
        final StringBuilder b = new StringBuilder();
        for (short i = 0; i < e.getNumberOfBands(); i++) b.append(i == 0 ? "" : ",").append(e.getBandLevel(i));
        return b.toString();
    }
    private static String thrown(Runnable r) {
        try { r.run(); return "nothing"; } catch (RuntimeException e) { return e.getClass().getSimpleName(); }
    }
    static String effects(android.content.Context c) throws Exception {
        final StringBuilder b = new StringBuilder();
        final int session = ((AudioManager) c.getSystemService(android.content.Context.AUDIO_SERVICE)).generateAudioSessionId();
        b.append(AudioEffect.queryEffects().length).append(' ');
        final Equalizer e = new Equalizer(0, session);
        b.append(e.getNumberOfBands()).append(' ').append(e.getBandLevelRange()[0]).append("..").append(e.getBandLevelRange()[1]).append(' ').append(e.getCenterFreq((short) 2)).append(' ')
            .append(e.getBandFreqRange((short) 1)[0]).append('-').append(e.getBandFreqRange((short) 1)[1]).append(' ').append(e.getBand(1000000)).append(' ')
            .append(e.getNumberOfPresets()).append(' ').append(e.getPresetName((short) 5)).append(' ').append(e.getCurrentPreset()).append(' ').append(levels(e)).append("; ");
        e.usePreset((short) 9);
        b.append(e.getCurrentPreset()).append(' ').append(levels(e)).append(' ');
        e.setBandLevel((short) 1, (short) -750);
        b.append(e.getProperties()).append(' ').append(e.setEnabled(true)).append(e.getEnabled()).append(e.hasControl()).append(' ');
        e.setProperties(new Equalizer.Settings("Equalizer;curPreset=3;numBands=5;band1Level=0;band2Level=0;band3Level=0;band4Level=0;band5Level=0"));
        b.append(levels(e)).append(' ').append(thrown(() -> e.setBandLevel((short) 7, (short) 0))).append(' ').append(thrown(() -> e.setBandLevel((short) 0, (short) 2000))).append("; ");
        // Another of the app's on the same session: the same effect, whose control the one of the higher priority has.
        final Equalizer higher = new Equalizer(10, session), lower = new Equalizer(-1, session);
        b.append(e.hasControl()).append(higher.hasControl()).append(lower.hasControl()).append(lower.getEnabled()).append(' ').append(e.setEnabled(false)).append(' ')
            .append(thrown(() -> e.usePreset((short) 0))).append(' ');
        higher.usePreset((short) 8);
        b.append(levels(e)).append(' ');
        higher.release();
        b.append(e.hasControl()).append(' ').append(thrown(() -> higher.getNumberOfPresets())).append("; ");
        lower.release();
        e.release();
        final BassBoost bass = new BassBoost(0, session);
        bass.setStrength((short) 700);
        final Virtualizer wide = new Virtualizer(0, session);
        wide.setStrength((short) 400);
        final LoudnessEnhancer loud = new LoudnessEnhancer(session);
        loud.setTargetGain(600);
        b.append(bass.getStrengthSupported()).append(bass.getRoundedStrength()).append(' ').append(wide.getStrengthSupported()).append(wide.getRoundedStrength()).append(' ').append(loud.getTargetGain())
            .append(' ').append(bass.setEnabled(true)).append(wide.setEnabled(true)).append(loud.setEnabled(true)).append(' ');
        bass.release();
        wide.release();
        loud.release();
        // A reverb by its preset, and one by its numbers; one on session 0 that a track is attached to; and a kind of effect there is none of.
        final PresetReverb hall = new PresetReverb(0, session);
        hall.setPreset(PresetReverb.PRESET_LARGEHALL);
        final android.media.audiofx.EnvironmentalReverb room = new android.media.audiofx.EnvironmentalReverb(0, session + 1);
        final short begins = room.getRoomLevel();
        room.setProperties(new android.media.audiofx.EnvironmentalReverb.Settings("EnvironmentalReverb;roomLevel=-400;roomHFLevel=-600;decayTime=1300;decayHFRatio=830;reflectionsLevel=-1000;"
            + "reflectionsDelay=20;reverbLevel=-200;reverbDelay=20;diffusion=1000;density=1000"));
        room.setDecayTime(99999);
        final android.media.AudioTrack track = new android.media.AudioTrack(AudioManager.STREAM_MUSIC, 44100, 4, 2, 8192, android.media.AudioTrack.MODE_STREAM);
        final PresetReverb everybodys = new PresetReverb(1, 0);
        everybodys.setPreset(PresetReverb.PRESET_PLATE);
        everybodys.setEnabled(true);
        b.append(hall.getPreset()).append(hall.setEnabled(true)).append(' ').append(begins).append(' ').append(room.getProperties().reverbLevel).append(' ').append(room.getDecayTime()).append(' ')
            .append(track.attachAuxEffect(everybodys.getId())).append(track.setAuxEffectSendLevel(0.5f)).append(' ');
        everybodys.release();
        track.release();
        room.release();
        hall.release();
        b.append(thrown(() -> new android.media.audiofx.DynamicsProcessing(session).release())).append("; ");
        // A sine of 16 waves in 256 bytes, 20 high: Android's scale is four times that at its place, and next to nothing beside it.
        final byte[] wave = new byte[256], fft = new byte[256];
        for (int i = 0; i < 256; i++) wave[i] = (byte) (128 + Math.round(20 * Math.cos(2 * Math.PI * 16 * i / 256)));
        final java.lang.reflect.Method m = Visualizer.class.getDeclaredMethod("spectrum", byte[].class, byte[].class, int.class);
        m.setAccessible(true);
        m.invoke(null, wave, fft, 256);
        int beside = 0;
        for (int i = 0; i < 256; i++) if (i != 32) beside = Math.max(beside, Math.abs(fft[i]));
        return b.append(fft[32] >= 78 && fft[32] <= 81 ? "80" : fft[32]).append(' ').append(beside <= 2 ? "0" : beside).toString();
    }
    /**
     * The phone's equalizer, which a player opens from its settings (megler.EqualizerPanel): there for one that asks; what is set in it is put on the session the player has named,
     * and kept for the next. Then `then`, with what came of it.
     */
    static void panel(android.app.Activity a, java.util.function.Consumer<String> then) {
        final StringBuilder b = new StringBuilder();
        final int session = AudioEffect.EXTRA_AUDIO_SESSION.length() + 4000, next = session + 1;
        final android.content.Intent i = new android.content.Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
            .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, a.getPackageName());
        b.append(i.resolveActivity(a.getPackageManager()) != null).append(' ');
        // (Off at first; the app's second run finds it on, as the first left it.)
        final android.content.SharedPreferences ran = a.getSharedPreferences("sounds", 0);
        final boolean before = ran.getBoolean("equalizer", false);
        ran.edit().putBoolean("equalizer", true).commit();
        a.startActivity(i);
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(() -> {
            try {
                final java.lang.reflect.Field f = Class.forName("megler.EqualizerPanel").getDeclaredField("sShown");
                f.setAccessible(true);
                final android.app.AlertDialog d = (android.app.AlertDialog) f.get(null);
                final java.util.ArrayList<android.widget.SeekBar> bars = new java.util.ArrayList<>();
                final android.widget.Switch[] on = new android.widget.Switch[1];
                find(d.getWindow().getDecorView(), bars, on);
                b.append(bars.size()).append(bars.get(0).isEnabled() == before ? " as left " : " not as left ");
                on[0].setChecked(true);
                bars.get(1).setProgress(22);
                bars.get(5).setProgress(60);
                final Equalizer mine = new Equalizer(-1, session);
                final BassBoost bass = new BassBoost(-1, session);
                b.append(mine.getEnabled()).append(' ').append(levels(mine)).append(' ').append(bass.getEnabled()).append(bass.getRoundedStrength()).append(' ');
                mine.release();
                bass.release();
                d.dismiss();
                // The player's next session has it by the player's word alone, and no more once it is closed.
                a.sendBroadcast(new android.content.Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, next));
                final Equalizer other = new Equalizer(-1, next);
                b.append(other.getEnabled()).append(' ').append(levels(other)).append(' ');
                a.sendBroadcast(new android.content.Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, next));
                b.append(other.hasControl());
                other.release();
                a.sendBroadcast(new android.content.Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session));
            } catch (Exception e) {
                b.append(e);
            }
            then.accept(b.toString());
        }, 700);
    }
    private static void find(android.view.View v, java.util.ArrayList<android.widget.SeekBar> bars, android.widget.Switch[] on) {
        if (v instanceof android.widget.SeekBar) bars.add((android.widget.SeekBar) v);
        if (v instanceof android.widget.Switch) on[0] = (android.widget.Switch) v;
        if (v instanceof android.view.ViewGroup) for (int k = 0; k < ((android.view.ViewGroup) v).getChildCount(); k++) find(((android.view.ViewGroup) v).getChildAt(k), bars, on);
    }
    static final String PANEL = "true 7 as left true 0,700,0,0,0 true600 true 0,700,0,0,0 true";
    static final String EFFECTS = "6 5 -1500..1500 910000 120001-460000 2 10 Heavy Metal -1 300,0,0,0,300; 9 500,300,-100,300,500 "
        + "Equalizer;curPreset=-1;numBands=5;band1Level=500;band2Level=-750;band3Level=-100;band4Level=300;band5Level=500 0truetrue 0,0,0,0,0 IllegalArgumentException IllegalArgumentException; "
        + "falsetruefalsetrue -5 UnsupportedOperationException -100,200,500,100,-200 true IllegalStateException; true700 true400 600.0 000 50 -6000 -200 20000 00 nothing; 80 0";
}

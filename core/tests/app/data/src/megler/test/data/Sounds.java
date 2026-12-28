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
        b.append(thrown(() -> new PresetReverb(0, session))).append("; ");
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
    static final String EFFECTS = "4 5 -1500..1500 910000 120001-460000 2 10 Heavy Metal -1 300,0,0,0,300; 9 500,300,-100,300,500 "
        + "Equalizer;curPreset=-1;numBands=5;band1Level=500;band2Level=-750;band3Level=-100;band4Level=300;band5Level=500 0truetrue 0,0,0,0,0 IllegalArgumentException IllegalArgumentException; "
        + "falsetruefalsetrue -5 UnsupportedOperationException -100,200,500,100,-200 true IllegalStateException; true700 true400 600.0 000 RuntimeException; 80 0";
}

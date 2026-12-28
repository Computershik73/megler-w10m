package megler;

import android.media.audiofx.AudioEffect;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;

/**
 * The engines behind android.media.audiofx: the equalizer, the bass boost, the virtualizer and the loudness enhancer of an audio session, by the
 * parameters Android's own have (libeffects' bundle: five bands about 60, 230, 910, 3600 and 14000 Hz, 15 dB either way, ten presets), and what they make
 * of the sound is the mixer's (ndk/mg_audio_fx.c). An effect on a session is one, for all the app's objects of that kind on it; the one of the highest
 * priority, the last of those, has the control of it, as in Android. The others there are on Android (reverbs, the microphone's) are said not to be here.
 */
public final class SoundEffects {
    private SoundEffects() {}
    /** An app's object on an effect. */
    public static final class Handle {
        private final Engine engine;
        private final int priority;
        private final Listener who;
        Handle(Engine e, int priority, Listener who) { engine = e; this.priority = priority; this.who = who; }
        public int id() { return engine.id; }
    }
    /** Told of what others do to its effect: AudioEffect.NATIVE_EVENT_*. */
    public interface Listener { void event(int what, int arg1, int arg2, Object obj); }

    private static final class Engine {
        final UUID type;
        final int session, id;
        final ArrayList<Handle> handles = new ArrayList<>();        /* the one in control first */
        boolean enabled;
        final short[] levels = LEVELS[0].clone();
        short preset = -1, strength;
        int gain;
        Engine(UUID type, int session, int id) { this.type = type; this.session = session; this.id = id; }
    }
    private static final HashMap<String, Engine> sEngines = new HashMap<>();
    private static int sIds = 100;

    private static final int[] CENTRE = { 60000, 230000, 910000, 3600000, 14000000 };        /* in thousandths of Hz, as all of these */
    private static final int[][] RANGE = { { 30000, 120000 }, { 120001, 460000 }, { 460001, 1800000 }, { 1800001, 7000000 }, { 7000001, 20000000 } };
    private static final String[] PRESETS = { "Normal", "Classical", "Dance", "Flat", "Folk", "Heavy Metal", "Hip Hop", "Jazz", "Pop", "Rock" };
    /* The bands of each preset, in hundredths of a dB. */
    private static final short[][] LEVELS = {
        { 300, 0, 0, 0, 300 }, { 500, 300, -200, 400, 400 }, { 600, 0, 200, 400, 100 }, { 0, 0, 0, 0, 0 }, { 300, 0, 0, 200, -100 },
        { 400, 100, 900, 300, 0 }, { 500, 300, 0, 100, 300 }, { 400, 200, -200, 200, 500 }, { -100, 200, 500, 100, -200 }, { 500, 300, -100, 300, 500 } };

    private static final AudioEffect.Descriptor[] HERE = {
        new AudioEffect.Descriptor(AudioEffect.EFFECT_TYPE_BASS_BOOST.toString(), "8631f300-72e2-11df-b57e-0002a5d5c51b", AudioEffect.EFFECT_INSERT, "Dynamic Bass Boost", "Megler"),
        new AudioEffect.Descriptor(AudioEffect.EFFECT_TYPE_VIRTUALIZER.toString(), "1d4033c0-8557-11df-9f2d-0002a5d5c51b", AudioEffect.EFFECT_INSERT, "Virtualizer", "Megler"),
        new AudioEffect.Descriptor(AudioEffect.EFFECT_TYPE_EQUALIZER.toString(), "ce772f20-847d-11df-bb17-0002a5d5c51b", AudioEffect.EFFECT_INSERT, "Equalizer", "Megler"),
        new AudioEffect.Descriptor(AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER.toString(), "fa415329-2034-4bea-b5dc-5b381c8d1e2c", AudioEffect.EFFECT_INSERT, "Loudness Enhancer", "Megler"),
    };
    public static AudioEffect.Descriptor[] all() { return HERE.clone(); }

    /** The app's object on the effect of that kind (or of that very implementation, `uuid`) on a session; null where there is none such. */
    public static synchronized Handle open(UUID type, UUID uuid, int priority, int session, AudioEffect.Descriptor[] what, Listener who) {
        AudioEffect.Descriptor found = null;
        for (AudioEffect.Descriptor d : HERE) if (d.type.equals(type) && !type.equals(AudioEffect.EFFECT_TYPE_NULL) || d.uuid.equals(uuid)) found = d;
        if (found == null || session < 0) return null;
        final String key = found.type + "/" + session;
        Engine e = sEngines.get(key);
        if (e == null) sEngines.put(key, e = new Engine(found.type, session, ++sIds));
        final Handle h = new Handle(e, priority, who);
        int at = 0;
        while (at < e.handles.size() && e.handles.get(at).priority > priority) at++;
        final Handle was = at == 0 && !e.handles.isEmpty() ? e.handles.get(0) : null;
        e.handles.add(at, h);
        if (was != null) was.who.event(AudioEffect.NATIVE_EVENT_CONTROL_STATUS, 0, 0, null);
        what[0] = found;
        return h;
    }
    public static synchronized void release(Handle h) {
        final Engine e = h.engine;
        final boolean had = hasControl(h);
        if (!e.handles.remove(h)) return;
        if (e.handles.isEmpty()) {
            sEngines.values().remove(e);
            if (e.enabled) apply(e.session);
        } else if (had) {
            e.handles.get(0).who.event(AudioEffect.NATIVE_EVENT_CONTROL_STATUS, 1, 0, null);
        }
    }
    public static synchronized boolean hasControl(Handle h) { return !h.engine.handles.isEmpty() && h.engine.handles.get(0) == h; }
    public static synchronized boolean enabled(Handle h) { return h.engine.enabled; }
    public static synchronized int enable(Handle h, boolean on) {
        if (!hasControl(h)) return AudioEffect.ERROR_INVALID_OPERATION;
        final Engine e = h.engine;
        if (e.enabled == on) return AudioEffect.SUCCESS;
        e.enabled = on;
        apply(e.session);
        for (Handle o : e.handles) if (o != h) o.who.event(AudioEffect.NATIVE_EVENT_ENABLED_STATUS, on ? 1 : 0, 0, null);
        return AudioEffect.SUCCESS;
    }

    private static ByteBuffer in(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.nativeOrder()); }
    public static synchronized int set(Handle h, byte[] param, byte[] value) {
        if (!hasControl(h)) return AudioEffect.ERROR_INVALID_OPERATION;
        final Engine e = h.engine;
        if (param.length < 4 || !set(e, in(param), in(value))) return AudioEffect.ERROR_BAD_VALUE;
        if (e.enabled) apply(e.session);
        for (Handle o : e.handles) if (o != h) o.who.event(AudioEffect.NATIVE_EVENT_PARAMETER_CHANGED, 12 + (param.length + 3 & ~3), 0, changed(param, value));
        return AudioEffect.SUCCESS;
    }
    /* As the event has it (effect_param_t): its status, the lengths of the parameter and of the value, then those, the value at a multiple of four. */
    private static byte[] changed(byte[] param, byte[] value) {
        final ByteBuffer b = ByteBuffer.allocate(12 + (param.length + 3 & ~3) + value.length).order(ByteOrder.nativeOrder());
        b.putInt(AudioEffect.SUCCESS).putInt(param.length).putInt(value.length).put(param);
        b.position(12 + (param.length + 3 & ~3));
        return b.put(value).array();
    }
    private static boolean set(Engine e, ByteBuffer p, ByteBuffer v) {
        final int what = p.getInt();
        if (e.type.equals(AudioEffect.EFFECT_TYPE_EQUALIZER)) {
            switch (what) {
                case Equalizer.PARAM_CURRENT_PRESET: return v.remaining() >= 2 && preset(e, v.getShort());
                case Equalizer.PARAM_BAND_LEVEL: return p.remaining() >= 4 && v.remaining() >= 2 && level(e, p.getInt(), v.getShort());
                case PROPERTIES: {
                    if (v.remaining() < 4) return false;
                    final short preset = v.getShort(), bands = v.getShort();
                    if (preset >= 0) return preset(e, preset);
                    if (bands != LEVELS[0].length || v.remaining() < 2 * bands) return false;
                    for (int i = 0; i < bands; i++) if (!level(e, i, v.getShort())) return false;
                    return true;
                }
            }
            return false;
        }
        if (e.type.equals(AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER)) {
            if (what != LoudnessEnhancer.PARAM_TARGET_GAIN_MB || v.remaining() < 4) return false;
            e.gain = v.getInt();
            return true;
        }
        if (what != BassBoost.PARAM_STRENGTH || v.remaining() < 2) return false;
        final short s = v.getShort();
        if (s < 0 || s > 1000) return false;
        e.strength = s;
        return true;
    }
    private static final int PROPERTIES = 9;                        /* (Equalizer's own PARAM_PROPERTIES) */
    /** A preset's bands, in hundredths of a dB. */
    public static short[] preset(int preset) { return LEVELS[preset].clone(); }
    private static boolean preset(Engine e, short preset) {
        if (preset < 0 || preset >= LEVELS.length) return false;
        e.preset = preset;
        System.arraycopy(LEVELS[preset], 0, e.levels, 0, e.levels.length);
        return true;
    }
    private static boolean level(Engine e, int band, short level) {
        if (band < 0 || band >= e.levels.length || level < -1500 || level > 1500) return false;
        e.levels[band] = level;
        e.preset = -1;
        return true;
    }
    /** How many bytes of `value` it is, or an error. */
    public static synchronized int get(Handle h, byte[] param, byte[] value) {
        if (param.length < 4) return AudioEffect.ERROR_BAD_VALUE;
        final ByteBuffer p = in(param), v = in(value);
        try {
            return get(h.engine, p, v) ? v.position() : AudioEffect.ERROR_BAD_VALUE;
        } catch (java.nio.BufferUnderflowException | java.nio.BufferOverflowException | IndexOutOfBoundsException small) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
    }
    private static boolean get(Engine e, ByteBuffer p, ByteBuffer v) {
        final int what = p.getInt();
        if (e.type.equals(AudioEffect.EFFECT_TYPE_EQUALIZER)) {
            switch (what) {
                case Equalizer.PARAM_NUM_BANDS: v.putShort((short) e.levels.length); return true;
                case Equalizer.PARAM_LEVEL_RANGE: v.putShort((short) -1500).putShort((short) 1500); return true;
                case Equalizer.PARAM_BAND_LEVEL: v.putShort(e.levels[p.getInt()]); return true;
                case Equalizer.PARAM_CENTER_FREQ: v.putInt(CENTRE[p.getInt()]); return true;
                case Equalizer.PARAM_BAND_FREQ_RANGE: { final int[] r = RANGE[p.getInt()]; v.putInt(r[0]).putInt(r[1]); return true; }
                case Equalizer.PARAM_GET_BAND: {
                    final int hz = p.getInt();
                    if (hz < RANGE[0][0]) return false;
                    int band = 0;
                    for (int i = 0; i < RANGE.length; i++) if (hz >= RANGE[i][0] && hz <= RANGE[i][1]) band = i;
                    v.putShort((short) band);
                    return true;
                }
                case Equalizer.PARAM_CURRENT_PRESET: v.putShort(e.preset); return true;
                case Equalizer.PARAM_GET_NUM_OF_PRESETS: v.putShort((short) PRESETS.length); return true;
                case Equalizer.PARAM_GET_PRESET_NAME: v.put(PRESETS[p.getInt()].getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)).put((byte) 0); return true;
                case PROPERTIES:
                    v.putShort(e.preset).putShort((short) e.levels.length);
                    for (short l : e.levels) v.putShort(l);
                    return true;
            }
            return false;
        }
        if (e.type.equals(AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER)) {
            if (what != LoudnessEnhancer.PARAM_TARGET_GAIN_MB) return false;
            v.putInt(e.gain);
            return true;
        }
        if (what == BassBoost.PARAM_STRENGTH_SUPPORTED) { v.putInt(1); return true; }
        if (what != BassBoost.PARAM_STRENGTH) return false;             /* (the virtualizer's angles and modes: not here) */
        v.putShort(e.strength);
        return true;
    }

    /* A session's effects that are on, to the mixer. */
    private static void apply(int session) {
        final float[] all = new float[LEVELS[0].length + 3];
        for (Engine e : sEngines.values()) {
            if (e.session != session || !e.enabled) continue;
            if (e.type.equals(AudioEffect.EFFECT_TYPE_EQUALIZER)) for (int i = 0; i < e.levels.length; i++) all[i] = e.levels[i] / 100f;
            else if (e.type.equals(AudioEffect.EFFECT_TYPE_BASS_BOOST)) all[5] = e.strength / 1000f;
            else if (e.type.equals(AudioEffect.EFFECT_TYPE_VIRTUALIZER)) all[6] = e.strength / 1000f;
            else all[7] = e.gain / 100f;
        }
        if (!Audio.sessionEffects(session, all)) android.util.Log.w("MeglerMedia", "too many sessions with sound effects at once: session " + session + " has none");
    }
}

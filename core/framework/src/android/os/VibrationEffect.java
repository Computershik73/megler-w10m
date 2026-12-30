package android.os;

/** A vibration: its times, each one's strength (none: off), and from where it starts over. (On a phone whose strength is not to be set, a Windows one, it is on or off.) */
public abstract class VibrationEffect implements Parcelable {
    public static final int DEFAULT_AMPLITUDE = -1, EFFECT_CLICK = 0, EFFECT_DOUBLE_CLICK = 1, EFFECT_TICK = 2, EFFECT_HEAVY_CLICK = 5;
    private static final class Effect extends VibrationEffect {
        final long[] ms;
        final int[] on;
        final int repeat;
        Effect(long[] ms, int[] on, int repeat) {
            this.ms = ms;
            this.on = on;
            this.repeat = repeat;
            long all = 0;
            for (long one : ms) { if (one < 0) throw new IllegalArgumentException("Durations must all be >= 0, got " + one); all += one; }
            if (ms.length == 0) throw new IllegalArgumentException("There must be at least one segment");
            if (all == 0) throw new IllegalArgumentException("at least one timing must be non-zero (timings=" + java.util.Arrays.toString(ms) + ")");
            if (repeat < -1 || repeat >= ms.length) throw new IllegalArgumentException("repeat index must be within the bounds of the segments (segments.size()=" + ms.length + ", repeatIndex=" + repeat + ")");
        }
        @Override void meglerPlay() { megler.Vibration.play(ms, on, repeat); }
        /** As Android's: one that starts over has no end. */
        @Override public long getDuration() { if (repeat >= 0) return Long.MAX_VALUE; long all = 0; for (long one : ms) all += one; return all; }
        @Override public boolean equals(Object o) { return o instanceof Effect && java.util.Arrays.equals(ms, ((Effect) o).ms) && java.util.Arrays.equals(on, ((Effect) o).on) && repeat == ((Effect) o).repeat; }
        @Override public int hashCode() { return java.util.Arrays.hashCode(ms) * 31 + java.util.Arrays.hashCode(on) + repeat; }
        @Override public String toString() { return "VibrationEffect{times=" + java.util.Arrays.toString(ms) + ", on=" + java.util.Arrays.toString(on) + ", repeat=" + repeat + "}"; }
        @Override public void writeToParcel(Parcel p, int f) { p.writeLongArray(ms); p.writeIntArray(on); p.writeInt(repeat); }
    }
    private static VibrationEffect turns(int repeat, long... ms) {
        final int[] on = new int[ms.length];
        for (int i = 1; i < on.length; i += 2) on[i] = DEFAULT_AMPLITUDE;
        return new Effect(ms.clone(), on, repeat);
    }
    VibrationEffect() {}
    void meglerPlay() {}
    public long getDuration() { return 0; }
    public static VibrationEffect createOneShot(long ms, int amplitude) {
        if (amplitude == 0) throw new IllegalArgumentException("amplitude must either be DEFAULT_AMPLITUDE, or between 1 and 255 inclusive (amplitude=" + amplitude + ")");
        return createWaveform(new long[] { ms }, new int[] { amplitude }, -1);
    }
    public static VibrationEffect createWaveform(long[] timings, int repeat) { return turns(repeat, timings); }
    public static VibrationEffect createWaveform(long[] timings, int[] amplitudes, int repeat) {
        if (timings.length != amplitudes.length) throw new IllegalArgumentException("timing and amplitude arrays must be of equal length (timings.length=" + timings.length + ", amplitudes.length=" + amplitudes.length + ")");
        for (int one : amplitudes)
            if (one < DEFAULT_AMPLITUDE || one > MAX_AMPLITUDE) throw new IllegalArgumentException("amplitude must either be DEFAULT_AMPLITUDE, or between 0 and 255 inclusive (amplitude=" + one + ")");
        return new Effect(timings.clone(), amplitudes.clone(), repeat);
    }
    /** What a phone without effects of its own plays in their place, long enough for its motor to be felt. */
    public static VibrationEffect createPredefined(int id) {
        switch (id) {
        case EFFECT_DOUBLE_CLICK: return turns(-1, 0, 25, 100, 25);
        case EFFECT_TICK: case EFFECT_TEXTURE_TICK: return createOneShot(10, DEFAULT_AMPLITUDE);
        case EFFECT_HEAVY_CLICK: case EFFECT_THUD: return createOneShot(40, DEFAULT_AMPLITUDE);
        case EFFECT_CLICK: case EFFECT_POP: return createOneShot(20, DEFAULT_AMPLITUDE);
        default: throw new IllegalArgumentException("Invalid effectId " + id);
        }
    }
    public static Composition startComposition() { return new Composition(); }
    public int describeContents() { return 0; }
    public void writeToParcel(Parcel p, int f) {}
    public static final Creator<VibrationEffect> CREATOR = new Creator<VibrationEffect>() {
        public VibrationEffect createFromParcel(Parcel p) { return new Effect(p.createLongArray(), p.createIntArray(), p.readInt()); }
        public VibrationEffect[] newArray(int size) { return new VibrationEffect[size]; }
    };
    public static final class Composition {
        public static final int PRIMITIVE_CLICK = 1, PRIMITIVE_THUD = 2, PRIMITIVE_SPIN = 3, PRIMITIVE_QUICK_RISE = 4, PRIMITIVE_SLOW_RISE = 5, PRIMITIVE_QUICK_FALL = 6, PRIMITIVE_TICK = 7, PRIMITIVE_LOW_TICK = 8;
        /* Each primitive a buzz as long as it takes a motor to be felt, after the pause it is asked for. */
        private final java.util.ArrayList<Long> times = new java.util.ArrayList<>();
        private final java.util.ArrayList<Integer> strengths = new java.util.ArrayList<>();
        private int repeat = -1;
        Composition() {}
        public Composition addPrimitive(int id) { return addPrimitive(id, 1f, 0); }
        public Composition addPrimitive(int id, float scale) { return addPrimitive(id, scale, 0); }
        public Composition addPrimitive(int id, float scale, int delay) {
            if (!(scale >= 0 && scale <= 1)) throw new IllegalArgumentException("scale is out of range of [0.000000, 1.000000]: " + scale);
            if (delay < 0) throw new IllegalArgumentException("Primitive delay time must be positive: " + delay);
            final long ms = scale == 0 || id == PRIMITIVE_NOOP ? 0 : id == PRIMITIVE_THUD ? 60 : id == PRIMITIVE_SPIN || id == PRIMITIVE_SLOW_RISE ? 100 : id == PRIMITIVE_QUICK_RISE || id == PRIMITIVE_QUICK_FALL ? 40 : id == PRIMITIVE_CLICK ? 20 : 10;
            add(delay, 0);
            add(ms, scale == 1 || scale == 0 ? DEFAULT_AMPLITUDE : Math.max(1, Math.round(scale * MAX_AMPLITUDE)));
            return this;
        }
        private void add(long ms, int strength) { times.add(ms); strengths.add(strength); }
        public Composition addOffDuration(java.time.Duration d) { add(d.toMillis(), 0); return this; }
        public Composition addEffect(VibrationEffect e) { add(e); return this; }
        public Composition repeatEffectIndefinitely(VibrationEffect e) { repeat = times.size(); add(e); return this; }
        private void add(VibrationEffect e) {
            if (repeat >= 0 && repeat < times.size()) throw new UnreachableAfterRepeatingIndefinitelyException();
            final Effect one = (Effect) e;
            for (int i = 0; i < one.ms.length; i++) add(one.ms[i], one.on[i]);
        }
        public VibrationEffect compose() {
            if (times.isEmpty()) throw new IllegalStateException("Composition must have at least one element to compose.");
            final long[] all = new long[times.size()];
            final int[] on = new int[all.length];
            for (int i = 0; i < all.length; i++) {
                all[i] = times.get(i);
                on[i] = strengths.get(i);
            }
            return new Effect(all, on, repeat);
        }
        /** What is added after an effect that never ends. */
        public static final class UnreachableAfterRepeatingIndefinitelyException extends IllegalStateException {
            UnreachableAfterRepeatingIndefinitelyException() { super("Compositions ending in an indefinitely repeating effect can\'t be extended"); }
        }
        // ---- generated by tools/compat/fillmembers.py (Composition): the platform's members this class does not write (signatures only)
        public static final int DELAY_TYPE_PAUSE = 0;
        public static final int DELAY_TYPE_RELATIVE_START_OFFSET = 1;
        public static final int PRIMITIVE_NOOP = 0;
        public static java.lang.String delayTypeToString(int p0) { return null; }
        public static java.lang.String primitiveToString(int p0) { return null; }
        public android.os.VibrationEffect.Composition addPrimitive(int id, float scale, int delay, int delayType) { return addPrimitive(id, scale, delay); }
        // ---- end of generated members (Composition)
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final int EFFECT_POP = 4;
    public static final int EFFECT_STRENGTH_LIGHT = 0;
    public static final int EFFECT_STRENGTH_MEDIUM = 1;
    public static final int EFFECT_STRENGTH_STRONG = 2;
    public static final int EFFECT_TEXTURE_TICK = 21;
    public static final int EFFECT_THUD = 3;
    public static final int MAX_AMPLITUDE = 255;
    public static int[] RINGTONES;
    public static android.os.VibrationEffect createRepeatingEffect(android.os.VibrationEffect p0) { return null; }
    public static android.os.VibrationEffect createRepeatingEffect(android.os.VibrationEffect p0, android.os.VibrationEffect p1) { return null; }
    public static android.os.VibrationEffect createVendorEffect(android.os.PersistableBundle p0) { return null; }
    public static java.lang.String effectIdToString(int p0) { return null; }
    public static java.lang.String effectStrengthToString(int p0) { return null; }
    public static android.os.VibrationEffect get(int id) { return createPredefined(id); }
    public static android.os.VibrationEffect get(int id, boolean fallback) { return createPredefined(id); }
    public static android.os.VibrationEffect get(android.net.Uri p0, android.content.Context p1) { return null; }
    public static float scale(float p0, float p1) { return 0f; }
    public static float scaleLinearly(float p0, float p1) { return 0f; }
    public static android.os.VibrationEffect.WaveformBuilder startWaveform() { return null; }
    public static android.os.VibrationEffect.WaveformBuilder startWaveform(android.os.VibrationEffect.VibrationParameter p0) { return null; }
    public static android.os.VibrationEffect.WaveformBuilder startWaveform(android.os.VibrationEffect.VibrationParameter p0, android.os.VibrationEffect.VibrationParameter p1) { return null; }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static final class BasicEnvelopeBuilder {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public BasicEnvelopeBuilder() {}
        public android.os.VibrationEffect.BasicEnvelopeBuilder addControlPoint(float p0, float p1, long p2) { return this; }
        public android.os.VibrationEffect build() { return null; }
        public android.os.VibrationEffect.BasicEnvelopeBuilder setInitialSharpness(float p0) { meglerProps.put("InitialSharpness", Float.valueOf(p0)); return this; }
    }
    public static final class Composed extends android.os.VibrationEffect {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.os.VibrationEffect.Composed.class);
        public Composed(java.util.List p0, int p1) { super(); }
        public android.os.VibrationEffect.Composed applyAdaptiveScale(float p0) { return this; }
        public android.os.VibrationEffect applyEffectStrength(int p0) { return null; }
        public android.os.VibrationEffect.Composed applyRepeatingIndefinitely(boolean p0, int p1) { return this; }
        public boolean areVibrationFeaturesSupported(android.os.VibratorInfo p0) { return false; }
        public long[] computeCreateWaveformOffOnTimingsOrNull() { return null; }
        public android.os.VibrationEffect cropToLengthOrNull(int p0) { return null; }
        public int describeContents() { return 0; }
        public long getDuration() { return (meglerProps.get("Duration") instanceof Long ? (Long) meglerProps.get("Duration") : 0L); }
        public long getDuration(android.os.VibratorInfo p0) { return 0L; }
        public int getRepeatIndex() { return (meglerProps.get("RepeatIndex") instanceof Integer ? (Integer) meglerProps.get("RepeatIndex") : 0); }
        public java.util.List getSegments() { return (meglerProps.get("Segments") != null ? (java.util.List) meglerProps.get("Segments") : new java.util.ArrayList()); }
        public boolean isHapticFeedbackCandidate() { return (meglerProps.get("HapticFeedbackCandidate") instanceof Boolean ? (Boolean) meglerProps.get("HapticFeedbackCandidate") : false); }
        public android.os.VibrationEffect.Composed resolve(int p0) { return this; }
        public android.os.VibrationEffect.Composed scale(float p0) { return this; }
        public android.os.VibrationEffect.Composed scaleLinearly(float p0) { return this; }
        public java.lang.String toDebugString() { return null; }
        public void validate() {}
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        Composed() { this((java.util.List) null, (int) 0); }
    }
    public interface Transformation {
        android.os.VibrationEffect transform(android.os.VibrationEffect p0, java.lang.Object p1);
    }
    public static final class VendorEffect extends android.os.VibrationEffect {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.os.VibrationEffect.VendorEffect.class);
        public static final float DEFAULT_SCALE = 1.0f;
        public static final int DEFAULT_STRENGTH = 1;
        public VendorEffect(android.os.PersistableBundle p0, int p1, float p2, float p3) { super(); }
        public android.os.VibrationEffect applyAdaptiveScale(float p0) { return null; }
        public android.os.VibrationEffect applyEffectStrength(int p0) { return null; }
        public android.os.VibrationEffect.VendorEffect applyRepeatingIndefinitely(boolean p0, int p1) { return this; }
        public boolean areVibrationFeaturesSupported(android.os.VibratorInfo p0) { return false; }
        public long[] computeCreateWaveformOffOnTimingsOrNull() { return null; }
        public android.os.VibrationEffect cropToLengthOrNull(int p0) { return null; }
        public int describeContents() { return 0; }
        public float getAdaptiveScale() { return (meglerProps.get("AdaptiveScale") instanceof Float ? (Float) meglerProps.get("AdaptiveScale") : 0f); }
        public long getDuration() { return (meglerProps.get("Duration") instanceof Long ? (Long) meglerProps.get("Duration") : 0L); }
        public int getEffectStrength() { return (meglerProps.get("EffectStrength") instanceof Integer ? (Integer) meglerProps.get("EffectStrength") : 0); }
        public float getScale() { return (meglerProps.get("Scale") instanceof Float ? (Float) meglerProps.get("Scale") : 0f); }
        public android.os.PersistableBundle getVendorData() { return (android.os.PersistableBundle) meglerProps.get("VendorData"); }
        public boolean isHapticFeedbackCandidate() { return (meglerProps.get("HapticFeedbackCandidate") instanceof Boolean ? (Boolean) meglerProps.get("HapticFeedbackCandidate") : false); }
        public android.os.VibrationEffect.VendorEffect resolve(int p0) { return this; }
        public android.os.VibrationEffect.VendorEffect scale(float p0) { return this; }
        public android.os.VibrationEffect scaleLinearly(float p0) { return null; }
        public java.lang.String toDebugString() { return null; }
        public void validate() {}
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        VendorEffect() { this((android.os.PersistableBundle) null, (int) 0, (float) 0f, (float) 0f); }
    }
    public static class VibrationParameter {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static android.os.VibrationEffect.VibrationParameter targetAmplitude(float p0) { return new VibrationParameter(); }
        public static android.os.VibrationEffect.VibrationParameter targetFrequency(float p0) { return new VibrationParameter(); }
        protected VibrationParameter() {}
    }
    public static final class WaveformBuilder {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public android.os.VibrationEffect.WaveformBuilder addSustain(java.time.Duration p0) { return this; }
        public android.os.VibrationEffect.WaveformBuilder addTransition(java.time.Duration p0, android.os.VibrationEffect.VibrationParameter p1) { return this; }
        public android.os.VibrationEffect.WaveformBuilder addTransition(java.time.Duration p0, android.os.VibrationEffect.VibrationParameter p1, android.os.VibrationEffect.VibrationParameter p2) { return this; }
        public android.os.VibrationEffect build() { return null; }
        protected WaveformBuilder() {}
    }
    public static final class WaveformEnvelopeBuilder {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public WaveformEnvelopeBuilder() {}
        public android.os.VibrationEffect.WaveformEnvelopeBuilder addControlPoint(float p0, float p1, long p2) { return this; }
        public android.os.VibrationEffect build() { return null; }
        public android.os.VibrationEffect.WaveformEnvelopeBuilder setInitialFrequencyHz(float p0) { meglerProps.put("InitialFrequencyHz", Float.valueOf(p0)); return this; }
    }
    // ---- end of generated nested classes
}

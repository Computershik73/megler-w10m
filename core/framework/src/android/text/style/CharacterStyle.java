package android.text.style;

import android.text.TextPaint;

public abstract class CharacterStyle {
    public abstract void updateDrawState(TextPaint tp);
    /** Another that looks the same, for the same style at more than one place of a text, which has each object at one alone. (It was the same one, and the first place lost it.) */
    public static CharacterStyle wrap(CharacterStyle s) { return s instanceof MetricAffectingSpan ? new MetricAffectingSpan.Passthrough((MetricAffectingSpan) s) : new Passthrough(s); }
    public CharacterStyle getUnderlying() { return this; }
    private static final class Passthrough extends CharacterStyle {
        private final CharacterStyle mStyle;
        Passthrough(CharacterStyle s) { mStyle = s; }
        @Override public void updateDrawState(TextPaint tp) { mStyle.updateDrawState(tp); }
        @Override public CharacterStyle getUnderlying() { return mStyle.getUnderlying(); }
    }
}

package android.text.style;

import android.text.TextPaint;

public abstract class MetricAffectingSpan extends CharacterStyle implements UpdateLayout {
    public abstract void updateMeasureState(TextPaint tp);
    @Override public MetricAffectingSpan getUnderlying() { return this; }
    /* (CharacterStyle.wrap's.) */
    static final class Passthrough extends MetricAffectingSpan {
        private final MetricAffectingSpan mStyle;
        Passthrough(MetricAffectingSpan s) { mStyle = s; }
        @Override public void updateDrawState(TextPaint tp) { mStyle.updateDrawState(tp); }
        @Override public void updateMeasureState(TextPaint tp) { mStyle.updateMeasureState(tp); }
        @Override public MetricAffectingSpan getUnderlying() { return mStyle.getUnderlying(); }
    }
}

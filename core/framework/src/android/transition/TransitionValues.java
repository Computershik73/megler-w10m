package android.transition;
public class TransitionValues {
    public android.view.View view;
    public final java.util.Map<String, Object> values = new java.util.HashMap<>();
    public TransitionValues() {}
    public TransitionValues(android.view.View v) { view = v; }
    @Override public boolean equals(Object o) { return o instanceof TransitionValues && view == ((TransitionValues) o).view && values.equals(((TransitionValues) o).values); }
    @Override public int hashCode() { return 31 * java.util.Objects.hashCode(view) + values.hashCode(); }
}

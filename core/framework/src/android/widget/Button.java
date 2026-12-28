package android.widget;
public class Button extends TextView {
    public Button(android.content.Context c) { this(c, null); }
    public Button(android.content.Context c, android.util.AttributeSet a) { this(c, a, android.R.attr.buttonStyle); }
    public Button(android.content.Context c, android.util.AttributeSet a, int s) { this(c, a, s, 0); }
    public Button(android.content.Context c, android.util.AttributeSet a, int s, int r) { super(c, a, s, r); }
    @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
    /* (A hand over one that can be pressed, as Android's.) */
    @Override public android.view.PointerIcon onResolvePointerIcon(android.view.MotionEvent e, int i) {
        if (getPointerIcon() == null && isClickable() && isEnabled()) return android.view.PointerIcon.getSystemIcon(getContext(), android.view.PointerIcon.TYPE_HAND);
        return super.onResolvePointerIcon(e, i);
    }
}

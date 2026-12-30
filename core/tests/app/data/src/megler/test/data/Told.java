package megler.test.data;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.TreeSet;

/**
 * A view with setters of its own hears by them what its layout says of it: Android's constructor of a view calls them, before the class's own fields have
 * what they begin with. Signal's bubble of a message (ConversationItemBodyBubble) makes its drawable so.
 */
public class Told extends LinearLayout {
    private TreeSet<String> told;                   /* (nothing given here: it is there before this class's own constructor comes) */
    private Drawable mine;

    public Told(Context c, AttributeSet a) { super(c, a); }
    private void hear(String what) {
        if (told == null) told = new TreeSet<>();
        if (!told.add(what)) told.add(what + " twice");
    }
    @Override public void setBackground(Drawable d) { hear("background"); mine = new InsetDrawable(d, 3); super.setBackground(mine); }
    @Override public void setForeground(Drawable d) { hear("foreground " + (d instanceof ColorDrawable ? Integer.toHexString(((ColorDrawable) d).getColor()) : "?")); super.setForeground(d); }
    @Override public void setForegroundGravity(int g) { hear("foregroundGravity " + Integer.toHexString(g)); super.setForegroundGravity(g); }
    @Override public void setForegroundTintList(ColorStateList t) { hear("foregroundTint " + Integer.toHexString(t.getDefaultColor())); super.setForegroundTintList(t); }
    @Override public void setAlpha(float a) { hear("alpha " + a); super.setAlpha(a); }
    @Override public void setContentDescription(CharSequence t) { hear("contentDescription " + t); super.setContentDescription(t); }
    @Override public void setLabelFor(int id) { hear("labelFor " + (id == android.R.id.text1)); super.setLabelFor(id); }
    @Override public void setImportantForAccessibility(int m) { hear("importantForAccessibility " + m); super.setImportantForAccessibility(m); }
    @Override public void setAccessibilityLiveRegion(int m) { hear("liveRegion " + m); super.setAccessibilityLiveRegion(m); }
    @Override public void setAccessibilityPaneTitle(CharSequence t) { hear("paneTitle " + t); super.setAccessibilityPaneTitle(t); }
    @Override public void setAccessibilityTraversalBefore(int id) { hear("before " + (id == android.R.id.text2)); super.setAccessibilityTraversalBefore(id); }
    @Override public void setAccessibilityTraversalAfter(int id) { hear("after " + (id == android.R.id.icon)); super.setAccessibilityTraversalAfter(id); }
    @Override public void setOverScrollMode(int m) { hear("overScrollMode " + m); super.setOverScrollMode(m); }
    @Override public void setTranslationX(float t) { hear("translationX " + t); super.setTranslationX(t); }
    @Override public void setTranslationY(float t) { hear("translationY " + t); super.setTranslationY(t); }
    @Override public void setTranslationZ(float t) { hear("translationZ " + t); super.setTranslationZ(t); }
    @Override public void setElevation(float t) { hear("elevation " + t); super.setElevation(t); }
    @Override public void setRotation(float t) { hear("rotation " + t); super.setRotation(t); }
    @Override public void setRotationX(float t) { hear("rotationX " + t); super.setRotationX(t); }
    @Override public void setRotationY(float t) { hear("rotationY " + t); super.setRotationY(t); }
    @Override public void setScaleX(float t) { hear("scaleX " + t); super.setScaleX(t); }
    @Override public void setScaleY(float t) { hear("scaleY " + t); super.setScaleY(t); }
    @Override public void setPivotX(float t) { hear("pivotX " + t); super.setPivotX(t); }
    @Override public void setScrollContainer(boolean y) { hear("scrollContainer " + y); super.setScrollContainer(y); }
    @Override public void scrollTo(int x, int y) { hear("scrollTo " + x + "," + y); super.scrollTo(x, y); }
    @Override public void setKeyboardNavigationCluster(boolean y) { hear("cluster " + y); super.setKeyboardNavigationCluster(y); }
    @Override public void setFocusedByDefault(boolean y) { hear("focusedByDefault " + y); super.setFocusedByDefault(y); }
    @Override public void setDefaultFocusHighlightEnabled(boolean y) { hear("highlight " + y); super.setDefaultFocusHighlightEnabled(y); }
    @Override public void setAutofillHints(String... h) { hear("autofillHints " + String.join("|", h)); super.setAutofillHints(h); }
    @Override public void setOutlineProvider(ViewOutlineProvider p) { hear("outline " + (p == ViewOutlineProvider.BOUNDS)); super.setOutlineProvider(p); }
    @Override public void setTooltipText(CharSequence t) { hear("tooltip " + t); super.setTooltipText(t); }
    @Override public void setClipToPadding(boolean y) { hear("clipToPadding " + y); super.setClipToPadding(y); }
    @Override public void setClipChildren(boolean y) { hear("clipChildren " + y); super.setClipChildren(y); }
    @Override public void setTransitionGroup(boolean y) { hear("transitionGroup " + y); super.setTransitionGroup(y); }
    @Override public void setMotionEventSplittingEnabled(boolean y) { hear("split " + y); super.setMotionEventSplittingEnabled(y); }
    @Override public void setDescendantFocusability(int f) { hear("descendants " + Integer.toHexString(f)); super.setDescendantFocusability(f); }
    @Override public void setTouchscreenBlocksFocus(boolean y) { hear("blocksFocus " + y); super.setTouchscreenBlocksFocus(y); }

    /** The names of what it did not hear, or heard otherwise, and what its getters say. */
    static String heard(Activity a) {
        Told v = (Told) a.getLayoutInflater().inflate(R.layout.told, null);
        StringBuilder b = new StringBuilder();
        for (String t : v.told) b.append(t).append("; ");
        return b.append(v.getBackground() == v.mine).append(' ').append(v.getAccessibilityLiveRegion()).append(' ').append(v.getAccessibilityPaneTitle()).append(' ')
                .append(v.getAccessibilityTraversalBefore() == android.R.id.text2).append(' ').append(v.getAccessibilityTraversalAfter() == android.R.id.icon).append(' ')
                .append(v.getPaddingLeft()).append(',').append(v.getPaddingTop()).append(' ').append(v.isTransitionGroup()).toString();
    }

    /** A plain one hears of nothing but the mode of its edges, as there; and one without attributes keeps what a view begins with. */
    static String plain(Activity a) {
        Told v = (Told) a.getLayoutInflater().inflate(R.layout.told_plain, null);
        return v.told + " " + v.getBackground() + " " + v.getAccessibilityTraversalBefore() + " " + v.getAccessibilityTraversalAfter() + " " + v.getAccessibilityLiveRegion() + " " + v.isTransitionGroup();
    }

    /** Signal's bubble: what its own setBackground makes is asked for at once, by a list's first row. */
    public static class Bubble extends LinearLayout {
        private Drawable projected;
        public Bubble(Context c, AttributeSet a) { super(c, a); }
        @Override public void setBackground(Drawable d) { super.setBackground(projected = new InsetDrawable(d, 0)); }
        int unbind() { return projected.getOpacity(); }
    }
    static String bubble(Activity a) {
        ViewGroup row = (ViewGroup) a.getLayoutInflater().inflate(R.layout.told_bubble, null);
        Bubble b = (Bubble) row.getChildAt(0);
        try { return b.unbind() + " " + (b.getBackground() == b.projected); } catch (NullPointerException e) { return "its setBackground was never called"; }
    }

    /** What a transition takes for one thing: a group with a background, a name or an outline of its own, or that says so. */
    static String groups(Activity a) {
        FrameLayout f = new FrameLayout(a);
        View one = new View(a), two = new View(a);
        f.addView(one); f.addView(two);
        StringBuilder b = new StringBuilder().append(f.isTransitionGroup());
        f.setBackground(new ColorDrawable(0xFF204060)); b.append(f.isTransitionGroup());
        f.setTransitionGroup(false); b.append(f.isTransitionGroup());
        FrameLayout g = new FrameLayout(a); g.setTransitionName("it"); b.append(' ').append(g.isTransitionGroup());
        FrameLayout h = new FrameLayout(a); h.setOutlineProvider(ViewOutlineProvider.BOUNDS); b.append(h.isTransitionGroup()); h.setOutlineProvider(null); b.append(h.isTransitionGroup());
        h.setTransitionGroup(true); b.append(h.isTransitionGroup());
        return b.toString();
    }
}

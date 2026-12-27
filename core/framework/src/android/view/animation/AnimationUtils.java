package android.view.animation;
public class AnimationUtils {
    /*
     * The animations' clock, a thread's own: within a frame it stands at the frame's time (Choreographer locks it), so all
     * that moves in one frame moves to the same moment; otherwise it goes by the system's, and never back.
     */
    private static final class Clock { boolean locked; long frame, last, shown; }
    private static final ThreadLocal<Clock> sClock = new ThreadLocal<>();
    private static Clock clock() { Clock c = sClock.get(); if (c == null) sClock.set(c = new Clock()); return c; }
    public static void lockAnimationClock(long frameMillis) { lockAnimationClock(frameMillis, 0); }
    public static void lockAnimationClock(long frameMillis, long expectedPresentationNanos) {
        Clock c = clock();
        c.locked = true;
        c.frame = frameMillis;
        c.shown = expectedPresentationNanos;
    }
    public static void unlockAnimationClock() { clock().locked = false; }
    public static long currentAnimationTimeMillis() {
        Clock c = clock();
        return c.locked ? Math.max(c.frame, c.last) : (c.last = android.os.SystemClock.uptimeMillis());
    }
    /** When what is drawn now is to be on the screen; outside a frame, now. */
    public static long getExpectedPresentationTimeNanos() { Clock c = clock(); return c.locked && c.shown != 0 ? c.shown : android.os.SystemClock.uptimeMillis() * 1_000_000L; }
    public static long getExpectedPresentationTimeMillis() { return getExpectedPresentationTimeNanos() / 1_000_000L; }
    public static Animation loadAnimation(android.content.Context c, int id) { return c.getResources().meglerLoadAnimation(id); }
    public static Interpolator loadInterpolator(android.content.Context c, int id) { return loadInterpolator(c.getResources(), c.getTheme(), id); }
    public static Interpolator loadInterpolator(android.content.res.Resources r, android.content.res.Resources.Theme t, int id) { return megler.ResInflate.interpolator(r, t, r.getAnimation(id)); }
    public static LayoutAnimationController loadLayoutAnimation(android.content.Context c, int id) {
        final android.content.res.XmlResourceParser p = c.getResources().getAnimation(id);
        try {
            for (int t = p.next(); t != org.xmlpull.v1.XmlPullParser.END_DOCUMENT; t = p.next()) {
                if (t != org.xmlpull.v1.XmlPullParser.START_TAG) continue;
                final android.util.AttributeSet a = android.util.Xml.asAttributeSet(p);
                if ("layoutAnimation".equals(p.getName())) return new LayoutAnimationController(c, a);
                if ("gridLayoutAnimation".equals(p.getName())) return new GridLayoutAnimationController(c, a);
                throw new android.view.InflateException("Unknown layout animation name: " + p.getName());
            }
            return null;
        } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) {
            throw new android.content.res.Resources.NotFoundException("Can't load animation resource ID #0x" + Integer.toHexString(id), e);
        } finally {
            p.close();
        }
    }
    public static Animation makeInAnimation(android.content.Context c, boolean fromLeft) { return slide(c, fromLeft ? "slide_in_left" : "slide_in_right", new DecelerateInterpolator()); }
    public static Animation makeOutAnimation(android.content.Context c, boolean toRight) { return slide(c, toRight ? "slide_out_right" : "slide_out_left", new AccelerateInterpolator()); }
    public static Animation makeInChildBottomAnimation(android.content.Context c) { return slide(c, "slide_in_child_bottom", new AccelerateInterpolator()); }
    private static Animation slide(android.content.Context c, String name, Interpolator i) {
        Animation a = loadAnimation(c, android.content.res.Resources.getSystem().getIdentifier(name, "anim", "android"));
        a.setInterpolator(i);
        a.setStartTime(currentAnimationTimeMillis());
        return a;
    }
}

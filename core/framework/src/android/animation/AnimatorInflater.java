package android.animation;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Path;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.InflateException;
import android.view.animation.AnimationUtils;
import java.util.ArrayList;
import megler.PathData;
import megler.S;
import org.xmlpull.v1.XmlPullParser;

/**
 * Animators from their XML, as Android's: a <set>, an <animator>, an <objectAnimator> of one property, of several
 * (<propertyValuesHolder>, with <keyframe>s where it has them), or of two along a path (pathData with propertyXName and
 * propertyYName); values are floats, ints, colours or path data, by valueType or by what they are.
 */
public class AnimatorInflater {
    /* android:valueType's numbers, and that of none given. */
    private static final int FLOAT = 0, INT = 1, PATH = 2, COLOR = 3, NONE = 4;

    public static Animator loadAnimator(Context c, int id) { return loadAnimator(c.getResources(), c.getTheme(), id); }
    public static Animator loadAnimator(Resources r, Resources.Theme t, int id) { return loadAnimator(r, t, id, 1); }
    /** (Hidden: `pixel` is the size of a pixel in the units of the paths in it, a vector drawable's.) */
    public static Animator loadAnimator(Resources r, Resources.Theme t, int id, float pixel) {
        try (android.content.res.XmlResourceParser p = r.getAnimation(id)) {
            return read(r, t, p, null, pixel);
        } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) {
            Resources.NotFoundException no = new Resources.NotFoundException("Can't load animation resource ID #0x" + Integer.toHexString(id));
            no.initCause(e);
            throw no;
        }
    }

    /*
     * What the element the parser is in has in it, or the whole file: its last animator, all of them in `into` where one is
     * given. An element that is none of an animator's is thrown for ("Unknown animator name"): a view animation's <alpha>,
     * <translate>, <scale> or <rotate>, alone or in a <set>. AndroidX's fragments count on that: an animation resource whose
     * type is not named "anim" is tried as an animator first and taken as a view animation when that fails
     * (FragmentAnim.loadAnimation), and Facebook's apps name the type of theirs "anim.2". A ValueAnimator was made of anything
     * here, so Messenger's fragments, which come in with an <alpha> of 200 ms, came in by an animator that animates nothing: a
     * fragment waits for its animator's end before it is resumed (SpecialEffectsController), where a view animation lets it be
     * resumed at once. The step of Messenger's first-run screen that asks to import the contacts opens its Bloks screen from
     * onActivityCreated and only learns it did in onPause; paused 50 ms later by that screen, before its animator was over, it
     * never was resumed, so never paused, and on coming back it did not move on: the screen stayed until Back (0.1.0.673).
     */
    private static Animator read(Resources r, Resources.Theme t, XmlPullParser p, ArrayList<Animator> into, float pixel)
            throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        Animator last = null;
        int depth = p.getDepth(), type;
        while ((type = p.next()) != XmlPullParser.END_DOCUMENT && (type != XmlPullParser.END_TAG || p.getDepth() > depth)) {
            if (type != XmlPullParser.START_TAG) continue;
            String name = p.getName();
            if ("propertyValuesHolder".equals(name)) {              /* these belong to the animator they stand in, or behind */
                ArrayList<PropertyValuesHolder> all = new ArrayList<>();
                for (; type != XmlPullParser.END_TAG && type != XmlPullParser.END_DOCUMENT; type = p.next()) {
                    if (type != XmlPullParser.START_TAG || !"propertyValuesHolder".equals(p.getName())) continue;
                    PropertyValuesHolder h = holder(r, t, p);
                    if (h != null) all.add(h);
                }
                if (!all.isEmpty() && last instanceof ValueAnimator) ((ValueAnimator) last).setValues(all.toArray(new PropertyValuesHolder[0]));
                if (p.getDepth() <= depth) break;
                continue;
            }
            if ("set".equals(name)) {
                TypedArray a = attributes(r, t, p, S.AnimatorSet);
                boolean sequentially = a.getInt(S.AnimatorSet_ordering, 0) == 1;
                a.recycle();
                ArrayList<Animator> children = new ArrayList<>();
                read(r, t, p, children, pixel);
                AnimatorSet set = new AnimatorSet();
                if (sequentially) set.playSequentially(children); else set.playTogether(children);
                last = set;
            } else if ("objectAnimator".equals(name)) last = animator(r, t, p, new ObjectAnimator(), pixel);
            else if ("animator".equals(name)) last = animator(r, t, p, new ValueAnimator(), pixel);
            else throw new RuntimeException("Unknown animator name: " + name);
            if (into != null) into.add(last);
        }
        return last;
    }
    private static TypedArray attributes(Resources r, Resources.Theme t, XmlPullParser p, int[] which) {
        AttributeSet set = android.util.Xml.asAttributeSet(p);
        return t != null ? t.obtainStyledAttributes(set, which, 0, 0) : r.obtainAttributes(set, which);
    }

    private static ValueAnimator animator(Resources r, Resources.Theme t, XmlPullParser p, ValueAnimator v, float pixel) {
        TypedArray a = attributes(r, t, p, S.Animator);
        int type = a.getInt(S.Animator_valueType, NONE);
        if (type == NONE) type = color(a, S.Animator_valueFrom) || color(a, S.Animator_valueTo) ? COLOR : FLOAT;
        PropertyValuesHolder h = values(a, type, S.Animator_valueFrom, S.Animator_valueTo, "");
        if (h != null) v.setValues(h);
        v.setDuration(a.getInt(S.Animator_duration, 300));
        v.setStartDelay(a.getInt(S.Animator_startOffset, 0));
        v.setRepeatCount(a.getInt(S.Animator_repeatCount, 0));
        v.setRepeatMode(a.getInt(S.Animator_repeatMode, ValueAnimator.RESTART));
        int curve = a.getResourceId(S.Animator_interpolator, 0);
        a.recycle();
        if (v instanceof ObjectAnimator) {
            a = attributes(r, t, p, S.PropertyAnimator);
            property((ObjectAnimator) v, a, type == FLOAT || type == PATH, pixel);
            a.recycle();
        }
        if (curve != 0) v.setInterpolator(AnimationUtils.loadInterpolator(r, t, curve));
        return v;
    }
    /* What an <objectAnimator> moves: a property, or one or two by the coordinates of a path. */
    private static void property(ObjectAnimator v, TypedArray a, boolean floats, float pixel) {
        String data = a.getString(S.PropertyAnimator_pathData);
        if (data == null) { v.setPropertyName(a.getString(S.PropertyAnimator_propertyName)); return; }
        String x = a.getString(S.PropertyAnimator_propertyXName), y = a.getString(S.PropertyAnimator_propertyYName);
        if (x == null && y == null) throw new InflateException(a.getPositionDescription() + " propertyXName or propertyYName is needed for PathData");
        Path path = PathData.parse(data);
        PropertyValuesHolder hx = x == null ? null : PropertyValuesHolder.ofCoordinate(x, null, path, false, !floats, 0.5f * pixel);
        PropertyValuesHolder hy = y == null ? null : PropertyValuesHolder.ofCoordinate(y, null, path, true, !floats, 0.5f * pixel);
        if (hx == null) v.setValues(hy); else if (hy == null) v.setValues(hx); else v.setValues(hx, hy);
    }

    private static boolean color(int type) { return type >= TypedValue.TYPE_FIRST_COLOR_INT && type <= TypedValue.TYPE_LAST_COLOR_INT; }
    private static int kind(TypedArray a, int index) { TypedValue v = a.peekValue(index); return v == null ? TypedValue.TYPE_NULL : v.type; }
    private static boolean color(TypedArray a, int index) { return color(kind(a, index)); }
    private static float number(TypedArray a, int index) { return kind(a, index) == TypedValue.TYPE_DIMENSION ? a.getDimension(index, 0) : a.getFloat(index, 0); }
    private static int whole(TypedArray a, int index) {
        int kind = kind(a, index);
        return kind == TypedValue.TYPE_DIMENSION ? (int) a.getDimension(index, 0) : color(kind) ? a.getColor(index, 0) : a.getInt(index, 0);
    }
    /* From valueFrom to valueTo; with one of them alone, to it from what the property is. */
    private static PropertyValuesHolder values(TypedArray a, int type, int from, int to, String name) {
        boolean hasFrom = kind(a, from) != TypedValue.TYPE_NULL, hasTo = kind(a, to) != TypedValue.TYPE_NULL;
        if (type == NONE) type = color(a, from) || color(a, to) ? COLOR : FLOAT;
        if (type == PATH) {
            String f = a.getString(from), g = a.getString(to);
            if (f == null && g == null) return null;
            if (f == null || g == null) return PropertyValuesHolder.ofObject(name, new Morph(), new PathData(f != null ? f : g));
            PathData x = new PathData(f), y = new PathData(g);
            if (!x.canMorph(y)) throw new InflateException(" Can't morph from " + f + " to " + g);
            return PropertyValuesHolder.ofObject(name, new Morph(), x, y);
        }
        if (type == FLOAT) {
            return hasFrom && hasTo ? PropertyValuesHolder.ofFloat(name, number(a, from), number(a, to)) : PropertyValuesHolder.ofFloat(name, number(a, hasFrom ? from : to));
        }
        if (!hasFrom && !hasTo) return null;
        PropertyValuesHolder h = hasFrom && hasTo ? PropertyValuesHolder.ofInt(name, whole(a, from), whole(a, to)) : PropertyValuesHolder.ofInt(name, whole(a, hasFrom ? from : to));
        if (type == COLOR) h.setEvaluator(ArgbEvaluator.getInstance());
        return h;
    }
    /* One shape turned into another. */
    private static final class Morph implements TypeEvaluator<PathData> {
        private PathData mBetween;
        @Override public PathData evaluate(float f, PathData a, PathData b) { return mBetween = PathData.between(mBetween, a, b, f); }
    }

    /* The parser is left at the element's end. */
    private static PropertyValuesHolder holder(Resources r, Resources.Theme t, XmlPullParser p) throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {
        TypedArray a = attributes(r, t, p, S.PropertyValuesHolder);
        String name = a.getString(S.PropertyValuesHolder_propertyName);
        int type = a.getInt(S.PropertyValuesHolder_valueType, NONE), of = type, next;
        ArrayList<Keyframe> k = new ArrayList<>();
        int depth = p.getDepth();
        while ((next = p.next()) != XmlPullParser.END_DOCUMENT && (next != XmlPullParser.END_TAG || p.getDepth() > depth)) {
            if (next != XmlPullParser.START_TAG || !"keyframe".equals(p.getName())) continue;
            TypedArray f = attributes(r, t, p, S.Keyframe);
            if (of == NONE) of = color(f, S.Keyframe_value) ? COLOR : FLOAT;
            k.add(keyframe(r, t, f, of));
            f.recycle();
        }
        PropertyValuesHolder h;
        if (k.isEmpty()) h = values(a, type, S.PropertyValuesHolder_valueFrom, S.PropertyValuesHolder_valueTo, name);
        else {
            h = PropertyValuesHolder.ofKeyframe(name, spread(k));
            if (of == COLOR) h.setEvaluator(ArgbEvaluator.getInstance());
        }
        a.recycle();
        return h;
    }
    private static Keyframe keyframe(Resources r, Resources.Theme t, TypedArray a, int type) {
        float at = a.getFloat(S.Keyframe_fraction, -1);
        Keyframe k = !a.hasValue(S.Keyframe_value) ? empty(type == FLOAT, at)
            : type == FLOAT ? Keyframe.ofFloat(at, a.getFloat(S.Keyframe_value, 0)) : Keyframe.ofInt(at, whole(a, S.Keyframe_value));
        int curve = a.getResourceId(S.Keyframe_interpolator, 0);
        if (curve != 0) k.setInterpolator(AnimationUtils.loadInterpolator(r, t, curve));
        return k;
    }
    private static Keyframe empty(boolean floats, float at) { return floats ? Keyframe.ofFloat(at) : Keyframe.ofInt(at); }
    /*
     * Keyframes from 0 to 1: the first and the last are there where they do not say where they are, and one that has the
     * property's own value stands there where they are elsewhere; the others that do not say lie evenly between their neighbours.
     */
    private static Keyframe[] spread(ArrayList<Keyframe> k) {
        Keyframe first = k.get(0), last = k.get(k.size() - 1);
        if (last.getFraction() < 0) last.setFraction(1);
        else if (last.getFraction() < 1) k.add(empty(last.getType() == float.class, 1));
        if (first.getFraction() < 0) first.setFraction(0);
        else if (first.getFraction() != 0) k.add(0, empty(first.getType() == float.class, 0));
        for (int i = 1; i < k.size(); i++) {
            if (k.get(i).getFraction() >= 0) continue;
            int next = i;
            while (k.get(next).getFraction() < 0) next++;
            float from = k.get(i - 1).getFraction(), step = (k.get(next).getFraction() - from) / (next - i + 1);
            for (int j = i; j < next; j++) k.get(j).setFraction(from += step);
        }
        return k.toArray(new Keyframe[0]);
    }

    /** A <selector> of animators; each stands in its <item>, or is named by its android:animation. */
    public static StateListAnimator loadStateListAnimator(Context c, int id) {
        try (android.content.res.XmlResourceParser p = c.getResources().getAnimation(id)) {
            StateListAnimator all = new StateListAnimator();
            AttributeSet set = android.util.Xml.asAttributeSet(p);
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG || !"item".equals(p.getName())) continue;
                int[] states = megler.ResInflate.stateSpec(set);
                int named = 0;
                for (int i = 0; i < set.getAttributeCount(); i++) if (set.getAttributeNameResource(i) == android.R.attr.animation) named = set.getAttributeResourceValue(i, 0);
                Animator a = named != 0 ? loadAnimator(c, named) : read(c.getResources(), c.getTheme(), p, null, 1);
                if (a == null) throw new Resources.NotFoundException("animation state item must have a valid animation");
                all.addState(states, a);
            }
            return all;
        } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) {
            Resources.NotFoundException no = new Resources.NotFoundException("Can't load state list animator resource ID #0x" + Integer.toHexString(id));
            no.initCause(e);
            throw no;
        }
    }
}

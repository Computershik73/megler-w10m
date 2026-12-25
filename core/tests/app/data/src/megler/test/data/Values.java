package megler.test.data;

import android.app.PictureInPictureParams;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.shapes.RoundRectShape;
import android.hardware.camera2.params.MeteringRectangle;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.os.Parcel;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.ArrayMap;
import android.util.ArraySet;
import android.util.DisplayMetrics;
import android.util.LongSparseArray;
import android.util.LruCache;
import android.util.Range;
import android.util.Rational;
import android.util.SparseBooleanArray;
import android.util.SparseIntArray;
import android.view.WindowInsets;
import android.view.autofill.AutofillValue;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;

/** Values that are the same are equal and say what they are: ranges and what they have in common, fractions, the collections in arrays, insets, a style at two places of a text. */
final class Values {
    private Values() {}
    private static void is(StringBuilder bad, String what, Object want, Object got) { Animations.is(bad, what, want, got); }
    private static String same(Object a, Object b) { return a.equals(b) + " " + (a.hashCode() == b.hashCode()); }
    static String all(Context c) {
        final StringBuilder bad = new StringBuilder();
        final Range<Integer> r = new Range<>(10, 30);
        is(bad, "what two ranges have", "[20, 30] [10, 30] [15, 20] true true", r.intersect(new Range<>(20, 40)) + " " + r.intersect(5, 50) + " " + r.intersect(15, 20) + " " + (r.intersect(0, 99) == r) + " " + same(r, Range.create(10, 30)).equals("true true"));
        String none = "";
        try { none = r.intersect(31, 40) + ""; } catch (IllegalArgumentException e) { none = "none"; }
        is(bad, "and what covers both; nothing in common", "[10, 40] [5, 30] [10, 35] true false none", r.extend(new Range<>(20, 40)) + " " + r.extend(5, 6) + " " + r.extend(35) + " " + r.contains(new Range<>(11, 30)) + " " + r.contains(new Range<>(9, 30)) + " " + none);
        is(bad, "fractions", "3/2 -1/2 Infinity -Infinity NaN 0/1", new Rational(6, 4) + " " + new Rational(2, -4) + " " + new Rational(3, 0) + " " + new Rational(-3, 0) + " " + new Rational(0, 0) + " " + new Rational(0, -7));
        is(bad, "in their order", "-1 0 1 1 -1 true true", new Rational(1, 3).compareTo(new Rational(1, 2)) + " " + new Rational(2, 4).compareTo(new Rational(1, 2)) + " " + Rational.NaN.compareTo(Rational.POSITIVE_INFINITY) + " "
            + Rational.POSITIVE_INFINITY.compareTo(new Rational(9, 1)) + " " + Rational.NEGATIVE_INFINITY.compareTo(Rational.ZERO) + " " + same(new Rational(16, 9), Rational.parseRational("32:18")));
        is(bad, "what they are", "true true true true 2147483647 1.5", Rational.NaN.isNaN() + " " + Rational.POSITIVE_INFINITY.isInfinite() + " " + Rational.ZERO.isZero() + " " + new Rational(3, 2).isFinite() + " " + Rational.POSITIVE_INFINITY.intValue() + " " + new Rational(3, 2).floatValue());

        final ArrayMap<String, Integer> m = new ArrayMap<>();
        final HashMap<String, Integer> h = new HashMap<>();
        for (int i = 0; i < 40; i++) { m.put("k" + i * 7 % 40, i); h.put("k" + i * 7 % 40, i); }
        m.put(null, -1);
        h.put(null, -1);
        boolean ordered = true;
        for (int i = 1; i < m.size(); i++) ordered &= hash(m.keyAt(i - 1)) <= hash(m.keyAt(i));
        is(bad, "a map in arrays", "41 true true true true true", m.size() + " " + ordered + " " + m.equals(h) + " " + h.equals(m) + " " + (m.hashCode() == h.hashCode()) + " " + (m.valueAt(m.indexOfKey("k3")).equals(h.get("k3"))));
        for (Iterator<Map.Entry<String, Integer>> i = m.entrySet().iterator(); i.hasNext();) { final Map.Entry<String, Integer> e = i.next(); if (e.getKey() == null || e.getValue() % 2 == 0) i.remove(); else e.setValue(-e.getValue()); }
        h.remove(null);
        h.values().removeIf(v -> v % 2 == 0);
        h.replaceAll((k, v) -> -v);
        is(bad, "walked, changed and shortened", "20 true true false", m.size() + " " + m.equals(h) + " " + m.keySet().equals(h.keySet()) + " " + m.containsKey("k0"));
        final ArrayMap<String, Integer> few = new ArrayMap<>();
        final String nothing = few.toString();
        few.put("a", 1);
        is(bad, "said", "{} {a=1}", nothing + " " + few);
        final ArraySet<String> s = new ArraySet<>(Arrays.asList("a", "b", "c", "b"));
        is(bad, "a set", "3 true true false {a, b, c}", s.size() + " " + s.equals(new HashSet<>(Arrays.asList("c", "b", "a"))) + " " + (s.indexOf("b") == 1) + " " + s.add("a") + " " + s);
        final ArraySet<String> t = new ArraySet<>(Arrays.asList("a", "z"));
        is(bad, "less another", "true {b, c}", s.removeAll(t) + " " + s);

        final SparseBooleanArray b1 = new SparseBooleanArray(), b2 = new SparseBooleanArray(50);
        for (int i : new int[] { 5, 1, 9 }) b1.put(i, i != 1);
        for (int i : new int[] { 9, 5, 1 }) b2.put(i, i != 1);
        is(bad, "by whole numbers", "{1=false, 5=true, 9=true} true true", b1 + " " + same(b1, b2));
        final SparseIntArray n = new SparseIntArray();
        n.put(3, 4);
        final LongSparseArray<String> l = new LongSparseArray<>();
        l.put(8, "eight");
        l.put(2, "two");
        l.remove(8);
        is(bad, "what is in them", "{3=4} {2=two} LruCache[maxSize=2,hits=1,misses=1,hitRate=50%]", n + " " + l + " " + used());

        final DisplayMetrics d1 = c.getResources().getDisplayMetrics(), d2 = new DisplayMetrics();
        d2.setTo(d1);
        is(bad, "a screen's measures", "true true", same(d1, (Object) d2));
        final WindowInsets i1 = new WindowInsets.Builder().setSystemWindowInsets(android.graphics.Insets.of(1, 2, 3, 4)).build(), i2 = new WindowInsets.Builder().setSystemWindowInsets(android.graphics.Insets.of(1, 2, 3, 4)).build();
        is(bad, "insets", "true true false", same(i1, i2) + " " + i1.equals(i1.consumeSystemWindowInsets()));
        is(bad, "a shape", "true true false", same(new RoundRectShape(new float[8], null, null), new RoundRectShape(new float[8], null, null)) + " " + new RoundRectShape(new float[8], null, null).equals(new RoundRectShape(null, null, null)));
        final AudioFormat f = new AudioFormat.Builder().setSampleRate(48000).build();
        is(bad, "a sound's form", "true true", same(f, new AudioFormat.Builder().setSampleRate(48000).build()));
        final android.content.res.Resources.Theme q = c.getResources().newTheme(), w = c.getResources().newTheme();
        q.applyStyle(R.style.Words, true);
        w.applyStyle(R.style.Words, true);
        final String one = same(q, w);
        w.applyStyle(R.style.Stars, true);
        is(bad, "themes", "true true false", one + " " + q.equals(w));
        is(bad, "a place the camera looks at", "true true 5 [5,6][15,26]", same(new MeteringRectangle(5, 6, 10, 20, 7), new MeteringRectangle(new Rect(5, 6, 15, 26), 7)) + " " + new MeteringRectangle(5, 6, 10, 20, 7).getX() + " " + new MeteringRectangle(5, 6, 10, 20, 7).getRect().toShortString());

        final Parcel p = Parcel.obtain();
        AutofillValue.forText("word").writeToParcel(p, 0);
        AutofillValue.forDate(77).writeToParcel(p, 0);
        p.setDataPosition(0);
        final AutofillValue v = AutofillValue.CREATOR.createFromParcel(p);
        is(bad, "what fills a field", "word true true true 77 4 true", v.getTextValue() + " " + same(v, AutofillValue.forText("word")) + " " + v.isText() + " " + AutofillValue.CREATOR.createFromParcel(p).getDateValue() + " " + AutofillValue.forList(4).getListValue() + " " + AutofillValue.forToggle(true).getToggleValue());
        p.recycle();
        final PictureInPictureParams pip = new PictureInPictureParams.Builder().setAspectRatio(new Rational(32, 18)).setSourceRectHint(new Rect(1, 2, 3, 4)).build();
        is(bad, "a small picture", "16/9 true", ratio(pip) + " " + pip.equals(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).setSourceRectHint(new Rect(1, 2, 3, 4)).build()));
        final AudioManager.OnAudioFocusChangeListener ear = x -> {};
        final AudioFocusRequest a = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(new AudioAttributes.Builder().build()).setOnAudioFocusChangeListener(ear).setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(true).build();
        is(bad, "what is asked of the sound", "true true", a.willPauseWhenDucked() + " " + a.acceptsDelayedFocusGain());

        final SpannableString text = new SpannableString("one two one");
        final CharacterStyle red = new ForegroundColorSpan(0xFFFF0000);
        text.setSpan(CharacterStyle.wrap(red), 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(CharacterStyle.wrap(red), 8, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        final CharacterStyle[] all = text.getSpans(0, 11, CharacterStyle.class);
        final TextPaint paint = new TextPaint();
        all[0].updateDrawState(paint);
        is(bad, "one style at two places", "2 true true ffff0000", all.length + " " + (all[0] != all[1]) + " " + (all[0].getUnderlying() == red) + " " + Integer.toHexString(paint.getColor()));
        is(bad, "one that changes how large the letters are", "true", CharacterStyle.wrap(new RelativeSizeSpan(2)) instanceof android.text.style.MetricAffectingSpan);
        return bad.toString();
    }
    private static int hash(Object o) { return o == null ? 0 : o.hashCode(); }
    private static String used() { final LruCache<String, String> u = new LruCache<>(2); u.put("a", "b"); u.get("a"); u.get("c"); return u.toString(); }
    private static Object ratio(PictureInPictureParams p) { try { return PictureInPictureParams.class.getMethod("getAspectRatio").invoke(p); } catch (ReflectiveOperationException e) { return e; } }
}

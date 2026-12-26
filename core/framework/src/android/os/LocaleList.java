package android.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

public final class LocaleList implements Parcelable {
    private static final LocaleList sEmpty = new LocaleList();
    private static LocaleList sDefault;
    private final Locale[] mList;
    public LocaleList(Locale... list) {
        ArrayList<Locale> out = new ArrayList<>();
        for (Locale l : list) { if (l == null) throw new NullPointerException("list[" + out.size() + "] is null"); if (!out.contains(l)) out.add(l); }
        mList = out.toArray(new Locale[0]);
    }
    public Locale get(int i) { return i >= 0 && i < mList.length ? mList[i] : null; }
    public boolean isEmpty() { return mList.length == 0; }
    public int size() { return mList.length; }
    public int indexOf(Locale l) { for (int i = 0; i < mList.length; i++) if (mList[i].equals(l)) return i; return -1; }
    public String toLanguageTags() { StringBuilder b = new StringBuilder(); for (int i = 0; i < mList.length; i++) { if (i > 0) b.append(','); b.append(mList[i].toLanguageTag()); } return b.toString(); }
    public static LocaleList getEmptyLocaleList() { return sEmpty; }
    public static LocaleList forLanguageTags(String tags) {
        if (tags == null || tags.isEmpty()) return sEmpty;
        String[] t = tags.split(",");
        Locale[] l = new Locale[t.length];
        for (int i = 0; i < t.length; i++) l[i] = Locale.forLanguageTag(t[i]);
        return new LocaleList(l);
    }
    public static LocaleList getDefault() { LocaleList d = sDefault; if (d == null || !Locale.getDefault().equals(d.get(0))) sDefault = d = new LocaleList(Locale.getDefault()); return d; }
    public static LocaleList getAdjustedDefault() { return getDefault(); }
    public static void setDefault(LocaleList l) { if (l == null || l.isEmpty()) throw new IllegalArgumentException("locales is empty"); sDefault = l; Locale.setDefault(l.get(0)); }
    public static boolean isPseudoLocale(java.util.Locale l) { return false; }
    public Locale getFirstMatch(String[] supported) {
        final int i = first(java.util.Arrays.asList(supported), false);
        return i < 0 ? null : mList[i];
    }
    /* Which of the languages an app has is asked for first: by language and script, Traditional Chinese being no Simplified; the first of all if none is. */
    private int first(java.util.Collection<String> supported, boolean english) {
        if (mList.length < 2) return mList.length - 1;
        int best = Integer.MAX_VALUE;
        if (english) best = first(Locale.forLanguageTag("en-Latn"));
        for (String s : supported) best = Math.min(best, first(Locale.forLanguageTag(s)));
        return best == Integer.MAX_VALUE ? 0 : best;
    }
    private int first(Locale supported) {
        for (int i = 0; i < mList.length; i++) if (matchesLanguageAndScript(supported, mList[i])) return i;
        return Integer.MAX_VALUE;
    }
    public int getFirstMatchIndex(String[] supported) { return first(java.util.Arrays.asList(supported), false); }
    public int getFirstMatchIndexWithEnglishSupported(java.util.Collection<String> supported) { return first(supported, true); }
    public int getFirstMatchIndexWithEnglishSupported(String[] supported) { return first(java.util.Arrays.asList(supported), true); }
    public Locale getFirstMatchWithEnglishSupported(String[] supported) { final int i = first(java.util.Arrays.asList(supported), true); return i < 0 ? null : mList[i]; }
    /** Those of this list that the other has too. */
    public Locale[] getIntersection(LocaleList other) {
        final ArrayList<Locale> both = new ArrayList<>();
        for (Locale l : mList) for (Locale o : other.mList) if (matchesLanguageAndScript(o, l)) { both.add(l); break; }
        return both.toArray(new Locale[0]);
    }
    private static String script(Locale l) {
        if (!l.getScript().isEmpty()) return l.getScript();
        return android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale.forLocale(l)).getScript();
    }
    public static boolean matchesLanguageAndScript(Locale supported, Locale desired) {
        if (supported.equals(desired)) return true;
        if (!supported.getLanguage().equals(desired.getLanguage())) return false;
        final String script = script(supported);
        /* (Nobody knows how it is written: by its country then, if it says one.) */
        if (script.isEmpty()) return supported.getCountry().isEmpty() || supported.getCountry().equals(desired.getCountry());
        return script.equals(script(desired));
    }
    @Override public boolean equals(Object o) { return o instanceof LocaleList && Arrays.equals(mList, ((LocaleList) o).mList); }
    @Override public int hashCode() { return Arrays.hashCode(mList); }
    @Override public String toString() { return "[" + toLanguageTags() + "]"; }
    public int describeContents() { return 0; }
    public void writeToParcel(Parcel p, int f) { p.writeString(toLanguageTags()); }
    public static final Creator<LocaleList> CREATOR = new Creator<LocaleList>() { public LocaleList createFromParcel(Parcel p) { return forLanguageTags(p.readString()); } public LocaleList[] newArray(int n) { return new LocaleList[n]; } };
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static boolean isPseudoLocalesOnly(java.lang.String[] p0) { return false; }
    /** (The one of them the app is shown in first.) */
    public static void setDefault(LocaleList l, int first) {
        if (l == null || l.isEmpty()) throw new IllegalArgumentException("locales is empty");
        final ArrayList<Locale> all = new ArrayList<>(Arrays.asList(l.mList));
        all.add(0, all.remove(first));
        setDefault(new LocaleList(all.toArray(new Locale[0])));
    }
    // ---- end of generated members
}

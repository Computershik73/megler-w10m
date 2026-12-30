package android.view.inputmethod;

import java.util.Locale;

/** A keyboard's language and kind, as its InputMethodSubtypeBuilder or its constructor says it. Kept as it was said; nothing here chooses by it. */
public class InputMethodSubtype implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.view.inputmethod.InputMethodSubtype.class);
    public static final int SUBTYPE_ID_NONE = 0;

    private final InputMethodSubtypeBuilder mOf;
    private InputMethodSubtype(InputMethodSubtypeBuilder of) { mOf = of; }
    public InputMethodSubtype() { this(new InputMethodSubtypeBuilder()); }
    @Deprecated public InputMethodSubtype(int nameId, int iconId, String locale, String mode, String extraValue, boolean isAuxiliary, boolean overridesImplicitlyEnabledSubtype) {
        this(nameId, iconId, locale, mode, extraValue, isAuxiliary, overridesImplicitlyEnabledSubtype, 0);
    }
    @Deprecated public InputMethodSubtype(int nameId, int iconId, String locale, String mode, String extraValue, boolean isAuxiliary, boolean overridesImplicitlyEnabledSubtype, int id) {
        this(new InputMethodSubtypeBuilder().setSubtypeNameResId(nameId).setSubtypeIconResId(iconId).setSubtypeLocale(locale).setSubtypeMode(mode).setSubtypeExtraValue(extraValue)
            .setIsAuxiliary(isAuxiliary).setOverridesImplicitlyEnabledSubtype(overridesImplicitlyEnabledSubtype).setSubtypeId(id));
    }

    public int getNameResId() { return mOf.name; }
    public CharSequence getNameOverride() { return mOf.nameText; }
    public int getIconResId() { return mOf.icon; }
    @Deprecated public String getLocale() { return mOf.locale; }
    public String getLanguageTag() { return mOf.tag; }
    /** The tag, or the locale's where it says none; null where neither does. */
    public Locale getLocaleObject() {
        final String t = !mOf.tag.isEmpty() ? mOf.tag : mOf.locale.replace('_', '-');
        return t.isEmpty() ? null : Locale.forLanguageTag(t);
    }
    public String getCanonicalizedLanguageTag() {
        final Locale l = getLocaleObject();
        return l == null ? "" : l.toLanguageTag();
    }
    public String getMode() { return mOf.mode; }
    public String getExtraValue() { return mOf.extra; }
    public boolean isAuxiliary() { return mOf.auxiliary; }
    public boolean overridesImplicitlyEnabledSubtype() { return mOf.overrides; }
    public boolean isAsciiCapable() { return mOf.ascii; }
    public CharSequence getLayoutLabelNonLocalized() { return mOf.layoutText; }
    public int getLayoutLabelResource() { return mOf.layout; }
    public CharSequence getLayoutDisplayName(android.content.Context c, android.content.pm.ApplicationInfo of) { return mOf.layoutText; }
    public String getPhysicalKeyboardHintLayoutType() { return ""; }
    public boolean isSuitableForPhysicalKeyboardLayoutMapping() { return false; }
    public int getSubtypeId() { return mOf.id; }
    public boolean hasSubtypeId() { return mOf.id != SUBTYPE_ID_NONE; }

    /** The name it was given, else its language's in the phone's language. */
    public CharSequence getDisplayName(android.content.Context context, String packageName, android.content.pm.ApplicationInfo appInfo) {
        if (mOf.nameText.length() > 0) return mOf.nameText;
        final Locale l = getLocaleObject();
        return l == null ? "" : l.getDisplayName();
    }

    /* The extra value: "key=value,key,..." */
    public boolean containsExtraValueKey(String key) { return at(key) != null; }
    public String getExtraValueOf(String key) {
        final String one = at(key);
        return one == null || one.indexOf('=') < 0 ? null : one.substring(one.indexOf('=') + 1);
    }
    private String at(String key) {
        for (String one : mOf.extra.split(",")) if (one.equals(key) || one.startsWith(key + "=")) return one;
        return null;
    }

    public static java.util.List sort(android.view.inputmethod.InputMethodInfo of, java.util.List subtypes) { return new java.util.ArrayList(subtypes); }

    @Override public int hashCode() { return hasSubtypeId() ? mOf.id : java.util.Objects.hash(mOf.locale, mOf.tag, mOf.mode, mOf.extra, mOf.auxiliary, mOf.overrides, mOf.ascii); }
    @Override public boolean equals(Object o) {
        if (!(o instanceof InputMethodSubtype)) return false;
        final InputMethodSubtypeBuilder a = mOf, b = ((InputMethodSubtype) o).mOf;
        if (a.id != 0 || b.id != 0) return a.id == b.id;
        return a.name == b.name && a.icon == b.icon && a.locale.equals(b.locale) && a.tag.equals(b.tag) && a.mode.equals(b.mode) && a.extra.equals(b.extra)
            && a.auxiliary == b.auxiliary && a.overrides == b.overrides && a.ascii == b.ascii;
    }
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }

    public static class InputMethodSubtypeBuilder {
        private int name, icon, id, layout;
        private boolean auxiliary, overrides, ascii;
        private CharSequence nameText = "", layoutText = "";
        private String locale = "", tag = "", mode = "", extra = "";
        public InputMethodSubtypeBuilder() {}
        private InputMethodSubtypeBuilder(InputMethodSubtypeBuilder o) {
            name = o.name; icon = o.icon; id = o.id; layout = o.layout;
            auxiliary = o.auxiliary; overrides = o.overrides; ascii = o.ascii;
            nameText = o.nameText; layoutText = o.layoutText; locale = o.locale; tag = o.tag; mode = o.mode; extra = o.extra;
        }
        private static String or(String s) { return s == null ? "" : s; }
        public InputMethodSubtype build() { return new InputMethodSubtype(new InputMethodSubtypeBuilder(this)); }
        public InputMethodSubtypeBuilder setIsAsciiCapable(boolean v) { ascii = v; return this; }
        public InputMethodSubtypeBuilder setIsAuxiliary(boolean v) { auxiliary = v; return this; }
        public InputMethodSubtypeBuilder setLanguageTag(String v) { tag = or(v); return this; }
        public InputMethodSubtypeBuilder setLayoutLabelNonLocalized(CharSequence v) { layoutText = v == null ? "" : v; return this; }
        public InputMethodSubtypeBuilder setLayoutLabelResource(int v) { layout = v; return this; }
        public InputMethodSubtypeBuilder setOverridesImplicitlyEnabledSubtype(boolean v) { overrides = v; return this; }
        public InputMethodSubtypeBuilder setSubtypeExtraValue(String v) { extra = or(v); return this; }
        public InputMethodSubtypeBuilder setSubtypeIconResId(int v) { icon = v; return this; }
        public InputMethodSubtypeBuilder setSubtypeId(int v) { id = v; return this; }
        public InputMethodSubtypeBuilder setSubtypeLocale(String v) { locale = or(v); return this; }
        public InputMethodSubtypeBuilder setSubtypeMode(String v) { mode = or(v); return this; }
        public InputMethodSubtypeBuilder setSubtypeNameOverride(CharSequence v) { nameText = v == null ? "" : v; return this; }
        public InputMethodSubtypeBuilder setSubtypeNameResId(int v) { name = v; return this; }
    }
}

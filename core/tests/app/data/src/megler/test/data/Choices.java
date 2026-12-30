package megler.test.data;

import android.content.Context;
import android.content.res.AssetManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.LocaleList;
import android.util.TypedValue;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.xmlpull.v1.XmlPullParser;

/**
 * Which of a resource's values a phone gets: by its language and region, by a number, by a density; and what of a resource that is none of what it is asked for. Every answer is Android 14's: for the
 * languages those its own ResTable_config gave for this app's list of them (tools/make-locale-tables.py says of what the tables here are made).
 */
final class Choices {
    private Choices() {}

    private static Resources in(Context c, String... tags) {
        final Configuration f = new Configuration();
        final Locale[] all = new Locale[tags.length];
        for (int i = 0; i < all.length; i++) all[i] = Locale.forLanguageTag(tags[i]);
        f.setLocales(new LocaleList(all));
        return c.createConfigurationContext(f).getResources();
    }

    /** The language nearest to the phone's, for phones of forty languages and regions; "" where each is right. */
    static String languages(Context c) {
        final String[] want = ("pt-PT=pt-BR pt-AO=pt-BR pt-BR=pt-BR es-ES=es es-MX=es-US es-AR=es-US es-US=es-US es-PR=es-US en-US=default en-GB=en-GB en-AU=en-GB en-CA=default en-IN=en-GB en-PR=default "
            + "fil-PH=fil tl-PH=fil fi-FI=fi zh-HK=zh-TW zh-SG=zh-CN zh-TW=zh-TW zh-MO=zh-TW zh-Hant-CN=zh-TW zh=zh-CN sr-RS=default sr-Latn-RS=sr-Latn sr-ME=sr-Latn ar-SA=ar-EG ar-EG=ar-EG ar=ar-EG "
            + "iw-IL=iw ru-UA=ru be-BY=default de-AT=de-DE nn-NO=default nb-NO=nb fr-FR=fr-CA fr-CA=fr-CA fr-CH=fr-CA uk-UA=default").split(" ");
        final StringBuilder wrong = new StringBuilder();
        for (String w : want) {
            final String asked = w.substring(0, w.indexOf('=')), got = in(c, asked).getString(R.string.tongue);
            if (!got.equals(w.substring(w.indexOf('=') + 1))) wrong.append(w).append(", not ").append(got).append("; ");
        }
        return wrong.toString();
    }

    /** The word for a number, by the language's rules: Russian's three and one for fractions, Arabic's six, French's 0 as 1. */
    static String numbers(Context c) {
        final StringBuilder b = new StringBuilder();
        for (String l : new String[] { "en-US", "ru-RU", "ar-EG", "fr-CA", "ja-JP" }) {
            final Resources r = in(c, l);
            b.append(b.length() == 0 ? "" : "; ");
            for (int n : new int[] { 0, 1, 2, 5, 11, 21, 22, 100, 111 }) b.append(n == 0 ? "" : ", ").append(r.getQuantityText(R.plurals.minutes, n).toString().replace("%d", "" + n));
        }
        // (With the number written as the language writes it.)
        return b.append("; ").append(in(c, "ru-RU").getQuantityString(R.plurals.minutes, 5, 5)).toString();
    }

    /** Of several languages the user has, the first the app is in, and what the app is in. */
    static String several(Context c) {
        final Resources r = in(c, "uk-UA", "ru-UA", "en-US");
        final LocaleList l = r.getConfiguration().getLocales();
        final List<String> of = Arrays.asList(c.getAssets().getLocales());
        String none = "";
        for (String t : new String[] { "pt-BR", "es", "es-US", "en-GB", "fil", "zh-TW", "sr-Latn", "ar-EG", "iw", "ru", "fr-CA" }) if (!of.contains(t)) none += t + " ";
        return r.getString(R.string.tongue) + " " + l.toLanguageTags() + ", " + in(c, "uk-UA", "en-US", "ru-UA").getConfiguration().getLocales().get(0) + ", missing " + (none.isEmpty() ? "none" : none.trim());
    }

    /** A picture of another density than the screen's, as large as it is there, alone and in a layer list. */
    static String densities(Context c) {
        final Configuration f = new Configuration();
        f.densityDpi = 160;
        final Resources r = c.createConfigurationContext(f).getResources();
        final StringBuilder b = new StringBuilder().append(r.getDisplayMetrics().density).append(' ');
        final TypedValue v = new TypedValue();
        for (int d : new int[] { 0, 160, 320, 480, 640 }) {
            r.getValueForDensity(R.drawable.dot, d, v, true);
            b.append(d).append(": ").append(v.density).append(' ').append(r.getDrawableForDensity(R.drawable.dot, d, null).getIntrinsicWidth()).append(' ')
                .append(r.getDrawableForDensity(R.drawable.dots, d, null).getIntrinsicWidth()).append(", ");
        }
        // (And as before after all that.)
        return b.append(r.getDrawable(R.drawable.dot, null).getIntrinsicWidth()).toString();
    }

    /** What was made for one configuration is not given for another: an array, chosen by the screen's direction. */
    static String turned(Context c) {
        final Configuration f = new Configuration(c.getResources().getConfiguration());
        final Resources r = c.createConfigurationContext(f).getResources();
        final StringBuilder b = new StringBuilder();
        for (int o : new int[] { Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_PORTRAIT }) {
            f.orientation = o;
            r.updateConfiguration(f, null);
            b.append(r.getString(R.string.lies)).append(' ').append(r.getStringArray(R.array.lies)[0]).append(' ');
        }
        final TypedValue v = new TypedValue();
        r.getValue(R.string.lies, v, true);
        return b.append(Integer.toHexString(v.changingConfigurations)).toString();
    }

    /** What is no text, no number, no picture, no font. */
    static String others(Context c) throws Exception {
        final Resources r = in(c, "en-US");
        final StringBuilder b = new StringBuilder();
        b.append(Arrays.toString(r.getStringArray(R.array.mixed))).append(' ').append(Arrays.toString(r.getIntArray(R.array.mixed)));
        final Drawable none = r.getDrawable(R.drawable.no_picture, null);
        b.append(", ").append(none);
        String font = "no font";
        try { font = String.valueOf(r.getFont(R.font.no_font)); } catch (Resources.NotFoundException e) { /* as it should */ }
        b.append(", ").append(font);
        b.append(", ").append(r.getDrawable(R.color.states_own, null).getClass().getSimpleName());
        // The first next() of a resource's parser is the document's start: next() and nextTag() come to its root.
        final XmlPullParser p = r.getLayout(R.layout.fields);
        final int first = p.next(), second = p.nextTag();
        b.append(", ").append(first).append(' ').append(second).append(' ').append(p.getDepth());
        try (java.io.InputStream in = r.openRawResource(R.raw.trust_test_ca)) { b.append(", ").append(in instanceof AssetManager.AssetInputStream).append(' ').append(in.read(new byte[0])); }
        return b.toString();
    }

    /** The languages an app's manifest says it has (LocaleConfig, Android 13), of a manifest made here, and of this app's own, which says none. */
    static String named(Context c) throws Exception {
        final java.io.ByteArrayOutputStream whole = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(c.getPackageCodePath()); java.io.InputStream in = z.getInputStream(z.getEntry("res/xml/manifest_of_tongues.xml"))) {
            final byte[] some = new byte[4096];
            for (int n; (n = in.read(some)) > 0;) whole.write(some, 0, n);
        }
        // (The name in the file's strings, of UTF-8 or UTF-16 as the tool wrote them: a shorter one in the place of a longer.)
        final byte[] file = whole.toByteArray();
        final String was = "restrictedAccountType", name = "localeConfig";
        int named = 0;
        for (String of : new String[] { "UTF-8", "UTF-16LE" }) {
            final byte[] w = was.getBytes(of), n = name.getBytes(of);
            for (int i = 2; i + w.length < file.length; i++) {
                if (!Arrays.equals(Arrays.copyOfRange(file, i, i + w.length), w)) continue;
                Arrays.fill(file, i, i + w.length, (byte) 0);
                System.arraycopy(n, 0, file, i, n.length);
                file[i - 2] = (byte) name.length();
                if (of.equals("UTF-8")) file[i - 1] = (byte) n.length;
                named++;
            }
        }
        final java.io.File apk = new java.io.File(c.getCacheDir(), "named.apk");
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(apk))) {
            z.putNextEntry(new java.util.zip.ZipEntry("AndroidManifest.xml"));
            z.write(file);
            z.closeEntry();
        }
        final AssetManager am = AssetManager.class.getDeclaredConstructor().newInstance();
        AssetManager.class.getMethod("addAssetPath", String.class).invoke(am, apk.getPath());
        final android.content.pm.ApplicationInfo info = new android.content.pm.ApplicationInfo(c.getApplicationInfo());
        final Context of = new android.content.ContextWrapper(c) {
            @Override public AssetManager getAssets() { return am; }
            @Override public android.content.pm.ApplicationInfo getApplicationInfo() { return info; }
        };
        return named + " " + config(of) + "; " + config(c);
    }
    private static String config(Context c) throws Exception {
        final Class<?> type = Class.forName("android.app.LocaleConfig");
        final Object config = type.getConstructor(Context.class).newInstance(c);
        final LocaleList l = (LocaleList) type.getMethod("getSupportedLocales").invoke(config);
        final String[] tags = l == null ? new String[0] : l.toLanguageTags().split(",");
        Arrays.sort(tags);
        return type.getMethod("getStatus").invoke(config) + " " + Arrays.toString(tags);
    }

    /** A colour of a given lightness (ColorStateList.withLStar): its luminance, L* again. */
    static String light(Context c) throws Exception {
        final StringBuilder b = new StringBuilder();
        for (int of : new int[] { 0xff777777, 0xff1b6ef3, 0x80ff0000 }) for (float l : new float[] { 10, 50, 90, 200 }) {
            final int got = ((ColorStateList) ColorStateList.class.getMethod("withLStar", float.class).invoke(ColorStateList.valueOf(of), l)).getDefaultColor();
            final double y = android.graphics.Color.luminance(got | 0xff000000), star = y > 216.0 / 24389 ? 116 * Math.cbrt(y) - 16 : y * 24389 / 27;
            b.append(l > 100 ? got == of ? "same" : "changed" : Math.abs(star - l) < 0.6 ? "" + (int) l : "L* " + star).append(got >>> 24 == of >>> 24 ? " " : "! ");
        }
        return b.toString().trim();
    }
}

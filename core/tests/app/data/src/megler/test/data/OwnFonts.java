package megler.test.data;

import android.app.Activity;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Fonts of an app's own (tools/make-test-fonts.py: a text's width says which file it is drawn with, in hundredths of its size): the files of a family by the style asked for, a bold or a slant made
 * up only where the family has none near; a font moved along its axes; one of a collection; what a text view makes of its attributes; and one file after another in the same temporary place.
 */
final class OwnFonts {
    private OwnFonts() {}
    private static String wide(Paint p) { return Integer.toString(Math.round(p.measureText("ab") / 2)); }
    private static String wide(Typeface t) {
        final Paint p = new Paint();
        p.setTextSize(100);
        p.setTypeface(t);
        return wide(p);
    }
    private static String styled(Typeface t) { return wide(t) + "/" + t.getWeight() + (t.isBold() ? "b" : "") + (t.isItalic() ? "i" : ""); }

    static String family(Activity a) {
        final Typeface f = a.getResources().getFont(R.font.word_family), one = a.getResources().getFont(R.font.word);
        return styled(f) + " " + styled(Typeface.create(f, Typeface.BOLD)) + " " + styled(Typeface.create(f, Typeface.ITALIC)) + " " + styled(Typeface.create(f, Typeface.BOLD_ITALIC))
            + " " + styled(Typeface.create(f, 500, false)) + " " + styled(Typeface.create(f, 600, false)) + " " + styled(Typeface.create(Typeface.create(f, Typeface.BOLD), Typeface.NORMAL))
            /* A file alone: its bold is made of it. */
            + "; " + styled(one) + " " + styled(Typeface.create(one, Typeface.BOLD)) + " " + styled(a.getResources().getFont(R.font.word_bold)) + " " + styled(a.getResources().getFont(R.font.word_slanted));
    }
    static final String FAMILY = "100/400 200/700b 300/400i 200/700bi 100/500 200/600b 100/400; 100/400 105/700b 200/700b 300/400i";

    static String axes(Activity a) throws Exception {
        final Resources r = a.getResources();
        final AssetManager am = a.getAssets();
        final StringBuilder b = new StringBuilder();
        for (String s : new String[] { "'wght' 900", "'wght' 250", "'wght' 2000", "'wght' 900, 'FILL' 1", "'XXXX' 3" }) {
            final Font f = new Font.Builder(r, R.font.moves).setFontVariationSettings(s).build();
            b.append(styled(new Typeface.CustomFallbackBuilder(new FontFamily.Builder(f).build()).setStyle(f.getStyle()).build())).append(' ');
        }
        /* A family of one such file, and its bold. */
        final Typeface family = r.getFont(R.font.moves_family);
        b.append("; ").append(styled(family)).append(' ').append(styled(Typeface.create(family, Typeface.BOLD))).append("; ");
        /* A paint's own settings: from where the typeface is; those of no axis of its are refused. */
        final Paint p = new Paint();
        p.setTextSize(100);
        p.setTypeface(r.getFont(R.font.moves));
        b.append(p.setFontVariationSettings("'wght' 650")).append(wide(p)).append(p.setFontVariationSettings("'FILL' 0.5")).append(wide(p)).append(p.setFontVariationSettings("'opsz' 10")).append(wide(p))
            .append(p.getFontVariationSettings()).append("; ");
        /* A collection's. */
        for (int i = 0; i < 3; i++) {
            final Typeface t = new Typeface.Builder(am, "two.ttc").setTtcIndex(i).build();
            b.append(t == null ? "none" : styled(t)).append(' ');
        }
        b.append(Typeface.createFromAsset(am, "two.ttc") == Typeface.createFromAsset(am, "two.ttc"));
        return b.toString();
    }
    static final String AXES = "200/900b 75/250 200/1000b 230/900b 100/400 ; 100/400 160/700b; true150true165false165'FILL' 0.5; 100/400 200/700b none true";

    static String views(Activity a) {
        final ViewGroup g = (ViewGroup) LayoutInflater.from(a).inflate(R.layout.own_fonts, null);
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < g.getChildCount(); i++) {
            final TextView t = (TextView) g.getChildAt(i);
            final Typeface f = t.getPaint().getTypeface();
            b.append(f == null ? "none" : styled(f)).append(t.getPaint().isFakeBoldText() ? "!" : "").append(' ');
        }
        b.append(((TextView) g.getChildAt(7)).getFontVariationSettings());
        /* A family's name out of a string is no font of the app's, the second time as the first. */
        for (int i = 0; i < 2; i++) {
            try { a.getResources().getFont(R.string.own_font_name); b.append(" a font"); } catch (Resources.NotFoundException e) { b.append(" none"); }
            final TextView t = new TextView(a);
            t.setTextAppearance(R.style.OwnFontNamed);
            b.append(' ').append(t.getTypeface().getWeight());
        }
        return b.toString();
    }
    static final String VIEWS = "100/400 200/700b 200/700b 200/700b 200/700b 300/400i 60/700b 130/400 'FILL' 1 none 500 none 500";

    /* As AndroidX's TypefaceCompatUtil: each file written to the same temporary one, mapped and deleted. */
    static String mapped(Activity a) throws Exception {
        final StringBuilder b = new StringBuilder();
        for (int id : new int[] { R.font.word, R.font.word_bold, R.font.word_slanted }) {
            final File f = new File(a.getCacheDir(), "own-font");
            try (InputStream in = a.getResources().openRawResource(id); FileOutputStream out = new FileOutputStream(f)) {
                final byte[] some = new byte[4096];
                for (int n; (n = in.read(some)) > 0; ) out.write(some, 0, n);
            }
            final ByteBuffer m;
            try (FileInputStream in = new FileInputStream(f)) { m = in.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, in.getChannel().size()); }
            /* And by its descriptor: the whole file, and from a place in it that is no font's. */
            try (android.os.ParcelFileDescriptor d = android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY)) {
                final Font open = new Font.Builder(d).build();
                b.append(wide(new Typeface.CustomFallbackBuilder(new FontFamily.Builder(open).build()).setStyle(open.getStyle()).build())).append(new Typeface.Builder(d.getFileDescriptor()).build().getWeight());
                try { new Font.Builder(d, 8, 100).build(); b.append('?'); } catch (java.io.IOException e) { b.append(','); }
            }
            b.append(f.delete()).append(new Font.Builder(m).build().getStyle().getWeight()).append(new Font.Builder(m).build().getStyle().getSlant() == FontStyle.FONT_SLANT_ITALIC ? "i " : " ");
        }
        return b.toString();
    }
    static final String MAPPED = "100400,true400 200700,true700 300400,true400i ";
}

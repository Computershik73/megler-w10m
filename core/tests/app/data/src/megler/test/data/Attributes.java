package megler.test.data;

import android.content.Context;
import android.content.res.XmlResourceParser;
import android.util.AttributeSet;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.ZipFile;
import org.xmlpull.v1.XmlPullParser;

/**
 * An attribute asked for by a number that the tag has none of. Android answers with the default, or throws where there is a name or a text to give (ResXMLParser::getAttributeDataType,
 * XmlBlock.Parser). AMap's MapView, which many Chinese apps have in a layout, asks for its visibility by android:visibility's resource id in place of a number: the app ended there (site
 * report 389). And a layout of whose strings one points nowhere, as those have that are made against being read: what does not need it is read all the same.
 */
final class Attributes {
    private Attributes() {}
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    private interface Asked { Object of(); }
    private static String thrown(Asked a) {
        try { return "gave " + a.of(); } catch (IndexOutOfBoundsException e) { return "threw " + e.getMessage(); }
    }

    static String byNumber(Context c) throws Exception {
        final XmlResourceParser p = c.getResources().getLayout(R.layout.old_row);
        while (p.next() != XmlPullParser.START_TAG) { }
        final AttributeSet a = p;
        final int n = a.getAttributeCount();
        String out = a.getAttributeIntValue(android.R.attr.visibility, 7) + " " + a.getAttributeUnsignedIntValue(n, 8) + " " + a.getAttributeResourceValue(android.R.attr.id, 5) + " "
                + a.getAttributeBooleanValue(n, true) + " " + a.getAttributeNameResource(n) + a.getAttributeNameResource(-1) + " " + a.getAttributeListValue(n, new String[] { "x" }, 6)
                + "; " + thrown(() -> a.getAttributeValue(n)).equals("threw " + n) + " " + thrown(() -> a.getAttributeName(-1)) + " " + thrown(() -> p.getAttributeNamespace(android.R.attr.id))
                + "; " + a.getAttributeIntValue(ANDROID, "layout_width", 0) + " " + p.getAttributeNamespace(0).equals(ANDROID);
        while (p.next() != XmlPullParser.END_DOCUMENT) if (p.getEventType() == XmlPullParser.END_TAG) { out += "; at its end " + a.getAttributeCount() + " " + a.getAttributeIntValue(0, 3); break; }
        return out + "; " + pointedNowhere(c);
    }

    /* The same file with the name of one attribute pointing past the end of the strings. */
    private static String pointedNowhere(Context c) throws Exception {
        final ByteArrayOutputStream whole = new ByteArrayOutputStream();
        try (ZipFile z = new ZipFile(c.getPackageCodePath()); InputStream in = z.getInputStream(z.getEntry("res/layout/old_row.xml"))) {
            final byte[] some = new byte[4096];
            for (int n; (n = in.read(some)) > 0;) whole.write(some, 0, n);
        }
        final byte[] file = whole.toByteArray();
        final ByteBuffer b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        final int pool = b.getShort(2), count = b.getInt(pool + 8), strings = pool + b.getInt(pool + 20), entries = pool + b.getShort(pool + 2);
        final boolean utf8 = (b.getInt(pool + 16) & 0x100) != 0;
        int broken = 0;
        for (int i = 0; i < count; i++) {
            final int at = strings + b.getInt(entries + 4 * i), n = utf8 ? file[at] : b.getShort(at);
            final String s = utf8 ? new String(file, at + 2, n, "UTF-8") : new String(file, at + 2, 2 * n, "UTF-16LE");
            if (s.equals("layout_height")) { b.putInt(entries + 4 * i, 0x14141414); broken++; }
        }
        final Class<?> block = Class.forName("android.content.res.XmlBlock");
        final XmlResourceParser p = (XmlResourceParser) block.getMethod("newParser").invoke(block.getConstructor(byte[].class).newInstance((Object) file));
        while (p.next() != XmlPullParser.START_TAG) { }
        return "broken " + broken + ": " + p.getName() + " " + p.getAttributeIntValue(ANDROID, "layout_width", 0) + " " + p.getAttributeValue(ANDROID, "no_such");
    }
}

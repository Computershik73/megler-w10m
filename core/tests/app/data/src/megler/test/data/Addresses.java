package megler.test.data;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.Arrays;

/** Addresses of resources, android.resource://package/type/name and android.resource://package/number, as Android's ContentResolver opens them. */
final class Addresses {
    static String all(Context context) {
        StringBuilder bad = new StringBuilder();
        try {
            ContentResolver cr = context.getContentResolver();
            byte[] nine = bytes(context.getResources().openRawResource(R.drawable.nine));
            String own = "android.resource://" + context.getPackageName(), name = own + "/drawable/nine";
            Animations.is(bad, "by name", nine.length + " bytes", open(cr, name, "stream"));
            Animations.is(bad, "by number", nine.length + " bytes", open(cr, own + "/" + R.drawable.nine, "stream"));
            Animations.is(bad, "its descriptor", nine.length + " bytes, the same", open(cr, name, "r"));
            Animations.is(bad, "its descriptor by number", nine.length + " bytes, the same", open(cr, own + "/" + R.drawable.nine, "r"));
            // (a file compressed in the APK can be read and has no descriptor)
            Animations.is(bad, "a compressed one", "1262 bytes, Resource does not exist: it", open(cr, own + "/raw/trust_test_cas", "stream") + ", " + open(cr, own + "/raw/trust_test_cas", "r"));
            Animations.is(bad, "to write", "Can't write resources: it", open(cr, name, "w"));
            Animations.is(bad, "as a file", "Not a whole file", open(cr, name, "file"));
            Animations.is(bad, "no such name", "No resource found for: it", open(cr, own + "/drawable/no_such", "stream"));
            Animations.is(bad, "no such number", "Resource does not exist: it", open(cr, own + "/2130000000", "stream"));
            Animations.is(bad, "no such number's descriptor", "Resource does not exist: it", open(cr, own + "/2130000000", "r"));
            Animations.is(bad, "no number", "Single path segment is not a resource ID: it", open(cr, own + "/nine", "r"));
            Animations.is(bad, "too long", "More than two path segments: it", open(cr, name + "/more", "stream"));
            Animations.is(bad, "no such package", "No package found for authority: it", open(cr, "android.resource://no.such.package/drawable/nine", "stream"));
            Animations.is(bad, "no package", "No authority: it", open(cr, "android.resource:///drawable/nine", "stream"));
        } catch (Exception e) {
            bad.append(e).append("; ");
        }
        return bad.toString();
    }

    static byte[] bytes(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] some = new byte[4096];
        for (int n; (n = in.read(some)) > 0; ) out.write(some, 0, n);
        in.close();
        return out.toByteArray();
    }

    /* What an address opens, or how it is refused. */
    private static String open(ContentResolver cr, String address, String how) {
        try {
            if (how.equals("stream")) return bytes(cr.openInputStream(Uri.parse(address))).length + " bytes";
            if (how.equals("file")) return cr.openFileDescriptor(Uri.parse(address), "r") + "";
            try (AssetFileDescriptor a = cr.openAssetFileDescriptor(Uri.parse(address), how)) {
                return a.getLength() + " bytes" + (Arrays.equals(bytes(a.createInputStream()), bytes(cr.openInputStream(Uri.parse(address)))) ? ", the same" : ", others");
            }
        } catch (FileNotFoundException e) {
            return e.getMessage().replace(address, "it");
        } catch (Exception e) {
            return e.toString();
        }
    }
}

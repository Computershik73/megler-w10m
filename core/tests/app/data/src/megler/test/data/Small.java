package megler.test.data;

import android.app.Activity;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.os.MessageQueue;
import android.os.ParcelFileDescriptor;
import android.util.Half;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Size;
import android.util.SizeF;
import android.util.StateSet;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The platform's small classes, whose methods were signatures alone or not quite Android's. */
final class Small {
    private Small() {}

    private static String thrown(java.util.concurrent.Callable<?> what) {
        try { return "nothing, but " + what.call(); } catch (Throwable t) { return t.getClass().getSimpleName() + ": " + t.getMessage(); }
    }

    static String classes() throws Exception {
        final StringBuilder said = new StringBuilder();
        // Half: 1.5 is 0x3e00, and there and back.
        said.append(Integer.toHexString(Half.toHalf(1.5f) & 0xffff)).append(' ').append(Half.toFloat((short) 0xc100)).append(' ').append(Half.toString(Half.toHalf(0.1f))).append(' ').append(Half.greater(Half.toHalf(2), Half.toHalf(1)));
        android.util.MutableInt m = new android.util.MutableInt(5);
        m.value++;
        said.append("; ").append(m.value).append(' ').append(new android.util.MutableBoolean(true).value);
        said.append("; ").append(Size.parseSize("640*480")).append(' ').append(SizeF.parseSizeF("1.5x2")).append(' ').append(thrown(() -> Size.parseSize("640")).replaceAll(":.*", ""));
        final StringBuilder printed = new StringBuilder();
        new android.util.StringBuilderPrinter(printed).println("printed");
        said.append("; ").append(printed.toString().trim());
        // (Hidden, and asked for by reflection: how long something took, as dumpsys says it.)
        printed.setLength(0);
        Class.forName("android.util.TimeUtils").getMethod("formatDuration", long.class, StringBuilder.class).invoke(null, 93784005L, printed);
        said.append("; ").append(printed);
        said.append("; ").append(android.util.TimeUtils.getTimeZone(3600000, false, 1546300800000L, "fr").getID());
        said.append("; ").append(StateSet.dump(new int[] { android.R.attr.state_pressed, android.R.attr.state_enabled }).trim());
        // A value skipped where there is none: it went round for ever.
        final JsonReader r = new JsonReader(new StringReader("[]"));
        r.beginArray();
        said.append("; ").append(thrown(() -> { r.skipValue(); return "skipped"; }).replaceAll(":.*", ""));
        final JsonReader n = new JsonReader(new StringReader("\ufeff{\"a\": 01, \"b\": TRUE, \"c\": [1, {\"d\": 2}], \"e\": 12345678901234567890}"));
        n.setLenient(true);
        n.beginObject();
        said.append(' ').append(n.nextName()).append(n.nextString()).append(' ').append(n.nextName()).append(n.nextBoolean()).append(' ').append(n.nextName());
        n.skipValue();
        said.append(' ').append(n.nextName()).append(n.peek() == JsonToken.NUMBER ? n.nextString() : "?");
        final android.util.DisplayMetrics d = new android.util.DisplayMetrics();
        d.setToDefaults();
        said.append("; ").append(d.widthPixels).append(' ').append(d.density > 0);
        // What is in the map in the parcel is what was in it then.
        final android.os.Parcel p = android.os.Parcel.obtain();
        final android.content.ContentValues v = new android.content.ContentValues();
        v.put("k", 1);
        v.writeToParcel(p, 0);
        v.put("k", 2);
        p.setDataPosition(0);
        said.append("; ").append(android.content.ContentValues.CREATOR.createFromParcel(p).get("k"));
        p.recycle();
        return said.toString();
    }

    /** Members Android has public, called as an app calls them. */
    static String access(Activity a) {
        final StringBuilder said = new StringBuilder();
        final android.widget.TextView t = new android.widget.TextView(a);
        t.setText("kept");
        t.setFreezesText(true);
        final android.os.Parcelable s = t.onSaveInstanceState();
        final android.widget.TextView u = new android.widget.TextView(a);
        u.onRestoreInstanceState(s);
        said.append(u.getText());
        final android.widget.ImageView i = new android.widget.ImageView(a);
        said.append(' ').append(i.onCreateDrawableState(0) != null);
        final android.widget.LinearLayout group = new android.widget.LinearLayout(a);
        group.addView(t);
        group.dispatchSetSelected(true);
        group.dispatchSetActivated(true);
        said.append(' ').append(t.isSelected()).append(' ').append(t.isActivated());
        // A layout of the app's own that asks LinearLayout for its parameters, by the type Android gives them.
        final int[] weight = new int[1];
        new android.widget.LinearLayout(a) {
            { final LayoutParams lp = super.generateLayoutParams(new LayoutParams(3, 4, 5)); weight[0] = lp.width * 100 + lp.height * 10 + (int) lp.weight; }
        };
        said.append(' ').append(weight[0]);
        final android.widget.Switch w = new android.widget.Switch(a);
        w.onMeasure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED);
        said.append(' ').append(w.getMeasuredWidth() > 0);
        return said.toString();
    }
}

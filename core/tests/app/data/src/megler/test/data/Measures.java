package megler.test.data;

import android.content.Context;
import android.graphics.Paint;
import android.text.TextPaint;

/** What a paint is when it is new. */
final class Measures {

    static String all(Context c) throws Exception {
        StringBuilder bad = new StringBuilder();
        fresh(bad);
        return bad.toString();
    }

    private static void is(StringBuilder bad, String what, Object want, Object got) {
        if (want == null ? got != null : !want.equals(got)) bad.append(what).append(": ").append(got).append(", not ").append(want).append("; ");
    }

    /* Edges are smooth and pictures too in a new paint, as since Android 12 and 10; asked for without flags the edges are not. */
    private static void fresh(StringBuilder bad) {
        Paint p = new Paint();
        is(bad, "a new paint smooths", "true true", p.isAntiAlias() + " " + p.isFilterBitmap());
        is(bad, "a paint made with no flags", "false true", new Paint(0).isAntiAlias() + " " + new Paint(0).isFilterBitmap());
        is(bad, "a new text paint", "true true", new TextPaint().isAntiAlias() + " " + new TextPaint().isFilterBitmap());
        p.setFlags(0);
        is(bad, "its flags taken away", "false false", p.isAntiAlias() + " " + p.isFilterBitmap());
        is(bad, "a copy of it", "false false", new Paint(p).isAntiAlias() + " " + new Paint(p).isFilterBitmap());
        p.reset();
        is(bad, "reset", "true true", p.isAntiAlias() + " " + p.isFilterBitmap());
    }
}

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

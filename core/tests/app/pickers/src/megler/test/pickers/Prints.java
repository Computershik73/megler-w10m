package megler.test.pickers;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintJob;
import android.print.PrintManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** A letter printed (android.print): the adapter asked as Android's spooler asks one, its file shown, saved where the user says; and one put away. */
final class Prints extends PrintDocumentAdapter {
    static final String WANTED = "start; layout ISO_A5 600 colour 2; write all; finish | Print to PDF|picture|Letter_ 1.pdf|Pages: 2|Open|Cancel|Save| started, then completed: %PDF-1.4 pages=2 | "
        + "start; layout ISO_A5 600 colour 2; write all; finish | canceled; 2 jobs, the last first | start; layout ISO_A5 600 colour 2; finish | failed: no paper";

    private final StringBuilder mSaid = new StringBuilder();
    private final boolean mFails;
    private Prints(boolean fails) { mFails = fails; }
    @Override public void onStart() { mSaid.append("start"); }
    @Override public void onLayout(PrintAttributes was, PrintAttributes is, CancellationSignal stop, LayoutResultCallback then, Bundle extras) {
        mSaid.append("; layout ").append(is.getMediaSize().getId()).append(' ').append(is.getResolution().getHorizontalDpi()).append(is.getColorMode() == PrintAttributes.COLOR_MODE_COLOR ? " colour 2" : " 2");
        if (mFails) { then.onLayoutFailed("no paper"); return; }
        final PrintDocumentInfo info = new PrintDocumentInfo.Builder("Letter: 1").setPageCount(2).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build();
        // (Laid out elsewhere than on the main thread, as an app does with much to print.)
        new Thread(() -> then.onLayoutFinished(info, true)).start();
    }
    @Override public void onWrite(PageRange[] pages, ParcelFileDescriptor to, CancellationSignal stop, WriteResultCallback then) {
        mSaid.append(pages.length == 1 && PageRange.ALL_PAGES.equals(pages[0]) ? "; write all" : "; write some");
        if (Looper.myLooper() != Looper.getMainLooper()) mSaid.append(" off the main thread");
        try (FileOutputStream o = new FileOutputStream(to.getFileDescriptor())) {
            o.write("%PDF-1.4 pages=2\n".getBytes("UTF-8"));
        } catch (IOException e) {
            then.onWriteFailed(e.toString());
            return;
        }
        then.onWriteFinished(new PageRange[] { PageRange.ALL_PAGES });
    }
    @Override public void onFinish() { mSaid.append("; finish"); }

    /** All of it, one after another; `then` hears what came of it. */
    static void run(Activity a, java.util.function.Consumer<String> then) {
        final PrintManager m = (PrintManager) a.getSystemService(Context.PRINT_SERVICE);
        final PrintAttributes small = new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A5).setResolution(new PrintAttributes.Resolution("fine", "fine", 600, 600)).build();
        final Handler h = new Handler(Looper.getMainLooper());
        final StringBuilder b = new StringBuilder();
        final File saved = new File(android.os.Environment.getExternalStorageDirectory(), "Documents/Letter_ 1.pdf");
        final Prints first = new Prints(false), second = new Prints(false), third = new Prints(true);
        final PrintJob job = m.print("Letter", first, small);
        h.postDelayed(() -> guarded(b, then, () -> {
            final AlertDialog d = shown();
            final StringBuilder seen = new StringBuilder();
            words(d.getWindow().getDecorView(), seen);
            final String state = job.isStarted() ? "started" : "state " + job.getInfo().getState();
            d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            h.postDelayed(() -> guarded(b, then, () -> {
                b.append(first.mSaid).append(" | ").append(seen).append(' ').append(state).append(", then ").append(job.isCompleted() ? "completed" : "state " + job.getInfo().getState()).append(": ");
                try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(saved)))) { b.append(r.readLine()); }
                final PrintJob away = m.print("Letter", second, small);
                h.postDelayed(() -> guarded(b, then, () -> {
                    shown().cancel();
                    h.postDelayed(() -> guarded(b, then, () -> {
                        b.append(" | ").append(second.mSaid).append(" | ").append(away.isCancelled() ? "canceled; " : "state " + away.getInfo().getState() + "; ").append(m.getPrintJobs().size()).append(" jobs, ")
                            .append(m.getPrintJobs().get(0).equals(away) ? "the last first" : "in another order");
                        final PrintJob none = m.print("Letter", third, small);
                        h.postDelayed(() -> guarded(b, then, () -> {
                            b.append(" | ").append(third.mSaid).append(" | ").append(none.isFailed() ? "failed: no paper" : "state " + none.getInfo().getState());
                            then.accept(b.toString());
                        }), 300);
                    }), 300);
                }), 700);
            }), 1200);
        }), 700);
    }
    private interface Step { void run() throws Exception; }
    private static void guarded(StringBuilder b, java.util.function.Consumer<String> then, Step s) {
        try { s.run(); } catch (Exception e) { then.accept(b.append(" -- ").append(e).toString()); }
    }
    private static AlertDialog shown() throws Exception {
        final java.lang.reflect.Field f = Class.forName("megler.Printing").getDeclaredField("sShown");
        f.setAccessible(true);
        return (AlertDialog) f.get(null);
    }
    private static void words(View v, StringBuilder b) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView && ((TextView) v).length() > 0) b.append(((TextView) v).getText().toString().replace('\n', '|')).append('|');
        if (v instanceof ImageView && ((ImageView) v).getDrawable() != null) b.append("picture|");
        if (v instanceof ViewGroup) for (int k = 0; k < ((ViewGroup) v).getChildCount(); k++) words(((ViewGroup) v).getChildAt(k), b);
    }
}

package megler;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintJobId;
import android.print.PrintJobInfo;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;

/**
 * What an app prints (android.print.PrintManager: a browser's page, a letter, a picture) made a PDF file and given to the user, as Android's "Save as PDF" has it: the app's adapter is asked for its
 * pages in the order Android's spooler does (onStart, onLayout, onWrite, onFinish), and the first page is shown with what may be done with the file -- saved where the user says, by Windows' own
 * window, or opened with an app that shows and prints PDF files. PrintManager.print answered null, and an app went on as if it had printed, or ended.
 */
public final class Printing {
    private Printing() {}

    private static final ArrayList<Job> sJobs = new ArrayList<>();
    /** The one shown now, if any (the tests' "printing"). */
    static AlertDialog sShown;

    private static final class Job {
        final PrintJobInfo info = new PrintJobInfo();
        final Activity over;
        final PrintDocumentAdapter adapter;
        final CancellationSignal stop = new CancellationSignal();
        final File file;
        boolean over_;                          /* told to the adapter */
        Job(Activity a, PrintDocumentAdapter d, String name) throws IOException {
            over = a;
            adapter = d;
            final File dir = new File(a.getCacheDir(), "megler-print");
            dir.mkdirs();
            file = File.createTempFile("print", ".pdf", dir);
            info.setId(new PrintJobId());
            info.setLabel(name);
            info.setState(PrintJobInfo.STATE_CREATED);
            info.setCreationTime(System.currentTimeMillis());
            info.setCopies(1);
        }
        void finish(int state) {
            if (info.getState() == PrintJobInfo.STATE_COMPLETED || info.getState() == PrintJobInfo.STATE_CANCELED) return;
            info.setState(state);
            if (!over_) { over_ = true; adapter.onFinish(); }
            android.util.Log.i("Megler", "printing: over, " + PrintJobInfo.stateToString(state));
        }
    }

    public static ArrayList<PrintJobInfo> jobs() {
        final ArrayList<PrintJobInfo> all = new ArrayList<>();
        synchronized (sJobs) { for (int i = sJobs.size() - 1; i >= 0; i--) all.add(new PrintJobInfo(sJobs.get(i).info)); }
        return all;
    }
    private static Job of(PrintJobId id) {
        synchronized (sJobs) { for (Job j : sJobs) if (j.info.getId().equals(id)) return j; }
        return null;
    }
    public static PrintJobInfo job(PrintJobId id) { final Job j = of(id); return j == null ? null : new PrintJobInfo(j.info); }
    public static void cancel(PrintJobId id) {
        final Job j = of(id);
        if (j == null) return;
        j.stop.cancel();
        new Handler(Looper.getMainLooper()).post(() -> j.finish(PrintJobInfo.STATE_CANCELED));
    }

    public static PrintJobInfo print(Activity a, String name, PrintDocumentAdapter adapter, PrintAttributes asked) {
        final Job j;
        try {
            j = new Job(a, adapter, name);
        } catch (IOException e) {
            throw new RuntimeException("no room for what is to be printed", e);
        }
        j.info.setAttributes(attributes(asked));
        synchronized (sJobs) { sJobs.add(j); }
        new Handler(Looper.getMainLooper()).post(() -> begin(j));
        return new PrintJobInfo(j.info);
    }

    /* What the app asked for, and the rest as Android's spooler has it to begin with: the country's paper, 300 dots an inch, in colour. */
    private static PrintAttributes attributes(PrintAttributes asked) {
        final String country = java.util.Locale.getDefault().getCountry();
        final boolean letter = "US".equals(country) || "CA".equals(country) || "MX".equals(country);
        final PrintAttributes.Builder b = new PrintAttributes.Builder()
            .setMediaSize(asked != null && asked.getMediaSize() != null && !asked.getMediaSize().getId().startsWith("UNKNOWN") ? asked.getMediaSize()
                : letter ? PrintAttributes.MediaSize.NA_LETTER : PrintAttributes.MediaSize.ISO_A4)
            .setResolution(asked != null && asked.getResolution() != null ? asked.getResolution() : new PrintAttributes.Resolution("PDF resolution", "PDF resolution", 300, 300))
            .setMinMargins(asked != null && asked.getMinMargins() != null ? asked.getMinMargins() : PrintAttributes.Margins.NO_MARGINS)
            .setColorMode(asked != null && asked.getColorMode() != 0 ? asked.getColorMode() : PrintAttributes.COLOR_MODE_COLOR);
        if (asked != null && asked.getDuplexMode() != 0) b.setDuplexMode(asked.getDuplexMode());
        return b.build();
    }

    private static void begin(Job j) {
        android.util.Log.i("Megler", "printing: \"" + j.info.getLabel() + "\", " + j.info.getAttributes().getMediaSize().getId());
        j.info.setState(PrintJobInfo.STATE_STARTED);
        j.adapter.onStart();
        final Bundle extras = new Bundle();
        extras.putBoolean(PrintDocumentAdapter.EXTRA_PRINT_PREVIEW, false);
        j.adapter.onLayout(new PrintAttributes.Builder().build(), j.info.getAttributes(), j.stop, new PrintDocumentAdapter.LayoutResultCallback() {
            private boolean mHeard;
            @Override public void onLayoutFinished(PrintDocumentInfo info, boolean changed) { if (once()) main(() -> write(j, info)); }
            @Override public void onLayoutFailed(CharSequence error) { if (once()) main(() -> failed(j, error)); }
            @Override public void onLayoutCancelled() { if (once()) main(() -> j.finish(PrintJobInfo.STATE_CANCELED)); }
            private synchronized boolean once() { final boolean first = !mHeard; mHeard = true; return first; }
        }, extras);
    }
    private static void main(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else new Handler(Looper.getMainLooper()).post(r);
    }

    private static void write(Job j, PrintDocumentInfo info) {
        if (info == null) { failed(j, null); return; }
        j.info.setDocumentInfo(info);
        final ParcelFileDescriptor to;
        try {
            to = ParcelFileDescriptor.open(j.file, ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_TRUNCATE);
        } catch (IOException e) {
            failed(j, e.toString());
            return;
        }
        j.adapter.onWrite(new PageRange[] { PageRange.ALL_PAGES }, to, j.stop, new PrintDocumentAdapter.WriteResultCallback() {
            private boolean mHeard;
            @Override public void onWriteFinished(PageRange[] pages) { if (once()) main(() -> written(j)); }
            @Override public void onWriteFailed(CharSequence error) { if (once()) main(() -> failed(j, error)); }
            @Override public void onWriteCancelled() { if (once()) main(() -> j.finish(PrintJobInfo.STATE_CANCELED)); }
            private synchronized boolean once() {
                final boolean first = !mHeard;
                mHeard = true;
                if (first) try { to.close(); } catch (IOException e) { /* the app has closed it */ }
                return first;
            }
        });
    }

    private static void failed(Job j, CharSequence error) {
        android.util.Log.w("Megler", "printing: the app could not make its pages" + (error != null ? ": " + error : ""));
        android.widget.Toast.makeText(j.over, error != null && error.length() > 0 ? error : Words.of("Couldn't print."), android.widget.Toast.LENGTH_LONG).show();
        j.finish(PrintJobInfo.STATE_FAILED);
        j.file.delete();
    }

    /* The first page, and what may be done with the file. */
    private static void written(Job j) {
        if (j.info.getState() == PrintJobInfo.STATE_CANCELED) return;
        final Activity over = !j.over.isFinishing() ? j.over : AppRunner.top();
        if (over == null) { j.finish(PrintJobInfo.STATE_CANCELED); return; }
        final boolean night = (over.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        final AlertDialog.Builder b = new AlertDialog.Builder(over, night ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
        final Context c = b.getContext();
        final float dp = c.getResources().getDisplayMetrics().density;
        final LinearLayout all = new LinearLayout(c);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setGravity(Gravity.CENTER_HORIZONTAL);
        all.setPadding((int) (24 * dp), (int) (12 * dp), (int) (24 * dp), 0);
        int pages = 0;
        try (PdfRenderer r = new PdfRenderer(ParcelFileDescriptor.open(j.file, ParcelFileDescriptor.MODE_READ_ONLY))) {
            pages = r.getPageCount();
            try (PdfRenderer.Page p = r.openPage(0)) {
                final float k = Math.min(280 * dp / p.getWidth(), 280 * dp / p.getHeight());
                final Bitmap seen = Bitmap.createBitmap(Math.max(1, (int) (p.getWidth() * k)), Math.max(1, (int) (p.getHeight() * k)), Bitmap.Config.ARGB_8888);
                seen.eraseColor(Color.WHITE);
                p.render(seen, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                final ImageView v = new ImageView(c);
                v.setImageBitmap(seen);
                v.setBackgroundColor(0xFFBDBDBD);
                v.setPadding((int) Math.ceil(dp), (int) Math.ceil(dp), (int) Math.ceil(dp), (int) Math.ceil(dp));
                all.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        } catch (IOException | RuntimeException e) {
            android.util.Log.i("Megler", "printing: the file has no picture here: " + e);           /* (a shell that shows none: it is saved all the same) */
        }
        final long size = j.file.length();
        final String name = Pickers.proposed(new Intent().setType("application/pdf").putExtra(Intent.EXTRA_TITLE, title(j)));
        final TextView what = new TextView(c);
        what.setText(name + (pages > 0 ? "\n" + Words.of("Pages: %d", pages) : ""));
        what.setGravity(Gravity.CENTER);
        what.setPadding(0, (int) (12 * dp), 0, 0);
        all.addView(what);
        final boolean[] taken = { false };
        final AlertDialog dialog = b.setTitle(Words.of("Print to PDF")).setView(all)
            .setPositiveButton(Words.of("Save"), (d, w) -> { taken[0] = true; save(j, over, name); })
            .setNeutralButton(Words.of("Open"), (d, w) -> { taken[0] = true; open(j, over, name); })
            .setNegativeButton(android.R.string.cancel, null).create();
        dialog.setOnDismissListener(d -> {
            if (sShown == dialog) sShown = null;
            if (!taken[0]) { j.finish(PrintJobInfo.STATE_CANCELED); j.file.delete(); }
        });
        sShown = dialog;
        android.util.Log.i("Megler", "printing: " + pages + " pages, " + (size >> 10) + " KB");
        dialog.show();
    }
    /* The document's own name, or the job's. */
    private static String title(Job j) {
        final PrintDocumentInfo i = j.info.getDocumentInfo();
        final String s = i != null && i.getName() != null && !i.getName().isEmpty() ? i.getName() : j.info.getLabel();
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    private static void save(Job j, Activity over, String name) {
        Pickers.save(over, name, "application/pdf", to -> {
            if (to == null) { j.finish(PrintJobInfo.STATE_CANCELED); j.file.delete(); return; }
            new Thread(() -> {
                String wrong = null;
                try (InputStream in = new FileInputStream(j.file); OutputStream out = over.getContentResolver().openOutputStream(to)) {
                    final byte[] b = new byte[65536];
                    for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                } catch (IOException | RuntimeException e) {
                    wrong = e.toString();
                }
                final String error = wrong;
                main(() -> {
                    if (error != null) failed(j, error);
                    else {
                        android.widget.Toast.makeText(over, Words.of("Saved."), android.widget.Toast.LENGTH_SHORT).show();
                        j.finish(PrintJobInfo.STATE_COMPLETED);
                        j.file.delete();
                    }
                });
            }, "megler-print-save").start();
        });
    }

    /* With the user's own app for PDF files, which has a printer's page of its own as a rule: the file under its name, in a folder that is emptied of old ones. */
    private static void open(Job j, Activity over, String name) {
        final File dir = new File(j.file.getParentFile(), "open");
        dir.mkdirs();
        final File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (System.currentTimeMillis() - f.lastModified() > 86400000L) f.delete();
        final File named = new File(dir, name);
        named.delete();
        if (!j.file.renameTo(named)) { failed(j, null); return; }
        try {
            AppRunner.startActivity(over, new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(named), "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), -1, null);
            j.finish(PrintJobInfo.STATE_COMPLETED);
        } catch (RuntimeException e) {
            failed(j, null);
        }
    }
}

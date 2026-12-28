package android.print;

import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;
import java.util.ArrayList;
import java.util.List;

/**
 * Printing, as an app asks for it. Megler's own: there is no print spooler, no print service and no printer here; what an app prints is made a PDF file by its own adapter, as Android's
 * spooler has it do, and shown for the user to save or to open elsewhere (megler.Printing).
 */
public final class PrintManager {
    /** @hide */ public static final String ACTION_PRINT_DIALOG = "android.print.PRINT_DIALOG";
    /** @hide */ public static final String EXTRA_PRINT_DIALOG_INTENT = "android.print.intent.extra.EXTRA_PRINT_DIALOG_INTENT";
    /** @hide */ public static final String EXTRA_PRINT_JOB = "android.print.intent.extra.EXTRA_PRINT_JOB";
    /** @hide */ public static final String EXTRA_PRINT_DOCUMENT_ADAPTER = "android.print.intent.extra.EXTRA_PRINT_DOCUMENT_ADAPTER";
    /** @hide */ public static final String PRINT_SPOOLER_PACKAGE_NAME = "com.android.printspooler";
    /** @hide */ public static final int APP_ID_ANY = -2;
    /** @hide */ public static final int DISABLED_SERVICES = 1 << 1, ENABLED_SERVICES = 1 << 0, ALL_SERVICES = ENABLED_SERVICES | DISABLED_SERVICES;

    /** @hide */
    public interface PrintJobStateChangeListener { void onPrintJobStateChanged(PrintJobId printJobId); }

    private final Context mContext;

    /** @hide */
    public PrintManager(Context context) { mContext = context; }
    PrintManager() { this(null); }

    /**
     * Creates a print job for printing a document with default print attributes: the app's own adapter makes it, page by page, and its methods are called on the main thread.
     *
     * @throws IllegalStateException where the manager is not an activity's, or that is finishing
     */
    public PrintJob print(String printJobName, PrintDocumentAdapter documentAdapter, PrintAttributes attributes) {
        Context c = mContext;
        while (!(c instanceof Activity) && c instanceof android.content.ContextWrapper) c = ((android.content.ContextWrapper) c).getBaseContext();
        if (!(c instanceof Activity)) throw new IllegalStateException("Can print only from an activity");
        if (TextUtils.isEmpty(printJobName)) throw new IllegalArgumentException("printJobName cannot be empty");
        if (documentAdapter == null) throw new IllegalArgumentException("documentAdapter cannot be null");
        if (((Activity) c).isFinishing()) throw new IllegalStateException("Cannot start printing for finishing activity");
        return new PrintJob(megler.Printing.print((Activity) c, printJobName, documentAdapter, attributes), this);
    }
    /** This app's print jobs, the last first. */
    public List<PrintJob> getPrintJobs() {
        final ArrayList<PrintJob> all = new ArrayList<>();
        for (PrintJobInfo i : megler.Printing.jobs()) all.add(new PrintJob(i, this));
        return all;
    }

    PrintJobInfo getPrintJobInfo(PrintJobId id) { return megler.Printing.job(id); }
    void cancelPrintJob(PrintJobId id) { megler.Printing.cancel(id); }
    void restartPrintJob(PrintJobId id) {}

    /** @hide */
    public PrintManager getGlobalPrintManagerForUser(int userId) { return this; }
    /** @hide */
    public PrintJob getPrintJob(PrintJobId id) { final PrintJobInfo i = getPrintJobInfo(id); return i == null ? null : new PrintJob(i, this); }
    /** @hide */
    public android.graphics.drawable.Icon getCustomPrinterIcon(PrinterId printerId) { return null; }
    /** @hide */
    public void addPrintJobStateChangeListener(PrintJobStateChangeListener listener) {}
    /** @hide */
    public void removePrintJobStateChangeListener(PrintJobStateChangeListener listener) {}
}

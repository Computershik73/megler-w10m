// Megler: a class of this framework's own, new. What an app shares (Intent.ACTION_SEND, ACTION_SEND_MULTIPLE, as a rule from Intent.createChooser):
// a text, a link, pictures, any files. Android's sheet lists the apps that take it; here "Share with" lists this app's own screens that do, the
// phone's other Android apps (megler.PhoneApps) and Windows' apps, which are one line: Windows' share sheet is the one that knows them. Where
// nothing but Windows takes it, that sheet comes up at once.
//
// The files are content: URIs of the app's own provider, as a rule, which no other process reads. So what goes to Windows is a copy, under the
// file's own name, in the app's data (megler-picked, whose folders go after a week); and what goes to another Android app is a copy in the shared
// storage, as a document of Android's external storage, which that app's process serves itself (megler.ExternalStorage) -- but for a URI that is
// the media provider's or that storage's already. The app's own screens are given what it shared, as it is.
//
// Only a text was shared before (EXTRA_TEXT, where it was a String), and only with Windows: a picture shared did nothing at all.
package megler;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.util.Log;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

public final class Share {
    private Share() {}
    private static final String TAG = "MeglerShare", SHEET = "com.android.internal.app.ChooserActivity";
    /** Where copies for the phone's other Android apps are: the shared storage, which every app's process has. */
    private static final String FOR_APPS = "Android/media/megler.shared";
    private static final long KEPT_MS = 7L * 24 * 3600 * 1000;

    private static boolean shares(Intent i) {
        final String a = i == null ? null : i.getAction();
        return Intent.ACTION_SEND.equals(a) || Intent.ACTION_SEND_MULTIPLE.equals(a);
    }
    /** Whether the intent is the sheet's: a share for whoever takes it, or for the sheet itself, as resolveInfo names it; not one for a certain app. */
    private static boolean forSheet(Intent i) {
        if (!shares(i)) return false;
        if (i.getComponent() != null) return "android".equals(i.getComponent().getPackageName());
        /* (An app that is not here: as an app that found none of them says "share" on Android, the sheet.) */
        final String pkg = i.getPackage();
        return pkg == null || !pkg.equals(Native.packageName()) && PhoneApps.find(pkg) == null;
    }

    /** What the package manager says of the sheet, for a share and for a chooser of one: that it is there. Null for any other intent. */
    public static ResolveInfo resolveInfo(Intent i) {
        if (i == null) return null;
        final Parcelable inner = Intent.ACTION_CHOOSER.equals(i.getAction()) ? i.getParcelableExtra(Intent.EXTRA_INTENT) : null;
        if (!shares(i) && !(inner instanceof Intent)) return null;
        if (i.getComponent() != null && !"android".equals(i.getComponent().getPackageName()) || i.getPackage() != null && !"android".equals(i.getPackage())) return null;
        final ActivityInfo a = new ActivityInfo();
        a.packageName = "android";
        a.name = SHEET;
        a.exported = a.enabled = true;
        a.nonLocalizedLabel = Words.of("Windows apps");
        a.applicationInfo = new ApplicationInfo();
        a.applicationInfo.packageName = a.applicationInfo.processName = "android";
        a.applicationInfo.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_HAS_CODE;
        a.applicationInfo.enabled = true;
        a.applicationInfo.nonLocalizedLabel = a.nonLocalizedLabel;
        final ResolveInfo r = new ResolveInfo();
        r.activityInfo = a;
        r.nonLocalizedLabel = a.nonLocalizedLabel;
        r.isDefault = true;
        r.match = 0x00608000;   /* IntentFilter.MATCH_CATEGORY_TYPE | MATCH_ADJUSTMENT_NORMAL */
        return r;
    }
    /** This app's screens and the other apps' that take a share, for the package manager. */
    static List<Resolver.Target> takers(Intent i) { return forSheet(i) && i.getComponent() == null ? Resolver.candidates(i, IntentMatch.typeOf(i), true) : new ArrayList<Resolver.Target>(); }

    /** Context.startActivity's way for a share, and for a chooser of one: true. False for any other intent. */
    static boolean start(Context from, Intent asked, int request) {
        Intent i = asked;
        IntentSender told = null;
        CharSequence title = null;
        final HashSet<ComponentName> left = new HashSet<>();
        if (Intent.ACTION_CHOOSER.equals(asked.getAction())) {
            final Parcelable inner = asked.getParcelableExtra(Intent.EXTRA_INTENT);
            if (!(inner instanceof Intent)) return false;
            i = (Intent) inner;
            if (!forSheet(i)) return false;
            i.migrateExtraStreamToClipData(from);
            title = asked.getCharSequenceExtra(Intent.EXTRA_TITLE);
            final Parcelable sender = asked.getParcelableExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER);
            if (sender instanceof IntentSender) told = (IntentSender) sender;
            final Parcelable[] out = asked.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS);
            if (out != null) for (Parcelable o : out) if (o instanceof ComponentName) left.add((ComponentName) o);
        } else if (!forSheet(i)) {
            // (One for another app of the phone's by its name: its files made that app's to read.)
            if (!shares(i) || streams(i).isEmpty() || PhoneApps.target(i) == null) return false;
            final Activity over = from instanceof Activity ? (Activity) from : AppRunner.top();
            final Intent to = new Intent(i);
            later(over, request, () -> {
                final Intent carried = forApps(from, to);
                main(() -> {
                    if (carried == null) {
                        Log.w(TAG, "the app's files could not be copied for another app");
                        android.widget.Toast.makeText(over != null ? over : ContextImpl.app(), Words.of("The app's file could not be read"), android.widget.Toast.LENGTH_LONG).show();
                        canceled(over, request);
                        return;
                    }
                    PhoneApps.startWith(from, carried, request);
                });
            });
            return true;
        }
        final Intent what = new Intent(i);
        final ArrayList<Resolver.Target> targets = new ArrayList<>();
        for (Resolver.Target t : takers(what)) if (!left.contains(new ComponentName(t.pkg, t.cls))) targets.add(t);
        final Activity over = from instanceof Activity ? (Activity) from : AppRunner.top();
        Log.i(TAG, "shared: " + what.getType() + ", " + (text(what) != null ? "a text and " : "") + streams(what).size() + " file(s); " + targets.size() + " of the Android apps' screens take it");
        if (targets.isEmpty() || over == null) {
            toWindows(over, what, request);
            return true;
        }
        targets.add(Resolver.WINDOWS);
        final IntentSender sender = told;
        final String head = title != null && title.length() > 0 ? title.toString() : Words.of("Share with");
        main(() -> Chooser.show(over, targets, false, head, Words.of("Windows apps"), Words.of("Mail, messages and others"), (t, always) -> {
            final ComponentName c = chosenComponent(t, what);
            if (sender != null) try { sender.sendIntent(over, Activity.RESULT_OK, new Intent().putExtra(Intent.EXTRA_CHOSEN_COMPONENT, c), null, null); }
                catch (IntentSender.SendIntentException e) { Log.w(TAG, "the app's own word on who was chosen: " + e); }
            if (t.windows()) { toWindows(over, what, request); return; }
            final Intent to = new Intent(what).setComponent(c);
            if (t.own != null) { AppRunner.startOwn(over, to, request, t.own); return; }
            later(over, request, () -> {
                final Intent carried = forApps(over, to);
                main(() -> {
                    if (carried == null) {
                        Log.w(TAG, "the app's files could not be copied for " + t.pkg + "/" + t.cls);
                        android.widget.Toast.makeText(over != null ? over : ContextImpl.app(), Words.of("The app's file could not be read"), android.widget.Toast.LENGTH_LONG).show();
                        canceled(over, request);
                        return;
                    }
                    PhoneApps.startWith(over, carried, request);
                });
            });
        }, () -> canceled(over, request)));
        return true;
    }

    // ---- what is shared

    private static CharSequence text(Intent i) {
        try { return i.getCharSequenceExtra(Intent.EXTRA_TEXT); } catch (RuntimeException e) { return null; }
    }
    private static String said(Intent i, String extra) {
        CharSequence c = null;
        try { c = i.getCharSequenceExtra(extra); } catch (RuntimeException e) {}
        return c == null || c.length() == 0 ? null : c.toString();
    }
    /** The files' URIs, in their order: the extra's, else the clip's. */
    private static ArrayList<Uri> streams(Intent i) {
        final ArrayList<Uri> l = new ArrayList<>();
        try {
            final Object o = i.getExtras() == null ? null : i.getExtras().get(Intent.EXTRA_STREAM);
            if (o instanceof Uri) l.add((Uri) o);
            else if (o instanceof List) for (Object u : (List<?>) o) if (u instanceof Uri) l.add((Uri) u);
        } catch (RuntimeException e) { Log.w(TAG, "the files shared: " + e); }
        final ClipData c = i.getClipData();
        if (l.isEmpty() && c != null) for (int k = 0; k < c.getItemCount(); k++) if (c.getItemAt(k).getUri() != null) l.add(c.getItemAt(k).getUri());
        return l;
    }

    // ---- to Windows

    private static void toWindows(Activity over, Intent i, int request) {
        later(over, request, () -> {
            final ArrayList<Uri> all = streams(i);
            final ArrayList<String> files = new ArrayList<>();
            if (!all.isEmpty()) {
                final File folder = new File(Pickers.root(), "shared-" + Long.toHexString(System.currentTimeMillis()));
                if (folder.mkdirs() || folder.isDirectory()) for (Uri u : all) { final File f = copied(resolver(over), u, i.getType(), folder); if (f != null) files.add(f.getPath()); }
            }
            CharSequence text = text(i);
            final String html = said(i, Intent.EXTRA_HTML_TEXT);
            if (text == null && html != null) text = android.text.Html.fromHtml(html).toString();
            final boolean nothing = (text == null || text.length() == 0) && files.isEmpty();
            final boolean shown = !nothing && Native.shareFiles(text == null || text.length() == 0 ? null : text.toString(), html, said(i, Intent.EXTRA_SUBJECT), files.toArray(new String[0]));
            if (!shown && text != null && text.length() > 0 && files.isEmpty()) Native.share(text.toString());
            else if (!shown) main(() -> android.widget.Toast.makeText(ContextImpl.app(), Words.of(all.isEmpty() || !files.isEmpty() ? "Nothing here takes what the app shares" : "The app's file could not be read"),
                android.widget.Toast.LENGTH_LONG).show());
            canceled(over, request);
        });
    }

    // ---- to another Android app

    private static Intent forApps(Context c, Intent i) {
        final ArrayList<Uri> all = streams(i), given = new ArrayList<>();
        if (all.isEmpty()) return i;
        final File root = new File(android.os.Environment.getExternalStorageDirectory(), FOR_APPS);
        swept(root);
        final String id = Integer.toHexString(android.os.Process.myPid()) + "-" + Long.toHexString(System.currentTimeMillis());
        final File folder = new File(root, id);
        for (Uri u : all) {
            if (ExternalStorage.AUTHORITY.equals(u.getAuthority()) || "media".equals(u.getAuthority())) { given.add(u); continue; }
            final File f = folder.mkdirs() || folder.isDirectory() ? copied(resolver(c), u, i.getType(), folder) : null;
            if (f != null) given.add(android.provider.DocumentsContract.buildDocumentUri(ExternalStorage.AUTHORITY, ExternalStorage.idOf(FOR_APPS + "/" + id + "/" + f.getName())));
        }
        final Intent to = new Intent(i);
        to.setClipData(null);
        to.removeExtra(Intent.EXTRA_STREAM);
        /* (None of its files could be read: its text goes without them; with no text there is nothing to give.) */
        if (given.isEmpty()) return text(i) != null ? to : null;
        if (Intent.ACTION_SEND.equals(i.getAction())) to.putExtra(Intent.EXTRA_STREAM, given.get(0));
        else to.putParcelableArrayListExtra(Intent.EXTRA_STREAM, given);
        final ClipData clip = new ClipData(null, new String[] { i.getType() == null ? "*/*" : i.getType() }, new ClipData.Item(given.get(0)));
        for (int k = 1; k < given.size(); k++) clip.addItem(new ClipData.Item(given.get(k)));
        to.setClipData(clip);
        return to.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }
    private static ComponentName chosenComponent(Resolver.Target t, Intent i) {
        if (!t.windows()) return new ComponentName(t.pkg, t.cls);
        try {
            final ResolveInfo ri = t.resolveInfo(i, 0);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null && ri.activityInfo.name != null)
                return new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
        } catch (RuntimeException e) {}
        return new ComponentName(Resolver.WINDOWS_PACKAGE, "com.android.browser.Browser");
    }
    private static void swept(File root) {
        final File[] old = root.listFiles();
        if (old != null) for (File d : old) if (System.currentTimeMillis() - d.lastModified() > KEPT_MS) {
            final File[] in = d.listFiles();
            if (in != null) for (File f : in) f.delete();
            d.delete();
        }
    }

    // ---- a file of a URI's, by its name

    private static ContentResolver resolver(Context c) { return c != null ? c.getContentResolver() : ContextImpl.app().getContentResolver(); }
    static File copied(ContentResolver r, Uri u, String type, File folder) {
        final File to = named(name(r, u, type), folder);
        try (InputStream in = r.openInputStream(u); OutputStream out = in == null ? null : new FileOutputStream(to)) {
            if (in == null) return null;
            final byte[] some = new byte[64 * 1024];
            for (int n; (n = in.read(some)) > 0;) out.write(some, 0, n);
            return to;
        } catch (Exception e) {
            Log.w(TAG, "a file of the app's (" + u.getScheme() + "://" + u.getAuthority() + ") could not be read: " + e);
            to.delete();
            return null;
        }
    }
    /** What it is called: as its provider says, else its URI's end, with the extension of its type where it has none. */
    private static String name(ContentResolver r, Uri u, String type) {
        String name = null, is = null;
        if (ContentResolver.SCHEME_CONTENT.equals(u.getScheme())) {
            try (Cursor c = r.query(u, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getColumnCount() > 0) name = c.getString(0);
            } catch (RuntimeException e) {}
            try { is = r.getType(u); } catch (RuntimeException e) {}
        }
        if (name == null || name.isEmpty()) name = u.getLastPathSegment();
        name = name == null ? "" : name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\x00-\\x1f\\x7f/\\\\:*?\"<>|]", "_").trim();
        while (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        if (name.isEmpty()) name = Words.of("Untitled");
        final MimeTypeMap map = MimeTypeMap.getSingleton();
        final int dot = name.lastIndexOf('.');
        if (dot > 0 && map.getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT)) != null) return name;
        final String ext = map.getExtensionFromMimeType(is != null ? is : type == null || type.indexOf('*') >= 0 ? "" : type);
        return ext == null ? name : name + "." + ext;
    }
    private static File named(String name, File folder) {
        File f = new File(folder, name);
        final int dot = name.lastIndexOf('.');
        for (int k = 2; f.exists(); k++) f = new File(folder, dot > 0 ? name.substring(0, dot) + " (" + k + ")" + name.substring(dot) : name + " (" + k + ")");
        return f;
    }

    // ---- threads and results

    private static void main(Runnable r) { new Handler(Looper.getMainLooper()).post(r); }
    /* Files are copied off the main thread, a text alone goes at once. */
    private static void later(Activity over, int request, Runnable r) {
        new Thread(() -> {
            try { r.run(); } catch (RuntimeException e) { Log.w(TAG, "what the app shares went nowhere", e); canceled(over, request); }
        }, "megler-share").start();
    }
    /** A caller that asked for a result hears that there is none, as from Android's sheet left by Back and from most apps that take a share. */
    static void canceled(Activity caller, int request) {
        if (caller != null && request >= 0) main(() -> {
            final Activity now = AppRunner.currentActivity(caller);
            if (now != null && !now.isFinishing() && !now.isDestroyed()) now.meglerActivityResult(request, Activity.RESULT_CANCELED, null);
        });
    }
}

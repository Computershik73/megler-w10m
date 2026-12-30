// Megler: a class of this framework's own, new. A file an app wants shown by whoever shows files of its kind (Intent.ACTION_VIEW of a content: or file: URI: a letter's attachment, a chat's
// document, a finished download, a file manager's file). The phone's Android apps that take it are asked about by megler.Resolver, as on Android; here is the one answer more, Windows' own app of its
// kind (Photos, Word, Edge for a PDF), which is the only one there is where no Android app takes it.
//
// Before, such a file with no Android app for it went to Windows as a link, "content://com.whatsapp.provider.media/...", which nothing there opens: nothing happened at all.
//
// The URI is a provider's of the app's own, as a rule, which no other process reads: Windows is given a copy of the file under its own name, in the app's data (megler-picked, whose folders go after a
// week), as megler.Share gives it what is shared; a file in the shared storage is given as it is, so that what the user writes into it with Windows' app is in it.
package megler;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.util.Locale;

final class OpenFile {
    private OpenFile() {}
    private static final String TAG = "MeglerOpenFile";
    /** What the package manager calls it: Android's own window of who opens a file. */
    private static final String SCREEN = "com.android.internal.app.ResolverActivity";

    /** Whether the shell gives files to the phone's own apps (megler_system_host.open_file). */
    private static final boolean sHere = Native.openFile(null);

    /**
     * Whether the intent is to show a file, and Windows may: a VIEW of a content: or file: URI -- of no row or list of a provider's (the contacts', the calendar's), no folder and no APK, which Megler's
     * installer has --, for no package or for this window by its name.
     */
    static boolean is(Intent i) {
        if (!sHere || i == null || !Intent.ACTION_VIEW.equals(i.getAction()) || i.getData() == null) return false;
        final String scheme = i.getData().getScheme();
        if (!ContentResolver.SCHEME_CONTENT.equals(scheme) && !ContentResolver.SCHEME_FILE.equals(scheme)) return false;
        if (i.getComponent() != null ? !named(i) : i.getPackage() != null && !"android".equals(i.getPackage())) return false;
        if (Installs.isInstall(i) || DocumentPicker.shown(i) != null) return false;
        final String type = IntentMatch.typeOf(i);
        if (type == null) return known(i.getData().getLastPathSegment());
        return type.indexOf('/') > 0 && !type.startsWith("vnd.android.cursor.") && !type.startsWith("vnd.android.document/") && !type.startsWith("resource/") && !type.startsWith("inode/")
            && !"application/vnd.android.package-archive".equals(type);
    }
    private static boolean known(String name) {
        final int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot > 0 && MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT)) != null;
    }
    /** An app that lists who takes its file itself (queryIntentActivities) names the one its user chose: this. */
    static boolean named(Intent i) {
        return i.getComponent() != null && "android".equals(i.getComponent().getPackageName()) && SCREEN.equals(i.getComponent().getClassName());
    }

    static ResolveInfo resolveInfo() {
        final ActivityInfo a = new ActivityInfo();
        a.packageName = a.processName = "android";
        a.name = SCREEN;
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

    /** The file to Windows, off the main thread: it is copied first, as a rule. A caller that asked for a result hears that there is none, as from a viewer left by Back. */
    static void open(Context from, Intent i, int request) {
        final Activity over = from instanceof Activity ? (Activity) from : AppRunner.top();
        final ContentResolver r = (from != null ? from : ContextImpl.app()).getContentResolver();
        final Uri u = i.getData();
        final String type = i.getType();
        new Thread(() -> {
            boolean read = false, taken = false;
            try {
                final File own = shared(u);
                if (own != null) read = taken = Native.openFile(own.getPath());
                if (!taken) {
                    final File folder = new File(Pickers.root(), "opened-" + Long.toHexString(System.currentTimeMillis()));
                    final File copy = folder.mkdirs() || folder.isDirectory() ? Share.copied(r, u, type, folder) : null;
                    read = copy != null;
                    taken = read && Native.openFile(copy.getPath());
                }
                Log.i(TAG, "a file of " + u.getScheme() + "://" + (u.getAuthority() == null ? "" : u.getAuthority()) + ", " + (type != null ? type : "of no type" + ending(u)) + ": " + (taken ? own != null ? "the file itself to Windows" : "a copy to Windows"
                    : read ? "Windows does not take it" : "it could not be read"));
            } catch (RuntimeException e) {
                Log.w(TAG, "the app's file went nowhere", e);
            }
            final String wrong = taken ? null : Words.of(read ? "Nothing here opens this file" : "The app's file could not be read");
            if (wrong != null) new Handler(Looper.getMainLooper()).post(() -> android.widget.Toast.makeText(ContextImpl.app(), wrong, android.widget.Toast.LENGTH_LONG).show());
            Share.canceled(over, request);
        }, "megler-open").start();
    }

    /** What its name ends in, for the log -- of a file whose app said no type, all there is to tell what it was; and nothing more of the name, which is the user's own. */
    private static String ending(Uri u) {
        final String name = u.getLastPathSegment();
        final int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot > 0 && name.length() - dot <= 6 && name.indexOf('/', dot) < 0 ? ", " + name.substring(dot) : "";
    }

    /** The file of a URI that is in the shared storage, which every app of the phone may read: a file's own path, or a document of Android's external storage. Else null. */
    private static File shared(Uri u) {
        final File top = Environment.getExternalStorageDirectory();
        File f = null;
        if (ContentResolver.SCHEME_FILE.equals(u.getScheme()) && u.getPath() != null) {
            final String p = u.getPath().startsWith("/sdcard/") ? top.getPath() + u.getPath().substring(7) : u.getPath();
            if (p.startsWith(top.getPath() + "/") && !p.contains("/../")) f = new File(p);
        } else if (ExternalStorage.AUTHORITY.equals(u.getAuthority())) {
            try { f = new File(top, ExternalStorage.relativeOf(android.provider.DocumentsContract.getDocumentId(u))); } catch (RuntimeException e) { /* no document of it */ }
        }
        return f != null && f.isFile() ? f : null;
    }
}

package megler.test.gmsstand;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.ContentObserver;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * A provider: rows of every type, who asks (getCallingPackage), a call's Bundle, an insert's values and their uri back; a
 * file for ".../file/<words>" (as their fonts: Downloadable Fonts), a part of one by type, a FileNotFoundException for any
 * other, and a SecurityException for ".../secret". An update tells the row's observers; what others tell of its rows it
 * hears itself (the call "heard").
 */
public class Rows extends ContentProvider {
    private ContentValues last;
    private final java.util.ArrayList<String> heard = new java.util.ArrayList<>();
    @Override public boolean onCreate() {
        getContext().getContentResolver().registerContentObserver(Uri.parse("content://com.google.android.gms.standin.rows/told"), true, new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean self, Uri u) { synchronized (heard) { heard.add(u.getLastPathSegment()); heard.notifyAll(); } }
        });
        return true;
    }
    private ParcelFileDescriptor words(String words) throws FileNotFoundException {
        File f = new File(getContext().getCacheDir(), "words.txt");
        try (OutputStream out = new FileOutputStream(f)) { out.write(words.getBytes("UTF-8")); } catch (IOException e) { throw new FileNotFoundException(e.toString()); }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (u.getPath().startsWith("/file/")) return words(u.getLastPathSegment() + " for " + getCallingPackage() + ", " + mode);
        if (u.getPath().equals("/secret")) throw new SecurityException("not for " + getCallingPackage());
        throw new FileNotFoundException("no file at " + u.getPath());
    }
    @Override public String[] getStreamTypes(Uri u, String filter) { return "text/*".equals(filter) ? new String[] { "text/plain" } : null; }
    @Override public AssetFileDescriptor openTypedAssetFile(Uri u, String filter, Bundle opts) throws FileNotFoundException {
        if (!"text/*".equals(filter)) throw new FileNotFoundException("nothing of " + filter);
        return new AssetFileDescriptor(words("first|" + opts.getString("say") + "|last"), 6, opts.getString("say").length());
    }
    @Override public Cursor query(Uri u, String[] projection, String selection, String[] args, String sort) {
        MatrixCursor m = new MatrixCursor(new String[] { "name", "n", "f", "b", "none", "caller" });
        m.addRow(new Object[] { "one", 1L, 1.5, new byte[] { 1, 2, 3 }, null, getCallingPackage() });
        m.addRow(new Object[] { "two", 2L, 2.5, new byte[0], null, selection });
        return m;
    }
    @Override public String getType(Uri u) { return "vnd.android.cursor.dir/megler.rows"; }
    @Override public Uri insert(Uri u, ContentValues v) { last = v; return Uri.withAppendedPath(u, String.valueOf(v.getAsInteger("n"))); }
    @Override public int update(Uri u, ContentValues v, String selection, String[] args) {
        getContext().getContentResolver().notifyChange(Uri.withAppendedPath(u, "changed"), null);
        return last == null ? 0 : 1;
    }
    @Override public int delete(Uri u, String selection, String[] args) { return 3; }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        Bundle b = new Bundle();
        if ("heard".equals(method)) {
            synchronized (heard) {
                long until = android.os.SystemClock.uptimeMillis() + 5000;
                while (heard.isEmpty() && android.os.SystemClock.uptimeMillis() < until) try { heard.wait(200); } catch (InterruptedException e) { }
                b.putStringArrayList("uris", new java.util.ArrayList<>(heard));
            }
            return b;
        }
        if ("window".equals(method)) {
            // (rows as their DataHolder has them: Play Games' lists, a place's likelihoods)
            android.database.CursorWindow w = new android.database.CursorWindow("list");
            w.setNumColumns(3);
            for (int row = 0; row < 300 && w.allocRow(); row++) {
                w.putString("name " + row, row, 0);
                w.putLong(row * 1000L, row, 1);
                if (row % 2 == 0) w.putBlob(new byte[row], row, 2);
            }
            b.putParcelable("window", w);
            return b;
        }
        b.putString("method", method);
        b.putString("arg", arg);
        b.putInt("got", extras == null ? -1 : extras.getInt("x"));
        b.putString("caller", getCallingPackage());
        return b;
    }
}

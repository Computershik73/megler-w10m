/*
 * Megler: a sound that an app makes the phone's own ringtone, its notifications' sound or its alarms' (RingtoneManager.setActualDefaultRingtoneUri), as an app of ringtones does, once its user lets it modify system settings.
 *
 * No app may on Windows. The sound is the default in that app (RingtoneManager), and the app says that it is done: said of the phone, that is not true, and its user would wait for a call to find out. So the sound is given to
 * the phone's own page that keeps one among its tones (megler_system_host.save_tone: Windows' tone picker, on a phone), where the user says yes, and is told where to choose it then; and where there is no such page, or Windows
 * does not keep that sound, they are told that the phone's own stays as it is.
 *
 * Only for a sound that was not the default in the app yet, and while the app is seen: one that sets its sound again at every start asks nobody.
 */
package megler;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class Tones {
    private Tones() {}
    /* megler.h, MEGLER_TONE_*. */
    private static final int NONE = -1, KEPT = 0, UNFIT = 2;
    /* A whole song at the most: what Windows keeps is forty seconds of it, a megabyte. */
    private static final int MOST = 40 << 20;
    private static boolean sAsks;

    /** The sound is this app's default from now on. */
    public static void given(final Context c, final Uri uri) {
        if (c == null || uri == null || "settings".equals(uri.getAuthority()) || uri.toString().startsWith("content://media/internal/") || AppRunner.top() == null || ViewRoot.hostIsHidden()) return;
        synchronized (Tones.class) {
            if (sAsks) return;
            sAsks = true;
        }
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        new Thread(() -> {
            String said = null;
            try { said = offer(app, uri); }
            catch (IOException | RuntimeException e) { android.util.Log.w("MeglerTones", "the sound could not be read: " + e); }
            finally { synchronized (Tones.class) { sAsks = false; } }
            final String words = said;
            if (words != null) new Handler(Looper.getMainLooper()).post(() -> android.widget.Toast.makeText(app, words, android.widget.Toast.LENGTH_LONG).show());
        }, "megler-tone").start();
    }

    private static String offer(Context c, Uri uri) throws IOException {
        final String alone = Words.of("Only this app uses this sound. No app can change the phone's own.");
        if (Native.saveTone(null, null) == NONE) return alone;
        final String title = title(c, uri);
        final File f = copy(c, uri, title);
        final int came = Native.saveTone(f.getPath(), title);
        android.util.Log.i("MeglerTones", "a sound of " + (f.length() >> 10) + " KB (" + f.getName().substring(f.getName().lastIndexOf('.') + 1) + ") for the phone's tones: " + (came == KEPT ? "kept" : came == UNFIT ? "not one Windows keeps" : came == NONE ? "there is no page for it" : "the user said no"));
        f.delete();
        return came == KEPT ? Words.of("Saved among the phone's ringtones. Choose it in the phone's Settings, under Personalization > Sounds.")
             : came == UNFIT ? Words.of("Windows can't use this sound as a ringtone. The phone's own stays as it is.") : came == NONE ? alone : null;
    }

    private static String title(Context c, Uri uri) {
        String name = null;
        if ("content".equals(uri.getScheme())) {
            for (String column : new String[] { "title", OpenableColumns.DISPLAY_NAME })
                if (name == null) try (Cursor q = c.getContentResolver().query(uri, new String[] { column }, null, null, null)) { if (q != null && q.moveToFirst()) name = q.getString(0); }
                catch (RuntimeException e) { /* (a provider that knows no such column) */ }
        }
        if (name == null) name = uri.getLastPathSegment();
        if (name == null) return "Megler";
        name = name.substring(name.lastIndexOf('/') + 1);
        final int dot = name.lastIndexOf('.');
        if (dot > 0 && name.length() - dot <= 5) name = name.substring(0, dot);
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").trim();
        return name.isEmpty() ? "Megler" : name.length() > 60 ? name.substring(0, 60).trim() : name;
    }

    /* The sound under its name and its kind's end, by its first bytes: Windows goes by the end. */
    private static File copy(Context c, Uri uri, String title) throws IOException {
        final File dir = new File(c.getFilesDir().getParentFile(), "megler-tones");
        dir.mkdirs();
        try (InputStream in = "file".equals(uri.getScheme()) || uri.getScheme() == null ? new java.io.FileInputStream(uri.getPath()) : c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("nothing there");
            final byte[] b = new byte[1 << 16];
            int n = 0;
            for (int got; n < 16 && (got = in.read(b, n, b.length - n)) > 0; ) n += got;
            final File f = new File(dir, title + end(b, n));
            long all = n;
            try (OutputStream out = new FileOutputStream(f)) {
                out.write(b, 0, n);
                for (int got; (got = in.read(b)) > 0; ) {
                    if ((all += got) > MOST) throw new IOException("too long for a sound");
                    out.write(b, 0, got);
                }
            }
            return f;
        }
    }
    private static String end(byte[] b, int n) {
        if (n >= 12) {
            if (b[0] == 'I' && b[1] == 'D' && b[2] == '3' || (b[0] & 0xff) == 0xff && (b[1] & 0xe6) == 0xe2) return ".mp3";
            if ((b[0] & 0xff) == 0xff && (b[1] & 0xf6) == 0xf0) return ".aac";
            if ((b[0] & 0xff) == 0x30 && (b[1] & 0xff) == 0x26 && (b[2] & 0xff) == 0xb2) return ".wma";
            if (b[0] == 'O' && b[1] == 'g' && b[2] == 'g') return ".ogg";
            if (b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') return ".flac";
            if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W') return ".wav";
            if (b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return ".m4a";
        }
        return ".mp3";
    }
}

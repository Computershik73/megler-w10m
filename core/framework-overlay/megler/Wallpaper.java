// Megler: a class of this framework's own, new. A picture made the phone's background (Android's home screen: Windows' Start screen, a PC's desktop) or its lock screen's, or both, by Windows' own
// (megler_system_host.set_wallpaper, UserProfilePersonalizationSettings): what an app sets by WallpaperManager, and "Set as" and "Crop and set wallpaper" of galleries and browsers, for which
// Android's phone has an app and this framework asks in a window of its own which of the two it is to be.
package megler;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class Wallpaper {
    private Wallpaper() {}
    private static final String TAG = "MeglerWallpaper";
    /** Which of the two the shell can set (WallpaperManager.FLAG_SYSTEM, FLAG_LOCK); 0: neither. */
    public static int may() { return Native.wallpaper(null, 0); }

    public static int set(Bitmap full, Rect crop, int which) throws IOException {
        if (full == null) throw new IllegalArgumentException("no picture");
        final Rect all = new Rect(0, 0, full.getWidth(), full.getHeight()), part = crop == null ? all : new Rect(crop);
        if (!part.intersect(all)) throw new IllegalArgumentException("the crop is not in the picture");
        final Bitmap b = part.equals(all) ? full : Bitmap.createBitmap(full, part.left, part.top, part.width(), part.height());
        final File f = fresh(".jpg");
        try (OutputStream o = new FileOutputStream(f)) { if (!b.compress(Bitmap.CompressFormat.JPEG, 95, o)) throw new IOException("the picture could not be written"); }
        return given(f, which);
    }
    /** A file's bytes as they are, where Windows reads such a picture and all of it is wanted; else what is drawn of it. */
    public static int set(InputStream in, Rect crop, int which) throws IOException {
        final ByteArrayOutputStream all = new ByteArrayOutputStream(1 << 18);
        final byte[] some = new byte[1 << 16];
        for (int n; (n = in.read(some)) > 0; ) all.write(some, 0, n);
        final byte[] b = all.toByteArray();
        final String end = b.length > 8 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 ? ".jpg" : b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' ? ".png" : null;
        if (end == null || crop != null) {
            final Bitmap p = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (p == null) throw new IOException("no picture this phone reads");
            return set(p, crop, which);
        }
        final File f = fresh(end);
        try (OutputStream o = new FileOutputStream(f)) { o.write(b); }
        return given(f, which);
    }
    /* In the app's own data, from which alone Windows takes one, each under a name of its own (Windows keeps the one it knows by its name); the two before it stay, as Windows may still show them. */
    private static File fresh(String end) {
        final File dir = new File(ContextImpl.app().getFilesDir().getParentFile(), "megler-wallpaper");
        dir.mkdirs();
        final File[] old = dir.listFiles();
        if (old != null && old.length > 2) {
            java.util.Arrays.sort(old, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
            for (int k = 2; k < old.length; k++) old[k].delete();
        }
        return new File(dir, Long.toHexString(System.currentTimeMillis()) + end);
    }
    private static int given(File f, int which) {
        final int done = Native.wallpaper(f.getPath(), which);
        Log.i(TAG, "a picture of " + (f.length() >> 10) + " KB for " + (which == 1 ? "the start screen" : which == 2 ? "the lock screen" : "both screens") + (done == which ? "" : done == 0 ? ": not set" : ": set on one of them"));
        if (done == 0) f.delete();
        return done;
    }

    /** The picture an app is given that asks what the wallpaper is: the phone's accent colour, darker towards its foot. */
    public static synchronized Bitmap standard(Context c) {
        final int color = Native.accentColor() | 0xff000000;
        final Bitmap b = Bitmap.createBitmap(270, 480, Bitmap.Config.ARGB_8888);
        final Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, 0, 480, color, 0xff000000 | (color >> 2 & 0x3f3f3f), Shader.TileMode.CLAMP));
        new Canvas(b).drawPaint(p);
        return b;
    }

    // ---- "Set as", "Crop and set wallpaper"

    static boolean is(Intent i) {
        if (i == null || i.getData() == null || i.getPackage() != null || i.getComponent() != null) return false;
        if (WallpaperManager.ACTION_CROP_AND_SET_WALLPAPER.equals(i.getAction())) return may() != 0;
        if (!Intent.ACTION_ATTACH_DATA.equals(i.getAction())) return false;
        final String type = IntentMatch.typeOf(i);
        return type != null && type.startsWith("image/") && may() != 0;
    }
    /** What the package manager says of it: a screen of the system's own, as on a phone. */
    static ResolveInfo resolveInfo() {
        final ResolveInfo r = OpenFile.resolveInfo();
        r.activityInfo.name = "com.android.wallpaper.picker.StandalonePreviewActivity";
        r.activityInfo.nonLocalizedLabel = r.nonLocalizedLabel = Words.of("Wallpaper");
        return r;
    }
    /** Which screen it is to be asked, and set. The caller hears RESULT_OK once it is, else RESULT_CANCELED. */
    static void ask(Context from, Intent i, int request) {
        final Activity over = from instanceof Activity && !((Activity) from).isFinishing() ? (Activity) from : AppRunner.top();
        if (over == null) return;
        final boolean night = (over.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        final int can = may();
        final int[] which = can == 3 ? new int[] { 1, 2, 3 } : new int[] { can };
        final String[] names = new String[which.length];
        for (int k = 0; k < which.length; k++) names[k] = Words.of(which[k] == 1 ? "Home screen" : which[k] == 2 ? "Lock screen" : "Home and lock screens");
        final boolean[] chosen = { false };
        final AlertDialog d = new AlertDialog.Builder(over, night ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(Words.of("Set wallpaper")).setItems(names, (dialog, k) -> { chosen[0] = true; apply(over, i.getData(), which[k], request); }).setNegativeButton(android.R.string.cancel, null).create();
        d.setOnDismissListener(x -> { if (!chosen[0]) told(over, request, false); });
        d.show();
    }
    private static void apply(Activity over, Uri u, int which, int request) {
        new Thread(() -> {
            int done = 0;
            try (InputStream in = over.getContentResolver().openInputStream(u)) { if (in != null) done = set(in, null, which); }
            catch (IOException | RuntimeException e) { Log.w(TAG, "the app's picture could not be read: " + e); }
            final boolean ok = done != 0;
            new Handler(Looper.getMainLooper()).post(() -> {
                android.widget.Toast.makeText(over, Words.of(ok ? "Wallpaper set" : "Couldn't set the wallpaper"), android.widget.Toast.LENGTH_SHORT).show();
                told(over, request, ok);
            });
        }, "megler-wallpaper").start();
    }
    private static void told(Activity caller, int request, boolean ok) {
        if (request >= 0 && !caller.isFinishing() && !caller.isDestroyed()) caller.meglerActivityResult(request, ok ? Activity.RESULT_OK : Activity.RESULT_CANCELED, null);
    }
}

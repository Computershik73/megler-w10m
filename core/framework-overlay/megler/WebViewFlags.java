package megler;

import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The flags of Chromium's WebView that its developer mode sets: on a phone the WebView DevTools app keeps them, and the WebView
 * asks for them as it starts (android_webview's DeveloperModeUtils and FlagOverrideHelper, called from
 * WebViewChromiumFactoryProvider.initialize before its library is loaded): whether the component
 * org.chromium.android_webview.devui.DeveloperModeState of the WebView's package is enabled (PackageManager
 * .getComponentEnabledSetting), and if so the rows of content://&lt;package&gt;.DeveloperModeContentProvider/flag-overrides,
 * each a flag's name and its state, which it puts on its command line: --enable-features and --disable-features for a feature
 * of Chromium's, the switch itself for a switch. Only the flags of the WebView's own list are taken
 * (ProductionSupportedFlagList; a name it does not have ends the WebView's start), so Megler's are named here, one each.
 *
 * HitTestOpaqueness is off. The WebView of the Android root is AOSP's, not Google's, and a WebView that is not Chrome-branded
 * applies Chromium's field trial testing config wherever no seed says otherwise (variations_field_trial_creator_base.cc,
 * ShouldUseFieldTrialTestingConfig); 128's turns HitTestOpaqueness on for android_webview. With it a layer's recording is
 * bounded by what it paints, not by the layer (cc's RecordingSource, can_use_recorded_bounds), and a page drawn in software --
 * every WebView page on a phone of Direct3D feature level 9_3, where EGL shares no surface's texture and there is no draw
 * functor (drivers/mg_java_webview.c) -- draws each such layer squeezed into those bounds: PictureLayerImpl's resourceless
 * draw gives the quad the visible rectangle cut down to them and the texture coordinates of the whole visible rectangle, and
 * SoftwareRenderer.DrawPictureQuad maps the one onto the other. A layer that paints only part of itself -- a hit area bigger
 * than what is drawn in it, as a Material checkbox's (48 pixels round an 18-pixel box), a text field's, a floating label's --
 * was drawn smaller about its own top left: on a Lumia 650 Google's sign-in page had its password field's label at 0.4 of its
 * size, the password's bullets at a third and the "Show password" box at a third. Drawn on the graphics processor (an HP
 * Elite x3's way) the recorded bounds only say which tiles have something in them, and nothing is squeezed.
 *
 * Megler's flags add the WebView's own diagnostics, one flag each:
 *   webview-layer-borders        show-composited-layer-borders: a border round each of Chromium's layers
 *   webview-verbose-logging      webview-verbose-logging: the WebView's command line and its variations' state in the log
 *   webview-hit-test-opaqueness  HitTestOpaqueness left as the field trial testing config has it (on)
 *   no-webview-gpu-raster        pages rasterized by the processor on BlackBerry 10 with OpenGL ES 2, where the graphics processor does it (see switches(), below)
 *
 * And switches no flag of the list has, put on the WebView's command line by Megler itself (switches(), below): the
 * graphics processor's memory Chromium may take, in a 32-bit process, and the extensions a page is not to be offered; and the
 * flags of V8 named in the app's file flags/webview-js-flags (jsFlags), for trying them.
 */
public final class WebViewFlags {
    private WebViewFlags() {}

    /** The developer mode's state, a component of the WebView's package. */
    public static final String STATE = "org.chromium.android_webview.devui.DeveloperModeState";
    private static final String AUTHORITY_SUFFIX = ".DeveloperModeContentProvider", PATH = "/flag-overrides";
    private static Map<String, Boolean> sFlags;

    /**
     * The WebView's switches Megler puts on its command line, by name, with their values; empty when there are none.
     *
     * In a 32-bit process the graphics processor's memory is addresses of the process's own on the phones' driver (a buffer
     * or a texture Direct3D makes is a range of the app's 2 GB, as Mesa's are), and Chromium's budgets are a phone's that has
     * the graphics memory apart: its tiles may take twenty times the WebView's visible area in bytes, rounded up to 5 MB
     * (android_webview's BrowserViewRenderer, kMemoryMultiplier) -- 255 MB for a WebView of 1440x2196 on the HP Elite x3 --
     * and its cache of decoded images 128 MB on a phone of less than 4 GB (gpu's ServiceDiscardableManager). T-Bank's WebView
     * (0.1.0.836) took the process's graphics memory from 134 MB to 289 in twenty seconds, Chromium said "tile memory limits
     * exceeded", the addresses ran out (115 MB free, none of the stretches over 7 MB) and Chromium ended on its own
     * out-of-memory crash. So in a 32-bit process the tiles have 64 MB at most (some five screens of that WebView) and the
     * images 32 MB: Chromium's own switches force-gpu-mem-available-mb and force-gpu-mem-discardable-limit-mb, which the
     * WebView reads (they are not among its developer mode's flags, hence put on its command line here). The flag
     * webview-gpu-full leaves Chromium's own budgets; a 64-bit process has them always.
     *
     * Where the process has 1 GB of addresses or less (iOS: the system's shared cache a quarter of them, some 750 MB for
     * everything else), the tiles have 16 MB (five screens of an iPad's 1024x768) and the images 8 MB. Google's sign-in in
     * Android Settings on the iPad 2 -- Settings, Google Play services and the WebView in one process -- had its tiles
     * reach the 64 MB ("tile memory limits exceeded") as the page drew, the addresses ran out, and the process ended where
     * iOS's own drawing found no memory (2026-12-19).
     *
     * Where the display makes OpenGL ES 2 at most (Direct3D's feature level 9_3), Chromium is told of GL_OES_depth_texture,
     * without which it takes no depth together with a stencil for there and gives no page WebGL (ndk/mg_egl.c,
     * chromium_extensions); but no texture of depth can be read there (Direct3D has it from level 10 on), so pages are not
     * offered WEBGL_depth_texture: Chromium's own switch disable-gl-extensions. A page that finds none draws its shadows another
     * way, or without them.
     *
     * The flag no-ref-guard, to see what it is worth and in no run without it: Chromium's guard against a pointer used after what it points to is gone
     * (PartitionAllocBackupRefPtr) left out. In a 32-bit process that guard never puts memory of its own where such a pointer once
     * pointed to memory that was not its: a place of 2 MB so banned stays so, and an app short of addresses ended with free places left,
     * each of which Chromium had been given and had refused (Amazon's shop, Yandex' Smart Home, Bilibili: reports #376, #366, #379).
     */
    public static synchronized Map<String, String> switches() {
        if (sSwitches == null) {
            LinkedHashMap<String, String> s = new LinkedHashMap<>();
            if (!Abis.IS_64 && !Native.flag("webview-gpu-full")) {
                final int addresses = Native.addressSpaceMb();
                final boolean few = addresses > 0 && addresses <= 1100;
                s.put("force-gpu-mem-available-mb", few ? "16" : "64");
                s.put("force-gpu-mem-discardable-limit-mb", few ? "8" : "32");
                /* (And there a thread that names no stack size gets 512 KB, core/src/bionic/mg_pthread.c: V8, which counts on
                   984 KB below where it starts, is told 400, so that deep JavaScript ends in a RangeError, not past the stack.) */
                if (few) s.put("js-flags", "--stack-size=400");
            }
            /* The app's own V8 flags, in its data folder's flags/webview-js-flags (one line), for trying them without a build. */
            final String js = jsFlags();
            if (js != null) {
                final String had = s.get("js-flags");
                s.put("js-flags", had == null ? js : had + " " + js);
            }
            if (EGLNative.glesVersion() < 0x30000) s.put("disable-gl-extensions", "GL_ANGLE_depth_texture,GL_OES_depth_texture");
            /*
             * Pages rasterized on the graphics processor (Skia's GL, through the platform's draw functor): on the BlackBerry 10
             * player, where the EGL turns are gone (mg_egl_set_native), the phone's GPU rasterizes a page's tiles faster than
             * its processor does and the tiles need not be copied to it every frame: on a Classic (OpenGL ES 2), anim.html in
             * one WebView filling the screen, the functor's draw went from 12.5 to 9.4 ms (Chromium's draw 10.4 to 7.4), the
             * UI thread's frame from 16.6 to 13.7 ms and 50 to 56 frames a second. With the turns it was slower than the
             * processor's raster (23 against 19.5 ms).
             * On a Leap (Adreno 225) the shadows of boxes with round corners had broken pixels there: the driver's fault with the
             * loops of Skia's blur, which are written out for it now (core/src/ndk/mg_egl.c, w_loops_source).
             * The first Z10 (STL100-1) has another make's graphics processor, a PowerVR, which nobody has looked at: its pages are
             * the processor's. The flag no-webview-gpu-raster leaves them to it everywhere.
             */
            if (!Native.flag("no-webview-gpu-raster") && "BlackBerry".equals(Native.systemName()) && EGLNative.glesVersion() < 0x30000 && divides()) s.put("enable-gpu-rasterization", "");
            /*
             * Chromium's library prefetcher (base/android/library_loader/library_prefetcher.cc; the feature WebViewPrefetchNativeLibrary) forks
             * the app's process twice as a WebView starts -- once from the browser's start, once from the renderer's -- each a copy of the whole
             * process (67 to 88 ms on a Classic, every thread of the app's standing while it is made) and reads the library's pages ahead in
             * the copy while the parent waits for it. The BlackBerry 10 player's loader has already mapped the library as views of the APK's
             * file: with the prefetcher off, static.html's first frame came 0.15 s sooner (2.32 to 2.18 s) and the page finished 0.63 s
             * sooner (3.40 to 2.77 s), anim.html 61.9 against 60.3 frames a second. (With what flags() has the developer mode put there, whose
             * own switch of that name would come after this one and stand alone.)
             */
            final boolean prefetchOff = "BlackBerry".equals(Native.systemName());
            if (guardless() || prefetchOff) {
                StringBuilder off = new StringBuilder();
                if (guardless()) {
                    if (!Native.flag("webview-hit-test-opaqueness")) off.append("HitTestOpaqueness,");
                    off.append("PartitionAllocBackupRefPtr");
                }
                if (prefetchOff) off.append(off.length() > 0 ? "," : "").append("WebViewPrefetchNativeLibrary");
                s.put("disable-features", off.toString());
            }
            /* The app's own switches, in its data folder's flags/webview-flags (one a line: name or name=value), for trying them without a build. */
            final Map<String, String> own = webviewFlags();
            if (own != null) s.putAll(own);
            sSwitches = s;
        }
        return sSwitches;
    }

    private static Map<String, String> sSwitches;

    /** Whether the processor has an instruction for a division: the Snapdragons have, the first Z10's Cortex-A9 has not. */
    private static boolean divides() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/cpuinfo"))) {
            for (String l; (l = r.readLine()) != null;) if (l.startsWith("Features")) return l.contains("idiva");
        } catch (java.io.IOException e) {
            /* (not known: the processor's) */
        }
        return false;
    }

    private static boolean guardless() { return !Abis.IS_64 && Native.flag("no-ref-guard"); }

    /** The WebView's switches of the app's flags/webview-flags, one a line (name or name=value); null when there are none. */
    private static Map<String, String> webviewFlags() {
        try {
            java.io.File f = new java.io.File(Native.dataDir(), "flags/webview-flags");
            if (!f.isFile()) return null;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            try {
                LinkedHashMap<String, String> m = new LinkedHashMap<>();
                for (String line; (line = r.readLine()) != null; ) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    if (line.startsWith("--")) line = line.substring(2);
                    int eq = line.indexOf('=');
                    if (eq < 0) m.put(line, "");
                    else if (eq > 0) m.put(line.substring(0, eq), line.substring(eq + 1));
                }
                return m.isEmpty() ? null : m;
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            android.util.Log.w("Megler", "the WebView's flags file could not be read: " + t);
            return null;
        }
    }

    /** The V8 flags of the app's flags/webview-js-flags, one line; null when there are none. */
    private static String jsFlags() {
        try {
            java.io.File f = new java.io.File(Native.dataDir(), "flags/webview-js-flags");
            if (!f.isFile()) return null;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            try {
                StringBuilder b = new StringBuilder();
                for (String line; (line = r.readLine()) != null; ) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    if (b.length() > 0) b.append(' ');
                    b.append(line);
                }
                return b.length() == 0 ? null : b.toString();
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            android.util.Log.w("Megler", "the WebView's js-flags file could not be read: " + t);
            return null;
        }
    }

    /**
     * Whether the WebView runs its renderer in a process of its own (WebViewDelegate.isMultiProcessEnabled, which Chromium's
     * glue asks as it starts): Android 9's answer (SystemImpl.isMultiProcessDefaultEnabled) is yes on every 64-bit phone and on
     * a 32-bit one that is not "low RAM". The renderer is then the WebView package's SandboxedProcessService0, an isolated
     * process of the app's (megler.Services, megler.Processes.webView): a crash or an out-of-memory end there ends it alone,
     * what it held goes back, and the app's WebViews are told onRenderProcessGone, as on Android. Else the renderer is
     * threads of the app's process (Chromium's --single-process), as WebView's was before Android 8.
     *
     * Only with the app's flag webview-multiprocess for now, on every processor: it passes the WebView test app under qemu
     * and has not been seen on a phone (docs/JAVA.md, "The WebView"). And here an app's processes are scopes of one Windows
     * process, with one 2 GB of addresses on a 32-bit Megler: the renderer brings a second copy of libwebviewchromium.so (72
     * MB of them) where it had shared the app's.
     */
    public static synchronized boolean multiProcess() {
        if (sMulti == 0) {
            boolean on = Native.flag("webview-multiprocess");
            sMulti = on ? 1 : -1;
            if (on) android.util.Log.i("Megler", "the WebView runs its renderer in a process of its own (multiprocess), as Android 9 does: the flag webview-multiprocess");
        }
        return sMulti > 0;
    }

    private static int sMulti;
    private static volatile ClassLoader sLoader;
    private static boolean sSwitchesPut;

    /** The WebView's class loader, as WebViewFactory makes it, before the WebView's provider is made. */
    public static void loaderMade(ClassLoader loader) { sLoader = loader; }
    /** That class loader; null before there is a WebView. */
    static ClassLoader loader() { return sLoader; }

    /**
     * The WebView's command line (org.chromium.base.CommandLine), which its code obfuscates: in 128.0.6613.88, the Android
     * root's, it is WV.id -- c() its instance, b(String, String) appendSwitchWithValue, d(String) getSwitchValue --, in
     * 136.0.7103.129 WV.Yd and in 140.0.7339.15 WV.su -- the instance in the static field d, a(String, String)
     * appendSwitchWithValue, b(String) getSwitchValue (Alex Nguyen, on a BlackBerry Classic, who runs 140 with its code
     * compiled ahead). Nothing is put on another version's. The switches go on when
     * the WebView asks for its developer mode's flags (the provider's query, below): its command line is made by then
     * (CommandLineUtil.initCommandLine, in WebViewChromiumFactoryProvider's constructor) and Chromium is not started yet,
     * which copies it to its native side; the developer mode's flags are put on it at that moment too (FlagOverrideHelper).
     */
    private static final String[][] COMMAND_LINE = {
        /* version, class, instance field (null: a static method), instance method, appendSwitchWithValue, getSwitchValue */
        { "140.0.7339.15", "WV.su", "d", null, "a", "b" },
        { "136.0.7103.129", "WV.Yd", "d", null, "a", "b" },
        { "128.0.6613.88", "WV.id", null, "c", "b", "d" },
    };

    private static synchronized void putSwitches() {
        if (sSwitchesPut) return;
        sSwitchesPut = true;
        Map<String, String> s = switches();
        if (s.isEmpty()) return;
        android.content.pm.PackageInfo p = android.webkit.WebView.getCurrentWebViewPackage();
        String version = p != null && p.versionName != null ? p.versionName : "";
        String[] spec = null;
        for (String[] row : COMMAND_LINE) if (row[0].equals(version)) spec = row;
        if (spec == null || sLoader == null) {
            final StringBuilder known = new StringBuilder();
            for (String[] row : COMMAND_LINE) known.append(known.length() > 0 ? ", " : "").append(row[0]);
            android.util.Log.w("Megler", "the WebView's switches " + s + " are not put on its command line: its class is known in the WebView "
                    + known + " alone, and it is " + version
                    + (sLoader == null ? ", its class loader not known" : ""));
            return;
        }
        try {
            Class<?> c = Class.forName(spec[1], false, sLoader);
            java.lang.reflect.Method put = c.getDeclaredMethod(spec[4], String.class, String.class),
                    value = c.getDeclaredMethod(spec[5], String.class);
            Object line;
            if (spec[2] != null) {
                java.lang.reflect.Field f = c.getDeclaredField(spec[2]);
                if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType() != c) {
                    android.util.Log.w("Megler", "the WebView's switches " + s + " are not put on its command line: " + c + " is not the command line");
                    return;
                }
                f.setAccessible(true);
                line = f.get(null);
            } else {
                java.lang.reflect.Method get = c.getDeclaredMethod(spec[3]);
                if (!java.lang.reflect.Modifier.isStatic(get.getModifiers()) || get.getReturnType() != c) {
                    android.util.Log.w("Megler", "the WebView's switches " + s + " are not put on its command line: " + c + " is not the command line");
                    return;
                }
                get.setAccessible(true);
                line = get.invoke(null);
            }
            if (put.getReturnType() != void.class || value.getReturnType() != String.class) {
                android.util.Log.w("Megler", "the WebView's switches " + s + " are not put on its command line: " + c + " is not the command line");
                return;
            }
            put.setAccessible(true);
            value.setAccessible(true);
            if (line == null) {
                android.util.Log.w("Megler", "the WebView's switches " + s + " are not put on its command line: it is not made yet");
                return;
            }
            StringBuilder said = new StringBuilder();
            for (Map.Entry<String, String> e : s.entrySet()) {
                put.invoke(line, e.getKey(), e.getValue());
                Object back = value.invoke(line, e.getKey());
                said.append(said.length() > 0 ? " " : "").append("--").append(e.getKey()).append('=').append(back);
            }
            android.util.Log.i("Megler", "the WebView's command line has " + said + " (Megler's:"
                    + (s.containsKey("force-gpu-mem-available-mb") ? " in a 32-bit process Chromium's graphics memory, the tiles and the decoded images, is the "
                            + "process's addresses; the flag webview-gpu-full leaves Chromium's own" : "")
                    + (s.containsKey("disable-gl-extensions") ? (s.size() > 1 ? ";" : "") + " no texture of depth can be read where OpenGL ES is 2 at most" : "") + ")");
        } catch (Throwable t) {
            android.util.Log.w("Megler", "the WebView's switches " + s + " are not put on its command line: " + t);
        }
    }

    /**
     * The WebView's flags Megler sets, by name, in the order given; empty when there are none. Only for the WebView these names
     * were checked against (128, the Android root's: tools/webview-fetch.sh): one that left a name out of its list would end
     * its start on it.
     */
    public static synchronized Map<String, Boolean> flags() {
        if (sFlags == null) {
            LinkedHashMap<String, Boolean> f = new LinkedHashMap<>();
            android.content.pm.PackageInfo p = android.webkit.WebView.getCurrentWebViewPackage();
            String version = p != null && p.versionName != null ? p.versionName : "";
            if (version.startsWith("136.") || version.startsWith("140.")) {
                if (Native.flag("webview-layer-borders")) f.put("show-composited-layer-borders", true);
                if (Native.flag("webview-verbose-logging")) f.put("webview-verbose-logging", true);
                if (!f.isEmpty()) android.util.Log.i("Megler", "the WebView's developer-mode flags: " + f);
            } else if (version.startsWith("128.")) {
                if (!Native.flag("webview-hit-test-opaqueness") && !guardless()) f.put("HitTestOpaqueness", false);
                if (Native.flag("webview-layer-borders")) f.put("show-composited-layer-borders", true);
                if (Native.flag("webview-verbose-logging")) f.put("webview-verbose-logging", true);
                if (!f.isEmpty()) android.util.Log.i("Megler", "the WebView's developer-mode flags: " + f);
            } else {
                android.util.Log.w("Megler", "the WebView's developer-mode flags are not set: they were checked against its versions 128, 136 and 140, and it is " + version);
            }
            sFlags = f;
        }
        return sFlags;
    }

    private static boolean webView(String pkg) {
        android.content.pm.PackageInfo p = android.webkit.WebView.getCurrentWebViewPackage();
        return pkg != null && p != null && pkg.equals(p.packageName);
    }

    /**
     * PackageManager.getComponentEnabledSetting of the WebView's developer mode: enabled while Megler sets flags, as the DevTools
     * app enables it once a flag is set, or puts switches on the command line (which it does as the flags are asked for); -1
     * for any other component.
     */
    public static int state(ComponentName c) {
        if (c == null || !STATE.equals(c.getClassName()) || !webView(c.getPackageName())) return -1;
        return flags().isEmpty() && switches().isEmpty() ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    /** The developer mode's provider for its authority, the WebView package's name and ".DeveloperModeContentProvider"; null for any other. */
    public static ContentProvider provider(String authority) {
        if (authority == null || !authority.endsWith(AUTHORITY_SUFFIX)) return null;
        return webView(authority.substring(0, authority.length() - AUTHORITY_SUFFIX.length())) ? PROVIDER : null;
    }

    private static final ContentProvider PROVIDER = new ContentProvider() {
        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri u, String[] proj, String sel, String[] args, String sort) {
            MatrixCursor c = new MatrixCursor(new String[] { "flagName", "flagState" });
            if (u != null && PATH.equals(u.getPath())) {
                for (Map.Entry<String, Boolean> e : flags().entrySet()) c.addRow(new Object[] { e.getKey(), e.getValue() ? 1 : 0 });
                putSwitches();
            }
            return c;
        }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) { return null; }
        @Override public int delete(Uri u, String sel, String[] args) { return 0; }
        @Override public int update(Uri u, ContentValues v, String sel, String[] args) { return 0; }
    };
}

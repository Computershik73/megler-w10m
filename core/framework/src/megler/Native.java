package megler;

/** What Megler's runtime does for the framework: logging, the app's files and assets, the screen, input, the host's keyboard and clipboard. */
public final class Native {
    private Native() {}
    public static native void log(int priority, String tag, String msg);
    public static native byte[] readAsset(String path);
    public static native String[] listAssets(String dir);
    public static native long assetFd(String path);          // fd << 40 | offset; -1 when compressed or missing
    public static native long[] assetDeflated(String path);  // { fd, offset, deflated size } of an asset the APK deflates; null otherwise
    /** The oldest of the phone's text messages and calls the app has not taken, as a String[1] (megler.Phone reads it), or null. */
    public static native String[] pollPhone();
    public static native long assetLength(String path);
    /** A file in one of the APKs: 0 the app's, 1 the platform's resources (framework-res), 2.. the app's split APKs. */
    public static native byte[] readApkFile(int apk, String path);
    /** The APK's resources.arsc cut down to the resources of no language and of these languages; whole if it cannot be. */
    public static native byte[] readApkResourceTable(int apk, String[] languages);
    /** The same as it was kept at an earlier start, where it lies in its file; null where none is kept: read then (readApkResourceTable). */
    public static native java.nio.ByteBuffer viewApkResourceTable(int apk, String[] languages);
    public static native long apkFileFd(int apk, String path);
    public static native long apkFileLength(int apk, String path);
    public static native String apkPath();
    /** The app's shared libraries (org.apache.http.legacy...) for its class loader, ahead of its APK, or null where they are
     *  already the app's (Megler's runtime: one namespace). */
    public static native String appLibraryPaths();
    /** Whether Android's own runtime (ART) runs the app's Java (the flag art), Megler's not. */
    public static native boolean art();
    /** The app's split APKs (a Google Play install: libraries, resources, asset packs), in the order they were given. */
    public static native String[] splitPaths();
    /** The NDK looper of this thread: made with the Java one, and its callbacks run between messages. */
    public static native void nativeLooperPrepare();
    public static native boolean nativeLooperPoll();
    /** Where the main thread's loop waits (android.os.MessageQueue.nativeInit's): what the shell has for it wakes it there. */
    public static native void mainLoopWaits(long ptr);
    /** Class.getClassLoader for the app's own classes. */
    public static native void setAppClassLoader(ClassLoader loader);
    public static native String dataDir();
    public static native String externalDir();
    public static native String packageName();
    public static native int screenWidth();
    public static native int screenHeight();
    public static native float density();
    /** The surface's own density in dpi, whatever Display size says; and Display size's (0: the surface's own). */
    public static native int screenDpi();
    public static native void setDensityDpi(int dpi);
    public static native void startGL(Object view, Object renderer, int esVersion);
    public static native void requestRender();
    public static native void setContentView(Object view);
    public static native boolean gamepadConnected();
    public static native boolean requestGamepad();
    public static native int[] pollInput();                  // packed touch events, or null
    public static native String[] pollText();                // typed text, deletes and actions from the keyboard
    public static native void showKeyboard(boolean show, int inputType, int imeOptions);
    public static native void setClipboard(String text);
    public static native String getClipboard();
    public static native void share(String text);
    public static native void setOrientation(int androidOrientation);
    public static native int[] insets();
    /** What the phone's own system is called where the user reads of it (megler.Words.here): "Windows", "BlackBerry". */
    public static native String systemName();
    /** The phone's modem firmware (Build.getRadioVersion, gsm.version.baseband), or "unknown". */
    public static native String radioVersion();
    public static native boolean nightMode();                // the phone is in dark mode                     // left, top, right, bottom of the screen the app must keep clear
    /** Whether the screen is to stay on while the app runs (megler.h, megler_display_host.keep_awake; megler.PhoneSettings). */
    public static native void keepScreenAwake(boolean awake);
    public static native void openUrl(String url);
    /** Whether the phone has an app for a link of that scheme (megler.WindowsApps); true where the shell cannot tell. */
    public static native boolean canOpen(String url);
    /** The phone's own page for a new event of its calendar, filled in (megler.WindowsApps); false where there is none. Times in milliseconds since 1970, a whole day's by its date in UTC. */
    public static native boolean addEvent(String title, String place, String notes, String rule, long begin, long end, boolean day);
    /** A file of the app's to Windows' app of its kind (megler.OpenFile): whether the shell has it; of null, whether there is such a way here. */
    public static native boolean openFile(String path);
    /** A picture of the app's files to the start screen (1), the lock screen (2) or both (megler.Wallpaper): which were set; of null, which may be. */
    public static native int wallpaper(String path, int which);
    /** A sound of the app's files for the phone's own page that keeps one among its tones (megler.Tones): what came of it (megler.h, MEGLER_TONE_*), once the user is back; of null, at once, whether there is such a page. */
    public static native int saveTone(String path, String name);
    public static native void exit();
    /** The class scope of the service (Google Play services hosted here) whose thread threw it, else 0 (core: mg_java.c). */
    public static native int thrownInService(Throwable t);
    /** The guest's memfd_create: the descriptor, or -errno (libcore's android.system.Os.memfd_create, core/libcore-overlay; core: mg_java.c). */
    public static native int memfdCreate(String name, int flags);
    /** A question to the network's name servers (android.net.DnsResolver), as bytes or by its parts: a descriptor, or -errno. */
    public static native int dnsSend(byte[] query, int flags);
    public static native int dnsQuery(String domain, int nsClass, int nsType, int flags);
    /** Its answer, waited for: as a name server writes it, rcode[0] what it says of it; or null, and rcode[0] -errno. The descriptor is closed. */
    public static native byte[] dnsResult(int fd, int[] rcode);
    /** LocalSocket's streams (android.net.LocalSocketImpl): bytes sent with descriptors, null for none; how many went, or -errno. */
    public static native int socketSend(int fd, byte[] b, int offset, int count, int[] descriptors);
    /** What there is to read, 0 at the end, or -errno; came[0] is how many descriptors came with it, their numbers after it. */
    public static native int socketReceive(int fd, byte[] b, int offset, int count, int[] came);
    public static native long uptimeNanos();
}

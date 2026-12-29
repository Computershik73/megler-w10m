// Megler: nothing here can give an app the screen. Android asks the user whether an app may see it, by an activity of its system UI's that this manager's intent names, and an app
// is written for a user who says no: that is what it hears (megler.AppRunner). The intent was null until 2026-12-29, and an app ended where it started it.
package android.media.projection;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public final class MediaProjectionManager {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public static final java.lang.String EXTRA_APP_TOKEN = "android.media.projection.extra.EXTRA_APP_TOKEN";
    public static final java.lang.String EXTRA_LAUNCH_COOKIE = "android.media.projection.extra.EXTRA_LAUNCH_COOKIE";
    public static final java.lang.String EXTRA_MEDIA_PROJECTION = "android.media.projection.extra.EXTRA_MEDIA_PROJECTION";
    public static final java.lang.String EXTRA_MEDIA_PROJECTION_CONFIG = "android.media.projection.extra.EXTRA_MEDIA_PROJECTION_CONFIG";
    public static final long OVERRIDE_DISABLE_MEDIA_PROJECTION_SINGLE_APP_OPTION = 316897322L;
    public static final int TYPE_MIRRORING = 1;
    public static final int TYPE_PRESENTATION = 2;
    public static int TYPE_SCREEN_CAPTURE;
    public MediaProjectionManager(android.content.Context p0) {}
    public void addCallback(android.media.projection.MediaProjectionManager.Callback p0, android.os.Handler p1) {}
    private static android.content.Intent question() {
        return new android.content.Intent().setComponent(new android.content.ComponentName("com.android.systemui", "com.android.systemui.media.MediaProjectionPermissionActivity"));
    }
    public android.content.Intent createScreenCaptureIntent() { return question(); }
    public android.content.Intent createScreenCaptureIntent(android.app.ActivityOptions.LaunchCookie p0) { return question(); }
    public android.content.Intent createScreenCaptureIntent(android.media.projection.MediaProjectionConfig p0) { return question(); }
    public android.media.projection.MediaProjectionInfo getActiveProjectionInfo() { return (android.media.projection.MediaProjectionInfo) meglerProps.get("ActiveProjectionInfo"); }
    public android.media.projection.MediaProjection getMediaProjection(int p0, android.content.Intent p1) { return null; }
    public void removeCallback(android.media.projection.MediaProjectionManager.Callback p0) {}
    public void stopActiveProjection(int p0) {}
    MediaProjectionManager() { this((android.content.Context) null); }
    public static abstract class Callback {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public Callback() {}
        public void onMediaProjectionEvent(android.media.projection.MediaProjectionEvent p0, android.media.projection.MediaProjectionInfo p1, android.view.ContentRecordingSession p2) {}
        public void onRecordingSessionSet(android.media.projection.MediaProjectionInfo p0, android.view.ContentRecordingSession p1) {}
        public abstract void onStart(android.media.projection.MediaProjectionInfo p0);
        public abstract void onStop(android.media.projection.MediaProjectionInfo p0);
    }
}

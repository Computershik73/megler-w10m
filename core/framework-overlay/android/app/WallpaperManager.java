/*
 * Megler: the phone's background and its lock screen's picture, set by an app (megler.Wallpaper, by Windows' own). What is there now no app is told, as Android 13 and later have it: an app
 * that asks for the wallpaper gets the default one, which here is a picture in the phone's accent colour. Members this framework does nothing with are the platform's signatures alone (live
 * wallpapers, offsets, commands).
 */
package android.app;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class WallpaperManager {
    private android.content.Context mContext;
    private WallpaperManager(android.content.Context c) { mContext = c; }
    private android.content.Context context() { return mContext != null ? mContext : megler.ContextImpl.app(); }
    private static int sId = 1;
    private static int set(int done) { return done != 0 ? ++sId : 0; }
    private static void sound(android.graphics.Rect crop) { if (crop != null && crop.isEmpty()) throw new IllegalArgumentException("visibleCrop rectangle must be valid and non-empty"); }
    private android.graphics.drawable.BitmapDrawable mine() { return new android.graphics.drawable.BitmapDrawable(context().getResources(), megler.Wallpaper.standard(context())); }
    private int side(boolean high) {
        final android.graphics.Point p = new android.graphics.Point();
        ((android.view.WindowManager) context().getSystemService(android.content.Context.WINDOW_SERVICE)).getDefaultDisplay().getRealSize(p);
        return high ? p.y : p.x;
    }
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public static final java.lang.String ACTION_CHANGE_LIVE_WALLPAPER = "android.service.wallpaper.CHANGE_LIVE_WALLPAPER";
    public static final java.lang.String ACTION_CROP_AND_SET_WALLPAPER = "android.service.wallpaper.CROP_AND_SET_WALLPAPER";
    public static final java.lang.String ACTION_LIVE_WALLPAPER_CHOOSER = "android.service.wallpaper.LIVE_WALLPAPER_CHOOSER";
    public static final java.lang.String COMMAND_DROP = "android.home.drop";
    public static final java.lang.String COMMAND_FREEZE = "android.wallpaper.freeze";
    public static final java.lang.String COMMAND_GOING_TO_SLEEP = "android.wallpaper.goingtosleep";
    public static final java.lang.String COMMAND_KEYGUARD_APPEARING = "android.wallpaper.keyguardappearing";
    public static final java.lang.String COMMAND_KEYGUARD_GOING_AWAY = "android.wallpaper.keyguardgoingaway";
    public static final java.lang.String COMMAND_LOCKSCREEN_LAYOUT_CHANGED = "android.wallpaper.lockscreen_layout_changed";
    public static final java.lang.String COMMAND_LOCKSCREEN_TAP = "android.wallpaper.lockscreen_tap";
    public static final java.lang.String COMMAND_REAPPLY = "android.wallpaper.reapply";
    public static final java.lang.String COMMAND_SECONDARY_TAP = "android.wallpaper.secondaryTap";
    public static final java.lang.String COMMAND_TAP = "android.wallpaper.tap";
    public static final java.lang.String COMMAND_TRANSFORM_SURFACE_CONTROL = "android.wallpaper.transform_surface_control";
    public static final java.lang.String COMMAND_UNFREEZE = "android.wallpaper.unfreeze";
    public static final java.lang.String COMMAND_WAKING_UP = "android.wallpaper.wakingup";
    public static final java.lang.String EXTRA_FROM_FOREGROUND_APP = "android.service.wallpaper.extra.FROM_FOREGROUND_APP";
    public static final java.lang.String EXTRA_LIVE_WALLPAPER_COMPONENT = "android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT";
    public static final java.lang.String EXTRA_NEW_WALLPAPER_ID = "android.service.wallpaper.extra.ID";
    public static final java.lang.String EXTRA_WHICH_WALLPAPER_CHANGED = "android.service.wallpaper.extra.WHICH_WALLPAPER_CHANGED";
    public static final int FLAG_LOCK = 2;
    public static final int FLAG_SYSTEM = 1;
    public static final int ORIENTATION_LANDSCAPE = 1;
    public static final int ORIENTATION_PORTRAIT = 0;
    public static final int ORIENTATION_SQUARE_LANDSCAPE = 3;
    public static final int ORIENTATION_SQUARE_PORTRAIT = 2;
    public static final int ORIENTATION_UNKNOWN = -1;
    public static final java.lang.String WALLPAPER_PREVIEW_META_DATA = "android.wallpaper.preview";
    public static android.content.ComponentName getCmfDefaultWallpaperComponent(android.content.Context p0) { return null; }
    public static android.content.ComponentName getDefaultWallpaperComponent(android.content.Context p0) { return null; }
    public static android.app.WallpaperManager getInstance(android.content.Context context) { return new WallpaperManager(context); }
    public static int getOrientation(android.graphics.Point p0) { return 0; }
    public static int getRotatedOrientation(int p0) { return 0; }
    public static java.io.InputStream openDefaultWallpaper(android.content.Context p0, int p1) { return null; }
    public void addOnColorsChangedListener(android.app.WallpaperManager.LocalWallpaperColorConsumer p0, java.util.List p1, int p2) {}
    public void addOnColorsChangedListener(android.app.WallpaperManager.OnColorsChangedListener p0, android.os.Handler p1) {}
    public void addOnColorsChangedListener(android.app.WallpaperManager.OnColorsChangedListener p0, android.os.Handler p1, int p2) {}
    public void clear() throws java.io.IOException {}
    public void clear(int which) throws java.io.IOException {}
    public void clearWallpaper() {}
    public void clearWallpaper(int p0, int p1) {}
    public void clearWallpaperOffsets(android.os.IBinder p0) {}
    public void forgetLoadedWallpaper() {}
    public android.graphics.Bitmap getBitmap() { return mine().getBitmap(); }
    public android.graphics.Bitmap getBitmap(boolean hardware) { return getBitmap(); }
    public android.graphics.Bitmap getBitmap(boolean p0, int p1) { return null; }
    public android.graphics.Bitmap getBitmapAsUser(int p0, boolean p1) { return null; }
    public android.graphics.Bitmap getBitmapAsUser(int p0, boolean p1, int p2) { return null; }
    public android.graphics.Bitmap getBitmapAsUser(int p0, boolean p1, int p2, boolean p3) { return null; }
    public android.util.SparseArray getBitmapCrops(int p0) { return null; }
    public java.util.List getBitmapCrops(android.graphics.Point p0, java.util.List p1, java.util.Map p2) { return new java.util.ArrayList(); }
    public java.util.List getBitmapCrops(java.util.List p0, int p1, boolean p2) { return new java.util.ArrayList(); }
    public android.graphics.drawable.Drawable getBuiltInDrawable() { return mine(); }
    public android.graphics.drawable.Drawable getBuiltInDrawable(int which) { return mine(); }
    public android.graphics.drawable.Drawable getBuiltInDrawable(int w, int h, boolean fit, float x, float y) { return mine(); }
    public android.graphics.drawable.Drawable getBuiltInDrawable(int w, int h, boolean fit, float x, float y, int which) { return mine(); }
    public android.app.WallpaperManager.ColorManagementProxy getColorManagementProxy() { return (android.app.WallpaperManager.ColorManagementProxy) meglerProps.get("ColorManagementProxy"); }
    public android.content.Intent getCropAndSetWallpaperIntent(android.net.Uri imageUri) {
        if (imageUri == null) throw new IllegalArgumentException("Image URI must not be null");
        if (!android.content.ContentResolver.SCHEME_CONTENT.equals(imageUri.getScheme())) throw new IllegalArgumentException("Image URI must be of the " + android.content.ContentResolver.SCHEME_CONTENT + " scheme type");
        return new android.content.Intent(ACTION_CROP_AND_SET_WALLPAPER, imageUri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }
    public int getDesiredMinimumHeight() { return side(true); }
    public int getDesiredMinimumWidth() { return side(false); }
    public android.graphics.drawable.Drawable getDrawable() { return mine(); }
    public android.graphics.drawable.Drawable getDrawable(int which) { return mine(); }
    public android.graphics.drawable.Drawable getFastDrawable() { return mine(); }
    public android.graphics.drawable.Drawable getFastDrawable(int which) { return mine(); }
    public android.app.IWallpaperManager getIWallpaperManager() { return (android.app.IWallpaperManager) meglerProps.get("IWallpaperManager"); }
    public android.app.WallpaperColors getWallpaperColors(int p0) { return null; }
    public android.app.WallpaperColors getWallpaperColors(int p0, int p1) { return null; }
    public android.app.WallpaperColors getWallpaperColors(android.graphics.Bitmap p0, java.util.Map p1) { return null; }
    public float getWallpaperDimAmount() { return (meglerProps.get("WallpaperDimAmount") instanceof Float ? (Float) meglerProps.get("WallpaperDimAmount") : 0f); }
    public android.os.ParcelFileDescriptor getWallpaperFile(int p0) { return null; }
    public android.os.ParcelFileDescriptor getWallpaperFile(int p0, int p1) { return null; }
    public android.os.ParcelFileDescriptor getWallpaperFile(int p0, boolean p1) { return null; }
    public int getWallpaperId(int which) { return sId; }
    public int getWallpaperIdForUser(int p0, int p1) { return 0; }
    public android.app.WallpaperInfo getWallpaperInfo() { return (android.app.WallpaperInfo) meglerProps.get("WallpaperInfo"); }
    public android.app.WallpaperInfo getWallpaperInfo(int p0) { return null; }
    public android.app.WallpaperInfo getWallpaperInfo(int p0, int p1) { return null; }
    public android.os.ParcelFileDescriptor getWallpaperInfoFile() { return (android.os.ParcelFileDescriptor) meglerProps.get("WallpaperInfoFile"); }
    public android.app.WallpaperInfo getWallpaperInfoForUser(int p0) { return null; }
    public android.app.wallpaper.WallpaperInstance getWallpaperInstance(int p0) { return null; }
    public android.app.wallpaper.WallpaperInstance getWallpaperInstance(int p0, boolean p1) { return null; }
    public boolean hasResourceWallpaper(int p0) { return false; }
    public boolean isLockscreenLiveWallpaperEnabled() { return (meglerProps.get("LockscreenLiveWallpaperEnabled") instanceof Boolean ? (Boolean) meglerProps.get("LockscreenLiveWallpaperEnabled") : false); }
    public boolean isSetWallpaperAllowed() { return isWallpaperSupported(); }
    public boolean isWallpaperBackupEligible(int p0) { return false; }
    public boolean isWallpaperSupported() { return megler.Wallpaper.may() != 0; }
    public boolean lockScreenWallpaperExists() { return false; }
    public android.graphics.Rect peekBitmapDimensions() { return null; }
    public android.graphics.Rect peekBitmapDimensions(int p0) { return null; }
    public android.graphics.Rect peekBitmapDimensions(int p0, boolean p1) { return null; }
    public android.graphics.Rect peekBitmapDimensionsAsUser(int p0, boolean p1, int p2) { return null; }
    public android.graphics.drawable.Drawable peekDrawable() { return mine(); }
    public android.graphics.drawable.Drawable peekDrawable(int p0) { return mine(); }
    public android.graphics.drawable.Drawable peekFastDrawable() { return null; }
    public android.graphics.drawable.Drawable peekFastDrawable(int p0) { return null; }
    public void removeOnColorsChangedListener(android.app.WallpaperManager.LocalWallpaperColorConsumer p0) {}
    public void removeOnColorsChangedListener(android.app.WallpaperManager.OnColorsChangedListener p0) {}
    public void removeOnColorsChangedListener(android.app.WallpaperManager.OnColorsChangedListener p0, int p1) {}
    public void sendWallpaperCommand(android.os.IBinder p0, java.lang.String p1, int p2, int p3, int p4, android.os.Bundle p5) {}
    public int setBitmap(android.graphics.Bitmap full, android.graphics.Rect crop, boolean backup) throws java.io.IOException { return setBitmap(full, crop, backup, FLAG_SYSTEM | FLAG_LOCK); }
    public int setBitmap(android.graphics.Bitmap full, android.graphics.Rect crop, boolean backup, int which) throws java.io.IOException { sound(crop); return set(megler.Wallpaper.set(full, crop, which)); }
    public int setBitmap(android.graphics.Bitmap full, android.graphics.Rect crop, boolean backup, int which, int user) throws java.io.IOException { return setBitmap(full, crop, backup, which); }
    public void setBitmap(android.graphics.Bitmap bitmap) throws java.io.IOException { setBitmap(bitmap, null, true); }
    public int setBitmapWithCrops(android.graphics.Bitmap p0, java.util.Map p1, boolean p2, int p3) { return 0; }
    public int setBitmapWithDescription(android.graphics.Bitmap p0, android.app.wallpaper.WallpaperDescription p1, boolean p2, int p3) { return 0; }
    public void setDisplayOffset(android.os.IBinder p0, int p1, int p2) {}
    public void setDisplayPadding(android.graphics.Rect p0) { meglerProps.put("DisplayPadding", p0); }
    public int setResource(int resid, int which) throws java.io.IOException { try (java.io.InputStream in = context().getResources().openRawResource(resid)) { return setStream(in, null, true, which); } }
    public void setResource(int resid) throws java.io.IOException { setResource(resid, FLAG_SYSTEM | FLAG_LOCK); }
    public int setStream(java.io.InputStream data, android.graphics.Rect crop, boolean backup) throws java.io.IOException { return setStream(data, crop, backup, FLAG_SYSTEM | FLAG_LOCK); }
    public int setStream(java.io.InputStream data, android.graphics.Rect crop, boolean backup, int which) throws java.io.IOException { sound(crop); return set(megler.Wallpaper.set(data, crop, which)); }
    public void setStream(java.io.InputStream data) throws java.io.IOException { setStream(data, null, true); }
    public int setStreamWithCrops(java.io.InputStream p0, android.util.SparseArray p1, boolean p2, int p3) { return 0; }
    public int setStreamWithCrops(java.io.InputStream p0, java.util.Map p1, boolean p2, int p3) { return 0; }
    public int setStreamWithDescription(java.io.InputStream p0, android.app.wallpaper.WallpaperDescription p1, boolean p2, int p3) { return 0; }
    public boolean setWallpaperComponent(android.content.ComponentName p0) { return false; }
    public boolean setWallpaperComponent(android.content.ComponentName p0, int p1) { return false; }
    public boolean setWallpaperComponentWithDescription(android.app.wallpaper.WallpaperDescription p0, int p1) { return false; }
    public boolean setWallpaperComponentWithDescription(android.app.wallpaper.WallpaperDescription p0, int p1, int p2) { return false; }
    public boolean setWallpaperComponentWithFlags(android.content.ComponentName p0, int p1) { return false; }
    public boolean setWallpaperComponentWithFlags(android.content.ComponentName p0, int p1, int p2) { return false; }
    public void setWallpaperDimAmount(float p0) { meglerProps.put("WallpaperDimAmount", Float.valueOf(p0)); }
    public void setWallpaperOffsetSteps(float p0, float p1) {}
    public void setWallpaperOffsets(android.os.IBinder p0, float p1, float p2) {}
    public void setWallpaperZoomOut(android.os.IBinder p0, float p1) {}
    public boolean shouldEnableWideColorGamut() { return false; }
    public void suggestDesiredDimensions(int p0, int p1) {}
    public boolean wallpaperSupportsWcg(int p0) { return false; }
    protected WallpaperManager() {}
    public static class ColorManagementProxy {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public ColorManagementProxy(android.content.Context p0) {}
        public java.util.Set getSupportedColorSpaces() { return (meglerProps.get("SupportedColorSpaces") != null ? (java.util.Set) meglerProps.get("SupportedColorSpaces") : new java.util.HashSet()); }
        ColorManagementProxy() { this((android.content.Context) null); }
    }
    public interface LocalWallpaperColorConsumer {
        void onColorsChanged(android.graphics.RectF p0, android.app.WallpaperColors p1);
    }
    public interface OnColorsChangedListener {
        void onColorsChanged(android.app.WallpaperColors p0, int p1);
        default void onColorsChanged(android.app.WallpaperColors p0, int p1, int p2) {}
    }
}

package android.content.pm;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Megler: the app's shortcuts, as Android's launcher shows them with a long press of its icon. Nothing shows them here, but the app has them as it set them while it
 * runs, and is told what Android tells: AndroidX and messengers make an icon as large as getIconMaxWidth says, which a signature's 0
 * was no size for, keep to getMaxShortcutCountPerActivity, and take false for too many calls. None can be pinned.
 */
public class ShortcutManager {
    public static final int FLAG_MATCH_CACHED = 8, FLAG_MATCH_DYNAMIC = 2, FLAG_MATCH_MANIFEST = 1, FLAG_MATCH_PINNED = 4;
    /* Android's: 15 for an activity, an icon of 96 dp, ten calls from the background in a day. */
    private static final int MOST = 15, ICON_DP = 96, CALLS = 10;
    private static final LinkedHashMap<String, ShortcutInfo> sDynamic = new LinkedHashMap<>();
    private final Context mContext;

    public ShortcutManager(Context c) { mContext = c; }
    public ShortcutManager(Context c, IShortcutService s) { this(c); }

    private static void put(ShortcutInfo s) {
        sDynamic.put(s.getId(), s.with("Dynamic", true).with("LastChangedTimestamp", System.currentTimeMillis()));
    }
    private static void most(int n) { if (n > MOST) throw new IllegalArgumentException("Max number of dynamic shortcuts exceeded"); }

    public boolean setDynamicShortcuts(List<ShortcutInfo> all) {
        most(all.size());
        synchronized (sDynamic) {
            sDynamic.clear();
            for (ShortcutInfo s : all) put(s);
        }
        return true;
    }
    public boolean addDynamicShortcuts(List<ShortcutInfo> some) {
        synchronized (sDynamic) {
            int more = 0;
            for (ShortcutInfo s : some) if (!sDynamic.containsKey(s.getId())) more++;
            most(sDynamic.size() + more);
            for (ShortcutInfo s : some) put(s);
        }
        return true;
    }
    /** One more, for which the one of the last rank goes where there are enough. */
    public void pushDynamicShortcut(ShortcutInfo s) {
        synchronized (sDynamic) {
            if (!sDynamic.containsKey(s.getId()) && sDynamic.size() >= MOST) {
                ShortcutInfo last = null;
                for (ShortcutInfo x : sDynamic.values()) if (last == null || x.getRank() >= last.getRank()) last = x;
                sDynamic.remove(last.getId());
            }
            put(s);
        }
    }
    /** What is said of those there are; one there is not is left out. */
    public boolean updateShortcuts(List<ShortcutInfo> some) {
        synchronized (sDynamic) {
            for (ShortcutInfo s : some) {
                final ShortcutInfo was = sDynamic.get(s.getId());
                if (was != null) {
                    was.copyNonNullFieldsFrom(s);
                    put(was);
                }
            }
        }
        return true;
    }
    public void removeDynamicShortcuts(List<String> ids) { synchronized (sDynamic) { sDynamic.keySet().removeAll(ids); } }
    public void removeAllDynamicShortcuts() { synchronized (sDynamic) { sDynamic.clear(); } }
    public void removeLongLivedShortcuts(List<String> ids) { removeDynamicShortcuts(ids); }
    public void disableShortcuts(List<String> ids) { removeDynamicShortcuts(ids); }
    public void disableShortcuts(List<String> ids, int message) { removeDynamicShortcuts(ids); }
    public void disableShortcuts(List<String> ids, CharSequence message) { removeDynamicShortcuts(ids); }
    public void disableShortcuts(List<String> ids, String message) { removeDynamicShortcuts(ids); }
    public void enableShortcuts(List<String> ids) {}

    public List<ShortcutInfo> getDynamicShortcuts() { synchronized (sDynamic) { return new ArrayList<>(sDynamic.values()); } }
    public List<ShortcutInfo> getManifestShortcuts() { return new ArrayList<>(); }
    public List<ShortcutInfo> getPinnedShortcuts() { return new ArrayList<>(); }
    public List<ShortcutInfo> getShortcuts(int which) { return (which & FLAG_MATCH_DYNAMIC) != 0 ? getDynamicShortcuts() : new ArrayList<>(); }
    public List<ShareShortcutInfo> getShareTargets(IntentFilter f) { return new ArrayList<>(); }
    public boolean hasShareTargets(String pkg) { return false; }

    public int getMaxShortcutCountForActivity() { return MOST; }
    public int getMaxShortcutCountPerActivity() { return MOST; }
    private int icon() { return Math.max(1, Math.round(ICON_DP * (mContext != null ? mContext.getResources() : android.content.res.Resources.getSystem()).getDisplayMetrics().density)); }
    public int getIconMaxWidth() { return icon(); }
    public int getIconMaxHeight() { return icon(); }
    public int getRemainingCallCount() { return CALLS; }
    /** The next midnight. */
    public long getRateLimitResetTime() {
        final java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH) + 1, 0, 0, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
    public boolean isRateLimitingActive() { return false; }
    public boolean isRequestPinShortcutSupported() { return false; }
    public boolean requestPinShortcut(ShortcutInfo s, android.content.IntentSender told) { return false; }
    /** For a launcher that asked the app for one (ACTION_CREATE_SHORTCUT): what it is called and does, as those before Android 8 read it. */
    public Intent createShortcutResultIntent(ShortcutInfo s) {
        return new Intent().putExtra(Intent.EXTRA_SHORTCUT_NAME, s.getShortLabel() == null ? null : s.getShortLabel().toString()).putExtra(Intent.EXTRA_SHORTCUT_INTENT, s.getIntent());
    }
    public void reportShortcutUsed(String id) {}
    public void onApplicationActive(String pkg, int user) {}
    protected int injectMyUserId() { return 0; }

    /** What the app's manifest says of a share to one of its activities. */
    public static final class ShareShortcutInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<ShareShortcutInfo> CREATOR = new android.os.Parcelable.Creator<ShareShortcutInfo>() {
            @Override public ShareShortcutInfo createFromParcel(android.os.Parcel p) {
                return new ShareShortcutInfo(p.readTypedObject((android.os.Parcelable.Creator<ShortcutInfo>) ShortcutInfo.CREATOR), p.readTypedObject(android.content.ComponentName.CREATOR));
            }
            @Override public ShareShortcutInfo[] newArray(int n) { return new ShareShortcutInfo[n]; }
        };
        private final ShortcutInfo mInfo;
        private final android.content.ComponentName mTarget;
        public ShareShortcutInfo(ShortcutInfo s, android.content.ComponentName target) { mInfo = s; mTarget = target; }
        public ShortcutInfo getShortcutInfo() { return mInfo; }
        public android.content.ComponentName getTargetComponent() { return mTarget; }
        @Override public int describeContents() { return 0; }
        @Override public void writeToParcel(android.os.Parcel p, int flags) {
            p.writeTypedObject(mInfo, flags);
            p.writeTypedObject(mTarget, flags);
        }
    }
}

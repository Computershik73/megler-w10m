// Overlay of core/framework/src/android/os/storage/StorageManager.java (tools/build-framework.sh).
// It differs in the methods that list the storage volumes the old way -- getVolumeList, getVolumePaths, getVolumeState, the
// static getVolumeList(userId, flags) -- which were generated signatures that answered null, and in UUID_DEFAULT and
// getUuidForPath, which now are Android's.
//
// Why. getVolumeList and its kin are hidden on Android and every file manager written before Android 7 reaches them by
// reflection, since getStorageVolumes did not exist then; many still do. Apktool M's file list (its drawer) is one: with
// null for an answer it had no storage to show. There is one volume, the shared storage at Environment.
// getExternalStorageDirectory(); StorageVolume, which the original already has, describes it. UUID_DEFAULT is the constant
// Android gives for "the internal storage and the emulated storage on it", which apps hand to StorageStatsManager.
//
// getVolumes, getDisks and getWritablePrivateVolumes (hidden as well) were generated too, lists that were always empty, and
// android.os.storage.VolumeInfo and DiskInfo were missing. Files by Google reads getVolumes by reflection to find an SD card and
// a USB drive, and a failure there is its "Unable to obtain StorageManager volumes". They answer now what Android answers
// on a phone without a removable medium: the private volume at /data and the emulated one, "emulated;0", whose folder of
// the user is the same shared storage; no disks.
// Everything else is the original's, unchanged.
// It differs in from(Context), Android's hidden way to the storage manager: the context's, as Android's says, where it said null. Android's
// own Settings (AOSP 9, which Megler's package carries) asks it so: Storage asks it for the volumes, and ended on the null.
package android.os.storage;
public class StorageManager {
    public static final String ACTION_MANAGE_STORAGE = "android.os.storage.action.MANAGE_STORAGE";
    public java.util.List<StorageVolume> getStorageVolumes() { java.util.ArrayList<StorageVolume> l = new java.util.ArrayList<>(); l.add(getPrimaryStorageVolume()); return l; }
    public StorageVolume getPrimaryStorageVolume() { return new StorageVolume(); }
    public StorageVolume getStorageVolume(java.io.File f) { return new StorageVolume(); }
    public boolean isEncrypted(java.io.File f) { return false; }
    public long getAllocatableBytes(java.util.UUID u) { return new java.io.File(megler.Native.dataDir()).getUsableSpace(); }
    public java.util.UUID getUuidForPath(java.io.File f) { return UUID_DEFAULT; }
    /* (Nothing is set aside, as on Android: room that others' caches take is made there, which is not here.) */
    public void allocateBytes(java.util.UUID u, long n) throws java.io.IOException {
        final long may = getAllocatableBytes(u);
        if (n > may) throw new java.io.IOException("Failed to allocate " + n + " because only " + may + " allocatable");
    }
    public boolean isCacheBehaviorGroup(java.io.File f) { return false; }
    /**
     * The volumes as the storage daemon has them (hidden): the phone's private storage and the emulated storage on it, mounted,
     * on no disk. The emulated one is the volume getStorageVolumes describes: the same id, and its folder of the user
     * (VolumeInfo.getPathForUser) is that volume's path. New objects at each call, as Android's come out of a parcel.
     */
    public java.util.List<VolumeInfo> getVolumes() {
        java.util.ArrayList<VolumeInfo> l = new java.util.ArrayList<>();
        VolumeInfo internal = new VolumeInfo(VolumeInfo.ID_PRIVATE_INTERNAL, VolumeInfo.TYPE_PRIVATE, null, null);
        internal.state = VolumeInfo.STATE_MOUNTED;
        internal.path = android.os.Environment.getDataDirectory().getAbsolutePath();
        l.add(internal);
        StorageVolume shared = getPrimaryStorageVolume();
        VolumeInfo emulated = new VolumeInfo(shared.getId(), VolumeInfo.TYPE_EMULATED, null, null);
        emulated.mountFlags = VolumeInfo.MOUNT_FLAG_PRIMARY | VolumeInfo.MOUNT_FLAG_VISIBLE_FOR_READ | VolumeInfo.MOUNT_FLAG_VISIBLE_FOR_WRITE;
        emulated.mountUserId = android.os.UserHandle.myUserId();
        emulated.state = VolumeInfo.STATE_MOUNTED;
        /* (the volume is the folder above the users' folders; the files have no second place below /data/media here) */
        emulated.path = shared.getDirectory().getParent();
        emulated.internalPath = emulated.path;
        l.add(emulated);
        return l;
    }
    /** The removable media (hidden): none. */
    public java.util.List<DiskInfo> getDisks() { return new java.util.ArrayList<>(); }
    public VolumeInfo findVolumeById(String id) {
        for (VolumeInfo v : getVolumes()) if (v.id.equals(id)) return v;
        return null;
    }
    public VolumeInfo findVolumeByUuid(String fsUuid) {
        for (VolumeInfo v : getVolumes()) if (fsUuid != null ? fsUuid.equals(v.fsUuid) : v.fsUuid == null) return v;
        return null;
    }
    public DiskInfo findDiskById(String id) { return null; }
    /** The private volumes an app could be moved to (hidden): the phone's own. */
    public java.util.List<VolumeInfo> getWritablePrivateVolumes() {
        java.util.ArrayList<VolumeInfo> l = new java.util.ArrayList<>();
        for (VolumeInfo v : getVolumes()) if (v.type == VolumeInfo.TYPE_PRIVATE && v.isMountedWritable()) l.add(v);
        return l;
    }
    /** A volume's name for a person (hidden): its own, else its disk's. */
    public String getBestVolumeDescription(VolumeInfo vol) {
        if (vol == null) return null;
        String d = vol.getDescription();
        return d != null || vol.disk == null ? d : vol.disk.getDescription();
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public StorageManager() {}
    private java.util.HashMap<String, Object> meglerFill; /* made at the first set (megler.Fill) */
    public static final java.lang.String ACTION_CLEAR_APP_CACHE = "android.os.storage.action.CLEAR_APP_CACHE";
    public static final int APP_IO_BLOCKED_REASON_TRANSCODING = 1;
    public static final int APP_IO_BLOCKED_REASON_UNKNOWN = 0;
    public static final java.lang.String CACHE_RESERVE_PERCENT_HIGH_KEY = "cache_reserve_percent_high";
    public static final java.lang.String CACHE_RESERVE_PERCENT_LOW_KEY = "cache_reserve_percent_low";
    public static final int CRYPT_TYPE_DEFAULT = 1;
    public static final int CRYPT_TYPE_PASSWORD = 0;
    public static final int DEBUG_ADOPTABLE_FORCE_OFF = 2;
    public static final int DEBUG_ADOPTABLE_FORCE_ON = 1;
    public static final int DEBUG_SDCARDFS_FORCE_OFF = 8;
    public static final int DEBUG_SDCARDFS_FORCE_ON = 4;
    public static final int DEBUG_VIRTUAL_DISK = 16;
    public static final int DEFAULT_CACHE_RESERVE_PERCENT_HIGH = 10;
    public static final int DEFAULT_CACHE_RESERVE_PERCENT_LOW = 2;
    public static final int DEFAULT_STORAGE_THRESHOLD_PERCENT_HIGH = 20;
    public static final int DEFAULT_STORAGE_THRESHOLD_PERCENT_LOW = 5;
    public static final int ENCRYPTION_STATE_NONE = 1;
    public static final java.lang.String EXTRA_REQUESTED_BYTES = "android.os.storage.extra.REQUESTED_BYTES";
    public static final java.lang.String EXTRA_UUID = "android.os.storage.extra.UUID";
    public static final int FLAG_ALLOCATE_AGGRESSIVE = 1;
    public static final int FLAG_ALLOCATE_CACHE_ONLY = 16;
    public static final int FLAG_ALLOCATE_DEFY_ALL_RESERVED = 2;
    public static final int FLAG_ALLOCATE_DEFY_HALF_RESERVED = 4;
    public static final int FLAG_ALLOCATE_NON_CACHE_ONLY = 8;
    public static final int FLAG_FOR_WRITE = 256;
    public static final int FLAG_INCLUDE_INVISIBLE = 1024;
    public static final int FLAG_INCLUDE_RECENT = 2048;
    public static final int FLAG_INCLUDE_SHARED_PROFILE = 4096;
    public static final int FLAG_REAL_STATE = 512;
    public static final int FLAG_STORAGE_CE = 2;
    public static final int FLAG_STORAGE_DE = 1;
    public static final int FLAG_STORAGE_EXTERNAL = 4;
    public static final int FLAG_STORAGE_SDK = 8;
    public static final int FSTRIM_FLAG_DEEP = 1;
    public static final int MOUNT_MODE_EXTERNAL_ANDROID_WRITABLE = 4;
    public static final int MOUNT_MODE_EXTERNAL_DEFAULT = 1;
    public static final int MOUNT_MODE_EXTERNAL_INSTALLER = 2;
    public static final int MOUNT_MODE_EXTERNAL_NONE = 0;
    public static final int MOUNT_MODE_EXTERNAL_PASS_THROUGH = 3;
    public static final int PROJECT_ID_EXT_DEFAULT = 1000;
    public static final int PROJECT_ID_EXT_MEDIA_AUDIO = 1001;
    public static final int PROJECT_ID_EXT_MEDIA_IMAGE = 1003;
    public static final int PROJECT_ID_EXT_MEDIA_VIDEO = 1002;
    public static final java.lang.String PROP_ADOPTABLE = "persist.sys.adoptable";
    public static final java.lang.String PROP_FORCED_SCOPED_STORAGE_WHITELIST = "forced_scoped_storage_whitelist";
    public static final java.lang.String PROP_HAS_ADOPTABLE = "vold.has_adoptable";
    public static final java.lang.String PROP_HAS_RESERVED = "vold.has_reserved";
    public static final java.lang.String PROP_PRIMARY_PHYSICAL = "ro.vold.primary_physical";
    public static final java.lang.String PROP_SDCARDFS = "persist.sys.sdcardfs";
    public static final java.lang.String PROP_VIRTUAL_DISK = "persist.sys.virtual_disk";
    public static final int QUOTA_TYPE_MEDIA_AUDIO = 2;
    public static final int QUOTA_TYPE_MEDIA_IMAGE = 1;
    public static final int QUOTA_TYPE_MEDIA_NONE = 0;
    public static final int QUOTA_TYPE_MEDIA_VIDEO = 3;
    public static final java.lang.String STORAGE_THRESHOLD_PERCENT_HIGH_KEY = "storage_threshold_percent_high";
    public static final java.util.UUID UUID_DEFAULT = java.util.UUID.fromString("41217664-9172-527a-b3d5-edabb50a7d69");
    public static final java.lang.String UUID_PRIMARY_PHYSICAL = "primary_physical";
    public static final java.util.UUID UUID_PRIMARY_PHYSICAL_ = java.util.UUID .fromString("0f95a519-dae7-5abf-9519-fbd6209e05fd");
    public static final java.util.UUID UUID_SYSTEM_ = java.util.UUID .fromString("5d258386-e60d-59e3-826d-0089cdd42cc0");
    public static java.lang.String UUID_PRIVATE_INTERNAL;
    public static final java.lang.String UUID_SYSTEM = "system";
    public StorageManager(android.content.Context p0, android.os.Looper p1) { this(); }
    public static boolean checkPermissionAndAppOp(android.content.Context p0, boolean p1, int p2, int p3, java.lang.String p4, java.lang.String p5, java.lang.String p6, int p7) { return false; }
    public static boolean checkPermissionAndCheckOp(android.content.Context p0, boolean p1, int p2, int p3, java.lang.String p4, java.lang.String p5, int p6) { return false; }
    public static java.lang.String convert(java.util.UUID p0) { return null; }
    public static java.util.UUID convert(java.lang.String p0) { return null; }
    public static android.os.storage.StorageManager from(android.content.Context p0) {
        return (android.os.storage.StorageManager) p0.getSystemService(android.content.Context.STORAGE_SERVICE);
    }
    public static android.util.Pair getPrimaryStoragePathAndSize() { return null; }
    public static android.os.storage.StorageVolume getPrimaryVolume(android.os.storage.StorageVolume[] p0) { return null; }
    public static android.os.storage.StorageVolume getStorageVolume(java.io.File p0, int p1) { return null; }
    public static android.os.storage.StorageVolume[] getVolumeList(int p0, int p1) { return new StorageVolume[] { new StorageVolume() }; }
    public static boolean hasAdoptable() { return false; }
    public static boolean hasIsolatedStorage() { return false; }
    public static void invalidateVolumeListCache() {}
    public static boolean isCeStorageUnlocked(int p0) { return false; }
    public static boolean isEncrypted() { return false; }
    public static boolean isFileEncrypted() { return false; }
    public static java.io.File maybeTranslateEmulatedPathToInternal(java.io.File p0) { return null; }
    public void allocateBytes(java.io.FileDescriptor p0, long p1) {}
    public void allocateBytes(java.io.FileDescriptor p0, long p1, int p2) {}
    public void allocateBytes(java.util.UUID u, long n, int flags) throws java.io.IOException { allocateBytes(u, n); }
    public long benchmark(java.lang.String p0) { return 0L; }
    public boolean checkPermissionReadImages(boolean p0, int p1, int p2, java.lang.String p3, java.lang.String p4) { return false; }
    public long computeStorageCacheBytes(java.io.File p0) { return 0L; }
    public void disableUsbMassStorage() {}
    public void enableUsbMassStorage() {}
    public java.io.File findPathForUuid(java.lang.String p0) { return null; }
    public void fixupAppDir(java.io.File p0) {}
    public void forgetVolume(java.lang.String p0) {}
    public void format(java.lang.String p0) {}
    public long getAllocatableBytes(java.util.UUID u, int flags) { return getAllocatableBytes(u); }
    /* How large an app's cache may grow: some make theirs so large, and 0 was none. Android shares out what is there by how much each app is used; 64 MB
       is its least. */
    public long getCacheQuotaBytes(java.util.UUID u) { return Math.max(64L << 20, Math.min(512L << 20, getAllocatableBytes(u) / 20)); }
    public long getCacheSizeBytes(java.util.UUID u) { return megler.StorageUse.cacheBytes(); }
    public java.lang.String getCloudMediaProvider() { return (java.lang.String) megler.Fill.get(meglerFill, "CloudMediaProvider"); }
    public int getExternalStorageMountMode(int p0, java.lang.String p1) { return 0; }
    public long getInternalStorageBlockDeviceSize() { return 0L; }
    public int getInternalStorageRemainingLifetime() { return 0; }
    public android.app.PendingIntent getManageSpaceActivityIntent(java.lang.String p0, int p1) { return null; }
    public java.lang.String getMountedObbPath(java.lang.String p0) { return null; }
    public long getPrimaryStorageSize() { return 0L; }
    public java.lang.String getPrimaryStorageUuid() { return null; }
    public android.os.storage.StorageVolume getPrimaryVolume() { return null; }
    public int getProxyFileDescriptorMountPointId() { return 0; }
    public java.util.List getRecentStorageVolumes() { return new java.util.ArrayList(); }
    public long getStorageBytesUntilLow(java.io.File p0) { return 0L; }
    public long getStorageCacheBytes(java.io.File p0, int p1) { return 0L; }
    public long getStorageFullBytes(java.io.File p0) { return 0L; }
    public long getStorageLowBytes(java.io.File p0) { return 0L; }
    /** The volume a MediaStore item is on: the phone's one; an IllegalArgumentException for the address of anything else, as Android's. */
    public android.os.storage.StorageVolume getStorageVolume(android.net.Uri uri) {
        final String volume = android.provider.MediaStore.getVolumeName(uri);
        if (!volume.equals("external") && !volume.equals("external_primary")) throw new IllegalStateException("Unknown volume for " + uri);
        return getPrimaryStorageVolume();
    }
    public java.util.List getStorageVolumesIncludingSharedProfiles() { return new java.util.ArrayList(); }
    public android.os.storage.StorageVolume[] getVolumeList() { return new StorageVolume[] { getPrimaryStorageVolume() }; }
    public java.lang.String[] getVolumePaths() { return new String[] { megler.Native.externalDir() }; }
    public java.util.List getVolumeRecords() { return new java.util.ArrayList(); }
    /** "mounted" for the one volume, by any of the names its mount point has; "unknown" for a path that is no volume, as Android says. */
    public java.lang.String getVolumeState(java.lang.String p0) {
        if (p0 == null) return "unknown";
        while (p0.length() > 1 && p0.endsWith("/")) p0 = p0.substring(0, p0.length() - 1);
        return p0.equals(megler.Native.externalDir()) || p0.equals("/sdcard") || p0.equals("/mnt/sdcard") || p0.equals("/storage/self/primary") || p0.equals("/storage/emulated/0")
                ? "mounted" : "unknown";
    }
    public boolean isAllocationSupported(java.io.FileDescriptor p0) { return false; }
    public boolean isAppIoBlocked(java.util.UUID p0, int p1, int p2, int p3) { return false; }
    public boolean isCacheBehaviorTombstone(java.io.File p0) { return false; }
    public boolean isCheckpointSupported() { return false; }
    public boolean isObbMounted(java.lang.String p0) { return false; }
    public boolean isUsbMassStorageConnected() { return false; }
    public boolean isUsbMassStorageEnabled() { return false; }
    public void lockCeStorage(int p0) {}
    public void mkdirs(java.io.File p0) {}
    public void mount(java.lang.String p0) {}
    public boolean mountObb(java.lang.String p0, java.lang.String p1, android.os.storage.OnObbStateChangeListener p2) { return false; }
    public void notifyAppIoBlocked(java.util.UUID p0, int p1, int p2, int p3) {}
    public void notifyAppIoResumed(java.util.UUID p0, int p1, int p2, int p3) {}
    public android.os.ParcelFileDescriptor openProxyFileDescriptor(int p0, android.os.ProxyFileDescriptorCallback p1) { return null; }
    public android.os.ParcelFileDescriptor openProxyFileDescriptor(int p0, android.os.ProxyFileDescriptorCallback p1, android.os.Handler p2) { return null; }
    public android.os.ParcelFileDescriptor openProxyFileDescriptor(int p0, android.os.ProxyFileDescriptorCallback p1, android.os.Handler p2, java.util.concurrent.ThreadFactory p3) { return null; }
    public void partitionMixed(java.lang.String p0, int p1) {}
    public void partitionPrivate(java.lang.String p0) {}
    public void partitionPublic(java.lang.String p0) {}
    public void registerStorageVolumeCallback(java.util.concurrent.Executor p0, android.os.storage.StorageManager.StorageVolumeCallback p1) {}
    public void setCacheBehaviorGroup(java.io.File p0, boolean p1) {}
    public void setCacheBehaviorTombstone(java.io.File p0, boolean p1) {}
    public void setCloudMediaProvider(java.lang.String p0) { meglerFill = megler.Fill.put(meglerFill, "CloudMediaProvider", p0); }
    public void setVolumeInited(java.lang.String p0, boolean p1) {}
    public void setVolumeNickname(java.lang.String p0, java.lang.String p1) {}
    public void setVolumeSnoozed(java.lang.String p0, boolean p1) {}
    public java.io.File translateAppToSystem(java.io.File p0, int p1, int p2) { return null; }
    public java.io.File translateSystemToApp(java.io.File p0, int p1, int p2) { return null; }
    public void unmount(java.lang.String p0) {}
    public boolean unmountObb(java.lang.String p0, boolean p1, android.os.storage.OnObbStateChangeListener p2) { return false; }
    public void unregisterStorageVolumeCallback(android.os.storage.StorageManager.StorageVolumeCallback p0) {}
    public void updateExternalStorageFileQuotaType(java.io.File p0, int p1) {}
    public void wipeAdoptableDisks() {}
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class StorageVolumeCallback {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public StorageVolumeCallback() {}
        public void onStateChanged(android.os.storage.StorageVolume p0) {}
    }
    // ---- end of generated nested classes
}

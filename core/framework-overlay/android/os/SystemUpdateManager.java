package android.os;

/**
 * Android's hidden SystemUpdateManager: what the phone's updater has told of an update of the system. There is no updater here, and Android answers then that nothing is known of one, in a
 * bundle; null came from the service nobody is behind, and Android's Settings ended at each opening of "System", whose line about updates asks for the bundle's status (site report 419).
 */
public class SystemUpdateManager {
    public static final String KEY_STATUS = "status";
    public static final String KEY_IS_SECURITY_UPDATE = "is_security_update";
    public static final String KEY_TARGET_BUILD_FINGERPRINT = "target_build_fingerprint";
    public static final String KEY_TARGET_SECURITY_PATCH_LEVEL = "target_security_patch_level";
    public static final String KEY_TITLE = "title";
    public static final int STATUS_UNKNOWN = 0;
    public static final int STATUS_IDLE = 1;
    public static final int STATUS_WAITING_DOWNLOAD = 2;
    public static final int STATUS_IN_PROGRESS = 3;
    public static final int STATUS_WAITING_INSTALL = 4;
    public static final int STATUS_WAITING_REBOOT = 5;

    public SystemUpdateManager() {}

    public Bundle retrieveSystemUpdateInfo() {
        final Bundle b = new Bundle();
        b.putInt(KEY_STATUS, STATUS_UNKNOWN);
        return b;
    }
    /** Android's, for the updater alone (RECOVERY). */
    public void updateSystemUpdateInfo(PersistableBundle infoBundle) {
        throw new SecurityException("Neither user " + Process.myUid() + " nor current process has android.permission.RECOVERY.");
    }
}

package android.app.backup;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

/**
 * Where a phone's backup manager sends its backups, as Android's system API has it. Megler has no backup manager, and nothing
 * here calls one: the class is here to be extended. Google Play services' own transport is a subclass, which their backup
 * module loads in every app they run beside, at each change of the accounts (AccountChangedIntentOperation): without this it
 * ended there on NoClassDefFoundError (HP Elite x3, 0.1.0.972 and 974). What a transport that overrides nothing answers is
 * what Android's does.
 */
public class BackupTransport {
    public static final int TRANSPORT_OK = 0;
    public static final int NO_MORE_DATA = -1;
    public static final int TRANSPORT_ERROR = -1000;
    public static final int TRANSPORT_NOT_INITIALIZED = -1001;
    public static final int TRANSPORT_PACKAGE_REJECTED = -1002;
    public static final int AGENT_ERROR = -1003;
    public static final int AGENT_UNKNOWN = -1004;
    public static final int TRANSPORT_QUOTA_EXCEEDED = -1005;
    public static final int TRANSPORT_NON_INCREMENTAL_BACKUP_REQUIRED = -1006;

    public static final int FLAG_USER_INITIATED = 1;
    public static final int FLAG_INCREMENTAL = 1 << 1;
    public static final int FLAG_NON_INCREMENTAL = 1 << 2;
    public static final int FLAG_DATA_NOT_CHANGED = 1 << 3;
    public static final int FLAG_SKIP_RESTORE_FOR_LAUNCHED_APPS = 1 << 4;

    public static final String EXTRA_TRANSPORT_REGISTRATION = "android.app.backup.extra.TRANSPORT_REGISTRATION";

    private final Binder mBinder = new Binder();

    public BackupTransport() { mBinder.attachInterface(null, "com.android.internal.backup.IBackupTransport"); }

    public IBinder getBinder() { return mBinder; }

    public String name() { throw new UnsupportedOperationException("Transport name() not implemented"); }
    public Intent configurationIntent() { return null; }
    public String currentDestinationString() { throw new UnsupportedOperationException("Transport currentDestinationString() not implemented"); }
    public Intent dataManagementIntent() { return null; }
    @Deprecated
    public String dataManagementLabel() { throw new UnsupportedOperationException("Transport dataManagementLabel() not implemented"); }
    public CharSequence dataManagementIntentLabel() { return dataManagementLabel(); }
    public String transportDirName() { throw new UnsupportedOperationException("Transport transportDirName() not implemented"); }

    public int initializeDevice() { return TRANSPORT_ERROR; }
    public int clearBackupData(PackageInfo packageInfo) { return TRANSPORT_ERROR; }
    public int finishBackup() { return TRANSPORT_ERROR; }
    public long requestBackupTime() { return 0; }
    public int performBackup(PackageInfo packageInfo, ParcelFileDescriptor inFd, int flags) { return performBackup(packageInfo, inFd); }
    public int performBackup(PackageInfo packageInfo, ParcelFileDescriptor inFd) { return TRANSPORT_ERROR; }

    public RestoreSet[] getAvailableRestoreSets() { return null; }
    public long getCurrentRestoreSet() { return 0; }
    public int startRestore(long token, PackageInfo[] packages) { return TRANSPORT_ERROR; }
    public RestoreDescription nextRestorePackage() { return null; }
    public int getRestoreData(ParcelFileDescriptor outFd) { return TRANSPORT_ERROR; }
    public void finishRestore() { throw new UnsupportedOperationException("Transport finishRestore() not implemented"); }

    public long requestFullBackupTime() { return 0; }
    public int performFullBackup(PackageInfo targetPackage, ParcelFileDescriptor socket, int flags) { return performFullBackup(targetPackage, socket); }
    public int performFullBackup(PackageInfo targetPackage, ParcelFileDescriptor socket) { return TRANSPORT_PACKAGE_REJECTED; }
    public int checkFullBackupSize(long size) { return TRANSPORT_OK; }
    public int sendBackupData(int numBytes) { return TRANSPORT_ERROR; }
    public void cancelFullBackup() { throw new UnsupportedOperationException("Transport cancelFullBackup() not implemented"); }
    public boolean isAppEligibleForBackup(PackageInfo targetPackage, boolean isFullBackup) { return true; }
    public long getBackupQuota(String packageName, boolean isFullBackup) { return Long.MAX_VALUE; }
    public int getNextFullRestoreDataChunk(ParcelFileDescriptor socket) { return 0; }
    public int abortFullRestore() { return TRANSPORT_OK; }
    public int getTransportFlags() { return 0; }
    public BackupManagerMonitor getBackupManagerMonitor() { return null; }
}

package android.os;

/**
 * The client of the daemon that updates an Android phone's system into its other slot, as the system API has it. The system
 * under Megler is Windows, which updates itself: one is refused here as Android refuses it on a phone that has no such daemon.
 */
public class UpdateEngine {
    public static final class ErrorCodeConstants {
        public static final int SUCCESS = 0;
        public static final int ERROR = 1;
        public static final int FILESYSTEM_COPIER_ERROR = 4;
        public static final int POST_INSTALL_RUNNER_ERROR = 5;
        public static final int PAYLOAD_MISMATCHED_TYPE_ERROR = 6;
        public static final int INSTALL_DEVICE_OPEN_ERROR = 7;
        public static final int KERNEL_DEVICE_OPEN_ERROR = 8;
        public static final int DOWNLOAD_TRANSFER_ERROR = 9;
        public static final int PAYLOAD_HASH_MISMATCH_ERROR = 10;
        public static final int PAYLOAD_SIZE_MISMATCH_ERROR = 11;
        public static final int DOWNLOAD_PAYLOAD_VERIFICATION_ERROR = 12;
        public static final int PAYLOAD_TIMESTAMP_ERROR = 51;
        public static final int UPDATED_BUT_NOT_ACTIVE = 52;
        public static final int NOT_ENOUGH_SPACE = 60;
        public static final int DEVICE_CORRUPTED = 61;
        public ErrorCodeConstants() {}
    }

    public static final class UpdateStatusConstants {
        public static final int IDLE = 0;
        public static final int CHECKING_FOR_UPDATE = 1;
        public static final int UPDATE_AVAILABLE = 2;
        public static final int DOWNLOADING = 3;
        public static final int VERIFYING = 4;
        public static final int FINALIZING = 5;
        public static final int UPDATED_NEED_REBOOT = 6;
        public static final int REPORTING_ERROR_EVENT = 7;
        public static final int ATTEMPTING_ROLLBACK = 8;
        public static final int DISABLED = 9;
        public UpdateStatusConstants() {}
    }

    public static final class AllocateSpaceResult {
        private AllocateSpaceResult() {}
        public int getErrorCode() { return ErrorCodeConstants.ERROR; }
        public long getFreeSpaceRequired() { return 0; }
    }

    public UpdateEngine() { throw new IllegalStateException("Failed to find update_engine"); }

    // (No object of this class is ever made: the methods are here to be named.)
    public boolean bind(UpdateEngineCallback callback, Handler handler) { return false; }
    public boolean bind(UpdateEngineCallback callback) { return false; }
    public boolean unbind() { return true; }
    public void applyPayload(String url, long offset, long size, String[] headerKeyValuePairs) {}
    public void applyPayload(android.content.res.AssetFileDescriptor assetFd, String[] headerKeyValuePairs) {}
    public void cancel() {}
    public void suspend() {}
    public void resume() {}
    public void resetStatus() {}
    public void setShouldSwitchSlotOnReboot(String payloadMetadataFilename) {}
    public void resetShouldSwitchSlotOnReboot() {}
    public boolean verifyPayloadMetadata(String payloadMetadataFilename) { return false; }
    public AllocateSpaceResult allocateSpace(String payloadMetadataFilename, String[] headerKeyValuePairs) { return new AllocateSpaceResult(); }
    public int cleanupAppliedPayload() { return ErrorCodeConstants.ERROR; }
}

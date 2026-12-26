package android.service.voice;

import android.content.Intent;
import android.media.AudioFormat;
import android.os.Binder;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.os.SharedMemory;

/**
 * The isolated service of the phone's assistant that listens for its hotword, as Android's system API has it. Nothing binds
 * one here -- no app is the phone's assistant -- and the class is here to be extended: Google's app goes over the classes
 * of its services as its account service starts, and its own detector was not to be loaded without this one (HP Elite x3,
 * 0.1.0.974).
 */
public abstract class HotwordDetectionService extends android.app.Service {
    public static final String SERVICE_INTERFACE = "android.service.voice.HotwordDetectionService";
    public static final int INITIALIZATION_STATUS_SUCCESS = 0;
    public static final int INITIALIZATION_STATUS_UNKNOWN = 100;
    public static final int AUDIO_SOURCE_MICROPHONE = 1;
    public static final int AUDIO_SOURCE_EXTERNAL = 2;

    private final Binder mBinder = new Binder();

    public static int getMaxCustomInitializationStatus() { return 2; }

    @Override
    public final IBinder onBind(Intent intent) { return SERVICE_INTERFACE.equals(intent.getAction()) ? mBinder : null; }

    public void onDetect(Callback callback) { throw new UnsupportedOperationException(); }
    public void onDetect(ParcelFileDescriptor audioStream, AudioFormat audioFormat, PersistableBundle options, Callback callback) { throw new UnsupportedOperationException(); }
    public void onUpdateState(PersistableBundle options, SharedMemory sharedMemory, long callbackTimeoutMillis, java.util.function.IntConsumer statusCallback) {}
    public void onStopDetection() {}

    /** What a detector says of what it heard. */
    public static final class Callback {
        private Callback() {}
    }
}

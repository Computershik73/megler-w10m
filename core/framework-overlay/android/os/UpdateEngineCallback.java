package android.os;

/**
 * Told how an update of the system goes on, as Android's system API has it (UpdateEngine). Google Play services' system
 * update module loads a subclass whenever an app is installed: without the class it ended there on NoClassDefFoundError.
 */
public abstract class UpdateEngineCallback {
    public abstract void onStatusUpdate(int status, float percent);
    public abstract void onPayloadApplicationComplete(int errorCode);
}

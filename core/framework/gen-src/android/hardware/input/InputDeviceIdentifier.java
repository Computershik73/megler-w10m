package android.hardware.input;

/**
 * An empty stand-in of the platform's own (as tools/compat/genstubs.py makes them), for its name alone: members of Android 9's hidden API that
 * tools/compat/platform-members.py wrote for Android's Settings have it in their signatures, and an app's getDeclaredMethods over such a class ended in
 * NoClassDefFoundError while nobody had it. Android's Settings gets Android 9's own in its place (platform-framework*.dex, mg_dvm_fill_empty_interfaces).
 */
public abstract class InputDeviceIdentifier {
    protected InputDeviceIdentifier() {}
}

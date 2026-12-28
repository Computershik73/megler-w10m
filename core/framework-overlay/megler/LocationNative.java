// Megler: new in the overlay. The phone's location over the shell's megler_location_host (core/include/megler.h), answered by
// core/src/drivers/mg_java_location.c; megler/LocationService.java is what calls it.
package megler;

public final class LocationNative {
    /* What access() answers: MEGLER_LOCATION_* in megler.h. */
    public static final int NONE = 0, ON = 1, OFF = 2, DENIED = 3, UNKNOWN = 4;
    /* last()'s source, at index 9: MEGLER_LOCATION_SATELLITES, _NETWORK, _SET_BY_HAND. */
    public static final int SATELLITES = 0, NETWORK = 1, SET_BY_HAND = 2;
    /* last()'s has, at index 8. */
    public static final int HAS_ALTITUDE = 1, HAS_ALTITUDE_ACCURACY = 2, HAS_SPEED = 4, HAS_BEARING = 8;

    private LocationNative() {}

    /** Whether the app may have the location; with `ask`, Windows asks the user first if it has not (this thread waits). */
    public static native int access(boolean ask);
    /** Whether the phone has a location to find at all, let or not: what its features say (PackageManager), Windows not asked for it. */
    public static native boolean there();
    /** The phone's location followed, a fix every intervalMs or so, until stop(). */
    public static native boolean start(int intervalMs);
    public static native void stop();
    /** The newest fix: {latitude, longitude, altitude, accuracy, altitude accuracy, speed, bearing, time ms, has, source}; null for none. */
    public static native double[] last();
}

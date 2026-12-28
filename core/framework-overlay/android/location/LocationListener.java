// Overlay of core/framework/gen-src/android/location/LocationListener.java, whose method for several places at once did nothing: Android's own hands each
// to the other, and the location service calls that one. An app that has it takes them all together.
package android.location;

import android.os.Bundle;

import java.util.List;

public interface LocationListener {
    void onLocationChanged(Location location);
    default void onLocationChanged(List<Location> locations) { for (int i = 0, n = locations.size(); i < n; i++) onLocationChanged(locations.get(i)); }
    default void onFlushComplete(int requestCode) {}
    @Deprecated default void onStatusChanged(String provider, int status, Bundle extras) {}
    default void onProviderEnabled(String provider) {}
    default void onProviderDisabled(String provider) {}
}

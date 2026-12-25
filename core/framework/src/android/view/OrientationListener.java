package android.view;

import android.content.Context;
import android.hardware.SensorManager;

/** OrientationEventListener as it was called before. */
@Deprecated
public abstract class OrientationListener implements android.hardware.SensorListener {
    public static final int ORIENTATION_UNKNOWN = OrientationEventListener.ORIENTATION_UNKNOWN;
    private final OrientationEventListener mHears;
    public OrientationListener(Context context) { this(context, SensorManager.SENSOR_DELAY_NORMAL); }
    public OrientationListener(Context context, int rate) {
        mHears = new OrientationEventListener(context, rate) {
            @Override void meglerHeard(float[] values) { OrientationListener.this.onSensorChanged(SensorManager.SENSOR_ACCELEROMETER, values); }
            @Override public void onOrientationChanged(int orientation) { OrientationListener.this.onOrientationChanged(orientation); }
        };
    }
    public void enable() { mHears.enable(); }
    public void disable() { mHears.disable(); }
    public void onAccuracyChanged(int sensor, int accuracy) {}
    public void onSensorChanged(int sensor, float[] values) {}
    public abstract void onOrientationChanged(int orientation);
}

package android.view;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.util.Log;

/** How the phone is held, in degrees from upright, clockwise: told by the accelerometer as it changes. */
public abstract class OrientationEventListener {
    public static final int ORIENTATION_UNKNOWN = -1;
    private static final String TAG = "OrientationEventListener";
    private final SensorManager mSensors;
    private final Sensor mSensor;
    private final int mRate;
    private boolean mEnabled;
    private int mOrientation = ORIENTATION_UNKNOWN;
    private final SensorEventListener mHears = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            final float x = -e.values[0], y = -e.values[1], z = -e.values[2];
            int degrees = ORIENTATION_UNKNOWN;
            /* (Lying nearly flat it is held no way.) */
            if ((x * x + y * y) * 4 >= z * z) degrees = ((90 - Math.round((float) Math.atan2(-y, x) * 57.29577957855f)) % 360 + 360) % 360;
            meglerHeard(e.values);
            if (degrees != mOrientation) { mOrientation = degrees; onOrientationChanged(degrees); }
        }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    };

    public OrientationEventListener(Context context) { this(context, SensorManager.SENSOR_DELAY_NORMAL); }
    public OrientationEventListener(Context context, int rate) {
        mSensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        mRate = rate;
        mSensor = mSensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
    }
    /** (For OrientationListener, which hands the readings on.) */
    void meglerHeard(float[] values) {}
    public void enable() {
        if (mSensor == null) { Log.w(TAG, "Cannot detect sensors. Not enabled"); return; }
        if (!mEnabled) { mSensors.registerListener(mHears, mSensor, mRate); mEnabled = true; }
    }
    public void disable() {
        if (mSensor == null) { Log.w(TAG, "Cannot detect sensors. Invalid disable"); return; }
        if (mEnabled) { mSensors.unregisterListener(mHears); mEnabled = false; }
    }
    public boolean canDetectOrientation() { return mSensor != null; }
    public abstract void onOrientationChanged(int orientation);
}

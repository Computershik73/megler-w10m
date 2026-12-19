package android.view;
public final class InputDevice {
    public static final int SOURCE_CLASS_BUTTON = 1, SOURCE_CLASS_POINTER = 2, SOURCE_CLASS_JOYSTICK = 16, SOURCE_KEYBOARD = 0x101, SOURCE_DPAD = 0x201,
        SOURCE_GAMEPAD = 0x401, SOURCE_TOUCHSCREEN = 0x1002, SOURCE_MOUSE = 0x2002, SOURCE_STYLUS = 0x4002, SOURCE_TOUCHPAD = 0x100008,
        SOURCE_JOYSTICK = 0x1000010, SOURCE_ANY = 0xffffff00, KEYBOARD_TYPE_NONE = 0, KEYBOARD_TYPE_ALPHABETIC = 2;
    private final int id;
    private InputDevice(int id) { this.id = id; }
    public static final int MEGLER_GAMEPAD_ID = 2;
    public static final int[] MEGLER_GAMEPAD_AXES = { MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
            MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y };
    static int meglerGamepadAxis(int axis) {
        if (axis == MotionEvent.AXIS_BRAKE) return MotionEvent.AXIS_LTRIGGER;
        if (axis == MotionEvent.AXIS_GAS) return MotionEvent.AXIS_RTRIGGER;
        return axis;
    }
    private boolean gamepad() { return id == MEGLER_GAMEPAD_ID; }
    public static InputDevice getDevice(int id) {
        if (id == 1 || (id == MEGLER_GAMEPAD_ID && megler.Native.gamepadConnected())) return new InputDevice(id);
        return null;
    }
    public static int[] getDeviceIds() { return megler.Native.gamepadConnected() ? new int[] { 1, MEGLER_GAMEPAD_ID } : new int[] { 1 }; }
    public int getId() { return id; }
    public String getName() { return gamepad() ? "Xbox Controller" : "touchscreen"; }
    public String getDescriptor() { return gamepad() ? "megler-xbox-gamepad" : "megler-touch"; }
    public int getSources() {
        if (!gamepad()) return SOURCE_TOUCHSCREEN;
        megler.Native.requestGamepad();
        return SOURCE_GAMEPAD | SOURCE_JOYSTICK | SOURCE_DPAD;
    }
    public int getKeyboardType() { return KEYBOARD_TYPE_NONE; }
    public boolean isVirtual() { return false; }
    public boolean isExternal() { return gamepad(); }
    public int getVendorId() { return 0; }
    public int getProductId() { return 0; }
    /** The touch screen's ranges (the screen's pixels), as a phone's touch screen reports them. */
    public java.util.List<MotionRange> getMotionRanges() {
        java.util.ArrayList<MotionRange> ranges = new java.util.ArrayList<>();
        int[] axes = gamepad() ? MEGLER_GAMEPAD_AXES : new int[] { MotionEvent.AXIS_X, MotionEvent.AXIS_Y };
        for (int axis : axes) ranges.add(getMotionRange(axis));
        if (gamepad()) {
            ranges.add(getMotionRange(MotionEvent.AXIS_BRAKE));
            ranges.add(getMotionRange(MotionEvent.AXIS_GAS));
        }
        return ranges;
    }
    public MotionRange getMotionRange(int axis) { return getMotionRange(axis, gamepad() ? SOURCE_JOYSTICK : SOURCE_TOUCHSCREEN); }
    public MotionRange getMotionRange(int axis, int source) {
        if (gamepad()) {
            if ((source & SOURCE_JOYSTICK) != SOURCE_JOYSTICK) return null;
            int gamepadAxis = meglerGamepadAxis(axis);
            for (int supported : MEGLER_GAMEPAD_AXES) {
                if (gamepadAxis == supported) {
                    boolean trigger = supported == MotionEvent.AXIS_LTRIGGER || supported == MotionEvent.AXIS_RTRIGGER;
                    return new MotionRange(axis, SOURCE_JOYSTICK, trigger ? 0 : -1, 1);
                }
            }
            return null;
        }
        if ((getSources() & source) != source || (source & SOURCE_TOUCHSCREEN) != SOURCE_TOUCHSCREEN) return null;
        if (axis == MotionEvent.AXIS_X) return new MotionRange(axis, source, 0, megler.Native.screenWidth() - 1);
        if (axis == MotionEvent.AXIS_Y) return new MotionRange(axis, source, 0, megler.Native.screenHeight() - 1);
        if (axis == MotionEvent.AXIS_PRESSURE || axis == MotionEvent.AXIS_SIZE) return new MotionRange(axis, source, 0, 1);
        return null;
    }
    public boolean supportsSource(int s) { return (getSources() & s) == s; }
    public boolean[] hasKeys(int... keys) {
        boolean[] result = new boolean[keys.length];
        if (!gamepad()) return result;
        for (int i = 0; i < keys.length; ++i) {
            switch (keys[i]) {
            case 19: case 20: case 21: case 22: case 96: case 97: case 99: case 100:
            case 102: case 103: case 106: case 107: case 108: case 109:
                result[i] = true;
            }
        }
        return result;
    }
    public android.os.Vibrator getVibrator() { return new android.os.Vibrator(); }
    // ---- platform API stubs (tools/compat/genstubs.py)
    public static final class MotionRange {
        private final int mAxis, mSource; private final float mMin, mMax;
        MotionRange(int axis, int source, float min, float max) { mAxis = axis; mSource = source; mMin = min; mMax = max; }
        public int getAxis() { return mAxis; }
        public int getSource() { return mSource; }
        public boolean isFromSource(int source) { return (mSource & source) == source; }
        public float getMin() { return mMin; }
        public float getMax() { return mMax; }
        public float getRange() { return mMax - mMin; }
        public float getFlat() { return 0f; }
        public float getFuzz() { return 0f; }
        public float getResolution() { return 0f; }
    }
    public int getControllerNumber() { return gamepad() ? 1 : 0; }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.view.InputDevice.class);
    public static final int KEYBOARD_TYPE_NON_ALPHABETIC = 1;
    public static final int MOTION_RANGE_ORIENTATION = 8;
    public static final int MOTION_RANGE_PRESSURE = 2;
    public static final int MOTION_RANGE_SIZE = 3;
    public static final int MOTION_RANGE_TOOL_MAJOR = 6;
    public static final int MOTION_RANGE_TOOL_MINOR = 7;
    public static final int MOTION_RANGE_TOUCH_MAJOR = 4;
    public static final int MOTION_RANGE_TOUCH_MINOR = 5;
    public static final int MOTION_RANGE_X = 0;
    public static final int MOTION_RANGE_Y = 1;
    public static final int SOURCE_BLUETOOTH_STYLUS = 49154;
    public static final int SOURCE_CLASS_MASK = 255;
    public static final int SOURCE_CLASS_NONE = 0;
    public static final int SOURCE_CLASS_POSITION = 8;
    public static final int SOURCE_CLASS_TRACKBALL = 4;
    public static final int SOURCE_HDMI = 33554433;
    public static final int SOURCE_MOUSE_RELATIVE = 131076;
    public static final int SOURCE_ROTARY_ENCODER = 4194304;
    public static final int SOURCE_SENSOR = 67108864;
    public static final int SOURCE_TOUCH_NAVIGATION = 2097152;
    public static final int SOURCE_TRACKBALL = 65540;
    public static final int SOURCE_UNKNOWN = 0;
    public int describeContents() { return 0; }
    public void disable() {}
    public void enable() {}
    public int getAssociatedDisplayId() { return 0; }
    public android.hardware.BatteryState getBatteryState() { return null; }
    public java.lang.String getBluetoothAddress() { return null; }
    public int getDeviceBus() { return 0; }
    public int getGeneration() { return 0; }
    public android.hardware.input.HostUsiVersion getHostUsiVersion() { return null; }
    public android.view.KeyCharacterMap getKeyCharacterMap() { return null; }
    public int getKeyCodeForKeyLocation(int p0) { return 0; }
    public java.lang.String getKeyboardLanguageTag() { return null; }
    public java.lang.String getKeyboardLayoutType() { return null; }
    public android.hardware.lights.LightsManager getLightsManager() { return null; }
    public android.hardware.SensorManager getSensorManager() { return null; }
    public android.os.VibratorManager getVibratorManager() { return null; }
    public android.view.InputDevice.ViewBehavior getViewBehavior() { return null; }
    public boolean hasBattery() { return false; }
    public boolean hasMicrophone() { return false; }
    public boolean hasSensor() { return false; }
    public boolean isEnabled() { return gamepad() && megler.Native.gamepadConnected(); }
    public boolean isFullKeyboard() { return false; }
    public boolean isPhysicalDevice() { return false; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
    // ---- end of generated members
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class Builder {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public Builder() {}
        public android.view.InputDevice.Builder addMotionRange(int p0, int p1, float p2, float p3, float p4, float p5, float p6) { return this; }
        public android.view.InputDevice build() { return null; }
        public android.view.InputDevice.Builder setAssociatedDisplayId(int p0) { meglerProps.put("AssociatedDisplayId", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setControllerNumber(int p0) { meglerProps.put("ControllerNumber", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setDescriptor(java.lang.String p0) { meglerProps.put("Descriptor", p0); return this; }
        public android.view.InputDevice.Builder setDeviceBus(int p0) { meglerProps.put("DeviceBus", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setEnabled(boolean p0) { meglerProps.put("Enabled", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setExternal(boolean p0) { meglerProps.put("External", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setGeneration(int p0) { meglerProps.put("Generation", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setHasBattery(boolean p0) { meglerProps.put("HasBattery", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setHasMicrophone(boolean p0) { meglerProps.put("HasMicrophone", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setHasSensor(boolean p0) { meglerProps.put("HasSensor", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setHasVibrator(boolean p0) { meglerProps.put("HasVibrator", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setId(int p0) { meglerProps.put("Id", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setIsVirtualDevice(boolean p0) { meglerProps.put("IsVirtualDevice", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setKeyCharacterMap(android.view.KeyCharacterMap p0) { meglerProps.put("KeyCharacterMap", p0); return this; }
        public android.view.InputDevice.Builder setKeyboardLanguageTag(java.lang.String p0) { meglerProps.put("KeyboardLanguageTag", p0); return this; }
        public android.view.InputDevice.Builder setKeyboardLayoutType(java.lang.String p0) { meglerProps.put("KeyboardLayoutType", p0); return this; }
        public android.view.InputDevice.Builder setKeyboardType(int p0) { meglerProps.put("KeyboardType", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setName(java.lang.String p0) { meglerProps.put("Name", p0); return this; }
        public android.view.InputDevice.Builder setProductId(int p0) { meglerProps.put("ProductId", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setShouldSmoothScroll(boolean p0) { meglerProps.put("ShouldSmoothScroll", Boolean.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setSources(int p0) { meglerProps.put("Sources", Integer.valueOf(p0)); return this; }
        public android.view.InputDevice.Builder setUsiVersion(android.hardware.input.HostUsiVersion p0) { meglerProps.put("UsiVersion", p0); return this; }
        public android.view.InputDevice.Builder setVendorId(int p0) { meglerProps.put("VendorId", Integer.valueOf(p0)); return this; }
    }
    public static final class ViewBehavior {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public ViewBehavior(android.view.InputDevice p0) {}
        public boolean shouldSmoothScroll(int p0, int p1) { return false; }
        ViewBehavior() { this((android.view.InputDevice) null); }
    }
    // ---- end of generated nested classes
}

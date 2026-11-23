package android.util;
/*
 * Android's hidden MathUtils, every member as Android's (12's, which has Android 9's and more). They were signatures alone,
 * each answering 0, and Android's own Settings (AOSP 9) said 0% under Display > Brightness level whatever the level: its
 * settingslib's BrightnessUtils.convertLinearToGamma is norm, sqrt and log.
 */
public final class MathUtils {
    private static final float DEG_TO_RAD = 3.1415926f / 180.0f;
    private static final float RAD_TO_DEG = 180.0f / 3.1415926f;

    private MathUtils() {}

    public static float abs(float v) { return v > 0 ? v : -v; }
    public static int constrain(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }
    public static long constrain(long v, long lo, long hi) { return v < lo ? lo : v > hi ? hi : v; }
    public static float constrain(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }
    public static float log(float a) { return (float) Math.log(a); }
    public static float exp(float a) { return (float) Math.exp(a); }
    public static float pow(float a, float b) { return (float) Math.pow(a, b); }
    public static float sqrt(float a) { return (float) Math.sqrt(a); }
    public static float max(float a, float b) { return a > b ? a : b; }
    public static float max(int a, int b) { return a > b ? a : b; }
    public static float max(float a, float b, float c) { return a > b ? (a > c ? a : c) : (b > c ? b : c); }
    public static float max(int a, int b, int c) { return a > b ? (a > c ? a : c) : (b > c ? b : c); }
    public static float min(float a, float b) { return a < b ? a : b; }
    public static float min(int a, int b) { return a < b ? a : b; }
    public static float min(float a, float b, float c) { return a < b ? (a < c ? a : c) : (b < c ? b : c); }
    public static float min(int a, int b, int c) { return a < b ? (a < c ? a : c) : (b < c ? b : c); }
    public static float dist(float x1, float y1, float x2, float y2) { return (float) Math.hypot(x2 - x1, y2 - y1); }
    public static float dist(float x1, float y1, float z1, float x2, float y2, float z2) {
        float x = x2 - x1, y = y2 - y1, z = z2 - z1;
        return (float) Math.sqrt(x * x + y * y + z * z);
    }
    public static float mag(float a, float b) { return (float) Math.hypot(a, b); }
    public static float mag(float a, float b, float c) { return (float) Math.sqrt(a * a + b * b + c * c); }
    public static float sq(float v) { return v * v; }
    public static float dot(float v1x, float v1y, float v2x, float v2y) { return v1x * v2x + v1y * v2y; }
    public static float cross(float v1x, float v1y, float v2x, float v2y) { return v1x * v2y - v1y * v2x; }
    public static float radians(float degrees) { return degrees * DEG_TO_RAD; }
    public static float degrees(float radians) { return radians * RAD_TO_DEG; }
    public static float acos(float v) { return (float) Math.acos(v); }
    public static float asin(float v) { return (float) Math.asin(v); }
    public static float atan(float v) { return (float) Math.atan(v); }
    public static float atan2(float a, float b) { return (float) Math.atan2(a, b); }
    public static float tan(float angle) { return (float) Math.tan(angle); }
    public static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    public static float lerp(int a, int b, float t) { return lerp((float) a, (float) b, t); }
    public static float lerpInv(float a, float b, float value) { return a != b ? (value - a) / (b - a) : 0.0f; }
    public static float lerpInvSat(float a, float b, float value) { return saturate(lerpInv(a, b, value)); }
    public static float lerpDeg(float start, float end, float amount) {
        float minAngle = (((end - start) + 180) % 360) - 180;
        return minAngle * amount + start;
    }
    public static float norm(float start, float stop, float value) { return (value - start) / (stop - start); }
    public static float map(float minStart, float minStop, float maxStart, float maxStop, float value) {
        return maxStart + (maxStop - maxStart) * ((value - minStart) / (minStop - minStart));
    }
    public static float constrainedMap(float rangeMin, float rangeMax, float valueMin, float valueMax, float value) {
        return lerp(rangeMin, rangeMax, lerpInvSat(valueMin, valueMax, value));
    }
    public static float smoothStep(float start, float end, float x) { return constrain((x - start) / (end - start), 0f, 1f); }
    public static int addOrThrow(int a, int b) throws IllegalArgumentException {
        if (b == 0) return a;
        if (b > 0 && a <= (Integer.MAX_VALUE - b)) return a + b;
        if (b < 0 && a >= (Integer.MIN_VALUE - b)) return a + b;
        throw new IllegalArgumentException("Addition overflow: " + a + " + " + b);
    }
    public static void fitRect(android.graphics.Rect rect, int size) {
        if (rect.isEmpty()) return;
        float ratio = Math.min(size / (float) rect.width(), size / (float) rect.height());
        rect.left = Math.round(rect.left * ratio);
        rect.top = Math.round(rect.top * ratio);
        rect.right = Math.round(rect.right * ratio);
        rect.bottom = Math.round(rect.bottom * ratio);
    }
    public static float saturate(float value) { return constrain(value, 0.0f, 1.0f); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    // ---- end of generated members
}

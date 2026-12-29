/*
 * Megler: what Android's settings know of the phone's power, com.android.internal.os.PowerProfile. It is no part of the SDK, and yet it is where apps that show the battery ask what it
 * holds, by reflection, for Android has no other place that says it: new PowerProfile(context).getBatteryCapacity(), or getAveragePower("battery.capacity"), in mAh.
 *
 * As Android 14's, it reads the platform's res/xml/power_profile.xml. There a phone's maker writes what the phone's parts take; Android's own file, which is here, has the same made-up number for
 * all of them, and a battery of 1000 mAh. The battery's capacity is the phone's own here, where Windows says it: what it held when it was new (megler.Native.battery).
 */
package com.android.internal.os;

import android.content.Context;
import android.content.res.XmlResourceParser;
import java.util.ArrayList;
import java.util.HashMap;
import org.xmlpull.v1.XmlPullParser;

public class PowerProfile {
    public static final String TAG = "PowerProfile";
    public static final String POWER_CPU_SUSPEND = "cpu.suspend", POWER_CPU_IDLE = "cpu.idle", POWER_CPU_ACTIVE = "cpu.active", POWER_WIFI_SCAN = "wifi.scan", POWER_WIFI_ON = "wifi.on",
        POWER_WIFI_ACTIVE = "wifi.active", POWER_WIFI_CONTROLLER_IDLE = "wifi.controller.idle", POWER_WIFI_CONTROLLER_RX = "wifi.controller.rx", POWER_WIFI_CONTROLLER_TX = "wifi.controller.tx",
        POWER_WIFI_CONTROLLER_TX_LEVELS = "wifi.controller.tx_levels", POWER_WIFI_CONTROLLER_OPERATING_VOLTAGE = "wifi.controller.voltage",
        POWER_BLUETOOTH_CONTROLLER_IDLE = "bluetooth.controller.idle", POWER_BLUETOOTH_CONTROLLER_RX = "bluetooth.controller.rx", POWER_BLUETOOTH_CONTROLLER_TX = "bluetooth.controller.tx",
        POWER_BLUETOOTH_CONTROLLER_OPERATING_VOLTAGE = "bluetooth.controller.voltage", POWER_MODEM_CONTROLLER_SLEEP = "modem.controller.sleep", POWER_MODEM_CONTROLLER_IDLE = "modem.controller.idle",
        POWER_MODEM_CONTROLLER_RX = "modem.controller.rx", POWER_MODEM_CONTROLLER_TX = "modem.controller.tx", POWER_MODEM_CONTROLLER_OPERATING_VOLTAGE = "modem.controller.voltage",
        POWER_GPS_ON = "gps.on", POWER_GPS_SIGNAL_QUALITY_BASED = "gps.signalqualitybased", POWER_GPS_OPERATING_VOLTAGE = "gps.voltage", POWER_BLUETOOTH_ON = "bluetooth.on",
        POWER_BLUETOOTH_ACTIVE = "bluetooth.active", POWER_BLUETOOTH_AT_CMD = "bluetooth.at", POWER_AMBIENT_DISPLAY = "ambient.on", POWER_SCREEN_ON = "screen.on", POWER_RADIO_ON = "radio.on",
        POWER_RADIO_SCANNING = "radio.scanning", POWER_RADIO_ACTIVE = "radio.active", POWER_SCREEN_FULL = "screen.full", POWER_AUDIO = "audio", POWER_VIDEO = "video",
        POWER_FLASHLIGHT = "camera.flashlight", POWER_MEMORY = "memory.bandwidths", POWER_CAMERA = "camera.avg", POWER_WIFI_BATCHED_SCAN = "wifi.batchedscan", POWER_BATTERY_CAPACITY = "battery.capacity",
        POWER_GROUP_DISPLAY_AMBIENT = "ambient.on.display", POWER_GROUP_DISPLAY_SCREEN_ON = "screen.on.display", POWER_GROUP_DISPLAY_SCREEN_FULL = "screen.full.display";
    private static final String CPU_CORES = "cpu.clusters.cores", CPU_CLUSTER = "cpu.cluster_power.cluster", CPU_SPEEDS = "cpu.core_speeds.cluster", CPU_CORE = "cpu.core_power.cluster";

    private static final HashMap<String, Double> sPowerItemMap = new HashMap<>();
    private static final HashMap<String, Double[]> sPowerArrayMap = new HashMap<>();
    private static final Object sLock = new Object();
    private static int sDisplays;

    public PowerProfile(Context context) { this(context, false); }

    public PowerProfile(Context context, boolean forTest) {
        synchronized (sLock) {
            if (sPowerItemMap.isEmpty() && sPowerArrayMap.isEmpty()) {
                read(context, forTest ? com.android.internal.R.xml.power_profile_test : com.android.internal.R.xml.power_profile);
                while (sPowerItemMap.containsKey(POWER_GROUP_DISPLAY_SCREEN_ON + sDisplays) || sPowerArrayMap.containsKey(POWER_GROUP_DISPLAY_SCREEN_ON + sDisplays)) sDisplays++;
                if (sDisplays == 0) sDisplays = 1;
            }
            int[] battery = megler.Native.battery();
            int holds = battery[12] > 0 ? battery[12] : battery[11];
            if (holds > 0) sPowerItemMap.put(POWER_BATTERY_CAPACITY, (double) Math.round(holds / 1000f));
        }
    }

    /* <device>: an <item name> with a number, or an <array name> of <value>s. */
    private static void read(Context context, int id) {
        try (XmlResourceParser p = context.getResources().getXml(id)) {
            ArrayList<Double> values = null;
            String array = null;
            for (int t = p.next(); t != XmlPullParser.END_DOCUMENT; t = p.next()) {
                if (t == XmlPullParser.END_TAG && "array".equals(p.getName()) && array != null) {
                    sPowerArrayMap.put(array, values.toArray(new Double[0]));
                    array = null;
                }
                if (t != XmlPullParser.START_TAG) continue;
                String tag = p.getName();
                if ("array".equals(tag)) {
                    array = p.getAttributeValue(null, "name");
                    values = new ArrayList<>();
                } else if ("item".equals(tag) || "value".equals(tag)) {
                    String name = array == null ? p.getAttributeValue(null, "name") : null;
                    double v = 0;
                    try { if (p.next() == XmlPullParser.TEXT) v = Double.parseDouble(p.getText().trim()); } catch (NumberFormatException e) { /* (as Android: 0) */ }
                    if (array != null) values.add(v);
                    else if (name != null) sPowerItemMap.put(name, v);
                }
            }
        } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }

    public int getNumElements(String key) {
        Double[] a = sPowerArrayMap.get(key);
        return sPowerItemMap.containsKey(key) ? 1 : a != null ? a.length : 0;
    }

    public double getAveragePowerOrDefault(String type, double defaultValue) {
        Double v = sPowerItemMap.get(type);
        if (v != null) return v;
        Double[] a = sPowerArrayMap.get(type);
        return a != null && a.length > 0 ? a[0] : defaultValue;
    }

    public double getAveragePower(String type) { return getAveragePowerOrDefault(type, 0); }

    public double getAveragePower(String type, int level) {
        Double v = sPowerItemMap.get(type);
        if (v != null) return v;
        Double[] a = sPowerArrayMap.get(type);
        return a == null || a.length == 0 || level < 0 ? 0 : a[Math.min(level, a.length - 1)];
    }

    /** What the battery holds, in mAh. */
    public double getBatteryCapacity() { return getAveragePower(POWER_BATTERY_CAPACITY); }

    public int getNumCpuClusters() { return Math.max(1, getNumElements(CPU_CORES)); }
    public int getNumCoresInCpuCluster(int cluster) { return cluster < 0 || cluster >= getNumCpuClusters() ? 0 : (int) Math.max(1, getAveragePower(CPU_CORES, cluster)); }
    public int getNumSpeedStepsInCpuCluster(int cluster) { return cluster < 0 || cluster >= getNumCpuClusters() ? 0 : getNumElements(CPU_SPEEDS + cluster); }
    public double getAveragePowerForCpuCluster(int cluster) { return cluster < 0 || cluster >= getNumCpuClusters() ? 0 : getAveragePower(CPU_CLUSTER + cluster); }
    public double getAveragePowerForCpuCore(int cluster, int step) { return step < 0 || step >= getNumSpeedStepsInCpuCluster(cluster) ? 0 : getAveragePower(CPU_CORE + cluster, step); }

    public int getNumDisplays() { return sDisplays; }
    public double getAveragePowerForOrdinal(String group, int ordinal, double defaultValue) { return getAveragePowerOrDefault(group + ordinal, defaultValue); }
    public double getAveragePowerForOrdinal(String group, int ordinal) { return getAveragePowerForOrdinal(group, ordinal, 0); }
}

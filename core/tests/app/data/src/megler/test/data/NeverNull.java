package megler.test.data;

import android.graphics.Canvas;
import android.graphics.HardwareRenderer;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.media.Image;
import android.media.ImageReader;
import android.os.MemoryFile;
import android.os.Parcel;
import android.os.PersistableBundle;
import android.os.SharedMemory;
import android.system.OsConstants;
import android.view.InputDevice;
import android.view.TouchDelegate;
import android.view.View;
import android.view.inputmethod.InputMethodSubtype;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** What Android never answers with null, and apps call without looking: a gamepad's sensors, lights and battery, shared memory, and others. (Newer than Android 10's are asked for by name.) */
final class NeverNull {
    private NeverNull() {}

    private interface Doing { Object it() throws Exception; }
    private static String thrown(Doing what) {
        try { return "nothing, but " + what.it(); } catch (Throwable t) { return t.getClass().getSimpleName(); }
    }
    private static Object of(Object o, String name, Class<?>[] types, Object... with) throws Exception {
        java.lang.reflect.Method m = (o instanceof Class ? (Class<?>) o : o.getClass()).getMethod(name, types);
        m.setAccessible(true);
        return m.invoke(o instanceof Class ? null : o, with);
    }
    private static final Class<?>[] NONE = {};

    /** Shared memory: written by one mapping and read by another, a protection taken away, a copy through a parcel, a mapping given back; and a file of memory. */
    static String memory() throws Exception {
        final StringBuilder said = new StringBuilder();
        final SharedMemory m = SharedMemory.create("megler-test", 8192);
        final ByteBuffer a = m.mapReadWrite(), b = m.mapReadOnly();
        a.putInt(4096, 0x12345678);
        said.append(m.getSize()).append(' ').append(Integer.toHexString(b.getInt(4096))).append(' ').append(b.isReadOnly()).append(' ').append(a.capacity());
        said.append("; ").append(thrown(() -> b.putInt(0, 1)));
        said.append("; ").append(m.setProtect(OsConstants.PROT_READ)).append(' ').append(thrown(m::mapReadWrite));
        a.putInt(0, 7);
        said.append(' ').append(b.getInt(0));
        final Parcel p = Parcel.obtain();
        m.writeToParcel(p, 0);
        p.setDataPosition(0);
        final SharedMemory other = SharedMemory.CREATOR.createFromParcel(p);
        said.append("; ").append(other.getSize()).append(' ').append(Integer.toHexString(other.mapReadOnly().getInt(4096)));
        SharedMemory.unmap(a);
        said.append("; ").append(thrown(() -> a.getInt(0)));
        m.close();
        said.append(' ').append(thrown(m::getSize)).append(' ').append(b.getInt(0)).append(' ').append(thrown(() -> SharedMemory.create("none", 0)));
        other.close();
        final MemoryFile f = new MemoryFile("megler-file", 100);
        f.writeBytes(new byte[] { 1, 2, 3 }, 0, 10, 3);
        final byte[] four = new byte[4], two = new byte[2];
        f.readBytes(four, 9, 0, 4);
        final java.io.InputStream in = f.getInputStream();
        said.append("; ").append(f.length()).append(' ').append(Arrays.toString(four)).append(' ').append(in.skip(11)).append(' ').append(in.read(two)).append(Arrays.toString(two)).append(' ').append(in.available());
        f.close();
        return said.append(' ').append(thrown(() -> f.readBytes(four, 0, 0, 1))).toString();
    }

    /** A PersistableBundle through a stream (Android 13's writeToStream and readFromStream). */
    static String bundle() throws Exception {
        final PersistableBundle one = new PersistableBundle(), in = new PersistableBundle();
        in.putString("word", "a <b> & \"c\"");
        one.putInt("n", 5);
        one.putLongArray("longs", new long[] { 1, 1L << 40 });
        one.putPersistableBundle("in", in);
        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        of(one, "writeToStream", new Class<?>[] { java.io.OutputStream.class }, out);
        final PersistableBundle back = (PersistableBundle) of(PersistableBundle.class, "readFromStream", new Class<?>[] { java.io.InputStream.class }, new java.io.ByteArrayInputStream(out.toByteArray()));
        return back.getInt("n") + " " + Arrays.toString(back.getLongArray("longs")) + " " + back.getPersistableBundle("in").getString("word");
    }

    /** Each input device's sensors, lights and battery (Android 12's), and the rest one by one. */
    static String others(android.content.Context c) throws Exception {
        final StringBuilder said = new StringBuilder();
        final int[] ids = InputDevice.getDeviceIds();
        int right = 0;
        for (int id : ids) {
            final InputDevice d = InputDevice.getDevice(id);
            final android.hardware.SensorManager sensors = (android.hardware.SensorManager) of(d, "getSensorManager", NONE);
            final Object lights = of(d, "getLightsManager", NONE), battery = of(d, "getBatteryState", NONE), session = of(lights, "openSession", NONE);
            of(session, "close", NONE);
            if (sensors.getSensorList(android.hardware.Sensor.TYPE_ALL).isEmpty() && sensors.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE) == null
                && ((java.util.List<?>) of(lights, "getLights", NONE)).isEmpty() && !(Boolean) of(battery, "isPresent", NONE) && (Integer) of(battery, "getStatus", NONE) == 1
                && Float.isNaN((Float) of(battery, "getCapacity", NONE))) right++;
        }
        said.append(ids.length > 0 && right == ids.length ? "devices" : right + " of " + ids.length + " devices");
        final TouchDelegate t = new TouchDelegate(new Rect(1, 2, 3, 4), new View(c));
        said.append(' ').append(t.getTouchDelegateInfo().getRegionCount()).append(t.getTouchDelegateInfo().getRegionAt(0).getBounds().toShortString());
        said.append(' ').append(of(c.getSystemService(android.content.Context.NOTIFICATION_SERVICE), "getConsolidatedNotificationPolicy", NONE) != null);
        said.append(' ').append(of(android.os.Environment.class, "getStorageDirectory", NONE));
        said.append(' ').append(((CharSequence) of(c.getPackageManager(), "getBackgroundPermissionOptionLabel", NONE)).length() > 0);
        final InputMethodSubtype s = new InputMethodSubtype.InputMethodSubtypeBuilder().setSubtypeLocale("ru_RU").setLanguageTag("ru-RU").setSubtypeMode("keyboard").setSubtypeExtraValue("a=1,b").build();
        said.append(' ').append(s.getLocale()).append(' ').append(s.getLanguageTag()).append(' ').append(s.getExtraValueOf("a")).append(s.containsExtraValueKey("b")).append(s.getExtraValueOf("b"));
        final Class<?> together = Class.forName("android.os.CombinedVibration"), effect = android.os.VibrationEffect.class;
        Object several = of(together, "startSequential", NONE);
        several = of(several, "addNext", new Class<?>[] { int.class, effect }, 0, android.os.VibrationEffect.createOneShot(10, 100));
        said.append(' ').append(of(several, "combine", NONE) != null);
        return said.append(' ').append(thrown(() -> { throw (RuntimeException) of(new android.os.RemoteException("gone"), "rethrowFromSystemServer", NONE); })).toString();
    }

    /** A node drawn by an app's own HardwareRenderer on a surface of its own, an ImageReader's. */
    static String renderer() {
        final ImageReader reader = ImageReader.newInstance(64, 48, PixelFormat.RGBA_8888, 2);
        final RenderNode n = new RenderNode("own");
        n.setPosition(0, 0, 64, 48);
        final Canvas c = n.beginRecording();
        c.drawColor(0xff204060);
        n.endRecording();
        final HardwareRenderer h = new HardwareRenderer();
        h.setSurface(reader.getSurface());
        h.setContentRoot(n);
        final int answer = h.createRenderRequest().setWaitForPresent(true).syncAndDraw();
        String pixel = "no picture";
        try (Image i = reader.acquireNextImage()) {
            if (i != null) {
                final Image.Plane p = i.getPlanes()[0];
                final int at = 20 * p.getRowStride() + 10 * p.getPixelStride();
                pixel = String.format("%02x%02x%02x", p.getBuffer().get(at) & 255, p.getBuffer().get(at + 1) & 255, p.getBuffer().get(at + 2) & 255);
            }
        }
        h.destroy();
        reader.close();
        return answer + " " + pixel;
    }
}

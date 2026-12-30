// Overlay of core/framework/gen-src/android/net/InetAddresses.java (tools/build-framework.sh).
// It differs in answering: the generated stub called no address numeric and read every one as null. What Android 14 asks of libcore.net.InetAddressUtils is
// asked here of java.net.InetAddress, where Android 9's libcore has it (hidden, so by reflection).
package android.net;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;

public class InetAddresses {
    private InetAddresses() {}

    private static final Method NUMERIC = hidden("isNumeric"), PARSE = hidden("parseNumericAddress");
    private static Method hidden(String name) {
        try {
            return InetAddress.class.getMethod(name, String.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }
    private static Object ask(Method m, String address) {
        try {
            return m.invoke(null, address);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Whether it is an IPv4 or IPv6 address written in numbers, as "192.0.2.1", "2001:db8::1:2" or "fe80::1%wlan0": no name, and no short form such as "1.2". */
    public static boolean isNumericAddress(String address) { return (Boolean) ask(NUMERIC, address); }

    /** The address of such a text, no name looked up; an IllegalArgumentException for another, the IPv6 loopback for none. */
    public static InetAddress parseNumericAddress(String address) { return (InetAddress) ask(PARSE, address); }
}

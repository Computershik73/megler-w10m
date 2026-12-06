// Overlay of core/framework/src/android/net/LinkAddress.java (tools/build-framework.sh).
// An address of a link with its prefix length, flags and scope, as Android's: the original was empty -- every LinkAddress had
// no address and a prefix of 0 -- so a network's LinkProperties could carry none (issue #86, megler.Connectivity).
package android.net;

public class LinkAddress implements android.os.Parcelable {
    /* Linux's address scopes (RT_SCOPE_*) and flags (IFA_F_*), as Android's class uses them. */
    private static final int RT_SCOPE_UNIVERSE = 0, RT_SCOPE_SITE = 200, RT_SCOPE_LINK = 253, RT_SCOPE_HOST = 254;
    private static final int IFA_F_OPTIMISTIC = 0x04, IFA_F_DADFAILED = 0x08, IFA_F_DEPRECATED = 0x20, IFA_F_TENTATIVE = 0x40;

    private java.net.InetAddress address;
    private int prefixLength;
    private int flags;
    private int scope;
    private long deprecationTime = LIFETIME_UNKNOWN;
    private long expirationTime = LIFETIME_UNKNOWN;

    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.net.LinkAddress.class);
    public static final long LIFETIME_PERMANENT = 9223372036854775807L;
    public static final long LIFETIME_UNKNOWN = -1L;

    /* (For the parcels' copies, megler.Parcels: an empty one.) */
    public LinkAddress() {}

    public LinkAddress(java.net.InetAddress address, int prefixLength, int flags, int scope, long deprecationTime, long expirationTime) {
        init(address, prefixLength, flags, scope, deprecationTime, expirationTime);
    }
    public LinkAddress(java.net.InetAddress address, int prefixLength, int flags, int scope) {
        this(address, prefixLength, flags, scope, LIFETIME_UNKNOWN, LIFETIME_UNKNOWN);
    }
    public LinkAddress(java.net.InetAddress address, int prefixLength) {
        this(address, prefixLength, 0, 0);
        this.scope = scopeForUnicastAddress(address);
    }
    public LinkAddress(java.net.InterfaceAddress interfaceAddress) {
        this(interfaceAddress.getAddress(), interfaceAddress.getNetworkPrefixLength());
    }
    public LinkAddress(String address) {
        this(address, 0, 0);
        this.scope = scopeForUnicastAddress(this.address);
    }
    public LinkAddress(String address, int flags, int scope) {
        int slash = address == null ? -1 : address.indexOf('/');
        if (slash < 0) throw new IllegalArgumentException("Bad LinkAddress params " + address);
        java.net.InetAddress a;
        int length;
        try {
            length = Integer.parseInt(address.substring(slash + 1));
            a = parseNumeric(address.substring(0, slash));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Bad LinkAddress params " + address);
        }
        init(a, length, flags, scope, LIFETIME_UNKNOWN, LIFETIME_UNKNOWN);
    }

    private void init(java.net.InetAddress address, int prefixLength, int flags, int scope, long deprecationTime, long expirationTime) {
        if (address == null || address.isMulticastAddress() || prefixLength < 0
                || (address instanceof java.net.Inet4Address && prefixLength > 32) || prefixLength > 128)
            throw new IllegalArgumentException("Bad LinkAddress params " + address + "/" + prefixLength);
        this.address = address;
        this.prefixLength = prefixLength;
        this.flags = flags;
        this.scope = scope;
        this.deprecationTime = deprecationTime;
        this.expirationTime = expirationTime;
    }

    /* A numeric address, never looked up by name (InetAddress.getByName would ask the resolver for anything else). */
    static java.net.InetAddress parseNumeric(String s) {
        if (s == null || s.isEmpty() || !(Character.digit(s.charAt(0), 16) >= 0 || s.charAt(0) == ':' || s.charAt(0) == '['))
            throw new IllegalArgumentException("Not a numeric address: " + s);
        try {
            return java.net.InetAddress.getByName(s);
        } catch (java.net.UnknownHostException e) {
            throw new IllegalArgumentException("Not a numeric address: " + s);
        }
    }

    /* Android's: private IPv4 addresses are global ones (RFC 6724, 3.2). */
    static int scopeForUnicastAddress(java.net.InetAddress addr) {
        if (addr.isAnyLocalAddress()) return RT_SCOPE_HOST;
        if (addr.isLoopbackAddress() || addr.isLinkLocalAddress()) return RT_SCOPE_LINK;
        if (!(addr instanceof java.net.Inet4Address) && addr.isSiteLocalAddress()) return RT_SCOPE_SITE;
        return RT_SCOPE_UNIVERSE;
    }

    public java.net.InetAddress getAddress() { return address; }
    public int getPrefixLength() { return prefixLength; }
    public int getNetworkPrefixLength() { return prefixLength; }
    public int getFlags() { return flags; }
    public int getScope() { return scope; }
    public long getDeprecationTime() { return deprecationTime; }
    public long getExpirationTime() { return expirationTime; }
    public boolean isIpv4() { return address instanceof java.net.Inet4Address; }
    public boolean isIpv6() { return address instanceof java.net.Inet6Address; }
    public boolean isIPv6() { return isIpv6(); }
    private boolean isIpv6Ula() { return isIpv6() && (address.getAddress()[0] & 0xfe) == 0xfc; }
    public boolean isPreferred() { return (flags & (IFA_F_DADFAILED | IFA_F_DEPRECATED)) == 0 && ((flags & IFA_F_TENTATIVE) == 0 || (flags & IFA_F_OPTIMISTIC) != 0); }
    public boolean isGlobalPreferred() { return scope == RT_SCOPE_UNIVERSE && !isIpv6Ula() && isPreferred(); }
    public boolean isSameAddressAs(LinkAddress other) {
        return other != null && java.util.Objects.equals(address, other.address) && prefixLength == other.prefixLength;
    }
    @Override public boolean equals(Object o) {
        if (!(o instanceof LinkAddress)) return false;
        LinkAddress l = (LinkAddress) o;
        return isSameAddressAs(l) && flags == l.flags && scope == l.scope && deprecationTime == l.deprecationTime && expirationTime == l.expirationTime;
    }
    @Override public int hashCode() { return java.util.Objects.hashCode(address) + 11 * prefixLength + 19 * flags + 43 * scope; }
    @Override public String toString() { return (address == null ? "null" : address.getHostAddress()) + "/" + prefixLength; }
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
}

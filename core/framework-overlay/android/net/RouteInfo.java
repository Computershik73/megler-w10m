// Overlay of core/framework/gen-src/android/net/RouteInfo.java (tools/build-framework.sh).
// A route of a network, as Android's: its destination prefix, gateway, interface, type and MTU. The generated stand-in kept
// nothing, so the routes of a network's LinkProperties said nothing either (issue #86, megler.Connectivity).
package android.net;

@SuppressWarnings({"unchecked", "rawtypes"})
public final class RouteInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.net.RouteInfo.class);
    public static final int RTN_THROW = 9;
    public static final int RTN_UNICAST = 1;
    public static final int RTN_UNREACHABLE = 7;

    private final IpPrefix destination;
    private final java.net.InetAddress gateway;
    private final String iface;
    private final int type;
    private final int mtu;

    public RouteInfo(IpPrefix destination, java.net.InetAddress gateway, String iface, int type, int mtu) {
        if (type != RTN_UNICAST && type != RTN_UNREACHABLE && type != RTN_THROW) throw new IllegalArgumentException("Unknown route type " + type);
        if (destination == null) {
            if (gateway == null) throw new IllegalArgumentException("Invalid arguments passed in: " + gateway + "," + destination);
            destination = new IpPrefix(gateway instanceof java.net.Inet4Address ? new byte[4] : new byte[16], 0);
        }
        if (gateway == null) {
            try { gateway = java.net.InetAddress.getByAddress(destination.isIPv4() ? new byte[4] : new byte[16]); }
            catch (java.net.UnknownHostException e) { throw new IllegalArgumentException(e); }
        }
        if (destination.isIPv4() != (gateway instanceof java.net.Inet4Address))
            throw new IllegalArgumentException("address family mismatch in RouteInfo constructor");
        this.destination = destination;
        this.gateway = gateway;
        this.iface = iface;
        this.type = type;
        this.mtu = mtu;
    }
    public RouteInfo(IpPrefix destination, java.net.InetAddress gateway, String iface, int type) { this(destination, gateway, iface, type, 0); }
    public RouteInfo(IpPrefix destination, java.net.InetAddress gateway, String iface) { this(destination, gateway, iface, RTN_UNICAST); }
    public RouteInfo(IpPrefix destination, java.net.InetAddress gateway) { this(destination, gateway, null); }
    public RouteInfo(IpPrefix destination, int type) { this(destination, null, null, type); }
    public RouteInfo(IpPrefix destination) { this(destination, null, null); }
    public RouteInfo(LinkAddress destination, java.net.InetAddress gateway, String iface) { this(prefixOf(destination), gateway, iface); }
    public RouteInfo(LinkAddress destination, java.net.InetAddress gateway) { this(destination, gateway, null); }
    public RouteInfo(LinkAddress destination) { this(destination, null, null); }
    public RouteInfo(java.net.InetAddress gateway) { this((IpPrefix) null, gateway, null); }
    RouteInfo() { this(new IpPrefix(new byte[4], 0)); }

    private static IpPrefix prefixOf(LinkAddress a) { return a == null ? null : new IpPrefix(a.getAddress(), a.getPrefixLength()); }

    public static RouteInfo makeHostRoute(java.net.InetAddress host, String iface) { return makeHostRoute(host, null, iface); }
    public static RouteInfo makeHostRoute(java.net.InetAddress host, java.net.InetAddress gateway, String iface) {
        if (host == null) return null;
        return new RouteInfo(new IpPrefix(host, host instanceof java.net.Inet4Address ? 32 : 128), gateway, iface);
    }
    /** The route of the longest prefix that matches `dest`, of the unicast ones, as Android chooses it. */
    public static RouteInfo selectBestRoute(java.util.Collection routes, java.net.InetAddress dest) {
        if (routes == null || dest == null) return null;
        RouteInfo best = null;
        for (Object o : routes) {
            RouteInfo r = (RouteInfo) o;
            if (!r.matches(dest)) continue;
            if (best != null && best.destination.getPrefixLength() >= r.destination.getPrefixLength()) continue;
            best = r;
        }
        return best != null && best.type == RTN_UNICAST ? best : null;
    }

    public IpPrefix getDestination() { return destination; }
    public LinkAddress getDestinationLinkAddress() { return new LinkAddress(destination.getAddress(), destination.getPrefixLength()); }
    public java.net.InetAddress getGateway() { return gateway; }
    public String getInterface() { return iface; }
    public int getType() { return type; }
    public int getMtu() { return mtu; }
    public RouteKey getRouteKey() { return new RouteKey(); }
    public boolean hasGateway() { return !gateway.isAnyLocalAddress(); }
    public boolean isDefaultRoute() { return type == RTN_UNICAST && destination.getPrefixLength() == 0; }
    public boolean isIPv4Default() { return isDefaultRoute() && destination.isIPv4(); }
    public boolean isIPv6Default() { return isDefaultRoute() && destination.isIPv6(); }
    public boolean isIPv4UnreachableDefault() { return type == RTN_UNREACHABLE && destination.getPrefixLength() == 0 && destination.isIPv4(); }
    public boolean isIPv6UnreachableDefault() { return type == RTN_UNREACHABLE && destination.getPrefixLength() == 0 && destination.isIPv6(); }
    public boolean isHostRoute() { return destination.getPrefixLength() == (destination.isIPv4() ? 32 : 128); }
    public boolean matches(java.net.InetAddress dest) { return destination.contains(dest); }
    @Override public boolean equals(Object o) {
        if (!(o instanceof RouteInfo)) return false;
        RouteInfo r = (RouteInfo) o;
        return destination.equals(r.destination) && gateway.equals(r.gateway) && java.util.Objects.equals(iface, r.iface) && type == r.type && mtu == r.mtu;
    }
    @Override public int hashCode() { return destination.hashCode() * 41 + gateway.hashCode() * 47 + java.util.Objects.hashCode(iface) * 67 + type * 71 + mtu * 89; }
    @Override public String toString() {
        String s = destination + (type == RTN_UNICAST ? " -> " + gateway.getHostAddress() : type == RTN_UNREACHABLE ? " unreachable" : " throw");
        return s + (iface != null ? " " + iface : "") + (mtu != 0 ? " mtu " + mtu : "");
    }
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }

    public static class RouteKey {
        protected RouteKey() {}
    }
}

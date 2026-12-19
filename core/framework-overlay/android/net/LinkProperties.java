// Overlay of core/framework/src/android/net/LinkProperties.java (tools/build-framework.sh).
// The properties of a network's link, as Android's class keeps them: its interface's name, its addresses, routes, name
// servers, search domains, MTU, proxy and stacked links, each set and read as there. The original kept nothing: an
// interface named "en0", no address, no route, and every setter dropped what it was given. The network's own are filled by
// megler.Connectivity (State.linkProperties: the host's interface for the network's kind, its addresses, the phone's name
// servers), which ConnectivityManager.getLinkProperties and every NetworkCallback's onLinkPropertiesChanged hand out:
//  - WebRTC (react-native-webrtc, libjingle) binds only the addresses a network's LinkProperties give, and with none it
//    gathered no candidate at all: XStreaming's stream never connected (issue #86);
//  - Nearby Sharing takes its address for its TCP listener from them, and found no IPv4 one (issue #74);
//  - a resolver of an app's own asks them where to send its queries (c-ares does): with none it sent them to 127.0.0.1 and timed
//    out, and urent's 2GIS map loaded nothing ("Couldn't update regions: Timeout was reached").
package android.net;

@SuppressWarnings({"unchecked", "rawtypes"})
public final class LinkProperties implements android.os.Parcelable {
    private String mIfaceName;
    private final java.util.ArrayList<LinkAddress> mLinkAddresses = new java.util.ArrayList<>();
    private final java.util.ArrayList<java.net.InetAddress> mDnses = new java.util.ArrayList<>();
    private final java.util.ArrayList<java.net.InetAddress> mValidatedPrivateDnses = new java.util.ArrayList<>();
    private final java.util.ArrayList<java.net.InetAddress> mPcscfs = new java.util.ArrayList<>();
    private final java.util.ArrayList<RouteInfo> mRoutes = new java.util.ArrayList<>();
    private final java.util.LinkedHashMap<String, LinkProperties> mStackedLinks = new java.util.LinkedHashMap<>();
    private boolean mUsePrivateDns;
    private String mPrivateDnsServerName;
    private String mDomains;
    private ProxyInfo mHttpProxy;
    private int mMtu;
    private String mTcpBufferSizes;
    private IpPrefix mNat64Prefix;
    private java.net.Inet4Address mDhcpServerAddress;
    private android.net.Uri mCaptivePortalApiUrl;
    private boolean mWakeOnLanSupported;

    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.net.LinkProperties.class);

    public LinkProperties() {}
    public LinkProperties(LinkProperties source) { this(source, false); }
    public LinkProperties(LinkProperties source, boolean parcelSensitiveFields) {
        if (source == null) return;
        mIfaceName = source.mIfaceName;
        mLinkAddresses.addAll(source.mLinkAddresses);
        mDnses.addAll(source.mDnses);
        mValidatedPrivateDnses.addAll(source.mValidatedPrivateDnses);
        mPcscfs.addAll(source.mPcscfs);
        mRoutes.addAll(source.mRoutes);
        for (LinkProperties l : source.mStackedLinks.values()) addStackedLink(l);
        mUsePrivateDns = source.mUsePrivateDns;
        mPrivateDnsServerName = source.mPrivateDnsServerName;
        mDomains = source.mDomains;
        mHttpProxy = source.mHttpProxy;
        mMtu = source.mMtu;
        mTcpBufferSizes = source.mTcpBufferSizes;
        mNat64Prefix = source.mNat64Prefix;
        mDhcpServerAddress = source.mDhcpServerAddress;
        mCaptivePortalApiUrl = source.mCaptivePortalApiUrl;
        mWakeOnLanSupported = source.mWakeOnLanSupported;
    }

    // ---- the interface
    public String getInterfaceName() { return mIfaceName; }
    public void setInterfaceName(String name) {
        mIfaceName = name;
        java.util.ArrayList<RouteInfo> routes = new java.util.ArrayList<>(mRoutes);
        mRoutes.clear();
        for (RouteInfo r : routes) mRoutes.add(routeWithInterface(r));
    }
    public java.util.List getAllInterfaceNames() {
        java.util.ArrayList<String> l = new java.util.ArrayList<>();
        if (mIfaceName != null) l.add(mIfaceName);
        for (LinkProperties s : mStackedLinks.values()) l.addAll(s.getAllInterfaceNames());
        return l;
    }
    public int getMtu() { return mMtu; }
    public void setMtu(int mtu) { mMtu = mtu; }
    public static boolean isValidMtu(int mtu, boolean ipv6) { return mtu == 0 || (mtu >= (ipv6 ? 1280 : 68) && mtu <= 10000); }
    public String getTcpBufferSizes() { return mTcpBufferSizes; }
    public void setTcpBufferSizes(String sizes) { mTcpBufferSizes = sizes; }
    public ProxyInfo getHttpProxy() { return mHttpProxy; }
    public void setHttpProxy(ProxyInfo proxy) { mHttpProxy = proxy; }
    public boolean isWakeOnLanSupported() { return mWakeOnLanSupported; }
    public void setWakeOnLanSupported(boolean on) { mWakeOnLanSupported = on; }

    // ---- addresses
    public java.util.List<LinkAddress> getLinkAddresses() { return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(mLinkAddresses)); }
    public java.util.List getAddresses() {
        java.util.ArrayList<java.net.InetAddress> l = new java.util.ArrayList<>();
        for (LinkAddress a : mLinkAddresses) l.add(a.getAddress());
        return java.util.Collections.unmodifiableList(l);
    }
    public java.util.List getAllAddresses() {
        java.util.ArrayList<java.net.InetAddress> l = new java.util.ArrayList<>(getAddresses());
        for (LinkProperties s : mStackedLinks.values()) l.addAll(s.getAllAddresses());
        return l;
    }
    public java.util.List getAllLinkAddresses() {
        java.util.ArrayList<LinkAddress> l = new java.util.ArrayList<>(mLinkAddresses);
        for (LinkProperties s : mStackedLinks.values()) l.addAll(s.getAllLinkAddresses());
        return l;
    }
    private int indexOf(LinkAddress a) {
        for (int i = 0; i < mLinkAddresses.size(); i++) if (mLinkAddresses.get(i).isSameAddressAs(a)) return i;
        return -1;
    }
    public boolean addLinkAddress(LinkAddress a) {
        if (a == null) return false;
        int i = indexOf(a);
        if (i < 0) { mLinkAddresses.add(a); return true; }
        if (mLinkAddresses.get(i).equals(a)) return false;
        mLinkAddresses.set(i, a);
        return true;
    }
    public boolean removeLinkAddress(LinkAddress a) {
        int i = a == null ? -1 : indexOf(a);
        if (i < 0) return false;
        mLinkAddresses.remove(i);
        return true;
    }
    public void setLinkAddresses(java.util.Collection addresses) {
        mLinkAddresses.clear();
        if (addresses != null) for (Object a : addresses) addLinkAddress((LinkAddress) a);
    }
    private boolean hasAddress(Class<?> kind, boolean global) {
        for (LinkAddress a : mLinkAddresses)
            if (kind.isInstance(a.getAddress()) && (!global || a.isGlobalPreferred()) && !a.getAddress().isLoopbackAddress()) return true;
        return false;
    }
    public boolean hasIpv4Address() { return hasAddress(java.net.Inet4Address.class, false); }
    public boolean hasIPv4Address() { return hasIpv4Address(); }
    public boolean hasGlobalIpv6Address() { return hasAddress(java.net.Inet6Address.class, true); }
    public boolean hasGlobalIPv6Address() { return hasGlobalIpv6Address(); }

    // ---- name servers
    public java.util.List<java.net.InetAddress> getDnsServers() { return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(mDnses)); }
    public boolean addDnsServer(java.net.InetAddress a) { if (a == null || mDnses.contains(a)) return false; mDnses.add(a); return true; }
    public boolean removeDnsServer(java.net.InetAddress a) { return mDnses.remove(a); }
    public void setDnsServers(java.util.Collection servers) {
        mDnses.clear();
        if (servers != null) for (Object a : servers) addDnsServer((java.net.InetAddress) a);
    }
    private boolean hasDnsServer(Class<?> kind) { for (java.net.InetAddress a : mDnses) if (kind.isInstance(a)) return true; return false; }
    public boolean hasIpv4DnsServer() { return hasIpv4Address() && hasDnsServer(java.net.Inet4Address.class); }
    public boolean hasIPv4DnsServer() { return hasIpv4DnsServer(); }
    public boolean hasIpv6DnsServer() { return hasGlobalIpv6Address() && hasDnsServer(java.net.Inet6Address.class); }
    public boolean hasIPv6DnsServer() { return hasIpv6DnsServer(); }
    public java.util.List getValidatedPrivateDnsServers() { return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(mValidatedPrivateDnses)); }
    public boolean addValidatedPrivateDnsServer(java.net.InetAddress a) { if (a == null || mValidatedPrivateDnses.contains(a)) return false; mValidatedPrivateDnses.add(a); return true; }
    public boolean removeValidatedPrivateDnsServer(java.net.InetAddress a) { return mValidatedPrivateDnses.remove(a); }
    public void setValidatedPrivateDnsServers(java.util.Collection servers) {
        mValidatedPrivateDnses.clear();
        if (servers != null) for (Object a : servers) addValidatedPrivateDnsServer((java.net.InetAddress) a);
    }
    public boolean isPrivateDnsActive() { return mUsePrivateDns; }
    public void setUsePrivateDns(boolean on) { mUsePrivateDns = on; }
    public String getPrivateDnsServerName() { return mPrivateDnsServerName; }
    public void setPrivateDnsServerName(String name) { mPrivateDnsServerName = name; }
    public String getDomains() { return mDomains; }
    public void setDomains(String domains) { mDomains = domains; }
    public java.util.List getPcscfServers() { return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(mPcscfs)); }
    public boolean addPcscfServer(java.net.InetAddress a) { if (a == null || mPcscfs.contains(a)) return false; mPcscfs.add(a); return true; }
    public boolean removePcscfServer(java.net.InetAddress a) { return mPcscfs.remove(a); }
    public void setPcscfServers(java.util.Collection servers) {
        mPcscfs.clear();
        if (servers != null) for (Object a : servers) addPcscfServer((java.net.InetAddress) a);
    }
    public boolean hasIpv4PcscfServer() { for (java.net.InetAddress a : mPcscfs) if (a instanceof java.net.Inet4Address) return true; return false; }
    public boolean hasIpv6PcscfServer() { for (java.net.InetAddress a : mPcscfs) if (a instanceof java.net.Inet6Address) return true; return false; }

    // ---- routes
    private RouteInfo routeWithInterface(RouteInfo r) {
        if (java.util.Objects.equals(r.getInterface(), mIfaceName)) return r;
        return new RouteInfo(r.getDestination(), r.getGateway(), mIfaceName, r.getType(), r.getMtu());
    }
    public java.util.List getRoutes() { return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(mRoutes)); }
    public java.util.List getAllRoutes() {
        java.util.ArrayList<RouteInfo> l = new java.util.ArrayList<>(mRoutes);
        for (LinkProperties s : mStackedLinks.values()) l.addAll(s.getAllRoutes());
        return l;
    }
    public boolean addRoute(RouteInfo r) {
        if (r == null) return false;
        if (r.getInterface() != null && mIfaceName != null && !r.getInterface().equals(mIfaceName))
            throw new IllegalArgumentException("Route added with non-matching interface: " + r.getInterface() + " vs. " + mIfaceName);
        r = routeWithInterface(r);
        for (int i = 0; i < mRoutes.size(); i++) {
            RouteInfo had = mRoutes.get(i);
            if (had.getDestination().equals(r.getDestination()) && java.util.Objects.equals(had.getGateway(), r.getGateway()) && had.getType() == r.getType()) {
                if (had.equals(r)) return false;
                mRoutes.set(i, r);
                return true;
            }
        }
        mRoutes.add(r);
        return true;
    }
    public boolean removeRoute(RouteInfo r) { return r != null && mRoutes.remove(routeWithInterface(r)); }
    public void ensureDirectlyConnectedRoutes() {
        for (LinkAddress a : mLinkAddresses) addRoute(new RouteInfo(new IpPrefix(a.getAddress(), a.getPrefixLength()), null, mIfaceName));
    }
    private boolean hasRoute(boolean v4, int type) {
        for (RouteInfo r : mRoutes) if (r.getDestination().isIPv4() == v4 && r.getDestination().getPrefixLength() == 0 && r.getType() == type) return true;
        return false;
    }
    public boolean hasIpv4DefaultRoute() { return hasRoute(true, RouteInfo.RTN_UNICAST); }
    public boolean hasIPv4DefaultRoute() { return hasIpv4DefaultRoute(); }
    public boolean hasIpv6DefaultRoute() { return hasRoute(false, RouteInfo.RTN_UNICAST); }
    public boolean hasIPv6DefaultRoute() { return hasIpv6DefaultRoute(); }
    public boolean hasIpv4UnreachableDefaultRoute() { return hasRoute(true, RouteInfo.RTN_UNREACHABLE); }
    public boolean hasIpv6UnreachableDefaultRoute() { return hasRoute(false, RouteInfo.RTN_UNREACHABLE); }
    public boolean hasExcludeRoute() { for (RouteInfo r : mRoutes) if (r.getType() == RouteInfo.RTN_THROW) return true; return false; }
    public boolean isReachable(java.net.InetAddress ip) {
        RouteInfo best = RouteInfo.selectBestRoute(getAllRoutes(), ip);
        if (best == null) return false;
        if (ip instanceof java.net.Inet4Address) return hasIpv4Address();
        return hasGlobalIpv6Address() || (ip.isLinkLocalAddress() && hasAddress(java.net.Inet6Address.class, false));
    }

    // ---- provisioning: an address, a default route and a name server of the family, as Android counts it
    public boolean isIpv4Provisioned() { return hasIpv4Address() && hasIpv4DefaultRoute() && hasIpv4DnsServer(); }
    public boolean isIPv6Provisioned() { return isIpv6Provisioned(); }
    public boolean isIpv6Provisioned() { return hasGlobalIpv6Address() && hasIpv6DefaultRoute() && hasIpv6DnsServer(); }
    public boolean isProvisioned() { return isIpv4Provisioned() || isIpv6Provisioned(); }
    public static ProvisioningChange compareProvisioning(LinkProperties before, LinkProperties after) {
        boolean was = before != null && before.isProvisioned(), is = after != null && after.isProvisioned();
        if (was && is) return ProvisioningChange.STILL_PROVISIONED;
        if (was) return ProvisioningChange.LOST_PROVISIONING;
        return is ? ProvisioningChange.GAINED_PROVISIONING : ProvisioningChange.STILL_NOT_PROVISIONED;
    }

    // ---- stacked links
    public boolean addStackedLink(LinkProperties link) {
        if (link == null || link.getInterfaceName() == null) return false;
        mStackedLinks.put(link.getInterfaceName(), new LinkProperties(link));
        return true;
    }
    public boolean removeStackedLink(String iface) { return iface != null && mStackedLinks.remove(iface) != null; }
    public java.util.List getStackedLinks() {
        java.util.ArrayList<LinkProperties> l = new java.util.ArrayList<>();
        for (LinkProperties s : mStackedLinks.values()) l.add(new LinkProperties(s));
        return java.util.Collections.unmodifiableList(l);
    }

    // ---- the rest Android 11 to 14 added
    public IpPrefix getNat64Prefix() { return mNat64Prefix; }
    public void setNat64Prefix(IpPrefix prefix) { mNat64Prefix = prefix; }
    public java.net.Inet4Address getDhcpServerAddress() { return mDhcpServerAddress; }
    public void setDhcpServerAddress(java.net.Inet4Address a) { mDhcpServerAddress = a; }
    public android.net.Uri getCaptivePortalApiUrl() { return mCaptivePortalApiUrl; }
    public void setCaptivePortalApiUrl(android.net.Uri url) { mCaptivePortalApiUrl = url; }

    public void clear() {
        mIfaceName = null;
        mLinkAddresses.clear();
        mDnses.clear();
        mValidatedPrivateDnses.clear();
        mPcscfs.clear();
        mRoutes.clear();
        mStackedLinks.clear();
        mUsePrivateDns = false;
        mPrivateDnsServerName = null;
        mDomains = null;
        mHttpProxy = null;
        mMtu = 0;
        mTcpBufferSizes = null;
        mNat64Prefix = null;
        mDhcpServerAddress = null;
        mCaptivePortalApiUrl = null;
        mWakeOnLanSupported = false;
    }

    // ---- comparisons
    private static <T> boolean sameSet(java.util.Collection<T> a, java.util.Collection<T> b) {
        return a.size() == b.size() && new java.util.HashSet<>(a).equals(new java.util.HashSet<>(b));
    }
    public boolean isIdenticalInterfaceName(LinkProperties t) { return t != null && java.util.Objects.equals(mIfaceName, t.mIfaceName); }
    public boolean isIdenticalAddresses(LinkProperties t) { return t != null && sameSet(getAddresses(), t.getAddresses()); }
    public boolean isIdenticalDnses(LinkProperties t) { return t != null && java.util.Objects.equals(mDomains, t.mDomains) && sameSet(mDnses, t.mDnses); }
    public boolean isIdenticalPrivateDns(LinkProperties t) { return t != null && mUsePrivateDns == t.mUsePrivateDns && java.util.Objects.equals(mPrivateDnsServerName, t.mPrivateDnsServerName); }
    public boolean isIdenticalValidatedPrivateDnses(LinkProperties t) { return t != null && sameSet(mValidatedPrivateDnses, t.mValidatedPrivateDnses); }
    public boolean isIdenticalPcscfs(LinkProperties t) { return t != null && sameSet(mPcscfs, t.mPcscfs); }
    public boolean isIdenticalRoutes(LinkProperties t) { return t != null && sameSet(mRoutes, t.mRoutes); }
    public boolean isIdenticalHttpProxy(LinkProperties t) { return t != null && java.util.Objects.equals(mHttpProxy, t.mHttpProxy); }
    public boolean isIdenticalStackedLinks(LinkProperties t) { return t != null && mStackedLinks.keySet().equals(t.mStackedLinks.keySet()) && new java.util.ArrayList<>(mStackedLinks.values()).equals(new java.util.ArrayList<>(t.mStackedLinks.values())); }
    public boolean isIdenticalMtu(LinkProperties t) { return t != null && mMtu == t.mMtu; }
    public boolean isIdenticalTcpBufferSizes(LinkProperties t) { return t != null && java.util.Objects.equals(mTcpBufferSizes, t.mTcpBufferSizes); }
    public boolean isIdenticalNat64Prefix(LinkProperties t) { return t != null && java.util.Objects.equals(mNat64Prefix, t.mNat64Prefix); }
    public boolean isIdenticalDhcpServerAddress(LinkProperties t) { return t != null && java.util.Objects.equals(mDhcpServerAddress, t.mDhcpServerAddress); }
    public boolean isIdenticalCaptivePortalApiUrl(LinkProperties t) { return t != null && java.util.Objects.equals(mCaptivePortalApiUrl, t.mCaptivePortalApiUrl); }
    public boolean isIdenticalCaptivePortalData(LinkProperties t) { return t != null; }
    public boolean isIdenticalWakeOnLan(LinkProperties t) { return t != null && mWakeOnLanSupported == t.mWakeOnLanSupported; }
    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LinkProperties)) return false;
        LinkProperties t = (LinkProperties) o;
        return isIdenticalInterfaceName(t) && sameSet(mLinkAddresses, t.mLinkAddresses) && isIdenticalDnses(t) && isIdenticalPrivateDns(t)
            && isIdenticalValidatedPrivateDnses(t) && isIdenticalPcscfs(t) && isIdenticalRoutes(t) && isIdenticalHttpProxy(t)
            && isIdenticalStackedLinks(t) && isIdenticalMtu(t) && isIdenticalTcpBufferSizes(t) && isIdenticalNat64Prefix(t)
            && isIdenticalDhcpServerAddress(t) && isIdenticalCaptivePortalApiUrl(t) && isIdenticalWakeOnLan(t);
    }
    @Override public int hashCode() {
        return java.util.Objects.hashCode(mIfaceName) * 31 + new java.util.HashSet<>(mLinkAddresses).hashCode() * 37 + new java.util.HashSet<>(mDnses).hashCode() * 41
            + new java.util.HashSet<>(mRoutes).hashCode() * 43 + mMtu * 51 + java.util.Objects.hashCode(mDomains);
    }
    @Override public String toString() {
        StringBuilder b = new StringBuilder("{");
        if (mIfaceName != null) b.append("InterfaceName: ").append(mIfaceName).append(' ');
        b.append("LinkAddresses: ").append(mLinkAddresses).append(' ');
        b.append("DnsAddresses: [");
        for (int i = 0; i < mDnses.size(); i++) b.append(i > 0 ? "," : "").append(mDnses.get(i).getHostAddress());
        b.append("] ");
        if (mDomains != null) b.append("Domains: ").append(mDomains).append(' ');
        if (mMtu != 0) b.append("MTU: ").append(mMtu).append(' ');
        b.append("Routes: ").append(mRoutes);
        if (mHttpProxy != null) b.append(" HttpProxy: ").append(mHttpProxy);
        if (!mStackedLinks.isEmpty()) b.append(" Stacked: ").append(mStackedLinks.values());
        return b.append('}').toString();
    }
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }

    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public enum ProvisioningChange {
        GAINED_PROVISIONING, LOST_PROVISIONING, STILL_NOT_PROVISIONED, STILL_PROVISIONED;
    }
    // ---- end of generated nested classes
}

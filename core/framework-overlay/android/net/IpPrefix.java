// Overlay of core/framework/gen-src/android/net/IpPrefix.java (tools/build-framework.sh).
// An IP prefix, as Android's: the address with the bits past the prefix cleared, and its length. The generated stand-in kept
// nothing, so a network's routes (RouteInfo, LinkProperties) said nothing either (issue #86).
package android.net;

@SuppressWarnings({"unchecked", "rawtypes"})
public final class IpPrefix implements android.os.Parcelable {
    private final byte[] address;
    private final int prefixLength;

    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.net.IpPrefix.class);

    public IpPrefix(byte[] address, int prefixLength) {
        if (address == null || (address.length != 4 && address.length != 16))
            throw new IllegalArgumentException("IpPrefix has " + (address == null ? 0 : address.length) + " bytes which is neither 4 nor 16");
        if (prefixLength < 0 || prefixLength > address.length * 8)
            throw new IllegalArgumentException("IpPrefix with " + address.length + " bytes has invalid prefix length " + prefixLength);
        this.address = address.clone();
        this.prefixLength = prefixLength;
        // The bits past the prefix, cleared (NetworkUtils.maskRawAddress).
        for (int i = 0; i < this.address.length; i++) {
            int keep = Math.max(0, Math.min(8, prefixLength - i * 8));
            this.address[i] &= (byte) (keep == 0 ? 0 : 0xff << (8 - keep));
        }
    }
    public IpPrefix(java.net.InetAddress address, int prefixLength) { this(address.getAddress(), prefixLength); }
    public IpPrefix(String prefix) { this(parse(prefix).getAddress(), length(prefix)); }
    IpPrefix() { this(new byte[4], 0); }

    private static java.net.InetAddress parse(String prefix) {
        int slash = prefix == null ? -1 : prefix.indexOf('/');
        if (slash < 0) throw new IllegalArgumentException("Invalid IP prefix string: " + prefix);
        return LinkAddress.parseNumeric(prefix.substring(0, slash));
    }
    private static int length(String prefix) {
        try { return Integer.parseInt(prefix.substring(prefix.indexOf('/') + 1)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid IP prefix string: " + prefix); }
    }

    public java.net.InetAddress getAddress() {
        try { return java.net.InetAddress.getByAddress(address); }
        catch (java.net.UnknownHostException e) { return null; }
    }
    public byte[] getRawAddress() { return address.clone(); }
    public int getPrefixLength() { return prefixLength; }
    public boolean isIPv4() { return address.length == 4; }
    public boolean isIPv6() { return address.length == 16; }
    public boolean contains(java.net.InetAddress a) {
        if (a == null) return false;
        byte[] raw = a.getAddress();
        if (raw.length != address.length) return false;
        return new IpPrefix(raw, prefixLength).equals(this);
    }
    public boolean containsPrefix(IpPrefix other) {
        return other != null && other.prefixLength >= prefixLength && other.address.length == address.length
            && new IpPrefix(other.address, prefixLength).equals(this);
    }
    /** Shorter prefixes first, then by address, as Android's. */
    public static java.util.Comparator lengthComparator() {
        return (java.util.Comparator<IpPrefix>) (a, b) -> {
            if (a.isIPv4() != b.isIPv4()) return a.isIPv4() ? -1 : 1;
            if (a.prefixLength != b.prefixLength) return a.prefixLength - b.prefixLength;
            for (int i = 0; i < a.address.length; i++) {
                int x = a.address[i] & 0xff, y = b.address[i] & 0xff;
                if (x != y) return x - y;
            }
            return 0;
        };
    }
    @Override public boolean equals(Object o) {
        return o instanceof IpPrefix && ((IpPrefix) o).prefixLength == prefixLength && java.util.Arrays.equals(((IpPrefix) o).address, address);
    }
    @Override public int hashCode() { return java.util.Arrays.hashCode(address) + 11 * prefixLength; }
    @Override public String toString() {
        java.net.InetAddress a = getAddress();
        return (a == null ? "?" : a.getHostAddress()) + "/" + prefixLength;
    }
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
}

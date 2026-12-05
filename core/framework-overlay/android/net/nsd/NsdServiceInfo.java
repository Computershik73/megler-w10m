// Overlay of core/framework/gen-src/android/net/nsd/NsdServiceInfo.java (tools/build-framework.sh).
// A service of the local network as NsdManager tells it (megler.Mdns): its name, type, host, port and TXT attributes, kept and
// copied as Android's are. The generated stand-in dropped its attributes and its copy constructor copied nothing.
package android.net.nsd;

@SuppressWarnings({"unchecked", "rawtypes"})
public final class NsdServiceInfo implements android.os.Parcelable {
    private String mServiceName;
    private String mServiceType;
    private final java.util.LinkedHashMap<String, byte[]> mTxtRecord = new java.util.LinkedHashMap<>();
    private java.util.ArrayList<java.net.InetAddress> mHostAddresses = new java.util.ArrayList<>();
    private String mHostname;
    private int mPort;
    private int mInterfaceIndex;
    private android.net.Network mNetwork;
    private java.util.Set mSubtypes = new java.util.HashSet();
    private java.time.Instant mExpirationTime;
    private byte[] mPublicKey;

    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.net.nsd.NsdServiceInfo.class);

    public NsdServiceInfo() {}
    public NsdServiceInfo(String serviceName, String serviceType) { mServiceName = serviceName; mServiceType = serviceType; }
    public NsdServiceInfo(NsdServiceInfo other) {
        if (other == null) return;
        mServiceName = other.mServiceName;
        mServiceType = other.mServiceType;
        mTxtRecord.putAll(other.mTxtRecord);
        mHostAddresses = new java.util.ArrayList<>(other.mHostAddresses);
        mHostname = other.mHostname;
        mPort = other.mPort;
        mInterfaceIndex = other.mInterfaceIndex;
        mNetwork = other.mNetwork;
        mSubtypes = new java.util.HashSet(other.mSubtypes);
        mExpirationTime = other.mExpirationTime;
        mPublicKey = other.mPublicKey;
    }

    public String getServiceName() { return mServiceName; }
    public void setServiceName(String s) { mServiceName = s; }
    public String getServiceType() { return mServiceType; }
    public void setServiceType(String s) { mServiceType = s; }
    /** The first of its addresses, as Android 13 and before had one. */
    public java.net.InetAddress getHost() { return mHostAddresses.isEmpty() ? null : mHostAddresses.get(0); }
    public void setHost(java.net.InetAddress a) { mHostAddresses = new java.util.ArrayList<>(); if (a != null) mHostAddresses.add(a); }
    public java.util.List getHostAddresses() { return new java.util.ArrayList<>(mHostAddresses); }
    public void setHostAddresses(java.util.List l) { mHostAddresses = l == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(l); }
    public String getHostname() { return mHostname; }
    public void setHostname(String h) { mHostname = h; }
    public int getPort() { return mPort; }
    public void setPort(int p) { mPort = p; }
    public int getInterfaceIndex() { return mInterfaceIndex; }
    public void setInterfaceIndex(int i) { mInterfaceIndex = i; }
    public android.net.Network getNetwork() { return mNetwork; }
    public void setNetwork(android.net.Network n) { mNetwork = n; }
    public java.util.Set getSubtypes() { return java.util.Collections.unmodifiableSet(mSubtypes); }
    public void setSubtypes(java.util.Set s) { mSubtypes = s == null ? new java.util.HashSet() : new java.util.HashSet(s); }
    public java.time.Instant getExpirationTime() { return mExpirationTime; }
    public void setExpirationTime(java.time.Instant t) { mExpirationTime = t; }
    public byte[] getPublicKey() { return mPublicKey; }
    public void setPublicKey(byte[] k) { mPublicKey = k; }

    /** The TXT record's attributes: a key's value as bytes, null for a key with none. */
    public java.util.Map<String, byte[]> getAttributes() { return java.util.Collections.unmodifiableMap(mTxtRecord); }
    public void setAttribute(String key, byte[] value) {
        if (key == null || key.isEmpty() || key.indexOf('=') >= 0) throw new IllegalArgumentException("Invalid key: " + key);
        for (int i = 0; i < key.length(); i++) if (key.charAt(i) < 0x20 || key.charAt(i) > 0x7e) throw new IllegalArgumentException("Key must be printable US-ASCII");
        mTxtRecord.put(key, value);
        if (getTxtRecordSize() > 1300) { mTxtRecord.remove(key); throw new IllegalArgumentException("Total length of attributes must be < 1300 bytes"); }
    }
    public void setAttribute(String key, String value) {
        setAttribute(key, value == null ? null : value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    public void removeAttribute(String key) { mTxtRecord.remove(key); }
    private int getTxtRecordSize() {
        int n = 0;
        for (java.util.Map.Entry<String, byte[]> e : mTxtRecord.entrySet()) n += 2 + e.getKey().length() + (e.getValue() == null ? 0 : e.getValue().length);
        return n;
    }
    /** The TXT record as DNS-SD writes it: length-prefixed "key=value" strings (a single empty one for none). */
    public byte[] getTxtRecord() {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (java.util.Map.Entry<String, byte[]> e : mTxtRecord.entrySet()) {
            byte[] k = e.getKey().getBytes(java.nio.charset.StandardCharsets.US_ASCII), v = e.getValue();
            int len = k.length + (v == null ? 0 : 1 + v.length);
            if (len > 255) continue;
            out.write(len);
            out.write(k, 0, k.length);
            if (v != null) { out.write('='); out.write(v, 0, v.length); }
        }
        return out.size() == 0 ? new byte[] { 0 } : out.toByteArray();
    }
    /** setTxtRecords: the attributes read from a TXT record's bytes (megler.Mdns). */
    public void setTxtRecords(byte[] txt) {
        mTxtRecord.clear();
        if (txt == null) return;
        for (int i = 0; i < txt.length; ) {
            int len = txt[i++] & 0xff;
            if (len == 0 || i + len > txt.length) { i += len; continue; }
            int eq = -1;
            for (int j = i; j < i + len; j++) if (txt[j] == '=') { eq = j; break; }
            String key = new String(txt, i, (eq < 0 ? i + len : eq) - i, java.nio.charset.StandardCharsets.US_ASCII);
            byte[] value = eq < 0 ? null : java.util.Arrays.copyOfRange(txt, eq + 1, i + len);
            if (!key.isEmpty() && !mTxtRecord.containsKey(key)) mTxtRecord.put(key, value);
            i += len;
        }
    }
    @Override public String toString() {
        StringBuilder b = new StringBuilder("name: ").append(mServiceName).append(", type: ").append(mServiceType)
            .append(", hostAddresses: ").append(mHostAddresses).append(", hostname: ").append(mHostname).append(", port: ").append(mPort);
        if (!mTxtRecord.isEmpty()) b.append(", txtRecord: ").append(new String(getTxtRecord(), java.nio.charset.StandardCharsets.UTF_8));
        return b.toString();
    }
    public int describeContents() { return 0; }
    public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
}

// Overlay of core/framework/gen-src/android/net/TrafficStats.java, whose counts were all 0: what the app has sent and received
// over its sockets since its process started (the core's own count, bionic/mg_net.c), for its own uid and for the phone's total,
// which Windows tells no app; of another uid UNSUPPORTED, as Android says since 7.0, and so of the protocols' shares, which it
// has given up. Nothing is known to be a mobile network's: 0 of it. Facebook's and TikTok's ask it for how fast a network is.
package android.net;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class TrafficStats {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public static final long GB_IN_BYTES = 1073741824L;
    public static final long KB_IN_BYTES = 1024L;
    public static final long MB_IN_BYTES = 1048576L;
    public static final long PB_IN_BYTES = 1125899906842624L;
    public static final int TAG_NETWORK_STACK_IMPERSONATION_RANGE_END = -113;
    public static final int TAG_NETWORK_STACK_IMPERSONATION_RANGE_START = -128;
    public static final int TAG_NETWORK_STACK_RANGE_END = -257;
    public static final int TAG_NETWORK_STACK_RANGE_START = -768;
    public static final int TAG_SYSTEM_APP = -251;
    public static final int TAG_SYSTEM_BACKUP = -253;
    public static final int TAG_SYSTEM_DOWNLOAD = -255;
    public static final int TAG_SYSTEM_IMPERSONATION_RANGE_END = -241;
    public static final int TAG_SYSTEM_IMPERSONATION_RANGE_START = -256;
    public static final int TAG_SYSTEM_MEDIA = -254;
    public static final int TAG_SYSTEM_PROBE = -190;
    public static final int TAG_SYSTEM_RESTORE = -252;
    public static final long TB_IN_BYTES = 1099511627776L;
    public static final int TYPE_RX_BYTES = 0;
    public static final int TYPE_RX_PACKETS = 1;
    public static final int TYPE_TX_BYTES = 2;
    public static final int TYPE_TX_PACKETS = 3;
    public static final int UID_REMOVED = -4;
    public static final int UID_TETHERING = -5;
    public static final int UNSUPPORTED = -1;
    public TrafficStats() {}
    /* What went over the app's sockets since its process started: bytes and calls received, bytes and calls sent. */
    private static long meglerCount(int which) { return megler.Native.traffic()[which]; }
    public static void attachSocketTagger() {}
    public static void clearRateLimitCaches() {}
    // Megler: a thread's tag and user are what was set on it, -1 at first, as on Android; what is counted by them is nobody's here.
    private static final ThreadLocal<int[]> sThread = new ThreadLocal<int[]>() {
        @Override protected int[] initialValue() { return new int[] { -1, -1 }; }
    };
    public static void clearThreadStatsTag() { sThread.get()[0] = -1; }
    public static void clearThreadStatsUid() { sThread.get()[1] = -1; }
    public static void closeQuietly(android.net.INetworkStatsSession p0) {}
    public static int getAndSetThreadStatsTag(int tag) {
        final int[] t = sThread.get();
        final int was = t[0];
        t[0] = tag;
        return was;
    }
    public static long getIfaceStats(java.lang.String p0, int p1) { return 0L; }
    public static long getLoopbackRxBytes() { return 0L; }
    public static long getLoopbackRxPackets() { return 0L; }
    public static long getLoopbackTxBytes() { return 0L; }
    public static long getLoopbackTxPackets() { return 0L; }
    public static long getMobileRxBytes() { return 0L; }
    public static long getMobileRxPackets() { return 0L; }
    public static long getMobileTcpRxPackets() { return 0L; }
    public static long getMobileTcpTxPackets() { return 0L; }
    public static long getMobileTxBytes() { return 0L; }
    public static long getMobileTxPackets() { return 0L; }
    public static long getRxBytes(java.lang.String p0) { return UNSUPPORTED; }
    public static long getRxPackets(java.lang.String p0) { return UNSUPPORTED; }
    public static int getThreadStatsTag() { return sThread.get()[0]; }
    public static int getThreadStatsUid() { return sThread.get()[1]; }
    public static long getTotalRxBytes() { return meglerCount(0); }
    public static long getTotalRxPackets() { return meglerCount(1); }
    public static long getTotalStats(int p0) { return 0L; }
    public static long getTotalTxBytes() { return meglerCount(2); }
    public static long getTotalTxPackets() { return meglerCount(3); }
    public static long getTxBytes(java.lang.String p0) { return UNSUPPORTED; }
    public static long getTxPackets(java.lang.String p0) { return UNSUPPORTED; }
    public static long getUidRxBytes(int p0) { return p0 == android.os.Process.myUid() ? meglerCount(0) : UNSUPPORTED; }
    public static long getUidRxPackets(int p0) { return p0 == android.os.Process.myUid() ? meglerCount(1) : UNSUPPORTED; }
    public static long getUidStats(int p0, int p1) { return 0L; }
    public static long getUidTcpRxBytes(int p0) { return UNSUPPORTED; }
    public static long getUidTcpRxSegments(int p0) { return UNSUPPORTED; }
    public static long getUidTcpTxBytes(int p0) { return UNSUPPORTED; }
    public static long getUidTcpTxSegments(int p0) { return UNSUPPORTED; }
    public static long getUidTxBytes(int p0) { return p0 == android.os.Process.myUid() ? meglerCount(2) : UNSUPPORTED; }
    public static long getUidTxPackets(int p0) { return p0 == android.os.Process.myUid() ? meglerCount(3) : UNSUPPORTED; }
    public static long getUidUdpRxBytes(int p0) { return UNSUPPORTED; }
    public static long getUidUdpRxPackets(int p0) { return UNSUPPORTED; }
    public static long getUidUdpTxBytes(int p0) { return UNSUPPORTED; }
    public static long getUidUdpTxPackets(int p0) { return UNSUPPORTED; }
    public static void incrementOperationCount(int p0) {}
    public static void incrementOperationCount(int p0, int p1) {}
    public static void init(android.content.Context p0) {}
    public static void reinitRateLimitCacheForTest() {}
    public static void setServiceForTest(android.net.INetworkStatsService p0) {}
    public static void setThreadStatsTag(int tag) { sThread.get()[0] = tag; }
    public static void setThreadStatsTagApp() {}
    public static void setThreadStatsTagBackup() {}
    public static void setThreadStatsTagDownload() {}
    public static void setThreadStatsTagRestore() {}
    public static void setThreadStatsUid(int uid) { sThread.get()[1] = uid; }
    public static void setThreadStatsUidSelf() {}
    public static void setTimeSupplierForTest(java.util.function.LongSupplier p0) {}
    public static void startDataProfiling(android.content.Context p0) {}
    public static android.net.NetworkStats stopDataProfiling(android.content.Context p0) { return null; }
    public static void tagDatagramSocket(java.net.DatagramSocket p0) {}
    public static void tagFileDescriptor(java.io.FileDescriptor p0) {}
    public static void tagSocket(java.net.Socket p0) {}
    public static void untagDatagramSocket(java.net.DatagramSocket p0) {}
    public static void untagFileDescriptor(java.io.FileDescriptor p0) {}
    public static void untagSocket(java.net.Socket p0) {}
}

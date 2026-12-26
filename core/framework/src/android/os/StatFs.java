package android.os;

/**
 * The file system a path is on: its size and free space, from the host. As on Android the numbers are those of the moment it was
 * made, or asked anew (restat), so that blocks times their size are the bytes. (Each call read them again, and what other
 * programs wrote between two calls was in one of them.)
 */
public class StatFs {
    private static final int BLOCK = 4096;
    private long mTotal, mFree, mUsable;
    public StatFs(String path) { restat(path); }
    public void restat(String path) {
        java.io.File f = new java.io.File(path);
        mTotal = f.getTotalSpace() / BLOCK;
        mUsable = f.getUsableSpace() / BLOCK;
        mFree = Math.max(mUsable, f.getFreeSpace() / BLOCK);
    }
    private static int whole(long blocks) { return (int) Math.min(Integer.MAX_VALUE, blocks); }
    @Deprecated public int getBlockSize() { return BLOCK; }
    public long getBlockSizeLong() { return BLOCK; }
    @Deprecated public int getBlockCount() { return whole(mTotal); }
    public long getBlockCountLong() { return mTotal; }
    @Deprecated public int getFreeBlocks() { return whole(mFree); }
    public long getFreeBlocksLong() { return mFree; }
    public long getFreeBytes() { return mFree * BLOCK; }
    @Deprecated public int getAvailableBlocks() { return whole(mUsable); }
    public long getAvailableBlocksLong() { return mUsable; }
    public long getAvailableBytes() { return mUsable * BLOCK; }
    public long getTotalBytes() { return mTotal * BLOCK; }
}

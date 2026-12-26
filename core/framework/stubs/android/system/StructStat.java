package android.system;

/** libcore's own class (core-libart): compiled against, not put in the dex. */
public final class StructStat {
    public final int st_mode, st_uid, st_gid;
    public final long st_size;
    StructStat() { st_mode = st_uid = st_gid = 0; st_size = 0; }
}
